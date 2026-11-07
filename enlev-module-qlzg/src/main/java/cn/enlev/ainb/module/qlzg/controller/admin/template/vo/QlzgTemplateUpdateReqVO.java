package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 改模板的<b>非版式</b>属性 Request VO
 *
 * <p>🔴 只有三个字段可改，而<b>没有</b> {@code categoryCode} / {@code reportType} /
 * {@code fileId} / {@code fieldMapping}：前两个改不了的理由见
 * {@link QlzgTemplateCreateReqVO} 的类注释；后两个只能由 {@code /parse} 与
 * {@code /save-mapping} 写 —— 它们是「从字节里扫出来的事实」与「人对着字节做的决定」，
 * 从一个通用改接口传进来的话，库里就能出现一份
 * 「映射表里有一个占位符、而 docx 里没有它」的行，而闸 B ① 是按<b>字节</b>查的，
 * 那条多出来的映射<b>永远不会被校验到</b>，也永远不会被渲染用到。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 改报告模板 Request VO")
@Data
public class QlzgTemplateUpdateReqVO {

    @Schema(description = "模板编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "模板编号不能为空")
    private Long id;

    @Schema(description = "新名称，空则不改", example = "住宅抵押技术报告（华东版）")
    @Size(max = 128, message = "模板名称最长 128 字")
    private String templateName;

    @Schema(description = "新的版本号文本，空则不改", example = "2027 修订版")
    @Size(max = 32, message = "版本号文本最长 32 字")
    private String versionNo;

    @Schema(description = "支持的作业档位（M0/M1/M2），null 则不改。"
                    + "🔴 传空数组会【被拒】：一份不声明任何档位的模板，"
                    + "成文时的选择器里找不到它，而它看起来完全正常",
            example = "[\"M0\"]")
    private List<String> supportsMode;

}
