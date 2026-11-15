package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseAdjustmentSaveBatchReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseAdjustmentDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_FACTOR_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_FROZEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_GRID_FROZEN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCaseAdjustmentServiceImpl} 的单测 —— 因素网格的读与整批写
 *
 * <h3>🔴 本类钉的是<b>五条「界面看着对、库里已经错了」</b>的纪律</h3>
 * <ol>
 *   <li><b>未变的格子不算一次变更</b>（{@link Unchanged}）：接口是整网格提交的（212 格），
 *       若「提交了就算改了」，标的一旦有成文报告，<b>任何</b>一次保存都会撞上冻结闸 ——
 *       包括评估师只填了新增案例那 53 格、旧案例那 159 格逐字未动的情形。
 *       于是网格变成只读的，而界面看不出原因（HTTP 200、报错说的是「已冻结」）。
 *       {@link Unchanged#anUnchangedFrozenCellIsNotAChangeAndNeverWakesTheGate()} 一条用例
 *       同时钉住三件事：跳过、{@code compareTo} 而不是 {@code equals}、
 *       以及<b>一次 {@code qlzg_report} 都不查</b>。</li>
 *   <li><b>案例存在性只校「库里还没有行」的那些编号</b>
 *       （{@link Reject#aCaseDeletedAfterTheGridWasFilledDoesNotFreezeTheGrid}）：
 *       先填明细、之后有人把那条案例从库里删掉，是真实会发生的顺序。
 *       一律校验的话整张网格变成只读 —— 212 格里 53 格属于已删案例，
 *       而本接口只 upsert 不删除，评估师连「把其余 159 格存一下」都做不到。</li>
 *   <li><b>系数的小数位与量纲</b>（{@link Reject}）：{@code decimal(12,4)} 第 5 位起
 *       MySQL <b>静默四舍五入</b>（strict mode 也不管小数位），
 *       于是评估师填的、库里存的、纸上印的是三个不同的数，而三处看起来都对。</li>
 *   <li><b>解冻必须先于改写</b>（{@link Unchanged#unlockingHappensBeforeTheContentIsRewritten}）：
 *       {@code updateContent} 的 SET 清单里<b>刻意没有</b> {@code frozen_at} / {@code calculation_id}
 *       两列，顺序反了就是「内容改了、锁还在」—— 一行锁着的明细与纸上那张表对不上，
 *       而归档的 {@code input_snapshot} 仍然指着旧值。</li>
 *   <li><b>新增一格与改一格过同一道冻结闸</b>（{@link InsertGate}）：冻结闸是<b>标的级</b>的，
 *       所以判据是整张网格的冻结态，不是「要改的那一行冻没冻」。
 *       这一条修的是一个<b>真实存在过的洞</b> —— 插入那一支原来既不看 {@code frozen_at}、
 *       也不往 {@code staleCalculationIds} 里加任何东西，于是成文之后补上一行会让实时聚合值移动，
 *       而冻在快照里的系数与 STALE 标记原地不动，纸上那张表（从<b>实时行</b>渲的）
 *       与归档里那份不再相等。</li>
 * </ol>
 *
 * <h3>🔴 这里<b>刻意不测</b>事务边界与 Bean Validation</h3>
 * {@code @Transactional} 在纯 Mockito 下不生效，「整批回滚」只能由 {@code BaseDbUnitTest} / IT 钉。
 * 本类钉的是<b>抛了那个错</b>与<b>一行都没写</b>（{@code never().insert(...)}），
 * 后者是前者的可测替身：一个先写完再抛的实现，在这里就会红。
 * 同理，VO 上的 {@code @NotNull} / {@code @Size} 由 Spring 的 {@code @Valid} 执行，
 * 本类直接 new VO，那些注解<b>一条都不生效</b> —— 别把「这里没测」当成「没有校验」。
 *
 * @author 走进新时代
 */
public class QlzgCaseAdjustmentServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_A = 121L;
    private static final Long SUBJECT_ID = 900L;
    private static final Long PROJECT_ID = 800L;
    private static final String SUBJECT_NAME = "锦江区某小区 1 栋 1 单元 1201";
    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";

    /** 一个声明了因素组的因素项（区位状况 / 朝向） */
    private static final String ORIENTATION = "location_orientation";
    /** 另一个因素项，用于「一批里多格」的用例 */
    private static final String TRAFFIC = "location_traffic";
    /** 一个<b>没有</b> {@code factor_group} 的客观属性项：它不该被当成可填的因素 */
    private static final String BUILDING_AREA = "building_area";

    private static final Long CASE_ONE = 55L;
    private static final Long CASE_TWO = 66L;
    /** 一条已从案例库删掉、但明细行还在的案例 */
    private static final Long CASE_DELETED = 77L;
    private static final Long CALCULATION_ID = 7001L;
    private static final Long ROW_ID = 31L;

    private static final LocalDateTime FROZEN_AT = LocalDateTime.of(2026, 11, 8, 10, 30);

    @InjectMocks
    private QlzgCaseAdjustmentServiceImpl adjustmentService;

    @Mock
    private QlzgCaseAdjustmentMapper adjustmentMapper;

    @Mock
    private QlzgCaseMapper caseMapper;

    @Mock
    private QlzgReportMapper reportMapper;

    /**
     * 🔴 打的是 <b>Mapper</b> 不是 {@code QlzgCalculationService}，与被测类同源：
     * {@code CALC requires CASE} 只保证一个方向，「有案例库、没测算」是<b>合法</b>形态，
     * 注入 Service 会让本 Bean 在那种形态下构造失败
     */
    @Mock
    private QlzgCalculationMapper calculationMapper;

    @Mock
    private QlzgSubjectService subjectService;

    @Mock
    private QlzgProjectService projectService;

    @Mock
    private QlzgCategoryService categoryService;

    @AfterEach
    public void clearTenant() {
        TenantContextHolder.clear();
    }

    // ==================== 读 ====================

    @Nested
    @DisplayName("读一个标的的整张网格")
    class Read {

        @Test
        @DisplayName("空网格直接返回，一次 qlzg_report 都不查")
        public void anEmptyGridNeverQueriesTheReportTable() {
            when(adjustmentMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(List.of());

            List<QlzgCaseAdjustmentRespVO> result =
                    adjustmentService.getAdjustmentRespListBySubjectId(SUBJECT_ID);

            assertTrue(result.isEmpty());
            // 🔴 没有行就没有冻过的行，editable 恒为 true，那次查询是纯浪费
            verifyNoInteractions(reportMapper);
        }

        @Test
        @DisplayName("标的还没出报告时，冻过的行仍然可编辑")
        public void aFrozenRowIsStillEditableBeforeTheFirstReport() {
            when(adjustmentMapper.selectListBySubjectId(SUBJECT_ID))
                    .thenReturn(List.of(row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT)));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());

            List<QlzgCaseAdjustmentRespVO> result =
                    adjustmentService.getAdjustmentRespListBySubjectId(SUBJECT_ID);

            assertTrue(result.get(0).getEditable(),
                    "评估师跑完测算才发现填错、此时还没出报告，是真实且常见的顺序，必须允许解冻重填");
        }

        @Test
        @DisplayName("标的一旦有成文报告，冻过的行永久只读，没冻过的照旧可写")
        public void aFrozenRowBecomesReadOnlyOnceAReportIsComposed() {
            QlzgCaseAdjustmentDO frozen = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            QlzgCaseAdjustmentDO unfrozen = row(ROW_ID + 1, CASE_ONE, TRAFFIC, null, null);
            when(adjustmentMapper.selectListBySubjectId(SUBJECT_ID))
                    .thenReturn(List.of(frozen, unfrozen));
            // 🔴 作废的报告也算：它也是发出去过的纸
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of(4001L));

            List<QlzgCaseAdjustmentRespVO> result =
                    adjustmentService.getAdjustmentRespListBySubjectId(SUBJECT_ID);

            assertFalse(result.get(0).getEditable());
            assertTrue(result.get(1).getEditable(),
                    "没冻过的行不受这道闸管：它从没进过任何一份报告的算式");
        }

        @Test
        @DisplayName("subjectSelf 由哨兵值算出来，不让前端去认 0")
        public void subjectSelfIsDerivedFromTheSentinelCaseId() {
            when(adjustmentMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(List.of(
                    row(ROW_ID, QlzgCaseAdjustmentDO.SUBJECT_SELF, ORIENTATION, "100", null),
                    row(ROW_ID + 1, CASE_ONE, ORIENTATION, "102", null)));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());

            List<QlzgCaseAdjustmentRespVO> result =
                    adjustmentService.getAdjustmentRespListBySubjectId(SUBJECT_ID);

            assertTrue(result.get(0).getSubjectSelf());
            assertFalse(result.get(1).getSubjectSelf());
            assertEquals(new BigDecimal("100"), result.get(0).getCoefficient());
            assertEquals(ORIENTATION, result.get(0).getFactorKey());
        }
    }

    // ==================== 拒 ====================

    @Nested
    @DisplayName("整批校验：每一道都对着一个静默失效形状")
    class Reject {

        @Test
        @DisplayName("超过上界的批量在读任何一张表之前就被拒")
        public void aBatchLargerThanTheCapIsRejectedBeforeAnythingIsRead() {
            List<QlzgCaseAdjustmentSaveBatchReqVO.Item> items = new ArrayList<>();
            for (int i = 0; i < 2001; i++) {
                items.add(item(CASE_ONE, ORIENTATION + i, "100"));
            }

            assertRejected(() -> adjustmentService.saveBatch(batch(items)), "超过上界");
            // 🔴 这个上界拦的是「前端把全部标的的网格一起提交上来了」，
            //    而那会在一个事务里锁住别的标的的行 —— 所以要连库都不碰就拒掉
            verifyNoInteractions(subjectService, adjustmentMapper, caseMapper, reportMapper);
        }

        @Test
        @DisplayName("品类没有因素模型时，没有网格可填")
        public void aCategoryWithoutAFactorModelHasNoGridToFill() {
            stubSubjectChain();
            // 🔴 建筑面积是 SUBJECT_ATTR 但【没有】factor_group：它是客观属性，不是可修正的因素。
            //    把它收进来的话「给建筑面积填一个 102」就合法了，而那个 102 不属于任何修正步
            stubFactors(objectiveAttr(BUILDING_AREA));

            assertRejected(() -> adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, BUILDING_AREA, "102")))), "没有任何声明了 factor_group");
            verifyNoInteractions(adjustmentMapper);
        }

        @Test
        @DisplayName("未声明的因素键按孤儿行拒掉")
        public void anUndeclaredFactorKeyIsRejectedAsAnOrphan() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            stubCaseVisible(CASE_ONE);

            // 🔴 品类改版把「楼层」改名成「所在楼层」而明细没跟着迁，就是这一支：
            //    那行在库里完全合法、schema 里的项也完全合法，只是两边不再指同一件事。
            //    实测后果（QlzgFactorAggregatorTest#orphanRowWouldSilentlyShiftTheTotal）：
            //    类别合计 102 → 132、修正系数 0.9804 → 0.7576，评估值低约 23%，
            //    而两个值都在 range [0.5, 2.0] 之内，区间校验拦不住
            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, "location_floo", "102")))),
                    CASE_ADJUSTMENT_FACTOR_UNKNOWN, "location_floo", CATEGORY);
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
        }

        @Test
        @DisplayName("区间取品类声明的那一份，不取兜底")
        public void theDeclaredRangeWinsOverTheFallbackBand() {
            QlzgParamSchemaItem orientation = factor(ORIENTATION, "朝向");
            QlzgParamSchemaItem.Range range = new QlzgParamSchemaItem.Range();
            range.setMin(new BigDecimal("90"));
            range.setMax(new BigDecimal("110"));
            orientation.setRange(range);
            stubHappyPath(List.of(), orientation);
            stubCaseVisible(CASE_ONE);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> adjustmentService.saveBatch(batch(List.of(item(CASE_ONE, ORIENTATION, "120")))));
            assertEquals(CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE.getCode(), ex.getCode());
            // 🔴 文案里必须是【声明的】90/110，不是兜底的 50/200：
            //    评估师照着报错改数，报错了区间他就改不到能过的那一档
            // ⚠️ 断言的是【方括号里的那一段】而不是裸的 "200"：文案正文里
            //    「把「102」写成「10200」」这句本身就含 200，裸断言恒假
            assertTrue(ex.getMessage().contains("[90, 110]"), "实际：" + ex.getMessage());
            assertFalse(ex.getMessage().contains("[50, 200]"), "实际：" + ex.getMessage());
        }

        @Test
        @DisplayName("兜底区间仍然抓得住量纲错误：10200 与 1.02 都在外面")
        public void theFallbackBandStillCatchesAUnitTypo() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            stubCaseVisible(CASE_ONE);

            // 🔴 这道校验不能省：聚合出系数之后，param_schema.range [0.5, 2.0] 那道原有的
            //    区间校验拦的是【连乘积】，而单个因素的 10200 会让连乘积直接跑出 R34 的
            //    [0.6, 1.6]，报的却是「方法级修正过大」，排查方向整个跑到方法选择上去
            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, ORIENTATION, "10200")))),
                    CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE, "朝向", "10200", "50", "200");
            // 把小数制的 1.02 当 100 制填进来，同样在外面
            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, ORIENTATION, "1.02")))),
                    CASE_ADJUSTMENT_COEFFICIENT_OUT_OF_RANGE, "朝向", "1.02", "50", "200");
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
        }

        @Test
        @DisplayName("小数位超过列宽就拒，别等 MySQL 静默四舍五入")
        public void aCoefficientWithTooManyDecimalsIsRejectedBeforeMySQLRoundsItSilently() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            stubCaseVisible(CASE_ONE);

            assertRejected(() -> adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "102.12345")))), "位小数");
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
        }

        @Test
        @DisplayName("末尾的零不算多余的小数位")
        public void trailingZerosDoNotCountAsExtraDecimals() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            stubCaseVisible(CASE_ONE);

            // 🔴 102.00000 的值【等于】102，不该被拦；不 stripTrailingZeros 的话
            //    前端把读回来的 102.0000 再添一个零回传就报「小数位超了」，
            //    而界面上那个数看着完全正常
            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "102.00000")))));
        }

        @Test
        @DisplayName("估价对象自身那一列只认 100 或留空")
        public void theSelfColumnRejectsAnythingButOneHundred() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));

            // 🔴 抛错而不是悄悄改成 100：这一列不进算式，却【会】印在纸上「对象系数」那一栏。
            //    悄悄归正的话，库里存的是评估师没填过的数，而那份报告要归档 30 年
            assertRejected(() -> adjustmentService.saveBatch(batch(List.of(
                            item(QlzgCaseAdjustmentDO.SUBJECT_SELF, ORIENTATION, "102")))),
                    "估价对象自身那一列");
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
        }

        @Test
        @DisplayName("估价对象自身那一列收下 100，也收下留空")
        public void theSelfColumnAcceptsOneHundredAndBlank() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));

            assertEquals(1, adjustmentService.saveBatch(batch(List.of(
                    item(QlzgCaseAdjustmentDO.SUBJECT_SELF, ORIENTATION, "100")))));
            // 🔴 null 一律合法（含义是清空，聚合按无差异补 100）。
            //    别把 null 当 0 去走区间校验 —— 0 会被拦下并报「系数超出区间」，
            //    而用户明明是【没填】
            assertEquals(1, adjustmentService.saveBatch(batch(List.of(
                    item(QlzgCaseAdjustmentDO.SUBJECT_SELF, ORIENTATION, null)))));
        }

        @Test
        @DisplayName("同一批里两格相同的位置被拒")
        public void twoCellsAtTheSamePositionInOneBatchAreRejected() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            stubCaseVisible(CASE_ONE);

            // 🔴 唯一键是 (tenant_id, subject_id, case_id, factor_key)，重复的话
            //    「哪一格生效」取决于遍历顺序，而 List 的顺序是【客户端给的】
            assertRejected(() -> adjustmentService.saveBatch(batch(List.of(
                    item(CASE_ONE, ORIENTATION, "102"),
                    item(CASE_ONE, ORIENTATION, "98")))), "两格相同的位置");
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
        }

        @Test
        @DisplayName("标的已出报告时，冻过的那一格永久锁死")
        public void aFrozenCellCannotBeTouchedOnceTheSubjectHasAReport() {
            stubHappyPath(List.of(row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT)),
                    factor(ORIENTATION, "朝向"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of(4001L));

            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, ORIENTATION, "104")))),
                    CASE_ADJUSTMENT_FROZEN, FROZEN_AT);
            verify(adjustmentMapper, never()).clearFrozen(anyLong());
            verify(adjustmentMapper, never()).updateContent(any());
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("凭空新建一批指向看不见案例的行被拒，且报的是那个编号")
        public void aNewRowPointingAtAnInvisibleCaseIsRejected() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            when(caseMapper.selectVisibleById(TENANT_A, CASE_ONE)).thenReturn(null);

            // 🔴 刻意不用 CASE_NOT_EXISTS：那条文案是「可比案例不存在」，不带编号，
            //    而一批 212 格里评估师看不出说的是哪一个
            assertRejected(() -> adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "102")))), "案例（编号 55）不存在");
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
        }

        @Test
        @DisplayName("明细填好之后案例被删掉，不让整张网格变成只读")
        public void aCaseDeletedAfterTheGridWasFilledDoesNotFreezeTheGrid() {
            // 🔴 库里已有那条案例的行，而案例库里它已经没了（selectVisibleById 会返回 null）
            stubHappyPath(List.of(row(ROW_ID, CASE_DELETED, ORIENTATION, "102.0000", null)),
                    factor(ORIENTATION, "朝向"));
            when(adjustmentMapper.updateContent(any())).thenReturn(1);

            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_DELETED, ORIENTATION, "104")))));
            // 🔴 一次都不查：已落过行的案例不再校验。
            //    一律校验的话，212 格里 53 格属于已删案例，而本接口只 upsert 不删除，
            //    评估师连「把其余 159 格存一下」都做不到 —— 那正是本类要消灭的死路形状
            verifyNoInteractions(caseMapper);
        }

        @Test
        @DisplayName("读得到却改不动，说明保存期间有人删了它")
        public void anUpdateThatFindsNoRowMeansSomeoneDeletedItMidSave() {
            stubHappyPath(List.of(row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", null)),
                    factor(ORIENTATION, "朝向"));
            // 🔴 不桩 caseMapper：库里已有那条案例的行，存在性校验压根不看它
            when(adjustmentMapper.updateContent(any())).thenReturn(0);

            assertRejected(() -> adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "104")))), "在本次保存期间被删除了");
        }
    }

    // ==================== 未变即跳过 ====================

    @Nested
    @DisplayName("内容没变的格子一律跳过 —— 这是冻结闸能用的前提")
    class Unchanged {

        @Test
        @DisplayName("未变的冻过格子不算一次变更，也一次都不去问报告表")
        public void anUnchangedFrozenCellIsNotAChangeAndNeverWakesTheGate() {
            // 🔴 库里是 decimal(12,4) 读回来的 102.0000，客户端回传的是 102
            stubHappyPath(List.of(row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT)),
                    factor(ORIENTATION, "朝向"));

            assertEquals(0, adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, ORIENTATION, "102")))),
                    "整网格提交时若「提交了就算改了」，标的一旦有成文报告，任何一次保存都会撞上冻结闸");
            verify(adjustmentMapper, never()).updateContent(any());
            verify(adjustmentMapper, never()).clearFrozen(anyLong());
            // 🔴 这一句是本条用例最值钱的一半：惰性求值意味着「整批没冻过 / 没想改冻过的」
            //    时一次 qlzg_report 都不查。改成前置求值，本断言红，而功能看着还是对的
            verifyNoInteractions(reportMapper);
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("空串与 NULL 是同一个「没填」")
        public void blankAndNullAreTheSameUnfilledCell() {
            QlzgCaseAdjustmentDO existing = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            existing.setJudgementNote(null);
            stubHappyPath(List.of(existing), factor(ORIENTATION, "朝向"));

            QlzgCaseAdjustmentSaveBatchReqVO.Item submitted = item(CASE_ONE, ORIENTATION, "102");
            submitted.setJudgementNote("");

            // 🔴 不归一的话「没填」在库里会有两种形状（NULL 与 ''），而 unchanged 是按值比的 ——
            //    前端一次传 null、一次传 ""，同一格会被判成「改了」，
            //    于是解冻一次、写一次、把那次测算标脏一次，而库里其实什么都没变
            assertEquals(0, adjustmentService.saveBatch(batch(List.of(submitted))));
            verify(adjustmentMapper, never()).updateContent(any());
            verifyNoInteractions(reportMapper);
        }

        @Test
        @DisplayName("真的改了一格冻过的明细：先解冻，再改写，最后把测算标脏")
        public void unlockingHappensBeforeTheContentIsRewritten() {
            QlzgCaseAdjustmentDO frozen = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            frozen.setCalculationId(CALCULATION_ID);
            stubHappyPath(List.of(frozen), factor(ORIENTATION, "朝向"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());
            when(adjustmentMapper.updateContent(any())).thenReturn(1);

            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "104")))));

            // 🔴 顺序不能反：updateContent 的 SET 清单里刻意没有 frozen_at / calculation_id
            //    两列（那是 markFrozen / clearFrozen 的专属），所以解冻只能由 clearFrozen 做。
            //    反过来就是「内容改了、锁还在」—— 一行锁着的明细与纸上那张表对不上
            InOrder inOrder = inOrder(adjustmentMapper, calculationMapper);
            inOrder.verify(adjustmentMapper).clearFrozen(ROW_ID);
            inOrder.verify(adjustmentMapper).updateContent(any());
            inOrder.verify(calculationMapper).markStale(CALCULATION_ID);
        }

        @Test
        @DisplayName("整批只问一次报告表，同一次测算也只标脏一次")
        public void theUnlockDecisionIsResolvedOnceForTheWholeBatch() {
            // 🔴 三个不同的因素键，两侧必须逐字相同：行的 factorKey 与 schema 的 key
            //    对不上时抛的是 FACTOR_UNKNOWN，而不是本用例想测的「只问一次」
            String[] keys = {ORIENTATION, ORIENTATION + "_floor", ORIENTATION + "_view"};
            List<QlzgCaseAdjustmentDO> existing = new ArrayList<>();
            List<QlzgCaseAdjustmentSaveBatchReqVO.Item> items = new ArrayList<>();
            List<QlzgParamSchemaItem> factors = new ArrayList<>();
            for (int i = 0; i < keys.length; i++) {
                QlzgCaseAdjustmentDO frozen =
                        row(ROW_ID + i, CASE_ONE, keys[i], "102.0000", FROZEN_AT);
                frozen.setCalculationId(CALCULATION_ID);
                existing.add(frozen);
                items.add(item(CASE_ONE, keys[i], "104"));
                factors.add(factor(keys[i], "因素" + i));
            }
            stubHappyPath(existing, factors.toArray(new QlzgParamSchemaItem[0]));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());
            when(adjustmentMapper.updateContent(any())).thenReturn(1);

            assertEquals(3, adjustmentService.saveBatch(batch(items)));
            verify(reportMapper, times(1)).selectComposedIdsBySubjectId(SUBJECT_ID);
            verify(adjustmentMapper, times(3)).clearFrozen(anyLong());
            // 🔴 staleCalculationIds 是 Set：三行同属一次测算，标脏一次就够，
            //    标三次是三条一样的 UPDATE
            verify(calculationMapper, times(1)).markStale(CALCULATION_ID);
        }

        @Test
        @DisplayName("冻过但没绑测算的行照样能解冻，且没有什么可标脏")
        public void aFrozenRowWithoutACalculationIdStillUnlocksButMarksNothingStale() {
            stubHappyPath(List.of(row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT)),
                    factor(ORIENTATION, "朝向"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());
            when(adjustmentMapper.updateContent(any())).thenReturn(1);

            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "104")))));
            verify(adjustmentMapper).clearFrozen(ROW_ID);
            verifyNoInteractions(calculationMapper);
        }
    }

    // ==================== 新增一格也要过闸 ====================

    /**
     * <h3>🔴 这一组钉的是「新增一格」与「改一格」<b>过同一道闸</b></h3>
     * 三条理由（逐条写在被测类的类注释里），最短的一条：
     * {@code C_k = 100 + Σ(c_f − 100)}，所以<b>缺一行</b>与<b>系数为空的一行</b>
     * 在算式上完全等价，而 {@code QlzgParamSnapshotServiceImpl#rowIdsToFreeze}
     * <b>已经</b>把后者一起锁了。插入路径不过闸的话，同一件事就有两个答案，
     * 而<b>哪个答案生效取决于客户端提交了哪几格</b> —— 那是客户端行为，不是业务事实。
     *
     * <p>🔴 失效形状（修根因之前的真实行为，全程 200、无异常、无日志）：
     * 冻结时缺的声明项被 {@code loadCoefficients} 补成 {@code NO_DIFFERENCE}=100，
     * 成文之后再补上那一行（系数 ≠ 100）会让<b>实时聚合值</b>移动，
     * 而冻在快照里的系数与 STALE 标记原地不动；
     * 而纸上的因素表是从<b>实时行</b>渲的（{@code QlzgReportTableAssembler}），
     * 于是重新 compose 出来的纸与归档里那份不再相等。
     * 下游只兜得住一部分：{@code REPORT_COMPOSE_STALE} 是 <b>finalize</b> 时的闸，
     * R11（{@code calc.staleCount == 0}，BLOCK）读的正是本组要钉的 {@code markStale}。
     */
    @Nested
    @DisplayName("新增一格也要过冻结闸 —— 缺一行与「系数为空的一行」在算式上等价")
    class InsertGate {

        @Test
        @DisplayName("标的已出报告时，往冻过的网格上新增一格被拒，报的是整张网格的冻结时间")
        public void anInsertOntoAFrozenGridIsRejectedOnceTheSubjectHasAReport() {
            QlzgCaseAdjustmentDO frozen = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            frozen.setCalculationId(CALCULATION_ID);
            stubHappyPath(List.of(frozen), factor(ORIENTATION, "朝向"), factor(TRAFFIC, "临街状况"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of(4001L));

            // 🔴 新格子挂在【库里已经录过行】的那个案例上，所以存在性校验不看 caseMapper，
            //    本用例红的只可能是这道闸。
            // 🔴 报的码不是 CASE_ADJUSTMENT_FROZEN：那条文案是「这一格已于 … 冻结」，
            //    而新格子自己从来不在任何一次冻结里 —— 拿行级文案说它会读成「这一格冻过了」
            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, TRAFFIC, "101")))),
                    CASE_ADJUSTMENT_GRID_FROZEN, CASE_ONE, "临街状况", FROZEN_AT);
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("新终选一个案例、往它那一列插格：那一列一行都没冻过，而网格早就冻了")
        public void aColumnOfANewlySelectedCaseIsLockedEvenThoughNoneOfItsRowsWereFrozen() {
            QlzgCaseAdjustmentDO frozen = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            frozen.setCalculationId(CALCULATION_ID);
            stubHappyPath(List.of(frozen), factor(ORIENTATION, "朝向"));
            // 🔴 新列属于一个库里【一行都没有】的案例，所以存在性校验会去看 caseMapper
            stubCaseVisible(CASE_TWO);
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of(4001L));

            // 🔴 这一条钉的是 locked() 的判据是【整张网格】而不是【要插的那一列】：
            //    rowIdsToFreeze 只冻终选案例的行，所以「新终选一个案例」这个形状下，
            //    那 53 格所属的案例一行都没冻过，而网格早就冻了。
            //    按列判就会放行，而放行的后果正是本组类注释里那个失效形状
            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_TWO, ORIENTATION, "101")))),
                    CASE_ADJUSTMENT_GRID_FROZEN, CASE_TWO, "朝向", FROZEN_AT);
            verify(adjustmentMapper, never()).insert(any(QlzgCaseAdjustmentDO.class));
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("还没出报告时新增一格放行，并把冻过的那次测算标脏")
        public void anInsertOntoAFrozenGridIsAllowedAndMarksTheCalculationStaleBeforeTheFirstReport() {
            QlzgCaseAdjustmentDO frozen = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            frozen.setCalculationId(CALCULATION_ID);
            stubHappyPath(List.of(frozen), factor(ORIENTATION, "朝向"), factor(TRAFFIC, "临街状况"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());

            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, TRAFFIC, "101")))));

            verify(adjustmentMapper).insert(any(QlzgCaseAdjustmentDO.class));
            // 🔴 新增一格【不】解冻别的行：那些行是真被冻过的，锁该留着；
            //    要动的是「那几次测算的口径已经不作数了」，也就是 markStale
            verify(adjustmentMapper, never()).clearFrozen(anyLong());
            InOrder inOrder = inOrder(adjustmentMapper, calculationMapper);
            inOrder.verify(adjustmentMapper).insert(any(QlzgCaseAdjustmentDO.class));
            inOrder.verify(calculationMapper).markStale(CALCULATION_ID);
        }

        @Test
        @DisplayName("网格上冻过两次测算时，新增一格把两次都标脏，不多不少")
        public void everyFrozenCalculationIsMarkedStaleNotJustTheFirstOne() {
            // 🔴 同一张网格的不同行带着不同的 calculation_id 是【正常】现象
            //    （markFrozen 的 .isNull(frozenAt) 让锚点只落在第一次冻结上）
            QlzgCaseAdjustmentDO first = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", FROZEN_AT);
            first.setCalculationId(CALCULATION_ID);
            QlzgCaseAdjustmentDO second = row(ROW_ID + 1, CASE_ONE, TRAFFIC, "101.0000",
                    FROZEN_AT.plusDays(3));
            second.setCalculationId(CALCULATION_ID + 1);
            stubHappyPath(List.of(first, second),
                    factor(ORIENTATION, "朝向"), factor(TRAFFIC, "临街状况"),
                    factor(ORIENTATION + "_view", "窗临景观"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of());

            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION + "_view", "100")))));

            // 🔴 收全而不是收一个：新格子属于哪次测算的口径，本类无从判断
            //    （快照记的是聚合结果，不记「这次收了哪些行」）。
            //    多标是安全的方向 —— markStale 只翻 SUCCESS → STALE，
            //    FAILED 与已经是 STALE 的行它一个都不动
            verify(calculationMapper).markStale(CALCULATION_ID);
            verify(calculationMapper).markStale(CALCULATION_ID + 1);
            verifyNoMoreInteractions(calculationMapper);
        }

        @Test
        @DisplayName("报出来的是最早那次冻结的时间，不是遍历到的第一行")
        public void theReportedFrozenAtIsTheEarliestOneNotTheFirstRowIterated() {
            QlzgCaseAdjustmentDO later = row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000",
                    FROZEN_AT.plusDays(3));
            later.setCalculationId(CALCULATION_ID + 1);
            QlzgCaseAdjustmentDO earlier = row(ROW_ID + 1, CASE_ONE, TRAFFIC, "101.0000", FROZEN_AT);
            earlier.setCalculationId(CALCULATION_ID);
            // 🔴 故意把【晚】的那一行放在前面：byCell 是 LinkedHashMap（按查询序），
            //    一个「取遍历到的第一个」的实现会报出 plusDays(3)，本用例当场红
            stubHappyPath(List.of(later, earlier),
                    factor(ORIENTATION, "朝向"), factor(TRAFFIC, "临街状况"),
                    factor(ORIENTATION + "_view", "窗临景观"));
            when(reportMapper.selectComposedIdsBySubjectId(SUBJECT_ID)).thenReturn(List.of(4001L));

            assertServiceException(() -> adjustmentService.saveBatch(batch(
                            List.of(item(CASE_ONE, ORIENTATION + "_view", "100")))),
                    CASE_ADJUSTMENT_GRID_FROZEN, CASE_ONE, "窗临景观", FROZEN_AT);
        }

        @Test
        @DisplayName("网格一行都没冻过时，新增一格一次都不去问报告表")
        public void anInsertOntoAnUnfrozenGridNeverWakesTheGate() {
            stubHappyPath(List.of(row(ROW_ID, CASE_ONE, ORIENTATION, "102.0000", null)),
                    factor(ORIENTATION, "朝向"), factor(TRAFFIC, "临街状况"));

            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, TRAFFIC, "101")))));

            verify(adjustmentMapper).insert(any(QlzgCaseAdjustmentDO.class));
            // 🔴 惰性求值的纪律（读那一侧的 anEmptyGridNeverQueriesTheReportTable 同源）：
            //    整批没冻过时一次 qlzg_report 都不查
            verifyNoInteractions(reportMapper);
            verifyNoInteractions(calculationMapper);
        }
    }

    // ==================== 写 ====================

    @Nested
    @DisplayName("落库")
    class Write {

        @Test
        @DisplayName("新插入的行不带租户、不带审计列、不带锁")
        public void anInsertedRowCarriesNoTenantAndNoAuditColumns() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            when(caseMapper.selectVisibleById(TENANT_A, CASE_ONE)).thenReturn(new QlzgCaseDO());

            QlzgCaseAdjustmentSaveBatchReqVO.Item submitted = item(CASE_ONE, ORIENTATION, "102");
            submitted.setSubjectValue("正南");
            submitted.setCaseValue("东南");
            submitted.setJudgementNote("正南>东南>西南>正东>东北>正北/正西>西北");
            assertEquals(1, adjustmentService.saveBatch(batch(List.of(submitted))));

            ArgumentCaptor<QlzgCaseAdjustmentDO> captor =
                    ArgumentCaptor.forClass(QlzgCaseAdjustmentDO.class);
            verify(adjustmentMapper).insert(captor.capture());
            QlzgCaseAdjustmentDO written = captor.getValue();
            // 🔴 手工赋 tenant_id = 0 就是造一行平台级明细，而因素明细是
            //    【某个机构对某个标的】的执业判断，不是可共享的平台资产
            assertNull(written.getTenantId());
            assertNull(written.getCreator());
            assertNull(written.getCreateTime());
            assertNull(written.getId(), "带着 id 插入的话 MP 会用这个 id 而不是自增值");
            // 🔴 锁只由 markFrozen 盖，那是 QlzgParamSnapshotServiceImpl 的专属
            assertNull(written.getFrozenAt());
            assertNull(written.getCalculationId());
            assertEquals(SUBJECT_ID, written.getSubjectId());
            assertEquals(CASE_ONE, written.getCaseId());
            assertEquals(ORIENTATION, written.getFactorKey());
            assertEquals(new BigDecimal("102"), written.getCoefficient());
            assertEquals("正南", written.getSubjectValue());
            assertEquals("正南>东南>西南>正东>东北>正北/正西>西北", written.getJudgementNote());
        }

        @Test
        @DisplayName("返回的是插入加更新的行数，不含解冻与标脏")
        public void theReturnValueCountsInsertsPlusUpdatesOnly() {
            QlzgCaseAdjustmentDO changed = row(ROW_ID, CASE_ONE, TRAFFIC, "100.0000", null);
            QlzgCaseAdjustmentDO same = row(ROW_ID + 1, CASE_ONE, ORIENTATION, "102.0000", null);
            stubHappyPath(List.of(changed, same),
                    factor(TRAFFIC, "临街状况"), factor(ORIENTATION, "朝向"));
            when(caseMapper.selectVisibleById(TENANT_A, CASE_TWO)).thenReturn(new QlzgCaseDO());
            when(adjustmentMapper.updateContent(any())).thenReturn(1);

            int written = adjustmentService.saveBatch(batch(List.of(
                    item(CASE_TWO, TRAFFIC, "101"),      // 插入
                    item(CASE_TWO, ORIENTATION, "103"),   // 插入
                    item(CASE_ONE, TRAFFIC, "104"),       // 更新（值变了）
                    item(CASE_ONE, ORIENTATION, "102"))));// 跳过（逐值相同）

            assertEquals(3, written);
            verify(adjustmentMapper, times(2)).insert(any(QlzgCaseAdjustmentDO.class));
            verify(adjustmentMapper, times(1)).updateContent(any());
        }

        @Test
        @DisplayName("新引入的案例编号按当前租户的可见口径校验")
        public void newCasesAreCheckedAgainstTheVisibleScopeOfThisTenant() {
            stubHappyPath(List.of(), factor(ORIENTATION, "朝向"));
            // 🔴 桩把租户钉死在 TENANT_A：实现若传了别的租户（或漏传），
            //    这个桩不命中、返回 null，于是走「案例不存在」那一支，本用例当场红
            stubCaseVisible(CASE_ONE);
            assertEquals(1, adjustmentService.saveBatch(batch(
                    List.of(item(CASE_ONE, ORIENTATION, "102")))));
            verify(caseMapper).selectVisibleById(TENANT_A, CASE_ONE);
        }
    }

    // ==================== 夹具 ====================

    /**
     * 把「标的 → 项目 → 品类」与「品类 → param_schema」两段桩好，并读一次现有行
     *
     * <p>🔴 现有行做成参数而不是另开一个桩方法：同一个 {@code when(...)} 打两遍，
     * 在 STRICT_STUBS 下前一遍会被判成 {@code UnnecessaryStubbing} 而整条用例红
     */
    private void stubHappyPath(List<QlzgCaseAdjustmentDO> existing, QlzgParamSchemaItem... factors) {
        stubSubjectChain();
        stubFactors(factors);
        when(adjustmentMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(existing);
    }

    private void stubSubjectChain() {
        TenantContextHolder.setTenantId(TENANT_A);
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName(SUBJECT_NAME);
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject);
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
    }

    private void stubFactors(QlzgParamSchemaItem... factors) {
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.SUBJECT_ATTR))
                .thenReturn(List.of(factors));
    }

    /** 一个声明了因素组的因素项（{@code factorItem()} 为真） */
    /**
     * 把某个案例桩成「本机构看得见」
     *
     * <p>🔴 存在性校验跑在逐格校验<b>之前</b>，所以凡是要测「系数 / 因素键 / 重复格」的用例，
     * 都得先让这一支通过，否则它们红的是「案例不存在」而不是自己想测的那一道。
     * 库里<b>已有</b>该案例的行时不需要它（见被测类 {@code validateNewCasesExist} 的注释）
     */
    private void stubCaseVisible(Long caseId) {
        when(caseMapper.selectVisibleById(TENANT_A, caseId)).thenReturn(new QlzgCaseDO());
    }

    private static QlzgParamSchemaItem factor(String key, String label) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(label);
        item.setType("DECIMAL");
        item.setScope(QlzgParamScopeEnum.SUBJECT_ATTR.getScope());
        item.setFactorGroup("区位状况");
        item.setFactorSort(1);
        item.setChainParamKey("adj_location");
        return item;
    }

    /** 一个客观属性项：{@code scope=SUBJECT_ATTR} 但<b>没有</b> {@code factor_group} */
    private static QlzgParamSchemaItem objectiveAttr(String key) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(key);
        item.setType("DECIMAL");
        item.setScope(QlzgParamScopeEnum.SUBJECT_ATTR.getScope());
        return item;
    }

    private static QlzgCaseAdjustmentDO row(Long id, Long caseId, String factorKey,
                                           String coefficient, LocalDateTime frozenAt) {
        QlzgCaseAdjustmentDO row = new QlzgCaseAdjustmentDO();
        row.setId(id);
        row.setSubjectId(SUBJECT_ID);
        row.setCaseId(caseId);
        row.setFactorKey(factorKey);
        row.setCoefficient(coefficient == null ? null : new BigDecimal(coefficient));
        row.setFrozenAt(frozenAt);
        return row;
    }

    private static QlzgCaseAdjustmentSaveBatchReqVO.Item item(Long caseId, String factorKey,
                                                             String coefficient) {
        QlzgCaseAdjustmentSaveBatchReqVO.Item item = new QlzgCaseAdjustmentSaveBatchReqVO.Item();
        item.setCaseId(caseId);
        item.setFactorKey(factorKey);
        item.setCoefficient(coefficient == null ? null : new BigDecimal(coefficient));
        return item;
    }

    private static QlzgCaseAdjustmentSaveBatchReqVO batch(
            List<QlzgCaseAdjustmentSaveBatchReqVO.Item> items) {
        QlzgCaseAdjustmentSaveBatchReqVO reqVO = new QlzgCaseAdjustmentSaveBatchReqVO();
        reqVO.setSubjectId(SUBJECT_ID);
        reqVO.setItems(items);
        return reqVO;
    }

    /**
     * 断言「被 {@code invalidParamException} 拒了」，并且<b>文案里含指定片段</b>
     *
     * <p>🔴 必须带上文案断言：这一支抛的全是 400，
     * 否则「抛了个 400」这件事本身就能让断言通过，而那是恒真的。
     * 照 {@code QlzgCaseSourceServiceImplTest#assertRejected} 的口径
     */
    private static void assertRejected(Runnable action, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

}
