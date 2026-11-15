package cn.enlev.ainb.module.qlzg.engine.rule;

import java.util.List;
import java.util.Set;

/**
 * 复核规则 {@code expr} 的<b>事实根</b>词表 —— 脚本 07「处置 2」【命名空间】那一段的 Java 编码
 *
 * <p>规则 {@code expr} 一律写成「对<b>预聚合事实变量</b>的布尔判断」，聚合由 I5 的
 * {@code RuleFactLoader} 用 MyBatis 做完再喂进 aviator 的 env（脚本 07 处置 2）。
 * env 的键用点号分层，第一段就是本类列的这些根。
 *
 * <h3>🔴 这份词表是<b>手写</b>的，不是从脚本 07 生成的</h3>
 * 生成出来再拿去和脚本比是同义反复，恒绿。它的价值恰恰在于两边独立：
 * {@code QlzgSeedRulePinTest} 从磁盘解析 48 条 {@code expr} 得到「实际用到的根」，
 * 与本类<b>双向</b>比对（反向那一路带 {@link #unusedByAnyExpr()} 白名单）。
 *
 * <h3>🔴 为什么它在 {@code src/main} 而不是测试私有常量</h3>
 * {@code ErrorCodeConstants} 的 {@code REVIEW_RULE_FACT_MISSING} 已经定了口径：
 * expr 引用了 loader <b>没声明</b>的名字 → 整次复核运行 FAILED、{@code passed} 置 NULL。
 * 于是 I5 的 loader 少声明一个根的后果<b>不是报错，是每一份报告都复核失败</b>；
 * 而最容易漏的恰恰是用得最少的那几个（{@link #MATERIALS_ROOT} 只有 R17 一条用、
 * {@link #FORECAST_ROOT} 与 {@link #ARCHIVE_ROOT} 各只有一条，而这两条还都是 {@code enabled=0} 的）。
 * I5 的 loader 应当直接 import 本类，而不是再抄一份清单。
 *
 * <h3>⚠️ 16 个根里，只有 4 个的数据现在就存在</h3>
 * 表都在（I0-b 建的），但<b>写它们的 Service 还没到</b>。这不是「先建着」的冗余：
 * {@code rule_code} 的稳定性要求 48 条一次性灌全（脚本 07 处置 5），
 * 而 R13/R14 是 {@code enabled=1} 的，它们的 {@link #SIGNS_ROOT} 要到 I30 才有写入方。
 * 所以 I5 的 loader 必须按处置 2 的纪律 (b) 给这类事实<b>显式填中性值</b>
 * （计数 0、布尔 false、字符串 ''）并写清是「查过了没有」而不是「没查」——
 * 🔴 但纪律 (a) 同时要求：expr 引用了 loader <b>没声明</b>的名字必须炸。
 * (a) 与 (b) 的分界就是「声明过没有」，而本类正是那份「声明过」的清单。
 *
 * @author 走进新时代
 */
public final class QlzgReviewFactRoots {

    private QlzgReviewFactRoots() {
    }

    // ==================== 不是事实，是参数 ====================

    /**
     * {@code p.*} ← 该规则 {@code expr_params} 的键<b>原样平铺</b>。{@code {"maxDays":365}} → {@code p.maxDays}
     *
     * <p>🔴 它与下面 15 个根<b>不是一类东西</b>：那 15 个是 loader 查库算出来的事实，
     * 这一个来自规则行自己那一列。48 条里有 9 条用到它（R06/R08/R09/R12/R32/R33/R34/R46/R48）。
     *
     * <p>🔴 只有「机构可调的专业阈值」才进 {@code expr_params}（脚本 07 处置 3）。
     * 法条写死的数字（R13 的签名 ≥ 2、R12 的四类依据 = 4）<b>直接进 expr</b> ——
     * 做成可配参数的后果是某个机构的技术负责人把 2 改成 1，
     * 于是平台生产出一批违法的报告，而系统全程 200、没有任何告警。
     */
    public static final String EXPR_PARAMS_ROOT = "p";

    // ==================== 数据现在就有的（I1 交付） ====================

    /** {@code project.*} ← {@code qlzg_project}。4 条（R14/R21/R22/R46） */
    public static final String PROJECT_ROOT = "project";

