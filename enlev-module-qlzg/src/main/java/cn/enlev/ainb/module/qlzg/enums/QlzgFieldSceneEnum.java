package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

/**
 * 扩展字段的渲染场景 —— {@code qlzg_field_def.scene}
 *
 * <h3>🔴 复用 {@code FormWidgets/renderScene.ts} 的口径，不新造一套</h3>
 * 那边只有 {@code form} 与 {@code detail} 两个值，而且写得很明白：
 * 设计方案列过六个场景（表单 / 列表 / 详情 / 打印 / 审批 / 导出），
 * 但<b>只实现真的会生效的那两个</b> —— 「少给几个选项，好过给一个勾了不生效的复选框」。
 * 本枚举沿用同一条纪律：列表与导出由别处决定（{@code exportable} 那一列管导出），
 * 这里不再给一遍。
 *
 * <p>🔴 那边是小写、且是<b>数组</b>（{@code props.scenes: ['form','detail']}），
 * 这边是大写单值 + {@link #BOTH}。差别是刻意的：库里存一个值比存一个 JSON 数组好查
 * （{@code scene IN ('FORM','BOTH')} 是一句 SQL），而前端拿到 {@code BOTH}
 * 展开成 {@code ['form','detail']} 是一次映射，不是两套语义。
 *
 * <h3>为什么要有 BOTH，而不是让前端自己判断</h3>
 * 「填的时候要、看详情时不要」是真实需求（一个只在录入时用来带出默认值的字段，
 * 详情页再显示一遍是噪音），但<b>绝大多数扩展字段是两边都要的</b>。
 * 只有 FORM / DETAIL 两个值的话，机构每加一个字段都要勾两次，
 * 而漏勾一边的表现是「详情页少一个字段」—— 没人会怀疑到场景开关上。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgFieldSceneEnum {

    /** 只在新增 / 编辑表单里出现 */
    FORM("FORM", "新增 / 编辑"),

    /** 只在详情里出现 */
    DETAIL("DETAIL", "详情"),

    /** 两边都出现（默认值） */
    BOTH("BOTH", "表单与详情"),
    ;

    private final String scene;
    private final String description;

    public static QlzgFieldSceneEnum of(String scene) {
        for (QlzgFieldSceneEnum item : values()) {
            if (item.scene.equals(scene)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 这一行在 {@code requested} 场景下该不该出现
     *
     * <p>🔴 判据集中在这里，不要让调用方各写一次 {@code "BOTH".equals(scene) || scene.equals(x)}：
     * 查询字段清单（{@code QlzgFieldDefMapper#selectVisibleList}）与
     * 导出取列（I29-d）问的是同一个问题，两处各判一次就会漂 ——
     * 表现是「表单里填了、导出的 Excel 里没这一列」，而两边单看都对。
     *
     * @param requested 调用方要的场景，只会是 {@link #FORM} 或 {@link #DETAIL}
     */
    public boolean covers(String requested) {
        return this == BOTH || this.scene.equals(requested);
    }

    /**
     * 落库那一侧的等价问法：{@code scene IN (…)} 要列哪几个值
     *
     * <p>🔴 <b>从 {@link #covers} 派生</b>，不是另写一份清单。查询字段清单
     * （{@code QlzgFieldDefMapper}）走的是 SQL 的 {@code IN}，导出取列走的是内存过滤，
     * 两边问的是同一个问题；各写一份的话，加第四个场景时只会记得改一处，
     * 表现是「表单里出现了这个字段、导出的 Excel 里没有」。
     *
     * <p>🔴 认不出的 {@code requested} <b>抛异常，不返回空清单</b>。
     * 空清单在 Mapper 那一侧的含义是「不加这个条件」=「不按场景过滤」，
     * 于是把 {@code "form"}（小写，前端 {@code renderScene.ts} 的写法）误传进来会得到
     * <b>全部行</b>：HTTP 200、无异常、详情页里冒出来一堆本该只在表单出现的字段。
     * 这个错在界面上看起来像「场景开关没生效」，没人会怀疑到大小写上。
     *
     * @param requested 调用方要的场景，只会是 {@link #FORM} 或 {@link #DETAIL}；
     *                  传 {@code null} 表示不按场景过滤，返回空清单
     *                  （调用方据此<b>不加</b>这个条件，而不是加一个 {@code IN ()}）
     * @throws IllegalArgumentException {@code requested} 非 null 且不是本枚举的任何一个值
     */
    public static List<String> dbValuesFor(String requested) {
        if (requested == null) {
            return List.of();
        }
        if (of(requested) == null) {
            throw new IllegalArgumentException("未知的渲染场景：" + requested);
        }
        List<String> result = new ArrayList<>(values().length);
        for (QlzgFieldSceneEnum item : values()) {
            if (item.covers(requested)) {
                result.add(item.scene);
            }
        }
        return result;
    }

}
