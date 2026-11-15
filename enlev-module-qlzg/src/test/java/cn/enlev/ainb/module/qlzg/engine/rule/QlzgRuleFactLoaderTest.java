package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMatchMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalcResultMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.org.QlzgOrgMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectIndexMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.engine.operator.AdjustmentChain;
import cn.enlev.ainb.module.qlzg.engine.operator.RealEstateAdjustmentChain;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.material.QlzgChecklistEvaluator;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

/**
 * {@link QlzgRuleFactLoader#load} 的单元测试 —— 🔴 它是<b>唯一</b>一处真的调用 {@code load()} 的测试
 *
 * <h3>为什么必须有这一处</h3>
 * {@code QlzgReviewEngineTest} 与 {@code QlzgReviewGateServiceImplTest} 都把装载器
 * {@code @Mock} 掉了：引擎那份钉的是「装载失败要回落成 FAILED」，闸那份钉的是档案形状，
 * 两者都<b>假定装载器供得上事实</b>。于是「装载器自己少供了一个键」这一类缺陷
 * 在整个后端测试体系里<b>一个断言都没有</b>，而它的表现是全站最坏的那一种：
 * 每一次复核都在装载那一刻失败、复核明细<b>每一行</b>都是一样的灰色问号、
 * 定稿被 {@code REVIEW_RUN_INCOMPLETE} 恒拦 —— <b>一份报告也定不了稿</b>，
 * 而单测、类型检查、启动期断言全绿。
 *
 * <p>实测（2026-11-03）就是这么漏出去的：{@code selfCheck} 拿<b>基础 env</b> 去比词表，
 * 而那 2 个按 {@code expr_params} 现算的事实<b>刻意不在</b>基础 env 里
 * （{@link QlzgRuleFacts} 的构造函数见到它们在 env 里反而要抛），
 * 于是自检恒报「少供 2 个」。修法是改成比 {@code facts.suppliedKeys()}，
 * 并把参数类型换成 {@link QlzgRuleFacts}（让 {@code selfCheck(env)} 变成编译错）。
 * 🔴 但「编译不过」只挡住了<b>那一次</b>写错；下一次「词表加了事实、装载器忘了供」
 * 仍然只有本类能拦住 —— 所以本类钉的是<b>不变量</b>，不是那一次的修法。
 *
 * <h3>⚠️ 夹具刻意是「一份什么都没有的报告」</h3>
 * 没有标的、没有模板版本、没有测算成果、没有章节行、没有字段行。
 * 这不是偷懒，而是判据本身：<b>一份空报告也必须装得出一份完整的事实集合</b> ——
 * 缺的那些格子要么是条件性事实（{@link QlzgRuleFactLoader#CONDITIONAL_FACTS}，
 * 整个键不放），要么由装载器填中性值（{@code QlzgRuleFactKeys#neutralOf}）。
 * 拿一份数据齐备的报告当夹具恰好会<b>掩盖</b>本类要抓的缺陷：
 * 数据越齐，走到的分支越多，而「少供一个键」在两条分支上的表现是一样的。
 *
 * @author 走进新时代
 */
