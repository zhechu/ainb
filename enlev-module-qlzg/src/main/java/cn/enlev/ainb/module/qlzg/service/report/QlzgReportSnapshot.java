package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code qlzg_report_version.snapshot_json} 的<b>读侧</b>视图
 *
 * <h3>🔴 它认两种形状，而「认不出来」必须与「认出来是空的」分开</h3>
 * <ul>
 * <li><b>形状 1</b>（I6-b 之前）：根是一个<b>裸数组</b>，只有字段行；</li>
 * <li><b>形状 2</b>（I6-b 起）：根是一个对象
 *     {@code {"shape":2,"templateVersionId":N,"fields":[…],"sections":[…]}}。</li>
 * </ul>
 * {@link #getSections()} 返回 {@code null} 表示「这一版<b>压根没冻</b>章节」，
 * 返回<b>空清单</b>表示「冻了、而这一版真的一个章节都没有」。
 * 🔴 这两者必须可区分：把 {@code null} 折成空清单的话，
 * 一份 I6-b 之前定稿的报告与一份真的没有章节的报告会给出同一个「章节没有变化」，
 * 而那是一句假话 —— 假绿比红标更坏，复核人看完会签字。
 *
 * <h3>🔴 刻意<b>不</b>把快照绑成强类型 DO</h3>
 * 快照是要撑 30 年的档案，列会随迭代增加（I7 加 PDF、I9 加 AI 段落、I30 加链哈希）。
 * 用 {@link JsonNode} 逐键读：多出来的键忽略、缺的键当 {@code null}，
 * 这才是能撑 30 年的读法。绑成 DO 的话，哪天 DO 上少声明了一个字段，
 * 读旧快照就会<b>静默</b>丢掉那一列的数据，而 diff 会把它报成「这一项没有变化」
 *
 * <h3>🔴 解析不出来时 {@link #isParsable()} 为 false，<b>不</b>抛异常</h3>
 * 一份读不出来的快照意味着那一版档案已经坏了 —— 这是一个<b>事实</b>，
 * 要显示给复核人看（「第 2 版的快照读不出来，无法比对」），
 * 不是要让整个 diff 端点 500。抛出去的话他连「哪一版坏了」都看不到
 *
 * @author 走进新时代
 */
public final class QlzgReportSnapshot {

    /** 形状 2 的标记值。形状 1 没有这个键，所以「键在不在」本身就是判据 */
    public static final int SHAPE_WITH_SECTIONS = 2;

    private static final QlzgReportSnapshot UNPARSABLE =
            new QlzgReportSnapshot(false, Collections.emptyList(), null, null);

    private final boolean parsable;
    private final List<JsonNode> fields;
    /** {@code null} = 这一版没冻章节，见类注释 */
    private final List<JsonNode> sections;
    private final Long templateVersionId;

    private QlzgReportSnapshot(boolean parsable, List<JsonNode> fields,
                               List<JsonNode> sections, Long templateVersionId) {
        this.parsable = parsable;
        this.fields = fields;
        this.sections = sections;
        this.templateVersionId = templateVersionId;
    }

    /**
     * 解析一份快照
     *
     * @param json {@code snapshot_json} 原文；{@code null} 或空白一律当成「读不出来」
     */
    public static QlzgReportSnapshot parse(String json) {
        if (json == null || json.isBlank()) {
            return UNPARSABLE;
        }
        JsonNode root;
        try {
            root = JsonUtils.parseTree(json);
        } catch (RuntimeException e) {
            // 🔴 吞掉：一份坏快照不该让整个端点 500，理由见类注释
            return UNPARSABLE;
        }
        if (root == null) {
            return UNPARSABLE;
        }
        // 形状 1：根是裸数组
        if (root.isArray()) {
            return new QlzgReportSnapshot(true, itemsOf(root), null, null);
        }
        if (!root.isObject()) {
            return UNPARSABLE;
        }
        JsonNode fieldNode = root.get("fields");
        JsonNode sectionNode = root.get("sections");
        return new QlzgReportSnapshot(true,
                fieldNode == null || !fieldNode.isArray() ? Collections.emptyList() : itemsOf(fieldNode),
                // 🔴 键不存在（形状 1 的对象化残留、或更早的版本）→ null；
                //    键存在但是空数组 → 空清单。这两者在界面上是两句话
                sectionNode == null || !sectionNode.isArray() ? null : itemsOf(sectionNode),
                longOf(root, "templateVersionId"));
    }

    private static List<JsonNode> itemsOf(JsonNode array) {
        List<JsonNode> items = new ArrayList<>(array.size());
        array.forEach(items::add);
        return Collections.unmodifiableList(items);
    }

    public boolean isParsable() {
        return parsable;
    }

    public List<JsonNode> getFields() {
        return fields;
    }

    /** @return {@code null} 表示这一版没冻章节，见类注释 */
    public List<JsonNode> getSections() {
        return sections;
    }

    public boolean hasSections() {
        return sections != null;
    }

    public Long getTemplateVersionId() {
        return templateVersionId;
    }

    /**
     * 按稳定键索引字段行，键序 = 快照里的顺序（文档顺序）
     *
     * <p>🔴 键取 {@code id}，因为退回修订<b>不重建</b>字段行，它在两版之间是稳定的；
     * 而 {@code fieldKey} 在一份报告里可以出现<b>多次</b>
     * （技术报告与结果报告里都有「评估结论」，正文与表格里都有建筑面积），
     * 按它配对会把两格折成一格，而 diff 少一项是<b>不报错</b>的
     *
     * <p>⚠️ {@code id} 缺失时（一份被手改过的旧快照）回落到
     * {@code sectionId|fieldKey|#出现次序}。带上出现次序是为了让重复的 fieldKey
     * 仍然各占一个键 —— 回落键<b>宁可配不上</b>（报成新增 + 删除两条），
     * 也不能把两格折成一格
     */
    public Map<String, JsonNode> fieldsByStableKey() {
        return indexByStableKey(fields);
    }

    /** 按稳定键索引章节行，判据与 {@link #fieldsByStableKey()} 同一条 */
    public Map<String, JsonNode> sectionsByStableKey() {
        return sections == null ? null : indexByStableKey(sections);
    }

    private static Map<String, JsonNode> indexByStableKey(List<JsonNode> items) {
        Map<String, JsonNode> index = new LinkedHashMap<>(items.size() * 2);
        Map<String, Integer> seen = new HashMap<>();
        for (JsonNode item : items) {
            Long id = longOf(item, "id");
            String key;
            if (id != null) {
                key = "id:" + id;
            } else {
                String pair = longOf(item, "sectionId") + "|" + text(item, "fieldKey")
                        + "|" + text(item, "sectionCode");
                int nth = seen.merge(pair, 1, Integer::sum);
                key = "fb:" + pair + "#" + nth;
            }
            // 🔴 同一个键出现两次意味着快照本身坏了（唯一键不可能重复）。
            //    保留<b>第一个</b>并跳过后续的：覆盖的话「第二个」会顶掉「第一个」，
            //    而被顶掉的那一条恰恰是先出现在文档里的那一条
            index.putIfAbsent(key, item);
        }
        return index;
    }

    // ==================== 逐键读，缺键与 null 值一律给出 null ====================

    public static String text(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        return value == null || value.isNull() ? null : value.asText();
    }

    public static Long longOf(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        if (value == null || value.isNull()) {
            return null;
        }
        // 🔴 走 asText 再解析，不用 asLong：asLong 对 "128.60" 这类字串会给 0（它的默认值），
        //    而 0 是一个合法的编号，静默折成 0 就等于指向另一行
        if (value.isNumber()) {
            return value.asLong();
        }
        try {
            return Long.valueOf(value.asText().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Integer intOf(JsonNode node, String key) {
        Long value = longOf(node, key);
        return value == null ? null : value.intValue();
    }

    public static Boolean boolOf(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        // 🔴 MySQL 的 bit(1) 经 Jackson 可能落成 0/1，也可能落成 true/false
        String text = value.asText().trim();
        if ("true".equalsIgnoreCase(text) || "1".equals(text)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(text) || "0".equals(text)) {
            return Boolean.FALSE;
        }
        return null;
    }

}
