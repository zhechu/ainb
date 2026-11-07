package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 缺件检测结果 Response VO
 *
 * <h3>🔴 这不是「阻断出报告」的判定，是「强制披露」的输入</h3>
 * R17 的处置不是不让出报告，而是把缺的事项写进报告的
 * 「估价的假设和限制条件」（GB/T 50291 报告四性：
 * 「对难以确定的事项应予以说明，并描述其对估价结果可能产生的影响」）。
 * 所以每一项都带 {@link MissingItem#lawBasis} ——
 * 评估师要靠它判断「这一项是该补、还是披露一下就能出」。
 * 只给一个「缺 3 项」的红点，评估师无从下手，最后就是无脑点掉。
 *
 * <h3>🔴 查询期计算，不落库</h3>
 * V4 在资料行上放过 {@code missing_flag}，那是一个会过期的物化副本：
 * 删掉一份资料、或改了 {@code qlzg_category.material_checklist}，它就与集合差不一致，
 * 而没有任何机制会发现 —— 它不报错，它只是让 R17 判错。
 *
 * <h3>⚠️ 不是纯粹的集合差</h3>
 * {@code min_count} 的存在说明「传了 2 张查勘照片、清单要求 4 张」<b>仍然是缺件</b>。
 * 集合差只回答「有没有」，回答不了「够不够」，
 * 所以每项返回的是三个数：应有 / 已到 / 还差。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 缺件检测结果 Response VO")
@Data
public class QlzgMaterialMissingRespVO {

    @Schema(description = "项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long projectId;

    @Schema(description = "品类编码", requiredMode = Schema.RequiredMode.REQUIRED, example = "RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "是否法定评估业务（影响 required=IF_STATUTORY 的清单项）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean statutory;

    @Schema(description = "清单里条件成立的项数（分母）", requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer requiredItemCount;

    /**
     * 🔴 恒等于 {@code requiredItemCount - missingItems.size()}，前端<b>不要</b>自己算这个差
     *
     * <p>三个数一起给，是因为缺件面板的标题就是一句话「应有 12 项、已到 3 项、缺 9 项」。
     * 只给两个数让前端减，减出来的那个数迟早会和后端的不一致 ——
     * 而 {@code min_count} 让「已到」有两种讲得通的定义
     * （「收到过东西」与「不用再管了」），前端按前者减、后端按后者算时，
     * 页面上就出现「应有 12、已到 4、缺 9」，谁都没写错，三个数加起来不是 12。
     * 这里的定义是<b>后者</b：完全满足（{@code presentCount >= requiredCount}）才算已到，
     * 详见 {@code QlzgChecklistEvaluator.Evaluation} 的类注释。
     */
    @Schema(description = "🔴 已完全满足的项数 = requiredItemCount - 缺件数",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private Integer arrivedItemCount;

    @Schema(description = "🔴 缺件列表，为空 = 齐备", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<MissingItem> missingItems;

    @Schema(description = "一个缺的清单项")
    @Data
    public static class MissingItem {

        @Schema(description = "清单项编码", requiredMode = Schema.RequiredMode.REQUIRED, example = "SURVEY_PHOTO")
        private String itemCode;

        @Schema(description = "清单项名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "查勘照片")
        private String name;

        @Schema(description = "🔴 法规依据。评估师靠它判断「该补、还是披露一下就能出」",
                example = "GB/T 50291-2015 第 6.2.3 条")
        private String lawBasis;

        @Schema(description = "应有份数", requiredMode = Schema.RequiredMode.REQUIRED, example = "4")
        private Integer requiredCount;

        @Schema(description = "已到份数", requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
        private Long presentCount;

        @Schema(description = "还差份数", requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
        private Long missingCount;

    }

}
