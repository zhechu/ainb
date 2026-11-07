package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 建模板 Request VO
 *
 * <h3>🔴 建与改是<b>两个</b> VO，不是一个带 {@code id} 的 {@code SaveReqVO}</h3>
 * 本仓的惯例是 {@code XxxSaveReqVO}（{@code id} 为空即新建），这里刻意破例：
 * {@code categoryCode} 与 {@code reportType} <b>建时必填、改时改不了</b> ——
 * 两者都是闸 B 的前提（品类决定字段清单与必填集，类型决定必填集的分派），
 * 改了它们等于换了一份模板，而已经绑好的映射与已经跑过的闸 B 结果都还留在行上，
 * 那是一份「校验结论属于另一份模板」的行，而它<b>看起来完全正常</b>。
 *
 * <p>🔴 合成一个 VO 的话，改的端点上那两个字段要么被静默忽略（前端以为改成功了），
 * 要么要在实现里加一句「传了但不许不一样」的校验 ——
 * 而<b>没有这个字段可传</b>是比校验更强的保证，
 * 与 {@code QlzgTemplateDesignService} 里不出现 {@code updateVersion} 这个方法名是同一条道理
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 建报告模板 Request VO")
@Data
public class QlzgTemplateCreateReqVO {

    @Schema(description = "模板名称", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "住宅抵押技术报告（本机构版）")
    @NotBlank(message = "模板名称不能为空")
    @Size(max = 128, message = "模板名称最长 128 字")
    private String templateName;

    @Schema(description = "适用品类码，必须是当前租户可见且启用的品类",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    @NotBlank(message = "适用品类不能为空")
    private String categoryCode;

    @Schema(description = "交付物类型：TECHNICAL 技术报告 / RESULT 结果报告。"
                    + "🔴 CALC_SHEET 会被拒 —— 测算成果表是 Excel，没有 docx 模板可设计",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "TECHNICAL")
    @NotBlank(message = "交付物类型不能为空")
    private String reportType;

    @Schema(description = "给人看的版本号文本，可空。⚠️ 与 qlzg_template_version.version_no"
            + "（int，单调递增）不是一回事", example = "2026 修订版")
    @Size(max = 32, message = "版本号文本最长 32 字")
    private String versionNo;

}
