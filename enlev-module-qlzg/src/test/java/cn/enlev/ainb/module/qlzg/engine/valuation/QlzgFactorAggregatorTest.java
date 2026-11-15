package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.engine.valuation.QlzgFactorAggregator.NO_DIFFERENCE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_AGGREGATE_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgFactorAggregator} 的<b>算式</b>单元测试
 *
 * <h3>🔴 期望值一律是<b>手算</b>出来的字面量，且每一个都能追到参照件的单元格</h3>
 * 抄输出的测试恒绿，改坏了也绿。本类的每一个断言都写明它来自
 * {@code 住宅测算表.xlsx} 的哪一格：
 * <ul>
 *   <li>{@code F65 = SUM(G50:G64) - (COUNT(G50:G64)-1) * 100} = <b>103</b> —— 类别合计；</li>
 *   <li>{@code F106 = 100/F65} = <b>0.970873786407767</b> —— 修正系数（未舍入）。</li>
 * </ul>
 * 落到 {@code scale = 4}（住宅品类 {@code param_schema} 里 {@code adj_location} 声明的精度）
 * 就是 <b>0.9709</b>。
 *
 * <h3>🔴 本类最重要的一条是 {@code directionIsHundredDividedByCategoryTotal}</h3>
 * {@code 100 ÷ C_k} 与 {@code C_k ÷ 100} 在 {@code C_k = 103} 时分别是 0.9709 与 1.03，
 * <b>两个都看起来合理</b>，差约 6%。写反了的话：报告照出、复核照过
 * （R34 判的是连乘积落在 {@code [0.6, 1.6]}，两个方向都在里面）、
 * 全程 200 无异常 —— 而那是要归档 30 年的数字。
 * 阶段 1 的变异验证就是把聚合器那一行改成 {@code C_k ÷ 100}，确认这条<b>红</b>。
 *
 * @author 走进新时代
 */
@DisplayName("因素级修正的聚合算式：C_k = Σc_f − (n_k − 1) × 100，系数 = 100 ÷ C_k")
class QlzgFactorAggregatorTest {

    /** 住宅品类 {@code adj_*} 五项声明的精度（脚本 06 / 脚本 36 的 {@code param_schema.scale}） */
    private static final int SCALE = 4;

    /** {@code adj_location} 声明的区间，脚本 06 里是 {@code [0.5, 2.0]} */
    private static final BigDecimal MIN = new BigDecimal("0.5");
    private static final BigDecimal MAX = new BigDecimal("2.0");

    // ==================== 类别合计 ====================

    @Nested
    @DisplayName("类别合计 C_k")
    class CategoryTotalTests {

        @Test
        @DisplayName("🔴 参照件逐字：区位 15 项、其中两项优于对象，合计 103（xlsx F65）")
        void locationTotalMatchesTheReferenceSheet() {
            // xlsx 的区位状况是 15 项，案例一里「临街状况 102」「楼层 101」，其余 13 项都是 100。
            // 和 = 1503；C_k = 1503 − (15 − 1) × 100 = 1503 − 1400 = 103
            List<BigDecimal> coefficients = allNoDifference(15);
            coefficients.set(0, new BigDecimal("102"));   // 临街状况
            coefficients.set(4, new BigDecimal("101"));   // 楼层

            assertEquals(new BigDecimal("103"),
                    QlzgFactorAggregator.categoryTotal(coefficients, "区位状况"),
                    "xlsx F65 = SUM(G50:G64) - (COUNT(G50:G64)-1) * 100 = 103");
        }

        @Test
        @DisplayName("🔴 减 (n_k − 1) × 100 的全部理由：全部无差异时合计必须正好是 100，不是 1500")
        void allNoDifferenceYieldsExactlyOneHundred() {
            // 系数是 100 制的，所以「15 项全无差异」的和是 1500。
            // 不扣掉多出来的 14 个 100，合计会停在 1500，
            // 于是修正系数变成 100/1500 = 0.0667 —— 评估值直接缩到 6.7%，
            // 而 range 校验会拦下它，报的却是「系数超出区间」，排查方向整个跑偏
            assertEquals(NO_DIFFERENCE,
                    QlzgFactorAggregator.categoryTotal(allNoDifference(15), "区位状况"),
                    "「无差异」这个状态在合计上必须读作 100");
            assertEquals(NO_DIFFERENCE,
                    QlzgFactorAggregator.categoryTotal(allNoDifference(1), "交易情况"),
                    "单项类别同样成立：n_k = 1 时扣 0 个 100");
            assertEquals(NO_DIFFERENCE,
                    QlzgFactorAggregator.categoryTotal(allNoDifference(25), "实物状况"),
                    "土地 5 项 + 建筑物 20 项合成一个类别（两个 factorGroup 共用 adj_physical）");
        }