    /**
     * {@code subject.*} ← {@code qlzg_subject.attrs} / {@code qlzg_subject_index} 派生，
     * 以及 {@code qlzg_case_adjustment} 那一张因素表。8 条（R38/R39/R40/R41/R42 + R49/R51/R52）
     *
     * <p>🔴 脚本 43 之前这个根<b>一条也用不上</b>：那 5 条全是 {@code enabled=0} 的
     * （它们落在 R37–R46 那一段里，分属品类专属方法学，MVP 之外），
     * 而 loader 仍然必须声明它 —— 处置 5 只翻 {@code enabled}、不重灌，
     * 哪天 I17 上线把 R38 打开，漏声明的后果是整次运行 FAILED。
     *
     * <p>📌 脚本 43 之后它<b>真的被用上了</b>：R49（正文写的剩余年期 vs 按证载终止日期
     * 推算出来的那一个）、R51（终选案例的建成年代与标的不同、而因素表上
     * {@code factor_built_year} 那一项<b>没有</b>做修正）、R52（同一个形状，
     * 换 {@code factor_building_structure}，且两半都读冻结明细）三条都读这个根，
     * 于是 loader 第一次真的产出 {@code subject.*} 事实。
     * 🔴 R51 的措辞刻意<b>不是</b>「建成年代三处一致」：它比的是<b>两处</b>
     * （{@code attrs.built_year} 与 {@code qlzg_case.built_year}），
     * 而第三样东西是<b>系数</b>、不是又一个年代 —— 说成「三处一致」会让人以为
     * 因素明细里的 {@code case_value} 也参与了比较，而它<b>刻意没有</b>
     * （理由见 {@code QlzgRuleFactLoader#caseAdjustmentMapper} 的注释：
     * 那一列是脚本 41 从 {@code qlzg_case.built_year} 抄过去的，
     * 读它会让 §10.8 那条反向变异验不出来）。
     * 🔴 但那 5 条老规则<b>仍然全部停用</b>，它们引用的 7 个事实
     * （{@code mineScale} / {@code remainingServiceYears} / {@code forestAgeClass} 等）
     * 也<b>仍然 {@code available=false}</b> —— 别因为「这个根现在有人在用」
     * 就顺手把它们翻过来，那正是脚本 07 纪律 (a) 点名要防的形状。
     */
    public static final String SUBJECT_ROOT = "subject";

    /**
     * {@code category.*} ← {@code qlzg_category}（报告绑定的<b>那一版</b>）。6 条（R20/R24/R39/R40/R43/R44）
     *
     * <p>🔴 品类码用全称 {@code REAL_ESTATE_MORTGAGE_RESIDENTIAL}（§10.2），
     * 不用 §11.9 表里的简写 {@code RE_MORTGAGE} —— 五张表都以裸 varchar 引用它，
     * 两种拼法会让每一次相等判断都变成一次猜测。R20 的 expr 里就写着这个全称。
     */
    public static final String CATEGORY_ROOT = "category";

    /**
     * {@code materials.*} ← {@code qlzg_material} 聚合。🔴 <b>只有 R17 一条用</b>，48 条里最孤的一个
     *
     * <p>⚠️ 是复数 {@code materials}，不是 {@code material}。单数拼错的话
     * R17 会在 I5 第一次跑复核时按纪律 (a) 把整次运行判成 FAILED ——
     * 而 R17 判的是「缺件未披露」，恰好是最不该静默失效的一条。
     */
    public static final String MATERIALS_ROOT = "materials";

    // ==================== I3 交付（测算与案例匹配） ====================

    /** {@code calc.*} ← {@code qlzg_calculation} / {@code qlzg_calc_result} 聚合。10 条（引用 13 处），用得第二多 */
    public static final String CALC_ROOT = "calc";

    /**
     * {@code cases.*} ← {@code qlzg_case} / {@code qlzg_case_match} 聚合。
     * 5 条（R31/R32/R33/R47/R48，引用 7 处）—— <b>恰好就是</b>这 5 条，没有别的
     *
     * <p>🔴 I2 造不出这个根的任何事实：{@code qlzg_case_match.calculation_id} 是 NOT NULL，
     * I3 建出 {@code qlzg_calculation} 之前不可能有行。
     * 所以 I2 <b>刻意没有</b>写 {@code cases.*} 采集器 —— 它会恒返回 0，
     * 而 0 恰好是 R31（{@code selectedUntraceableCount == 0}）与 R47（{@code manualSelectedCount == 0}）
     * 的<b>通过</b>条件。一段恒绿的检查比没有检查更坏。
     *
     * <p>✅ I5-b 把这条纪律落成了机制：{@code cases.selectedUntraceableCount} 在
     * {@code QlzgRuleFactKeys} 里标成 {@code available = false}（写入方是 I6 的
     * {@code qlzg_provenance}），脚本 21 据此把 R31 翻成 {@code enabled = 0}。
     * 🔴 <b>I6 的增量脚本必须把 R31 翻回 1</b>，同时把那个事实的 {@code available} 改成 true ——
     * R31 与 R47/R48 是一组的（脚本 07 处置 5 已论证过这组不能拆），
     * 只开 R47/R48 的结果是「手动录两条案例 → 走受限披露 → 出稿，
     * 而那两条案例没有任何可追溯来源」。
     *
     * <p>⚠️ R32 也读这个根（{@code cases.maxDealDateDiffDays}），但它在 I2 有<b>另一条</b>落点：
     * 召回面板的预选警示（{@code QlzgCaseRecallServiceImpl}）。那不是本根的采集器 ——
     * 它判的是<b>候选</b>、逐条判、结果是给人看的一句提示；
     * 而 {@code cases.*} 判的是<b>已终选</b>的那几条、聚合出一个最大值、结果进复核运行。
     * 两者共用同一个阈值（{@code R32_MAX_DAYS_DEFAULT} 与 {@code p.maxDays} 由守卫钉在一起），
     * 但<b>不共用</b>实现，I5 不要拿预选警示去顶 {@code cases.maxDealDateDiffDays}。
     */
    public static final String CASES_ROOT = "cases";

