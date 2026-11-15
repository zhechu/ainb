package cn.enlev.ainb.module.qlzg.framework.document;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema.Node;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgSectionSchema#sortViolations()} 的行为钉 —— 重点是<b>递归到任意深度</b>
 *
 * <h3>🔴 这个方法此前【一条测试都没有】</h3>
 * 而它守的是本仓最典型的那类静默失效：{@code section_schema} 是<b>机构可改</b>的数据，
 * 有人给 S07 加一个子节、顺手写了 {@code sort = 85}，于是「市场比较法」排到了
 * S08「实地查勘」<b>之后</b>。后果链条上没有一处会响 ——
 * 品类自检只数节点个数，闸 B 只查占位符闭合，渲染照出、Word 照排，
 * 评估师拿到的是一份「方法推导写在查勘记录后面」的法定报告。
 *
 * <h3>🔴 递归化之前的形状：第三层的 sort 写错<b>任何地方都不报</b></h3>
 * 原先这里是「外层 {@code nodes} + 内层 {@code parent.children()}」的两层循环，
 * 而 2.0 的树加了第三层（S07-1 的七个测算子节 S07-1-1…S07-1-7）——
 * 第三层恰好是<b>最容易写错</b>的一层，因为它要塞进 710 与 720 之间那 9 个整数里。
 *
 * @author 走进新时代
 */
class QlzgSectionSchemaSortViolationsTest {

    private static Node node(String code, int level, int sort, Node... children) {
        return new Node(code, code, level, sort, false, null,
                List.of(), List.of(), null, Arrays.asList(children));
    }

    private static QlzgSectionSchema schemaOf(Node... nodes) {
        return new QlzgSectionSchema("TEST-1.0", null, Arrays.asList(nodes));
    }

    /** 断言清单里有一条描述提到了这个码 */
    private static void assertViolationMentions(List<String> violations, String code) {
        assertTrue(violations.stream().anyMatch(v -> v.contains(code)),
                "违规清单里必须点名 " + code + "，实际是：" + violations);
    }

    @Nested
    @DisplayName("合法形状")
    class Legal {

        @Test
        @DisplayName("🔴 2.0 那棵树的 sort 空间（脚本 35）本身必须一条都不报")
        void theSecondVersionSortSpaceIsLegal() {
            // 🔴 这一条是脚本 35 的【前置】：种子里的 sort 若在这里报违规，
            //    报告创建时 parseSectionSchema 会直接抛 REPORT_SECTION_SCHEMA_INVALID，
            //    而报错指向 schema、不指向那条 sort
            QlzgSectionSchema schema = schemaOf(
                    node("S16", 1, 50),
                    node("S19", 1, 60),
                    node("S01", 1, 100),
                    node("S02", 1, 200),
                    node("S03", 1, 300,
                            node("S03-1", 2, 310),
                            node("S03-2", 2, 320),
                            node("S03-3", 2, 330)),
                    node("S04", 1, 400),
                    node("S05", 1, 500),
                    node("S05A", 1, 550),
                    node("S06", 1, 600),
                    node("S17", 1, 620),
                    node("S18", 1, 640),
                    node("S07", 1, 700,
                            node("S07-1", 2, 710,
                                    node("S07-1-1", 3, 711),
                                    node("S07-1-2", 3, 712),
                                    node("S07-1-3", 3, 713),
                                    node("S07-1-4", 3, 714),
                                    node("S07-1-5", 3, 715),
                                    node("S07-1-6", 3, 716),
                                    node("S07-1-7", 3, 717)),
                            node("S07-2", 2, 720),
                            node("S07-3", 2, 730),
                            node("S07-4", 2, 740),
                            node("S07-5", 2, 750)),
                    node("S07A", 1, 760),
                    node("S07B", 1, 770),
                    node("S08", 1, 800, node("S08-1", 2, 810)),
                    node("S09", 1, 900),
                    node("S10", 1, 1000),
                    node("S11", 1, 1100),
                    node("S12", 1, 1200),
                    node("S13", 1, 1300),
                    node("S14", 1, 1400),
                    node("S15", 1, 1500));

            assertEquals(List.of(), schema.sortViolations());
            assertEquals(38, schema.flatten().size(), "2.0 是 38 节");
        }

