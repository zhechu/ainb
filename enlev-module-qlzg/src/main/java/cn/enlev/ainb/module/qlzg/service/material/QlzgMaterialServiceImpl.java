package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedUrlRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRegisterReqDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApi;
import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialBatchRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialCheckDigestReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialCheckDigestRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialClassifyReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialConfirmRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialMissingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialParagraphRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialPrepareRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialReadUrlRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialTextRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.material.vo.QlzgMaterialUpdateExtReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgMaterialUploadRedisDAO;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgMaterialUploadRedisDAO.BatchSession;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgMaterialUploadRedisDAO.PendingFile;
import cn.enlev.ainb.module.qlzg.enums.QlzgClassifySourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgExtractStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMaterialCategoryEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.hutool.core.io.IoUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_BATCH_CAPACITY_EXCEEDED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_CATEGORY_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_CHECKLIST_ITEM_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_EXTRACT_IN_PROGRESS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_EXTRACT_NOT_RETRYABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_FILE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_FILE_NAME_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_FILE_NOT_VISIBLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_SUBJECT_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_UPLOAD_TOKEN_INVALID;

/**
 * {@link QlzgMaterialService} 的实现
 *
 * <h3>🔴 一次拖拽 = 一个 {@code prepareUpload} + N 个 {@code confirmUpload}（或 {@code uploadRelay}）</h3>
 * 中间夹着客户端自己把字节送进对象存储那一步，服务端<b>不经手字节</b>（§1.9 B4）。
 * 三段之间没有任何共享的内存状态，唯一的纽带是 Redis 里的一次性令牌 ——
 * 所以「传了 20 份、其中 1 份失败」时另外 19 份完全不受影响，
 * 那 1 份单独重试（§13.7.5 第 2 条）。
 *
 * <h3>🔴 计量与业务在同一个事务里（§11.14.1 纪律 ①）</h3>
 * {@link #record} 里那次 {@code fileUsageApi.createFileUsageLog} <b>不</b>开新事务、
 * <b>不</b>被 try-catch 包住。计量写失败就让整笔确认一起回滚 ——
 * 「资料收进来了、账上没这一笔」是<b>永久免费且无痕</b>的，
 * 而「确认失败了、用户重试一次」只是多一次点击。
 *
 * <h3>🔴 令牌在事务内被消费，所以回滚时令牌也没了</h3>
 * 这是刻意的，理由全文见 {@link QlzgMaterialUploadRedisDAO#consumePendingFile}。
 * 一句话：让用户多拖一次，远比让库里多几行谁也说不清的资料便宜。
 *
 * <h3>⚠️ {@code uploadRelay} 是唯一过堆的路径，也是唯一<b>不</b>加 {@code @Transactional} 的方法</h3>
 * 它先把字节写进存储（infra 自己一个事务），再开一个事务落资料行与计量。
 * 反过来的话，一次失败的落库会留下一份<b>没有记录</b>的字节 ——
 * LOCAL 存储下那就是磁盘上一个谁也找不到的文件，而它<b>仍然占着客户的存储配额</b>。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgMaterialServiceImpl implements QlzgMaterialService {

    /**
     * 资料在对象存储里的目录前缀
     *
     * <p>🔴 目录规则是<b>服务端的实现细节</b>，不由前端传（对照 {@code FileApi#presignPutUrl}
     * 与 {@code GET /infra/file/presigned-url} 的分工）。按项目分目录是为了让客户
     * 在自己的桶里能一眼看出「这一坨是启凌智估的资料、属于哪个项目」——
     * 私有化部署的桶是客户自己的，混在一堆 {@code INFRA_COMMON} 里等于没归档。
     */
    private static final String DIRECTORY_PREFIX = "qlzg/material/";

    /**
     * 读取地址的<b>请求</b>有效期（秒）
     *
     * <p>🔴 这是一个<b>请求值</b>，不是承诺值：infra 会把它夹进 {@code [60, 300]}
     * （§1.9 坑 P2 给的区间），实际生效值随响应回来（{@code FilePresignedGetRespDTO#expireSeconds}），
     * 前端要用回来的那个。这里写 300 表示「取区间上限」。
     *
     * <p>⚠️ 上限为什么这么短：签名 URL 会被转发到微信群里，TTL 就是
     * 「转发出去之后还能被陌生人下载多久」的上界。资料里有委托方的营业执照与产权证。
     * 由此带来的一个已知代价是——在浏览器里内嵌预览一份几百页的 PDF 时，
     * 阅读器翻页触发的 Range 请求可能落在 TTL 之外而 403，
     * 此时前端应当重新调一次 presign-get（一次一签，这正是 §1.9 坑 P2 的第 ② 招）。
     * 🔴 不要用「把 TTL 放宽」来解决它：放宽之后那个链接就真的收不回来了。
     */
    private static final int READ_URL_EXPIRE_SECONDS = 300;

    /**
     * 秒传探测时最多核对多少个候选文件
     *
     * <p>🔴 秒传只需要找到<b>一份</b>还在的文件就够了。一个 sha256 下挂了几百行资料
     * 说明这份文件被复用了很多次，那时 IN 20 个 id 与 IN 全部的结果是一样的 ——
     * 前面 20 个里但凡有一个还在就命中了。不封顶的话，
     * 一份被复用 500 次的楼盘照片包会让每次上传都拼一条 500 个 id 的 IN。
     */
    private static final int DEDUP_PROBE_LIMIT = 20;

    @Resource
    private QlzgMaterialMapper materialMapper;

    @Resource
    private QlzgSubjectMapper qlzgSubjectMapper;

    @Resource
    private QlzgProjectService projectService;

    @Resource
    private QlzgSubjectService subjectService;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgChecklistEvaluator checklistEvaluator;

    @Resource
    private QlzgMaterialUploadRedisDAO uploadRedisDAO;

    @Resource
    private QlzgNoGenerator noGenerator;

    @Resource
    private QlzgClientTypeResolver clientTypeResolver;

    @Resource
    private QlzgMaterialExtractService extractService;

    /**
     * 🔴 字段名与 Bean 名（{@code qlzgExtFieldValidator}）刻意一致：{@code @Resource} 先按名字找，
     * 名字对不上才退回按类型找。本模块已经因为「字段名撞了别处的 Bean 名」起不来过一次，
     * 上面那个 {@code qlzgSubjectMapper} 就是那次留下的疤
     */
    @Resource
    private QlzgExtFieldValidator qlzgExtFieldValidator;

    @Resource
    private FileApi fileApi;

    @Resource
    private FileUsageApi fileUsageApi;

    @Resource
    private TransactionTemplate transactionTemplate;

    // ==================== 上传：prepare → 直传 → confirm ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QlzgMaterialPrepareRespVO prepareUpload(QlzgMaterialPrepareReqVO reqVO) {
        Long projectId = reqVO.getProjectId();
        // 🔴 用它返回的项目行，不再单独查一次：「能不能传」这条规则只有 Service 一处实现，
        //    而它的返回值本来就是这个项目
        QlzgProjectDO project = projectService.validateProjectModifiable(projectId);

        // 🔴 序号由 Redis 原子预留，不是「读 MAX 再 +1」。
        //    资料行要到 confirm 才写，所以 MAX 在 prepare 这一刻看不见本次拖拽 ——
        //    两个并发 prepare 读到同一个 MAX 就发出同一个号，而 idx_project_batch 不是唯一键，
        //    数据库不拦。后果正是这一列要防的那件事：时间线上两次拖拽并成「第 3 批」。
        //    库里读出的 MAX 在这里只当【地板】：Redis 清库之后靠它把计数器抬回正确位置。
        //    理由全文见 QlzgRedisKeyConstants#MATERIAL_BATCH_NO_SEQ
        LocalDate batchDate = LocalDate.now();
        Long maxSeq = materialMapper.selectMaxUploadBatchSeq(
                TenantContextHolder.getTenantId(), projectId,
                noGenerator.uploadBatchPrefix(projectId, batchDate));
        long seq = uploadRedisDAO.reserveUploadBatchSeq(projectId, batchDate, maxSeq != null ? maxSeq : 0L);
        String uploadBatchNo = noGenerator.formatUploadBatchNo(projectId, batchDate, seq);

        // 🔴 上传端在 prepare 时定一次、整批复用：20 次 confirm 若各自判一遍，
        //    换了个浏览器标签页就可能判出不同的端，
        //    于是面板上出现「第 2 批 · web 传了 15 份、desktop 传了 5 份」
        String clientType = clientTypeResolver.resolve().getClientType();
        List<QlzgMaterialPrepareReqVO.File> files = reqVO.getFiles();

        String batchToken = newToken();
        BatchSession session = new BatchSession()
                .setProjectId(projectId)
                .setUploadBatchNo(uploadBatchNo)
                .setBatchDate(batchDate)
                .setUserId(SecurityFrameworkUtils.getLoginUserId())
                .setCapacity(files.size())
                .setClientType(clientType);

        // 🔴 presign 支持与否「探一次」而不是每个文件探一次：
        //    非 S3 存储下它必然抛 UnsupportedOperationException，
        //    20 个文件抛 20 次只是 20 条一样的 WARN。
        //    ⚠️ 刻意【不】跨请求缓存这个结论 —— 管理员可以在运行时把主存储从 LOCAL 换成 S3，
        //    缓存下来一个 false 就等于「此后永远不再直传」，而要重启才会好
        boolean presignSupported = true;
        List<QlzgMaterialPrepareRespVO.Item> items = new ArrayList<>(files.size());
        for (int index = 0; index < files.size(); index++) {
            QlzgMaterialPrepareReqVO.File file = files.get(index);
            // 🔴 文件名先校验、先拆，且【在分支之前】：秒传命中不调 FileApi、
            //    中转分支不走 presign，把校验放进任何一个分支里都会漏掉另一条路。
            //    放在这儿还意味着「非法名」在整批的最前面就被拦下，
            //    而不是等第 7 份文件传完了才报第 3 份的名字有问题。
            StorageLocation location = resolveStorageLocation(file.getFileName(), projectId);
            QlzgMaterialPrepareRespVO.Item item = new QlzgMaterialPrepareRespVO.Item();
            item.setIndex(index);
            item.setFileName(file.getFileName());

            PendingFile pending = new PendingFile()
                    .setBatchToken(batchToken)
                    .setIndex(index)
                    .setProjectId(projectId)
                    .setUserId(session.getUserId())
                    .setFileName(file.getFileName())
                    .setMimeType(file.getMimeType())
                    .setSha256(normalizeSha256(file.getSha256()))
                    .setDeclaredSize(file.getFileSize());

            FileRespDTO reusable = findReusableFile(pending.getSha256());
            String pendingToken = newToken();
            if (reusable != null) {
                // 🔴 秒传命中：不下发 uploadUrl，也不下发 fileId。
                //    fileId 一旦到了前端手里，confirm 就可以拿任意一个 id 来，
                //    而「把 A 项目的文件挂到 B 项目」这件事两边都不报错
                pending.setKind(PendingFile.KIND_REUSE)
                        .setFileId(reusable.getId())
                        .setConfigId(reusable.getConfigId())
                        .setPath(reusable.getPath())
                        .setUrl(reusable.getUrl());
                item.setDedup(true).setReuseToken(pendingToken);
                log.info("[prepareUpload][文件({}) 秒传命中，复用 fileId({})]", file.getFileName(), reusable.getId());
            } else {
                pending.setKind(PendingFile.KIND_UPLOAD);
                item.setDedup(false).setUploadToken(pendingToken);
                if (presignSupported) {
                    try {
                        FilePresignedUrlRespDTO presigned =
                                fileApi.presignPutUrl(location.name(), location.directory());
                        pending.setConfigId(presigned.getConfigId())
                                .setPath(presigned.getPath())
                                .setUrl(presigned.getUrl());
                        item.setUploadUrl(presigned.getUploadUrl())
                                .setPath(presigned.getPath())
                                .setUrl(presigned.getUrl())
                                .setConfigId(presigned.getConfigId());
                    } catch (UnsupportedOperationException e) {
                        // 🔴 不是异常分支，是私有化部署的常态：那四种存储物理上没有 presign 接口。
                        //    uploadUrl 留空，前端据此改走 POST /qlzg/material/upload-relay
                        presignSupported = false;
                        log.warn("[prepareUpload][当前主存储不支持预签名直传，本批 {} 份资料改走服务端中转。"
                                + "配上对象存储（S3 兼容）即可由浏览器直传，不再过 JVM 堆]", files.size());
                    }
                }
            }
            uploadRedisDAO.savePendingFile(pendingToken, pending);
            items.add(item);
        }

        // 🔴 批次会话最后写：它是 confirm 的入口，先写它的话，
        //    中途抛错会留下一个「能 confirm 但没有待发文件」的批次
        uploadRedisDAO.saveBatchSession(batchToken, session);

        QlzgMaterialPrepareRespVO respVO = new QlzgMaterialPrepareRespVO();
        respVO.setBatchToken(batchToken);
        respVO.setUploadBatchNo(uploadBatchNo);
        respVO.setBatchDate(batchDate);
        respVO.setCapacity(session.getCapacity());
        respVO.setClientType(clientType);
        respVO.setItems(items);
        log.info("[prepareUpload][项目({}) 开出批次({})，声明 {} 份，直传={}]",
                projectId, uploadBatchNo, files.size(), presignSupported);
        return respVO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QlzgMaterialConfirmRespVO confirmUpload(QlzgMaterialConfirmReqVO reqVO) {
        PendingFile pending = consumeToken(reqVO.getToken());
        BatchSession session = loadSession(pending);
        QlzgProjectDO project = validateWritable(pending, session);

        ClassifyInput classify = new ClassifyInput(reqVO.getSubjectId(), reqVO.getCategory(),
                reqVO.getChecklistItemCode(), reqVO.getRemark());
        validateClassify(classify, project);

        // 🔴 非容量的校验都做完了才 INCR：INCR 是不可回滚的（Redis 不在事务里），
        //    先占号再校验的话，一个填错的清单项码就白白烧掉本批的一个名额
        long confirmed = uploadRedisDAO.nextConfirmSeq(pending.getBatchToken());
        if (session.getCapacity() != null && confirmed > session.getCapacity()) {
            throw exception(MATERIAL_BATCH_CAPACITY_EXCEEDED, session.getCapacity(), confirmed - 1);
        }

        ResolvedFile resolved = PendingFile.KIND_REUSE.equals(pending.getKind())
                ? resolveReused(pending)
                : resolveUploaded(pending);
        return record(pending, session, project, classify, resolved, confirmed);
    }

    @Override
    public QlzgMaterialConfirmRespVO uploadRelay(String token, MultipartFile file) {
        // 🔴 先消费令牌、后判其它：反过来做的话失败的请求会把令牌留着，
        //    而用户可以拿另一份字节去试同一个令牌 —— 落库的 file_name / sha256
        //    来自 prepare 时的声明，于是资料行上写着一个与字节对不上的名字，两边都不报错
        PendingFile pending = consumeToken(token);
        if (!PendingFile.KIND_UPLOAD.equals(pending.getKind())) {
            // 秒传命中的那一份没有「字节要过堆」这回事，走到这里说明前端把两条路径搞混了
            log.warn("[uploadRelay][令牌({}) 是秒传命中项（kind={}），却走了中转上传。"
                    + "已拒绝：这条路会把一份新字节登记成库里已有的那份]", token, pending.getKind());
            throw exception(MATERIAL_UPLOAD_TOKEN_INVALID);
        }
        BatchSession session = loadSession(pending);
        // 🔴 花字节的成本之前先把便宜的校验做完：项目在这期间被作废的话，
        //    一份 100 MB 的文件会白写进存储、白占客户的存量配额，
        //    而 infra_file 那一行永远挂着（计量行是只追加的，删不得）
        QlzgProjectDO project = validateWritable(pending, session);

        byte[] content;
        try {
            content = IoUtil.readBytes(file.getInputStream());
        } catch (IOException e) {
            log.error("[uploadRelay][读取上传字节失败，令牌({})]", token, e);
            throw exception(MATERIAL_FILE_MISSING);
        }
        // 🔴 名字在这儿重算一次而不是从 PendingFile 里取：FileApi 只收纯文件名，
        //    而 pending 存的是前端给的相对路径。刻意【不】把拆好的两半存进 PendingFile ——
        //    它是 Redis 里的在途状态，加字段会让「升级那一刻还没 confirm 的令牌」读到 null，
        //    表现是升级后一小段时间里所有在途上传都失败。纯函数重算没有这个问题
        StorageLocation location = resolveStorageLocation(pending.getFileName(), pending.getProjectId());
        FileRespDTO uploaded = fileApi.uploadFile(content, location.name(),
                location.directory(), pending.getMimeType(),
                FileBizTypeEnum.QLZG_MATERIAL.getBizType());

        ResolvedFile resolved = new ResolvedFile(uploaded.getId(), uploaded.getConfigId(),
                uploaded.getSize() != null ? uploaded.getSize() : content.length,
                false, FileUsageMeterKindEnum.RELAY);
        // 🔴 落资料行与计量是一个事务，而上面那次写存储不是它的一部分：
        //    写存储先成功、落库后失败时，字节与 infra_file 行都在，
        //    客户确实占了那么多空间，存量快照也算得出来 —— 这是可查的。
        //    反过来（先落库）失败时磁盘上会有一份<b>没有任何记录</b>的文件，那才是查不出来的
        return transactionTemplate.execute(status ->
                record(pending, session, project, ClassifyInput.NONE, resolved,
                        takeCapacitySlot(pending, session)));
    }

    @Override
    public QlzgMaterialCheckDigestRespVO checkDigest(QlzgMaterialCheckDigestReqVO reqVO) {
        String sha256 = normalizeSha256(reqVO.getSha256());
        List<QlzgMaterialDO> candidates = materialMapper.selectListBySha256(sha256);
        QlzgMaterialCheckDigestRespVO respVO = new QlzgMaterialCheckDigestRespVO();
        respVO.setHit(false);
        respVO.setMaterialCount(0);
        if (candidates.isEmpty()) {
            return respVO;
        }
        // 🔴 只数「文件还在、且本机构看得见」的那些：
        //    资料行是弱引用，文件被删掉之后行还在。
        //    照行报 hit=true 的话，桌面客户端会跳过上传，
        //    然后在 confirm 那一步撞上 MATERIAL_FILE_MISSING —— 而它本来能直接传的
        List<FileRespDTO> visible = fileApi.getFileList(candidateFileIds(candidates));
        respVO.setMaterialCount(visible.size());
        if (visible.isEmpty()) {
            return respVO;
        }
        QlzgMaterialDO sample = candidates.stream()
                .filter(item -> Objects.equals(item.getFileId(), visible.get(0).getId()))
                .findFirst()
                .orElse(candidates.get(0));
        respVO.setHit(true);
        respVO.setFileName(sample.getFileName());
        respVO.setFileSize(sample.getFileSize());
        log.debug("[checkDigest][摘要({}) 命中 {} 份可见资料，客户端可跳过上传]", sha256, visible.size());
        return respVO;
    }

    // ==================== 归类 ====================

    @Override
    public Integer classifyMaterials(QlzgMaterialClassifyReqVO reqVO) {
        QlzgMaterialCategoryEnum category = QlzgMaterialCategoryEnum.of(reqVO.getCategory());
        if (category == null) {
            throw exception(MATERIAL_CATEGORY_UNKNOWN, reqVO.getCategory());
        }
        List<Long> ids = reqVO.getIds();
        List<QlzgMaterialDO> materials = materialMapper.selectList(QlzgMaterialDO::getId, ids);
        validateChecklistItemCode(materials, reqVO.getChecklistItemCode());

        // 🔴 走 LambdaUpdateWrapper 而不是 updateById：classify_confidence 必须能写成 SQL NULL，
        //    而 MP 默认的字段策略是 NOT_NULL，updateById 会把 null 字段整个从 UPDATE 里剔掉。
        //    留着一个 0.93 的置信度而来源是 MANUAL，M1 的抽样复核就会把「人的判断」
        //    当成「模型的判断」去复核 —— 两个数在库里都合法，没有任何机制发现它们矛盾。
        //    ⚠️ 这次更新里没有挂 typeHandler 的列（survey_location 不动），所以 set() 是安全的
        LambdaUpdateWrapper<QlzgMaterialDO> wrapper = new LambdaUpdateWrapper<QlzgMaterialDO>()
                .set(QlzgMaterialDO::getCategory, category.getCategory())
                .set(QlzgMaterialDO::getChecklistItemCode, StrUtil.trimToNull(reqVO.getChecklistItemCode()))
                .set(QlzgMaterialDO::getClassifySource, QlzgClassifySourceEnum.MANUAL.getSource())
                .set(QlzgMaterialDO::getClassifyConfidence, null)
                .in(QlzgMaterialDO::getId, ids);
        int updated = materialMapper.update(null, wrapper);
        if (updated < ids.size()) {
            // 🔴 不把差额吞掉：跨租户与已删除的行不在结果里。
            //    返回 true 的话，「勾了 20 份、只改了 12 份」在界面上是一次成功的批量归类
            log.warn("[classifyMaterials][请求归类 {} 份、实际更新 {} 份 —— 差额是跨租户或已删除的行]",
                    ids.size(), updated);
        }
        return updated;
    }

    // ==================== 扩展字段（I29） ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateMaterialExt(QlzgMaterialUpdateExtReqVO reqVO) {
        QlzgMaterialDO material = validateMaterialExists(reqVO.getId());
        // 🔴 本接口里 ext == null 的含义是「清空」，与三个宿主 Save VO 相反，理由见接口注释。
        //    ⚠️ 清的是【能编辑的】那一部分：停用字段与没有定义的键由 normalize 从库里原样带回来，
        //    所以「清空」之后 ext_json 可能不是 {}。一次清空把 30 年档案里的留痕一起抹掉，
        //    比清不干净严重得多（详见 QlzgExtFieldValidator#carryOverReadOnly）
        Map<String, Object> ext = qlzgExtFieldValidator.normalize(
                QlzgEntityTypeEnum.MATERIAL.getType(), reqVO.getExt(), material.getExtJson());

        // 🔴 走 updateById 而不是 LambdaUpdateWrapper.set()：ext_json 挂着 JacksonTypeHandler，
        //    而 wrapper 的 set() 默认不带 typeHandler 映射，一个 Map 会被当成普通参数绑进去。
        //    「清空」在这里是空 Map 不是 SQL NULL，所以 NOT_NULL 字段策略拦不住它 ——
        //    这一列照样进 SET 清单，写成 {}
        QlzgMaterialDO update = new QlzgMaterialDO();
        update.setId(material.getId());
        update.setExtJson(ext);
        materialMapper.updateById(update);
        log.info("[updateMaterialExt][资料({}/{}) 的扩展字段改成 {} 个键]",
                material.getId(), material.getFileName(), ext.size());
    }

    // ==================== 抽取 ====================

    @Override
    public void reExtract(Long id) {
        QlzgMaterialDO material = validateMaterialExists(id);
        QlzgExtractStatusEnum status = QlzgExtractStatusEnum.of(material.getExtractStatus());
        if (status == null || !status.isTerminal()) {
            // 🔴 非终态不等于「正在抽」。PENDING 可能是派发被线程池拒了、派发时没有租户上下文、
            //    JVM 崩在派发之前；RUNNING 可能是占着它的 worker 已经失联。
            //    一律拒的话这些资料永远转圈且一个按钮都点不动，而日志里只有一条 ERROR。
            //    判活看任务行的 worker_id + heartbeat_at，不看本行的 update_time ——
            //    后者会被人工归类这类无关更新刷新，理由全文见接口注释
            if (extractService.hasLiveExtractWorker(id)) {
                throw exception(MATERIAL_EXTRACT_IN_PROGRESS, material.getFileName());
            }
            log.warn("[reExtract][资料({}/{}) 的状态是 {}（非终态），但抽取任务上已经没有活着的 worker "
                    + "—— 判定为卡死，放行重派]", id, material.getFileName(), material.getExtractStatus());
        } else if (status != QlzgExtractStatusEnum.FAILED) {
            // 🔴 必须显式拒绝：extract() 见到任务已是 SUCCESS 就直接返回（正文不是缓存，
            //    重抽会改变段落序号，而 qlzg_provenance.locator 指的就是段落序号）。
            //    静默返回的唯一表现是「点了没反应」，用户会一直点下去
            String reason = status == QlzgExtractStatusEnum.SKIPPED_TOO_LARGE
                    ? "这份资料超过体量上限、按规则跳过了正文抽取（它仍可正常下载与归档，"
                            + "只是搜不到里面的字），文件没变小之前重抽的结果不会变"
                    : "这份资料已有可用正文，而正文的段落序号是溯源定位的落点，"
                            + "重抽会让已归档报告指向错误的段落。要更正请删除后重新上传";
            throw exception(MATERIAL_EXTRACT_NOT_RETRYABLE, material.getFileName(), reason);
        }
        // 🔴 人工点一次就是新的一轮：把自动重试额度归零，并把任务打回 PENDING。
        //    不归零的话三次瞬时故障就把这个按钮永久按死（理由见 resetForManualRetry 的注释）
        extractService.resetForManualRetry(id);
        // 🔴 资料行也打回 PENDING：否则任务已经在跑而面板上还挂着「抽取失败」，
        //    用户会再点一次，而两个信号互相打脸
        QlzgMaterialDO update = new QlzgMaterialDO();
        update.setId(id);
        update.setExtractStatus(QlzgExtractStatusEnum.PENDING.getStatus());
        materialMapper.updateById(update);
        log.info("[reExtract][资料({}/{}) 重新派发正文抽取]", id, material.getFileName());
        extractService.dispatchAsync(id);
    }

    // ==================== 读取 ====================

    @Override
    public QlzgMaterialDO getMaterial(Long id) {
        return materialMapper.selectById(id);
    }

    @Override
    public QlzgMaterialDO validateMaterialExists(Long id) {
        QlzgMaterialDO material = materialMapper.selectById(id);
        if (material == null) {
            throw exception(MATERIAL_NOT_EXISTS);
        }
        return material;
    }

    @Override
    public PageResult<QlzgMaterialDO> getMaterialPage(QlzgMaterialPageReqVO reqVO) {
        return materialMapper.selectPage(reqVO);
    }

    @Override
    public List<QlzgMaterialDO> getMaterialListByProjectId(Long projectId) {
        return materialMapper.selectListByProjectId(projectId);
    }

    @Override
    public List<QlzgMaterialBatchRespVO> getBatchList(Long projectId) {
        List<QlzgMaterialDO> materials = materialMapper.selectListByProjectId(projectId);
        // 🔴 分组而不查批次表：另建一张就多出一个「批次份数与资料行数不一致」的状态，
        //    那个状态没有任何机制会发现，它只是让面板上的数字对不上
        Map<String, QlzgMaterialBatchRespVO> grouped = new LinkedHashMap<>();
        for (QlzgMaterialDO material : materials) {
            QlzgMaterialBatchRespVO batch = grouped.computeIfAbsent(material.getUploadBatchNo(), key -> {
                QlzgMaterialBatchRespVO created = new QlzgMaterialBatchRespVO();
                created.setUploadBatchNo(key);
                created.setFileCount(0);
                created.setTotalSize(0L);
                created.setUnclassifiedCount(0);
                return created;
            });
            batch.setFileCount(batch.getFileCount() + 1);
            batch.setTotalSize(batch.getTotalSize() + (material.getFileSize() != null ? material.getFileSize() : 0L));
            if (StrUtil.isBlank(material.getCategory())) {
                batch.setUnclassifiedCount(batch.getUnclassifiedCount() + 1);
            }
            // 🔴 端只在第一次见到时写：一批资料理论上只会来自一个端
            //    （clientType 在 prepare 时定了一次），但历史数据可能有空值，
            //    后来的非空值把它补上，而不是覆盖成一个更晚的判定
            if (StrUtil.isBlank(batch.getUploaderClientType())
                    && StrUtil.isNotBlank(material.getUploaderClientType())) {
                batch.setUploaderClientType(material.getUploaderClientType());
            }
            LocalDateTime createTime = material.getCreateTime();
            if (createTime != null) {
                if (batch.getFirstCreateTime() == null || createTime.isBefore(batch.getFirstCreateTime())) {
                    batch.setFirstCreateTime(createTime);
                }
                if (batch.getLastCreateTime() == null || createTime.isAfter(batch.getLastCreateTime())) {
                    batch.setLastCreateTime(createTime);
                }
            }
        }
        // 🔴 按时间正序：这是一条时间线，「第 1 批」在最上面。
        //    selectListByProjectId 已经按批次 + 收进时间排过，
        //    这里再排一次是因为分组键的出现顺序取决于第一份资料，
        //    而「同一批里最早那份」不一定是那一批最先被读到的
        List<QlzgMaterialBatchRespVO> result = new ArrayList<>(grouped.values());
        result.sort(Comparator.comparing(QlzgMaterialBatchRespVO::getFirstCreateTime,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return result;
    }

    @Override
    public QlzgMaterialTextRespVO getMaterialText(Long id) {
        QlzgMaterialDO material = validateMaterialExists(id);
        // 🔴 单独一趟只取 text_content：它在 DO 上标了 select = false，
        //    上面那次 validateMaterialExists 拿不到它。两趟加起来也只是两次主键查，
        //    而一趟把 mediumtext 拖进常规查询的话，资料列表页每行都会带上最多 2 MB
        String text = materialMapper.selectTextContentById(id);
        QlzgMaterialTextRespVO respVO = new QlzgMaterialTextRespVO();
        respVO.setId(material.getId());
        respVO.setFileName(material.getFileName());
        respVO.setExtractStatus(material.getExtractStatus());
        respVO.setExtractTerminal(
                QlzgExtractStatusEnum.isTerminalStatus(material.getExtractStatus()));
        respVO.setExtractError(material.getExtractError());
        respVO.setTextContent(text);
        // 🔴 段落数在这里算，不在 Controller 里算，理由见接口注释
        respVO.setParagraphCount(QlzgTextParagraphs.count(text));
        return respVO;
    }

    @Override
    public QlzgMaterialParagraphRespVO getParagraphs(Long id) {
        QlzgMaterialDO material = validateMaterialExists(id);
        String text = materialMapper.selectTextContentById(id);
        List<String> split = QlzgTextParagraphs.split(text);

        QlzgMaterialParagraphRespVO respVO = new QlzgMaterialParagraphRespVO();
        respVO.setId(material.getId());
        respVO.setFileName(material.getFileName());
        respVO.setExtractStatus(material.getExtractStatus());
        respVO.setExtractTerminal(
                QlzgExtractStatusEnum.isTerminalStatus(material.getExtractStatus()));
        respVO.setExtractError(material.getExtractError());
        respVO.setParagraphCount(split.size());
        // 🔴 序号是【下标 + 1】：档案里出现「s0」会让翻档案的人以为漏了一段
        //    （QlzgTextParagraphs 的类注释与本模块的 locator 口径是同一句话）
        List<QlzgMaterialParagraphRespVO.Paragraph> paragraphs = new ArrayList<>(split.size());
        for (int i = 0; i < split.size(); i++) {
            QlzgMaterialParagraphRespVO.Paragraph item = new QlzgMaterialParagraphRespVO.Paragraph();
            item.setNo(i + 1);
            // 🔴 拿到什么就下发什么，在这一层【不再】做任何加工：
            //    split 已经定下了这一段的字面形状（逐行 trim、按换行拼接），
            //    而它会被原样写进 qlzg_provenance.snapshot_text。
            //    在这里再折叠一次空白或换一次引号，就会让选择器上看到的
            //    与落库的那一份差一点 —— 差的那一点在质询现场叫「与原件不符」
            item.setText(split.get(i));
            paragraphs.add(item);
        }
        respVO.setParagraphs(paragraphs);
        return respVO;
    }

    @Override
    public QlzgMaterialReadUrlRespVO getReadUrl(Long id) {
        QlzgMaterialDO material = validateMaterialExists(id);
        FileRespDTO file = requireVisibleFile(material.getFileId());

        QlzgMaterialReadUrlRespVO respVO = new QlzgMaterialReadUrlRespVO();
        respVO.setFileName(material.getFileName());
        respVO.setFileSize(material.getFileSize());
        respVO.setMimeType(StrUtil.blankToDefault(material.getMimeType(), file.getType()));
        // 🔴 计量在 FileServiceImpl#presignGetUrl 那一处落，这里【不再】自己写一行。
        //    同一次点击两行 INTENT，账单上就是收两次钱；而两行除了 presign_id 之外
        //    长得一模一样，对账时其中一行永远匹配不上访问日志，
        //    于是它变成「暂估」——一个看起来完全合理的解释，把重复计费藏起来
        // 🔴 这里【不 catch UnsupportedOperationException】：非 S3 介质的回落已经在
        //    FileServiceImpl#presignGetUrl 内部做掉了 —— 它当场铸一枚一次性中转令牌，
        //    返回的 url 是「那条中转路由 + relay_token」，presigned = false、expireSeconds 照样有值。
        //    ⚠️ 以前这里 catch 住之后回的是【不带令牌的裸 url】，而那条路由的老判据
        //    「存储器不支持 presign 就放行」让它照样能下 —— 那就是缺陷 #111（跨租户匿名下载洞）：
        //    洞的一半在 infra 的判据里，另一半在这里等四处 catch 里，删掉任何一半都堵不上
        FilePresignedGetRespDTO presigned = fileApi.presignGetUrl(file.getUrl(), READ_URL_EXPIRE_SECONDS,
                FileUsagePresignContext.of(FileUsageActionEnum.PREVIEW, material.getId())
                        .setClientType(clientTypeResolver.resolve().getClientType()));
        respVO.setUrl(presigned.getUrl());
        respVO.setPresigned(presigned.isPresigned());
        // 🔴 回填【实际生效】的 TTL，不是这里传进去的那个：infra 会把它夹进 [60, 300] 秒
        //    （§1.9 坑 P2）。前端拿 3600 去算「还能用多久」的话，
        //    用户看到的是「明明没过期却 403」，而后端日志里一切正常
        //    ⚠️ 现在这一列【两种形态都有值】，所以前端判「要不要提示过期」的条件是它非空，
        //       不是 presigned —— 令牌同样会过期，且一次一签（方案 D19③ / #35④）
        respVO.setExpireSeconds(presigned.getExpireSeconds());
        return respVO;
    }

    // ==================== 缺件检测（§11.1.4 → R17） ====================

    @Override
    public QlzgMaterialMissingRespVO getMissingItems(Long projectId) {
        QlzgProjectDO project = projectService.validateProjectExists(projectId);
        List<QlzgMaterialChecklistItem> checklist = categoryService.getMaterialChecklist(project.getCategoryCode());
        List<QlzgSubjectDO> subjects = qlzgSubjectMapper.selectListByProjectId(projectId);
        List<Map<String, Object>> subjectAttrs = new ArrayList<>(subjects.size());
        for (QlzgSubjectDO subject : subjects) {
            if (subject.getAttrs() != null) {
                subjectAttrs.add(subject.getAttrs());
            }
        }
        // 🔴 只数存活的资料行：selectChecklistItemCountMap 走 QueryWrapper，
        //    逻辑删除与租户拦截器都生效，所以删掉一份资料之后它立刻不再算「已到」
        Map<String, Long> presentCounts = materialMapper.selectChecklistItemCountMap(projectId);
        QlzgChecklistEvaluator.Evaluation evaluation = checklistEvaluator.evaluate(checklist,
                Boolean.TRUE.equals(project.getIsStatutory()), subjectAttrs, presentCounts);

        QlzgMaterialMissingRespVO respVO = new QlzgMaterialMissingRespVO();
        respVO.setProjectId(projectId);
        respVO.setCategoryCode(project.getCategoryCode());
        respVO.setStatutory(Boolean.TRUE.equals(project.getIsStatutory()));
        respVO.setRequiredItemCount(evaluation.getRequiredItemCount());
        respVO.setArrivedItemCount(evaluation.getArrivedItemCount());
        List<QlzgMaterialMissingRespVO.MissingItem> items = new ArrayList<>(evaluation.getMissingItems().size());
        for (QlzgChecklistEvaluator.MissingItem missing : evaluation.getMissingItems()) {
            QlzgMaterialMissingRespVO.MissingItem item = new QlzgMaterialMissingRespVO.MissingItem();
            item.setItemCode(missing.getItemCode());
            item.setName(missing.getName());
            item.setLawBasis(missing.getLawBasis());
            item.setRequiredCount(missing.getRequiredCount());
            item.setPresentCount(missing.getPresentCount());
            item.setMissingCount(missing.getMissingCount());
            items.add(item);
        }
        respVO.setMissingItems(items);
        return respVO;
    }

    // ==================== 定稿后补料（R28 披露块） ====================

    @Override
    public List<QlzgMaterialDO> getPostFinalizeMaterials(Long projectId, LocalDateTime finalizedAt) {
        // 🔴 不给默认值：「拿不到定稿时刻就不披露」与「这个项目没有定稿后补料」
        //    在报告上是同一句话，而前者是错的。宁可让它在这里炸出来
        Assert.notNull(finalizedAt, "finalizedAt 不能为空：拿不到首次定稿时刻就不要调本方法");
        projectService.validateProjectExists(projectId);
        return materialMapper.selectListCreatedAfter(projectId, finalizedAt);
    }

    // ==================== 删除 ====================

    @Override
    public void deleteMaterial(Long id) {
        QlzgMaterialDO material = validateMaterialExists(id);
        // 🔴 只删资料行。不连带删 infra_file（字节真实占着存储、且已经计过费），
        //    也不连带删计量行（那是只追加的收费依据，删行等于账上有空洞，
        //    而空洞是无法与「本来就没这笔」区分的）
        materialMapper.deleteById(id);
        log.info("[deleteMaterial][资料({}/{}) 已逻辑删除，文件({}) 与计量行保留]",
                id, material.getFileName(), material.getFileId());
    }

    // ==================== 内部：确认落库 ====================

    /**
     * 🔴 落资料行 + 记计量 + 推项目状态 + 派发抽取 —— confirm 与 uploadRelay 共用
     *
     * <p>两条路径的差别只在字节此刻在谁手里，落库之后的事完全一样。
     * 分成两份实现的话，「秒传命中要不要记计量」「项目状态推到哪一档」这类问题
     * 迟早会有两个答案 —— 而计量那一份答案错了是<b>永久免费且无痕</b>的。
     */
    private QlzgMaterialConfirmRespVO record(PendingFile pending, BatchSession session, QlzgProjectDO project,
                                             ClassifyInput classify, ResolvedFile file, long confirmedCount) {
        QlzgMaterialDO material = new QlzgMaterialDO();
        material.setProjectId(pending.getProjectId());
        material.setSubjectId(classify.subjectId());
        material.setFileId(file.fileId());
        material.setFileName(pending.getFileName());
        material.setFileSize(file.fileSize());
        material.setSha256(pending.getSha256());
        material.setMimeType(pending.getMimeType());
        material.setCategory(classify.category());
        // 🔴 只有真的填了类别才写来源；classify_confidence 一律留 NULL ——
        //    人工归类写 1.0000 会让 M1 的抽样复核把「人的判断」当成「模型的判断」去复核
        if (StrUtil.isNotBlank(classify.category())) {
            material.setClassifySource(QlzgClassifySourceEnum.MANUAL.getSource());
        }
        material.setChecklistItemCode(classify.checklistItemCode());
        material.setRemark(classify.remark());
        material.setExtractStatus(QlzgExtractStatusEnum.PENDING.getStatus());
        material.setUploaderClientType(session.getClientType());
        material.setUploadBatchNo(session.getUploadBatchNo());
        materialMapper.insert(material);

        // 🔴 计量与业务在同一个事务里，不 try-catch、不开新事务（§11.14.1 纪律 ①）
        FileUsageLogCreateReqDTO usage = new FileUsageLogCreateReqDTO();
        usage.setFileId(file.fileId());
        usage.setConfigId(file.configId());
        usage.setBizType(FileBizTypeEnum.QLZG_MATERIAL.getBizType());
        usage.setBizId(material.getId());
        usage.setAction(FileUsageActionEnum.UPLOAD.getAction());
        usage.setDirection(FileUsageDirectionEnum.IN.getDirection());
        // 🔴 秒传命中记 bytes = 0，但这一行<b>必须存在</b>（§11.1.1（一））：
        //    「这个项目的这份资料是从库里复用的」是一条要能查到的事实，
        //    而不是一次没有发生的传输。少这一行的表现是账单对得上、审计对不上
        usage.setBytes(file.dedup() ? 0L : file.fileSize());
        usage.setMeterKind(file.meterKind().getMeterKind());
        usage.setClientType(session.getClientType());
        usage.setUserId(session.getUserId());
        fileUsageApi.createFileUsageLog(usage);

        // 🔴 只从 INIT 往前推一档。资料可以在任何阶段补进来（定稿后补料正是 R28 要披露的），
        //    把 SURVEY / VALUING 的项目拽回 MATERIAL 等于抹掉「已经查勘过了」这个事实
        if (QlzgProjectStatusEnum.INIT.getStatus().equals(project.getStatus())) {
            projectService.updateProjectStatus(project.getId(), QlzgProjectStatusEnum.MATERIAL.getStatus());
        }

        dispatchExtractAfterCommit(material.getId());

        QlzgMaterialConfirmRespVO respVO = new QlzgMaterialConfirmRespVO();
        respVO.setMaterialId(material.getId());
        respVO.setFileName(material.getFileName());
        respVO.setUploadBatchNo(material.getUploadBatchNo());
        respVO.setDedup(file.dedup());
        respVO.setFileSize(material.getFileSize());
        respVO.setExtractStatus(material.getExtractStatus());
        respVO.setExtractTerminal(
                QlzgExtractStatusEnum.isTerminalStatus(material.getExtractStatus()));
        respVO.setConfirmedCount(confirmedCount);
        respVO.setCapacity(session.getCapacity());
        return respVO;
    }

    /**
     * 🔴 在事务<b>提交之后</b>才派发抽取
     *
     * <p>在事务内派发的话，worker 线程的 {@code selectById} 看不到这一行（还没提交），
     * 于是它记一条「资料不存在，跳过抽取」的 WARN 就返回了 ——
     * 而资料行随后提交成功，永远停在 {@code PENDING}。
     * 表现是「传上去了、一直显示解析中」，用户点重新抽取才恢复。
     *
     * <p>⚠️ 没有事务时（理论上不该发生）直接派发，不留悬念。
     */
    private void dispatchExtractAfterCommit(Long materialId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            extractService.dispatchAsync(materialId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                extractService.dispatchAsync(materialId);
            }
        });
    }

    // ==================== 内部：令牌与校验 ====================

    private PendingFile consumeToken(String token) {
        PendingFile pending = uploadRedisDAO.consumePendingFile(token);
        if (pending == null) {
            // 🔴 一次性令牌，取出即销毁。重放会凭空多出资料行 ——
            //    缺件检测的计数被抬高、附件清单里同一份文件出现两次，而这两者都不报错
            throw exception(MATERIAL_UPLOAD_TOKEN_INVALID);
        }
        return pending;
    }

    private BatchSession loadSession(PendingFile pending) {
        BatchSession session = uploadRedisDAO.getBatchSession(pending.getBatchToken());
        if (session == null) {
            log.warn("[loadSession][待发文件的批次会话({}) 已过期，令牌({}) 一并作废]",
                    pending.getBatchToken(), pending.getIndex());
            throw exception(MATERIAL_UPLOAD_TOKEN_INVALID);
        }
        return session;
    }

    /**
     * 判「这一批现在还写不写得进去」：批次是不是本人开的、项目还在不在
     *
     * <p>🔴 用户不匹配时报的是<b>令牌失效</b>而不是「这不是你的批次」：
     * 后者等于确认了「这个令牌属于别人」，而令牌是 24 小时有效的凭据，
     * 泄露一条「它存在且属于谁」的信息没有正当理由。
     */
    private QlzgProjectDO validateWritable(PendingFile pending, BatchSession session) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (!Objects.equals(userId, session.getUserId())) {
            log.warn("[validateWritable][令牌({}) 属于用户({})，当前登录用户是({})，已拒绝]",
                    pending.getBatchToken(), session.getUserId(), userId);
            throw exception(MATERIAL_UPLOAD_TOKEN_INVALID);
        }
        // 🔴 confirm 时再判一次：prepare 与 confirm 之间隔着客户端上传字节的那几十秒，
        //    项目完全可能在这期间被作废。作废之后还能收资料的话，
        //    「作废」这个动作就只是改了个状态字
        return projectService.validateProjectModifiable(session.getProjectId());
    }

    private long takeCapacitySlot(PendingFile pending, BatchSession session) {
        long confirmed = uploadRedisDAO.nextConfirmSeq(pending.getBatchToken());
        if (session.getCapacity() != null && confirmed > session.getCapacity()) {
            throw exception(MATERIAL_BATCH_CAPACITY_EXCEEDED, session.getCapacity(), confirmed - 1);
        }
        return confirmed;
    }

    private void validateClassify(ClassifyInput classify, QlzgProjectDO project) {
        if (classify.subjectId() != null) {
            QlzgSubjectDO subject = subjectService.validateSubjectExists(classify.subjectId());
            if (!Objects.equals(subject.getProjectId(), project.getId())) {
                throw exception(MATERIAL_SUBJECT_MISMATCH, classify.subjectId(), project.getProjectNo());
            }
        }
        if (StrUtil.isNotBlank(classify.category())
                && QlzgMaterialCategoryEnum.of(classify.category()) == null) {
            throw exception(MATERIAL_CATEGORY_UNKNOWN, classify.category());
        }
        if (StrUtil.isNotBlank(classify.checklistItemCode())) {
            List<QlzgMaterialChecklistItem> checklist =
                    categoryService.getMaterialChecklist(project.getCategoryCode());
            if (findChecklistItem(checklist, classify.checklistItemCode()) == null) {
                throw exception(MATERIAL_CHECKLIST_ITEM_UNKNOWN,
                        classify.checklistItemCode(), project.getCategoryCode());
            }
        }
    }

    /**
     * 批量归类时校验清单项码
     *
     * <p>🔴 勾中的资料可能跨项目，而每个项目的品类不同、清单也不同。
     * 所以按项目分组、每个品类只解析一次清单。
     *
     * <p>🔴 这条校验不能省：填错的码会让集合差<b>同时</b>算错两边 ——
     * 它既没补上真正缺的那项，又多出一个不存在的已到项，而两边都不报错。
     */
    private void validateChecklistItemCode(List<QlzgMaterialDO> materials, String checklistItemCode) {
        if (StrUtil.isBlank(checklistItemCode)) {
            return;
        }
        Set<Long> projectIds = new LinkedHashSet<>();
        for (QlzgMaterialDO material : materials) {
            projectIds.add(material.getProjectId());
        }
        Map<Long, QlzgProjectDO> projects = projectService.getProjectMap(projectIds);
        Map<String, List<QlzgMaterialChecklistItem>> checklistCache = new LinkedHashMap<>();
        for (QlzgProjectDO project : projects.values()) {
            List<QlzgMaterialChecklistItem> checklist = checklistCache.computeIfAbsent(
                    project.getCategoryCode(), categoryService::getMaterialChecklist);
            if (findChecklistItem(checklist, checklistItemCode) == null) {
                throw exception(MATERIAL_CHECKLIST_ITEM_UNKNOWN, checklistItemCode, project.getCategoryCode());
            }
        }
    }

    private QlzgMaterialChecklistItem findChecklistItem(List<QlzgMaterialChecklistItem> checklist, String code) {
        if (checklist == null) {
            return null;
        }
        return checklist.stream()
                .filter(item -> Objects.equals(item.getItemCode(), code))
                .findFirst()
                .orElse(null);
    }

    // ==================== 内部：文件定位 ====================

    /**
     * 秒传探测：同租户下有没有内容相同的文件<b>还在</b>
     *
     * <p>🔴 「行在」不等于「文件在」：{@code qlzg_material.file_id} 是弱引用，
     * 文件被删掉之后资料行还在。只按行判命中，客户端会跳过上传，
     * 然后在 confirm 那一步撞上 {@code MATERIAL_FILE_MISSING} —— 而它本来能直接传的。
     * 所以这里必须再问一次 {@code FileApi#getFileList}（它顺带把跨租户的挡掉）。
     */
    private FileRespDTO findReusableFile(String sha256) {
        if (StrUtil.isBlank(sha256)) {
            return null;
        }
        List<QlzgMaterialDO> candidates = materialMapper.selectListBySha256(sha256);
        if (candidates.isEmpty()) {
            return null;
        }
        List<FileRespDTO> visible = fileApi.getFileList(candidateFileIds(candidates));
        return visible.isEmpty() ? null : visible.get(0);
    }

    private Set<Long> candidateFileIds(List<QlzgMaterialDO> candidates) {
        Set<Long> fileIds = new HashSet<>();
        for (QlzgMaterialDO candidate : candidates) {
            if (candidate.getFileId() != null) {
                fileIds.add(candidate.getFileId());
                if (fileIds.size() >= DEDUP_PROBE_LIMIT) {
                    break;
                }
            }
        }
        return fileIds;
    }

    /**
     * 秒传命中：文件已经在库里，只需再确认一次它可见
     *
     * <p>🔴 字节数取自 {@code infra_file.size}（服务端登记值），<b>不</b>取 prepare 时
     * 前端声明的 {@code declaredSize}：声明值能被改成 0 来逃计量，
     * 而这个逃法不报错、不留日志，唯一的症状是月底账单少收了钱。
     */
    private ResolvedFile resolveReused(PendingFile pending) {
        FileRespDTO file = requireVisibleFile(pending.getFileId());
        return new ResolvedFile(file.getId(), file.getConfigId(),
                file.getSize() != null ? file.getSize() : 0L,
                true, FileUsageMeterKindEnum.RELAY);
    }

    /**
     * 直传：客户端已把字节 PUT 进桶，这里 HEAD 一次拿字节数、再补一行 {@code infra_file}
     *
     * <p>🔴 HEAD 抛什么都翻译成 {@code MATERIAL_FILE_MISSING}：可能是客户端没传完就确认了
     * （S3 的 {@code NoSuchKeyException}），也可能是对象存储不可达。
     * 两者的处置对用户来说是同一句「请重新上传」，但原因<b>必须留在日志里</b> ——
     * 前者是前端的问题，后者是运维的问题，只给用户一句一样的话，两边都查不下去。
     */
    private ResolvedFile resolveUploaded(PendingFile pending) {
        if (pending.getConfigId() == null || StrUtil.isBlank(pending.getPath())) {
            // 走到这里说明 prepare 时直传不可用、而前端却调了 confirm 而不是 upload-relay
            log.warn("[resolveUploaded][令牌({}) 是直传项但没有存储位置（configId/path 为空），"
                    + "说明本部署不支持预签名、而前端调错了端点]", pending.getBatchToken());
            throw exception(MATERIAL_FILE_MISSING);
        }
        Long fileSize;
        try {
            fileSize = fileApi.getFileSize(pending.getConfigId(), pending.getPath());
        } catch (Exception e) {
            log.error("[resolveUploaded][文件({}/{}) 取不到字节数 —— 直传可能没完成，或对象存储不可达]",
                    pending.getConfigId(), pending.getPath(), e);
            throw exception(MATERIAL_FILE_MISSING);
        }
        if (fileSize == null) {
            throw exception(MATERIAL_FILE_MISSING);
        }
        FileRegisterReqDTO register = new FileRegisterReqDTO();
        register.setConfigId(pending.getConfigId());
        register.setPath(pending.getPath());
        // 🔴 这里也必须是【纯文件名】：FileServiceImpl#registerFile 同样会调
        //    FilePathUtils#validateFileName（「禁止携带目录路径」），
        //    透传相对路径的话直传分支会在 confirm 这一步炸 —— 而字节此刻已经进桶了，
        //    用户看到的是「传完了却报文件路径不正确」，重传还是同样的错。
        //    文件夹层级不丢：它已经在 prepare 时签进 path 里了
        register.setName(resolveStorageLocation(pending.getFileName(), pending.getProjectId()).name());
        // 🔴 原样回传 prepare 时签出的那个 url，不自己再签一次：
        //    presignGetUrl 是按 url 比对租户的，写时签一个、读时签另一个，两个签名永远对不上
        register.setUrl(pending.getUrl());
        register.setType(pending.getMimeType());
        register.setSize(fileSize);
        register.setBizType(FileBizTypeEnum.QLZG_MATERIAL.getBizType());
        Long fileId = fileApi.registerFile(register);
        // 🔴 记 RELAY 而不是 INTENT：上面那个 fileSize 是【传完之后】HEAD 出来的权威值，
        //    不是签发那一刻的登记值 —— 方案 §1.9 第三步把上行流量的精度明确写成「精确」，
        //    理由正是「服务端 HEAD 对象存储取真实 size（不信前端报的数）」。
        //    标成 INTENT 的后果是这一行永久停在「暂估」：本行没有 presign_id
        //    （PUT 签发不落计量行，只有 presign-get 落），而对账 Job 的捞取条件带
        //    presign_id IS NOT NULL，所以它压根不在对账范围内、永远不会被回填成 RECONCILED。
        //    表现是账单上「上行流量」那一行永远显示未对账，而客户手上那份 OSS 账单
        //    对得上 —— 我们把自己的精确值说成了估算值
        return new ResolvedFile(fileId, pending.getConfigId(), fileSize,
                false, FileUsageMeterKindEnum.RELAY);
    }

    private FileRespDTO requireVisibleFile(Long fileId) {
        if (fileId == null) {
            throw exception(MATERIAL_FILE_MISSING);
        }
        List<FileRespDTO> files = fileApi.getFileList(List.of(fileId));
        if (files.isEmpty()) {
            // 🔴 用 MATERIAL_FILE_NOT_VISIBLE 而不是 FILE_MISSING：这一条要说清是
            //    「这个编号看不见」，而 FILE_MISSING 说的是「直传没收到确认」
            throw exception(MATERIAL_FILE_NOT_VISIBLE, fileId);
        }
        return files.get(0);
    }

    // ==================== 内部：小工具 ====================

    /**
     * 🔴 摘要统一小写去空白
     *
     * <p>MySQL 的 {@code utf8mb4_unicode_ci} 不区分大小写，所以查得到；
     * 但 {@code sha256} 会被写进溯源快照与归档清单，那两处是逐字节比对的。
     * 库里同时存在大写与小写两份的话，「同一份文件」在档案里看起来是两份。
     */
    private String normalizeSha256(String sha256) {
        return StrUtil.isBlank(sha256) ? null : sha256.trim().toLowerCase();
    }

    private String newToken() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 归类入参。🔴 中转上传刻意<b>没有</b>这一组字段（{@link ClassifyInput#NONE}），
     * 理由见 {@code QlzgMaterialService#uploadRelay} 的注释
     */
    private record ClassifyInput(Long subjectId, String category, String checklistItemCode, String remark) {

        static final ClassifyInput NONE = new ClassifyInput(null, null, null, null);
    }

    /**
     * 一次确认最终定位到的文件
     *
     * @param dedup     是否秒传命中（决定计量记 0 字节还是实际字节）
     * @param meterKind 🔴 三条路径<b>一律</b>记 {@code RELAY}（服务端自己核实出来的字节数，
     *                  当场就是准的，不需要对账）：过堆是 {@code CountingInputStream} 数出来的，
     *                  秒传是 {@code infra_file.size} 的登记值，直传是传完之后 HEAD 出来的。
     *                  {@code INTENT} 只属于 presign-get 那条下载签发路径 —— 那里的字节
     *                  确实走的是「对象存储 → 客户端」，服务端看不见，只能等 T+1 对账
     */
    private record ResolvedFile(Long fileId, Long configId, long fileSize, boolean dedup,
                                FileUsageMeterKindEnum meterKind) {
    }

    /**
     * 🔴 把前端给的（可能带文件夹层级的）文件名拆成「存储目录 + 纯文件名」
     *
     * <p>拖文件夹时前端发的 {@code fileName} 是<b>相对路径</b>，形如
     * {@code 查勘照片/一层/1.jpg}（见 vue3 仓 {@code folderFlatten.ts} 的
     * {@code fileNameFor}：含文件夹就用相对路径，否则用纯名字）。
     * 而 {@code FileApi} 的三个入口都只收<b>纯文件名</b>：
     * {@code FileServiceImpl} 在 {@code uploadFile} / {@code getPresignedUrl} /
     * {@code registerFile} 上都会调 {@code FilePathUtils#validateFileName}，
     * 那句判据里明写着「禁止携带目录路径」（含 {@code /} 就抛 {@code FILE_PATH_INVALID}）。
     *
     * <p>所以直接透传的表现是：用户拖一个文件夹进来，整批 prepare 撞
     * {@code 1001003003 文件路径不正确} —— 不是某一份失败，是<b>整批</b>失败，
     * 而单份文件（不含 {@code /}）一切正常。这个组合最难被报上来：
     * 开发时都是拖单个文件测的。
     *
     * <p>拆完之后文件夹层级<b>不丢</b>，它变成存储目录的一部分
     * （{@code qlzg/material/{projectId}/查勘照片/一层}），
     * 客户在自己的桶里仍然看得见原来的结构；而 {@code qlzg_material.file_name}
     * 存的仍是<b>完整的相对路径</b>（面板与披露表要照着它显示）。
     *
     * <p>🔴 校验必须在拼目录<b>之前</b>做，这是系统边界上的用户输入：
     * 拼出来的目录决定字节落在存储的哪里，放过一个 {@code ../} 就等于
     * 让调用方把文件写到 {@code qlzg/material/{projectId}} 之外，
     * 覆盖别的项目甚至别的租户的资料。判据与 {@code FilePathUtils#isPathValid}
     * 保持一致，但报的是 qlzg 自己的错误码 —— infra 那句「文件路径不正确」
     * 既不说哪个文件、也不说该改成什么。
     *
     * @param fileName  前端给的文件名，可能含 {@code /}
     * @param projectId 项目编号，用于拼存储目录
     */
    static StorageLocation resolveStorageLocation(String fileName, Long projectId) {
        if (StrUtil.isBlank(fileName)) {
            throw exception(MATERIAL_FILE_NAME_INVALID, fileName, "文件名不能为空");
        }
        if (fileName.indexOf('\0') >= 0) {
            throw exception(MATERIAL_FILE_NAME_INVALID, fileName, "含空字符（\\0）");
        }
        if (fileName.contains("\\")) {
            // ⚠️ 反斜杠在 Windows 上是分隔符、在对象存储的 key 里是普通字符，
            //    两种解析并存就意味着「校验通过的路径」在某一侧还能穿越
            throw exception(MATERIAL_FILE_NAME_INVALID, fileName, "不能含反斜杠（\\）");
        }
        if (StrUtil.startWith(fileName, '/')) {
            throw exception(MATERIAL_FILE_NAME_INVALID, fileName, "不能以 / 开头（那是绝对路径）");
        }
        if (fileName.length() >= 2 && Character.isLetter(fileName.charAt(0)) && fileName.charAt(1) == ':') {
            throw exception(MATERIAL_FILE_NAME_INVALID, fileName, "不能是 Windows 盘符路径");
        }
        String[] segments = fileName.split("/", -1);
        for (String segment : segments) {
            if (StrUtil.isEmpty(segment)) {
                throw exception(MATERIAL_FILE_NAME_INVALID, fileName, "含空的路径段（连续的 / 或结尾的 /）");
            }
            if (".".equals(segment) || "..".equals(segment)) {
                throw exception(MATERIAL_FILE_NAME_INVALID, fileName,
                        "含 " + segment + " 段，它会被解析成目录穿越");
            }
        }
        String directory = DIRECTORY_PREFIX + projectId;
        if (segments.length > 1) {
            directory = directory + "/"
                    + String.join("/", Arrays.copyOf(segments, segments.length - 1));
        }
        return new StorageLocation(directory, segments[segments.length - 1]);
    }

    /**
     * {@link #resolveStorageLocation} 的结果
     *
     * @param directory 交给 {@code FileApi} 的存储目录，已含 {@link #DIRECTORY_PREFIX} 与项目号
     * @param name      交给 {@code FileApi} 的纯文件名，不含任何 {@code /}
     */
    record StorageLocation(String directory, String name) {
    }

}
