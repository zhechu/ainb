package cn.enlev.ainb.module.infra.service.metering;

import lombok.Data;

import java.time.LocalDate;

/**
 * 下行流量对账 Service —— 方案 §1.9 第三步之二 ①～⑤ 的实现
 *
 * <h3>它把「意图」变成「实测」，这是全仓唯一一处会改计量流水的地方</h3>
 * presign 签发时记下的 {@code bytes} 是<b>文件总大小</b>，不是<b>实际发出了多少</b>：
 * Range 请求只取前 1 MB、浏览器预加载后取消、签了 20 个 URL 只点开 3 个 ——
 * 三种都让意图值大于真实值。按意图值出账就是<b>系统性多收钱</b>，而客户手上那份
 * OSS 账单会立刻把这件事揭穿（§11.14.1「对账的完整不等式」）。
 *
 * <h3>🔴 「日志拿没拿到」决定了两条<b>相反</b>的处置路径，这是本 Service 最重要的一条</h3>
 * <ul>
 *   <li>{@code available=false}（拿不到）→ <b>什么都不动</b>，意图行保持 INTENT，账单标「暂估」。
 *       这是 §1.9 第三步之二 ⑤ 的原话，也是<b>可逆</b>的：日志到位后重跑一次就对上了。</li>
 *   <li>{@code available=true}（拿到了）→ 当天每一条意图行都要落地：
 *       日志里有的按实测字节回填，<b>日志里没有的按 0 回填</b>（③，测试 #35 ③），
 *       两者的 {@code meter_kind} 都置为 RECONCILED。🔴 <b>不可逆</b>：
 *       回填的 UPDATE 带 {@code WHERE meter_kind='INTENT'}，已经确认的行改不动，
 *       所以「把一次导出失败误判成『当天没人下载』」会把一整天的下行流量清零且无法重跑修回。</li>
 * </ul>
 *
 * <p>⚠️ 于是 ⑤ 与 ③ 并不矛盾，它们的分野是<b>日志可用性</b>，而那个判断刻意做得偏保守、
 * 且被推到 {@link FileAccessLogSource} 那一侧（见 {@code LocalDirFileAccessLogSource} 的类注释）。
 * 本 Service 只负责「拿到之后就照实算」，不再自己猜。
 *
 * @author 走进新时代
 */
public interface FileUsageReconcileService {

    /**
     * 对账某一天
     *
     * <p>🔴 <b>不开事务</b>：当天可能有几万条意图行，逐行 UPDATE 各自独立提交。
     * 这样做是对的，因为每一条 UPDATE 都带 {@code WHERE meter_kind='INTENT'} ——
     * 中途挂掉只会留下「对了一半」，而重跑会把剩下的一半补上，不会重复计账。
     * 反过来，包一个大事务的后果是几万行的行锁一直握着，而它跑在凌晨、
     * 旁边还有 {@code storageSnapshotJob} 在扫全表。
     *
     * <p>⚠️ 调用方（{@code FileUsageReconcileJob}）负责保证<b>跨租户</b>执行：
     * {@code infra_file_usage_log} 受租户插件拦截，而对象存储的访问日志里<b>没有租户维度</b>，
     * 逐租户跑等于把同一份日志解析 N 遍、还让孤儿行没法归因。
     *
     * @param day 对账日，🔴 必须是<b>今天之前</b>的日子（由 Job 校验，理由见那里）
     * @return 本次对账的摘要，恒不为 null。即使 {@code available=false} 也返回一个
     *         说清了原因的结果，而不是一行日志都不留
     */
    ReconcileResult reconcileDay(LocalDate day);

    /**
     * 一天的对账摘要
     *
     * <p>🔴 它同时是<b>判据 5 的运行期指标来源</b>：「T-2 日之前的 INTENT 行，
     * RECONCILED 比例必须 ≥ 95%」不是测试、是日监控（§11.14.1 判据 5 的原话），
     * 而 {@link #reconciledRate} 就是那个比例的分子分母。低于阈值意味着
     * 「OSS 日志没拉到 / presign_id 丢了，<b>账单不可信</b>」。
     *
     * <p>⚠️ 字段刻意多于「成功 / 失败」两个：对账是一次<b>不可逆</b>的写入，
     * 出问题时运维唯一能看见的就是这份摘要（它进 {@code infra_job_log.result}）。
     * 只留一个总数的话，「清零了 3000 行」与「回填了 3000 行」在日志里长得一模一样。
     */
    @Data
    class ReconcileResult {

