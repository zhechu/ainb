package cn.enlev.ainb.module.qlzg.engine.rule;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgRuleExprParams#prefixed} 的守卫 —— {@code p.*} 铺进 env 那一刻的<b>类型</b>
 *
 * <h3>🔴 为什么这一条值得单独一个类：它是脚本 33 那半个修法</h3>
 * R06 的容差从 {@code p.tolerance} 改成 {@code p.tolerance + calc.unitPriceRoundingSlack}
 * 之后，判定式里出现了一道<b>加法</b>，而加法的两个操作数一个来自 {@code expr_params}
 * 那一列的 JSON（Jackson 给的是 {@code Double}）、一个来自 loader（{@code BigDecimal}）。
 * aviator 5.3.3 遇到 {@code Double + BigDecimal} 会<b>先把 BigDecimal 降级成 Double</b> ——
 * 于是「钱 + 钱的半个刻度」这一步走的是二进制浮点。
 * {@code prefixed} 是<b>唯一</b>铺 {@code p.*} 的地方，收浮点只能收在这里。
 *
 * <p>🔴 而 {@code ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL} 照不到它：
 * 那个选项只管<b>写在 expr 文本里</b>的字面量。所以「沙箱全程十进制」这句话
 * 在 {@code prefixed} 收下浮点之前对 9 条引用 {@code p.*} 的规则一直不成立，
 * 而它<b>看起来</b>是成立的 —— 比较运算符那一步确实是十进制友好的，
 * 只有先做了算术的那些 expr 会踩到，48 条里此前一条都没有。
 *
 * <h3>⚠️ 边界是不是够得着，不是猜的</h3>
 * {@link QlzgRuleExprSandboxTest} 里那条 R06 形状的用例把差额摆在
 * <b>正好等于</b>容差上界的位置上（面积 100.00、单价印到分 → 余量 0.5、上界 0.51）。
 * 不收浮点时 {@code 0.01 + 0.5} 的双精度结果是 {@code 0.5099999999999999978}，
 * 比十进制的 {@code 0.51} <b>小</b>，那份报告会被判红；收了之后就判过。
 * 本类钉的是「收」这个动作本身，那一条钉的是「收了之后边界真的翻过来了」。
 *
 * <h3>🔴 不起 Spring、不连库</h3>
 * 与 {@code QlzgRuleFactKeysTest} 同一条纪律：本类验的是一个纯函数的输出类型。
 *
 * @author 走进新时代
 */
public class QlzgRuleExprParamsTest {

    @Test
    @DisplayName("🔴 Double 收成 BigDecimal，且用的是 valueOf —— 印进命中说明的必须是「0.01」而不是那串二进制展开")
    void doubleBecomesBigDecimalViaValueOf() {
        Map<String, Object> env = QlzgRuleExprParams.prefixed(
                QlzgRuleExprParams.parse("{\"tolerance\": 0.01}"));

        Object value = env.get("p.tolerance");
        assertInstanceOf(BigDecimal.class, value,
                "🔴 p.tolerance 还是 Double。R06 的容差是 p.tolerance + calc.unitPriceRoundingSlack，"
                        + "aviator 遇到 Double + BigDecimal 会先把 BigDecimal 降级成 Double —— "
                        + "钱与钱的半个刻度相加那一步就走二进制浮点了");
        // 🔴 断言的是 toString 而不是 compareTo：new BigDecimal(0.01) 与 BigDecimal.valueOf(0.01)
        //    compareTo 相等，而前者 toString 是 0.01000000000000000020816681711721685…，
        //    那一串会被 renderTemplate 原样印进命中说明，跟着报告归档 30 年
        assertEquals("0.01", value.toString(),
                "收进来的不是 BigDecimal.valueOf 而是 new BigDecimal(double)");
    }

    @Test
    @DisplayName("🔴 整数原样留着 —— 收它没有收益，只会给四条现在跑得好好的规则换一个类型")
    void integersAreLeftAlone() {
        Map<String, Object> env = QlzgRuleExprParams.prefixed(
                QlzgRuleExprParams.parse("{\"minLen\": 50, \"maxDays\": 180, \"minCases\": 3}"));

        for (String key : List.of("p.minLen", "p.maxDays", "p.minCases")) {
            Object value = env.get(key);
            assertTrue(value instanceof Integer || value instanceof Long,
                    key + " 被收成了 " + (value == null ? "null" : value.getClass().getSimpleName())
                            + "。整数在 Long 与 BigDecimal 下都是精确的，"
                            + "R08 / R12 / R32 / R48 这四条不需要动");
        }
    }

    @Test
    @DisplayName("前缀、顺序、非数字值都原样；null 值留着而不是被丢掉")
    void prefixOrderAndOtherValuesSurvive() {
        // 🔴 用 LinkedHashMap 手搭而不走 parse：这一条要验的是铺法，
        //    顺带把 {"banPhrases": null} 这种合法 JSON 也摆进来 ——
        //    它该由 phrases(...) 报「缺 banPhrases」，不该在铺 env 这一步变成 NullPointerException
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> phrases = List.of("经综合分析", "综合确定");
        params.put("banPhrases", phrases);
        params.put("threshold", 0.2d);
        params.put("whatever", null);

        Map<String, Object> env = QlzgRuleExprParams.prefixed(params);

        assertEquals(List.of("p.banPhrases", "p.threshold", "p.whatever"),
                new ArrayList<>(env.keySet()),
                "键序变了或前缀不对。R08 与 R22 的 include(p.banPhrases, ...) 靠这个名字");
        assertSame(phrases, env.get("p.banPhrases"), "词表被复制过：R08 每次求值都重铺一遍 env，"
                + "复制一张词表是白花");
        assertEquals(new BigDecimal("0.2"), env.get("p.threshold"));
        assertTrue(env.containsKey("p.whatever"), "null 值被丢掉了：键消失与键在而值为 null 是两件事，"
                + "前者让 aviator 报「找不到变量」，报错指着 expr 而真相在 expr_params");
        assertNull(env.get("p.whatever"));
    }

    @Test
    @DisplayName("空参数表铺出来是空的，不是 null")
    void emptyParamsGiveEmptyEnv() {
        Map<String, Object> env = QlzgRuleExprParams.prefixed(QlzgRuleExprParams.parse("  "));
        assertTrue(env.isEmpty(), "48 条种子里大多数规则的阈值写死在 expr 里，它们铺出来必须是空表");
    }

}
