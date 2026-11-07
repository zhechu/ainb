package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 存储用量快照 DO —— {@code infra_storage_snapshot}
 *
 * <h3>🔴 计费口径是 {@link #totalGbMonth} 这一列，不是 {@link #totalBytes}</h3>
 * {@code totalBytes} 只是<b>月末最后一天</b>的字节数，供展示与趋势对比，
 * <b>不参与计费</b>（§10.8）。把两者搞混的表现是：客户 1 号传了 1 TB、30 号删掉，
 * 账单上存储费是 0——而他确实占用了一整个月的容量。
 *
 * <h3>🔴 每日采样 + 月末积分，不是月末采一次</h3>
 * V4 写的是「Quartz 月末 Job 聚合 {@code SUM(infra_file.size)}」，
 * 那就是上面那个漏洞。V5 改成 {@code StorageSnapshotJob} <b>每日</b>采样、
 * 在当月行上累加，月末积分出 GB·月：
 * <pre>
 *   total_gb_month = SUM(每日 GB) / 当月天数
 * </pre>
 * 这也是各家对象存储的标准计费口径。
 *
 * <p>{@link #sampledDays} 是这条口径的<b>自检列</b>：{@code sampled_days < 当月天数}
 * 说明 Job 漏跑了，出账前必须补齐或按比例折算，🔴 <b>不能当成 0 存储出账</b>。
 * 没有这一列，漏跑与「这个月真的没存东西」在数据上无法区分——
 * 而后者几乎不会发生，前者一定会发生。
 *
 * <h3>⚠️ 本表是「只追加」表里唯一会被 UPDATE 的</h3>
 * {@code sampled_days} / {@code last_sampled_date} / {@code total_gb_month} / 三个 {@code by_*}
 * 由每日 Job 在<b>当月行</b>上累加，🔴 <b>跨月即冻结</b>。
 * 这是 {@link AppendOnlyDO} 那条纪律的唯一例外，
 * 且只能由 {@code StorageSnapshotJob} 写。没有 {@code deleted} 列——
 * 删掉一行快照等于把那个月的存储费抹掉。
 *
 * @author 走进新时代
 */
@TableName(value = "infra_storage_snapshot", autoResultMap = true)
@KeySequence("infra_storage_snapshot_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class StorageSnapshotDO extends AppendOnlyDO {

    private Long id;

    /**
     * 快照月份，形如 {@code 2026-10}
     *
     * <p>与 {@link #tenantId} 组成唯一键 {@code uk_tenant_month}：
     * 一个租户一个月<b>只有一行</b>，每日采样是往这一行上累加，不是每天插一行
     */
    private String snapshotMonth;

    /**
     * 🔴 本月已采样天数，Job 漏跑的自检列，见类注释
     *
     * <p>⚠️ 语义是<b>计数</b>（本月一共采了几天），不是「最后一次采样是本月第几天」。
     * 只有计数才能在月末暴露出「中间漏了一天又自己恢复」——后者按 day-of-month 记
     * 会在月末追平，缺的那天在数据里彻底看不出来，账单少收 1/31 且无人知晓。
     * 幂等判据是 {@link #lastSampledDate}，不是这一列，见那里的注释。
     */
    private Integer sampledDays;

    /**
     * 最后一次采样所对应的<b>自然日</b>（不是 Job 的运行日）
     *
     * <p>🔴 这一列存在的唯一理由是：{@link #sampledDays} 无法回答「今天采过了没有」，
     * 而每日采样必须能回答——同一天累加两次就是双倍的存储费。
     * 把两件事拆成两列，计数归计数、幂等归幂等。
     *
     * <p>🔴 判据是 {@code last_sampled_date <> 今天} 而不是 {@code < 今天}：
     * 补跑历史某天时这一列会被写成一个过去的日子，用 {@code <} 的话
     * 之后当天的正常采样会被那个过去的日期<b>永久挡住</b>，
     * 而这个月的 GB·月就悄悄少了一天，没有任何一处报错。
     *
     * <p>由增量脚本 {@code 2026-10-30-qlzg-09-storage-snapshot-sample-date.sql} 加入。
     */
    private LocalDate lastSampledDate;

    /**
     * 🔴 GB·月 = SUM(每日 GB) / 当月天数。<b>计费口径就是这一列</b>
     */
    private BigDecimal totalGbMonth;

    /**
     * 月末最后一天的字节数，仅供展示与趋势对比，🔴 不参与计费
     */
    private Long totalBytes;

    /**
     * 月末最后一天的文件数
     */
    private Long fileCount;

    /**
     * 按业务线分摊的 GB，形如 {@code {"QLZG_MATERIAL":12.3,"QLZG_REPORT":1.5}}
     *
     * <p>键取自 {@code FileBizTypeEnum}。🔴 归档模块（I31）未开启时 {@code QLZG_ARCHIVE}
     * 这一项恒为 0，<b>那是模块没开，不是漏采</b>——账单上要能区分这两种 0（§11.14.1）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, BigDecimal> byBizType;

    /**
     * 按存储介质拆分的 GB，形如 {@code {"S3":12.3,"LOCAL":1.0}}
     *
     * <p>私有化按介质核价：本地磁盘不产生对象存储费用，但产生客户自己的磁盘与备份成本
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, BigDecimal> byStorageKind;

    /**
     * 🔴 部门级分摊的 GB（信创客户的内部结算需求）
     *
     * <p>部门来自 {@code infra_file_usage_log.dept_id} 的<b>快照</b>，不做事后 join 反查——
     * 人会调部门，反查会把历史账单算到新部门头上。
     *
     * <p>⚠️ <b>I0 阶段这一列恒为 NULL，是刻意的</b>：{@code infra_file} 上没有部门，
     * 归因只能走上传时落的那条计量流水，而上传埋点是 I1 的事。
     * 🔴 不能拿「现有文件里能查到部门的那部分」先出一份拆分——那样出来的 JSON
     * 看起来是完整的（每个部门都有数），实际上悄悄漏掉了所有存量文件，
     * 而信创客户正是拿它做内部结算的。<b>宁可为空，不可看着对。</b>
     * 列先建好，I1 之后由 Job 填。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, BigDecimal> byDept;

    /**
     * 🔴 单价快照，与 {@code agent_usage_log} 同范式。改单价不影响已出账的月份
     */
    private String priceSnapshot;

    /**
     * 本月存储费用
     */
    private BigDecimal cost;

}
