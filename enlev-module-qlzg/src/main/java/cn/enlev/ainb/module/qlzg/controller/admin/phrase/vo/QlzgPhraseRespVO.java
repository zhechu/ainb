package cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 话术 Response VO
 *
 * <h3>🔴 三个 {@code xxxLabel} 由服务端给，不让前端自己翻枚举</h3>
 * 与 {@code QlzgFieldDefRespVO#widgetLabel} 同一条理由：前端要为了显示一个中文名
 * 去把枚举字典整个搬过去，而搬漏的表现是<b>界面上印着 {@code APPROVED}</b> ——
 * 那不是崩溃、不是报错，是一句给评估师看的英文常量。
 * I3-g-5 修的就是这一类（品类名 / 案例库类型名不再显示裸枚举码）。
 *
 * <h3>🔴 装配<b>逐字段显式</b>，不用 {@code BeanUtils.toBean}</h3>
 * DO 上的 {@code triggerExpr} 是 {@code Map}、{@code placeholders} 是 {@code List}，
 * 与本 VO 同名同型 —— 所以 {@code BeanUtils} 这条路<b>能编译过</b>，
 * 而它会在 {@code platform} 与三个 {@code xxxLabel} 这些<b>派生字段</b>上静默留 null
 * （DO 上没有对应属性，hutool 不报错、只是不 set）。
 * 逐字段写的话，漏一个在代码评审里立刻看得见。
 */
@Schema(description = "管理后台 - 话术 Response VO")
@Data
public class QlzgPhraseRespVO {

    @Schema(description = "编号", example = "1024")
    private Long id;

    @Schema(description = "话术名称", example = "划拨土地使用权限制")
    private String phraseName;

    @Schema(description = "品类码，空 = 通用品类", example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "品类名，服务端解析；品类码为空时也为空", example = "房地产抵押估价（住宅）")
    private String categoryName;

    @Schema(description = "章节码，空 = 不限章节", example = "S11")
    private String sectionCode;

    @Schema(description = "章节标题，服务端解析；章节码为空或解析不到时也为空", example = "特别事项说明")
    private String sectionTitle;

    @Schema(description = "话术正文（原文，占位符未替换）")
    private String content;

    @Schema(description = "从正文里解析出的单花括号占位符键，按首次出现顺序")
    private List<String> placeholders;

    @Schema(description = "引用的准则条款号", example = "〔2018〕35 号 第二十条")
    private String clauseRef;

    @Schema(description = "触发条件，全部相等才命中")
    private Map<String, Object> triggerExpr;

    @Schema(description = "基础排序分", example = "0")
    private Integer scoreBase;

    @Schema(description = "审核状态：DRAFT / APPROVED / REJECTED", example = "DRAFT")
    private String reviewStatus;

    @Schema(description = "审核状态中文名", example = "待审核")
    private String reviewStatusLabel;

    @Schema(description = "审核人编号", example = "1")
    private Long reviewedBy;

    @Schema(description = "审核时间")
    private LocalDateTime reviewedAt;

    @Schema(description = "机构编号，空 = 平台公共话术", example = "1")
    private Long orgId;

    @Schema(description = "命中次数（被插入过几份报告）", example = "37")
    private Integer usageCount;

    @Schema(description = "来源：MANUAL / FROM_AI_EDITED", example = "MANUAL")
    private String source;

    @Schema(description = "来源中文名", example = "人工编写")
    private String sourceLabel;

    @Schema(description = "是否平台公共话术。为真时正文与审核状态都不可改，只能复制一份成机构自有的再改",
            example = "false")
    private Boolean platform;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "更新时间")
    private LocalDateTime updateTime;

}
