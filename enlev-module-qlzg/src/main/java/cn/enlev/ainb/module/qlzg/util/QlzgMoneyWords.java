package cn.enlev.ainb.module.qlzg.util;

import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;

import java.math.BigDecimal;

/**
 * 中文大写金额 —— 双向，且<b>可证明互逆</b>
 *
 * <h3>🔴 改判：§11.4.4 说的「复用 starter-excel 的 {@code MoneyConvert} 并扩展」做不到</h3>
 * 那个类是 EasyExcel 的 {@code Converter<Integer>}（分→元的<b>数值</b>换算），
 * 全仓<b>零个调用点</b>，两个 {@code supportXxxKey()} 都直接
 * {@code throw new UnsupportedOperationException}，且没有任何中文能力。
 * 「扩展它」等于在 Excel starter 里塞一个与 Excel 无关的金额工具，
 * 而 R07 要在<b>复核</b>时读它 —— 那条路径根本不经过 Excel。
 *
 * <h3>🔴 也不能用 hutool 的 {@code Convert.chineseMoneyToNumber}，它会静默给出错的数</h3>
 * 实测（hutool 5.8.x）：
 * <ul>
 *   <li>{@code 贰仟亿元整} → <b>{@code -1863462912.00}</b>（int 溢出，符号都翻了）</li>
 *   <li>{@code 壹万亿元零壹分} → <b>{@code 10000.01}</b>（万亿被当成万，差了 8 个数量级）</li>
 *   <li>生成侧上限 {@code 10^14}，低于 {@code decimal(24,2)}；{@code 0.001} 会生成「整」</li>
 * </ul>
 * 🔴 一个<b>静默算错</b>的解析对 R07 是最坏的结果：
 * R07 的判据是 {@code parseOk && matchesNumeric}，解析出一个错的数之后
 * {@code matchesNumeric} 必然为假 → 判 BLOCK，
 * 而报告里的大写金额其实是<b>对的</b>。
 * 评估师拿到的提示是「大小写金额不一致」，他会去改那份本来正确的金额。
 *
 * <h3>🔴 两个方向放在同一个类里，是为了让它们<b>可证明互逆</b></h3>
 * 分成两个类（或一个自己写、一个用 hutool）的话，「生成的能被解析回来」
 * 这件事就<b>没有任何东西</b>保证了 —— 而它恰恰是 R07 的地基：
 * 生成侧写「壹仟元整」、解析侧只认「壹仟元」，那么每一份由本系统生成大写金额的报告
 * 都会被 R07 判 BLOCK，且看起来像「用户填错了」。
 * {@code QlzgMoneyWordsTest} 里那条往返用例钉的就是这件事。
 *
 * <h3>🔴 {@link #parseWords} 解析不出来返回 {@code null}，不抛异常</h3>
 * R07 把「解析失败」也<b>算作命中</b>（脚本 07 的 R07 rule_desc 明写），
 * 所以 null 是一个有语义的返回值，不是错误。抛异常的话，
 * I5 的事实装载器要在 48 条规则外面单独包一层 try —— 而那一层迟早会漏。
 *
 * @author 走进新时代
 */
public final class QlzgMoneyWords {

    /**
     * 可表达的上限（<b>不含</b>）：{@code 10^16} 元，即最大 {@code 9999_9999_9999_9999} 元
     *
     * <p>🔴 这个上限来自<b>中文数词本身</b>，不是拍的：四位一节、节权只有
     * {@code ""/万/亿/万亿} 四档（再往上「兆」「京」在两岸三地的口径<b>不一致</b>，
     * 兆既可能是 {@code 10^6} 也可能是 {@code 10^12}），四节即 16 位。
     *
     * <p>⚠️ 它<b>小于</b> {@code decimal(24,2)} 能存的范围，所以这里<b>刻意抛</b>
     * {@code IllegalArgumentException} 而不是硬造一个「兆」出来：
     * 一个口径不确定的节权会让同一份报告在两地读出两个数，
     * 而 {@code 10^16} 元（一京）对不动产评估是<b>不可能</b>出现的量级 ——
     * 全国一年的房地产成交额也在 {@code 10^13} 量级。真撞上就是上游算错了，
     * 该炸出来而不是该翻译成中文。
     *
     * <p>🔴 <b>public</b> 而不是 {@code private}：调用方（{@code QlzgCalcResultServiceImpl}）
     * 要在<b>抛之前</b>先拦一道，把 {@code IllegalArgumentException} 换成有 qlzg 错误码的
     * {@code CALC_RESULT_FINAL_VALUE_TOO_LARGE}。它要是自己抄一份上限，
     * 两边一旦漂开，那道前置拦截就形同虚设 —— 拦得住的照旧拦，拦不住的又变回「系统异常」。
     */
    public static final BigDecimal MAX_YUAN_EXCLUSIVE = new BigDecimal("10000000000000000");