        /** 对账日 */
        private LocalDate day;

        /** 🔴 日志到底拿没拿到。false 时下面所有计数都是 0，因为一行都没动 */
        private boolean available;

        /** {@code available=false} 的原因，原样来自 {@link FileAccessLogSource} */
        private String reason;

        /** 日志里解析出来的记录条数（含非 2xx） */
        private int logEntries;

        /** 其中非 2xx 的条数。🔴 一批 403 正是签名 URL 过期后被继续转发的样子 */
        private int nonBillableHits;

        /** 当天待对账的意图行数，即判据 5 那个比例的<b>分母</b> */
        private int intentRows;

        /** 真的被改成 RECONCILED 的行数，即判据 5 那个比例的<b>分子</b> */
        private int reconciled;

        /** 上面那些行的 {@code actual_bytes} 之和 */
        private long reconciledBytes;

        /** 其中回填成 <b>0</b> 的行数（含下面 {@link #unmatched} 那一类） */
        private int zeroed;

        /**
         * 🔴 其中「签发了、但日志里压根没有这一号」的行数（测试 #35 ③）
         *
         * <p>与 {@link #zeroed} 分开数是因为两者含义相反：{@code zeroed} 里另一部分是
         * 「日志里有这一号，但状态码全是 403」—— 那是 URL 被拒，不是没人下载
         */
        private int unmatched;

        /**
         * UPDATE 返回 0 的行数 —— 不是错误，别重试
         *
         * <p>🔴 只有在「SELECT 与 UPDATE 之间这一行被别的进程对掉了」时才会非零，
         * 典型是运维手工补对与凌晨调度撞在一起。<b>串行补跑不会走到这里</b>：
         * {@code selectListForReconcile} 自己就带 {@code meter_kind='INTENT'}，
         * 上一趟确认过的行根本不会被捞出来（{@code FileUsageReconcileServiceImplTest}
         * 的 {@code rerunCannotUndoWhatTheFirstRunWrote} 钉的是那一条）。
         * 两者共用同一个机制 —— UPDATE 的 WHERE 里那句 {@code meter_kind='INTENT'}，
         * 它由 {@code updateGatingLivesInTheSqlItself} 直接在 Mapper 层验。
         */
        private int notChanged;

        /**
         * 回填时抛异常的行数
         *
         * <p>🔴 一行失败<b>不中断</b>其余行：这几万条 UPDATE 各自独立提交，
         * 中断的代价是「后面所有行都得等下一次补跑」，而它们本来可以在这一趟里对完。
         * 第一行失败打 ERROR（带栈），其余只计数 —— 数据库真挂了的话，
         * 逐行打几万条栈会把 job_log 撑爆，反而看不见第一句
         */
        private int failed;

        /**
         * 🔴 同一个 {@code presign_id} 被用了两次以上的号数
         *
         * <p>一次一签是 §1.9 的口径，而签名 URL 是<b>无状态</b>的、服务端无法吊销，
         * 所以「第二次使用被拒」这件事只能由对象存储按 TTL 拒（过期即 403），
         * 我们能做的是<b>在 TTL 内被重复使用时把它数出来并 WARN</b>。
         * 字节照实累加 —— 流量是真的发生了，不能因为「不该被转发」就白送
         */
        private int reused;

        /** 日志里带了号、但不在当天意图行里的号数。🔴 其中大部分是正常的（见下） */
        private int knownElsewhere;

        /** 准备落孤儿表的候选行数（去重与限流之前） */
        private int orphanCandidates;

        /** 真的插进 {@code infra_file_usage_orphan} 的行数 */
        private int orphanInserted;

        /** 因自然键重复而跳过的（补跑同一天） */
        private int orphanDuplicate;

        /** 因当天孤儿行已达上界而放弃的。🔴 放弃的是<b>落库</b>，不是告警：摘要里仍然有数 */
        private int orphanOverCap;

        /**
         * 🔴 对账完成率 = {@code reconciled / intentRows}；{@code intentRows} 为 0 时取 1.0
         *
         * <p>「当天一条意图行都没有」= 没什么要对的 = 完成了，而不是「对不上」。
         * 若这里取 0.0，判据 5 的告警会在每一个安静的日子里响一次，
         * 而一条天天响的告警等于没有告警
         */
        private double reconciledRate;

    }

}
