package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 秒传探测 Request VO
 *
 * <h3>🔴 这个接口与 {@code prepare-upload} 是两回事，不是冗余</h3>
 * {@code prepare-upload} 已经内含查重（一次拖拽一个来回）。本接口是给<b>桌面客户端</b>用的：
 * 它要在本地算摘要、切片之前先问一句「这东西库里有没有」，
 * 命中就完全不读文件、不占带宽（§13.7.2 ③）。
 * 让桌面端为此调 {@code prepare-upload} 的代价是<b>白发一个批次号</b> ——
 * 而一次探测 50 个文件就白烧 50 个号，资料面板的时间线上全是空洞。
 *
 * <h3>🔴 只探测，不发令牌、不发 fileId</h3>
 * 返回值里刻意没有可用来 confirm 的东西：探测是<b>只读</b>动作，
 * 一旦它返回 fileId，客户端就拿到一个能把<b>别的</b>文件挂成本项目资料的把手。
 * 真要复用，走 {@code prepare-upload}，它会发一次性的 {@code reuseToken}。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 秒传探测 Request VO")
@Data
public class QlzgMaterialCheckDigestReqVO {

    @Schema(description = "文件内容的 SHA256（小写十六进制 64 位）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")
    @NotEmpty(message = "sha256 不能为空")
    @Size(max = 64, message = "sha256 长度不能超过 64 个字符")
    private String sha256;

    @Schema(description = "文件名，仅用于回显", example = "不动产权证.pdf")
    @Size(max = 255, message = "文件名长度不能超过 255 个字符")
    private String fileName;

}
