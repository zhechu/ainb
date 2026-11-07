package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 文件存储与传输计量流水 DO —— {@code infra_file_usage_log}
 *
 * <h3>🔴 这张表是「收费依据」，三条不可协商的性质（§10.8）</h3>
 * <ol>
 *   <li><b>只追加</b>：没有 {@code update_time} / {@code deleted}（{@link AppendOnlyDO} 的类注释说了为什么
 *       连 {@code BaseDO} 都不能继承）。<b>唯一</b>例外是 {@link #actualBytes} / {@link #meterKind}
 *       两列由 {@code FileUsageReconcileJob} 回填，且<b>只有它能写</b>（§11.14.1 判据 2，架构测试守着）。</li>
 *   <li>{@code tenant_id} <b>NOT NULL</b>：可空的 tenant_id 是一个长期存在的越权缺口——
 *       「统计不出来」比「统计不准」危险得多（§10.8 逐列处置表）。</li>
 *   <li>Service 层<b>不提供</b> update / delete 方法。客户对账单有异议时，
 *       必须能拿出「当时就是这么记的」。</li>
 * </ol>
 *
 * <h3>🔴 弱引用：{@link #fileId} 不建外键、不级联删除</h3>
 * 文件被删掉之后本行<b>照样保留原值</b>。这是照 {@code agent_usage_log} 的范式来的：
 * 用户删了文件，收费证据不能跟着没——否则账上就出现一个空洞，
 * 而空洞是<b>无法与「本来就没这笔」区分</b>的。
 *
 * @author 走进新时代
 */
@TableName("infra_file_usage_log")
@KeySequence("infra_file_usage_log_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class FileUsageLogDO extends AppendOnlyDO {

    /**
     * 结果：成功
     */
    public static final Integer STATUS_SUCCESS = 0;
    /**
     * 结果：失败
     *
     * <p>🔴 失败的动作<b>也要落行</b>。这不是冗余：一次失败的下载仍然消耗了签发计算与一次
     * 对象存储请求，而更重要的是——<b>失败次数的突增是安全信号</b>
     * （有人在拿一批 file_id 撞库探测）。只记成功的话，撞库在计量表上完全看不见。
     */
    public static final Integer STATUS_FAILURE = 1;

    /**
     * 🔴 对账 Job 回填 {@link #actualBytes} / {@link #meterKind} 时写进 {@code updater} 的值
     *
     * <p>{@link AppendOnlyDO} 的 {@code updater} 注释承诺了一件事：
     * 「正常情况下恒等于 creator；<b>两者不相等的行，就是对账 Job 动过的行</b>」。
     * 这个常量就是把那句话变成可执行的判据 —— 客户质疑某一行时对账人员可以当场答出
     * 「这一行的 actual_bytes 是凌晨对账回填的，不是上传时记的」。
     *
     * <p>⚠️ 取值刻意<b>不是</b>数字：{@code creator} 存的是 userId（无登录态时是空串），
     * 用数字会与真人的 userId 撞在一起，而 {@code updater} 是 {@code varchar}，没有类型帮忙挡。
     */
    public static final String UPDATER_RECONCILE_JOB = "reconcile-job";

    private Long id;

    /**
     * 操作人编号
     *
     * <p>⚠️ <b>可空</b>：分享链接（{@code qlzg_report_share}）的外部访问者没有账号。
     * 此时 {@code tenant_id} 仍非空，由 share → report → project 推出（§11.14.1）
     */
    private Long userId;

    /**
     * 操作人所属部门的<b>快照</b>，私有化做部门分摊用
     *
     * <p>🔴 不做事后 join 反查：人会调部门，反查会把历史账单算到新部门头上。
     * 与 {@link #priceSnapshot} 是同一条纪律——<b>凡是将来要拿来自证的东西，
     * 都必须在当时就固化，不能事后重建</b>
     */
    private Long deptId;

    /**
     * 客户端类型
     *
     * 枚举 {@link FileUsageClientTypeEnum}
     */
    private String clientType;

    /**
     * 文件编号，弱引用 {@code infra_file.id}
     */
    private Long fileId;

    /**
     * 业务归因标签
     *
     * 枚举 {@link FileBizTypeEnum}。🔴 与 {@code infra_file.biz_type} <b>共用同一套取值</b>，
     * 理由见那个枚举的类注释：两张表的词表一旦分叉，
     * {@code infra_storage_snapshot.by_biz_type}（存量）与本表（流量）在账单上就对不起来
     */
    private String bizType;

    /**
     * 业务主键（project_id / report_id / report_share_id），归因用
     *
     * <p>🔴 分享链接访问填 {@code qlzg_report_share.id} 而不是 report_id，
     * 这样「哪条分享链接带来了多少流量」可直接聚合（§11.14.1）
     */
    private Long bizId;

    /**
     * 动作
     *
     * 枚举 {@link FileUsageActionEnum}
     */
    private String action;

    /**
     * 方向
     *
     * 枚举 {@link FileUsageDirectionEnum}
     */
    private String direction;

    /**
     * 🔴 意图字节数
     *
     * <p>presign 时取 {@code infra_file.size}；过堆时是 {@code CountingInputStream} 的实际值。
     * 与 {@link #actualBytes} <b>成对</b>：意图值 / 对账值，两个数必须分开存、分开出账、
     * 分开对客解释。谁把它们混成一个，谁的账单就一定对不上客户手上那份 OSS 账单（§1.9 第三步之二）
     */
    private Long bytes;

    /**
     * 🔴 对象存储访问日志对账回填的真实字节数
     *
     * <p>{@code NULL} = 尚未对账（坑 P1：presign 记的是「意图」不是「完成」）。
     * <b>全表仅有的两个可变列之一，且只能由 {@code FileUsageReconcileJob} 写</b>
     */
    private Long actualBytes;

    /**
     * 计量方式
     *
     * 枚举 {@link FileUsageMeterKindEnum}。🔴 另一个可变列，同上
     */
    private String meterKind;

    /**
     * presign 唯一号
     *
     * <p>🔴 同时塞进签名 URL 的 query，用于与对象存储访问日志关联（坑 P2：签名 URL 会被转发，
     * 有了它才能反查「这一次下载是谁签发的、签发给了谁」）。
     * §11.14.1 判据 4 要求它必须出现在 URL query 里且与落库值相等——
     * 关联不回来就意味着 {@code actual_bytes} 永远 NULL、账单永远「暂估」
     */
    private String presignId;

    /**
     * OCR / 转换的页数，按页计费用
     */
    private Integer pageCount;

    /**
     * OCR / 多模态识别用到的模型
     *
     * <p>🔴 与 {@code agent_usage_log} 联合出账的连接点，缺了就对不上账
     */
    private String modelId;

    /**
     * 本次动作消耗的 token（多模态 OCR 时非零）
     *
     * <p>🔴 只是<b>引用值</b>——账单上这笔 token 只出现一次，不重复计费
     */
    private Long tokenUsed;

    /**
     * 存储介质，对应 {@code FileStorageEnum}：1 DB / 10 LOCAL / 11 FTP / 12 SFTP / 20 S3
     *
     * <p>🔴 必须记：非 S3 介质的下行流量 {@code meter_kind} 全是 RELAY（过堆实测、不需要对账），
     * 而 S3 的是 INTENT。少了这一列，账单上「已对账 / 暂估」的比例就解释不了
     */
    private Integer storageKind;

    /**
     * 🔴 单价快照 JSON
     *
     * <p>存的是「当时的单价」不是当前单价——客户会问「你凭什么按这个价算」。
     * 单价可以改，历史账单不能跟着变（§11.14.1 纪律 ②）
     */
    private String priceSnapshot;

    /**
     * 本次计费金额
     */
    private BigDecimal cost;

    /**
     * 耗时（毫秒）
     */
    private Integer durationMs;

    /**
     * 结果：{@link #STATUS_SUCCESS} / {@link #STATUS_FAILURE}
     */
    private Integer status;

    /**
     * 失败原因
     */
    private String errorMsg;

    /**
     * 串联 trace_id，客户质疑时可复现
     */
    private String requestId;

    /**
     * 🔴 收费依据保存 3 年（1095 天），<b>写入时快照，不随配置变</b>
     *
     * <p>与 {@code agent_usage_log.retention_days} 同范式。清理任务清的是<b>过期行的敏感原文</b>，
     * 不是行本身——删行等于账上有空洞
     */
    private Integer retentionDays;

}
