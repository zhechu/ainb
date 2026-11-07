package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.engine.operator.AdjustmentChain.ChainResult;
import cn.enlev.ainb.module.qlzg.engine.operator.AdjustmentChain.ChainStep;
import cn.enlev.ainb.module.qlzg.engine.operator.CostBasisResolver.CostBasis;
import cn.enlev.ainb.module.qlzg.engine.operator.CostBasisResolver.CostBasisInput;
import cn.enlev.ainb.module.qlzg.engine.operator.RatioCalculator.RatioResult;
import cn.enlev.ainb.module.qlzg.enums.QlzgConditionRateMethodEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallResult;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * 四个 MVP 算子的<b>算术</b>单元测试
 *
 * <h3>🔴 本类直接 {@code new} 算子，<b>不</b>起 Spring、<b>不</b>读库、<b>不</b>打桩算子</h3>
 * 算子是被测对象，把它们 mock 掉的话，测的是 mock。
 * {@code categoryService} 一律留 {@code null}：它只被 {@code supports(String)} 读，
 * 而 {@code supports} 由 {@code QlzgCalcEngineServiceImplTest} 经注册表那条路覆盖。
 * 留 null 而不是给一个 mock，是为了让「算式里偷偷查了一次品类」这种改动<b>立刻 NPE</b> ——
 * 一个 mock 会安静地返回 null，于是那次查询看起来像是成功的。
 *
 * <h3>🔴 断言一律比<b>文本</b>（{@code plain}），不比 {@code BigDecimal#equals}</h3>
 * 后者连 scale 一起比，而 scale 正是本模块的算术纪律之一
 * （中间 8 位、成新率 4 位、评估值 2 位）。比文本能一次钉住「值」与「精度」两件事，
 * 而写成 {@code assertEquals(new BigDecimal("0.48"), rate)} 会在精度改对的时候反而变红。
 *
 * @author 走进新时代
 */
class QlzgOperatorArithmeticTest extends BaseMockitoUnitTest {

    private static final String LABEL = "单价 = 成交价 / 建筑面积";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 1);
    private static final String COST_BASIS_TEXT = "《某市房屋重置成本标准（2025）》";

    private final UnitPriceRatioCalculator ratioCalculator = new UnitPriceRatioCalculator();
    private final RealEstateAdjustmentChain adjustmentChain = new RealEstateAdjustmentChain();
    private final BuildingCostBasisResolver costBasisResolver = new BuildingCostBasisResolver();

    @Mock
    private QlzgCaseRecallService caseRecallService;

    @Nested
    @DisplayName("算子②：比率计算")
    class Ratio {

        @Test
        @DisplayName("单价保 8 位，不在这里就舍到 2 位")
        void keepsEightDecimalsInsteadOfTwo() {
            RatioResult result = ratioCalculator.ratio(bd("1000000"), bd("3"), LABEL);
            assertTrue(result.applicable());
            assertEquals("333333.33333333", plain(result.value()));
            assertEquals(8, result.value().scale());
            assertEquals(LABEL, result.basisLabel());
            assertNull(result.reason());
        }

        @Test
        @DisplayName("第 9 位小数按 HALF_UP 进位——不是 HALF_EVEN")
        void roundsHalfUpAtTheNinthDecimal() {
            // 🔴 1 / 200000000 = 0.000000005，正好落在第 8 位的舍入中点上。
            //    HALF_UP 进位成 0.00000001，HALF_EVEN 会舍成 0.00000000。
            //    QlzgCalcNumbers.ROUNDING 被改成 HALF_EVEN 的话，这一条会红 ——
            //    而那种改动在结果上只差一分钱的末位，肉眼查不出来
            RatioResult result = ratioCalculator.ratio(BigDecimal.ONE, bd("200000000"), LABEL);
            assertEquals("0.00000001", plain(result.value()));
        }

        @Test
        @DisplayName("分子缺失 → applicable=false，不抛异常")
        void missingNumeratorIsNotAnException() {
            RatioResult result = ratioCalculator.ratio(null, bd("120"), LABEL);
            assertFalse(result.applicable());
            assertNull(result.value());
            assertEquals(LABEL, result.basisLabel());
            assertEquals("分子缺失（总价没填），这个比率算不出来", result.reason());
        }

        @Test
        @DisplayName("分母缺失 → applicable=false")
        void missingDenominatorIsNotAnException() {
            RatioResult result = ratioCalculator.ratio(bd("1500000"), null, LABEL);
            assertFalse(result.applicable());
            assertEquals("分母缺失（建筑面积没填），这个比率算不出来", result.reason());
        }

        @Test
        @DisplayName("分母为零 → applicable=false")
        void zeroDenominatorIsNotAnException() {
            RatioResult result = ratioCalculator.ratio(bd("1500000"), BigDecimal.ZERO, LABEL);
            assertFalse(result.applicable());
            assertEquals("分母为零，这个比率算不出来", result.reason());
        }

        @Test
        @DisplayName("分母为负 → 报的是数据错误，措辞与「为零」不同")
        void negativeDenominatorBlamesTheData() {
            RatioResult result = ratioCalculator.ratio(bd("1500000"), bd("-120"), LABEL);
            assertFalse(result.applicable());
            assertTrue(result.reason().contains("面积不可能为负"));
            assertTrue(result.reason().contains("-120"));
        }

        @Test
        @DisplayName("口径标签空白 → IllegalArgumentException（代码缺陷，不是业务错误码）")
        void blankBasisLabelIsACodeDefect() {
            // 🔴 用户没有任何办法填这一栏，给它一个错误码等于在错误码表里
            //    放一条永远不会被用户触发的项
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> ratioCalculator.ratio(bd("100"), bd("10"), "  "));
            assertTrue(ex.getMessage().contains("basisLabel 必填"));
        }
    }

    @Nested
    @DisplayName("算子③：有序修正链")
    class Chain {

        @Test
        @DisplayName("按 stepOrder 升序施加，不信任入参的列表顺序")
        void appliesCoefficientsInStepOrderNotListOrder() {
            ChainResult result = adjustmentChain.apply(bd("10000"), List.of(
                    step(2, "adj_market_time", "市场状况修正", bd("1.02")),
                    step(1, "adj_transaction", "交易情况修正", bd("0.90"))));
            assertEquals("9180.00000000", plain(result.finalValue()));
            assertEquals("0.91800000", plain(result.product()));
            assertEquals(2, result.outcomes().size());
            // 🔴 排完序之后的 outcomes 才是「顺序被记录下来」的证据：
            //    乘法本身可交换，光看 finalValue 看不出链有没有排过序
            assertEquals("adj_transaction", result.outcomes().get(0).code());
            assertEquals("adj_market_time", result.outcomes().get(1).code());
            assertEquals("10000.00000000", plain(result.outcomes().get(0).valueBefore()));
            assertEquals("9000.00000000", plain(result.outcomes().get(0).valueAfter()));
            assertEquals("9000.00000000", plain(result.outcomes().get(1).valueBefore()));
            assertEquals("9180.00000000", plain(result.outcomes().get(1).valueAfter()));
        }

        @Test
        @DisplayName("连乘积不等于 finalValue / baseValue——两者独立累乘")
        void productIsNotFinalValueDividedByBase() {
            // 🔴 系数各为 1.0000000049：每步都 setScale(8) 的话两步都舍回 1.00000000，
            //    而连乘积独立累乘得到 1.0000000098…，舍到 8 位是 1.00000001。
            //    ChainResult#product() 的注释明写「不要顺手统一成后者」：
            //    R34 判的是【纯系数】的量，混进基数舍入之后，
            //    基数很小（例如 1.3 元/㎡）时误差会被放大到第 2 位小数
            ChainResult result = adjustmentChain.apply(BigDecimal.ONE, List.of(
                    step(1, "c1", "第一步", bd("1.0000000049")),
                    step(2, "c2", "第二步", bd("1.0000000049"))));
            assertEquals("1.00000000", plain(result.finalValue()));
            assertEquals("1.00000001", plain(result.product()));
        }

        @Test
        @DisplayName("连乘积不夹到 R34 的 [0.6, 1.6]")
        void productIsNotClampedToTheR34Window() {
            // 🔴 引擎若在这里夹回区间，R34 就永远不触发 ——
            //    而一条永远为空的规则比没有规则更坏
            ChainResult result = adjustmentChain.apply(bd("10000"), List.of(
                    step(1, "adj_transaction", "交易情况修正", bd("2.5"))));
            assertEquals("2.50000000", plain(result.product()));
            assertEquals("25000.00000000", plain(result.finalValue()));
        }

        @Test
        @DisplayName("步骤清单为 null 或空 → 基数原样带出，不抛")
        void emptyOrNullStepsLeaveTheBaseUntouched() {
            ChainResult fromNull = adjustmentChain.apply(bd("123.45"), null);
            assertEquals("123.45000000", plain(fromNull.finalValue()));
            assertEquals("1.00000000", plain(fromNull.product()));
            assertTrue(fromNull.outcomes().isEmpty());

            ChainResult fromEmpty = adjustmentChain.apply(bd("123.45"), List.of());
            assertEquals("123.45000000", plain(fromEmpty.finalValue()));
        }

        @Test
        @DisplayName("依据为空时填占位，不留空单元格")
        void blankBasisGetsAPlaceholder() {
            ChainResult result = adjustmentChain.apply(bd("100"), List.of(
                    step(1, "adj_location", "区位修正", BigDecimal.ONE)));
            assertEquals("（未提供依据）", result.outcomes().get(0).basis());

            ChainResult withBasis = adjustmentChain.apply(bd("100"), List.of(
                    step(1, "adj_location", "区位修正", BigDecimal.ONE, "同商圈成交对比")));
            assertEquals("同商圈成交对比", withBasis.outcomes().get(0).basis());
        }

        @Test
        @DisplayName("基数为 null → IllegalArgumentException")
        void nullBaseValueIsACodeDefect() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> adjustmentChain.apply(null, List.of()));
            assertTrue(ex.getMessage().contains("基数不能为空"));
        }

        @Test
        @DisplayName("系数为 null → 报出是哪一步")
        void nullCoefficientNamesTheStep() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> adjustmentChain.apply(bd("100"), List.of(
                            new ChainStep(1, "adj_physical", "实物修正", null, null))));
            assertTrue(ex.getMessage().contains("系数为空"));
            assertTrue(ex.getMessage().contains("adj_physical"));
        }

        @Test
        @DisplayName("步序重复 → 拒，不「取先出现的那个」")
        void duplicateStepOrderIsRejected() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> adjustmentChain.apply(bd("100"), List.of(
                            step(3, "adj_location", "区位修正", bd("1.01")),
                            step(3, "adj_physical", "实物修正", bd("1.02")))));
            assertTrue(ex.getMessage().contains("步序重复：3"));
            assertTrue(ex.getMessage().contains("adj_physical"));
        }

        @Test
        @DisplayName("步骤元素本身为 null → IllegalArgumentException 而不是 NPE")
        void nullStepElementIsRejected() {
            // 🔴 用 Arrays.asList：List.of 见到 null 元素在【构造时】就 NPE，
            //    夹具根本递不进 apply，assertThrows 会拿到一个 NPE 而变红
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> adjustmentChain.apply(bd("100"), Arrays.asList(
                            step(1, "adj_equity", "权益修正", BigDecimal.ONE), null)));
            assertTrue(ex.getMessage().contains("步骤不能为 null"));
        }
    }

    @Nested
    @DisplayName("算子⑥：成本口径解析（成新率三法）")
    class CostResolver {

        @Test
        @DisplayName("年限法：已使用年限取 base_date 的年份，不是「今年」")
        void yearMethodUsesBaseDateYearNotThisYear() {
            CostBasis basis = costBasisResolver.resolve(
                    year(bd("3000"), bd("120"), bd("50"), 2000, BASE_DATE));
            assertEquals("360000.00000000", plain(basis.buildingReplacementCost()));
            assertEquals("0.4800", plain(basis.conditionRate()));
            assertEquals("172800.00000000", plain(basis.buildingValue()));
            assertEquals(QlzgConditionRateMethodEnum.YEAR, basis.conditionRateMethod());
            assertEquals(COST_BASIS_TEXT, basis.replacementCostBasis());
            assertTrue(basis.formulaText().contains("已使用年限 26 / 经济寿命 50"));
            assertTrue(basis.formulaText().endsWith("（不含土地，土地部分的处置见测算输出）"));
        }

        @Test
        @DisplayName("跨年那一次 resolve 的结果只由入参决定")
        void theNewYearBoundaryChangesNothingByItself() {
            // 🔴 D5：时间只有一个来源。同一个方法在 12-31 与次年 01-01 各跑一次，
            //    差别必须【只】来自 base_date 这个入参，而不是 System.currentTimeMillis()
            CostBasis before = costBasisResolver.resolve(
                    year(bd("3000"), bd("120"), bd("50"), 2000, LocalDate.of(2025, 12, 31)));
            CostBasis after = costBasisResolver.resolve(
                    year(bd("3000"), bd("120"), bd("50"), 2000, LocalDate.of(2026, 1, 1)));
            assertEquals("0.5000", plain(before.conditionRate()));
            assertEquals("0.4800", plain(after.conditionRate()));
        }

        @Test
        @DisplayName("超期服役 → 夹到 0，且算式里说出「已夹到下限 0」")
        void overServedBuildingClampsToZeroAndSaysSo() {
            CostBasis basis = costBasisResolver.resolve(
                    year(bd("3000"), bd("120"), bd("20"), 2000, BASE_DATE));
            assertEquals("0.0000", plain(basis.conditionRate()));
            assertEquals("0.00000000", plain(basis.buildingValue()));
            assertTrue(basis.formulaText().contains("原值 -0.30000000 为负，已夹到下限 0"));
        }

        @Test
        @DisplayName("建成年份晚于基准日 → 已使用年限按 0 计，成新率 1.0")
        void builtYearAfterBaseDateCountsZeroUsedYears() {
            // 🔴 夹到 0 而不是抛：在建工程是合法标的，
            //    它的「已使用年限」就是 0，成新率 1.0 正是「全新」的正确表达
            CostBasis basis = costBasisResolver.resolve(
                    year(bd("3000"), bd("120"), bd("50"), 2030, BASE_DATE));
            assertEquals("1.0000", plain(basis.conditionRate()));
            assertEquals("360000.00000000", plain(basis.buildingValue()));
            assertTrue(basis.formulaText().contains("晚于评估基准日 2026-01-01"));
            assertTrue(basis.formulaText().contains("已使用年限按 0 计"));
        }

        @Test
        @DisplayName("经济寿命为 0 → 拒（年限法的分母为零）")
        void zeroEconomicLifeIsRejected() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> costBasisResolver.resolve(
                            year(bd("3000"), bd("120"), BigDecimal.ZERO, 2000, BASE_DATE)));
            assertTrue(ex.getMessage().contains("经济寿命必须大于 0"));
        }

        @Test
        @DisplayName("年限法没有基准日 → 报出 base_date 这个键")
        void yearMethodWithoutBaseDateNamesTheKey() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> costBasisResolver.resolve(year(bd("3000"), bd("120"), bd("50"), 2000, null)));
            assertTrue(ex.getMessage().contains("base_date"));
        }

        @Test
        @DisplayName("观察法：成新率按给的原样用，收敛到 4 位")
        void observeMethodTakesTheRateAsGiven() {
            CostBasis basis = costBasisResolver.resolve(observe(bd("2500"), bd("80"), bd("0.65")));
            assertEquals("200000.00000000", plain(basis.buildingReplacementCost()));
            assertEquals("0.6500", plain(basis.conditionRate()));
            assertEquals("130000.00000000", plain(basis.buildingValue()));
            assertTrue(basis.formulaText().contains("评估师现场勘察直接给出 0.65"));
        }

        @Test
        @DisplayName("观察法给了 1.5 → 夹到 1，并说出来")
        void observedRateAboveOneIsClampedAndSaid() {
            CostBasis basis = costBasisResolver.resolve(observe(bd("2500"), bd("80"), bd("1.5")));
            assertEquals("1.0000", plain(basis.conditionRate()));
            assertTrue(basis.formulaText().contains("原值 1.5 大于 1，已夹到上限 1"));
        }

        @Test
        @DisplayName("观察法给了负数 → 夹到 0，并说出来")
        void negativeObservedRateIsClampedAndSaid() {
            CostBasis basis = costBasisResolver.resolve(observe(bd("2500"), bd("80"), bd("-0.2")));
            assertEquals("0.0000", plain(basis.conditionRate()));
            assertTrue(basis.formulaText().contains("原值 -0.2 为负，已夹到下限 0"));
        }

        @Test
        @DisplayName("🔴 修复费用法的分母是重置成本【总额】，不是单价")
        void restorationCostDividesByTheTotalNotByTheUnitPrice() {
            // 🔴🔴 本用例钉的是 QlzgConditionRateMethodEnum#RESTORATION_COST 注释里写的那个坑。
            //    分母 = 3000 × 120 = 360000；用单价 3000 的话 raw = 1 − 90000/3000 = −29，
            //    夹到 0，于是建筑物价值变成 0 ——
            //    一个「看着不荒谬、实际把整栋楼估成零」的数，报告上不会有任何异常提示
            CostBasis basis = costBasisResolver.resolve(restoration(bd("3000"), bd("120"), bd("90000")));
            assertEquals("0.7500", plain(basis.conditionRate()));
            assertEquals("270000.00000000", plain(basis.buildingValue()));
            assertTrue(basis.formulaText().contains("修复费用 90000 元 / 重置成本总额 360000.00000000 元"));
        }

        @Test
        @DisplayName("修复费用超过总额 → 夹到 0")
        void restorationCostBiggerThanTheTotalClampsToZero() {
            CostBasis basis = costBasisResolver.resolve(restoration(bd("3000"), bd("120"), bd("400000")));
            assertEquals("0.0000", plain(basis.conditionRate()));
            assertTrue(basis.formulaText().contains("已夹到下限 0"));
        }

        @Test
        @DisplayName("重置成本总额为零 → 拒，并叫人去查两个输入")
        void restorationCostWithZeroTotalIsRejected() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> costBasisResolver.resolve(restoration(BigDecimal.ZERO, bd("120"), bd("90000"))));
            assertTrue(ex.getMessage().contains("重置成本总额为零"));
            assertTrue(ex.getMessage().contains("重置成本单价与建筑面积是否都填了"));
        }

        @Test
        @DisplayName("单价或面积为负 → 拒")
        void negativeInputsAreRejected() {
            IllegalArgumentException unit = assertThrows(IllegalArgumentException.class,
                    () -> costBasisResolver.resolve(observe(bd("-3000"), bd("80"), bd("0.65"))));
            assertEquals("重置成本单价与建筑面积都不能为负数", unit.getMessage());

            IllegalArgumentException area = assertThrows(IllegalArgumentException.class,
                    () -> costBasisResolver.resolve(observe(bd("2500"), bd("-80"), bd("0.65"))));
            assertEquals("重置成本单价与建筑面积都不能为负数", area.getMessage());
        }

        @Test
        @DisplayName("缺输入 → 报出键名，并把责任推回调用方")
        void missingInputsNameTheKeyAndBlameTheCaller() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> costBasisResolver.resolve(new CostBasisInput(
                            null, null, bd("80"), QlzgConditionRateMethodEnum.OBSERVE,
                            null, null, null, bd("0.65"), null)));
            assertTrue(ex.getMessage().contains("成本口径解析缺少输入「replacement_cost」"));
            // 🔴 这句话是给【开发者】看的：走到算子还缺输入说明上一层的校验漏了，
            //    给用户一个业务错误码等于让用户为平台的 bug 负责
            assertTrue(ex.getMessage().contains("CALCULATION_INPUT_REQUIRED"));
        }

        @Test
        @DisplayName("依据原样抄进输出，不自己造一句")
        void theReplacementCostBasisIsCopiedNotInvented() {
            // 🔴 造出来的那句会是「重置成本单价 3,000 元/㎡」——
            //    它复述了数值而丢掉了口径（重置成本 vs 重建成本），
            //    而口径正是质询时要问的那一半
            assertNull(costBasisResolver.resolve(observe(bd("2500"), bd("80"), bd("0.65")))
                    .replacementCostBasis());
            assertEquals(COST_BASIS_TEXT, costBasisResolver.resolve(
                    year(bd("3000"), bd("120"), bd("50"), 2000, BASE_DATE)).replacementCostBasis());
        }
    }

    @Nested
    @DisplayName("算子①：可比对象选择")
    class Selector {

        @Test
        @DisplayName("纯委托：返回召回器给的【同一个对象】，不排序、不截断、不过滤")
        void selectIsAPureDelegate() {
            RealEstateComparableSelector selector = new RealEstateComparableSelector();
            ReflectionTestUtils.setField(selector, "caseRecallService", caseRecallService);
            QlzgCaseRecallResult recall = new QlzgCaseRecallResult();
            recall.setSubjectId(9001L);
            when(caseRecallService.recallPreview(9001L)).thenReturn(recall);

            // 🔴 assertSame 而不是 assertEquals：本类一行算法都没有，
            //    任何一次「再排一次序」「再截断一次」「过滤掉得分低于 X 的」
            //    都会先在这里断掉。而那种加工的表现是评估师明明勾了 3 条、
            //    报告里却只出现 2 条，他会先去查是不是别人改了数据
            assertSame(recall, selector.select(9001L));
            assertEquals(QlzgOperatorEnum.COMPARABLE_SELECTOR.getCode(), selector.operatorCode());
            assertFalse(selector.supports(null));
        }
    }

    // ========== 夹具 ==========

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static ChainStep step(int order, String code, String label, BigDecimal coefficient) {
        return new ChainStep(order, code, label, coefficient, null);
    }

    private static ChainStep step(int order, String code, String label, BigDecimal coefficient,
                                  String basis) {
        return new ChainStep(order, code, label, coefficient, basis);
    }

    private static CostBasisInput year(BigDecimal unit, BigDecimal area, BigDecimal economicLife,
                                       Integer builtYear, LocalDate baseDate) {
        return new CostBasisInput(unit, COST_BASIS_TEXT, area, QlzgConditionRateMethodEnum.YEAR,
                economicLife, builtYear, baseDate, null, null);
    }

    private static CostBasisInput observe(BigDecimal unit, BigDecimal area, BigDecimal rate) {
        return new CostBasisInput(unit, null, area, QlzgConditionRateMethodEnum.OBSERVE,
                null, null, null, rate, null);
    }

    private static CostBasisInput restoration(BigDecimal unit, BigDecimal area, BigDecimal cost) {
        return new CostBasisInput(unit, null, area, QlzgConditionRateMethodEnum.RESTORATION_COST,
                null, null, null, null, cost);
    }

}