        @Test
        @DisplayName("案例三：区位 98、实物 99 —— 劣于对象时合计小于 100")
        void totalsBelowOneHundredForAnInferiorCase() {
            // 区位 15 项里「朝向 98」其余 100 → 和 1498 → C_k = 1498 − 1400 = 98
            List<BigDecimal> location = allNoDifference(15);
            location.set(2, new BigDecimal("98"));
            assertEquals(new BigDecimal("98"),
                    QlzgFactorAggregator.categoryTotal(location, "区位状况"));

            // 实物 25 项里「室内装修 99」其余 100 → 和 2499 → C_k = 2499 − 2400 = 99
            List<BigDecimal> physical = allNoDifference(25);
            physical.set(11, new BigDecimal("99"));
            assertEquals(new BigDecimal("99"),
                    QlzgFactorAggregator.categoryTotal(physical, "实物状况"));
        }

        @Test
        @DisplayName("🔴 补位与不补位在【算术上等价】——本类第一版注释写反了，这条钉住正确答案")
        void paddingAndOmittingAreArithmeticallyEquivalent() {
            // C_k = Σc_f − (n−1)×100 可以改写成 C_k = 100 + Σ(c_f − 100)：
            // 合计只取决于各项【偏离 100 的量】，而补位的 100 偏离量是 0，
            // 与「这一项根本不在列表里」完全等价。
            //
            // 🔴 这条断言的价值在于它【反直觉】：本类的注释第一版写的是
            //    「按查到的行数聚合会让合计偏 100」，那是错的（写它的时候没有把算式展开）。
            //    把正确答案钉在这里，下一个人就不会照着旧注释去「修」一个不存在的问题
            List<BigDecimal> padded = allNoDifference(15);
            padded.set(0, new BigDecimal("102"));

            List<BigDecimal> omitted = new ArrayList<>(padded);
            omitted.remove(4);          // 删掉一行系数为 100 的明细，长度变成 14

            assertEquals(new BigDecimal("102"),
                    QlzgFactorAggregator.categoryTotal(padded, "区位状况"),
                    "补齐后：和 1502 − 14 × 100 = 102");
            assertEquals(new BigDecimal("102"),
                    QlzgFactorAggregator.categoryTotal(omitted, "区位状况"),
                    "少一行：和 1402 − 13 × 100 = 102，逐字相同");
        }

        @Test
        @DisplayName("🔴 n_k 用声明项数的【真正】理由：孤儿行会凭空改掉 C_k，而它是完全合法的数据")
        void orphanRowWouldSilentlyShiftTheTotal() {
            // 场景：品类改版把「楼层」改名成「所在楼层」，
            // 而 qlzg_case_adjustment 里那条旧 factor_key 的明细没跟着迁。
            // 那条行在库里是【有效】的、schema 里的项也是【有效】的，
            // 只是两边不再指同一件事 —— 没有任何一处会报错。
            List<BigDecimal> declared = allNoDifference(15);
            declared.set(0, new BigDecimal("102"));

            List<BigDecimal> foundRows = new ArrayList<>(declared);
            foundRows.add(new BigDecimal("130"));   // ← 孤儿行：声明项集里没有它

            assertEquals(new BigDecimal("102"),
                    QlzgFactorAggregator.categoryTotal(declared, "区位状况"),
                    "按声明项数聚合：孤儿行天然进不来");
            assertEquals(new BigDecimal("132"),
                    QlzgFactorAggregator.categoryTotal(foundRows, "区位状况"),
                    "按查到的行聚合：和 1632 − 15 × 100 = 132，凭空偏了 30");

            // 偏 30 的后果要看得见：修正系数从 0.9804 变成 0.7576，低了约 23%，
            // 而两个值都在 param_schema 声明的 [0.5, 2.0] 之内，range 校验拦不住
            assertEquals(new BigDecimal("0.9804"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("102"), "区位状况", SCALE, MIN, MAX),
                    "100 ÷ 102 = 0.98039215… → 0.9804");
            assertEquals(new BigDecimal("0.7576"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("132"), "区位状况", SCALE, MIN, MAX),
                    "🔴 100 ÷ 132 = 0.75757575… → 0.7576。这就是「按查到的行聚合」的代价："
                            + "报告照出、复核照过（连乘积仍在 R34 的 [0.6, 1.6] 之内）、全程无异常，"
                            + "而评估值低了约 23%，那是要归档 30 年的数");
        }

