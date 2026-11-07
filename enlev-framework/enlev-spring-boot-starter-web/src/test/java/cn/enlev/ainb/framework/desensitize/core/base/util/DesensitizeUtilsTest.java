package cn.enlev.ainb.framework.desensitize.core.base.util;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.desensitize.core.DesensitizeTest.DesensitizeDemo;
import cn.enlev.ainb.framework.desensitize.core.slider.annotation.IdCardDesensitize;
import cn.enlev.ainb.framework.desensitize.core.slider.annotation.MobileDesensitize;
import cn.hutool.core.util.ReflectUtil;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DesensitizeUtils} 的单元测试
 *
 * <h3>🔴 这里最重要的那一条断言是「与 Jackson 路径逐字段同形」，不是「某个字段等于某个串」</h3>
 * 把期望值一个个写死（{@code assertEquals("530321**********11", ...)}）看着更清楚，
 * 但它守不住真正会出事的那种漂移：有人在 {@code DesensitizeDemo} 上<b>新加一个</b>脱敏注解字段，
 * 或者把某个注解的 {@code prefixKeep} 改了 —— 写死的断言<b>一条都不会红</b>，
 * 于是 JSON 与 Excel 两条路各自打各自的码，而谁也不知道。
 *
 * <p>所以 {@link #sameShapeAsTheJacksonPath()} 是反射比对的：它遍历 fixture 的<b>每一个</b>
 * {@code String} 字段，要求两条路的结果相同。fixture 加字段，覆盖面自动跟着加。
 *
 * <p>唯一被显式排除的差异是空白值（{@link #blankIsLeftAloneWhileJacksonWritesNull()}）——
 * 那是<b>刻意</b>的不同，理由写在那里。
 *
 * @author 走进新时代
 */
public class DesensitizeUtilsTest {

    /**
     * 两条路必须打出<b>同一个</b>码：反射逐字段比对，不给「写死的期望值」留位置
     */
    @Test
    public void sameShapeAsTheJacksonPath() {
        // 准备参数：两份内容完全相同的对象，一份走反射、一份走 Jackson
        DesensitizeDemo forReflect = buildDemo();
        DesensitizeDemo forJackson = buildDemo();

        // 调用
        DesensitizeUtils.desensitize(forReflect);
        DesensitizeDemo jacksonResult =
                JsonUtils.parseObject(JsonUtils.toJsonString(forJackson), DesensitizeDemo.class);

        // 断言：逐个 String 字段比
        int compared = 0;
        for (Field field : stringFields(DesensitizeDemo.class)) {
            String byReflect = (String) ReflectUtil.getFieldValue(forReflect, field);
            String byJackson = (String) ReflectUtil.getFieldValue(jacksonResult, field);
            assertEquals(byJackson, byReflect,
                    () -> "字段 " + field.getName() + " 两条路打出来的码不一样");
            compared++;
        }
        // 🔴 fixture 一共 14 个 String 字段（13 个带脱敏注解 + 1 个 origin）。
        //    这句是防「反射一个字段都没遍历到，循环体空转，测试照样绿」——
        //    那种情况下上面所有 assertEquals 都白写了
        assertEquals(14, compared, "fixture 的 String 字段数变了：加了字段就要确认它也被比对到了");
        // 再抽两个钉住形状，免得「两条路一起错」也能过
        assertEquals("530321**********11", forReflect.getIdCard());
        assertEquals("132****5917", forReflect.getPhoneNumber());
        // 没有注解的字段两条路都不该动
        assertEquals("芋道源码", forReflect.getOrigin());
    }

    /**
     * 🔴 空白值是两条路<b>唯一</b>刻意的不同，把它钉在这里，别当成 bug 去「对齐」
     *
     * <p>{@code StringDesensitizeSerializer} 对空白写 {@code null}，
     * 而这里<b>原样留着</b>：导出场景下把空串改成 null 会让
     * 「这一列本来就是空的」与「这一列被打码成了空」在 xlsx 里长得一模一样，
     * 而 JSON 那边没有这个问题（{@code null} 与 {@code ""} 在前端能分开处理）。
     */
    @Test
    public void blankIsLeftAloneWhileJacksonWritesNull() {
        // 准备参数
        DesensitizeDemo blank = new DesensitizeDemo();
        blank.setIdCard("");
        blank.setPhoneNumber("   ");

        // 调用
        DesensitizeUtils.desensitize(blank);

        // 断言：反射这边原样保留
        assertEquals("", blank.getIdCard());
        assertEquals("   ", blank.getPhoneNumber());
        // 对照：Jackson 那边变成 null
        DesensitizeDemo viaJackson = JsonUtils.parseObject(JsonUtils.toJsonString(blank), DesensitizeDemo.class);
        assertNull(viaJackson.getIdCard());
        assertNull(viaJackson.getPhoneNumber());
    }

    /**
     * null 值不该被打码，也不该抛 —— 库里这一列没填是常态
     */
    @Test
    public void nullFieldIsLeftAlone() {
        // 准备参数
        DesensitizeDemo demo = new DesensitizeDemo();
        demo.setIdCard(null);

        // 调用 + 断言
        assertDoesNotThrow(() -> DesensitizeUtils.desensitize(demo));
        assertNull(demo.getIdCard());
    }

    /**
     * 非 {@code String} 字段一律不碰：注解只可能挂在字符串上，
     * 而 {@code setFieldValue} 一个类型不符的值会直接把导出打挂
     */
    @Test
    public void nonStringFieldIsNotTouched() {
        // 准备参数
        WithNonString demo = new WithNonString();
        demo.setCount(7);
        demo.setIdCard("530321199204074611");

        // 调用
        DesensitizeUtils.desensitize(demo);

        // 断言
        assertEquals(7, demo.getCount());
        assertEquals("530321**********11", demo.getIdCard());
    }

    /**
     * 父类上的注解同样生效 —— {@code ReflectUtil.getFields} 是带父类的，
     * 而 RespVO 继承公共基类是本仓的常规形状，这条要是失效就是整族字段静默明文
     */
    @Test
    public void inheritedFieldIsDesensitized() {
        // 准备参数
        Child child = new Child();
        child.setPhoneNumber("13248765917");
        child.setOwn("530321199204074611");

        // 调用
        DesensitizeUtils.desensitize(child);

        // 断言：父类与子类各一个
        assertEquals("132****5917", child.getPhoneNumber());
        assertEquals("530321**********11", child.getOwn());
    }

    /**
     * 批量版本要命中<b>每一个</b>元素，且 null 集合与 null 元素都不炸
     */
    @Test
    public void desensitizeAllHitsEveryElement() {
        // 准备参数
        List<DesensitizeDemo> list = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            list.add(buildDemo());
        }

        // 调用
        DesensitizeUtils.desensitizeAll(list);

        // 断言
        for (DesensitizeDemo demo : list) {
            assertEquals("530321**********11", demo.getIdCard());
        }
        // null 一律是 no-op
        assertDoesNotThrow(() -> DesensitizeUtils.desensitizeAll(null));
        assertDoesNotThrow(() -> DesensitizeUtils.desensitize(null));
        List<DesensitizeDemo> withNull = new ArrayList<>();
        withNull.add(null);
        assertDoesNotThrow(() -> DesensitizeUtils.desensitizeAll(withNull));
    }

    /**
     * 🔴 就地修改，不返回副本：调用方拿到的必须是同一个对象。
     * 导出方法返回 {@code void}，若哪天改成返回新对象，这里会红。
     */
    @Test
    public void mutatesInPlace() {
        // 准备参数
        DesensitizeDemo demo = buildDemo();

        // 调用
        DesensitizeUtils.desensitize(demo);

        // 断言：传进去的那个对象自己变了
        assertEquals("530321**********11", demo.getIdCard());
        assertTrue(demo.getIdCard().contains("*"));
    }

    // ========== fixture ==========

    /**
     * 与 {@code DesensitizeTest#test()} 完全相同的输入。
     *
     * <p>⚠️ 这份拷贝是<b>必要的</b>：那边只有一个对象、且立刻被 Jackson 消费掉了，
     * 而这里要的是「两份内容相同、分别走两条路」。
     */
    private DesensitizeDemo buildDemo() {
        DesensitizeDemo demo = new DesensitizeDemo();
        demo.setNickname("芋道源码");
        demo.setBankCard("9988002866797031");
        demo.setCarLicense("粤A66666");
        demo.setFixedPhone("01086551122");
        demo.setIdCard("530321199204074611");
        demo.setPassword("123456");
        demo.setPhoneNumber("13248765917");
        demo.setSlider1("ABCDEFG");
        demo.setSlider2("ABCDEFG");
        demo.setSlider3("ABCDEFG");
        demo.setEmail("1@email.com");
        demo.setRegex("你好，我是芋道源码");
        demo.setAddress("北京市海淀区上地十街10号");
        demo.setOrigin("芋道源码");
        return demo;
    }

    /**
     * 只要实例的 {@code String} 字段（静态与合成字段一律跳过）
     */
    private List<Field> stringFields(Class<?> clazz) {
        List<Field> result = new ArrayList<>();
        for (Field field : ReflectUtil.getFields(clazz)) {
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (String.class.equals(field.getType())) {
                result.add(field);
            }
        }
        return result;
    }

    @Data
    public static class WithNonString {

        @IdCardDesensitize
        private String idCard;

        private Integer count;

    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    public static class Child extends Parent {

        @IdCardDesensitize
        private String own;

    }

    @Data
    public static class Parent {

        @MobileDesensitize
        private String phoneNumber;

    }

}
