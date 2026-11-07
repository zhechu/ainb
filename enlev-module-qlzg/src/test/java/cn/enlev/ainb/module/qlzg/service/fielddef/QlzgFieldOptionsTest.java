package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldOptions.OptionTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldOptions.EMPTY;
import static cn.enlev.ainb.module.qlzg.service.fielddef.QlzgFieldOptions.tableOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgFieldOptions} 的单元测试
 *
 * <h3>🔴 「从根递归、不认死容器路径」那两条是本类里最不能省的</h3>
 * {@code options_json} 的正规形状是 {@code {options: [...], props: {...}}}，但库里
 * <b>没有</b>任何约束能拦住一行手工写歪的数据，而读不出选项的失效方式是<b>静默</b>的：
 * 写入侧退回「不查可选值」（表现为「这个字段填什么都不拦」）、
 * 导出侧退回「原样写码」（表现为「详情页显示『住宅』、Excel 里是 {@code RESIDENTIAL}」），
 * 两处都不报错、都离病因很远。两条用例分别钉住 {@code props.options} 与 {@code props.data}
 * 两种嵌套，谁把递归收窄回 {@code parsed.get("options")} 都会当场红。
 *
 * <p>⚠️ 纯 JUnit，不继承 {@code BaseMockitoUnitTest}：{@code tableOf} 是纯静态函数，
 * 没有协作者可 mock；而 {@code BaseMockitoUnitTest} 默认 STRICT_STUBS，
 * 一个桩都不建的类继承它只会白搭一层。
 *
 * @author 走进新时代
 */
class QlzgFieldOptionsTest {

    private static QlzgFieldDefDO def(String optionsJson) {
        QlzgFieldDefDO def = new QlzgFieldDefDO();
        def.setFieldKey("customer_level");
        def.setOptionsJson(optionsJson);
        return def;
    }

    @Test
    @DisplayName("扁平选项：select / radio / checkbox 的容器是根上的 options")
    void readsFlatOptions() {
        OptionTable table = tableOf(def("""
                {"options":[{"value":"HIGH","label":"高"},{"value":"LOW","label":"低"}]}"""));

        assertEquals(List.of("HIGH", "LOW"), List.copyOf(table.values()));
        assertEquals(Map.of("HIGH", "高", "LOW", "低"), table.labels());
    }

    @Test
    @DisplayName("🔴 选项嵌在 props.options 里也读得出来——库里没有约束能拦住一行写歪的数据")
    void readsOptionsNestedUnderProps() {
        OptionTable table = tableOf(def("""
                {"props":{"options":[{"value":"ZJ","label":"浙江"},{"value":"JS","label":"江苏"}]}}"""));

        assertEquals(List.of("ZJ", "JS"), List.copyOf(table.values()));
        assertEquals("浙江", table.labels().get("ZJ"));
    }

    @Test
    @DisplayName("🔴 换一个叫 props.data 的容器也一样：只认死一个键名会静默退化成「这个字段没有可选值」")
    void readsOptionsNestedUnderPropsData() {
        OptionTable table = tableOf(def("""
                {"props":{"data":[{"value":"A","label":"甲"},{"value":"B","label":"乙"}],"nodeKey":"value"}}"""));

        assertEquals(List.of("A", "B"), List.copyOf(table.values()));
        assertEquals("乙", table.labels().get("B"));
        // nodeKey 的值是字符串 "value"，但它挂在名叫 nodeKey 的键下，不该被当成一个选项
        assertFalse(table.values().contains("value"));
    }

    @Test
    @DisplayName("🔴 children 里的二级选项也要收：级联填到第二级时保存不该被判成「不在可选值里」")
    void readsNestedChildren() {
        OptionTable table = tableOf(def("""
                {"options":[{"value":"ZJ","label":"浙江","children":[
                    {"value":"HZ","label":"杭州"},{"value":"NB","label":"宁波"}]}]}"""));

        assertEquals(List.of("ZJ", "HZ", "NB"), List.copyOf(table.values()));
        assertEquals("杭州", table.labels().get("HZ"));
    }

    @Test
    @DisplayName("没有 label 的选项：进 values 但不进 labels——导出侧于是原样写码，而不是凭空编一个名字")
    void labellessOptionContributesValueOnly() {
        OptionTable table = tableOf(def("""
                {"options":[{"value":"HIGH","label":"高"},{"value":"RETIRED"}]}"""));

        assertEquals(List.of("HIGH", "RETIRED"), List.copyOf(table.values()));
        assertEquals(Map.of("HIGH", "高"), table.labels());
        assertFalse(table.labels().containsKey("RETIRED"));
    }

    @Test
    @DisplayName("数字 value 归一成字符串：ext_json 里存的是 1，界面上配的是 \"1\"，两侧要对得上")
    void numericValueBecomesString() {
        OptionTable table = tableOf(def("""
                {"options":[{"value":1,"label":"满意"},{"value":0,"label":"不满意"}]}"""));

        assertTrue(table.values().contains("1"));
        assertEquals("满意", table.labels().get("1"));
    }

    @Test
    @DisplayName("同一个码配了两个标签：留先出现的那个，不让 map 的顺序决定机构看到什么")
    void duplicateValueKeepsFirstLabel() {
        OptionTable table = tableOf(def("""
                {"options":[{"value":"A","label":"甲"},{"value":"A","label":"另一个甲"}]}"""));

        assertEquals(List.of("A"), List.copyOf(table.values()));
        assertEquals("甲", table.labels().get("A"));
    }

    @Test
    @DisplayName("读不出 JSON：降级成空表而不是抛异常——一行坏配置不该让所有宿主都改不动")
    void badJsonDegradesToEmpty() {
        assertSame(EMPTY, tableOf(def("{这不是 JSON")));
        assertSame(EMPTY, tableOf(def("[1,2,3]")));
    }

    @Test
    @DisplayName("没有选项的字段（input / datePicker / switch…）：一律空表，且是同一个 EMPTY 实例")
    void absentOptionsDegradeToEmpty() {
        assertSame(EMPTY, tableOf(null));
        assertSame(EMPTY, tableOf(def(null)));
        assertSame(EMPTY, tableOf(def("")));
        assertSame(EMPTY, tableOf(def("   ")));
        // 合法 JSON、但里面一个 value 都没有：datePicker 的 props 就是这一形状
        assertSame(EMPTY, tableOf(def("{\"props\":{\"valueFormat\":\"YYYY-MM-DD\"}}")));
        assertSame(EMPTY, tableOf(def("{}")));
    }

    @Test
    @DisplayName("values 保持定义里的顺序：写入侧报错时会把这个集合印给用户，顺序乱了就没法与界面对照")
    void valuesKeepDeclarationOrder() {
        OptionTable table = tableOf(def("""
                {"options":[{"value":"C","label":"丙"},{"value":"A","label":"甲"},{"value":"B","label":"乙"}]}"""));

        assertEquals(List.of("C", "A", "B"), List.copyOf(table.values()));
    }

}
