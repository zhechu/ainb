package cn.enlev.ainb.module.qlzg.engine.valuation;

import java.math.BigDecimal;
import java.util.List;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_AGGREGATE_INVALID;

/**
 * 因素级修正的<b>聚合算式</b> —— 从「53 项因素系数」到「一步修正系数」
 *
 * <h3>算式（逐字来自 {@code 住宅测算表.xlsx} 的公式栏）</h3>
 * <ol>
 *   <li>类别合计 {@code C_k = Σc_f − (n_k − 1) × 100}
 *       （xlsx {@code F65 = SUM(G50:G64) - (COUNT(G50:G64)-1) * 100} = 103）；</li>
 *   <li>该步对该案例的修正系数 {@code = 100 ÷ C_k}
 *       （xlsx {@code F106 = 100/F65} = 0.970873786407767）。</li>
 * </ol>
 *
 * <p>减 {@code (n_k − 1) × 100} 的理由：系数是<b>100 制</b>的（100 = 与估价对象无差异），
 * 所以「15 项全无差异」的和是 1500 而不是 100 —— 要把多出来的 14 个 100 扣掉，
 * 合计才回到「100 = 无差异」这个口径上。
 *
 * <h3>🔴 第 2 步是<b>除法</b>，不是 {@code C_k ÷ 100}</h3>
 * 这是本类唯一一处「写反了也看不出错」的地方，所以单列一节：
 * {@code C_k = 103} 时，{@code 100/103 = 0.9709}（案例比对象好，要<b>向下</b>修正到对象口径），
 * 而 {@code 103/100 = 1.03}。两者都<b>看起来合理</b>，差约 6%，
 * 报告照出、复核照过（R34 的连乘积区间是 {@code [0.6, 1.6]}，两个值都在里面）、
 * 全程 200 无异常 —— 而那是要归档 30 年的数字。
 * 🔴 所以 {@code QlzgValuationMethodArithmeticTest} 里有一条<b>方向断言</b>
 * （「案例优于对象 ⇒ 修正系数 < 1」），且阶段 1 的变异验证就是把这一行改成
 * {@code C_k ÷ 100} 看它变红。改本类之前先读那条测试。
 *
 * <h3>🔴 {@code n_k} 必须是<b>声明的</b>项数，不是「库里查到的行数」</h3>
 * 调用方要按 {@code param_schema} 里 {@code chain_param_key} 匹配的项数来凑齐
 * {@code coefficients}（缺行的按 {@link #NO_DIFFERENCE} 补），
 * 而<b>不能</b>只把 {@code qlzg_case_adjustment} 里查到的行传进来。
 *
 * <p>⚠️ <b>但理由不是「少一行会让合计偏 100」</b> —— 那个说法是错的，
 * 本类的第一版注释就这么写过，被 {@code QlzgFactorAggregatorTest#declaredCountNotRowCount}
 * 当场证伪。把算式改写成 {@code C_k = 100 + Σ(c_f − 100)} 就看得很清楚：
 * 合计只取决于各项<b>偏离 100 的量</b>，而补位的 100 偏离量是 0，
 * 与「这一项根本不在列表里」<b>完全等价</b>。删掉一行系数为 100 的明细，
 * 和按声明项数补一行 100，给出<b>逐字相同</b>的 {@code C_k}。
 *
 * <p>🔴 真正的差别在<b>孤儿行</b>：一条 {@code qlzg_case_adjustment} 的
 * {@code factor_key} 在 {@code param_schema} 里已经不存在了（品类改版时把
 * 「楼层」改名成「所在楼层」，明细行没跟着迁），它是一条<b>完全合法的数据</b>，
 * 于是「按查到的行」聚合会把它一起收进来 —— 它的偏离量凭空进了 {@code C_k}，
 * 修正系数跟着变，而<b>没有任何一处报错</b>：库里的行有效、schema 里的项有效，
 * 只是两边不再指同一件事。按声明项数聚合则天然把它挡在外面。
 *
 * <p>📌 顺带：这也让「报告的因素表」与「聚合」共用同一个项集 ——
 * 表上印 15 行、聚合却收了 16 项，是评估师在质证会上才会发现的那类矛盾。
 *
 * <h3>🔴 为什么这个类在 {@code engine/valuation} 而不是 {@code service/param}</h3>
 * 它的输出<b>直接进指纹</b>（经 {@link FrozenParam#jsonValue()} →
 * {@link FrozenParam#canonicalValue()} → {@code canonicalInputParts()}）。
 * 而 {@code QlzgCalcPathDisciplineGuardTest} 的扫描域只有
 * {@code engine} 与 {@code service/calculation} 两个目录 ——
 * 放在 {@code service/param} 就没人看着了，一个 {@code double} 中间量、
 * 一处 {@code setScale(4)} 的字面量精度都能悄悄进来，
 * 而它们的失效方向都是「结果在第 6 位上漂」，不报错。
 *
 * @author 走进新时代
 */
