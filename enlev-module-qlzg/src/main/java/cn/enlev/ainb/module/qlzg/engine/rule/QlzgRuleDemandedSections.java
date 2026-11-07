package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从<b>启用中的拦截规则</b>反推「哪些章节的正文是平台要的」
 *
 * <h3>🔴 为什么要有这一份派生，而不是让模板那边写死一张章节清单</h3>
 * 一份模板要是没给某节留位置，那一节在每一份报告上都是空的，而读它的规则<b>永远判红</b>。
 * 判红不是最坏的部分 —— 最坏的是它<b>不报错</b>：闸 B ② 只查 {@code param_schema}
 * 里 {@code required = true} 的项，而 R20/R25/R27 读的那十五个键
 * （{@code liquidity_analysis}、四类依据、评估假设……）一个都不在 {@code param_schema} 里，
 * 它们只由 {@code section_schema} 的 {@code field_keys} 声明。
 * 于是平台自己生成的结果报告模板<b>闸 B PASSED、发布成功</b>，
 * 而用它出的每一份报告 {@code block_count = 10}、闸 C 是 ENFORCE，永远定不了稿。
 * 实测就是那个形状（模板编号 3：R25 的 S06 有 0/4 个位置、R20 的 S07A 有 0/5、
 * S07B 有 0/4、R27 的 S09 有 0/2）。
 *
 * <p>🔴 判据因此必须来自<b>规则表本身</b>：「这一节要不要有位置」这件事的事实源
 * 是「有没有一条会拦人的规则读它」，而不是某个人对着 §8.2 那张交付物表挑出来的清单。
 * 清单会随规则启停而失效，而规则表不会 —— 机构停掉 R25，S06 就不再是必需的；
 * 机构启用 R24，S04 立刻变成必需的。两边都跟着同一张表走，才不会漂开。
 *
 * <h3>🔴 判据是 expr 里<b>写了什么</b>，不是 {@code target_kind} 那一列</h3>
 * {@code target_kind} 说的是「这条规则的命中记录挂在哪个对象上」，
 * 与它读了哪些事实<b>不是一件事</b>。实测启用中的 11 条 SECTION 规则里，
 * R17 的 expr 是 {@code materials.missingUndisclosedCount == 0} —— 一个字节的章节正文都不读，
 * 而它的 {@code target_kind} 是 SECTION。按列筛就会把它算进来（无害，正则找不到东西），
 * 反过来一条 {@code target_kind = REPORT} 而 expr 里读了 {@code sections.S06} 的规则
 * 就会被漏掉（有害：那一节的位置仍然没人要）。
 * 所以只看 expr。
 *
 * <h3>🔴 只收 {@code BLOCK}，WARN 与 INFO 不收</h3>
 * 判据是「缺了这一节的位置，报告还能不能定稿」：
 * {@code BLOCK} 在闸 C 的 ENFORCE 档下拦住定稿，而 WARN/INFO 不拦。
 * 把 WARN 也算进来的后果是<b>结果报告模板永远发布不了</b> ——
 * R27（{@code sections.S09.textLen > 0}）只是 WARN，
 * 而要求一份给委托方的短报告必须装下评估假设那一节，是把一条提示升成了一道硬闸。
 * ⚠️ 平台公共模板<b>仍然</b>放 S09，那是 §8.2 那张交付物表的要求，
 * 与本类这张「规则要的」清单是<b>两个来源取并集</b>，见
 * {@code QlzgPlatformTemplateFactory} 的 {@code RESULT_SECTION_CODES}。
 *
 * @author 走进新时代
 */
public final class QlzgRuleDemandedSections {

    /**
     * expr 里「读某一节的事实」这个形状
     *
     * <p>🔴 抓的是 env 键的第二段（{@code S07_1} 那个下划线形状），
     * 因为 aviator 解析不了连字符，见 {@link QlzgRuleFactKeys#envCodeOf}。
     * 抓完<b>必须</b>过一遍 {@link QlzgRuleFactKeys#sectionCodeOf} 换回真码，
     * 否则拿去和 {@code section_schema} 里的 {@code S07-1} 比会一个都不中。
     *
     * <p>🔴 字符类里<b>刻意不含</b> {@code .}：{@code sections.S06.lawBasisPresent}
     * 要抓的是 {@code S06}，含 {@code .} 的话会把整条路径吞成一个 token。
     */
    private static final Pattern SECTION_REF = Pattern.compile(
            Pattern.quote(QlzgReviewFactRoots.SECTIONS_ROOT) + "\\.([A-Za-z0-9_]+)");

    private QlzgRuleDemandedSections() {
    }

