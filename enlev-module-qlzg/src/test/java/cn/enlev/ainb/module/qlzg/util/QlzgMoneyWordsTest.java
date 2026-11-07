package cn.enlev.ainb.module.qlzg.util;

import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgMoneyWords} 的双向用例
 *
 * <h3>🔴 这里最重要的一条是<b>往返</b>，不是任何单个值</h3>
 * R07（大小写金额一致，BLOCK）的判据是「解析出来的数 == 小写值」。
 * 而本系统<b>自己</b>生成大写金额（{@code final_value_in_words} 由 Service 从
 * {@code final_value} 算出，不接受前端提交）。于是「生成的能被解析回来」
 * 就是 R07 的地基 —— 生成侧写「壹仟元整」、解析侧只认「壹仟元」的话，
 * <b>每一份</b>由本系统生成的报告都会被 R07 判 BLOCK，
 * 而界面上看不出任何异常（两边都返回 200，只是复核红了）。
 *
 * <h3>🔴 解析失败一律断言 {@code null}，不断言抛异常</h3>
 * R07 把「解析失败」也算命中（脚本 07 的 R07 rule_desc）。
 * 若这里改成期望抛异常，就等于把 {@code parseWords} 的契约改了，
 * 而 I5 的事实装载器会照着这份契约实现。
 *
 * <h3>🔴 不起 Spring、不连库</h3>
 * 纯函数，与 {@code QlzgSeedRulePinTest} 同一条纪律。
 *
 * @author 走进新时代
 */
class QlzgMoneyWordsTest {

    /** 可表达的上限（不含），与 {@code QlzgMoneyWords.MAX_YUAN_EXCLUSIVE} 是同一个数 */
    private static final BigDecimal CEILING = new BigDecimal("10000000000000000");

    // ==================== ① 生成：整数部分 ====================

    @Test
    @DisplayName("整数部分的四种量级与节内位权")
    void generatesIntegerPart() {
        assertEquals("零元整", words("0"));
        assertEquals("壹元整", words("1"));
        assertEquals("壹拾元整", words("10"));
        assertEquals("壹佰元整", words("100"));
        assertEquals("壹仟元整", words("1000"));
        assertEquals("壹万元整", words("10000"));
        assertEquals("壹亿元整", words("100000000"));
        assertEquals("壹万亿元整", words("1000000000000"));
        assertEquals("玖仟玖佰玖拾玖万亿玖仟玖佰玖拾玖亿玖仟玖佰玖拾玖万玖仟玖佰玖拾玖元整",
                words("9999999999999999"), "上限之内那一个数（10^16 − 1）");
    }

    @Test
    @DisplayName("补零的两条规则：整节为零、本节不足四位")
    void insertsZeroCorrectly() {
        // 节内：中间的零要写，末尾的零不写
        assertEquals("壹佰零壹元整", words("101"));
        assertEquals("壹佰壹拾元整", words("110"));
        assertEquals("壹仟零壹元整", words("1001"));
        assertEquals("壹仟零壹拾元整", words("1010"));
        assertEquals("壹仟壹佰元整", words("1100"));

        // 🔴 跨节：整节为零时不写那一节的节权，但后面要补一个零
        assertEquals("壹亿零壹元整", words("100000001"),
                "壹亿<b>零</b>壹，不是壹亿壹 —— 少了这个零就读成「一亿一」，即 1.1 亿");
        assertEquals("壹万零壹元整", words("10001"));
        assertEquals("壹万亿零壹元整", words("1000000000001"));
        assertEquals("壹亿零壹万元整", words("100010000"),
                "低两节是 0001_0000 → 壹万，中间那节整节为零 → 补零");

        // 🔴 本节不足四位（首位是零）时也要补零
        assertEquals("壹万零壹佰元整", words("10100"));
        assertEquals("壹亿零贰仟元整", words("100002000"));
    }

    @Test
    @DisplayName("角分的四种形状，含「无角有分必须补零」")
    void generatesDecimalPart() {
        assertEquals("壹仟元整", words("1000"));
        assertEquals("壹仟元伍角整", words("1000.5"));
        assertEquals("壹仟元伍角陆分", words("1000.56"));
        assertEquals("壹仟元零陆分", words("1000.06"),
                "🔴 无角有分必须补「零」。写成「壹仟元陆分」不合规范，"
                        + "而且解析侧只认带零那一种 —— 两边必须同时改，往返用例钉着");
        assertEquals("零元伍角整", words("0.5"));
        assertEquals("零元零壹分", words("0.01"));
    }

