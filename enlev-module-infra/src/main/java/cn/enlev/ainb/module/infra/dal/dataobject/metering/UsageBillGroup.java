package cn.enlev.ainb.module.infra.dal.dataobject.metering;

import lombok.Data;

/**
 * 账单的一个分组：「某种计量方式 × 某个单价快照」上的用量合计
 *
 * <p>不是表，是 {@code FileUsageLogMapper} 那几条 {@code GROUP BY meter_kind, price_snapshot}
 * 查询的 resultType。
 *
 * <h3>🔴 为什么必须按 {@code price_snapshot} 分组，而不是先求和再乘一个单价</h3>
 * 单价是<b>逐行</b>快照的（§11.14.1 纪律 ②），所以同一个月的同一类用量完全可能横跨两个价：
 * 运维在 15 号把出口单价从 ¥0.5 改成 ¥0.8，那么 1—14 号的行按 0.5 算、15 号之后按 0.8 算。
 * 「先把字节加起来、再乘当前单价」的做法会得到一个<b>两边都不是</b>的数，
 * 而且它对不上任何一份可复算的清单 —— 客户拿自己的 OSS 账单来对的时候，
 * 我们连「这一笔是怎么算出来的」都写不出来。
 *
 * <p>⚠️ 分组的代价是：一个月内改过 N 次单价，账单上这一项就有 N 行。
 * 这不是噪音，这正是「查看单价快照」那个按钮要展开给人看的东西（§1.9 第五步）。
 *
 * <h3>🔴 为什么还要按 {@code meter_kind} 分组</h3>
 * 账单上每一行都要带 [已对账] / [暂估] 标记（§1.9 第三步之二 输出），
 * 而「哪些字节是已对账的」只能按计量方式判：
 * {@code RECONCILED} 读 {@code actual_bytes}，{@code INTENT} / {@code RELAY} 读 {@code bytes}。
 * 混在一个组里求和，就会把两个口径的字节加成一个数 ——
 * 而 §11.14.1 说得很重：「谁把这两个数混成一个，谁的账单就一定对不上客户手上那份 OSS 账单」。
 *
 * <p>🔴 用显式 {@code AS xxx} 别名，不靠 {@code map-underscore-to-camel-case}：
 * 别名是查询自己声明的契约，配置项是全局的、别人可以改。
 * 每一条聚合都包了 {@code COALESCE(..., 0)}：空分组返回 NULL 而不是 0，
 * 而 {@code Long} 字段拿到 NULL 之后调用方少写一个判空就是一个 NPE。
 *
 * @author 走进新时代
 */
@Data
public class UsageBillGroup {

    /**
     * 计量方式，取自 {@code FileUsageMeterKindEnum}
     */
    private String meterKind;

    /**
     * 单价快照 JSON 原文。🔴 可能是 {@code NULL}，也可能是空串 {@code ''}（DDL 的默认值），
     * 两者都表示「这一组没有单价」，由 {@link MeteringPriceSnapshot#parse} 统一收成 null
     */
    private String priceSnapshot;

    /**
     * 行数。转换次数这一项的<b>用量就是它</b>（§1.9：按次不按字节）
     */
    private Long rowCount;

    /**
     * {@code SUM(bytes)}，意图值 / 服务端核实值的合计
     */
    private Long rowBytes;

    /**
     * {@code SUM(actual_bytes)}，只有 {@code RECONCILED} 的行才有值，其余行是 NULL 不计入
     */
    private Long actualBytes;

    /**
     * {@code SUM(page_count)}。OCR 这一项的<b>用量就是它</b>（§1.9：按页）
     */
    private Long pageCount;

}
