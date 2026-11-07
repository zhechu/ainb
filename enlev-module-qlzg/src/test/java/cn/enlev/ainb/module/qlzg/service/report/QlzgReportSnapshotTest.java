package cn.enlev.ainb.module.qlzg.service.report;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 快照读侧的两种形状 —— {@code QlzgReportSnapshot}
 *
 * <h3>🔴 本文件钉的核心是那一句「认不出来」必须与「认出来是空的」分开</h3>
 * 一份 I6-b 之前定稿的报告，快照里<b>压根没有</b>章节那一部分；
 * 一份真的没有章节的报告，快照里有一个空的 {@code sections} 数组。
 * 把前者折成后者的话，红标会给出「章节没有变化」——
 * 那是一句假话，而复核人看完会签字，签的是一份没有比对过的东西。
 * 假绿比红标更坏，所以这一条必须有测试钉住，
 * 否则下一次「顺手简化」就会把 {@code null} 折成 {@code emptyList()}。
 *
 * <h3>🔴 坏快照<b>不抛异常</b>也是本文件钉的</h3>
 * 一份读不出来的快照意味着那一版档案已经坏了，那是一个<b>事实</b>，
 * 要显示给复核人看。抛出去的话整个 diff 端点 500，
 * 他连「哪一版坏了」都看不到
 *
 * @author 走进新时代
 */
class QlzgReportSnapshotTest {

    /** 形状 1：I6-b 之前定稿的那些版本，根是一个裸数组 */
    private static final String SHAPE_1 = "["
            + "{\"id\":9216,\"sectionId\":5120,\"fieldKey\":\"building_area\","
            + "\"fieldKind\":\"AREA\",\"valueNum\":\"128.60\",\"sourceType\":\"CALC\"}"
            + "]";

    /** 形状 2：I6-b 起，根是对象，带 sections 与 templateVersionId */
    private static final String SHAPE_2 = "{\"shape\":2,\"templateVersionId\":61,"
            + "\"fields\":[{\"id\":9216,\"fieldKind\":\"AREA\",\"valueNum\":\"132.40\"}],"
            + "\"sections\":[{\"id\":5120,\"sectionCode\":\"S03\","
            + "\"sectionTitle\":\"三、评估对象概况\",\"sort\":30,\"level\":1}]}";

    // ==================== 两种形状 ====================

    @Test
    @DisplayName("🔴 形状 1（裸数组）读得出字段，而 hasSections 为 false、getSections 为 null")
    void shapeOneIsReadableButHasNoSections() {
        QlzgReportSnapshot snapshot = QlzgReportSnapshot.parse(SHAPE_1);

        assertTrue(snapshot.isParsable());
        assertEquals(1, snapshot.getFields().size());
        assertEquals("128.60", QlzgReportSnapshot.text(snapshot.getFields().get(0), "valueNum"));
        assertFalse(snapshot.hasSections());
        assertNull(snapshot.getSections());
        // 🔴 形状 1 里没有模板版本编号，而「不知道」在 diff 里必须报成 null 而不是 false
        assertNull(snapshot.getTemplateVersionId());
    }

    @Test
    @DisplayName("形状 2 读得出字段、章节与模板版本编号")
    void shapeTwoCarriesSectionsAndTemplateVersion() {
        QlzgReportSnapshot snapshot = QlzgReportSnapshot.parse(SHAPE_2);

        assertTrue(snapshot.isParsable());
        assertEquals(1, snapshot.getFields().size());
        assertTrue(snapshot.hasSections());
        assertEquals(1, snapshot.getSections().size());
        assertEquals("三、评估对象概况",
                QlzgReportSnapshot.text(snapshot.getSections().get(0), "sectionTitle"));
        assertEquals(61L, snapshot.getTemplateVersionId());
    }

    @Test
    @DisplayName("🔴 sections 键在、而值是空数组 → hasSections 为 true，与「键不在」不是一回事")
    void emptySectionsArrayIsNotTheSameAsMissingSections() {
        QlzgReportSnapshot empty = QlzgReportSnapshot.parse(
                "{\"shape\":2,\"fields\":[],\"sections\":[]}");
        QlzgReportSnapshot missing = QlzgReportSnapshot.parse("{\"shape\":2,\"fields\":[]}");

        assertTrue(empty.hasSections(), "空数组是「冻了、而真的一个章节都没有」");
        assertEquals(0, empty.getSections().size());
        assertFalse(missing.hasSections(), "键不在是「这一版压根没冻章节」");
        assertNull(missing.getSections());
    }

    @Test
    @DisplayName("fields 键不在或不是数组 → 空清单（不是 null）：字段那一边没有「没冻」这个状态")
    void missingFieldsKeyYieldsEmptyList() {
        assertEquals(0, QlzgReportSnapshot.parse("{\"shape\":2}").getFields().size());
        assertEquals(0, QlzgReportSnapshot.parse("{\"shape\":2,\"fields\":{}}").getFields().size());
    }

    // ==================== 坏快照：不抛异常 ====================

    @Test
    @DisplayName("🔴 读不出来的快照 → isParsable 为 false，【不抛异常】")
    void unparsableSnapshotDoesNotThrow() {
        for (String json : new String[]{null, "", "   ", "not json at all", "{\"shape\":2,", "123", "\"abc\""}) {
            QlzgReportSnapshot snapshot = QlzgReportSnapshot.parse(json);
            assertFalse(snapshot.isParsable(), "读不出来：" + json);
            assertEquals(0, snapshot.getFields().size());
            assertFalse(snapshot.hasSections());
        }
    }

