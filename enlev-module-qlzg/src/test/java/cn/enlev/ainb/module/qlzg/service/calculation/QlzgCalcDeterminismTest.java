package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.engine.operator.BuildingCostBasisResolver;
import cn.enlev.ainb.module.qlzg.engine.operator.QlzgOperator;
import cn.enlev.ainb.module.qlzg.engine.operator.RealEstateAdjustmentChain;
import cn.enlev.ainb.module.qlzg.engine.operator.RealEstateComparableSelector;
import cn.enlev.ainb.module.qlzg.engine.operator.UnitPriceRatioCalculator;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcResult;
import cn.enlev.ainb.module.qlzg.engine.valuation.CostMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.FrozenParam;
import cn.enlev.ainb.module.qlzg.engine.valuation.HypotheticalDevelopmentMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.IncomeApproachMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgFactorAggregator;
import cn.enlev.ainb.module.qlzg.engine.valuation.ScoredCase;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgSubjectTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineService.EngineCommand;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineService.EngineOutcome;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMethodCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * 测试 #42 的<b>行为</b>那一半 —— V5 §15.1 里 D5 那行的「同输入两次跑结果 bit 级一致」
 *
 * <h3>🔴 方案里这个测试叫 {@code CalcDeterminismBitwiseIT}，而这里的文件名是 {@code *Test}</h3>
 * 本仓<b>没有配 {@code maven-failsafe-plugin}</b>（全部 {@code pom.xml} 里搜不到），
 * 而 surefire 的默认收录只有四种以 Test 开头或结尾的名字
 * （{@code Test*}、{@code *Test}、{@code *Tests}、{@code *TestCase}）——
 * 一个以 {@code IT} 结尾的文件<b>永远不会被跑</b>，
 * 而它「不失败」的样子与「全绿」一模一样。
 * 一个从不执行的验收测试比没有验收测试更坏：它会让 D5 那一行在清单上被打勾。
 * 🔴 所以本仓的既定做法是把方案里的 {@code *IT} 一律落成 {@code *Test}
 * （测试 #37 / #38 / #39 都是这样），这一条也不例外。
 * ⚠️ 这句注释里刻意不写出那两个收录模式的全称：{@code *&#47;} 会提前终止注释块，
 * 而编译器只报「非法字符 \u3001」，看不出真正的原因（本次实测）。
 *
 * <h3>🔴 与 {@code QlzgCalcPathDisciplineGuardTest} 是同一个验收项的两半</h3>
 * 测试 #42 有五条判据，其中 ①（跑 5 次哈希相同）与 ⑤（{@code engine_version} 参与指纹）
 * 是<b>行为</b>，在这里；②③④（不许浮点、不许无序集合、不许读时钟）是<b>源码纪律</b>，
 * 在那里。分成两个文件是因为它们的失败处置完全不同：
 * 这里红了要去查算法，那里红了要去查是谁新写了一行 {@code double}。
 *
 * <h3>🔴 跑的是<b>真方法 + 真算子</b>，不是 {@code FakeMethod}</h3>
 * {@code QlzgCalcEngineServiceImplTest} 里那个「同输入两次跑」用的是 {@code FakeMethod} ——
 * 它返回一个<b>常量</b> {@code CalcResult}，于是它「五次一致」是<b>构造出来的</b>，
 * 证明不了任何关于算法的事实。D5 判据①点名的是<b>市场比较法</b>，
 * 而比较法恰恰是四个方法里最容易不确定的那一个：它有案例集（一个列表，顺序进快照）、
 * 有五步修正链（一个 {@code Set} 判重 + 一次排序）、还有 {@code disclosures}（一个 Map）。
 * 所以这里 {@code new} 出全部四个方法与四个算子，只 mock {@code categoryService}。
 *
 * <h3>⚠️ 期望值是<b>复用</b> {@code QlzgValuationMethodArithmeticTest} 里已经钉住的那几个数</h3>
 * 不是在这里重算一遍。那个类的类注释要求「期望值一律手算」，而这里再手算一次
 * 就是把同一套算式抄进第二个文件 —— 抄错了两个文件一起错，测试恒绿。
 * 复用已钉住的数意味着：这两个文件里只要有一个漂了，两边都会红。
 *
 * <h3>🔴 哈希比的是<b>五次之间</b>，不是与一个写死的摘要比</h3>
 * {@code JsonUtils} 的 {@code ObjectMapper} 是<b>可被替换的</b>（{@code JsonUtils.init}），
 * 而 surefire 默认整个模块共用一个 JVM：跑过 Spring 上下文测试之后再跑这里，
 * 生效的就是 Spring 那一个。写死摘要会让本测试<b>依赖测试执行顺序</b>，
 * 表现是「单独跑绿、全量跑红」——那种红查起来极贵，而且查完发现代码没问题。
 * 「五次彼此相同」与用哪个 mapper 无关。
 *
 * @author 走进新时代
 */
class QlzgCalcDeterminismTest extends BaseMockitoUnitTest {

    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 1);

    /** D5 判据①与测试 #42 判据①写的都是「跑 <b>5</b> 次」，不是两次 */
    private static final int RUNS = 5;

    /** 摘要里各段之间的分隔符，与 {@code QlzgCalcNumbers#fingerprint} 用的是同一个字符 */
    private static final String SEP = "\u0001";

    private static final String MARKET_COMPARISON = QlzgValuationMethodEnum.MARKET_COMPARISON.getCode();
    private static final String INCOME_APPROACH = QlzgValuationMethodEnum.INCOME_APPROACH.getCode();
    private static final String COST = QlzgValuationMethodEnum.COST.getCode();
    private static final String HYPOTHETICAL_DEVELOPMENT =
            QlzgValuationMethodEnum.HYPOTHETICAL_DEVELOPMENT.getCode();

    /**
     * 四个方法的期望评估值。🔴 逐个来自 {@code QlzgValuationMethodArithmeticTest} 里
     * 已经绿着的断言，理由见类注释
     */
    private static final Map<String, String> EXPECTED_RESULT_VALUES = new LinkedHashMap<>(Map.of(
            "MARKET_COMPARISON", "1799280.00",
            "INCOME_APPROACH", "1330000.00",
            "COST", "130000.00",
            "HYPOTHETICAL_DEVELOPMENT", "3640000.00"));

    @Mock
    private QlzgCategoryService categoryService;

    private QlzgCalcEngineServiceImpl engine;

    @BeforeEach
    void setUp() {
        // 🔴 每个用例一个全新的引擎：methodRegistry / operatorRegistry 是懒建 + 缓存的，
        //    共用实例会让「注册表建好之后才加进来的实现」永远看不见
        engine = new QlzgCalcEngineServiceImpl();

        // 🔴 算子只 new 一次，方法与引擎拿到的是【同一个】实例：
        //    算子若有可变状态，两个方法各持一份就会各自演化，而生产环境里 Spring 注入的是单例
        UnitPriceRatioCalculator ratioCalculator =
                (UnitPriceRatioCalculator) operator(new UnitPriceRatioCalculator());
        RealEstateAdjustmentChain adjustmentChain =
                (RealEstateAdjustmentChain) operator(new RealEstateAdjustmentChain());
        BuildingCostBasisResolver costBasisResolver =
                (BuildingCostBasisResolver) operator(new BuildingCostBasisResolver());

        // 🔴 方法里的算子字段是 @Resource，纯 Mockito 环境下没人替它注入，
        //    漏一个的表现是 NPE 被引擎接住 → outcome.success() == false → 断言消息里
        //    只看到「算式内部异常」，看不出是测试自己没接线（本次实测）
        MarketComparisonMethod market = new MarketComparisonMethod();
        ReflectionTestUtils.setField(market, "unitPriceRatioCalculator", ratioCalculator);
        ReflectionTestUtils.setField(market, "realEstateAdjustmentChain", adjustmentChain);
        IncomeApproachMethod income = new IncomeApproachMethod();
        ReflectionTestUtils.setField(income, "unitPriceRatioCalculator", ratioCalculator);
        CostMethod cost = new CostMethod();
        ReflectionTestUtils.setField(cost, "buildingCostBasisResolver", costBasisResolver);
        HypotheticalDevelopmentMethod development = new HypotheticalDevelopmentMethod();
        ReflectionTestUtils.setField(development, "unitPriceRatioCalculator", ratioCalculator);
        ReflectionTestUtils.setField(development, "buildingCostBasisResolver", costBasisResolver);

        ReflectionTestUtils.setField(engine, "categoryService", categoryService);
        ReflectionTestUtils.setField(engine, "valuationMethods",
                List.of(market, income, cost, development));
        ReflectionTestUtils.setField(engine, "operators", List.of(
                operator(new RealEstateComparableSelector()),
                ratioCalculator, adjustmentChain, costBasisResolver));
    }

    // ==================== 判据①：五次位级一致 ====================

    @Test
    @DisplayName("D5 判据①：市场比较法同一份输入跑 5 次，calc_result 的 JSON 序列化哈希五次逐字相同")
    void fiveRunsOfMarketComparisonAreBitwiseIdentical() {
        stubCategory(MARKET_COMPARISON);

        Set<String> outputHashes = new LinkedHashSet<>();
        Set<String> inputHashes = new LinkedHashSet<>();
        Set<String> fingerprints = new LinkedHashSet<>();
        for (int run = 1; run <= RUNS; run++) {
            // 🔴 每一轮都重新装配一份命令、快照与案例行：复用同一个对象的话，
            //    「方法把入参改了」这类缺陷会被藏起来 —— 第 2..5 轮读到的是第 1 轮改过的对象，
            //    而它照样五次一致，测试恒绿
            EngineOutcome outcome = engine.run(marketCommand());

            // 🔴 非空转：一次 FAILED 的测算，它的两份快照与指纹同样五次一致。
            //    不先断成功，本用例在「比较法压根算不出来」那天照样绿
            assertTrue(outcome.success(),
                    "第 " + run + " 次跑失败了（错误码 " + outcome.errorCode() + "）："
                            + outcome.errorMessage());
            CalcResult result = outcome.result();
            assertNotNull(result.getResultValue(), "第 " + run + " 次没有算出评估值");
            assertEquals(EXPECTED_RESULT_VALUES.get(MARKET_COMPARISON), plain(result.getResultValue()),
                    "第 " + run + " 次的评估值与 QlzgValuationMethodArithmeticTest 钉住的那一个不同 —— "
                            + "先修算式再谈确定性");
            assertEquals(3, result.getSteps().size(), "第 " + run + " 次的步骤数不对");

            outputHashes.add(sha256(JsonUtils.toJsonString(outcome.outputSnapshot())));
            inputHashes.add(sha256(JsonUtils.toJsonString(outcome.inputSnapshot())));
            fingerprints.add(outcome.fingerprint());
        }

        // 🔴 比的是【集合大小】而不是两两相等：五次要比 10 对，
        //    而写十行 assertEquals 的话，加一次跑就要改一批断言
        assertEquals(1, outputHashes.size(),
                "跑 " + RUNS + " 次得到了 " + outputHashes.size() + " 份不同的 output_snapshot："
                        + outputHashes);
        assertEquals(1, inputHashes.size(),
                "跑 " + RUNS + " 次得到了 " + inputHashes.size() + " 份不同的 input_snapshot："
                        + inputHashes);
        assertEquals(1, fingerprints.size(),
                "跑 " + RUNS + " 次得到了 " + fingerprints.size() + " 个不同的指纹：" + fingerprints);
    }

    @Test
    @DisplayName("🔴 durationMs 不在那三份里：它是唯一【应当】每次不同的输出")
    void durationIsTheOnlyFieldAllowedToDiffer() {
        stubCategory(MARKET_COMPARISON);

        EngineOutcome first = engine.run(marketCommand());
        EngineOutcome second = engine.run(marketCommand());
        assertTrue(first.success() && second.success());

        // 🔴 这一条看守的是上面那个用例的<b>边界</b>：如果有人为了「让五次全等」
        //    把 durationMs 也塞进 output_snapshot，上面那条会更容易绿，
        //    而 qlzg_calculation.duration_ms 从此变成一个恒为 0 的死列。
        //    耗时本来就该每次不同，把它冻进快照是在骗验收
        assertFalse(JsonUtils.toJsonString(first.outputSnapshot()).contains("duration"),
                "output_snapshot 里出现了耗时 —— 它会让「五次一致」变成一句自我实现的话");
        assertFalse(JsonUtils.toJsonString(first.inputSnapshot()).contains("duration"),
                "input_snapshot 里出现了耗时，同上");
        assertEquals(first.fingerprint(), second.fingerprint());
    }

    // ==================== D5 判据②：四个方法都有算式 ====================

    @Test
    @DisplayName("D5 判据②：四个 MVP 方法都能算出结果，且 formula_text 非空并落进了 output_snapshot")
    void allFourMethodsProduceANonEmptyFormulaText() {
        stubCategory(MARKET_COMPARISON, INCOME_APPROACH, COST, HYPOTHETICAL_DEVELOPMENT);

        Map<String, EngineCommand> fixtures = new LinkedHashMap<>();
        fixtures.put(MARKET_COMPARISON, marketCommand());
        fixtures.put(INCOME_APPROACH, incomeCommand());
        fixtures.put(COST, costCommand());
        fixtures.put(HYPOTHETICAL_DEVELOPMENT, developmentCommand());
        assertEquals(EXPECTED_RESULT_VALUES.keySet(), fixtures.keySet(),
                "夹具与期望值两张表的键不一致 —— 少一个方法的话它会静默地不被验");

        for (Map.Entry<String, EngineCommand> entry : fixtures.entrySet()) {
            String methodCode = entry.getKey();
            EngineOutcome outcome = engine.run(entry.getValue());
            assertTrue(outcome.success(),
                    methodCode + " 跑失败了（错误码 " + outcome.errorCode() + "）：" + outcome.errorMessage());

            CalcResult result = outcome.result();
            assertEquals(EXPECTED_RESULT_VALUES.get(methodCode), plain(result.getResultValue()),
                    methodCode + " 的评估值与 QlzgValuationMethodArithmeticTest 钉住的那一个不同");

            // 🔴 「非空」不够，要非<b>空白</b>：一个只含换行的 formula_text 会通过 isNotBlank 之外
            //    的大多数检查，而它在报告正文里渲染成一段空白，读的人以为是模板漏了字段
            String formulaText = result.getFormulaText();
            assertNotNull(formulaText, methodCode + " 没有算式文本");
            assertFalse(formulaText.isBlank(), methodCode + " 的算式文本是空白的");
            assertTrue(formulaText.contains(plain(result.getResultValue())),
                    methodCode + " 的算式文本里没有它自己算出来的那个数：" + formulaText
                            + "。D5 判据②要的是【能看懂怎么算出来的】，"
                            + "而不是一句与方法名同义的话");

            // 🔴 而且它要落到 output_snapshot：I4 的报告正文与 I5 的 calc.* 事实 loader
            //    读的都是库里那一份。方法返回了却没落库，等于没写
            assertEquals(formulaText, outcome.outputSnapshot().get("formula_text"),
                    methodCode + " 的算式文本没有落进 output_snapshot");
        }
    }

    // ==================== 判据⑤：engine_version 留痕 ====================

    @Test
    @DisplayName("#42 判据⑤：engine_version 参与指纹，换一个版本号指纹就变（留痕）")
    void engineVersionIsMixedIntoTheFingerprint() {
        stubCategory(MARKET_COMPARISON);
        EngineOutcome outcome = engine.run(marketCommand());
        assertTrue(outcome.success(), String.valueOf(outcome.errorMessage()));

        // ① 留痕的第一层：版本号落在两份快照里，也就是落进库
        assertEquals(QlzgCalcNumbers.ENGINE_VERSION,
                outcome.inputSnapshot().get(QlzgCalcEngineServiceImpl.IN_KEY_ENGINE_VERSION),
                "input_snapshot 里没有 engine_version");
        assertEquals(QlzgCalcNumbers.ENGINE_VERSION, outcome.outputSnapshot().get("engine_version"),
                "output_snapshot 里没有 engine_version");
        assertEquals(QlzgCalcNumbers.ENGINE_VERSION, outcome.context().getEngineVersion(),
                "CalcContext 上没有带版本号 —— 算子与方法就拿不到它");

        // ② 留痕的第二层：版本号参与指纹
        String actual = QlzgCalcNumbers.fingerprint("标的", "参数");
        assertEquals(sha256(QlzgCalcNumbers.ENGINE_VERSION + SEP + "标的" + SEP + "参数"), actual,
                "指纹的配方与这里重算的那一份不一致：要么 engine_version 没参与，要么分隔符变了。"
                        + "改配方会让库里已有的每一条指纹都失效，所以它必须是一次有意识的改动");
        assertNotEquals(sha256(SEP + "标的" + SEP + "参数"), actual,
                "把 engine_version 从摘要里去掉之后结果一样 —— 那它就是白写的，"
                        + "「改了算法却声称重算一致」这件事从此查不出来");
        assertNotEquals(sha256("9.9.9" + SEP + "标的" + SEP + "参数"), actual,
                "换一个版本号摘要不变 —— #42 判据⑤要的「留痕」就没了");

        // 🔴 而 engine_version 恰恰【不】在 canonicalInputParts 里，
        //    所以它进指纹只有 QlzgCalcNumbers 这一条路。删掉那一句 append，
        //    上面两条会同时红 —— 这就是它们存在的意义
        assertFalse(outcome.context().canonicalInputParts().contains(QlzgCalcNumbers.ENGINE_VERSION),
                "canonicalInputParts 里也出现了版本号，那它就进了指纹两次："
                        + "升版时两处都要改，漏一处的表现是指纹照样变、看不出漏了");
    }

    // ============ 纠正 6：canonicalValue 必须【两侧】都钉住 ============

    @Test
    @DisplayName("🔴 纠正 6 的一侧：没有逐案系数时 canonicalValue 与加 jsonValue 那一维之前逐字节相同")
    void aParamWithoutPerCaseJsonKeepsItsOldCanonicalValue() {
        // 🔴 这三行字面量就是【加 jsonValue 之前】的完整实现：
        //    numValue 非空 → plain(numValue)；否则 strValue；两者都空 → 空串。
        //    存量档案（收益法 / 成本法，以及因素模型上线前的全部测算）的
        //    input_snapshot 与指纹都是按它算出来的，而那份档案要存 30 年 ——
        //    它漂一位，「同一份口径重新确认一次再跑」就会被判成「结果变了」，
        //    报告被标 STALE、R35 判 BLOCK，而评估师什么都没改
        assertEquals("0.0600", frozen("capitalization_rate",
                new BigDecimal("0.0600"), null, null).canonicalValue());
        assertEquals("OBSERVE", frozen("condition_rate_method",
                null, "OBSERVE", null).canonicalValue());
        assertEquals("", frozen("k", null, null, null).canonicalValue());

        // 🔴 空 Map 与 null 走同一支：canonicalJson 对两者一律返回 null。
        //    少了这一条，「冻结时没录因素明细」与「录了但一条都没选中」
        //    会得到两个不同的指纹，而它们在算式上是同一件事
        assertEquals("0.0600", frozen("capitalization_rate",
                new BigDecimal("0.0600"), null, Map.of()).canonicalValue());
    }

    @Test
    @DisplayName("🔴🔴 纠正 6 的另一侧：改一个案例的逐案系数指纹就变——哪怕代表值分毫未动")
    void aPerCaseCoefficientChangeMovesTheFingerprintEvenWhenTheRepresentativeDoesNot() {
        stubCategory(MARKET_COMPARISON);

        // 🔴 两组系数【刻意】代表值相同：(0.9700 + 1.0300) / 2 = 1.0000，
        //    (0.9800 + 1.0200) / 2 也 = 1.0000。
        //    这正是漏扩 canonicalValue 时的失效形状 —— numValue 一模一样、
        //    D5 判据①照过（同一份输入跑 5 次仍然五次一致），
        //    而归档的 input_snapshot 已经不再描述产生那个数字的输入
        EngineOutcome left = engine.run(perCaseCommand("0.9700", "1.0300"));
        EngineOutcome right = engine.run(perCaseCommand("0.9800", "1.0200"));
        assertTrue(left.success(), String.valueOf(left.errorMessage()));
        assertTrue(right.success(), String.valueOf(right.errorMessage()));

        // ① 前提：代表值确实相同。不相同的话本用例测的就不是「漏扩 canonicalValue」
        assertEquals(0, left.context().paramNum("adj_location")
                        .compareTo(right.context().paramNum("adj_location")),
                "两组系数的代表值本该相同，夹具没配对");

        // ② 逐案通道确实被走通了（不是回落到代表值）
        assertEquals(new BigDecimal("0.9700"), left.context().paramJsonNum("adj_location", 1));
        assertEquals(new BigDecimal("1.0300"), left.context().paramJsonNum("adj_location", 2));
        assertEquals(new BigDecimal("0.9800"), right.context().paramJsonNum("adj_location", 1));

        // ③ 🔴 canonicalInputParts 里必须看得到逐案系数 —— 这一条<b>直接</b>钉 canonicalValue()
        //    ⚠️ 下面那条「指纹变了」钉<b>不住</b>它：result_value 与逐步输出也在指纹里，
        //    逐案系数一变它们跟着变，于是把 canonicalValue 改回「只读 num/str」之后
        //    指纹照样移动（本次实测：那个变异体在本用例上<b>全绿</b>）。
        //    留这一条的理由是纵深 —— 哪天比较法不再逐案输出步骤
        //    （改成先聚合再施加一次），指纹对逐案系数的覆盖就只剩 canonicalInputParts 这一条路
        String leftParts = String.join(SEP, left.context().canonicalInputParts());
        assertTrue(leftParts.contains("0.9700"), leftParts);
        assertFalse(leftParts.contains("0.9800"), leftParts);
        assertNotEquals(leftParts, String.join(SEP, right.context().canonicalInputParts()),
                "两组逐案系数在 canonicalInputParts 里长得一样 —— canonicalValue 没有把 jsonValue 带进去");

        // ④ 指纹与评估值也确实跟着变（走通了逐案通道，几个案例没有共用代表值）
        assertNotEquals(left.fingerprint(), right.fingerprint(),
                "逐案系数变了而指纹没变");
        assertNotEquals(plain(left.result().getResultValue()), plain(right.result().getResultValue()),
                "两组逐案系数算出了同一个评估值 —— 那说明算式压根没走逐案通道，"
                        + "几个案例共用了代表值");

        // ⑤ 归档要读得出来：指纹是个哈希，三年后翻档案的人要能对着
        //    input_snapshot 读出「当时用的是哪几个数」。
        //    🔴 这一条与 ③ 是<b>两份</b>覆盖：input_snapshot 的 value_json 由
        //    buildInputSnapshot 独立写入，不经 canonicalValue ——
        //    所以「档案说谎」这个失效形状已经被它堵住了，③ 堵的是指纹那一路
        String leftJson = JsonUtils.toJsonString(left.inputSnapshot());
        assertTrue(leftJson.contains("0.9700"), leftJson);
        assertFalse(leftJson.contains("0.9800"), leftJson);
    }

    @Test
    @DisplayName("🔴🔴 纠正 6 的本体：canonicalValue 自己带上 jsonValue——代表值相同也要分出两个文本")
    void canonicalValueCarriesThePerCaseCoefficients() {
        // 🔴 本用例<b>不经引擎</b>：直接造两个 FrozenParam 比 canonicalValue。
        //    上面那个用例走引擎，而引擎的指纹里还有 result_value 与逐步输出，
        //    它们会替 canonicalValue 把「系数变了」这件事说出来 ——
        //    于是把 canonicalValue 改回旧实现，那个用例照样绿（本次实测）。
        //    要钉住这一行，就得让断言的入参<b>只有</b>它
        FrozenParam left = frozen("adj_location", representative("0.9700", "1.0300"), null,
                perCase("0.9700", "1.0300"));
        FrozenParam right = frozen("adj_location", representative("0.9800", "1.0200"), null,
                perCase("0.9800", "1.0200"));

        // 前提：代表值逐字节相同（都是 1.0000）。不相同的话下面那条断言
        // 测的就是「numValue 不同」，与 jsonValue 无关
        assertEquals(left.numValue(), right.numValue(),
                "两组系数的代表值本该相同，夹具没配对");

        // 🔴 主要内容
        assertNotEquals(left.canonicalValue(), right.canonicalValue(),
                "代表值相同、逐案系数不同的两个参数给出了同一个 canonicalValue。"
                        + "后果：canonicalInputParts 描述不出这次改动，"
                        + "指纹对逐案系数的覆盖只剩「算式恰好把它反映进结果值」这一条偶然的路");

        // 🔴 而且它是<b>因为逐案系数</b>才不同的，不是碰巧：文本里要读得出那两个数
        assertTrue(left.canonicalValue().contains("0.9700"), left.canonicalValue());
        assertTrue(left.canonicalValue().contains("1.0300"), left.canonicalValue());

        // 🔴 与「压根没有逐案系数」那一支也分得开：同一个代表值 1.0000，
        //    一个是「53 项因素聚合出来的 1.0000」、一个是「参数库里手填的 1.0000」，
        //    而它们在算式上不是一回事（前者每个案例各走各的）
        assertNotEquals(left.canonicalValue(),
                frozen("adj_location", left.numValue(), null, null).canonicalValue(),
                "有逐案系数与没有逐案系数的 canonicalValue 相同 —— "
                        + "于是「冻结时录了因素明细」这件事在指纹里查不出来");
    }

    /**
     * 重算一份 SHA-256，形状与 {@code QlzgCalcNumbers#fingerprint} 逐字对齐
     *
     * <p>🔴 这是<b>全仓唯一</b>一处把那个配方写了第二遍的地方，而这是刻意的：
     * 判据⑤要证的是「换一个版本号，指纹就变」，而 {@link QlzgCalcNumbers#ENGINE_VERSION}
     * 是 {@code static final String} 常量 —— javac 会把它<b>内联</b>进调用点的字节码，
     * 所以 {@code ReflectionTestUtils.setField} 改它<b>不会</b>改变 {@code fingerprint} 的行为
     * （反射能改字段值，改不了已经内联的那份副本）。
     * 剩下两条路：把版本号做成 {@code fingerprint} 的入参，或者在测试里重算一遍。
     *
     * <p>🔴 不选前者：那等于把「用哪个版本号」这件事交到<b>每一个调用方</b>手里，
     * 而 §11.4.2 第 4 条要防的正是调用方拿错版本号 —— 一个测试的可测性
     * 不值得换来一个新的失效面。
     */
    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ==================== 夹具 ====================

    /**
     * 算子是<b>真实现</b>，只把 {@code categoryService} 接上：
     * 四个都 {@code extends QlzgRealEstateOperator}，它的 {@code supports} 要查品类的
     * {@code subject_type}。方法那四个不接（{@code ValuationMethod#supports} 在
     * {@code run} 的路径上压根不被调用），留 null 是为了让「算式里偷偷查了一次品类」
     * 这种改动<b>立刻 NPE</b>，而不是被一个 mock 安静地吞掉
     */
    private QlzgOperator operator(QlzgOperator instance) {
        ReflectionTestUtils.setField(instance, "categoryService", categoryService);
        return instance;
    }

    private void stubCategory(String... allowedMethodCodes) {
        QlzgMethodCodes codes = new QlzgMethodCodes();
        codes.setAllowed(List.of(allowedMethodCodes));
        codes.setRecommended(List.of());
        codes.setForbidden(List.of());
        when(categoryService.getMethodCodes(CATEGORY)).thenReturn(codes);

        // 🔴 返回空表 = 不给任何参数声明 scale / rounding，于是 assembleContext 的 normalize
        //    原样放过冻结值。这是刻意的：本测试要验的是「同一份输入」，
        //    而归一化会把 1.02 变成 1.0200，让期望值与 QlzgValuationMethodArithmeticTest
        //    里已经钉住的那一批对不上 —— 那两个文件就该用同一套数
        when(categoryService.getParamSchemaItems(eq(CATEGORY), any())).thenReturn(List.of());

        QlzgCategoryDO category = new QlzgCategoryDO();
        category.setSubjectType(QlzgSubjectTypeEnum.REAL_ESTATE.getType());
        when(categoryService.getVisibleCategory(CATEGORY)).thenReturn(category);
    }

    /** 五步修正链 1.00 × 1.02 × 0.98 × 1.00 × 1.00 = 0.9996；一条案例 1500000/100㎡ = 15000 元/㎡ */
    private EngineCommand marketCommand() {
        return command(MARKET_COMPARISON,
                attrs("building_area", "120.00", "area_type", "BUILDING"),
                List.of(num("adj_transaction", "1.00"),
                        num("adj_market_time", "1.02"),
                        num("adj_location", "0.98"),
                        num("adj_physical", "1.00"),
                        num("adj_equity", "1.00")),
                List.of(scored(11L, 1, caseRow("1500000", null, "100"))));
    }

    private EngineCommand incomeCommand() {
        return command(INCOME_APPROACH,
                attrs("annual_potential_income", "120000", "building_area", "120.00"),
                List.of(num("capitalization_rate", "0.06"),
                        num("vacancy_rate", "0.05"),
                        num("operating_expense_ratio", "0.30")),
                List.of());
    }

    /** 成本法走<b>观察法</b>那一档：它不要求经济寿命，也就不要求基准日 */
    private EngineCommand costCommand() {
        return command(COST,
                attrs("building_area", "80.00", "observed_condition_rate", "0.65"),
                List.of(num("replacement_cost", "2500"),
                        str("condition_rate_method", "OBSERVE")),
                List.of());
    }

    private EngineCommand developmentCommand() {
        return command(HYPOTHETICAL_DEVELOPMENT,
                attrs("developed_value", "5000000", "building_area", "120.00"),
                List.of(num("replacement_cost", "3000"),
                        num("development_tax_fee_rate", "0.05"),
                        num("development_profit_rate", "0.15")),
                List.of());
    }

    private static EngineCommand command(String methodCode, Map<String, Object> subjectAttrs,
                                         List<QlzgParamSnapshotDO> snapshots,
                                         List<ScoredCase> caseSet) {
        return new EngineCommand(77001L, 9001L, "某小区 3 幢 1 单元 501 室", 8001L, CATEGORY,
                BASE_DATE, subjectAttrs, methodCode, snapshots, caseSet, new LinkedHashMap<>());
    }

    /**
     * 🔴 {@code LinkedHashMap} 而不是 {@code Map.of}：后者不保证遍历序
     *
     * <p>🔴 值<b>原样放进去，不在这里转 {@code BigDecimal}</b>，与
     * {@code QlzgValuationMethodArithmeticTest#attrs} 一致：{@code area_type} 的值是
     * {@code "BUILDING"} 这种枚举码，转 {@code BigDecimal} 直接抛 {@code NumberFormatException}；
     * 而 {@code building_area} 传的是<b>字符串</b> {@code "120.00"} 也不是数——
     * 方法内部自己按 {@code String} 读并转，测试替它转一次就是替它把「读到脏值」这条路堵掉了
     */
    private static Map<String, Object> attrs(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static QlzgParamSnapshotDO num(String key, String value) {
        QlzgParamSnapshotDO row = base(key);
        row.setFrozenValueNum(new BigDecimal(value));
        return row;
    }

    private static QlzgParamSnapshotDO str(String key, String value) {
        QlzgParamSnapshotDO row = base(key);
        row.setFrozenValueStr(value);
        return row;
    }

    /**
     * 🔴 {@code id} 一律留 {@code null}：它是自增编号，同一份口径确认两次会得到两个不同的 id。
     * 让它进快照的话，判据①会在<b>第二次</b>跑就红 —— 而两次的口径其实一模一样
     */
    private static QlzgParamSnapshotDO base(String key) {
        QlzgParamSnapshotDO row = new QlzgParamSnapshotDO();
        row.setParamKey(key);
        row.setSourceType(QlzgParamSourceTypeEnum.ORG_INTERNAL.getType());
        return row;
    }

    private static ScoredCase scored(Long caseId, Integer sort, QlzgCaseDO row) {
        return new ScoredCase(null, caseId, sort, new BigDecimal("88.0"),
                new LinkedHashMap<>(), List.of(1, 2, 3), 151L, row);
    }

    /** 🔴 {@code unitPrice} 刻意不填：填了的话比较法会跳过「总价 ÷ 面积」那一步，
     *  而本测试要走的正是那一步 */
    private static QlzgCaseDO caseRow(String transactionPrice, String realPriceRestored,
                                      String buildingArea) {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setTransactionPrice(new BigDecimal(transactionPrice));
        row.setRealPriceRestored(realPriceRestored == null ? null : new BigDecimal(realPriceRestored));
        row.setBuildingArea(buildingArea == null ? null : new BigDecimal(buildingArea));
        row.setTransactionDate(LocalDate.of(2025, 6, 1));
        return row;
    }

    /**
     * 🔴 逐案系数那一组的夹具：两个案例、<b>不同的</b>成交价
     *
     * <p>⚠️ 两个案例的价格刻意<b>不同</b>（1500000/100 与 1600000/100）：
     * 比较法第 3 步是算术平均，而平均是<b>线性</b>的 ——
     * 两个案例单价相同时 {@code mean(单价 × 系数)} 恒等于 {@code 单价 × mean(系数)}，
     * 于是「两组系数的代表值相同」会顺带让「两组评估值也相同」，
     * 断言 ④ 就再也测不出算式到底有没有走逐案通道。价格不同才有：
     * {@code 15000×0.9700} 与 {@code 16000×1.0300} 的平均是 15515，
     * 而 {@code 15000×0.9800} 与 {@code 16000×1.0200} 的平均是 15510
     *
     * <p>🔴 {@code source_type} 必须<b>显式</b>覆成 {@code FACTOR_DERIVED}：
     * {@link #base(String)} 默认写 {@code ORG_INTERNAL}，而
     * {@code QlzgCalcEngineServiceImpl#perCaseCoefficients} 与
     * {@code MarketComparisonMethod#requirePerCaseCoefficients} 都拿它作判据。
     * 不覆的话引擎会<b>静默忽略</b> {@code frozen_value_json}、两组都回落到 1.0000，
     * 本用例在断言 ③ 上红 —— 而那个红与它真正要防的失效形状毫无关系，
     * 下一个人会把它当噪音改掉
     */
    private EngineCommand perCaseCommand(String coefficientForSortOne, String coefficientForSortTwo) {
        BigDecimal one = new BigDecimal(coefficientForSortOne);
        BigDecimal two = new BigDecimal(coefficientForSortTwo);

        QlzgParamSnapshotDO location = base("adj_location");
        location.setSourceType(QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType());
        // 🔴 键是【名次】不是 caseId（纠正 5）：caseId 是自增编号，进指纹会让
        //    「同一份口径重新确认一次再跑」被判成「结果变了」，报告被标 STALE、R35 判 BLOCK
        Map<String, Object> bySort = new LinkedHashMap<>();
        bySort.put("1", plain(one));
        bySort.put("2", plain(two));
        location.setFrozenValueJson(bySort);
        // 代表值 = 两个案例系数的算术平均。🔴 两组夹具刻意让这个数【相同】，
        //    这正是漏扩 canonicalValue 时的失效形状
        location.setFrozenValueNum(QlzgFactorAggregator.representative(List.of(one, two), 4));

        return command(MARKET_COMPARISON,
                attrs("building_area", "120.00", "area_type", "BUILDING"),
                List.of(num("adj_transaction", "1.00"),
                        num("adj_market_time", "1.00"),
                        location,
                        num("adj_physical", "1.00"),
                        num("adj_equity", "1.00")),
                List.of(scored(11L, 1, caseRow("1500000", null, "100")),
                        scored(12L, 2, caseRow("1600000", null, "100"))));
    }

    /**
     * 直接造一个 {@link FrozenParam}，<b>绕开</b>引擎装配
     *
     * <p>🔴 纠正 6 那一侧钉的是 {@code canonicalValue()} 的<b>字面量</b>，
     * 中间多一层装配就多一处「测试对了、实现错了」的缝：
     * 装配方（{@code assembleContext}）会按 {@code param_schema} 声明的 scale 归一，
     * 而 {@link #stubCategory} 刻意返回空的 schema —— 于是那条路测的是「不归一时」的形状，
     * 换个品类配置期望值就得跟着改。直接构造则与配置无关
     *
     * <p>⚠️ {@code scale} 给 4 / {@code rounding} 给 {@code HALF_UP}：
     * 这两项<b>不参与</b> {@code canonicalValue()}（归一化发生在装配那一刻，不在 record 里），
     * 所以给什么都不影响断言 —— 给一个真实值只是为了不让下一个人以为它参与了
     */
    private static FrozenParam frozen(String key, BigDecimal numValue, String strValue,
                                      Map<Integer, BigDecimal> jsonValue) {
        return new FrozenParam(null, key, numValue, strValue, jsonValue,
                QlzgParamSourceTypeEnum.ORG_INTERNAL.getType(), "演示依据", 4, "HALF_UP");
    }

    /**
     * {@link FrozenParam} 那一侧的逐案系数形状：名次 → 系数
     *
     * <p>⚠️ 与 {@link #perCaseCommand} 里那个 {@code Map<String, Object>}（DO 的
     * {@code frozen_value_json} 列的形状，键是字符串）<b>不是</b>同一个类型 ——
     * 两者之间的转换正是 {@code QlzgCalcEngineServiceImpl#perCaseCoefficients} 干的活，
     * 而它已经被那个走引擎的用例覆盖了
     */
    private static Map<Integer, BigDecimal> perCase(String forSortOne, String forSortTwo) {
        Map<Integer, BigDecimal> map = new LinkedHashMap<>();
        map.put(1, new BigDecimal(forSortOne));
        map.put(2, new BigDecimal(forSortTwo));
        return map;
    }

    /** 🔴 代表值走<b>生产代码</b>算，不在测试里重算一遍平均：
     *  重算一次的话「平均的口径改了」这件事就没人发现了 */
    private static BigDecimal representative(String forSortOne, String forSortTwo) {
        return QlzgFactorAggregator.representative(
                List.of(new BigDecimal(forSortOne), new BigDecimal(forSortTwo)), 4);
    }

}
