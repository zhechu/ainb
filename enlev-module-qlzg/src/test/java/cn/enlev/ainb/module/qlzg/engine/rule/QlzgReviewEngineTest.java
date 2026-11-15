package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgReviewEngine} 与 {@link QlzgReviewVerdict} 的单元测试
 *
 * <h3>🔴 本类钉的一半是<b>形状</b>，不是行为</h3>
 * 「预览与落库共用同一条判定路」这件事<b>没法用行为断言证明</b> ——
 * 两条路各自跑一遍、结果一样，测试就绿了，而它绿的原因是「今天还没人分叉」，
 * 不是「分叉不了」。所以这里用两条反射断言把形状钉死：
 * <ul>
 * <li>{@link Shape#engineHasExactlyOneEntryPoint}：引擎对外只有
 *     {@code evaluate(QlzgReportDO)} 一个方法。谁要加一个
 *     {@code evaluate(report, boolean persist)}，这条就红；</li>
 * <li>{@link Shape#engineHoldsNoWriteSideMapper}：引擎的字段里没有
 *     {@code dal.mysql.review} 包（运行结果那三张表）的任何 Mapper。
 *     拿不到写句柄，「预览那条路偷偷写了一行」在编译期就不成立。</li>
 * </ul>
 * 两条断言的报错都写着<b>为什么</b>不许改，而不只是「不许改」——
 * 一个只说「不许」的守卫会被下一个人当成洁癖删掉。
 *
 * <h3>⚠️ 另一半是三个「回落方向」</h3>
 * 装载失败、规则集为空、单条求值失败，三处都必须回落到<b>最坏</b>的那一档
 * （{@code run_status = FAILED} + {@code passed IS NULL}），
 * 因为回落成「通过」的表现是一份报告在<b>没有任何机器复核</b>的情况下定了稿，
 * 全程 200 无异常，而档案里写着「复核通过」。
 *
 * @author 走进新时代
 */
class QlzgReviewEngineTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 7L;
    private static final Long REPORT_ID = 9001L;

    @Mock
    private QlzgRuleFactLoader qlzgRuleFactLoader;

    @Mock
    private QlzgRuleRunner qlzgRuleRunner;

    @Mock
    private QlzgReviewRuleMapper qlzgReviewRuleMapper;

    private QlzgReviewEngine engine;

    @BeforeEach
    void setUp() {
        engine = new QlzgReviewEngine();
        ReflectionTestUtils.setField(engine, "qlzgRuleFactLoader", qlzgRuleFactLoader);
        ReflectionTestUtils.setField(engine, "qlzgRuleRunner", qlzgRuleRunner);
        ReflectionTestUtils.setField(engine, "qlzgReviewRuleMapper", qlzgReviewRuleMapper);
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // =========================================================================
    // 形状
    // =========================================================================

    @Nested
    @DisplayName("形状：引擎拿不到写句柄，也只有一个入口")
    class Shape {

        @Test
        @DisplayName("对外只有 evaluate(QlzgReportDO) 一个方法——没有 persist 开关")
        void engineHasExactlyOneEntryPoint() {
            List<String> publicMethods = new ArrayList<>();
            for (Method method : QlzgReviewEngine.class.getDeclaredMethods()) {
                if (method.isSynthetic() || !Modifier.isPublic(method.getModifiers())) {
                    continue;
                }
                publicMethods.add(method.getName() + "(" + method.getParameterCount() + " 参)");
            }
            assertEquals(List.of("evaluate(1 参)"), publicMethods,
                    """
                    🔴 引擎多了一个对外方法。改之前先读 QlzgReviewEngine 的类注释第一条：
                    「预览 / 落库双模式」的实现方式是【引擎只有一条判定路，且不写库】，
                    而不是一个 boolean persist 参数。

                    那个参数会沿调用链传下去，它经过的每一个分支都成为
                    「预览走这一支、落库走那一支」的候选，而真出问题的形态是【判定本身】分叉
                    —— 例如落库那一支多过滤一类规则，或预览那一支把 error 折成 pass 好让界面好看。
                    后果是评估师在预览里看见全绿、点定稿被 BLOCK 拦住，
                    而两次调用之间报告一个字都没改。那种缺陷没法复现给运维看：
                    再点一次预览还是全绿。

                    ⚠️ 要加的不是「另一种跑法」而是「跑完之后做什么」，
                    那就加在调用方（I5-d 的落库、I5-e 的工作台接口），不要加在这里。""");
        }

        @Test
        @DisplayName("字段里没有 dal.mysql.review 包的任何 Mapper（运行结果那三张表）")
        void engineHoldsNoWriteSideMapper() {
            List<String> writers = new ArrayList<>();
            List<String> fields = new ArrayList<>();
            for (Field field : QlzgReviewEngine.class.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String typeName = field.getType().getName();
                fields.add(field.getName() + " : " + typeName);
                // 🔴 dal.mysql.review 装的是【运行结果】（qlzg_review / qlzg_review_run /
                //    qlzg_review_waiver），dal.mysql.reviewrule 装的是【配置】。
                //    前者只追加、后者可改，两者的写路径纪律完全不同
                //    （QlzgReviewDO 类注释第一条）。引擎只该读配置
                if (typeName.startsWith("cn.enlev.ainb.module.qlzg.dal.mysql.review.")) {
                    writers.add(field.getName() + " : " + typeName);
                }
            }
            assertTrue(writers.isEmpty(),
                    "🔴 引擎持有了运行结果那三张表的 Mapper：" + writers
                            + "\n全部字段是 " + fields
                            + "\n拿掉它。理由见 QlzgReviewVerdict 的类注释第一段："
                            + "把写能力从引擎里拿掉之后，「预览那条路偷偷写了一行」"
                            + "在【编译期】就不成立，而不需要靠一条测试去盯。"
                            + "\n⚠️ 反过来，读侧的 QlzgReviewRuleMapper 是【必须】有的："
                            + "规则集由引擎自己查，调用方才没机会在预览与落库时传两份不同的清单");
        }

        @Test
        @DisplayName("引擎无状态：两次 evaluate 之间没有任何字段被写")
        void engineIsStateless() {
            // 🔴 这一条是「落库那一侧不许复用预览的结论」的前提。
            //    引擎一旦缓存了上一次的结果，「重新跑一次」就不再是唯一的写法，
            //    而预览与定稿之间报告可能被改过（改了正文、重跑了测算、换了终选案例）——
            //    复用旧结论的表现是「档案里那份复核结论对应的是一个已经不存在的报告状态」，
            //    而它是要归档 30 年的
            for (Field field : QlzgReviewEngine.class.getDeclaredFields()) {
                if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                assertTrue(field.getType().getName().endsWith("Mapper")
                                || field.getType().getName().startsWith(
                                "cn.enlev.ainb.module.qlzg.engine.rule.Qlzg"),
                        "🔴 引擎多了一个既不是 Mapper 也不是本包协作者的字段：" + field
                                + "\n它要是用来存上一次的结果，就把「重新跑一次」这个唯一写法破坏了");
            }
        }
    }

    // =========================================================================
    // 三个回落方向
    // =========================================================================

    @Test
    @DisplayName("装载失败 → FAILED，每条规则一行 error，且一行都没判")
    void loaderFailureFailsTheWholeRun() {
        List<QlzgReviewRuleDO> rules = List.of(rule("R01", "BLOCK"), rule("R02", "BLOCK"),
                rule("R27", "WARN"));
        when(qlzgReviewRuleMapper.selectRunnableInOrder(TENANT_ID)).thenReturn(rules);
        when(qlzgRuleFactLoader.load(any())).thenThrow(
                new IllegalStateException("报告 " + REPORT_ID + " 的项目行不存在"));

        QlzgReviewVerdict verdict = engine.evaluate(report());

        assertEquals(QlzgReviewRunStatusEnum.FAILED, verdict.runStatus());
        assertNull(verdict.passed(),
                "🔴 FAILED 时 passed 必须是 NULL（QlzgReviewRunStatusEnum 类注释那张表）。"
                        + "写成 0 的话 OFF 档与 FAILED 就在档案里长得一样，"
                        + "而两者的性质完全相反：一个是机构【决定】不跑，一个是系统【没能】跑完");
        assertEquals(3, verdict.totalRules());
        assertEquals(3, verdict.erroredCount());
        assertEquals(0, verdict.blockCount(),
                "🔴 error 行的 hit 恒为 false，所以它不计入 blockCount。"
                        + "拦它的是 run_status != OK 那道【独立】的闸，"
                        + "排在 BLOCK 计数之前 —— 见 QlzgRuleOutcome 类注释第二段");
        verifyNoInteractions(qlzgRuleRunner);
        for (QlzgRuleOutcome outcome : verdict.outcomes()) {
            assertTrue(outcome.errored());
            assertFalse(outcome.hit());
            assertTrue(outcome.errorMsg().startsWith(QlzgReviewEngine.LOAD_FAILED_PREFIX),
                    "实际是：" + outcome.errorMsg());
            assertTrue(outcome.errorMsg().contains("一条都没判"),
                    "🔴 那句原因里必须写清「一条都没判」：不写的话工作台上 3 个灰色问号"
                            + "读起来像「3 条规则各自都坏了」，排查的人会去逐条看规则配置，"
                            + "而真相是报告的数据不完整。实际是：" + outcome.errorMsg());
            assertNull(outcome.hitDetail(),
                    "🔴 装载炸了就没有任何事实值可记。编一份「全中性值」的明细进去，"
                            + "恰好是脚本 07 纪律 (a) 点名禁止的那件事"
                            + "（把「查不到」伪装成「查过了没有」）。"
                            + "而 hit_detail 全空恰好让这批行在档案里可辨认");
        }
        // 🔴 severity 仍然从规则行上取：少了它，修好装载问题之后没人知道该先看哪几条
        assertEquals(List.of("R01", "R02", "R27"),
                verdict.outcomes().stream().map(QlzgRuleOutcome::ruleCode).toList());
        assertEquals(QlzgRuleSeverityEnum.BLOCK, verdict.outcomes().get(0).severity());
        assertEquals(QlzgRuleSeverityEnum.WARN, verdict.outcomes().get(2).severity());
        assertFingerprint(verdict);
    }

    @Test
    @DisplayName("规则集为空 → FAILED 加一行 NO_RULES 哨兵，不是「0 条规则、全过」")
    void emptyRuleSetFailsInsteadOfPassing() {
        when(qlzgReviewRuleMapper.selectRunnableInOrder(TENANT_ID)).thenReturn(List.of());

        QlzgReviewVerdict verdict = engine.evaluate(report());

        // 🔴 这一条是本类最贵的断言。回落成「0 条规则 → passed = 1」的话，
        //    一份报告会在【没有任何机器复核】的情况下通过闸 C，全程 200 无异常，
        //    档案里写着「复核通过、参与判定 0 条」—— 那半句「0 条」是唯一线索，
        //    而它藏在第 5 列
        assertEquals(QlzgReviewRunStatusEnum.FAILED, verdict.runStatus());
        assertNull(verdict.passed());
        assertEquals(0, verdict.blockCount());
        assertEquals(1, verdict.totalRules(),
                "🔴 要有一行哨兵明细，不是零行：qlzg_review 没有 error_msg 列，"
                        + "「为什么没判」这句话只能落在明细行上"
                        + "（QlzgReviewRunDO#errorMsg 上那条纪律的原话）");
        assertEquals(QlzgReviewEngine.RULE_CODE_NO_RULES, verdict.outcomes().get(0).ruleCode(),
                "🔴 刻意不是一个形如 R99 的规则码：48 条规则码是脚本 07 的种子，"
                        + "编一个新码会在档案里造出一条谁也没定义过的规则");
        assertTrue(verdict.outcomes().get(0).errorMsg().contains("压根没跑检查"),
                "实际是：" + verdict.outcomes().get(0).errorMsg());
        // 🔴 短路在装载之前：规则集为空时连事实都不该去查
        verifyNoInteractions(qlzgRuleFactLoader);
        assertFingerprint(verdict);
    }

    @Test
    @DisplayName("一条规则求值失败 → 整次运行 FAILED，但其余规则照样落行")
    void oneRuleErrorFailsTheRunWithoutStoppingTheOthers() {
        List<QlzgReviewRuleDO> rules = List.of(rule("R01", "BLOCK"), rule("R06", "BLOCK"),
                rule("R27", "WARN"));
        stubRules(rules);
        when(qlzgRuleRunner.run(any(), any())).thenAnswer(invocation -> {
            QlzgReviewRuleDO r = invocation.getArgument(0);
            return "R06".equals(r.getRuleCode())
                    ? QlzgRuleOutcome.error("R06", QlzgRuleSeverityEnum.BLOCK,
                    "事实「fields.total_price.rendered」查不到", null)
                    : QlzgRuleOutcome.pass(r.getRuleCode(), r.severity(), "{}");
        });

        QlzgReviewVerdict verdict = engine.evaluate(report());

        assertEquals(QlzgReviewRunStatusEnum.FAILED, verdict.runStatus());
        assertNull(verdict.passed());
        assertEquals(1, verdict.erroredCount());
        assertEquals(3, verdict.totalRules(),
                "🔴 QlzgRuleRunner#run 不抛，所以第 2 条炸了第 3 条照样跑。"
                        + "放行异常到调用方的话，档案里只有 1 行明细，"
                        + "看上去是「本次只判了 1 条」，而真相是「判了 1 条、炸了、剩下的没机会」"
                        + "—— 两者在库里没有区别");
        assertEquals(List.of("R01", "R06", "R27"),
                verdict.outcomes().stream().map(QlzgRuleOutcome::ruleCode).toList());
        assertEquals(List.of("R06"),
                verdict.erroredOutcomes().stream().map(QlzgRuleOutcome::ruleCode).toList());
    }

    // =========================================================================
    // 判定与计数
    // =========================================================================

    @Test
    @DisplayName("全过 → OK 且 passed = 1")
    void allPassGivesPassedYes() {
        List<QlzgReviewRuleDO> rules = List.of(rule("R01", "BLOCK"), rule("R27", "WARN"));
        stubRules(rules);
        stubAllPass();

        QlzgReviewVerdict verdict = engine.evaluate(report());

        assertEquals(QlzgReviewRunStatusEnum.OK, verdict.runStatus());
        assertEquals(Integer.valueOf(1), verdict.passed());
        assertTrue(verdict.hasVerdict());
        assertEquals(0, verdict.blockCount());
        assertEquals(0, verdict.warnCount());
        assertTrue(verdict.blockOutcomes().isEmpty());
    }

    @Test
    @DisplayName("WARN / INFO 命中 → 仍然 OK 且 passed = 1（只有 BLOCK 影响闸 C）")
    void warnAndInfoHitsDoNotAffectPassed() {
        List<QlzgReviewRuleDO> rules = List.of(rule("R27", "WARN"), rule("R28", "BLOCK"),
                rule("R48", "INFO"));
        stubRules(rules);
        when(qlzgRuleRunner.run(any(), any())).thenAnswer(invocation -> {
            QlzgReviewRuleDO r = invocation.getArgument(0);
            return "R28".equals(r.getRuleCode())
                    ? QlzgRuleOutcome.pass("R28", r.severity(), "{}")
                    : QlzgRuleOutcome.hit(r.getRuleCode(), r.severity(), "{}", null, null, "命中", "改这里");
        });

        QlzgReviewVerdict verdict = engine.evaluate(report());

        assertEquals(QlzgReviewRunStatusEnum.OK, verdict.runStatus());
        assertEquals(Integer.valueOf(1), verdict.passed(),
                "🔴 WARN 与 INFO 不拦人：V5 把它们设计成「提示」，"
                        + "而误报的 WARN 会让人学会忽略所有 WARN（脚本 07 对 R27 的处置批注）");
        assertEquals(0, verdict.blockCount());
        assertEquals(1, verdict.warnCount());
        assertEquals(1, verdict.infoCount());
        assertTrue(verdict.blockOutcomes().isEmpty());
    }

    @Test
    @DisplayName("BLOCK 命中 → OK 且 passed = 0，且这是【事实】与拦不拦无关")
    void blockHitGivesPassedNo() {
        List<QlzgReviewRuleDO> rules = List.of(rule("R06", "BLOCK"), rule("R28", "BLOCK"));
        stubRules(rules);
        when(qlzgRuleRunner.run(any(), any())).thenAnswer(invocation -> {
            QlzgReviewRuleDO r = invocation.getArgument(0);
            return "R06".equals(r.getRuleCode())
                    ? QlzgRuleOutcome.hit("R06", r.severity(), "{}", null, "total_price",
                    "总价不等于单价 × 面积", "核对 S10 的三个格")
                    : QlzgRuleOutcome.pass("R28", r.severity(), "{}");
        });

        QlzgReviewVerdict verdict = engine.evaluate(report());

        assertEquals(QlzgReviewRunStatusEnum.OK, verdict.runStatus());
        assertEquals(Integer.valueOf(0), verdict.passed(),
                "🔴 passed = 0 是【判定事实】，与档位无关：ADVISORY 档下照样写 0"
                        + "（QlzgReviewDO 类注释第二条）。把它写成 1 的话，"
                        + "30 年后档案里全是「复核通过」，而实际上有 BLOCK 未处理 —— 那是造假");
        assertEquals(1, verdict.blockCount());
        assertEquals(List.of("R06"),
                verdict.blockOutcomes().stream().map(QlzgRuleOutcome::ruleCode).toList());
        assertEquals("total_price", verdict.blockOutcomes().get(0).fieldKey());
    }

    @Test
    @DisplayName("明细顺序 = 规则集顺序，即 (sort, id) 升序")
    void outcomesKeepTheRuleSetOrder() {
        // 🔴 排序键是 (sort, id) 而不是 sort 单列（QlzgReviewRuleMapper#selectRunnableInOrder
        //    的注释）：sort 有 NOT NULL DEFAULT 0，机构自建规则大概率全是 0，
        //    只按它排的话同一批规则两次查询可能给出两个顺序 ——
        //    而 qlzg_review_run 的行序与「第几条命中的」这类表述都依赖它可复现
        List<QlzgReviewRuleDO> rules = List.of(rule("R33", "WARN"), rule("R01", "BLOCK"),
                rule("R48", "INFO"), rule("R06", "BLOCK"));
        stubRules(rules);
        stubAllPass();

        QlzgReviewVerdict verdict = engine.evaluate(report());

        assertEquals(List.of("R33", "R01", "R48", "R06"),
                verdict.outcomes().stream().map(QlzgRuleOutcome::ruleCode).toList(),
                "引擎必须【原样】沿用 mapper 给出的顺序，不许自己再排一次");
    }

    @Test
    @DisplayName("tenantId 从上下文取，不从报告行上取")
    void tenantIdComesFromTheContextNotTheReport() {
        List<QlzgReviewRuleDO> rules = List.of(rule("R01", "BLOCK"));
        stubRules(rules);
        stubAllPass();
        QlzgReportDO report = report();
        report.setTenantId(999L);

        engine.evaluate(report);

        // 🔴 报告行上的 tenant_id 是【数据】，上下文里的那个是【调用者是谁】。
        //    用前者的话，一个能改库的人把报告的 tenant_id 写成 0，
        //    就得到「用全平台的规则判我这份报告」——
        //    而 ORG_INTERNAL 域的规则是机构内部制度（QlzgReviewRuleMapper 类注释第二条）
        verify(qlzgReviewRuleMapper).selectRunnableInOrder(TENANT_ID);
    }

    // =========================================================================
    // QlzgReviewVerdict 自己的不变量
    // =========================================================================

    @Nested
    @DisplayName("QlzgReviewVerdict：passed 与 run_status 正交，不许互相推导")
    class VerdictInvariants {

        @Test
        @DisplayName("FAILED 配 passed = 0 → 构造就抛")
        void failedWithPassedNoIsRejected() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> new QlzgReviewVerdict("f", List.of(), 0, 0, 0, 0, 0,
                            QlzgReviewRunStatusEnum.FAILED, 0, 1L));
            assertTrue(ex.getMessage().contains("正交") || ex.getMessage().contains("OK 时"),
                    "实际是：" + ex.getMessage());
        }

        @Test
        @DisplayName("OK 配 passed = null → 构造就抛")
        void okWithNullPassedIsRejected() {
            assertThrows(IllegalArgumentException.class,
                    () -> new QlzgReviewVerdict("f", List.of(), 0, 0, 0, 0, 0,
                            QlzgReviewRunStatusEnum.OK, null, 1L),
                    "🔴 run_status = OK 而 passed IS NULL 会让工作台无从着色："
                            + "OK 该显示绿对勾或红叉，NULL 该显示灰问号，"
                            + "两个信号打架时前端只能挑一个，而挑错的代价是"
                            + "「我们不知道」被显示成绿色");
        }

        @Test
        @DisplayName("OK 配 erroredCount > 0 → 构造就抛")
        void okWithErrorsIsRejected() {
            assertThrows(IllegalArgumentException.class,
                    () -> new QlzgReviewVerdict("f", List.of(), 1, 0, 0, 0, 1,
                            QlzgReviewRunStatusEnum.OK, 1, 1L),
                    "🔴 一次运行「跑完了」的判据就是没有任何一条 errored。"
                            + "放过它的后果是 run_status != OK 那道【独立】的闸"
                            + "（排在 BLOCK 计数之前）再也拦不住"
                            + "「复核炸了被当成复核通过」");
        }

        @Test
        @DisplayName("totalRules 与明细行数不符 → 构造就抛")
        void totalRulesMustMatchTheRowCount() {
            assertThrows(IllegalArgumentException.class,
                    () -> new QlzgReviewVerdict("f",
                            List.of(QlzgRuleOutcome.pass("R01", QlzgRuleSeverityEnum.BLOCK, "{}")),
                            2, 0, 0, 0, 0, QlzgReviewRunStatusEnum.OK, 1, 1L),
                    "🔴 这两个数在工作台上是并排显示的（「本次参与判定 N 条」+ 一张 N 行的清单），"
                            + "对不上的表现是用户以为前端漏渲染了几行");
        }

        @Test
        @DisplayName("明细列表不可变")
        void outcomesAreImmutable() {
            List<QlzgRuleOutcome> mutable = new ArrayList<>();
            mutable.add(QlzgRuleOutcome.pass("R01", QlzgRuleSeverityEnum.BLOCK, "{}"));
            QlzgReviewVerdict verdict = QlzgReviewVerdict.of("f", mutable, 1L);
            mutable.add(QlzgRuleOutcome.pass("R02", QlzgRuleSeverityEnum.WARN, "{}"));
            assertEquals(1, verdict.totalRules(),
                    "🔴 调用方手里的列表改了不能倒灌进结论：预览把结论返回给上层之后，"
                            + "上层往那个列表里 add 一行就会同时改掉【已经算好的】计数，"
                            + "而 totalRules 与 outcomes 从此对不上 —— 上一条断言防的就是它");
            assertThrows(UnsupportedOperationException.class,
                    () -> verdict.outcomes().add(QlzgRuleOutcome.pass("R03",
                            QlzgRuleSeverityEnum.INFO, "{}")));
        }
    }

    // =========================================================================
    // 夹具
    // =========================================================================

    private void stubRules(List<QlzgReviewRuleDO> rules) {
        when(qlzgReviewRuleMapper.selectRunnableInOrder(TENANT_ID)).thenReturn(rules);
        when(qlzgRuleFactLoader.load(any())).thenReturn(new QlzgRuleFacts(
                Map.<String, Object>of(), QlzgRuleRawInputs.empty()));
    }

    private void stubAllPass() {
        when(qlzgRuleRunner.run(any(), any())).thenAnswer(invocation -> {
            QlzgReviewRuleDO r = invocation.getArgument(0);
            return QlzgRuleOutcome.pass(r.getRuleCode(), r.severity(), "{}");
        });
    }

    private static QlzgReviewRuleDO rule(String code, String severity) {
        QlzgReviewRuleDO rule = new QlzgReviewRuleDO();
        rule.setRuleCode(code);
        rule.setRuleName(code + " 的名字");
        rule.setSeverity(severity);
        rule.setExpr(code + ".fact == 0");
        rule.setEnabled(1);
        rule.setSort(1);
        return rule;
    }

    private static QlzgReportDO report() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setTenantId(TENANT_ID);
        return report;
    }

    /**
     * 指纹<b>任何情况下</b>都要给，包括装载失败与规则集为空
     *
     * <p>🔴 理由见 {@link QlzgReviewVerdict} 的 {@code ruleSetVersion} 那条：
     * I5-g 的「版本 diff 红标」要回答「这份报告是按哪一版规则判的」，
     * 而一次 FAILED 的运行同样占着档案里的一行。给 {@code null} 会让那一行
     * 在工作台上显示成「规则集未知」，读的人会以为是脚本没跑，而不是这次运行炸了
     */
    private static void assertFingerprint(QlzgReviewVerdict verdict) {
        assertNotNull(verdict.ruleSetVersion());
        assertEquals(QlzgRuleSetVersion.LENGTH, verdict.ruleSetVersion().length());
        assertTrue(verdict.ruleSetVersion().matches("[0-9a-f]{32}"),
                "实际是：" + verdict.ruleSetVersion());
    }

}
