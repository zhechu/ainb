package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRunReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseMatchDO;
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
import cn.enlev.ainb.module.qlzg.engine.valuation.ValuationMethod;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallResult;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamSnapshotService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_MATCH_CASE_NOT_IN_CANDIDATES;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_MATCH_REJECT_REASON_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCalculationServiceImpl} 的测试
 *
 * <h3>🔴 这里钉的是<b>编排顺序</b>，不是算式</h3>
 * 算式在 {@code QlzgCalcEngineServiceImplTest} 与四个 {@code ValuationMethod} 自己的测试里。
 * 本类钉的是那五件「顺序错了不报错、只是悄悄留下坏档案」的事：
 * <ol>
 * <li><b>占位行必须在冻口径与写终选之前</b> —— {@code qlzg_param_snapshot.calculation_id}
 *     与 {@code qlzg_case_match.calculation_id} 都是 NOT NULL，没有 id 就写不了它们；</li>
 * <li><b>占位行必须是 FAILED</b> —— 写成 SUCCESS 的话，进程在回填前被杀留下的是一条
 *     「成功、但结果值为空」的行，而 {@code result_value} 可空，界面上是个空白格，
 *     读的人以为是 0；</li>
 * <li><b>终选校验必须发生在占位行之前</b> —— 它属于「用户提交的清单不对」，
 *     不该留下一条 FAILED 行占档案；</li>
 * <li><b>引擎业务失败不回滚、确认闸失败回滚</b> —— 前者测算发生过（要留痕），
 *     后者没发生（占位行要跟着消失）；</li>
 * <li><b>{@code requiredKeys} 取自方法自己的声明</b> —— 拿品类 {@code param_schema} 的
 *     {@code required} 当清单的话，住宅品类下那 12 个键全是 {@code required=false}，
 *     参数确认闸<b>恒不拦</b>。</li>
 * </ol>
 *
 * <h3>🔴 桩分两层：{@code stubUntilEngine} 与 {@code stubHappyPath}</h3>
 * {@code BaseMockitoUnitTest} 是 STRICT_STUBS，多桩一个就报
 * {@code UnnecessaryStubbingException}，而它指向的是<b>那行正确的桩</b>，排查方向会整个跑偏。
 * 所以「引擎要失败」的用例调前者（不桩 {@code run}），只有正常跑通的用例调后者。
 *
 * <p>🔴 {@code @InjectMocks} 能填满本类的全部依赖，所以不需要 {@code ReflectionTestUtils}。
 * 与 {@code QlzgCalcEngineServiceImplTest} 的差别在于：那边要注入两个 {@code List<...>}
 * （Spring 按类型收集 Bean，Mockito 不会），这边全是单个接口。
 *
 * @author 走进新时代
 */
public class QlzgCalculationServiceImplTest extends BaseMockitoUnitTest {

    private static final Long SUBJECT_ID = 9001L;
    private static final Long PROJECT_ID = 8001L;
    private static final Long CALCULATION_ID = 77001L;
    /**
     * 一条参数快照自己写出的那行 PARAM 类溯源的编号
     *
     * <p>🔴 与快照编号（{@code 31L}）、与 {@code freeze} 的返回值（{@code 31L, 32L}）
     * <b>都不一样</b>，为的是让「把快照编号当成溯源编号写进
     * {@code qlzg_calculation.provenance_ids}」这个混淆能被测出来。
     * 三者取同一个数的话那条断言恒绿，而生产里它们来自两张表各自的自增序列
     */
    private static final Long SNAPSHOT_PROVENANCE_ID = 55001L;
    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final String MARKET_COMPARISON = QlzgValuationMethodEnum.MARKET_COMPARISON.getCode();
    private static final String INCOME_APPROACH = QlzgValuationMethodEnum.INCOME_APPROACH.getCode();
    private static final String COST = QlzgValuationMethodEnum.COST.getCode();

    @Mock
    private QlzgCalculationMapper calculationMapper;
    @Mock
    private QlzgCaseMatchMapper caseMatchMapper;
    @Mock
    private QlzgCaseMapper caseMapper;
    @Mock
    private QlzgCalcEngineService calcEngineService;
    @Mock
    private QlzgParamSnapshotService paramSnapshotService;
    @Mock
    private QlzgCaseRecallService caseRecallService;
    @Mock
    private QlzgSubjectService subjectService;
    @Mock
    private QlzgProjectService projectService;
    @Mock
    private QlzgCategoryService categoryService;
    /**
     * 🔴 I6-a 加的两个协作者。{@code @InjectMocks} 对<b>没有对应 mock</b> 的字段是
     * <b>静默留 null</b> 的，所以漏掉它们不会在装配那一刻报错，而是在被测代码
     * 第一次解引用时抛 NPE —— 报错指向「测算炸了」，不指向「测试少装了一个依赖」。
     * 实测（2026-11-04）本类 7 条用例就是这么红的。
     *
     * <p>⚠️ {@code provenanceService.create(...)} <b>刻意不打桩</b>：它返回 {@code Long}，
     * 未打桩时是 {@code null}，于是 {@code qlzg_calculation.provenance_ids} 会被写成
     * {@code [null, null]}。这与本类要验的东西无关（本类验的是测算编排与终选落库），
     * 而打桩就得 {@code lenient()} 包住 —— 十几条用例里有相当一部分压根走不到写溯源那一步，
     * STRICT_STUBS 会把「打了桩没用上」直接判红。
     * 🔴 溯源编号本身由 {@code QlzgProvenanceServiceImplTest} 与
     * {@code QlzgProvenanceMapperTest} 钉，不在这里重复
     */
    @Mock
    private QlzgCaseSourceMapper caseSourceMapper;
    @Mock
    private QlzgProvenanceService provenanceService;

