package cn.enlev.ainb.module.qlzg.engine.rule;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgSectionFactExtractor#emptyInput()} —— 一份空报告的退化输入
 *
 * <h3>🔴 这个方法在 {@code main} 里<b>没有调用方</b>，而本文件是它存在的理由</h3>
 * {@code QlzgRuleFactLoader#putSections} 是直接 {@code new Input(...)} 的，
 * 手上永远有（可能为空的）四个集合，所以它不需要这个工厂。
 * 于是「删掉它」看起来是无害的清理 —— <b>而它守的是一条不在任何调用方身上的性质</b>：
 * {@code extract} 面对一份<b>一节正文都没有</b>的报告时，
 * 产出的 env 是<b>满的</b>、且每一格都落在中性值上。
 *
 * <h3>🔴 「缺键」早有人守，「值不在中性值上」此前<b>零覆盖</b> —— 本文件补的是后者</h3>
 * 两次变异实测（2026-11-06，全量 {@code Qlzg*Test} 共 1757 个）：
 * <ol>
 * <li>把 {@code extract} 里那个 {@code for (String code : SECTION_CODES)} 改成
 *     「只遍历 rendered 里真有的节」→ <b>13 个红</b>：本文件 3 个，外加
 *     {@code QlzgRuleFactLoaderTest} 10 个 —— {@code QlzgRuleFactLoader#selfCheck}
 *     在装载那一刻就抛「少供了 38 个事实」。按脚本 07 的纪律 (a)，
 *     expr 引用了一个 loader 没供上的名字 → 整次运行判成 {@code run_status = FAILED}，
 *     复核工作台那一行是灰色问号，定稿被 {@code REVIEW_RUN_INCOMPLETE} 恒拦。
 *     这<b>响的</b>一半早就有人守着；</li>
 * <li>把 {@code joinText} 对空节的返回值从 {@code ""} 改成 {@code "（本节未填写）"}
 *     → <b>只有本文件 2 个红</b>，其余 1755 个全绿。键一个不缺，
 *     {@code selfCheck} 一句也不响，而 38 条 {@code textLen} 全变成 8 ——
 *     R20 / R21 / R27 / R28 的判据都是 {@code textLen > 0} 这一类，
 *     于是一份<b>一节正文都没有</b>的报告被判成「每节都有正文」，四条规则一起静默通过。</li>
 * </ol>
 * ⚠️ 上面两次变异是在 <b>1.0 的 23 节树</b>上做的（2026-11-06），而文中的 38 是
 * <b>2.0 树</b>（脚本 35）下的数字：日期记的是<b>当时</b>那两次运行，
 * 计数写的是<b>当前</b>的树 —— 树再变就再改这两个数。
 * 形状（谁红、为什么红、哪种更坏）不随树变。
 * 🔴 第 2 种比第 1 种坏得多：第 1 种给用户一个灰色问号（他知道复核没跑成），
 * 第 2 种给他一张<b>全绿的清单</b>。而「一份空报告该报的是缺 8 节」这件事
 * ——如实产出全 0，R20/R21/R27/R28 一起<b>命中</b>，评估师看到的是一个他能动手改的结论——
 * 只有把<b>值</b>也钉住才成立。这就是本文件比对 {@code neutralOf(key)}、
 * 而不是只比对键集的理由。
 *
 * <h3>⚠️ 比对基准取自 {@link QlzgRuleFactKeys}，不是手抄一份键名</h3>
 * 手抄的那一份会与词表漂移，而漂移的方向恰好是「测试跟着实现走」——
 * 那就什么也守不住了。这里比的是 {@code neutralOf(key)}，
 * 也就是词表自己声明的中性值。
 *
 * <h3>📌 {@code sections.*} 有<b>三个</b>产出方，本文件只管第一个</h3>
 * ① {@link QlzgSectionFactExtractor#extract}（38 条 {@code textLen} + 17 条判定事实）；
 * ② {@code treeDiff}，由 {@code QlzgRuleFactLoader#putSections} 自己 put（3 条，要 schema）；
 * ③ {@link QlzgRuleFacts#envFor}，在<b>每条规则</b>上按那份规则自己的 {@code expr_params} 算
 * （落在 {@code sections.} 根下的只有 R22 的 {@code S02.containsCompoundPurpose}）。
 * 后两个都拿不到 {@link QlzgSectionFactExtractor#emptyInput()} 手上的输入，
 * 所以它们被显式排除在比对之外 —— 🔴 排除清单是本文件唯一会「静默放宽」的地方，
 * 于是它一项一项都注明了来源，并由 {@code extractNeverProducesAParamDependentFact}
 * 反过来钉住「① 绝不越界去产出 ③ 的那一个」。
 *
 * @author 走进新时代
 */
@DisplayName("章节事实抽取 - 空报告的退化输入")
class QlzgSectionFactExtractorEmptyInputTest {

    /**
     * 🔴 {@code sections.*} 里<b>不由 {@code extract} 产出</b>的三个键
     *
     * <p>它们来自 {@code QlzgSectionFactExtractor#treeDiff}，由
     * {@code QlzgRuleFactLoader#putSections} 自己 put 进 env ——
     * 判据是「schema 声明了哪几节 vs 库里真有哪几节行」，
     * 而 {@link QlzgSectionFactExtractor#emptyInput()} 手上<b>没有 schema</b>，
     * 所以这三个键不在本文件的比对范围内。
     * 一份空报告的它们由 loader 那侧如实产出（{@code missingRequiredCount} 等于必节总数）
     */
    private static final Set<String> TREE_DIFF_KEYS = Set.of(
            "sections.missingRequiredCount",
            "sections.missingRequiredCodes",
            "sections.treeMismatchCount");

    /**
     * 🔴 依赖<b>规则自己</b>的 {@code expr_params} 才能算的事实，共 6 个
     *
     * <p>取法是「给 {@link QlzgRuleFacts} 一份空的基础 env，再问它能供上什么」——
     * 差集恰好就是那 6 个。🔴 <b>刻意不是</b>手抄常量名：这六个键按设计不在基础 env 里
     * （{@code QlzgRuleFacts} 的构造函数见到它们在 baseEnv 里会直接抛），
     * 而「哪些事实是按需算的」这件事由 {@code QlzgRuleEnablementGuardTest} 钉着身份与规模，
     * 所以这里跟着 {@code suppliedKeys()} 走不会静默放宽。
     *
     * <p>六个是：R08 的 {@code calc.determinationReasonBanOnly}（词表 {@code p.banPhrases}）、
     * R22 的 {@code sections.S02.containsCompoundPurpose}（词表 {@code p.compoundPhrases}）、
     * R53 的 {@code calc.totalPriceRoundingMismatchCount}（万元口径的小数位
     * {@code p.scaleYuanWan}）、R54 的那三个 {@code report.mutuallyExclusive*}
     * （互斥选项组 {@code p.groups}）。
     *
     * <p>其中落在 {@code sections.} 根下的<b>只有</b> R22 那一个，其余五个前缀不同、
     * 本来就进不了本文件的比对集合。它们与上面那三个 {@code treeDiff} 键是同一种「拿不到输入」，
     * 但来源不同：那三个由 loader 补，这六个由 {@code envFor} 在每条规则上补。
     */
    private static final Set<String> PARAM_DEPENDENT_FACTS =
            new QlzgRuleFacts(Map.of(), QlzgRuleRawInputs.empty()).suppliedKeys();

    private static final String SECTIONS_PREFIX = "sections.";

    @Test
    @DisplayName("🔴 空输入产出的每一格都落在词表声明的中性值上，且没有一个键是词表外的")
    void everyFactOfAnEmptyReportSitsAtItsDeclaredNeutralValue() {
        Map<String, Object> facts = QlzgSectionFactExtractor.extract(
                QlzgSectionFactExtractor.emptyInput());

        assertTrue(facts.containsKey(SECTIONS_PREFIX + "S01.textLen"),
                "连 S01.textLen 都没有，说明 extract 对空输入产出的是一个稀疏 env");
        for (Map.Entry<String, Object> entry : facts.entrySet()) {
            String key = entry.getKey();
            assertTrue(key.startsWith(SECTIONS_PREFIX),
                    "extract 产出了一个不属于 sections 根的键：" + key);
            assertTrue(QlzgRuleFactKeys.keys().contains(key),
                    "extract 产出了一个词表里没有声明的键：" + key
                            + "。词表是 loader 与守卫共同的基准，多一个键就是多一处漂移");
            assertEquals(QlzgRuleFactKeys.neutralOf(key), entry.getValue(),
                    "一份空报告的「" + key + "」不在中性值上。"
                            + "它偏了就意味着「什么都没有」被算成了「有一点什么」——"
                            + "而 R20/R21/R27/R28 的判据全是 textLen > 0 这类");
        }
    }

    @Test
    @DisplayName("🔴 38 个章节码【每一个】都有一条 textLen，哪怕这一节压根不存在")
    void everySectionCodeGetsATextLenFactEvenWhenNothingWasRendered() {
        Map<String, Object> facts = QlzgSectionFactExtractor.extract(
                QlzgSectionFactExtractor.emptyInput());

        List<String> codes = QlzgRuleFactKeys.SECTION_CODES;
        // 🔴 38 = 脚本 35 那棵 2.0 树（22 主干 + 9 二级 + 7 三级）。
        //    改这个数之前先问一句「新增的这一节该由哪条规则守」——
        //    一条【没有规则读它】的 textLen 是白产出的，
        //    一条【有规则读、而 extract 没产出】的会让那条规则整次 FAILED
        //    （下面那条 containsKey 断言拦的正是后者）
        assertEquals(38, codes.size(), "脚本 35 那棵 2.0 树是 38 节，数变了要回这里改断言");
        for (String code : codes) {
            String key = SECTIONS_PREFIX + QlzgRuleFactKeys.envCodeOf(code) + ".textLen";
            assertTrue(facts.containsKey(key),
                    "空报告缺了「" + key + "」。缺键不等于 0：按纪律 (a) 它会让引用它的规则"
                            + "整次运行判成 FAILED，而如实产出 0 才是「这份报告缺这一节」");
            assertEquals(0, facts.get(key));
        }
    }

    @Test
    @DisplayName("🔴 词表里 sections 根下的事实一条不少（treeDiff 那三个与按需算的那一个除外）")
    void noDeclaredSectionFactIsMissingFromAnEmptyReport() {
        // 📌 键集这一半与 QlzgRuleFactLoader#selfCheck 重叠（类注释变异 ①：那边也会红）。
        //    留着它是因为本文件比的是 extract 自己的产出、不经 loader，
        //    红了直接指向这个类；而 selfCheck 那条要跑完整个装载才响
        Map<String, Object> facts = QlzgSectionFactExtractor.extract(
                QlzgSectionFactExtractor.emptyInput());

        Set<String> expected = new LinkedHashSet<>();
        for (String key : QlzgRuleFactKeys.keys()) {
            if (key.startsWith(SECTIONS_PREFIX)
                    && !TREE_DIFF_KEYS.contains(key)
                    && !PARAM_DEPENDENT_FACTS.contains(key)) {
                expected.add(key);
            }
        }
        // 🔴 这一条自检证明上面那个筛选不是空转：expected 至少要把 38 条 textLen 与
        //    S04/S06/S08/S12 那批布尔一起收进来。空集会让 containsAll 恒真、全绿
        assertTrue(expected.size() >= 38 + 15,
                "比对基准只有 " + expected.size() + " 个键，说明筛选写错了，这条断言在空转");
        assertTrue(facts.keySet().containsAll(expected),
                "空报告少产出了这些事实：" + difference(expected, facts.keySet())
                        + "。少一个键 = 引用它的那条规则整次 FAILED");
    }

    @Test
    @DisplayName("🔴 extract 绝不产出那两个「按规则的 expr_params 算」的事实")
    void extractNeverProducesAParamDependentFact() {
        // 🔴 自检：排除清单里真有那个落在 sections 根下的键，否则下面那句 retainAll
        //    恒得到空集、本条断言就在空转（它的规模另有 QlzgRuleEnablementGuardTest 钉着，
        //    这里只钉「本文件依赖它非空」这一件事）
        assertTrue(PARAM_DEPENDENT_FACTS.contains(QlzgRuleFacts.KEY_S02_CONTAINS_COMPOUND_PURPOSE),
                "按需算的事实清单里没有 R22 那个键，本条断言在空转");

        Map<String, Object> facts = QlzgSectionFactExtractor.extract(
                QlzgSectionFactExtractor.emptyInput());

        Set<String> overlap = new LinkedHashSet<>(facts.keySet());
        overlap.retainAll(PARAM_DEPENDENT_FACTS);
        assertTrue(overlap.isEmpty(),
                "extract 产出了 " + overlap + "，而它们必须由 QlzgRuleFacts#envFor 在每条规则上"
                        + "按那份规则自己的词表算。产出之后 QlzgRuleFacts 的构造函数会直接抛 "
                        + "IllegalStateException（那道守卫是对的：预先把词表定死等于让机构改配置无效），"
                        + "于是每一次复核都在装载那一刻失败、生效的规则一条都没判、"
                        + "定稿被 REVIEW_RUN_INCOMPLETE 恒拦 —— 而它响在用户点定稿那一刻，"
                        + "不是响在改这行代码的人手上。本条断言就是把它挪回改代码的人手上");
    }

    @Test
    @DisplayName("emptyInput() 是不可变的，两次调用之间不共享可变状态")
    void emptyInputIsImmutable() {
        QlzgSectionFactExtractor.Input first = QlzgSectionFactExtractor.emptyInput();
        QlzgSectionFactExtractor.Input second = QlzgSectionFactExtractor.emptyInput();

        // 🔴 它是【共享给所有调用方】的退化输入：能改的话，
        //    第一个调用方往里塞一节正文，第二个调用方拿到的就不是空报告了 ——
        //    而两次调用在同一个复核运行里，表现是「同一份报告两次跑出来结论不同」
        assertThrows(UnsupportedOperationException.class,
                () -> first.renderedByEnvCode().put("S01", Map.of("k", "v")));
        assertThrows(UnsupportedOperationException.class,
                () -> first.subjectAttrs().put("building_area", 120));
        assertThrows(UnsupportedOperationException.class,
                () -> first.manualCaseMarkers().add("（2026）浙 01 执 123 号"));
        assertThrows(UnsupportedOperationException.class,
                () -> first.nonComparableAttrKeys().add("right_type"));

        assertEquals(second.renderedByEnvCode(), first.renderedByEnvCode());
        assertTrue(first.renderedByEnvCode().isEmpty() && first.subjectAttrs().isEmpty()
                        && first.manualCaseMarkers().isEmpty()
                        && first.nonComparableAttrKeys().isEmpty(),
                "emptyInput() 里有一份非空集合，那它就不是「空报告」了");
    }

    @Test
    @DisplayName("🔴 extract 容忍四个入参各自为 null——这是 emptyInput() 能被省掉的前提")
    void extractToleratesEachNullArgumentOnItsOwn() {
        // loader 那边是直接 new Input(...) 的，四个集合里任何一个为 null 都不该炸。
        // 这一条与上面那条是一体两面：正因为 extract 自己兜得住 null，
        // emptyInput() 才只是「一个不用写 if 的写法」而不是「唯一安全的写法」
        Map<String, Object> allNull = QlzgSectionFactExtractor.extract(
                new QlzgSectionFactExtractor.Input(null, null, null, null));
        Map<String, Object> empty = QlzgSectionFactExtractor.extract(
                QlzgSectionFactExtractor.emptyInput());

        assertEquals(empty.keySet(), allNull.keySet(),
                "全 null 与全空集合产出的键集不同 —— 那么「一份空报告」就有两种形状，"
                        + "而复核结论会取决于调用方传的是 null 还是空集合");
        assertEquals(empty, allNull);
    }

    private static Set<String> difference(Set<String> expected, Set<String> actual) {
        Set<String> missing = new LinkedHashSet<>(expected);
        missing.removeAll(actual);
        return missing;
    }

}
