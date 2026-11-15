package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 参数的来源类型：{@code qlzg_param.source_type} 与 {@code qlzg_param_snapshot.source_type}
 *
 * <h3>🔴 它与 {@code qlzg_review_rule.law_domain} 是<b>两套</b>词表，别混用</h3>
 * 法域是 §4.7 那六个（{@code LAW} / {@code REGULATION} / {@code STANDARD} / {@code SPEC}
 * / {@code EXPERT_GUIDE} / {@code ORG_INTERNAL}），描述的是「一条规则的依据来自哪一层法」。
 * 本枚举也是六个（多 {@code MARKET} 与 {@code FACTOR_DERIVED}、少 {@code LAW} / {@code REGULATION}
 * / {@code SPEC}），描述的是「一个<b>数字</b>的依据来自哪一层」。
 * 两者在 {@code EXPERT_GUIDE} 与 {@code ORG_INTERNAL} 上重合，而这不是巧合 ——
 * §4.7 的优先级 5 与 6 恰好就是这两类，它们同时也是参数来源里最弱的两档。
 *
 * <p>🔴 但<b>不要</b>因此把两个枚举合成一个：法域的 {@code LAW}（《资产评估法》）
 * 不是一个合法的参数来源（法律不给资本化率），而 {@code MARKET}（市场统计）
 * 也不是一个法域。合成之后多出来的那些组合全都无意义，
 * 而它们能被填进库里，表现是「某条规则的法域是 MARKET」——
 * 配置页的下拉框里会出现它，选了之后 §4.7 的优先级查表返回 null，
 * severity 上限校验静默放行 BLOCK。
 * 🔴 {@link #FACTOR_DERIVED} 把这条理由又推强了一档：它是<b>算出来的</b>，
 * 连「依据的权威层级」这个维度都不沾 —— 而 severity 上限查表
 * （{@code QlzgLawDomainEnum#maxSeverity()}）挂在<b>法域</b>那一侧，
 * 与本枚举无一处交集，所以加它不会让任何一条规则的上限静默失效。
 *
 * <h3>🔴 {@link #EXPERT_GUIDE} 一律不得派生 BLOCK 级规则</h3>
 * §4.7 优先级 5 明写「专家指引 / 操作指引（<b>建议性</b>）→ 永不升级为 BLOCK，最多 WARN」，
 * 落地方式是 {@code qlzg_param.can_be_block_rule} 在本类下<b>代码层面强制为 0</b>
 * （脚本 03:669-671 的表头注释）。见 {@link #canBeBlockRule()}。
 *
 * <p>这一条防的是一次具体的运维事故：机构把自己的一份内部操作指引里的经验值
 * 配成 BLOCK，于是所有用了这个参数的项目都出不了稿，
 * 而排查方向会跑到「参数值填错了」上去 —— 值没错，错的是它被允许拦人。
 *
 * <p>🔴 它与 R36（{@code params.allKeyParamsExpertGuide}，WARN）是同一件事的两面：
 * 本方法管<b>配置期</b>（不让专家指引派生的规则拦人），
 * R36 管<b>运行期</b>（一份报告的全部关键参数都只有专家指引支撑时要说出来）。
 * 只做一面的后果：只做配置期，评估师看不到自己整份报告的依据都是「建议」；
 * 只做运行期，那条 WARN 可以被忽略，而 BLOCK 一旦被配上就没人能出稿。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgParamSourceTypeEnum {

    /**
     * 准则规范（中评协执业准则、GB/T 50291 这类专业规范里直接给出的系数）
     */
    STANDARD("STANDARD", "准则规范"),

    /**
     * 政府发布（基准地价、征地补偿标准、公布的重置成本单价）
     *
     * <p>🔴 这一类有<b>版本时效</b>问题，所以 {@code effective_until} 必填：
     * 基准地价三年一更，用错版本是常见退单原因（脚本 03:672-674 的表头注释）。
     */
    GOVERNMENT("GOVERNMENT", "政府发布"),

    /**
     * 专家指引 / 操作指引（<b>建议性</b>）。🔴 见类注释：永不派生 BLOCK
     */
    EXPERT_GUIDE("EXPERT_GUIDE", "专家指引"),

    /**
     * 机构内部（本机构自己的测算原则、历史统计）
     *
     * <p>🔴 在 {@code qlzg_param} 里只有这一类的 {@code tenant_id} 是<b>非空</b>的：
     * 机构内部参数是私有资产，别的机构不该看见，更不该在自己的报告里引用。
     * 其余四类可配值通常是平台级（{@code tenant_id IS NULL}）——
     * 政府发布的基准地价对每个机构都是同一份。
     * （{@link #FACTOR_DERIVED} 进不了这张表，见 {@link #canBeConfigured()}；
     * 它只出现在 {@code qlzg_param_snapshot} 上，那里的 {@code tenant_id}
     * 跟着快照走、不由来源类型决定。）
     */
    ORG_INTERNAL("ORG_INTERNAL", "机构内部"),

    /**
     * 市场统计（本平台或第三方对成交数据的统计结果）
     */
    MARKET("MARKET", "市场统计"),

    /**
     * 因素聚合派生 —— 逐案 53 项因素系数聚合出来的修正系数
     *
     * <p>🔴 <b>它不是第六层「法」，而是一个算出来的数。</b>
     * 上面五类回答「这个数字的依据来自哪一层权威」，本值回答
     * 「这个数字是<b>由因素明细聚合出来的</b>，依据是明细表本身」。
     * 所以它<b>只</b>出现在 {@code qlzg_param_snapshot.source_type}（冻结那一刻由代码写出），
     * 而 {@code qlzg_param.source_type} <b>永远不该有它</b> —— 见 {@link #canBeConfigured()}。
     *
     * <p>🔴 它存在的唯一目的是给测算路径一个<b>响的</b>判据：
     * {@code MarketComparisonMethod} 只在 {@code source_type == FACTOR_DERIVED} 时
     * 才要求「每个案例都必须有自己的系数」，取不到就抛
     * {@code CALCULATION_CASE_COEFFICIENT_MISSING}；其余来源回落到标量 {@code frozen_value_num}
     * 是<b>合法</b>的（收益法 / 成本法本来就没有逐案系数）。
     * 判据挂在<b>声明的意图</b>上而不是数据形状上：拿「json 是否为空」当判据的话，
     * 「本该有明细却没录」与「这个方法本来就不需要明细」两种情况长得一模一样，
     * 前者会被静默回落到平均值 —— 三个案例共用一个系数、比准价格接近但不等、
     * 报告照出、全程 200 无异常，而那三个数字要归档 30 年。
     *
     * <p>⚠️ 副作用（已在方案 A-5 登记）：{@code adj_*} 五个键的来源变成本值之后，
     * <b>R36</b>（{@code params.allKeyParamsExpertGuide}，WARN）对它们从命中翻成不命中 ——
     * {@code QlzgRuleFactLoader:1124} 判的是「不等于 EXPERT_GUIDE 就不算」。
     * 处置是让 {@code adj_*} 的 {@code basis} 文本显式写「演示数据」，
     * 而<b>不是</b>把参考表标成 {@code GOVERNMENT} 去凑权威。
     */
    FACTOR_DERIVED("FACTOR_DERIVED", "因素聚合派生"),
    ;

    private final String type;
    private final String description;

    public static QlzgParamSourceTypeEnum of(String type) {
        for (QlzgParamSourceTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 🔴 由本来源的参数派生出的复核规则，能否配成 {@code BLOCK}
     *
     * <p>§4.7 优先级 5（专家指引）<b>永不</b>升级为 BLOCK。返回 {@code false} 时，
     * {@code qlzg_param.can_be_block_rule} 必须被强制写成 0 ——
     * 🔴 由代码写，<b>不由前端禁用输入框</b>：
     * 前端禁用只是提示，绕过前端（脚本、移动端、直接调接口）照样能提交 1，
     * 而库里那一列一旦被写成 1，I5 的规则配置页就会允许把一条专家指引配成 BLOCK，
     * 那时已经没有第二道校验了。
     *
     * @return {@link #EXPERT_GUIDE} 返回 {@code false}，其余返回 {@code true}
     */
    public boolean canBeBlockRule() {
        return this != EXPERT_GUIDE;
    }

    /**
     * 🔴 本值能否被<b>人</b>配进 {@code qlzg_param.source_type}
     *
     * <p>{@link #FACTOR_DERIVED} 返回 {@code false}：它由冻结路径按
     * 「这个键声明了因素明细」推出来，参数库里配它<b>没有事实源</b>。
     * 不拦的后果是具体的 —— 一旦库里有一行 {@code source_type = FACTOR_DERIVED}
     * 的参数，{@code freezeOne} 的 {@code setSourceType(param.getSourceType())}
     * 会把它照抄进快照，于是测算路径认定「这个键有逐案系数」，
     * 而 {@code qlzg_case_adjustment} 里一行也没有 → 每次都抛
     * {@code CALCULATION_CASE_COEFFICIENT_MISSING}。
     * 🔴 报错指向「缺系数」，而真正的原因是「有人在参数库里配了一个派生值」，
     * 排查方向会整个跑到因素录入页上去。
     *
     * <p>⚠️ 判据写在<b>服务端</b>，与 {@link #canBeBlockRule()} 同一条理由：
     * 前端下拉框里不列它只是提示，绕过前端（脚本、移动端、直接调接口）照样能提交。
     *
     * @return {@link #FACTOR_DERIVED} 返回 {@code false}，其余返回 {@code true}
     */
    public boolean canBeConfigured() {
        return this != FACTOR_DERIVED;
    }

}
