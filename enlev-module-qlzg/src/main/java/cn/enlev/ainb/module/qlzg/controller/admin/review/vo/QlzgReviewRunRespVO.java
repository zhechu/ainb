package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理后台 - 复核运行明细 Response VO（{@code qlzg_review_run} 一行）
 *
 * <h3>🔴 一次运行的<b>每一条</b>规则各一行，不只是命中的那些</h3>
 * 「48 条都判过、其中 3 条命中」与「只看到 3 条」是两种完全不同的信任度：
 * 前者证明规则集跑全了，后者让人怀疑剩下 45 条是不是压根没跑。
 * 于是前端<b>不要</b>把 {@code hit = false} 的行折叠掉不给看 ——
 * 折叠可以，但要给出「其余 45 条均未命中」这句可展开的话。
 *
 * <h3>🔴 本 VO <b>不下发</b> {@code ruleName}，也不下发 {@code lawDomain} / {@code clauseRef}</h3>
 * 明细行是<b>自解释的快照</b>：{@code severity} 是当时的档位、{@code message} 是当时渲染出来的原文、
 * {@code hitDetail} 是当时判定用到的数值与阈值。{@code rule_code} 之所以是<b>裸 varchar</b>
 * 而不是外键，正是为了让「规则行后来被改名、被停用、被删」都不影响历史行读得懂
 * （{@code QlzgReviewRunDO} 类注释第二条）。
 *
 * <p>🔴 于是<b>不能</b>去 join 当前的规则行把名字取回来：改一次规则名，
 * 30 年档案里那一行的标题就<b>悄悄</b>变了，而变的这一列没有任何版本记录，
 * 也没有任何一处报错。工作台要显示名称的话，用规则配置页那份清单
 * （{@code /qlzg/review/rule/list}）按 {@link #ruleCode} 自己对 ——
 * 那是<b>当前</b>名称，前端要标明「按今天的规则名显示」。
 *
 * <h3>🔴 {@link #waived} 与 {@link #waivedProperly} <b>同时下发</b>，因为两者会不一致</h3>
 * 前者是 {@code waived} 那一列的原值，后者是闸 C 真正采信的判据（三列同时非空）。
 * 一行 {@code waived = 1} 而理由是空的<b>坏行</b>会出现「界面显示已豁免、闸 C 仍在拦」，
 * 只下发其中一个的话用户看到的是一个自己解释不了的矛盾。
 * 两个都给，前端才能把那一行标成「豁免不完整，请撤销后重填理由」——
 * 而<b>撤销</b>正是修好它的唯一手段（{@code QlzgReviewRunService#revokeWaiver} 的注释）
 *
 * <h3>🔴 {@link #errored} 为真时前端一律显示<b>灰色问号</b>，绝不是绿色对勾</h3>
 * 理由只有一句，但它是这套引擎最贵的纪律：<b>一条查不到事实的规则判成通过，
 * 比它判成命中危险得多 —— 命中会被人看见，通过会被归档 30 年。</b>
 * 此时 {@link #blocksFinalizeNow} 必然为假（{@code hit} 写的是 0，因为我们<b>不知道</b>它会不会命中），
 * 而拦下这份报告的是运行头那道独立的闸（{@code run_status = FAILED}），不是逐条 BLOCK 计数
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核运行明细 Response VO")
@Data
public class QlzgReviewRunRespVO {

    @Schema(description = "明细编号。🔴 豁免与撤销两个端点收的就是这个值",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "9216")
    private Long id;

    @Schema(description = "规则码（裸 varchar 引用，见类注释第二段：不去 join 规则行）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "R12")
    private String ruleCode;

    @Schema(description = "严重度【快照】BLOCK / WARN / INFO。🔴 可空，且空不是坏数据："
            + "① rule_code = NO_RULES 那一行（规则集为空时的占位行，不属于任何规则）；"
            + "② 规则行自己的 severity 列是空串（引擎明确拒绝替它回落一个档位）。"
            + "🔴 原样下发不回落——回落 BLOCK 会凭空多拦一道闸，回落 INFO 会让一条本该拦人的规则"
            + "静默变成提示", example = "BLOCK")
    private String severity;

    @Schema(description = "严重度中文名。🔴 severity 认不出来时下发【原串】，"
            + "与 QlzgReviewWaiverRespVO 的 fromMode / toMode 同一条纪律："
            + "档案页正是发现「这一行被写坏了」的唯一场合", example = "阻断")
    private String severityName;

    @Schema(description = "是否命中。🔴 未命中也落行（见类注释第一段）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean hit;

    @Schema(description = "🔴 这一条【压根没求值成功】。为真时前端显示灰色问号，"
            + "且 blocksFinalizeNow 必然为假——拦下报告的是运行头那道 FAILED 闸",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean errored;

    @Schema(description = "求值失败的原因原文（缺失的事实名，或 aviator 抛的异常原文）。"
            + "🔴 存原文不存错误码：aviator 的文案里已经带着变量名"
            + "（Could not find variable sections.missingRequiredCount），那正是排查的人要看的",
            example = "Could not find variable sections.missingRequiredCount")
    private String errorMsg;

    @Schema(description = "判定明细的 JSON 原文（含判定用到的原始数值【与阈值】）。"
            + "🔴 D6 验收项要求「每条 BLOCK 都能点开看到判定依据」："
            + "只写「不合规」而不写「实际 0.35、阈值 0.20」的话，"
            + "技术负责人写不出豁免理由——而无法复核的豁免等于没有豁免。"
            + "🔴 每条规则的形状互不相同，前端按 JSON 通用键值表渲染，不要为某几条规则写死结构",
            example = "{\"actual\":0.35,\"threshold\":0.20,\"tolerance\":0.01}")
    private String hitDetail;

    @Schema(description = "命中的章节码（可空）。该不该填由规则的 target_kind 决定",
            example = "S07-1")
    private String sectionCode;

    @Schema(description = "命中的字段键（可空），口径同 sectionCode", example = "building_area")
    private String fieldKey;

    @Schema(description = "「定位到正文」按钮点不点得动 = 两个锚点至少有一个。"
            + "🔴 由服务端算，不让前端自己判：判据散在前端的话，"
            + "哪天规则加了第四种锚点（例如定位到某一张测算表）前端不会跟着改，"
            + "表现是一批按钮永远是灰的",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean locatable;

    @Schema(description = "命中信息（由规则的 message_template 对着【同一份 env】渲染而来）。"
            + "🔴 渲染不出来的占位符【原样留着】，于是这里可能出现 ${...} 字面量："
            + "那是规则配置写坏了，不是前端渲染坏了，前端【不要】替它兜成一个空串——"
            + "兜掉之后配置页上那条规则永远修不好，因为没有任何地方能看出它坏了",
            example = "工期 420 天，超过上限 365 天")
    private String message;

    @Schema(description = "修改建议（由 suggestion_template 渲染，口径同 message）",
            example = "核对施工合同与开工令，确认开工日期是否录入有误")
    private String suggestion;

    @Schema(description = "🔴 waived 那一列的原值。它与 waivedProperly 会不一致，见类注释第三段",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean waived;

    @Schema(description = "🔴 闸 C 真正采信的判据：waived = 1 且 waived_by 非空且 waive_reason 非空白",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean waivedProperly;

    @Schema(description = "豁免人。🔴 只有技术负责人能豁免 BLOCK（§11.9.1 纪律 4），"
            + "而这一列存的是【当时是谁】——不是每次去查角色，因为角色会变", example = "9001")
    private Long waivedBy;

    @Schema(description = "豁免人昵称。🔴 查不到时下发 null，不退回工号字符串："
            + "退回的话「这个人已被删」与「这个人的昵称恰好是一串数字」在界面上无法区分",
            example = "张三")
    private String waivedByNickname;

    @Schema(description = "豁免理由【原文】。🔴 没有任何端点能改它：改一个字它就不再是原文，"
            + "而我方在质询现场能说的只有「这是当时的原文」。"
            + "「改写理由」的形状是先撤销、再重新豁免，三步在库里各留一行痕迹",
            example = "本项目为在建工程续建评估，工期含停工期 55 天，有施工日志为证")
    private String waiveReason;

    @Schema(description = "🔴 这一条【现在还在拦】定稿吗。闸 C 的判据就这一句，"
            + "由服务端从 QlzgReviewRunDO#blocksFinalizeNow() 取，前端【不要】自己重算："
            + "重算的话「命中 + 未豁免 + 是 BLOCK」三个条件就散落两处，"
            + "而漏掉 wasHit() 的后果是没命中的 BLOCK 规则也在拦人",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean blocksFinalizeNow;

    @Schema(description = "这一行最后一次被改动的时刻。⚠️ 本行的写路径只有豁免与撤销两个，"
            + "所以它实际就是「最后一次豁免动作」的时刻——但那是【实现事实】不是【契约】，"
            + "前端要标成「最后更新」而不是「豁免于」")
    private LocalDateTime updateTime;

}
