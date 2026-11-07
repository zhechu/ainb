package cn.enlev.ainb.module.infra.dal.mysql.metering;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageSnapshotDO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;

/**
 * 存储用量快照 Mapper
 *
 * <h3>🔴 本表「只追加」的说法要精确理解</h3>
 * 它不是「一行写完就再也不碰」，而是「<b>一行 = 一个租户的一个月</b>，当月内每天被
 * {@code StorageSnapshotJob} 累加一次，跨月即冻结」。所以这里<b>有</b>一个 UPDATE，
 * 但它是全表唯一的写入口，且只能由那个 Job 调（方案 §10.1 例外 ②、§11.14.1 判据 2）。
 *
 * <h3>为什么没有 delete</h3>
 * 删掉一行快照 = 抹掉那个月的存储费用。快照表连 {@code deleted} 列都没有，
 * 继承的 {@code deleteById} 打过来是一条真 DELETE，
 * {@link cn.enlev.ainb.module.infra.service.metering.StorageSnapshotService} 因此不暴露任何删除方法。
 *
 * @author 走进新时代
 */
@Mapper
public interface StorageSnapshotMapper extends BaseMapperX<StorageSnapshotDO> {

    /**
     * 取某租户某月的快照行
     *
     * <p>{@code uk_tenant_month(tenant_id, snapshot_month)} 保证至多一行，所以用 {@code selectOne}。
     *
     * <p>⚠️ 租户条件由插件自动拼（{@link StorageSnapshotDO} 没有 {@code @TenantIgnore}），
     * 这里传的 {@code tenantId} 是<b>冗余</b>的一层显式约束 —— 留着它，
     * 是为了让「这条查询到底按不按租户走」在读代码时就是确定的，
     * 不必去翻 {@code AppendOnlyDO} 的注释确认它没被 opt-out。
     */
    default StorageSnapshotDO selectByTenantAndMonth(Long tenantId, String snapshotMonth) {
        return selectOne(new LambdaQueryWrapper<StorageSnapshotDO>()
                .eq(StorageSnapshotDO::getTenantId, tenantId)
                .eq(StorageSnapshotDO::getSnapshotMonth, snapshotMonth));
    }

    /**
     * 幂等地累加当月行
     *
     * <p>🔴 {@code WHERE last_sampled_date <> #{sampleDate}} 是整张表最关键的一句：
     * 同一天不会累加两次，而累加两次的表现是<b>双倍的存储费</b>。
     * UPDATE 在 InnoDB 行锁下重新求值 WHERE，所以即便有两个线程也只有一个能过。
     *
     * <p>🔴 判据用 {@code <>} 而不是 {@code <}：补跑历史某天时 {@code last_sampled_date}
     * 会被写成一个过去的日子，用 {@code <} 的话之后当天的正常采样会被那个日期<b>永久挡住</b>，
     * 而这个月的 GB·月就悄悄少了一天，没有任何一处报错。
     *
     * <p>⚠️ {@code sampled_days} 与 {@code total_gb_month} 是调用方读出来加完再写回的绝对值，
     * 不是 SQL 侧的 {@code col = col + ?}。这在本表是安全的，因为
     * {@code JobHandlerInvoker} 上有 {@code @DisallowConcurrentExecution}，
     * 同一个 JobDetail 不会被并发触发（集群模式下 Quartz 也遵守）——
     * 也就是说上面那个 WHERE 挡的是「重跑」，不是「并发」。
     * 🔴 如果将来把采样搬出这个 Job（例如做成可按租户并行的分片任务），
     * 这两列必须改成 SQL 侧的增量形式，否则会出现丢更新。
     *
     * <p>🔴 刻意用 MP 的 {@code update(entity, wrapper)} 而不是手写 {@code @Update}：
     * {@code by_biz_type} / {@code by_storage_kind} 是 JSON 列，靠 {@code @TableField} 上的
     * {@code JacksonTypeHandler} 序列化。手写注解 SQL 要自己写 {@code typeHandler=}，
     * 而它能否被正确解析取决于 MyBatis 对 {@code javaType} 的推断 —— 换成在 Service 里
     * 先 {@code JsonUtils.toJsonString} 再传 String 也能用，但那样读路径和写路径就用了两套序列化，
     * 而 {@code autoResultMap} 那条注释警告过的正是「typeHandler 静默不生效」。
     * 走 MP 生成的语句，读写用的是同一个 handler。
     *
     * @param patch      要写的字段，<b>必须带上 {@code id}</b>（WHERE 用它）；
     *                   为 {@code null} 的字段不会进 SET（MP 默认 NOT_NULL 策略）
     * @param sampleDate 本次采样对应的自然日
     * @return 受影响行数。0 表示这一天已经采过了，调用方必须把它当成<b>正常</b>而不是失败
     */
    default int accumulateSample(StorageSnapshotDO patch, LocalDate sampleDate) {
        return update(patch, new LambdaQueryWrapper<StorageSnapshotDO>()
                .eq(StorageSnapshotDO::getId, patch.getId())
                .and(w -> w.isNull(StorageSnapshotDO::getLastSampledDate)
                        .or().ne(StorageSnapshotDO::getLastSampledDate, sampleDate)));
    }

}
