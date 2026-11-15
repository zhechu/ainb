package cn.enlev.ainb.module.qlzg.service.phrase;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 平台话术种子的<b>脚本级</b>守卫 —— 查的是 {@code sql/mysql/update/} 里那<b>两份</b>增量脚本
 *
 * <h3>🔴 事实源：脚本 19（56 行）∪ 脚本 42（26 行），章节树读脚本 35（38 节）</h3>
 * 这个类原先只读脚本 19 + 脚本 06。脚本 06 是<b>已跑过、已冻结</b>的（增量脚本只能往前走），
 * 于是它那份 23 节的树<b>永远</b>是 1.0 的 —— 章节树升到 2.0 之后，
 * 「话术覆盖的章节集 == 章节树」这条断言会<b>恒绿</b>，
 * 再也不能回答「新加的 15 节有没有话术」，而那恰好是脚本 42 唯一要证明的事。
 * 一个恒绿的守卫比没有守卫更坏：下一个人会以为这件事有人看着。
 * 所以解析源改指脚本 35（{@code SECTION_COUNT} = 38），
 * 覆盖断言的左边改成两份脚本的<b>并集</b>。
 * 🔴 顺序不能反：<b>先</b>有脚本 42、<b>再</b>改这个测试 —— 只改测试会让覆盖断言立刻红
 * （56 行只覆盖 23 节）。
 *
 * <h3>🔴 本测试最要紧的一条是 {@link Placeholders#scriptedPlaceholdersEqualWhatTheJavaScannerFinds}</h3>
 * 种子脚本的每一行都同时写着 {@code content} 与 {@code placeholders} 两列，
 * 而它们是<b>两份</b>关于同一段文字的说法。写脚本 19 的时候这两列由一个 Python 生成器产出，
 * 生成器里那份 {@code scan()} 是 {@link QlzgPhrasePlaceholders} 的<b>复刻</b> ——
 * 复刻会漂移，而漂移的后果不是报错：
 * <ul>
 * <li>{@code placeholders} 多一个键 → 写路径拿它去校验 {@code field_key} 在不在品类 schema 里，
 *     一个正文里根本没有的键把整条话术判成 {@code PHRASE_PLACEHOLDER_KEY_UNKNOWN}，
 *     而评估师在正文里找不到那个键；</li>
 * <li>{@code placeholders} 少一个键 → 那份「这条话术用到了哪些字段」的清单撒谎，
 *     而 I4-d 的成文引擎按它去取数，于是正文里留下一个没被替换的 {@code {building_area}}。</li>
 * </ul>
 * 脚本第 3 节的 13 条 SQL 自检<b>做不了这件事</b>：MySQL 侧只能数左花括号的个数
 * （自检 3.5 那条不等式），它不知道 {@code {{x}}} 属于 poi-tl、不该进清单，
 * 也不知道 {@code {a}} 是结构不对、要把里面的键整个吞掉。
 * 只有把 committed 的 SQL 读回来、喂给<b>真正的 Java 扫描器</b>，才验得到两列一致。
 * 📌 脚本 42 的 26 行走的是同一条（{@link Script42#placeholdersEqualWhatTheJavaScannerFinds}），
 * 因为它是<b>手写</b>的、连那个 Python 生成器都没有。
 *
 * <h3>🔴 第二要紧的是 {@link Trigger#enumTriggerValuesComeFromTheOptionsLiteral}</h3>
 * SQL 自检 3.7 只查「{@code trigger_expr} 的键在 {@code param_schema} 里且 {@code indexed=true}」，
 * 它<b>不查值</b>。而值写错是本列最危险的失败模式 ——
 * {@link QlzgPhraseScoring} 的类注释说得很直白：{@code area_type} 的选项是
 * {@code ["BUILDING","USABLE","NET"]}，触发条件要写 {@code BUILDING} 而不是「建筑面积」，
 * 写错的表现是<b>恒不命中且不报错</b>。这条把 56 行里每一个 ENUM 键的触发值
 * 逐个对回脚本 06 声明的那个 {@code options} 字面量。
 * 📌 脚本 42 只有<b>一条</b>带触发条件（S03-2 的 {@code right_type = 出让}），
 * 由 {@link Script42#theOnlyTriggerValueComesFromTheOptionsLiteral} 单独钉。
 *
 * <h3>⚠️ 本守卫查的是【脚本】，不是【库】</h3>
 * 与 {@code QlzgSeedRulePinTest} 同一条免责：脚本跑没跑、跑的时候带没带
 * {@code --default-character-set=utf8mb4}、跑完之后有没有人手工 UPDATE 过，这里一概看不见。
 * 库里那一份的核对是脚本 19 第 3 节的 13 条与脚本 42 第 4 节的 18 条 SELECT 的活儿
 * （跑脚本时自动出结果）。
 * 两侧<b>都要在</b>：脚本守卫抓「committed 的东西本身就是错的」，
 * SQL 自检抓「库里的东西和 committed 的不一样」。
 *
 * <h3>⚠️ 解析器是<b>手写的</b>，不引 SQL 解析库</h3>
 * 为一个测试往 {@code enlev-module-qlzg} 加一个 SQL parser 依赖不划算，
 * 而手写的那份只需要认三件事：单引号字面量（含 {@code ''} 与 {@code \'} 两种转义）、
 * {@code --} 行注释、括号深度。三件事都在 {@link #stripComments} /
 * {@link #endOfString} / {@link #splitTopLevel} 里，加起来不到 80 行。
 * 🔴 每一条「集合是空的话断言就白做」的检查都配了一个<b>正向对照</b>
 * （{@link Parsing#parseIsNotVacuous}、{@link Parsing#parse42IsNotVacuous}），
 * 因为一个解析不出东西的解析器会让所有 {@code ⊆} 断言恒真 ——
 * 那种守卫比没有守卫更坏。
 *
 * @author 走进新时代
 */
public class QlzgPhraseSeedScriptTest {

    private static final String SCRIPT_19 =
            "sql/mysql/update/2026-11-02-qlzg-19-phrase-clause-ref-and-seeds.sql";
    private static final String SCRIPT_06 =
            "sql/mysql/update/2026-10-30-qlzg-06-seed-category.sql";
    private static final String SCRIPT_16 =
            "sql/mysql/update/2026-11-01-qlzg-16-category-param-schema-method-inputs.sql";
    /** 🔴 2.0 的章节树。取代脚本 06 成为 {@link #SECTION_CODES} 的事实源，见类注释 */
    private static final String SCRIPT_35 =
            "sql/mysql/update/2026-11-09-qlzg-35-category-section-schema-2.0.sql";
    /** 🔴 2.0 新增的 26 行平台话术（15 个新节点，一行对一个 field_key） */
    private static final String SCRIPT_42 =
            "sql/mysql/update/2026-11-09-qlzg-42-phrase-seeds-2.0.sql";

    /** 种子的品类。56 + 26 条全属这一个品类，见脚本 19 第 2 节与脚本 42 第 2 节 */
    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";

    private static final int SEED_COUNT = 56;
    private static final int SEED_COUNT_42 = 26;
    /** 🔴 2.0 的树：22 主干 + 9 二级 + 7 三级（脚本 35 自检 5.1 的期望值） */
    private static final int SECTION_COUNT = 38;
    /** 2.0 新加的节点数（S16 / S19 / S17 / S18 / S05A / S03-1…3 / S07-1-1…7） */
    private static final int NEW_SECTION_COUNT = 15;
    private static final int PARAM_ENTRY_COUNT_06 = 36;
    private static final int INDEXED_COUNT = 16;
    private static final int PARAM_ENTRY_COUNT_16 = 6;

    /** 🔴 带触发条件的话术条数。与脚本 19 自检 3.10 期望值一致 */
    private static final int CONDITIONAL_COUNT = 10;

    /** 🔴 脚本 42 里带触发条件的条数。与脚本 42 自检 4.16 的分布一致（只有 S03-2 那条） */
    private static final int CONDITIONAL_COUNT_42 = 1;

    private static final List<String> COLUMNS = seedColumns(SCRIPT_19);
    private static final List<Map<String, String>> ROWS = seedRows(SCRIPT_19, COLUMNS);
    /**
     * 🔴 脚本 42 的列清单是<b>20</b> 列、不含 {@code id}：那 26 行刻意<b>不写显式主键</b>
     * （脚本 42 头部「六、」：窄 DELETE + 无主键 INSERT 才是幂等的，
     * 写死 id 会让第二次部署与第一次的 id 撞车或跳号，而自检是按 id 报的）。
     * 所以两份脚本的行不能混进同一个 List —— 列数不同，
     * 而 {@link #intOf} 一类取值方法都按列名走，混了会在 {@code id} 上炸。
     */
    private static final List<String> COLUMNS_42 = seedColumns(SCRIPT_42);
    private static final List<Map<String, String>> ROWS_42 = seedRows(SCRIPT_42, COLUMNS_42);
    private static final List<ParamEntry> PARAMS_06 = paramEntries(SCRIPT_06,
            "-- ④ 参数 schema", "-- ⑤ 案例库类型");
    private static final List<ParamEntry> PARAMS_16 = paramEntries(SCRIPT_16, null, null);
    private static final List<String> SECTION_CODES = sectionCodes();

    // ==================== 解析器本身 ====================

    @Nested
    @DisplayName("⚠️ 解析器不空转：每一条子集断言都要有正向对照")
    class Parsing {

        @Test
        @DisplayName("🔴 56 行、21 列，列名是从 INSERT 的列清单里读的、不是硬编码的下标")
        void parseIsNotVacuous() {
            assertEquals(SEED_COUNT, ROWS.size(),
                    "脚本 19 第 2 节应当有 " + SEED_COUNT + " 行种子；解析出 " + ROWS.size()
                            + " 行说明元组切分器坏了，而它一坏，下面所有断言都会因为「集合是空的」而恒真");
            assertEquals(21, COLUMNS.size(), "列清单应当是 21 列，实际读到 " + COLUMNS);
            for (Map<String, String> row : ROWS) {
                assertEquals(COLUMNS.size(), row.size(),
                        "第 " + row.get("id") + " 行的字段数与列清单对不上，"
                                + "说明这一行的某个字段里有一个没被引号包住的逗号");
            }
        }

        @Test
        @DisplayName("列名按 INSERT 的列清单映射——把列顺序改了，本测试仍然查得对")
        void columnsAreMappedByName() {
            assertEquals(List.of("id", "phrase_name", "category_code", "section_code", "content",
                    "placeholders", "trigger_expr", "clause_ref", "score_base", "review_status",
                    "reviewed_by", "reviewed_at", "org_id", "usage_count", "source",
                    "creator", "create_time", "updater", "update_time", "deleted", "tenant_id"),
                    COLUMNS,
                    "🔴 这一条不是要把列顺序钉死，是要证明映射真的按名字走："
                            + "下面所有断言都用列名取值，所以有人重排列顺序时它们照旧有效，"
                            + "而这条会红一次、提醒他把新列也加进断言");
        }

        @Test
        @DisplayName("🔴 脚本 42 解析出 26 行、20 列——比脚本 19 少一列 id（刻意不写显式主键）")
        void parse42IsNotVacuous() {
            assertEquals(SEED_COUNT_42, ROWS_42.size(),
                    "脚本 42 第 2 节应当有 " + SEED_COUNT_42 + " 行种子；解析出 " + ROWS_42.size()
                            + " 行说明元组切分器坏了。🔴 这份脚本的 VALUES 之间夹着"
                            + "`-- ==== S16 致估价委托人函 (1) ====` 这种【带括号】的分隔注释，"
                            + "不去注释的话括号深度会被它带偏 —— 表现可能是切出来的元组数变少、"
                            + "而某处恰好配平、于是断言恒真");
            assertEquals(20, COLUMNS_42.size(),
                    "脚本 42 的列清单应当是 20 列（不含 id），实际读到 " + COLUMNS_42);
            assertEquals(COLUMNS.stream().filter(c -> !"id".equals(c)).toList(), COLUMNS_42,
                    "🔴 两份脚本的列清单应当【只差一个 id】。差得更多说明有人往其中一份加了列"
                            + "而没加进另一份 —— 那份新列的出厂值于是只在一侧被查");
            for (Map<String, String> row : ROWS_42) {
                assertEquals(COLUMNS_42.size(), row.size(),
                        "「" + row.get("phrase_name") + "」的字段数与列清单对不上，"
                                + "说明这一行的某个字段里有一个没被引号包住的逗号");
            }
        }

        @Test
        @DisplayName("脚本 06 的 param_schema 解析出 36 项、其中 16 项 indexed=true")
        void paramSchemaParseIsNotVacuous() {
            assertEquals(PARAM_ENTRY_COUNT_06, PARAMS_06.size(),
                    "脚本 06 的 param_schema 应当解析出 " + PARAM_ENTRY_COUNT_06 + " 项；"
                            + "少了说明区块定位（'-- ④ 参数 schema' … '-- ⑤ 案例库类型'）跟着脚本改动失效了，"
                            + "而那时「触发键 ⊆ indexed 键」会因为右边是空集而恒真");
            assertEquals(INDEXED_COUNT, PARAMS_06.stream().filter(ParamEntry::indexed).count(),
                    "indexed=true 的键应当是 " + INDEXED_COUNT + " 个，"
                            + "这个数与脚本 06 自检、脚本 16 自检 2 里写的期望值一致");
        }

        @Test
        @DisplayName("脚本 16 补的 6 项一律 indexed=false——合法触发键仍然只来自脚本 06")
        void script16AddsNothingToTheIndexedSet() {
            assertEquals(PARAM_ENTRY_COUNT_16, PARAMS_16.size(),
                    "脚本 16 应当解析出 " + PARAM_ENTRY_COUNT_16 + " 项");
            assertEquals(0, PARAMS_16.stream().filter(ParamEntry::indexed).count(),
                    "🔴 脚本 16 的六项是四个测算方法的独有输入，一律 indexed=false"
                            + "（那个脚本自己的「处置 2」写明）。"
                            + "有人在那儿把某一项改成 true，合法触发键就变 17 个，"
                            + "而写路径的校验词表是运行时读库的、本测试读的是脚本 —— 两侧会分家");
        }

        @Test
        @DisplayName("🔴 章节树读【脚本 35】，解析出 38 个 code：1.0 的 23 个 + 2.0 新加的 15 个")
        void sectionCodeParseIsNotVacuous() {
            assertEquals(SECTION_COUNT, SECTION_CODES.size(),
                    "脚本 35 的 section_schema 应当有 " + SECTION_COUNT + " 个章节码"
                            + "（脚本 35 自检 5.1 的期望值：22 主干 / 9 二级 / 7 三级）；"
                            + "少了说明区块定位（'-- 4.1 section_schema 整列替换' … "
                            + "'-- 4.2 INSERT 三条准则行'）跟着脚本改动失效了，"
                            + "而那时「section_code ∈ 章节树」会因为右边是空集而恒假"
                            + "（这一条失效会红，不会静默，但仍要查出真正的原因）");
            assertTrue(SECTION_CODES.containsAll(
                            List.of("S01", "S07-1", "S07-5", "S07A", "S07B", "S08-1", "S15")),
                    "1.0 就有的章节码（主干 + 分支）一个都不能少，实际读到 " + SECTION_CODES);
            assertTrue(SECTION_CODES.containsAll(List.of(
                            "S16", "S19", "S17", "S18", "S05A",
                            "S03-1", "S03-2", "S03-3",
                            "S07-1-1", "S07-1-2", "S07-1-3", "S07-1-4",
                            "S07-1-5", "S07-1-6", "S07-1-7")),
                    "🔴 2.0 新加的 15 个码一个都不能少。这一条是「解析源真的换成了脚本 35」"
                            + "的正向对照：还指着脚本 06 的话上面那条 38 会先红，"
                            + "而【这一条】红说明区块定位取到了一段不完整的新树");
        }
    }

    // ==================== 56 行的出厂值 ====================

    @Nested
    @DisplayName("🔴 出厂值：56 条一律 DRAFT / MANUAL / 平台行 / 零使用")
    class FactoryValues {

        @Test
        @DisplayName("编号正好是 1..56，且与出现顺序一致")
        void idsAreExactlyOneToFiftySixInOrder() {
            for (int i = 0; i < ROWS.size(); i++) {
                assertEquals(i + 1, intOf(row(i), "id"),
                        "🔴 种子的编号是【显式写死】的，不是自增："
                                + "脚本第 2 节先 DELETE tenant_id = 0 再 INSERT，"
                                + "重跑之后自增值会一路涨上去，于是同一批种子在两次部署里编号不同，"
                                + "而 clause_ref 与章节归属的自检都是按编号报的");
            }
        }

        @Test
        @DisplayName("六列出厂值一律是脚本头部承诺的那个")
        void sixFactoryColumns() {
            for (Map<String, String> row : ROWS) {
                String at = at(row);
                assertEquals(0, intOf(row, "score_base"), at + "score_base 应当是 0");
                assertEquals(0, intOf(row, "usage_count"), at + "usage_count 应当是 0");
                assertEquals("DRAFT", str(row, "review_status"),
                        at + "🔴 review_status 必须是 DRAFT。灌 APPROVED 就等于伪造一条审核留痕："
                                + "markReviewed 在结构上要求 reviewed_by 与 reviewed_at，"
                                + "而这两个值只能是「那位真读完这段话术的持证顾问」与「他读完的那天」，"
                                + "编一个进去之后，质询现场问「这段免责声明是谁批的」，库里会给出一个假答案");
                assertTrue(isNull(row, "reviewed_by"), at + "reviewed_by 应当是 NULL");
                assertTrue(isNull(row, "reviewed_at"), at + "reviewed_at 应当是 NULL");
                assertTrue(isNull(row, "org_id"),
                        at + "org_id 应当是 NULL：平台行不属于任何机构，"
                                + "而打分公式的「本机构 +5」靠 org_id 与当前租户比对，"
                                + "写一个 0 进去会让它对 tenant_id = 0 的那个不存在的租户恒成立");
                assertEquals("MANUAL", str(row, "source"),
                        at + "source 应当是 MANUAL：这 56 条是人写的起草稿，"
                                + "不是 AI 生成后沉淀的（后者是 FROM_AI_EDITED，打分公式给它 +2）");
                assertEquals(0, intOf(row, "tenant_id"),
                        at + "tenant_id 应当是 0（平台行）。租户拦截器就是靠这一列"
                                + "让机构改不动也审不动平台行，保留的路径是 copyToOrg");
                assertEquals("b'0'", raw(row, "deleted"), at + "deleted 应当是 b'0'");
                assertEquals("1", str(row, "creator"), at + "creator 应当是 '1'");
                assertEquals("1", str(row, "updater"), at + "updater 应当是 '1'");
                assertEquals("NOW()", raw(row, "create_time"), at + "create_time 应当是 NOW()");
                assertEquals("NOW()", raw(row, "update_time"), at + "update_time 应当是 NOW()");
                assertEquals(CATEGORY, str(row, "category_code"), at + "品类码不对");
            }
        }

        @Test
        @DisplayName("clause_ref 一律非空，且是「准则号 + 条款号」那个房子格式")
        void clauseRefIsNeverBlank() {
            for (Map<String, String> row : ROWS) {
                String ref = str(row, "clause_ref");
                assertNotNull(ref, at(row) + "clause_ref 不应当是 NULL");
                assertFalse(ref.isBlank(), at(row) + "clause_ref 不应当是空串");
                assertTrue(ref.contains("〔") || ref.contains("GB/T") || ref.contains("资产评估法"),
                        at(row) + "clause_ref「" + ref + "」应当带着准则的来源（中评协〔2018〕35号 / "
                                + "GB/T 50291 / 资产评估法 / 财资〔2017〕43号），"
                                + "只写一个「第十四条」的话，读的人不知道是哪个文件的第十四条");
            }
        }

        @Test
        @DisplayName("section_code 全部落在脚本 35 声明的章节树里")
        void sectionCodesExistInTheTree() {
            for (Map<String, String> row : ROWS) {
                String code = str(row, "section_code");
                assertTrue(SECTION_CODES.contains(code),
                        at(row) + "section_code「" + code + "」不在脚本 35 的章节树 " + SECTION_CODES
                                + " 里。后果不是报错：候选列表按 section_code 召回，"
                                + "而作业台传的是光标所在的那一节 —— 一个不在树里的码永远不会被传到，"
                                + "于是这条话术对谁都不可见，而它在话术库管理页里看得见、看着是好的");
            }
        }

        @Test
        @DisplayName("🔴 38 个章节一个不落：脚本 19 的 56 行 ∪ 脚本 42 的 26 行正好铺满整棵树")
        void distributionCoversTheReport() {
            Map<String, Integer> bySection = new LinkedHashMap<>();
            for (Map<String, String> row : ROWS) {
                bySection.merge(str(row, "section_code"), 1, Integer::sum);
            }
            Set<String> fromScript19 = Set.copyOf(bySection.keySet());
            for (Map<String, String> row : ROWS_42) {
                bySection.merge(str(row, "section_code"), 1, Integer::sum);
            }
            assertEquals(Set.copyOf(SECTION_CODES), bySection.keySet(),
                    "🔴 两份脚本合起来应当把脚本 35 那棵 38 节的树【铺满】。少一节的后果不是报错："
                            + "作业台右栏在那一节恒为空，而「空」与「机构没配话术」在界面上长得一模一样，"
                            + "评估师只会以为这个功能没做完。多一节（一个不在树里的码）更坏，"
                            + "见 sectionCodesExistInTheTree。\n"
                            + "  脚本 19 覆盖的 " + fromScript19.size() + " 节：" + fromScript19 + "\n"
                            + "  脚本 42 覆盖的 " + (bySection.size() - fromScript19.size())
                            + " 节（应当正好是 2.0 新加的 15 节）");
            for (Map.Entry<String, Integer> entry : bySection.entrySet()) {
                assertTrue(entry.getValue() >= 1, entry.getKey() + " 一条都没有");
            }
            assertEquals(SECTION_COUNT - fromScript19.size(), NEW_SECTION_COUNT,
                    "🔴 两份脚本的覆盖面【不许重叠也不许留缝】：脚本 19 覆盖 1.0 的 23 节，"
                            + "脚本 42 覆盖 2.0 新加的 15 节。这一条钉住「15」—— "
                            + "有人往脚本 42 里给一个【老】节点加话术，这里会红，"
                            + "而那正是需要停下来想一想的动作：老节点已经有脚本 19 的话术了，"
                            + "再加一条同分的，候选面板上会出现两条几乎一样的，"
                            + "评估师看不出该选哪条（selectCandidateList 按 score_base DESC, id ASC 排，"
                            + "同分的新行排在旧行后面）。确需加深就另出脚本、并在脚本头部写明理由");
        }
    }

    // ==================== 占位符 ====================

    @Nested
    @DisplayName("🔴 placeholders 列必须由【真正的 Java 扫描器】从 content 重算出来")
    class Placeholders {

        @Test
        @DisplayName("56 行的 placeholders 逐行等于 QlzgPhrasePlaceholders.parse(content)")
        void scriptedPlaceholdersEqualWhatTheJavaScannerFinds() {
            int total = 0;
            for (Map<String, String> row : ROWS) {
                String content = str(row, "content");
                List<String> scripted = jsonArray(row.get("placeholders"));
                List<String> rescanned = QlzgPhrasePlaceholders.parse(content);
                assertEquals(rescanned, scripted,
                        at(row) + "placeholders 列与 Java 扫描器从正文里解析出的不一致。\n"
                                + "  正文：" + content + "\n"
                                + "  脚本写的：" + scripted + "\n"
                                + "  扫描器解析的：" + rescanned + "\n"
                                + "🔴 生成这批种子的是一个 Python 生成器，它里面那份 scan() 是"
                                + "QlzgPhrasePlaceholders 的复刻 —— 复刻会漂移，"
                                + "而漂移不报错：多一个键会让写路径把整条话术判成"
                                + "「占位符键不在品类 schema 里」（评估师在正文里找不到那个键），"
                                + "少一个键会让成文引擎漏取一个值、正文里留下一个没被替换的 {field_key}");
                total += scripted.size();
            }
            assertTrue(total > 0,
                    "56 条种子一个占位符都没有 —— 那说明解析器把 content 列读成了空串，"
                            + "而不是这批种子真的没有占位符");
        }

        @Test
        @DisplayName("正文里没有 {{ }} —— 模板语法属于 poi-tl，话术正文里出现它就是从模板复制来的残留")
        void noTemplateSyntaxInAnySeed() {
            for (Map<String, String> row : ROWS) {
                String content = str(row, "content");
                assertFalse(content.contains("{{") || content.contains("}}"),
                        at(row) + "正文里有双花括号：" + content);
                assertEquals(List.of(), QlzgPhrasePlaceholders.templateSyntaxIn(content),
                        at(row) + "templateSyntaxIn 报出了模板语法");
            }
        }

        @Test
        @DisplayName("placeholders 里没有重复键，也没有空白键")
        void placeholdersAreDistinctAndNonBlank() {
            for (Map<String, String> row : ROWS) {
                List<String> scripted = jsonArray(row.get("placeholders"));
                assertEquals(scripted.size(), new LinkedHashSet<>(scripted).size(),
                        at(row) + "placeholders 有重复键：" + scripted
                                + "。parse() 是去重的，所以出现重复只能是人手工改过这一列");
                for (String key : scripted) {
                    assertFalse(key.isBlank(), at(row) + "placeholders 里有空白键");
                    assertFalse(key.contains("{") || key.contains("}"),
                            at(row) + "placeholders 里的键「" + key + "」带着花括号，"
                                    + "说明扫描器把定界符一起吃进去了");
                }
            }
        }

        @Test
        @DisplayName("正文里的每一个单花括号占位符都出现在 placeholders 列里（反向也查一次）")
        void contentAndColumnAgreeInBothDirections() {
            for (Map<String, String> row : ROWS) {
                String content = str(row, "content");
                List<String> scripted = jsonArray(row.get("placeholders"));
                Matcher m = Pattern.compile("\\{([^{}]*)}").matcher(content);
                Set<String> inContent = new LinkedHashSet<>();
                while (m.find()) {
                    String key = m.group(1);
                    if (!key.isBlank()) {
                        inContent.add(key);
                    }
                }
                assertEquals(inContent, new LinkedHashSet<>(scripted),
                        at(row) + "正文里的键集合与 placeholders 列的键集合不同（这一条查集合、"
                                + "上一条查顺序，两条都在是因为顺序有语义而集合差异更容易读）");
            }
        }
    }

    // ==================== trigger_expr ====================

    @Nested
    @DisplayName("🔴 trigger_expr：键只能取 indexed=true 的那 16 个，ENUM 的值只能取 options 字面量")
    class Trigger {

        @Test
        @DisplayName("无条件的那 46 条写的是 JSON_OBJECT() 而不是 NULL")
        void unconditionalIsAnEmptyObjectNotNull() {
            int unconditional = 0;
            for (Map<String, String> row : ROWS) {
                Map<String, String> trigger = jsonObject(row.get("trigger_expr"));
                if (!trigger.isEmpty()) {
                    continue;
                }
                unconditional++;
                String rawText = raw(row, "trigger_expr").trim();
                assertEquals("JSON_OBJECT()", rawText,
                        at(row) + "「无条件」写成了 " + rawText + "。"
                                + "🔴 本仓的口径是「清空 = 空容器」，不是 NULL："
                                + "库里同时存在 NULL 与 {} 两种「无条件」的话，"
                                + "读的人要判两次，而漏判一次的后果是 NullPointerException"
                                + "（QlzgPhraseScoring 的 match() 收的是 Map，"
                                + "它判了 null，但 DO 上那一列被 JacksonTypeHandler 读成 null 之后"
                                + "任何直接 .size() 的地方都会炸）");
            }
            assertEquals(SEED_COUNT - CONDITIONAL_COUNT, unconditional,
                    "无条件的话术应当是 " + (SEED_COUNT - CONDITIONAL_COUNT) + " 条");
        }

        @Test
        @DisplayName("带触发条件的正好 10 条，且没有一条带两个以上的条件")
        void tenConditionalAndNoneMultiCondition() {
            int conditional = 0;
            for (Map<String, String> row : ROWS) {
                Map<String, String> trigger = jsonObject(row.get("trigger_expr"));
                if (trigger.isEmpty()) {
                    continue;
                }
                conditional++;
                assertEquals(1, trigger.size(),
                        at(row) + "带了 " + trigger.size() + " 个触发条件：" + trigger.keySet()
                                + "。🔴 打分是【全命中才加分】，两个条件意味着"
                                + "只满足其中一个的话术一分不加、排在无条件话术后面 —— "
                                + "那是对的，但种子阶段不该这么配：一条讲「划拨 + 住宅」的话术"
                                + "在一份出让土地的住宅报告里恒不出现，而它的正文只讲划拨，"
                                + "配一个条件就够了，多出来的那个条件只是让它更难被召回");
            }
            assertEquals(CONDITIONAL_COUNT, conditional,
                    "带触发条件的应当是 " + CONDITIONAL_COUNT + " 条，与脚本 19 自检 3.10 的期望值一致");
        }

        @Test
        @DisplayName("触发键一律是 param_schema 里 indexed=true 的那 16 个之一")
        void triggerKeysAreIndexedParamKeys() {
            Set<String> indexed = indexedKeys();
            assertEquals(INDEXED_COUNT, indexed.size(), "正向对照：合法键应当是 " + INDEXED_COUNT + " 个");
            for (Map<String, String> row : ROWS) {
                for (String key : jsonObject(row.get("trigger_expr")).keySet()) {
                    assertTrue(indexed.contains(key),
                            at(row) + "触发键「" + key + "」不在 param_schema 的 indexed=true 集合里。\n"
                                    + "  合法键（" + indexed.size() + " 个）：" + indexed + "\n"
                                    + "🔴 写错的后果是【恒不命中且不报错】：打分器逐键比对，"
                                    + "比不上的键进 missed、整条话术 triggered=false、一分不加，"
                                    + "于是它在候选面板上恒排在无条件话术后面 —— "
                                    + "而配置它的人看到的是「配好了」。"
                                    + "脚本 05 给这一列的列注释举的例子正是这么一个键（purpose，"
                                    + "它压根不在 param_schema 里），脚本 19 第 1.2 节已把注释改过来");
                }
            }
        }

        @Test
        @DisplayName("🔴 ENUM 型触发键的值一律取自脚本 06 声明的 options 字面量——SQL 自检查不到这一条")
        void enumTriggerValuesComeFromTheOptionsLiteral() {
            for (ParamEntry entry : PARAMS_06) {
                assertFalse(entry.indexed() && !entry.options().isEmpty()
                                && !"ENUM".equals(entry.type()),
                        "键「" + entry.key() + "」声明了 options 却不是 ENUM 型（type = "
                                + entry.type() + "）。options 只对 ENUM 有意义，"
                                + "写路径按 ENUM 校验值域，所以一个 DECIMAL 带着 options "
                                + "等于声明了一个没有人会去查的值域");
            }
            Map<String, List<String>> options = enumOptions();
            assertEquals(Set.of("area_type", "right_type", "usage", "orientation", "decoration"),
                    options.keySet(),
                    "indexed=true 且是 ENUM 型的应当正好是这 5 个键。"
                            + "🔴 这一条同时是「值取自 options」那条的正向对照："
                            + "集合空了的话，下面那个循环一个值都不会查，而断言恒真");

            int checked = 0;
            for (Map<String, String> row : ROWS) {
                for (Map.Entry<String, String> condition : jsonObject(row.get("trigger_expr")).entrySet()) {
                    List<String> allowed = options.get(condition.getKey());
                    if (allowed == null) {
                        continue;
                    }
                    checked++;
                    String value = unquote(condition.getValue());
                    assertTrue(allowed.contains(value),
                            at(row) + "触发条件 " + condition.getKey() + " = 「" + value + "」不在 "
                                    + "param_schema 声明的选项 " + allowed + " 里。\n"
                                    + "🔴 这一类错的表现同样是【恒不命中且不报错】，"
                                    + "而它比键写错更容易犯：area_type 的选项是 BUILDING / USABLE / NET，"
                                    + "配置的人很自然会写「建筑面积」；right_type 的选项本身就是中文，"
                                    + "写「划拨土地」与写「划拨」在界面上看着一样合理。"
                                    + "SQL 自检 3.7 只查键、不查值，所以这一条只能在这里查");
                }
            }
            assertEquals(CONDITIONAL_COUNT, checked,
                    "🔴 这一条是上一条的正向对照，也是它自己的一条事实：56 条种子里"
                            + "带触发条件的正好 " + CONDITIONAL_COUNT + " 条，而这 " + CONDITIONAL_COUNT
                            + " 条的键【全部】是 ENUM 型（right_type ×4、usage ×3、area_type ×2、"
                            + "decoration ×1）。所以「值取自 options」这条对每一条带条件的话术都真的跑了 —— "
                            + "少了说明上面那条键检查已经把某个键判成非法（那它会先红），"
                            + "或者解析器把 trigger_expr 读空了（那 tenConditionalAndNoneMultiCondition 会先红）");
        }

        @Test
        @DisplayName("触发键不是占位符键的子集，两列是两件不同的事")
        void triggerKeysAndPlaceholderKeysAreIndependent() {
            // 🔴 这一条不是要断言什么规则，是要钉住一个容易被误当成 bug 的事实：
            //    第 8 条「划拨土地使用权限制」的正文里一个占位符都没有（placeholders = []），
            //    却带着 right_type = 划拨 这个触发条件。看着像漏配，其实是对的 ——
            //    那段话讲的是划拨地本身的限制，不需要填任何标的值，
            //    而它只在标的真的是划拨时才该被推荐。
            Map<String, String> row = rowById(8);
            assertEquals(List.of(), jsonArray(row.get("placeholders")),
                    "第 8 条不应当有占位符");
            assertEquals(Map.of("right_type", "'划拨'"), jsonObject(row.get("trigger_expr")),
                    "第 8 条应当带 right_type = 划拨 这一个触发条件");
        }
    }

    // ==================== 脚本 42 的 26 行（2.0 新加的 15 节） ====================

    /**
     * 🔴 与上面两个 {@code @Nested} 是<b>同一套保证</b>，只是换一份脚本再走一遍。
     *
     * <p>刻意不为了「省代码」把 56 行与 26 行合成一个 List：两份脚本的列清单差一个 {@code id}
     * （脚本 42 不写显式主键，见 {@link Parsing#parse42IsNotVacuous}），
     * 合并就得给 26 行造一个假 id，而 {@link #at} 与所有断言消息都按 id 报 ——
     * 一个假 id 会让红的地方指不到真正的那一行。
     * 重复这几条断言的成本是几十行，收益是「哪一份脚本错了」在消息里直接可读。
     */
    @Nested
    @DisplayName("🔴 脚本 42：26 条新平台行，出厂值与占位符纪律和脚本 19 完全一致")
    class Script42 {

        @Test
        @DisplayName("出厂值一律是脚本 42 头部「六、」承诺的那个（DRAFT / MANUAL / 平台行 / 零使用）")
        void factoryValues() {
            for (Map<String, String> row : ROWS_42) {
                String at = at42(row);
                assertEquals(0, intOf(row, "score_base"), at + "score_base 应当是 0");
                assertEquals(0, intOf(row, "usage_count"), at + "usage_count 应当是 0");
                assertEquals("DRAFT", str(row, "review_status"),
                        at + "🔴 review_status 必须是 DRAFT。平台行【本来就该】一直是 DRAFT："
                                + "reviewPhrase 对 tenant_id = 0 的行抛 PHRASE_PLATFORM_REVIEW_FORBIDDEN，"
                                + "而 §11.6.3 要求由【机构自己的】技术负责人审定 —— 平台行没有这个人。"
                                + "灌 APPROVED 等于伪造一条审核留痕，且脚本里能填的 reviewed_by "
                                + "只有超管 1 或一个不存在的 id，档案于是读作「系统自己审了自己」。"
                                + "正解是脚本 42 §3 那条 copyToOrg 形状的机构副本");
                assertTrue(isNull(row, "reviewed_by"), at + "reviewed_by 应当是 NULL");
                assertTrue(isNull(row, "reviewed_at"), at + "reviewed_at 应当是 NULL");
                assertTrue(isNull(row, "org_id"),
                        at + "org_id 应当是 NULL：平台行不属于任何机构，"
                                + "而打分公式的「本机构 +5」靠 org_id 与当前租户比对");
                assertEquals("MANUAL", str(row, "source"), at + "source 应当是 MANUAL");
                assertEquals(0, intOf(row, "tenant_id"),
                        at + "tenant_id 应当是 0（平台行）。租户拦截器就是靠这一列"
                                + "让机构改不动也审不动平台行，保留的路径是 copyToOrg");
                assertEquals("b'0'", raw(row, "deleted"), at + "deleted 应当是 b'0'");
                assertEquals("1", str(row, "creator"), at + "creator 应当是 '1'");
                assertEquals("1", str(row, "updater"), at + "updater 应当是 '1'");
                assertEquals("NOW()", raw(row, "create_time"), at + "create_time 应当是 NOW()");
                assertEquals("NOW()", raw(row, "update_time"), at + "update_time 应当是 NOW()");
                assertEquals(CATEGORY, str(row, "category_code"), at + "品类码不对");
            }
        }

        @Test
        @DisplayName("clause_ref 一律非空，且带得出处的房子格式（脚本 42 自检 4.4）")
        void clauseRefIsNeverBlank() {
            for (Map<String, String> row : ROWS_42) {
                String ref = str(row, "clause_ref");
                assertFalse(ref.isBlank(), at42(row) + "clause_ref 不应当是空串");
                assertTrue(ref.length() <= 64,
                        at42(row) + "clause_ref「" + ref + "」超过列宽 64，"
                                + "而 STRICT_TRANS_TABLES 下那不是截断、是 ERROR 1406");
                assertTrue(ref.contains("〔") || ref.contains("GB/T") || ref.contains("资产评估法"),
                        at42(row) + "clause_ref「" + ref + "」应当带着准则的来源");
            }
        }

        @Test
        @DisplayName("🔴 26 行的 placeholders 逐行等于 QlzgPhrasePlaceholders.parse(content)")
        void placeholdersEqualWhatTheJavaScannerFinds() {
            int total = 0;
            for (Map<String, String> row : ROWS_42) {
                String content = str(row, "content");
                List<String> scripted = jsonArray(row.get("placeholders"));
                List<String> rescanned = QlzgPhrasePlaceholders.parse(content);
                assertEquals(rescanned, scripted,
                        at42(row) + "placeholders 列与 Java 扫描器从正文里解析出的不一致。\n"
                                + "  脚本写的：" + scripted + "\n"
                                + "  扫描器解析的：" + rescanned + "\n"
                                + "🔴 脚本 42 是【手写】的，连脚本 19 那个 Python 生成器都没有，"
                                + "所以这一条比它在脚本 19 那一侧更要紧。"
                                + "漂移不报错：多一个键会让写路径把整条话术判成"
                                + "「占位符键不在品类 schema 里」，少一个键会让成文引擎漏取一个值、"
                                + "正文里留下一个没被替换的 {field_key}");
                total += scripted.size();
            }
            assertEquals(15, total,
                    "🔴 26 行里带占位符的只有 4 行、合计 15 个键（S16 九个 + S03-1/2/3 各两个）。"
                            + "这个数是「解析器没把 content 读空」的正向对照 —— "
                            + "读空了的话 rescanned 恒为空、而 scripted 也恒为空，"
                            + "上面那条逐行断言会【恒真】");
        }

        @Test
        @DisplayName("正文里没有 {{ }} —— 模板语法属于 poi-tl（脚本 42 自检 4.5）")
        void noTemplateSyntaxInAnySeed() {
            for (Map<String, String> row : ROWS_42) {
                String content = str(row, "content");
                assertFalse(content.contains("{{") || content.contains("}}"),
                        at42(row) + "正文里有双花括号。validateContent 会判 "
                                + "PHRASE_CONTENT_TEMPLATE_SYNTAX，脚本压根跑不进库");
                assertEquals(List.of(), QlzgPhrasePlaceholders.templateSyntaxIn(content),
                        at42(row) + "templateSyntaxIn 报出了模板语法");
            }
        }

        @Test
        @DisplayName("正文里的键集合与 placeholders 列一致，且没有重复键、空白键")
        void contentAndColumnAgreeInBothDirections() {
            for (Map<String, String> row : ROWS_42) {
                String content = str(row, "content");
                List<String> scripted = jsonArray(row.get("placeholders"));
                assertEquals(scripted.size(), new LinkedHashSet<>(scripted).size(),
                        at42(row) + "placeholders 有重复键：" + scripted);
                Matcher m = Pattern.compile("\\{([^{}]*)}").matcher(content);
                Set<String> inContent = new LinkedHashSet<>();
                while (m.find()) {
                    String key = m.group(1);
                    assertFalse(key.isBlank(), at42(row) + "正文里有一个空的 {}");
                    inContent.add(key);
                }
                assertEquals(inContent, new LinkedHashSet<>(scripted),
                        at42(row) + "正文里的键集合与 placeholders 列的键集合不同");
            }
        }

        @Test
        @DisplayName("🔴 只有 1 条带触发条件，且它的值取自 param_schema 的 options 字面量")
        void theOnlyTriggerValueComesFromTheOptionsLiteral() {
            Map<String, List<String>> options = enumOptions();
            int conditional = 0;
            int checked = 0;
            for (Map<String, String> row : ROWS_42) {
                Map<String, String> trigger = jsonObject(row.get("trigger_expr"));
                if (trigger.isEmpty()) {
                    assertEquals("JSON_OBJECT()", raw(row, "trigger_expr").trim(),
                            at42(row) + "「无条件」应当写 JSON_OBJECT() 而不是 NULL："
                                    + "本仓的口径是「清空 = 空容器」，库里同时存在 NULL 与 {} 两种"
                                    + "「无条件」的话，漏判一次的后果是 NullPointerException");
                    continue;
                }
                conditional++;
                assertEquals(1, trigger.size(),
                        at42(row) + "带了 " + trigger.size() + " 个触发条件。打分是【全命中才加分】，"
                                + "种子阶段不该配两个");
                for (Map.Entry<String, String> condition : trigger.entrySet()) {
                    assertTrue(indexedKeys().contains(condition.getKey()),
                            at42(row) + "触发键「" + condition.getKey() + "」不在 param_schema 的 "
                                    + "indexed=true 集合里。写错的后果是【恒不命中且不报错】");
                    List<String> allowed = options.get(condition.getKey());
                    assertNotNull(allowed,
                            at42(row) + "触发键「" + condition.getKey() + "」不是 ENUM 型，"
                                    + "于是它的值无从校验。种子阶段一律用 ENUM 键作触发条件 —— "
                                    + "非 ENUM 键的值域没有声明处，写错了没有任何地方能发现");
                    checked++;
                    String value = unquote(condition.getValue());
                    assertTrue(allowed.contains(value),
                            at42(row) + "触发条件 " + condition.getKey() + " = 「" + value
                                    + "」不在声明的选项 " + allowed + " 里。"
                                    + "表现同样是【恒不命中且不报错】");
                    assertEquals("出让", value,
                            "🔴 这一条把「用了哪个值」也钉住：脚本 42 刻意只用了 "
                                    + "right_type = 出让 这一个条件，取值逐字抄自脚本 19 已验证的 "
                                    + "id 42。有人换成另一个值之前应当先确认那个值在 options 里、"
                                    + "并且想清楚它会不会让某类住宅报告恒拿不到 S03-2 的话术");
                }
            }
            assertEquals(CONDITIONAL_COUNT_42, conditional,
                    "带触发条件的应当是 " + CONDITIONAL_COUNT_42 + " 条（脚本 42 自检 4.16 的分布）");
            assertEquals(CONDITIONAL_COUNT_42, checked,
                    "🔴 正向对照：那 " + CONDITIONAL_COUNT_42 + " 条的键确实是 ENUM 型、"
                            + "确实被逐个查过值。为 0 说明解析器把 trigger_expr 读空了，"
                            + "而那时上面所有断言都恒真");
        }

        @Test
        @DisplayName("🔴 26 行正好铺满 2.0 新加的 15 节，一节都不碰 1.0 的老节点")
        void coversExactlyTheFifteenNewSections() {
            Set<String> covered = new LinkedHashSet<>();
            for (Map<String, String> row : ROWS_42) {
                String code = str(row, "section_code");
                assertTrue(SECTION_CODES.contains(code),
                        at42(row) + "section_code「" + code + "」不在脚本 35 的章节树里。"
                                + "后果不是报错：候选列表按 section_code 召回，"
                                + "而作业台传的是光标所在的那一节 —— 一个不在树里的码永远不会被传到，"
                                + "于是这条话术对谁都不可见，而它在话术库管理页里看得见、看着是好的");
                covered.add(code);
            }
            assertEquals(Set.of("S16", "S19", "S17", "S18", "S05A",
                            "S03-1", "S03-2", "S03-3",
                            "S07-1-1", "S07-1-2", "S07-1-3", "S07-1-4",
                            "S07-1-5", "S07-1-6", "S07-1-7"),
                    covered,
                    "🔴 脚本 42 的工作面就是 2.0 新加的 15 节。多一个（老节点）或少一个都要停下来想："
                            + "少一节 → 那一节在作业台右栏恒为空，而「空」与「机构没配话术」"
                            + "在界面上长得一模一样；多一节 → 与脚本 19 的话术同分并列，"
                            + "候选面板上出现两条几乎一样的，评估师看不出该选哪条");
            assertEquals(NEW_SECTION_COUNT, covered.size(), "正向对照：应当是 15 节");
        }
    }

    // ==================== 读文件与解析 ====================

    /** 一个 param_schema 条目 */
    private record ParamEntry(String key, String type, boolean indexed, List<String> options) {
    }

    private static Map<String, String> row(int i) {
        return ROWS.get(i);
    }

    private static Map<String, String> rowById(int id) {
        return ROWS.stream().filter(r -> intOf(r, "id") == id).findFirst()
                .orElseGet(() -> fail("种子里没有编号 " + id + " 的那一条"));
    }

    /** 断言消息的前缀：让红的地方直接说出是哪一条话术（脚本 19 的行，有显式 id） */
    private static String at(Map<String, String> row) {
        return "第 " + row.get("id").trim() + " 条「" + str(row, "phrase_name") + "」：";
    }

    /**
     * 断言消息的前缀：脚本 42 的行（🔴 没有 id 可报，只能报名字）
     *
     * <p>名字在 26 行里<b>唯一</b>（脚本 42 自检 4.3 也钉着这件事），所以它足够定位。
     */
    private static String at42(Map<String, String> row) {
        return "脚本 42 的「" + row.get("phrase_name").trim() + "」：";
    }

    private static Set<String> indexedKeys() {
        Set<String> keys = new LinkedHashSet<>();
        PARAMS_06.stream().filter(ParamEntry::indexed).forEach(e -> keys.add(e.key()));
        PARAMS_16.stream().filter(ParamEntry::indexed).forEach(e -> keys.add(e.key()));
        return keys;
    }

    /**
     * {@code indexed=true} 且声明了 {@code options} 的那些键 → 它们的选项字面量
     *
     * <p>🔴 刻意<b>不</b>在这里断言「声明了 options 却不是 ENUM」那件事 ——
     * 这条断言留在 {@link Trigger#enumTriggerValuesComeFromTheOptionsLiteral} 里，
     * 因为本方法被两个测试调用，放在这里会让同一句话在两个测试里各报一次，
     * 而读的人以为是两个问题。
     */
    private static Map<String, List<String>> enumOptions() {
        Map<String, List<String>> options = new LinkedHashMap<>();
        for (ParamEntry entry : PARAMS_06) {
            if (entry.indexed() && "ENUM".equals(entry.type()) && !entry.options().isEmpty()) {
                options.put(entry.key(), entry.options());
            }
        }
        return options;
    }

    private static String raw(Map<String, String> row, String column) {
        String value = row.get(column);
        assertNotNull(value, "「" + row.get("phrase_name") + "」那一行没有 " + column + " 这一列");
        return value.trim();
    }

    private static boolean isNull(Map<String, String> row, String column) {
        return "NULL".equals(raw(row, column));
    }

    private static String str(Map<String, String> row, String column) {
        String value = raw(row, column);
        assertTrue(value.startsWith("'"),
                "「" + row.get("phrase_name") + "」那一行的 " + column + " 不是字符串字面量：" + value);
        return unquote(value);
    }

    private static int intOf(Map<String, String> row, String column) {
        try {
            return Integer.parseInt(raw(row, column));
        } catch (NumberFormatException e) {
            return fail("「" + row.get("phrase_name") + "」那一行的 " + column
                    + " 不是整数：" + raw(row, column));
        }
    }

    /** {@code JSON_ARRAY('a', 'b')} → {@code [a, b]}；{@code JSON_ARRAY()} → 空表 */
    private static List<String> jsonArray(String rawText) {
        String text = rawText.trim();
        assertTrue(text.startsWith("JSON_ARRAY(") && text.endsWith(")"),
                "不是一个 JSON_ARRAY 字面量：" + text);
        String inner = text.substring("JSON_ARRAY(".length(), text.length() - 1);
        if (inner.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String item : splitTopLevel(inner)) {
            out.add(unquote(item));
        }
        return out;
    }

    /** {@code JSON_OBJECT('k', 'v')} → {@code {k → 'v'}}；值<b>保留原文</b>，由调用方决定怎么读 */
    private static Map<String, String> jsonObject(String rawText) {
        String text = rawText.trim();
        assertTrue(text.startsWith("JSON_OBJECT(") && text.endsWith(")"),
                "不是一个 JSON_OBJECT 字面量：" + text);
        String inner = text.substring("JSON_OBJECT(".length(), text.length() - 1);
        if (inner.isBlank()) {
            return Map.of();
        }
        List<String> parts = splitTopLevel(inner);
        assertEquals(0, parts.size() % 2, "JSON_OBJECT 的键值对数不是偶数：" + parts);
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < parts.size(); i += 2) {
            out.put(unquote(parts.get(i)), parts.get(i + 1).trim());
        }
        return out;
    }

    /**
     * 去掉外层引号并还原 MySQL 的字符串转义
     *
     * <p>认三种：{@code ''}（SQL 标准）、{@code \'}（MySQL）、以及 {@code \n} 一类的
     * <b>控制字符</b>转义。
     *
     * <p>🔴 控制字符那一种是<b>脚本 42 逼出来的</b>：脚本 19 的 56 行全是单段落、
     * 一个反斜杠都没有，而脚本 42 的 26 行里有 <b>45</b> 个 {@code \n}
     * （信函体、四小节市场背景、五条声明都靠它分段）。第一版这里写的是
     * 「反斜杠后面那个字符原样留下」，于是 {@code \n} 变成字面量 {@code n} ——
     * 扫描器看到的正文与 MySQL 存进库的正文<b>不是同一段文字</b>。
     * 那次恰好没炸（{@code n} 不会出现在 {@code {…}} 里面），
     * 但这是一个「测试读的东西和库里的东西分家」的形状，而本类的整个存在理由就是不分家。
     *
     * <p>📌 {@code \n} 在库里是真的 LF，而 poi-tl 会把 LF 变成 {@code <w:cr/>}（表外）或
     * {@code <w:br/>}（表内）—— 也就是<b>真正的 Word 换行</b>。
     * 这一点是读到 {@code TextRenderPolicy$Helper.renderTextRun} 的字节码确认的，
     * 所以话术正文可以放心写成多段落，不需要为此拆 field_key。
     */
    private static String unquote(String literal) {
        String text = literal.trim();
        assertTrue(text.length() >= 2 && text.charAt(0) == '\''
                        && text.charAt(text.length() - 1) == '\'',
                "不是一个单引号字面量：" + text);
        String inner = text.substring(1, text.length() - 1);
        StringBuilder sb = new StringBuilder(inner.length());
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c == '\\' && i + 1 < inner.length()) {
                sb.append(unescape(inner.charAt(++i)));
            } else if (c == '\'' && i + 1 < inner.length() && inner.charAt(i + 1) == '\'') {
                sb.append('\'');
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** MySQL 的反斜杠转义表里那几条常用的；其余一律「去掉反斜杠、留下原字符」 */
    private static char unescape(char c) {
        return switch (c) {
            case 'n' -> '\n';
            case 't' -> '\t';
            case 'r' -> '\r';
            case '0' -> '\0';
            case 'b' -> '\b';
            case 'Z' -> '\u001a';
            default -> c;
        };
    }

    private static List<String> seedColumns(String scriptPath) {
        String sql = stripComments(read(scriptPath));
        int insert = sql.indexOf("INSERT INTO `qlzg_phrase`");
        assertTrue(insert >= 0, scriptPath + " 里找不到 INSERT INTO `qlzg_phrase`");
        int open = sql.indexOf('(', insert);
        int close = matchParen(sql, open);
        List<String> columns = new ArrayList<>();
        for (String column : splitTopLevel(sql.substring(open + 1, close))) {
            columns.add(column.trim().replace("`", ""));
        }
        return List.copyOf(columns);
    }

    /**
     * 取那份脚本第一条 {@code INSERT INTO qlzg_phrase … VALUES …;} 里的行
     *
     * <p>🔴「第一条」对脚本 42 是<b>要紧的</b>：那份脚本里有<b>两条</b> INSERT ——
     * 第 2 节的 26 行 VALUES，和第 3 节那条 {@code INSERT … SELECT}（从平台行派生机构副本）。
     * {@code indexOf} 拿到的是第 2 节那条，而 {@code indexOf('VALUES', …)} 也只会在它后面命中，
     * 所以第 3 节天然被排除 —— 那是<b>对的</b>：副本行的列值是 {@code CONCAT(p.phrase_name, …)}
     * 这类<b>表达式</b>而不是字面量，按字面量解析会得到一堆 {@code p.} 前缀的垃圾，
     * 而它要查的东西（副本形状、内容一致）由脚本 42 自检 4.14 / 4.15 在<b>库里</b>查，
     * 那才是它唯一能查的地方。
     */
    private static List<Map<String, String>> seedRows(String scriptPath, List<String> columns) {
        String sql = stripComments(read(scriptPath));
        int values = sql.indexOf("VALUES", sql.indexOf("INSERT INTO `qlzg_phrase`"));
        assertTrue(values >= 0, scriptPath + " 的那条 INSERT 后面找不到 VALUES");
        int semi = sql.indexOf(';', values);
        assertTrue(semi > values, "那条 INSERT 没有以分号结束");
        List<Map<String, String>> rows = new ArrayList<>();
        for (List<String> tuple : parseTuples(sql.substring(values + "VALUES".length(), semi))) {
            assertEquals(columns.size(), tuple.size(),
                    scriptPath + " 里有一个元组的字段数（" + tuple.size()
                            + "）与列清单（" + columns.size() + "）对不上");
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                row.put(columns.get(i), tuple.get(i).trim());
            }
            rows.add(row);
        }
        return List.copyOf(rows);
    }

    /**
     * 把一段 {@code VALUES} 之后的文本切成元组，每个元组是「顶层逗号分隔的字段原文」
     *
     * <p>🔴 入参必须已经过 {@link #stripComments}：种子行之间夹着
     * {@code -- ---- S03 评估对象和评估范围 (4) ----} 这种分隔注释，
     * 而它<b>带括号</b>。不去掉的话括号深度会被它带偏，
     * 表现是元组切分器把两行并成一行、字段数对不上 —— 那还算好的，
     * 更坏的是它恰好在某处配平、于是切出来的元组数变少而断言恒真。
     */
    private static List<List<String>> parseTuples(String body) {
        List<List<String>> tuples = new ArrayList<>();
        int i = 0;
        while (i < body.length()) {
            char c = body.charAt(i);
            if (c == '(') {
                int close = matchParen(body, i);
                tuples.add(splitTopLevel(body.substring(i + 1, close)));
                i = close + 1;
            } else if (c == '\'') {
                i = endOfString(body, i);
            } else {
                i++;
            }
        }
        return tuples;
    }

    /** 从 {@code open} 那个 {@code '('} 走到配平的 {@code ')'}，跳过字符串字面量 */
    private static int matchParen(String sql, int open) {
        assertTrue(sql.charAt(open) == '(', "matchParen 的入参不是一个左括号");
        int depth = 0;
        int i = open;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\'') {
                i = endOfString(sql, i);
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
            i++;
        }
        return fail("从 " + open + " 那个左括号出发没找到配平的右括号");
    }

    /** 按<b>顶层</b>逗号切开，跳过字符串字面量与嵌套括号 */
    private static List<String> splitTopLevel(String text) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\'') {
                i = endOfString(text, i);
                continue;
            }
            if (c == '(' || c == '[') {
                depth++;
            } else if (c == ')' || c == ']') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(text.substring(start, i));
                start = i + 1;
            }
            i++;
        }
        parts.add(text.substring(start));
        return parts;
    }

    /**
     * 返回 {@code start} 那个开引号<b>之后</b>的位置（即闭引号的下一格）
     *
     * <p>🔴 两种转义都要认：MySQL 允许 {@code ''} 也允许 {@code \'}。
     * 只认一种的话，一个含另一种转义的字符串会被提前截断，
     * 而截断点之后的引号配对全乱 —— 表现是解析器在离真正的问题很远的地方报错，
     * 或者干脆配平成功、切出来的字段数刚好对上、而内容是错的。
     */
    private static int endOfString(String sql, int start) {
        assertTrue(sql.charAt(start) == '\'', "endOfString 的入参不是一个单引号");
        int i = start + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '\'') {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return sql.length();
    }

    /** 去掉 {@code --} 行注释与 {@code /* *}{@code /} 块注释，跳过字符串字面量里的假注释 */
    private static String stripComments(String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '\'') {
                int end = endOfString(sql, i);
                sb.append(sql, i, end);
                i = end;
            } else if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                while (i < sql.length() && sql.charAt(i) != '\n') {
                    i++;
                }
                // 🔴 换成一个空格而不是什么都不留：注释紧贴着 token 时
                //    （`VALUES-- x` 换行 `(1,`）直接删掉会把两侧粘成一个词
                sb.append(' ');
            } else if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? sql.length() : end + 2;
                sb.append(' ');
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static List<ParamEntry> paramEntries(String scriptPath, String startMarker,
                                                 String endMarker) {
        String sql = read(scriptPath);
        String region = startMarker == null ? sql : region(sql, startMarker, endMarker);
        String marker = "JSON_OBJECT('key', '";
        List<ParamEntry> entries = new ArrayList<>();
        int i = region.indexOf(marker);
        while (i >= 0) {
            int next = region.indexOf(marker, i + marker.length());
            entries.add(toParamEntry(region.substring(i, next < 0 ? region.length() : next)));
            i = next;
        }
        return List.copyOf(entries);
    }

    private static ParamEntry toParamEntry(String chunk) {
        String rest = chunk.substring("JSON_OBJECT('key', '".length());
        String key = rest.substring(0, rest.indexOf('\''));
        // 🔴 比的是【捕获组】，不是整段匹配文本。写成 "'indexed', true".equals(…) 会恒假，
        //    于是 indexed 集合恒空、下面每一条「触发键 ⊆ indexed 键」都因为右边是空集而恒假 ——
        //    那倒不会静默，但 paramSchemaParseIsNotVacuous 那条正向对照存在的意义就是
        //    让这种错在【离原因最近的地方】红一次，而不是红在六条子集断言上
        boolean indexed = "true".equals(firstGroup(chunk,
                Pattern.compile("'indexed',\\s*(true|false)")));
        String type = firstGroup(chunk, Pattern.compile("'type',\\s*'([^']+)'"));
        String optionsText = firstGroup(chunk,
                Pattern.compile("'options',\\s*JSON_ARRAY\\(([^)]*)\\)"));
        List<String> options = new ArrayList<>();
        if (optionsText != null) {
            for (String option : splitTopLevel(optionsText)) {
                if (!option.isBlank()) {
                    options.add(unquote(option));
                }
            }
        }
        return new ParamEntry(key, type, indexed, List.copyOf(options));
    }

    /**
     * 取第一个匹配的分组 1，取不到返回 {@code null}
     *
     * <p>🔴「第一个」是对的，不是偷懒：一个条目的文本一直延伸到<b>下一个</b>
     * {@code JSON_OBJECT('key', '} 之前，所以最后那一条的尾巴上会挂着
     * {@code JSON_ARRAY} 的收尾与区块末尾的注释。而 {@code 'type'} /
     * {@code 'indexed'} / {@code 'options'} 三个键在一个条目里各只出现一次
     * （MySQL 的 {@code JSON_OBJECT} 遇到重复键直接报 3158，那种脚本压根跑不进库），
     * 所以「取第一个」与「取本条目那一个」是同一件事。
     */
    private static String firstGroup(String text, Pattern pattern) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /**
     * 2.0 的章节树，从<b>脚本 35</b> 解析
     *
     * <p>🔴 原先读的是脚本 06。脚本 06 已跑过、已冻结（增量脚本只能往前走），
     * 所以那份清单<b>永远</b>是 1.0 的 23 节 —— 树升到 2.0 之后，
     * 「话术覆盖的章节集 == 章节树」这条断言会<b>恒绿</b>，
     * 再也不能回答「新加的 15 节有没有话术」。见类注释。
     *
     * <p>📌 区块标记跟着脚本 35 走：有人在脚本 35 里改了那两个注释的措辞，
     * 这里会红一次（{@code 找不到区块起点}），而不是静默返回一个空区块。
     */
    private static List<String> sectionCodes() {
        String region = region(read(SCRIPT_35),
                "-- 4.1 section_schema 整列替换", "-- 4.2 INSERT 三条准则行");
        List<String> codes = new ArrayList<>();
        Matcher m = Pattern.compile("'code',\\s*'([^']+)'").matcher(region);
        while (m.find()) {
            codes.add(m.group(1));
        }
        return List.copyOf(codes);
    }

    /**
     * 取两个注释标记之间的那一段
     *
     * <p>🔴 入参是<b>没去过注释</b>的原文 —— 标记本身就是注释。
     * 这也是为什么区块定位必须跟着脚本走：有人在脚本 06 里改了那两个标记的措辞，
     * 这里就会红一次（{@code 找不到区块起点}），而不是静默返回一个空区块。
     */
    private static String region(String sql, String startMarker, String endMarker) {
        int start = sql.indexOf(startMarker);
        assertTrue(start >= 0, "找不到区块起点「" + startMarker + "」");
        int end = sql.indexOf(endMarker, start + startMarker.length());
        assertTrue(end > start, "找不到区块终点「" + endMarker + "」");
        return sql.substring(start, end);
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
     * <p>🔴 与 {@code QlzgSeedRulePinTest#repoRoot()} 是同一份实现的<b>副本</b>
     * （那份又是 {@code enlev-module-infra} 的 {@code MeteringAppendOnlyGuardTest} 的副本）。
     * 跨模块拿不到（那是别的模块测试的 private 方法），而为一个测试专用的路径探测
     * 把它塞进 {@code enlev-spring-boot-starter-test} 的 main 源码会让它进生产 jar，不划算。
     * 改了那边记得改这边。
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
