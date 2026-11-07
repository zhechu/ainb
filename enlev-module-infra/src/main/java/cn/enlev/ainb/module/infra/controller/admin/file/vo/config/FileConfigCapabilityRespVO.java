package cn.enlev.ainb.module.infra.controller.admin.file.vo.config;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 主文件配置的存储能力 —— 给「文件配置」管理页那条横幅用
 *
 * <p>🔴 {@code notice} 由后端给、前端<b>逐字渲染</b>，不要在前端重写一份文案。
 * 理由见 {@code PresignCapability} 的类注释：同一件事有启动 WARN 与页面横幅两个出口，
 * 两处各写一份文案的结果是它们迟早不一致，而运维会照着先看到的那一句去处置。
 *
 * <p>⚠️ 用 record 而不是 {@code @Data} 类：它是一份只读的事实快照，
 * 没有「先建空对象再逐个 set」的用法，而那种写法恰好会让 {@code presignCapable}
 * 有机会停在 {@code null}（既不是 true 也不是 false），前端就得为第三种状态兜底。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 主文件配置的存储能力 Response VO")
public record FileConfigCapabilityRespVO(

        @Schema(description = "主配置编号；库里没有 master = 1 的行时为 null", example = "22")
        Long configId,

        @Schema(description = "主配置名称", example = "MinIO 存储（示例配置）")
        String configName,

        @Schema(description = "存储器，参见 FileStorageEnum 枚举类；前端按字典渲染成人话", example = "20")
        Integer storage,

        @Schema(description = "是否支持预签名直传直下", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "false")
        Boolean presignCapable,

        @Schema(description = "不支持时给运维看的一句话，前端逐字渲染；支持时为 null")
        String notice) {
}
