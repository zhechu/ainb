package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.task.QlzgTaskDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.task.QlzgTaskMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgExtractStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskInterruptStateEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import cn.enlev.ainb.module.qlzg.framework.qlzg.QlzgWorkerIds;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.hutool.core.util.HexUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.exception.WriteLimitReachedException;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Geographic;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.PagedText;
import org.apache.tika.metadata.TIFF;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.parser.ocr.TesseractOCRConfig;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.apache.tika.sax.BodyContentHandler;
import org.apache.tika.sax.WriteOutContentHandler;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * {@link QlzgMaterialExtractService} 的实现
 *
 * <h3>⚠️ 本类<b>没有</b>墙上时钟超时，这是一个已知的、有日期的缺口</h3>
 * Tika 3.3.1 的 {@code tika-core} 不提供解析超时（{@code TikaConfig} 里没有相关项），
 * 而自己用 {@code Future.get(timeout)} 包一层<b>解决不了问题</b>：
 * 超时之后那个线程仍在跑（PDFBox 的解析不响应 interrupt），
 * 于是「超时」只是让调用方早一点放弃，线程池反而少了一个工人。
 *
 * <p>I1 的兜底是三条边界，不是超时：
 * ① 50 MB 的体量上限（{@link #MAX_EXTRACT_BYTES}，§13.7.4 第 6 条）；
 * ② 200 万字符的输出上限（{@link #TEXT_WRITE_LIMIT}）；
 * ③ 显式关掉 OCR —— PDF 走 {@code NO_OCR}、图片走 {@code skipOcr}。
 * 第 ③ 条是这里最要紧的一条：Tesseract 一旦在客户机器上装着，
 * 一份 300 页的扫描件能把一个工人占住<b>几十分钟</b>，两个这样的文件就抽干整个池子。
 *
 * <p>🔴 真正治「卡死」的是 I6 的 reaper：按 {@code heartbeat_at} 判死失联任务
 * （{@code QlzgTaskMapper#selectStaleRunningList}）。在那之前，
 * 一份卡住的抽取表现为资料面板上一个转不完的「解析中…」，
 * 用户可以点「重新抽取」—— 放行判据是 {@link #hasLiveExtractWorker}，
 * 而 {@code claimTask} 的 CAS 会挡住并发的那一次，
 * 真正崩掉的 worker 由 {@link #STALE_AFTER} 这一步强制释放掉。
 *
 * @author 走进新时代
 */
@Service
@Slf4j
public class QlzgMaterialExtractServiceImpl implements QlzgMaterialExtractService {

    /**
     * 🔴 超过这个体量就跳过正文抽取（§13.7.4 第 6 条）
     *
     * <p>一份 200 MB 的扫描件合集不该拖垮整个队列。
     * 🔴 判为 {@link QlzgExtractStatusEnum#SKIPPED_TOO_LARGE} 而<b>不是</b> {@code FAILED}：
     * 它不是失败，是「按规则跳过」。混在一起的后果是 reaper 把它当失败任务无限重试 ——
     * 一份 200 MB 的文件被反复塞进抽取队列，正是第 6 条要防的那件事。
     */
    public static final long MAX_EXTRACT_BYTES = 50L * 1024 * 1024;

    /**
     * 抽取正文的字符数上限
     *
     * <p>🔴 必须有上限：{@code text_content} 是 {@code mediumtext}（16 MB），
     * 而 Tika 的 {@code BodyContentHandler} 默认限 10 万字符 —— 对一份几十万字的技术报告来说
     * 那个默认值<b>太小</b>（会抛 {@code WriteLimitReachedException}），
     * 完全放开又会让一份构造出来的「文字炸弹」把堆吃光。
     *
     * <p>200 万字符 ≈ 4 MB 堆（Java 的 char 是 2 字节），× 4 个工人 = 16 MB，可接受；
     * 落库后 utf8mb4 下最多 8 MB，仍在 {@code mediumtext} 的 16 MB 之内。
     * 超出的部分被<b>截断</b>而不是让整次抽取失败 —— 前 200 万字对全文检索已经够用。
     */
    private static final int TEXT_WRITE_LIMIT = 2_000_000;

    /**
     * 抽取任务的幂等键前缀
     *
     * <p>🔴 {@code qlzg_task} 上<b>没有</b> {@code material_id} 列（脚本 03 的 DDL 如此），
     * 资料与任务的关联就靠这个键：{@code "EXTRACT:" + materialId}。
     * 顺带白拿两样东西 —— {@code uk_idempotency} 挡住了「双击重新抽取」产生两个任务，
     * {@code retry_count} 也落在同一行上（§11.13.3 上限 2 次）。
     *
     * <p>⚠️ 不要为此给 {@code qlzg_task} 加一列 {@code material_id}：
     * 任务表是<b>所有</b>作业类型共用的（生成 / 导入 / 归档 / 导出 / 重投影…），
     * 给其中一种类型加一列专属外键，下一种类型就会再加一列，
     * 最后是一张大部分列对大部分行都为 NULL 的表。幂等键本来就是干这个用的。
     */
    private static final String IDEMPOTENCY_PREFIX = "EXTRACT:";

    /**
     * 🔴 重试次数上限（§11.13.3）
     *
     * <p>不含首次。所以一份资料最多被<b>机器自己</b>抽 3 次：首次 + 2 次重试。
     * 到上限之后 {@code extract} 会写一句明确的 {@code extract_error}（「已重试 N 次仍失败」），
     * 而不是静默地什么都不做 —— 静默不做的表现是「点了重新抽取、转了一圈、状态还是失败」，
     * 用户会一直点下去。
     *
     * <p>🔴 这个上限<b>不管人点的那一次</b>：{@code reExtract} 会先把 {@code retry_count} 归零
     * （见 {@link #resetForManualRetry}）。不归零的话，三次瞬时故障
     * （对象存储抖一下、网络分区、升级重启撞上抽取）就把「重新抽取」这个按钮<b>永久</b>按死了，
     * 用户唯一的出路是删掉资料重传 —— 而重传换的是一个新的 {@code material_id}，
     * 已经引用旧 id 的缺件覆盖、定稿披露块、乃至 I6 的 {@code qlzg_provenance} 全部指空。
     * 上限要防的是「无限重试 × 每次都计费」把配额烧穿，人在环里点一次不构成那个循环。
     */
    private static final int MAX_RETRY_COUNT = 2;

    @Resource
    private QlzgMaterialMapper materialMapper;

    @Resource
    private QlzgTaskMapper taskMapper;

    @Resource
    private FileApi fileApi;

    @Resource
    private QlzgNoGenerator noGenerator;

    @Resource(name = "qlzgExtractExecutor")
    private ThreadPoolTaskExecutor qlzgExtractExecutor;

    /**
     * 🔴 解析器只建一次
     *
     * <p>{@code new AutoDetectParser()} 会走一遍 {@code ServiceLoader}，
     * 把 classpath 上全部 parser 的元数据读进来 —— 每份资料建一次的话，
     * 一次拖 20 份就是 20 次全量扫描。它是线程安全的，可以共享。
     */
    private final Parser parser = new AutoDetectParser();

    @Override
    public void dispatchAsync(Long materialId) {
        // 🔴 提交的那一刻就把租户抓下来：TenantContextHolder 是 ThreadLocal，
        //    worker 线程里是空的。而 QlzgMaterialDO / QlzgTaskDO 都继承 TenantBaseDO ——
        //    没有租户上下文，查询会拼出 tenant_id = null，一条都查不到，
        //    表现是「资料传上去了、但永远显示解析中」，而且没有任何异常。
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null) {
            // ⚠️ 这一支<b>改不了</b>资料行：没有租户上下文的话，MP 的租户拦截器会把
            //    UPDATE 拼成 tenant_id = null，一行都匹配不上。它只能停在 PENDING，
            //    靠 hasLiveExtractWorker（任务行上没有活人）放行「重新抽取」
            log.error("[dispatchAsync][资料({}) 派发抽取时没有租户上下文，已放弃派发 —— "
                    + "资料停在 PENDING，{} 分钟后「重新抽取」会按失联放行]",
                    materialId, STALE_AFTER.toMinutes());
            return;
        }
        try {
            qlzgExtractExecutor.execute(() -> {
                try {
                    TenantUtils.execute(tenantId, () -> extract(materialId));
                } catch (Throwable t) {
                    // 🔴 必须兜住：线程池里抛出去的异常只会变成一条没人看的日志，
                    //    而任务的 worker_id 还挂在行上（extract 内部的 finally 负责释放，
                    //    这里兜的是 finally 之外的那些，比如 OOM）
                    log.error("[dispatchAsync][资料({}) 的异步抽取抛出未捕获异常]", materialId, t);
                }
            });
        } catch (RejectedExecutionException e) {
            // 🔴 队列满了（200）。不抛给调用方：资料行已经落库、用户已经看到「传完了」，
            //    这时抛出去会让用户以为上传失败而重传一次，于是同一份文件出现两行。
            log.error("[dispatchAsync][资料({}) 的抽取任务被线程池拒绝（队列已满）]", materialId, e);
            markExtractRejected(materialId);
        }
    }

    /**
     * 队列满时把资料行改写成 {@code FAILED}，而不是让它停在 {@code PENDING}
     *
     * <p>🔴 停在 {@code PENDING} 的表现是资料面板上<b>永远</b>转圈，而且用户点不动任何东西 ——
     * 这不是「等一会儿就好」，是队列里那 200 个跑完之后<b>没人再派发这一个</b>。
     * 改成 {@code FAILED} + 一句具体的原因，用户看到的是一个可以点的按钮。
     *
     * <p>⚠️ 改写本身也可能失败（连接池也满了，那正是队列满的常见同伴）。
     * 失败就只记日志，不再重试 —— 兜底是 {@link #hasLiveExtractWorker}：
     * 任务行上没有活人，「重新抽取」照样放行。
     */
    private void markExtractRejected(Long materialId) {
        try {
            QlzgMaterialDO update = new QlzgMaterialDO();
            update.setId(materialId);
            update.setExtractStatus(QlzgExtractStatusEnum.FAILED.getStatus());
            update.setExtractError("正文抽取队列已满，这一份还没有抽取。"
                    + "资料本身已经收进来了（可以下载、可以归档），点「重新抽取」再试一次即可。");
            materialMapper.updateById(update);
        } catch (Exception ex) {
            log.error("[markExtractRejected][资料({}) 被线程池拒绝后，改写 FAILED 也失败了 —— "
                    + "它会停在 PENDING，靠「重新抽取」按失联放行]", materialId, ex);
        }
    }

    @Override
    public boolean hasLiveExtractWorker(Long materialId) {
        QlzgTaskDO task = taskMapper.selectByIdempotencyKey(IDEMPOTENCY_PREFIX + materialId);
        if (task == null) {
            // 任务行还没建：派发被拒在 ensureTask 之前、或者压根没派发过。没有活人
            return false;
        }
        // 🔴 与 claim() 用的是同一个谓词，所以「放行侧」与「抢占侧」永远给出一致的答案
        return StrUtil.isNotBlank(task.getWorkerId()) && !isBlockedByDeadWorker(task);
    }

    @Override
    public void resetForManualRetry(Long materialId) {
        QlzgTaskDO task = taskMapper.selectByIdempotencyKey(IDEMPOTENCY_PREFIX + materialId);
        if (task == null) {
            return;
        }
        // 🔴 用 LambdaUpdateWrapper 而不是 updateById：worker_id / started_at / finished_at /
        //    heartbeat_at / error_msg 都要写成 SQL NULL，而 MP 的 NOT_NULL 字段策略会把
        //    值为 null 的字段整个从 UPDATE 列表里剔掉。这次不涉及任何挂 typeHandler 的列，
        //    所以 set() 是安全的（对比 doExtract 里那一次：那一趟有 survey_location）
        LambdaUpdateWrapper<QlzgTaskDO> wrapper = new LambdaUpdateWrapper<QlzgTaskDO>()
                .set(QlzgTaskDO::getStatus, QlzgTaskStatusEnum.PENDING.getStatus())
                .set(QlzgTaskDO::getWorkerId, null)
                .set(QlzgTaskDO::getStartedAt, null)
                .set(QlzgTaskDO::getFinishedAt, null)
                .set(QlzgTaskDO::getHeartbeatAt, null)
                .set(QlzgTaskDO::getErrorMsg, null)
                .set(QlzgTaskDO::getRetryCount, 0)
                .set(QlzgTaskDO::getProgress, 0)
                .eq(QlzgTaskDO::getId, task.getId());
        // 🔴 带上刚才读到的 worker_id 做 CAS：调用方是「先 hasLiveExtractWorker、再本方法」，
        //    两步之间不是原子的。真在这期间被别人抢到了就放弃归零 ——
        //    抹掉一个正在跑的 worker 的抢占信息，它自己的 releaseWorker / finishTask
        //    就全部匹配不上，任务被永久占住，而这一步不报任何错
        if (task.getWorkerId() == null) {
            wrapper.isNull(QlzgTaskDO::getWorkerId);
        } else {
            wrapper.eq(QlzgTaskDO::getWorkerId, task.getWorkerId());
        }
        if (taskMapper.update(null, wrapper) == 0) {
            log.warn("[resetForManualRetry][资料({}) 的任务({}) 在归零之前被别的 worker 抢走了，"
                    + "本次不清额度 —— 那一次抽取会照常跑完]", materialId, task.getId());
        }
    }

    @Override
    public void extract(Long materialId) {
        QlzgMaterialDO material = materialMapper.selectById(materialId);
        if (material == null) {
            log.warn("[extract][资料({}) 不存在（可能已被删除），跳过抽取]", materialId);
            return;
        }

        QlzgTaskDO task = ensureTask(material);
        if (task == null) {
            return;
        }

        // 🔴 已经是成功终态就不再抽：text_content 不是缓存，重抽会改变段落序号，
        //    而 qlzg_provenance.locator 的段落序号指的就是它 ——
        //    重抽会让已归档报告的溯源指错位置（I6）。
        if (QlzgTaskStatusEnum.SUCCESS.getStatus().equals(task.getStatus())) {
            log.info("[extract][资料({}) 的任务({}) 已成功，不重复抽取]", materialId, task.getId());
            return;
        }

        String workerId = QlzgWorkerIds.current();
        if (!claim(task, workerId, materialId)) {
            return;
        }
        // 🔴 抢到之后的所有分支都在这个 try 里，包括「已重试到上限」那一条 ——
        //    否则那一支会带着 worker_id 返回，而这个任务从此再也抢不动
        boolean retry = !QlzgTaskStatusEnum.PENDING.getStatus().equals(task.getStatus());
        int retryCount = task.getRetryCount() != null ? task.getRetryCount() : 0;
        try {
            if (retry && retryCount >= MAX_RETRY_COUNT) {
                String reason = StrUtil.format("正文抽取已重试 {} 次仍失败，不再自动重试。{}",
                        retryCount, StrUtil.blankToDefault(task.getErrorMsg(), ""));
                markExtractFailed(material, reason);
                finishTask(task.getId(), workerId, QlzgTaskStatusEnum.FAILED, reason);
                return;
            }
            if (retry) {
                QlzgTaskDO update = new QlzgTaskDO();
                update.setId(task.getId());
                update.setRetryCount(retryCount + 1);
                taskMapper.updateById(update);
            }

            markExtractRunning(material);
            doExtract(material);
            finishTask(task.getId(), workerId, QlzgTaskStatusEnum.SUCCESS, null);
        } catch (Exception e) {
            String reason = StrUtil.maxLength(StrUtil.blankToDefault(e.getMessage(), e.getClass().getName()), 900);
            log.error("[extract][资料({}) 正文抽取失败]", materialId, e);
            markExtractFailed(material, reason);
            finishTask(task.getId(), workerId, QlzgTaskStatusEnum.FAILED, reason);
        } finally {
            // 🔴 释放抢占。不释放的话一个 FAILED 的任务永远抢不动
            //    （claimTask 的条件是 worker_id IS NULL），
            //    表现是「重新抽取点了没反应」，日志里连一条 WARN 都没有。
            taskMapper.releaseWorker(task.getId(), workerId);
        }
    }

    /**
     * 🔴 抢占任务，抢不到时再判一次「是不是占着它的人已经死了」
     *
     * <p>{@code claimTask} 返回 0 有两种完全不同的原因，必须分开：
     * ① 另一个 worker <b>正在</b>跑 —— 正常的并发结果，本次直接返回，谁也不该重复抽；
     * ② 占着它的 worker 已经失联（JVM 崩在抽取中途），{@code worker_id} 还挂在行上 ——
     * 此时 {@code claimTask} 会<b>永远</b>返回 0，而「重新抽取」是 I6 的 reaper 落地之前
     * 唯一的恢复路径。分不清这两种就等于把那条路径堵死，
     * 而且堵死的表现是「什么都没发生」，不是一条错误。
     *
     * @return true 表示本次调用拿到了这个任务，调用方<b>必须</b>负责释放
     */
    private boolean claim(QlzgTaskDO task, String workerId, Long materialId) {
        if (taskMapper.claimTask(task.getId(), workerId, LocalDateTime.now()) > 0) {
            return true;
        }
        if (!isBlockedByDeadWorker(task)) {
            log.info("[claim][资料({}) 的任务({}) 已被别的 worker 抢走，本次不重复抽取]",
                    materialId, task.getId());
            return false;
        }
        log.warn("[claim][资料({}) 的任务({}) 仍挂在 worker({}) 上、状态 {}、心跳停在 {}，"
                        + "判定为失联并强制释放 —— I6 的 reaper 落地之前，这是唯一的恢复路径]",
                materialId, task.getId(), task.getWorkerId(), task.getStatus(), task.getHeartbeatAt());
        if (taskMapper.releaseWorker(task.getId(), task.getWorkerId()) == 0) {
            // 🔴 释放不掉 = 这期间已经有别的 worker 抢到了（或者那一行已被 reaper 处理）。
            //    不在这里争，交给下一次的 CAS
            return false;
        }
        if (taskMapper.claimTask(task.getId(), workerId, LocalDateTime.now()) == 0) {
            log.info("[claim][资料({}) 的任务({}) 在强制释放后被别的 worker 抢走，本次不重复抽取]",
                    materialId, task.getId());
            return false;
        }
        return true;
    }

    /**
     * 判「抢不动是不是因为占着它的 worker 已经死了」
     *
     * <p>🔴 终态（FAILED / INTERRUPTED）却还挂着 {@code worker_id} 的行<b>不用等心跳超时</b>：
     * 终态不存在「还在跑」的可能，那只是「释放那一步没执行到」留下的历史行。
     *
     * <p>🔴 本方法有<b>两个</b>调用方，而这是刻意的：{@link #claim}（worker 侧，抢不动时判死）
     * 与 {@link #hasLiveExtractWorker}（用户侧，决定「重新抽取」放不放行）。
     * 两侧共用同一个谓词与同一个 {@link #STALE_AFTER}，就不会出现
     * 「界面提示已重新派发、抢占侧却认为有活人」那种全程 200、什么都没发生的组合。
     */
    private boolean isBlockedByDeadWorker(QlzgTaskDO task) {
        if (StrUtil.isBlank(task.getWorkerId())) {
            // worker_id 是空的却抢不动，只能是并发的那一次先抢到了 —— 正常结果
            return false;
        }
        if (!QlzgTaskStatusEnum.RUNNING.getStatus().equals(task.getStatus())) {
            return true;
        }
        LocalDateTime heartbeat = task.getHeartbeatAt();
        // 🔴 心跳为空又处于 RUNNING，说明这一行已经没有任何判活的依据了，按失联处理
        return heartbeat == null || heartbeat.isBefore(LocalDateTime.now().minus(STALE_AFTER));
    }

    // ==================== 抽取本体 ====================

    /**
     * 真正读字节、跑 Tika、回写资料行
     *
     * <p>🔴 全程<b>不</b>出现 {@code byte[]}：字节从对象存储的流上直接进 Tika，
     * 顺手被 {@link DigestInputStream} 过一遍算出真实摘要。
     */
    private void doExtract(QlzgMaterialDO material) throws Exception {
        FileRespDTO file = resolveFile(material);

        long fileSize = material.getFileSize() != null ? material.getFileSize()
                : (file.getSize() != null ? file.getSize() : 0L);
        if (fileSize > MAX_EXTRACT_BYTES) {
            markExtractSkippedTooLarge(material, fileSize);
            return;
        }

        ExtractResult result = parse(file, material.getFileName());

        QlzgMaterialDO update = new QlzgMaterialDO();
        update.setId(material.getId());
        update.setExtractStatus(QlzgExtractStatusEnum.SUCCESS.getStatus());
        // 🔴 清空写空串而不是 null：MP 的默认字段策略是 NOT_NULL，
        //    updateById 会把值为 null 的字段整个从 UPDATE 里剔掉 ——
        //    于是「一次失败之后重抽成功」的资料行上会一直挂着上一次那句错误，
        //    而前端正是拿这一列显示失败原因。不能用 LambdaUpdateWrapper.set(..., null) 绕过：
        //    set() <b>不走</b>字段的 typeHandler，而本次更新里有 survey_location
        //    （挂着 JacksonTypeHandler），走 wrapper 会写进去一个 Map 的 toString。
        //    详见 finishTask 的注释
        String note = result.truncated
                ? StrUtil.format("正文超过 {} 字符已截断，全文检索只覆盖前 {} 字符",
                        TEXT_WRITE_LIMIT, TEXT_WRITE_LIMIT)
                : StrUtil.EMPTY;
        update.setTextContent(result.text);
        update.setPageCount(result.pageCount);
        if (StrUtil.isNotBlank(result.mimeType)) {
            update.setMimeType(StrUtil.maxLength(result.mimeType, 120));
        }

        // 🔴 只有流被<b>完整读到 EOF</b> 时才覆盖 sha256。
        //    解析中途抛错 / 只读了前 8 KB 做类型探测就停下的话，摘要是残缺的，
        //    拿它覆盖会把一个「客户端的声明」换成一个「服务端的错值」——
        //    而错值比声明更坏：它会让下一次秒传命中一个<b>不存在</b>的内容。
        if (result.streamFullyRead && StrUtil.isNotBlank(result.sha256)) {
            String declared = material.getSha256();
            if (StrUtil.isNotBlank(declared) && !declared.equalsIgnoreCase(result.sha256)) {
                // ⚠️ 措辞刻意不把矛头先指向用户：摘要流被 mark/reset 穿透那阵子（见
                //    EofTrackingDigestInputStream 的类注释），这句在【每一次上传】后都出现，
                //    而客户端声明的摘要本来就是对的 —— 那是对用户的假指控。
                //    现在能走到这里只剩两种真因：字节在传输/存储途中变了，或者选错了文件
                log.warn("[doExtract][资料({}) 库里的字节与客户端声明的 sha256 不一致：声明={}、实际={}]",
                        material.getId(), declared, result.sha256);
                // ⚠️ 是「拼在截断说明前面」而不是覆盖：两件事都成立时，
                //    丢掉任何一条都会让用户以为另一条不存在
                note = StrUtil.format("这份资料在库里的字节与上传时声明的内容摘要不一致"
                        + "（声明 {}、库里实际 {}），已按库里的实际字节更正。"
                        + "可能是传输途中内容变了，也可能上传时选错了文件，请核对这一份是不是要的那份。{}",
                        declared, result.sha256, note);
            }
            update.setSha256(result.sha256);
        }
        update.setExtractError(StrUtil.maxLength(note, 990));

        // 🔴 查勘时间/位置只在<b>当前为空</b>时填：这两列的语义是「设备当时定的」，
        //    不可编辑。重抽一次不该把它改掉，哪怕改成了同一个值 ——
        //    「不可编辑」这件事要在代码里看得见，不能只写在注释里。
        if (material.getSurveyTime() == null && result.surveyTime != null) {
            update.setSurveyTime(result.surveyTime);
        }
        if (material.getSurveyLocation() == null && result.surveyLocation != null) {
            update.setSurveyLocation(result.surveyLocation);
        }

        materialMapper.updateById(update);
        log.info("[doExtract][资料({}) 抽取完成：{} 字符、{} 页、截断={}]",
                material.getId(), result.text.length(), result.pageCount, result.truncated);
    }

    /**
     * 取文件的位置信息
     *
     * <p>🔴 用 {@code FileApi#getFileList}（批量、按可见性过滤）而不是 {@code getFile}：
     * 前者对「不存在」与「跨租户」<b>都</b>只是不返回，不抛错、也不泄露别的租户的 fileId 是否存在。
     */
    private FileRespDTO resolveFile(QlzgMaterialDO material) {
        if (material.getFileId() == null) {
            throw new IllegalStateException("资料行没有关联文件编号");
        }
        List<FileRespDTO> files = fileApi.getFileList(List.of(material.getFileId()));
        if (files.isEmpty()) {
            // 🔴 这条错误落在 extract_error 上，用户看到的是「文件不存在或不属于本机构」，
            //    而不是一个转不完的圈。资料行本身<b>不删</b> ——
            //    它仍然是一条「当时收进来过」的记录
            throw new IllegalStateException("文件不存在或不属于本机构（fileId=" + material.getFileId() + "）");
        }
        return files.get(0);
    }

    private ExtractResult parse(FileRespDTO file, String fileName) throws Exception {
        ExtractResult result = new ExtractResult();
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }

        Metadata metadata = new Metadata();
        // 🔴 把文件名喂给 Tika：类型探测在「字节魔数认不出来」时会回落到扩展名。
        //    委托方传上来的文件叫 扫描件_20261026 是常态（没有扩展名），
        //    少了这一步它就探测成 application/octet-stream，抽出来是空
        if (StrUtil.isNotBlank(fileName)) {
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
        }
        if (StrUtil.isNotBlank(file.getType())) {
            metadata.set(Metadata.CONTENT_TYPE, file.getType());
        }

        WriteOutContentHandler writeHandler = new WriteOutContentHandler(TEXT_WRITE_LIMIT);
        BodyContentHandler bodyHandler = new BodyContentHandler(writeHandler);
        ParseContext context = new ParseContext();
        // 🔴 让嵌入式文档（Word 里贴的 Excel、PDF 里的附件）递归解析
        context.set(Parser.class, parser);
        // 🔴 NO_OCR：见类注释第三条边界。不依赖客户机器上装没装 Tesseract，
        //    也不会让一份 300 页的扫描件把一个工人占住几十分钟
        PDFParserConfig pdfConfig = new PDFParserConfig();
        pdfConfig.setOcrStrategy(PDFParserConfig.OCR_STRATEGY.NO_OCR);
        // 🔴 按位置排序：PDF 的默认输出顺序是<b>绘制顺序</b>，而绘制顺序与阅读顺序无关
        //    （双栏排版、表格、页眉页脚都会打乱它）。而 text_content 的段落序号
        //    就是 qlzg_provenance.locator 的落点（I6）—— 顺序错了，溯源指错段落
        pdfConfig.setSortByPosition(true);
        context.set(PDFParserConfig.class, pdfConfig);
        // 🔴 图片同样跳过 OCR
        TesseractOCRConfig ocrConfig = new TesseractOCRConfig();
        ocrConfig.setSkipOcr(true);
        context.set(TesseractOCRConfig.class, ocrConfig);

        // 🔴 try-with-resources 是硬要求：S3 的流架在 HTTP 连接上，
        //    不关掉就会漏连接，连接池耗尽之后的表现是「抽取任务全部超时」，
        //    而对象存储本身完全健康 —— 这是最难排查的一类故障
        try (InputStream in = fileApi.getFileContentStream(file.getConfigId(), file.getPath());
             EofTrackingDigestInputStream digestIn = new EofTrackingDigestInputStream(in, digest)) {
            try (TikaInputStream tika = TikaInputStream.get(digestIn)) {
                parser.parse(tika, bodyHandler, metadata, context);
            } catch (Exception e) {
                // 🔴 写到上限是<b>截断</b>，不是失败：前 200 万字对全文检索已经够用，
                //    而把它当失败的话，一份超长技术报告就永远没有正文
                if (!WriteLimitReachedException.isWriteLimitReached(e)) {
                    throw e;
                }
                result.truncated = true;
            }
            result.streamFullyRead = digestIn.isEofReached();
        }

        result.text = bodyHandler.toString();
        result.sha256 = HexUtil.encodeHexStr(digest.digest());
        result.pageCount = resolvePageCount(metadata);
        result.mimeType = metadata.get(Metadata.CONTENT_TYPE);
        result.surveyTime = resolveSurveyTime(metadata);
        result.surveyLocation = resolveSurveyLocation(metadata);
        return result;
    }

    /**
     * 页数：PDF / Word 走 {@code PagedText.N_PAGES}，多页 TIFF 走 {@code TIFF.EXIF_PAGE_COUNT}
     *
     * <p>🔴 这一列是 OCR 按页计费的口径（{@code infra_file_usage_log.page_count}），
     * 取不到就留 null，<b>不</b>要填 1 —— 填 1 会让「按页计费」对一份 300 页的扫描件
     * 只收一页的钱，而这个少收是静默的。
     */
    private Integer resolvePageCount(Metadata metadata) {
        Integer pages = metadata.getInt(PagedText.N_PAGES);
        if (pages != null && pages > 0) {
            return pages;
        }
        Integer exifPages = metadata.getInt(TIFF.EXIF_PAGE_COUNT);
        return exifPages != null && exifPages > 0 ? exifPages : null;
    }

    /**
     * 查勘时间：EXIF 的 {@code DateTimeOriginal}
     *
     * <p>🔴 与 {@code create_time} 不是一回事：前者是<b>站在标的现场的那一刻</b>，
     * 后者是「什么时候传上来的」。R17 判「查勘记录齐备」看的是前者。
     *
     * <p>⚠️ EXIF 能被任何图片工具改掉，所以它的可信级别与「移动端上报的 GPS」是同一档，
     * 不是密码学证据。但它的价值在于<b>不是用户在表单里随手填的</b> ——
     * 与 {@code uploader_client_type} 是同一条纪律。
     */
    private LocalDateTime resolveSurveyTime(Metadata metadata) {
        Date date = metadata.getDate(TIFF.ORIGINAL_DATE);
        return date != null
                ? LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault())
                : null;
    }

    /**
     * 查勘位置：EXIF 的 GPS
     *
     * <p>🔴 只存经纬度，<b>不做</b>地址逆解析：逆解析要调地图 API，
     * 那是网络调用、有配额、会失败，放在抽取路径上会让「一份没有 GPS 的照片」
     * 也去问一次地图。地址逆解析在 §11.1.5 里属移动端查勘通道（MVP 外），
     * 届时由那一条路径自己补 {@code address} 键。
     *
     * <p>🔴 经度纬度<b>必须同时存在</b>才落库：只有一半的坐标画不出点，
     * 而在地图上「画不出点」与「没有坐标」是两种不同的显示状态，
     * 前者会让前端去处理一个不该存在的分支。
     */
    private Map<String, Object> resolveSurveyLocation(Metadata metadata) {
        String lat = metadata.get(Geographic.LATITUDE);
        String lng = metadata.get(Geographic.LONGITUDE);
        if (StrUtil.isBlank(lat) || StrUtil.isBlank(lng)) {
            return null;
        }
        Map<String, Object> location = new HashMap<>(4);
        location.put("lat", lat);
        location.put("lng", lng);
        // 🔴 记来源：这一列将来可能有别的写入方（移动端实时定位），
        //    而没有来源标记的话「这个点是怎么来的」就只有读代码的人才知道
        location.put("source", "EXIF");
        return location;
    }

    // ==================== 任务行 ====================

    /**
     * 取或建抽取任务行
     *
     * <p>🔴 三步：先查、查不到再插、插入撞唯一键则<b>再查一次</b>。
     * 只写前两步的话，并发下第二个请求会以一个 500 收场 ——
     * {@code uk_idempotency} 撞上抛的是 {@code DuplicateKeyException}，
     * 不是 {@code selectByIdempotencyKey} 返回 null。
     */
    private QlzgTaskDO ensureTask(QlzgMaterialDO material) {
        String idempotencyKey = IDEMPOTENCY_PREFIX + material.getId();
        QlzgTaskDO task = taskMapper.selectByIdempotencyKey(idempotencyKey);
        if (task != null) {
            return task;
        }
        QlzgTaskDO created = new QlzgTaskDO()
                .setTaskNo(noGenerator.generateTaskNo())
                .setProjectId(material.getProjectId())
                .setSubjectId(material.getSubjectId())
                .setType(QlzgTaskTypeEnum.EXTRACT.getType())
                .setMode(QlzgWorkModeEnum.M0.getMode())
                .setStatus(QlzgTaskStatusEnum.PENDING.getStatus())
                .setProgress(0)
                .setClientType(material.getUploaderClientType())
                // 🔴 抽取是单份、不可分片，并发度就是 1
                .setConcurrency(1)
                // 🔴 0 而不是 NULL：M0 下这一整个模块<b>不碰任何 AI</b>，
                //    token 配额就是 0。留 NULL 的话「这一类任务到底允不允许烧 token」
                //    就变成一个要去读代码才知道的问题，而 §5.4 要求 M0 能被证明零 AI
                .setTokenQuota(0L)
                .setTokenUsed(0L)
                .setRetryCount(0)
                .setInterruptState(QlzgTaskInterruptStateEnum.NONE.getState())
                .setIdempotencyKey(idempotencyKey);
        try {
            taskMapper.insert(created);
            return created;
        } catch (DuplicateKeyException e) {
            log.info("[ensureTask][资料({}) 的抽取任务被并发创建，改取已存在的那一行]", material.getId());
            return taskMapper.selectByIdempotencyKey(idempotencyKey);
        }
    }

    /**
     * 收尾任务行
     *
     * <p>🔴 用 {@code LambdaUpdateWrapper} 而不是 {@code updateById}，有两个理由，缺一个都不成立：
     * ① {@code WHERE} 里必须带 {@code worker_id}。这一行有可能已经被 {@link #claim} 强制释放、
     * 并由<b>另一个</b> worker 抢走了（阈值定得比一次真实抽取还短时会发生），
     * 那时本次的收尾不该覆盖别人的状态。影响行数为 0 就是这个意思，记一条 WARN ——
     * 而 {@code updateById} 只按主键更新，它<b>看不出</b>这件事，会安静地把新 worker 的
     * RUNNING 改成旧 worker 的 SUCCESS。
     * ② 「没有错误」必须能写进去。MP 的默认字段策略是 NOT_NULL，
     * {@code updateById} 会把值为 null 的字段整个从 UPDATE 里剔掉 ——
     * 于是「上一次失败的错误信息」会一直挂在一条<b>已经成功</b>的任务上，
     * 而前端正是拿这一列显示失败原因的。
     *
     * <p>⚠️ 清空写的是<b>空串</b>不是 NULL：与 {@code qlzg_material.extract_error} 保持同一口径
     * （那一列因为 {@code survey_location} 挂着 {@code JacksonTypeHandler}、
     * 而 {@code LambdaUpdateWrapper.set()} <b>不走</b>字段的 typeHandler，只能用 {@code updateById}，
     * 于是只能用空串清空）。两列都是「这东西为什么不在好状态上」，
     * 一份用 NULL 一份用空串的话，下一个人会以为这个差别有意义。
     * 判空一律用 {@code StrUtil.isBlank}，前端一律用真值判断，空串与 NULL 行为一致。
     */
    private void finishTask(Long taskId, String workerId, QlzgTaskStatusEnum status, String errorMsg) {
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<QlzgTaskDO> wrapper = new LambdaUpdateWrapper<QlzgTaskDO>()
                .set(QlzgTaskDO::getStatus, status.getStatus())
                .set(QlzgTaskDO::getFinishedAt, now)
                .set(QlzgTaskDO::getHeartbeatAt, now)
                .set(QlzgTaskDO::getErrorMsg,
                        errorMsg != null ? StrUtil.maxLength(errorMsg, 1900) : StrUtil.EMPTY)
                .eq(QlzgTaskDO::getId, taskId)
                .eq(QlzgTaskDO::getWorkerId, workerId);
        // 🔴 只有成功才推满进度：失败时保留原值，
        //    否则「抽到一半崩了」在面板上显示成 100% + 红色，两个信号互相打脸
        if (status == QlzgTaskStatusEnum.SUCCESS) {
            wrapper.set(QlzgTaskDO::getProgress, 100);
        }
        if (taskMapper.update(null, wrapper) == 0) {
            log.warn("[finishTask][任务({}) 的收尾没有生效 —— worker({}) 已不再是它的持有者，"
                            + "说明有另一个 worker 在同时抽同一份资料。本次结果被丢弃]",
                    taskId, workerId);
        }
    }

    // ==================== 资料行的抽取状态 ====================

    private void markExtractRunning(QlzgMaterialDO material) {
        QlzgMaterialDO update = new QlzgMaterialDO();
        update.setId(material.getId());
        update.setExtractStatus(QlzgExtractStatusEnum.RUNNING.getStatus());
        materialMapper.updateById(update);
    }

    private void markExtractFailed(QlzgMaterialDO material, String reason) {
        QlzgMaterialDO update = new QlzgMaterialDO();
        update.setId(material.getId());
        update.setExtractStatus(QlzgExtractStatusEnum.FAILED.getStatus());
        update.setExtractError(StrUtil.maxLength(reason, 990));
        materialMapper.updateById(update);
    }

    /**
     * 🔴 判为「按规则跳过」，不是失败
     *
     * <p>{@code extract_error} 里写清是<b>为什么</b>跳的：用户看到「文件过大已跳过」
     * 需要知道界线在哪，否则他会去试 49 MB、48 MB……
     * 而「这份文件仍然可以正常下载与归档，只是搜不到里面的字」这句话也必须说 ——
     * 不说的话用户会以为这份资料坏了。
     */
    private void markExtractSkippedTooLarge(QlzgMaterialDO material, long fileSize) {
        QlzgMaterialDO update = new QlzgMaterialDO();
        update.setId(material.getId());
        update.setExtractStatus(QlzgExtractStatusEnum.SKIPPED_TOO_LARGE.getStatus());
        update.setExtractError(StrUtil.format("文件 {} MB，超过 {} MB 的抽取上限，已按规则跳过正文抽取。"
                        + "这份资料仍然可以正常下载、归档与出现在附件清单里，只是无法全文检索与溯源定位。"
                        + "需要检索里面的内容时，请拆分成若干份小于 {} MB 的文件重新上传",
                fileSize / 1024 / 1024, MAX_EXTRACT_BYTES / 1024 / 1024,
                MAX_EXTRACT_BYTES / 1024 / 1024));
        if (material.getFileSize() == null) {
            update.setFileSize(fileSize);
        }
        materialMapper.updateById(update);
        log.info("[markExtractSkippedTooLarge][资料({}) 体量 {} 字节超过上限，跳过抽取]",
                material.getId(), fileSize);
    }

    // ==================== 内部类型 ====================

    /**
     * 一次抽取的结果
     */
    private static class ExtractResult {
        private String text = StrUtil.EMPTY;
        private String sha256;
        private String mimeType;
        private Integer pageCount;
        private LocalDateTime surveyTime;
        private Map<String, Object> surveyLocation;
        private boolean truncated;
        /**
         * 🔴 流是否被读到了 EOF
         *
         * <p>只有为 true 时 {@link #sha256} 才是<b>整份文件</b>的摘要。
         * 类型探测只读前几 KB 就返回的话，摘要是残缺的 ——
         * 而残缺摘要比客户端的声明更坏：它会让下一次秒传命中一个不存在的内容。
         */
        private boolean streamFullyRead;
    }

    /**
     * 记录「有没有读到 EOF」的摘要流
     *
     * <p>🔴 不用 {@code hutool} 的 {@code CountingInputStream} 数字节数再与 {@code fileSize} 比：
     * 那个比法在 {@code fileSize} 本身不准时（前端报的数、或 HEAD 失败的兜底值）会误判，
     * 而 EOF 是流自己说的事实，不依赖任何一个外部数字。
     *
     * <p>🔴 <b>并且它【必须】对外宣称不支持 mark/reset</b> —— 这三个覆写是本类存在的第二个理由，
     * 少了它们，算出来的 sha256 是错的（实测 2026-11-05，一份 37273 字节的 docx 摘要成了
     * 76209 字节的产物）：
     * <ol>
     *   <li>{@link cn.enlev.ainb.module.infra.framework.file.core.client.FileClient#getContentStream}
     *       的 default 实现是 {@code new ByteArrayInputStream(getContent(path))}，
     *       而 {@code ByteArrayInputStream#markSupported()} 返回 <b>true</b>。
     *       真流式的只有 {@code S3FileClient}（它的流架在 HTTP 连接上，不支持 mark）。</li>
     *   <li>{@code FilterInputStream} 把 {@code markSupported} / {@code mark} / {@code reset}
     *       <b>原样透传</b>给底层流，{@code DigestInputStream} 也不例外。</li>
     *   <li>Tika 的 {@code AutoDetectParser} 只在流<b>不</b>支持 mark 时才自己包一层
     *       {@code BufferedInputStream}。支持 mark 就直接在同一条流上来回跳 ——
     *       类型探测那一轮实测 <b>10 次 mark + 10 次 reset</b>。</li>
     *   <li>{@code MessageDigest} 是<b>单向累加</b>的，没有回退。于是同一段字节被喂进去多次，
     *       摘要与文件内容再无关系。</li>
     * </ol>
     *
     * <p>⚠️ 后果不是「一个数字不对」这么轻：{@code extractAndUpdate} 见到
     * 「服务端摘要 != 客户端声明」就<b>覆写</b> {@code qlzg_material.sha256}、并往
     * {@code extract_error} 写一句「请核对这份资料是不是委托方要的那一份」——
     * 客户端声明的摘要本来是<b>对的</b>，这句话是对用户的假指控；而 {@code idx_tenant_sha256}
     * 的秒传/查重、溯源快照与归档清单里那个用于逐字节比对的 sha256 也一起被污染。
     * 影响面是<b>除 S3 以外的全部存储</b>（LOCAL / DB / FTP / SFTP），
     * 也就是私有化部署的默认形态 —— 每一次上传都中招，而正文抽取完全正常（703 字符两边一致），
     * 所以它不会以「抽不出字」的形式暴露。
     *
     * <p>🔴 {@code reset()} 选择<b>抛</b>而不是静默 no-op：静默 no-op 会让调用方以为回退成功了、
     * 从当前位置继续读，得到一份<b>解析结果都不对</b>的资料，那比一句响亮的异常坏得多。
     * 这也正是 {@code Files.newInputStream} 那一家（{@code ChannelInputStream}）的行为，
     * 而实测把底层流换成它就一切正常：mark/reset 调用数归零、Tika 自己在摘要层<b>之上</b>
     * 包了缓冲、每字节只经过 {@code MessageDigest} 一次、摘要与本地 {@code sha256sum} 一致。
     *
     * <p>⚠️ 包级可见（不是 private）是为了让 {@code QlzgMaterialDigestStreamTest} 能直接拿它
     * 跑一遍真的 Tika —— 那个守卫钉的就是「摘要流不许被 mark/reset 穿透」，
     * 绕开这个类去测就等于没测。
     */
    static class EofTrackingDigestInputStream extends DigestInputStream {

        private boolean eofReached;

        EofTrackingDigestInputStream(InputStream in, MessageDigest digest) {
            super(in, digest);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b == -1) {
                eofReached = true;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n == -1) {
                eofReached = true;
            }
            return n;
        }

        /**
         * 🔴 恒为 false，<b>与底层流是不是 {@code ByteArrayInputStream} 无关</b>：
         * 底层可能确实支持回退，但摘要层不能跟着回退，所以对上层就必须说不支持。
         * 这句 false 是逼 Tika 在<b>我们之上</b>包缓冲的唯一手段。
         */
        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public void mark(int readlimit) {
            // 刻意什么都不做：{@link FilterInputStream} 的默认实现也是 no-op，
            // 而这里连「记一个位置」都不能记 —— 记了就会被 reset() 用，见类注释
        }

        @Override
        public void reset() throws IOException {
            throw new IOException("摘要流不支持 mark/reset："
                    + "MessageDigest 无法回退，回退会让同一段字节被重复计入 sha256");
        }

        boolean isEofReached() {
            return eofReached;
        }

    }

}