    @Test
    @DisplayName("负数与舍入")
    void generatesNegativeAndRounds() {
        assertEquals("负壹仟元整", words("-1000"));
        assertEquals("负壹仟元零陆分", words("-1000.06"));

        // 🔴 舍入用 RESULT_SCALE + ROUNDING（与落库的 final_value 同一口径），
        //    所以大写金额说的是【库里那个数】，不是内存里那个还没舍入的数
        assertEquals("壹仟元零壹分", words("1000.005"), "HALF_UP 到 2 位");
        assertEquals("壹仟元整", words("1000.004"));
        assertEquals("壹仟元整", words("1000.000"));

        assertNull(QlzgMoneyWords.toWords(null),
                "null 原样返回 null，与 QlzgCalcNumbers.scale 同一口径。"
                        + "🔴 不许转成「零元整」：final_value 为 NULL 与为 0 是两件事，"
                        + "而一个 0 元的评估结论看起来像个算出来的数");
    }

    @Test
    @DisplayName("超出 10^16 元时抛，而不是硬造一个「兆」出来")
    void rejectsAboveTheCeiling() {
        assertThrows(IllegalArgumentException.class, () -> QlzgMoneyWords.toWords(CEILING));
        assertThrows(IllegalArgumentException.class, () -> QlzgMoneyWords.toWords(CEILING.negate()));
        // decimal(24,2) 存得下，但中文数词表达不了（「兆」在两岸三地口径不一致）
        assertThrows(IllegalArgumentException.class, () -> QlzgMoneyWords.toWords(new BigDecimal("1E+20")));
        // 上限之内那一分不抛
        assertNotNull(QlzgMoneyWords.toWords(new BigDecimal("9999999999999999.99")));
    }

    // ==================== ② 解析：严格 ====================

    @Test
    @DisplayName("hutool 静默算错的那两个值，这里必须算对")
    void parsesTheValuesHutoolGetsWrong() {
        // 🔴 实测 hutool Convert.chineseMoneyToNumber：
        //    「贰仟亿元整」→ -1863462912.00（int 溢出，符号都翻了）
        //    「壹万亿元零壹分」→ 10000.01（万亿被当成万，差 8 个数量级）
        //    一个静默算错的解析对 R07 是最坏的结果：matchesNumeric 必然为假 → 判 BLOCK，
        //    而报告里的金额其实是对的，评估师会去改那份本来正确的金额
        assertParsed("贰仟亿元整", "200000000000.00");
        assertParsed("壹万亿元零壹分", "1000000000000.01");
        assertParsed("人民币贰仟亿元整", "200000000000.00");
    }

    @Test
    @DisplayName("认这几个变体：人民币前缀、圆、正、负")
    void toleratesKnownVariants() {
        assertParsed("人民币壹仟元整", "1000.00");
        assertParsed("壹仟圆整", "1000.00");
        assertParsed("壹仟元正", "1000.00");
        assertParsed("负壹仟元整", "-1000.00");
        assertParsed("  壹仟元整  ", "1000.00", "首尾空白容忍");
        assertParsed("壹仟元", "1000.00",
                "不带「整」也认（R07 的 fix_hint 写的就是「含元整/元结尾」）");
        assertParsed("壹仟元伍角陆分整", "1000.56",
                "🔴 有「分」还带「整」不合 GB/T 50291，但它【没有歧义】，而 R07 是 BLOCK 级："
                        + "拒掉它等于让一份金额本来正确的报告被判「大小写不一致」，"
                        + "评估师会去改那个正确的金额。放宽这一处不会让解析算出错的数");
    }

