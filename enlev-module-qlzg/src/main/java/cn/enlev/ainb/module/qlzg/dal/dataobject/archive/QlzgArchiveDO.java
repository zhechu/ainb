package cn.enlev.ainb.module.qlzg.dal.dataobject.archive;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 档案归档 DO —— {@code qlzg_archive}
 *
 * <h3>🔴 本表<b>没有</b>删除与修改入口</h3>
 * 脚本 05 的 {@code deleted} 列注释就是这么写的：「归档记录不提供删除入口」。
 * 法第 29 条要求法定评估业务的档案保存 30 年（非法定 15 年），
 * 而 {@link #retainUntil} 就是那 30 年的<b>到期日</b>。
 * 一条能被 UPDATE 的保留期等于没有保留期 ——
 * 把 {@code retain_until} 改成昨天，任何删除检查都会放行。
 *
 * <h3>🔴 MVP 里这张表<b>恒为空</b>，而 {@link #retainUntil} 的锁已经生效</h3>
 * 归档动作（写这张表）是 I31 的交付物。但 §11.12 闸 G-09 与脚本 05 的列注释都写明
 * 「<b>保留期锁随 I5 交付</b>」，所以 {@code QlzgFileRetentionChecker} 现在就查这张表。
 * <p>⚠️ 于是「只查这张表」在 MVP 里<b>一个文件也保护不到</b> ——
 * 那个检查器因此还锁了已定稿报告自己那一串文件，理由写在它自己的类注释里。
 *
 * <h3>🔴 {@link #fileManifest} 是 G-09 与 D11 ④ 的判定源</h3>
 * 逐项带 {@code file_id} 与 {@code sha256}：报告 Word / 计算成果表 Excel / 签章页扫描 /
 * 全部溯源快照 / 审批记录 / 委托合同 / 承诺函（脚本 05 那一列的注释逐字列了）。
 * <p>🔴 所以它的元素形状<b>刻意是 {@code Map} 而不是一个专门的类</b>：
 * 30 年尺度上清单里会出现今天还没定义的种类，
 * 而 {@link #integrityCheckedAt} 那个年度 Job 要做的是「拿 {@code sha256} 重算一遍比对」——
 * 它只需要两个键，不需要认识整条记录。定义一个封闭的类恰好会让
 * 「新增一种归档件」变成一次改代码 + 发版，而档案清单是<b>数据</b>。
 *
 * <h3>🔴 {@link #retentionYears} 写入时从 {@code qlzg_category.retention_years} <b>快照</b></h3>
 * 不随品类配置变。理由：一份 2026 年归档的报告，它的保存年限是<b>当时</b>的法定要求；
 * 三年后品类配置改了，不能反过来把已归档那份的年限一起改掉 ——
 * 那等于让「已经合法保存 15 年」的档案在系统里变成「还差 15 年」或「早就该销毁了」。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_archive", autoResultMap = true)
@KeySequence("qlzg_archive_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgArchiveDO extends TenantBaseDO {

    private Long id;

    /** 报告编号 → {@code qlzg_report.id} */
    private Long reportId;

    /**
     * 🔴 归档的是<b>哪一版</b> → {@code qlzg_report_version.id}
     *
     * <p>一份报告可以有多个版本，而档案存的是定稿那一版。
     * 这一列 NOT NULL：归档时说不清归的是哪一版，30 年后就没人能说了。
     */
    private Long reportVersionId;

    /** 项目编号 → {@code qlzg_project.id} */
    private Long projectId;

    /**
     * 🔴 保存年限：15 或 30（法第 29 条；法定评估 30）
     *
     * <p>写入时从 {@code qlzg_category.retention_years} 快照，不随品类配置变，见类注释
     */
    private Integer retentionYears;

    /**
     * 🔴 保留到期日 = 归档日 + {@link #retentionYears}
     *
     * <p>到期前删除文件一律阻断（B9），由 {@code QlzgFileRetentionChecker} 读。
     * 判据是 {@code retainUntil >= today}
     * （🔴 到期日当天<b>仍然锁着</b>，理由与它对方案字面写法的那一处偏离，
     * 都写在 {@code QlzgArchiveMapper#selectListInRetention} 的注释里）
     */
    private LocalDate retainUntil;

    /** 档案号 */
    private String archiveNo;

    /**
     * 🔴 审批链哈希终值<b>另存一份</b>（§1.7 ②）。随 I30 交付，MVP 恒为 {@code null}
     *
     * <p>为什么要另存：链哈希的权威副本长在审批流那边，而那条记录是<b>可以被运维动</b>的。
     * 档案这一份是只读的，质询现场拿出来对的是它。
     */
    private String chainHashFinal;

    /**
     * 🔴 归档件清单：逐项带 {@code file_id} 与 {@code sha256}，见类注释
     *
     * <p>{@code QlzgFileRetentionChecker} 从这里取出全部 {@code file_id} 当作锁集合
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> fileManifest;

    /**
     * 🔴 恒为 {@code true}：归档后只有下载与验签两个动作
     */
    private Boolean isImmutable;

    /** 归档人 */
    private Long archivedBy;

    /**
     * 归档时间
     *
     * <p>🔴 它是 {@link #retainUntil} 的<b>起算点</b>，所以两列必须一致：
     * {@code retainUntil} 与 {@code archivedAt} 对不上，说明有人单独改过其中一列
     */
    private LocalDateTime archivedAt;

    /**
     * 🔴 当前物理存储位置
     *
     * <p>30 年期需要跨存储迁移（对象存储服务商倒闭、格式过时、机房搬迁），
     * 这一列记录「现在在哪」，而历次搬迁记在 {@link #migrationHistory} 里
     */
    private String storageLocation;

    /**
     * 🔴 年度 Job 重算 {@code sha256} 与 {@link #fileManifest} 比对的最近一次日期
     *
     * <p>防的是存储介质<b>静默</b>损坏：一次没被发现的位翻转，
     * 30 年后打开是一份读不出来的档案，而那时已经没有原件了
     */
    private LocalDate integrityCheckedAt;

    /**
     * 🔴 append-only，记录每次跨存储迁移的时间·源·目标·{@code sha256} 核对结果（§11.16.2）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Map<String, Object>> migrationHistory;

}
