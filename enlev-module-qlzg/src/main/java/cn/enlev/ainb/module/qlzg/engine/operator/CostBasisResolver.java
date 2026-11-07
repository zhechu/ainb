package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.enums.QlzgConditionRateMethodEnum;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 算子⑥：成本口径解析（§8.3）—— 重置成本 / 重建成本口径解析 + 成新率三法
 *
 * <h3>🔴 MVP 的实现只算<b>建筑物部分</b>，这是 §8.3 自己写的，不是偷工</h3>
 * §8.3 那一行的原文是「{@code BuildingCostBasisResolver}（房地产成本法的<b>建筑物部分</b>）」。
 * 土地价值不在里面：住宅抵押评估里土地是划拨或出让的国有建设用地，
 * 它的价值要么走基准地价（{@code benchmark_version} 那个参数就是它的版本锚）、
 * 要么由比较法的结果体现。
 * 🔴 所以本算子的输出<b>不是</b>「成本法的评估值」，而是「建筑物价值」——
 * 把它当成整份成本法结果的话，报告上的数会少掉土地那一块，
 * 而少掉的这块在量级上常常是标的价值的一半以上，
 * 且它既不为负也不为零，看起来完全像个正常结果。
 * 因此 {@link CostBasis#buildingValue()} 的命名里带着 {@code building}，
 * 调用方（{@code CostMethod}）要自己决定怎么处置土地部分，并把这个决定写进
 * {@code output_snapshot}。
 *
 * <h3>🔴 重置成本与重建成本是<b>两个</b>口径，必须留痕</h3>
 * 重置成本（replacement）= 用<b>现代</b>材料与工艺重造一个<b>等效</b>的；
 * 重建成本（reproduction）= 用<b>原</b>材料与工艺重造一个<b>一样</b>的。
 * 一栋 1930 年代的建筑，重建成本可能远高于重置成本。
 * {@code qlzg_param} 里 {@code replacement_cost} 这一个键<b>不区分</b>两者，
 * 所以口径只能由参数快照的 {@code basis} 那句话来承载。
 * 🔴 本算子把 {@code basis} 原样抄进 {@link CostBasis#replacementCostBasis()}，
 * 而不是自己造一句 —— 造出来的那句会是「重置成本单价 2,500 元/㎡」，
 * 它复述了数值而丢掉了口径，正是质询时要问的那一半。
 *
 * <p>MVP：{@code BuildingCostBasisResolver}。
 * 后续：{@code DeviceReplacementCostResolver}(I18) / {@code IntangibleCostResolver}(I21)。
 *
 * @author 走进新时代
 */
public interface CostBasisResolver extends QlzgOperator {

    /**
     * 解析成本口径并算出建筑物价值
     *
     * @param input 输入，见 {@link CostBasisInput}
     */
    CostBasis resolve(CostBasisInput input);

    /**
     * @param replacementCostUnit 重置成本单价（元/㎡），取自 PARAM {@code replacement_cost}，必填
     * @param replacementCostBasis 上面那个单价的取值依据，原样抄进输出，见接口注释
     * @param buildingArea        建筑面积（㎡），取自 SUBJECT_ATTR {@code building_area}，必填
     * @param conditionRateMethod 成新率三法之一，取自 PARAM {@code condition_rate_method}，必填
     * @param economicLife        经济寿命（年），PARAM。🔴 {@code YEAR} 档必填，另两档可空
     * @param builtYear           建成年份，SUBJECT_ATTR。🔴 {@code YEAR} 档必填
     * @param baseDate            🔴 评估基准日，取自 {@code qlzg_project.base_date}。
     *                            <b>不是</b> {@code LocalDate.now()}：用「今年」的话
     *                            同一份输入在跨年后跑出不同的成新率，而 D5 明令
     *                            时间只从 {@code base_date} 取
     * @param observedConditionRate 观察法直接给的成新率（0–1）。🔴 {@code OBSERVE} 档必填
     * @param restorationCost     修复费用（元，总额不是单价）。🔴 {@code RESTORATION_COST} 档必填
     */
    record CostBasisInput(BigDecimal replacementCostUnit,
                          String replacementCostBasis,
                          BigDecimal buildingArea,
                          QlzgConditionRateMethodEnum conditionRateMethod,
                          BigDecimal economicLife,
                          Integer builtYear,
                          LocalDate baseDate,
                          BigDecimal observedConditionRate,
                          BigDecimal restorationCost) {
    }

    /**
     * @param buildingReplacementCost 建筑物重置成本总额 = 单价 × 面积
     * @param conditionRate           成新率（0–1 的比率，🔴 不是百分数）。
     *                                存成 65 而不是 0.65 的话，建筑物价值会放大 100 倍，
     *                                而它是一个「看起来偏大但不荒谬」的数
     * @param buildingValue           建筑物价值 = 重置成本总额 × 成新率。
     *                                🔴 <b>不含土地</b>，见接口注释
     * @param conditionRateMethod     用了哪一档，进 {@code output_snapshot}
     * @param formulaText             算式文本，进 {@code qlzg_provenance.formula_text}。
     *                                🔴 恒非空：成本法在证券业务被问询时，
     *                                「你这个成新率怎么来的」是高频质疑点，
     *                                而回答它靠的是这句话不是那个数
     * @param replacementCostBasis    口径留痕，见接口注释
     */
    record CostBasis(BigDecimal buildingReplacementCost,
                     BigDecimal conditionRate,
                     BigDecimal buildingValue,
                     QlzgConditionRateMethodEnum conditionRateMethod,
                     String formulaText,
                     String replacementCostBasis) {
    }

}
