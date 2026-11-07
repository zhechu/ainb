package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 「只追加」计量表的基类：{@code infra_file_usage_log} 与 {@code infra_storage_snapshot}。
 *
 * <h3>🔴 它存在的唯一理由是「结构上不可能有 update_time 与 deleted」</h3>
 * 方案 §10.1 例外 ② 规定这两张表<b>没有</b> {@code update_time} / {@code deleted}，
 * §11.14.1 纪律 3 进一步要求 Service 层<b>根本没有</b> update / delete 方法——
 * 「不是约定不要调，是根本没有这个方法」。
 *
 * <p>但框架的 {@code BaseDO} 一定带着这两列（还有 {@code @TableLogic}），而 MyBatis-Plus 按
 * 实体字段生成 SQL：继承了 {@code BaseDO} 却建一张没有 {@code deleted} 列的表，
 * 结果是<b>每一条 SELECT 都多一个 {@code WHERE deleted=0}</b>，直接报 Unknown column。
 * 所以这两张表的 DO 不能继承 {@code BaseDO}，也就必须有一个地方把「四个审计列、且只有四个」
 * 写死。写在这个基类里，比在每个 DO 上重复一遍更难被后人「顺手补齐」。
 *
 * <h3>⚠️ 因此这三个审计字段没有 {@code @TableField(fill=...)}，是刻意不标的</h3>
 * {@code DefaultDBFieldHandler#insertFill} 的第一句就是 {@code instanceof BaseDO} 判断，
 * 不继承 {@code BaseDO} 就填不到。标了 fill 也没人填，只会让读代码的人以为框架会管——
 * 于是<b>「以为填了、其实是 NULL」</b>这种静默错误就有了藏身处。
 * 所以这里明确：三个字段由 {@code FileUsageLogServiceImpl} / {@code StorageSnapshotServiceImpl}
 * 在写入时自己填。这也正好符合 §11.14.1 纪律 ①「写入即计量、与业务同一个事务」——
 * 事件时间就是写入时刻，由业务代码决定比由框架决定更诚实。
 * DDL 上的 {@code DEFAULT CURRENT_TIMESTAMP} / {@code DEFAULT ''} 只是最后一道兜底，
 * 不要依赖它：换成不给列默认值的库就静默变成 NULL。
 *
 * <h3>🔴 tenantId 为什么不继承 {@code TenantBaseDO}</h3>
 * 同样的原因——{@code TenantBaseDO extends BaseDO}。但租户隔离<b>不会因此失效</b>：
 * {@code TenantDatabaseInterceptor#computeIgnoreTable} 的判据是「不在 {@code TableInfoHelper} 里」
 * 或「标了 {@code @TenantIgnore}」才放行，<b>本类两者都不是，所以照样拦截</b>，
 * SELECT 会自动拼 {@code AND tenant_id = ?}、INSERT 会自动补 {@code tenant_id} 列。
 * 这也是为什么这里<b>不能</b>加 {@code @TenantIgnore}：计量行一旦跨租户可见，
 * 「账单能不能归因到客户」这件事就没了，而 §10.8 把可空的 {@code tenant_id} 称为
 * 「一个长期存在的越权缺口——统计不出来比统计不准危险得多」。
 *
 * @author 走进新时代
 */
@Data
public abstract class AppendOnlyDO implements Serializable {

    /**
     * 租户编号，🔴 NOT NULL
     *
     * <p>写入时留空即由拦截器按当前上下文补；定时任务在 {@code TenantUtils.execute(tenantId, ...)}
     * 里逐租户设好上下文，所以同一段代码两条路径都对。
     */
    private Long tenantId;

    /**
     * 创建者（登录用户编号）。⚠️ 由 Service 显式填，见类注释
     */
    private String creator;

    /**
     * 🔴 即事件时间。纪律 ① 要求计量与业务同一个事务，所以写入时刻就是发生时刻，
     * 不需要另设 {@code occurred_at}——V4 §10.8 设了，冗余且必然相等，
     * 留两列等于留一个可以被填错、且填错了没人发现的地方（§10.8 逐列处置表）
     */
    private LocalDateTime createTime;

    /**
     * 更新者
     *
     * <p>⚠️ 方案 §10.8 那句「无 update_time / deleted / updater」与它自己另一句
     * 「actual_bytes / meter_kind 由 FileUsageReconcileJob 回填」是冲突的：
     * 既然允许一处 UPDATE，就得能看出是谁改的。<b>这里保留 updater</b>——
     * §11.14.1 判据 2 要求「除对账 Job 外全仓不得写这两列」，
     * 而没有 updater，这条判据就只能靠 grep 源码守，数据本身说不出话。
     * 对「只追加」的表来说，这一列<b>正常情况下恒等于 creator</b>；
     * 两者不相等的行，就是对账 Job 动过的行。
     */
    private String updater;

}
