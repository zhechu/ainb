package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.template.QlzgFieldMapping;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 渲染模型的组装 —— §9.3 步骤 ⑦ 里「占位符清单 → poi-tl 模型」那一步
 *
 * <h3>🔴 本文件钉的核心是那两个<b>看得见的标记</b></h3>
 * poi-tl 的默认 {@code ValidErrorHandler} 是 {@code ClearHandler}：
 * 模型里少一个键，它就<b>静默清空</b>那个占位符，纸上留白。
 * 而「留白不是残留」—— 出稿期闸 B 的 {@code residuals()} 扫的是
 * 「渲染产物里还剩几个 {@code {{}}」，一个被清空的占位符<b>扫不到</b>。
 * 于是「省掉键」这个写法会让一份缺了半个正文的报告顺利导出，全程无报错。
 * {@code 【缺值】} / {@code 【未映射】} 就是为了把这件事从<b>不可见</b>变成<b>可见</b>，
 * 而它们只有在测试里被钉住才不会在下一次重构中被「优化」成 {@code null}。
 *
 * <h3>🔴 区块与表格<b>刻意相反</b>：拿不到数据时不塞</h3>
 * 标量塞标记，区块 / 表格不塞 —— 因为一个区块体被清掉是「这一节不出现」，
 * 那在纸上是<b>能看出来</b>的（少了一整段），而一格里留白看不出来。
 * 但两边都必须往 {@code missing} 里记一条，理由见 {@code putBlock} 的注释。
 *
 * @author 走进新时代
 */
class QlzgReportRenderModelTest {

    // ==================== 标量：两个看得见的标记 ====================

    @Test
    @DisplayName("🔴 没映射、也没有同名字段行 → 塞【未映射】并记一条 missing，【不是】省掉键")
    void unmappedPlaceholderGetsAVisibleMark() {
        QlzgReportRenderModel.Result result = build(
                List.of(text("org_thing")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

        assertEquals(QlzgReportRenderModel.MARK_UNMAPPED + "org_thing",
                result.model().get("org_thing"),
                "省掉键的话 ClearHandler 会把它清空，纸上留白，而出稿期闸 B 扫不到留白 —— "
                        + "一份缺了半截的报告能顺利导出");
        assertEquals(List.of("org_thing"), result.missing());
    }

    @Test
    @DisplayName("映射表为空、但有一个【同名】字段行 → 按占位符名自己取到值（老模板从没跑过解析时的情形）")
    void sameNameFallbackWhenMappingIsEmpty() {
        QlzgReportRenderModel.Result result = build(
                List.of(text("building_area")), QlzgFieldMapping.empty(),
                Map.of("building_area", num("building_area", "AREA", "128.6", null)),
                Map.of(), Map.of(), Map.of(), Map.of());

        assertEquals("128.60", result.model().get("building_area"));
        assertTrue(result.missing().isEmpty());
    }

    @Test
    @DisplayName("映射上了、但报告里没有那一行字段 → 塞【缺值】+ field_key，missing 记的是 field_key 而不是占位符名")
    void mappedButNoFieldRowGetsMissingMark() {
        QlzgFieldMapping mapping = QlzgFieldMapping.empty()
                .put(QlzgFieldMapping.of("{{建筑面积}}", "", "building_area",
                        QlzgMappingBoundByEnum.AUTO_LABEL, true));
        QlzgReportRenderModel.Result result = build(
                List.of(text("建筑面积")), mapping, Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

        assertEquals(QlzgReportRenderModel.MARK_MISSING + "building_area",
                result.model().get("建筑面积"),
                "纸上要印的是【缺值】building_area：占位符名（建筑面积）对不上库里的键，"
                        + "评估师照它去找字段行会找不到");
        assertEquals(List.of("building_area"), result.missing());
    }

    @Test
    @DisplayName("字段行在、值是空 → 同样塞【缺值】，不回退到别的那一态")
    void emptyValueGetsMissingMark() {
        QlzgReportFieldDO blank = new QlzgReportFieldDO();
        blank.setFieldKey("structure");
        blank.setFieldKind("TEXT");
        blank.setValueStr("   ");
        blank.setValueNum(new BigDecimal("128.60"));

        QlzgReportRenderModel.Result result = build(
                List.of(text("structure")), QlzgFieldMapping.empty(),
                Map.of("structure", blank), Map.of(), Map.of(), Map.of(), Map.of());

        assertEquals(QlzgReportRenderModel.MARK_MISSING + "structure", result.model().get("structure"),
                "🔴 不许因为 value_num 有值就取它：那一格是 TEXT，"
                        + "回退会把「两态并存」这个缺陷在渲染里悄悄修好");
        assertEquals(List.of("structure"), result.missing());
    }

    @Test
    @DisplayName("🔴 报告级标量【先】查且【不】过映射 —— 否则平台自己生成的公共模板会渲成满纸【未映射】org_name")
    void reportScalarsBypassMapping() {
        QlzgReportRenderModel.Result result = build(
                List.of(text("org_name"), text("report_no"), text("report_title")),
                QlzgFieldMapping.empty(), Map.of(), Map.of(),
                Map.of("org_name", "某某资产评估有限公司", "report_no", "QLZG-2026-0001",
                        "report_title", "住宅抵押价值评估技术报告"),
                Map.of(), Map.of());

        assertEquals("某某资产评估有限公司", result.model().get("org_name"));
        assertEquals("QLZG-2026-0001", result.model().get("report_no"));
        assertEquals("住宅抵押价值评估技术报告", result.model().get("report_title"));
        assertTrue(result.missing().isEmpty(),
                "§11.17.1 把「页眉页脚内容来源」划给平台，这三个键不在 field_mapping 里、"
                        + "也不在 qlzg_report_field 里（param_schema 42 项与 section_schema 70 项里一个都没有）");
    }

    @Test
    @DisplayName("标量的值是 null 时渲成空串，不算缺值 —— 机构名取不到（TenantApi 返回 null）不该让整份报告挂一条发现项")
    void nullScalarRendersEmptyAndIsNotMissing() {
        Map<String, String> scalars = new LinkedHashMap<>();
        scalars.put("org_name", null);
        QlzgReportRenderModel.Result result = build(
                List.of(text("org_name")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), scalars, Map.of(), Map.of());

        assertEquals("", result.model().get("org_name"));
        assertTrue(result.missing().isEmpty());
    }

    // ==================== 区块与表格：刻意相反 ====================

    @Test
    @DisplayName("🔴 区块拿不到数据时【不塞】（让 poi-tl 清掉整个区块体），但 missing 里必须有一条")
    void blockWithoutDataIsNotPutButIsMissing() {
        QlzgReportRenderModel.Result result = build(
                List.of(blockStart("sections")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

        assertFalse(result.model().containsKey("sections"),
                "塞一个空 List 的话纸上同样是区块体不出现，而 missing 会少一条 —— "
                        + "「模板声明了章节循环、而成文引擎没能组装出章节」是必须被看见的缺陷");
        assertEquals(List.of("sections"), result.missing());
    }

    @Test
    @DisplayName("区块有数据时原样塞进去（项键由区块体里的占位符自己取）")
    void blockWithDataIsPut() {
        List<Map<String, Object>> sections = new ArrayList<>();
        sections.add(Map.of("section_title", "一、绪言", "section_body", "受委托……"));

        QlzgReportRenderModel.Result result = build(
                List.of(blockStart("sections")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(), Map.of("sections", sections), Map.of());

        assertEquals(sections, result.model().get("sections"));
        assertTrue(result.missing().isEmpty());
    }

    @Test
    @DisplayName("🔴 区块收尾（{{/x}}）不是模型键：poi-tl 靠它与起始标记配对，塞进模型里没用")
    void blockCloseIsNotAModelKey() {
        QlzgReportRenderModel.Result result = build(
                List.of(blockStart("sections"), blockClose("sections")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(),
                Map.of("sections", List.of(Map.of("section_title", "一、绪言"))), Map.of());

        assertEquals(1, result.model().size(), "两个占位符只该产出一个模型键");
        assertTrue(result.model().containsKey("sections"));
        assertTrue(result.missing().isEmpty(), "收尾标记不算缺一条区块数据");
    }

    @Test
    @DisplayName("表格拿不到数据时不塞、记 missing；有数据时塞一张含表头的表")
    void tableFollowsTheSameRuleAsBlock() {
        QlzgReportRenderModel.Result empty = build(
                List.of(table("case_table")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        assertFalse(empty.model().containsKey("case_table"),
                "🔴 不塞一张只含表头的空表：空表在纸上是一个【看起来正常】的表格框，"
                        + "评估师会认为「这份报告没有可比案例」，而真相可能是「案例终选还没做」");
        assertEquals(List.of("case_table"), empty.missing());

        String[][] rows = {{"编号", "坐落", "修正后单价"}, {"1", "某某路 1 号", "12000.00"}};
        QlzgReportRenderModel.Result filled = build(
                List.of(table("case_table")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of("case_table", rows));
        assertTrue(filled.model().containsKey("case_table"));
        assertTrue(filled.missing().isEmpty());
    }

    @Test
    @DisplayName("🔴 图片占位符整个跳过：不给数据、不记 missing、不在模型里留一个值为 null 的键")
    void imagePlaceholderIsSkippedEntirely() {
        QlzgReportRenderModel.Result result = build(
                List.of(image("seal_image")), QlzgFieldMapping.empty(),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

        assertFalse(result.model().containsKey("seal_image"),
                "塞 null 与不塞在 ClearHandler 下结果相同，但塞了就会在模型里留下"
                        + "「平台给了这个键、值是 null」的痕迹，读模型的人会以为那是 BUG");
        assertTrue(result.missing().isEmpty(),
                "公章位在 I30 之前一律预留（D15⑥），它不是一条缺值发现项 —— "
                        + "那一处由 compose 的 reserved 清单单独说");
    }

    // ==================== 两个索引 ====================

    @Test
    @DisplayName("🔴 indexByFieldKey 同键取 sort 最小的那一行 —— 不用「后写的赢」，那会让取值取决于查询的返回顺序")
    void indexByFieldKeyPicksTheSmallestSort() {
        QlzgReportFieldDO later = num("building_area", "AREA", "999.00", 30);
        QlzgReportFieldDO earlier = num("building_area", "AREA", "128.60", 10);
        Map<String, QlzgReportFieldDO> indexed =
                QlzgReportRenderModel.indexByFieldKey(List.of(later, earlier));

        assertEquals("128.60", indexed.get("building_area").getValueNum().toPlainString(),
                "同键多行是合法状态（一个字段可以在两节里各出现一次），"
                        + "而 poi-tl 的一个键只能有一个值 —— 选 sort 最小的是「文档里靠前的那一处」");
    }

    @Test
    @DisplayName("sort 为 null 的行排在最后（它不该抢走一个有明确位置的行的值）")
    void nullSortLoses() {
        QlzgReportFieldDO noSort = num("building_area", "AREA", "999.00", null);
        QlzgReportFieldDO withSort = num("building_area", "AREA", "128.60", 10);
        Map<String, QlzgReportFieldDO> indexed =
                QlzgReportRenderModel.indexByFieldKey(List.of(noSort, withSort));
        assertEquals("128.60", indexed.get("building_area").getValueNum().toPlainString());
    }

    @Test
    @DisplayName("两个索引都跳过空键，且 null 入参给空 Map 而不是 NPE")
    void indexesTolerateNulls() {
        assertTrue(QlzgReportRenderModel.indexByFieldKey(null).isEmpty());
        assertTrue(QlzgReportRenderModel.indexParamByKey(null).isEmpty());

        QlzgReportFieldDO noKey = new QlzgReportFieldDO();
        noKey.setFieldKey("  ");
        assertTrue(QlzgReportRenderModel.indexByFieldKey(List.of(noKey)).isEmpty());

        QlzgParamSchemaItem first = item("capitalization_rate", 2);
        QlzgParamSchemaItem second = item("capitalization_rate", 4);
        Map<String, QlzgParamSchemaItem> indexed =
                QlzgReportRenderModel.indexParamByKey(List.of(first, second));
        assertEquals(Integer.valueOf(2), indexed.get("capitalization_rate").getScale(),
                "同键取第一项：品类字典里一个键出现两次是配置错误，取第一项至少是可复现的");
    }

    // ==================== 夹具 ====================

    private static QlzgReportRenderModel.Result build(List<QlzgPlaceholder> placeholders,
                                                      QlzgFieldMapping mapping,
                                                      Map<String, QlzgReportFieldDO> fieldsByKey,
                                                      Map<String, QlzgParamSchemaItem> paramByKey,
                                                      Map<String, String> reportScalars,
                                                      Map<String, List<Map<String, Object>>> blocks,
                                                      Map<String, String[][]> tables) {
        return QlzgReportRenderModel.build(placeholders, mapping, fieldsByKey, paramByKey,
                reportScalars, blocks, tables);
    }

    private static QlzgPlaceholder placeholder(String sign, String name) {
        return new QlzgPlaceholder("{{" + sign + name + "}}", sign, name, "document.xml",
                true, List.of(), null);
    }

    private static QlzgPlaceholder text(String name) {
        return placeholder("", name);
    }

    private static QlzgPlaceholder table(String name) {
        return placeholder("#", name);
    }

    private static QlzgPlaceholder blockStart(String name) {
        return placeholder("?", name);
    }

    private static QlzgPlaceholder blockClose(String name) {
        return placeholder("/", name);
    }

    private static QlzgPlaceholder image(String name) {
        return placeholder("@", name);
    }

    private static QlzgReportFieldDO num(String fieldKey, String kind, String value, Integer sort) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setFieldKey(fieldKey);
        field.setFieldKind(kind);
        field.setValueNum(value == null ? null : new BigDecimal(value));
        field.setSort(sort);
        return field;
    }

    private static QlzgParamSchemaItem item(String key, Integer scale) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setScale(scale);
        return item;
    }

}
