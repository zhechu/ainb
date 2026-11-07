package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgTemplateAutoMapper} 的行为钉
 *
 * <h3>🔴 本测试钉的主体是「五条规则的<b>顺序</b>」，因为顺序就是语义</h3>
 * 五条规则里，前一条命中就<b>不再往下问</b>。把它们改写成「并列打分、取最高分」的话，
 * 一份测试全绿的实现会在这一处静默变坏：评估师手工把 {@code {{建筑面积}}} 绑到了
 * {@code land_area}（他知道自己那份模板的「建筑面积」一栏填的其实是宗地面积），
 * 而第 ④ 条（中文名同名）会把它<b>改回</b> {@code building_area} ——
 * 重新上传一次，他的决定就没了，且没有任何一处报错。
 * 见 {@link #已有映射优先于全部自动判定()}。
 *
 * <h3>🔴 第 ④ 条（中文名同名）是 §11.17.3 那个「≥ 90%」的<b>唯一</b>来源</h3>
 * 评估师在自己的 Word 里写的是中文占位符 —— 他不知道 {@code field_key} 是英文，
 * 也不该知道（§11.17.1：平台不管他的版式，他也不管平台的字典）。
 * 少了这一条，一份真实中文模板的自动映射率是 <b>0%</b>。
 * 所以 {@link #中文名同名绑定并计入自动映射()} 断言的是 {@code confirmed = true}：
 * 中文名同名是一个<b>事实</b>（两本字典里就这一条叫「建筑面积」），
 * 不是一个猜测，让它也等一次点击的话 D15⑤ 的 2 小时预算会花在点几十次「确认」上。
 *
 * <h3>🔴 第 ⑤ 条（名字相似）预填候选但<b>不</b>确认，这两件事要分开钉</h3>
 * 预填把「从 42 个字段里挑一个」变成「看一眼点对不对」；不确认是因为
 * 「绑错到一个<b>存在</b>的字段」是闸 B ① 唯一抓不住的那一类缺陷。
 * 见 {@link #相似度绑定预填候选但不确认()} 与 {@link #自动映射率的分子不含未确认的相似绑定()}。
 *
 * @author 走进新时代
 */
class QlzgTemplateAutoMapperTest {

    private static final TypeReference<List<QlzgParamSchemaItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    /** 🔴 裸 {@link ObjectMapper}：{@code JsonUtils} 的 mapper 要 Spring 装好才有 */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 🔴 与 {@code QlzgTemplateGateBTest} / {@code QlzgPlatformTemplateFactoryTest} 逐字相同的夹具，
     * 三份测试描述的是<b>同一个虚构品类</b>，包括它那三个反直觉事实
     */
    private static final String PARAM_SCHEMA_JSON = """
            [
              {"key":"building_area","label":"建筑面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":true,"unit":"㎡","scale":2,"range":{"min":1,"max":100000}},
              {"key":"cert_no","label":"不动产权证号","type":"STRING","scope":"SUBJECT_ATTR","required":true},
              {"key":"built_year","label":"建成年份","type":"INT","scope":"SUBJECT_ATTR","required":true},
              {"key":"usage","label":"规划用途","type":"ENUM","scope":"SUBJECT_ATTR","required":true,
               "options":["住宅","商业"]},
              {"key":"land_area","label":"土地面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":false,"unit":"㎡","scale":2},
              {"key":"total_price","label":"评估总价","type":"DECIMAL","scope":"REPORT_FIELD",
               "required":true,"unit":"元","scale":2},
              {"key":"base_date","label":"评估基准日","type":"DATE","scope":"REPORT_FIELD","required":true},
              {"key":"capitalization_rate","label":"资本化率","type":"DECIMAL","scope":"PARAM",
               "required":true,"unit":"%","scale":4,"range":{"min":0.01,"max":0.30}}
            ]
            """;

    private static final String SECTION_SCHEMA_JSON = """
            {
              "schema_version":"FIXTURE-1.0",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":10,"required":true,
                 "field_keys":["client_name","report_users"]},
                {"code":"S03","title":"评估对象和评估范围","level":1,"sort":30,"required":true,
                 "field_keys":["subject_desc","building_area","cert_no"]},
                {"code":"S05","title":"评估基准日","level":1,"sort":50,"required":true,
                 "field_keys":["base_date"]},
                {"code":"S07","title":"评估方法","level":1,"sort":70,"required":true,
                 "field_keys":["method_codes"],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":71,"required":true,
                    "field_keys":["comparable_cases","comparison_result"]},
                   {"code":"S07-2","title":"收益法","level":2,"sort":72,"required":true,
                    "field_keys":["capitalization_rate","income_result"]}
                 ]},
                {"code":"S10","title":"评估结论","level":1,"sort":100,"required":true,
                 "field_keys":["total_price","amount_in_words"]},
                {"code":"S13","title":"资产评估报告日","level":1,"sort":130,"required":true,
                 "field_keys":["report_date"]},
                {"code":"S14","title":"评估专业人员签名与机构印章","level":1,"sort":140,"required":true,
                 "field_keys":["seal"]}
              ]
            }
            """;

    /**
     * 🔴 造「等距离候选」用的小词表：{@code aaa_key} / {@code bbb_key} / {@code ddd_key} /
     * {@code eee_key} 与 {@code ccc_key} 的编辑距离<b>都是 3</b>。
     * 于是候选清单的顺序完全由「同距离时按键名字典序」那一条决定 ——
     * 而 {@code HashMap} 的遍历顺序在不同 JVM 上会变。
     * 中文名一律取六个字，与 {@code ccc_key} 的距离远大于阈值，不参与竞争
     */
    private static final String TIE_SCHEMA_JSON = """
            [
              {"key":"bbb_key","label":"乙乙乙乙乙乙","type":"STRING","scope":"SUBJECT_ATTR","required":false},
              {"key":"aaa_key","label":"甲甲甲甲甲甲","type":"STRING","scope":"SUBJECT_ATTR","required":false},
              {"key":"eee_key","label":"戊戊戊戊戊戊","type":"STRING","scope":"SUBJECT_ATTR","required":false},
              {"key":"ddd_key","label":"丁丁丁丁丁丁","type":"STRING","scope":"SUBJECT_ATTR","required":false}
            ]
            """;

    // ==================== 五条规则的顺序 ====================

    @Test
    @DisplayName("① 已有映射优先于全部自动判定——重新上传一次不能把评估师的决定冲掉")
    void 已有映射优先于全部自动判定() {
        // 🔴 评估师知道自己的模板里「建筑面积」那一栏填的其实是宗地面积，手工绑到了 land_area。
        //    第 ④ 条（中文名同名）会把它绑到 building_area —— 而 ① 在 ④ 之前，所以不改
        QlzgFieldMapping existing = QlzgFieldMapping.empty();
        existing.put(QlzgFieldMapping.of("{{建筑面积}}", QlzgPlaceholder.SIGN_TEXT, "land_area",
                QlzgMappingBoundByEnum.MANUAL, true));

        QlzgTemplateAutoMapper.Suggestion suggestion =
                first(QlzgTemplateAutoMapper.map(scan(chinese("建筑面积")), paramSchema(),
                        sectionSchema(), existing));

        assertEquals("land_area", suggestion.fieldKey(),
                "已有映射被自动判定改写了：评估师重新上传一次，他的手工绑定就没了，"
                        + "而全程不报错。他会认为平台在跟他作对，然后不再用这个设计器");
        assertEquals(QlzgMappingBoundByEnum.MANUAL, suggestion.boundBy());
        assertTrue(suggestion.confirmed());
    }

    @Test
    @DisplayName("① 只刷新符号：符号是本次扫描的事实，绑定是人的决定")
    void 已有映射刷新符号() {
        QlzgFieldMapping existing = QlzgFieldMapping.empty();
        QlzgFieldMapping.Entry stale = QlzgFieldMapping.of("{{?sections}}", "#", "sections",
                QlzgMappingBoundByEnum.STRUCTURAL, true);
        existing.put(stale);

        QlzgTemplateAutoMapper.Suggestion suggestion = first(QlzgTemplateAutoMapper.map(
                scan(new QlzgPlaceholder("{{?sections}}", "?", "sections", "正文第 1 段",
                        true, List.of(), null)),
                paramSchema(), sectionSchema(), existing));

        assertEquals("?", suggestion.sign(),
                "评估师在 Word 里把 {{#sections}} 改成了 {{?sections}}，"
                        + "库里那条符号必须跟着变，否则闸 B 的 WRONG_SIGN 会拿旧符号判新文档");
        assertEquals("{{?sections}}", suggestion.placeholder());
        assertEquals("sections", suggestion.fieldKey());
    }

    @Test
    @DisplayName("① 已有但未确认的相似绑定，重新解析之后仍然未确认")
    void 已有映射不把未确认变成已确认() {
        QlzgFieldMapping existing = QlzgFieldMapping.empty();
        existing.put(QlzgFieldMapping.of("{{building_are}}", QlzgPlaceholder.SIGN_TEXT,
                "building_area", QlzgMappingBoundByEnum.AUTO_SIMILAR, false));

        QlzgTemplateAutoMapper.Suggestion suggestion = first(QlzgTemplateAutoMapper.map(
                scan(scalar("building_are")), paramSchema(), sectionSchema(), existing));

        assertEquals(QlzgMappingBoundByEnum.AUTO_SIMILAR, suggestion.boundBy());
        assertFalse(suggestion.confirmed(),
                "重新解析一次就自动确认了的话，闸 B 那条 SIMILAR_NOT_CONFIRMED 永远拦不住任何东西："
                        + "评估师只要多点一次「上传」就等于替平台确认了全部猜测");

        // 反过来：确认过的要留住
        QlzgFieldMapping confirmed = QlzgFieldMapping.empty();
        confirmed.put(QlzgFieldMapping.of("{{building_are}}", QlzgPlaceholder.SIGN_TEXT,
                "building_area", QlzgMappingBoundByEnum.AUTO_SIMILAR, true));
        assertTrue(first(QlzgTemplateAutoMapper.map(scan(scalar("building_are")), paramSchema(),
                sectionSchema(), confirmed)).confirmed());

        // 🔴 库里那条 bound_by 是 NULL（早期版本或手工灌的）时按 MANUAL 收，
        //    而不是当成「不知道怎么绑上的、所以要人确认」—— 它已经绑上了，
        //    再要一次点击只是白要
        QlzgFieldMapping legacy = QlzgFieldMapping.empty();
        QlzgFieldMapping.Entry noBoundBy = new QlzgFieldMapping.Entry();
        noBoundBy.setPlaceholder("{{building_area}}");
        noBoundBy.setFieldKey("building_area");
        legacy.put(noBoundBy);
        QlzgTemplateAutoMapper.Suggestion legacyRow = first(QlzgTemplateAutoMapper.map(
                scan(scalar("building_area")), paramSchema(), sectionSchema(), legacy));
        assertEquals(QlzgMappingBoundByEnum.MANUAL, legacyRow.boundBy());
        assertTrue(legacyRow.confirmed());
    }

    @Test
    @DisplayName("② 平台结构件占一行但不参与字段映射，符号错也照占")
    void 结构件成行但不绑字段() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(
                scan(new QlzgPlaceholder("{{#case_table}}", "#",
                                QlzgTemplateModelKeys.TABLE_CASE, "正文第 5 段", true, List.of(), null),
                        new QlzgPlaceholder("{{@seal_image}}", "@",
                                QlzgTemplateModelKeys.IMAGE_SEAL, "正文第 9 段", true, List.of(), null),
                        scalar(QlzgTemplateModelKeys.REPORT_ORG_NAME)),
                paramSchema(), sectionSchema(), null);

        assertEquals(3, result.suggestions().size());
        for (QlzgTemplateAutoMapper.Suggestion suggestion : result.suggestions()) {
            assertEquals(QlzgMappingBoundByEnum.STRUCTURAL, suggestion.boundBy());
            assertTrue(suggestion.confirmed(), "结构件是平台自己认出来的，评估师一处都不用碰");
            assertEquals(suggestion.name(), suggestion.fieldKey(),
                    "结构件的 field_key 就是它自己的名字 —— 两本字典里都没有它");
            assertTrue(suggestion.candidates().isEmpty(), "不需要候选");
            assertNull(suggestion.unmappedReason());
        }
        assertEquals(3, result.autoMappedCount(),
                "结构件【算】进自动映射率：「结构件算不算一条」这个口径只在后端定一次");

        // 🔴 落库那一份也要有这三行：闸 B 是按占位符逐条查映射的，
        //    结构件不在表里的话会被判成「未映射且没填原因」，阻断发布
        assertEquals("{{#case_table}}", result.mapping().entryOf("{{#case_table}}").getPlaceholder());
        assertEquals(QlzgTemplateModelKeys.TABLE_CASE,
                result.mapping().fieldKeyOf("{{#case_table}}"));
        assertTrue(result.mapping().mappedFieldKeys().contains(QlzgTemplateModelKeys.IMAGE_SEAL));
    }

    @Test
    @DisplayName("③ 键同名绑定：param_schema 的键与 section_schema 声明的键都算")
    void 键同名绑定() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(
                scan(scalar("building_area"), scalar("client_name"), scalar("report_date")),
                paramSchema(), sectionSchema(), null);

        assertEquals(List.of("building_area", "client_name", "report_date"),
                result.suggestions().stream()
                        .map(QlzgTemplateAutoMapper.Suggestion::fieldKey).toList());
        for (QlzgTemplateAutoMapper.Suggestion suggestion : result.suggestions()) {
            assertEquals(QlzgMappingBoundByEnum.AUTO_KEY, suggestion.boundBy());
            assertTrue(suggestion.confirmed());
        }
        assertTrue(result.mapping().mappedFieldKeys().contains("client_name"),
                "client_name 只在 section_schema 里声明（实测真实品类 70 个里 55 个是这种），"
                        + "只查 param_schema 的话它会被判成未知字段");
    }

    @Test
    @DisplayName("④ 中文名同名绑定并计入自动映射——那个 90% 的唯一来源")
    void 中文名同名绑定并计入自动映射() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(
                scan(chinese("建筑面积"), chinese("评估总价"), chinese("评估基准日"),
                        chinese("资本化率")),
                paramSchema(), sectionSchema(), null);

        assertEquals(List.of("building_area", "total_price", "base_date", "capitalization_rate"),
                result.suggestions().stream()
                        .map(QlzgTemplateAutoMapper.Suggestion::fieldKey).toList(),
                "中文占位符要绑到英文键上：评估师写的是中文，库里存的是英文");
        for (QlzgTemplateAutoMapper.Suggestion suggestion : result.suggestions()) {
            assertEquals(QlzgMappingBoundByEnum.AUTO_LABEL, suggestion.boundBy());
            assertTrue(suggestion.confirmed(),
                    "中文名同名是【事实】不是猜测，让它等一次点击的话 D15⑤ 的 2 小时预算"
                            + "会花在点几十次「确认」上");
        }
        assertEquals(4, result.autoMappedCount());
        assertEquals(100, result.autoMappedCount() * 100 / result.suggestions().size(),
                "一份全中文占位符的模板要能自动映射到 100%（§11.17.3 要求 ≥ 90%）");
    }

    @Test
    @DisplayName("⑤ 相似度绑定预填候选但不确认，且落库那一份也不确认")
    void 相似度绑定预填候选但不确认() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(
                scan(scalar("building_are")), paramSchema(), sectionSchema(), null);

        QlzgTemplateAutoMapper.Suggestion suggestion = first(result);
        assertEquals(QlzgMappingBoundByEnum.AUTO_SIMILAR, suggestion.boundBy());
        assertEquals("building_area", suggestion.fieldKey(),
                "预填最像的那一个：把「从 42 个里挑」变成「看一眼点对不对」");
        assertFalse(suggestion.confirmed());
        assertEquals(List.of("building_area"), suggestion.candidates());

        QlzgFieldMapping.Entry entry = result.mapping().entryOf("{{building_are}}");
        assertFalse(entry.isConfirmed(),
                "落库那一份也必须是未确认：只把 confirmed=false 放在给人看的 Suggestion 上的话，"
                        + "闸 B 读的是库里那份，它会认为已经确认过了");
        assertEquals("building_area", entry.getFieldKey());
    }

    @Test
    @DisplayName("认不出来的占位符不给绑定，但【要】给候选")
    void 认不出来的占位符不绑定但给候选() {
        QlzgPlaceholder invisible = new QlzgPlaceholder("{{building-area}}",
                QlzgPlaceholder.SIGN_TEXT, "building-area", "正文第 3 段", false,
                List.of("名字里有连字符"), "{{building_area}}");

        QlzgTemplateAutoMapper.Suggestion suggestion = first(QlzgTemplateAutoMapper.map(
                scan(invisible), paramSchema(), sectionSchema(), null));

        assertNull(suggestion.fieldKey(),
                "给它绑上字段会让面板显示「已绑定」，而纸上照旧印着原文 —— "
                        + "那是比「未绑定」更坏的状态，因为它看起来是好的");
        assertNull(suggestion.boundBy());
        assertFalse(suggestion.confirmed());
        assertFalse(suggestion.rendererVisible());
        assertEquals(List.of("名字里有连字符"), suggestion.diagnostics());
        assertEquals("{{building_area}}", suggestion.suggestion());
        assertEquals(List.of("building_area"), suggestion.candidates(),
                "候选照给：评估师改完名字重新上传之后，那一次就能直接绑上");
    }

    @Test
    @DisplayName("区块收尾 {{/sections}} 不成行，而起始标记成行")
    void 区块收尾不成行() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(scan(
                        new QlzgPlaceholder("{{?sections}}", "?", "sections",
                                "正文第 1 段", true, List.of(), null),
                        scalar("section_title"),
                        new QlzgPlaceholder("{{/sections}}", "/", "sections",
                                "正文第 3 段", true, List.of(), null)),
                paramSchema(), sectionSchema(), null);

        assertEquals(List.of("{{?sections}}", "{{section_title}}"),
                result.suggestions().stream()
                        .map(QlzgTemplateAutoMapper.Suggestion::placeholder).toList(),
                "收尾标记不是一个要绑字段的东西，把它列进面板的话评估师会去给它找字段");
        assertNull(result.mapping().entryOf("{{/sections}}"));
    }

    // ==================== 面板形状 ====================

    @Test
    @DisplayName("行序是文档顺序，同一个占位符出现 3 次只成一行且 occurrences = 3")
    void 行序与出现次数() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(scan(
                        at("total_price", "正文第 1 段"),
                        at("client_name", "正文第 2 段"),
                        at("total_price", "正文第 7 段"),
                        at("base_date", "正文第 9 段"),
                        at("total_price", "页眉第 1 段")),
                paramSchema(), sectionSchema(), null);

        assertEquals(List.of("{{total_price}}", "{{client_name}}", "{{base_date}}"),
                result.suggestions().stream()
                        .map(QlzgTemplateAutoMapper.Suggestion::placeholder).toList(),
                "面板上的顺序应当是文档里的顺序，而 MySQL 的 json 列不保序 —— "
                        + "所以顺序必须由这个清单本身携带");
        assertEquals(3, result.suggestions().get(0).occurrences(),
                "四十页里出现 3 次的字段，改一次绑定要生效 3 处；"
                        + "面板上不显示这个数的话评估师会以为只改了一处");
        assertEquals("正文第 1 段", result.suggestions().get(0).location(), "位置取首次出现处");
        assertEquals(3, result.mapping().getEntries().size(), "落库那一份也是一行一条，不重复");
    }

    @Test
    @DisplayName("重新解析要把上一次填的未映射原因原样带回来")
    void 未映射原因跨解析留存() {
        QlzgFieldMapping existing = QlzgFieldMapping.empty();
        QlzgFieldMapping.Entry filled = new QlzgFieldMapping.Entry();
        filled.setPlaceholder("{{special_note}}");
        filled.setSign(QlzgPlaceholder.SIGN_TEXT);
        filled.setUnmappedReason("本节由评估师手工撰写");
        existing.put(filled);

        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(
                scan(scalar("special_note")), paramSchema(), sectionSchema(), existing);
        QlzgTemplateAutoMapper.Suggestion suggestion = first(result);

        assertNull(suggestion.fieldKey());
        assertEquals("本节由评估师手工撰写", suggestion.unmappedReason(),
                "重新解析一次就把他填过的那句话冲掉的话，闸 B 随即把它判成"
                        + "「未映射且没填原因」—— 他会认为平台在跟他作对");
        assertEquals("本节由评估师手工撰写",
                result.mapping().entryOf("{{special_note}}").getUnmappedReason(),
                "落库那一份也要留住，否则库里那个原因只活到下一次上传");
        assertEquals(1, result.mapping().unmappedCount());
    }

    /**
     * 🔴 这一条钉的是{@link #未映射原因跨解析留存()} 抓不到的那一半：
     * 那条用的占位符名 {@code special_note} <b>不在</b>词表里，第 ③ 条从来不会命中，
     * 于是「原因留存」在一份全绿的实现里可以只做到「留住那句话」而不做到「不绑回去」。
     * 这里换成 {@code total_price} —— 它既是 {@code param_schema} 的键、
     * 又在 {@code section_schema} 的 S10 里，第 ③ 条<b>必定</b>命中
     */
    @Test
    @DisplayName("① 解绑并填了原因的占位符不被键同名规则绑回去——解绑也是人的决定")
    void 解绑不被键同名规则覆盖() {
        QlzgFieldMapping existing = QlzgFieldMapping.empty();
        QlzgFieldMapping.Entry unbound = new QlzgFieldMapping.Entry();
        unbound.setPlaceholder("{{total_price}}");
        unbound.setSign(QlzgPlaceholder.SIGN_TEXT);
        unbound.setUnmappedReason("这一处由委托方另行提供");
        existing.put(unbound);

        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(
                scan(scalar("total_price")), paramSchema(), sectionSchema(), existing);
        QlzgTemplateAutoMapper.Suggestion suggestion = first(result);

        assertNull(suggestion.fieldKey(),
                "评估师点「解绑 + 填一句为什么」，applyEdits 把字段键摘掉了，"
                        + "紧接着 remap 又跑一遍自动映射，第 ③ 条看见它与键同名就原样绑回去 —— "
                        + "全程在同一次请求里。面板说「已保存」，闸 B 一条发现都没有，绑定却回来了");
        assertEquals("这一处由委托方另行提供", suggestion.unmappedReason());
        assertEquals("这一处由委托方另行提供",
                result.mapping().entryOf("{{total_price}}").getUnmappedReason(),
                "落库那一份也要留住，否则库里那个原因只活到下一次上传");
        assertEquals(List.of("total_price"), suggestion.candidates(),
                "🔴 候选里【要】留着那个同名键：§11.17.3 第 ① 条要求每条可单独撤销，"
                        + "他改主意的路径就是把这一条点回去，而不是重新上传一次 docx");
        assertEquals(1, result.mapping().unmappedCount());
        assertEquals(0, result.autoMappedCount());
    }

    @Test
    @DisplayName("自动映射率的分子不含未确认的相似绑定，而分母是面板上的全部行")
    void 自动映射率的分子不含未确认的相似绑定() {
        QlzgTemplateAutoMapper.AutoMapResult result = QlzgTemplateAutoMapper.map(scan(
                        scalar("building_area"),          // AUTO_KEY，确认
                        chinese("建筑面积"),               // AUTO_LABEL，确认
                        scalar("building_are"),           // AUTO_SIMILAR，预填但未确认
                        scalar("special_note"),           // 未映射，无候选
                        new QlzgPlaceholder("{{#case_table}}", "#",
                                QlzgTemplateModelKeys.TABLE_CASE, "正文第 5 段",
                                true, List.of(), null)),  // STRUCTURAL，确认
                paramSchema(), sectionSchema(), null);

        assertEquals(5, result.suggestions().size());
        assertEquals(3, result.autoMappedCount(),
                "分子是「平台不需要人再做决定就绑对的行数」：AUTO_KEY + AUTO_LABEL + STRUCTURAL。"
                        + "把 AUTO_SIMILAR 也算进去的话，≥ 90% 那个数字会虚高，"
                        + "而 D15⑤ 验收时评估师数的是「我到底还要点几下」");
        assertEquals(60, result.autoMappedCount() * 100 / result.suggestions().size());
    }

    // ==================== 候选与编辑距离 ====================

    @Test
    @DisplayName("候选同距离时按键名字典序、最多 3 个，且顺序与词表里的书写顺序无关")
    void 候选顺序确定() {
        List<QlzgParamSchemaItem> tieSchema = items(TIE_SCHEMA_JSON);

        List<String> candidates = QlzgTemplateAutoMapper.candidates("ccc_key",
                index(tieSchema), Map.of(), List.of());

        assertEquals(List.of("aaa_key", "bbb_key", "ddd_key"), candidates,
                "四个键与 ccc_key 的编辑距离【都是 3】，所以顺序完全由字典序决定；"
                        + "而 TIE_SCHEMA_JSON 里的书写顺序是 bbb/aaa/eee/ddd —— "
                        + "跟着书写顺序或 HashMap 顺序排的话，评估师今天点的「第一个候选」"
                        + "与明天点的不是同一个字段，那比不给候选更坏。"
                        + "eee_key 被 limit(3) 截掉了");
        assertEquals(QlzgTemplateAutoMapper.SIMILAR_MAX_CANDIDATES, candidates.size());
    }

    @Test
    @DisplayName("候选的比较键与中文名【都参与】，取两者里更近的那个距离")
    void 候选把中文名也算进去() {
        // 🔴 {{建筑面}}（少打一个字）与键 building_area 的距离是 12，与「建筑面积」的距离是 1。
        //    只按键比的话这一条永远进不了候选，而他明明只差一个字
        List<String> candidates = QlzgTemplateAutoMapper.candidates("建筑面",
                index(paramSchema()), labels(paramSchema()), sectionSchema().declaredFieldKeys());

        assertFalse(candidates.isEmpty(), "只差一个字的中文占位符必须能拿到候选");
        assertEquals("building_area", candidates.get(0),
                "最像的那一个要排在第一位，它是会被预填进 fieldKey 的那一个");
        assertTrue(candidates.size() <= QlzgTemplateAutoMapper.SIMILAR_MAX_CANDIDATES);

        // 超过阈值的一个都不给：land_area 与 building_area 差 5，而它是【另一个真实存在的字段】
        assertTrue(QlzgTemplateAutoMapper.candidates("building_are",
                        index(paramSchema()), labels(paramSchema()),
                        sectionSchema().declaredFieldKeys()).stream()
                        .noneMatch("land_area"::equals),
                "阈值放到 5 的话候选清单里会同时出现三四个都说得通的字段，"
                        + "评估师随手点第一个，那比不给候选更坏");
        assertTrue(QlzgTemplateAutoMapper.candidates(null, index(paramSchema()),
                labels(paramSchema()), List.of()).isEmpty());
        assertTrue(QlzgTemplateAutoMapper.candidates("  ", index(paramSchema()),
                labels(paramSchema()), List.of()).isEmpty());
    }

    @Test
    @DisplayName("编辑距离的滚动数组：空串、null、对称性、与二维表同值")
    void 编辑距离() {
        assertEquals(0, QlzgTemplateAutoMapper.levenshtein("abc", "abc"));
        // 🔴 空串那两支要单独钉：一维滚动数组在 left 为空时循环体一次都不执行，
        //    返回的是 previous[right.length()] —— 写成 current[...] 就是 0，
        //    于是「一个空名字与任何键的距离都是 0」，全部字段都成了「最像的候选」
        assertEquals(3, QlzgTemplateAutoMapper.levenshtein("", "abc"));
        assertEquals(3, QlzgTemplateAutoMapper.levenshtein("abc", ""));
        assertEquals(0, QlzgTemplateAutoMapper.levenshtein("", ""));
        assertEquals(3, QlzgTemplateAutoMapper.levenshtein(null, "abc"), "null 按空串处理，不抛 NPE");
        assertEquals(3, QlzgTemplateAutoMapper.levenshtein("abc", null));

        assertEquals(3, QlzgTemplateAutoMapper.levenshtein("kitten", "sitting"), "教科书那一对");
        assertEquals(1, QlzgTemplateAutoMapper.levenshtein("建筑面积", "建筑面"));
        assertEquals(1, QlzgTemplateAutoMapper.levenshtein("building_area", "building_are"));
        assertEquals(2, QlzgTemplateAutoMapper.levenshtein("ab", "ba"),
                "是 Levenshtein 不是 Damerau：相邻换位算两次");

        for (String left : List.of("", "a", "建筑面积", "building_area", "cert_no")) {
            for (String right : List.of("", "b", "建筑面", "land_area", "building_are")) {
                assertEquals(QlzgTemplateAutoMapper.levenshtein(right, left),
                        QlzgTemplateAutoMapper.levenshtein(left, right),
                        "距离必须对称：" + left + " / " + right);
            }
        }
    }

    // ==================== 夹具与工具 ====================

    private static QlzgTemplateAutoMapper.Suggestion first(
            QlzgTemplateAutoMapper.AutoMapResult result) {
        assertEquals(1, result.suggestions().size(),
                "期望恰好一行，实际是：" + result.suggestions());
        return result.suggestions().get(0);
    }

    private static List<QlzgParamSchemaItem> paramSchema() {
        return items(PARAM_SCHEMA_JSON);
    }

    private static List<QlzgParamSchemaItem> items(String json) {
        try {
            return MAPPER.readValue(json, ITEM_LIST);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 🔴 走 {@code parse(Map)} 而不是 {@code parseJson(String)}：后者用 {@code JsonUtils}，
     * 而 {@code JsonUtils} 的 mapper 要 Spring 装好才有，纯单测里是空的
     */
    private static QlzgSectionSchema sectionSchema() {
        try {
            return QlzgSectionSchema.parse(
                    MAPPER.readValue(SECTION_SCHEMA_JSON, new TypeReference<Map<String, Object>>() {
                    }));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 🔴 {@code candidates} 收的是<b>已经建好索引的</b>两张表，而 {@code indexByKey} /
     * {@code indexByLabel} 是私有的（它们是 {@code map} 的内部细节）。
     * 这里重建一份用的是同一个 {@code putIfAbsent} 语义：同名标签冲突时留第一个
     */
    private static Map<String, QlzgParamSchemaItem> index(List<QlzgParamSchemaItem> items) {
        Map<String, QlzgParamSchemaItem> index = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : items) {
            index.putIfAbsent(item.getKey(), item);
        }
        return index;
    }

    private static Map<String, QlzgParamSchemaItem> labels(List<QlzgParamSchemaItem> items) {
        Map<String, QlzgParamSchemaItem> index = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : items) {
            index.putIfAbsent(item.getLabel(), item);
        }
        return index;
    }

    private static QlzgPlaceholderScanner.ScanResult scan(QlzgPlaceholder... items) {
        return new QlzgPlaceholderScanner.ScanResult(List.of(items));
    }

    private static QlzgPlaceholder scalar(String name) {
        return at(name, "正文第 1 段");
    }

    private static QlzgPlaceholder chinese(String name) {
        return at(name, "正文第 2 段");
    }

    private static QlzgPlaceholder at(String name, String location) {
        return new QlzgPlaceholder("{{" + name + "}}", QlzgPlaceholder.SIGN_TEXT, name,
                location, true, List.of(), null);
    }

}
