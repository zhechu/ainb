package cn.enlev.ainb.module.infra.controller.admin.metering.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 资源配额（含单价）Response VO
 *
 * <h3>🔴 {@code editable} 由服务端算，不让前端自己判</h3>
 * 判据是「这一行的 {@code period_key} 是否早于当前周期」——早于就是历史账期，
 * 它的单价与上限是<b>当时出账的依据</b>，改它等于让一份已经发给客户的账单失去自证能力。
 * 这条规则写在服务端有两个理由：① 前端自己算就要复制一份「当前周期怎么算」的口径，
 * 两份拷贝漂移的表现是「界面让改、后端拒收」或反过来「界面灰着、其实能改」；
 * ② 界面的禁用只是提示，真正的闸必须在 {@code ResourceQuotaServiceImpl} 里。
 *
 * <h3>⚠️ {@code pricePerUnit} 为 null 时前端必须显示「未定价」而不是 ¥0.00</h3>
 * 与 {@code ResourceQuotaSaveReqVO} 那条同一个事实：null = 没人定过价（账单金额留空），
 * 0 = 明确免费（账单金额 ¥0.00）。把 null 渲染成 0 的表现是
 * 「账单上每一项都有金额，客户以为都对过价了」，而其中几项其实压根没人定过。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资源配额（含单价）Response VO")
@Data
public class ResourceQuotaRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "资源类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "TRAFFIC_OUT_GB")
    private String resourceType;

    @Schema(description = "资源类型的中文名", example = "下行流量")
    private String resourceTypeName;

    @Schema(description = "周期类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "TOTAL")
    private String periodType;

    @Schema(description = "周期类型的中文名", example = "不限周期")
    private String periodTypeName;

    @Schema(description = "具体周期", requiredMode = Schema.RequiredMode.REQUIRED, example = "TOTAL")
    private String periodKey;

    @Schema(description = "计量单位", example = "GB")
    private String unit;

    @Schema(description = "配额上限，0 = 不限量", example = "100")
    private BigDecimal quotaLimit;

    @Schema(description = "已用量。🔴 只读，且是 4 位小数的近似累计——绝不能拿它出账", example = "12.3400")
    private BigDecimal quotaUsed;

    @Schema(description = "告警阈值比例", example = "0.800")
    private BigDecimal warnRatio;

    @Schema(description = "本周期已告警时间，为空表示还没告警过", example = "2026-11-05 10:00:00")
    private LocalDateTime notifiedAt;

    @Schema(description = "单价。🔴 null = 未定价（账单金额留空），0 = 明确免费（账单金额 ¥0.00）",
            example = "0.500000")
    private BigDecimal pricePerUnit;

    @Schema(description = "超额动作", example = "WARN")
    private String actionOnExceed;

    @Schema(description = "超额动作的中文名", example = "告警")
    private String actionName;

    @Schema(description = "状态：0 开启 / 1 关闭", example = "0")
    private Integer status;

    @Schema(description = "是否已越过告警线", example = "false")
    private Boolean warnReached;

    @Schema(description = "是否已超额", example = "false")
    private Boolean exceeded;

    @Schema(description = "🔴 是否可改。false = 历史账期，那一行是当时出账的依据，只读",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean editable;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "最后修改时间")
    private LocalDateTime updateTime;

}
