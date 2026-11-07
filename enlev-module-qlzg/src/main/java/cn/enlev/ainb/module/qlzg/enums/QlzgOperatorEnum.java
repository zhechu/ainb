package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 六算子的算子码：{@code ValuationMethod#requiredOperators()} 的取值
 *
 * <p>清单来自 §8.3。🔴 **MVP（I3）只实现其中 4 个**：
 * {@link #COMPARABLE_SELECTOR} / {@link #RATIO_CALCULATOR} / {@link #ADJUSTMENT_CHAIN}
 * / {@link #COST_BASIS_RESOLVER}。
 * {@link #DISCOUNT_RATE_BUILDER}（I16）与 {@link #CASH_FLOW_ENGINE}（I17）
 * 在 I3 只有<b>接口</b>、没有实现类。
 *
 * <h3>🔴 六个码在 I3 就<b>全部</b>定下来，这是 §8.3 的明文要求，不是提前设计</h3>
 * §8.3 原话：「但接口在 I3 就全部定义 —— 因为 4 个 MVP 方法的 {@code CalcContext}
 * 签名里已经要引用它们，晚定义就要改签名（§2.4 预留决策 #1 的代价）」。
 * 具体到本枚举：{@code requiredOperators()} 返回的是<b>字符串码</b>，
 * 装配期拿它去 Bean 注册表里查算子。若 I3 只有四个码，
 * 那么 I16 写 DCF 时要往这个枚举里加两项、并同步改装配期的「码合法吗」校验 ——
 * 而那份校验的错误提示（「这个方法声明了一个平台不认识的算子」）
 * 是<b>品类配置写错</b>与<b>算子还没实现</b>共用的判据入口，改它要重新过一遍两种语义。
 * 一次定全，后面只是往里塞实现类。
 *
 * <h3>🔴 与 {@code QlzgValuationMethodEnum} 同一条纪律：<b>不</b>带「实现了没有」这个标记</h3>
 * 加一个 {@code implemented} 布尔字段的话，它就是算子实现类的第二份清单，
 * 两份清单会朝两个方向各自漂移（新写一个算子忘了翻 → 装配期说「没有这个算子」，
 * 而 Bean 其实注册着；删了实现忘了翻 → 装配期放行，运行期 NPE）。
 * 「实现了没有」的<b>唯一</b>权威是 Spring 的 Bean 注册表，
 * 由 {@code QlzgCalcEngineServiceImpl} 按码去查，查不到落
 * {@code CALCULATION_OPERATOR_NOT_IMPLEMENTED}。
 * 本枚举只负责<b>码是否合法</b>与<b>中文名</b>两件事。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgOperatorEnum {

    /** 可比对象选择：召回 + 确定性打分排序 + 不足时返回受限标记。MVP：{@code RealEstateComparableSelector} */
    COMPARABLE_SELECTOR("COMPARABLE_SELECTOR", "可比对象选择"),

    /** 倍数 / 单价 / 比率，含口径归一。MVP：{@code UnitPriceRatioCalculator} */
    RATIO_CALCULATOR("RATIO_CALCULATOR", "比率计算"),

    /**
     * 有序修正链，每步带系数、依据、来源
     *
     * <p>🔴 顺序敏感且必须可回放（§8.3）：乘法在带上下限截断时不满足交换律，
     * 所以每一步都存 {@code step_order}，且 {@code output_snapshot} 里保留
     * <b>每一步之后的中间值</b>。R34 判的是这条链的<b>连乘积</b>
     * （{@code calc.adjustmentChainProduct} 落在 [0.6, 1.6]）。
     * MVP：{@code RealEstateAdjustmentChain}
     */
    ADJUSTMENT_CHAIN("ADJUSTMENT_CHAIN", "修正链"),

    /** 重置成本 / 重建成本口径解析 + 成新率三法。MVP：{@code BuildingCostBasisResolver} */
    COST_BASIS_RESOLVER("COST_BASIS_RESOLVER", "成本口径解析"),

    /**
     * 折现率构造，六参数逐项带依据（证监会《评估类第 1 号》，Schema 见 §8.4.1）
     *
     * <p>🔴 I3 <b>只有接口</b>。I16 实现 {@code WaccBuilder} / {@code CapRateBuilder}，
     * I22 实现 {@code RiskAdjustedRateBuilder}。
     */
    DISCOUNT_RATE_BUILDER("DISCOUNT_RATE_BUILDER", "折现率构造"),

    /**
     * 现金流序列引擎：预测五段（证监会《评估类第 2 号》，Schema 见 §8.4.2）+ 终值 + 折现 + 期中/期末开关
     *
     * <p>🔴 I3 <b>只有接口</b>。I17 实现 {@code FiveSegmentForecastEngine}。
     */
    CASH_FLOW_ENGINE("CASH_FLOW_ENGINE", "现金流引擎"),
    ;

    private final String code;
    private final String description;

    public static QlzgOperatorEnum of(String code) {
        for (QlzgOperatorEnum item : values()) {
            if (item.code.equals(code)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 算子码是否是这 6 个之一
     *
     * <p>🔴 与「本平台实现了没有」（Bean 注册表）是<b>两个不同的问题</b>，
     * 两句错误提示也完全不同：
     * <ol>
     *   <li>码不合法 → 方法实现类的 {@code requiredOperators()} 写错了，是<b>代码</b>缺陷；</li>
     *   <li>码合法但没实现 → 该算子归后续迭代（{@link #DISCOUNT_RATE_BUILDER} I16、
     *       {@link #CASH_FLOW_ENGINE} I17），是<b>版本</b>问题。</li>
     * </ol>
     * 合成一句「算子不可用」的话，前一种要开发去改代码，后一种等版本 ——
     * 而这两种人在评估机构里通常不是同一个人。
     */
    public static boolean isKnownCode(String code) {
        return of(code) != null;
    }

}
