package cn.enlev.ainb.module.qlzg.framework.document;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 章节序号：把「第几个兄弟」翻成纸上印的那串中文序号
 *
 * <h3>🔴 为什么纸上不能印章节码</h3>
 * {@code qlzg_report_section.section_code}（{@code S07-1-4}）是<b>内部标识</b>：
 * 它是 {@code sys_resource} 式的稳定键，规则 expr、话术、闸 B 的报错、
 * 前端「跳到这一节」全靠它。而客户拿到的那份报告上印「S07-1-4 资产状况调整」
 * 是一处<b>形式瑕疵</b> —— 法定报告的章节编号口径是「一、（一）1、（1）」，
 * 参照件（{@code C:\tmp\tech.txt}）通篇没有一处出现 {@code S0} 开头的码。
 *
 * <p>🔴 但码<b>不能因此从库里消失</b>：机构改了标题、调了顺序，
 * 靠码才能认出「这还是同一节」。所以是<b>两套并存</b> ——
 * 库里存码，纸上印序号，本类是它们之间唯一的翻译。
 *
 * <h3>🔴🔴 序号必须由【实际要渲染的那批节点】算，不能由整棵树算</h3>
 * 这是本类<b>唯一</b>存在的理由，也是它刻意<b>不</b>做成
 * {@code QlzgSectionSchema} 的一个方法（{@code flattenWithOrdinals()}）的原因：
 * <ul>
 * <li>技术报告渲染<b>整棵树</b>，两种算法结果相同；</li>
 * <li>结果报告渲染的是 {@code QlzgPlatformTemplateFactory#selectNodes} 挑出来的
 *     <b>子集</b>（{@code RESULT_SECTION_CODES} ∪ 启用中的拦截规则要的节）。
 *     2.0 的树里 S17 市场背景、S18 最高最佳利用、S07-1 的七个测算子节
 *     都<b>不在</b>结果报告里。</li>
 * </ul>
 * 按整棵树编号的话，结果报告上会印出「七、评估方法」紧跟着「十、评估结论」——
 * <b>八九两号凭空消失</b>。而这件事<b>不报错</b>：模板发布成功、闸 B 全绿、
 * Word 照排，只有客户翻到那一页才看见编号断了。
 *
 * <p>🔴 所以「树上第几个」与「纸上第几个」是<b>两件事</b>，本类只认后者。
 * 让顺序与编号都只有<b>一个</b>来源：调用方先选出要渲染的节点、
 * 按渲染顺序传进来，本类照着这个顺序编号。
 *
 * <h3>🔴 输入必须是 {@link QlzgSectionSchema#flatten()} 的<b>子集且保序</b></h3>
 * 也就是深度优先、父节点在子节点之前。本类靠这个前提用一组逐层计数器
 * 就能算出兄弟序号，<b>不需要</b>再拿到树结构 ——
 * 而 {@code flatten()} 的顺序<b>刻意不按 sort 重排</b>（见它的注释：
 * 一旦这里重排，它就会与 {@code treeDiff} 看到的那棵树静默分叉）。
 *
 * <h3>⚠️ 孤儿子节：父节没被选上、子节被选上了</h3>
 * 这<b>不是</b>假想的形状，是 {@code QlzgPlatformTemplateFactory#selectNodes} 明确留着的一条路：
 * 它取的是 {@code RESULT_SECTION_CODES} 与 {@code ruleDemandedCodes} 的<b>并集</b>，
 * 而后者是「启用中的 BLOCK 规则的 expr 里出现过哪些章节码」——
 * 机构自建一条 {@code sections.S07_1_3.textLen > 0} 的 BLOCK 规则，
 * {@code QlzgRuleDemandedSections} 就会把 S07-1-3 塞进结果报告，
 * 而它的父节 S07-1 <b>不在</b>清单里（清单刻意不含任何 S07-1 系）。
 * 此时「1、」会印在任何「（一）」之前。处置是<b>把它当主干节编号</b>：
 * 一份编号从头开始的报告，好过一份第三级编号悬空的报告。
 *
 * <p>🔴 判据是<b>层级链断了</b>（{@code counters[level-1] == 0}），不是「父节在不在」。
 * 后者本类<b>无从判断</b>：入参是一串扁平节点，没有父指针，而「往前找一个 level 小 1 的节点」
 * 分不清「它是我的父节」与「它是别的分支的主干节」。
 * 于是有一种形状本类<b>不提升</b>：一个 level 2 的节点、它的父节缺席、
 * 而它<b>前面已经渲过一个</b> level 1 的节点 —— 它会拿到「（一）」，挂在一个不属于它的章下面。
 *
 * <p>🔴 那一种形状<b>今天不可达</b>，而判据<b>不在</b> {@code RESULT_SECTION_CODES} 上 ——
 * 这一段原先写的是「那 19 项全是主干节，所以被规则拽进来的子节，主干祖先一定在场」，
 * <b>两半都过期了</b>：那份清单是 <b>22</b> 项，而其中 S03-1 / S03-2 / S03-3
 * 就是 level 2（纠正 25 加进去的三个状况分述）；
 * 更要紧的是「主干祖先一定在场」这件事<b>从来不由这份清单保证</b> ——
 * 它保证不了 S08-1，因为 S08 压根不在清单里。
 *
 * <p>🔴 真正的判据是<b>那一份并集</b>，2.0 的树 9 个 level 2 码逐个核过：
 * S03-1/2/3 的父节 S03、S07-1…S07-5 的父节 S07 都在 {@code RESULT_SECTION_CODES} 里；
 * <b>只有 S08-1 的父节 S08 不在</b>，而 S08 进并集<b>全靠 R26</b> ——
 * BLOCK、启用中（不在 {@code QlzgRuleEnablementGuardTest} 钉的那 19 条停用里）、
 * expr 三处读 {@code sections.S08}，而平台预置规则对机构<b>不可改</b>
 * （{@code QlzgReviewRuleServiceImpl#updateRule:173} 一律抛
 * {@code REVIEW_RULE_PLATFORM_IMMUTABLE}，没有管理员旁路）。
 * 另 7 个 level 3 码（S07-1-1…S07-1-7）的父节 S07-1 不在清单里，
 * 那是<b>会被提升</b>的那一种形状，已处置。
 * 技术报告那一侧仍然简单：整棵树减去 S16 / S19 两节<b>无子节的</b>主干节，父节一定齐全。
 *
 * <p>⚠️ 所以「不可达」这件事<b>挂在一条规则的 expr 上、不挂在章节清单上，而且没有任何机器守卫</b>。
 * 下面任一条发生，这个形状就变成可达的，而它<b>全程无异常</b>
 * （闸 B 全绿、Word 照排、复核全绿，只有客户翻到那一页才看见一个「（一）」挂在不属于它的章下面）：
 * <ul>
 * <li>R26 被降级成 WARN、被停用、或 expr 被收窄到不再读 {@code sections.S08}
 *     （脚本 22 就对 R27 这么做过）—— 此后机构自建一条
 *     {@code sections.S08_1.textLen > 0} 的 BLOCK 规则就够了。
 *     🔴 改 R26 只能靠<b>一个新的增量脚本</b>，所以这件事不会出现在代码评审里，
 *     只会出现在一个 {@code .sql} 文件里；</li>
 * <li><b>加第二个品类</b>：{@code RESULT_SECTION_CODES} 是工厂里写死的一份、对每个品类都套用，
 *     {@code selectNodes:737} 那条 WARN 正是为「一个都不匹配」准备的 ——
 *     那种品类的渲染集<b>只剩规则要的那几节</b>，某个子节的父节在不在全看规则怎么写。
 *     而那条 WARN 说的是「产物不能用」，一个字也没提编号。</li>
 * </ul>
 * ⚠️ 所以动 R26 的 expr、或加第二个品类之前，<b>要回来重读这一段</b>。
 * 🔴 {@code QlzgSectionOrdinalsTest#anOrphanChildOneLevelDownIsNotPromotedAndThatIsAccepted}
 * 钉的是<b>限制本身</b>（它自己建树、从不读那份清单），上面两条发生时它<b>不会变红</b> ——
 * 别把它当绊线用。
 *
 * @author 走进新时代
 */
public final class QlzgSectionOrdinals {

    /**
     * 支持的最大层级。第四层再往下（{@code （1）} 之下）在参照件里不存在，
     * 而 {@code section_schema} 的自检也只查到第三层 —— 超出的层级一律按第四层的形状印，
     * <b>刻意不抛</b>：编号印得不好看与「报告生成不出来」是两种代价，
     * 后者会让一份已经排完的报告整个作废
     */
    private static final int MAX_LEVEL = 4;

    private static final String[] CN_DIGITS =
            {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};

    private QlzgSectionOrdinals() {
    }

    /**
     * 一个节点与它<b>纸上</b>的序号
     *
     * @param node    原节点，原样带着（调用方还要读它的 {@code title} / {@code fieldKeys}）
     * @param level   🔴 <b>实际用来编号的那一层</b>，<b>不是</b> {@code node.level()}：
     *                孤儿子节会被提升成主干节（见 {@link #effectiveLevel}），
     *                而提升之后标题的<b>字号与大纲级别也必须跟着当主干节排</b> ——
     *                否则纸上会出现一个印着「五、」却缩进成三级标题的东西：
     *                编号说它是一章，排版说它是一节，而目录（{@code outlineLvl}）站在排版那一侧，
     *                于是「五、」在目录里缩进到第三层。调用方只读<b>这一个</b>层级
     * @param ordinal 序号，<b>已含分隔符</b>（{@code 一、} / {@code （一）} / {@code 1、} / {@code （1）}），
     *                所以标题就是 {@code ordinal + title}，中间<b>不要再补空格</b> ——
     *                参照件的「一、估价对象描述与分析」在顿号后是没有空格的
     */
    public record OrdinalNode(Node node, int level, String ordinal) {
    }

    /**
     * 给一批<b>将要渲染</b>的节点编号
     *
     * @param renderOrder {@link QlzgSectionSchema#flatten()} 的子集，<b>保持原顺序</b>。
     *                    🔴 调用方<b>不要</b>先按 sort 排一遍再传进来，理由见类注释第三条
     * @return 与入参<b>等长同序</b>的清单
     */
    public static List<OrdinalNode> assign(List<Node> renderOrder) {
        if (renderOrder == null || renderOrder.isEmpty()) {
            return Collections.emptyList();
        }
        // 🔴 计数器按【层】而不是按【父节点】存：一份深度优先的清单里，
        //    遇到一个 level = L 的节点，就意味着 L+1 及以下的所有计数器都要归零
        //    （换了一个新的父节）。这样不需要父节点的引用，也就不需要树结构
        int[] counters = new int[MAX_LEVEL + 2];
        List<OrdinalNode> out = new ArrayList<>(renderOrder.size());
        for (Node node : renderOrder) {
            int level = effectiveLevel(node, counters);
            counters[level]++;
            for (int deeper = level + 1; deeper < counters.length; deeper++) {
                counters[deeper] = 0;
            }
            out.add(new OrdinalNode(node, level, of(level, counters[level])));
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * 一批已经编好号的节点里，<b>主干节</b>（纸上印「一、二、…」那一档）一共印了几个
     *
     * <p>🔴 <b>不是</b>「入参里 {@code level() == 1} 的节点数」：{@link #assign} 会把
     * 孤儿子节<b>提升</b>成主干节，而提升是它自己算出来的、调用方看不见。
     * 所以这个数必须从<b>同一份结果</b>里数，不能回头去数入参
     *
     * <p>唯一的消费方是 {@code QlzgPlatformTemplateFactory#writeFallbackSection}：
     * 补位节排在<b>全部章节之后</b>、标题也是主干级，它的序号只能是「已印的主干节数 + 1」。
     * 数错了纸上就会出现两个「八、」—— 而编号重复<b>不报错</b>：
     * 模板发布成功、闸 B 全绿、目录里两行标题长得一模一样，只有读者翻到才看得见
     */
    public static int trunkOrdinalCount(List<OrdinalNode> assigned) {
        if (assigned == null) {
            return 0;
        }
        int count = 0;
        for (OrdinalNode ordinalNode : assigned) {
            if (ordinalNode.level() == 1) {
                count++;
            }
        }
        return count;
    }

    /**
     * 这一层印成什么形状
     *
     * <p>🔴 四级形状逐字照参照件（{@code C:\tmp\tech.txt}）：
     * {@code 一、估价对象描述与分析}（:56）→ {@code （一）实物状况}（:57）
     * → {@code 1、可比实例的选取}（:507）→ {@code (1)权益状况调整}。
     * 第四级参照件用的是<b>半角</b>括号，这里统一成<b>全角</b>：
     * 同一份报告里第二级已经是全角，两级括号形状不同看着像排版没对齐，
     * 而全角与中文正文的字宽一致
     *
     * @param level              层级，从 1 起
     * @param indexAmongSiblings 兄弟中的序号，从 1 起
     */
    public static String of(int level, int indexAmongSiblings) {
        if (indexAmongSiblings < 1) {
            // 🔴 兜成 1 而不是抛：序号是【排版】，一个 0 号的章节标题
            //    比一个编号重复的章节标题更容易让人以为是数据坏了
            indexAmongSiblings = 1;
        }
        return switch (Math.min(Math.max(level, 1), MAX_LEVEL)) {
            case 1 -> chinese(indexAmongSiblings) + "、";
            case 2 -> "（" + chinese(indexAmongSiblings) + "）";
            case 3 -> indexAmongSiblings + "、";
            default -> "（" + indexAmongSiblings + "）";
        };
    }

    /**
     * 阿拉伯数字 → 中文数字，支持 1..99
     *
     * <p>🔴 2.0 的树有 <b>21</b> 个主干节，所以「十」以上必须会写：
     * 只备十个单字的话第十一节会印成「十一」之外的什么东西，或者越界。
     * 超过 99 回落成阿拉伯数字 —— 一棵有上百个主干节的章节树
     * 已经不是编号形状的问题了，而回落至少不会印出一个错的字
     */
    static String chinese(int value) {
        if (value < 1 || value > 99) {
            return String.valueOf(value);
        }
        int tens = value / 10;
        int ones = value % 10;
        if (tens == 0) {
            return CN_DIGITS[ones];
        }
        // 🔴 10..19 印「十一」不印「一十一」：参照件与中文公文口径都是前者
        String head = tens == 1 ? "十" : CN_DIGITS[tens] + "十";
        return ones == 0 ? head : head + CN_DIGITS[ones];
    }

    /**
     * 孤儿子节按主干节编号，见类注释「孤儿子节」那一段
     *
     * <p>🔴 判据是「上一层的计数器还是 0」= <b>层级链断了</b>，
     * 而不是「这个节点的父节在不在渲染清单里」—— 后者本类拿不到，理由与
     * 「为什么今天这样就够」都写在类注释里。
     *
     * @return 实际用来取计数器与形状的层级
     */
    private static int effectiveLevel(Node node, int[] counters) {
        int level = Math.min(Math.max(node.level(), 1), MAX_LEVEL);
        return (level > 1 && counters[level - 1] == 0) ? 1 : level;
    }

}
