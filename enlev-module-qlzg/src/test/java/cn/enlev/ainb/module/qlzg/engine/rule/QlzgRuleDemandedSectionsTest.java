package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgRuleDemandedSections} 的派生口径钉
 *
 * <h3>🔴 这一份钉的是「哪些规则算数」，而不是「算出来能干什么」</h3>
 * 后一半在 {@code QlzgTemplateGateBTest}（闸 B ② 的第二半）与
 * {@code QlzgPlatformTemplateFactoryTest}（结果报告的章节并集）里。
 * 分两处是有意的：本类的判据里每一条都对应<b>库里一个真实存在的形状</b>
 * （R17 是 SECTION 而 expr 读 materials、R27 是 WARN、R01/R05 读聚合事实），
 * 把它们与「模板缺位置时怎么报错」混在一份测试里，
 * 红的时候就分不清是派生错了还是报错错了。
 *
 * <h3>🔴 夹具用的是<b>种子脚本 07 里的真 expr</b>，不是编出来的</h3>
 * 这一份派生的输入是机构可写的数据，而它的输出决定「一份模板能不能发布」。
 * 用编出来的 expr 测，测的只是正则；用真的 expr 测，顺带钉住了
 * 「平台那 48 条规则里哪几条会要求模板留位置」这个事实 ——
 * 哪天有人改了 R25 的 expr，这一份测试会红，而那正是需要有人停下来看一眼的时刻。
 *
 * @author 走进新时代
 */
class QlzgRuleDemandedSectionsTest {

