package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 打分档位的判据算子：{@code qlzg_category.case_score_weights.items[].tiers[].when}（§11.2.4）
 *
 * <h3>🔴 档位是<b>有序</b>数组，命中即取第一个满足的档，全部不满足取 0</h3>
 * 这一条不是实现细节，是打分表能<b>被改</b>的前提：
 * 「时点差 ≤ 90 天 +20 / ≤ 180 天 +12 / ≤ 365 天 +5 / 更久 0」这四档，
 * 若写成四个并列的 {@code if} 而不是一个有序数组，则改档位要改 Java 代码；
 * 写成数组之后，一家机构要把 90 天档从 20 分调到 15 分，只是改一行 JSON。
 * 而 §11.2.4 明写「权重整张表存 {@code case_score_weights}，不硬编码」——
 * 理由是不同城市的可比性侧重不同（一线同小区权重更高，三四线辖区权重更高）。
 *
 * <p>🔴 「有序 + 取第一个满足」意味着<b>档必须从严到宽排</b>。
 * 若有人把 365 天那一档挪到 90 天之前，则所有 90 天内的案例都只拿 5 分 ——
 * 而这个错误<b>不会报错、不会让名次翻转</b>（每一条都同样少拿分），
 * 只会让 {@code total_max} 与实际得分的比值悄悄变小。
 * 所以 {@code QlzgCategoryServiceImpl} 在解析时对 {@code LE_*} 三族
 * 各做一次<b>单调性校验</b>：同一族里的 {@code value} 必须递增，否则报
 * {@code CATEGORY_SCHEMA_INVALID} 并指出是哪一项。
 *
 * <h3>🔴 八个算子里有两个是「同一件事的两个写法」，刻意都收</h3>
 * {@link #NOT_NULL} 与 {@link #TRUE} 的求值完全相同（案例侧那个布尔事实为真即命中）。
 * 保留两个名字是因为 §11.2.4 的原文就是这么写的：
 * 「做低已还原 +5」判的是 {@code real_price_restored} <b>非空</b>，
 * 「is_verified=true +10」判的是那一列<b>为真</b>。
 * 合成一个名字的话，种子脚本里就必须改写原文的措辞，
 * 而下一个人对着 §11.2.4 逐条核对时会以为漏了一项。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgScoreTierOpEnum {

    /**
     * 两侧文本相等（同小区 +40 / 辖区相同 +20 / 朝向 +5 / 装修 +5 / 权利性质 +10）
     *
     * <p>🔴 比较前两侧都 trim，但<b>刻意不做任何进一步的归一化</b>
     * （不转小写、不去括号、不去空格）：小区名的「万科城市花园」与「城市花园(万科)」
     * 是两种写法，把它们判成相同需要一份别名字典，而中国小区名没有权威字典
     * （见 {@code QlzgCaseMapper#selectCommunityNameSuggestions} 的注释）。
     * 判不相等的代价是<b>少拿 40 分</b>，而判相等的代价是
     * R03「地名 / 小区名一致」会放过一个真的写错的地名 —— 后者更坏。
     *
     * <p>⚠️ 任一侧为空则整项<b>不可比</b>（{@code score_detail} 记 SKIP 与原因），
     * 而不是「两个空值相等 → 加 40 分」。
     */
    EQ("EQ", "两侧相等"),

    /**
     * 案例侧的文本落在档位给的清单里（来源可靠 +8：{@code API} / {@code DISCLOSURE}）
     *
     * <p>🔴 {@code MANUAL} 刻意不在这张清单里：手动录入的案例走 R47 的强制披露，
     * 不给来源加分。给了的话，「有披露文本」与「来源可靠」就成了同一件事的两次奖励。
     */
    IN("IN", "落在清单里"),

    /** 天数 ≤ {@code value}（时点差 +20 / +12 / +5） */
    LE_DAYS("LE_DAYS", "天数不超过"),

    /** 比例 ≤ {@code value}（面积差 +15 / +8 / +3） */
    LE_RATIO("LE_RATIO", "比例不超过"),

    /** 米数 ≤ {@code value}（空间距离 +15 / +10 / +5） */
    LE_METERS("LE_METERS", "米数不超过"),

    /** 案例侧那个事实非空（做低已还原 +5）。求值同 {@link #TRUE}，见类注释 */
    NOT_NULL("NOT_NULL", "非空"),

    /** 案例侧那个布尔事实为真（已核实 +10）。求值同 {@link #NOT_NULL}，见类注释 */
    TRUE("TRUE", "为真"),

    /**
     * 兜底档，恒命中（「更久 0」/「更远 0」）
     *
     * <p>🔴 必须排在<b>最后</b>：它恒命中，排在前面会让后面所有档永远轮不到。
     * 这一条由 {@code QlzgCategoryServiceImpl} 的解析校验拦下
     * （{@code ELSE} 出现在非末位即报 {@code CATEGORY_SCHEMA_INVALID}）。
     *
     * <p>⚠️ 「整项不可比」时<b>不走</b> {@code ELSE}：标的没填建筑面积时，
     * 面积档要记 SKIP 与原因，而不是「命中 ELSE 档，0 分」。
     * 两者的分数一样，而 {@code score_detail} 的用途是让评估师在质询现场
     * 答出「为什么这条排第一」——「因为标的没填面积所以这一项没法比」
     * 与「因为面积差超过 30% 所以这一项 0 分」是两句完全不同的话。
     */
    ELSE("ELSE", "兜底"),
    ;

    private final String op;
    private final String description;

    public static QlzgScoreTierOpEnum of(String op) {
        for (QlzgScoreTierOpEnum item : values()) {
            if (item.op.equals(op)) {
                return item;
            }
        }
        return null;
    }

}
