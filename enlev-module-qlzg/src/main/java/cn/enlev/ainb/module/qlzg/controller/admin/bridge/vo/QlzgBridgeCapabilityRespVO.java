package cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - LocalBridge 能力协商 Response VO
 *
 * <h3>🔴 五个端点共用这一个响应类型，是刻意的</h3>
 * 客户端（Web 现在、Electron 在 I23）只需要认一个形状：读 {@code nativeSupported}，
 * 为 {@code false} 就照 {@code degradeTo} 与 {@code degradeEndpoint} 走已有的那条路。
 * 每个端点各造一个响应类型的话，客户端要写五套分支，而五套分支里
 * 有四套在 MVP 期做的事一模一样 —— 那多出来的代码没有换来任何信息。
 *
 * <h3>🔴 {@code clientTypeHeader} 是「端标识没被读到」的唯一自证手段</h3>
 * {@code X-Client-Type} 认不出来时判定链会继续往下走、最后兜到 {@code web}（见
 * {@code QlzgClientTypeResolver}），<b>全程不报错</b>。于是 I23 的桌面端如果发了个
 * 拼错的头，表现是「桌面端上线了、账单上桌面端流量恒为 0」，与「没人用桌面端」
 * 在数据上无法区分 —— 而 §9.6 说这一列缺失等于历史数据永久缺一块。
 * 把服务端<b>实际收到的原始头值</b>回显出来，客户端一眼就能看出自己发没发对。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - LocalBridge 能力协商 Response VO")
@Data
public class QlzgBridgeCapabilityRespVO {

    @Schema(description = "能力码，与端点路径的最后一段一致", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "directory-scan")
    private String capability;

    @Schema(description = "能力的可读名称", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "整目录扫入")
    private String capabilityName;

    @Schema(description = "本机原生实现是否可用。MVP 期恒为 false（桌面端本体在 I23）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean nativeSupported;

    @Schema(description = "Web 降级方式的机器码：webkitdirectory / server-extract / presign-put "
            + "/ browser-download / none。none 只有 UKey 签章一项",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "webkitdirectory")
    private String degradeTo;

    @Schema(description = "降级方式的可读名称", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "浏览器目录选择器")
    private String degradeToName;

    @Schema(description = "降级要调的那个已有端点；null = 这一项没有降级实现（只有 UKey 签章）",
            example = "/admin-api/qlzg/material/prepare")
    private String degradeEndpoint;

    @Schema(description = "人读的理由：说清该做什么，不只说不行", requiredMode = Schema.RequiredMode.REQUIRED)
    private String reason;

    @Schema(description = "服务端判定出的发起端，落 infra_file_usage_log.client_type 与 qlzg_task.client_type",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "web")
    private String clientType;

    @Schema(description = "服务端【实际收到】的 X-Client-Type 原始值；null = 这个头没送到。"
            + "与 clientType 并列显示，用来发现「发了但没被读到」", example = "web")
    private String clientTypeHeader;

}
