package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 超额动作：{@code infra_resource_quota.action_on_exceed}。
 *
 * <h3>🔴 这一列是「客户分层」对架构的唯一影响</h3>
 * T1（SaaS，超额停服）与 T2 / T3（私有化，只出内部报表）跑的是<b>同一份代码、同一个 jar</b>，
 * 差别只是这一列的配置值（方案 §11.14.3（一））。所以：
 * <ul>
 *   <li>业务代码里<b>不许出现</b> {@code if (isSaas)} 这类分支——分叉点是数据，不是代码；</li>
 *   <li>也<b>不许</b>用 Spring profile 表达它——profile 是部署期决定的，而这一列是
 *       <b>每租户每资源每周期</b>都可以不同的，同一个部署里 T1 与 T2 客户并存。</li>
 * </ul>
 *
 * <p>🔴 与 {@code price_per_unit} 一样是<b>开期快照</b>：改模板不影响已开期的行。
 * 否则「上个月为什么没停服」会随一次配置变更而失去答案。
 *
 * <h3>🔴 THROTTLE 在 MVP 期没有执行者，但绝不静默降级成 WARN</h3>
 * 方案给的实现是 {@code dispatcher.setConcurrency(1)}（§11.13.2 #2），而 {@code BatchDispatcher}
 * 要到 I11 才有。这里的处置是：{@code QuotaCheckResult} 上带一个 {@code throttled} 标记，
 * <b>能降速的调用方必须读它</b>；MVP 期没有这样的调用方，于是它的可观察行为与 WARN 相同，
 * 但两者在结果对象上<b>是两个不同的值</b>，测试也分别断言。
 *
 * <p>为什么不肯直接写成 {@code case THROTTLE -> log.warn(...)}：那会让「配置了降速但实际没降速」
 * 这件事在代码里<b>看不出来</b>。I11 接上 dispatcher 时要靠 grep {@code throttled} 找到该改的地方；
 * 若当初合并进 WARN 分支，那时就只剩翻 git 历史这一条路了。
 *
 * <h3>🔴 与 {@code METERING_CAP_EXCEEDED} 是两个闸，不能混</h3>
 * 本枚举管的是<b>周期配额闸</b>（租户 × 资源 × 周期，防客户整体超支）；
 * {@code qlzg_report.ai_token_cap} 管的是<b>单份闸</b>（单个 reportId × versionNo，防一份报告失控）。
 * 两个闸防的是不同事故，抛的错误码也不同（{@code QUOTA_EXCEEDED} vs {@code METERING_CAP_EXCEEDED}，
 * §21.3 明确要求不能混）。配额是月累计，等它触发时钱已经花掉了；真正的止血点是单份闸。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QuotaExceedActionEnum {

    /** 只告警，不阻断。私有化 T2 / T3：出内部报表，永不 BLOCK */
    WARN("WARN", "告警"),

    /** 降速不阻断。🔴 MVP 期无执行者，见类注释——标记照传，不静默降级 */
    THROTTLE("THROTTLE", "降速"),

    /** 超额停服，抛 {@code QUOTA_EXCEEDED}。SaaS T1 */
    BLOCK("BLOCK", "阻断"),
    ;

    private final String action;
    private final String description;

    /**
     * 按库里的值反查，认不出来的一律兜到 {@link #WARN}
     *
     * <p>🔴 兜到 WARN 而<b>不是</b> BLOCK：这一列 {@code NOT NULL DEFAULT 'WARN'}，库里不会有 NULL，
     * 但存量行可能是手工改过的脏值。此时兜到 BLOCK 会把客户的服务停掉——
     * <b>因为一个认不出的配置值而停服，比多放一点用量严重得多</b>。
     * 兜到 WARN 会留下一条 warn 日志，运维看得见。
     */
    public static QuotaExceedActionEnum of(String action) {
        for (QuotaExceedActionEnum item : values()) {
            if (item.action.equals(action)) {
                return item;
            }
        }
        return WARN;
    }

}