public final class QlzgFactorAggregator {

    /**
     * 「与估价对象无差异」的系数，100 制
     *
     * <p>🔴 它同时是<b>缺行的补位值</b>：评估师没填某一项，含义就是
     * 「这一项两边没差别」，而不是「这一项不存在」。
     *
     * <p>⚠️ 补位与不补位在<b>算术上等价</b>（{@code C_k = 100 + Σ(c_f − 100)}，
     * 而 100 的偏离量是 0，见类注释「{@code n_k} 必须是声明的项数」那一节），
     * 所以补位的价值不在合计数上，而在<b>项集</b>上：
     * 补齐之后「聚合收了哪些项」与「报告的因素表印了哪些行」是同一个集合，
     * 而孤儿行（{@code factor_key} 已不在 {@code param_schema} 里的明细）进不来。
     *
     * <p>⚠️ 与 {@code HUNDRED}（修正系数的分子）<b>刻意是两个常量</b>，虽然值相同。
     * 共用一个的话，哪天有人把系数口径从 100 制改成小数制（{@code 1.0} 表示无差异），
     * 改的是 {@code NO_DIFFERENCE}，而 {@code 100 ÷ C_k} 里的分子会跟着变成 1.0 ——
     * 于是修正系数小了两个数量级，而 {@code range} 校验会拦下它、报的却是
     * 「系数超出区间」，排查方向跑到因素系数上去。
     */
    public static final BigDecimal NO_DIFFERENCE = new BigDecimal("100");

    /** 修正系数的分子，见类注释「是除法」那一节 */
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private QlzgFactorAggregator() {
    }

