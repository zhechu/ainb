package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 资料上传准备 Request VO
 *
 * <h3>🔴 一次拖拽调用一次，不是每个文件调用一次</h3>
 * 一个来回里做完三件事：摘要查重（秒传）、签发直传地址、<b>服务端发批次号</b>。
 * 拆成「前端先问一遍能不能秒传、再一个个要地址」的话，一次拖 20 份就是 40 个请求，
 * 而这 40 个请求之间没有任何东西把它们绑成「同一批」——
 * {@code upload_batch_no} 就得由前端来拼，而它存在的唯一理由恰恰是不让前端拼。
 *
 * <h3>🔴 没有 {@code index} 字段：序号由服务端按数组下标定</h3>
 * 让前端传 index 会多出一类只有前端才会犯的错（重号、跳号、传了 5 份却报到 index 9），
 * 而 confirm 是靠 index 之外的 token 对上的，index 只用于把响应项和拖进去的文件对上。
 * 数组顺序就是唯一事实，不需要第二个来源。
 *
 * <h3>⚠️ {@code sha256} 可空</h3>
 * Web 端算一个 300 MB 文件的 SHA256 要在浏览器里读完整份文件，比上传本身还慢。
 * 空着就跳过秒传，直接走直传 —— 少省一次上传，但不影响正确性。
 * 桌面客户端（{@code desktop}）本地算摘要很快，应该传。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料上传准备 Request VO")
@Data
public class QlzgMaterialPrepareReqVO {

    @Schema(description = "项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "项目编号不能为空")
    private Long projectId;

    @Schema(description = "本次拖入的文件清单", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "文件清单不能为空")
    @Size(max = 500, message = "一次最多准备 500 个文件")
    @Valid
    private List<File> files;

    @Schema(description = "单个待上传文件")
    @Data
    public static class File {

        @Schema(description = "文件名。🔴 拖文件夹时可以是【相对路径】（查勘照片/一层/1.jpg）："
                + "服务端把文件夹层级拆成存储目录，只把最后一段当纯文件名交给 FileApi"
                + "（那三个入口都调 FilePathUtils#validateFileName，含 / 就抛 FILE_PATH_INVALID）；"
                + "qlzg_material.file_name 存的仍是完整相对路径，面板与披露表照着它显示。"
                + "不接受：反斜杠、以 / 开头、Windows 盘符、空路径段、. 与 .. 段",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "查勘照片/一层/1.jpg")
        @NotEmpty(message = "文件名不能为空")
        @Size(max = 255, message = "文件名长度不能超过 255 个字符（含文件夹相对路径）")
        private String fileName;

        @Schema(description = "文件大小（字节），可空。🔴 只用于展示与「太大就不抽取」的预判，"
                + "计量一律以服务端 HEAD 到的实际字节数为准", example = "1048576")
        private Long fileSize;

        @Schema(description = "文件内容的 SHA256（小写十六进制 64 位），可空 = 跳过秒传",
                example = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")
        @Size(max = 64, message = "sha256 长度不能超过 64 个字符")
        private String sha256;

        @Schema(description = "MIME 类型，可空", example = "application/pdf")
        @Size(max = 128, message = "mimeType 长度不能超过 128 个字符")
        private String mimeType;

    }

}
