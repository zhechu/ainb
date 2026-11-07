package cn.enlev.ainb.module.bpm.framework.flowable.config;

import cn.hutool.core.collection.ListUtil;
import cn.enlev.ainb.module.bpm.framework.flowable.core.behavior.BpmActivityBehaviorFactory;
import cn.enlev.ainb.module.bpm.framework.flowable.core.candidate.BpmTaskCandidateInvoker;
import cn.enlev.ainb.module.bpm.framework.flowable.core.candidate.BpmTaskCandidateStrategy;
import cn.enlev.ainb.module.bpm.framework.flowable.core.event.BpmProcessInstanceEventPublisher;
import cn.enlev.ainb.module.bpm.framework.permission.BpmSubProcessCallChecker;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import org.flowable.common.engine.api.delegate.FlowableFunctionDelegate;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.spring.SpringProcessEngineConfiguration;
import org.flowable.spring.boot.EngineConfigurationConfigurer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.List;

/**
 * BPM 模块的 Flowable 配置类
 *
 * @author jason
 */
@Configuration(proxyBeanMethods = false)
public class BpmFlowableConfiguration {

    /**
     * 参考 {@link org.flowable.spring.boot.FlowableJobConfiguration} 类，创建对应的 AsyncListenableTaskExecutor Bean
     * <p>
     * 如果不创建，会导致项目启动时，Flowable 报错的问题
     *
     * <p>🔴 这个 Bean 的名字是<b>刻意</b>占用 {@code applicationTaskExecutor} 的（Flowable 找的就是这个名），
     * 副作用是让 {@code spring.task.execution.*}（pool 与 shutdown 两组）<b>全部失效</b> ——
     * Boot 的 {@code TaskExecutionAutoConfiguration} 上是
     * {@code @ConditionalOnMissingBean(Executor.class)}，而用户 {@code @Configuration}
     * 先于自动配置注册，于是它整个退避，那些配置项没有任何人读取。
     * 失效是<b>静默</b>的：yaml 里写了、启动不报错、值也不生效。
     *
     * <h3>🔴 它<b>不是</b>全应用 {@code @Async} 的默认线程池，从来不是</h3>
     * 这一点以前写错过，接手的人容易照着错的口径去调。
     * {@code AsyncExecutionAspectSupport#getDefaultExecutor} 只找两步：
     * 先 {@code getBean(TaskExecutor.class)} —— 容器里同时还有 {@code qlzgExtractExecutor}、
     * {@code qlzgImportExecutor}、{@code taskScheduler} 等候选，<b>必然歧义</b>；
     * 再退到 {@code getBean("taskExecutor", Executor.class)} —— 而本 Bean 叫
     * {@code applicationTaskExecutor}，<b>这一步也找不到</b>。
     * 于是 {@code AnnotationAsyncExecutionInterceptor} 兜底 {@code new SimpleAsyncTaskExecutor()}
     * （每任务一个新线程、无上界、停机不等待），只在日志里留一行
     * {@code More than one TaskExecutor bean found … none is named 'taskExecutor'}。
     *
     * <p>✅ 真正的 {@code @Async} 默认池是
     * {@code EnlevAsyncAutoConfiguration#taskExecutor()}（core 8 / max 16 / 队列 100 / CallerRunsPolicy）。
     * <b>要调 {@code @Async} 的并发度去改那里</b>；改本方法只影响 Flowable 自己的异步作业。
     *
     * <p>⚠️ 也别把本 Bean 改名成 {@code taskExecutor}「顺手把两件事合一」：
     * 那会让全应用的 {@code @Async}（邮件、短信、AI 出图）挤进这个 <b>AbortPolicy</b> 的池，
     * 一次群发 200 条短信就会把 {@code TaskRejectedException} 抛回发布事件的业务事务里；
     * 而 Flowable 要的正是 {@code applicationTaskExecutor} 这个名字，改名它也会起不来。
     *
     * <p>下面两行停机配置是 Flowable 异步作业自己的保障
     * （{@code server.shutdown: graceful} 只管 HTTP，管不到线程池里的任务）；
     * {@code @Async} 的优雅停机同样在 {@code EnlevAsyncAutoConfiguration} 里，两处都要有。
     */
    @Bean(name = "applicationTaskExecutor")
    @ConditionalOnMissingBean(name = "applicationTaskExecutor")
    public AsyncTaskExecutor taskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("flowable-task-Executor-");
        executor.setAwaitTerminationSeconds(30);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAllowCoreThreadTimeOut(true);
        executor.initialize();
        return executor;
    }

    /**
     * BPM 模块的 ProcessEngineConfigurationConfigurer 实现类：
     *
     * 1. 设置各种监听器
     * 2. 设置自定义的 ActivityBehaviorFactory 实现
     */
    @Bean
    public EngineConfigurationConfigurer<SpringProcessEngineConfiguration> bpmProcessEngineConfigurationConfigurer(
            ObjectProvider<FlowableEventListener> listeners,
            ObjectProvider<FlowableFunctionDelegate> customFlowableFunctionDelegates,
            BpmActivityBehaviorFactory bpmActivityBehaviorFactory) {
        return configuration -> {
            // 注册监听器，例如说 BpmActivityEventListener
            configuration.setEventListeners(ListUtil.toList(listeners.iterator()));
            // 设置 ActivityBehaviorFactory 实现类，用于流程任务的审核人的自定义
            configuration.setActivityBehaviorFactory(bpmActivityBehaviorFactory);
            // 设置自定义的函数
            configuration.setCustomFlowableFunctionDelegates(ListUtil.toList(customFlowableFunctionDelegates.stream().iterator()));
        };
    }

    // =========== 审批人相关的 Bean ==========

    @Bean
    public BpmActivityBehaviorFactory bpmActivityBehaviorFactory(BpmTaskCandidateInvoker bpmTaskCandidateInvoker,
                                                                 BpmSubProcessCallChecker bpmSubProcessCallChecker) {
        BpmActivityBehaviorFactory bpmActivityBehaviorFactory = new BpmActivityBehaviorFactory();
        bpmActivityBehaviorFactory.setTaskCandidateInvoker(bpmTaskCandidateInvoker);
        // 子流程调起授权：挂在行为工厂上才覆盖得到原生 BPMN 的 callActivity（TODO #37）
        bpmActivityBehaviorFactory.setSubProcessCallChecker(bpmSubProcessCallChecker);
        return bpmActivityBehaviorFactory;
    }

    @Bean
    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection") // adminUserApi 可以注入成功
    public BpmTaskCandidateInvoker bpmTaskCandidateInvoker(List<BpmTaskCandidateStrategy> strategyList,
                                                           AdminUserApi adminUserApi) {
        return new BpmTaskCandidateInvoker(strategyList, adminUserApi);
    }

    // =========== 自己拓展的 Bean ==========

    @Bean
    public BpmProcessInstanceEventPublisher processInstanceEventPublisher(ApplicationEventPublisher publisher) {
        return new BpmProcessInstanceEventPublisher(publisher);
    }

}