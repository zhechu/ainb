package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 资料人工归类 Request VO（批量）
 *
 * <h3>🔴 批量、不是逐行</h3>
 * §11.1.3 的交互是「左边文件列表多选、右边类别按钮」，
 * 一次拖进来 20 份扫描件时，评估师选中的往往就是同一类。
 * 逐行下拉框的话，20 份要点 40 次（展开 + 选择），
 * 而「归类太麻烦」的直接后果是评估师干脆不归 ——
 * 于是 {@code category} 大面积为空，缺件检测的集合差右项少一半，R17 判「缺件」判得满屏红，
 * 最后这个功能被当成噪音关掉。
 *
 * <h3>🔴 {@code checklistItemCode} 也一起改</h3>
 * 类别与清单项是<b>两个维度</b>：一份委托合同是 {@code category=ENTRUST} +
 * {@code checklist_item_code=ENTRUST_CONTRACT}；委托方多给的一份说明函是
 * {@code category=OTHER} + {@code checklist_item_code=null}。
 * 只改类别不改清单项，会出现「类别已经是权属证明、但缺件面板仍然报缺不动产权证」——
 * 因为缺件检测看的是清单项编码，不看类别。
 *
 * <p>⚠️ 所以本接口的语义是「把这几份资料<b>整体</b>归到某个类别的某个清单项下」，
 * 留空 {@code checklistItemCode} 表示「归到类别、但不占任何清单项」。
 * 一次只能归到<b>一个</b>清单项，这限制了多选的实际用法（选中的 20 份必须是同一项）——
 * 而这是对的：20 份不同的资料本来就该分 20 次点。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料人工归类 Request VO")
@Data
public class QlzgMaterialClassifyReqVO {

    @Schema(description = "资料编号列表", requiredMode = Schema.RequiredMode.REQUIRED, example = "[4096,4097]")
    @NotEmpty(message = "资料编号列表不能为空")
    @Size(max = 500, message = "一次最多归类 500 份资料")
    private List<Long> ids;

    @Schema(description = "资料类别，见 QlzgMaterialCategoryEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "OWNERSHIP")
    @NotEmpty(message = "资料类别不能为空")
    @Size(max = 32, message = "资料类别长度不能超过 32 个字符")
    private String category;

    @Schema(description = "清单项编码，留空 = 不占任何清单项（委托方多给的说明函也要能存）",
            example = "OWNERSHIP_CERT")
    @Size(max = 64, message = "清单项编码长度不能超过 64 个字符")
    private String checklistItemCode;

}
