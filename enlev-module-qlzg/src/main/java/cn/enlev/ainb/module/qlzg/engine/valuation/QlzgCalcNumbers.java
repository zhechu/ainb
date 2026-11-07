package cn.enlev.ainb.module.qlzg.engine.valuation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 测算路径上的<b>数值纪律</b>与<b>结果指纹</b> —— §11.4.2 四条硬约束的落地点
 *
 * <h3>🔴 为什么把这些常数收在一个类里，而不是各算子自己 {@code setScale(2)}</h3>
 * §11.4.2 第 1 条：「全程 {@code BigDecimal}，显式 {@code scale} + {@code RoundingMode}」。
 * 「显式」的意思是<b>每一次</b>舍入都要写出来，而写出来的地方越多，
 * 它们<b>不一致</b>的机会就越多 —— 而舍入不一致正是 D5 要抓的东西。
 * 具体到本仓最可能发生的一次事故：
 * {@code QlzgCalculationDO} 的类注释明写「中间步骤<b>不许</b>先 {@code setScale(2)}」，
 * 因为「在链路中间就舍入，两次跑因为中间顺序不同会得到不同的末位」。
 * 若每个算子各自决定中间精度，那么「修正链用 8 位、比率算子用 6 位」
 * 是完全可能出现的组合，而它<b>不报错</b>，只是让结果在第 6 位上漂。
 * 收在一处之后，改中间精度是<b>一次</b>改动、影响<b>全部</b>算子，
 * 于是它必须伴随一次 {@link #ENGINE_VERSION} 升版 —— 那正是第 4 条约束要的效果。
 *
 * <h3>🔴 {@link #ENGINE_VERSION} 是<b>人</b>的纪律，没有任何机制会提醒</h3>
 * §11.4.2 第 4 条要求「算法一改就升版本」，而 {@code QlzgCalculationDO#engineVersion}
 * 的注释把忘记升的后果写得很清楚：同样 {@code input_snapshot} 的两行测算
 * 带着<b>相同</b>的 {@code engine_version} 却有<b>不同</b>的 {@code result_value}，
 * 于是那次改动会被判定为「引擎不确定」，排查方向整个跑到并发与随机数上去。
 * 🔴 本类是这件事唯一的抓手：凡是改了这里的常数、或改了任何算子 / 方法的算式，
 * 都要动这个字符串。<b>测试 #42（{@code CalcDeterminismBitwiseIT}）钉的是
 * 「同版本同输入同输出」，它钉不住「改了算法没升版本」。</b>
 *
 * <h3>🔴 指纹算的是<b>值</b>，不是<b>编号</b></h3>
 * {@code qlzg_param_snapshot.id} 是自增的：同一份口径确认两次会得到两个不同的 id。
 * 拿 id 参与指纹的话，「同输入两次跑结果一致」这条断言在<b>第二次</b>就跑就不成立，
 * 而 D5 的判据①（同 {@code input_snapshot} 跑 5 次，{@code calc_result} 的
 * JSON 序列化哈希五次相同）会当场变红 —— 红得莫名其妙，因为两次跑的口径其实一样。
 * 🔴 所以指纹的入参一律是 {@link #plain(BigDecimal)} / 字符串值，
 * 且 {@code frozenAt} 这类<b>时刻</b>字段<b>不许</b>进 {@code output_snapshot}：
 * 判据①比的是 JSON 序列化的哈希，一个毫秒级时间戳会让它必然不同。
 *
 * @author 走进新时代
 */
public final class QlzgCalcNumbers {

    /**
     * 🔴 测算引擎版本号，落 {@code qlzg_calculation.engine_version}（{@code varchar(32) NOT NULL}）
     *
     * <p>升版规则见类注释。当前的 {@code 1.0.0} 是 I3-c 的首版：
     * 四个 MVP 方法（比较法 / 收益法 / 成本法 / 假设开发法）+ 四个 MVP 算子。
     */
    public static final String ENGINE_VERSION = "1.0.0";

    /**
     * 中间步骤的精度。🔴 <b>不是</b> 2，理由见类注释与 {@code QlzgCalculationDO}
     */
    public static final int INTERMEDIATE_SCALE = 8;

    /**
     * 最终评估值的精度，与 {@code qlzg_calculation.result_value} 的 {@code decimal(24,2)} 对齐
     *
     * <p>🔴 只在<b>写库前</b>用一次。在链路中间用它就是 D5 要抓的那个 bug。
     */
    public static final int RESULT_SCALE = 2;

    /**
     * 比率 / 系数的精度，与 {@code param_schema} 里 {@code adj_*} 与
     * {@code capitalization_rate} 声明的 {@code scale: 4} 对齐
     */
    public static final int RATE_SCALE = 4;

    /**
     * 默认舍入模式。🔴 {@code param_schema} 的 {@code rounding} 项可以逐参数覆盖它，
     * 覆盖时以<b>参数声明</b>为准（那是机构配置的口径，不是引擎的默认）
     */
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private QlzgCalcNumbers() {
    }

    /**
     * 按 {@link #ROUNDING} 舍入到给定精度；{@code null} 原样返回
     *
     * <p>🔴 {@code null} 不转成 {@code ZERO}：「没填」与「填了 0」在测算里是两件事，
     * 而 0 会一路乘进结果里把评估值抹成 0 —— 一个 0 元的评估结论
     * 比一句「缺少必需输入」危险得多，因为它<b>看起来是个算出来的数</b>。
     */
    public static BigDecimal scale(BigDecimal value, int scale) {
        return value == null ? null : value.setScale(scale, ROUNDING);
    }

    /**
     * 除法，分母为零或任一为 {@code null} 时返回 {@code null}
     *
     * <p>🔴 返回 {@code null} 而不是抛 {@code ArithmeticException}：
     * 「案例没填建筑面积」是常见情况，正确的处置是这一条案例不参与取价并说明原因
     * （见 {@code RatioCalculator.RatioResult#applicable()}），
     * 而不是让整次测算 FAILED —— 一次 FAILED 的测算会连带
     * 「你已经算过的那几个方法」一起不可用。
     */
    public static BigDecimal divide(BigDecimal numerator, BigDecimal denominator, int scale) {
        if (numerator == null || denominator == null || denominator.signum() == 0) {
            return null;
        }
        return numerator.divide(denominator, scale, ROUNDING);
    }

    /**
     * 🔴 {@code BigDecimal} 的<b>规范文本形式</b>，用于指纹与 {@code input_snapshot}
     *
     * <p>用 {@code toPlainString()} 而不是 {@code toString()}：后者在指数很小时
     * 会输出 {@code 1E+2} 这种科学计数法，而 JSON 里 {@code 1E+2} 与 {@code 100}
     * 解析后相等、文本不同 —— 于是「diff 两次结果」这个排障动作会一直报差异，
     * 而 D5 的验收恰恰要靠这个 diff。
     *
     * <p>⚠️ 但它<b>不</b>抹平 scale：{@code 0.06} 与 {@code 0.0600} 的文本不同。
     * 🔴 这是<b>刻意</b>的 —— 指纹要的就是「连 scale 都一样」。
     * 反过来，<b>比较</b>两个值是否相等时必须用 {@code compareTo}
     * （{@code BigDecimal#equals} 会比 scale，把 {@code 0.06} 判成不等于 {@code 0.0600}）。
     * 本仓已经在这上面栽过一次：{@code QlzgParamSnapshotServiceImplTest} 里
     * 「值没变时不算一次变更」那个用例，夹具给的是 {@code 0.0600}、请求给的是 {@code 0.06}，
     * 用 {@code equals} 判就会误报成一次变更，而 {@code changeCount} 一旦 +1，
     * 测算就被标 {@code STALE}、R35 就判 BLOCK。
     */
    public static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    /**
     * 结果指纹：SHA-256 over {@link #ENGINE_VERSION} + 全部入参
     *
     * <p>🔴 {@code engineVersion} 是<b>第一段</b>，不是可选段 —— §11.4.2 第 4 条
     * 「{@code engine_version} 参与结果指纹」就是这么落的。
     * 测试 #42 的判据⑤：同输入 + 不同 {@code engine_version} <b>允许</b>结果不同，
     * 但<b>必须被记录下来</b>；把版本号放在指纹里，「记录」这件事就是自动的。
     *
     * @param parts 参与指纹的规范文本，🔴 <b>顺序敏感</b>：调用方要用
     *              {@code LinkedHashMap} 的键序或固定字段序装配，
     *              不要用 {@code HashMap} 的遍历顺序（§11.4.2 第 2 条）
     * @return 64 位小写十六进制
     */
    public static String fingerprint(String... parts) {
        StringBuilder sb = new StringBuilder(128);
        sb.append(ENGINE_VERSION);
        for (String part : parts) {
            sb.append('\u0001').append(part == null ? "" : part);
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // 🔴 SHA-256 是 JDK 强制实现的算法，走到这里说明 JDK 坏了
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

}
