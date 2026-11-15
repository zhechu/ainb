package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.engine.operator.BuildingCostBasisResolver;
import cn.enlev.ainb.module.qlzg.engine.operator.RealEstateAdjustmentChain;
import cn.enlev.ainb.module.qlzg.engine.operator.UnitPriceRatioCalculator;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers.plain;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_CASE_COEFFICIENT_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_CASE_UNUSABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_INPUT_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 四个 MVP {@link ValuationMethod} 的<b>算式</b>单元测试
 *
 * <h3>🔴 算子注入的是<b>真实现</b>，不是 mock</h3>
 * {@code UnitPriceRatioCalculator} / {@code RealEstateAdjustmentChain}
 * / {@code BuildingCostBasisResolver} 三个都直接 {@code new} 出来再
 * {@code ReflectionTestUtils.setField} 进去。mock 掉它们的话，本类测的是
 * 「方法有没有调那个算子」，而不是「算出来的数对不对」——
 * 而后者才是这一层唯一有价值的东西：一个把 6% 资本化率当折现率用、
 * 或把修复费用除以单价而不是总额的实现，调用图完全正常。
 *
 * <p>🔴 {@code categoryService} 一律留 {@code null}：它只被 {@code supports(String)} 读，
 * {@code calculate} 全程不碰。留 null 而不是给一个 mock，是为了让
 * 「算式里偷偷查了一次品类」这种改动<b>立刻 NPE</b> ——
 * 一个 mock 会安静地返回 null，于是那次查询看起来像是成功的。
 * {@code supports} 那条路由 {@code QlzgCalcEngineServiceImplTest} 经注册表覆盖。
 *
 * <h3>🔴 期望值一律是<b>手算</b>出来的字面量，不是「跑一遍把输出抄进来」</h3>
 * 抄输出的测试恒绿，改坏了也绿。本类的每一个断言字符串都能从
 * 类注释里那几行算式手工推出来；推不出来的地方（例如第 8 位小数的舍入）
 * 在用例里写了推导过程。
 *
 * <h3>🔴 断言比<b>文本</b>（{@code plain}），不比 {@code BigDecimal#equals}</h3>
 * 后者连 scale 一起比，而 scale 正是本模块的算术纪律之一
 * （中间 8 位、成新率 4 位、评估值 2 位）。
 *
 * <h3>🔴 本类<b>不继承</b> {@code BaseMockitoUnitTest}，也不继承 {@code BaseDbUnitTest}</h3>
 * 没有一个东西需要 mock 或查库：输入是 {@code CalcContext}，输出是 {@code CalcResult}，
 * 中间是纯算术。给它挂一个 Mockito 扩展只会让下一个人以为这里有桩，
 * 于是往 STRICT_STUBS 里加一条没人用的 {@code when}，然后收获一个
 * 指向<b>正确</b>那一行的 {@code UnnecessaryStubbingException}。
 *
 * @author 走进新时代
 */
class QlzgValuationMethodArithmeticTest {

    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 1);

    private final UnitPriceRatioCalculator ratioCalculator = new UnitPriceRatioCalculator();
    private final RealEstateAdjustmentChain adjustmentChain = new RealEstateAdjustmentChain();
    private final BuildingCostBasisResolver costBasisResolver = new BuildingCostBasisResolver();

    @Nested
    @DisplayName("收益法（直接资本化）")
    class Income {

        @Test
        @DisplayName("四步算式：有效毛收入 → 年净收益 → 评估值 → 单价")
        void directCapitalization() {
            // 手算：120000 × 0.95 = 114000；× 0.70 = 79800；÷ 0.06 = 1330000；÷ 120 = 11083.333…
            CalcResult result = income().calculate(ctx(incomeParams(),
                    attrs("annual_potential_income", "120000", "building_area", "120.00"),
                    null, List.of()));

            assertEquals("1330000.00", plain(result.getResultValue()));
            assertEquals("11083.33333333", plain(result.getUnitPrice()));
            assertNull(result.getResultValueUpper());
            assertNull(result.getResultValueLower());

            assertEquals(4, result.getSteps().size());
            assertEquals("effective_gross_income", result.getSteps().get(0).code());
            assertEquals("114000.00000000", plain(result.getSteps().get(0).output()));
            assertEquals("net_operating_income", result.getSteps().get(1).code());
            assertEquals("79800.00000000", plain(result.getSteps().get(1).output()));
            assertEquals("result_value", result.getSteps().get(2).code());
            assertEquals("1330000.00", plain(result.getSteps().get(2).output()));
            assertEquals("unit_price", result.getSteps().get(3).code());

            assertEquals("DIRECT_CAPITALIZATION", result.getDisclosures().get("capitalization_kind"));
            assertTrue(String.valueOf(result.getDisclosures().get("capitalization_kind_note"))
                    .contains("报酬资本化"));
            assertFalse(result.getDisclosures().containsKey("unit_price_skipped"));
            assertEquals("（未提供依据）", result.getDisclosures().get("capitalization_rate_basis"));
            assertTrue(result.getFormulaText().contains("1330000.00 元"));
        }

        @Test
        @DisplayName("🔴 资本化率为 0 → 拦在除零之前")
        void zeroCapitalizationRateIsRejectedBeforeDividing() {
            // 🔴 param_schema 给 capitalization_rate 声明了 [0.01, 0.30]，
            //    走到这里说明有人绕过校验写了库或直接改了快照。
            //    不拦的话第 3 步是除零，得到一次 FAILED 测算，
            //    而错误文案是 ArithmeticException 的栈，不是一句能读懂的话
            assertRejected(() -> income().calculate(ctx(
                            incomeParamsWith("capitalization_rate", num("capitalization_rate", "0")),
                            attrs("annual_potential_income", "120000", "building_area", "120.00"),
                            null, List.of())),
                    CALCULATION_INPUT_REQUIRED, "资本化率必须大于 0");
        }

        @Test
        @DisplayName("资本化率为负 → 同样拦下")
        void negativeCapitalizationRateIsRejectedToo() {
            assertRejected(() -> income().calculate(ctx(
                            incomeParamsWith("capitalization_rate", num("capitalization_rate", "-0.06")),
                            attrs("annual_potential_income", "120000", "building_area", "120.00"),
                            null, List.of())),
                    CALCULATION_INPUT_REQUIRED, "已填 -0.06");
        }

        @Test
        @DisplayName("缺件清单：先参数后属性，各自按声明顺序")
        void missingInputsAreListedParamsFirstThenAttrs() {
            // 🔴 合并成一份清单是刻意的：评估师要做的都是「补上」，
            //    分两次报的话他补完第一批、再跑一次、才看到第二批
            assertRejected(() -> income().calculate(ctx(params(), attrs(), null, List.of())),
                    CALCULATION_INPUT_REQUIRED,
                    "capitalization_rate、vacancy_rate、operating_expense_ratio"
                            + "、annual_potential_income、building_area");
        }

        @Test
        @DisplayName("建筑面积为 0 → 跳过单价这一步，并把理由写进披露")
        void unitPriceIsSkippedAndSaidWhenTheAreaIsZero() {
            CalcResult result = income().calculate(ctx(incomeParams(),
                    attrs("annual_potential_income", "120000", "building_area", "0"),
                    null, List.of()));
            assertEquals("1330000.00", plain(result.getResultValue()));
            assertNull(result.getUnitPrice());
            assertEquals(3, result.getSteps().size());
            assertEquals("分母为零，这个比率算不出来", result.getDisclosures().get("unit_price_skipped"));
        }

        @Test
        @DisplayName("冻结参数上的取值依据原样带进披露")
        void theFrozenBasisIsCarriedIntoDisclosures() {
            CalcResult result = income().calculate(ctx(
                    params(num("capitalization_rate", "0.06",
                                    QlzgParamSourceTypeEnum.GOVERNMENT.getType(),
                                    "《某市房地产估价参数表（2025）》第 3 条"),
                            num("vacancy_rate", "0.05"), num("operating_expense_ratio", "0.30")),
                    attrs("annual_potential_income", "120000", "building_area", "120.00"),
                    null, List.of()));
            assertEquals("《某市房地产估价参数表（2025）》第 3 条",
                    result.getDisclosures().get("capitalization_rate_basis"));
            assertEquals("1330000.00", plain(result.getResultValue()));
        }

        @Test
        @DisplayName("🔴 不声明 DISCOUNT_RATE_BUILDER，也不要求案例集")
        void incomeDoesNotDeclareADiscountRateBuilder() {
            // 🔴 资本化率与折现率不是一回事：前者含了「收益永续且无增长」这个假设。
            //    混用会让一个 6% 的资本化率被当成 6% 的折现率，
            //    而两者在 30 年收益期上的结果差一倍以上。
            //    报酬资本化（DCF）归 I17 的 CashFlowEngine，届时按 switches 分流，
            //    而不是给本方法加一个折现率算子
            IncomeApproachMethod method = income();
            assertEquals(List.of(QlzgOperatorEnum.RATIO_CALCULATOR.getCode()), method.requiredOperators());
            assertFalse(method.requiredOperators()
                    .contains(QlzgOperatorEnum.DISCOUNT_RATE_BUILDER.getCode()));
            assertFalse(method.requiresCaseSet());
        }

        @Test
        @DisplayName("属性值是 Double 时不炸出一长串二进制近似值")
        void aDoubleAttrDoesNotExplodeIntoBinaryNoise() {
            // 🔴 CalcContext#attrNum 刻意走 new BigDecimal(number.toString())，
            //    不是 new BigDecimal(double)：后者会把 120000.5 展开成
            //    120000.50000000000000000000000000000000000000000000000000000000 那一长串。
            //    两次跑虽然仍然相同（所以 D5 抓不到它），但报告上会印出那一串
            CalcResult result = income().calculate(ctx(incomeParams(),
                    attrs("annual_potential_income", 120000.5d, "building_area", "120.00"),
                    null, List.of()));
            assertTrue(result.getFormulaText().contains("120000.5 元"));
            assertFalse(result.getFormulaText().contains("00000000000000000000"));
            // 手算：120000.5 × 0.95 × 0.70 / 0.06 = 1330005.5416666… → 两位 1330005.54
            assertEquals("1330005.54", plain(result.getResultValue()));
        }
    }

    @Nested
    @DisplayName("成本法（建筑物部分）")
    class Cost {

        @Test
        @DisplayName("年限法端到端：重置成本总额 → 成新率 → 评估值")
        void yearMethodEndToEnd() {
            // 手算：3000 × 120 = 360000；1 − 26/50 = 0.48；× 360000 = 172800；÷ 120 = 1440
            CalcResult result = cost().calculate(ctx(
                    params(num("replacement_cost", "3000"),
                            str("condition_rate_method", "YEAR"),
                            num("economic_life", "50")),
                    attrs("building_area", "120.00", "built_year", "2000"),
                    BASE_DATE, List.of()));

            assertEquals("172800.00", plain(result.getResultValue()));
            assertEquals("1440.00000000", plain(result.getUnitPrice()));
            assertEquals(3, result.getSteps().size());
            assertEquals("building_replacement_cost", result.getSteps().get(0).code());
            assertEquals("360000.00000000", plain(result.getSteps().get(0).output()));
            assertEquals("condition_rate", result.getSteps().get(1).code());
            assertEquals("成新率（年限法）", result.getSteps().get(1).label());
            assertEquals("0.4800", plain(result.getSteps().get(1).output()));
            assertEquals("result_value", result.getSteps().get(2).code());
            assertTrue(result.getSteps().get(2).formulaText().contains("（不含土地）"));

            // 🔴 land_excluded 恒非空：本方法算出来的是【建筑物】价值，
            //    而它被当作评估值落库。少一块但说清楚少了一块，
            //    比多一块但说不清那一块怎么来的安全得多
            assertTrue(String.valueOf(result.getDisclosures().get("land_excluded")).contains("不含土地"));
            assertEquals("YEAR", result.getDisclosures().get("condition_rate_method"));
            assertEquals("年限法", result.getDisclosures().get("condition_rate_method_description"));
            assertEquals("（未提供依据）", result.getDisclosures().get("replacement_cost_basis"));
        }

        @Test
        @DisplayName("年限法没有基准日 → 报出 base_date 那一句")
        void yearMethodWithoutBaseDateNamesIt() {
            assertRejected(() -> cost().calculate(ctx(
                            params(num("replacement_cost", "3000"),
                                    str("condition_rate_method", "YEAR"),
                                    num("economic_life", "50")),
                            attrs("building_area", "120.00", "built_year", "2000"),
                            null, List.of())),
                    CALCULATION_INPUT_REQUIRED,
                    "base_date（项目没有评估基准日，年限法算不出已使用年限）");
        }

        @Test
        @DisplayName("🔴 观察法不要求填经济寿命——动态必需输入不写进静态声明")
        void observeMethodDoesNotAskForEconomicLife() {
            // 🔴 静态声明全部三档的输入的话，选了观察法的评估师会被要求去填经济寿命，
            //    而他不填是对的
            CalcResult result = cost().calculate(ctx(
                    params(num("replacement_cost", "2500"), str("condition_rate_method", "OBSERVE")),
                    attrs("building_area", "80.00", "observed_condition_rate", "0.65"),
                    null, List.of()));
            // 手算：2500 × 80 = 200000；× 0.65 = 130000；÷ 80 = 1625
            assertEquals("130000.00", plain(result.getResultValue()));
            assertEquals("1625.00000000", plain(result.getUnitPrice()));
            assertEquals("成新率（观察法）", result.getSteps().get(1).label());
        }

        @Test
        @DisplayName("观察法缺 observed_condition_rate → 方法名里带着档位")
        void observeMethodWithoutTheRateIsRejected() {
            assertRejected(() -> cost().calculate(ctx(
                            params(num("replacement_cost", "2500"), str("condition_rate_method", "OBSERVE")),
                            attrs("building_area", "80.00"), null, List.of())),
                    CALCULATION_INPUT_REQUIRED,
                    "测算「成本法（观察法）」缺少必需输入：observed_condition_rate");
        }

        @Test
        @DisplayName("🔴 修复费用法的分母是重置成本总额")
        void restorationCostMethodEndToEnd() {
            // 手算：3000 × 120 = 360000；1 − 90000/360000 = 0.75；× 360000 = 270000
            // 🔴 用单价 3000 当分母的话 raw = 1 − 30 = −29，夹到 0，
            //    于是评估值变成 0.00 —— 一个看着不荒谬、实际把整栋楼估成零的数
            CalcResult result = cost().calculate(ctx(
                    params(num("replacement_cost", "3000"),
                            str("condition_rate_method", "RESTORATION_COST")),
                    attrs("building_area", "120.00", "restoration_cost", "90000"),
                    null, List.of()));
            assertEquals("270000.00", plain(result.getResultValue()));
            assertEquals("0.7500", plain(result.getSteps().get(1).output()));
            assertTrue(result.getSteps().get(1).formulaText()
                    .contains("重置成本总额 360000.00000000 元"));
            assertEquals("修复费用法", result.getDisclosures().get("condition_rate_method_description"));
        }

        @Test
        @DisplayName("成新率方法码不认识 → 把三个合法值列出来")
        void anUnknownRateMethodIsRejectedWithTheThreeOptions() {
            assertRejected(() -> cost().calculate(ctx(
                            params(num("replacement_cost", "3000"),
                                    str("condition_rate_method", "DEPRECIATION")),
                            attrs("building_area", "120.00"), null, List.of())),
                    CALCULATION_INPUT_REQUIRED,
                    "已填「DEPRECIATION」，但它不是年限法 / 观察法 / 修复费用法之一");
        }

        @Test
        @DisplayName("静态声明只有两个参数键 + 一个属性键")
        void staticDeclarationsStaySmall() {
            CostMethod method = cost();
            assertEquals(List.of("replacement_cost", "condition_rate_method"), method.requiredParamKeys());
            // 🔴 LinkedHashSet 而不是 Set.of：缺件清单的顺序会进用户可见的错误文案，
            //    而 ImmutableCollections 的遍历顺序带一个每 JVM 随机的 SALT
            assertEquals(List.of("building_area"), List.copyOf(method.requiredSubjectAttrs()));
            assertEquals(List.of(QlzgOperatorEnum.COST_BASIS_RESOLVER.getCode()), method.requiredOperators());
            assertFalse(method.requiresCaseSet());
        }
    }

    @Nested
    @DisplayName("市场比较法")
    class Market {

        @Test
        @DisplayName("两条案例：还原价优先，逐条走五步修正链，再取算术平均")
        void restoredPriceWinsAndTheChainIsAppliedPerCase() {
            // 手算：
            //   案例 11 成交价 1500000 / 100 = 15000；× 1.00 × 1.02 × 0.98 = 14994
            //   案例 12 还原价 1800000 / 100 = 18000；× 1.00 × 1.02 × 0.98 = 17992.8
            //   平均 = (14994 + 17992.8) / 2 = 16493.4；× 建筑面积 120 = 1979208
            CalcResult result = market().calculate(ctx(chainParams(),
                    attrs("building_area", "120.00", "area_type", "BUILDING"), BASE_DATE,
                    List.of(scored(11L, 1, caseRow("1500000", null, "100")),
                            scored(12L, 2, caseRow("2000000", "1800000", "100")))));

            assertEquals("1979208.00", plain(result.getResultValue()));
            assertEquals("16493.40000000", plain(result.getUnitPrice()));
            assertEquals(4, result.getSteps().size());
            assertEquals("case_11", result.getSteps().get(0).code());
            assertEquals("14994.00000000", plain(result.getSteps().get(0).output()));
            assertEquals("case_12", result.getSteps().get(1).code());
            assertEquals("17992.80000000", plain(result.getSteps().get(1).output()));
            assertEquals("unit_price_average", result.getSteps().get(2).code());
            assertEquals("result_value", result.getSteps().get(3).code());

            // 🔴 口径归一：第二条用的是【还原价】1800000 而不是成交价 2000000，
            //    而这件事必须在算式文本里看得出来
            assertTrue(result.getSteps().get(0).formulaText().contains("单价 = 成交价 / 建筑面积"));
            assertTrue(result.getSteps().get(1).formulaText().contains("单价 = 还原价 / 建筑面积"));

            assertEquals("ARITHMETIC_MEAN", result.getDisclosures().get("average_kind"));
            assertTrue(String.valueOf(result.getDisclosures().get("average_reason"))
                    .contains("不按打分加权"));
            assertEquals("BUILDING", result.getDisclosures().get("area_type"));
            assertEquals("建筑面积", result.getDisclosures().get("unit_price_basis"));
            assertFalse(result.getDisclosures().containsKey("area_type_mismatch"));
            assertFalse(result.getDisclosures().containsKey("unusable_cases"));
        }

        @Test
        @DisplayName("🔴 参照件的三条实例：逐案系数各走一套链，三个比准价格互不相同，总价 135.55 万元")
        void perCaseCoefficientsReproduceTheReferenceWorkbook() {
            CalcResult result = market().calculate(ctx(params(referencePerCaseParams()),
                    attrs("building_area", "137.68", "area_type", "BUILDING"),
                    BASE_DATE, referenceCases()));

            // 手算（每步系数 scale 4；链内每步之后 setScale(8)，连乘积独立累乘不经这些中间舍入）：
            //   案例 1：10895 × 0.9709 × 0.9615 = 10170.70421325，连乘积 0.93352035
            //   案例 2：9580  × 0.9901 × 0.9615 = 9119.97941700，连乘积 0.95198115
            //   案例 3：9939  × 1.0204 × 1.0101 = 10244.18733156，连乘积 1.03070604
            // 🔴 断言必须落在【逐案】这一层，不能只断言总价 —— 变异验证 M1 实测：
            //    把 coefficientOf 改成无条件取代表值（0.9938 / 0.9777）之后，
            //    案例 1 偏高 4.08%（10170.70421325 → 10585.99884270）、
            //    案例 2 偏高 2.06%、案例 3 反而【偏低】5.73%（不是同向偏移，所以平均值会互相抵），
            //    于是总价只从 135.55 万元变成 135.62 万元 —— 差 758.85 元、0.056%。
            //    也就是说【只看总价看不出这件事】：那 700 元在报告上读作取整口径不同，
            //    而「三个案例共用一套系数」全程 200、无异常、无日志。
            //    这三个数是要归档 30 年的（风险表第 3 条）
            assertEquals("10170.70421325", plain(result.getSteps().get(0).output()));
            assertEquals("9119.97941700", plain(result.getSteps().get(1).output()));
            assertEquals("10244.18733156", plain(result.getSteps().get(2).output()));

            // 连乘积进算式文本，也就是进 qlzg_provenance.formula_text：
            // 「你重算一遍给我看」靠的是这句话，不是那个数
            assertTrue(result.getSteps().get(0).formulaText().contains("修正链连乘积 = 0.93352035"),
                    result.getSteps().get(0).formulaText());
            assertTrue(result.getSteps().get(1).formulaText().contains("修正链连乘积 = 0.95198115"),
                    result.getSteps().get(1).formulaText());
            assertTrue(result.getSteps().get(2).formulaText().contains("修正链连乘积 = 1.03070604"),
                    result.getSteps().get(2).formulaText());

            // (10170.70421325 + 9119.97941700 + 10244.18733156) / 3
            assertEquals("9844.95698727", plain(result.getUnitPrice()));
            // × 建筑面积 137.68，RESULT_SCALE = 2，单位是【元】不是万元
            assertEquals("1355453.68", plain(result.getResultValue()));
            // 🔴 与参照件对齐的口径是【万元 2 位】：xlsx F112 = ROUND(F110*F111/10000, 2) = 135.55。
            //    单价那一层我们与工作簿差 0.13～0.36 元/㎡（F108 = 10170.8364451083），
            //    因为工作簿的 100/103 不舍入（0.970873786…）而我们按 RATE_SCALE = 4 存 0.9709；
            //    区位偏正、实物偏负，两者部分抵消。到万元 2 位这一层完全一致 ——
            //    也就是客户纸上看到的那个数一致。⚠️ 别把这个差当成 BUG 去「统一精度」
            assertEquals("135.55", plain(QlzgCalcNumbers.scale(
                    result.getResultValue().divide(new BigDecimal("10000")), 2)));

            // 披露里说清每一步用的是逐案系数还是标量：因素表按 PER_CASE_FACTOR 出三列
            assertEquals("PER_CASE_FACTOR", coefficientKinds(result).get("adj_location"));
            assertEquals("PER_CASE_FACTOR", coefficientKinds(result).get("adj_physical"));
        }

        @Test
        @DisplayName("🔴 FACTOR_DERIVED 缺任何一个案例的系数 → 一次报全所有缺口，绝不静默回落到代表值")
        void aFactorDerivedParamMissingAnyCaseIsRejectedWithEveryGapNamed() {
            // 区位缺名次 2、实物缺名次 1 与 3。三个缺口必须在【一条】文案里全出现：
            // 报一个改一个的话，评估师要跑三次才知道差多少，而每一次都以为快好了
            // 🔴 变异验证 M2 实测：把 calculate 里那道前置校验注释掉之后，本条报
            //    「nothing was thrown」—— 算式照跑，出的正是上一条注释里那三个偏 2%～6% 的比准价格。
            //    本条与上一条守的是【两层】：这一层拦「该有明细却没录」，上一层拦「有明细却没用上」
            Map<String, FrozenParam> withGaps = params(
                    numPerCase("adj_transaction", "1.0000", 1, "1.0000", 2, "1.0000", 3, "1.0000"),
                    numPerCase("adj_market_time", "1.0000", 1, "1.0000", 2, "1.0000", 3, "1.0000"),
                    numPerCase("adj_location", "0.9938", 1, "0.9709", 3, "1.0204"),
                    numPerCase("adj_physical", "0.9777", 2, "0.9615"),
                    numPerCase("adj_equity", "1.0000", 1, "1.0000", 2, "1.0000", 3, "1.0000"));

            assertRejected(() -> market().calculate(ctx(withGaps,
                            attrs("building_area", "137.68", "area_type", "BUILDING"),
                            BASE_DATE, referenceCases())),
                    CALCULATION_CASE_COEFFICIENT_MISSING,
                    "区位修正（adj_location）缺案例名次 2",
                    "实物修正（adj_physical）缺案例名次 1、3");
        }

        @Test
        @DisplayName("非 FACTOR_DERIVED 的五步系数照旧回落到标量：三个案例共用同一套链")
        void aScalarChainParamStillAppliesOneChainToEveryCase() {
            // 🔴 这是上一条的【反向】钉子：loud 回退的判据挂在 source_type 上，
            //    不挂在「json 有没有值」这个数据形状上。收益法 / 成本法、
            //    以及存量 11 行冒烟参数都走这一支 —— 它们没有逐案系数是【合法】的，
            //    抛异常会把今天能跑的测算全部弄坏
            CalcResult result = market().calculate(ctx(chainParams(),
                    attrs("building_area", "137.68", "area_type", "BUILDING"),
                    BASE_DATE, referenceCases()));

            // 连乘积 1.00 × 1.02 × 0.98 × 1.00 × 1.00 = 0.9996，三条案例逐字相同
            for (int i = 0; i < 3; i++) {
                assertTrue(result.getSteps().get(i).formulaText().contains("修正链连乘积 = 0.99960000"),
                        result.getSteps().get(i).formulaText());
            }
            assertEquals("10890.64200000", plain(result.getSteps().get(0).output()));
            assertEquals("SCALAR", coefficientKinds(result).get("adj_location"));
            assertEquals("SCALAR", coefficientKinds(result).get("adj_physical"));
        }

        @Test
        @DisplayName("单价口径不是建筑面积 → 披露，但不做换算")
        void areaTypeMismatchIsDisclosedButNotConverted() {
            // 🔴 没有 usable_area_ratio 的可靠来源，而一个错的换算比不换算更坏
            CalcResult result = market().calculate(ctx(chainParams(),
                    attrs("building_area", "120.00", "area_type", "USABLE"), BASE_DATE,
                    List.of(scored(11L, 1, caseRow("1500000", null, "100")))));
            assertEquals("USABLE", result.getDisclosures().get("area_type"));
            assertEquals("建筑面积", result.getDisclosures().get("unit_price_basis"));
            assertTrue(String.valueOf(result.getDisclosures().get("area_type_mismatch"))
                    .contains("两者不可比"));
            assertEquals("1799280.00", plain(result.getResultValue()));
        }

        @Test
        @DisplayName("算不出单价的案例被跳过并留痕，平均只在能用的那几条上取")
        void anUnusableCaseIsSkippedAndDisclosed() {
            // 🔴 R48 数的是 selected=1 的行数（2），而算式实际只用了 1 条。
            //    不留痕的话「报告里有 2 条可比案例」与「算式里只有 1 条」
            //    这个矛盾要到质询现场才被发现
            CalcResult result = market().calculate(ctx(chainParams(),
                    attrs("building_area", "120.00", "area_type", "BUILDING"), BASE_DATE,
                    List.of(scored(11L, 1, caseRow("1500000", null, "100")),
                            scored(13L, 2, caseRow("1600000", null, null)))));
            assertEquals("14994.00000000", plain(result.getUnitPrice()));
            assertEquals("1799280.00", plain(result.getResultValue()));
            assertEquals(3, result.getSteps().size());

            List<?> unusable = (List<?>) result.getDisclosures().get("unusable_cases");
            assertNotNull(unusable);
            assertEquals(1, unusable.size());
            assertTrue(unusable.get(0).toString().contains("案例 #13"));
            assertTrue(unusable.get(0).toString().contains("分母缺失"));
        }

        @Test
        @DisplayName("终选的案例一条都用不了 → 专属错误码，不是「缺少必需输入」")
        void allCasesUnusableIsItsOwnErrorCode() {
            // 🔴 与 CALCULATION_CASE_REQUIRED（一条都没终选，装配期拦）分开：
            //    参数缺了去参数确认闸补，案例不可用要去召回面板重选，
            //    两条处置路径在界面上是两个不同的入口
            // 🔴 后四个断言钉的是【每条案例各自的原因必须到达用户】。
            //    模板曾经只有两个 {} 而调用点给了三个实参，StrUtil.format
            //    把多出来的那个直接丢掉 —— 得到「终选的 市场比较法 条…：2。」，
            //    条数与原因错位、原因整个消失，全程不抛异常不写日志。
            //    见 ErrorCodeConstants:688 与 QlzgErrorCodeArityGuardTest
            assertRejected(() -> market().calculate(ctx(chainParams(),
                            attrs("building_area", "120.00", "area_type", "BUILDING"), BASE_DATE,
                            List.of(scored(13L, 1, caseRow("1600000", null, null)),
                                    scored(14L, 2, caseRow(null, null, "100"))))),
                    CALCULATION_CASE_UNUSABLE,
                    "方法「市场比较法」",
                    "终选的 2 条可比案例全部无法用于测算",
                    "案例 #13：分母缺失",
                    "案例 #14：分子缺失");
        }

        @Test
        @DisplayName("建筑面积填了 0 → 数据错误，措辞与「缺件」不同")
        void zeroBuildingAreaIsADataErrorNotAMissingInput() {
            // 🔴 与 missingInputs 那一支分开报：缺件的提示会把用户
            //    送去标的属性页填一个已经有了的框
            assertRejected(() -> market().calculate(ctx(chainParams(),
                            attrs("building_area", "0", "area_type", "BUILDING"), BASE_DATE,
                            List.of(scored(11L, 1, caseRow("1500000", null, "100"))))),
                    CALCULATION_INPUT_REQUIRED, "但建筑面积必须大于 0");
        }

        @Test
        @DisplayName("少一个修正系数 → 报缺件，不会走到修正链里抛 IAE")
        void aMissingChainCoefficientIsReportedAsAMissingInput() {
            // 🔴 五个 adj_* 全在 requiredParamKeys 里，所以缺一个先被 missingInputs 拦下。
            //    走到修正链里的「系数为空」那个 IllegalArgumentException
            //    是【代码缺陷】的形状，不该由用户触发
            Map<String, FrozenParam> incomplete = chainParams();
            incomplete.remove("adj_location");
            assertRejected(() -> market().calculate(ctx(incomplete,
                            attrs("building_area", "120.00", "area_type", "BUILDING"), BASE_DATE,
                            List.of(scored(11L, 1, caseRow("1500000", null, "100"))))),
                    CALCULATION_INPUT_REQUIRED, "缺少必需输入：adj_location");
        }

        @Test
        @DisplayName("五个修正系数按《房地产估价规范》的次序声明，且不读 chain_step")
        void requiredParamKeysAreTheFiveChainStepsInOrder() {
            // 🔴 顺序硬编码在方法里是刻意的：让算式去读品类的 chain_step 的话，
            //    机构改一次配置就能改一次算式，而 engine_version 不会跟着升 ——
            //    §11.4.2 第 4 条「算法一改就升版本」就被一条数据改动绕过了
            MarketComparisonMethod method = market();
            assertEquals(List.of("adj_transaction", "adj_market_time", "adj_location",
                    "adj_physical", "adj_equity"), method.requiredParamKeys());
            assertEquals(List.of("building_area", "area_type"),
                    List.copyOf(method.requiredSubjectAttrs()));
            assertEquals(List.of(QlzgOperatorEnum.COMPARABLE_SELECTOR.getCode(),
                            QlzgOperatorEnum.RATIO_CALCULATOR.getCode(),
                            QlzgOperatorEnum.ADJUSTMENT_CHAIN.getCode()),
                    method.requiredOperators());
            assertTrue(method.requiresCaseSet());
        }
    }

    @Nested
    @DisplayName("假设开发法（静态法）")
    class Development {

        @Test
        @DisplayName("五步算式：开发完成后的价值 − 开发成本 − 销售税费 − 开发利润")
        void staticMethod() {
            // 手算：开发成本 3000 × 120 = 360000；税费 5000000 × 0.05 = 250000；
            //       利润 5000000 × 0.15 = 750000；5000000 − 三者 = 3640000；÷ 120 = 30333.33…
            CalcResult result = development().calculate(ctx(developmentParams("3000"),
                    attrs("developed_value", "5000000", "building_area", "120.00"),
                    BASE_DATE, List.of()));

            assertEquals("3640000.00", plain(result.getResultValue()));
            assertEquals("30333.33333333", plain(result.getUnitPrice()));
            assertEquals(5, result.getSteps().size());
            assertEquals("developed_value", result.getSteps().get(0).code());
            assertEquals("5000000", plain(result.getSteps().get(0).output()));
            assertEquals("development_cost", result.getSteps().get(1).code());
            assertEquals("360000.00000000", plain(result.getSteps().get(1).output()));
            assertEquals("tax_and_fee", result.getSteps().get(2).code());
            assertEquals("250000.00000000", plain(result.getSteps().get(2).output()));
            assertEquals("development_profit", result.getSteps().get(3).code());
            assertEquals("750000.00000000", plain(result.getSteps().get(3).output()));
            assertEquals("result_value", result.getSteps().get(4).code());

            assertEquals("STATIC", result.getDisclosures().get("development_kind"));
            assertNotNull(result.getDisclosures().get("development_kind_note"));
            assertNotNull(result.getDisclosures().get("investment_interest_excluded"));
            // 🔴 土地取得成本是本式的【结果】不是【输入】，扣一次就重复了
            assertTrue(String.valueOf(result.getDisclosures().get("land_excluded"))
                    .contains("不含土地取得成本"));
            assertFalse(result.getDisclosures().containsKey("negative_value"));
        }

        @Test
        @DisplayName("🔴 结果为负时不夹到 0，并说明它意味着「不值得开发」")
        void aNegativeResultIsNotClampedToZero() {
            // 手算：开发成本 10000 × 120 = 1200000；税费 50000；利润 150000；
            //       1000000 − 1200000 − 50000 − 150000 = −400000
            // 🔴 夹到 0 会把「按当前规划不值得开发」变成「这个标的不值钱」，
            //    前者要委托方改规划或退地，后者要他降价卖 —— 决策意义完全不同
            CalcResult result = development().calculate(ctx(developmentParams("10000"),
                    attrs("developed_value", "1000000", "building_area", "120.00"),
                    BASE_DATE, List.of()));
            assertEquals("-400000.00", plain(result.getResultValue()));
            assertEquals("-3333.33333333", plain(result.getUnitPrice()));
            assertTrue(String.valueOf(result.getDisclosures().get("negative_value"))
                    .contains("不值得开发"));
            assertTrue(String.valueOf(result.getDisclosures().get("negative_value"))
                    .contains("本方法不把它夹到 0"));
        }

        @Test
        @DisplayName("🔴 成新率恒取 1.0，标的上填的 observed_condition_rate 读都不读")
        void theConditionRateIsAlwaysOne() {
            // 🔴 让评估师填成新率的话他会填标的【当前】的（例如 0.6），
            //    那会把一栋待建的楼按六成新计价：开发成本被低估、评估值被高估，
            //    而报告上看不出任何异常。这个 1.0 不是偷来的默认值，
            //    它是本方法的前提假设，所以它进 disclosures
            CalcResult result = development().calculate(ctx(developmentParams("3000"),
                    attrs("developed_value", "5000000", "building_area", "120.00",
                            "observed_condition_rate", "0.6"),
                    BASE_DATE, List.of()));
            assertEquals("360000.00000000", plain(result.getSteps().get(1).output()));
            assertEquals("3640000.00", plain(result.getResultValue()));
            assertTrue(String.valueOf(result.getDisclosures().get("condition_rate_assumption"))
                    .contains("成新率 1.0"));
        }

        @Test
        @DisplayName("缺件清单按声明顺序")
        void missingInputsAreListed() {
            assertRejected(() -> development().calculate(ctx(params(), attrs(), BASE_DATE, List.of())),
                    CALCULATION_INPUT_REQUIRED,
                    "replacement_cost、development_tax_fee_rate、development_profit_rate"
                            + "、developed_value、building_area");
        }

        @Test
        @DisplayName("不声明现金流引擎，也不要求案例集")
        void noCashFlowEngineInTheStaticBranch() {
            HypotheticalDevelopmentMethod method = development();
            assertEquals(List.of(QlzgOperatorEnum.RATIO_CALCULATOR.getCode(),
                            QlzgOperatorEnum.COST_BASIS_RESOLVER.getCode()),
                    method.requiredOperators());
            assertFalse(method.requiredOperators()
                    .contains(QlzgOperatorEnum.CASH_FLOW_ENGINE.getCode()));
            assertFalse(method.requiresCaseSet());
        }
    }

    // ========== 方法实例 ==========

    private IncomeApproachMethod income() {
        IncomeApproachMethod method = new IncomeApproachMethod();
        ReflectionTestUtils.setField(method, "unitPriceRatioCalculator", ratioCalculator);
        return method;
    }

    private CostMethod cost() {
        CostMethod method = new CostMethod();
        ReflectionTestUtils.setField(method, "buildingCostBasisResolver", costBasisResolver);
        return method;
    }

    private MarketComparisonMethod market() {
        MarketComparisonMethod method = new MarketComparisonMethod();
        ReflectionTestUtils.setField(method, "unitPriceRatioCalculator", ratioCalculator);
        ReflectionTestUtils.setField(method, "realEstateAdjustmentChain", adjustmentChain);
        return method;
    }

    private HypotheticalDevelopmentMethod development() {
        HypotheticalDevelopmentMethod method = new HypotheticalDevelopmentMethod();
        ReflectionTestUtils.setField(method, "unitPriceRatioCalculator", ratioCalculator);
        ReflectionTestUtils.setField(method, "buildingCostBasisResolver", costBasisResolver);
        return method;
    }

    // ========== 夹具 ==========

    private CalcContext ctx(Map<String, FrozenParam> params, Map<String, Object> attrs,
                            LocalDate baseDate, List<ScoredCase> caseSet) {
        return CalcContext.builder()
                .calculationId(77001L)
                .subjectId(9001L)
                .subjectName("某小区 3 幢 1 单元 501 室")
                .projectId(8001L)
                .categoryCode(CATEGORY)
                .baseDate(baseDate)
                .subjectAttrs(attrs)
                .params(params)
                .caseSet(caseSet)
                .switches(CalcContext.newOrderedMap())
                .engineVersion(QlzgCalcNumbers.ENGINE_VERSION)
                .build();
    }

    /** 🔴 {@code LinkedHashMap}：键序会进缺件清单，也就是进用户可见的错误文案 */
    private static Map<String, FrozenParam> params(FrozenParam... items) {
        Map<String, FrozenParam> map = new LinkedHashMap<>();
        for (FrozenParam item : items) {
            map.put(item.paramKey(), item);
        }
        return map;
    }

    private static Map<String, Object> attrs(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static FrozenParam num(String key, String value) {
        return num(key, value, QlzgParamSourceTypeEnum.ORG_INTERNAL.getType(), null);
    }

    /**
     * 🔴 {@code snapshotId} 一律给 {@code null}：它<b>不许</b>参与指纹（自增编号），
     * 而四个方法压根不读它。给一个真编号会让「同一个数换一个快照 id」
     * 看起来像是需要覆盖的场景，实际不是
     */
    private static FrozenParam num(String key, String value, String sourceType, String basis) {
        return new FrozenParam(null, key, new BigDecimal(value), null, null, sourceType, basis, null, null);
    }

    private static FrozenParam str(String key, String value) {
        return new FrozenParam(null, key, null, value, null,
                QlzgParamSourceTypeEnum.ORG_INTERNAL.getType(), null, null, null);
    }

    /**
     * 🔴 一个<b>逐案</b>系数参数：{@code numValue} 是代表值（各案例的算术平均），
     * {@code jsonValue} 是「案例名次 → 该案例的系数」
     *
     * <p>来源类型固定 {@code FACTOR_DERIVED} —— 那不是装饰：
     * {@code MarketComparisonMethod#requirePerCaseCoefficients} 只对这个来源
     * 要求「每个案例都必须有系数」，换成别的来源就会静默回落到代表值。
     *
     * @param perCaseSortsThenValues 成对给出，{@code {1, "0.9709", 2, "0.9901"}}
     */
    private static FrozenParam numPerCase(String key, String representative,
                                          Object... perCaseSortsThenValues) {
        Map<Integer, BigDecimal> json = new LinkedHashMap<>();
        for (int i = 0; i < perCaseSortsThenValues.length; i += 2) {
            json.put((Integer) perCaseSortsThenValues[i],
                    new BigDecimal((String) perCaseSortsThenValues[i + 1]));
        }
        return new FrozenParam(null, key, new BigDecimal(representative), null, json,
                QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType(), null, null, null);
    }

    private static Map<String, FrozenParam> incomeParams() {
        return params(num("capitalization_rate", "0.06"),
                num("vacancy_rate", "0.05"),
                num("operating_expense_ratio", "0.30"));
    }

    /** 换掉收益法的某一个参数，其余照旧（避免每个用例重抄三行） */
    private static Map<String, FrozenParam> incomeParamsWith(String key, FrozenParam replacement) {
        Map<String, FrozenParam> map = incomeParams();
        map.put(key, replacement);
        return map;
    }

    private static Map<String, FrozenParam> developmentParams(String replacementCost) {
        return params(num("replacement_cost", replacementCost),
                num("development_tax_fee_rate", "0.05"),
                num("development_profit_rate", "0.15"));
    }

    /**
     * 五步修正链的<b>标量</b>形态：1.00 → 1.02 → 0.98 → 1.00 → 1.00，连乘积 0.9996
     *
     * <p>{@code source_type = ORG_INTERNAL}，所以 {@code MarketComparisonMethod} 把同一套系数
     * 套给每一个案例（合法回落）。要测<b>逐案</b>系数用 {@link #referencePerCaseParams()}
     */
    private static Map<String, FrozenParam> chainParams() {
        return params(num("adj_transaction", "1.00"),
                num("adj_market_time", "1.02"),
                num("adj_location", "0.98"),
                num("adj_physical", "1.00"),
                num("adj_equity", "1.00"));
    }

    /**
     * 三个案例的<b>逐案</b>系数，逐字来自参照件 {@code C:\tmp\xlsx_dump.txt}
     *
     * <p>参照件的类别合计是 区位 103 / 101 / 98、实物 104 / 104 / 99，
     * 系数 = {@code 100 ÷ C_k}（{@code QlzgFactorAggregator}，scale 4）：
     * 区位 0.9709 / 0.9901 / 1.0204，实物 0.9615 / 0.9615 / 1.0101。
     * 交易情况、市场状况、权益状况三项在参照件里三个案例都是 100 → 系数 1.0000。
     *
     * <p>🔴 {@code numValue}（代表值 = 算术平均、scale 4）<b>不参与</b>算式，
     * 它是给参数确认页与 R34 的 expr 看的；参与算式的是 json 里那三格。
     * 而 {@code canonicalValue()} 会把 json 一起并进指纹（纠正 6）——
     * 于是「改一个案例的系数而平均值不变」也能被 D5 判据①看见
     */
    private static FrozenParam[] referencePerCaseParams() {
        return new FrozenParam[]{
                numPerCase("adj_transaction", "1.0000", 1, "1.0000", 2, "1.0000", 3, "1.0000"),
                numPerCase("adj_market_time", "1.0000", 1, "1.0000", 2, "1.0000", 3, "1.0000"),
                numPerCase("adj_location", "0.9938", 1, "0.9709", 2, "0.9901", 3, "1.0204"),
                numPerCase("adj_physical", "0.9777", 1, "0.9615", 2, "0.9615", 3, "1.0101"),
                numPerCase("adj_equity", "1.0000", 1, "1.0000", 2, "1.0000", 3, "1.0000")};
    }

    /**
     * 参照件的三条可比实例，单价分别是 10895 / 9580 / 9939 元/㎡，且<b>整除</b>
     *
     * <p>面积与总价是照参照件的单价反推的（1500023.60 / 137.68 = 10895 恰好整除），
     * 于是三个单价在第 8 位小数上没有舍入尾数 ——
     * 断言里的每一个数字都能拿笔算复核，而不必先跑一遍代码去「看看它输出什么」
     */
    private static List<ScoredCase> referenceCases() {
        return List.of(
                scored(901L, 1, caseRow("1500023.60", null, "137.68")),
                scored(902L, 2, caseRow("1180064.40", null, "123.18")),
                scored(903L, 3, caseRow("1220012.25", null, "122.75")));
    }

    /** 披露里「每一步用的是逐案系数还是标量」，见 {@code discloseCoefficientKind} */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> coefficientKinds(CalcResult result) {
        return (Map<String, Object>) result.getDisclosures().get("coefficient_kind");
    }

    private static ScoredCase scored(Long caseId, Integer sort, QlzgCaseDO row) {
        return new ScoredCase(null, caseId, sort, new BigDecimal("88.0"),
                new LinkedHashMap<>(), List.of(1, 2, 3), 151L, row);
    }

    private static QlzgCaseDO caseRow(String transactionPrice, String realPriceRestored,
                                      String buildingArea) {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setTransactionPrice(transactionPrice == null ? null : new BigDecimal(transactionPrice));
        row.setRealPriceRestored(realPriceRestored == null ? null : new BigDecimal(realPriceRestored));
        row.setBuildingArea(buildingArea == null ? null : new BigDecimal(buildingArea));
        row.setTransactionDate(LocalDate.of(2025, 6, 1));
        return row;
    }

    /**
     * 🔴 不用 {@code assertServiceException}：它比的是<b>整条</b>格式化后的文案，
     * 而 qlzg 的错误文案刻意写得很长（一句话里带着处置建议），
     * 于是改一个标点就红一片。本仓的既定做法是「错误码相等 + 文案含关键句」
     */
    private static void assertRejected(Runnable action, ErrorCode errorCode, String... messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "（" + errorCode.getMsg() + "），实际文案：" + ex.getMessage());
        assertNotNull(ex.getMessage());
        for (String fragment : messageContains) {
            assertTrue(ex.getMessage().contains(fragment),
                    "文案里应含「" + fragment + "」，实际是：" + ex.getMessage());
        }
    }

}
