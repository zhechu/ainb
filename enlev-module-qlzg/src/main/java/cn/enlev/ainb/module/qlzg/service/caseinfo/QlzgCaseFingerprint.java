package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 案例去重指纹（§11.2.3）—— {@code qlzg_case.fingerprint} 的<b>唯一</b>算法定义处
 *
 * <h3>🔴 为什么必须收成一个类，而不是录入与导入两条路各写一遍</h3>
 * 指纹同时被两层防线依赖：{@code uk_tenant_fingerprint} 唯一键（拦重复入库）
 * 与召回打分时的跨库去重（拦「同一条案例在共享库与私有库各出现一次」）。
 * 两条录入路径（三屏手动录入、Excel 批量导入）如果各算各的，
 * 那么同一条案例手动录一次、导入一次会得到<b>两个不同的指纹</b> ——
 * 唯一键拦不住（它比的是字符串），召回时出现两次，
 * 而评估师看到的是「系统里有一条重复案例」，
 * 他会去删一条，删掉的可能是带证据的那条。
 *
 * <h3>🔴 归一化口径：三个坑，每一个都会让指纹「看着一样、算出来不一样」</h3>
 * <ol>
 * <li><b>价格的小数位</b>：Excel 里是 {@code 3000000}，手动录入的 decimal 列给的是
 * {@code 3000000.00}。不 {@code stripTrailingZeros} 的话两者指纹不同 ——
 * 而这是<b>最常见</b>的重复来源（评估师先在 Excel 里整理，再导入，
 * 然后发现某条要补证据，又手动录了一遍）。
 * ⚠️ {@code stripTrailingZeros} 对 {@code 0.00} 会得到 {@code 0E-8} 这种科学计数法，
 * 所以必须再接 {@code toPlainString()}。
 * <li><b>全角 / 半角</b>：小区名里的括号，中文输入法给的是 {@code （）}，
 * 从网页复制来的常是 {@code ()}。不归一的话「万科城市花园（二期）」与
 * 「万科城市花园(二期)」是两条案例。
 * <li><b>空白</b>：地址里的空格、换行（从 PDF 复制出来的地址常带换行）。
 * 全部剔除，而不是只 {@code trim()} 首尾。
 * </ol>
 *
 * <h3>🔴 四个字段缺任何一个都返回 {@code null}（不去重），而不是用一个占位值凑</h3>
 * 一条既没有小区名也没有地址的案例，它的指纹会与<b>所有</b>同类案例相同 ——
 * 于是唯一键会拦下第二条合法的录入，报错文案是
 * 「已存在指纹相同的案例」，而评估师翻遍列表找不到那条「相同的」。
 * 返回 {@code null} 的代价只是这一行不参与去重，
 * 这远小于「拦下一条合法录入且无法解释」。
 *
 * @author 走进新时代
 */
public final class QlzgCaseFingerprint {

    /**
     * {@code transaction_date} 的规范化格式
     *
     * <p>🔴 用 {@code ISO_LOCAL_DATE} 而不是 {@code toString()}：
     * 后者对 {@code LocalDate} 恰好也是 ISO，但它是一个<b>实现细节</b>而不是契约，
     * 且 {@code toString()} 会省略为 0 的秒 —— 对 date 无影响，
     * 可一旦哪天有人把这一列换成 {@code LocalDateTime}，指纹就静默变了，
     * 而库里已有的指纹全部对不上（表现为「导入 suddenly 不再去重」）。
     */
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;

    /**
     * 四个字段的分隔符
     *
     * <p>🔴 用 {@code \u0001} 而不是 {@code |} 或 {@code #}：地址与小区名里
     * 出现竖线与井号是可能的（「A座#1801」），而分隔符一旦能与内容混淆，
     * 两组不同的字段就能拼出同一个串（{@code ("a|b", "c")} 与 {@code ("a", "b|c")}）。
     */
    private static final char SEPARATOR = '\u0001';

    private QlzgCaseFingerprint() {
    }

