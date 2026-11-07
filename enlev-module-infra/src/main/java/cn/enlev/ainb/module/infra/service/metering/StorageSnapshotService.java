package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageSnapshotDO;

import java.time.LocalDate;

/**
 * 存储用量快照 Service —— GB·月的唯一生产者
 *
 * <h3>🔴 每日采样 + 月末积分，不是月末采一次</h3>
 * V4 写的是「Quartz 月末 Job 聚合 {@code SUM(infra_file.size)}」，那个口径<b>可以被规避</b>：
 * 1 号传 1 TB、30 号删掉，按月末口径这份存储一分钱不收，而客户确实占用了一整个月的容量。
 * V5 改成每日采样、在当月行上累加（方案 §10.8「存储量口径」）。
 *
 * <p>存储是私有化客户<b>唯一真正持续的费用</b>（报告法定保留 30 年，是长期负债），
 * 所以这一列的口径错了不是少赚一点，是整条商业模式算错。
 *
 * @author 走进新时代
 */
public interface StorageSnapshotService {

    /**
     * 为<b>当前租户</b>采样某一天
     *
     * <p>🔴 幂等：同一天重复调用不会产生第二次累加，直接返回 {@code false}。
     * 判据是 {@code last_sampled_date}，见
     * {@link StorageSnapshotDO#getLastSampledDate()}。
     *
     * <p>🔴 调用方必须已经设好租户上下文（{@code TenantUtils.execute(tenantId, ...)}）。
     * 定时任务线程上默认<b>没有</b>当前租户，不设的话这里会抛
     * 「租户编号不存在」——那是好事，比静默采到某一个租户头上好。
     *
     * @param date 采样对应的<b>自然日</b>。补跑历史时传那个历史日期，
     *             🔴 不要传 {@code now()}：月份是按它算出来的，
     *             月初补跑上月末的数据会把量记到新账期上
     * @return {@code true} 表示这次真的采了；{@code false} 表示这一天已经采过、本次什么都没做
     */
    boolean sampleDaily(LocalDate date);

    /**
     * 取当前租户某月的快照行
     *
     * <p>🔴 出账前必须先自检 {@code sampled_days} 是否等于当月天数：
     * 少了就是 Job 漏跑，必须补齐或按比例折算，<b>不能当成 0 存储出账</b>（方案 §10.8）。
     * 这个自检放在出账侧而不是这里，因为只有出账那一刻才知道「这个月的数够不够用」。
     *
     * @param snapshotMonth 形如 {@code 2026-10}
     * @return 快照行；{@code null} 表示这个月从没采过样
     */
    StorageSnapshotDO getSnapshot(String snapshotMonth);

}
