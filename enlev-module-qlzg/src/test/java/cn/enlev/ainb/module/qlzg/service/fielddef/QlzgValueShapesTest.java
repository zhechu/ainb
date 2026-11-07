package cn.enlev.ainb.module.qlzg.service.fielddef;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static cn.enlev.ainb.module.qlzg.service.fielddef.QlzgValueShapes.parseDateText;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link QlzgValueShapes#parseDateText} 的单元测试
 *
 * <h3>🔴 这个类钉的是一个<b>已经发生过</b>的缺陷，不是一个假想边界</h3>
 * 两个调用方（{@code QlzgSubjectAttrsProcessor#normalizeDate} 与
 * {@code QlzgExtFieldValidator#normalizeDate}）原先都是「先 {@code LocalDate.parse}、
 * 再 {@code LocalDateTime.parse}」的两步解析，而 {@code LocalDateTime.parse} 只认 ISO 的
 * {@code 'T'} 分隔符。Element Plus 的 {@code value-format} 用的是 dayjs 记号，
 * 日期时间的<b>常规写法是空格分隔</b>的 {@code "YYYY-MM-DD HH:mm:ss"} ——
 * 两处代码的注释都写着「前端日期时间控件常带时分秒」，说的正是这一形状，
 * 而它恰好是读不出来的那一个。
 *
 * <p>后果不是「报个错」：{@code datePicker} 的 {@code valueFormat} 是机构在字段管理页配的，
 * 配成日期时间之后<b>这个宿主每一次保存都失败</b>，报错却是「『2026-10-31 14:00:00』不是合法日期」——
 * 一句看起来像用户不会填的话，而用户填得完全正确。
 *
 * <p>⚠️ 纯 JUnit，不继承 {@code BaseMockitoUnitTest}：这里测的是纯静态函数，没有协作者可 mock。
 *
 * @author 走进新时代
 */
class QlzgValueShapesTest {

    @Test
    @DisplayName("纯日期：读成当天零点——调用方若要保留精度应当原样存文本，只用本方法判合法性")
    void parsesPlainDate() {
        assertEquals(LocalDateTime.of(2026, 10, 31, 0, 0), parseDateText("2026-10-31"));
    }

    @Test
    @DisplayName("ISO 日期时间（'T' 分隔）：原本就认")
    void parsesIsoDateTime() {
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30, 5),
                parseDateText("2026-10-31T14:30:05"));
    }

    @Test
    @DisplayName("🔴 空格分隔的日期时间：这是 Element Plus 的常规 value-format，曾经两种解析都失败")
    void parsesSpaceSeparatedDateTime() {
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30, 5),
                parseDateText("2026-10-31 14:30:05"));
    }

    @Test
    @DisplayName("🔴 空格分隔、只到分钟：控件配成 YYYY-MM-DD HH:mm 时的产物")
    void parsesSpaceSeparatedDateTimeWithoutSeconds() {
        assertEquals(LocalDateTime.of(2026, 10, 31, 14, 30),
                parseDateText("2026-10-31 14:30"));
    }

    @Test
    @DisplayName("两端空白要容忍：文本框里带进来的空格不该被当成非法日期")
    void trimsSurroundingWhitespace() {
        assertEquals(LocalDateTime.of(2026, 10, 31, 0, 0), parseDateText("  2026-10-31  "));
    }

    @Test
    @DisplayName("认不出的形状一律 null，不抛异常——两个调用方要各自抛自己的业务异常")
    void returnsNullForUnreadableText() {
        assertNull(parseDateText(null));
        assertNull(parseDateText(""));
        assertNull(parseDateText("   "));
        // 🔴 13 月 45 日：合法性要真的验，不能只是「看起来像日期」
        assertNull(parseDateText("2026-13-45"));
        assertNull(parseDateText("昨天"));
        assertNull(parseDateText("2026/10/31"));
        // 只有时间、没有日期：ext_json 里 timePicker 的 valueType 是 string，走不到这里
        assertNull(parseDateText("14:30:05"));
    }

}
