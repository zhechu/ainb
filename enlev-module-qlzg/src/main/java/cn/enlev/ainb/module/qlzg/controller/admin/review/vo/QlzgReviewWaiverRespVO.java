package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理后台 - 一条复核降级 / 关闭留痕 Response VO
 *
 * <h3>🔴 本 VO <b>只读</b>，没有任何配对的 Save VO</h3>
 * {@code qlzg_review_waiver} 只增不改不删，界面能做的只有「看」与「再提交一次新的变更」。
 * 🔴 所以别照 CRUD 配对约定给它补一个 {@code QlzgReviewWaiverSaveReqVO} ——
 * 那个类型存在的当天，就会有一个端点收下客户端传来的 {@code reason} 与 {@code ackText}
 * 去<b>更新</b>某一行，而 {@code reason} / {@code ack_text} 的性质是
 * 「他<b>当时</b>填的理由原文」与「他<b>当时</b>看到的告知原文」，
 * 改一个字它就不再是原文，我方在质询现场能说的只有「这是当时的原文」
 * （{@code QlzgReviewWaiverMapper} 类注释第三条）。
 *
 * <h3>🔴 {@link #ackText} 照原样下发，<b>不</b>做截断也<b>不</b>做转义</h3>
 * 配置页的历史列表要能让用户点开看「当时那段告知的全文」，
 * 而它必须与落库的那一段逐字相同 —— 截断或转义都会让
 * 测试 #34④ 那条断言在界面上失去参照物。
 * 🔴 前端渲染它要用<b>纯文本</b>（不要 {@code v-html}）：
 * 这一段是我方写的常量，今天没有 HTML；但把「文案可以是 HTML」写进契约之后，
 * 下一个改文案的人就没有约束了，而这段文字会被<b>逐字快照进档案</b>、
 * 30 年后由另一个人在另一个界面里读出来
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核降级 / 关闭留痕 Response VO")
@Data
public class QlzgReviewWaiverRespVO {

    @Schema(description = "留痕行编号", example = "1")
    private Long id;

    @Schema(description = "三级里改的是哪一级：ORG / PROJECT / REPORT", example = "ORG")
    private String waiveScope;

    @Schema(description = "作用域中文", example = "机构")
    private String waiveScopeName;

    @Schema(description = "无外键，含义由 waiveScope 决定：ORG→tenant_id、"
                    + "PROJECT→project_id、REPORT→report_id。🔴 三个 id 空间可以撞号，"
                    + "所以前端显示它时必须连同 waiveScope 一起显示", example = "1")
    private Long scopeRefId;

    @Schema(description = "报告编号；waiveScope = REPORT 时非空", example = "2048")
    private Long reportId;

    @Schema(description = "项目编号；waiveScope ∈ {PROJECT, REPORT} 时非空", example = "1024")
    private Long projectId;

    @Schema(description = "变更前档位", example = "ADVISORY")
    private String fromMode;

    @Schema(description = "变更后档位。恢复（OFF → ENFORCE）同样是一行", example = "OFF")
    private String toMode;

    @Schema(description = "理由原文。🔴 逐字下发，不截断：这一列的性质是"
                    + "「他当时填的那段话」，界面上显示成「…」会让读的人以为还有下半句")
    private String reason;

    @Schema(description = "操作人编号", example = "1")
    private Long waivedBy;

    @Schema(description = "操作人昵称", example = "张三")
    private String waivedByNickname;

    @Schema(description = "操作时的角色名快照，逗号相连，超 64 字截断后加「等」。"
                    + "🔴 存名字不存 id：角色 30 年后可能已改名、可能已被删")
    private String waivedByRole;

    @Schema(description = "法定告知勾了没有", example = "true")
    private Boolean statutoryAcknowledged;

    @Schema(description = "告知文案的逐字快照。🔴 非空 ⟺ 这是一次法定评估业务的知情降级，"
                    + "于是「本机构历史上做过几次知情降级」是一句 SQL")
    private String ackText;

    @Schema(description = "本次是不是被<b>程序性</b>拒绝了（没填理由 / 没勾告知）。"
                    + "🔴 拒绝也要留痕，而且它比一次成功的降级更值得看见——"
                    + "成功的降级有 ack_text 兜着，被拒的那次说明有人试图绕过它",
            example = "false")
    private Boolean rejected;

    @Schema(description = "生效起点")
    private LocalDateTime effectiveFrom;

    @Schema(description = "生效终点；为空 = 长期有效（不是「忘了写」）")
    private LocalDateTime effectiveTo;

    @Schema(description = "谁把它改回来的（恢复档位时回填）", example = "1")
    private Long revokedBy;

    @Schema(description = "谁把它改回来的（昵称）", example = "李四")
    private String revokedByNickname;

    @Schema(description = "什么时候改回来的（恢复档位时回填）")
    private LocalDateTime revokedAt;

    @Schema(description = "本次动作发生的时刻")
    private LocalDateTime createTime;

}
