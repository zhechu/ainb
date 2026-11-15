package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgClosureFindingTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgTemplateGateB} 的<b>负面</b>用例钉
 *
 * <h3>🔴 这一份测的是「闸能抓住什么」，而 {@code QlzgPlatformTemplateFactoryTest} 测的是「闸放行了自己出的模板」</h3>
 * 一份只有正面用例的闸等于没有闸：全绿的测试跑在一份恒返回空清单的实现上同样全绿。
 * 所以下面每一条都对应 §11.17.6 那三道里的一个具体判定，
 * 而断言的是<b>类型 + 阻断与否 + 报错文本里点不点得出要改哪儿</b>三件事 ——
 * 第三件最容易被当成「措辞，无所谓」，而它正是 D15⑤ 那个 2 小时预算的全部依赖：
 * 评估师照着「有 6 个占位符没闭合」去改与照着「页眉第 1 段的 {@code {{building-area}}}
 * 名字里有连字符」去改，是两件事。
 *
 * <h3>🔴 静态两道<b>不建 docx</b>，直接构造 {@link QlzgPlaceholderScanner.ScanResult}</h3>
 * 扫描器的行为由 {@code QlzgPlaceholderScannerTest} 钉着，这里再走一遍
 * 「建文档 → 序列化 → 读回来 → 扫」只会让每一条断言都要多解释一层
 * 「这条红是闸判的还是扫描器扫出来的」。
 * {@code ScanResult} 是一个公开记录，构造它就是在给闸喂一份<b>确定</b>的输入。
 * 🔴 只有第 ③ 道（渲染预演）必须用真字节 —— 它要的就是「真渲一次」。
 *
 * <h3>🔴 夹具与 {@code QlzgPlatformTemplateFactoryTest} 逐字相同</h3>
 * 两份测试描述的是<b>同一个虚构品类</b>，包括它那三个反直觉事实
 * （章节声明的键大多不在 {@code param_schema} 里、有必填字段不被任何章节声明、
 * {@code PARAM} scope 不参与反向检查）。改一份必须改另一份，
 * 否则「工厂补位出来的模板」与「闸检查的必填集」会各自描述一个不同的品类 ——
 * 而那正是 {@link QlzgTemplateGateB#requiredFieldsFor} 注释里说的那个漂开。
 *
 * @author 走进新时代
 */
class QlzgTemplateGateBTest {

    private static final TypeReference<List<QlzgParamSchemaItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    /**
     * 🔴 裸 {@link ObjectMapper}，与另两份测试同一个理由：
     * {@code JsonUtils} 的 mapper 要 Spring 装好才有，纯单测里是空的
     */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 🔴 {@code city_code} / {@code area_type} 两项带着 {@code report_visible:false}，
     * 是<b>刻意</b>混在这份夹具里的，别当冗余清掉
     *
     * <p>它们是真实品类里那三个「机器读的内部码」的缩影（第三个是 {@code district_code}）。
     * 下面 {@link #必填集按交付物类型分派()} 与 {@link #反向缺必填字段()} 的期望清单
     * <b>一个字都没为它们改</b> —— 那正是这两条用例现在多出来的一半价值：
     * 谁把 {@code requiredFieldsFor} 里那句 {@code hiddenFromReport()} 删掉，
     * <b>三条</b>既有用例立刻红（实测：{@code 必填集按交付物类型分派}、
     * {@code 反向缺必填字段}、{@code 三道汇成一个结论}），而不只是新加的那一条。
     * 🔴 原来这里写的是「两条」，是<b>数出来的</b>而不是<b>跑出来的</b> ——
     * 漏掉的那条 {@code 三道汇成一个结论} 恰好是报错文案最像生产故障的一条
     * （「品类必填字段「城市」（city_code）在模板里没有位置」）。
     * 📌 纪律：这类「删掉就会红 N 条」的数，一律以变异验证的实测为准，别凭夹具推断。
     */
    private static final String PARAM_SCHEMA_JSON = """
            [
              {"key":"building_area","label":"建筑面积","type":"DECIMAL","scope":"SUBJECT_ATTR",
               "required":true,"unit":"㎡","scale":2,"range":{"min":1,"max":100000}},
              {"key":"cert_no","label":"不动产权证号","type":"STRING","scope":"SUBJECT_ATTR","required":true},
              {"key":"built_year","label":"建成年份","type":"INT","scope":"SUBJECT_ATTR","required":true},
              {"key":"usage","label":"规划用途","type":"ENUM","scope":"SUBJECT_ATTR","required":true,
               "options":["住宅","商业"]},
              {"key":"city_code","label":"城市","type":"STRING","scope":"SUBJECT_ATTR",
               "required":true,"indexed":true,"report_visible":false},
              {"key":"area_type","label":"面积口径","type":"ENUM","scope":"SUBJECT_ATTR",
               "required":true,"options":["建筑面积","套内面积"],"report_visible":false},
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
     * 🔴 S07-2 的 sort 写成 85，越过了下一个主干节 S08 的 80。
     * 品类管理页能改成这样，而后果链条上没有任何一处会报错 ——
     * 渲染出来「收益法」排在「实地查勘」之后
     */
    private static final String SECTION_SCHEMA_BAD_SORT_JSON = """
            {
              "schema_version":"FIXTURE-BAD",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S07","title":"评估方法","level":1,"sort":70,"required":true,
                 "field_keys":["method_codes"],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":71,"required":true,
                    "field_keys":["comparable_cases"]},
                   {"code":"S07-2","title":"收益法","level":2,"sort":85,"required":true,
                    "field_keys":["income_result"]}
                 ]},
                {"code":"S08","title":"实地查勘","level":1,"sort":80,"required":true,
                 "field_keys":["survey_note"]}
              ]
            }
            """;

    /**
     * 🔴 带<b>事实型</b>章节的一棵树：S06 的四类依据与 S12 的三段限制条件。
     * 这两节在 {@code QlzgSectionFactExtractor#factBackedKeys} 里是「逐格算一个布尔」的，
     * 于是「有位置」的判据与 S01 那种散文节<b>不同</b>—— 缺任意一格，
     * 那一格对应的布尔就恒为 {@code false}，而 R25 / R29 的 expr 是<b>合取</b>，
     * 一个 false 就是一条永远解不开的 BLOCK。
     * 主夹具（{@code SECTION_SCHEMA_JSON}）里没有这两节，所以单独给一份
     */
    private static final String SECTION_SCHEMA_FACT_JSON = """
            {
              "schema_version":"FIXTURE-FACT-1.0",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":10,"required":true,
                 "field_keys":["client_name","report_users"]},
                {"code":"S06","title":"评估依据","level":1,"sort":60,"required":true,
                 "field_keys":["basis_law","basis_standard","basis_ownership","basis_pricing"]},
                {"code":"S12","title":"报告使用限制","level":1,"sort":120,"required":true,
                 "field_keys":["usage_restriction","valid_period","usage_scope"]}
              ]
            }
            """;

    // ==================== 词表（① 的右项） ====================

    @Test
    @DisplayName("允许的名字是 param_schema ∪ section_schema 声明 ∪ 平台结构件三处的并集")
    void 允许词表是三处的并集() {
        Set<String> allowed = QlzgTemplateGateB.allowedNames(paramSchema(), sectionSchema());

        assertTrue(allowed.contains("building_area"), "param_schema 的键");
        assertTrue(allowed.contains("client_name"),
                "章节声明、而 param_schema 里没有的键（实测真实品类 70 个里 55 个是这种）"
                        + "——漏掉它的话预置模板会满纸 UNKNOWN_FIELD");
        assertTrue(allowed.contains(QlzgTemplateModelKeys.TABLE_CASE), "平台结构件");
        assertTrue(allowed.contains(QlzgTemplateModelKeys.IMAGE_SEAL));
        assertTrue(allowed.contains(QlzgTemplateModelKeys.REPORT_ORG_NAME),
                "页眉里的机构名：§11.17.1 把「页眉内容来源」划给平台，"
                        + "所以它不可能出现在品类的两本字典里");
        assertTrue(allowed.contains("section_title"), "区块项键被扁平并进了词表（已知的一处放宽）");
        assertFalse(allowed.contains("inner_area"), "两本字典都没有的键不能进词表");

        // 🔴 两个入参都可空：草稿模板还没选品类时也要能跑闸 B，
        //    那时候的结论是「除了结构件，一个名字都不认」，而不是 NPE
        assertEquals(QlzgTemplateModelKeys.structuralNames(),
                QlzgTemplateGateB.allowedNames(null, null));
    }

    // ==================== ① 正向 ====================

    @Test
    @DisplayName("绑到词表外的字段判 UNKNOWN_FIELD 阻断，并说清渲染时会静默清空")
    void 绑到不存在的字段判未知字段() {
        QlzgFieldMapping mapping = mapping(entry("{{inner_area}}", "inner_area",
                QlzgMappingBoundByEnum.MANUAL, true));

        List<QlzgClosureFinding> findings = runStatic(scan(scalar("inner_area")), mapping,
                QlzgReportTypeEnum.TECHNICAL);
        QlzgClosureFinding finding = onlyOfType(findings, QlzgClosureFindingTypeEnum.UNKNOWN_FIELD);

        assertTrue(finding.blocking(), "映射到一个不存在的字段，渲染时会被 ClearHandler 清空");
        assertEquals("inner_area", finding.fieldKey());
        assertTrue(finding.message().contains("静默清空"),
                "要说清后果是「纸上留一块空白」，而不是只说「字段不存在」。实际是：" + finding.message());
    }

    @Test
    @DisplayName("渲染器不认的占位符只报一条 INVISIBLE_PLACEHOLDER，不再叠加未映射")
    void 认不出来的占位符只报一条() {
        QlzgPlaceholder invisible = new QlzgPlaceholder("{{building-area}}",
                QlzgPlaceholder.SIGN_TEXT, "building-area", "正文第 3 段", false,
                List.of("名字里有连字符，poi-tl 的名字语法只接受字母数字下划线与中文"),
                "{{building_area}}");

        List<QlzgClosureFinding> findings = runStatic(scan(invisible), QlzgFieldMapping.empty(),
                QlzgReportTypeEnum.TECHNICAL);
        List<QlzgClosureFinding> about = findings.stream()
                .filter(item -> "{{building-area}}".equals(item.placeholder())).toList();

        assertEquals(1, about.size(),
                "认不出来的占位符在渲染器眼里根本不存在，给它再报一条「未映射」会让评估师"
                        + "以为要改两个地方。实际是：" + findings);
        QlzgClosureFinding finding = about.get(0);
        assertEquals(QlzgClosureFindingTypeEnum.INVISIBLE_PLACEHOLDER, finding.type());
        assertTrue(finding.blocking());
        assertTrue(finding.message().contains("连字符"), "诊断原因要带出来");
        assertTrue(finding.message().contains("{{building_area}}"), "建议写法要带出来");
        assertTrue(finding.message().contains("正文第 3 段"), "位置要带出来，否则 40 页里无从下手");
        assertTrue(finding.message().contains("平台不代改"),
                "要顺带说清平台为什么不给一个「一键规整」按钮");
    }

    @Test
    @DisplayName("结构件符号写错判 WRONG_SIGN，并点名要改成哪个符号")
    void 结构件符号写错() {
        // {{#sections}}：区块对的名字喂给了表格策略
        QlzgClosureFinding blockAsTable = onlyOfType(
                runStatic(scan(new QlzgPlaceholder("{{#sections}}", "#", "sections",
                                "正文第 1 段", true, List.of(), null)),
                        QlzgFieldMapping.empty(), QlzgReportTypeEnum.TECHNICAL),
                QlzgClosureFindingTypeEnum.WRONG_SIGN);
        assertTrue(blockAsTable.blocking());
        assertTrue(blockAsTable.message().contains("{{?sections}}"),
                "要直接给出该写成什么，而不是只说「符号错了」。实际是：" + blockAsTable.message());
        assertTrue(blockAsTable.message().contains("ClassCastException"),
                "要说清为什么这一条是阻断而不是建议：那条异常不经过 ValidErrorHandler，"
                        + "换 handler 既抓不到也压不住");

        // 漏写符号同样算错
        assertEquals(QlzgClosureFindingTypeEnum.WRONG_SIGN,
                onlyOfType(runStatic(scan(scalar("case_table")), QlzgFieldMapping.empty(),
                                QlzgReportTypeEnum.TECHNICAL),
                        QlzgClosureFindingTypeEnum.WRONG_SIGN).type());

        // 符号对了就不报
        assertTrue(runStatic(scan(new QlzgPlaceholder("{{?sections}}", "?", "sections",
                                "正文第 1 段", true, List.of(), null)),
                        mapping(entry("{{?sections}}", "sections",
                                QlzgMappingBoundByEnum.STRUCTURAL, true)),
                        QlzgReportTypeEnum.RESULT).stream()
                        .noneMatch(item -> item.type() == QlzgClosureFindingTypeEnum.WRONG_SIGN),
                "符号正确的区块对不能被误报成 WRONG_SIGN");
    }

    @Test
    @DisplayName("区块收尾 {{/sections}} 不单独成条——它是配对标记，不是要绑字段的东西")
    void 区块收尾不单独成条() {
        List<QlzgClosureFinding> findings = runStatic(scan(
                        new QlzgPlaceholder("{{?sections}}", "?", "sections",
                                "正文第 1 段", true, List.of(), null),
                        scalar("section_title"),
                        new QlzgPlaceholder("{{/sections}}", "/", "sections",
                                "正文第 3 段", true, List.of(), null)),
                mapping(entry("{{?sections}}", "sections", QlzgMappingBoundByEnum.STRUCTURAL, true),
                        entry("{{section_title}}", "section_title",
                                QlzgMappingBoundByEnum.STRUCTURAL, true),
                        // 🔴 这两条不在扫描结果里，是给反向那道喂饱的：
                        //    本条测的是正向，混进 2 条 MISSING_REQUIRED_FIELD 只会盖住结论
                        entry("{{total_price}}", "total_price",
                                QlzgMappingBoundByEnum.AUTO_KEY, true),
                        entry("{{base_date}}", "base_date",
                                QlzgMappingBoundByEnum.AUTO_KEY, true)),
                QlzgReportTypeEnum.RESULT);

        assertTrue(findings.stream().noneMatch(item -> "{{/sections}}".equals(item.placeholder())),
                "把收尾标记当成「没映射的占位符」报出来的话，每一对区块都会多一条假红。"
                        + "实际是：" + findings);
        assertTrue(findings.isEmpty(),
                "区块起、区块项、区块收尾三者都不是要绑字段的东西，一条都不该报：" + findings);
    }

    @Test
    @DisplayName("未映射没填原因阻断；填了原因降为建议级，而原因必须进明细（它要活 30 年）")
    void 未映射的两种判法() {
        QlzgClosureFinding noReason = onlyOfType(runStatic(scan(scalar("client_name")),
                        QlzgFieldMapping.empty(), QlzgReportTypeEnum.RESULT),
                QlzgClosureFindingTypeEnum.UNMAPPED_NO_REASON);
        assertTrue(noReason.blocking());
        assertTrue(noReason.message().contains("本节由评估师手工撰写"),
                "报错要给出一个正当原因的样例，否则评估师会去删占位符 —— 那不是修，那是把"
                        + "一节内容从报告里拿掉。实际是：" + noReason.message());

        QlzgFieldMapping.Entry withReason = entry("{{client_name}}", null, null, false);
        withReason.setUnmappedReason("  本节由评估师手工撰写  ");
        List<QlzgClosureFinding> findings = runStatic(scan(scalar("client_name")),
                // 🔴 后两条不在扫描结果里，是给反向那道喂饱的：本条测的是正向，
                //    混进 2 条 MISSING_REQUIRED_FIELD 会让「只剩一条建议级」这个结论看不出来
                mapping(withReason,
                        entry("{{total_price}}", "total_price",
                                QlzgMappingBoundByEnum.AUTO_KEY, true),
                        entry("{{base_date}}", "base_date",
                                QlzgMappingBoundByEnum.AUTO_KEY, true)),
                QlzgReportTypeEnum.RESULT);
        QlzgClosureFinding advisory = onlyOfType(findings,
                QlzgClosureFindingTypeEnum.UNMAPPED_WITH_REASON);
        assertFalse(advisory.blocking(), "§11.17.3 第 ② 条：未映射不禁止发布，但必须填原因");
        assertTrue(advisory.message().contains("本节由评估师手工撰写"), "原因要 trim 之后原样复述");

        // 🔴 非阻断【不等于】不入库：这一条必须在 toDetail() 里，
        //    否则它只存在过在评估师点发布那一瞬间的浏览器里
        QlzgClosureResult result = QlzgClosureResult.of(findings);
        assertEquals(1, findings.size(), "填了原因之后只剩这一条建议级明细：" + findings);
        assertEquals(QlzgPlaceholderClosureStatusEnum.PASSED, result.status(),
                "只剩建议级明细时结论是通过");
        assertEquals(0, result.blockingCount());
        List<Map<String, Object>> detail = result.toDetail();
        assertEquals(findings.size(), detail.size(),
                "toDetail 要写【全部】明细，不只是阻断项");
        assertTrue(String.valueOf(detail).contains("本节由评估师手工撰写"),
                "30 年后翻档案的人要能回答「当年为什么这一处是空的」");
    }

    @Test
    @DisplayName("相似度绑定未确认阻断，人工确认之后放行")
    void 相似度绑定要人工确认() {
        QlzgFieldMapping unconfirmed = mapping(entry("{{建筑面积}}", "building_area",
                QlzgMappingBoundByEnum.AUTO_SIMILAR, false));
        QlzgClosureFinding finding = onlyOfType(runStatic(scan(chinese("建筑面积")), unconfirmed,
                        QlzgReportTypeEnum.RESULT),
                QlzgClosureFindingTypeEnum.SIMILAR_NOT_CONFIRMED);
        assertTrue(finding.blocking());
        assertEquals("building_area", finding.fieldKey());
        assertTrue(finding.message().contains("一个检查都抓不到"),
                "要说清这一条为什么值得单独一档：绑错到一个【存在】的字段，"
                        + "下游三道闸一个都抓不到。实际是：" + finding.message());

        QlzgFieldMapping confirmed = mapping(entry("{{建筑面积}}", "building_area",
                QlzgMappingBoundByEnum.AUTO_SIMILAR, true));
        assertTrue(runStatic(scan(chinese("建筑面积")), confirmed, QlzgReportTypeEnum.RESULT).stream()
                        .noneMatch(item -> item.type()
                                == QlzgClosureFindingTypeEnum.SIMILAR_NOT_CONFIRMED),
                "确认过就不再报");

        // 🔴 只有 needsConfirmation 的那一档要确认：AUTO_KEY / AUTO_LABEL 是事实（同名），
        //    让它们也等一次点击的话，D15⑤ 的 2 小时预算会花在点几十次「确认」上
        assertTrue(runStatic(scan(scalar("building_area")),
                        mapping(entry("{{building_area}}", "building_area",
                                QlzgMappingBoundByEnum.AUTO_KEY, true)),
                        QlzgReportTypeEnum.RESULT).stream()
                        .noneMatch(item -> item.type()
                                == QlzgClosureFindingTypeEnum.SIMILAR_NOT_CONFIRMED));
    }

    // ==================== ② 反向 ====================

    @Test
    @DisplayName("必填集按交付物类型分派：技术报告 6 个全要，结果报告只要 REPORT_FIELD，PARAM 一律不参与")
    void 必填集按交付物类型分派() {
        List<QlzgParamSchemaItem> paramSchema = paramSchema();

        assertEquals(List.of("building_area", "cert_no", "built_year", "usage",
                        "total_price", "base_date"),
                keys(QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.TECHNICAL, paramSchema)),
                "技术报告要 REPORT_FIELD + SUBJECT_ATTR，且【保持 param_schema 的原顺序】");
        assertEquals(List.of("total_price", "base_date"),
                keys(QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.RESULT, paramSchema)),
                "结果报告是给委托方的两页纸，装不下标的属性那 10 个");
        assertEquals(keys(QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.TECHNICAL,
                        paramSchema)),
                keys(QlzgTemplateGateB.requiredFieldsFor(null, paramSchema)),
                "reportType 为 null 时按最严的一档处理，而不是当成「什么都不要求」");

        List<String> technical = keys(
                QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.TECHNICAL, paramSchema));
        assertFalse(technical.contains("capitalization_rate"),
                "PARAM scope 的必填项出现在【测算过程表】里，而表格是一个占位符、不是 14 个 —— "
                        + "按项查的话这一道恒红");
        assertFalse(technical.contains("land_area"), "非必填的字段缺位置是设计取舍，不是缺陷");

        assertTrue(QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.TECHNICAL, null).isEmpty());
        assertTrue(QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.TECHNICAL, List.of())
                .isEmpty());
    }

    /**
     * 🔴 {@code report_visible=false} 的内部码<b>不产生必填位</b>，而必填校验一点没松
     *
     * <p>钉的是「两条自动路径都堵住了」：闸 B ② 的反向检查，与工厂的补位节 S99 ——
     * 后者收的正是 {@code requiredFieldsFor} 的差集，所以两个消费方共用这一个判据。
     * 只堵一半的后果都是<b>静默</b>的：只堵闸 B，S99 会把这几个键捞回去，
     * 纸上多出一章「其他必要信息」、内容还是「城市：510100」那几行；
     * 只堵工厂，闸 B 报「模板缺 3 个字段」，平台自己出的预置模板永远发布不出去。
     *
     * <p>🔴 而 {@code mustBePresent()} 必须<b>照旧为真</b> —— 这是脚本 35 纪律 5 的禁令：
     * 拿「把 {@code required} 改成 false」去解决一个呈现问题，会让标的属性校验一起松掉，
     * 表现是「没填辖区码也能存」，然后召回静默返回 0 条、参数确认页查不到参数。
     *
     * <h3>🔴 两次变异验证（各自单独 {@code cp .bak}，{@code mv} 还原后 {@code touch}，无残留）</h3>
     * <ul>
     * <li><b>N</b>：把闸 B 里那句 {@code if (item.hiddenFromReport())} 改成
     *     {@code if (false && …)}（= 守卫不存在）⇒ 本类<b>红 4 条</b>：本条 +
     *     {@code 必填集按交付物类型分派} + {@code 反向缺必填字段} + {@code 三道汇成一个结论}。
     *     🔴 后三条是<b>既有</b>用例 —— 夹具里那两项的期望清单<b>刻意没有跟着改</b>
     *     （见 {@code PARAM_SCHEMA_JSON} 的注释），所以它们成了绊线：删掉守卫会同时
     *     炸掉三条本来就有的断言，而不只是新加的这一条。其中 {@code 三道汇成一个结论}
     *     的报错文案正是生产上那句话的原样：「品类必填字段「城市」（city_code）在模板里没有位置」。
     *     ⚠️ 同一次运行里 {@code QlzgParamSchemaItemTest} 12 条<b>全绿</b>（它钉的是
     *     {@code hiddenFromReport()} 自己的语义，不是消费方）、
     *     {@code QlzgPlatformTemplateFactoryTest} 20 条<b>全绿</b> —— 后者对 N 是<b>聋的</b>，
     *     因为它的夹具当时一项 {@code report_visible} 都没声明。已给它的夹具补一项
     *     {@code city_code} 并在补位节那条用例末尾加了一条产物级断言（<b>变异 N2</b>：
     *     同一个改动重跑 ⇒ 工厂类<b>只红那一条</b>）。于是「S99 不会把内部码捞回去」
     *     这半边现在有<b>产物字节</b>作证据，而不只是「两个消费方共用一个方法」这个读代码的结论。</li>
     * <li><b>O</b>：把 {@code hiddenFromReport()} 的判据从 {@code Boolean.FALSE.equals(reportVisible)}
     *     改成 {@code !Boolean.TRUE.equals(reportVisible)}（= 缺键也算不上纸）⇒ <b>红 8 条</b>，
     *     横跨三个类（本类 4 + {@code QlzgParamSchemaItemTest} 1 + 工厂 3）。
     *     波及面比 N 大，因为夹具里<b>绝大多数</b>项都没声明这个键，
     *     方向一反它们就全部变成「不上纸」⇒ 必填集空掉、补位节空掉。
     *     钉住的是「缺键 = <b>上纸</b>」这个刻意选的安全方向：忘了标的后果是纸上多印一行
     *     （读者一眼看得见），而不是正文静默少一段（本仓的形状）。</li>
     * </ul>
     */
    @Test
    @DisplayName("内部码不产生必填位，而必填校验一点没松——report_visible 的全部语义")
    void 内部码不产生必填位() {
        List<QlzgParamSchemaItem> paramSchema = paramSchema();
        List<String> technical = keys(
                QlzgTemplateGateB.requiredFieldsFor(QlzgReportTypeEnum.TECHNICAL, paramSchema));

        for (String key : List.of("city_code", "area_type")) {
            QlzgParamSchemaItem item = paramSchema.stream()
                    .filter(it -> key.equals(it.getKey()))
                    .findFirst()
                    .orElseThrow();
            assertTrue(item.mustBePresent(),
                    "🔴 前置条件：它照旧必填。拿「改成选填」去解决呈现问题会连带松掉标的属性校验");
            assertTrue(item.hiddenFromReport(),
                    "库里写的是 \"report_visible\": false（snake_case），@JsonAlias 没认出来就是 null");
            assertFalse(technical.contains(key),
                    key + " 不该产生必填位 —— 纸上会印出「" + item.getLabel()
                            + "：510100」这样一行只有机器读得懂的编号，而参照件里没有这样的独立行");
        }

        // 🔴 拿【没标】的同类项做对照：一样是 required 的 SUBJECT_ATTR，它照旧要位置。
        //    少了这一句，「跳过全部 SUBJECT_ATTR」那种按 scope 放宽的改法也是绿的 ——
        //    而那会一并放走建筑面积：机构自建模板可以整个不装它而照样发布，
        //    纸上不出现【缺值】，R55 也就无从拦起
        assertTrue(technical.contains("building_area"),
                "没标 report_visible 的必填标的属性照旧要位置 —— 放宽是【逐项】的，不是按 scope 的");
    }

    @Test
    @DisplayName("必填字段在模板里没有位置判 MISSING_REQUIRED_FIELD；同一份映射换成结果报告就放行")
    void 反向缺必填字段() {
        // 只绑了 REPORT_FIELD 那两个：结果报告够了，技术报告差 4 个标的属性
        QlzgFieldMapping mapping = mapping(
                entry("{{total_price}}", "total_price", QlzgMappingBoundByEnum.AUTO_KEY, true),
                entry("{{base_date}}", "base_date", QlzgMappingBoundByEnum.AUTO_KEY, true));
        QlzgPlaceholderScanner.ScanResult scan =
                scan(scalar("total_price"), scalar("base_date"));

        List<QlzgClosureFinding> technical = runStatic(scan, mapping, QlzgReportTypeEnum.TECHNICAL)
                .stream()
                .filter(item -> item.type() == QlzgClosureFindingTypeEnum.MISSING_REQUIRED_FIELD)
                .toList();
        assertEquals(List.of("building_area", "cert_no", "built_year", "usage"),
                technical.stream().map(QlzgClosureFinding::fieldKey).toList());
        for (QlzgClosureFinding finding : technical) {
            assertTrue(finding.blocking());
        }
        QlzgClosureFinding first = technical.get(0);
        assertTrue(first.message().contains("建筑面积"), "报错要点中文名，评估师认的是中文名不是键");
        assertNull(first.placeholder(), "反向那条没有占位符可指 —— 缺的正是它");
        assertTrue(first.message().contains("出稿期"),
                "要说清代价：R13–R30 要到出稿期才拦，那时候整份报告已经排完了");

        assertTrue(runStatic(scan, mapping, QlzgReportTypeEnum.RESULT).stream()
                        .noneMatch(item -> item.type()
                                == QlzgClosureFindingTypeEnum.MISSING_REQUIRED_FIELD),
                "同一份映射在结果报告下不该报缺 —— 要求了的话每一份结果报告模板都永远发布不了，"
                        + "那是一个把 §11.17.2 第二种交付物整个堵死的硬故障");
    }

    @Test
    @DisplayName("测算参数缺位置一律不报，哪怕它是 required")
    void 测算参数不参与反向检查() {
        List<QlzgClosureFinding> findings = runStatic(scan(scalar("total_price")),
                mapping(entry("{{total_price}}", "total_price",
                        QlzgMappingBoundByEnum.AUTO_KEY, true)),
                QlzgReportTypeEnum.TECHNICAL);

        assertTrue(findings.stream().noneMatch(item ->
                        "capitalization_rate".equals(item.fieldKey())),
                "capitalization_rate 是 required 的 PARAM，而它只出现在 {{#calc_table}} 里。"
                        + "实际是：" + findings);
    }

    @Test
    @DisplayName("章节树 sort 交叉检查判 SECTION_SORT_VIOLATION，并指明要改的是品类定义")
    void 章节树顺序不合法() {
        // 🔴 空扫描结果：这一条查的是【品类定义】，与模板里写了什么无关。
        //    建一份 docx 再扫只会让人以为它与占位符有关系
        List<QlzgClosureFinding> findings = QlzgTemplateGateB.runStatic(
                new QlzgPlaceholderScanner.ScanResult(List.of()),
                QlzgFieldMapping.empty(), List.of(), parseSection(SECTION_SCHEMA_BAD_SORT_JSON),
                QlzgReportTypeEnum.RESULT, List.of());

        QlzgClosureFinding finding = onlyOfType(findings,
                QlzgClosureFindingTypeEnum.SECTION_SORT_VIOLATION);
        assertTrue(finding.blocking());
        assertTrue(finding.message().contains("S07-2"), "要点名是哪个子节：" + finding.message());
        assertTrue(finding.message().contains("品类管理页"),
                "要指明改哪儿：模板冻结的是发布那一刻的快照，改模板没用");
    }

    // ==================== ②-b 启用中的拦截规则要读的章节（#115 的后一半） ====================

    @Test
    @DisplayName("② 拦截规则要读的那一节整节没有位置：报一条，且说清是谁要的、去哪儿改")
    void 规则要的章节整节缺位置() {
        // 🔴 R21 的真 expr。夹具里 S01 声明了 client_name / report_users，
        //    而这份映射只绑了 total_price —— 那一节渲染出来恒为空，R21 对每一份报告恒判红。
        //    这就是 #115：闸 B 说 PASSED、模板发布成功，而用它出的报告永远定不了稿
        List<QlzgClosureFinding> findings = runStatic(scan(scalar("total_price")),
                mapping(entry("{{total_price}}", "total_price",
                        QlzgMappingBoundByEnum.AUTO_KEY, true)),
                QlzgReportTypeEnum.TECHNICAL,
                List.of(rule("R21", "BLOCK", 1, "SECTION",
                        "project.hasClientId && sections.S01.textLen > 0"
                                + " && !sections.S01.containsUnspecifiedThirdParty")));

        QlzgClosureFinding finding = onlyOfType(demandedSectionFindings(findings),
                QlzgClosureFindingTypeEnum.MISSING_RULE_DEMANDED_SECTION);
        assertTrue(finding.blocking(), "缺了它报告永远定不了稿，只能是阻断级");
        assertNull(finding.fieldKey(),
                "整节缺位置时报一条、fieldKey 留空：这一节声明了 2 个键，"
                        + "逐格报就把一个问题变成两条，而评估师要做的动作只有一个");
        assertTrue(finding.message().contains("R21"),
                "要点名是哪条规则要它 —— 评估师照着规则码能在复核规则页上看到名字与法条依据。"
                        + "实际是：" + finding.message());
        assertTrue(finding.message().contains("S01"), "要点名是哪一节：" + finding.message());
        assertTrue(finding.message().contains("client_name"),
                "要给出出路：这一节声明了哪些键、放进去任意一个就行。实际是：" + finding.message());
        assertTrue(finding.message().contains("章节树是发布那一刻冻结的快照"),
                "要说清为什么在作业台上补不出来 —— 不然评估师会一直在模板设计器里找那个入口。"
                        + "实际是：" + finding.message());
    }

    @Test
    @DisplayName("② 散文型的节只要有一格有位置就不报：textLen 是整节拼起来的")
    void 散文型的节有一格即可() {
        List<QlzgClosureFinding> findings = runStatic(scan(scalar("client_name")),
                mapping(entry("{{client_name}}", "client_name",
                        QlzgMappingBoundByEnum.AUTO_KEY, true)),
                QlzgReportTypeEnum.TECHNICAL,
                List.of(rule("R21", "BLOCK", 1, "SECTION", "sections.S01.textLen > 0")));

        assertTrue(demandedSectionFindings(findings).isEmpty(),
                "S01 声明了 2 个键，只放了 client_name 一个就够了："
                        + "textLen 读的是整节正文的拼接，而一份合法的机构模板完全可以只写一段。"
                        + "要求两格都放的话，那道闸拦下的是正常写法。实际是："
                        + demandedSectionFindings(findings));
    }

    @Test
    @DisplayName("② 事实型的节逐格报：R25 是四类依据的合取，缺三格就是三条阻断")
    void 事实型的节逐格报() {
        // 🔴 与上一条的差别不在措辞，在 expr 的形状：R25 是
        //    lawBasisPresent && standardBasisPresent && ownershipBasisPresent && pricingBasisPresent，
        //    四个布尔各由一格算出来。缺任意一格 = 那一个布尔恒 false = 整条恒 BLOCK，
        //    所以「放了 basis_law 一格」在这里【不】算有位置
        List<QlzgClosureFinding> findings = runStaticOn(parseSection(SECTION_SCHEMA_FACT_JSON),
                mapping(entry("{{basis_law}}", "basis_law",
                        QlzgMappingBoundByEnum.AUTO_KEY, true)),
                List.of(rule("R25", "BLOCK", 1, "SECTION",
                        "sections.S06.lawBasisPresent && sections.S06.standardBasisPresent"
                                + " && sections.S06.ownershipBasisPresent"
                                + " && sections.S06.pricingBasisPresent")));

        List<QlzgClosureFinding> demanded = demandedSectionFindings(findings);
        assertEquals(List.of("basis_standard", "basis_ownership", "basis_pricing"),
                demanded.stream().map(QlzgClosureFinding::fieldKey).toList(),
                "缺哪几格就报哪几格，顺序按 factBackedKeys 的声明序。实际是：" + demanded);
        for (QlzgClosureFinding finding : demanded) {
            assertTrue(finding.blocking());
            assertTrue(finding.message().contains("R25"), "实际是：" + finding.message());
            assertTrue(finding.message().contains("S06"), "实际是：" + finding.message());
        }
    }

    @Test
    @DisplayName("② 事实型的节四格都放齐了就一条不报")
    void 事实型的节放齐就不报() {
        List<QlzgClosureFinding> findings = runStaticOn(parseSection(SECTION_SCHEMA_FACT_JSON),
                mapping(entry("{{basis_law}}", "basis_law",
                                QlzgMappingBoundByEnum.AUTO_KEY, true),
                        entry("{{basis_standard}}", "basis_standard",
                                QlzgMappingBoundByEnum.AUTO_KEY, true),
                        entry("{{basis_ownership}}", "basis_ownership",
                                QlzgMappingBoundByEnum.AUTO_KEY, true),
                        entry("{{basis_pricing}}", "basis_pricing",
                                QlzgMappingBoundByEnum.AUTO_KEY, true)),
                List.of(rule("R25", "BLOCK", 1, "SECTION", "sections.S06.lawBasisPresent")));

        assertTrue(demandedSectionFindings(findings).isEmpty(),
                "实际是：" + demandedSectionFindings(findings));
    }

    @Test
    @DisplayName("② 提示级、停用、severity 写坏的规则都不要求位置")
    void 不拦人的规则不要求位置() {
        // 🔴 R27（sections.S09.textLen > 0）在种子里是 WARN。把它算进来的后果是
        //    「给委托方的短报告必须装下评估假设那一节」—— 那是把一条提示升成了一道硬闸，
        //    而 §8.2 那份清单里本来就有 S09，公共模板照样放它，两条路各管各的
        List<QlzgReviewRuleDO> rules = List.of(
                rule("R27", "WARN", 1, "SECTION", "sections.S01.textLen > 0"),
                rule("R28", "BLOCK", 0, "SECTION", "sections.S03.textLen > 0"),
                rule("R29", "BLOCK", null, "SECTION", "sections.S05.textLen > 0"),
                rule("R99", "BLOCKED", 1, "SECTION", "sections.S10.textLen > 0"));

        List<QlzgClosureFinding> findings = runStatic(
                new QlzgPlaceholderScanner.ScanResult(List.of()),
                QlzgFieldMapping.empty(), QlzgReportTypeEnum.TECHNICAL, rules);

        assertTrue(demandedSectionFindings(findings).isEmpty(), "实际是：" + findings);
    }

    @Test
    @DisplayName("② 判据是 expr 里写了什么，不是 target_kind 那一列")
    void targetKind不参与判定() {
        // 🔴 两个方向都要钉：R17 是库里真实的一条，target_kind = SECTION
        //    而 expr 读的是 materials.* —— 按列筛会把它算进来；
        //    反过来一条 target_kind = REPORT 而 expr 读 sections.S01 的规则会被漏掉，
        //    而那一节的位置仍然没人要（那才是有害的方向）
        List<QlzgClosureFinding> findings = runStatic(
                new QlzgPlaceholderScanner.ScanResult(List.of()),
                QlzgFieldMapping.empty(), QlzgReportTypeEnum.TECHNICAL,
                List.of(
                        rule("R17", "BLOCK", 1, "SECTION",
                                "materials.missingUndisclosedCount == 0"),
                        rule("R90", "BLOCK", 1, "REPORT", "sections.S01.textLen > 0")));

        List<QlzgClosureFinding> demanded = demandedSectionFindings(findings);
        assertEquals(1, demanded.size(), "实际是：" + demanded);
        assertTrue(demanded.get(0).message().contains("R90"),
                "报的是那条真读了章节正文的，不是那条 target_kind 恰好写着 SECTION 的。"
                        + "实际是：" + demanded.get(0).message());
    }

    @Test
    @DisplayName("② 规则要的章节码不在这个品类的树里时跳过，不报")
    void 规则要的节不在树里就跳过() {
        // 🔴 R20 是抵押品类专属的（expr 前半段就是那句 categoryCode != 的自守卫），
        //    而设备品类的树里没有 S07A。为它报一条「S07A 缺位置」的话，
        //    那个品类的每一份模板都发布不了，而报错指着一个品类管理页上找不到的章节码
        List<QlzgClosureFinding> findings = runStatic(
                new QlzgPlaceholderScanner.ScanResult(List.of()),
                QlzgFieldMapping.empty(), QlzgReportTypeEnum.TECHNICAL,
                List.of(rule("R20", "BLOCK", 1, "SECTION",
                        "category.categoryCode != 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'"
                                + " || (sections.S07A.textLen > 0 && sections.S07B.textLen > 0)")));

        assertTrue(demandedSectionFindings(findings).isEmpty(), "实际是：" + findings);
    }

    /**
     * 🔴 单独暴露的那一份与 {@code runStatic} 里那一道必须给出<b>同一个答案</b>
     *
     * <p>{@link QlzgTemplateGateB#ruleDemandedSectionFindings} 存在的唯一理由是
     * 「不想为了一句 yes/no 去对象存储拉字节」—— 调用方是启动期那个
     * 「平台公共模板过不了今天的闸 B 就重发一版」的判定，它的三个输入
     * 一个是模板行上的 {@code json} 列、两个已随品类事实装载好了。
     * 它要是另写一遍比对逻辑，两份判据漂开的话，「启动时认为要重发」与
     * 「发布时闸 B 认不认」就成了两个答案 —— 而那正是 #115 本身的形状
     */
    @Test
    @DisplayName("② 单独暴露的那一份与 runStatic 里那一道给出同一个答案")
    void 单独暴露的判据与runStatic一致() {
        List<QlzgReviewRuleDO> rules = List.of(
                // 🔴 S07A 不在夹具的树里，所以这一条按「不在树里就跳过」不贡献发现；
                //    R90 的 target_kind 是 REPORT 而 expr 读了 S01，贡献一条
                rule("R20", "BLOCK", 1, "SECTION", "sections.S07A.textLen > 0"),
                rule("R90", "BLOCK", 1, "REPORT", "sections.S01.textLen > 0"));
        QlzgFieldMapping mapping = mapping(entry("{{total_price}}", "total_price",
                QlzgMappingBoundByEnum.AUTO_KEY, true));

        List<QlzgClosureFinding> viaRunStatic = demandedSectionFindings(runStatic(
                new QlzgPlaceholderScanner.ScanResult(List.of()),
                mapping, QlzgReportTypeEnum.TECHNICAL, rules));
        List<QlzgClosureFinding> standalone = QlzgTemplateGateB.ruleDemandedSectionFindings(
                mapping, sectionSchema(), rules);

        assertEquals(viaRunStatic, standalone);
        // 🔴 两份都是空的话上面那句比对恒绿、什么都没钉住
        assertFalse(standalone.isEmpty(), "夹具应当让这一道报出 S01 缺位置");
        assertEquals(standalone,
                QlzgTemplateGateB.ruleDemandedSectionFindings(null, sectionSchema(), rules),
                "null 映射按「全部未映射」判，与 runStatic 里那一句 effective 的处理一致");
    }

    // ==================== ③ 渲染预演 ====================

    @Test
    @DisplayName("③ 渲染成功但产物里还留着占位符：按【出现次数】计，不去重")
    void 渲染残留按出现次数计() throws Exception {
        // 🔴 名字里有连字符 → poi-tl 静默跳过 → 渲染【成功】、纸上原样留着。
        //    这一份是闸 B ③ 存在的全部理由：光看渲染成没成，它会被判成 PASSED
        byte[] docx = docxOf("权利类型：{{right-type}}。", "复核：{{right-type}}。",
                "评估总价：{{total_price}}元。");
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);

        QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(docx, scan,
                mapping(entry("{{total_price}}", "total_price",
                        QlzgMappingBoundByEnum.AUTO_KEY, true)),
                paramSchema(), sectionSchema());

        assertTrue(rehearsal.success(), "渲染本身是成功的：" + rehearsal.failureReason());
        assertNotNull(rehearsal.renderedBytes());
        List<QlzgClosureFinding> residuals = rehearsal.findings().stream()
                .filter(item -> item.type() == QlzgClosureFindingTypeEnum.RENDER_RESIDUAL).toList();
        assertEquals(2, residuals.size(),
                "同一个残留占位符印 2 次就是 2 条：评估师要在 Word 里改的是 2 处，"
                        + "只告诉他「有这么个东西」等于没告诉。实际是：" + residuals);
        for (QlzgClosureFinding finding : residuals) {
            assertTrue(finding.blocking());
            assertTrue(finding.message().contains("原样印在交付给委托方的报告上"),
                    "要说清后果的严重性，那是法定报告。实际是：" + finding.message());
        }
        assertFalse(rehearsal.findings().stream()
                        .anyMatch(item -> item.message().contains("total_price")),
                "绑对了的字段不该被报成残留");
    }

    @Test
    @DisplayName("③ 模板字节读不回来判 RENDER_FAILED，且【不带】产物字节")
    void 渲染失败不带产物() throws Exception {
        byte[] docx = docxOf("评估总价：{{total_price}}元。");
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);

        // 🔴 传空字节：模拟「模板行有 file_id，而存储里那个文件被截断了」。
        //    这是生产上真会出现的一种失败（跨租户读不到、直传没落地），
        //    它必须落成一条 FAILED 明细，而不是一个 500
        QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(new byte[0], scan,
                QlzgFieldMapping.empty(), paramSchema(), sectionSchema());

        assertFalse(rehearsal.success());
        assertNull(rehearsal.renderedBytes(),
                "失败就不能带产物字节：调用方漏判 success 会把半个文件存进归档，"
                        + "而它在版本列表上与渲对的那一版长得一样");
        assertNotNull(rehearsal.failureReason());
        QlzgClosureFinding finding = onlyOfType(rehearsal.findings(),
                QlzgClosureFindingTypeEnum.RENDER_FAILED);
        assertTrue(finding.blocking());
        assertTrue(finding.message().contains(rehearsal.failureReason()),
                "明细里的原因与 failureReason 必须是同一句话，两处各写一份会漂开");
    }

    @Test
    @DisplayName("三道的发现清单汇成一个结论：有阻断即 FAILED，阻断数只数阻断项")
    void 三道汇成一个结论() {
        QlzgFieldMapping.Entry withReason = entry("{{client_name}}", null, null, false);
        withReason.setUnmappedReason("本节由评估师手工撰写");
        List<QlzgClosureFinding> findings = runStatic(
                scan(scalar("client_name"), scalar("total_price")),
                mapping(withReason, entry("{{total_price}}", "total_price",
                        QlzgMappingBoundByEnum.AUTO_KEY, true)),
                QlzgReportTypeEnum.TECHNICAL);

        QlzgClosureResult result = QlzgClosureResult.of(findings);
        assertEquals(QlzgPlaceholderClosureStatusEnum.FAILED, result.status());
        assertEquals(6, findings.size(),
                "1 条建议级（填了原因的未映射）+ 5 条缺必填（building_area / cert_no / built_year"
                        + " / usage / base_date）。实际是：" + findings);
        assertEquals(5, result.blockingCount(),
                "报错文本里那个数只数阻断项：把建议级也算进去的话，评估师按着数字去改，"
                        + "改完发现数字没变小，他会认为平台在骗他");
        assertEquals(QlzgClosureFindingTypeEnum.MISSING_REQUIRED_FIELD,
                result.firstBlocking().type(), "第一条阻断项供「一次只报一个错」的抛出路径用");
        assertTrue(result.summarize(2).contains("…（共 5 条"),
                "截断而不是全列：全塞进报错的话评估师看到的是一屏 JSON");
    }

    // ==================== 夹具与工具 ====================

    /**
     * 🔴 默认<b>不带规则</b>：上面那些用例查的是 ①②③ 里与规则无关的那一半，
     * 而带上一批 BLOCK 规则会让每条 {@code assertEquals(n, findings.size())} 都要多解释一层
     * 「这几条是哪来的」。规则那一半由 {@code #规则要的章节} 那组用例单独钉
     */
    private static List<QlzgClosureFinding> runStatic(QlzgPlaceholderScanner.ScanResult scan,
                                                      QlzgFieldMapping mapping,
                                                      QlzgReportTypeEnum reportType) {
        return runStatic(scan, mapping, reportType, List.of());
    }

    private static List<QlzgClosureFinding> runStatic(QlzgPlaceholderScanner.ScanResult scan,
                                                      QlzgFieldMapping mapping,
                                                      QlzgReportTypeEnum reportType,
                                                      List<QlzgReviewRuleDO> rules) {
        return QlzgTemplateGateB.runStatic(scan, mapping, paramSchema(), sectionSchema(),
                reportType, rules);
    }

    private static List<QlzgClosureFinding> runStaticOn(QlzgSectionSchema schema,
                                                        QlzgFieldMapping mapping,
                                                        List<QlzgReviewRuleDO> rules) {
        return QlzgTemplateGateB.runStatic(scan(), mapping, paramSchema(), schema,
                QlzgReportTypeEnum.TECHNICAL, rules);
    }

    private static QlzgReviewRuleDO rule(String ruleCode, String severity, Integer enabled,
                                         String targetKind, String expr) {
        QlzgReviewRuleDO rule = new QlzgReviewRuleDO();
        rule.setRuleCode(ruleCode);
        rule.setSeverity(severity);
        rule.setEnabled(enabled);
        rule.setTargetKind(targetKind);
        rule.setExpr(expr);
        return rule;
    }

    private static List<QlzgClosureFinding> demandedSectionFindings(
            List<QlzgClosureFinding> findings) {
        return findings.stream()
                .filter(item -> item.type()
                        == QlzgClosureFindingTypeEnum.MISSING_RULE_DEMANDED_SECTION)
                .toList();
    }

    private static List<QlzgParamSchemaItem> paramSchema() {
        try {
            return MAPPER.readValue(PARAM_SCHEMA_JSON, ITEM_LIST);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static QlzgSectionSchema sectionSchema() {
        return parseSection(SECTION_SCHEMA_JSON);
    }

    /**
     * 🔴 走 {@code parse(Map)} 而不是 {@code parseJson(String)}：后者用 {@code JsonUtils}，
     * 而 {@code JsonUtils} 的 mapper 要 Spring 装好才有，纯单测里是空的
     */
    private static QlzgSectionSchema parseSection(String json) {
        try {
            return QlzgSectionSchema.parse(
                    MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
                    }));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static QlzgPlaceholderScanner.ScanResult scan(QlzgPlaceholder... items) {
        return new QlzgPlaceholderScanner.ScanResult(List.of(items));
    }

    private static QlzgPlaceholder scalar(String name) {
        return new QlzgPlaceholder("{{" + name + "}}", QlzgPlaceholder.SIGN_TEXT, name,
                "正文第 1 段", true, List.of(), null);
    }

    /** 中文占位符：评估师在自己的 Word 里写的就是这种 */
    private static QlzgPlaceholder chinese(String name) {
        return new QlzgPlaceholder("{{" + name + "}}", QlzgPlaceholder.SIGN_TEXT, name,
                "正文第 2 段", true, List.of(), null);
    }

    private static QlzgFieldMapping.Entry entry(String placeholder, String fieldKey,
                                                QlzgMappingBoundByEnum boundBy, boolean confirmed) {
        return QlzgFieldMapping.of(placeholder, QlzgPlaceholder.SIGN_TEXT, fieldKey, boundBy,
                confirmed);
    }

    private static QlzgFieldMapping mapping(QlzgFieldMapping.Entry... entries) {
        QlzgFieldMapping mapping = QlzgFieldMapping.empty();
        for (QlzgFieldMapping.Entry entry : entries) {
            mapping.put(entry);
        }
        return mapping;
    }

    private static QlzgClosureFinding onlyOfType(List<QlzgClosureFinding> findings,
                                                 QlzgClosureFindingTypeEnum type) {
        List<QlzgClosureFinding> matched = new ArrayList<>();
        for (QlzgClosureFinding finding : findings) {
            if (finding.type() == type) {
                matched.add(finding);
            }
        }
        assertEquals(1, matched.size(),
                "期望恰好一条 " + type + "，实际全部发现是：" + findings);
        return matched.get(0);
    }

    private static List<String> keys(List<QlzgParamSchemaItem> items) {
        return items.stream().map(QlzgParamSchemaItem::getKey).toList();
    }

    private static byte[] docxOf(String... paragraphs) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String text : paragraphs) {
                doc.createParagraph().createRun().setText(text);
            }
            return QlzgDocxIo.toBytes(doc);
        }
    }

    private static QlzgPlaceholderScanner.ScanResult scanRoundTripped(byte[] docx) throws Exception {
        try (XWPFDocument reopened = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return QlzgPlaceholderScanner.scan(reopened);
        }
    }

}
