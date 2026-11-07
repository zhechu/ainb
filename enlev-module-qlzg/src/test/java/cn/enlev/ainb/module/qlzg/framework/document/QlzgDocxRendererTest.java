package cn.enlev.ainb.module.qlzg.framework.document;

import com.deepoove.poi.data.PictureType;
import com.deepoove.poi.data.Pictures;
import com.deepoove.poi.data.Tables;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyles;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTUnderline;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgDocxRenderer} 的行为钉
 *
 * <h3>🔴 与 {@link QlzgPlaceholderScannerTest} 一样，这里钉的是<b>实测行为</b>而不是设计意图</h3>
 * 七条最有价值的实测：
 * <ol>
 * <li>缺键被<b>清空</b>（{@code ClearHandler}），纸上不留痕迹 ——
 *     所以「渲染成功 + 残留为空」<b>推不出</b>「数据齐全」，见
 *     {@link #模型里缺的键被清空于是残留扫描发现不了它()}。</li>
 * <li>给 {@code {{#x}}} 喂 String 会<b>整份失败</b>，而失败原因里点得出那个占位符 ——
 *     这是「渲染模型必须按符号构造」的依据。</li>
 * <li>语法不合法的占位符（连字符、空格、少一个右括号）<b>渲染后原样留在纸上</b>，
 *     且渲染本身<b>成功</b>。这是闸 B 第 ③ 道必须以「渲染后重扫」为准的全部理由：
 *     光看渲染成没成，这种模板会被判成 PASSED。</li>
 * <li>页眉、页脚、表格单元格里的占位符<b>都会被渲染</b>，不只是正文。</li>
 * <li>{@link QlzgPlaceholderScanner#scan} <b>会就地重写 run 结构</b>
 *     （文字一个字不变，但加粗 / 倾斜被重新分配到别的 run 上）——
 *     所以<b>扫过的文档绝不能存回去</b>：那等于平台悄悄改了评估师排好的版式。
 *     本仓的 API 形状（{@code scan} 收文档、{@code render} 收字节）已经把这条路堵死了，
 *     见 {@link #扫描改动run结构但不改文字()}。</li>
 * <li>「字面量 + 占位符」共处一个 run 时，poi-tl 切 run 会给切出来的每一段都
 *     <b>凭空加上下划线</b>（机制见 {@link QlzgDocxUnderlineRepair}）。
 *     渲染器在写出前把它摘掉，但<b>只摘没有 {@code w:val} 的那些</b> ——
 *     带 {@code w:val} 的是评估师自己排的，剥掉就是替他改版式，
 *     见 {@link #标签与占位符同run不会多出下划线()}、
 *     {@link #模板自己排的下划线保留()}、{@link #模板有裸下划线时跳过复原()}。</li>
 * <li>同一个切 run 动作还会把源 run 上的<b>显式关闭</b>（{@code <w:b w:val="off"/>}）
 *     丢在克隆出来的那几段上（机制同上，只是这一半<b>没有修</b>）。
 *     丢得看不看得见取决于 {@code word/styles.xml}：本仓平台模板<b>没有</b>这个部件，
 *     加粗默认就是关，纸上毫无差别；评估师自带模板一旦有样式把加粗打开就会真的变粗。
 *     渲染器因此只在<b>两个条件同时成立</b>时打一条 WARN，
 *     见 {@link #样式表打开加粗时探得出显式关闭会丢()}、
 *     {@link #没有样式表时不报()}、{@link #样式表没打开任何属性时不报()}。</li>
 * </ol>
 *
 * @author 走进新时代
 */
class QlzgDocxRendererTest {

    /**
     * 「有 {@code <w:u>} 但不带 {@code w:val}」的标记文本
     *
     * <p>🔴 按 OOXML，{@code <w:u>} 不带 {@code w:val} 时默认就是 {@code single}，
     * 所以这种 run <b>会画出下划线</b>，而它正是 poi-tl 造出来的那一种。
     */
    private static final String 裸U = "裸u（会画线）";

    @Test
    @DisplayName("正文、页眉、页脚、表格里的占位符都被替换，产物里一个 {{ 都不剩")
    void 各处占位符都被渲染() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "估价对象建筑面积为{{building_area}}平方米。");
            XWPFTable table = doc.createTable(1, 2);
            table.getRow(0).getCell(1).setText("{{total_price}}");
            doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun()
                    .setText("报告编号：{{report_no}}");
            doc.createFooter(HeaderFooterType.DEFAULT).createParagraph().createRun()
                    .setText("第 {{page_no}} 页");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("building_area", "128.60");
        model.put("total_price", "壹佰万元整");
        model.put("report_no", "QLZG-2026-001");
        model.put("page_no", "3");
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        assertNotNull(outcome.bytes());
        String text = allText(outcome.bytes());
        assertTrue(text.contains("128.60"), text);
        assertTrue(text.contains("壹佰万元整"), text);
        assertTrue(text.contains("QLZG-2026-001"), text);
        assertTrue(text.contains("第 3 页"), text);
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty());
    }

    @Test
    @DisplayName("缺键被清空而不是原样留着——渲染成功且残留为空，推不出数据齐全")
    void 模型里缺的键被清空于是残留扫描发现不了它() throws Exception {
        byte[] template = bytesOf(doc -> paragraph(doc, "权利类型：{{right_type}}。"));

        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, new HashMap<>());

        assertTrue(outcome.success(), outcome.failureReason());
        String text = allText(outcome.bytes());
        assertFalse(text.contains("{{right_type}}"), "ClearHandler 会把它清空，不是留着");
        assertTrue(text.contains("权利类型："), "占位符周围的文字要留住，只清掉占位符本身");
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty(),
                "清空之后纸上没有残留可扫——所以「忘了给值」这道缺陷渲染器发现不了，"
                        + "只能靠闸 B 的①②两道静态校验");
    }

    @Test
    @DisplayName("给表格符号喂 String 会整份失败，原因里点得出那个占位符")
    void 表格符号喂错类型整份失败() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "下面是案例对比表：");
            paragraph(doc, "{{#case_table}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("case_table", "这是一段字符串，不是 TableRenderData");
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertFalse(outcome.success());
        assertNull(outcome.bytes(), "失败就不能带产物字节，否则漏判 success 会把半个文件存进归档");
        assertNotNull(outcome.failureReason());
        assertTrue(outcome.failureReason().contains("case_table"),
                "原因要点名是哪个占位符，否则评估师面对一份 40 页的模板无从下手。实际是："
                        + outcome.failureReason());
    }

    @Test
    @DisplayName("符号给对了就渲得出来——表格与图片各有各的数据类型")
    void 符号给对了就能渲染() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "{{#case_table}}");
            paragraph(doc, "{{@seal_image}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("case_table", Tables.of(new String[][]{{"案例", "单价"}, {"A", "12000"}}).create());
        model.put("seal_image", Pictures
                .ofBufferedImage(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), PictureType.PNG)
                .size(8, 8).create());
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        String text = allText(outcome.bytes());
        assertTrue(text.contains("12000"), text);
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty());
    }

    @Test
    @DisplayName("语法不合法的占位符渲染「成功」但原样留在纸上——闸 B 第③道必须以重扫为准")
    void 语法不合法的占位符渲染后仍在纸上() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "{{building-area}}");
            paragraph(doc, "{{ right_type }}");
            paragraph(doc, "{{total_price}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("building_area", "128.60");
        model.put("right_type", "出让");
        model.put("total_price", "壹佰万元整");
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), "渲染本身不报错——这正是它危险的地方");
        String text = allText(outcome.bytes());
        assertTrue(text.contains("{{building-area}}"), text);
        assertTrue(text.contains("{{ right_type }}"), text);
        assertTrue(text.contains("壹佰万元整"), "写法合法的那个照样被替换了");

        List<QlzgPlaceholder> residuals = QlzgDocxRenderer.residuals(outcome.bytes());
        assertEquals(2, residuals.size(), "两个非法写法各留一条");
        List<String> sources = residuals.stream().map(QlzgPlaceholder::source).toList();
        assertTrue(sources.contains("{{building-area}}"), sources.toString());
        assertTrue(sources.contains("{{ right_type }}"), sources.toString());
        assertTrue(residuals.get(0).location().contains("正文第"),
                "残留要带位置，评估师才知道去哪一页改。实际是：" + residuals.get(0).location());
    }

    @Test
    @DisplayName("同一个残留印几次就报几条——评估师要改的是每一处")
    void 残留按出现次数报而不是去重() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "{{bad-name}}");
            paragraph(doc, "第二段又来一次{{bad-name}}");
            paragraph(doc, "第三段还有{{bad-name}}");
        });

        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, new HashMap<>());

        assertTrue(outcome.success(), outcome.failureReason());
        List<QlzgPlaceholder> residuals = QlzgDocxRenderer.residuals(outcome.bytes());
        assertEquals(3, residuals.size(), residuals.toString());
        assertEquals(3, residuals.stream().map(QlzgPlaceholder::location).distinct().count(),
                "三条的位置各不相同，去重就丢了「要改三处」这个信息");
    }

    @Test
    @DisplayName("模板字节不是 docx 时返回失败，不抛异常")
    void 坏字节返回失败() {
        byte[] notADocx = "这显然不是一个 docx".getBytes(StandardCharsets.UTF_8);

        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(notADocx, new HashMap<>());

        assertFalse(outcome.success());
        assertNotNull(outcome.failureReason());
        assertFalse(outcome.failureReason().isBlank());

        assertFalse(QlzgDocxRenderer.render(null, new HashMap<>()).success());
        assertFalse(QlzgDocxRenderer.render(new byte[0], new HashMap<>()).success());
        assertFalse(QlzgDocxRenderer.render(new byte[]{1, 2, 3}, null).success(),
                "模型为 null 也要如实报失败，不能让 poi-tl 抛一个看不出所以然的 NPE");
    }

    @Test
    @DisplayName("RenderOutcome 的不变量：success 与非空产物必须同时成立")
    void 结果对象的不变量() {
        assertThrows(IllegalArgumentException.class,
                () -> new QlzgDocxRenderer.RenderOutcome(true, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new QlzgDocxRenderer.RenderOutcome(true, new byte[0], null));
        assertThrows(IllegalArgumentException.class,
                () -> new QlzgDocxRenderer.RenderOutcome(false, new byte[]{1}, "x"),
                "失败却带着产物字节：调用方漏判 success 就会把半个法定报告存进归档");
    }

    @Test
    @DisplayName("扫描会重写 run 结构：文字不变，格式会被重新分配——所以扫过的文档绝不能存回去")
    void 扫描改动run结构但不改文字() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph paragraph = doc.createParagraph();
            XWPFRun head = paragraph.createRun();
            head.setText("建筑面积为{{");
            XWPFRun middle = paragraph.createRun();
            middle.setText("building_");
            middle.setBold(true);
            XWPFRun tail = paragraph.createRun();
            tail.setText("area}}平方米");
            tail.setItalic(true);
        });

        try (XWPFDocument doc = QlzgDocxIo.open(template)) {
            XWPFParagraph paragraph = (XWPFParagraph) doc.getBodyElements().get(0);
            List<String> beforeRuns = paragraph.getRuns().stream().map(XWPFRun::text).toList();
            List<Boolean> beforeBold = paragraph.getRuns().stream().map(XWPFRun::isBold).toList();
            List<Boolean> beforeItalic = paragraph.getRuns().stream().map(XWPFRun::isItalic).toList();
            assertEquals("建筑面积为{{building_area}}平方米", String.join("", beforeRuns));

            QlzgPlaceholderScanner.ScanResult scan = QlzgPlaceholderScanner.scan(doc);
            assertEquals(1, scan.totalOccurrences());
            assertTrue(scan.distinct().get(0).rendererVisible());

            List<String> afterRuns = paragraph.getRuns().stream().map(XWPFRun::text).toList();
            List<Boolean> afterBold = paragraph.getRuns().stream().map(XWPFRun::isBold).toList();
            List<Boolean> afterItalic = paragraph.getRuns().stream().map(XWPFRun::isItalic).toList();

            // 🔴 实测：poi-tl 的 TemplateResolver 为了认出跨 run 的占位符，会先把 run
            // 重切成「一个占位符独占一个 run」，这个重切是就地改文档的
            assertEquals(List.of("建筑面积为", "{{building_area}}", "平方米"), afterRuns,
                    "run 被重切了——V5 §11.17.2 说「跨 run 扫不到」，实际是 poi-tl 自己先把 run 合并了");
            assertEquals("建筑面积为{{building_area}}平方米", String.join("", afterRuns),
                    "文字一个字都不能变");
            assertFalse(beforeBold.equals(afterBold) && beforeItalic.equals(afterItalic),
                    "格式随 run 重切被重新分配了：原来「building_」加粗、「area}}平方米」倾斜，"
                            + "重切之后加粗与倾斜落到了别的 run 上。实测 before=" + beforeBold + "/" + beforeItalic
                            + " after=" + afterBold + "/" + afterItalic
                            + "。这就是「服务端不代改评估师的 docx」那条边界的实测依据");
        }
    }

    @Test
    @DisplayName("标签与占位符同一个 run 时，产物里不会多出模板没有的下划线")
    void 标签与占位符同run不会多出下划线() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "坐落：{{location}}");
            paragraph(doc, "{{client_name}}");
            doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun()
                    .setText("{{org_name}}　　报告编号：{{report_no}}");
        });
        List<String> before = underlines(template);
        assertTrue(before.stream().noneMatch(s -> s.contains(裸U) || s.contains("val=")),
                "模板本身一处下划线都没有：" + before);

        Map<String, Object> model = new HashMap<>();
        model.put("location", "杭州市西湖区文三路 100 号");
        model.put("client_name", "某某公司");
        model.put("org_name", "启凌智搭");
        model.put("report_no", "QLZG-2026-001");
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        // 🔴 poi-tl 切 run 时会给【源 run】留下一个裸 <w:u>、给【每一段新 run】写上
        //    <w:u w:color="auto"/>，两处按 OOXML 默认都渲染成单下划线。
        //    实测中招的就是页眉与「坐落：」这一类带标签的行 —— 评估师没排过任何下划线，
        //    导出报告上却整行被划了线（V5 §11.17.1 / D9① / D15③）
        List<String> after = underlines(outcome.bytes());
        assertTrue(after.stream().noneMatch(s -> s.contains(裸U)),
                "产物里不该剩下任何一处没有 w:val 的下划线。实测：" + after);
        assertTrue(allText(outcome.bytes()).contains("坐落：杭州市西湖区文三路 100 号"), after.toString());
        assertTrue(allText(outcome.bytes()).contains("启凌智搭　　报告编号：QLZG-2026-001"),
                "页眉里的两个占位符照样要渲出来，复原不能顺手把渲染也弄坏");
    }

    @Test
    @DisplayName("评估师自己排的下划线一个字都不动——剥的是 poi-tl 造的，不是所有下划线")
    void 模板自己排的下划线保留() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph emphasized = doc.createParagraph();
            emphasized.createRun().setText("这一段是评估师自己排的下划线");
            emphasized.getRuns().get(0).setUnderline(UnderlinePatterns.SINGLE);
            paragraph(doc, "坐落：{{location}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("location", "杭州市西湖区");
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        List<String> after = underlines(outcome.bytes());
        assertTrue(after.stream().anyMatch(s -> s.contains("val=single")),
                "带 w:val 的是模板自己排的，必须原样留着 —— 无差别剥下划线等于替评估师改法定文件的版式。"
                        + "实测：" + after);
        assertTrue(after.stream().noneMatch(s -> s.contains(裸U)),
                "poi-tl 造出来的那些仍然要摘掉。实测：" + after);
    }

    @Test
    @DisplayName("模板自己带一个裸 <w:u> 时整份不复原——分不清哪一处是模板排的，就不赌")
    void 模板有裸下划线时跳过复原() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph weird = doc.createParagraph();
            weird.createRun().setText("这个 run 的下划线没带 w:val");
            CTR ctr = weird.getRuns().get(0).getCTR();
            (ctr.isSetRPr() ? ctr.getRPr() : ctr.addNewRPr()).addNewU();
            paragraph(doc, "坐落：{{location}}");
        });
        List<String> before = underlines(template);
        assertTrue(before.stream().anyMatch(s -> s.contains(裸U)),
                "先确认模板里确实有一个裸下划线，否则这条测的是空：" + before);

        Map<String, Object> model = new HashMap<>();
        model.put("location", "杭州市西湖区");
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        // 🔴 这一支是刻意保守的：模板里既有「自己排的裸下划线」又有「poi-tl 造的裸下划线」，
        //    两者在产物里长得一模一样，剥与不剥都会错一半。
        //    选【不剥】+ 一行 WARN，因为剥错的那一半是删掉评估师排的东西，不可逆
        assertTrue(underlines(outcome.bytes()).stream().anyMatch(s -> s.contains(裸U)),
                "此时应当整份不复原（渲染器会打一条 WARN）");
    }

    @Test
    @DisplayName("样式表把加粗打开、模板又有显式关闭时，探得出「克隆出来的 run 会丢掉它」")
    void 样式表打开加粗时探得出显式关闭会丢() throws Exception {
        byte[] risky = bytesOf(doc -> {
            CTStyles styles = CTStyles.Factory.newInstance();
            CTStyle style = styles.addNewStyle();
            style.setStyleId("Heading1");
            style.addNewRPr().addNewB();
            doc.createStyles().setStyles(styles);

            XWPFRun run = doc.createParagraph().createRun();
            run.setText("坐落：{{location}}");
            // 🔴 POI 的 setBold(false) 写的就是 <w:b w:val="off"/>，也就是「显式关闭」。
            //    本仓平台模板的页眉里正是这一句（QlzgPlatformTemplateFactory 建 run 时调 setBold）
            run.setBold(false);
        });
        String risk = QlzgDocxRenderer.styleLossRisk(risky);
        assertNotNull(risk, "两个条件都成立（模板里有显式关闭 + styles.xml 把加粗打开），必须探得出来。"
                + "探不出来的后果是：评估师自带模板出稿，被替换进去的字跟着样式变粗、"
                + "他手打的标签文字还是细的，而全程无日志");
        assertTrue(risk.contains("w:b"), "原因里要点出丢的是哪一个属性，实测：" + risk);
    }

    @Test
    @DisplayName("没有 styles.xml 部件时不报——显式关闭丢了也看不出来，报了就是噪音")
    void 没有样式表时不报() throws Exception {
        byte[] plain = bytesOf(doc -> {
            XWPFRun run = doc.createParagraph().createRun();
            run.setText("坐落：{{location}}");
            run.setBold(false);
        });
        assertNull(QlzgDocxRenderer.styleLossRisk(plain),
                "本仓的平台模板就是这个形状（QlzgPlatformTemplateFactory 从零建文档，不生成 styles.xml），"
                        + "加粗的默认值本来就是关，「显式关」与「没写」渲染结果相同。"
                        + "在这种模板上恒报 WARN，下一个人会把它连同判据一起删掉");
    }

    @Test
    @DisplayName("有 styles.xml 但没有任何样式把加粗打开时也不报——两个条件必须同时成立")
    void 样式表没打开任何属性时不报() throws Exception {
        byte[] harmless = bytesOf(doc -> {
            CTStyles styles = CTStyles.Factory.newInstance();
            CTStyle style = styles.addNewStyle();
            style.setStyleId("Normal");
            style.addNewRPr().addNewRFonts().setAscii("宋体");
            doc.createStyles().setStyles(styles);

            XWPFRun run = doc.createParagraph().createRun();
            run.setText("坐落：{{location}}");
            run.setBold(false);
        });
        assertNull(QlzgDocxRenderer.styleLossRisk(harmless),
                "样式表存在、但没有一处把加粗打开 —— 丢掉显式关闭同样看不出来");
    }

    /**
     * 建一份文档并<b>写出去再读回来</b>，返回字节
     *
     * <p>🔴 必须序列化一次：{@code createHeader} 之后不序列化，
     * {@code getHeaderList()} 是空的（见 {@link QlzgPlaceholderScannerTest} 类注释）。
     * 而生产路径上模板一律是从存储里读出来的字节。
     */
    private static byte[] bytesOf(ThrowingConsumer<XWPFDocument> builder) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            builder.accept(doc);
            return QlzgDocxIo.toBytes(doc);
        }
    }

    /**
     * 把一份 docx 里<b>每一个 run</b> 的下划线状态列出来，供断言用
     *
     * <p>🔴 这里<b>刻意不复用</b> {@link QlzgDocxUnderlineRepair} 的遍历：
     * 复用的话，遍历本身漏了一处（比如漏了嵌套表格）会让断言跟着一起漏，守卫就成了空的。
     * 每一项形如 {@code 文本|无u} / {@code 文本|val=single} / {@code 文本|裸u（会画线）}
     */
    private static List<String> underlines(byte[] content) throws Exception {
        List<String> sink = new ArrayList<>();
        try (XWPFDocument doc = QlzgDocxIo.open(content)) {
            for (IBodyElement element : doc.getBodyElements()) {
                collectUnderlines(element, sink);
            }
            for (XWPFHeader header : doc.getHeaderList()) {
                for (IBodyElement element : header.getBodyElements()) {
                    collectUnderlines(element, sink);
                }
            }
            for (XWPFFooter footer : doc.getFooterList()) {
                for (IBodyElement element : footer.getBodyElements()) {
                    collectUnderlines(element, sink);
                }
            }
        }
        return sink;
    }

    private static void collectUnderlines(IBodyElement element, List<String> sink) {
        if (element instanceof XWPFParagraph paragraph) {
            for (XWPFRun run : paragraph.getRuns()) {
                CTR ctr = run.getCTR();
                CTRPr rPr = ctr.isSetRPr() ? ctr.getRPr() : null;
                // 🔴 w:u 在 schema 里是可重复的：CTRPr 没有 getU / isSetU，只有 sizeOfUArray / getUArray
                if (rPr == null || rPr.sizeOfUArray() == 0) {
                    sink.add(run.text() + "|无u");
                    continue;
                }
                CTUnderline underline = rPr.getUArray(0);
                sink.add(run.text() + "|" + (underline.getVal() == null
                        ? 裸U
                        : "val=" + underline.getVal()));
            }
        } else if (element instanceof XWPFTable table) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (IBodyElement inner : cell.getBodyElements()) {
                        collectUnderlines(inner, sink);
                    }
                }
            }
        }
    }

    /**
     * 把一份 docx 的全部文字（正文 + 页眉 + 页脚 + 表格）拼成一个串，供断言用
     */
    private static String allText(byte[] content) throws Exception {
        StringBuilder text = new StringBuilder();
        try (XWPFDocument doc = QlzgDocxIo.open(content)) {
            for (IBodyElement element : doc.getBodyElements()) {
                appendElement(element, text);
            }
            for (XWPFHeader header : doc.getHeaderList()) {
                for (IBodyElement element : header.getBodyElements()) {
                    appendElement(element, text);
                }
            }
            for (XWPFFooter footer : doc.getFooterList()) {
                for (IBodyElement element : footer.getBodyElements()) {
                    appendElement(element, text);
                }
            }
        }
        return text.toString();
    }

    private static void appendElement(IBodyElement element, StringBuilder sink) {
        if (element instanceof XWPFParagraph paragraph) {
            sink.append(paragraph.getText()).append('\n');
        } else if (element instanceof XWPFTable table) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    sink.append(cell.getText()).append(' ');
                }
            }
            sink.append('\n');
        }
    }

    private static void paragraph(XWPFDocument doc, String text) {
        doc.createParagraph().createRun().setText(text);
    }

    @FunctionalInterface
    private interface ThrowingConsumer<T> {
        void accept(T value) throws Exception;
    }

}
