package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.module.infra.enums.metering.QuotaExceedActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import lombok.Getter;

import java.math.BigDecimal;

/**
 * 配额闸门的判定结果
 *
 * <h3>🔴 这里没有 {@code allowed} 字段，是刻意的</h3>
 * 三种超额动作里只有 {@code BLOCK} 表示拒绝，而拒绝<b>直接抛
 * {@code QUOTA_EXCEEDED}</b>，不会返回一个 {@code allowed=false} 的结果。
 * 理由：一个靠调用方检查布尔值的闸门，只要有一个人忘了检查就等于没有闸门，
 * 而忘了检查在编译期、运行期都不会有任何提示 —— 客户超量用了一整个月，
 * 直到对账时才发现，这时候钱已经收不回来了。
 * 抛异常是唯一无法被忽略的表达方式；要优雅处理就 catch 那个错误码，与本仓其它「操作被拒」一致。
 *
 * <p>于是本对象承载的是「放行之后调用方仍然需要知道的事」：要不要降速、要不要发通知、还剩多少。
 *
 * <h3>🔴 THROTTLE 在 MVP 里没有执行者，但不会被悄悄降级成 WARN</h3>
 * 分批上传的调度器（方案 §11.14.3(三)，I11 的 {@code BatchDispatcher}）才是降速的落点，
 * I0 还没有它。这里的处置是：{@link #isThrottled()} 照样返回 true，把事实传出去，
 * 需要的人 grep {@code throttled} 就能找到这个标志位。
 * ⚠️ 反过来的做法——「现在没人用，那就先按 WARN 处理」——会让配置成 THROTTLE 的租户
 * 长期享受不到降速，而且没有任何一处日志说这件事，等 I11 接手时也没人知道这里欠了一笔。
 *
 * <p>不可变对象：判定结果一旦产生就是既成事实，不该被后续代码改。
 *
 * @author 走进新时代
 */
@Getter
public class QuotaCheckResult {

    private final ResourceTypeEnum resourceType;

    /**
     * 是否需要降速（配置为 {@code THROTTLE} 且已超额）
     */
    private final boolean throttled;

    /**
     * 是否已超额（用量 &gt; 上限）
     *
     * <p>与 {@link #throttled} 的区别：超额是<b>事实</b>，降速是对这个事实的<b>一种</b>处置。
     * 配置成 {@code WARN} 时 {@code exceeded=true} 而 {@code throttled=false}。
     */
    private final boolean exceeded;

    /**
     * 本次是否<b>新</b>触发了告警
     *
     * <p>🔴 不是「当前是否处于告警水位」，而是「这一次调用是否应当发通知」。
     * 跨过一次水位之后，之后每次调用都满足 {@code warnReached()}，
     * 若照那个判断发通知就是一次上传一条告警 —— 轰炸的结局是运维把告警关掉，
     * 于是真正超额那次也没人看见。去重靠 {@code infra_resource_quota.notified_at}。
     */
    private final boolean notified;

    /**
     * 是否「这个租户这种资源从没被配额管过」
     *
     * <p>🔴 只有两种情况为 true，而且都<b>不是</b>「已用 0 / 上限 0」：
     * <ol>
     *   <li>这个租户这种资源没有模板行 —— 从没设过配额；</li>
     *   <li>当期行 {@code status = 1}（关闭）—— DDL 注释写明「关闭 = 不限量」，
     *       🔴 与 {@code action_on_exceed = BLOCK} 是相反的两件事，别混。</li>
     * </ol>
     *
     * <p>⚠️ 第三种「不设限」<b>不在这里</b>：{@code quota_limit = 0} 时本字段是 false，
     * 而 {@link #quotaLimit} 是 {@code null}。这是刻意的——那种情况下配额行<b>存在</b>、
     * 用量<b>照记</b>，只是没有上限可比。把它归进 unlimited 会一起丢掉 {@code quotaUsed}，
     * 于是「有人明确决定不限制它，但这个月确实用了 4 GB」这件事在结果对象上消失，
     * 而它恰恰是私有化交付时要谈的那句话。用 {@link #describe()} 就能看出两者的措辞差别。
     *
     * <p>unlimited 为 true 时出账不该出现任何配额字样，提示语也不能说「剩余无限」。
     */
    private final boolean unlimited;

