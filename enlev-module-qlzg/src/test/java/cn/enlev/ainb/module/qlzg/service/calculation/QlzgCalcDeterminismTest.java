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
import cn.enlev.ainb.module.qlzg.engine.valuation.HypotheticalDevelopmentMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.IncomeApproachMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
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

}
