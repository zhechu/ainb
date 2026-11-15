package cn.enlev.ainb.module.qlzg.framework.document;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionOrdinals.OrdinalNode;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema.Node;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgSectionOrdinals} 的行为钉
 *
 * <h3>🔴 本测试钉的核心事实只有一条：<b>编号跟着「渲出来的那批节」走，不跟着整棵树走</b></h3>
 * 那一条是 {@link QlzgSectionOrdinals} 存在的理由，也是它<b>不能</b>被做成
 * {@code QlzgSectionSchema#flattenWithOrdinals()} 的理由。
 * {@link SubsetNumbering} 里那两个用例（技术报告 / 结果报告）用的是 2.0 树的<b>真实</b>主干节
 * 与<b>真实</b>的两份交付物清单，所以它们同时也是「方案 C-3 那个原语选错了」的证据：
 * 换成 schema 级的方法，结果报告的 S09 会印成「十六、」而不是「十三、」，
 * 而模板发布成功、闸 B 全绿、Word 照排 —— <b>只有客户翻到那一页才看见编号断了</b>。
 *
 * @author 走进新时代
 */
class QlzgSectionOrdinalsTest {

    /**
     * 2.0 树（脚本 35）的 22 个主干节，<b>按 sort 升序</b>，也就是 {@code flatten()} 的顺序
     *
     * <p>🔴 顺序即文档顺序：S16(50) 与 S19(60) 是客户前置件，排在 S01(100) 之前；
     * S17(620) / S18(640) 夹在 S06(600) 与 S07(700) 之间。
     * 这份清单是下面两个交付物用例的共同事实源，改脚本 35 的 sort 就要改这里。
     */
    private static final List<String> TRUNK_CODES_IN_SORT_ORDER = List.of(
            "S16", "S19", "S01", "S02", "S03", "S04", "S05", "S05A", "S06",
            "S17", "S18", "S07", "S07A", "S07B", "S08", "S09", "S10",
            "S11", "S12", "S13", "S14", "S15");

    /** 结果报告的 19 节，与 {@code QlzgPlatformTemplateFactory#RESULT_SECTION_CODES} 同一份事实 */
    private static final List<String> RESULT_CODES = List.of(
            "S16", "S19", "S01", "S02", "S03", "S04", "S05", "S05A", "S06", "S07",
            "S07A", "S07B", "S09", "S10", "S11", "S12", "S13", "S14", "S15");

    /** 技术报告 = 整棵树减去这两节，与 {@code TECHNICAL_EXCLUDED_SECTION_CODES} 同一份事实 */
    private static final List<String> TECHNICAL_EXCLUDED = List.of("S16", "S19");

    private static Node node(String code, int level, Node... children) {
        return new Node(code, code, level, 0, false, null,
                List.of(), List.of(), null, Arrays.asList(children));
    }

    /**
     * 建树再 {@code flatten()}，因为 {@link QlzgSectionOrdinals#assign} 的入参<b>就是</b>那个形状
     *
     * <p>🔴 刻意不在测试里手写扁平清单：手写的话「父在子前」这个前提就只是<b>我以为</b>，
     * 而它正是 assign 能用一组逐层计数器算出兄弟序号的唯一依据。
     * 走一遍真的 {@code flatten()}，前提由生产代码保证。
     */
    private static QlzgSectionSchema schemaOf(Node... nodes) {
        return new QlzgSectionSchema("TEST-1.0", null, Arrays.asList(nodes));
    }

    private static List<String> ordinalsOf(List<Node> nodes) {
        List<String> out = new ArrayList<>();
        for (OrdinalNode ordinalNode : QlzgSectionOrdinals.assign(nodes)) {
            out.add(ordinalNode.ordinal());
        }
        return out;
    }

    // ==================== 四级形状 ====================

    @Nested
    @DisplayName("四级形状逐字照参照件")
    class Shapes {

        @Test
        @DisplayName("一、（一）1、（1）—— 四级各一个分隔符，标题接在后面不补空格")
        void theFourLevelShapes() {
            assertEquals("一、", QlzgSectionOrdinals.of(1, 1));
            assertEquals("（一）", QlzgSectionOrdinals.of(2, 1));
            assertEquals("1、", QlzgSectionOrdinals.of(3, 1));
            assertEquals("（1）", QlzgSectionOrdinals.of(4, 1));
        }

        @Test
        @DisplayName("🔴 序号里【已经】带了分隔符 —— 调用方拼标题时不能再补一个")
        void theOrdinalAlreadyCarriesItsSeparator() {
            // 🔴 这一条是防止「一、、估价对象」与「一、 估价对象」两种形状出现：
            //    前者是调用方又拼了一个顿号，后者是补了空格。
            //    参照件 tech.txt:56 是「一、估价对象描述与分析」，顿号后【没有】空格
            String title = QlzgSectionOrdinals.of(1, 1) + "估价对象描述与分析";
            assertEquals("一、估价对象描述与分析", title);
        }

        @Test
        @DisplayName("层级 0 与 5 都被夹到 1..4，不抛")
        void outOfRangeLevelsAreClampedNotThrown() {
            // 🔴 夹住而不是抛：编号是【排版】，一个层级写错的节点
            //    不该让一份已经排完的报告整个生成失败
            assertEquals("一、", QlzgSectionOrdinals.of(0, 1));
            assertEquals("（1）", QlzgSectionOrdinals.of(5, 1));
        }

        @Test
        @DisplayName("序号 0 与负数兜成 1，不抛")
        void aNonPositiveIndexIsClampedToOne() {
            assertEquals("一、", QlzgSectionOrdinals.of(1, 0));
            assertEquals("一、", QlzgSectionOrdinals.of(1, -3));
        }
    }

    // ==================== 中文数字 ====================

    @Nested
    @DisplayName("中文数字：2.0 的树有 22 个主干节，所以「十」以上必须会写")
    class ChineseNumerals {

        @Test
        @DisplayName("1..9 是单字")
        void singleDigits() {
            assertEquals(List.of("一", "二", "三", "四", "五", "六", "七", "八", "九"),
                    List.of(QlzgSectionOrdinals.chinese(1), QlzgSectionOrdinals.chinese(2),
                            QlzgSectionOrdinals.chinese(3), QlzgSectionOrdinals.chinese(4),
                            QlzgSectionOrdinals.chinese(5), QlzgSectionOrdinals.chinese(6),
                            QlzgSectionOrdinals.chinese(7), QlzgSectionOrdinals.chinese(8),
                            QlzgSectionOrdinals.chinese(9)));
        }

        @Test
        @DisplayName("🔴 10..19 印「十一」不印「一十一」")
        void teensHaveNoLeadingOne() {
            // 🔴 中文公文与参照件都是「十一、」，而「一十一、」是账目口径。
            //    只备十个单字的实现会把 11 拼成「一一」或越界 ——
            //    2.0 的技术报告正好有 20 个主干节，所以这一支【一定会】被走到
            assertEquals("十", QlzgSectionOrdinals.chinese(10));
            assertEquals("十一", QlzgSectionOrdinals.chinese(11));
            assertEquals("十九", QlzgSectionOrdinals.chinese(19));
        }

        @Test
        @DisplayName("20..99 印「二十一」「九十九」")
        void twentiesAndAbove() {
            assertEquals("二十", QlzgSectionOrdinals.chinese(20));
            assertEquals("二十一", QlzgSectionOrdinals.chinese(21));
            // 🔴 22 是 2.0 整棵树的主干节数（S05A 落地之后），所以这一支也会被走到
            assertEquals("二十二", QlzgSectionOrdinals.chinese(22));
            assertEquals("九十九", QlzgSectionOrdinals.chinese(99));
        }

        @Test
        @DisplayName("超过 99 回落成阿拉伯数字，不印一个错的字")
        void beyondNinetyNineFallsBackToDigits() {
            assertEquals("100", QlzgSectionOrdinals.chinese(100));
            assertEquals("0", QlzgSectionOrdinals.chinese(0));
            assertEquals("-1", QlzgSectionOrdinals.chinese(-1));
        }
    }

    // ==================== 逐层计数器 ====================

    @Nested
    @DisplayName("逐层计数器：换了父节，深一层的计数就要归零")
    class CounterReset {

        @Test
        @DisplayName("🔴 两个主干节各自的子节都从（一）开始，不是接着上一个数下去")
        void theSecondLevelRestartsUnderEachParent() {
            // 🔴 入参必须是 flatten() 的形状（扁平、父在子前），不是树 ——
            //    assign 刻意【不】递归，它只认「将要渲染的这一串」，理由见类注释第三条
            List<Node> renderOrder = schemaOf(
                    node("S03", 1, node("S03-1", 2), node("S03-2", 2), node("S03-3", 2)),
                    node("S07", 1, node("S07-1", 2), node("S07-2", 2))).flatten();

            // 🔴 S07-1 必须是（一）而不是（四）：少一次归零的话，
            //    纸上会出现「七、评估方法」下面第一个子节印着「（四）市场比较法」，
            //    而（一）（二）（三）在这一章里压根不存在
            assertEquals(List.of("一、", "（一）", "（二）", "（三）", "二、", "（一）", "（二）"),
                    ordinalsOf(renderOrder));
        }

        @Test
        @DisplayName("🔴 第三层同理：S07-2 的子节从 1、重新开始")
        void theThirdLevelRestartsUnderEachParent() {
            List<Node> renderOrder = schemaOf(
                    node("S07", 1,
                            node("S07-1", 2, node("S07-1-1", 3), node("S07-1-2", 3)),
                            node("S07-2", 2, node("S07-2-1", 3)))).flatten();

            assertEquals(List.of("一、", "（一）", "1、", "2、", "（二）", "1、"),
                    ordinalsOf(renderOrder));
        }

        @Test
        @DisplayName("等长同序：入参几个节点就返回几个，顺序不变")
        void theResultIsTheSameLengthAndOrder() {
            List<Node> renderOrder = List.of(node("S01", 1), node("S02", 1), node("S03", 1));

            List<OrdinalNode> assigned = QlzgSectionOrdinals.assign(renderOrder);

            assertEquals(renderOrder.size(), assigned.size());
            for (int i = 0; i < renderOrder.size(); i++) {
                // 🔴 钉的是「原节点原样带着」：调用方还要读它的 title / level / fieldKeys，
                //    返回一份只有序号的清单就等于让调用方再对一次下标
                assertTrue(assigned.get(i).node() == renderOrder.get(i),
                        "第 " + i + " 个必须是入参里那个对象");
            }
        }

        @Test
        @DisplayName("空清单与 null 都返回空清单，不抛")
        void anEmptyInputYieldsAnEmptyResult() {
            assertTrue(QlzgSectionOrdinals.assign(List.of()).isEmpty());
            assertTrue(QlzgSectionOrdinals.assign(null).isEmpty());
        }
    }

    // ==================== 子集编号：本类存在的理由 ====================

    @Nested
    @DisplayName("🔴🔴 子集编号 —— 跳过的节【不能】在纸上留下编号空洞")
    class SubsetNumbering {

        @Test
        @DisplayName("技术报告：减掉 S16/S19 之后是连续的 一、…二十、")
        void theTechnicalReportNumbersContiguouslyAfterTheExclusion() {
            List<Node> rendered = trunkNodesExcept(TECHNICAL_EXCLUDED);

            List<String> ordinals = ordinalsOf(rendered);

            assertEquals(20, ordinals.size(), "22 个主干节减去 2 节客户前置件");
            assertEquals("一、", ordinals.get(0), "技术报告的第一节是 S01（S16/S19 被排除了）");
            assertEquals("二十、", ordinals.get(19), "最后一节 S15 必须印二十、");
            assertContiguousLevelOne(ordinals);
        }

        @Test
        @DisplayName("🔴 结果报告：S09 印「十三、」而不是整棵树算出来的「十六、」")
        void theResultReportNumbersTheSubsetNotTheWholeTree() {
            List<Node> rendered = trunkNodesOnly(RESULT_CODES);

            List<String> ordinals = ordinalsOf(rendered);

            assertEquals(19, ordinals.size());
            // 🔴🔴 这一条就是「flattenWithOrdinals() 选错了原语」的证据。
            //    在【整棵树】上数，S09 前面有 S16 S19 S01 S02 S03 S04 S05 S05A S06 S17
            //    S18 S07 S07A S07B S08 共 15 个主干节，于是它是第十六 → 「十六、」。
            //    而结果报告里 S17 S18 S08 三节【压根不存在】，所以它必须是「十三、」。
            //    印成十六的话，纸上从「十二、」（S07B）直接跳到「十六、」（S09），
            //    十三、十四、十五 三个编号凭空消失 ——
            //    模板发布成功、闸 B 全绿、Word 照排，只有客户翻到那一页才看见。
            int s09 = indexOf(rendered, "S09");
            assertEquals("十三、", ordinals.get(s09),
                    "S09 在结果报告里是第 13 节；若这里读出「十六、」，说明编号是按整棵树算的");

            assertContiguousLevelOne(ordinals);
        }

        @Test
        @DisplayName("🔴 任意子集的编号都【没有空洞】—— 这是本类要保证的一般性质")
        void anArbitrarySubsetHasNoGap() {
            // 只留 4 节，且刻意留的是首尾加中间两节
            List<Node> rendered = trunkNodesOnly(List.of("S16", "S03", "S10", "S15"));

            assertEquals(List.of("一、", "二、", "三、", "四、"), ordinalsOf(rendered));
        }

        @Test
        @DisplayName("🔴 孤孙子节：父节没被选上、主干祖先在场上，按【主干节】编号")
        void anOrphanGrandchildIsNumberedAsATrunkNode() {
            // 🔴 这不是假想的形状，是 selectNodes 明确留着的一条路：
            //    它取 RESULT_SECTION_CODES 与 ruleDemandedCodes 的【并集】，
            //    机构自建一条 sections.S07_1_3.textLen > 0 的 BLOCK 规则，
            //    QlzgRuleDemandedSections 就把 S07-1-3 拽进结果报告，
            //    而 S07-1 【不在】清单里（清单刻意不含任何 S07-1 系）
            QlzgSectionSchema tree = schemaOf(
                    node("S06", 1),
                    node("S07", 1,
                            node("S07-1", 2, node("S07-1-1", 3), node("S07-1-3", 3)),
                            node("S07-2", 2)),
                    node("S07A", 1));

            List<String> ordinals = ordinalsOf(
                    selectFrom(tree, List.of("S06", "S07", "S07-1-3", "S07A")));

            // 🔴 S07-1-3 印「三、」而不是「1、」：一份编号从头开始的报告，
            //    好过一份第三级编号悬空、在任何「（一）」之前就出现「1、」的报告。
            //    而且四个编号【连续】—— 提升之后 counters[1] 接着数，不留空洞
            assertEquals(List.of("一、", "二、", "三、", "四、"), ordinals);
        }

        @Test
        @DisplayName("⚠️ 钉住一个【已知的】限制：孤儿子节（只缺一层）不会被提升")
        void anOrphanChildOneLevelDownIsNotPromotedAndThatIsAccepted() {
            // 🔴 本类判「孤儿」的判据是【层级链断了】，不是「父节在不在」——
            //    入参是一串扁平节点、没有父指针，「往前找一个 level 小 1 的节点」
            //    分不清「它是我的父节」与「它是别的分支的主干节」。
            //    于是这一种形状【不提升】：一个 level 2 的节点、父节缺席、
            //    而它前面已经渲过一个 level 1 的节点。
            //
            // 🔴 今天它【不可达】，而判据【不在】 RESULT_SECTION_CODES 上 ——
            //    这里原先写的是「那 19 项全是主干节，所以并集里任何被规则拽进来的子节，
            //    它的主干祖先一定在场」，两半都过期了：那份清单是 22 项，
            //    而其中 S03-1 / S03-2 / S03-3 就是 level 2（纠正 25 加进去的）；
            //    更要紧的是「主干祖先一定在场」这件事从来不由那份清单保证 ——
            //    S08-1 的父节 S08 压根不在清单里，它进并集【全靠 R26】
            //    （BLOCK、启用中、expr 三处读 sections.S08，而平台预置规则对机构不可改）。
            //    逐码核对的结果、以及【哪两条改动会让它变成可达的】都写在
            //    QlzgSectionOrdinals 的类注释里，此处不重复。
            //    技术报告那一侧仍然简单：整棵树减去两节【无子节的】主干节，父节一定齐全。
            //
            // ⚠️ 这条用例钉的是【限制本身】，不是期望行为，也【不是绊线】：
            //    它自己建一棵三节点的树（S07 被刻意摘掉 —— 真实清单里 S07 是在场的），
            //    从不读 RESULT_SECTION_CODES，而那是另一个包的 private static final。
            //    🔴 所以上面那两条可达化的改动（收窄 R26 的 expr、加第二个品类）发生时
            //    【这条不会变红】，别指望它。它变红只意味着有人动了 assign 的层级判据 ——
            //    那时候要做的是回来重读 QlzgSectionOrdinals 的类注释，
            //    而不是把断言改成新的输出
            QlzgSectionSchema tree = schemaOf(
                    node("S01", 1),
                    node("S07", 1, node("S07-1", 2)),
                    node("S09", 1));

            List<String> ordinals = ordinalsOf(selectFrom(tree, List.of("S01", "S07-1", "S09")));

            assertEquals(List.of("一、", "（一）", "二、"), ordinals,
                    "S07-1 的（一）挂在 S01 那一章下面，而 S01 没有任何子节 —— 这就是那个限制");
        }

        /**
         * 照 {@code QlzgPlatformTemplateFactory#selectNodes} 的形状挑节点：
         * {@code flatten()} 之后按码集过滤，<b>顺序由 schema 决定</b>，不由清单顺序决定
         */
        private static List<Node> selectFrom(QlzgSectionSchema tree, List<String> wanted) {
            List<Node> out = new ArrayList<>();
            for (Node node : tree.flatten()) {
                if (wanted.contains(node.code())) {
                    out.add(node);
                }
            }
            return out;
        }

        /** 按 sort 顺序取出主干节，跳过清单里的那些 */
        private static List<Node> trunkNodesExcept(List<String> excluded) {
            List<Node> out = new ArrayList<>();
            for (String code : TRUNK_CODES_IN_SORT_ORDER) {
                if (!excluded.contains(code)) {
                    out.add(node(code, 1));
                }
            }
            return out;
        }

        /** 只取清单里的那些主干节，顺序仍按 sort */
        private static List<Node> trunkNodesOnly(List<String> wanted) {
            List<Node> out = new ArrayList<>();
            for (String code : TRUNK_CODES_IN_SORT_ORDER) {
                if (wanted.contains(code)) {
                    out.add(node(code, 1));
                }
            }
            return out;
        }

        private static int indexOf(List<Node> nodes, String code) {
            for (int i = 0; i < nodes.size(); i++) {
                if (nodes.get(i).code().equals(code)) {
                    return i;
                }
            }
            throw new AssertionError("清单里没有 " + code);
        }

        /**
         * 🔴 编号必须<b>连续</b>：一、二、三…一个不漏
         *
         * <p>这一条是上面所有子集用例的公共断言。单看「S09 == 十二、」的话，
         * 一个从中间某个数开始编号的实现也能过；
         * 而「连续」正好是「纸上没有编号空洞」这件事本身。
         */
        private static void assertContiguousLevelOne(List<String> ordinals) {
            for (int i = 0; i < ordinals.size(); i++) {
                assertEquals(QlzgSectionOrdinals.of(1, i + 1), ordinals.get(i),
                        "第 " + (i + 1) + " 节的序号不对，前面出现了空洞或重复");
            }
        }
    }

    // ==================== 主干节计数 ====================

    @Nested
    @DisplayName("🔴 trunkOrdinalCount：数的是【编号用的那一层】，不是节点自己声明的 level")
    class TrunkOrdinalCount {

        @Test
        @DisplayName("只有主干节计入，子节与孙节点不算")
        void onlyTrunkNodesAreCounted() {
            QlzgSectionSchema tree = schemaOf(
                    node("S01", 1),
                    node("S07", 1, node("S07-1", 2, node("S07-1-1", 3)), node("S07-2", 2)),
                    node("S10", 1));

            // 拍平是 6 节，其中主干 3 节
            assertEquals(6, tree.flatten().size());
            assertEquals(3, QlzgSectionOrdinals.trunkOrdinalCount(
                    QlzgSectionOrdinals.assign(tree.flatten())));
        }

        @Test
        @DisplayName("🔴 被【提升】的孤孙节点算主干 —— 这一条是本方法唯一的存在理由")
        void aPromotedOrphanCountsAsTrunk() {
            // 🔴 数入参里 level() == 1 的节点会得到 2，而纸上印了 4 个「N、」：
            //    S07-1-3 的层级链断了（S07-1 不在渲染清单里），assign 把它提升成主干节编号。
            //    消费方（工厂的补位节）拿这个数接着往下编，少算一个就会与它撞号 ——
            //    纸上出现两个「四、」，而编号重复【不报错】：模板发布成功、闸 B 全绿、
            //    目录里两行标题长得一模一样，只有读者翻到才看得见
            QlzgSectionSchema tree = schemaOf(
                    node("S06", 1),
                    node("S07", 1, node("S07-1", 2, node("S07-1-3", 3))),
                    node("S07A", 1));
            List<Node> rendered = selectFrom(tree, List.of("S06", "S07", "S07-1-3", "S07A"));

            List<OrdinalNode> assigned = QlzgSectionOrdinals.assign(rendered);
            assertEquals(List.of("一、", "二、", "三、", "四、"), ordinalsOf(rendered),
                    "前提：S07-1-3 确实被提升了 —— 这一条不成立的话下面那条就钉不住东西");
            assertEquals(4, QlzgSectionOrdinals.trunkOrdinalCount(assigned));
            assertEquals(3, rendered.stream().filter(node -> node.level() == 1).count(),
                    "对照：按【入参声明的 level】数是 3 —— 两个数不同，正是本方法要防的分叉");
        }

        @Test
        @DisplayName("空清单与 null 都是 0，不抛")
        void emptyAndNullAreZero() {
            assertEquals(0, QlzgSectionOrdinals.trunkOrdinalCount(List.of()));
            assertEquals(0, QlzgSectionOrdinals.trunkOrdinalCount(null));
        }

        /**
         * 照 {@code QlzgPlatformTemplateFactory#selectNodes} 的形状挑节点：
         * {@code flatten()} 之后按码集过滤，<b>顺序由 schema 决定</b>，不由清单顺序决定
         */
        private static List<Node> selectFrom(QlzgSectionSchema tree, List<String> wanted) {
            List<Node> out = new ArrayList<>();
            for (Node node : tree.flatten()) {
                if (wanted.contains(node.code())) {
                    out.add(node);
                }
            }
            return out;
        }
    }

}
