package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理后台 - 报告版本（清单行，<b>不含</b>快照正文） Response VO
 *
 * <h3>🔴 这里<b>刻意没有</b>「本版快照冻没冻章节」这一列</h3>
 * 答它要把 {@code snapshot_json}（{@code longtext}，一份报告几十 KB）逐版读回来，
 * 而 {@code QlzgReportVersionMapper#selectListByReportId} 存在的<b>全部理由</b>
 * 就是显式投影掉那一列。为清单页的一列把十几版快照全捞回来，
 * 等于把那个投影优化当场作废。
 * 那个事实改由 {@link QlzgReportVersionDiffRespVO#getSectionComparable()} 在
 * <b>点开某一版</b>时给 —— 那时两版快照本来就要读
 *
 * <h3>🔴 {@code diffFromPrev} 也不在这里</h3>
 * 那一列在库里恒为 {@code null}：定稿那条写路径<b>刻意不</b>算 diff
 * （见 {@code QlzgReportServiceImpl#writeVersionSnapshot} 的注释——两版快照都在库里，
 * diff 是纯读侧、任何时候都能补算的东西，晚做不丢数据）。
 * 红标一律走 {@code /version/diff} 现算，所以这一列<b>不要</b>透出给前端：
 * 透出一个恒空的列，前端就会去判它、判不出来就显示成「本版没有变更」，
 * 而真相是「这一列压根没人写」
 *
 * <h3>🔴 {@code chainHashAtVersion} 也<b>不</b>透出，与上面那条不同的理由</h3>
 * 它在 MVP 期恒为 {@code null}（链式哈希固化的是审批链，三级人审随 I30 交付），
 * 而「透出它」就等于要在版本清单上解释它为什么是空的 ——
 * 那句解释与复核人当下要做的事（看这一版改了什么）无关，
 * 却不解释又会被读成「这一版的哈希缺失，档案不完整」。
 * 两个都是坏结果，所以 I30 有值了再加回来。
 * ⚠️ {@code pdfFileId} 同样恒空但<b>留着</b>：它是「当年交出去的是哪一份文件」的第三个位置，
 * 空着读起来是「那一版没有 PDF」，那是一个真事实、不需要解释
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告版本（清单行） Response VO")
@Data
public class QlzgReportVersionRespVO {

    @Schema(description = "版本行编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "8192")
    private Long id;

    @Schema(description = "所属报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "第几版，只增不回退", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private Integer versionNo;

    @Schema(description = "本版变更摘要。🔴 第 1 版为空是设计：第 1 版没有「变更」，"
            + "强制它只会让所有人写「初始版本」", example = "按委托方要求把收益法折现率从 6.5% 调到 6.8%")
    private String changeSummary;

    @Schema(description = "该版 Word 文件编号。🔴 三个文件编号都快照下来的理由："
            + "定稿之后重新成文会换掉 qlzg_report.word_file_id，"
            + "所以「当年交出去的是哪一份文件」只有这一行答得出来", example = "777")
    private Long wordFileId;

    @Schema(description = "该版 Excel（计算成果表）文件编号", example = "778")
    private Long excelFileId;

    @Schema(description = "该版 PDF 文件编号，🔴 MVP 恒为空（Word→PDF 归 I7）", example = "779")
    private Long pdfFileId;

    @Schema(description = "定稿时刻", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime createTime;

    @Schema(description = "定稿人编号", example = "1")
    private String creator;

    @Schema(description = "定稿人姓名。🔴 与编号一起给：人名会被改，编号不会 —— "
            + "「这一版是谁定的」在档案意义上认的是编号，人名只是当下好读", example = "张三")
    private String creatorNickname;

    @Schema(description = "是否是报告当前指向的那一版（qlzg_report.current_version_id）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean current;

    @Schema(description = "有没有上一版可比。🔴 第 1 版为 false —— "
            + "此时前端应当显示「这是第一版，没有可比的上文」而不是「本版没有变更」，"
            + "两句话在复核人眼里是完全不同的结论",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean diffable;

}
