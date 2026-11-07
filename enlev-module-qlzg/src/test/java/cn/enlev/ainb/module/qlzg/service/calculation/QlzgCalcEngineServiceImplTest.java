package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.engine.operator.AdjustmentChain;
import cn.enlev.ainb.module.qlzg.engine.operator.QlzgOperator;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcContext;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcResult;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.engine.valuation.ScoredCase;
import cn.enlev.ainb.module.qlzg.engine.valuation.ValuationMethod;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineService.EngineCommand;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineService.EngineOutcome;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMethodCodes;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_CASE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_INPUT_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_NOT_ALLOWED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_NOT_IMPLEMENTED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_OPERATOR_AMBIGUOUS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_OPERATOR_NOT_IMPLEMENTED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_OPERATOR_UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCalcEngineServiceImpl} 的单元测试
 *
 * <h3>🔴 本类<b>不碰数据库</b>，这是刻意的</h3>
 * 引擎的全部职责是「把输入装配成一个规范形状，再算出一个指纹」，
 * 写库是 {@code QlzgCalculationServiceImpl} 的事。这条分工让 D5 那个
 * 「同输入两次跑 bit 级一致」的判据可以在<b>纯内存</b>里验：
 * 若引擎自己读库，判据就得先冻住整个 H2 夹具，
 * 于是它退化成一个「谁也不想维护」的一次性手工测试。
 *
 * <h3>🔴 注册表是懒建 + 缓存的，所以每个用例都要一个新引擎实例</h3>
 * {@code methodRegistry} / {@code operatorRegistry} 建一次就冻住。
 * 用例之间共用一个实例的话，「往列表里再加一个重复实现」这类用例
 * 会读到上一个用例已经建好的表 —— 而它<b>不报错，只是恒绿</b>。
 *
 * @author 走进新时代
 */
class QlzgCalcEngineServiceImplTest extends BaseMockitoUnitTest {

    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final String MARKET_COMPARISON = "MARKET_COMPARISON";
    private static final String INCOME_APPROACH = "INCOME_APPROACH";
    private static final String ADJUSTMENT_CHAIN = "ADJUSTMENT_CHAIN";
    private static final String RATIO_CALCULATOR = "RATIO_CALCULATOR";

    @Mock
    private QlzgCategoryService categoryService;

    private final List<ValuationMethod> methods = new ArrayList<>();
    private final List<QlzgOperator> operators = new ArrayList<>();

    private QlzgCalcEngineServiceImpl engine;

    @BeforeEach
    void setUp() {
        methods.clear();
        operators.clear();
        engine = newEngine();
    }

    /** 🔴 每次都造新实例，理由见类注释「注册表是懒建 + 缓存的」那一段 */
    private QlzgCalcEngineServiceImpl newEngine() {
        QlzgCalcEngineServiceImpl impl = new QlzgCalcEngineServiceImpl();
        ReflectionTestUtils.setField(impl, "categoryService", categoryService);
        ReflectionTestUtils.setField(impl, "valuationMethods", methods);
        ReflectionTestUtils.setField(impl, "operators", operators);
        return impl;
    }

    // =========================================================================
    // resolveMethod
    // =========================================================================

    @Nested
    @DisplayName("resolveMethod：四问的顺序")
    class ResolveMethod {

        @Test
        @DisplayName("码不在 24 个里 → UNKNOWN，且不去查品类（顺序 ① 先于 ②）")
        void unknownCodeShortCircuits() {
            // 🔴 这条钉的是 resolveMethod 的**顺序**，不是它的返回值。
            //    先查 Bean 注册表的话，一个拼错的方法码会报「平台尚未实现」，
            //    而那句话让评估师去等一个永远不会来的版本
            assertRejected(() -> engine.resolveMethod("NOT_A_METHOD", CATEGORY),
                    CALCULATION_METHOD_UNKNOWN, "NOT_A_METHOD");
            verifyNoInteractions(categoryService);
        }

        @Test
        @DisplayName("品类不允许 → NOT_ALLOWED，且不去查注册表（顺序 ② 先于 ③）")
        void notAllowedShortCircuits() {
            methods.add(new FakeMethod(INCOME_APPROACH));
            when(categoryService.getMethodCodes(CATEGORY)).thenReturn(methodCodes(List.of()));

            assertRejected(() -> engine.resolveMethod(INCOME_APPROACH, CATEGORY),
                    CALCULATION_METHOD_NOT_ALLOWED, "收益法");
        }

        @Test
        @DisplayName("品类允许但没有实现 → NOT_IMPLEMENTED")
        void notImplemented() {
            when(categoryService.getMethodCodes(CATEGORY))
                    .thenReturn(methodCodes(List.of(INCOME_APPROACH)));

            assertRejected(() -> engine.resolveMethod(INCOME_APPROACH, CATEGORY),
                    CALCULATION_METHOD_NOT_IMPLEMENTED, "收益法");
        }

