package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.Map;

/**
 * {@link QlzgModuleGate} 的判定 —— 一个模块在不在 {@code enlev.qlzg.modules} 里
 *
 * <h3>🔴 为什么 {@code @Conditional} 挂在<b>元注解</b>上也生效</h3>
 * {@code ConditionEvaluator} 收条件时用的是 {@code MergedAnnotations} 的
 * <b>类型层级</b>搜索，所以「注解上挂着 {@code @Conditional}」与
 * 「类上直接写 {@code @Conditional}」是同一件事 ——
 * Boot 自己的 {@code @ConditionalOnProperty} / {@code @ConditionalOnClass} 就是这么做的。
 * 而它对<b>组件扫描</b>同样生效：{@code ClassPathBeanDefinitionScanner}
 * 在 {@code isCandidateComponent} 里就会调一次 {@code shouldSkip}，
 * 于是被关掉的模块的 Bean <b>连定义都不会注册</b> ——
 * 这正是 D17 ⑥ 要的「{@code context.getBean} 抛 {@code NoSuchBeanDefinitionException}，
 * 不是返回 null」：返回 null 是 {@code @Autowired(required = false)} 的行为，
 * 而「定义不存在」才是「这个模块没装」的正确表达。
 *
 * <h3>🔴 属性值可能是枚举，也可能是字符串，两种都要认</h3>
 * 反射路径（{@code StandardAnnotationMetadata}）读到的是 {@link QlzgModuleEnum} 本身，
 * 而 ASM 扫描路径（{@code SimpleAnnotationMetadata}）读到的是<b>枚举常量名</b>
 * （{@code "REVIEW"}，不是 {@code "review"}）。
 * 只认一种的后果是「反射时能装配、扫描时装配不上」，
 * 而组件扫描走的恰恰是 ASM 那一条 —— 也就是<b>生产路径</b>。
 * 所以这里统一交给 {@link QlzgModuleEnum#of}，它按模块码与常量名两种口径都认
 *
 * @author 走进新时代
 * @see QlzgModuleGate
 */
public class QlzgModuleCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Map<String, Object> attributes =
                metadata.getAnnotationAttributes(QlzgModuleGate.class.getName());
        if (attributes == null) {
            // 不会有这种情况：本 Condition 只由 @QlzgModuleGate 触发。
            // 🔴 但真走到了就【放行】而不是【拦下】—— 拦下的话一个注解读取的边角问题
            //    会表现成「模块莫名其妙没装配」，那比放行难查一个数量级
            return true;
        }
        QlzgModuleEnum module = QlzgModuleEnum.of(String.valueOf(attributes.get("value")));
        if (module == null) {
            throw new IllegalStateException("@QlzgModuleGate 上的取值认不出来："
                    + attributes.get("value") + "。合法清单见 " + QlzgModuleEnum.class.getName());
        }
        // 🔴 这一句会顺带校验配置本身（未知模块码 / 缺不可关模块 → 抛），
        //    所以第一个被扫到的门控类就把配置错误变成启动失败，不会拖到运行期
        return QlzgModuleAssembly.enabled(context.getEnvironment(), module);
    }

}
