package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.FieldDiff;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.FieldKind;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.SectionDiff;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.SectionKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 两版快照之间的红标 —— §11.11.3
 *
 * <h3>🔴 本文件钉的第一件事：TEXT 类变了发 {@code PARAGRAPH}，不是笼统的 {@code VALUE}</h3>
 * V5 原话是「值变了的字段标红，<b>段落文字变了也标红</b>（M2 下 AI 重生成一段，
 * 复核人必须看见）」。而 {@code qlzg_report_section} 没有正文列 ——
 * 一节的散文住在 TEXT 类字段行上。所以「段落」在 MVP 里就是有落点的，
 * 而它必须是一个<b>能被单独数出来</b>的分类：复核人最先要问的正是
 * 「有没有哪一段散文被改过」，混在几百条 VALUE 里等于没答
 *
 * <h3>🔴 第二件事：「比不了」永远不等于「没有变化」</h3>
 * 三种比不了 —— 快照读不出来、上一版没冻章节、版式那一侧不知道 ——
 * 每一种都要有一句会被印出来的理由。空清单在界面上读起来是「本版没有变更」，
 * 而复核人看完会签字，签的是一份没有比对过的东西。假绿比红标更坏
 *
 * <h3>🔴 第三件事：来源变了要<b>单独</b>报，即使值一个字没动</h3>
 * 「值从 120 万变成 130 万」与「值没变、来源从 CALC 变成 MANUAL」是两件
 * 严重程度完全不同的事 —— 后者意味着有人手改了一个本该由测算给出的数，
 * 只比值的 diff 抓不到这一层
 *
 * @author 走进新时代
 */
class QlzgReportVersionDiffTest {

    private static QlzgReportVersionDiffRespVO diff(String from, String to) {
        return QlzgReportVersionDiff.diff(QlzgReportSnapshot.parse(from), QlzgReportSnapshot.parse(to));
    }

    private static String fields(String... items) {
        return "{\"shape\":2,\"fields\":[" + String.join(",", items) + "],\"sections\":[]}";
    }

    private static FieldDiff only(QlzgReportVersionDiffRespVO vo) {
        assertEquals(1, vo.getFieldDiff().size(), "应当恰好一条红标，实际：" + vo.getFieldDiff());
        return vo.getFieldDiff().get(0);
    }

    // ==================== 🔴 PARAGRAPH vs VALUE ====================

    @Test
    @DisplayName("🔴 TEXT 类的 valueStr 变了 → PARAGRAPH，【不是】VALUE")
    void textKindChangeIsReportedAsParagraph() {
        QlzgReportVersionDiffRespVO vo = diff(
                fields("{\"id\":1,\"fieldKey\":\"conclusion\",\"fieldKind\":\"TEXT\",\"valueStr\":\"经评估，该宗地价值为 120 万元。\"}"),
                fields("{\"id\":1,\"fieldKey\":\"conclusion\",\"fieldKind\":\"TEXT\",\"valueStr\":\"经评估，该宗地价值为 130 万元。\"}"));

        FieldDiff row = only(vo);
        assertEquals(List.of(FieldKind.PARAGRAPH), row.getChangeKinds());
        assertEquals("经评估，该宗地价值为 120 万元。", row.getOldValue());
        assertEquals("经评估，该宗地价值为 130 万元。", row.getNewValue());
        assertEquals(1, vo.getChangedFieldCount());
        assertEquals(1, vo.getChangedParagraphCount(), "段落数是单独数出来的，复核人最先要问的就是它");
    }

    @Test
    @DisplayName("🔴 数值类（AREA）的 valueNum 变了 → VALUE，且不计进段落数")
    void numericKindChangeIsReportedAsValue() {
        QlzgReportVersionDiffRespVO vo = diff(
                fields("{\"id\":1,\"fieldKey\":\"building_area\",\"fieldKind\":\"AREA\",\"valueNum\":\"128.60\"}"),
                fields("{\"id\":1,\"fieldKey\":\"building_area\",\"fieldKind\":\"AREA\",\"valueNum\":\"132.40\"}"));

        FieldDiff row = only(vo);
        assertEquals(List.of(FieldKind.VALUE), row.getChangeKinds());
        assertEquals("128.60", row.getOldValue());
        assertEquals("132.40", row.getNewValue());
        assertEquals(1, vo.getChangedFieldCount());
        assertEquals(0, vo.getChangedParagraphCount());
    }

