package cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 话术渲染 Response VO
 *
 * <h3>🔴 {@code warnings} 非空时前端<b>必须</b>显示出来，不能静默插入</h3>
 * 里面装的是「正文里有 {@code {{...}}} 或花括号结构不对，已<b>原样保留</b>」这类片段。
 * 它们不会让报告出错，但会<b>印在报告正文里</b> ——
 * 一段法定报告里出现 {@code {{building_area}}} 是形式瑕疵，
 * 而在插入那一刻只有前端知道用户正在做什么。
 * 静默插入与静默丢弃都是错的，理由见 {@code QlzgPhrasePlaceholders} 类注释。
 *
 * <p>🔴 反过来说，{@code warnings} <b>为空是常态</b>：
 * 写路径已经按 {@code PHRASE_CONTENT_TEMPLATE_SYNTAX} 拒收了双花括号，
 * 所以这里能收到警告的只有「写路径加这条校验之前存进去的存量行」
 * 与「有人手工改了库」两种。前端别把它做成一个总会弹的提示框。
 *
 * <h3>🔴 取不到值的占位符<b>不在</b> {@code warnings} 里，而是直接抛错</h3>
 * 那一档是 {@code PHRASE_PLACEHOLDER_UNRESOLVED}：正文里的 {@code {building_area}}
 * 在报告字段与标的属性两处都没有值（{@code building_area} 这一类键两边都可能有，
 * 报告字段优先；而 {@code client_name} 那一类<b>只</b>可能来自报告字段）。
 * 留在原文里插进去，报告正文就会出现一个看得见的
 * {@code {building_area}}；清空它，报告里就是一处语法完整、事实缺失的空格 ——
 * 后者更难发现。所以两样都不做，直接拒绝插入并说清是哪个键取不到。
 */
@Schema(description = "管理后台 - 话术渲染 Response VO")
@Data
public class QlzgPhraseRenderRespVO {

    @Schema(description = "话术编号", example = "1024")
    private Long phraseId;

    @Schema(description = "替换好的正文，可以直接作为报告字段的值",
            example = "本次评估对象为坐落于杭州市西湖区某路 1 号的房地产，建筑面积 1200 平方米。")
    private String content;

    @Schema(description = "原样保留的片段清单，非空时前端必须显示，理由见类注释")
    private List<String> warnings;

}
