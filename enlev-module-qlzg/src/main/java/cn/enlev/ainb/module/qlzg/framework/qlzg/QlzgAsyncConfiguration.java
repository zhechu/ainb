package cn.enlev.ainb.module.qlzg.framework.qlzg;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 启凌智估的线程池
 *
 * <h3>🔴 为什么不用 {@code @Async} 的默认池</h3>
 * 默认池是 {@code EnlevAsyncAutoConfiguration#taskExecutor()}（core 8 / max 16 / 队列 100 /
 * <b>CallerRunsPolicy</b>），全仓不带限定名的 {@code @Async} 都挤在里面
 * —— 邮件、短信、AI 出图、job 日志回写。
 * （⚠️ 别按旧口径去找 {@code BpmFlowableConfiguration#taskExecutor}：那个 bean 叫
 * {@code applicationTaskExecutor}，<b>不是</b> {@code @Async} 的默认池，
 * {@code AsyncExecutionAspectSupport#getDefaultExecutor} 的两步查找都命不中它。
 * {@code spring.task.execution.*} 那一段配置也确实<b>整体失效</b>、没人读它。）
 *
 * <p>正文抽取是<b>分钟级</b>的活（150 MB 的 PDF 用 Tika 抽要几分钟，§13.7.4）。
 * 一次拖进来 20 份就把默认池的 8 个 core 线程全占住几分钟，这期间<b>整个系统所有
 * {@code @Async} 都在排队</b> —— BPM 的通知、短信、AI 出图一起卡住。
 * 表现是「传了一批资料之后，别的功能莫名其妙变慢」，
 * 而没人会把它和上传联系起来。
 *
 * <p>🔴 更糟的是默认池的 {@code CallerRunsPolicy}：队列满了以后新任务<b>回到调用方线程上同步跑</b>，
 * 也就是回到 HTTP 请求线程里抽一份几分钟的 PDF —— 前端拿到的是一个转不完的圈，
 * 而 Tomcat 的工作线程被一份份占掉。所以这里必须自带一个池、并且自己接住饱和。
 *
 * <h3>⚠️ 队列有界 + AbortPolicy 是刻意的，但要接住</h3>
 * 无界队列在 300 份 × 每份几十万字正文的场景下会把堆吃光（虽然排队项本身只是一个 Long，
 * 但抽取过程中每个线程都持有一份正文）。
 * 有界 + Abort 的表现是「超出部分的抽取任务留在 {@code PENDING}」——
 * 资料面板上一直显示「解析中…」，用户点「重新抽取」即可。
 * 🔴 这是<b>可见的</b>降级，不是静默丢活：{@code qlzg_task} 行已经落库了，
 * 状态就摆在那儿。
 *
 * @author 走进新时代
 */
@Configuration(proxyBeanMethods = false)
public class QlzgAsyncConfiguration {

    /**
     * 正文抽取的专用池
     *
     * <p>🔴 核心线程数刻意小（2）：抽取是<b>CPU + 内存</b>双密集（Tika 解析 PDF 要在堆里
     * 建整棵对象树），开 8 个线程不会更快，只会让 8 份文档同时占堆。
     * 私有化部署的客户机器普遍是 4 核办公机，2 个并发是「不拖垮机器」的那一档。
     *
     * <p>{@code waitForTasksToCompleteOnShutdown = true} + 30 秒等待：
     * 升级重启时正在抽的那两份能抽完。不等待的话它们的 {@code qlzg_task} 停在
     * {@code RUNNING}，要靠 reaper 按 {@code heartbeat_at} 超时判死（I6），
     * 而在那之前资料面板显示的是「解析中…」——一个永远转不完的圈。
     */
    @Bean("qlzgExtractExecutor")
    public ThreadPoolTaskExecutor qlzgExtractExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("qlzg-extract-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    /**
     * 案例批量导入的专用池（§11.2.3 的「&gt; 50 行走异步」）
     *
     * <h3>🔴 为什么不复用 {@link #qlzgExtractExecutor()}</h3>
     * 两者的<b>排队项重量差三个数量级</b>，而共用一个池时排队项是加在一起的：
     * 抽取的排队项是一个 {@code Long}（资料 id，正文在<b>执行时</b>才读进来），
     * 而导入的排队项是<b>一整份 Excel 的字节</b>（见下面那条 ⚠️）。
     * 抽取那一档的队列是 200 —— 导入照抄这个数字，就是允许
     * 200 × 10 MB = 2 GB 排在堆里，而队列满之前<b>没有任何一处会报警</b>。
     *
     * <p>⚠️ 反过来也不成立：把导入塞进抽取的池，一次 20000 行的导入会占住一个线程几分钟，
     * 而那 4 个线程正在抽的 PDF 也跟着排到后面 —— 表现是「导了一批案例之后资料解析变慢」。
     *
     * <h3>⚠️ 排队项为什么是字节而不是一份 {@code MultipartFile}</h3>
     * {@code MultipartFile} 在<b>请求结束后就失效了</b>：Spring 的
     * {@code StandardMultipartFile} 只是 {@code jakarta.servlet.http.Part} 的一层壳，
     * 而容器在请求完成时就把那个临时文件删了。异步线程随后去读，
     * 拿到的是 {@code FileNotFoundException} —— 而它发生在<b>已经返回 200 之后</b>，
     * 用户看到的是任务卡在 {@code RUNNING}，日志里是一句与他无关的文件名。
     * 所以必须在请求线程里 {@code getBytes()} 拷一份出来。
     *
     * <h3>🔴 核心 2、最大 2、队列 10，这三个数是<b>内存预算</b>不是吞吐旋钮</h3>
     * 最坏情况是 (2 个在跑 + 10 个排队) × 10 MB = 120 MB 常驻堆。
     * 现实里一份几百行的模板只有几十 KB，这个预算花不掉；
     * 但 10 MB 是 {@code spring.servlet.multipart.max-file-size} 允许的上限，
     * 所以预算必须按上限算而不是按典型值算。
     *
     * <p>⚠️ {@code corePoolSize == maxPoolSize} 是刻意的：不相等时
     * {@code ThreadPoolExecutor} 要<b>先把队列排满</b>才会开第 3 个线程，
     * 于是「调大 maxPoolSize」在队列没满之前完全不起作用 —— 一个看着像并发度、
     * 实际不生效的配置项。相等的话并发度就是那个数，读代码的人不用先想起这条 JDK 语义。
     * 也正因如此这里<b>不设</b> {@code keepAliveSeconds}：core 线程默认不回收，
     * 那个值对 core == max 的池没有任何作用点（设了就得同时设
     * {@code allowCoreThreadTimeOut}，而两个线程不值得回收）。
     *
     * <p>🔴 队列满 → {@code AbortPolicy} → {@code RejectedExecutionException} →
     * {@code CASE_IMPORT_REJECTED}。这是<b>可见的</b>降级：用户手上是那句报错，
     * 不是一个永远转不完的圈。
     *
     * <p>⚠️ 那一刻任务行<b>已经落库了</b>（{@code QlzgCaseImportServiceImpl#execute} 先
     * {@code ensureTask} 再 {@code dispatch}），而它<b>刻意留在 PENDING、不改成 FAILED</b>：
     * PENDING 不是终态，所以用户拿同一个令牌再提交一次会走「非终态 → 再派发一次」那条分支，
     * 自动重试成功。改成 FAILED 就等于把他永久卡在一句「服务器忙」上面 ——
     * 终态的任务不会重跑，唯一出路是重新选一次文件换新令牌。
     * 完整的推理写在 {@code dispatch} 那个 catch 里。
     */
    @Bean("qlzgImportExecutor")
    public ThreadPoolTaskExecutor qlzgImportExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("qlzg-import-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

}
