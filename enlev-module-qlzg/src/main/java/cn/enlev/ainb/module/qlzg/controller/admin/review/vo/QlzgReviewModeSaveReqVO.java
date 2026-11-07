package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewNoticeText;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverRecord;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 机构级复核档位变更 Request VO
 *
 * <h3>🔴🔴 本 VO <b>没有</b> {@code ackText} 字段，也不会有</h3>
 * 告知文案由服务端从 {@link QlzgReviewNoticeText#STATUTORY_ACK_TEXT} 快照进
 * {@code qlzg_review_waiver.ack_text}，<b>绝不接受客户端传上来的文本</b>。
 * 收下来的话，测试 #34④ 那条「落库内容与当时界面文案逐字相等」就无从验证 ——
 * 任何调用方都能塞一段「本平台对此不承担任何责任」进去，
 * 而那一行是我方在质询现场唯一能念出来的东西。
 * 客户端只提交 {@link #statutoryAcknowledged} 这个<b>布尔</b>：
 * 「他勾了没有」是一个事实，「他看到的文字是什么」由我方定义。
 *
 * <h3>🔴 {@link #reason} 必填，且<b>不接受</b>口头 / 线下审批代替</h3>
 * §11.9.2.7 第 5 条。最短字数由 {@link QlzgReviewWaiverDO#REASON_MIN_LENGTH} 定义，
 * 这里<b>刻意只</b>加 {@code @NotBlank} 而不加 {@code @Size(min = 10)}：
 * 短于 10 字要走「写一行 {@code rejected = 1} 的拒绝留痕、再抛
 * {@code REVIEW_WAIVER_REASON_REQUIRED}」这条路，
 * 而 Bean Validation 在进 Controller 之前就把请求打回去了，
 * 于是那次<b>尝试</b>一个字都不会留下。
 * 🔴 「有人在赶稿时想关掉复核」这条记录，比一次成功的降级更值得看见
 * （{@code QlzgReviewWaiverMapper#selectListByScope} 的注释）。
 * 上限 500 是列宽，超了会 {@code Data too long}，所以那半句要在这里拦。
 *
 * <h3>⚠️ 本 VO 同时是三级里<b>机构级</b>的入参</h3>
 * 项目级与报告级各自有一个子类补上 {@code projectId} / {@code reportId}
 * （{@link QlzgProjectReviewModeSaveReqVO} / {@link QlzgReportReviewModeSaveReqVO}），
 * 而 {@link #INHERIT} 这个取值<b>只对那两级合法</b> ——
 * 机构级的 {@code review_mode} 是 {@code NOT NULL DEFAULT 'ADVISORY'}，
 * 它没有「上一级」可以继承。
 * 在机构级传 {@code INHERIT} 的后果与传任何一个错字相同：
 * {@link QlzgReviewModeEnum#of} 按「配置坏了」回落 <b>ENFORCE</b>，
 * 于是档位被改成最严的一档、留痕如实记下 {@code to_mode = 'ENFORCE'}，
 * 而配置页一读回来就能看出这不是用户想要的那个动作。
 * 🔴 这是<b>要</b>的失败方式：它响亮、且落在严的一侧。
 *
 * <p>机构级的 {@code scope_ref_id} 是 {@code tenant_id}，由服务端从租户上下文取，
 * <b>不接受前端传</b> —— 理由写在
 * {@code QlzgReviewWaiverService#getOrgWaiverList} 的注释里
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 机构级复核档位变更 Request VO")
@Data
public class QlzgReviewModeSaveReqVO {

    /**
     * 「清空本级配置、回到继承上一级」这个动作的取值
     *
     * <p>🔴 <b>大写、逐字</b>比对，不做大小写归一：
     * 归一等于替调用方猜意图，而猜错的产物是一行<b>看起来完全正常</b>的假留痕
     *
     * <p>🔴 它<b>刻意不</b>进 {@link QlzgReviewModeEnum}：那个枚举是「三档」的唯一权威，
     * 而 {@code INHERIT} 不是一档，它是「本级不表态」——
     * 它解析出来的档位是上一级说的那个。塞进枚举的话，
     * {@code bypassesGateC()} / {@code runsRules()} 两个方法都要为一个
     * <b>不可能</b>出现在 {@code review_mode_effective} 里的取值编一个答案，
     * 而任何一个答案都是错的。
     * 🔴 所以留痕行的 {@code to_mode} 写的是<b>解析后的档位</b>，
     * 不是 {@code INHERIT} —— 档案里不该出现一个谁也解释不了的第四种取值
     */
    public static final String INHERIT = "INHERIT";

    @Schema(description = "目标复核档位：ENFORCE 强制 / ADVISORY 提示 / OFF 关闭。"
                    + "留空或写错都会被 QlzgReviewModeEnum#of 按「配置坏了」回落到 ENFORCE，"
                    + "所以前端应当只给这三个值",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "OFF")
    @NotBlank(message = "复核档位不能为空")
    private String reviewMode;

    @Schema(description = "变更理由原文，逐字落进 qlzg_review_waiver.reason（varchar 500）。"
                    + "至少 10 字，不足则本次变更被程序性拒绝并留痕",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "本机构内控要求法定评估业务全部由技术负责人二级复核，机器复核与之重复")
    @NotBlank(message = "变更理由不能为空")
    @Size(max = 500, message = "变更理由不能超过 500 个字符")
    private String reason;

    @Schema(description = "是否已阅读并确认法定评估告知。"
                    + "本次变更涉及法定评估业务且目标档位不是 ENFORCE 时必须为 true，"
                    + "否则抛 REVIEW_WAIVER_ACK_REQUIRED。"
                    + "告知文案由后端下发（GET /qlzg/review/config/notice），前端不得改写",
            example = "true")
    @NotNull(message = "请明确勾选或取消勾选法定评估告知")
    private Boolean statutoryAcknowledged;

    /**
     * 目标档位。🔴 走 {@link QlzgReviewModeEnum#of}，不在这里自己比字符串
     *
     * <p>⚠️ {@code @NotBlank} 已经挡掉了空值，所以这里落到「不认识」那一支
     * 只可能是错字，而 {@link QlzgReviewModeEnum#of} 对它的回答是 <b>ENFORCE</b>
     * （往严的一侧倒）。于是「前端传了个 {@code off}（小写）」的表现是
     * 档位被改成 ENFORCE、留痕写着 {@code to_mode = 'ENFORCE'}，
     * 而用户以为自己关掉了 —— 两处都返回 200。
     * 🔴 所以本方法<b>刻意不</b>做大小写归一：归一等于替调用方猜意图，
     * 而猜错的产物是一行<b>看起来完全正常</b>的假留痕。
     * 让它落到 ENFORCE，用户下一步就会发现报告定不了稿，那一次会被看见。
     */
    public QlzgReviewModeEnum toMode() {
        return QlzgReviewModeEnum.of(reviewMode);
    }

    /**
     * 勾没勾告知。🔴 {@code null} 由 {@code @NotNull} 挡在 Controller 之前，
     * 这里再判一次是为了让 {@link QlzgReviewWaiverRecord} 拿到一个确定的布尔
     */
    public boolean acknowledged() {
        return Boolean.TRUE.equals(statutoryAcknowledged);
    }

    /**
     * 本次动作是不是「清空本级配置、回到继承上一级」
     *
     * <p>🔴 只有项目级与报告级两级会调它（那两列可空 = 继承），
     * 且必须<b>先于</b> {@link #toMode()} 判：{@code of(INHERIT)} 认不出这个串，
     * 会按「配置坏了」回落 ENFORCE，于是「回到继承」被解释成「改成最严」——
     * 而留痕会把这次解释如实记下来，档案里就出现一行与用户意图相反的变更
     */
    public boolean inherits() {
        return INHERIT.equals(reviewMode);
    }

}