        @Test
        @DisplayName("空树不报")
        void anEmptyTreeIsLegal() {
            assertEquals(List.of(), schemaOf().sortViolations());
        }
    }

    @Nested
    @DisplayName("🔴 第三层：递归化之前【一个都不报】")
    class ThirdLevel {

        @Test
        @DisplayName("孙节点的 sort 越过了叔节点（S07-2 = 720）必须报")
        void aGrandchildCrossingItsUncleIsReported() {
            QlzgSectionSchema schema = schemaOf(
                    node("S07", 1, 700,
                            node("S07-1", 2, 710,
                                    node("S07-1-1", 3, 711),
                                    // 🔴 725 > 720：扁平按 sort 升序时，这个测算子节
                                    //    会排到 S07-2「交易情况修正」【之后】
                                    node("S07-1-2", 3, 725)),
                            node("S07-2", 2, 720)),
                    node("S08", 1, 800));

            List<String> violations = schema.sortViolations();

            assertEquals(1, violations.size(), "实际是：" + violations);
            assertViolationMentions(violations, "S07-1-2");
            // 🔴 报错必须说出【越过了谁】：只说「sort 不合法」的话，
            //    改品类的人得自己把整棵树铺开才知道 725 撞的是 720
            assertViolationMentions(violations, "S07-2");
        }

        @Test
        @DisplayName("孙节点没有大于它前一个孙节点必须报")
        void aGrandchildNotGreaterThanItsPredecessorIsReported() {
            QlzgSectionSchema schema = schemaOf(
                    node("S07", 1, 700,
                            node("S07-1", 2, 710,
                                    node("S07-1-1", 3, 711),
                                    node("S07-1-2", 3, 711))));

            List<String> violations = schema.sortViolations();

            assertEquals(1, violations.size(), "实际是：" + violations);
            assertViolationMentions(violations, "S07-1-2");
        }

        @Test
        @DisplayName("孙节点没有大于它的父节点必须报")
        void aGrandchildNotGreaterThanItsParentIsReported() {
            QlzgSectionSchema schema = schemaOf(
                    node("S07", 1, 700,
                            node("S07-1", 2, 710, node("S07-1-1", 3, 710))));

            assertViolationMentions(schema.sortViolations(), "S07-1-1");
        }

        @Test
        @DisplayName("🔴 最后一个子节的子树，上界【继承】本层的上界，不是无穷大")
        void theLastChildSubtreeInheritsItsParentUpperBound() {
            // 🔴 S08-1 是 S08 的独子，它自己的子节上界不是「无穷大」，
            //    而是 S08 的下一个兄弟 S09（900）。
            //    写成无穷大的话，一个 sort = 950 的孙节点会被判合法，
            //    而它在扁平序里排到了 S09「评估假设」【之后】
            QlzgSectionSchema schema = schemaOf(
                    node("S08", 1, 800,
                            node("S08-1", 2, 810, node("S08-1-1", 3, 950))),
                    node("S09", 1, 900));

            List<String> violations = schema.sortViolations();

            assertEquals(1, violations.size(), "实际是：" + violations);
            assertViolationMentions(violations, "S08-1-1");
            assertViolationMentions(violations, "S09");
        }

        @Test
        @DisplayName("最后一个主干节的子树没有上界（无穷大）")
        void theLastTrunkSubtreeHasNoUpperBound() {
            QlzgSectionSchema schema = schemaOf(
                    node("S14", 1, 1400),
                    node("S15", 1, 1500,
                            node("S15-1", 2, 1510),
                            node("S15-2", 2, 99999)));

            assertEquals(List.of(), schema.sortViolations());
        }

