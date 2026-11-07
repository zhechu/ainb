package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 任务状态：{@code qlzg_task.status}
 *
 * <h3>🔴 {@code status} 与 {@code interrupt_state} 是两列，不是一列</h3>
 * {@code status} 说任务<b>跑到哪了</b>，{@code interrupt_state} 说用户<b>想让它停</b>
 * （NONE / REQUESTED / DRAINING / DONE / ABORT_NOW，§11.18.3，I11 才写）。
 * 合成一列的话，「用户按了停止但当前分片还在跑」这个中间态就无处表达，
 * 而它恰恰是 §11.18.3 纪律 1（「第 7 份让它跑完，不 kill」）存在的那段时间。
 *
 * <h3>🔴 reaper 的判据是 {@code worker_id} + {@code heartbeat_at}，不是 {@code update_time}</h3>
 * §11.18.4 / 测试 #26。{@code update_time} 会被任何一次无关的字段更新刷新，
 * 用它判活会把正在跑的分片误判成死的 —— 多副本下等于把别人正在跑的任务抢过来重跑，
 * 批量出报告时就是<b>重复计费</b>。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgTaskStatusEnum {

    /** 已派发，还没有 worker 抢占 */
    PENDING("PENDING", "待执行"),

    /** 执行中。🔴 必须持续刷 {@code heartbeat_at}，否则会被 reaper 判死 */
    RUNNING("RUNNING", "执行中"),

    /** 成功终态 */
    SUCCESS("SUCCESS", "成功"),

    /**
     * 失败终态。
     *
     * <p>🔴 {@code retry_count} 上限默认 2，超过即标 FAILED，<b>不无限重试</b>（§11.13.3）。
     * 无限重试的形状是「队列里永远有一批跑不动的任务」，而它看起来像系统很忙。
     */
    FAILED("FAILED", "失败"),

    /**
     * 已中断。
     *
     * <p>🔴 优雅停机时标记（§5.7 纪律 5），reaper 清理僵尸 RUNNING 时也标这个而不是 FAILED ——
     * 因为它<b>可续跑</b>，标成 FAILED 会让人以为要重头再来（测试 #26 断言的正是这一点）。
     *
     * <p>⚠️ I1 的 {@link QlzgTaskTypeEnum#EXTRACT} 不会写入本值：
     * 抽取任务不可续跑（重跑就是重新抽一遍，成本相同），停机时留在 RUNNING 由 reaper 转 FAILED。
     * 本值是给 I11 的批量分片用的。
     */
    INTERRUPTED("INTERRUPTED", "已中断"),
    ;

    private final String status;
    private final String description;

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == INTERRUPTED;
    }

    public static QlzgTaskStatusEnum of(String status) {
        for (QlzgTaskStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

}
