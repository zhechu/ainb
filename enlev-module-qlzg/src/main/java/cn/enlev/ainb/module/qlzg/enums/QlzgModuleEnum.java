package cn.enlev.ainb.module.qlzg.enums;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 启凌智估的<b>模块</b>清单 —— §2.6.2 那张表的代码形态
 *
 * <h3>🔴 模块是枚举，形态<b>不是</b></h3>
 * §2.6.1 的原话：「<b>形态不是枚举，是模块集合。</b>{@code STANDARD} / {@code REPORT_ONLY} /
 * {@code REPORT_SIGN} / {@code FULL} 只是四份<b>预设</b>（写在 {@code QlzgModulePresets} 常量里），
 * 代码里真正判定的是「某个模块在不在集合里」」。
 * 所以本枚举列的是<b>模块</b>（一个封闭集合：加一个模块等于加一个迭代，本来就要发版），
 * 而<b>形态</b>是模块的任意子集，客户可以要 {@code core, ai, template, case}
 * 这种预设之外的组合而不需要我们发版 —— 那一份灵活性正是本枚举<b>不</b>去枚举形态换来的。
 *
 * <h3>🔴 {@link #tables} 是「精简 schema」的唯一依据，不是注释</h3>
 * D17 ③ 要求「关掉的模块<b>不在数据库里留半张表</b>（要么全建要么全不建）」。
 * 部署脚本按形态取「该形态下所有模块的 {@code tables} 并集」来决定建哪些表，
 * 所以这里的归组<b>直接决定客户现场有没有那张表</b>。
 *
 * <p>🔴 漏归组的后果不是报错，是<b>现场报「表不存在」</b>：
 * {@code ModuleAssemblyDisciplineTest}（测试 #31 ①）扫两处取并集 ——
 * 所有 {@code @TableName("qlzg_*")} 的 DO <b>与</b> {@code sql/mysql/update/*.sql} 里的
 * {@code CREATE TABLE}，断言每张表被<b>恰好一个</b>模块认领。
 * ⚠️ §19.3 #31 的原文只写了「扫 DO」，而它自己举的反例（「I14 加了一张
 * {@code qlzg_financial_statement} 却忘了归组」）<b>恰恰是一张还没有 DO 的表</b> ——
 * 只扫 DO 的守卫抓不住它举的那个例子。所以这里扫两处。
 *
 * <h3>🔴 两处反直觉的归组，改了就等于验收失败</h3>
 * <ol>
 *   <li>{@code qlzg_review_waiver} 归 {@link #CORE} <b>不归</b> {@link #REVIEW}。
 *       §2.6.2 的原话：「这张表记的是『为什么没跑复核』，<b>它必须在复核模块不存在时也活着</b>」。
 *       {@code REPORT_ONLY} 下 {@code review} 整个不装配，表跟着走就建不出来，
 *       留痕无处可写，D17 ② 直接失败。
 *       ⚠️ 同一条理由也适用于<b>写这张表的 Service</b>：
 *       {@code QlzgReviewWaiverService} 虽然物理上在 {@code service/review} 包里，
 *       但它<b>不挂</b>{@code @QlzgModuleGate}（它的接口注释第一条就钉着这件事）。</li>
 *   <li>{@code qlzg_review} 也归 {@link #CORE}。这一条是 V5 没写、但被
 *       {@code REPORT_SIGN} 预设逼出来的：§2.6.2 说 {@code workflow} 拥有
 *       「{@code qlzg_review} 的 {@code l1_*}/{@code l2_*}/{@code l3_*} 回写」，
 *       而 {@code REPORT_SIGN} = {@code core, ai, template, workflow, sign} <b>不含 review</b>。
 *       表若跟着 {@code review} 走，{@code REPORT_SIGN} 就建不出这张表、人审结果无处回写；
 *       若跟着 {@code workflow} 走，{@code STANDARD}（有 review 无 workflow）同样建不出来。
 *       🔴 两个预设各缺一半 —— 唯一能同时满足的归属是「两边都在的模块」，也就是 {@code core}。
 *       语义上也站得住：这张表是「谁审过 / 谁豁免过」的<b>共同台账</b>，
 *       机器复核写它的 {@code passed}，人审写它的 {@code l1_*}，与第 1 条同一个道理。</li>
 * </ol>
 *
 * <h3>🔴 模块之间有两条<b>硬</b>依赖，见 {@link #dependencies()}</h3>
 * 它们不是设计品味，是<b>已经写下的注入边</b>：{@code calc} 的
 * {@code QlzgCalculationServiceImpl} 硬注入 {@code QlzgCaseRecallService}（{@code case}），
 * {@code review} 的 {@code QlzgRuleFactLoader} 硬注入 {@code AdjustmentChain}（{@code calc}）
 * 并且注入四张测算 / 案例侧的 Mapper。
 * 于是「要复核但不要测算」这个组合<b>起不来</b>，而在装配层拦住它比让它
 * 在半路上炸要好：报错发生在启动那一刻，说的是配置，不是 {@code NoSuchBeanDefinitionException}。
 *
 * <h3>🔴 {@link #METERING} 不在本枚举里，这是刻意的</h3>
 * §2.6.6：「{@code metering} <b>不出现在 {@code enlev.qlzg.modules} 的可选值里</b>——
 * 它没有开关」，三张计量表由 {@code qlzg-01-platform-metering.sql} 建，
 * <b>所有形态都跑这一份脚本</b>。把它做成一个恒真的枚举项，
 * 下一个人就会给它加上「可关」，而计量是按量卖钱的收入前提（D17 ④）。
 *
 * @author 走进新时代
 */
public enum QlzgModuleEnum {

    /**
     * 立项·资料·参数·溯源·留痕 —— 🔴 <b>不可关</b>
     *
     * <p>§2.6.4 底线 1：溯源（八类 {@code qlzg_provenance}）不可关，
     * 「关掉溯源的『AI 报告生成器』就是一台不可举证的编造机器，这个功能我们不做」。
     *
     * <p>🔴 {@code qlzg_case_adjustment}（因素级修正明细）归这里，<b>不</b>归 {@link #CASE}，
     * 尽管它的 DO / Mapper / Service / Controller 全在 {@code caseinfo} 包里。
     * 判据与 {@code qlzg_param_snapshot} 那条<b>同源</b>（见 {@link #CALC} 的注释）：
     * 碰它的 Bean 有两个，其中一个是 {@code service/param/QlzgParamSnapshotServiceImpl}
     * —— core 的包、<b>不挂门控</b>，冻结时既<b>读</b>它聚合逐案系数、
     * 又<b>写</b>它的 {@code frozen_at} 上锁，而那两句就在<b>同一个方法</b>里。
     * 表若跟着 {@code case} 走，就是「Bean 在、表不在」，炸点是<b>第一次写快照</b>
     * —— 半张表状态里最难认的一种。
     * ⚠️ 反过来的形状（表在、录入侧的 Bean 不在）是<b>良性</b>的：
     * {@code case} 关掉时这张表空着没人写，与 {@link #SIGN} / {@link #ARCHIVE}
     * 在 MVP 期「只有表、没有 Bean」同形。
     * 于是分工是：<b>表</b>跟着不可关的 CORE 走，<b>录入页那两个 Bean</b> 挂
     * {@code @QlzgModuleGate(CASE)}（没有案例库就没有可比案例可修正，页面不该存在）。
     */
    CORE("core", "核心（立项·资料·参数·溯源·留痕）", false, "I0",
            "qlzg_project", "qlzg_subject", "qlzg_subject_index",
            "qlzg_client", "qlzg_org", "qlzg_org_appraiser", "qlzg_category",
            "qlzg_material", "qlzg_material_field",
            "qlzg_param", "qlzg_param_snapshot", "qlzg_case_adjustment", "qlzg_task",
            "qlzg_provenance", "qlzg_review", "qlzg_review_waiver",
            "qlzg_field_def", "qlzg_progress_stage",
            "qlzg_report", "qlzg_report_field", "qlzg_report_section",
            "qlzg_report_version", "qlzg_report_share",
            "qlzg_standard", "qlzg_standard_clause", "qlzg_regulatory_gate",
            "qlzg_feedback"),

    /**
     * AI 成文九步管线（I9）—— 🔴 <b>一张表都没有</b>
     *
     * <p>关掉之后「报告只能靠模板 + 手填字段生成」，那就是 §11.6 的 <b>M0</b>，
     * 而 M0 是 MVP 已经交付并且测过的形态（{@code WorkModeM0IT}）。
     * ⚠️ 所以 {@code ai} 关掉<b>不会</b>让成文断掉，只会让它退回 M0 ——
     * 这也是为什么 {@code qlzg_report*} 四张表归 {@link #CORE} 而不归 {@code ai}：
     * M0 形态下 {@code ai} 不装配，报告表却必须还在。
     */
    AI("ai", "AI 成文", true, "I9"),

    /**
     * 模板与话术 —— 🔴 <b>不可关</b>：「没有模板就没有报告」
     *
     * <p>{@code qlzg_phrase}（话术库）归这里而不归 {@link #CORE}：
     * 话术是成文的原料，与模板同生共死；而 {@code qlzg_phrase.clause_ref}
     * 指向 {@code qlzg_standard_clause}（{@link #CORE}），
     * 反过来放（准则跟话术走）会让 {@code REPORT_ONLY} 之外的形态引用不到准则。
     */
    TEMPLATE("template", "模板与话术", false, "I2",
            "qlzg_template", "qlzg_template_version", "qlzg_phrase"),

    /**
     * 测算：六算子 + {@code ValuationMethod} + 计算成果表
     *
     * <p>关掉之后「测算由客户在自己系统里做，结果当参数传进来」。
     *
     * <p>🔴 {@code qlzg_param_snapshot} <b>不</b>归这里，归 {@link #CORE}：
     * 写它的是 {@code service/param/QlzgParamSnapshotServiceImpl}（core 的包，不挂门控），
     * 表若跟着 {@code calc} 走，就会出现「Bean 在、表不在」——
     * 那是 D17 ③ 要防的半张表状态里最难认的一种，因为它只在<b>第一次写快照</b>时才炸。
     * 归组的判据不只是语义，还有「<b>写它的 Bean 属哪个模块</b>」。
     *
     * <p>{@code qlzg_discount_rate} / {@code qlzg_forecast} / {@code qlzg_financial_*} /
     * {@code qlzg_account_mapping} 归这里：它们全是 I14–I18 给折现率六参数与
     * 企业价值测算准备的输入，没有测算就没有人写它们。
     */
    CALC("calc", "测算", true, "I4",
            "qlzg_calculation", "qlzg_calc_result",
            "qlzg_discount_rate", "qlzg_forecast",
            "qlzg_financial_statement", "qlzg_financial_item", "qlzg_account_mapping"),

    /**
     * 案例库与可比召回
     *
     * <p>关掉之后「无可比案例召回，R48 随之无意义」。
     * {@code qlzg_comparable_company} 归这里：§2.4 第 7 条把它与 {@code qlzg_case}
     * 定为<b>同构</b>（都支持 {@code tenant_id} 可空、都有确定性打分列、
     * 都由同一个 {@code ComparableSelector} 的两个实现驱动），同构的两张表不同组，
     * I15 就要单独解释一次为什么。
     *
     * <p>🔴 {@code qlzg_case_adjustment}（因素级修正明细）<b>刻意不在</b>这张清单里，
     * 尽管它记的是「某个案例的某个因素比标的差多少」—— 别当漏项补上，理由见 {@link #CORE}。
     * 关掉 {@code case} 之后要退化的是<b>录入页</b>（那两个 Bean 挂着本模块的门控），
     * 不是<b>表</b>：冻结时读它聚合、写它上锁的 {@code QlzgParamSnapshotServiceImpl} 属 CORE。
     */
    CASE("case", "案例库", true, "I3",
            "qlzg_case", "qlzg_case_match", "qlzg_case_source", "qlzg_comparable_company"),

    /**
     * 🔴 <b>机器复核</b>（规则引擎 + 闸 C 三档），<b>不含人审</b>
     *
     * <p>§2.6.2 把 {@code review} 与 {@code workflow} 的边界钉死：
     * 「{@code review} = 机器复核，{@code workflow} = 人审」。
     * 这个区分决定了 MVP 里<b>有</b>闸 C（{@code review} 在 MVP）、
     * 但报告<b>走不到</b> {@code REVIEW_L3_PASSED}（{@code workflow} 不在）。
     */
    REVIEW("review", "机器复核", true, "I5",
            "qlzg_review_run", "qlzg_review_rule", "qlzg_org_review_config"),

    /**
     * BPM 三级人审 + {@code chain_hash} 链式哈希固化 —— 🔴 <b>一张表都没有</b>
     *
     * <p>它写的是 {@link #CORE} 的 {@code qlzg_review} 上的 {@code l1_*}/{@code l2_*}/{@code l3_*}
     * 三组列，以及 {@code qlzg_project}/{@code qlzg_report} 上的三个状态。
     * 三轮要求 6 把它移出 MVP（I30）。
     */
    WORKFLOW("workflow", "三级人审", true, "I30"),

    /**
     * 签章（闸 D）+ 图片签章鉴权代理 —— I30
     *
     * <p>🔴 MVP 里<b>不存在</b> {@code SignProvider} 这个类型（D14 ②，
     * 由 {@code QlzgLocalBridgeContractTest} 扫全仓源码钉住），
     * 所以本模块在 MVP 期只有表、没有 Bean。
     */
    SIGN("sign", "签章", true, "I30", "qlzg_sign"),

    /**
     * 归档：30 年保留期 + {@code file_manifest} 逐项 sha256 + 年度完整性校验 —— I31
     *
     * <p>🔴 关掉它意味着「客户自己承担第 29 条的档案义务」，
     * §2.6.4 底线 4 要求这件事<b>写进合同</b>并在最后一次下载时弹一次提示。
     *
     * <p>⚠️ 但 <b>G-09（档案保留期挡住删除）留在 MVP，且属 {@link #CORE}</b>：
     * {@code QlzgFileRetentionChecker} 物理上在 {@code service/archive} 包里，
     * 却<b>不挂</b>{@code @QlzgModuleGate} —— 它守的是 {@code qlzg_report} 与
     * {@code qlzg_material}（§15.2 I6 行原话），归档模块不装配时它照样要拦住删除。
     */
    ARCHIVE("archive", "归档", true, "I31", "qlzg_archive"),

    /**
     * 项目进度（I32）—— 🔴 <b>一张表都没有</b>
     *
     * <p>§2.6.2：进度是 {@code qlzg_progress_stage}（{@link #CORE}）的<b>只读投影</b>，
     * 不是可写状态，所以「关掉它 → 项目列表少一列、详情页少一块，<b>业务表不受影响</b>」。
     */
    PROGRESS("progress", "项目进度", true, "I32");

    /**
     * 模块码 —— {@code enlev.qlzg.modules} 里写的那个字符串
     *
     * <p>🔴 与枚举常量名<b>刻意不同</b>（小写 vs 大写）：配置是给人读的，
     * 用 {@code core,ai,template} 而不是 {@code CORE,AI,TEMPLATE}。
     * 而 {@code QlzgModuleCondition} 要同时兼容「反射读到枚举」与
     * 「ASM 扫描期读到常量名字符串」两种取值，所以 {@link #of} 两种都认。
     */
    private final String module;

    /** 中文名，给界面与部署脚本的注释用 */
    private final String name;

    /**
     * 能不能关。{@code false} = 不可关（{@link #CORE} / {@link #TEMPLATE}），
     * 配了也不许不配 —— 少了它启动期就炸，不是静默降级
     */
    private final boolean optional;

    /** 交付迭代，与 §2.6.2 最后一列逐字对应 */
    private final String deliveredIn;

    /** 本模块拥有的表（§2.6.2「拥有什么」那一列的穷尽版） */
    private final Set<String> tables;

    QlzgModuleEnum(String module, String name, boolean optional, String deliveredIn, String... tables) {
        this.module = module;
        this.name = name;
        this.optional = optional;
        this.deliveredIn = deliveredIn;
        this.tables = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(tables)));
    }

    public String getModule() {
        return module;
    }

    public String getName() {
        return name;
    }

    public boolean isOptional() {
        return optional;
    }

    public String getDeliveredIn() {
        return deliveredIn;
    }

    public Set<String> getTables() {
        return tables;
    }

    /**
     * 按模块码或枚举常量名找模块；找不到返回 {@code null}
     *
     * <p>🔴 两种都认，因为取值有两条路：配置文件里是人写的小写码，
     * 而 {@code @QlzgModuleGate} 在 ASM 扫描期被读成枚举<b>常量名</b>。
     * 只认一种的后果是「配置能过、注解起不来」，而那是一条启动期报错，
     * 报的还是一个看着完全正确的注解
     */
    public static QlzgModuleEnum of(String codeOrName) {
        if (codeOrName == null) {
            return null;
        }
        String trimmed = codeOrName.trim();
        for (QlzgModuleEnum item : values()) {
            if (item.module.equalsIgnoreCase(trimmed) || item.name().equalsIgnoreCase(trimmed)) {
                return item;
            }
        }
        return null;
    }

    /** 全部模块码，按声明顺序（给报错信息与部署脚本用） */
    public static List<String> allModules() {
        return Arrays.stream(values()).map(QlzgModuleEnum::getModule).toList();
    }

    /** 不可关的那几个（{@link #CORE} 与 {@link #TEMPLATE}） */
    public static List<QlzgModuleEnum> required() {
        return Arrays.stream(values()).filter(item -> !item.optional).toList();
    }

    /**
     * 模块 → 它<b>必须一起装</b>的那些模块
     *
     * <p>🔴 两条边都是<b>既成事实</b>，不是设计意图，所以别把它当「可以商量」的约束改掉：
     * <ol>
     *   <li>{@link #CALC} → {@link #CASE}：{@code QlzgCalculationServiceImpl} 里
     *       {@code @Resource private QlzgCaseRecallService caseRecallService}（市场比较法的案例召回），
     *       另注入 {@code QlzgCaseMatchMapper} / {@code QlzgCaseMapper} / {@code QlzgCaseSourceMapper}
     *       —— 那三张表也跟着 {@code case} 走。少一个 Bean 直接启动失败。</li>
     *   <li>{@link #REVIEW} → {@link #CALC}：{@code QlzgRuleFactLoader} 里
     *       {@code @Resource private AdjustmentChain realEstateAdjustmentChain}（按<b>名字</b>注入
     *       {@code calc} 门控的那个实现），并注入 {@code QlzgCalcResultMapper} /
     *       {@code QlzgCalculationMapper} / {@code QlzgCaseMatchMapper} / {@code QlzgCaseMapper}
     *       四张非 core 表的 Mapper。
     *       🔴 <b>被否决的替代方案</b>：让事实装载器容忍缺表。那样引用 {@code calc.*} 的规则
     *       只能在「求值失败」与「事实恒为空 → 规则静默通过」之间二选一，
     *       而「一条静默通过的复核规则」比「复核整个不装配」更坏 ——
     *       后者在界面上看得见（没有复核菜单），前者在报告上盖的是「已过机器复核」。</li>
     * </ol>
     *
     * <p>⚠️ 由此推出 {@code REVIEW} 传递地也要 {@code CASE}（{@code REVIEW → CALC → CASE}）。
     * 校验按<b>传递闭包</b>做，所以这里只需声明直接边。
     *
     * <p>🔴 四个预设<b>都不违反</b>这两条：{@code STANDARD} / {@code FULL} 三者都有，
     * {@code REPORT_ONLY} / {@code REPORT_SIGN} 三者都没有；
     * §2.6.1 举的例子 {@code core,ai,template,case} 也合法。
     * 加新的预设时把这张表念一遍再定 —— {@code QlzgModulePresetsTest} 会替四个预设各跑一次校验
     */
    public static Map<QlzgModuleEnum, Set<QlzgModuleEnum>> dependencies() {
        return DEPENDENCIES;
    }

    private static final Map<QlzgModuleEnum, Set<QlzgModuleEnum>> DEPENDENCIES;

    static {
        Map<QlzgModuleEnum, Set<QlzgModuleEnum>> requires = new LinkedHashMap<>();
        requires.put(CALC, Collections.unmodifiableSet(EnumSet.of(CASE)));
        requires.put(REVIEW, Collections.unmodifiableSet(EnumSet.of(CALC)));
        DEPENDENCIES = Collections.unmodifiableMap(requires);
    }

    /**
     * 表名 → 认领它的模块
     *
     * <p>🔴 建这张反向表时<b>顺手</b>校验「一张表被两个模块认领」——
     * {@code Collectors.toMap} 遇到重复键会抛 {@code IllegalStateException}，
     * 但那是在<b>类初始化</b>时抛的，报出来是一句
     * {@code ExceptionInInitializerError}，看不出是哪张表。
     * 所以这里显式逐个 put，把表名与两个模块名都写进消息里
     * （{@code toMap} 的 mergeFunction 只拿到两个<b>值</b>、拿不到键，报不出表名）
     */
    private static final Map<String, QlzgModuleEnum> TABLE_OWNER;

    static {
        Map<String, QlzgModuleEnum> owner = new LinkedHashMap<>();
        for (QlzgModuleEnum item : values()) {
            for (String table : item.tables) {
                QlzgModuleEnum previous = owner.put(table, item);
                if (previous != null) {
                    throw new IllegalStateException("表 " + table + " 同时被 "
                            + previous.module + " 与 " + item.module + " 认领");
                }
            }
        }
        TABLE_OWNER = Collections.unmodifiableMap(owner);
    }

    /**
     * 这张表归哪个模块；{@code null} = 没人认领（测试 #31 ① 会把它报成孤儿表）
     */
    public static QlzgModuleEnum ownerOf(String table) {
        return TABLE_OWNER.get(table);
    }

    /** 全部已被认领的表名 */
    public static Set<String> allTables() {
        return TABLE_OWNER.keySet();
    }

    /**
     * 一组模块拥有的表的并集 —— 部署脚本「该建哪些表」的答案
     *
     * @param modules 模块集合（形态）
     * @return 表名，按本枚举的声明顺序去重
     */
    public static Set<String> tablesOf(Set<QlzgModuleEnum> modules) {
        return modules.stream()
                .map(QlzgModuleEnum::getTables)
                .flatMap(Set::stream)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

}
