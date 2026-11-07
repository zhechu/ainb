package cn.enlev.ainb.module.infra.framework.quartz;

import cn.enlev.ainb.framework.quartz.core.scheduler.SchedulerManager;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.dal.dataobject.job.JobDO;
import cn.enlev.ainb.module.infra.dal.mysql.job.JobMapper;
import cn.enlev.ainb.module.infra.enums.job.JobStatusEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link JobSchedulerSyncRunner} 的测试 —— 钉的是「库里有行、调度器里没有触发器」这个洞的补法
 *
 * <h3>🔴 这个洞的坏处全在【它不报错】</h3>
 * 一行 {@code infra_job} 没有对应的 Quartz 触发器时：管理页面上它照常显示、
 * cron 照常可读、状态照常是「开启」，而它<b>永远不会触发</b>。
 * 没有异常、没有日志、没有 HTTP 错误。实测本仓已经这样躺了至少一条：
 * {@code storageSnapshotJob}（GB·月 计量的唯一生产者，{@code infra_storage_snapshot} 至今全表为空）。
 *
 * <p>所以本类的断言几乎全是 {@code verify(...)}：这个 Runner 的价值不在返回值，
 * 而在它<b>有没有真的去建那个触发器</b>。
 *
 * <h3>🔴 三条纪律里最容易被「优化」掉的是第 ① 条</h3>
 * 「已经有了就一个字都不动」看着像冗余分支 —— 删掉它，代码更短、启动更「彻底」，
 * 而后果是运维在页面上改过的 cron 与参数在<b>下一次重启时被库里的旧值悄悄覆盖回去</b>。
 * 那种回滚不会报错，只会在某天发现「这个任务怎么又按老时间跑了」。
 * {@link #anExistingTriggerIsNeverOverwritten} 就是拦这一手的。
 *
 * @author 走进新时代
 */
public class JobSchedulerSyncRunnerTest extends BaseMockitoUnitTest {

    @Mock
    private JobMapper jobMapper;
    @Mock
    private SchedulerManager schedulerManager;
    @Mock
    private ObjectProvider<Scheduler> schedulerProvider;
    @Mock
    private ApplicationContext applicationContext;
    @Mock
    private Scheduler scheduler;

    @InjectMocks
    private JobSchedulerSyncRunner runner;

    // ========== 夹具 ==========

    private static JobDO job(Long id, String handlerName, Integer status) {
        JobDO row = new JobDO();
        row.setId(id);
        row.setName(handlerName);
        row.setStatus(status);
        row.setHandlerName(handlerName);
        row.setHandlerParam("");
        row.setCronExpression("0 0/10 * * * ?");
        row.setRetryCount(3);
        row.setRetryInterval(60000);
        return row;
    }

    /** 摆好「Quartz 开着、JobDetail 与 Trigger 都不存在、处理器 Bean 在」这个最常见的前提 */
    private void givenNothingIsScheduledYet(String handlerName) throws SchedulerException {
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(false);
        when(scheduler.checkExists(any(TriggerKey.class))).thenReturn(false);
        when(applicationContext.containsBean(handlerName)).thenReturn(true);
    }

    // ========== 用例 ==========

    @Test
    @DisplayName("库里有行、Quartz 里没有 → 补一个触发器，参数逐字取自库里那一行")
    void aRowWithoutATriggerGetsOne() throws Exception {
        givenNothingIsScheduledYet("storageSnapshotJob");
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "storageSnapshotJob", JobStatusEnum.NORMAL.getStatus())));

        runner.run(null);

        verify(schedulerManager).addJob(eq(1L), eq("storageSnapshotJob"), eq(""),
                eq("0 0/10 * * * ?"), eq(3), eq(60000));
        verify(schedulerManager, never()).pauseJob(any());
    }

    @Test
    @DisplayName("🔴 Quartz 里已经有触发器的行【一个字都不动】—— 否则一次重启就回滚了运维的线上调整")
    void anExistingTriggerIsNeverOverwritten() throws Exception {
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);
        when(scheduler.checkExists(any(TriggerKey.class))).thenReturn(true);
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "accessLogCleanJob", JobStatusEnum.NORMAL.getStatus())));

        runner.run(null);

        verifyNoInteractions(schedulerManager);
    }

    @Test
    @DisplayName("🔴 库里写「暂停」的行，补完之后要跟着暂停回去")
    void aStoppedRowIsPausedAfterBeingAdded() throws Exception {
        givenNothingIsScheduledYet("jobLogCleanJob");
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "jobLogCleanJob", JobStatusEnum.STOP.getStatus())));

        runner.run(null);

        // 🔴 顺序要紧：反过来（先暂停再建）建出来的触发器是待触发的，暂停那一下白做了
        InOrder order = inOrder(schedulerManager);
        order.verify(schedulerManager).addJob(eq(1L), eq("jobLogCleanJob"), any(), any(), any(), any());
        order.verify(schedulerManager).pauseJob("jobLogCleanJob");
    }

    @Test
    @DisplayName("🔴 INIT(0) 也要暂停 —— 判据是「不是 NORMAL」，不是「是 STOP」")
    void anInitRowIsPausedToo() throws Exception {
        givenNothingIsScheduledYet("someJob");
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "someJob", JobStatusEnum.INIT.getStatus())));

        runner.run(null);

        verify(schedulerManager).pauseJob("someJob");
    }

    @Test
    @DisplayName("🔴 处理器 Bean 不存在的行跳过 —— 给它建触发器等于每次触发都记一条失败")
    void aRowWhoseHandlerBeanIsGoneIsSkipped() throws Exception {
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(false);
        when(scheduler.checkExists(any(TriggerKey.class))).thenReturn(false);
        when(applicationContext.containsBean("payNotifyJob")).thenReturn(false);
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "payNotifyJob", JobStatusEnum.NORMAL.getStatus())));

        runner.run(null);

        verify(schedulerManager, never()).addJob(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("「有 JobDetail 却没有 Trigger」的残缺状态：先清掉再重建")
    void aDetailWithoutATriggerIsClearedFirst() throws Exception {
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);
        when(scheduler.checkExists(any(TriggerKey.class))).thenReturn(false);
        when(applicationContext.containsBean("brokenJob")).thenReturn(true);
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "brokenJob", JobStatusEnum.NORMAL.getStatus())));

        runner.run(null);

        // 🔴 顺序要紧：addJob 遇到已存在的 JobDetail 会直接抛，于是这一行永远补不上
        InOrder order = inOrder(schedulerManager);
        order.verify(schedulerManager).deleteJob("brokenJob");
        order.verify(schedulerManager).addJob(eq(1L), eq("brokenJob"), any(), any(), any(), any());
    }

    @Test
    @DisplayName("🔴 定时任务被整个关掉时不许让应用起不来，但要大声说它没同步")
    void quartzBeingDisabledIsNotAStartupFailure() {
        when(schedulerProvider.getIfAvailable()).thenReturn(null);

        assertDoesNotThrow(() -> runner.run(null));

        // 没有 Scheduler 时连库都不必查：查了也只能对着结果干瞪眼
        verifyNoInteractions(jobMapper, schedulerManager);
    }

    @Test
    @DisplayName("🔴 一行同步失败不中断其余行 —— 否则排在后面的行静默留在洞里")
    void oneFailingRowDoesNotStopTheOthers() throws Exception {
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(false);
        when(scheduler.checkExists(any(TriggerKey.class))).thenReturn(false);
        when(applicationContext.containsBean(any())).thenReturn(true);
        when(jobMapper.selectList()).thenReturn(List.of(
                job(1L, "jobA", JobStatusEnum.NORMAL.getStatus()),
                job(2L, "jobB", JobStatusEnum.NORMAL.getStatus())));
        doThrow(new SchedulerException("qrtz 表被锁住了"))
                .when(schedulerManager).addJob(eq(1L), eq("jobA"), any(), any(), any(), any());

        assertDoesNotThrow(() -> runner.run(null),
                "启动期抛出去的话，一次数据库抖动就会让整个应用起不来 —— "
                        + "而这个 Runner 补的本来就是「起不来的对立面」");

        verify(schedulerManager).addJob(eq(2L), eq("jobB"), any(), any(), any(), any());
    }

    @Test
    @DisplayName("库是空的：什么也不做，也不报错")
    void anEmptyTableIsANoOp() throws Exception {
        when(schedulerProvider.getIfAvailable()).thenReturn(scheduler);
        when(jobMapper.selectList()).thenReturn(List.of());

        assertDoesNotThrow(() -> runner.run(null));

        verifyNoInteractions(schedulerManager, applicationContext);
    }

    @Test
    @DisplayName("🔴 @Order(30)：必须排在 ResourceMigrateRunner(1) 与 PermissionScanRunner(3) 之后")
    void itRunsAfterTheResourceAndPermissionRunners() {
        Order order = JobSchedulerSyncRunner.class.getAnnotation(Order.class);
        assertEquals(30, order == null ? -1 : order.value(),
                "顺序变了的话，这个 Runner 可能在权限树还没建好的时候就去读 infra_job；"
                        + "而它的 @Order 没有任何一处会报错，只会静默换个时机");
    }

}
