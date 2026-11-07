package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.fielddef.QlzgFieldDefMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import jakarta.annotation.PostConstruct;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;

import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgStartupAssertion} 的单元测试 —— 只测那条<b>文本探测器</b>与两条断言的取舍
 *
 * <h3>🔴 为什么这一条不能只靠测试 #37 的启动 IT 兜</h3>
 * #37（{@code ExtFieldRuleIsolationBootIT}，I29-f）起一个真上下文、往 H2 里插一条坏规则，
 * 断言应用起不来。它测的是<b>整条通路</b>，但它的「正常启动通过」那一条用例里，
 * H2 的种子<b>不会有</b> {@code sections.S07A.textLen} 这种路径 ——
 * 而 {@code textLen} 里正躺着 {@code ext} 三个字母。
 *
 * <p>🔴 于是探测器最可能出错的方向是<b>误报</b>，而误报在 #37 里是照不出来的：
 * 生产库那 48 条种子里有 4 条含 {@code textLen}，一旦字界断言写漏，
 * 结果是<b>应用在生产上起不来、在测试里全绿</b>。所以这一份必须把真实的 expr 原文喂进来。
 *
 * <p>另一个方向（<b>漏报</b>）同样得在这里测：{@code subject.ext.inner_risk_level}
 * 这种嵌套形状是方案 §11.20.4 那段伪代码（{@code path.startsWith("ext.")}）本身就漏的，
 * 而漏报的后果是「隔离断言静默地什么都不守」，长得跟通过一模一样。
 *
 * <h3>🔴 扫描面是<b>三列</b>，两个模板列各自都要一组用例</h3>
 * I5-f 之前只扫 {@code expr}，两个模板列是那条注释里明写的「已知缺口」。
 * 补上之后模板那两列的<b>误报</b>风险比 {@code expr} 高得多：模板正文是给人读的中文散文，
 * 「详见 ext_json 说明」是完全合法的写法，而 {@code extPathsOf} 的字界断言认的是
 * 「前后不是 {@code [A-Za-z0-9_$]}」—— 全角括号<b>正是</b>这样的字符。
 * 所以取样面收窄到 {@code ${...}} 内部这件事本身就得钉住（{@code proseInTemplateIsNotAReference}），
 * 否则一家机构写了一句好心的建议文案，下一次重启<b>整个后端起不来</b>。
 *
 * <p>🔴 断言违规时一律断言<b>违规行那一句</b>，不断言「消息里出现过某个词」：
 * {@code buildFailureMessage} 末尾的「怎么修」块里本来就写着
 * {@code expr} / {@code message_template} / {@code suggestion_template} 三个列名，
 * 拿 {@code contains("message_template")} 去断言<b>恒真</b> ——
 * 那正是「扫不出列名」与「扫出了列名」在测试里长得一模一样的形状。
 *
 * <h3>🔴 不起 Spring、不连库</h3> * 与 {@code QlzgChecklistEvaluatorTest} / {@code QlzgSubjectAttrsProcessorTest} 同一条纪律。
 * 两个 Mapper 都是 Mock：本测试要验的是<b>判定逻辑</b>，不是 MyBatis 的映射，
 * 拉一套 {@code BaseDbUnitTest} 只会让边界用例变少。
 *
 * @author 走进新时代
 */
public class QlzgStartupAssertionTest extends BaseMockitoUnitTest {

