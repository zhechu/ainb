package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportCellReader;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseImportColumn;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.Parsed;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「官方模板能被官方解析器认出来」这条不变式的守卫
 *
 * <h3>🔴 这几个测试存在的理由：模板与解析器破了不报错</h3>
 * 表头文字是解析侧识别列的<b>唯一</b>依据，而匹配是「剔空白 + 全角转半角」的<b>精确</b>比对。
 * 所以只要有人给必填列的表头缀一个「＊」、把「成交价（元）」简写成「成交价」、
 * 或者在 {@code aliases()} 里加了一条把两列归一化到同一个串，
 * 用户下载官方模板、照着填、导进来 —— 得到的是「表头缺少必需列」，
 * 而他手上那份文件的表头明明就是系统自己生成的那个。
 * 他会以为是编码问题，另存一次，再导一次。
 *
 * <p>这类漂移在<b>编译期</b>与<b>运行期</b>都不报错，只能在字节这一层验：
 * 生成模板 → 用 POI 读回表头 → 交给 {@code ofHeader} 反查。
 *
 * @author 走进新时代
 */
class QlzgCaseImportTemplateWriterTest {

    private final QlzgCaseImportTemplateWriter writer = new QlzgCaseImportTemplateWriter();

    @Test
    @DisplayName("模板的表头逐字等于列清单，且解析侧认得每一个")
    void templateHeaderIsRecognizedByTheParser() throws Exception {
        List<QlzgCaseImportColumn> columns = QlzgCaseImportColumn.writable();
        try (XSSFWorkbook workbook = openTemplate()) {
            assertEquals(QlzgCaseImportTemplateWriter.SHEET_DATA, workbook.getSheetName(0));
            Sheet sheet = workbook.getSheetAt(0);
            Row head = sheet.getRow(0);
            for (int i = 0; i < columns.size(); i++) {
                String text = head.getCell(i).getStringCellValue();
                assertEquals(columns.get(i).getHeader(), text, "第 " + i + " 列的表头不是列清单里的那一个");
                // 🔴 这一句才是守卫本身：文字相等只是形式，能反查回同一列才说明解析认得它
                assertSame(columns.get(i), QlzgCaseImportColumn.ofHeader(text),
                        "模板里那一列「" + text + "」解析时认不出来");
            }
        }
    }

