package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import org.springframework.context.annotation.Conditional;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 把一个 Bean 挂到某个模块的装配开关上 —— §2.6.3 的「✅ 对：整个 Bean 不装配」
 *
 * <h3>🔴 为什么不用方案原文里的 {@code @ConditionalOnProperty(havingValue = "review")}</h3>
 * 那个注解的 {@code havingValue} 比的是<b>整个属性值</b>与一个字面量，
 * 而 {@code enlev.qlzg.modules} 是一份<b>集合</b>（{@code core,ai,template,calc,case,review}）。
 * 「属性值里有没有这一项」不是 {@code havingValue} 的语义，
 * 而它<b>不匹配时不会报错</b> —— 一个照抄方案原文的实现会得到
 * 「配了六个模块、六个模块一个都没装配」的平台，启动成功、日志干净。
 * 所以这里换成一个自己写的 {@link QlzgModuleCondition}，
 * 由 {@link QlzgModuleAssembly} 统一解析集合语义（预设名展开、逗号串、YAML 列表都认）。
 *
 * <p>🔴 这仍然<b>是</b>方案要求的形状：§2.6.3 的纪律是
 * 「开关只允许出现在 {@code framework/} 下的 {@code @Conditional*} 注解和菜单/路由过滤器里」，
 * 本注解就是一个 {@code @Conditional*}，且它就住在 {@code framework/modules/} 下。
 * 判据（{@code service/} 下 {@code modules.contains} 零命中）由测试 #31 ② 守着，
 * 换注解不影响那条判据。
 *
 * <h3>🔴 挂在类上，不挂在包上</h3>
 * 同一个包里可以住着不同模块的 Bean，而且<b>确实</b>住着两个反例：
 * <ul>
 *   <li>{@code service/review/QlzgReviewWaiverService} —— 归 {@link QlzgModuleEnum#CORE}。
 *       它的接口注释第一条就写着「本 Service 归 core，<b>不许</b>挂复核模块的装配开关」：
 *       {@code REPORT_ONLY} 下 {@code review} 整个不装配，而 D17 ② 仍要求
 *       「能记录这个机构没有装 review 模块」这个事实，加了门控就写不进去，
 *       而「写不进去」<b>不报错</b>。</li>
 *   <li>{@code service/archive/QlzgFileRetentionChecker} —— 归 {@link QlzgModuleEnum#CORE}。
 *       G-09（档案保留期挡住删除）留在 MVP，它守的是 {@code qlzg_report} 与
 *       {@code qlzg_material}（§15.2 I6 行原话），归档模块不装配时它照样要拦住删除。</li>
 * </ul>
 * 按包门控会把这两个一起关掉 —— 那是两个<b>静默</b>的法律底线失守，
 * 所以门控的粒度必须细到类，而这两个类<b>不挂</b>本注解（由测试 #31 的白名单钉住）。
 *
 * <h3>⚠️ 挂了本注解的 Bean，它的<b>调用方</b>必须用 {@code ObjectProvider}</h3>
 * 不能用 {@code @Autowired(required = false)}：§2.6.3 第 2 条
 * 「{@code @Autowired(required=false)} 会掩盖装配错误 —— 如果 A 服务可选依赖 B 服务，
 * B 没装配时 A 静默降级，这正是『退化形态下溯源悄悄不写了』这类事故的成因」。
 * {@code ObjectProvider} 的差别是它<b>要求调用方在取不到时写一句代码</b>，
 * 那句话就是「退化形态下这件事怎么办」的显式答案
 *
 * @author 走进新时代
 * @see QlzgModuleCondition
 * @see QlzgModuleAssembly
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(QlzgModuleCondition.class)
public @interface QlzgModuleGate {

    /**
     * 挂到哪个模块上
     *
     * <p>🔴 取枚举而不是字符串：注解值必须是编译期常量，
     * 而枚举常量正好是，于是每一处使用点都能被 IDE 重构与编译器检查到。
     * 写成字符串常量的话，一个拼错的 {@code "reveiw"} 在编译期是合法的，
     * 只能在启动时被 {@link QlzgModuleAssembly} 拦下
     */
    QlzgModuleEnum value();

}
