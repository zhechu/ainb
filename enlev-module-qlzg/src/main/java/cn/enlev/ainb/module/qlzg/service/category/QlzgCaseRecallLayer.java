package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.module.qlzg.enums.QlzgRecallLayerOpEnum;
import lombok.Data;

import java.math.BigDecimal;

/**
 * {@code qlzg_category.case_recall_layers[]} 的形状（§11.2.1 六层召回）
 *
 * <h3>🔴 {@link #field} 读的是<b>事实键</b>，不是 {@code qlzg_case} 的列名</h3>
 * 两个命名空间<b>刻意不同</b>，因为六层里有三个事实压根没有对应的案例列：
 * <table border="1">
 *   <tr><th>事实键</th><th>标的侧取自</th><th>案例侧取自</th></tr>
 *   <tr><td>{@code usage}</td><td>{@code attrs.usage}</td><td>列 {@code purpose}</td></tr>
 *   <tr><td>{@code geo_location}</td><td>{@code attrs.geo_location}</td><td>列 {@code location}</td></tr>
 *   <tr><td>{@code floor_band}</td><td>由 {@code attrs.floor_no} 与 {@code attrs.total_floor} 推</td>
 *       <td>由列 {@code floor_info} 的原文推（只认「层/总层」这一种写法，其余记 SKIP）</td></tr>
 * </table>
 * 事实键的正本清单在 {@code QlzgCaseRecallFacts}。
 * 🔴 若把 {@code field} 当成列名去反射读 {@code QlzgCaseDO}，
 * 上面三个会读到 {@code null} —— 而 {@code null} 在打分器里的含义是「这一项不可比，0 分」，
 * 于是「用途」「距离」「楼层段」三项<b>恒为 0</b>，不报错、名次看着也还合理，
 * 只有 {@code score_detail} 里三行 SKIP 是唯一线索。
 *
 * <h3>🔴 {@link #hard} 与 {@link #layer} 是<b>文档</b>，不是开关</h3>
 * 前三层的硬过滤写死在 {@code QlzgCaseMapper#selectRecallCandidates} 的 SQL 里
 * （只有写死的 WHERE 用得上索引），后三层的阈值由 {@link #op} 分派后从本对象读。
 * 所以把某一层的 {@code hard} 从 {@code true} 改成 {@code false} <b>不会</b>有任何效果，
 * 把 {@code layer} 从 2 改成 7 也不会。这一条限制的正本写在
 * {@link QlzgRecallLayerOpEnum#EQ} 的注释里。
 *
 * <p>⚠️ 由此，本对象<b>真正被读的</b>只有 {@code op} 与它对应的那一个阈值
 * （{@code ratio} / {@code months} / {@code meters}）。其余四个键存在的理由是
 * 「品类定义要能被人读懂」—— 一份只有阈值没有说明的 JSON，
 * 三年后没人记得 {@code 0.30} 是哪一层的。
 *
 * @author 走进新时代
 */
@Data
public class QlzgCaseRecallLayer {

    /** 层号，1–6。🔴 文档用途，见类注释 */
    private Integer layer;

    /** 事实键，见类注释里的命名空间对照表 */
    private String field;

    /** 算子，取值见 {@link QlzgRecallLayerOpEnum} */
    private String op;

    /** 是否硬过滤。🔴 文档用途，见类注释 */
    private Boolean hard;

    /** {@link QlzgRecallLayerOpEnum#BETWEEN_RATIO} 的阈值，如 {@code 0.30} = ±30% */
    private BigDecimal ratio;

    /** {@link QlzgRecallLayerOpEnum#GE_MONTHS_BEFORE_BASE} 的阈值，如 {@code 12} */
    private Integer months;

    /** {@link QlzgRecallLayerOpEnum#ST_DISTANCE_SPHERE} 的阈值，如 {@code 3000} */
    private Integer meters;

    /** 这一层的说明，进不了任何计算，只给人看 */
    private String note;

    public QlzgRecallLayerOpEnum opEnum() {
        return QlzgRecallLayerOpEnum.of(op);
    }

    /**
     * 取这一层的阈值，按 {@link #opEnum()} 分派到那三个键之一
     *
     * <p>🔴 返回 {@code BigDecimal} 而不是 {@code Object}：三个阈值的类型不同
     * （比例是小数、月数与米数是整数），但消费方拿到手之后做的都是
     * 「与另一个 BigDecimal 比大小」，统一成 {@code BigDecimal} 之后
     * 就不需要在三处各写一次类型判断 —— 而漏掉一处的表现是
     * 「这一层的阈值永远读成 null，于是这一层永远不生效」。
     *
     * @return 没有阈值的算子（{@link QlzgRecallLayerOpEnum#EQ}）返回 {@code null}
     */
    public BigDecimal threshold() {
        QlzgRecallLayerOpEnum opEnum = opEnum();
        if (opEnum == null) {
            return null;
        }
        return switch (opEnum) {
            case EQ -> null;
            case BETWEEN_RATIO -> ratio;
            case GE_MONTHS_BEFORE_BASE -> months != null ? BigDecimal.valueOf(months) : null;
            case ST_DISTANCE_SPHERE -> meters != null ? BigDecimal.valueOf(meters) : null;
        };
    }

}
