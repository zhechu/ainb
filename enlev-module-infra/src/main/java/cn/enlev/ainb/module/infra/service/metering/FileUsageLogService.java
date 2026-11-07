package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * 文件流量与转换计量 Service —— 🔴 全仓唯一往 {@code infra_file_usage_log} 写入的入口
 *
 * <h3>这就是 B6 的修法</h3>
 * B6 说的是「无任何针对文件访问的拦截器 / AOP → 没有采集点」。
 * 🔴 但修它<b>不是</b>去加一个拦截器：方案 §1.9 的整个方向是把文件流量从服务端中转
 * 改成 presign 直传直下，而拦截器只能看见<b>过堆</b>的那部分流量 ——
 * 也就是说，拦截器恰好看不见主路径。照着 B6 的字面去加 AOP，
 * 会得到一个「上线即失效」的采集点，而且它确实在跑、确实有日志，看起来像在工作。
 *
 * <p>真正的采集点是这个 Service：谁动了文件，谁就在同一个事务里调一次
 * {@link #createUsageLog}。各个具体调用点随功能落地
 * （§11.14 自己的标题就是「I1 埋点 / I6 直传直下与对账」）。
 *
 * <h3>🔴 这个接口只有一处写入例外，且方法名里必须带 {@code reconcile}</h3>
 * 方案 §10.8 的原话是「Service 层不提供 update / delete 方法——
 * 不是『约定不要调』，是<b>根本没有这个方法</b>」。
 * 客户对账单有异议时，必须能拿出「当时就是这么记的」。
 *
 * <p>那个例外现在落地了：{@link #reconcileActualBytes} 是<b>全表唯一的 UPDATE</b>，
 * 由 {@code FileUsageReconcileJob} 回填 {@code actual_bytes} / {@code meter_kind}
 * （§1.9 第三步之二 ③）。方法名里带 {@code reconcile} 不是命名习惯，
 * 是为了让 §11.14.1 判据 2 的 grep（「除对账 Job 外全仓不得写这两列」）能把它单独拎出来。
 *
 * <p>⚠️ 另两个 {@code listXxx} 是<b>只读</b>的，且只服务于对账：
 * 「对账 Job 不许绕过 Service 直接注入 Mapper」这件事靠
 * {@code MeteringAppendOnlyGuardTest} 的引用白名单守着，
 * 而白名单要能一直只有一项 Service，前提就是 Service 把对账要读的东西都提供出来。
 *
 * @author 走进新时代
 */
public interface FileUsageLogService {

    /**
     * 记一条计量流水
     *
     * <p>🔴 <b>不吞异常、不开新事务</b>。方案 §11.14.1 的纪律 ① 要求计量与业务
     * 在同一个事务里：计量失败就让业务一起回滚。
     * 听起来激进，但反过来更糟 —— 「先成功后补记」意味着补记失败的那部分用量
     * <b>永久免费</b>，而且没有任何痕迹说明它曾经发生过。
     * 一次因数据库抖动而失败的上传，用户可以重试；一笔悄悄漏记的流量，谁都找不回来。
     *
     * <p>⚠️ 因此调用方在<b>失败</b>路径上记 {@code status = 1} 的流水时要注意：
     * 此时业务事务往往已经标记为 rollback-only，这条流水会跟着一起回滚。
     * 失败也要记（失败率飙升本身是安全信号，见 {@link FileUsageLogDO}），
     * 所以那种场景要由调用方自己开新事务，而不是在这里偷偷开 ——
     * 一旦这里变成 {@code REQUIRES_NEW}，纪律 ① 就在最要紧的成功路径上失效了。
     *
     * @param usageLog 调用方填它知道的部分。以下字段由本方法接管，传了也会被覆盖：
     *                 {@code id} / {@code creator} / {@code createTime} / {@code updater}；
     *                 {@code tenantId} 只在为 {@code null} 时由租户插件补，
     *                 🔴 分享链接那种没有登录态的访问必须由调用方显式填，
     *                 否则 {@code tenant_id NOT NULL} 会在插入时报错（这是好事，
     *                 比静默落一行无主账单好）
     * @return 新行的编号
     */
    Long createUsageLog(FileUsageLogDO usageLog);

    /**
     * 取某一天<b>待对账</b>的意图行（{@code meter_kind='INTENT'} 且 {@code presign_id} 非空）
     *
     * <p>🔴 只读，且只给对账用。判据 5 要求「T-2 日之前的 INTENT 行，RECONCILED 比例 ≥ 95%」，
     * 那个比例的分母就是这里返回的行数。
     *
     * @param day 对账日（按 {@code create_time} 落在 {@code [day 00:00, day+1 00:00)} 计）
     * @return 意图行清单，可能为空。为空有两种截然不同的含义（当天没签发 / 已经全对完了），
     *         区分它们是对账 Job 的职责，不是这里的
     */
    List<FileUsageLogDO> listIntentForReconcile(LocalDate day);

    /**
     * 按 presign 号反查流水行 —— 把「日志里的号对不上」分成三类
     *
     * <p>🔴 只读。这一步是 {@code infra_file_usage_orphan} <b>能不能当安全告警用</b>的关键：
     * 对不上可能是「我们从来没签发过」（真告警）、「别的日子签发的」（跨天下载，正常）、
     * 或「已经对过账了」（补跑，正常）。三种都当孤儿塞进去，后两种会把第一种淹掉。
     *
     * @param presignIds 待查的号，🔴 调用方必须保证非空且已去重，并自己分批
     *                   （空集合会让 MyBatis-Plus 生成 {@code IN ()}）
     * @return 命中的行，可能为空
     */
    List<FileUsageLogDO> listByPresignIds(Collection<String> presignIds);

    /**
     * 🔴 对账回填真实字节数 —— 全表唯一的 UPDATE
     *
     * <p>把 {@code actual_bytes} 写成日志里的实测值、{@code meter_kind} 从 INTENT 置为 RECONCILED，
     * 并把 {@code updater} 写成 {@link FileUsageLogDO#UPDATER_RECONCILE_JOB}
     * （{@code AppendOnlyDO} 承诺过「updater ≠ creator 的行就是对账动过的行」）。
     *
     * <p>🔴 WHERE 带 {@code meter_kind='INTENT'}，所以<b>已经对过账的行改不动</b>。
     * 这条约束有一个必须知道的运维代价：正因为改不动，
     * 「把一次日志导出失败误判成『当天没人下载』」是<b>不可逆</b>的 ——
     * 那批行的 {@code actual_bytes} 已经是 0，重跑对账一条都救不回来。
     * 所以「日志到底拿没拿到」的判断被推到了 {@link FileAccessLogSource} 那一侧，
     * 并且刻意做得偏保守（见 {@code LocalDirFileAccessLogSource} 的类注释）。
     *
     * @param id          流水行编号
     * @param actualBytes 日志里的真实字节数。🔴 <b>签发了但日志里没有</b>的那一类填 0，
     *                    不是保留意图值（测试 #35 ③）：意图值是文件总大小，
     *                    而「签了 20 个 URL 只点开 3 个」按意图值收钱就是系统性多收
     * @return {@code true} 表示这一行确实被改了；{@code false} 表示它已经不是 INTENT
     *         （补跑 / 并发）。🔴 <b>{@code false} 不是错误</b>，调用方要把它数进摘要，
     *         不要当成失败去重试
     */
    boolean reconcileActualBytes(Long id, long actualBytes);

}
