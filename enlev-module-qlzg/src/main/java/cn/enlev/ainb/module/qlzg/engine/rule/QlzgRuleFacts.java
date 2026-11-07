package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.util.QlzgPhraseRules;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 一份报告的事实集合 —— loader 的产物，{@link QlzgRuleRunner} 的唯一输入
 *
 * <h3>🔴 为什么它是<b>一个类</b>而不是「一份 {@code Map<String, Object>}」</h3>
 * 因为 48 条规则里有 <b>2 个事实依赖规则自己的 {@code expr_params}</b>，
 * 而 env 只能为整份报告查一次库：
 * <ul>
 * <li>{@code calc.determinationReasonBanOnly}（R08）要用 {@code p.banPhrases}；</li>
 * <li>{@code sections.S02.containsCompoundPurpose}（R22）要用 {@code p.compoundPhrases}。</li>
 * </ul>
 * 若只交一份 Map，这两个键就得在<b>建 env 那一刻</b>定死，而那一刻还不知道
 * 下一条规则配的是哪张词表。于是只剩两种形状，<b>都错</b>：
 * <ol>
 * <li>用平台默认词表算一次 → 机构在配置页改了 {@code banPhrases}、保存成功、
 *     复核结果<b>一点没变</b>，而配置页显示的是新词表。两边都对不上、全程无异常，
 *     与 {@link QlzgRuleExprSandbox} 类注释里「按 id 缓存编译结果」那个坑是同一个形状；</li>
 * <li>每条规则重算整个 env → 48 次全表查库。一次复核 20 张表、几十条 SQL，
 *     乘 48 之后「点一下复核」变成一次分钟级操作，而它是<b>状态迁移的唯一入口</b>
 *     （§9.4 纪律 3），慢在这里等于报告提交不了。</li>
 * </ol>
 * 所以本类存的是「查一次库的结果」+「那两段<b>原文</b>」，
 * 由 {@link #envFor} 在每条规则上按需把那两个事实算出来。
 *
 * <h3>🔴 那两个事实<b>刻意不在</b>基础 env 里，由构造函数守着</h3>
 * 它们只在<b>确有需要</b>的规则上才算：{@link #envFor} 收一个
 * 「本条规则引用到的事实名」集合。不这么做的后果是 R01 也要有 {@code p.banPhrases}
 * 才能建 env —— 而 R01 判的是章节树，它压根没有 {@code expr_params}。
 * 于是只剩「缺键就当空词表」这一条退路，而空词表让 R08 的后半判据<b>恒假</b>：
 * 技术负责人把 {@code banPhrases} 删了，界面上这条规则仍然显示成绿色的
 * 「多方法取舍理由非空」，实际只判了长度。
 * 🔴 半条检查比没有检查更坏，因为它在清单上显示成一条完整的规则
 * （{@link QlzgRuleFactKeys} 类注释里那条从严判据的同一个理由）。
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

    /** {@code expr_params} 里 R08 那张禁语词表的键名，与脚本 07 的种子逐字一致 */
    public static final String PARAM_BAN_PHRASES = "banPhrases";

    /** {@code expr_params} 里 R22 那张复合目的词表的键名，同上 */
    public static final String PARAM_COMPOUND_PHRASES = "compoundPhrases";

    /**
     * {@code expr_params} 里由<b>本类</b>（Java）读、而不是由 expr 以 {@code p.<key>} 读的键
     *
     * <p>🔴 这两个键在 expr 里<b>一次都不出现</b> —— R08 的 expr 是
     * {@code calc.determinationReasonLen >= p.minLen && !calc.determinationReasonBanOnly}，
     * 词表藏在 {@code determinationReasonBanOnly} 这个布尔的背后。
     * 于是「扫 expr 找 {@code p.*}」这种判据会把它们报成「声明了没人读的阈值」，
     * 而 §11.9.1 纪律 1 要的其实是<b>另一件事</b>：机构在配置页改了它、复核结果要跟着变。
     * 这两条由 {@link #envFor} 保证（它读的是传进来的 {@code params}，不是常量），
     * 所以纪律 1 在这里是<b>成立的</b>，报红的是判据而不是代码。
     *
     * <p>🔴 <b>public</b> 而不是包内可见：{@code QlzgRuleEnablementGuardTest} 要拿它当白名单，
     * 并钉住它的<b>身份与规模</b>。理由与 {@code QlzgRuleFactLoader#CONDITIONAL_FACTS} 相同 ——
     * 白名单是会被顺手扩大的：「这个参数今天没人读，先加进 JAVA_READ_PARAMS 让 CI 过去」
     * 看起来只是让测试变绿，实际是把纪律 1 的一个真违例盖掉，
     * 而违例的表现是机构改了一个数、界面上显示新数、判定用的还是旧数，全程 200 无异常。
     * 往这个集合里加第三个键之前，先确认它真的是「Java 按需算的那个事实的输入」。
     */
    public static final Set<String> JAVA_READ_PARAMS = Set.of(PARAM_BAN_PHRASES, PARAM_COMPOUND_PHRASES);

    /** 需要 {@code p.*} 才能算出来的事实，共 2 个。{@link #suppliedKeys()} 会把它们并进去 */
    private static final Set<String> PARAM_DEPENDENT_KEYS =
            Set.of(KEY_DETERMINATION_REASON_BAN_ONLY, KEY_S02_CONTAINS_COMPOUND_PURPOSE);

    private final Map<String, Object> baseEnv;
    private final String determinationReason;
    private final String s02Text;

    /**
     * @param baseEnv            除 {@link #PARAM_DEPENDENT_KEYS} 之外的全部事实，
     *                           键是扁平点号名，值只允许
     *                           {@code String}/{@code Boolean}/{@code Integer}/{@code BigDecimal}/{@code List<String>}
     * @param determinationReason {@code qlzg_calc_result.determination_reason} 的<b>原文</b>，可空
     * @param s02Text            S02 节正文的<b>原文</b>，可空
     */
    public QlzgRuleFacts(Map<String, Object> baseEnv, String determinationReason, String s02Text) {
        for (String key : PARAM_DEPENDENT_KEYS) {
            // 🔴 loader 把这两个键也塞进 baseEnv 是一次编程错误，必须响：
            //    塞了之后 envFor 会覆盖它、看起来一切正常，而真正被判定的是
            //    「loader 用某一份词表算出来的那个值」—— 机构改词表从此无效，
            //    且没有任何一处会报错
            if (baseEnv.containsKey(key)) {
                throw new IllegalStateException("事实「" + key + "」依赖规则的 expr_params，"
                        + "不能由 loader 预先算进基础 env（见 QlzgRuleFacts 类注释）");
            }
        }
        this.baseEnv = Collections.unmodifiableMap(new LinkedHashMap<>(baseEnv));
        this.determinationReason = determinationReason;
        this.s02Text = s02Text;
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
     */
    public Map<String, Object> envFor(Map<String, Object> params, Collection<String> neededFacts) {
        Map<String, Object> env = new LinkedHashMap<>(baseEnv);
        if (neededFacts.contains(KEY_DETERMINATION_REASON_BAN_ONLY)) {
            env.put(KEY_DETERMINATION_REASON_BAN_ONLY, QlzgPhraseRules.isBanOnly(
                    determinationReason, QlzgRuleExprParams.phrases(params, PARAM_BAN_PHRASES)));
        }
        if (neededFacts.contains(KEY_S02_CONTAINS_COMPOUND_PURPOSE)) {
            env.put(KEY_S02_CONTAINS_COMPOUND_PURPOSE, QlzgPhraseRules.containsAny(
                    s02Text, QlzgRuleExprParams.phrases(params, PARAM_COMPOUND_PHRASES)));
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

}
