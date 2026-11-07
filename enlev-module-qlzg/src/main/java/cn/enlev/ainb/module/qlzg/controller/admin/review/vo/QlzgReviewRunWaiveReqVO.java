package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 管理后台 - BLOCK 逐条豁免 Request VO
 *
 * <h3>🔴🔴 {@link #reason} 上<b>一个</b>校验注解都没有，这是本 VO 全部的设计</h3>
 * 直觉的写法是 {@code @NotBlank @Size(min = 10, max = 500)}，而它会<b>推翻</b>
 * {@code QlzgReviewRunServiceImpl} 里那条「授权在前、输入在后」的顺序：
 * Bean Validation 在进 Controller 之前就跑完了，于是
 * 「承办评估师本人不得豁免自己那份报告上的命中」（§11.9.1 纪律 4）
 * 对一个<b>同时</b>把理由写错字数的人永远轮不到。
 *
 * <p>那个人的处境是关键：他可以同时持有「技术负责人」角色与某个项目的承办评估师身份
 * （{@code QlzgWaiveScopeEnum#checkableAgainstProjectAppraisers()} 明确承认这种重叠），
 * 于是 {@code qlzg:review:waive} 权限点校验通过。
 * 先告诉他「理由不够长」的话，他会补齐字数、再提交一次，
 * 才撞上那堵他<b>改不动</b>的墙 —— 他的身份不是输入。两次往返，
 * 而第二次那句才是这件事真正要说的。
 *
 * <p>⚠️ 所以字数上下限<b>都在 Service 里</b>、都在授权校验之后判，
 * 常量与理由全文见 {@link QlzgReviewWaiverDO#REASON_MIN_LENGTH} 与
 * {@link QlzgReviewWaiverDO#REASON_MAX_LENGTH}。
 * 🔴 这与 {@code QlzgReviewModeSaveReqVO} 的形状<b>不同而结论一致</b>：
 * 那一个 VO 上有 {@code @Size(max = 500)}，因为它那边的下限之所以不能写注解
 * 是另一个理由（短于 10 字要先写一行 {@code rejected = 1} 的拒绝留痕，
 * 而注解会让那次尝试一个字都不留下）。
 * 本 VO 不写拒绝留痕，所以两半都收进 Service 反而更简单、也更整齐。
 *
 * <h3>🔴 本 VO <b>没有</b> {@code waivedBy}，也不会有</h3>
 * 那一列是责任落点，由 Service 自己从登录上下文取。
 * 收下来的话就等于允许「替别人签一个字」，
 * 而它在档案里与本人签的<b>长得一模一样</b>。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - BLOCK 逐条豁免 Request VO")
@Data
public class QlzgReviewRunWaiveReqVO {

    @Schema(description = "复核明细编号，即 qlzg_review_run.id。"
                    + "由工作台那条命中行给出，不接受规则编号——同一条规则在一份报告上"
                    + "可能命中多次（多次运行），而豁免的是【这一次的这一条】",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "9216")
    @NotNull(message = "复核明细编号不能为空")
    private Long runId;

    @Schema(description = "豁免理由原文，逐字落进 qlzg_review_run.waive_reason（varchar 500）。"
                    + "至少 10 字、最多 500 字，不足或超限都由服务端判并给出具体原因——"
                    + "刻意不在这里加校验注解，理由见本 VO 的类注释",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "该标的为在建工程，竣工日期由委托方书面确认（附件 3），"
                    + "R12 判定的「工期超期」不适用于本类标的")
    private String reason;

}
