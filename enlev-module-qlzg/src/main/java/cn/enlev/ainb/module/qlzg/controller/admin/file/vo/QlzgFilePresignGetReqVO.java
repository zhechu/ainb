package cn.enlev.ainb.module.qlzg.controller.admin.file.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 管理后台 - 文件直下签发 Request VO
 *
 * <h3>🔴 只有两个字段，而「少了哪些字段」才是这个 VO 的全部内容</h3>
 *
 * <p><b>没有 {@code bizId}</b>：认领关系由服务端<b>反查</b>
 * （由 {@code fileId} 去找资料 / 报告 / 案例行）。让前端传的话，
 * 授权判据就成了调用方的一句声明，而声明错了<b>不报错</b> ——
 * 只是把别人项目里的文件签了出去，两边都拿到 HTTP 200。
 *
 * <p><b>没有 {@code bytes} / {@code fileSize}</b>：字节数由服务端从 {@code infra_file.size} 取。
 * 前端报的数可以被改成 0 来逃计量，而这个逃法不留日志。
 *
 * <p><b>没有 {@code bizType}</b>：它已经在 {@code infra_file} 那一行上，
 * 且写入时就不接受客户端指定（{@code FileBizTypeEnum} 类注释）。
 * 这里再收一次等于给「把 {@code QLZG_SEAL} 说成 {@code QLZG_MATERIAL}」开一个入口 ——
 * 那个改动的收益正是绕开公章图只能走鉴权代理的规定（§14.4）。
 *
 * <p><b>没有 {@code expireSeconds}</b>：TTL 是「转发出去之后陌生人还能下载多久」的上界，
 * 由 infra 的配置项统一给（{@code enlev.infra.file-presign.get-expire-seconds}，夹在 60–300 秒），
 * 不由每一次请求各自商量。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 文件直下签发 Request VO")
@Data
public class QlzgFilePresignGetReqVO {

    @Schema(description = "文件编号（infra_file.id）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1024")
    @NotNull(message = "文件编号不能为空")
    private Long fileId;

    /**
     * 🔴 认不出来（拼错、传空、传 {@code UPLOAD}）一律落
     * {@code FILE_PRESIGN_ACTION_NOT_ALLOWED}，并在消息里列出这一类文件真正允许的用途
     *
     * <p>⚠️ 刻意收成字符串而不是枚举：Bean Validation 对枚举的报错是
     * 「值不在允许的范围内」，用户看不到能填什么；而这一列的取值<b>取决于文件是哪一类</b>
     * （案例佐证只有 {@code DOWNLOAD}），静态注解说不出这件事。
     */
    @Schema(description = "用途：DOWNLOAD（下载）/ PREVIEW（在线预览）。"
            + "🔴 服务端按文件的 biz_type 校验，不是想填哪个就填哪个",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "DOWNLOAD")
    @NotEmpty(message = "用途不能为空")
    private String action;

}
