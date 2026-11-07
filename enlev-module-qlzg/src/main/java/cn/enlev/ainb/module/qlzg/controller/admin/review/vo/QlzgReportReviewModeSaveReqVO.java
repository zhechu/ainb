package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理后台 - <b>报告级</b>复核档位变更 Request VO
 *
 * <h3>🔴 报告级是三级里<b>唯一会重算</b> {@code review_mode_effective} 的一级</h3>
 * 机构级与项目级的变更<b>不追溯</b>已存在的报告（那一列在创建那一刻就冻结了，
 * {@link QlzgWaiveScopeEnum#prospectiveOnly()} 对那两级返回真），
 * 而报告级改的正是这一份报告自己的档位，所以它<b>会</b>改已存在的报告 ——
 * 于是它是<b>唯一</b>一条能把 {@code review_mode} / {@code review_mode_effective} /
 * {@code gate_c_bypassed} / {@code review_waiver_id} 四列一起重写的路径
 * （{@code QlzgReportMapper#updateReviewModeSnapshot}）。
 *
 * <h3>🔴 因此它被两道额外的闸拦着，另外两级都没有</h3>
 * <ul>
 * <li>只有 {@code DRAFT} 状态的报告能改（{@code REVIEW_MODE_REPORT_NOT_DRAFT}）：
 *     一份已定稿、可能已经交给委托方的报告，「当时按哪一档过的闸」是历史事实，
 *     事后改写会让报告上的档位与 {@code qlzg_review.gate_c_mode} 对不上，
 *     而两处对不上<b>都不报错</b>；</li>
 * <li>承办评估师本人不能改（{@code REVIEW_MODE_CHANGE_BY_APPRAISER}）：
 *     §11.9.2.7 第 3 条，「自己关自己那份 = 自己给自己签发」。
 *     🔴 报告级是这条判据<b>最</b>要紧的一级 ——
 *     机构级与项目级的变更不追溯，赶稿的评估师关它们并不能让自己手上这份过闸，
 *     而报告级能。</li>
 * </ul>
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告级复核档位变更 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReportReviewModeSaveReqVO extends QlzgReviewModeSaveReqVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "报告编号不能为空")
    private Long reportId;

}
