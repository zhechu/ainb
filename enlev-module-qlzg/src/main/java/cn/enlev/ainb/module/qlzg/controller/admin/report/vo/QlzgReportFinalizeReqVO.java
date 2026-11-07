package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 评估报告定稿 Request VO
 *
 * <h3>🔴 为什么定稿是一个独立端点，不是 {@code /update} 里的一个 status 值</h3>
 * §9.4 纪律 3：<b>状态迁移的唯一入口是 Service 层的方法，闸 C 挂在那里</b>。
 * 把 {@code status} 做成一个可提交的字段，等于把闸 C 挂在「前端愿不愿意传这个值」上 ——
 * 而闸不能被绕过是靠<b>没有第二条写路径</b>实现的，不是靠前端不显示按钮
 * （{@code QlzgReportDO} 类注释第二段、{@code QlzgReportMapper} 类注释第二段）。
 *
 * <p>🔴 也<b>不复用</b> {@code QlzgReportCreateReqVO}：那个 VO 上的
 * {@code reportNo} / {@code status} / {@code mode} / {@code reviewModeEffective}
 * 四项本来就<b>不收</b>（它们全是服务端算出来的），定稿请求只带两个字段。
 * 复用就意味着前端要先把整份报告回传一遍，而并发场景下
 * 那会把别人刚改过的字段一起写回来 —— 与 {@code QlzgProjectVoidReqVO} 同一条理由。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估报告定稿 Request VO")
@Data
public class QlzgReportFinalizeReqVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "报告编号不能为空")
    private Long reportId;

    /**
     * 本版变更摘要。🔴 <b>第 2 版及以后必填</b>，第 1 版不必填
     *
     * <p>所以它<b>不能</b>挂 {@code @NotBlank}：条件必填的字段用注解表达，
     * 结果就是「第 1 版也被强制填一句『初始版本』」——
     * 一个所有人都写同一句话的字段等于没有字段。
     * 判据在 Service（它才知道 {@code version_no} 是几），
     * 错误码 {@code REPORT_CHANGE_SUMMARY_REQUIRED}。
     *
     * <p>🔴 它落进 {@code qlzg_report_version.change_summary}，
     * 而那一行是 §9.4 纪律 1「旧版本永久保留」的载体：
     * 30 年后要回答「这份报告为什么出了两版」，靠的是这句话，
     * 不是两个 docx 的字节 diff。
     */
    @Schema(description = "本版变更摘要，第 2 版及以后必填；第 1 版留空即可",
            example = "委托方要求把收益法权重从 0.4 调到 0.5，测算结论相应变化")
    @Size(max = 500, message = "变更摘要不能超过 500 个字符")
    private String changeSummary;

}
