package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 成新率的三种算法：{@code qlzg_category.param_schema} 里
 * {@code condition_rate_method} 那一项的 {@code options}
 *
 * <p>三个值来自成本法的执业惯例，种子（脚本 06）里就是这三个。
 * 🔴 R44 判的是「选了 {@link #OBSERVE} 却没有观察记录」这类<b>方法与依据不匹配</b>，
 * 所以这三档不只是下拉框的选项，它们是 R44 的判定输入。
 *
 * <h3>🔴 三档要求的<b>输入不一样</b>，这件事必须由枚举说出来</h3>
 * {@link #YEAR} 要「已使用年限 + 经济寿命」，
 * {@link #OBSERVE} 要「评估师直接给的成新率」，
 * {@link #RESTORATION_COST} 要「修复费用」。
 * 三份输入里<b>只有一份</b>会被用到，另外两份为 {@code null} 是正常的。
 * 若把「哪个输入必需」写在 {@code BuildingCostBasisResolver} 的 if 里，
 * 前端就无从知道选了 {@link #OBSERVE} 该放开哪个输入框 ——
 * 而它会三个都放开，评估师填了两个、第三个空着，
 * 得到的错误是「缺少必需输入：restoration_cost」，可他选的是观察法。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgConditionRateMethodEnum {

    /**
     * 年限法：成新率 = 1 − 已使用年限 / 经济寿命
     *
     * <p>🔴 已使用年限 = {@code base_date} 的年份 − {@code built_year}，
     * <b>不是</b>「今年 − 建成年」。用「今年」的话同一份输入在跨年后跑出不同结果，
     * 而 D5 明令时间只从 {@code base_date} 取。
     */
    YEAR("YEAR", "年限法"),

    /**
     * 观察法：评估师现场勘察后直接给出成新率
     *
     * <p>🔴 这一档<b>没有算式可查</b>，与
     * {@code QlzgCombineTypeEnum#PROFESSIONAL_JUDGMENT} 是同一种处境 ——
     * 它的全部证据是那句观察记录。R44 盯的就是它。
     */
    OBSERVE("OBSERVE", "观察法"),

    /**
     * 修复费用法：成新率 = 1 − 修复费用 / 重置成本
     *
     * <p>🔴 分母是<b>重置成本总额</b>（单价 × 面积），不是重置成本单价。
     * 用单价的话成新率会变成一个远小于 0 的数（例如 1 − 30000/2500 = −11），
     * 而它是一个负数不是 {@code null}，会一路乘进建筑物价值里，
     * 最后得到一个负的评估值 —— 报告上写着「-1,234,567.00 元」。
     */
    RESTORATION_COST("RESTORATION_COST", "修复费用法"),
    ;

    private final String method;
    private final String description;

    public static QlzgConditionRateMethodEnum of(String method) {
        for (QlzgConditionRateMethodEnum item : values()) {
            if (item.method.equals(method)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 🔴 本档需要哪一个<b>额外</b>输入非空
     *
     * <p>三档共用的输入是 {@code replacement_cost}（重置成本单价，PARAM）与
     * {@code building_area}（建筑面积，SUBJECT_ATTR）—— 它们在种子（脚本 06）里就有。
     * 本方法返回的是<b>各档独有</b>的那一个：
     * <ul>
     *   <li>{@code economic_life}（PARAM）—— 脚本 06 就有；</li>
     *   <li>{@code observed_condition_rate}（SUBJECT_ATTR）—— 由增量脚本 16 补声明；</li>
     *   <li>{@code restoration_cost}（SUBJECT_ATTR）—— 由增量脚本 16 补声明。</li>
     * </ul>
     *
     * <h4>🔴 后两个键曾在 I3-c 被<b>刻意不声明</b>，那个决定已经改判，理由要留在这里</h4>
     * 当时的说法是「它们是标的级的一次性观察结论，该由谁填、填在标的属性还是资料里、
     * 要不要挂佐证文件，§11.20 都没定」。这个判断错在<b>把 §11.20 当成了这些键的归属</b>：
     * §11.20 讲的是机构自定义的 ext 字段，而这两个键是<b>平台级</b>的品类声明，
     * 归属由 {@code param_schema} 的 {@code scope} 键说清楚 —— {@code SUBJECT_ATTR}，
     * 也就是评估师在标的属性表单里填，与 {@code building_area} 同一条路径。
     * 「佐证挂在哪」也不是未定口径：{@link #OBSERVE} 的证据是查勘记录，
     * 而 {@code material_checklist} 里的 {@code SURVEY_RECORD} 本来就是 required 项，
     * R44 判「方法与依据不匹配」查的正是那一条，不需要给这个键单开一个附件列。
     *
     * <p>🔴 不声明的实际后果比「多一个诚实的报错」重得多，是<b>整档死路</b>：
     * 标的属性表单由 {@code param_schema(SUBJECT_ATTR)} 驱动，没声明就没有输入框；
     * 而绕过界面直接 POST 也会被 {@code QlzgSubjectAttrsProcessor} 第 2 步拦下
     * （「入参有、schema 里没有、值非空 → SUBJECT_ATTR_INVALID」）。
     * 于是 {@link #OBSERVE} 与 {@link #RESTORATION_COST} 永远走不到 Resolver，
     * 而种子把三个值都写进了 {@code condition_rate_method} 的 {@code options} ——
     * 一个下拉框里三分之二的选项点了必然失败，这属于 I6 说的「退化形态」，
     * 而退化形态的第一要求是<b>自己说清楚自己关掉了</b>，不是让用户去撞一句
     * 「缺少必需输入：observed_condition_rate」然后以为是自己没填对。
     *
     * <p>写在枚举上而不是散在 Resolver 的 if 里，理由与
     * {@code QlzgCombineTypeEnum#requiresWeights()} 同一条：
     * 「选了 X 就必须给 Y」这句话有<b>三个</b>消费方 ——
     * Resolver 的校验、前端的表单必填标记、计算成果表的参数依据 sheet。
     * 🔴 第四个消费方是脚本 16 那类<b>种子声明</b>：三档各自的键名一旦改动，
     * 品类 schema 里那一项要跟着改，而这两处没有任何编译期联系。
     */
    public String requiredInputKey() {
        return switch (this) {
            case YEAR -> "economic_life";
            case OBSERVE -> "observed_condition_rate";
            case RESTORATION_COST -> "restoration_cost";
        };
    }

}
