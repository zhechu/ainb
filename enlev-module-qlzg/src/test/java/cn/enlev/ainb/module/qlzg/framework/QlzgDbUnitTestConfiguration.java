package cn.enlev.ainb.module.qlzg.framework;

import cn.enlev.ainb.framework.mybatis.core.util.MyBatisUtils;
import cn.enlev.ainb.framework.tenant.config.TenantProperties;
import cn.enlev.ainb.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 启凌智估 DB 测试的两个补件 —— 只补 {@code BaseDbUnitTest} 缺的那两件，不多补
 *
 * <h3>🔴 为什么必须自己装租户拦截器</h3>
 * {@code BaseDbUnitTest} / {@code BaseDbAndRedisUnitTest} 都<b>不</b>导入
 * {@code EnlevTenantAutoConfiguration}。少它的后果不是「测试跑不过」这么直白：
 * {@code infra_file_usage_log.tenant_id} 是 {@code NOT NULL} 且<b>没有默认值</b>，
 * 而 {@code FileUsageLogServiceImpl#fillAuditFields} 刻意<b>不</b>补这一列
 * （原话：「为 null 时租户插件会用当前上下文填，没有上下文就让 NOT NULL 报错」）。
 * 于是没有拦截器时，插入直接撞 NOT NULL —— 看起来像「计量代码写错了」，
 * 实际是测试上下文少了生产里一直在的那一层。
 *
 * <p>🔴 而<b>更坏</b>的修法是在 H2 的 DDL 里给 {@code tenant_id} 加一个 {@code DEFAULT 0}：
 * 那样测试会绿，但「忘了设租户上下文」这个在生产里必炸的错，在测试里就永远不炸了。
 * 所以 {@code create_tables.sql} 里那一列照抄生产、不给默认值，缺的拦截器在这里补。
 *
 * <p>⚠️ 这里只装 DB 那一片（{@code TenantLineInnerInterceptor}），
 * 不导入整个 {@code EnlevTenantAutoConfiguration}：后者还带着 Web 过滤器、
 * {@code SecurityFrameworkService}、{@code GlobalExceptionHandler}、{@code TenantCommonApi}
 * 与 {@code RedisCacheManager}，而单元测试是 {@code webEnvironment = NONE}，
 * 那些 Bean 一个都起不来。生产里 DB 那一刀就是这一个 Bean 干的，照抄它即可。
 *
 * <h3>🔴 为什么要自己给一个 {@code TransactionTemplate}，还要自己开 {@code @EnableTransactionManagement}</h3>
 * {@code BaseDbUnitTest} / {@code BaseDbAndRedisUnitTest} 都导入了
 * {@code DataSourceTransactionManagerAutoConfiguration}（<b>有</b>事务管理器），
 * 但<b>没有</b>导入 {@code TransactionAutoConfiguration} —— 而 {@code @EnableTransactionManagement}
 * 与 {@code TransactionTemplate} 这个 Bean 都是后者的内部配置类提供的。
 *
 * <p>🔴 少了 {@code @EnableTransactionManagement}，{@code QlzgMaterialServiceImpl} 上那些
 * {@code @Transactional} <b>根本不会被代理</b>：方法照跑、代码照写，就是不进事务。
 * 这比「测试跑不过」坏得多 —— 测试 #12 断言的是「业务回滚时计量行也跟着没了」，
 * 而没有代理时<b>谁都不会回滚</b>，那两条断言会双双变成假绿：
 * 计量行不在，是因为业务压根没写成功；计量行在，是因为业务写了而没人回滚。
 * 两种情况它都「通过」，唯独没测到要测的那件事。
 *
 * <p>🔴 不导入 {@code TransactionAutoConfiguration} 而在这里手写注解，是因为它那个内部类
 * {@code EnableTransactionManagementConfiguration} 上挂着 {@code @ConditionalOnBean(TransactionManager.class)}：
 * 条件注解在纯 {@code @Import} 下的求值顺序取决于注册次序，会时灵时不灵。
 * 注解是确定的，没有条件。
 *
 * <p>🔴 {@code proxyTargetClass = true} 是<b>必须</b>的，不是照抄生产的洁癖：
 * 测试注入的是 {@code @Resource QlzgMaterialServiceImpl}（实现类），而默认的 JDK 动态代理
 * 只暴露接口，注入会直接失败。生产侧的默认值也是 true（{@code spring.aop.proxy-target-class=true}，
 * 且 {@code TransactionAutoConfiguration} 自己写的就是 {@code proxyTargetClass = true}），
 * 所以这里与生产同形，测出来的回滚行为才是生产的行为。
 *
 * @author 走进新时代
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TenantProperties.class)
@EnableTransactionManagement(proxyTargetClass = true)
public class QlzgDbUnitTestConfiguration {

    /**
     * 租户拦截器，与 {@code EnlevTenantAutoConfiguration#tenantLineInnerInterceptor} 逐行一致
     *
     * <p>🔴 必须插在 index 0（分页插件之前），这是 MyBatis-Plus 的规定：
     * 放在分页之后，{@code COUNT(*)} 那条语句就不会被拼上 {@code tenant_id = ?}，
     * 于是分页总数是跨租户的、当前页是单租户的 —— 两边对不上，而且不报错。
     *
     * <p>🔴 {@code @Lazy(false)} 不是照抄，是这个 Bean 的<b>形状</b>逼出来的：
     * 它没有任何人按类型注入 —— 它存在的唯一效果就是往传进来的 {@code MybatisPlusInterceptor}
     * 里塞一刀。而 {@code application-unit-test.yaml} 开着
     * {@code spring.main.lazy-initialization: true}，「没人要」的 Bean 就<b>永远不创建</b>，
     * 这一刀也就永远不落下。表现是 {@code infra_file_usage_log} 插入撞
     * {@code NULL not allowed for column "tenant_id"}，
     * 看着像计量代码漏填了租户，实际是拦截器压根没装上。
     * {@code RedisTestConfiguration} 上那句 {@code @Lazy(false)} 治的是同一种病。
     *
     * <p>⚠️ 生产侧没有这个注解、也不需要：生产不开懒加载，
     * 所有单例在 refresh 时一律实例化，副作用型 Bean 自然会被跑到。
     */
    @Bean
    @Lazy(false)
    public TenantLineInnerInterceptor tenantLineInnerInterceptor(TenantProperties properties,
                                                                MybatisPlusInterceptor interceptor) {
        TenantLineInnerInterceptor inner = new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(properties));
        MyBatisUtils.addInterceptor(interceptor, inner, 0);
        return inner;
    }

    /**
     * 补 {@code TransactionAutoConfiguration} 缺的那个 Bean：
     * {@code QlzgMaterialServiceImpl#uploadRelay} 用它把「落资料行 + 记计量」包成一个事务
     * （该方法本身没有 {@code @Transactional}，理由见它的注释）。
     */
    @Bean
    public TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
        return new TransactionTemplate(transactionManager);
    }

}
