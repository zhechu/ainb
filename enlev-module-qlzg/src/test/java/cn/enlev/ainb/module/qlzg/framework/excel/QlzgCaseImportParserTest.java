package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportCellReader;
import cn.enlev.ainb.module.infra.framework.formdesign.core.imports.ImportWidget;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseImportColumn;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.CellError;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.Parsed;
import cn.enlev.ainb.module.qlzg.framework.excel.QlzgCaseImportParser.Row;
import cn.idev.excel.FastExcelFactory;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_EMPTY;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_FILE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_HEADER_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_IMPORT_TOO_MANY_ROWS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgCaseImportParser}（案例导入的<b>解析层</b>）的单元测试
 *
 * <h3>🔴 这一层的全部缺陷都是静默的，所以只能在字节这一层验</h3>
 *
 * 解析层没有事务、没有库、没有 HTTP 状态码可以出错，它的失败形态一律是
 * 「导入结果说成功了，而数据不是用户填的那个」：
 *
 * <ul>
 *   <li>建成年份溢出时 {@code intValue()} 给出 {@code -539222987} —— 一个<b>合法的 int</b>，
 *       一路存进库，而 {@code built_year} 那一列在台账里显示成一个负数年份；</li>
 *   <li>经纬度只填一列时若合成半个 {@code location}，读它的人会以为这条案例有位置，
 *       而空间召回那一层对本行恒不命中；</li>
 *   <li>硬过滤列留空被报成<b>错误</b>的话，评估师一个合法的判断（「这条案例确实不知道城市」）
 *       就被系统替他否掉了；反过来不报<b>警告</b>，他得到的是「系统里没有案例」这个结论；</li>
 *   <li>示例行按<b>位置</b>跳而不是按哨兵跳的话，删掉示例行的用户会少导第一条真数据，
 *       而结果里只会说「成功 199 条」。</li>
 * </ul>
 *
 * 这四条都不会抛异常、不会写日志、不会让接口返回非 0 的 {@code code}。
 *
 * <h3>🔴 不 mock {@link ImportCellReader}，也不 mock FastExcel</h3>
 *
 * 本层的价值全在「一个真实的 xlsx 单元格里那段文本，最终变成了 VO 上的什么」这条链上。
 * mock 掉任何一环，测到的就只剩我自己写的那几行赋值 —— 而缺陷恰恰在环与环的<b>接缝</b>上：
 * {@code readNumber} 交回来的是一段<b>归一化过的十进制文本</b>（不是 {@code BigDecimal}），
 * {@code readDate} 交回来的是 {@code ISO_LOCAL_DATE} 文本，
 * 真日期单元格走的是 {@code readTemporalDirect} 那条捷径。
 * 换成桩就看不到这些形状了，而 {@link QlzgCaseImportParser#coerce} 的 switch 正是按它们写的。
 *
 * <p>{@code ImportCellReader} 自己没有任何依赖，直接 {@code new}（生产里由 Spring 注入），
 * 与 {@code QlzgCaseImportTemplateWriterTest} 同一种做法。
 *
 * <h3>⚠️ 本类<b>刻意不测</b>的东西</h3>
 *
 * 「200 条里 7 条错行 → 193 条入库」这条判据的<b>后半截</b>（不整批回滚、失败报告落成一份
 * 标红的 xlsx、「成交日早于基准日 400 天」打 R32 标记）在 Service 层
 * （{@code QlzgCaseImportServiceImpl} / {@code QlzgCaseService}），不在这里。
 * 本层能压住的是它的前半截：<b>错行不抛异常、好行一条不少地留在结果里、
 * 每条错都带着行号 + 列字母 + 列名 + 原因</b> —— 见
 * {@link #sevenBadRowsOutOfTwoHundredDoNotStopTheOther193()}。
 * 那三件事要是漏了，Service 层再怎么补救也拿不回「哪一格错了」。
 *
 * @author 走进新时代
 */
class QlzgCaseImportParserTest {

    /**
     * 12 列的表头，A..L
     *
     * <p>🔴 刻意<b>不</b>用 {@code QlzgCaseImportTemplateWriter} 造表头：
     * 模板只输出「正确的 21 列」，而这里要验的恰恰是<b>不正确</b>的表头
     * （缺列 / 认不出的列 / 只读列 / 重复列）。用模板的话这四种情形一个都造不出来。
     *
     * <p>⚠️ 列顺序与 {@link QlzgCaseImportColumn#writable()} 的声明顺序<b>不同</b>，
     * 这也是刻意的：解析靠表头文字反查列，不靠位置。
     * 按声明顺序摆的话「位置巧合对上」这类假通过就看不出来了。
     */
    private static final List<String> BASE_HEADER = List.of(
            "城市码",            // A  CITY_CODE         必需列 + 硬过滤
            "小区名",            // B  COMMUNITY_NAME    跳过示例行的哨兵在这一列
            "坐落",              // C  ADDRESS
            "用途",              // D  PURPOSE           必需列 + 硬过滤
            "权利性质",          // E  RIGHT_TYPE        必需列 + 硬过滤
            "成交日期",          // F  TRANSACTION_DATE  必需列
            "成交价（元）",      // G  TRANSACTION_PRICE 必需列，precision 2
            "建筑面积（㎡）",    // H  BUILDING_AREA     必需列，precision 2
            "建成年份",          // I  BUILT_YEAR        precision 0 + 四位判定
            "经度",              // J  LNG              不设精度
            "纬度",              // K  LAT              不设精度
            "备注");             // L  REMARK

    private static final int CITY_CODE_INDEX = 0;
    private static final int COMMUNITY_NAME_INDEX = 1;
    private static final int ADDRESS_INDEX = 2;
    private static final int PURPOSE_INDEX = 3;
    private static final int RIGHT_TYPE_INDEX = 4;
    private static final int TRANSACTION_DATE_INDEX = 5;
    private static final int TRANSACTION_PRICE_INDEX = 6;
    private static final int BUILT_YEAR_INDEX = 8;
    private static final int LNG_INDEX = 9;
    private static final int LAT_INDEX = 10;

    private static final int MAX_ROWS = 100;

    // ==================== D4 判据 ====================

    /**
     * 🔴 §11.2.3 的原话是「200 条里错 3 条，其余 197 条照常入库」，这里按判据原文取 7 条
     *
     * <p>三件事一起压：
     * <ol>
     *   <li><b>不抛异常</b>：抛了的话第一条错误就把整批打断，用户得改一处、导一次，
     *       来回几十轮 —— 这是导入功能最容易被骂的地方；</li>
     *   <li><b>错行也不从结果里消失</b>：它要在 {@code rows} 里占一个位置，
     *       只是 {@code isValid()} 为假。丢掉的话失败报告里就没有它，
     *       用户看到的是「成功 193 条」而不知道自己那 7 条错在哪；</li>
     *   <li><b>每条错都能定位</b>：行号（Excel 里的那个，不是「第几条数据」）、
     *       列字母、列名、原因、原文 —— 少一样，错误报告 Excel 就标不到那一格上。</li>
     * </ol>
     */
    @Test
    @DisplayName("🔴 D4：200 条里 7 条错行 → 193 条有效 / 7 条无效，逐条给出行号 + 列 + 原因")
    void sevenBadRowsOutOfTwoHundredDoNotStopTheOther193() {
        List<Integer> badIndexes = List.of(0, 33, 66, 99, 132, 165, 199);
        List<List<Object>> data = new ArrayList<>(200);
        for (int i = 0; i < 200; i++) {
            List<Object> row = goodRow();
            if (badIndexes.contains(i)) {
                row.set(TRANSACTION_DATE_INDEX, "待定");
            }
            data.add(row);
        }

        Parsed parsed = newParser().parse(xlsx(BASE_HEADER, data), 1000);

        assertEquals(200, parsed.rows().size(),
                "错行被丢掉了 —— §11.2.3 要的是「其余行照常入库」，而丢掉错行等于失败报告里没有它");
        assertEquals(193, parsed.rows().stream().filter(Row::isValid).count());

        List<Row> bad = parsed.rows().stream().filter(row -> !row.isValid()).toList();
        assertEquals(7, bad.size());
        for (int i = 0; i < badIndexes.size(); i++) {
            Row row = bad.get(i);
            // 🔴 行号是 Excel 里的那个：表头占第 1 行，所以第 i 条数据在第 i + 2 行。
            //    报「第几条数据」的话用户得自己换算，而换算错了就会改错行
            assertEquals(badIndexes.get(i) + 2, row.rowNo());
            assertEquals(1, row.errors().size());

            CellError error = row.errors().get(0);
            assertEquals(CellError.LEVEL_ERROR, error.level());
            assertEquals("F", error.columnLetter(), "列字母指错了 —— 错误报告会把别的格子标红");
            assertEquals("transactionDate", error.field());
            assertEquals("成交日期", error.fieldLabel(),
                    "报给用户看的必须是列头文字，不是 transactionDate 这样的英文属性名");
            assertEquals("待定", error.rawValue());
            assertFalse(error.message().isBlank(), "没有原因，用户拿到的是「第 N 行：不行」");
        }
    }

    // ==================== 表头三档处置 ====================

    /**
     * 🔴 缺必需列<b>抛</b>，而不是给每一行都加一条错误
     *
     * <p>整份文件的行都会缺那一列的数据，报成 20000 条行级错误是把一件事说了 20000 遍，
     * 而用户要改的是<b>表头</b>，不是那 20000 行。
     * {@code ErrorCodeConstants} 里那条纪律写得很直白：
     * 「不要把文件级错误塞进某一行的 errors 里 —— 塞进去的话前端拿到的是
     * 『第 2 行：缺少必需列』，而用户会去改第 2 行」。
     */
    @Test
    @DisplayName("缺必需列 → 抛，且文案一次列全缺的那几列")
    void missingRequiredHeadersThrowAndListEveryOneOfThem() {
        // 少了「成交价（元）」与「建筑面积（㎡）」两列
        List<String> header = List.of("城市码", "小区名", "用途", "权利性质", "成交日期");
        byte[] bytes = xlsx(header, List.of(Arrays.asList("330100", "万科城市花园", "住宅", "出让",
                "2026-03-15")));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> newParser().parse(bytes, MAX_ROWS));

        assertEquals(CASE_IMPORT_HEADER_MISSING.getCode(), ex.getCode());
        // 🔴 一次列全：只报第一个的话用户改一次、导一次，再看到下一个
        assertTrue(ex.getMessage().contains("成交价（元）、建筑面积（㎡）"), ex.getMessage());
    }

    /**
     * 认不出的列 → <b>警告</b>，值被忽略，行照常入库
     *
     * <p>🔴 不拦：它多半是用户自己加的备注列，拦掉的话他就得先删列才能导 ——
     * 而他加那一列没有恶意。警告要说的是「里面的值会被忽略」，
     * 因为不说的话他会以为那一列进去了。
     */
    @Test
    @DisplayName("认不出的列 → 警告（field 为空）、值被忽略、行照常入库")
    void unrecognizedHeaderBecomesAWarningAndItsValuesGoNowhere() {
        List<String> header = new ArrayList<>(BASE_HEADER);
        header.add("我的私备注");
        List<Object> row = goodRow();
        row.add("这一列系统不认识");

        Parsed parsed = newParser().parse(xlsx(header, List.of(row)), MAX_ROWS);

        assertEquals(1, parsed.warnings().size());
        CellError warning = parsed.warnings().get(0);
        assertEquals(CellError.LEVEL_WARNING, warning.level());
        assertEquals(1, warning.rowNo(), "表头层面的警告一律落在第 1 行");
        assertEquals("M", warning.columnLetter());
        // 🔴 field 为 null 正是「认不出来」与「认出来但忽略」（只读列）的区别，
        //    见下一个测试。两者都是警告，而用户要做的事完全不同
        assertNull(warning.field());
        assertEquals("我的私备注", warning.fieldLabel());
        assertTrue(warning.message().contains("会被忽略"), warning.message());

        Row dataRow = parsed.rows().get(0);
        assertTrue(dataRow.isValid());
        assertTrue(dataRow.rawTexts().isEmpty() || !dataRow.rawTexts().containsValue("这一列系统不认识"),
                "认不出的列的值进了 rawTexts —— 错误报告会把它当成一个可定位的格子");
    }

    /**
     * 🔴 只读列必须被<b>认识</b>、被忽略、并说明为什么忽略
     *
     * <p>台账导出的文件里就有这六列，而「导出 → 改两行 → 导回来」是最常见的用法。
     * 不认识的话用户拿到的是一份<b>本系统自己生成的</b>文件，
     * 上面写着六条「无法识别的列」—— 他会以为导出坏了。
     *
     * <p>🔴 尤其「编号」这一列：<b>导入一律新建，绝不按编号覆盖</b>。
     * 允许覆盖的话，一个只有 {@code qlzg:case:create} 权限的人拿一份带编号的文件
     * 就能改掉别人录入的案例，而 {@code entered_by} / {@code entered_at} 是
     * R47 披露文本逐字引用的两列 —— 覆盖它们等于把一份合规证据变成伪证。
     */
    @Test
    @DisplayName("只读列 → 认识但忽略，警告给的是列注册表上那条 note，且编号进不了 VO")
    void readOnlyHeadersAreRecognizedIgnoredAndExplained() {
        List<String> header = new ArrayList<>(BASE_HEADER);
        header.add(QlzgCaseImportColumn.ID.getHeader());
        header.add(QlzgCaseImportColumn.IS_VERIFIED.getHeader());
        List<Object> row = goodRow();
        row.add("9001");
        row.add("是");

        Parsed parsed = newParser().parse(xlsx(header, List.of(row)), MAX_ROWS);

        assertEquals(2, parsed.warnings().size());
        CellError idWarning = parsed.warnings().get(0);
        // 🔴 field 非空 = 认出来了。与上一个测试那条（field 为 null）正好是一对
        assertEquals("id", idWarning.field());
        assertEquals("编号", idWarning.fieldLabel());
        assertEquals("M", idWarning.columnLetter());
        assertEquals(QlzgCaseImportColumn.ID.getNote(), idWarning.message(),
                "警告给的不是「为什么忽略」—— 用户看到的就是一条没有理由的忽略");
        assertEquals("isVerified", parsed.warnings().get(1).field());

        Row dataRow = parsed.rows().get(0);
        assertTrue(dataRow.isValid());
        // 🔴 这一句才是安全判据本身
        assertNull(dataRow.reqVO().getId(), "文件里的编号被写进了 VO —— 导入就能覆盖已有案例");
        assertNull(dataRow.reqVO().getSourceType());
    }

    /**
     * 重复列 → <b>先出现的赢</b>，并且说清楚是哪一列被忽略
     *
     * <p>🔴 两列同名时静默丢掉一列，用户看不出自己的数据少了一半。
     * 「后出现的赢」也不行：用户通常是在原表右边补一列改过的值，
     * 那时他期望的是新那一列生效 —— 但这条口径不能靠猜，
     * 所以警告里把<b>两个列字母都写出来</b>，让他自己看是哪一列赢了。
     */
    @Test
    @DisplayName("重复列 → 先出现的赢，警告里点名两个列字母")
    void duplicateHeaderFirstOneWinsAndTheWarningNamesBothColumns() {
        List<String> header = new ArrayList<>(BASE_HEADER);
        header.add("城市码");
        List<Object> row = goodRow();
        row.add("999999");

        Parsed parsed = newParser().parse(xlsx(header, List.of(row)), MAX_ROWS);

        Row dataRow = parsed.rows().get(0);
        assertTrue(dataRow.isValid());
        assertEquals("330100", dataRow.reqVO().getCityCode(), "后出现的那一列赢了");

        CellError warning = parsed.warnings().stream()
                .filter(it -> "cityCode".equals(it.field())).findFirst().orElseThrow();
        assertEquals("M", warning.columnLetter(), "警告要落在【被忽略】的那一列上，不是赢的那一列");
        assertTrue(warning.message().contains("A 列已经出现过"), warning.message());
        assertTrue(warning.message().contains("本列（M 列）的值会被忽略"), warning.message());
    }

    /**
     * {@code headerCount} 只数<b>认出来的可写列</b>
     *
     * <p>🔴 这个数是报给用户看的：「认出来 0 列」与「认出来 12 列、缺 2 列」
     * 是两种完全不同的处境 —— 前者是拿错了文件（比如说明页在第一个 sheet），
     * 后者是自己改过表头。数错的话这句提示会把人指到相反的方向上。
     */
    @Test
    @DisplayName("headerCount 只数认出来的可写列：认不出的与只读的都不算")
    void headerCountCountsOnlyRecognizedWritableColumns() {
        List<String> header = new ArrayList<>(BASE_HEADER);
        header.add("我的私备注");
        header.add(QlzgCaseImportColumn.ID.getHeader());

        Parsed parsed = newParser().parse(xlsx(header, List.of(goodRow())), MAX_ROWS);

        assertEquals(BASE_HEADER.size(), parsed.headerCount());
        assertEquals(2, parsed.warnings().size());
    }

    // ==================== 示例行 ====================

    /**
     * 🔴 按<b>哨兵</b>跳，不按位置跳
     *
     * <p>把哨兵放在<b>中间</b>那一行，正是为了让「按位置判」的实现红在这里：
     * 那种实现会跳过第一条真数据、并把中间那条示例行当真数据入库 ——
     * 而它是<b>静默</b>的：结果说「成功 2 条」，用户数了数文件里是 3 条，
     * 然后开始怀疑自己数不清。
     *
     * <p>⚠️ 顺带压住「示例行不能占掉行号」：用户是拿 Excel 行号去找那一行的。
     */
    @Test
    @DisplayName("示例行按小区名哨兵跳过（哨兵在中间也认得），且计数、且不占行号")
    void exampleRowIsSkippedBySentinelNotByPosition() {
        List<Object> first = goodRow();
        List<Object> example = goodRow();
        example.set(COMMUNITY_NAME_INDEX, QlzgCaseImportColumn.EXAMPLE_COMMUNITY_NAME);
        List<Object> second = goodRow();
        second.set(COMMUNITY_NAME_INDEX, "保利天悦");

        Parsed parsed = newParser().parse(xlsx(BASE_HEADER, List.of(first, example, second)),
                MAX_ROWS);

        assertEquals(1, parsed.skippedExampleRows(),
                "悄悄跳过的话用户拿一份没删示例行的模板去导，结果是「成功 1 条」而他填了 1 条真数据");
        assertEquals(2, parsed.rows().size());
        assertEquals(2, parsed.rows().get(0).rowNo());
        assertEquals("万科城市花园", parsed.rows().get(0).reqVO().getCommunityName(),
                "第一条真数据被当成示例跳过了 —— 按位置判的实现就是这样");
        assertEquals(4, parsed.rows().get(1).rowNo(), "示例行占掉了行号，用户按行号会找到示例行自己");
        assertEquals("保利天悦", parsed.rows().get(1).reqVO().getCommunityName());
    }

    /**
     * 🔴 两种「没有数据行」的文案不一样，因为它们要用户做的事不一样
     *
     * <p>只找到示例行的那份是<b>没删示例行的模板</b>，用户要被告知「那一行会被跳过」，
     * 否则他会以为示例行就是数据、进而以为自己已经导进去了一条。
     */
    @Test
    @DisplayName("只有示例行 → CASE_IMPORT_EMPTY，文案是「只找到 N 行模板示例行」那一种")
    void fileWithOnlyExampleRowsSaysTheyWillBeSkipped() {
        List<Object> example = goodRow();
        example.set(COMMUNITY_NAME_INDEX, QlzgCaseImportColumn.EXAMPLE_COMMUNITY_NAME);
        byte[] bytes = xlsx(BASE_HEADER, List.of(example));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> newParser().parse(bytes, MAX_ROWS));

        assertEquals(CASE_IMPORT_EMPTY.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("只找到 1 行模板示例行"), ex.getMessage());
    }

    @Test
    @DisplayName("表头下面全是空行 → CASE_IMPORT_EMPTY，文案是「全是空行」那一种")
    void fileWithOnlyBlankRowsSaysSo() {
        List<Object> blank = new ArrayList<>(Collections.nCopies(BASE_HEADER.size(), ""));
        byte[] bytes = xlsx(BASE_HEADER, List.of(blank, blank));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> newParser().parse(bytes, MAX_ROWS));

        assertEquals(CASE_IMPORT_EMPTY.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("表头下面全是空行"), ex.getMessage());
    }

    // ==================== 行数上限：parse 抛，probe 置 truncated ====================

    /**
     * 🔴 {@code parse} 与 {@code probe} 在「读满上限怎么办」这<b>一件事</b>上不同，
     * 其余完全共用 {@code assemble}
     *
     * <p>各写一份的话，漂的方向是「探测认表头的口径与正式解析不同」——
     * 于是探测说这份文件没问题、worker 里正式解析却抛 {@code CASE_IMPORT_HEADER_MISSING}，
     * 而用户看到的是一份<b>已经创建成功</b>的任务变成了 FAILED。
     */
    @Test
    @DisplayName("parse 超上限 → 抛 CASE_IMPORT_TOO_MANY_ROWS，文案报的是「读到第几行停的」")
    void parseThrowsWhenDataRowsExceedTheLimit() {
        byte[] bytes = xlsx(BASE_HEADER, rows(5));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> newParser().parse(bytes, 3));

        assertEquals(CASE_IMPORT_TOO_MANY_ROWS.getCode(), ex.getCode());
        // 🔴 报「读到第几行停的」而不是「一共多少行」：数出总数要把整份文件读完，
        //    而读完正是这个上限要避免的事（解析在内存里做）
        assertTrue(ex.getMessage().contains("上限 3 行"), ex.getMessage());
        assertTrue(ex.getMessage().contains("读到第 4 行"), ex.getMessage());
    }

    @Test
    @DisplayName("probe 超上限 → 不抛，置 truncated，行数只到上限")
    void probeSetsTruncatedInsteadOfThrowing() {
        Parsed probed = newParser().probe(xlsx(BASE_HEADER, rows(5)), 3);

        assertTrue(probed.truncated());
        assertEquals(3, probed.rows().size());
        assertTrue(probed.rows().stream().allMatch(Row::isValid));
    }

    /**
     * 🔴 恰好等于上限<b>不算</b>截断
     *
     * <p>{@code ImportSheetReader} 的 {@code stopped} 只在「收满之后<b>又</b>读到一行
     * 有内容的」时才置位，所以边界上多报一次，用户就会去做一次没必要的拆分。
     *
     * <p>⚠️ 这也正是调用方的判据必须写成
     * {@code truncated || rows.size() > ASYNC_THRESHOLD} 的原因：
     * 恰好 51 行的文件 {@code truncated} 是 {@code false}，只有第二个条件能认出它。
     * 而 {@code probeLimit} 要传 {@code ASYNC_THRESHOLD + 1}，
     * 少传一个的话「51 行里有 1 行是示例行」这种文件会被当同步导 ——
     * 第 52 行从来没被读过，结果里也不会提到它，那是<b>静默丢数据</b>。
     */
    @Test
    @DisplayName("恰好等于上限不算截断；parse 成功返回时 truncated 恒为 false")
    void exactlyAtTheLimitIsNotTruncated() {
        byte[] bytes = xlsx(BASE_HEADER, rows(3));

        Parsed probed = newParser().probe(bytes, 3);
        assertFalse(probed.truncated(), "边界上多报一次截断，用户就会去做一次没必要的拆分");
        assertEquals(3, probed.rows().size());

        Parsed parsed = newParser().parse(bytes, 3);
        assertFalse(parsed.truncated(), "true 的那一支已经抛出去了，走 parse 拿到的结果里它恒为 false");
        assertEquals(3, parsed.rows().size());
    }

    // ==================== 单元格 → 值 ====================

    /**
     * ⚠️ 一个单元格解析失败<b>不中断这一行</b>
     *
     * <p>继续把其它单元格解析完，用户一次就能看到这一行的全部问题，
     * 而不是改一个、导一次、再发现一个。
     */
    @Test
    @DisplayName("一个格子出错不中断这一行：同一行的两个错一起报出来")
    void oneBadCellDoesNotStopTheRestOfThatRow() {
        List<Object> row = goodRow();
        row.set(TRANSACTION_DATE_INDEX, "待定");
        row.set(TRANSACTION_PRICE_INDEX, "见合同");

        Parsed parsed = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS);

        Row dataRow = parsed.rows().get(0);
        assertFalse(dataRow.isValid());
        assertEquals(2, dataRow.errors().size(),
                "第一个错就把这一行剩下的格子跳过了 —— 用户得改一个、导一次、再发现一个");
        assertEquals(List.of("transactionDate", "transactionPrice"),
                dataRow.errors().stream().map(CellError::field).toList());
        // 🔴 出错的格子不进 VO，但这一行【其余】的格子照样落进去了
        assertNull(dataRow.reqVO().getTransactionDate());
        assertNull(dataRow.reqVO().getTransactionPrice());
        assertEquals("330100", dataRow.reqVO().getCityCode());
        assertEquals(0, new BigDecimal("89.5").compareTo(dataRow.reqVO().getBuildingArea()));
    }

    /**
     * 🔴 超精度<b>在这里拦</b>，不让 MySQL 截
     *
     * <p>MySQL 对超精度的 decimal 是<b>静默四舍五入</b>的（严格模式下才报 warning，
     * 而 warning 不会回到应用层）。用户填 {@code 3805123.456}、库里存 {@code 3805123.46}，
     * 差额对不上账时没人会想到是导入时被舍掉的。
     */
    @Test
    @DisplayName("成交价小数位超 2 位 → 行级错误，而不是让 MySQL 静默四舍五入")
    void moneyColumnRejectsExcessScaleInsteadOfLettingMySQLRoundIt() {
        List<Object> row = goodRow();
        row.set(TRANSACTION_PRICE_INDEX, "3805123.456");

        Parsed parsed = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS);

        Row dataRow = parsed.rows().get(0);
        assertFalse(dataRow.isValid());
        CellError error = dataRow.errors().get(0);
        assertEquals("transactionPrice", error.field());
        assertEquals("G", error.columnLetter());
        assertTrue(error.message().contains("小数位最多 2 位"), error.message());
        assertNull(dataRow.reqVO().getTransactionPrice());
    }

    /**
     * 🔴 建成年份判「四位」，因为列注册表上那条批注<b>承诺</b>了这件事（「四位年份」）
     *
     * <p>一句写了却不生效的说明，比没写更坏：用户按它理解，系统按另一套判，
     * 而对不上的那一次不会报错，只会留下一行 {@code built_year = 89}
     * （把建筑面积粘进来了）—— 而 89 是一个合法的 int。
     */
    @Test
    @DisplayName("建成年份不是四位数字 → 报错；「2015年」也报错（只认数字，批注里写了）")
    void builtYearMustBeFourDigitsAndDigitsOnly() {
        List<Object> row = goodRow();
        row.set(BUILT_YEAR_INDEX, "89");
        Row shortYear = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS)
                .rows().get(0);

        assertFalse(shortYear.isValid());
        CellError error = shortYear.errors().get(0);
        assertEquals("builtYear", error.field());
        assertEquals("I", error.columnLetter());
        assertTrue(error.message().contains("建成年份要填四位数字"), error.message());
        assertTrue(error.message().contains("收到的是「89」"), error.message());
        assertNull(shortYear.reqVO().getBuiltYear(),
                "89 被当成合法年份存进去了 —— 建成年代那一项修正因子会按一个不存在的年代去归段");

        List<Object> withUnit = goodRow();
        withUnit.set(BUILT_YEAR_INDEX, "2015年");
        Row unitYear = newParser().parse(xlsx(BASE_HEADER, List.of(withUnit)), MAX_ROWS)
                .rows().get(0);

        assertFalse(unitYear.isValid());
        assertTrue(unitYear.errors().get(0).message().contains("必须是数字"),
                unitYear.errors().get(0).message());
    }

    /**
     * 🔴 溢出必须报，绝不放过
     *
     * <p>{@code readNumber} 交回来的是一段已经归一化过的十进制文本，
     * 而 {@code Integer} 那一条仍可能溢出（有人把建筑面积粘进了建成年份）。
     * 溢出时 {@code intValue()} 会静默变成另一个数：
     * {@code 12345678901} 截成 32 位是 {@code -539222987} —— <b>一个合法的 int</b>，
     * 会一路存进库，而 {@code built_year} 那一列在台账里显示成一个负数年份。
     */
    @Test
    @DisplayName("建成年份溢出 → 报错，而不是 intValue() 静默截成 -539222987")
    void builtYearOverflowIsReportedNotSilentlyNarrowed() {
        List<Object> row = goodRow();
        row.set(BUILT_YEAR_INDEX, "12345678901");

        Row dataRow = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS).rows().get(0);

        assertFalse(dataRow.isValid());
        CellError error = dataRow.errors().get(0);
        assertEquals("builtYear", error.field());
        assertTrue(error.message().contains("超出了整数的范围"), error.message());
        assertTrue(error.message().contains("是不是把别的列的值粘到这一列了"), error.message());
        assertNull(dataRow.reqVO().getBuiltYear());
    }

    /**
     * 🔴 只填一列坐标时，报错要指向<b>缺的那一列</b>
     *
     * <p>交给 {@code normalizeLocation} 判的话它抛 {@code CASE_LOCATION_INVALID}，
     * 那条错误没有列信息，用户得自己猜是哪一列没填。
     * 而这里知道<b>确切的列</b>，所以能指到「第 2 行 K 列：纬度没填」。
     */
    @Test
    @DisplayName("经纬度只填一列 → 报错指向【缺的】那一列，且不合成半个 location")
    void halfFilledCoordinatesPointAtTheMissingColumn() {
        List<Object> lngOnly = goodRow();
        lngOnly.set(LAT_INDEX, "");
        Row missingLat = newParser().parse(xlsx(BASE_HEADER, List.of(lngOnly)), MAX_ROWS)
                .rows().get(0);

        assertFalse(missingLat.isValid());
        CellError latError = missingLat.errors().get(0);
        assertEquals("lat", latError.field(), "报错指到了填了的那一列 —— 用户会去改经度");
        assertEquals("纬度", latError.fieldLabel());
        assertEquals("K", latError.columnLetter());
        assertNull(latError.rawValue(), "缺的那一格本来就没有原文");
        assertTrue(latError.message().contains("要么同时填、要么同时留空"), latError.message());
        // 🔴 留着半个坐标比留空更坏 —— 读它的人会以为这条案例有位置
        assertNull(missingLat.reqVO().getLocation());

        List<Object> latOnly = goodRow();
        latOnly.set(LNG_INDEX, "");
        Row missingLng = newParser().parse(xlsx(BASE_HEADER, List.of(latOnly)), MAX_ROWS)
                .rows().get(0);

        assertEquals("lng", missingLng.errors().get(0).field());
        assertEquals("J", missingLng.errors().get(0).columnLetter());
        assertNull(missingLng.reqVO().getLocation());
    }

    /**
     * 🔴 经度与纬度在 Excel 里是<b>两列</b>，在库与 VO 上是<b>一个</b> {@code {lng, lat}}
     *
     * <p>这是列清单里唯一一处 {@code field} 与 VO 属性名不对应的地方，
     * 而它换来的是「用户在 Excel 里填两个数」而不是「填一段 JSON」——
     * 让评估师手写 {@code {"lng":120.09,"lat":30.28}} 的话，
     * 引号与逗号有一半会是全角的，而全角引号解析失败的报错是一句英文异常。
     */
    @Test
    @DisplayName("两列坐标都填 → 合成一个 {lng, lat}，键序是 lng 在前；都留空 → 合法、无 location")
    void pairedCoordinatesBecomeOneLocationMapInLngLatOrder() {
        Parsed parsed = newParser().parse(xlsx(BASE_HEADER, List.of(goodRow())), MAX_ROWS);

        assertTrue(parsed.warnings().isEmpty(), "一份规规矩矩的文件不该有表头层面的警告");
        Row dataRow = parsed.rows().get(0);
        assertTrue(dataRow.isValid(), () -> "一行合法数据竟然解析出错：" + dataRow.errors());
        assertTrue(dataRow.warnings().isEmpty(), () -> "一行合法数据竟然有警告：" + dataRow.warnings());

        Map<String, Object> location = dataRow.reqVO().getLocation();
        assertEquals(List.of("lng", "lat"), new ArrayList<>(location.keySet()));
        assertEquals(0, new BigDecimal("120.09").compareTo((BigDecimal) location.get("lng")));
        assertEquals(0, new BigDecimal("30.28").compareTo((BigDecimal) location.get("lat")));

        // 🔴 两列都留空是【合法】的：空间召回那一层（≤3 km）对本行恒不命中，
        //    只是少 15 分，不影响入库
        List<Object> noCoordinates = goodRow();
        noCoordinates.set(LNG_INDEX, "");
        noCoordinates.set(LAT_INDEX, "");
        Row withoutLocation = newParser().parse(xlsx(BASE_HEADER, List.of(noCoordinates)), MAX_ROWS)
                .rows().get(0);
        assertTrue(withoutLocation.isValid(), () -> "两列都留空被报成了错：" + withoutLocation.errors());
        assertNull(withoutLocation.reqVO().getLocation());
    }

    /**
     * 🔴 经纬度<b>刻意不设</b>精度
     *
     * <p>它们落在 {@code json} 列里，没有列定义会截它，
     * 而多几位小数对空间召回是<b>有益的</b>（{@code ST_Distance_Sphere} 按米算）。
     * 哪天有人顺手给这两列也配上 {@code MONEY_SCALE}，
     * 后果是「坐标填到小数点后 6 位的文件整片报错」，
     * 而那种文件恰恰是从地图 API 导出来的、精度最高的那一批。
     */
    @Test
    @DisplayName("经纬度保留全部小数位（不设精度），不像金额那样被 2 位卡住")
    void coordinatesKeepFullPrecision() {
        List<Object> row = goodRow();
        row.set(LNG_INDEX, "120.0912345");
        row.set(LAT_INDEX, "30.2812345");

        Row dataRow = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS).rows().get(0);

        assertTrue(dataRow.isValid(), () -> "高精度坐标被拒了：" + dataRow.errors());
        Map<String, Object> location = dataRow.reqVO().getLocation();
        assertEquals(0, new BigDecimal("120.0912345").compareTo((BigDecimal) location.get("lng")));
        assertEquals(0, new BigDecimal("30.2812345").compareTo((BigDecimal) location.get("lat")));
    }

    // ==================== 两类猜不到的后果 → 行级警告 ====================

    /**
     * 🔴 硬过滤列留空是<b>警告</b>不是错误
     *
     * <p>这一行照样入库、台账里照样看得见，而<b>任何项目都召回不到它</b>，
     * 且没有一处会报错 —— 评估师只会得出「系统里没有案例」这个结论，然后回去用 Excel。
     *
     * <p>⚠️ 但拦掉它等于替评估师做了一个他<b>有权</b>做的判断
     * （§1.4「未核实的手动案例不参与 AI 排序，但可被人工选用」）：
     * 一条确实不知道城市的案例仍然可以被人工选用。
     * 警告要做的是把「合法的留空」与「留空的后果」放在同一屏里。
     */
    @Test
    @DisplayName("三个硬过滤列留空 → 三条警告（行仍然有效），清单与 HARD_RECALL_FILTERS 逐一对应")
    void blankHardRecallFiltersAreWarningsNotErrors() {
        List<Object> row = goodRow();
        row.set(CITY_CODE_INDEX, "");
        row.set(PURPOSE_INDEX, "");
        row.set(RIGHT_TYPE_INDEX, "");

        Row dataRow = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS).rows().get(0);

        assertTrue(dataRow.isValid(),
                "留空被报成了错误 —— 那是替评估师做了一个他有权做的判断");
        assertEquals(3, dataRow.warnings().size());
        Set<String> fields = new LinkedHashSet<>();
        for (CellError warning : dataRow.warnings()) {
            fields.add(warning.field());
        }
        assertEquals(Set.of("cityCode", "purpose", "rightType"), fields,
                "警告的清单与 QlzgCaseImportColumn.HARD_RECALL_FILTERS 对不上");
        for (CellError warning : dataRow.warnings()) {
            assertEquals(CellError.LEVEL_WARNING, warning.level());
            assertTrue(warning.message().contains("召回"), warning.message());
            assertTrue(warning.message().contains("台账里看不出区别"), warning.message());
        }
        // 🔴 列字母要指得到：用户得知道是【哪一格】留空了
        assertEquals(List.of("A", "D", "E"),
                dataRow.warnings().stream().map(CellError::columnLetter).toList());
    }

    /**
     * 🔴 小区名与坐落都留空 → 这一行<b>永久免查重</b>
     *
     * <p>{@code QlzgCaseFingerprint.of} 返回 {@code null}，
     * 于是同一份文件导两次就是两份，而 R03「地名 / 小区名写错」也没有比对基准。
     * 这同样是<b>猜不到</b>的后果：入库照常、台账照常、没有一处报错。
     */
    @Test
    @DisplayName("小区名与坐落都留空 → 一条整行级警告（field 为空）；只空一个则不警告")
    void blankCommunityAndAddressWarnAboutTheLostFingerprint() {
        List<Object> both = goodRow();
        both.set(COMMUNITY_NAME_INDEX, "");
        both.set(ADDRESS_INDEX, "");
        Row noFingerprint = newParser().parse(xlsx(BASE_HEADER, List.of(both)), MAX_ROWS)
                .rows().get(0);

        assertTrue(noFingerprint.isValid());
        assertEquals(1, noFingerprint.warnings().size());
        CellError warning = noFingerprint.warnings().get(0);
        assertEquals(CellError.LEVEL_WARNING, warning.level());
        // 🔴 整行级的问题：field 与 columnLetter 都是 null，因为它不属于任何一格
        assertNull(warning.field());
        assertNull(warning.columnLetter());
        assertEquals("小区名 / 坐落", warning.fieldLabel());
        assertTrue(warning.message().contains("去重指纹"), warning.message());
        assertTrue(warning.message().contains("永久免查重"), warning.message());

        List<Object> onlyAddress = goodRow();
        onlyAddress.set(ADDRESS_INDEX, "");
        Row withCommunity = newParser().parse(xlsx(BASE_HEADER, List.of(onlyAddress)), MAX_ROWS)
                .rows().get(0);
        assertTrue(withCommunity.warnings().isEmpty(),
                "「至少填一个」的另一半填了却仍然被警告 —— 警告会被当成噪音忽略掉");
    }

    // ==================== rawTexts 与 columnLetters 的口径差 ====================

    /**
     * 🔴 {@code columnLetters} <b>含</b>空格子，{@code rawTexts} <b>不含</b>
     *
     * <p>后两层（注解校验、业务校验）报出来的错误里，最常见的正是
     * 「{@code @NotNull} 的成交日期没填」，而那一格是<b>空的</b> ——
     * 只按 {@code rawTexts} 找字母的话，最需要指位置的错误恰恰指不了位置，
     * 用户拿到的错误报告上那一行没有标红，他得自己数到第几列。
     */
    @Test
    @DisplayName("空格子：columnLetters 里有它的列字母，rawTexts 里没有它")
    void columnLettersCoverBlankCellsWhileRawTextsDoNot() {
        List<Object> row = goodRow();
        row.set(TRANSACTION_DATE_INDEX, "");

        Row dataRow = newParser().parse(xlsx(BASE_HEADER, List.of(row)), MAX_ROWS).rows().get(0);

        assertEquals("F", dataRow.letterOf("transactionDate"));
        assertFalse(dataRow.rawTexts().containsKey("transactionDate"));
        // 🔴 必填是第 2 层（注解校验）的事，本层刻意不重做：
        //    在这里再判一次就有了两份必填清单，而它们漂的方向是「导入说必填、手动录入说不必填」
        assertTrue(dataRow.isValid(), "本层替第 2 层判了必填");
        assertNull(dataRow.reqVO().getTransactionDate());

        assertNull(dataRow.letterOf(null));
        assertNull(dataRow.letterOf("文件里没有这一列"));
    }

    // ==================== 文件级失败 ====================

    /**
     * 🔴 FastExcel 对「不是 Excel」<b>不抛异常</b>，而是静默按 CSV 解析
     *
     * <p>实测（2026-11-06，本测试第一版就是红在这里发现的）：一段纯中文字节交给
     * {@code FastExcelFactory.read}，它一声不响地把整段文字当成一行一列的 CSV，
     * {@code invokeHead} 拿到的表头就是那段文字本身 —— 于是错误落在
     * {@code CASE_IMPORT_HEADER_MISSING} 上，用户拿到的是「表头缺少必需列：城市码、用途…」，
     * 而他要改的是<b>文件格式</b>，不是表头。
     *
     * <p>🔴 更要紧的是下面那个 CSV 用例：<b>表头完全正确的 CSV 会一路导入成功</b>。
     * 而 {@code CASE_IMPORT_FILE_INVALID} 的文案一直写着「.csv 改了扩展名不算」——
     * 在加容器头那道闸之前，那句话压根不生效。一句写了却不生效的说明比没写更坏。
     */
    @Test
    @DisplayName("🔴 不是 Excel 容器 → CASE_IMPORT_FILE_INVALID；表头正确的 CSV 也拒（不是静默导入）")
    void notAnExcelContainerIsFileLevelNotAMisleadingHeaderComplaint() {
        byte[] text = "这不是一个 xlsx，是一段纯文本".getBytes(StandardCharsets.UTF_8);
        ServiceException textEx = assertThrows(ServiceException.class,
                () -> newParser().parse(text, MAX_ROWS));
        assertEquals(CASE_IMPORT_FILE_INVALID.getCode(), textEx.getCode(),
                "纯文本被归成了「表头缺列」—— 用户会去改表头，而他要改的是文件格式");
        assertTrue(textEx.getMessage().contains(".xlsx"), textEx.getMessage());
        assertTrue(textEx.getMessage().contains("不是 Excel 文件"), textEx.getMessage());

        // 🔴 这一份的表头与 BASE_HEADER 逐字相同：没有那道闸的话它会【导入成功】
        String csv = String.join("\n",
                String.join(",", BASE_HEADER),
                "330100,万科城市花园,杭州市西湖区文一西路 100 号,住宅,出让,2026-03-15,"
                        + "3805123,89.50,2015,120.09,30.28,");
        byte[] renamed = csv.getBytes(StandardCharsets.UTF_8);
        ServiceException csvEx = assertThrows(ServiceException.class,
                () -> newParser().parse(renamed, MAX_ROWS));
        assertEquals(CASE_IMPORT_FILE_INVALID.getCode(), csvEx.getCode(),
                "CSV 改了扩展名之后被当成 xlsx 导进来了 —— 而错误码文案一直承诺它不算");
        assertTrue(csvEx.getMessage().contains(".csv"), csvEx.getMessage());
    }

    /**
     * 🔴 .xls 是<b>被邀请</b>的格式：前端选择框写的是 {@code accept=".xlsx,.xls"}
     *
     * <p>所以容器头那道闸放行 OLE2。放行之后有两种可接受的结局：读对，或者读不动而落成
     * {@code CASE_IMPORT_FILE_INVALID}。<b>不可接受</b>的是第三种 ——
     * 被当成别的东西静默读歪（值进了错的列、日期成了序列号），
     * 或者落到 {@code CASE_IMPORT_HEADER_MISSING} 上让用户去改表头。
     */
    @Test
    @DisplayName("真 .xls（OLE2）要么读对、要么落成 FILE_INVALID，绝不静默读歪")
    void realXlsEitherParsesOrIsRejectedNotSilentlyMisread() throws Exception {
        byte[] xls;
        try (HSSFWorkbook workbook = new HSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("数据");
            // ⚠️ POI 的 Row 与本类 import 的 QlzgCaseImportParser.Row 撞名，只能写全限定名
            org.apache.poi.ss.usermodel.Row head = sheet.createRow(0);
            for (int i = 0; i < BASE_HEADER.size(); i++) {
                head.createCell(i).setCellValue(BASE_HEADER.get(i));
            }
            org.apache.poi.ss.usermodel.Row data = sheet.createRow(1);
            List<Object> values = goodRow();
            for (int i = 0; i < values.size(); i++) {
                if (!"".equals(values.get(i))) {
                    data.createCell(i).setCellValue(String.valueOf(values.get(i)));
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            xls = out.toByteArray();
        }

        try {
            Parsed parsed = newParser().parse(xls, MAX_ROWS);
            assertEquals(1, parsed.rows().size());
            Row row = parsed.rows().get(0);
            assertTrue(row.isValid(), () -> ".xls 读出来的行带错：" + row.errors());
            assertEquals("330100", row.reqVO().getCityCode());
            assertEquals("万科城市花园", row.reqVO().getCommunityName(), "值进了错的列");
            assertEquals(LocalDate.of(2026, 3, 15), row.reqVO().getTransactionDate());
            assertEquals(0, new BigDecimal("3805123").compareTo(row.reqVO().getTransactionPrice()));
        } catch (ServiceException ex) {
            assertEquals(CASE_IMPORT_FILE_INVALID.getCode(), ex.getCode(),
                    ".xls 被归到了别的错误码上 —— 用户会照着那句提示去改表头，"
                            + "而他要改的是文件格式（或者系统压根就不该在选择框里提供 .xls）");
        }
    }

    /**
     * 🔴 空 sheet 归到「文件读不出来」，<b>不归</b>到「表头缺列」
     *
     * <p>缺列的文案会让人去比对列名，而这里根本没有列名可比 ——
     * 常见原因是把说明写在第一个 sheet、数据放在第二个 sheet
     * （解析只看第一个 sheet，不猜用户想导哪个）。
     * 指错方向的话用户会去改表头，而他要改的是 sheet 顺序。
     */
    @Test
    @DisplayName("第一个 sheet 一行都没有 → CASE_IMPORT_FILE_INVALID，不是 HEADER_MISSING")
    void emptyFirstSheetIsFileLevelNotHeaderMissing() throws Exception {
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            workbook.createSheet("说明");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            bytes = out.toByteArray();
        }

        ServiceException ex = assertThrows(ServiceException.class,
                () -> newParser().parse(bytes, MAX_ROWS));

        assertEquals(CASE_IMPORT_FILE_INVALID.getCode(), ex.getCode(),
                "空 sheet 被归成了「表头缺列」—— 用户会去改表头，而他要改的是 sheet 顺序");
    }

    // ==================== 控件映射 ====================

    /**
     * 🔴 {@code title} 用列头文字，不用 {@code field}
     *
     * <p>{@code ImportCellReader} 的报错文案里带的是这一列的<b>展示名</b>，
     * 填 {@code field}（{@code transactionPrice}）的话用户看到的是一个英文属性名 ——
     * 而他手上那份 Excel 里写的是「成交价（元）」。
     */
    @Test
    @DisplayName("控件映射：title 是列头文字、精度按列给、只读列压根不在里面")
    void widgetMappingCarriesHeaderTextAndPerColumnPrecision() {
        Map<QlzgCaseImportColumn, ImportWidget> widgets = widgets();

        assertEquals(QlzgCaseImportColumn.writable().size(), widgets.size());
        for (QlzgCaseImportColumn column : QlzgCaseImportColumn.values()) {
            ImportWidget widget = widgets.get(column);
            if (!column.isWritable()) {
                assertNull(widget, "只读列「" + column.getHeader() + "」进了控件映射 —— 它不该被解析");
                continue;
            }
            assertEquals(column.getHeader(), widget.getTitle());
            assertEquals(column.getField(), widget.getField());
            assertEquals(column.isRequiredColumn(), widget.isRequired());
            switch (column.getDataType()) {
                case STRING -> assertEquals("input", widget.getType());
                case DATE -> {
                    assertEquals("datePicker", widget.getType());
                    assertEquals("date", widget.getDateType());
                }
                case DECIMAL, INTEGER -> assertEquals("inputNumber", widget.getType());
            }
        }

        // 🔴 四个金额 / 面积列钉在 2 位，与 DDL 的 decimal(18,2) / decimal(12,2) 一致
        for (QlzgCaseImportColumn column : List.of(QlzgCaseImportColumn.TRANSACTION_PRICE,
                QlzgCaseImportColumn.BUILDING_AREA, QlzgCaseImportColumn.UNIT_PRICE,
                QlzgCaseImportColumn.REAL_PRICE_RESTORED)) {
            assertEquals(Integer.valueOf(2), widgets.get(column).getPrecision(),
                    column.getHeader() + " 的精度不是 2 位 —— 超精度的值会被 MySQL 静默四舍五入");
        }
        assertEquals(Integer.valueOf(0), widgets.get(QlzgCaseImportColumn.BUILT_YEAR).getPrecision());
        // 🔴 经纬度刻意不设精度，理由见 coordinatesKeepFullPrecision
        assertNull(widgets.get(QlzgCaseImportColumn.LNG).getPrecision());
        assertNull(widgets.get(QlzgCaseImportColumn.LAT).getPrecision());
    }

    // ==================== 辅助 ====================

    private static QlzgCaseImportParser newParser() {
        QlzgCaseImportParser parser = new QlzgCaseImportParser();
        // ImportCellReader 没有任何依赖，直接 new；生产里由 Spring 注入
        ReflectionTestUtils.setField(parser, "cellReader", new ImportCellReader());
        return parser;
    }

    @SuppressWarnings("unchecked")
    private static Map<QlzgCaseImportColumn, ImportWidget> widgets() {
        return (Map<QlzgCaseImportColumn, ImportWidget>) ReflectionTestUtils
                .getField(QlzgCaseImportParser.class, "WIDGETS");
    }

    /**
     * 一行<b>合法</b>数据，按 {@link #BASE_HEADER} 的列序
     *
     * <p>⚠️ 返回可变的 {@code ArrayList}：测试靠 {@code row.set(i, …)} 把某一格改坏，
     * 而 {@code List.of} 是不可变的。空单元格一律用 {@code ""} 而不是 {@code null}
     * （{@code ImportSheetReader} 对两者都按「没填」处理，而 {@code ""} 这条已经在
     * {@code ImportSheetReaderTest} 里被验过了）。
     */
    private static List<Object> goodRow() {
        return new ArrayList<>(Arrays.asList(
                "330100",                        // A 城市码
                "万科城市花园",                  // B 小区名
                "杭州市西湖区文一西路 100 号",    // C 坐落
                "住宅",                          // D 用途
                "出让",                          // E 权利性质
                "2026-03-15",                    // F 成交日期
                "3805123",                       // G 成交价（元）
                "89.50",                         // H 建筑面积（㎡）
                "2015",                          // I 建成年份
                "120.09",                        // J 经度
                "30.28",                         // K 纬度
                ""));                            // L 备注
    }

    private static List<List<Object>> rows(int count) {
        List<List<Object>> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(goodRow());
        }
        return result;
    }

    /**
     * 造一份内存里的 xlsx（一个 sheet，第 1 行是表头）
     *
     * <p>🔴 不 mock FastExcel：{@code readDefaultReturn(READ_CELL_DATA)} 那条坑
     * （不加的话每个单元格都当成 String 交出来，运行期 {@code ClassCastException}，
     * 而泛型擦除之后编译期完全看不出来）只有走真的读写才压得住。
     */
    private static byte[] xlsx(List<String> header, List<List<Object>> rows) {
        List<List<String>> head = new ArrayList<>(header.size());
        for (String text : header) {
            head.add(Collections.singletonList(text));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FastExcelFactory.write(out).head(head).sheet("数据").doWrite(rows);
        return out.toByteArray();
    }

}
