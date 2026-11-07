package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.security.core.LoginUser;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportExecuteRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportIssueVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportProgressRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseImportResultVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.task.QlzgTaskDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.task.QlzgTaskMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseImportColumn;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseProviderTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskInterruptStateEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.CellError;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.Parsed;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.Row;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportTemplateWriter;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.framework.qlzg.QlzgWorkerIds;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_CASE_KIND_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_FILE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_FILE_TOO_LARGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_REJECTED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_TASK_TYPE_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_TOKEN_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ENTER_CONTEXT_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TASK_NOT_EXISTS;

/**
 * {@link QlzgCaseImportService} 的实现
 *
 * <h3>🔴 同步与异步两条路径跑的是<b>同一份</b>导入本体，差别只在「谁调它」</h3>
 * {@link #runImport} 是唯一写库的地方。同步路径在请求线程里直接调它，
 * 异步路径由 worker 调它 —— 而 worker 拿到的是<b>文件字节</b>，
 * 于是它要重新解析一遍。重解析看着浪费（同一份文件解析两次），
 * 但它是这里唯一<b>不需要保真承诺</b>的做法：
 * 交给 worker 的如果是解析好的行（无论以对象还是以 JSON 的形态），
 * 就多出一层「转换必须无损」的约定 —— {@code BigDecimal} 的标度、{@code LocalDate}、
 * {@code location} 那个 Map，任何一处漂了都不会报错，只会让异步导入的结果
 * 与同步导入的结果不一样，而这种不一样只有把同一份文件分别用两种方式导过才看得出来。
 *
 * <h3>🔴 逐行 INSERT，<b>不</b>包事务</h3>
 * §11.2.3 要求「200 条里错 3 条，其余 197 条照常入库」，
 * 而一个事务里的 197 条与那 3 条是同生共死的。单条 INSERT 本身就是原子的，
 * 所以这里逐行插、逐行接异常、逐行记进 {@code issues}。
 *
 * <p>⚠️ 代价是「导到一半崩了」会留下半批数据。这不是缺陷，是这类需求的固有形状 ——
 * 而它<b>可恢复</b>：去重指纹让重导同一份文件时已入库的那些行全部标成「跳过」。
 * 所以失联回收（{@link #reapStaleTask}）的文案必须把这件事说出来，
 * 否则用户看到 FAILED 会以为一条都没进去，于是把文件改一改再导，得到一份重复的台账。
 *
 * <h3>🔴 进度与心跳是同一条 UPDATE，且带 {@code worker_id} 做 CAS</h3>
 * 每 {@link #INSERT_CHUNK} 行写一次。带上 CAS 不是为了「更新得更准」，
 * 是为了让<b>失去所有权</b>这件事能被本线程发现：
 * 惰性回收（{@link #getImportProgress} 里那一步）有可能把一个只是慢了一点的 worker
 * 判成失联并放行别人，此时两个线程会同时往同一批指纹上插行。
 * 数据不会脏（{@code uk_tenant_fingerprint} 挡着），但两边的计数都会变得没法解释。
 * CAS 返回 0 就中止本次导入，让先抢到的人把话说完。
 *
 * @author 走进新时代
 */