    @Test
    @DisplayName("🔴 读不出来时两次 parse 给的是同一个不可变实例，而不是两份空壳")
    void unparsableIsASharedSentinel() {
        assertSame(QlzgReportSnapshot.parse(null), QlzgReportSnapshot.parse("{{{"));
    }

    // ==================== 逐键读 ====================

    @Test
    @DisplayName("🔴 longOf 对 \"128.60\" 给 null，【不给 0】——asLong 的默认值会静默指向另一行")
    void longOfRefusesToFoldAnUnparsableNumberIntoZero() {
        JsonNode node = QlzgReportSnapshot.parse(
                "[{\"a\":128,\"b\":\"129\",\"c\":\"128.60\",\"d\":\"abc\",\"e\":null}]")
                .getFields().get(0);

        assertEquals(128L, QlzgReportSnapshot.longOf(node, "a"));
        assertEquals(129L, QlzgReportSnapshot.longOf(node, "b"));
        assertNull(QlzgReportSnapshot.longOf(node, "c"));
        assertNull(QlzgReportSnapshot.longOf(node, "d"));
        assertNull(QlzgReportSnapshot.longOf(node, "e"));
        assertNull(QlzgReportSnapshot.longOf(node, "不存在的键"));
        assertNull(QlzgReportSnapshot.longOf(null, "a"));
    }

    @Test
    @DisplayName("🔴 boolOf 认 0/1 与 true/false 两种写法：MySQL 的 bit(1) 经 Jackson 两种都可能出现")
    void boolOfAcceptsBothBitAndBooleanSpellings() {
        JsonNode node = QlzgReportSnapshot.parse(
                "[{\"a\":true,\"b\":false,\"c\":1,\"d\":0,\"e\":\"true\",\"f\":\"0\",\"g\":\"也许\"}]")
                .getFields().get(0);

        assertEquals(Boolean.TRUE, QlzgReportSnapshot.boolOf(node, "a"));
        assertEquals(Boolean.FALSE, QlzgReportSnapshot.boolOf(node, "b"));
        assertEquals(Boolean.TRUE, QlzgReportSnapshot.boolOf(node, "c"));
        assertEquals(Boolean.FALSE, QlzgReportSnapshot.boolOf(node, "d"));
        assertEquals(Boolean.TRUE, QlzgReportSnapshot.boolOf(node, "e"));
        assertEquals(Boolean.FALSE, QlzgReportSnapshot.boolOf(node, "f"));
        assertNull(QlzgReportSnapshot.boolOf(node, "g"));
        assertNull(QlzgReportSnapshot.boolOf(node, "不存在的键"));
    }

    // ==================== 稳定键：配对不能把两格折成一格 ====================

    @Test
    @DisplayName("🔴 同一个 fieldKey 出现两次时各占一个键——按 fieldKey 配对会把两格折成一格，而 diff 少一项是不报错的")
    void repeatedFieldKeyOccupiesTwoKeys() {
        QlzgReportSnapshot snapshot = QlzgReportSnapshot.parse("["
                + "{\"id\":1,\"fieldKey\":\"评估结论\",\"valueStr\":\"甲\"},"
                + "{\"id\":2,\"fieldKey\":\"评估结论\",\"valueStr\":\"乙\"}"
                + "]");

        Map<String, JsonNode> index = snapshot.fieldsByStableKey();
        assertEquals(2, index.size());
        assertEquals("id:1", index.keySet().iterator().next(), "键序 = 文档顺序");
        assertEquals("甲", QlzgReportSnapshot.text(index.get("id:1"), "valueStr"));
        assertEquals("乙", QlzgReportSnapshot.text(index.get("id:2"), "valueStr"));
    }

    @Test
    @DisplayName("id 缺失时回落到 sectionId|fieldKey|出现次序，重复的 fieldKey 仍然各占一个键")
    void fallbackKeyKeepsRepeatedFieldKeyApart() {
        QlzgReportSnapshot snapshot = QlzgReportSnapshot.parse("["
                + "{\"sectionId\":5,\"fieldKey\":\"评估结论\",\"valueStr\":\"甲\"},"
                + "{\"sectionId\":5,\"fieldKey\":\"评估结论\",\"valueStr\":\"乙\"}"
                + "]");

        Map<String, JsonNode> index = snapshot.fieldsByStableKey();
        assertEquals(2, index.size());
        assertTrue(index.containsKey("fb:5|评估结论|null#1"));
        assertTrue(index.containsKey("fb:5|评估结论|null#2"));
    }

    @Test
    @DisplayName("🔴 同一个键出现两次时保留【第一个】——覆盖会顶掉先出现在文档里的那一条")
    void duplicateStableKeyKeepsTheFirstOne() {
        QlzgReportSnapshot snapshot = QlzgReportSnapshot.parse("["
                + "{\"id\":7,\"valueStr\":\"先出现的\"},"
                + "{\"id\":7,\"valueStr\":\"后出现的\"}"
                + "]");

        assertEquals(2, snapshot.getFields().size(), "清单本身不去重：它是档案的原样");
        Map<String, JsonNode> index = snapshot.fieldsByStableKey();
        assertEquals(1, index.size());
        assertEquals("先出现的", QlzgReportSnapshot.text(index.get("id:7"), "valueStr"));
    }

    @Test
    @DisplayName("sections 为 null 时索引也给 null，不给空 Map——同一条「认不出来 ≠ 空的」纪律")
    void sectionIndexIsNullWhenSectionsWereNeverFrozen() {
        assertNull(QlzgReportSnapshot.parse(SHAPE_1).sectionsByStableKey());
        assertNotNull(QlzgReportSnapshot.parse(SHAPE_2).sectionsByStableKey());
    }

}
