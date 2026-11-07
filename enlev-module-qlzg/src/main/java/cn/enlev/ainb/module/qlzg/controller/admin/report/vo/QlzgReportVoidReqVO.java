package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 评估报告作废 Request VO
 *
 * <h3>🔴 作废是终态且不可逆，所以它是一个独立端点</h3>
 * 命中之后任何改动都抛 {@code REPORT_FIELD_NOT_EDITABLE} /
 * {@code REPORT_COMPOSE_NOT_ALLOWED} / {@code ILLEGAL_REPORT_TRANSITION}
 * （{@code QlzgReportStatusEnum#canTransitionTo}：{@code VOIDED} 出去一条边都没有）。
 * 把它混进 {@code /update} 会让「误点保存」和「决定这份报告不出了」在代码里长得一样，
 * 而撤销作废需要直接改库 —— 那是运维动作，不是产品功能。
 *
 * <h3>🔴 作废<b>不是</b>删除，两者在 R04 上的后果不同</h3>
 * R04（报告编号唯一）<b>查全库、含 VOIDED</b>：作废号永久占用、不得复用。
 * 而删除是逻辑删除（{@code deleted = 1}），它让这份报告从所有列表里消失，
 * 包括「本机构今年作废了几份」这个统计。
 * §9.4 纪律 2 要求的是<b>保留全部痕迹</b>，因为「为什么作废」本身就是审计对象 ——
 * 所以 {@link #voidReason} 必填，且它落进 {@code qlzg_report.void_reason}
 * 而不是只写一行日志（日志会轮转，这一列要撑 30 年）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估报告作废 Request VO")
@Data
public class QlzgReportVoidReqVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "报告编号不能为空")
    private Long reportId;

    @Schema(description = "作废理由，必填非空白。R04 的唯一性查全库含 VOIDED，"
                    + "所以作废号永久占用不得复用——事后要回答「这个号为什么被吃掉」只能靠这一列",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "定稿后发现委托方主体写成了母公司，重出一份")
    @NotBlank(message = "作废理由不能为空")
    @Size(max = 500, message = "作废理由不能超过 500 个字符")
    private String voidReason;

}
