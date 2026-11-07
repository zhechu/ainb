package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.hutool.core.util.StrUtil;

import java.util.UUID;

/**
 * {@code qlzg_task.worker_id} 的<b>唯一</b>构造处
 *
 * <h3>🔴 为什么要抽出来，而不是每个 Service 各写一份</h3>
 * 这一列是 {@code varchar(64)}，而它的值要参与两条 SQL 的 {@code WHERE}：
 * {@code QlzgTaskMapper#updateHeartbeat} 与 {@code QlzgTaskMapper#releaseWorker}。
 * 超长时 MySQL 在非严格模式下<b>静默截断</b>，于是存进去的是前 64 个字符，
 * 而 Java 手里那个 {@code workerId} 变量仍是完整的 ——
 * 两条 {@code WHERE worker_id = ?} <b>永远匹配不上</b>。
 *
 * <p>🔴 后果是任务被<b>永久占住</b>：{@code claimTask} 的条件是 {@code worker_id IS NULL}，
 * 释放不掉就再也抢不动。表现是「重试按钮点了没反应」，
 * 状态停在 {@code FAILED}，日志里<b>连一条 WARN 都没有</b>
 * （{@code claimTask} 返回 0 是正常的并发结果，没人会为它记日志）。
 * 这类故障几乎不可能被复现出来，只能靠一开始就把长度钉住。
 *
 * <p>而「拼一个 worker_id」这件事现在有<b>两个</b>调用方（正文抽取、Excel 批量导入），
 * 将来还有批量生成的分片。各写一份的话，某一份换了拼法
 * （比如把 {@code pid@host} 加回来 —— 一个很自然的「让它更可诊断」的改动）
 * 就会在容器里顶到 64。放在一处，改的时候能看见全部调用方。
 *
 * <h3>🔴 为什么用 {@code UUID} 前 8 位而不是 {@code pid@host}</h3>
 * {@code ManagementFactory.getRuntimeMXBean().getName()} 给的是 {@code pid@host}，
 * 主机名在容器里可能是 63 个字符的 FQDN，加上线程名必然超 64。
 * 而 {@code worker_id} 的用途是<b>区分实例</b>，不是给人读的 ——
 * 排障时按 {@code heartbeat_at} 找到那一行，再去看那台机器的日志，
 * 不需要 id 本身就写着机器名。
 *
 * <h3>⚠️ 每次 JVM 启动换一个 {@code INSTANCE_ID}，这是对的</h3>
 * 上一个进程崩掉时留在行上的 {@code worker_id} 就<b>必然</b>与新进程的不同，
 * 于是「抢不动是不是因为占着它的人已经死了」这个判断
 * （{@code QlzgMaterialExtractServiceImpl#isBlockedByDeadWorker}）不会把
 * 新进程自己刚抢到的任务误判成历史残留。
 * 反过来，若 {@code INSTANCE_ID} 是稳定值（比如从配置文件读一个实例名），
 * 重启后新旧进程的 worker_id 相同，一次崩溃留下的行看起来就像「我自己正在跑」。
 *
 * @author 走进新时代
 */
public final class QlzgWorkerIds {

    /**
     * 本 JVM 的实例标识。8 位十六进制，约 43 亿个取值
     *
     * <p>⚠️ 生日碰撞在<b>几十个实例</b>的量级下概率可以忽略，
     * 而真撞上了的后果也只是「两个实例的 worker_id 相同」——
     * 那退化成没有实例标识的状态，{@code claimTask} 的 CAS 仍然按行保护，不会双写。
     */
    private static final String INSTANCE_ID =
            UUID.randomUUID().toString().replace("-", "").substring(0, 8);

    /**
     * {@code worker_id} 的长度上限，与 DDL 的 {@code varchar(64)} 逐字对应
     */
    private static final int MAX_LENGTH = 64;

    private QlzgWorkerIds() {
    }

    /**
     * 当前实例 + 当前线程的标识，<b>保证不超过 64 个字符</b>
     *
     * <p>🔴 带线程名是为了排障：一个实例上可能同时跑着 2 个抽取工人 + 2 个导入工人，
     * 光有实例标识分不出是哪一个线程占着这一行。
     * 线程名前缀（{@code qlzg-extract-} / {@code qlzg-import-}）本身就说明了是哪条业务线。
     *
     * <p>⚠️ {@link StrUtil#maxLength} 是<b>截断</b>不是抛错：截断之后这一列仍能用于
     * 「区分实例」（前 8 位是实例标识，一定保得住），只是丢掉了线程名的尾巴。
     * 抛错的话一次线程名过长就让整条抽取 / 导入失败 —— 那是拿一个诊断信息的完整性
     * 去换业务功能的可用性，方向反了。
     */
    public static String current() {
        return StrUtil.maxLength(INSTANCE_ID + ":" + Thread.currentThread().getName(), MAX_LENGTH);
    }

}