        @Test
        @DisplayName("🔴 空类别抛错，不兜成 100 也不兜成 0")
        void emptyCategoryIsRejected() {
            // 兜成 100 的话修正系数变成 1.0（这一步静默不做修正），
            // 而纸面上「实物修正」那一行照样印出来、照样写着 1.0000，看起来完全正常
            assertRejected(() -> QlzgFactorAggregator.categoryTotal(List.of(), "实物状况"),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "实物状况", "没有声明任何因素项");
            assertRejected(() -> QlzgFactorAggregator.categoryTotal(null, "实物状况"),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "没有声明任何因素项");
        }

        @Test
        @DisplayName("🔴 系数为空抛错 —— 补位是【调用方】的责任，本类不替它兜")
        void nullCoefficientIsRejected() {
            List<BigDecimal> coefficients = allNoDifference(3);
            coefficients.set(1, null);

            // 在这里兜成 100 的话，「忘了补齐」与「补齐了」两种情况给出同一个数，
            // 于是调用方那条纪律永远不会被检验 —— 而它的失效方向是 n_k 算错
            assertRejected(() -> QlzgFactorAggregator.categoryTotal(coefficients, "权益状况"),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "权益状况", "系数为空", "无差异 = 100");
        }
    }

    // ==================== 修正系数 ====================

    @Nested
    @DisplayName("修正系数 = 100 ÷ C_k")
    class CoefficientTests {

        @Test
        @DisplayName("🔴🔴 方向：案例优于对象 ⇒ 系数【小于 1】。这是全类最重要的一条断言")
        void directionIsHundredDividedByCategoryTotal() {
            BigDecimal coefficient = QlzgFactorAggregator.coefficient(
                    new BigDecimal("103"), "区位状况", SCALE, MIN, MAX);

            // xlsx F106 = 100/F65 = 0.970873786407767，落到 scale 4 = 0.9709
            assertEquals(new BigDecimal("0.9709"), coefficient,
                    "🔴 100 ÷ 103 = 0.970873786407767（xlsx F106），按 scale 4 舍入是 0.9709。"
                            + "写成 C_k ÷ 100 会得到 1.03 —— 两个数都看起来合理、差约 6%，"
                            + "报告照出、R34 照过（连乘积区间是 [0.6, 1.6]），全程无异常，"
                            + "而那是要归档 30 年的数字。改 QlzgFactorAggregator 之前先读这条");
            assertTrue(coefficient.compareTo(BigDecimal.ONE) < 0,
                    "案例的区位优于对象（合计 103 > 100），要把案例价格【向下】修正到对象口径");
        }

        @Test
        @DisplayName("🔴 方向的语义侧：劣于对象 ⇒ 系数大于 1；无差异 ⇒ 正好 1")
        void directionReadsCorrectlyInBothDirections() {
            assertEquals(new BigDecimal("1.0204"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("98"), "区位状况", SCALE, MIN, MAX),
                    "100 ÷ 98 = 1.02040816…，案例劣于对象所以要向上修正");
            assertEquals(new BigDecimal("1.0101"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("99"), "实物状况", SCALE, MIN, MAX),
                    "100 ÷ 99 = 1.01010101…");
            assertEquals(new BigDecimal("1.0000"), QlzgFactorAggregator.coefficient(
                            NO_DIFFERENCE, "区位状况", SCALE, MIN, MAX),
                    "无差异时修正系数必须是 1，且 scale 要显式带上（1.0000 而不是 1）");
            assertEquals(new BigDecimal("0.9615"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("104"), "实物状况", SCALE, MIN, MAX),
                    "100 ÷ 104 = 0.96153846…（xlsx 里案例一与案例二的实物合计都是 104）");
        }

