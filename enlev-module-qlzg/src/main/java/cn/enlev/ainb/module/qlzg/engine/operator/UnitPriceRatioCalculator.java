package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;

/**
 * 算子②的房地产实现：单价 = 总价 / 建筑面积
 *
 * <h3>🔴 精度取 {@link QlzgCalcNumbers#INTERMEDIATE_SCALE}（8 位），不是 2 位</h3>
 * 单价在报告上显示两位小数，但它在测算链路里是<b>中间量</b>：
 * 比较法要先对每条案例的单价施加五步修正、再取平均、最后才乘面积。
 * 若在这里就 {@code setScale(2)}，五条案例的单价各自丢掉最多 0.005 元/㎡，
 * 平均之后仍是 0.005 量级，乘上 120 ㎡ 就是 0.6 元 —— 而两次跑因为
 * <b>修正系数的舍入顺序</b>不同，末位可能落在 0.59 或 0.61。
 * 🔴 {@code QlzgCalculationDO} 的类注释把这条写成了硬约束：
 * 「中间步骤不许先 {@code setScale(2)}」。
 *
 * <h3>🔴 分母为零 / 缺失一律走 {@code applicable=false}，不抛异常</h3>
 * 见 {@link RatioCalculator} 的类注释：抛出去会让整次测算 FAILED，
 * 而正确的处置是「这一条案例不参与取价，并说明为什么」。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class UnitPriceRatioCalculator extends QlzgRealEstateOperator implements RatioCalculator {

    @Override
    public String operatorCode() {
        return QlzgOperatorEnum.RATIO_CALCULATOR.getCode();
    }

    @Override
    public RatioResult ratio(BigDecimal numerator, BigDecimal denominator, String basisLabel) {
        if (!StringUtils.hasText(basisLabel)) {
            throw new IllegalArgumentException("basisLabel 必填：口径必须由调用方声明，"
                    + "算子只看见两个数，造不出「用了哪个口径」这句话");
        }
        if (numerator == null) {
            return RatioResult.notApplicable(basisLabel, "分子缺失（总价没填），这个比率算不出来");
        }
        if (denominator == null) {
            return RatioResult.notApplicable(basisLabel, "分母缺失（建筑面积没填），这个比率算不出来");
        }
        if (denominator.signum() == 0) {
            return RatioResult.notApplicable(basisLabel, "分母为零，这个比率算不出来");
        }
        if (denominator.signum() < 0) {
            // 🔴 负面积是数据错误不是「算不出来」：面积列在导入与录入两侧都有
            //    正数校验（qlzg_case.building_area），走到这里说明有人绕过校验写了库
            return RatioResult.notApplicable(basisLabel, "分母为负数（" + QlzgCalcNumbers.plain(denominator)
                    + "），面积不可能为负，请核对这条案例的数据");
        }
        BigDecimal value = numerator.divide(denominator, QlzgCalcNumbers.INTERMEDIATE_SCALE,
                QlzgCalcNumbers.ROUNDING);
        return RatioResult.of(value, basisLabel);
    }

}
