package cn.enlev.ainb.module.qlzg.service.fielddef;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * 「一个值算不算没填」与「一个值该被叫成什么」—— 两条<b>全模块共用</b>的判定
 *
 * <h3>🔴 为什么要抽出来，而不是在两个 processor 里各写一份</h3>
 * 本模块有两条<b>写入校验</b>路径，判的是同一件事：
 * {@code QlzgSubjectAttrsProcessor#normalize}（品类 schema 定义的 {@code attrs}）与
 * {@code QlzgExtFieldValidator#normalize}（{@code qlzg_field_def} 定义的 {@code ext_json}）。
 * 两条都要回答「用户到底填了没有」，而这个答案直接决定<b>必填项报不报错</b>。
 *
 * <p>各写一份的后果不是「代码重复」，是<b>两个必填判定不一致</b>：
 * 一份认「空数组算没填」、另一份不认，于是同一个评估师在标的属性上留空一个必填项被拦住、
 * 在扩展字段上留空另一个必填项却存进去了。两处单看都对，
 * 而用户拿到的是「这系统的必填有时管有时不管」。
 *
 * <h3>🔴 只抽这三个，<b>不抽</b>类型归一化</h3>
 * {@code attrs} 的归一化是 <b>schema 驱动</b>的：{@code scale} / {@code rounding} / {@code range}
 * 逐键声明，因为它的值要进 {@code qlzg_subject_index} 投影、被 R01–R48 拿去做 SQL 比较，
 * D5 要求「同输入两次跑结果 bit 级一致」。
 * {@code ext_json} 的归一化是<b>控件契约驱动</b>的：只有 {@code valueType} 一个维度，
 * 没有精度声明，因为它的值<b>永远不进投影、永远不被规则读</b>（§11.20.4 铁律 1）。
 * 强行合出一个签名会逼着扩展字段那一侧凭空造出 {@code scale} 与 {@code range}，
 * 或者逼着标的属性那一侧把声明过的精度悄悄丢掉 —— 后者是 R06 那类规则要防的东西。
 *
 * <p>{@link #parseDateText} 不违反这条：它回答的是<b>「哪些日期文本算合法」</b>，
 * 与 {@link #isAbsent} 同属「两侧必须一致、否则用户看到两套规矩」的那一类判定；
 * 而<b>合法之后存成什么</b>仍然各归各 —— {@code ext_json} 原样存（不丢机构声明过的精度），
 * {@code attrs} 压成 {@code yyyy-MM-dd}（投影列是 MySQL 的 {@code date}）。
 *
 * @author 走进新时代
 */
public final class QlzgValueShapes {

    /**
     * 🔴 认这四形状，其中后两个是<b>曾经漏掉</b>的
     *
     * <p>Element Plus 的 {@code value-format} 用的是 dayjs 的记号，日期时间的常规写法是
     * {@code "YYYY-MM-DD HH:mm:ss"} —— <b>空格</b>分隔。而 {@code LocalDateTime.parse}
     * 只认 ISO 的 {@code 'T'}，于是那个最常规的格式<b>两种解析都失败</b>。
     *
     * <p>后果不是「报个错」那么轻：{@code datePicker} 的 {@code valueFormat} 是机构在
     * 字段管理页配的，配成日期时间之后，<b>这个宿主每一次保存都会失败</b>，
     * 而报错是「『2026-10-31 14:00:00』不是合法日期」—— 一句看起来像用户不会填的话。
     * 两处调用方的注释都写着「前端日期时间控件常带时分秒」，说的正是这一形状。
     */
    private static final DateTimeFormatter[] DATE_TIME_TEXT_FORMATS = {
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    };

    private QlzgValueShapes() {
    }

    /**
     * 「没填」的判定：null、空字符串、纯空白、空 Map、空 List 都算没填
     *
     * <p>🔴 空 Map / 空 List 也要算：{@code {"geo_location": {}}} 是前端
     * 「用户点开了地图但没选点」的正常产物，{@code {"date_range": []}} 是日期区间控件
     * 被清空的正常产物。当成填了的话，必填判定会放过一个空值，
     * 而类型归一化会走进对应的分支、报一句「缺 lng」——
     * 用户明明什么都没填，看到的却是一个讲不通的错误。
     */
    public static boolean isAbsent(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String s) {
            return s.isBlank();
        }
        if (value instanceof Map<?, ?> map) {
            return map.isEmpty();
        }
        if (value instanceof Iterable<?> iterable) {
            return !iterable.iterator().hasNext();
        }
        return false;
    }

    /**
     * 报错里的类型名。🔴 不直接用 {@code getClass().getName()}：
     * 用户看到的是 {@code java.util.LinkedHashMap}，那句话对谁都没有用
     */
    public static String typeName(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map) {
            return "一个对象";
        }
        if (value instanceof Iterable) {
            return "一个数组";
        }
        if (value instanceof Boolean) {
            return "布尔值 " + value;
        }
        if (value instanceof Number) {
            return "数字 " + value;
        }
        return value.getClass().getSimpleName() + "：" + value;
    }

    /**
     * 一段日期文本能不能读、读出来是哪个时刻
     *
     * <p>🔴 返回 {@code null} 表示「读不出来」，<b>不抛异常</b>：两个调用方要各自抛自己的
     *    业务异常（{@code attrs} 的那句会说「要的是 yyyy-MM-dd」，{@code ext_json} 的那句不会），
     *    在这里抛就把两句话合成了一句。
     *
     * <p>⚠️ 纯日期（{@code 2026-10-31}）返回的是<b>当天零点</b>。
     *    调用方若要保留「机构声明过的精度」，应当<b>原样存文本</b>、只用本方法判合法性
     *    （{@code QlzgExtFieldValidator#normalizeDate} 就是这么做的）；
     *    要压成纯日期的则取 {@code toLocalDate()}（{@code QlzgSubjectAttrsProcessor}）。
     *
     * @param value 原始文本，可为 null
     * @return 解析结果；null / 空白 / 认不出的形状一律返回 {@code null}
     */
    public static LocalDateTime parseDateText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return LocalDate.parse(text).atStartOfDay();
        } catch (DateTimeParseException ignored) {
            // 落到带时分秒的那几种
        }
        for (DateTimeFormatter format : DATE_TIME_TEXT_FORMATS) {
            try {
                return LocalDateTime.parse(text, format);
            } catch (DateTimeParseException ignored) {
                // 试下一种
            }
        }
        return null;
    }

}
