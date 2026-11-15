package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import com.googlecode.aviator.Expression;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgRuleFactKeys} 的守卫 —— 词表<b>自己</b>的不变量
 *
 * <h3>🔴 本类刻意<b>不</b>重复 {@code QlzgRuleEnablementGuardTest} 的活</h3>
 * 那一条钉的是<b>词表与脚本之间</b>的一致性：48 条 {@code expr} 与两个模板列引用的
 * 每一个事实名都在 {@link QlzgRuleFactKeys#keys()} 里，且引用了
 * {@link QlzgRuleFactKeys#unavailable()} 里任何一个的规则必须 {@code enabled = 0}。
 * 本类钉的是<b>词表内部</b>的一致性：键不重复、每个键都落在声明过的根下、
 * 中性值的类型与 {@code Kind} 对得上、章节真码与 env 键的映射是双射。
 *
 * <p>🔴 两边都不许省，理由是它们<b>会互相掩护</b>：内部一致性坏了的时候
 * （比如两个章节码归一后撞成同一个 env 键），外部那一路比对仍然全绿 ——
 * 因为 expr 里写的名字确实都在词表里，只是其中两个词表项指向同一个值。
 * 于是「复核判了 A 节的正文、命中说明印的是 B 节的码」这件事，
 * 只有一条比对是发现不了的。
 *
 * <h3>🔴 最贵的一条断言：{@code envCodeOf} / {@code sectionCodeOf} 的往返</h3>
 * aviator 解析不了带连字符的变量名，而 38 个章节真码里有 <b>16 个</b>带连字符
 * （{@code S03-1…S03-3}、{@code S07-1…S07-5}、{@code S07-1-1…S07-1-7}、{@code S08-1}），
 * 它们是脚本 35 灌进 {@code section_schema} 的、
 * 不是本仓能改的。这一条映射坏了的表现分两半，两半都是<b>静默</b>的：
 * <ul>
 * <li>loader 忘了映射 → env 里的键是 {@code sections.S07-1.textLen}，
 *     expr 里的 {@code sections.S07_1.textLen} 查不到 → 按纪律 (a) 整次运行 FAILED。
 *     这一半还算<b>响的</b>；</li>
 * <li>{@code QlzgRuleRunner} 推锚点时忘了反向映射 → {@code qlzg_review_run.section_code}
 *     存成 {@code S07_1}，而库里 {@code qlzg_report_section.section_code} 是 {@code S07-1}。
 *     命中记录本身看着完全正常，只是工作台那个「定位」按钮点下去<b>没有反应</b> ——
 *     相等比较不中、路由参数也对不上 schema。这一半一次都不报错。</li>
 * </ul>
 *
 * <h3>⚠️ 纯单元测试：不起 Spring、不连库、不读脚本</h3>
 * 词表是一份 {@code static final} 常量，{@code new} 都不需要。
 * 唯一的外部协作者是 {@link QlzgRuleExprSandbox}（它同样无状态），
 * 用来把「这些键名 aviator 真能解析」从一句注释变成一条断言。
 *
 * @author 走进新时代
 */
class QlzgRuleFactKeysTest {

    private final QlzgRuleExprSandbox sandbox = new QlzgRuleExprSandbox();

    // ================================================================ 章节码与 env 键

    @Nested
    @DisplayName("章节真码 ↔ env 键：一份必须保持双射的映射")
    class SectionCodes {

        @Test
        @DisplayName("38 个码是脚本 35 那棵 2.0 树，无重复，其中 16 个带连字符")
        void sectionCodesAreTheTreeFromScript35() {
            List<String> codes = QlzgRuleFactKeys.SECTION_CODES;
            // 🔴 38 = 22 主干 + 9 二级（S03-1/2/3、S07-1…S07-5、S08-1）+ 7 三级（S07-1-1…7）
            // ⚠️ 词表【领先】于库：脚本 35 还没跑之前，库里的 section_schema 仍是 1.0 的 23 节。
            //    这个先后顺序是刻意的（先让 Java 侧认得出新码，再灌种子），
            //    且不会造成漂移 —— 多出来的码在空报告上一律产出 textLen = 0，
            //    正是 QlzgSectionFactExtractorEmptyInputTest 钉的那个中性值；
            //    而在 2.0 树落地之前【没有任何一条规则 expr 读它们】
            assertEquals(38, codes.size(),
                    "🔴 章节码的条数变了。加一节要同时想清楚「这一节该由哪条规则守」——"
                            + "SECTION_CODES 的注释里写着，那次手工加行正是让人停下来想这件事的机会。"
                            + "删一节则要先确认没有 expr 写死了它（R20 的 sections.S07A.textLen 就是写死的）");
            assertEquals(codes.size(), new LinkedHashSet<>(codes).size(),
                    "章节码有重复。🔴 重复的码会让 envCodeOf 的静态初始化块抛"
                            + "「两个章节码归一后撞成同一个 env 键」，而那个异常发生在【类加载期】——"
                            + "表现是整个应用起不来，报错指着 QlzgRuleFactKeys 而不是指着改码的那次提交");
            List<String> hyphenated = codes.stream().filter(c -> c.indexOf('-') >= 0).toList();
            // 🔴 顺序 = SECTION_CODES 里的声明序（按码排、子节紧跟父节），不是字典序也不是 sort 序
            assertEquals(List.of(
                            "S03-1", "S03-2", "S03-3",
                            "S07-1",
                            "S07-1-1", "S07-1-2", "S07-1-3", "S07-1-4",
                            "S07-1-5", "S07-1-6", "S07-1-7",
                            "S07-2", "S07-3", "S07-4", "S07-5",
                            "S08-1"), hyphenated,
                    "带连字符的章节码清单变了。🔴 这一份就是 envCodeOf 存在的全部理由，"
                            + "它变成空的那一刻 envCodeOf 就是纯粹的多余（但【不要】顺手删，见下条断言）");
            assertTrue(codes.stream().noneMatch(c -> c.indexOf('_') >= 0),
                    "有章节码自带下划线。🔴 那会让 envCodeOf 不再是单射："
                            + "S07_1（真码）与 S07-1（真码）会映到同一个 env 键，后写的赢，"
                            + "而它一次都不报错");
        }

        @Test
        @DisplayName("每一个真码都能往返：sectionCodeOf(envCodeOf(code)) == code")
        void everyRealCodeRoundTrips() {
            for (String code : QlzgRuleFactKeys.SECTION_CODES) {
                String envCode = QlzgRuleFactKeys.envCodeOf(code);
                assertNotNull(envCode, "envCodeOf 对真码 " + code + " 返回了 null");
                assertEquals(code, QlzgRuleFactKeys.sectionCodeOf(envCode),
                        "🔴 往返断了：真码 " + code + " → env 键 " + envCode + " → 回来变成了别的。"
                                + "反向那一步是 QlzgRuleRunner 推锚点时用的，"
                                + "它坏了的表现是「命中记录看着正常，点定位没反应」");
            }
        }

        @Test
        @DisplayName("映射【不是】空转：连字符那条在 aviator 里真的解析不了，下划线那条真的能判")
        void theMappingIsLoadBearingNotCosmetic() {
            // 🔴 正向：归一之后的键必须真能编译、真能求值成一个布尔判定
            // 📌 这个循环遍历的是【全部】带连字符的码，所以 2.0 的三级码
            //    （S07-1-1 → S07_1_1，归一后是【双下划线】）也在里面 ——
            //    「aviator 认不认双下划线」这个疑问因此有一条常绿的断言在回答，
            //    不必再在灌种子之前手工 compile 一次（静默失效风险表第 5 条）
            for (String code : QlzgRuleFactKeys.SECTION_CODES) {
                if (code.indexOf('-') < 0) {
                    continue;
                }
                String key = "sections." + QlzgRuleFactKeys.envCodeOf(code) + ".textLen";
                String expr = key + " > 0";
                Expression compiled = sandbox.compile("R20", expr);
                // ⚠️ evalPassed 返回的是 expr 的【原始真值】，不是「命中/未命中」——
                //    「true = 通过」这个方向是 48 条种子 expr 自己的书写约定
                Map<String, Object> empty = new LinkedHashMap<>();
                empty.put(key, 0);
                assertFalse(sandbox.evalPassed("R20", compiled, empty),
                        key + " = 0 时「这一节有正文」应当不成立");
                Map<String, Object> filled = new LinkedHashMap<>();
                filled.put(key, 128);
                assertTrue(sandbox.evalPassed("R20", compiled, filled),
                        key + " = 128 时「这一节有正文」应当成立");
            }

            // 🔴 反向：连字符那一条必须在【编译期】就炸 —— 这就是映射存在的理由
            assertThrows(ServiceException.class,
                    () -> sandbox.compile("R20", "sections.S07-1.textLen > 0"),
                    "aviator 现在能解析带连字符的变量名了。🔴 这不代表 envCodeOf 可以删："
                            + "48 条 expr 里写的是【下划线】那一套（脚本 07 灌进去的原文），"
                            + "库里 qlzg_report_section.section_code 存的是【连字符】那一套，"
                            + "删掉映射会让两套名字之间再无翻译，所有带连字符的章节键一起失效。"
                            + "真要动，得同时改 expr 与库里的码，那是一次数据迁移不是一次重构");
        }

        @Test
        @DisplayName("词表外的码原样返回，而不是返回 null")
        void sectionCodeOfReturnsTheInputForUnknownCodes() {
            assertEquals("S99", QlzgRuleFactKeys.sectionCodeOf("S99"),
                    "🔴 返回 null 的话，机构自建规则引用了一个词表还没有的章节码时，"
                            + "锚点会【整个消失】—— 而消失的锚点与「这条规则本来就不需要锚点」"
                            + "在库里长得一模一样，于是没人看得出这是一个没进词表的码");
            assertEquals("S07A", QlzgRuleFactKeys.sectionCodeOf("S07A"),
                    "不带连字符的真码经过映射必须原样回来（它本来就是 env 键的形状）");
        }

        @Test
        @DisplayName("envCodeOf 容忍 null；sectionCodeOf 也容忍")
        void bothDirectionsTolerateNull() {
            assertNull(QlzgRuleFactKeys.envCodeOf(null),
                    "🔴 这里抛 NPE 的话，loader 遍历一个【没有 section_code 的行】时"
                            + "会把「一行脏数据」放大成「整次复核 FAILED」，"
                            + "而报错指着词表、不指着那行数据");
            assertNull(QlzgRuleFactKeys.sectionCodeOf(null));
        }

        @Test
        @DisplayName("38 个码【每一个】都有一条 textLen 事实，缺的填 0")
        void everySectionCodeHasATextLenFact() {
            List<String> missing = new ArrayList<>();
            for (String code : QlzgRuleFactKeys.SECTION_CODES) {
                String key = "sections." + QlzgRuleFactKeys.envCodeOf(code) + ".textLen";
                if (!QlzgRuleFactKeys.keys().contains(key)) {
                    missing.add(key);
                }
            }
            assertEquals(List.of(), missing,
                    "🔴 有章节没有 textLen 事实。expr 里的 sections.S07A.textLen 是【写死】的码，"
                            + "而某个品类的 schema 里可能没有 S07A —— 此时「这一节不存在」与"
                            + "「这一节存在但正文为空」对 R20 来说是同一个答案（0）。"
                            + "只有【声明它并填 0】能让规则照常判；不声明的话纪律 (a) 会让整次运行 FAILED，"
                            + "而 FAILED 的原因是「一个品类没有某一节」，那是完全正常的业务状态");
        }
    }

    // ================================================================ 词表内部一致性

    @Nested
    @DisplayName("词表内部：键、根、注释")
    class Vocabulary {

        @Test
        @DisplayName("keys() 与 all() 一一对应，of() 拿回来的就是那一条")
        void keysMatchTheFactRowsOneToOne() {
            List<QlzgRuleFactKeys.Fact> facts = QlzgRuleFactKeys.all();
            assertEquals(facts.size(), QlzgRuleFactKeys.keys().size(),
                    "🔴 键数与事实行数对不上，说明有重复声明 —— 而重复声明本该在静态初始化块里就抛。"
                            + "它没抛而这里红了的话，是有人把那道检查改宽了");
            for (QlzgRuleFactKeys.Fact fact : facts) {
                assertTrue(QlzgRuleFactKeys.keys().contains(fact.key()),
                        "keys() 里没有 " + fact.key());
                assertSame(fact, QlzgRuleFactKeys.of(fact.key()),
                        "of(" + fact.key() + ") 拿回来的不是 all() 里那一条。"
                                + "🔴 两者不一致的话，「守卫看到的定义」与「loader 看到的定义」就是两份");
            }
            assertNull(QlzgRuleFactKeys.of("report.thisKeyDoesNotExist"),
                    "🔴 词表外的名字必须返回 null，不是抛异常、也不是兜一个默认值。"
                            + "运行期「expr 引用了词表外的名字」由 aviator 自己抛（纪律 (a)），"
                            + "在这里再开一条路径的话，两条路径给出的错误信息不同，"
                            + "排查的人会以为是两个不同的问题");
        }

        @Test
        @DisplayName("每一个键都落在声明过的【事实根】下，而 p 与 org 之外每个根都真的有事实")
        void everyKeyBelongsToADeclaredFactRoot() {
            Set<String> factRoots = new LinkedHashSet<>(QlzgReviewFactRoots.declared());
            assertTrue(factRoots.remove(QlzgReviewFactRoots.EXPR_PARAMS_ROOT),
                    "QlzgReviewFactRoots.declared() 里没有 p 这个根 —— 那是 16 个根里的第一个，"
                            + "少了它说明那份清单被改过。🔴 p 不该出现在词表里：它不是 loader 查出来的事实，"
                            + "是规则行自己那一列 expr_params 原样平铺的结果");
            // 🔴 org 也摘出去，由下一条断言单独钉「它刻意一条都没有」
            assertTrue(factRoots.remove(QlzgReviewFactRoots.ORG_ROOT),
                    "QlzgReviewFactRoots.declared() 里没有 org 这个根");
            assertEquals(14, factRoots.size(),
                    "16 个声明过的根里，刨掉 p 与 org 应当剩 14 个事实根");

            Set<String> seen = new LinkedHashSet<>();
            for (String key : QlzgRuleFactKeys.keys()) {
                String root = QlzgRuleFactKeys.rootOf(key);
                assertTrue(factRoots.contains(root),
                        "键 " + key + " 的根「" + root + "」不在 QlzgReviewFactRoots.declared() 里。"
                                + "🔴 一个没声明的根意味着 loader 不会为它建任何键，"
                                + "于是引用它的 expr 按纪律 (a) 把整次运行判成 FAILED —— "
                                + "而最容易漏的恰恰是用得最少的那几个（materials 只有 R17 一条用）");
                seen.add(root);
            }
            // 🔴 forecast / archive / regulatory / signs 这四个根下的事实【全部】available = false，
            //    但它们仍然必须在这里出现：处置 5 只翻 enabled、不重灌，
            //    哪天 I17 上线把 R37 打开，漏声明的后果是整次运行 FAILED
            assertEquals(factRoots, seen,
                    "有声明过的根在词表里一条事实都没有，差集里那个根就是它。"
                            + "🔴 补它之前先确认写入方存在：没有写入方的事实只能标 available = false，"
                            + "而一个 available = false 的键是 loader 的一项永久义务 —— "
                            + "它必须被声明（填中性值），却永远不会有人读它");
        }

        @Test
        @DisplayName("org.* 一条都没有，这是刻意的")
        void theOrgRootDeliberatelyHasNoFacts() {
            List<String> orgKeys = QlzgRuleFactKeys.keys().stream()
                    .filter(k -> QlzgReviewFactRoots.ORG_ROOT.equals(QlzgRuleFactKeys.rootOf(k)))
                    .toList();
            assertEquals(List.of(), orgKeys,
                    "🔴 词表里出现了 org.* 事实。48 条 expr 与全部模板列都没有用到这个根"
                            + "（整个脚本 07 里 org. 只出现在处置 2【命名空间】那一段的声明上），"
                            + "加它之前先想清楚：谁是写入方、哪条规则读它。"
                            + "加进来而没人读的话，它就是 loader 的一项永久义务 —— "
                            + "selfCheck 按词表查缺，缺了就 FAILED，"
                            + "而一个没有消费者的键会一直等一个不会来的解封时机");
        }

        @Test
        @DisplayName("没有任何键含连字符，且【每一个】键都能被 aviator 解析")
        void everyKeyIsParsableByAviator() {
            List<String> hyphenated = new ArrayList<>();
            List<String> unparsable = new ArrayList<>();
            for (String key : QlzgRuleFactKeys.keys()) {
                if (key.indexOf('-') >= 0) {
                    hyphenated.add(key);
                }
                try {
                    // 🔴 编译一个【裸键】就够了：这一步只验语法，不求值，
                    //    所以不需要为它造 env，也不会被「这个事实算不算得出来」干扰
                    sandbox.compile(key, key);
                } catch (RuntimeException e) {
                    unparsable.add(key + " → " + e.getMessage());
                }
            }
            assertEquals(List.of(), hyphenated,
                    "🔴 有事实名带连字符。aviator 会把 - 当减号（实测 5.3.3），"
                            + "于是这个键在【编译期】就炸，而报错写着「表达式语法错误」——"
                            + "排查的人会去改 expr，怎么改都改不对，因为坏的是词表里的名字");
            assertEquals(List.of(), unparsable,
                    "🔴 有事实名 aviator 解析不了。这类名字的危害是【双向】的："
                            + "loader 照常声明它（一次 put，不报错），expr 里写它就会编译失败，"
                            + "而配置页上那条规则看着完全正常");
        }

        @Test
        @DisplayName("unavailable() 是 keys() 的子集，且与 available 标志严格互为反面")
        void unavailableIsASubsetOfKeysAndMirrorsTheFlag() {
            assertFalse(QlzgRuleFactKeys.unavailable().isEmpty(),
                    "🔴 不可用事实清单空了。它空的话 QlzgRuleEnablementGuardTest 的正向那一路"
                            + "（引用了不可用事实的规则必须 enabled = 0）就变成一条恒真的断言，"
                            + "而 20 条停用规则会在下一次「顺手清理」里被当成没人要的东西翻回 enabled = 1 —— "
                            + "翻回去的后果是它们恒判通过，档案里记成「查过、没问题」");
            Set<String> expected = new LinkedHashSet<>();
            for (QlzgRuleFactKeys.Fact fact : QlzgRuleFactKeys.all()) {
                if (!fact.available()) {
                    expected.add(fact.key());
                }
            }
            assertTrue(QlzgRuleFactKeys.keys().containsAll(QlzgRuleFactKeys.unavailable()),
                    "unavailable() 里有 keys() 没有的名字 —— 那意味着同一个事实被声明了两次而两次的"
                            + " available 标志不同，静态初始化块本该在那一刻就抛");
            assertEquals(expected, QlzgRuleFactKeys.unavailable(),
                    "🔴 unavailable() 与逐条的 available 标志对不上。这两个是同一份事实的两种读法，"
                            + "而守卫读的是 unavailable()、loader 读的是 available —— "
                            + "对不上的表现是「守卫放行了、运行时仍然 FAILED」，"
                            + "排查的人会以为守卫是坏的，进而把它删掉");
        }

        @Test
        @DisplayName("每一条事实都写了 note：可用的写数据源，不可用的写谁在哪个迭代供上它")
        void everyFactCarriesANote() {
            List<String> blank = new ArrayList<>();
            for (QlzgRuleFactKeys.Fact fact : QlzgRuleFactKeys.all()) {
                if (fact.note() == null || fact.note().isBlank()) {
                    blank.add(fact.key() + "（available = " + fact.available() + "）");
                }
            }
            assertEquals(List.of(), blank,
                    "🔴 有事实没写 note。这份词表是【手写】的、不是从脚本生成的，"
                            + "它唯一的价值就是那一列 note：一个事实到底能不能算出来，"
                            + "是当初逐个对到库里的列与已有的 Java 代码上得出的结论，"
                            + "而那个结论不在代码里、只在这句话里。"
                            + "没有 note 的话，下一个人只能重新查一遍 —— "
                            + "而重查一次的成本正是「先标成可用、跑起来再说」，"
                            + "那就是一条恒绿的检查");
        }

        @Test
        @DisplayName("词表与章节码都是不可变的")
        void theVocabularyIsImmutable() {
            assertThrows(UnsupportedOperationException.class,
                    () -> QlzgRuleFactKeys.all().add(null));
            assertThrows(UnsupportedOperationException.class,
                    () -> QlzgRuleFactKeys.keys().add("report.fake"));
            assertThrows(UnsupportedOperationException.class,
                    () -> QlzgRuleFactKeys.unavailable().clear());
            assertThrows(UnsupportedOperationException.class,
                    () -> QlzgRuleFactKeys.SECTION_CODES.add("S99"));
            assertThrows(UnsupportedOperationException.class,
                    () -> QlzgReviewFactRoots.declared().add("fake"));
            // 🔴 这四条断言防的是同一件事：词表既是 loader 的输入、又是守卫的比对基准，
            //    可变得话一次 add 就能让守卫静默放宽 —— 而放宽的那一刻没有任何东西变红
        }
    }

    // ================================================================ 中性值

    @Nested
    @DisplayName("中性值：纪律 (b) 的实现，类型必须逐 Kind 对得上")
    class NeutralValues {

        @Test
        @DisplayName("每一个事实的中性值，类型与值都按 Kind 来")
        void neutralValueMatchesTheKind() {
            for (QlzgRuleFactKeys.Fact fact : QlzgRuleFactKeys.all()) {
                Object neutral = QlzgRuleFactKeys.neutralOf(fact.key());
                String where = fact.key() + "（Kind." + fact.kind() + "）";
                switch (fact.kind()) {
                    case COUNT -> {
                        assertEquals(0, neutral, where + " 的中性值不是 0");
                        assertTrue(neutral instanceof Integer,
                                where + " 的中性值不是 Integer 而是 "
                                        + (neutral == null ? "null" : neutral.getClass().getSimpleName())
                                        + "。🔴 Long / Double 都算错：aviator 里 0 == 0L 成立，"
                                        + "但一旦与 expr 字面量做【算术】，类型就会决定精度");
                    }
                    case BOOL -> assertEquals(Boolean.FALSE, neutral, where + " 的中性值不是 false");
                    case TEXT -> assertEquals("", neutral, where + " 的中性值不是空串");
                    case DATE -> assertEquals("", neutral,
                            where + " 的中性值不是空串。🔴 填一个假日期的话它会【渲染进报告正文】"
                                    + "（${report.baseDate} 是展示用事实），"
                                    + "而空串至少看得见是缺的 —— 一个印在纸上的假基准日"
                                    + "比一个空格子危险得多，因为空格子会有人来问");
                    case NUMBER -> {
                        assertEquals(BigDecimal.ZERO, neutral, where + " 的中性值不是 BigDecimal.ZERO");
                        assertTrue(neutral instanceof BigDecimal,
                                where + " 的中性值是 "
                                        + (neutral == null ? "null" : neutral.getClass().getSimpleName())
                                        + "。🔴 一律 BigDecimal 而不是 double："
                                        + "ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL 已开，"
                                        + "expr 里的字面量是 BigDecimal，env 里放 double 会让 R06 那种"
                                        + "「容差 0.01 元」的比较退化成浮点比较");
                    }
                    case LIST -> {
                        assertNotNull(neutral,
                                where + " 的中性值是 null。🔴 绝不能是 null，见下条断言");
                        assertTrue(neutral instanceof List<?> list && list.isEmpty(),
                                where + " 的中性值不是空列表");
                    }
                }
            }
        }

        @Test
        @DisplayName("LIST 的中性值是空列表而不是 null —— 而理由是 nil 【静默】，不是 nil 会炸")
        void listNeutralIsNeverNullBecauseNilIsSilent() {
            String key = "calc.methodCodes";
            QlzgRuleFactKeys.Fact fact = QlzgRuleFactKeys.of(key);
            assertNotNull(fact, "词表里没有 " + key);
            assertEquals(QlzgRuleFactKeys.Kind.LIST, fact.kind(),
                    key + " 的类型变了。🔴 它变成 TEXT 的话中性值就是空串，"
                            + "而 include('', 'X') 恒为 false —— R38/R41/R43 会永远判成未命中，"
                            + "全程 200、一次都不报错");

            String expr = "include(" + key + ", 'MINING_INCOME_EQUITY')";
            Expression compiled = sandbox.compile("R38", expr);

            Map<String, Object> withNeutral = new LinkedHashMap<>();
            withNeutral.put(key, QlzgRuleFactKeys.neutralOf(key));
            assertFalse(sandbox.evalPassed("R38", compiled, withNeutral),
                    "🔴 空列表下 include 应当【干净地】给出 false，而不是抛异常。"
                            + "这一条是「规则停用」与「规则炸掉」的分界");

            // 🔴🔴 实测（5.3.3，空特性集）：include(nil, 'X') 【不抛】，
            //    而且给出与空列表【完全相同】的判定。Kind.LIST 的注释原先写着
            //    「aviator 的 include 收到 nil 会抛异常，那三条规则会全部判成 FAILED 而不是未命中」——
            //    那是错的，而按那个错的理由推下去会得出「最坏不过是一次看得见的 FAILED，可以接受」。
            //    真相更坏：nil 在【判定】这一层与空列表不可区分，所以填 null 不会有任何东西变红。
            Map<String, Object> withNull = new LinkedHashMap<>();
            withNull.put(key, null);
            assertFalse(sandbox.evalPassed("R38", compiled, withNull),
                    "include(nil, 'X') 现在会抛了 —— 那是 aviator 的行为变了。🔴 变了也不改结论："
                            + "中性值仍然必须是空列表，只是理由从「静默等价」换回「会炸」，"
                            + "改这条断言的同时要改 Kind.LIST 的注释与本条上面那段");

            // ⚠️ 唯一能看出 null 的地方是【渲染】：判定这一层 nil 与空列表不可区分（上面两条），
            //    所以 null 只会在命中说明里露出来。而它露出来的样子【刻意不是】占位符原文 ——
            //    词表里有这个名字 ⇒ 是「这份报告缺这一格」，要说人话（见 renderTemplate 的注释）。
            //    🔴 这仍然不是「安全的失败」：判定已经先给出了结论，
            //    而那一句只出现在【已经命中】的那些规则的说明里，恒不命中的规则一个字都不印。
            String template = "本标的采用的测算方法：" + "${" + key + "}";
            assertEquals("本标的采用的测算方法：[]",
                    sandbox.renderTemplate(template, withNeutral),
                    "空列表应当渲染成 []，让人看得出「查过了、一个都没有」");
            assertEquals("本标的采用的测算方法：（这一格没有值）",
                    sandbox.renderTemplate(template, withNull),
                    "🔴 null 与空列表必须【看得出来不一样】：[] 是「查过了、一个都没有」，"
                            + "（这一格没有值）是「这一格压根没供上」。"
                            + "两者在判定上不可区分，所以文案是唯一的分辨处 ——"
                            + "把 null 也渲染成 [] 就等于把「loader 少供了一个值」说成「查过了没有」");
        }

        @Test
        @DisplayName("词表外的名字返回 null，不兜默认值")
        void neutralOfReturnsNullForUnknownKeys() {
            assertNull(QlzgRuleFactKeys.neutralOf("report.thisKeyDoesNotExist"),
                    "🔴 在这里兜一个默认值恰好会毁掉纪律 (a)："
                            + "「expr 引用了 loader 没声明的名字必须炸」是本引擎最贵的一条纪律，"
                            + "而一条查不到事实的规则判成【通过】，比它判成【命中】危险得多 —— "
                            + "命中会被人看见，通过会被归档 30 年");
            assertNull(QlzgRuleFactKeys.neutralOf(null));
        }
    }

}
