package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 归类来源：{@code qlzg_material.classify_source}
 *
 * <p>🔴 与 {@code category} 是一对：category 说「归成了什么」，本列说「谁归的」。
 * 两档写同一张表同一套语义（§11.1.3），所以缺件检测与规则判定<b>不读本列</b> ——
 * 它只服务于两件事：① M1 下 {@code classify_confidence < 0.8} 时回落人工、前端标黄；
 * ② 出问题时能回答「这一批资料的类别是人填的还是模型猜的」。
 *
 * <p>⚠️ {@code MANUAL} 时 {@code classify_confidence} 恒为 NULL，不是 1.0000。
 * 人工归类没有「置信度」这个概念，填 1.0 是编一个不存在的度量 ——
 * 而它会被 M1 的统计当成「人工准确率 100%」读进去。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgClassifySourceEnum {

    /** 人工下拉选择（M0 的唯一来源） */
    MANUAL("MANUAL", "人工归类"),

    /** 🔴 多模态 + LLM 归类（M1，排 I8）。置信度低于 0.8 回落人工 */
    AI("AI", "AI 归类"),
    ;

    private final String source;
    private final String description;

    public static QlzgClassifySourceEnum of(String source) {
        for (QlzgClassifySourceEnum item : values()) {
            if (item.source.equals(source)) {
                return item;
            }
        }
        return null;
    }

}
