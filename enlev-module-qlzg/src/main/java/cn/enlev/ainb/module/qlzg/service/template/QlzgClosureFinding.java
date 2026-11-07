package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.enums.QlzgClosureFindingTypeEnum;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 闸 B 的<b>一条</b>发现 —— {@code placeholder_closure_detail} 里的一行
 *
 * <h3>🔴 键名在这里定一次，三个消费者都按它读</h3>
 * 写它的是 {@code QlzgTemplateGateB}，读它的是模板设计器（I4-g）、
 * {@code QlzgReportServiceImpl}（成文时把明细拼进报错）与 I26 的模板迁移助手。
 * 🔴 键名散在三个文件里各写一份字面量的话，改一个键就是<b>静默</b>弄坏两个消费者：
 * JSON 列读不到一个键不会报错，只会得到 {@code null}，
 * 于是「阻断项」那一栏永远是空的，而评估师看见的是「闸 B 全过」
 *
 * @param type        发现类型，取值见 {@link QlzgClosureFindingTypeEnum}
 * @param blocking    🔴 是否阻断发布。<b>逐条给出</b>而不是从类型推，
 *                    因为 {@code MISSING_REQUIRED_FIELD} 的阻断性取决于交付物类型，
 *                    见那个枚举的类注释
 * @param placeholder 涉及的占位符原文（含花括号）；与占位符无关的发现（章节 sort、渲染失败）为 {@code null}
 * @param fieldKey    涉及的 {@code field_key}；没有时为 {@code null}
 * @param message     🔴 一句<b>人能照着改</b>的话。它必须说清「改哪里」，
 *                    不能只说「不合法」—— 评估师不会写代码，
 *                    一句「占位符不合法」对他等于没说
 * @author 走进新时代
 */
public record QlzgClosureFinding(QlzgClosureFindingTypeEnum type, boolean blocking,
                                 String placeholder, String fieldKey, String message) {

    public static final String KEY_TYPE = "type";
    public static final String KEY_BLOCKING = "blocking";
    public static final String KEY_PLACEHOLDER = "placeholder";
    public static final String KEY_FIELD_KEY = "fieldKey";
    public static final String KEY_MESSAGE = "message";

    public QlzgClosureFinding {
        if (type == null) {
            throw new IllegalArgumentException("闸 B 的发现必须带类型，否则设计器没法分组显示");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("闸 B 的发现必须带一句人能读的话："
                    + "空消息在界面上显示成一行空白，评估师会以为平台坏了");
        }
    }

    public static QlzgClosureFinding blocking(QlzgClosureFindingTypeEnum type, String placeholder,
                                              String fieldKey, String message) {
        return new QlzgClosureFinding(type, true, placeholder, fieldKey, message);
    }

    public static QlzgClosureFinding advisory(QlzgClosureFindingTypeEnum type, String placeholder,
                                              String fieldKey, String message) {
        return new QlzgClosureFinding(type, false, placeholder, fieldKey, message);
    }

    /**
     * 写成 {@code json} 列的一行
     *
     * <p>🔴 用 {@link LinkedHashMap} 而不是 {@code HashMap}：
     * MySQL 的 {@code json} 列<b>会按键重排</b>（I29 在 {@code ext_json} 上已经栽过一次），
     * 所以「写进去的顺序」本来就保不住 —— 但 {@code toDetail()} 的返回值在
     * <b>进库之前</b>还要被响应体直接用一次（设计器解析完就地显示），
     * 那一次是保得住的，而 {@code type} 排在最前面读起来才像一句话
     */
    public Map<String, Object> toDetail() {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put(KEY_TYPE, type.getType());
        detail.put(KEY_BLOCKING, blocking);
        if (placeholder != null) {
            detail.put(KEY_PLACEHOLDER, placeholder);
        }
        if (fieldKey != null) {
            detail.put(KEY_FIELD_KEY, fieldKey);
        }
        detail.put(KEY_MESSAGE, message);
        return detail;
    }

    /**
     * 从 {@code json} 列读回来的一行还原
     *
     * <p>🔴 类型不认识时返回 {@code null} 而不是抛：一份 2031 年写的明细里
     * 可能有一个今天不认识的 {@code type}，抛异常会让模板详情页<b>整个打不开</b>，
     * 而正确的表现是「这一条看不懂，其余照常显示」
     */
    public static QlzgClosureFinding fromDetail(Map<String, Object> detail) {
        if (detail == null) {
            return null;
        }
        QlzgClosureFindingTypeEnum type =
                QlzgClosureFindingTypeEnum.of(asString(detail.get(KEY_TYPE)));
        if (type == null) {
            return null;
        }
        String message = asString(detail.get(KEY_MESSAGE));
        return new QlzgClosureFinding(type,
                Boolean.TRUE.equals(detail.get(KEY_BLOCKING)),
                asString(detail.get(KEY_PLACEHOLDER)),
                asString(detail.get(KEY_FIELD_KEY)),
                message == null || message.isBlank() ? type.getDescription() : message);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

}
