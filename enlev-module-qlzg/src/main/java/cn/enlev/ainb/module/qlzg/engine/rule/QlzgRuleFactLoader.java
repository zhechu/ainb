package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalcResultDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseMatchDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.org.QlzgOrgDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalcResultMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMatchMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.org.QlzgOrgMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.engine.operator.AdjustmentChain;
import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseDisclosureBuilder;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallFacts;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.material.QlzgChecklistEvaluator;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportRenderModel;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportValueFormatter;
import cn.enlev.ainb.module.qlzg.util.QlzgMoneyWords;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineServiceImpl.IN_KEY_PARAMS;

/**
 * 把<b>一份报告</b>装成<b>一份 {@link QlzgRuleFacts}</b> —— 复核期唯一一次查库的地方
 *
 * <h3>🔴 一次装载、48 条规则共用，这个形状不是性能优化</h3>
 * 复核是<b>状态迁移的唯一入口</b>（§9.4 纪律 3），而它跑在「点定稿」这一下里。
 * 每条规则各自查库的话，48 条 × 二十来张表 = 一次分钟级操作，
 * 而定不了稿的表现是「按钮按下去转圈」，没人会想到是规则引擎在查库。
 * 更要紧的是<b>一致性</b>：两条规则各自查一次，中间隔着一毫秒，
 * 而那一毫秒里评估师正好存了一格 —— 于是 R06 看到的总价与 R07 看到的不是同一个，
 * 两条规则一条红一条绿，而纸面上它们判的是同一个数。
 *
 * <h3>🔴 纪律 (a)：算不出来的事实<b>不填中性值</b>，让整个装载失败</h3>
 * 脚本 07 处置 2 的纪律 (a)。填中性值恰好会把它反过来：
 * {@code calc.activeMethodCount} 少填一个键、{@link QlzgRuleFactKeys.Kind#COUNT} 的中性值是 0，
 * R02（≥2 种方法）会<b>恒红</b>；而 {@code fields.numericAiSourceCount} 少填、中性值也是 0，
 * R15 会<b>恒绿</b> —— 后者更坏，它在清单上显示成一条通过的 BLOCK，
 * 而它一次都没判过。所以本类的收尾是一道自检（{@link #selfCheck}）：
 * 词表里每一个 {@code available = true} 的事实都必须供得上，少一个就抛。
 * 🔴 比的是 {@link QlzgRuleFacts#suppliedKeys()}（基础 env ∪ 那 2 个按 {@code expr_params}
 * 现算的），<b>不是</b>基础 env —— 后者恒缺那 2 个，见 {@link #selfCheck} 的注释。
 *
 * <p>⚠️ 唯一的例外是 {@link #CONDITIONAL_FACTS} 那五个，见它自己的注释。
 *
 * <h3>🔴 纪律 (b)：{@code available = false} 的事实<b>一个都不填</b></h3>
 * {@link QlzgRuleRunner} 在<b>编译之前</b>就用 {@code firstUnavailable} 把引用了它们的规则
 * 整条判成 SKIPPED。填了中性值不会让那些规则跑起来（它压根不到求值那一步），
 * 只会让「词表说算不出来、env 里却有个值」这件事在排障时多一层要拆的谎。
 *
 * <h3>🔴 一律走租户拦截器，<b>不</b>用 {@code TenantUtils.executeIgnore}</h3>
 * 复核判的是「本机构这一份报告」，跨租户读一次就是把它判到了别人的数据上。
 * 唯一的例外是 {@code QlzgCaseMapper#selectVisibleByIds} 与
 * {@code QlzgTemplateVersionMapper#selectByIdAcrossTenants}：
 * 那两个方法<b>自己</b>在内部管租户（前者要能读到平台共享案例库
 * {@code tenant_id IS NULL} 的行，后者要能读到平台预置模板），
 * 且都要求显式传租户号或按主键取 —— 不是本类在绕过拦截器。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgRuleFactLoader {

    /**
     * 🔴 <b>条件性</b>事实：算不出来时整个键<b>不放进 env</b>，而不是放一个 0
     *
     * <p>前三个是 R06（总价 = 单价 × 建筑面积）的输入，而 R06 的种子说明写死了处置：
     * 「任一缺失即按处置 2 纪律 (a) 让整个复核运行 FAILED，不默认成 0 ——
     * 默认成 0 会让『总价 = 单价 × 0』在总价也是 0 时判成通过」。
     * 第四个 {@code calc.recomputedTotalPrice} 是它们的<b>乘积</b>（R06 命中说明里的展示值），
     * 所以它跟着输入一起有生灭：两个乘数少一个，这个键也不放。
     * 第五个 {@code calc.unitPriceRoundingSlack} 是由<b>其中两格派生</b>的舍入余量
     * （单价只印到某一位小数，那一位以下的所有信息都已经不在报告上了），
     * 它与第四个同一个生灭条件，理由也同一条：输入缺一格，余量就算不出来。
     *
     * <p>🔴 实现手法就是<b>不放这个键</b>：aviator 读到 env 里没有的变量会抛
     * （{@code NIL_WHEN_PROPERTY_NOT_FOUND = false}，见 {@link QlzgRuleExprSandbox}），
     * {@link QlzgRuleRunner} 把它接成一条 {@code error} 行，
     * 于是这一次运行的 {@code run_status} 是 FAILED 而不是「R06 通过」。
     * 一次响的失败，好过一条安静的绿。
     *
     * <p>⚠️ 只有这五个是条件性的，所以 {@link #selfCheck} 要把它们从「必须供上」里减掉。
     * 往这个集合里加第六个键之前先想清楚：每加一个，
     * 就多一条「算不出来时不响」的规则。
     * 🔴 判据是「它<b>只</b>因为这份报告确实缺某一格才算不出来」——
     * 第四、第五个都满足（缺的是单价或面积那两格），
     * 而「这个事实本版本压根没有数据源」<b>不</b>满足，
     * 那种要停用引用它的规则（见 {@link QlzgRuleFactKeys} 类注释）。
     *
     * <p>🔴 <b>public</b> 而不是包内可见：{@code QlzgRuleEnablementGuardTest} 要钉住这个集合的
     * <b>身份与规模</b>。它是自检的唯一例外，而例外是会被顺手扩大的 ——
     * 「这个事实今天供不上，先加进 CONDITIONAL_FACTS 让 CI 过去」看起来只是让测试变绿，
     * 实际是把一条规则从「响的失败」改成「安静的绿」，且改完 diff 里只多了一个字符串。
     */
    public static final Set<String> CONDITIONAL_FACTS = Set.of(
            QlzgReviewFactRoots.FIELDS_ROOT + ".total_price.rendered",
            QlzgReviewFactRoots.FIELDS_ROOT + ".unit_price.rendered",
            QlzgReviewFactRoots.FIELDS_ROOT + ".building_area.rendered",
            QlzgReviewFactRoots.CALC_ROOT + ".recomputedTotalPrice",
            QlzgReviewFactRoots.CALC_ROOT + ".unitPriceRoundingSlack");

    /** R06 的三个输入格。键名来自脚本 06 的 {@code section_schema}，S10 评估结论那一节 */
    private static final String KEY_TOTAL_PRICE = "total_price";
    private static final String KEY_UNIT_PRICE = "unit_price";
    private static final String KEY_BUILDING_AREA = "building_area";
    /** R07 的输入格：中文大写金额 */
    private static final String KEY_AMOUNT_IN_WORDS = "amount_in_words";

    /** S02 评估目的。R22 后半判据的正文来源（词表那一半由 {@link QlzgRuleFacts} 按规则算） */
    private static final String SECTION_S02 = "S02";

    /**
     * R17 的披露位置：S09 评估假设 + S12 报告使用限制说明
     *
     * <p>🔴 这两节是 §11.9 那句「估价的假设和限制条件」（GB/T 50291 第 8.0.2 条第 ⑤ 项）
     * 在<b>统一 Schema</b> 上的映射，R17 的种子 {@code description} 里逐字写着。
     *
     * <p>🔴 <b>刻意不从 {@code section_schema} 的 {@code bound_rules} 反推</b>：
     * 那一列记的是「这条规则<b>关心</b>哪几节」，不是「披露文本写到哪一节」。
     * 实测脚本 06 灌的那棵树里，绑了 R17 的是 <b>S08-1 实地查勘</b>与 <b>S15 附件</b> ——
     * 那正是缺件<b>发生</b>的地方（查勘照片没拍、权证没扫），
     * 而缺件的<b>披露</b>要写进 S09 / S12。两者不是一回事，
     * 按 {@code bound_rules} 取节会去查勘记录里找一句「权证未提供」，找不到，
     * 于是 R17 对每一份有缺件的报告恒红。
     * 那条种子自己的注释也这么写（脚本 06 第 443 行：
     * 「required=true 是因为缺件要在这里体现，而 R17 判的披露文本进 S09/S12」）。
     *
     * <p>⚠️ 也不按<b>节标题</b>去找（「标题里含『假设』或『限制』的就是披露节」）：
     * 那是 {@link QlzgSectionFactExtractor} 的类注释里点名不做的那一类关键词猜测，
     * 而标题是机构可改的 —— 改一次标题就换一个判据，且两边都不报错。
     */
    private static final List<String> DISCLOSURE_SECTION_CODES = List.of("S09", "S12");

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    /** 展示用的百分比形状，两位小数。见 {@link #formatPercent} 为什么要在装载器里格式化 */
    private static final int PERCENT_SCALE = 2;

    /**
     * {@code attrs} 里存的字面量<b>不可能</b>与报告正文相同的三类属性
     *
     * <p>🔴 交给 {@link #nonComparableAttrKeysOf} 派生出排除集，
     * 再由 {@code QlzgSectionFactExtractor#subjectMismatchCount} 跳过 —— 三类各自的理由
     * （ENUM 的码、DATE 的 ISO 串、GEO 的对象）逐条写在那个方法上，这里不抄第二遍。
     * 留在装载器这一侧的只有「哪些类型排除」这个<b>决定</b>：
     * 提取器是纯函数、拿不到 {@code QlzgCategoryService}，而这份排除集必须来自
     * 品类 {@code param_schema} 的<b>声明</b>，不能是提取器里写死的一份键名清单。
     *
     * <p>⚠️ 用 {@code EnumSet}（枚举常量集的惯用容器）而不是 {@code Set.of}：
     * 后者的 {@code contains(null)} 抛 NPE，而 {@code typeEnum()} 的返回类型是可空的。
     * {@code parseParamSchema} 的自检第 3 条保证了这里读到的 {@code type} 一定认得出来，
     * 所以两者<b>今天等价</b> —— 差别只在「哪天那条自检被放宽」时：
     * 一个是整次复核运行 FAILED、这份报告再也定不了稿，另一个是「这一格照旧比」。
     */
    private static final Set<QlzgParamTypeEnum> NON_COMPARABLE_ATTR_TYPES =
            EnumSet.of(QlzgParamTypeEnum.ENUM, QlzgParamTypeEnum.DATE, QlzgParamTypeEnum.GEO);

    @Resource
    private QlzgProjectMapper projectMapper;

    // 🔴 字段名带 qlzg 前缀：本模块已经因为「@Resource 字段名撞了别处的 Bean 名」起不来过一次
    @Resource
    private QlzgSubjectMapper qlzgSubjectMapper;

    @Resource
    private QlzgOrgMapper orgMapper;

    @Resource
    private QlzgTemplateVersionMapper templateVersionMapper;

    @Resource
    private QlzgReportMapper reportMapper;

    @Resource
    private QlzgReportSectionMapper reportSectionMapper;

    @Resource
    private QlzgReportFieldMapper reportFieldMapper;

    @Resource
    private QlzgCalcResultMapper calcResultMapper;

    @Resource
    private QlzgCalculationMapper calculationMapper;

    @Resource
    private QlzgCaseMatchMapper caseMatchMapper;

    @Resource
    private QlzgCaseMapper caseMapper;

    @Resource
    private QlzgParamSnapshotMapper paramSnapshotMapper;

    @Resource
    private QlzgMaterialMapper materialMapper;

    @Resource
    private QlzgCategoryService categoryService;

    @Resource
    private QlzgChecklistEvaluator checklistEvaluator;

    /**
     * 🔴 R31（{@code cases.selectedUntraceableCount}）的判定输入从这里取，
     * <b>不从 {@code qlzg_case} 取</b> —— 理由写在
     * {@code QlzgProvenanceMapper#selectTraceableCaseIds} 的注释里，一句话：
     * 手动录入案例的佐证材料是<b>必填</b>的，读活表会让 R31 恒为真，
     * 而一条恒绿的 BLOCK 规则比没有规则更坏
     */
    @Resource
    private QlzgProvenanceService provenanceService;

    /**
     * 🔴 字段名是<b>实现类的 Bean 名</b>，那是限定符不是冗余：
     * 第二个实现落地的那天，按类型注入会挑不出来。
     * 与 {@code MarketComparisonMethod} 里那一个字段同源同名，
     * 于是 R34 判的连乘积与测算引擎实际施加的<b>是同一条链</b>
     */
    @Resource
    private AdjustmentChain realEstateAdjustmentChain;

    /**
     * 装载一份报告的全部复核事实
     *
     * @param report 报告行，<b>必须已入库</b>（要有 {@code id}）且带 {@code projectId}
     * @return 事实集合，交给 {@link QlzgRuleRunner}
     * @throws IllegalStateException 数据不完整到没法判（项目行不见了、编号制度是个坏正则、
     *                               终选的案例行取不回来）—— 🔴 <b>刻意抛</b>，
     *                               调用方要把这一次运行记成 {@code run_status = FAILED}，
     *                               理由见类注释「纪律 (a)」那一段
     */
    public QlzgRuleFacts load(QlzgReportDO report) {
        if (report == null || report.getId() == null) {
            throw new IllegalArgumentException("装载复核事实需要一份已入库的报告（id 非空）");
        }
        Long reportId = report.getId();
        QlzgProjectDO project = projectMapper.selectById(report.getProjectId());
        if (project == null) {
            // 🔴 报告行的 project_id 是 NOT NULL 且有外键语义，查不到只可能是
            //    「项目被物理删了」或「传进来的报告属于别的租户」。两种都是事故，
            //    而继续往下走会得到一份「所有 project.* 都是中性值」的事实集合 ——
            //    R21 恒红、R22 恒绿，两份都错，且看不出错
            throw new IllegalStateException("报告 " + reportId + " 的项目行不存在（project_id="
                    + report.getProjectId() + "），无法装载复核事实");
        }
        QlzgSubjectDO subject = report.getSubjectId() == null
                ? null : qlzgSubjectMapper.selectById(report.getSubjectId());
        Map<String, Object> attrs = subject == null || subject.getAttrs() == null
                ? Collections.emptyMap() : subject.getAttrs();

        // ---------- 章节树：一律取【冻结】的那一份 ----------
        QlzgTemplateVersionDO version = report.getTemplateVersionId() == null
                ? null : templateVersionMapper.selectByIdAcrossTenants(report.getTemplateVersionId());
        QlzgSectionSchema schema;
        String schemaVersion;
        if (version != null && version.getSectionSchemaSnapshot() != null) {
            schema = QlzgSectionSchema.parse(version.getSectionSchemaSnapshot());
            schemaVersion = version.getSectionSchemaVersion() != null
                    ? version.getSectionSchemaVersion() : schema.schemaVersion();
        } else {
            schema = categoryService.getSectionSchema(project.getCategoryCode());
            schemaVersion = schema.schemaVersion();
        }

        // ---------- 正文：每节的渲染值 ----------
        List<QlzgReportSectionDO> sectionRows = reportSectionMapper.selectListByReportId(reportId);
        List<QlzgReportFieldDO> fieldRows = reportFieldMapper.selectListByReportId(reportId);
        Map<String, QlzgParamSchemaItem> paramByKey = QlzgReportRenderModel.indexParamByKey(
                categoryService.getParamSchemaItems(project.getCategoryCode(), null));
        Map<String, Map<String, String>> renderedByEnvCode =
                renderedByEnvCode(sectionRows, fieldRows, paramByKey);

        // ---------- 测算与案例（sections 的 R47 那一格要用到案例，所以先算） ----------
        QlzgCalcResultDO calcResult = calcResultMapper.selectLatestByReportId(reportId);
        List<QlzgCalculationDO> backing = backingCalculations(calcResult, report.getSubjectId());
        QlzgCalculationDO marketComparison = marketComparisonOf(backing);
        List<QlzgCaseMatchDO> selectedMatches = selectedMatchesOf(marketComparison);
        Map<Long, QlzgCaseDO> caseRows = caseRowsOf(selectedMatches);

        Map<String, Object> env = new LinkedHashMap<>(192);
        putReportAndProject(env, report, project);
        putCategory(env, project, schemaVersion);
        putSections(env, renderedByEnvCode, attrs, schema, sectionRows,
                manualCaseMarkers(selectedMatches, caseRows),
                nonComparableAttrKeysOf(project.getCategoryCode()));
        putFields(env, reportId, fieldRows, paramByKey);
        putCalc(env, calcResult, backing, marketComparison);
        putCases(env, selectedMatches, caseRows, project.getBaseDate(), attrs, reportId);
        putMaterials(env, project, renderedByEnvCode);
        putParams(env, backing);
        // 🔴 交给 QlzgRuleFacts 的两段【原文】：那 2 个事实依赖每条规则自己的 expr_params，
        //    所以不能在装载期算定，见那个类的类注释
        QlzgRuleFacts facts = new QlzgRuleFacts(env,
                calcResult == null ? null : calcResult.getDeterminationReason(),
                QlzgSectionFactExtractor.joinText(renderedByEnvCode.get(SECTION_S02)));
        // 🔴 自检的对象是 facts.suppliedKeys()，**不是** env。
        //    那 2 个依赖 expr_params 的事实刻意不在基础 env 里
        //    （QlzgRuleFacts 的构造函数见到它们在 env 里反而要抛），
        //    而 suppliedKeys() 的定义正是「基础 env ∪ 那 2 个」——
        //    它就是为这道自检而存在的（见它自己的注释）。
        //    拿 env 去比词表的实测后果：每一次复核都在装载那一刻失败，
        //    「生效的那一批规则一条都没判」，定稿被 REVIEW_RUN_INCOMPLETE 恒拦，
        //    而复核工作台上那一批全是一样的灰色问号 —— 一份也定不了稿
        //    （🔴 这里刻意不写条数：它随解封在动，脚本 27 之后是 29 条，
        //     写死了就是下一份要清的过期口径。生效值由
        //     QlzgRuleEnablementGuardTest#effectiveEnablementMatchesTheTwoBatches 钉着）
        selfCheck(facts);
        return facts;
    }

    // ==================== report.* / project.* ====================

    private void putReportAndProject(Map<String, Object> env, QlzgReportDO report,
                                     QlzgProjectDO project) {
        String reportRoot = QlzgReviewFactRoots.REPORT_ROOT;
        String reportNo = report.getReportNo();
        env.put(reportRoot + ".reportNo", nullToEmpty(reportNo));
        env.put(reportRoot + ".reportNoMatchesPattern", matchesReportNoPattern(reportNo));
        env.put(reportRoot + ".reportNoDuplicateCount", (int) reportMapper.countByReportNo(reportNo));
        env.put(reportRoot + ".placeholderRemaining", zeroIfNull(report.getPlaceholderRemaining()));
        env.put(reportRoot + ".placeholderScanHits", zeroIfNull(report.getPlaceholderScanHits()));

        LocalDate baseDate = project.getBaseDate();
        LocalDate reportDate = project.getReportDate();
        boolean bothDates = baseDate != null && reportDate != null;
        env.put(reportRoot + ".baseDate", dateText(baseDate));
        env.put(reportRoot + ".reportDate", dateText(reportDate));
        env.put(reportRoot + ".hasReportDate", reportDate != null);
        // 🔴 任一侧缺失即判「关系不成立」，且天数给 -1 这个<b>看得出来的假值</b>：
        //    R12 的 expr 是两半的合取，缺报告日时前半为假 ⟹ BLOCK，
        //    而它的 message_template 会把 ${report.reportDate} 渲成空串，
        //    整句读作「评估基准日 2026年03月15日 与报告日  的关系不成立」——
        //    那个空位正是原因。反过来填 true + 0 的话 R12 会通过，
        //    而一份没有报告日的报告是不该定稿的（S13 那一节也没东西可渲）
        env.put(reportRoot + ".baseDateNotAfterReportDate",
                bothDates && !baseDate.isAfter(reportDate));
        env.put(reportRoot + ".reportToBaseDays",
                bothDates ? (int) ChronoUnit.DAYS.between(baseDate, reportDate) : -1);

        env.put(reportRoot + ".procedureRestricted",
                Boolean.TRUE.equals(project.getProcedureLimited())
                        && StringUtils.hasText(project.getProcedureLimitReason()));
        // 🔴 restrictionDisclosed 在 putSections 里补，它要读那边刚放进 env 的三个值

        String projectRoot = QlzgReviewFactRoots.PROJECT_ROOT;
        env.put(projectRoot + ".isStatutory", Boolean.TRUE.equals(project.getIsStatutory()));
        env.put(projectRoot + ".hasClientId", project.getClientId() != null);
        // 🔴 purpose 是单值 varchar，所以这个计数只可能是 0 或 1 ——
        //    R22 判的是「目的唯一」，而它真正的判据是后半那个
        //    sections.S02.containsCompoundPurpose（一句话里写了两个目的）。
        //    前半留着是为了「purpose 整列空着」这种最粗糙的情形
        env.put(projectRoot + ".purposeCount", StringUtils.hasText(project.getPurpose()) ? 1 : 0);
        env.put(projectRoot + ".isStateOwned", Boolean.TRUE.equals(project.getIsStateOwned()));
    }

    /**
     * 报告编号是否合本机构声明的编号制度
     *
     * <p>🔴 <b>没声明就返回 {@code true}</b>，这条是整个 R04 里最容易被改错的一句。
     * {@code qlzg_org.report_no_pattern} 可空，空 = 本机构没有编号制度。
     * 返回 {@code false} 的话，R04（BLOCK）对<b>每一个还没填这一列的机构</b>恒红 ——
     * 而一条恒红的 BLOCK 会被每份报告豁免一次，豁免多了它就等于不存在
     * （§11.9.1 纪律 3 点名要防的正是这个循环），
     * 连带把 R04 后半那个<b>真判据</b>（编号不得重复）也一起废掉。
     * 「没有制度可判」与「判过了没问题」的区别记在规则的 {@code description} 里
     * （脚本 22 第 4 节），界面上看得见。
     *
     * <p>🔴 匹配口径是<b>整串</b>（{@link Pattern#matches}），不是「找得到一段」：
     * 用 {@code find()} 的话，机构写 {@code ^RP} 想约束前缀，
     * 而 {@code RP2026-垃圾后缀} 也会通过 —— 一条看起来在生效、实际拦不住任何东西的校验。
     *
     * <p>🔴 正则编译不过<b>抛</b>，不回落成 {@code true}：
     * 那是机构可写的数据被拿去 {@code Pattern.compile}，编译不过意味着
     * 「这家机构的编号制度没法判」。回落成通过等于悄悄把 R04 的前半关掉，
     * 而配置页上显示的仍是那条正则。I5-e 会在<b>保存时</b>就编译一次，
     * 所以走到这里还炸的只剩「有人直接改了库」—— 那正是要响的一种。
     */
    private boolean matchesReportNoPattern(String reportNo) {
        QlzgOrgDO org = orgMapper.selectByTenantId(TenantContextHolder.getRequiredTenantId());
        String pattern = org == null ? null : org.getReportNoPattern();
        if (!StringUtils.hasText(pattern)) {
            return true;
        }
        if (!StringUtils.hasText(reportNo)) {
            return false;
        }
        try {
            return Pattern.matches(pattern.trim(), reportNo);
        } catch (PatternSyntaxException e) {
            throw new IllegalStateException("机构的报告编号制度不是一个合法的正则（"
                    + pattern + "）：" + e.getDescription()
                    + "。请在【内控配置】里改回来 —— 这一列编译不过时 R04 无法判定", e);
        }
    }

    // ==================== category.* ====================

    /**
     * 🔴 {@code category.*} 这个<b>名字</b>说的是命名空间，不是说数据取自 {@code qlzg_category}
     *
     * <p>{@code schemaVersion} 取的是<b>报告绑定的那一版模板</b>冻下来的
     * {@code section_schema_version}，不是品类当前那一列。
     * 取当前的话，品类改一次 schema（比如 2027-01-01 三个新准则同时生效），
     * 一份<b>已经出了稿</b>的报告的 R01 / R05 判定会跟着变 ——
     * 那份报告是按当时的准则出的，让它跟着改等于篡改历史。
     * 与 {@code MarketComparisonMethod} 只读<b>冻结</b>参数快照是同一条纪律。
     */
    private void putCategory(Map<String, Object> env, QlzgProjectDO project, String schemaVersion) {
        String root = QlzgReviewFactRoots.CATEGORY_ROOT;
        env.put(root + ".categoryCode", nullToEmpty(project.getCategoryCode()));
        env.put(root + ".schemaVersion", nullToEmpty(schemaVersion));
    }

    // ==================== sections.* ====================

    private void putSections(Map<String, Object> env,
                             Map<String, Map<String, String>> renderedByEnvCode,
                             Map<String, Object> attrs,
                             QlzgSectionSchema schema,
                             List<QlzgReportSectionDO> sectionRows,
                             List<String> manualCaseMarkers,
                             Set<String> nonComparableAttrKeys) {
        env.putAll(QlzgSectionFactExtractor.extract(new QlzgSectionFactExtractor.Input(
                renderedByEnvCode, attrs, manualCaseMarkers, nonComparableAttrKeys)));
        QlzgSectionFactExtractor.TreeDiff diff =
                QlzgSectionFactExtractor.treeDiff(schema, sectionRows);
        String root = QlzgReviewFactRoots.SECTIONS_ROOT;
        env.put(root + ".missingRequiredCount", diff.missingRequiredCount());
        env.put(root + ".missingRequiredCodes", nullToEmpty(diff.missingRequiredCodes()));
        env.put(root + ".treeMismatchCount", diff.treeMismatchCount());

        // 🔴 与 sections.S08.* 【同源】：读的是刚放进 env 的那三个值，不是再判一遍。
        //    另写一份判定的话，两处只在某一格为空时给出不同结果，
        //    而 R26 用 sections.S08.*、R48 用 report.restrictionDisclosed ——
        //    两条 BLOCK 会对同一份报告一条红一条绿，且两边的说明都读着通顺
        String s08 = QlzgReviewFactRoots.SECTIONS_ROOT + ".S08.";
        env.put(QlzgReviewFactRoots.REPORT_ROOT + ".restrictionDisclosed",
                Boolean.TRUE.equals(env.get(s08 + "restrictionFactDisclosed"))
                        && Boolean.TRUE.equals(env.get(s08 + "impactDisclosed"))
                        && Boolean.TRUE.equals(env.get(s08 + "alternativeProcedureDisclosed")));
    }

    /**
     * 品类 {@code param_schema}（{@code scope=SUBJECT_ATTR}）里
     * <b>类型落在 {@link #NON_COMPARABLE_ATTR_TYPES} 里</b>的那些标的属性键
     *
     * <p>🔴 交给 {@code QlzgSectionFactExtractor#subjectMismatchCount} 做排除用：
     * 这几类属性在 {@code attrs} 里存的字面量与报告正文里写的<b>不可能相同</b>
     * （ENUM 存的是 {@code options} 里的一个值，如 {@code area_type = "BUILDING"}，
     * 而正文里必须是人话「建筑面积」），按字串比的结果是
     * <b>填对的那一份被判不一致</b>、而唯一的变绿姿势是把机器码印进一份法定报告。
     *
     * <p>🔴 实测读数（2026-11-05，M-2 D1 走查，reportId=14）：
     * {@code sections.S03.subjectMismatchCount = 1}，逐格比对后那 1 处就是 {@code area_type}；
     * 同一份报告 S03 里另外四格能比的（{@code location} / {@code community_name} /
     * {@code cert_no} 是 STRING，{@code building_area} 是 DECIMAL）全部一致 ——
     * 也就是说这条 BLOCK 当时<b>只</b>报了一个假错，一个真错也没抓到。
     * 该品类的 S03 一共声明 8 个 {@code field_key}，与 {@code SUBJECT_ATTR} 命名空间
     * 相交的是 6 个，上面那 5 个加上 {@code right_type}（ENUM，由
     * {@code rightTypeMismatch} 专属事实兜住），排除面到此为止。
     *
     * <p>🔴 只取 {@code SUBJECT_ATTR} 这一个 scope，理由与
     * {@code QlzgSubjectAttrsProcessor#normalize} 上那条相同：另两个 scope 的 key
     * 与标的属性是<b>不同的命名空间</b>，混进来的话一个恰好同名的参数键
     * 会把该比的那一格也一起排除掉 —— 那是一次<b>静默</b>的漏判。
     *
     * <p>⚠️ 品类查不到、或 schema 里没有这三类时返回空集（= 一个都不排除），
     * 与修好之前的行为一致：这里的降级方向刻意选「多判一处不一致」而不是「少判」，
     * 前者是一条评估师看得见的 BLOCK，后者是一条恒通过的 BLOCK。
     */
    private Set<String> nonComparableAttrKeysOf(String categoryCode) {
        List<QlzgParamSchemaItem> items =
                categoryService.getParamSchemaItems(categoryCode, QlzgParamScopeEnum.SUBJECT_ATTR);
        if (items == null || items.isEmpty()) {
            return Set.of();
        }
        Set<String> keys = new LinkedHashSet<>(items.size());
        for (QlzgParamSchemaItem item : items) {
            if (item != null && NON_COMPARABLE_ATTR_TYPES.contains(item.typeEnum())
                    && StringUtils.hasText(item.getKey())) {
                keys.add(item.getKey());
            }
        }
        return keys;
    }

    /**
     * 每节的 {@code field_key → 渲染值}
     *
     * <p>🔴 走 {@link QlzgReportValueFormatter#format}，<b>不</b>读 {@code value_str} 原文：
     * 一节里只有一格 {@code survey_photo_count}（COUNT 态）时 {@code value_str} 是 {@code null}、
     * 渲染值是「4」，按原文算的话 S08-1 恒判成空的，而 R27 那一类
     * {@code textLen > 0} 的判据要的是「纸上有没有东西」。
     *
     * <p>🔴 分组<b>不能</b>复用 {@link QlzgReportRenderModel#indexByFieldKey}：
     * 那份索引是「一个键一行」（同一个键在两节里各有一行时只留 {@code sort} 小的那一行），
     * 而这里要的是【每一节的全部行】，用它会把第二节里同名的那一格整个丢掉。
     * 同一条注意写在 {@code QlzgReportComposeServiceImpl#sectionBlocks} 上，两边必须一致 ——
     * 不一致的话，报告正文里印着的那段文字与复核判的那段不是同一段。
     */
    private Map<String, Map<String, String>> renderedByEnvCode(
            List<QlzgReportSectionDO> sectionRows,
            List<QlzgReportFieldDO> fieldRows,
            Map<String, QlzgParamSchemaItem> paramByKey) {
        Map<Long, String> envCodeBySectionId = new LinkedHashMap<>(sectionRows.size() * 2);
        for (QlzgReportSectionDO section : sectionRows) {
            envCodeBySectionId.put(section.getId(),
                    QlzgRuleFactKeys.envCodeOf(section.getSectionCode()));
        }
        Map<String, Map<String, String>> rendered = new LinkedHashMap<>();
        // 🔴 fieldRows 已经按 sort, id 排过序（QlzgReportFieldMapper 的 ORDER BY），
        //    LinkedHashMap 保序 ⟹ joinText 拼出来的顺序就是纸上的顺序
        for (QlzgReportFieldDO field : fieldRows) {
            String envCode = envCodeBySectionId.get(field.getSectionId());
            if (envCode == null) {
                // 🔴 挂在一个不存在的节上（或 section_id 为空）的孤儿行。
                //    跳掉而不是抛：它压根不会渲进 Word（渲染按节走），
                //    所以复核也不该看见它 —— 让它出现在事实里等于判一段纸上没有的文字
                continue;
            }
            String text = QlzgReportValueFormatter.format(field, paramByKey.get(field.getFieldKey()));
            if (text == null) {
                continue;
            }
            rendered.computeIfAbsent(envCode, key -> new LinkedHashMap<>())
                    .put(field.getFieldKey(), text);
        }
        return rendered;
    }

    /**
     * R47 的标记串：每条已终选的手动案例一个坐落
     *
     * <p>🔴 走 {@link QlzgCaseDisclosureBuilder#locationOf}，也就是
     * 平台生成的披露文本里那个坐落<b>本身</b>。理由逐字写在那个方法上：
     * 两边各拼一份的话，评估师照平台文本确认过、文本也进了 S11，而 R47 仍判「未披露」。
     */
    private List<String> manualCaseMarkers(List<QlzgCaseMatchDO> selectedMatches,
                                           Map<Long, QlzgCaseDO> caseRows) {
        List<String> markers = new ArrayList<>();
        for (QlzgCaseMatchDO match : selectedMatches) {
            QlzgCaseDO row = caseRows.get(match.getCaseId());
            if (row != null && QlzgCaseSourceTypeEnum.MANUAL.getType().equals(row.getSourceType())) {
                markers.add(QlzgCaseDisclosureBuilder.locationOf(row));
            }
        }
        return markers;
    }

    // ==================== fields.* ====================

    private void putFields(Map<String, Object> env, Long reportId,
                           List<QlzgReportFieldDO> fieldRows,
                           Map<String, QlzgParamSchemaItem> paramByKey) {
        String root = QlzgReviewFactRoots.FIELDS_ROOT;
        Map<String, QlzgReportFieldDO> byKey = QlzgReportRenderModel.indexByFieldKey(fieldRows);

        putRenderedNumber(env, root, byKey, paramByKey, KEY_TOTAL_PRICE);
        putRenderedNumber(env, root, byKey, paramByKey, KEY_UNIT_PRICE);
        putRenderedNumber(env, root, byKey, paramByKey, KEY_BUILDING_AREA);
        putTotalPriceCrossCheck(env, root);

        String words = rendered(byKey.get(KEY_AMOUNT_IN_WORDS), paramByKey.get(KEY_AMOUNT_IN_WORDS));
        BigDecimal parsed = QlzgMoneyWords.parseWords(words);
        Object totalPrice = env.get(root + "." + KEY_TOTAL_PRICE + ".rendered");
        // 🔴 这一格刻意放 null，**不**走 nullToEmpty：它是【只出现在 message_template 里】的
        //    展示用事实（脚本 07 那份清单把它单列在「展示用」一节，48 条 expr 里没有一条读它），
        //    所以 null 不会让任何一次求值抛 —— 它只会被 QlzgRuleExprSandbox#renderTemplate 看见，
        //    而那一支对「值为 null 且词表里有这个名字」的处置正是印「（这一格没有值）」。
        //    实测（2026-11-03 第五轮走查，报告 1 是一份空格子骨架）填空串的后果：
        //    命中说明印出「总价大写「」与小写 （这一格没有值） 不一致」——
        //    🔴 同一句话里两侧口径不一致，而「」恰好是处置 6 点名要避免的那种
        //    「看起来像文案写错了」的形状（评估师读到的是模板少了个变量，
        //    而不是这一格没填）。这份说明要跟着报告归档 30 年。
        env.put(root + "." + KEY_AMOUNT_IN_WORDS + ".rendered", words);
        // 🔴 解析失败也算「命中」的那一半（V5 R07）：parseOk = false 就让整条 R07 判红，
        //    而 matchesNumeric 同时为 false —— 两个都是 false 时 expr 的合取为假，
        //    不会出现「解析不出来但因为另一半是真而放行」
        env.put(root + "." + KEY_AMOUNT_IN_WORDS + ".parseOk", parsed != null);
        env.put(root + "." + KEY_AMOUNT_IN_WORDS + ".matchesNumeric",
                parsed != null && totalPrice instanceof BigDecimal numeric
                        && parsed.compareTo(numeric) == 0);

        int numericAiSourceCount = 0;
        List<String> numericAiSourceKeys = new ArrayList<>();
        for (QlzgReportFieldDO field : fieldRows) {
            // 🔴 数【行】不数【键】：同一个键在两个节里各有一行是合法的，
            //    两行都可以是 AI 生成的，而 R15 要的是「纸上由 AI 生成的数有几处」
            if (QlzgReportFieldSourceTypeEnum.AI.getType().equals(field.getSourceType())
                    && !QlzgReportFieldKindEnum.TEXT.getKind().equals(field.getFieldKind())) {
                numericAiSourceCount++;
                numericAiSourceKeys.add(field.getFieldKey());
            }
        }
        env.put(root + ".numericAiSourceCount", numericAiSourceCount);
        env.put(root + ".numericAiSourceKeys", String.join("、", numericAiSourceKeys));
        env.put(root + ".unconfirmedNeedConfirmCount",
                zeroIfNull(reportFieldMapper.countMarkedUnconfirmed(reportId)).intValue());
    }

    /**
     * 🔴 解析不出来就<b>整个键不放</b>，见 {@link #CONDITIONAL_FACTS}
     */
    private void putRenderedNumber(Map<String, Object> env, String root,
                                   Map<String, QlzgReportFieldDO> byKey,
                                   Map<String, QlzgParamSchemaItem> paramByKey,
                                   String fieldKey) {
        BigDecimal value = QlzgReportValueFormatter.parseForWords(
                rendered(byKey.get(fieldKey), paramByKey.get(fieldKey)));
        if (value != null) {
            env.put(root + "." + fieldKey + ".rendered", value);
        }
    }

    private static String rendered(QlzgReportFieldDO field, QlzgParamSchemaItem item) {
        return field == null ? null : QlzgReportValueFormatter.format(field, item);
    }

    /**
     * R06 的两个派生事实：{@code calc.recomputedTotalPrice} 与 {@code calc.unitPriceRoundingSlack}
     *
     * <p>🔴 放在 {@link #putFields} 而<b>不是</b> {@code putCalc}：它们的输入就是上面那两格，
     * 而这两格<b>可能不在 env 里</b>（{@link #CONDITIONAL_FACTS}）。
     * 从 env 读回来再算，缺任何一个就整个键不放 —— 与输入同生共死，
     * 不需要在这里重复一遍「哪几格是必需的」那份清单。
     *
     * <p>⚠️ 缺输入时<b>不放</b>而不是放 0：放 0 会让命中说明印出
     * 「单价 × 面积 = 0」，评估师读到的是一个<b>看起来算过了</b>的错数。
     * 不放的话那一次运行本来就 FAILED（R06 的 expr 读不到变量会抛），模板压根不渲染。
     *
     * <p>🔴 用 {@code instanceof} 而不是 {@code env.get(...) != null}：
     * env 里这三个键的值只可能是 {@link BigDecimal}（{@link #putRenderedNumber} 放的），
     * 而 {@code containsKey} 判不出「有人往里塞了个 String」那种编程错误 ——
     * 塞了之后这里会静默跳过、键不放，表现与「这份报告确实缺那一格」一模一样。
     *
     * <h3>🔴 第二个事实是这次修的重点：R06 的容差里必须扣掉单价那一位小数的舍入余量</h3>
     * 单价在平台上<b>是被舍入到 2 位小数存下来的</b>：
     * {@code QlzgCalcResultServiceImpl#resolveUnitPrice} 走
     * {@code QlzgCalcNumbers.scale(ratio.value(), RESULT_SCALE)}，而 {@code RESULT_SCALE = 2}
     * 是与 {@code qlzg_calculation.result_value} 的 {@code decimal(24,2)} 对齐的。
     * 于是「总价 = 单价 × 面积」这道乘法在报告纸上<b>永远不可能精确成立</b>：
     * 单价最多差半个最小刻度，乘上面积之后差 {@code 0.005 × 面积}。
     *
     * <p>🔴 实测（2026-11-05 第四轮 M-2 走查，reportId=15）：总价 {@code 3525161.16}、
     * 单价 {@code 29376.34}、面积 {@code 120.00} → 积 {@code 3525160.8000}、差 {@code 0.36} 元，
     * 而容差写死 {@code 0.01} → BLOCK。🔴 而这一对数<b>都是平台自己算出来、原样抄进 S10 的</b>
     * （走查脚本把 {@code finalValue} / {@code finalUnitPrice} 直接填进那两格），
     * 也就是说 R06 判红了平台自产的一对数。差值的上界是 {@code 0.005 × 面积}，
     * 面积只要超过 2 ㎡ 它就大于 0.01 —— <b>对任何一份真实报告 R06 恒红</b>。
     *
     * <p>🔴 恒红的唯一出路本来是「豁免一条 BLOCK」，而 §11.9.1 纪律 3 点名要防的正是这个循环
     * （评估师被一条永远红的规则烦到要求关掉规则引擎），
     * 且方案 line 4839 明确 ❌ 不做规则条目级开关。所以修的是<b>判定式</b>，不是容差：
     * {@code p.tolerance} 保持 {@code 0.01} 不动（V5 §11.9 line 4558 逐字钉着这个值，
     * 它覆盖的是总价<b>自己</b>那一位的舍入），余量作为一个<b>显式的事实</b>加进去，
     * 并在命中说明里印出来（纪律 3 要求说明里含判定用到的原始数值与阈值）。
     *
     * <p>🔴 用<b>渲染值的实际 scale</b>（{@code unitPrice.scale()}）而不是 {@code param_schema}
     * 声明的 scale：机构哪天把单价渲成整数元，余量自动变成 {@code 0.5 × 面积}，规则一个字不用改。
     * 反过来按声明的 scale 算，会在「声明 2 位、实际印 0 位」时算出一个<b>偏小</b>的余量，
     * R06 又开始恒红 —— 而没人会想到要去改品类字典里的 scale，那看起来与复核毫无关系。
     *
     * <p>🔴 面积取 {@code abs()}：余量是一个区间的<b>半宽</b>，必须非负。
     * 负数会让 {@code <=} 恒假 —— 又一条恒红的 BLOCK，而这次的成因是负容差，比原来那条更难认。
     *
     * <p>⚠️ 刻意<b>不</b>把判定式反过来解单价（{@code |单价 − round(总价 / 面积, scale)| <= 容差}）：
     * 它对「总价抄错」更敏感，但对「单价最后一位抄错」反而<b>更松</b>
     * （差正好 0.01 时判过），而后者才是这条规则要防的那一类（比对渲染值就是为了防「算得对、抄错了」）。
     * 且它改掉了 V5 那条规则的名字与方向（「总价 = 单价 × 面积」）。
     */
    private static void putTotalPriceCrossCheck(Map<String, Object> env, String fieldsRoot) {
        Object unit = env.get(fieldsRoot + "." + KEY_UNIT_PRICE + ".rendered");
        Object area = env.get(fieldsRoot + "." + KEY_BUILDING_AREA + ".rendered");
        if (unit instanceof BigDecimal unitPrice && area instanceof BigDecimal buildingArea) {
            env.put(QlzgReviewFactRoots.CALC_ROOT + ".recomputedTotalPrice",
                    unitPrice.multiply(buildingArea));
            env.put(QlzgReviewFactRoots.CALC_ROOT + ".unitPriceRoundingSlack",
                    noNegativeScale(halfUlp(unitPrice.scale()).multiply(buildingArea.abs())));
        }
    }

    /**
     * 一个最小刻度的<b>一半</b>：scale = 2 → {@code 0.005}，scale = 0 → {@code 0.5}
     *
     * <p>🔴 用 {@code BigDecimal.valueOf(5, scale + 1)}：一次构造、精确、不抛，
     * 且在 scale 为负（渲染成「3E+4」这种形状）时仍然给出正确的那个 5 × 10^|scale|。
     */
    private static BigDecimal halfUlp(int scale) {
        return BigDecimal.valueOf(5, scale + 1);
    }

    /**
     * 去掉尾随的 0，但<b>不让 scale 变负</b>
     *
     * <p>🔴 {@code new BigDecimal("600.0").stripTrailingZeros()} 是 {@code 6E+2}，
     * 而 {@link QlzgRuleExprSandbox#renderTemplate} 只做 {@code String.valueOf}、不做任何格式化 ——
     * 命中说明里会印出「舍入余量 6E+2 元」。那句话要跟着报告归档 30 年。
     *
     * <p>⚠️ 它<b>够得着</b>：单价按整数元渲染（scale 0 → 半个刻度 0.5）、面积是 1200 这种整数时，
     * 余量就是 600.0。
     */
    private static BigDecimal noNegativeScale(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    // ==================== calc.* ====================

    private void putCalc(Map<String, Object> env, QlzgCalcResultDO calcResult,
                         List<QlzgCalculationDO> backing, QlzgCalculationDO marketComparison) {
        String root = QlzgReviewFactRoots.CALC_ROOT;
        Set<String> methodCodes = new LinkedHashSet<>();
        int staleCount = 0;
        for (QlzgCalculationDO calculation : backing) {
            if (QlzgCalculationStatusEnum.STALE.getStatus().equals(calculation.getStatus())) {
                staleCount++;
            } else if (QlzgCalculationStatusEnum.SUCCESS.getStatus().equals(calculation.getStatus())) {
                methodCodes.add(calculation.getMethodCode());
            }
        }
        env.put(root + ".activeMethodCount", methodCodes.size());
        env.put(root + ".staleCount", staleCount);
        // 🔴 LIST 档的中性值是空列表而不是 null。include(calc.methodCodes, 'X') 收到 nil
        //    【不抛】，且给出与空列表完全相同的判定（实测 5.3.3）—— 所以填 null 不会有任何东西变红，
        //    而它唯一会被看见的地方是渲染：命中说明里会印出 "${calc.methodCodes}" 这串原文。
        //    详见 QlzgRuleFactKeys.Kind.LIST 的注释
        env.put(root + ".methodCodes", new ArrayList<>(methodCodes));
        env.put(root + ".usesMarketComparison",
                methodCodes.contains(QlzgValuationMethodEnum.MARKET_COMPARISON.getCode()));

        String determinationReason = calcResult == null ? null : calcResult.getDeterminationReason();
        env.put(root + ".determinationReasonLen",
                determinationReason == null ? 0 : determinationReason.length());

        BigDecimal deviationRate = calcResult == null ? null : calcResult.getDeviationRate();
        // 🔴 null → 0：单一方法综合出来的结论没有「离散度」可比，
        //    而 R09 是 WARN，判它「偏差 0%」在语义上正是「没有偏差可言」
        env.put(root + ".deviationRate", deviationRate == null ? BigDecimal.ZERO : deviationRate);
        env.put(root + ".deviationRateText", formatPercent(deviationRate));

        AdjustmentChainFacts chain = adjustmentChainFacts(marketComparison);
        env.put(root + ".adjustmentStepIncompleteCount", chain.incompleteSteps());
        env.put(root + ".adjustmentChainProduct", chain.product());
    }

    /**
     * 报告<b>引用的</b>那批测算 —— 不是这个标的下的全部测算
     *
     * <p>🔴 范围取 {@code qlzg_calc_result.calculation_ids}，这条决定了 R02 判得对不对：
     * 结果确定<b>之后</b>评估师又跑了第三种方法（比如想看看成本法差多少），
     * 那一行不在综合结论的<b>背书集合</b>里，而报告纸上写的仍是原来两种。
     * 按标的取全部的话 {@code activeMethodCount} 会变成 3，
     * R02（≥2 种方法）通过 —— 而它通过的理由是一条<b>没进报告</b>的测算。
     *
     * <p>🔴 {@code calcResult} 为 {@code null} 时返回空表，于是
     * {@code activeMethodCount = 0} ⟹ R02 BLOCK。这是<b>诚实</b>的：
     * 一份还没做结果确定的报告本来就不能定稿。
     * {@code QlzgCalcResultMapper#selectLatestByReportId} 上写了同一句话 ——
     * 那边<b>刻意不做</b>「查不到就退回按标的取」的兜底，兜底会把
     * 「没有结论」翻译成「结论没问题」。
     */
    private List<QlzgCalculationDO> backingCalculations(QlzgCalcResultDO calcResult, Long subjectId) {
        if (calcResult == null || calcResult.getCalculationIds() == null
                || calcResult.getCalculationIds().isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> backingIds = new LinkedHashSet<>(calcResult.getCalculationIds());
        List<QlzgCalculationDO> out = new ArrayList<>(backingIds.size());
        for (QlzgCalculationDO calculation : calculationMapper.selectListBySubjectId(subjectId)) {
            if (backingIds.contains(calculation.getId())) {
                out.add(calculation);
            }
        }
        return out;
    }

    /**
     * 背书集合里那一次<b>成功的</b>市场比较法测算
     *
     * <p>🔴 只认 {@code SUCCESS}：R34 判的是「修正链完整且连乘积在区间内」，
     * 而一次 FAILED 的运行没有施加过任何系数，拿它的快照去判等于判一份没算过的算式。
     *
     * <p>🔴 有多条时取 {@code id} 最大的：{@code selectListBySubjectId} 是 {@code id DESC}，
     * 而「后存的那一版就是当前生效的」是本表的不变量。
     * 不写这一句的话取到的是列表里第一条命中的，而那取决于 SQL 的排序 ——
     * 换一个执行计划就换一次 R34 的判据。
     */
    private QlzgCalculationDO marketComparisonOf(List<QlzgCalculationDO> backing) {
        String code = QlzgValuationMethodEnum.MARKET_COMPARISON.getCode();
        QlzgCalculationDO found = null;
        for (QlzgCalculationDO calculation : backing) {
            if (!code.equals(calculation.getMethodCode())
                    || !QlzgCalculationStatusEnum.SUCCESS.getStatus().equals(calculation.getStatus())) {
                continue;
            }
            if (found == null || calculation.getId() > found.getId()) {
                found = calculation;
            }
        }
        return found;
    }

    /** 连乘积与缺步数，见 {@link #adjustmentChainFacts} */
    private record AdjustmentChainFacts(int incompleteSteps, BigDecimal product) {
    }

    /**
     * R34 的两个输入：修正链<b>缺几步</b>、系数<b>连乘积</b>是多少
     *
     * <p>🔴 读 {@code input_snapshot.params} 而<b>不是</b> {@code output_snapshot.steps} ——
     * 词表里原先那句「output_snapshot 的 steps 数组里缺系数值或缺依据的步数」是<b>错的</b>：
     * 那批步骤只有 {@code step_order / code / label / formula_text / output} 五个键
     * （{@code QlzgCalcEngineServiceImpl#appendSteps} 逐字可查），
     * 系数与依据压根不在里面，照那句写会得到一个恒为 0 的计数，
     * 于是 R34 的前半恒绿。已随本次一并改正词表。
     *
     * <p>🔴 键清单与<b>顺序</b>都取自 {@link MarketComparisonMethod#chainParamKeys()}，
     * 也就是测算引擎自己那一份 {@code CHAIN}：两边同源，
     * 于是「引擎实际施加了什么」与「R34 判的是什么」不可能漂开。
     * 自己写一份五键清单的话，引擎加第六步的那天 R34 会<b>静默地</b>少判一步。
     *
     * <p>🔴 连乘积用 {@code apply(BigDecimal.ONE, steps).product()} 重算，
     * 基数取 1 而不是某条案例的单价：{@code product()} 是<b>纯系数</b>的量
     * （{@code AdjustmentChain.ChainResult} 的注释专门交代了它为什么不等于
     * {@code finalValue / baseValue}），基数是 1 时两者恰好相等，
     * 而这样写不必去挑「用哪一条案例的单价」—— 挑哪一条都是又一个判据。
     *
     * <p>⚠️ 有系数为 {@code null} 时<b>跳过</b> {@code apply}：链会抛。
     * 此时连乘积记 {@code BigDecimal.ONE}（= 什么都没修正），
     * 而 {@code incompleteSteps > 0} 已经让 R34 的前半判红了 ——
     * 后半那个区间判定本来就没有意义，给它一个落在 [0.6, 1.6] 里的值
     * 是为了让 {@code hit_detail} 读作「缺了 2 步」而不是「缺了 2 步，且乘积 1 越界」。
     *
     * <p>🔴 没有市场比较法测算时返回 {@code (0, ONE)}：R34 的 expr 是
     * 「不缺步 且 乘积在区间内」，没用比较法的报告<b>应当</b>通过这一条 ——
     * 而 {@code usesMarketComparison} 为假时 R48 也会放过案例数那一半。
     */
    private AdjustmentChainFacts adjustmentChainFacts(QlzgCalculationDO marketComparison) {
        if (marketComparison == null || marketComparison.getInputSnapshot() == null) {
            return new AdjustmentChainFacts(0, BigDecimal.ONE);
        }
        Map<?, ?> params = asMap(marketComparison.getInputSnapshot().get(IN_KEY_PARAMS));
        List<String> keys = MarketComparisonMethod.chainParamKeys();
        List<AdjustmentChain.ChainStep> steps = new ArrayList<>(keys.size());
        int incomplete = 0;
        boolean coefficientMissing = false;
        int order = 1;
        for (String key : keys) {
            Map<?, ?> one = asMap(params.get(key));
            BigDecimal coefficient = decimalOf(one.get("value_num"));
            String basis = textOf(one.get("basis"));
            if (coefficient == null || !StringUtils.hasText(basis)) {
                incomplete++;
            }
            if (coefficient == null) {
                coefficientMissing = true;
            }
            steps.add(new AdjustmentChain.ChainStep(order++, key,
                    MarketComparisonMethod.chainLabelOf(key), coefficient, basis));
        }
        if (coefficientMissing) {
            return new AdjustmentChainFacts(incomplete, BigDecimal.ONE);
        }
        return new AdjustmentChainFacts(incomplete,
                realEstateAdjustmentChain.apply(BigDecimal.ONE, steps).product());
    }

    // ==================== cases.* ====================

    private List<QlzgCaseMatchDO> selectedMatchesOf(QlzgCalculationDO marketComparison) {
        if (marketComparison == null) {
            return Collections.emptyList();
        }
        List<QlzgCaseMatchDO> out = new ArrayList<>();
        for (QlzgCaseMatchDO match : caseMatchMapper.selectListByCalculationId(
                marketComparison.getId(), marketComparison.getSubjectId())) {
            if (QlzgCaseMatchDO.SELECTED_YES.equals(match.getSelected())) {
                out.add(match);
            }
        }
        return out;
    }

    /**
     * 🔴 少一行就<b>抛</b>，不按 {@code selectVisibleByIds} 那句「少一个 id 就少一行」的展示契约办
     *
     * <p>那个契约是给召回面板拼展示字段用的，而这里是 R47 的<b>判定输入</b>：
     * 少回来的那一条恰好是手动录入的话，{@code manualSelectedCount} 会少 1，
     * 于是「S11 里披露了 2 条、实际选了 3 条手动案例」判成通过 ——
     * 而 R47 存在的理由就是不让这件事发生。
     *
     * <p>⚠️ 实际上到不了这里：删案例前有 {@code QlzgCaseMatchMapper#countByCaseId}
     * 这道引用检查，被终选引用过的案例删不掉。所以抛出来的一定是事故
     * （案例被物理删了、或跨租户搬走了），而事故要响。
     */
    private Map<Long, QlzgCaseDO> caseRowsOf(List<QlzgCaseMatchDO> selectedMatches) {
        Set<Long> ids = new LinkedHashSet<>();
        for (QlzgCaseMatchDO match : selectedMatches) {
            if (match.getCaseId() != null) {
                ids.add(match.getCaseId());
            }
        }
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, QlzgCaseDO> rows = new LinkedHashMap<>(ids.size() * 2);
        for (QlzgCaseDO row : caseMapper.selectVisibleByIds(
                TenantContextHolder.getRequiredTenantId(), ids)) {
            rows.put(row.getId(), row);
        }
        if (rows.size() != ids.size()) {
            List<Long> missing = new ArrayList<>(ids);
            missing.removeAll(rows.keySet());
            throw new IllegalStateException("已终选的案例行取不回来（id=" + missing
                    + "）：R47 / R32 / R48 的判定输入不完整，本次复核无法进行");
        }
        return rows;
    }

    private void putCases(Map<String, Object> env, List<QlzgCaseMatchDO> selectedMatches,
                          Map<Long, QlzgCaseDO> caseRows, LocalDate baseDate,
                          Map<String, Object> attrs, Long reportId) {
        String root = QlzgReviewFactRoots.CASES_ROOT;
        String subjectDistrict = QlzgCaseRecallFacts.ofSubject(attrs)
                .text(QlzgCaseRecallFacts.DISTRICT_CODE);
        int manualSelectedCount = 0;
        int districtMismatchCount = 0;
        int maxDealDateDiffDays = 0;
        for (QlzgCaseMatchDO match : selectedMatches) {
            QlzgCaseDO row = caseRows.get(match.getCaseId());
            if (row == null) {
                continue;
            }
            // 🔴 两侧都过 QlzgCaseRecallFacts：案例侧的列叫 purpose / location，
            //    事实键叫 usage / geo_location，而辖区两侧同名。
            //    直接读列的话「用途」那一项恒读到 null —— 见那个类的类注释
            QlzgCaseRecallFacts facts = QlzgCaseRecallFacts.ofCase(row);
            if (QlzgCaseSourceTypeEnum.MANUAL.getType().equals(row.getSourceType())) {
                manualSelectedCount++;
            }
            String caseDistrict = facts.text(QlzgCaseRecallFacts.DISTRICT_CODE);
            // 🔴 只比【两侧都有值】的：标的没填辖区时判「不一致」会让
            //    cases.districtMismatchCount 对每一份报告都非 0，
            //    而那一条缺的是【标的属性】，不是案例选错了 ——
            //    修复动作不同，混在一个计数里的话评估师会去换案例
            if (subjectDistrict != null && caseDistrict != null
                    && !subjectDistrict.equals(caseDistrict)) {
                districtMismatchCount++;
            }
            LocalDate dealDate = facts.date(QlzgCaseRecallFacts.TRANSACTION_DATE);
            if (baseDate != null && dealDate != null) {
                maxDealDateDiffDays = Math.max(maxDealDateDiffDays,
                        (int) Math.abs(ChronoUnit.DAYS.between(baseDate, dealDate)));
            }
        }
        // 🔴 selectedCount 数【匹配行】，与 QlzgCaseMatchMapper#countSelected 同一个判据。
        //    刻意不用那个方法：这里已经手里有行了，再发一条 COUNT 是第二次查同一批数据，
        //    而两次查询之间隔着的写入会让 R48 判的条数与 R47 判的条数不是同一批
        env.put(root + ".selectedCount", selectedMatches.size());
        env.put(root + ".manualSelectedCount", manualSelectedCount);
        env.put(root + ".maxDealDateDiffDays", maxDealDateDiffDays);
        env.put(root + ".districtMismatchCount", districtMismatchCount);
        env.put(root + ".selectedUntraceableCount",
                untraceableSelectedCount(caseRows.keySet(), reportId));
    }

    /**
     * R31 的计数：<b>去重后</b>的终选案例里，这份报告上追不下去的有几条
     *
     * <p>🔴 数的是<b>案例</b>不是<b>匹配行</b>，与隔壁 {@code selectedCount} 刻意不同口径
     * （那一个数匹配行，与 {@code QlzgCaseMatchMapper#countSelected} 对齐）
     * —— R31 问的是「每一条<b>选用案例</b>可追溯」，同一条案例被两次测算终选
     * 只需要一行溯源就能追下去，按匹配行数会把 1 报成 2，
     * 而评估师照着「还有 2 条」去找只会找到 1 条
     *
     * <p>🔴 用 {@code caseRows.keySet()} 而不是重新收一遍 id 去重，
     * 理由与 {@code selectedCount} 那条注释同源
     */
    private int untraceableSelectedCount(Collection<Long> caseIds, Long reportId) {
        if (caseIds.isEmpty()) {
            return 0;
        }
        return caseIds.size() - provenanceService.getTraceableCaseIds(caseIds, reportId).size();
    }

    // ==================== materials.* ====================

    private void putMaterials(Map<String, Object> env, QlzgProjectDO project,
                              Map<String, Map<String, String>> renderedByEnvCode) {
        String root = QlzgReviewFactRoots.MATERIALS_ROOT;
        // 🔴 这四步与 QlzgMaterialServiceImpl#getMissingItems 逐字同一条装配，
        //    缺件面板上显示的那份清单与 R17 判的必须是同一份。
        //    自己另装配一次的话，两处只在【某个标的的 attrs 为 null】这类边界上分岔，
        //    而那种项目恰好是最容易被判错的
        List<QlzgMaterialChecklistItem> checklist =
                categoryService.getMaterialChecklist(project.getCategoryCode());
        List<Map<String, Object>> subjectAttrs = new ArrayList<>();
        for (QlzgSubjectDO subject : qlzgSubjectMapper.selectListByProjectId(project.getId())) {
            if (subject.getAttrs() != null) {
                subjectAttrs.add(subject.getAttrs());
            }
        }
        Map<String, Long> presentCounts = materialMapper.selectChecklistItemCountMap(project.getId());
        QlzgChecklistEvaluator.Evaluation evaluation = checklistEvaluator.evaluate(checklist,
                Boolean.TRUE.equals(project.getIsStatutory()), subjectAttrs, presentCounts);

        StringBuilder disclosure = new StringBuilder();
        for (String code : DISCLOSURE_SECTION_CODES) {
            String text = QlzgSectionFactExtractor.joinText(
                    renderedByEnvCode.get(QlzgRuleFactKeys.envCodeOf(code)));
            if (!text.isEmpty()) {
                if (!disclosure.isEmpty()) {
                    disclosure.append('\n');
                }
                disclosure.append(text);
            }
        }
        String disclosureText = disclosure.toString();

        int undisclosed = 0;
        List<String> codes = new ArrayList<>();
        for (QlzgChecklistEvaluator.MissingItem item : evaluation.getMissingItems()) {
            if (!disclosed(disclosureText, item)) {
                undisclosed++;
                codes.add(item.getItemCode());
            }
        }
        env.put(root + ".missingUndisclosedCount", undisclosed);
        env.put(root + ".missingUndisclosedCodes", String.join("、", codes));
    }

    /**
     * 一条缺件算不算<b>已经披露</b>：S09 / S12 的正文里点了它的项码或名字
     *
     * <p>🔴 判据是「点了名」而不是「有一段像样的披露文字」：
     * 后者要么靠关键词猜（{@link QlzgSectionFactExtractor} 的类注释里点名不做的那一类），
     * 要么要求正文里出现平台生成的固定句式 —— 而那句话式里有评估师自己写的部分，
     * 逐字比会恒不中。
     *
     * <p>⚠️ 名字比项码更容易命中，也更容易<b>误</b>命中
     * （一项叫「其他资料」时几乎任何一句都含它）。这是刻意接受的：
     * R17 的处置是「强制披露」，而误判成已披露的代价是少一句提示，
     * 误判成未披露的代价是一条<b>评估师改不掉</b>的 BLOCK
     * （他明明写了，系统说没写）—— 后者会让他学会直接豁免整条规则。
     */
    private static boolean disclosed(String disclosureText, QlzgChecklistEvaluator.MissingItem item) {
        if (!StringUtils.hasText(disclosureText)) {
            return false;
        }
        if (StringUtils.hasText(item.getItemCode()) && disclosureText.contains(item.getItemCode())) {
            return true;
        }
        return StringUtils.hasText(item.getName()) && disclosureText.contains(item.getName());
    }

    // ==================== params.* ====================

    private void putParams(Map<String, Object> env, List<QlzgCalculationDO> backing) {
        String root = QlzgReviewFactRoots.PARAMS_ROOT;
        List<QlzgParamSnapshotDO> snapshots = new ArrayList<>();
        for (QlzgCalculationDO calculation : backing) {
            snapshots.addAll(paramSnapshotMapper.selectListByCalculationId(calculation.getId()));
        }
        int noSourceTypeCount = 0;
        int changedWithoutReasonCount = 0;
        boolean allExpertGuide = !snapshots.isEmpty();
        for (QlzgParamSnapshotDO snapshot : snapshots) {
            if (!StringUtils.hasText(snapshot.getSourceType())) {
                noSourceTypeCount++;
            }
            if (!QlzgParamSourceTypeEnum.EXPERT_GUIDE.getType().equals(snapshot.getSourceType())) {
                allExpertGuide = false;
            }
            // 🔴 不按 param_key 过滤：词表给这一条的定义就是
            //    「change_reason 为空而值被改过的条数」，不是「折现率被改过」。
            //    名字里的 discountRate 是 R35 那条规则的<b>动机</b>
            //    （折现率是实务里最常被悄悄改的一个），不是它的<b>范围</b>；
            //    按名字收窄的话，改资本化率不写理由就查不出来了，
            //    而 R35 的 description 里写的是「关键参数」
            if (snapshot.getChangeCount() != null && snapshot.getChangeCount() > 0
                    && !StringUtils.hasText(snapshot.getChangeReason())) {
                changedWithoutReasonCount++;
            }
        }
        env.put(root + ".noSourceTypeCount", noSourceTypeCount);
        env.put(root + ".allKeyParamsExpertGuide", allExpertGuide);
        env.put(root + ".discountRateChangedWithoutReasonCount", changedWithoutReasonCount);
    }

    // ==================== 自检 ====================

    /**
     * 🔴 词表里每一个 {@code available = true} 的事实都必须供得上
     *
     * <p>这是一道<b>编程错误</b>检查，与 {@code QlzgRuleFactKeys} 静态块里那两道
     * （事实名重复声明、章节码映射不是双射）同一类：它不可能静默通过。
     * 它替代的正是「给漏掉的事实填中性值」—— 填中性值会毁掉纪律 (a)，
     * 把「loader 少写了一个键」从一次响的失败变成一条恒绿或恒红的规则。
     *
     * <p>🔴 入参是 {@link QlzgRuleFacts}（比对时取它的 {@link QlzgRuleFacts#suppliedKeys()}），
     * <b>刻意不是</b> {@code Map<String, Object>}：那 2 个依赖规则自己 {@code expr_params} 的事实
     * （R08 的 {@code calc.determinationReasonBanOnly} 与 R22 的
     * {@code sections.S02.containsCompoundPurpose}）按设计<b>不在</b>基础 env 里，
     * 只在 {@code envFor} 按需算，而 {@code suppliedKeys()} 的定义正是「基础 env ∪ 那 2 个」。
     * 收一个 Map 的话，把 {@code env} 传进来是一个<b>能编译</b>的错误，
     * 后果是每一次复核都在装载那一刻失败、「生效的那一批规则一条都没判」、
     * 定稿被 {@code REVIEW_RUN_INCOMPLETE} 恒拦 —— 一份报告也定不了稿，
     * 而它响在用户点定稿那一刻，不是响在改这行代码的人手上。
     * 这一处已经栽过一次（2026-11-03 端到端走查），所以把错的调用形状改成编译不过。
     *
     * <p>🔴 减掉 {@link #CONDITIONAL_FACTS} 那五个，理由写在它自己的注释上。
     *
     * <p>⚠️ 只查「该有的键在不在」，<b>不</b>查值的类型：类型错了一样会被 aviator 抓住
     * （BigDecimal 与 String 比较会抛），而那道报错带着规则码，比这里更好定位。
     */
    private void selfCheck(QlzgRuleFacts facts) {
        Set<String> suppliedKeys = facts.suppliedKeys();
        List<String> missing = new ArrayList<>();
        for (QlzgRuleFactKeys.Fact fact : QlzgRuleFactKeys.all()) {
            if (!fact.available() || CONDITIONAL_FACTS.contains(fact.key())) {
                continue;
            }
            if (!suppliedKeys.contains(fact.key())) {
                missing.add(fact.key());
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("复核事实装载器少供了 " + missing.size() + " 个事实："
                    + missing + "。不填中性值是刻意的（见 QlzgRuleFactLoader 类注释「纪律 (a)」）");
        }
    }

    // ==================== 小工具 ====================

    /**
     * 偏差率的展示形状：{@code 0.0340} → {@code 3.40%}
     *
     * <p>🔴 必须在装载器里格式化，不能让模板直接印 {@code ${calc.deviationRate}}：
     * 那一列是 {@code decimal(8,6)}，而 R09 的 expr 拿它去和 {@code p.threshold} 比，
     * 运算过程会带出 {@code 0.34000000000000002} 这种尾巴 ——
     * 印在命中说明里，评估师读到的是一个不像人写的数，
     * 而他的第一反应是「系统算错了」，不是「偏差 34%」。
     * 词表里 {@code deviationRateText} 与 {@code deviationRate} 并存就是为了这件事：
     * 前者给人看，后者给 expr 算。
     *
     * @return {@code null} 时返回 {@code "—"}，不返回空串：
     *         空串在命中说明里读作「这句话漏了个字」，而破折号读作「这一项没有」
     */
    private static String formatPercent(BigDecimal rate) {
        if (rate == null) {
            return "—";
        }
        return rate.multiply(ONE_HUNDRED).setScale(PERCENT_SCALE, RoundingMode.HALF_UP)
                .toPlainString() + "%";
    }

    /**
     * 日期的展示形状：走 {@link QlzgReportValueFormatter#formatDate}，即 {@code 2026年03月15日}
     *
     * <p>🔴 不自己拼一个 {@code yyyy-MM-dd}：R12 的 message_template 把
     * {@code ${report.baseDate}} 印在命中说明里，而评估师手边那份报告正文印的是中文日期。
     * 两边形状不同的话，他读到的是「同一天有两个写法」，
     * 于是要先去核这两个是不是同一天，才轮得上核 R12 说的那件事。
     *
     * <p>🔴 {@code null} 返回<b>空串</b>，与上面 {@link #formatPercent} 返回 {@code "—"} 相反，
     * 这个不一致是刻意的、别去对齐：{@code report_date} 可空且<b>没有任何地方校验它</b>，
     * 缺报告日时 R12 的整句读作「评估基准日 2026年03月15日 与报告日  的关系不成立」——
     * 那个空位<b>就是</b>原因本身，写一个破折号反而把「这一格没填」变成「这一项不适用」。
     * 偏差率那边没有这个位置：它是判定用到的<b>数</b>，缺了要说「没有这个数」。
     */
    private static String dateText(LocalDate date) {
        String text = QlzgReportValueFormatter.formatDate(date);
        return text == null ? "" : text;
    }

    private static String nullToEmpty(String text) {
        return text == null ? "" : text;
    }

    private static Integer zeroIfNull(Integer value) {
        return value == null ? 0 : value;
    }

    private static Long zeroIfNull(Long value) {
        return value == null ? 0L : value;
    }

    private static String textOf(Object raw) {
        return raw == null ? null : raw.toString();
    }

    /**
     * 从 JSON 列读回来的任意形状取一个 {@code BigDecimal}
     *
     * <p>🔴 走 {@code new BigDecimal(number.toString())} 而不是 {@code doubleValue()}：
     * 快照里的 {@code value_num} 从 MySQL 的 {@code json} 列反序列化回来可能是 {@code Double}，
     * 而 {@code 1.05} 的 double 形式是 {@code 1.0500000000000000444089209850062616169452667236328125} ——
     * 五步连乘之后 R34 的区间判定会在<b>边界上</b>翻，
     * 而 [0.6, 1.6] 这种阈值恰好是评估师会去凑的数
     */
    private static BigDecimal decimalOf(Object raw) {
        if (raw instanceof BigDecimal decimal) {
            return decimal;
        }
        if (raw instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (raw instanceof String text && StringUtils.hasText(text)) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Map<?, ?> asMap(Object raw) {
        return raw instanceof Map<?, ?> map ? map : Collections.emptyMap();
    }

}
