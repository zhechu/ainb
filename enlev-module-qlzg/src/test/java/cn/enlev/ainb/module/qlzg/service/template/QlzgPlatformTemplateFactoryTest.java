package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgPlatformTemplateFactory} 的行为钉
 *
 * <h3>🔴 本测试最重要的那一条是「预置模板能通过平台自己的闸 B」</h3>
 * 见 {@link #技术报告预置模板通过闸B三道()}。它不是「测一下生成器没崩」，
 * 而是钉住 §11.17.4 来源 ③（「从公共模板复制为机构模板再改」，V5 标成「要做得最顺」）
 * 的<b>第一步能不能走通</b>：一份通不过闸 B 的预置模板，复制过去也发布不了，
 * 而评估师会认为是自己的操作错了。
 *
 * <h3>🔴 夹具刻意复刻了实产品类的三个「反直觉」事实</h3>
 * <ol>
 * <li><b>章节声明的字段大多不在 {@code param_schema} 里</b>（实测 70 个里 55 个）：
 *     夹具里 {@code client_name} / {@code subject_desc} / {@code amount_in_words}
 *     / {@code seal} 都是这种。它们<b>是</b>合法字段（§10.4：两本字典的并集），
 *     所以渲染出来必须是正文样例、<b>不能</b>是「【未知字段】」；</li>
 * <li><b>有必填字段不被任何章节声明</b>（实测 4 个：{@code built_year} / {@code city_code}
 *     / {@code district_code} / {@code usage}）：夹具里是 {@code built_year} 与 {@code usage}，
 *     它们必须落到补位节 {@code S99} 里，否则闸 B ② 会红；</li>
 * <li><b>{@code PARAM} scope 的必填项不参与反向检查</b>：夹具里是
 *     {@code capitalization_rate}，它只出现在 S07-2，而结果报告不含 S07。</li>
 * </ol>
 *
 * <h3>🔴 与扫描器测试同一条纪律：产物一律<b>写出去再读回来</b>才检查</h3>
 * {@code doc.createHeader(...)} 之后不序列化就调 {@code getHeaderList()} 拿到的是空清单，
 * 于是「页眉里的 {{org_name}} 扫到了没有」这个问题会得到一个生产上不会出现的假答案。
 *
 * @author 走进新时代
 */
class QlzgPlatformTemplateFactoryTest {

    private static final TypeReference<List<QlzgParamSchemaItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    /**
     * 🔴 用裸 {@link ObjectMapper}，与 {@code QlzgParamSchemaItemTest} 同一个理由：
     * 走 setter 会绕过整个属性发现机制，而 {@code JsonUtils} 的 mapper 要 Spring 装好才有
     */
    private static final ObjectMapper MAPPER = new ObjectMapper();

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

    @Test
    @DisplayName("技术报告预置模板通过闸 B 三道")
    void 技术报告预置模板通过闸B三道() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        QlzgTemplateAutoMapper.AutoMapResult mapped = QlzgTemplateAutoMapper.map(
                scan, paramSchema(), sectionSchema(), null);

        List<QlzgClosureFinding> staticFindings = QlzgTemplateGateB.runStatic(
                scan, mapped.mapping(), paramSchema(), sectionSchema(),
                QlzgReportTypeEnum.TECHNICAL, List.of());
        List<QlzgClosureFinding> blocking = staticFindings.stream()
                .filter(QlzgClosureFinding::blocking).toList();
        assertTrue(blocking.isEmpty(),
                "平台自己出的预置模板通不过平台自己的闸 B：" + blocking);

        QlzgTemplateGateB.Rehearsal rehearsal = QlzgTemplateGateB.runRehearsal(
                docx, scan, mapped.mapping(), paramSchema(), sectionSchema());
        assertTrue(rehearsal.success(), "样例渲染失败：" + rehearsal.failureReason());
        assertTrue(rehearsal.findings().isEmpty(),
                "渲染产物里留着占位符：" + rehearsal.findings());
    }

    @Test
    @DisplayName("结果报告预置模板也通过闸 B，且不含方法子节与两张表")
    void 结果报告预置模板通过闸B且不含测算内容() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.RESULT).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        Set<String> names = scan.distinct().stream()
                .map(QlzgPlaceholder::name).collect(Collectors.toSet());

        assertFalse(names.contains(QlzgTemplateModelKeys.TABLE_CASE),
                "结果报告是给委托方的短报告，不放案例对比表");
        assertFalse(names.contains(QlzgTemplateModelKeys.TABLE_CALC),
                "结果报告不放测算过程表");
        assertFalse(names.contains("capitalization_rate"),
                "S07 在结果报告的章节清单里，而它的五个方法子节不在 —— §8.2 line 3004 把"
                        + "「节点 7 的子树展开」划给了技术报告（⑦），capitalization_rate 只由 S07-2 声明");
        assertTrue(names.contains("total_price"), "评估总价是结果报告的核心，必须在");

        QlzgTemplateAutoMapper.AutoMapResult mapped = QlzgTemplateAutoMapper.map(
                scan, paramSchema(), sectionSchema(), null);
        List<QlzgClosureFinding> blocking = QlzgTemplateGateB.runStatic(
                        scan, mapped.mapping(), paramSchema(), sectionSchema(),
                        QlzgReportTypeEnum.RESULT, List.of()).stream()
                .filter(QlzgClosureFinding::blocking).toList();
        assertTrue(blocking.isEmpty(), "结果报告预置模板通不过闸 B：" + blocking);
    }

    @Test
    @DisplayName("没有任何章节声明的必填字段落到补位节，否则闸 B 反向会红")
    void 必填字段无章节声明时补位() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        Set<String> names = scanRoundTripped(docx).distinct().stream()
                .map(QlzgPlaceholder::name).collect(Collectors.toSet());

        assertTrue(names.contains("built_year"),
                "built_year 是必填的 SUBJECT_ATTR，而夹具里没有任何章节声明它 —— 必须补位");
        assertTrue(names.contains("usage"), "usage 同理");
        assertTrue(text(docx).contains(QlzgPlatformTemplateFactory.FALLBACK_SECTION_CODE
                        + " " + QlzgPlatformTemplateFactory.FALLBACK_SECTION_TITLE),
                "补位节要有自己的标题，否则评估师复制过去之后看不出这几行是可以搬走的");

        // 🔴 补位不是「多塞几个字段」的托词：夹具里 land_area 是【非必填】的，
        //    它不该被补进来（塞进来就等于替机构决定了一份报告要写什么）
        assertFalse(names.contains("land_area"), "非必填字段不补位");
    }

    @Test
    @DisplayName("页眉带机构名与报告编号、标题带报告名、页脚是 Word 的 PAGE 域")
    void 页眉页脚与标题() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        Map<String, String> locationOf = scan.distinct().stream()
                .collect(Collectors.toMap(QlzgPlaceholder::name, QlzgPlaceholder::location,
                        (a, b) -> a));

        assertEquals("页眉第 1 段", locationOf.get(QlzgTemplateModelKeys.REPORT_ORG_NAME),
                "页眉里的占位符扫不到 = 平台自己管的那一部分没进闸 B");
        assertEquals("页眉第 1 段", locationOf.get(QlzgTemplateModelKeys.REPORT_NO));
        assertTrue(locationOf.containsKey(QlzgTemplateModelKeys.REPORT_TITLE));
        assertTrue(locationOf.containsKey(QlzgTemplateModelKeys.IMAGE_SEAL),
                "D15⑥：模板声明了公章位、发布不许报错、导出留空");
        assertTrue(locationOf.containsKey(QlzgTemplateModelKeys.IMAGE_SIGN));
        assertFalse(locationOf.containsKey(QlzgTemplateModelKeys.IMAGE_QIFENG),
                "骑缝章的位置在页边距上，而页边距 §11.17.1 划给「平台不管」，它归 I30");

        // 🔴 页脚的 PAGE 域【不能】被当成占位符：它由 Word 自己算，
        //    被扫到的话闸 B 会要求给它绑一个字段，而没有任何字段能给出「第几页」
        String footerText = text(docx);
        assertFalse(footerText.contains("{{PAGE}}"));
        assertFalse(footerText.contains("{{page"));
        assertTrue(footerText.contains("第 "), "页脚要有「第 N 页」的字样");
    }

    @Test
    @DisplayName("四种语法里用了三种：标量、表格、图片；刻意不用区块对")
    void 语法覆盖() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        List<QlzgPlaceholder> distinct = scanRoundTripped(docx).distinct();

        assertTrue(distinct.stream().anyMatch(QlzgPlaceholder::isTable), "缺表格语法");
        assertTrue(distinct.stream().anyMatch(QlzgPlaceholder::isImage), "缺图片语法");
        assertTrue(distinct.stream().anyMatch(p -> QlzgPlaceholder.SIGN_TEXT.equals(p.sign())),
                "缺标量语法");
        assertTrue(distinct.stream().noneMatch(QlzgPlaceholder::isBlock),
                "区块对的意思是「章节由数据决定」，而 §11.17.1 把章节存在与顺序划给平台管");

        // 🔴 两张表都要在，且各自落在对的那一节：案例对比表跟着市场比较法，
        //    测算过程表跟着评估结论。位置错了的话，读报告的人看到的是一张没有上下文的表
        String text = text(docx);
        assertTrue(text.indexOf("S07-1 市场比较法") < text.indexOf("{{#case_table}}"),
                "案例对比表要在市场比较法一节里");
        assertTrue(text.indexOf("{{#case_table}}") < text.indexOf("S10 评估结论"),
                "案例对比表不能跑到评估结论之后");
        assertTrue(text.indexOf("S10 评估结论") < text.indexOf("{{#calc_table}}"),
                "测算过程表要在评估结论一节里");
    }

    @Test
    @DisplayName("渲染出来的正文里不出现「未映射」与「未知字段」")
    void 预演产物不含未映射标记() throws Exception {
        byte[] docx = build(QlzgReportTypeEnum.TECHNICAL).docx();
        QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(docx);
        QlzgFieldMapping mapping = QlzgTemplateAutoMapper.map(
                scan, paramSchema(), sectionSchema(), null).mapping();

        byte[] rendered = QlzgTemplateGateB.runRehearsal(
                docx, scan, mapping, paramSchema(), sectionSchema()).renderedBytes();
        assertNotNull(rendered);
        String text = text(rendered);

        // 🔴 这一条钉的是 QlzgSampleRenderModel 的一个真缺陷：
        //    section_schema 声明的 70 个键里有 55 个不在 param_schema 里，
        //    只查 param_schema 的话预置模板的预览会满纸「【未知字段】client_name」，
        //    而它是 §10.4 认可的合法字段
        assertFalse(text.contains("【未知字段】"),
                "章节声明、但 param_schema 里没有的字段被当成了未知字段");
        assertFalse(text.contains("【未映射】"),
                "预置模板的占位符全部与 field_key 同名，自动映射应该 100% 绑上");

        // 🔴 反过来也要钉：真映射上了的字段要有【类型化】的样例值，
        //    不然「不出现未知字段」只是因为它把所有东西都渲成了同一段散文
        assertTrue(text.contains("建筑面积（㎡）：50000.50"),
                "DECIMAL 要按 range 取中值、按 scale 收尾，单位由模板携带");
        assertTrue(text.contains("资本化率："), "% 单位刻意不拼进标签，换算在展示侧（I4-d）");
        assertFalse(text.contains("资本化率（%）"), "单位出现两次是一个用户看得见的瑕疵");
        assertTrue(text.contains("规划用途：住宅"), "ENUM 取第一个合法选项");
        assertTrue(text.contains("评估基准日：2026年01月01日"), "DATE 是写死的常量，不能是当前日期");
        assertTrue(text.contains("这里是样例正文"),
                "章节声明、param_schema 里没有的那些字段（夹具里的 client_name / subject_desc）"
                        + "要给一段接近真实长度的正文样例，而不是一个两三个字的短串");
    }

    @Test
    @DisplayName("buildAll 只出 docx 那两档，CALC_SHEET 走 Excel 路径不算")
    void buildAll只出两份() {
        List<QlzgPlatformTemplateFactory.Preset> presets =
                QlzgPlatformTemplateFactory.buildAll(paramSchema(), sectionSchema(), Set.of());
        assertEquals(2, presets.size(), "MVP 交付 2 份：技术报告与结果报告");
        assertEquals(QlzgReportTypeEnum.TECHNICAL, presets.get(0).reportType());
        assertEquals(QlzgReportTypeEnum.RESULT, presets.get(1).reportType());
        for (QlzgPlatformTemplateFactory.Preset preset : presets) {
            assertTrue(preset.docx().length > 0, preset.reportType() + " 的产物是空的");
        }
    }

    @Test
    @DisplayName("测算成果表这一档不给 docx 模板，硬生成要抛")
    void 测算成果表不从docx渲染() {
        assertThrows(IllegalArgumentException.class,
                () -> QlzgPlatformTemplateFactory.build(
                        QlzgReportTypeEnum.CALC_SHEET, paramSchema(), sectionSchema(), Set.of()));
        assertThrows(IllegalArgumentException.class,
                () -> QlzgPlatformTemplateFactory.build(
                        QlzgReportTypeEnum.TECHNICAL, paramSchema(), null, Set.of()));
    }

    // ==================== 规则要的那几节（#115 的前一半） ====================

    @Test
    @DisplayName("拦截规则点名要的节，结果报告跟着长出位置 —— 两份清单取并集")
    void 结果报告按规则要的节长出位置() throws Exception {
        // 🔴 夹具里没有 S06/S07A/S07B/S09，于是拿一个树里真有的子节来钉这条并集：
        //    机构自建一条读 sections.S07_1 的 BLOCK 规则时，公共模板要跟着长出 S07-1，
        //    而不是又一次「闸 B 说要、工厂没放」（那就是 #115 本身的形状）
        Set<String> names = namesOf(QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.RESULT, paramSchema(), sectionSchema(), Set.of("S07-1")).docx());

        assertTrue(names.contains("comparable_cases"),
                "S07-1 声明的两个键都要有位置，缺一个那一节的正文就少一段");
        assertTrue(names.contains("comparison_result"));
        assertFalse(names.contains("capitalization_rate"),
                "只长被点名的那一节，不要把整棵子树一起拉进来");
        assertFalse(names.contains(QlzgTemplateModelKeys.TABLE_CASE),
                "🔴 案例对比表是【技术报告】的东西（writeTable 对 RESULT 直接返回）："
                        + "长出 S07-1 这一节的正文，不等于把测算过程也搬进给委托方的短报告");
    }

    @Test
    @DisplayName("技术报告本来就放整棵树，规则清单对它没有任何影响")
    void 技术报告不受规则清单影响() throws Exception {
        Set<String> without = namesOf(build(QlzgReportTypeEnum.TECHNICAL).docx());
        Set<String> with = namesOf(QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.TECHNICAL, paramSchema(), sectionSchema(),
                Set.of("S07-2", "S13")).docx());

        assertEquals(without, with,
                "技术报告的判据是「整棵树」，把规则清单也并进去的话，"
                        + "同一条规则启停一次就会改动产物字节，而版本行是不可变的");
    }

    @Test
    @DisplayName("规则要的章节码不在这个品类的树里时，如实跳过、不炸")
    void 规则要的节不在树里就跳过() throws Exception {
        // 🔴 抵押专属的 R20 要 S07A/S07B，而设备品类的树里没有这两节。
        //    为它生成结果报告时不能抛（那会让整个品类的预置模板生成失败），
        //    也不能凭空造一节出来（章节树是品类的事实，不是工厂能补的）
        Set<String> names = namesOf(QlzgPlatformTemplateFactory.build(
                QlzgReportTypeEnum.RESULT, paramSchema(), sectionSchema(),
                Set.of("S06", "S07A", "NOT_A_SECTION_CODE")).docx());

        assertFalse(names.contains("basis_law"), "S06 不在夹具的树里，一个键也不该出现");
        assertTrue(names.contains("total_price"), "跳过不该连带把该选的节也丢掉");
    }

    // ==================== 夹具与工具 ====================

    private static QlzgPlatformTemplateFactory.Preset build(QlzgReportTypeEnum type) {
        return QlzgPlatformTemplateFactory.build(type, paramSchema(), sectionSchema(), Set.of());
    }

    private static Set<String> namesOf(byte[] docx) throws Exception {
        return scanRoundTripped(docx).distinct().stream()
                .map(QlzgPlaceholder::name).collect(Collectors.toSet());
    }

    private static List<QlzgParamSchemaItem> paramSchema() {
        try {
            return MAPPER.readValue(PARAM_SCHEMA_JSON, ITEM_LIST);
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

    private static QlzgPlaceholderScanner.ScanResult scanRoundTripped(byte[] docx) throws Exception {
        try (XWPFDocument reopened = new XWPFDocument(new ByteArrayInputStream(docx))) {
            return QlzgPlaceholderScanner.scan(reopened);
        }
    }

    private static String text(byte[] docx) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            return extractor.getText();
        }
    }

}
