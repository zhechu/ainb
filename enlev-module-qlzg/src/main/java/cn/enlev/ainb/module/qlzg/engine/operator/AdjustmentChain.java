package cn.enlev.ainb.module.qlzg.engine.operator;

import java.math.BigDecimal;
import java.util.List;

/**
 * 算子③：有序修正链（§8.3）—— 每步带系数、依据、来源
 *
 * <h3>🔴 顺序敏感，这条写在接口上而不是实现里</h3>
 * §8.3 原话：「修正系数的应用顺序会影响结果（乘法不满足『先 A 后 B』与『先 B 后 A』
 * 在带上下限截断时等价）」。本仓的实现<b>不做</b>上下限截断，
 * 但每一步都要 {@code setScale}，而<b>舍入就是不满足交换律的那个东西</b>：
 * {@code (100 × 1.005) × 1.005} 与 {@code (100 × 1.005) × 1.005} 在 scale=2 下相等，
 * 换成 {@code 1.0049} 与 {@code 1.0051} 就不一定了。
 * 所以顺序必须被<b>记录</b>，而不只是被<b>固定</b>。
 *
 * <h3>🔴 每一步都存 {@code stepOrder}，且结果里保留<b>每一步之后的中间值</b></h3>
 * §8.3：「这样技术负责人质疑『你这个区位修正为什么放在时点修正前面』时，
 * 能直接调出中间过程，而不是重跑」。
 * 🔴 「重跑」在这里不是一个可用的替代方案：重跑要用<b>当时的</b>参数快照与引擎版本，
 * 而中间值就在 {@code qlzg_calculation.output_snapshot} 里，读它不需要任何前提。
 * 于是 {@link ChainOutcome} 同时带 {@code valueBefore} 与 {@code valueAfter} ——
 * 只存 {@code valueAfter} 的话，「这一步到底乘了什么」要靠相邻两步相除反推，
 * 而反推出来的数带着两次舍入的误差，与被质疑的那一步对不上。
 *
 * <h3>🔴 引擎<b>不</b>对连乘积做上下限截断，那是 R34 的事</h3>
 * R34（{@code calc.adjustmentChainProduct} 落在 [0.6, 1.6]）是一条<b>复核规则</b>，
 * 判的是「修正幅度过大，这组案例大概不可比」。
 * 若引擎在这里把超出 [0.6, 1.6] 的连乘积<b>夹回</b>区间，R34 就永远不触发 ——
 * 而一条永远为空的规则比没有规则更坏（{@code QlzgCalculationStatusEnum} 的类注释里
 * 对 R11 说过同一句话）。夹回之后结果看着还挺合理，
 * 评估师不会知道自己那组案例的修正幅度已经到了 2.4 倍。
 *
 * @author 走进新时代
 */
public interface AdjustmentChain extends QlzgOperator {

    /**
     * 对一个基数按顺序施加一串修正系数
     *
     * @param baseValue 基数（例如一条案例归一后的单价），非空
     * @param steps     修正步骤，<b>按 {@link ChainStep#stepOrder()} 升序施加</b>。
     *                  🔴 本方法<b>不</b>信任入参的列表顺序，自己排一次：
     *                  调用方可能从 {@code LinkedHashMap} 之外的地方装配出这个列表
     *                  （例如从 JSON 反序列化，而 MySQL 的 {@code json} 列会重排对象键），
     *                  而链的顺序就是它的语义
     */
    ChainResult apply(BigDecimal baseValue, List<ChainStep> steps);

    /**
     * 一步修正的<b>输入</b>
     *
     * @param stepOrder   步序，从 1 开始，🔴 不可重复（重复的话两步的先后无从判定，
     *                    而 {@code output_snapshot} 里会出现两个 {@code step_order=3}）
     * @param code        步码，例如 {@code adj_transaction}（与
     *                    {@code qlzg_category.param_schema} 里那五个 {@code chain_step} 项对齐）
     * @param label       中文名，进报告
     * @param coefficient 修正系数，🔴 取自<b>已冻结</b>的参数快照，不是取自参数库的当前值 ——
     *                    取当前值的话，改一次参数库就会让一份已出报告的算式对不上，
     *                    而 {@code qlzg_param_snapshot} 存在的理由就是不让这件事发生
     * @param basis       取值依据，可为空（{@code null} 时链会填一句「未提供依据」，
     *                    而不是留空 —— 留空的单元格在报告上看起来像「这一项没有依据要求」）
     */
    record ChainStep(int stepOrder,
                     String code,
                     String label,
                     BigDecimal coefficient,
                     String basis) {
    }

    /**
     * 一步修正的<b>输出</b>，见接口注释里「为什么同时带 before 与 after」那一段
     */
    record ChainOutcome(int stepOrder,
                        String code,
                        String label,
                        BigDecimal coefficient,
                        BigDecimal valueBefore,
                        BigDecimal valueAfter,
                        String basis) {
    }

    /**
     * @param finalValue 链末的值，等于最后一步的 {@link ChainOutcome#valueAfter()}
     * @param product    🔴 连乘积，<b>R34 的判定对象</b>。
     *                   🔴 它<b>不</b>等于 {@code finalValue / baseValue}：
     *                   前者是系数直接相乘后一次舍入，后者经过了每一步的舍入。
     *                   两者的差在第 8 位小数上，对 R34 的 [0.6, 1.6] 判定没有影响，
     *                   但<b>不要</b>「顺手统一」成后者 —— 那会让 R34 的输入
     *                   从一个<b>纯系数</b>的量变成一个<b>混了基数舍入</b>的量，
     *                   而基数很小（例如 1.3 元/㎡）时舍入误差会被放大到第 2 位小数
     * @param outcomes   每一步的输入输出，按 {@code stepOrder} 升序
     */
    record ChainResult(BigDecimal finalValue,
                       BigDecimal product,
                       List<ChainOutcome> outcomes) {
    }

}
