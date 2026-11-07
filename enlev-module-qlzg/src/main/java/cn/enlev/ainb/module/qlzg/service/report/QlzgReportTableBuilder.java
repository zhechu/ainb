package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 两张结构件表格的<b>纯</b>构造器：一行数据 → 一格字串
 *
 * <h3>🔴 本类不读库，是刻意的</h3>
 * 「读哪些表、按什么口径读」与「怎么把读到的东西排成一张表」是两件事，
 * 而前者每加一个来源就要改一次。把它们分开之后：
 * ① 本类可以纯单测（不需要 H2、不需要 Mockito），
 * ② 取值口径漂移时坏的是 {@code QlzgReportComposeServiceImpl} 那一段，
 * 而列集 / 格式化 / 对齐这三件事<b>不会</b>跟着一起可疑。
 * 🔴 反过来的写法（构造器自己去查 {@code qlzg_case_match}）在本仓已经栽过一次：
 * {@code QlzgCalcSheetExporter} 的第一版把「取冻结口径」写在写单元格的方法里，
 * 于是「案例被改过一次之后这张表上单价 = 价 / 面积 不再成立」这个缺陷
 * 要在<b>两个</b>方法里各查一遍才看得见。
 *
 * <h3>🔴 表头一律来自 {@link QlzgReportTableColumns}，本类不再写一份</h3>
 * 那份常量同时被 {@code QlzgSampleRenderModel}（预览与闸 B ③）读，
 * 两边共用一份才能兑现「预览看到的列数就是导出的列数」。
 *
 * <h3>🔴 数字的格式化走 {@link QlzgReportValueFormatter}，与标量同一套口径</h3>
 * 不另写一个 {@code DecimalFormat}：表格里的「建筑面积」与正文里的「建筑面积（㎡）」
 * 必须是同一个数、同样的小数位。两处各写一份的话，
 * 差别出现在<b>第 3 位小数</b>上，而 R07（大写小写一致性）比的是取整之后的大写，抓不到它。
 *
 * @author 走进新时代
 */
public final class QlzgReportTableBuilder {

    /**
     * 空格子里印什么。🔴 复用标量那一个记号，理由见 {@link QlzgReportRenderModel#MARK_MISSING}：
     * 空单元格在纸面上<b>看不出</b>是「这一项没有值」还是「这一项的值就是空」，
     * 而一张印着 {@code 【缺值】} 的表是一份会被退回来改的报告，
     * 一张留白的表是一份会被签掉的报告
     */
    private static final String CELL_MISSING = QlzgReportRenderModel.MARK_MISSING;

    private QlzgReportTableBuilder() {
    }

    /**
     * 案例对比表的一行
     *
     * @param caseId            案例编号，即 {@code qlzg_case.id}
     * @param address           坐落
     * @param transactionDate   成交日期
     * @param buildingArea      建筑面积，<b>冻结口径</b>里那一个
     * @param unitPrice         成交单价，<b>冻结口径</b>里那一个
     * @param adjustedUnitPrice 修正后单价，取自引擎 {@code output_snapshot.steps[]}
     *                          里 {@code code = "case_<案例编号>"} 那一步的 {@code output}
     */
    public record CaseRow(Long caseId, String address, LocalDate transactionDate,
                          BigDecimal buildingArea, BigDecimal unitPrice,
                          BigDecimal adjustedUnitPrice) {
    }

    /**
     * 测算过程表的一行 = 引擎的一步
     *
     * @param methodName  测算方法名（{@code QlzgValuationMethodEnum} 的中文描述）
     * @param label       这一步的标签，取 {@code steps[].label}
     * @param output      这一步的输出，取 {@code steps[].output}
     * @param formulaText 这一步的算式，取 {@code steps[].formula_text}
     */
    public record CalcRow(String methodName, String label, String output, String formulaText) {
    }

    /**
     * 案例对比表。返回 {@code String[][]}，第 0 行是表头
     *
     * <p>🔴 {@code rows} 为空时返回<b>只有表头</b>的一张表，而不是 {@code null}：
     * 「这一份报告没有终选案例」是一个<b>业务事实</b>，它该被印出来
     * （评估师看到一张空表会去做终选）；
     * 而「成文引擎没能组装出这张表」是另一件事，由
     * {@link QlzgReportRenderModel} 记进 {@code missing} 并<b>不给这个键</b>。
     * 两条路径分开，才不会出现「一张空表被当成引擎坏了」或反过来。
     */
    public static String[][] caseTable(List<CaseRow> rows) {
        List<String> columns = QlzgReportTableColumns.CASE_COLUMNS;
        String[][] grid = newGrid(columns, rows == null ? 0 : rows.size());
        if (rows == null) {
            return grid;
        }
        for (int i = 0; i < rows.size(); i++) {
            CaseRow row = rows.get(i);
            String[] cells = grid[i + 1];
            cells[0] = row.caseId() == null ? CELL_MISSING : String.valueOf(row.caseId());
            cells[1] = text(row.address());
            cells[2] = date(row.transactionDate());
            cells[3] = number(row.buildingArea(), QlzgReportFieldKindEnum.AREA);
            cells[4] = number(row.unitPrice(), QlzgReportFieldKindEnum.AMOUNT);
            cells[5] = number(row.adjustedUnitPrice(), QlzgReportFieldKindEnum.AMOUNT);
        }
        return grid;
    }

    /**
     * 测算过程表。返回 {@code String[][]}，第 0 行是表头
     *
     * <p>🔴 {@code methodName} 在每一行上重复印，<b>不</b>做「同方法只在第一行印」的合并：
     * Word 的表格跨页时会把行拆开，合并过的单元格在第二页上是一个空的方法名，
     * 而读到那一页的人（评审会上一页一页翻）看不出这几行属于哪个方法。
     */
    public static String[][] calcTable(List<CalcRow> rows) {
        List<String> columns = QlzgReportTableColumns.CALC_COLUMNS;
        String[][] grid = newGrid(columns, rows == null ? 0 : rows.size());
        if (rows == null) {
            return grid;
        }
        for (int i = 0; i < rows.size(); i++) {
            CalcRow row = rows.get(i);
            String[] cells = grid[i + 1];
            cells[0] = text(row.methodName());
            cells[1] = text(row.label());
            cells[2] = text(row.output());
            cells[3] = text(row.formulaText());
        }
        return grid;
    }

    /** 建一张「表头 + n 行空格子」的网格，格子一律预置成空串（不是 {@code null}） */
    private static String[][] newGrid(List<String> columns, int rowCount) {
        String[][] grid = new String[rowCount + 1][columns.size()];
        grid[0] = columns.toArray(new String[0]);
        for (int i = 1; i <= rowCount; i++) {
            for (int c = 0; c < columns.size(); c++) {
                grid[i][c] = "";
            }
        }
        return grid;
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? CELL_MISSING : value;
    }

    private static String date(LocalDate value) {
        String rendered = QlzgReportValueFormatter.formatDate(value);
        return rendered == null ? CELL_MISSING : rendered;
    }

    private static String number(BigDecimal value, QlzgReportFieldKindEnum kind) {
        // 🔴 item 传 null：表格里这几列没有对应的 param_schema 项
        //    （案例的面积与单价是【案例的】，不是标的的），
        //    于是小数位走 kind 的默认值 —— AREA 两位、AMOUNT 两位。
        //    这与正文里「建筑面积（㎡）」用的是同一个默认，两边不会分岔
        String rendered = QlzgReportValueFormatter.formatNumber(value, kind, null);
        return rendered == null ? CELL_MISSING : rendered;
    }

}