        @Test
        @DisplayName("🔴 两条路径必须给出同一个数：聚合出的 0.9709 == 手填的 0.9709")
        void aggregatedValueEqualsTheHandEnteredOne() {
            // 这是 scale 参数存在的全部理由。
            // 参数确认页允许评估师手填一个系数（走 qlzg_param.frozen_value_num），
            // 而录了因素明细时系数由本类算出来（走 frozen_value_json）。
            // 两条路径精度不一致的话，「同一份口径」会因为走哪条路而给出不同的评估值 ——
            // 而界面上两者都显示 0.9709，看不出来
            BigDecimal aggregated = QlzgFactorAggregator.coefficient(
                    new BigDecimal("103"), "区位状况", SCALE, MIN, MAX);
            BigDecimal handEntered = QlzgCalcNumbers.scale(new BigDecimal("0.9709"), SCALE);

            assertEquals(0, aggregated.compareTo(handEntered),
                    "聚合值与手填值必须是同一个数");
            assertEquals(handEntered, aggregated,
                    "🔴 比的是 BigDecimal 本身而不只是数值：scale 不同（0.9709 vs 0.97090000）"
                            + "会让 canonicalValue() 的规范文本不同，于是指纹不同 —— "
                            + "「同一份口径重新确认一次再跑」会被判成「结果变了」，"
                            + "报告被标 STALE，R35 判 BLOCK，而评估师什么都没改");
        }

        @Test
        @DisplayName("🔴 scale 是参数不是常量：传 8 位就得到 8 位，与 4 位不是同一个 BigDecimal")
        void scaleIsHonouredExactly() {
            assertEquals(new BigDecimal("0.97087379"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("103"), "区位状况",
                            QlzgCalcNumbers.INTERMEDIATE_SCALE, MIN, MAX),
                    "中间精度 8 位：0.970873786407767 → 0.97087379");
            assertNotEquals(QlzgFactorAggregator.coefficient(
                            new BigDecimal("103"), "区位状况", SCALE, MIN, MAX),
                    QlzgFactorAggregator.coefficient(new BigDecimal("103"), "区位状况",
                            QlzgCalcNumbers.INTERMEDIATE_SCALE, MIN, MAX),
                    "两个精度给出不同的 BigDecimal —— 所以调用方必须传【声明的】那个 scale");
        }

        @Test
        @DisplayName("🔴 除零是【可达】的：合计为 0 必须抛错，不能让 ArithmeticException 冒出去")
        void zeroTotalIsRejected() {
            // 53 项系数之和正好等于 (n − 1) × 100 就得到 0。
            // 🔴 今天挡它的 param_schema.range 校验已经【不在路径上】了 ——
            //    系数不再由人填而是由本类算出来，所以校验必须搬进来。
            // 不搬的话抛出的是 ArithmeticException: Division by zero，
            // 引擎把它记成一次 FAILED 测算，报错里没有任何一句指向「因素系数填错了量纲」
            assertRejected(() -> QlzgFactorAggregator.coefficient(
                            BigDecimal.ZERO, "实物状况", SCALE, MIN, MAX),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "实物状况", "合计为 0", "无定义");
        }

        @Test
        @DisplayName("🔴 合计为负抛错，且文案点名量纲 —— 那是唯一能解释这个状态的线索")
        void negativeTotalIsRejected() {
            // 负合计意味着有人把系数填成了小数制（0.98 表示 98%）。
            // 15 项都填 0.98 时：和 = 14.7，C_k = 14.7 − 1400 = −1385.3
            assertRejected(() -> QlzgFactorAggregator.coefficient(
                            new BigDecimal("-1385.3"), "区位状况", SCALE, MIN, MAX),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "区位状况", "负数", "100 制");
        }

        @Test
        @DisplayName("🔴 合计为 null 抛错，不 NPE")
        void nullTotalIsRejected() {
            assertRejected(() -> QlzgFactorAggregator.coefficient(
                            null, "区位状况", SCALE, MIN, MAX),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "合计为空");
        }

        @Test
        @DisplayName("🔴 越界【抛错】而不是截断 —— 截断会得到一个正好落在边界上的、看起来完全正常的数")
        void outOfRangeIsRejectedNotClamped() {
            // 上限：C_k = 40 → 100/40 = 2.5 > 2.0
            assertRejected(() -> QlzgFactorAggregator.coefficient(
                            new BigDecimal("40"), "区位状况", SCALE, MIN, MAX),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID,
                    "区位状况", "2.5000", "[0.5, 2.0]", "量纲");
            // 下限：C_k = 400 → 100/400 = 0.25 < 0.5
            assertRejected(() -> QlzgFactorAggregator.coefficient(
                            new BigDecimal("400"), "区位状况", SCALE, MIN, MAX),
                    CASE_ADJUSTMENT_AGGREGATE_INVALID, "0.2500", "[0.5, 2.0]");

            // 边界本身是【闭】区间，正好落在边界上合法
            assertEquals(new BigDecimal("2.0000"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("50"), "区位状况", SCALE, MIN, MAX),
                    "100 ÷ 50 = 2.0，正好是上限，闭区间应当放行");
            assertEquals(new BigDecimal("0.5000"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("200"), "区位状况", SCALE, MIN, MAX),
                    "100 ÷ 200 = 0.5，正好是下限");
        }

