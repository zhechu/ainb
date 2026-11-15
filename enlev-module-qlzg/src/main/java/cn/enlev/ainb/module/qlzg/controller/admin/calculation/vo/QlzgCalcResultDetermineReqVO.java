package cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 结果确定（多方法综合）Request VO —— §11.4.3
 *
 * <h3>🔴 这里<b>刻意</b>不给 {@code calculationIds} 挂 {@code @NotEmpty}、
 * 不给 {@code determinationReason} 挂 {@code @NotBlank}</h3>
 * 两者的空值都要落到 {@code ErrorCodeConstants} 里那两条<b>有内容</b>的错误码上
 * （{@code CALC_RESULT_CALCULATION_REQUIRED} / {@code CALC_RESULT_DETERMINATION_REASON_REQUIRED}），
 * 而 Bean Validation 会<b>先</b>拦下来、给一句「不能为空」，
 * 于是那两条错误码永远走不到 —— 评估师拿不到「请先跑测算」这句话，
 * 也拿不到「法第 26 条要求说明取舍」这个理由。
 * {@code @Size(max = 2000)} 留着：那是列宽，服务层重复一遍没有意义。
 *
 * <h3>🔴 没有 {@code deviationRate} 这个字段，也不许加</h3>
 * 见 {@code QlzgCalcResultDO#deviationRate}：让评估师自己填离散度，
 * 等于让他自己决定 R09 触发不触发。它由 Service 从参与的各次测算算出来。
 *
 * <h3>🔴 没有 {@code finalValueInWords}，也不许加</h3>
 * 由 Service 从 {@code finalValue} 生成（{@code QlzgMoneyWords#toWords}）。
 * 收前端提交的话，R07（大小写金额一致，BLOCK）就变成一句「他自己填的和他自己填的相等」——
 * 恒真，而恒真的 BLOCK 规则比没有这条规则更坏。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 结果确定 Request VO")
@Data
public class QlzgCalcResultDetermineReqVO {

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "标的编号不能为空")
    private Long subjectId;

    /**
     * 参与综合的测算编号，🔴 <b>顺序敏感</b>
     *
     * <p>顺序决定两件事：{@code calculation_ids} 这个 json 数组的存储顺序，
     * 以及 {@code combineFormulaText} 里各项出现的顺序。
     * 🔴 前端提交上来之前必须排序（按测算编号或按方法码都行，但<b>要固定</b>）：
     * 同样的三次测算、不同的提交顺序，会生成两句不同的算式文本，
     * 而 D5 的验收判据①是「同输入两次跑，结果 JSON 的哈希相同」——
     * 算式文本在那个 JSON 里。
     */
    @Schema(description = "参与综合的测算编号，顺序即报告上的展示顺序",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[4096, 4097]")
    @NotNull(message = "参与综合的测算清单不能为空")
    private List<Long> calculationIds;

    @Schema(description = "综合方式：SINGLE / ARITHMETIC_MEAN / WEIGHTED / RANGE / PROFESSIONAL_JUDGMENT",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "ARITHMETIC_MEAN")
    @NotBlank(message = "综合方式不能为空")
    private String combineType;

    /**
     * 权重清单，🔴 仅 {@code WEIGHTED} 档必填，其余四档传上来<b>被忽略</b> —— 不是报错
     *
     * <p>忽略而不是拒，与下面 {@link #finalValue} 在前三档被忽略是<b>同一条规则</b>：
     * 两者都不参与那一档的计算，所以忽略不会改变任何数值；
     * 而前端表单在五档之间切换时残留值是常态（禁用不等于清空），
     * 为它报一次错会让「换个综合方式」这个动作莫名失败。
     *
     * <p>🔴 忽略的同时<b>也不落库</b>：{@code QlzgCalcResultServiceImpl} 在非
     * {@code WEIGHTED} 档把 {@code weights} 置成 {@code null}，不是原样存下来。
     * 存下来的话三年后翻档案的人会以为那份权重生效了，
     * 而算式用的是等权平均 —— 这才是真正要防的那件事。
     */
    @Schema(description = "权重清单，仅 WEIGHTED 档必填且必须逐项覆盖参与测算；其余档被忽略")
    @Valid
    private List<WeightItem> weights;

    /**
     * 最终评估值，🔴 仅 {@code RANGE} 与 {@code PROFESSIONAL_JUDGMENT} 两档由前端给
     *
     * <p>其余三档由 Service 算（单一方法取那一次的结果值、算术平均、加权和），
     * 前端传上来也<b>被忽略</b> —— 不是报错。
     * 🔴 忽略而不是报错的理由：前端表单在五档之间切换时，
     * 那个输入框的值残留是很常见的（禁用不等于清空），
     * 为它报一次错会让「换个综合方式」这个动作莫名失败。
     * 而它不可能改变结果：这三档的值是算出来的。
     */
    @Schema(description = "最终评估值（元），仅 RANGE / PROFESSIONAL_JUDGMENT 两档需要给",
            example = "1200000.00")
    private BigDecimal finalValue;

    /**
     * 🔴 存的是<b>码</b>不是中文，与 {@code qlzg_project.value_type} 同一套
     * （六个码的唯一事实源是前端 {@code constants.ts} 的 {@code VALUE_TYPE_OPTIONS}）。
     * 结果确定页那个下拉框默认取项目上登记的那一个、<b>可以改</b>，
     * 所以本列与项目行<b>可以不一致</b> —— 装配器的「市场价值(万元)」守卫因此先读这里。
     * 🔴 这一处 {@code example} 原先写的是中文「市场价值」，而这串码在本仓有<b>三份</b>拷贝
     * （前端词表 / 项目行的 {@code example} / 这里），它说反了口径，
     * 照着它写出来的守卫会让每一份真报告的两个金额格恒印 {@code 【缺值】}。
     */
    @Schema(description = "价值类型（码）：MARKET_VALUE / INVESTMENT_VALUE / VALUE_IN_USE / "
            + "LIQUIDATION_VALUE / RESIDUAL_VALUE / MARKET_RENT", example = "MARKET_VALUE")
    @Size(max = 32, message = "价值类型最长 32 个字符")
    private String valueType;

    /**
     * 取舍理由 → R08（BLOCK）
     *
     * <p>🔴 写的时候就要过三道：非空、≥ 50 字、剔掉禁语之后还剩东西。
     * 三道都是 {@code ErrorCodeConstants} 里 045–047 那三条，理由写在那段的注释里。
     */
    @Schema(description = "取舍理由：为什么取这个值。法第 26 条要求「综合分析」，"
            + "这句话是它的书面体现，也是复核人最看重的地方",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "本标的所在片区近半年同类成交活跃，可比案例三条均来自同一小区且成交日在基准日前后 90 天内，"
                    + "市场比较法的修正幅度均在 5% 以内，参数可靠度最高；收益法所用的资本化率取自本市 2026 年公布的"
                    + "住宅类基准值，与本标的的租约水平存在差异，故采信市场比较法结果，收益法结果仅作参考。")
    @Size(max = 2000, message = "取舍理由最长 2000 个字符")
    private String determinationReason;

    /**
     * 一项权重
     *
     * <p>🔴 <b>除了数值还要有理由</b>：§11.4.3 原文是「{@code weights}：加权时的权重<b>及理由</b>」，
     * 而 {@code QlzgCalcResultDO#weights} 的旧注释写的是「值是权重」。
     * 以 V5 为准 —— 一个只有数值的权重，回答不了质询现场那句「凭什么它占 60%」。
     */
    @Schema(description = "一项权重")
    @Data
    public static class WeightItem {

        @Schema(description = "测算编号，必须在 calculationIds 里", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "4096")
        @NotNull(message = "权重的测算编号不能为空")
        private Long calculationId;

        /**
         * 权重，🔴 全部项之和必须<b>正好</b>是 1
         *
         * <p>「正好」是 {@code compareTo(BigDecimal.ONE) == 0}，不是容差。
         * 三分之一写不成有限小数，所以三项只能写 0.3334/0.3333/0.3333。
         */
        @Schema(description = "权重（0 到 1，全部项之和必须正好是 1）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "0.6000")
        @NotNull(message = "权重不能为空")
        private BigDecimal weight;

        /**
         * 这个权重的理由，🔴 <b>刻意不挂</b> {@code @NotBlank}
         *
         * <p>空理由要落到 {@code CALC_RESULT_WEIGHT_REASON_REQUIRED} 上，
         * 那条错误码带着<b>测算编号</b>（「测算「4096」的权重必须写明理由」），
         * 而 Bean Validation 只会说「权重的理由不能为空」——
         * 三项权重里少写哪一项的理由，评估师得自己回去数。
         */
        @Schema(description = "这个权重的理由", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "本标的所在片区成交活跃，可比案例与标的同小区，市场比较法可靠度最高")
        @Size(max = 500, message = "权重理由最长 500 个字符")
        private String reason;
    }

}
