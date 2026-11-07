package cn.enlev.ainb.module.qlzg.engine.operator;

/**
 * 算子④：折现率构造（§8.3、§8.4.1）—— 六参数逐项带依据
 *
 * <h3>🔴 I3 <b>只有接口</b>，且接口里<b>只有一个身份方法</b>，这也是刻意的</h3>
 * §8.3 要求「接口在 I3 就全部定义 —— 因为 4 个 MVP 方法的 {@code CalcContext}
 * 签名里已经要引用它们，晚定义就要改签名」。但「定义接口」与「定义 {@code build(...)}
 * 的签名」是两件事：
 * <ul>
 *   <li>本接口在 I3 定义 → {@code QlzgOperatorEnum.DISCOUNT_RATE_BUILDER} 这个<b>码</b>
 *       在 I3 就存在 → {@code requiredOperators()} 的取值域在 I3 就封闭了；</li>
 *   <li>{@code build(...)} 的入参出参<b>不</b>在 I3 定义 —— 六参数的真实结构
 *       （卸载 β 与再加载 β 的区分、可比公司样本集 ID、特定风险报酬率的子项拆分）
 *       要到 I16 拿到 {@code qlzg_discount_rate} 的写路径时才定得下来。
 *       🔴 现在定，等 I16 必然要改；而<b>改接口比加接口贵</b>：
 *       改一个方法签名要同时动全部实现类与全部调用点，
 *       而加一个方法只需要动实现类。</li>
 * </ul>
 *
 * <h3>🔴 所以 I16 要往这里加的是<b>方法</b>，不是新接口</h3>
 * 已经想清楚的形状（§8.4.1 的「输出」那一行）：入参是六个
 * {@code DiscountRateParam}（每个带 {@code paramKey} / 值 / {@code provenanceId} /
 * 特定风险报酬率的<b>子项拆分</b>），出参是 {@code WACC} 或 {@code CostOfEquity}
 * 二选一（由「折现的是 FCFF 还是 FCFE」决定），并写一行 {@code qlzg_discount_rate}。
 * 🔴 「一经确定不得随意变更」的落地方式与参数一样：走 {@code qlzg_param_snapshot} 冻结，
 * 变更需写 {@code change_reason} 并留痕 —— <b>不要</b>另造一套变更机制。
 *
 * <p>实现：{@code WaccBuilder}(I16) / {@code CapRateBuilder}(I16)
 * / {@code RiskAdjustedRateBuilder}(I22)。
 *
 * @author 走进新时代
 */
public interface DiscountRateBuilder extends QlzgOperator {
}
