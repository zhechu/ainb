package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.engine.operator.CostBasisResolver;
import cn.enlev.ainb.module.qlzg.engine.operator.RatioCalculator;
import cn.enlev.ainb.module.qlzg.enums.QlzgConditionRateMethodEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgSubjectTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_INPUT_REQUIRED;

/**
 * 假设开发法（§8.5 的 MVP 四法之一）—— MVP 实现<b>静态法</b>这一支
 *
 * <h3>算式</h3>
 * <pre>
 * 评估值 = 开发完成后的价值
 *        − 建筑物开发成本（= 重置成本单价 × 建筑面积，按全新计）
 *        − 销售税费（= 开发完成后的价值 × 销售税费率）
 *        − 开发利润（= 开发完成后的价值 × 开发利润率）
 * </pre>
 *
 * <h3>🔴 建筑物开发成本走 {@link CostBasisResolver}，成新率<b>恒取 1.0</b></h3>
 * §8.5 给本方法声明的算子是「Ratio + CostBasisResolver」，
 * 而它用成本算子的地方就是这一项：假设开发法算的是<b>待开发</b>的标的，
 * 开发完成之后的建筑物是<b>全新</b>的，所以它的开发成本等于全新状态下的重置成本。
 * 🔴 因此这里传 {@code OBSERVE} + {@code observedConditionRate = 1.0}，
 * 而不是让评估师去填成新率 —— 让他填的话他会填标的<b>当前</b>的成新率
 * （例如 0.6），那会把一栋待建的楼按六成新计价，
 * 于是「开发成本」被低估、评估值被高估，而报告上看不出任何异常。
 * 这个 1.0 <b>不是</b>一个偷来的默认值，它是本方法的一个前提假设，
 * 所以它进 {@code disclosures}（{@code condition_rate_assumption}）。
 *
 * <h3>🔴 动态法（逐年折现）<b>不在</b>本类，它要等 {@code CashFlowEngine}（I17）</h3>
 * 静态法把利息与利润按<b>比率</b>一次扣掉，动态法逐年折现。
 * 两者的差别在开发期长的标的上很大（三年期的项目，静态法会少算利息），
 * 而本类<b>不</b>自己写折现循环 —— 理由与 {@code IncomeApproachMethod}
 * 不自己写报酬资本化完全相同：那会造出第二个现金流引擎。
 *
 * <h3>🔴 结果为负时<b>不</b>夹到 0</h3>
 * 「开发完成后的价值还不够覆盖成本 + 税费 + 利润」是一个<b>真实的</b>结论
 * （例如限价地上的高价房源），它意味着这个标的按当前规划<b>不值得开发</b>。
 * 夹到 0 会把它变成「这个标的不值钱」，而两句话对委托方的决策意义完全不同 ——
 * 前者要他改规划或退地，后者要他降价卖。
 * 🔴 所以负值原样落库，并在 {@code disclosures.negative_value} 里说明。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class HypotheticalDevelopmentMethod implements ValuationMethod {

    private static final String PARAM_REPLACEMENT_COST = "replacement_cost";
    private static final String PARAM_TAX_FEE_RATE = "development_tax_fee_rate";
    private static final String PARAM_PROFIT_RATE = "development_profit_rate";

    private static final String ATTR_DEVELOPED_VALUE = "developed_value";
    private static final String ATTR_BUILDING_AREA = "building_area";

    private static final List<String> REQUIRED_OPERATORS = List.of(
            QlzgOperatorEnum.RATIO_CALCULATOR.getCode(),
            QlzgOperatorEnum.COST_BASIS_RESOLVER.getCode());

    private static final List<String> REQUIRED_PARAM_KEYS =
            List.of(PARAM_REPLACEMENT_COST, PARAM_TAX_FEE_RATE, PARAM_PROFIT_RATE);

    private static final Set<String> REQUIRED_SUBJECT_ATTRS =
            new LinkedHashSet<>(List.of(ATTR_DEVELOPED_VALUE, ATTR_BUILDING_AREA));

    @Resource
    private QlzgCategoryService categoryService;

    // 🔴 下面这几个字段名是【实现类的 Bean 名】，那是限定符不是冗余：
    //    第二个实现落地的那天，按类型注入会挑不出来。理由见 QlzgOperator 的类注释
    @Resource
    private RatioCalculator unitPriceRatioCalculator;

    @Resource
    private CostBasisResolver buildingCostBasisResolver;

    @Override
    public String methodCode() {
        return QlzgValuationMethodEnum.HYPOTHETICAL_DEVELOPMENT.getCode();
    }

    @Override
    public List<String> requiredOperators() {
        return REQUIRED_OPERATORS;
    }

    @Override
    public boolean supports(String categoryCode) {
        if (categoryCode == null) {
            return false;
        }
        QlzgCategoryDO category = categoryService.getVisibleCategory(categoryCode);
        return QlzgSubjectTypeEnum.REAL_ESTATE.getType().equals(category.getSubjectType());
    }

    @Override
    public List<String> requiredParamKeys() {
        return REQUIRED_PARAM_KEYS;
    }

    @Override
    public Set<String> requiredSubjectAttrs() {
        return REQUIRED_SUBJECT_ATTRS;
    }

    @Override
    public CalcResult calculate(CalcContext ctx) {
        String methodName = QlzgValuationMethodEnum.HYPOTHETICAL_DEVELOPMENT.getDescription();
        List<String> missing = ctx.missingInputs(REQUIRED_PARAM_KEYS, REQUIRED_SUBJECT_ATTRS);
        if (!missing.isEmpty()) {
            throw exception(CALCULATION_INPUT_REQUIRED, methodName, String.join("、", missing));
        }

        BigDecimal developedValue = ctx.attrNum(ATTR_DEVELOPED_VALUE);
        BigDecimal buildingArea = ctx.attrNum(ATTR_BUILDING_AREA);
        BigDecimal taxFeeRate = ctx.paramNum(PARAM_TAX_FEE_RATE);
        BigDecimal profitRate = ctx.paramNum(PARAM_PROFIT_RATE);

        // 🔴 成新率恒 1.0，见类注释
        CostBasisResolver.CostBasis costBasis = buildingCostBasisResolver.resolve(
                new CostBasisResolver.CostBasisInput(
                        ctx.paramNum(PARAM_REPLACEMENT_COST),
                        ctx.paramBasis(PARAM_REPLACEMENT_COST),
                        buildingArea,
                        QlzgConditionRateMethodEnum.OBSERVE,
                        null, null, ctx.getBaseDate(), BigDecimal.ONE, null));
        BigDecimal developmentCost = costBasis.buildingReplacementCost();

        List<CalcResult.Step> steps = new ArrayList<>(5);
        steps.add(new CalcResult.Step(1, "developed_value", "开发完成后的价值",
                "开发完成后的价值 = " + QlzgCalcNumbers.plain(developedValue) + " 元（评估师申报）",
                developedValue));
        steps.add(new CalcResult.Step(2, "development_cost", "建筑物开发成本",
                "建筑物开发成本 = 重置成本单价 × 建筑面积 = "
                        + QlzgCalcNumbers.plain(developmentCost) + " 元（按全新计，成新率 1.0）",
                developmentCost));

        BigDecimal taxFee = QlzgCalcNumbers.scale(developedValue.multiply(taxFeeRate),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);
        steps.add(new CalcResult.Step(3, "tax_and_fee", "销售税费",
                "销售税费 = 开发完成后的价值 " + QlzgCalcNumbers.plain(developedValue)
                        + " 元 × 销售税费率 " + QlzgCalcNumbers.plain(taxFeeRate) + " = "
                        + QlzgCalcNumbers.plain(taxFee) + " 元",
                taxFee));

        BigDecimal profit = QlzgCalcNumbers.scale(developedValue.multiply(profitRate),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);
        steps.add(new CalcResult.Step(4, "development_profit", "开发利润",
                "开发利润 = 开发完成后的价值 " + QlzgCalcNumbers.plain(developedValue)
                        + " 元 × 开发利润率 " + QlzgCalcNumbers.plain(profitRate) + " = "
                        + QlzgCalcNumbers.plain(profit) + " 元",
                profit));

        BigDecimal raw = developedValue.subtract(developmentCost).subtract(taxFee).subtract(profit);
        BigDecimal resultValue = QlzgCalcNumbers.scale(raw, QlzgCalcNumbers.RESULT_SCALE);
        steps.add(new CalcResult.Step(5, "result_value", "评估值",
                "评估值 = " + QlzgCalcNumbers.plain(developedValue) + " − "
                        + QlzgCalcNumbers.plain(developmentCost) + " − "
                        + QlzgCalcNumbers.plain(taxFee) + " − " + QlzgCalcNumbers.plain(profit)
                        + " = " + QlzgCalcNumbers.plain(resultValue) + " 元",
                resultValue));

        RatioCalculator.RatioResult unitPriceRatio = unitPriceRatioCalculator.ratio(
                resultValue, buildingArea, "单价 = 假设开发法评估值 / 建筑面积");
        BigDecimal unitPrice = null;
        if (unitPriceRatio.applicable()) {
            // 🔴 负单价是合法结果（结果为负时），RatioCalculator 只对负<b>分母</b>判不可用
            unitPrice = QlzgCalcNumbers.scale(unitPriceRatio.value(), QlzgCalcNumbers.INTERMEDIATE_SCALE);
        }

        Map<String, Object> disclosures = new LinkedHashMap<>(6);
        disclosures.put("development_kind", "STATIC");
        disclosures.put("development_kind_note", "本测算走静态法：利息与利润按比率一次扣掉，"
                + "不逐年折现。开发期长的标的上静态法会少算利息，动态法需要现金流引擎，归 I17");
        disclosures.put("condition_rate_assumption", "建筑物开发成本按全新计（成新率 1.0）："
                + "假设开发法的标的是待开发状态，开发完成后的建筑物是全新的。"
                + "这不是标的当前的成新率，不要拿它去核对现场勘察结论");
        disclosures.put("investment_interest_excluded", "静态法未单列投资利息，"
                + "它隐含在开发利润率里；若机构的利润率口径不含利息，须自行加回");
        disclosures.put("land_excluded", "建筑物开发成本只含建筑物，不含土地取得成本："
                + "假设开发法算出的评估值是「土地 + 待开发状态」的价值，"
                + "而土地取得成本是本式的「结果」不是「输入」，把它当输入扣一次就重复了");
        if (resultValue.signum() < 0) {
            disclosures.put("negative_value", "评估值为负（" + QlzgCalcNumbers.plain(resultValue)
                    + " 元）：开发完成后的价值不足以覆盖开发成本 + 销售税费 + 开发利润，"
                    + "意味着这个标的按当前规划不值得开发。这是一个真实结论，不是计算错误，"
                    + "本方法不把它夹到 0");
        }
        if (!unitPriceRatio.applicable()) {
            disclosures.put("unit_price_skipped", unitPriceRatio.reason());
        }

        return CalcResult.builder()
                .resultValue(resultValue)
                .unitPrice(unitPrice)
                .formulaText("假设开发法（静态法）：开发完成后的价值 "
                        + QlzgCalcNumbers.plain(developedValue) + " 元 − 建筑物开发成本 "
                        + QlzgCalcNumbers.plain(developmentCost) + " 元 − 销售税费 "
                        + QlzgCalcNumbers.plain(taxFee) + " 元 − 开发利润 "
                        + QlzgCalcNumbers.plain(profit) + " 元 = "
                        + QlzgCalcNumbers.plain(resultValue) + " 元")
                .steps(steps)
                .disclosures(disclosures)
                .build();
    }

}
