package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 多方法综合的方式：{@code qlzg_calc_result.combine_type}
 *
 * <p>《资产评估法》第二十六条要求「选择两种以上评估方法并<b>综合分析</b>」，
 * 本枚举是「综合分析」这四个字在库里的落地形状（§11.4.3）。
 *
 * <h3>🔴 平台<b>不给</b>「推荐权重」，这是刻意的</h3>
 * §11.4.3 原话：「权重是专业判断，给推荐值等于替评估师做判断，一旦出错责任不清。
 * 平台只负责强制留痕『你选了 WEIGHTED，权重 6:4，理由是什么』。」
 *
 * <p>所以 {@link #WEIGHTED} 的 {@code weights} 列<b>必填</b>，
 * 而里面每一项除了数值还要有理由。界面上也<b>不要</b>放「建议 6:4」这类按钮 ——
 * 放了就会有人点，点了之后 {@code determination_reason} 里写的是平台的建议，
 * 而法第 26 条要的是<b>评估师</b>的分析。
 *
 * <h3>🔴 {@link #PROFESSIONAL_JUDGMENT} 不是「其他」这个垃圾桶</h3>
 * 它有明确的语义：结果<b>不</b>由各方法的结果算出来，而是评估师在看过各方法结果之后
 * 直接给出一个值（例如两种方法差 40%，评估师判断收益法的假设更贴近本标的，
 * 于是取收益法的值再往下调一档）。
 *
 * <p>🔴 因此它是 R08 最需要盯的一档：{@code determination_reason} 在别档里是
 * 「解释一个算式」，在这一档里是<b>唯一的</b>依据 —— 没有任何算式可以回头核对。
 * 而 R08 的停用词表（「经综合分析」「综合确定」）恰好就是这一档最容易被填进去的两句话。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgCombineTypeEnum {

    /** 单一方法（只跑了一种方法）。🔴 与 R02「方法数 ≥ 2」直接冲突，选它等于承认本报告只有一种方法 */
    SINGLE("SINGLE", "单一方法"),

    /** 算术平均 */
    ARITHMETIC_MEAN("ARITHMETIC_MEAN", "算术平均"),

    /** 加权。🔴 {@code weights} 必填且每项带理由，见类注释 */
    WEIGHTED("WEIGHTED", "加权"),

    /**
     * 区间：最终值由评估师在<b>参与测算的最小值与最大值之间</b>取
     *
     * <p>🔴 上下界<b>不是列</b>：{@code qlzg_calc_result} 里没有存区间的两列
     * （脚本 04:180-211 与 V5 数据字典都没给，I3-d 也<b>刻意不写脚本 17 去加</b>）。
     * {@code rangeLower} / {@code rangeUpper} 是读时从参与的那几次
     * {@code qlzg_calculation.result_value} 上取 min/max <b>算</b>出来的。
     * 存两列的话就有了第二个口径：参与测算被改判之后，存下来的那份不会跟着变。
     *
     * <p>⚠️ 别与 {@code qlzg_calculation.result_value_upper/lower} 混 ——
     * 那两列说的是<b>单一方法自己</b>的区间（比较法三个案例给出的上下沿），
     * 与本档跨方法取的 min/max 不是一回事。
     *
     * <p>🔴 取值超出 {@code [min, max]} 会被拦（{@code CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE}）：
     * 超出区间意味着这个数不是从这几次测算来的。要另给一个值请用
     * {@link #PROFESSIONAL_JUDGMENT}，那一档不拦范围、但对理由的要求最严。
     */
    RANGE("RANGE", "区间"),

    /** 专业判断。🔴 见类注释：它不是「其他」，且是 R08 最需要盯的一档 */
    PROFESSIONAL_JUDGMENT("PROFESSIONAL_JUDGMENT", "专业判断"),
    ;

    private final String type;
    private final String description;

    public static QlzgCombineTypeEnum of(String type) {
        for (QlzgCombineTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 🔴 本方式是否要求 {@code qlzg_calc_result.weights} 非空
     *
     * <p>只有 {@link #WEIGHTED} 要求。写在枚举上而不是散在 Service 的 if 里，
     * 是因为「加权必须留权重」这句话有<b>三个</b>消费方：
     * 结果确定的写入校验、前端的表单必填标记、计算成果表的参数依据 sheet。
     * 三处各写一份 {@code == WEIGHTED} 的话，加一个同样需要权重的综合方式
     * （例如 I16 的 DCF 与比较法混合）时只会改到一处。
     */
    public boolean requiresWeights() {
        return this == WEIGHTED;
    }

}
