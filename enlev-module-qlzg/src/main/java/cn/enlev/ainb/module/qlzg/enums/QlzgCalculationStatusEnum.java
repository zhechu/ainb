package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 一次测算的状态：{@code qlzg_calculation.status}
 *
 * <h3>🔴 {@link #STALE} 是本枚举存在的理由，而它只能由<b>引擎</b>写</h3>
 * R11（BLOCK）的 expr 是 {@code calc.staleCount == 0}，脚本 07:489-497 的
 * description 把实现顺序写死了：
 * 「这条规则的价值全在『自动标记』上……参数快照或案例集一变，
 * 引擎自动把相关测算标 STALE。所以实现顺序是<b>先做自动标记（I3）</b>，
 * 再开这条规则；标记不做，这条规则永远为空真。」
 *
 * <p>🔴 「永远为空真的 BLOCK 规则」比没有这条规则更坏：复核清单上它一直绿着，
 * 评估师会以为「我改过参数之后重算过了」，而报告里的数字是改参数<b>之前</b>算的。
 * 这句话在质询现场的答案是「不可靠」，而且平台自己留下了证据。
 *
 * <h3>🔴 不要开一个「手工把 STALE 改回 SUCCESS」的接口</h3>
 * 脚本 07 的 suggestion_template 原话就是「不要手工把 STALE 改回去」。
 * 唯一的出路是<b>重算</b>：重算会写一份新的 {@code output_snapshot} 与新的
 * {@code engine_version}，那时 SUCCESS 是它算出来的，不是被人抹掉的。
 * 一个能把 STALE 改回去的接口存在的当天，R11 就变成一个可以绕过的建议。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgCalculationStatusEnum {

    /**
     * 成功。🔴 是「引擎跑完了」，<b>不是</b>「结果是对的」——
     * 结果对不对由 R08/R09/R34/R35/R36 在复核期判
     */
    SUCCESS("SUCCESS", "成功"),

    /**
     * 失败（输入不齐、算子抛异常）。
     *
     * <p>🔴 失败也<b>要落库</b>，不是回滚了事：{@code input_snapshot} 记下了
     * 「拿什么输入跑失败过」。同一份输入重跑三次都失败，
     * 与三次里失败一次，是两个完全不同的问题（前者是数据/算法，后者是环境）。
     * 不落库就分不开它们。
     */
    FAILED("FAILED", "失败"),

    /**
     * 🔴 输入已变化但未重算（见类注释）
     */
    STALE("STALE", "输入已变化，待重算"),
    ;

    private final String status;
    private final String description;

    public static QlzgCalculationStatusEnum of(String status) {
        for (QlzgCalculationStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

}