    /** 下标即数值。🔴 用的是<b>大写</b>数字（壹贰叁…），不是 一二三 —— GB/T 50291 要求 */
    private static final String[] DIGITS = {"零", "壹", "贰", "叁", "肆", "伍", "陆", "柒", "捌", "玖"};

    /** 节内位权，下标即位序（个/拾/佰/仟） */
    private static final String[] SECTION_UNITS = {"", "拾", "佰", "仟"};

    /**
     * 节内位权的<b>数值</b>，与 {@link #SECTION_UNITS} 一一对应
     *
     * <p>🔴 刻意不用 {@code Math.pow(10, position)}：那是 double，
     * 而这是一条算钱的路径 —— 本仓的纪律是「全程 BigDecimal / 整数，显式 scale」
     * （{@code QlzgCalcNumbers} 类注释）。这里 double 恰好精确，
     * 但「恰好精确」不是下一个人改动时能看见的约束
     */
    private static final int[] SECTION_VALUES = {1, 10, 100, 1000};

    /** 节权。🔴 顺序与 {@link #parseWords} 里那三个分支必须一致 */
    private static final String[] GROUP_UNITS = {"", "万", "亿", "万亿"};

    private QlzgMoneyWords() {
    }

    /**
     * 数值 → 中文大写金额
     *
     * <p>🔴 先按 {@link QlzgCalcNumbers#RESULT_SCALE} 舍入一次，与落库的
     * {@code qlzg_calc_result.final_value}（{@code decimal(24,2)}）对齐：
     * 大写金额必须与<b>库里那个数</b>一致，而不是与内存里那个还没舍入的数一致 ——
     * 否则第 3 位小数会把「元整」变成「X分」，而 R07 判的是库里的值。
     *
     * <p>末尾的「整」规则：无角无分 → {@code …元整}；有角无分 → {@code …X角整}；
     * 有分 → {@code …[零]Y分}（<b>不带</b>整）。
     *
     * @param value {@code null} 原样返回 {@code null}，与 {@link QlzgCalcNumbers#scale} 同一口径。
     *              🔴 不转成「零元整」：{@code final_value} 为 NULL 与为 0 是两件事，
     *              而一个 0 元的评估结论<b>看起来像个算出来的数</b>
     * @return 形如 {@code 壹仟贰佰叁拾肆元伍角陆分}
     * @throws IllegalArgumentException 绝对值 ≥ {@code 10^16} 元，理由见 {@link #MAX_YUAN_EXCLUSIVE}
     */
    public static String toWords(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal scaled = value.setScale(QlzgCalcNumbers.RESULT_SCALE, QlzgCalcNumbers.ROUNDING);
        BigDecimal abs = scaled.abs();
        if (abs.compareTo(MAX_YUAN_EXCLUSIVE) >= 0) {
            throw new IllegalArgumentException("金额超出中文大写可表达的上限（不含 "
                    + MAX_YUAN_EXCLUSIVE.toPlainString() + " 元）：" + scaled.toPlainString());
        }
        long cents = abs.movePointRight(2).longValueExact();
        long yuan = cents / 100;
        int jiao = (int) ((cents / 10) % 10);
        int fen = (int) (cents % 10);

        StringBuilder sb = new StringBuilder(32);
        if (scaled.signum() < 0) {
            sb.append('负');
        }
        sb.append(yuanToWords(yuan)).append('元');
        if (jiao == 0 && fen == 0) {
            sb.append('整');
        } else if (fen == 0) {
            sb.append(DIGITS[jiao]).append("角整");
        } else if (jiao == 0) {
            // 🔴 无角有分必须补一个「零」：「壹仟元零陆分」，写成「壹仟元陆分」不合规范，
            //    而 parseWords 也只认带零那一种 —— 两边必须同时改，往返用例钉着
            sb.append('零').append(DIGITS[fen]).append('分');
        } else {
            sb.append(DIGITS[jiao]).append('角').append(DIGITS[fen]).append('分');
        }
        return sb.toString();
    }

