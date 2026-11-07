package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.FieldDiff;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.FieldKind;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.SectionDiff;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO.SectionKind;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static cn.enlev.ainb.module.qlzg.service.report.QlzgReportSnapshot.boolOf;
import static cn.enlev.ainb.module.qlzg.service.report.QlzgReportSnapshot.intOf;
import static cn.enlev.ainb.module.qlzg.service.report.QlzgReportSnapshot.longOf;
import static cn.enlev.ainb.module.qlzg.service.report.QlzgReportSnapshot.text;

/**
 * 两版 {@code snapshot_json} 之间的红标比对（§11.11.3）—— <b>纯函数</b>，不碰库、不碰 Spring
 *
 * <h3>🔴 它<b>只填 diff 那几列</b>，报告编号与版本号由调用方填</h3>
 * 本类不知道「第几版」，于是它给出的每一句理由都只说「上一版 / 本版」——
 * 而那两个词在 {@code QlzgReportVersionDiffRespVO#fromVersionNo} / {@code toVersionNo}
 * 旁边是有确切所指<b>不</b>歧义的。把版本号塞进纯函数只会让它的入参翻倍、
 * 且让单元测试必须先造两个 DO
 *
 * <h3>🔴 输出顺序 = <b>新版</b>的文档顺序，「上一版有、本版没了」的排在最后</h3>
 * 复核人手上新版那份 Word，红标就按他翻页的顺序给。
 * 删掉的一格在新版里<b>没有位置可站</b>（它不在新版的文档里），
 * 所以单独缀在末尾 —— 它也不该插在中间某个位置，
 * 那会让人以为「新版这里有一格是空的」，而真相是「这一格整个没有了」
 *
 * <h3>🔴 「比不了」与「比了没有变化」是两件事，各自有一句会被印出来的理由</h3>
 * 见 {@code QlzgReportVersionDiffRespVO} 的类注释。本类<b>从不</b>在快照读不出来时
 * 返回一份空的 diff 清单了事 —— 空清单在界面上读起来是「本版没有变更」，
 * 而复核人看完会签字，签的是一份没有比对过的东西
 *
 * @author 走进新时代
 */
public final class QlzgReportVersionDiff {

    /**
     * 四个值状态，顺序 = 显示时的回落顺序
     *
     * <p>🔴 {@code valueJson} 排最后：它是复合值（{@code QlzgReportFieldDO} 的第四态），
     * 一份报告里绝大多数格子用的是前三态之一。回落链存在的理由是
     * 「前三态在两版之间一模一样、只有复合值变了」—— 那种格子如果只显示主态，
     * 红标上就是<b>两个相同的值</b>，而它确实变了
     */
    private static final String[] VALUE_STATES = {"valueStr", "valueNum", "valueDate", "valueJson"};

    private QlzgReportVersionDiff() {
    }

    /**
     * 比对两版快照
     *
     * @param from 上一版快照，🔴 <b>不可为 {@code null}</b> ——
     *             第 1 版由调用方短路（{@code firstVersion = true}、两个清单都给空），
     *             不走本方法：把「没有上一版」当成「上一版是空的」会报出几百条 ADDED，
     *             而那份清单没有一条是复核人要看的
     * @param to   本版快照
     */
    public static QlzgReportVersionDiffRespVO diff(QlzgReportSnapshot from, QlzgReportSnapshot to) {
        QlzgReportVersionDiffRespVO vo = new QlzgReportVersionDiffRespVO();

        boolean fieldComparable = from.isParsable() && to.isParsable();
        vo.setFieldComparable(fieldComparable);
        vo.setFieldNotComparableReason(fieldComparable ? null : unreadableReason(from, to));

        // 🔴 章节那一边多一个条件：形状 1 的快照压根没冻章节（hasSections() 为 false）。
        //    它与「读不出来」在界面上是两句话，所以理由也分开算
        boolean sectionComparable = fieldComparable && from.hasSections() && to.hasSections();
        vo.setSectionComparable(sectionComparable);
        vo.setSectionNotComparableReason(sectionComparable
                ? null : sectionNotComparableReason(from, to, fieldComparable));

        vo.setFromTemplateVersionId(from.getTemplateVersionId());
        vo.setToTemplateVersionId(to.getTemplateVersionId());
        vo.setTemplateVersionChanged(templateVersionChanged(from, to));

        List<FieldDiff> fieldDiff = fieldComparable ? diffFields(from, to) : Collections.emptyList();
        List<SectionDiff> sectionDiff = sectionComparable
                ? diffSections(from, to) : Collections.emptyList();
        vo.setFieldDiff(fieldDiff);
        vo.setSectionDiff(sectionDiff);
        vo.setChangedFieldCount(fieldDiff.size());
        vo.setChangedSectionCount(sectionDiff.size());
        int paragraphs = 0;
        for (FieldDiff row : fieldDiff) {
            if (row.getChangeKinds().contains(FieldKind.PARAGRAPH)) {
                paragraphs++;
            }
        }
        vo.setChangedParagraphCount(paragraphs);
        return vo;
    }