@DisplayName("复核事实装载器：供得上词表里每一个可用事实（#89 回归）")
class QlzgRuleFactLoaderTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 1L;
    private static final Long PROJECT_ID = 14L;
    private static final Long TENANT_ID = 1L;
    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";

    @Mock
    private QlzgProjectMapper projectMapper;
    @Mock
    private QlzgSubjectMapper qlzgSubjectMapper;
    @Mock
    private QlzgOrgMapper orgMapper;
    @Mock
    private QlzgTemplateVersionMapper templateVersionMapper;
    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgReportSectionMapper reportSectionMapper;
    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    @Mock
    private QlzgCalcResultMapper calcResultMapper;
    @Mock
    private QlzgCalculationMapper calculationMapper;
    @Mock
    private QlzgCaseMatchMapper caseMatchMapper;
    @Mock
    private QlzgCaseMapper caseMapper;
    @Mock
    private QlzgParamSnapshotMapper paramSnapshotMapper;
    /**
     * 🔴 R49 的两个年期读的是<b>带类型投影</b> {@code qlzg_subject_index}，
     * R51 / R52 读的是<b>冻结因素明细</b> {@code qlzg_case_adjustment} ——
     * 两张表都只在 {@link QlzgRuleFactLoader#putSubject} 里被查，
     * 而本类有 4 个用例带标的（{@code anEnumAttrIsNotComparedAgainstTheProse} 那一组）。
     * <p>🔴 少了这两个 {@code @Mock}，{@code @InjectMocks} 按类型装配时那两个字段就是
     * {@code null}，4 个用例一律 NPE —— 与下面 {@code provenanceService} 那条注释
     * 是<b>同一种</b>缺陷，只是那一个当时侥幸没走到解引用。
     * <p>⚠️ 桩一律 {@code lenient()} + 空集合：本类要验的是「一路走到底不抛、
     * 每个可用事实都供上了」，而不是投影里到底有几行 ——
     * 装载器对「查出来是空的」这一支的处理是<b>放 null</b>（纪律 (a)），
     * 那正是 {@code loadSuppliesEveryAvailableFact} 要钉的形状。
     */
    @Mock
    private QlzgSubjectIndexMapper subjectIndexMapper;
    @Mock
    private QlzgCaseAdjustmentMapper caseAdjustmentMapper;
    @Mock
    private QlzgMaterialMapper materialMapper;
    /**
     * 🔴 本类的夹具<b>压根走不到</b>它（没有终选案例 → {@code untraceableSelectedCount}
     * 在解引用之前就返回 0），所以少这一个 {@code @Mock} 今天不会让任何用例变红。
     * 但 {@code @InjectMocks} 是<b>按类型</b>装配的，缺了它装载器那个字段就是 {@code null} ——
     * 于是「本类绿」这件事悄悄依赖了夹具的形状：哪天有人给夹具加一条终选案例
     * （为了测 {@code cases.selectedCount} 之类），拿到的是 NPE，
     * 而报错指向的是「装载器炸了」，不是「测试少装了一个协作者」。
     * <p>⚠️ 桩必须 {@code lenient()}：STRICT_STUBS 下「打了桩却没被调用」本身就是一条失败
     */
    @Mock
    private QlzgProvenanceService provenanceService;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgChecklistEvaluator checklistEvaluator;
    @Mock
    private AdjustmentChain realEstateAdjustmentChain;

    @InjectMocks
    private QlzgRuleFactLoader loader;

    @BeforeEach
    void setUp() {
        // 🔴 两个协作者用【真】实例而不是 mock：它们自己没有任何 @Resource 依赖，
        //    而本类要验的正是「一路走到底不抛」——把它们 mock 掉等于把两段真逻辑从断言里摘出去。
        //    realEstateAdjustmentChain 那个字段是【接口】类型（限定符见它的注释），
        //    @InjectMocks 按类型挑不出来，所以显式塞
        ReflectionTestUtils.setField(loader, "checklistEvaluator", new QlzgChecklistEvaluator());
        ReflectionTestUtils.setField(loader, "realEstateAdjustmentChain",
                new RealEstateAdjustmentChain());

        TenantContextHolder.setTenantId(TENANT_ID);

        // ⚠️ 一律 lenient：装载器有十几条短路分支（标的为空就不查标的表、
        //    测算成果为空就不查背书集合……），哪几条真的被调用取决于夹具的形状。
        //    STRICT_STUBS 下「多打了一个桩」会直接红，于是本类会在
        //    【装载器被重构】时红——而那恰恰是它最该保持沉默的时刻：
        //    它要抓的是「少供了一个事实」，不是「内部少查了一张表」
        lenient().when(projectMapper.selectById(PROJECT_ID)).thenReturn(project());
        lenient().when(categoryService.getSectionSchema(CATEGORY)).thenReturn(sectionSchema());
        lenient().when(categoryService.getParamSchemaItems(CATEGORY, null)).thenReturn(List.of());
        lenient().when(categoryService.getMaterialChecklist(CATEGORY)).thenReturn(List.of());
        lenient().when(reportSectionMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of());
        lenient().when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of());
        lenient().when(reportFieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(0L);
        lenient().when(calcResultMapper.selectLatestByReportId(REPORT_ID)).thenReturn(null);
        lenient().when(calculationMapper.selectListBySubjectId(any())).thenReturn(List.of());
        lenient().when(caseMatchMapper.selectListByCalculationId(any(), any())).thenReturn(List.of());
        lenient().when(caseMapper.selectVisibleByIds(any(), any())).thenReturn(List.of());
        lenient().when(paramSnapshotMapper.selectListByCalculationId(any())).thenReturn(List.of());
        lenient().when(subjectIndexMapper.selectListBySubjectId(any(), any())).thenReturn(List.of());
        lenient().when(caseAdjustmentMapper.selectListBySubjectId(any())).thenReturn(List.of());
        lenient().when(materialMapper.selectChecklistItemCountMap(PROJECT_ID))
                .thenReturn(new java.util.LinkedHashMap<>());
        lenient().when(provenanceService.getTraceableCaseIds(any(), any())).thenReturn(Set.of());
        lenient().when(orgMapper.selectByTenantId(TENANT_ID)).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.setTenantId(null);
    }

    @Test
    @DisplayName("🔴 一份什么都没有的报告也装得出【全部】可用事实——少一个就是全站定不了稿")
    void loadSuppliesEveryAvailableFact() {
        QlzgRuleFacts facts = loader.load(report());

        // 🔴 load() 内部的 selfCheck 已经会比一次，这里【从外面】再比一遍：
        //    selfCheck 是私有的，谁都能把它改宽（比如整个删掉、或者把判据反过来），
        //    而那一刻唯一还站着的守卫就是这一条。两份判据同源（都读 QlzgRuleFactKeys.all()），
        //    所以它们不会各自漂开
        Set<String> supplied = facts.suppliedKeys();
        Set<String> missing = new LinkedHashSet<>();
        for (QlzgRuleFactKeys.Fact fact : QlzgRuleFactKeys.all()) {
            if (!fact.available() || QlzgRuleFactLoader.CONDITIONAL_FACTS.contains(fact.key())) {
                continue;
            }
            if (!supplied.contains(fact.key())) {
                missing.add(fact.key());
            }
        }
        assertTrue(missing.isEmpty(),
                "🔴 装载器少供了 " + missing.size() + " 个事实：" + missing + "。"
                        + "后果不是「某一条规则判不准」，而是【每一次复核都在装载那一刻失败】："
                        + "复核明细每一行都是一样的灰色问号、定稿被 REVIEW_RUN_INCOMPLETE 恒拦、"
                        + "一份报告也定不了稿，而启动期断言与其余单测全绿。"
                        + "修法是让装载器把这个键放上去（缺数据就放 QlzgRuleFactKeys#neutralOf 的中性值）；"
                        + "🔴 不要通过把它加进 CONDITIONAL_FACTS 让本条变绿 ——"
                        + "那是把一条规则从「响的失败」改成「安静的绿」，判据写在那个集合的注释上");
    }

    @Test
    @DisplayName("条件性那五个键在报告缺那一格时【整个不放】，不放 0、也不放空串")
    void conditionalFactsAreAbsentRatherThanZero() {
        Set<String> supplied = loader.load(report()).suppliedKeys();

        // 🔴 这五个里前三个是 R06（总价 = 单价 × 建筑面积）与 R07 的输入，
        //    后两个是由其中两格派生的（见 putTotalPriceCrossCheck）。
        //    放一个 0 进去的坏法是「总价 = 单价 × 0」在总价也是 0 时判成【通过】——
        //    一条没跑过的规则被归档 30 年，而档案上写着「复核通过」。
        //    所以它们的处置是「键不存在」：aviator 读到 env 里没有的变量会抛，
        //    引擎把它接成一条 error 行，这一次运行是 FAILED 而不是「R06 通过」
        for (String key : QlzgRuleFactLoader.CONDITIONAL_FACTS) {
            assertFalse(supplied.contains(key),
                    "🔴 " + key + " 出现在 suppliedKeys() 里，而这份报告压根没有那一格。"
                            + "它一旦被供上（哪怕是 0 或空串），R06 就可能对着一个假值判【通过】");
        }
    }

    @Test
    @DisplayName("🔴 R06 的舍入余量 = 单价最小刻度的一半 × 建筑面积 —— 第四轮走查那对数算出来是 0.6 元")
    void roundingSlackIsHalfUlpOfUnitPriceTimesArea() {
        // 实测读数（2026-11-05 第四轮 M-2 走查，reportId=15）：
        // 总价 3525161.16、单价 29376.34、面积 120.00 → 积 3525160.8000、差 0.36 元。
        // 🔴 而这一对数都是平台自己算出来、原样抄进 S10 的，也就是说 R06 判红了平台自产的一对数。
        // 余量 0.005 × 120.00 = 0.6 > 差额 0.36，所以脚本 33 之后这份报告判过
        stubAmountFields(new BigDecimal("3525161.16"), new BigDecimal("29376.34"),
                new BigDecimal("120"));

        Map<String, Object> env = loader.load(report()).envFor(Map.of(), List.of());

        assertEquals(new BigDecimal("3525160.8000"), env.get("calc.recomputedTotalPrice"),
                "重算的总价不对。🔴 它的 scale 刻意【不】收：4 位小数里正躺着产生余量的那几位，"
                        + "收成 2 位等于把证据从命中说明里藏起来");
        assertEquals(new BigDecimal("0.6"), env.get("calc.unitPriceRoundingSlack"),
                "单价印到分（半个刻度 0.005）× 面积 120.00 应当是 0.6 元");
    }

    @Test
    @DisplayName("🔴 余量跟着【渲染值的实际小数位】走，不跟着品类字典声明的 scale 走")
    void roundingSlackFollowsTheRenderedScale() {
        // 机构把单价改成按整数元渲染（param_schema 里 scale = 0）：
        // 半个刻度自动变成 0.5，余量 = 0.5 × 1200.00 = 600，expr 一个字不用改。
        // 🔴 反过来按声明的 scale 算，会在「声明 2 位、实际印 0 位」时算出一个偏小的余量，
        //    R06 又开始恒红 —— 而没人会想到要去改品类字典，那看起来与复核毫无关系
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey("unit_price");
        item.setScale(0);
        lenient().when(categoryService.getParamSchemaItems(CATEGORY, null)).thenReturn(List.of(item));
        stubAmountFields(new BigDecimal("720000"), new BigDecimal("600"), new BigDecimal("1200"));

        Map<String, Object> env = loader.load(report()).envFor(Map.of(), List.of());

        assertEquals(new BigDecimal("600"), env.get("fields.unit_price.rendered"),
                "单价没有按 scale = 0 渲染，这一条用例的前提不成立");
        BigDecimal slack = (BigDecimal) env.get("calc.unitPriceRoundingSlack");
        assertEquals(0, slack.compareTo(new BigDecimal("600")), "余量应当是 0.5 × 1200 = 600 元");
        // 🔴 这一句才是本用例的重点：stripTrailingZeros 会把 600.000 变成 6E+2，
        //    而 renderTemplate 只做 String.valueOf —— 命中说明里会印出「舍入余量 6E+2 元」，
        //    那句话要跟着报告归档 30 年
        assertEquals("600", slack.toString(),
                "余量的 scale 变成了负数，印出来会是科学计数法");
    }

    @Test
    @DisplayName("面积是负数时余量仍然非负 —— 负容差会让 <= 恒假，那是又一条恒红的 BLOCK")
    void roundingSlackIsNeverNegative() {
        // ⚠️ 负的建筑面积不是正常状态，但 value_num 是 decimal、负数存得进去，
        //    而余量是一个区间的【半宽】：它一旦为负，R06 的 <= 就恒假，
        //    成因从「单价舍入」变成「负容差」，比原来那条更难认
        stubAmountFields(new BigDecimal("1000"), new BigDecimal("10"), new BigDecimal("-120"));

        Map<String, Object> env = loader.load(report()).envFor(Map.of(), List.of());

        BigDecimal slack = (BigDecimal) env.get("calc.unitPriceRoundingSlack");
        assertEquals(new BigDecimal("0.6"), slack, "余量应当按面积的绝对值算");
        assertTrue(slack.signum() > 0, "余量必须为正");
    }

    @Test
    @DisplayName("🔴 展示用的那一格缺值时供 null 不供空串——R07 的命中说明两侧口径要一致")
    void displayOnlyFactIsNullRatherThanEmptyWhenTheCellIsMissing() {
        QlzgRuleFacts facts = loader.load(report());
        Map<String, Object> env = facts.envFor(Map.of(), List.of());

        // 🔴 键【在】（所以上面那条「供得上全部可用事实」的不变量仍然成立），而值是 null。
        //    这一格是脚本 07 那份清单里单列在「展示用」一节的：48 条 expr 没有一条读它，
        //    所以 null 不会让任何一次求值抛 —— 它只被 renderTemplate 看见，
        //    而那一支对「值为 null 且词表里有这个名字」的处置正是印「（这一格没有值）」
        assertTrue(facts.suppliedKeys().contains("fields.amount_in_words.rendered"),
                "键必须还在：它 available = true 且不在 CONDITIONAL_FACTS 里，"
                        + "少供一个键的后果见上面那条不变量的报错");
        assertNull(env.get("fields.amount_in_words.rendered"),
                "🔴 不能是空串。实测（2026-11-03 第五轮走查，报告 1 是一份空格子骨架）"
                        + "填空串时 R07 的命中说明印出「总价大写「」与小写 （这一格没有值） 不一致」："
                        + "同一句话里两侧口径不一致，而那个空引号恰好是脚本 07 处置 6 点名要避免的"
                        + "「看起来像文案写错了」的形状 —— 评估师读到的是模板少了个变量，"
                        + "而不是这一格没填。这份说明要跟着报告归档 30 年");

        // 🔴 端到端钉一次渲染结果，而不是只钉 null：renderTemplate 的两条处置分流
        //    （词表内说人话 / 词表外原样留着）在 QlzgRuleExprSandboxTest 里各有一条，
        //    但【loader 供的值究竟落到哪一支】只有这里能验
        assertEquals("总价大写「（这一格没有值）」与小写 （这一格没有值） 不一致，或大写格式无法解析",
                new QlzgRuleExprSandbox().renderTemplate(
                        "总价大写「${fields.amount_in_words.rendered}」与小写 "
                                + "${fields.total_price.rendered} 不一致，或大写格式无法解析",
                        new LinkedHashMap<>(env)),
                "这一句就是脚本 07 灌进去的 R07 message_template 原文。"
                        + "两侧都该说人话：大写那侧是「值 null」，小写那侧是「键不在」（条件性事实），"
                        + "两种缺法在文案上必须长成同一个样子 —— 评估师不该需要知道 loader 的内部分流");
    }

    @Test
    @DisplayName("🔴 项目行查不到是一次【响的】失败，不是「所有 project.* 都是中性值」")
    void aMissingProjectRowIsALoudFailure() {
        lenient().when(projectMapper.selectById(PROJECT_ID)).thenReturn(null);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> loader.load(report()));
        assertTrue(ex.getMessage().contains("项目行不存在"),
                "报错要点名是【项目行】不见了，否则排查的人会去查报告表");
    }

    @Test
    @DisplayName("没入库的报告（id 为空）不装载——它连 reportId 都拿不出来")
    void anUnsavedReportIsRejected() {
        QlzgReportDO unsaved = report();
        unsaved.setId(null);

        assertThrows(IllegalArgumentException.class, () -> loader.load(unsaved));
        assertThrows(IllegalArgumentException.class, () -> loader.load(null));
    }

    // ============ R23：ENUM / DATE / GEO 属性不参与 S03 比对 ============

    @Test
    @DisplayName("🔴 ENUM 属性存的是码、正文写的是人话——它不参与 subjectMismatchCount")
    void anEnumAttrIsNotComparedAgainstTheProse() {
        stubSubjectAndS03(new BigDecimal("120.00000000"));
        stubAttrSchema("area_type", "ENUM", "building_area", "DECIMAL");

        Map<String, Object> env = loader.load(reportWithSubject()).envFor(Map.of(), List.of());

        assertEquals(0, env.get("sections.S03.subjectMismatchCount"),
                "🔴 实测（2026-11-05，M-2 D1 走查第三轮，reportId=14）这一格是 1，"
                        + "逐格比对后那 1 处就是 area_type —— attrs 里存枚举码 BUILDING，"
                        + "正文那一格写「建筑面积」（把机器码印进一份法定报告是错的）。"
                        + "于是【填对的那一份被判不一致】，而唯一的变绿姿势是把 BUILDING 印进 Word。"
                        + "后端也没有码→标签的词表：param_schema 的 options 只有值、"
                        + "没有逐项的显示名，QlzgSubjectAttrsProcessor#renderValueText 对 ENUM "
                        + "就是 String.valueOf —— 所以「先翻成标签再比」这条路在本模块里不存在");
        assertEquals(Boolean.FALSE, env.get("sections.S03.rightTypeMismatch"),
                "right_type 同样是 ENUM，一并从计数里排除之后覆盖不能丢 —— 它有这条专属事实，"
                        + "而 R23 的 expr 两个都要看");
    }

    @Test
    @DisplayName("🔴 DATE 与 GEO 也不参与——attrs 里存的是 ISO 串与 {lng, lat} 对象")
    void aDateOrGeoAttrIsNotComparedAgainstTheProse() {
        stubMachineFormAttrsAndS03();
        stubAttrSchema("survey_date", "DATE", "geo_location", "GEO");

        Map<String, Object> env = loader.load(reportWithSubject()).envFor(Map.of(), List.of());

        assertEquals(0, env.get("sections.S03.subjectMismatchCount"),
                "DATE 在 attrs 里是 ISO 串「2026-11-05」（normalizeDate 刻意存字符串、不存 LocalDate），"
                        + "而报告那一格渲染出来是「2026年11月05日」—— 两个渲染器今天都在仓里"
                        + "（normalizeDate 与 QlzgReportValueFormatter#formatDate），所以这不是假设："
                        + "品类哪天在 S03 声明一个 DATE 属性，这一格就恒不一致。"
                        + "GEO 在 attrs 里是 {lng, lat} 这个对象，String.valueOf 出来是"
                        + "「{lng=120.15, lat=30.27}」（等号、不是冒号），正文里没有人会这么写");
    }

    @Test
    @DisplayName("排除面不能放太宽：建筑面积对不上仍然是 1 处")
    void aNumericMismatchStillCountsWhenEnumKeysAreExcluded() {
        stubSubjectAndS03(new BigDecimal("121.00000000"));
        stubAttrSchema("area_type", "ENUM", "building_area", "DECIMAL");

        Map<String, Object> env = loader.load(reportWithSubject()).envFor(Map.of(), List.of());

        assertEquals(1, env.get("sections.S03.subjectMismatchCount"),
                "🔴 这一条钉的是【排除面没有放太宽】：ENUM 那一格跳过之后 DECIMAL 那一格必须照旧比。"
                        + "少了它，「把 nonComparableAttrKeys 塞成 attrs 的全部键」这种改法"
                        + "也能让上面两条变绿，而 R23 从此对每一份报告恒通过 —— "
                        + "一条恒通过的 BLOCK 比没有这条规则更坏");
    }

    @Test
    @DisplayName("品类取不到 param_schema 时降级成【一个都不排除】——宁可见一条 BLOCK，不要一条恒通过的")
    void anUnknownParamSchemaFallsBackToComparingEverything() {
        stubSubjectAndS03(new BigDecimal("120.00000000"));
        lenient().when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.SUBJECT_ATTR))
                .thenReturn(List.of());

        Map<String, Object> env = loader.load(reportWithSubject()).envFor(Map.of(), List.of());

        assertEquals(1, env.get("sections.S03.subjectMismatchCount"),
                "排除集为空时 area_type 又落回字串比 —— 这是刻意的降级方向："
                        + "多判一处是一条评估师看得见、能豁免的 BLOCK，"
                        + "少判一处是一条【恒通过】的 BLOCK，而后者不会在任何界面上留下痕迹");
    }

    // ==================== 夹具 ====================

    private static QlzgReportDO report() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        report.setReportNo("RPREAL_ESTATE_MORTGAGE_RESIDENTIAL-20261103-0001");
        // 🔴 两个都留空：装载器对它们各有短路分支，而空报告正是本类要的夹具
        report.setSubjectId(null);
        report.setTemplateVersionId(null);
        return report;
    }

    private static QlzgProjectDO project() {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY);
        return project;
    }

    /** 一棵空的章节树：23 个章节码一个都不建节点，只要有 schemaVersion 能读 */
    private static QlzgSectionSchema sectionSchema() {
        return new QlzgSectionSchema("v1", null, new ArrayList<>());
    }

    // ---------- R23 那一组用的夹具 ----------

    private static final Long SUBJECT_ID = 77L;
    private static final Long SECTION_ID = 300L;

    /** 一份<b>带标的</b>的报告：上面那四条 R23 用例要比对 {@code attrs}，空报告走不到那一支 */
    private static QlzgReportDO reportWithSubject() {
        QlzgReportDO report = report();
        report.setSubjectId(SUBJECT_ID);
        return report;
    }

    /**
     * 标的的 {@code attrs} + S03 一节 + 该节下的两格
     *
     * <p>🔴 值<b>逐字取自</b>实测那份（{@code qlzg_subject} id=11 与
     * {@code qlzg_report_field} report_id=14 / section_id=302）：
     * {@code attrs.area_type} 是 {@code "BUILDING"}、正文那一格是 {@code "建筑面积"}；
     * {@code attrs.building_area} 是 {@code Double}（{@code JacksonTypeHandler} 读回来的形状，
     * 不是 {@code BigDecimal}），正文那一格是 AREA 态的 {@code value_num}。
     * 喂归一化后的类型的话，{@code String.valueOf} 出来的字串与线上不同，
     * 用本夹具的那三条用例会在【本地绿、线上红】的形状下通过。
     *
     * @param buildingAreaInReport 正文那一格写的建筑面积，用它切换「对得上 / 对不上」
     */
    private void stubSubjectAndS03(BigDecimal buildingAreaInReport) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("area_type", "BUILDING");
        attrs.put("building_area", 120.0D);
        stubSubject(attrs);
        stubS03Section();
        lenient().when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(
                s03Field(1L, "area_type", "TEXT", null, "建筑面积"),
                s03Field(2L, "building_area", "AREA", buildingAreaInReport, null)));
    }

    /**
     * 第 2 条用例的夹具：{@code attrs} 里一个 DATE 一个 GEO，S03 里各有一格<b>人话</b>
     *
     * <p>🔴 两个值的形状逐字取自归一化的产物（{@code normalizeDate} 存 ISO 串、
     * {@code normalizeGeo} 存 {@code {lng, lat}}）。而 {@code attrs} 是
     * {@code JacksonTypeHandler} 读回来的 {@code Map<String, Object>}，
     * 所以 GEO 那一格是 {@code LinkedHashMap} —— 装载器拿到的是
     * {@code String.valueOf(map)}，也就是 {@code "{lng=120.15, lat=30.27}"}
     */
    private void stubMachineFormAttrsAndS03() {
        Map<String, Object> geo = new LinkedHashMap<>();
        geo.put("lng", 120.15D);
        geo.put("lat", 30.27D);
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("survey_date", "2026-11-05");
        attrs.put("geo_location", geo);
        stubSubject(attrs);
        stubS03Section();
        lenient().when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(
                s03Field(1L, "survey_date", "TEXT", null, "2026年11月05日"),
                s03Field(2L, "geo_location", "TEXT", null, "东经 120.15°，北纬 30.27°")));
    }

    private void stubSubject(Map<String, Object> attrs) {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setAttrs(attrs);
        lenient().when(qlzgSubjectMapper.selectById(SUBJECT_ID)).thenReturn(subject);
    }

    private void stubS03Section() {
        QlzgReportSectionDO section = new QlzgReportSectionDO();
        section.setId(SECTION_ID);
        section.setReportId(REPORT_ID);
        section.setParentId(0L);
        section.setSectionCode("S03");
        section.setSectionTitle("评估对象和评估范围");
        section.setLevel(1);
        section.setSort(30);
        lenient().when(reportSectionMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(section));
    }

    private static QlzgReportFieldDO s03Field(Long id, String key, String kind,
                                              BigDecimal valueNum, String valueStr) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setId(id);
        field.setReportId(REPORT_ID);
        // 🔴 必须绑上节：装载器把 section_id 为空（或挂在不存在的节上）的行当孤儿跳掉，
        //    于是 S03 的正文是空的、subjectMismatchCount 恒为 0 ——
        //    断言 0 的那两条用例会绿得毫无意义（断言 1 的那两条会红，所以本夹具不是只为它们而写）
        field.setSectionId(SECTION_ID);
        field.setFieldKey(key);
        field.setFieldKind(kind);
        field.setValueNum(valueNum);
        field.setValueStr(valueStr);
        field.setSort(id.intValue());
        return field;
    }

    /**
     * R06 那三格的夹具：总价、单价、建筑面积
     *
     * <p>⚠️ 纸上这三格在 S10，而 {@code putFields} 是<b>按 field_key</b> 取的
     * （{@code QlzgReportRenderModel#indexByFieldKey}，不看挂在哪一节），
     * 所以这里复用 S03 那个夹具行、不另建一节：本组用例断言的是
     * {@code calc.recomputedTotalPrice} 与 {@code calc.unitPriceRoundingSlack}，
     * 与节无关。
     *
     * <p>🔴 三个值都走 {@code value_num} + {@code field_kind}，也就是走
     * {@code QlzgReportValueFormatter} 那条真渲染路：余量取的是<b>渲染值的实际小数位</b>，
     * 直接往 env 里塞一个 BigDecimal 就绕开了它，那一组用例会绿得毫无意义。
     */
    private void stubAmountFields(BigDecimal totalPrice, BigDecimal unitPrice, BigDecimal area) {
        lenient().when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(
                s03Field(1L, "total_price", "AMOUNT", totalPrice, null),
                s03Field(2L, "unit_price", "AMOUNT", unitPrice, null),
                s03Field(3L, "building_area", "AREA", area, null)));
    }

    /**
     * 品类 {@code param_schema} 里 {@code scope=SUBJECT_ATTR} 的那一支
     *
     * @param keysAndTypes 成对的序列，形如 {@code "area_type", "ENUM", "building_area", "DECIMAL"}
     */
    private void stubAttrSchema(String... keysAndTypes) {
        List<QlzgParamSchemaItem> items = new ArrayList<>();
        for (int i = 0; i + 1 < keysAndTypes.length; i += 2) {
            items.add(subjectAttrItem(keysAndTypes[i], keysAndTypes[i + 1]));
        }
        lenient().when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.SUBJECT_ATTR))
                .thenReturn(items);
    }

    private static QlzgParamSchemaItem subjectAttrItem(String key, String type) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setType(type);
        item.setScope(QlzgParamScopeEnum.SUBJECT_ATTR.getScope());
        return item;
    }
}
