package cn.enlev.ainb.module.qlzg.engine.rule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 {@code expr} 与两个模板列里<b>抽出点号路径</b>
 *
 * <h3>🔴 为什么不用 {@code Expression#getVariableNames()}</h3>
 * 脚本 07 处置 2 写的是「{@code getVariableNames()} 会返回 {@code a.b.c} 这样的完整路径」，
 * <b>这句在 aviator 5.3.3 上是错的</b>（实测：{@code sections.S07A.textLen > 0} 返回
 * {@code [sections]}，只有根）。
 * 而本类的五个消费者要的恰恰是<b>完整路径</b>：
 * <ul>
 * <li>{@code QlzgRuleFactKeysTest} 的反向断言（脚本里出现过的每一个事实名必须在词表里）——
 *     只拿到根的话，「loader 少声明一个叶子」这件事根本测不出来，
 *     而那正是纪律 (a) 要拦的、后果最重的一类缺陷；</li>
 * <li>{@code QlzgRuleRunner} 的锚点推导（命中之后往哪一节 / 哪一个字段跳）；</li>
 * <li>{@code QlzgRuleEnablementGuardTest}（启用的规则不得引用不可用事实）；</li>
 * <li>{@link #extPathsOf}（§11.20.4 铁律 1：规则不得落在 {@code ext_json} 上）——
 *     它要的是 {@code subject.ext.内部风险等级} 这种<b>嵌套</b>形状，
 *     而 AST 只给到 {@code subject}；</li>
 * <li>{@link #neededFactsOf}（I5-e 的保存期校验与运行期建 env 共用同一份引用集合）。</li>
 * </ul>
 * 🔴 所以这里是<b>文本扫描</b>，不是问 aviator。代价是它必须自己认得字面量与函数名，
 * 好处是它<b>不需要表达式能编译</b> —— 而守卫要在「一条写坏了的 expr」上照样跑，
 * 否则「expr 语法错」与「引用了不存在的事实」会互相掩盖。
 *
 * <h3>⚠️ 扫描口径：只认<b>带点号</b>的路径</h3>
 * 48 条 expr 里的事实名最短也是两段（{@code p.tolerance}），
 * 而单段标识符在本引擎里只有三种身份：函数名（{@code include}）、
 * 布尔/空字面量（{@code true} / {@code false} / {@code nil}）、以及局部变量（特性集锁死后没有）。
 * 于是「至少一个点号」这一条判据同时把这三类排除掉，
 * 不需要再维护一份函数名黑名单 —— 🔴 那份黑名单是会被漏的：
 * aviator 的内置函数有几十个，而漏一个的后果是守卫报「词表里没有 {@code string.length}」，
 * 一个假红的守卫会被下一个人直接删掉。
 *
 * <p>⚠️ 唯一还要手工排除的是<b>函数命名空间</b>（{@code math}）：
 * {@code math.abs(...)} 的形状是「标识符 + 点 + 标识符 + 括号」，与事实路径无法从文本上区分。
 * 那份清单在 {@link QlzgReviewFactRoots#functionNamespaces()}，本类只引用它，不再抄一份。
 *
 * @author 走进新时代
 */
public final class QlzgRuleExprPaths {

    private QlzgRuleExprPaths() {
    }

    /**
     * 一段点号路径：两段以上，每段是合法标识符
     *
     * <p>🔴 段内<b>刻意不容忍连字符</b>：aviator 解析不了 {@code sections.S07-1.textLen}
     * （见 {@link QlzgRuleFactKeys#envCodeOf}），所以 expr 里合法的路径不可能带连字符。
     * 这里跟着不容忍，于是 {@code S07-1} 会被扫成 {@code sections.S07} 一个路径 ——
     * 那是<b>对的</b>：那条 expr 本来就编译不过，守卫报出来的名字应当是它真能读到的那一段，
     * 而不是替它假装读到了完整路径。
     */
    private static final Pattern PATH = Pattern.compile(
            "\\b([A-Za-z_][A-Za-z_0-9]*(?:\\.[A-Za-z_][A-Za-z_0-9]*)+)");

    /**
     * 模板占位符 {@code ${x.y.z}}
     *
     * <p>⚠️ 与 {@code QlzgRuleExprSandbox#PLACEHOLDER} 是同一个正则的两份拷贝，
     * 必须同改。刻意不共用一个常量：那边是<b>渲染</b>用的（要拿到分组去查 env），
     * 这边是<b>扫描</b>用的（要拿到分组去比词表），
     * 共用会让「改一处口径」看起来像「两处都改了」，而它们其实服务两条不同的纪律
     * （处置 6 的「解析不到原样留着」 vs 词表反向断言）。
     */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}${]+)}");

    /**
     * 扩展字段引用的 token：{@code ext} / {@code extJson} / {@code ext_json}
     *
     * <h3>🔴 两侧的字界断言不是洁癖，是 48 条种子实测逼出来的</h3>
     * 种子里有 4 条规则的 expr 含 {@code sections.S07A.textLen} 这类路径 ——
     * {@code textLen} 里就躺着 {@code ext} 三个字母。裸用 {@code contains("ext")}
     * 会让这 4 条全部误判，而两个消费者都会被它毁掉：
     * 启动期断言会让应用<b>起不来</b>、报错指向一个根本不存在的问题；
     * 保存期校验会让技术负责人<b>存不下</b>一条完全合规的规则。
     * 加了 {@code (?<![A-Za-z0-9_$])} 之后 {@code textLen} / {@code context} / {@code next}
     * 一律不命中（前面那个字符是标识符字符），实测 48 条 expr 零误报。
     *
     * <p>🔴 右侧用 {@code (?![A-Za-z0-9_$])} 而不是要求后面必须跟 {@code .}，
     * 是为了同时认下裸引用（{@code has(ext_json)}、{@code ext != nil}）。
     * 交替项的顺序在这里不重要：Java 的正则会在 lookahead 失败时回溯到下一个交替项，
     * 所以 {@code ext_json} 不会被 {@code ext} 抢先匹配掉半个词。
     */
    private static final Pattern EXT_REF =
            Pattern.compile("(?<![A-Za-z0-9_$])(?:ext|extJson|ext_json)(?![A-Za-z0-9_$])");

    /**
     * 一段文本里引用的全部点号路径，<b>按首次出现顺序</b>去重
     *
     * <p>🔴 顺序有意义：{@link QlzgRuleRunner} 取「第一个 {@code sections.<CODE>}」当锚点，
     * 而 {@code sort} 决定命中清单的呈现顺序，两者都要求这里的输出是可复现的。
     * 用 {@code HashSet} 的话锚点会随 JVM 的哈希顺序漂 ——
     * 同一份报告跑两次复核，命中记录指向不同的节，而 30 年后没人能解释为什么。
     *
     * @param text {@code expr}，或 {@code message_template} / {@code suggestion_template} 的<b>正文</b>
     *             （不是占位符内部 —— 那一侧走 {@link #placeholdersOf}）
     * @return 不可变列表，无引用时为空
     */
    public static List<String> pathsOf(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        Matcher matcher = PATH.matcher(stripLiterals(text));
        while (matcher.find()) {
            String path = matcher.group(1);
            if (!QlzgReviewFactRoots.functionNamespaces().contains(QlzgRuleFactKeys.rootOf(path))) {
                out.add(path);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(out));
    }

    /**
     * 一段模板里 {@code ${...}} 内部的全部名字，<b>按首次出现顺序</b>去重
     *
     * <p>🔴 与 {@link #pathsOf} 分开，因为两者的<b>取样面不同</b>：
     * 模板的正文里可以合法地出现「详见 ext_json 说明」这类散文，
     * 拿 {@code pathsOf} 去扫整段模板会把散文里的点号串也算成事实引用 ——
     * 而一个恒红的守卫会被下一个人删掉，连同它守的那条规则一起。
     * 所以这里只取 <b>花括号内部</b>。
     *
     * <p>⚠️ 花括号内部<b>不再</b>要求带点号：${@code ${p.minLen}} 是两段，
     * 但机构自建规则的模板里写 {@code ${x}} 这种单段名也是可能的，
     * 而那种名字<b>必须</b>被守卫报出来（词表里没有它 → 渲染时原样留着 →
     * 界面上出现一句带 {@code ${x}} 的命中提示）。放过它等于放过一次用户可见的坏文案。
     */
    public static List<String> placeholdersOf(String template) {
        if (template == null || template.isBlank()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) {
            String name = matcher.group(1).trim();
            if (!name.isEmpty()) {
                out.add(name);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(out));
    }

    /**
     * 一条规则<b>引用到的全部事实名</b> = {@code expr} 的点号路径 ∪ 两个模板列 {@code ${...}} 里的名字
     *
     * <p>🔴 模板那一半<b>不能漏</b>：渲染与判定必须用<b>同一份</b> env（脚本 07 处置 6），
     * 而 {@code calc.determinationReasonBanOnly} / {@code sections.S02.containsCompoundPurpose}
     * 这两个事实是<b>按需</b>算的（见 {@link QlzgRuleFacts} 类注释第二段）——
     * 只报 {@code expr} 那一半的话，一个只在模板占位符里出现的按需事实会渲染成原样的占位符，
     * 而它恰恰是最该给人看的那个判据。
     *
     * <p>🔴 抽成一个方法是因为它有<b>两个消费者，而两边必须算出同一个集合</b>：
     * {@link QlzgRuleRunner} 拿它建 env，I5-e 的保存期校验（{@code QlzgReviewRuleServiceImpl}）
     * 拿它逐个查词表。两份拷贝的坏法很具体：校验那边漏了模板，
     * 于是「模板里写了一个词表外的事实」存得下、跑起来渲染出原文 ——
     * 而配置页上那条规则显示的是「校验通过」。
     *
     * @return 不可变、<b>按出现顺序</b>（expr 先、消息模板次、建议模板末）的集合
     */
    public static Set<String> neededFactsOf(String expr, String messageTemplate, String suggestionTemplate) {
        Set<String> out = new LinkedHashSet<>(pathsOf(expr));
        out.addAll(placeholdersOf(messageTemplate));
        out.addAll(placeholdersOf(suggestionTemplate));
        return Collections.unmodifiableSet(out);
    }

    /**
     * 一段文本里引用的全部<b>根</b>
     *
     * <p>⚠️ 只服务 {@code QlzgSeedRulePinTest} 那条「词表里的根 vs 脚本里用到的根」双向比对。
     * 🔴 引擎自己<b>不要</b>用它做判定：根粒度太粗，
     * 「{@code sections} 这个根声明了」与「{@code sections.S07A.textLen} 这个叶子声明了」
     * 是两件事，而漏的从来是后者。
     */
    public static Set<String> rootsOf(String text) {
        Set<String> roots = new LinkedHashSet<>();
        for (String path : pathsOf(text)) {
            roots.add(QlzgRuleFactKeys.rootOf(path));
        }
        return Collections.unmodifiableSet(roots);
    }

    /**
     * 扫出一段文本里所有引用扩展字段的<b>完整路径</b>，按出现顺序去重
     *
     * <p>🔴 两个消费者问的是同一件事、在两个时刻问，所以判据<b>必须是一份</b>：
     * <ul>
     * <li>{@code QlzgStartupAssertion}（启动期）：库里<b>已经</b>有没有哪条规则坏了 §11.20.4 铁律 1。
     *     48 条种子是脚本 07 直接 INSERT 的，压根没经过保存校验，所以这一道不可省；</li>
     * <li>{@code QlzgReviewRuleServiceImpl}（保存期）：这条<b>正要存进去</b>的规则有没有引用扩展字段。
     *     拦在这里是为了给人一句能读懂的话（{@code REVIEW_RULE_REFERENCES_EXT_JSON}），
     *     而不是让他存下去、等下一次重启时整个应用起不来。</li>
     * </ul>
     * ⚠️ 两份拷贝的坏法很具体：一边放宽一点，就出现「配置页存得下、重启后应用起不来」——
     * 而那是私有化现场最难排的一类故障（改规则的人不在场，起不来的是整个后端）。
     *
     * <h3>🔴 刻意用<b>文本扫描</b>，不用 aviator 的 AST</h3>
     * aviator 5.3.3 已经在 qlzg 的 pom 里，{@code Expression#getVariableNames()} 看着更像「正确做法」，
     * 但它在这里会<b>漏</b>而不是更准：
     * ① 它只返回<b>顶层</b>变量名，于是 {@code subject.ext.inner_risk_level}
     *    给出的是 {@code subject}，嵌套那一层看不见 —— 而这正是方案 §11.20.4 那段伪代码
     *    （{@code path.startsWith("ext.")}）同样漏掉的形状；
     * ② 它要求文本<b>能编译</b>，而 {@code ext.内部风险等级}（非 ASCII 标识符，不是合法 aviator）
     *    走 AST 的话要么抛一个与扩展字段无关的编译错误、要么被 catch 掉从而<b>通过</b>，
     *    两种都不是要的结果；
     * ③ 顺带把「语法是否合法」变成本方法的职责，那是 {@code QlzgRuleExprSandbox#compile} 的事，
     *    混在这里会让一条写错的 expr 报成「隔离被破坏」。
     *
     * <p>🔴 匹配在<b>剔掉字符串字面量之后</b>的文本上做，路径却从<b>原文</b>上截：
     * 剔除是为了不让 {@code report.textSuffix == 'ext'} 这类字面量误判
     * （48 条种子里有 8 条含单引号字面量，形如 {@code category.categoryCode != 'DATA_ASSET'}，
     * 所以字面量在真实 expr 里是常态、不是假想），
     * 从原文截是因为剔过的文本里字面量已经变成空格、截出来是一串空白。
     * 两者对得上是因为剔除是<b>等长替换</b>，偏移量原样保留。
     *
     * @param text {@code expr} 原文。🔴 扫<b>模板</b>列请用 {@link #templateExtPathsOf} ——
     *             不要拿整段模板喂进来：模板正文是给人读的中文散文，
     *             「详见 ext_json 说明」这类句子会被误判成违规，
     *             而一条红得没道理的断言会被下一个人直接删掉
     * @return 不可变集合，无引用时为空
     */
    public static Set<String> extPathsOf(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        String codeOnly = stripLiterals(text);
        Set<String> paths = new LinkedHashSet<>();
        Matcher matcher = EXT_REF.matcher(codeOnly);
        while (matcher.find()) {
            paths.add(pathAround(text, matcher.start(), matcher.end()));
        }
        return Collections.unmodifiableSet(paths);
    }

    /**
     * 一段<b>模板</b>里 {@code ${...}} <b>内部</b>引用的全部扩展字段路径
     *
     * <p>🔴 它就是 {@link #placeholdersOf} 套 {@link #extPathsOf}，
     * 而这一步组合<b>必须写在这里、不能在两个消费者里各写一遍</b>：
     * 判据是同一份（§11.20.4 铁律 1），取样面也是同一份（只取花括号内部）。
     * 两个消费者是 {@code QlzgStartupAssertion}（启动期，扫库里<b>已经有</b>的行）与
     * {@code QlzgReviewRuleServiceImpl}（保存期，扫<b>正要存进去</b>的那一行），
     * 任何一边多扫一点就出现「配置页存不下、而库里那 48 行种子照样过」或者反过来。
     *
     * <p>🔴 为什么模板也要扫 —— 它<b>不是</b>只影响文案：
     * 模板里的 {@code ${subject.ext.内部风险等级}} 同样会进 env
     * （{@link #neededFactsOf} 把两个模板列一起算进「这条规则引用到的事实」），
     * 而 {@code QlzgRuleFactLoader} 压根<b>不装载</b>扩展字段（铁律 1 的运行期那一半），
     * 于是那个占位符渲染不出来，{@code renderTemplate} 对查不到的占位符<b>原样留着</b>
     * （脚本 07 处置 6）。结果是评估师在命中提示上读到一句
     * 「建筑面积 ${subject.ext.内部风险等级} 与本机构口径不符」——
     * 判定早就给出结论了，一次都不报错，只有那句文案是坏的。
     * 与 I4 那个「法定报告纸上印着【缺值】total_price」是同一类缺陷。
     *
     * <p>🔴 取样面<b>只</b>限花括号内部，整段模板一律不扫：
     * 模板其余部分是给人读的中文散文，「详见 ext_json 说明」这类句子是完全合法的写法，
     * 而 {@link #extPathsOf} 的字界断言认的是「前后不是 {@code [A-Za-z0-9_$]}」——
     * 全角括号<b>正是</b>这样的字符，于是那句散文会命中。
     * 命中之后本断言会让<b>整个后端起不来</b>，
     * 而一条红得没道理的断言会被下一个人直接删掉，连同它守的那条铁律一起。
     *
     * @param template {@code message_template} 或 {@code suggestion_template} 的原文，可空
     * @return 不可变集合，无引用时为空
     */
    public static Set<String> templateExtPathsOf(String template) {
        Set<String> out = new LinkedHashSet<>();
        for (String name : placeholdersOf(template)) {
            out.addAll(extPathsOf(name));
        }
        return Collections.unmodifiableSet(out);
    }

    /**
     * 从命中的 token 向两侧扩成完整路径：{@code subject.ext.inner_risk_level > 0} → 整串路径
     *
     * <p>🔴 报整串而不是只报 {@code ext} 这三个字母，是因为「哪个字段」才是可操作的信息：
     * 运维要拿它去 {@code qlzg_field_def} 里找到那一行，或者去改那条 expr。
     * 只报 {@code ext} 的话，一条 {@code a && b && c} 的长 expr 里他还要自己找一遍。
     *
     * <p>⚠️ 扩路径认下 {@link Character#isLetterOrDigit} 的全部字符，所以中文也扩得进去 ——
     * {@code ext.内部风险等级} 要在报错里<b>原样</b>出现。
     * 🔴 刻意<b>不含</b>引号，所以向左向右扩到字符串字面量边界就自然停下，
     * 这与 {@link #stripLiterals} 是两道各自独立的保险。
     */
    private static String pathAround(String text, int start, int end) {
        int from = start;
        while (from > 0 && isPathChar(text.charAt(from - 1))) {
            from--;
        }
        int to = end;
        while (to < text.length() && isPathChar(text.charAt(to))) {
            to++;
        }
        return text.substring(from, to);
    }

    private static boolean isPathChar(char c) {
        return c == '.' || c == '$' || c == '_' || Character.isLetterOrDigit(c);
    }

    /**
     * 把单引号 / 双引号字面量替成<b>等长</b>空白，返回的字符串偏移量与原文逐位对齐
     *
     * <p>🔴 等长是为了让报错信息里的位置仍然对得上原文：
     * {@link QlzgRuleRunner} 要把「引用了不可用事实」的那一条写成 {@code error_msg}，
     * 而运维拿着它去对 expr 原文时，位置漂了等于没给。
     *
     * <p>🔴 逐字符扫而不是用一个 {@code '[^']*'|"[^"]*"} 正则，为的是认下两件事：
     * ① 转义（{@code 'a\'b'}）—— 正则会在 {@code \'} 处提前收尾，
     * 于是字面量后半截被当成代码扫；
     * ② <b>未闭合</b>的字面量 —— 正则整段匹配不上、于是一个字符都不剔，
     * 而 {@code report.textSuffix == 'ext} 这条坏 expr 会被报成「引用了扩展字段」，
     * 真相是它少了一个引号。
     * ⚠️ 未闭合时替到文本末尾就停：那是<b>坏 expr</b>（aviator 会编译失败），
     * 该由 {@code QlzgRuleExprSandbox#compile} 拦，不该由这里把它猜成
     * 「大概不是字面量」然后继续扫 —— 猜错的方向是让判据变松，而这类判据宁可报多不可报少。
     */
    private static String stripLiterals(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\'' && c != '"') {
                out.append(c);
                continue;
            }
            int end = literalEnd(text, i, c);
            out.append(" ".repeat(end - i));
            i = end - 1;
        }
        return out.toString();
    }

    /** 字面量的结束位置（<b>不含</b>结束引号之后的字符），未闭合则返回文本长度 */
    private static int literalEnd(String text, int from, char quote) {
        for (int i = from + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == quote) {
                return i + 1;
            }
        }
        return text.length();
    }

}