    /**
     * 按 {@code (community_name, address, transaction_date, transaction_price)} 算指纹
     *
     * @return 64 位十六进制的 SHA-256；四个字段任一为空则返回 {@code null}（本行不参与去重）
     */
    public static String of(QlzgCaseDO row) {
        String community = normalizeText(row.getCommunityName());
        String address = normalizeText(row.getAddress());
        // 🔴 小区名与地址至少要有一个：两个都空的话所有这类案例会共用一个指纹
        if ((community == null || community.isEmpty()) && (address == null || address.isEmpty())) {
            return null;
        }
        LocalDate date = row.getTransactionDate();
        BigDecimal price = row.getTransactionPrice();
        if (date == null || price == null) {
            return null;
        }
        String raw = community + SEPARATOR
                + address + SEPARATOR
                + date.format(DATE_FORMAT) + SEPARATOR
                + normalizePrice(price);
        return sha256Hex(raw);
    }

    /**
     * 🔴 剔除全部空白 + 全角转半角 + 转大写
     *
     * <p>转大写对中文无影响，但它让 {@code "A座"} 与 {@code "a座"} 同指纹 ——
     * 楼栋号里的字母大小写在录入时是随机的（取决于输入法状态）。
     *
     * <p>🔴 必须带 {@code Locale.ROOT}，因为这一串最终变成<b>存进唯一键的哈希</b>：
     * 无参的 {@code toUpperCase()} 跟着 JVM 默认区域设置走，土耳其语 / 阿塞拜疆语下
     * {@code i} 变成 {@code U+0130}（带点的 İ）而不是 {@code I}。
     * 而小区名里带 {@code i} 的写法在国内是真实存在的（{@code i立方} / {@code ihome} / {@code iPark}），
     * 于是<b>同一条案例</b>在开发机上手动录一次、在换了区域设置的生产机上导入一次，
     * 会得到两个不同的 {@code fingerprint} → 唯一键拦不住 → 库里两行、召回时出现两次。
     * 全程没有一处报错，台账上那两行长得一模一样，只有 {@code id} 与录入时间不同。
     *
     * @return 归一化后的串；入参为 {@code null} 或全是空白时返回 {@code ""}（不是 {@code null}）
     */
    private static String normalizeText(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            sb.append(toHalfWidth(c));
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    /**
     * 全角字符转半角
     *
     * <p>🔴 只处理 {@code \uFF01}–{@code \uFF5E} 这一段（对应 ASCII {@code !}–{@code ~}）
     * 与全角空格 {@code \u3000}。<b>刻意不处理</b>中文标点
     * （{@code ，}、{@code 。}、{@code 「」}）：把它们转成半角会改变地址的语义
     * （「XX路1号，2单元」与「XX路1号,2单元」在中文里是两种不同的书写习惯，
     * 但更重要的是——转换表一旦扩大，就会有人拿它去转「评估机构名称」这类
     * 中文标点承载语义的字段，那是错的）。
     */
    private static char toHalfWidth(char c) {
        if (c == '\u3000') {
            return ' ';
        }
        if (c >= '\uFF01' && c <= '\uFF5E') {
            return (char) (c - 0xFEE0);
        }
        return c;
    }

    /**
     * 🔴 价格归一：去尾零 + 十进制平铺
     *
     * <p>见类注释里的坑 1。{@code stripTrailingZeros} 之后<b>必须</b> {@code toPlainString}，
     * 否则 {@code new BigDecimal("0.00").stripTrailingZeros().toString()} 得到
     * {@code "0E-8"}，而 {@code new BigDecimal("0").toString()} 得到 {@code "0"} ——
     * 两个都是 0 的价格会得到不同的指纹。
     */
    private static String normalizePrice(BigDecimal price) {
        return price.stripTrailingZeros().toPlainString();
    }

    private static String sha256Hex(String raw) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            // 🔴 JDK 规范保证 SHA-256 必然存在，走到这里说明 JVM 被裁剪过。
            //    不能回落成一个弱哈希：指纹的唯一键语义依赖抗碰撞，
            //    而「回落」是静默的 —— 库里会同时存着两种算法算出的指纹，
            //    从此再也去不了重，且没有任何一行日志说明原因。
            throw new IllegalStateException("SHA-256 不可用，无法计算案例指纹", e);
        }
        byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

}
