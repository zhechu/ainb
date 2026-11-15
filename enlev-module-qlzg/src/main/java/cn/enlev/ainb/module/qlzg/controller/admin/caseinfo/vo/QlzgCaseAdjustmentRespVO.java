package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 管理后台 - 因素级修正明细 Response VO
 *
 * <p>一行 = 一个案例（或估价对象自身）× 一个因素项。住宅品类一个标的是 212 行
 * （53 项 × 4 列：对象自身 + 3 个案例），本 VO 就是那张网格的一格。
 *
 * <h3>🔴 {@link #editable} 由服务端算，前端<b>不要</b>自己判 {@code frozenAt != null}</h3>
 * 「冻了还能不能改」的答案不在这一行上，而在<b>标的</b>上：
 * 标的名下没有任何非 DRAFT 报告时允许解冻重填（评估师跑完测算才发现填错、
 * 此时还没出报告，是真实且常见的顺序），一旦有成文报告就永久锁死。
 * 那个判据要查 {@code qlzg_report}，前端手里没有这份数据 ——
 * 让前端按 {@code frozenAt} 判的话，它会在一批<b>本来能改</b>的行上把输入框置灰，
 * 评估师只能重新发起一次测算（而重算聚合出的还是同一批系数，白跑一趟）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 因素级修正明细 Response VO")
@Data
public class QlzgCaseAdjustmentRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "900")
    private Long subjectId;

    @Schema(description = "案例编号；0 表示估价对象自身那一列，不是一条案例",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "55")
    private Long caseId;

    @Schema(description = "🔴 是不是估价对象自身那一列（caseId == 0）。"
            + "单独给一个布尔，是为了不让前端去认 0 这个哨兵值 —— 哨兵一旦在前端散开，"
            + "哪天改成 NULL 或负数就要改 N 处", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "false")
    private Boolean subjectSelf;

    @Schema(description = "因素键，取自品类 param_schema 里声明了 factor_group 的那一项",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "location_orientation")
    private String factorKey;

    @Schema(description = "修正系数，100 制：100 = 与估价对象无差异，102 = 案例优 2%。"
            + "🔴 可空表示「这一格还没填」，聚合时按无差异补 100", example = "102")
    private BigDecimal coefficient;

    @Schema(description = "估价对象在这一项上的取值，展示用文本（数值型与文本型共用一列）",
            example = "南")
    private String subjectValue;

    @Schema(description = "案例在这一项上的取值，展示用文本", example = "东南")
    private String caseValue;

    @Schema(description = "取值理由 / 判断说明 —— R36「有没有依据」在因素级的落点",
            example = "正南>东南>西南>正东>东北>正北/正西>西北")
    private String judgementNote;

    @Schema(description = "取值参照的版本化参考表编码。🔴 MVP 一律为空，"
            + "参考表本身存 qlzg_param.value_json，版本化的配置表是 I5 的活",
            example = "ref_floor_price_diff_city")
    private String refTableCode;

    @Schema(description = "冻结时刻。🔴 非空即不可变（能不能改要看 editable，见类注释）")
    private LocalDateTime frozenAt;

    @Schema(description = "冻结本行的那次测算编号，审计用：三年后翻档案时"
            + "能把它与 qlzg_param_snapshot 上同一 calculation_id 的那批系数对上", example = "7001")
    private Long calculationId;

    @Schema(description = "🔴 本行现在能不能改。判据见类注释，前端只管置灰",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean editable;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "最后更新时间")
    private LocalDateTime updateTime;

}
