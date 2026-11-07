package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 参数的来源类型：{@code qlzg_param.source_type} 与 {@code qlzg_param_snapshot.source_type}
 *
 * <h3>🔴 它与 {@code qlzg_review_rule.law_domain} 是<b>两套</b>词表，别混用</h3>
 * 法域是 §4.7 那六个（{@code LAW} / {@code REGULATION} / {@code STANDARD} / {@code SPEC}
 * / {@code EXPERT_GUIDE} / {@code ORG_INTERNAL}），描述的是「一条规则的依据来自哪一层法」。
 * 本枚举是五个（多一个 {@code MARKET}、少 {@code LAW} / {@code REGULATION} / {@code SPEC}），
 * 描述的是「一个<b>数字</b>的依据来自哪一层」。两者在 {@code EXPERT_GUIDE} 与
 * {@code ORG_INTERNAL} 上重合，而这不是巧合 ——
 * §4.7 的优先级 5 与 6 恰好就是这两类，它们同时也是参数来源里最弱的两档。
 *
 * <p>🔴 但<b>不要</b>因此把两个枚举合成一个：法域的 {@code LAW}（《资产评估法》）
 * 不是一个合法的参数来源（法律不给资本化率），而 {@code MARKET}（市场统计）
 * 也不是一个法域。合成之后多出来的那些组合全都无意义，
 * 而它们能被填进库里，表现是「某条规则的法域是 MARKET」——
 * 配置页的下拉框里会出现它，选了之后 §4.7 的优先级查表返回 null，
 * severity 上限校验静默放行 BLOCK。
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
     * <p>🔴 只有这一类的 {@code tenant_id} 是<b>非空</b>的：
     * 机构内部参数是私有资产，别的机构不该看见，更不该在自己的报告里引用。
     * 其余四类通常是平台级（{@code tenant_id IS NULL}）——
     * 政府发布的基准地价对每个机构都是同一份。
     */
    ORG_INTERNAL("ORG_INTERNAL", "机构内部"),

    /**
     * 市场统计（本平台或第三方对成交数据的统计结果）
     */
    MARKET("MARKET", "市场统计"),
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

}