    /**
     * 中文大写金额 → 数值，<b>严格</b>解析
     *
     * <p>认这些变体：前缀「人民币」、{@code 圆}＝{@code 元}、{@code 正}＝{@code 整}、
     * 前缀「负」。其余一律不放宽 ——
     * 🔴 尤其不认小写的 {@code 十/百/千/一/二}：GB/T 50291 要求大写，
     * 而放宽的后果不是「多认一个写法」，是<b>解析出一个错的数</b>的风险面变大。
     *
     * @return 精度恒为 2（{@code 1000.00} 而不是 {@code 1000}），与 {@link #toWords} 互逆；
     *         形状不合法时返回 {@code null}
     */
    public static BigDecimal parseWords(String text) {
        if (text == null) {
            return null;
        }
        String rest = text.trim().replace('圆', '元').replace('正', '整');
        if (rest.startsWith("人民币")) {
            rest = rest.substring(3);
        }
        boolean negative = false;
        if (rest.startsWith("负")) {
            negative = true;
            rest = rest.substring(1);
        }
        int yuanIndex = rest.indexOf('元');
        if (yuanIndex <= 0) {
            // 🔴 == 0 也拒：「元伍角」没有整数部分，而生成侧恒会给出「零元…」
            return null;
        }
        Long yuan = parseYuanSection(rest.substring(0, yuanIndex));
        if (yuan == null) {
            return null;
        }
        int[] jiaoFen = parseJiaoFen(rest.substring(yuanIndex + 1));
        if (jiaoFen == null) {
            return null;
        }
        // 🔴 不会溢出：节权严格递减且不重复 ⇒ yuan < 10^16，×100 之后仍远小于 Long.MAX_VALUE
        BigDecimal result = BigDecimal.valueOf(yuan * 100 + jiaoFen[0] * 10L + jiaoFen[1]).movePointLeft(2);
        return negative ? result.negate() : result;
    }

    /**
     * 四位一节，从<b>高</b>节往低节写
     *
     * <p>🔴 补「零」的两条规则，缺一条就会写出读不通的金额：
     * <ol>
     *   <li>整节为 0 → 不写节权，但记下「后面若非空要先补零」
     *       （{@code 1_0000_0001} → 壹亿<b>零</b>壹，不是壹亿壹）；</li>
     *   <li>本节不足四位（首位是 0）→ 也要补零
     *       （{@code 1_0001} → 壹万<b>零</b>壹）。</li>
     * </ol>
     */
    private static String yuanToWords(long yuan) {
        if (yuan == 0) {
            return "零";
        }
        int[] groups = new int[GROUP_UNITS.length];
        int groupCount = 0;
        for (long remaining = yuan; remaining > 0; remaining /= 10000) {
            groups[groupCount++] = (int) (remaining % 10000);
        }
        StringBuilder sb = new StringBuilder(24);
        boolean zeroPending = false;
        for (int i = groupCount - 1; i >= 0; i--) {
            int group = groups[i];
            if (group == 0) {
                zeroPending = true;
                continue;
            }
            if (sb.length() > 0 && (zeroPending || group < 1000)) {
                sb.append('零');
            }
            sb.append(sectionToWords(group)).append(GROUP_UNITS[i]);
            zeroPending = false;
        }
        return sb.toString();
    }

    /** 一节（1–9999）→ 中文。🔴 节<b>内</b>末尾的 0 不写（100 → 壹佰，不是壹佰零零） */
    private static String sectionToWords(int section) {
        StringBuilder sb = new StringBuilder(8);
        boolean zeroPending = false;
        for (int position = 3; position >= 0; position--) {
            int digit = section / SECTION_VALUES[position] % 10;
            if (digit == 0) {
                zeroPending = sb.length() > 0;
                continue;
            }
            if (zeroPending) {
                sb.append('零');
                zeroPending = false;
            }
            sb.append(DIGITS[digit]).append(SECTION_UNITS[position]);
        }
        return sb.toString();
    }

