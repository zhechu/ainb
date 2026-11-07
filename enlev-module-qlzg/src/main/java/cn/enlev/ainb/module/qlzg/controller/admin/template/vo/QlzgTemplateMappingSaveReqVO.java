package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 保存映射面板编辑 Request VO —— §11.17.3 第 ①② 条的写入口
 *
 * <h3>🔴 {@code edits} 是<b>增量</b>，不是整张表</h3>
 * 没出现在清单里的条目<b>保持原样</b>。做成整张表覆盖的话，
 * 评估师在面板上改了第 3 行、前端把 40 行一起提交回来，
 * 而其中<b>他还没看过</b>的那几行会带着 {@code fieldKey = null} 回来 ——
 * 那等于一次点击解绑了三十几条。
 * 增量提交把「前端有没有把没动过的行原样带回来」这个隐患整个消掉。
 *
 * <h3>🔴 一条都没对上就<b>报错</b>，不静默忽略</h3>
 * {@code placeholder} 必须是<b>占位符原文</b>（含花括号与语法符号，例如
 * {@code {{#case_table}}}）。传名字（{@code case_table}）会一条都对不上，
 * 而「保存成功、什么都没变」正是它的表现 —— 所以
 * {@code TEMPLATE_MAPPING_EDIT_UNKNOWN} 当场把这件事说出来
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 保存模板占位符映射 Request VO")
@Data
public class QlzgTemplateMappingSaveReqVO {

    @Schema(description = "模板编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "模板编号不能为空")
    private Long templateId;

    @Schema(description = "本次要改的条目。🔴 增量：没出现在这里的条目保持原样",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "至少提交一条映射编辑")
    @Valid
    private List<Item> edits;

    /**
     * 一条编辑 —— 四个字段共同表达五种意图，靠<b>组合</b>而不是靠一个 {@code action} 枚举
     *
     * <p>🔴 组合的判读顺序<b>就是</b>语义，见
     * {@code QlzgTemplateDesignService.MappingEdit} 的注释：
     * {@code fieldKey} 非空 → 绑定；空 + 原因非空 → 解绑并填原因；
     * 空 + 原因也空 → 解绑（闸 B 随即报「未映射且没填原因」，阻断）；
     * 只有 {@code confirmed} → 确认 / 撤销确认一条 {@code AUTO_SIMILAR} 的推测绑定。
     * 🔴 用 {@code action} 枚举的话，「绑定 + 同时确认」这类组合要么造出六个枚举值，
     * 要么在实现里再判一次字段 —— 而字段组合<b>本身就是</b>那五种意图，没有歧义可消
     */
    @Schema(description = "映射面板上的一条编辑")
    @Data
    public static class Item {

        @Schema(description = "占位符【原文】，含花括号与语法符号。"
                        + "🔴 传名字会一条都对不上，见类注释",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "{{#case_table}}")
        @NotBlank(message = "占位符不能为空，且必须是原文（含花括号与语法符号）")
        private String placeholder;

        @Schema(description = "要绑到的字段键，空 = 解绑", example = "building_area")
        @Size(max = 64, message = "字段键最长 64 字")
        private String fieldKey;

        @Schema(description = "未映射的原因。🔴 §11.17.3 第 ② 条：未映射不禁止发布，"
                + "但必须写一句为什么 —— 那句话要随版本冻结、活 30 年",
                example = "本模板不含这一节")
        @Size(max = 200, message = "未映射原因最长 200 字")
        private String unmappedReason;

        @Schema(description = "确认 / 撤销确认，null = 不动这个标记。"
                        + "🔴 确认一条 AUTO_SIMILAR 的推测绑定是解掉"
                        + "「绑错到一个存在的字段」那个隐患的唯一动作 —— "
                        + "下游那几道闸一道都抓不到它",
                example = "true")
        private Boolean confirmed;
    }

}