    @Test
    @DisplayName("形状不合法一律 null——R07 把解析失败也算命中")
    void rejectsMalformedShapes() {
        List<String> malformed = List.of(
                "", "   ", "元伍角整",              // 没有整数部分
                "壹仟",                             // 没有「元」
                "壹贰拾元整",                       // 相邻两个数字没有位权
                "拾元整",                           // 省略了「壹」
                "零零元整",                         // 连着两个零
                "壹亿贰万亿元整",                   // 节权升序
                "壹万贰万元整",                     // 节权重复
                "一二三元整",                       // 小写数字
                "壹仟十元整",                       // 小写位权
                "壹仟元整整",
                "壹仟元整伍角",                     // 「整」不在末尾
                "壹仟元角整",                       // 角位上不是数字
                "壹仟元零分",                       // 分位上不是数字
                "壹仟元陆分",                       // 无角有分却没补零（生成侧恒会补）
                "壹仟元X角整"
        );
        for (String text : malformed) {
            assertNull(QlzgMoneyWords.parseWords(text),
                    "这个形状本该被拒：" + text
                            + "。🔴 放宽解析的后果不是「多认一个写法」，"
                            + "而是解析出一个错的数、然后 R07 拿它去比小写值");
        }
        assertNull(QlzgMoneyWords.parseWords(null));
    }

    @Test
    @DisplayName("解析结果的精度恒为 2——BigDecimal#equals 会比 scale")
    void parseResultAlwaysHasScaleTwo() {
        for (String text : List.of("壹仟元整", "壹仟元", "零元整", "壹万亿元零壹分")) {
            BigDecimal parsed = QlzgMoneyWords.parseWords(text);
            assertNotNull(parsed, "「" + text + "」本该能解析");
            assertEquals(2, parsed.scale(),
                    "「" + text + "」解析出来的 scale 不是 2：" + parsed
                            + "。🔴 本仓已经栽过一次（QlzgParamSnapshotServiceImplTest 里那个"
                            + "「值没变时不算一次变更」用例，0.0600 与 0.06 被 equals 判成不等）");
        }
    }

    // ==================== ③ 往返：两个方向必须互逆 ====================

    @Test
    @DisplayName("往返：手工挑的刁钻值")
    void roundTripHandPicked() {
        List<String> values = List.of(
                "0", "1", "9", "10", "11", "100", "101", "110", "1000", "1001", "1010", "1100",
                "10000", "10001", "10100", "11000", "100000000", "100000001", "100010000",
                "1000000000000", "1000000000001", "1000200030004", "9999999999999999",
                "0.01", "0.10", "0.50", "0.56", "0.99", "1000.06", "1000.50", "1000.56",
                "-1", "-1000", "-1000.06", "-0.01", "-9999999999999999.99"
        );
        for (String value : values) {
            assertRoundTrip(value);
        }
    }

    @Test
    @DisplayName("往返：单节扫一遍（每个节权 × 若干偏移 × 若干角分 × 正负）")
    void roundTripSingleGroupSweep() {
        long[] units = {1L, 10_000L, 100_000_000L, 1_000_000_000_000L};
        long[] deltas = {-9999L, -1000L, -100L, -1L, 0L, 1L, 100L, 1000L, 9999L};
        int checked = sweep(units, deltas, null, null);
        assertTrue(checked >= 400,
                "单节扫描只跑了 " + checked + " 个值，少于 400 —— 循环被改空了？"
                        + "🔴 一条恒绿的往返用例与「什么都没测」长得一模一样");
    }

    @Test
    @DisplayName("往返：两节组合扫一遍——这一批专打「跨节补零」")
    void roundTripTwoGroupSweep() {
        long[] high = {10_000L, 100_000_000L, 1_000_000_000_000L};
        long[] low = {1L, 10_000L, 100_000_000L};
        long[] highDeltas = {1L, 2L, 9999L};
        long[] lowDeltas = {0L, 1L, 100L, 1000L, 9999L};
        int checked = sweep(high, highDeltas, low, lowDeltas);
        assertTrue(checked >= 400,
                "两节扫描只跑了 " + checked + " 个值，少于 400 —— 循环被改空了？"
                        + "🔴 跨节补零是这个工具最容易写错的地方（壹亿零壹 / 壹亿壹），"
                        + "而单节扫描一个都碰不到");
    }

