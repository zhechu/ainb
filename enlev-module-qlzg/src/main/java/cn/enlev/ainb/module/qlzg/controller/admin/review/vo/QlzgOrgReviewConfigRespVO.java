package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理后台 - 机构级复核配置 Response VO
 *
 * <h3>🔴 它同时承载「配置页要显示的」与「弹层要说的」两件事，这是刻意的</h3>
 * §11.9.2.6 第 7 条要求弹层写「仅对之后新建的报告生效，已在编制的 N 份报告不受影响」，
 * 而 N 要<b>实时查</b>。分成两个端点的话，前端要在用户点「确认」之前多打一次请求，
 * 而那一次请求与本次读取之间 N 可以变 —— 于是弹层上的数字与
 * 用户看到的当前档位来自两个时刻，两处对不上时用户会认为界面在胡说。
 * 一次读回来的这几个值至少是同一时刻的快照。
 *
 * <h3>🔴 {@link #noticeText} 由后端下发，前端<b>逐字渲染、不得改写</b></h3>
 * 它就是 {@code qlzg_review_waiver.ack_text} 要快照的那段文字，
 * 而测试 #34④ 断言「落库内容与当时界面文案逐字相等」。
 * 前端自己写一份的话，那个断言就没有意义了 ——
 * 两边各改一次，落库的与用户看到的就成了两段不同的话，
 * 而这件事<b>没有任何一处会报错</b>。理由的全文见
 * {@code QlzgReviewNoticeText} 的类注释。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 机构级复核配置 Response VO")
@Data
public class QlzgOrgReviewConfigRespVO {

    @Schema(description = "本机构有没有配置行。false 时 reviewMode 是平台默认值，"
                    + "而不是「有人把它配成了 ADVISORY」——两者的档案含义不同：前者说明"
                    + "这个机构从来没做过这个决定", example = "false")
    private Boolean configured;

    @Schema(description = "机构级复核档位：ENFORCE / ADVISORY / OFF。"
                    + "configured 为 false 时这里是平台默认值 ADVISORY", example = "ADVISORY")
    private String reviewMode;

    @Schema(description = "平台默认档位，给界面一个参照物。"
                    + "它与 qlzg_org_review_config.review_mode 的 DEFAULT 是同一个事实的两份拷贝",
            example = "ADVISORY")
    private String platformDefault;

    @Schema(description = "首次配置时弹过法定告知的时间；没弹过则为空")
    private LocalDateTime statutoryLockNoticeAt;

    @Schema(description = "本机构名下有没有非作废的法定评估项目。true 时把档位改到"
                    + "非 ENFORCE 必须勾选告知，否则抛 REVIEW_WAIVER_ACK_REQUIRED",
            example = "true")
    private Boolean statutory;

    @Schema(description = "法定评估告知文案，前端逐字渲染。提交时不需要传回来——"
                    + "后端自己从同一个常量快照，见 QlzgReviewNoticeText")
    private String noticeText;

    @Schema(description = "本机构在编制中（DRAFT）的报告数，供弹层那句"
                    + "「已在编制的 N 份报告不受影响」实时取数（§11.9.2.6 第 7 条）",
            example = "12")
    private Long draftReportCount;

    @Schema(description = "最后修改人编号", example = "1")
    private Long updatedBy;

    @Schema(description = "最后修改人昵称", example = "张三")
    private String updatedByNickname;

}
