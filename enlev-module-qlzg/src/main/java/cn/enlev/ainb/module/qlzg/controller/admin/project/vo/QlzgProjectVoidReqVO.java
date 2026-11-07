package cn.enlev.ainb.module.qlzg.controller.admin.project.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 评估项目作废 Request VO
 *
 * <h3>🔴 为什么作废是一个独立端点，不是 {@code /update} 里的一个 status 值</h3>
 * 作废是<b>终态且不可逆</b>：命中之后任何改动都抛 {@code PROJECT_VOIDED}。
 * 把它混进 {@code /update} 会让「误点保存」和「决定这一单不做了」在代码里长得一样，
 * 而撤销作废需要直接改库 —— 那是运维动作，不是产品功能。
 *
 * <p>⚠️ 独立端点也刻意<b>不复用</b> {@code QlzgProjectSaveReqVO}：
 * 那个 VO 上有十几个 {@code @NotBlank} / {@code @NotNull}，作废请求只带两个字段，
 * 复用就意味着前端要先把整个项目对象回传一遍才能作废 ——
 * 而并发场景下那会把别人刚改过的字段一起写回来。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估项目作废 Request VO")
@Data
public class QlzgProjectVoidReqVO {

    @Schema(description = "项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "项目编号不能为空")
    private Long id;

    @Schema(description = "🔴 作废理由，必填非空白。它是逻辑删除的替代品——"
                    + "删除会让项目从「本机构今年作废了几单」这个统计里消失，作废不会",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "委托方撤单，评估费未达成一致")
    @NotBlank(message = "作废理由不能为空")
    @Size(max = 500, message = "作废理由不能超过 500 个字符")
    private String voidReason;

}
