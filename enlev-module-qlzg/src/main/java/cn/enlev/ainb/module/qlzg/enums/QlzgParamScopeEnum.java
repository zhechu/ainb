package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code qlzg_category.param_schema} 里每一项的 {@code scope} 键
 *
 * <h3>🔴 这个枚举是脚本 06 新增的键，方案 V5 里没有</h3>
 * §8.1 说 {@code param_schema} 声明「该品类有哪些 {@code param_key}」，§10.2 又说
 * 「哪些 key 进 {@code qlzg_subject_index} 投影由 {@code param_schema} 里的
 * {@code indexed=true} 决定」，§10.4 说 {@code qlzg_report_field.field_key}
 * 「由 {@code param_schema} / {@code section_schema} 声明」。
 * 三句话合起来意味着 {@code param_schema} 是<b>一本共用字典</b>，里面同时住着三类东西，
 * 而「一个 key 属于哪一类」方案没说 —— 但 {@code indexed} 这个标记只对第一类有意义
 * （给一个测算参数标 {@code indexed=true} 是没有对应行为的，它根本不在 {@code attrs} 里）。
 * 所以脚本 06 给每一项加一个 {@code scope} 键把这件事说清楚。
 *
 * <h3>🔴 消费方必须按 scope 分派，不要靠 key 名前缀去猜</h3>
 * 前缀猜法在第一个品类上看着是对的（{@code building_area} 像标的属性、
 * {@code capitalization_rate} 像参数），而它<b>不报错</b>：
 * 猜错的结果是 I1 的投影逻辑把一个测算参数投进了 {@code qlzg_subject_index}，
 * 于是 R01–R48 读到一行永远为 NULL 的「标的属性」，判定静默地走另一个分支。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgParamScopeEnum {

    /**
     * 标的属性。进 {@code qlzg_subject.attrs}，其中 {@code indexed=true} 的再投影进
     * {@code qlzg_subject_index}（I1 的 {@code QlzgSubjectServiceImpl} 消费）
     */
    SUBJECT_ATTR("SUBJECT_ATTR", "标的属性"),

    /**
     * 测算参数。进 {@code qlzg_param}，按 {@code param_key} + 四维辖区查（§10.3）。
     * 🔴 {@code indexed} 对本 scope 无意义（I3 消费）
     */
    PARAM("PARAM", "测算参数"),

    /**
     * 报告字段。进 {@code qlzg_report_field}，闸 A 与 R06/R07/R18/R19 判定的就是它的渲染值。
     * 🔴 {@code indexed} 对本 scope 无意义（I4 消费）
     */
    REPORT_FIELD("REPORT_FIELD", "报告字段"),
    ;

    private final String scope;
    private final String description;

    public static QlzgParamScopeEnum of(String scope) {
        for (QlzgParamScopeEnum item : values()) {
            if (item.scope.equals(scope)) {
                return item;
            }
        }
        return null;
    }

}
