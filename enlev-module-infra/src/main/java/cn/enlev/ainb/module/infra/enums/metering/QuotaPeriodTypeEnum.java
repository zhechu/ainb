package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 配额周期类型：{@code infra_resource_quota.period_type}，与 {@code period_key} 配对使用。
 *
 * <h3>🔴 为什么是「类型 + 具体周期」两列，不是一列 period</h3>
 * 方案 §10.8 记着 V4 犯的错：V4 的唯一键是 {@code (tenant_id, resource_type, period)}，
 * 意味着<b>一个租户的一种资源只有一行</b>，月底把 {@code used} 清零。
 * 于是「上个月超了多少」这个问题<b>永远无法回答</b>——而计费系统不能没有历史，
 * 客户对账单有异议时，我们必须能拿出「当时就是这么记的」。
 *
 * <p>V5 改成一行 = 一个租户 × 一种资源 × <b>一个具体周期</b>，唯一键四列
 * {@code uk_tenant_resource_period(tenant_id, resource_type, period_type, period_key)}。
 * 历史行只增不改（{@code quota_used} 是唯一会被业务代码 UPDATE 的列，且只在当期行上）。
 *
 * <p>🔴 这与 B8（{@code agent_quota} 的唯一键与「一个用户多行」语义冲突，种子数据靠
 * {@code deleted=b'1'} 绕过）是<b>同一类错误</b>——V4 在指出上游缺陷的同时自己又犯了一次。
 * 所以本表的唯一键<b>刻意不含 deleted</b>：配额行按周期开、永不删（没有删除入口），
 * 把 deleted 放进唯一键只会得到「软删一次就再也开不出同一周期」的 B8 同款缺陷。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QuotaPeriodTypeEnum {

    /** 按天，{@code period_key} 形如 {@code 2026-10-26} */
    DAY("DAY", "按天", DateTimeFormatter.ofPattern("yyyy-MM-dd")),

    /** 按月，{@code period_key} 形如 {@code 2026-10}。🔴 存储量 GB·月的出账周期就是它 */
    MONTH("MONTH", "按月", DateTimeFormatter.ofPattern("yyyy-MM")),

    /** 按年，{@code period_key} 形如 {@code 2026} */
    YEAR("YEAR", "按年", DateTimeFormatter.ofPattern("yyyy")),

    /**
     * 不限周期，{@code period_key} 恒为 {@link #TOTAL_KEY}。
     *
     * <p>🔴 它还兼任<b>本租户该资源的开期模板</b>：{@code quota_limit} / {@code price_per_unit} /
     * {@code action_on_exceed} / {@code warn_ratio} 都从这一行复制到新开的 DAY / MONTH / YEAR 行上。
     * 方案 §10.8 只说了「开期时从租户配额模板复制」，但 48 张表里<b>没有</b>模板表——
     * 再建一张就突破了方案自己的表清单，所以用 TOTAL 行承担这个角色：
     * 它本来就是「每租户每资源一行、长期有效」，语义正好。
     * <b>复制而不是引用</b>是硬要求：改模板不能影响已开期的行，否则「上个月按什么价算的」
     * 会随一次配置变更而失去答案（与 {@code price_snapshot} 同一条纪律）。
     */
    TOTAL("TOTAL", "不限周期", null),
    ;

    /** {@link #TOTAL} 的 {@code period_key} 固定值 */
    public static final String TOTAL_KEY = "TOTAL";

    private final String periodType;
    private final String description;
    private final DateTimeFormatter formatter;

    /**
     * 算出「此刻」所属周期的 {@code period_key}
     */
    public String periodKey(LocalDateTime time) {
        return formatter == null ? TOTAL_KEY : formatter.format(time);
    }

    /**
     * 算出「某一天」所属周期的 {@code period_key}
     *
     * <p>存储快照 Job 用它：补跑历史某天的采样时，必须落进<b>那一天所属的月份</b>，
     * 而不是「跑的那一刻」所属的月份——否则月初补跑上月末的数据会把量记到新账期上。
     */
    public String periodKey(LocalDate date) {
        return formatter == null ? TOTAL_KEY : formatter.format(date);
    }

    /**
     * 某个 {@code period_key} 是否<b>已经属于过去</b>的周期
     *
     * <p>🔴 这条判据只有一个用途，但那个用途很要紧：<b>历史账期的配额行只读</b>。
     * 那一行的 {@code price_per_unit} 与 {@code quota_limit} 是当时出账的依据，
     * 允许回头改，等于把「上个月按什么价算的」重新变成可编辑的 ——
     * 而客户手上那份已经付过钱的账单不会跟着变，于是这个问题重新没有答案。
     *
     * <p>⚠️ 与 {@link #TOTAL} 的关系：TOTAL 恒返回 {@code false}（它是长期有效的模板行，
     * 没有「过去」这一说）。{@code formatter == null} 就是 TOTAL 的判据，两处保持一致。
     *
     * <p>🔴 用<b>字符串</b>比较而不是解析成日期：同一个 {@code periodType} 下所有
     * {@code period_key} 都是<b>等宽、零填充</b>的（{@code yyyy-MM-dd} / {@code yyyy-MM} / {@code yyyy}），
     * 于是字典序就是时间序。解析一遍再比不会更准，只会多一个「格式脏了就抛」的失败面 ——
     * 而存量行可能真被手工改脏过，此时判「不可改」比抛异常安全（前者是拒绝一次编辑，
     * 后者会让整个配额页打不开）。
     *
     * @param periodKey 库里那一行的周期。{@code null} 一律按<b>不是过去</b>处理，
     *                  理由同上：拿不准时不要替运维做「这一行可以改」以外的破坏性判断
     */
    public static boolean isPast(QuotaPeriodTypeEnum periodType, String periodKey, LocalDateTime now) {
        if (periodType == null || periodType.formatter == null || periodKey == null) {
            return false;
        }
        return periodKey.compareTo(periodType.periodKey(now)) < 0;
    }

    public static QuotaPeriodTypeEnum of(String periodType) {
        for (QuotaPeriodTypeEnum item : values()) {
            if (item.periodType.equals(periodType)) {
                return item;
            }
        }
        return null;
    }

}