    @Test
    @DisplayName("角分的 100 种组合全部往返闭合，且四种末尾形状各至少出现一次")
    void everyJiaoFenCombinationRoundTrips() {
        List<String> generated = new ArrayList<>();
        for (int jiao = 0; jiao <= 9; jiao++) {
            for (int fen = 0; fen <= 9; fen++) {
                String value = "1000." + jiao + fen;
                generated.add(QlzgMoneyWords.toWords(new BigDecimal(value)));
                assertRoundTrip(value);
            }
        }
        assertEquals(100, generated.size());
        assertTrue(generated.stream().anyMatch(t -> t.endsWith("元整")));
        assertTrue(generated.stream().anyMatch(t -> t.endsWith("角整")));
        assertTrue(generated.stream().anyMatch(t -> t.matches(".*角[壹贰叁肆伍陆柒捌玖]分")));
        assertTrue(generated.stream().anyMatch(t -> t.contains("元零")),
                "「元零X分」这个形状一个都没生成出来 —— jiao==0 && fen>0 那一支被改掉了");
    }

    /**
     * 扫一批值做往返。{@code lowUnits} 为 {@code null} 时只扫单节
     *
     * @return 实际跑过的值的个数（用于非空转自检）
     */
    private static int sweep(long[] units, long[] deltas, long[] lowUnits, long[] lowDeltas) {
        int[] cents = {0, 1, 6, 10, 50, 56, 99};
        int checked = 0;
        for (long unit : units) {
            for (long delta : deltas) {
                long yuan = unit + delta;
                if (yuan < 0) {
                    continue;
                }
                List<Long> lows = new ArrayList<>();
                if (lowUnits == null) {
                    lows.add(0L);
                } else {
                    for (long lowUnit : lowUnits) {
                        if (lowUnit >= unit) {
                            continue;
                        }
                        for (long lowDelta : lowDeltas) {
                            lows.add(lowUnit + lowDelta);
                        }
                    }
                }
                for (long low : lows) {
                    for (int cent : cents) {
                        for (boolean negative : new boolean[]{false, true}) {
                            BigDecimal value = BigDecimal.valueOf((yuan + low) * 100 + cent).movePointLeft(2);
                            if (value.compareTo(CEILING) >= 0) {
                                continue;
                            }
                            if (negative) {
                                value = value.negate();
                            }
                            assertRoundTrip(QlzgCalcNumbers.plain(value));
                            checked++;
                        }
                    }
                }
            }
        }
        return checked;
    }

    /**
     * 🔴 往返断言用 {@code plain()} 比文本，不用 {@code compareTo}
     *
     * <p>{@code compareTo} 会把 {@code 1000} 与 {@code 1000.00} 判成相等，
     * 而 {@code final_value_in_words} 要对应的是<b>库里 {@code decimal(24,2)} 那个数</b>。
     * scale 漂了的话，「壹仟元整」与 {@code 1000}（scale 0）在报告上看不出区别，
     * 但 I5 的 {@code fields.amount_in_words} 事实一旦按 {@code equals} 比就会误报不一致
     */
    private static void assertRoundTrip(String value) {
        BigDecimal original = new BigDecimal(value).setScale(QlzgCalcNumbers.RESULT_SCALE,
                QlzgCalcNumbers.ROUNDING);
        String text = QlzgMoneyWords.toWords(original);
        assertNotNull(text, value + " 生成不出大写金额");
        BigDecimal back = QlzgMoneyWords.parseWords(text);
        assertNotNull(back, value + " → 「" + text + "」解析不回来。"
                + "🔴 这就是 R07 会误判 BLOCK 的那个形状：报告里的金额是对的，复核却说它不一致");
        assertEquals(QlzgCalcNumbers.plain(original), QlzgCalcNumbers.plain(back),
                value + " → 「" + text + "」→ " + QlzgCalcNumbers.plain(back) + "，往返不闭合");
    }

    private static String words(String value) {
        return QlzgMoneyWords.toWords(new BigDecimal(value));
    }

    private static void assertParsed(String text, String expected) {
        assertParsed(text, expected, null);
    }

    private static void assertParsed(String text, String expected, String message) {
        BigDecimal parsed = QlzgMoneyWords.parseWords(text);
        assertNotNull(parsed, "「" + text + "」本该能解析，实际返回 null。" + (message == null ? "" : message));
        assertEquals(expected, QlzgCalcNumbers.plain(parsed),
                "「" + text + "」解析错了。" + (message == null ? "" : message));
    }

}
