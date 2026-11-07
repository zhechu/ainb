package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 把一条话术插进报告 Request VO
 *
 * <h3>🔴 不收 {@code content}：正文由服务端渲染，不接受前端提交</h3>
 * 话术正文里有 {@code {{x}}} 占位符，替换要用<b>当前标的</b>的属性
 * （{@code QlzgPhraseService#renderForReport} 干的就是这件事，取不到值时它<b>拒绝</b>）。
 * 收前端传值的话，「渲染」这一步可以被整个跳过 ——
 * 前端把带 {@code {{building_area}}} 的原文直接提交上来，
 * 它就成了一段印着字面量花括号的报告正文，
 * 而出稿期闸 B <b>抓不到它</b>：闸 B 扫的是<b>渲染产物</b>里的残留，
 * 而这一段是<b>值</b>，poi-tl 不会再扫它一遍。
 *
 * <h3>🔴 {@code fieldKind} 一律由服务端落成 {@code TEXT}</h3>
 * 话术产出的是一整段散文。前端若能指定 {@code AMOUNT}，
 * 一条话术就能变成一个金额字段 —— 而闸 A 只拦
 * {@code source_type = AI} 的数值泄漏，{@code PHRASE} 不在它判据里，
 * 于是「话术库里那段免责声明」会作为<b>金额</b>进报告正文。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 插入话术 Request VO")
@Data
public class QlzgReportPhraseInsertReqVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "报告编号不能为空")
    private Long reportId;

    @Schema(description = "插进哪一节", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "章节编号不能为空")
    private Long sectionId;

    @Schema(description = "话术编号。它必须已经通过审核", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "512")
    @NotNull(message = "话术编号不能为空")
    private Long phraseId;

    @Schema(description = "字段键", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "liquidity_analysis")
    @NotBlank(message = "字段键不能为空")
    @Size(max = 100, message = "字段键不能超过 100 个字符")
    private String fieldKey;

    @Schema(description = "Word 里的占位符名", example = "变现能力分析")
    @Size(max = 100, message = "占位符名不能超过 100 个字符")
    private String placeholder;

    @Schema(description = "顺序", example = "30")
    private Integer sort;

}
