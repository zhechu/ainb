package cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 结果确定 Response VO —— <b>预览与读取共用这一份</b>
 *
 * <h3>🔴 预览用同一个类，靠 {@link #id} 是否为 {@code null} 区分</h3>
 * 另写一个 {@code QlzgCalcResultPreviewRespVO} 的话，18 个字段要维护两份，
 * 而前端「结果确定」页在预览与已存两种状态下渲染的是<b>同一块</b>版面
 * （算式、离散度警示、大写金额、参与清单）—— 两份 VO 迟早漂，
 * 漂的表现是预览时对、存下来之后少一个字段，而 HTTP 全程 200。
 * 🔴 所以约定就一句：{@code id == null} ⇒ 这是 {@code preview} 的结果，<b>没有落库</b>。
 *
 * <h3>🔴 {@link #rangeLower} / {@link #rangeUpper} 是<b>算</b>出来的，不是列</h3>
 * {@code qlzg_calc_result} 没有区间上下界两列（脚本 04:180-211，V5 数据字典 3704 行也没有），
 * 而 {@code result_value_upper} / {@code result_value_lower} 是 {@code qlzg_calculation} 的列 ——
 * 那是<b>单个方法</b>自己给的区间，与「多方法综合出来的区间」不是一件事。
 * 所以这里的上下界取<b>参与测算的 {@code result_value} 的最小值与最大值</b>：
 * 综合档为 {@code RANGE} 时它就是提交值的合法范围，
 * 其余四档它是「这几个方法差多远」的展示（与 {@link #deviationRate} 同一个事实的两种说法）。
 * 🔴 刻意<b>不</b>为它加一列 / 不写脚本 17：V5 的数据字典没有它，
 * 加列等于替规范发明 schema，而它能从参与清单确定性算出来。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 结果确定 Response VO")
@Data
public class QlzgCalcResultRespVO {

    @Schema(description = "结果确定编号。🔴 为 null 表示这是 preview 的结果、没有落库", example = "256")
    private Long id;

    @Schema(description = "所属报告编号。🔴 I3 期恒为 null，I4 成文时由 bindReport 回填", example = "8192")
    private Long reportId;

    @Schema(description = "标的编号", example = "1024")
    private Long subjectId;

    @Schema(description = "标的名称（拼装字段，不落库）", example = "某住宅一套")
    private String subjectName;

    @Schema(description = "参与综合的测算编号，顺序即报告上的展示顺序", example = "[4096, 4097]")
    private List<Long> calculationIds;

    @Schema(description = "综合方式：SINGLE / ARITHMETIC_MEAN / WEIGHTED / RANGE / PROFESSIONAL_JUDGMENT",
            example = "ARITHMETIC_MEAN")
    private String combineType;

    @Schema(description = "综合方式说明（拼装字段，不落库）", example = "算术平均")
    private String combineTypeDescription;

    /**
     * 权重，🔴 键是<b>测算编号的字符串形式</b>，值是 {@code {"weight": …, "reason": …}}
     *
     * <p>⚠️ MySQL 的 {@code json} 列会按键长<b>升序</b>重排对象的键，
     * 所以这里的遍历顺序<b>不保证</b>与 {@link #calculationIds} 一致。
     * 要按参与顺序渲染就用 {@link #participants}（它是数组，不重排）。
     */
    @Schema(description = "权重与理由，键是测算编号的字符串形式。"
            + "🔴 仅 WEIGHTED 档非空，其余档为 null")
    private Map<String, Object> weights;

    @Schema(description = "最终评估值（元）——🔴 报告正文引用的那个数，"
            + "不是 qlzg_calculation.result_value", example = "1234567.89")
    private BigDecimal finalValue;

    @Schema(description = "最终单价（元/㎡）。🔴 SINGLE 档取那一次测算自己的单价"
            + "（output_snapshot.unit_price），其余档由 finalValue ÷ 建筑面积算；"
            + "建筑面积缺失或该标的没有单价口径时为 null，原因见 unitPriceReason", example = "12345.68")
    private BigDecimal finalUnitPrice;

    @Schema(description = "单价口径（拼装字段，不落库）", example = "建筑面积")
    private String unitPriceBasis;

    @Schema(description = "单价算不出来的原因（拼装字段，不落库）。"
            + "🔴 只在 finalUnitPrice 为 null 时非空——一个空白格与一句「建筑面积没填」"
            + "在报告上是两件事，前者读的人会以为是 0")
    private String unitPriceReason;

    @Schema(description = "中文大写金额 → R07 一致性校验。🔴 由 finalValue 生成，不接受提交",
            example = "壹佰贰拾叁万肆仟伍佰陆拾柒元捌角玖分")
    private String finalValueInWords;

    @Schema(description = "价值类型", example = "市场价值")
    private String valueType;

    @Schema(description = "取舍理由 → R08（BLOCK）", example = "本标的所在片区近半年同类成交活跃……")
    private String determinationReason;

    @Schema(description = "各方法结果的离散度（比率，不是百分数）→ R09（WARN，阈值 0.20）。"
            + "🔴 由 Service 算，不接受提交", example = "0.2000")
    private BigDecimal deviationRate;

    /**
     * R09 的<b>预选</b>警示，形状与召回面板那条 R32 警示一致（I2-e 已与用户确认）
     *
     * <p>🔴 阈值与离散度都<b>拼</b>进这句话，不写死在字符串里 ——
     * 写死的话 I5 把阈值改成机构可调之后，这句话就开始说谎，
     * 而说谎的警示比没有警示更坏（评估师会开始忽略所有警示）。
     */
    @Schema(description = "R09 离散度警示（拼装字段，不落库）。"
            + "🔴 为 null 表示未超阈值——恒为 null 的字段是噪音")
    private String deviationWarning;

    @Schema(description = "参与测算结果的最小值（拼装字段，不落库）。见类注释", example = "987654.32")
    private BigDecimal rangeLower;

    @Schema(description = "参与测算结果的最大值（拼装字段，不落库）。见类注释", example = "1234567.89")
    private BigDecimal rangeUpper;

    /**
     * 综合算式文本（拼装字段，不落库）
     *
     * <p>🔴 <b>读时算</b>而不是写时存：它是参与的各次测算的结果值的确定性函数，
     * 存下来就是第二份口径 —— 改了措辞之后，库里新旧两行各说一套，
     * 而报告要撑 30 年档案。I3-e 的计算成果表 Excel 直接复用这一句。
     *
     * <p>⚠️ 它与 {@code qlzg_provenance.formula_text} 出自<b>同一个方法</b>
     * （{@code QlzgCalcResultServiceImpl#combineFormulaText}），但不是同一份存储：
     * 溯源那一份在结果确定那一刻就<b>冻结</b>了
     * （{@code QlzgCalcResultServiceImpl#writeCombineProvenance}），本字段每次读都重算。
     * 🔴 所以日后改了这个方法的措辞，<b>界面上会变、档案里那一行不会变</b> ——
     * 那是刻意的（档案要能证明「当年举给评估师看的是哪一句」），
     * 别把「两边对不上」当成 bug 去「同步」，同步的办法只有把已定稿的溯源行改掉，
     * 而 {@code qlzg_provenance} 是追加表。
     */
    @Schema(description = "综合算式文本（拼装字段，不落库）",
            example = "算术平均：(1234567.89 + 987654.32) / 2 = 1111111.11 元")
    private String combineFormulaText;

    @Schema(description = "参与综合的各次测算（拼装字段，不落库）。"
            + "🔴 是数组不是对象，顺序与 calculationIds 一致——MySQL 的 json 列不重排数组")
    private List<Participant> participants;

    /**
     * 溯源编号列表，弱引用 {@code qlzg_provenance.id}
     *
     * <p>🔴 只有<b>综合环节自己</b>写出的那一条（{@code writeCombineProvenance}，
     * {@code source_type} 是 {@code CALC} 而不是 {@code CALC_RESULT} ——
     * 溯源表的来源类型取的是「依据是什么」，而综合结论的依据就是各次测算）。
     * 各次测算自己的溯源在 {@code QlzgCalculationRespVO#provenanceIds} 上，
     * 两列<b>不要合并</b>，理由写在 {@code QlzgCalcResultDO} 那一段里。
     *
     * <p>🔴 计算成果表 Excel 靠它把「最终评估值」那一格的批注接到真实的那一行溯源上
     * （{@code QlzgCalcSheetExporter#resultComment}）。此前本字段没有暴露，
     * 那一格只能写「本表不抄录」，而 D8 要的是「随机点 10 个数字，
     * 内容 100% 来自 {@code qlzg_provenance}」。
     */
    @Schema(description = "综合环节自己写出的溯源编号（不是各次测算的那些，"
            + "它们在 QlzgCalculationRespVO 的同名字段上）。🔴 预览时为 null",
            example = "[7001]")
    private List<Long> provenanceIds;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    /**
     * 一次参与的测算
     *
     * <p>🔴 带 {@code status}：本行存下来之后，那次测算<b>仍可能</b>被标 {@code STALE}
     * （参数或案例集一变引擎就自动标）。列表上把它显示出来，
     * R11（{@code calc.staleCount == 0}，BLOCK）判的就是这件事，
     * 而评估师在结果确定页看到「依据里有一次是待重算的」才知道要回去重跑。
     */
    @Schema(description = "一次参与的测算")
    @Data
    public static class Participant {

        @Schema(description = "测算编号", example = "4096")
        private Long calculationId;

        @Schema(description = "评估方法码", example = "MARKET_COMPARISON")
        private String methodCode;

        @Schema(description = "评估方法名（拼装字段）", example = "市场比较法")
        private String methodName;

        @Schema(description = "测算状态：SUCCESS / FAILED / STALE", example = "SUCCESS")
        private String status;

        @Schema(description = "测算结果值（元）", example = "1234567.89")
        private BigDecimal resultValue;

        @Schema(description = "权重，🔴 仅 WEIGHTED 档非空", example = "0.6000")
        private BigDecimal weight;

        @Schema(description = "权重的理由，🔴 仅 WEIGHTED 档非空")
        private String weightReason;
    }

}
