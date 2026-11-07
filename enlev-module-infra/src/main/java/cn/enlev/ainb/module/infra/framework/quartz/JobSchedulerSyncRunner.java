package cn.enlev.ainb.module.infra.framework.quartz;

import cn.enlev.ainb.framework.quartz.core.scheduler.SchedulerManager;
import cn.enlev.ainb.module.infra.dal.dataobject.job.JobDO;
import cn.enlev.ainb.module.infra.dal.mysql.job.JobMapper;
import cn.enlev.ainb.module.infra.enums.job.JobStatusEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 启动期把 {@code infra_job} 的行同步进 Quartz —— 补上「库里有行、调度器里没有触发器」这个洞
 *
 * <h3>🔴 这个洞是真实存在的，不是假想</h3>
 * Quartz 的 {@code JobDetail} 与 {@code Trigger} <b>只</b>由 {@code JobServiceImpl} 经
 * {@link SchedulerManager} 创建，启动时没有任何一处会把 {@code infra_job} 的行灌进调度器。
 * 于是「往 {@code infra_job} 里插一行」这件事，在库里看着是一条配好的任务、
 * 在「基础设施 → 定时任务」页面上也<b>照常显示</b>，而它<b>永远不会触发</b>。
 *
 * <p>实测（2026-11-03，本地库）：{@code storageSnapshotJob} 就是这么一条 ——
 * 类写好了、{@code @Component} 也注册了，而 {@code infra_job} 里没有它的行，
 * {@code qrtz_triggers} 里更没有。后果是 <b>GB·月 计量从来没有任何一天的采样</b>，
 * {@code infra_storage_snapshot} 全表为空，而出账要靠它。全程 200、无异常、无日志。
 *
 * <p>🔴 同一个洞会立刻砸到本次新加的 {@code filePhysicalDeleteJob} 上：
 * 那个 Job 是「先逻辑删、延迟窗口后物删」的后半截，它不跑的表现是
 * <b>删掉的文件的字节永远留在桶里</b> —— 存储账单一直涨，而库里的行早已被逻辑删，
 * 连 {@code FileMapper#selectOrphanCount} 那条 WARN 都数不到它们（它只数 {@code deleted = 0}）。
 *
 * <h3>同步的三条纪律</h3>
 * <ol>
 *   <li><b>只补不覆盖</b>：Quartz 里已经有触发器的行一个字都不动。
 *       运维在页面上改过 cron、改过参数，那些改动<b>只</b>存在 Quartz 侧
 *       （{@code JobServiceImpl#updateJob} 会同时写两边，但手工改库不会），
 *       拿库里的值覆盖回去等于悄悄回滚一次线上调整。</li>
 *   <li><b>补完要把状态调回库里写的那个</b>：{@code addJob} 建出来的触发器是<b>待触发</b>的，
 *       而库里 {@code status = 2} 是「暂停」。不跟着 {@code pauseJob} 一下，
 *       一个运维明确停掉的任务会在下次重启后自己跑起来。</li>
 *   <li><b>处理器 Bean 不存在的行跳过并 WARN</b>：模块被删掉之后残留的任务行还在库里
 *       （本仓删过支付 / 商城 / CRM 等一整批模块）。给它建触发器的结果是
 *       每一次触发都在 {@code infra_job_log} 里记一条「找不到 Bean」的失败 ——
 *       那不是同步，那是造噪音。</li>
 * </ol>
 *
 * <h3>为什么失败不许让应用起不来</h3>
 * Quartz 可以被整个关掉（{@code EnlevQuartzAutoConfiguration} 在没有 {@code Scheduler} Bean 时
 * 造的是一个 {@code scheduler == null} 的 {@link SchedulerManager}，调用它就抛
 * 「定时任务 - 已禁用」）。那种部署形态下本 Runner 该做的只有一件事：说清楚它没同步，然后让开。
 * 🔴 反过来，同步失败也<b>不能</b>静默 —— 一次静默失败就回到了上面那个洞。
 *
 * @author 走进新时代
 */
@Slf4j
@Component
@Order(30)
public class JobSchedulerSyncRunner implements ApplicationRunner {

    @Resource
    private JobMapper jobMapper;

    @Resource
    private SchedulerManager schedulerManager;

    /**
     * 🔴 用 {@link ObjectProvider}：Quartz 被关掉时容器里没有 {@code Scheduler} Bean，
     * 直接 {@code @Resource} 会让应用起不来 —— 而「关掉定时任务」是一种合法部署形态，
     * 不该因为它而启动失败
     */
    @Resource
    private ObjectProvider<Scheduler> schedulerProvider;

    @Resource
    private ApplicationContext applicationContext;

    @Override
    public void run(ApplicationArguments args) {
        Scheduler scheduler = schedulerProvider.getIfAvailable();
        if (scheduler == null) {
            log.warn("[run][定时任务已禁用（容器里没有 Scheduler Bean），跳过 infra_job → Quartz 的同步。"
                    + "🔴 这意味着 infra_job 里的每一行都不会被触发，包括文件延迟物理删除与存储每日采样]");
            return;
        }
        List<JobDO> jobs = jobMapper.selectList();
        List<String> added = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (JobDO job : jobs) {
            try {
                if (syncOne(scheduler, job, added)) {
                    continue;
                }
                skipped.add(job.getHandlerName());
            } catch (Exception ex) {
                // 🔴 一个任务同步失败不能中断其余任务：中断的后果是排在后面的行静默留在洞里，
                //    而错误信息只提最后那一个（与 StorageSnapshotJob 的逐租户处置同一条纪律）
                log.error("[run][任务({}/{}) 同步进 Quartz 失败]", job.getId(), job.getHandlerName(), ex);
                skipped.add(job.getHandlerName() + "（失败）");
            }
        }
        if (!added.isEmpty()) {
            log.warn("[run][🔴 补建了 {} 个 Quartz 触发器：{}。这些行此前在库里有、调度器里没有，"
                            + "也就是【配好了但从来没跑过】。请确认它们的 status 与 cron 是想要的]",
                    added.size(), added);
        }
        if (!skipped.isEmpty()) {
            log.warn("[run][跳过 {} 个任务（处理器 Bean 不存在或同步失败）：{}]", skipped.size(), skipped);
        }
        if (added.isEmpty() && skipped.isEmpty()) {
            log.info("[run][infra_job 的 {} 行与 Quartz 一致，无需同步]", jobs.size());
        }
    }

    /**
     * 同步一行
     *
     * @return {@code true} 表示这一行已经处理完（本来就有、或者刚补上）；
     *         {@code false} 表示<b>刻意跳过</b>，调用方要把它记进摘要
     */
    private boolean syncOne(Scheduler scheduler, JobDO job, List<String> added) throws Exception {
        String handlerName = job.getHandlerName();
        JobKey jobKey = new JobKey(handlerName);
        TriggerKey triggerKey = new TriggerKey(handlerName);
        boolean detailExists = scheduler.checkExists(jobKey);
        boolean triggerExists = scheduler.checkExists(triggerKey);
        if (detailExists && triggerExists) {
            return true; // 纪律 ①：已经有了就一个字都不动
        }

        // 🔴 处理器 Bean 不在就先别建触发器（纪律 ③）
        if (!applicationContext.containsBean(handlerName)) {
            log.warn("[syncOne][任务({}/{}) 的处理器 Bean 不存在，跳过 —— 建了触发器也只会在每次触发时"
                    + "记一条「找不到 Bean」的失败]", job.getId(), handlerName);
            return false;
        }

        // 「detail 在、trigger 不在」是一种残缺状态（部分恢复的 dump 会造出它）：
        // 这个任务同样永远不会触发，而 addJob 会因为 detail 已存在直接抛。先清干净再补
        if (detailExists) {
            log.warn("[syncOne][任务({}/{}) 在 Quartz 里有 JobDetail 却没有 Trigger，先清掉再重建]",
                    job.getId(), handlerName);
            schedulerManager.deleteJob(handlerName);
        }
        schedulerManager.addJob(job.getId(), handlerName, job.getHandlerParam(), job.getCronExpression(),
                job.getRetryCount(), job.getRetryInterval());
        // 纪律 ②：addJob 建出来的是待触发状态，库里写「暂停」就要跟着暂停回去
        if (!JobStatusEnum.NORMAL.getStatus().equals(job.getStatus())) {
            schedulerManager.pauseJob(handlerName);
        }
        added.add(handlerName + "（status=" + job.getStatus() + ", cron=" + job.getCronExpression() + "）");
        return true;
    }

}
