package cn.enlev.ainb.module.qlzg.util;

import java.util.List;

/**
 * 「停用词表」类判定的<b>唯一</b>实现 —— R08 的禁语与 R22 的复合目的表述
 *
 * <h3>🔴 为什么它必须是一个共用类，而不是各写一遍</h3>
 * 这两个判定各有<b>两个</b>调用点：
 * <ul>
 * <li>R08 的禁语：写时前置（{@code QlzgCalcResultServiceImpl#validateDeterminationReason}，
 *     结果确定那一刻就拦）与复核期（引擎算 {@code calc.determinationReasonBanOnly}）；</li>
 * <li>R22 的复合目的：复核期算 {@code sections.S02.containsCompoundPurpose}，
 *     而 I5-e 的配置页要用同一套判据做「这句话会不会被拦」的实时提示。</li>
 * </ul>
 * 两份实现一旦漂开，形状是<b>「写的时候通过了、复核时命中了」</b>：
 * 评估师在结果确定页填了一句理由、系统说可以、走到定稿被 R08 BLOCK，
 * 提示语里的判据与他刚才通过的那一道<b>不是同一个</b>。
 * 他会得出的结论是「这规则是坏的」，进而要求关掉规则引擎 ——
 * 那正是 §11.9.1 纪律 3 点名要防的循环。
 *
 * <h3>🔴 词表<b>不在</b>本类里，一律由调用方传入</h3>
 * 权威来源是规则行自己那一列 {@code expr_params}（{@code banPhrases} / {@code compoundPhrases}），
 * 机构可以在 I5-e 的配置页改它、改完不发版就生效（§11.9.1 纪律 1）。
 * 本类里放一份默认词表的话就有两条参数解析路径，
 * 而两条路径的回退顺序一旦不一致，恰好复现上面那个 bug。
 * ⚠️ {@code QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_BAN_PHRASES} 是
 * <b>写时前置</b>那一路的平台默认值副本，由 {@code QlzgSeedRulePinTest} 钉在种子上；
 * 🔴 引擎这一路<b>不读它</b> —— 引擎只读 {@code expr_params}，
 * 少一个键就按纪律 (a) 判这条规则求值失败，而不是替它猜一个默认值。
 *
 * @author 走进新时代
 */
public final class QlzgPhraseRules {

    private QlzgPhraseRules() {
    }

    /**
     * 剔掉词表里的每一句，再剔掉标点与空白，剩下的就是「实质内容」
     *
     * <p>🔴 第二步<b>不能省</b>：「经综合分析，综合确定。」剔完剩一个句号，
     * 而一个句号不是内容。不剔标点的话这道检查恒不命中，
     * 而恒不命中的检查看起来与「没有禁语」一模一样 —— 全程无异常、无日志。
     *
     * <p>⚠️ 用的是 {@code String#replace}（字面量替换）而不是正则：
     * 词表是<b>机构可写的数据</b>，里面出现 {@code (} / {@code .*} 这类字符时，
     * 当正则用的结果是 {@code PatternSyntaxException}，
     * 于是一次「改一个停用词」变成「这份报告复核失败」。
     *
     * @param text    原文，{@code null} 按空串处理
     * @param phrases 词表，{@code null} / 空 时原样返回（只剔标点）
     * @return 剩下的实质内容；没有则为空串
     */
    public static String stripToSubstance(String text, List<String> phrases) {
        if (text == null) {
            return "";
        }
        String stripped = text;
        if (phrases != null) {
            for (String phrase : phrases) {
                if (phrase != null && !phrase.isEmpty()) {
                    stripped = stripped.replace(phrase, "");
                }
            }
        }
        // 🔴 \p{IsPunctuation} 覆盖 ASCII 标点；中文全角标点（，。「」）属于 \p{IsPunctuation}
        //    在 Java 的 Unicode 分类里同样命中，所以不必再列一遍全角字符
        return stripped.replaceAll("[\\p{IsPunctuation}\\s]", "");
    }

    /**
     * 「除了空话什么都没写」—— R08 的后半判据
     *
     * <p>🔴 与「长度不够」是<b>两道独立</b>的检查，不要合并成
     * 「剔完之后还要 ≥ 50 字」：后者更严，但那是<b>另一条规则</b>，
     * V5 与脚本 07 都没要求它。擅自加严的后果是一批本来合格的报告定不了稿，
     * 而评估师得到的提示指向一个规范里不存在的判据。
     */
    public static boolean isBanOnly(String text, List<String> phrases) {
        return stripToSubstance(text, phrases).isEmpty();
    }

    /**
     * 正文里出现了词表里的<b>任意一句</b> —— R22 的复合目的判据
     *
     * <p>🔴 判据是「字面包含」，不是分词、不是语义：
     * 第十六条要求评估目的<b>唯一</b>，而「抵押及转让」「抵押或处置」这类表述
     * 在正文里出现即构成复合目的 —— 实务里它们总是连着出现的固定搭配。
     * 做语义判定的话就变成一台机器在替评估师理解中文，
     * 而它判错时给出的提示是「目的不唯一」，评估师看不出机器到底读到了哪一句。
     *
     * <p>⚠️ 空串词表项一律跳过：{@code "".contains} 恒真，
     * 一个空项会让这道检查对<b>每一份</b>报告都命中。
     */
    public static boolean containsAny(String text, List<String> phrases) {
        if (text == null || text.isEmpty() || phrases == null) {
            return false;
        }
        for (String phrase : phrases) {
            if (phrase != null && !phrase.isEmpty() && text.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

}