    /** {@code params.*} ← {@code qlzg_param_snapshot} / {@code qlzg_discount_rate} 聚合。3 条（R35/R36/R43） */
    public static final String PARAMS_ROOT = "params";

    // ==================== I4 交付（报告成稿） ====================

    /** {@code report.*} ← {@code qlzg_report} 当前行派生。7 条（引用 11 处） */
    public static final String REPORT_ROOT = "report";

    /**
     * {@code sections.<CODE>.*} ← {@code qlzg_report_section}，CODE 取 {@code section_schema} 的 code
     * （S01…S15、S07A、S07B、S07-1…S07-5、S08-1，见脚本 06）。🔴 13 条规则用，48 条里<b>用得最多</b>
     *
     * <p>⚠️ 中间那一段是<b>动态的</b>（S07A 这种），所以本类只钉根、不钉第二段。
     * 具体查哪几节由 loader 按品类的 {@code section_schema} 解析，expr 只看聚合计数 ——
     * 这样换品类不用改规则（R17 的处置说明）。
     */
    public static final String SECTIONS_ROOT = "sections";

    /**
     * {@code fields.<KEY>.*} ← {@code qlzg_report_field}，KEY 取 {@code param_schema} 的 key
     * 或 {@code section_schema} 声明的 {@code field_key}。6 条（R06/R07/R15/R16/R18/R19，引用 9 处）
     *
     * <p>🔴 与 {@code sections} 一样，第二段动态、只钉根。
     * 🔴 也正因如此，{@code QlzgStartupAssertion} 那句「expr 不得出现 {@code ext.} / {@code extJson.}」
     * 是<b>另一条</b>约束、由另一个类守：{@code fields.*} 是平台声明过的渲染值，
     * 扩展字段是机构随时能改名停用的东西，两者不许混（§11.20.4 铁律 1）。
     */
    public static final String FIELDS_ROOT = "fields";

    // ==================== 表已建、写入方还没到 ====================

    /**
     * {@code signs.*} ← {@code qlzg_sign} / {@code qlzg_org_appraiser} 聚合。2 条（R13/R14）
     *
     * <p>🔴 签章模块在 <b>I30</b>（V5 D14②：MVP 里 {@code SignProvider} 根本不存在），
     * 而 R13/R14 是 {@code enabled=1} 的。loader 必须给 {@code signerCount} 填中性值 ——
     * 但填 0 会让 R13（{@code signerCount >= 2}）<b>命中</b>，
     * 于是 I5 一上线，每份报告都被 R13 BLOCK。
     * 🔴 这不是本类能解决的，是给 I5 留的一个明确的坑：要么按处置 5 在 I30 之前把 R13/R14 关掉，
     * 要么 loader 对「签章模块未装」给出第三个状态。别默认成 0 就完事。
     *
     * <p>✅ <b>I5-b 已处置，走的是第一条路</b>：脚本 21 第 4 节把 R13/R14 翻成 {@code enabled = 0}。
     * 不走「第三个状态」的理由是它会给「这条规则跑没跑」造出<b>第三个</b>答案
     * （跑过 / 没跑 / 跑了但跳过），而这个答案要写进 30 年的档案里去解释；
     * {@code enabled = 0} 是脚本 07 处置 5 已有的机制，语义只有一个。
     * 🔴 清单与逐条理由在 {@code QlzgRuleFactKeys#unavailable()}，
     * 而「启用的规则不得引用不可用事实」由 {@code QlzgRuleEnablementGuardTest} 双向钉住 ——
     * I30 解封时先把三个 {@code signs.*} 事实的 {@code available} 改成 true、再翻 enabled，
     * 顺序反了会有一次红灯，但不会有一次静默失效。
     */
    public static final String SIGNS_ROOT = "signs";

