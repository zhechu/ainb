package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRunReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseMatchDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMatchMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseSourceMapper;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcContext;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcResult;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.engine.valuation.ScoredCase;
import cn.enlev.ainb.module.qlzg.engine.valuation.ValuationMethod;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseDisclosureBuilder;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallResult;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseScorer;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamConfirmItem;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamSnapshotService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_MATCH_CASE_NOT_IN_CANDIDATES;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_MATCH_REJECT_REASON_REQUIRED;

/**
 * 测算 Service 实现
 *
 * <h3>🔴 {@code qlzg_calculation} 行<b>先插一次占位、跑完再更新一次</b>，不是一次插完</h3>
 * 两次写的理由是 {@code qlzg_case_match.calculation_id} 与
 * {@code qlzg_param_snapshot.calculation_id} 都<b>必填</b>，
 * 而那两张表的内容是引擎的<b>输入</b> —— 没有 id 就写不了它们，
 * 写不了它们就没法跑引擎。所以顺序只能是「占位行 → 输入 → 引擎 → 回填输出」。
 *
 * <p>⚠️ 占位行的 {@code status} 写 {@code FAILED}、两个快照写最小占位：
 * 万一引擎之后、回填之前进程被杀，库里留下的是一条 FAILED 行 ——
 * 那是一条诚实的记录（这次测算确实没跑完）。
 * 反过来占位写 {@code SUCCESS} 的话，同一次崩溃留下的是一条
 * 「成功、但结果值为空」的行，而 {@code result_value} 是<b>可空</b>列，
 * DDL 拦不住它，界面上显示成一个空白格 —— 读的人会以为是 0。
 *
 * <h3>🔴 引擎业务失败<b>不回滚</b>，参数确认失败<b>回滚</b></h3>
 * 两者的差别不是技术性的，是「这次测算发生过吗」：
 * <ul>
 * <li>引擎失败（缺输入、案例全不可用）：测算<b>发生过</b>，
 *     只是没算出数 —— 写 FAILED 行并提交，因为「失败的测算同样是审计对象」；</li>
 * <li>确认闸失败（{@code PARAM_CONFIRM_REQUIRED}）：测算<b>没发生</b>，
 *     评估师压根没确认过口径 —— 整个事务回滚，占位行跟着消失。</li>
 * </ul>
 * 于是实现上：{@link #runCalculation} 整体一个事务，
 * 引擎<b>不抛</b>业务异常（{@code EngineOutcome} 带错误回来），
 * 而确认闸<b>抛</b>。两种失败因此自然分成两种处置，不需要额外分支。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class QlzgCalculationServiceImpl implements QlzgCalculationService {

    /**
     * 只有处在这三个状态的项目才被推进到 {@code VALUING}
     *
     * <p>🔴 用<b>白名单</b>而不是「比较枚举序号」：{@code updateProjectStatus}
     * 刻意不校验迁移合法性（合法迁移集合取决于当前部署装了哪些模块，
     * 见 {@code QlzgProjectService#updateProjectStatus} 的注释）。
     * 于是不设白名单的话，一份已经 {@code SIGNED} 的报告，
     * 只要有人对它重算一次，项目状态就被拉回 {@code VALUING} ——
     * 而报告已经盖章了，状态却显示「测算中」。
     */
    private static final Set<String> STATUSES_BEFORE_VALUING = Set.of(
            QlzgProjectStatusEnum.INIT.getStatus(),
            QlzgProjectStatusEnum.MATERIAL.getStatus(),
            QlzgProjectStatusEnum.SURVEY.getStatus());

    /** {@code output_snapshot} 里存失败原因的键名。🔴 与 {@link #toRespVO} 读的是同一个字面量 */
    public static final String OUT_KEY_ERROR_MESSAGE = "error_message";
    public static final String OUT_KEY_ERROR_CODE = "error_code";
    public static final String OUT_KEY_UNIT_PRICE = "unit_price";
    public static final String OUT_KEY_STEPS = "steps";
    public static final String OUT_KEY_DISCLOSURES = "disclosures";
    public static final String OUT_KEY_FINGERPRINT = "fingerprint";
    public static final String OUT_KEY_FORMULA_TEXT = "formula_text";
    public static final String OUT_KEY_RESULT_VALUE = "result_value";

    /**
     * CASE 类溯源的原文快照里，一个<b>没填的格子</b>怎么回显
     *
     * <p>🔴 回显「（未填写）」而不是留空、也不是 {@code null}：
     * 快照文本是一份<b>会被人在质询现场念出来</b>的东西，
     * 「单价：」后面什么都没有，与「单价：（未填写）」是两件事 ——
     * 前者读起来像模板坏了，后者说的是一条真实的数据缺口。
     * 而 {@code QlzgCalcNumbers.plain} 对 null 返回的是字面量 {@code null}，
     * 于是数字那一半必须有自己的一套兜底，见 {@link #num}
     */
    private static final String UNFILLED = "（未填写）";

    @Resource
    private QlzgCalculationMapper calculationMapper;
    @Resource
    private QlzgCaseMatchMapper caseMatchMapper;
    /**
     * 🔴 注入的是 <b>Mapper</b> 而不是 {@code QlzgCaseService}：
     * 只用来给详情页批量取几列展示值。注入 Service 会成环
     * （{@code QlzgCaseServiceImpl} 反过来要用项目与标的的 Service，
     * 而那两个又被本类用着），而字段注入的循环依赖<b>只在某些启动顺序下</b>
     * 才炸成 {@code BeanCurrentlyInCreationException} —— 一台机器起得来、另一台起不来。
     * 同一条理由见 {@code QlzgProjectServiceImpl} 类注释
     */
    @Resource
    private QlzgCaseMapper caseMapper;
    @Resource
    private QlzgCalcEngineService calcEngineService;
    @Resource
    private QlzgParamSnapshotService paramSnapshotService;
    @Resource
    private QlzgCaseRecallService caseRecallService;
    @Resource
    private QlzgSubjectService subjectService;
    @Resource
    private QlzgProjectService projectService;
    @Resource
    private QlzgCategoryService categoryService;
    /**
     * 🔴 只读 {@code attribution_required} 一列，走 Mapper 不走 {@code QlzgCaseSourceService}
     * 的理由与上面 {@link #caseMapper} 那条逐字相同
     */
    @Resource
    private QlzgCaseSourceMapper caseSourceMapper;
    @Resource
    private QlzgProvenanceService provenanceService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long runCalculation(QlzgCalculationRunReqVO reqVO) {
        // ========== ① 校验：一行都不写 ==========
        QlzgSubjectDO subject = subjectService.validateSubjectExists(reqVO.getSubjectId());
        QlzgProjectDO project = projectService.validateProjectModifiable(subject.getProjectId());
        QlzgCategoryDO category = categoryService.validateCategoryUsable(project.getCategoryCode());
        ValuationMethod method = calcEngineService.resolveMethod(reqVO.getMethodCode(),
                category.getCategoryCode());
        calcEngineService.validateOperators(method, category.getCategoryCode());

        // ========== ② 案例终选的准备：重跑召回并校验提交上来的 caseId ==========
        // 🔴 放在建行之【前】：CASE_MATCH_CASE_NOT_IN_CANDIDATES 与
        //    CASE_MATCH_REJECT_REASON_REQUIRED 都是「用户提交的清单不对」，
        //    与①同类，不该留下占位行
        QlzgCaseRecallResult recall = null;
        Map<Long, QlzgCaseRecallResult.ScoredCandidate> candidateMap = Collections.emptyMap();
        CaseDecision decision = CaseDecision.EMPTY;
        if (method.requiresCaseSet() || hasCaseSelections(reqVO)) {
            recall = caseRecallService.recallPreview(subject.getId());
            candidateMap = indexCandidates(recall);
            decision = validateCaseSelections(reqVO, subject, candidateMap);
        }

        // ========== ③ 占位行 ==========
        QlzgCalculationDO calculation = new QlzgCalculationDO();
        calculation.setSubjectId(subject.getId());
        calculation.setMethodCode(reqVO.getMethodCode());
        calculation.setEngineVersion(QlzgCalcNumbers.ENGINE_VERSION);
        calculation.setStatus(QlzgCalculationStatusEnum.FAILED.getStatus());
        Map<String, Object> placeholder = CalcContext.newOrderedMap();
        placeholder.put("placeholder", Boolean.TRUE);
        calculation.setInputSnapshot(placeholder);
        calculation.setOutputSnapshot(placeholder);
        calculationMapper.insert(calculation);
        Long calculationId = calculation.getId();

        // ========== ④ 冻口径（参数确认闸，HITL 第 ①）==========
        // 🔴 requiredKeys 取自方法自己的声明：拿品类 param_schema 的 required 当清单的话，
        //    住宅品类下那 12 个键全是 required=false，这一闸恒不拦
        Set<String> requiredKeys = new LinkedHashSet<>(method.requiredParamKeys());
        List<QlzgParamConfirmItem> items = reqVO.getParamItems() == null
                ? Collections.emptyList() : reqVO.getParamItems();
        // 🔴 套一层可变 ArrayList：⑤ 的 CASE 与⑦ 的 CALC 两批编号要往同一个清单里追加，
        //    整份最终写进 qlzg_calculation.provenance_ids
        // 🔴 PARAM 那一批要的是【快照的 provenance_id】，<b>不是</b>【快照自己的编号】：
        //    freeze 的契约写明它返回快照编号，而 provenance_ids 这一列装的是
        //    qlzg_provenance 的编号 —— 两个编号来自两张表各自的自增序列，
        //    混进同一列就是<b>多态外键指错表</b>，而且指过去的那一行<b>存在</b>，
        //    所以任何一次读取都不报错。
        //    实测（2026-11-05）：测算 2 的那一批是 [4,5,6,7,8,9]，
        //    而 qlzg_provenance 里 4..9 是<b>另一份报告</b>的 MANUAL 行，
        //    真正的 PARAM 行是 44..49（= 快照 4..9 各自的 provenance_id）。
        //    三处后果：① bindEvidence 拿这批错编号去 bindReport，
        //    只靠「report_id IS NULL」那道守卫才没把别的报告的溯源行抢过来，
        //    而抢过来是<b>静默</b>的（那张表没有版本列，覆盖不可发现）；
        //    ② QlzgCalcResultServiceImpl 把它原样吐给前端，
        //    评估师点「看依据」弹出的是别人报告的手录留痕；③ 档案列答不出真出处。
        //    ⚠️ 计算成果表 Excel <b>不</b>受影响：QlzgCalcSheetExporter 的 CALC 批
        //    按 source_type 过滤、PARAM 批走 snapshot.getProvenanceId()，
        //    两条路都没读这一列的 PARAM 段 —— 别把这条缺陷写成「Excel 印错了依据」
        // 🔴 案例名次【与⑤同源】：candidateMap 在②就由 indexCandidates 按召回名次建好，
        //    ⑤ 的 match.setSort(candidate.getRank()) 取的正是它，这里也取它。
        //    绝不在这里重算一遍名次 —— 两份算法一旦分叉，frozen_value_json 的键
        //    就与 case_match.sort 指向不同案例，引擎会为名次 3 读名次 2 的系数：
        //    不报错、数字接近、报告照出，而那三个数要归档 30 年。
        //    ⚠️ 只装【被终选】的案例：未选中的那些也会写 case_match 行（selected=NO），
        //    但它们不参与算式，逐案系数里不该有它们的键
        Map<Long, Integer> caseSortById = new LinkedHashMap<>();
        for (Long caseId : decision.selectedCaseIds()) {
            QlzgCaseRecallResult.ScoredCandidate candidate = candidateMap.get(caseId);
            if (candidate != null && candidate.getRank() != null) {
                caseSortById.put(caseId, candidate.getRank());
            }
        }
        paramSnapshotService.freeze(new QlzgParamSnapshotService.FreezeCommand(
                calculationId, null, subject.getId(), requiredKeys, items, caseSortById));
        List<QlzgParamSnapshotDO> snapshots =
                paramSnapshotService.getSnapshotListByCalculationId(calculationId);
        // 🔴 顺序 = 快照 id 升序 = freeze 的冻结顺序（selectListByCalculationId 按 id 排，
        //    而 freeze 是逐条 insert 的），所以这一批的先后与口径冻结的先后一致。
        //    不额外查一次：snapshots 本来就要取回来交给引擎
        List<Long> provenanceIds = new ArrayList<>(snapshots.size());
        for (QlzgParamSnapshotDO snapshot : snapshots) {
            if (snapshot.getProvenanceId() != null) {
                provenanceIds.add(snapshot.getProvenanceId());
            }
        }

        // ========== ⑤ 写终选行（HITL 第 ②）＋ 每条终选一行 CASE 类溯源 ==========
        List<ScoredCase> caseSet = new ArrayList<>();
        if (recall != null) {
            CaseWrite caseWrite = writeCaseMatches(calculationId, subject, candidateMap, decision);
            caseSet = caseWrite.caseSet();
            provenanceIds.addAll(caseWrite.provenanceIds());
        }

        // ========== ⑥ 跑引擎 ==========
        QlzgCalcEngineService.EngineOutcome outcome = calcEngineService.run(
                new QlzgCalcEngineService.EngineCommand(calculationId, subject.getId(),
                        subject.getSubjectName(), project.getId(), category.getCategoryCode(),
                        project.getBaseDate(), subject.getAttrs(), reqVO.getMethodCode(),
                        snapshots, caseSet, reqVO.getSwitches()));

        // ========== ⑦ 回填 ==========
        QlzgCalculationDO update = new QlzgCalculationDO();
        update.setId(calculationId);
        update.setInputSnapshot(outcome.inputSnapshot());
        Map<String, Object> outputSnapshot = outcome.outputSnapshot();
        if (!outcome.success()) {
            // 🔴 失败也要把原因写进 output_snapshot：那一列是 NOT NULL，
            //    而「失败时写了什么」正是三年后翻档案要看的东西
            outputSnapshot.put(OUT_KEY_ERROR_CODE, outcome.errorCode());
            outputSnapshot.put(OUT_KEY_ERROR_MESSAGE, outcome.errorMessage());
        }
        update.setOutputSnapshot(outputSnapshot);
        update.setStatus(outcome.success()
                ? QlzgCalculationStatusEnum.SUCCESS.getStatus()
                : QlzgCalculationStatusEnum.FAILED.getStatus());
        update.setDurationMs(outcome.durationMs());
        if (outcome.success() && outcome.result() != null) {
            update.setResultValue(outcome.result().getResultValue());
            update.setResultValueUpper(outcome.result().getResultValueUpper());
            update.setResultValueLower(outcome.result().getResultValueLower());
            provenanceIds.addAll(writeCalcStepProvenance(calculationId, reqVO.getMethodCode(),
                    outcome.result()));
        }
        update.setProvenanceIds(provenanceIds);
        calculationMapper.updateById(update);

        // ========== ⑧ 项目状态与受限程序标记 ==========
        if (STATUSES_BEFORE_VALUING.contains(project.getStatus())) {
            projectService.updateProjectStatus(project.getId(),
                    QlzgProjectStatusEnum.VALUING.getStatus());
        }
        if (recall != null) {
            // 🔴 只有跑了召回的方法才写这个标记。收益法 / 成本法测算【不动】它：
            //    它们没有召回结果可依据，把标记清掉等于替比较法作了个它没作出的判断
            projectService.markProcedureLimited(project.getId(),
                    Boolean.TRUE.equals(recall.getProcedureLimitedRequired()),
                    buildProcedureLimitReason(recall));
        }
        log.info("[runCalculation][标的({}) 方法({}) 测算({}) status={} result={}]",
                subject.getId(), reqVO.getMethodCode(), calculationId, update.getStatus(),
                update.getResultValue());
        return calculationId;
    }

    @Override
    public QlzgCalculationDO getCalculation(Long id) {
        return id == null ? null : calculationMapper.selectById(id);
    }

    @Override
    public QlzgCalculationDO validateCalculationExists(Long id) {
        QlzgCalculationDO calculation = getCalculation(id);
        if (calculation == null) {
            throw exception(CALCULATION_NOT_EXISTS);
        }
        return calculation;
    }

    @Override
    public List<QlzgCalculationDO> getCalculationListBySubjectId(Long subjectId) {
        return calculationMapper.selectListBySubjectId(subjectId);
    }

    @Override
    public List<QlzgCalculationRespVO> getCalculationRespListBySubjectId(Long subjectId) {
        List<QlzgCalculationDO> list = getCalculationListBySubjectId(subjectId);
        if (list.isEmpty()) {
            return Collections.emptyList();
        }
        // 🔴 这个清单是【按标的】查的，全部行同属一个标的，所以只取一次名字，不逐行查
        QlzgSubjectDO subject = subjectService.getSubject(subjectId);
        String subjectName = subject == null ? null : subject.getSubjectName();
        List<QlzgCalculationRespVO> result = new ArrayList<>(list.size());
        for (QlzgCalculationDO calculation : list) {
            result.add(toRespVO(calculation, subjectName));
        }
        return result;
    }

    @Override
    public QlzgCalculationRespVO getCalculationRespVO(Long id) {
        QlzgCalculationDO calculation = validateCalculationExists(id);
        QlzgSubjectDO subject = subjectService.getSubject(calculation.getSubjectId());
        return toRespVO(calculation, subject == null ? null : subject.getSubjectName());
    }

    @Override
    public QlzgCalculationDetailRespVO getCalculationDetail(Long id) {
        QlzgCalculationDO calculation = validateCalculationExists(id);
        QlzgSubjectDO subject = subjectService.getSubject(calculation.getSubjectId());
        QlzgCalculationDetailRespVO detail = new QlzgCalculationDetailRespVO();
        detail.setCalculation(toRespVO(calculation, subject == null ? null : subject.getSubjectName()));

        List<QlzgParamSnapshotDO> snapshots =
                paramSnapshotService.getSnapshotListByCalculationId(id);
        List<QlzgParamSnapshotRespVO> frozenParams = new ArrayList<>(snapshots.size());
        for (QlzgParamSnapshotDO snapshot : snapshots) {
            frozenParams.add(BeanUtils
                    .toBean(snapshot, QlzgParamSnapshotRespVO.class));
        }
        detail.setFrozenParams(frozenParams);
        // 🔴 基准日取【冻结在 input_snapshot 里的那一份】，不现查项目：
        //    项目的 base_date 是可以在测算之后被改的，而详情页要回答的是
        //    「这次测算当时按哪个基准日算的时点差」。现查项目的话，
        //    改一次基准日就让一份已出报告的详情页悄悄换了口径，而结果值不动 ——
        //    两个数从此对不上，且没有任何东西提示这件事发生过
        Map<String, Object> input = calculation.getInputSnapshot() == null
                ? Collections.emptyMap() : calculation.getInputSnapshot();
        detail.setCaseMatches(toCaseMatches(id, calculation.getSubjectId(),
                parseDate(input.get("base_date"))));

        Map<String, Object> output = calculation.getOutputSnapshot() == null
                ? Collections.emptyMap() : calculation.getOutputSnapshot();
        detail.setSteps(toSteps(output.get(OUT_KEY_STEPS)));
        detail.setDisclosures(asMap(output.get(OUT_KEY_DISCLOSURES)));
        detail.setFingerprint(asString(output.get(OUT_KEY_FINGERPRINT)));
        detail.setFormulaText(asString(output.get(OUT_KEY_FORMULA_TEXT)));
        detail.setResultValue(asBigDecimal(output.get(OUT_KEY_RESULT_VALUE)));
        return detail;
    }

    @Override
    public int bindReport(Long reportId, Collection<Long> ids) {
        int updated = calculationMapper.bindReport(reportId, ids);
        int expected = ids == null ? 0 : ids.size();
        if (updated != expected) {
            // 🔴 不抛，但要响：这个差值意味着某些行已经挂在别的报告上了。
            //    抛的话「重新出稿」这个动作会整个失败（而那恰好是复核打回来之后要做的事）；
            //    不记的话一份报告的依据清单少了两行，而所有接口都返回 200
            log.warn("[bindReport][报告({}) 要挂 {} 条测算，实际挂上 {} 条 —— 差的那些已经有报告了]",
                    reportId, expected, updated);
        }
        return updated;
    }

    // ========== 案例终选 ==========

    private static boolean hasCaseSelections(QlzgCalculationRunReqVO reqVO) {
        return reqVO.getCaseSelections() != null && !reqVO.getCaseSelections().isEmpty();
    }

    /** 🔴 用 {@code LinkedHashMap} 保召回名次序：{@code case_match.sort} 就是从它来的 */
    private static Map<Long, QlzgCaseRecallResult.ScoredCandidate> indexCandidates(
            QlzgCaseRecallResult recall) {
        Map<Long, QlzgCaseRecallResult.ScoredCandidate> map = new LinkedHashMap<>();
        if (recall == null || recall.getCandidates() == null) {
            return map;
        }
        for (QlzgCaseRecallResult.ScoredCandidate candidate : recall.getCandidates()) {
            QlzgCaseDO row = candidate.getCaseRow();
            if (row != null && row.getId() != null) {
                map.put(row.getId(), candidate);
            }
        }
        return map;
    }

    /**
     * 校验提交上来的终选清单，返回被选中的 caseId 集合
     *
     * <p>三件事，缺一不可：
     * <ol>
     * <li>{@code selected=true} 的必须出现在本次候选里 —— 否则
     *     {@code CASE_MATCH_CASE_NOT_IN_CANDIDATES}；</li>
     * <li>{@code selected=false} 的也必须出现在候选里。🔴 这一条看着多余，
     *     实际不是：一条不在候选里的剔除记录会在档案里造出一个
     *     「系统给过这条候选」的假事实，而 R47（候选条数）读的正是这些行；</li>
     * <li>{@code selected=false} 必须给理由 —— HITL 第 ② 闸。</li>
     * </ol>
     *
     * <p>🔴 <b>未提交</b>的候选：如果本次<b>有</b>任何一条被选中，
     * 未提交的那些一律按「剔除且没给理由」处理并抛错。
     * 理由见 {@code QlzgCalculationRunReqVO.CaseSelection}：
     * 不写行的话「他看过但没选」与「他压根没看到」在档案里无法区分。
     */
    private CaseDecision validateCaseSelections(QlzgCalculationRunReqVO reqVO,
                                                QlzgSubjectDO subject,
                                                Map<Long, QlzgCaseRecallResult.ScoredCandidate> candidates) {
        Set<Long> selected = new LinkedHashSet<>();
        Set<Long> submitted = new LinkedHashSet<>();
        Map<Long, String> rejectReasons = new LinkedHashMap<>();
        List<QlzgCalculationRunReqVO.CaseSelection> selections = reqVO.getCaseSelections() == null
                ? Collections.emptyList() : reqVO.getCaseSelections();
        for (QlzgCalculationRunReqVO.CaseSelection selection : selections) {
            if (selection == null || selection.getCaseId() == null) {
                continue;
            }
            Long caseId = selection.getCaseId();
            if (!candidates.containsKey(caseId)) {
                throw exception(CASE_MATCH_CASE_NOT_IN_CANDIDATES, caseId, subject.getId());
            }
            if (!submitted.add(caseId)) {
                // 🔴 同一条案例提交两次：取【后】一条的决定（与快照重复键同一口径）。
                //    不抛是因为前端一次误点就能造出这个请求，而它不改变任何数值
                log.warn("[validateCaseSelections] 案例 {} 在终选清单里重复出现，取后一条", caseId);
                selected.remove(caseId);
                rejectReasons.remove(caseId);
            }
            if (Boolean.TRUE.equals(selection.getSelected())) {
                selected.add(caseId);
            } else {
                if (StrUtil.isBlank(selection.getRejectedReason())) {
                    throw exception(CASE_MATCH_REJECT_REASON_REQUIRED, caseId);
                }
                rejectReasons.put(caseId, StrUtil.maxLength(selection.getRejectedReason().trim(), 255));
            }
        }
        if (!selected.isEmpty()) {
            // 🔴 只有在【确实选了】的时候才要求把剩下的候选逐条给理由。
            //    一条都没选的话（评估师看了一眼决定改用收益法），
            //    要求他为 8 条候选各写一句理由是没有意义的负担，
            //    而这种要求的实际后果是用户学会随手编一句话填进去 ——
            //    一个编出来的理由比没有理由更坏（它在档案里看着像真的）
            for (Long caseId : candidates.keySet()) {
                if (!submitted.contains(caseId)) {
                    throw exception(CASE_MATCH_REJECT_REASON_REQUIRED, caseId);
                }
            }
        }
        return new CaseDecision(selected, rejectReasons);
    }

    /**
     * 写全部候选行（选中的与剔除的都写），返回<b>选中的那部分</b>投影成 {@link ScoredCase}，
     * 并给<b>每一条终选案例</b>写一行 CASE 类溯源（§11.8.1 八类里的第二类）
     *
     * <p>🔴 逐行 {@code insert} 而不是 {@code insertBatch}：
     * 需要拿到每一行的自增 id（{@link ScoredCase#caseMatchId()} 要它，
     * 溯源的 {@code locator} 也要它），
     * 而 {@code Db.saveBatch} 的 id 回填依赖批量执行器，
     * 在 H2 单测里的行为与 MySQL 不完全一致。候选条数有上界
     * （{@code QlzgCaseRecallResult#candidateLimit}，量级是十），逐行插不慢。
     *
     * <p>🔴 {@code sort} 取召回的 {@code rank}，<b>不是</b>重新排的序：
     * 权重表是可改的，改了之后重新按 score 排会让一份已出报告的
     * 「案例一 / 案例二 / 案例三」悄悄换人，而报告正文是按名次引用的。
     *
     * <p>🔴 返回空集是<b>合法</b>的：方法不 {@code requiresCaseSet()} 时（例如成本法），
     * 候选行照写（它们同样是「评估师看过这些案例」的证据），
     * 而空的 {@code caseSet} 不影响算式。
     *
     * <h4>🔴 溯源行<b>只为终选的</b>那些案例写，被剔除的不写</h4>
     * 一条被剔除的案例不进算式、不进报告，它没有「被引用」这件事；
     * 而 {@code qlzg_case_match.rejected_reason} 已经是它自己的留痕
     * （「评估师看过它，并且说了为什么不用」），R48 数的就是那一列。
     * 给剔除行也写溯源的话，一份用了 3 条案例的报告会有 8 行 CASE 溯源，
     * 而溯源面板按 {@code field_id} 分组时那 5 行落在「没有字段」的那一堆里 ——
     * 读的人分不清它们是<b>依据</b>还是<b>弃用记录</b>，
     * 而这两种东西在质询现场的用法完全相反。
     *
     * <h4>🔴 溯源行的 {@code report_id} 与 {@code field_id} 此刻都是 NULL</h4>
     * 报告还不存在（测算可以跑很多次而一份报告都不出）。
     * 回填发生在 {@code QlzgReportServiceImpl#bindEvidence}：它把
     * {@code qlzg_calculation.provenance_ids} 整份并进去，一次 UPDATE 挂上 {@code report_id}。
     * 这也是本方法<b>必须</b>把编号返回出去的理由 —— 不返回就没人知道要挂哪几行。
     */
    private CaseWrite writeCaseMatches(Long calculationId, QlzgSubjectDO subject,
                                      Map<Long, QlzgCaseRecallResult.ScoredCandidate> candidates,
                                      CaseDecision decision) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        List<ScoredCase> caseSet = new ArrayList<>(decision.selectedCaseIds().size());
        List<Long> provenanceIds = new ArrayList<>(decision.selectedCaseIds().size());
        for (Map.Entry<Long, QlzgCaseRecallResult.ScoredCandidate> entry : candidates.entrySet()) {
            Long caseId = entry.getKey();
            QlzgCaseRecallResult.ScoredCandidate candidate = entry.getValue();
            boolean selected = decision.selectedCaseIds().contains(caseId);
            QlzgCaseMatchDO match = new QlzgCaseMatchDO();
            match.setCalculationId(calculationId);
            match.setSubjectId(subject.getId());
            match.setCaseId(caseId);
            match.setRecallLayerHits(candidate.getRecallLayerHits());
            match.setScore(candidate.getScore());
            match.setScoreDetail(candidate.getScoreDetail());
            match.setSelected(selected
                    ? QlzgCaseMatchDO.SELECTED_YES : QlzgCaseMatchDO.SELECTED_NO);
            match.setSelectedBy(userId);
            match.setSelectedAt(now);
            match.setSort(candidate.getRank());
            if (!selected) {
                match.setRejectedReason(decision.rejectReasons().get(caseId));
            }
            caseMatchMapper.insert(match);
            if (!selected) {
                continue;
            }
            ScoredCase scoredCase = new ScoredCase(match.getId(), caseId, candidate.getRank(),
                    candidate.getScore(), candidate.getScoreDetail(),
                    candidate.getRecallLayerHits(), candidate.getDealDateDiffDays(),
                    candidate.getCaseRow());
            caseSet.add(scoredCase);
            QlzgCaseDO caseRow = candidate.getCaseRow();
            provenanceIds.add(provenanceService.create(
                    QlzgProvenanceService.CreateCommand.builder()
                            .sourceType(QlzgProvenanceSourceTypeEnum.CASE)
                            .sourceId(caseId)
                            // 🔴 与 QlzgCalcSheetExporter#caseComment 写进 Excel 批注的那一句
                            //    逐字一致（那里外面套了一对全角括号）。同一个事实在
                            //    成果表批注与溯源面板上给出两种写法，质询时会被当成两份证据
                            .locator("终选记录 qlzg_case_match #" + match.getId())
                            .snapshotText(buildCaseSnapshotText(scoredCase))
                            // 🔴 佐证材料【抄】进 snapshot_file_id：R31 的判据是
                            //    「qlzg_provenance 上有 origin_url 或 snapshot_file_id」，
                            //    而它【只读溯源表、不 join 案例活表】—— 直接读活表的话
                            //    手动案例恒有佐证材料（录入时必填），R31 就恒绿了。
                            //    判别的力气全在【这一行存不存在】上：写路径没跑过就没有行
                            .snapshotFileId(caseRow == null ? null : caseRow.getEvidenceFileId())
                            .snapshotAt(now)
                            .originUrl(caseRow == null ? null : caseRow.getOriginUrl())
                            .attribution(attributionOf(caseRow))
                            .build()));
        }
        log.info("[writeCaseMatches][测算({}) 标的({}) 写候选 {} 行，其中终选 {} 行、CASE 类溯源 {} 行]",
                calculationId, subject.getId(), candidates.size(), caseSet.size(),
                provenanceIds.size());
        return new CaseWrite(caseSet, provenanceIds);
    }

    /**
     * 数据源要求的署名文本 —— {@code qlzg_case_source.attribution_required}
     *
     * <p>🔴 人工录入的案例恒为 {@code null}，且<b>连查都不查</b>：
     * {@code QlzgCaseDO#sourceId} 的注释写着 {@code sourceType = MANUAL} 时它
     * <b>必须为 NULL</b>（「人工录入没有外部数据提供方，给它挂一个数据源等于伪造了一个出处」）。
     * 于是 {@code sourceId == null} 这个判据同时覆盖了「人工录入」与「导入时没给数据源」两种情况，
     * 两者的处置也一样：署名一栏留空。
     *
     * <p>🔴 查不到<b>不抛</b>，只 WARN：{@code qlzg_case.source_id} 是一个<b>弱引用</b>
     * （数据源被停用或删除之后历史案例仍然有效，见 {@code QlzgCaseSourceMapper#selectVisibleList}
     * 那句「已停用的数据源，历史案例的出处仍然要显示」），
     * 而本方法只是在给一条溯源补一个署名。为它把整个测算事务回滚，
     * 等于让「数据源没了」变成「算不出评估值」—— 而两者对报告的影响完全不同：
     * 前者少一句署名，后者整份报告出不来。
     *
     * <p>🔴 租户编号取自 {@code caseRow.getTenantId()}，<b>不是</b>
     * {@code TenantContextHolder.getRequiredTenantId()}。两者在这里的值一样
     * （案例行本来就是按当前租户过滤查回来的），但从行上取有三个好处：
     * ① {@code selectVisibleById} 自己 {@code executeIgnore} 掉了租户插件、
     *    靠传进去的编号显式过滤，所以它要的是「<b>这一行案例</b>属于谁」，
     *    而不是「<b>此刻这个线程</b>在为谁干活」—— 后者在异步/巡检路径上可能不是同一个；
     * ② 少一次线程本地读；
     * ③ {@code getRequiredTenantId()} 在没有上下文时<b>抛</b>，
     *    而本方法的整个设计是「补一句署名，补不上就算了」，
     *    让它成为测算的硬前置与那句 WARN 自相矛盾
     *    （实测 2026-11-04：{@code QlzgCalculationServiceImplTest} 的 7 条用例就是这么炸的）。
     */
    private String attributionOf(QlzgCaseDO caseRow) {
        if (caseRow == null || caseRow.getSourceId() == null) {
            return null;
        }
        QlzgCaseSourceDO source = caseSourceMapper.selectVisibleById(
                caseRow.getTenantId(), caseRow.getSourceId());
        if (source == null) {
            log.warn("[attributionOf][案例({}) 引用的数据源({}) 取不回来，署名一栏留空]",
                    caseRow.getId(), caseRow.getSourceId());
            return null;
        }
        return source.getAttributionRequired();
    }

    /**
     * 一条终选案例的原文快照文本 —— §11.8.2「指针会失效，快照不会」在 CASE 类上的落点
     *
     * <p>🔴 它是<b>写下来那一刻</b>案例行的原样取值，此后 {@code qlzg_case} 那一行
     * 被机构改掉（改单价、补面积、换佐证）都<b>不影响</b>本行 ——
     * 这正是它存在的全部理由。所以这里<b>刻意不</b>去 join 任何活表来「补全」，
     * 补全的那一份就不是快照了。
     *
     * <p>🔴 收录的字段是<b>回答质询要用的那一组</b>，不是整行：
     * 坐落与成交日期回答「是哪一条」，成交价 / 还原价 / 面积 / 单价回答「数从哪来」，
     * 来源类型 / 佐证类型 / 录入人回答「凭什么信」。
     * 楼层、朝向、装修、建成年份、建筑结构这五项<b>刻意不收</b>：
     * 它们是修正因子的输入，而修正链的每一步连同系数都已经写在
     * {@code qlzg_provenance.formula_text}（CALC 类那一行，见
     * {@link #writeCalcStepProvenance}）里了 —— 收两遍就是两处口径，
     * 而两处口径迟早对不上。
     *
     * <p>⚠️ {@code caseRow} 为 {@code null} 时返回一句说明而不是 {@code null}：
     * {@code snapshot_text} 是<b>必填</b>的（{@code PROVENANCE_SNAPSHOT_TEXT_REQUIRED}），
     * 返回 {@code null} 会让整次测算在写溯源这一步炸掉，
     * 而 {@code caseRow} 为空只在召回器与案例库之间出现漂移时才可能（那条案例刚被删）——
     * 那是要响的，但不该响在测算里。
     */
    private String buildCaseSnapshotText(ScoredCase scoredCase) {
        QlzgCaseDO row = scoredCase.caseRow();
        if (row == null) {
            return "案例 #" + scoredCase.caseId() + " 的行取不回来（写溯源时案例库已经查不到它），"
                    + "本行只留下终选事实：名次 " + scoredCase.sort()
                    + "，打分 " + num(scoredCase.score());
        }
        StringBuilder text = new StringBuilder(256);
        text.append("坐落：").append(QlzgCaseDisclosureBuilder.locationOf(row)).append('\n');
        text.append("来源类型：").append(sourceTypeText(row.getSourceType())).append('\n');
        text.append("成交日期：").append(row.getTransactionDate() == null
                ? UNFILLED : row.getTransactionDate()).append('\n');
        text.append("成交价：").append(num(row.getTransactionPrice()))
                .append(" 元；建筑面积：").append(num(row.getBuildingArea()))
                .append(" ㎡；单价：").append(num(row.getUnitPrice()))
                .append(" 元/㎡\n");
        if (row.getRealPriceRestored() != null) {
            // 🔴 还原价【必须】连着还原理由一起写：一个改过的数字不带理由，
            //    在档案里与「凭空造出来的数字」长得一模一样（QlzgCaseDO#realPriceRestored）
            text.append("还原后真实成交价：").append(num(row.getRealPriceRestored()))
                    .append(" 元；还原理由：")
                    .append(StrUtil.blankToDefault(row.getRestoreReason(), "（未记录）")).append('\n');
        }
        text.append("用途：").append(blankOr(row.getPurpose())).append("；权利性质：")
                .append(blankOr(row.getRightType())).append('\n');
        text.append("佐证类型：").append(evidenceKindText(row.getEvidenceKind()))
                .append("；佐证材料文件：#")
                .append(row.getEvidenceFileId() == null ? "（无）" : row.getEvidenceFileId())
                .append('\n');
        text.append("原始来源直链：").append(blankOr(row.getOriginUrl())).append('\n');
        if (row.getEnteredBy() != null) {
            text.append("录入人：").append(row.getEnteredBy()).append("，录入时间：")
                    .append(row.getEnteredAt() == null ? "（未记录）" : row.getEnteredAt())
                    .append('\n');
        }
        text.append("终选名次：").append(scoredCase.sort()).append("；打分：")
                .append(num(scoredCase.score())).append("；命中召回层：")
                .append(scoredCase.recallLayerHits() == null
                        ? "（无）" : scoredCase.recallLayerHits());
        return text.toString();
    }

    /**
     * 写逐步溯源（§11.8.1 的 CALC 类，<b>逐步</b>那一半）
     *
     * <p>🔴 一步一行，<b>不</b>是「一次测算一行」：D8 判据④要求点开一个数字能看到
     * {@code formula_text} 与 {@code step_order}，而修正链五步连乘时
     * 「哪一步开始偏的」只有逐步才答得出。整份算式塞进一行的话，
     * 那一行会有 500 字（{@code formula_text} 列宽上界），且读的人要自己找分号。
     *
     * <p>🔴 {@code source_id} 是 {@code qlzg_calculation.id}，<b>不是</b>
     * {@code qlzg_calc_result.id}：{@code step_order} 只存在于
     * {@code qlzg_calculation.output_snapshot.steps[]}，而 {@code qlzg_calc_result}
     * 是<b>综合</b>环节的行（一次结果确定对应多次测算），它压根没有步骤。
     * 综合那一层的 CALC 溯源<b>另外</b>写，{@code source_id} 才是 {@code calc_result.id}，
     * 落点是 {@code QlzgCalcResultDO#provenanceIds}。两个粒度并存，不是二选一。
     *
     * <p>🔴 最后一步的 {@code code} 是 {@code result_value}，所以「方法级的那个数」
     * <b>已经在</b>逐步里了，不需要再补一行 —— 补了就有两行说同一件事，
     * 而弹层会把它们并排显示，读的人会以为评估值被算了两次。
     *
     * @return 写出的溯源编号，<b>按 {@code step_order} 升序</b>（即报告里数字出现的先后）
     */
    private List<Long> writeCalcStepProvenance(Long calculationId, String methodCode,
                                               CalcResult result) {
        List<CalcResult.Step> steps = result.getSteps();
        if (steps == null || steps.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> ids = new ArrayList<>(steps.size());
        for (CalcResult.Step step : steps) {
            ids.add(provenanceService.create(
                    QlzgProvenanceService.CreateCommand.builder()
                            .sourceType(QlzgProvenanceSourceTypeEnum.CALC)
                            .sourceId(calculationId)
                            .locator(methodCode + " 第 " + step.stepOrder() + " 步（"
                                    + step.code() + "）")
                            .snapshotText(step.label() + "\n" + step.formulaText())
                            // 🔴 刻意【不传】snapshotAt，理由与
                            //    QlzgCalcResultServiceImpl#writeCombineProvenance 里那一段相同：
                            //    Service 对空值取的正是 now()，自己再取一次等于往算法路径上
                            //    搬一个时钟（QlzgCalcPathDisciplineGuardTest 判据④）。
                            //    ⚠️ 代价是这 N 行不再共享一个逐字节相同的 snapshot_at
                            //    （循环跨秒时会差一秒）。可以接受：把它们认成同一次测算的
                            //    靠的是 source_id 与 locator 里的步号，不是时间戳
                            .formulaText(step.formulaText())
                            .build()));
        }
        log.info("[writeCalcStepProvenance][测算({}) 方法({}) 写 CALC 类逐步溯源 {} 行]",
                calculationId, methodCode, ids.size());
        return ids;
    }

    /** 案例来源类型的中文。🔴 认不出来时原样回显，理由见 {@link #evidenceKindText} */
    private static String sourceTypeText(String sourceType) {
        if (StrUtil.isBlank(sourceType)) {
            return "（未登记）";
        }
        QlzgCaseSourceTypeEnum type = QlzgCaseSourceTypeEnum.of(sourceType);
        return type == null ? sourceType : type.getDescription();
    }

    /**
     * 佐证类型的中文。🔴 认不出来时<b>原样回显</b>，不吞掉
     *
     * <p>与 {@code QlzgCaseDisclosureBuilder#evidenceKindText} 同一条口径
     * （那边是 private，这里复制一份而不是把它改成 public：那是 R47 披露文本的一部分，
     * 措辞归机构话术库管，本方法要的是<b>档案</b>措辞，两者迟早会分岔）。
     * 回显一个陌生代码至少能看出「这里有个值、但它不在词表里」，
     * 而那通常意味着枚举与库里的数据漂了 —— 这是要修的信号，不该被抹平成空白。
     */
    private static String evidenceKindText(String evidenceKind) {
        if (StrUtil.isBlank(evidenceKind)) {
            return "未登记";
        }
        QlzgEvidenceKindEnum kind = QlzgEvidenceKindEnum.of(evidenceKind);
        return kind == null ? evidenceKind : kind.getDescription();
    }

    private static String blankOr(String text) {
        return StrUtil.isBlank(text) ? UNFILLED : text;
    }

    /**
     * 数字的档案写法。🔴 空值<b>不</b>走 {@code QlzgCalcNumbers.plain}（它对 null 返回 null，
     * 拼进文本会得到字面量「null」），而是回显成 {@link #UNFILLED}
     *
     * <p>「成交价：null 元」印在一份法定报告的溯源弹层上，
     * 读的人会以为是系统坏了；而「成交价：（未填写）」说的是一件<b>真实</b>的事 ——
     * 有些来源只给单价不给总价（{@code QlzgCaseDO#unitPrice} 的注释）。
     */
    private static String num(BigDecimal value) {
        return value == null ? UNFILLED : QlzgCalcNumbers.plain(value);
    }

    /**
     * ⑤ 的两份产出
     *
     * @param caseSet        终选的案例，喂给引擎
     * @param provenanceIds  每条终选案例一行 CASE 类溯源的编号，追加进
     *                       {@code qlzg_calculation.provenance_ids}
     */
    private record CaseWrite(List<ScoredCase> caseSet, List<Long> provenanceIds) {
    }

    /**
     * 一次终选的全部决定
     *
     * @param selectedCaseIds 被采纳的 caseId，<b>保序</b>（按召回名次）
     * @param rejectReasons   被剔除的 caseId → 理由。
     *                        🔴 未提交的候选<b>不在</b>这个 Map 里，它们的
     *                        {@code rejected_reason} 落 NULL ——
     *                        而那只在「一条都没选」时合法（见
     *                        {@link #validateCaseSelections} 里那一段）
     */
    private record CaseDecision(Set<Long> selectedCaseIds, Map<Long, String> rejectReasons) {

        static final CaseDecision EMPTY =
                new CaseDecision(Collections.emptySet(), Collections.emptyMap());
    }

    private String buildProcedureLimitReason(QlzgCaseRecallResult recall) {
        if (!Boolean.TRUE.equals(recall.getProcedureLimitedRequired())) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        if (StrUtil.isNotBlank(recall.getDispositionText())) {
            text.append(recall.getDispositionText());
        }
        if (StrUtil.isNotBlank(recall.getComparisonMethodBlockReason())) {
            if (!text.isEmpty()) {
                text.append('；');
            }
            text.append(recall.getComparisonMethodBlockReason());
        }
        return text.isEmpty() ? null : StrUtil.maxLength(text.toString(), 500);
    }

    // ========== VO 装配 ==========

    private QlzgCalculationRespVO toRespVO(QlzgCalculationDO calculation, String subjectName) {
        QlzgCalculationRespVO respVO = BeanUtils
                .toBean(calculation, QlzgCalculationRespVO.class);
        respVO.setSubjectName(subjectName);
        QlzgValuationMethodEnum methodEnum = QlzgValuationMethodEnum.of(calculation.getMethodCode());
        respVO.setMethodName(methodEnum == null ? null : methodEnum.getDescription());
        QlzgCalculationStatusEnum statusEnum = QlzgCalculationStatusEnum.of(calculation.getStatus());
        respVO.setStatusDescription(statusEnum == null ? null : statusEnum.getDescription());
        Map<String, Object> output = calculation.getOutputSnapshot() == null
                ? Collections.emptyMap() : calculation.getOutputSnapshot();
        respVO.setUnitPrice(asBigDecimal(output.get(OUT_KEY_UNIT_PRICE)));
        respVO.setErrorMessage(asString(output.get(OUT_KEY_ERROR_MESSAGE)));
        return respVO;
    }

    private List<QlzgCalculationDetailRespVO.CaseMatch> toCaseMatches(Long calculationId,
                                                                     Long subjectId,
                                                                     LocalDate baseDate) {
        List<QlzgCaseMatchDO> matches =
                caseMatchMapper.selectListByCalculationId(calculationId, subjectId);
        List<QlzgCalculationDetailRespVO.CaseMatch> result = new ArrayList<>(matches.size());
        for (QlzgCaseMatchDO match : matches) {
            QlzgCalculationDetailRespVO.CaseMatch one =
                    new QlzgCalculationDetailRespVO.CaseMatch();
            one.setId(match.getId());
            one.setCaseId(match.getCaseId());
            one.setScore(match.getScore());
            one.setScoreDetail(match.getScoreDetail());
            one.setRecallLayerHits(match.getRecallLayerHits());
            one.setSelected(match.getSelected());
            one.setSelectedBy(match.getSelectedBy());
            one.setSelectedAt(match.getSelectedAt());
            one.setRejectedReason(match.getRejectedReason());
            one.setSort(match.getSort());
            result.add(one);
        }
        fillCaseColumns(result, matches, baseDate);
        return result;
    }

    /**
     * 补上案例行自己的那几列（摘要 / 成交价 / 面积 / 单价 / 时点差）
     *
     * <p>🔴 这几列<b>刻意不冻进</b> {@code qlzg_case_match}：它们属于案例本身。
     * 冻一份的话，「案例被更正之后，旧测算的详情页显示的是哪个数」
     * 会变成一个需要解释的问题 —— 而算式<b>真正用到的</b>那几列
     * 已经在 {@code qlzg_calculation.input_snapshot.case_set} 里冻着了，
     * 那一份才是「这个数是怎么算出来的」的答案。
     * 详情页这一份是「这条案例现在长什么样」，两个问题两个答案，不合并。
     *
     * <p>🔴 走 {@code QlzgCaseMapper#selectVisibleByIds}（批量、带可见性）：
     * 逐条 {@code selectById} 会绕过共享案例的可见性口径
     * （{@code qlzg_case.tenant_id} 可空，NULL 是平台共享行），
     * 于是详情页可能显示出一条本机构无权看的案例的成交价。
     */
    private void fillCaseColumns(List<QlzgCalculationDetailRespVO.CaseMatch> result,
                                 List<QlzgCaseMatchDO> matches, LocalDate baseDate) {
        if (matches.isEmpty()) {
            return;
        }
        Set<Long> caseIds = new LinkedHashSet<>();
        for (QlzgCaseMatchDO match : matches) {
            if (match.getCaseId() != null) {
                caseIds.add(match.getCaseId());
            }
        }
        Map<Long, QlzgCaseDO> rows = new LinkedHashMap<>();
        for (QlzgCaseDO row : caseMapper.selectVisibleByIds(
                TenantContextHolder.getRequiredTenantId(), caseIds)) {
            rows.put(row.getId(), row);
        }
        for (int i = 0; i < result.size(); i++) {
            QlzgCaseDO row = rows.get(matches.get(i).getCaseId());
            if (row == null) {
                // 🔴 查不到有两种原因：案例被删了（{@code CASE_REFERENCED_BY_MATCH} 本应拦住，
                //    但历史数据里可能已经有了），或者它对当前租户不可见。
                //    两种都记一条 WARN 而不是抛：详情页少几列比整个打不开好
                log.warn("[fillCaseColumns] 案例 {} 查不到或不可见，详情页这几列留空",
                        matches.get(i).getCaseId());
                continue;
            }
            QlzgCalculationDetailRespVO.CaseMatch one = result.get(i);
            one.setCaseSummary(buildCaseSummary(row));
            one.setTransactionPrice(row.getTransactionPrice());
            one.setBuildingArea(row.getBuildingArea());
            one.setUnitPrice(row.getUnitPrice());
            one.setTransactionDate(row.getTransactionDate());
            one.setRealPriceRestored(row.getRealPriceRestored());
            one.setRestoreReason(row.getRestoreReason());
            // 🔴 时点差现算，不读库里：算式用的那一份已经冻在 input_snapshot 里，
            //    这一份是给详情页看的「按当前基准日算差多少天」
            one.setDealDateDiffDays(QlzgCaseScorer.dealDateDiffDays(baseDate,
                    row.getTransactionDate()));
        }
    }

    private static String buildCaseSummary(QlzgCaseDO caseRow) {
        StringBuilder text = new StringBuilder();
        if (StrUtil.isNotBlank(caseRow.getCommunityName())) {
            text.append(caseRow.getCommunityName());
        }
        if (StrUtil.isNotBlank(caseRow.getAddress())) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(caseRow.getAddress());
        }
        return text.isEmpty() ? null : text.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<QlzgCalculationDetailRespVO.Step> toSteps(Object raw) {
        List<QlzgCalculationDetailRespVO.Step> steps = new ArrayList<>();
        if (!(raw instanceof List<?> list)) {
            return steps;
        }
        for (Object element : list) {
            if (!(element instanceof Map<?, ?> map)) {
                continue;
            }
            QlzgCalculationDetailRespVO.Step step = new QlzgCalculationDetailRespVO.Step();
            step.setStepOrder(asInteger(map.get("step_order")));
            step.setCode(asString(map.get("code")));
            step.setLabel(asString(map.get("label")));
            step.setFormulaText(asString(map.get("formula_text")));
            step.setOutput(asBigDecimal(map.get("output")));
            steps.add(step);
        }
        return steps;
    }

    /**
     * 把 {@code output_snapshot} 里的一个嵌套对象读成 {@code Map}，读不出返回<b>空 Map</b>
     *
     * <p>🔴 <b>public</b> 而不是 {@code private}：读同一列的不止本类。
     * 三个消费者 —— 本类（详情页）、{@code QlzgCalcResultServiceImpl}（单价与
     * {@code disclosures.unit_price_basis}）、{@code QlzgCalcSheetExporter}
     * （计算成果表要读 {@code input_snapshot.subject_attrs.building_area}）。
     * 第三个是跨包的，所以包内可见不够。
     *
     * <p>🔴 返回空 Map 而不是 {@code null}：调用点一律是 {@code asMap(...).get(key)}，
     * 返回 {@code null} 的话每一处都得先判空，而漏判的那一处在
     * {@code output_snapshot} 缺键时抛 NPE —— 那是个没有 qlzg 错误码的异常，
     * 前端只能显示「系统异常」，而真实原因只是「这次测算没算出单价」。
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object raw) {
        return raw instanceof Map<?, ?> map ? (Map<String, Object>) map : Collections.emptyMap();
    }

    private static String asString(Object raw) {
        return raw == null ? null : raw.toString();
    }

    /**
     * 从快照里读一个日期
     *
     * <p>🔴 认两种形状：{@code "2026-10-30"}（写进去的就是这个）与
     * {@code [2026,10,30]}（Jackson 在没有 JavaTimeModule 的
     * {@code WRITE_DATES_AS_TIMESTAMPS} 默认下会把 {@code LocalDate} 写成数组 ——
     * 本仓已经栽过一次，见提交「修 LocalDate 被序列化成 [2026,10,1] 数组」）。
     * 只认字符串的话，那份历史快照读出来是 {@code null}，
     * 详情页的时点差整列空白，而<b>不报错</b>。
     */
    private static LocalDate parseDate(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof LocalDate date) {
            return date;
        }
        if (raw instanceof List<?> list && list.size() >= 3) {
            try {
                return LocalDate.of(asInteger(list.get(0)), asInteger(list.get(1)),
                        asInteger(list.get(2)));
            } catch (RuntimeException ex) {
                return null;
            }
        }
        try {
            return LocalDate.parse(raw.toString());
        } catch (RuntimeException ex) {
            log.warn("[parseDate] 快照里认不出来的日期「{}」，按空处理", raw);
            return null;
        }
    }

    private static Integer asInteger(Object raw) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        return raw == null ? null : Integer.valueOf(raw.toString());
    }

    /**
     * 把 {@code output_snapshot} 里的一个值读成 {@code BigDecimal}，读不出返回 {@code null}
     *
     * <p>🔴 <b>public</b> 而不是 {@code private}：三个消费者，见 {@link #asMap}。
     * JSON 数字反序列化出来可能是 {@code Integer} /
     * {@code Double} / {@code BigDecimal} / {@code String} 四种之一，
     * 🔴 而其中 {@code Double} 那一支<b>必须</b>经 {@code toString()} 再构造 ——
     * {@code new BigDecimal(120.5d)} 会把二进制近似值整个展开成
     * {@code 120.50000000000000000000000000000000000000000000000000000000000000}，
     * 那个串会一路印到报告上。两份实现的话，其中一份迟早会写成 {@code new BigDecimal(double)}。
     */
    public static BigDecimal asBigDecimal(Object raw) {
        if (raw instanceof BigDecimal decimal) {
            return decimal;
        }
        if (raw instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * 把快照里的一个编号读成 {@code Long}，读不出返回 {@code null}
     *
     * <p>🔴 <b>不</b>抛异常，与 {@link #asInteger} 那条<b>刻意不同</b>：
     * {@code asInteger} 的两个调用点都在 {@link #parseDate} 里、外面已经包了
     * {@code try/catch} 且退化成 {@code null}；而本方法的调用点是导出器
     * （{@code QlzgCalcSheetExporter} 读 {@code case_set[].case_id} 与
     * 步骤码 {@code case_<id>} 的后半截），那里一次导出要遍历几百个格子，
     * 一个认不出来的编号该让<b>那一格</b>空着，不该把整份工作簿变成 500。
     *
     * <p>⚠️ JSON 往返之后 {@code Long} 会变成 {@code Integer}（值小的时候），
     * 所以 {@code instanceof Long} 那一支单独写是不够的
     */
    public static Long asLong(Object raw) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw.toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

}
