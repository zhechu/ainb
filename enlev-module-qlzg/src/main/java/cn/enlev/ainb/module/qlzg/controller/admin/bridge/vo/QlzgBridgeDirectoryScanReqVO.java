package cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - LocalBridge 整目录扫入 Request VO
 *
 * <h3>🔴 收的是<b>扫描结果</b>，不是目录路径</h3>
 * 服务端读不到客户端的 {@code D:\查勘资料\项目A\}，也不该读 ——
 * 枚举在客户端本机做（Electron 用 {@code fs.readdir}，Web 用 {@code webkitdirectory}），
 * 服务端只看拍平之后的清单。{@code rootPath} 是<b>回显与留痕</b>用的，不参与任何判定：
 * 拿一个客户端自报的路径去做服务端决策，等于让被取证的一方指定证据的编号，
 * 与 {@code upload_batch_no} 不接受前端传入是同一条纪律。
 *
 * <h3>⚠️ MVP 期这些字段一个都不消费</h3>
 * 端点只回答能力协商（见 {@link QlzgBridgeCapabilityRespVO}）；真正的上传走
 * {@code /qlzg/material/prepare}，它的请求体已经能表达同一份清单。
 * 字段现在就要定下来，是因为 I23 的桌面端要照这个签名写 ——
 * 那时再加字段就是「后端为桌面端改代码」，D14 ③ 当场不成立。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - LocalBridge 整目录扫入 Request VO")
@Data
public class QlzgBridgeDirectoryScanReqVO {

    @Schema(description = "项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "projectId 不能为空")
    private Long projectId;

    @Schema(description = "被扫描的根目录，仅回显与留痕，不参与判定", example = "D:\\查勘资料\\项目A")
    @Size(max = 512, message = "rootPath 长度不能超过 512 个字符")
    private String rootPath;

    @Schema(description = "扫描出的文件清单（拍平后的相对路径）")
    @Valid
    private List<Item> entries;

    @Schema(description = "管理后台 - 扫描清单的一项")
    @Data
    public static class Item {

        @Schema(description = "相对 rootPath 的路径。🔴 保留分隔符，不要拍成纯文件名："
                        + "「查勘照片/一层/1.jpg」这个层级本身就是资料归类的线索",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "查勘照片/一层/1.jpg")
        @Size(max = 512, message = "relativePath 长度不能超过 512 个字符")
        private String relativePath;

        @Schema(description = "文件字节数", example = "3145728")
        private Long fileSize;

        @Schema(description = "文件内容的 SHA256（小写十六进制 64 位）。"
                        + "🔴 客户端能在本地算出它，就能先问 /qlzg/material/check-digest 决定要不要读这个文件",
                example = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")
        @Size(max = 64, message = "sha256 长度不能超过 64 个字符")
        private String sha256;

    }

}
