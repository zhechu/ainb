package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.util.QlzgPhraseRules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一份报告的事实集合 —— loader 的产物，{@link QlzgRuleRunner} 的唯一输入
 *
 * <h3>🔴 为什么它是<b>一个类</b>而不是「一份 {@code Map<String, Object>}」</h3>
 * 因为 55 条规则里有 <b>6 个事实依赖规则自己的 {@code expr_params}</b>，
 * 而 env 只能为整份报告查一次库：
 * <ul>
 * <li>{@code calc.determinationReasonBanOnly}（R08）要用 {@code p.banPhrases}；</li>
 * <li>{@code sections.S02.containsCompoundPurpose}（R22）要用 {@code p.compoundPhrases}；</li>
 * <li>{@code calc.totalPriceRoundingMismatchCount}（R53）要用 {@code p.scaleYuanWan}；</li>
 * <li>{@code report.mutuallyExclusiveUnchosenCount} / {@code …BothChosenCount} /
 *     {@code …OffendingGroups}（R54 的三个，一次算出来）要用 {@code p.groups}。</li>
 * </ul>
 * 若只交一份 Map，这些键就得在<b>建 env 那一刻</b>定死，而那一刻还不知道
 * 下一条规则配的是哪张词表、哪一组选项、几位小数。于是只剩两种形状，<b>都错</b>：
 * <ol>
 * <li>用平台默认参数算一次 → 机构在配置页改了 {@code banPhrases}、保存成功、
 *     复核结果<b>一点没变</b>，而配置页显示的是新词表。两边都对不上、全程无异常，
 *     与 {@link QlzgRuleExprSandbox} 类注释里「按 id 缓存编译结果」那个坑是同一个形状；</li>
 * <li>每条规则重算整个 env → 55 次全表查库。一次复核 20 张表、几十条 SQL，
 *     乘 55 之后「点一下复核」变成一次分钟级操作，而它是<b>状态迁移的唯一入口</b>
 *     （§9.4 纪律 3），慢在这里等于报告提交不了。</li>
 * </ol>
 * 所以本类存的是「查一次库的结果」（基础 env）+ 一份<b>原料</b>
 * （{@link QlzgRuleRawInputs}：几段原文与三个原始数值），
 * 由 {@link #envFor} 在每条规则上按需把那 6 个事实算出来。
 *
 * <h3>🔴 那 6 个事实<b>刻意不在</b>基础 env 里，由构造函数守着</h3>
 * 它们只在<b>确有需要</b>的规则上才算：{@link #envFor} 收一个
 * 「本条规则引用到的事实名」集合。不这么做的后果是 R01 也要有 {@code p.banPhrases}
 * 与 {@code p.groups} 才能建 env —— 而 R01 判的是章节树，它压根没有 {@code expr_params}。
 * 于是只剩「缺键就当空词表 / 空组表 / 默认位数」这一条退路，而每一种退路都让判据<b>恒假或恒真</b>：
 * 空词表让 R08 的后半判据恒假（技术负责人把 {@code banPhrases} 删了，
 * 界面上这条规则仍然显示成绿色的「多方法取舍理由非空」，实际只判了长度）；
 * 空组表让 R54 恒判「一个矛盾都没有」；
 * {@code scaleYuanWan} 缺省成 0 让 R53 把 135.61 万与 135.55 万都看成 136。
 * 🔴 半条检查比没有检查更坏，因为它在清单上显示成一条完整的规则
 * （{@link QlzgRuleFactKeys} 类注释里那条从严判据的同一个理由）；
 * 而<b>恒绿的 BLOCK 比没有那条 BLOCK 更坏</b> —— 没有它时人会去逐页对照，
 * 恒绿的它让人相信对照过了，而那份报告要归档 30 年。
 *
 * <h3>⚠️ {@link #envFor} 每次返回一份<b>新的</b>可变 Map</h3>
 * {@code p.*} 是规则行自己那一列平铺出来的，R12 的 {@code p.maxDays = 180}
 * 与 R32 的 {@code p.maxDays = 365} 是两个不同的数、共用同一个名字。
 * 返回同一份实例的话，「R32 忘了配 maxDays」会静默用上 R12 留下的 180 ——
 * 而 180 是个<b>看起来完全合理</b>的成交日间隔阈值，命中清单上写的是
 * 「案例成交日间隔超过 180 天」，没人会想到那是别的规则的阈值。
 *
 * @author 走进新时代
 */
public final class QlzgRuleFacts {

    /** R08 后半判据的事实名（依赖 {@code p.banPhrases}） */
    public static final String KEY_DETERMINATION_REASON_BAN_ONLY =
            QlzgReviewFactRoots.CALC_ROOT + ".determinationReasonBanOnly";

    /** R22 后半判据的事实名（依赖 {@code p.compoundPhrases}） */
    public static final String KEY_S02_CONTAINS_COMPOUND_PURPOSE =
            QlzgReviewFactRoots.SECTIONS_ROOT + ".S02.containsCompoundPurpose";

    /** R53 的事实名（依赖 {@code p.scaleYuanWan}） */
    public static final String KEY_TOTAL_PRICE_ROUNDING_MISMATCH_COUNT =
            QlzgReviewFactRoots.CALC_ROOT + ".totalPriceRoundingMismatchCount";

    /** R54 前半判据的事实名（依赖 {@code p.groups}）：一组里<b>一个都没出现</b> */
    public static final String KEY_MUTUALLY_EXCLUSIVE_UNCHOSEN_COUNT =
            QlzgReviewFactRoots.REPORT_ROOT + ".mutuallyExclusiveUnchosenCount";

    /** R54 后半判据的事实名（同上）：一组里<b>两个及以上同时出现</b> */
    public static final String KEY_MUTUALLY_EXCLUSIVE_BOTH_CHOSEN_COUNT =
            QlzgReviewFactRoots.REPORT_ROOT + ".mutuallyExclusiveBothChosenCount";

    /** R54 的展示用事实名（同上）：违规那几组的选项原文 */
    public static final String KEY_MUTUALLY_EXCLUSIVE_OFFENDING_GROUPS =
            QlzgReviewFactRoots.REPORT_ROOT + ".mutuallyExclusiveOffendingGroups";

    /** {@code expr_params} 里 R08 那张禁语词表的键名，与脚本 07 的种子逐字一致 */
    public static final String PARAM_BAN_PHRASES = "banPhrases";

    /** {@code expr_params} 里 R22 那张复合目的词表的键名，同上 */
    public static final String PARAM_COMPOUND_PHRASES = "compoundPhrases";

    /** {@code expr_params} 里 R54 那张互斥选项组表的键名，与脚本 43 的种子逐字一致 */
    public static final String PARAM_GROUPS = "groups";

    /** {@code expr_params} 里 R53 那个「换算到万元后保留几位小数」的键名，同上 */
    public static final String PARAM_SCALE_YUAN_WAN = "scaleYuanWan";

    /**
     * {@code p.scaleYuanWan} 的允许区间。<b>0</b> 是「换算到整数万元」，
     * <b>6</b> 是 {@code decimal(24,2)} 除以 10000 之后可能的最大位数 —— 见
     * {@link QlzgRuleExprParams#integer} 那两条：下界防的是恒绿，上界防的是「配置页显示一个
     * 比数据本身还精的口径」
     */
    public static final int SCALE_YUAN_WAN_MIN = 0;
    public static final int SCALE_YUAN_WAN_MAX = 6;

    /** 元 → 万元。三个来源都是<b>元</b>为单位（{@link QlzgRuleRawInputs} 的逐条注释） */
    private static final BigDecimal YUAN_PER_WAN = BigDecimal.valueOf(10000);

    /**
     * {@code expr_params} 里由<b>本类</b>（Java）读、而不是由 expr 以 {@code p.<key>} 读的键
     *
     * <p>🔴 这三个键在 expr 与两个模板列里<b>一次都不出现</b> ——
     * R08 的 expr 是 {@code calc.determinationReasonLen >= p.minLen
     * && !calc.determinationReasonBanOnly}，词表藏在那个布尔的背后；
     * R54 的 expr 是 {@code report.mutuallyExclusiveUnchosenCount == 0
     * && report.mutuallyExclusiveBothChosenCount == 0}，组表藏在两个计数的背后。
     * 于是「扫 expr 找 {@code p.*}」这种判据会把它们报成「声明了没人读的阈值」，
     * 而 §11.9.1 纪律 1 要的其实是<b>另一件事</b>：机构在配置页改了它、复核结果要跟着变。
     * 这两条由 {@link #envFor} 保证（它读的是传进来的 {@code params}，不是常量），
     * 所以纪律 1 在这里是<b>成立的</b>，报红的是判据而不是代码。
     *
     * <p>🔴 {@code scaleYuanWan} <b>刻意不在</b>这个集合里，虽然它也被本类直读：
     * 它<b>同时</b>出现在 R53 的 {@code message_template} 里（{@code ${p.scaleYuanWan}}，
     * 脚本 07 纪律 3 要求命中说明带阈值），于是
     * {@code QlzgRuleEnablementGuardTest#everyDeclaredParamIsReferenced} 那条断言
     * 走的是「expr / 模板里写了 {@code p.<key>}」这一路，不需要白名单。
     * 把它加进来的后果是<b>宣布「这个参数在 expr 与模板里一次都不出现也没关系」</b> ——
     * 而真正的违例长得就是那样，且它会让 R53 的命中说明少掉那个阈值。
     * 🔴 所以那条断言的期望值是<b>三个</b>名字，别顺手补成四个。
     *
     * <p>🔴 <b>public</b> 而不是包内可见：{@code QlzgRuleEnablementGuardTest} 要拿它当白名单，
     * 并钉住它的<b>身份与规模</b>。理由与 {@code QlzgRuleFactLoader#CONDITIONAL_FACTS} 相同 ——
     * 白名单是会被顺手扩大的：「这个参数今天没人读，先加进 JAVA_READ_PARAMS 让 CI 过去」
     * 看起来只是让测试变绿，实际是把纪律 1 的一个真违例盖掉，
     * 而违例的表现是机构改了一个数、界面上显示新数、判定用的还是旧数，全程 200 无异常。
     * 往这个集合里加第四个键之前，先确认它真的是「Java 按需算的那个事实的输入」
     * <b>且</b>在 expr 与两个模板列里一次都不出现。
     */
    public static final Set<String> JAVA_READ_PARAMS =
            Set.of(PARAM_BAN_PHRASES, PARAM_COMPOUND_PHRASES, PARAM_GROUPS);

    /** 需要 {@code p.*} 才能算出来的事实，共 <b>6</b> 个。{@link #suppliedKeys()} 会把它们并进去 */
    private static final Set<String> PARAM_DEPENDENT_KEYS = Set.of(
            KEY_DETERMINATION_REASON_BAN_ONLY,
            KEY_S02_CONTAINS_COMPOUND_PURPOSE,
            KEY_TOTAL_PRICE_ROUNDING_MISMATCH_COUNT,
            KEY_MUTUALLY_EXCLUSIVE_UNCHOSEN_COUNT,
            KEY_MUTUALLY_EXCLUSIVE_BOTH_CHOSEN_COUNT,
            KEY_MUTUALLY_EXCLUSIVE_OFFENDING_GROUPS);

    /** R54 那三个事实是一起算出来的，任何一个被引用就要把三个都放进 env */
    private static final Set<String> MUTUALLY_EXCLUSIVE_KEYS = Set.of(
            KEY_MUTUALLY_EXCLUSIVE_UNCHOSEN_COUNT,
            KEY_MUTUALLY_EXCLUSIVE_BOTH_CHOSEN_COUNT,
            KEY_MUTUALLY_EXCLUSIVE_OFFENDING_GROUPS);

    private final Map<String, Object> baseEnv;
    private final QlzgRuleRawInputs raw;

    /**
     * @param baseEnv 除 {@link #PARAM_DEPENDENT_KEYS} 之外的全部事实，
     *                键是扁平点号名，值只允许
     *                {@code String}/{@code Boolean}/{@code Integer}/{@code BigDecimal}/{@code List<String>}
     * @param raw     那 6 个事实的<b>原料</b>，见 {@link QlzgRuleRawInputs}。<b>不可为 null</b>
     *                （没有原料的那一份用 {@link QlzgRuleRawInputs#empty()}，
     *                而<b>不是</b>传 null —— 传 null 会让「loader 忘了装原料」
     *                与「这份报告确实没有正文」变成同一个状态，
     *                前者是一次编程错误、后者是一份合法的空骨架报告）
     */
    public QlzgRuleFacts(Map<String, Object> baseEnv, QlzgRuleRawInputs raw) {
        for (String key : PARAM_DEPENDENT_KEYS) {
            // 🔴 loader 把这 6 个键也塞进 baseEnv 是一次编程错误，必须响：
            //    塞了之后 envFor 会覆盖它、看起来一切正常，而真正被判定的是
            //    「loader 用某一份参数算出来的那个值」—— 机构改参数从此无效，
            //    且没有任何一处会报错
            if (baseEnv.containsKey(key)) {
                throw new IllegalStateException("事实「" + key + "」依赖规则的 expr_params，"
                        + "不能由 loader 预先算进基础 env（见 QlzgRuleFacts 类注释）");
            }
        }
        if (raw == null) {
            throw new IllegalArgumentException("装载复核事实必须给出原料（QlzgRuleRawInputs）；"
                    + "没有原料的那一份用 QlzgRuleRawInputs.empty()，不要用 null");
        }
        this.baseEnv = Collections.unmodifiableMap(new LinkedHashMap<>(baseEnv));
        this.raw = raw;
    }

    /**
     * 本条规则要用的那份 env
     *
     * @param params      该规则 {@code expr_params} 解析出来的键值（<b>不带</b> {@code p.} 前缀，本方法加）
     * @param neededFacts 该规则<b>实际引用到</b>的事实名 —— expr 里的点号路径
     *                    ∪ 两个模板列 {@code ${...}} 里的名字。
     *                    🔴 只有出现在这里的 {@link #PARAM_DEPENDENT_KEYS} 才会被计算，
     *                    理由见类注释第二段
     * @return 一份<b>新的</b>可变 Map；调用方可以随手改，改不到别的规则
     * @throws IllegalArgumentException 该规则的 {@code expr_params} 缺了它要用的那个键、
     *                                  或者值不是要求的形状（词表 / 组表 / 位数）。
     *                                  🔴 <b>刻意抛</b>：{@link QlzgRuleRunner} 把它落成一行
     *                                  {@code error}，整次运行 {@code run_status = FAILED}、
     *                                  定稿被拦 —— 那是一次运维事故，但它是<b>被看见的</b>事故，
     *                                  而回落成默认参数的那一次是静默的
     */
    public Map<String, Object> envFor(Map<String, Object> params, Collection<String> neededFacts) {
        Map<String, Object> env = new LinkedHashMap<>(baseEnv);
        if (neededFacts.contains(KEY_DETERMINATION_REASON_BAN_ONLY)) {
            env.put(KEY_DETERMINATION_REASON_BAN_ONLY, QlzgPhraseRules.isBanOnly(
                    raw.determinationReason(), QlzgRuleExprParams.phrases(params, PARAM_BAN_PHRASES)));
        }
        if (neededFacts.contains(KEY_S02_CONTAINS_COMPOUND_PURPOSE)) {
            env.put(KEY_S02_CONTAINS_COMPOUND_PURPOSE, QlzgPhraseRules.containsAny(
                    raw.s02Text(), QlzgRuleExprParams.phrases(params, PARAM_COMPOUND_PHRASES)));
        }
        if (neededFacts.contains(KEY_TOTAL_PRICE_ROUNDING_MISMATCH_COUNT)) {
            env.put(KEY_TOTAL_PRICE_ROUNDING_MISMATCH_COUNT, totalPriceRoundingMismatchCount(
                    QlzgRuleExprParams.integer(params, PARAM_SCALE_YUAN_WAN,
                            SCALE_YUAN_WAN_MIN, SCALE_YUAN_WAN_MAX)));
        }
        if (!Collections.disjoint(neededFacts, MUTUALLY_EXCLUSIVE_KEYS)) {
            MutuallyExclusive verdict = mutuallyExclusive(
                    QlzgRuleExprParams.groups(params, PARAM_GROUPS));
            env.put(KEY_MUTUALLY_EXCLUSIVE_UNCHOSEN_COUNT, verdict.unchosenCount());
            env.put(KEY_MUTUALLY_EXCLUSIVE_BOTH_CHOSEN_COUNT, verdict.bothChosenCount());
            env.put(KEY_MUTUALLY_EXCLUSIVE_OFFENDING_GROUPS, verdict.offendingGroups());
        }
        QlzgRuleExprParams.prefixed(params).forEach(env::put);
        return env;
    }

    /**
     * 本对象<b>能够</b>供上的全部事实名（基础 env ∪ {@link #PARAM_DEPENDENT_KEYS}）
     *
     * <p>🔴 唯一用途是 loader 建完之后那道自检：
     * {@link QlzgRuleFactKeys#all()} 里每一个 {@code available = true} 的事实都必须在这里，
     * 少一个就抛。那是<b>编程错误</b>检查（与词表里的「事实名重复声明」同一类），
     * 它不可能静默通过 —— 而它替代的是「给漏掉的事实填中性值」：
     * 填中性值恰好会毁掉脚本 07 的纪律 (a)，让「loader 少声明一个键」
     * 从一次响的失败变成一条恒绿或恒红的规则。
     */
    public Set<String> suppliedKeys() {
        Set<String> keys = new LinkedHashSet<>(baseEnv.keySet());
        keys.addAll(PARAM_DEPENDENT_KEYS);
        return Collections.unmodifiableSet(keys);
    }

    // ==================== R53：总价取整口径 ====================

    /**
     * 总价的三个来源换算到<b>万元、{@code scale} 位</b>之后互不相等的处数
     *
     * <p>🔴 计数口径是「<b>去重之后的取值个数 − 1</b>」，取值范围 {@code 0..2}。
     * 三个来源两两比对是 3 对，而「135.61 / 135.55 / 135.55」这种形状按对数是 2、
     * 按本口径是 1 —— <b>本口径是对的</b>：命中的是「同一个总价在报告上有两种写法」
     * 这<b>一件事</b>，不是两件事。按对数计会让命中说明里的数字随来源个数平方增长，
     * 而评估师读到「2 处不一致」会去找第二个矛盾，找不到就认为规则坏了
     * （§11.9.1 纪律 3 点名的正是这个结局：评估师不信任规则引擎，转而要求关掉它）。
     *
     * <p>🔴 来源不足两个时返回 <b>0</b>，而<b>不是</b>「缺一个就判红」：
     * 判「不一致」至少要有两个值，这是算术上的下限，不是放宽。
     * 缺的那一格由必填字段规则与 R55（纸上空占位符 / 残留标记）各自判 ——
     * 🔴 而 R55 的那两个计数是<b>成文时</b>扫产物写回库的，与本方法读的
     * {@code fields.*} 渲染值是<b>两个采样面</b>：本方法读的是<b>库里的字段行</b>，
     * 那一格压根没有行时这里就是「少一个来源」，而 R55 数的是<b>纸上</b>印出来的东西。
     * 两面都判，才没有缝。
     *
     * <p>⚠️ 三个来源都 {@code setScale(scale, HALF_UP)} 之后才去重：
     * {@link BigDecimal#equals} 是<b>带 scale 的</b>（{@code 135.5} ≠ {@code 135.50}），
     * 而三个来源原本的 scale 各不相同（渲染值 2 位、{@code decimal(24,2)} 2 位、
     * 大写金额解析回来 2 位，除以 10000 之后各是 6 位）—— 不统一 scale 的话
     * {@code divide} 的商 scale 由被除数决定，去重会把「同一个数、不同 scale」
     * 算成两个取值，于是这条 BLOCK 对每一份报告恒红。
     * 统一之后 {@code equals} 就等于数值相等，不需要 {@code compareTo}。
     *
     * <p>🔴 {@link RoundingMode#HALF_UP} 而不是 {@code HALF_EVEN}：参照件的口径是
     * {@code ROUND(F110 * F111 / 10000, 2)}，Excel 的 {@code ROUND} 是<b>四舍五入</b>
     * （正数上等于 HALF_UP）。用银行家舍入的话，恰好落在 {@code .005} 上的那一份
     * 会与评估师在 Excel 里核出来的数差一位 —— 而 R53 判的就是「纸上与算式对不对得上」，
     * 用一把与参照件不同的尺子去量，命中说明会指着评估师没做错的地方。
     */
    private int totalPriceRoundingMismatchCount(int scale) {
        List<BigDecimal> present = new ArrayList<>(3);
        addYuanWan(present, raw.totalPriceRendered(), scale);
        addYuanWan(present, raw.calcFinalValue(), scale);
        addYuanWan(present, raw.amountInWordsParsed(), scale);
        if (present.size() < 2) {
            return 0;
        }
        return new LinkedHashSet<>(present).size() - 1;
    }

    private static void addYuanWan(List<BigDecimal> out, BigDecimal yuan, int scale) {
        if (yuan != null) {
            out.add(yuan.divide(YUAN_PER_WAN, scale, RoundingMode.HALF_UP));
        }
    }

    // ==================== R54：互斥选项 ====================

    /** 一组互斥选项在全文里的命中情况 */
    private record MutuallyExclusive(int unchosenCount, int bothChosenCount, String offendingGroups) {
    }

    /**
     * 按 {@code p.groups} 逐组数「一个都没出现」与「两个及以上同时出现」
     *
     * <p>🔴 判据的面是<b>全部章节正文</b>（{@link QlzgRuleRawInputs#allSectionsText}），
     * 不是某一节。参照件里那两处并存分别在两个不同的小节，
     * 而模板占位符没择一这件事<b>与它落在哪一节无关</b>。
     *
     * <p>🔴 {@link #KEY_MUTUALLY_EXCLUSIVE_OFFENDING_GROUPS} 是<b>展示用</b>的那一个，
     * 它存在的理由是脚本 07 纪律 3（命中说明必须带原始数值与判据）：
     * 只印「有 1 组没择一」的话，评估师要在几十页正文里自己找是哪一组，
     * 而找不到的结局是要求关掉这条规则。
     * ⚠️ 它<b>刻意不</b>印 {@code ${p.groups}}：那是 {@code List<List<String>>}，
     * {@code QlzgRuleExprSandbox#renderTemplate} 只做 {@code String.valueOf}，
     * 于是纸上会出现 {@code [[已设立抵押, 未设立抵押], [记载建成年份, 未记载建成年份]]} ——
     * 一串 Java 的 {@code ArrayList.toString()}，印在一份要归档 30 年的报告的命中说明里。
     * 🔴 这也是 {@code groups} 进 {@link #JAVA_READ_PARAMS} 而 {@code scaleYuanWan} 不进的
     * 那个区别的来源：后者的值是<b>一个数</b>，印出来是人话。
     *
     * <p>⚠️ 组内空白项跳过（{@code contains("")} 恒真，会让每一组都判成「两个都选了」），
     * 与 {@link QlzgPhraseRules#containsAny} 对空词表项的处置同一条理由。
     * 而「跳过之后不足两项」由 {@link QlzgRuleExprParams#groups} 在更早的地方抛掉了。
     */
    private MutuallyExclusive mutuallyExclusive(List<List<String>> groups) {
        String text = raw.allSectionsText();
        int unchosen = 0;
        int bothChosen = 0;
        List<String> offending = new ArrayList<>();
        for (List<String> group : groups) {
            List<String> hit = new ArrayList<>(group.size());
            for (String option : group) {
                if (!option.isBlank() && text.contains(option)) {
                    hit.add(option);
                }
            }
            if (hit.isEmpty()) {
                unchosen++;
                offending.add("「" + String.join("／", group) + "」这一组一个都没出现");
            } else if (hit.size() >= 2) {
                bothChosen++;
                offending.add("「" + String.join("／", hit) + "」同时出现在正文里");
            }
        }
        return new MutuallyExclusive(unchosen, bothChosen, String.join("；", offending));
    }

}
