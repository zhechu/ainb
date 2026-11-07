package cn.enlev.ainb.module.qlzg.service.phrase;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgPhrasePlaceholders} 的单元测试
 *
 * <h3>🔴 本文件里最要紧的一条是 {@link NaiveReplaceIsWrong}</h3>
 * 那几条钉的是这个类<b>存在的全部理由</b>：模板 docx 用 {@code {{x}}}，
 * 话术正文用 {@code {x}}，两套语法在同一份文本里共存。朴素的
 * {@code content.replace("{building_area}", "1200")} 会把 {@code {{building_area}}}
 * 变成 {@code {1200}} —— 而那个 bug <b>不被任何一层抓住</b>：
 * 替换无异常、落库无异常、poi-tl 把 {@code {1200}} 当普通文本原样输出也无异常，
 * 直到客户拿到纸质报告。所以判据是<b>结构</b>（左右各连续几个花括号）而不是字符串。
 *
 * <h3>🔴「没替换成功」的三种形状分开测，不合并成一个「有错」</h3>
 * {@code unresolved}（取不到值）/ {@code templateSyntax}（双花括号）/ {@code malformed}
 * （层数不对称）三者的<b>处置都是原样保留</b>，但给评估师的解释完全不同：
 * 第一种意味着标的属性漏填了（而漏填还会让别的复核规则误判），
 * 第二种意味着这段是从模板复制来的，第三种意味着有人手工改过库。
 * 合成一个「有错」的话，评估师三种情况都只看到同一句话，然后自己猜。
 *
 * <h3>🔴 刻意测「不报 malformed」的那一支</h3>
 * {@link UnterminatedBrace} 里那个没有右花括号的 {@code {附件一}所列}。
 * 直觉会以为它是残缺、该报出来 —— 而它其实是一段完全正常的中文写法被截断了半句，
 * 报出来的后果是评估师去查一个不存在的问题。这一支写反的话测试是绿的、
 * 界面是多一条假告警，而假告警攒多了，真告警就没人看了。
 *
 * @author 走进新时代
 */
public class QlzgPhrasePlaceholdersTest {

