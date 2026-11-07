package cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - LocalBridge 分片上传 Request VO
 *
 * <h3>🔴 收的是<b>分片元数据</b>，不是字节</h3>
 * 字节直连对象存储（S3 multipart），一片都不过服务端堆 —— 这与 presign-put 单次直传
 * 是同一条纪律（D10 ⑥），分片只是把它切成 8 MB 一段好续传。
 * 服务端在这里做的是：按片号攒进度、逐片核 SHA256、全片到齐才发确认令牌。
 *
 * <h3>🔴 逐片 SHA256 的意义不是「校验」，是「断点续传敢接着传」</h3>
 * §13.7 ②：断点续传的意义不是省时间，是不让用户重来 —— 传到 80% 断了要重头传，用户会放弃。
 * 而「接着传」的前提是能确定<b>已经上去的那些片还是当初那些字节</b>：
 * 没有逐片摘要，客户端只能整份重传，续传就退化成一个进度条动画。
 *
 * <h3>⚠️ MVP 期没有分片路径</h3>
 * Web 端走 presign-put 单次直传（{@code /qlzg/material/prepare} 签发地址，浏览器 PUT 字节）。
 * 直传 1 GB 是通的（D10 ①），代价是断网要整份重传。这一份 VO 是 I23 的签名，
 * 现在定下来，I23 才不必为它改后端。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - LocalBridge 分片上传 Request VO")
@Data
public class QlzgBridgeChunkUploadReqVO {

    @Schema(description = "上传令牌，由 /qlzg/material/prepare 逐文件签发",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "up-9f86d081")
    @NotEmpty(message = "uploadToken 不能为空")
    @Size(max = 128, message = "uploadToken 长度不能超过 128 个字符")
    private String uploadToken;

    @Schema(description = "片号，从 0 起", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private Integer chunkIndex;

    @Schema(description = "总片数。🔴 第一片就要报，服务端据此判断「到齐了没有」；"
            + "不报的话最后一片到了也不知道还有没有下一片", example = "128")
    private Integer chunkCount;

    @Schema(description = "本片字节的 SHA256（小写十六进制 64 位），片大小约定 8 MB",
            example = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08")
    @Size(max = 64, message = "chunkSha256 长度不能超过 64 个字符")
    private String chunkSha256;

    @Schema(description = "本片字节数。最后一片通常不满 8 MB", example = "8388608")
    private Long chunkSize;

}
