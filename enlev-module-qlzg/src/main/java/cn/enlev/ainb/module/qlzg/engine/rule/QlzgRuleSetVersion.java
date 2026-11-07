package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * {@code qlzg_review.rule_set_version} 的取值口径 —— <b>内容指纹</b>，不是手写版本号
 *
 * <p>口径由脚本 21 第 3 节定死，本类是它的实现。一句话：
 * 把<b>本次参与判定的规则行</b>的
 * {@code rule_code / expr / expr_params / severity / law_domain / enabled}
 * 按 {@code rule_code} 排序拼串，取 SHA-256 的前 32 个十六进制字符（列宽 {@code varchar(32)} 刚好）。
 *
 * <h3>🔴 为什么不用手写的 {@code v1} / {@code v2}</h3>
 * 手写版本号要求「每次改规则的人记得回来 +1」，而改规则的入口有<b>两个</b>：
 * 增量 SQL 与 I5-e 的规则配置页。后者是<b>运行期</b>改的 ——
 * 机构技术负责人调一个阈值就走了，他不可能同时去改一个 Java 常量并发版，
 * 于是版本号停在 {@code v1}，而两家的规则集已经不一样了。
 * 🔴 那个错误答案是要写进 30 年档案的：质询现场问「这份报告按哪一版规则判的」，
 * 系统答 {@code v1}，而真相是「按贵机构上周三改过阈值的那一版」。
 * 内容指纹不需要任何人记得任何事：规则行一变，指纹就变。
 * 代价是它不可读（看不出「第几版」），但档案要回答的问题恰恰只是
 * 「这两份报告是不是按同一套规则判的」，指纹只回答这一个问题，且答得可靠。
 *
 * <h3>🔴 拼串一律<b>长度前缀</b>，不用分隔符</h3>
 * {@code expr} 是自由文本，里面出现 {@code |} 是完全正常的
 * （R04 的 expr 就有 {@code &&}，机构自建规则里写 {@code ||} 更常见）。
 * 朴素拼串 {@code a + "|" + b} 会让 {@code ("a|b", "c")} 与 {@code ("a", "b|c")}
 * 撞成同一个串 —— 两套不同的规则集给出同一个指纹，
 * 于是「这两份报告是按同一套规则判的」这个答案<b>是错的</b>，
 * 而它错得完全看不出来（两个 32 位十六进制串，谁也不会去逐字符比）。
 *
 * <h3>🔴 {@code enabled} 进指纹时取的是<b>语义</b>（跑不跑），不是原始值</h3>
 * {@link QlzgReviewRuleDO#runsNow()} 把 {@code enabled != null && enabled != 0} 一律当「跑」。
 * 所以 {@code 1} 与 {@code 2} 是同一套规则集。
 * 按原始值算的话，一次「把脏值 2 修成 1」的数据订正会让指纹变化，
 * 从而<b>假称</b>这批报告换过规则 —— 而档案里最不该出现的就是一个假的变化点：
 * 它会让人去查一次根本不存在的规则变更。
 *
 * <p>🔴 但 {@code enabled} <b>必须</b>在指纹里（脚本 21 第 3 节点名要求）：
 * 那一次把 10 条翻成 0 的操作，让同一个 {@code rule_code} 跨了两个语义
 * （R31 在翻之前是「参与判定」、之后是「不参与」），
 * 指纹不同才让这件事在版本号上<b>可见</b>。
 *
 * @author 走进新时代
 */
public final class QlzgRuleSetVersion {

    private QlzgRuleSetVersion() {
    }

    /** 指纹长度：SHA-256 是 64 个十六进制字符，取前 32 个（128 位）刚好填满 {@code varchar(32)} */
    public static final int LENGTH = 32;

    private static final String ALGORITHM = "SHA-256";

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /**
     * 算一批规则行的指纹
     *
     * @param rules 本次<b>参与判定</b>的规则行（调用方决定要不要含停用行 ——
     *              🔴 传进来的就是算进指纹的，本方法<b>不</b>再按 {@code runsNow()} 过滤。
     *              理由是「哪一批规则构成这一版」是<b>调用方</b>的口径：
     *              落库时传的是真跑的那一批（{@code runsNow()}，条数会随解封在动 ——
     *              脚本 27 之后是 29 条），而 I5-e 的配置期校验要传全部 48 条
     *              （它问的是「这家机构的规则定义整体有没有变」）。
     *              在这里替它过滤，两种问法就只剩一种能问）
     * @return 32 个十六进制字符；入参为空时返回空串的指纹（那是一个确定的值，
     *         🔴 不是 {@code null} —— 一条规则都没有也是一种规则集状态，
     *         而 {@code null} 会让 {@code rule_set_version} 这一列出现第二个「不知道」的形状）
     */
    public static String of(List<QlzgReviewRuleDO> rules) {
        List<QlzgReviewRuleDO> sorted = new ArrayList<>(rules == null ? List.of() : rules);
        // 🔴 排序键是 rule_code：它全局唯一（uk_rule_code），所以排序结果与入参顺序无关。
        //    不排序的话，同一批规则从两次不同的查询里出来（一次走 idx_enabled_sort、
        //    一次走全表扫）会得到两个指纹，而规则集其实一个字都没变
        sorted.sort(Comparator.comparing(QlzgReviewRuleDO::getRuleCode,
                Comparator.nullsLast(Comparator.naturalOrder())));

        StringBuilder sb = new StringBuilder(sorted.size() * 128);
        for (QlzgReviewRuleDO rule : sorted) {
            appendField(sb, rule.getRuleCode());
            appendField(sb, rule.getExpr());
            appendField(sb, rule.getExprParams());
            appendField(sb, rule.getSeverity());
            appendField(sb, rule.getLawDomain());
            // 🔴 语义而不是原始值，见类注释第三条
            appendField(sb, rule.runsNow() ? "1" : "0");
            sb.append('\n');
        }
        return sha256Hex32(sb.toString());
    }

    /**
     * 一个字段的无歧义编码
     *
     * <p>🔴 {@code null} 编成 {@code ~}，非空编成 {@code 长度:内容}。
     * 两者不可能互相冒充：{@code ~} 不是数字开头，而 {@code 长度:} 一定是。
     * ⚠️ 于是 {@code null} 与 {@code ""} 是<b>两个不同的</b>编码（{@code ~} vs {@code 0:}）——
     * 这是刻意的：{@code expr IS NULL} 是「还没写表达式」（断言跳过它），
     * {@code expr = ''} 是「写了个空的」，两者在 I5-e 的保存校验里结局不同，
     * 指纹不该把它们说成同一件事。
     */
    private static void appendField(StringBuilder sb, String value) {
        if (value == null) {
            sb.append('~');
        } else {
            sb.append(value.length()).append(':').append(value);
        }
        sb.append('\t');
    }

    private static String sha256Hex32(String text) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            // 🔴 SHA-256 是 JCA 规范强制要求实现的算法，走到这里说明 JVM 被动过手脚。
            //    不许回落成一个弱算法或一个常量：回落的结果是「所有报告都按同一版规则判的」，
            //    那是本类存在的唯一理由的反面
            throw new IllegalStateException("JVM 不提供 " + ALGORITHM + "，无法计算规则集指纹", e);
        }
        // 🔴 显式 UTF-8：expr_params 里有中文停用词表（R08 的 banPhrases），
        //    按平台默认字符集算的话，同一批规则在 Windows（GBK）与 Linux（UTF-8）上
        //    会得到两个指纹，而「跨环境比对这个版本号」正是它最可能的用法之一
        byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH / 2; i++) {
            hex.append(HEX[(hash[i] >> 4) & 0x0F]).append(HEX[hash[i] & 0x0F]);
        }
        return hex.toString();
    }

}
