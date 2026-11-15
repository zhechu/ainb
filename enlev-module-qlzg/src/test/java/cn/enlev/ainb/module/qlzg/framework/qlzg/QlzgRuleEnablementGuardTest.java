package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewFactRoots;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleExprPaths;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFactKeys;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFactLoader;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFacts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 「一条规则只有在它引用的<b>每一个</b>事实都真能算出来时才启用」—— 双向钉住这句判据
 *
 * <h3>🔴 这一条判据是 I5 全部设计里唯一一处<b>主动少做功能</b>的地方</h3>
 * 脚本 07 灌了 38 条启用规则，而其中 10 条引用了本版本压根没有数据源的事实
 * （签章模块在 I30、{@code qlzg_provenance} 在 I6、{@code value_type_matrix} 连内容都还没定）。
 * 那 10 条已由脚本 21 翻成 {@code enabled = 0}，其中 R31 又由脚本 27 随 I6-a 翻回
 * （{@code qlzg_provenance} 的写入方到位了）。本类钉的就是「翻得对不对、有没有漏、
 * 解封的那一条是不是<b>真的</b>解了 —— 判据、写入方与文案三样齐不齐」。
 *
 * <p>🔴 为什么不能靠「给算不出来的事实填个中性值」把 38 条都跑起来 —— 两个结局都更坏：
 * <ul>
 *   <li><b>恒绿</b>：R14 的 {@code signs.nonAppraiserSignerCount} 填 0 → 永远通过 →
 *       法定评估的签名人资格从来没被核过，而<b>档案里写着「R14 未命中」</b>，
 *       且那份档案要存 30 年（§9.6）。这是把「没查」记成「查过、没问题」；</li>
 *   <li><b>恒红</b>：R13 的 {@code signs.signerCount} 填 0 → 永远命中 BLOCK →
 *       上线当天每份报告都定不了稿，报错说「签名人数不足 2」，
 *       而排查的人会先去查签名数据 —— 那里到 I30 之前什么都没有。</li>
 * </ul>
 * 停用是唯一诚实的处置：{@code qlzg_review_run} 记的是「这一版规则集里 R14 不参与」，
 * 而 2028 年那一版里它参与。档案没有说谎，只是说了两个不同版本的话。
 *
 * <h3>🔴 取样面是 expr <b>加两个模板列</b>，不是只有 expr</h3>
 * 处置 6：模板里的 {@code ${x.y.z}} 与 expr 解析在<b>同一个 env</b> 上。
 * 所以模板里引用一个算不出来的事实，后果与 expr 里引用它<b>完全一样</b> ——
 * 按纪律 (a) 整次运行 FAILED，而不是「那句话里少个数」。
 * 🔴 只扫 expr 的守卫会漏掉这一整类，而它<b>恰好</b>是最容易犯的一类：
 * 写模板的人想的是「这里该把重算出来的总价印给他看」，
 * 他不会去查那个事实算不算得出来 —— 而 expr 那边他会查，因为 expr 编译不过就发现了。
 * R06 的种子模板正是这么坏的（{@code ${calc.recomputedTotalPrice}}），
 * 由脚本 24 摘掉。
 *
 * <h3>⚠️ 本类读的是 {@link QlzgSeedRuleScript#effective()}，不是脚本 07</h3>
 * 脚本 21 翻过 10 条 enabled、脚本 22 收窄过 R27 的 expr、脚本 27 翻回 R31 并改了它的三段文案、
 * 脚本 33 给 R06 的容差加上了单价的舍入余量、脚本 43 新增了 R49–R55 七条。
 * 只读脚本 07 的守卫会对这五件事全部放行，而它绿得很像样 ——
 * 倒数第二件放行掉的是一条<b>恒红的 BLOCK</b>，最后一件放行掉的是<b>七条规则的全部判定面</b>
 * （{@code QlzgSeedRulePinTest} 读的就是原文，
 * 所以它钉不了这两件事，两边分工见那个类的注释）。
 *
 * @author 走进新时代
 */
public class QlzgRuleEnablementGuardTest {

    /**
     * 🔴 生效口径：<b>36 开 / 19 关，共 55 条</b>。改这里之前先读 {@link QlzgSeedRuleScript} 的类注释
     *
     * <p>这两批「关」的理由不同、解封条件也不同，所以钉的是<b>具体哪 19 条</b>而不只是数量 ——
     * 数量对但关错了同样致命：把 R37（企业价值收益法，I17）打开、把 R01（章节齐备）关掉，
     * 数量还是 36/19，而「报告缺章节」从那一刻起不再被拦，且没有任何一处会报错。
     *
     * <p>📌 28 → 29 是脚本 27（I6-a）翻回 R31 的结果：那一条由脚本 21 停用，
     * 理由是 {@code qlzg_provenance} 的写入方还没到、表恒空会让它恒绿。
     * 解封的三件事（供事实、供写入方、对文案）写在脚本 27 第 1 节。
     *
     * <p>📌 29 → 36 与 48 → 55 是<b>脚本 43</b>（I5，R49–R55 七条）的结果：
     * 七条全部 {@code enabled = 1}，所以「开」加 7 而「关」一条不动。
     * 🔴 那七条能进本类的取样面，靠的是 {@link QlzgSeedRuleScript} 会解析
     * 脚本 07 <b>之后</b>的 {@code INSERT INTO qlzg_review_rule}；在那之前它只叠 UPDATE，
     * 于是脚本 43 灌的七条对本类<b>完全隐形</b> —— 而隐形不等于报错：
     * 本类会照着 48 条把每一条断言跑绿，包括「启用的规则只引用可用事实」那一条，
     * 而它恰恰是这七条最该被核的地方（九个新事实键里有一个是 §10.3 之外新加的）。
     * 所以 {@link #EXPECTED_TOTAL} 与 {@link #EXPECTED_ENABLED} 两个数<b>必须一起动</b>：
     * 只动前者，那七条仍然隐形，而本类会绿着报告「一共 48 条」。
     *
     * <p>🔴 交接文档 §10.7 / §8.3 写的是「34 开 / 19 关 / 共 53 条」，那是<b>笔误</b>：
     * 七条全开 ⟹ 29 + 7 = 36、48 + 7 = 55。以本类与库里实测为准（脚本 43 自检 1
     * 报的就是 36 / 19 / 55，已在沙箱跑过两遍，第二遍「本次插入 = 0」）。
     */
    private static final int EXPECTED_ENABLED = 36;

    /** 生效集的行数。🔴 与 {@link #EXPECTED_ENABLED} 一起动，理由见上面那段 */
    private static final int EXPECTED_TOTAL = 55;

    /** 脚本 07 处置 5 关掉的 10 条：它们的迭代在 MVP 之外，事实源那张表<b>还没建</b> */
    private static final List<String> OFF_ITERATION_NOT_BUILT = List.of(
            "R37", "R38", "R39", "R40", "R41", "R42", "R43", "R44", "R45", "R46");

    /**
     * 脚本 21 第 4 节关掉的 10 条里<b>还没解封的 9 条</b>：表建了，
     * 但 expr 引用的<b>某几个</b>事实算不出来
     *
     * <p>🔴 R31 已由脚本 27（I6-a）翻回，所以它<b>不在</b>这个清单里。
     * 摘名字的时候连带摘 {@link #EXPECTED_ENABLED}，两个数一起动 ——
     * 只动一个的表现是「停用的那 19 条与本类钉的两批对不上」，
     * 而报错里列的是<b>差集</b>，读的人会去查那条多出来的规则，
     * 不会去查一个已经过期了的计数
     */
    private static final List<String> OFF_FACT_UNAVAILABLE = List.of(
            "R03", "R13", "R14", "R18", "R19", "R24", "R30", "R33", "R35");

    // ==================== ① 正向：启用的规则不得引用不可用事实 ====================

    @Test
    @DisplayName("每一条启用的规则，它 expr 与两个模板列引用的事实全部 available=true")
    void enabledRulesOnlyReferenceAvailableFacts() {
        Set<String> unavailable = QlzgRuleFactKeys.unavailable();
        Map<String, String> violations = new LinkedHashMap<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            if (!rule.isEnabled()) {
                continue;
            }
            for (String fact : referencedFacts(rule)) {
                if (unavailable.contains(fact)) {
                    QlzgRuleFactKeys.Fact declared = QlzgRuleFactKeys.of(fact);
                    violations.merge(rule.ruleCode(), fact, (a, b) -> a + "、" + b);
                    assertTrue(declared != null && !declared.available(),
                            "自检：" + fact + " 在不可用集合里却查得到 available=true，词表自相矛盾");
                    assertTrue(declared != null && declared.note() != null
                                    && !declared.note().isBlank(),
                            fact + " 标了 available=false 却没写「谁在哪个迭代供上它」——"
                                    + "解封的人要靠那句话判断现在能不能开");
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "这些启用的规则引用了本版本算不出来的事实：" + violations
                        + "。🔴 两条出路，都不包括「给那个事实填个中性值」："
                        + "① 把规则翻成 enabled=0（写一个增量脚本，别回头改脚本 07），"
                        + "并在脚本里写明解封条件；"
                        + "② 把事实真的供上（那通常意味着建表 / 加列，是一个迭代的活）。"
                        + "填中性值的后果见本类注释：恒绿的那一种会把「没查」记成「查过、没问题」，"
                        + "而那份记录要存 30 年");
    }

    @Test
    @DisplayName("反过来：每一个 available=false 的事实，引用它的规则确实都是停用的")
    void everyUnavailableFactIsOnlyReferencedByDisabledRules() {
        // 🔴 这一条与上面那条<b>不是</b>同义反复：上面那条遍历「启用的规则」，
        //    这一条遍历「不可用的事实」。差集非空的情形是具体的 ——
        //    某个事实只被【模板列】引用、没有被任何 expr 引用，
        //    而取样面写漏了模板列的话，上面那条看不见它，这一条也看不见它。
        //    所以这一条要独立走一遍全部 55 行，把「哪个事实被谁引用」摊开来核。
        Map<String, List<String>> enabledReferrers = new LinkedHashMap<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            if (!rule.isEnabled()) {
                continue;
            }
            for (String fact : referencedFacts(rule)) {
                if (QlzgRuleFactKeys.unavailable().contains(fact)) {
                    enabledReferrers.computeIfAbsent(fact, k -> new ArrayList<>())
                            .add(rule.ruleCode());
                }
            }
        }
        assertTrue(enabledReferrers.isEmpty(),
                "这些不可用事实仍被启用的规则引用着：" + enabledReferrers);

        // 🔴 还要核一件事：不可用事实不能是【凭空】不可用 ——
        //    词表里每一个 available=false 的键都必须至少被一条规则引用过，
        //    否则它就是「为了凑一份清单而写进来的名字」，
        //    而那种名字会一直躺在词表里，等一个永远不来的解封时机
        Set<String> referencedByAnyone = new TreeSet<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            referencedByAnyone.addAll(referencedFacts(rule));
        }
        List<String> orphan = new ArrayList<>();
        for (String fact : new TreeSet<>(QlzgRuleFactKeys.unavailable())) {
            if (!referencedByAnyone.contains(fact)) {
                orphan.add(fact);
            }
        }
        assertTrue(orphan.isEmpty(),
                "词表把这些事实标成 available=false，而 55 条规则（含停用的）一条都没引用它们："
                        + orphan + "。🔴 要么是从 V5 §11.9 抄清单时抄多了一个名字，"
                        + "要么是某条规则的 expr 被改过、把它甩掉了 —— 后者更值得查："
                        + "改 expr 会让 rule_set_version 这个内容指纹变化，"
                        + "而指纹变了却没人在档案里说明「判定面收窄了」，"
                        + "30 年后没人能解释那一版到底判了什么");
    }

    // ==================== ② 反向：引用到的每一个名字都必须在词表里 ====================

    @Test
    @DisplayName("55 条 expr 与两个模板列里出现的每一个事实名，都在 QlzgRuleFactKeys 里")
    void everyReferencedFactIsInTheVocabulary() {
        Set<String> declared = QlzgRuleFactKeys.keys();
        Map<String, String> unknown = new LinkedHashMap<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            for (String fact : referencedFacts(rule)) {
                if (!declared.contains(fact)) {
                    unknown.merge(rule.ruleCode() + (rule.isEnabled() ? "（启用）" : "（停用）"),
                            fact, (a, b) -> a + "、" + b);
                }
            }
        }
        assertTrue(unknown.isEmpty(),
                "这些事实名被规则引用了、而词表里没有：" + unknown
                        + "。🔴 后果不是报错，是<b>每一份报告都复核失败</b>："
                        + "loader 按词表声明事实，词表里没有 ⟹ env 里没有 ⟹ "
                        + "aviator 读到不存在的变量就抛（NIL_WHEN_PROPERTY_NOT_FOUND = false）⟹ "
                        + "整次运行 run_status = FAILED、定稿被拦（脚本 07 纪律 (a)）。"
                        + "那是一次响的失败，但它响在<b>用户点定稿</b>那一刻，"
                        + "而不是在写规则的人手上 —— 所以要在 CI 里拦住");
    }

    @Test
    @DisplayName("loader 的自检覆盖了词表里每一个 available=true 的事实——selfCheck 不是空转")
    void loaderSelfCheckCoversEveryAvailableFact() {
        // 🔴 QlzgRuleFactLoader#selfCheck 的判据是「词表里 available=true 的键，
        //    除了 CONDITIONAL_FACTS 那五个，一个都不能少」。
        //    而 CONDITIONAL_FACTS 是【例外】—— 例外越多，自检越松。
        //    这一条钉住例外的规模与身份：前三个是 R06 的输入格，
        //    后两个是由其中两格派生的（单价 × 面积的积，与单价那一位小数的舍入余量），
        //    五个都是「报告正文里那一格没填」时故意不放进 env 的（纪律 (a) 要的就是一次响的失败）。
        //    往这个集合里加第六个名字之前，先想清楚它是不是同一个理由 ——
        //    「本版本压根没有数据源」【不是】，那种要停用引用它的规则。
        assertEquals(Set.of("fields.total_price.rendered",
                        "fields.unit_price.rendered",
                        "fields.building_area.rendered",
                        "calc.recomputedTotalPrice",
                        "calc.unitPriceRoundingSlack"),
                QlzgRuleFactLoader.CONDITIONAL_FACTS,
                "条件性事实的集合变了。🔴 加名字之前先读 QlzgRuleFactLoader 里那个集合的注释："
                        + "「不放进 env」是一种<b>故意让整次运行 FAILED</b> 的手法，"
                        + "只对「这份报告确实缺那一格」成立；"
                        + "拿它去处理「这个事实本版本算不出来」是错的 —— 那要停用规则");

        for (String fact : QlzgRuleFactLoader.CONDITIONAL_FACTS) {
            QlzgRuleFactKeys.Fact declared = QlzgRuleFactKeys.of(fact);
            assertTrue(declared != null && declared.available(),
                    fact + " 在 CONDITIONAL_FACTS 里，而词表说它 available=false —— "
                            + "两件事不兼容：算不出来的事实要停用引用它的规则，"
                            + "而不是留着规则、指望 env 里少一个键");
        }
    }

    @Test
    @DisplayName("🔴 R06 的容差里带着单价舍入余量——摘掉它就是又一条恒红的 BLOCK")
    void r06ToleranceCarriesTheUnitPriceRoundingSlack() {
        QlzgSeedRuleScript.Rule r06 = QlzgSeedRuleScript.effectiveByCode().get("R06");
        assertTrue(r06 != null && r06.isEnabled(), "R06 应当存在且启用，实际：" + r06);

        Set<String> facts = referencedFacts(r06);
        assertTrue(facts.contains("calc.unitPriceRoundingSlack"),
                "R06 的取样面（expr + 两个模板列）里没有单价舍入余量，实际引用：" + facts
                        + "。🔴 后果是<b>面积 &gt; 2 平方米的每一份报告</b>都被这条 BLOCK 拦在定稿外："
                        + "单价只印到 2 位小数，半个刻度 × 面积（120 平方米时是 0.6 元）"
                        + "远超 p.tolerance 那个 0.01 元，而唯一的出路「豁免一条 BLOCK」"
                        + "正是 §11.9.1 纪律 3 点名要防的循环。"
                        + "改它之前先读脚本 33 第 1 节与 QlzgRuleFactLoader#putTotalPriceCrossCheck");

        // 🔴 纪律 3 还要求命中说明里含【判定用到的原始数值与阈值】。
        //    容差从「0.01」变成「0.01 + 余量」之后，只印 p.tolerance 的那句话会把一次
        //    <b>正确</b>的判定说成「差额 0.36 元 &gt; 容差 0.01 元」——
        //    读的人只会去核那两个数，核不出为什么放行了，而那句话要跟着报告归档 30 年
        assertTrue(QlzgRuleExprPaths.placeholdersOf(r06.messageTemplate())
                        .contains("calc.unitPriceRoundingSlack"),
                "R06 的命中说明没把余量印出来，实际是：" + r06.messageTemplate());

        // 🔴 只有 R06 该读它。这个余量是按「<b>单价</b>那一位小数的半个刻度 × 建筑面积」算的，
        //    它只对「总价 = 单价 × 面积」这一个等式成立；
        //    换一条规则去读它，等于把一个专项补偿当成通用容差用
        List<String> others = new ArrayList<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            if (!"R06".equals(rule.ruleCode())
                    && referencedFacts(rule).contains("calc.unitPriceRoundingSlack")) {
                others.add(rule.ruleCode());
            }
        }
        assertTrue(others.isEmpty(),
                "这些规则也引用了单价舍入余量：" + others
                        + "。🔴 它不是一份额外的通用容差，只是单价那一位小数的舍入补偿；"
                        + "别的规则要放宽阈值，去动它自己的 expr_params（纪律 1）");
    }

    // ==================== ③ p.* 参数：纪律 1 ====================

    @Test
    @DisplayName("expr 与模板里引用的每一个 p.X，都在那条规则自己的 expr_params 里")
    void everyReferencedParamIsDeclaredInExprParams() {
        Map<String, String> missing = new LinkedHashMap<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            if (!rule.isEnabled()) {
                continue;
            }
            Set<String> declared = paramKeys(rule);
            for (String name : paramNames(rule)) {
                if (!declared.contains(name)) {
                    missing.merge(rule.ruleCode(), name, (a, b) -> a + "、" + b);
                }
            }
        }
        assertTrue(missing.isEmpty(),
                "这些启用的规则引用了 p.* 参数，而它自己的 expr_params 里没有：" + missing
                        + "。🔴 后果是整次运行 FAILED（QlzgRuleFacts#envFor 只放 expr 用得到的那几个键，"
                        + "而它按 expr_params 供值）—— 与②那一条同一个结局，"
                        + "只是坏的地方从词表挪到了种子行");
    }

    @Test
    @DisplayName("expr_params 里的每一个键都被引用过——机构调了一个没人读的阈值比没有阈值更坏")
    void everyDeclaredParamIsReferenced() {
        // 🔴 「被引用」有【两种】形状，只认第一种会把三条合法配置报成违例：
        //    ① expr / 模板里写 p.<key>（R06 的 p.tolerance 那种）；
        //    ② 由 Java 按需算：R08 的词表藏在 calc.determinationReasonBanOnly 这个布尔背后，
        //       R22 的藏在 sections.S02.containsCompoundPurpose 背后，R54 的三个词表藏在
        //       report.mutuallyExclusive* 背后 —— expr 里【一次都不出现】p.banPhrases /
        //       p.compoundPhrases / p.groups，而 QlzgRuleFacts#envFor 读的正是它们。
        //    纪律 1 要的是「机构改了它、判定跟着变」，②满足这一条，所以白名单是
        //    QlzgRuleFacts.JAVA_READ_PARAMS（public，且下面那条断言钉住它的身份与规模）。
        // 🔴 R53 的 scaleYuanWan 是【第三种】形状，刻意【不在】这个白名单里：
        //    Java 也直读它（envFor 里那句 QlzgRuleExprParams.integer），但它的值同时被
        //    R53 的 message_template 以 ${p.scaleYuanWan} 印出来（脚本 07 纪律 3 的要求：
        //    命中说明里实际值与阈值两个都要看得见），所以它走①就能过本条断言。
        //    把它加进白名单等于宣布「一个参数可以在 expr 与两个模板列里【一处都不出现】」——
        //    而那句话正是本条断言要拦的违例。加进去之后下面那个循环会少查一个键，
        //    而少查的那个键恰好是【唯一】一个「机构改了它、界面上什么都看不出来」的形状。
        assertEquals(Set.of("banPhrases", "compoundPhrases", "groups"),
                QlzgRuleFacts.JAVA_READ_PARAMS,
                "Java 直读的 expr_params 键变了。🔴 加名字之前先读 QlzgRuleFacts 里那个集合的注释："
                        + "它是本条断言的白名单，扩它等于宣布「这个参数没人读也没关系」，"
                        + "而真正的违例长得就是那样：机构在配置页把阈值改了、保存成功、"
                        + "界面上显示新值、判定用的还是旧值，全程 200 无异常");

        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            Set<String> referenced = paramNames(rule);
            List<String> unread = new ArrayList<>();
            for (String key : paramKeys(rule)) {
                if (!referenced.contains(key) && !QlzgRuleFacts.JAVA_READ_PARAMS.contains(key)) {
                    unread.add(key);
                }
            }
            if (unread.isEmpty()) {
                continue;
            }
            // 🔴 停用的规则可以有「还没接上」的阈值，启用的不行。
            //    这不是给停用规则开后门：R46 的 filingMonthsFromBaseDate 是
            //    regulatory.withinFilingWindow 那个【本版本算不出来的事实】的输入，
            //    而那条规则正因为这个事实被翻成 enabled=0（①②两条断言钉着）。
            //    于是「哪天有人写脚本把 R46 翻回 enabled=1 而没接上这个参数」会在这里响 ——
            //    而那一刻恰恰是最容易漏的：翻 enabled 只改一个数字，diff 里看不见别的。
            assertTrue(!rule.isEnabled(),
                    rule.ruleCode() + " 是【启用】的，而它 expr_params 里这些键"
                            + "expr 与两个模板列一次都没引用、也不在 Java 直读的那两个里：" + unread
                            + "。🔴 §11.9.1 纪律 1 说的是「阈值放 expr_params，改阈值不发版」，"
                            + "而一个没人读的键恰恰把这句话变成假的：机构在配置页上把它从 365 改成 180，"
                            + "保存成功、界面上显示 180，判定用的还是别的数 —— 全程 200 无异常。"
                            + "改法是把 expr 里的硬编码数字换成 p.<key>，或者把这个键从种子里删掉");
        }
    }

    // ==================== ④ 生效口径 ====================

    @Test
    @DisplayName("生效的 enabled 分布是 36 开 / 19 关（共 55 条），且停用的正好是那两批")
    void effectiveEnablementMatchesTheTwoBatches() {
        List<String> on = new ArrayList<>();
        List<String> off = new ArrayList<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            assertTrue(rule.enabled() == 0 || rule.enabled() == 1,
                    rule.ruleCode() + " 的 enabled 既不是 0 也不是 1：" + rule.enabled());
            (rule.enabled() == 1 ? on : off).add(rule.ruleCode());
        }
        // 🔴 先钉<b>分母</b>再钉分子：分母错了（例如 QlzgSeedRuleScript 没解析出脚本 43 那七条）
        //    时，只报「启用的不是 36 条」会把人引去查 enabled，而真实原因是生效集少了七行
        assertEquals(EXPECTED_TOTAL, on.size() + off.size(),
                "生效集不是 " + EXPECTED_TOTAL + " 条，实际 " + (on.size() + off.size())
                        + " 条（开 " + on.size() + " / 关 " + off.size() + "）。"
                        + "🔴 先去确认 QlzgSeedRuleScript 有没有把脚本 07 <b>之后</b>新增规则行的"
                        + "那些 INSERT 叠进来（它按文件名顺序解析 INSERT 与 UPDATE 两类锚点）—— "
                        + "少叠一句的表现正是这里少几条，而它不会报错");
        assertEquals(EXPECTED_ENABLED, on.size(),
                "启用的规则不是 " + EXPECTED_ENABLED + " 条，实际：" + on);

        Set<String> expectedOff = new TreeSet<>();
        expectedOff.addAll(OFF_ITERATION_NOT_BUILT);
        expectedOff.addAll(OFF_FACT_UNAVAILABLE);
        assertEquals(expectedOff, new TreeSet<>(off),
                "停用的那 19 条与本类钉的两批对不上。"
                        + "🔴 差集里若出现一条<b>新增</b>的停用，先去读那个增量脚本的理由："
                        + "「顺手停用一条一直红的 BLOCK」是 §11.9.1 纪律 3 点名要防的循环 —— "
                        + "一直红的规则会被反复豁免，豁免多了它就等于不存在，"
                        + "而停用比豁免更彻底：它连痕迹都不留。"
                        + "确认理由成立之后，把它加进上面那两个清单之一（选对那一批，"
                        + "两批的解封条件不同），并同步改 EXPECTED_ENABLED");
    }

    @Test
    @DisplayName("R13 与 R14 必须同时停用——只开 R14 等于把「一个签名人都没有」判成合格")
    void signerRulesAreDisabledTogether() {
        Map<String, QlzgSeedRuleScript.Rule> byCode = QlzgSeedRuleScript.effectiveByCode();
        assertEquals(byCode.get("R13").enabled(), byCode.get("R14").enabled(),
                "R13（签名人数 ≥ 2）与 R14（签名人须为评估师）的 enabled 不一致。"
                        + "🔴 只开 R14 是这两条里更坏的一种：signerCount 供不上时 loader 不填它，"
                        + "于是 R14 的 nonAppraiserSignerCount 也只能是 0 —— 恒绿，"
                        + "而档案里写着「签名人资格已核、无异常」。"
                        + "解封的条件是 I30 建出 qlzg_sign / qlzg_org_appraiser 两张表，"
                        + "那一天两条一起开");
    }

    @Test
    @DisplayName("被 QlzgSeedRuleScript 整体跳过的语句，一条也没碰过参与判定的列")
    void skippedStatementsTouchNoScannedColumn() {
        List<QlzgSeedRuleScript.Skipped> skipped = QlzgSeedRuleScript.skippedStatements();
        for (QlzgSeedRuleScript.Skipped item : skipped) {
            for (String column : item.columns().split("、")) {
                assertTrue(!SCANNED.contains(column),
                        "有一条被跳过的 UPDATE 碰了参与判定的列：" + item
                                + "。🔴 这说明 QlzgSeedRuleScript 的解析器该扩了 —— "
                                + "本类所有断言都建立在「生效的那一份是完整的」之上，"
                                + "少叠一句就等于回到「只读脚本 07」");
            }
        }
        // 🔴 至少要说清楚跳过了什么：一份「什么都没跳过」的报告与
        //    「解析器压根没找到那些语句」长得一模一样
        assertTrue(skipped.size() >= 1,
                "一条被跳过的语句都没有。🔴 脚本 22 第 4 节那句给 R04 的 description 用 CONCAT 追加，"
                        + "本类认不出函数调用，所以它必须在跳过清单里 —— "
                        + "它不在，说明 UPDATE 的锚点正则没匹配上，"
                        + "而那种情况下本类会安静地返回「脚本 07 的原样」，全部断言照绿");
    }

    private static final Set<String> SCANNED = Set.of(
            "rule_code", "law_domain", "severity", "expr", "expr_params",
            "target_kind", "message_template", "suggestion_template", "enabled");

    // ==================== 取样 ====================

    /**
     * 一条规则引用的<b>事实名</b>（不含 {@code p.*}），取样面 = expr + 两个模板列的 {@code ${...}} 内部
     *
     * <p>🔴 模板那两列走 {@link QlzgRuleExprPaths#placeholdersOf}（只取花括号内部），
     * 不走 {@code pathsOf}：模板的<b>正文</b>是给人读的散文，
     * 里面可以合法地出现 {@code qlzg_org.report_no_pattern} 这种表名列名，
     * 拿 {@code pathsOf} 扫整段会把它们当成事实引用 ——
     * 而一个恒红的守卫会被下一个人直接删掉，连同它守的那条判据一起。
     */
    private static Set<String> referencedFacts(QlzgSeedRuleScript.Rule rule) {
        Set<String> out = new LinkedHashSet<>();
        for (String path : QlzgRuleExprPaths.pathsOf(rule.expr())) {
            // 🔴 expr 里的 p.* 不是事实，是这条规则自己的可调阈值（§11.9.1 纪律 1）：
            //    它不在词表里、也【不该】在 —— 词表钉的是「一份报告算得出哪些事实」，
            //    而 p.* 的值来自规则行自己那一列，55 条各有各的。
            //    不过滤的话，②那一条会把 R06 的 p.tolerance 报成「词表里没有的事实名」，
            //    而报错写的后果是「每一份报告都复核失败」—— 一句关于一个【正确】写法的假警报。
            //    p.* 归下面 paramNames / ③那两条管。
            if (!QlzgReviewFactRoots.EXPR_PARAMS_ROOT.equals(QlzgRuleFactKeys.rootOf(path))) {
                out.add(path);
            }
        }
        for (String name : QlzgRuleExprPaths.placeholdersOf(rule.messageTemplate())) {
            addIfFact(out, name, rule);
        }
        for (String name : QlzgRuleExprPaths.placeholdersOf(rule.suggestionTemplate())) {
            addIfFact(out, name, rule);
        }
        return out;
    }

    private static void addIfFact(Set<String> out, String name, QlzgSeedRuleScript.Rule rule) {
        if (name.contains(".")) {
            if (!QlzgReviewFactRoots.EXPR_PARAMS_ROOT.equals(QlzgRuleFactKeys.rootOf(name))) {
                out.add(name);
            }
            return;
        }
        // 🔴 单段名（${x}）一律算违规：词表里的键最短也是两段，
        //    而它在渲染时解析不到 → 按处置 6 原样留着 →
        //    界面上出现一句带 ${x} 的命中提示。那是用户可见的坏文案，且不报错
        fail(rule.ruleCode() + " 的模板里有一个不带点号的占位符 ${" + name + "}："
                + "渲染时它在 env 里查不到，会按处置 6 原样印在命中说明上。"
                + "🔴 处置 6 的「原样留着」是为了不吞掉机构自己写的散文，"
                + "不是为了给写错的名字兜底");
    }

    /** 一条规则引用的 {@code p.*} 参数名（去掉 {@code p.} 前缀） */
    private static Set<String> paramNames(QlzgSeedRuleScript.Rule rule) {
        Set<String> out = new LinkedHashSet<>();
        for (String path : QlzgRuleExprPaths.pathsOf(rule.expr())) {
            addParam(out, path);
        }
        for (String name : QlzgRuleExprPaths.placeholdersOf(rule.messageTemplate())) {
            addParam(out, name);
        }
        for (String name : QlzgRuleExprPaths.placeholdersOf(rule.suggestionTemplate())) {
            addParam(out, name);
        }
        return out;
    }

    private static void addParam(Set<String> out, String name) {
        if (QlzgReviewFactRoots.EXPR_PARAMS_ROOT.equals(QlzgRuleFactKeys.rootOf(name))) {
            out.add(name.substring(QlzgReviewFactRoots.EXPR_PARAMS_ROOT.length() + 1));
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> paramKeys(QlzgSeedRuleScript.Rule rule) {
        if (rule.exprParams() == null || rule.exprParams().isBlank()) {
            return Set.of();
        }
        Map<String, Object> params = JsonUtils.parseObject(rule.exprParams(), Map.class);
        if (params == null) {
            fail(rule.ruleCode() + " 的 expr_params 不是合法 JSON：" + rule.exprParams());
        }
        return new LinkedHashSet<>(params.keySet());
    }

}
