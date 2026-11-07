package cn.enlev.ainb.module.qlzg.enums;

import java.util.Objects;

/**
 * 复核规则的法域（§4.7 六个枚举值）—— 它决定 {@code severity} 的<b>上限</b>
 *
 * <h3>🔴 这个枚举存在的唯一理由：让「优先级 5 永不升级」落到类型上</h3>
 * §4.7 的原话是：「{@code severity} 的<b>上限由 law_domain 决定</b> ——
 * 优先级 5 的规则<b>代码层面不允许配 BLOCK</b>（配置时校验，不是运行时判断）」。
 * 它防的是一次具体的运维事故：机构把自己的一条内部习惯配成 BLOCK，
 * 然后<b>所有</b>项目都出不了稿，而闸 C 的报错只说「BLOCK 项未清零」，
 * 没人会想到要去查那条规则的法域。
 *
 * <p>🔴 于是「上限」必须是<b>本枚举的一个方法</b>（{@link #maxSeverity()}），
 * 而不是散落在配置页与保存校验里的一句 {@code if ("EXPERT_GUIDE".equals(domain))}。
 * 散落的写法漏一处的后果是「某一个入口悄悄没有了上限」，而两个入口
 * （平台预置规则的配置页、机构自建规则的配置页）长得几乎一样，
 * 审代码时看不出差别。
 *
 * <h3>🔴 只有 {@link #EXPERT_GUIDE} 被压在 WARN，其余五个都允许 BLOCK</h3>
 * 种子脚本 07 里 R04（报告编号规则）是 {@code ORG_INTERNAL} + {@code BLOCK}，
 * 这是<b>合法</b>的：机构内部制度可以是硬性的（「本所的报告必须按这个格式编号」），
 * 它只是没有外部法源。被压住的只有「专家指引」——
 * 建议性文件不能产生强制性拦截，这是 §4.7 优先级 5 的定义本身。
 *
 * <p>⚠️ 所以 {@link #maxSeverity()} 里<b>不要</b>顺手把 {@link #ORG_INTERNAL}
 * 也压到 WARN：那会让 R04 在配置页上保存不了，而 R04 是 38 条
 * {@code enabled=1} 的 MVP 规则之一，平台预置种子当天就会被自己的校验判成非法。
 * 脚本 07 §1.2 那条自检 SQL（{@code EXPERT_GUIDE + BLOCK 必须为 0 行}）
 * 守的正是这个边界，它刻意<b>只</b>查 EXPERT_GUIDE。
 *
 * <h3>🔴 {@link #priority()} 与 {@code qlzg_standard.law_domain_priority} 是同一个事实的两份拷贝</h3>
 * 那一列是 {@code tinyint NOT NULL DEFAULT 3}（3 = 执业准则），
 * I19 用它给条款排序。改这里必须同时改那条 DDL 的注释与默认值口径，
 * 否则「同一个法域在两个地方优先级不同」，而没有任何一处会报错。
 *
 * <h3>🔴 {@code ORG_INTERNAL} 的规则<b>没有</b>外部条款依据</h3>
 * {@code clause_ref} 对它是「机构编号制度」这类<b>方案内部指针</b>，
 * 在 {@code qlzg_standard_clause} 里永远查不到 —— 这是对的，不是数据缺失。
 * 见 {@link #requiresExternalClause()}：I19 的 G-04「找不到依据的规则应该删掉」
 * 必须按它跳过 {@code ORG_INTERNAL}，否则 R04 会在 I19 上线当天被判为「应该删掉」。
 *
 * @author 走进新时代
 */
public enum QlzgLawDomainEnum {

    /**
     * 法律：《资产评估法》。优先级 1，最硬的法源
     */
    LAW("LAW", "法律", 1),

    /**
     * 强制法规：国资、证券等部门的强制性规定。优先级 2
     */
    REGULATION("REGULATION", "强制法规", 2),

    /**
     * 执业准则：中评协发布的评估执业准则。优先级 3
     *
     * <p>🔴 它是 {@code qlzg_standard.law_domain_priority} 的<b>默认值</b>，
     * 即「没说是什么就当成执业准则」—— 那一列的 DEFAULT 3 与此同源。
     */
    STANDARD("STANDARD", "执业准则", 3),

    /**
     * 专业规范：GB/T 等国家标准、行业规范。优先级 4
     *
     * <p>⚠️ 种子脚本里 R10 的法域是它，而 R10 的 {@code clause_ref} 写的是「§7.2 闸 B」
     * —— 那是<b>产品自己的闸口定义</b>，不是外部法源，但在 {@code qlzg_standard_clause}
     * 里同样查不到。I19 的 G-04 要处置这一类（允许含「§」的指针，
     * 或者为闸 A/B/C/D 各建一行 {@code tenant_id=0} 的产品内部规范条款），
     * 两条路都行，但<b>必须选一条</b> —— 不选的结果是 R10 在 I19 上线当天静默失效。
     */
    SPEC("SPEC", "专业规范", 4),