        @Test
        @DisplayName("第四层也照校")
        void theFourthLevelIsCheckedToo() {
            QlzgSectionSchema schema = schemaOf(
                    node("S07", 1, 700,
                            node("S07-1", 2, 710,
                                    // 🔴 719 是【合法】的（落在 711 与叔节点 720 之间），
                                    //    725 才越界 —— 上界是 S07-2 的 720，不是 S07-1-1 的区间
                                    node("S07-1-1", 3, 711, node("S07-1-1-1", 4, 725))),
                            node("S07-2", 2, 720)));

            assertViolationMentions(schema.sortViolations(), "S07-1-1-1");
        }
    }

    @Nested
    @DisplayName("前两层：递归化之前就有的那部分，行为不能变")
    class FirstTwoLevels {

        @Test
        @DisplayName("子节越过下一个主干节必须报")
        void aChildCrossingTheNextTrunkNodeIsReported() {
            // 🔴 这就是方案里举的那个例子：有人给 S07 加一个子节、顺手写了 sort = 85
            QlzgSectionSchema schema = schemaOf(
                    node("S07", 1, 700, node("S07-6", 2, 850)),
                    node("S08", 1, 800));

            List<String> violations = schema.sortViolations();

            assertEquals(1, violations.size(), "实际是：" + violations);
            assertViolationMentions(violations, "S07-6");
            assertViolationMentions(violations, "S08");
        }

        @Test
        @DisplayName("主干节没有大于上一个主干节必须报")
        void aTrunkNodeNotGreaterThanItsPredecessorIsReported() {
            QlzgSectionSchema schema = schemaOf(node("S01", 1, 100), node("S02", 1, 100));

            assertViolationMentions(schema.sortViolations(), "S02");
        }

        @Test
        @DisplayName("子节没有大于它的父节点必须报")
        void aChildNotGreaterThanItsParentIsReported() {
            QlzgSectionSchema schema = schemaOf(node("S03", 1, 300, node("S03-1", 2, 300)));

            assertViolationMentions(schema.sortViolations(), "S03-1");
        }

        @Test
        @DisplayName("🔴 一次把全部问题都报出来，不是只报第一条")
        void everyViolationIsReportedAtOnce() {
            // 🔴 返回【清单】而不是抛异常就是为了这个：闸 B 要一次把全部问题交给改品类的人，
            //    改一条、发布、再报下一条要循环十几次
            QlzgSectionSchema schema = schemaOf(
                    node("S01", 1, 100),
                    node("S02", 1, 100),
                    node("S03", 1, 300, node("S03-1", 2, 250)),
                    node("S04", 1, 400));

            assertEquals(2, schema.sortViolations().size(),
                    "S02 与 S03-1 两处违规都要报，实际是：" + schema.sortViolations());
        }

        @Test
        @DisplayName("sort 缺省兜 0 —— 于是「忘了写 sort」会被判成违规，不会静默排在最前")
        void aMissingSortFallsBackToZeroAndIsThereforeReported() {
            // 🔴 parseNode 的 asInt(map.get("sort"), 0) 兜的是 0，不是 null。
            //    所以漏写 sort 的子节 sort = 0，必然不大于父节 → 报违规。
            //    这一条钉的是「兜底值不会绕过检查」：若兜成一个很大的数，
            //    漏写 sort 的节会静默排到整份报告最后，而这里一条都不报
            QlzgSectionSchema schema = QlzgSectionSchema.parseJson("""
                    {"schema_version":"TEST-1.0","nodes":[
                      {"code":"S07","title":"评估方法","level":1,"sort":700,"children":[
                        {"code":"S07-1","title":"市场比较法","level":2}
                      ]}
                    ]}""");

            assertViolationMentions(schema.sortViolations(), "S07-1");
        }
    }

}
