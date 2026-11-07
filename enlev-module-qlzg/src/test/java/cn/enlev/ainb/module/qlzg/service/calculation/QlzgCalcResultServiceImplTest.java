package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultDetermineReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalcResultDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalcResultMapper;
import cn.enlev.ainb.module.qlzg.engine.operator.RatioCalculator;
import cn.enlev.ainb.module.qlzg.engine.operator.UnitPriceRatioCalculator;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgCombineTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_NOT_BELONG;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_NOT_SUCCESS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_COMBINE_TYPE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_DETERMINATION_REASON_BAN_ONLY;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_DETERMINATION_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_DETERMINATION_REASON_TOO_SHORT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_FINAL_VALUE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_FINAL_VALUE_TOO_LARGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_SINGLE_NEEDS_ONE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHTS_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHTS_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHT_NOT_POSITIVE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHT_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHT_SUM_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCalcResultServiceImpl} 的测试 —— §11.4.3
 *
 * <h3>🔴 断言一律走 {@link QlzgCalcNumbers#plain} 的<b>文本</b>，不用 {@code BigDecimal#equals}</h3>
 * 本仓已经在这上面栽过一次（{@code QlzgParamSnapshotServiceImplTest}）：
 * {@code equals} 连 scale 一起比，夹具给 {@code 0.06}、实现算出 {@code 0.0600} 就红，
 * 而红的原因与「值算错了」毫无关系。比文本的额外好处是它<b>连 scale 一起钉住</b>了 ——
 * 而 scale 在这里不是无关细节：{@code deviation_rate} 列是 {@code decimal(8,4)}，
 * 算出 8 位小数会在写库那一刻被 MySQL 悄悄截掉。
 *
 * <h3>🔴 桩分四层，按需组合，<b>不要</b>图省事全桩上</h3>
 * {@code BaseMockitoUnitTest} 是 STRICT_STUBS，多桩一个就报
 * {@code UnnecessaryStubbingException}，而它指向的是<b>那行正确的桩</b>，排查方向会整个跑偏。
 * 具体到本类：{@code stubRatio*} 只有走到「定单价」那一步的用例才能桩 ——
 * {@code SINGLE} 档命中测算自带的 {@code output_snapshot.unit_price} 时<b>压根不调</b>
 * {@code unitPriceRatioCalculator}，桩了就红。
 *
 * @author 走进新时代
 */
public class QlzgCalcResultServiceImplTest extends BaseMockitoUnitTest {

    private static final Long SUBJECT_ID = 9001L;
    private static final Long PROJECT_ID = 8001L;
    private static final Long RESULT_ID = 55001L;
    private static final Long REPORT_ID = 66001L;
    /** 打桩 {@code provenanceService.create} 的返回值，理由见那个 {@code @Mock} 字段的注释 */
    private static final Long PROVENANCE_ID = 44001L;

    /** 市场比较法，1_200_000 元，单价 10_000 元/㎡，建筑面积 120 ㎡ */
    private static final Long C1 = 77001L;
    /** 收益法，1_400_000 元，<b>没有</b>自带单价 */
    private static final Long C2 = 77002L;
    /** 成本法，1_000_000 元 */
    private static final Long C3 = 77003L;

    private static final String MARKET_COMPARISON = QlzgValuationMethodEnum.MARKET_COMPARISON.getCode();
    private static final String INCOME_APPROACH = QlzgValuationMethodEnum.INCOME_APPROACH.getCode();
    private static final String COST = QlzgValuationMethodEnum.COST.getCode();
    private static final String HYPOTHETICAL_DEVELOPMENT =
            QlzgValuationMethodEnum.HYPOTHETICAL_DEVELOPMENT.getCode();

    /**
     * 一句能通过 R08 三道检查的取舍理由
     *
     * <p>🔴 长度与「剔掉禁语后仍有内容」两件事由 {@link #fixturesSatisfyTheGateTheyAreMeantToPass}
     * 钉住。手写一句话再手数它的字数，是把同一个判断做了两遍 ——
     * 抄错一个字的话，「本该通过」的用例红起来完全看不出原因。
     */
    private static final String REASON_OK =
            "本标的所在片区近半年成交活跃、可比案例充足且修正幅度均在合理区间，"
                    + "故采信市场比较法的结果作为最终评估值；收益法所用报酬率取自机构内部规定，"
                    + "其假设与本标的的实际经营情况不完全相符。";

    /** 含禁语<b>但仍有实质内容</b>的一句 —— R08 判的是「剔完还剩多少」，不是「有没有出现过禁语」 */
    private static final String REASON_WITH_BAN_PHRASE =
            "本标的所在片区近半年成交活跃、可比案例充足，经综合分析后采信市场比较法的结果；"
                    + "收益法所用报酬率取自机构内部规定，其假设与本标的实际经营情况不完全相符。";

    /**
     * 剔掉禁语与标点之后<b>什么都不剩</b>的一句，且长度<b>够</b> 50 字
     *
     * <p>🔴 长度必须够，否则它会先撞上 046（太短）而不是 047（只有套话），
     * 用例照样红、但红在错误的错误码上 —— 而「046 拦住了 047 该拦的东西」
     * 恰恰是本类要查的那种故障
     */
    private static final String REASON_BAN_ONLY = "经综合分析，综合确定。".repeat(5);

    @Mock
    private QlzgCalcResultMapper calcResultMapper;
    @Mock
    private QlzgCalculationService calculationService;
    @Mock
    private QlzgSubjectService subjectService;
    @Mock
    private QlzgProjectService projectService;
    @Mock
    private UnitPriceRatioCalculator unitPriceRatioCalculator;
    /**
     * 🔴 I6-a 加的协作者：结果确定会写一行 CALC 类溯源（综合那一层）
     *
     * <p>⚠️ 这一个<b>必须打桩</b>，与 {@code QlzgCalculationServiceImplTest} 里那个刻意不打桩的
     * 不同：那边 {@code create} 的返回值只是被 {@code add} 进一个 {@code ArrayList}，
     * 而这边它进的是 {@code List.of(provenanceId)} —— {@code List.of} <b>不收 null</b>，
     * 未打桩时返回的 null 会当场抛 NPE，把「结果确定成功」变成「结果确定失败」。
     *
     * <p>🔴 用 {@code lenient()}：本类十几条用例里有一半是<b>校验失败</b>的路径
     * （权重不合、理由太短、值超界……），它们在写溯源之前就抛了，
     * STRICT_STUBS 下「打了桩没用上」本身就算一条失败
     */
    @Mock
    private QlzgProvenanceService provenanceService;

    @InjectMocks
    private QlzgCalcResultServiceImpl service;

    @BeforeEach
    void setUp() {
        lenient().when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 夹具 ====================

    private QlzgSubjectDO subject() {
        return subject(new BigDecimal("120.00"));
    }

    private QlzgSubjectDO subject(BigDecimal buildingArea) {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName("某住宅一套");
        Map<String, Object> attrs = new LinkedHashMap<>();
        if (buildingArea != null) {
            attrs.put("building_area", buildingArea);
        }
        subject.setAttrs(attrs);
        return subject;
    }

    private QlzgProjectDO project() {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        return project;
    }

    /** 市场比较法：结果值 + 引擎自己算出的单价（比较法会往 output_snapshot 里写 unit_price） */
    private QlzgCalculationDO marketComparison(String resultValue, String unitPrice) {
        QlzgCalculationDO row = calculation(C1, MARKET_COMPARISON, resultValue);
        if (unitPrice != null) {
            Map<String, Object> output = new LinkedHashMap<>();
            output.put("unit_price", new BigDecimal(unitPrice));
            Map<String, Object> disclosures = new LinkedHashMap<>();
            disclosures.put("unit_price_basis", "建筑面积");
            output.put("disclosures", disclosures);
            row.setOutputSnapshot(output);
        }
        return row;
    }

    private QlzgCalculationDO calculation(Long id, String methodCode, String resultValue) {
        return calculation(id, methodCode, resultValue, QlzgCalculationStatusEnum.SUCCESS.getStatus());
    }

    private QlzgCalculationDO calculation(Long id, String methodCode, String resultValue,
                                          String status) {
        QlzgCalculationDO row = new QlzgCalculationDO();
        row.setId(id);
        row.setSubjectId(SUBJECT_ID);
        row.setMethodCode(methodCode);
        row.setStatus(status);
        row.setResultValue(resultValue == null ? null : new BigDecimal(resultValue));
        return row;
    }

    private QlzgCalcResultDetermineReqVO reqVO(String combineType, Long... calculationIds) {
        QlzgCalcResultDetermineReqVO reqVO = new QlzgCalcResultDetermineReqVO();
        reqVO.setSubjectId(SUBJECT_ID);
        reqVO.setCombineType(combineType);
        reqVO.setCalculationIds(List.of(calculationIds));
        reqVO.setDeterminationReason(REASON_OK);
        return reqVO;
    }

    private QlzgCalcResultDetermineReqVO.WeightItem weight(Long calculationId, String value,
                                                           String reason) {
        QlzgCalcResultDetermineReqVO.WeightItem item = new QlzgCalcResultDetermineReqVO.WeightItem();
        item.setCalculationId(calculationId);
        item.setWeight(value == null ? null : new BigDecimal(value));
        item.setReason(reason);
        return item;
    }

    // ---------- 桩：四层，按需组合 ----------

    /** ①：标的与项目 */
    private void stubBasics() {
        stubBasics(new BigDecimal("120.00"));
    }

    private void stubBasics(BigDecimal buildingArea) {
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject(buildingArea));
        when(projectService.validateProjectModifiable(PROJECT_ID)).thenReturn(project());
    }

    /** ③：这个标的下跑过的全部测算（🔴 Service 那一层不过滤状态，所以桩里可以放 STALE / FAILED） */
    private void stubCalculations(QlzgCalculationDO... rows) {
        when(calculationService.getCalculationListBySubjectId(SUBJECT_ID)).thenReturn(List.of(rows));
    }

    /**
     * ⑧：单价算得出来
     *
     * <p>🔴 本桩是漏斗里<b>唯一</b>用 {@code lenient()} 包起来的，理由写清楚免得下一个人
     * 当成偷懒把它改回严格：{@code resolveUnitPrice} 在 {@code SINGLE} 档且那次测算自己
     * 已经算出 {@code output_snapshot.unit_price} 时<b>直接用它</b>，压根不调比率计算器
     * （这正是本类要钉的行为之一，见 ① 的「引擎给过的单价原样透传」）。
     * 而本类里 {@code SINGLE} + C1 的用例有二十来条（⑤⑥⑨⑩ 都用它当最省事的载体），
     * 严格模式下每一条都会报 {@code UnnecessaryStubbingException}。
     *
     * <p>⚠️ 把它从漏斗里摘掉、改成每条用例自己加，代价不是多写二十行 ——
     * 是漏写的那一条<b>不报错</b>：单价只是变成 {@code null}，
     * 而二十来条用例里没有一条断言单价，红的会是别的用例、指向别的地方。
     *
     * <p>🔴 放宽之后「比率计算器不再被调用」这个回归<b>并没有失去守卫</b>：
     * ① 的「1300000/120 → 10833.33」与 ⑦ 的两条都直接断言了派生出来的单价值，
     * 那个值只可能来自本桩。信号从「严格模式报多余」换成了「断言报数值不对」，
     * 后者指向的位置反而更准。
     */
    private void stubRatioApplicable(String unitPrice) {
        lenient().when(unitPriceRatioCalculator.ratio(any(), any(), anyString()))
                .thenReturn(RatioCalculator.RatioResult.of(new BigDecimal(unitPrice), "建筑面积"));
    }

    /** ⑧：单价算不出来（建筑面积缺失） */
    private void stubRatioNotApplicable(String reason) {
        when(unitPriceRatioCalculator.ratio(any(), any(), anyString()))
                .thenReturn(RatioCalculator.RatioResult.notApplicable("建筑面积", reason));
    }

    /** 写库：让 insert 回填自增 id，与 {@code QlzgCalculationServiceImplTest} 同一个手法 */
    private void stubInsert() {
        when(calcResultMapper.insert(any(QlzgCalcResultDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgCalcResultDO.class).setId(RESULT_ID);
            return 1;
        });
    }

    /** {@code determine} 的全链桩 */
    private void stubDetermine(QlzgCalculationDO... rows) {
        stubBasics();
        stubCalculations(rows);
        stubRatioApplicable("10833.3333");
        stubInsert();
    }

    /**
     * {@code preview} 的全链桩
     *
     * <p>🔴 <b>刻意不桩 insert</b>：预览不写库，桩了就会被 STRICT_STUBS 判成多余。
     * 而这条「多余」恰恰是本类最该看见的信号 —— 它意味着预览开始写库了
     */
    private void stubPreview(QlzgCalculationDO... rows) {
        stubBasics();
        stubCalculations(rows);
        stubRatioApplicable("10833.3333");
    }

    /** 取到那一行 + 它的标的与测算，用于读侧用例 */
    private QlzgCalcResultDO stubRead(QlzgCalcResultDO row, QlzgCalculationDO... calculations) {
        when(calcResultMapper.selectById(row.getId())).thenReturn(row);
        when(subjectService.getSubject(SUBJECT_ID)).thenReturn(subject());
        stubCalculations(calculations);
        stubRatioApplicable("10833.3333");
        return row;
    }

    private QlzgCalcResultDO storedRow(Long id, String combineType, String finalValue,
                                       List<Long> calculationIds) {
        QlzgCalcResultDO row = new QlzgCalcResultDO();
        row.setId(id);
        row.setSubjectId(SUBJECT_ID);
        row.setCombineType(combineType);
        row.setCalculationIds(calculationIds);
        row.setFinalValue(new BigDecimal(finalValue));
        row.setFinalUnitPrice(new BigDecimal("10000.00"));
        row.setFinalValueInWords("壹佰贰拾万元整");
        row.setDeterminationReason(REASON_OK);
        row.setDeviationRate(new BigDecimal("0.1667"));
        return row;
    }

    private QlzgCalcResultDO captureInserted() {
        return captureInserted(1, 1);
    }

    /**
     * 一条用例里跑了多次 {@code determine} 时，取第 {@code occurrence} 次插进去的那一行
     *
     * <p>🔴 无参那个重载刻意断言「正好一次」而不是「至少一次」：
     * 「预览不写库」那一组靠的就是这句话。这里把次数显式传进来，
     * 于是「跑两次就该插两行」同样被钉住 —— 少插一行会让 {@code getAllValues()} 越界，
     * 多插一行会让 {@code times(total)} 红
     */
    private QlzgCalcResultDO captureInserted(int total, int occurrence) {
        ArgumentCaptor<QlzgCalcResultDO> captor = ArgumentCaptor.forClass(QlzgCalcResultDO.class);
        verify(calcResultMapper, times(total)).insert(captor.capture());
        return captor.getAllValues().get(occurrence - 1);
    }

    /**
     * 🔴 断错误码而<b>不只</b>断文案片段，理由与 {@code QlzgCalculationServiceImplTest}
     * 里的同名辅助一致：这些文案刻意写得很长，改一个标点就让用例红得毫无信息量
     */
    private static void assertRejected(Runnable action, ErrorCode errorCode, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "，实际文案：" + ex.getMessage());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

    private static void assertRejected(Runnable action, ErrorCode errorCode) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "，实际文案：" + ex.getMessage());
    }

    private static String plain(BigDecimal value) {
        return QlzgCalcNumbers.plain(value);
    }

    // ==================== ⓪ 夹具自己得站得住 ====================

    @Test
    @DisplayName("夹具：三句取舍理由各自满足/不满足 R08 的判据——否则「通过」的用例是靠别的原因过的")
    void fixturesSatisfyTheGateTheyAreMeantToPass() {
        int minLen = QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_MIN_LEN;
        assertTrue(REASON_OK.length() >= minLen,
                "REASON_OK 只有 " + REASON_OK.length() + " 字，过不了 R08 的长度关");
        assertTrue(REASON_WITH_BAN_PHRASE.length() >= minLen,
                "REASON_WITH_BAN_PHRASE 只有 " + REASON_WITH_BAN_PHRASE.length() + " 字");
        assertTrue(REASON_BAN_ONLY.length() >= minLen,
                "REASON_BAN_ONLY 只有 " + REASON_BAN_ONLY.length() + " 字 —— "
                        + "🔴 它必须先过长度关，才会走到「只有套话」那一道；"
                        + "否则用例红在 046 上，而 046 拦住 047 恰恰是本类要查的故障");

        // REASON_OK 不含禁语；REASON_WITH_BAN_PHRASE 含一句但剔完还有内容
        for (String phrase : QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_BAN_PHRASES) {
            assertFalse(REASON_OK.contains(phrase), "REASON_OK 不该含禁语「" + phrase + "」");
            assertFalse(REASON_WITH_BAN_PHRASE.replace(phrase, "").isBlank(),
                    "REASON_WITH_BAN_PHRASE 剔掉「" + phrase + "」之后不该什么都不剩");
        }
        assertTrue(REASON_WITH_BAN_PHRASE.contains("经综合分析"),
                "这一句夹具的用途就是「含禁语但有实质内容」，不含禁语的话用例是空转的");
    }

    // ==================== ① 五档综合方式的算式 ====================

    @Nested
    @DisplayName("五档综合方式：三档服务端算，两档评估师给")
    class CombineTypes {

        @Test
        @DisplayName("SINGLE：最终值取那一次测算的结果值，单价直接沿用引擎算出的那一个")
        void singleTakesTheCalculationValueAndItsOwnUnitPrice() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));
            stubInsert();

            service.determine(reqVO("SINGLE", C1));

            QlzgCalcResultDO row = captureInserted();
            assertEquals("1200000.00", plain(row.getFinalValue()));
            assertEquals("壹佰贰拾万元整", row.getFinalValueInWords());
            // 🔴 单价沿用引擎那一个，【不】反推。反推的话 result_value 是
            //    scale(单价 × 面积, 2) 的结果，除回去会与测算详情页差几分钱 ——
            //    同一份报告的两个页面各说一个单价，质询现场的答案是「不可靠」
            assertEquals("10000.00", plain(row.getFinalUnitPrice()));
            verify(unitPriceRatioCalculator, never()).ratio(any(), any(), anyString());
        }

        @Test
        @DisplayName("SINGLE：那一次测算没给单价时才反推，且反推结果舍入到 2 位")
        void singleDerivesTheUnitPriceWhenTheEngineGaveNone() {
            stubDetermine(calculation(C2, INCOME_APPROACH, "1400000.00"));

            service.determine(reqVO("SINGLE", C2));

            QlzgCalcResultDO row = captureInserted();
            assertEquals("1400000.00", plain(row.getFinalValue()));
            // 桩给的是 10833.3333，落库前必须舍到 decimal(24,2) 能存的 2 位
            assertEquals("10833.33", plain(row.getFinalUnitPrice()));
        }

        @Test
        @DisplayName("ARITHMETIC_MEAN：(1_200_000 + 1_400_000) / 2 = 1_300_000.00")
        void arithmeticMeanAveragesTheParticipants() {
            stubDetermine(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            service.determine(reqVO("ARITHMETIC_MEAN", C1, C2));

            QlzgCalcResultDO row = captureInserted();
            assertEquals("1300000.00", plain(row.getFinalValue()));
            assertEquals("壹佰叁拾万元整", row.getFinalValueInWords());
            assertNull(row.getWeights(), "非加权档不该落权重");
        }

        @Test
        @DisplayName("WEIGHTED：1_200_000 × 0.6 + 1_400_000 × 0.4 = 1_280_000.00，权重带理由落库")
        void weightedSumAppliesTheSubmittedWeights() {
            stubDetermine(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("WEIGHTED", C1, C2);
            reqVO.setWeights(List.of(
                    weight(C1, "0.6", "本片区近半年成交活跃，可比案例充足"),
                    weight(C2, "0.4", "报酬率取自机构内部规定，假设偏保守")));

            service.determine(reqVO);

            QlzgCalcResultDO row = captureInserted();
            assertEquals("1280000.00", plain(row.getFinalValue()));
            assertNotNull(row.getWeights());
            // 🔴 值是 {weight, reason} 而不是裸数值：§11.4.3 的原话是「权重【及理由】」，
            //    一个只有数值的权重回答不了质询现场那句「凭什么它占 60%」
            Map<String, Object> one = asMap(row.getWeights().get(String.valueOf(C1)));
            assertEquals("0.6", plain(new BigDecimal(one.get("weight").toString())));
            assertEquals("本片区近半年成交活跃，可比案例充足", one.get("reason"));
        }

        @Test
        @DisplayName("RANGE：评估师给的值落在 [min, max] 内就照它落库，不由系统算")
        void rangeTakesTheSubmittedValueInsideTheBounds() {
            stubDetermine(calculation(C3, COST, "1000000.00"),
                    marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("RANGE", C3, C1);
            reqVO.setFinalValue(new BigDecimal("1150000.00"));

            service.determine(reqVO);

            assertEquals("1150000.00", plain(captureInserted().getFinalValue()));
        }

        @Test
        @DisplayName("PROFESSIONAL_JUDGMENT：取值【不】受 [min, max] 约束——它的语义就是不走算式")
        void professionalJudgmentIsNotBoundByTheRange() {
            stubDetermine(calculation(C3, COST, "1000000.00"),
                    marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("PROFESSIONAL_JUDGMENT", C3, C1);
            // 🔴 刻意取到区间外：这一档与 RANGE 的唯一实质差别就在这里。
            //    给它也加上区间校验的话，「两种方法差 40%、评估师判断都不采信、另给一个值」
            //    这个 §11.4.3 明写的场景就没有档可选了
            reqVO.setFinalValue(new BigDecimal("900000.00"));

            service.determine(reqVO);

            assertEquals("900000.00", plain(captureInserted().getFinalValue()));
        }

        @Test
        @DisplayName("🔴 前三档【忽略】提交上来的最终值，不报错也不用它")
        void computedTypesIgnoreTheSubmittedFinalValue() {
            stubDetermine(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("ARITHMETIC_MEAN", C1, C2);
            reqVO.setFinalValue(new BigDecimal("999.00"));

            service.determine(reqVO);

            // 🔴 忽略而不是报错：前端表单在五档之间切换时输入框残留值是常态
            //    （禁用不等于清空），为它报一次错会让「换个综合方式」这个动作莫名失败
            assertEquals("1300000.00", plain(captureInserted().getFinalValue()));
        }

        @Test
        @DisplayName("🔴 非加权档【忽略】提交上来的权重，且不落库")
        void nonWeightedTypesIgnoreTheSubmittedWeights() {
            stubDetermine(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("ARITHMETIC_MEAN", C1, C2);
            reqVO.setWeights(List.of(weight(C1, "0.9", "随手填的"), weight(C2, "0.1", "随手填的")));

            service.determine(reqVO);

            QlzgCalcResultDO row = captureInserted();
            assertEquals("1300000.00", plain(row.getFinalValue()), "等权平均不该被那份权重影响");
            // 🔴 不落库才是重点：存下来的话三年后翻档案的人会以为那份 9:1 生效了
            assertNull(row.getWeights());
        }
    }

    // ==================== ② 参与了什么（032–037）====================

    @Nested
    @DisplayName("参与清单：空、重复、越权、未成功、单一方法给了多次")
    class Participation {

        @Test
        @DisplayName("一条也没勾 → 032，且【一行都不写】")
        void rejectsAnEmptyParticipationList() {
            stubBasics();
            QlzgCalcResultDetermineReqVO reqVO = reqVO("ARITHMETIC_MEAN");

            assertRejected(() -> service.determine(reqVO), CALC_RESULT_CALCULATION_REQUIRED);
            verify(calcResultMapper, never()).insert(any(QlzgCalcResultDO.class));
        }

        @Test
        @DisplayName("同一条测算勾了两次 → 034，🔴 抛错而不是去重")
        void rejectsADuplicatedCalculation() {
            stubBasics();
            // 🔴 刻意【不】桩测算清单：去重判的是提交上来的 id 列表本身，在查库之前就做完了。
            //    桩了会被 STRICT_STUBS 判成多余，而那条「多余」正是本用例要钉的顺序 ——
            //    重复先于「不属于本标的」(033) 与「状态不是 SUCCESS」(035) 被拦下，
            //    所以即便那几行已经被删掉，重复提交也照样报错，不会退化成 033
            QlzgCalcResultDetermineReqVO reqVO = new QlzgCalcResultDetermineReqVO();
            reqVO.setSubjectId(SUBJECT_ID);
            reqVO.setCombineType("ARITHMETIC_MEAN");
            reqVO.setCalculationIds(List.of(C1, C1));
            reqVO.setDeterminationReason(REASON_OK);

            // 🔴 与案例终选那边「重复提交取后一条」不同：那里的重复不改变任何数值，
            //    这里的重复会让那一次测算在算术平均里占两份，最终值直接错
            assertRejected(() -> service.determine(reqVO), CALC_RESULT_CALCULATION_DUPLICATE, "2 次");
            verify(calcResultMapper, never()).insert(any(QlzgCalcResultDO.class));
        }

        @Test
        @DisplayName("勾了一条不属于本标的的测算 → 033，报的是「不属于」而不是「不存在」")
        void rejectsACalculationFromAnotherSubject() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));

            assertRejected(() -> service.determine(reqVO("SINGLE", 999999L)),
                    CALC_RESULT_CALCULATION_NOT_BELONG, "999999");
        }

        @Test
        @DisplayName("参与的测算状态是 STALE → 035，文案带上方法名与状态中文名")
        void rejectsANonSuccessfulCalculation() {
            stubBasics();
            stubCalculations(calculation(C1, MARKET_COMPARISON, "1200000.00",
                    QlzgCalculationStatusEnum.STALE.getStatus()));

            // 🔴 这一条最容易被当成多余：STALE 的行 result_value 还在（上一次算的），
            //    照单全收的话最终值用的是一个【输入已经变了】的数，而报告上看不出来
            assertRejected(() -> service.determine(reqVO("SINGLE", C1)),
                    CALC_RESULT_CALCULATION_NOT_SUCCESS, "输入已变化，待重算");
        }

        @Test
        @DisplayName("FAILED 的测算同样不能参与 → 035")
        void rejectsAFailedCalculation() {
            stubBasics();
            // FAILED 的行 result_value 是 NULL（那一列可空）
            stubCalculations(calculation(C1, MARKET_COMPARISON, null,
                    QlzgCalculationStatusEnum.FAILED.getStatus()));

            assertRejected(() -> service.determine(reqVO("SINGLE", C1)),
                    CALC_RESULT_CALCULATION_NOT_SUCCESS, "失败");
        }

        @Test
        @DisplayName("综合方式是「单一方法」却给了两条 → 037")
        void rejectsSingleWithMoreThanOneCalculation() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            assertRejected(() -> service.determine(reqVO("SINGLE", C1, C2)),
                    CALC_RESULT_SINGLE_NEEDS_ONE, "市场比较法、收益法");
        }

        @Test
        @DisplayName("综合方式码不认识 → 036")
        void rejectsAnUnknownCombineType() {
            stubBasics();

            assertRejected(() -> service.determine(reqVO("AVERAGE", C1)),
                    CALC_RESULT_COMBINE_TYPE_INVALID, "AVERAGE");
        }
    }

    // ==================== ③ 权重（038–042）====================

    @Nested
    @DisplayName("权重：必填、逐项覆盖、必须为正、之和正好是 1")
    class Weights {

        private QlzgCalcResultDetermineReqVO weighted(List<QlzgCalcResultDetermineReqVO.WeightItem> items) {
            QlzgCalcResultDetermineReqVO reqVO = reqVO("WEIGHTED", C1, C2);
            reqVO.setWeights(items);
            return reqVO;
        }

        @Test
        @DisplayName("WEIGHTED 一项权重也没给 → 038，🔴 平台不给推荐权重")
        void rejectsWeightedWithoutAnyWeight() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            assertRejected(() -> service.determine(weighted(null)), CALC_RESULT_WEIGHTS_REQUIRED);
            assertRejected(() -> service.determine(weighted(List.of())), CALC_RESULT_WEIGHTS_REQUIRED);
        }

        @Test
        @DisplayName("某一项没写理由 → 040，文案点出是哪一条测算")
        void rejectsAWeightWithoutAReason() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "0.6", "  "), weight(C2, "0.4", "报酬率偏保守")))),
                    CALC_RESULT_WEIGHT_REASON_REQUIRED, String.valueOf(C1));
        }

        @Test
        @DisplayName("权重为 0 或负 → 041：不想让它参与就从清单里去掉它")
        void rejectsANonPositiveWeight() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "0", "不用它"), weight(C2, "1", "全采信")))),
                    CALC_RESULT_WEIGHT_NOT_POSITIVE, "0");
            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "-0.5", "扣减"), weight(C2, "1.5", "补上")))),
                    CALC_RESULT_WEIGHT_NOT_POSITIVE, "-0.5");
        }

        @Test
        @DisplayName("🔴 权重之和是 0.9 → 042：判的是【正好等于 1】，不是容差")
        void rejectsAWeightSumThatIsNotExactlyOne() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            // 🔴 放松成 abs(sum-1)<eps 的话 0.9 也能过，而最终值会悄悄少 10% ——
            //    少 10% 的报告与正确的报告在界面上长得一模一样
            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "0.6", "成交活跃"), weight(C2, "0.3", "报酬率偏保守")))),
                    CALC_RESULT_WEIGHT_SUM_INVALID, "0.9");
        }

        @Test
        @DisplayName("三分之一凑成 0.3334/0.3333/0.3333 → 通过，这个「凑」的动作本身要留痕")
        void acceptsThreeWeightsThatSumToOneByRounding() {
            stubDetermine(calculation(C1, MARKET_COMPARISON, "1200000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"),
                    calculation(C3, COST, "1000000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("WEIGHTED", C1, C2, C3);
            reqVO.setWeights(List.of(
                    weight(C1, "0.3334", "比较法在本片区最可靠"),
                    weight(C2, "0.3333", "收益法假设偏保守"),
                    weight(C3, "0.3333", "成本法缺重置单价依据")));

            service.determine(reqVO);

            // 1200000×0.3334 + 1400000×0.3333 + 1000000×0.3333 = 400080 + 466620 + 333300
            assertEquals("1200000.00", plain(captureInserted().getFinalValue()));
        }

        @Test
        @DisplayName("少一条 / 多一条 / 同一条给两次 → 039，三个方向的差都写进同一句文案")
        void rejectsAWeightListThatDoesNotMatchTheParticipants() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            // 少一条：C2 参与了但没有权重
            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "1", "只采信比较法")))),
                    CALC_RESULT_WEIGHTS_MISMATCH, "没有权重");
            // 多一条：C3 没参与却给了权重。
            // 🔴 三项各 0.5、之和是 1.5，所以这一条同时踩中 039 与 042 ——
            //    它钉的正是【结构先于数值】那个顺序：先报 042 的话，
            //    评估师会把每一项除以 1.5 让和变成 1，得到一份「和对了、覆盖面仍然错」的权重，
            //    第二次提交才看到 039，而第一次的修改是白做的
            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "0.5", "成交活跃"), weight(C2, "0.5", "报酬率"),
                            weight(C3, "0.5", "多出来的")))),
                    CALC_RESULT_WEIGHTS_MISMATCH, "没有参与的测算给了权重");
        }

        @Test
        @DisplayName("🔴 同一条测算给了两次权重 → 039，Set 差集查不出来这一种")
        void rejectsTheSameCalculationWeightedTwice() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            // 两项各 0.5、之和正好是 1，所以求和那道关过得去；
            // 而 C1 在加权和里会占两份、C2 一份都没有 —— 只有「重复计数」这一路能查出来
            assertRejected(() -> service.determine(weighted(List.of(
                            weight(C1, "0.5", "成交活跃"), weight(C1, "0.5", "又给了一次")))),
                    CALC_RESULT_WEIGHTS_MISMATCH, "给了 2 次");
        }
    }

    // ==================== ④ 最终值（043、044、048）====================

    @Nested
    @DisplayName("最终评估值：必填、区间档不越界、不超中文大写的上限")
    class FinalValue {

        @Test
        @DisplayName("RANGE / PROFESSIONAL_JUDGMENT 没给值 → 043")
        void rejectsAMissingFinalValue() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            // 🔴 五档都要求非空：final_value 为 NULL 的话 final_value_in_words 也是 NULL，
            //    而 R07（大小写金额一致，BLOCK）读的就是后者 —— 恒命中，报告永远定不了稿
            assertRejected(() -> service.determine(reqVO("RANGE", C1, C2)),
                    CALC_RESULT_FINAL_VALUE_REQUIRED, "区间");
            assertRejected(() -> service.determine(reqVO("PROFESSIONAL_JUDGMENT", C1, C2)),
                    CALC_RESULT_FINAL_VALUE_REQUIRED, "专业判断");
        }

        @Test
        @DisplayName("RANGE 取值越出 [min, max] → 044，文案给出那三个数")
        void rejectsARangeValueOutsideTheBounds() {
            stubBasics();
            stubCalculations(calculation(C3, COST, "1000000.00"),
                    marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO below = reqVO("RANGE", C3, C1);
            below.setFinalValue(new BigDecimal("999999.99"));
            QlzgCalcResultDetermineReqVO above = reqVO("RANGE", C3, C1);
            above.setFinalValue(new BigDecimal("1200000.01"));

            assertRejected(() -> service.determine(below),
                    CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE, "999999.99");
            assertRejected(() -> service.determine(above),
                    CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE, "1200000.01");
        }

        @Test
        @DisplayName("RANGE 取值正好是 min 或 max → 通过（闭区间）")
        void acceptsARangeValueExactlyOnABound() {
            stubDetermine(calculation(C3, COST, "1000000.00"),
                    marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO onLower = reqVO("RANGE", C3, C1);
            onLower.setFinalValue(new BigDecimal("1000000.00"));

            service.determine(onLower);

            assertEquals("1000000.00", plain(captureInserted().getFinalValue()));
        }

        @Test
        @DisplayName("🔴 最终值 ≥ 10^16 元 → 048，而不是让 QlzgMoneyWords 抛 IllegalArgumentException")
        void rejectsAValueAboveTheMoneyWordsCeiling() {
            stubBasics();
            stubCalculations(calculation(C2, INCOME_APPROACH, "1400000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("PROFESSIONAL_JUDGMENT", C2);
            reqVO.setFinalValue(new BigDecimal("10000000000000000.00"));

            // 🔴 拦在交给 QlzgMoneyWords 之前：那边抛的 IllegalArgumentException
            //    没有 qlzg 错误码，前端只能显示「系统异常」，
            //    而真实原因八成是「把万元当成元填进来了」
            assertRejected(() -> service.determine(reqVO), CALC_RESULT_FINAL_VALUE_TOO_LARGE,
                    "10000000000000000");
        }

        @Test
        @DisplayName("上限以下一分钱 → 通过，且大写金额写得出来")
        void acceptsAValueJustBelowTheCeiling() {
            stubDetermine(calculation(C2, INCOME_APPROACH, "1400000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("PROFESSIONAL_JUDGMENT", C2);
            reqVO.setFinalValue(new BigDecimal("9999999999999999.99"));

            service.determine(reqVO);

            QlzgCalcResultDO row = captureInserted();
            assertEquals("9999999999999999.99", plain(row.getFinalValue()));
            assertNotNull(row.getFinalValueInWords());
            assertTrue(row.getFinalValueInWords().endsWith("玖角玖分"),
                    "实际是：" + row.getFinalValueInWords());
        }
    }

    // ==================== ⑤ 取舍理由：R08 的写时前置（045–047）====================

    @Nested
    @DisplayName("取舍理由：非空 → ≥ 50 字 → 剔掉禁语之后还剩东西")
    class DeterminationReason {

        @Test
        @DisplayName("空 / 全空白 → 045")
        void rejectsABlankReason() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            reqVO.setDeterminationReason("   ");

            assertRejected(() -> service.determine(reqVO),
                    CALC_RESULT_DETERMINATION_REASON_REQUIRED);
        }

        @Test
        @DisplayName("49 字 → 046，50 字 → 通过（边界钉在种子的 minLen 上）")
        void rejectsAReasonShorterThanTheSeedThreshold() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));
            stubInsert();
            int minLen = QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_MIN_LEN;

            QlzgCalcResultDetermineReqVO tooShort = reqVO("SINGLE", C1);
            tooShort.setDeterminationReason("本".repeat(minLen - 1));
            assertRejected(() -> service.determine(tooShort),
                    CALC_RESULT_DETERMINATION_REASON_TOO_SHORT, String.valueOf(minLen - 1));

            // 🔴 同一组桩跑第二次：被拒的那一次没写库，所以 insert 的桩还在、不必重桩。
            //    单价的桩也不用加 —— SINGLE 档用的是那次测算自己算出来的 unit_price，
            //    压根不调比率计算器（这件事本身由 ① 的「引擎给过的单价原样透传」钉住）
            QlzgCalcResultDetermineReqVO justEnough = reqVO("SINGLE", C1);
            justEnough.setDeterminationReason("本".repeat(minLen));
            service.determine(justEnough);
            assertEquals(minLen, captureInserted().getDeterminationReason().length());
        }

        @Test
        @DisplayName("🔴 「经综合分析，综合确定。」重复到 55 字 → 047：字数够、内容空")
        void rejectsAReasonMadeOnlyOfBanPhrases() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            reqVO.setDeterminationReason(REASON_BAN_ONLY);

            // 🔴 这一条是 R08 存在的理由：一句「经综合分析，综合确定」有 50+ 个字，
            //    只查字数的话它过得去，而它什么也没说
            assertRejected(() -> service.determine(reqVO),
                    CALC_RESULT_DETERMINATION_REASON_BAN_ONLY, "经综合分析、综合确定");
        }

        @Test
        @DisplayName("禁语之后只有一个句号 → 仍然 047（剔标点那一步不能省）")
        void rejectsBanPhrasesFollowedByOnlyPunctuation() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            // 50 字的禁语 + 一个句号：剔掉禁语之后剩「。」，而一个句号不是内容。
            // 🔴 不剔标点的话这道检查恒不命中，而恒不命中的检查看起来与「没有禁语」一模一样
            reqVO.setDeterminationReason("经综合分析，综合确定。".repeat(5) + "。");

            assertRejected(() -> service.determine(reqVO),
                    CALC_RESULT_DETERMINATION_REASON_BAN_ONLY);
        }

        @Test
        @DisplayName("含禁语但另有实质内容 → 通过（R08 判的是「剔完还剩多少」）")
        void acceptsAReasonThatContainsABanPhraseButSaysSomething() {
            stubDetermine(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            reqVO.setDeterminationReason(REASON_WITH_BAN_PHRASE);

            service.determine(reqVO);

            assertEquals(REASON_WITH_BAN_PHRASE, captureInserted().getDeterminationReason());
        }

        @Test
        @DisplayName("🔴 落库的是 trim 之后的那一份，前后空白不进档案")
        void trimsTheReasonBeforeStoringIt() {
            stubDetermine(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            reqVO.setDeterminationReason("  " + REASON_OK + "  ");

            service.determine(reqVO);

            assertEquals(REASON_OK, captureInserted().getDeterminationReason());
        }
    }

    // ==================== ⑥ 离散度与 R09 预选警示 ====================

    @Nested
    @DisplayName("离散度：公式、封顶、R09 预选警示")
    class Deviation {

        @Test
        @DisplayName("100 万与 140 万 → 0.4000，🔴 分母是较小值不是平均值（§11.4.3 那句「差 40%」）")
        void usesTheSmallerValueAsTheDenominator() {
            stubDetermine(calculation(C3, COST, "1000000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            service.determine(reqVO("ARITHMETIC_MEAN", C3, C2));

            // 取平均值算出来是 400000/1200000 = 0.3333，与规范原文「两种方法差 40%」对不上
            assertEquals("0.4000", plain(captureInserted().getDeviationRate()));
        }

        @Test
        @DisplayName("🔴 离散度正好等于阈值 0.20 → 不给警示（R09 的判据是 <= threshold）")
        void doesNotWarnAtExactlyTheThreshold() {
            stubPreview(calculation(C3, COST, "1000000.00"),
                    marketComparison("1200000.00", "10000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C3, C1));

            assertEquals("0.2000", plain(vo.getDeviationRate()));
            assertNull(vo.getDeviationWarning(),
                    "R09 的 expr 是 calc.deviationRate <= p.threshold，等于阈值时它是通过的");
        }

        @Test
        @DisplayName("离散度刚过阈值 → 给警示，且文案里的两个数都是从常量与实算值拼的")
        void warnsJustAboveTheThreshold() {
            stubPreview(calculation(C3, COST, "1000000.00"),
                    calculation(C2, INCOME_APPROACH, "1200100.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C3, C2));

            // 🔴 1200100/1000000 = 0.2001，按 RATE_SCALE 4 位 HALF_UP 之后仍是 0.2001 > 0.20。
            //    刻意不用 1200001.00（0.200001 → 舍入成 0.2000 → 不警示）：
            //    警示与库里存的是【同一个】舍入后的数，所以页面说「不会警示」而复核也真的不警示，
            //    两边永远不会打架。这一条钉的是「舍入之后仍然超阈值」那一侧的边界，
            //    0.2000 那一侧由上面那条「恰好等于阈值不警示」钉住
            assertEquals("0.2001", plain(vo.getDeviationRate()),
                    "1200100/1000000 按 4 位舍入应是 0.2001，实际是：" + plain(vo.getDeviationRate()));
            assertNotNull(vo.getDeviationWarning(),
                    "舍入之后仍 > 阈值就该有警示，否则评估师在页面上看不到复核会打 WARN");
        }

        @Test
        @DisplayName("0.4000 → 警示文案点出「WARN（不拦定稿）」与阈值本身")
        void warningTextNamesTheSeverityAndTheThreshold() {
            stubPreview(calculation(C3, COST, "1000000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C3, C2));

            String warning = vo.getDeviationWarning();
            assertNotNull(warning);
            assertTrue(warning.contains("40"), "文案里应有百分数，实际是：" + warning);
            assertTrue(warning.contains("R09"), "文案里应点出规则码，实际是：" + warning);
            // 🔴 R09 是 WARN：说成 BLOCK 的话评估师会以为不定稿就出不去，
            //    而闸 C 只拦 BLOCK（这一条由 QlzgSeedRulePinTest 钉在种子上）
            assertTrue(warning.contains("WARN"), "文案里应写清严重级，实际是：" + warning);
            assertTrue(warning.contains("0.20"),
                    "文案里的阈值应取自常量而不是写死，实际是：" + warning);
        }

        @Test
        @DisplayName("🔴 假设开发法给出负数 → 离散度照算，不返回 null")
        void computesTheDeviationWhenTheMinimumIsNegative() {
            stubPreview(calculation(C1, HYPOTHETICAL_DEVELOPMENT, "-500000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C1, C2));

            // (1400000 − (−500000)) / |−500000| = 3.8000
            assertEquals("3.8000", plain(vo.getDeviationRate()));
            assertNotNull(vo.getDeviationWarning(),
                    "🔴 [−50万, +140万] 是所有情形里离散度最大的一种，"
                            + "而返回 null 会让 R09 恰好在最该响的时候沉默 —— "
                            + "一条在最该响的时候沉默的 WARN 比没有这条 WARN 更坏");
        }

        @Test
        @DisplayName("🔴 较小值是 0 → 分母换用较大值，不除零也不返回 null")
        void fallsBackToTheMaximumWhenTheMinimumIsZero() {
            stubPreview(calculation(C3, COST, "0.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C3, C2));

            assertEquals("1.0000", plain(vo.getDeviationRate()));
            assertNotNull(vo.getDeviationWarning());
        }

        @Test
        @DisplayName("各方法结果相同 → 0.0000，不给警示")
        void reportsZeroDeviationWhenAllResultsAgree() {
            stubPreview(calculation(C1, MARKET_COMPARISON, "1200000.00"),
                    calculation(C2, INCOME_APPROACH, "1200000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C1, C2));

            assertEquals("0.0000", plain(vo.getDeviationRate()));
            assertNull(vo.getDeviationWarning());
        }

        @Test
        @DisplayName("🔴 离散度大到溢出 decimal(8,4) → 封顶在 9999.9999，而不是让 MySQL 抛 SQLException")
        void capsTheDeviationRateAtTheColumnCeiling() {
            stubPreview(calculation(C3, COST, "1.00"),
                    calculation(C1, MARKET_COMPARISON, "100000000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C3, C1));

            // 不封顶的话写库那一刻 MySQL 抛 Out of range value for column 'deviation_rate'，
            // 那是个【没有 qlzg 错误码】的异常，前端只能显示「系统异常」
            assertEquals("9999.9999", plain(vo.getDeviationRate()));
            // 🔴 封顶之后 R09 照样触发，而「到底差多少」在两个原值里完整保留着
            assertNotNull(vo.getDeviationWarning());
            assertEquals("1.00", plain(vo.getRangeLower()));
            assertEquals("100000000.00", plain(vo.getRangeUpper()));
        }
    }

    // ==================== ⑦ 单价 ====================

    @Nested
    @DisplayName("单价：算得出来给数与口径，算不出来给一句原因")
    class UnitPrice {

        @Test
        @DisplayName("🔴 建筑面积缺失 → 单价为 null + 一句原因，不是一个空白格")
        void givesAReasonInsteadOfABlankCellWhenTheAreaIsMissing() {
            stubBasics(null);
            stubCalculations(calculation(C2, INCOME_APPROACH, "1400000.00"));
            stubRatioNotApplicable("标的没有填建筑面积，单价算不出来");
            stubInsert();

            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C2);
            service.determine(reqVO);
            QlzgCalcResultDO row = captureInserted();
            assertNull(row.getFinalUnitPrice());

            // 原因这句话只在【读】的时候给，所以再走一次读侧看响应形状。
            // 🔴 selectById 必须单独桩：insert 只回填了 id，读侧是从 Mapper 重新取那一行的，
            //    不桩的话它返回 null，于是抛的是 031「结果确定不存在」——
            //    而本用例要看的是单价那一格，报出来的错会把人引到「id 没回填」上去
            when(calcResultMapper.selectById(RESULT_ID)).thenReturn(row);
            when(subjectService.getSubject(SUBJECT_ID)).thenReturn(subject(null));
            QlzgCalcResultRespVO vo = service.getCalcResultRespVO(RESULT_ID);
            assertNull(vo.getFinalUnitPrice());
            assertEquals("标的没有填建筑面积，单价算不出来", vo.getUnitPriceReason(),
                    "🔴 留一个空白格的话读的人会以为单价是 0，"
                            + "而 0 元/㎡ 与「算不出来」是两件完全不同的事");
        }

        @Test
        @DisplayName("🔴 读一条已存的行时，单价【数值】取库里那一份，重算的只用来补口径与原因")
        void keepsTheStoredUnitPriceWhenReadingAnExistingRow() {
            // 库里存的是 10000.00，而按当前建筑面积重算会得到 10833.33 ——
            // 两者不等正是本用例要钉的：改一次标的的建筑面积，
            // 不该让一份【已出报告】的单价悄悄变，而 final_value 不动
            QlzgCalcResultDO row = storedRow(RESULT_ID, "ARITHMETIC_MEAN", "1300000.00",
                    List.of(C1, C2));
            stubRead(row, marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            QlzgCalcResultRespVO vo = service.getCalcResultRespVO(RESULT_ID);

            assertEquals("10000.00", plain(vo.getFinalUnitPrice()));
            assertNull(vo.getUnitPriceReason(), "单价有值时不该再挂一句「算不出来」");
        }
    }

    // ==================== ⑧ preview 不写库 ====================

    @Nested
    @DisplayName("preview：与 determine 同一段装配，只差最后一步插不插库")
    class Preview {

        @Test
        @DisplayName("🔴 一行都不写，且返回体里 id 与 createTime 都是 null（那就是「这是预览」的判据）")
        void previewWritesNothing() {
            stubPreview(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            QlzgCalcResultRespVO vo = service.preview(reqVO("ARITHMETIC_MEAN", C1, C2));

            verify(calcResultMapper, never()).insert(any(QlzgCalcResultDO.class));
            assertNull(vo.getId());
            assertNull(vo.getCreateTime());
            // 🔴 但计算结果与 determine 一字不差：预览看到的数与存下来的数漂开的话，
            //    表现是「我明明看着是 130 万，存下来变成别的」，两边都返回 200
            assertEquals("1300000.00", plain(vo.getFinalValue()));
            assertEquals("壹佰叁拾万元整", vo.getFinalValueInWords());
            assertEquals("0.1667", plain(vo.getDeviationRate()));
        }

        @Test
        @DisplayName("🔴 预览同样跑【全部】校验——它不是「只算不查」")
        void previewRunsTheSameValidation() {
            stubBasics();
            stubCalculations(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            reqVO.setDeterminationReason(REASON_BAN_ONLY);

            // 权限点是 query 而不是 create，但它拦的东西与 determine 一样多：
            // 一个只能存不能试的界面，评估师第一次看到「只有套话」这句话的时机
            // 是他已经点过存之后
            assertRejected(() -> service.preview(reqVO), CALC_RESULT_DETERMINATION_REASON_BAN_ONLY);
            verify(calcResultMapper, never()).insert(any(QlzgCalcResultDO.class));
        }
    }

    // ==================== ⑨ 综合算式文本 ====================

    @Nested
    @DisplayName("combineFormulaText：五档各说各的话，其中两档要说清「没有算式」")
    class FormulaText {

        @Test
        @DisplayName("SINGLE 与 ARITHMETIC_MEAN 的算式文本")
        void rendersTheComputedTypes() {
            stubPreview(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            String single = service.preview(reqVO("SINGLE", C1)).getCombineFormulaText();
            assertTrue(single.contains("市场比较法"), "实际是：" + single);
            assertTrue(single.contains(C1.toString()), "应点出是哪一次测算，实际是：" + single);

            String mean = service.preview(reqVO("ARITHMETIC_MEAN", C1, C2)).getCombineFormulaText();
            assertTrue(mean.contains("1200000.00 + 1400000.00"), "实际是：" + mean);
            assertTrue(mean.contains("/ 2"), "实际是：" + mean);
        }

        @Test
        @DisplayName("WEIGHTED 的算式文本带上每一项的权重")
        void rendersTheWeightedFormula() {
            stubPreview(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("WEIGHTED", C1, C2);
            reqVO.setWeights(List.of(weight(C1, "0.6", "成交活跃"), weight(C2, "0.4", "报酬率")));

            String text = service.preview(reqVO).getCombineFormulaText();

            assertTrue(text.contains("1200000.00 × 0.6"), "实际是：" + text);
            assertTrue(text.contains("1400000.00 × 0.4"), "实际是：" + text);
        }

        @Test
        @DisplayName("🔴 RANGE 与 PROFESSIONAL_JUDGMENT 必须【说出】自己没有算式")
        void saysSoWhenThereIsNoFormula() {
            stubPreview(calculation(C3, COST, "1000000.00"),
                    marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO range = reqVO("RANGE", C3, C1);
            range.setFinalValue(new BigDecimal("1150000.00"));
            QlzgCalcResultDetermineReqVO judgment = reqVO("PROFESSIONAL_JUDGMENT", C3, C1);
            judgment.setFinalValue(new BigDecimal("900000.00"));

            String rangeText = service.preview(range).getCombineFormulaText();
            String judgmentText = service.preview(judgment).getCombineFormulaText();

            // 🔴 留一个空白会让读的人以为是【系统算不出来】，而实际是评估师定的。
            //    这两句话在报告上是评估师的专业判断，不能被渲染成一个 bug
            assertTrue(rangeText.contains("无算式"), "实际是：" + rangeText);
            assertTrue(rangeText.contains("1000000.00"), "应给出区间下界，实际是：" + rangeText);
            assertTrue(rangeText.contains("1200000.00"), "应给出区间上界，实际是：" + rangeText);
            assertTrue(judgmentText.contains("无算式"), "实际是：" + judgmentText);
            assertTrue(judgmentText.contains("成本法"), "应列出参与了哪些方法，实际是：" + judgmentText);
        }
    }

    // ==================== ⑩ 读侧 ====================

    @Nested
    @DisplayName("读侧：当前结论、改判历史、依据行被删掉之后仍能打开")
    class Reading {

        @Test
        @DisplayName("不存在 → 031")
        void rejectsAnUnknownId() {
            when(calcResultMapper.selectById(999999L)).thenReturn(null);

            assertRejected(() -> service.getCalcResultRespVO(999999L), CALC_RESULT_NOT_EXISTS);
        }

        @Test
        @DisplayName("🔴 参与者带着【当前】状态：一行存下来之后那次测算可能被标 STALE")
        void participantsCarryTheirCurrentStatus() {
            QlzgCalcResultDO row = storedRow(RESULT_ID, "ARITHMETIC_MEAN", "1300000.00",
                    List.of(C1, C2));
            // C1 在本行写下来之后被标了 STALE（输入变了）—— R11 要能看见这件事
            stubRead(row, calculation(C1, MARKET_COMPARISON, "1200000.00",
                            QlzgCalculationStatusEnum.STALE.getStatus()),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));

            QlzgCalcResultRespVO vo = service.getCalcResultRespVO(RESULT_ID);

            assertEquals(2, vo.getParticipants().size());
            assertEquals(QlzgCalculationStatusEnum.STALE.getStatus(),
                    vo.getParticipants().get(0).getStatus(),
                    "🔴 参与清单只显示成功的话，R11 判的 calc.staleCount == 0 就恒为空真");
            assertEquals("市场比较法", vo.getParticipants().get(0).getMethodName());
        }

        @Test
        @DisplayName("🔴 依据行被逻辑删除之后仍能打开：跳过而不是抛")
        void skipsCalculationsThatNoLongerExist() {
            QlzgCalcResultDO row = storedRow(RESULT_ID, "ARITHMETIC_MEAN", "1300000.00",
                    List.of(C1, 999999L));
            stubRead(row, marketComparison("1200000.00", "10000.00"));

            QlzgCalcResultRespVO vo = service.getCalcResultRespVO(RESULT_ID);

            // 一份三年前的档案不该因为依据行被清理就打不开 ——
            // 而 final_value 与 determination_reason 这两样【结论】都在本行上
            assertEquals(1, vo.getParticipants().size());
            assertEquals(C1, vo.getParticipants().get(0).getCalculationId());
            assertEquals("1300000.00", plain(vo.getFinalValue()));
            assertEquals("壹佰贰拾万元整", vo.getFinalValueInWords());
        }

        @Test
        @DisplayName("清单按标的查，标的与测算各查一次而不是逐行查")
        void listBySubjectQueriesTheSubjectAndCalculationsOnce() {
            QlzgCalcResultDO first = storedRow(RESULT_ID, "SINGLE", "1200000.00", List.of(C1));
            QlzgCalcResultDO second = storedRow(RESULT_ID + 1, "ARITHMETIC_MEAN", "1300000.00",
                    List.of(C1, C2));
            when(calcResultMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(List.of(second, first));
            when(subjectService.getSubject(SUBJECT_ID)).thenReturn(subject());
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));
            stubRatioApplicable("10833.3333");

            List<QlzgCalcResultRespVO> list = service.getCalcResultRespListBySubjectId(SUBJECT_ID);

            assertEquals(2, list.size());
            assertEquals(RESULT_ID + 1, list.get(0).getId(), "最新的在前");
            assertEquals("某住宅一套", list.get(0).getSubjectName());
            verify(subjectService).getSubject(SUBJECT_ID);
            verify(calculationService).getCalculationListBySubjectId(SUBJECT_ID);
        }

        @Test
        @DisplayName("没有一行时返回空列表而不是 null")
        void returnsAnEmptyListWhenThereIsNone() {
            when(calcResultMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(List.of());

            assertTrue(service.getCalcResultRespListBySubjectId(SUBJECT_ID).isEmpty());
            verify(subjectService, never()).getSubject(anyLong());
        }

        @Test
        @DisplayName("当前结论取 id 最大那一行；一行也没有时返回 null 而不是抛")
        void latestIsTheRowWithTheGreatestId() {
            QlzgCalcResultDO latest = storedRow(RESULT_ID + 1, "ARITHMETIC_MEAN", "1300000.00",
                    List.of(C1, C2));
            when(calcResultMapper.selectLatestBySubjectId(SUBJECT_ID)).thenReturn(latest);
            when(subjectService.getSubject(SUBJECT_ID)).thenReturn(subject());
            stubCalculations(marketComparison("1200000.00", "10000.00"),
                    calculation(C2, INCOME_APPROACH, "1400000.00"));
            stubRatioApplicable("10833.3333");

            assertEquals(RESULT_ID + 1,
                    service.getLatestCalcResultRespVOBySubjectId(SUBJECT_ID).getId());

            when(calcResultMapper.selectLatestBySubjectId(SUBJECT_ID)).thenReturn(null);
            assertNull(service.getLatestCalcResultRespVOBySubjectId(SUBJECT_ID));
        }

        @Test
        @DisplayName("subjectId 为 null 时读侧一律给空，不发 SQL")
        void readMethodsTolerateANullSubjectId() {
            assertNull(service.getLatestBySubjectId(null));
            assertTrue(service.getCalcResultListBySubjectId(null).isEmpty());
            assertNull(service.getLatestCalcResultRespVOBySubjectId(null));
            assertNull(service.getCalcResult(null));
            verify(calcResultMapper, never()).selectLatestBySubjectId(anyLong());
        }
    }

    // ==================== ⑪ 写库形状与 bindReport ====================

    @Nested
    @DisplayName("落库形状：report_id 留空由 bindReport 回填，provenance_ids 只放综合那一行")
    class PersistedShape {

        @Test
        @DisplayName("🔴 report_id 留空（I4 的义务），provenance_ids 只有综合那一行、绝不并入各次测算的")
        void leavesReportIdNullAndKeepsOnlyTheCombineProvenance() {
            QlzgCalculationDO first = marketComparison("1200000.00", "10000.00");
            QlzgCalculationDO second = calculation(C2, INCOME_APPROACH, "1400000.00");
            // 🔴 两条参与测算各自【已经有】溯源（参数快照的 PARAM 行、逐步的 CALC 行）。
            //    给了值才验得到下面那句「不并入」—— 留空的话「没并入」与「本来就没有」
            //    在断言上长得一模一样，那是一条恒真的用例
            first.setProvenanceIds(List.of(31001L, 31002L));
            second.setProvenanceIds(List.of(32001L));
            stubDetermine(first, second);

            service.determine(reqVO("ARITHMETIC_MEAN", C1, C2));

            QlzgCalcResultDO row = captureInserted();
            assertNull(row.getReportId(),
                    "脚本 15 把 report_id 放开为可空，对价就是 I4 成文时调 bindReport 回填");
            // 🔴 绝不把各次测算的 provenance_ids 合并进来：合并之后
            //    「这个数字的依据」与「这个权重的依据」在报告上会渲染成同一段，
            //    而质询问的是前者。
            //    ⚠️ I6-a 之前这里断言的是 assertNull —— 那时综合环节压根不写溯源。
            //    现在它写【自己的一行】（CALC 类，locator 是「结果确定：{档位}」，
            //    formula_text 是综合算式），所以判据从「一个都没有」变成
            //    「恰好一个，且不是那三条」：这一行答的是「凭什么取这个综合值」，
            //    与逐步那几行答的「这个数怎么算出来的」是两件事，
            //    两个粒度并存（见 QlzgCalculationServiceImpl#writeCalcStepProvenance 的注释）
            assertEquals(List.of(PROVENANCE_ID), row.getProvenanceIds(),
                    "综合那一行自己的溯源编号，且不并入参与测算的 31001/31002/32001");
            assertEquals(SUBJECT_ID, row.getSubjectId());
            assertEquals(List.of(C1, C2), row.getCalculationIds(),
                    "🔴 顺序照提交的原样存：MySQL 的 json 列会重排【对象】的键但不重排【数组】，"
                            + "所以要按参与顺序渲染只能读这一列");
            assertEquals(QlzgCombineTypeEnum.ARITHMETIC_MEAN.getType(), row.getCombineType());
        }

        @Test
        @DisplayName("valueType 前后空白被 trim 掉，全空白落成 null")
        void trimsTheValueType() {
            stubDetermine(marketComparison("1200000.00", "10000.00"));
            QlzgCalcResultDetermineReqVO reqVO = reqVO("SINGLE", C1);
            reqVO.setValueType("  市场价值  ");

            QlzgCalcResultDetermineReqVO blank = reqVO("SINGLE", C1);
            blank.setValueType("   ");

            // 🔴 两次 determine 都跑完再取：verify 是【调用那一刻】清点次数的，
            //    在第一次之后就断言 times(2) 会得到 TooFewActualInvocations，
            //    而那条报错读起来像「第二次没写库」，指向完全错误的方向
            service.determine(reqVO);
            service.determine(blank);
            assertEquals("市场价值", captureInserted(2, 1).getValueType());
            assertNull(captureInserted(2, 2).getValueType());
        }

        @Test
        @DisplayName("🔴 bindReport 原样返回实际改动行数，少挂了不抛但要响")
        void bindReportReturnsTheActualRowCount() {
            when(calcResultMapper.bindReport(eq(REPORT_ID), anyCollection())).thenReturn(1);

            // 请求挂两行、实际只挂上一行 = 另一行已经有报告了。
            // 🔴 不抛：抛的话「重新出稿」这个动作会整个失败，
            //    而那恰好是复核打回来之后要做的事
            assertEquals(1, service.bindReport(REPORT_ID, List.of(RESULT_ID, RESULT_ID + 1)));
        }

        @Test
        @DisplayName("bindReport 传空集合时不发 SQL")
        void bindReportSkipsTheQueryForAnEmptyCollection() {
            when(calcResultMapper.bindReport(eq(REPORT_ID), anyCollection())).thenReturn(0);

            assertEquals(0, service.bindReport(REPORT_ID, List.of()));
        }
    }

    // ==================== 工具 ====================

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object raw) {
        return raw instanceof Map ? (Map<String, Object>) raw : new LinkedHashMap<>();
    }

    /**
     * 🔴 非空转自检：本类的桩漏斗一旦被改坏（例如 {@code stubCalculations} 不再被调用），
     * 大部分用例会以 {@code UnnecessaryStubbingException} 红掉，
     * 而少数几条会<b>悄悄地</b>变成「查一个空清单」—— 那种红看不出原因。
     * 这一条把「夹具真的搭起来了」单独钉住。
     */
    @Test
    @DisplayName("自检：夹具与桩漏斗不是空转——一次成功的 determine 真的写了一行")
    void theFixtureActuallyDrivesTheService() {
        stubDetermine(marketComparison("1200000.00", "10000.00"));

        Long id = service.determine(reqVO("SINGLE", C1));

        assertEquals(RESULT_ID, id, "insert 的桩没有回填自增 id，说明漏斗断了");
        List<QlzgCalcResultDO> inserted = new ArrayList<>();
        ArgumentCaptor<QlzgCalcResultDO> captor = ArgumentCaptor.forClass(QlzgCalcResultDO.class);
        verify(calcResultMapper).insert(captor.capture());
        inserted.add(captor.getValue());
        assertEquals(1, inserted.size());
        assertEquals("1200000.00", plain(inserted.get(0).getFinalValue()));
    }

}