@Service
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseImportServiceImpl implements QlzgCaseImportService {

    /**
     * 幂等键前缀
     *
     * <p>🔴 {@code qlzg_task.idempotency_key} 是 {@code varchar(64)}，所以这个键要<b>预算</b>：
     * 前缀 7 个字符 + 摘要 56 个字符 = 63，留 1 个字符的余量。
     * 直接拼一个完整的 64 位十六进制摘要是 71 个字符，<b>装不进去</b>，
     * 而装不进去的后果是静默的：MySQL 非严格模式下会截断，
     * 于是库里存的键 ≠ 代码算出来的键 —— {@code selectByIdempotencyKey} 永远查不到，
     * 而第二次插入照样撞在<b>被截断后的</b>那个值上，
     * 「查一次、插一次、撞了再查一次」这个模式的第三步返回 {@code null}，
     * 表现是一次 500，日志里是一句 {@code DuplicateKeyException}。
     */
    private static final String IDEMPOTENCY_PREFIX = "IMPORT:";

    private static final int IDEMPOTENCY_DIGEST_LENGTH = 56;

    /** {@code qlzg_task.error_msg} 是 {@code varchar(2000)}，留 100 个字符的余量 */
    private static final int MAX_ERROR_MSG_LENGTH = 1900;

    /**
     * {@code QlzgCaseSaveReqVO#caseKind} 上的属性名
     *
     * <p>🔴 写死成一个常量而不是散落三处字面量：预检要在「没给 caseKind」时
     * 把这一条约束<b>滤掉</b>（它是批次参数、不在文件里，不滤就是每一行都报同一句话），
     * 而滤的依据正是这个串。它与 VO 上的属性名漂了的话，
     * 表现是预检结果里多出一条对每一行都成立的「不能为空」，
     * 而 {@code invalidCount} 直接等于 {@code total} —— 用户会以为整份文件都废了。
     */
    private static final String FIELD_CASE_KIND = "caseKind";

    /** 同步路径不需要写进度（没有任务行），用它占位 */
    private static final ProgressSink NOOP_SINK = (processed, total) -> {
    };

    @Resource
    private QlzgCaseImportParser parser;

    @Resource
    private QlzgCaseImportTemplateWriter templateWriter;

    @Resource
    private QlzgCaseMapper caseMapper;

    @Resource
    private QlzgTaskMapper taskMapper;

    @Resource
    private QlzgCaseService caseService;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgCaseSourceService caseSourceService;

    @Resource
    private QlzgNoGenerator noGenerator;

    @Resource
    private QlzgClientTypeResolver clientTypeResolver;

    @Resource
    private ThreadPoolTaskExecutor qlzgImportExecutor;

    /**
     * 用容器里的 {@code Validator}，不用 {@code ValidationUtils.validate}
     *
     * <p>后者把所有违规裹成一个 {@code ConstraintViolationException}、消息是拼起来的一串，
     * 而这里要做的恰恰是把每条违规<b>落到具体哪一列</b>：
     * 拿到 {@code ConstraintViolation} 才有 {@code propertyPath}，
     * 才能顺着 {@link QlzgCaseImportColumn#ofField} 找回列字母，
     * 前端也才能把那一格标红。
     */
    @Resource
    private Validator validator;

    // ==================== 第一屏：配置 ====================

    @Override
    public QlzgCaseImportConfigRespVO getImportConfig() {
        QlzgCaseImportConfigRespVO respVO = new QlzgCaseImportConfigRespVO();
        respVO.setNotice(IMPORT_NOTICE);
        respVO.setCaseKinds(loadCaseKinds());
        respVO.setSources(loadSources());
        respVO.setEvidenceKinds(loadEvidenceKinds());
        respVO.setColumns(loadColumns());
        respVO.setMaxImportRows(MAX_IMPORT_ROWS);
        respVO.setMaxPreviewRows(MAX_PREVIEW_ROWS);
        respVO.setMaxFileSizeMb(MAX_IMPORT_FILE_SIZE_MB);
        respVO.setAsyncThreshold(ASYNC_THRESHOLD);
        return respVO;
    }

    /**
     * §11.2.3 要求「这一条必须写进导入向导的第一屏」的那段告知
     *
     * <p>🔴 文案落在<b>后端</b>而不是前端：它是合规要求的一部分（§1.4 配套 ①②），
     * 改它的人改的是后端这一段，而前端写死的话就会出现
     * 「后端已经改了口径、界面上还印着旧的那句」—— 而这句话是评估师
     * 在点「开始导入」之前唯一一次看到「这批案例一律未核实」的机会。
     * 前端要做的只是把它<b>原样</b>渲染出来。
     */
    private static final String IMPORT_NOTICE =
            "批量导入的案例无法逐条附证据文件，所以整批共用一份「来源说明文件」，"
                    + "并且一律标记为未核实。"
                    + "未核实的案例不参与 AI 自动排序，但可以被人工选用；"
                    + "它们的来源披露（R47）里会写明「未核实」与这份共用的来源说明文件。"
                    + "请在下一步上传那份来源说明文件，并确认它足以说明这批数据的出处 —— "
                    + "三十年后被质询「这 200 条案例从哪来」，拿出来的就是它。";

    /**
     * 可选的案例库类型
     *
     * <p>🔴 分组与显示名一律取自 {@link QlzgCategoryService#groupVisibleByCaseKind(boolean)}，
     * 那里写着「{@code case_kind} 为什么没有字典、为什么显示名只能是共用它的品类名连起来」。
     * 本方法<b>刻意不自己分组</b>：召回面板上「案例库类型」那一栏要显示同一个名字，
     * 两份分组逻辑漂了的表现是「下拉里的名字与召回面板上的名字不一样」，
     * 而两个都是合法字符串，谁都不会报错。
     */
    private List<QlzgCaseImportConfigRespVO.CaseKindOption> loadCaseKinds() {
        Map<String, List<QlzgCategoryDO>> grouped = categoryService.groupVisibleByCaseKind(true);
        List<QlzgCaseImportConfigRespVO.CaseKindOption> result = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<QlzgCategoryDO>> entry : grouped.entrySet()) {
            QlzgCaseImportConfigRespVO.CaseKindOption option =
                    new QlzgCaseImportConfigRespVO.CaseKindOption();
            option.setCode(entry.getKey());
            List<String> names = new ArrayList<>(entry.getValue().size());
            List<String> codes = new ArrayList<>(entry.getValue().size());
            for (QlzgCategoryDO category : entry.getValue()) {
                names.add(category.getCategoryName());
                codes.add(category.getCategoryCode());
            }
            option.setName(String.join("、", names));
            option.setCategoryCodes(codes);
            result.add(option);
        }
        // 🔴 这里不再排序：groupVisibleByCaseKind 返回的是 TreeMap，
        //    键序已经是 case_kind 的字典序，也就是下拉里稳定的那个顺序
        return result;
    }

    /**
     * 可选的数据来源
     *
     * <p>🔴 这里<b>只列启用的</b>，而 {@code getVisibleSourceList()} 刻意不过滤状态 ——
     * 案例详情页要能把一条挂在已停用数据源上的案例显示出名字来，
     * 所以过滤是调用方的事。两个调用方要的东西不一样，这正是它不过滤的理由。
     *
     * <p>⚠️ 但 {@link QlzgCaseService#validateImportBatch} 只校验「存在且可见」、
     * <b>不</b>校验启用：一个已经停用的数据源仍然是一个真实的出处，
     * 拒掉它会让「上个月用这个源导过、这个月这个源停用了」的那份文件再也导不进来，
     * 而它的出处并没有变得不真实。
     */
    private List<QlzgCaseImportConfigRespVO.SourceOption> loadSources() {
        List<QlzgCaseSourceDO> sources = caseSourceService.getVisibleSourceList();
        List<QlzgCaseImportConfigRespVO.SourceOption> result = new ArrayList<>(sources.size());
        for (QlzgCaseSourceDO source : sources) {
            if (!QlzgCaseSourceDO.STATUS_ENABLE.equals(source.getStatus())) {
                continue;
            }
            QlzgCaseImportConfigRespVO.SourceOption option =
                    new QlzgCaseImportConfigRespVO.SourceOption();
            option.setId(source.getId());
            option.setSourceCode(source.getSourceCode());
            option.setSourceName(source.getSourceName());
            option.setProviderType(source.getSourceType());
            QlzgCaseProviderTypeEnum providerType =
                    QlzgCaseProviderTypeEnum.of(source.getSourceType());
            option.setProviderTypeName(providerType != null
                    ? providerType.getDescription() : source.getSourceType());
            // 🔴 这一列在库里叫 attribution_required，存的却是<b>署名文本本身</b>
            //    （varchar 500，闸 G-10 逐字引用），不是布尔。
            //    VO 上叫 attributionText 就是为了不让下一个人以为它是个开关
            option.setAttributionText(source.getAttributionRequired());
            result.add(option);
        }
        return result;
    }

    private List<QlzgCaseImportConfigRespVO.Option> loadEvidenceKinds() {
        List<QlzgCaseImportConfigRespVO.Option> result =
                new ArrayList<>(QlzgEvidenceKindEnum.values().length);
        for (QlzgEvidenceKindEnum item : QlzgEvidenceKindEnum.values()) {
            QlzgCaseImportConfigRespVO.Option option = new QlzgCaseImportConfigRespVO.Option();
            option.setCode(item.getType());
            option.setName(item.getDescription());
            result.add(option);
        }
        return result;
    }

    private List<QlzgCaseImportConfigRespVO.Column> loadColumns() {
        QlzgCaseImportColumn[] columns = QlzgCaseImportColumn.values();
        List<QlzgCaseImportConfigRespVO.Column> result = new ArrayList<>(columns.length);
        for (QlzgCaseImportColumn column : columns) {
            QlzgCaseImportConfigRespVO.Column item = new QlzgCaseImportConfigRespVO.Column();
            item.setField(column.getField());
            item.setHeader(column.getHeader());
            item.setDataType(column.getDataType().name());
            item.setDataTypeName(column.getDataType().getDescription());
            item.setRequiredColumn(column.isRequiredColumn());
            item.setWritable(column.isWritable());
            item.setNote(column.getNote());
            item.setOptions(column.getOptions());
            item.setExample(column.getExample());
            result.add(item);
        }
        return result;
    }

    @Override
    public void writeTemplate(HttpServletResponse response, String caseKind) throws IOException {
        // 🔴 先校验再生成：不校验的话 ?caseKind=XXX 会产出一个文件名叫
        //    「案例导入模板-XXX.xlsx」的模板，用户照着填完 200 条，
        //    到 execute 才被 CASE_IMPORT_CASE_KIND_UNKNOWN 拒掉 —— 那时他已经填完了
        templateWriter.write(response, requireCaseKind(caseKind).getName());
    }

    // ==================== 第二屏：预检 ====================

    @Override
    public QlzgCaseImportPreviewRespVO preview(MultipartFile file, String caseKind) {
        byte[] bytes = readBytes(file);
        String kind = StrUtil.trimToNull(caseKind);
        // 🔴 给了就校验，没给不校验：预检允许在选案例库类型之前就跑（用户常常先拖文件），
        //    而 case_kind 是召回的硬前提，给了一个不认识的值却放过它，
        //    等于让「预检说没问题」与「执行时被拒」同时成立
        if (kind != null) {
            validateCaseKind(kind);
        }
        // 🔴 用 probe 而不是 parse：probe 读满 MAX_PREVIEW_ROWS 之后<b>置位 truncated</b>
        //    而不抛 CASE_IMPORT_TOO_MANY_ROWS。预检要的是「前 500 行长什么样」，
        //    抛出来的话一份 600 行的文件连预检都做不了 —— 而它恰恰是最需要预检的那种
        Parsed parsed = parser.probe(bytes, MAX_PREVIEW_ROWS);
        QlzgCaseService.ImportBatch batch = new QlzgCaseService.ImportBatch(kind, null, null, null);

        List<QlzgCaseImportIssueVO> fileIssues = new ArrayList<>(parsed.warnings().size());
        for (CellError warning : parsed.warnings()) {
            fileIssues.add(toIssue(warning, QlzgCaseImportIssueVO.PHASE_PARSE));
        }

        List<QlzgCaseImportPreviewRespVO.PreviewRow> rows = new ArrayList<>(parsed.rows().size());
        int validCount = 0;
        int warningCount = fileIssues.size();
        for (Row row : parsed.rows()) {
            List<QlzgCaseImportIssueVO> issues = new ArrayList<>(4);
            boolean valid = validateRow(row, batch, kind == null, issues) != null;
            for (QlzgCaseImportIssueVO issue : issues) {
                if (QlzgCaseImportIssueVO.LEVEL_WARNING.equals(issue.getLevel())) {
                    warningCount++;
                }
            }
            if (valid) {
                validCount++;
            }
            rows.add(toPreviewRow(row, valid, issues));
        }

        QlzgCaseImportPreviewRespVO respVO = new QlzgCaseImportPreviewRespVO();
        respVO.setTotal(parsed.rows().size());
        respVO.setValidCount(validCount);
        respVO.setInvalidCount(parsed.rows().size() - validCount);
        respVO.setWarningCount(warningCount);
        respVO.setSkippedExampleCount(parsed.skippedExampleRows());
        respVO.setHeaderCount(parsed.headerCount());
        respVO.setFileIssues(fileIssues);
        // 🔴 与 execute 用的是同一个判据，所以「预检说会走异步」与「执行真的走了异步」
        //    不会各说一套。两个条件都必须看，理由见 QlzgCaseImportParser#probe
        respVO.setWillBeAsync(parsed.truncated() || parsed.rows().size() > ASYNC_THRESHOLD);
        respVO.setAsyncThreshold(ASYNC_THRESHOLD);
        respVO.setRowsTruncated(parsed.truncated());
        respVO.setRowLimit(MAX_PREVIEW_ROWS);
        respVO.setRows(rows);
        return respVO;
    }

    private QlzgCaseImportPreviewRespVO.PreviewRow toPreviewRow(Row row, boolean valid,
                                                                List<QlzgCaseImportIssueVO> issues) {
        QlzgCaseImportPreviewRespVO.PreviewRow item = new QlzgCaseImportPreviewRespVO.PreviewRow();
        item.setRowNo(row.rowNo());
        item.setValid(valid);
        QlzgCaseSaveReqVO reqVO = row.reqVO();
        item.setCommunityName(reqVO.getCommunityName());
        item.setAddress(reqVO.getAddress());
        item.setTransactionDate(reqVO.getTransactionDate());
        item.setTransactionPrice(reqVO.getTransactionPrice());
        item.setBuildingArea(reqVO.getBuildingArea());
        item.setIssues(issues);
        return item;
    }

    // ==================== 第三屏：执行 ====================

    @Override
    public QlzgCaseImportExecuteRespVO execute(ImportRequest request) {
        byte[] bytes = readBytes(request.file());
        String caseKind = validateCaseKind(request.caseKind());
        QlzgCaseService.ImportBatch batch = new QlzgCaseService.ImportBatch(
                caseKind, request.sourceId(), request.evidenceFileId(), request.evidenceKind());
        caseService.validateImportBatch(batch);
        String token = StrUtil.trimToNull(request.importToken());
        if (token == null) {
            throw exception(CASE_IMPORT_TOKEN_REQUIRED);
        }

        // 🔴 probe 只读 51 行就够判同步 / 异步。用 parse 的话，一份 20000 行的文件
        //    会在请求线程里被完整解析一遍（2–5 秒、约 40 MB）—— 而那份结果在异步分支上
        //    是要被丢掉的，因为交给 worker 的是字节不是行（理由见类注释）
        Parsed probed = parser.probe(bytes, PROBE_ROWS);
        boolean async = probed.truncated() || probed.rows().size() > ASYNC_THRESHOLD;

        QlzgCaseImportExecuteRespVO respVO = new QlzgCaseImportExecuteRespVO();
        respVO.setAsync(async);
        if (!async) {
            // 🔴 探测结果<b>就是</b>完整解析结果：没截断且 ≤ 50 行，说明整份文件都读到了。
            //    所以同步路径只解析一次
            respVO.setResult(runImport(probed, batch, NOOP_SINK));
            return respVO;
        }

        QlzgTaskDO task = ensureTask(bytes, batch, token);
        respVO.setTaskId(task.getId());
        respVO.setTaskNo(task.getTaskNo());
        if (QlzgTaskStatusEnum.SUCCESS.getStatus().equals(task.getStatus())) {
            // 🔴 幂等重放：同一个令牌 + 同一份文件 + 同一组批次参数已经成功过了，
            //    把上次的结果原样返回，不再导一遍。
            //    再导一遍的话结果是「成功 0 条、跳过 N 条」，那比直接给上次的结果难解释
            respVO.setResult(readResult(task));
            return respVO;
        }
        if (QlzgTaskStatusEnum.of(task.getStatus()) != null
                && QlzgTaskStatusEnum.of(task.getStatus()).isTerminal()) {
            // 🔴 FAILED / INTERRUPTED 也是终态：不重跑。
            //    中途失败的导入已经写进去一部分行了，重跑会得到「成功 0 条、跳过 8600 条」——
            //    那句话没法解释。用户要做的是<b>换一次尝试</b>（前端重新选文件即换新令牌），
            //    而不是把同一个令牌再提交一次
            return respVO;
        }
        dispatch(task.getId(), bytes, batch);
        return respVO;
    }

    /**
     * 把文件字节交给导入线程池
     *
     * <p>🔴 提交的那一刻抓下<b>租户</b>与<b>登录用户</b>两样上下文：
     * 两者都是 ThreadLocal，worker 线程里都是空的。
     * 少了租户，MP 的拦截器会把每一条 SQL 拼成 {@code tenant_id = null}，一行都匹配不上；
     * 少了登录用户，{@code fillEnteredMeta} 会抛 {@code CASE_ENTER_CONTEXT_MISSING} ——
     * 而那条错误的文案说的是「定时任务或内部调用误触发了这条路径」，
     * 对一次由用户点出来的导入来说是<b>误导</b>。
     *
     * <p>⚠️ 这两样在请求线程里取不到就是<b>程序错误</b>（接口是鉴权的），
     * 所以这里直接抛，不像资料抽取那一支只记日志 ——
     * 那边抛不出去是因为资料行已经落库、用户已经看到「传完了」。
     * 这边一个字都还没写，抛出去让用户重点一次是对的。
     */
    private void dispatch(Long taskId, byte[] bytes, QlzgCaseService.ImportBatch batch) {
        Long tenantId = TenantContextHolder.getTenantId();
        LoginUser loginUser = SecurityFrameworkUtils.getLoginUser();
        if (tenantId == null || loginUser == null) {
            log.error("[dispatch][任务({}) 派发导入时缺上下文（租户={}，登录用户={}）—— "
                    + "这条接口是鉴权的，走到这里说明是程序错误]", taskId, tenantId, loginUser);
            throw exception(CASE_ENTER_CONTEXT_MISSING);
        }
        try {
            qlzgImportExecutor.execute(() -> {
                try {
                    TenantUtils.execute(tenantId, () -> runTask(taskId, bytes, batch, loginUser));
                } catch (Throwable t) {
                    // 🔴 必须兜住：抛进线程池的异常只会变成一条没人看的日志，
                    //    而任务行上的 worker_id 还挂着（runTask 内部的 finally 负责释放，
                    //    这里兜的是 finally 之外的那些，比如 OOM）
                    log.error("[dispatch][任务({}) 的异步导入抛出未捕获异常]", taskId, t);
                }
            });
        } catch (RejectedExecutionException e) {
            // 🔴 队列（10）与两个工人全满。任务行<b>留在 PENDING</b>：
            //    它从来没有被任何 worker 持有过，所以用户拿同一个令牌再提交一次，
            //    ensureTask 会查到这一行、走「非终态 → 再派发一次」那条分支。
            //    这也正是这里<b>不</b>把它改成 FAILED 的理由 —— 改了就变成终态，
            //    再提交只会把那句失败原因原样还回去，用户被永久卡在一个
            //    「服务器忙」上面，而唯一出路是换一份文件重新选
            // ⚠️ 于是留了一个已知的慢漏：用户若是<b>重新选一次文件</b>（前端给新令牌）
            //    而不是原样再提交，就会建出第二行任务，而这一行永远停在 PENDING。
            //    getImportProgress 的惰性回收只认「RUNNING + 心跳超时」，认不到它
            //    （它从来没有心跳，也从来没有 worker）。
            //    🔴 归 I6 的 reaper 收：扫「PENDING 且 created_at 早于某个阈值」的行。
            //    这里不顺手做，是因为阈值取值与 reaper 的调度周期是同一件事的两个参数，
            //    分两处定就会漂。上界是有界的 —— 只有池子打满时才漏一行
            log.error("[dispatch][任务({}) 被导入线程池拒绝（两个工人与 10 个队列位全满）]", taskId, e);
            throw exception(CASE_IMPORT_REJECTED);
        }
    }

    /**
     * worker 本体：重新解析 → 抢占 → 导入 → 收尾 → 释放
     */
    private void runTask(Long taskId, byte[] bytes, QlzgCaseService.ImportBatch batch,
                         LoginUser loginUser) {
        // 🔴 setLoginUser(LoginUser) 是<b>不带 request</b> 的那个重载：
        //    带 request 的那个会走 WebAuthenticationDetailsSource.buildDetails(request)
        //    → request.getRemoteAddr()，传 null 就是一个 NPE ——
        //    而它发生在 worker 线程里，也就是 200 已经返回之后，
        //    用户看到的只是一个永远停在「执行中」的任务
        LoginUser previous = SecurityFrameworkUtils.getLoginUser();
        SecurityFrameworkUtils.setLoginUser(loginUser);
        try {
            QlzgTaskDO task = taskMapper.selectById(taskId);
            if (task == null) {
                log.warn("[runTask][任务({}) 不存在（可能已被清理），跳过导入]", taskId);
                return;
            }
            if (QlzgTaskStatusEnum.SUCCESS.getStatus().equals(task.getStatus())) {
                log.info("[runTask][任务({}) 已成功，不重复导入]", taskId);
                return;
            }
            String workerId = QlzgWorkerIds.current();
            if (!claim(task, workerId)) {
                return;
            }
            try {
                // 🔴 这里才是「完整解析」：上限是 MAX_IMPORT_ROWS，
                //    超过就抛 CASE_IMPORT_TOO_MANY_ROWS —— 这是<b>唯一</b>一个
                //    被推迟到 worker 里才报的文件级错误（那份文件本来就该走异步），
                //    所以它落在一个 FAILED 任务的 errorMsg 里，而不是 HTTP 响应里
                Parsed parsed = parser.parse(bytes, MAX_IMPORT_ROWS);
                QlzgCaseImportResultVO result = runImport(parsed, batch,
                        (processed, total) -> touchProgress(taskId, workerId, processed, total));
                finishTask(taskId, workerId, QlzgTaskStatusEnum.SUCCESS, null, result);
            } catch (Exception e) {
                log.error("[runTask][任务({}) 导入失败]", taskId, e);
                finishTask(taskId, workerId, QlzgTaskStatusEnum.FAILED, failureMessage(e), null);
            } finally {
                // 🔴 释放抢占。不释放的话一个 FAILED 的任务永远抢不动
                //    （claimTask 的条件是 worker_id IS NULL）
                taskMapper.releaseWorker(taskId, workerId);
            }
        } finally {
            SecurityFrameworkUtils.setLoginUser(previous);
        }
    }

    // ==================== 导入本体 ====================

    /**
     * 真正写库。<b>同步与异步两条路径共用这一个方法</b>
     *
     * @param parsed 完整解析结果（异步路径是 worker 重新解析出来的那份）
     * @param batch  批次共用的四样，已过 {@link QlzgCaseService#validateImportBatch}
     * @param sink   每块结束时回调一次；同步路径给 {@link #NOOP_SINK}
     */
    private QlzgCaseImportResultVO runImport(Parsed parsed, QlzgCaseService.ImportBatch batch,
                                             ProgressSink sink) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        Tally tally = new Tally();
        for (CellError warning : parsed.warnings()) {
            tally.add(toIssue(warning, QlzgCaseImportIssueVO.PHASE_PARSE));
        }
        if (parsed.skippedExampleRows() > 0) {
            // 🔴 说清楚「少了的那几行去哪了」。不说的话用户数着文件里的 201 行、
            //    看着结果里的 total = 200，会以为系统吞了一行数据
            tally.add(issue(null, null, null, "模板示例行",
                    "跳过了 " + parsed.skippedExampleRows() + " 行模板示例行"
                            + "（小区名是「" + QlzgCaseImportColumn.EXAMPLE_COMMUNITY_NAME + "」的那些行），"
                            + "它们不计入总数",
                    null, QlzgCaseImportIssueVO.LEVEL_WARNING, QlzgCaseImportIssueVO.PHASE_PARSE));
        }

        List<Row> rows = parsed.rows();
        int total = rows.size();
        for (int from = 0; from < total; from += INSERT_CHUNK) {
            int to = Math.min(from + INSERT_CHUNK, total);
            processChunk(rows.subList(from, to), batch, tenantId, tally);
            sink.accept(tally.processed, total);
        }

        if (tally.processed != tally.inserted + tally.skipped + tally.failed) {
            // 🔴 只记日志、不抛：数据已经写进库了，抛出去会把一次<b>成功</b>的导入
            //    变成 FAILED 任务，而用户看到 FAILED 会以为一条都没进去。
            //    这个不自洽本身就是 bug 的信号（某一行走了两条分支或者一条都没走），
            //    所以它必须在日志里能被搜到
            log.error("[runImport][计数不自洽：processed={}，而 inserted({}) + skipped({}) "
                            + "+ failed({}) = {}。数据已入库，本次只记日志]",
                    tally.processed, tally.inserted, tally.skipped, tally.failed,
                    tally.inserted + tally.skipped + tally.failed);
        }

        QlzgCaseImportResultVO result = new QlzgCaseImportResultVO();
        result.setTotal(total);
        result.setProcessedCount(tally.processed);
        result.setInsertedCount(tally.inserted);
        result.setSkippedCount(tally.skipped);
        result.setFailedCount(tally.failed);
        result.setWarningCount(tally.warnings);
        result.setIssuesTruncated(tally.truncated);
        result.setIssueLimit(ISSUE_LIMIT);
        result.setIssues(tally.issues);
        return result;
    }

    /**
     * 一块 {@link #INSERT_CHUNK} 行：建 DO → 一次查完指纹 → 逐行判插 / 跳过 → 插
     *
     * <p>🔴 三步必须<b>一起</b>做完才能插，因为 {@code QlzgCaseFingerprint.of} 收的是一个
     * {@code QlzgCaseDO}（它读的是四个<b>归一化之后</b>的值），
     * 所以指纹只能在 {@code buildImportRow} 之后算。
     * 一次性对 20000 行做完就是把 20000 个 DO 全留在堆上（20–40 MB）；
     * 分块之后峰值是 500 个（约 1 MB），插完就可以丢。
     */
    private void processChunk(List<Row> chunk, QlzgCaseService.ImportBatch batch, Long tenantId,
                              Tally tally) {
        List<Row> okRows = new ArrayList<>(chunk.size());
        List<QlzgCaseDO> okCases = new ArrayList<>(chunk.size());
        for (Row row : chunk) {
            List<QlzgCaseImportIssueVO> issues = new ArrayList<>(4);
            QlzgCaseDO built = validateRow(row, batch, false, issues);
            tally.addAll(issues);
            tally.processed++;
            if (built == null) {
                tally.failed++;
                continue;
            }
            okRows.add(row);
            okCases.add(built);
        }

        List<String> fingerprints = new ArrayList<>(okCases.size());
        for (QlzgCaseDO built : okCases) {
            if (built.getFingerprint() != null) {
                fingerprints.add(built.getFingerprint());
            }
        }
        // 🔴 一块正好一条 SQL：selectExistingFingerprints 内部也按 500 分块，
        //    而 INSERT_CHUNK 就是 500
        Set<String> existing = caseMapper.selectExistingFingerprints(tenantId, fingerprints);

        for (int i = 0; i < okCases.size(); i++) {
            Row row = okRows.get(i);
            QlzgCaseDO built = okCases.get(i);
            String fingerprint = built.getFingerprint();
            if (fingerprint != null && existing.contains(fingerprint)) {
                tally.skipped++;
                tally.add(skipped(row, "库里已经有同一条案例：小区名 / 坐落 / 成交日期 / 成交价"
                        + "四项归一化之后完全相同（去重指纹 " + hint(fingerprint) + "）"));
                continue;
            }
            if (fingerprint != null && tally.seen.contains(fingerprint)) {
                tally.skipped++;
                tally.add(skipped(row, "这份文件里前面已经有一行与它完全相同"
                        + "（同一次导入内部的重复，去重指纹 " + hint(fingerprint) + "）"));
                continue;
            }
            try {
                caseMapper.insert(built);
                tally.inserted++;
                // 🔴 插成功之后才登记：插失败就登记的话，后面那条相同的行会被判成
                //    「文件内部重复 → 跳过」，而实际上库里一条都没有 ——
                //    结果说跳过、台账里查不到，这是最难解释的一种不一致
                if (fingerprint != null) {
                    tally.seen.add(fingerprint);
                }
            } catch (DuplicateKeyException e) {
                // 🔴 撞唯一键与「跳过」是同一个结果，不算失败：
                //    可能是这份文件里前面那一行刚插进去（本块之内、查库查不到），
                //    也可能是另一批导入抢先写了同一条。
                //    算成失败的话用户会去改一行本来没问题的数据
                tally.skipped++;
                tally.add(skipped(row, "库里已经有同一条案例（另一批导入刚刚写进去，"
                        + "或者这份文件里前面那一行刚插进去）"));
            } catch (RuntimeException e) {
                // 🔴 逐行接住：§11.2.3 的「其余行照常入库」要求这一行失败不能带走别的行。
                //    而且这里<b>没有</b>事务，接不住的话前面插进去的就留在库里、
                //    后面的全都不要了，而用户拿到的是一个 500 —— 他无从知道已经进去了多少
                log.warn("[processChunk][第 {} 行插入失败，已记为行级错误，继续下一行]", row.rowNo(), e);
                tally.failed++;
                tally.add(issue(row.rowNo(), null, null, "整行",
                        "这一行没能写进库：" + failureMessage(e),
                        null, QlzgCaseImportIssueVO.LEVEL_ERROR,
                        QlzgCaseImportIssueVO.PHASE_INSERT));
            }
        }
    }

    /**
     * 三层校验里的第 2、3 层（第 1 层在解析器里）
     *
     * <p>🔴 预检与执行<b>共用这一个方法</b>，这是「预检说没问题、执行却失败」
     * 只可能来自查重与插入这两层的唯一保证。各写一份的话，
     * 漂的方向是预检比执行宽松 —— 而预检宽松是有害的那种：
     * 用户照着「200 条全部有效」点了开始导入，然后拿到 30 条失败。
     *
     * @param skipCaseKindRule 预检且没给 {@code caseKind} 时为 {@code true}：
     *                         那一列是批次参数、不在文件里，
     *                         不滤掉的话它对<b>每一行</b>都报「不能为空」
     * @param sink             这一行的全部问题（含解析层带过来的错误与警告）
     * @return 装配好的 DO；{@code null} 表示这一行进不去
     */
    private QlzgCaseDO validateRow(Row row, QlzgCaseService.ImportBatch batch,
                                   boolean skipCaseKindRule, List<QlzgCaseImportIssueVO> sink) {
        for (CellError warning : row.warnings()) {
            sink.add(toIssue(warning, QlzgCaseImportIssueVO.PHASE_PARSE));
        }
        for (CellError error : row.errors()) {
            sink.add(toIssue(error, QlzgCaseImportIssueVO.PHASE_PARSE));
        }
        if (!row.isValid()) {
            return null;
        }

        QlzgCaseSaveReqVO reqVO = row.reqVO();
        // 🔴 批次的 caseKind 要先塞进 VO 才能跑注解校验（它在 VO 上是 @NotBlank，
        //    而它<b>不在文件里</b>）。buildImportRow 会忽略 VO 上这四个字段、
        //    改从 batch 取，所以塞进去纯粹是为了让注解校验跑的是
        //    与人工录入<b>完全相同</b>的那一份检查
        reqVO.setCaseKind(batch.caseKind());

        int recorded = 0;
        for (ConstraintViolation<QlzgCaseSaveReqVO> violation : validator.validate(reqVO)) {
            String path = violation.getPropertyPath().toString();
            if (skipCaseKindRule && FIELD_CASE_KIND.equals(path)) {
                continue;
            }
            QlzgCaseImportColumn column = QlzgCaseImportColumn.ofField(path);
            sink.add(issue(row.rowNo(), row.letterOf(path), path,
                    column != null ? column.getHeader() : path,
                    violation.getMessage(), row.rawTexts().get(path),
                    QlzgCaseImportIssueVO.LEVEL_ERROR,
                    QlzgCaseImportIssueVO.PHASE_BEAN_VALIDATE));
            recorded++;
        }
        if (recorded > 0) {
            return null;
        }

        try {
            return caseService.buildImportRow(reqVO, batch);
        } catch (RuntimeException e) {
            // 🔴 也接 RuntimeException：buildRow 里那些业务检查（单价与算出来的差超过 5%、
            //    还原价与还原理由不同生同灭、经纬度形状不对）抛的是 ServiceException，
            //    但一个 NPE 也不该把整块 500 行带走 —— 而它带走的话，
            //    用户看到的是一个 FAILED 任务，看不出是第几行的问题
            if (!(e instanceof cn.enlev.ainb.framework.common.exception.ServiceException)) {
                log.warn("[validateRow][第 {} 行在业务校验里抛出了非业务异常]", row.rowNo(), e);
            }
            sink.add(issue(row.rowNo(), null, null, "整行", failureMessage(e),
                    null, QlzgCaseImportIssueVO.LEVEL_ERROR,
                    QlzgCaseImportIssueVO.PHASE_BUSINESS));
            return null;
        }
    }

    // ==================== 轮询 ====================

    @Override
    public QlzgCaseImportProgressRespVO getImportProgress(Long taskId) {
        QlzgTaskDO task = taskMapper.selectById(taskId);
        if (task == null) {
            throw exception(TASK_NOT_EXISTS);
        }
        if (!QlzgTaskTypeEnum.IMPORT_CASE.getType().equals(task.getType())) {
            throw exception(CASE_IMPORT_TASK_TYPE_MISMATCH, task.getTaskNo(), task.getType());
        }
        if (isStaleRunning(task)) {
            reapStaleTask(task);
            // 🔴 回收之后重读一次：回收是 CAS 的，可能没生效（那个 worker 其实还活着
            //    并且刚刚收尾了）。重读一次拿到的才是真相，
            //    而这里多一次 SELECT 只发生在「判死」这条罕见路径上
            task = taskMapper.selectById(taskId);
        }
        return toProgressVO(task);
    }

    /**
     * 判「这个 RUNNING 的任务是不是已经没人在跑了」
     *
     * <p>🔴 与 worker 侧的 {@link #claim} 用的是<b>同一个</b>判据与同一个阈值，
     * 所以「轮询侧说它死了」与「抢占侧认为有活人」不会同时成立 ——
     * 那正是「界面显示失败、库里还在继续插」这种全程 200 的组合的来源。
     */
    private boolean isStaleRunning(QlzgTaskDO task) {
        if (!QlzgTaskStatusEnum.RUNNING.getStatus().equals(task.getStatus())) {
            return false;
        }
        LocalDateTime heartbeat = task.getHeartbeatAt();
        return heartbeat == null || heartbeat.isBefore(LocalDateTime.now().minus(IMPORT_STALE_AFTER));
    }

    /**
     * 惰性失联回收：把没人收尾的 RUNNING 判成 FAILED
     *
     * <p>🔴 I6 的 reaper 落地之前，这是唯一的恢复路径。没有它的话，
     * 一次实例重启（部署、OOM、被 kill）会让前端<b>永远</b>转圈：
     * 那个任务再也没有人会去写终态，而轮询接口每次都如实回答「还在跑」。
     *
     * <p>⚠️ 文案必须说清「已经入库的留在库里」：中途失败的导入是<b>半批</b>状态，
     * 用户看到 FAILED 的第一反应是「一条都没进去」，
     * 于是把文件改一改再导一遍 —— 得到的是「跳过 8600 条」，
     * 而他不知道那 8600 条正是上一次进去的。
     *
     * <p>🔴 CAS 带上 {@code status} 与 {@code worker_id} 两个条件：
     * 只按主键更新的话，一个只是慢了一点的 worker 收尾时会发现
     * 自己的 SUCCESS 被别人的 FAILED 覆盖了 —— 而它的 {@code finishTask}
     * 同样带 CAS，所以两边不会互相覆盖，输的那一方记一条 WARN。
     */
    private void reapStaleTask(QlzgTaskDO task) {
        LocalDateTime now = LocalDateTime.now();
        String reason = StrUtil.maxLength("实例重启或线程池丢弃了这次导入，进度停在 "
                + (task.getProgress() != null ? task.getProgress() : 0)
                + "%。已入库的那些行留在库里，不会自动回滚（导入没有事务）；"
                + "重新导入同一份文件时它们会被标为「跳过」，所以不会出现重复案例。"
                + "请重新选一次文件（前端会生成一个新的导入令牌）再导", MAX_ERROR_MSG_LENGTH);
        LambdaUpdateWrapper<QlzgTaskDO> wrapper = new LambdaUpdateWrapper<QlzgTaskDO>()
                .set(QlzgTaskDO::getStatus, QlzgTaskStatusEnum.FAILED.getStatus())
                .set(QlzgTaskDO::getFinishedAt, now)
                .set(QlzgTaskDO::getHeartbeatAt, now)
                .set(QlzgTaskDO::getErrorMsg, reason)
                .eq(QlzgTaskDO::getId, task.getId())
                .eq(QlzgTaskDO::getStatus, QlzgTaskStatusEnum.RUNNING.getStatus());
        if (task.getWorkerId() == null) {
            wrapper.isNull(QlzgTaskDO::getWorkerId);
        } else {
            wrapper.eq(QlzgTaskDO::getWorkerId, task.getWorkerId());
        }
        // 🔴 刻意不动 progress：失败时保留原值，
        //    否则「导到一半崩了」在界面上显示成 100% + 红色，两个信号互相打脸
        if (taskMapper.update(null, wrapper) > 0) {
            log.warn("[reapStaleTask][任务({}) 的 worker({}) 心跳停在 {}，判为失联并回收成 FAILED —— "
                            + "I6 的 reaper 落地之前，这是唯一的恢复路径]",
                    task.getId(), task.getWorkerId(), task.getHeartbeatAt());
        }
    }

    private QlzgCaseImportProgressRespVO toProgressVO(QlzgTaskDO task) {
        QlzgCaseImportProgressRespVO respVO = new QlzgCaseImportProgressRespVO();
        respVO.setTaskId(task.getId());
        respVO.setTaskNo(task.getTaskNo());
        respVO.setStatus(task.getStatus());
        QlzgTaskStatusEnum status = QlzgTaskStatusEnum.of(task.getStatus());
        respVO.setStatusName(status != null ? status.getDescription() : task.getStatus());
        respVO.setTerminal(status != null && status.isTerminal());
        respVO.setProgress(task.getProgress());
        respVO.setResult(readResult(task));
        respVO.setErrorMsg(StrUtil.emptyToNull(task.getErrorMsg()));
        respVO.setStartedAt(task.getStartedAt());
        respVO.setFinishedAt(task.getFinishedAt());
        // 🔴 恒 0：导入不自动重试，理由写在 VO 那一个字段的注释里
        respVO.setRetryCount(task.getRetryCount() != null ? task.getRetryCount() : 0);
        return respVO;
    }

    /**
     * 把 {@code result_json} 那个 Map 还原成结果 VO
     *
     * <p>🔴 走 JSON 往返（{@code JsonUtils.convertObject}）而不是手工按 key 取：
     * 手工取的话「存进去的字段名」与「读出来的字段名」是两处字面量，
     * 而 {@link QlzgCaseImportResultVO} 的字段名<b>就是</b> JSON 的 key ——
     * 用同一个类做两个方向，改名时编译器会同时看到两边。
     *
     * <p>⚠️ 包一层 try：这一列是<b>已经持久化</b>的数据，
     * 读不回来不该让整个轮询接口 500 —— 那会让前端永远转圈，
     * 而任务其实早就跑完了。读不回来就记一条 ERROR、{@code result} 给 null，
     * 用户至少还能看到状态与错误原因。
     */
    private QlzgCaseImportResultVO readResult(QlzgTaskDO task) {
        Map<String, Object> json = task.getResultJson();
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            return JsonUtils.convertObject(json, QlzgCaseImportResultVO.class);
        } catch (RuntimeException e) {
            log.error("[readResult][任务({}) 的 result_json 还原不成 QlzgCaseImportResultVO，"
                    + "本次返回 null —— 状态与错误原因照常给]", task.getId(), e);
            return null;
        }
    }

    // ==================== 任务生命周期 ====================

    /**
     * 建（或取回）这次导入的任务行
     *
     * <p>🔴 三步：查一次、插一次、撞了再查一次。
     * 只写前两步的话，并发下第二个请求会以一个 500 收场 ——
     * {@code uk_idempotency} 撞上抛的是 {@code DuplicateKeyException}，
     * 不是 {@code selectByIdempotencyKey} 返回 {@code null}。
     */
    private QlzgTaskDO ensureTask(byte[] bytes, QlzgCaseService.ImportBatch batch, String token) {
        String key = idempotencyKey(token, bytes, batch);
        QlzgTaskDO task = taskMapper.selectByIdempotencyKey(key);
        if (task != null) {
            return task;
        }
        QlzgTaskDO created = new QlzgTaskDO()
                .setTaskNo(noGenerator.generateTaskNo())
                // 🔴 project_id / subject_id 都留空：案例导入是<b>机构级</b>动作，
                //    不属于任何一个项目。两列在 DDL 里都可空
                .setType(QlzgTaskTypeEnum.IMPORT_CASE.getType())
                // 🔴 M0：导入全程不碰 AI，§5.4 要求 M0 能被证明零 AI
                .setMode(QlzgWorkModeEnum.M0.getMode())
                .setStatus(QlzgTaskStatusEnum.PENDING.getStatus())
                .setProgress(0)
                .setClientType(clientTypeResolver.resolve().getClientType())
                // 🔴 一批就是一件不可分片的事，并发度恒 1
                .setConcurrency(1)
                .setTokenQuota(0L)
                .setTokenUsed(0L)
                .setRetryCount(0)
                .setInterruptState(QlzgTaskInterruptStateEnum.NONE.getState())
                .setIdempotencyKey(key);
        try {
            taskMapper.insert(created);
            return created;
        } catch (DuplicateKeyException e) {
            log.info("[ensureTask][导入任务被并发创建（同一个令牌提交了两次），改取已存在的那一行]");
            return taskMapper.selectByIdempotencyKey(key);
        }
    }

    /**
     * 幂等键：令牌 + 文件摘要 + 四个批次参数
     *
     * <p>🔴 为什么不是「只按内容算」：与报告生成不同，
     * <b>重新导入同一份文件是一个合法动作，而且结果合法地不一样</b>
     * （第二次全部被标成「跳过」）。纯内容派生的键会把第一次那个 SUCCESS 任务原样返回，
     * 用户看到「成功 0 条、跳过 200 条」会以为什么都没发生。
     *
     * <p>🔴 为什么还要把文件摘要也算进去：前端万一把令牌写成
     * 「整个页面会话共用一个」，换一份文件也必须得到一个新任务 ——
     * 否则用户导的是 B 文件、拿回来的是 A 文件的结果，
     * 而响应里的计数看着完全合理。
     *
     * <p>⚠️ 长度必须 ≤ 64，见 {@link #IDEMPOTENCY_PREFIX} 的注释。
     */
    private static String idempotencyKey(String token, byte[] bytes,
                                        QlzgCaseService.ImportBatch batch) {
        String material = token + "|" + DigestUtil.sha256Hex(bytes) + "|" + batch.caseKind()
                + "|" + batch.sourceId() + "|" + batch.evidenceFileId() + "|" + batch.evidenceKind();
        return IDEMPOTENCY_PREFIX
                + DigestUtil.sha256Hex(material).substring(0, IDEMPOTENCY_DIGEST_LENGTH);
    }

    /**
     * 🔴 抢占任务，抢不到时再判一次「是不是占着它的人已经死了」
     *
     * <p>{@code claimTask} 返回 0 有两种完全不同的原因，必须分开：
     * ① 另一个 worker <b>正在</b>跑 —— 正常的并发结果，本次直接返回；
     * ② 占着它的 worker 已经失联，{@code worker_id} 还挂在行上 ——
     * 此时 {@code claimTask} 会<b>永远</b>返回 0。
     * 分不清这两种就等于把恢复路径堵死，而堵死的表现是「什么都没发生」，不是一条错误。
     *
     * <p>⚠️ 与 {@code QlzgMaterialExtractServiceImpl#claim} 是同一段逻辑的两个副本，
     * 只有阈值不同（那边 30 分钟、这边 {@link #IMPORT_STALE_AFTER}）。
     * 没有抽成公共类是因为它要读的字段与要写的日志都带着各自的业务语义，
     * 抽出来会变成一堆参数；但两边<b>必须</b>一起改 ——
     * 改一边不改另一边的表现是「资料能恢复、导入不能」，
     * 而两个界面上是同一个「转不完」的样子。
     *
     * @return {@code true} 表示本次调用拿到了这个任务，调用方<b>必须</b>负责释放
     */
    private boolean claim(QlzgTaskDO task, String workerId) {
        if (taskMapper.claimTask(task.getId(), workerId, LocalDateTime.now()) > 0) {
            return true;
        }
        if (!isBlockedByDeadWorker(task)) {
            log.info("[claim][任务({}) 已被别的 worker 抢走，本次不重复导入]", task.getId());
            return false;
        }
        log.warn("[claim][任务({}) 仍挂在 worker({}) 上、状态 {}、心跳停在 {}，判定为失联并强制释放]",
                task.getId(), task.getWorkerId(), task.getStatus(), task.getHeartbeatAt());
        if (taskMapper.releaseWorker(task.getId(), task.getWorkerId()) == 0) {
            // 🔴 释放不掉 = 这期间已经有别的 worker 抢到了。不在这里争，交给下一次的 CAS
            return false;
        }
        if (taskMapper.claimTask(task.getId(), workerId, LocalDateTime.now()) == 0) {
            log.info("[claim][任务({}) 在强制释放后被别的 worker 抢走，本次不重复导入]", task.getId());
            return false;
        }
        return true;
    }

    private boolean isBlockedByDeadWorker(QlzgTaskDO task) {
        if (StrUtil.isBlank(task.getWorkerId())) {
            // worker_id 是空的却抢不动，只能是并发的那一次先抢到了 —— 正常结果
            return false;
        }
        if (!QlzgTaskStatusEnum.RUNNING.getStatus().equals(task.getStatus())) {
            // 🔴 终态却还挂着 worker_id 的行不用等心跳超时：
            //    终态不存在「还在跑」的可能，那只是「释放那一步没执行到」留下的历史行
            return true;
        }
        LocalDateTime heartbeat = task.getHeartbeatAt();
        return heartbeat == null || heartbeat.isBefore(LocalDateTime.now().minus(IMPORT_STALE_AFTER));
    }

    /**
     * 写进度 + 心跳（一条 UPDATE）
     *
     * <p>🔴 不用 {@code QlzgTaskMapper#updateHeartbeat}：那个只写心跳一列，
     * 而进度与心跳必须在<b>同一条</b>语句里 —— 分成两条的话，
     * 中间那一刻崩溃会留下「进度 80%、心跳停在两分钟前」，
     * 而惰性回收判死看的正是心跳，于是它被回收，
     * 界面上却还显示着 80%（回收刻意不动 progress）。这不算错，但两个数会打架。
     *
     * <p>🔴 带 {@code worker_id} 做 CAS，返回 0 就说明所有权已经不在手上了，
     * 调用方必须<b>中止</b>本次导入：继续插的话会与抢到它的那个 worker 同时写同一批指纹，
     * 数据不会脏（唯一键挡着）但两边的计数都没法解释。
     */
    private void touchProgress(Long taskId, String workerId, int processed, int total) {
        int percent = total <= 0 ? 100 : (int) (processed * 100L / total);
        int updated = taskMapper.update(null, new LambdaUpdateWrapper<QlzgTaskDO>()
                .set(QlzgTaskDO::getProgress, percent)
                .set(QlzgTaskDO::getHeartbeatAt, LocalDateTime.now())
                .eq(QlzgTaskDO::getId, taskId)
                .eq(QlzgTaskDO::getWorkerId, workerId));
        if (updated == 0) {
            throw new IllegalStateException(StrUtil.format(
                    "任务({}) 已不再由 worker({}) 持有（多半是心跳超过 {} 被判失联并交给了别人），"
                            + "本次导入中止在 {} / {} 行", taskId, workerId,
                    IMPORT_STALE_AFTER.toMinutes(), processed, total));
        }
    }

    /**
     * 收尾任务行。<b>两步</b>，不是一步
     *
     * <p>🔴 分两步的唯一理由是 {@code result_json} 那一列挂着 {@code JacksonTypeHandler}，
     * 而 {@code LambdaUpdateWrapper.set()} <b>不走</b>字段的 typeHandler ——
     * 用它写 JSON 列会把一个 Map 当字符串塞进去（或者直接报错），
     * 而这一列读回来的时候是任务结果的<b>全部</b>内容。
     * 所以标量列走带 CAS 的 wrapper（要能把 {@code error_msg} 清成空串，
     * {@code updateById} 的 NOT_NULL 策略做不到），JSON 列走 {@code updateById}。
     *
     * <p>⚠️ 两步之间有一个很小的窗口（状态已经是终态、结果还没写）。
     * 可以接受：第一步刚刚确认过所有权，而轮询侧在这个窗口里读到的是
     * 「SUCCESS 但 result 为 null」—— 前端会再轮一次，下一次就有了。
     *
     * <p>⚠️ {@code error_msg} 清空写的是<b>空串</b>不是 NULL，与
     * {@code QlzgMaterialExtractServiceImpl#finishTask} 保持同一口径：
     * 两列都是「这东西为什么不在好状态上」，一份用 NULL 一份用空串的话，
     * 下一个人会以为这个差别有意义。判空一律 {@code StrUtil.isBlank}。
     */
    private void finishTask(Long taskId, String workerId, QlzgTaskStatusEnum status,
                            String errorMsg, QlzgCaseImportResultVO result) {
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<QlzgTaskDO> wrapper = new LambdaUpdateWrapper<QlzgTaskDO>()
                .set(QlzgTaskDO::getStatus, status.getStatus())
                .set(QlzgTaskDO::getFinishedAt, now)
                .set(QlzgTaskDO::getHeartbeatAt, now)
                .set(QlzgTaskDO::getErrorMsg,
                        errorMsg != null ? StrUtil.maxLength(errorMsg, MAX_ERROR_MSG_LENGTH)
                                : StrUtil.EMPTY)
                .eq(QlzgTaskDO::getId, taskId)
                .eq(QlzgTaskDO::getWorkerId, workerId);
        // 🔴 只有成功才推满进度：失败时保留原值，
        //    否则「导到一半崩了」显示成 100% + 红色，两个信号互相打脸
        if (status == QlzgTaskStatusEnum.SUCCESS) {
            wrapper.set(QlzgTaskDO::getProgress, 100);
        }
        if (taskMapper.update(null, wrapper) == 0) {
            log.warn("[finishTask][任务({}) 的收尾没有生效 —— worker({}) 已不再是它的持有者。"
                    + "本次结果被丢弃，也不会写 result_json]", taskId, workerId);
            return;
        }
        if (result == null) {
            return;
        }
        QlzgTaskDO payload = new QlzgTaskDO();
        payload.setId(taskId);
        payload.setResultJson(JsonUtils.convertObject(result, Map.class));
        taskMapper.updateById(payload);
    }

    // ==================== 入参与工具 ====================

    /**
     * 体量与可读性检查，然后把字节拷出来
     *
     * <p>🔴 {@code getBytes()} 必须在<b>请求线程</b>里调：
     * {@code MultipartFile} 在请求结束之后就<b>失效</b>了 ——
     * Spring 的 {@code StandardMultipartFile} 只是 {@code jakarta.servlet.http.Part} 的壳，
     * 容器在请求完成时就把临时文件删了。异步线程去读会得到一个
     * {@code FileNotFoundException}，而那是在 200 已经返回之后：
     * 用户看到的是一个停在「执行中」的任务，日志里是一个与他动作无关的文件名。
     */
    private byte[] readBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw exception(CASE_IMPORT_FILE_INVALID, "上传的文件是空的");
        }
        long limit = MAX_IMPORT_FILE_SIZE_MB * 1024L * 1024L;
        if (file.getSize() > limit) {
            throw exception(CASE_IMPORT_FILE_TOO_LARGE,
                    String.format("%.1f", file.getSize() / 1048576.0), MAX_IMPORT_FILE_SIZE_MB);
        }
        try {
            return file.getBytes();
        } catch (IOException | RuntimeException e) {
            throw exception(CASE_IMPORT_FILE_INVALID, failureMessage(e));
        }
    }

    /**
     * 案例库类型必须在本机构可见的品类里出现过
     *
     * <p>🔴 校验用的清单与 {@link #loadCaseKinds} 派生给前端下拉的是<b>同一个方法</b>，
     * 所以「下拉里选出来的值被拒」在结构上不可能发生。
     * 两处各算一份的话，漂的方向正是那个 —— 而它不报错，
     * 用户会以为是自己选错了，反复试。
     */
    private String validateCaseKind(String caseKind) {
        return requireCaseKind(caseKind).getCode();
    }

    /**
     * 同 {@link #validateCaseKind}，但把整条选项交回来 —— 模板下载要用它的 {@code name}
     * 当文件名里的标签（用户下载三份不同案例库类型的模板时，靠文件名分辨哪份是哪份）
     */
    private QlzgCaseImportConfigRespVO.CaseKindOption requireCaseKind(String caseKind) {
        String kind = StrUtil.trimToNull(caseKind);
        List<QlzgCaseImportConfigRespVO.CaseKindOption> options = loadCaseKinds();
        List<String> visible = new ArrayList<>(options.size());
        for (QlzgCaseImportConfigRespVO.CaseKindOption option : options) {
            if (option.getCode().equals(kind)) {
                return option;
            }
            visible.add(option.getCode());
        }
        throw exception(CASE_IMPORT_CASE_KIND_UNKNOWN, kind != null ? kind : "（未选）",
                visible.isEmpty() ? "本机构没有任何启用中的品类配了 case_kind"
                        : String.join(" / ", visible));
    }

    private QlzgCaseImportIssueVO toIssue(CellError error, String phase) {
        return issue(error.rowNo(), error.columnLetter(), error.field(), error.fieldLabel(),
                error.message(), error.rawValue(), error.level(), phase);
    }

    private static QlzgCaseImportIssueVO skipped(Row row, String message) {
        return issue(row.rowNo(), null, null, "整行", message, null,
                QlzgCaseImportIssueVO.LEVEL_SKIPPED, QlzgCaseImportIssueVO.PHASE_DEDUPE);
    }

    private static QlzgCaseImportIssueVO issue(Integer rowNo, String columnLetter, String field,
                                               String fieldLabel, String message, String rawValue,
                                               String level, String phase) {
        QlzgCaseImportIssueVO issue = new QlzgCaseImportIssueVO();
        issue.setRowNo(rowNo);
        issue.setColumnLetter(columnLetter);
        issue.setField(field);
        issue.setFieldLabel(fieldLabel);
        issue.setMessage(message);
        issue.setRawValue(rawValue);
        issue.setLevel(level);
        issue.setPhase(phase);
        return issue;
    }

    /**
     * 64 位十六进制的指纹对用户是噪音，12 位足够让运维在库里定位到那一行
     * （与 {@code QlzgCaseServiceImpl} 里那条重复提示同一个长度）
     */
    private static String hint(String fingerprint) {
        return fingerprint.length() <= 12 ? fingerprint : fingerprint.substring(0, 12);
    }

    private static String failureMessage(Throwable e) {
        String message = e.getMessage();
        return StrUtil.blankToDefault(message, e.getClass().getName());
    }

    /** 进度回调。同步路径给 {@link #NOOP_SINK}，异步路径给写任务行的那一个 */
    @FunctionalInterface
    private interface ProgressSink {
        void accept(int processedRows, int totalRows);
    }

    /**
     * 一次导入的计数与明细
     *
     * <p>🔴 计数是<b>全量</b>的，明细清单被 {@link #ISSUE_LIMIT} 截断 ——
     * 两者刻意分开：截断计数就等于骗人（「失败 2000 条」而实际是 60000 条），
     * 而不截断明细则是把 15 MB 的 JSON 写进 {@code qlzg_task.result_json} 一个列里。
     * {@code truncated} 那一位就是用来把这件事说出来的。
     */
    private static final class Tally {

        /** 本次导入内已经插进去的指纹，用来抓「同一份文件里两行完全相同」 */
        private final Set<String> seen = new HashSet<>();

        private final List<QlzgCaseImportIssueVO> issues = new ArrayList<>();

        private int processed;
        private int inserted;
        private int skipped;
        private int failed;
        private int warnings;
        private boolean truncated;

        private void add(QlzgCaseImportIssueVO issue) {
            if (QlzgCaseImportIssueVO.LEVEL_WARNING.equals(issue.getLevel())) {
                // 🔴 先数再判截断：明细可以不收，计数不能少
                warnings++;
            }
            if (issues.size() >= ISSUE_LIMIT) {
                truncated = true;
                return;
            }
            issues.add(issue);
        }

        private void addAll(List<QlzgCaseImportIssueVO> items) {
            for (QlzgCaseImportIssueVO item : items) {
                add(item);
            }
        }
    }

}
