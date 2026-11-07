package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.provenance.QlzgProvenanceMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgCombineTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_BUILDING_AREA;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_CASE_ID;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_DEAL_DATE_DIFF_DAYS;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_REAL_PRICE_RESTORED;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_SCORE;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_TRANSACTION_PRICE;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.CASE_KEY_UNIT_PRICE;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.IN_KEY_BASE_DATE;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.IN_KEY_CASE_SET;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.IN_KEY_SUBJECT_ATTRS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 「Excel 能重算出引擎那个数」—— 验收 D9③ 的<b>自动</b>证明
 *
 * <h3>🔴 为什么这一组测试只能在字节这一层写</h3>
 * D9③ 要的是「导出的是<b>可继续编辑</b>的计算成果表，不是 PDF 的 Excel 版」。
 * 这句话在 Java 里没有任何可断言的对象：{@code setCellFormula} 调用成功了、
 * 公式文本长得对了，都<b>不等于</b> Excel 打开之后改一个输入格那个数会动。
 * 中间隔着 POI 的坐标换算（0 基 vs 1 基）、跨 sheet 引用的单引号、
 * 以及 {@code IF(blank<>"", …)} 在空单元格上的求值规则。
 * 所以唯一的验法是：生成字节 → 用 POI 读回来 → 真的求值 → 比对。
 *
 * <h3>🔴 两条断言缺一不可，而第二条才是守卫本身</h3>
 * <ol>
 *   <li>{@link #recomputedFinalValueEqualsTheFrozenOne}：不动任何输入，
 *       重算出来的最终评估值等于引擎冻结值。<b>但它抓不到「F 列写的是 =E」</b> ——
 *       那种退化形状下这条断言照样绿，而 D9③ 已经不成立了；</li>
 *   <li>{@link #changingAFrozenParamMovesTheFinalValue}：改一个冻结参数，
 *       重算出来的最终评估值<b>必须变</b>，且变成手算得出的那个新值。
 *       这一条才把「活的」与「只是显示成公式的」分开。</li>
 * </ol>
 *
 * <h3>⚠️ 断言的是「差最后一分以内」不是「逐位相等」</h3>
 * Excel 的公式是 IEEE-754 双精度，引擎是 {@code BigDecimal} + {@code HALF_UP}。
 * 两者<b>本来就可能</b>差最后一分，而差的时候以引擎冻结值为准（这句话写在表头下面）。
 * 断言逐位相等的话，这个测试会在某个金额上莫名其妙地红，
 * 而下一个人会去「修」导出器的算术 —— 那是修一个不存在的缺陷。
 *
 * @author 走进新时代
 */
class QlzgCalcSheetExporterTest extends BaseMockitoUnitTest {

    private static final Long RESULT_ID = 900L;
    private static final Long SUBJECT_ID = 1024L;
    /** 收益法。🔴 刻意排在参与者清单的<b>第一位</b>，见 {@link #fixtures} 的注释 */
    private static final Long CALC_INCOME = 911L;
    /** 市场比较法 */
    private static final Long CALC_MARKET = 912L;
    private static final Long CASE_A = 9001L;
    private static final Long CASE_B = 9002L;

    // ---------- 测算过程表的列。🔴 由 columnLayoutIsWhatTheFinderAssumes 钉住 ----------
    private static final int P_COL_NAME = 2;
    private static final int P_COL_FROZEN = 4;
    private static final int P_COL_LIVE = 5;
    private static final int P_COL_WORDS = 7;
    private static final int P_COL_NOTE = 8;
    // ---------- 案例对比表的列 ----------
    private static final int C_COL_PRICE = 8;
    private static final int C_COL_RESTORED = 9;
    private static final int C_COL_ADOPTED = 10;
    private static final int C_COL_AREA = 11;
    private static final int C_COL_UNIT_PRICE = 12;
    private static final int C_COL_CHAIN_FIRST = 13;
    private static final int C_COL_CHAIN_PRODUCT = 18;
    private static final int C_COL_ADJUSTED = 19;
    private static final int C_COL_NOTE = 20;
    // ---------- 参数依据表的列 ----------
    private static final int S_COL_KEY = 2;
    private static final int S_COL_VALUE = 4;

    /** 五步修正链的参数键，与 {@code MarketComparisonMethod.CHAIN} 同序 */
    private static final List<String> CHAIN_KEYS = List.of(
            "adj_transaction", "adj_market_time", "adj_location", "adj_physical", "adj_equity");

    /** 手算得出的期望值。🔴 写死在这里而不是从 fixture 再算一遍：
     *  算第二遍的话，算错了两边一起错，测试恒绿 */
    private static final BigDecimal INCOME_RESULT = new BigDecimal("8000000");
    private static final BigDecimal MARKET_RESULT = new BigDecimal("1100000");
    /** 0.4 × 8000000 + 0.6 × 1100000 */
    private static final BigDecimal FINAL_VALUE = new BigDecimal("3860000");
    /** 把 adj_location 从 1.00 改成 1.10 之后：0.4 × 8000000 + 0.6 × (11000 × 1.10 × 100) */
    private static final BigDecimal FINAL_VALUE_AFTER_BUMP = new BigDecimal("3926000");
    private static final BigDecimal FINAL_UNIT_PRICE = new BigDecimal("38600");
    private static final String FINAL_VALUE_IN_WORDS = "叁佰捌拾陆万元整";

    // ---------- 溯源行的编号：四类各占一个号段，方便一眼看出「这一行是哪一类」 ----------
    /** PARAM 类的溯源编号 = {@code 5000 + 快照编号}，见 {@link #snapshot} */
    private static final long PARAM_PROVENANCE_BASE = 5000L;
    /** 终选案例的 CASE 类溯源编号 = {@code 20000 + qlzg_case_match 的编号} */
    private static final Long CASE_A_PROVENANCE = 27001L;
    private static final Long CASE_B_PROVENANCE = 27002L;
    /** 收益法那一次测算写出的 CALC 逐步溯源：3 步 → 3 行，按 {@code step_order} 升序 */
    private static final List<Long> INCOME_CALC_STEPS = List.of(40001L, 40002L, 40003L);
    /** 市场比较法那一次测算写出的 CALC 逐步溯源：4 步 → 4 行 */
    private static final List<Long> MARKET_CALC_STEPS = List.of(41001L, 41002L, 41003L, 41004L);
    /**
     * 综合环节自己写出的那一行（{@code writeCombineProvenance}）
     *
     * <p>🔴 它的 {@code source_type} 是 {@code CALC} 而不是 {@code CALC_RESULT} ——
     * 溯源表的来源类型取的是「依据是什么」，综合结论的依据就是各次测算
     */
    private static final Long COMBINE_PROVENANCE = 50001L;

    /**
     * 导出件登记进 {@code infra_file} 之后拿到的行编号，也就是 {@code X-Export-File-Id} 的值
     *
     * <p>🔴 与上面那一批 27xxx / 4xxxx / 50001 刻意不连号：那些是<b>输入侧</b>的夹具
     * （溯源行编号、测算编号），这一个是<b>输出侧</b>的 —— 连号的话读断言时
     * 分不清「这个编号是喂进去的还是登记出来的」
     */
    private static final Long REGISTERED_FILE_ID = 91001L;

    @Mock
    private QlzgCalcResultService calcResultService;
    @Mock
    private QlzgCalculationService calculationService;
    @Mock
    private QlzgParamMapper paramMapper;
    @Mock
    private QlzgProvenanceMapper provenanceMapper;
    /**
     * 🔴 少了这个 {@code @Mock}，{@code @InjectMocks} 就把那个字段留成 null，
     * 而 {@code write()} 里第一个用到它的是 {@code register()} ——
     * 症状是一个 NPE，看着像导出器坏了，实际是测试上下文缺一个协作者
     */
    @Mock
    private FileApi fileApi;

    @InjectMocks
    private QlzgCalcSheetExporter exporter;

    // ==================== D9③：活公式 ====================

    @Test
    @DisplayName("D9③ 之一：不动任何输入，Excel 重算出来的最终评估值等于引擎冻结值")
    void recomputedFinalValueEqualsTheFrozenOne() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);
            Row finalRow = rowNamed(process, "最终评估值");
            assertNotNull(finalRow, "测算过程表上找不到「最终评估值」那一行");
            assertEquals(FINAL_VALUE.doubleValue(),
                    finalRow.getCell(P_COL_FROZEN).getNumericCellValue(), 0.005,
                    "引擎冻结值那一格不是 fixture 里那个数");
            // 🔴 这一句才是 D9③：F 列是【公式】，而且求值之后等于 E 列
            assertEquals(CellType.FORMULA, finalRow.getCell(P_COL_LIVE).getCellType(),
                    "「本表重算」那一格不是公式 —— 那导出的就是 PDF 的 Excel 版");
            assertEquals(FINAL_VALUE.doubleValue(),
                    finalRow.getCell(P_COL_LIVE).getNumericCellValue(), 0.005);
        }
    }

    @Test
    @DisplayName("D9③ 之二：把一个冻结的修正系数从 1.00 改成 1.10，最终评估值跟着变到手算的那个新值")
    void changingAFrozenParamMovesTheFinalValue() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet params = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PARAMS);
            Cell bumped = paramValueCell(params, "adj_location");
            assertNotNull(bumped, "参数依据表上找不到 adj_location 的冻结值格");
            assertEquals(CellType.NUMERIC, bumped.getCellType(),
                    "被引用的那一格必须是数值格，否则改它不会传播");
            bumped.setCellValue(1.10d);
            XSSFFormulaEvaluator.evaluateAllFormulaCells(workbook);

            double recomputed = rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS),
                    "最终评估值").getCell(P_COL_LIVE).getNumericCellValue();
            // 🔴 断言【新值】而不是「与旧值不同」：只断言「变了」的话，
            //    一条把权重算反了的公式（6:4 变成 4:6）也能让它变，测试照样绿
            assertEquals(FINAL_VALUE_AFTER_BUMP.doubleValue(), recomputed, 0.005,
                    "改了一个冻结系数，最终评估值没有变成手算的那一个 —— "
                            + "F 列要么不是真活的，要么引用错了格");
            assertNotEquals(FINAL_VALUE.doubleValue(), recomputed, 0.005);
            // 🔴 而引擎冻结值那一格【不能】跟着变：口径冻结的意义就在于
            //    「报告上那个数不随导出表里的假设改动而改动」
            assertEquals(FINAL_VALUE.doubleValue(),
                    rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS),
                            "最终评估值").getCell(P_COL_FROZEN).getNumericCellValue(), 0.005,
                    "引擎冻结值那一格跟着重算变了 —— 口径冻结白做了");
        }
    }

    @Test
    @DisplayName("收益法那几步【不】写活公式，且备注写明为什么——半条链与假公式都比空着更坏")
    void incomeApproachStepsStayFrozenAndSaySo() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);
            Row noi = rowNamed(process, "净收益");
            assertNotNull(noi, "收益法的「净收益」那一步没写出来");
            assertEquals(CellType.NUMERIC, noi.getCell(P_COL_FROZEN).getCellType());
            // 🔴 不是「空着」而是「空着 + 说明」：一格空白会被读成「这一步没有数」
            assertFalse(isLiveFormula(noi, P_COL_LIVE),
                    "收益法的内部算式被写成了公式 —— 那是把引擎的算术抄进第二种语言，见类注释");
            assertNotNull(noi.getCell(P_COL_NOTE).getStringCellValue());
            assertTrue(noi.getCell(P_COL_NOTE).getStringCellValue().contains("只在引擎里"),
                    "备注没说清「为什么这一格是空的」，读的人会以为导出坏了");
        }
    }

    @Test
    @DisplayName("收益法的结果格【仍然】被综合公式引用：改它，最终评估值跟着变")
    void nonCaseMethodResultIsStillReferencedByTheCombineFormula() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);
            // 🔴 要改的是【块头】那一格的引擎冻结值，不是综合块里那一行的：
            //    综合块里收益法那一行的 F 列写的是「=块头的 E 列」，
            //    改综合行自己的 E 列不会传播到任何公式上，测试会绿得毫无意义
            Row blockHead = rowNamed(process, QlzgValuationMethodEnum.INCOME_APPROACH.getDescription());
            assertNotNull(blockHead, "测算过程表上找不到收益法那一次测算的块头");
            Row incomeLine = combinedLineOf(process, QlzgValuationMethodEnum.INCOME_APPROACH.getCode());
            assertNotNull(incomeLine, "综合块里找不到收益法那一行");
            assertEquals(CellType.FORMULA, incomeLine.getCell(P_COL_LIVE).getCellType());
            assertTrue(incomeLine.getCell(P_COL_LIVE).getCellFormula()
                            .endsWith("$" + (blockHead.getRowNum() + 1)),
                    "综合块里收益法那一行的 F 列没有指回块头："
                            + incomeLine.getCell(P_COL_LIVE).getCellFormula());
            blockHead.getCell(P_COL_FROZEN).setCellValue(9000000d);
            XSSFFormulaEvaluator.evaluateAllFormulaCells(workbook);
            // 0.4 × 9000000 + 0.6 × 1100000 = 4260000
            assertEquals(4260000d,
                    rowNamed(process, "最终评估值").getCell(P_COL_LIVE).getNumericCellValue(),
                    0.005,
                    "改了一次测算的结果，最终评估值没动 —— 「改一个方法的结果，"
                            + "最终值与离散度跟着变」这条对四个方法都要成立");
        }
    }

    @Test
    @DisplayName("RANGE 与 PROFESSIONAL_JUDGMENT 两档 F 列【没有】公式：那两档本来就没有算式")
    void rangeAndJudgmentCarryNoLiveFormula() throws Exception {
        // 🔴 桩打在循环【外面】：STRICT_STUBS 下同一方法同参数打两次桩，
        //    前一次会被判成 unnecessary stubbing 而整条测试变红
        stubHappyPath();
        for (QlzgCombineTypeEnum type : List.of(QlzgCombineTypeEnum.RANGE,
                QlzgCombineTypeEnum.PROFESSIONAL_JUDGMENT)) {
            QlzgCalcResultRespVO result = result();
            result.setCombineType(type.getType());
            try (XSSFWorkbook workbook = open(exporter.build(result))) {
                Row finalRow = rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS),
                        "最终评估值");
                // 🔴 硬凑一个「=E」上去，Excel 里它会显示成公式、改输入却不动，
                //    而读的人已经因为看见这一列有内容而相信它是算出来的
                assertFalse(isLiveFormula(finalRow, P_COL_LIVE), type + " 档不该有活公式");
                assertTrue(finalRow.getCell(P_COL_NOTE).getStringCellValue().contains("没有算式"),
                        type + " 档要写明「这一档没有算式」，而不是留一格空白");
                // ⚠️ 单价那一格仍然要有：那两档没有综合算式，
                //    分子退到 E 列（引擎冻结值），所以「改建筑面积 → 单价跟着变」这条还通。
                //    🔴 取【最后】一个「单价」行 —— 每次测算的块尾也有一行叫「单价」，
                //    而收益法那一块没有建筑面积、本来就不写公式
                assertEquals(CellType.FORMULA,
                        lastRowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS), "单价")
                                .getCell(P_COL_LIVE).getCellType(),
                        type + " 档连单价的活公式都没了");
            }
        }
    }

    // ==================== 三个 sheet 与跨表引用 ====================

    @Test
    @DisplayName("三个 sheet 按【被引用方向】排序，且案例表的修正系数是跨 sheet 引用参数表")
    void threeSheetsInReferenceOrderWithCrossSheetChain() throws Exception {
        stubHappyPath();
        byte[] bytes = exporter.build(result());
        try (XSSFWorkbook workbook = open(bytes)) {
            assertEquals(3, workbook.getNumberOfSheets());
            assertEquals(QlzgCalcSheetExporter.SHEET_PROCESS, workbook.getSheetName(0));
            assertEquals(QlzgCalcSheetExporter.SHEET_CASES, workbook.getSheetName(1));
            assertEquals(QlzgCalcSheetExporter.SHEET_PARAMS, workbook.getSheetName(2));

            Sheet cases = workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES);
            Row first = firstCaseRow(cases);
            for (int i = 0; i < CHAIN_KEYS.size(); i++) {
                Cell chain = first.getCell(C_COL_CHAIN_FIRST + i);
                assertEquals(CellType.FORMULA, chain.getCellType(),
                        "第 " + (i + 1) + " 个修正系数不是公式");
                // 🔴 单引号不能省：漏了的话 POI 写的时候不报错，Excel 打开报「公式有问题」
                assertTrue(chain.getCellFormula().startsWith("'"
                                + QlzgCalcSheetExporter.SHEET_PARAMS + "'!$E$"),
                        "修正系数没有跨 sheet 引用参数依据表的冻结值格：" + chain.getCellFormula());
            }
            assertEquals(CellType.FORMULA, first.getCell(C_COL_CHAIN_PRODUCT).getCellType());
            assertEquals(CellType.FORMULA, first.getCell(C_COL_ADJUSTED).getCellType());
            assertEquals(CellType.FORMULA, first.getCell(C_COL_UNIT_PRICE).getCellType());
            assertEquals(CellType.FORMULA, first.getCell(C_COL_ADOPTED).getCellType());
        }
    }

    @Test
    @DisplayName("标的单价 = AVERAGE(案例表里【真能用】的那几条修正后单价)，一条不多一条不少")
    void unitPriceAverageCoversExactlyTheUsableCases() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);
            Row average = rowNamed(process, "修正后单价算术平均");
            assertNotNull(average, "找不到「标的单价」那一步");
            Cell cell = average.getCell(P_COL_LIVE);
            assertEquals(CellType.FORMULA, cell.getCellType());
            String formula = cell.getCellFormula();
            assertTrue(formula.startsWith("AVERAGE("), formula);
            // 🔴 数【引用了几个格】而不是数逗号：AVERAGE 的参数里不会有嵌套逗号。
            //    按「'案例对比表'!$」数，不按列名数 —— 列名是导出器算出来的，
            //    写死一个字母的话它一改列序这条断言就变成数 0，而 0 ≠ 2 报出来的
            //    消息指不到真正的原因。列是否指对了由
            //    changingAFrozenParamMovesTheFinalValue 那条（改系数 → 值变）兜住
            int refs = formula.split(java.util.regex.Pattern.quote(
                    "'" + QlzgCalcSheetExporter.SHEET_CASES + "'!$"), -1).length - 1;
            assertEquals(2, refs, "平均的不是 fixture 里那两条案例：" + formula);
            // 两条案例的修正后单价都是 1.00 系数下的原单价：10000 与 12000
            assertEquals(11000d, cell.getNumericCellValue(), 0.005);
        }
    }

    @Test
    @DisplayName("五步系数只冻了四个时【整条链】退回冻结值，且这条案例不进 AVERAGE")
    void halfAChainFallsBackInsteadOfWritingHalfALiveFormula() throws Exception {
        // 🔴 这条守卫的是一个很具体的坏形状：四个系数是活的、一个是死的。
        //    评估师改参数会发现「有的动有的不动」，而他没法从表上看出哪一个不动
        //
        // 🔴 夹具先建进局部变量、改完再打桩：mock 每次调用返回的是【同一个】对象，
        //    但那个对象是 when(...) 里现建的 —— 先打桩再取回来改，改的是取回来的那一份，
        //    而导出器 build() 时拿到的是桩里那一份，两者是不是同一个取决于 thenReturn
        //    求值的时机。写死这个顺序就没有歧义了
        QlzgCalculationDetailRespVO market = marketDetail();
        market.getFrozenParams().stream()
                .filter(one -> "adj_equity".equals(one.getParamKey()))
                .forEach(one -> one.setFrozenValueNum(null));
        when(calculationService.getCalculationDetail(CALC_INCOME)).thenReturn(incomeDetail());
        when(calculationService.getCalculationDetail(CALC_MARKET)).thenReturn(market);
        stubLookups();

        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet cases = workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES);
            Row first = firstCaseRow(cases);
            assertNotEquals(CellType.FORMULA, first.getCell(C_COL_ADJUSTED).getCellType(),
                    "半条链还写成了活公式");
            assertTrue(first.getCell(C_COL_NOTE).getStringCellValue().contains("不是活公式"),
                    "退回冻结值时必须在备注里说出来，否则读的人以为导出坏了");
            // 退回冻结值时那一份是引擎算出来的单价，不是空白
            assertEquals(10000d, first.getCell(C_COL_ADJUSTED).getNumericCellValue(), 0.005,
                    "退回的那一格不是引擎冻结的单价");

            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);
            Row average = rowNamed(process, "修正后单价算术平均");
            assertFalse(isLiveFormula(average, P_COL_LIVE),
                    "两条案例都不能用了，AVERAGE 就不该写 —— 一个空参数的 AVERAGE 是 #DIV/0!");
            // 🔴 而它的冻结值照常写着：F 列空、E 列有数，这才是「如实」的形状
            assertEquals(11000d, average.getCell(P_COL_FROZEN).getNumericCellValue(), 0.005);
        }
    }

    @Test
    @DisplayName("离散度的活公式与引擎那三个分支逐条对齐，且算出来等于冻结值")
    void deviationFormulaMirrorsTheEngine() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Row deviation = rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS), "离散度");
            assertNotNull(deviation);
            Cell cell = deviation.getCell(P_COL_LIVE);
            assertEquals(CellType.FORMULA, cell.getCellType());
            String formula = cell.getCellFormula();
            // 🔴 三个分支一个都不能少：全相等时不判 MAX=MIN 会得到 #DIV/0!，
            //    而 E 列好好的 —— 读的人会以为引擎算错了
            assertTrue(formula.contains("MAX(") && formula.contains("MIN("), formula);
            assertTrue(formula.contains("IF(ABS("), "分母为 0 时没有退到 |最大值|：" + formula);
            assertTrue(formula.contains("9999.9999"), "没有封顶：" + formula);
            assertEquals(deviation.getCell(P_COL_FROZEN).getNumericCellValue(),
                    cell.getNumericCellValue(), 0.0001);
        }
    }

    // ==================== 溯源批注与大写 ====================

    @Test
    @DisplayName("值格上有批注，且批注里写着【来源类型 + 来源 ID】——§11.4.4「溯源批注」逐字要求的两要素")
    void valueCellsCarryProvenanceComments() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Row finalRow = rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS),
                    "最终评估值");
            String resultComment = commentOf(finalRow.getCell(P_COL_FROZEN));
            assertTrue(resultComment.contains("来源类型：CALC_RESULT"), resultComment);
            assertTrue(resultComment.contains("qlzg_calc_result #" + RESULT_ID), resultComment);

            Sheet params = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PARAMS);
            String paramComment = commentOf(paramValueCell(params, "adj_location"));
            assertTrue(paramComment.contains("来源类型：PARAM"), paramComment);
            assertTrue(paramComment.contains("来源 ID：qlzg_param_snapshot"), paramComment);
            // 🔴 locator 里那句「四维回退路径」是质询现场「你这个系数哪来的」唯一的回答
            assertTrue(paramComment.contains("溯源定位："), paramComment);
            assertTrue(paramComment.contains("330106"), paramComment);

            Sheet cases = workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES);
            String caseComment = commentOf(firstCaseRow(cases).getCell(C_COL_PRICE));
            assertTrue(caseComment.contains("来源类型：CASE"), caseComment);
            assertTrue(caseComment.contains("qlzg_case #" + CASE_A), caseComment);
            // 🔴 CASE 类的溯源行在终选那一刻就写进库里了
            //    （QlzgCalculationServiceImpl#writeCaseMatches），所以本表把它整行抄过来。
            //    抄不到的时候批注既不能说「尚未留存」（那是假话，而这句话会随一份 30 年档案
            //    一直留着），也不能编一个看起来像出处的字符串 —— 编出来的出处比没有出处更坏：
            //    质询现场按它去翻会翻空，而翻空之后没人再信其余那些批注
            assertTrue(caseComment.contains("溯源编号：qlzg_provenance #" + CASE_A_PROVENANCE),
                    caseComment);
            assertTrue(caseComment.contains("溯源定位：终选记录 qlzg_case_match #7001"), caseComment);
            assertFalse(caseComment.contains("尚未留存"),
                    "CASE 类溯源行已存在，批注却说「尚未留存」——那是一句会进档案的假话：" + caseComment);
            assertFalse(caseComment.contains("不抄录"),
                    "CASE 类溯源行已存在，批注却还说自己不抄录：" + caseComment);
        }
    }

    @Test
    @DisplayName("四类格子逐格抄到【自己那一行】溯源——D8「随机点 10 个数字，内容 100% 来自 qlzg_provenance」")
    void everyValueCellCopiesItsOwnProvenanceRow() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);

            // ① CALC 逐步：第 i 步挂的是清单里第 i 行。
            //    🔴 断言 locator 里那句【步号 + 步骤码】而不是只断言编号：
            //    只断编号的话，「把方法级那一句抄到每一步上」也能过 ——
            //    而那种形状下第 2 步的格子上挂着第 4 步的算式，两格都看着是合法出处
            String average = commentOf(
                    rowNamed(process, "修正后单价算术平均").getCell(P_COL_FROZEN));
            assertTrue(average.contains("来源类型：CALC"), average);
            assertTrue(average.contains("来源 ID：qlzg_calculation #" + CALC_MARKET), average);
            assertTrue(average.contains("溯源编号：qlzg_provenance #41003"), average);
            assertTrue(average.contains("溯源定位：MARKET_COMPARISON 第 3 步（unit_price_average）"),
                    "市场比较法第 3 步的格子上挂的不是它自己那一步的依据：" + average);

            String incomeResult = commentOf(rowNamed(process, "评估值").getCell(P_COL_FROZEN));
            assertTrue(incomeResult.contains("溯源编号：qlzg_provenance #40003"), incomeResult);
            assertTrue(incomeResult.contains("溯源定位：INCOME_APPROACH 第 3 步（result_value）"),
                    "收益法最后一步的格子上挂的不是它自己那一步的依据：" + incomeResult);

            // ② 综合那一行：编号取自 qlzg_calc_result.provenance_ids
            String combined = commentOf(rowNamed(process, "最终评估值").getCell(P_COL_FROZEN));
            assertTrue(combined.contains("来源类型：CALC_RESULT"), combined);
            assertTrue(combined.contains("溯源编号：qlzg_provenance #" + COMBINE_PROVENANCE), combined);
            assertTrue(combined.contains("溯源定位：结果确定：加权综合"), combined);

            // ③ CASE：抄的是【本次测算自己】写下的那一行，两条案例各挂各的
            Sheet cases = workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES);
            Row first = firstCaseRow(cases);
            String firstComment = commentOf(first.getCell(C_COL_PRICE));
            assertTrue(firstComment.contains("溯源编号：qlzg_provenance #" + CASE_A_PROVENANCE),
                    firstComment);
            assertTrue(firstComment.contains("原文快照文件编号：31001"), firstComment);
            assertTrue(firstComment.contains("原文地址：https://www.example.gov.cn/deal/9001"),
                    firstComment);
            String secondComment = commentOf(cases.getRow(first.getRowNum() + 1)
                    .getCell(C_COL_PRICE));
            assertTrue(secondComment.contains("溯源编号：qlzg_provenance #" + CASE_B_PROVENANCE),
                    secondComment);
            // 🔴 两条案例的 locator 只差编号，而【打分与相差天数】两行内容不同：
            //    全局按 caseId 认（而不是限定在本次测算的清单里）时，
            //    同一条案例被两次测算终选就会把 A 方法的依据抄到 B 方法的行上
            assertFalse(secondComment.contains("#" + CASE_A_PROVENANCE),
                    "第二条案例挂的是第一条的溯源行：" + secondComment);
            assertTrue(secondComment.contains("相差 400 天"), secondComment);
        }
    }

    @Test
    @DisplayName("编号清单与步数对不上时【不猜】：那一格如实说两边对不上，而不是随手挑一行挂上去")
    void aMismatchedProvenanceListIsNotGuessedAt() throws Exception {
        when(calculationService.getCalculationDetail(CALC_INCOME)).thenReturn(incomeDetail());
        // 🔴 把市场比较法最后一步的溯源编号从清单里摘掉，模拟「某一步的写入失败被跳过」。
        //    这种形状下若按序号硬对，第 4 步会拿到 null 而【前三步照旧】——
        //    看着无害；但少的是中间那一行时，后面每一条都往前挪一位，
        //    于是第 3 步的格子上挂着第 4 步的依据，两个格子都看着是合法出处，谁也不报错
        QlzgCalculationDetailRespVO market = marketDetail();
        List<Long> truncated = new ArrayList<>(MARKET_CALC_STEPS);
        truncated.remove(1);
        market.getCalculation().setProvenanceIds(provenanceIdsOf(
                List.of(8101L, 8102L, 8103L, 8104L, 8105L),
                List.of(CASE_A_PROVENANCE, CASE_B_PROVENANCE), truncated));
        when(calculationService.getCalculationDetail(CALC_MARKET)).thenReturn(market);
        stubLookups();

        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet process = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS);
            String average = commentOf(
                    rowNamed(process, "修正后单价算术平均").getCell(P_COL_FROZEN));
            assertTrue(average.contains("两边不是一一对应"), average);
            assertFalse(average.contains("溯源编号"),
                    "对不上位却仍然挂了一行溯源上去 —— 那一格上会出现【别的步骤】的依据："
                            + average);
            // 🔴 而【编号】仍然要给：读的人要能自己去库里查那一批，
            //    「不声明对着哪一行」不等于「什么都不说」
            assertTrue(average.contains("qlzg_calculation #" + CALC_MARKET), average);

            // 🔴 收益法那一次没被动过，它的逐步批注必须照旧：
            //    一次测算的清单坏了不该连累另一次
            assertTrue(commentOf(rowNamed(process, "评估值").getCell(P_COL_FROZEN))
                            .contains("溯源编号：qlzg_provenance #40003"),
                    "收益法的逐步批注被市场比较法那次坏清单连累了");
        }
    }

    @Test
    void chineseWordsSitNextToTheNumericFinalValue() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Row finalRow = rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS),
                    "最终评估值");
            // 🔴 同一行：读的人要能一眼把「3,860,000.00」与「叁佰捌拾陆万元整」对上。
            //    分两行放的话，改判之后多出一版综合，两版的大写与数值就可能错位
            assertEquals(CellType.NUMERIC, finalRow.getCell(P_COL_FROZEN).getCellType());
            assertEquals(FINAL_VALUE_IN_WORDS, finalRow.getCell(P_COL_WORDS).getStringCellValue());
        }
    }

    // ==================== 形状与响应纪律 ====================

    @Test
    @DisplayName("三个 sheet 的表头逐字等于本测试假设的列布局——否则上面那些断言全在空转")
    void columnLayoutIsWhatTheFinderAssumes() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Row processHead = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS).getRow(2);
            assertEquals("名称", processHead.getCell(P_COL_NAME).getStringCellValue());
            assertEquals("引擎冻结值", processHead.getCell(P_COL_FROZEN).getStringCellValue());
            assertEquals("本表重算（活公式）", processHead.getCell(P_COL_LIVE).getStringCellValue());
            assertEquals("中文大写金额", processHead.getCell(P_COL_WORDS).getStringCellValue());
            assertEquals("备注", processHead.getCell(P_COL_NOTE).getStringCellValue());

            Row caseHead = workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES).getRow(2);
            assertEquals("成交价（元）", caseHead.getCell(C_COL_PRICE).getStringCellValue());
            assertEquals("还原价（元）", caseHead.getCell(C_COL_RESTORED).getStringCellValue());
            assertEquals("采用的价格（元）", caseHead.getCell(C_COL_ADOPTED).getStringCellValue());
            assertEquals("建筑面积（㎡）", caseHead.getCell(C_COL_AREA).getStringCellValue());
            assertEquals("单价（元/㎡）", caseHead.getCell(C_COL_UNIT_PRICE).getStringCellValue());
            assertEquals("修正系数①", caseHead.getCell(C_COL_CHAIN_FIRST).getStringCellValue());
            assertEquals("修正链连乘积", caseHead.getCell(C_COL_CHAIN_PRODUCT).getStringCellValue());
            assertEquals("修正后单价（元/㎡）", caseHead.getCell(C_COL_ADJUSTED).getStringCellValue());
            assertEquals("备注", caseHead.getCell(C_COL_NOTE).getStringCellValue());

            Row paramHead = workbook.getSheet(QlzgCalcSheetExporter.SHEET_PARAMS).getRow(2);
            assertEquals("参数键", paramHead.getCell(S_COL_KEY).getStringCellValue());
            assertEquals("冻结值（数值）", paramHead.getCell(S_COL_VALUE).getStringCellValue());
        }
    }

    @Test
    @DisplayName("有还原价的那条案例，「采用的价格」取还原价而不是成交价，且原始成交价照样留着")
    void adoptedPricePrefersTheRestoredOne() throws Exception {
        stubHappyPath();
        try (XSSFWorkbook workbook = open(exporter.build(result()))) {
            Sheet cases = workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES);
            Row second = cases.getRow(firstCaseRow(cases).getRowNum() + 1);
            assertEquals(1250000d, second.getCell(C_COL_PRICE).getNumericCellValue(), 0.005,
                    "成交价那一格必须是【原始值】：还原不覆盖成交价，那是 QlzgCaseDO 上的纪律");
            assertEquals(1200000d, second.getCell(C_COL_RESTORED).getNumericCellValue(), 0.005);
            assertEquals(1200000d, second.getCell(C_COL_ADOPTED).getNumericCellValue(), 0.005,
                    "有还原价却采用了成交价");
            assertEquals(12000d, second.getCell(C_COL_UNIT_PRICE).getNumericCellValue(), 0.005);
            assertTrue(commentOf(second.getCell(C_COL_PRICE)).contains("还原价"),
                    "批注没写清这一条用的是哪种价格口径");
        }
    }

    @Test
    @DisplayName("write() 设好响应头、在写响应体【之前】登记，且写出去的是一份打得开、内容对的工作簿")
    void writeSetsHeadersAndWritesAWorkbookThatOpens() throws Exception {
        when(calcResultService.getCalcResultRespVO(RESULT_ID)).thenReturn(result());
        stubDetails();
        stubLookups();

        MockHttpServletResponse response = new MockHttpServletResponse();
        // 🔴 「登记发生在写响应体之前」只能在调用发生的【那一刻】取读数：
        //    InOrder 只能给 mock 排序，而 response 是一个真的 MockHttpServletResponse。
        //    顺序错了的后果是「登记失败时响应已经提交」—— register() 注释里承诺的
        //    「全局异常处理器还能发一段说得清原因的 JSON」就不成立了，
        //    用户拿到的是一份【平台上没有记录】的 xlsx，而且全程 200
        AtomicInteger bodyLengthWhenRegistered = new AtomicInteger(-1);
        when(fileApi.uploadFile(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            bodyLengthWhenRegistered.set(response.getContentAsByteArray().length);
            FileRespDTO stored = new FileRespDTO();
            stored.setId(REGISTERED_FILE_ID);
            stored.setSize((long) ((byte[]) invocation.getArgument(0)).length);
            return stored;
        });

        exporter.write(RESULT_ID, response);

        assertEquals("application/vnd.ms-excel;charset=UTF-8", response.getContentType());
        String disposition = response.getHeader("Content-Disposition");
        assertNotNull(disposition, "没有 Content-Disposition，浏览器不会当附件下载");
        assertTrue(disposition.startsWith("attachment;filename="), disposition);
        // 🔴 文件名必须是 UTF-8 百分号编码：原样发中文的话，
        //    一部分浏览器会把它按本地代码页解，用户拿到一个乱码文件名
        assertTrue(disposition.contains(HttpUtils.encodeUtf8("计算成果表-")), disposition);
        assertFalse(disposition.contains("+"),
                "URLEncoder 把空格编成了 '+'，而 '+' 在文件名里就是字面的加号");

        // 🔴 【不】拿字节长度去比第二次 build() 的结果：POI 把工作簿的生成时刻写进
        //    docProps/core.xml（秒级），两次 build() 落在不同秒时那段 XML 的 deflate
        //    输出就不一样 —— 实测同一份工作簿两次生成差 1 字节（16732 / 16731）。
        //    比长度的断言会时不时地红，而下一个人会去查导出器的算术
        // 🔴 改成把响应体当工作簿打开：只设了头没写字节、或者流写了一半，POI 都会抛
        byte[] bytes = response.getContentAsByteArray();
        assertTrue(bytes.length > 0, "响应体是空的");
        try (XSSFWorkbook workbook = open(bytes)) {
            assertEquals(3, workbook.getNumberOfSheets());
            assertEquals(FINAL_VALUE.doubleValue(),
                    rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS), "最终评估值")
                            .getCell(P_COL_FROZEN).getNumericCellValue(), 0.005,
                    "写进响应的不是那一份成果表");
        }

        assertEquals(0, bodyLengthWhenRegistered.get(),
                "登记不是在写响应体之前发生的（-1 = uploadFile 压根没被调用）");
    }

    @Test
    @DisplayName("D1②-xlsx：登记进 infra_file 的字节与名字，就是客户拿走的那一份")
    void registeredFileIsTheOneTheClientReceived() throws Exception {
        when(calcResultService.getCalcResultRespVO(RESULT_ID)).thenReturn(result());
        stubDetails();
        stubLookups();
        FileRespDTO stored = new FileRespDTO();
        stored.setId(REGISTERED_FILE_ID);
        when(fileApi.uploadFile(any(), any(), any(), any(), any())).thenReturn(stored);

        MockHttpServletResponse response = new MockHttpServletResponse();
        exporter.write(RESULT_ID, response);

        ArgumentCaptor<byte[]> registeredBytes = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<String> registeredName = ArgumentCaptor.forClass(String.class);
        verify(fileApi).uploadFile(registeredBytes.capture(), registeredName.capture(),
                eq(QlzgCalcSheetExporter.DIRECTORY_PREFIX),
                eq(QlzgCalcSheetExporter.XLSX_CONTENT_TYPE),
                eq(FileBizTypeEnum.QLZG_REPORT.getBizType()));

        // ⚠️ 本用例与上一个用例的那条顺序断言都做过变异验证，不是恒真断言：
        //    把 uploadFile 的第一个入参换成 new byte[0] → 下面这条红
        //    （array lengths differ, expected: <17494> but was: <0>）；
        //    把 register() 挪到 response.getOutputStream().write(bytes) 之后 → 上一个用例红
        //    （expected: <0> but was: <17494>）
        // 🔴 这一条才是 D1② 的实质：uploadFile 内部是 DigestUtil.sha256Hex(content)，
        //    所以库里那条 sha256 描述的正是【交给它的那份字节】。
        //    只有这份字节与响应体逐字节相同，「平台记录」才等于「客户拿走的那一份」；
        //    差一个字节，摘要照样写进库里、照样看起来可信，而它对不上任何人的文件 ——
        //    这恰好是缺口④修复前那个状态的更坏版本（那时候是压根没有记录）
        assertArrayEquals(response.getContentAsByteArray(), registeredBytes.getValue(),
                "登记进 infra_file 的字节与写进响应体的不是同一份，那条 sha256 描述的不是客户拿走的东西");
        // 🔴 库里的名字与浏览器存下来的名字必须是同一个：buildFilename 带 yyyyMMdd-HHmm，
        //    算两次的话跨分钟那一次导出两边差一分钟，而人工核对 D1② 正是靠名字把两边对上
        assertTrue(response.getHeader("Content-Disposition").contains(
                        HttpUtils.encodeUtf8(registeredName.getValue()).replace("+", "%20")),
                "Content-Disposition 里的文件名与登记进 infra_file 的名字不是同一个："
                        + registeredName.getValue());
        assertEquals(String.valueOf(REGISTERED_FILE_ID), response.getHeader("X-Export-File-Id"),
                "响应头没把「这一份在平台上的记录是哪一行」交出去，验收只能按时间戳去 infra_file 里猜");
        // 🔴 这两个值都【刻意】与别处不一致，各钉一条，免得下一个人顺手「统一」掉：
        //    目录不与成稿 docx 的 qlzg/report 混（那一支被 word_file_id 指着、会被档案保留期锁住，
        //    成果表没有任何指针）；type 不用响应头上那个 vnd.ms-excel（库里那一列是证据，要准确）
        assertEquals("qlzg/calc-sheet", QlzgCalcSheetExporter.DIRECTORY_PREFIX);
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                QlzgCalcSheetExporter.XLSX_CONTENT_TYPE);
    }

    // ==================== 夹具 ====================

    private void stubHappyPath() {
        stubDetails();
        stubLookups();
    }

    private void stubDetails() {
        when(calculationService.getCalculationDetail(CALC_INCOME)).thenReturn(incomeDetail());
        when(calculationService.getCalculationDetail(CALC_MARKET)).thenReturn(marketDetail());
    }

    private void stubLookups() {
        when(paramMapper.selectList(ArgumentMatchers.<SFunction<QlzgParamDO, ?>>any(),
                anyCollection())).thenReturn(paramRows());
        when(provenanceMapper.selectList(ArgumentMatchers.<SFunction<QlzgProvenanceDO, ?>>any(),
                anyCollection())).thenReturn(provenanceRows());
    }

    /**
     * 结果确定行：收益法 0.4 + 市场比较法 0.6，加权综合
     *
     * <p>🔴 收益法刻意排在<b>第一位</b>：它不冻建筑面积（算的是收益不是面积），
     * 所以「综合单价的分母取哪一次测算的面积」这件事必须写成
     * 「第一个<b>冻了</b>建筑面积的那一次」而不是「第一个参与者」。
     * 收益法排第二的话，那条逻辑写错也测不出来
     */
    private QlzgCalcResultRespVO result() {
        QlzgCalcResultRespVO result = new QlzgCalcResultRespVO();
        result.setId(RESULT_ID);
        result.setSubjectId(SUBJECT_ID);
        result.setSubjectName("某路 1 号某室");
        result.setCalculationIds(List.of(CALC_INCOME, CALC_MARKET));
        result.setCombineType(QlzgCombineTypeEnum.WEIGHTED.getType());
        result.setCombineTypeDescription(QlzgCombineTypeEnum.WEIGHTED.getDescription());
        result.setWeights(weights());
        result.setFinalValue(FINAL_VALUE);
        result.setFinalUnitPrice(FINAL_UNIT_PRICE);
        result.setUnitPriceBasis("建筑面积");
        result.setUnitPriceReason("最终评估值 / 冻结口径里的建筑面积");
        result.setFinalValueInWords(FINAL_VALUE_IN_WORDS);
        result.setValueType("市场价值");
        result.setDeterminationReason("本标的所在片区近半年成交活跃、可比案例充足，"
                + "故以市场比较法为主、收益法为辅加权综合。");
        result.setDeviationRate(new BigDecimal("6.2727"));
        // 🔴 综合环节自己那一批：恒为 1 行（preview 的结果没落库，那时是 null）。
        //    导出器靠它把「最终评估值」那一格的批注接到真实的那一行溯源上
        result.setProvenanceIds(List.of(COMBINE_PROVENANCE));
        result.setParticipants(List.of(
                participant(CALC_INCOME, QlzgValuationMethodEnum.INCOME_APPROACH,
                        INCOME_RESULT, "0.40"),
                participant(CALC_MARKET, QlzgValuationMethodEnum.MARKET_COMPARISON,
                        MARKET_RESULT, "0.60")));
        return result;
    }

    /**
     * {@code weights} 那一列的形状照 VO 的注释写：键是<b>测算编号的字符串形式</b>
     *
     * <p>⚠️ 导出器<b>不读</b>它（权重取自 {@code participants[].weight}，那才是数组、不被
     * MySQL 的 json 列按键长重排）。这里照样填上，是为了让夹具与库里那一行长得一样 ——
     * 哪天导出器改成读它，这个夹具不用重建
     */
    private Map<String, Object> weights() {
        Map<String, Object> weights = new LinkedHashMap<>();
        weights.put(String.valueOf(CALC_INCOME), weight("0.40"));
        weights.put(String.valueOf(CALC_MARKET), weight("0.60"));
        return weights;
    }

    private Map<String, Object> weight(String value) {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("weight", new BigDecimal(value));
        one.put("reason", "市场比较法取 0.60：本片区可比案例充足；收益法取 0.40。");
        return one;
    }

    private QlzgCalcResultRespVO.Participant participant(Long calculationId,
                                                         QlzgValuationMethodEnum method,
                                                         BigDecimal resultValue, String weight) {
        QlzgCalcResultRespVO.Participant one = new QlzgCalcResultRespVO.Participant();
        one.setCalculationId(calculationId);
        one.setMethodCode(method.getCode());
        one.setMethodName(method.getDescription());
        one.setResultValue(resultValue);
        one.setWeight(new BigDecimal(weight));
        one.setWeightReason("市场比较法取 0.60：本片区可比案例充足；收益法取 0.40。");
        return one;
    }

    /** 收益法：不冻建筑面积，三步都认不出来 → F 列一律空 */
    private QlzgCalculationDetailRespVO incomeDetail() {
        QlzgCalculationDetailRespVO detail = new QlzgCalculationDetailRespVO();
        detail.setCalculation(calculation(CALC_INCOME,
                QlzgValuationMethodEnum.INCOME_APPROACH, snapshotWithoutArea(), null,
                provenanceIdsOf(List.of(8001L), List.of(), INCOME_CALC_STEPS)));
        detail.setResultValue(INCOME_RESULT);
        detail.setFormulaText("净收益 400000 ÷ 报酬率 0.05 = 8000000");
        detail.setFingerprint("a1b2c3d4");
        detail.setFrozenParams(List.of(snapshot(8001L, 601L, "capitalization_rate", "0.05")));
        detail.setSteps(List.of(
                step(1, "effective_gross_income", "有效毛收入", "500000 × 0.95 = 475000", "475000"),
                step(2, "net_operating_income", "净收益", "475000 − 75000 = 400000", "400000"),
                step(3, "result_value", "评估值", "400000 ÷ 0.05 = 8000000", "8000000")));
        detail.setDisclosures(disclosures());
        return detail;
    }

    /** 市场比较法：冻建筑面积与两条案例，五步系数全冻成 1.00 → 整条链都是活的 */
    private QlzgCalculationDetailRespVO marketDetail() {
        QlzgCalculationDetailRespVO detail = new QlzgCalculationDetailRespVO();
        detail.setCalculation(calculation(CALC_MARKET,
                QlzgValuationMethodEnum.MARKET_COMPARISON, snapshotWithCases(), null,
                provenanceIdsOf(List.of(8101L, 8102L, 8103L, 8104L, 8105L),
                        List.of(CASE_A_PROVENANCE, CASE_B_PROVENANCE), MARKET_CALC_STEPS)));
        detail.setResultValue(MARKET_RESULT);
        detail.setFormulaText("两条案例修正后单价算术平均 11000 × 建筑面积 100 = 1100000");
        detail.setFingerprint("e5f6a7b8");
        List<QlzgParamSnapshotRespVO> frozen = new ArrayList<>();
        frozen.add(snapshot(8101L, 611L, "adj_transaction", "1.00"));
        frozen.add(snapshot(8102L, 612L, "adj_market_time", "1.00"));
        frozen.add(snapshot(8103L, 613L, "adj_location", "1.00"));
        frozen.add(snapshot(8104L, 614L, "adj_physical", "1.00"));
        frozen.add(snapshot(8105L, 615L, "adj_equity", "1.00"));
        detail.setFrozenParams(frozen);
        detail.setSteps(List.of(
                step(1, "case_" + CASE_A, "案例 " + CASE_A, "10000 × 1.00 = 10000", "10000"),
                step(2, "case_" + CASE_B, "案例 " + CASE_B, "12000 × 1.00 = 12000", "12000"),
                step(3, "unit_price_average", "修正后单价算术平均",
                        "(10000 + 12000) / 2 = 11000", "11000"),
                step(4, "result_value", "评估值", "11000 × 100 = 1100000", "1100000")));
        detail.setCaseMatches(List.of(caseMatch(7001L, CASE_A, "甲小区 甲路 1 号", null),
                caseMatch(7002L, CASE_B, "乙小区 乙路 2 号", "含车位，已剔除车位价值")));
        detail.setDisclosures(disclosures());
        return detail;
    }

    private Map<String, Object> disclosures() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("unit_price_basis", "建筑面积");
        return map;
    }

    private QlzgCalculationDetailRespVO.CaseMatch caseMatch(Long id, Long caseId, String summary,
                                                            String restoreReason) {
        QlzgCalculationDetailRespVO.CaseMatch one = new QlzgCalculationDetailRespVO.CaseMatch();
        one.setId(id);
        one.setCaseId(caseId);
        one.setCaseSummary(summary);
        one.setTransactionDate(LocalDate.of(2026, 9, 1));
        one.setRestoreReason(restoreReason);
        one.setSelected(1);
        return one;
    }

    private QlzgCalculationRespVO calculation(Long id, QlzgValuationMethodEnum method,
                                              Map<String, Object> inputSnapshot, BigDecimal unit,
                                              List<Long> provenanceIds) {
        QlzgCalculationRespVO one = new QlzgCalculationRespVO();
        one.setId(id);
        one.setSubjectId(SUBJECT_ID);
        one.setMethodCode(method.getCode());
        one.setMethodName(method.getDescription());
        one.setEngineVersion("1.0.0");
        one.setInputSnapshot(inputSnapshot);
        one.setUnitPrice(unit);
        one.setProvenanceIds(provenanceIds);
        return one;
    }

    /**
     * 一次测算的 {@code provenance_ids}，形状照 {@code runCalculation} 里那三段 {@code addAll}
     * 的顺序：PARAM 冻结 → CASE 终选 → CALC 逐步
     *
     * <p>🔴 PARAM 与 CASE 那两类<b>必须</b>一起填进来，尽管步骤格的批注只取过滤后的 CALC：
     * 清单里只有 CALC 的话，「按 {@code source_type} 过滤」那一步在本测试里就是恒真的空转 ——
     * 把过滤条件写反（拿 CASE 当 CALC）也不会红
     *
     * @param snapshotIds PARAM 那一批的<b>快照编号</b>（溯源编号见 {@link #PARAM_PROVENANCE_BASE}）
     */
    private static List<Long> provenanceIdsOf(List<Long> snapshotIds, List<Long> caseProvenanceIds,
                                              List<Long> calcStepIds) {
        List<Long> ids = new ArrayList<>(snapshotIds.size() + caseProvenanceIds.size()
                + calcStepIds.size());
        for (Long snapshotId : snapshotIds) {
            ids.add(PARAM_PROVENANCE_BASE + snapshotId);
        }
        ids.addAll(caseProvenanceIds);
        ids.addAll(calcStepIds);
        return ids;
    }

    /** 收益法的输入快照：🔴 刻意【没有】subject_attrs，见 {@link #result()} 的注释 */
    private Map<String, Object> snapshotWithoutArea() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put(IN_KEY_BASE_DATE, "2026-10-01");
        return snapshot;
    }

    private Map<String, Object> snapshotWithCases() {
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("building_area", new BigDecimal("100"));
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put(IN_KEY_BASE_DATE, "2026-10-01");
        snapshot.put(IN_KEY_SUBJECT_ATTRS, attrs);
        List<Object> caseSet = new ArrayList<>();
        // 案例 A：没有还原价 → 采用成交价 1000000，单价 10000
        caseSet.add(frozenCase(CASE_A, "1000000", null, "100", "10000", "90", 30L));
        // 案例 B：有还原价 1200000（成交价 1250000 含车位）→ 采用还原价，单价 12000
        caseSet.add(frozenCase(CASE_B, "1250000", "1200000", "100", "12000", "85", 400L));
        snapshot.put(IN_KEY_CASE_SET, caseSet);
        return snapshot;
    }

    private Map<String, Object> frozenCase(Long caseId, String price, String restored, String area,
                                           String unitPrice, String score, Long dayDiff) {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put(CASE_KEY_CASE_ID, caseId);
        one.put(CASE_KEY_TRANSACTION_PRICE, new BigDecimal(price));
        if (restored != null) {
            one.put(CASE_KEY_REAL_PRICE_RESTORED, new BigDecimal(restored));
        }
        one.put(CASE_KEY_BUILDING_AREA, new BigDecimal(area));
        one.put(CASE_KEY_UNIT_PRICE, new BigDecimal(unitPrice));
        one.put(CASE_KEY_SCORE, new BigDecimal(score));
        one.put(CASE_KEY_DEAL_DATE_DIFF_DAYS, dayDiff);
        return one;
    }

    private QlzgCalculationDetailRespVO.Step step(int order, String code, String label,
                                                  String formulaText, String output) {
        QlzgCalculationDetailRespVO.Step one = new QlzgCalculationDetailRespVO.Step();
        one.setStepOrder(order);
        one.setCode(code);
        one.setLabel(label);
        one.setFormulaText(formulaText);
        one.setOutput(new BigDecimal(output));
        return one;
    }

    private QlzgParamSnapshotRespVO snapshot(Long id, Long paramId, String key, String value) {
        QlzgParamSnapshotRespVO one = new QlzgParamSnapshotRespVO();
        one.setId(id);
        one.setParamId(paramId);
        one.setParamKey(key);
        one.setFrozenValueNum(new BigDecimal(value));
        one.setSourceType("PARAM_LIBRARY");
        one.setSourceTypeDescription("参数库");
        one.setBasis("某市人民政府 2026 年第 3 号公告");
        one.setProvenanceId(PARAM_PROVENANCE_BASE + id);
        one.setChangeCount(0);
        return one;
    }

    private List<QlzgParamDO> paramRows() {
        List<QlzgParamDO> rows = new ArrayList<>();
        rows.add(param(601L, "报酬率", "%"));
        rows.add(param(611L, "交易情况修正", "系数"));
        rows.add(param(612L, "市场状况修正", "系数"));
        rows.add(param(613L, "区位因素修正", "系数"));
        rows.add(param(614L, "实物状况修正", "系数"));
        rows.add(param(615L, "权益状况修正", "系数"));
        return rows;
    }

    private QlzgParamDO param(Long id, String name, String unit) {
        QlzgParamDO one = new QlzgParamDO();
        one.setId(id);
        one.setParamName(name);
        one.setUnit(unit);
        return one;
    }

    private List<QlzgProvenanceDO> provenanceRows() {
        QlzgCalculationDetailRespVO income = incomeDetail();
        QlzgCalculationDetailRespVO market = marketDetail();
        List<QlzgProvenanceDO> rows = new ArrayList<>();

        // ---------- PARAM：冻结口径时逐参数一行（QlzgParamSnapshotServiceImpl） ----------
        List<QlzgParamSnapshotRespVO> frozen = new ArrayList<>(income.getFrozenParams());
        frozen.addAll(market.getFrozenParams());
        for (QlzgParamSnapshotRespVO snapshot : frozen) {
            QlzgProvenanceDO one = new QlzgProvenanceDO();
            one.setId(snapshot.getProvenanceId());
            one.setSourceType(QlzgProvenanceSourceTypeEnum.PARAM.getType());
            // 🔴 source_id 是【参数库那一行】而不是快照行，理由写在那个写入点上
            one.setSourceId(snapshot.getParamId());
            // 🔴 locator 里那句四维回退路径是批注里最有价值的一行，
            //    断言里按「330106」认它，见 valueCellsCarryProvenanceComments
            one.setLocator("按辖区回退：330106 → 330100 命中");
            one.setSnapshotText("第三号公告附表二第 7 行");
            one.setSnapshotFileId(31000L + snapshot.getId());
            one.setOriginUrl("https://www.example.gov.cn/notice/3");
            rows.add(one);
        }

        // ---------- CASE：终选那一刻逐条一行（writeCaseMatches） ----------
        // 🔴 两条案例的 locator 只差编号，snapshotText 也刻意不同：
        //    「同一条案例被两次测算终选时库里就是两行」那件事，
        //    只有在两行内容真的不一样时才测得出来
        rows.add(provenance(CASE_A_PROVENANCE, QlzgProvenanceSourceTypeEnum.CASE, CASE_A,
                "终选记录 qlzg_case_match #7001",
                "甲小区 甲路 1 号\n成交价 1000000\n建筑面积 100\n单价 10000\n打分 90\n相差 30 天",
                31001L, "https://www.example.gov.cn/deal/9001"));
        rows.add(provenance(CASE_B_PROVENANCE, QlzgProvenanceSourceTypeEnum.CASE, CASE_B,
                "终选记录 qlzg_case_match #7002",
                "乙小区 乙路 2 号\n成交价 1250000\n还原价 1200000\n建筑面积 100\n单价 12000\n打分 85\n相差 400 天",
                31002L, "https://www.example.gov.cn/deal/9002"));

        // ---------- CALC 逐步：算完每一步一行（writeCalcStepProvenance） ----------
        rows.addAll(calcStepRows(CALC_INCOME, QlzgValuationMethodEnum.INCOME_APPROACH,
                INCOME_CALC_STEPS, income.getSteps()));
        rows.addAll(calcStepRows(CALC_MARKET, QlzgValuationMethodEnum.MARKET_COMPARISON,
                MARKET_CALC_STEPS, market.getSteps()));

        // ---------- 综合那一行：结果确定时写入（writeCombineProvenance） ----------
        // 🔴 source_type 是 CALC 不是 CALC_RESULT，见 COMBINE_PROVENANCE 的注释
        rows.add(provenance(COMBINE_PROVENANCE, QlzgProvenanceSourceTypeEnum.CALC, RESULT_ID,
                "结果确定：加权综合",
                "加权综合：收益法 8000000 × 0.40 + 市场比较法 1100000 × 0.60 = 3860000",
                null, null));
        return rows;
    }

    /**
     * CALC 逐步那一批：一步一行，形状照 {@code writeCalcStepProvenance}
     *
     * <p>🔴 {@code locator} 与 {@code snapshotText} 都从 step 里<b>现取</b>，不在这里另抄一份文字：
     * 另抄一份的话，改了夹具里的步骤标签却忘了改这里，批注就会与它声称的那一步对不上 ——
     * 那正是 {@code stepProvenance} 的长度守卫要防的错位，只是这次错在文字上，守卫看不见
     */
    private static List<QlzgProvenanceDO> calcStepRows(Long calculationId,
                                                       QlzgValuationMethodEnum method,
                                                       List<Long> ids,
                                                       List<QlzgCalculationDetailRespVO.Step> steps) {
        // 🔴 号段清单与步数必须相等：夹具自己就少给一行的话，
        //    每一条用例都在测「对不上位」那个分支，而它由
        //    aMismatchedProvenanceListIsNotGuessedAt 专门测
        assertEquals(ids.size(), steps.size(), "夹具坏了：CALC 溯源编号数与步数不一致");
        List<QlzgProvenanceDO> rows = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            QlzgCalculationDetailRespVO.Step step = steps.get(i);
            QlzgProvenanceDO one = provenance(ids.get(i), QlzgProvenanceSourceTypeEnum.CALC,
                    calculationId,
                    method.getCode() + " 第 " + step.getStepOrder() + " 步（" + step.getCode() + "）",
                    step.getLabel() + "\n" + step.getFormulaText(), null, null);
            // 🔴 CALC 类下 formula_text 必填：一个数字来自测算，
            //    就必须能看出它是【怎么】算出来的（计算成果表要能脱离平台被读懂）
            one.setFormulaText(step.getFormulaText());
            rows.add(one);
        }
        return rows;
    }

    private static QlzgProvenanceDO provenance(Long id, QlzgProvenanceSourceTypeEnum sourceType,
                                               Long sourceId, String locator, String snapshotText,
                                               Long snapshotFileId, String originUrl) {
        QlzgProvenanceDO one = new QlzgProvenanceDO();
        one.setId(id);
        one.setSourceType(sourceType.getType());
        one.setSourceId(sourceId);
        one.setLocator(locator);
        one.setSnapshotText(snapshotText);
        one.setSnapshotFileId(snapshotFileId);
        one.setOriginUrl(originUrl);
        return one;
    }

    // ==================== 读回字节的小工具 ====================

    private static XSSFWorkbook open(byte[] bytes) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(bytes));
    }

    /**
     * 按「名称」列找一行
     *
     * <p>🔴 刻意不按行号找：行号是导出器算出来的，写死在这里的话
     * 加一个披露项就会让后面每一条断言错位，而错位的表现是「断言到了别的行」，
     * 报出来的消息完全指不到真正的原因
     */
    private static Row rowNamed(Sheet sheet, String name) {
        for (Row row : sheet) {
            Cell cell = row.getCell(P_COL_NAME);
            if (cell != null && cell.getCellType() == CellType.STRING
                    && name.equals(cell.getStringCellValue())) {
                return row;
            }
        }
        return null;
    }

    /**
     * 按「名称」列找<b>最后</b>一行
     *
     * <p>⚠️ 与 {@link #rowNamed} 的区别只在「第一个 / 最后一个」，而它<b>不是</b>可有可无的：
     * 「单价」「建筑面积（冻结口径）」这两个名字每次测算的块尾各有一行、综合块还有一行，
     * 取错了就断言到别的块上去 —— 而收益法那一块<b>本来就没有</b>建筑面积，
     * 于是「找错行」的表现是「断言到一格恒空的单元格」，报出来的消息指不到真正的原因
     */
    private static Row lastRowNamed(Sheet sheet, String name) {
        Row found = null;
        for (Row row : sheet) {
            Cell cell = row.getCell(P_COL_NAME);
            if (cell != null && cell.getCellType() == CellType.STRING
                    && name.equals(cell.getStringCellValue())) {
                found = row;
            }
        }
        assertNotNull(found, "测算过程表上找不到「" + name + "」那一行");
        return found;
    }

    /**
     * 「本表重算」那一格是不是活公式
     *
     * <p>🔴 格子可能<b>压根不存在</b>，而不只是「存在但空白」：写不出活公式时导出器
     * 根本不调 {@code createCell}，于是 {@code row.getCell(…)} 返回 {@code null}。
     * 直接 {@code getCellType()} 会 NPE，而 {@code assertNotEquals(FORMULA, null)} 也 NPE。
     * 「没有格子」与「有一个空白格」在 Excel 里长得一样（都不是蓝底），
     * 所以这两者在本测试里算同一件事
     */
    private static boolean isLiveFormula(Row row, int column) {
        Cell cell = row.getCell(column);
        return cell != null && cell.getCellType() == CellType.FORMULA;
    }

    /** 综合块里某个方法码那一行：判据是「方法码列 + 该行不是块头」 */
    private static Row combinedLineOf(Sheet sheet, String methodCode) {
        Row candidate = null;
        for (Row row : sheet) {
            Cell code = row.getCell(1);
            if (code != null && code.getCellType() == CellType.STRING
                    && methodCode.equals(code.getStringCellValue())) {
                // 🔴 取【最后】一个：块头那一行的方法码列也是这个方法码，
                //    而综合块在块的后面
                candidate = row;
            }
        }
        return candidate;
    }

    /** 案例对比表的第一条案例行（表头占 0..2 行） */
    private static Row firstCaseRow(Sheet sheet) {
        Row row = sheet.getRow(3);
        assertNotNull(row, "案例对比表上一条案例都没有 —— 夹具坏了");
        return row;
    }

    private static Cell paramValueCell(Sheet sheet, String paramKey) {
        for (Row row : sheet) {
            Cell key = row.getCell(S_COL_KEY);
            if (key != null && key.getCellType() == CellType.STRING
                    && paramKey.equals(key.getStringCellValue())) {
                return row.getCell(S_COL_VALUE);
            }
        }
        return null;
    }

    private static String commentOf(Cell cell) {
        assertNotNull(cell, "要读批注的那一格不存在");
        Comment comment = cell.getCellComment();
        assertNotNull(comment, "那一格上没有批注 —— V5:4360 逐字要求单元格级溯源");
        return comment.getString().getString();
    }

    /** 顺手钉住「导出器不会把 null 的参与者清单炸掉」：PENDING 的结果确定行还没有参与者 */
    @Test
    @DisplayName("参与者清单为空时仍然出一份成形的工作簿，而不是抛 NPE")
    void emptyParticipantsStillProduceAWorkbook() throws Exception {
        QlzgCalcResultRespVO result = result();
        result.setParticipants(List.of());
        try (XSSFWorkbook workbook = open(exporter.build(result))) {
            assertEquals(3, workbook.getNumberOfSheets());
            Row finalRow = rowNamed(workbook.getSheet(QlzgCalcSheetExporter.SHEET_PROCESS),
                    "最终评估值");
            // 🔴 不是「表空了」而是「表成形、只是没有算式」：
            //    一份连行都没有的工作簿会被读成导出坏了
            assertNotNull(finalRow, "参与者为空时连「最终评估值」那一行都没了");
            assertFalse(isLiveFormula(finalRow, P_COL_LIVE), "没有参与者就不该有综合公式");
            assertNull(workbook.getSheet(QlzgCalcSheetExporter.SHEET_CASES).getRow(3),
                    "参与者为空却写出了案例行");
        }
    }

}
