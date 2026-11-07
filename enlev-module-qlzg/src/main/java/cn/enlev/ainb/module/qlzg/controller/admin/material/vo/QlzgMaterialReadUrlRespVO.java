package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 资料读取地址 Response VO
 *
 * <h3>🔴 {@link #presigned} 为 false 时，这条 url 是<b>服务端中转</b>路由</h3>
 * 只有 S3 兼容存储能签发直链。DB / LOCAL / FTP / SFTP 四种存储没有「让浏览器直接找对象存储要字节」
 * 这回事，{@code FileClient#presignGetUrl} 会抛 {@code UnsupportedOperationException}，
 * 而 {@code FileServiceImpl#presignGetUrl} <b>当场把它接住</b>：铸一枚一次性中转令牌，
 * 返回「{@code infra_file.url} + {@code ?relay_token=…}」。
 * 那条 url 本来就打到 {@code GET /infra/file/{configId}/get/**}，
 * 而 {@code FileServiceImpl#isRelayDownloadAllowed} 放行它的条件是<b>令牌有效</b>
 * （短时效、一次一签、与 {@code (configId, path)} 绑死）。
 *
 * <p>🔴 所以这个分叉<b>不是降级、不是异常路径</b>，私有化部署（多为 LOCAL）天天走它。
 * 把它写成「presign 失败就兜底」的话，读代码的人会以为私有化环境出了问题。
 *
 * <p>🔴 但两种形态<b>都会过期</b>，前端判「要不要提示过期」的条件是
 * {@link #expireSeconds} 非空，<b>不是</b> {@code presigned}。令牌还<b>一次一签</b>：
 * 同一个地址第二次打开就是 403，正确处置是再调一次本端点 —— 而不是提示用户「网络不好」。
 *
 * <h3>⚠️ 计量口径：本端点每调一次就记一条下行计量行</h3>
 * {@code PREVIEW} / {@code OUT} / {@code QLZG_MATERIAL} / {@code meterKind=INTENT}，
 * 由 {@code FileServiceImpl#presignGetUrl} 统一落（方案 §11.14.1 判据 3）。
 * 🔴 是 {@code PREVIEW} 而不是 {@code DOWNLOAD}：这个端点服务的是资料面板上的
 * 「点开看原件」，而「下载」与「预览」在账单上是两行、两个价 ——
 * 填错不报错，只会让一批流量落进便宜的那一档。
 * 🔴 {@code presigned=false} 那一支<b>不落 INTENT</b>：那是能力回落而不是一次签发，
 * 真实字节数由中转路由在拷完之后记成 {@code RELAY}，比这里能给的意图值准。
 *
 * <p>⚠️ 签名 URL 里已经带着 {@code presign_id}（私有桶藏在
 * {@code response-cache-control} 指令里，公开桶是一个普通的 query 参数），
 * 供 {@code FileUsageReconcileJob} 与对象存储访问日志对账、回填 {@code actual_bytes}。
 * 在对账跑过之前，这一行的 {@code actual_bytes} 为 NULL、账单上列在「暂估」一栏。
 * ⚠️ {@code presigned=false} 时<b>没有</b> {@code presign_id}，那一支也不参与对账 ——
 * {@code RELAY} 行的实测值就在 {@code bytes} 列里，比访问日志更直接。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料读取地址 Response VO")
@Data
public class QlzgMaterialReadUrlRespVO {

    @Schema(description = "读取地址", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "https://oss.example.com/qlzg/material/1024/xxx.pdf?Expires=...")
    private String url;

    @Schema(description = "🔴 true = S3 预签名直链；false = 服务端中转路由"
            + "（私有化部署的常态，url 上带一次性 relay_token）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean presigned;

    @Schema(description = "🔴 【实际生效】的有效秒数，不是请求里传的那个（infra 会夹进 60–300）；"
            + "两种形态都有值：直链是签名的时效，中转是令牌的时效", example = "300")
    private Integer expireSeconds;

    @Schema(description = "文件名快照", requiredMode = Schema.RequiredMode.REQUIRED, example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "文件大小（字节）", example = "1048576")
    private Long fileSize;

    @Schema(description = "MIME 类型，供前端决定是内嵌预览还是直接下载", example = "application/pdf")
    private String mimeType;

}
