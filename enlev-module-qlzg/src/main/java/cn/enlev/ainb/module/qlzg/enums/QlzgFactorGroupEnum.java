package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code qlzg_category.param_schema} 里因素项的 {@code factor_group} 键
 *
 * <p>它是报告「可比因素比较及修正表」的<b>分组小标题</b>那一层。整张表是三层：
 * <pre>
 *   类别（5，= {@code chain_param_key}，各出一行「合计」）
 *     └─ 分组（本枚举，各出一行小标题）
 *          └─ 因素项（53，各出一行取值与系数）
 * </pre>
 *
 * <h3>🔴 九个取值，而类别只有五个 —— 这个不对称是照参照件抄的，不是配错了</h3>
 * 参照件（{@code 住宅测算表.xlsx} 的「住宅比较法」那张 sheet）里，
 * <b>只有</b>区位状况与实物状况两个类别在纸上分了组：
 * 区位分「位置状况 / 交通状况 / 环境状况 / 外部配套设施」四组（15 项），
 * 实物分「土地实物状况 / 建筑物实物状况」两组（5 + 20 项）；
 * 而交易情况（1 项）、市场状况（2 项）、权益状况（10 项）三个类别
 * 的因素项<b>直接挂在类别下面</b>，纸上没有中间那一行。
 * 所以这三个类别各自只有一个分组，与类别一一对应。
 *
 * <h3>🔴 渲染规则：一个类别下只有一个分组时，【不要】出小标题行</h3>
 * 判据是「该 {@code chain_param_key} 下出现了几个不同的 {@code factor_group}」，
 * 多于一个才出小标题。这条规则让纸上恰好是参照件那个形状：
 * <ul>
 *   <li>交易情况修正 → 1 个分组（{@link #TRANSACTION}）→ 无小标题，1 行因素；</li>
 *   <li>区位状况调整 → 4 个分组 → 4 行小标题，15 行因素；</li>
 *   <li>实物状况调整 → 2 个分组（{@link #LAND} / {@link #BUILDING}）→ 2 行小标题，25 行因素。</li>
 * </ul>
 * 🔴 不做这条判断的后果是<b>纯视觉的</b>，但很难看：交易情况那一栏会先印一行
 * 小标题「交易情况」、紧接着印一行因素「交易情况」、再印一行合计「交易情况修正合计」——
 * 三行里两行是同四个字。而它不报错，只有把报告打出来才看得见。
 *
 * <h3>🔴 为什么是<b>闭合</b>枚举，而不是让品类自己写分组名</h3>
 * 与 {@link QlzgParamTypeEnum} / {@link QlzgParamScopeEnum} 同一条理由：
 * 它是一个<b>渲染器必须认识</b>的结构角色，不是一段自由文本（自由文本那一份叫 {@code label}）。
 * 放开成自由文本的话，一个手误（{@code LOCATION_POSITON}）的后果是
 * 那一组因素在纸上<b>没有小标题</b>、或者渲染器认不出来而把码本身印给客户 ——
 * 两种都不报错，而这张表要归档 30 年。
 * 所以 {@code QlzgCategoryServiceImpl#parseParamSchema} 见到不认识的码
 * 直接抛 {@code CATEGORY_SCHEMA_INVALID}：那不是数据错，是品类定义错。
 *
 * <h3>🔴 分组数（9）与修正链步数（5）不相等，这是<b>必须</b>的</h3>
 * {@link #LAND} 与 {@link #BUILDING} <b>都</b>归到 {@code adj_physical} 这一步。
 * 若把两边都写成五个取值（让分组与步一一对应），
 * 「土地 5 项 + 建筑物 20 项」就会各自算出一个类别合计，
 * 于是实物修正被<b>施加两次</b>（两个 {@code ChainStep} 各带一个系数），
 * 而连乘积仍在 R34 的 {@code [0.6, 1.6]} 之内 —— <b>不报错</b>，只是评估值偏低约 4%。
 * 详见 {@code QlzgParamSchemaItem#getChainParamKey()} 的注释。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgFactorGroupEnum {

    /** 交易情况（类别 {@code adj_transaction}，1 项） */
    TRANSACTION("TRANSACTION", "交易情况"),

    /** 市场状况（类别 {@code adj_market_time}，2 项） */
    MARKET_TIME("MARKET_TIME", "市场状况"),

    /** 权益状况（类别 {@code adj_equity}，10 项） */
    EQUITY("EQUITY", "权益状况"),

    /** 区位·位置状况（类别 {@code adj_location}，6 项） */
    LOCATION_POSITION("LOCATION_POSITION", "位置状况"),

    /** 区位·交通状况（类别 {@code adj_location}，4 项） */
    LOCATION_TRAFFIC("LOCATION_TRAFFIC", "交通状况"),

    /** 区位·环境状况（类别 {@code adj_location}，3 项） */
    LOCATION_ENVIRONMENT("LOCATION_ENVIRONMENT", "环境状况"),

    /** 区位·外部配套设施（类别 {@code adj_location}，2 项） */
    LOCATION_FACILITY("LOCATION_FACILITY", "外部配套设施"),

    /**
     * 实物·土地实物状况（类别 {@code adj_physical}，5 项）
     *
     * <p>🔴 与 {@link #BUILDING} 共用同一步修正链，见类注释最后一段
     */
    LAND("LAND", "土地实物状况"),

    /**
     * 实物·建筑物实物状况（类别 {@code adj_physical}，20 项）
     *
     * <p>🔴 与 {@link #LAND} 共用同一步修正链，见类注释最后一段
     */
    BUILDING("BUILDING", "建筑物实物状况"),
    ;

    private final String group;
    private final String label;

    public static QlzgFactorGroupEnum of(String group) {
        for (QlzgFactorGroupEnum item : values()) {
            if (item.group.equals(group)) {
                return item;
            }
        }
        return null;
    }

}
