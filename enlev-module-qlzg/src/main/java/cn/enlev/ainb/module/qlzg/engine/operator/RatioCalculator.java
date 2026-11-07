package cn.enlev.ainb.module.qlzg.engine.operator;

import java.math.BigDecimal;

/**
 * 算子②：比率计算（§8.3）—— 从可比集算倍数 / 单价 / 比率，<b>含口径归一</b>
 *
 * <h3>🔴 「含口径归一」是这一个算子存在的全部理由</h3>
 * 一行 {@code a.divide(b, scale, HALF_UP)} 不需要接口。需要接口的是
 * 「<b>哪个</b> a 除以 <b>哪个</b> b」这件事在不同品类、不同数据源下不一样：
 * <ul>
 *   <li>房地产：单价 = 总价 / 建筑面积，而「总价」有<b>成交价</b>与<b>还原价</b>两个；</li>
 *   <li>上市公司比较（I15）：PE / PB / EV-EBITDA，分母要区分<b>经常性</b>与<b>非经常性</b>损益；</li>
 *   <li>财务归一（I14）：含税 / 不含税、期初 / 期末。</li>
 * </ul>
 * 🔴 口径取错的表现是「单价差 20%」，在报告上<b>看不出任何异常</b> ——
 * 它既不为负、也不为零、量级也对。
 * 所以每一次归一都要留下「用了哪个口径」这句话（{@link RatioResult#basisLabel()}），
 * 让它进 {@code output_snapshot}，而不是留在实现类的某一行代码里。
 *
 * <h3>🔴 分母为零不是异常，是一个必须被记录的判定结果</h3>
 * 案例没填建筑面积是<b>常见</b>的（中介挂盘只给总价），
 * 抛 {@code ArithmeticException} 会让整次测算 FAILED，
 * 而正确的处置是「这一条案例不参与取价，并说明为什么」。
 * 所以本算子返回 {@link RatioResult#applicable()} 而不是抛异常 ——
 * 与 {@code QlzgCaseScorer} 对「不可比」和「命中兜底档」分开记录是同一条纪律。
 *
 * <p>MVP：{@code UnitPriceRatioCalculator}。
 * 后续：{@code MultipleRatioCalculator}(I15) / {@code FinancialNormalizationCalculator}(I14)。
 *
 * @author 走进新时代
 */
public interface RatioCalculator extends QlzgOperator {

    /**
     * 算一个比率
     *
     * @param numerator   分子（例如成交总价），可为 {@code null}（= 没填）
     * @param denominator 分母（例如建筑面积），可为 {@code null}
     * @param basisLabel  🔴 <b>调用方</b>声明自己选了哪个口径，例如
     *                    「单价 = 还原价 / 建筑面积」。必填、非空白。
     *                    <p>为什么由调用方给而不是算子自己造：口径的<b>选择</b>
     *                    发生在调用方（{@code MarketComparisonMethod} 决定用还原价还是成交价），
     *                    算子只看见两个数。让算子造一句话的话，它只能造出
     *                    「单价 = 分子 / 分母」这种复述了数值而丢掉了口径的句子 ——
     *                    而口径正是质询时要问的那一半。
     *                    <p>🔴 本方法在 {@code basisLabel} 空白时抛
     *                    {@code IllegalArgumentException}（不是 {@code ServiceException}）：
     *                    这是<b>代码</b>缺陷不是<b>用户</b>错误，用户没有任何办法填这一栏，
     *                    给它一个错误码等于在错误码表里放一条永远不会被用户触发的项
     */
    RatioResult ratio(BigDecimal numerator, BigDecimal denominator, String basisLabel);

    /**
     * @param applicable  🔴 {@code false} 表示这个比率算不出来（分子或分母缺失、或分母为零）。
     *                    此时 {@link #value()} 为 {@code null}，
     *                    而 {@link #reason()} <b>非空</b> —— 调用方要把它写进
     *                    {@code output_snapshot}，不能静默跳过这一条案例
     * @param value       比率，{@code applicable=true} 时非空
     * @param basisLabel  用了哪个口径，例如「单价 = 还原价 / 建筑面积」。
     *                    🔴 恒非空：口径本身就是这一栏的证据
     * @param reason      算不出来的原因，{@code applicable=false} 时非空
     */
    record RatioResult(boolean applicable,
                       BigDecimal value,
                       String basisLabel,
                       String reason) {

        /** 造一个算不出来的结果 */
        public static RatioResult notApplicable(String basisLabel, String reason) {
            return new RatioResult(false, null, basisLabel, reason);
        }

        /** 造一个算出来的结果 */
        public static RatioResult of(BigDecimal value, String basisLabel) {
            return new RatioResult(true, value, basisLabel, null);
        }
    }

}