        @Test
        @DisplayName("range 未声明（null）时不校区间 —— 「品类没配」不等于「配了个空区间」")
        void absentRangeMeansNoRangeCheck() {
            // 🔴 兜成 [1.0, 1.0] 或 [0, +∞) 都是错的：前者会让每一个非 1 的系数都被拦，
            //    后者等于没校。null 就是「这个品类没声明区间」，
            //    与 param_schema 里 range 键可空（QlzgParamSchemaItem.Range 是可空属性）一致
            assertEquals(new BigDecimal("0.9709"), QlzgFactorAggregator.coefficient(
                    new BigDecimal("103"), "区位状况", SCALE, null, null));

            // 🔴 两个边界要【各自独立】验：只声明上限时，低于下限的值必须放行；
            //    只声明下限时，高于上限的值必须放行。
            //    （本类的第一版测试把这两条写反了——传 (null, MAX) 却期望一个
            //    超过 MAX 的值放行，于是它抛错了。写反的测试与被测代码写反长得一样，
            //    所以边界要一个一个单独钉）
            assertEquals(new BigDecimal("0.2500"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("400"), "区位状况", SCALE, null, MAX),
                    "只声明了上限 2.0，0.25 虽然远低于常规下限 0.5，但没有下限可校");
            assertEquals(new BigDecimal("2.5000"), QlzgFactorAggregator.coefficient(
                            new BigDecimal("40"), "区位状况", SCALE, MIN, null),
                    "只声明了下限 0.5，2.5 虽然远高于常规上限 2.0，但没有上限可校");
        }

        @Test
        @DisplayName("🔴 参照件的连乘积落在 R34 的 [0.6, 1.6] 之内 —— 种子数据的合法性自检")
        void referenceCaseProductsStayInsideRule34Range() {
            // 计划 F 节要求：类别合计的自检必须写成测试，不能靠手算。
            // R34 判的是【连乘积】（五步修正系数相乘），区间 [0.6, 1.6]。
            // 案例一：区位 103、实物 104 → 0.9709 × 0.9615
            BigDecimal case1 = QlzgFactorAggregator.coefficient(
                            new BigDecimal("103"), "区位状况", SCALE, MIN, MAX)
                    .multiply(QlzgFactorAggregator.coefficient(
                            new BigDecimal("104"), "实物状况", SCALE, MIN, MAX));
            // 案例三：区位 98、实物 99 → 1.0204 × 1.0101
            BigDecimal case3 = QlzgFactorAggregator.coefficient(
                            new BigDecimal("98"), "区位状况", SCALE, MIN, MAX)
                    .multiply(QlzgFactorAggregator.coefficient(
                            new BigDecimal("99"), "实物状况", SCALE, MIN, MAX));

            assertEquals(new BigDecimal("0.93352035"), case1,
                    "9709 × 9615 = 93352035，两个操作数各 4 位小数 → 0.93352035"
                            + "（计划里写的 ≈0.9335 是它的 4 位舍入）");
            assertEquals(new BigDecimal("1.03070604"), case3,
                    "1.0204 × 1.0101 = 1.03070604。🔴 计划 F 节写的「案例 3 ≈ 1.0311」是笔误 —— "
                            + "按参照件的 98 与 99 算出来是 1.0307，这里以算式为准");

            BigDecimal low = new BigDecimal("0.6");
            BigDecimal high = new BigDecimal("1.6");
            for (BigDecimal product : List.of(case1, case3)) {
                assertTrue(product.compareTo(low) >= 0 && product.compareTo(high) <= 0,
                        "R34 的连乘积区间是 [0.6, 1.6]，实际 " + product);
            }
        }
    }

    // ==================== 代表值 ====================

    @Nested
    @DisplayName("代表值（frozen_value_num）")
    class RepresentativeTests {