    /**
     * 🔴 从生产库那 48 条种子里原样抄出来的 expr（脚本 07，R06 那一条是脚本 33 改过之后的形状）
     * —— 探测器必须<b>一条都不报</b>
     *
     * <p>挑这 11 条不是随手抓的，每一条都对着一个具体的误报陷阱：
     * <ul>
     *   <li>4 条含 {@code textLen}（R20 / R21 / R27 / R28）—— {@code ext} 藏在标识符<b>中间</b>，
     *       靠左侧字界断言挡；这是最容易写漏的一处，漏了生产直接起不来</li>
     *   <li>3 条含单引号字面量（R20 / R38 / R41）—— 字面量里的内容不该被当成代码扫，
     *       靠 {@code stripLiterals} 挡</li>
     *   <li>{@code math.abs(...)} / {@code include(...)} —— 函数调用形状，
     *       确认 {@code (} 不被当成路径的一部分</li>
     *   <li>{@code fields.total_price.rendered} —— 三层 snake_case 路径，
     *       确认正常的多级导航不会被误认</li>
     * </ul>
     */
    private static final List<String> REAL_SEED_EXPRS = List.of(
            "sections.missingRequiredCount == 0",
            "math.abs(fields.total_price.rendered - fields.unit_price.rendered"
                    + " * fields.building_area.rendered)"
                    + " <= p.tolerance + calc.unitPriceRoundingSlack",
            "fields.amount_in_words.parseOk && fields.amount_in_words.matchesNumeric",
            "category.categoryCode != 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'"
                    + " || (sections.S07A.textLen > 0 && sections.S07B.textLen > 0)",
            "project.hasClientId && sections.S01.textLen > 0 && !sections.S01.containsUnspecifiedThirdParty",
            "sections.S09.textLen > 0 && sections.S09.contradictionCount == 0",
            "sections.S11.textLen > 0",
            "!(include(calc.methodCodes, 'RELIEF_FROM_ROYALTY') && subject.rightScopeContainsOwnership)",
            "!(include(calc.methodCodes, 'MINING_INCOME_EQUITY') && subject.mineScale != 'SMALL'"
                    + " && subject.remainingServiceYears >= 5)",
            "!project.isStateOwned || (regulatory.approvalStatusPresent && regulatory.withinFilingWindow"
                    + " && regulatory.priceRatio >= p.minPriceRatio)",
            "!calc.usesMarketComparison || cases.selectedCount >= p.minCases || report.restrictionDisclosed");

    @Mock
    private QlzgReviewRuleMapper reviewRuleMapper;

    @Mock
    private QlzgFieldDefMapper fieldDefMapper;

    @InjectMocks
    private QlzgStartupAssertion startupAssertion;

    // ==================== 误报方向：真实的 expr 一条都不许报 ====================

