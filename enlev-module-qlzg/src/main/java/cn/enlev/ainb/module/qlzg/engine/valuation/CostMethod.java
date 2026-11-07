package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.engine.operator.CostBasisResolver;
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
 * 成本法（§8.5 的 MVP 四法之一）
 *
 * <h3>算式</h3>
 * <ol>
 *   <li>建筑物重置成本总额 = 重置成本单价 × 建筑面积；</li>
 *   <li>成新率，按 {@code condition_rate_method} 三档之一算（{@link CostBasisResolver}）；</li>
 *   <li>评估值 = 建筑物重置成本总额 × 成新率。</li>
 * </ol>
 *
 * <h3>🔴🔴 本方法算出来的是<b>建筑物价值</b>，不含土地 —— 而它被<b>当作</b>评估值落库</h3>
 * §8.3 给 {@code BuildingCostBasisResolver} 的定位就是「房地产成本法的<b>建筑物部分</b>」，
 * 所以 {@code result_value} 里确实只有建筑物。
 * 🔴 这不是漏做，但它是本方法<b>最容易被误用</b>的一点，因此处置是强制披露而不是悄悄算：
 * {@code output_snapshot.disclosures.land_excluded} 恒非空，写明「本值不含土地」。
 * I3-d 的综合环节读到成本法这一路时，那句话会跟着进「参数依据」sheet。
 *
 * <p>为什么不自己去算土地：住宅用地的土地价值要么走基准地价
 * （{@code benchmark_version} 那个参数就是它的版本锚，而基准地价表<b>不在本仓</b>，
 * 它是一份需要按城市、按用途、按级别查的外部数据），
 * 要么由比较法的结果体现（而比较法本身就含地价）。
 * 🔴 自己造一个「土地价值 = 建筑面积 × 某个比例」的算法，
 * 得到的是一份看着完整、实际上把地价估成了零头报告 ——
 * 而在住宅里地价常常占价值的一半以上。
 * 少一块但<b>说清楚</b>少了一块，比多一块但<b>说不清</b>那一块怎么来的安全得多。
 *
 * <h3>🔴 三档成新率要求的输入不一样，这个「动态必需」不能写进 {@link #requiredSubjectAttrs()}</h3>
 * 那个方法是<b>静态声明</b>，装配期用它去 {@code freeze} 的 {@code requiredKeys}
 * 与 {@code CALCULATION_INPUT_REQUIRED} 的预检。
 * 而 {@code economic_life}（年限法）/ {@code observed_condition_rate}（观察法）
 * / {@code restoration_cost}（修复费用法）三个里<b>只有一个</b>会被用到，
 * 静态声明全部三个的话，选了观察法的评估师会被要求去填经济寿命 ——
 * 而他不填是对的。
 * 🔴 所以动态那一份在 {@link #calculate} 里判，判据是
 * {@link QlzgConditionRateMethodEnum#requiredInputKey()}（<b>一份</b>来源，
 * 前端按同一个方法渲染表单必填标记）。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class CostMethod implements ValuationMethod {

    private static final String PARAM_REPLACEMENT_COST = "replacement_cost";
    private static final String PARAM_CONDITION_RATE_METHOD = "condition_rate_method";
    private static final String PARAM_ECONOMIC_LIFE = "economic_life";

    private static final String ATTR_BUILDING_AREA = "building_area";
    private static final String ATTR_BUILT_YEAR = "built_year";
    private static final String ATTR_OBSERVED_CONDITION_RATE = "observed_condition_rate";
    private static final String ATTR_RESTORATION_COST = "restoration_cost";

    private static final List<String> REQUIRED_OPERATORS =
            List.of(QlzgOperatorEnum.COST_BASIS_RESOLVER.getCode());

    private static final List<String> REQUIRED_PARAM_KEYS =
            List.of(PARAM_REPLACEMENT_COST, PARAM_CONDITION_RATE_METHOD);

    private static final Set<String> REQUIRED_SUBJECT_ATTRS =
            new LinkedHashSet<>(List.of(ATTR_BUILDING_AREA));

    @Resource
    private QlzgCategoryService categoryService;

    // 🔴 下面这几个字段名是【实现类的 Bean 名】，那是限定符不是冗余：
    //    第二个实现落地的那天，按类型注入会挑不出来。理由见 QlzgOperator 的类注释
    @Resource
    private CostBasisResolver buildingCostBasisResolver;

    @Override
    public String methodCode() {
        return QlzgValuationMethodEnum.COST.getCode();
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
        String methodName = QlzgValuationMethodEnum.COST.getDescription();
        List<String> missing = ctx.missingInputs(REQUIRED_PARAM_KEYS, REQUIRED_SUBJECT_ATTRS);
        if (!missing.isEmpty()) {
            throw exception(CALCULATION_INPUT_REQUIRED, methodName, String.join("、", missing));
        }

        String methodCode = ctx.paramStr(PARAM_CONDITION_RATE_METHOD);
        QlzgConditionRateMethodEnum rateMethod = QlzgConditionRateMethodEnum.of(methodCode);
        if (rateMethod == null) {
            throw exception(CALCULATION_INPUT_REQUIRED, methodName,
                    PARAM_CONDITION_RATE_METHOD + "（已填「" + methodCode + "」，但它不是"
                            + "年限法 / 观察法 / 修复费用法之一）");
        }

        // 🔴 动态必需输入，见类注释
        List<String> dynamicParams = new ArrayList<>(2);
        Set<String> dynamicAttrs = new LinkedHashSet<>(2);
        String dynamicKey = rateMethod.requiredInputKey();
        if (PARAM_ECONOMIC_LIFE.equals(dynamicKey)) {
            dynamicParams.add(PARAM_ECONOMIC_LIFE);
            dynamicAttrs.add(ATTR_BUILT_YEAR);
        } else if (ATTR_OBSERVED_CONDITION_RATE.equals(dynamicKey)) {
            dynamicAttrs.add(ATTR_OBSERVED_CONDITION_RATE);
        } else {
            dynamicAttrs.add(ATTR_RESTORATION_COST);
        }
        List<String> dynamicMissing = ctx.missingInputs(dynamicParams, dynamicAttrs);
        if (rateMethod == QlzgConditionRateMethodEnum.YEAR && ctx.getBaseDate() == null) {
            dynamicMissing.add("base_date（项目没有评估基准日，年限法算不出已使用年限）");
        }
        if (!dynamicMissing.isEmpty()) {
            throw exception(CALCULATION_INPUT_REQUIRED, methodName + "（" + rateMethod.getDescription()
                    + "）", String.join("、", dynamicMissing));
        }

        CostBasisResolver.CostBasis basis = buildingCostBasisResolver.resolve(
                new CostBasisResolver.CostBasisInput(
                        ctx.paramNum(PARAM_REPLACEMENT_COST),
                        ctx.paramBasis(PARAM_REPLACEMENT_COST),
                        ctx.attrNum(ATTR_BUILDING_AREA),
                        rateMethod,
                        ctx.paramNum(PARAM_ECONOMIC_LIFE),
                        ctx.attrInt(ATTR_BUILT_YEAR),
                        ctx.getBaseDate(),
                        ctx.attrNum(ATTR_OBSERVED_CONDITION_RATE),
                        ctx.attrNum(ATTR_RESTORATION_COST)));

        List<CalcResult.Step> steps = new ArrayList<>(3);
        steps.add(new CalcResult.Step(1, "building_replacement_cost", "建筑物重置成本总额",
                "建筑物重置成本总额 = " + QlzgCalcNumbers.plain(basis.buildingReplacementCost()) + " 元",
                basis.buildingReplacementCost()));
        steps.add(new CalcResult.Step(2, "condition_rate", "成新率（" + rateMethod.getDescription() + "）",
                basis.formulaText(), basis.conditionRate()));
        BigDecimal resultValue = QlzgCalcNumbers.scale(basis.buildingValue(),
                QlzgCalcNumbers.RESULT_SCALE);
        steps.add(new CalcResult.Step(3, "result_value", "评估值（建筑物）",
                "评估值 = 建筑物重置成本总额 " + QlzgCalcNumbers.plain(basis.buildingReplacementCost())
                        + " 元 × 成新率 " + QlzgCalcNumbers.plain(basis.conditionRate()) + " = "
                        + QlzgCalcNumbers.plain(resultValue) + " 元（不含土地）",
                resultValue));

        BigDecimal buildingArea = ctx.attrNum(ATTR_BUILDING_AREA);
        BigDecimal unitPrice = QlzgCalcNumbers.scale(
                QlzgCalcNumbers.divide(resultValue, buildingArea, QlzgCalcNumbers.INTERMEDIATE_SCALE),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);

        Map<String, Object> disclosures = new LinkedHashMap<>(4);
        // 🔴 恒非空，见类注释
        disclosures.put("land_excluded", "本值只含建筑物，不含土地。土地价值须走基准地价法"
                + "（版本锚：benchmark_version）或由市场比较法的结果体现，本平台 I3 不自行估算地价");
        disclosures.put("condition_rate_method", rateMethod.getMethod());
        disclosures.put("condition_rate_method_description", rateMethod.getDescription());
        disclosures.put("replacement_cost_basis",
                basis.replacementCostBasis() == null || basis.replacementCostBasis().isBlank()
                        ? "（未提供依据）" : basis.replacementCostBasis());

        return CalcResult.builder()
                .resultValue(resultValue)
                .unitPrice(unitPrice)
                .formulaText("成本法：" + basis.formulaText())
                .steps(steps)
                .disclosures(disclosures)
                .build();
    }

}