    /**
     * 章节真码 → 读它的那些规则码
     *
     * <p>🔴 值带着规则码而不是只返回一个 {@code Set<String>}：闸 B 要把
     * 「是<b>哪一条</b>规则要这一节」写进那句给人看的报错里，
     * 而评估师照着规则码能在复核规则页上看到它的名字、档位与法条依据。
     * 只给一个章节码的话，那句报错读作「S06 缺位置」，
     * 他的第一个问题是「谁说的」—— 而答案本来就在手上。
     *
     * <p>🔴 用 {@code LinkedHashMap} / {@code LinkedHashSet}：
     * 顺序就是入参那批规则的顺序（{@code QlzgReviewRuleMapper#selectRunnableInOrder}
     * 按 {@code (sort, id)} 排），于是同一份配置两次校验给出的报错顺序一样。
     * 换成 {@code HashMap} 的话，闸 B 的明细行序每次发布都可能不同，
     * 而那份明细是要<b>冻结进版本行、随归档活 30 年</b>的 ——
     * 两份内容相同、行序不同的档案会让人怀疑其中一份被改过。
     *
     * @param rules 一个机构<b>看得见且启用</b>的规则（{@code selectRunnableInOrder} 的产物），可空
     * @return 不可变。空 Map = 没有任何一条拦截规则读章节正文，
     *         此时闸 B 的这一道一个位置都不要求
     */
    public static Map<String, Set<String>> demandedByRule(Collection<QlzgReviewRuleDO> rules) {
        if (rules == null) {
            return Collections.emptyMap();
        }
        Map<String, Set<String>> demanded = new LinkedHashMap<>();
        for (QlzgReviewRuleDO rule : rules) {
            if (!demandsSectionContent(rule)) {
                continue;
            }
            for (String code : referencedCodes(rule.getExpr())) {
                demanded.computeIfAbsent(code, key -> new LinkedHashSet<>()).add(rule.getRuleCode());
            }
        }
        // 🔴 值也要冻：{@code unmodifiableMap} 只管住「不能增删键」，
        //    取出来的那个 {@code Set} 还是原来那个 {@code LinkedHashSet}。
        //    而这份 Map 的调用方是【两个】—— 模板 Service 把它一份交给闸 B 判「要哪几节有位置」、
        //    一份交给公共模板工厂决定「放哪几节」。任一处能改它，
        //    另一处看到的就不是同一份事实了，而那正好是「闸 B 说要、工厂没放」的成因
        Map<String, Set<String>> frozen = new LinkedHashMap<>(demanded.size());
        demanded.forEach((code, ruleCodes) ->
                frozen.put(code, Collections.unmodifiableSet(ruleCodes)));
        return Collections.unmodifiableMap(frozen);
    }

    /**
     * 只要章节码的那一半，给「模板要放哪几节」这类只关心存在性的调用方用
     */
    public static Set<String> demandedCodes(Collection<QlzgReviewRuleDO> rules) {
        return demandedByRule(rules).keySet();
    }

    /**
     * 这一条规则是不是「缺了某节正文就拦人」的那一种
     *
     * <p>🔴 {@code severity()} 为 {@code null} 时<b>不算</b>：
     * 那是 {@code severity} 列被写坏了（{@link QlzgRuleSeverityEnum#ofStrict} 的口径），
     * 引擎那边把它判成 error 行 + 运行头 FAILED，是<b>响的</b>。
     * 在这里把它当成 BLOCK 的话，一条坏数据会凭空多出一道拦人闸，
     * 而这个机构的每一份报告都定不了稿，报错却指着模板、不指着那一列
     */
    private static boolean demandsSectionContent(QlzgReviewRuleDO rule) {
        if (rule == null || !rule.runsNow()) {
            return false;
        }
        if (rule.severity() != QlzgRuleSeverityEnum.BLOCK) {
            return false;
        }
        return rule.getExpr() != null && !rule.getExpr().isBlank();
    }

    /**
     * expr 里引用的章节<b>真码</b>
     *
     * <p>🔴 抓到 token 之后还要过一道「它是不是一个章节码」：
     * {@code sections} 这个根下面还挂着三个<b>不属于任何一节</b>的事实
     * （{@code missingRequiredCount} / {@code missingRequiredCodes} / {@code treeMismatchCount}，
     * 见 {@code QlzgSectionFactExtractor#treeDiff}），R01 与 R05 读的就是它们。
     * 不滤掉的话这两个 token 会被当成章节码送进闸 B，
     * 而 {@code section_schema} 里没有叫这个名字的节 —— 那一节就永远「缺位置」，
     * 于是<b>每一份模板都发布不了</b>，报错还指着一个谁也找不到的章节名。
     *
     * <p>🔴 {@link QlzgRuleFactKeys#sectionCodeOf} 对不认识的 token 返回<b>入参本身</b>
     * （那是锚点要如实记录的需要），所以这里必须自己再判一次在不在词表里
     */
    private static Set<String> referencedCodes(String expr) {
        Set<String> codes = new LinkedHashSet<>();
        Matcher matcher = SECTION_REF.matcher(expr);
        while (matcher.find()) {
            String code = QlzgRuleFactKeys.sectionCodeOf(matcher.group(1));
            if (QlzgRuleFactKeys.SECTION_CODES.contains(code)) {
                codes.add(code);
            }
        }
        return codes;
    }

}
