package cn.enlev.ainb.module.qlzg.service.subject;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.SUBJECT_ATTR_INVALID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link QlzgSubjectAttrsProcessor} 的单元测试
 *
 * <h3>🔴 这个类是纯函数，所以本测试<b>不起 Spring、不连库</b></h3>
 * 这正是把它从 {@code QlzgSubjectServiceImpl} 里拆出来的全部理由：
 * 下面这些边界（0.3 这个下限、scale 的舍入、{@code 1e5} 这种字符串数字、
 * {@code {}} 这种「点开了地图但没选点」）每一个都对应一种<b>不报错但结果错</b>的线上表现，
 * 而要测它们就得拉一套 {@code BaseDbUnitTest} 的话，实际结果一定是「只测 happy path」。
 *
 * <h3>🔴 第 1 条用例是本类存在的理由</h3>
 * {@link #decimalLowerBoundIsInclusiveEvenForValuesThatAreNotExactInBinary()} 测的是
 * {@code new BigDecimal(double)} 与 {@code BigDecimal.valueOf(double)} 的差别。
 * 前者把 double 的二进制展开原样搬进来，{@code new BigDecimal(0.3)} 是
 * {@code 0.299999999999999988897769753748434595763683319091796875}，
 * 于是「得房率 0.3」被判成小于下限 0.3。
 * 这个 bug 的表现是「填了个明明在范围内的值却说不合法」，
 * 而且换个品类、换个边界值就不复现 —— 属于最难被报上来的一类。
 *
 * @author 走进新时代
 */
class QlzgSubjectAttrsProcessorTest {

    private final QlzgSubjectAttrsProcessor processor = new QlzgSubjectAttrsProcessor();

    // ==================== 数值精度 ====================

    @Test
    @DisplayName("DECIMAL：下限是闭区间，即使该值在二进制下不精确（0.3）")
    void decimalLowerBoundIsInclusiveEvenForValuesThatAreNotExactInBinary() {
        QlzgParamSchemaItem item = decimal("usable_area_ratio", "得房率", 4, "%", "0.3", "1.0");

        // 🔴 0.3 这个 double 的字面值是 0.29999999999999998889776975374843…
        Map<String, Object> result = processor.normalize(
                Map.of("usable_area_ratio", 0.3d), List.of(item));

        assertEquals(new BigDecimal("0.3000"), result.get("usable_area_ratio"));
    }

    @Test
    @DisplayName("DECIMAL：按声明的 scale 舍入，而不是把 double 的二进制尾巴存下来")
    void decimalAppliesDeclaredScale() {
        QlzgParamSchemaItem item = decimal("building_area", "建筑面积", 2, "㎡", null, null);

        Map<String, Object> result = processor.normalize(
                Map.of("building_area", "1.23456789"), List.of(item));

        assertEquals(new BigDecimal("1.23"), result.get("building_area"));
    }

    @Test
    @DisplayName("DECIMAL：未声明 scale 且要进投影时按 8 位取，与投影列的实际形状一致")
    void decimalFallsBackToProjectionScaleWhenIndexedAndUndeclared() {
        QlzgParamSchemaItem item = decimal("some_value", "某个值", null, null, null, null);
        item.setIndexed(true);

        Map<String, Object> result = processor.normalize(
                Map.of("some_value", "1.234567890123"), List.of(item));

        // 🔴 关键不是「舍到 8 位」，是 attrs 与投影<b>是同一个数</b>：
        //    MySQL 的 decimal(24,8) 会静默四舍五入，而归一化若不舍，
        //    界面上显示一个值、R01–R48 判另一个
        assertEquals(new BigDecimal("1.23456789"), result.get("some_value"));
        assertEquals(QlzgSubjectIndexDO.ATTR_VALUE_NUM_MAX_SCALE,
                ((BigDecimal) result.get("some_value")).scale());
    }

    @Test
    @DisplayName("DECIMAL：超出区间时报错，且单位是 % 时把区间也换算成百分数")
    void decimalOutOfRangeMessageConvertsPercentBounds() {
        QlzgParamSchemaItem item = decimal("capitalization_rate", "资本化率", 4, "%", "0.01", "0.30");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("capitalization_rate", 7.5d), List.of(item)));

        assertEquals(SUBJECT_ATTR_INVALID.getCode(), ex.getCode());
        // 🔴 用户照着界面上的 % 提示填 7.5，这句话必须告诉他该填的是 0.075。
        //    只说「超出 [0.01, 0.30]」的话，他的第一反应是「校验太严」而不是「前端没换算」
        assertTrue(ex.getMessage().contains("1%"), ex.getMessage());
        assertTrue(ex.getMessage().contains("30%"), ex.getMessage());
        assertTrue(ex.getMessage().contains("0.075"), ex.getMessage());
    }

    @Test
    @DisplayName("INT：小数被拒，不是被静默截断")
    void intRejectsFraction() {
        QlzgParamSchemaItem item = intItem("built_year", "建成年份");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("built_year", 1998.5d), List.of(item)));
        assertTrue(ex.getMessage().contains("整数"), ex.getMessage());
    }

    @Test
    @DisplayName("INT：超出 long 范围时报错，而不是溢出成一个负数")
    void intRejectsOverflow() {
        QlzgParamSchemaItem item = intItem("huge", "一个很大的数");

        assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("huge", "9223372036854775808"), List.of(item)));
    }

    // ==================== 文本与枚举 ====================

    @Test
    @DisplayName("STRING：拒绝 Double——Double.toString 会给出科学计数法与浮点噪声")
    void stringRejectsDouble() {
        QlzgParamSchemaItem item = string("community_name", "小区名称", false);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("community_name", 1.0E10d), List.of(item)));
        assertTrue(ex.getMessage().contains("文本"), ex.getMessage());
    }

    @Test
    @DisplayName("STRING：容忍 Integer/Long，因为 JSON 分不清 7 和 \"7\"")
    void stringAcceptsIntegralNumber() {
        QlzgParamSchemaItem item = string("district_code", "行政区划代码", false);

        Map<String, Object> result = processor.normalize(Map.of("district_code", 110101), List.of(item));

        assertEquals("110101", result.get("district_code"));
    }

    @Test
    @DisplayName("STRING：要进投影时长度的上限在归一化时就拦，不等 INSERT 报一句没有属性名的错")
    void stringTooLongForProjectionColumnIsRejectedEarly() {
        QlzgParamSchemaItem item = string("location", "坐落", true);
        String tooLong = "长".repeat(QlzgSubjectIndexDO.ATTR_VALUE_STR_MAX_LENGTH + 1);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("location", tooLong), List.of(item)));
        // 🔴 INSERT 时的 "Data too long for column 'attr_value_str'" 里既没有标的编号也没有属性名，
        //    排查路径是从 SQL 往回翻，翻到的是一个 INSERT
        assertTrue(ex.getMessage().contains("坐落"), ex.getMessage());
        assertTrue(ex.getMessage().contains("attr_value_str"), ex.getMessage());
    }

    @Test
    @DisplayName("ENUM：取值不在 options 里时报错，并把可选值列出来")
    void enumRejectsValueOutsideOptions() {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey("right_type");
        item.setLabel("权属性质");
        item.setType("ENUM");
        item.setScope(QlzgParamScopeEnum.SUBJECT_ATTR.getScope());
        item.setOptions(List.of("出让", "划拨"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("right_type", "转让"), List.of(item)));
        assertTrue(ex.getMessage().contains("出让"), ex.getMessage());
        assertTrue(ex.getMessage().contains("划拨"), ex.getMessage());
    }

    // ==================== 日期与经纬度 ====================

    @Test
    @DisplayName("DATE：归一化成 ISO 字符串，带时分秒的也能收")
    void dateNormalizesToIsoString() {
        QlzgParamSchemaItem item = date("land_expiry_date", "土地到期日");

        Map<String, Object> result = processor.normalize(Map.of(
                "land_expiry_date", "2076-10-30T00:00:00"), List.of(item));

        // 🔴 存 String 不存 LocalDate：JacksonTypeHandler 用 Spring 的 ObjectMapper，
        //    写出去是 "2076-10-30"、读回来（目标类型 Map<String,Object>）也是一个 String。
        //    存 LocalDate 的话「写进去的类型」与「读出来的类型」不是同一个，
        //    而任何 instanceof LocalDate 的判断在读的那一侧永远为假、且不报错
        assertEquals("2076-10-30", result.get("land_expiry_date"));
    }

    @Test
    @DisplayName("DATE：认不出来的格式报错，不当成 null 悄悄放过")
    void dateRejectsUnparsable() {
        QlzgParamSchemaItem item = date("land_expiry_date", "土地到期日");

        assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("land_expiry_date", "2076年10月30日"), List.of(item)));
    }

    @Test
    @DisplayName("GEO：截到 6 位小数，超出纬度范围报错")
    void geoRoundsAndValidatesBounds() {
        QlzgParamSchemaItem item = geo("geo_location", "经纬度");

        Map<String, Object> ok = processor.normalize(Map.of("geo_location",
                Map.of("lng", "116.3974283456", "lat", 39.90923d)), List.of(item));

        @SuppressWarnings("unchecked")
        Map<String, BigDecimal> point = (Map<String, BigDecimal>) ok.get("geo_location");
        assertEquals(new BigDecimal("116.397428"), point.get("lng"));
        assertEquals(new BigDecimal("39.909230"), point.get("lat"));

        assertThrows(ServiceException.class, () -> processor.normalize(
                Map.of("geo_location", Map.of("lng", 116.4d, "lat", 91d)), List.of(item)));
    }

    @Test
    @DisplayName("GEO：{} 算「没填」——前端「点开了地图但没选点」的正常产物")
    void geoEmptyObjectCountsAsAbsent() {
        QlzgParamSchemaItem item = geo("geo_location", "经纬度");

        Map<String, Object> result = processor.normalize(
                Map.of("geo_location", Map.of()), List.of(item));

        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("GEO：只认 lng / lat，不做别名兼容（顺序敏感，写反不报错）")
    void geoRejectsAliasKeyNames() {
        QlzgParamSchemaItem item = geo("geo_location", "经纬度");

        assertThrows(ServiceException.class, () -> processor.normalize(
                Map.of("geo_location", Map.of("longitude", 116.4d, "latitude", 39.9d)), List.of(item)));
    }

    // ==================== 键集合的形状 ====================

    @Test
    @DisplayName("必填没填报错；选填没填则整个键省略，不写 null")
    void requiredMissingThrowsAndOptionalMissingIsOmitted() {
        QlzgParamSchemaItem required = decimal("building_area", "建筑面积", 2, "㎡", null, null);
        required.setRequired(true);
        QlzgParamSchemaItem optional = string("community_name", "小区名称", false);

        assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of(), List.of(required, optional)));

        Map<String, Object> result = processor.normalize(
                Map.of("building_area", 100), List.of(required, optional));

        assertEquals(1, result.size());
        // 🔴 写 null 的话 I5 的事实装载分不清「这个属性没填」和「这个属性不存在」——
        //    前者是 R01 要判的缺件，后者是 schema 变了
        assertFalse(result.containsKey("community_name"));
    }

    @Test
    @DisplayName("多余的键：值非空则报错，值是 null/空白则跳过（前端表单库的正常噪音）")
    void unknownKeyRejectsValueButSkipsBlank() {
        QlzgParamSchemaItem item = string("community_name", "小区名称", false);

        assertThrows(ServiceException.class, () -> processor.normalize(
                Map.of("a_key_the_platform_removed", "一个值"), List.of(item)));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("a_key_the_platform_removed", null);
        result.put("community_name", "  阳光花园  ");
        Map<String, Object> normalized = processor.normalize(result, List.of(item));

        assertEquals(1, normalized.size());
        assertEquals("阳光花园", normalized.get("community_name"));
    }

    @Test
    @DisplayName("因素项：填了值就报错——它的取值属于因素明细，存进 attrs 会进归档指纹却不被聚合器读到")
    void aFactorItemWithValueIsRejected() {
        QlzgParamSchemaItem factor = factor("factor_orientation", "朝向");
        QlzgParamSchemaItem plain = string("location", "坐落", false);

        ServiceException thrown = assertThrows(ServiceException.class,
                () -> processor.normalize(Map.of("factor_orientation", "西南"), List.of(factor, plain)));

        assertEquals(SUBJECT_ATTR_INVALID.getCode(), thrown.getCode());
        // 🔴 报错必须点名那一个键：一次提交里可能有几十个因素项，
        //    只说「这一项不能填」的话评估师不知道是哪一项
        assertTrue(thrown.getMessage().contains("factor_orientation"), thrown.getMessage());
    }

    @Test
    @DisplayName("因素项：没填则跳过，与「多余的键」那条同一个不对称（表单库会带上 null）")
    void anAbsentFactorItemIsSkippedLikeAnyOtherOptionalKey() {
        QlzgParamSchemaItem factor = factor("factor_orientation", "朝向");
        QlzgParamSchemaItem plain = string("location", "坐落", false);

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("factor_orientation", null);
        input.put("location", "XX路1号");

        Map<String, Object> normalized = processor.normalize(input, List.of(factor, plain));

        assertEquals(Map.of("location", "XX路1号"), normalized);
    }

    @Test
    @DisplayName("输出顺序跟着 schema 走，而不是入参的 Map 顺序")
    void outputOrderFollowsSchemaNotInput() {
        QlzgParamSchemaItem first = string("location", "坐落", false);
        QlzgParamSchemaItem second = decimal("building_area", "建筑面积", 2, "㎡", null, null);

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("building_area", 100);
        input.put("location", "XX路1号");

        List<String> keys = new ArrayList<>(
                processor.normalize(input, List.of(first, second)).keySet());

        assertEquals(List.of("location", "building_area"), keys);
    }

    // ==================== 投影 ====================

    @Test
    @DisplayName("投影：三种标量列各归各位，GEO 与 indexed=false 的项不生成行")
    void projectFillsTheRightColumnAndSkipsUnindexed() {
        QlzgParamSchemaItem area = decimal("building_area", "建筑面积", 2, "㎡", null, null);
        area.setIndexed(true);
        QlzgParamSchemaItem location = string("location", "坐落", true);
        QlzgParamSchemaItem expiry = date("land_expiry_date", "土地到期日");
        expiry.setIndexed(true);
        QlzgParamSchemaItem point = geo("geo_location", "经纬度");   // 🔴 indexed=false，不可投影
        QlzgParamSchemaItem remark = string("remark", "备注", false);

        List<QlzgParamSchemaItem> schema = List.of(area, location, expiry, point, remark);
        Map<String, Object> attrs = processor.normalize(Map.of(
                "building_area", "123.456",
                "location", "XX路1号",
                "land_expiry_date", "2076-10-30",
                "geo_location", Map.of("lng", 116.4d, "lat", 39.9d),
                "remark", "内部备注"), schema);

        List<QlzgSubjectIndexDO> rows = processor.project(
                121L, 7L, 1024L, "REAL_ESTATE_MORTGAGE_RESIDENTIAL", attrs, schema);

        assertEquals(3, rows.size());
        Map<String, QlzgSubjectIndexDO> byKey = new LinkedHashMap<>();
        rows.forEach(row -> byKey.put(row.getAttrKey(), row));

        QlzgSubjectIndexDO areaRow = byKey.get("building_area");
        assertEquals(new BigDecimal("123.46"), areaRow.getAttrValueNum());
        assertNull(areaRow.getAttrValueStr());
        assertNull(areaRow.getAttrValueDate());

        assertEquals("XX路1号", byKey.get("location").getAttrValueStr());
        assertEquals(LocalDate.of(2076, 10, 30), byKey.get("land_expiry_date").getAttrValueDate());

        // 🔴 冗余列与 tenantId 必须在投影时就写全：QlzgSubjectIndexDO 不继承 BaseDO，
        //    自动填充的 instanceof 判断放过它，而 tenant_id 没有 DB 默认值
        rows.forEach(row -> {
            assertEquals(121L, row.getTenantId());
            assertEquals(7L, row.getSubjectId());
            assertEquals(1024L, row.getProjectId());
            assertEquals("REAL_ESTATE_MORTGAGE_RESIDENTIAL", row.getCategoryCode());
            assertNull(row.getId());
            assertNull(row.getCreateTime());
        });
    }

    @Test
    @DisplayName("投影：没填的选填项不生成行，而不是生成一行值为 NULL 的记录")
    void projectOmitsAbsentKeyInsteadOfWritingNullRow() {
        QlzgParamSchemaItem area = decimal("building_area", "建筑面积", 2, "㎡", null, null);
        area.setIndexed(true);
        QlzgParamSchemaItem location = string("location", "坐落", true);

        List<QlzgParamSchemaItem> schema = List.of(area, location);
        Map<String, Object> attrs = processor.normalize(Map.of("building_area", 100), schema);

        List<QlzgSubjectIndexDO> rows = processor.project(121L, 7L, 1024L, "C", attrs, schema);

        // 🔴 这个区别在 I5 是有语义的：读到「没有这一行」要映射成 null，
        //    读到「有一行、值是 NULL」要报 REVIEW_RULE_FACT_MISSING（那意味着投影写坏了）。
        //    两种形状都存 NULL 行的话，那条区分就没了
        assertEquals(1, rows.size());
        assertEquals("building_area", rows.get(0).getAttrKey());
    }

    // ==================== 展示渲染 ====================

    @Test
    @DisplayName("渲染：单位是 % 的属性 ×100，且只出数字不带 % 号（单位在 AttrView#unit 里）")
    void renderConvertsFractionToPercentNumber() {
        QlzgParamSchemaItem item = decimal("capitalization_rate", "资本化率", 4, "%", null, null);

        // 🔴 入参是**从库里读回来的**形状：JacksonTypeHandler 的目标类型是 Map<String,Object>，
        //    所以 DECIMAL 读回来是 Double。拿归一化后的 BigDecimal 去测，这条用例会假绿
        assertEquals("7.5", processor.renderValueText(item, 0.075d));
        assertEquals("100", processor.renderValueText(item, 1.0d));
    }

    @Test
    @DisplayName("渲染：非百分数不补零——补零等于凭空造出从没被断言过的精度")
    void renderStripsTrailingZeros() {
        QlzgParamSchemaItem item = decimal("book_value", "账面价值", 2, "元", null, null);

        assertEquals("1234567", processor.renderValueText(item, 1234567));
        assertEquals("123.45", processor.renderValueText(item, 123.45d));
    }

    @Test
    @DisplayName("渲染：GEO 出「经度, 纬度」；schema 已不认的键降级成原样输出")
    void renderHandlesGeoAndOrphanKey() {
        QlzgParamSchemaItem item = geo("geo_location", "经纬度");
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("lng", new BigDecimal("116.397428"));
        point.put("lat", new BigDecimal("39.909230"));

        assertEquals("116.397428, 39.909230", processor.renderValueText(item, point));
        assertEquals("{\"lng\":116.397428,\"lat\":39.909230}",
                processor.renderValueText(null, point));
    }

    @Test
    @DisplayName("渲染：永不抛异常——一个存坏了的值不该让整个详情页 500")
    void renderNeverThrows() {
        QlzgParamSchemaItem item = decimal("building_area", "建筑面积", 2, "㎡", null, null);

        assertEquals("不是一个数", processor.renderValueText(item, "不是一个数"));
        assertEquals("", processor.renderValueText(item, null));
        assertEquals("null", processor.renderValueText(null, "null"));
    }

    // ==================== 构造 schema 项的小件 ====================

    private static QlzgParamSchemaItem base(String key, String label, String type) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(label);
        item.setType(type);
        item.setScope(QlzgParamScopeEnum.SUBJECT_ATTR.getScope());
        return item;
    }

    private static QlzgParamSchemaItem decimal(String key, String label, Integer scale, String unit,
                                               String min, String max) {
        QlzgParamSchemaItem item = base(key, label, "DECIMAL");
        item.setScale(scale);
        item.setUnit(unit);
        if (min != null || max != null) {
            QlzgParamSchemaItem.Range range = new QlzgParamSchemaItem.Range();
            range.setMin(min != null ? new BigDecimal(min) : null);
            range.setMax(max != null ? new BigDecimal(max) : null);
            item.setRange(range);
        }
        return item;
    }

    private static QlzgParamSchemaItem intItem(String key, String label) {
        return base(key, label, "INT");
    }

    private static QlzgParamSchemaItem string(String key, String label, boolean indexed) {
        QlzgParamSchemaItem item = base(key, label, "STRING");
        item.setIndexed(indexed);
        return item;
    }

    private static QlzgParamSchemaItem date(String key, String label) {
        QlzgParamSchemaItem item = base(key, label, "DATE");
        item.setIndexed(true);
        return item;
    }

    private static QlzgParamSchemaItem geo(String key, String label) {
        return base(key, label, "GEO");
    }

    /**
     * 一个因素项：{@code scope} 仍是 {@code SUBJECT_ATTR}，判据只在 {@code factorGroup} 上
     *
     * <p>🔴 分组码用 {@code QlzgFactorGroupEnum} 的<b>真码</b>（{@code LOCATION_POSITION}），
     * 不用中文标签 —— {@code of()} 匹配的是码，写标签会得到一个
     * 「{@code factorItem()} 为真而 {@code factorGroupEnum()} 为 null」的半合法夹具，
     * 而那种形状在生产上被 {@code parseParamSchema} 拦着（{@code CATEGORY_SCHEMA_INVALID}）。
     */
    private static QlzgParamSchemaItem factor(String key, String label) {
        QlzgParamSchemaItem item = decimal(key, label, 4, null, null, null);
        item.setFactorGroup("LOCATION_POSITION");
        item.setFactorSort(1);
        item.setChainParamKey("adj_location");
        return item;
    }

}
