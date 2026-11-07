package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import lombok.Data;

import java.util.List;

/**
 * {@code qlzg_category.method_codes} 的形状（§8.5 五要素之 ③）
 *
 * <h3>🔴 {@code forbidden} 不是 {@code allowed} 的补集，它要单独存</h3>
 * 脚本 06 把 {@code DCF_FCFF} / {@code DCF_FCFE} / {@code LISTED_COMPANY_COMPARISON}
 * / {@code TRANSACTION_CASE_COMPARISON} 放进了 {@code forbidden}，
 * 理由是 §8.3 明写 {@code DiscountRateBuilder} 与 {@code CashFlowEngine} MVP 不实现（I16/I17）。
 * 如果只是「不在 {@code allowed} 里」，方法选择器就只能显示一个空下拉，
 * 评估师会以为是<b>自己的品类配错了</b>；列进 {@code forbidden} 才能给出
 * 「本平台当前不支持，将于后续版本提供」这句明确提示。
 *
 * <p>🔴 由此推出消费方的纪律：判「这个方法能不能用」要查 {@code allowed}，
 * 判「为什么不能用、怎么说」要查 {@code forbidden}，两者不是同一件事。
 *
 * <h3>🔴 {@code recommended} 与法第 26 条相关，不是「建议」那么轻</h3>
 * 《资产评估法》第二十六条要求「选择两种以上评估方法并综合分析」。
 * R02 / R08 / R11 / R15 / R48 都守这一条（脚本 06 的 {@code bound_rule_codes}）。
 * {@code recommended} 给的是「这个品类通常用哪两种」，
 * 而 I3 的方法选择器<b>不能</b>把 {@code recommended} 当成「只允许这两种」——
 * 那样会把成本法这类合法选择挡掉。
 *
 * @author 走进新时代
 */
@Data
public class QlzgMethodCodes {

    /**
     * 市场比较法的方法码
     *
     * <p>🔴 提在这里而不是散在各处写字面量，是因为它有<b>三个</b>消费方，
     * 而三处各写一份 {@code "MARKET_COMPARISON"} 时，改一处不改另外两处的表现是
     * 「闸 B 说比较法不能用，方法选择器里它却还是可选的」——
     * 三个消费方：
     * <ol>
     *   <li>{@code QlzgCaseRecallServiceImpl}：判品类的 {@code forbidden} 里有没有它
     *       （§11.2.5 第四条：特殊用途资产不给比较法）；</li>
     *   <li>I3 的方法选择器：{@code allowed} / {@code forbidden} 的交集判断；</li>
     *   <li>I3 的测算引擎：按方法码分派到对应的计算器。</li>
     * </ol>
     *
     * <p>✅ I3 已把它改成<b>引用枚举</b>（{@link QlzgValuationMethodEnum}）而不是再留一份字面量：
     * 两份拷贝的话，枚举里改了拼写这里不会报错，闸 B 会静默失效 ——
     * 它失效的表现是「品类把比较法列进 forbidden，召回面板却照样说比较法可用」。
     */
    public static final String MARKET_COMPARISON = QlzgValuationMethodEnum.MARKET_COMPARISON.getCode();

    /** 允许的评估方法，取值对应 24 个 {@code ValuationMethod}（I3） */
    private List<String> allowed;

    /** 推荐方法。🔴 是提示不是白名单，见类注释 */
    private List<String> recommended;

    /** 🔴 明确不支持的方法，用于给出「本平台当前不支持」的提示，见类注释 */
    private List<String> forbidden;

    public boolean isAllowed(String methodCode) {
        return allowed != null && allowed.contains(methodCode);
    }

    public boolean isForbidden(String methodCode) {
        return forbidden != null && forbidden.contains(methodCode);
    }

}
