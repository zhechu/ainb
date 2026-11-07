package cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo;

import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotRespVO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 测算详情 Response VO —— 「结果确定」页与 I4 报告正文共用的那一份
 *
 * <h3>🔴 为什么详情要单开一个 VO，而不是把三张表塞进 {@code QlzgCalculationRespVO}</h3>
 * 列表页要的是「这个标的跑过哪几次测算、各自什么状态、结果多少」，
 * 一次查十行；把冻结口径与案例终选一起带上的话，
 * 每一行都要多两次查询（{@code qlzg_param_snapshot} / {@code qlzg_case_match}），
 * 十行就是二十次。详情页只有一行，那两次查询花得起。
 *
 * <h3>🔴 {@link #steps} 与 {@link #disclosures} 从 {@code output_snapshot} 里<b>抄出来</b>放平</h3>
 * 不是重复：报告正文与「结果确定」页都要按步骤渲染一张表，
 * 让它们各自去 {@code outputSnapshot} 里挖 {@code steps} 键的话，
 * 键名就散在两处前端代码里 —— 而后端改一次键名，两处会坏得不一样。
 * 抄出来放平之后，键名只在后端一处。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 测算详情 Response VO")
@Data
public class QlzgCalculationDetailRespVO {

    @Schema(description = "测算本身", requiredMode = Schema.RequiredMode.REQUIRED)
    private QlzgCalculationRespVO calculation;

    @Schema(description = "本次冻结的全部口径。🔴 R36 判的就是这一份的 source_type")
    private List<QlzgParamSnapshotRespVO> frozenParams;

    @Schema(description = "本次召回的全部候选，含被剔除的。"
            + "🔴 未终选的那些同样在列——「为什么没用那条更近的案例」的答案存在那一行里")
    private List<CaseMatch> caseMatches;

    @Schema(description = "算式步骤，按 step_order 升序")
    private List<Step> steps;

    @Schema(description = "强制披露项。🔴 键名与内容都由方法实现决定，"
            + "例如成本法恒有一条 land_excluded（结果只含建筑物不含土地）")
    private Map<String, Object> disclosures;

    @Schema(description = "结果指纹。🔴 覆盖值不覆盖编号：同一份口径重算，指纹不变")
    private String fingerprint;

    @Schema(description = "结果值（元），从 calculation.outputSnapshot 抄出来放平")
    private BigDecimal resultValue;

    @Schema(description = "算式总述文本")
    private String formulaText;

    /**
     * 一条算式步骤
     *
     * <p>🔴 与 {@code CalcResult.Step} 字段同名同序，刻意<b>不</b>直接返回那个 record：
     * record 的组件名会原样变成 JSON 键名，而它是引擎内部的词表；
     * 接口契约要能被前端与 I3-e 的 Excel 导出稳定引用，就得自己有一份。
     */
    @Schema(description = "一条算式步骤")
    @Data
    public static class Step {

        @Schema(description = "步骤序号，从 1 开始", example = "1")
        private Integer stepOrder;

        @Schema(description = "步骤码", example = "adj_transaction")
        private String code;

        @Schema(description = "步骤名", example = "交易情况修正")
        private String label;

        @Schema(description = "这一步的算式文本，含代进去的数", example = "12345.68 × 1.02 = 12592.59")
        private String formulaText;

        @Schema(description = "这一步的输出值", example = "12592.59")
        private BigDecimal output;
    }

    /**
     * 一条案例终选记录 —— {@code qlzg_case_match} 的一行的接口形状
     */
    @Schema(description = "一条案例终选记录")
    @Data
    public static class CaseMatch {

        @Schema(description = "匹配记录编号", example = "30001")
        private Long id;

        @Schema(description = "案例编号", example = "2048")
        private Long caseId;

        @Schema(description = "案例摘要（拼装字段：小区名 + 地址）", example = "某小区 某路 1 号")
        private String caseSummary;

        @Schema(description = "成交价（元）", example = "1200000.00")
        private BigDecimal transactionPrice;

        @Schema(description = "建筑面积（㎡）", example = "96.50")
        private BigDecimal buildingArea;

        @Schema(description = "单价（元/㎡）", example = "12435.23")
        private BigDecimal unitPrice;

        @Schema(description = "成交日。🔴 与 dealDateDiffDays 配对：前者是事实、后者是算出来的差",
                example = "2025-08-01")
        private LocalDate transactionDate;

        @Schema(description = "还原价（元）。为空表示这条案例没有还原价", example = "1150000.00")
        private BigDecimal realPriceRestored;

        @Schema(description = "还原理由。🔴 realPriceRestored 非空时非空——"
                + "改了价格而不写为什么，报告上那个数就没有依据")
        private String restoreReason;

        @Schema(description = "成交日与评估基准日相差天数。🔴 R32 的判据", example = "400")
        private Long dealDateDiffDays;

        @Schema(description = "打分", example = "87.5000")
        private BigDecimal score;

        @Schema(description = "逐项打分明细")
        private Map<String, Object> scoreDetail;

        @Schema(description = "命中的召回层号", example = "[1, 2, 3]")
        private List<Integer> recallLayerHits;

        @Schema(description = "是否终选：1 是 / 0 否", example = "1")
        private Integer selected;

        @Schema(description = "终选人", example = "1")
        private Long selectedBy;

        @Schema(description = "终选时间")
        private LocalDateTime selectedAt;

        @Schema(description = "剔除理由。🔴 HITL 第 ② 闸：selected=0 时非空")
        private String rejectedReason;

        @Schema(description = "名次（冻结当时的顺序，不是重新召回的顺序）", example = "1")
        private Integer sort;
    }

}
