package cn.enlev.ainb.module.infra.controller.admin.metering.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 一个「计量方式 × 单价快照」分组上的用量与金额
 *
 * <p>页面上「查看单价快照」那个按钮展开的就是它（§1.9 第五步：这一项 V5 明确写成刚需）。
 * 它是 {@code UsageBillGroup} 的对外形态：加了金额、去了 JSON 原文里客户不关心的字段。
 *
 * <h3>🔴 为什么要把分组暴露出去，而不是只给一个合计</h3>
 * D10 ③ 的判据是「金额 = Σ(用量 × 快照单价)，<b>手工核算一致</b>」。
 * 只给合计的话，手工核算的前提（每个分组各自的用量与单价）在界面上不存在，
 * 那条判据就退化成「相信我们算的对」—— 而对账页存在的意义恰恰是不必相信。
 *
 * <h3>⚠️ 一个维度在一个账期内出现<b>多行</b>是正常的</h3>
 * 两种情况都会导致多行：① 月中改过单价（于是有两个快照）；
 * ② 一部分行已对账、一部分还是暂估（{@code meter_kind} 不同）。
 * 都不是脏数据，也不该在界面上被折叠成一行 —— 折叠就等于把两个口径加成一个数。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 计量对账 - 单价快照分组 VO")
@Data
public class MeteringBillPriceVO {

    /**
     * 计量方式，取自 {@code FileUsageMeterKindEnum}
     *
     * <p>⚠️ 存储那一行没有这个概念（快照表一整个月只有一行、只有一个价），
     * 那里填 {@code null}，界面上显示成「—」
     */
    @Schema(description = "计量方式：INTENT 意图 / RELAY 服务端核实 / RECONCILED 已对账", example = "RECONCILED")
    private String meterKind;

    /**
     * 计量方式的可读名称。🔴 由后端给出，不在前端做字典映射 ——
     * 三个取值的语义（尤其是「RELAY 不需要对账」）写在 {@code FileUsageMeterKindEnum} 的注释里，
     * 前端再抄一份措辞就会漂移
     */
    @Schema(description = "计量方式的名称", example = "已对账")
    private String meterKindName;

    @Schema(description = "单价；null 表示这一组没有单价（不是 ¥0）", example = "0.500000")
    private BigDecimal pricePerUnit;

    @Schema(description = "单价的单位口径，形如「元 / GB」", example = "元 / GB")
    private String priceUnit;

    /**
     * 单价快照对应的那一行 {@code infra_resource_quota}。
     *
     * <p>🔴 不是凑数的字段：客户问「你这个 0.5 是哪来的」时，
     * 唯一能自证的回答是「配额表里 id = 17 那一行，本月账期，运维在 X 时配的」——
     * 少了这个 id，「快照」就只是一句无法追查的断言。
     */
    @Schema(description = "单价快照来自哪一行 infra_resource_quota", example = "17")
    private Long quotaId;

    /**
     * 本分组<b>计入金额</b>的用量
     *
     * <p>🔴 下行流量已对账的那一组，这里是 {@code actual_bytes} 折算出的 GB，
     * 不是 {@code bytes} —— 否则「用量 × 单价 ≠ 金额」，D10 ③ 的手工核算当场就对不上
     */
    @Schema(description = "本分组计入金额的用量", requiredMode = Schema.RequiredMode.REQUIRED, example = "180.5")
    private BigDecimal quantity;

    @Schema(description = "本分组的行数", example = "412")
    private Long rowCount;

    /**
     * 本分组的金额 = {@link #quantity} × {@link #pricePerUnit}
     *
     * <p>🔴 未定价的分组为 {@code null}，与「¥0」严格区分（理由见 {@code MeteringBillLineVO} 的类注释）
     */
    @Schema(description = "本分组的金额；null = 未定价", example = "90.25")
    private BigDecimal amount;

}
