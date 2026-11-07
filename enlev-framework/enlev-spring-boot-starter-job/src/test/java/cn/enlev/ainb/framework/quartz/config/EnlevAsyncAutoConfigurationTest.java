package cn.enlev.ainb.framework.quartz.config;

import com.alibaba.ttl.TransmittableThreadLocal;
import org.junit.jupiter.api.Test;
import org.springframework.aop.interceptor.AsyncExecutionAspectSupport;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 钉住「不带限定名的 {@code @Async} 落在哪个池上」
 *
 * <p>🔴 这件事**只有一行 INFO 日志作为征兆**，所以它属于「改坏了也没人知道」的那一类：
 * 把 {@code EnlevAsyncAutoConfiguration#taskExecutor()} 删掉或改名，应用照常启动、
 * 每个 {@code @Async} 照常返回、日志里多出一行
 * {@code More than one TaskExecutor bean found within the context, and none is named 'taskExecutor'}，
 * 而实际执行者退化成 {@code SimpleAsyncTaskExecutor} —— 每个任务新建一个线程、没有上界、
 * 停机时不等待。这三条都不会让任何一个接口报错。
 *
 * <p>本类不复刻 Spring 的查找代码，只断言**它查找时用的两个事实**：
 * ① 按类型找必然歧义（于是它一定会退到第二步）；② 它第二步找的名字是什么。
 * 这两条同时成立，就等价于「第二步一定命中我们注册的池」。
 */
class EnlevAsyncAutoConfigurationTest {

    /**
     * 复刻运行期那几个「一起把按类型查找搞成歧义」的 bean
     *
     * <p>⚠️ 名字必须逐个对上。少注册一个，{@code getBean(TaskExecutor.class)} 就唯一命中了，
     * 第一条断言会红 —— 而那是**本测试的前提过期**（Spring 不再需要退到按名字找），
     * 不是配置退步。看到它红时先去核对真实容器里的 bean 清单，别顺手把断言删掉。
     */
    @Configuration(proxyBeanMethods = false)
    static class CompetingExecutors {

        /** Flowable 启动必需的那个，它抢的是 {@code applicationTaskExecutor} 这个名字 */
        @Bean("applicationTaskExecutor")
        public ThreadPoolTaskExecutor applicationTaskExecutor() {
            return new ThreadPoolTaskExecutor();
        }

        @Bean("qlzgExtractExecutor")
        public ThreadPoolTaskExecutor qlzgExtractExecutor() {
            return new ThreadPoolTaskExecutor();
        }

        @Bean("qlzgImportExecutor")
        public ThreadPoolTaskExecutor qlzgImportExecutor() {
            return new ThreadPoolTaskExecutor();
        }

        /** {@code ThreadPoolTaskScheduler} 经 {@code SchedulingTaskExecutor} 也是一个 {@code TaskExecutor} */
        @Bean("taskScheduler")
        public ThreadPoolTaskScheduler taskScheduler() {
            return new ThreadPoolTaskScheduler();
        }

    }

    @Test
    void byTypeLookupIsAmbiguousSoSpringFallsBackToTheNameTaskExecutor() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(EnlevAsyncAutoConfiguration.class, CompetingExecutors.class);
            ctx.refresh();

            // ① 按类型必然歧义 —— 这是它退回「按名字找」的唯一原因
            assertThrows(NoUniqueBeanDefinitionException.class, () -> ctx.getBean(TaskExecutor.class));

            // ② Spring 按名字找的那个名字。它一旦变了，本仓这个 bean 的名字必须跟着变，
            //    否则默认池会在没有任何报错的情况下退化成 SimpleAsyncTaskExecutor
            assertEquals("taskExecutor", AsyncExecutionAspectSupport.DEFAULT_TASK_EXECUTOR_BEAN_NAME);

            Executor resolved = ctx.getBean("taskExecutor", Executor.class);
            assertFalse(resolved instanceof SimpleAsyncTaskExecutor,
                    "不带限定名的 @Async 又落回 SimpleAsyncTaskExecutor 了：每任务一个新线程、无上界、停机不等待");
            ThreadPoolTaskExecutor pool = assertInstanceOf(ThreadPoolTaskExecutor.class, resolved);
            assertEquals("enlev-async-", pool.getThreadNamePrefix());

            // 🔴 拒绝策略必须是 CallerRuns：Abort 会把 TaskRejectedException 抛回发布事件的那条线程，
            //    一次群发 200 条短信就会让超出队列的那些炸在业务事务里
            assertInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class,
                    pool.getThreadPoolExecutor().getRejectedExecutionHandler());
        }
    }

    /**
     * 池里的线程是**复用**的，所以 TTL 装饰器不是可选优化
     *
     * <p>🔴 这条守的是一次**跨租户串号**：{@code TransmittableThreadLocal} 继承自
     * {@code InheritableThreadLocal}，而继承只发生在**线程创建那一刻**。
     * 换成复用线程之后，第 2 个任务跑在第 1 个任务留下的线程上，
     * 没有装饰器就会读到上一个提交者的租户 —— 全程 200、无异常、库里多出一批挂错租户的行。
     *
     * <p>⚠️ core = max = 1 是刻意的：只有逼两个任务落在同一个线程上，这条断言才有判别力。
     * 用默认那 8 个线程，两个任务大概率各占一条新线程，靠继承也能过 —— 一个恒绿的守卫比没有守卫更坏。
     */
    @Test
    void reusedPoolThreadStillSeesItsOwnSubmittersContext() throws Exception {
        TransmittableThreadLocal<String> tenant = new TransmittableThreadLocal<>();
        ThreadPoolTaskExecutor raw = new ThreadPoolTaskExecutor();
        raw.setCorePoolSize(1);
        raw.setMaxPoolSize(1);
        raw.setQueueCapacity(10);
        ThreadPoolTaskExecutor pool = (ThreadPoolTaskExecutor) new EnlevAsyncAutoConfiguration()
                .threadPoolTaskExecutorBeanPostProcessor()
                .postProcessBeforeInitialization(raw, "probe");
        pool.initialize();

        AtomicReference<String> seen = new AtomicReference<>();
        try {
            CountDownLatch firstDone = new CountDownLatch(1);
            tenant.set("租户A");
            pool.execute(() -> {
                seen.set(tenant.get());
                firstDone.countDown();
            });
            assertTrue(firstDone.await(5, TimeUnit.SECONDS), "第一个任务没跑完");
            assertEquals("租户A", seen.get());

            CountDownLatch secondDone = new CountDownLatch(1);
            tenant.set("租户B");
            pool.execute(() -> {
                seen.set(tenant.get());
                secondDone.countDown();
            });
            assertTrue(secondDone.await(5, TimeUnit.SECONDS), "第二个任务没跑完");
            assertEquals("租户B", seen.get(),
                    "复用的线程读到了上一个提交者的租户：TTL 装饰器没生效，这是一次跨租户串号");
        } finally {
            tenant.remove();
            pool.shutdown();
        }
    }

}
