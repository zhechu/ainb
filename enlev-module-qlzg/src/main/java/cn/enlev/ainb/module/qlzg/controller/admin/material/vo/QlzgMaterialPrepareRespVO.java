package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 管理后台 - 资料上传准备 Response VO
 *
 * <h3>🔴 批次号在这里返回一次，之后<b>再也不要传回来</b></h3>
 * {@code uploadBatchNo} 只是给用户看的（「本次是第 3 批」）。confirm 时前端交回的是
 * {@code batchToken} 派生出的<b>不透明</b>令牌，服务端从 Redis 里取回批次号。
 * 若让前端把批次号传回来，它就能传一个<b>旧的</b>批次号，把两次提交并成一批 ——
 * 而这一列存在的唯一理由就是不让「补了三次」看起来像「一次交齐」。
 *
 * <h3>🔴 秒传命中的项<b>不含</b> {@code fileId}，只有一个 {@code reuseToken}</h3>
 * 把 fileId 交给前端，就等于交给它一个可伪造的把手：
 * 它可以在 confirm 时填<b>另一个</b>文件的 id，把那份文件挂成本项目的资料。
 * 令牌是一次性的、服务端持有真值，这条路就没了。
 *
 * <h3>⚠️ {@code uploadUrl} 是预签名 PUT 地址，24 小时有效</h3>
 * 前端直接 {@code PUT} 字节到它，<b>不过服务端</b>（§1.9）。只有 S3 兼容存储能签发；
 * 其余存储（DB / LOCAL / FTP / SFTP）会走降级：{@code uploadUrl} 为空，
 * 前端回落到 {@code POST /infra/file/upload}（过堆）。这个降级是<b>有意的</b>，
 * 不是 bug —— 非 S3 部署本来就没有对象存储可直传。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料上传准备 Response VO")
@Data
public class QlzgMaterialPrepareRespVO {

    @Schema(description = "批次令牌，confirm 时不用它、用它派生的单项令牌", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "b7c1f2a0e9d34b6f8a1c5e2d7f4b9a03")
    private String batchToken;

    @Schema(description = "🔴 服务端发出的上传批次号，仅供展示，不要回传", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1024-20261030-3")
    private String uploadBatchNo;

    @Schema(description = "批次日期", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-10-30")
    private LocalDate batchDate;

    @Schema(description = "🔴 本批容量上限 = 本次声明的份数。超出即拒绝，见 QlzgMaterialUploadRedisDAO",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "20")
    private Integer capacity;

    @Schema(description = "上传端：web / app / desktop。🔴 prepare 时定一次，整批复用", example = "web")
    private String clientType;

    @Schema(description = "逐文件结果，顺序与请求里的 files 一致", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Item> items;

    @Schema(description = "单个文件的上传准备结果")
    @Data
    public static class Item {

        @Schema(description = "🔴 数组下标，与请求 files 的顺序一一对应", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "0")
        private Integer index;

        @Schema(description = "文件名", requiredMode = Schema.RequiredMode.REQUIRED, example = "不动产权证.pdf")
        private String fileName;

        @Schema(description = "是否秒传命中（同租户下已有内容相同的文件）", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "false")
        private Boolean dedup;

        @Schema(description = "秒传命中时的复用令牌；未命中时为空")
        private String reuseToken;

        @Schema(description = "需要真上传时的确认令牌；秒传命中时为空")
        private String uploadToken;

        @Schema(description = "预签名 PUT 地址，为空表示当前存储不支持直传、请回落到 POST /infra/file/upload")
        private String uploadUrl;

        @Schema(description = "存储路径（服务端定的目录 qlzg/material/{projectId}）", example = "qlzg/material/1024/xxx.pdf")
        private String path;

        @Schema(description = "🔴 注册文件时要<b>原样</b>传回的 url，不要自己去签名", example = "https://oss.example.com/qlzg/material/1024/xxx.pdf")
        private String url;

        @Schema(description = "文件配置编号", example = "21")
        private Long configId;

    }

}
