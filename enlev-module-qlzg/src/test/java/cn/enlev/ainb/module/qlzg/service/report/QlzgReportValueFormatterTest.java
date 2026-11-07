package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 报告字段取值格式化 —— §9.3 步骤 ⑦ 的「库里那一态 → 纸上那一个字串」
 *
 * <h3>🔴 本文件钉的是<b>单位契约的这一半边</b></h3>
 * 「除了 {@code %}，其余单位由模板携带」这条契约横跨两个类：
 * {@code QlzgPlatformTemplateFactory#labelOf}（拼标签的那一边）与本类（拼值的那一边）。
 * 任何一边「顺手补全」都会让单位在纸上出现两次
 * （「建筑面积（㎡）：128.60㎡」），而那是<b>形式瑕疵、不报错、也不影响任何一条复核规则</b>
 * —— R07 比的是大写与小写是不是同一个数，单位重不重复它看不见。
 * 所以这一半必须有测试钉住，否则下一个人会「修正」它。
 *
 * <h3>🔴 千分位那一条同样只有测试能拦</h3>
 * {@code 1,200,000.00} 在纸上更好读，于是它迟早会被某个人加回来。
 * 加回来的后果是 {@link QlzgReportValueFormatter#parseForWords} 解析失败、
 * R07 判「取不到值」—— 而那看起来像是<b>数据</b>有问题，不像<b>格式化</b>有问题。
 *
 * @author 走进新时代
 */
class QlzgReportValueFormatterTest {

    // ==================== 单位契约 ====================

    @Test
    @DisplayName("unit=% 的项要 ×100 再补 %，而其余单位一律【不】拼 —— 那半归模板的标签")
    void percentIsTheOnlyUnitAppendedHere() {
        QlzgParamSchemaItem rate = item("capitalization_rate", "资本化率", "%", 2);
        assertEquals("5.50%", QlzgReportValueFormatter.format(
                num("RATE", "0.055"), rate),
                "库里存小数 0.055，纸上要印 5.50%。换算发生在展示侧，"
                        + "录入与校验侧一律用小数（QlzgParamSchemaItem#storesFraction 的类注释）");

        QlzgParamSchemaItem area = item("building_area", "建筑面积", "㎡", 2);
        assertEquals("128.60", QlzgReportValueFormatter.format(
                num("AREA", "128.6"), area),
                "🔴 不拼「㎡」：模板那边渲的是「建筑面积（㎡）：{{building_area}}」，"
                        + "单位已经写在标签里了，这里再拼一个就成了「128.60㎡」跟在「（㎡）」后面");
    }

    @Test
    @DisplayName("🔴 先乘 100 再设小数位 —— 反过来的话 5.55% 会变成 6.00%，而资本化率错 0.45 个百分点会改掉收益法的结论")
    void multiplyBeforeSetScale() {
        QlzgParamSchemaItem rate = item("capitalization_rate", "资本化率", "%", 2);
        assertEquals("5.55%", QlzgReportValueFormatter.format(num("RATE", "0.0555"), rate),
                "先 setScale(2) 会把 0.0555 收成 0.06、再乘成 6.00%。"
                        + "真值是 5.55%，差 0.45 个百分点");
    }

    @Test
    @DisplayName("scale 缺省时按字段种类兜底：AMOUNT/AREA 两位、RATE 四位、COUNT 整数")
    void defaultScaleByKind() {
        assertEquals("1200000.00", QlzgReportValueFormatter.format(num("AMOUNT", "1200000"), null));
        assertEquals("128.60", QlzgReportValueFormatter.format(num("AREA", "128.6"), null));
        assertEquals("0.0555", QlzgReportValueFormatter.format(num("RATE", "0.0555"), null));
        assertEquals("3", QlzgReportValueFormatter.format(num("COUNT", "3"), null));
    }

    @Test
    @DisplayName("品类里配出来的 scale 优先于兜底；🔴 负数当作没配，走字段种类的兜底 —— setScale(-2) 是合法的，它会把建筑面积收成「100」")
    void declaredScaleWinsAndNegativeIsClamped() {
        assertEquals("0.056", QlzgReportValueFormatter.format(
                num("RATE", "0.0555"), item("capitalization_rate", "资本化率", null, 3)));
        assertEquals("128.60", QlzgReportValueFormatter.format(
                num("AREA", "128.6"), item("building_area", "建筑面积", null, -2)),
                "scale=-2 是机构可配的数据，配错一个负号不该让报告丢事实 —— "
                        + "落成 AREA 的兜底两位，而不是把 128.6 收成 100");
    }

    // ==================== 千分位 ====================

    @Test
    @DisplayName("🔴 金额【不加】千分位：加了之后 parseForWords 解析不出来，R07 会判「取不到值」")
    void noThousandSeparator() {
        String rendered = QlzgReportValueFormatter.format(num("AMOUNT", "1200000"), null);
        assertEquals("1200000.00", rendered);
        assertEquals(new BigDecimal("1200000.00"), QlzgReportValueFormatter.parseForWords(rendered),
                "格式化与还原必须是同一个形状的一对");
        assertNull(QlzgReportValueFormatter.parseForWords("1,200,000.00"),
                "带逗号的串解析不出来就该说解析不出来 —— 猜一个数的后果是 R07 判「一致」，"
                        + "而一致的两个数里有一个是猜的");
    }

    @Test
    @DisplayName("parseForWords 认 % 结尾（还原成小数），不认「120万」这类人打的写法")
    void parseForWordsOnlyAcceptsItsOwnShape() {
        // 🔴 用 compareTo 而不是 assertEquals：BigDecimal#equals 把 scale 也算进去，
        //    而 divide 的商是 0.055（三位）不是 0.0550（四位）。
        //    R07 比的是「这个数换成中文大写之后与纸上那串一致吗」，
        //    它经 QlzgMoneyWords 走，与 scale 无关 —— 所以 scale 不是本方法的契约
        assertEquals(0, new BigDecimal("0.055")
                .compareTo(QlzgReportValueFormatter.parseForWords("5.50%")));
        assertNull(QlzgReportValueFormatter.parseForWords("120万"));
        assertNull(QlzgReportValueFormatter.parseForWords(""));
        assertNull(QlzgReportValueFormatter.parseForWords(null));
    }

    // ==================== 取不到值 ====================

    @Test
    @DisplayName("🔴 取不到值返回 null，不返回空串、也不回退到别的那一态")
    void missingValueIsNullNotBlankAndNeverFallsBack() {
        assertNull(QlzgReportValueFormatter.format(num("AMOUNT", null), null));

        QlzgReportFieldDO misfiled = new QlzgReportFieldDO();
        misfiled.setFieldKind("TEXT");
        misfiled.setValueNum(new BigDecimal("128.60"));
        assertNull(QlzgReportValueFormatter.format(misfiled, null),
                "🔴 不回退：回退的话「一个 TEXT 字段被误写成 AMOUNT」就在渲染里被悄悄修好了，"
                        + "而库里两态并存的状态留了下来 —— 下一个人读到哪一态取决于代码里的判断顺序");

        assertNull(QlzgReportValueFormatter.format(null, null));
    }

    @Test
    @DisplayName("日期一律渲成中文年月日；🔴 与样例渲染件同一个形状，否则评估师按预览判断的版式就不作数")
    void dateIsChinese() {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setFieldKind("DATE");
        field.setValueDate(LocalDate.of(2026, 1, 1));
        assertEquals("2026年01月01日", QlzgReportValueFormatter.format(field, null),
                "「2026年01月01日」比「2026-01-01」宽四个字，正好是会不会挤到下一行的差别");
        assertEquals("2026年01月01日", QlzgReportValueFormatter.formatDate(LocalDate.of(2026, 1, 1)));
        assertNull(QlzgReportValueFormatter.formatDate(null));
    }

    @Test
    @DisplayName("🔴 field_kind 认不出来时按 TEXT 处理而不是抛：抛的话整份报告渲不出来，而那一处坏值本该是一条发现项")
    void unknownKindDegradesToText() {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setFieldKind("BOGUS");
        field.setValueStr("钢筋混凝土结构");
        assertEquals("钢筋混凝土结构", QlzgReportValueFormatter.format(field, null));
    }

    @Test
    @DisplayName("文本态原样返回，不做任何加工 —— 话术渲染出来的整段散文就走这一态")
    void textIsVerbatim() {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setFieldKind("TEXT");
        field.setValueStr("本报告评估结论受本报告载明的假设与限定条件的限制。");
        assertEquals("本报告评估结论受本报告载明的假设与限定条件的限制。",
                QlzgReportValueFormatter.format(field, null));
    }

    // ==================== 夹具 ====================

    private static QlzgReportFieldDO num(String kind, String value) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setFieldKind(kind);
        field.setValueNum(value == null ? null : new BigDecimal(value));
        return field;
    }

    private static QlzgParamSchemaItem item(String key, String label, String unit, Integer scale) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(label);
        item.setUnit(unit);
        item.setScale(scale);
        return item;
    }

}
