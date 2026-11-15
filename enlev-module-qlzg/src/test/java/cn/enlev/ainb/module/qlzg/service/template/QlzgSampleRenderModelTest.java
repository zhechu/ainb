package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxRenderer;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgSampleRenderModel} 的行为钉
 *
 * <h3>🔴 这个类此前<b>零测试覆盖</b>，而它是闸 B 第 ③ 道（真渲染预演）唯一的模型来源</b></h3>
 * 实测全仓只有一个生产消费方：{@code QlzgTemplateGateB:480}。也就是说
 * <b>每一份</b>平台模板与<b>每一份</b>机构模板在发布前渲出来的那张预演件，
 * 数据都是这个类给的 —— 而它此前没有一条断言看着。
 *
 * <h3>🔴 这里守的失效形状：预览与导出<b>形状不同</b>，而三处检查都不报错</h3>
 * {@code QlzgReportTableColumns} 的类注释记着它：样例给 3 列、真表 9 列的话，
 * 评估师在预览里看到一张宽松的表、据此发布模板，导出时右侧挤出页边距被 Word 截掉，
 * 而渲染成功、闸 B 全绿、出稿成功。
 * <p>{@link #每一个表键都真渲得出来且列数与词表一致()} 是这条不变式的<b>端到端</b>版本：
 * 它不只比常量，而是把 14 张表<b>真的渲进一份 docx</b>、再把渲染产物里的表格拆回来数列。
 * 于是「常量对、但 poi-tl 少建了几列」这类中间层的偏差也一并被抓到。
 *
 * <h3>🔴 为什么这条断言落在<b>这个</b>类而不是 {@code QlzgDocxRendererTest}</h3>
 * 计划里原先写的是「{@code QlzgDocxRendererTest} 为每个新表键跑一次真实渲染」。
 * 落地时改到这里，因为要跑真渲染就得先有一份<b>模型</b>，而 14 张表的模型只有这个类会造 ——
 * 在渲染器测试里再造一份等于把样例行抄第二遍，而两份样例行漂开正是这里要防的事。
 * 渲染器测试仍然守着它自己那一半（符号喂错类型整份失败、缺键被清空）。
 *
 * @author 走进新时代
 */
class QlzgSampleRenderModelTest {

    /** 与 {@code QlzgSampleRenderModel.SAMPLE_CASE_COUNT} 同一个数（那里是 private） */
    private static final int SAMPLE_CASES = 3;

    @Test
    @DisplayName("14 个表键每一个都真渲得出来，且产物里的列数与词表声明的逐张相同")
    void 每一个表键都真渲得出来且列数与词表一致() throws Exception {
        byte[] template = bytesOf(doc -> {
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                // 🔴 符号取自 requiredSignOf 而不是手写 "#"：这样「词表说这张表该用什么符号」
                //    与「模板里实际写了什么符号」是同一个来源。手写 "#" 的话，
                //    词表把符号改成 "" 时这条用例会【继续绿】—— 它渲的是文本占位符，
                //    而那份文本恰好是样例模型给表格键的回落值
                String sign = QlzgTemplateModelKeys.requiredSignOf(key);
                assertNotNull(sign, key + " 在词表里没有符号");
                doc.createParagraph().createRun().setText("{{" + sign + key + "}}");
            }
        });

        Map<String, Object> model = sampleModelOf(template);
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        // 🔴 失败原因是 RenderException 的原文，里面点得出是哪个占位符 —— 打出来才有排查价值
        assertTrue(outcome.success(), outcome.failureReason());
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty(),
                "渲染完不该有任何残留：" + QlzgDocxRenderer.residuals(outcome.bytes()));

        List<List<List<String>>> rendered = tablesOf(outcome.bytes());
        assertEquals(QlzgTemplateModelKeys.TABLE_KEYS.size(), rendered.size(),
                "14 个表格占位符应当渲出 14 张表，实际渲出 " + rendered.size() + " 张");

        // 🔴 比【列数的多重集】而不是逐张按下标比：poi-tl 替换占位符的顺序不是本用例
        //    要钉的东西，而按下标比会在它哪天变了的时候给出一条说不清所以然的红。
        //    多重集足以抓住「某张表回落成了 3 列通用表」—— 那会让集合里多一个 3、少一个真值
        List<Integer> expected = new ArrayList<>();
        for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
            expected.add(QlzgReportTableColumns.columnsOf(key, SAMPLE_CASES).size());
        }
        List<Integer> actual = new ArrayList<>();
        for (List<List<String>> table : rendered) {
            actual.add(table.get(0).size());
        }
        Collections.sort(expected);
        Collections.sort(actual);
        assertEquals(expected, actual,
                "🔴 预览的列数与词表声明的列数不一致：少一列的话真表反而【更放得下】、没人会报，"
                        + "多一列的话预览放得下而导出溢出，渲染/闸 B/出稿三处都不报错");
    }

    @Test
    @DisplayName("词表外的表名回落到通用三列表，而不是抛异常")
    void 词表外的表名照常出图() throws Exception {
        byte[] template = bytesOf(doc ->
                doc.createParagraph().createRun().setText("{{#机构自己写的表}}"));

        QlzgDocxRenderer.RenderOutcome outcome =
                QlzgDocxRenderer.render(template, sampleModelOf(template));

        assertTrue(outcome.success(), outcome.failureReason());
        List<List<List<String>>> rendered = tablesOf(outcome.bytes());
        assertEquals(1, rendered.size());
        assertEquals(List.of("项目", "内容", "备注"), rendered.get(0).get(0),
                "🔴 这条回落【只】给词表外的名字用。闸 B 会按 UNKNOWN_FIELD 报它，"
                        + "但预览发生在闸 B 之前 —— 这里抛异常的话评估师点「预览」看到的是一句栈，"
                        + "而不是「渲染出来长这样 + 一条待修清单」");
    }

    @Test
    @DisplayName("形状固定的表在预览里印【真】行标签，于是标签列的宽度看得见")
    void 形状固定的表印真行标签() throws Exception {
        byte[] rendered = renderKey(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL);
        String text = allText(rendered);
        // 🔴 挑的是这张表里【最长】的那个标签：竖表最容易出的版式问题就是标签列太窄，
        //    把一个长标签折成三行，而行高跟着撑大、整张表跨页。预览里印真标签才看得见这件事。
        //    印「样例1」「样例2」的话标签列永远只占两格宽，评估师看到的是一张放得下的表，
        //    导出时真标签把它撑到跨页 —— 与列数那条同源，都是「预览的形状 != 导出的形状」
        assertTrue(text.contains("地形、地势、水文、土壤及工程地质"), text);
        assertTrue(text.contains("使用权面积(㎡)"), text);
        // 🔴 +1 是【表头行】：Tables.of(String[][]) 把 grid[0] 当表头（带样式），
        //    所以渲染产物的行数 = 列名一行 + 每个行标签一行。忘了这个 1 的表现是
        //    「预览比词表声明的多一行」，而下一个人会去词表里删一个行标签来「对齐」
        assertEquals(QlzgReportTableColumns.LAND_PHYSICAL_ROWS.size() + 1,
                tablesOf(rendered).get(0).size(), "行数应当等于词表声明的行数 + 表头");
    }

    /**
     * 🔴 数据格的占位文本长度<b>必须按列数分岔</b>，两个方向都要钉
     *
     * <p>这条用例是变异验证挖出来的：把 {@code labelRows} 的
     * {@code width <= 2 ? 长 : 短} 改成<b>一律用长的</b>，原先那 4 条用例<b>全绿</b>。
     * 而那个变异在生产上的后果是具体的：{@code case_main_table}（4 列）的每一格都塞进
     * 24 个字的占位文本，A4 上四列各占四分之一页宽，长文本把每格折成 3 行、
     * 一张 22 行的表在预览里跨两页 —— 而真表那些格子里装的是「正南」「2010」「102」
     * 这类短值，<b>实际一页就放下了</b>。评估师看到的预览比成品难看，
     * 于是他不再看预览，而预览正是这个类存在的唯一理由。
     *
     * <p>🔴 每张表<b>各自渲一份文档</b>，不是一份文档三张表：后者要靠
     * poi-tl 的替换顺序把产物对回键名，而那个顺序不是本用例要钉的东西
     */
    @Test
    @DisplayName("两列表的数据格用长占位文本、三列以上用短的")
    void 占位文本的长度按列数分岔() throws Exception {
        String longCell = "样例内容，用于检查这一格换行之后的行高与列宽";

        List<List<String>> twoColumn = dataRows(tablesOf(
                renderKey(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL)).get(0));
        assertEquals(longCell, twoColumn.get(0).get(1),
                "两列竖表的真实值是「临街状况良好，周边配套设施齐全」这类散文，"
                        + "而两列在 A4 上宽度充裕 —— 占位文本短了的话预览的行高比成品矮");

        List<List<String>> fourColumn = dataRows(tablesOf(
                renderKey(QlzgTemplateModelKeys.TABLE_CASE_MAIN)).get(0));
        assertEquals(QlzgReportTableColumns.CASE_MAIN_ROWS.size(), fourColumn.size());
        for (List<String> row : fourColumn) {
            // 🔴 从第 1 格起：第 0 格是行标签本身（印真标签，见上一条用例）
            for (int c = 1; c < row.size(); c++) {
                assertEquals("样例", row.get(c),
                        "🔴 第 " + c + " 列塞了长占位文本：三列以上的表宽度紧张，"
                                + "长文本会让预览溢出一张【实际不会溢出】的表，"
                                + "而一张恒溢出的预览与一张恒不溢出的预览一样没用");
            }
        }
    }

    /**
     * 🔴 求取比准价格表中间那 5 行的标签必须<b>取自算式的 CHAIN</b>，不是样例自己抄一份
     *
     * <p>真表的行标签来自<b>冻结快照</b>的 {@code steps[].label}，而那批 label 是
     * {@code MarketComparisonMethod} 按 CHAIN 写进去的。样例另抄一份字面量的后果是
     * <b>预览与导出分岔</b>，而分岔是静默的：两边都渲染成功、闸 B 三查全绿、
     * 报告照出，只有把预览件与成品并排看才发现行名不一样。
     *
     * <p>🔴 这不是假想形状，本仓<b>已经栽过一次</b>：样例原先写的是「交易情况修正<b>结果</b>」
     * 等五个带「结果」二字的字面量，而 CHAIN 里是「交易情况修正」。
     * 改成从 {@code chainParamKeys()} + {@code chainLabelOf()} 派生之后两边才同源。
     *
     * <p>⚠️ 参照件把这五步拆成 5 张小表、用词是「市场状况<b>调整</b>」「权益状况<b>调整</b>」，
     * 且把权益排在区位<b>之前</b>（{@code tech.txt:557/566/575/590/600}）。
     * 本仓一律按 CHAIN 的顺序与用词 —— 那是一处<b>已登记的刻意偏离</b>，
     * 阶段 6 对照参照件时不要当 BUG 去「修」
     */
    @Test
    @DisplayName("比准价格表的修正步标签与算式的 CHAIN 同源")
    void 比准价格表的修正步标签与算式同源() throws Exception {
        List<List<String>> rows = dataRows(tablesOf(
                renderKey(QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE)).get(0));

        List<String> expected = new ArrayList<>();
        expected.add(QlzgReportTableColumns.BENCHMARK_FIRST_ROW);
        for (String chainKey : MarketComparisonMethod.chainParamKeys()) {
            expected.add(MarketComparisonMethod.chainLabelOf(chainKey));
        }
        expected.add(QlzgReportTableColumns.BENCHMARK_LAST_ROW);

        assertEquals(expected, rows.stream().map(row -> row.get(0)).toList(),
                "🔴 预览里那 5 行的行名与算式 CHAIN 不一致：真表印的是冻结快照里 steps 的 label，"
                        + "而那批 label 就是 CHAIN 写进去的。样例另抄字面量的话，"
                        + "CHAIN 一改用词或顺序，预览与成品就分岔，而两边都渲染成功、闸 B 全绿");
    }


    @Test
    @DisplayName("求取评估价格表的末行只有一个值——横向合并被刻意推迟了")
    void 加权表的末行如实反映没有合并() throws Exception {
        List<List<List<String>>> rendered =
                tablesOf(renderKey(QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE));
        List<String> lastRow = rendered.get(0).get(rendered.get(0).size() - 1);
        assertEquals(List.of("估价对象评估单价(元/㎡)", "9845", "", ""), lastRow,
                "🔴 参照件这一行是一个横跨三列的合并格，本仓不做合并（做了就得给样例表也配一条"
                        + " MergeCellRule，否则「预览的形状 == 导出的形状」这条不变式只在这一张表上破了，"
                        + "而那条不变式正是 QlzgReportTableColumns 整个类存在的理由）。"
                        + "所以样例必须【如实】给出留空的两格，否则评估师在预览里看到三个填满的格子、"
                        + "导出时只有一个，他会认为是导出坏了");
    }

    // ---------------------------------------------------------------- 夹具

    /** 只含一个表格占位符的文档，渲出来（符号取自词表，与 {@code #每一个表键…} 同一个来源） */
    private static byte[] renderKey(String tableKey) throws Exception {
        byte[] template = bytesOf(doc -> doc.createParagraph().createRun()
                .setText("{{" + QlzgTemplateModelKeys.requiredSignOf(tableKey) + tableKey + "}}"));
        QlzgDocxRenderer.RenderOutcome outcome =
                QlzgDocxRenderer.render(template, sampleModelOf(template));
        assertTrue(outcome.success(), tableKey + " 渲染失败：" + outcome.failureReason());
        return outcome.bytes();
    }

    /** 扫一份模板、造样例模型。🔴 走的就是闸 B 第 ③ 道那条真实路径 */
    private static Map<String, Object> sampleModelOf(byte[] template) throws Exception {
        try (XWPFDocument doc = QlzgDocxIo.open(template)) {
            QlzgPlaceholderScanner.ScanResult scan = QlzgPlaceholderScanner.scan(doc);
            return QlzgSampleRenderModel.build(scan, null, null, null);
        }
    }

    /**
     * 建一份文档并<b>写出去再读回来</b>
     *
     * <p>🔴 必须序列化一次：生产路径上模板一律是从存储里读出来的字节，
     * 而 {@code createParagraph} 之后不序列化的文档与那份字节不是同一个东西
     */
    private static byte[] bytesOf(ThrowingConsumer<XWPFDocument> builder) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            builder.accept(doc);
            return QlzgDocxIo.toBytes(doc);
        }
    }

    /**
     * 一张表去掉表头行之后的那些行
     *
     * <p>🔴 {@code Tables.of(String[][])} 把 {@code grid[0]} 当<b>表头</b>（带样式），
     * 于是渲染产物的第一行是列名而不是数据。这个偏移是 {@code QlzgReportTableColumns}
     * 那些「22 行 / 7 行 / 23 行」计数与纸上行数之间<b>唯一</b>的差别，
     * 而它不报错：忘了减一的表现是「预览比词表声明的多一行」，
     * 下一个人会去词表里删一个行标签来对齐 —— 删掉的是一张真表要印的一行
     */
    private static List<List<String>> dataRows(List<List<String>> table) {
        return table.subList(1, table.size());
    }

    /** 把产物里的表格拆成 {@code 表 → 行 → 格}，在文档还开着的时候取完 */
    private static List<List<List<String>>> tablesOf(byte[] content) throws Exception {
        List<List<List<String>>> sink = new ArrayList<>();
        try (XWPFDocument doc = QlzgDocxIo.open(content)) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFTable table) {
                    List<List<String>> rows = new ArrayList<>();
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            cells.add(cell.getText());
                        }
                        rows.add(cells);
                    }
                    sink.add(rows);
                }
            }
        }
        return sink;
    }

    private static String allText(byte[] content) throws Exception {
        StringBuilder text = new StringBuilder();
        try (XWPFDocument doc = QlzgDocxIo.open(content)) {
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    text.append(paragraph.getText()).append('\n');
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        for (XWPFTableCell cell : row.getTableCells()) {
                            text.append(cell.getText()).append(' ');
                        }
                        text.append('\n');
                    }
                }
            }
        }
        return text.toString();
    }

    @FunctionalInterface
    private interface ThrowingConsumer<T> {
        void accept(T value) throws Exception;
    }

}
