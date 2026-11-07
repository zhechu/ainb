package cn.enlev.ainb.module.infra.controller.admin.metering.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 对账页的一行 —— §1.9 第三步那张计量口径表的<b>一行</b>，不是数据库的一行
 *
 * <h3>🔴 {@link #amount} 为 {@code null} 与为 {@code 0} 是两件不同的事</h3>
 * {@code 0} 是「这一项定价就是 ¥0，本期收了 0 元」；{@code null} 是「这一项<b>没有单价</b>，
 * 算不出钱来」。界面上必须把后者显示成「未定价」并且<b>不让它进合计</b> ——
 * 显示成 ¥0.00 的后果是：运维以为自己配好了价、客户以为自己白用了一个月，
 * 两边都拿着一个错数做决定，而没有任何一处报错（§10.8「统计不出来比统计不准危险得多」，
 * 但那是针对用量说的；<b>金额</b>这一栏，「显示 0」比「显示不出来」危险得多）。
 *
 * <h3>🔴 {@link #quantity} 与 {@link #billedQuantity} 是<b>两个数</b>，D10 ⑤ 要求都能看到</h3>
 * 前者是「我们记到的全部用量」，后者是「本次出账实际按它算钱的用量」。
 * 对下行流量而言，出账以<b>对账后</b>为准（§1.9 第三步之二），
 * 于是这两个数的差就是「暂估的那部分」，而它们的比值就是页面上那个 {@code [已对账 98.2%]}。
 * 只给一个数的话，客户拿自己的 OSS 账单来对，我们没有第二个数可以解释差额。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 计量对账 - 账单行 VO")
@Data
public class MeteringBillLineVO {

    @Schema(description = "计费维度，取自 ResourceTypeEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "TRAFFIC_OUT_GB")
    private String resourceType;

    @Schema(description = "维度名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "下行流量")
    private String name;

    @Schema(description = "用量单位", requiredMode = Schema.RequiredMode.REQUIRED, example = "GB")
    private String unit;

    /**
     * 采集点，逐字对应 §1.9 第三步那张表的「采集点」列
     *
     * <p>🔴 这一栏不是装饰。对账页的全部价值就是让客户能自己回答「这个数从哪来的」，
     * 而答案必须是<b>一张具体的表</b>，不能是「系统统计」。
     */
    @Schema(description = "采集点（这个数出自哪张表）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "infra_file_usage_log")
    private String source;

    /**
     * 记到的全部用量。{@code null} 表示<b>本模块量不到</b>（目前只有 TOKEN 一行：
     * 它的数在 {@code agent_usage_log} 里，而 infra 不能反向依赖 agent）
     */
    @Schema(description = "本期记到的全部用量；null 表示本模块量不到，需从 source 那一侧自助查询", example = "213.7")
    private BigDecimal quantity;

    /**
     * 本次出账实际按它算钱的用量
     *
     * <p>🔴 下行流量这一项取的是<b>对账后</b>的值：{@code RECONCILED} 组读 {@code actual_bytes}，
     * {@code INTENT} / {@code RELAY} 组读 {@code bytes}（§1.9 第三步之二）。
     * 其余维度两个数恒等 —— 上行流量与转换、OCR 都是服务端自己量的，没有「对账前 / 对账后」之分。
     */
    @Schema(description = "出账用量（下行流量以对账后为准）", example = "210.2")
    private BigDecimal billedQuantity;

    /**
     * 已对账占比，0~1，4 位小数。🔴 <b>按字节加权</b>，不是按行数 ——
     * 「1000 条里有 980 条对上了」与「213.7 GB 里有 209 GB 对上了」是两回事，
     * 而判据 5（T-2 日之前的 RECONCILED 比例 ≥ 95%）说的是后者
     */
    @Schema(description = "已对账占比（按用量加权），null 表示本项不参与对账", example = "0.9820")
    private BigDecimal reconciledRatio;

    /**
     * 页面上那个 {@code [已对账]} / {@code [暂估]} 标记（§1.9 第五步）
     *
     * <p>🔴 {@code false} 不是错误，是<b>如实</b>：T+1 对账意味着今天的行必然是暂估的。
     * 界面上不能把它渲染成红色告警，否则客户会以为账错了；
     * 但也<b>不能不渲染</b>—— 一个没有标记的暂估数与一个已对账数长得一模一样，
     * 那正是 §11.14.1 要防的「把估算值当确认值用」。
     */
    @Schema(description = "是否已对账（false = 暂估）", requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean reconciled;

    /**
     * 有没有单价
     *
     * <p>🔴 {@code false} 时 {@link #amount} 恒为 {@code null}，且这一行会同时在
     * {@code MeteringBillRespVO#incompleteLines} 里带一条原因。三种来路都算「没有单价」：
     * 没有配额模板行、配额被停用、那一行没配 {@code price_per_unit}
     * （见 {@code MeteringPriceResolver#capture}）。
     * ⚠️ <b>单价配成 0 不算</b>：那是「明确定价为免费」，{@code priced} 为 true、金额为 ¥0.00。
     *
     * <p>🔴 {@code null} 是第三种状态，只出现在 TOKEN 那一行：<b>定价不由本模块掌握</b>。
     * {@code agent_usage_log} 自己算 cost，infra 既读不到那张表（依赖方向是 agent → infra），
     * 也不该替它定价。界面上不要把它渲染成「未定价」——那会让运维去配额表里找一个
     * 压根不由这张表决定的价。
     */
    @Schema(description = "是否有单价快照；null 表示定价不由本模块掌握（仅 TOKEN 行）", example = "true")
    private Boolean priced;

    /**
     * 单价。🔴 一个月内改过 N 次价就有 N 个值，此时本字段给出的是<b>加权后</b>的等效单价
     * （金额 ÷ 用量），而每个真实单价在 {@link #priceSnapshots} 里逐条列出
     */
    @Schema(description = "等效单价（金额 ÷ 出账用量）；未定价时为 null", example = "0.500000")
    private BigDecimal pricePerUnit;

    @Schema(description = "单价快照原文，逐个分组一条。改单价不影响已出账的月份", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<MeteringBillPriceVO> priceSnapshots;

    /**
     * 金额 = Σ(分组用量 × 该分组快照单价)（D10 ③）
     *
     * <p>🔴 <b>不是</b>「合计用量 × 当前单价」，理由见 {@code UsageBillGroup} 的类注释。
     * 2 位小数，HALF_UP。
     */
    @Schema(description = "金额；null 表示未定价（不是 ¥0）", example = "105.10")
    private BigDecimal amount;

    /**
     * 逐行说明。🔴 前端用 {@code pre-wrap} 原样显示，<b>不得</b>当 markdown 渲染
     */
    @Schema(description = "本项说明（含自检结果，例如存储的采样天数）",
            example = "已采样 23/31 天，本项按已积分的 GB·月 计")
    private String note;

    /**
     * 自助查询入口。{@code null} 表示没有（本模块自己的表，明细就在对账差异里）；
     * TOKEN 行给的是 {@code /agent/usage/summary}
     *
     * <p>🔴 BZ-04 要求「对账页要有『{@code agent_usage_log} 记录数 = 0』的按钮」——
     * 客户怀疑「token 那一行为什么是 0」时，必须能自己走一趟那条链路看到 0，
     * 而不是只看到我们写的「MVP 仅 M0」。看不到证据的 0 与「没统计」在客户眼里是同一件事。
     */
    @Schema(description = "自助查询路径；null 表示无独立入口", example = "/agent/usage/summary")
    private String queryPath;

}
