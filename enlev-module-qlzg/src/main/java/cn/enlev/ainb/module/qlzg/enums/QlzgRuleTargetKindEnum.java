package cn.enlev.ainb.module.qlzg.enums;

import java.util.Objects;

/**
 * 复核规则的判定目标 —— FIELD / SECTION / REPORT / CALC
 *
 * <h3>🔴 它决定的只有一件事：命中之后「定位」按钮往哪跳</h3>
 * 不参与判定、不影响 {@code severity}、不影响闸 C。
 * {@code qlzg_review_run} 的两个锚点列（{@code section_code} / {@code field_key}）
 * 由它决定<b>该不该填</b>：
 * <ul>
 * <li>{@link #FIELD} → 必填 {@code field_key}，工作台跳到报告编辑器并把那一格标红；</li>
 * <li>{@link #SECTION} → 必填 {@code section_code}，跳到那一节；</li>
 * <li>{@link #CALC} → <b>两个锚点列都不填</b>，跳到测算页（一份报告的测算只有一个入口，
 *     不需要锚点就能定位）；</li>
 * <li>{@link #REPORT} → 都不填，也不跳（「整份报告缺签章」这类命中没有更小的落点）。</li>
 * </ul>
 *
 * <h3>🔴 为什么它值得是一个枚举而不是一个 {@code String}</h3>
 * 因为「该不该填锚点」这件事如果散在渲染层，就会变成
 * {@code if (run.getFieldKey() != null) 显示定位按钮} ——
 * 那个判据在 {@code CALC} 上恒假，于是 16 条 CALC 类规则（种子脚本里最多的一类）
 * 在工作台上<b>全都没有定位入口</b>，而它们本该跳测算页。
 * 现象是「按钮少了」，没有异常、没有日志，审代码也看不出来。
 * 把「落点在哪」写进枚举，渲染层只需要问一句 {@link #anchor()}。
 *
 * @author 走进新时代
 */
public enum QlzgRuleTargetKindEnum {

    /**
     * 落到具体字段：锚点是 {@code qlzg_review_run.field_key}
     */
    FIELD("FIELD", "字段", Anchor.FIELD_KEY),

    /**
     * 落到具体章节：锚点是 {@code qlzg_review_run.section_code}
     */
    SECTION("SECTION", "章节", Anchor.SECTION_CODE),

    /**
     * 落到测算：无锚点列，工作台直接跳测算页
     */
    CALC("CALC", "测算", Anchor.CALC_PAGE),

    /**
     * 落到整份报告：无锚点，工作台不显示定位入口
     *
     * <p>🔴 它是 {@code target_kind} 列的 {@code NOT NULL DEFAULT 'REPORT'}，
     * 也是 {@link #of} 认不出取值时的回落 —— 两者同源，改一处要改另一处。
     */
    REPORT("REPORT", "报告", Anchor.NONE);

    /**
     * 命中之后往哪跳
     *
     * <p>🔴 刻意是一个独立的内部枚举，而不是让 {@code QlzgRuleTargetKindEnum}
     * 直接背一个 {@code String} 列名：列名会被拼进 SQL 或错误信息，
     * 而「跳测算页」压根没有对应的列 —— 用一个枚举把「有列 / 没列 / 跳别处」
     * 三种情况区分开，消费侧就不必再判 null。
     */
    public enum Anchor {

        /**
         * 读 {@code field_key}，跳报告编辑器
         */
        FIELD_KEY,

        /**
         * 读 {@code section_code}，跳章节
         */
        SECTION_CODE,

        /**
         * 不读锚点列，跳测算页
         */
        CALC_PAGE,

        /**
         * 没有落点，工作台不显示定位入口
         */
        NONE
    }

    private final String kind;
    private final String description;
    private final Anchor anchor;

    QlzgRuleTargetKindEnum(String kind, String description, Anchor anchor) {
        this.kind = kind;
        this.description = description;
        this.anchor = anchor;
    }

    public String getKind() {
        return kind;
    }

    public String getDescription() {
        return description;
    }

    public Anchor anchor() {
        return anchor;
    }

    /**
     * 命中行<b>必须</b>带锚点列，否则工作台给不出落点
     *
     * <p>🔴 这是引擎侧的自检依据：一条 {@code FIELD} 类规则命中了、
     * 而 {@code field_key} 是空的，说明 <b>loader 没把这个事实的归属交出来</b> ——
     * 那是一次数据缺陷，不是「这条规则不需要锚点」。
     * 此时引擎应当照常落库（拦下一次命中会让评估师以为没问题），
     * 但在 {@code hit_detail} 里记一句「锚点缺失」，让工作台显示成不可点。
     */
    public boolean requiresAnchor() {
        return anchor == Anchor.FIELD_KEY || anchor == Anchor.SECTION_CODE;
    }

    /**
     * 按取值取枚举
     *
     * <p>🔴 认不出来时回落 {@link #REPORT}，<b>刻意不</b>套用
     * {@link QlzgRuleSeverityEnum#of} / {@link QlzgLawDomainEnum#of} 那条
     * 「往严的一侧倒」的纪律 —— 那一侧在本枚举上不存在：
     * {@code target_kind} 不是闸口，只是一个跳转提示。
     * 回落 {@link #FIELD} 的后果是工作台显示一个点了没反应的「定位」按钮
     * （因为 {@code field_key} 是空的），比「没有定位入口」更坏。
     *
     * <p>⚠️ {@code null} / 空白同样回落 {@link #REPORT}：
     * 这一列有 {@code NOT NULL DEFAULT}，所以库里的空值只可能是手工 INSERT 造成的，
     * 而为一行手工数据让整次复核运行 FAILED，代价与收益不成比例。
     */
    public static QlzgRuleTargetKindEnum of(String kind) {
        for (QlzgRuleTargetKindEnum value : values()) {
            if (Objects.equals(value.kind, kind)) {
                return value;
            }
        }
        return REPORT;
    }

}
