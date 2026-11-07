package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.framework.common.pojo.PageParam;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldDefService;
import cn.idev.excel.FastExcelFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.ABSENT_CELL;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.MAX_EXPORT_ROWS;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.applyExportPaging;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.buildFilename;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.column;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.date;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.dateTime;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.renderCell;
import static cn.enlev.ainb.module.qlzg.framework.excel.QlzgExtColumnExporter.yesNo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgExtColumnExporter} 的单元测试
 *
 * <h3>🔴 「真实写一遍 xlsx 再读回来」那两条是本类里最贵也最不能省的</h3>
 * 动态表头那一支的入参形状是 {@code List<List<String>>}，那个<b>内层</b> List 表达的是
 * 「多级表头」而不是「一列的几个候选名」。传错形状（例如内层放了两个元素）
 * fastexcel <b>不报错</b>，它会老老实实生成一个两级表头的工作簿，
 * 于是机构拿到的 Excel 第一行是合并单元格、公式引用全部错位一格 ——
 * 而这个错只有在有人打开那份文件之后才会被发现。
 * 其余用例都能靠读代码想清楚，唯独这一条必须真的跑一遍写与读。
 *
 * <h3>🔴 「停用字段的历史值仍然导出」由 {@link #writeAppendsExtColumnsAfterStaticOnes()} 钉住</h3>
 * 它是 §11.20.5 与测试 #39 的一部分，也是最容易在重构里被顺手「优化掉」的一条：
 * 把过滤条件从 {@code exportable} 改成 {@code usable()} 看上去更严谨
 * （「停用的东西当然不该导出」），而那会让 30 年后调档案的人看到一列<b>消失</b>的历史值，
 * 并理解成数据丢了。
 *
 * @author 走进新时代
 */
class QlzgExtColumnExporterTest extends BaseMockitoUnitTest {

    @Mock
    private QlzgFieldDefService fieldDefService;

    @InjectMocks
    private QlzgExtColumnExporter exporter;

    @AfterEach
    void clearTenant() {
        // 🔴 buildFilename 读的是 TenantContextHolder，而它是 ThreadLocal：
        //    不清的话同一线程上的下一条用例（乃至同一个 surefire fork 里的别的测试类）
        //    会读到上一条留下的租户，而那条用例可能刚好也在断言租户 —— 于是它「碰巧」过了
        TenantContextHolder.clear();
    }

    // ==================== resolveExportColumns ====================

    @Test
    @DisplayName("导出列：exportable=false 排除、停用行【保留】、顺序沿用 sort")
    void resolveExportColumnsKeepsDisabledAndDropsNonExportable() {
        // getVisibleFieldDefList 已经按 sort 排好，所以这里的顺序就是 sort 顺序。
        // 🔴 停用（enabled = false）的那一条【必须】还在结果里
        QlzgFieldDefDO disabled = def("inner_risk_level", "内部风险等级", true, false);
        QlzgFieldDefDO normal = def("client_grade", "客户分级", true, true);
        QlzgFieldDefDO notExportable = def("secret_note", "不导出的备注", false, true);
        when(fieldDefService.getVisibleFieldDefList("QLZG_PROJECT", null))
                .thenReturn(List.of(disabled, normal, notExportable));

        List<QlzgFieldDefDO> columns = exporter.resolveExportColumns("QLZG_PROJECT");

        assertEquals(List.of("内部风险等级", "客户分级"),
                columns.stream().map(QlzgFieldDefDO::getFieldLabel).toList());
    }

    @Test
    @DisplayName("导出列：exportable 为 null 按【不导出】处理——库里那一列可空，null 不等于 true")
    void resolveExportColumnsTreatsNullExportableAsOff() {
        when(fieldDefService.getVisibleFieldDefList("QLZG_CLIENT", null))
                .thenReturn(List.of(def("client_grade", "客户分级", null, true)));

        assertTrue(exporter.resolveExportColumns("QLZG_CLIENT").isEmpty());
    }

    // ==================== renderCell ====================

    /** 没有静态选项的字段（文本 / 数字 / 日期 / 布尔）用的空标签表 */
    private static final Map<String, String> NO_LABELS = Map.of();

    @Test
    @DisplayName("单元格：「没填」一律渲染成「—」，不是空串——空串会被读成「当时填了、填的是空」")
    void renderCellMarksAbsentWithDash() {
        assertEquals("—", ABSENT_CELL);
        assertEquals(ABSENT_CELL, renderCell(NO_LABELS, null));
        assertEquals(ABSENT_CELL, renderCell(NO_LABELS, ""));
        assertEquals(ABSENT_CELL, renderCell(NO_LABELS, "   "));
        assertEquals(ABSENT_CELL, renderCell(NO_LABELS, Map.of()));
        assertEquals(ABSENT_CELL, renderCell(NO_LABELS, List.of()));
    }

    @Test
    @DisplayName("单元格：布尔渲染成「是 / 否」——一份全中文的表里不该让人去筛 true")
    void renderCellTranslatesBoolean() {
        assertEquals("是", renderCell(NO_LABELS, Boolean.TRUE));
        assertEquals("否", renderCell(NO_LABELS, Boolean.FALSE));
    }

    @Test
    @DisplayName("单元格：数字【原样】交出去，转成字符串之后 Excel 里的排序就变成字典序")
    void renderCellKeepsNumberAsNumber() {
        BigDecimal amount = new BigDecimal("18000.00");
        Integer count = 9000;
        // 🔴 断言的是【同一个对象】而不是等值：一旦哪天这里改成 toString，
        //    等值断言在 9000 这种「字典序与数值序相反」的样例上会红，
        //    而在 12 这种样例上不会 —— 用 assertSame 就不必挑样例
        assertSame(amount, renderCell(NO_LABELS, amount));
        assertSame(count, renderCell(NO_LABELS, count));
    }

    @Test
    @DisplayName("单元格：对象落成 JSON 原文——摊平成几列会让列数随字段类型变化")
    void renderCellSerializesMap() {
        Map<String, Object> geo = new LinkedHashMap<>();
        geo.put("lng", 120.1551);
        geo.put("lat", 30.2741);

        Object cell = renderCell(NO_LABELS, geo);

        assertTrue(cell instanceof String);
        String text = (String) cell;
        assertTrue(text.contains("\"lng\""), text);
        assertTrue(text.contains("120.1551"), text);
    }

    @Test
    @DisplayName("单元格：数组用「、」拼接；🔴 数组里的 null 元素是空串而不是「—」")
    void renderCellJoinsIterable() {
        assertEquals("住宅、商铺", renderCell(NO_LABELS, List.of("住宅", "商铺")));
        assertEquals("是、否", renderCell(NO_LABELS, Arrays.asList(true, false)));
        // 🔴 「—」专指「这个字段当时还不存在」；数组里有一项是空的
        //    是「字段存在、其中一项没填」，两件事共用一个记号就分不出来了
        assertEquals("住宅、", renderCell(NO_LABELS, Arrays.asList("住宅", null)));
    }

    @Test
    @DisplayName("单元格：没有标签表时字符串原样出去")
    void renderCellPassesStringThrough() {
        assertEquals("HIGH", renderCell(NO_LABELS, "HIGH"));
    }

    // ==================== renderCell 的「码 → 标签」 ====================

    /**
     * 🔴 这一组钉的是「同一份数据不能有两个出口」：
     * 选项类控件存的是<b>码</b>，而详情页渲染的是<b>标签</b>。
     * 导出侧不翻的话，Excel 里那一列是 {@code HIGH}，同一张表里的静态列
     * （{@code statusDescription} 那一类）却全是中文 —— 看起来像扩展字段坏掉了。
     */
    @Test
    @DisplayName("单元格：选项码翻成标签；🔴 翻不出来的码【原样写码】，不留空")
    void renderCellResolvesOptionLabel() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("HIGH", "高");
        labels.put("LOW", "低");

        assertEquals("高", renderCell(labels, "HIGH"));
        // 机构改了选项清单，历史行里那个码已经不在里面了。
        // 🔴 此时写码而不是留空：留空会被读成「没填」，而「填了一个已下线的码」是另一件事
        assertEquals("RETIRED", renderCell(labels, "RETIRED"));
    }

    @Test
    @DisplayName("单元格：多选值逐项翻标签，仍用「、」拼接")
    void renderCellResolvesLabelsInsideIterable() {
        Map<String, String> labels = Map.of("RESIDENTIAL", "住宅", "COMMERCIAL", "商铺");

        assertEquals("住宅、商铺", renderCell(labels, List.of("RESIDENTIAL", "COMMERCIAL")));
        // 级联存的是一条路径上的若干个码
        assertEquals("浙江、杭州", renderCell(labels, List.of("浙江", "杭州")));
    }

    @Test
    @DisplayName("单元格：🔴 数字码也翻标签——labels 非空就说明这是个选项控件，值域只有声明过的那几个码")
    void renderCellTranslatesNumericOptionCode() {
        // 选项配成 {value: 5, label: "满意"} 时，存进 ext_json 的是数字 5
        assertEquals("满意", renderCell(Map.of("5", "满意"), 5));
        // 多选数组里的同一个码走的是同一条路：曾经单值不翻、数组翻，
        // 于是同一个字段的行为取决于机构把它配成了单选还是多选
        assertEquals("满意、不满意", renderCell(Map.of("5", "满意", "1", "不满意"), List.of(5, 1)));
    }

    @Test
    @DisplayName("单元格：没有选项表的数字仍然是数字——翻译只在命中声明过的码时发生")
    void renderCellLeavesMeasurementNumeric() {
        // inputNumber / slider / rate 都没有 options_json，labels 恒空，
        // 于是「原样交出去」那条口径（见 renderCellKeepsNumberAsNumber）不受影响
        Integer score = 5;
        assertSame(score, renderCell(NO_LABELS, score));
    }

    // ==================== 静态列的三个渲染静态方法 ====================

    @Test
    @DisplayName("静态列的布尔：null 留空，【不】渲染成「—」——静态列一直在，空值就是「没填」")
    void yesNoLeavesNullAlone() {
        assertNull(yesNo(null));
        assertEquals("是", yesNo(true));
        assertEquals("否", yesNo(false));
    }

    @Test
    @DisplayName("静态列的日期：ISO 文本，字典序即时间序，所以在 Excel 里排序照样对")
    void dateRendersIsoText() {
        assertNull(date(null));
        assertEquals("2026-10-30", date(LocalDate.of(2026, 10, 30)));
    }

    @Test
    @DisplayName("静态列的时刻：到分钟不到秒——秒数对读表的人没有信息量，只会把列撑宽")
    void dateTimeRendersToMinute() {
        assertNull(dateTime(null));
        assertEquals("2026-10-30 15:04", dateTime(LocalDateTime.of(2026, 10, 30, 15, 4, 5)));
    }

    // ==================== applyExportPaging ====================

    @Test
    @DisplayName("导全部：pageNo 复位成 1。🔴 漏了这一步，用户在第 7 页点「导出全部」拿到的是第 7 页往后")
    void applyExportPagingResetsPageNoWhenExportingAll() {
        PageParam reqVO = new PageParam();
        reqVO.setPageNo(7);
        reqVO.setPageSize(20);

        applyExportPaging(reqVO, false);

        assertEquals(1, reqVO.getPageNo().intValue());
        assertEquals(MAX_EXPORT_ROWS, reqVO.getPageSize().intValue());
    }

    @Test
    @DisplayName("导当前页：保留页码，页大小超过上限时收进来（不超就原样留着）")
    void applyExportPagingKeepsPageButCapsSize() {
        PageParam oversized = new PageParam();
        oversized.setPageNo(7);
        oversized.setPageSize(50000);
        applyExportPaging(oversized, true);
        assertEquals(7, oversized.getPageNo().intValue());
        assertEquals(MAX_EXPORT_ROWS, oversized.getPageSize().intValue());

        // ⚠️ 这一支在真实请求里几乎走不到：PageParam 的 pageSize 上有 @Max(200)，
        //    超过就在参数绑定阶段被 @Valid 挡掉了。留着是为了「导当前页」与「导全部」
        //    共用一个上限常量、而不是各自假设对方已经收过
        PageParam normal = new PageParam();
        normal.setPageNo(7);
        normal.setPageSize(50);
        applyExportPaging(normal, true);
        assertEquals(7, normal.getPageNo().intValue());
        assertEquals(50, normal.getPageSize().intValue());
    }

    @Test
    @DisplayName("🔴 导全部时 pageSize 会被设成 20000，【超过】PageParam 上的 @Max(200)——"
            + "这是安全的：@Valid 在参数绑定那一刻就跑完了，方法体里的改动不会被重新校验")
    void applyExportPagingMayExceedPageParamMaxBecauseValidationAlreadyRan() {
        PageParam reqVO = new PageParam();
        reqVO.setPageNo(1);
        reqVO.setPageSize(20);

        applyExportPaging(reqVO, false);

        assertTrue(reqVO.getPageSize() > 200);
    }

    @Test
    @DisplayName("导当前页而页大小没给：回落到 10，不回落到 null——null 会让 MP 分页拼不出 LIMIT")
    void applyExportPagingFallsBackToTen() {
        PageParam reqVO = new PageParam();
        reqVO.setPageNo(2);
        reqVO.setPageSize(null);

        applyExportPaging(reqVO, true);

        assertEquals(10, reqVO.getPageSize().intValue());
    }

    // ==================== buildFilename ====================

    @Test
    @DisplayName("文件名：带租户 id 与导出时刻；导当前页时标页码")
    void buildFilenameMarksCurrentPage() {
        TenantContextHolder.setTenantId(121L);

        String filename = buildFilename("项目台账", true, 3, false);

        assertTrue(filename.startsWith("项目台账_t121_"), filename);
        assertTrue(filename.contains("(第3页)"), filename);
        assertTrue(filename.endsWith(".xlsx"), filename);
        assertFalse(filename.contains("前"), filename);
    }

    @Test
    @DisplayName("文件名：被上限截断时标「(前 N 条)」——静默截断的话用户以为导全了，少的那部分他永远不会去找")
    void buildFilenameMarksTruncation() {
        TenantContextHolder.setTenantId(121L);

        String filename = buildFilename("项目台账", false, null, true);

        assertTrue(filename.contains("(前" + MAX_EXPORT_ROWS + "条)"), filename);
        assertFalse(filename.contains("页"), filename);
    }

    @Test
    @DisplayName("文件名：没有租户上下文时用 0 占位，不抛 NPE——启动期与定时任务里都可能没有租户")
    void buildFilenameSurvivesMissingTenant() {
        String filename = buildFilename("项目台账", false, null, false);

        assertTrue(filename.startsWith("项目台账_t0_"), filename);
    }

    // ==================== 真实写一遍再读回来 ====================

    /** 一行台账。刻意做成 record：导出器只认「一个能取值的对象」，不该依赖任何宿主 VO */
    private record Row(String projectNo, Map<String, Object> ext) {
    }

    @Test
    @DisplayName("🔴 端到端：扩展字段列追加在静态列之后，写出的 xlsx 读回来表头与单元格都对得上")
    void writeAppendsExtColumnsAfterStaticOnes() throws Exception {
        TenantContextHolder.setTenantId(121L);
        when(fieldDefService.getVisibleFieldDefList("QLZG_PROJECT", null))
                .thenReturn(List.of(def("inner_risk_level", "内部风险等级", true, false),
                        def("client_grade", "客户分级", true, true),
                        def("secret_note", "不导出的备注", false, true)));

        Map<String, Object> ext = new LinkedHashMap<>();
        ext.put("inner_risk_level", "HIGH");
        ext.put("client_grade", "A");
        // 🔴 库里还留着一个【已经没有定义】的旧键（字段被停用后定义又被改过、
        //    或者手工写进去的）。它【不该】自己长出一列来 —— 列集合只能由定义决定，
        //    由数据决定的话表头就随本次导出的内容漂移
        ext.put("legacy_key", "旧值");
        List<Row> rows = List.of(new Row("PJ001", ext), new Row("PJ002", null));

        MockHttpServletResponse response = new MockHttpServletResponse();
        exporter.write(response, "项目台账", "QLZG_PROJECT",
                List.of(column("项目编号", Row::projectNo)),
                rows, 30000L, false, null, Row::ext);

        // 截断响应头必须在写字节【之前】设，否则响应已提交、setHeader 一声不响地失效
        assertEquals("true", response.getHeader("X-Export-Truncated"));
        assertEquals(String.valueOf(MAX_EXPORT_ROWS), response.getHeader("X-Export-Max-Rows"));
        assertEquals("30000", response.getHeader("X-Export-Total"));
        assertTrue(response.getHeader("Content-Disposition").startsWith("attachment"),
                response.getHeader("Content-Disposition"));

        byte[] bytes = response.getContentAsByteArray();
        assertTrue(bytes.length > 0, "写出来的工作簿是空的");
        List<Map<Integer, String>> sheet = readBack(bytes);

        // headRowNumber(0)，所以第 0 行就是表头
        assertEquals(List.of("项目编号", "内部风险等级", "客户分级"), orderedCells(sheet.get(0)));
        assertEquals(List.of("PJ001", "HIGH", "A"), orderedCells(sheet.get(1)));
        // 🔴 第二行的 ext 是 null（库里那一列是 NULL），两格都是「—」而不是空串
        assertEquals(List.of("PJ002", ABSENT_CELL, ABSENT_CELL), orderedCells(sheet.get(2)));
        assertEquals(3, sheet.size());
    }

    @Test
    @DisplayName("端到端：导当前页且没超上限时，一个截断响应头都不发")
    void writeOmitsTruncationHeadersForCurrentPage() throws Exception {
        TenantContextHolder.setTenantId(121L);
        when(fieldDefService.getVisibleFieldDefList("QLZG_PROJECT", null)).thenReturn(List.of());

        MockHttpServletResponse response = new MockHttpServletResponse();
        exporter.write(response, "项目台账", "QLZG_PROJECT",
                List.of(column("项目编号", Row::projectNo)),
                List.of(new Row("PJ001", Map.of())), 2L, true, 1, Row::ext);

        assertNull(response.getHeader("X-Export-Truncated"));
        assertNull(response.getHeader("X-Export-Total"));
        assertTrue(response.getHeader("Content-Disposition").startsWith("attachment"),
                response.getHeader("Content-Disposition"));
        List<Map<Integer, String>> sheet = readBack(response.getContentAsByteArray());
        assertEquals(List.of("项目编号"), orderedCells(sheet.get(0)));
        assertEquals(List.of("PJ001"), orderedCells(sheet.get(1)));
    }

    /**
     * 读回工作簿。🔴 {@code headRowNumber(0)}：默认值 1 会把表头吃掉，
     * 而「表头文字就是 {@code field_label}，一个字都不加」正是这里要断言的事
     */
    private static List<Map<Integer, String>> readBack(byte[] bytes) throws Exception {
        try (ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
            return FastExcelFactory.read(in)
                    .autoCloseStream(false)
                    .headRowNumber(0)
                    .sheet()
                    .doReadSync();
        }
    }

    /** 按列下标排序取值：{@code Map<Integer, String>} 的实现不保证迭代顺序 */
    private static List<String> orderedCells(Map<Integer, String> row) {
        return row.keySet().stream().sorted().map(row::get).toList();
    }

    private static QlzgFieldDefDO def(String key, String label, Boolean exportable, boolean enabled) {
        QlzgFieldDefDO def = new QlzgFieldDefDO();
        def.setFieldKey(key);
        def.setFieldLabel(label);
        def.setExportable(exportable);
        def.setEnabled(enabled);
        return def;
    }

}