    /**
     * 专家指引：建议性文件（各类资产评估指导意见）。优先级 5
     *
     * <p>🔴 <b>永不升级为 BLOCK</b>，最多 WARN。这是本枚举存在的理由，见类注释
     */
    EXPERT_GUIDE("EXPERT_GUIDE", "专家指引", 5),

    /**
     * 机构内部制度。优先级 6，最低
     *
     * <p>🔴 只有这个法域的规则可以是 {@code tenant_id != 0}（机构自建）。
     * 平台预置的 R01–R48 里只有 R04 用它，而 R04 那行照样是 {@code tenant_id = 0}
     * —— 「编号必须按本所制度来」这件事由平台替所有机构先立一条，机构再改阈值。
     */
    ORG_INTERNAL("ORG_INTERNAL", "机构内部制度", 6);

    private final String domain;
    private final String description;
    private final int priority;

    QlzgLawDomainEnum(String domain, String description, int priority) {
        this.domain = domain;
        this.description = description;
        this.priority = priority;
    }

    public String getDomain() {
        return domain;
    }

    public String getDescription() {
        return description;
    }

    /**
     * §4.7 的优先级，1 最硬、6 最软
     *
     * <p>⚠️ 它<b>不</b>参与任何判定，只用于展示与 I19 的条款排序。
     * 判定用的是 {@link #maxSeverity()} —— 把优先级本身当成上限来比较
     * （{@code if (priority >= 5) 禁 BLOCK}）会让「加第七个法域」这件事
     * 悄悄改变第五个法域的行为。
     */
    public int getPriority() {
        return priority;
    }

    /**
     * 本法域允许的最严一档
     *
     * <p>🔴 配置期校验就是这一句：
     * <pre>{@code
     * if (QlzgRuleSeverityEnum.of(severity).exceeds(domain.maxSeverity())) {
     *     throw exception(REVIEW_RULE_SEVERITY_NOT_ALLOWED);
     * }
     * }</pre>
     * 错误码 1_042_008_013 的文案<b>不带占位符</b>（「法域为『专家指引』的规则不得配 BLOCK …」），
     * 因为被压住的只有 {@link #EXPERT_GUIDE} 一个 —— 一旦有第二个法域被压，
     * 那条文案必须同时改成带占位符的形状，否则用户会看到一句与他的操作无关的话。
     */
    public QlzgRuleSeverityEnum maxSeverity() {
        return this == EXPERT_GUIDE ? QlzgRuleSeverityEnum.WARN : QlzgRuleSeverityEnum.BLOCK;
    }

    /**
     * 这个法域的规则<b>是否必须有</b>一条能在 {@code qlzg_standard_clause} 里查到的外部依据
     *
     * <p>🔴 给 I19 的 G-04（「找不到依据的规则应该删掉」）用的开关。
     * {@link #ORG_INTERNAL} 的定义就是「机构自己的制度」，它<b>没有</b>外部法源，
     * 所以它的 {@code clause_ref} 查不到是正确状态；不跳过它，R04 会被判成孤儿。
     *
     * <p>⚠️ 其余五个法域返回 true 之后，G-04 仍要放过 {@code clause_ref} 含「§」的那一类
     * （见 {@link #SPEC} 的注释）—— 那个判据在 G-04 的实现里，不在本方法里，
     * 因为「什么算方案内部指针」是 I19 的口径，不是法域的口径。
     */
    public boolean requiresExternalClause() {
        return this != ORG_INTERNAL;
    }

    /**
     * 按取值取枚举
     *
     * <p>🔴 认不出来时回落 {@link #LAW}（最硬的一档），与
     * {@link QlzgRuleSeverityEnum#of} 回落 BLOCK、{@link QlzgReviewModeEnum#of}
     * 回落 ENFORCE 是同一条纪律：<b>配置坏了要往严的一侧倒</b>，
     * 因为往软的一侧倒的后果是静默的（全程 200 无异常），
     * 而往严的一侧倒的后果是响亮的（一条规则保存不了，报错指着它自己）。
     *
     * <p>⚠️ 回落 LAW 的副作用是 {@code requiresExternalClause()} 变成 true，
     * 于是一条法域写错的规则会在 I19 被 G-04 判成孤儿 —— 那<b>是想要的</b>：
     * 它逼人去看那条规则的 {@code law_domain} 到底填了什么。
     *
     * <p>⚠️ {@code null} / 空白<b>不</b>回落：{@code law_domain} 是 {@code NOT NULL} 列，
     * 读到空只可能是数据被写坏了，调用方自己判空后响亮地失败。
     */
    public static QlzgLawDomainEnum of(String domain) {
        for (QlzgLawDomainEnum value : values()) {
            if (Objects.equals(value.domain, domain)) {
                return value;
            }
        }
        return LAW;
    }

}
