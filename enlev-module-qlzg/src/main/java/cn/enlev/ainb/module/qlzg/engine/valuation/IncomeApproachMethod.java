package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.engine.operator.RatioCalculator;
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
 * 收益法（§8.5 的 MVP 四法之一）—— MVP 实现<b>直接资本化</b>这一支
 *
 * <h3>算式</h3>
 * <ol>
 *   <li>有效毛收入 = 年潜在毛收入 × (1 − 空置率)；</li>
 *   <li>年净收益 = 有效毛收入 × (1 − 运营费用率)；</li>
 *   <li>评估值 = 年净收益 / 资本化率；</li>
 *   <li>单价 = 评估值 / 建筑面积。</li>
 * </ol>
 *
 * <h3>🔴 报酬资本化（DCF）<b>不在</b>本类里，它要等 {@code CashFlowEngine}（I17）</h3>
 * {@code QlzgValuationMethodEnum#INCOME_APPROACH} 的描述写的是
 * 「收益法（直接资本化 + 报酬资本化）」，而 §8.3 明写 {@code CashFlowEngine}
 * 在 MVP <b>不实现</b>。所以 I3 只有直接资本化这一支。
 * 🔴 <b>不要</b>在本类里自己写一个逐年折现的循环来「补上」报酬资本化：
 * 那会造出第二个现金流引擎，而 I17 的 {@code FiveSegmentForecastEngine}
 * 要处理的是预测五段 + 终值 + 期中/期末开关，与一个临时循环完全不是一回事。
 * 两支共用一个 {@code method_code}，I17 落地时要按 {@code switches} 里的开关分流，
 * 而不是新增方法码。
 *
 * <h3>🔴 资本化率来自 {@code qlzg_param}，不是折现率</h3>
 * §8.3 给 {@code DiscountRateBuilder} 的 MVP 那一格写的就是这句话：
 * 「房地产抵押以直接资本化率为主，走 {@code qlzg_param}」。
 * 所以本方法<b>不</b>声明 {@code DISCOUNT_RATE_BUILDER}。
 * 🔴 资本化率与折现率不是一回事（前者含了「收益永续 + 无增长」这个假设），
 * 混用会让一个 6% 的资本化率被当成 6% 的折现率，
 * 而两者在 30 年收益期上的结果差一倍以上。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class IncomeApproachMethod implements ValuationMethod {

    private static final String PARAM_CAPITALIZATION_RATE = "capitalization_rate";
    private static final String PARAM_VACANCY_RATE = "vacancy_rate";
    private static final String PARAM_OPERATING_EXPENSE_RATIO = "operating_expense_ratio";

    private static final String ATTR_ANNUAL_POTENTIAL_INCOME = "annual_potential_income";
    private static final String ATTR_BUILDING_AREA = "building_area";

    private static final List<String> REQUIRED_OPERATORS =
            List.of(QlzgOperatorEnum.RATIO_CALCULATOR.getCode());

    private static final List<String> REQUIRED_PARAM_KEYS = List.of(
            PARAM_CAPITALIZATION_RATE, PARAM_VACANCY_RATE, PARAM_OPERATING_EXPENSE_RATIO);

    private static final Set<String> REQUIRED_SUBJECT_ATTRS =
            new LinkedHashSet<>(List.of(ATTR_ANNUAL_POTENTIAL_INCOME, ATTR_BUILDING_AREA));

    @Resource
    private QlzgCategoryService categoryService;

    // 🔴 下面这几个字段名是【实现类的 Bean 名】，那是限定符不是冗余：
    //    第二个实现落地的那天，按类型注入会挑不出来。理由见 QlzgOperator 的类注释
    @Resource
    private RatioCalculator unitPriceRatioCalculator;

    @Override
    public String methodCode() {
        return QlzgValuationMethodEnum.INCOME_APPROACH.getCode();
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
        String methodName = QlzgValuationMethodEnum.INCOME_APPROACH.getDescription();
        List<String> missing = ctx.missingInputs(REQUIRED_PARAM_KEYS, REQUIRED_SUBJECT_ATTRS);
        if (!missing.isEmpty()) {
            throw exception(CALCULATION_INPUT_REQUIRED, methodName, String.join("、", missing));
        }

        BigDecimal potentialIncome = ctx.attrNum(ATTR_ANNUAL_POTENTIAL_INCOME);
        BigDecimal vacancyRate = ctx.paramNum(PARAM_VACANCY_RATE);
        BigDecimal opexRatio = ctx.paramNum(PARAM_OPERATING_EXPENSE_RATIO);
        BigDecimal capRate = ctx.paramNum(PARAM_CAPITALIZATION_RATE);
        if (capRate.signum() <= 0) {
            // 🔴 资本化率为 0 时第 3 步是除零。param_schema 给它声明了 [0.01, 0.30] 的范围，
            //    走到这里说明有人绕过校验写了库（或直接改了快照）
            throw exception(CALCULATION_INPUT_REQUIRED, methodName,
                    PARAM_CAPITALIZATION_RATE + "（已填 " + QlzgCalcNumbers.plain(capRate)
                            + "，但资本化率必须大于 0，否则直接资本化法除零）");
        }

        List<CalcResult.Step> steps = new ArrayList<>(4);
        BigDecimal effectiveGrossIncome = QlzgCalcNumbers.scale(
                potentialIncome.multiply(BigDecimal.ONE.subtract(vacancyRate)),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);
        steps.add(new CalcResult.Step(1, "effective_gross_income", "有效毛收入",
                "有效毛收入 = 年潜在毛收入 " + QlzgCalcNumbers.plain(potentialIncome)
                        + " 元 × (1 − 空置率 " + QlzgCalcNumbers.plain(vacancyRate) + ") = "
                        + QlzgCalcNumbers.plain(effectiveGrossIncome) + " 元",
                effectiveGrossIncome));

        BigDecimal netIncome = QlzgCalcNumbers.scale(
                effectiveGrossIncome.multiply(BigDecimal.ONE.subtract(opexRatio)),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);
        steps.add(new CalcResult.Step(2, "net_operating_income", "年净收益",
                "年净收益 = 有效毛收入 " + QlzgCalcNumbers.plain(effectiveGrossIncome)
                        + " 元 × (1 − 运营费用率 " + QlzgCalcNumbers.plain(opexRatio) + ") = "
                        + QlzgCalcNumbers.plain(netIncome) + " 元",
                netIncome));

        BigDecimal resultValue = QlzgCalcNumbers.scale(
                netIncome.divide(capRate, QlzgCalcNumbers.INTERMEDIATE_SCALE, QlzgCalcNumbers.ROUNDING),
                QlzgCalcNumbers.RESULT_SCALE);
        steps.add(new CalcResult.Step(3, "result_value", "评估值（直接资本化）",
                "评估值 = 年净收益 " + QlzgCalcNumbers.plain(netIncome) + " 元 / 资本化率 "
                        + QlzgCalcNumbers.plain(capRate) + " = "
                        + QlzgCalcNumbers.plain(resultValue) + " 元",
                resultValue));

        BigDecimal buildingArea = ctx.attrNum(ATTR_BUILDING_AREA);
        RatioCalculator.RatioResult unitPriceRatio = unitPriceRatioCalculator.ratio(
                resultValue, buildingArea, "单价 = 收益法评估值 / 建筑面积");
        BigDecimal unitPrice = unitPriceRatio.applicable() ? unitPriceRatio.value() : null;
        if (unitPrice != null) {
            unitPrice = QlzgCalcNumbers.scale(unitPrice, QlzgCalcNumbers.INTERMEDIATE_SCALE);
            steps.add(new CalcResult.Step(4, "unit_price", "单价",
                    unitPriceRatio.basisLabel() + " = " + QlzgCalcNumbers.plain(unitPrice) + " 元/㎡",
                    unitPrice));
        }

        Map<String, Object> disclosures = new LinkedHashMap<>(4);
        disclosures.put("capitalization_kind", "DIRECT_CAPITALIZATION");
        disclosures.put("capitalization_kind_note", "本测算走直接资本化，隐含「收益永续且无增长」这个假设；"
                + "报酬资本化（逐年折现）需要现金流引擎，归 I17");
        if (!unitPriceRatio.applicable()) {
            disclosures.put("unit_price_skipped", unitPriceRatio.reason());
        }
        disclosures.put("capitalization_rate_basis", orNone(ctx.paramBasis(PARAM_CAPITALIZATION_RATE)));

        return CalcResult.builder()
                .resultValue(resultValue)
                .unitPrice(unitPrice)
                .formulaText("收益法（直接资本化）：年潜在毛收入 "
                        + QlzgCalcNumbers.plain(potentialIncome) + " 元 × (1 − 空置率 "
                        + QlzgCalcNumbers.plain(vacancyRate) + ") × (1 − 运营费用率 "
                        + QlzgCalcNumbers.plain(opexRatio) + ") = 年净收益 "
                        + QlzgCalcNumbers.plain(netIncome) + " 元 ÷ 资本化率 "
                        + QlzgCalcNumbers.plain(capRate) + " = "
                        + QlzgCalcNumbers.plain(resultValue) + " 元")
                .steps(steps)
                .disclosures(disclosures)
                .build();
    }

    private static String orNone(String value) {
        return value == null || value.isBlank() ? "（未提供依据）" : value;
    }

}
