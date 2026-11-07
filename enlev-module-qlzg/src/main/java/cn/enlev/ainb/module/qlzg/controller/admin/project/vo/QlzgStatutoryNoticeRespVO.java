package cn.enlev.ainb.module.qlzg.controller.admin.project.vo;

import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewNoticeText;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 「声明为法定评估业务需不需要先勾选告知」Response VO
 *
 * <h3>🔴 为什么这是一个端点，而不是前端按 {@code GET /qlzg/module/current} 的形态自己判</h3>
 * 让前端判的话，判据就有两份：后端一份（{@code QlzgProjectServiceImpl}
 * 里那个私有方法）、前端一份（{@code if (form === 'REPORT_ONLY')}）。
 * 两份会漂开，而漂开的表现是<b>静默</b>的 —— 前端不弹、用户没勾、
 * 提交上来被后端拦下，用户看到一个「我什么都没做却报错」的表单。
 * 更要紧的是前端那份判据写的是<b>形态名</b>，而形态名不是判据：
 * 判据是「这个部署有没有装配机器复核模块」，客户完全可以要一个
 * 预设之外的组合（§2.6.1：形态不是枚举，是模块集合）。
 *
 * <h3>🔴 {@link #noticeText} 由后端下发，前端<b>逐字渲染、不得改写</b></h3>
 * 与 {@code QlzgOrgReviewConfigRespVO#noticeText} 同一条纪律，
 * 理由见 {@link QlzgReviewNoticeText} 的类注释：
 * 测试 #32 ② 的断言是「{@code ack_text} 落库内容与<b>当时界面文案逐字相等</b>」，
 * 而这个断言只有在文案只有一个来源时才可验证。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 法定评估业务告知 Response VO")
@Data
public class QlzgStatutoryNoticeRespVO {

    @Schema(description = "🔴 是不是必须先勾选告知。false 时前端【不该】渲染警示区与勾选框，"
            + "noticeText 也恒为 null", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean required;

    @Schema(description = "告知文案原文。🔴 逐字渲染（前端按 pre-wrap 显示，换行是文案的一部分），"
            + "不得改写、不得翻译、不得加自己的话。required=false 时为 null",
            example = "【本部署未安装机器复核模块，承接法定评估业务的告知】…")
    private String noticeText;

}