    @InjectMocks
    private QlzgCalculationServiceImpl service;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ========== 夹具 ==========

    private QlzgSubjectDO subject() {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName("某住宅");
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("building_area", new BigDecimal("120.00"));
        subject.setAttrs(attrs);
        return subject;
    }

    private QlzgProjectDO project(String status) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY);
        project.setBaseDate(LocalDate.of(2026, 1, 1));
        project.setStatus(status);
        return project;
    }

    private QlzgCategoryDO category() {
        QlzgCategoryDO category = new QlzgCategoryDO();
        category.setCategoryCode(CATEGORY);
        return category;
    }

    private QlzgCalculationRunReqVO reqVO(String methodCode) {
        QlzgCalculationRunReqVO reqVO = new QlzgCalculationRunReqVO();
        reqVO.setSubjectId(SUBJECT_ID);
        reqVO.setMethodCode(methodCode);
        return reqVO;
    }

    private QlzgCalculationRunReqVO.CaseSelection selection(Long caseId, Boolean selected,
                                                            String reason) {
        QlzgCalculationRunReqVO.CaseSelection one = new QlzgCalculationRunReqVO.CaseSelection();
        one.setCaseId(caseId);
        one.setSelected(selected);
        one.setRejectedReason(reason);
        return one;
    }

    /** ①～② 段：校验用的桩，<b>一行库都不写</b> */
    private FakeMethod stubBasics(String methodCode, boolean requiresCaseSet) {
        return stubBasics(methodCode, requiresCaseSet, QlzgProjectStatusEnum.MATERIAL.getStatus());
    }

    /**
     * 🔴 项目状态做成入参而<b>不是</b>让用例自己再桩一次：
     * STRICT_STUBS 下「先桩 MATERIAL、再桩 SIGNED」会让<b>第一行</b>报
     * {@code UnnecessaryStubbingException}，而那一行是对的
     */
    private FakeMethod stubBasics(String methodCode, boolean requiresCaseSet, String projectStatus) {
        FakeMethod method = new FakeMethod(methodCode, requiresCaseSet);
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject());
        when(projectService.validateProjectModifiable(PROJECT_ID)).thenReturn(project(projectStatus));
        when(categoryService.validateCategoryUsable(CATEGORY)).thenReturn(category());
        when(calcEngineService.resolveMethod(methodCode, CATEGORY)).thenReturn(method);
        return method;
    }

    /** ③～⑤ 段：占位行能拿到自增 id、口径能冻上，但<b>不桩引擎</b> */
    private FakeMethod stubUntilEngine(String methodCode, boolean requiresCaseSet) {
        return stubUntilEngine(methodCode, requiresCaseSet,
                QlzgProjectStatusEnum.MATERIAL.getStatus());
    }

    private FakeMethod stubUntilEngine(String methodCode, boolean requiresCaseSet,
                                       String projectStatus) {
        FakeMethod method = stubBasics(methodCode, requiresCaseSet, projectStatus);
        when(calculationMapper.insert(any(QlzgCalculationDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgCalculationDO.class).setId(CALCULATION_ID);
            return 1;
        });
        // 🔴 这两个桩的返回值<b>刻意不一样</b>：freeze 给的是【快照编号】，
        //    快照行上挂的是【溯源编号】。它们在生产里来自两张表各自的自增序列，
        //    而 qlzg_calculation.provenance_ids 只认后者 ——
        //    把前者写进去就是多态外键指错表，且指过去的那一行【存在】，读一次也不报错。
        //    两边取同一个数的话，这条用例对那个混淆恒绿
        when(paramSnapshotService.freeze(any())).thenReturn(List.of(31L, 32L));
        when(paramSnapshotService.getSnapshotListByCalculationId(CALCULATION_ID))
                .thenReturn(List.of(snapshot(31L, "capitalization_rate")));
        return method;
    }

    /** 全链桩：引擎返回一次成功的测算 */
    private FakeMethod stubHappyPath(String methodCode, boolean requiresCaseSet) {
        return stubHappyPath(methodCode, requiresCaseSet,
                QlzgProjectStatusEnum.MATERIAL.getStatus());
    }

    /** 同上，但项目处在指定状态（用来钉「已 SIGNED 的项目不被拉回 VALUING」） */
    private FakeMethod stubHappyPath(String methodCode, boolean requiresCaseSet,
                                     String projectStatus) {
        FakeMethod method = stubUntilEngine(methodCode, requiresCaseSet, projectStatus);
        when(calcEngineService.run(any())).thenReturn(successOutcome());
        return method;
    }

    private QlzgParamSnapshotDO snapshot(Long id, String key) {
        QlzgParamSnapshotDO row = new QlzgParamSnapshotDO();
        row.setId(id);
        row.setCalculationId(CALCULATION_ID);
        row.setParamKey(key);
        row.setFrozenValueNum(new BigDecimal("0.0600"));
        row.setSourceType("PARAM_LIB");
        // 🔴 与快照编号<b>刻意不同</b>的一个数：provenance_ids 要装的是这一列，
        //    两列取同一个值的话「把快照编号当成溯源编号」那个混淆就测不出来
        row.setProvenanceId(SNAPSHOT_PROVENANCE_ID);
        return row;
    }

    private QlzgCalcEngineService.EngineOutcome successOutcome() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("method_code", INCOME_APPROACH);
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("result_value", new BigDecimal("2000000.00"));
        return new QlzgCalcEngineService.EngineOutcome(true, null, null,
                CalcResult.builder()
                        .resultValue(new BigDecimal("2000000.00"))
                        .resultValueUpper(new BigDecimal("2100000.00"))
                        .resultValueLower(new BigDecimal("1900000.00"))
                        .build(),
                input, output, "f".repeat(64), 12, null, null);
    }

    private QlzgCalcEngineService.EngineOutcome failedOutcome(Integer errorCode, String message) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("assemble_failed", Boolean.TRUE);
        return new QlzgCalcEngineService.EngineOutcome(false, null, null, null,
                input, new LinkedHashMap<>(), null, 3, errorCode, message);
    }

    /** 一个跑了召回的结果：候选按 {@code caseIds} 的顺序给 rank 1..N */
    private QlzgCaseRecallResult recall(boolean procedureLimited, Long... caseIds) {
        QlzgCaseRecallResult recall = new QlzgCaseRecallResult();
        recall.setProcedureLimitedRequired(procedureLimited);
        recall.setDispositionText("召回条数偏少");
        recall.setComparisonMethodBlockReason("不足三条");
        List<QlzgCaseRecallResult.ScoredCandidate> candidates = new ArrayList<>();
        int rank = 1;
        for (Long caseId : caseIds) {
            QlzgCaseDO row = new QlzgCaseDO();
            row.setId(caseId);
            row.setCommunityName("小区" + caseId);
            QlzgCaseRecallResult.ScoredCandidate candidate = new QlzgCaseRecallResult.ScoredCandidate();
            candidate.setRank(rank++);
            candidate.setScore(new BigDecimal("100"));
            candidate.setScoreDetail(new LinkedHashMap<>(Map.of("SAME_DISTRICT", 20)));
            candidate.setRecallLayerHits(List.of(1, 2));
            candidate.setDealDateDiffDays(214L);
            candidate.setCaseRow(row);
            candidates.add(candidate);
        }
        recall.setCandidates(candidates);
        return recall;
    }

    /**
     * 🔴 断错误码而<b>不只</b>断文案片段，理由与 {@code QlzgCalcEngineServiceImplTest}
     * 里的同名辅助一致：这些文案刻意写得很长，{@code assertServiceException} 比的是整句，
     * 改一个标点就让用例红得毫无信息量
     */
    private static void assertRejected(Runnable action, ErrorCode errorCode, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "，实际文案：" + ex.getMessage());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

    // ========== ① 编排顺序 ==========

    @Nested
    @DisplayName("编排顺序：占位行 → 冻口径 → 写终选 → 引擎 → 回填")
    class Orchestration {

        @Test
        @DisplayName("🔴 占位行在冻口径【之前】插入，且带上刚拿到的自增 id")
        void placeholderRowPrecedesFreeze() {
            stubHappyPath(INCOME_APPROACH, false);

            service.runCalculation(reqVO(INCOME_APPROACH));

            ArgumentCaptor<QlzgParamSnapshotService.FreezeCommand> captor =
                    ArgumentCaptor.forClass(QlzgParamSnapshotService.FreezeCommand.class);
            verify(paramSnapshotService).freeze(captor.capture());
            assertEquals(CALCULATION_ID, captor.getValue().calculationId(),
                    "freeze 必须拿到占位行的 id —— qlzg_param_snapshot.calculation_id 是 NOT NULL");
        }

        @Test
        @DisplayName("🔴 占位行是 FAILED + {\"placeholder\": true}，两个快照列都不是空的")
        void placeholderRowIsFailedWithAMarker() {
            stubHappyPath(INCOME_APPROACH, false);

            service.runCalculation(reqVO(INCOME_APPROACH));

            ArgumentCaptor<QlzgCalculationDO> captor = ArgumentCaptor.forClass(QlzgCalculationDO.class);
            verify(calculationMapper).insert(captor.capture());
            QlzgCalculationDO inserted = captor.getValue();
            assertEquals(QlzgCalculationStatusEnum.FAILED.getStatus(), inserted.getStatus(),
                    "写成 SUCCESS 的话，回填前进程被杀会留下一条「成功但结果值为空」的行，"
                            + "而 result_value 可空、界面显示空白格，读的人以为是 0");
            assertEquals(Boolean.TRUE, inserted.getInputSnapshot().get("placeholder"));
            assertEquals(Boolean.TRUE, inserted.getOutputSnapshot().get("placeholder"));
            assertEquals(SUBJECT_ID, inserted.getSubjectId());
            assertEquals(INCOME_APPROACH, inserted.getMethodCode());
            assertNotNull(inserted.getEngineVersion());
        }

        @Test
        @DisplayName("🔴 requiredKeys 取自【方法的声明】，不是品类 param_schema 的 required")
        void freezeUsesTheMethodsOwnRequiredKeys() {
            FakeMethod method = stubHappyPath(INCOME_APPROACH, false);
            method.requiredParamKeys = List.of("capitalization_rate", "vacancy_rate",
                    "operating_expense_ratio");

            service.runCalculation(reqVO(INCOME_APPROACH));

            ArgumentCaptor<QlzgParamSnapshotService.FreezeCommand> captor =
                    ArgumentCaptor.forClass(QlzgParamSnapshotService.FreezeCommand.class);
            verify(paramSnapshotService).freeze(captor.capture());
            assertEquals(List.of("capitalization_rate", "vacancy_rate", "operating_expense_ratio"),
                    List.copyOf(captor.getValue().requiredKeys()),
                    "拿 param_schema 的 required 当清单的话，住宅品类下那 12 个键全是 false，这一闸恒不拦");
            assertEquals(SUBJECT_ID, captor.getValue().subjectId());
            assertNull(captor.getValue().reportId());
        }

        @Test
        @DisplayName("引擎的输入是【冻结后的快照】，不是请求里那份")
        void engineReceivesTheFrozenSnapshots() {
            stubHappyPath(INCOME_APPROACH, false);

            service.runCalculation(reqVO(INCOME_APPROACH));

            ArgumentCaptor<QlzgCalcEngineService.EngineCommand> captor =
                    ArgumentCaptor.forClass(QlzgCalcEngineService.EngineCommand.class);
            verify(calcEngineService).run(captor.capture());
            QlzgCalcEngineService.EngineCommand command = captor.getValue();
            assertEquals(CALCULATION_ID, command.calculationId());
            assertEquals(1, command.snapshots().size());
            assertEquals("capitalization_rate", command.snapshots().get(0).getParamKey());
            assertEquals(LocalDate.of(2026, 1, 1), command.baseDate());
            assertEquals(CATEGORY, command.categoryCode());
            assertEquals(new BigDecimal("120.00"), command.subjectAttrs().get("building_area"));
        }

        @Test
        @DisplayName("成功 → 回填 SUCCESS + 三个结果值 + 溯源编号")
        void successIsWrittenBack() {
            stubHappyPath(INCOME_APPROACH, false);

            assertEquals(CALCULATION_ID, service.runCalculation(reqVO(INCOME_APPROACH)));

            ArgumentCaptor<QlzgCalculationDO> captor = ArgumentCaptor.forClass(QlzgCalculationDO.class);
            verify(calculationMapper).updateById(captor.capture());
            QlzgCalculationDO update = captor.getValue();
            assertEquals(CALCULATION_ID, update.getId());
            assertEquals(QlzgCalculationStatusEnum.SUCCESS.getStatus(), update.getStatus());
            assertEquals(0, new BigDecimal("2000000.00").compareTo(update.getResultValue()));
            assertEquals(0, new BigDecimal("2100000.00").compareTo(update.getResultValueUpper()));
            assertEquals(0, new BigDecimal("1900000.00").compareTo(update.getResultValueLower()));
            // 🔴 PARAM 那一批取的是【快照的 provenance_id】，不是 freeze 返回的快照编号。
            //    写成 [31, 32] 的话就是那个混淆：qlzg_provenance 里 31/32 是别的行
            //    （实测本机是另一份报告的 MANUAL 留痕），bindEvidence 会拿它们去 bindReport，
            //    而 QlzgCalcResultServiceImpl 会把它们原样吐给前端当「看依据」的入口
            assertEquals(List.of(SNAPSHOT_PROVENANCE_ID), update.getProvenanceIds());
            assertEquals(Integer.valueOf(12), update.getDurationMs());
            assertFalse(update.getOutputSnapshot().containsKey("error_message"),
                    "成功的一次不该带失败原因");
        }

        @Test
        @DisplayName("🔴 引擎业务失败【不回滚】：写 FAILED 行并把原因塞进 output_snapshot")
        void engineFailureIsRecordedNotRolledBack() {
            stubUntilEngine(INCOME_APPROACH, false);
            when(calcEngineService.run(any())).thenReturn(failedOutcome(1_042_006_001,
                    "缺少必需输入：capitalization_rate"));

            assertEquals(CALCULATION_ID, service.runCalculation(reqVO(INCOME_APPROACH)));

            ArgumentCaptor<QlzgCalculationDO> captor = ArgumentCaptor.forClass(QlzgCalculationDO.class);
            verify(calculationMapper).updateById(captor.capture());
            QlzgCalculationDO update = captor.getValue();
            assertEquals(QlzgCalculationStatusEnum.FAILED.getStatus(), update.getStatus());
            assertEquals(Integer.valueOf(1_042_006_001), update.getOutputSnapshot().get("error_code"),
                    "output_snapshot 是 NOT NULL，而「失败时写了什么」正是三年后翻档案要看的东西");
            assertEquals("缺少必需输入：capitalization_rate",
                    update.getOutputSnapshot().get("error_message"));
            assertNull(update.getResultValue());
        }

        @Test
        @DisplayName("🔴 确认闸失败【回滚】：异常原样抛出，一次回填都不发生")
        void confirmGateFailurePropagates() {
            stubBasics(INCOME_APPROACH, false);
            when(calculationMapper.insert(any(QlzgCalculationDO.class))).thenAnswer(invocation -> {
                invocation.getArgument(0, QlzgCalculationDO.class).setId(CALCULATION_ID);
                return 1;
            });
            when(paramSnapshotService.freeze(any()))
                    .thenThrow(new ServiceException(1_042_006_001, "缺少必需输入：capitalization_rate"));

            assertThrows(ServiceException.class, () -> service.runCalculation(reqVO(INCOME_APPROACH)));

            // 🔴 事务回滚会把占位行一起带走，所以「测算没发生过」这件事在库里是真的。
            //    这里断的是【没有回填】—— 一次回填会让 FAILED 的占位行看起来像跑完了
            verify(calculationMapper, never()).updateById(any(QlzgCalculationDO.class));
            verifyNoInteractions(caseMatchMapper);
            verify(calcEngineService, never()).run(any());
        }
    }

    // ========== ② 案例终选 ==========

    @Nested
    @DisplayName("案例终选：校验在占位行之前，写行在冻口径之后")
    class CaseSelection {

        @Test
        @DisplayName("🔴 提交了不在候选里的案例 → 抛错，且【一行都不写】")
        void unknownCaseIsRejectedBeforeAnyWrite() {
            stubBasics(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(selection(11L, true, null), selection(99L, true, null)));

            assertRejected(() -> service.runCalculation(reqVO),
                    CASE_MATCH_CASE_NOT_IN_CANDIDATES, "不在标的");

            // 🔴 CASE_MATCH_CASE_NOT_IN_CANDIDATES 是「用户提交的清单不对」，
            //    留下一条 FAILED 占位行等于在档案里造出一次没发生过的测算
            verify(calculationMapper, never()).insert(any(QlzgCalculationDO.class));
            verifyNoInteractions(paramSnapshotService);
        }

        @Test
        @DisplayName("🔴 剔除但不给理由 → 抛错（HITL 第 ② 闸）")
        void rejectionWithoutReasonIsRejected() {
            stubBasics(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(selection(11L, true, null), selection(12L, false, "  ")));

            assertRejected(() -> service.runCalculation(reqVO),
                    CASE_MATCH_REJECT_REASON_REQUIRED, "必须写明理由");

            verify(calculationMapper, never()).insert(any(QlzgCalculationDO.class));
        }

        @Test
        @DisplayName("🔴 剔除记录也必须出现在候选里 —— 否则档案里会多出一个假事实")
        void rejectedCaseMustAlsoBeACandidate() {
            stubBasics(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(selection(11L, true, null),
                    selection(88L, false, "太远了")));

            assertRejected(() -> service.runCalculation(reqVO),
                    CASE_MATCH_CASE_NOT_IN_CANDIDATES, "88");
        }

        @Test
        @DisplayName("选了至少一条时，【未提交】的候选也要逐条给理由")
        void unsubmittedCandidatesNeedReasonsOnceSomethingIsSelected() {
            stubBasics(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L, 13L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(selection(11L, true, null), selection(12L, false, "朝向差")));

            assertRejected(() -> service.runCalculation(reqVO),
                    CASE_MATCH_REJECT_REASON_REQUIRED, "13");
        }

        @Test
        @DisplayName("🔴 一条都没选时【不】要求给理由 —— 编出来的理由比没有理由更坏")
        void selectingNothingNeedsNoReasons() {
            stubHappyPath(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of());

            assertEquals(CALCULATION_ID, service.runCalculation(reqVO));

            // 🔴 候选行【照写】：它们是「评估师看过这些案例」的证据。
            //    而空的 caseSet 会让引擎落 CALCULATION_CASE_REQUIRED —— 那是诚实的结果，
            //    比「跑了比较法却一条案例都没支撑」的数好得多
            ArgumentCaptor<QlzgCaseMatchDO> captor = ArgumentCaptor.forClass(QlzgCaseMatchDO.class);
            verify(caseMatchMapper, times(2)).insert(captor.capture());
            assertTrue(captor.getAllValues().stream()
                    .allMatch(match -> QlzgCaseMatchDO.SELECTED_NO.equals(match.getSelected())));
            verify(calcEngineService).run(any());
        }

        @Test
        @DisplayName("同一条案例提交两次 → 取【后】一条的决定（与快照重复键同一口径）")
        void duplicateSubmissionLastDecisionWins() {
            stubHappyPath(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(
                    selection(11L, true, null),
                    selection(12L, true, null),
                    selection(11L, false, "改成剔除")));

            service.runCalculation(reqVO);

            ArgumentCaptor<QlzgCaseMatchDO> captor = ArgumentCaptor.forClass(QlzgCaseMatchDO.class);
            verify(caseMatchMapper, times(2)).insert(captor.capture());
            Map<Long, QlzgCaseMatchDO> byCaseId = new LinkedHashMap<>();
            for (QlzgCaseMatchDO match : captor.getAllValues()) {
                byCaseId.put(match.getCaseId(), match);
            }
            assertEquals(QlzgCaseMatchDO.SELECTED_NO, byCaseId.get(11L).getSelected(),
                    "后一条决定应当覆盖前一条");
            assertEquals("改成剔除", byCaseId.get(11L).getRejectedReason());
            assertEquals(QlzgCaseMatchDO.SELECTED_YES, byCaseId.get(12L).getSelected());
        }

        @Test
        @DisplayName("🔴 全部候选都写行，sort 取召回的 rank，不是重新排的序")
        void everyCandidateGetsARowWithItsRecallRank() {
            stubHappyPath(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L, 13L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            // 🔴 刻意按【逆序】提交：sort 必须仍来自 rank，否则权重表一改
            //    一份已出报告的「案例一 / 案例二 / 案例三」就悄悄换人
            reqVO.setCaseSelections(List.of(
                    selection(13L, false, "楼层不合适"),
                    selection(12L, true, null),
                    selection(11L, true, null)));

            service.runCalculation(reqVO);

            ArgumentCaptor<QlzgCaseMatchDO> captor = ArgumentCaptor.forClass(QlzgCaseMatchDO.class);
            verify(caseMatchMapper, times(3)).insert(captor.capture());
            Map<Long, QlzgCaseMatchDO> byCaseId = new LinkedHashMap<>();
            for (QlzgCaseMatchDO match : captor.getAllValues()) {
                byCaseId.put(match.getCaseId(), match);
                assertEquals(CALCULATION_ID, match.getCalculationId());
                assertEquals(SUBJECT_ID, match.getSubjectId());
                assertEquals(List.of(1, 2), match.getRecallLayerHits());
            }
            assertEquals(Integer.valueOf(1), byCaseId.get(11L).getSort());
            assertEquals(Integer.valueOf(2), byCaseId.get(12L).getSort());
            assertEquals(Integer.valueOf(3), byCaseId.get(13L).getSort());
            assertEquals(QlzgCaseMatchDO.SELECTED_YES, byCaseId.get(11L).getSelected());
            assertEquals(QlzgCaseMatchDO.SELECTED_NO, byCaseId.get(13L).getSelected());
            assertEquals("楼层不合适", byCaseId.get(13L).getRejectedReason());
            assertNull(byCaseId.get(11L).getRejectedReason(), "选中的行不该带剔除理由");
        }

        @Test
        @DisplayName("只有【终选的】那部分被投影成 ScoredCase 交给引擎")
        void onlySelectedCasesReachTheEngine() {
            stubHappyPath(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L, 12L, 13L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(
                    selection(11L, true, null),
                    selection(12L, true, null),
                    selection(13L, false, "楼层不合适")));

            service.runCalculation(reqVO);

            ArgumentCaptor<QlzgCalcEngineService.EngineCommand> captor =
                    ArgumentCaptor.forClass(QlzgCalcEngineService.EngineCommand.class);
            verify(calcEngineService).run(captor.capture());
            assertEquals(List.of(11L, 12L),
                    captor.getValue().caseSet().stream()
                            .map(scoredCase -> scoredCase.caseRow().getId()).toList());
        }

        @Test
        @DisplayName("🔴 方法不需要案例集、也没提交终选 → 压根不跑召回（省掉一次六层 SQL）")
        void noRecallWhenNothingNeedsIt() {
            stubHappyPath(COST, false);

            service.runCalculation(reqVO(COST));

            verifyNoInteractions(caseRecallService);
            verifyNoInteractions(caseMatchMapper);
        }

        @Test
        @DisplayName("🔴 不需要案例集但【提交了】终选 → 照样跑召回并写行（评估师看过就是证据）")
        void recallRunsWhenSelectionsAreSubmittedAnyway() {
            stubHappyPath(COST, false);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(true, 11L));
            QlzgCalculationRunReqVO reqVO = reqVO(COST);
            reqVO.setCaseSelections(List.of(selection(11L, false, "改用成本法")));

            service.runCalculation(reqVO);

            verify(caseMatchMapper).insert(any(QlzgCaseMatchDO.class));
            verify(projectService).markProcedureLimited(eq(PROJECT_ID), eq(true), anyString());
        }
    }

    // ========== ③ 项目状态与受限程序标记 ==========

    @Nested
    @DisplayName("项目状态推进与 procedure_limited 标记")
    class ProjectSideEffects {

        @Test
        @DisplayName("MATERIAL 的项目被推进到 VALUING")
        void materialProjectIsPushedToValuing() {
            stubHappyPath(INCOME_APPROACH, false);

            service.runCalculation(reqVO(INCOME_APPROACH));

            verify(projectService).updateProjectStatus(PROJECT_ID,
                    QlzgProjectStatusEnum.VALUING.getStatus());
        }

        @Test
        @DisplayName("🔴 已 SIGNED 的项目【不被拉回】 VALUING —— 报告盖了章，状态却显示测算中")
        void signedProjectIsNotDraggedBack() {
            stubHappyPath(INCOME_APPROACH, false, QlzgProjectStatusEnum.SIGNED.getStatus());

            service.runCalculation(reqVO(INCOME_APPROACH));

            verify(projectService, never()).updateProjectStatus(anyLong(), anyString());
        }

        @Test
        @DisplayName("🔴 没跑召回的方法【不动】 procedure_limited —— 它没有依据可作判断")
        void procedureLimitedIsOnlyWrittenWhenARecallRan() {
            stubHappyPath(COST, false);

            service.runCalculation(reqVO(COST));

            verify(projectService, never()).markProcedureLimited(anyLong(), anyBoolean(), any());
        }

        @Test
        @DisplayName("受限标记为真时，理由由处置文本与比较法阻断原因用「；」拼成")
        void procedureLimitReasonIsJoined() {
            stubHappyPath(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(true, 11L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(selection(11L, false, "改用别的方法")));

            service.runCalculation(reqVO);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(projectService).markProcedureLimited(eq(PROJECT_ID), eq(true), captor.capture());
            assertEquals("召回条数偏少；不足三条", captor.getValue());
        }

        @Test
        @DisplayName("受限标记为假时理由是 null，不写一句空话进档案")
        void noReasonWhenNotLimited() {
            stubHappyPath(MARKET_COMPARISON, true);
            when(caseRecallService.recallPreview(SUBJECT_ID)).thenReturn(recall(false, 11L));
            QlzgCalculationRunReqVO reqVO = reqVO(MARKET_COMPARISON);
            reqVO.setCaseSelections(List.of(selection(11L, true, null)));

            service.runCalculation(reqVO);

            verify(projectService).markProcedureLimited(eq(PROJECT_ID), eq(false), isNull());
        }
    }

    // ========== ④ 读路径 ==========

    @Nested
    @DisplayName("读路径：列表 / 详情 / bindReport")
    class ReadPaths {

        @Test
        @DisplayName("validateCalculationExists：查不到就抛 CALCULATION_NOT_EXISTS")
        void missingCalculationIsRejected() {
            assertRejected(() -> service.validateCalculationExists(7L),
                    CALCULATION_NOT_EXISTS, "测算记录不存在");
            assertNull(service.getCalculation(null));
        }

        @Test
        @DisplayName("🔴 bindReport 挂不满时【不抛但要响】：重新出稿不该整个失败")
        void bindReportReturnsTheActualCount() {
            when(calculationMapper.bindReport(eq(555L), anyCollection())).thenReturn(1);

            assertEquals(1, service.bindReport(555L, List.of(1L, 2L, 3L)));
        }

        @Test
        @DisplayName("按标的查列表：只取一次标的名字，不逐行查")
        void listBySubjectResolvesTheNameOnce() {
            QlzgCalculationDO one = calculation(1L, QlzgCalculationStatusEnum.SUCCESS.getStatus());
            QlzgCalculationDO two = calculation(2L, QlzgCalculationStatusEnum.FAILED.getStatus());
            two.getOutputSnapshot().put("error_message", "缺少必需输入");
            two.getOutputSnapshot().put("unit_price", "16666.67");
            when(calculationMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(List.of(two, one));
            when(subjectService.getSubject(SUBJECT_ID)).thenReturn(subject());

            List<QlzgCalculationRespVO> list = service.getCalculationRespListBySubjectId(SUBJECT_ID);

            assertEquals(2, list.size());
            verify(subjectService, times(1)).getSubject(SUBJECT_ID);
            assertEquals("某住宅", list.get(0).getSubjectName());
            assertEquals(QlzgValuationMethodEnum.INCOME_APPROACH.getDescription(),
                    list.get(0).getMethodName());
            assertEquals(QlzgCalculationStatusEnum.FAILED.getDescription(),
                    list.get(0).getStatusDescription());
            assertEquals("缺少必需输入", list.get(0).getErrorMessage());
            assertEquals(0, new BigDecimal("16666.67").compareTo(list.get(0).getUnitPrice()));
        }

        @Test
        @DisplayName("🔴 详情的基准日取【冻在 input_snapshot 里的那一份】，不现查项目")
        void detailReadsTheFrozenBaseDate() {
            TenantContextHolder.setTenantId(131L);
            QlzgCalculationDO row = calculation(CALCULATION_ID,
                    QlzgCalculationStatusEnum.SUCCESS.getStatus());
            row.getInputSnapshot().put("base_date", "2025-06-01");
            row.getOutputSnapshot().put("steps", List.of(
                    step(1, "net_income", "净收益", "A × (1 - v)", "120000.00"),
                    step(2, "value", "评估值", "A / R", "2000000.00")));
            row.getOutputSnapshot().put("fingerprint", "abc");
            row.getOutputSnapshot().put("formula_text", "V = A / R");
            row.getOutputSnapshot().put("result_value", "2000000.00");
            stubDetail(row, List.of(snapshot(31L, "capitalization_rate")), caseRow());

            QlzgCalculationDetailRespVO detail = service.getCalculationDetail(CALCULATION_ID);

            assertEquals(1, detail.getFrozenParams().size());
            assertEquals("abc", detail.getFingerprint());
            assertEquals("V = A / R", detail.getFormulaText());
            assertEquals(0, new BigDecimal("2000000.00").compareTo(detail.getResultValue()));
            // 🔴 步骤必须是【有序】的：MySQL 的 json 列会重排对象键，
            //    用 Map<Integer, Step> 存的话读出来是 1, 10, 11, 2 —— 报告里的步骤会乱序而不报错
            assertEquals(List.of(1, 2), detail.getSteps().stream()
                    .map(QlzgCalculationDetailRespVO.Step::getStepOrder).toList());
            assertEquals("净收益", detail.getSteps().get(0).getLabel());
            assertEquals(1, detail.getCaseMatches().size());
            assertEquals("某小区 某路 1 号", detail.getCaseMatches().get(0).getCaseSummary());
            // 🔴 151 天 = 2025-01-01 与【快照里那个】2025-06-01 之差，
            //    而不是与 project.baseDate（2026-01-01）之差 —— 现查项目的话，
            //    改一次基准日就让一份已出报告的详情页悄悄换口径，而结果值不动
            assertEquals(Long.valueOf(151L), detail.getCaseMatches().get(0).getDealDateDiffDays());
        }

        @Test
        @DisplayName("🔴 快照里的日期是 [2026,1,1] 数组形状也认得（Jackson 那个老坑）")
        void detailAcceptsArrayShapedDates() {
            TenantContextHolder.setTenantId(131L);
            QlzgCalculationDO row = calculation(CALCULATION_ID,
                    QlzgCalculationStatusEnum.SUCCESS.getStatus());
            row.getInputSnapshot().put("base_date", List.of(2025, 6, 1));
            stubDetail(row, List.of(), caseRow());

            QlzgCalculationDetailRespVO detail = service.getCalculationDetail(CALCULATION_ID);

            assertEquals(Long.valueOf(151L), detail.getCaseMatches().get(0).getDealDateDiffDays(),
                    "认不出数组形状的话这一列整片空白，而不报错");
        }

        @Test
        @DisplayName("案例查不到或不可见 → 那几列留空，详情页照常打开")
        void invisibleCaseLeavesColumnsBlank() {
            TenantContextHolder.setTenantId(131L);
            QlzgCalculationDO row = calculation(CALCULATION_ID,
                    QlzgCalculationStatusEnum.SUCCESS.getStatus());
            stubDetail(row, List.of(), null);

            QlzgCalculationDetailRespVO detail = service.getCalculationDetail(CALCULATION_ID);

            assertEquals(1, detail.getCaseMatches().size());
            assertNull(detail.getCaseMatches().get(0).getCaseSummary());
            assertNull(detail.getCaseMatches().get(0).getDealDateDiffDays());
        }

        private QlzgCaseDO caseRow() {
            QlzgCaseDO caseRow = new QlzgCaseDO();
            caseRow.setId(11L);
            caseRow.setCommunityName("某小区");
            caseRow.setAddress("某路 1 号");
            caseRow.setTransactionDate(LocalDate.of(2025, 1, 1));
            caseRow.setTransactionPrice(new BigDecimal("1000000.00"));
            return caseRow;
        }

        /** 详情页三条用例共用的桩：一条终选行挂着 caseId=11 */
        private void stubDetail(QlzgCalculationDO row, List<QlzgParamSnapshotDO> snapshots,
                                QlzgCaseDO caseRow) {
            when(calculationMapper.selectById(CALCULATION_ID)).thenReturn(row);
            when(subjectService.getSubject(SUBJECT_ID)).thenReturn(subject());
            when(paramSnapshotService.getSnapshotListByCalculationId(CALCULATION_ID))
                    .thenReturn(snapshots);
            QlzgCaseMatchDO match = new QlzgCaseMatchDO();
            match.setId(1L);
            match.setCaseId(11L);
            match.setSort(1);
            when(caseMatchMapper.selectListByCalculationId(CALCULATION_ID, SUBJECT_ID))
                    .thenReturn(List.of(match));
            when(caseMapper.selectVisibleByIds(eq(131L), anyCollection()))
                    .thenReturn(caseRow == null ? List.of() : List.of(caseRow));
        }
    }

    // ========== 辅助 ==========

    private static QlzgCalculationDO calculation(Long id, String status) {
        QlzgCalculationDO row = new QlzgCalculationDO();
        row.setId(id);
        row.setSubjectId(SUBJECT_ID);
        row.setMethodCode(INCOME_APPROACH);
        row.setEngineVersion("1.0.0");
        row.setStatus(status);
        row.setInputSnapshot(new LinkedHashMap<>());
        row.setOutputSnapshot(new LinkedHashMap<>());
        return row;
    }

    private static Map<String, Object> step(int order, String code, String label,
                                            String formula, String output) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("step_order", order);
        map.put("code", code);
        map.put("label", label);
        map.put("formula_text", formula);
        map.put("output", output);
        return map;
    }

    /**
     * 一个只用于编排断言的假方法
     *
     * <p>🔴 与 {@code QlzgCalcEngineServiceImplTest} 里那个同名夹具<b>刻意不共享</b>：
     * 那边要能抛异常、要能换结果，这边只关心它声明了什么。
     * 共享一份的话，两边的需求会互相牵着走
     */
    private static final class FakeMethod implements ValuationMethod {

        private final String code;
        private final boolean needsCaseSet;
        private List<String> requiredParamKeys = List.of("capitalization_rate");

        private FakeMethod(String code, boolean needsCaseSet) {
            this.code = code;
            this.needsCaseSet = needsCaseSet;
        }

        @Override
        public String methodCode() {
            return code;
        }

        @Override
        public CalcResult calculate(CalcContext ctx) {
            throw new UnsupportedOperationException("编排测试不该走到算式");
        }

        @Override
        public List<String> requiredOperators() {
            return List.of();
        }

        @Override
        public boolean supports(String categoryCode) {
            return true;
        }

        @Override
        public List<String> requiredParamKeys() {
            return requiredParamKeys;
        }

        @Override
        public Set<String> requiredSubjectAttrs() {
            return Set.of("building_area");
        }

        @Override
        public boolean requiresCaseSet() {
            return needsCaseSet;
        }
    }

}