        @Test
        @DisplayName("三问都过 → 返回那个 Bean 本身")
        void resolvesTheBean() {
            FakeMethod method = new FakeMethod(MARKET_COMPARISON);
            methods.add(method);
            when(categoryService.getMethodCodes(CATEGORY))
                    .thenReturn(methodCodes(List.of(MARKET_COMPARISON)));

            assertSame(method, engine.resolveMethod(MARKET_COMPARISON, CATEGORY));
        }

        @Test
        @DisplayName("品类的 method_codes 解析不出来时不拦（null → 跳过第 ② 问）")
        void nullMethodCodesIsNotABlock() {
            FakeMethod method = new FakeMethod(MARKET_COMPARISON);
            methods.add(method);
            when(categoryService.getMethodCodes(CATEGORY)).thenReturn(null);

            // 🔴 老品类的 method_codes 列可空，把它当「一个都不许用」会让整个品类不可测算，
            //    而报错文案会指向方法而不是品类配置
            assertSame(method, engine.resolveMethod(MARKET_COMPARISON, CATEGORY));
        }

        @Test
        @DisplayName("两个实现声明同一个方法码 → METHOD_DUPLICATE，不是「取第一个」")
        void duplicateMethodCodeIsFatal() {
            methods.add(new FakeMethod(MARKET_COMPARISON));
            methods.add(new FakeMethod(MARKET_COMPARISON));
            when(categoryService.getMethodCodes(CATEGORY))
                    .thenReturn(methodCodes(List.of(MARKET_COMPARISON)));

            // 🔴 取第一个的话，结果取决于 Bean 的注册顺序，而那个顺序随机器而变 ——
            //    同一份输入在两台机器上算出两个数，正是 D5 要消灭的东西
            assertRejected(() -> engine.resolveMethod(MARKET_COMPARISON, CATEGORY),
                    CALCULATION_METHOD_DUPLICATE, MARKET_COMPARISON);
        }

        @Test
        @DisplayName("实现声明的码不在 §8.5 的 24 个里 → IllegalStateException（不是错误码）")
        void methodCodeOutsideTheVocabularyIsACodeDefect() {
            methods.add(new FakeMethod("MADE_UP_METHOD"));
            when(categoryService.getMethodCodes(CATEGORY))
                    .thenReturn(methodCodes(List.of(MARKET_COMPARISON)));

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> engine.resolveMethod(MARKET_COMPARISON, CATEGORY));
            assertTrue(ex.getMessage().contains("MADE_UP_METHOD"), ex.getMessage());
        }