        @Test
        @DisplayName("算术平均，不是中位数 —— 与 MarketComparisonMethod 求标的单价的口径一致")
        void arithmeticMeanNotMedian() {
            // 三个案例的区位系数：0.9709 / 0.9901 / 1.0204
            // 平均 = 2.9814 / 3 = 0.9938；中位数 = 0.9901（两个数不同，所以这条能区分口径）
            List<BigDecimal> perCase = List.of(
                    new BigDecimal("0.9709"),
                    new BigDecimal("0.9901"),
                    new BigDecimal("1.0204"));

            assertEquals(new BigDecimal("0.9938"),
                    QlzgFactorAggregator.representative(perCase, SCALE),
                    "算术平均 (0.9709 + 0.9901 + 1.0204) / 3 = 0.99380000 → 0.9938。"
                            + "🔴 刻意不用中位数：MarketComparisonMethod 求标的单价也是算术平均，"
                            + "且它的类注释写明「刻意不给按得分加权这个选项」。"
                            + "两处口径不一致的话，「参数确认页上显示的数」与「报告里印出来的数」"
                            + "会对不上，而评估师会认为是算式错了");
        }

        @Test
        @DisplayName("🔴 代表值不参与算式：算式走逐案通道，所以取平均不会让三个案例共用一个系数")
        void representativeIsNotUsedByTheFormula() {
            // 这条不是测算术，是测【两个通道的值确实不同】——
            // 如果哪天有人把 MarketComparisonMethod 改成读 paramNum(key)，
            // 三个案例会拿到同一个 0.9938，比准价格接近但不等，报告照出、无异常
            List<BigDecimal> perCase = List.of(
                    new BigDecimal("0.9709"),
                    new BigDecimal("0.9901"),
                    new BigDecimal("1.0204"));
            BigDecimal representative = QlzgFactorAggregator.representative(perCase, SCALE);

            for (BigDecimal one : perCase) {
                assertNotEquals(0, representative.compareTo(one),
                        "代表值不等于任何单个案例的系数（否则这条断言失去意义）");
            }
        }

        @Test
        @DisplayName("🔴 空入参返回 null，不返回 0")
        void emptyYieldsNullNotZero() {
            assertNull(QlzgFactorAggregator.representative(List.of(), SCALE),
                    "🔴 返回 0 的话它会一路乘进结果里，把评估值抹成 0 —— "
                            + "而那正是 QlzgCalcNumbers#scale 的注释里写明要避免的形状");
            assertNull(QlzgFactorAggregator.representative(null, SCALE));
        }

        @Test
        @DisplayName("🔴 全 null 的入参也返回 null，不抛也不返回 0")
        void allNullYieldsNull() {
            List<BigDecimal> perCase = new ArrayList<>();
            perCase.add(null);
            perCase.add(null);

            // 与 categoryTotal 的口径【刻意不同】：那边 null 抛错（因为 n_k 会算错，
            // 那是算术后果），这边 null 跳过（因为代表值只是展示与判空用的，
            // count 会跟着减，平均值仍然正确）
            assertNull(QlzgFactorAggregator.representative(perCase, SCALE));
        }

        @Test
        @DisplayName("部分为 null 时按【非空的项数】求平均")
        void nullEntriesAreSkippedNotCounted() {
            List<BigDecimal> perCase = new ArrayList<>();
            perCase.add(new BigDecimal("0.9709"));
            perCase.add(null);
            perCase.add(new BigDecimal("1.0204"));

            // (0.9709 + 1.0204) / 2 = 0.99565 → scale 4 HALF_UP → 0.9957
            // 🔴 若把 null 当 0 计入分母会得到 0.6638，差 33%
            assertEquals(new BigDecimal("0.9957"),
                    QlzgFactorAggregator.representative(perCase, SCALE));
        }
    }

    // ==================== 工具 ====================

    /** 造 {@code n} 个「与估价对象无差异」的系数（100 制） */
    private static List<BigDecimal> allNoDifference(int count) {
        List<BigDecimal> coefficients = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            coefficients.add(NO_DIFFERENCE);
        }
        return coefficients;
    }

    /**
     * 🔴 不用 {@code assertServiceException}：它比的是<b>整条</b>格式化后的文案，
     * 而 qlzg 的错误文案刻意写得很长（一句话里带着处置建议），
     * 于是改一个标点就红一片。与 {@code QlzgValuationMethodArithmeticTest#assertRejected}
     * 同一个口径：「错误码相等 + 文案含关键句」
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
