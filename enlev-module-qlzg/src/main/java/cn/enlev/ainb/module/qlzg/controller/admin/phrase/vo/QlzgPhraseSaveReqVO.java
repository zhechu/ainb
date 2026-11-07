package cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.Map;

/**
 * 管理后台 - 话术 创建/修改 Request VO
 *
 * <h3>🔴 五个字段<b>刻意不收</b>，全部由服务端派生</h3>
 * <table border="1">
 *   <tr><th>字段</th><th>为什么不收</th></tr>
 *   <tr><td>{@code tenantId} / {@code orgId}</td>
 *       <td>两列是「同一件事的两个记法」，<b>必须一起写</b>。
 *           收前端传值就等于允许把一条机构话术<b>提升成平台公共话术</b> ——
 *           一行 {@code tenant_id = 0} 而 {@code org_id = 某机构} 的数据，
 *           所有机构都看得见、而在每一家的候选列表里都排不到前面，
 *           没人会去查它为什么排第 9（见 {@code QlzgPhraseDO#orgId}）。</td></tr>
 *   <tr><td>{@code reviewStatus} / {@code reviewedBy} / {@code reviewedAt}</td>
 *       <td>审核走独立的 {@code /review} 端点。让「保存」顺带改审核状态，
 *           等于「我批准了我自己刚改的那段」，而 {@code reviewed_at}
 *           会记下这一刻，链条<b>看起来</b>是完整的。</td></tr>
 *   <tr><td>{@code usageCount}</td>
 *       <td>它是打分公式的一项，而<b>全部</b>价值就在于可信。
 *           能从前端写就意味着能把自己那条话术顶到第一位。</td></tr>
 *   <tr><td>{@code source}</td>
 *       <td>{@code FROM_AI_EDITED} 只由 M2 的沉淀动作写（归 I9），
 *           创建时一律 {@code MANUAL}。收了就等于允许一条 AI 原文
 *           自称「被评估师改写过」，从而拿到那 2 分加分。</td></tr>
 *   <tr><td>{@code placeholders}</td>
 *       <td>它是从 {@code content} 里<b>解析</b>出来的，不是独立事实。
 *           收前端传值就会出现「清单说用了 3 个键、正文里只有 2 个」，
 *           而写路径的校验是照着清单做的 —— 少的那个键永远不被校验。</td></tr>
 * </table>
 *
 * <h3>🔴 {@code content} 里<b>不许</b>出现双花括号</h3>
 * {@code {{x}}} 是 poi-tl 的模板语法，而话术正文是<b>值</b>不是模板 ——
 * 它会被整段塞进一个报告字段，poi-tl 不会再扫它一遍。
 * 所以从模板 docx 里复制一段带 {@code {{building_area}}} 的文字进话术库，
 * 最终报告正文里印的就是字面量 {@code {{building_area}}}。
 * 服务端按 {@code PHRASE_CONTENT_TEMPLATE_SYNTAX} 拒绝，
 * 理由与处置见 {@code QlzgPhrasePlaceholders} 类注释。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 话术创建/修改 Request VO")
@Data
public class QlzgPhraseSaveReqVO {

    @Schema(description = "编号，创建时不传", example = "1024")
    private Long id;

    @Schema(description = "话术名称。它是候选列表里唯一能被扫读的东西，"
            + "请写「划拨土地使用权限制」而不是「话术 3」",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "划拨土地使用权限制")
    @NotBlank(message = "话术名称不能为空")
    @Size(max = 255, message = "话术名称不能超过 255 个字符")
    private String phraseName;

    @Schema(description = "品类码。留空 = 通用品类（在每个品类的候选列表里都出现）。"
            + "填一个不存在的码会让它在任何一节都不出现，且不报错", example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    @Size(max = 64, message = "品类码不能超过 64 个字符")
    private String categoryCode;

    @Schema(description = "章节码。留空 = 不限章节（通用话术）", example = "S11")
    @Size(max = 64, message = "章节码不能超过 64 个字符")
    private String sectionCode;

    @Schema(description = "话术正文。支持单花括号 {field_key} 占位符，插入报告时替换成当前标的的字段值；"
            + "双花括号 {{x}} 是模板语法，这里不许出现",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "本次评估对象为坐落于{location}的房地产，建筑面积 {building_area} 平方米。")
    @NotBlank(message = "话术正文不能为空")
    @Size(max = 20000, message = "话术正文不能超过 20000 个字符（text 列按 utf8mb4 折算的上限）")
    private String content;

    @Schema(description = "引用的准则条款号，如「〔2018〕35 号 第二十条」。"
            + "弱引用，不校验存在性——真外键等 I30 准则与监管落地后再换",
            example = "〔2018〕35 号 第二十条")
    @Size(max = 64, message = "准则条款号不能超过 64 个字符")
    private String clauseRef;

    @Schema(description = "触发条件，键是标的属性的 field_key、值是字面量，语义是「全部相等才命中」。"
            + "不支持运算符、区间、或关系——那是复核规则 expr 的活儿",
            example = "{\"right_type\":\"划拨\"}")
    private Map<String, Object> triggerExpr;

    @Schema(description = "基础排序分，打分公式里唯一由人给的一项。留空按 0 处理", example = "0")
    private Integer scoreBase;

}
