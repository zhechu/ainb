package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.infra.enums.metering.QuotaExceedActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 资源配额与用量累计 DO —— {@code infra_resource_quota}
 *
 * <h3>🔴 一行 = 一个租户 × 一种资源 × 一个具体周期</h3>
 * 不是「一行长期累加、月底清零」。清零的表会<b>毁掉自己的历史</b>，而计费系统不能没有历史：
 * 客户问「上个月超了多少」，月底清零之后这个问题<b>永远无法回答</b>（§10.8）。
 * 所以 {@code period_type} + {@code period_key} 两列成对出现，
 * 唯一键是四列 {@code uk_tenant_resource_period}。
 *
 * <h3>🔴 不复用 {@code agent_quota}，也不重犯它的错（B8）</h3>
 * {@code agent_quota} 的唯一键是 {@code uk_tenant_user_deleted(tenant_id, user_id, deleted)}，
 * 而它的 {@code dimension} 有 TENANT / USER / AGENT / WORKFLOW 四种——
 * <b>AGENT 与 WORKFLOW 天然多行，唯一键却只容一行</b>，于是种子数据靠 {@code deleted=b'1'}
 * 把冲突行「软删」掉绕过去。那是把逻辑删除当成唯一键的补丁用。
 *
 * <p>本表<b>刻意不把 deleted 放进唯一键</b>：配额行按周期开、永不删（没有删除入口），
 * 放进去只会得到「软删一次就再也开不出同一周期」的 B8 同款缺陷。
 *
 * <h3>⚠️ 与另两张计量表不同，本表<b>继承</b> {@link TenantBaseDO}</h3>
 * 它是「配置 + 累计」，有完整的 {@code update_time} / {@code deleted}，是普通表，
 * 不适用 §10.1 例外 ②（DDL 注释里写明了这一点）。
 * 所以它也<b>不</b>继承 {@link AppendOnlyDO}——{@code quota_used} 会被业务代码正常 UPDATE。
 *
 * @author 走进新时代
 */
@TableName("infra_resource_quota")
@KeySequence("infra_resource_quota_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class ResourceQuotaDO extends TenantBaseDO {

    /**
     * 状态：开启，对应 {@code CommonStatusEnum.ENABLE}
     */
    public static final Integer STATUS_ENABLE = 0;
    /**
     * 状态：关闭。🔴 关闭表示「这一项不限量」，不是「不许用」——
     * 与 {@code action_on_exceed=BLOCK} 是两件事，别混
     */
    public static final Integer STATUS_DISABLE = 1;

    private Long id;

    /**
     * 资源类型
     *
     * 枚举 {@link ResourceTypeEnum}
     */
    private String resourceType;

    /**
     * 周期类型
     *
     * 枚举 {@link QuotaPeriodTypeEnum}
     */
    private String periodType;

    /**
     * 🔴 具体周期：{@code 2026-10-26} / {@code 2026-10} / {@code 2026} / {@code TOTAL}
     *
     * <p>没有这一列就回答不了「上个月超了多少」，见类注释
     */
    private String periodKey;

    /**
     * 计量单位：GB / 次 / 页 / token，出账展示用
     *
     * <p>🔴 是<b>开期快照</b>而不是查询时从枚举取：单位口径改了（例如 GB 从 1024^3 改成 10^9），
     * 历史行必须还按当时的口径解释
     */
    private String unit;

    /**
     * 配额上限
     */
    private BigDecimal quotaLimit;

    /**
     * 已用量
     *
     * <p>🔴 <b>本表唯一允许被业务代码 UPDATE 的列</b>，且只在<b>当期行</b>上更新——
     * 往历史行上加量等于篡改账单。
     * ⚠️ 它是 4 位小数的近似累计，只服务于「有没有超额」这一个判断，
     * <b>绝不能拿它出账</b>（理由见 {@link ResourceTypeEnum} 的类注释）
     */
    private BigDecimal quotaUsed;

    /**
     * 告警阈值比例，默认 0.800
     *
     * <p>🔴 V4 叫 {@code warn_threshold decimal(5,2)}，V5 改名并加精度——
     * 名字里的 threshold 会被读成<b>绝对值</b>，而它是个比例。
     * 与 {@code agent_quota.warn_ratio} 同名同义：不要在同一套系统里对同一个概念用两个名字
     */
    private BigDecimal warnRatio;

    /**
     * 本周期已告警时间，防止每次调用都发一遍通知
     */
    private LocalDateTime notifiedAt;

    /**
     * 🔴 超额单价快照（<b>开期时</b>从模板行复制），算超额费用用
     *
     * <p>改模板不影响已开期的行，否则「上个月按什么价算的」会随一次配置变更而失去答案
     */
    private BigDecimal pricePerUnit;

    /**
     * 超额动作
     *
     * 枚举 {@link QuotaExceedActionEnum}。🔴 <b>SaaS 与私有化的分叉就在这一列的配置值，
     * 不是代码分支</b>；🔴 同样是开期快照
     */
    private String actionOnExceed;

    /**
     * 状态：{@link #STATUS_ENABLE} / {@link #STATUS_DISABLE}
     */
    private Integer status;

    /**
     * 是否已经越过告警线（{@code quota_used >= quota_limit * warn_ratio}）
     *
     * <p>🔴 quota_limit 为 0 时一律返回 false：0 表示「这一项没配额度」，
     * 不是「额度是零、用一点就超」。若按后者算，{@code 0 * 0.8 = 0}，
     * 于是<b>任何非零用量都触发告警</b>——而告警刷屏的直接后果是运维把告警关掉
     */
    public boolean warnReached() {
        if (quotaLimit == null || quotaUsed == null || quotaLimit.signum() <= 0) {
            return false;
        }
        BigDecimal ratio = warnRatio != null ? warnRatio : BigDecimal.valueOf(0.8);
        return quotaUsed.compareTo(quotaLimit.multiply(ratio)) >= 0;
    }

    /**
     * 是否已经超额（{@code quota_used > quota_limit}）
     *
     * <p>用 {@code >} 而不是 {@code >=}：正好用满不算超。
     * 配额是「最多能用这么多」，用满就是配额被完整消费，不是违约
     */
    public boolean exceeded() {
        if (quotaLimit == null || quotaUsed == null || quotaLimit.signum() <= 0) {
            return false;
        }
        return quotaUsed.compareTo(quotaLimit) > 0;
    }

}
