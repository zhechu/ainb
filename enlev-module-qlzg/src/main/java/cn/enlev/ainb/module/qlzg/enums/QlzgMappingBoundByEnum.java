package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code qlzg_template.field_mapping} 里一条映射是<b>怎么来的</b>
 *
 * <h3>🔴 本枚举存在的唯一理由：把「机器猜的」与「人确认过的」分开存</h3>
 * §11.17.3 的第 ① 条 UX 硬要求是「自动映射准确率 ≥ 90%，<b>且每一条都能单独撤销</b>」。
 * 「能撤销」的前提是<b>看得出哪一条是机器自己绑的</b> ——
 * 如果映射表里只有 {@code placeholder → field_key} 两列，
 * 评估师面对 40 条映射无法判断该复核哪几条，
 * 于是他只会看一眼「都绑上了」然后点发布。
 *
 * <h3>🔴🔴 {@link #AUTO_SIMILAR} 是整个设计器里最危险的一类，它<b>必须</b>人工确认</h3>
 * 按名字相似度猜出来的绑定，错的那一种<b>下游一个检查都抓不到</b>：
 * <ul>
 * <li>绑到的 {@code field_key} <b>存在</b> → 闸 B ①（正向）过；</li>
 * <li>那个字段<b>有值</b> → 渲染不残留，闸 B ③（真渲染）过；</li>
 * <li>值的<b>格式合法</b>（都是一个面积、都是一个金额）→ R13–R30 全过。</li>
 * </ul>
 * 于是「把套内面积绑到了建筑面积上」这件事，从设计器一路走到委托方手里都不会报错，
 * 而评估总价是按面积算的 —— 那是一份<b>每一个数都算对了、只是算的不是这个标的</b>的报告。
 * 🔴 所以 {@link #needsConfirmation()} 对本值返回 {@code true}，
 * 而 {@code QlzgTemplateGateB} 把「有一条 {@code AUTO_SIMILAR} 还没确认」当成<b>阻断项</b>。
 *
 * <p>🔴 反过来，{@link #AUTO_KEY} 与 {@link #AUTO_LABEL} <b>刻意不需要</b>确认：
 * 名字逐字相同还要人点一下，40 条就是 40 次点击，
 * 评估师会养成「全部勾选」的习惯，而那个习惯会让真正需要看的那几条一起被点过去。
 * §11.17.3 要的是「可撤销」，不是「必须逐条确认」。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgMappingBoundByEnum {

    /**
     * 占位符名与 {@code field_key} <b>逐字相同</b>（{@code {{building_area}}} → {@code building_area}）
     */
    AUTO_KEY("AUTO_KEY", "按字段键同名自动绑定"),

    /**
     * 占位符名与字段的<b>中文标签</b>逐字相同（{@code {{建筑面积}}} → {@code building_area}）
     *
     * <p>🔴 这一条不是锦上添花：评估师在自己的 Word 里写的是<b>中文</b>占位符，
     * 而 {@code field_key} 是英文。少了这条，中文模板的自动映射率是 0%，
     * 而 §11.17.3 要求 ≥ 90% —— 那个 90% 只有在「平台认得中文名」时才可能达到
     */
    AUTO_LABEL("AUTO_LABEL", "按字段中文名自动绑定"),

    /**
     * 🔴 按<b>编辑距离</b>猜的，{@link #needsConfirmation()} 为 {@code true}，见类注释
     */
    AUTO_SIMILAR("AUTO_SIMILAR", "按名字相似度推测，须人工确认"),

    /**
     * 平台结构件（章节区块 / 表格 / 图片位），取值见 {@code QlzgTemplateModelKeys}
     *
     * <p>🔴 它<b>不参与</b>字段映射，但<b>必须</b>在映射表里占一行：
     * 少了这一行，闸 B ① 会把 {@code {{#case_table}}} 判成「平台不认识的占位符」，
     * 而含案例对比表的模板<b>永远发布不了</b> —— 尽管 §11.17.2 明确要求支持那四种语法
     */
    STRUCTURAL("STRUCTURAL", "平台结构件，不参与字段映射"),

    /**
     * 评估师在设计器里手工指定
     */
    MANUAL("MANUAL", "人工指定"),
    ;

    private final String boundBy;
    private final String description;

    /**
     * 🔴 这一类映射在发布前<b>必须</b>被人工确认过，理由见类注释里关于
     * {@link #AUTO_SIMILAR} 的那一段（错绑一个存在的字段，下游那几道闸全过）
     */
    public boolean needsConfirmation() {
        return this == AUTO_SIMILAR;
    }

    public static QlzgMappingBoundByEnum of(String boundBy) {
        for (QlzgMappingBoundByEnum item : values()) {
            if (item.boundBy.equals(boundBy)) {
                return item;
            }
        }
        return null;
    }

}