    /** 生效的超额动作，{@link #unlimited} 为 true 时为 {@code null} */
    private final QuotaExceedActionEnum actionOnExceed;

    /**
     * 配额上限。两种情况为 {@code null}：{@link #unlimited} 为 true，
     * 或者配额行存在但 {@code quota_limit = 0}（不设限）
     */
    private final BigDecimal quotaLimit;

    /** 本次判定<b>之后</b>的已用量，{@link #unlimited} 为 true 时才是 {@code null} */
    private final BigDecimal quotaUsed;

    /**
     * 剩余量，负数表示已超出多少（超额部分要按 {@code price_per_unit} 出账）。
     * 上限未知（{@link #quotaLimit} 为 {@code null}）时本字段也是 {@code null}
     */
    private final BigDecimal remaining;

    /** 计量单位，给调用方拼提示语用，避免每个调用点自己写死「GB」 */
    private final String unit;

    /** 命中的周期，如 {@code 2026-10}。提示语里要带上，否则「已用满」不知道说的是哪个月 */
    private final String periodKey;

    private QuotaCheckResult(ResourceTypeEnum resourceType, boolean throttled, boolean exceeded,
                             boolean notified, boolean unlimited, QuotaExceedActionEnum actionOnExceed,
                             BigDecimal quotaLimit, BigDecimal quotaUsed, String unit, String periodKey) {
        this.resourceType = resourceType;
        this.throttled = throttled;
        this.exceeded = exceeded;
        this.notified = notified;
        this.unlimited = unlimited;
        this.actionOnExceed = actionOnExceed;
        this.quotaLimit = quotaLimit;
        this.quotaUsed = quotaUsed;
        this.remaining = quotaLimit == null || quotaUsed == null ? null : quotaLimit.subtract(quotaUsed);
        this.unit = unit;
        this.periodKey = periodKey;
    }

    /**
     * 不受配额约束
     *
     * @param unit 单位，仍然要带上：调用方可能把它写进审计日志
     */
    public static QuotaCheckResult unlimited(ResourceTypeEnum resourceType, String unit) {
        return new QuotaCheckResult(resourceType, false, false, false, true,
                null, null, null, unit, null);
    }

    /**
     * 受配额约束、且本次放行
     *
     * @param throttled 是否需要降速
     * @param exceeded  是否已超额
     * @param notified  本次是否新触发告警
     */
    public static QuotaCheckResult passed(ResourceTypeEnum resourceType, boolean throttled, boolean exceeded,
                                          boolean notified, QuotaExceedActionEnum actionOnExceed,
                                          BigDecimal quotaLimit, BigDecimal quotaUsed,
                                          String unit, String periodKey) {
        return new QuotaCheckResult(resourceType, throttled, exceeded, notified, false,
                actionOnExceed, quotaLimit, quotaUsed, unit, periodKey);
    }

    /**
     * 拼一句人话，给提示语和告警正文用
     *
     * <p>放在这里而不是各个调用点：额度提示的措辞必须一致，
     * 客户拿两句话来问「到底哪个是真的」是常事。
     *
     * <p>🔴 {@code quotaLimit == null} 而 {@code unlimited == false} 是一种<b>真实存在</b>的组合：
     * 有配额行、上限填了 0（= 不设限），此时用量照记但没有任何上限可比。
     * 这一支必须单独写，否则 {@code String.format} 会把它拼成「已用 4.0000 / null GB，剩余 null」——
     * 这句话会直接进提示语和告警正文，客户看见 {@code null} 只会认为系统坏了。
     */
    public String describe() {
        if (unlimited) {
            return resourceType.getDescription() + "未设配额";
        }
        if (quotaLimit == null) {
            return String.format("%s（%s）已用 %s %s，未设上限",
                    resourceType.getDescription(), periodKey, quotaUsed, unit);
        }
        return String.format("%s（%s）已用 %s / %s %s，剩余 %s",
                resourceType.getDescription(), periodKey, quotaUsed, quotaLimit, unit, remaining);
    }

}
