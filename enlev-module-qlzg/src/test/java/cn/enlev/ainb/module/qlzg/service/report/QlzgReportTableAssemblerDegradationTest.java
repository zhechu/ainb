package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseSourceMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.org.QlzgOrgAppraiserMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectAttrsProcessor;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_CASE_MAIN;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_EQUITY;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_LOCATION_DESC;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT;
import static cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 降级路径：数据缺了，12 张表仍然<b>全都产出、形状仍然正确</b>（交接文档 §6.8 第 5 组）
 *
 * <h3>为什么这一组是必需的，而不是「明摆着会返回只有表头的表」</h3>
 *
 * <p>{@code assemble} 的 javadoc 承诺「任何降级都给出『只有表头的表』，不给 {@code null}」。
 * 这句话在<b>今天</b>成立，靠的不是某一处统一的兜底，而是<b>十几个各自独立的短路</b>：
 * {@code report == null} 不查字段、{@code subjectId == null} 不查标的也不查因素明细、
 * {@code comparison == null} 不查案例、
 * {@code appraiserUserIds} 空就返回 {@code List.of()}。
 * 少写一个短路的失效形状不是异常，而是<b>一次解引用 {@code null}，或者一次
 * {@code WHERE subject_id = null} 的白查询</b> —— 前者在成文时炸成 500，
 * 后者静默返回空集、于是纸上印满 {@code 【缺值】} 而库里其实有数据。
 *
 * <h3>🔴 降级<b>不</b>等于「每张表只剩表头」，有两张不是</h3>
 *
 * <ul>
 * <li><b>{@code factor_compare_table} 是 6 行不是 1 行</b>：一个因素项都没声明时，
 *     {@code factorCategories} 仍然按 {@code MarketComparisonMethod.chainParamKeys()}
 *     产出 <b>5</b> 个类别，每个类别出一行合计。
 *     🔴 这 5 行是 {@code QlzgReportTableAssembler#subjectCategoryTotal} 那句
 *     {@code declared.isEmpty() → null} 换来的：不短路就会去调
 *     {@code QlzgFactorAggregator.categoryTotal(空列表)}，而它对空列表抛
 *     {@code CASE_ADJUSTMENT_AGGREGATE_INVALID} —— 于是「品类改版把某一类因素全删了」
 *     这个<b>合法</b>状态会变成一次成文 500。
 *     ✅ 变异验证（2026-11-09）：删掉那句早退，本文件 <b>8 条全红</b>，
 *     异常是 {@code ServiceException(code=1042006052, 类别「交易情况修正」的合计 - 非法：
 *     这个类别下没有声明任何因素项，无法求合计)} —— 全红而不是只红一条，
 *     因为异常从 {@code assemble} 里抛出来，每一条用例一条也拿不到产物。
 *     🔴 「全红」是<b>结构性的</b>（异常逃出 {@code assemble}），所以本文件<b>加用例时这个数要跟着改</b>，
 *     而不必重跑变异：记录那次变异时是 7 条，之后加了案例列那条（见本文件最后一组）。</li>
 * <li><b>{@code appraiser_sign_table} 是唯一一张真的只剩表头的表</b>（1 行），
 *     因为它的行数来自 {@code project.appraiserUserIds}，而那是<b>项目自己声明的</b>署名位数。
 *     项目声明了两个署名位、而 {@code qlzg_org_appraiser} 与 {@code system_users}
 *     都查不到人时，它是 <b>3</b> 行两格 {@code 【缺值】}（见下面那条用例）。</li>
 * </ul>
 *
 * <h3>🔴 封面标量的降级与表格的降级<b>方向相反</b></h3>
 *
 * <p>12 张表一律产出（只有表头也算产出），而 {@code appraiser_names} 在
 * <b>一个署名位都没有</b>时<b>整个键不出现</b>。两者不矛盾：表位空着读作
 * 「这一节的表是空的」，键不给则由 {@code QlzgReportRenderModel} 记一条缺值、
 * 纸上印 {@code 【缺值】appraiser_names} —— 封面上的一块空白与「没有估价师」
 * 在纸面上分不出来，而后者是响的。
 * ⚠️ 反过来，<b>声明了署名位而查不到人</b>时那个键<b>要给</b>：每人一行、行内印
 * {@code 【缺值】}。那两个人是法定记载事项（法第 28 条要两名持证估价师），
 * 摘掉整行等于把「查不到」伪装成「没有这一行」。
 *
 * <h3>与另两个装配器测试的分工</h3>
 *
 * <ul>
 * <li>{@code QlzgReportTableAssemblerMappingTest} 钉「行标签 → 取值」那份映射的<b>键集</b>
 *     与词表逐字相等（48 个标签一个都没抄错）。它<b>不</b>调 {@code assemble}，
 *     所以管不到本文件管的短路。</li>
 * <li>本文件钉<b>产物形状</b>：12 张、非 null、行列数、矩形、没有 null 格子，
 *     以及封面那个标量键<b>给不给</b>。
 *     它刻意<b>不</b>断言任何一格的具体取值（那是映射测试与
 *     {@code QlzgReportComposeServiceImplTest} 的活），只断言「该印缺值的地方印了缺值、
 *     该留空的地方留了空」这一类<b>形状</b>事实。</li>
 * </ul>
 *
 * <p>🔴 每一个用例都要包 {@link TenantUtils#execute}：{@code loadCtx} 的第一行是
 * {@code TenantContextHolder.getRequiredTenantId()}，它<b>没有</b>上下文时是抛异常，
 * 不是返回 null。所以「降级」这个测试自己不能顺带把租户上下文也降掉。
 */
@DisplayName("报告表格装配器：降级路径（无标的 / 无案例 / 无因素明细行 / 无评估师档案）")
class QlzgReportTableAssemblerDegradationTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 1L;
    private static final Long REPORT_ID = 11L;
    private static final Long SUBJECT_ID = 21L;
    private static final Long CASE_ID = 101L;
    private static final Long APPRAISER_USER_ID_A = 7L;
    private static final Long APPRAISER_USER_ID_B = 8L;

    /** 与 {@code QlzgReportRenderModel.MARK_MISSING} 同一个字面量，R55 扫的就是它 */
    private static final String MARK_MISSING = QlzgReportRenderModel.MARK_MISSING;

    /** compose 自己产的那两张结构表，装配器<b>刻意不</b>碰 */
    private static final Set<String> STRUCTURAL_TABLES =
            Set.of(QlzgTemplateModelKeys.TABLE_CASE, QlzgTemplateModelKeys.TABLE_CALC);

    // 🔴 字段名必须与生产类里的 @Resource 字段【逐字相同】：
    //    @InjectMocks 在同类型候选之间是按字段名挑的
    @Mock
    private QlzgSubjectService subjectService;
    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    @Mock
    private QlzgCaseAdjustmentMapper caseAdjustmentMapper;
    @Mock
    private QlzgCaseMapper caseMapper;
    @Mock
    private QlzgCaseSourceMapper caseSourceMapper;
    @Mock
    private QlzgOrgAppraiserMapper orgAppraiserMapper;
    @Mock
    private AdminUserApi adminUserApi;

    @InjectMocks
    private QlzgReportTableAssembler assembler;

    @BeforeEach
    void wireThePureCollaborator() {
        // attrsProcessor 是纯的（无 @Resource 字段），所以给真的而不是 mock：
        // mock 掉它会让「渲染取值文本」那一层在降级测试里恒返回 null，
        // 于是本文件断言的那些 【缺值】 会变成「mock 没配」造成的，测不出真东西
        ReflectionTestUtils.setField(assembler, "attrsProcessor", new QlzgSubjectAttrsProcessor());
    }

    // ==================== ① 什么都缺（连报告行与项目行都没有） ====================

    @Test
    @DisplayName("连报告行与项目行都没有时，12 张表照样产出、一张都不是 null")
    void noReportNoProjectNoCasesStillGivesTwelveNonNullTables() {
        Map<String, String[][]> tables = assemble(nothingAtAll());

        assertEquals(12, tables.size(), "装配器产出的表数不是 12");
        for (Map.Entry<String, String[][]> entry : tables.entrySet()) {
            assertNotNull(entry.getValue(), "这张表在降级时是 null：" + entry.getKey());
        }

        // 🔴 12 + 2 = TABLE_KEYS 的 14 项：装配器产的那批与 compose 自己产的那两张
        //    合起来必须恰好是词表，不多不少。多了说明有人往装配器里塞了结构表
        //    （那两张的数据来自测算步骤，装配器拿不到，只会产出空表把真表盖掉），
        //    少了说明漏了一张 —— 而漏掉的那张在纸上是【空白】不是【缺值】，
        //    ClearHandler 会把没人给的占位符清成空白，R55 扫不到
        Set<String> union = new LinkedHashSet<>(tables.keySet());
        union.addAll(STRUCTURAL_TABLES);
        assertEquals(Set.copyOf(QlzgTemplateModelKeys.TABLE_KEYS), union,
                "装配器的 12 张 + compose 的 2 张 != 词表的 14 张");
        assertEquals(14, QlzgTemplateModelKeys.TABLE_KEYS.size(),
                "词表项数变了 —— 若确实新增了表键，本文件的 12 与形状清单要一起改");
    }

    @Test
    @DisplayName("什么都缺时连一次库都不查 —— 四个短路各自挡掉一次白查询")
    void noReportNoProjectMeansNoDatabaseCallAtAll() {
        assemble(nothingAtAll());

        // 🔴 这条钉的是【短路】本身，不是「查了也查不到」：
        //    subjectService 少一个 null 判断就是 NPE（响的），
        //    而 reportFieldMapper / caseAdjustmentMapper / caseMapper 少一个判断
        //    是发出一条 WHERE ... = null 的查询、静默返回空集（不响）。
        //    后三个才是这条用例存在的理由
        verifyNoInteractions(subjectService, reportFieldMapper,
                caseAdjustmentMapper, caseMapper, caseSourceMapper,
                orgAppraiserMapper, adminUserApi);
    }

    @Test
    @DisplayName("连项目行都没有时封面标量一个键都不给，而不是给一个空串")
    void noProjectAtAllMeansNoCoverScalarKey() {
        Map<String, String> scalars = coverScalars(nothingAtAll());

        // 🔴 键【缺席】与键【为空串】在纸面上是两种形状：缺席 ⇒ QlzgReportRenderModel
        //    记一条 missing、印 【缺值】appraiser_names（R55 拦定稿，响的）；
        //    空串 ⇒ 封面第 4 行是一块空白，与「这一行本来就没有」分不出来
        assertTrue(scalars.isEmpty(), "一个署名位都没有时不该产出任何封面标量：" + scalars);
        assertFalse(scalars.containsKey(QlzgTemplateModelKeys.REPORT_APPRAISER_NAMES),
                "署名标量本该整个键缺席");
    }

    @Test
    @DisplayName("降级形状是这 12 组字面量：行数与列数都不许塌")
    void theDegradedShapesAreTheseTwelveLiterals() {
        assertDegradedShapes(assemble(nothingAtAll()), 0, 0);
    }

    @Test
    @DisplayName("因素比较表在没有因素项时仍然出五个类别合计行，对象系数如实印缺值")
    void factorCompareStillEmitsFiveCategoryTotalsWithoutAnyFactorItem() {
        String[][] grid = assemble(nothingAtAll()).get(TABLE_FACTOR_COMPARE);

        // 🔴 6 行 = 表头 + 5 个类别合计。不是 1 行，也不是抛 CASE_ADJUSTMENT_AGGREGATE_INVALID
        assertEquals(6, grid.length, "因素比较表的降级行数不是 6");
        for (int i = 1; i < grid.length; i++) {
            String label = grid[i][0];
            assertTrue(label.endsWith("合计"),
                    "第 " + i + " 行不是类别合计行：" + label);
            // 「估价对象取值」那一列在合计行上【刻意】留空：合计是一个系数，不是一个取值
            assertEquals("", grid[i][1], "合计行的取值列本该留空");
            assertEquals(MARK_MISSING, grid[i][2],
                    "没有因素明细时对象系数本该印缺值，而不是印 100 或空白");
        }
    }

    // ==================== ② 库查了，但一样都没查到 ====================

    @Test
    @DisplayName("标的、字段、因素明细三次查询全都空手而归时，形状与①逐字相同")
    void missingSubjectFieldsAndAdjustmentRowsGiveTheSameShapes() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setSubjectId(SUBJECT_ID);

        when(subjectService.getSubject(SUBJECT_ID)).thenReturn(null);
        when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of());
        when(caseAdjustmentMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(List.of());

        // 🔴 项目行给 null 是有意的：它【不再驱动任何查询】—— 封面的「估价委托人」与
        //    「估价报告出具日期」改走 qlzg_report_field（见 QlzgTemplateModelKeys#REPORT_SCALARS），
        //    装配器读项目行只是为了 valueType / baseDate / reportDate / appraiserUserIds 四个值，
        //    一个都不发 SQL。所以本文件里那三次的次数是【三】不是四
        Map<String, String[][]> tables = assemble(
                new QlzgReportTableAssembler.Input(report, null, List.of(), null, null));

        assertDegradedShapes(tables, 0, 0);
    }

    // ==================== ③ 项目声明了署名位，而查不到人 ====================

    @Test
    @DisplayName("项目声明两个署名位而用户与执业档案都查不到时，出两行缺值而不是整张表消失")
    void signatureSlotsWithoutAppraiserRecordsStillPrintOneRowEach() {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setAppraiserUserIds(List.of(APPRAISER_USER_ID_A, APPRAISER_USER_ID_B));
        List<Long> userIds = List.of(APPRAISER_USER_ID_A, APPRAISER_USER_ID_B);

        when(adminUserApi.getUserMap(userIds)).thenReturn(Map.of());
        when(orgAppraiserMapper.selectListByTenantIdAndUserIds(TENANT_ID, userIds))
                .thenReturn(List.of());

        QlzgReportTableAssembler.Input input =
                new QlzgReportTableAssembler.Input(null, project, List.of(), null, null);
        Map<String, String[][]> tables = assemble(input);

        // 🔴 这是端到端第一次真跑时的【实际形状】：qlzg_org_appraiser 今天没有任何写入方
        //    （I5-e 才有），所以「项目上有两个估价师 userId、执业档案表里一行都没有」
        //    是默认状态，不是异常状态。此时署名表必须是 3 行两格缺值 ——
        //    少一行等于纸上只有一个署名人，而法第 28 条要两个，那是法定记载事项
        assertDegradedShapes(tables, 2, 0);

        String[][] grid = tables.get(TABLE_APPRAISER_SIGN);
        for (int i = 1; i <= 2; i++) {
            assertEquals(MARK_MISSING, grid[i][0], "第 " + i + " 个署名位的姓名本该印缺值");
            assertEquals(MARK_MISSING, grid[i][1], "第 " + i + " 个署名位的注册号本该印缺值");
            // 🔴 「签名」那一列【绝不能】印缺值：它是拿笔签的，印标记会让客户以为少了一样东西，
            //    而 R55（BLOCK）会因此拦下每一份报告的定稿
            assertEquals("", grid[i][2], "签名列必须留空，不许印缺值");
            assertEquals(MARK_MISSING, grid[i][3], "出具日期缺失时本该印缺值");
        }

        // 🔴 封面第 4 行与这张表【同源】：同样两个署名位、同样两行缺值。
        //    整个键摘掉的话封面那一行是一块空白，而空白【不是】标记字符串 ⇒ R55 扫不到它，
        //    于是「两名法定署名人都查不到」这件事只有翻到 S14 那张表才看得见
        String oneBlankLine = MARK_MISSING + "（注册号：" + MARK_MISSING + "）";
        assertEquals(oneBlankLine + "\n" + oneBlankLine,
                coverScalars(input).get(QlzgTemplateModelKeys.REPORT_APPRAISER_NAMES),
                "封面署名本该与署名表同样是两行、行内印缺值");
    }

    // ==================== ④ 快照里有案例，而案例行查不到 ====================

    @Test
    @DisplayName("冻结快照里有案例而案例行对本租户不可见时，表不变窄，那一列整列印缺值")
    void anInvisibleCaseRowPrintsMissingMarksInsteadOfNarrowingTheTable() {
        when(caseMapper.selectVisibleByIds(TENANT_ID, Set.of(CASE_ID))).thenReturn(List.of());

        QlzgReportTableAssembler.ComparisonFacts comparison =
                new QlzgReportTableAssembler.ComparisonFacts(
                        List.of(new QlzgReportTableAssembler.ComparisonCase(
                                CASE_ID, 1, null, null)),
                        List.of(), null, null);

        Map<String, String[][]> tables = assemble(
                new QlzgReportTableAssembler.Input(null, null, List.of(), comparison, null));

        // 🔴 列数按【快照里的案例数】算，不按【查到的案例行数】算：
        //    selectVisibleByIds 会静默少给（被删掉或对当前租户不可见），
        //    按查到的算就得到一张少一列的表 —— 数字都在、只是串了列，
        //    而排查方向会整个跑到「案例是不是只召回了两个」上去。
        //    ✅ 变异验证（2026-11-09）：给 caseMainValues 的循环加一句
        //    「案例行查不到就不出这一列」的过滤 ⇒ 只红本条
        //    （expected: <2> but was: <1>，表键 case_main_table），其余用例全绿
        //    （记录那次变异时本文件 7 条 = 1 红 + 6 绿，之后又加了一条 ⇒ 现在是 1 红 + 7 绿；
        //     「只红本条」是那次实测的结论，绿的那一半随本文件的用例数走）
        assertDegradedShapes(tables, 0, 1);

        String[][] grid = tables.get(TABLE_CASE_MAIN);
        assertEquals("实例A", grid[0][1], "那一列的表头仍然要印出来");
        int missing = 0;
        for (int i = 1; i < grid.length; i++) {
            if (MARK_MISSING.equals(grid[i][1])) {
                missing++;
            }
        }
        assertEquals(22, missing, "22 行本该整列印缺值");
    }

    // ==================== 助手 ====================

    private static QlzgReportTableAssembler.Input nothingAtAll() {
        return new QlzgReportTableAssembler.Input(null, null, List.of(), null, null);
    }

    private Map<String, String[][]> assemble(QlzgReportTableAssembler.Input input) {
        return TenantUtils.execute(TENANT_ID, () -> assembler.assemble(input)).tables();
    }

    private Map<String, String> coverScalars(QlzgReportTableAssembler.Input input) {
        return TenantUtils.execute(TENANT_ID, () -> assembler.assemble(input)).coverScalars();
    }

    /**
     * 🔴 12 组行数与列数一律写成<b>字面量</b>，不从
     * {@code QlzgReportTableColumns.fixedRowLabelsOf} 或 {@code columnsOf} 算出来
     *
     * <p>理由是本仓那条已交过学费的纪律：<b>凡是「期望值从被检的那份数据算出来」的断言，
     * 对那份数据本身是不可证的</b>。词表少一个行标签时，用词表算出来的期望行数会跟着少 1，
     * 断言仍然绿 —— 而纸上少一行。字面量的代价是「词表改了要回这里改数」，
     * 那个代价<b>正是想要的</b>：改词表的人应当看见这 12 个数。
     * （同一批字面量的另一半由 {@code QlzgReportTableAssemblerMappingTest}
     * 的 {@code MAPPED_LABEL_COUNT = 97} 从映射那一侧钉着，两边指向彼此。）
     *
     * @param appraiserDataRows 署名表的数据行数（= {@code project.appraiserUserIds} 里非 null 的个数）
     * @param caseColumnCount   案例列数（= 冻结快照里的案例数，<b>不是</b>查到的案例行数）
     */
    private static void assertDegradedShapes(Map<String, String[][]> tables,
                                             int appraiserDataRows, int caseColumnCount) {
        // 🔴 三张表随案例数变宽：可比实例主要情况表、求取比准价格表、求取评估价格表。
        //    三者的案例数都取自【冻结快照里的案例数】，不是查到的案例行数
        assertShape(tables, TABLE_CASE_MAIN, 23, 1 + caseColumnCount);
        assertShape(tables, TABLE_BENCHMARK_PRICE, 3, 1 + caseColumnCount);
        assertShape(tables, TABLE_WEIGHTED_PRICE, 4, 1 + caseColumnCount);
        // 因素比较表在降级时【不】随案例数变：Builder 的 factorCaseCount 数的是
        // 「所有因素行里最多的那一行的案例格数」，而降级时一行因素都没有 ⇒ 0 个案例列 ⇒
        // 3 列（因素 + 对象取值 + 对象系数）
        assertShape(tables, TABLE_FACTOR_COMPARE, 6, 3);
        assertShape(tables, TABLE_METHOD_APPLICABILITY, 5, 4);
        assertShape(tables, TABLE_SUBJECT_RESULT, 14, 2);
        assertShape(tables, TABLE_APPRAISER_SIGN, 1 + appraiserDataRows, 4);
        assertShape(tables, TABLE_BUILDING_PHYSICAL, 24, 2);
        assertShape(tables, TABLE_LAND_PHYSICAL, 8, 2);
        assertShape(tables, TABLE_HOUSE_REGISTER, 13, 2);
        assertShape(tables, TABLE_EQUITY, 10, 2);
        assertShape(tables, TABLE_LOCATION_DESC, 12, 2);
    }

    private static void assertShape(Map<String, String[][]> tables, String tableKey,
                                    int expectedRows, int expectedColumns) {
        String[][] grid = tables.get(tableKey);
        assertNotNull(grid, "降级时这张表压根没产出：" + tableKey);
        assertEquals(expectedRows, grid.length, "行数不对：" + tableKey);
        for (int i = 0; i < grid.length; i++) {
            assertEquals(expectedColumns, grid[i].length,
                    "第 " + i + " 行的列数不是期望的 " + expectedColumns + "：" + tableKey);
            for (int j = 0; j < grid[i].length; j++) {
                // 🔴 null 格子在 poi-tl 里印成空白，而空白【不是】缺值标记 ⇒ R55 扫不到它。
                //    Builder 的 newGrid 把每一格预填 ""，所以这里断言的是「那个预填没被谁改坏」
                assertNotNull(grid[i][j],
                        "第 " + i + " 行第 " + j + " 列是 null：" + tableKey);
            }
        }
    }
}
