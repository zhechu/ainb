package cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 发起一次测算 Request VO
 *
 * <h3>🔴 这一个接口<b>同时</b>是「参数确认闸提交」与「案例终选提交」</h3>
 * 不是把三件事塞进一个入口图省事，而是它们<b>必须在同一个事务里</b>：
 * <ul>
 * <li>口径冻结（{@code qlzg_param_snapshot}）的 {@code calculation_id} 必填，
 *     所以要先有测算行；</li>
 * <li>案例终选（{@code qlzg_case_match}）的 {@code calculation_id} 是 {@code NOT NULL}
 *     （脚本 03），同样要先有测算行；</li>
 * <li>而测算行要有 {@code input_snapshot}，它的内容就是上面两份。</li>
 * </ul>
 * 拆成三个接口的话，中间态是「有测算行、没有冻结口径」——
 * 而那一行 {@code status=SUCCESS}，看起来是一次跑完了的测算。
 * 这正是 D5③ 要防的事（「测算跑出来了，而口径没有冻结」）。
 *
 * <h3>🔴 {@link #paramItems} 直接复用 {@code QlzgParamConfirmItem} 那个 record</h3>
 * 不为它另造一个 VO：确认页拿到的是 {@code QlzgParamConfirmPreviewRespVO.Item}，
 * 逐条确认之后<b>原样回传</b>那 8 个字段（尤其是 {@code fallbackPath} ——
 * 它是「评估师看到的那一句」，冻结时不重跑查参，所以只能由客户端带上来）。
 * 中间多一层 VO 的话，那 8 个字段就要抄两遍，
 * 而漏抄 {@code fallbackPath} 的后果是溯源行少一句回退路径、<b>不报错</b>。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 发起测算 Request VO")
@Data
public class QlzgCalculationRunReqVO {

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "标的编号不能为空")
    private Long subjectId;

    @Schema(description = "评估方法码，取值见 §8.5 那 24 个；MVP 实现了 4 个",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "MARKET_COMPARISON")
    @NotBlank(message = "评估方法码不能为空")
    private String methodCode;

    @Schema(description = "参数确认闸的逐项确认结果。🔴 空列表等于「一个参数都没确认」，"
            + "而方法的必需参数清单非空时一律被 PARAM_CONFIRM_REQUIRED 拦下")
    @Valid
    private List<cn.enlev.ainb.module.qlzg.service.param.QlzgParamConfirmItem> paramItems;

    @Schema(description = "案例终选。🔴 只有比较法需要；"
            + "方法 requiresCaseSet() 为真而这里为空 → CALCULATION_CASE_REQUIRED")
    @Valid
    @Size(max = 100, message = "一次终选的案例不能超过 100 条")
    private List<CaseSelection> caseSelections;

    @Schema(description = "算法开关，例如现金流引擎的折现惯例。可空")
    private Map<String, Object> switches;

    /**
     * 一条案例的终选决定
     *
     * <p>🔴 <b>选中的与被剔除的都要提交</b>，不只是选中的那几条。
     * 召回面板给出的候选是一条一条被评估师看过并作了决定的，
     * 未提交的那些<b>不写行</b> —— 于是「他看过但没选」与「他压根没看到」在档案里无法区分，
     * 而 I4 复核要回答的恰好是「为什么没用那条更近的案例」。
     *
     * <p>🔴 {@code caseId} 必须出现在<b>本次</b>重跑的召回候选里，否则
     * {@code CASE_MATCH_CASE_NOT_IN_CANDIDATES}。这一条拦的是「拿一份过期候选列表提交」
     * 与「直接把 caseId 换成一条辖区外的案例」——后者若不拦，
     * 报告里会出现一条召回面板上从来没出现过的可比案例，
     * 而 {@code qlzg_case_match} 是 I4 复核时 {@code cases.*} 事实的唯一来源。
     */
    @Schema(description = "一条案例的终选决定")
    @Data
    public static class CaseSelection {

        @Schema(description = "案例编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
        @NotNull(message = "案例编号不能为空")
        private Long caseId;

        @Schema(description = "是否终选（采纳进测算）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        @NotNull(message = "是否终选不能为空")
        private Boolean selected;

        @Schema(description = "剔除理由。🔴 selected=false 时必填（CASE_MATCH_REJECT_REASON_REQUIRED）",
                example = "该案例来源为中介口头报价，成交价无法佐证")
        @Size(max = 255, message = "剔除理由不能超过 255 字")
        private String rejectedReason;
    }

}
