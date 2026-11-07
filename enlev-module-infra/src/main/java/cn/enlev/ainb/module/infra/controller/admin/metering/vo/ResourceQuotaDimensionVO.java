package cn.enlev.ainb.module.infra.controller.admin.metering.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 计费维度 Response VO —— 配额页那七行的骨架
 *
 * <h3>🔴 为什么要单独一个端点把七个维度发下去</h3>
 * 配额页必须<b>永远显示七行</b>，一行都没配过的时候也要显示 ——
 * 这正是本次要修的那个缺陷的可观察形态：{@code infra_resource_quota} 全表 0 行，
 * 而界面上没有任何地方能看出「七个维度一个都没配过」，
 * 于是账单金额全空被读成「算错了」而不是「没配价」。
 *
 * <p>维度清单只能由服务端发：它是 {@code ResourceTypeEnum}（§10.8 那七个）的内容，
 * 前端硬编码一份就是第二份拷贝，而漂移的表现是<b>新维度在配额页上压根不出现</b>
 * —— 配不了价、也就永远不出账，全程无异常。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 计费维度 Response VO")
@Data
public class ResourceQuotaDimensionVO {

    @Schema(description = "资源类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "TRAFFIC_OUT_GB")
    private String resourceType;

    @Schema(description = "中文名", requiredMode = Schema.RequiredMode.REQUIRED, example = "下行流量")
    private String name;

    @Schema(description = "默认计量单位", example = "GB")
    private String unit;

    @Schema(description = "是否存量维度（true = 用量由采样写绝对值，false = 累加）", example = "false")
    private Boolean stock;

    @Schema(description = "默认计入哪个周期", example = "MONTH")
    private String defaultPeriodType;

    @Schema(description = "🔴 本租户该维度当前有没有 TOTAL 模板行。false = 开不出期、也就永远没有单价",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean configured;

}