    /** {@code forecast.*} ← {@code qlzg_forecast} 聚合。1 条（R37，企业价值收益法，<b>I17</b>，{@code enabled=0}） */
    public static final String FORECAST_ROOT = "forecast";

    /** {@code archive.*} ← {@code qlzg_archive} 聚合。1 条（R45，<b>I20</b>，{@code enabled=0}） */
    public static final String ARCHIVE_ROOT = "archive";

    /** {@code regulatory.*} ← {@code qlzg_regulatory_gate} 聚合。4 处引用但<b>只有 R46 一条规则</b>，{@code enabled=0}（I20） */
    public static final String REGULATORY_ROOT = "regulatory";

    /**
     * {@code org.*} ← {@code qlzg_org}
     *
     * <p>🔴 <b>48 条 expr 与全部 message_template / fix_hint 都没有用到它</b>（实测：
     * 整个脚本 07 里 {@code org.} 只出现在处置 2【命名空间】那一段的声明上，别处一次都没有）。
     * 🔴 刻意不写「第几行」：行号会随脚本增删漂，而脚本 07 是已跑过的增量脚本、不许回头改，
     * 于是那句行号从写下那天起就只在等一个不准的机会。
     * 保留 {@code org} 是因为它是命名空间契约的一部分，删掉它会让本类与处置 2 对不上。
     *
     * <p>🔴 loader 对它<b>什么都不放</b>，而<b>不是</b>「放一个空 Map」：
     * env 是<b>扁平点号键</b>（{@code env.put("report.reportNo", …)}，见本类开头那段），
     * 往里塞一个键名叫 {@code org} 的 Map 既没人读、又会让下一个人以为 env 是嵌套的，
     * 照着写 {@code env.put("sections", Map.of(...))} —— 那种键 aviator 读不出来，
     * 表现是「整节恒为 0」而不是报错。
     * {@link QlzgRuleFactKeys} 里也没有任何 {@code org.*} 事实，所以自检不会因为缺它而抛。
     * 见 {@link #unusedByAnyExpr()}。
     */
    public static final String ORG_ROOT = "org";

    // ==================== 集合 ====================

    /**
     * loader 要声明的全部根，<b>16 个</b>（15 个事实根 + {@link #EXPR_PARAMS_ROOT}），顺序照处置 2
     *
     * <p>🔴 返回不可变列表。它既是 I5 loader 的输入，也是 {@code QlzgSeedRulePinTest} 的比对基准 ——
     * 可变得话，一次 {@code add} 就能让守卫静默放宽。
     */
    public static List<String> declared() {
        return DECLARED;
    }

    /**
     * 声明了、但没有任何一条 expr 用到的根
     *
     * <p>🔴 这是<b>白名单</b>，不是「已知问题」：守卫的反向那一路（「词表里不该有凭空捏造的根」）
     * 靠它放行 {@link #ORG_ROOT}。没有白名单的话，反向断言会在第一天就红，
     * 而一个假红的守卫会被下一个人直接删掉 —— 连同它守的规则和理由一起。
     */
    public static Set<String> unusedByAnyExpr() {
        return UNUSED_BY_ANY_EXPR;
    }

    /**
     * aviator 的<b>函数命名空间</b>，不是事实根
     *
     * <p>🔴 R06 的 expr 是 {@code math.abs(fields.total_price.rendered - ...)
     * <= p.tolerance + calc.unitPriceRoundingSlack}，
     * 而「标识符后跟一个点号」这个形状会把 {@code math} 误认成根。
     * loader 不该声明它（aviator 自带），守卫也不该把它算进漂移 ——
     * 把这个知识放在这里而不是只放在测试里，是因为读测试的人未必知道为什么要排除它。
     */
    public static Set<String> functionNamespaces() {
        return FUNCTION_NAMESPACES;
    }

    private static final List<String> DECLARED = List.of(
            EXPR_PARAMS_ROOT,
            REPORT_ROOT, PROJECT_ROOT, ORG_ROOT, CATEGORY_ROOT, SUBJECT_ROOT,
            SECTIONS_ROOT, FIELDS_ROOT, CALC_ROOT, CASES_ROOT, MATERIALS_ROOT,
            SIGNS_ROOT, PARAMS_ROOT, FORECAST_ROOT, ARCHIVE_ROOT, REGULATORY_ROOT);

    private static final Set<String> UNUSED_BY_ANY_EXPR = Set.of(ORG_ROOT);

    private static final Set<String> FUNCTION_NAMESPACES = Set.of("math");

}
