package cn.enlev.ainb.module.qlzg.framework.excel;

import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.provenance.QlzgProvenanceMapper;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.enums.QlzgCombineTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationServiceImpl;
import cn.enlev.ainb.module.qlzg.util.QlzgMoneyWords;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

/**
 * 计算成果表（§11.4.4）—— 三类交付物里唯一<b>可继续编辑</b>的那一份
 *
 * <h3>🔴 三个 sheet，且 sheet 之间用真公式引用</h3>
 * 规范点名的是「测算过程表 + 案例对比表 + 参数依据表」与 {@code =案例表!C5} 这个形状
 * （§11.4.4「多 sheet」那一条）。本类的引用方向是<b>单向</b>的：
 * <pre>
 *   参数依据表（冻结口径，输入）
 *        ↑ 引用
 *   案例对比表（单价、五步修正系数、修正后单价）
 *        ↑ 引用
 *   测算过程表（标的单价 = AVERAGE(案例对比表!…)、评估值、综合、最终评估值）
 * </pre>
 * 反过来（参数依据表去引用测算过程表）会造出循环引用，Excel 打开就报
 * 「公式引用了自身」，而 POI 写的时候<b>不报错</b>。
 *
 * <h3>🔴 「引擎冻结值」与「本表重算」是<b>两列</b>，这个冗余是刻意的</h3>
 * E 列是引擎按 {@code BigDecimal} + 固定精度算出来、<b>进报告</b>的那一份；
 * F 列是本表的活公式，改上面任何一个输入格它都跟着变（验收 D9③）。
 * 只留 F 的话，口径冻结（§11.3）就白做了 —— 评估师改一个数、
 * 导出的表与库里 {@code fingerprint} 指着的那次测算从此对不上，
 * 而两处都不报错；只留 E 的话 D9③ 不成立，评估师拿到的是 PDF 截图的 Excel 版。
 *
 * <p>⚠️ 两列<b>可能差最后一分</b>：Excel 的公式是 IEEE-754 双精度，
 * 引擎是 {@code BigDecimal} + {@code HALF_UP}。差的时候<b>以 E 列为准</b>，
 * 这句话写在表头下面那一行说明里，不指望读的人自己想到。
 *
 * <h3>🔴 F 列<b>不</b>覆盖四个方法各自的内部算式，这是一条边界不是遗漏</h3>
 * 覆盖到的：案例单价（{@code =采用的价格/建筑面积}）、五步修正系数
 * （{@code =参数依据表!…}，跨 sheet）、修正链连乘积、修正后单价、
 * 标的单价（{@code =AVERAGE(案例对比表!…)}，跨 sheet）、评估值（{@code =标的单价×建筑面积}）、
 * 综合的最终评估值与离散度、单价。
 * 没覆盖的：收益法 / 成本法 / 假设开发法<b>各自内部</b>那几步。
 *
 * <p>理由：那三个方法的内部算式只存在于 {@code IncomeApproachMethod} /
 * {@code CostMethod} / {@code HypotheticalDevelopmentMethod} 里，
 * 引擎给出的 {@code steps[].formula_text} 是<b>给人读的散文</b>
 * （「12345.68 × 1.02 = 12592.59」这种），不是可解析的表达式。
 * 要在 Excel 里重抄一遍就等于把同一套算式写进第二种语言，
 * 而两份算式漂开的表现是「导出表算出来的数与报告上的数不一样」—— 两边都不报错。
 * 市场比较法之所以能覆盖，是因为它的每一步<b>本来就是</b>案例表与参数表上的
 * 定义式运算（单价 = 价 / 面积、修正 = 连乘、标的单价 = 算术平均），
 * 抄过来的不是算式而是{@code RatioCalculator} / {@code AdjustmentChain} 的定义，
 * 而那两处定义在 Excel 里只有一种写法。
 *
 * <p>🔴 这三个方法的<b>结果格仍然被综合公式引用</b>，所以
 * 「改一个方法的结果，最终评估值与离散度跟着变」对四个方法都成立。
 *
 * <h3>🔴 批注内容取自 {@code qlzg_provenance}，不是 LLM 生成的</h3>
 * §11.4.4「溯源批注」那一条逐字要求「来源类型 + 来源 ID + 原文页码/URL」。
 * 四类<b>都整行抄录</b>，每类各自的对格办法：
 * <ul>
 *   <li><b>PARAM</b>（参数依据表的取值格）—— {@code QlzgParamSnapshotServiceImpl} 冻结口径时
 *       逐参数写一条，编号挂在 {@code qlzg_param_snapshot.provenance_id} 上，天然一一对格；</li>
 *   <li><b>CASE</b>（案例对比表的成交价格）—— {@code QlzgCalculationServiceImpl#writeCaseMatches}
 *       给每条<b>终选</b>案例写一行，在<b>该次测算自己的</b>编号清单里按
 *       {@code source_id}（就是 caseId）认。🔴 必须限定在「该次测算」之内：
 *       同一条案例可以同时被两次测算终选，两次各写一行、内容还不一样
 *       （打分与「成交日相差天数」都是按那次测算算的），
 *       全局按 caseId 认就会把 A 方法的依据抄到 B 方法的行上，而两行都看着是合法出处；</li>
 *   <li><b>CALC 逐步</b>（测算过程表的每一步）—— {@code writeCalcStepProvenance} 一步一行，
 *       与 {@code detail.steps} <b>按序号对齐</b>：写入方的 {@code @return} 承诺了
 *       「按 step_order 升序」，而它遍历的与 {@code toSteps} 读的是<b>同一个数组</b>。
 *       🔴 仍以「两边长度相等」为守卫，不等就退化成只列编号与溯源定位、
 *       <b>不做逐格声明</b> —— 宁可少说一句，也不能把第 3 步的依据抄到第 4 步上；</li>
 *   <li><b>综合</b>（测算过程表的最终评估值格）——
 *       {@code QlzgCalcResultServiceImpl#writeCombineProvenance} 一行，
 *       编号在 {@code qlzg_calc_result.provenance_ids} 上。⚠️ 它的 {@code source_type}
 *       是 <b>CALC 不是 CALC_RESULT</b>：溯源表的来源类型取的是「依据是什么」，
 *       而综合结论的依据就是各次测算。</li>
 * </ul>
 *
 * <p>🔴 「哪一格对哪一行」的映射<b>不需要新表新列</b>，两份 {@code provenance_ids}
 * 清单已经把它定死了。但 {@code source_type=CALC} 下<b>有两种 {@code source_id}</b>
 * （逐步行的是 {@code calculationId}、综合行的是 {@code calcResultId}），
 * 两张表的编号空间独立、数值<b>可以撞</b> ——
 * 所以绝不能只按 {@code (CALC, 编号)} 反查，必须走各自那一份清单。
 *
 * <p>🔴 抄不到行时一律<b>如实说没有</b>，且要说清是<b>这一条</b>没有对应的行：
 * 既不说「尚未留存」（行就在库里时那是假话，而它会随一份 30 年档案一直留着），
 * 也<b>绝不</b>编一个看起来像出处的字符串 —— 编出来的出处比没有出处更坏，
 * 质询现场按它去翻会翻空，而翻空之后没人再信其余那些批注。
 *
 * <p>🔴 也<b>不要</b>把「该去哪儿找」写成某一屏界面：溯源弹层按<b>报告字段</b>查
 * （{@code getListByField}），而计算成果表的格子不是报告字段，
 * 指过去的入口在这一格上打不开；按报告查那个接口至今没有前端消费者。
 * <b>指一个打不开的入口与说「没留存」是同一种坏</b>。
 *
 * <h3>🔴 先出完整字节、再设响应头、最后一次性写出</h3>
 * 与 {@link QlzgCaseImportTemplateWriter} 同一条纪律，理由也相同：
 * 中途出错时响应还没被提交，全局异常处理器能返回 JSON；
 * 而先写流后设头的话，用户拿到的是「一个扩展名为 xlsx、打开是乱码的文件」。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class QlzgCalcSheetExporter {

    /** 三个 sheet 名。🔴 公式里引用它们时一律加单引号，中文名虽然不强制，但少一个特例少一处坑 */
    public static final String SHEET_PROCESS = "测算过程表";
    public static final String SHEET_CASES = "案例对比表";
    public static final String SHEET_PARAMS = "参数依据表";

    /**
     * 案例对比表里那五个修正系数列的<b>参数键</b>，有序
     *
     * <p>🔴 这是 {@code MarketComparisonMethod.CHAIN} 那份顺序的<b>第三份</b>拷贝
     * （另两份是脚本 06 的 {@code chain_step} 与方法里的常量），
     * 而三份是刻意的：{@code chain_step} 给人排表单、方法常量给机器定算式、
     * 本常量给导出定<b>列顺序</b>。让导出器去读 {@code chain_step} 的话，
     * 机构改一次品类配置就能改一次导出表的列序，而列序一变，
     * 上一版导出的表与这一版就再也对不上位了 —— 那是档案，不是报表。
     *
     * <p>⚠️ 这里只写<b>键</b>不写中文名：中文名从 {@code qlzg_param.param_name} 读，
     * 那才是它的权威来源。写死一份的话，机构把「区位修正」改叫「区位因素修正」，
     * 导出表还显示旧名，而参数依据表显示新名 —— 同一份工作簿里两个名字指同一个参数
     */
    private static final List<String> CHAIN_PARAM_KEYS = List.of(
            "adj_transaction", "adj_market_time", "adj_location", "adj_physical", "adj_equity");

    private static final String ATTR_BUILDING_AREA = "building_area";

    /**
     * 认得出来、能写成活公式的三个步骤码
     *
     * <p>🔴 前缀 {@code case_} 是<b>拼出来的</b>（{@code "case_" + caseId}，见
     * {@code MarketComparisonMethod}），所以这里只能按前缀认。
     * 另两个是字面量，四个方法都有 {@code result_value}、
     * 只有市场比较法有 {@code unit_price_average}
     */
    private static final String STEP_CASE_PREFIX = "case_";
    private static final String STEP_UNIT_PRICE_AVERAGE = "unit_price_average";
    private static final String STEP_RESULT_VALUE = "result_value";

    /** 批注里 {@code snapshot_text} 的截断长度：Excel 单个批注塞几万字会打不开 */
    private static final int MAX_COMMENT_TEXT = 600;

    /** 离散度封顶，与 {@code QlzgCalcResultServiceImpl.DEVIATION_RATE_CEILING} 同一个数 */
    private static final String DEVIATION_CEILING = "9999.9999";

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    /**
     * 导出的成果表登记进 {@code infra_file} 时用的目录
     *
     * <p>🔴 刻意与成稿 docx 的 {@code qlzg/report} 分开：两者是不同的交付物，
     * 而 docx 那一支的 {@code file_id} 会被 {@code qlzg_report.word_file_id} 指着、
     * 进而被档案保留期锁住（{@code QlzgFileRetentionChecker}）；成果表<b>没有</b>那样的指针，
     * 混在一个目录里会让人以为它也一样锁着，于是「文件管理」页上删不掉它时查错方向
     */
    static final String DIRECTORY_PREFIX = "qlzg/calc-sheet";

    /**
     * 登记进 {@code infra_file.type} 的 MIME
     *
     * <p>🔴 它<b>不等于</b>响应头里那个 {@code application/vnd.ms-excel}，这一处不一致是刻意的：
     * 响应头那一个沿用全仓口径（{@code ExcelUtils#write}、{@code QlzgCaseImportTemplateWriter}
     * 都是它），改它要连 {@code ExcelUtils} 与两条测试一起改，而它对一个带 {@code .xlsx}
     * 文件名的强制下载<b>没有可观察影响</b>；存进库里的那一列则是证据，
     * 要与 docx 那半（{@code QlzgDocxIo#DOCX_CONTENT_TYPE}）同一个级别地准确 ——
     * 按库里的 {@code type} 去认文件的东西（MIME 嗅探、下载时的 Content-Type、
     * 以及将来任何按类型分账的口径）拿到的必须是真值。
     * ⚠️ 所以<b>不要</b>为了「统一」把两个改成同一个：往哪一边统一都是错的
     */
    static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    // ---------- 测算过程表的列 ----------
    private static final int P_COL_ORDER = 0;
    private static final int P_COL_CODE = 1;
    private static final int P_COL_NAME = 2;
    private static final int P_COL_FORMULA_TEXT = 3;
    private static final int P_COL_FROZEN = 4;
    private static final int P_COL_LIVE = 5;
    private static final int P_COL_UNIT = 6;
    private static final int P_COL_WORDS = 7;
    private static final int P_COL_NOTE = 8;

    // ---------- 案例对比表的列 ----------
    private static final int C_COL_CALC = 0;
    private static final int C_COL_CASE = 1;
    private static final int C_COL_SUMMARY = 2;
    private static final int C_COL_DEAL_DATE = 3;
    private static final int C_COL_DAY_DIFF = 4;
    private static final int C_COL_SCORE = 5;
    private static final int C_COL_SELECTED = 6;
    private static final int C_COL_REJECTED = 7;
    private static final int C_COL_PRICE = 8;
    private static final int C_COL_RESTORED = 9;
    private static final int C_COL_ADOPTED = 10;
    private static final int C_COL_AREA = 11;
    private static final int C_COL_UNIT_PRICE = 12;
    /** 五个修正系数列从这里开始，占 13..17 */
    private static final int C_COL_CHAIN_FIRST = 13;
    private static final int C_COL_CHAIN_PRODUCT = 18;
    private static final int C_COL_ADJUSTED = 19;
    private static final int C_COL_NOTE = 20;

    // ---------- 参数依据表的列 ----------
    private static final int S_COL_CALC = 0;
    private static final int S_COL_METHOD = 1;
    private static final int S_COL_KEY = 2;
    private static final int S_COL_NAME = 3;
    /** 🔴 冻结的数值。别的 sheet 用公式引用的就是这一格 */
    private static final int S_COL_VALUE = 4;
    private static final int S_COL_VALUE_TEXT = 5;
    private static final int S_COL_UNIT = 6;
    private static final int S_COL_SOURCE_TYPE = 7;
    private static final int S_COL_BASIS = 8;
    private static final int S_COL_LOCATOR = 9;
    private static final int S_COL_SNAPSHOT_FILE = 10;
    private static final int S_COL_ORIGIN_URL = 11;
    private static final int S_COL_PROVENANCE = 12;
    private static final int S_COL_CHANGE_COUNT = 13;
    private static final int S_COL_CHANGE_REASON = 14;
    private static final int S_COL_SNAPSHOT_ID = 15;

    @Resource
    private QlzgCalcResultService calcResultService;
    /**
     * 🔴 注入 <b>Service</b> 而不是 Mapper：要的是 {@code getCalculationDetail}
     * 那份已经拼好的（steps + frozenParams + caseMatches + disclosures + fingerprint），
     * 自己从 {@code output_snapshot} 里再解一遍就是第二份解析代码，
     * 而两份解析在「steps 是数组不是对象」这种细节上迟早会不一致
     */
    @Resource
    private QlzgCalculationService calculationService;
    @Resource
    private QlzgParamMapper paramMapper;
    @Resource
    private QlzgProvenanceMapper provenanceMapper;
    /**
     * 🔴 导出件要登记进 {@code infra_file} 才有「平台记录」，见 {@link #write}
     *
     * <p>⚠️ 用的是 {@code uploadFile} 而<b>不是</b> {@code registerFile}：
     * 只有前者会写 {@code infra_file.sha256}，而它写的那一列是<b>服务端自己算出来的</b>；
     * 后者手里没有字节，能填的只有调用方申报的值 ——
     * 「一份内容与摘要不符的导出件在库里有一条看起来很可信的摘要」比 NULL 坏得多
     */
    @Resource
    private FileApi fileApi;

    /**
     * 生成计算成果表并写进响应
     *
     * @param calcResultId 结果确定行编号，<b>必填</b>。
     *                     🔴 以它为锚而不是以标的为锚：一个标的可以有多行（改判是新增一行），
     *                     而成果表是<b>某一次综合</b>的交付物 ——
     *                     以标的为锚的话「导出当前结论」会在改判之后悄悄换掉内容，
     *                     而文件名看不出来
     */
    public void write(Long calcResultId, HttpServletResponse response) throws IOException {
        QlzgCalcResultRespVO result = calcResultService.getCalcResultRespVO(calcResultId);
        byte[] bytes = build(result);
        // 🔴 文件名只算【一次】：buildFilename 里带 yyyyMMdd-HHmm，
        //    算两次的话跨分钟的那一次导出会出现「浏览器存下来的名字与库里登记的名字差一分钟」，
        //    而 D1② 的核对正是靠名字把两边对上
        String rawName = buildFilename(result);
        Long fileId = register(rawName, bytes);
        response.setContentType("application/vnd.ms-excel;charset=UTF-8");
        // 🔴 URLEncoder 把空格编成 '+'，而 '+' 在文件名里就是字面的加号
        String filename = HttpUtils.encodeUtf8(rawName).replace("+", "%20");
        response.addHeader("Content-Disposition", "attachment;filename=" + filename);
        // 🔴 头名写成【字面量】而不是常量：全仓守卫 ExposedHeadersGuardTest 的正则只认字面量，
        //    走常量的话它扫不到这一处，于是「哪天改了头名，EXPOSED_HEADERS 里留下一条陈条目、
        //    而浏览器恒读到 undefined」就没人守了（那条守卫的类注释把这个形状列为已知盲区）
        response.addHeader("X-Export-File-Id", String.valueOf(fileId));
        response.getOutputStream().write(bytes);
    }

    /**
     * 把这一份导出件登记进 {@code infra_file}，返回行编号
     *
     * <h3>🔴 为什么要登记：D1② 的另半个判据</h3>
     * 方案 D1② 的原话是「导出的 docx 与 xlsx 在另一台机器能打开，且 {@code sha256}
     * 与<b>平台记录</b>一致」。docx 那半自增量脚本 32 起可核 ——
     * 成稿走 {@code QlzgReportComposeServiceImpl} 的 {@code fileApi.uploadFile}，
     * 那一条路会写 {@code infra_file.sha256}，编号又被 {@code qlzg_report.word_file_id} 指着，
     * 所以验收时能一路查下来。
     * <p>而成果表这一半此前<b>没有写入方</b>：本方法原先只把字节写进
     * {@code response.getOutputStream()}，一个字节都不落库，
     * 于是「平台记录」这个东西<b>不存在</b> —— 实测五轮 M-2 走查，
     * D1②-xlsx 恒为 {@code NO_PLATFORM_RECORD}。那不是「没验过」，是一条真实缺口：
     * 客户拿走一份 xlsx，平台无法证明它没被改过。
     *
     * <h3>🔴 为什么<b>不</b>顺手写 {@code qlzg_report.excel_file_id}</h3>
     * 那一列（以及 {@code qlzg_report_version} 上的同名列）至今零写入方，
     * 而补它需要先回答「这一份成果表属于哪一份报告」—— 本端点的锚是<b>结果确定编号</b>，
     * 一个项目下可以有技术报告与结果报告两份，成果表在成稿之前就能导出，
     * 那时候报告行还不存在。猜一个填进去，等于让 {@code QlzgFileRetentionChecker}
     * 把一份<b>与报告无关</b>的字节锁成不可删除的档案。
     * <p>⚠️ 所以这里只登记、不指针：登记出来的行<b>没有</b>任何表指着它，
     * 于是它<b>可以</b>在「基础设施 → 文件管理」页上删掉。这是刻意的 ——
     * 成果表不走报告状态机、不定稿（{@code QlzgReportTypeEnum#CALC_SHEET} 在
     * 前端的交付物下拉里被刻意排除，理由见 {@code src/views/qlzg/constants.ts}）。
     *
     * <h3>⚠️ 由此推出的后果：这一行<b>取不回来</b>（是取舍，不是漏做）</h3>
     * {@code QlzgFileAccessServiceImpl#presignGet} 的第 5 步要「反查认领方」，
     * 而 {@code QLZG_REPORT} 那一支查的是 {@code qlzg_report} 上那三个 {@code *_file_id} 列 ——
     * 没有任何报告行指着成果表，于是它拿到 {@code null}，抛
     * {@code FILE_PRESIGN_OWNER_NOT_FOUND}。也就是说：登记下来的这一行是<b>证据</b>，
     * 不是一条可以再次下载的通道。要再拿一份就<b>再导一次</b> ——
     * 本端点随时可用，且每导一次都会重新登记一行。
     * <p>🔴 别为了让它能 presign 就去补 {@code excel_file_id}：那要付出的是上面那把
     * 三十年的档案锁，换来的只是「少点一次导出按钮」。
     * 同理也别为它新造一个 {@code QLZG_CALC_SHEET} 取值 —— 那要连方案 §11.14.1 的取值表
     * 与存储账单 {@code by_biz_type} 的口径一起改，而 MVP 里没有「成果表可再次下载」这条需求。
     *
     * <h3>⚠️ 代价：每导一次就多一行 {@code infra_file} 与一份字节</h3>
     * 这是「客户拿走的东西必须有平台记录」的直接代价，不是可以优化掉的浪费：
     * 摘要只有在<b>那一次</b>导出发生的那一刻才写得下来，事后补不回去。
     * 用户连点五次导出就是五行，都归他自己在文件管理页上删；
     * 而 {@code StorageSnapshotJob} 会如实把这五份字节计进 GB·月 ——
     * 账单对得上，正是 D21 要的那件事。
     * <p>🔴 顺带一条会被误判成缺陷的实测事实（2026-11-06，{@code _logs/gap4-refs.txt}）：
     * 同一个结果确定编号相隔 33 秒导两次，得到的是 23192 与 23193 字节、两个<b>不同</b>的
     * {@code sha256}。xlsx 是 zip 容器，POI 写进去的条目顺序与压缩细节不保证逐字节可复现，
     * 所以<b>摘要只在「那一次导出」内有意义</b>：它能证明「客户手里这一份 = 平台登记的那一份」，
     * 不能证明「两次导出是同一份文件」。D5 的确定性判据管的是<b>测算数字</b>
     * （{@code QlzgCalcDeterminismTest}），不是容器字节，别拿这一条去判 D5 不过。
     *
     * <h3>🔴 登记失败就让整个导出失败，不吞</h3>
     * 吞掉的后果是「用户拿到了一份 xlsx，而平台没有它的记录」，
     * 全程 200、无异常、无日志 —— 与本类开头那条「先出完整字节、再设响应头」
     * 的纪律正好相反：那条纪律要的就是<b>出错时响应还没提交</b>，
     * 于是全局异常处理器能返回一段说得清原因的 JSON。
     * 一份没有平台记录的交付物比一次失败的导出坏得多：
     * 前者会在三十年的档案期里一直是一个无法自证的洞，而后者用户重导一次就好。
     *
     * @return {@code infra_file.id}，即 {@code X-Export-File-Id} 那个响应头的值。
     *         🔴 只给编号、<b>不给摘要本身</b>：D1② 要的是「客户拿走的那一份与<b>平台记录</b>一致」，
     *         而平台记录就是 {@code infra_file.sha256} 那一列，权威值必须由
     *         {@code GET /infra/file/get?id=} 读出来。把摘要也塞进响应头会造出<b>两个</b>
     *         看起来都可信的来源，而它们一旦不一致（比如哪天有人把头改成本地重算的），
     *         没人说得清该信哪一个
     */
    private Long register(String name, byte[] bytes) {
        // ⚠️ bizType 取 QLZG_REPORT 不是笔误：枚举里没有「计算成果表」这一项。
        //    按 FileBizTypeEnum 的判据 6，新增取值是「以枚举为准、文档跟着改」，技术上允许；
        //    但那张表同时是存储账单 by_biz_type 的口径（§11.14.1），
        //    在 MVP 收尾阶段多开一个账单分类，代价大于把成果表归进报告族 ——
        //    它与成稿 docx 同属一条交付线，归到一起 D21 那边也对得上
        FileRespDTO stored = fileApi.uploadFile(bytes, name, DIRECTORY_PREFIX,
                XLSX_CONTENT_TYPE, FileBizTypeEnum.QLZG_REPORT.getBizType());
        log.info("[register][计算成果表已登记：infra_file.id={} name={} size={}]",
                stored.getId(), name, stored.getSize());
        return stored.getId();
    }

    public String buildFilename(QlzgCalcResultRespVO result) {
        return "计算成果表-" + (result.getSubjectName() == null ? "标的" + result.getSubjectId()
                : result.getSubjectName()) + "-" + FILE_STAMP.format(LocalDateTime.now()) + ".xlsx";
    }

    /**
     * 生成工作簿字节。🔴 与 {@link #write} 分开，理由与
     * {@code QlzgCaseImportTemplateWriter#buildTemplate} 相同：
     * 「Excel 能重算出引擎那个数」这条不变式只能在字节这一层验
     */
    public byte[] build(QlzgCalcResultRespVO result) throws IOException {
        Loaded loaded = load(result);
        List<Detail> details = loaded.details();
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles styles = new Styles(workbook);
            CreationHelper helper = workbook.getCreationHelper();
            // 🔴 每个 sheet 只能有一个 Drawing patriarch，createDrawingPatriarch 调第二次会抛
            Sheet process = workbook.createSheet(SHEET_PROCESS);
            Sheet cases = workbook.createSheet(SHEET_CASES);
            Sheet params = workbook.createSheet(SHEET_PARAMS);
            Drawing<?> processDrawing = process.createDrawingPatriarch();
            Drawing<?> casesDrawing = cases.createDrawingPatriarch();
            Drawing<?> paramsDrawing = params.createDrawingPatriarch();

            // 🔴 顺序是被引用方向决定的：先写参数依据表（它是输入），
            //    再写案例对比表（它引用参数），最后写测算过程表（它引用前两个）
            Map<Long, Map<String, Integer>> paramRows =
                    writeParamSheet(params, styles, helper, paramsDrawing, details);
            Map<Long, List<CaseRow>> caseRows =
                    writeCaseSheet(cases, styles, helper, casesDrawing, details, paramRows);
            writeProcessSheet(process, styles, helper, processDrawing, result, details, caseRows,
                    loaded.resultProvenance());

            // 🔴 用静态那个 evaluateAllFormulaCells 而不是 evaluator.evaluateAll()：
            //    后者只算「本 evaluator 所属工作簿」的格子，形状上够用，
            //    但本工作簿里 F 列大量跨 sheet 引用（'参数依据表'!$E$5 这种），
            //    静态那个是 POI 给「写完一份带跨表公式的工作簿」这件事准备的入口，
            //    它按依赖顺序算。算完的缓存值会写进文件 ——
            //    这正是测试能用 POI 读回字节、断言「Excel 重算出引擎那个数」的前提
            XSSFFormulaEvaluator.evaluateAllFormulaCells(workbook);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    // ==================== 取数 ====================

    /**
     * 一次测算 + 它的详情 + 它的冻结口径（已补上参数库行与溯源行）
     *
     * <p>🔴 是 <b>record</b>（不可变），三个 sheet 都从同一份读。
     * 早先那版把「建筑面积落在第几行」「result_value 那步有没有活公式」
     * 当成 <b>setter / 实例字段</b>往这个对象上写，两处都是错的：
     * record 没有 setter；而 {@code @Component} 是<b>单例</b>，
     * 拿实例字段当出参等于让两个并发导出互相覆盖 ——
     * 那正是 I3-d 里 {@code lastResolvedUnitPrice} 那个 bug 的形状，
     * 不要在这里再造一次。位置信息一律由写它的那个方法<b>返回</b>
     */
    private record Detail(QlzgCalcResultRespVO.Participant participant,
                          QlzgCalculationDetailRespVO detail,
                          Map<String, ParamRow> params,
                          List<QlzgProvenanceDO> provenance) {

        /** 三参构造器：{@link #load} 还没批查到溯源行时用，那一批由 {@link #attachLookups} 补上 */
        Detail(QlzgCalcResultRespVO.Participant participant, QlzgCalculationDetailRespVO detail,
               Map<String, ParamRow> params) {
            this(participant, detail, params, List.of());
        }

        Long calculationId() {
            return participant.getCalculationId();
        }

        String methodCode() {
            return participant.getMethodCode();
        }

        String methodName() {
            return participant.getMethodName() == null
                    ? participant.getMethodCode() : participant.getMethodName();
        }

        /** 冻结口径里的建筑面积。🔴 读 {@code input_snapshot} 而不是标的当前值：
         *  标的面积被改过一次的话，成果表上那个数必须还是算式当时用的那一个 */
        BigDecimal buildingArea() {
            return QlzgCalculationServiceImpl.asBigDecimal(
                    QlzgCalculationServiceImpl.asMap(inputSnapshot().get(IN_KEY_SUBJECT_ATTRS))
                            .get(ATTR_BUILDING_AREA));
        }

        String baseDate() {
            Object raw = inputSnapshot().get(IN_KEY_BASE_DATE);
            return raw == null ? null : String.valueOf(raw);
        }

        /** 🔴 恒返回一个 Map 而不是 {@code null}：PENDING / FAILED 的测算没有输入快照 */
        Map<String, Object> inputSnapshot() {
            if (detail == null || detail.getCalculation() == null) {
                return Collections.emptyMap();
            }
            return QlzgCalculationServiceImpl.asMap(detail.getCalculation().getInputSnapshot());
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> frozenCaseSet() {
            Object raw = inputSnapshot().get(IN_KEY_CASE_SET);
            return raw instanceof List<?> list ? (List<Map<String, Object>>) list
                    : Collections.emptyList();
        }

        List<QlzgCalculationDetailRespVO.Step> steps() {
            return detail == null || detail.getSteps() == null ? List.of() : detail.getSteps();
        }

        /**
         * 本次测算写出的 CALC 类溯源行（逐步那一批），按 {@code provenance_ids} 里的顺序
         *
         * <p>🔴 那个顺序<b>就是</b>步骤序：{@code writeCalcStepProvenance} 逐步 append，
         * 而 {@code qlzg_calculation.provenance_ids} 是数组（MySQL 的 json 列不重排数组）。
         * 但本方法<b>不</b>据此声称「第 i 条对第 i 步」—— 那一句由 {@link #stepProvenance}
         * 的长度守卫来说，见它
         */
        List<QlzgProvenanceDO> calcStepProvenance() {
            return filterBySourceType(provenance, QlzgProvenanceSourceTypeEnum.CALC);
        }

        /**
         * 第 {@code index} 步对应的那一行 CALC 类溯源；<b>对不上位就返回 {@code null}</b>
         *
         * <p>🔴 守卫是「两边长度相等」，不等就整批不用：清单里少一行
         * （比如某一步的溯源写入失败被跳过）会让后面每一条都往前挪一位，
         * 而挪位的表现是「第 3 步的格子上挂着第 4 步的依据」——
         * 两个格子都看着是合法出处，谁也不报错。宁可少说一句
         *
         * <p>⚠️ 刻意<b>不</b>去解析 {@code locator} 里那句「第 N 步」，也<b>不</b>拿
         * {@code formula_text} 相等去匹配：前者是把给人读的散文当结构化的键
         * （改一次措辞就全表错位），后者在两步算式文本相同时会挑错行
         */
        QlzgProvenanceDO stepProvenance(int index) {
            List<QlzgProvenanceDO> rows = calcStepProvenance();
            List<QlzgCalculationDetailRespVO.Step> steps = steps();
            if (rows.size() != steps.size() || index < 0 || index >= steps.size()) {
                return null;
            }
            return rows.get(index);
        }

        /**
         * {@code result_value} 那一步的溯源行 —— 就是「本次测算的评估值」那一格的依据
         *
         * <p>🔴 不为方法级那个数<b>另找一行</b>：{@code writeCalcStepProvenance} 逐步写，
         * 最后一步的 code 就是 {@code result_value}，所以它<b>已经在</b>逐步那一批里了
         */
        QlzgProvenanceDO resultValueProvenance() {
            List<QlzgCalculationDetailRespVO.Step> steps = steps();
            for (int i = 0; i < steps.size(); i++) {
                if (STEP_RESULT_VALUE.equals(steps.get(i).getCode())) {
                    return stepProvenance(i);
                }
            }
            return null;
        }

        /**
         * 这一条案例对应的 CASE 类溯源行，没有就 {@code null}
         *
         * <p>🔴 只在<b>本次测算自己的</b>那批行里找，理由见类注释
         */
        QlzgProvenanceDO caseProvenance(Long caseId) {
            if (caseId == null) {
                return null;
            }
            for (QlzgProvenanceDO row : filterBySourceType(provenance,
                    QlzgProvenanceSourceTypeEnum.CASE)) {
                if (caseId.equals(row.getSourceId())) {
                    return row;
                }
            }
            return null;
        }

        private static List<QlzgProvenanceDO> filterBySourceType(List<QlzgProvenanceDO> rows,
                                                                 QlzgProvenanceSourceTypeEnum type) {
            List<QlzgProvenanceDO> hit = new ArrayList<>();
            for (QlzgProvenanceDO row : rows) {
                if (type.getType().equals(row.getSourceType())) {
                    hit.add(row);
                }
            }
            return hit;
        }
    }

    /** 一条冻结口径 + 它对应的参数库行与溯源行（都可为 null） */
    private record ParamRow(QlzgParamSnapshotRespVO snapshot, QlzgParamDO param,
                            QlzgProvenanceDO provenance) {

        ParamRow(QlzgParamSnapshotRespVO snapshot) {
            this(snapshot, null, null);
        }

        ParamRow withLookups(QlzgParamDO param, QlzgProvenanceDO provenance) {
            return new ParamRow(snapshot, param, provenance);
        }
    }

    /**
     * 案例对比表里一条案例的位置与它能不能写出活的修正链
     *
     * <p>🔴 {@code chainLive} 为假时，测算过程表<b>不</b>把这条案例接进
     * {@code AVERAGE(...)}：半条链的修正后单价是抄来的死数，
     * 平均出来的标的单价看着是活公式、改参数却只动其中几条
     */
    private record CaseRow(Long caseId, int rowIndex, boolean chainLive) {
    }

    /**
     * 一次导出要读的全部东西
     *
     * <p>🔴 用返回值而不是往字段上挂：本类是<b>单例</b> {@code @Component}，
     * 出参挂字段就是并发覆盖（那正是 I3-d 里 {@code lastResolvedUnitPrice} 的形状，
     * 见 {@link Detail} 的类注释）。
     *
     * <p>🔴 {@code resultProvenance} 之所以要<b>单独</b>返回一份，是因为它
     * 不属于任何一次测算：综合那一行挂在 {@code qlzg_calc_result.provenance_ids} 上，
     * 而 {@code Detail} 是按「一次测算」切的
     */
    private record Loaded(List<Detail> details, List<QlzgProvenanceDO> resultProvenance) {
    }

    private Loaded load(QlzgCalcResultRespVO result) {
        List<Detail> details = new ArrayList<>();
        if (result.getParticipants() != null) {
            for (QlzgCalcResultRespVO.Participant participant : result.getParticipants()) {
                if (participant == null || participant.getCalculationId() == null) {
                    continue;
                }
                QlzgCalculationDetailRespVO detail =
                        calculationService.getCalculationDetail(participant.getCalculationId());
                details.add(new Detail(participant, detail, unfilledParams(detail)));
            }
        }
        return attachLookups(details, result);
    }

    private static Map<String, ParamRow> unfilledParams(QlzgCalculationDetailRespVO detail) {
        Map<String, ParamRow> map = new LinkedHashMap<>();
        if (detail == null || detail.getFrozenParams() == null) {
            return map;
        }
        detail.getFrozenParams().forEach(one -> {
            if (one != null && one.getParamKey() != null) {
                map.put(one.getParamKey(), new ParamRow(one));
            }
        });
        return map;
    }

    /**
     * 批量补上参数库行与溯源行
     *
     * <p>🔴 一次查完，不在循环里逐条查：三个 sheet 都要读这两份，
     * 逐条查的话一次导出会打出「参与测算数 × 冻结参数数」条 SQL ——
     * 4 个方法各冻 10 个参数就是 40 条，而导出是没有分页的
     *
     * <p>🔴 PARAM / CASE / CALC / 综合四类的编号<b>并成同一次</b>查询：
     * 它们查的是同一张表的同一个主键，分四次查只是把一条 SQL 抄四遍。
     * 分开的是<b>取回来之后怎么分发</b> —— 每类各有自己的对格办法，见类注释
     */
    private Loaded attachLookups(List<Detail> details, QlzgCalcResultRespVO result) {
        Set<Long> paramIds = new LinkedHashSet<>();
        Set<Long> provenanceIds = new LinkedHashSet<>();
        for (Detail one : details) {
            one.params().values().forEach(row -> {
                if (row.snapshot().getParamId() != null) {
                    paramIds.add(row.snapshot().getParamId());
                }
                if (row.snapshot().getProvenanceId() != null) {
                    provenanceIds.add(row.snapshot().getProvenanceId());
                }
            });
            provenanceIds.addAll(calculationProvenanceIds(one));
        }
        List<Long> resultIds = nullSafe(result.getProvenanceIds());
        provenanceIds.addAll(resultIds);
        Map<Long, QlzgParamDO> params = new LinkedHashMap<>();
        if (!paramIds.isEmpty()) {
            paramMapper.selectList(QlzgParamDO::getId, paramIds)
                    .forEach(row -> params.put(row.getId(), row));
        }
        Map<Long, QlzgProvenanceDO> provenances = new LinkedHashMap<>();
        if (!provenanceIds.isEmpty()) {
            provenanceMapper.selectList(QlzgProvenanceDO::getId, provenanceIds)
                    .forEach(row -> provenances.put(row.getId(), row));
        }
        List<Detail> filled = new ArrayList<>(details.size());
        for (Detail one : details) {
            Map<String, ParamRow> withLookups = new LinkedHashMap<>();
            one.params().forEach((key, row) -> withLookups.put(key,
                    row.withLookups(params.get(row.snapshot().getParamId()),
                            provenances.get(row.snapshot().getProvenanceId()))));
            filled.add(new Detail(one.participant(), one.detail(), withLookups,
                    inOrder(calculationProvenanceIds(one), provenances)));
        }
        return new Loaded(filled, inOrder(resultIds, provenances));
    }

    /**
     * 一次测算自己写出的全部溯源编号：PARAM 冻结 + CASE 终选 + CALC 逐步，
     * 就是这个顺序（见 {@code QlzgCalculationServiceImpl#runCalculation} 那三段 {@code addAll}）
     */
    private static List<Long> calculationProvenanceIds(Detail one) {
        if (one.detail() == null || one.detail().getCalculation() == null) {
            return List.of();
        }
        return nullSafe(one.detail().getCalculation().getProvenanceIds());
    }

    private static List<Long> nullSafe(List<Long> ids) {
        return ids == null ? List.of() : ids;
    }

    /**
     * 按编号清单的顺序取出对应的行，取不到的那个位置<b>直接跳过</b>
     *
     * <p>🔴 顺序是要紧的：CALC 逐步那一批靠「第几条」与步骤对齐。
     * 而跳过造成的正是「长度不等」，{@link Detail#stepProvenance} 会据此拒绝逐格声明 ——
     * 这是想要的行为：少一行就说明这批编号与步骤已经不是一一对应了，
     * 此时按位置猜会把第 3 步的依据抄到第 4 步上，而两处都看着是合法出处
     */
    private static List<QlzgProvenanceDO> inOrder(List<Long> ids,
                                                  Map<Long, QlzgProvenanceDO> rows) {
        List<QlzgProvenanceDO> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            QlzgProvenanceDO row = id == null ? null : rows.get(id);
            if (row != null) {
                ordered.add(row);
            }
        }
        return ordered;
    }

    // ==================== 参数依据表 ====================

    /**
     * @return {@code calculationId → paramKey → 行号}，供别的 sheet 用公式引用冻结值那一格
     */
    private Map<Long, Map<String, Integer>> writeParamSheet(Sheet sheet, Styles styles,
                                                            CreationHelper helper,
                                                            Drawing<?> drawing,
                                                            List<Detail> details) {
        String[] head = {"测算编号", "方法", "参数键", "参数名称", "冻结值（数值）", "冻结值（文本）",
                "单位", "来源类型", "依据", "溯源定位（含四维回退路径）", "原文快照文件编号",
                "原文地址", "溯源编号", "改过几次", "最近一次改动理由", "口径快照编号"};
        int rowIdx = writeSheetTitle(sheet, styles, SHEET_PARAMS,
                // 🔴 说明行里不许出现源码标记（🔴 / <b>）：这行字会跟着工作簿发到评估师手上，
                //    而 Excel 单元格是纯文本，红圈会原样印出来 —— 见 QlzgUserFacingTextGuardTest。
                //    要强调就用「」
                "本次测算冻结的全部口径。「E 列」是别的 sheet 用公式引用的输入格：改它，"
                        + "案例对比表与测算过程表的「本表重算」列会跟着变", head);
        Map<Long, Map<String, Integer>> rows = new LinkedHashMap<>();
        for (Detail one : details) {
            Map<String, Integer> byKey = new LinkedHashMap<>();
            for (Map.Entry<String, ParamRow> entry : one.params().entrySet()) {
                ParamRow row = entry.getValue();
                Row excelRow = sheet.createRow(rowIdx);
                BigDecimal num = row.snapshot().getFrozenValueNum();
                text(excelRow, S_COL_CALC, styles.text, String.valueOf(one.calculationId()));
                text(excelRow, S_COL_METHOD, styles.text, one.methodName());
                text(excelRow, S_COL_KEY, styles.text, entry.getKey());
                text(excelRow, S_COL_NAME, styles.text,
                        row.param() == null ? null : row.param().getParamName());
                if (num != null) {
                    number(excelRow, S_COL_VALUE, styles.frozen, num);
                } else {
                    text(excelRow, S_COL_VALUE, styles.text, null);
                }
                text(excelRow, S_COL_VALUE_TEXT, styles.text, row.snapshot().getFrozenValueStr());
                text(excelRow, S_COL_UNIT, styles.text,
                        row.param() == null ? null : row.param().getUnit());
                text(excelRow, S_COL_SOURCE_TYPE, styles.text,
                        row.snapshot().getSourceTypeDescription() == null
                                ? row.snapshot().getSourceType()
                                : row.snapshot().getSourceType() + "（"
                                + row.snapshot().getSourceTypeDescription() + "）");
                text(excelRow, S_COL_BASIS, styles.text, row.snapshot().getBasis());
                text(excelRow, S_COL_LOCATOR, styles.text,
                        row.provenance() == null ? null : row.provenance().getLocator());
                text(excelRow, S_COL_SNAPSHOT_FILE, styles.text,
                        row.provenance() == null || row.provenance().getSnapshotFileId() == null
                                ? null : String.valueOf(row.provenance().getSnapshotFileId()));
                text(excelRow, S_COL_ORIGIN_URL, styles.text,
                        row.provenance() == null ? null : row.provenance().getOriginUrl());
                text(excelRow, S_COL_PROVENANCE, styles.text,
                        row.snapshot().getProvenanceId() == null ? null
                                : String.valueOf(row.snapshot().getProvenanceId()));
                text(excelRow, S_COL_CHANGE_COUNT, styles.text,
                        row.snapshot().getChangeCount() == null ? null
                                : String.valueOf(row.snapshot().getChangeCount()));
                text(excelRow, S_COL_CHANGE_REASON, styles.text, row.snapshot().getChangeReason());
                text(excelRow, S_COL_SNAPSHOT_ID, styles.text,
                        String.valueOf(row.snapshot().getId()));
                addComment(helper, drawing, excelRow.getCell(S_COL_VALUE),
                        paramComment(entry.getKey(), row));
                byKey.put(entry.getKey(), rowIdx);
                rowIdx++;
            }
            rows.put(one.calculationId(), byKey);
        }
        widths(sheet, new int[]{12, 16, 20, 22, 16, 20, 10, 22, 40, 60, 16, 30, 12, 10, 30, 14});
        return rows;
    }

    /**
     * 一条冻结口径的批注：来源类型 + 来源 ID + 原文页码/URL
     * （§11.4.4「溯源批注」那一条逐字列的三要素）
     *
     * <p>🔴 有溯源行时把 {@code locator} 整个抄进来 —— 它里面写着四维回退路径
     * （「按辖区回退：330106 → 330100 命中」），而那句话是质询现场
     * 「你这个资本化率哪来的」唯一的回答。没有溯源行时如实说没有，见类注释
     */
    private String paramComment(String paramKey, ParamRow row) {
        StringBuilder sb = new StringBuilder();
        sb.append("来源类型：PARAM（参数取值）\n");
        sb.append("来源 ID：qlzg_param_snapshot #").append(row.snapshot().getId());
        if (row.snapshot().getParamId() != null) {
            sb.append("（参数库 #").append(row.snapshot().getParamId()).append("）");
        }
        sb.append('\n');
        sb.append("参数键：").append(paramKey).append('\n');
        appendProvenance(sb, row.provenance(),
                "原文快照：这一条没有对应的溯源行（PARAM 类溯源在冻结口径时逐参数写入，"
                        + "而本条口径的 provenance_id 在库里查不到那一行 —— "
                        + "通常是这条口径冻结于溯源写入上线之前）");
        if (row.snapshot().getBasis() != null) {
            sb.append("依据：").append(row.snapshot().getBasis()).append('\n');
        }
        sb.append("冻结时间：").append(row.snapshot().getFrozenAt());
        if (row.snapshot().getChangeCount() != null && row.snapshot().getChangeCount() > 0) {
            // 🔴 「冻结后被改过」这句话是整份批注里最重要的一句：口径冻结的意义就在于
            //    「报告用的是当时那一版」，而它被改过之后，库里的值与报告上的值不再是一个数。
            //    但它仍然不许带源码标记 —— 批注是纯文本，见 QlzgUserFacingTextGuardTest
            sb.append('\n').append("注意：冻结后被改过 ").append(row.snapshot().getChangeCount())
                    .append(" 次，最近一次理由：").append(row.snapshot().getChangeReason());
        }
        return sb.toString();
    }

    // ==================== 案例对比表 ====================

    /**
     * @return {@code calculationId → 该次测算的案例行}（按冻结 {@code case_set} 的顺序）
     */
    private Map<Long, List<CaseRow>> writeCaseSheet(Sheet sheet, Styles styles,
                                                    CreationHelper helper, Drawing<?> drawing,
                                                    List<Detail> details,
                                                    Map<Long, Map<String, Integer>> paramRows) {
        List<String> head = new ArrayList<>(List.of("测算编号", "案例编号", "案例摘要", "成交日",
                "成交日与基准日相差天数", "打分", "是否终选", "剔除理由", "成交价（元）",
                "还原价（元）", "采用的价格（元）", "建筑面积（㎡）", "单价（元/㎡）"));
        head.addAll(List.of("修正系数①", "修正系数②", "修正系数③", "修正系数④", "修正系数⑤"));
        head.add("修正链连乘积");
        head.add("修正后单价（元/㎡）");
        head.add("备注");
        int rowIdx = writeSheetTitle(sheet, styles, SHEET_CASES,
                "本次召回并终选的可比案例。「采用的价格」「单价」与右边六列都是活公式："
                        + "改成交价、还原价、建筑面积，或改 " + SHEET_PARAMS
                        + " 里的修正系数，修正后单价与 " + SHEET_PROCESS
                        + " 的标的单价会跟着变",
                head.toArray(new String[0]));
        Map<Long, List<CaseRow>> rows = new LinkedHashMap<>();
        for (Detail one : details) {
            List<CaseRow> written = new ArrayList<>();
            Map<Long, QlzgCalculationDetailRespVO.CaseMatch> labels = caseLabels(one);
            boolean comparison = QlzgValuationMethodEnum.MARKET_COMPARISON.getCode()
                    .equals(one.methodCode());
            Map<String, Integer> paramRowOfCalc =
                    paramRows.getOrDefault(one.calculationId(), Map.of());
            for (Map<String, Object> frozen : one.frozenCaseSet()) {
                Long caseId = QlzgCalculationServiceImpl.asLong(frozen.get(CASE_KEY_CASE_ID));
                QlzgCalculationDetailRespVO.CaseMatch label = labels.get(caseId);
                Row excelRow = sheet.createRow(rowIdx);
                // 🔴 数值一律取【冻结口径】里那一份，标签（摘要、成交日、还原理由）才取
                //    CaseMatch 上的当前值。反过来写的话，案例被改过一次之后，
                //    这份表上「单价 = 价 / 面积」就不再等于引擎当时算的那一个，
                //    而两列都好好的、谁也看不出矛盾
                BigDecimal price = QlzgCalculationServiceImpl.asBigDecimal(
                        frozen.get(CASE_KEY_TRANSACTION_PRICE));
                BigDecimal restored = QlzgCalculationServiceImpl.asBigDecimal(
                        frozen.get(CASE_KEY_REAL_PRICE_RESTORED));
                BigDecimal area = QlzgCalculationServiceImpl.asBigDecimal(
                        frozen.get(CASE_KEY_BUILDING_AREA));
                BigDecimal frozenUnitPrice = QlzgCalculationServiceImpl.asBigDecimal(
                        frozen.get(CASE_KEY_UNIT_PRICE));
                text(excelRow, C_COL_CALC, styles.text, String.valueOf(one.calculationId()));
                text(excelRow, C_COL_CASE, styles.text, caseId == null ? null
                        : String.valueOf(caseId));
                text(excelRow, C_COL_SUMMARY, styles.text,
                        label == null ? null : label.getCaseSummary());
                text(excelRow, C_COL_DEAL_DATE, styles.text,
                        label == null || label.getTransactionDate() == null ? null
                                : label.getTransactionDate().toString());
                number(excelRow, C_COL_DAY_DIFF, styles.frozen,
                        QlzgCalculationServiceImpl.asBigDecimal(
                                frozen.get(CASE_KEY_DEAL_DATE_DIFF_DAYS)));
                number(excelRow, C_COL_SCORE, styles.rate,
                        QlzgCalculationServiceImpl.asBigDecimal(frozen.get(CASE_KEY_SCORE)));
                text(excelRow, C_COL_SELECTED, styles.text,
                        label == null ? null : (Integer.valueOf(1).equals(label.getSelected())
                                ? "是" : "否"));
                text(excelRow, C_COL_REJECTED, styles.text,
                        label == null ? null : label.getRejectedReason());
                number(excelRow, C_COL_PRICE, styles.input, price);
                number(excelRow, C_COL_RESTORED, styles.input, restored);
                // 🔴 口径归一：有还原价用还原价。这一格写成公式而不是直接抄引擎挑好的那个数，
                //    于是评估师在导出表里填上一个还原价，单价立刻按还原价重算 ——
                //    这正是「可继续编辑」的意思
                formula(excelRow, C_COL_ADOPTED, styles.live,
                        "=IF(" + local(rowIdx, C_COL_RESTORED) + "<>\"\","
                                + local(rowIdx, C_COL_RESTORED) + ","
                                + local(rowIdx, C_COL_PRICE) + ")");
                number(excelRow, C_COL_AREA, styles.input, area);
                formula(excelRow, C_COL_UNIT_PRICE, styles.live,
                        "=IF(" + local(rowIdx, C_COL_AREA) + "=0,\"\","
                                + local(rowIdx, C_COL_ADOPTED) + "/"
                                + local(rowIdx, C_COL_AREA) + ")");
                boolean chainLive = comparison
                        && writeChain(styles, helper, drawing, excelRow, rowIdx,
                        one, paramRowOfCalc, frozenUnitPrice);
                addComment(helper, drawing, excelRow.getCell(C_COL_PRICE),
                        caseComment(one, caseId, label, restored != null));
                written.add(new CaseRow(caseId, rowIdx, chainLive));
                rowIdx++;
            }
            rows.put(one.calculationId(), written);
        }
        widths(sheet, new int[]{12, 12, 30, 12, 14, 12, 10, 30, 16, 16, 16, 14, 16,
                14, 14, 14, 14, 14, 14, 18, 40});
        return rows;
    }

    /**
     * 写五步修正系数与连乘积、修正后单价
     *
     * @return 五个系数是否<b>全都</b>引用到了参数依据表 —— 缺一个就整条链不写公式，
     *         改成抄引擎的冻结值。🔴 半条链比没有链更坏：
     *         四个系数是活的、一个是死的，评估师改参数发现「有的动有的不动」，
     *         而他没法从表上看出哪一个不动
     */
    private boolean writeChain(Styles styles, CreationHelper helper, Drawing<?> drawing,
                               Row excelRow, int rowIdx, Detail one,
                               Map<String, Integer> paramRowOfCalc, BigDecimal frozenUnitPrice) {
        List<String> refs = new ArrayList<>(CHAIN_PARAM_KEYS.size());
        for (String key : CHAIN_PARAM_KEYS) {
            Integer paramRow = paramRowOfCalc.get(key);
            ParamRow frozen = one.params().get(key);
            BigDecimal value = frozen == null ? null : frozen.snapshot().getFrozenValueNum();
            if (paramRow == null || value == null) {
                refs.clear();
                break;
            }
            refs.add(ref(SHEET_PARAMS, paramRow, S_COL_VALUE));
        }
        if (refs.isEmpty()) {
            text(excelRow, C_COL_CHAIN_PRODUCT, styles.text, null);
            number(excelRow, C_COL_ADJUSTED, styles.frozen, frozenUnitPrice);
            text(excelRow, C_COL_NOTE, styles.text,
                    "五步修正系数没有全部冻结成数值，本行的修正链按引擎冻结值抄写、不是活公式");
            return false;
        }
        for (int i = 0; i < refs.size(); i++) {
            formula(excelRow, C_COL_CHAIN_FIRST + i, styles.live, "=" + refs.get(i));
            addComment(helper, drawing, excelRow.getCell(C_COL_CHAIN_FIRST + i),
                    "来源类型：PARAM（参数取值）\n来源 ID：qlzg_param_snapshot（见 "
                            + SHEET_PARAMS + " 同键那一行）\n"
                            + "本格是跨 sheet 引用：改 " + SHEET_PARAMS
                            + " 里那一格，本格与右边的修正后单价都会跟着变");
        }
        StringBuilder product = new StringBuilder("=");
        for (int i = 0; i < CHAIN_PARAM_KEYS.size(); i++) {
            if (i > 0) {
                product.append('*');
            }
            product.append(local(rowIdx, C_COL_CHAIN_FIRST + i));
        }
        formula(excelRow, C_COL_CHAIN_PRODUCT, styles.live, product.toString());
        formula(excelRow, C_COL_ADJUSTED, styles.live,
                "=" + local(rowIdx, C_COL_UNIT_PRICE) + "*"
                        + local(rowIdx, C_COL_CHAIN_PRODUCT));
        text(excelRow, C_COL_NOTE, styles.text,
                "修正后单价 = 单价 × 五步修正系数连乘积；系数取自 " + SHEET_PARAMS + " 的冻结口径");
        return true;
    }

    private Map<Long, QlzgCalculationDetailRespVO.CaseMatch> caseLabels(Detail one) {
        Map<Long, QlzgCalculationDetailRespVO.CaseMatch> map = new LinkedHashMap<>();
        if (one.detail().getCaseMatches() == null) {
            return map;
        }
        one.detail().getCaseMatches().forEach(match -> {
            if (match.getCaseId() != null) {
                map.put(match.getCaseId(), match);
            }
        });
        return map;
    }

    private String caseComment(Detail one, Long caseId,
                               QlzgCalculationDetailRespVO.CaseMatch label, boolean restored) {
        StringBuilder sb = new StringBuilder();
        sb.append("来源类型：CASE（可比案例）\n");
        sb.append("来源 ID：qlzg_case #").append(caseId);
        if (label != null && label.getId() != null) {
            sb.append("（终选记录 qlzg_case_match #").append(label.getId()).append("）");
        }
        sb.append('\n');
        sb.append("价格口径：").append(restored ? "还原价（有还原价就用还原价，成交价原样留着）"
                : "成交价（这条案例没有还原价）").append('\n');
        if (label != null && label.getRestoreReason() != null) {
            sb.append("还原理由：").append(label.getRestoreReason()).append('\n');
        }
        // 🔴 抄的是【本次测算自己】写下的那一行，见 Detail#caseProvenance：
        //    同一条案例被两次测算终选时库里就是两行，而两行的打分与相差天数不同
        appendProvenance(sb, one.caseProvenance(caseId),
                "原文快照：这一条没有对应的溯源行（CASE 类溯源在终选那一刻逐条写入，"
                        + "本行这条案例在本次测算的编号清单里找不到 —— "
                        + "通常是这次测算跑于溯源写入上线之前）");
        if (label != null && label.getDealDateDiffDays() != null) {
            sb.append("成交日与评估基准日相差 ").append(label.getDealDateDiffDays())
                    .append(" 天（R32 的判据；本表这个数字取自冻结口径）");
        }
        return sb.toString();
    }

    // ==================== 测算过程表 ====================

    private void writeProcessSheet(Sheet sheet, Styles styles, CreationHelper helper,
                                   Drawing<?> drawing, QlzgCalcResultRespVO result,
                                   List<Detail> details, Map<Long, List<CaseRow>> caseRows,
                                   List<QlzgProvenanceDO> resultProvenance) {
        String[] head = {"步序", "步骤码", "名称", "算式（引擎给的文本，含代入的数）",
                "引擎冻结值", "本表重算（活公式）", "单位 / 权重", "中文大写金额", "备注"};
        int rowIdx = writeSheetTitle(sheet, styles, SHEET_PROCESS,
                "「引擎冻结值」是引擎按 BigDecimal + 固定精度算出来、进报告的那一份；"
                        + "「本表重算」是本表的活公式，改上面任何一个输入格它都会跟着变。"
                        + "两列可能差最后一分（Excel 用 IEEE-754 双精度），差的时候以引擎冻结值为准",
                head);
        List<String> participantRefs = new ArrayList<>();
        List<String> weightRefs = new ArrayList<>();
        /** 与 {@code details} 一一对应：每一次测算「活的那一格」在本 sheet 里的绝对引用 */
        List<String> liveResultRefs = new ArrayList<>();
        BigDecimal area = null;

        for (Detail one : details) {
            CalcBlock block = writeCalcBlock(sheet, styles, helper, drawing, one,
                    caseRows.getOrDefault(one.calculationId(), List.of()), rowIdx);
            rowIdx = block.nextRow();
            liveResultRefs.add(block.resultRef());
            // 🔴 取第一个有建筑面积的那一次，不是「第一个参与者」：
            //    收益法不冻建筑面积（它算的是收益不是面积），拿它当第一个就会得到 null，
            //    而综合单价那一格于是永远空着 —— 且不报错
            if (area == null) {
                area = block.area();
            }
        }

        // ========== 综合 ==========
        rowIdx++;
        Row title = sheet.createRow(rowIdx++);
        text(title, P_COL_ORDER, styles.blockTitle, "结果确定（多方法综合）");
        Row subHead = sheet.createRow(rowIdx++);
        String[] combinedHead = {"序号", "方法码", "方法", "权重理由", "引擎冻结值",
                "本表引用（活公式）", "权重（输入格）", "中文大写金额", "备注"};
        for (int i = 0; i < combinedHead.length; i++) {
            text(subHead, i, styles.head, combinedHead[i]);
        }
        for (int i = 0; i < details.size(); i++) {
            Detail one = details.get(i);
            Row excelRow = sheet.createRow(rowIdx);
            text(excelRow, P_COL_ORDER, styles.text, String.valueOf(i + 1));
            text(excelRow, P_COL_CODE, styles.text, one.methodCode());
            text(excelRow, P_COL_NAME, styles.text, one.methodName());
            text(excelRow, P_COL_FORMULA_TEXT, styles.text, one.participant().getWeightReason());
            number(excelRow, P_COL_FROZEN, styles.frozen,
                    one.participant().getResultValue());
            // 🔴 本格是「=那一次测算的结果格」，指向 F 列（市场比较法，真公式）
            //    或 E 列（其余三法，引擎冻结值）。指向 E 列时本格在 Excel 里显示成公式、
            //    改输入却不动 —— 这是类注释里那条边界的直接后果，所以备注里写明
            formula(excelRow, P_COL_LIVE, styles.live, "=" + liveResultRefs.get(i));
            if (one.participant().getWeight() != null) {
                number(excelRow, P_COL_UNIT, styles.input, one.participant().getWeight());
                weightRefs.add(local(rowIdx, P_COL_UNIT));
            }
            text(excelRow, P_COL_WORDS, styles.text,
                    moneyWords(one.participant().getResultValue()));
            text(excelRow, P_COL_NOTE, styles.text,
                    "测算 #" + one.calculationId() + "；引擎版本 " + engineVersion(one));
            participantRefs.add(local(rowIdx, P_COL_LIVE));
            addComment(helper, drawing, excelRow.getCell(P_COL_FROZEN), calcComment(one));
            rowIdx++;
        }

        QlzgCombineTypeEnum combineType = QlzgCombineTypeEnum.of(result.getCombineType());
        Row finalRow = sheet.createRow(rowIdx);
        text(finalRow, P_COL_ORDER, styles.text, "综合");
        text(finalRow, P_COL_CODE, styles.text, result.getCombineType());
        text(finalRow, P_COL_NAME, styles.bold, "最终评估值");
        text(finalRow, P_COL_FORMULA_TEXT, styles.text, result.getCombineFormulaText());
        number(finalRow, P_COL_FROZEN, styles.frozen, result.getFinalValue());
        String finalFormula = combineFormula(combineType, participantRefs, weightRefs);
        if (finalFormula == null) {
            text(finalRow, P_COL_LIVE, styles.text, null);
            text(finalRow, P_COL_NOTE, styles.text,
                    "本档没有算式：取值由评估师在看过各方法结果之后直接给出（E 列就是那一份），"
                            + "所以 F 列不写公式 —— 写一个「=E」上去会让人以为它是算出来的");
        } else {
            formula(finalRow, P_COL_LIVE, styles.boldLive, finalFormula);
            text(finalRow, P_COL_NOTE, styles.text,
                    "改上面任何一行参与者的结果或权重，本格会跟着变");
        }
        int finalRowIndex = rowIdx;
        text(finalRow, P_COL_UNIT, styles.text, "元");
        // 🔴 大写取库里存的那一份，不在导出时重算：R07（大小写金额一致，BLOCK）比的是
        //    final_value_in_words 那一列，重算的话导出表可能与报告不一致，而两处都不报错
        text(finalRow, P_COL_WORDS, styles.bold, result.getFinalValueInWords());
        addComment(helper, drawing, finalRow.getCell(P_COL_FROZEN),
                resultComment(result, resultProvenance));
        // 🔴 单价的分子跟着「有没有综合算式」走：RANGE / PROFESSIONAL_JUDGMENT 两档
        //    F 列是空的，那时分子只能取 E 列；有算式时取 F 列，
        //    于是「改一个参与者的结果 → 最终评估值与单价一起动」这条链才是通的
        String finalLiveRef = finalFormula == null
                ? local(finalRowIndex, P_COL_FROZEN) : local(finalRowIndex, P_COL_LIVE);
        rowIdx++;

        // 建筑面积：综合单价的分母。🔴 放在综合块里而不是复用上面某一次测算的那一格，
        // 因为各次测算冻的面积理论上可以不同（标的被改过、其中一次没重算），
        // 而复用会把这个矛盾藏起来
        Row areaRowOfCombine = sheet.createRow(rowIdx);
        text(areaRowOfCombine, P_COL_ORDER, styles.text, "综合");
        text(areaRowOfCombine, P_COL_NAME, styles.text, "建筑面积（冻结口径）");
        text(areaRowOfCombine, P_COL_FORMULA_TEXT, styles.text,
                area == null ? null : "取自 " + SHEET_PROCESS + " 里第一个冻了建筑面积的那次测算的 "
                        + "input_snapshot.subject_attrs." + ATTR_BUILDING_AREA);
        number(areaRowOfCombine, P_COL_FROZEN, styles.input, area);
        text(areaRowOfCombine, P_COL_UNIT, styles.text, "㎡");
        text(areaRowOfCombine, P_COL_NOTE, styles.text, area == null
                ? "本次测算的冻结口径里没有建筑面积，单价算不出来"
                : "改本格，下面的单价会跟着变");
        int combineAreaRow = rowIdx++;

        Row unitRow = sheet.createRow(rowIdx);
        text(unitRow, P_COL_ORDER, styles.text, "综合");
        text(unitRow, P_COL_NAME, styles.bold, "单价");
        text(unitRow, P_COL_FORMULA_TEXT, styles.text, result.getUnitPriceBasis());
        number(unitRow, P_COL_FROZEN, styles.frozen, result.getFinalUnitPrice());
        if (area != null && area.signum() > 0 && result.getFinalValue() != null) {
            formula(unitRow, P_COL_LIVE, styles.live,
                    "=" + finalLiveRef + "/" + local(combineAreaRow, P_COL_FROZEN));
        }
        text(unitRow, P_COL_UNIT, styles.text, "元/㎡");
        text(unitRow, P_COL_NOTE, styles.text, result.getUnitPriceReason());
        rowIdx++;

        Row deviationRow = sheet.createRow(rowIdx);
        text(deviationRow, P_COL_ORDER, styles.text, "综合");
        text(deviationRow, P_COL_NAME, styles.bold, "离散度");
        text(deviationRow, P_COL_FORMULA_TEXT, styles.text,
                "（最大值 − 最小值）/ 最小值，封顶 " + DEVIATION_CEILING);
        number(deviationRow, P_COL_FROZEN, styles.rate, result.getDeviationRate());
        if (!participantRefs.isEmpty()) {
            formula(deviationRow, P_COL_LIVE, styles.live, deviationFormula(participantRefs));
        }
        text(deviationRow, P_COL_UNIT, styles.text, "比率");
        text(deviationRow, P_COL_NOTE, styles.text, result.getDeviationWarning() == null
                ? "未超过 R09 的阈值"
                // 🔴 这句限定语必须留着：R09 是复核规则，它读的是【库里那一份】离散度。
                //    评估师在导出表里改了假设、重算列跟着变，而复核结论不会变 ——
                //    不写明的话他会以为改了假设就等于过了闸
                : result.getDeviationWarning() + "。这句警示按库里的引擎冻结值判定，"
                + "不随本表重算而变；改了假设要重跑复核");
        rowIdx++;

        Row reasonRow = sheet.createRow(rowIdx);
        text(reasonRow, P_COL_ORDER, styles.text, "综合");
        text(reasonRow, P_COL_NAME, styles.bold, "取舍理由（R08）");
        text(reasonRow, P_COL_FORMULA_TEXT, styles.wrap, result.getDeterminationReason());
        text(reasonRow, P_COL_NOTE, styles.text,
                "价值类型：" + (result.getValueType() == null ? "未填" : result.getValueType()));
        rowIdx++;

        Row meta = sheet.createRow(rowIdx);
        text(meta, P_COL_ORDER, styles.text, "综合");
        text(meta, P_COL_NAME, styles.text, "结果确定编号");
        text(meta, P_COL_FORMULA_TEXT, styles.text,
                "#" + result.getId() + "；综合方式 " + result.getCombineTypeDescription()
                        + "；标的 " + result.getSubjectName()
                        + (result.getCreateTime() == null ? ""
                        : "；确定时间 " + result.getCreateTime()));
        text(meta, P_COL_NOTE, styles.text,
                "本工作簿由平台按库里的冻结口径生成；「本表重算」列的活公式只用于"
                        + "「改假设看看会怎样」，报告上用的是「引擎冻结值」列");
        widths(sheet, new int[]{8, 22, 24, 70, 18, 18, 14, 26, 50});
    }

    /**
     * 一次测算的块：块头（评估值）→ 建筑面积 → 逐步 → 单价 → 披露
     *
     * @return 综合块需要的三件事，见 {@link CalcBlock}
     */
    private CalcBlock writeCalcBlock(Sheet sheet, Styles styles, CreationHelper helper,
                                     Drawing<?> drawing, Detail one, List<CaseRow> cases,
                                     int rowIdx) {
        BigDecimal area = one.buildingArea();
        Row blockHead = sheet.createRow(rowIdx);
        text(blockHead, P_COL_ORDER, styles.text, "测算");
        text(blockHead, P_COL_CODE, styles.text, one.methodCode());
        text(blockHead, P_COL_NAME, styles.blockTitle, one.methodName());
        text(blockHead, P_COL_FORMULA_TEXT, styles.wrap,
                one.detail() == null ? null : one.detail().getFormulaText());
        number(blockHead, P_COL_FROZEN, styles.boldFrozen,
                one.detail() == null ? null : one.detail().getResultValue());
        text(blockHead, P_COL_UNIT, styles.text, "元");
        text(blockHead, P_COL_WORDS, styles.text,
                moneyWords(one.detail() == null ? null : one.detail().getResultValue()));
        text(blockHead, P_COL_NOTE, styles.text,
                "测算 #" + one.calculationId() + "；引擎版本 " + engineVersion(one)
                        + "；基准日 " + (one.baseDate() == null ? "未填" : one.baseDate())
                        + "；指纹 " + (one.detail() == null ? null : one.detail().getFingerprint()));
        addComment(helper, drawing, blockHead.getCell(P_COL_FROZEN), calcComment(one));
        int blockHeadRow = rowIdx++;

        Row areaRow = sheet.createRow(rowIdx);
        text(areaRow, P_COL_NAME, styles.text, "建筑面积（冻结口径）");
        text(areaRow, P_COL_FORMULA_TEXT, styles.text, "input_snapshot.subject_attrs."
                + ATTR_BUILDING_AREA);
        number(areaRow, P_COL_FROZEN, styles.input, area);
        text(areaRow, P_COL_UNIT, styles.text, "㎡");
        text(areaRow, P_COL_NOTE, styles.text, area == null
                ? "这次测算的冻结口径里没有建筑面积（不是每个方法都要它），单价算不出来"
                : "改本格，下面的评估值与单价会跟着变");
        int areaRowIndex = rowIdx++;

        // 步骤码 → 行号，用于把 result_value 那一步接成公式
        Map<String, Integer> stepRowOfCode = new LinkedHashMap<>();
        // 🔴 这个表由 case_<id> 那几步【边写边填】、unit_price_average 那一步读：
        //    步骤是按顺序给的，所以读到它的时候前面那几条已经填好了。
        //    它是本方法的局部变量，不是字段 —— 见 Detail 的类注释
        List<Integer> usableCaseRows = new ArrayList<>();
        boolean resultValueLive = false;
        List<QlzgCalculationDetailRespVO.Step> steps = one.steps();
        int stepIndex = 0;
        for (QlzgCalculationDetailRespVO.Step step : steps) {
            Row excelRow = sheet.createRow(rowIdx);
            boolean resultValue = STEP_RESULT_VALUE.equals(step.getCode());
            text(excelRow, P_COL_ORDER, styles.text, String.valueOf(step.getStepOrder()));
            text(excelRow, P_COL_CODE, styles.text, step.getCode());
            text(excelRow, P_COL_NAME, styles.text, step.getLabel());
            text(excelRow, P_COL_FORMULA_TEXT, styles.wrap, step.getFormulaText());
            number(excelRow, P_COL_FROZEN, styles.frozen, step.getOutput());
            text(excelRow, P_COL_UNIT, styles.text, resultValue ? "元" : null);
            if (resultValue) {
                text(excelRow, P_COL_WORDS, styles.text, moneyWords(step.getOutput()));
            }
            String live = liveStepFormula(step, cases, stepRowOfCode, usableCaseRows,
                    areaRowIndex);
            if (live != null) {
                formula(excelRow, P_COL_LIVE, styles.live, live);
                resultValueLive = resultValue;
            } else {
                text(excelRow, P_COL_NOTE, styles.text,
                        "本步的算式只在引擎里，导出表不重抄（见本 sheet 顶部说明）");
            }
            addComment(helper, drawing, excelRow.getCell(P_COL_FROZEN),
                    stepComment(one, step, one.stepProvenance(stepIndex++)));
            stepRowOfCode.put(step.getCode(), rowIdx);
            rowIdx++;
        }
        // 🔴 result_value 那一步没写出活公式时，退到【块头的引擎冻结值】而不是退到
        //    「result_value 那一行的 E 列」：两个格的值一样，但块头是这一块的第一行、
        //    综合块引用它时读的人能一眼看出指的是哪一次测算
        Integer resultRow = stepRowOfCode.get(STEP_RESULT_VALUE);
        String resultRef = resultRow != null && resultValueLive
                ? local(resultRow, P_COL_LIVE) : local(blockHeadRow, P_COL_FROZEN);

        Row unitRow = sheet.createRow(rowIdx);
        text(unitRow, P_COL_ORDER, styles.text, "单价");
        text(unitRow, P_COL_NAME, styles.text, "单价");
        text(unitRow, P_COL_FORMULA_TEXT, styles.text, "评估值 / 建筑面积");
        number(unitRow, P_COL_FROZEN, styles.frozen, one.detail() == null
                || one.detail().getCalculation() == null ? null
                : one.detail().getCalculation().getUnitPrice());
        if (area != null && area.signum() > 0) {
            formula(unitRow, P_COL_LIVE, styles.live,
                    "=" + resultRef + "/" + local(areaRowIndex, P_COL_FROZEN));
        }
        text(unitRow, P_COL_UNIT, styles.text, "元/㎡");
        rowIdx++;

        Map<String, Object> disclosures = one.detail() == null ? null
                : one.detail().getDisclosures();
        if (disclosures != null) {
            for (Map.Entry<String, Object> entry : disclosures.entrySet()) {
                Row excelRow = sheet.createRow(rowIdx);
                text(excelRow, P_COL_ORDER, styles.text, "披露");
                text(excelRow, P_COL_CODE, styles.text, entry.getKey());
                text(excelRow, P_COL_FORMULA_TEXT, styles.wrap,
                        entry.getValue() == null ? null : String.valueOf(entry.getValue()));
                text(excelRow, P_COL_NOTE, styles.text,
                        "强制披露项：不影响算式，但必须随报告留痕");
                rowIdx++;
            }
        }
        return new CalcBlock(rowIdx + 1, resultRef, area);
    }

    /**
     * {@link #writeCalcBlock} 写完之后，综合块需要知道的三件事
     *
     * <p>🔴 用返回值而不是「往传进来的 Map 里塞 / 往 Detail 上 set」：
     * 本类是<b>单例</b> {@code @Component}，出参一旦挂在字段上就是并发覆盖，
     * 而 {@code Detail} 是 record、本来也没有 setter
     */
    private record CalcBlock(int nextRow, String resultRef, BigDecimal area) {
    }

    private static String engineVersion(Detail one) {
        return one.detail() == null || one.detail().getCalculation() == null ? "未知"
                : one.detail().getCalculation().getEngineVersion();
    }

    /**
     * 一步中间过程对应的活公式，写不出来返回 {@code null}
     *
     * <p>🔴 只认<b>三种</b>步骤码，其余一律 {@code null}：
     * <ul>
     *   <li>{@code case_<id>} → {@code ='案例对比表'!$…$n}（跨 sheet，指向那条案例的
     *       修正后单价格；列号是 {@link #C_COL_ADJUSTED}，不在这里写死字母，
     *       写死了的话调一次列序这句注释就开始说谎）；</li>
     *   <li>{@code unit_price_average} → {@code =AVERAGE(…)}，只平均<b>真能用</b>的那几条
     *       （引擎跳过了算不出单价的案例，照单全平均会与引擎差一截）；</li>
     *   <li>{@code result_value} → {@code =标的单价 × 建筑面积}。</li>
     * </ul>
     * 认不出来就给 {@code null}、让那一格空着，<b>不</b>退化成 {@code =E}：
     * 一个只是把冻结值抄过来的「公式」在 Excel 里显示成公式、
     * 改输入格却不动，而读的人已经因为看见「本表重算」列有内容而相信它是活的
     */
    private String liveStepFormula(QlzgCalculationDetailRespVO.Step step, List<CaseRow> cases,
                                   Map<String, Integer> stepRowOfCode,
                                   List<Integer> usableCaseRows, int areaRowIndex) {
        String code = step.getCode();
        if (code == null) {
            return null;
        }
        if (code.startsWith(STEP_CASE_PREFIX)) {
            Long caseId = QlzgCalculationServiceImpl.asLong(
                    code.substring(STEP_CASE_PREFIX.length()));
            for (CaseRow one : cases) {
                if (one.caseId() != null && one.caseId().equals(caseId) && one.chainLive()) {
                    usableCaseRows.add(one.rowIndex());
                    return "=" + ref(SHEET_CASES, one.rowIndex(), C_COL_ADJUSTED);
                }
            }
            return null;
        }
        if (STEP_UNIT_PRICE_AVERAGE.equals(code)) {
            if (usableCaseRows.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder("=AVERAGE(");
            for (int i = 0; i < usableCaseRows.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(ref(SHEET_CASES, usableCaseRows.get(i), C_COL_ADJUSTED));
            }
            return sb.append(')').toString();
        }
        if (STEP_RESULT_VALUE.equals(code)) {
            Integer averageRow = stepRowOfCode.get(STEP_UNIT_PRICE_AVERAGE);
            if (averageRow == null) {
                return null;
            }
            return "=" + local(averageRow, P_COL_LIVE) + "*"
                    + local(areaRowIndex, P_COL_FROZEN);
        }
        return null;
    }

    /**
     * 综合档的活公式。{@code RANGE} 与 {@code PROFESSIONAL_JUDGMENT} 返回 {@code null}
     * —— 那两档<b>没有算式</b>（取值由评估师直接给出），
     * 硬凑一个 {@code =E} 上去等于宣称这个数是算出来的
     */
    private static String combineFormula(QlzgCombineTypeEnum combineType,
                                         List<String> participantRefs, List<String> weightRefs) {
        if (combineType == null || participantRefs.isEmpty()) {
            return null;
        }
        return switch (combineType) {
            case SINGLE -> "=" + participantRefs.get(0);
            case ARITHMETIC_MEAN -> "=AVERAGE(" + String.join(",", participantRefs) + ")";
            case WEIGHTED -> {
                // 🔴 权重与参与者必须一一对应，否则宁可不出公式：
                //    错一位的话最终值看起来完全正常，而它把 6:4 算成了 4:6
                if (weightRefs.size() != participantRefs.size()) {
                    yield null;
                }
                StringBuilder sb = new StringBuilder("=");
                for (int i = 0; i < participantRefs.size(); i++) {
                    if (i > 0) {
                        sb.append('+');
                    }
                    sb.append(participantRefs.get(i)).append('*').append(weightRefs.get(i));
                }
                yield sb.toString();
            }
            case RANGE, PROFESSIONAL_JUDGMENT -> null;
        };
    }

    /**
     * 离散度的活公式，🔴 与 {@code QlzgCalcResultServiceImpl#deviationRate} 逐条对齐
     *
     * <p>三个分支一个都不能少：全相等 → 0（否则 0/0 在 Excel 里是 {@code #DIV/0!}）；
     * 分母取 {@code |最小值|}，为 0 时退到 {@code |最大值|}；超过封顶取封顶。
     * 少一条的话 F 列会显示一个 Excel 错误值，而 E 列好好的 ——
     * 读的人会以为引擎算错了
     */
    private static String deviationFormula(List<String> refs) {
        String range = String.join(",", refs);
        String max = "MAX(" + range + ")";
        String min = "MIN(" + range + ")";
        return "=IF(" + max + "=" + min + ",0,MIN((" + max + "-" + min + ")/IF(ABS(" + min
                + ")=0,ABS(" + max + "),ABS(" + min + "))," + DEVIATION_CEILING + "))";
    }

    private String calcComment(Detail one) {
        StringBuilder sb = new StringBuilder();
        sb.append("来源类型：CALC（一次测算）\n");
        sb.append("来源 ID：qlzg_calculation #").append(one.calculationId()).append('\n');
        sb.append("引擎版本：").append(engineVersion(one)).append('\n');
        sb.append("方法：").append(one.methodName()).append('\n');
        if (one.detail().getFingerprint() != null) {
            sb.append("结果指纹：").append(one.detail().getFingerprint()).append('\n');
        }
        sb.append("算式：").append(truncate(one.detail().getFormulaText())).append('\n');
        // 🔴 本格抄的是 result_value 那一步的 CALC 行，不是「方法级另有一行」：
        //    writeCalcStepProvenance 逐步写，最后一步的 code 就是 result_value
        appendProvenance(sb, one.resultValueProvenance(), calcMissingText(one));
        sb.append("本格的依据：上面那条结果指纹与 " + SHEET_PARAMS + " 里的冻结口径");
        return sb.toString();
    }

    /**
     * 一步中间过程的批注
     *
     * <p>🔴 与 {@link #calcComment} 分成两个方法，因为 CALC 类溯源<b>一步一行</b>：
     * 把方法级那一句抄到每一步上，等于让第 2 步的格子指着第 4 步的算式，
     * 而两个格子都看着是合法出处。D8 那条「随机点 10 个数字」点的多半就是这些步骤格
     *
     * @param row 本步对应的溯源行，{@code null} 表示对不上位（见 {@link Detail#stepProvenance}）
     */
    private String stepComment(Detail one, QlzgCalculationDetailRespVO.Step step,
                               QlzgProvenanceDO row) {
        StringBuilder sb = new StringBuilder();
        sb.append("来源类型：CALC（一次测算的第 ").append(step.getStepOrder()).append(" 步）\n");
        sb.append("来源 ID：qlzg_calculation #").append(one.calculationId()).append('\n');
        sb.append("步骤码：").append(step.getCode()).append('\n');
        sb.append("算式：").append(truncate(step.getFormulaText())).append('\n');
        appendProvenance(sb, row, calcMissingText(one));
        sb.append("本格的值由引擎按 BigDecimal 算出，算式原文见本行「算式」那一列");
        return sb.toString();
    }

    /**
     * CALC 那一支抄不到行时如实写的那一句
     *
     * <p>🔴 分两种，因为它们要求评估师做两件不同的事：一行都没有是「这次测算没成功 /
     * 跑于溯源写入上线之前」，对不上位是「有一行没写成，编号清单与步骤已经不是一一对应」——
     * 后者要说清<b>为什么本格不声明自己对应哪一行</b>，否则读的人会以为是漏抄
     */
    private static String calcMissingText(Detail one) {
        List<QlzgProvenanceDO> rows = one.calcStepProvenance();
        if (rows.isEmpty()) {
            return "原文快照：这一格没有对应的溯源行（CALC 类溯源在算完每一步时逐行写入，"
                    + "本次测算一行都没有 —— 测算未成功，或它跑于溯源写入上线之前）";
        }
        return "原文快照：本次测算有 " + rows.size() + " 行 CALC 类溯源、而算式有 "
                + one.steps().size() + " 步，两边不是一一对应，所以本格不声明自己对着哪一行"
                + "（编号整份在 qlzg_calculation.provenance_ids 里，逐字原文在那些行里）";
    }

    /**
     * @param rows 综合环节自己那一批（{@code qlzg_calc_result.provenance_ids}）。
     *             🔴 恒为 0 行或 1 行：{@code writeCombineProvenance} 写的就是
     *             {@code List.of(provenanceId)}；preview 的结果没落库，此时是 0 行
     */
    private String resultComment(QlzgCalcResultRespVO result, List<QlzgProvenanceDO> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("来源类型：CALC_RESULT（多方法综合的结论）\n");
        sb.append("来源 ID：qlzg_calc_result #").append(result.getId()).append('\n');
        sb.append("综合方式：").append(result.getCombineTypeDescription()).append('\n');
        sb.append("算式：").append(truncate(result.getCombineFormulaText())).append('\n');
        sb.append("取舍理由：").append(truncate(result.getDeterminationReason())).append('\n');
        sb.append("离散度：").append(QlzgCalcNumbers.plain(result.getDeviationRate()));
        if (result.getDeviationWarning() != null) {
            sb.append('\n').append(result.getDeviationWarning());
        }
        // ⚠️ 抄回来的那一行 source_type 是 CALC 不是 CALC_RESULT —— 溯源表的来源类型取的是
        //    「依据是什么」，综合结论的依据就是各次测算，所以它记成 CALC。
        //    而上面那句「来源类型」说的是【本格是什么】，两句不矛盾
        sb.append('\n');
        appendProvenance(sb, rows.isEmpty() ? null : rows.get(0),
                "原文快照：本格没有对应的溯源行（综合环节自己那一行在结果确定时写入，"
                        + "本行还没有 —— 这通常是一次 preview 的结果、没有落库）");
        sb.append("本格的依据：上面各次测算的引擎冻结值与那条综合算式");
        return sb.toString();
    }

    // ==================== 单元格与坐标 ====================

    private static String moneyWords(BigDecimal value) {
        if (value == null) {
            return null;
        }
        // 🔴 与 QlzgCalcResultServiceImpl 同一道前置拦截：那边抛的是有 qlzg 错误码的
        //    CALC_RESULT_FINAL_VALUE_TOO_LARGE，这里只是渲染，超上限就写一句话，
        //    不让一次导出因为一个离谱的数变成 500
        return value.abs().compareTo(QlzgMoneyWords.MAX_YUAN_EXCLUSIVE) >= 0
                ? "（超出中文大写金额能表达的上限）"
                : QlzgMoneyWords.toWords(value);
    }

    /**
     * 跨 sheet 的绝对引用：{@code '参数依据表'!$E$5}
     *
     * <p>🔴 一律加单引号，即便中文名不强制 —— 少一个特例少一处坑，
     * 而漏了引号的表现是 Excel 打开时报「公式有问题」，POI 写的时候<b>不报错</b>
     */
    private static String ref(String sheetName, int rowIndex, int colIndex) {
        return "'" + sheetName + "'!" + local(rowIndex, colIndex);
    }

    /**
     * 本 sheet 内一个单元格的绝对引用：{@code $E$5}
     *
     * <p>🔴 行号 {@code +1}：POI 的行列都是 0 基，Excel 的公式是 1 基。
     * 少这个 {@code +1} 的话公式会指向上一行，而<b>上一行通常也有数</b>，
     * 于是重算列算出一个看起来完全合理的错数
     */
    private static String local(int rowIndex, int colIndex) {
        return "$" + col(colIndex) + "$" + (rowIndex + 1);
    }

    /** 列序号 → Excel 列名。0 → {@code A}，25 → {@code Z}，26 → {@code AA} */
    private static String col(int index) {
        StringBuilder sb = new StringBuilder();
        for (int remaining = index; remaining >= 0; remaining = remaining / 26 - 1) {
            sb.insert(0, (char) ('A' + remaining % 26));
        }
        return sb.toString();
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= MAX_COMMENT_TEXT ? text
                : text.substring(0, MAX_COMMENT_TEXT) + "…（已截断）";
    }

    /**
     * 把一行溯源整行抄进批注 —— §11.4.4「溯源批注」要的三要素里，
     * 来源类型与来源 ID 由各调用方自己写（它们在四类格子上是四个不同的答案），
     * 本方法负责<b>原文页码/URL</b>那一部分
     *
     * <p>🔴 四类格子共用这一个方法，所以那五行措辞<b>只有一份</b>：
     * 同一份工作簿里两个格子对同一件事给出两种说法，质询现场比对的就是那两句
     *
     * @param row     溯源行，可为 {@code null}
     * @param missing {@code row} 为 {@code null} 时如实写的那一句。
     *                🔴 由调用方给，因为「为什么没有」在四类格子上确实不同：
     *                PARAM 是「这条口径冻结于溯源写入上线之前」，
     *                CASE 是「这条案例不在本次测算的终选清单里」，
     *                CALC 逐步是「两边对不上位」，综合是「这还是 preview、没落库」。
     *                ⚠️ 四句一律以「没有对应的溯源行」开头，那是类注释里那条纪律的形状：
     *                不写「尚未留存」（行就在库里时它是一句会进档案的假话），
     *                也<b>绝不</b>编一个看起来像出处的字符串
     */
    private static void appendProvenance(StringBuilder sb, QlzgProvenanceDO row, String missing) {
        if (row == null) {
            sb.append(missing).append('\n');
            return;
        }
        sb.append("溯源编号：qlzg_provenance #").append(row.getId()).append('\n');
        if (row.getLocator() != null) {
            sb.append("溯源定位：").append(row.getLocator()).append('\n');
        }
        if (row.getSnapshotFileId() != null) {
            sb.append("原文快照文件编号：").append(row.getSnapshotFileId()).append('\n');
        }
        if (row.getOriginUrl() != null) {
            sb.append("原文地址：").append(row.getOriginUrl()).append('\n');
        }
        if (row.getSnapshotText() != null) {
            sb.append("原文摘录：").append(truncate(row.getSnapshotText())).append('\n');
        }
    }

    private static void text(Row row, int column, CellStyle style, String value) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        if (value != null) {
            cell.setCellValue(value);
        }
    }

    private static void number(Row row, int column, CellStyle style, BigDecimal value) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        if (value != null) {
            cell.setCellValue(value.doubleValue());
        }
    }

    private static void formula(Row row, int column, CellStyle style, String formula) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        // 🔴 POI 要的是【不带】前导等号的公式文本
        cell.setCellFormula(formula.startsWith("=") ? formula.substring(1) : formula);
    }

    /**
     * 单元格批注。形状照抄 {@code QlzgCaseImportTemplateWriter#addComment}
     * （那是仓库里已经在生产跑的那一份），只把锚点从「表头 +3 行 +3 列」
     * 改成「本格往下 10 行、往右 4 列」—— 批注是逐格的，锚在同一处会全叠在一起
     */
    private static void addComment(CreationHelper helper, Drawing<?> drawing, Cell cell,
                                   String text) {
        if (cell == null || text == null) {
            return;
        }
        ClientAnchor anchor = helper.createClientAnchor();
        anchor.setCol1(cell.getColumnIndex());
        anchor.setRow1(cell.getRowIndex());
        anchor.setCol2(cell.getColumnIndex() + 4);
        anchor.setRow2(cell.getRowIndex() + 10);
        Comment comment = drawing.createCellComment(anchor);
        comment.setString(helper.createRichTextString(text));
        comment.setAuthor("启凌智估");
        cell.setCellComment(comment);
    }

    /**
     * sheet 顶部的标题 + 说明 + 表头
     *
     * @return 第一行数据的行号
     */
    private static int writeSheetTitle(Sheet sheet, Styles styles, String title, String note,
                                       String[] head) {
        Row titleRow = sheet.createRow(0);
        text(titleRow, 0, styles.title, title);
        Row noteRow = sheet.createRow(1);
        text(noteRow, 0, styles.note, note);
        Row headRow = sheet.createRow(2);
        for (int i = 0; i < head.length; i++) {
            text(headRow, i, styles.head, head[i]);
        }
        sheet.createFreezePane(0, 3);
        return 3;
    }

    private static void widths(Sheet sheet, int[] chars) {
        for (int i = 0; i < chars.length; i++) {
            sheet.setColumnWidth(i, chars[i] * 256);
        }
    }

    /** 一份工作簿共用的样式。🔴 建一次：POI 的样式表有 64000 条上限，逐格建会撞 */
    private static final class Styles {

        private final CellStyle title;
        private final CellStyle note;
        private final CellStyle head;
        private final CellStyle text;
        private final CellStyle wrap;
        private final CellStyle bold;
        /** 块标题（一次测算的方法名、「结果确定（多方法综合）」）：加粗 + 大一号 */
        private final CellStyle blockTitle;
        /** 引擎冻结值：灰底，表示「这一格是权威的那一份，不要改」 */
        private final CellStyle frozen;
        private final CellStyle boldFrozen;
        /** 活公式：蓝底，表示「改输入格它会动」 */
        private final CellStyle live;
        private final CellStyle boldLive;
        /** 输入格：黄底，表示「改这里」 */
        private final CellStyle input;
        private final CellStyle rate;

        private Styles(XSSFWorkbook workbook) {
            Font boldFont = workbook.createFont();
            boldFont.setBold(true);
            Font titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            Font blockFont = workbook.createFont();
            blockFont.setBold(true);
            blockFont.setFontHeightInPoints((short) 12);

            title = base(workbook, titleFont, null, false);
            blockTitle = base(workbook, blockFont, null, false);
            note = base(workbook, null, null, true);
            head = base(workbook, boldFont, IndexedColors.GREY_25_PERCENT, true);
            text = base(workbook, null, null, false);
            wrap = base(workbook, null, null, true);
            bold = base(workbook, boldFont, null, false);
            frozen = numberStyle(workbook, null, IndexedColors.GREY_25_PERCENT, "#,##0.00", false);
            boldFrozen = numberStyle(workbook, boldFont, IndexedColors.GREY_25_PERCENT,
                    "#,##0.00", false);
            live = numberStyle(workbook, null, IndexedColors.PALE_BLUE, "#,##0.00", false);
            boldLive = numberStyle(workbook, boldFont, IndexedColors.PALE_BLUE, "#,##0.00", false);
            input = numberStyle(workbook, null, IndexedColors.LIGHT_YELLOW, "#,##0.00", false);
            rate = numberStyle(workbook, null, IndexedColors.GREY_25_PERCENT, "0.0000", false);
        }

        private static CellStyle base(XSSFWorkbook workbook, Font font, IndexedColors fill,
                                      boolean wrap) {
            CellStyle style = workbook.createCellStyle();
            style.setVerticalAlignment(VerticalAlignment.TOP);
            style.setWrapText(wrap);
            if (font != null) {
                style.setFont(font);
            }
            if (fill != null) {
                style.setFillForegroundColor(fill.getIndex());
                style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            return style;
        }

        private static CellStyle numberStyle(XSSFWorkbook workbook, Font font, IndexedColors fill,
                                             String format, boolean wrap) {
            CellStyle style = base(workbook, font, fill, wrap);
            style.setDataFormat(workbook.createDataFormat().getFormat(format));
            style.setAlignment(HorizontalAlignment.RIGHT);
            return style;
        }
    }

}
