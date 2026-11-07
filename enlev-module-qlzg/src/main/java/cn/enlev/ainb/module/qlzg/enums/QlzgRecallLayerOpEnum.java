package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 召回层的算子：{@code qlzg_category.case_recall_layers[].op}（§11.2.1）
 *
 * <h3>🔴 {@code op} 是<b>计算</b>的名字，不是<b>列</b>的名字，所以它才是分派的键</h3>
 * 六层里有四层的计算彼此不同：等值比较、按比例区间、按基准日往前推月数、球面距离。
 * 一个「按 {@code field} 名反射读列」的通用引擎做不出后三种 ——
 * 它拿不到「跟谁比」（比例要跟<b>标的</b>的面积比、月数要跟<b>基准日</b>比、
 * 距离要跟<b>标的</b>的经纬度比），也拿不到「比出来的数落在哪一档」。
 * 所以口径是：<b>{@code op} 决定怎么算，{@code field} 决定读哪个事实</b>，
 * 两者各管一半，都不是冗余。
 *
 * <h3>🔴 这四个值同时是「引擎认不认得这一层」的判据</h3>
 * 有人往 {@code case_recall_layers} 里加第七层（例如「建成年份 ±5 年」）时，
 * 若 {@code op} 不在本枚举里，解析当场报 {@code CATEGORY_SCHEMA_INVALID}
 * 并带上品类码与那个 op —— 🔴 这是刻意的<b>硬失败</b>，不是「忽略掉继续跑」：
 * 忽略的后果是「品类定义里写了第七层、召回结果里它从来没生效过」，
 * 而界面上看不出任何差别（召回照样返回一批案例），
 * 只有当某家机构发现自己配的那一层不起作用时才会去查，
 * 而那通常是在一份报告被质询之后。
 *
 * <p>⚠️ 反过来，<b>层号与 {@code hard} 标记不是判据</b>：
 * 前三层的硬过滤是 {@code QlzgCaseMapper#selectRecallCandidates} 里写死的 SQL
 * （只有写死的 WHERE 才用得上索引），所以 JSON 里把第 2 层的 {@code hard} 改成 {@code false}
 * <b>不会</b>让用途变成软过滤。这一条限制写在 {@link #EQ} 的注释里，
 * 因为 {@code EQ} 正是那三层用的算子。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgRecallLayerOpEnum {

    /**
     * 等值比较
     *
     * <p>🔴 第 1–3 层用它，而这三层的 SQL 是<b>写死</b>的：
     * {@code city_code} / {@code purpose} / {@code right_type} 三列各一个 {@code =}，
     * 参数为空则跳过该层。JSON 里改 {@code hard} 或改 {@code field} 都不会改变这一点 ——
     * 能从任意 JSON 拼出 WHERE 的引擎只有两种做法：拼字符串（注入面）
     * 或者一个大 switch（那与写死没有区别，只是多绕一层）。
     * 本模块取「写死 + JSON 只做文档与阈值」，并把这句话写在能被看见的地方。
     */
    EQ("EQ", "等值", null),

    /**
     * 按比例区间：{@code |案例值 − 标的值| ≤ 标的值 × ratio}（第 4 层，面积 ±30%）
     *
     * <p>🔴 阈值读 {@code ratio}。实现上<b>不做除法</b>：
     * {@code diff.abs().compareTo(base.multiply(ratio))} 与
     * {@code diff / base <= ratio} 等价（{@code base > 0}），
     * 而前者不涉及小数位与舍入模式 —— §11.2.4 要求「两次跑分数必须一致」，
     * 一个 {@code divide} 就要多定一个 scale 与一个 {@code RoundingMode}，
     * 两处口径漂了会得到「同一批案例两次跑名次不同」。
     */
    BETWEEN_RATIO("BETWEEN_RATIO", "按比例区间", "ratio"),

    /**
     * 时点窗：{@code 案例成交日期 ≥ 评估基准日 − months 个月}（第 5 层，默认 12 个月）
     *
     * <p>🔴 阈值读 {@code months}。基准日取自 {@code qlzg_project.base_date}，
     * <b>不是</b>「今天」：用今天的话，同一批案例的召回结果会随点击日期漂移，
     * 而 D5 的验收是「同输入两次跑结果一致」——「同输入」必须包含时间。
     */
    GE_MONTHS_BEFORE_BASE("GE_MONTHS_BEFORE_BASE", "基准日往前推月数", "months"),

    /**
     * 球面距离 ≤ meters（第 6 层，默认 3 km）
     *
     * <p>🔴 阈值读 {@code meters}。算子名沿用 MySQL 8 的 {@code ST_Distance_Sphere}
     * 是因为 §11.2.1 的原文用的就是它，但<b>实现是在 Java 侧算 haversine</b>：
     * 200 条候选逐条发一个 {@code SELECT ST_Distance_Sphere(...)} 是 200 次往返，
     * 而 §15.4 的性能验收是「1 万条量级 ≤ 800 ms」。
     * 两者用的是同一个 WGS84 球体模型，差异在小数点后若干位，
     * 而这一层的档位是 1 km / 2 km / 3 km —— 差不到一米不影响落档。
     */
    ST_DISTANCE_SPHERE("ST_DISTANCE_SPHERE", "球面距离", "meters"),
    ;

    private final String op;
    private final String description;

    /**
     * 这一层的阈值键名；{@code null} 表示不需要阈值（{@link #EQ}）
     *
     * <p>🔴 存在的唯一理由是<b>让解析器能通用地校验「软层缺阈值」</b>：
     * 第 4 层漏写 {@code ratio} 时，若不校验，实现会读到 {@code null} 并
     * 「按没有这一层处理」—— 于是面积窗静默失效，召回里混进 300 ㎡ 的 case
     * 去比一套 89 ㎡ 的住宅，而打分表的面积档全部落 0，
     * <b>名次仍然是对的</b>（其他项照样加分），只是候选集里多了一批不可比的案例。
     */
    private final String thresholdKey;

    public static QlzgRecallLayerOpEnum of(String op) {
        for (QlzgRecallLayerOpEnum item : values()) {
            if (item.op.equals(op)) {
                return item;
            }
        }
        return null;
    }

}
