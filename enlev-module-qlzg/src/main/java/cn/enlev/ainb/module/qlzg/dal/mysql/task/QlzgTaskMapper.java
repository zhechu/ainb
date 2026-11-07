package cn.enlev.ainb.module.qlzg.dal.mysql.task;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.task.QlzgTaskDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgTaskStatusEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 作业任务 Mapper
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgTaskMapper extends BaseMapperX<QlzgTaskDO> {

    /**
     * 按幂等键查已有任务
     *
     * <p>🔴 重复派发直接返回已有任务，<b>不新建</b>（§11.13.2 #3，{@code uk_idempotency}）。
     * 用户双击「开始生成」不该产生两份报告、更不该计两次费 ——
     * 而前端禁用按钮<b>不是</b>控制：网络重试、代理重发、用户开两个标签页都绕得过它。
     *
     * <p>🔴 唯一键撞上时抛的是 {@code DuplicateKeyException}，不是本方法返回 null。
     * 所以调用方的正确写法是「先查、查不到再插、插入撞键则再查一次」，
     * 只写前两步的话并发下第二个请求会以一个 500 收场。
     */
    default QlzgTaskDO selectByIdempotencyKey(String idempotencyKey) {
        return selectOne(QlzgTaskDO::getIdempotencyKey, idempotencyKey);
    }

    default List<QlzgTaskDO> selectListByProjectId(Long projectId) {
        return selectList(new LambdaQueryWrapperX<QlzgTaskDO>()
                .eq(QlzgTaskDO::getProjectId, projectId)
                .orderByDesc(QlzgTaskDO::getId));
    }

    /**
     * 🔴 reaper 扫「RUNNING 但心跳超时」的分片（走 {@code idx_status_heartbeat}）
     *
     * <p>🔴 判据是 {@link QlzgTaskDO#getWorkerId()} + {@link QlzgTaskDO#getHeartbeatAt()}，
     * <b>不是 {@code updateTime}</b>（§11.18.4，测试 #26）：
     * {@code updateTime} 会被任何一次无关的字段更新刷新（比如用户改了备注），
     * 用它判活会把<b>正在跑</b>的分片误判成死的，然后 reaper 把它抢过来重跑 ——
     * 两个实例同时写同一份报告。
     *
     * @param deadline 心跳早于这个时刻即视为失联
     */
    default List<QlzgTaskDO> selectStaleRunningList(LocalDateTime deadline) {
        return selectList(new LambdaQueryWrapperX<QlzgTaskDO>()
                .eq(QlzgTaskDO::getStatus, QlzgTaskStatusEnum.RUNNING.getStatus())
                .lt(QlzgTaskDO::getHeartbeatAt, deadline));
    }

    /**
     * 🔴 DB CAS 抢占分片（§11.13.2 #1）
     *
     * <p>{@code UPDATE ... SET worker_id = ?, status = 'RUNNING', heartbeat_at = now()
     * WHERE id = ? AND worker_id IS NULL} —— 影响行数为 1 才算抢到。
     *
     * <p>🔴 不用分布式锁：锁会过期，而<b>过期的锁 + 还在跑的任务</b> = 两个实例同时写一份报告。
     * 数据库的一行只有一个更新者能拿到，这个性质不会过期。
     *
     * <p>⚠️ 调用方<b>必须检查返回的影响行数</b>。返回 0 表示已被别人抢走，
     * 此时继续跑就是并发写同一份报告 —— 而这一步不会有任何报错。
     */
    default int claimTask(Long id, String workerId, LocalDateTime now) {
        QlzgTaskDO update = new QlzgTaskDO();
        update.setWorkerId(workerId);
        update.setStatus(QlzgTaskStatusEnum.RUNNING.getStatus());
        update.setStartedAt(now);
        update.setHeartbeatAt(now);
        return update(update, new LambdaQueryWrapperX<QlzgTaskDO>()
                .eq(QlzgTaskDO::getId, id)
                .isNull(QlzgTaskDO::getWorkerId));
    }

    /**
     * 刷心跳
     *
     * <p>🔴 只更新 {@code heartbeat_at} 一列。刻意<b>不用</b> {@code updateById(DO)}：
     * 那会把 DO 上所有非 null 字段一起写回去，
     * 于是「刷心跳」这个高频动作会顺手覆盖 {@code progress}、甚至覆盖
     * 另一个线程刚写进去的 {@code interrupt_state}。
     */
    default int updateHeartbeat(Long id, String workerId, LocalDateTime now) {
        QlzgTaskDO update = new QlzgTaskDO();
        update.setHeartbeatAt(now);
        return update(update, new LambdaQueryWrapperX<QlzgTaskDO>()
                .eq(QlzgTaskDO::getId, id)
                // 🔴 带上 worker_id：实例 A 的分片被 reaper 判死、由实例 B 抢走之后，
                //    A 若还在跑（GC 停顿、网络分区），它的心跳不该再把 B 的判活信息刷乱
                .eq(QlzgTaskDO::getWorkerId, workerId));
    }

    /**
     * 🔴 释放抢占：把 {@code worker_id} 写回 NULL
     *
     * <h3>为什么必须有这一步</h3>
     * {@link #claimTask} 的条件是 {@code worker_id IS NULL}。一个<b>失败</b>的任务
     * 若把 {@code worker_id} 留在行上，它就<b>永远</b>抢不动了 ——
     * 「重新抽取」点下去，任务停在 {@code FAILED}，资料面板显示「抽取失败」，
     * 而日志里连一条 WARN 都没有（{@code claimTask} 返回 0 是<b>正常</b>的并发结果）。
     * 这类故障的表现是「重试按钮点了没反应」，几乎不可能被复现出来。
     *
     * <p>🔴 reaper（I6）判死一个失联的 RUNNING 分片时走的也是这一步：
     * 先释放、再由新 worker 抢。
     *
     * <h3>🔴 用 {@code LambdaUpdateWrapper.set(..., null)}，不能用 {@code updateById}</h3>
     * MP 默认的字段策略是 NOT_NULL，{@code updateById} <b>写不进 SQL NULL</b> ——
     * 它会把 {@code worker_id} 从 UPDATE 列表里整个剔掉，于是「释放」变成一个空操作，
     * 而且返回的影响行数是 1（其他列确实更新了），看不出来它没生效。
     *
     * @param id       任务编号
     * @param workerId 当前持有者。🔴 带上它是为了防止「已被别人抢走的任务被我释放掉」
     * @return 影响行数，0 表示这个任务已经不属于本 worker
     */
    default int releaseWorker(Long id, String workerId) {
        return update(null, new LambdaUpdateWrapper<QlzgTaskDO>()
                .set(QlzgTaskDO::getWorkerId, null)
                .eq(QlzgTaskDO::getId, id)
                .eq(QlzgTaskDO::getWorkerId, workerId));
    }

}
