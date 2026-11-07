package cn.enlev.ainb.module.qlzg.framework.document;

import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgPlaceholderScanner} 的行为钉
 *
 * <h3>🔴 本测试钉的是<b>poi-tl 1.12.2 与 POI 5.4.1 的实测行为</b>，不是本仓的设计意图</h3>
 * 它存在的理由是：V5 §11.17.2 断言「跨 run 拆裂的占位符 poi-tl 扫不到」，
 * 而实测<b>不成立</b>（{@link #跨run拆裂的占位符仍然被认出来()}）。
 * 升级 poi-tl 时这两条会先变红 —— 那时候要重新问一遍
 * 「一键规整」这个按钮还该不该存在，而不是照旧注释里的的话去改代码。
 *
 * <h3>🔴 每个用例都要先把文档<b>写出去再读回来</b>，这不是绕路</h3>
 * 实测：{@code doc.createHeader(...)} 之后<b>不序列化</b>就调 {@code getHeaderList()}，
 * 拿到的是<b>空清单</b>，页眉里的占位符一个都扫不到（而同一份文档写出去再读回来就有）。
 * 生产路径上模板一律是<b>从存储里读出来的字节</b>，所以「读回来再扫」才是真实形状；
 * 直接在内存里建一个文档来扫，会得到一个生产上不会出现的假绿。
 *
 * @author 走进新时代
 */
class QlzgPlaceholderScannerTest {

    @Test
    @DisplayName("跨 run 拆裂的占位符仍然被认出来——V5 的那条断言在 1.12.2 上不成立")
    void 跨run拆裂的占位符仍然被认出来() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph paragraph = doc.createParagraph();
            paragraph.createRun().setText("建筑面积为{{");
            paragraph.createRun().setText("building_");
            paragraph.createRun().setText("area}}平方米");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            assertEquals(1, scan.totalOccurrences());
            QlzgPlaceholder found = scan.distinct().get(0);
            assertEquals("{{building_area}}", found.source());
            assertTrue(found.rendererVisible(), "poi-tl 的 resolver 自己会合并 run，拆裂不影响识别");
            assertEquals("building_area", found.name());
            assertTrue(scan.invisible().isEmpty());
        }
    }

    @Test
    @DisplayName("连字符与空格：扫不到，而且会原样印出来——这才是真正的静默坑")
    void 名字语法不合法时静默失效() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            paragraph(doc, "{{building-area}}");
            paragraph(doc, "{{ right_type }}");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            assertEquals(2, scan.totalOccurrences());
            assertTrue(scan.distinct().stream().noneMatch(QlzgPlaceholder::rendererVisible));
            List<QlzgPlaceholder> invisible = scan.invisible();
            assertEquals(2, invisible.size());

            QlzgPlaceholder hyphen = invisible.stream()
                    .filter(item -> item.source().equals("{{building-area}}")).findFirst().orElseThrow();
            assertTrue(String.join("", hyphen.diagnostics()).contains("-"),
                    "诊断要把那个非法字符念出来，否则评估师不知道该改哪个字");
            assertEquals("{{building_area}}", hyphen.suggestion());
            assertTrue(String.join("", hyphen.diagnostics()).contains("换了一个字段"),
                    "连字符改下划线换了字段身份，必须提醒人先确认，不能当成无脑修正");

            QlzgPlaceholder spaced = invisible.stream()
                    .filter(item -> item.source().equals("{{ right_type }}")).findFirst().orElseThrow();
            assertTrue(String.join("", spaced.diagnostics()).contains("空格"));
            assertEquals("{{right_type}}", spaced.suggestion());
            assertEquals(" right_type ", spaced.name(),
                    "名字如实反映纸上的写法；剥空格是映射层提候选时的事，扫描层不做加工");
        }
    }

    @Test
    @DisplayName("残缺的花括号也要报——一个「匹配完整占位符」的正则天然看不见它")
    void 花括号没闭合时报出来() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            paragraph(doc, "估价对象：{{building_area}");
            paragraph(doc, "多余的一个}}在这里");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            assertEquals(2, scan.totalOccurrences());
            assertTrue(scan.distinct().stream().noneMatch(QlzgPlaceholder::rendererVisible));
            assertTrue(String.join("", scan.invisible().get(0).diagnostics()).contains("没有配对"));
            assertTrue(String.join("", scan.invisible().get(1).diagnostics()).contains("多余"));
        }
    }

    @Test
    @DisplayName("表格单元格、页眉、页脚都在扫描范围内")
    void 表格与页眉页脚都扫得到() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFTable table = doc.createTable(1, 2);
            XWPFTableCell cell = table.getRow(0).getCell(1);
            cell.setText("{{total_price}}");
            doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun()
                    .setText("页眉：{{report_no}}");
            doc.createFooter(HeaderFooterType.DEFAULT).createParagraph().createRun()
                    .setText("第 {{page_no}} 页");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            List<String> names = scan.distinct().stream().map(QlzgPlaceholder::name).toList();
            assertEquals(List.of("total_price", "report_no", "page_no"), names);
            assertTrue(scan.distinct().stream().allMatch(QlzgPlaceholder::rendererVisible));
            assertTrue(scan.distinct().get(0).location().contains("表格 1"));
            assertTrue(scan.distinct().get(1).location().contains("页眉"));
            assertTrue(scan.distinct().get(2).location().contains("页脚"));
        }
    }

    @Test
    @DisplayName("区块对的收尾也在可见集合里——漏了它每一对都会被误报成假红")
    void 区块对的起与止都可见() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            paragraph(doc, "{{?sections}}");
            paragraph(doc, "{{section_title}}");
            paragraph(doc, "{{/sections}}");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            assertEquals(3, scan.totalOccurrences());
            assertTrue(scan.invisible().isEmpty(),
                    "{{/sections}} 不在 resolveDocument 的顶层清单里，只挂在 BlockTemplate 上，必须一起收");
            QlzgPlaceholder start = scan.distinct().get(0);
            assertTrue(start.isBlock());
            assertEquals("?", start.sign());
            assertEquals("sections", start.name());
            assertEquals("/", scan.distinct().get(2).sign());
        }
    }

    @Test
    @DisplayName("符号取自 GramerSymbol，普通文本的 \\0 归一成空串不让它进 JSON")
    void 符号表与NUL字节() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            paragraph(doc, "{{#case_table}}");
            paragraph(doc, "{{@seal_image}}");
            paragraph(doc, "{{building_area}}");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            assertEquals("#", scan.distinct().get(0).sign());
            assertTrue(scan.distinct().get(0).isTable());
            assertEquals("@", scan.distinct().get(1).sign());
            assertTrue(scan.distinct().get(1).isImage());
            assertEquals(QlzgPlaceholder.SIGN_TEXT, scan.distinct().get(2).sign());
            for (QlzgPlaceholder item : scan.distinct()) {
                assertFalse(item.sign().indexOf('\0') >= 0,
                        "NUL 字节进了 closure_detail 的 JSON 列会变成看不见的控制字符");
                assertFalse(item.location().isBlank());
                assertNotNull(item.name());
            }
        }
    }

    @Test
    @DisplayName("位置编号按区域各自从 1 开始，多份页眉靠区域名区分")
    void 段落编号按区域重置() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            paragraph(doc, "{{a_one}}");
            paragraph(doc, "{{a_two}}");
            doc.createHeader(HeaderFooterType.DEFAULT).createParagraph().createRun().setText("{{a_three}}");
            doc.createHeader(HeaderFooterType.FIRST).createParagraph().createRun().setText("{{a_four}}");

            QlzgPlaceholderScanner.ScanResult scan = scanRoundTripped(doc);

            List<String> locations = scan.distinct().stream()
                    .map(QlzgPlaceholder::location).toList();
            assertEquals("正文第 1 段", locations.get(0));
            assertEquals("正文第 2 段", locations.get(1));
            // 🔴 页眉自己只有 1 段，报成「第 3 段」的话评估师在 Word 里翻不到那一段
            assertEquals(Set.of("页眉第 1 段", "页眉（首页）第 1 段"),
                    new HashSet<>(locations.subList(2, 4)),
                    "两份页眉都叫「页眉第 1 段」的话，评估师照提示去改可能改的是另一份");
        }
    }

    /**
     * 🔴 写出去再读回来，理由见类注释
     */
    private static QlzgPlaceholderScanner.ScanResult scanRoundTripped(XWPFDocument doc) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        doc.write(bytes);
        try (XWPFDocument reopened = new XWPFDocument(new ByteArrayInputStream(bytes.toByteArray()))) {
            return QlzgPlaceholderScanner.scan(reopened);
        }
    }

    private static void paragraph(XWPFDocument doc, String text) {
        XWPFRun run = doc.createParagraph().createRun();
        run.setText(text);
    }

}