    /**
     * 解析「元」之前那一段
     *
     * <p>🔴 三个累加器的分工：{@code number} 是<b>待定位权</b>的那个数字，
     * {@code section} 是本节（万以下）已累加的值，{@code result} 是已完成的节。
     * 撞上节权（万/亿/万亿）时 {@code result += (section + number) * 节权}，然后清空后两者。
     *
     * <p>🔴 节权必须<b>严格递减且不重复</b>：不接受「壹亿贰万亿」（升序）、
     * 也不接受「壹万贰万」（重复）。两者都是歧义写法，
     * 而 hutool 正是在这里把「壹万亿元零壹分」算成 {@code 10000.01} 的。
     */
    private static Long parseYuanSection(String section) {
        long result = 0;
        long current = 0;
        long number = 0;
        long lastGroupUnit = Long.MAX_VALUE;
        boolean lastWasZero = false;
        int i = 0;
        while (i < section.length()) {
            char c = section.charAt(i);
            int digit = digitOf(c);
            if (digit == 0) {
                // 「零」既是数字也是分隔符。🔴 连着两个零拒掉：那不是一个金额
                if (lastWasZero) {
                    return null;
                }
                lastWasZero = true;
                number = 0;
                i++;
                continue;
            }
            if (digit > 0) {
                // 🔴 上一个数字还没吃到位权就又来个数字（「壹贰拾」）→ 拒
                if (number != 0) {
                    return null;
                }
                lastWasZero = false;
                number = digit;
                i++;
                continue;
            }
            lastWasZero = false;
            long positional = positionalUnitOf(c);
            if (positional > 0) {
                // 🔴 「拾元」这种省略了「壹」的写法不认：生成侧恒会写「壹拾」，
                //    而认了它就要连带认「佰」「仟」的省略，歧义面立刻变大
                if (number == 0) {
                    return null;
                }
                current += number * positional;
                number = 0;
                i++;
                continue;
            }
            long groupUnit;
            int advance;
            if (c == '万' && i + 1 < section.length() && section.charAt(i + 1) == '亿') {
                // 🔴 「万亿」必须整体吃掉：先看「万」的话，「壹万亿」会被解析成
                //    (壹万) 再撞上一个孤零零的「亿」，正是 hutool 那个 10000.01 的形状
                groupUnit = 1_000_000_000_000L;
                advance = 2;
            } else if (c == '亿') {
                groupUnit = 100_000_000L;
                advance = 1;
            } else if (c == '万') {
                groupUnit = 10_000L;
                advance = 1;
            } else {
                return null;
            }
            if (groupUnit >= lastGroupUnit) {
                return null;
            }
            result += (current + number) * groupUnit;
            current = 0;
            number = 0;
            lastGroupUnit = groupUnit;
            i += advance;
        }
        return result + current + number;
    }

    /**
     * 解析「元」之后那一段，返回 {@code [角, 分]}
     *
     * <p>🔴 用<b>穷举形状</b>而不是逐字符状态机：合法形状只有四种
     * （{@code 整}、{@code D角}、{@code D角D分}、{@code 零D分}，各自再可选带一个末尾「整」）。
     * 穷举的好处是「壹仟元角整」「壹仟元零分」这类<b>缺了数字</b>的写法自动落到
     * {@code return null}，不需要为每种残缺单独写一条规则。
     *
     * <p>🔴 末尾那个「整」<b>无条件</b>剥掉，即使后面还有「分」。
     * 「伍角陆分整」不合 GB/T 50291（有分时不该写整），但它<b>没有歧义</b>，
     * 而 R07 是 BLOCK 级：拒掉它的后果是一份金额本来正确的报告被判「大小写不一致」，
     * 评估师会去改那个正确的金额。放宽这一处不会让解析算出错的数 ——
     * 与放宽节权（{@link #parseYuanSection}）不是一类风险。
     */
    private static int[] parseJiaoFen(String tail) {
        if (tail.endsWith("整")) {
            tail = tail.substring(0, tail.length() - 1);
        }
        if (tail.isEmpty()) {
            return new int[]{0, 0};
        }
        if (tail.length() == 2 && tail.charAt(1) == '角') {
            int jiao = strictDigitOf(tail.charAt(0));
            return jiao < 0 ? null : new int[]{jiao, 0};
        }
        if (tail.length() == 4 && tail.charAt(1) == '角' && tail.charAt(3) == '分') {
            int jiao = strictDigitOf(tail.charAt(0));
            int fen = strictDigitOf(tail.charAt(2));
            return jiao < 0 || fen < 0 ? null : new int[]{jiao, fen};
        }
        if (tail.length() == 3 && tail.charAt(0) == '零' && tail.charAt(2) == '分') {
            int fen = strictDigitOf(tail.charAt(1));
            return fen < 0 ? null : new int[]{0, fen};
        }
        return null;
    }

    /** 零～玖 → 0～9，其余 → -1 */
    private static int digitOf(char c) {
        for (int i = 0; i < DIGITS.length; i++) {
            if (DIGITS[i].charAt(0) == c) {
                return i;
            }
        }
        return -1;
    }

    /** 壹～玖 → 1～9，其余（含零）→ -1。🔴 角分位上的「零」不合法，理由见 {@link #digitOf} */
    private static int strictDigitOf(char c) {
        int digit = digitOf(c);
        return digit <= 0 ? -1 : digit;
    }

    /** 拾/佰/仟 → 10/100/1000，其余 → -1 */
    private static long positionalUnitOf(char c) {
        return switch (c) {
            case '拾' -> 10L;
            case '佰' -> 100L;
            case '仟' -> 1000L;
            default -> -1L;
        };
    }

}
