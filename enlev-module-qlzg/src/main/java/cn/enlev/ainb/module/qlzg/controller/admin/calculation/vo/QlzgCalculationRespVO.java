package cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 测算 Response VO
 *
 * <p>🔴 {@code inputSnapshot} / {@code outputSnapshot} 两个 {@code json} 列<b>原样给前端</b>，
 * 不在后端拆成强类型字段。理由与 {@code QlzgCalculationDO} 类注释里
 * 「不为任何评估方法建列」是同一条：24 个方法各有各的输入输出形状，
 * 拆成强类型的话每加一个方法就要改一次 VO，
 * 而前端拿到的是一个「大部分字段为 null」的宽对象 —— 那比一个 Map 更难用。
 * 键名（{@code result_value} / {@code steps} / {@code disclosures}）就是
 * I5 那个 {@code calc.*} 事实 loader 的词表，一份词表两处用，不分叉。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 测算 Response VO")
@Data
public class QlzgCalculationRespVO {

    @Schema(description = "测算编号", example = "4096")
    private Long id;

    @Schema(description = "所属报告编号。🔴 I3 期恒为 null，I4 成文时由 bindReport 回填",
            example = "8192")
    private Long reportId;

    @Schema(description = "标的编号", example = "1024")
    private Long subjectId;

    @Schema(description = "标的名称（拼装字段，不落库）", example = "某住宅一套")
    private String subjectName;

    @Schema(description = "评估方法码", example = "MARKET_COMPARISON")
    private String methodCode;

    @Schema(description = "评估方法名（拼装字段，不落库）", example = "市场比较法")
    private String methodName;

    @Schema(description = "输入快照")
    private Map<String, Object> inputSnapshot;

    @Schema(description = "输出快照")
    private Map<String, Object> outputSnapshot;

    @Schema(description = "引擎版本。🔴 结果与它绑定：改了算式而没升版本，"
            + "两份不同口径的结果在档案里无法区分", example = "1.0.0")
    private String engineVersion;

    @Schema(description = "测算结果值（元）", example = "1234567.89")
    private BigDecimal resultValue;

    @Schema(description = "结果区间上限", example = "1300000.00")
    private BigDecimal resultValueUpper;

    @Schema(description = "结果区间下限", example = "1200000.00")
    private BigDecimal resultValueLower;

    @Schema(description = "单价（元/㎡）。🔴 拼装字段，取自 output_snapshot.unit_price，"
            + "本表没有这一列（结果值与区间是所有方法都有的，单价不是）。"
            + "算不出单价的方法与建筑面积缺失的情形都为 null", example = "12345.68")
    private BigDecimal unitPrice;

    @Schema(description = "耗时毫秒", example = "37")
    private Integer durationMs;

    @Schema(description = "状态：SUCCESS / FAILED / STALE", example = "SUCCESS")
    private String status;

    @Schema(description = "状态说明（拼装字段，不落库）", example = "成功")
    private String statusDescription;

    @Schema(description = "失败原因。🔴 只在 status=FAILED 时非空，取自 output_snapshot.error_message")
    private String errorMessage;

    @Schema(description = "本次测算写出的全部溯源编号，来自 qlzg_provenance。"
            + "🔴 是三类混在一份清单里，顺序固定为【PARAM → CASE → CALC】："
            + "④ 冻结口径逐参数一行 PARAM、⑤ 逐条终选案例一行 CASE、"
            + "⑦ 逐计算步一行 CALC（见 QlzgCalculationServiceImpl#runCalculation）。"
            + "清单本身不带类型，要按类型分得用编号回查 qlzg_provenance.source_type")
    private List<Long> provenanceIds;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
