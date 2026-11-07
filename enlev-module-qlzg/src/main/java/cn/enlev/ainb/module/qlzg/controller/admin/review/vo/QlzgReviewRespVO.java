package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理后台 - 一次机器复核的运行头 Response VO（{@code qlzg_review} 一行）
 *
 * <h3>🔴 {@link #passed} 是<b>三值</b>，前端不许把它渲染成一个布尔</h3>
 * {@code 1} = 跑了、没有问题；{@code 0} = 跑了、有 BLOCK 未清零（<b>这是事实，不是许可</b>，
 * ADVISORY 档下照样写 0）；{@code null} = <b>没跑</b>（OFF 档的 SKIPPED 行，
 * 或 FAILED 的运行 —— 我们不知道它会不会命中）。
 * 把 {@code null} 折成 {@code false} 的话，报告页会显示「复核未通过」（红），
 * 而真相是「我们不知道」，那个颜色应该是<b>灰</b>的
 * （{@code QlzgReviewRunStatusEnum} 类注释点名要求）。
 *
 * <h3>🔴 {@link #blockCount} 与 {@link #blockCountUnwaived} <b>同时下发</b>，不是二选一</h3>
 * 前者是<b>命中数</b>（含已豁免的），后者是<b>未清零数</b>（闸 C 的判据）。
 * 只给前者的话，工作台上「3 条 BLOCK」与清单里 1 条未豁免的行对不上，
 * 用户会当成前端算错了；只给后者的话，看不出「其中 2 条已经被人放行过」这件事 ——
 * 而那恰恰是下一个读档案的人要问的
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核运行头 Response VO")
@Data
public class QlzgReviewRespVO {

    @Schema(description = "运行编号，即 qlzg_report.gate_c_bypassed_run_id 要填的值", example = "5120")
    private Long id;

    @Schema(description = "报告编号", example = "3072")
    private Long reportId;

    @Schema(description = "复核的是哪一版（qlzg_report_version.id）。🔴 可空不是坏数据："
            + "定稿那一次复核发生在版本快照写入【之前】，所以闸 C 触发的那一行这里就是 null。"
            + "别为了让它非空而把复核挪到快照之后——那样闸 C 拦下来的东西已经写进了版本行，"
            + "「拦」就变成了「先放行再记录」", example = "8192")
    private Long reportVersionId;

    @Schema(description = "本次运行序号。🔴 历史清单里区分「这是第几次复核」靠的就是它"
            + "与 triggeredAt，而不是 create_time（那一列精度是秒，"
            + "一次定稿可能触发两次运行、两者落在同一秒内）", example = "RV-2026-0003")
    private String runNo;

    @Schema(description = "本次判定所用规则集的指纹（32 位十六进制）。"
            + "🔴 OFF 档的 SKIPPED 行为 null —— 没查过任何一条规则，"
            + "给一个指纹等于宣称「这份报告是按那一版规则判的」",
            example = "9f2c1a7b4e8d5036f1ab2c3d4e5f6071")
    private String ruleSetVersion;

    @Schema(description = "本次参与判定的规则条数 = 明细行数", example = "32")
    private Integer totalRules;

    @Schema(description = "BLOCK 命中数（含已豁免的）。闸 C 的判据不是它", example = "3")
    private Integer blockCount;

    @Schema(description = "WARN 命中数", example = "2")
    private Integer warnCount;

    @Schema(description = "INFO 命中数", example = "1")
    private Integer infoCount;

    @Schema(description = "🔴 未清零的 BLOCK 条数（已豁免的不计），现算不存列。"
            + "定稿入口上的闸 C 读的就是这个数。"
            + "🔴 出现在【历史清单】里时一律为 null（不是 0）：那要按 review_id 逐次现算，"
            + "而闸 C 只读最新一次。null 与 0 的区别在这里是实质性的——"
            + "0 会被读成「那一次也清零了」，而那是一句没有人查过的话", example = "1")
    private Integer blockCountUnwaived;

    @Schema(description = "三值：1 = 跑了且没有问题、0 = 跑了但有 BLOCK 未清零、"
            + "null = 没跑（OFF 的 SKIPPED 行或 FAILED 的运行）", example = "0")
    private Integer passed;

    @Schema(description = "运行自身的结局：OK / FAILED / SKIPPED", example = "OK")
    private String runStatus;

    @Schema(description = "运行结局中文。🔴 FAILED 的中文名是「复核未完成」不是「复核失败」："
            + "「失败」读出来是「这份报告没通过复核」（红叉语义），"
            + "而真相是「我们不知道它通没通过」（灰色问号）。理由见 QlzgReviewRunStatusEnum",
            example = "复核完成")
    private String runStatusName;

    @Schema(description = "本次定稿那一刻冻结的档位：ENFORCE / ADVISORY / OFF", example = "ADVISORY")
    private String gateCMode;

    @Schema(description = "档位中文", example = "提示复核")
    private String gateCModeName;

    @Schema(description = "耗时（毫秒）。🔴 OFF 档写 0 而不是 null —— "
            + "它是运维区分「引擎慢」与「引擎压根没被调用」的唯一便宜手段", example = "41")
    private Integer durationMs;

    @Schema(description = "触发人（点定稿的那个人）", example = "9001")
    private Long triggeredBy;

    @Schema(description = "触发人昵称。⚠️ 只有 /workbench 那一个端点补它，"
            + "/latest（报告页那条常驻黄条）【一律为 null】："
            + "黄条上显示的是条数与一个链接，没有人名的位置，"
            + "而它是报告页最热的一个请求（评估师边写边改时反复刷新）。"
            + "🔴 查不到用户时为 null，【不要】回填成工号字符串："
            + "历史清单的读者要认的是「哪一位点的定稿」，"
            + "而一个 9001 与一个「9001」在界面上长得一模一样，"
            + "看不出这一列到底是查过没有 —— 与 QlzgReviewWaiverRespVO 同一条纪律",
            example = "张三")
    private String triggeredByNickname;

    @Schema(description = "触发时刻")
    private LocalDateTime triggeredAt;

}
