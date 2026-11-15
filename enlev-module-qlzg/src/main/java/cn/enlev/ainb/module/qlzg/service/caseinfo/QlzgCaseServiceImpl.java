package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApi;
import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseEvidenceUploadRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCasePageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMatchMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgValueShapes;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import cn.hutool.core.io.IoUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_DUPLICATE_FINGERPRINT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_EVIDENCE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ENTER_CONTEXT_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_EVIDENCE_FILE_EMPTY;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_EVIDENCE_FILE_TOO_LARGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_EVIDENCE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_SOURCE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_LOCATION_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_REFERENCED_BY_MATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_RESTORE_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SHARED_ROW_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_TYPE_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_UNIT_PRICE_INCONSISTENT;

/**
 * 可比案例 Service 实现 —— §11.2.2 三屏 30 秒通道
 *
 * <h3>🔴🔴 新增<b>只</b>能是 {@code MANUAL}，这不是「暂时没做别的」，是 R47 的入口守卫</h3>
 * {@link QlzgCaseSaveReqVO#getSourceType()} 留空即按 {@code MANUAL} 处理，
 * 传别的值一律拒绝。理由是一条<b>静默的合规漏洞</b>：
 * R47（BLOCK）的触发条件是「报告选用的案例里有 {@code source_type = MANUAL} 的」，
 * 而 {@code API} / {@code DISCLOSURE} 的出处由 {@code qlzg_case_source.attribution_required}
 * 承担、走闸 G-10。所以只要能把一条<b>手敲的</b>案例标成 {@code API}，
 * 它就同时躲开了 R47 与闸 G-10 —— 前者判不到它，后者要的署名文本它没有
 * （{@code source_id} 为空，拼不出出处），报告里那句「来源为 XXX」成了一句空话，
 * 而<b>两条闸都不会亮</b>。
 *
 * <p>⚠️ {@code IMPORT} 同样不允许从这里进来，虽然 I2-d 要写 {@code IMPORT} 行：
 * 批量导入的合规形状是「整批共用一份来源说明文件 + 挂一个数据源」，
 * 而这条通道是逐条录、逐条附证据。让它写 {@code IMPORT} 就等于允许
 * 「一条没有来源说明文件的导入行」，那比 {@code MANUAL} 少一道披露、多一个伪造的出处。
 * 🔴 I2-d 走 {@link #buildImportRow}：它复用<b>同一份</b>装配与校验（{@link #buildRow}），
 * 但不复用 {@link #createCase} —— 后者逐条查一次佐证文件、逐条判一次指纹唯一，
 * 而批量导入这两件事都在<b>批次层面</b>做一次（20000 行 × 2 次查询是白花的），
 * 且它的错误要按行收集而不是抛出去中断整批。
 *
 * <h3>🔴 五样东西在更新时改不了，且「改不了」写在代码里而不是靠 WHERE 条件兜</h3>
 * {@code tenant_id}（提升为共享库要单独的动作，见 {@code CASE_TENANT_PROMOTE_NOT_ALLOWED}）、
 * {@code source_type} 与 {@code source_id}（改了会翻转适用哪条披露路径，
 * 而已经出稿的报告里嵌的是<b>当时</b>那条）、{@code entered_by} 与 {@code entered_at}
 * （披露文本逐字引用它们）、{@code is_verified}（见接口注释）、{@code confidence}
 * （人工录入没有这个度量，而它在 VO 上压根不存在）。
 * 实现方式是<b>把它们从 SET 清单里排除</b>（{@link #stripImmutable}），
 * 不是靠拦截器补一个 {@code tenant_id = ?}：拦截器只兜得住 {@code tenant_id} 一项，
 * 另外四项它一概不管，而四项里有三项是<b>改了不报错</b>的。
 *
 * <h3>🔴 更新是<b>两条</b> UPDATE，不是一条</h3>
 * 语义是整行替换（见 {@link QlzgCaseService#updateCase}），
 * 而 MP 的默认字段策略是 {@code NOT_NULL} —— 实体上为 null 的字段<b>不出现在</b> SET 清单里，
 * 那正是「不改」的实现方式。所以「把还原价清空」这件事 {@code updateById} 做不到，
 * 必须再走一条 {@code LambdaUpdateWrapper.set(col, null)}。
 * 两条在同一个事务里，不存在中间态。与 {@code QlzgClientServiceImpl} 清两个脱敏列同一条路。
 *
 * <h3>⚠️ {@code entered_at} 刻意<b>不</b>随编辑刷新</h3>
 * 披露文本说的是「谁<b>当时</b>录入了这条案例」，那个事实不该被后来的编辑覆盖。
 * 代价是「三年前张三录入、今年李四改了成交价」这件事，披露里只看得见前半句 ——
 * 后半句在框架的审计列（{@code updater} / {@code update_time}）里，
 * 库里有、响应体上没给。I4 成文时若要把「最后修改」也写进特别事项说明，从审计列取。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseServiceImpl implements QlzgCaseService {

    /**
     * 🔴 单价一致性阈值：5%
     *
     * <p>足够宽以容纳「来源把面积或成交价四舍五入过」（差个千分之几），
     * 足够窄以拦住数量级错误（把万元当成元填，差 10000 倍）。
     * 完整的取舍见 {@code CASE_UNIT_PRICE_INCONSISTENT} 的注释。
     */
    private static final BigDecimal UNIT_PRICE_TOLERANCE = new BigDecimal("0.05");

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /**
     * 单价的小数位。🔴 与 DDL 的 {@code decimal(18,2)} 一致 ——
     * 算出三位再存进去会被列定义截掉，而截掉的那一位<b>恰好</b>是
     * 与用户填的单价比对时产生「差 0.005 元/㎡」这种假偏差的来源
     */
    private static final int UNIT_PRICE_SCALE = 2;

    private static final String LOCATION_LNG = "lng";

    private static final String LOCATION_LAT = "lat";

    private static final BigDecimal LNG_LIMIT = new BigDecimal("180");

    private static final BigDecimal LAT_LIMIT = new BigDecimal("90");

    /**
     * 指纹在报错文案里只露前 12 位
     *
     * <p>64 位十六进制全贴出来对用户是噪音，而 12 位足够让运维在库里定位到那一行
     * （{@code WHERE fingerprint LIKE 'xxx%'}）。
     */
    private static final int FINGERPRINT_HINT_LENGTH = 12;

    @Resource
    private QlzgCaseMapper caseMapper;

    /**
     * 🔴 删除前要看这张表：已被某次测算的召回结果引用的案例不能删
     *
     * <p>⚠️ I2-b 期这个计数<b>恒为 0</b>（写 {@code qlzg_case_match} 的是 I3），
     * 但校验现在就写：等 I3 开始往这张表里写行的时候，删除路径上不会有任何东西
     * 提醒这里少了一道检查，而症状是三年后质询现场答不上「案例二是哪一条」。
     */
    @Resource
    private QlzgCaseMatchMapper caseMatchMapper;

    @Resource
    private FileApi fileApi;

    /**
     * 🔴 只被 {@link #validateImportBatch} 用：人工录入<b>必须不挂</b>数据源
     * （{@code resolveSourceType} 里的 CASE_SOURCE_TYPE_MISMATCH），
     * 所以这个依赖在 I2-b 那版里是不存在的。别把它当成「案例服务本来就该有」
     */
    @Resource
    private QlzgCaseSourceService caseSourceService;

    /**
     * 🔴 佐证材料上传也要记一行计量（见 {@link #uploadEvidence}）
     *
     * <p>⚠️ 全仓此前只有资料上传（{@code QlzgMaterialServiceImpl#record}）写 UPLOAD 行，
     * 于是同一个动作（用户把字节传上来）在两个入口一个入账一个不入账。
     * 少记的表现是<b>账单比实际小</b>：{@code TRAFFIC_IN_GB} 的判据是
     * {@code action='UPLOAD' AND direction='IN'}，缺行不会报错，只会让这一格数字偏低。
     */
    @Resource
    private FileUsageApi fileUsageApi;

    @Resource
    private QlzgClientTypeResolver clientTypeResolver;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createCase(QlzgCaseSaveReqVO reqVO) {
        QlzgCaseDO row = buildRow(reqVO, null, null);
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        validateFingerprintAvailable(row.getFingerprint(), tenantId, null);
        fillEnteredMeta(row);
        // 🔴 tenant_id 刻意不赋值：交给拦截器填成当前租户 → 落进本机构私有库（§1.4 配套 ③）
        caseMapper.insert(row);
        return row.getId();
    }

    @Override
    public QlzgCaseDO buildImportRow(QlzgCaseSaveReqVO reqVO, ImportBatch batch) {
        // 🔴 刻意不判指纹唯一：一批 20000 行逐条判就是 20000 次查询，
        //    而 QlzgCaseImportServiceImpl 在<b>批次层面</b>一次查完
        //    （selectExistingFingerprints，分块 IN）并且顺带把「文件内部自己重复」也判了 ——
        //    后者逐条判<b>判不出来</b>：同一批里两行相同，第一行还没入库时第二行查库是查不到的
        QlzgCaseDO row = buildRow(reqVO, null, batch);
        fillEnteredMeta(row);
        return row;
    }

    @Override
    public void validateImportBatch(ImportBatch batch) {
        // 🔴 这两条「整批必须有」放在这里、不放在导入 Service 里：
        //    ImportBatch 是本接口定义的记录，它的契约由本类守。
        //    放在调用方的话，第二个调用方（I6 的补导、或者一个定时任务）就会漏掉
        if (batch.sourceId() == null) {
            throw exception(CASE_IMPORT_SOURCE_REQUIRED);
        }
        // 🔴 恒必填，不看 needsProvenance：批量导入的 sourceType 恒为 IMPORT，
        //    而 IMPORT 在 needsProvenance 里（见 buildRow 那一句注释）。
        //    这里直接写死「必填」而不是再问一次枚举，是因为批次层面根本没有
        //    「这一批不需要出处」这种情形 —— §11.2.3 明写整批共用一份来源说明文件
        if (batch.evidenceFileId() == null || trimToNull(batch.evidenceKind()) == null) {
            throw exception(CASE_IMPORT_EVIDENCE_REQUIRED);
        }
        // 🔴 数据源必须校验存在性（且本机构可见）：buildRow 对导入行是直接把
        //    batch.sourceId() 塞进去的，不查。少这一步的后果不是报错，
        //    而是报告里印出<b>别人家</b>数据源的署名文本 —— 那段文本由
        //    qlzg_case_source.attribution_required 逐字生成（闸 G-10）
        caseSourceService.validateCaseSourceExists(batch.sourceId());
        requireVisibleEvidenceFile(batch.evidenceFileId());
        normalizeEvidenceKind(batch.evidenceKind(), true);
    }

    /**
     * 落三样「不接受入参、由服务端决定」的元数据
     *
     * <p>🔴 抽出来是因为手动录入与批量导入这两条路径<b>必须一模一样</b>：
     * {@code entered_by} / {@code entered_at} 是 R47 披露文本逐字引用的两列，
     * 而 {@code is_verified} 恒 0 且没有任何接口能改成 1。
     * 两处各写一遍的话，漂的方向是「导入的案例 is_verified 忘了置 0」——
     * 那一列的默认值恰好也是 0，所以<b>看不出问题</b>，
     * 直到哪天 DDL 的默认值被改掉，导入的案例就开始自带 10 分。
     */
    private void fillEnteredMeta(QlzgCaseDO row) {
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        if (loginUserId == null) {
            // 🔴 不落 CASE_ENTERED_BY_REQUIRED：那条说的是「表单缺了录入人」，
            //    而这里是<b>没有登录上下文</b>（定时任务或内部调用误触发了这条路径）。
            //    两句的处置完全不同：前者是让用户补填，后者是让调用方别这么调。
            //    ⚠️ 异步导入的 worker 线程同样会走到这里 —— 所以派发之前必须把登录上下文
            //    一起带过去，否则 20000 行会各自报一次这条，而文案指向的是「调用方写错了」
            throw exception(CASE_ENTER_CONTEXT_MISSING);
        }
        row.setEnteredBy(loginUserId);
        row.setEnteredAt(LocalDateTime.now());
        // 🔴 恒未核实，且没有任何接口能改成已核实，理由见 QlzgCaseSaveReqVO 的类注释
        row.setIsVerified(QlzgCaseDO.VERIFIED_NO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateCase(QlzgCaseSaveReqVO reqVO) {
        QlzgCaseDO existing = validateWritable(reqVO.getId());
        QlzgCaseDO row = buildRow(reqVO, existing, null);
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        validateFingerprintAvailable(row.getFingerprint(), tenantId, reqVO.getId());

        row.setId(reqVO.getId());
        stripImmutable(row);
        caseMapper.updateById(row);
        clearEmptiedColumns(row, reqVO.getId());
    }

    @Override
    public void deleteCase(Long id) {
        validateWritable(id);
        Long matchCount = caseMatchMapper.countByCaseId(id);
        if (matchCount != null && matchCount > 0) {
            throw exception(CASE_REFERENCED_BY_MATCH, matchCount);
        }
        caseMapper.deleteById(id);
    }

    @Override
    public QlzgCaseDO getCase(Long id) {
        return caseMapper.selectVisibleById(TenantContextHolder.getRequiredTenantId(), id);
    }

    @Override
    public QlzgCaseDO validateCaseExists(Long id) {
        QlzgCaseDO row = getCase(id);
        if (row == null) {
            throw exception(CASE_NOT_EXISTS);
        }
        return row;
    }

    @Override
    public PageResult<QlzgCaseDO> getCasePage(QlzgCasePageReqVO reqVO) {
        return caseMapper.selectVisiblePage(reqVO, TenantContextHolder.getRequiredTenantId());
    }

    @Override
    public Map<Long, QlzgCaseDO> getCaseMap(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            // 🔴 HashMap 不是 Map.of()：不可变空 Map 的 get(null) 抛 NPE，
            //    而下面那条分支返回的是可变的 LinkedHashMap —— 同一个方法两条分支
            //    可变性不同就是埋雷。实测炸过的那一处与全部理由见
            //    QlzgSubjectServiceImpl#getSubjectMap
            return new HashMap<>();
        }
        List<QlzgCaseDO> rows = caseMapper.selectVisibleByIds(TenantContextHolder.getRequiredTenantId(), ids);
        Map<Long, QlzgCaseDO> result = new LinkedHashMap<>(rows.size());
        for (QlzgCaseDO row : rows) {
            result.put(row.getId(), row);
        }
        return result;
    }

    @Override
    public List<String> suggestCommunityNames(String keyword, Integer limit) {
        return caseMapper.selectCommunityNameSuggestions(TenantContextHolder.getRequiredTenantId(),
                keyword, limit != null ? limit : 0);
    }

    @Override
    public String buildDisclosureText(QlzgCaseSaveReqVO reqVO, String enteredByNickname) {
        // 🔴 屏 3 的预览：这一行还没入库，所以拿一个只填了披露所需字段的探针对象去生成。
        //    刻意不调 buildRow —— 预览不该被校验挡住（评估师还在填，填一半也要能看到这段文本长什么样），
        //    而保存时会走完整校验
        QlzgCaseDO probe = new QlzgCaseDO();
        probe.setSourceType(resolveSourceType(reqVO, null));
        probe.setCommunityName(trimToNull(reqVO.getCommunityName()));
        probe.setAddress(trimToNull(reqVO.getAddress()));
        probe.setTransactionDate(reqVO.getTransactionDate());
        probe.setEvidenceKind(trimToNull(reqVO.getEvidenceKind()));
        // 🔴 录入时间用「现在」：真实入库时会晚几秒，而披露只精确到分钟，
        //    跨分钟边界时预览与正式文本会差一分钟。这是可接受的 ——
        //    R47 比的是<b>成稿时</b>从库里那行重新生成的文本，不是这份预览
        probe.setEnteredAt(LocalDateTime.now());
        return QlzgCaseDisclosureBuilder.build(probe, enteredByNickname);
    }

    /**
     * 单份佐证材料的体量上限（MB）
     *
     * <p>🔴 刻意<b>小于</b> {@code spring.servlet.multipart.max-file-size}（16 MB）：
     * 超过 Spring 那道时抛的是 {@code MaxUploadSizeExceededException}，
     * 它没有 qlzg 错误码、也不带可行动信息，前端只能显示「系统异常」。
     * 先在这里拦一道，用户拿到的才是「压缩后再传，或只传关键的那几页」。
     *
     * <p>⚠️ 10 MB 与案例 Excel 导入的上限是同一个数，但两者<b>不是同一个旋钮</b>：
     * 那个管的是一份 20000 行的台账（解析要过堆 + 逐行校验），
     * 这个管的是一张截图或一份合同扫描件。它们将来会各自漂移，所以不共用一个常量。
     */
    private static final int MAX_EVIDENCE_FILE_SIZE_MB = 10;

    /**
     * 佐证材料在对象存储里的目录
     *
     * <p>🔴 由服务端写死，不接受前端传：目录规则是实现细节，
     * 让前端指定的话它可以把佐证材料写进 {@code qlzg/material/…}，
     * 与项目资料混在一起 —— 而 {@code infra_storage_snapshot} 是按
     * {@code biz_type} 归类的，混目录不会报错，只会让「哪一份字节属于哪个项目」查不出来。
     */
    private static final String EVIDENCE_DIRECTORY = "qlzg/case-evidence";

    @Override
    public QlzgCaseEvidenceUploadRespVO uploadEvidence(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw exception(CASE_EVIDENCE_FILE_EMPTY, file != null ? file.getOriginalFilename() : "");
        }
        String fileName = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename() : "未命名的佐证材料";
        long sizeMb = file.getSize() / (1024L * 1024L);
        if (sizeMb > MAX_EVIDENCE_FILE_SIZE_MB) {
            throw exception(CASE_EVIDENCE_FILE_TOO_LARGE, fileName, sizeMb, MAX_EVIDENCE_FILE_SIZE_MB);
        }
        byte[] content;
        try {
            content = IoUtil.readBytes(file.getInputStream());
        } catch (IOException ex) {
            // 🔴 不把 IOException 的原话透给用户：它是「读取上传流失败」，
            //    对评估师来说不可行动。真正的原因（连接被中断、临时文件已被清理）在日志里
            log.warn("[uploadEvidence][读取佐证材料失败 fileName={} size={}]", fileName, file.getSize(), ex);
            throw exception(CASE_EVIDENCE_FILE_EMPTY, fileName);
        }
        // 🔴 bizType 写死，不接受任何来自请求的值 —— 见 QlzgCaseEvidenceUploadRespVO 的类注释
        FileRespDTO stored = fileApi.uploadFile(content, fileName, EVIDENCE_DIRECTORY,
                file.getContentType(), FileBizTypeEnum.QLZG_CASE_EVIDENCE.getBizType());
        // 🔴 计量三处与资料上传（QlzgMaterialServiceImpl#record）刻意不同，都是这里的形状决定的：
        //    ① bizId 留 NULL：此刻案例行还不存在 —— 这个端点只把 fileId 交回给前端，
        //       它随后才落进 QlzgCaseSaveReqVO.evidenceFileId。而 FileUsageApi 只有
        //       createFileUsageLog 一个方法、这张日志表是 append-only，没有「事后补 bizId」这条路。
        //       少一个 bizId 的代价是这一行归不到具体案例，但它仍然计入 TRAFFIC_IN_GB；
        //       为了一个能补的关联字段而把整行省掉，才是真正少记了钱。
        //    ② meterKind = RELAY：字节走的是服务端过堆（不是 presign 直传），
        //       服务端核实过的大小就是账单口径，没有「意图 vs 实际」需要事后对账。
        //    ③ 不加 @Transactional：这里的「业务」是对象存储里的字节加一行 infra_file，
        //       两者本来都不在事务里。真回滚 infra_file 反而少记了实际占用的存储，
        //       而多留一行 infra_file 不会多记任何东西（快照任务按 biz_type 扫真实文件）。
        FileUsageLogCreateReqDTO usage = new FileUsageLogCreateReqDTO();
        usage.setFileId(stored.getId());
        usage.setConfigId(stored.getConfigId());
        usage.setBizType(FileBizTypeEnum.QLZG_CASE_EVIDENCE.getBizType());
        usage.setAction(FileUsageActionEnum.UPLOAD.getAction());
        usage.setDirection(FileUsageDirectionEnum.IN.getDirection());
        usage.setBytes(stored.getSize());
        usage.setMeterKind(FileUsageMeterKindEnum.RELAY.getMeterKind());
        usage.setClientType(clientTypeResolver.resolve().getClientType());
        usage.setUserId(SecurityFrameworkUtils.getLoginUserId());
        fileUsageApi.createFileUsageLog(usage);

        QlzgCaseEvidenceUploadRespVO respVO = new QlzgCaseEvidenceUploadRespVO();
        respVO.setFileId(stored.getId());
        respVO.setFileName(StringUtils.hasText(stored.getName()) ? stored.getName() : fileName);
        respVO.setFileSize(stored.getSize());
        respVO.setUrl(stored.getUrl());
        return respVO;
    }

    // ==================== 组装 ====================

    /**
     * 按入参造一行<b>只含可编辑列</b>的 DO，并完成全部业务校验
     *
     * <p>🔴 不用 {@code BeanUtils.toBean(reqVO, QlzgCaseDO.class)}：那样会把 VO 上的
     * {@code id} 一起拷过来（新增时前端可能带着一个上一次编辑留下的 id），
     * 而 MP 会拿这个 id 而不是自增值去插入 —— 于是一个 {@code POST /create}
     * 能把一条已存在的案例整行覆盖掉，而这条路径的权限串只有 {@code qlzg:case:create}。
     * 逐列赋值让「哪些列能写」这件事在代码里是<b>数得出来</b>的。
     *
     * @param existing 库里的现值；{@code null} 表示新增
     * @param batch    非 {@code null} 表示这一行由批量导入写入，四样批次共用字段从它取，
     *                 见 {@link QlzgCaseService.ImportBatch}
     */
    private QlzgCaseDO buildRow(QlzgCaseSaveReqVO reqVO, QlzgCaseDO existing,
                                ImportBatch batch) {
        // 🔴 导入行的来源类型<b>不</b>走 resolveSourceType：那条的新增分支恒返回 MANUAL
        //    并对其他值抛错，而它抛错的理由（「标成 API 就同时躲开 R47 与闸 G-10」）
        //    对 IMPORT 恰恰不成立 —— IMPORT 与 MANUAL 一样在 needsProvenance 里，
        //    一样要有证据、一样要有录入人，披露路径也一样是 R47 那一条
        String sourceType = batch != null
                ? QlzgCaseSourceTypeEnum.IMPORT.getType()
                : resolveSourceType(reqVO, existing);
        // 🔴 用枚举自带的 needsProvenance 而不是「是不是 MANUAL」：
        //    写 manual 的话 IMPORT 行会躲过证据必填 —— 而 §11.2.3 明写批量导入
        //    「整批共用一份来源说明文件」，那份文件就是这批案例在质询现场唯一的自证材料
        boolean provenanceRequired = QlzgCaseSourceTypeEnum.needsProvenance(sourceType);

        QlzgCaseDO row = new QlzgCaseDO();
        row.setCaseKind(batch != null ? batch.caseKind() : trimToNull(reqVO.getCaseKind()));
        row.setSourceType(sourceType);
        row.setSourceId(batch != null ? batch.sourceId() : resolveSourceId(reqVO, existing, sourceType));
        row.setCityCode(trimToNull(reqVO.getCityCode()));
        row.setDistrictCode(trimToNull(reqVO.getDistrictCode()));
        row.setCommunityName(trimToNull(reqVO.getCommunityName()));
        row.setAddress(trimToNull(reqVO.getAddress()));
        row.setLocation(normalizeLocation(reqVO.getLocation(), row));
        row.setPurpose(trimToNull(reqVO.getPurpose()));
        row.setRightType(trimToNull(reqVO.getRightType()));
        row.setTransactionDate(reqVO.getTransactionDate());
        row.setTransactionPrice(reqVO.getTransactionPrice());
        row.setBuildingArea(reqVO.getBuildingArea());
        row.setUnitPrice(resolveUnitPrice(reqVO));
        row.setRealPriceRestored(reqVO.getRealPriceRestored());
        row.setRestoreReason(resolveRestoreReason(reqVO));
        row.setFloorInfo(trimToNull(reqVO.getFloorInfo()));
        row.setOrientation(trimToNull(reqVO.getOrientation()));
        row.setDecoration(trimToNull(reqVO.getDecoration()));
        row.setBuiltYear(reqVO.getBuiltYear());
        row.setStructure(trimToNull(reqVO.getStructure()));
        // 🔴 以下 8 个是报告「可比实例主要情况表」的行，不是修正因子（脚本 45 加的 8 个列）。
        //    buildRow 刻意<b>不</b>用 BeanUtils.toBean（那会把 reqVO 的 id 一起拷过来，
        //    MP 于是按给定主键 insert，一次 /create 就能覆盖一条已有案例，
        //    而它要过的权限串只是 qlzg:case:create）—— 所以「哪些列可写」在代码里是<b>可数的</b>，
        //    加列必须在这儿加一行，漏了的表现是<b>编译通过、入库成功、那一列恒为 NULL</b>，
        //    纸上那一格印【缺值】。
        row.setHouseLayout(trimToNull(reqVO.getHouseLayout()));
        row.setBuildingType(trimToNull(reqVO.getBuildingType()));
        row.setOwnershipCondition(trimToNull(reqVO.getOwnershipCondition()));
        row.setTransactionMode(trimToNull(reqVO.getTransactionMode()));
        row.setPaymentMode(trimToNull(reqVO.getPaymentMode()));
        row.setFinancingCondition(trimToNull(reqVO.getFinancingCondition()));
        row.setTaxBurden(trimToNull(reqVO.getTaxBurden()));
        row.setTransactionPurpose(trimToNull(reqVO.getTransactionPurpose()));
        row.setOriginUrl(trimToNull(reqVO.getOriginUrl()));
        // 🔴 导入行的这两样<b>不再逐行校验</b>：它们在批次层面各校验一次
        //    （文件可见性 + 佐证类型认得），见 ImportBatch 的注释。
        //    逐行校验的代价是 fileApi.getFileList 被同一个 fileId 查 20000 次
        row.setEvidenceFileId(batch != null ? batch.evidenceFileId()
                : resolveEvidenceFileId(reqVO, provenanceRequired));
        row.setEvidenceKind(batch != null ? batch.evidenceKind()
                : resolveEvidenceKind(reqVO, provenanceRequired));
        row.setAttrs(normalizeAttrs(reqVO.getAttrs()));
        row.setRemark(trimToNull(reqVO.getRemark()));
        // 🔴 指纹最后算：它读 communityName / address / transactionDate / transactionPrice
        //    四个<b>归一化之后</b>的值，早一步算就是拿没归一的原文算，
        //    于是「手动录一次、导入一次」得到两个不同的指纹（见 QlzgCaseFingerprint 的类注释）
        row.setFingerprint(QlzgCaseFingerprint.of(row));
        return row;
    }

    /**
     * 把六个不可变列从待写对象上摘掉
     *
     * <p>🔴 摘成 {@code null} 就够了，因为 MP 的默认字段策略是 {@code NOT_NULL}：
     * null 的字段压根不出现在 UPDATE 的 SET 清单里。
     * ⚠️ 但也正因为如此，{@link #clearEmptiedColumns} <b>绝不能</b>碰这六列 ——
     * 那里是「值为 null 就写 SQL NULL」，一碰就把不可变列清了。
     * 两个方法读的是同一个对象上的同一个 null，语义却相反，
     * 所以 {@code clearEmptiedColumns} 里的列清单是<b>手写枚举</b>的，
     * 不是「遍历所有为 null 的字段」—— 后者会把这六列一起卷进去，
     * 而且是在有人给 DO 加一个新字段的那一天静默发生。
     */
    private static void stripImmutable(QlzgCaseDO row) {
        row.setTenantId(null);
        row.setSourceType(null);
        row.setSourceId(null);
        row.setEnteredBy(null);
        row.setEnteredAt(null);
        row.setIsVerified(null);
        row.setConfidence(null);
    }

    /**
     * 把「本次入参为空」的可编辑列写成 SQL NULL
     *
     * <p>🔴 每一列都是<b>手写</b>的一条 {@code if}，不做反射遍历：
     * 反射遍历会把 {@link #stripImmutable} 摘掉的那六列一起清掉（见那里的注释），
     * 而「清掉 {@code entered_by}」的后果是披露文本变成
     * 「由（录入人未记录）于（录入时间未记录）人工搜集录入」——
     * 报告照出，质询时答不上是谁录的。
     *
     * <p>⚠️ 新增一个可编辑列时<b>必须</b>在这里补一条。漏补的表现是
     * 「删掉了楼层信息、保存、刷新之后楼层还在」，而它是<b>能查出来的</b>
     * （不像上面那条会一路走到报告里），所以这里的代价是可接受的。
     *
     * <p>🔴 不给 {@code set} 带 typeHandler 映射：值为 null 时
     * {@code BaseTypeHandler.setParameter} 会要求显式 jdbcType，否则抛 {@code TypeException}。
     * 不带映射走的是 MyBatis 的默认 null 绑定（{@code jdbcTypeForNull = OTHER}），
     * 对 {@code location} / {@code attrs} 这两个 {@code JacksonTypeHandler} 列同样成立 ——
     * 写 NULL 不需要序列化器参与。
     */
    private void clearEmptiedColumns(QlzgCaseDO row, Long id) {
        LambdaUpdateWrapper<QlzgCaseDO> clearWrapper = new LambdaUpdateWrapper<>();
        boolean needClear = false;
        if (row.getCityCode() == null) {
            clearWrapper.set(QlzgCaseDO::getCityCode, null);
            needClear = true;
        }
        if (row.getDistrictCode() == null) {
            clearWrapper.set(QlzgCaseDO::getDistrictCode, null);
            needClear = true;
        }
        if (row.getCommunityName() == null) {
            clearWrapper.set(QlzgCaseDO::getCommunityName, null);
            needClear = true;
        }
        if (row.getAddress() == null) {
            clearWrapper.set(QlzgCaseDO::getAddress, null);
            needClear = true;
        }
        if (row.getLocation() == null) {
            clearWrapper.set(QlzgCaseDO::getLocation, null);
            needClear = true;
        }
        if (row.getPurpose() == null) {
            clearWrapper.set(QlzgCaseDO::getPurpose, null);
            needClear = true;
        }
        if (row.getRightType() == null) {
            clearWrapper.set(QlzgCaseDO::getRightType, null);
            needClear = true;
        }
        if (row.getUnitPrice() == null) {
            clearWrapper.set(QlzgCaseDO::getUnitPrice, null);
            needClear = true;
        }
        if (row.getRealPriceRestored() == null) {
            clearWrapper.set(QlzgCaseDO::getRealPriceRestored, null);
            needClear = true;
        }
        if (row.getRestoreReason() == null) {
            clearWrapper.set(QlzgCaseDO::getRestoreReason, null);
            needClear = true;
        }
        if (row.getFloorInfo() == null) {
            clearWrapper.set(QlzgCaseDO::getFloorInfo, null);
            needClear = true;
        }
        if (row.getOrientation() == null) {
            clearWrapper.set(QlzgCaseDO::getOrientation, null);
            needClear = true;
        }
        if (row.getDecoration() == null) {
            clearWrapper.set(QlzgCaseDO::getDecoration, null);
            needClear = true;
        }
        if (row.getBuiltYear() == null) {
            clearWrapper.set(QlzgCaseDO::getBuiltYear, null);
            needClear = true;
        }
        if (row.getStructure() == null) {
            clearWrapper.set(QlzgCaseDO::getStructure, null);
            needClear = true;
        }
        if (row.getOriginUrl() == null) {
            clearWrapper.set(QlzgCaseDO::getOriginUrl, null);
            needClear = true;
        }
        if (row.getEvidenceFileId() == null) {
            clearWrapper.set(QlzgCaseDO::getEvidenceFileId, null);
            needClear = true;
        }
        if (row.getEvidenceKind() == null) {
            clearWrapper.set(QlzgCaseDO::getEvidenceKind, null);
            needClear = true;
        }
        if (row.getAttrs() == null) {
            clearWrapper.set(QlzgCaseDO::getAttrs, null);
            needClear = true;
        }
        if (row.getRemark() == null) {
            clearWrapper.set(QlzgCaseDO::getRemark, null);
            needClear = true;
        }
        // 🔴 指纹也在清空清单里：用户把小区名与坐落地址<b>都</b>清空之后，
        //    重算得到 null，此时必须把库里那个旧指纹一起清掉 ——
        //    留着的后果是这一行还在按<b>旧的</b>坐落参与查重，
        //    于是另一条真正与旧坐落相同的案例被误判成重复而录不进来
        if (row.getFingerprint() == null) {
            clearWrapper.set(QlzgCaseDO::getFingerprint, null);
            needClear = true;
        }
        if (needClear) {
            clearWrapper.eq(QlzgCaseDO::getId, id);
            caseMapper.update(null, clearWrapper);
        }
    }

    // ==================== 校验 ====================

    /**
     * 取行并断言「本机构可写」
     *
     * <p>🔴 共享库的行（{@code tenant_id IS NULL}）<b>看得见但改不了</b>，
     * 而拦截器兜不住这件事：{@code tenant_id = 121} 对 NULL 行恒为假，
     * 拦截器只会让共享行「查不到」，而本模块的读方法刻意关了拦截并写了
     * {@code OR tenant_id IS NULL}，于是查得到。查得到又没这道守卫的话，
     * {@code updateById} 会带着拦截器补的 {@code tenant_id = 121} 去更新一行
     * {@code tenant_id IS NULL} 的记录 —— 影响 0 行、<b>不抛异常</b>，
     * 用户看到「保存成功」，刷新之后一切照旧。
     */
    private QlzgCaseDO validateWritable(Long id) {
        QlzgCaseDO existing = validateCaseExists(id);
        if (existing.shared()) {
            throw exception(CASE_SHARED_ROW_IMMUTABLE);
        }
        return existing;
    }

    /**
     * 解析来源类型
     *
     * <p>🔴 新增恒为 {@code MANUAL}，理由见类注释第一节。
     * 更新时不可变，所以取库里现值；传了一个不同的值就拒绝 ——
     * 静默忽略的话，客户端以为改成功了，而库里没变，两边都看不出问题。
     */
    private static String resolveSourceType(QlzgCaseSaveReqVO reqVO, QlzgCaseDO existing) {
        String requested = trimToNull(reqVO.getSourceType());
        if (existing == null) {
            if (requested == null || QlzgCaseSourceTypeEnum.MANUAL.getType().equals(requested)) {
                return QlzgCaseSourceTypeEnum.MANUAL.getType();
            }
            throw invalidParamException("这条录入通道只接受「人工录入」（MANUAL），收到的是「{}」。"
                    + "不是没做完别的类型，是不能从这里进来：R47 的来源披露只对手工录入的案例生效，"
                    + "而 API / 公开披露的出处走闸 G-10 的署名文本 —— 把一条手敲的案例标成 API，"
                    + "它就同时躲开了两道闸（R47 判不到它，闸 G-10 要的署名文本它没有），"
                    + "报告里那句「来源为 XXX」会成一句空话，而两条闸都不亮。"
                    + "API 行由数据源同步写入，IMPORT 行由批量导入向导写入", requested);
        }
        if (requested == null) {
            return existing.getSourceType();
        }
        if (!requested.equals(existing.getSourceType())) {
            throw invalidParamException("来源类型建了就不能改（库里是「{}」，传上来的是「{}」）："
                    + "它决定这条案例走哪条披露路径 —— MANUAL 走 R47 的平台生成文本，"
                    + "API / 公开披露走闸 G-10 的数据源署名。改了它，已经出稿的报告里嵌着的是"
                    + "当时那条路径的文本，而库里这一行现在适用另一条，两者对不上，"
                    + "三十年后调档案复核时会判成「披露缺失」", existing.getSourceType(), requested);
        }
        return requested;
    }

    /**
     * 解析数据源编号
     *
     * <p>🔴 人工录入<b>必须</b>留空（{@code CASE_SOURCE_TYPE_MISMATCH}）：
     * 给它挂一个数据源等于伪造了一个出处 —— 而那个出处会带着署名文本进报告。
     *
     * <p>🔴 批量导入<b>必须有</b>（{@code CASE_IMPORT_SOURCE_REQUIRED}）：
     * 200 条来自同一个出处，那个出处必须被记下来。
     * 两条方向相反的规则是「出处要真实」这一条纪律的两面，
     * 所以判据用 {@code sourceType} 而不是一个 {@code manual} 布尔 ——
     * 布尔表达不了「第三种情况该怎么办」，而它恰好在这里被踩到过：
     * 原先的实现在 {@code existing == null} 且非 MANUAL 时直接读
     * {@code existing.getSourceId()}，也就是<b>必然 NPE</b>。
     * 那条路径当时不可达（新增恒为 MANUAL），所以它一直没有炸 ——
     * 而 I2-d 让它可达了。这类「不可达的 NPE」是加一条新写入路径时最容易踩的雷。
     *
     * <p>更新时不可变：非人工录入的行只可能由数据源同步（I15）或批量导入（I2-d）写进来，
     * 本通道改不了它的出处，所以这里<b>刻意不重新校验那个数据源还在不在、还启不启用</b>：
     * 一条三年前从某个 API 同步来的案例，那个数据源今天可能已经停用了 ——
     * 停用只是「不再允许新案例挂上来」（{@code QlzgCaseSourceDO#status}），
     * 拦住这条案例的编辑会把「历史案例的出处照常显示」这个承诺变成「历史案例改不了」。
     * 而它也不会悬空：{@code CASE_SOURCE_HAS_CASE} 挡住了「删掉还挂着案例的数据源」。
     */
    private static Long resolveSourceId(QlzgCaseSaveReqVO reqVO, QlzgCaseDO existing,
                                        String sourceType) {
        if (QlzgCaseSourceTypeEnum.MANUAL.getType().equals(sourceType)) {
            if (reqVO.getSourceId() != null) {
                throw exception(CASE_SOURCE_TYPE_MISMATCH);
            }
            return null;
        }
        if (existing == null) {
            // 批量导入：数据源由整批统一指定（批次层面已校验过它存在且本机构可见）
            return reqVO.getSourceId();
        }
        if (reqVO.getSourceId() != null && !reqVO.getSourceId().equals(existing.getSourceId())) {
            throw invalidParamException("数据源建了就不能改（库里挂的是 {}，传上来的是 {}）："
                    + "报告里的出处文本是按当时挂的那个数据源的署名要求生成的，"
                    + "换一个就等于替一份已经出稿的报告改了署名", existing.getSourceId(), reqVO.getSourceId());
        }
        return existing.getSourceId();
    }

    /**
     * 解析佐证材料编号：人工录入与批量导入必填，且填了就要<b>本机构可见</b>
     */
    private Long resolveEvidenceFileId(QlzgCaseSaveReqVO reqVO, boolean provenanceRequired) {
        Long fileId = reqVO.getEvidenceFileId();
        if (fileId == null) {
            if (provenanceRequired) {
                throw exception(CASE_EVIDENCE_REQUIRED);
            }
            return null;
        }
        return requireVisibleEvidenceFile(fileId);
    }

    /**
     * 佐证材料必须<b>本机构可见</b>
     *
     * <p>🔴 从 {@link #resolveEvidenceFileId} 里抽出来，是为了让<b>批量导入</b>能复用同一句检查：
     * 导入是整批共用一份佐证材料（§11.2.3），所以它在批次层面查一次，
     * 而不是 20000 行各查一次同一个 fileId。两处各写一份的话，漂的方向很具体 ——
     * 哪天这里加一句「佐证材料不得超过 20 MB」，导入那条路径不会跟着加，
     * 而导入恰恰是最容易传大文件的那一条。
     */
    private Long requireVisibleEvidenceFile(Long fileId) {
        // 🔴 fileApi.getFileList 刻意不抛（跨租户不抛是为了不泄露别人的 fileId 是否存在），
        //    所以差集要自己算。少这一步的表现是：案例存进去了、evidence_file_id 填了一个
        //    本机构看不见的编号，详情页的证据附件位置是空的，
        //    而 R47 的披露文本照生成（它只读 evidence_kind，不读文件）——
        //    一份声称「佐证材料已随本项目档案归档」的披露，档案里没有那份材料
        List<FileRespDTO> visible = fileApi.getFileList(List.of(fileId));
        if (visible == null || visible.isEmpty()) {
            throw invalidParamException("佐证材料（文件编号 {}）在本机构查不到：可能是别的机构上传的，"
                    + "也可能已经被清理。请重新上传一次 —— 不是「没有上传证据」，"
                    + "你传了，只是那个编号在这里取不到", fileId);
        }
        return fileId;
    }

    /**
     * 解析佐证类型：填了就必须认得，人工录入与批量导入必须有
     */
    private static String resolveEvidenceKind(QlzgCaseSaveReqVO reqVO, boolean provenanceRequired) {
        return normalizeEvidenceKind(reqVO.getEvidenceKind(), provenanceRequired);
    }

    /**
     * 佐证类型的归一化与合法性检查，{@link #resolveEvidenceKind} 与
     * {@link #validateImportBatch} 共用这一份
     *
     * <p>🔴 抽出来的理由与 {@link #requireVisibleEvidenceFile} 同一条：
     * 那份「佐证类型不认识」的可选值清单是<b>手写</b>在文案里的，
     * 两处各写一份的话，加一个枚举值时漏掉的那一处会继续把合法值报成不认识 ——
     * 而报错文案里列着的可选值看起来是权威的，用户不会怀疑它
     */
    private static String normalizeEvidenceKind(String evidenceKind, boolean provenanceRequired) {
        String kind = trimToNull(evidenceKind);
        if (kind == null) {
            if (provenanceRequired) {
                // 🔴 不落 CASE_EVIDENCE_REQUIRED：那条说的是「没上传附件」，
                //    而这里是「附件传了、类型没选」。两句的处置不同，
                //    混用会让用户反复检查上传框而不去看那个下拉框
                throw invalidParamException("已上传佐证材料，但没有选择佐证类型。"
                        + "它不是一个分类标签：R47 的披露文本里要逐字写出「佐证类型为「截图」」，"
                        + "缺了它那段披露就凑不齐，而 R47 是 BLOCK 级");
            }
            return null;
        }
        if (QlzgEvidenceKindEnum.of(kind) == null) {
            throw invalidParamException("佐证类型（{}）不认识，可选值：SCREENSHOT 截图 / CONTRACT 合同"
                    + " / AGENT_CERT 中介证明 / AUCTION_RECORD 拍卖成交确认书 / HISTORY_REPORT 历史报告", kind);
        }
        return kind;
    }

    /**
     * 解析还原理由：与还原价<b>同生同灭</b>
     */
    private static String resolveRestoreReason(QlzgCaseSaveReqVO reqVO) {
        String reason = trimToNull(reqVO.getRestoreReason());
        if (reqVO.getRealPriceRestored() != null && reason == null) {
            throw exception(CASE_RESTORE_REASON_REQUIRED);
        }
        // 🔴 反向也拦，这一条不是对称洁癖：前端的「□ 做低还原」勾选框驱动的是还原价，
        //    取消勾选会清掉还原价，而理由框里的字<b>不会</b>跟着清 ——
        //    于是库里留下一行「还原理由：合同价系为避税做低…」却没有还原价。
        //    读它的人（包括 I4 成文时的模板）会推断「这条做过还原」，
        //    而成交价那一栏还是做低后的数，报告就照着做低的价格算了
        if (reqVO.getRealPriceRestored() == null && reason != null) {
            throw invalidParamException("填了还原理由但没有填「还原后的真实成交价」："
                    + "这样一行读起来像是做过还原、却看不到还原成多少，"
                    + "而成交价那一栏还是做低后的数。要取消还原请把理由一起清空");
        }
        return reason;
    }

    /**
     * 归一化经纬度：形状固定为 {@code {lng, lat}} 两个数值，多一个键少一个键都不行
     *
     * <p>🔴 值一律转成 {@code BigDecimal} 再存，不原样存前端给的东西：
     * 地图组件可能传 {@code {lng: "120.09"}}（字符串），
     * 而 {@code ST_Distance_Sphere} 拿到字符串会<b>静默返回 NULL</b>，
     * 于是空间召回那一层恒为空 —— 表现是「案例排序不太对」，不是一条错误。
     *
     * <p>🔴 只留这两个键：多出来的键（例如某个前端版本顺手塞的 {@code precision}）
     * 会在库里一直躺着，看起来像是有用，而下一个人不敢删。
     *
     * <p>🔴 范围校验的主要目标是<b>抓 lng/lat 写反</b>，不是防越界：
     * 写反之后中国境内的 lat 会变成 120 左右，直接出界。
     * 两个都在界内的写反（赤道附近）拦不住，那种只能靠地图上落点自查。
     *
     * @param label 报错文案里的案例标识，取自已经归一化好的 {@code communityName} / {@code address}
     */
    private static Map<String, Object> normalizeLocation(Map<String, Object> incoming, QlzgCaseDO row) {
        if (incoming == null || incoming.isEmpty()) {
            return null;
        }
        BigDecimal lng = readCoordinate(incoming, LOCATION_LNG);
        BigDecimal lat = readCoordinate(incoming, LOCATION_LAT);
        String label = caseLabel(row);
        if (lng == null || lat == null) {
            throw exception(CASE_LOCATION_INVALID, label);
        }
        if (lng.abs().compareTo(LNG_LIMIT) > 0 || lat.abs().compareTo(LAT_LIMIT) > 0) {
            throw exception(CASE_LOCATION_INVALID, label);
        }
        Map<String, Object> result = new LinkedHashMap<>(2);
        result.put(LOCATION_LNG, lng);
        result.put(LOCATION_LAT, lat);
        return result;
    }

    /**
     * 读一个坐标分量。🔴 认不出来一律返回 {@code null}（由调用方落 {@code CASE_LOCATION_INVALID}），
     * 不猜、不回落成 0 —— 回落成 0 的话这条案例会被算成在几内亚湾，
     * 而空间召回那一层会<b>把它当成一个真实坐标</b>去比距离
     */
    private static BigDecimal readCoordinate(Map<String, Object> map, String key) {
        Object raw = map.get(key);
        if (raw == null) {
            return null;
        }
        if (raw instanceof BigDecimal decimal) {
            return decimal;
        }
        if (raw instanceof Number number) {
            // 🔴 走 toString 而不是 doubleValue：Double 转 BigDecimal 会把
            //    120.09 变成 120.090000000000003410605131648480892181396484375
            return new BigDecimal(number.toString());
        }
        String text = raw.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 🔴 归一化品类特有属性：只做「丢掉没填的键」，<b>不做任何 schema 校验</b>
     *
     * <p>理由见 {@code QlzgCaseDO#attrs} 的注释：案例行上没有 {@code category_code}，
     * 而 {@code case_kind → 品类} 不是一个函数，反查会得到多份互相冲突的 schema。
     * 所以这里没有事实源可比对，能做的只有让 {@code {}} 与 {@code null} 在库里是同一个形状。
     *
     * <p>⚠️ 空 Map 存成 SQL NULL 而不是 {@code '{}'}：与 {@code licenseScope} 同一条纪律 ——
     * 一个「空」有两种存法的话，每个读它的地方都要同时认两种，
     * 少认一种的表现是「明明没填任何属性，却判成填了」
     */
    private static Map<String, Object> normalizeAttrs(Map<String, Object> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>(incoming.size());
        incoming.forEach((key, value) -> {
            if (StringUtils.hasText(key) && !QlzgValueShapes.isAbsent(value)) {
                result.put(key, value);
            }
        });
        return result.isEmpty() ? null : result;
    }

    /**
     * 单价：入参为空则自动算，非空则必须与算出来的差在 5% 以内
     *
     * <p>🔴 偏差判定用「绝对差 vs 阈值」而不是「算出百分比再比」：
     * {@code computed} 为 0 时除法会炸，而 {@code computed = 0} 意味着
     * 「成交价 ÷ 建筑面积」四舍五入到 {@code 0.00} —— 只有
     * 「0.01 元买 1000 ㎡」这种荒谬入参才会走到。此时阈值也是 0，
     * 任何非 0 单价都会被拦下，而那正是想要的。
     */
    private static BigDecimal resolveUnitPrice(QlzgCaseSaveReqVO reqVO) {
        BigDecimal computed = reqVO.getTransactionPrice()
                .divide(reqVO.getBuildingArea(), UNIT_PRICE_SCALE, RoundingMode.HALF_UP);
        BigDecimal submitted = reqVO.getUnitPrice();
        if (submitted == null) {
            return computed;
        }
        BigDecimal tolerance = computed.multiply(UNIT_PRICE_TOLERANCE).abs();
        if (submitted.subtract(computed).abs().compareTo(tolerance) <= 0) {
            return submitted;
        }
        throw exception(CASE_UNIT_PRICE_INCONSISTENT,
                deviationPercent(computed, submitted), submitted.toPlainString(), computed.toPlainString());
    }

    /**
     * 报错文案里的那个百分比，保留一位小数
     *
     * <p>⚠️ {@code computed} 为 0 时返回 {@code "100"}：这是个凑不出的百分比，
     * 但文案里紧跟着的两个数字（「填的是 42000 元/㎡，算出来是 0.00 元/㎡」）
     * 已经把问题说清楚了，那个百分比在这种入参下不提供额外信息
     */
    private static String deviationPercent(BigDecimal computed, BigDecimal submitted) {
        if (computed.signum() == 0) {
            return "100";
        }
        return submitted.subtract(computed).abs()
                .multiply(HUNDRED)
                .divide(computed.abs(), 1, RoundingMode.HALF_UP)
                .toPlainString();
    }

    /**
     * 指纹查重
     *
     * <p>🔴 {@code fingerprint} 为 {@code null} 时 {@code countByFingerprint} 直接返回 0
     * （该行不参与去重），所以这里不需要额外判空。
     *
     * <p>🔴 查重范围是「本机构私有库 + 平台共享库」，比唯一键宽 ——
     * 唯一键约束不了共享行（MySQL 里 NULL 不互相冲突），
     * 所以「共享库里已经有一条一样的」这件事只能在这里查出来。
     * 完整的取舍见 {@code QlzgCaseMapper#countByFingerprint} 的注释。
     */
    private void validateFingerprintAvailable(String fingerprint, Long tenantId, Long excludeId) {
        Long count = caseMapper.countByFingerprint(tenantId, fingerprint, excludeId);
        if (count != null && count > 0) {
            throw exception(CASE_DUPLICATE_FINGERPRINT, fingerprintHint(fingerprint));
        }
    }

    private static String fingerprintHint(String fingerprint) {
        if (fingerprint == null) {
            return "无法计算";
        }
        return fingerprint.length() <= FINGERPRINT_HINT_LENGTH
                ? fingerprint : fingerprint.substring(0, FINGERPRINT_HINT_LENGTH);
    }

    /**
     * 报错文案里的案例标识：小区名 → 坐落地址 → 兜底
     *
     * <p>🔴 兜底成一句人话而不是留空：{@code CASE_LOCATION_INVALID} 的文案是
     * 「案例「{}」的经纬度不合法」，留空会得到「案例「」的经纬度不合法」，
     * 读的人以为是模板坏了
     */
    private static String caseLabel(QlzgCaseDO row) {
        if (StringUtils.hasText(row.getCommunityName())) {
            return row.getCommunityName();
        }
        if (StringUtils.hasText(row.getAddress())) {
            return row.getAddress();
        }
        return "尚未填写坐落的这条";
    }

    private static String trimToNull(String incoming) {
        if (incoming == null) {
            return null;
        }
        String trimmed = incoming.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

}