    // ==================== 理由（这三句都会被印给复核人，措辞就是产品的一部分） ====================

    private static String unreadableReason(QlzgReportSnapshot from, QlzgReportSnapshot to) {
        if (!from.isParsable() && !to.isParsable()) {
            return "两版的快照都读不出来（内容不是合法 JSON），无法比对——"
                    + "这通常意味着档案已经被改坏，请联系管理员按编号核对这两版的原文";
        }
        return (!to.isParsable() ? "本版" : "上一版") + "的快照读不出来（内容不是合法 JSON），无法比对";
    }

    private static String sectionNotComparableReason(QlzgReportSnapshot from, QlzgReportSnapshot to,
                                                     boolean fieldComparable) {
        if (!fieldComparable) {
            return unreadableReason(from, to);
        }
        if (!from.hasSections() && !to.hasSections()) {
            return "两版的快照里都没有冻章节（它们都定稿于段落比对上线之前），所以段落无法比对";
        }
        // 🔴 说清「不是没有变化，是没法比」：这一句是整个 VO 存在的理由
        return (!to.hasSections() ? "本版" : "上一版")
                + "的快照里没有冻章节（它定稿于段落比对上线之前），所以段落无法比对";
    }

    /**
     * @return {@code null} 表示「不知道」（任一侧的快照里没冻模板版本编号），
     *         🔴 不是 {@code false} —— 版式换了会让<b>每一段</b>正文都可能变，
     *         而把「不知道」报成「没变」正是这条红标最坏的一种失效
     */
    private static Boolean templateVersionChanged(QlzgReportSnapshot from, QlzgReportSnapshot to) {
        Long fromId = from.getTemplateVersionId();
        Long toId = to.getTemplateVersionId();
        if (fromId == null || toId == null) {
            return null;
        }
        return !Objects.equals(fromId, toId);
    }

    // ==================== 字段级 ====================

