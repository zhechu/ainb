package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code qlzg_category.param_schema} 里每一项的 {@code type} 键
 *
 * <h3>🔴 取值范围来自脚本 06 灌进去的那一份，不是想象出来的</h3>
 * 实测（{@code grep -o "'type', '[A-Z_]*'" | sort | uniq -c}）：
 * DECIMAL 15 / STRING 8 / ENUM 6 / INT 4 / DATE 2 / GEO 1。
 * 加一种类型要同时改这里、{@code QlzgParamSchemaItem} 的解析、以及
 * {@code QlzgSubjectServiceImpl} 的投影 —— 三处，漏一处就是「新品类的这个字段填了但规则读不到」。
 *
 * <h3>🔴 {@link #GEO} 是唯一一个不能进投影的类型</h3>
 * {@code qlzg_subject_index} 只有 {@code attr_value_str} / {@code attr_value_num} /
 * {@code attr_value_date} 三个标量列，存不下一个点。
 * 硬塞进 {@code attr_value_str} 等于让 R33（空间距离）去解析字符串 ——
 * 那正是 §1.6 铁律 1「规则判定不得落在需要解析的字符串上」要防的事，
 * 而 R33 真正走的是 MySQL 8 的 {@code ST_Distance_Sphere}，读的是 {@code attrs} 里的原始对象。
 * 所以脚本 06 给 {@code geo_location} 标的是 {@code indexed=false}，
 * 而 {@code QlzgCategoryServiceImpl} 见到「{@code GEO} + {@code indexed=true}」要抛
 * {@code CATEGORY_SCHEMA_INVALID}：那不是数据错，是品类定义错。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgParamTypeEnum {

    /** 定点数。🔴 全程 {@code BigDecimal}，禁止 {@code double}（§10.5 纪律 1） */
    DECIMAL("DECIMAL", "小数", true),

    /** 整数。投影时按 scale 0 存进 {@code attr_value_num} */
    INT("INT", "整数", true),

    /** 字符串。投影进 {@code attr_value_str}（varchar(255)，超长即 schema 选错了类型） */
    STRING("STRING", "文本", true),

    /** 枚举，取值受 {@code options} 约束。投影进 {@code attr_value_str} */
    ENUM("ENUM", "枚举", true),

    /** 日期 {@code yyyy-MM-dd}。投影进 {@code attr_value_date} */
    DATE("DATE", "日期", true),

    /** 经纬度 {@code {lng, lat}}。🔴 不可投影，见类注释 */
    GEO("GEO", "经纬度", false),
    ;

    private final String type;
    private final String description;

    /**
     * 能不能进 {@code qlzg_subject_index} 投影
     *
     * <p>🔴 只有 {@code scope=SUBJECT_ATTR} 且 {@code indexed=true} 的项才会问这个问题，
     * 所以本列是「类型层面能不能」，不是「这一项要不要」。
     */
    private final boolean projectable;

    public static QlzgParamTypeEnum of(String type) {
        for (QlzgParamTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

}
