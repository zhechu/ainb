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
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTInd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyles;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTUnderline;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.awt.image.BufferedImage;
import java.math.BigInteger;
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
 * 十条最有价值的实测：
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
 * <li>多段落话术里的 {@code \n} <b>会</b>变成真换行：表外补 {@code <w:cr/>}、表内补
 *     {@code <w:br/>}（{@code TextRenderPolicy$Helper.renderTextRun} 按
 *     {@code TableTools.isInsideTable(run)} 分流）。所以「一整段话术排不出来」
 *     <b>不是</b>拆字段的理由 —— 拆的理由是各自可改与逐格可溯源，
 *     见 {@link #多段落话术渲成真换行且表内外用不同的元素()}。</li>
 * <li>同一个切 run 动作还会把源 run 上的<b>显式关闭</b>（{@code <w:b w:val="off"/>}）
 *     丢在克隆出来的那几段上（机制同上，只是这一半<b>没有修</b>）。
 *     丢得看不看得见取决于 {@code word/styles.xml}：本仓平台模板<b>没有</b>这个部件，
 *     加粗默认就是关，纸上毫无差别；评估师自带模板一旦有样式把加粗打开就会真的变粗。
 *     渲染器因此只在<b>两个条件同时成立</b>时打一条 WARN，
 *     见 {@link #样式表打开加粗时探得出显式关闭会丢()}、
 *     {@link #没有样式表时不报()}、{@link #样式表没打开任何属性时不报()}。</li>
 * <li>上面那个换行是「一个段落里的<b>多行</b>」，而 {@code w:firstLine} 只缩进段落的
 *     <b>第一行</b> —— 于是每段正文都排了两字缩进的模板，一段六行的话术在纸上是
 *     「第一行缩进、后五行齐左」，而渲染成功、闸 B 全绿、复核全绿、残留为空。
 *     渲染器因此在写出前把这样的段落断成真段落（{@link QlzgDocxParagraphSplitter}），
 *     见 {@link #带首行缩进的多行话术被断成真段落()}、
 *     {@link #分页属性不被复制到断出来的行()}、
 *     {@link #显式把首行缩进设成零是机构的退出阀()}、
 *     {@link #只有挂缩进的段落不会被断()}、
 *     {@link #含超链接的段落整段跳过()}。</li>
 * <li>{@code XWPFDocument#insertNewParagraph} 把新段落插在<b>光标停着的位置</b>，
 *     而 {@code getCTP().newCursor()} 的光标停在源段落的<b>开始</b>处 ⇒ 插在源段落<b>之前</b>；
 *     连续往前插时每一个都落在「之前那一片」的<b>末尾</b>，所以<b>插入顺序 == 最终顺序</b>，
 *     要顺着插。倒着插会把话术整个读反，而渲染成功、闸 B 全绿、残留为空
 *     （变异 H 钉着，{@link #带首行缩进的多行话术被断成真段落()} 的逐行断言就是它的绊线）。</li>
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

    /**
     * 一段多段落话术的夹具（形状照脚本 42 的 S05A 估价原则那七格）
     *
     * <p>🔴 期望值由它<b>自己</b>数出来（{@code countNewlines}），不是写死一个 2：
     * 这一条要钉的是「换行元素条数 == {@code \n} 条数」这个<b>不变式</b>，
     * 而夹具与渲染产物<b>不同源</b>（一个是本文件的字符串、一个是 poi-tl 写出的字节），
     * 所以这么算不构成「期望值取自被检数据」
     */
    private static final String 多段话术 = "第一段：独立、客观、公正原则。\n第二段：合法原则。\n第三段：谨慎性原则。";

    /** 表格单元格里的多行值（形状照 14 张表里那些一格散文的行，例如「权利其他状况」） */
    private static final String 格内多行 = "格内第一行\n格内第二行";

    /**
     * 夹具用的首行缩进，逐字照工厂的 {@code BODY_FIRST_LINE_CHARS} / {@code BODY_FIRST_LINE_TWIPS}
     *
     * <p>🔴 刻意在本文件里<b>再写一份</b>而不是 import 工厂那两个常量（它们是 private）：
     * 断言要问的是「模板排了什么缩进，产物里每一段就拿到什么缩进」，
     * 而这个「什么」必须来自<b>夹具</b>那一侧。两边读同一个常量的话，
     * 「断出来的段落拿到了一个错的缩进值」这种错法就自洽了 —— 与风险表 #31 同一条
     */
    private static final BigInteger 缩进字符数 = BigInteger.valueOf(200);
    private static final BigInteger 缩进缇值 = BigInteger.valueOf(420);

    /**
     * 夹具用的<b>挂缩进</b>，逐字照工厂的 {@code COVER_VALUE_COLUMN_CHARS} / {@code COVER_VALUE_COLUMN_TWIPS}
     * （再写一份而不是 import 的理由与上面那两个常量相同）
     *
     * <p>🔴 它<b>刻意没有</b> {@code firstLine}：封面那几行的对齐是「首行顶格、其余行落在 left 上」，
     * 由 {@code left} 与 {@code hanging} 取<b>同一个值</b>表达（工厂 {@code coverRow} 的注释）。
     * 而封面上恰好就有一个多行值 —— {@code appraiser_names}，一行一个估价师
     */
    private static final BigInteger 挂缩进字符数 = BigInteger.valueOf(900);
    private static final BigInteger 挂缩进缇值 = BigInteger.valueOf(2520);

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

    /**
     * 🔴 这一条把「纠正 21」从一句写在注释里的论断变成机器化的事实
     *
     * <p>被推翻的那句话是「话术 {@code content} 里的 {@code \n} <b>不保证</b>变成 Word 段落」，
     * 它当初凭印象写进了脚本 35 的注释，并据此推出了一个设计：把 S05A 的六条估价原则拆成
     * 七个 {@code field_key}，理由写的正是「怕一整段排不出来」。
     * 实测（读 poi-tl 1.12.2 的字节码）：{@code TextRenderPolicy$Helper.renderTextRun}
     * 按 {@code "\n|(\r\n)"} 做 {@code split(…, -1)} 逐片 {@code setText}，片与片之间按
     * {@code TableTools.isInsideTable(run)} 决定补 {@code <w:cr/>}（表外）还是
     * {@code <w:br/>}（表内）—— <b>两者都是真换行</b>，所以多段落话术<b>不需要任何
     * Java 改动</b>就能正确排版。
     *
     * <p>🔴 那条错理由若被信下去，代价是具体的：七个 {@code field_key} 会被合并回一格
     * 「以减少字段数」，于是评估师只想改「谨慎性」那一条原则的措辞也得整块重打，
     * 而 R25 / R31 判「这一格的值有没有出处」时七个值共用<b>一条</b>溯源。
     * <b>合并是静默的</b> —— 报告照出、排版照样对、复核全绿，只有评估师改稿时才发现。
     * 拆分本身保留了，理由换成「各自可改 + 逐格可溯源」，而这一条守的是<b>拆分的前提</b>。
     *
     * <p>📌 教训（与风险表 #34 同一条）：「某库不支持 X」这类论断，要么读到字节码，
     * 要么写一个真实渲染的断言。凭印象写进注释，下一个人会照着它做一个<b>反向</b>的设计。
     *
     * <p>🔴 变异实测（G）：把 {@code countBreaks} 递归进表格那一支的
     * {@code insideTable} 从 {@code true} 改成 {@code false} ⇒ <b>只红这一条</b>，
     * 报的是 {@code insideBr expected: <1> but was: <0>}。
     * 🔴 四个断言里<b>只有两个</b>会红，而这一点正是本条用例的价值所在：
     * 表内那一个 {@code <w:br/>} 被算到表外之后，{@code outsideBr}（期望 0）与
     * {@code insideBr}（期望 1）各错一边，而 {@code outsideCr} 与 {@code insideCr}
     * <b>不受影响</b>（单元格里补的是 {@code <w:br/>}，不是 {@code <w:cr/>}）。
     * 也就是说「表内外分得开吗」这件事<b>只有 {@code br} 那两条能问</b> ——
     * 只断言 {@code cr} 的条数（纠正 21 原话要的那一条）对这个变异是<b>聋的</b>。
     * ⚠️ 所以本条 helper 刻意<b>不复用</b> {@link #collectUnderlines} 那条遍历
     * （它把表内外的 run 混进同一个清单），理由写在 {@link #breaks} 的注释里。
     *
     * <p>🔴 这一条同时是 {@link QlzgDocxParagraphSplitter} 的<b>负面对照</b>：
     * 换行是真的，但它是「一个段落里的多行」而<b>不是</b>「多个段落」，所以
     * {@code w:firstLine} 的首行缩进两字只作用在第一行、后续各行齐左 ——
     * 影响面是全部散文节（70 个声明字段里的 55 个），不只 S16 的信函体。
     * 已按<b>候选①（渲染器侧根因修）</b>处置：{@code QlzgDocxRenderer#render} 在写出前
     * 把这样的段落断成真段落。
     * 🔴 而这一条的期望值<b>刻意没有跟着变</b>，因为它的夹具段落<b>没有</b>首行缩进 ——
     * 断段的触发条件之一就是「带非零首行缩进」，所以这一段原样留着 {@code <w:cr/>}。
     * 那正是「触发条件 == 缺陷成立条件」这个设计要的效果：
     * 没有缩进的段落本来就不存在这个缺陷，不该被动。
     * 缩进那一侧的正反两面见 {@link #带首行缩进的多行话术被断成真段落()}
     * 与 {@link #显式把首行缩进设成零是机构的退出阀()}
     */
    @Test
    @DisplayName("多段落话术渲成真换行：表外是 <w:cr/>、表内是 <w:br/>，条数等于 \\n 的条数")
    void 多段落话术渲成真换行且表内外用不同的元素() throws Exception {
        byte[] template = bytesOf(doc -> {
            paragraph(doc, "{{prose}}");
            XWPFTable table = doc.createTable(1, 1);
            table.getRow(0).getCell(0).setText("{{cell}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("prose", 多段话术);
        model.put("cell", 格内多行);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        Breaks breaks = breaks(outcome.bytes());
        assertEquals(countNewlines(多段话术), breaks.outsideCr(),
                "表外的每一个换行都要变成一个 <w:cr/>：少了的话多段落话术会挤成一行，"
                        + "纸上读作一段没排版的长文，而渲染本身是成功的");
        assertEquals(countNewlines(格内多行), breaks.insideBr(),
                "表内的每一个换行都要变成一个 <w:br/>：表格单元格里补 <w:cr/> 是错的形状");
        assertEquals(0, breaks.outsideBr(), "表外不该出现 <w:br/>");
        assertEquals(0, breaks.insideCr(), "表内不该出现 <w:cr/>");

        // 🔴 换行的条数对了不等于字没丢：split 的 -1 保住的是末尾空片，
        //    而片与片之间的文字齐不齐只有逐片查一遍才知道
        String text = allText(outcome.bytes());
        for (String piece : (多段话术 + "\n" + 格内多行).split("\n")) {
            assertTrue(text.contains(piece), "渲染后丢了这一片：" + piece + " / 全文：" + text);
        }
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty());
    }

    /**
     * 🔴 §7.3 的正面对照。工厂给<b>每一段</b>正文都排了两字首行缩进
     * （{@code QlzgPlatformTemplateFactory#body} 同时写 {@code firstLineChars} 与
     * {@code firstLine}），而 {@code w:firstLine} 按 ECMA-376 的定义是「加在<b>段落</b>
     * 第一行之前的缩进」，{@code <w:cr/>} 只另起一<b>行</b>、不另起一段 ——
     * 于是渲染成功、闸 B 三查全绿、复核全绿、残留扫描为空，
     * 而纸上是「第一行缩进两字、后几行齐左」。影响面是全部散文节
     * （{@code section_schema} 70 个声明字段里的 55 个），客户翻到那一页才看得见
     *
     * <p>🔴 这一条用例一次钉住五件事，每一件单独都是一种静默失效：
     * <ol>
     * <li><b>断开了</b>：一段变三段，每段一行；</li>
     * <li><b>每段都拿到缩进</b>：pPr 是从源段落<b>复制</b>的。漏了这一步纸上变成
     *     「三段全部顶格」—— 比原来那一种更难看出来，因为原来至少第一行是对的；</li>
     * <li><b>字体字号没丢</b>：{@code <w:rPr>} 逐 run 复制。漏了的表现是断出来的行
     *     掉回默认字号，一份法定报告里两种字号混排；</li>
     * <li><b>没有缩进的那一段不动</b>：同一次渲染里的负面对照，钉住「触发条件就是
     *     缺陷条件」而不是「有 {@code <w:cr/>} 就断」。工厂的标题段与封面段正是这一类；</li>
     * <li><b>表格单元格不动</b>：单元格里的换行是 {@code <w:br/>}，
     *     而断段这一步压根不走进表格。</li>
     * </ol>
     */
    @Test
    @DisplayName("带首行缩进的多行话术被断成真段落：每段都拿到同一个缩进与同一份字体")
    void 带首行缩进的多行话术被断成真段落() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph indented = doc.createParagraph();
            indentFirstLine(indented);
            XWPFRun run = indented.createRun();
            run.setText("{{prose}}");
            run.setFontSize(12d);

            XWPFParagraph flush = doc.createParagraph();
            flush.createRun().setText("{{flush}}");

            XWPFTable table = doc.createTable(1, 1);
            table.getRow(0).getCell(0).setText("{{cell}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("prose", 多段话术);
        model.put("flush", 格内多行);
        model.put("cell", 格内多行);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        List<Shape> shapes = bodyShapes(outcome.bytes());
        List<String> lines = List.of(多段话术.split("\n"));
        assertEquals(lines.size() + 1, shapes.size(),
                "断出来 " + lines.size() + " 段 + 没缩进的那 1 段。实际：" + shapes);
        for (int i = 0; i < lines.size(); i++) {
            Shape shape = shapes.get(i);
            assertEquals(lines.get(i), shape.text(), "第 " + i + " 行的文字与顺序都要对");
            assertEquals(0, shape.cr(), "断成真段落之后不该再留着 <w:cr/>");
            assertEquals(缩进字符数, shape.firstLineChars(),
                    "每一段都要拿到模板自己排的那个缩进——这正是修这个缺陷的全部目的");
            assertEquals(12.0d, shape.fontSize(), "字体字号要跟着 run 一起搬过去");
        }

        Shape flush = shapes.get(shapes.size() - 1);
        assertEquals(countNewlines(格内多行), flush.cr(),
                "没有首行缩进的段落不该被动：触发条件之一就是「带非零首行缩进」，"
                        + "这样的段落本来就没有那个缺陷，断了反而白改一份法定文件的段落结构");
        assertTrue(flush.text().contains("格内第一行") && flush.text().contains("格内第二行"),
                "那一段的文字一个字都不能少。实际：" + flush.text());
        assertEquals(1, breaks(outcome.bytes()).insideBr(),
                "表格单元格里的换行原样留着：单元格里的换行是 <w:br/>，而断段只走正文段落");
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty());
    }

    /**
     * 🔴 分页属性只属于第一行
     *
     * <p>复制过去的话每一行都各自另起一页，纸上是「一页一行」，而渲染完全成功 ——
     * 多出来的那些空白页在 docx 里没有任何一处是异常的
     *
     * <p>📌 今天<b>不可达</b>：带 {@code pageBreakBefore} 的段落是目录标题与正文第一节标题
     * （{@code QlzgPlatformTemplateFactory} 的标题写入器），它们排的是 {@code outlineLvl}
     * 而不是首行缩进，压根进不了断段这一支。这一条钉的是那句兜底的 {@code unset} ——
     * 「哪天有人给一段正文排了分页」时它会响
     */
    @Test
    @DisplayName("分页属性只留在第一行——复制到每一行的话一段三行的话术会多出两页空白")
    void 分页属性不被复制到断出来的行() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph paragraph = doc.createParagraph();
            indentFirstLine(paragraph);
            paragraph.getCTP().getPPr().addNewPageBreakBefore();
            paragraph.createRun().setText("{{prose}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("prose", 多段话术);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        List<Shape> shapes = bodyShapes(outcome.bytes());
        assertEquals(3, shapes.size(), shapes.toString());
        assertEquals(1, shapes.stream().filter(Shape::pageBreak).count(),
                "只有第一行该另起一页。实际：" + shapes);
        assertTrue(shapes.get(0).pageBreak(), "另起一页的必须是第一行，不是最后一行");
    }

    /**
     * 🔴 机构可用的退出阀，钉住的是判据里那个「非零」
     *
     * <p>某一段刻意要「多行、但后续行不缩进」（署名块、地址块那一类）时，
     * 在模板里把那段的首行缩进显式设成 0 即可 —— 判据问的是「有没有<b>非零</b>的首行缩进」，
     * 写成 0 就整段跳过，行为与今天逐字相同
     *
     * <p>🔴 两个属性都要写 0，因为两个渲染器认的不是同一个：{@code w:firstLineChars}
     * 是东亚扩展、Word 认它，而 LibreOffice 只认 {@code w:firstLine}
     * （与工厂 {@code BODY_FIRST_LINE_TWIPS} 那句「两个都写不是冗余」是同一条事实）
     */
    @Test
    @DisplayName("显式把首行缩进设成 0 是机构的退出阀——那一段与今天逐字相同")
    void 显式把首行缩进设成零是机构的退出阀() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph paragraph = doc.createParagraph();
            CTInd ind = paragraphProperties(paragraph).addNewInd();
            ind.setFirstLineChars(BigInteger.ZERO);
            ind.setFirstLine(BigInteger.ZERO);
            paragraph.createRun().setText("{{prose}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("prose", 多段话术);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        List<Shape> shapes = bodyShapes(outcome.bytes());
        assertEquals(1, shapes.size(), "两个渲染器都不会缩进这一段，缺陷不成立，不该断。实际：" + shapes);
        assertEquals(countNewlines(多段话术), shapes.get(0).cr(), "原样留着 <w:cr/>");
        assertEquals(BigInteger.ZERO, shapes.get(0).firstLineChars(), "那个 0 也要原样留着，不许被抹掉");
    }

    /**
     * 🔴 只有 {@code left} + {@code hanging} 的段落不会被断 —— 这一条钉的是<b>封面</b>那几行
     *
     * <p>判据的第二个条件问的是「有没有非零的<b>首行</b>缩进」，而挂缩进表达的是
     * 「首行顶格、其余行落在 left 上」，它<b>没有</b> {@code w:firstLine}
     * ⇒ 缺陷在这一段上压根不成立
     *
     * <p>🔴 与上一条退出阀<b>不是</b>同一件事，两条都要留：那一条钉的是「首行缩进显式为 0」，
     * 这一条钉的是「{@code w:ind} 存在、但里面只有 left/hanging」。
     * 两次变异实测（各自单独 {@code cp .bak}，{@code mv} 还原后 {@code touch}）：
     * <ul>
     * <li><b>L</b>：{@code hasNonZeroFirstLine} 开头加一句
     *     {@code if (ind.isSetLeft() || ind.isSetHanging()) return true;}
     *     ⇒ <b>只红这一条</b>（{@code expected: <1> but was: <3>}，三段都 {@code firstLineChars=null}），
     *     退出阀那条<b>绿</b> —— 两条用例各钉判据的一半，删掉任何一条都会留下一个没人看着的错法；</li>
     * <li><b>K</b>：判据改成恒真 ⇒ <b>两条一起红</b>（这一条与退出阀）。</li>
     * </ul>
     * 它的失效形状就是封面：{@code appraiser_names} 一行一个估价师，
     * 被断成三段之后工厂手排的那套挂缩进对齐全部作废，纸上封面散架 ——
     * 而渲染成功、闸 B 全绿、复核全绿、残留为空
     */
    @Test
    @DisplayName("只有挂缩进（left + hanging）的段落不会被断——封面那几行的对齐是工厂手排的")
    void 只有挂缩进的段落不会被断() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph paragraph = doc.createParagraph();
            CTInd ind = paragraphProperties(paragraph).addNewInd();
            ind.setLeft(挂缩进缇值);
            ind.setLeftChars(挂缩进字符数);
            ind.setHanging(挂缩进缇值);
            ind.setHangingChars(挂缩进字符数);
            paragraph.createRun().setText("{{appraiser_names}}");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("appraiser_names", 多段话术);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        List<Shape> shapes = bodyShapes(outcome.bytes());
        assertEquals(1, shapes.size(), "挂缩进不是首行缩进，缺陷不成立，不该断。实际：" + shapes);
        Shape shape = shapes.get(0);
        assertEquals(countNewlines(多段话术), shape.cr(), "原样留着 <w:cr/>");
        assertNull(shape.firstLineChars(), "这一段从来没有首行缩进，也不该被凭空加上一个");
    }

    /**
     * 🔴 含超链接的段落整段跳过，而这条用例钉的是<b>为什么</b>必须跳
     *
     * <p>断段是把新 run <b>追加</b>到段落末尾的（{@code createRun} 只能追加），
     * 而 {@code w:hyperlink} 里的 run 是它的子元素、搬不动 —— 于是硬搬的结果是：
     * 链接留在原地，正文第一行跑到链接<b>后面</b>去了。纸上「参照标准」四个字
     * 出现在一段话的中间，而渲染成功、复核全绿、残留为空
     *
     * <p>🔴 断言落在 {@code childOrder}（CTP 的直接子元素按文档顺序的局部名）而不是
     * {@code getText()}：前者是 XML 的<b>事实</b>，后者要经过 POI 对
     * 「{@code w:cr} 算不算文本」「超链接里的 run 算不算本段的 run」这两个问题的回答，
     * 拿它当判据等于把断言建立在另一个待验证的行为上
     */
    @Test
    @DisplayName("含超链接的段落整段跳过：硬搬会把正文挪到链接后面去")
    void 含超链接的段落整段跳过() throws Exception {
        byte[] template = bytesOf(doc -> {
            XWPFParagraph paragraph = doc.createParagraph();
            indentFirstLine(paragraph);
            paragraph.createRun().setText("{{prose}}");
            paragraph.createHyperlinkRun("http://example.invalid/").setText("参照标准");
        });

        Map<String, Object> model = new HashMap<>();
        model.put("prose", 多段话术);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        List<Shape> shapes = bodyShapes(outcome.bytes());
        assertEquals(1, shapes.size(), "整段跳过，不断。实际：" + shapes);
        Shape shape = shapes.get(0);
        assertEquals(countNewlines(多段话术), shape.cr(), "原样留着 <w:cr/>");
        assertTrue(shape.childOrder().endsWith("hyperlink"),
                "链接仍然排在正文之后（模板里就是这个顺序）。实际子元素顺序：" + shape.childOrder());
        assertTrue(shape.text().contains("第一段") && shape.text().contains("参照标准"),
                "一个字都不能丢。实际：" + shape.text());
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

    /** 一份产物正文里的换行元素计数，按「在不在表格内」分开 */
    private record Breaks(int outsideCr, int outsideBr, int insideCr, int insideBr) {
    }

    /**
     * 数一份产物<b>正文</b>里的换行元素
     *
     * <p>🔴 刻意不复用 {@link #collectUnderlines} 那条遍历：它把表格内外的 run 混进
     * <b>同一个</b>清单，而这一条要问的正是「内外分得开吗」——
     * 复用的话「表内也补了 {@code <w:cr/>}」这种错法在断言里看不出来
     *
     * <p>⚠️ 只走 {@code getBodyElements()}，<b>不含</b>页眉页脚：页眉里的换行是<b>版式</b>
     * 的一部分（机构名与报告编号分行），不是话术数据，混进来会让期望值失去意义
     *
     * <p>📌 {@code w:cr} 与 {@code w:br} 在 schema 里都是<b>可重复</b>的，所以
     * {@code CTR} 上只有 {@code sizeOfCrArray()} / {@code sizeOfBrArray()}，
     * 没有 {@code getCr()} —— 与 {@code CTRPr} 的 {@code sizeOfUArray()} 同一条形状
     */
    private static Breaks breaks(byte[] content) throws Exception {
        int[] counts = new int[4];
        try (XWPFDocument doc = QlzgDocxIo.open(content)) {
            for (IBodyElement element : doc.getBodyElements()) {
                countBreaks(element, false, counts);
            }
        }
        return new Breaks(counts[0], counts[1], counts[2], counts[3]);
    }

    private static void countBreaks(IBodyElement element, boolean insideTable, int[] counts) {
        if (element instanceof XWPFParagraph paragraph) {
            for (XWPFRun run : paragraph.getRuns()) {
                CTR ctr = run.getCTR();
                int base = insideTable ? 2 : 0;
                counts[base] += ctr.sizeOfCrArray();
                counts[base + 1] += ctr.sizeOfBrArray();
            }
        } else if (element instanceof XWPFTable table) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (IBodyElement inner : cell.getBodyElements()) {
                        countBreaks(inner, true, counts);
                    }
                }
            }
        }
    }

    private static int countNewlines(String text) {
        return (int) text.chars().filter(c -> c == '\n').count();
    }

    /** 夹具：给一个段落排上工厂那样的首行缩进（🔴 必须在 {@code createRun} 之前调） */
    private static void indentFirstLine(XWPFParagraph paragraph) {
        CTInd ind = paragraphProperties(paragraph).addNewInd();
        ind.setFirstLineChars(缩进字符数);
        ind.setFirstLine(缩进缇值);
    }

    private static CTPPr paragraphProperties(XWPFParagraph paragraph) {
        CTP ctp = paragraph.getCTP();
        return ctp.isSetPPr() ? ctp.getPPr() : ctp.addNewPPr();
    }

    /**
     * 一份产物正文里每个段落的<b>形状</b>
     *
     * @param text           {@code XWPFParagraph#getText()}（只用来断「字没丢」，不用来断顺序）
     * @param cr             段落里 {@code <w:cr/>} 的条数
     * @param fontSize       第一个带字号的 run 的磅值；一个都没有时为 {@code null}
     * @param pageBreak      有没有 {@code <w:pageBreakBefore/>}
     * @param firstLineChars {@code w:ind/@w:firstLineChars}；没排时为 {@code null}
     * @param childOrder     CTP 的<b>直接子元素</b>按文档顺序的局部名，逗号连接
     */
    private record Shape(String text, int cr, Double fontSize, boolean pageBreak,
                         BigInteger firstLineChars, String childOrder) {
    }

    /**
     * 列出产物<b>正文</b>里每一个段落的形状
     *
     * <p>⚠️ 只走 {@code getBodyElements()} 里的段落，<b>不含</b>页眉页脚与表格：
     * 断段这一步本来就只走正文，把别的收进来会让「段落数」这个期望值失去意义
     */
    private static List<Shape> bodyShapes(byte[] content) throws Exception {
        List<Shape> sink = new ArrayList<>();
        try (XWPFDocument doc = QlzgDocxIo.open(content)) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    sink.add(shapeOf(paragraph));
                }
            }
        }
        return sink;
    }

    private static Shape shapeOf(XWPFParagraph paragraph) {
        CTP ctp = paragraph.getCTP();
        int cr = 0;
        Double fontSize = null;
        for (XWPFRun run : paragraph.getRuns()) {
            cr += run.getCTR().sizeOfCrArray();
            if (fontSize == null) {
                fontSize = run.getFontSizeAsDouble();
            }
        }
        CTPPr pPr = ctp.isSetPPr() ? ctp.getPPr() : null;
        BigInteger firstLineChars = pPr != null && pPr.isSetInd() && pPr.getInd().isSetFirstLineChars()
                ? pPr.getInd().getFirstLineChars()
                : null;
        boolean pageBreak = pPr != null && pPr.isSetPageBreakBefore();

        List<String> children = new ArrayList<>();
        NodeList list = ctp.getDomNode().getChildNodes();
        for (int i = 0; i < list.getLength(); i++) {
            Node child = list.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                children.add(child.getLocalName());
            }
        }
        return new Shape(paragraph.getText(), cr, fontSize, pageBreak, firstLineChars,
                String.join(",", children));
    }

    @FunctionalInterface
    private interface ThrowingConsumer<T> {
        void accept(T value) throws Exception;
    }

}