        @Test
        @DisplayName("methodCode() 返回空白 → IllegalStateException")
        void blankMethodCodeIsACodeDefect() {
            methods.add(new FakeMethod("  "));
            when(categoryService.getMethodCodes(CATEGORY))
                    .thenReturn(methodCodes(List.of(MARKET_COMPARISON)));

            assertThrows(IllegalStateException.class,
                    () -> engine.resolveMethod(MARKET_COMPARISON, CATEGORY));
        }
    }

    // =========================================================================
    // resolveOperator / validateOperators
    // =========================================================================

    @Nested
    @DisplayName("resolveOperator：（算子码，品类）二元组唯一")
    class ResolveOperator {

        @Test
        @DisplayName("码不在六个里 → OPERATOR_UNKNOWN")
        void unknownCode() {
            assertRejected(() -> engine.resolveOperator(QlzgOperator.class, "NOT_AN_OPERATOR", CATEGORY),
                    CALCULATION_OPERATOR_UNKNOWN, "NOT_AN_OPERATOR");
        }

        @Test
        @DisplayName("有实现但都不支持本品类 → OPERATOR_NOT_IMPLEMENTED")
        void noImplSupportsTheCategory() {
            operators.add(new FakeOperator(ADJUSTMENT_CHAIN, "SOME_OTHER_CATEGORY"));

            assertRejected(() -> engine.resolveOperator(QlzgOperator.class, ADJUSTMENT_CHAIN, CATEGORY),
                    CALCULATION_OPERATOR_NOT_IMPLEMENTED, CATEGORY);
        }

        @Test
        @DisplayName("两个实现都支持本品类 → OPERATOR_AMBIGUOUS，且文案里列出两个类名")
        void twoImplsSupportTheSameCategory() {
            operators.add(new FakeOperator(ADJUSTMENT_CHAIN, CATEGORY));
            operators.add(new FakeOperator(ADJUSTMENT_CHAIN, CATEGORY));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> engine.resolveOperator(QlzgOperator.class, ADJUSTMENT_CHAIN, CATEGORY));
            assertEquals(CALCULATION_OPERATOR_AMBIGUOUS.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("2 个实现"), ex.getMessage());
        }

        @Test
        @DisplayName("码对上了但接口类型不是调用方要的那个 → IllegalArgumentException")
        void typeMismatchIsNotAnErrorCode() {
            operators.add(new FakeOperator(RATIO_CALCULATOR, CATEGORY));

            // 🔴 这一支是「有人让一个比率算子返回 operatorCode()=ADJUSTMENT_CHAIN」，
            //    它是代码缺陷而不是配置问题，所以不给错误码
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> engine.resolveOperator(AdjustmentChain.class, RATIO_CALCULATOR, CATEGORY));
            assertTrue(ex.getMessage().contains(AdjustmentChain.class.getSimpleName()), ex.getMessage());
        }

        @Test
        @DisplayName("唯一实现 → 返回它本身")
        void resolvesTheOnlyImpl() {
            FakeOperator operator = new FakeOperator(ADJUSTMENT_CHAIN, CATEGORY);
            operators.add(operator);

            assertSame(operator, engine.resolveOperator(QlzgOperator.class, ADJUSTMENT_CHAIN, CATEGORY));
        }

        @Test
        @DisplayName("实现声明的码不在 §8.3 的六个里 → IllegalStateException")
        void operatorCodeOutsideTheVocabularyIsACodeDefect() {
            operators.add(new FakeOperator("MADE_UP_OPERATOR", CATEGORY));

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> engine.resolveOperator(QlzgOperator.class, ADJUSTMENT_CHAIN, CATEGORY));
            assertTrue(ex.getMessage().contains("MADE_UP_OPERATOR"), ex.getMessage());
        }

        @Test
        @DisplayName("validateOperators：方法声明的算子缺一个就在装配期炸，不等运行到那一行")
        void validateOperatorsFailsEarly() {
            FakeMethod method = new FakeMethod(MARKET_COMPARISON);
            method.requiredOperators = List.of(ADJUSTMENT_CHAIN, RATIO_CALCULATOR);
            operators.add(new FakeOperator(ADJUSTMENT_CHAIN, CATEGORY));

            assertRejected(() -> engine.validateOperators(method, CATEGORY),
                    CALCULATION_OPERATOR_NOT_IMPLEMENTED, CATEGORY);
        }

        @Test
        @DisplayName("validateOperators：不声明算子的方法一次也不查注册表")
        void validateOperatorsSkipsMethodsThatNeedNone() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.requiredOperators = List.of();
            // 🔴 故意放一个会在建表时抛 IllegalStateException 的坏算子：
            //    若 validateOperators 对「不声明算子」的方法也去建表，本用例就会抛。
            //    一个不需要算子的方法不该因为**别的**算子配错而测算不了
            operators.add(new FakeOperator("MADE_UP_OPERATOR", CATEGORY));

            engine.validateOperators(method, CATEGORY);
        }
    }

    // =========================================================================
    // assembleContext
    // =========================================================================

    @Nested
    @DisplayName("assembleContext：规范化")
    class AssembleContext {

        @Test
        @DisplayName("command 为 null / subjectId 为 null / categoryCode 空白 → IllegalArgumentException")
        void rejectsIncompleteCommands() {
            assertThrows(IllegalArgumentException.class, () -> engine.assembleContext(null));
            assertThrows(IllegalArgumentException.class,
                    () -> engine.assembleContext(command(null, CATEGORY)));
            assertThrows(IllegalArgumentException.class,
                    () -> engine.assembleContext(command(1024L, "  ")));
            verifyNoInteractions(categoryService);
        }

        @Test
        @DisplayName("按 param_schema 声明的 scale 归一冻结值：0.06 → 0.0600")
        void normalizesScaleFromTheSchema() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                    .thenReturn(List.of(schemaItem("capitalization_rate", 4, "HALF_UP")));

            CalcContext ctx = engine.assembleContext(commandWithSnapshot(
                    snapshot(11L, "capitalization_rate", new BigDecimal("0.06"), null)));

            // 🔴 这一步是必须的：冻结时不做归一（落库的是用户提交的原样），
            //    不归一的话同一份口径两次分别提交 0.06 与 0.0600 会得到两个不同的指纹，
            //    而它们表达的口径完全一样
            assertEquals("0.0600", QlzgCalcNumbers.plain(ctx.paramNum("capitalization_rate")));
        }

        @Test
        @DisplayName("schema 没声明 scale 时原样保留，不猜一个精度")
        void keepsTheValueWhenScaleIsUndeclared() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                    .thenReturn(List.of(schemaItem("economic_life", null, null)));

            CalcContext ctx = engine.assembleContext(commandWithSnapshot(
                    snapshot(12L, "economic_life", new BigDecimal("50"), null)));

            assertEquals("50", QlzgCalcNumbers.plain(ctx.paramNum("economic_life")));
            assertNull(ctx.getParams().get("economic_life").scale());
        }

        @Test
        @DisplayName("认不出来的 rounding → 按 HALF_UP 处理，不抛")
        void unknownRoundingFallsBackToHalfUp() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                    .thenReturn(List.of(schemaItem("vacancy_rate", 2, "HALF_CEILING_TYPO")));

            CalcContext ctx = engine.assembleContext(commandWithSnapshot(
                    snapshot(13L, "vacancy_rate", new BigDecimal("0.125"), null)));

            // 🔴 rounding 是机构可配的开放字典，写错一个字母的后果不该是
            //    「这个品类的所有测算都跑不了」
            assertEquals("0.13", QlzgCalcNumbers.plain(ctx.paramNum("vacancy_rate")));
        }

        @Test
        @DisplayName("声明了 DOWN 就用 DOWN：rounding 以参数声明为准，不是引擎默认")
        void declaredRoundingWins() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                    .thenReturn(List.of(schemaItem("vacancy_rate", 2, "DOWN")));

            CalcContext ctx = engine.assembleContext(commandWithSnapshot(
                    snapshot(13L, "vacancy_rate", new BigDecimal("0.129"), null)));

            assertEquals("0.12", QlzgCalcNumbers.plain(ctx.paramNum("vacancy_rate")));
        }

        @Test
        @DisplayName("同一个 paramKey 出现两次 → 取最后一条")
        void duplicateParamKeyTakesTheLast() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                    .thenReturn(List.of(schemaItem("capitalization_rate", 4, "HALF_UP")));

            CalcContext ctx = engine.assembleContext(commandWithSnapshot(
                    snapshot(21L, "capitalization_rate", new BigDecimal("0.06"), null),
                    snapshot(22L, "capitalization_rate", new BigDecimal("0.07"), null)));

            assertEquals("0.0700", QlzgCalcNumbers.plain(ctx.paramNum("capitalization_rate")));
            assertEquals(Long.valueOf(22L), ctx.getParams().get("capitalization_rate").snapshotId());
        }

        @Test
        @DisplayName("paramKey 空白 / 整行为 null 的快照被跳过")
        void skipsBlankSnapshots() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any())).thenReturn(List.of());

            CalcContext ctx = engine.assembleContext(commandWithSnapshot(
                    null, snapshot(31L, "  ", BigDecimal.ONE, null)));

            assertTrue(ctx.getParams().isEmpty());
        }

        @Test
        @DisplayName("🔴 params 与 subjectAttrs 一律按 key 排序，不用调用方给的顺序")
        void mapsAreKeySorted() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                    .thenReturn(List.of(schemaItem("vacancy_rate", 4, null),
                            schemaItem("capitalization_rate", 4, null)));
            Map<String, Object> attrs = new LinkedHashMap<>();
            attrs.put("usage", "住宅");
            attrs.put("building_area", new BigDecimal("120.50"));
            attrs.put("area_type", "BUILDING");

            EngineCommand command = new EngineCommand(1L, 1024L, "标的", 512L, CATEGORY,
                    LocalDate.of(2026, 1, 1), attrs, INCOME_APPROACH,
                    List.of(snapshot(41L, "vacancy_rate", new BigDecimal("0.05"), null),
                            snapshot(42L, "capitalization_rate", new BigDecimal("0.06"), null)),
                    List.of(), Map.of("discount_convention", "END"));
            CalcContext ctx = engine.assembleContext(command);

            // 🔴 MySQL 的 json 列会重排对象键，于是「写进去再读出来」的键序不等于内存里那份，
            //    而键序直接进 canonicalInputParts()，也就是直接进指纹
            assertEquals(List.of("capitalization_rate", "vacancy_rate"),
                    new ArrayList<>(ctx.getParams().keySet()));
            assertEquals(List.of("area_type", "building_area", "usage"),
                    new ArrayList<>(ctx.getSubjectAttrs().keySet()));
        }

        @Test
        @DisplayName("switches 里有一个 null 键也不崩，且它排在最前")
        void nullKeyInSwitchesIsTolerated() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any())).thenReturn(List.of());
            Map<String, Object> switches = new LinkedHashMap<>();
            switches.put("b", 2);
            switches.put(null, 1);
            switches.put("a", 3);

            EngineCommand command = new EngineCommand(1L, 1024L, null, null, CATEGORY,
                    null, null, INCOME_APPROACH, List.of(), null, switches);
            CalcContext ctx = engine.assembleContext(command);

            // 🔴 用 TreeMap 会在 null 键上抛 NPE，而 switches 是外部传进来的
            assertEquals("[null, a, b]", new ArrayList<>(ctx.getSwitches().keySet()).toString());
        }

        @Test
        @DisplayName("caseSet 为 null → 空列表，不是 null")
        void nullCaseSetBecomesEmptyList() {
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any())).thenReturn(List.of());

            EngineCommand command = new EngineCommand(1L, 1024L, null, null, CATEGORY,
                    null, null, INCOME_APPROACH, null, null, null);
            CalcContext ctx = engine.assembleContext(command);

            // 🔴 让方法实现去做 null 判断的话，漏判的那一个会在某个品类上 NPE，
            //    而 NPE 会被引擎记成一次 FAILED 测算
            assertNotNull(ctx.getCaseSet());
            assertTrue(ctx.getCaseSet().isEmpty());
            assertEquals(QlzgCalcNumbers.ENGINE_VERSION, ctx.getEngineVersion());
        }
    }

    // =========================================================================
    // run
    // =========================================================================

    @Nested
    @DisplayName("run：不抛业务异常，失败也是一份 EngineOutcome")
    class Run {

        @Test
        @DisplayName("算成功 → success=true，output_snapshot 里带 fingerprint")
        void happyPath() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder()
                    .resultValue(new BigDecimal("1234567.89"))
                    .unitPrice(new BigDecimal("10245.67"))
                    .formulaText("V = A / R")
                    .steps(List.of(new CalcResult.Step(1, "net_income", "净收益", "A × (1 - 空置率)",
                            new BigDecimal("120000.00000000"))))
                    .disclosures(new LinkedHashMap<>(Map.of("capitalization_rate_basis", "参数库")))
                    .build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            EngineOutcome outcome = engine.run(commandWithSnapshot(
                    snapshot(51L, "capitalization_rate", new BigDecimal("0.06"), "参数库")));

            assertTrue(outcome.success());
            assertSame(method, outcome.method());
            assertEquals(new BigDecimal("1234567.89"), outcome.result().getResultValue());
            assertEquals(outcome.fingerprint(),
                    outcome.outputSnapshot().get(QlzgCalcEngineServiceImpl.OUT_KEY_FINGERPRINT));
            assertEquals(INCOME_APPROACH, outcome.inputSnapshot().get("method_code"));
            assertEquals(QlzgCalcNumbers.ENGINE_VERSION, outcome.inputSnapshot().get("engine_version"));
            assertNull(outcome.errorCode());
        }

        @Test
        @DisplayName("🔴 steps 落 output_snapshot 时是 List 不是 Map")
        void stepsAreAJsonArrayNotAnObject() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder()
                    .resultValue(BigDecimal.TEN)
                    .steps(List.of(new CalcResult.Step(1, "a", "第一步", "1", BigDecimal.ONE),
                            new CalcResult.Step(2, "b", "第二步", "2", BigDecimal.TEN),
                            new CalcResult.Step(10, "c", "第十步", "3", BigDecimal.ONE),
                            new CalcResult.Step(11, "d", "第十一步", "4", BigDecimal.ONE)))
                    .build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            EngineOutcome outcome = engine.run(commandWithSnapshot());
            Object steps = outcome.outputSnapshot().get(QlzgCalcEngineServiceImpl.OUT_KEY_STEPS);

            // 🔴 MySQL 的 json 列会按键长升序重排**对象**的键，而数组保序。
            //    用 Map<Integer, Step> 存的话读出来是 1, 10, 11, 2 —— 报告里的步骤乱序，
            //    而这件事不报错：每一行都在，只是次序不对
            assertInstanceOf(List.class, steps);
            List<?> list = (List<?>) steps;
            assertEquals(4, list.size());
            assertEquals(1, ((Map<?, ?>) list.get(0)).get("step_order"));
            assertEquals(11, ((Map<?, ?>) list.get(3)).get("step_order"));
        }

        @Test
        @DisplayName("🔴 指纹算的是值不是编号：换一批 snapshotId，指纹不变")
        void fingerprintIgnoresSnapshotIds() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder().resultValue(new BigDecimal("100.00")).build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            String first = engine.run(commandWithSnapshot(
                    snapshot(61L, "capitalization_rate", new BigDecimal("0.06"), null))).fingerprint();
            // 🔴 注册表已缓存，但这里不需要重建：算子与方法都没变
            String second = engine.run(commandWithSnapshot(
                    snapshot(9999L, "capitalization_rate", new BigDecimal("0.06"), null))).fingerprint();

            // 自增编号不许进指纹：同一份口径确认两次会得到两个 id，
            // 拿它参与指纹的话「同输入两次跑结果一致」在第二次跑就不成立
            assertEquals(first, second);
            assertNotNull(first);
            assertEquals(64, first.length());
        }

        @Test
        @DisplayName("🔴 值变了指纹就变：0.06 与 0.0600 归一后同指纹，0.07 不同")
        void fingerprintFollowsTheValueNotTheScale() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder().resultValue(new BigDecimal("100.00")).build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            String coarse = engine.run(commandWithSnapshot(
                    snapshot(71L, "capitalization_rate", new BigDecimal("0.06"), null))).fingerprint();
            String fine = engine.run(commandWithSnapshot(
                    snapshot(72L, "capitalization_rate", new BigDecimal("0.0600"), null))).fingerprint();
            String other = engine.run(commandWithSnapshot(
                    snapshot(73L, "capitalization_rate", new BigDecimal("0.07"), null))).fingerprint();

            assertEquals(coarse, fine);
            assertNotEquals(coarse, other);
        }

        @Test
        @DisplayName("🔴 input_snapshot 里不许出现 frozenAt 这类时刻字段")
        void inputSnapshotCarriesNoTimestamp() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder().resultValue(BigDecimal.TEN).build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            QlzgParamSnapshotDO row = snapshot(81L, "capitalization_rate", new BigDecimal("0.06"), null);
            row.setFrozenAt(LocalDate.of(2026, 1, 1).atStartOfDay());
            EngineOutcome outcome = engine.run(commandWithSnapshot(row));

            String json = String.valueOf(outcome.inputSnapshot());
            assertFalse(json.contains("frozen_at"), json);
            assertFalse(json.contains("frozenAt"), json);
            // 🔴 但 snapshotId 要在：它是「这个数从哪一行口径来的」审计线索，而它不进指纹
            assertTrue(json.contains("snapshot_id=81"), json);
        }

        @Test
        @DisplayName("结果值变了指纹就变（步骤也进指纹）")
        void fingerprintCoversStepsAndResult() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder()
                    .resultValue(new BigDecimal("100.00"))
                    .steps(List.of(new CalcResult.Step(1, "a", "第一步", "1", BigDecimal.ONE)))
                    .build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);
            String withStep = engine.run(commandWithSnapshot()).fingerprint();

            method.result = CalcResult.builder().resultValue(new BigDecimal("100.00")).build();
            String withoutStep = engine.run(commandWithSnapshot()).fingerprint();

            // 🔴 「数一样、算式不一样」是真实存在的漂移：
            //    比较法从算术平均改成加权平均，结果可能碰巧相等
            assertNotEquals(withStep, withoutStep);
        }

        @Test
        @DisplayName("方法抛 ServiceException → success=false，errorCode 就是那个码")
        void businessFailureBecomesAnOutcome() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            methods.add(method);
            when(categoryService.getMethodCodes(CATEGORY))
                    .thenReturn(methodCodes(List.of(INCOME_APPROACH)));
            // 🔴 不与 stubCategory 共用：STRICT_STUBS 下重新 stub 同一个方法会让前一个
            //    变成 UnnecessaryStubbingException，而那个报错指向的是**对的**那一条
            when(categoryService.getParamSchemaItems(eq(CATEGORY), any())).thenAnswer(invocation -> {
                throw new ServiceException(CALCULATION_INPUT_REQUIRED.getCode(),
                        "缺少必需输入：capitalization_rate");
            });

            EngineOutcome outcome = engine.run(commandWithSnapshot());

            assertFalse(outcome.success());
            assertEquals(CALCULATION_INPUT_REQUIRED.getCode(), outcome.errorCode());
            assertTrue(outcome.errorMessage().contains("capitalization_rate"), outcome.errorMessage());
            assertNull(outcome.result());
            // 🔴 装配失败时 context 为 null，但 input_snapshot 仍必须非空：
            //    那一列是 NOT NULL，没有兜底的话写 FAILED 行会在 NOT NULL 上再崩一次，
            //    于是评估师看到「系统异常」而不是那句他能自己修的提示
            assertNotNull(outcome.inputSnapshot());
            assertEquals(Boolean.TRUE, outcome.inputSnapshot().get("assemble_failed"));
        }

        @Test
        @DisplayName("引擎自己出缺陷（RuntimeException）→ success=false，errorCode 为 null，文案带异常类名")
        void internalFailureIsLoggedNotSwallowed() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.boom = new ArithmeticException("Division impossible");
            method.result = CalcResult.builder().resultValue(BigDecimal.TEN).build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            EngineOutcome outcome = engine.run(commandWithSnapshot());

            assertFalse(outcome.success());
            assertNull(outcome.errorCode());
            assertTrue(outcome.errorMessage().contains("ArithmeticException"), outcome.errorMessage());
            assertTrue(outcome.errorMessage().contains("Division impossible"), outcome.errorMessage());
        }

        @Test
        @DisplayName("需要案例集而一条都没有 → CALCULATION_CASE_REQUIRED（作为失败结果，不抛）")
        void missingCaseSetIsAFailedOutcome() {
            FakeMethod method = new FakeMethod(MARKET_COMPARISON);
            method.requiresCaseSet = true;
            methods.add(method);
            stubCategory(MARKET_COMPARISON);

            // 🔴 显式给方法码：共享夹具默认是 INCOME_APPROACH，
            //    而那两个「需要案例集」的分支只有比较法族会走到，
            //    拿错码的话得到的是 METHOD_NOT_ALLOWED 而不是 CASE_REQUIRED
            EngineOutcome outcome = engine.run(commandWithMethod(MARKET_COMPARISON));

            assertFalse(outcome.success());
            assertEquals(CALCULATION_CASE_REQUIRED.getCode(), outcome.errorCode());
        }

        @Test
        @DisplayName("需要案例集且给了 → 照常算，input_snapshot 的 case_set 只抄五个值列")
        void caseSetIsProjectedNotEmbedded() {
            FakeMethod method = new FakeMethod(MARKET_COMPARISON);
            method.requiresCaseSet = true;
            method.result = CalcResult.builder().resultValue(BigDecimal.TEN).build();
            methods.add(method);
            stubCategory(MARKET_COMPARISON);

            QlzgCaseDO row = new QlzgCaseDO();
            row.setId(9001L);
            row.setTransactionPrice(new BigDecimal("1000000.00"));
            row.setBuildingArea(new BigDecimal("100.00"));
            row.setUnitPrice(new BigDecimal("10000.00"));
            row.setTransactionDate(LocalDate.of(2025, 6, 1));
            row.setRemark("这句备注不进快照");
            ScoredCase scoredCase = new ScoredCase(700L, 9001L, 1, new BigDecimal("120"),
                    Map.of("SAME_DISTRICT", 20), List.of(1, 2, 3), 214L, row);

            EngineCommand command = new EngineCommand(1L, 1024L, "标的", 512L, CATEGORY,
                    LocalDate.of(2026, 1, 1), Map.of("building_area", new BigDecimal("120.00")),
                    MARKET_COMPARISON, List.of(), List.of(scoredCase), Map.of());
            EngineOutcome outcome = engine.run(command);

            assertTrue(outcome.success());
            List<?> caseSet = (List<?>) outcome.inputSnapshot().get("case_set");
            assertEquals(1, caseSet.size());
            Map<?, ?> one = (Map<?, ?>) caseSet.get(0);
            assertEquals(700L, ((Number) one.get("case_match_id")).longValue());
            assertEquals(214L, ((Number) one.get("deal_date_diff_days")).longValue());
            assertEquals(9001L, ((Number) one.get("case_id")).longValue());
            assertEquals("1000000.00", String.valueOf(one.get("transaction_price")));
            // 🔴 整行塞 QlzgCaseDO 等于把 createTime / updateTime 写进输入快照，
            //    而案例被人改过一次备注就会让指纹变 —— 但算式压根没用到那一列
            assertFalse(one.containsKey("remark"), String.valueOf(one));
            assertFalse(one.containsKey("createTime"), String.valueOf(one));
        }

        @Test
        @DisplayName("同一份输入跑两次 → 指纹逐字相同（D5 判据①的内存版）")
        void sameInputSameFingerprint() {
            FakeMethod method = new FakeMethod(INCOME_APPROACH);
            method.result = CalcResult.builder()
                    .resultValue(new BigDecimal("2000000.00"))
                    .unitPrice(new BigDecimal("16666.67"))
                    .formulaText("V = A / R")
                    .steps(List.of(new CalcResult.Step(1, "net_income", "净收益", "A × (1 - v)",
                            new BigDecimal("120000.00000000"))))
                    .disclosures(new LinkedHashMap<>(Map.of("k", "v")))
                    .build();
            methods.add(method);
            stubCategory(INCOME_APPROACH);

            EngineOutcome first = engine.run(commandWithSnapshot(
                    snapshot(91L, "capitalization_rate", new BigDecimal("0.06"), null)));
            EngineOutcome second = engine.run(commandWithSnapshot(
                    snapshot(91L, "capitalization_rate", new BigDecimal("0.06"), null)));

            assertEquals(first.fingerprint(), second.fingerprint());
            assertEquals(String.valueOf(first.inputSnapshot()), String.valueOf(second.inputSnapshot()));
            assertEquals(String.valueOf(first.outputSnapshot()), String.valueOf(second.outputSnapshot()));
        }
    }

    // =========================================================================
    // 夹具
    // =========================================================================

    private void stubCategory(String allowedMethod) {
        when(categoryService.getMethodCodes(CATEGORY)).thenReturn(methodCodes(List.of(allowedMethod)));
        when(categoryService.getParamSchemaItems(eq(CATEGORY), any()))
                .thenReturn(List.of(schemaItem("capitalization_rate", 4, "HALF_UP")));
    }

    private static QlzgMethodCodes methodCodes(List<String> allowed) {
        QlzgMethodCodes codes = new QlzgMethodCodes();
        codes.setAllowed(allowed);
        codes.setRecommended(List.of());
        codes.setForbidden(List.of());
        return codes;
    }

    private static QlzgParamSchemaItem schemaItem(String key, Integer scale, String rounding) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(key);
        item.setType("DECIMAL");
        item.setScope("PARAM");
        item.setScale(scale);
        item.setRounding(rounding);
        return item;
    }

    private static QlzgParamSnapshotDO snapshot(Long id, String key, BigDecimal num, String basis) {
        QlzgParamSnapshotDO row = new QlzgParamSnapshotDO();
        row.setId(id);
        row.setParamKey(key);
        row.setFrozenValueNum(num);
        row.setSourceType("PARAM_LIB");
        row.setBasis(basis);
        return row;
    }

    private static EngineCommand command(Long subjectId, String categoryCode) {
        return new EngineCommand(1L, subjectId, "标的", 512L, categoryCode,
                LocalDate.of(2026, 1, 1), Map.of(), INCOME_APPROACH, List.of(), List.of(), Map.of());
    }

    private EngineCommand commandWithSnapshot(QlzgParamSnapshotDO... snapshots) {
        return commandWithMethod(INCOME_APPROACH, snapshots);
    }

    /**
     * 🔴 用 {@code Arrays.asList} 而不是 {@code List.of}：后者见到 {@code null} 元素直接 NPE，
     * 而「整行为 null 的快照被跳过」正是要断的那件事，夹具必须先能把 null 递进去。
     *
     * <p>🔴 这个方法<b>刻意不叫</b> {@code commandWithSnapshot} 的重载：
     * {@code skipsBlankSnapshots} 要传 {@code null} 当第一个实参，
     * 而 {@code null} 同时匹配 {@code String} 与 {@code QlzgParamSnapshotDO}，两个重载会歧义到编译不过。
     */
    private EngineCommand commandWithMethod(String methodCode, QlzgParamSnapshotDO... snapshots) {
        return new EngineCommand(1L, 1024L, "标的", 512L, CATEGORY,
                LocalDate.of(2026, 1, 1), Map.of("building_area", new BigDecimal("120.00")),
                methodCode, Arrays.asList(snapshots), List.of(), Map.of());
    }

    /**
     * 🔴 断错误码而<b>不只</b>断文案片段
     *
     * <p>{@code assertServiceException} 比的是<b>格式化后的整句</b>，
     * 而这些文案刻意写得很长（要能独立回答「为什么」），改一个标点就让用例变红、
     * 红得毫无信息量。所以这里断两件事：错误码逐字相等（它是前端的分派依据），
     * 文案里<b>含</b>那一句关键的话（它是给人看的）。与
     * {@code QlzgCaseRecallServiceImplTest} 里的同名辅助是同一个口径。
     */
    private static void assertRejected(Runnable action, ErrorCode errorCode, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "（" + errorCode.getMsg() + "），实际文案：" + ex.getMessage());
        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

    private static final class FakeMethod implements ValuationMethod {

        private final String code;
        private List<String> requiredOperators = List.of();
        private boolean requiresCaseSet;
        private CalcResult result = CalcResult.builder().resultValue(BigDecimal.ONE).build();
        private RuntimeException boom;

        private FakeMethod(String code) {
            this.code = code;
        }

        @Override
        public String methodCode() {
            return code;
        }

        @Override
        public CalcResult calculate(CalcContext ctx) {
            if (boom != null) {
                throw boom;
            }
            return result;
        }

        @Override
        public List<String> requiredOperators() {
            return requiredOperators;
        }

        @Override
        public boolean supports(String categoryCode) {
            return true;
        }

        @Override
        public List<String> requiredParamKeys() {
            return List.of();
        }

        @Override
        public Set<String> requiredSubjectAttrs() {
            return Set.of();
        }

        @Override
        public boolean requiresCaseSet() {
            return requiresCaseSet;
        }
    }

    private static final class FakeOperator implements QlzgOperator {

        private final String code;
        private final String supportedCategory;

        private FakeOperator(String code, String supportedCategory) {
            this.code = code;
            this.supportedCategory = supportedCategory;
        }

        @Override
        public String operatorCode() {
            return code;
        }

        @Override
        public boolean supports(String categoryCode) {
            return supportedCategory.equals(categoryCode);
        }
    }

}