    private static Map<String, String> values(String... kv) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(kv[i], kv[i + 1]);
        }
        return map;
    }

    // ==================== 朴素 replace 为什么是错的 ====================

    @Nested
    @DisplayName("🔴 双花括号一律原样保留：朴素 replace 会把它啃成 {1200}")
    class NaiveReplaceIsWrong {

        @Test
        @DisplayName("{{building_area}} 不被替换，且不进 placeholders")
        void doubleBraceIsKeptVerbatimAndNotParsed() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "建筑面积为{{building_area}}平方米", values("building_area", "1200"));

            // 🔴 这一条是整个类的理由：朴素 replace 在这里得到的是「建筑面积为{1200}平方米」
            assertEquals("建筑面积为{{building_area}}平方米", result.content());
            assertFalse(result.clean(), "双花括号必须让 clean() 为假，Service 才不会照插");
            assertEquals(List.of("{{building_area}}"), result.templateSyntax());
            assertTrue(result.unresolvedKeys().isEmpty());
            assertTrue(result.malformed().isEmpty());
            assertTrue(result.resolvedKeys().isEmpty(), "替换器根本没碰它，不能记成替换成功");
        }

        @Test
        @DisplayName("{{x}} 里的 x 不在 parse 的返回值里——placeholders 列不能撒谎")
        void parseSkipsKeysInsideDoubleBraces() {
            assertEquals(List.of(), QlzgPhrasePlaceholders.parse("{{building_area}}"));
            assertEquals(List.of("{{building_area}}"),
                    QlzgPhrasePlaceholders.templateSyntaxIn("{{building_area}}"));
        }

        @Test
        @DisplayName("单双混排：只有单花括号那一处被换掉")
        void singleAndDoubleCoexist() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "坐落{location}，模板里写的是{{location}}", values("location", "某某路 1 号"));

            assertEquals("坐落某某路 1 号，模板里写的是{{location}}", result.content());
            assertEquals(List.of("location"), result.resolvedKeys());
            assertEquals(List.of("{{location}}"), result.templateSyntax());
            assertFalse(result.clean());
        }

        @Test
        @DisplayName("三层花括号 {{{x}}} 归到 malformed，不归到 templateSyntax")
        void tripleBraceIsMalformedNotTemplate() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{{{building_area}}}", values("building_area", "1200"));

            assertEquals("{{{building_area}}}", result.content());
            assertEquals(List.of("{{{building_area}}}"), result.malformed());
            assertTrue(result.templateSyntax().isEmpty(),
                    "只有 2+2 才是模板语法；3+3 是结构不对，两者的出处不同");
            assertFalse(result.clean());
        }
    }

    // ==================== 正常替换 ====================

    @Nested
    @DisplayName("单花括号替换")
    class SingleBrace {

        @Test
        @DisplayName("取到值就换掉，clean 为真")
        void substitutesWhenValuePresent() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "本报告委托人为{client_name}。", values("client_name", "某某银行"));

            assertEquals("本报告委托人为某某银行。", result.content());
            assertEquals(List.of("client_name"), result.resolvedKeys());
            assertTrue(result.clean());
            assertEquals("占位符全部替换成功（1 个）", result.describe());
        }

        @Test
        @DisplayName("同一个键出现两次：都换掉，而 resolvedKeys 去重后只记一次")
        void repeatedKeyIsSubstitutedTwiceButReportedOnce() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{a} 与 {a}", values("a", "1"));

            assertEquals("1 与 1", result.content());
            assertEquals(List.of("a"), result.resolvedKeys());
        }

        @Test
        @DisplayName("键的出现顺序被保住，且是正文里的顺序不是 values 的顺序")
        void resolvedOrderFollowsContentNotMap() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{b}{a}{c}", values("a", "1", "b", "2", "c", "3"));

            assertEquals("213", result.content());
            assertEquals(List.of("b", "a", "c"), result.resolvedKeys());
        }

        @Test
        @DisplayName("parse 与 substitute 对同一段正文给出同一份键清单")
        void parseAgreesWithSubstitute() {
            String content = "委托人为{client_name}，标的坐落{location}，委托人{client_name}确认。";
            List<String> parsed = QlzgPhrasePlaceholders.parse(content);

            assertEquals(List.of("client_name", "location"), parsed);
            assertEquals(parsed, QlzgPhrasePlaceholders.substitute(content,
                    values("client_name", "某某银行", "location", "某某路 1 号")).resolvedKeys());
        }

        @Test
        @DisplayName("没有占位符的正文原样返回，clean 为真")
        void plainTextPassesThrough() {
            QlzgPhrasePlaceholders.Substitution result =
                    QlzgPhrasePlaceholders.substitute("本段没有任何占位符。", values("a", "1"));

            assertEquals("本段没有任何占位符。", result.content());
            assertTrue(result.clean());
            assertTrue(result.resolvedKeys().isEmpty());
        }
    }

    // ==================== 取不到值 ====================

    @Nested
    @DisplayName("🔴 取不到值：留在原文里，绝不清空")
    class Unresolved {

        @Test
        @DisplayName("缺键时占位符原样留着")
        void missingKeyIsLeftLiteral() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "建筑面积为{building_area}平方米", values("location", "某某路 1 号"));

            // 🔴 换成空串的话，报告正文里那一处读起来是「建筑面积为 平方米」——
            //    一句语法完整、事实缺失的话，比一个看得见的 {building_area} 更难发现
            assertEquals("建筑面积为{building_area}平方米", result.content());
            assertEquals(List.of("building_area"), result.unresolvedKeys());
            assertFalse(result.clean());
        }

        @Test
        @DisplayName("值为 null 与值为空白都算取不到")
        void nullAndBlankValuesBothCountAsUnresolved() {
            assertEquals(List.of("a"), QlzgPhrasePlaceholders
                    .substitute("{a}", values("a", "  ")).unresolvedKeys());
            assertFalse(QlzgPhrasePlaceholders.substitute("{a}", Map.of()).clean(),
                    "键不存在与键存在但值为空白，处置必须一样：都算取不到");
        }

        @Test
        @DisplayName("values 传 null 视作空表：全部进 unresolved，不抛 NPE")
        void nullValuesMapTreatedAsEmpty() {
            QlzgPhrasePlaceholders.Substitution result =
                    QlzgPhrasePlaceholders.substitute("{a}{b}", null);

            assertEquals("{a}{b}", result.content());
            assertEquals(List.of("a", "b"), result.unresolvedKeys());
        }

        @Test
        @DisplayName("content 传 null 返回 null，由调用方自己判空")
        void nullContentReturnsNull() {
            assertNull(QlzgPhrasePlaceholders.substitute(null, values("a", "1")));
        }

        @Test
        @DisplayName("部分取到值：换掉的那一半生效，另一半如实报出来")
        void partiallyResolved() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{a} 与 {b}", values("a", "1"));

            assertEquals("1 与 {b}", result.content());
            assertEquals(List.of("a"), result.resolvedKeys());
            assertEquals(List.of("b"), result.unresolvedKeys());
            assertFalse(result.clean());
            assertTrue(result.describe().contains("取不到值的键 [b]"), result.describe());
        }
    }

    // ==================== 结构不对 ====================

    @Nested
    @DisplayName("🔴 花括号层数不对称：原样保留并报出来")
    class AsymmetricBraces {

        @Test
        @DisplayName("{abc}} 报 malformed——右括号多一个")
        void extraClosingBrace() {
            QlzgPhrasePlaceholders.Substitution result =
                    QlzgPhrasePlaceholders.substitute("{abc}}", values("abc", "1"));

            assertEquals("{abc}}", result.content());
            assertEquals(List.of("{abc}}"), result.malformed());
            assertFalse(result.clean());
        }

        @Test
        @DisplayName("{{abc} 报 malformed——这正是朴素 replace 啃掉一半定界符之后留下的形状")
        void extraOpeningBrace() {
            QlzgPhrasePlaceholders.Substitution result =
                    QlzgPhrasePlaceholders.substitute("{{abc}", values("abc", "1"));

            assertEquals("{{abc}", result.content());
            assertEquals(List.of("{{abc}"), result.malformed());
            assertTrue(result.templateSyntax().isEmpty(),
                    "2+1 不是模板语法。把它归到 templateSyntax 会让评估师以为是复制来的，"
                            + "而它更可能是上一次替换出过 bug 的残留");
        }

        @Test
        @DisplayName("空键 {} 与纯空白键 {   } 都报 malformed")
        void emptyKeyIsMalformed() {
            assertEquals(List.of("{}"),
                    QlzgPhrasePlaceholders.substitute("{}", values()).malformed());
            assertEquals(List.of("{   }"),
                    QlzgPhrasePlaceholders.substitute("{   }", values()).malformed());
        }

        @Test
        @DisplayName("键里嵌着花括号 {a{b} 报 malformed")
        void nestedBraceInsideKeyIsMalformed() {
            assertEquals(List.of("{a{b}"),
                    QlzgPhrasePlaceholders.substitute("{a{b}", values("a{b", "1")).malformed());
        }

        @Test
        @DisplayName("🔴 不对称的那一段会把里面的键一起吞掉——它不再是一个占位符")
        void asymmetricSpanSwallowsTheKey() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{a}} 和 {b}", values("a", "1", "b", "2"));

            assertEquals("{a}} 和 2", result.content());
            assertEquals(List.of("b"), result.resolvedKeys());
            assertEquals(List.of("b"), QlzgPhrasePlaceholders.parse("{a}} 和 {b}"),
                    "a 落在 malformed 那一段里，不算替换成功，也不进 placeholders 列——"
                            + "进了就会拿一个替换器永远不会碰的键去校验品类 schema");
        }
    }

    // ==================== 刻意【不】报错的那一支 ====================

    @Nested
    @DisplayName("🔴 没有右花括号：字面量，不报 malformed")
    class UnterminatedBrace {

        @Test
        @DisplayName("{附件一} 缺右括号时原样输出，且三类问题全空")
        void unterminatedBraceIsLiteralNotMalformed() {
            QlzgPhrasePlaceholders.Substitution result =
                    QlzgPhrasePlaceholders.substitute("本合同{附件一所列", values("附件一", "1"));

            // 🔴 直觉会以为这是残缺、该报出来。而一段没有右花括号的正文里出现一个左花括号
            //    是完全正常的中文写法被截断了半句，报出来只会让评估师去查一个不存在的问题。
            //    假告警攒多了，真告警就没人看了
            assertEquals("本合同{附件一所列", result.content());
            assertTrue(result.clean());
            assertTrue(result.malformed().isEmpty());
            assertTrue(result.unresolvedKeys().isEmpty());
        }

        @Test
        @DisplayName("🔴 全文没有任何右花括号时，剩下的整段都是字面量")
        void restOfTextAfterUnterminatedBraceIsLiteral() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{a 然后 {b", values("a", "1", "b", "2"));

            assertEquals("{a 然后 {b", result.content());
            assertTrue(result.clean());
        }

        @Test
        @DisplayName("🔴 但「后面别处还有一个 }」就不是这一支了，它归 malformed")
        void braceClosedFurtherAwayIsMalformedNotLiteral() {
            // 与上一条成对，钉的是这两支的分界：扫描是从第一个 '{' 往后找【第一个】'}'，
            // 找到了就把中间整段当一个 span 判结构，而里面还嵌着 '{' → 结构不对。
            // 把这一支并进「字面量」那一支的话，一个真的写坏了的花括号就再也不报了
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{a 然后 {b}", values("a", "1", "b", "2"));

            assertEquals("{a 然后 {b}", result.content());
            assertEquals(List.of("{a 然后 {b}"), result.malformed());
            assertFalse(result.clean());
        }

        @Test
        @DisplayName("空正文与 null 正文都不炸")
        void emptyAndNullContent() {
            assertEquals("", QlzgPhrasePlaceholders.substitute("", values()).content());
            assertTrue(QlzgPhrasePlaceholders.substitute("", values()).clean());
            assertEquals(List.of(), QlzgPhrasePlaceholders.parse(""));
            assertEquals(List.of(), QlzgPhrasePlaceholders.parse(null));
            assertEquals(List.of(), QlzgPhrasePlaceholders.templateSyntaxIn(null));
        }
    }

    // ==================== describe() 是界面文案 ====================

    @Nested
    @DisplayName("🔴 describe() 是给人读的一句话，三类问题分开说")
    class Describe {

        @Test
        @DisplayName("三类同时存在时按 未取到值 / 模板语法 / 结构不对 的顺序说，用中文分号隔开")
        void allThreeKindsAreReportedSeparately() {
            QlzgPhrasePlaceholders.Substitution result = QlzgPhrasePlaceholders.substitute(
                    "{a} {{b}} {c}}", values());

            assertFalse(result.clean());
            String described = result.describe();
            assertTrue(described.contains("取不到值的键 [a]"), described);
            assertTrue(described.contains("模板语法（双花括号，原样保留）[{{b}}]"), described);
            assertTrue(described.contains("花括号结构不对（原样保留）[{c}}]"), described);
            // 🔴 顺序：未取到值在前。它是评估师能自己动手补的那一类（去填标的属性），
            //    另两类要么改话术正文、要么查库，都不是当场能解决的
            assertTrue(described.indexOf("取不到值") < described.indexOf("模板语法"), described);
            assertTrue(described.indexOf("模板语法") < described.indexOf("结构不对"), described);
        }

        @Test
        @DisplayName("🔴 describe() 里不出现表情符号与 markdown 记号——它是界面文案")
        void describeHasNoEmojiOrMarkdown() {
            for (String content : List.of("{a}", "{{a}}", "{a}}", "{a 然后", "{}", "{a{b}")) {
                String described = QlzgPhrasePlaceholders.substitute(content, values("a", "1"))
                        .describe();
                assertNoRenderedMarkdown(described);
            }
            assertNoRenderedMarkdown(QlzgPhrasePlaceholders.substitute("{a}", values())
                    .describe());
        }

        /**
         * 🔴 与前端仓 {@code renderedMarkdownBan.spec.ts} 的 {@code BANNED} 同一个判据
         *
         * <p>那条守卫扫的是 vue3 源码里的字面量，<b>扫不到后端返回的字符串</b>。
         * 而 {@code describe()} 的结果会经 {@code PHRASE_PLACEHOLDER_UNRESOLVED}
         * 与渲染告警一路走到界面上，前端按纯文本渲染 ——
         * 写进去就是用户看得见的一串乱码方块与两个星号。
         */
        private void assertNoRenderedMarkdown(String text) {
            assertFalse(text.contains("🔴"), text);
            assertFalse(text.contains("⚠"), text);
            assertFalse(text.contains("**"), text);
        }
    }

}
