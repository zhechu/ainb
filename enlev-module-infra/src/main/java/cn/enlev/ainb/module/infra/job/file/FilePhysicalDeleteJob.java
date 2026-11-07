package cn.enlev.ainb.module.infra.job.file;

import cn.enlev.ainb.framework.quartz.core.handler.JobHandler;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.infra.api.file.FileRetentionChecker;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.utils.FilePathUtils;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件延迟物理删除 Job —— 把「逻辑删记录」与「真删字节」拆成两步的第二步
 *
 * <h3>为什么要有这个 Job（方案 §5.2 B9 第 ② 步 / §11.12 G-09）</h3>
 * {@code FileServiceImpl.deleteFile} 现在<b>只</b>把 {@code infra_file} 那一行标成
 * {@code deleted = 1}，字节留在对象存储里，由本 Job 在延迟窗口之后再回收。
 * 这么做的全部理由是<b>误删可救</b>：窗口内把那一行的 {@code deleted} 改回 0
 * 就是一次完整的撤销，一个字节都没动过。
 *
 * <p>🔴 而「立即物删、只是把顺序调对」是不够的。顺序调对之后失败态确实从
 * 「记录还在、字节没了」变成了「记录没了、字节还在」—— 但那只是把<b>不可逆</b>
 * 变成了<b>可重试</b>：用户点错一次删除，接口 200、记录消失、字节同时消失，
 * 谁也没有第二次机会。B9 要的是第二次机会。
 *
 * <h3>🔴 删字节之前要【再问一遍】保留期锁，不能只信逻辑删那一刻的答案</h3>
 * {@code FileServiceImpl#deleteFile} 在逻辑删之前问过一遍全部 {@link FileRetentionChecker}，
 * 而那次回答<b>只在那一刻有效</b>：档案状态是会变的，字节却是 7 天后才销毁的。
 * 一条完全可达的路径是 —— 某份资料文件在项目下<b>只有草稿报告</b>时被删掉
 * （锁如实放行：「还没出过报告的项目，资料删错了要能删」），第二天那份报告<b>定稿</b>，
 * 于是这个文件从此就是法第 29 条意义上的档案本体；窗口一到，本 Job 把它的字节销毁，
 * <b>不可撤销</b>，而库里那一行 {@code deleted = 1} 与一次正常删除长得一模一样。
 *
 * <p>⚠️ 同一条路还有另外两个入口：这道锁是后加的，<b>存量</b>的 {@code deleted = 1} 行
 * 从来没被它看过一眼；而将来任何人再开一个「改 {@code deleted} 的写路径」也会绕开它。
 * 所以判据落在<b>销毁那一刻</b>而不是<b>标记那一刻</b> ——
 * 延迟窗口的全部意义就是「留出一段时间让状态说清楚」，
 * 窗口结束时不再问一次，那段时间就白留了。
 *
 * <h3>🔴 代价必须写在明面上</h3>
 * 窗口内直连对象存储的那个 URL 仍然取得到字节（走后端中转的
 * {@code /infra/file/{configId}/get/**} 已经取不到了 —— 它按 {@code deleted = 0} 查记录）。
 * 公共读的桶上这是一段真实的暴露期，而本系统里存的是身份证扫描件、评估报告这类东西。
 * 所以窗口<b>必须</b>是运维看得见、改得动的一个值 —— 它配在 {@code infra_job.handler_param}
 * 上（「基础设施 → 定时任务」页面里直接可见可改），不是埋在某个 yaml 里。
 * 需要「删了就真没了」的部署，把它设成 {@code 0}。
 *
 * <h3>参数</h3>
 * <ul>
 *   <li>留空 —— 用默认 {@value #DEFAULT_DELAY_DAYS} 天（方案 §11.12 的原话）</li>
 *   <li>{@code 0} —— 不留窗口，下一轮就把字节删掉（仍然不是「立即」，最多等一个调度周期）</li>
 *   <li>{@code 1}…{@value #MAX_DELAY_DAYS} —— 自定义天数</li>
 * </ul>
 *
 * <p>🔴 参数不合法时<b>一条都不删</b>并返回 {@code 参数不合法：…}，绝不「退而求其次用默认值」。
 * 那是本仓定时任务的一致口径（{@code StorageSnapshotJob} 同样如此）：
 * 一个静默生效的兜底值会让运维以为自己配的是 30 天、实际跑的是 7 天，
 * 而这里的偏差方向是<b>提前销毁</b>。
 *
 * <h3>🔴 为什么不用 {@code @TenantJob}</h3>
 * {@code FileDO} 带 {@code @TenantIgnore}，这张表对租户插件整表跳过；
 * 而待删的行里有相当一部分 {@code tenant_id} 是 NULL（{@code FileMapper#selectOrphanCount}
 * 数的那批无主行）—— 按租户遍历永远轮不到它们，于是它们会一直躺在库里、
 * 字节一直占着存储、谁也不会去删。本 Job 一次跨租户捞完。
 *
 * <h3>失败处置</h3>
 * 一个文件删不掉不影响其余文件（与 {@code StorageSnapshotJob} 的
 * {@code oneTenantFailureDoesNotStopTheOthers} 同一条纪律）。
 * 失败的那一行<b>留在库里</b>，下一轮重试 —— 这正是「先删字节、后删行」那个顺序的好处：
 * 行还在就意味着这件事还没做完，看得见、也追得回来。
 *
 * @author 走进新时代
 */
@Slf4j
@Component
public class FilePhysicalDeleteJob implements JobHandler {

    /**
     * 默认延迟窗口（天）。方案 §11.12 第 ② 步写的是「默认 7 天」
     */
    static final int DEFAULT_DELAY_DAYS = 7;

    /**
     * 窗口上限（天）
     *
     * <p>🔴 挡的不是「配得太大」，是「配成了一个永远删不掉的状态」。
     * 填 {@code 99999} 的后果是字节永远留着、存储账单永远涨，而界面上
     * 这个 Job 每次都返回「本次删除 0 个」—— 看起来是「没有待删的文件」，
     * 实际是「一条都轮不到」。365 天已经远超任何误删的后悔期。
     */
    static final int MAX_DELAY_DAYS = 365;

    /**
     * 单次执行最多处理多少行
     *
     * <p>不一次全捞：历史积压 + 对象存储连不上的组合会把一轮拖成几十分钟，
     * 而这个 Job 上挂着 {@code @DisallowConcurrentExecution}，拖久了会把后面每一轮都堵死。
     * 捞满了就在摘要里说一句「可能还有积压」，让运维看得见，下一轮接着捞。
     */
    static final int BATCH_LIMIT = 500;

    @Resource
    private FileMapper fileMapper;

    @Resource
    private FileConfigService fileConfigService;

    /**
     * 🔴 用 {@link ObjectProvider} 而不是 {@code List<FileRetentionChecker>}，与
     * {@code FileServiceImpl} 同一个理由：一个实现都没有时必须注入成功，
     * 而 infra 是<b>被</b>依赖的一方，不该要求「必须有人实现我这个 SPI」
     */
    @Autowired
    private ObjectProvider<FileRetentionChecker> retentionCheckers;

    @Override
    @TenantIgnore
    public String execute(String param) {
        int delayDays;
        try {
            delayDays = resolveDelayDays(param);
        } catch (IllegalArgumentException ex) {
            log.error("[execute][参数({}) 不合法：{}]", param, ex.getMessage());
            return "参数不合法：" + ex.getMessage();
        }

        LocalDateTime deadline = LocalDateTime.now().minusDays(delayDays);
        List<FileDO> pending = fileMapper.selectPendingPhysicalDelete(deadline, BATCH_LIMIT);
        if (pending.isEmpty()) {
            return "窗口 " + delayDays + " 天，没有待回收的文件";
        }

        // 🔴 销毁前复检保留期锁，理由见类注释那一节：逻辑删那一刻的答案已经过期了
        Map<Long, String> retained = findRetentionLocked(pending);

        int deleted = 0;
        int failed = 0;
        for (FileDO file : pending) {
            if (retained.containsKey(file.getId())) {
                continue;
            }
            if (deleteOne(file)) {
                deleted++;
            } else {
                failed++;
            }
        }
        if (!retained.isEmpty()) {
            // 🔴 这条 WARN 每轮都会打，而【这是对的】：它说的是「有一个文件已经逻辑删了、
            //    但它是档案，只有这道锁在拦着不可逆的销毁」。那是一件需要人来定的事 ——
            //    运维的处置就是把那一行的 deleted 改回 0（延迟窗口本来就是为这个设计的），
            //    或者确认这份档案确实不再需要保留。只打一次的话，第 8 天它就没人记得了
            log.warn("[execute][🔴 有 {} 个待回收文件被档案保留期挡住，本轮没有销毁它们：{}]",
                    retained.size(), retained);
        }
        String backlog = pending.size() >= BATCH_LIMIT
                ? "（本次已到上限 " + BATCH_LIMIT + " 条，可能还有积压，下一轮继续）" : "";
        String retainedText = retained.isEmpty() ? "" : "、档案保留期挡住 " + retained.size() + " 个";
        String result = "窗口 " + delayDays + " 天，物理删除 " + deleted + " 个、失败 " + failed + " 个"
                + retainedText + backlog;
        log.info("[execute][{}]", result);
        return result;
    }

    /**
     * 这批待回收的文件里，有哪些此刻正被业务侧的保留期锁着
     *
     * <p>🔴 <b>按 {@code tenant_id} 分组、逐租户去问</b>，而不是在 {@code @TenantIgnore} 里一把问完：
     * 忽略租户时 qlzg 那几条查询会变成<b>全租户扫描</b>，
     * 于是一来 {@code qlzg_archive} 的保留期扫描随租户数线性放大（那张表按法第 29 条要存 30 年），
     * 二来租户 A 的文件会被租户 B 的档案锁住 —— 而那是一种数据错误，
     * 把它表现成「删不掉」等于永久藏起来。
     *
     * <p>⚠️ {@code TenantUtils.execute} 会<b>强制</b>把 ignore 置回 {@code false}
     * （它自己的注释就写着这句），所以在外层 {@code @TenantIgnore} 之下调用是安全的。
     *
     * <p>🔴 {@code tenant_id} 为空的行是唯一的例外：它没有归属，问谁都不对。
     * 这一支用 {@code executeIgnore} 跨租户问一遍，也就是<b>宁可多锁</b> ——
     * 多锁的后果是那一行一直留着（摘要里看得见、WARN 里数得清），
     * 少锁的后果是一份档案的字节没了。这两个代价不在一个量级上。
     * （这批无主行是脚本 01 给 {@code infra_file} 补 {@code tenant_id} 之前的存量，
     * 而 qlzg 是新模块，正常情况下它们不可能出现在任何归档清单里 ——
     * 真出现了就说明有人手改过清单，那更该拦下来。）
     */
    private Map<Long, String> findRetentionLocked(List<FileDO> pending) {
        Map<Long, List<Long>> byTenant = new LinkedHashMap<>();
        List<Long> orphans = new ArrayList<>();
        for (FileDO file : pending) {
            if (file.getTenantId() == null) {
                orphans.add(file.getId());
            } else {
                byTenant.computeIfAbsent(file.getTenantId(), key -> new ArrayList<>()).add(file.getId());
            }
        }

        Map<Long, String> locked = new LinkedHashMap<>();
        byTenant.forEach((tenantId, ids) ->
                TenantUtils.execute(tenantId, () -> askCheckers(ids).forEach(locked::putIfAbsent)));
        if (!orphans.isEmpty()) {
            TenantUtils.executeIgnore(() -> askCheckers(orphans)).forEach(locked::putIfAbsent);
        }
        return locked;
    }

    /**
     * 问一遍容器里全部检查器
     *
     * <p>🔴 判 {@code null} 而不是假定实现守约，与 {@code FileServiceImpl#validateNotRetentionLocked}
     * 同一条纪律：一个返回 {@code null} 的实现不该把这里变成一次 NPE，
     * 而 NPE 会让<b>整轮 Job</b> 失败 —— 那一批里本该被正常回收的文件也跟着不删了
     */
    private Map<Long, String> askCheckers(Collection<Long> ids) {
        Map<Long, String> locked = new LinkedHashMap<>();
        retentionCheckers.orderedStream().forEach(checker -> {
            Map<Long, String> found = checker.findLockedFiles(ids);
            if (found != null) {
                found.forEach(locked::putIfAbsent);
            }
        });
        return locked;
    }

    /**
     * 删一个文件：先删字节、再删行
     *
     * <p>🔴 顺序不能反，理由写在 {@link FileMapper#deletePhysicallyById} 上：
     * 反过来（先删行）一旦物删失败，那一行就再也没人找得到了 ——
     * 字节永远留在桶里、永远算不进任何一张账单，连「无主文件」那条 WARN 都数不到它。
     *
     * <p>⚠️ 字节删不掉就<b>不</b>删行，让下一轮重试。对象存储的删除对不存在的对象是幂等的，
     * 所以「上一轮其实删成功了、只是响应丢了」这种情况重试一次是无害的。
     *
     * @return 这一行是否已经彻底处理完（字节删掉且行删掉）
     */
    private boolean deleteOne(FileDO file) {
        try {
            // 与 FileServiceImpl.deleteFile 同一道校验：库里被人改坏过的 path 不许拿去删对象存储，
            // 否则一次「清理」会变成对桶里其他对象的越界删除
            FilePathUtils.validatePath(file.getPath());
            FileClient client = fileConfigService.getFileClient(file.getConfigId());
            if (client == null) {
                // 🔴 配置行没了不等于字节没了 —— 那些字节还在某个桶里，只是我们够不着了。
                //    这种情况下【绝不能】把行删掉：删了就再也没有 path 与 config_id 可查，
                //    一笔永久无法定位的存储泄漏。留着，让运维在摘要里看见失败数
                log.error("[deleteOne][文件({}) 的存储配置({}) 已不存在，字节无法回收，保留记录]",
                        file.getId(), file.getConfigId());
                return false;
            }
            client.delete(file.getPath());
            fileMapper.deletePhysicallyById(file.getId());
            return true;
        } catch (Exception ex) {
            log.error("[deleteOne][文件({}) path({}) 物理删除失败，保留记录等下一轮]",
                    file.getId(), file.getPath(), ex);
            return false;
        }
    }

    /**
     * 解析延迟窗口天数
     *
     * <p>🔴 不接受负数：{@code -1} 会让 deadline 跑到<b>未来</b>，
     * 于是「刚刚逻辑删的行」立刻符合 {@code update_time <= deadline} ——
     * 延迟窗口静默变成 0，而摘要里写的还是「窗口 -1 天」，读的人以为它没生效。
     */
    private static int resolveDelayDays(String param) {
        if (StrUtil.isBlank(param)) {
            return DEFAULT_DELAY_DAYS;
        }
        String text = param.trim();
        int days;
        try {
            days = Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("延迟天数必须是一个整数，收到的是「" + text + "」");
        }
        if (days < 0 || days > MAX_DELAY_DAYS) {
            throw new IllegalArgumentException("延迟天数必须在 0…" + MAX_DELAY_DAYS + " 之间，收到的是 " + days);
        }
        return days;
    }

}
