package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 案例召回预览 Response VO（§11.2.1 / §11.2.4 / §11.2.5）
 *
 * <h3>🔴 金额单位是【元】，与 {@link QlzgCaseRespVO} 同一条约定</h3>
 * 「≈ xxx 万元」由前端派生。理由的正本在 {@link QlzgCaseSaveReqVO} 的类注释里，
 * 这里不重复 —— 重复就是第二份拷贝，而两份拷贝漂移时不报错。
 *
 * <h3>🔴 {@link Candidate#effectiveUnitPrice} 与 {@code caseInfo.unitPrice} 是<b>两个不同的数</b></h3>
 * 前者是「比较法该用的单价」=（还原价 ?? 成交价）÷ 建筑面积，
 * 后者是「录入时填的那个单价」= 成交价的单价（允许覆盖，但只允许差 5% 以内）。
 * 一条做过还原的案例，两者可以差 20%。
 * <p>🔴 召回卡片上<b>只显示前者</b>：把两个单价并排放在一张卡片上，
 * 评估师无法判断哪一个该抄进报告，而抄错的那一个会一路带到评估值里。
 * 后者要看请点进案例详情 —— 那张页面上有还原理由与依据，
 * 是判断「该用哪个价」的上下文，召回卡片上没有。
 *
 * <h3>🔴 {@code layers[].applied} 与 {@code candidates[].recallLayerHits} 不是一回事</h3>
 * 前者是<b>这一次召回</b>里六层各自有没有生效（一个标的一份），
 * 后者是<b>这一条案例</b>命中了哪几层（一条案例一份）。
 * 把它们混成一个字段的话，「标的没填经纬度所以第 6 层没生效」
 * 与「这条案例离得太远所以没拿到距离分」这两种完全不同的情况
 * 会长得一模一样，而前者要评估师去补标的属性、后者要他去看这条案例可不可比。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例召回预览 Response VO")
@Data
public class QlzgCaseRecallRespVO {

    // ==================== 上下文 ====================

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    private Long subjectId;

    @Schema(description = "标的名称", example = "杭州市西湖区文一西路 100 号住宅")
    private String subjectName;

    @Schema(description = "项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long projectId;

    @Schema(description = "项目号（发号器生成，报告封面上用的那个）", example = "QLZG-2026-000123")
    private String projectNo;

    @Schema(description = "项目名称", example = "某银行住宅抵押评估")
    private String projectName;

    @Schema(description = "🔴 品类码，取自项目、不可覆盖",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "品类名称。界面上显示它，不显示 categoryCode —— "
            + "qlzg 其余每一页（项目台账、参数库）显示的都是名称，"
            + "只有这一页显示码的话，评估师会以为品类没配对", example = "房地产抵押估价（住宅）")
    private String categoryName;

    @Schema(description = "案例库类型，取自品类", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "REAL_ESTATE_TRANSACTION")
    private String caseKind;

    @Schema(description = "案例库类型的显示名 = 共用这个 case_kind 的品类名连起来。"
            + "🔴 不是字典翻译：全仓没有 case_kind 的枚举或字典表，"
            + "派生逻辑只有 QlzgCategoryService#groupVisibleByCaseKind 一份，"
            + "案例库类型下拉用的就是它，所以两处显示的名字不会漂",
            example = "房地产抵押估价（住宅）")
    private String caseKindName;

    @Schema(description = "🔴 评估基准日，取自项目。为空时整个接口直接报错，不回落成今天",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-06-30")
    private LocalDate baseDate;

    // ==================== 计数 ====================

    @Schema(description = "SQL 硬过滤之后拿到的候选数（去重之前）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "37")
    private Integer rawCandidateCount;

    @Schema(description = "🔴 按指纹去重丢掉的条数。为 0 是常态；不为 0 说明共享库与私有库里各有一份",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
    private Integer dedupedCount;

    @Schema(description = "🔴 参与打分与排序的条数 = rawCandidateCount - dedupedCount。"
            + "§11.2.5 的三档界判的是这个数，不是评估师勾选的条数",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "35")
    private Integer candidateCount;

    @Schema(description = "候选上限（硬编码 200，见 QlzgCaseMapper.RECALL_CANDIDATE_LIMIT）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "200")
    private Integer candidateLimit;

    @Schema(description = "🔴 候选是否被截断。true 意味着排在 200 名之外、但可能更可比的案例"
            + "没有参与打分——与导出的 X-Export-Truncated 同一种事故，必须让用户看见",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean truncated;

    @Schema(description = "🔴 打分表的声明上限（逐项取最高档相加，现算）。"
            + "不是库里 case_score_weights.total_max 那个存着的数",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "158")
    private BigDecimal totalMax;

    // ==================== 处置（§11.2.5） ====================

    @Schema(description = "处置档：NONE（一条都没召回到）/ FEW（召回到了但不足阈值）/ OK（达到阈值）。"
            + "🔴 阈值就是 R48 的 expr_params.minCases，属机构可调的专业阈值（脚本 07 处置 3），"
            + "所以这里刻意不写死数字——平台默认值见 QlzgRecallDispositionEnum#OK_MIN_COUNT",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "FEW")
    private String dispositionCode;

    @Schema(description = "处置档的固定文案。🔴 不含具体条数（枚举字段编译期就冻住了，"
            + "阈值一改这句话就成了与判定不符的文案）；要条数看 dispositionText",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "召回到的可比案例不足阈值，比较法可用但必须披露并限制程序")
    private String dispositionDescription;

    @Schema(description = "🔴 给人看的一整句话，含具体条数、品类禁用比较法的提示、截断提示",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String dispositionText;

    @Schema(description = "🔴 比较法能不能选。两个理由都能让它变成 false，"
            + "看 comparisonMethodBlockReason 区分：① 召回 0 条（闸 B）；② 品类禁用（补案例没用）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean comparisonMethodAllowed;

    @Schema(description = "比较法不可用的原因，可用时为 null")
    private String comparisonMethodBlockReason;

    @Schema(description = "🔴 qlzg_project.procedure_limited 该不该置 1。本接口只报告不写——"
            + "写它的是 I3 落测算的那一次，预览就写会让一次误点把项目永久标成受限",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean procedureLimitedRequired;

    @Schema(description = "FEW 档触发的复核规则码，其余档为 null", example = "R48")
    private String reviewRuleCode;

    // ==================== 六层与缺失事实 ====================

    @Schema(description = "六层召回在本次预览里的实际状态，按层号升序",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Layer> layers;

    @Schema(description = "🔴 标的侧缺的事实（中文名清单）。只列打分表与召回层真的用到、"
            + "且标的侧本来就有的键——成交日期 / 已核实这类只在案例侧存在的键不列，"
            + "否则是一份评估师永远消不掉的清单")
    private List<String> missingFacts;

    @Schema(description = "候选，已按名次排好", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Candidate> candidates;

    @Schema(description = "一层召回的实际状态")
    @Data
    public static class Layer {

        @Schema(description = "层号（§11.2.1 的口径，不是数组下标）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "4")
        private Integer layer;

        @Schema(description = "🔴 事实键，不是 qlzg_case 的列名",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "building_area")
        private String field;

        @Schema(description = "算子", requiredMode = Schema.RequiredMode.REQUIRED, example = "BETWEEN_RATIO")
        private String op;

        @Schema(description = "算子中文名", example = "按比例区间")
        private String opDescription;

        @Schema(description = "🔴 配置里写的 hard。只是文档：前三层的硬过滤是写死的 SQL，"
                + "把它改成 false 不会让用途变成软过滤", example = "false")
        private Boolean hard;

        @Schema(description = "阈值：ratio / months / meters 三选一，等值层为 null", example = "0.30")
        private BigDecimal threshold;

        @Schema(description = "🔴 这一层在本次召回里真的起作用了吗。硬层 = 标的填了这一项、"
                + "SQL 里那个等号拼上了；软层 = 事实齐备且阈值配了。"
                + "⚠️ 软层 false 不代表候选被排除，只代表这一层没参与打分",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean applied;

        @Schema(description = "配置里那句说明，原样透出", example = "面积区间默认 ±30%")
        private String note;
    }

    @Schema(description = "一条打了分的候选")
    @Data
    public static class Candidate {

        @Schema(description = "名次，从 1 开始", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
        private Integer rank;

        @Schema(description = "总分", requiredMode = Schema.RequiredMode.REQUIRED, example = "120")
        private BigDecimal score;

        @Schema(description = "🔴 逐项明细 {items: [...], total_max: N}，"
                + "每一项是 {item, label, tier, score, note, reason}。"
                + "reason 恒非空——「不可比」与「命中兜底档」都是 0 分，只有 reason 能分开它们",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private Map<String, Object> scoreDetail;

        @Schema(description = "🔴 命中的召回层号，升序。软层没命中不代表这条案例不该出现，"
                + "前端不要把它渲染成「通过 / 未通过」的勾选框",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "[1,2,3,4,6]")
        private List<Integer> recallLayerHits;

        @Schema(description = "🔴 比较法该用的总价 = 还原价 ?? 成交价（单位：元）", example = "4200000")
        private BigDecimal effectiveTransactionPrice;

        @Schema(description = "🔴 比较法该用的单价 = 有效总价 ÷ 建筑面积（元/㎡）。"
                + "刻意不读 caseInfo.unitPrice，见类注释", example = "42000.00")
        private BigDecimal effectiveUnitPrice;

        @Schema(description = "这条案例的成交价做过还原（real_price_restored 非空）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean priceRestored;

        @Schema(description = "🔴 成交日与评估基准日相差的天数（绝对值）。算不出来时为 null——"
                + "项目没有基准日，或这条案例没有成交日期。与 scoreDetail 里 DATE_DIFF 那一项"
                + "用的是同一次算术，所以两处一定说同一个数", example = "400")
        private Long dealDateDiffDays;

        @Schema(description = "🔴 这条候选【一旦被选用】就会命中的复核规则警示。恒非 null，"
                + "没有警示时是空数组——前端不要为它做 null 判断。"
                + "I2 里只可能装 R32 一条，R31/R33 的理由见 QlzgCaseRecallResult.ReviewWarning 的类注释",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private List<ReviewWarning> reviewWarnings;

        @Schema(description = "案例本身。🔴 与台账详情、分页共用同一份装配"
                + "（QlzgCaseController#toRespVOList），所以数据源名、录入人昵称、"
                + "披露文本、可编辑标记全都齐", requiredMode = Schema.RequiredMode.REQUIRED)
        private QlzgCaseRespVO caseInfo;
    }

    /**
     * 一条预选警示
     *
     * <p>🔴 <b>只有 ruleCode 与 text 两个字段，刻意不加 severity</b>：
     * R32 恒为 WARN，一个恒等于常量的字段是噪音，前端会照着它写一个永远只走一支的 switch ——
     * 而那个分支永远不会被测到，等到 I5 真加进 BLOCK 级的预选警示时才第一次执行。
     * 那时再加这个字段，它一上来就有两种取值。
     */
    @Schema(description = "一条「选了就会被复核打回」的预选警示")
    @Data
    public static class ReviewWarning {

        @Schema(description = "规则码，与 qlzg_review_rule.rule_code 同一个口径",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "R32")
        private String ruleCode;

        @Schema(description = "🔴 给人看的一整句话，含实际值与阈值（§11.9.1 纪律 3）。"
                + "后半句与 R32 的 fix_hint 逐字相同，所以召回面板与成稿复核说的是同一句话",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "成交日与评估基准日相差 400 天，超过 R32 的阈值 365 天：选用这条案例，复核会打 WARN。"
                        + "优先换更近的案例；确需保留则做时点修正并在修正说明里写明修正依据与幅度")
        private String text;
    }

}
