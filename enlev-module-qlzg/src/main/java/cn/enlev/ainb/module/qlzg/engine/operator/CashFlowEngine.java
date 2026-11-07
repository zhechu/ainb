package cn.enlev.ainb.module.qlzg.engine.operator;

/**
 * 算子⑤：现金流序列引擎（§8.3、§8.4.2）—— 预测五段 + 终值 + 折现 + 期中/期末开关
 *
 * <h3>🔴 I3 <b>只有接口</b>，理由与 {@link DiscountRateBuilder} 完全相同</h3>
 * 见那个类的类注释：「定义接口」与「定义 {@code run(...)} 的签名」是两件事，
 * 前者让算子码在 I3 就封闭，后者要等 I17 拿到 {@code qlzg_forecast} 的写路径。
 *
 * <h3>🔴 但有一件事在 I3 就<b>必须</b>定下来：期中 / 期末折现是一个<b>开关</b>，不是一个常数</h3>
 * 它落在 {@code CalcContext#getSwitches()} 里，而 {@code CalcContext} 是 I3 的交付物。
 * 之所以现在就定：两种口径差<b>半个周期</b>的折现，
 * 一个 10 年、8% 折现率的序列，期末与期中口径的结果差约 3.9%。
 * 🔴 而这个差别在结果值上<b>看不出来</b> —— 它不为负、不为零、量级也对。
 * 所以它必须写进 {@code qlzg_calculation.input_snapshot}（那个类的注释里
 * 「开关」举的例子就是它），否则三年后无人能解释这个数是怎么来的（§4.4 未核实事项①）。
 *
 * <p>已经想清楚的形状（§8.4.2）：入参是五段结构化预测
 * （{@code ASSUMPTION_AND_PERIOD} / {@code REVENUE} / {@code COST_AND_EXPENSE}
 * / {@code CAPEX} / {@code WORKING_CAPITAL}），出参是逐年现金流 + 终值 + 折现值。
 * 🔴 第五段是<b>增量</b>不是余额，§8.4.2 自己标了「这是最常见的错」。
 * 🔴 五段必须是结构化字段不能是自由文本 —— 只有结构化才能做单元格级溯源，
 * 才能在改一格时全链路重算并高亮受影响单元格（参数网格视图，I17）。
 *
 * <p>实现：{@code FiveSegmentForecastEngine}(I17)。
 *
 * @author 走进新时代
 */
public interface CashFlowEngine extends QlzgOperator {

    /**
     * 🔴 期中 / 期末折现开关在 {@code CalcContext#switches} 里的键名
     *
     * <p>写在接口上而不是散在各实现里，是因为它有<b>三个</b>消费方：
     * {@code CalcContext} 的装配、{@code input_snapshot} 的写入、
     * 以及 I17 的 {@code FiveSegmentForecastEngine}。
     * 三处各写一份字符串字面量的话，改一处会得到
     * 「快照里记了期末、算的时候按期中」，而两边都不报错。
     */
    String SWITCH_DISCOUNT_CONVENTION = "discount_convention";

    /** {@link #SWITCH_DISCOUNT_CONVENTION} 的取值：期末折现 */
    String DISCOUNT_CONVENTION_END_OF_PERIOD = "END_OF_PERIOD";

    /** {@link #SWITCH_DISCOUNT_CONVENTION} 的取值：期中折现 */
    String DISCOUNT_CONVENTION_MID_PERIOD = "MID_PERIOD";

}
