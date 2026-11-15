package cn.enlev.ainb.module.qlzg.service.report;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code C_k} 反演：把冻结快照里的 4 位修正系数还原成参照件纸上写的那个「100/103」
 *
 * <h3>🔴 为什么不能「{@code 100 ÷ coef} 再 {@code setScale(2)}」了事</h3>
 * 快照里存的是 {@code RATE_SCALE = 4} 的系数（{@code 0.6667}），而纸上要写的是它的<b>分母</b>。
 * 直接除完取两位得到的是 {@code 149.99}，真值是 {@code 150} ——
 * 差的这一分在一份要归档 30 年的报告上读作「取整口径不一致」，
 * 而它其实是<b>算法把舍入误差印到了纸上</b>。全程无异常。
 *
 * <p>所以 {@link QlzgReportComposeServiceImpl#invertCategoryTotal} 跑的是一个<b>验证环</b>：
 * 先把商四舍五入成整数候选，再<b>拿候选除回去</b>，只有「除回去逐字等于快照里那个 4 位系数」
 * 才认这个整数；认不下就老老实实印两位小数（{@code 0.9852 → 101.5}）。
 * 它不是启发式：一个凑巧落在整数附近的系数不会被误当成整数。
 *
 * <h3>🔴 这六个值<b>不是同一个行为的六个样本</b>，每一个各钉一处</h3>
 * 别为了「精简」把清单缩成一两条 —— 缩掉的那几条正好是某一种错法唯一的绊线：
 * <table border="1">
 *   <tr><th>系数</th><th>钉住什么</th></tr>
 *   <tr><td>{@code 0.9709 → 103}</td>
 *       <td>🔴 <b>它单独一条什么也钉不住</b>：这一条上「验证环」与「直接取两位」给出<b>逐字相同</b>的
 *           {@code 103}（{@code 102.997219 → setScale(2) → 103.00 → strip → "103"}）。
 *           所以只留这一条的话，把验证环整段删掉也是绿的</td></tr>
 *   <tr><td>{@code 0.7692 → 130}、{@code 0.6667 → 150}</td>
 *       <td>抓「删掉验证环、一律取两位」：它们会分别印成 {@code 130.01} 与 {@code 149.99}</td></tr>
 *   <tr><td>{@code 0.9852 → 101.5}</td>
 *       <td>抓「一律吸附到整数」：它会印成 {@code 102}</td></tr>
 *   <tr><td>{@code 1.0000 → 100}、{@code 0.5 → 200}</td>
 *       <td>抓 {@code toString()} 顶掉 {@code toPlainString()}：
 *           {@code stripTrailingZeros()} 把这两个数变成 {@code 1E+2} 与 {@code 2E+2}，
 *           于是纸上印的是<b>科学计数法</b></td></tr>
 *   <tr><td>全部六条</td>
 *       <td>抓方向写反（{@code coef ÷ 100}）：{@code 0.9709} 会印成 {@code 0.01}</td></tr>
 * </table>
 *
 * <p>六个值都已<b>手工核验</b>过（交接文档 §6.5），断言里的期望值是抄下来的字面量，
 * 不是跑一遍代码把输出填进去的 —— 后者对任何错法都恒绿。
 *
 * <h3>🔴 反演只在 compose 里做这一次</h3>
 * {@code benchmark_price_table} 与 {@code factor_compare_table} <b>读同一份结果字符串</b>。
 * 两张表各自反演一次的话，它们从两次计算里印同一个数 —— 而「同一个事实在两处各算一遍」
 * 正是本仓反复付代价的那类分叉（两处都对的时候看不出来，一处改了精度就分岔）。
 *
 * @author 走进新时代
 * @see QlzgReportComposeServiceImpl#invertCategoryTotal(BigDecimal)
 */
class QlzgReportCategoryTotalInversionTest {

    @Test
    @DisplayName("六个已手工核验的系数：整数的还原成整数，还原不了的老实印两位")
    void theSixHandVerifiedCoefficientsInvertToWhatTheReferenceWorkbookPrints() {
        assertEquals("103", invert("0.9709"),
                "区位 103：这一条上验证环与「直接取两位」结果相同，它单独不构成防线，见类注释");
        assertEquals("130", invert("0.7692"),
                "删掉验证环的话这一条会变成 130.01");
        assertEquals("150", invert("0.6667"),
                "删掉验证环的话这一条会变成 149.99 —— 而 149.99 在纸上读作取整口径不一致");
        assertEquals("200", invert("0.5"),
                "stripTrailingZeros 之后是 2E+2，所以这里钉的是 toPlainString 而不是 toString");
        assertEquals("100", invert("1.0000"),
                "不修正的类别合计：stripTrailingZeros 之后是 1E+2，同上");
        assertEquals("101.5", invert("0.9852"),
                "吸附不到整数就印两位再去尾零：一律吸附的话这一条会变成 102");
    }

    @Test
    @DisplayName("反演不出来就印缺值标记，不抛 —— 成文是读路径，一行坏快照不该把整份报告炸掉")
    void aCoefficientThatCannotBeInvertedPrintsTheMissingMarkInsteadOfThrowing() {
        // 🔴 null 是【可达】的那一支：快照行缺失、或 frozen_value_json 里没有这个 sort 的键，
        //    comparisonStepsOf 一律照常出行、把这一格留空。五个链环的骨架因此不会静默变短
        assertEquals(QlzgReportRenderModel.MARK_MISSING, invert(null),
                "取不到系数的那一格要印缺值标记，R55 会抓住它");
        // ⚠️ 零与负数是「一列 JSON 不是类型系统」那一侧的兜底：聚合器自己校过区间，
        //    真出现只能是坏行。留着它的理由很具体 —— 除零抛的 ArithmeticException
        //    会把报错指向算式，而真因在数据
        assertEquals(QlzgReportRenderModel.MARK_MISSING, invert("0"),
                "除零要在数据这一层变成缺值标记，不是变成一次崩溃");
        assertEquals(QlzgReportRenderModel.MARK_MISSING, invert("-0.9709"),
                "负的修正系数没有纸面写法");
    }

    private static String invert(String coefficient) {
        return QlzgReportComposeServiceImpl.invertCategoryTotal(
                coefficient == null ? null : new BigDecimal(coefficient));
    }
}
