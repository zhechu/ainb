package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 报告<b>待填格</b> Response VO（作业台「按模板补齐」用）
 *
 * <h3>🔴 这不是「一行还没写的 {@code qlzg_report_field}」，而是「模板要、库里还没有的一格」</h3>
 * 两者的区别是本 VO 存在的全部理由：{@code qlzg_report_field.source_type} 是
 * {@code NOT NULL} 且<b>没有默认值</b>，那一列的注释写着它「把字段行的诞生点钉在
 * 『值被确定下来的那一刻』」—— 所以平台<b>不能</b>为待填格预先建空行，
 * 一份刚建出来的报告 {@code field/list} 返回 0 行是<b>正确</b>状态，不是数据丢了。
 * 于是「还差哪几格」这件事在库里<b>没有行</b>，只能由本 VO 在<b>读侧</b>派生出来。
 *
 * <h3>🔴 派生的事实源是<b>冻结</b>的 {@code section_schema_snapshot}，不是品类当前的那一列</h3>
 * 报告绑的是模板<b>版本</b>，版本行不可变；品类后来改了章节树，
 * 已建报告的格子清单<b>不该</b>跟着动。前端此前只能读品类当前定义
 * （{@code templateFieldKeyOptionsOf} + {@code mergeSectionFieldKeys}），
 * 那是同一件事的<b>第二份口径</b>：品类改一个字，作业台上就多出/少掉一格，
 * 而那一格存下去之后 {@code deriveSection} 反查不到节、静静地存成孤儿
 * （渲染照出、复核看不见）。所以清单由服务端按快照给，前端<b>不要</b>自己派生。
 *
 * <h3>⚠️ {@code sectionTitle} 与 {@code label} 是给<b>人</b>看的两半，缺一个前端就只能印机器名</h3>
 * 复核清单上「哪一格」此前只给 {@code field_key}（{@code basis_pricing}），
 * 而评估师手上那份 Word 里写的是「取价依据」。两半都在这一份响应里给齐，
 * 界面上就该印「评估依据 · 取价依据」
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告待填格 Response VO")
@Data
public class QlzgReportFieldPendingRespVO {

    @Schema(description = "这一格该落在哪一节（qlzg_report_section.id）。"
            + "🔴 前端保存时【必须】原样带上：留空的话服务端会按同一份快照再反查一次，"
            + "而同一键被多节声明时那一次会抛 REPORT_FIELD_SECTION_AMBIGUOUS",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "5120")
    private Long sectionId;

    @Schema(description = "章节码", requiredMode = Schema.RequiredMode.REQUIRED, example = "S06")
    private String sectionCode;

    @Schema(description = "章节标题（给人看的那一半）", example = "评估依据")
    private String sectionTitle;

    @Schema(description = "字段键", requiredMode = Schema.RequiredMode.REQUIRED, example = "basis_pricing")
    private String fieldKey;

    @Schema(description = "字段键的中文名（取自品类 param_schema 的标签），取不到时回落成字段键",
            example = "取价依据")
    private String label;

    @Schema(description = "计量单位，可空。🔴 unit = \"%\" 意味着库里存小数、界面显示百分数",
            example = "元")
    private String unit;

    @Schema(description = "建议的字段种类：TEXT / AMOUNT / RATE / AREA / COUNT / DATE。"
            + "🔴 取自品类 param_schema 的 field_kind（闸 A 的判据就是这一列），"
            + "没声明时回落 TEXT —— 回落成数值类的话，"
            + "评估师手填一个数会被闸 A 当成「AI 产的数」拦住，而报错说的是另一件事",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "TEXT")
    private String fieldKind;

    @Schema(description = "品类是否把这一项声明成必填（param_schema.required）。"
            + "🔴 它【不是】定稿闸的判据，只用来在界面上排序与标星", example = "true")
    private Boolean required;

    @Schema(description = "这一格是不是【按格判事实】的那一种。"
            + "🔴 true 的含义见 QlzgSectionFactExtractor#factBackedKeys：那一节的事实是"
            + "「一格一个布尔」（S04 价值类型三格、S06 四类依据、S08 三段披露、S12 三件），"
            + "读它的规则按【合取】判 —— 缺这一格不是「这一节短一段」，"
            + "而是少一个恒为 false 的布尔，那条规则会对每一份报告判红。"
            + "false 的那一批只要求整节有正文，五格里填任意一格就够", example = "true")
    private Boolean factBacked;

}
