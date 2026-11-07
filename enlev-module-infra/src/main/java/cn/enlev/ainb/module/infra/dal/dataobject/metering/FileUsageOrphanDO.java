package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 关联不回计量流水的对象存储访问日志行 —— {@code infra_file_usage_orphan}
 *
 * <h3>🔴 这张表是一条<b>安全告警</b>，不是一张脏数据垃圾桶</h3>
 * 方案 §1.9 第三步之二 ④ 的原话：「关联不上的日志行（{@code presign_id} 为空或对不上）
 * 单独落 {@code infra_file_usage_orphan}，<b>这是一条安全告警：说明有人在用不是我们签发的 URL 访问桶</b>」。
 * 而它同时是 §11.14.1「对账的完整不等式」里的第三项：
 * <pre>
 * OSS 账单的下行 GB ≈ SUM(actual_bytes WHERE RECONCILED) + SUM(bytes WHERE INTENT) ± 孤儿日志
 * </pre>
 * 少了这一项，前两项与客户的 OSS 账单<b>永远</b>对不上，而对不上的时候
 * 「先怀疑我们自己」这句纪律就没有落点 —— 差额到底在我们这边还是客户那边，说不清。
 *
 * <h3>🔴 它继承 {@link AppendOnlyDO}（没有 update_time / deleted），但<b>标了</b> {@code @TenantIgnore}</h3>
 * 这与 {@code AppendOnlyDO} 类注释里那句「这里<b>不能</b>加 {@code @TenantIgnore}」相反，
 * 是<b>刻意的例外</b>，理由：那句话针对的是 {@code infra_file_usage_log} 与
 * {@code infra_storage_snapshot} —— 那两张表的每一行都必然有一个确定的租户
 * （写入时就有登录态或文件行可推）。本表恰恰相反：<b>大多数行的租户无从确定</b>，
 * 因为日志里压根没有租户维度，而 {@code presign_id} 又对不上任何一行流水。
 * 若按租户隔离，结果是这张表对<b>每一个</b>租户都近乎空表 ——
 * 而它存在的全部价值就是让平台方看见「有人在用不是我们签发的 URL 访问桶」。
 *
 * <p>⚠️ 所以租户视角的查询必须<b>显式</b>按 {@link #tenantId} 过滤（含 {@code IS NULL} 那一支，
 * 因为「归不到任何租户的可疑访问」正是该机构最该看见的那一类）。
 *
 * <h3>🔴 {@link #tenantId} 是<b>可空</b>的，这也是与另两张计量表的一处刻意不同</h3>
 * {@code AppendOnlyDO} 说 {@code tenant_id} NOT NULL，因为「统计不出来比统计不准危险得多」。
 * 本表反过来：一行<b>归不到任何租户</b>的可疑访问，恰恰是最不能因为「没有 tenant_id」
 * 就插不进去的东西 —— NOT NULL 会让它整条插入失败，于是这条安全告警<b>静默消失</b>。
 * 能按 {@code object_key} 反查到 {@code infra_file} 的就填上（best-effort 归属），
 * 查不到就留空。
 *
 * @author 走进新时代
 */
@TableName("infra_file_usage_orphan")
@KeySequence("infra_file_usage_orphan_seq")
@TenantIgnore
@Data
@EqualsAndHashCode(callSuper = true)
public class FileUsageOrphanDO extends AppendOnlyDO {

    /**
     * 原因：日志行里压根没有 {@code presign_id}
     *
     * <p>🔴 这一类最值得看：它意味着有人拿到了一个<b>不需要我们签发</b>就能访问的 URL ——
     * 公开桶（§1.9 坑 P4）、桶策略被人改过、或者签名 URL 被永久化了
     */
    public static final String REASON_NO_PRESIGN_ID = "NO_PRESIGN_ID";

    /**
     * 原因：日志里带了 {@code presign_id}，但全表查不到这一号
     *
     * <p>意味着有人伪造了一个号，或者我们这边的流水行丢了
     * （{@code infra_file_usage_log} 只追加、不删行，所以「丢了」只可能是没写上 ——
     * 而那正是判据 3 要防的「签发了不记账」）
     */
    public static final String REASON_UNKNOWN_PRESIGN_ID = "UNKNOWN_PRESIGN_ID";

    private Long id;

    /**
     * 对账日（日志所属的自然日）
     *
     * <p>🔴 用日志里的日子，不是「本行什么时候插进来的」：补跑对账时两者会差好几天，
     * 而不等式是按天核的
     *
     * <p>⚠️ 列名叫 {@code log_day} 而不是 {@code day}：{@code DAY} 在 H2 2.x 里是<b>保留字</b>
     * （与 {@code HOUR} / {@code MONTH} / {@code YEAR} / {@code KEY} / {@code VALUE} 同一批），
     * MyBatis-Plus 生成的 SQL 不带引号，单元测试用的 H2 会直接语法报错。
     * MySQL 侧 {@code day} 是非保留关键字、能建，但「在 MySQL 上能跑、在测试库上跑不了」
     * 的列名等于放弃了 DB 级测试 —— 而这张表偏偏是最需要 DB 级测试的（只追加、不可逆）。
     * 顺带 {@code log_day} 本身也更准：{@code day} 单独一个词说不出是哪一天。
     */
    private LocalDate logDay;

    /**
     * 日志里带的 presign 号，{@link #REASON_NO_PRESIGN_ID} 时为 null
     */
    private String presignId;

    /**
     * 对象键，对应 {@code infra_file.path}
     */
    private String objectKey;

    /**
     * 日志里发出的字节数
     *
     * <p>⚠️ 这里存的是<b>日志原值</b>，不按 2xx 过滤：不等式的第三项要与客户的 OSS 账单对齐，
     * 而那份账单里 403 的请求也算一次请求。「该不该计费」是出账口径的事，不是这一列的事
     */
    private Long bytes;

    /**
     * 日志里的 HTTP 状态码，可空（有的厂商导出来就没这一列）
     */
    private Integer httpStatus;

    /**
     * 日志里的请求时间，可空
     */
    private LocalDateTime logTime;

    /**
     * 原因
     *
     * {@link #REASON_NO_PRESIGN_ID} / {@link #REASON_UNKNOWN_PRESIGN_ID}
     */
    private String reason;

    /**
     * 来自哪个日志文件，排查用
     */
    private String sourceFile;

    /**
     * 🔴 原始日志行
     *
     * <p>30 年后要还能回答「当时日志上到底写了什么」——与 {@code qlzg_provenance} 存原文、
     * {@code infra_file_usage_log.price_snapshot} 存当时单价是同一条纪律：
     * <b>凡是将来要拿来自证的东西，都必须在当时就固化，不能事后重建</b>
     */
    private String rawLine;

}
