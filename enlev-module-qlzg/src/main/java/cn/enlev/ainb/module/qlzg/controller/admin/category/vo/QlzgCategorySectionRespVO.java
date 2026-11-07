package cn.enlev.ainb.module.qlzg.controller.admin.category.vo;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 品类章节树上的一节（<b>拍平后</b>的一行）← {@code GET /qlzg/category/section-list}
 *
 * <h3>为什么要有这个端点：{@code section_schema} 此前<b>只在后端内部流转</b></h3>
 * {@link QlzgCategoryRespVO} 刻意不吐 {@code sectionSchema}，理由是「只有报告模板设计器读得懂」。
 * 而 I4 把设计器与话术库都做出来了，于是有两处<b>必须</b>知道合法的章节码：
 * <ul>
 *   <li>话术表单的「挂在哪个章节」—— 写错一个字母，保存时被
 *       {@code PHRASE_SECTION_UNKNOWN} 拒掉，报错看得懂，但那一屏白填了；</li>
 *   <li>模板设计器的字段键下拉 —— 闸 B ① 的允许词表里有一块是
 *       {@code sectionSchema.declaredFieldKeys()}，前端拿不到它，
 *       下拉就只能靠「允许手输」兜底（见前端 {@code templateFieldKeyOptionsOf} 的注释）。</li>
 * </ul>
 *
 * <h3>🔴 拍平而不是给树</h3>
 * 两个消费方要的都是一份<b>码的清单</b>：话术表单要拿去填一个 select，
 * 设计器要把它并进去一个词表。给树的话两处都得各写一遍递归展开，
 * 而两份递归迟早会漂开（漂开的表现是「某一层的章节在下拉里选不到」）。
 * 层级信息用 {@code level} 这一列如实带下来，前端要缩进就按它缩进。
 *
 * <h3>🔴 顺序就是<b>声明顺序</b>，前端不要再 sort</h3>
 * 后端按 {@code nodes} 数组的深度优先序发出，而那份顺序是 §11 定的章节编排；
 * 闸 B ③ 的 {@code SECTION_SORT_VIOLATION} 判的也是它。前端按 {@code sort} 重排一遍，
 * 会出现「下拉里的顺序与报告目录的顺序不一样」，而两者本来是一回事。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 品类章节树的一节（拍平） Response VO")
@Data
public class QlzgCategorySectionRespVO {

    @Schema(description = "章节码，如 S11", requiredMode = Schema.RequiredMode.REQUIRED, example = "S11")
    private String code;

    @Schema(description = "章节标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "评估依据")
    private String title;

    @Schema(description = "层级，根节点是 1", example = "2")
    private Integer level;

    @Schema(description = "同一层内的排序号。🔴 响应本身已按声明顺序排好，不要据此重排", example = "3")
    private Integer sort;

    @Schema(description = "是否法定必备章节", example = "true")
    private Boolean required;

    @Schema(description = "依据条款号，可空", example = "〔2018〕35 号 第二十条")
    private String clauseRef;

    /**
     * 这一节声明的字段键
     *
     * <p>🔴 它是闸 B ① 允许词表的<b>第三块</b>（前两块是平台结构件与 param_schema 的全部键），
     *    而此前前端拿不到 —— 所以模板设计器的字段键下拉只能靠允许手输兜底。
     *    现在能拿到了，但<b>仍然要保留手输</b>：允许词表的第一块
     *    {@code QlzgTemplateModelKeys.structuralNames()} 是后端常量，
     *    抄一份到前端就是第二份真相。
     */
    @Schema(description = "这一节声明的字段键", example = "[\"valuation_basis\"]")
    private List<String> fieldKeys;

    public static QlzgCategorySectionRespVO of(QlzgSectionSchema.Node node) {
        QlzgCategorySectionRespVO vo = new QlzgCategorySectionRespVO();
        vo.setCode(node.code());
        vo.setTitle(node.title());
        vo.setLevel(node.level());
        vo.setSort(node.sort());
        vo.setRequired(node.required());
        vo.setClauseRef(node.clauseRef());
        vo.setFieldKeys(node.fieldKeys());
        return vo;
    }
}
