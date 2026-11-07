package cn.enlev.ainb.framework.quartz.config;

import com.alibaba.ttl.TtlRunnable;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 异步任务 Configuration
 *
 * <h3>🔴 不带限定名的 {@code @Async} 用的是哪个池，取决于容器里有没有一个叫 {@code taskExecutor} 的 bean</h3>
 * {@code AsyncExecutionAspectSupport#getDefaultExecutor} 只找两步（Spring 6.2.19 实测字节码）：
 * 先 {@code getBean(TaskExecutor.class)}，本容器里有 <b>5 个</b>（{@code applicationTaskExecutor}
 * —— 被 {@code BpmFlowableConfiguration#taskExecutor} 抢了名字的那个、{@code qlzgExtractExecutor}、
 * {@code qlzgImportExecutor}、{@code taskScheduler}、以及下面这个），抛
 * {@code NoUniqueBeanDefinitionException}；再退一步 {@code getBean("taskExecutor", Executor.class)}。
 *
 * <p>第二步以前<b>必然也失败</b>——全仓没有任何 bean 叫这个名字。于是它打一行 INFO
 * （{@code More than one TaskExecutor bean found within the context, and none is named 'taskExecutor'}）
 * 返回 null，而 {@code AnnotationAsyncExecutionInterceptor#getDefaultExecutor} 把 null 兜成
 * <b>{@code new SimpleAsyncTaskExecutor()}</b>。那不是池：<b>每个任务新建一个线程、没有上界、
 * 没有队列，而且 Spring 的生命周期管不到它</b> —— {@code server.shutdown: graceful} 与那 30 秒
 * 等待对它一律无效，停机时正在发的短信、正在生成的 AI 图片是被直接掐断的。
 *
 * <p>⚠️ 它是在拦截器里 {@code new} 出来的、<b>不是 bean</b>，所以下面那个 BeanPostProcessor 的
 * {@code TtlRunnable} 装饰器<b>从来没作用到它身上</b>。这一条对「每任务一个新线程」恰好不致命：
 * {@code TransmittableThreadLocal} 继承自 {@code InheritableThreadLocal}，新建线程时会拷一份父线程的值，
 * 所以租户与登录上下文其实是靠<b>线程继承</b>过去的、不是靠 TTL 重放。
 * 🔴 但换成复用线程的池之后<b>继承就不成立了</b>（第 2 个任务跑在第 1 个任务留下的线程上，
 * 拿到的是别人的租户），那时装饰器是<b>必需项</b>而不是可选优化。
 * 这正是「注册一个池」与「保留那个装饰器」必须同时存在的原因，只做一个反而是退步。
 *
 * <h3>⚠️ 两条不要走的弯路</h3>
 * <ul>
 *   <li><b>改 {@code spring.task.execution.*} 是白改</b>：Boot 的 {@code TaskExecutionAutoConfiguration}
 *       那句 {@code @ConditionalOnMissingBean(Executor.class)} 因为 Flowable 已经注册了一个
 *       {@code Executor} 而整体退避，那段 yaml 没有任何人读。</li>
 *   <li><b>别把下面这个 bean 改名叫 {@code applicationTaskExecutor}</b>：那是 Flowable 启动必需的
 *       bean 名（见 {@code BpmFlowableConfiguration} 的注释），撞名会让 Flowable 起不来。
 *       本 bean 要占的是 {@code taskExecutor} 这个名字，两个名字解决的是两件不同的事。</li>
 * </ul>
 */
@AutoConfiguration
@EnableAsync
public class EnlevAsyncAutoConfiguration {

    /**
     * 全仓不带限定名的 {@code @Async} 的默认池
     *
     * <p>承接的是：{@code JobLogServiceImpl#updateJobLogResultAsync}（每次 job 执行一条）、
     * {@code SmsSendConsumer} / {@code MailSendConsumer}（每条消息一个事件）、
     * {@code AiImageServiceImpl}（每次生成一张，外部调用是十秒级）。
     *
     * <h3>🔴 拒绝策略用 {@code CallerRunsPolicy}，不是 {@code AbortPolicy}</h3>
     * 这个池上跑的<b>全是业务副作用</b>，Abort 会把 {@code TaskRejectedException} 抛回
     * <b>发布事件的那条线程</b>：一次群发 200 条短信，第 109 条之后每一条都炸在业务事务里，
     * 用户看到的是「群发莫名失败了一半」，而日志里是一句与短信无关的线程池报错。
     * CallerRuns 的降级是「调用方自己跑完再往下走」—— 也就是<b>回到没有这个池之前的同步行为</b>：
     * 慢一点，但一条不丢、一句异常不抛。
     *
     * <p>⚠️ 反过来说，正因为有 CallerRuns 兜底，<b>队列不需要很大</b>：队列只用来吸收抖动，
     * 真正的上界是「调用方自己跑」。把它调到几千只是把「变慢」换成「积压在堆里、停机时全丢」。
     *
     * <p>⚠️ core 8 / max 16 里，<b>日常真正生效的是那 8 个</b>：{@code ThreadPoolExecutor} 的语义是
     * 先把队列排满才会开第 9 个线程，所以积压不到 100 条时 max 那个数用不上。这是 JDK 的既定行为，
     * 不是配错了，也不是「调大 maxPoolSize 就能提并发」。
     *
     * <p>{@code waitForTasksToCompleteOnShutdown} + 30 秒：这正是上面说的、
     * {@code SimpleAsyncTaskExecutor} <b>给不了</b>的那一样东西。
     */
    @Bean("taskExecutor")
    public ThreadPoolTaskExecutor taskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(100);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("enlev-async-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    @Bean
    public BeanPostProcessor threadPoolTaskExecutorBeanPostProcessor() {
        return new BeanPostProcessor() {

            @Override
            @SuppressWarnings("PatternVariableCanBeUsed")
            public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
                // 处理 ThreadPoolTaskExecutor
                if (bean instanceof ThreadPoolTaskExecutor) {
                    ThreadPoolTaskExecutor executor = (ThreadPoolTaskExecutor) bean;
                    executor.setTaskDecorator(TtlRunnable::get);
                    return executor;
                }
                // 处理 SimpleAsyncTaskExecutor
                // 参考 https://t.zsxq.com/CBoks 增加
                if (bean instanceof SimpleAsyncTaskExecutor) {
                    SimpleAsyncTaskExecutor executor = (SimpleAsyncTaskExecutor) bean;
                    executor.setTaskDecorator(TtlRunnable::get);
                    return executor;
                }
                return bean;
            }

        };
    }

}
