package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;
import cn.enlev.ainb.module.qlzg.framework.qlzg.QlzgSeedRuleScript;
import com.googlecode.aviator.Expression;
import com.googlecode.aviator.Feature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgRuleExprSandbox} 的守卫 —— 锁死特性集<b>与</b>「查不到就抛」这两件事
 *
 * <h3>🔴 本类钉的是<b>安全边界</b>，不是功能</h3>
 * {@code qlzg_review_rule.expr} 是<b>机构可写的数据</b>（§11.9.1 纪律 1：改阈值不发版），
 * 而本仓唯一的 SpEL 工具会建一个带 {@code BeanFactoryResolver} 的求值上下文 ——
 * 用它就等于把「在服务器上执行任意 Bean 方法」的权限发给每一个能打开配置页的人。
 * 所以判据不是「这些表达式能不能跑」，而是「<b>危险的那些跑不了</b>」。
 *
 * <h3>🔴 两条最贵的断言，各自防的是一次<b>静默</b>失效</h3>
 * <ul>
 * <li>{@link #undeclaredVariableMustThrowNotEvaluateToFalse}：
 *     {@code ENABLE_PROPERTY_SYNTAX_SUGAR} 一旦被关掉，未声明的变量<b>不再抛</b>，
 *     而是静默求值成 {@code false} —— 于是「键名拼错」的表现从「整次运行 FAILED、有人来看」
 *     变成「<b>这条规则永远通过</b>」，全程 200。而 R01 这类规则永远通过，
 *     意味着档案里躺着 30 年的「复核通过」。那个选项的名字听起来像「语法糖，关掉更严格」，
 *     直觉是<b>反的</b>，所以它需要一条断言而不是只靠注释；</li>
 * <li>{@link #nonBooleanResultMustThrowNotBeTreatedAsPass}：
 *     一条写成 {@code sections.missingRequiredCount} 的 expr（漏了 {@code == 0}）
 *     会「求值成功」并返回一个 {@code Long}。若按「非 false 即通过」处理，
 *     这条规则就<b>永远通过</b>，而配置页上它看着完全正常。</li>
 * </ul>
 *
 * <h3>⚠️ 纯单元测试：不起 Spring、不连库</h3>
 * 沙箱是<b>无状态</b>的（它持有一个私有 aviator 实例，没有任何注入依赖），
 * 所以 {@code new} 出来就能测。48 条种子 expr 从 {@link QlzgSeedRuleScript} 取 ——
 * 那一份是脚本原文叠上后续 UPDATE 之后的<b>生效</b>版本，
 * 于是「机构改了 expr 改出一个空特性集跑不了的写法」也会在这里响。
 *
 * @author 走进新时代
 */
class QlzgRuleExprSandboxTest {

    private final QlzgRuleExprSandbox sandbox = new QlzgRuleExprSandbox();

    // ---------------------------------------------------------------- 特性集

    @Test
    @DisplayName("特性集是【空集】——不是脚本 07 那份黑名单")
    void featureSetIsEmpty() {
        assertEquals(Set.<Feature>of(), sandbox.allowedFeatures(),
                "🔴 沙箱放开了新的特性。加之前先读 QlzgRuleExprSandbox 类注释第二条："
                        + "空集（allowlist）与黑名单的差别在【aviator 升级新增特性时】——"
                        + "空集下它默认被禁，黑名单下它默认放开，而放开的通知不会来，"
                        + "升级说明里不会写「本版本新增了一个能拿到 ClassLoader 的语法」。"
                        + "如果确实需要某个特性，要在同一次提交里给它配一条负面断言。");
    }

    @Test
    @DisplayName("48 条种子 expr 在空特性集下【全部编译得过】")
    void everySeedExprCompilesUnderTheEmptyFeatureSet() {
        List<String> rejected = new ArrayList<>();
        for (QlzgSeedRuleScript.Rule rule : QlzgSeedRuleScript.effective()) {
            String expr = rule.expr();
            if (expr == null || expr.isBlank()) {
                // ⚠️ 种子文本里 expr 可以是 NULL（「还没写表达式」），
                //    而运行期那种行由 QlzgRuleRunner 判成 error，不归编译这一关
                continue;
            }
            try {
                sandbox.compile(rule.ruleCode(), expr);
            } catch (RuntimeException e) {
                rejected.add(rule.ruleCode() + "：" + e.getMessage());
            }
        }
        assertTrue(rejected.isEmpty(),
                "🔴 这些 expr 在空特性集下编译不过：" + rejected
                        + "\n这就是 QlzgRuleExprSandbox 类注释第二条那句「实测空特性集下全部照常求值」"
                        + "的守卫。修法有两种，选哪种取决于原因："
                        + "\n  ① 写法超出了「读变量 + 算术 + 比较 + 逻辑 + 内置函数」→ 改 expr；"
                        + "\n  ② 确实需要新特性 → 放开它，同时给 featureSetIsEmpty 补一条负面断言。"
                        + "\n⚠️ 不要为了让这条变绿而把 expr 改成【更宽】的判据："
                        + "一条规则的判定面收窄是要写进增量脚本并在 rule_set_version 上留痕的，"
                        + "见脚本 22 对 R27 的做法。");
    }

    // ------------------------------------- 三层章节码：连字符归一是不是真的够用

    @Test
    @DisplayName("🔴 三层章节码 S07-1-1：归一成 S07_1_1 之后 aviator 认，而带连字符的真码编译不过")
    void aThirdLevelSectionCodeCompilesOnlyAfterTheHyphenIsNormalized() {
        // 🔴🔴 这一条是【灌种子之前】必须先过的关，跳过它可能浪费一天。
        //    章节树要加第三层（S07-1 的七个测算子节，脚本 35），于是 envCodeOf
        //    会产出 sections.S07_1_1.textLen 这种【双下划线】的键。
        //    既有的 6 个连字符码只归一出【一个】下划线（S07-1 → S07_1），
        //    所以「归一之后 aviator 认」这件事此前【从来没有被三层码验证过】。
        //
        //    若 aviator 把 `_1_1` 里的某一段读成数字或运算符，编译就会失败 →
        //    QlzgRuleRunner 把【读它的那条规则】判 FAILED → 整次复核 FAILED →
        //    报告定不了稿，而报错指向引擎、不指向规则，
        //    排查的人会去翻沙箱与 aviator 版本，不会想到是章节码的形状。
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("sections.S07_1_1.textLen", 420);

        Expression normalized = sandbox.compile("R49", "sections.S07_1_1.textLen > 0");
        assertTrue(sandbox.evalPassed("R49", normalized, env),
                "归一后的三层码必须能求值成 true");

        // 🔴 反向也要走一遍：只断言 true 的话，一个恒返回 true 的沙箱也是绿的
        env.put("sections.S07_1_1.textLen", 0);
        assertFalse(sandbox.evalPassed("R49", normalized, env),
                "同一表达式在 0 字时必须求值成 false —— 否则「判空」这件事根本不存在");

        // 🔴 归一【是有用的】：库里那个真码直接写进 expr 会编译失败。
        //    少了这半条，上半条就只证明「沙箱认双下划线」，
        //    而不证明「envCodeOf 那道转换是承重的」——
        //    于是下一个人可能把 envCodeOf 当成多余的装饰删掉，
        //    删完编译期不报错（它只是字符串替换），
        //    运行期才在【每一条读章节事实的规则】上炸
        ServiceException ex = assertThrows(ServiceException.class,
                () -> sandbox.compile("R49", "sections.S07-1-1.textLen > 0"));
        assertEquals(ErrorCodeConstants.REVIEW_RULE_EXPR_INVALID.getCode(), ex.getCode(),
                "带连字符的真码必须编译失败，实际是：" + ex.getMessage());
    }

    // ------------------------------------------------- 「查不到就抛」那一半

    @Test
    @DisplayName("未声明的变量必须【抛】，不是静默求值成 false")
    void undeclaredVariableMustThrowNotEvaluateToFalse() {
        // 🔴 这一条钉的是 ENABLE_PROPERTY_SYNTAX_SUGAR 保持默认 true。
        //    实测（aviator 5.3.3）：sugar=false 时 `sections.notDeclared == 0` 返回 false，
        //    无异常、无日志 —— 而 false 在这里的意思是「这条规则命中了」，
        //    于是一个拼错的键名会让一条规则【永远命中】；
        //    反过来写成 `sections.notDeclared != 0` 的话就是【永远通过】。
        //    后者更坏：命中会被人看见，通过会被归档 30 年。
        Expression expr = sandbox.compile("R01", "sections.notDeclared == 0");
        ServiceException ex = assertThrows(ServiceException.class,
                () -> sandbox.evalPassed("R01", expr, new LinkedHashMap<>()));
        assertEquals(ErrorCodeConstants.REVIEW_RULE_FACT_MISSING.getCode(), ex.getCode(),
                "查不到变量必须报 REVIEW_RULE_FACT_MISSING。🔴 它存【原文】而不是编一个码："
                        + "aviator 的文案里已经带着变量名，那正是排查的人要看的东西");
        assertTrue(ex.getMessage().contains("sections.notDeclared"),
                "报错里要能看出是【哪个】事实查不到，实际是：" + ex.getMessage()
                        + "\n🔴 16 个根下有一百多个键，只说「R01 求值失败」等于没给信息");
    }

    @Test
    @DisplayName("非布尔的求值结果必须【抛】，不是被当成通过")
    void nonBooleanResultMustThrowNotBeTreatedAsPass() {
        // 🔴 一条漏写 `== 0` 的 expr 会「求值成功」并返回一个 Integer。
        //    按「非 false 即通过」处理的话这条规则就【永远通过】，
        //    而配置页上它看着完全正常，档案里躺着 30 年的「必填章节齐备 —— 复核通过」
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("sections.missingRequiredCount", 3);
        Expression expr = sandbox.compile("R01", "sections.missingRequiredCount");
        ServiceException ex = assertThrows(ServiceException.class,
                () -> sandbox.evalPassed("R01", expr, env));
        assertEquals(ErrorCodeConstants.REVIEW_RULE_EXPR_NOT_BOOLEAN.getCode(), ex.getCode(),
                "🔴 必须是 REVIEW_RULE_EXPR_NOT_BOOLEAN，不是 REVIEW_RULE_FACT_MISSING。"
                        + "后者的模板是「规则「{}」引用的事实「{}」查不到」，复用它的结果是"
                        + "一句读不通的报错，且它指向 loader（运维要修的），"
                        + "而真相是那条 expr 漏写了比较运算符（配置的人要修的）");
        assertTrue(ex.getMessage().contains("Integer"),
                "报错要说清返回的是什么类型，实际是：" + ex.getMessage());
    }

    @Test
    @DisplayName("求值成 null 也算【非布尔】，同样必须抛")
    void nullResultCountsAsNonBoolean() {
        // 🔴 这一条钉的是 evalPassed 里 `!(result instanceof Boolean)` 对 null 也成立：
        //    它被谁改成 `if (result == null) return true;` 的话，
        //    一条「事实值是空的」规则就恒判通过，而没人会去看它
        // ⚠️ 这里必须用一个【在 env 里、值为 null】的点号名才走得到求值那一步 ——
        //    单段的未声明名（notDeclared）现在在【编译期】就被拦下了，见下面那一组
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("report.lastApprovalDate", null);
        Expression expr = sandbox.compile("R01", "report.lastApprovalDate");
        ServiceException ex = assertThrows(ServiceException.class,
                () -> sandbox.evalPassed("R01", expr, env));
        assertEquals(ErrorCodeConstants.REVIEW_RULE_EXPR_NOT_BOOLEAN.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("null"),
                "报错要写出「实际是 null」，实际是：" + ex.getMessage());
    }

    // --------------------------------------- 单段标识符：纪律 (a) 结构上的盲区

    @Test
    @DisplayName("漏写根前缀的单段名字在【编译期】就被拦下——它在求值期是静默的")
    void singleSegmentNameIsRejectedAtCompileTime() {
        // 🔴🔴 实测（aviator 5.3.3，锁死的特性集）：aviator 对【带点号】的未声明名
        //    抛 Could not find variable（上面第一条断言钉的就是它），
        //    而对【单段】未声明名【不抛】—— 它得到 nil，然后
        //        notDeclared == 0  → false
        //        notDeclared != 0  → true
        //        notDeclared >  0  → false
        //    全部静默。于是 `missingRequiredCount != 0`（漏写了 sections.）这条 expr
        //    编译得过、求值成功、恒返回 true —— 这条规则从此【永远通过】，
        //    配置页上看着完全正常，档案里记成「查过、没问题」，存 30 年。
        //    🔴 而 QlzgRuleExprPaths 的正则要求「至少一个点号」，结构上看不见单段名字，
        //    所以纪律 (a) 那套机制在这条路上一次都不会启动。这是补它的全部理由。
        String[][] cases = {
                {"missingRequiredCount == 0", "missingRequiredCount"},
                {"missingRequiredCount != 0", "missingRequiredCount"},
                {"staleCount > 0", "staleCount"},
                {"!signerCount", "signerCount"}
        };
        for (String[] c : cases) {
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> sandbox.compile("R11", c[0]),
                    "🔴 expr「" + c[0] + "」没有被编译期拦下。放它过去的后果不是报错，"
                            + "是这条规则变成一个常数 —— 而常数恰好是「通过」的那一种");
            assertEquals(ErrorCodeConstants.REVIEW_RULE_EXPR_UNKNOWN_ROOT.getCode(), ex.getCode(),
                    "expr「" + c[0] + "」报的码不对，实际是：" + ex.getMessage());
            assertTrue(ex.getMessage().contains(c[1]),
                    "报错里要能看出是【哪个名字】不是根，实际是：" + ex.getMessage());
        }
    }

    @Test
    @DisplayName("不认识的【根】同样拦下：noSuchRoot.x == 1")
    void unknownRootIsRejectedToo() {
        // ⚠️ 与单段名走的是同一条判据（getVariableNames 返回的东西必须在 16 个根里），
        //    但成因不同：这一条是【根拼错了】，例如把 sections 写成 section。
        //    🔴 拼错根而 expr 是点号形状的话，aviator 本来也会在求值期抛（纪律 (a) 生效），
        //    所以拦在编译期的收益是【报错时机】而不是【报错有无】——
        //    配置页保存时就告诉人，而不是等下一份报告定稿时
        ServiceException ex = assertThrows(ServiceException.class,
                () -> sandbox.compile("R01", "noSuchRoot.x == 1"));
        assertEquals(ErrorCodeConstants.REVIEW_RULE_EXPR_UNKNOWN_ROOT.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("noSuchRoot"),
                "报错里要写出那个不认识的根，实际是：" + ex.getMessage());
    }

    @Test
    @DisplayName("org 是声明过的根，所以 org.x 过编译——白名单钉的是【根】不是【叶子】")
    void aDeclaredRootPassesEvenWhenTheLeafDoesNotExist() {
        // 🔴 这一条与上面那两条是一对，防的是把白名单【收紧到叶子】：
        //    叶子那一半由 aviator 自己在求值期抛（走 REVIEW_RULE_FACT_MISSING），
        //    两处都拦的话同一个缺陷就有两个来源的报错，而它们的文案指向不同的人
        //    （一个说「expr 写错了」，一个说「loader 少声明了」）
        assertNotNull(sandbox.compile("R99", "org.something == 1"));
        assertNotNull(sandbox.compile("R01", "sections.S01.textLen > 0"));
    }

    @Test
    @DisplayName("getVariableNames 只返回【根】，函数名与字面量一个都不返回")
    void variableNamesAreRootsOnly() {
        // 🔴🔴 这一条是上面那套白名单【能用】的全部前提。
        //    它成立，所以不需要维护一份 aviator 函数名黑名单 ——
        //    而 QlzgRuleExprPaths 的类注释已经论证过那份黑名单是会被漏的
        //    （内置函数有几十个，漏一个的表现是守卫报「词表里没有 string.length」，
        //    一个假红的守卫会被下一个人直接删掉）。
        // ⚠️ 用 Set 比而不是 List：断言的点是【成员】，不是顺序，
        //    而顺序是 aviator 的内部实现细节，跟着它写会让升级变成一次假红
        assertEquals(Set.of("sections"),
                names("sections.S01.textLen > 0"),
                "点号路径只应给出根。🔴 给出完整路径的话白名单就要改成比词表，"
                        + "而词表有一百多个键、且随迭代增删，那份比对会天天红");
        assertEquals(Set.of("calc"), names("include(calc.methodCodes, 'X')"),
                "函数名 include 不应出现在变量名里");
        assertEquals(Set.of("calc", "p"), names("math.abs(calc.deviationRate) <= p.tolerance"),
                "函数命名空间 math 不应出现在变量名里");
        assertEquals(Set.of("report"), names("string.length(report.reportNo) > 0"),
                "string 这个命名空间不应出现在变量名里");
        assertEquals(Set.of(), names("true && !false"),
                "布尔字面量不是变量");
    }

    private Set<String> names(String expr) {
        return Set.copyOf(sandbox.variableNamesOf(sandbox.compile("R00", expr)));
    }

    @Test
    @DisplayName("编译不过时报 REVIEW_RULE_EXPR_INVALID，且带上规则码与 aviator 的原文")
    void compileFailureCarriesRuleCodeAndOriginalMessage() {
        // 🔴 aviator 的语法报错带行列号，那是配置页上唯一能让人自己改对的信息。
        //    I5-e 的保存校验要在【保存时】就把它交出去 —— 不在保存时编译的后果是
        //    一条永远编译不过的表达式被存进库，然后在复核运行时才炸，
        //    而复核跑在状态迁移的唯一入口上，炸在那里等于报告提交不了
        ServiceException ex = assertThrows(ServiceException.class,
                () -> sandbox.compile("R06", "fields.total_price.rendered =="));
        assertEquals(ErrorCodeConstants.REVIEW_RULE_EXPR_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("R06"),
                "报错里要带规则码，实际是：" + ex.getMessage());
    }

    // ------------------------------------------------------- 算术与精度

    @Test
    @DisplayName("浮点字面量解析成 BigDecimal：1.1 + 2.2 == 3.3 为真")
    void floatingPointLiteralsAreDecimal() {
        // 🔴 这一条是 ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL 的判别式：
        //    按 double 算 1.1 + 2.2 = 3.3000000000000003，这个比较是【假】；
        //    按 BigDecimal 算是【真】。
        //    真后果见类注释第五条：R06 的容差是 0.01 元，而 double 的误差是 1e-10 量级 ——
        //    边界上的报告会不会命中取决于它的具体数字，而 R06 是 BLOCK 级。
        //    更坏的是它退化之后【大多数时候结果还是对的】，只在某几个金额上差一分
        assertTrue(sandbox.evalPassed("DECIMAL",
                sandbox.compile("DECIMAL", "1.1 + 2.2 == 3.3"), new LinkedHashMap<>()),
                "🔴 浮点字面量没有按十进制解析。钱不用 double，"
                        + "与 I3 的 QlzgCalcNumbers 是同一条纪律");
    }

    @Test
    @DisplayName("R06 的形状：容差 = p.tolerance + 单价舍入余量，上界是闭区间，再多一分钱就命中")
    void r06ShapeUsesDecimalArithmeticThroughout() {
        // 🔴 expr 与 p.tolerance 都走真实通路：expr 是脚本 33 之后库里的那一句原文，
        //    p.tolerance 由 parse（Jackson → Double）+ prefixed（收成 BigDecimal）铺进来。
        //    ⚠️ 但本用例【判别不了】prefixed 收不收浮点 —— 实测（2026-11-06 的变异验证：
        //    把那个三元表达式换成原样透传）本用例照样绿。原因是 aviator 在比较那一步把
        //    BigDecimal 转成 double，0.01 与 0.500 的和在两种口径下落到<b>同一个</b> double，
        //    闭区间那一格翻不过来。收浮点的可观察后果在【印出来的那一串】上，
        //    由下面 paramValuesDoNotRenderInScientificNotation 与 QlzgRuleExprParamsTest 钉。
        //    本用例钉的是判定式自己的三件事：容差里带着余量、上界是闭区间、
        //    再多一分钱就命中（「放行余量」没有把整条规则放宽成恒绿）
        String expr = "math.abs(fields.total_price.rendered"
                + " - fields.unit_price.rendered * fields.building_area.rendered)"
                + " <= p.tolerance + calc.unitPriceRoundingSlack";
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("fields.unit_price.rendered", new BigDecimal("10000.00"));
        env.put("fields.building_area.rendered", new BigDecimal("100.00"));
        env.put("calc.recomputedTotalPrice",
                new BigDecimal("10000.00").multiply(new BigDecimal("100.00")));
        // 单价印到分 → 半个刻度 0.005 × 面积 100.00 = 0.500
        env.put("calc.unitPriceRoundingSlack",
                new BigDecimal("0.005").multiply(new BigDecimal("100.00")));
        QlzgRuleExprParams.prefixed(QlzgRuleExprParams.parse("{\"tolerance\": 0.01}"))
                .forEach(env::put);

        // 差额【正好等于】容差上界 0.01 + 0.500 = 0.51：必须判过
        env.put("fields.total_price.rendered", new BigDecimal("1000000.51"));
        assertTrue(sandbox.evalPassed("R06", sandbox.compile("R06", expr), env),
                "差额正好等于容差上界时必须判过（<= 是闭区间）");

        // 再多一分钱就必须命中：这一条钉住「放行余量」没有把判定式整个放宽
        env.put("fields.total_price.rendered", new BigDecimal("1000000.52"));
        assertFalse(sandbox.evalPassed("R06", sandbox.compile("R06", expr), env),
                "差额 0.52 元 > 容差上界 0.51 元，R06 必须命中（evalPassed = false）");

        // 反过来：总价正好等于乘积时必须通过
        env.put("fields.total_price.rendered", env.get("calc.recomputedTotalPrice"));
        assertTrue(sandbox.evalPassed("R06", sandbox.compile("R06", expr), env),
                "总价与乘积一致时必须通过。🔴 若这一条红了而上面两条绿着，"
                        + "说明比较走的不是十进制 —— BigDecimal 的 equals 比标度，"
                        + "而 aviator 的比较运算符比数值，这里要的是后者");
    }

    @Test
    @DisplayName("🔴 纪律 3 举的那一组数在新判定式下【不再命中】——因为它在纸面上不可检测")
    void theDiscipline3ExampleIsInsideTheRoundingBand() {
        // §11.9.1 纪律 3（line 4635）：1,090,000.00 ≠ 12,206.05 × 89.30 = 1,090,000.27，容差 0.01。
        // 🔴 那一句话钉的是【hit_detail 必须含原始数值与阈值】这个形状，
        //    不是「这一组数必须命中」。单价印到分，它的真值落在 [12206.045, 12206.055]，
        //    乘 89.30 之后落在 [1089999.82, 1090000.71]，而 1,090,000.00 在这个区间里：
        //    报告正文印着的三个数彼此自洽，那 0.265 元的差额【从纸面上推不出来】。
        //    要在这一组数上仍然命中，唯一的办法是让单价印到 2 位小数以下 ——
        //    那是模板与品类字典的事，不是判定式的事。
        //    本用例把这件事写下来，是为了让下一个人不要把它当成回归改回去。
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("fields.total_price.rendered", new BigDecimal("1090000.00"));
        env.put("fields.unit_price.rendered", new BigDecimal("12206.05"));
        env.put("fields.building_area.rendered", new BigDecimal("89.30"));
        env.put("calc.recomputedTotalPrice",
                new BigDecimal("12206.05").multiply(new BigDecimal("89.30")));
        env.put("calc.unitPriceRoundingSlack",
                new BigDecimal("0.005").multiply(new BigDecimal("89.30")));
        QlzgRuleExprParams.prefixed(QlzgRuleExprParams.parse("{\"tolerance\": 0.01}"))
                .forEach(env::put);

        assertTrue(sandbox.evalPassed("R06", sandbox.compile("R06",
                        "math.abs(fields.total_price.rendered"
                                + " - fields.unit_price.rendered * fields.building_area.rendered)"
                                + " <= p.tolerance + calc.unitPriceRoundingSlack"), env),
                "差额 0.265 元 < 容差上界 0.4565 元（0.01 + 0.005 × 89.30），必须判过");
    }

    @Test
    @DisplayName("🔴 机构把容差调到 0.0001 时，命中说明里印的是十进制那一串，不是「1.0E-4」")
    void paramValuesDoNotRenderInScientificNotation() {
        // 🔴 这一条才是 prefixed 收浮点的【判别式】（上面那条 R06 形状的用例判别不了它）。
        //    renderTemplate 只做 String.valueOf，而 Double.toString 对绝对值小于 10^-3 的数
        //    一律走科学计数法：不收浮点的话这里印出来的是「1.0E-4」。
        //    容差是机构可调的（§11.9.1 纪律 1），调到 0.0001 完全合法 ——
        //    而那句话要跟着报告归档 30 年。与 QlzgRuleFactLoader#noNegativeScale 防的是
        //    同一类（那边印出来的形状是「舍入余量 6E+2 元」）
        //
        // ⚠️ 期望值【实测】是 0.00010 而不是 0.0001，多一个尾随的 0：
        //    BigDecimal.valueOf(double) 走的是 new BigDecimal(Double.toString(d))，
        //    而 Double.toString(0.0001) 是「1.0E-4」—— 两位有效数字，转回来标度就是 5。
        //    要抹掉它得再 stripTrailingZeros + 兜住负标度（就是 loader 那个 noNegativeScale），
        //    而 48 条种子里那 6 个浮点参数（0.01 / 0.2 / 0.2 / 1.6 / 0.6 / 0.9）
        //    一个都碰不到这一格，所以不做：多一个 0 不是形式瑕疵，「1.0E-4」才是
        Map<String, Object> env = QlzgRuleExprParams.prefixed(
                QlzgRuleExprParams.parse("{\"tolerance\": 0.0001}"));
        assertEquals("容差 0.00010 元", sandbox.renderTemplate("容差 ${p.tolerance} 元", env),
                "p.tolerance 没有按十进制印出来。🔴 收浮点用的必须是 BigDecimal.valueOf(double)"
                        + "（它走 Double.toString），不是 new BigDecimal(double) —— 后者印的是"
                        + "「0.0001000000000000000020816681711721685…」");
    }

    @Test
    @DisplayName("内置函数 math.abs / include 在空特性集下可用")
    void builtinFunctionsSurviveTheEmptyFeatureSet() {
        // 🔴 48 条 expr 只用到这两个内置函数（QlzgRuleExprSandbox 类注释第二条）。
        //    内置函数与 Feature.StaticMethods 是两件事：前者是 aviator 自己注册的，
        //    后者是「java.lang.Math.abs(-1)」这种全限定静态调用。
        //    空特性集关掉的是后者，前者必须还活着 —— 否则 R06 直接跑不了
        assertTrue(sandbox.evalPassed("ABS", sandbox.compile("ABS", "math.abs(0 - 3) <= 5"),
                new LinkedHashMap<>()));
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("p.banPhrases", List.of("经综合分析", "综合确定"));
        assertTrue(sandbox.evalPassed("INC",
                sandbox.compile("INC", "include(p.banPhrases, '综合确定')"), env),
                "include 在空特性集下必须可用：R08 与 R22 的禁语判定靠它");
    }

    // ------------------------------------------------------- 安全边界

    @Test
    @DisplayName("碰得到 Java 类与方法的每一种写法都用不了")
    void javaAccessConstructsAreUnusable() {
        // 🔴 判据是「拿不到一个布尔结论」，不是「编译期就报错」：
        //    特性关掉之后有些写法是【编译得过、求值时炸】的
        //    （java.lang.Runtime 会被当成一个查不到的变量名，落到「未声明变量必须抛」那一条上），
        //    而两种都满足我们要的那条性质 —— 这段文本无法参与判定。
        //    钉「必须编译期报错」的话，一次 aviator 升级把失败点从编译挪到求值
        //    就会让这条守卫变红，而红的那条断言说的是一件【更安全】的事
        assertUnusable("全限定静态方法（Feature.StaticMethods）",
                "java.lang.Math.abs(-1) == 1");
        assertUnusable("全限定静态字段（Feature.StaticFields）",
                "java.lang.Integer.MAX_VALUE > 0");
        assertUnusable("new 实例（Feature.NewInstance）",
                "new java.util.Date() != nil");
        assertUnusable("use 导入（Feature.Module）",
                "use java.util.Date; Date != nil");
        assertUnusable("反射拿 Class（Feature.StaticMethods）",
                "java.lang.Runtime.getRuntime() != nil");
    }

    @Test
    @DisplayName("能改变求值形状的语法一律用不了：lambda / fn / let / 循环 / 赋值")
    void controlFlowConstructsAreUnusable() {
        // ⚠️ 这五个不只是安全问题：它们让 expr 从「一句判据」变成「一段程序」，
        //    而 §11.9.1 纪律 1 的前提是【规则是数据不是代码】——
        //    配置页上那个单行输入框装不下一段程序，
        //    而 rule_set_version 的指纹也只按「一行文本」的粒度算
        assertUnusable("lambda（Feature.Lambda）", "let f = lambda(x) -> x > 0 end; f(1)");
        assertUnusable("fn 定义（Feature.Fn）", "fn positive(x) { return x > 0 } positive(1)");
        assertUnusable("let + return（Feature.Let / Return）", "let x = 1; return x > 0;");
        assertUnusable("for 循环（Feature.ForLoop）", "for i in range(1,3) { i > 0 } true");
        assertUnusable("赋值（Feature.Assignment）", "x = 1; x > 0");
    }

    /**
     * 断言一段 expr <b>无法参与判定</b>：编译就报错，或求值时抛
     *
     * <p>🔴 判据是「拿不到一个布尔结论」，<b>不是</b>「在编译期以某一个特定错误码报错」。
     * 这里原先钉死了 {@code REVIEW_RULE_EXPR_INVALID}，而在
     * {@code REVIEW_RULE_EXPR_UNKNOWN_ROOT}（根白名单）加进 {@code compile} 之后，
     * {@code java.lang.Integer.MAX_VALUE > 0} 这一条改成先撞白名单 ——
     * {@code getVariableNames()} 对它返回 {@code [java]}，而 {@code java} 不是事实根。
     * 于是守卫红在一件<b>更安全</b>的事上（拦得更早、报错更具体）。
     *
     * <p>⚠️ 但也<b>不能</b>放宽成「抛什么都算」：那会让一次 aviator 升级把
     * 「语法不支持」变成「静默求值出一个布尔」也照样绿。所以钉的是<b>两个码的集合</b> ——
     * 一个说「这段文本不是合法表达式」，一个说「这段文本引用了不认识的东西」，
     * 两个都意味着 I5-e 的保存期校验会把它拦在配置页上
     */
    private static final Set<Integer> UNUSABLE_CODES = Set.of(
            ErrorCodeConstants.REVIEW_RULE_EXPR_INVALID.getCode(),
            ErrorCodeConstants.REVIEW_RULE_EXPR_UNKNOWN_ROOT.getCode());

    private void assertUnusable(String what, String expr) {
        Expression compiled;
        try {
            compiled = sandbox.compile("SEC", expr);
        } catch (ServiceException e) {
            assertTrue(UNUSABLE_CODES.contains(e.getCode()),
                    what + " 在编译期被拦住了，但错误码既不是「表达式非法」也不是「根不认识」："
                            + e.getCode() + " / " + e.getMessage()
                            + "\n    🔴 别把新码直接加进 UNUSABLE_CODES 了事：先确认它同样意味着"
                            + "「I5-e 的保存期校验会拦住这一段文本」");
            return;
        }
        assertThrows(RuntimeException.class,
                () -> sandbox.evalPassed("SEC", compiled, new LinkedHashMap<>()),
                "🔴 " + what + " 竟然求值成功了：" + expr
                        + "\n这是一条安全边界，不是一条风格建议。见 QlzgRuleExprSandbox 类注释第一条："
                        + "expr 是机构可写的数据，能求值就等于能在服务器上执行");
    }

    // ------------------------------------------------------- 编译缓存

    @Test
    @DisplayName("编译结果按【表达式文本】缓存，不按规则 id")
    void compileIsCachedByTextNotByRuleIdentity() {
        Expression first = sandbox.compile("R33", "1 == 1");
        assertSame(first, sandbox.compile("R33", "1 == 1"),
                "同一段文本第二次编译必须命中缓存。🔴 不缓存的话一次复核要编译 48 次，"
                        + "而复核跑在状态迁移的唯一入口上（§9.4 纪律 3），慢在那里等于报告提交不了");

        // 🔴 关键的一半：改了 expr 之后【立刻】按新的跑，不需要任何失效动作。
        //    反过来（按 id 缓存）的表现是配置页显示新的、引擎跑的是旧的，
        //    两边都对不上，且全程不报错
        Expression changed = sandbox.compile("R33", "1 == 2");
        assertNotSame(first, changed, "改了文本就是一个新键，必须重新编译");
        assertTrue(sandbox.evalPassed("R33", first, new LinkedHashMap<>()));
        assertFalse(sandbox.evalPassed("R33", changed, new LinkedHashMap<>()),
                "🔴 新文本必须按新语义求值。这一条红了说明缓存键退化成了规则身份 ——"
                        + "机构改一条规则从此无效，而配置页显示的是改完的样子");
    }

    // ------------------------------------------------------- 模板渲染

    @Test
    @DisplayName("🔴 词表【外】的占位符原样留着，不替换成空串、也不说人话")
    void renderTemplateLeavesUnresolvablePlaceholdersVerbatim() {
        // 🔴 脚本 07 处置 6 的原话：留着至少能看出是【哪个变量】没供上，
        //    替换成空串则看起来像文案写错了。
        //    而「没供上」是一次 loader 缺陷，是必须被发现的那一类 ——
        //    脚本 24 第 1 节修的就是这个：R27 的命中说明里印着一个
        //    ${sections.S09.contradictionCount}，而那个事实压根不存在
        // 🔴 这一支【刻意不】说人话：词表外意味着模板写错了名字（或种子脚本绕过了
        //    保存期校验 REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN），那是给开发看的响信号。
        //    与「词表里有、这份报告缺那一格」的分流写在 renderTemplate 的方法注释上 ——
        //    两支共用一种处置的坏法是：配置写坏了从此看不出来，
        //    因为界面上印的是一句通顺的「（这一格没有值）」
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("sections.S09.textLen", 0);
        assertEquals("「评估假设」节为空（当前 0 字），而 ${sections.S09.contradictionCount} 处矛盾",
                sandbox.renderTemplate(
                        "「评估假设」节为空（当前 ${sections.S09.textLen} 字），"
                                + "而 ${sections.S09.contradictionCount} 处矛盾", env));
    }

    @Test
    @DisplayName("值为 null 且【词表里有】这个名字 ⇒ 印「（这一格没有值）」，不印 null、不印原文")
    void renderTemplateTreatsNullValueAsAbsent() {
        // 🔴 这一支不是配置缺陷，是【这份报告缺这一格】：calc.deviationRateText 在词表里
        //    （QlzgRuleFactKeys#of 非 null），loader 只是算不出它。
        //    印 "null" 或空串都是假的（评估师读到「偏差率 null」会以为是平台坏了），
        //    而印 ${calc.deviationRateText} 原文更坏 —— 那是一串内部事实路径，
        //    挂在一条要归档 30 年的 BLOCK 命中上（实测 2026-11-03 第四轮走查的 R07）
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("calc.deviationRateText", null);
        assertEquals("偏差率 （这一格没有值）",
                sandbox.renderTemplate("偏差率 ${calc.deviationRateText}", env),
                "🔴 措辞是用户可见的，改它等于改一句法定文书上的话。"
                        + "键压根不在 env 里时必须是同一种处置（见下一条）——"
                        + "「值为 null」与「键不存在」对读者是同一件事：这个位置没有值");
    }

    @Test
    @DisplayName("🔴 键压根不在 env 里、但词表里有 ⇒ 与值为 null 同一种处置")
    void renderTemplateSaysAbsentForAKnownFactMissingFromEnv() {
        // 🔴 这一条钉的是【条件性事实】那条路：QlzgRuleFactLoader#CONDITIONAL_FACTS 那四个
        //    在报告确实缺那一格时【整个键不放】，于是 env.get 返回 null 而不是「值为 null」。
        //    两种写法必须落到同一句文案上，否则同一份报告的同一个缺口，
        //    会因为「loader 是跳过还是放了个 null」而印出两种不同的话，且两边都不报错
        assertEquals("总价大写「壹佰万元整」与小写 （这一格没有值） 不一致",
                sandbox.renderTemplate(
                        "总价大写「壹佰万元整」与小写 ${fields.total_price.rendered} 不一致",
                        new LinkedHashMap<>()));
    }

    @Test
    @DisplayName("空白模板返回 null，而不是空串")
    void renderTemplateReturnsNullForBlankTemplate() {
        Map<String, Object> env = new LinkedHashMap<>();
        assertEquals(null, sandbox.renderTemplate(null, env));
        assertEquals(null, sandbox.renderTemplate("   ", env),
                "🔴 未命中的行 message 一律 null（QlzgRuleOutcome#pass 的注释）；"
                        + "而命中时若规则没配 suggestion_template，那一列也该是 null ——"
                        + "空串会让前端渲染出一个空的建议框，看着像「建议就是什么都不做」");
    }

    @Test
    @DisplayName("值里的 $ 与 \\ 不会被当成替换语法")
    void renderTemplateEscapesReplacementMetacharacters() {
        // 🔴 Matcher#appendReplacement 的替换串里 $1 与 \ 是【语法】。
        //    不 quoteReplacement 的话，一个含 $ 的事实值（金额、编号里的美元符）
        //    会让渲染抛 IllegalArgumentException —— 而它抛在【命中之后】，
        //    于是「一条规则命中了」变成「整次复核 FAILED」，
        //    排查的人会去查 loader，而真相是那句命中说明里的一个字符
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("org.reportNoPatternText", "^RPT-\\d{4}$");
        env.put("fields.total_price.rendered", new BigDecimal("1000000.00"));
        assertEquals("格式 ^RPT-\\d{4}$，金额 1000000.00 元",
                sandbox.renderTemplate("格式 ${org.reportNoPatternText}，"
                        + "金额 ${fields.total_price.rendered} 元", env));
    }

    @Test
    @DisplayName("渲染与判定用的是【同一份 env】——按需事实只在被引用时才算")
    void renderTemplateResolvesAgainstTheSameEnvShape() {
        // 🔴 脚本 07 处置 6：${x.y.z} 对着与 expr 完全相同的那份 env 解析。
        //    分开供的话就可能出现「判定用了 A 值、展示给评估师的是 B 值」——
        //    那会让评估师照着 B 值改，改完仍然命中 A，
        //    然后得出「这规则是坏的」的结论，进而要求关掉规则引擎
        //
        // ⚠️ 这段理由刻意凑到 55 字（5 组 × 11 字）而不是随手写一句短的：
        //    R08 的 expr 是「长度够 && 不只是禁语」，要让命中【只能】来自后半判据，
        //    前半判据就必须先成立 —— 否则这条断言绿着，而它证明的是「长度不够会命中」，
        //    那是 R08 另一半的事，一条恒真的断言比没有断言更坏
        String banOnly = "经综合分析，综合确定；".repeat(5);
        assertEquals(55, banOnly.length(), "这段夹具的长度就是 R08 前半判据要过的那个数");
        QlzgRuleFacts facts = new QlzgRuleFacts(
                Map.of("calc.determinationReasonLen", (Object) banOnly.length()),
                new QlzgRuleRawInputs(banOnly, "", "", null, null, null));
        Map<String, Object> params = Map.of("minLen", (Object) 50,
                QlzgRuleFacts.PARAM_BAN_PHRASES, List.of("经综合分析", "综合确定"));
        Set<String> needed = Set.of("calc.determinationReasonLen",
                QlzgRuleFacts.KEY_DETERMINATION_REASON_BAN_ONLY);
        Map<String, Object> env = facts.envFor(params, needed);

        String expr = "calc.determinationReasonLen >= p.minLen && !calc.determinationReasonBanOnly";
        assertFalse(sandbox.evalPassed("R08", sandbox.compile("R08", expr), env),
                "理由剔完禁语与标点什么都不剩，R08 必须命中。"
                        + "🔴 判据是「除了空话什么都没写」，与「长度不够」是两道独立的检查"
                        + "（QlzgPhraseRules#isBanOnly 的注释）");
        // 🔴 同一份 env 渲染出来的那句，必须能让评估师看出【为什么】命中
        assertEquals("取舍理由 55 字但只由禁语组成（阈值 50 字）",
                sandbox.renderTemplate("取舍理由 ${calc.determinationReasonLen} 字"
                        + "但只由禁语组成（阈值 ${p.minLen} 字）", env),
                "🔴 §11.9.1 纪律 3：命中说明里【实际值】与【阈值】两个都要看得见。"
                        + "只给结论的话评估师无法判断这条命中是不是该改，"
                        + "而「不该改的命中被反复豁免」正是纪律 3 点名要防的那个循环");

        // 🔴 反面：有实质内容的理由必须【不】命中，否则上面那条断言是恒真的
        String substantive = "经综合分析，收益法结果更贴近本类资产的市场表现，故取其作为最终结论。";
        QlzgRuleFacts okFacts = new QlzgRuleFacts(
                Map.of("calc.determinationReasonLen", (Object) substantive.length()),
                new QlzgRuleRawInputs(substantive, "", "", null, null, null));
        Map<String, Object> okEnv = okFacts.envFor(
                Map.of("minLen", (Object) 30, QlzgRuleFacts.PARAM_BAN_PHRASES,
                        List.of("经综合分析", "综合确定")), needed);
        assertTrue(sandbox.evalPassed("R08", sandbox.compile("R08", expr), okEnv),
                "含实质内容的取舍理由不该命中：禁语判据是「剔完什么都不剩」，"
                        + "不是「出现过禁语」。后者会让每一句正常的中文表述都被拦下来");
    }

}