    @Test
    @DisplayName("只有【启用中的 BLOCK】算数：WARN、停用、enabled 为空、severity 写坏，一律不算")
    void 只有启用中的拦截规则算数() {
        // 🔴 R27 是种子脚本里真实的一条：sections.S09.textLen > 0，档位 WARN。
        //    把它算进来的后果是「结果报告模板必须装下评估假设那一节」——
        //    那是一条提示，升成硬闸之后每一份给委托方的短报告都发布不了
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R27", "WARN", 1, "sections.S09.textLen > 0"),
                rule("R28", "BLOCK", 0, "sections.S11.textLen > 0"),
                rule("R29", "BLOCK", null, "sections.S12.hasScope"),
                rule("R99", "BLOCKED", 1, "sections.S13.textLen > 0"),
                rule("R98", "INFO", 1, "sections.S14.textLen > 0"),
                rule("R25", "BLOCK", 1, "sections.S06.lawBasisPresent")));

        assertEquals(Set.of("S06"), demanded.keySet(),
                "实际是：" + demanded);
        assertEquals(Set.of("R25"), demanded.get("S06"));
    }

    @Test
    @DisplayName("判据是 expr 里写了什么，不是 target_kind 那一列")
    void 不看targetKind看expr() {
        // 🔴 R17 是库里真实的一条：target_kind = SECTION，
        //    而 expr 是 materials.missingUndisclosedCount == 0 —— 一个字节的章节正文都不读。
        //    按列筛会把它算进来；反过来一条 target_kind = REPORT 而 expr 读 sections.S06 的规则
        //    会被漏掉，而那一节的位置仍然没人要
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                ruleOfKind("R17", "SECTION", "materials.missingUndisclosedCount == 0"),
                ruleOfKind("R90", "REPORT", "sections.S06.pricingBasisPresent")));

        assertEquals(Set.of("S06"), demanded.keySet(), "实际是：" + demanded);
        assertEquals(Set.of("R90"), demanded.get("S06"));
    }

    @Test
    @DisplayName("sections 根下那三个聚合事实不是章节码，不收")
    void 聚合事实不是章节码() {
        // 🔴 R01 与 R05 是种子脚本里真实的两条。这三个键挂在 sections 根下，
        //    而 section_schema 里没有叫这个名字的节 —— 收进去的话它们永远「缺位置」，
        //    于是【每一份】模板都发布不了，报错还指着一个谁也找不到的章节名
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R01", "BLOCK", 1, "sections.missingRequiredCount == 0"),
                rule("R05", "BLOCK", 1, "sections.treeMismatchCount == 0"),
                rule("R91", "BLOCK", 1, "count(sections.missingRequiredCodes) == 0")));

        assertTrue(demanded.isEmpty(), "实际是：" + demanded);
    }

    @Test
    @DisplayName("expr 里写的 env 码（下划线）要换回库里的真码（连字符）")
    void envCode换回真码() {
        // 🔴 aviator 解析不了连字符，所以 expr 里只能写 S07_1；
        //    而 section_schema 与 qlzg_report_section.section_code 存的都是 S07-1。
        //    漏过这一步的表现是「那一节永远缺位置」：拿去比的是一个谁也不认识的名字
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R92", "BLOCK", 1,
                        "sections.S07_1.textLen > 0 && sections.S08_1.surveyPhotoCount >= 3")));

        assertEquals(List.of("S07-1", "S08-1"), List.copyOf(demanded.keySet()),
                "实际是：" + demanded);
    }

    @Test
    @DisplayName("一节被多条规则读时规则码累积，且顺序跟着入参那批规则走")
    void 多条规则读同一节() {
        // 🔴 顺序不是装饰：闸 B 的明细要冻结进版本行、随归档活 30 年，
        //    两份内容相同而行序不同的档案会让人怀疑其中一份被改过
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R26", "BLOCK", 1, "sections.S08.restrictionFactDisclosed"),
                rule("R25", "BLOCK", 1, "sections.S06.lawBasisPresent"),
                rule("R93", "BLOCK", 1, "sections.S06.standardBasisPresent")));

        assertEquals(List.of("S08", "S06"), List.copyOf(demanded.keySet()),
                "键序 = 入参规则序，不是章节码的字典序。实际是：" + demanded);
        assertEquals(List.of("R25", "R93"), List.copyOf(demanded.get("S06")),
                "同一节上两条规则的顺序也是入参序。实际是：" + demanded.get("S06"));
    }

    @Test
    @DisplayName("词表之外的名字不收，哪怕它长得像一个章节码")
    void 词表之外的名字不收() {
        // 🔴 机构自建规则可以引用一个还没进 QlzgRuleFactKeys 词表的码，
        //    那时引擎会按纪律 (a) 让整次运行 FAILED（响的）。
        //    在这里把它收进来的话，闸 B 会多报一条「这一节缺位置」，
        //    而评估师在品类管理页上翻遍章节树也找不到那个码
        // 🔴 例子刻意用 S99 而不是随手编一个：它是
        //    QlzgPlatformTemplateFactory.FALLBACK_SECTION_CODE（补位节），
        //    【确实】会被写进模板字节、也【确实】不在 SECTION_CODES 里
        //    （QlzgRuleFactKeysTest 钉着这一条）。所以「长得像章节码、却不在词表里」
        //    在生产上是真实存在的形状，不是假想的
        // ⚠️ 这里原先用的例子是 S16，2.0 把它加进词表之后那条例子就失效了 ——
        //    改例子，【不要】放宽断言
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R94", "BLOCK", 1, "sections.S99.textLen > 0"),
                rule("R95", "BLOCK", 1, "sections.S07A_1.textLen > 0")));

        assertTrue(demanded.isEmpty(), "实际是：" + demanded);
    }

    @Test
    @DisplayName("expr 为空或全是空白时这条规则不参与，且返回值不可变")
    void 空expr与不可变() {
        Map<String, Set<String>> demanded = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R96", "BLOCK", 1, null),
                rule("R97", "BLOCK", 1, "   ")));
        assertTrue(demanded.isEmpty());

        Map<String, Set<String>> one = QlzgRuleDemandedSections.demandedByRule(List.of(
                rule("R25", "BLOCK", 1, "sections.S06.lawBasisPresent")));
        // 🔴 调用方（模板 Service）把这份 Map 传给闸 B 与工厂两处，
        //    任一处能改它的话另一处看到的就不是同一份事实了
        assertThrows(UnsupportedOperationException.class, () -> one.put("S07", Set.of("R99")));
        assertThrows(UnsupportedOperationException.class, () -> one.get("S06").add("R99"));
    }

    @Test
    @DisplayName("null 与空入参都给一份空 Map，不抛")
    void 空入参() {
        assertTrue(QlzgRuleDemandedSections.demandedByRule(null).isEmpty());
        assertTrue(QlzgRuleDemandedSections.demandedByRule(List.of()).isEmpty());
        assertTrue(QlzgRuleDemandedSections.demandedCodes(null).isEmpty(),
                "工厂那一侧收到空集时的行为是「只按 §8.2 那份清单生成」，不是「一节都不放」");
        assertEquals(Set.of("S06"), QlzgRuleDemandedSections.demandedCodes(List.of(
                rule("R25", "BLOCK", 1, "sections.S06.lawBasisPresent"))));
    }

    // ==================== 夹具 ====================

    private static QlzgReviewRuleDO rule(String ruleCode, String severity, Integer enabled,
                                         String expr) {
        return ruleOfKind(ruleCode, severity, enabled, "SECTION", expr);
    }

    private static QlzgReviewRuleDO ruleOfKind(String ruleCode, String targetKind, String expr) {
        return ruleOfKind(ruleCode, "BLOCK", 1, targetKind, expr);
    }

    private static QlzgReviewRuleDO ruleOfKind(String ruleCode, String severity, Integer enabled,
                                               String targetKind, String expr) {
        QlzgReviewRuleDO rule = new QlzgReviewRuleDO();
        rule.setRuleCode(ruleCode);
        rule.setSeverity(severity);
        rule.setEnabled(enabled);
        rule.setTargetKind(targetKind);
        rule.setExpr(expr);
        return rule;
    }

}
