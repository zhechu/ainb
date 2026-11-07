package cn.enlev.ainb.module.qlzg.controller.admin.file.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 文件直下签发 Response VO
 *
 * <h3>🔴 {@link #presigned} 为 false 时，这条 url 是<b>服务端中转</b>路由，不是降级失败</h3>
 * 只有 S3 兼容存储能签发直链。DB / LOCAL / FTP / SFTP 四种介质上
 * {@code FileClient#presignGetUrl} 会抛 {@code UnsupportedOperationException}，
 * 而 {@code FileServiceImpl#presignGetUrl} <b>当场把它接住</b>：铸一枚一次性中转令牌，
 * 返回「{@code infra_file.url} + {@code ?relay_token=…}」。
 * 那条 url 本来就打到 {@code GET /infra/file/{configId}/get/**}，
 * 而 {@code FileServiceImpl#isRelayDownloadAllowed} 放行它的条件是<b>令牌有效</b>
 * （短时效、一次一签、与 {@code (configId, path)} 绑死）。
 * 私有化部署多为 LOCAL，天天走这一支。
 *
 * <p>⚠️ 与 {@code QlzgMaterialReadUrlRespVO} 同一套三分支契约，
 * 前端<b>不要</b>把 {@code presigned=false} 当成错误提示给用户 ——
 * 那会让私有化客户以为自己的部署坏了（方案 §1.9 B10 要求的是「明示当前存储介质不支持直传」，
 * 那句话说的是<b>直传</b>，由上传侧的横幅负责，不是这里）。
 *
 * <p>🔴 也<b>不要</b>拿 {@code presigned} 判「要不要提示过期」：两种形态<b>都会过期</b>，
 * 判据是 {@link #expireSeconds} 非空。以前中转那一支不过期，现在它过期得和直链一样快 ——
 * 而令牌还<b>一次一签</b>：同一个地址第二次打开就是 403，正确处置是再调一次本端点。
 *
 * <h3>⚠️ 计量口径：本端点每签发成功一次就落一行</h3>
 * {@code action} / {@code OUT} / 文件的 {@code biz_type} / {@code meter_kind='INTENT'}，
 * 由 {@code FileServiceImpl#presignGetUrl} 统一落（方案 §11.14.1 判据 3）。
 * 🔴 {@code presigned=false} 那一支<b>不落 INTENT</b>：那是能力回落而不是一次签发，
 * 真实字节数由中转路由在拷完之后记成 {@code RELAY}，比这里能给的意图值准。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 文件直下签发 Response VO")
@Data
public class QlzgFilePresignGetRespVO {

    @Schema(description = "读取地址", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "https://oss.example.com/qlzg/material/1024/xxx.pdf?X-Amz-Signature=...")
    private String url;

    @Schema(description = "🔴 true = S3 预签名直链（前端直连对象存储，不过堆）；"
            + "false = 服务端中转路由（非 S3 介质的常态，url 上带一次性 relay_token）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean presigned;

    @Schema(description = "🔴 【实际生效】的有效秒数，不是请求里传的那个，夹在 60–300 内。"
            + "两种形态都有值：直链是签名的时效，中转是令牌的时效", example = "120")
    private Integer expireSeconds;

    @Schema(description = "文件名（infra_file.name 原值，未做语义解析）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "文件字节数。🔴 服务端从 infra_file.size 取，"
            + "它也是计量行 bytes 的值 —— 两处必须同源，否则账单与界面对不上", example = "1048576")
    private Long fileSize;

    @Schema(description = "MIME 类型，供前端决定是内嵌预览还是直接下载", example = "application/pdf")
    private String mimeType;

    @Schema(description = "文件业务归类，取值见 FileBizTypeEnum。"
            + "🔴 回给前端是为了让「查看原件」按钮知道自己拿到的是哪一类东西，"
            + "不是为了让人改它 —— 改了在服务端没有任何作用",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "QLZG_MATERIAL")
    private String bizType;

}
