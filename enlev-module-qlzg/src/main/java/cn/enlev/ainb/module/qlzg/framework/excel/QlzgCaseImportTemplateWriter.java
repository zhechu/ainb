package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseImportColumn;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 案例导入模板的生成器（§11.2.3「模板下载」）
 *
 * <h3>🔴 为什么是 POI 直写，而不是 {@code ExcelUtils.write(response, name, sheet, head, data)}</h3>
 * 模板要三样动态表头那一支给不了的东西：
 * <ol>
 *   <li><b>下拉框</b>。{@code SelectSheetWriteHandler} 需要一个带 {@code @ExcelProperty} 的
 *       {@code Class} 表头，而本模板的列来自 {@link QlzgCaseImportColumn}（决策：不按品类 JSON 生成列）；
 *       更要紧的是它把校验设成 {@code ErrorStyle.STOP} —— Excel 会<b>拒绝</b>录入不在候选里的值。
 *       而 {@link QlzgCaseImportColumn} 的类注释写死了「下拉候选是<b>建议</b>不是<b>校验</b>」：
 *       「商住两用」在 A 市有、B 市没有，STOP 会让一条合法的 B 市案例填不进去，
 *       而填的人分不清是「系统没收录这个值」还是「我填错了」。所以这里用
 *       {@code WARNING} + {@code setShowErrorBox(false)}：箭头在、随便键入、不弹框。</li>
 *   <li><b>批注</b>。批注要挂在<b>已经存在</b>的单元格上，而 FastExcel 的
 *       {@code SheetWriteHandler.afterSheetCreate} 跑在表头单元格被写出来之前。
 *       能拿到单元格的钩子是 {@code CellWriteHandler}，但动态表头那一支
 *       （{@code ExcelUtils} 第 62 行）压根没有注册 handler 的入口。</li>
 *   <li><b>示例行</b>。模板<b>不留空表</b>：一份只有表头的模板，用户看不出「成交日期」要填什么格式、
 *       「建筑面积」要不要带单位，而他试出来的格式未必是解析器认的那个。</li>
 * </ol>
 *
 * <p>⚠️ 代价是本类要自己管 POI 的样式对象。POI 已经在 classpath 上（fastexcel 传 5.4.1、
 * {@code poi-ooxml-full} 直接声明），{@code enlev-dependencies} 把全 artifact 钉死在 5.4.1，
 * 所以这里<b>不要</b>另引一个版本。
 *
 * <h3>🔴 表头文字<b>逐字</b>取自 {@link QlzgCaseImportColumn#getHeader()}，一个字符都不能加</h3>
 * 解析侧按 {@code ofHeader} 做「剔空白 + 全角转半角」的<b>精确</b>匹配，
 * 而它<b>刻意不做</b>模糊匹配（理由见那个枚举的类注释）。所以：
 * <ul>
 *   <li>给必填列的表头加个「＊」→ 官方模板<b>自己</b>识别不出这一列，
 *       报出来的是「表头缺少必需列：城市码」，而用户手上的文件明明写着「城市码＊」；</li>
 *   <li>把「成交价（元）」简写成「成交价」→ 同上，且它会与「还原后成交价（元）」的模糊命中问题一起回来。</li>
 * </ul>
 * 「必填」这件事靠<b>底色 + 批注</b>表达，不靠改文字。
 *
 * <h3>🔴 先生成完整字节、再设响应头、最后一次性写出</h3>
 * {@code ExcelUtils.write} 是「先写流、后设头」的，而流一写完响应就提交了，
 * 那两个头再设也发不出去（实测 4815 字节的小文件同样如此）。本类反过来：
 * 工作簿先落进 {@code byte[]}，中途出错的话响应还没被碰过、全局异常处理器能正常返回 JSON；
 * 成功的话头<b>一定</b>在体之前发出。模板只有几 KB，不值得为省这点内存去换一个坏掉的
 * {@code Content-Disposition}。
 *
 * <h3>⚠️ 第二个 sheet 是「填写说明」，它<b>必须</b>在第一个之后</h3>
 * 解析只看第一个 sheet（{@code FastExcelFactory.readSheet(0)}）。把说明放在第一个 sheet
 * 的话，读到的是一整页空行 → {@code CASE_IMPORT_EMPTY}，
 * 而 {@code CASE_IMPORT_FILE_INVALID} 的文案里已经把这件事写成了提醒。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class QlzgCaseImportTemplateWriter {

    /** 第一个 sheet 的名字，也就是解析器读的那一个 */
    public static final String SHEET_DATA = "案例数据";

    /** 第二个 sheet 的名字。⚠️ 必须在 {@link #SHEET_DATA} 之后创建，见类注释 */
    public static final String SHEET_GUIDE = "填写说明";

    /** 示例行的行号（0 起）：0 是表头，1 是示例 */
    public static final int EXAMPLE_ROW_INDEX = 1;

    /**
     * 下拉框覆盖到第几行
     *
     * <p>🔴 数据有效性是按<b>区间</b>存的，不是逐格存的，所以这个数开大不增加文件体积。
     * 但也别开到无穷：超过单次导入上限的行会被 {@code CASE_IMPORT_TOO_MANY_ROWS} 整份拒掉，
     * 给用户一个填了也导不进去的下拉区没有任何意义。
     */
    private static final int DROPDOWN_LAST_ROW = 20_000;

    /** 列宽上限（字符数）。备注那一列的示例很长，不设上限的话它会占满一整屏 */
    private static final int MAX_COLUMN_WIDTH = 48;

    /**
     * 下拉候选拼成公式后的长度上限
     *
     * <p>🔴 Excel 对显式列表约束有 255 字符的硬限制，超了 POI 不报错、
     * 而是生成一个 Excel 打开时提示「文件已损坏」的工作簿 ——
     * 所以宁可这一列没有下拉，也不能让它把整份模板变成废文件。
     * 当前最长的候选（朝向，9 个值）拼起来 22 字符，离上限很远；
     * 这道守卫是给「哪天有人把 30 个用途写进 options」准备的。
     */
    private static final int MAX_DROPDOWN_FORMULA_LENGTH = 250;

    /**
     * 生成模板并写进响应
     *
     * @param response      响应
     * @param caseKindLabel 案例库类型的显示名，只用于<b>文件名</b>；
     *                      🔴 它<b>不</b>影响列集合（决策：不按品类生成不同的列），
     *                      校验它是否存在是调用方（{@code QlzgCaseImportServiceImpl#validateCaseKind}）的事
     */
    public void write(HttpServletResponse response, String caseKindLabel) throws IOException {
        byte[] bytes = buildTemplate(caseKindLabel);
        response.setContentType("application/vnd.ms-excel;charset=UTF-8");
        // 🔴 URLEncoder 把空格编成 '+'，而 '+' 在文件名里就是字面的加号；换成 %20 才对。
        //    品类名是机构自己填的（如「住宅 抵押」），带空格完全可能
        String filename = HttpUtils.encodeUtf8(buildFilename(caseKindLabel)).replace("+", "%20");
        response.addHeader("Content-Disposition", "attachment;filename=" + filename);
        response.getOutputStream().write(bytes);
    }

    public String buildFilename(String caseKindLabel) {
        return "案例导入模板-" + (caseKindLabel == null || caseKindLabel.isBlank()
                ? "通用" : caseKindLabel) + ".xlsx";
    }

    /**
     * 生成模板的字节。🔴 与 {@link #write} 分开是为了让测试能拿到工作簿本身 ——
     * 「官方模板能被官方解析器认出来」这条不变式只能在字节这一层验，
     * 而它一旦破了不报错：表现是用户下载模板、照着填、导进来一列都没识别
     */
    public byte[] buildTemplate(String caseKindLabel) throws IOException {
        List<QlzgCaseImportColumn> columns = QlzgCaseImportColumn.writable();
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet sheet = workbook.createSheet(SHEET_DATA);
            writeHead(workbook, sheet, columns);
            writeExampleRow(workbook, sheet, columns);
            // 表头常驻：填到第 300 行的人需要能看见「成交价（元）」那个单位
            sheet.createFreezePane(0, 1);
            writeGuideSheet(workbook, columns, caseKindLabel);
            workbook.setActiveSheet(0);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    // ==================== 第一个 sheet：表头 + 示例行 ====================

    private void writeHead(XSSFWorkbook workbook, XSSFSheet sheet,
                           List<QlzgCaseImportColumn> columns) {
        CellStyle requiredStyle = headStyle(workbook, true);
        CellStyle optionalStyle = headStyle(workbook, false);
        CreationHelper helper = workbook.getCreationHelper();
        Drawing<?> drawing = sheet.createDrawingPatriarch();

        XSSFRow row = sheet.createRow(0);
        row.setHeightInPoints(30f);
        for (int i = 0; i < columns.size(); i++) {
            QlzgCaseImportColumn column = columns.get(i);
            XSSFCell cell = row.createCell(i);
            cell.setCellValue(column.getHeader());
            cell.setCellStyle(column.isRequiredColumn() ? requiredStyle : optionalStyle);
            sheet.setColumnWidth(i, columnWidth(column));
            addComment(drawing, helper, cell, i, commentOf(column));
            addDropdown(sheet, helper, i, column);
        }
    }

    /**
     * 表头批注的文字
     *
     * <p>🔴 它就是 {@link QlzgCaseImportColumn#getNote()}，<b>不是</b>另写一份。
     * 那个枚举的类注释里写着「三个出口一份列清单，少一处就是漂移」，
     * 而批注文字正是最容易漂的那一处：模板里说「单位是元」、
     * 解析报错时说「填 380.51 会被理解成 380 元 5 角」，两句各写一份的话，
     * 哪天口径改了只会改到一处。
     */
    private String commentOf(QlzgCaseImportColumn column) {
        StringBuilder sb = new StringBuilder();
        sb.append(column.isRequiredColumn() ? "【必需列】" : "【选填列】")
                .append(" 类型：").append(column.getDataType().getDescription()).append('\n');
        if (column.getNote() != null) {
            sb.append(column.getNote()).append('\n');
        }
        if (column.getExample() != null) {
            sb.append("示例：").append(exampleText(column));
        }
        return sb.toString();
    }

    private void addComment(Drawing<?> drawing, CreationHelper helper,
                            XSSFCell cell, int index, String text) {
        ClientAnchor anchor = helper.createClientAnchor();
        anchor.setCol1(index);
        anchor.setRow1(0);
        anchor.setCol2(index + 5);
        anchor.setRow2(12);
        Comment comment = drawing.createCellComment(anchor);
        comment.setString(helper.createRichTextString(text));
        comment.setAuthor("启凌智估");
        cell.setCellComment(comment);
    }

    /**
     * 给这一列加下拉框
     *
     * <p>🔴 {@code WARNING} + {@code setShowErrorBox(false)}，<b>不是</b> {@code STOP}：
     * 候选是建议不是校验，理由见类注释第 1 条与 {@link QlzgCaseImportColumn} 的类注释。
     */
    private void addDropdown(XSSFSheet sheet, CreationHelper helper,
                             int index, QlzgCaseImportColumn column) {
        List<String> options = column.getOptions();
        if (options == null || options.isEmpty()) {
            return;
        }
        int formulaLength = options.stream().mapToInt(String::length).sum() + options.size() * 3;
        if (formulaLength > MAX_DROPDOWN_FORMULA_LENGTH) {
            return;
        }
        DataValidationHelper validationHelper = sheet.getDataValidationHelper();
        DataValidationConstraint constraint = validationHelper.createExplicitListConstraint(
                options.toArray(new String[0]));
        CellRangeAddressList range = new CellRangeAddressList(
                EXAMPLE_ROW_INDEX, DROPDOWN_LAST_ROW, index, index);
        DataValidation validation = validationHelper.createValidation(constraint, range);
        validation.setErrorStyle(DataValidation.ErrorStyle.WARNING);
        validation.setShowErrorBox(false);
        validation.setSuppressDropDownArrow(true);
        sheet.addValidationData(validation);
    }

    private void writeExampleRow(XSSFWorkbook workbook, XSSFSheet sheet,
                                 List<QlzgCaseImportColumn> columns) {
        CellStyle textStyle = exampleStyle(workbook, false);
        CellStyle dateStyle = exampleStyle(workbook, true);
        XSSFRow row = sheet.createRow(EXAMPLE_ROW_INDEX);
        for (int i = 0; i < columns.size(); i++) {
            QlzgCaseImportColumn column = columns.get(i);
            XSSFCell cell = row.createCell(i);
            cell.setCellStyle(textStyle);
            String example = exampleText(column);
            if (example == null) {
                continue;
            }
            // 🔴 按声明的数据类型写：STRING 列写文本、数字列写数、日期列写真日期单元格，
            //    让示例走的正是解析器将来要走的<b>同一条</b>分支。
            //    全写成文本的话，示例能过、用户照着填的真日期单元格却没人验过
            switch (column.getDataType()) {
                case STRING -> cell.setCellValue(example);
                case DECIMAL -> cell.setCellValue(new BigDecimal(example).doubleValue());
                case INTEGER -> cell.setCellValue(Long.parseLong(example));
                case DATE -> {
                    cell.setCellValue(LocalDate.parse(example));
                    cell.setCellStyle(dateStyle);
                }
            }
        }
    }

    /**
     * 示例行里这一格该写什么
     *
     * <p>🔴 小区名那一格写的是 {@link QlzgCaseImportColumn#EXAMPLE_COMMUNITY_NAME}
     * 这个<b>哨兵</b>，而不是它自己的 {@code example}。两者差一段前缀，
     * 而解析侧是<b>按哨兵</b>跳过示例行的（刻意不按位置判：用户会删掉示例行、
     * 会在它下面插几行、也可能留着当参照，按位置判会把第一条真数据静默吃掉）。
     * 少这一句替换的表现是：导入结果说「成功 199 条」，
     * 用户数了数文件里是 200 条 —— 不，是<b>反</b>过来的：
     * 示例行会当成真数据入库，台账里多出一条「万科城市花园」，
     * 而它的成交价是模板里那个 3805123。
     */
    private String exampleText(QlzgCaseImportColumn column) {
        if (column == QlzgCaseImportColumn.COMMUNITY_NAME) {
            return QlzgCaseImportColumn.EXAMPLE_COMMUNITY_NAME;
        }
        return column.getExample();
    }

    // ==================== 第二个 sheet：填写说明 ====================

    /**
     * 写「填写说明」sheet
     *
     * <p>🔴 说明列<b>逐字</b>取自 {@link QlzgCaseImportColumn#getNote()}，与批注同源，
     * 所以这里没有第二份口径。
     *
     * <p>⚠️ 这里<b>刻意不复制</b>导入向导第一屏那段「无法逐条附证据、一律未核实」的告知
     * （{@code QlzgCaseImportServiceImpl.IMPORT_NOTICE}）：
     * 那段话要确认的人是<b>点「开始导入」的那个人</b>，而只有他能上传来源说明文件 ——
     * 填 Excel 的人可能是他手下的助理，助理确认不了这件事。
     * 复制一份到这里既会造成两份文案漂移，又会让人以为「在 Excel 里读到了就算告知过了」。
     * 这里只留一句指向向导第一屏的话。
     */
    private void writeGuideSheet(XSSFWorkbook workbook, List<QlzgCaseImportColumn> columns,
                                 String caseKindLabel) {
        XSSFSheet sheet = workbook.createSheet(SHEET_GUIDE);
        CellStyle titleStyle = guideTitleStyle(workbook);
        CellStyle bodyStyle = guideBodyStyle(workbook);
        CellStyle headStyle = headStyle(workbook, false);
        sheet.setColumnWidth(0, 20 * 256);
        sheet.setColumnWidth(1, 8 * 256);
        sheet.setColumnWidth(2, 8 * 256);
        sheet.setColumnWidth(3, 24 * 256);
        sheet.setColumnWidth(4, 90 * 256);

        int rowIndex = 0;
        rowIndex = guideLine(sheet, rowIndex, titleStyle,
                "案例批量导入 —— 填写说明");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "案例库类型：" + (caseKindLabel == null || caseKindLabel.isBlank()
                        ? "（未指定）" : caseKindLabel));
        rowIndex = guideLine(sheet, rowIndex, bodyStyle, "");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【1】数据请填在第一个工作表「" + SHEET_DATA + "」里。解析只看第一个工作表 —— "
                        + "把数据放在第二张表的话，读到的是一整页空行。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【2】表头那一行的文字不要改、不要增删、不要调换顺序之外的东西。"
                        + "系统按表头文字认列，「成交价」与「成交价（元）」在它看来是两列不同的东西，"
                        + "改过名字的模板会得到「一列都没识别」。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【3】第 2 行是示例行，导入时会被自动跳过（按小区名里那段"
                        + "「【示例行，导入时会被跳过】」认，不是按位置认）。"
                        + "可以删掉它，也可以留着当参照；真数据从第 2 行或第 3 行开始都行。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【4】「成交价（元）」「还原后成交价（元）」的单位是【元】不是万元，必须大于 0。"
                        + "填 380.51 会被理解成 380 元 5 角。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【5】空行会被跳过而不是报错，所以可以用空行给数据分段。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【6】「编号」「来源类型」「是否已核实」「录入人」「录入时间」「归属」这六列"
                        + "只出现在台账导出里；导入时认识但一律忽略，并且会给一条说明为什么忽略的警告。"
                        + "所以「导出 → 改两行 → 再导入」是安全的。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle,
                "【7】这批案例的出处由导入向导第一屏上传的「来源说明文件」统一说明，"
                        + "Excel 里没有这一列，也没有办法逐条附证据文件。"
                        + "提交之前请在向导第一屏读那段告知。");
        rowIndex = guideLine(sheet, rowIndex, bodyStyle, "");

        XSSFRow head = sheet.createRow(rowIndex++);
        String[] labels = {"列名", "必需", "类型", "示例", "说明"};
        for (int i = 0; i < labels.length; i++) {
            XSSFCell cell = head.createCell(i);
            cell.setCellValue(labels[i]);
            cell.setCellStyle(headStyle);
        }
        for (QlzgCaseImportColumn column : columns) {
            XSSFRow row = sheet.createRow(rowIndex++);
            guideCell(row, 0, bodyStyle, column.getHeader());
            guideCell(row, 1, bodyStyle, column.isRequiredColumn() ? "是" : "否");
            guideCell(row, 2, bodyStyle, column.getDataType().getDescription());
            guideCell(row, 3, bodyStyle, exampleText(column));
            guideCell(row, 4, bodyStyle, column.getNote());
        }
        // 只读列也列出来，但标成「导入时忽略」：用户从台账导出改回来时会看到它们
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.all()) {
            if (column.isWritable()) {
                continue;
            }
            XSSFRow row = sheet.createRow(rowIndex++);
            guideCell(row, 0, bodyStyle, column.getHeader());
            guideCell(row, 1, bodyStyle, "忽略");
            guideCell(row, 2, bodyStyle, column.getDataType().getDescription());
            guideCell(row, 3, bodyStyle, null);
            guideCell(row, 4, bodyStyle, column.getNote());
        }
    }

    private int guideLine(XSSFSheet sheet, int rowIndex, CellStyle style, String text) {
        guideCell(sheet.createRow(rowIndex), 0, style, text);
        return rowIndex + 1;
    }

    private void guideCell(XSSFRow row, int index, CellStyle style, String text) {
        XSSFCell cell = row.createCell(index);
        if (text != null) {
            cell.setCellValue(text);
        }
        cell.setCellStyle(style);
    }

    // ==================== 样式 ====================

    /**
     * 表头样式
     *
     * <p>🔴 必需列与选填列<b>只差底色</b>，不改文字（理由见类注释「一个字符都不能加」那一节）。
     * 底色这件事本身也不是判据：用户把模板转成 csv、或者打印成黑白，底色就没了 ——
     * 所以「必需」同时还写在批注与「填写说明」里，三处同源，谁都不是唯一的一份。
     */
    private CellStyle headStyle(XSSFWorkbook workbook, boolean required) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        style.setFont(font);
        style.setFillForegroundColor(required
                ? IndexedColors.LIGHT_ORANGE.getIndex() : IndexedColors.GREY_25_PERCENT.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        style.setWrapText(true);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        style.setBorderTop(BorderStyle.THIN);
        return style;
    }

    private CellStyle exampleStyle(XSSFWorkbook workbook, boolean date) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setItalic(true);
        font.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
        style.setFont(font);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        if (date) {
            style.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
        }
        return style;
    }

    private CellStyle guideTitleStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        font.setFontHeightInPoints((short) 14);
        style.setFont(font);
        return style;
    }

    private CellStyle guideBodyStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        style.setVerticalAlignment(VerticalAlignment.TOP);
        style.setWrapText(true);
        return style;
    }

    // ==================== 列宽 ====================

    private int columnWidth(QlzgCaseImportColumn column) {
        int width = Math.max(displayWidth(column.getHeader()) + 2, 12);
        String example = exampleText(column);
        if (example != null) {
            width = Math.max(width, displayWidth(example) + 2);
        }
        return Math.min(width, MAX_COLUMN_WIDTH) * 256;
    }

    /** POI 的列宽单位是「1/256 个字符」，而一个汉字占两个字符宽 */
    private static int displayWidth(String text) {
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            width += text.charAt(i) > 0xFF ? 2 : 1;
        }
        return width;
    }

}
