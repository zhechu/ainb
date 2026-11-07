package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.hutool.core.util.StrUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;

/**
 * 单价快照 —— 写进 {@code infra_file_usage_log.price_snapshot} 与
 * {@code infra_storage_snapshot.price_snapshot} 的那段 JSON
 *
 * <h3>🔴 它回答的唯一问题是「你凭什么按这个价算」</h3>
 * 方案 §1.9 第五步把「查看单价快照」列为对账页的<b>刚需</b>，§11.14.1 纪律 ② 把它上升成纪律：
 * <b>单价可以改，历史账单不能跟着变</b>。所以这里存的四个值全部是<b>当时</b>的：
 * 当时的维度、当时的单位、当时的单价、以及这个价是从哪一行配额上取来的。
 *
 * <p>🔴 {@link #quotaId} 不是凑数的：客户对账时的下一句一定是「那这一行配额又是怎么来的」，
 * 顺着它能走到 {@code infra_resource_quota} 上那个具体周期的行（开期时从模板<b>复制</b>出来的快照，
 * 见 {@code QuotaPeriodTypeEnum#TOTAL} 的注释）。少了它，
 * 「单价 0.5」与「单价 0.5 是 2026-10 这个账期从模板复制来的」在数据上无法区分。
 *
 * <h3>⚠️ {@code null} 与「单价 0」是两件完全不同的事，本类负责把这个区别保住</h3>
 * <ul>
 *   <li>{@code price_snapshot} 为 {@code NULL} / 空串 = <b>没有配过单价</b>，
 *       这一项在账单上标「未定价」，用量照列、金额留空；</li>
 *   <li>{@code pricePerUnit} = 0 = 有人明确决定<b>不收这一项的钱</b>，金额是 ¥0.00。</li>
 * </ul>
 * 把两者混成一个的表现是：一个从来没配过配额的租户，账单上每一行都写着 ¥0.00，
 * 看起来像「免费」，实际上是「没人定价」—— 而这两句话在商务上是天差地别的。
 *
 * @param resourceType  计费维度，取自 {@code ResourceTypeEnum}
 * @param unit          计量单位（GB / 次 / 页 / token）。🔴 也是快照：
 *                      改了配额行的 {@code unit} 不能让历史账单的单位跟着变
 * @param pricePerUnit  单价，对应 {@code infra_resource_quota.price_per_unit}（{@code decimal(12,6)}）。
 *                      {@code null} 表示那一行没有配单价
 * @param quotaId       单价来源的配额行编号
 * @author 走进新时代
 */
public record MeteringPriceSnapshot(String resourceType, String unit,
                                    BigDecimal pricePerUnit, Long quotaId) {

    private static final Logger log = LoggerFactory.getLogger(MeteringPriceSnapshot.class);

    /**
     * 序列化成落库的 JSON
     *
     * @return {@code snapshot} 为 null 时返回 {@code null}（不是 {@code "null"} 四个字符）
     */
    public static String toJson(MeteringPriceSnapshot snapshot) {
        return snapshot == null ? null : JsonUtils.toJsonString(snapshot);
    }

    /**
     * 从库里读回来
     *
     * <p>🔴 解析不出来按「没有单价」处理、只 WARN，<b>不抛</b>。这一列是 {@code varchar(512)}
     * 的自由文本，写坏的来源是历史数据与手工修库；在读账单的地方抛出去的后果是
     * <b>整个月的账单打不开</b> —— 而客户此刻要看的恰恰是坏数据旁边那几行好数据。
     *
     * @return {@code null} 表示这一行<b>没有单价快照</b>，见类注释里「null 与单价 0」那一节
     */
    public static MeteringPriceSnapshot parse(String json) {
        if (StrUtil.isBlank(json)) {
            return null;
        }
        MeteringPriceSnapshot snapshot = JsonUtils.parseObjectQuietly(json, MeteringPriceSnapshot.class);
        if (snapshot == null) {
            log.warn("[parse][单价快照({}) 解析不出来，本项按「未定价」出账 —— 用量照列、金额留空]", json);
        }
        return snapshot;
    }

    /**
     * 这个快照有没有一个可用的单价
     *
     * <p>🔴 {@code pricePerUnit == null} 与 {@code == 0} 在这里必须分开：
     * 前者是「没定价」（账单上不能写金额），后者是「定价为 0」（金额就是 ¥0.00）。
     */
    public boolean hasPrice() {
        return pricePerUnit != null;
    }

}
