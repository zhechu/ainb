package cn.enlev.ainb.module.infra.controller.admin.metering.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 资源配额（含单价）的新建 / 修改 Request VO
 *
 * <h3>🔴 两个字段刻意【不在】这里，加了就是留后门</h3>
 * <ul>
 *   <li>{@code quotaUsed} —— 它由 {@code checkAndConsume} / {@code syncStockUsage} 维护，
 *       是「用了多少」的<b>事实</b>。让它可从界面写入，等于任何人能把这个月的用量改成 0，
 *       而配额闸与告警都读它；</li>
 *   <li>{@code notifiedAt} —— 它是告警去重的唯一依据。写成可编辑的表现是
 *       「把它清空 → 下一次调用又发一遍告警」，而这恰好是那一列存在的目的（防通知轰炸）。</li>
 * </ul>
 * 两者都不是「忘了加」，是 {@code ResourceQuotaDO} 那条「本表唯一允许被业务代码 UPDATE 的列」
 * 纪律在入口处的体现。
 *
 * <h3>⚠️ 单价为 {@code null} 与为 {@code 0} 是两件事，别在这里合并</h3>
 * {@code null} = 没人给这一项定过价 → 账单上用量照列、金额留空并标「未定价」；
 * {@code 0} = 有人明确决定不收这一项的钱 → 账单上金额是 ¥0.00。
 * 所以 {@code pricePerUnit} 可空但<b>不接受负数</b>（负单价意味着「用得多退钱」，
 * 那不是一个计量维度能表达的商业决定）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资源配额（含单价）新增/修改 Request VO")
@Data
public class ResourceQuotaSaveReqVO {

    @Schema(description = "编号。为空表示新建，非空表示修改", example = "1024")
    private Long id;

    @Schema(description = "资源类型，七个计费维度之一", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "TRAFFIC_OUT_GB")
    @NotEmpty(message = "资源类型不能为空")
    private String resourceType;

    @Schema(description = "周期类型：DAY / MONTH / YEAR / TOTAL。🔴 TOTAL 兼任本租户该资源的开期模板",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "TOTAL")
    @NotEmpty(message = "周期类型不能为空")
    private String periodType;

    @Schema(description = "具体周期，与周期类型配对：2026-11-05 / 2026-11 / 2026 / TOTAL",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "TOTAL")
    @NotEmpty(message = "周期不能为空")
    private String periodKey;

    @Schema(description = "计量单位。留空则按资源类型的默认单位（GB / 次 / 页 / token / 个）", example = "GB")
    private String unit;

    @Schema(description = "配额上限。🔴 0 表示不限量（用量照记，只是不拦），不是「一点不许用」",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "100")
    @NotNull(message = "配额上限不能为空，不限量请显式填 0")
    @DecimalMin(value = "0", message = "配额上限不能为负数")
    @Digits(integer = 16, fraction = 4, message = "配额上限最多 16 位整数、4 位小数")
    private BigDecimal quotaLimit;

    @Schema(description = "告警阈值比例，留空按 0.800", example = "0.8")
    @DecimalMin(value = "0", inclusive = false, message = "告警阈值比例必须大于 0")
    @DecimalMax(value = "1", message = "告警阈值比例不能大于 1（它是比例，不是绝对值）")
    @Digits(integer = 1, fraction = 3, message = "告警阈值比例最多 3 位小数")
    private BigDecimal warnRatio;

    @Schema(description = "单价。为空表示这一项【未定价】，与填 0（明确免费）在账单上长得不一样",
            example = "0.5")
    @DecimalMin(value = "0", message = "单价不能为负数")
    @Digits(integer = 6, fraction = 6, message = "单价最多 6 位整数、6 位小数")
    private BigDecimal pricePerUnit;

    @Schema(description = "超额动作：WARN / THROTTLE / BLOCK。留空按 WARN。"
            + "🔴 SaaS 与私有化的分叉就在这一列的配置值，不是代码分支", example = "WARN")
    private String actionOnExceed;

    @Schema(description = "状态：0 开启 / 1 关闭。🔴 关闭表示这一项不限量且不出价，不是「不许用」",
            example = "0")
    private Integer status;

}
