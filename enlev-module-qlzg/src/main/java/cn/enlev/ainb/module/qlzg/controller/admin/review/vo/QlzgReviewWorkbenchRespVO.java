package cn.enlev.ainb.module.qlzg.controller.admin.review.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 复核工作台 Response VO（一份报告一屏读完）
 *
 * <h3>🔴 一个端点把整屏读完，<b>刻意不拆</b>成「报告头 / 运行头 / 明细清单」三个请求</h3>
 * 这一屏上的每个数字都要与它旁边的数字对得上：黄条上的「3 条 BLOCK 未清零」
 * 必须等于清单里 {@code blocksFinalizeNow = true} 的行数，
 * 而清单必须属于黄条指着的那一次运行。
 * 拆成三个请求的话，三个响应来自三个时刻 ——
 * 中间只要有人点了一次定稿（重跑一次闸 C、产出一批<b>新</b>明细行），
 * 用户看到的就是「黄条说 3 条、清单里 5 行」，而他无从判断是前端算错了还是数据变了。
 * 这类对不上的表现只有一种后果：用户认为界面在胡说，于是不再相信清单。
 *
 * <h3>🔴 {@link #workbenchVisible} 为 false 时，前端要<b>隐藏</b>入口，不是置灰</h3>
 * §11.9.2.6 第 8 条：ADVISORY 档下工作台<b>照常可用</b>
 * （BLOCK 清单、{@code hit_detail} 展开、逐条豁免全都在，只是「定稿」按钮不再被禁用）；
 * OFF 档下入口<b>隐藏</b>。
 * 理由是 OFF 的语义就是「功能不在」——
 * 留一个永远空的页面是 §11.9.2.0 理由 ① 说的那种<b>持续成本</b>：
 * 机构每天都要给评估师解释一遍「这个工作台你们忽略掉」。
 *
 * <p>🔴 这个判据由<b>服务端</b>下发而不是让前端自己算：
 * 「OFF 就隐藏」写在后端的话，将来加第四档（或某一档改成「隐藏但可查历史」）只改一处；
 * 写在前端的话，两个端各写一份，漂开的表现是
 * 「Web 上看不见、移动端还能点进去」—— 而这一屏在 MVP 只有 Web 端
 * （§11.16 那张表），所以漂开这件事<b>暂时</b>看不出后果，恰恰因此更容易发生。
 *
 * <h3>🔴 {@link #latest} 为 null 是<b>合法</b>状态，不是错误</h3>
 * 意思是「这份报告<b>从来没被机器复核过</b>」—— 一份刚建出来还没点过定稿的 DRAFT 就是这样。
 * 此时 {@link #runs} 是空清单，前端要显示「尚未运行机器复核」而不是「0 条问题」：
 * 后者读起来像「查过了，没问题」，而真相是一行都没查。
 * ⚠️ 与 OFF 档的区别：OFF 档<b>有</b>一行 {@code run_status = SKIPPED} 的运行头
 * （那次跳过也要留档），所以 {@code latest} 非空、{@code runs} 为空。
 * 两种「清单是空的」在档案上含义相反，前端<b>不要</b>合并成同一个空态文案。
 *
 * <h3>🔴 {@link #ruleSetVersionChanged} 是「红点」的判据，不是「报警」的判据</h3>
 * 为真只说明「这份报告是按另一批规则判的」，它<b>不影响</b>任何闸：
 * 已经定稿的报告不会因为规则改了而失效（那一版已经交出去了），
 * 在编的报告下一次定稿会自动按新的规则集重跑。
 * 前端把它渲染成一个红点 + 一句解释即可，<b>不要</b>做成一个挡住操作的弹层。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 复核工作台 Response VO")
@Data
public class QlzgReviewWorkbenchRespVO {

    // ==================== 报告上下文 ====================

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "报告号（给人看的那一个，不是主键）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "启凌估字〔2026〕第 0317 号")
    private String reportNo;

    @Schema(description = "报告名称", example = "某商业房地产抵押价值评估报告")
    private String reportTitle;

    @Schema(description = "报告状态：DRAFT / FINALIZED / VOIDED。"
                    + "🔴 只有 DRAFT 还能被「改数据让它不再命中」这条路救回来；"
                    + "已定稿的报告照样能豁免与撤销，但不会把它收回来"
                    + "（QlzgReviewRunController#revokeWaiver 的注释记着那条出路）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "DRAFT")
    private String reportStatus;

    @Schema(description = "报告状态中文。🔴 认不出来时下发【原串】，"
            + "与 QlzgReviewConfigController#scopeNameOf 同一条纪律", example = "草稿")
    private String reportStatusName;

    @Schema(description = "当前版本号", example = "3")
    private Integer versionNo;

    // ==================== 档位与放行 ====================

    @Schema(description = "🔴 这份报告【冻结】的档位（qlzg_report.review_mode_effective）。"
            + "它是报告创建时解析三级配置的结果，此后【永不】随配置变更而变——"
            + "否则质询现场问「这份报告过没过机器复核」，答案会随机构今天的配置漂移",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "ENFORCE")
    private String reviewModeEffective;

    @Schema(description = "档位中文", requiredMode = Schema.RequiredMode.REQUIRED, example = "强制复核")
    private String reviewModeEffectiveName;

    @Schema(description = "🔴 工作台入口该不该出现。OFF 档为 false，此时前端【隐藏】而不是置灰"
            + "（§11.9.2.6 第 8 条，理由见类注释第二段）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean workbenchVisible;

    @Schema(description = "这份报告是不是走了非强制通道（ADVISORY 与 OFF 同为真，两者【不】合并："
            + "差别在有没有留下机器复核的记录）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean gateCBypassed;

    @Schema(description = "被放行时那一次运行的编号。🔴 它必须与 latest.id 对得上；"
            + "对不上的话说明放行之后又跑过一次复核，而那一次的结论【没有】被放行过",
            example = "5120")
    private Long gateCBypassedRunId;

    // ==================== 本次复核 ====================

    @Schema(description = "最新一次复核的运行头。🔴 null = 这份报告【从来没被复核过】"
            + "（合法状态，见类注释第四段），此时 runs 为空清单")
    private QlzgReviewRespVO latest;

    @Schema(description = "最新一次运行的【全部】明细行，按 id 升序（= 规则的 sort 顺序）。"
            + "🔴 含未命中的行：一次运行的行数量级是 48，"
            + "「48 条都判过、其中 3 条命中」与「只看到 3 条」是两种完全不同的信任度。"
            + "🔴 OFF 档下这是【空清单】而不是 null：那一次跳过留了一行运行头、一行明细都没落",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<QlzgReviewRunRespVO> runs;

    @Schema(description = "这份报告的历次复核运行，新的在前（含 latest 那一行）。"
            + "🔴 清单里每一行的 blockCountUnwaived 一律为 null，"
            + "未清零数只有 latest 那一行算——理由见 QlzgReviewRespVO 那一列的说明。"
            + "🔴 前端【不要】按 create_time 重排：那一列精度是秒，"
            + "一次定稿可能触发两次运行（预览一次、提交一次）落在同一秒内，"
            + "重排会偶尔把顺序颠倒，而读者无从判断那是排错了还是真有人反着跑过")
    private List<QlzgReviewRespVO> history;

    // ==================== 规则集指纹 ====================

    @Schema(description = "【现在】跑一次复核会用到的规则集指纹（与引擎同一批行、同一个算法）",
            example = "9f2c1a7b4e8d5036f1ab2c3d4e5f6071")
    private String currentRuleSetVersion;

    @Schema(description = "🔴 latest.ruleSetVersion 与 currentRuleSetVersion 不等 → 在历史结论上标一个红点："
            + "「这份报告是按另一批规则判的」。不标的话，30 年后调档的人会把一个按旧口径得出的"
            + "「未命中」读成「查过、没问题」。"
            + "🔴 latest 为 null 或它的指纹为 null（OFF 档的 SKIPPED 行）时，本列一律 false："
            + "「没查过」与「按另一批规则查过」是两件事，前者不该亮红点——"
            + "它该亮的是那条灰条",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean ruleSetVersionChanged;

}