    /**
     * 类别合计 {@code C_k = Σc_f − (n_k − 1) × 100}
     *
     * @param coefficients 该类别下<b>全部声明项</b>的系数，100 制，🔴 长度即 {@code n_k}。
     *                     顺序不影响结果（加法可交换），但调用方仍应按
     *                     {@code factor_sort} 装配 —— 归档文本要能对着纸面读
     * @return 合计；全部无差异时正好是 {@link #NO_DIFFERENCE}
     */
    public static BigDecimal categoryTotal(List<BigDecimal> coefficients, String groupLabel) {
        if (coefficients == null || coefficients.isEmpty()) {
            // 🔴 空类别不是「合计 = 0」也不是「合计 = 100」：它意味着
            //    param_schema 里声明了这个 chain_param_key 却一个因素项也没挂上去，
            //    那是配置错误。兜成 100 的话修正系数变成 1.0（无修正），
            //    整步静默失效，而纸面上「实物修正」那一行照样印出来
            throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, groupLabel, "-",
                    "这个类别下没有声明任何因素项，无法求合计");
        }
        BigDecimal sum = BigDecimal.ZERO;
        int count = 0;
        for (BigDecimal coefficient : coefficients) {
            if (coefficient == null) {
                throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, groupLabel, "-",
                        "有因素项的系数为空（应当由调用方按「无差异 = 100」补齐后再传进来）");
            }
            sum = sum.add(coefficient);
            count++;
        }
        return sum.subtract(NO_DIFFERENCE.multiply(new BigDecimal(count - 1)));
    }

    /**
     * 修正系数 {@code = 100 ÷ C_k}
     *
     * <p>🔴 方向见类注释。
     *
     * @param categoryTotal {@link #categoryTotal} 的结果
     * @param scale         精度，🔴 必须传 {@code param_schema} 里那个 {@code adj_*} 项
     *                      声明的 {@code scale}（住宅品类是 4）。
     *                      用别的精度的后果是「手填 0.9709」与「聚合出 0.97087379」
     *                      两条路径给出<b>不同</b>的数 —— 而它们本该是同一个口径
     * @param min           {@code param_schema.range.min}，可为 {@code null}（未声明即不校）
     * @param max           {@code param_schema.range.max}，可为 {@code null}
     * @return 该步对该案例的修正系数
     */
    public static BigDecimal coefficient(BigDecimal categoryTotal, String groupLabel,
                                         int scale, BigDecimal min, BigDecimal max) {
        if (categoryTotal == null) {
            throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, groupLabel, "-", "类别合计为空");
        }
        if (categoryTotal.signum() == 0) {
            // 🔴 除零在这里是【可达】的：53 项系数之和正好等于 (n−1)×100 就得到 0。
            //    今天挡它的 param_schema.range 校验已经不在路径上了 ——
            //    系数不再由人填，而是由本类算出来，所以校验必须搬进来
            throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, groupLabel,
                    QlzgCalcNumbers.plain(categoryTotal),
                    "合计为 0，修正系数 100 ÷ 合计 无定义");
        }
        if (categoryTotal.signum() < 0) {
            throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, groupLabel,
                    QlzgCalcNumbers.plain(categoryTotal),
                    "合计为负数，说明因素系数的量纲填错了（应当是 100 制，100 表示无差异）");
        }
        BigDecimal coefficient = QlzgCalcNumbers.scale(
                HUNDRED.divide(categoryTotal, QlzgCalcNumbers.INTERMEDIATE_SCALE,
                        QlzgCalcNumbers.ROUNDING),
                scale);
        if ((min != null && coefficient.compareTo(min) < 0)
                || (max != null && coefficient.compareTo(max) > 0)) {
            // 🔴 越界抛错而不是截断：截断会得到一个正好落在边界上的系数，
            //    它在纸面上完全正常，而它是被夹出来的 ——
            //    「评估师填的因素系数导致修正系数超出可接受范围」这件事必须说出来
            throw exception(CASE_ADJUSTMENT_AGGREGATE_INVALID, groupLabel,
                    QlzgCalcNumbers.plain(coefficient),
                    "修正系数超出品类声明的区间 [" + QlzgCalcNumbers.plain(min)
                            + ", " + QlzgCalcNumbers.plain(max) + "]，请核对因素系数是否填错量纲");
        }
        return coefficient;
    }

    /**
     * 代表值：各案例修正系数的<b>算术平均</b>，落 {@code frozen_value_num}
     *
     * <p>🔴 它<b>只</b>用于三个不参与算式的地方：
     * ① 参数确认页的预填与展示；② {@code missingInputs} 的判空
     * （{@code CalcContext:206} 只看 num / str，代表值非空即视为「有值」）；
     * ③ R34 之外那些读标量系数的旧事实键。
     * <b>算式一律走逐案通道</b>（{@link CalcContext#paramJsonNum}），
     * 所以代表值取平均<b>不会</b>让三个案例共用一个系数。
     *
     * <p>⚠️ 用算术平均而不是中位数：与 {@code MarketComparisonMethod} 求标的单价的
     * 口径一致（那里也是算术平均，且类注释写明「刻意不给按得分加权这个选项」）。
     * 两处口径不一致的话，「参数确认页上显示的数」与「报告里印出来的数」会对不上，
     * 而评估师会认为是算式错了。
     *
     * @return 平均值；入参为空时返回 {@code null}（🔴 不返回 0，理由见
     *         {@link QlzgCalcNumbers#scale} 的注释：0 会一路乘进结果里把评估值抹成 0）
     */
    public static BigDecimal representative(List<BigDecimal> perCaseCoefficients, int scale) {
        if (perCaseCoefficients == null || perCaseCoefficients.isEmpty()) {
            return null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        int count = 0;
        for (BigDecimal coefficient : perCaseCoefficients) {
            if (coefficient == null) {
                continue;
            }
            sum = sum.add(coefficient);
            count++;
        }
        if (count == 0) {
            return null;
        }
        return QlzgCalcNumbers.scale(
                sum.divide(new BigDecimal(count), QlzgCalcNumbers.INTERMEDIATE_SCALE,
                        QlzgCalcNumbers.ROUNDING),
                scale);
    }

}
