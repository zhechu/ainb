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
 * 56 条平台话术种子的<b>脚本级</b>守卫 —— 查的是 {@code sql/mysql/update/} 里那份增量脚本
 *
 * <h3>🔴 本测试最要紧的一条是 {@link Placeholders#scriptedPlaceholdersEqualWhatTheJavaScannerFinds}</h3>
 * 种子脚本的每一行都同时写着 {@code content} 与 {@code placeholders} 两列，
 * 而它们是<b>两份</b>关于同一段文字的说法。写脚本的时候这两列由一个 Python 生成器产出，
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
 *
 * <h3>🔴 第二要紧的是 {@link Trigger#enumTriggerValuesComeFromTheOptionsLiteral}</h3>
 * SQL 自检 3.7 只查「{@code trigger_expr} 的键在 {@code param_schema} 里且 {@code indexed=true}」，
 * 它<b>不查值</b>。而值写错是本列最危险的失败模式 ——
 * {@link QlzgPhraseScoring} 的类注释说得很直白：{@code area_type} 的选项是
 * {@code ["BUILDING","USABLE","NET"]}，触发条件要写 {@code BUILDING} 而不是「建筑面积」，
 * 写错的表现是<b>恒不命中且不报错</b>。这条把 56 行里每一个 ENUM 键的触发值
 * 逐个对回脚本 06 声明的那个 {@code options} 字面量。
 *
 * <h3>⚠️ 本守卫查的是【脚本】，不是【库】</h3>
 * 与 {@code QlzgSeedRulePinTest} 同一条免责：脚本跑没跑、跑的时候带没带
 * {@code --default-character-set=utf8mb4}、跑完之后有没有人手工 UPDATE 过，这里一概看不见。
 * 库里那一份的核对是脚本第 3 节那 13 条 SELECT 的活儿（跑脚本时自动出结果）。
 * 两侧<b>都要在</b>：脚本守卫抓「committed 的东西本身就是错的」，
 * SQL 自检抓「库里的东西和 committed 的不一样」。
 *
 * <h3>⚠️ 解析器是<b>手写的</b>，不引 SQL 解析库</h3>
 * 为一个测试往 {@code enlev-module-qlzg} 加一个 SQL parser 依赖不划算，
 * 而手写的那份只需要认三件事：单引号字面量（含 {@code ''} 与 {@code \'} 两种转义）、
 * {@code --} 行注释、括号深度。三件事都在 {@link #stripComments} /
 * {@link #endOfString} / {@link #splitTopLevel} 里，加起来不到 80 行。
 * 🔴 每一条「集合是空的话断言就白做」的检查都配了一个<b>正向对照</b>
 * （{@link Parsing#parseIsNotVacuous}），因为一个解析不出东西的解析器
 * 会让所有 {@code ⊆} 断言恒真 —— 那种守卫比没有守卫更坏。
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

    /** 种子的品类。56 条全属这一个品类，见脚本 19 第 2 节 */
    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";

    private static final int SEED_COUNT = 56;
    private static final int SECTION_COUNT = 23;
    private static final int PARAM_ENTRY_COUNT_06 = 36;
    private static final int INDEXED_COUNT = 16;
    private static final int PARAM_ENTRY_COUNT_16 = 6;

    /** 🔴 带触发条件的话术条数。与脚本 19 自检 3.10 期望值一致 */
    private static final int CONDITIONAL_COUNT = 10;

    private static final List<String> COLUMNS = seedColumns();
    private static final List<Map<String, String>> ROWS = seedRows();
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
        @DisplayName("章节树解析出 23 个 code，含 S07-1…S07-5 与 S07A/S07B")
        void sectionCodeParseIsNotVacuous() {
            assertEquals(SECTION_COUNT, SECTION_CODES.size(),
                    "脚本 06 的 section_schema 应当有 " + SECTION_COUNT + " 个章节码；"
                            + "少了说明区块定位失效，而那时「section_code ∈ 章节树」会因为右边是空集而恒假"
                            + "（这一条失效会红，不会静默，但仍要查出真正的原因）");
            assertTrue(SECTION_CODES.containsAll(
                            List.of("S01", "S07-1", "S07-5", "S07A", "S07B", "S08-1", "S15")),
                    "章节码里应当有主干也有分支，实际读到 " + SECTION_CODES);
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
        @DisplayName("section_code 全部落在脚本 06 声明的章节树里")
        void sectionCodesExistInTheTree() {
            for (Map<String, String> row : ROWS) {
                String code = str(row, "section_code");
                assertTrue(SECTION_CODES.contains(code),
                        at(row) + "section_code「" + code + "」不在脚本 06 的章节树 " + SECTION_CODES
                                + " 里。后果不是报错：候选列表按 section_code 召回，"
                                + "而作业台传的是光标所在的那一节 —— 一个不在树里的码永远不会被传到，"
                                + "于是这条话术对谁都不可见，而它在话术库管理页里看得见、看着是好的");
            }
        }

        @Test
        @DisplayName("23 个章节一个不落，每一节都至少有 1 条")
        void distributionCoversTheReport() {
            Map<String, Integer> bySection = new LinkedHashMap<>();
            for (Map<String, String> row : ROWS) {
                bySection.merge(str(row, "section_code"), 1, Integer::sum);
            }
            assertEquals(Set.copyOf(SECTION_CODES), bySection.keySet(),
                    "🔴 56 条应当把脚本 06 那棵章节树【铺满】。少一节的后果不是报错："
                            + "作业台右栏在那一节恒为空，而「空」与「机构没配话术」在界面上长得一模一样，"
                            + "评估师只会以为这个功能没做完。多一节（一个不在树里的码）更坏，"
                            + "见 sectionCodesExistInTheTree");
            for (Map.Entry<String, Integer> entry : bySection.entrySet()) {
                assertTrue(entry.getValue() >= 1, entry.getKey() + " 一条都没有");
            }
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
            Map<String, List<String>> options = new LinkedHashMap<>();
            for (ParamEntry entry : PARAMS_06) {
                if (entry.indexed() && "ENUM".equals(entry.type()) && !entry.options().isEmpty()) {
                    options.put(entry.key(), entry.options());
                }
                assertFalse(entry.indexed() && !entry.options().isEmpty()
                                && !"ENUM".equals(entry.type()),
                        "键「" + entry.key() + "」声明了 options 却不是 ENUM 型（type = "
                                + entry.type() + "）。options 只对 ENUM 有意义，"
                                + "写路径按 ENUM 校验值域，所以一个 DECIMAL 带着 options "
                                + "等于声明了一个没有人会去查的值域");
            }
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

    /** 断言消息的前缀：让红的地方直接说出是哪一条话术 */
    private static String at(Map<String, String> row) {
        return "第 " + row.get("id").trim() + " 条「" + str(row, "phrase_name") + "」：";
    }

    private static Set<String> indexedKeys() {
        Set<String> keys = new LinkedHashSet<>();
        PARAMS_06.stream().filter(ParamEntry::indexed).forEach(e -> keys.add(e.key()));
        PARAMS_16.stream().filter(ParamEntry::indexed).forEach(e -> keys.add(e.key()));
        return keys;
    }

    private static String raw(Map<String, String> row, String column) {
        String value = row.get(column);
        assertNotNull(value, "第 " + row.get("id") + " 行没有 " + column + " 这一列");
        return value.trim();
    }

    private static boolean isNull(Map<String, String> row, String column) {
        return "NULL".equals(raw(row, column));
    }

    private static String str(Map<String, String> row, String column) {
        String value = raw(row, column);
        assertTrue(value.startsWith("'"),
                "第 " + row.get("id") + " 行的 " + column + " 不是字符串字面量：" + value);
        return unquote(value);
    }

    private static int intOf(Map<String, String> row, String column) {
        try {
            return Integer.parseInt(raw(row, column));
        } catch (NumberFormatException e) {
            return fail("第 " + row.get("id") + " 行的 " + column + " 不是整数：" + raw(row, column));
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

    /** 去掉外层引号并还原 {@code ''} 与 {@code \'} 两种转义 */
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
                sb.append(inner.charAt(++i));
            } else if (c == '\'' && i + 1 < inner.length() && inner.charAt(i + 1) == '\'') {
                sb.append('\'');
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static List<String> seedColumns() {
        String sql = stripComments(read(SCRIPT_19));
        int insert = sql.indexOf("INSERT INTO `qlzg_phrase`");
        assertTrue(insert >= 0, "脚本 19 里找不到 INSERT INTO `qlzg_phrase`");
        int open = sql.indexOf('(', insert);
        int close = matchParen(sql, open);
        List<String> columns = new ArrayList<>();
        for (String column : splitTopLevel(sql.substring(open + 1, close))) {
            columns.add(column.trim().replace("`", ""));
        }
        return List.copyOf(columns);
    }

    private static List<Map<String, String>> seedRows() {
        String sql = stripComments(read(SCRIPT_19));
        int values = sql.indexOf("VALUES", sql.indexOf("INSERT INTO `qlzg_phrase`"));
        assertTrue(values >= 0, "脚本 19 的那条 INSERT 后面找不到 VALUES");
        int semi = sql.indexOf(';', values);
        assertTrue(semi > values, "那条 INSERT 没有以分号结束");
        List<String> columns = COLUMNS;
        List<Map<String, String>> rows = new ArrayList<>();
        for (List<String> tuple : parseTuples(sql.substring(values + "VALUES".length(), semi))) {
            assertEquals(columns.size(), tuple.size(),
                    "有一个元组的字段数（" + tuple.size() + "）与列清单（" + columns.size() + "）对不上");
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

    private static List<String> sectionCodes() {
        String region = region(read(SCRIPT_06), "-- ② 章节子树", "-- ③ 方法集");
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
