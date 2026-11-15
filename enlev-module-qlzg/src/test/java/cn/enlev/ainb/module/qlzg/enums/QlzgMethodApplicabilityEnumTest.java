package cn.enlev.ainb.module.qlzg.enums;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * {@link QlzgMethodApplicabilityEnum} 与<b>脚本 46</b> 的文本互为对方唯一的核对者
 *
 * <h3>🔴 这一份词汇表有两个事实源，而两边漂开的表现是「整列印 【缺值】」</h3>
 * 三个中文取值同时写在 {@code QlzgMethodApplicabilityEnum} 的 {@code label} 与
 * 脚本 46 那四个判定项的 {@code options} 数组里。库里存的是 {@code qlzg_report_field.value_str}
 * 的<b>原文</b>，而装配器（{@code QlzgReportTableAssembler#methodApplicabilityRows}）
 * 拿它去 {@link QlzgMethodApplicabilityEnum#of(String)} 查两个布尔值。
 * <p>改一边忘改另一边时：{@code of()} 认不出来返回 {@code null}，装配器<b>刻意不猜</b>
 * （兜成 {@code false} 会让纸上印「不适用」，读作「评估师判过了、判的是不适用」，
 * 而真相是没人判过 —— 这张表要归档 30 年），于是两个布尔值都是 {@code null}，
 * Builder 印 【缺值】。不报错、不告警，R55（BLOCK）拦下定稿时
 * 报错指向「缺值」而真因在品类定义。
 *
 * <h3>🔴 期望值一律抄字面量，不从枚举读 —— 否则两侧一起改就是恒绿</h3>
 * {@link #LABELS} 是交接文档 §6.8 第 2 条<b>逐字</b>给出的那三条。
 * 只断言「枚举 == 脚本」的话，把两边同时改掉（例如把「理论与客观均适用」改成「均适用」）
 * 仍然全绿，而那三个字符串是<b>要印在交付给客户的报告上</b>的 ——
 * 改它的人应该被绊一下，而不是被测试放行。
 * 这与 {@code QlzgPlatformTemplateFactoryTest} 那六个字面量计数是同一条纪律
 * （逐项断言抓「实现没照着标记做」，字面量抓「标记本身写错了」，两组都不能删）。
 *
 * <h3>🔴 解析器带正向对照，空转不算通过</h3>
 * {@link #ITEMS} 从脚本文本解析。正则一旦失配，得到的是<b>空 map</b>，
 * 而任何 {@code for (key : 字面量清单)} 的断言在空 map 上会红 —— 但
 * 「options 全等」这类断言在<b>空清单</b>上会绿。所以 {@code parsingIsNotVacuous}
 * 先钉住「8 项、4 项带 options、4 项不带」这个形状本身。
 *
 * @author 走进新时代
 * @see QlzgFactorGroupEnum 同一形状的另一份闭合词汇表（渲染器必须认识的结构角色，不是自由文本）
 * @see cn.enlev.ainb.module.qlzg.service.phrase.QlzgPhraseSeedScriptTest
 *      同类「拿脚本文本当事实源」的测试，{@link #repoRoot()} 就是它的副本
 */
class QlzgMethodApplicabilityEnumTest {

    private static final String SCRIPT_46 =
            "sql/mysql/update/2026-11-09-qlzg-46-method-applicability-report-fields.sql";

    /**
     * 🔴 抄字面量而不从枚举读，理由见类注释第二节
     */
    private static final List<String> LABELS =
            List.of("理论与客观均适用", "理论适用但客观不适用", "理论与客观均不适用");

    /**
     * 装配器派生键名时用的前缀。🔴 是 {@code QlzgReportTableAssembler.METHOD_APPLIES_PREFIX}
     * 的<b>副本</b>（那个常量是 private）：这一份拷贝的存在意义正是「两边一起改就会红」
     */
    private static final String KEY_PREFIX = "method_applies_";

    /** 脚本 46 声明的 8 个 {@code method_applies_*} 项：键 → options（STRING 项为 {@code null}） */
    private static final Map<String, List<String>> ITEMS = parseItems();

    @Test
    @DisplayName("🔴 三个 label 逐字等于核验过的那三条，且顺序就是声明顺序")
    void theThreeLabelsAreVerbatimTheOnesThatWereCheckedByHand() {
        List<String> actual = new ArrayList<>();
        for (QlzgMethodApplicabilityEnum item : QlzgMethodApplicabilityEnum.values()) {
            actual.add(item.getLabel());
        }
        assertEquals(LABELS, actual,
                "改了 label 就要同时改脚本 46 的 options 数组（以及此后每一个品类的声明）——"
                        + "这三个字符串要印在交付给客户的报告上");
    }

    @Test
    @DisplayName("🔴 脚本 46 的四个判定项各带一份 options，逐字等于枚举的三个 label")
    void everyJudgmentItemInScript46OffersExactlyThoseThreeValues() {
        for (QlzgValuationMethodEnum method : QlzgReportTableColumns.METHOD_APPLICABILITY_ORDER) {
            String key = KEY_PREFIX + method.getCode().toLowerCase(Locale.ROOT);
            List<String> options = ITEMS.get(key);
            assertNotNull(options, "脚本 46 里 " + key + " 没有 options 数组 ——"
                    + " 那一格在界面上就没有下拉，评估师只能手打，而手打的字认不出来就是 【缺值】");
            assertEquals(LABELS, options, key + " 的 options 与枚举的 label 漂开了");
        }
    }

    @Test
    @DisplayName("装配器派生出来的键名与脚本 46 声明的四个判定项一一对应")
    void theKeysTheAssemblerDerivesAreTheKeysScript46Declares() {
        Set<String> derived = new LinkedHashSet<>();
        for (QlzgValuationMethodEnum method : QlzgReportTableColumns.METHOD_APPLICABILITY_ORDER) {
            derived.add(KEY_PREFIX + method.getCode().toLowerCase(Locale.ROOT));
        }
        Set<String> declared = new LinkedHashSet<>();
        ITEMS.forEach((key, options) -> {
            if (options != null) {
                declared.add(key);
            }
        });
        // 🔴 两侧都比：只比一侧的话，「枚举改了码、脚本没跟着改」与
        //    「脚本多声明了一个方法、装配器压根不读它」两种形状会漏掉一种。
        // 🔴 比【集合】不比列表 —— 两份清单的顺序【刻意不同】，而它们各自都是对的：
        //    · 渲染顺序由 METHOD_APPLICABILITY_ORDER 唯一决定
        //      （比较法 → 收益法 → 假设开发法 → 成本法，照参照件 tech.txt:470）；
        //    · param_schema 的数组序只管报告字段工作台的【字段顺序】（纠正 28），
        //      脚本 46 按「判定 + 理由」成对排列，所以成本法那一对排在假设开发法之前。
        //    比列表会让这一条恒红，而恒红的守卫会被下一个人直接删掉（风险表 #35）。
        assertEquals(derived, declared,
                "键名由 QlzgValuationMethodEnum 的 code 机械派生（脚本 46 头部第 1 节的契约）。"
                        + "改了某个 code 的表现是那一行两格恒印 【缺值】，而 R55 的报错指向「缺值」");
        assertEquals(QlzgReportTableColumns.METHOD_APPLICABILITY_ORDER.size(), derived.size(),
                "派生清单里有重复：两个方法的 code 小写之后撞了");
    }

    @Test
    @DisplayName("🔴 of() 认得脚本给的每一个取值；认不得枚举名，也认不得 null")
    void lookupAcceptsEveryOfferedValueAndDeliberatelyRejectsTheEnumName() {
        for (String label : LABELS) {
            assertNotNull(QlzgMethodApplicabilityEnum.of(label),
                    "脚本 46 的下拉里能选到「" + label + "」，而 of() 认不出来 ——"
                            + "存进去的值装配器读不回来，那一行两格印 【缺值】");
        }
        // 🔴 of() 的 javadoc 写明「刻意不同时认枚举名」：两种拼法都收就等于有了两个事实源，
        //    而库里存的永远是中文那一种，认码的那一支永远走不到 ——
        //    一段永远走不到的分支不会报错，只会让人以为「存码也行」
        assertNull(QlzgMethodApplicabilityEnum.of("BOTH_APPLICABLE"),
                "认枚举名就是给同一件事开了第二个事实源");
        assertNull(QlzgMethodApplicabilityEnum.of(null), "还没填的那一格是 null，不是某个默认判定");
    }

    @Test
    @DisplayName("🔴「理论不适用、客观适用」这个组合在结构上写不出来")
    void theMeaninglessCombinationIsNotWritable() {
        assertEquals(3, QlzgMethodApplicabilityEnum.values().length,
                "取值个数就是合法状态的个数。加到 4 个意味着有人把「理论不适用、客观适用」"
                        + "放回来了，而那一行在纸上读作「不适用 | 适用」——"
                        + "客户当排版错、评审当结论矛盾。真要加，先改脚本 46 的 options 与本文件");

        assertPair(QlzgMethodApplicabilityEnum.BOTH_APPLICABLE, true, true);
        assertPair(QlzgMethodApplicabilityEnum.THEORY_ONLY, true, false);
        assertPair(QlzgMethodApplicabilityEnum.NEITHER_APPLICABLE, false, false);

        // 🔴 这一圈遍历管的是【将来】加的那个常量：上面六条按名字断言，
        //    新常量不在其中，而它要是「理论不适用 + 客观适用」，
        //    两个 boolean 各自都合法、组合起来没有意义
        for (QlzgMethodApplicabilityEnum item : QlzgMethodApplicabilityEnum.values()) {
            assertTrue(item.isTheoreticallyApplicable() || !item.isObjectivelyApplicable(),
                    item.name() + " 是那个无意义的组合：客观条件再好也不能让一个前提不成立的方法变得可用");
        }
    }

    @Test
    @DisplayName("⚠️ 解析器不空转：脚本 46 声明 8 项，其中恰好 4 项带 options")
    void parsingIsNotVacuous() {
        assertEquals(8, ITEMS.size(), "脚本 46 的 8 个 method_applies_* 项应当都被解析到，实际是 " + ITEMS);
        long withOptions = ITEMS.values().stream().filter(options -> options != null).count();
        assertEquals(4, withOptions, "四个判定项带 options、四个理由项是 STRING 不带 —— "
                + "数不对说明解析的块边界串了（本解析器按 JSON_OBJECT( 切块，"
                + "最后一块会一直吃到文件末尾的自检段）");
    }

    // ================================================================ 脚本文本解析

    private static void assertPair(QlzgMethodApplicabilityEnum item, boolean theoretical,
                                   boolean objective) {
        assertEquals(theoretical, item.isTheoreticallyApplicable(),
                item.name() + " 的「理论上是否适用」");
        assertEquals(objective, item.isObjectivelyApplicable(),
                item.name() + " 的「客观上是否适用」");
    }

    /**
     * 按 {@code JSON_OBJECT(} 切块，逐块取 {@code 'key'} 与 {@code JSON_ARRAY(...)}
     *
     * <p>🔴 按<b>键</b>取而不按位置取（脚本 45 的自检纪律：位置式断言只在
     * 「本脚本是最后一个词汇表脚本」时成立）。
     * <p>⚠️ 最后一块会吃到文件末尾的自检段，所以 {@link #parsingIsNotVacuous}
     * 把「4 项带 options」钉住 —— 哪天自检段里出现一个 {@code JSON_ARRAY(}，
     * 那个理由项就会莫名带上 options，而这一条会红。
     */
    private static Map<String, List<String>> parseItems() {
        String sql = read(SCRIPT_46);
        Pattern keyPattern = Pattern.compile("'key',\\s*'([^']+)'");
        Pattern optionsPattern = Pattern.compile("JSON_ARRAY\\(([^)]*)\\)");
        Map<String, List<String>> items = new LinkedHashMap<>();
        for (String chunk : sql.split("JSON_OBJECT\\(", -1)) {
            Matcher key = keyPattern.matcher(chunk);
            if (!key.find() || !key.group(1).startsWith(KEY_PREFIX)) {
                continue;
            }
            Matcher options = optionsPattern.matcher(chunk);
            items.put(key.group(1), options.find() ? splitQuoted(options.group(1)) : null);
        }
        return items;
    }

    private static List<String> splitQuoted(String body) {
        List<String> values = new ArrayList<>();
        for (String part : body.split(",")) {
            String trimmed = part.trim();
            assertTrue(trimmed.length() >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'"),
                    "脚本 46 的 options 里有一项不是单引号字面量：" + part);
            values.add(trimmed.substring(1, trimmed.length() - 1));
        }
        return values;
    }

    private static String read(String relativePath) {
        Path path = repoRoot().resolve(relativePath);
        assertTrue(Files.isRegularFile(path), "找不到 " + path);
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读 " + path + " 失败：" + e.getMessage());
        }
    }

    /**
     * 仓库根
     *
     * <p>🔴 与 {@code QlzgPhraseSeedScriptTest#repoRoot()} 是同一份实现的<b>副本</b>
     * （那份又是 {@code QlzgSeedRulePinTest} 的副本，最早来自 {@code enlev-module-infra}
     * 的 {@code MeteringAppendOnlyGuardTest}）。跨模块拿不到（那是别的测试的 private 方法），
     * 而为一个测试专用的路径探测把它塞进 {@code enlev-spring-boot-starter-test} 的 main 源码
     * 会让它进生产 jar，不划算。改了那边记得改这边。
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }
}
