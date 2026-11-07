package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 管理后台 - 给一格字段挂上「资料原文」依据 Request VO（I6-b）
 *
 * <h3>🔴 这是一个<b>单独</b>的动作，不并进 {@code saveFieldValue}</h3>
 * 「填一个值」与「指出这个值出自哪份资料的哪一段」在作业台上是<b>两个时刻</b>：
 * 评估师常常先把 20 个数一口气录完，回头再逐格去翻权证、翻查勘记录把出处钉上。
 * 并进 {@code QlzgReportFieldSaveReqVO} 的话，
 * 补一次出处就要把整格的值重新提交一遍 —— 而那会触发
 * 「值变了 ⇒ 已成的 Word 不作数」（{@code updateComposeStale}）与
 * 「值变了 ⇒ 之前的红标确认作废」两条连锁，
 * 于是<b>只补一个出处</b>这个动作会把已经确认过的红标打回未确认。
 * 评估师看到自己刚才的确认凭空消失，只会认为这个工具在乱改他的东西。
 *
 * <h3>🔴 三个字段全是<b>指针</b>，一个字的证据内容都不收</h3>
 * {@code snapshot_text} / {@code locator} / {@code snapshot_file_id} 六个证据列
 * 一律由服务端从资料行与 {@code QlzgTextParagraphs} 现取，
 * 前端提交不了其中任何一个 —— 让被举证的人自己写证据，
 * §11.8.3 那句「弹层内容 100% 来自 {@code qlzg_provenance}」就失去了前提。
 * 这条纪律由 {@code QlzgProvenanceWritePathGuardTest} 的第五禁令全仓扫描钉住。
 *
 * <h3>🔴 {@code paragraphNo} 是<b>人指认</b>的，不是抽取猜的</h3>
 * V5 给 MATERIAL 类的定位符是 {@code p{页码}#s{段落序号}}，
 * 而 MVP 的抽取产物（{@code text_content}）是 Tika 出的<b>扁平文本</b>，
 * 页边界没有被保留、{@code page_count} 只是一个总数 ——
 * 所以 {@code p{页码}} 在 MVP <b>推不出来</b>，落库的定位符是 {@code {文件名} s{段号}}。
 * 段号则必须由人在选择器上看着原文点出来：
 * 靠关键字猜段落的失败是<b>静默</b>的，
 * 猜错的那一段照样是一段合法的文字，弹层照样显示快照，
 * 而它不是报告上那个数的出处。这属于 I8（抽取产物带页边界）的活。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 给一格字段挂上资料原文依据 Request VO")
@Data
public class QlzgReportFieldMaterialAttachReqVO {

    @Schema(description = "报告字段编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "8192")
    @NotNull(message = "报告字段编号不能为空")
    private Long fieldId;

    @Schema(description = "资料编号。🔴 必须属于这份报告所在的项目，"
            + "否则报 MATERIAL_NOT_IN_PROJECT", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    @NotNull(message = "资料编号不能为空")
    private Long materialId;

    @Schema(description = "段落序号，从 1 开始（第 1 段是 1，不是 0）。"
            + "🔴 越界报 MATERIAL_PARAGRAPH_OUT_OF_RANGE，不回落成整篇正文 —— "
            + "回落会让界面显示得像「定位到了」",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    @NotNull(message = "段落序号不能为空")
    @Min(value = 1, message = "段落序号从 1 开始")
    private Integer paragraphNo;

}