    @Test
    @DisplayName("🔴 生产库那 48 条种子的形状（含 4 条 textLen）一条都不报——误报会让应用起不来而测试全绿")
    void realSeedExprsAreNotReported() {
        givenRules(REAL_SEED_EXPRS.stream()
                .map(expr -> rule("R01", "种子规则", expr))
                .toList());
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    @Test
    @DisplayName("textLen / context / next / external 这类把 ext 藏在中间的标识符不算引用")
    void extInsideAWordIsNotAReference() {
        givenRules(List.of(
                rule("R01", "textLen", "sections.S07A.textLen > 0"),
                rule("R02", "context", "report.context.ready && context.done"),
                rule("R03", "next", "next.value > 1 && prev.text != ''"),
                rule("R04", "external", "subject.externalId != nil && latest.flag")));
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    @Test
    @DisplayName("字符串字面量里的 ext / ext_json 不算引用——48 条种子里有 8 条含字面量")
    void stringLiteralIsNotAReference() {
        givenRules(List.of(
                rule("R01", "单引号", "report.textSuffix == 'ext' && category.categoryCode != 'ext_json'"),
                rule("R02", "双引号", "report.suffix == \"ext\" && subject.kind == \"extJson\""),
                rule("R03", "转义引号", "report.pattern == 'a\\'ext\\'b'")));
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    @Test
    @DisplayName("expr 为空 / 空白的行跳过，不报错——「规则必须有 expr」是 I5 保存校验的事")
    void blankExprIsSkipped() {
        givenRules(List.of(
                rule("R01", "null expr", null),
                rule("R02", "空串", ""),
                rule("R03", "纯空白", "   "),
                rule("R04", "正常的一条", "calc.staleCount == 0")));
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    // ==================== 漏报方向：四种违规形状都必须报出来 ====================

    @Test
    @DisplayName("🔴 ext.内部风险等级（测试 #37② 那一条）——报错里要有规则编号与完整字段路径")
    void detectsLeadingExtPath() {
        givenRules(List.of(rule("R99", "内部风险等级不得为高", "ext.内部风险等级 != '高'")));
        givenNoRuleVisibleRow();

        String message = messageOfFailure();
        assertTrue(message.contains("R99"), "报错里没有规则编号，运维要在 3000 行日志里自己找（#37④）");
        assertTrue(message.contains("ext.内部风险等级"),
                "报错里没有完整的字段路径，只报 ext 三个字母等于没报（#37④）");
    }

    @Test
    @DisplayName("🔴 subject.ext.xxx 这种【嵌套】形状也要报——方案伪代码的 startsWith(\"ext.\") 会漏掉它")
    void detectsNestedExtPath() {
        givenRules(List.of(rule("R99", "嵌套引用", "subject.ext.inner_risk_level > 0")));
        givenNoRuleVisibleRow();

        String message = messageOfFailure();
        assertTrue(message.contains("subject.ext.inner_risk_level"),
                "嵌套那一层没被认出来：整条路径应当从最左边的标识符一直报到最右边");
    }

    @Test
    @DisplayName("裸 ext_json（不带点）也要报——has(ext_json) 这类写法读的就是整个 JSON 列")
    void detectsBareExtJson() {
        givenRules(List.of(rule("R99", "裸引用", "has(ext_json) && ext_json != nil")));
        givenNoRuleVisibleRow();

        assertTrue(messageOfFailure().contains("R99"));
    }

    @Test
    @DisplayName("驼峰的 extJson.xxx 也要报——DO 上的字段名就是 extJson，最容易照抄进 expr")
    void detectsCamelCaseExtJson() {
        givenRules(List.of(rule("R99", "驼峰", "project.extJson.inner_risk_level == '高'")));
        givenNoRuleVisibleRow();

        String message = messageOfFailure();
        assertTrue(message.contains("project.extJson.inner_risk_level"));
    }

    @Test
    @DisplayName("🔴 停用的规则照样报，且消息里写明「停用不是豁免」")
    void disabledRuleIsStillReported() {
        QlzgReviewRuleDO disabled = rule("R99", "已停用的坏规则", "ext.内部风险等级 != '高'");
        disabled.setEnabled(0);
        givenRules(List.of(disabled));
        givenNoRuleVisibleRow();

        String message = messageOfFailure();
        assertTrue(message.contains("R99"), "停用的规则被放过了：那等于给「先停用→改 expr→再启用」留了一个没人拦的口子");
        assertTrue(message.contains("停用不是豁免"));
    }

    @Test
    @DisplayName("机构自建的规则报出它的 tenant_id——「怎么修」取决于这是平台的种子还是某家机构的规则")
    void orgOwnedRuleReportsItsTenant() {
        QlzgReviewRuleDO orgRule = rule("R99", "机构内部制度", "ext.inner_risk_level != '高'");
        orgRule.setTenantId(121L);
        givenRules(List.of(orgRule));
        givenNoRuleVisibleRow();

        String message = messageOfFailure();
        assertTrue(message.contains("tenant_id=121"), "没报出是哪个租户的规则");
        assertTrue(message.contains("机构自建"), "没区分平台预置与机构自建，两者的修法完全不同");
    }

    // ==================== 扫描面的另两列：message_template / suggestion_template ====================

    /**
     * 🔴 这一条是本次扩扫描面<b>最可能出错的方向</b>，所以它排在误报那一组里
     *
     * <p>模板正文是给人读的中文散文，而 {@code extPathsOf} 的字界断言认的是
     * 「前后不是 {@code [A-Za-z0-9_$]}」—— 全角括号<b>正是</b>这样的字符。
     * 于是「详见 ext_json 说明」「不得引用 ext 里的字段」这类<b>完全合法</b>的句子，
     * 拿整段模板去扫就会命中，而后果是<b>整个后端起不来</b>。
     *
     * <p>🔴 一个红得没道理的断言会被下一个人直接删掉，连同它守的那条铁律一起 ——
     * 这比漏报更坏，所以取样面收窄到 {@code ${...}} 内部这件事必须有用例钉住。
     */
    @Test
    @DisplayName("🔴 模板散文里的「详见 ext_json 说明」不算引用——整段扫会让后端起不来，而那条断言随后会被删掉")
    void proseInTemplateIsNotAReference() {
        givenRules(List.of(
                ruleWithTemplates("R01", "散文里提 ext",
                        "sections.S01.textLen > 0",
                        "委托方信息不完整（详见 ext_json 说明）。ext 里的字段不得用于判定，"
                                + "ext_json、extJson、ext.内部风险等级 这几个写法在正文里都只是说明文字。",
                        "请补齐资料。参考 ext_json 的填写规范，或联系技术负责人。")));
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    @Test
    @DisplayName("生产库那 48 条种子的模板形状（含 textLen 与三层路径）一条都不报")
    void realSeedTemplatesAreNotReported() {
        givenRules(List.of(
                ruleWithTemplates("R01", "必填章节",
                        "sections.missingRequiredCount == 0",
                        "报告缺少 ${sections.missingRequiredCount} 个必填章节：${sections.missingRequiredCodes}",
                        "请补齐上述章节"),
                ruleWithTemplates("R06", "金额自洽",
                        "math.abs(fields.total_price.rendered - fields.unit_price.rendered"
                                + " * fields.building_area.rendered)"
                                + " <= p.tolerance + calc.unitPriceRoundingSlack",
                        "总价 ${fields.total_price.rendered} ≠ 单价 ${fields.unit_price.rendered}"
                                + " × 面积 ${fields.building_area.rendered} = ${calc.recomputedTotalPrice}，"
                                + "差额超出容差 ${p.tolerance} 元 + 单价舍入余量"
                                + " ${calc.unitPriceRoundingSlack} 元",
                        "请核对单价与面积"),
                ruleWithTemplates("R03", "抵押住宅",
                        "category.categoryCode != 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'"
                                + " || (sections.S07A.textLen > 0 && sections.S07B.textLen > 0)",
                        "第七章 A 段 ${sections.S07A.textLen} 字、B 段 ${sections.S07B.textLen} 字",
                        null)));
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    @Test
    @DisplayName("🔴 命中信息模板里 ${subject.ext.xxx} 要报，且消息里必须写明是 message_template 这一列")
    void detectsExtInMessageTemplate() {
        givenRules(List.of(ruleWithTemplates("R99", "文案引用了扩展字段",
                "sections.S01.textLen > 0",
                "内部风险等级为 ${subject.ext.inner_risk_level}，不得为高",
                "请调整风险等级")));
        givenNoRuleVisibleRow();

        // 🔴 断言的是【违规行】那一句，不是「消息里出现过 message_template 这个词」：
        //    buildFailureMessage 末尾的「怎么修」本来就写着
        //    「message_template / suggestion_template 里 ${...} 引用了 ext 路径的」，
        //    拿 contains("message_template") 去断言恒真，扫不出列名等于没扫
        String message = messageOfFailure();
        assertTrue(message.contains("规则 R99"), "报错里没有规则编号");
        assertTrue(message.contains("的 message_template 引用了扩展字段路径：subject.ext.inner_risk_level"),
                "违规行里没写明是哪一列、哪一条路径。🔴 三列的修法不一样 —— "
                        + "不报列名的话运维会去改 expr，而判定逻辑一行都没错，他会认为「改了也没用」");
        assertTrue(message.contains("message_template 原文：内部风险等级为 ${subject.ext.inner_risk_level}"),
                "没把出事那一列的原文打出来：运维要连库才能看见自己写的那句话");
    }

    @Test
    @DisplayName("修改建议模板里 ${ext.内部风险等级} 要报，且写明是 suggestion_template 这一列")
    void detectsExtInSuggestionTemplate() {
        givenRules(List.of(ruleWithTemplates("R98", "建议引用了扩展字段",
                "sections.S01.textLen > 0",
                "第一章不完整",
                "请把 ${ext.内部风险等级} 改成「低」")));
        givenNoRuleVisibleRow();

        assertTrue(messageOfFailure()
                        .contains("的 suggestion_template 引用了扩展字段路径：ext.内部风险等级"),
                "两个模板列混成一句「模板」的话，运维要去两个列里各查一遍");
    }

    @Test
    @DisplayName("🔴 三列都坏时【一次报全】，不是撞到 expr 就停——「改一处、重启、撞下一处」按小时计")
    void allThreeColumnsAreReportedTogether() {
        givenRules(List.of(ruleWithTemplates("R97", "三列都坏了",
                "ext.a != nil",
                "命中 ${subject.ext.b}",
                "建议 ${project.extJson.c}")));
        givenNoRuleVisibleRow();

        String message = messageOfFailure();
        assertTrue(message.contains("的 expr 引用了扩展字段路径：ext.a"), "expr 那一列没报");
        assertTrue(message.contains("的 message_template 引用了扩展字段路径：subject.ext.b"),
                "message_template 那一列没报");
        assertTrue(message.contains("的 suggestion_template 引用了扩展字段路径：project.extJson.c"),
                "suggestion_template 那一列没报");
        assertEquals(3, countOccurrences(message, "规则 R97"),
                "同一条规则的三处违规被合并成了一句：与 run() 里「两条断言一次报全」不是同一条口径，"
                        + "而私有化现场的往返是按小时计的");
    }

    @Test
    @DisplayName("两个模板列为空的行不报——不写模板的规则命中时显示 rule_name，那是合法形状")
    void blankTemplatesAreSkipped() {
        givenRules(List.of(
                ruleWithTemplates("R01", "两个模板都为空", "calc.staleCount == 0", null, null),
                ruleWithTemplates("R02", "两个模板都是空白", "calc.staleCount == 0", "  ", "   ")));
        givenNoRuleVisibleRow();

        assertDoesNotThrow(() -> startupAssertion.run(null));
    }

    // ==================== 断言 ②：rule_visible 恒为 0 ====================

    @Test
    @DisplayName("🔴 qlzg_field_def 出现 rule_visible=1 的行 → 拒绝启动，并报出是哪几行（测试 #37③）")
    void ruleVisibleRowBlocksStartup() {
        givenRules(List.of(rule("R01", "干净的一条", "calc.staleCount == 0")));
        when(fieldDefMapper.selectByRuleVisibleAcrossTenants(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN))
                .thenReturn(List.of(fieldDef(17L, "内部风险等级", "inner_risk_level", "QLZG_PROJECT", 121L)));

        String message = messageOfFailure();
        assertTrue(message.contains("rule_visible=1"), "没说是哪一列出问题");
        assertTrue(message.contains("内部风险等级") && message.contains("inner_risk_level"),
                "只报一个行数的话，运维仍然要自己连库把是哪几行查出来 —— 而这条断言存在的理由就是别让人自己找");
        assertTrue(message.contains("id=17"));
        assertTrue(message.contains("QLZG_PROJECT"));
    }

    @Test
    @DisplayName("🔴 两条断言都违规时【一次报全】，不是撞到第一条就抛")
    void bothViolationsAreReportedTogether() {
        givenRules(List.of(rule("R99", "坏规则", "ext.inner_risk_level != '高'")));
        when(fieldDefMapper.selectByRuleVisibleAcrossTenants(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN))
                .thenReturn(List.of(fieldDef(17L, "内部风险等级", "inner_risk_level", "QLZG_PROJECT", 121L)));

        String message = messageOfFailure();
        assertTrue(message.contains("R99") && message.contains("id=17"),
                "只报了其中一条：私有化现场「改一条、重启、撞下一条」是按小时计的往返");
    }

    // ==================== 读不出表时的取舍 ====================

    @Test
    @DisplayName("🔴 两张表都读不出来（ainb-init.sql 那份 dump 没有 qlzg 表）→ 不拦启动，但必须大声 WARN")
    void missingTablesDoNotBlockStartup() {
        when(reviewRuleMapper.selectAllAcrossTenants()).thenThrow(tableMissing("qlzg_review_rule"));
        when(fieldDefMapper.selectByRuleVisibleAcrossTenants(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN))
                .thenThrow(tableMissing("qlzg_field_def"));

        assertDoesNotThrow(() -> startupAssertion.run(null),
                "表缺失被当成了违规：那会把「启凌智估没装」升级成「整个应用起不来」，"
                        + "连带打死另外五个模块 —— 而 ainb-init.sql 那份 dump 的既定性质就是后端能起");
    }

    @Test
    @DisplayName("🔴 跳过是【逐条】的：qlzg_review_rule 读不出来，rule_visible 那一条照样跑")
    void skipIsPerCheckNotGlobal() {
        when(reviewRuleMapper.selectAllAcrossTenants()).thenThrow(tableMissing("qlzg_review_rule"));
        when(fieldDefMapper.selectByRuleVisibleAcrossTenants(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN))
                .thenReturn(List.of(fieldDef(17L, "内部风险等级", "inner_risk_level", "QLZG_PROJECT", 121L)));

        assertTrue(messageOfFailure().contains("id=17"),
                "一张表读不出来把另一条断言也一起跳过了 —— 那正是「静默地什么都不检查」");
    }

    @Test
    @DisplayName("🔴 只吞 BadSqlGrammarException：库连不上这类环境故障照抛，不能被降级成一条 WARN")
    void otherDataAccessFailuresPropagate() {
        when(reviewRuleMapper.selectAllAcrossTenants())
                .thenThrow(new DataAccessResourceFailureException("连不上数据库"));
        // ⚠️ 刻意不给 fieldDefMapper 打桩：这一条异常从第一条断言里直接冒出去，
        //    run() 压根走不到第二条，桩不会被用到 —— 而 BaseMockitoUnitTest 是 STRICT_STUBS，
        //    多余的桩会直接让本测试失败（那条失败与它要验的东西毫无关系）

        assertThrows(DataAccessResourceFailureException.class, () -> startupAssertion.run(null),
                "把环境问题也吞成了 WARN：那样数据库挂了反而「启动成功」，"
                        + "而一个永远通过的检查比没有检查更坏");
    }

    // ==================== #37⑤ 结构守卫：它必须跑在上下文 refresh 之后 ====================

    @Test
    @DisplayName("🔴 #37⑤ 它必须是 ApplicationRunner，且身上一个 @PostConstruct 都不能有")
    void runsAsApplicationRunnerNotPostConstruct() {
        // 🔴 被测类自己的注释里写着「测试 #37⑤ 专门断言这一条」，而在这一条之前那个引用是**空的**
        //    —— 一句指向不存在测试的注释比没有注释更坏：下一个人会以为这件事已经有人守着了。
        //
        // 🔴 换成 @PostConstruct 的后果不是「测试红」，是**静默地什么都不检查**：
        //    它跑在 Bean 初始化期，那时两张表可能还读不出来，于是正好落进
        //    missingTablesDoNotBlockStartup 那一条刻意留的「读不出来就跳过、只 WARN」分支 ——
        //    应用照常起来，隔离断言一次都没跑，而日志里只有一行很容易被刷过去的 WARN。
        //    这个形状与「一切正常」长得一模一样，所以只能靠结构守卫钉住。
        assertTrue(ApplicationRunner.class.isAssignableFrom(QlzgStartupAssertion.class),
                "不再是 ApplicationRunner 了：跑得太早会撞上「读不到表 → 跳过 → 静默不检查」那一条");

        List<String> postConstructs = new ArrayList<>();
        for (Method method : QlzgStartupAssertion.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(PostConstruct.class)) {
                postConstructs.add(method.getName());
            }
        }
        assertTrue(postConstructs.isEmpty(),
                "身上出现了 @PostConstruct：那一份会在 refresh 期间先跑一次，"
                        + "而它对「表读不出来」的处置是跳过并 WARN —— " + postConstructs);

        // ⚠️ 顺带钉住「刻意不加 @Order」：不加就是 LOWEST_PRECEDENCE，排在所有 Runner 的最后。
        //    将来若真加了灌 qlzg 种子的 Runner，本断言自动排在它后面，
        //    不需要有人记得回来调这个数字 —— 而写了 @Order 就把这件事变成一件要人记得的事。
        assertFalse(QlzgStartupAssertion.class.isAnnotationPresent(Order.class),
                "加了 @Order：那一行数字会变成一处需要有人记得维护的耦合");
    }

    // ==================== 夹具 ====================

    private void givenRules(List<QlzgReviewRuleDO> rules) {
        when(reviewRuleMapper.selectAllAcrossTenants()).thenReturn(rules);
    }

    private void givenNoRuleVisibleRow() {
        when(fieldDefMapper.selectByRuleVisibleAcrossTenants(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN))
                .thenReturn(List.of());
    }

    /** 断言确实抛了，并把消息原文取出来给各条断言用 */
    private String messageOfFailure() {
        IllegalStateException failure =
                assertThrows(IllegalStateException.class, () -> startupAssertion.run(null));
        return failure.getMessage();
    }

    private static QlzgReviewRuleDO rule(String code, String name, String expr) {
        return ruleWithTemplates(code, name, expr, null, null);
    }

    private static QlzgReviewRuleDO ruleWithTemplates(String code, String name, String expr,
                                                      String messageTemplate, String suggestionTemplate) {
        QlzgReviewRuleDO rule = new QlzgReviewRuleDO();
        rule.setRuleCode(code);
        rule.setRuleName(name);
        rule.setExpr(expr);
        rule.setMessageTemplate(messageTemplate);
        rule.setSuggestionTemplate(suggestionTemplate);
        rule.setEnabled(1);
        rule.setTenantId(QlzgReviewRuleDO.TENANT_ID_PLATFORM);
        return rule;
    }

    /**
     * 数一个子串出现几次
     *
     * <p>🔴 「三处违规各报一行」这件事不能用 {@code contains} 断言：
     * 合并成一行也照样 contains 得到。而合并与分开的差别是运维要不要重启三次
     */
    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + needle.length();
        }
    }

    private static QlzgFieldDefDO fieldDef(Long id, String label, String key, String entityType, Long tenantId) {
        QlzgFieldDefDO def = new QlzgFieldDefDO();
        def.setId(id);
        def.setFieldLabel(label);
        def.setFieldKey(key);
        def.setEntityType(entityType);
        def.setTenantId(tenantId);
        def.setRuleVisible(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN);
        return def;
    }

    private static BadSqlGrammarException tableMissing(String table) {
        return new BadSqlGrammarException("QlzgStartupAssertionTest",
                "SELECT ... FROM " + table,
                new SQLException("Table 'ainb-professional-init." + table + "' doesn't exist", "42S02", 1146));
    }

}
