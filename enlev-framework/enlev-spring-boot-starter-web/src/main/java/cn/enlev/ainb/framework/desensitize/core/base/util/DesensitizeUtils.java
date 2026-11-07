package cn.enlev.ainb.framework.desensitize.core.base.util;

import cn.enlev.ainb.framework.desensitize.core.base.annotation.DesensitizeBy;
import cn.enlev.ainb.framework.desensitize.core.base.handler.DesensitizationHandler;
import cn.hutool.core.annotation.AnnotationUtil;
import cn.hutool.core.lang.Singleton;
import cn.hutool.core.util.ReflectUtil;
import cn.hutool.core.util.StrUtil;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.util.Collection;

/**
 * 在 <b>Jackson 之外</b>的输出路径上，施加与 {@code StringDesensitizeSerializer} 完全相同的脱敏。
 *
 * <h3>为什么需要它：脱敏是【序列化期】行为，而 Excel 导出不序列化</h3>
 * {@code @IdCardDesensitize} / {@code @MobileDesensitize} 这些注解里嵌的是
 * {@code @JsonSerialize(using = StringDesensitizeSerializer.class)}，所以脱敏发生在
 * <b>把 RespVO 写成 JSON 的那一刻</b>。而导出走的是 fastexcel：方法返回 {@code void}，
 * 数据直接写进 {@code response} 的输出流，<b>一个字节都不经过 Jackson</b>。
 *
 * <p>于是 RespVO 里那个字段持有的是<b>明文</b>（列级加密在 MyBatis 的 typeHandler 上，
 * 读出来就已经解密了），界面上永远显示 {@code 330106**********34}，
 * 而<b>点一下「导出」就把全量明文写进了 xlsx</b>。
 *
 * <p>🔴 这比抓包更省事：抓包要一次一个请求、还得有权限；导出是一次拿到全表。
 * 本仓已经栽过一次（{@code UserController} 的导出，TODO #12），那里的处置是
 * {@code permissionFieldHelper.crop(...)} —— 那是<b>按授权裁字段</b>，
 * 与这里<b>按注解打码</b>是两件不同的事，两者不互相替代。
 *
 * <h3>🔴 为什么是「反射读注解」而不是「传一个字段名清单」</h3>
 * 传清单（{@code List.of("idCardNo", "contactMobile")}）等于把「哪些字段敏感」抄成第二份。
 * 两份拷贝一定会漂：以后有人给 RespVO 新加一个 {@code @MobileDesensitize} 的字段，
 * 界面自动打码、导出静默明文，而<b>没有任何测试会红</b>——因为清单里没有它，
 * 谁也不会想起来去加。
 *
 * <p>反射读同一批注解，事实源就只有一处：给字段加上注解，JSON 与 Excel 两条路一起生效。
 * 代价是每次导出多遍历一遍字段（{@link ReflectUtil#getFields} 带缓存），
 * 相对于写一个几万行的 xlsx 可以忽略。
 *
 * <h3>🔴 就地修改，不返回副本</h3>
 * 调用方传进来的必须是<b>专为这次导出装配出来的列表</b>（{@code BeanUtils.toBean} 出来的新对象），
 * 不能是还要拿去写 JSON 响应的那一份。导出方法返回 {@code void}、数据直接进流，
 * 正常情况下拿不到「同一份对象既要序列化又要导出」的局面，但这条约束要写在这里。
 *
 * @author 走进新时代
 */
@SuppressWarnings({"rawtypes", "unchecked"})
public class DesensitizeUtils {

    private DesensitizeUtils() {
    }

    /**
     * 对一个对象就地脱敏：遍历它的 {@code String} 字段，凡是被 {@link DesensitizeBy}
     * 标注（含通过 {@code @IdCardDesensitize} 这类组合注解间接标注）的，
     * 用与 JSON 路径<b>同一个</b> handler 打码。
     *
     * <p>🔴 {@code null} 直接跳过，不报错：调用方是导出，一个空列表是正常输入。
     */
    public static void desensitize(Object bean) {
        if (bean == null) {
            return;
        }
        for (Field field : ReflectUtil.getFields(bean.getClass())) {
            if (!String.class.equals(field.getType())) {
                continue;
            }
            Annotation annotation = findDesensitizeAnnotation(field);
            if (annotation == null) {
                continue;
            }
            String origin = (String) ReflectUtil.getFieldValue(bean, field);
            // ⚠️ 空白值不动。与 StringDesensitizeSerializer 的口径一致（它对空白写 null）：
            //    打码一个空串没有意义，而把它改成 null 会让「这一列本来就是空的」
            //    与「这一列被打码成了空」在导出结果里长得一样
            if (StrUtil.isBlank(origin)) {
                continue;
            }
            DesensitizeBy desensitizeBy =
                    AnnotationUtil.getAnnotation(annotation.annotationType(), DesensitizeBy.class);
            DesensitizationHandler handler = Singleton.get(desensitizeBy.handler());
            ReflectUtil.setFieldValue(bean, field, handler.desensitize(origin, annotation));
        }
    }

    /**
     * 批量版本，见 {@link #desensitize(Object)}
     */
    public static void desensitizeAll(Collection<?> beans) {
        if (beans == null) {
            return;
        }
        beans.forEach(DesensitizeUtils::desensitize);
    }

    /**
     * 找出这个字段上那个「自己被 {@link DesensitizeBy} 标注」的注解。
     *
     * <p>🔴 返回的是<b>外层</b>注解（{@code @IdCardDesensitize} 那个实例）而不是
     * {@code @DesensitizeBy} 本身：handler 是 {@code DesensitizationHandler<T>}，
     * {@code IdCardDesensitization} 的 {@code T} 就是 {@code IdCardDesensitize}，
     * 它要从里面读 {@code prefixKeep} / {@code suffixKeep} / {@code replacer} / {@code disable}。
     * 喂错了注解类型，读到的是默认值，脱敏出来的形状就不对。
     *
     * <p>与 {@code StringDesensitizeSerializer#serialize} 的循环逐行同构，
     * 包括「命中第一个就返回」——一个字段上挂两个脱敏注解时，两条路径必须选同一个。
     */
    private static Annotation findDesensitizeAnnotation(Field field) {
        for (Annotation annotation : field.getAnnotations()) {
            if (AnnotationUtil.hasAnnotation(annotation.annotationType(), DesensitizeBy.class)) {
                return annotation;
            }
        }
        return null;
    }

}
