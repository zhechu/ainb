package cn.enlev.ainb.module.infra.api.metering.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 文件计量流水 Request DTO
 *
 * <h3>🔴 没有 {@code storageKind} 与 {@code actualBytes} 两列</h3>
 * <ul>
 *   <li>{@code storageKind} 由 {@code FileUsageApiImpl} 按 {@link #configId} 自己解析。
 *       🔴 不让调用方填：调用方（业务模块）根本不知道那个 config 是 S3 还是 LOCAL，
 *       填错了的表现是账单上「已对账 / 暂估」的比例解释不了 —— 而它不报错。</li>
 *   <li>{@code actualBytes} 只能由 I6 的 {@code FileUsageReconcileJob} 回填，
 *       写入时带值会被 {@code FileUsageLogServiceImpl} 直接拒掉。</li>
 * </ul>
 *
 * <h3>🔴 调用方<b>必须与业务在同一个事务里</b>调它</h3>
 * 这是 §11.14.1 纪律 ①：计量失败就让业务一起回滚。
 * 「先成功后补记」意味着补不上的那笔流量<b>永久免费且不留痕迹</b>。
 *
 * @author 走进新时代
 */
@Data
public class FileUsageLogCreateReqDTO {

    /**
     * 文件编号，弱引用 {@code infra_file.id}
     */
    @NotNull(message = "计量流水的文件编号不能为空")
    private Long fileId;

    /**
     * 存储配置编号，用于解析 {@code storage_kind}
     */
    @NotNull(message = "计量流水的存储配置编号不能为空")
    private Long configId;

    /**
     * 业务归因标签，取值必须是 {@code FileBizTypeEnum} 里的字面量
     *
     * <p>🔴 由调用方 Java 代码写死，不接受任何来自 HTTP 请求体的值 ——
     * 与 {@code FileRegisterReqDTO#bizType} 是同一条纪律。
     */
    @NotEmpty(message = "计量流水的业务类型不能为空")
    private String bizType;

    /**
     * 业务主键（project_id / report_id / report_share_id），归因用
     *
     * <p>🔴 分享链接访问填 {@code qlzg_report_share.id} 而不是 report_id
     */
    private Long bizId;

    /**
     * 动作，取值必须是 {@code FileUsageActionEnum} 里的字面量
     */
    @NotEmpty(message = "计量流水的动作不能为空")
    private String action;

    /**
     * 方向，取值见 {@code FileUsageDirectionEnum}
     *
     * <p>留空则按 action 的默认方向推导。
     * 🔴 一行 {@code direction='NA'} 的 DOWNLOAD 既不算上行也不算下行，这笔流量在账单上直接消失。
     */
    private String direction;

    /**
     * 🔴 意图字节数
     *
     * <p>presign 场景取 {@code infra_file.size}（服务端 HEAD 回来的那个），过堆场景取实测值。
     * ⚠️ 秒传命中时<b>填 0，但这一行仍必须存在</b> ——
     * 否则机构看不懂「为什么这次没有流量」（§13.7.2 ③）。
     */
    private Long bytes;

    /**
     * 计量方式，取值见 {@code FileUsageMeterKindEnum}
     *
     * <p>🔴 必须显式传，且<b>不能</b>是 {@code RECONCILED}（那是对账 Job 回填的）。
     * 它是「这笔字节数到底准不准」的唯一标记，给默认值等于允许调用方不表态。
     */
    @NotEmpty(message = "计量流水的计量方式不能为空（INTENT / RELAY）")
    private String meterKind;

    /**
     * 客户端类型，取值见 {@code FileUsageClientTypeEnum}
     *
     * <p>留空按 {@code web} 兜底。🔴 这个兜底值本身不可信（服务端无从判断），
     * 但比 NULL 好：列是 NOT NULL，NULL 会让整条插入失败，于是「记不上账」。
     */
    private String clientType;

    /**
     * presign 唯一号
     *
     * <p>🔴 它同时以 {@code response-cache-control} 覆盖参数的形式出现在签名 URL 的 query 里
     * （私有桶；公开桶是明文 {@code presign_id=}），对象存储的访问日志因此带得上它，
     * {@code FileUsageReconcileJob} 才能把「签发出去的意图」与「真实传了多少字节」关联回来。
     * 关联不回来就意味着 {@code actual_bytes} 永远 NULL、账单永远标「暂估」。
     *
     * <p>⚠️ 留空是允许的（过堆 RELAY、上传、导出这些不需要对账的动作就没有它），
     * 但 {@code meter_kind='INTENT'} 的行留空等于主动放弃对账 ——
     * 见 {@code FileUsagePresignContext}：签发与落行是同一处代码做的，正常不会漏。
     */
    private String presignId;

    /**
     * OCR / 转换的页数，按页计费用
     */
    private Integer pageCount;

    /**
     * OCR / 多模态识别用到的模型
     */
    private String modelId;

    /**
     * 本次动作消耗的 token。🔴 只是引用值，账单上这笔 token 只出现一次、不重复计费
     */
    private Long tokenUsed;

    /**
     * 🔴 单价快照 JSON。存「当时的单价」不是当前单价 —— 单价可以改，历史账单不能跟着变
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
     * 结果：0 成功 / 1 失败
     *
     * <p>留空按成功。
     * <p>🔴 失败的动作<b>也要落行</b>：失败次数的突增是安全信号（有人拿一批 file_id 撞库探测），
     * 只记成功的话撞库在计量表上完全看不见。
     * <p>⚠️ 但失败路径上业务事务通常已经 rollback-only，这一行会跟着一起回滚。
     * 那种场景要由<b>调用方</b>自己开新事务，🔴 不要指望这里偷偷 {@code REQUIRES_NEW} ——
     * 那会破坏成功路径上的纪律 ①。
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
     * 操作人编号。留空则取当前登录用户；分享链接的外部访问者本来就没有账号，此时留 null
     */
    private Long userId;

    /**
     * 操作人所属部门的<b>快照</b>。留空则取当前登录用户的部门
     *
     * <p>🔴 不做事后 join 反查：人会调部门，反查会把历史账单算到新部门头上
     */
    private Long deptId;

    /**
     * 租户编号。留空则由租户拦截器按当前上下文补
     *
     * <p>🔴 <b>必须显式填</b>的场景只有一种：调用发生在 {@code TenantUtils.executeIgnore(...)} 里。
     * 那时拦截器整表放行、既不拼 WHERE 也不补 INSERT 列，而 {@code tenant_id} 是 NOT NULL ——
     * 漏填的表现是这次签发<b>直接失败</b>（{@code Column 'tenant_id' cannot be null}），
     * 用户点「预览」拿到一个 500。
     *
     * <p>🔴 值的来源只能是<b>文件的归属租户</b>（{@code infra_file.tenant_id}）或当前登录租户，
     * <b>不接受任何来自 HTTP 请求体的值</b> —— 与 {@link #bizType} 是同一条纪律。
     * 计量行一旦能由客户端指定归属，「账单能不能归因到客户」这件事就没了，
     * 而 §10.8 把可空的 {@code tenant_id} 称为「一个长期存在的越权缺口」。
     */
    private Long tenantId;

}