    private static List<FieldDiff> diffFields(QlzgReportSnapshot from, QlzgReportSnapshot to) {
        Map<String, JsonNode> oldIndex = from.fieldsByStableKey();
        Map<String, JsonNode> newIndex = to.fieldsByStableKey();
        Map<Long, String> sectionTitles = sectionTitles(from, to);
        List<FieldDiff> rows = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : newIndex.entrySet()) {
            JsonNode oldNode = oldIndex.get(entry.getKey());
            if (oldNode == null) {
                rows.add(addedField(entry.getValue(), sectionTitles));
                continue;
            }
            FieldDiff row = changedField(oldNode, entry.getValue(), sectionTitles);
            if (row != null) {
                rows.add(row);
            }
        }
        for (Map.Entry<String, JsonNode> entry : oldIndex.entrySet()) {
            if (!newIndex.containsKey(entry.getKey())) {
                rows.add(removedField(entry.getValue(), sectionTitles));
            }
        }
        return rows;
    }

    private static FieldDiff addedField(JsonNode newNode, Map<Long, String> sectionTitles) {
        FieldDiff row = baseFieldRow(null, newNode, sectionTitles);
        row.setChangeKinds(List.of(FieldKind.ADDED));
        row.setNewValue(displayValue(newNode));
        fillSourceAndMark(row, null, newNode);
        return row;
    }

    private static FieldDiff removedField(JsonNode oldNode, Map<Long, String> sectionTitles) {
        FieldDiff row = baseFieldRow(oldNode, null, sectionTitles);
        row.setChangeKinds(List.of(FieldKind.REMOVED));
        row.setOldValue(displayValue(oldNode));
        fillSourceAndMark(row, oldNode, null);
        return row;
    }

    /** @return {@code null} 表示这一格在两版之间一个字都没变，不进清单 */
    private static FieldDiff changedField(JsonNode oldNode, JsonNode newNode,
                                          Map<Long, String> sectionTitles) {
        List<String> kinds = new ArrayList<>(3);
        boolean isText = isTextKind(newNode);
        boolean valueChanged = valueChanged(oldNode, newNode);
        if (valueChanged) {
            // 🔴 TEXT 类发 PARAGRAPH 而不是 VALUE：一节的散文就住在 TEXT 类字段的 valueStr 上
            //    （qlzg_report_section 没有正文列），复核人要的是「这一处是文字变了」这个分类
            kinds.add(isText ? FieldKind.PARAGRAPH : FieldKind.VALUE);
        }
        if (sourceChanged(oldNode, newNode, valueChanged)) {
            kinds.add(FieldKind.SOURCE);
        }
        if (!Objects.equals(boolOf(oldNode, "isMarked"), boolOf(newNode, "isMarked"))
                || !Objects.equals(boolOf(oldNode, "isConfirmed"), boolOf(newNode, "isConfirmed"))) {
            kinds.add(FieldKind.MARK);
        }
        if (kinds.isEmpty()) {
            return null;
        }
        FieldDiff row = baseFieldRow(oldNode, newNode, sectionTitles);
        row.setChangeKinds(kinds);
        String[] pair = displayPair(oldNode, newNode);
        row.setOldValue(pair[0]);
        row.setNewValue(pair[1]);
        fillSourceAndMark(row, oldNode, newNode);
        return row;
    }

    /**
     * 来源变没变 —— 🔴 {@code provenanceId} 只在<b>值没变</b>的那一侧算数
     *
     * <p>{@code QlzgReportFieldServiceImpl#manualProvenanceId} 的规矩是「值变了就写一行新的溯源」
     * （值没变才沿用上一行的编号），所以<b>改一次值必然换一次 {@code provenanceId}</b>。
     * 无条件比它的话 SOURCE 会与 VALUE / PARAGRAPH <b>永远同时出现</b>：
     * 实测一份改了 6 格的报告，6 条红标里有 5 条带着 SOURCE，
     * 而那 5 条的 {@code sourceType} 与 {@code sourceRefId} 一个字都没动。
     *
     * <p>🔴 那是<b>假红</b>，与假绿同一种坏，只是方向相反：SOURCE 存在的理由是
     * 「值没变、来源从 CALC 变成 MANUAL —— 有人手改了一个本该由测算给出的数」，
     * 而一个在每一行上都亮的标记等于没有标记。复核人是照着红标分配注意力的
     * （40 页逐字读要 40 分钟，看红标只要 3 分钟，§11.11.3），
     * 教他忽略其中一个 kind，代价是连真的那一条一起忽略。
     *
     * <p>🔴 值没变而 {@code provenanceId} 变了<b>仍然是</b> SOURCE，而且正是最该报的那一种：
     * 那是 {@code /field/attach-material} 换了依据、或重新录入换了一行溯源 ——
     * 纸上印的字一模一样，背后的出处换了
     */
    private static boolean sourceChanged(JsonNode oldNode, JsonNode newNode, boolean valueChanged) {
        return !Objects.equals(text(oldNode, "sourceType"), text(newNode, "sourceType"))
                || !Objects.equals(longOf(oldNode, "sourceRefId"), longOf(newNode, "sourceRefId"))
                || (!valueChanged
                        && !Objects.equals(longOf(oldNode, "provenanceId"), longOf(newNode, "provenanceId")));
    }

    private static FieldDiff baseFieldRow(JsonNode oldNode, JsonNode newNode,
                                          Map<Long, String> sectionTitles) {
        JsonNode node = newNode != null ? newNode : oldNode;
        FieldDiff row = new FieldDiff();
        row.setFieldId(longOf(node, "id"));
        row.setFieldKey(text(node, "fieldKey"));
        row.setFieldKind(text(node, "fieldKind"));
        row.setPlaceholder(text(node, "placeholder"));
        Long sectionId = longOf(node, "sectionId");
        row.setSectionTitle(sectionId == null ? null : sectionTitles.get(sectionId));
        return row;
    }

    private static void fillSourceAndMark(FieldDiff row, JsonNode oldNode, JsonNode newNode) {
        row.setOldSourceType(text(oldNode, "sourceType"));
        row.setNewSourceType(text(newNode, "sourceType"));
        row.setOldSourceRefId(longOf(oldNode, "sourceRefId"));
        row.setNewSourceRefId(longOf(newNode, "sourceRefId"));
        row.setOldProvenanceId(longOf(oldNode, "provenanceId"));
        row.setNewProvenanceId(longOf(newNode, "provenanceId"));
        row.setOldMarked(boolOf(oldNode, "isMarked"));
        row.setNewMarked(boolOf(newNode, "isMarked"));
        row.setOldConfirmed(boolOf(oldNode, "isConfirmed"));
        row.setNewConfirmed(boolOf(newNode, "isConfirmed"));
    }

    /** 四个值状态里<b>任意一个</b>变了都算值变了 */
    private static boolean valueChanged(JsonNode oldNode, JsonNode newNode) {
        for (String state : VALUE_STATES) {
            if (!Objects.equals(rawOf(oldNode, state), rawOf(newNode, state))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 这一格「印在纸上」的那个值状态，旧新各一份
     *
     * <p>🔴 先取按 {@code fieldKind} 认的主态；主态在两版之间<b>相同</b>时，
     * 顺着 {@link #VALUE_STATES} 找第一个变了的态拿它去显示 ——
     * 不这么做的话「只有复合值变了」的那一格会显示成两个一模一样的值，
     * 而红标上一对相同的值读起来像是这条红标自己坏了
     */
    private static String[] displayPair(JsonNode oldNode, JsonNode newNode) {
        String primary = primaryStateOf(text(newNode, "fieldKind"));
        if (!Objects.equals(rawOf(oldNode, primary), rawOf(newNode, primary))) {
            return new String[]{rawOf(oldNode, primary), rawOf(newNode, primary)};
        }
        for (String state : VALUE_STATES) {
            if (!state.equals(primary)
                    && !Objects.equals(rawOf(oldNode, state), rawOf(newNode, state))) {
                return new String[]{rawOf(oldNode, state), rawOf(newNode, state)};
            }
        }
        return new String[]{rawOf(oldNode, primary), rawOf(newNode, primary)};
    }

    /** 新增 / 删除只有一侧，直接取那一侧的主态 */
    private static String displayValue(JsonNode node) {
        return rawOf(node, primaryStateOf(text(node, "fieldKind")));
    }

    /**
     * 按 {@code fieldKind} 认「印在纸上的是哪一个值状态」
     *
     * <p>🔴 认不出来时回落到 {@code valueStr}，<b>不</b>回落到 {@code valueNum}：
     * 快照里的 {@code fieldKind} 是当年冻下来的字串，将来加了第七档而本方法还没跟上时，
     * 回落要落在<b>人能读</b>的那一态上 —— 回落到 {@code valueNum} 会得到一个 {@code null}，
     * 于是那一格的红标显示成「值从空变成空」
     */
    private static String primaryStateOf(String fieldKind) {
        QlzgReportFieldKindEnum kind = QlzgReportFieldKindEnum.of(fieldKind);
        if (kind == null || kind == QlzgReportFieldKindEnum.TEXT) {
            return "valueStr";
        }
        return kind == QlzgReportFieldKindEnum.DATE ? "valueDate" : "valueNum";
    }

    private static boolean isTextKind(JsonNode node) {
        return QlzgReportFieldKindEnum.of(text(node, "fieldKind")) == QlzgReportFieldKindEnum.TEXT;
    }

    /**
     * 章节标题索引：新版优先、回落旧版
     *
     * <p>🔴 两版都没冻章节时返回空 Map，于是 {@code sectionTitle} 为 {@code null} ——
     * 前端回落到显示 {@code fieldKey}。这是形状 1 的已知代价，
     * 不值得为它把 {@code qlzg_report_section} 现查一遍：
     * 那张表是<b>活的</b>（标题可能后来被改过），而 diff 要的是<b>当年</b>的标题
     */
    private static Map<Long, String> sectionTitles(QlzgReportSnapshot from, QlzgReportSnapshot to) {
        Map<Long, String> titles = new HashMap<>();
        putSectionTitles(titles, to);
        putSectionTitles(titles, from);
        return titles;
    }

    private static void putSectionTitles(Map<Long, String> titles, QlzgReportSnapshot snapshot) {
        List<JsonNode> sections = snapshot.getSections();
        if (sections == null) {
            return;
        }
        for (JsonNode section : sections) {
            Long id = longOf(section, "id");
            String title = text(section, "sectionTitle");
            if (id != null && title != null) {
                titles.putIfAbsent(id, title);
            }
        }
    }

    // ==================== 章节级 ====================

    private static List<SectionDiff> diffSections(QlzgReportSnapshot from, QlzgReportSnapshot to) {
        Map<String, JsonNode> oldIndex = from.sectionsByStableKey();
        Map<String, JsonNode> newIndex = to.sectionsByStableKey();
        List<SectionDiff> rows = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : newIndex.entrySet()) {
            JsonNode oldNode = oldIndex.get(entry.getKey());
            SectionDiff row = oldNode == null
                    ? addedOrRemovedSection(null, entry.getValue(), SectionKind.ADDED)
                    : changedSection(oldNode, entry.getValue());
            if (row != null) {
                rows.add(row);
            }
        }
        for (Map.Entry<String, JsonNode> entry : oldIndex.entrySet()) {
            if (!newIndex.containsKey(entry.getKey())) {
                rows.add(addedOrRemovedSection(entry.getValue(), null, SectionKind.REMOVED));
            }
        }
        return rows;
    }

    private static SectionDiff addedOrRemovedSection(JsonNode oldNode, JsonNode newNode, String kind) {
        SectionDiff row = baseSectionRow(oldNode, newNode);
        row.setChangeKinds(List.of(kind));
        fillSectionSides(row, oldNode, newNode);
        return row;
    }

    /** @return {@code null} 表示这一节在两版之间没有变化 */
    private static SectionDiff changedSection(JsonNode oldNode, JsonNode newNode) {
        List<String> kinds = new ArrayList<>(3);
        if (!Objects.equals(text(oldNode, "sectionTitle"), text(newNode, "sectionTitle"))) {
            kinds.add(SectionKind.TITLE);
        }
        if (!Objects.equals(text(oldNode, "clauseRef"), text(newNode, "clauseRef"))) {
            // 🔴 它是 G-04 的输入：改了条款号等于换了一条法律依据，不是排版
            kinds.add(SectionKind.CLAUSE_REF);
        }
        if (!Objects.equals(text(oldNode, "contentMode"), text(newNode, "contentMode"))) {
            kinds.add(SectionKind.CONTENT_MODE);
        }
        if (!Objects.equals(intOf(oldNode, "sort"), intOf(newNode, "sort"))
                || !Objects.equals(intOf(oldNode, "level"), intOf(newNode, "level"))) {
            kinds.add(SectionKind.ORDER);
        }
        if (kinds.isEmpty()) {
            return null;
        }
        SectionDiff row = baseSectionRow(oldNode, newNode);
        row.setChangeKinds(kinds);
        fillSectionSides(row, oldNode, newNode);
        return row;
    }

    private static SectionDiff baseSectionRow(JsonNode oldNode, JsonNode newNode) {
        JsonNode node = newNode != null ? newNode : oldNode;
        SectionDiff row = new SectionDiff();
        row.setSectionId(longOf(node, "id"));
        row.setSectionCode(text(node, "sectionCode"));
        return row;
    }

    private static void fillSectionSides(SectionDiff row, JsonNode oldNode, JsonNode newNode) {
        row.setOldSectionTitle(text(oldNode, "sectionTitle"));
        row.setNewSectionTitle(text(newNode, "sectionTitle"));
        row.setOldClauseRef(text(oldNode, "clauseRef"));
        row.setNewClauseRef(text(newNode, "clauseRef"));
        row.setOldContentMode(text(oldNode, "contentMode"));
        row.setNewContentMode(text(newNode, "contentMode"));
        row.setOldSort(intOf(oldNode, "sort"));
        row.setNewSort(intOf(newNode, "sort"));
        row.setOldLevel(intOf(oldNode, "level"));
        row.setNewLevel(intOf(newNode, "level"));
    }

    // ==================== 取值 ====================

    /**
     * 一个字串形态的取值，<b>原样</b>给出
     *
     * <p>🔴 复合值（{@code valueJson}）走 {@code toString()} 而不是 {@code asText()}：
     * 后者对一个对象节点给的是<b>空串</b>，于是「复合值从 A 变成 B」在 diff 里
     * 会显示成「从空变成空」—— 两个空串相等，那一格就<b>不进清单</b>了，
     * 而少一条红标是不报错的
     *
     * <p>🔴 不再格式化一次：格式化要读品类的 {@code param_schema} 才知道单位与小数位，
     * 而那份 schema 是<b>活的</b> —— 三年后单位改了，同一份 diff 就会显示成另一个数，
     * 红标就不再是「当年看见的那一条」
     */
    private static String rawOf(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.isValueNode() ? value.asText() : value.toString();
    }

}