    @Test
    @DisplayName("DATE 类变了 → VALUE，显示的是 valueDate 那一态")
    void dateKindChangeShowsTheDateState() {
        FieldDiff row = only(diff(
                fields("{\"id\":1,\"fieldKind\":\"DATE\",\"valueDate\":\"2026-01-01\"}"),
                fields("{\"id\":1,\"fieldKind\":\"DATE\",\"valueDate\":\"2026-06-30\"}")));

        assertEquals(List.of(FieldKind.VALUE), row.getChangeKinds());
        assertEquals("2026-01-01", row.getOldValue());
        assertEquals("2026-06-30", row.getNewValue());
    }

    @Test
    @DisplayName("🔴 只有复合值变了 → 照样进清单，且显示的是那一份 JSON，【不是】两个一模一样的值")
    void valueJsonOnlyChangeIsStillVisible() {
        FieldDiff row = only(diff(
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"128.60\","
                        + "\"valueJson\":{\"parts\":[100,28.6]}}"),
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"128.60\","
                        + "\"valueJson\":{\"parts\":[110,18.6]}}")));

        assertEquals(List.of(FieldKind.VALUE), row.getChangeKinds());
        // 🔴 asText() 对对象节点给的是空串 —— 那两个空串相等，这一格就压根不进清单了
        assertEquals("{\"parts\":[100,28.6]}", row.getOldValue());
        assertEquals("{\"parts\":[110,18.6]}", row.getNewValue());
    }

    // ==================== 🔴 来源变了单独报 ====================

    @Test
    @DisplayName("🔴 值一个字没动、来源从 CALC 变成 MANUAL → 照样一条红标（SOURCE）")
    void sourceChangeAloneIsReported() {
        QlzgReportVersionDiffRespVO vo = diff(
                fields("{\"id\":1,\"fieldKind\":\"AMOUNT\",\"valueNum\":\"1200000\","
                        + "\"sourceType\":\"CALC\",\"sourceRefId\":4096,\"provenanceId\":6001}"),
                fields("{\"id\":1,\"fieldKind\":\"AMOUNT\",\"valueNum\":\"1200000\","
                        + "\"sourceType\":\"MANUAL\",\"sourceRefId\":1,\"provenanceId\":6002}"));
        FieldDiff row = only(vo);

        assertEquals(List.of(FieldKind.SOURCE), row.getChangeKinds());
        assertEquals("1200000", row.getOldValue());
        assertEquals("1200000", row.getNewValue());
        assertEquals("CALC", row.getOldSourceType());
        assertEquals("MANUAL", row.getNewSourceType());
        assertEquals(4096L, row.getOldSourceRefId());
        assertEquals(1L, row.getNewSourceRefId());
        assertEquals(6001L, row.getOldProvenanceId());
        assertEquals(6002L, row.getNewProvenanceId());
        assertEquals(0, vo.getChangedParagraphCount(), "值没变就不该被数成「段落变了」");
    }

    @Test
    @DisplayName("值与来源一起变 → 一条红标带两种，不拆成两条")
    void valueAndSourceChangeShareOneRow() {
        FieldDiff row = only(diff(
                fields("{\"id\":1,\"fieldKind\":\"AMOUNT\",\"valueNum\":\"1200000\",\"sourceType\":\"CALC\"}"),
                fields("{\"id\":1,\"fieldKind\":\"AMOUNT\",\"valueNum\":\"1300000\",\"sourceType\":\"MANUAL\"}")));

        assertEquals(List.of(FieldKind.VALUE, FieldKind.SOURCE), row.getChangeKinds());
    }

    @Test
    @DisplayName("🔴 改了值就必然换一行溯源，那【不算】来源变了——否则 SOURCE 在每一行上都亮")
    void provenanceTurnoverCausedByValueEditIsNotASourceChange() {
        // 这两行的 sourceType 与 sourceRefId 一个字都没动，只有值与随之而来的 provenanceId 变了。
        // 判据来自 QlzgReportFieldServiceImpl#manualProvenanceId：值变了就写一行新的溯源
        FieldDiff row = only(diff(
                fields("{\"id\":1,\"fieldKind\":\"AMOUNT\",\"valueNum\":\"2680000\","
                        + "\"sourceType\":\"MANUAL\",\"provenanceId\":28}"),
                fields("{\"id\":1,\"fieldKind\":\"AMOUNT\",\"valueNum\":\"2688000\","
                        + "\"sourceType\":\"MANUAL\",\"provenanceId\":39}")));

        assertEquals(List.of(FieldKind.VALUE), row.getChangeKinds(),
                "SOURCE 与 VALUE 一起亮等于没亮：复核人是照着红标分配注意力的，"
                        + "教他忽略一个 kind，代价是连真的那一条一起忽略");
        // 🔴 两个编号照样透出——「不算来源变了」不等于「藏起来」，
        //    界面上那一格的依据仍然点得开
        assertEquals(28L, row.getOldProvenanceId());
        assertEquals(39L, row.getNewProvenanceId());
    }

    @Test
    @DisplayName("🔴 值一个字没动、只有 provenanceId 换了 → 仍然是 SOURCE（换了依据）")
    void provenanceRepointWithoutValueEditIsASourceChange() {
        // 这是 /field/attach-material 的形状：纸上印的字一模一样，背后的出处换了
        FieldDiff row = only(diff(
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"89.60\","
                        + "\"sourceType\":\"MANUAL\",\"provenanceId\":13}"),
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"89.60\","
                        + "\"sourceType\":\"MANUAL\",\"provenanceId\":77}")));

        assertEquals(List.of(FieldKind.SOURCE), row.getChangeKinds());
        assertEquals("89.60", row.getOldValue());
        assertEquals("89.60", row.getNewValue());
    }

    @Test
    @DisplayName("🔴 「已确认 → 未确认」单独一种 MARK：R16 要的是标红字段全部已确认，这一条是复核人最该看见的")
    void confirmRegressionIsReportedAsMark() {
        FieldDiff row = only(diff(
                fields("{\"id\":1,\"fieldKind\":\"TEXT\",\"valueStr\":\"同一段话\","
                        + "\"isMarked\":true,\"isConfirmed\":true,\"confirmedBy\":2048}"),
                fields("{\"id\":1,\"fieldKind\":\"TEXT\",\"valueStr\":\"同一段话\","
                        + "\"isMarked\":true,\"isConfirmed\":false}")));

        assertEquals(List.of(FieldKind.MARK), row.getChangeKinds());
        assertEquals(Boolean.TRUE, row.getOldConfirmed());
        assertEquals(Boolean.FALSE, row.getNewConfirmed());
    }

    @Test
    @DisplayName("一个字都没变的格子【不进清单】——一份报告几百格，全给就等于没给")
    void unchangedFieldsAreAbsent() {
        String same = "{\"id\":1,\"fieldKey\":\"a\",\"fieldKind\":\"AREA\",\"valueNum\":\"128.60\","
                + "\"sourceType\":\"CALC\",\"isMarked\":false,\"isConfirmed\":false}";
        QlzgReportVersionDiffRespVO vo = diff(fields(same), fields(same));

        assertTrue(vo.getFieldDiff().isEmpty());
        assertEquals(0, vo.getChangedFieldCount());
        assertTrue(vo.getFieldComparable());
        assertNull(vo.getFieldNotComparableReason());
    }

    // ==================== 新增与删除 ====================

    @Test
    @DisplayName("新增的一格 → ADDED，旧值那一侧全为 null")
    void addedFieldHasNoOldSide() {
        FieldDiff row = only(diff(fields(),
                fields("{\"id\":9,\"fieldKey\":\"new_one\",\"fieldKind\":\"AMOUNT\",\"valueNum\":\"500\"}")));

        assertEquals(List.of(FieldKind.ADDED), row.getChangeKinds());
        assertEquals(9L, row.getFieldId());
        assertNull(row.getOldValue());
        assertEquals("500", row.getNewValue());
        assertNull(row.getOldSourceType());
    }

    @Test
    @DisplayName("🔴 删掉的一格 → REMOVED，且排在清单【最后】：它在新版的文档里没有位置可站")
    void removedFieldIsReportedAndSortedLast() {
        QlzgReportVersionDiffRespVO vo = diff(
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"100\"},"
                        + "{\"id\":2,\"fieldKind\":\"AREA\",\"valueNum\":\"200\"}"),
                fields("{\"id\":2,\"fieldKind\":\"AREA\",\"valueNum\":\"222\"}"));

        assertEquals(2, vo.getFieldDiff().size());
        assertEquals(2L, vo.getFieldDiff().get(0).getFieldId(), "先给新版文档顺序里的那一条");
        FieldDiff removed = vo.getFieldDiff().get(1);
        assertEquals(List.of(FieldKind.REMOVED), removed.getChangeKinds());
        assertEquals(1L, removed.getFieldId());
        assertEquals("100", removed.getOldValue());
        assertNull(removed.getNewValue());
    }

    // ==================== 🔴 配对：不能把两格折成一格 ====================

    @Test
    @DisplayName("🔴 同一个 fieldKey 的两格各改各的 → 两条红标，【不是】一条")
    void repeatedFieldKeyYieldsTwoRows() {
        QlzgReportVersionDiffRespVO vo = diff(
                fields("{\"id\":1,\"fieldKey\":\"评估结论\",\"fieldKind\":\"TEXT\",\"valueStr\":\"甲\"},"
                        + "{\"id\":2,\"fieldKey\":\"评估结论\",\"fieldKind\":\"TEXT\",\"valueStr\":\"乙\"}"),
                fields("{\"id\":1,\"fieldKey\":\"评估结论\",\"fieldKind\":\"TEXT\",\"valueStr\":\"甲改\"},"
                        + "{\"id\":2,\"fieldKey\":\"评估结论\",\"fieldKind\":\"TEXT\",\"valueStr\":\"乙改\"}"));

        assertEquals(2, vo.getFieldDiff().size());
        assertEquals(2, vo.getChangedParagraphCount());
    }

    @Test
    @DisplayName("sectionTitle 从章节快照里取，新版优先")
    void sectionTitleIsResolvedFromTheFrozenSections() {
        QlzgReportVersionDiffRespVO vo = QlzgReportVersionDiff.diff(
                QlzgReportSnapshot.parse("{\"shape\":2,\"fields\":["
                        + "{\"id\":1,\"sectionId\":5120,\"fieldKind\":\"AREA\",\"valueNum\":\"1\"}],"
                        + "\"sections\":[{\"id\":5120,\"sectionTitle\":\"旧标题\"}]}"),
                QlzgReportSnapshot.parse("{\"shape\":2,\"fields\":["
                        + "{\"id\":1,\"sectionId\":5120,\"fieldKind\":\"AREA\",\"valueNum\":\"2\"}],"
                        + "\"sections\":[{\"id\":5120,\"sectionTitle\":\"新标题\"}]}"));

        assertEquals("新标题", only(vo).getSectionTitle());
    }

    @Test
    @DisplayName("两版都没冻章节（形状 1）→ sectionTitle 为 null，前端回落到显示 fieldKey")
    void sectionTitleIsNullWhenSectionsWereNeverFrozen() {
        FieldDiff row = only(diff(
                "[{\"id\":1,\"sectionId\":5120,\"fieldKey\":\"building_area\",\"fieldKind\":\"AREA\",\"valueNum\":\"1\"}]",
                "[{\"id\":1,\"sectionId\":5120,\"fieldKey\":\"building_area\",\"fieldKind\":\"AREA\",\"valueNum\":\"2\"}]"));

        assertEquals("building_area", row.getFieldKey());
        assertNull(row.getSectionTitle());
    }

    // ==================== 🔴 比不了 ≠ 没有变化 ====================

    @Test
    @DisplayName("🔴 上一版是形状 1（没冻章节）→ 字段可比、段落不可比，且理由会被印出来")
    void shapeOneFromVersionMakesSectionsIncomparableOnly() {
        QlzgReportVersionDiffRespVO vo = diff(
                "[{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"1\"}]",
                "{\"shape\":2,\"fields\":[{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"2\"}],\"sections\":[]}");

        assertTrue(vo.getFieldComparable());
        assertEquals(1, vo.getFieldDiff().size(), "字段那一边照常比");
        assertFalse(vo.getSectionComparable());
        assertTrue(vo.getSectionNotComparableReason().contains("没有冻章节"),
                "理由要说清是「没法比」而不是「没有变化」：" + vo.getSectionNotComparableReason());
        assertTrue(vo.getSectionDiff().isEmpty());
    }

    @Test
    @DisplayName("🔴 快照读不出来 → 两个 comparable 都为 false，各带一句理由，【不抛异常】")
    void unparsableSnapshotIsAFactNotAnException() {
        QlzgReportVersionDiffRespVO vo = diff("not json", "{\"shape\":2,\"fields\":[]}");

        assertFalse(vo.getFieldComparable());
        assertTrue(vo.getFieldNotComparableReason().contains("上一版"),
                "理由要指出是哪一侧坏了：" + vo.getFieldNotComparableReason());
        assertFalse(vo.getSectionComparable());
        assertTrue(vo.getFieldDiff().isEmpty());
        assertEquals(0, vo.getChangedFieldCount());
    }

    @Test
    @DisplayName("🔴 templateVersionChanged：任一侧不知道时为 null（不是 false）——版式换了会让每一段正文都可能变")
    void templateVersionChangedIsNullWhenEitherSideIsUnknown() {
        assertNull(diff("[{\"id\":1}]", "{\"shape\":2,\"templateVersionId\":61,\"fields\":[]}")
                .getTemplateVersionChanged());
        assertNull(diff("{\"shape\":2,\"fields\":[]}", "{\"shape\":2,\"fields\":[]}")
                .getTemplateVersionChanged());
        assertEquals(Boolean.TRUE, diff(
                "{\"shape\":2,\"templateVersionId\":60,\"fields\":[]}",
                "{\"shape\":2,\"templateVersionId\":61,\"fields\":[]}").getTemplateVersionChanged());
        assertEquals(Boolean.FALSE, diff(
                "{\"shape\":2,\"templateVersionId\":61,\"fields\":[]}",
                "{\"shape\":2,\"templateVersionId\":61,\"fields\":[]}").getTemplateVersionChanged());
    }

    // ==================== 章节级 ====================

    private static String sections(String... items) {
        return "{\"shape\":2,\"fields\":[],\"sections\":[" + String.join(",", items) + "]}";
    }

    @Test
    @DisplayName("🔴 准则条款号变了 → CLAUSE_REF。它是 G-04 的输入，也就是一条法律事实，不是排版")
    void clauseRefChangeIsItsOwnKind() {
        SectionDiff row = onlySection(diff(
                sections("{\"id\":5120,\"sectionCode\":\"S03\",\"sectionTitle\":\"三、评估对象概况\","
                        + "\"clauseRef\":\"《资产评估执业准则——不动产》第十一条\",\"sort\":30,\"level\":1}"),
                sections("{\"id\":5120,\"sectionCode\":\"S03\",\"sectionTitle\":\"三、评估对象概况\","
                        + "\"clauseRef\":\"《资产评估执业准则——不动产》第十二条\",\"sort\":30,\"level\":1}")));

        assertEquals(List.of(SectionKind.CLAUSE_REF), row.getChangeKinds());
        assertEquals("《资产评估执业准则——不动产》第十一条", row.getOldClauseRef());
        assertEquals("《资产评估执业准则——不动产》第十二条", row.getNewClauseRef());
    }

    @Test
    @DisplayName("标题、内容来源、顺序一起变 → 一条红标带三种")
    void sectionChangesShareOneRow() {
        SectionDiff row = onlySection(diff(
                sections("{\"id\":5120,\"sectionTitle\":\"三、评估对象概况\","
                        + "\"contentMode\":\"STATIC\",\"sort\":30,\"level\":1}"),
                sections("{\"id\":5120,\"sectionTitle\":\"三、评估对象基本情况\","
                        + "\"contentMode\":\"MIXED\",\"sort\":20,\"level\":2}")));

        assertEquals(List.of(SectionKind.TITLE, SectionKind.CONTENT_MODE, SectionKind.ORDER),
                row.getChangeKinds());
    }

    @Test
    @DisplayName("章节新增与删除各一条，删除的排在最后")
    void sectionAddedAndRemoved() {
        QlzgReportVersionDiffRespVO vo = diff(
                sections("{\"id\":1,\"sectionTitle\":\"一\"},{\"id\":2,\"sectionTitle\":\"二\"}"),
                sections("{\"id\":2,\"sectionTitle\":\"二\"},{\"id\":3,\"sectionTitle\":\"三\"}"));

        assertEquals(2, vo.getSectionDiff().size());
        assertEquals(List.of(SectionKind.ADDED), vo.getSectionDiff().get(0).getChangeKinds());
        assertEquals(3L, vo.getSectionDiff().get(0).getSectionId());
        assertEquals(List.of(SectionKind.REMOVED), vo.getSectionDiff().get(1).getChangeKinds());
        assertEquals(1L, vo.getSectionDiff().get(1).getSectionId());
        assertEquals(2, vo.getChangedSectionCount());
    }

    @Test
    @DisplayName("sectionComparable 为 false 时 sectionDiff 是空清单，而 changedSectionCount 为 0")
    void sectionDiffIsEmptyWhenNotComparable() {
        QlzgReportVersionDiffRespVO vo = diff("[{\"id\":1}]", "[{\"id\":1}]");

        assertFalse(vo.getSectionComparable());
        assertTrue(vo.getSectionDiff().isEmpty());
        assertEquals(0, vo.getChangedSectionCount());
    }

    // ==================== 自检：这些断言不是空的 ====================

    @Test
    @DisplayName("🔴 自检：上面那几条「恰好一条」的断言真的在数东西，而不是恒过")
    void selfCheckTheHelpersAreNotVacuous() {
        // 两格都变 → only() 必须炸；这一条不炸就说明上面那批 assertEquals(1, …) 是空的
        QlzgReportVersionDiffRespVO two = diff(
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"1\"},"
                        + "{\"id\":2,\"fieldKind\":\"AREA\",\"valueNum\":\"1\"}"),
                fields("{\"id\":1,\"fieldKind\":\"AREA\",\"valueNum\":\"2\"},"
                        + "{\"id\":2,\"fieldKind\":\"AREA\",\"valueNum\":\"2\"}"));
        assertEquals(2, two.getFieldDiff().size());
        assertEquals(2, two.getChangedFieldCount());
        assertEquals(0, two.getChangedParagraphCount());
        assertTrue(two.getSectionDiff().isEmpty(), "字段变了不该带出章节红标");
    }

    // ==================== 小工具 ====================

    /** {@code only()} 只能用在字段那一边；章节那一边用这一个，免得两条断言互相看不见 */
    private static SectionDiff onlySection(QlzgReportVersionDiffRespVO vo) {
        assertEquals(1, vo.getSectionDiff().size(), "应当恰好一条章节红标，实际：" + vo.getSectionDiff());
        return vo.getSectionDiff().get(0);
    }

}
