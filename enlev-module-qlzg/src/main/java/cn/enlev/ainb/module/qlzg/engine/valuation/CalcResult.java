package cn.enlev.ainb.module.qlzg.engine.valuation;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 一个 {@code ValuationMethod} 算完之后的<b>全部</b>输出
 *
 * <h3>🔴 本类<b>不</b>是 {@code output_snapshot}，它是装配 {@code output_snapshot} 的原料</h3>
 * 方法实现返回一个类型化的结果，由 {@code QlzgCalcEngineServiceImpl} 负责
 * 把它拼成 {@code LinkedHashMap} 再落库。
 * 🔴 这个分工是刻意的：让方法自己拼 JSON 的话，四个方法各拼一份，
 * 键名会变成四份需要维护的口径（{@code result_value} 还是 {@code resultValue}
 * 还是 {@code value}），而 I5 的事实装载器要按<b>一个</b>键名去读
 * {@code calc.*} 那一批事实（R08–R11、R31–R36 全读它）。
 *
 * <h3>🔴 {@link #steps} 是<b>有序</b>的，且落库时必须是 JSON <b>数组</b>不是对象</h3>
 * {@code QlzgCalculationDO#outputSnapshot} 的注释把这条写死了：
 * MySQL 的 {@code json} 列会按键长升序重排<b>对象</b>的键，而数组不重排；
 * 修正链五步连乘，换了顺序结果不同，而 R34 判的就是那个连乘积。
 *
 * @author 走进新时代
 */
@Data
@Builder
public class CalcResult {

    /**
     * 该方法得出的评估值。🔴 精度 {@link QlzgCalcNumbers#RESULT_SCALE}（2 位），
     * 与 {@code qlzg_calculation.result_value} 的 {@code decimal(24,2)} 对齐。
     * <b>只在装配结果时舍入这一次</b>，链路中间一律用 {@code INTERMEDIATE_SCALE}
     */
    private BigDecimal resultValue;

    /**
     * 单价，可空（成本法与假设开发法通常没有「单价」这个中间量）
     *
     * <p>🔴 <b>不</b>由 {@code resultValue} 除以面积自动算：单价的口径
     * （建筑面积 / 套内面积 / 占地面积）随品类变，而分母取错的表现是「单价差 20%」，
     * 在报告上看不出任何异常。由方法按 {@code area_type} 声明的口径算。
     */
    private BigDecimal unitPrice;

    /** 区间上界，可空。🔴 与 {@link #resultValueLower} 必须同时有或同时无 */
    private BigDecimal resultValueUpper;

    /** 区间下界，可空，见 {@link #resultValueUpper} */
    private BigDecimal resultValueLower;

    /**
     * 算式文本，进 {@code qlzg_provenance.formula_text}
     *
     * <p>🔴 恒非空。「你重算一遍给我看」是质询现场的标准动作，
     * 而回答它靠的是这句话不是那个数。
     */
    private String formulaText;

    /** 有序的中间步骤，见类注释 */
    private List<Step> steps;

    /**
     * 附加披露，🔴 必须是 {@code LinkedHashMap}
     *
     * <p>放的是「不影响算式但必须留痕」的话，例如成本法的
     * 「土地部分未计入，理由是本标的为划拨用地，土地价值由基准地价法另行测算」。
     * 🔴 用 map 而不是往 {@link #formulaText} 里追加：披露是<b>给人读的整句</b>，
     * 算式是<b>给机器核对的表达式</b>，混在一起的话 I3-e 的计算成果表
     * 没法把披露单独放到「参数依据」那个 sheet 上。
     */
    private Map<String, Object> disclosures;

    /**
     * 一步中间过程
     *
     * @param stepOrder   步序，从 1 开始，🔴 不可重复
     * @param code        步码，例如 {@code adj_location}、{@code unit_price_average}
     * @param label       中文名，进报告
     * @param formulaText 这一步的算式
     * @param output      这一步之后的值，🔴 精度 {@link QlzgCalcNumbers#INTERMEDIATE_SCALE}
     */
    public record Step(int stepOrder,
                       String code,
                       String label,
                       String formulaText,
                       BigDecimal output) {
    }

}