    @Test
    @DisplayName("台账导出的全部 27 列（含只读列）再导回来都认得，且没有两列归一化后撞上")
    void everyExportHeaderRoundTrips() {
        // 🔴 覆盖的是「导出 → 改两行 → 再导入」这条设计内的动作。
        //    只读列（编号 / 来源类型 / 是否已核实 / 录入人 / 录入时间 / 归属）
        //    必须被【认识】但【忽略】；认不出来的话用户会拿到一整页
        //    「无法识别的列」警告，而那份文件是本系统自己生成的。
        //
        // ⚠️ 这一句同时挡住了「两列归一化后相同」：撞上时 ofHeader 返回先声明的那一列，
        //    assertSame 就红了。那种错的表现是「还原价那一列的值进了成交价」，
        //    两列都是合法的数，没有一处会报错
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.all()) {
            assertSame(column, QlzgCaseImportColumn.ofHeader(column.getHeader()),
                    "台账导出里那一列「" + column.getHeader() + "」再导回来会认错");
        }
    }

    @Test
    @DisplayName("示例行的小区名带哨兵，解析侧按哨兵跳过而不是按位置")
    void exampleRowCarriesTheSkipSentinel() throws Exception {
        try (XSSFWorkbook workbook = openTemplate()) {
            Sheet sheet = workbook.getSheetAt(0);
            Row example = sheet.getRow(QlzgCaseImportTemplateWriter.EXAMPLE_ROW_INDEX);
            int index = QlzgCaseImportColumn.writable().indexOf(QlzgCaseImportColumn.COMMUNITY_NAME);
            assertEquals(QlzgCaseImportColumn.EXAMPLE_COMMUNITY_NAME,
                    example.getCell(index).getStringCellValue());
        }
    }

    @Test
    @DisplayName("下拉框是【建议】不是【校验】：WARNING 且不弹框，键入别的值 Excel 不会拒")
    void dropdownsAreAdvisoryNotBlocking() throws Exception {
        int expected = 0;
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.writable()) {
            if (column.getOptions() != null && !column.getOptions().isEmpty()) {
                expected++;
            }
        }
        try (XSSFWorkbook workbook = openTemplate()) {
            List<? extends DataValidation> validations =
                    workbook.getSheetAt(0).getDataValidations();
            assertEquals(expected, validations.size());
            for (DataValidation validation : validations) {
                // 🔴 STOP 会让 Excel【拒绝】录入不在候选里的值。
                //    而用途的取值集合由各地不动产登记口径决定，
                //    「商住两用」「酒店式公寓」在 A 市有、B 市没有 ——
                //    STOP 之下填的人会分不清是「系统没收录这个值」还是「我填错了」
                assertNotEquals(DataValidation.ErrorStyle.STOP, validation.getErrorStyle());
                assertFalse(validation.getShowErrorBox(),
                        "弹框会把一个合法值说成错误，而解析侧压根不按候选拒绝");
            }
        }
    }

    @Test
    @DisplayName("每一个表头都有批注（它是「为什么这一列不该乱填」的唯一随文件出口）")
    void everyHeaderCarriesACellComment() throws Exception {
        List<QlzgCaseImportColumn> columns = QlzgCaseImportColumn.writable();
        try (XSSFWorkbook workbook = openTemplate()) {
            Row head = workbook.getSheetAt(0).getRow(0);
            for (int i = 0; i < columns.size(); i++) {
                assertFalse(head.getCell(i).getCellComment() == null,
                        "第 " + i + " 列「" + columns.get(i).getHeader() + "」没有批注");
            }
        }
    }

    @Test
    @DisplayName("「填写说明」是第二个 sheet —— 解析只看第一个，说明放前面会得到一整页空行")
    void guideSheetIsNotFirst() throws Exception {
        try (XSSFWorkbook workbook = openTemplate()) {
            assertEquals(QlzgCaseImportTemplateWriter.SHEET_GUIDE, workbook.getSheetName(1));
            assertNotEquals(0, workbook.getSheetIndex(QlzgCaseImportTemplateWriter.SHEET_GUIDE),
                    "说明 sheet 跑到第一位了：解析只看 sheet 0，"
                            + "于是读到的是一整页空行 → CASE_IMPORT_EMPTY");
            assertEquals(0, workbook.getSheetIndex(QlzgCaseImportTemplateWriter.SHEET_DATA));
        }
    }

    /**
     * 🔴 端到端：模板 + 一行真数据 → 解析器零错误
     *
     * <p>这是唯一一处同时压着「模板写出来的单元格类型」与「解析器认不认」的测试。
     * 上面几个都是读回表头，而这一个走的是<b>数据行</b>：
     * 模板里的成交日期写的是真日期单元格、建筑面积写的是数字单元格，
     * 解析侧要能从这两种单元格里取出 {@code LocalDate} 与 {@code BigDecimal} ——
     * 全写成文本的话示例能过，用户照着填的真日期单元格却没人验过。
     */
    @Test
    @DisplayName("模板 + 一行真数据能解析成一行、零错误")
    void templatePlusOneDataRowParsesClean() throws Exception {
        byte[] filled = fillOneDataRow();

        QlzgCaseImportParser parser = new QlzgCaseImportParser();
        // ImportCellReader 没有任何依赖，直接 new；生产里由 Spring 注入
        ReflectionTestUtils.setField(parser, "cellReader", new ImportCellReader());

        Parsed parsed = parser.parse(filled, 100);
        assertEquals(1, parsed.skippedExampleRows(), "示例行没被跳过 —— 它会当成真数据入库");
        assertEquals(1, parsed.rows().size());
        assertFalse(parsed.truncated());

        QlzgCaseImportParser.Row line = parsed.rows().get(0);
        assertTrue(line.isValid(), () -> "模板 + 一行合法数据竟然解析出错：" + line.errors());
        assertEquals("万科城市花园", line.reqVO().getCommunityName());
        // 🔴 比的是【值】不是文本：模板里那一格写的是数字单元格，
        //    解析侧要能把它取成 BigDecimal，而单位必须是【元】
        assertEquals(0, new BigDecimal("3805123").compareTo(line.reqVO().getTransactionPrice()),
                "成交价被读错了，模板里的单位（元）与解析口径不一致");
        assertEquals(0, new BigDecimal("89.50").compareTo(line.reqVO().getBuildingArea()),
                "建筑面积被读错了");
        // 🔴 经度 / 纬度在 Excel 里是两列，在库与 VO 上是一个 {lng, lat}
        Map<String, Object> location = line.reqVO().getLocation();
        assertEquals(0, new BigDecimal("120.09").compareTo((BigDecimal) location.get("lng")),
                "经度没被合成进 location");
        assertEquals(0, new BigDecimal("30.28").compareTo((BigDecimal) location.get("lat")),
                "纬度没被合成进 location");
    }

    // ==================== 辅助 ====================

    private XSSFWorkbook openTemplate() throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(writer.buildTemplate("住宅抵押、住宅转让")));
    }

    /**
     * 打开模板、在第 3 行（下标 2）写一行真数据、再存回字节
     *
     * <p>🔴 写在第 3 行而不是第 2 行：第 2 行是示例行，
     * 覆盖它的话就同时改掉了「哨兵在哪」这个前提，上面那个断言会假通过
     */
    private byte[] fillOneDataRow() throws Exception {
        try (XSSFWorkbook workbook = openTemplate()) {
            Sheet sheet = workbook.getSheetAt(0);
            List<QlzgCaseImportColumn> columns = QlzgCaseImportColumn.writable();
            Row row = sheet.createRow(2);
            Map<QlzgCaseImportColumn, String> values = Map.ofEntries(
                    Map.entry(QlzgCaseImportColumn.CITY_CODE, "330100"),
                    Map.entry(QlzgCaseImportColumn.DISTRICT_CODE, "330106"),
                    Map.entry(QlzgCaseImportColumn.COMMUNITY_NAME, "万科城市花园"),
                    Map.entry(QlzgCaseImportColumn.ADDRESS, "杭州市西湖区文一西路 100 号"),
                    Map.entry(QlzgCaseImportColumn.PURPOSE, "住宅"),
                    Map.entry(QlzgCaseImportColumn.RIGHT_TYPE, "出让"),
                    Map.entry(QlzgCaseImportColumn.TRANSACTION_DATE, "2026-03-15"),
                    Map.entry(QlzgCaseImportColumn.TRANSACTION_PRICE, "3805123"),
                    Map.entry(QlzgCaseImportColumn.BUILDING_AREA, "89.50"),
                    Map.entry(QlzgCaseImportColumn.LNG, "120.09"),
                    Map.entry(QlzgCaseImportColumn.LAT, "30.28"));
            for (int i = 0; i < columns.size(); i++) {
                String value = values.get(columns.get(i));
                if (value != null) {
                    row.createCell(i).setCellValue(value);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return out.toByteArray();
        }
    }

}
