package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.enums.QlzgConditionRateMethodEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 算子⑥的房地产实现：建筑物重置成本 + 成新率三法
 *
 * <h3>🔴 本类<b>只</b>算建筑物部分，土地不在里面</h3>
 * 见 {@link CostBasisResolver} 的类注释：§8.3 给这个实现类的定位就是
 * 「房地产成本法的<b>建筑物部分</b>」。调用方（{@code CostMethod}）
 * 必须把「土地部分怎么处置」这个决定写进 {@code output_snapshot}。
 *
 * <h3>🔴 输入缺失一律抛 {@code IllegalArgumentException}，不抛业务错误码</h3>
 * 「选了年限法却没给经济寿命」是<b>用户</b>能修的，它应当在
 * {@code CostMethod} 里被 {@code CALCULATION_INPUT_REQUIRED} 拦下 ——
 * 那一层手里有方法名，能拼出「测算「成本法」缺少必需输入：economic_life」。
 * 走到本类还缺输入，说明上一层的校验漏了，是<b>代码</b>缺陷，
 * 给它一个业务错误码等于让用户为平台的 bug 负责。
 *
 * <h3>🔴 成新率一律收敛到 [0, 1]，但<b>收敛这件事要写进 formulaText</b></h3>
 * 年限法在「已使用年限 &gt; 经济寿命」时算出负数（一栋超期服役的房子），
 * 夹到 0 是对的 —— 建筑物价值为 0 意味着「这栋房子按年限法已经不值钱了」，
 * 而负的建筑物价值会被后面的加总当成一笔抵减，得到一份负的成本法结果。
 * 🔴 但夹完<b>不说</b>的话，评估师看到的是「成新率 0.0000」，
 * 他会以为自己填错了经济寿命。所以 {@code formulaText} 里要出现「已夹到下限 0」。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class BuildingCostBasisResolver extends QlzgRealEstateOperator implements CostBasisResolver {

    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    @Override
    public String operatorCode() {
        return QlzgOperatorEnum.COST_BASIS_RESOLVER.getCode();
    }

    @Override
    public CostBasis resolve(CostBasisInput input) {
        requireNonNull(input.replacementCostUnit(), "replacement_cost");
        requireNonNull(input.buildingArea(), "building_area");
        requireNonNull(input.conditionRateMethod(), "condition_rate_method");
        if (input.replacementCostUnit().signum() < 0 || input.buildingArea().signum() < 0) {
            throw new IllegalArgumentException("重置成本单价与建筑面积都不能为负数");
        }

        BigDecimal replacementCost = QlzgCalcNumbers.scale(
                input.replacementCostUnit().multiply(input.buildingArea()),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);

        ConditionRate rate = switch (input.conditionRateMethod()) {
            case YEAR -> yearMethod(input);
            case OBSERVE -> observeMethod(input);
            case RESTORATION_COST -> restorationCostMethod(input, replacementCost);
        };

        BigDecimal buildingValue = QlzgCalcNumbers.scale(replacementCost.multiply(rate.value()),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);
        String formulaText = "建筑物重置成本 = " + plain(input.replacementCostUnit()) + " 元/㎡ × "
                + plain(input.buildingArea()) + " ㎡ = " + plain(replacementCost) + " 元；"
                + rate.formula() + "；"
                + "建筑物价值 = " + plain(replacementCost) + " × " + plain(rate.value())
                + " = " + plain(buildingValue) + " 元"
                + "（不含土地，土地部分的处置见测算输出）";
        return new CostBasis(replacementCost, rate.value(), buildingValue,
                input.conditionRateMethod(), formulaText, input.replacementCostBasis());
    }

    /**
     * 年限法：成新率 = 1 − 已使用年限 / 经济寿命
     *
     * <p>🔴 已使用年限 = {@code base_date} 的年份 − {@code built_year}，
     * <b>不是</b>「今年 − 建成年」。见 {@link QlzgConditionRateMethodEnum#YEAR}。
     */
    private ConditionRate yearMethod(CostBasisInput input) {
        requireNonNull(input.economicLife(), "economic_life");
        requireNonNull(input.builtYear(), "built_year");
        requireNonNull(input.baseDate(), "base_date");
        if (input.economicLife().signum() <= 0) {
            throw new IllegalArgumentException("经济寿命必须大于 0，否则年限法的分母为零");
        }
        LocalDate baseDate = input.baseDate();
        int usedYears = baseDate.getYear() - input.builtYear();
        // 🔴 建成年份晚于基准日 = 数据错误（评估一个基准日之后才建成的房子）。
        //    夹到 0 而不是抛：在建工程是合法标的，它的「已使用年限」就是 0，
        //    而成新率 1.0 正是「全新」的正确表达
        int effectiveUsedYears = Math.max(usedYears, 0);
        BigDecimal used = BigDecimal.valueOf(effectiveUsedYears);
        BigDecimal raw = ONE.subtract(QlzgCalcNumbers.divide(used, input.economicLife(),
                QlzgCalcNumbers.INTERMEDIATE_SCALE));
        return clamp(raw, "成新率（年限法）= 1 − 已使用年限 " + effectiveUsedYears
                + " / 经济寿命 " + plain(input.economicLife()),
                usedYears < 0 ? "（建成年份 " + input.builtYear() + " 晚于评估基准日 "
                        + baseDate + "，已使用年限按 0 计）" : null);
    }

    /** 观察法：评估师直接给的成新率 */
    private ConditionRate observeMethod(CostBasisInput input) {
        requireNonNull(input.observedConditionRate(), "observed_condition_rate");
        return clamp(input.observedConditionRate(),
                "成新率（观察法）= 评估师现场勘察直接给出 " + plain(input.observedConditionRate()), null);
    }

    /**
     * 修复费用法：成新率 = 1 − 修复费用 / 重置成本<b>总额</b>
     *
     * <p>🔴 分母是总额不是单价，见 {@link QlzgConditionRateMethodEnum#RESTORATION_COST}
     */
    private ConditionRate restorationCostMethod(CostBasisInput input, BigDecimal replacementCost) {
        requireNonNull(input.restorationCost(), "restoration_cost");
        if (replacementCost.signum() == 0) {
            throw new IllegalArgumentException("重置成本总额为零，修复费用法算不出成新率："
                    + "请检查重置成本单价与建筑面积是否都填了");
        }
        BigDecimal raw = ONE.subtract(QlzgCalcNumbers.divide(input.restorationCost(), replacementCost,
                QlzgCalcNumbers.INTERMEDIATE_SCALE));
        return clamp(raw, "成新率（修复费用法）= 1 − 修复费用 " + plain(input.restorationCost())
                + " 元 / 重置成本总额 " + plain(replacementCost) + " 元", null);
    }

    /**
     * 夹到 [0, 1]，并在夹了的时候把这件事写进算式
     *
     * @param note 追加在算式后面的一句话，可为 {@code null}
     */
    private ConditionRate clamp(BigDecimal raw, String formula, String note) {
        BigDecimal value = raw;
        String clamped = null;
        if (value.compareTo(ZERO) < 0) {
            value = ZERO;
            clamped = "（原值 " + plain(raw) + " 为负，已夹到下限 0：按本法这栋建筑物已无残余价值）";
        } else if (value.compareTo(ONE) > 0) {
            value = ONE;
            clamped = "（原值 " + plain(raw) + " 大于 1，已夹到上限 1：成新率不可能超过全新）";
        }
        StringBuilder sb = new StringBuilder(formula);
        if (clamped != null) {
            sb.append(' ').append(clamped);
        }
        if (note != null) {
            sb.append(' ').append(note);
        }
        sb.append(" = ").append(plain(QlzgCalcNumbers.scale(value, QlzgCalcNumbers.RATE_SCALE)));
        return new ConditionRate(QlzgCalcNumbers.scale(value, QlzgCalcNumbers.RATE_SCALE), sb.toString());
    }

    private static void requireNonNull(Object value, String key) {
        if (value == null) {
            throw new IllegalArgumentException("成本口径解析缺少输入「" + key + "」："
                    + "调用方应当已用 CALCULATION_INPUT_REQUIRED 拦下它");
        }
    }

    private static String plain(BigDecimal value) {
        return QlzgCalcNumbers.plain(value);
    }

    /**
     * @param value   成新率，已收敛到 [0, 1]，精度 {@link QlzgCalcNumbers#RATE_SCALE}
     * @param formula 算式文本，🔴 夹到上下限时<b>必须</b>说出来，见类注释
     */
    private record ConditionRate(BigDecimal value, String formula) {
    }

}
