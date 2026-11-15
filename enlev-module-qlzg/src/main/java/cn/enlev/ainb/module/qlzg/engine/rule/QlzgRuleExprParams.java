package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.hutool.core.util.StrUtil;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code qlzg_review_rule.expr_params} 这一列的<b>唯一</b>解析口径
 *
 * <h3>🔴 为什么单独一个类：两个消费者，坏法必须一致</h3>
 * <ul>
 * <li>{@link QlzgRuleRunner}（运行期）：解析失败要落成一行 {@code error}，
 *     {@code error_msg} 里带着 JSON 解析器的原文；</li>
 * <li>{@code QlzgReviewRuleServiceImpl}（保存期）：解析失败要抛
 *     {@code REVIEW_RULE_EXPR_PARAMS_INVALID}，让配置页当场看见自己少打了一个引号。</li>
 * </ul>
 * 两边各写一份的坏法很具体：一边宽一点，就出现「配置页存得下、复核跑起来炸」——
 * 而复核跑在状态迁移的唯一入口上（§9.4 纪律 3），炸在那里的表现是
 * 「报告提交不了、报错指着复核引擎」，没人会往三天前配置页上点的那一下去想。
 *
 * <h3>🔴 一律<b>抛</b>，绝不回落成空参数</h3>
 * 回落成 {@code Map.of()} 的后果不是「这条规则没有阈值」，而是
 * {@code p.maxDays} 查不到 → aviator 抛 {@code Could not find variable} →
 * {@code REVIEW_RULE_FACT_MISSING} 那一句「引用的事实查不到」——
 * 🔴 报错指着<b>事实</b>，而真相是<b>那一列的 JSON 写坏了</b>。
 * 两种原因的修法完全不同（一个去改 expr，一个去改 expr_params），
 * 而指错方向的那一句会被当成引擎的 bug 上报。
 *
 * <p>⚠️ {@link QlzgRuleRunner#paramsOf} 原先就是回落成 {@code Map.of()} 的，
 * 与它自己注释里写的那条纪律相反 —— I5-e 接保存校验时一并改正，判据收到本类。
 *
 * @author 走进新时代
 */
public final class QlzgRuleExprParams {

    private QlzgRuleExprParams() {
    }

    /**
     * 解析 {@code expr_params} 原文
     *
     * @param raw 那一列的原文，可空（{@code null} / 空白 = 没有参数，这是合法状态：
     *            48 条种子里大多数规则的阈值是写死在 expr 里的）
     * @return 不可变的键值；<b>永远不是 {@code null}</b>
     * @throws IllegalArgumentException 不是合法 JSON、或者合法但不是<b>对象</b>
     *                                  （{@code [1,2]} / {@code "abc"} / {@code 30} 都拒）。
     *                                  🔴 消息里带解析器原文，两个消费者都要把它交给人看
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parse(String raw) {
        if (StrUtil.isBlank(raw)) {
            return Map.of();
        }
        Map<String, Object> parsed;
        try {
            // ⚠️ 用 parseObject 而不是 parseMap：后者解析失败【返回 null】，
            //    「JSON 写坏了」与「这一列是空的」会是同一个返回值，
            //    而那正是本类要区分开的两件事
            parsed = JsonUtils.parseObject(raw, Map.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("expr_params 不是合法的 JSON 对象："
                    + causeMessage(e) + "；原文（前 200 字符）：" + StrUtil.maxLength(raw, 200), e);
        }
        if (parsed == null) {
            // 🔴 走到这里只可能是原文是 JSON 的 null 字面量（"null"）：
            //    Jackson 把它解析成 null 而不抛。那一列写 null 与写空是两件事，
            //    而「参数是 null」对 p.xxx 的求值来说与「参数缺失」完全一样，所以按坏数据报
            throw new IllegalArgumentException("expr_params 是 JSON 的 null，"
                    + "它既不是对象也不是「没有参数」；要表示没有参数请把这一列留空");
        }
        // 🔴 不用 Map.copyOf：它对 null【值】抛 NPE，而 {"banPhrases": null} 是一条
        //    合法的 JSON —— 那该由 phrases(...) 报「缺 banPhrases」，
        //    不该在这里变成一个没有上下文的 NullPointerException
        return Collections.unmodifiableMap(new LinkedHashMap<>(parsed));
    }

    /**
     * 从参数里取一张<b>非空的</b>字符串词表
     *
     * <p>🔴 缺键、值不是数组、数组为空 —— 三种<b>都抛</b>，绝不回落成空词表。
     * 空词表让 {@link QlzgPhraseRules#isBanOnly} 退化成「剔完标点还剩不剩字」，
     * 于是 R08 只判长度、界面上却仍显示「多方法取舍理由非空」。
     * 🔴 半个检查比没有检查更坏：没有检查时人会去看，半个检查时人相信它看过了。
     *
     * <p>⚠️ 数组里的非字符串项（{@code [1, 2]}）按 {@code String.valueOf} 收下：
     * 那仍然是一张可用的词表，而拒掉它会让「机构手滑打了个数字」
     * 变成「这个机构的每一份报告都定不了稿」，代价不成比例。
     * {@code null} 项跳过（{@link QlzgPhraseRules#containsAny} 本来就跳过空项，
     * 而 {@code "".contains} 恒真会让检查对每份报告都命中）。
     *
     * @throws IllegalArgumentException 见上；消息里带<b>键名</b>与实际类型，
     *                                  那正是配置页上要给人看的信息
     */
    public static List<String> phrases(Map<String, Object> params, String key) {
        Object value = params.get(key);
        if (value == null) {
            throw new IllegalArgumentException("expr_params 缺 " + key
                    + "：这一列必须给出词表，缺失时不回落成空词表（会让检查静默变宽）");
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("expr_params." + key + " 必须是字符串数组，实际是 "
                    + describe(value));
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("expr_params." + key + " 是空数组："
                    + "空词表会让这项检查退化成「只看长度」，而界面上仍显示它在判措辞。"
                    + "要么给出至少一条，要么这条规则本来就不该引用它");
        }
        return List.copyOf(out);
    }

    /**
     * 从参数里取一张<b>互斥选项组</b>表：数组的数组，每组<b>至少两项</b>
     *
     * <p>R54 用它判「一组互斥的措辞里，报告要么一个都没选、要么选了两个」。
     * 种子值是参照件里真实并存过的那两组（{@code ["已设立抵押","未设立抵押"]}、
     * {@code ["记载建成年份","未记载建成年份"]}），机构可以加自己的组。
     *
     * <p>🔴 与 {@link #phrases} 同一条纪律：缺键、不是数组、数组为空、
     * 某一项不是数组、某一组不足两项 —— <b>五种都抛</b>，绝不回落。
     * 回落成空组表让 R54 恒判「一个矛盾都没有」，而它的名字在复核工作台上
     * 仍然写着「互斥选项必须择一」。<b>恒绿的检查比没有检查更坏</b>：
     * 没有检查时人会去逐页对照，恒绿的检查让人相信对照过了。
     *
     * <p>🔴 「一组不足两项」也要抛，不是宽严问题而是<b>语义</b>问题：
     * 只有一项的组没有「择一」可言，而它在计数上恒等于「未择一」
     * （那一项出现了就是「两个都选」，没出现就是「一个都没选」）——
     * 于是机构在配置页上多打一个逗号，R54 就开始对<b>每一份</b>报告判红，
     * 而红的那一条 BLOCK 拦住的是定稿。
     *
     * <p>⚠️ 组内非字符串项按 {@code String.valueOf} 收下、{@code null} 项跳过，
     * 理由与 {@link #phrases} 逐字相同（那仍然是一张可用的组表，
     * 而拒掉它会让一次手滑变成「这个机构的每一份报告都定不了稿」）。
     * 跳过 {@code null} 之后不足两项的，按上面那条抛。
     *
     * @throws IllegalArgumentException 见上；消息里带<b>键名</b>、组下标与实际类型
     */
    public static List<List<String>> groups(Map<String, Object> params, String key) {
        Object value = params.get(key);
        if (value == null) {
            throw new IllegalArgumentException("expr_params 缺 " + key
                    + "：这一列必须给出互斥选项组，缺失时不回落成空组表（会让这项检查恒绿）");
        }
        if (!(value instanceof List<?> outer)) {
            throw new IllegalArgumentException("expr_params." + key + " 必须是「数组的数组」，实际是 "
                    + describe(value));
        }
        if (outer.isEmpty()) {
            throw new IllegalArgumentException("expr_params." + key + " 是空数组："
                    + "空组表会让这项检查恒判「没有矛盾」，而规则名仍写着「互斥选项必须择一」。"
                    + "要么给出至少一组，要么这条规则本来就不该引用它");
        }
        List<List<String>> out = new ArrayList<>(outer.size());
        for (int i = 0; i < outer.size(); i++) {
            Object item = outer.get(i);
            if (!(item instanceof List<?> inner)) {
                throw new IllegalArgumentException("expr_params." + key + "[" + i
                        + "] 必须是字符串数组（一组互斥选项），实际是 " + describe(item));
            }
            List<String> group = new ArrayList<>(inner.size());
            for (Object option : inner) {
                if (option != null) {
                    group.add(String.valueOf(option));
                }
            }
            if (group.size() < 2) {
                throw new IllegalArgumentException("expr_params." + key + "[" + i
                        + "] 只有 " + group.size() + " 项：一项的组没有「择一」可言，"
                        + "而它在计数上恒等于违规，会让这条规则对每一份报告都判红");
            }
            out.add(List.copyOf(group));
        }
        return List.copyOf(out);
    }

    /**
     * 从参数里取一个<b>闭区间内的整数</b>
     *
     * <p>R53 的 {@code scaleYuanWan}（总价换算到万元后保留几位小数）走这一条。
     *
     * <p>🔴 与 {@link #phrases} / {@link #groups} 同一条纪律：缺键、不是数、不是整数、
     * 出界 —— <b>四种都抛</b>，绝不回落成一个默认值。回落的具体坏法是<b>可算出来的</b>：
     * {@code scaleYuanWan} 缺省成 {@code 0} 的话，参照件里那两个互相矛盾的总价
     * （技术报告 <b>135.61 万</b>、测算表 <b>135.55 万</b>）换算之后<b>都是 136</b> ——
     * R53 是一条 BLOCK，它会从此对每一份报告判绿，而复核工作台上它的名字
     * 仍然写着「总价取整口径一致」。
     *
     * <p>🔴 <b>上界同样是判据的一部分，不是防溢出</b>：{@code qlzg_calc_result.final_value}
     * 是 {@code decimal(24,2)}（元、两位），除以 10000 之后最多 6 位小数，
     * 三个来源都是这个精度。配一个 7 位的 scale <b>不会</b>多比出任何东西，
     * 而配置页上那个 7 会让技术负责人以为这条规则判到了「元的千万分之一」——
     * 一个说不清自己判了什么的阈值，比一个粗糙的阈值更容易被信任。
     *
     * @param key 参数名（不带 {@code p.} 前缀）
     * @param min 允许的最小值，含
     * @param max 允许的最大值，含
     * @throws IllegalArgumentException 见上；消息里带<b>键名</b>、实际值与允许区间
     */
    public static int integer(Map<String, Object> params, String key, int min, int max) {
        Object value = params.get(key);
        if (value == null) {
            throw new IllegalArgumentException("expr_params 缺 " + key
                    + "：这一列必须给出一个 " + min + "–" + max + " 的整数，"
                    + "缺失时不回落成默认值（默认值会让这条规则的判定面没人说得清）");
        }
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException("expr_params." + key + " 必须是 " + min + "–" + max
                    + " 的整数，实际是 " + describe(value));
        }
        BigDecimal decimal = new BigDecimal(number.toString());
        int out;
        try {
            out = decimal.intValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("expr_params." + key + " 必须是 " + min + "–" + max
                    + " 的整数，实际是 " + number + "（带小数或超出 int 范围）");
        }
        if (out < min || out > max) {
            throw new IllegalArgumentException("expr_params." + key + " = " + out
                    + " 超出允许区间 [" + min + ", " + max + "]");
        }
        return out;
    }

    /**
     * 一个参数值的可读描述 —— 报错信息里用，不用于判定
     *
     * <p>🔴 字符串<b>加引号</b>：{@code 实际是 String} 与 {@code 实际是 「30」} 里，
     * 只有后者能让人一眼看出「我把数字写成了带引号的字符串」。
     * 而 {@code p.maxDays} 被当成字符串参与算术时 aviator <b>不报错</b>，
     * 它按字典序比较 —— 那是本引擎最难自查的一类错。
     */
    private static String describe(Object value) {
        if (value instanceof String s) {
            return "字符串「" + s + "」";
        }
        return value.getClass().getSimpleName() + "（" + value + "）";
    }

    /** Jackson 的报错裹在 {@code RuntimeException} 里，取最内层那一句 */
    private static String causeMessage(RuntimeException e) {
        Throwable cause = e.getCause();
        String message = cause != null ? cause.getMessage() : e.getMessage();
        return StrUtil.maxLength(message == null ? e.toString() : message, 300);
    }

    /**
     * 把一张参数表铺进 env（键加 {@code p.} 前缀），<b>浮点值收成 {@link BigDecimal}</b>
     *
     * <p>⚠️ 存在的唯一理由是让 {@link QlzgRuleFacts#envFor} 与
     * 保存期校验看到<b>同一份</b>铺法：那边漏加前缀的话，
     * expr 里的 {@code p.maxDays} 会查不到值，而配置页上参数明明填了。
     *
     * <h3>🔴 浮点值必须收：Jackson 给的是 {@code Double}，而那个选项管不到 env</h3>
     * {@code expr_params} 那一列是 JSON，{@code {"tolerance": 0.01}} 解析出来是
     * {@code Double 0.01}。{@code ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL}
     * 只把<b>写在 expr 文本里</b>的字面量收成 BigDecimal，管不到从 env 读出来的值 ——
     * 于是 {@link QlzgRuleExprSandbox} 类注释里那句「全程走十进制精确算术」，
     * 对 {@code p.tolerance} 这类阈值一直是<b>不成立</b>的。
     *
     * <p>🔴 实测（aviator 5.3.3、空特性集、与那个沙箱同一份 Options）：
     * <pre>
     *   Double(0.01) + BigDecimal("0.600")                 → 0.61，类型是 java.lang.Double
     *   BigDecimal("0.1") + BigDecimal("0.2") &lt;= Double(0.3) → true
     * </pre>
     * 也就是<b>加法先降级</b>、比较那一步反而不丢（aviator 把 BigDecimal 转成 double 再比）。
     * R06 的容差现在写成 {@code p.tolerance + calc.unitPriceRoundingSlack}，
     * 一个 {@code Double} 加一个 {@code BigDecimal} 得到的是 {@code Double} ——
     * 而那两个操作数一个是钱、一个是钱的半个刻度。
     *
     * <p>🔴 <b>它改的主要不是判定结果，是印出来的那一串</b>。实测（2026-11-06 的变异验证：
     * 把下面那个三元表达式换成原样透传）：R06 那条「差额正好等于容差上界」的用例<b>照样绿</b> ——
     * 0.01 与 0.500 的和在两种口径下落到<b>同一个</b> double。可观察的后果在渲染上：
     * {@link QlzgRuleExprSandbox#renderTemplate} 只做 {@code String.valueOf}，
     * 而 {@code Double.toString} 对绝对值小于 10^-3 的数一律走科学计数法 ——
     * 机构把 {@code tolerance} 调成 0.0001（纪律 1 允许它自己调），
     * 命中说明里就印出「差额超出容差 1.0E-4 元」，而那句话要跟着报告归档 30 年。
     * 钉住这件事的是 {@code QlzgRuleExprSandboxTest#paramValuesDoNotRenderInScientificNotation}
     * 与 {@code QlzgRuleExprParamsTest}。
     *
     * <p>⚠️ 判定结果并非全然无关，只是<b>没找到一组能翻的真数</b>：十进制的和与二进制的和
     * 可以差一个 ulp，差额正好落在上界上时就可能翻，而 R06 是 BLOCK 级。
     * 所以照收 —— 但别把它记成「修好了一个误判」，那会在下一次回归里把人带错方向。
     *
     * <p>⚠️ 另外 4 条也从二进制阈值换成十进制阈值：R09 的 {@code p.threshold}、
     * R33 的 {@code p.maxDistanceRatio}、R34 的 {@code p.min} / {@code p.max}、
     * R46 的 {@code p.minPriceRatio} —— 它们都是「一个 {@code Double} 阈值去比一个
     * {@code BigDecimal} 事实」。收完之后 {@link QlzgRuleExprSandbox} 类注释里那句
     * 「全程走十进制精确算术」对 {@code p.*} 也成立了（此前它对这些规则是一句假话）。
     *
     * <p>🔴 <b>只</b>收浮点，整数（{@code minLen} / {@code maxDays} / {@code minCases}）原样留着：
     * 整数在 {@code Long} 与 {@code BigDecimal} 下都是精确的，改它只会把
     * R08 / R12 / R32 / R48 这四条现在跑得好好的比较换一个类型，没有任何收益。
     *
     * <p>⚠️ 用 {@link BigDecimal#valueOf(double)} 而<b>不是</b> {@code new BigDecimal(double)}：
     * 后者收的是那个 double 的<b>精确二进制值</b>，{@code new BigDecimal(0.01)} 是
     * {@code 0.01000000000000000020816681711721685…} —— 印在命中说明里就是
     * 「容差 0.01000000000000000020816681711721685 元」，而那句话要跟着报告归档 30 年。
     * {@code valueOf} 走 {@code Double.toString}，给的是 {@code 0.01}。
     */
    public static Map<String, Object> prefixed(Map<String, Object> params) {
        Map<String, Object> out = new LinkedHashMap<>(params.size());
        params.forEach((key, value) -> out.put(QlzgReviewFactRoots.EXPR_PARAMS_ROOT + "." + key,
                value instanceof Double d ? BigDecimal.valueOf(d) : value));
        return out;
    }

}
