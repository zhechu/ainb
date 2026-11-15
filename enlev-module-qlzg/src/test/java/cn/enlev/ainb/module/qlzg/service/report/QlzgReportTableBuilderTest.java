package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxRenderer;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.AppraiserRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.BenchmarkCaseRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.BenchmarkStepRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.CalcRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.CaseRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.FactorCategory;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.FactorCell;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.FactorGroup;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.FactorRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.MethodApplicabilityRow;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportTableBuilder.WeightedCaseRow;
import cn.enlev.ainb.module.qlzg.service.template.QlzgSampleRenderModel;
import com.deepoove.poi.data.Tables;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgReportTableBuilder} 的行为钉
 *
 * <h3>🔴 这个类此前<b>零直接测试覆盖</b>（实测：全测试树只在
 * {@code QlzgReportTableColumnsTest} 与 {@code QlzgComposePathDisciplineGuardTest} 里被<b>提到</b>，
 * 没有一条断言调过它的方法），而它是<b>客户拿到的那张纸</b>上每一张表的唯一来源</h3>
 * {@code QlzgReportComposeServiceImpl#tables:396} 把它的产物交给
 * {@code QlzgReportRenderModel:166} 的 {@code Tables.of(rows).create()}，
 * 于是「表头写什么、第几列放什么、空格子印什么」全部由这个类决定 ——
 * 而这三件事<b>没有一件</b>会报错：列放错了照样渲成一张表，空格子印错了照样定稿。
 *
 * <h3>🔴 这里守的三类失效形状</h3>
 * <ol>
 * <li><b>与词表分岔</b>（{@link #六张两列竖表的形状全部来自词表()}）：
 *     构造器自己写一份表头的话，{@code QlzgReportTableColumns} 改了列名而这里没改，
 *     预览与成品就<b>各印一套表头</b>，两边都渲染成功、闸 B 全绿。</li>
 * <li><b>索引算错</b>（{@link #因素比较表的索引算术()}、
 *     {@link #比准价格表的行数等于修正步数加二()}）：
 *     取值与系数互换、末行盖掉最后一个修正步 —— 纸上是一张<b>每一格都有字</b>的表，
 *     只是那些字不在它们该在的列上。这是本类最容易写错、也最难看出来的一类。</li>
 * <li><b>该印标记的地方留空、该留空的地方印标记</b>
 *     （{@link #签名表的签名列一律留空而不是缺值()}、
 *     {@link #合计行与小标题行的取值列一律留空()}）：
 *     🔴 这一类的后果是<b>规则层面</b>的 —— R55 数渲染后正文里 {@code 【缺值】} 的出现次数，
 *     而签名位、分组小标题、合计行的取值列<b>本来就该空着</b>。
 *     在这三处印标记等于给<b>每一份</b>报告钉一条谁都修不好的 BLOCK。</li>
 * </ol>
 *
 * <h3>🔴 {@link #预览与导出是同一套列集()} 把「预览的形状 == 导出的形状」这条不变式接成了闭环</h3>
 * {@code QlzgSampleRenderModelTest} 钉的是<b>预览那一侧</b>（样例渲出的列数 == 词表声明的），
 * 这一条钉<b>两侧相接</b>：同一份词表、同一个案例数，
 * 样例模型与本类<b>各自独立</b>产出的 14 张表，渲出来的列数多重集必须逐字相同。
 * 两个生产者分岔的话，评估师据以发布模板的那张预览与三个月后导出的那张成品不是一回事，
 * 而全链路上没有任何一处报错。
 *
 * @author 走进新时代
 */
class QlzgReportTableBuilderTest {

    /** 与 {@code QlzgReportTableBuilder.CELL_MISSING} 同一个值（那里是 private） */
    private static final String MISSING = QlzgReportRenderModel.MARK_MISSING;

    /** 参照件的终选案例数。🔴 与 {@code QlzgSampleRenderModel.SAMPLE_CASE_COUNT} 必须同数 */
    private static final int CASES = 3;

    /** 六张两列竖表的键 —— 与 {@link QlzgReportTableBuilder#labelTable} 的 javadoc 同一份清单 */
    private static final List<String> TWO_COLUMN_KEYS = List.of(
            QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
            QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL,
            QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL,
            QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER,
            QlzgTemplateModelKeys.TABLE_EQUITY,
            QlzgTemplateModelKeys.TABLE_LOCATION_DESC);

    // ================================================================ 与词表同源

    @Test
    @DisplayName("六张两列竖表：表头与行标签逐字来自词表，缺键的那一格印【缺值】而不是错位")
    void 六张两列竖表的形状全部来自词表() {
        assertEquals(6, TWO_COLUMN_KEYS.size(), "清单要与 labelTable 的 javadoc 同数");
        for (String key : TWO_COLUMN_KEYS) {
            List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(key);
            assertTrue(labels.size() >= 3, key + " 在词表里没有行标签");
            // 🔴 只给【第一个】标签喂值：于是「键对上了」与「整列错位」这两种写法分得开。
            //    全部喂满的话，一个把 values 按下标而不是按标签取的实现同样是绿的
            Map<String, String> values = new LinkedHashMap<>();
            values.put(labels.get(0), "有值");

            String[][] grid = QlzgReportTableBuilder.labelTable(key, values);

            assertArrayEquals(QlzgReportTableColumns.columnsOf(key, 0).toArray(), grid[0],
                    key + " 的表头必须取自词表，不是构造器自己写一份");
            assertEquals(labels.size() + 1, grid.length,
                    key + " 的行数 = 词表行数 + 表头。🔴 少一行意味着词表里有一个行标签永远印不出来，"
                            + "而那正是「参照件有这一项、我们的报告没有」这类缺件的形状");
            for (int i = 0; i < labels.size(); i++) {
                assertEquals(labels.get(i), grid[i + 1][0], key + " 第 " + i + " 行的标签");
                assertEquals(i == 0 ? "有值" : MISSING, grid[i + 1][1], key + " 第 " + i + " 行的值");
            }
        }
    }

    @Test
    @DisplayName("把别的形状的表键喂给两列竖表构造器会当场抛，而不是渲出一张错列数的表")
    void 两列竖表构造器拒绝别的形状() {
        // 🔴 三个键各代表一种「不是两列」：4 列的案例对比表、9 列的因素比较表、词表外的名字
        for (String key : List.of(QlzgTemplateModelKeys.TABLE_CASE_MAIN,
                QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE, "机构自己写的表")) {
            IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                    () -> QlzgReportTableBuilder.labelTable(key, Map.of()), key);
            assertTrue(thrown.getMessage().contains(key),
                    "报错要点名是哪个键，否则排查者要去猜：" + thrown.getMessage());
        }
    }

    // ================================================================ 案例对比（转置）

    @Test
    @DisplayName("可比实例主要情况表：第 c 列读第 c 个案例，22 行标签逐字来自词表")
    void 主要情况表是转置的() {
        List<String> labels = QlzgReportTableColumns.CASE_MAIN_ROWS;
        // 🔴 三个 map 各只喂【不同】的一个标签，于是「列取自案例下标」与
        //    「列取自行下标」这两种写法在纸上分得开：写反了的话三个值会落在同一列的三行上
        String[][] grid = QlzgReportTableBuilder.caseMainTable(List.of(
                Map.of("楼盘名称", "锦苑甲"),
                Map.of("地址", "虚构路 1 号"),
                Map.of("朝向", "正南")));

        assertArrayEquals(QlzgReportTableColumns.columnsOf(
                QlzgTemplateModelKeys.TABLE_CASE_MAIN, CASES).toArray(), grid[0]);
        assertEquals(labels.size() + 1, grid.length);
        assertEquals("锦苑甲", cell(grid, "楼盘名称", 1));
        assertEquals(MISSING, cell(grid, "楼盘名称", 2), "案例二没填楼盘名称就该缺，不该串到别的列");
        assertEquals(MISSING, cell(grid, "楼盘名称", 3));
        assertEquals(MISSING, cell(grid, "地址", 1));
        assertEquals("虚构路 1 号", cell(grid, "地址", 2));
        assertEquals("正南", cell(grid, "朝向", 3), "🔴 这一格是转置方向的判据：第 3 列读第 3 个案例");
        assertEquals(MISSING, cell(grid, "信息来源", 1), "词表里最后一个标签也要能取到");
    }

    // ================================================================ 因素比较表

    @Test
    @DisplayName("因素比较表：取值与系数并排、估价对象两列在末尾、合计行只填系数列")
    void 因素比较表的索引算术() {
        String[][] grid = QlzgReportTableBuilder.factorCompareTable(
                List.of(locationCategory(), physicalCategory()));

        assertArrayEquals(QlzgReportTableColumns.columnsOf(
                QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE, CASES).toArray(), grid[0],
                "3 个案例时是 9 列：因素 + 3×(取值,系数) + 对象取值 + 对象系数");
        // 🔴 类别一有【两个】分组 → 2 个小标题 + 3 个因素 + 1 个合计 = 6 行；
        //    类别二只有一个分组 → 3 个因素 + 1 个合计 = 4 行；合计 10 行 + 表头
        assertEquals(11, grid.length, "行数 = 分组小标题 + 因素行 + 类别合计");

        // ---- 类别一（两个分组，所以出小标题行）----
        assertArrayEquals(new String[]{"位置状况", "", "", "", "", "", "", "", ""}, grid[1],
                "🔴 分组小标题行除第 0 格外一律留空，不是【缺值】—— R55 数标记的出现次数，"
                        + "而这张表在每一份报告里都在");
        assertArrayEquals(new String[]{"临街状况", "临主干道", "102", "临支路", "100",
                "不临街", "101", "临街状况良好", "100"}, grid[2],
                "🔴 取值与系数必须【并排】：把所有取值放一起、所有系数放一起的话，"
                        + "评审没法对着「两个实例的取值差」看「凭什么修正 2%」");
        assertArrayEquals(new String[]{"朝向", "正南", "100", "正南", "100",
                "东南", "98", "正南", "100"}, grid[3]);
        assertArrayEquals(new String[]{"交通状况", "", "", "", "", "", "", "", ""}, grid[4]);
        assertArrayEquals(new String[]{"公共交通便捷度", "3 条线路", "101", "2 条线路", "99",
                "2 条线路", "100", "4 条线路", "100"}, grid[5]);
        assertArrayEquals(new String[]{"区位修正合计", "", "103", "", "101", "", "98", "", "100"},
                grid[6], "🔴 合计只落在【系数】列。取值列留空：一个类别的「取值」没有意义，"
                        + "它是一组系数的合计而不是一个可比属性，印任何字都会让读者去找一个不存在的出处");

        // ---- 类别二（一个分组，所以不出小标题行）----
        assertArrayEquals(new String[]{"楼层", "12/33", "102", "8/33", "102",
                "25/33", "99", "15/33", "100"}, grid[7],
                "单分组的类别直接从因素行开始，没有小标题行");
        assertArrayEquals(new String[]{"室内装修", "精装", "102", "精装", "102",
                "简装", "99", "精装", "100"}, grid[8]);
        assertArrayEquals(new String[]{"窗临景观", "中庭", "102", "中庭", "102",
                "道路", "100", "中庭", "100"}, grid[9]);
        assertArrayEquals(new String[]{"实物修正合计", "", "104", "", "104", "", "99", "", "100"},
                grid[10]);
    }

    @Test
    @DisplayName("一个类别下只有一个分组时不出小标题行——否则交易情况那一段会连印三行几乎一样的字")
    void 单分组的类别不出小标题行() {
        FactorCategory solo = new FactorCategory(
                MarketComparisonMethod.chainLabelOf("adj_transaction"),
                List.of(new FactorGroup("交易情况", List.of(
                        factorRow("交易方式", "正常交易", "100",
                                "正常交易", "100", "正常交易", "100", "正常交易", "100")))),
                List.of("100", "100", "100"), "100");

        String[][] grid = QlzgReportTableBuilder.factorCompareTable(List.of(solo));

        assertEquals(3, grid.length,
                "🔴 1 个因素行 + 1 个合计行 + 表头。多出来的那一行就是分组小标题 —— "
                        + "交易情况 / 市场状况 / 权益状况三个类别各只有一个分组，"
                        + "出了小标题的话纸上会连着印三行几乎一样的字"
                        + "（类别名、分组名、因素名），读者分不清哪一行是哪一级");
        assertEquals("交易方式", grid[1][0],
                "🔴 第一个数据行是【因素行】而不是分组小标题行 —— 夹具刻意让分组叫「交易情况」、"
                        + "因素叫「交易方式」，两个名字只差一个字，出了小标题行这一格就是「交易情况」");
        assertEquals(MarketComparisonMethod.chainLabelOf("adj_transaction") + "合计", grid[2][0],
                "合计行的名字由类别名派生，而类别名取自算式的 CHAIN");
    }

    @Test
    @DisplayName("某个案例少填了系数时表宽不变、缺口显示成【缺值】，而不是整张表变窄")
    void 缺一个案例的值不会让整张表变窄() {
        // 🔴 第二个类别【少一个案例】：3 个案例里只填了 2 个。
        //    🔴 它必须排在【前面】：「按第一行的案例数定表宽」这个错法只有在这种情况下才抓得到，
        //    把填满的类别放在前面的话两种写法给出同一个宽度，这条用例就白写了
        FactorCategory truncated = new FactorCategory("实物修正",
                List.of(new FactorGroup("建筑物实物", List.of(
                        new FactorRow("楼层",
                                List.of(new FactorCell("12/33", "102"),
                                        new FactorCell("8/33", "102")),
                                new FactorCell("15/33", "100"))))),
                List.of("104", "104"), "100");
        FactorCategory full = new FactorCategory("区位修正",
                List.of(new FactorGroup("位置状况", List.of(
                        factorRow("临街状况", "临主干道", "102",
                                "临支路", "100", "不临街", "101", "临街状况良好", "100")))),
                List.of("103", "101", "98"), "100");

        String[][] grid = QlzgReportTableBuilder.factorCompareTable(List.of(truncated, full));

        assertEquals(9, grid[0].length,
                "🔴 表宽由【最多的】那个案例数决定。取第一行的话，一个「某案例少填了几项」的"
                        + "数据缺陷会让整张表变窄、多出来的案例值被截掉，"
                        + "而排查方向会整个跑到「是不是只召回了两个案例」上去");
        assertArrayEquals(new String[]{"楼层", "12/33", "102", "8/33", "102",
                MISSING, MISSING, "15/33", "100"}, grid[1],
                "缺的那个案例两格都是【缺值】—— 缺陷如实显示在它自己那一格上");
        assertArrayEquals(new String[]{"实物修正合计", "", "104", "", "104", "", MISSING, "", "100"},
                grid[2]);
        assertArrayEquals(new String[]{"临街状况", "临主干道", "102", "临支路", "100",
                "不临街", "101", "临街状况良好", "100"}, grid[3],
                "后面那个填满的类别一格都不能少 —— 表宽是全局的，不是逐类别的");
    }

    @Test
    @DisplayName("分组小标题行与合计行的取值列一律留空，不是【缺值】")
    void 合计行与小标题行的取值列一律留空() {
        String[][] grid = QlzgReportTableBuilder.factorCompareTable(
                List.of(locationCategory(), physicalCategory()));
        int blanks = 0;
        for (String[] row : grid) {
            for (int c = 1; c < row.length; c++) {
                if (row[c].isEmpty()) {
                    blanks++;
                }
                assertTrue(!MISSING.equals(row[c]) || c % 2 == 0,
                        "🔴 第 " + c + " 列（" + grid[0][c] + "）印了【缺值】。"
                                + "只有【因素行的取值格】才有资格缺值；小标题行与合计行的空格子"
                                + "是版式的一部分，印标记会让 R55 拦下每一份报告");
            }
        }
        // 🔴 数一下：2 个小标题行 × 8 格 + 2 个合计行 × 4 个取值列 = 24 个刻意留空的格子。
        //    这条断言把「留空是刻意的、有数的」钉住，而不是「碰巧没填」
        assertEquals(24, blanks);
    }

    // ================================================================ 求取比准价格 / 评估价格

    @Test
    @DisplayName("求取比准价格表：行数 = 修正步数 + 2，首尾标签与词表常量同源，中间标签来自算式的 CHAIN")
    void 比准价格表的行数等于修正步数加二() {
        List<BenchmarkStepRow> steps = benchmarkSteps();
        assertEquals(MarketComparisonMethod.chainParamKeys().size(), steps.size());

        String[][] grid = QlzgReportTableBuilder.benchmarkPriceTable(List.of(
                new BenchmarkCaseRow(new BigDecimal("10500"), new BigDecimal("10170.70421325")),
                new BenchmarkCaseRow(new BigDecimal("9600"), new BigDecimal("9119.97941700")),
                new BenchmarkCaseRow(new BigDecimal("9940"), new BigDecimal("10244.18733156"))),
                steps);

        assertEquals(steps.size() + 3, grid.length, "表头 + 首行 + 5 个修正步 + 末行");
        assertEquals(QlzgReportTableColumns.BENCHMARK_FIRST_ROW, grid[1][0]);
        assertEquals(QlzgReportTableColumns.BENCHMARK_LAST_ROW, grid[grid.length - 1][0],
                "🔴 末行标签盖掉最后一个修正步的话，一张 7 行的表读作 6 行有字 + 1 行空的 —— "
                        + "而「权益修正」那一步就从纸上消失了，比准价格却照印");
        // 中间 5 行的标签与算式的 CHAIN 同源（真表取冻结快照的 steps[].label，而那批 label 就是 CHAIN 写的）
        List<String> chainLabels = new ArrayList<>();
        for (String chainKey : MarketComparisonMethod.chainParamKeys()) {
            chainLabels.add(MarketComparisonMethod.chainLabelOf(chainKey));
        }
        for (int s = 0; s < steps.size(); s++) {
            assertEquals(chainLabels.get(s), grid[s + 2][0]);
        }
        assertEquals("10500.00", grid[1][1], "金额一律两位小数，与正文「评估值」用的是同一个默认");
        assertEquals("10170.70", grid[grid.length - 1][1]);
        assertEquals("100/103", grid[2][1],
                "🔴 修正步的格子是【文本】100/103 不是数值 0.9709 —— 与参照件一致，"
                        + "也顺带化解「快照里存 0.9709、纸上要写 103」这个双数字问题");
    }

    @Test
    @DisplayName("修正步的结果少于案例数时缺的那格印【缺值】，而不是把后面的值往前提")
    void 比准价格表缺结果时如实缺() {
        String[][] grid = QlzgReportTableBuilder.benchmarkPriceTable(List.of(
                        new BenchmarkCaseRow(new BigDecimal("10500"), new BigDecimal("10170.70")),
                        new BenchmarkCaseRow(new BigDecimal("9600"), new BigDecimal("9119.98")),
                        new BenchmarkCaseRow(new BigDecimal("9940"), new BigDecimal("10244.19"))),
                List.of(new BenchmarkStepRow("交易情况修正", List.of("100/100", "100/100"))));

        assertArrayEquals(new String[]{"交易情况修正", "100/100", "100/100", MISSING}, grid[2],
                "🔴 往前提的话第三个案例会印上第二个案例的修正结果 —— 两个都是看起来合法的分数文本，"
                        + "没有任何一处报错，而那是要归档 30 年的数字");
    }

    @Test
    @DisplayName("求取评估价格表：末行的值只写在第一个案例列，横向合并被刻意推迟")
    void 加权表的末行只有一个值() {
        String[][] grid = QlzgReportTableBuilder.weightedPriceTable(List.of(
                new WeightedCaseRow(new BigDecimal("10170.70"), "1/3"),
                new WeightedCaseRow(new BigDecimal("9119.98"), "1/3"),
                new WeightedCaseRow(new BigDecimal("10244.19"), "1/3")),
                new BigDecimal("9844.95698727"));

        List<String> labels = QlzgReportTableColumns.WEIGHTED_PRICE_ROWS;
        assertEquals(labels.size() + 1, grid.length);
        assertEquals(labels.get(0), grid[1][0]);
        assertEquals("10170.70", grid[1][1]);
        assertEquals(labels.get(1), grid[2][0]);
        assertEquals("1/3", grid[2][1], "🔴 权数是【文本】1/3 不是小数 —— 印 0.333333 的话"
                + "读者要自己反推它是不是三分之一，而权数取多少是要在「权数取值说明」那节交代理由的");
        assertEquals(List.of(labels.get(2), "9844.96", "", ""), Arrays.asList(grid[3]),
                "🔴 参照件这一行是一个横跨三列的合并格，本仓不做合并（做了就得给样例表也配一条"
                        + " MergeCellRule，否则「预览的形状 == 导出的形状」这条不变式只在这一张表上破了）。"
                        + "⚠️ 纸上参照件印 9845 是【取整到个位】的结果，本类按金额的默认两位小数印 —— "
                        + "取整到哪一位是字段的 scale 与 compose service 的事，不是纯构造器的事");
    }

    // ================================================================ 方法适用性 / 签名

    @Test
    @DisplayName("方法适用性表：不适用的方法也要有一行，理由缺了印【缺值】而不是留空")
    void 方法适用性表四种方法一律出行() {
        String[][] grid = QlzgReportTableBuilder.methodApplicabilityTable(List.of(
                new MethodApplicabilityRow("市场比较法", true, true, "同区域近期成交实例充足"),
                new MethodApplicabilityRow("收益法", true, false, "缺少客观租金资料"),
                new MethodApplicabilityRow("成本法", false, false, null),
                new MethodApplicabilityRow("假设开发法", false, false, "估价对象为已建成住宅")));

        assertEquals(5, grid.length);
        assertArrayEquals(QlzgReportTableColumns.METHOD_APPLICABILITY_COLUMNS.toArray(), grid[0]);
        assertEquals("市场比较法", grid[1][0]);
        assertEquals("适用", grid[1][1], "🔴 「适用 / 不适用」的用词只有 applicable() 一个来源，"
                + "别在调用方拼 —— 两种写法混在一张表里，读者会以为是两种不同的判定");
        assertEquals("适用", grid[1][2]);
        assertEquals("适用", grid[2][1], "理论上适用而客观上不适用是常见形状，两列不能塌成一列");
        assertEquals("不适用", grid[2][2]);
        assertEquals("不适用", grid[3][1]);
        assertEquals(MISSING, grid[3][3],
                "🔴 理由缺了要印【缺值】而不是留空：《房地产估价规范》要求说明【选用与不选用】的理由，"
                        + "参照件里成本法与假设开发法两行各写了 4-5 行字。留空的话纸上是一张"
                        + "看起来完整的表，而 R55 抓不到它");
    }

    @Test
    @DisplayName("估价师签名表的签名列一律留空——它是手签位，印【缺值】会让 R55 拦下每一份报告")
    void 签名表的签名列一律留空而不是缺值() {
        String[][] grid = QlzgReportTableBuilder.appraiserSignTable(List.of(
                new AppraiserRow(null, null, null),
                new AppraiserRow("张某某", "110020260001", LocalDate.of(2026, 11, 9))));

        assertArrayEquals(QlzgReportTableColumns.APPRAISER_SIGN_COLUMNS.toArray(), grid[0]);
        assertEquals(3, grid.length);
        assertEquals("", grid[1][2], "🔴 姓名、注册号、日期全缺了，签名列【仍然】要留空");
        assertEquals("", grid[2][2], "签名列是手签位，签章图走 {{@sign_image}}（I30）");
        assertEquals(MISSING, grid[1][0], "姓名缺了要印【缺值】—— 那是数据问题，不是版式");
        assertEquals(MISSING, grid[1][1]);
        assertEquals(MISSING, grid[1][3]);
        assertEquals("张某某", grid[2][0]);
        assertEquals("110020260001", grid[2][1]);
        assertEquals("2026年11月09日", grid[2][3], "日期用中文格式，与正文口径一致");
    }

    // ================================================================ 空数据

    @Test
    @DisplayName("空数据一律给只有表头的表，不给 null——「没有终选案例」是业务事实，要印出来")
    void 空数据给只有表头的表() {
        assertEquals(1, QlzgReportTableBuilder.caseTable(null).length);
        assertEquals(1, QlzgReportTableBuilder.calcTable(null).length);
        assertEquals(1, QlzgReportTableBuilder.factorCompareTable(null).length);
        assertEquals(1, QlzgReportTableBuilder.methodApplicabilityTable(null).length);
        assertEquals(1, QlzgReportTableBuilder.appraiserSignTable(null).length);
        // 🔴 这三张的行标签是【词表】，与有没有数据无关，所以空数据时行数不变、只是每格都空/缺。
        //    把它们与上面那四张（行由数据决定）分开写，是因为「空数据给只有表头的表」
        //    这条既有纪律只对【行由数据决定】的那一类成立
        String[][] noCases = QlzgReportTableBuilder.caseMainTable(null);
        assertEquals(QlzgReportTableColumns.CASE_MAIN_ROWS.size() + 1, noCases.length);
        assertEquals(1, noCases[0].length, "没有终选案例时只有「项目」一列，不兜成 3 列");
        for (int i = 0; i < QlzgReportTableColumns.CASE_MAIN_ROWS.size(); i++) {
            assertEquals(QlzgReportTableColumns.CASE_MAIN_ROWS.get(i), noCases[i + 1][0],
                    "🔴 行标签照样印 —— 空表读作「本报告没有终选案例」这个业务事实，"
                            + "而不是「成文引擎没能组装出这张表」");
        }
        String[][] noValues = QlzgReportTableBuilder.labelTable(
                QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT, null);
        assertEquals(QlzgReportTableColumns.fixedRowLabelsOf(
                QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT).size() + 1, noValues.length);
        assertEquals(MISSING, noValues[1][1], "竖表的值缺了要印【缺值】，那是数据问题");

        // 🔴 这三张的行数由【词表或数据】决定，所以空数据时不是 1 行
        assertEquals(3, QlzgReportTableBuilder.benchmarkPriceTable(null, null).length,
                "表头 + 首行 + 末行");
        String[][] noWeighted = QlzgReportTableBuilder.weightedPriceTable(null, null);
        assertEquals(QlzgReportTableColumns.WEIGHTED_PRICE_ROWS.size() + 1, noWeighted.length,
                "行标签是词表，与有没有案例无关");
        assertEquals(1, noWeighted[0].length,
                "🔴 没有案例时只有「项目」一列。此时确实没有加权结果可印（权数是对案例取的），"
                        + "所以留空比硬塞进第 0 格更如实");
        assertEquals(QlzgReportTableColumns.WEIGHTED_PRICE_ROWS.get(2), noWeighted[3][0]);
    }

    // ================================================================ 预览 == 导出

    /**
     * 🔴 这条用例是「预览的形状 == 导出的形状」这条不变式的<b>另一半</b>
     *
     * <p>{@code QlzgSampleRenderModelTest} 钉的是样例那一侧对词表；这里钉的是
     * <b>两个生产者相接</b>：同一份词表、同一个案例数，样例模型与本类各自独立产出的
     * 14 张表，真渲进 docx 之后的列数多重集必须逐字相同。
     *
     * <p>🔴 分岔的失效形状（{@code QlzgReportTableColumns} 类注释记着它）：
     * 样例给 3 列、真表 9 列的话，评估师在预览里看到一张宽松的表、据此发布模板，
     * 导出时右侧挤出页边距被 Word 截掉，而渲染成功、闸 B 全绿、出稿成功。
     * <p>🔴 两侧都<b>真渲一次</b>而不是只比 {@code String[][]}：poi-tl 的
     * {@code Tables.of} 对锯齿形网格是<b>静默补齐</b>的，只比数组的话
     * 「某一行少造了一列」这件事在两侧都不报错、在纸上表现为一列内容整体左移。
     */
    @Test
    @DisplayName("14 张表：样例渲出的列数与真表渲出的列数逐张相同")
    void 预览与导出是同一套列集() throws Exception {
        Map<String, Object> builder = builderModel();
        // 🔴 先钉【键集】：漏造一张表的话，多重集比较会因为两侧都少一项而照样绿 ——
        //    而「词表加了第 15 个键、本类没有对应构造器」正是这条用例要抓的形状
        assertEquals(Set.copyOf(QlzgTemplateModelKeys.TABLE_KEYS), builder.keySet(),
                "本类要能造出词表里的【每一张】表");

        List<Integer> fromSample = renderedColumnCounts(sampleModel());
        List<Integer> fromBuilder = renderedColumnCounts(builder);

        assertEquals(QlzgTemplateModelKeys.TABLE_KEYS.size(), fromSample.size());
        assertEquals(QlzgTemplateModelKeys.TABLE_KEYS.size(), fromBuilder.size());
        Collections.sort(fromSample);
        Collections.sort(fromBuilder);
        assertEquals(fromSample, fromBuilder,
                "🔴 预览的列数与成品的列数不一致：少一列的话真表反而【更放得下】、没人会报，"
                        + "多一列的话预览放得下而导出溢出，渲染/闸 B/出稿三处都不报错");
    }

    @Test
    @DisplayName("每一个构造器产出的网格都不是锯齿形的，且真渲得出来、渲完没有残留")
    void 十四张表都真渲得出来且没有锯齿行() throws Exception {
        Map<String, Object> model = builderModel();
        byte[] template = templateWith(model.keySet());
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);

        assertTrue(outcome.success(), outcome.failureReason());
        assertTrue(QlzgDocxRenderer.residuals(outcome.bytes()).isEmpty(),
                "渲染完不该有任何残留：" + QlzgDocxRenderer.residuals(outcome.bytes()));

        List<List<List<String>>> rendered = tablesOf(outcome.bytes());
        assertEquals(model.size(), rendered.size(), "14 个表格占位符应当渲出 14 张表");
        for (List<List<String>> table : rendered) {
            int width = table.get(0).size();
            for (List<String> row : table) {
                assertEquals(width, row.size(),
                        "🔴 锯齿行：poi-tl 会静默补齐，纸上的表现是这一行从某一列起整体左移，"
                                + "而每一格都填着看起来合理的字");
            }
        }
    }

    // ---------------------------------------------------------------- 夹具

    /** 本类产出的 14 张表，键序与 {@code QlzgTemplateModelKeys.TABLE_KEYS} 相同 */
    private static Map<String, Object> builderModel() {
        Map<String, String[][]> grids = new LinkedHashMap<>();
        grids.put(QlzgTemplateModelKeys.TABLE_CASE, QlzgReportTableBuilder.caseTable(List.of(
                new CaseRow(1L, "虚构路 1 号", LocalDate.of(2026, 3, 1),
                        new BigDecimal("137.68"), new BigDecimal("10895"),
                        new BigDecimal("10170.70")),
                new CaseRow(2L, "虚构路 2 号", LocalDate.of(2026, 4, 1),
                        new BigDecimal("120.00"), new BigDecimal("9600"),
                        new BigDecimal("9119.98")),
                new CaseRow(3L, "虚构路 3 号", LocalDate.of(2026, 5, 1),
                        new BigDecimal("145.00"), new BigDecimal("9940"),
                        new BigDecimal("10244.19")))));
        grids.put(QlzgTemplateModelKeys.TABLE_CALC, QlzgReportTableBuilder.calcTable(List.of(
                new CalcRow("市场比较法", "区位修正", "0.9709", "100/103"),
                new CalcRow("市场比较法", "评估单价", "9844.96", "加权平均"))));
        grids.put(QlzgTemplateModelKeys.TABLE_CASE_MAIN, QlzgReportTableBuilder.caseMainTable(
                List.of(caseMainValues("锦苑甲"), caseMainValues("锦苑乙"), caseMainValues("锦苑丙"))));
        grids.put(QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE,
                QlzgReportTableBuilder.factorCompareTable(
                        List.of(locationCategory(), physicalCategory())));
        grids.put(QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE,
                QlzgReportTableBuilder.benchmarkPriceTable(List.of(
                                new BenchmarkCaseRow(new BigDecimal("10500"),
                                        new BigDecimal("10170.70")),
                                new BenchmarkCaseRow(new BigDecimal("9600"),
                                        new BigDecimal("9119.98")),
                                new BenchmarkCaseRow(new BigDecimal("9940"),
                                        new BigDecimal("10244.19"))),
                        benchmarkSteps()));
        grids.put(QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE,
                QlzgReportTableBuilder.weightedPriceTable(List.of(
                                new WeightedCaseRow(new BigDecimal("10170.70"), "1/3"),
                                new WeightedCaseRow(new BigDecimal("9119.98"), "1/3"),
                                new WeightedCaseRow(new BigDecimal("10244.19"), "1/3")),
                        new BigDecimal("9844.96")));
        grids.put(QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY,
                QlzgReportTableBuilder.methodApplicabilityTable(List.of(
                        new MethodApplicabilityRow("市场比较法", true, true, "实例充足"),
                        new MethodApplicabilityRow("收益法", true, false, "缺客观租金资料"),
                        new MethodApplicabilityRow("成本法", false, false, "非新近开发区域"),
                        new MethodApplicabilityRow("假设开发法", false, false, "已建成住宅"))));
        grids.put(QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN,
                QlzgReportTableBuilder.appraiserSignTable(List.of(
                        new AppraiserRow("张某某", "110020260001", LocalDate.of(2026, 11, 9)),
                        new AppraiserRow("李某某", "110020260002", LocalDate.of(2026, 11, 9)))));
        for (String key : TWO_COLUMN_KEYS) {
            grids.put(key, QlzgReportTableBuilder.labelTable(key, labelValues(key)));
        }

        Map<String, Object> model = new LinkedHashMap<>();
        grids.forEach((key, grid) -> model.put(key, Tables.of(grid).create()));
        return model;
    }

    /** 走 {@code QlzgSampleRenderModel} 那条真实路径（与闸 B 第 ③ 道同一条）造出预览模型 */
    private static Map<String, Object> sampleModel() throws Exception {
        byte[] template = templateWith(QlzgTemplateModelKeys.TABLE_KEYS);
        try (XWPFDocument doc = QlzgDocxIo.open(template)) {
            QlzgPlaceholderScanner.ScanResult scan = QlzgPlaceholderScanner.scan(doc);
            return QlzgSampleRenderModel.build(scan, null, null, null);
        }
    }

    /** 一份模板：给定的每个键一个 {@code {{#key}}} 段落（符号取自词表，不手写 "#"） */
    private static byte[] templateWith(Iterable<String> keys) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String key : keys) {
                doc.createParagraph().createRun()
                        .setText("{{" + QlzgTemplateModelKeys.requiredSignOf(key) + key + "}}");
            }
            return QlzgDocxIo.toBytes(doc);
        }
    }

    /** 渲一份模型，把产物里每张表的<b>列数</b>收上来 */
    private static List<Integer> renderedColumnCounts(Map<String, Object> model) throws Exception {
        byte[] template = templateWith(model.keySet());
        QlzgDocxRenderer.RenderOutcome outcome = QlzgDocxRenderer.render(template, model);
        assertTrue(outcome.success(), outcome.failureReason());
        List<Integer> counts = new ArrayList<>();
        for (List<List<String>> table : tablesOf(outcome.bytes())) {
            counts.add(table.get(0).size());
        }
        return counts;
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

    /** 区位修正：两个分组（于是出小标题行），系数逐字取自参照件的测算表 */
    private static FactorCategory locationCategory() {
        return new FactorCategory(MarketComparisonMethod.chainLabelOf("adj_location"),
                List.of(
                        new FactorGroup("位置状况", List.of(
                                factorRow("临街状况", "临主干道", "102",
                                        "临支路", "100", "不临街", "101", "临街状况良好", "100"),
                                factorRow("朝向", "正南", "100",
                                        "正南", "100", "东南", "98", "正南", "100"))),
                        new FactorGroup("交通状况", List.of(
                                factorRow("公共交通便捷度", "3 条线路", "101",
                                        "2 条线路", "99", "2 条线路", "100", "4 条线路", "100")))),
                List.of("103", "101", "98"), "100");
    }

    /** 实物修正：一个分组（于是【不】出小标题行） */
    private static FactorCategory physicalCategory() {
        return new FactorCategory(MarketComparisonMethod.chainLabelOf("adj_physical"),
                List.of(new FactorGroup("建筑物实物", List.of(
                        factorRow("楼层", "12/33", "102", "8/33", "102", "25/33", "99", "15/33", "100"),
                        factorRow("室内装修", "精装", "102", "精装", "102", "简装", "99", "精装", "100"),
                        factorRow("窗临景观", "中庭", "102", "中庭", "102", "道路", "100", "中庭", "100")))),
                List.of("104", "104", "99"), "100");
    }

    /**
     * @param valueCoefficientPairs 逐案的（取值, 系数）对，<b>顺序即案例顺序</b>；
     *                              🔴 <b>最后一对是估价对象自己的</b> —— 刻意与纸上的列序一致
     *                              （估价对象两列在末尾），于是夹具读起来就是那张表。
     *                              把标的那一对放在<b>开头</b>的话，写夹具的人会按纸面顺序
     *                              把它放到最后，而它会静默变成「第四个案例」
     */
    private static FactorRow factorRow(String label, String... valueCoefficientPairs) {
        List<FactorCell> cells = new ArrayList<>();
        for (int i = 0; i + 1 < valueCoefficientPairs.length; i += 2) {
            cells.add(new FactorCell(valueCoefficientPairs[i], valueCoefficientPairs[i + 1]));
        }
        assertTrue(cells.size() >= 2, "至少要一个案例 + 估价对象：" + label);
        return new FactorRow(label, cells.subList(0, cells.size() - 1), cells.get(cells.size() - 1));
    }

    /** 五步修正链，标签取自算式的 CHAIN（真表取冻结快照的 {@code steps[].label}，同源） */
    private static List<BenchmarkStepRow> benchmarkSteps() {
        List<BenchmarkStepRow> steps = new ArrayList<>();
        List<String> chainKeys = MarketComparisonMethod.chainParamKeys();
        for (int i = 0; i < chainKeys.size(); i++) {
            String first = i == 0 ? "100/103" : "100/100";
            steps.add(new BenchmarkStepRow(MarketComparisonMethod.chainLabelOf(chainKeys.get(i)),
                    List.of(first, "100/100", "100/100")));
        }
        return steps;
    }

    /** 可比实例主要情况表的值：只喂三个键，其余一律缺 */
    private static Map<String, String> caseMainValues(String community) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("楼盘名称", community);
        values.put("地址", "虚构区虚构路 1 号");
        values.put("朝向", "正南");
        return values;
    }

    /** 两列竖表的值：只喂第一个行标签，其余一律缺（于是「按标签取」与「按下标取」分得开） */
    private static Map<String, String> labelValues(String tableKey) {
        List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(tableKey);
        Map<String, String> values = new LinkedHashMap<>();
        values.put(labels.get(0), "样例值");
        return values;
    }

    /** 按行标签取一格；标签不在词表里时当场炸（那是夹具写错了，不是被测代码的问题） */
    private static String cell(String[][] grid, String label, int caseColumn) {
        int index = QlzgReportTableColumns.CASE_MAIN_ROWS.indexOf(label);
        assertTrue(index >= 0, "夹具写了一个词表里没有的行标签：" + label);
        return grid[index + 1][caseColumn];
    }

}
