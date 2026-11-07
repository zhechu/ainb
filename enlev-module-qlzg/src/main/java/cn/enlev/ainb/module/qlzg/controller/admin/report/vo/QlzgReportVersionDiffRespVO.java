package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 报告版本红标 diff Response VO（§11.11.3 / §13.2 ③ 手写页第 4 页）
 *
 * <h3>它的价值不在「好看」，在<b>复核人的注意力分配</b></h3>
 * 一份 40 页的报告逐字读要 40 分钟，看红标只要 3 分钟（V5 §11.11.3 原话，
 * 对标 §3.4.3 Claude for Financial Services 的 cell-level diff）。
 * 🔴 所以本 VO 的每一条都必须是<b>能直接读的一句话级事实</b>：
 * 旧值、新值、旧来源、新来源都在同一行上，前端不需要再发第二个请求去补任何一个字段。
 * 少给一个字段，复核人就得回作业台翻一遍，那 3 分钟就又变回 40 分钟
 *
 * <h3>🔴 段落级 diff 在 MVP 里的落点是 {@code fieldKind = TEXT} 的那些行</h3>
 * V5 §11.11.3 写「段落文字变了也标红（M2 下 AI 重生成一段，复核人必须看见）」，
 * 而 {@code qlzg_report_section} 表<b>没有正文列</b> ——
 * 一节的散文住在 {@code qlzg_report_field} 里 {@code section_id} 指过来的那些行上
 * （{@link QlzgReportSectionRespVO} 的类注释同一条事实）。
 * 所以 MVP（M0，零 AI）里「段落文字」就是 TEXT 类字段的 {@code valueStr}，
 * 它变了就发 {@link FieldKind#PARAGRAPH}；
 * 🔴 而 {@code AI 重生成一段} 那个动机随 M2 / I9 才成立，届时同一列会多一种来源，
 * 本 VO 的形状不需要改 —— 这正是把它归到 {@code PARAGRAPH} 而不是笼统的 {@code VALUE} 的理由：
 * 复核人要的是「这一处是<b>文字</b>变了」这个分类，不是「某个值变了」
 *
 * <h3>🔴 {@code sectionComparable = false} 时必须显示那句理由，不能显示成「段落没有变化」</h3>
 * I6-b 之前定稿的版本，快照里<b>没有</b>冻章节（那时 {@code snapshot_json} 是一个裸数组）。
 * 拿它当「章节没有变化」报出来，是一份假的红标清单 ——
 * 而假绿比红更坏：复核人看完会签字，签的是一份没有比对过的东西。
 * {@link #sectionNotComparableReason} 就是为此存在的，它必须被印出来
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告版本红标 diff Response VO")
@Data
public class QlzgReportVersionDiffRespVO {

    /**
     * 变更种类（字段级）
     *
     * <p>🔴 一条字段变更<b>可以</b>同时属于多种：值变了、来源也从 CALC 变成了 MANUAL。
     * 所以给的是 {@code List<String>}，不是单个枚举 ——
     * 而其中「来源变了」那一种<b>单独也要报</b>：
     * 「值从 120 万变成 130 万」与「值没变、但来源从 CALC 变成 MANUAL」
     * 是两件严重程度完全不同的事，后者意味着有人手改了一个本该由测算给出的数，
     * 只比值的 diff 抓不到这一层（{@code QlzgReportVersionDO#diffFromPrev} 的注释同一条）
     */
    public static final class FieldKind {
        /** 本版新出现的一格（上一版没有） */
        public static final String ADDED = "ADDED";
        /** 上一版有、本版没有了的一格。🔴 删掉一格比改一格更值得红标：改还有旧值可对，删了就什么都没有了 */
        public static final String REMOVED = "REMOVED";
        /** 值变了（非 TEXT 类） */
        public static final String VALUE = "VALUE";
        /** 🔴 段落文字变了（TEXT 类的值变了），见类注释 */
        public static final String PARAGRAPH = "PARAGRAPH";
        /** 来源类型 / 来源引用 / 主出处溯源编号三者任一变了 */
        public static final String SOURCE = "SOURCE";
        /** 红标状态或确认状态变了 */
        public static final String MARK = "MARK";

        private FieldKind() {
        }
    }

    /**
     * 变更种类（章节级）
     *
     * <p>🔴 这一组比的是<b>章节实例自己的状态</b>，不是它下面的字段
     * （字段那一边在 {@link FieldKind}）。两组分开报，
     * 因为「三、评估对象概况 这一节的标题被改了」与「这一节里的建筑面积被改了」
     * 是复核人眼里两件不同的事，混在一张表里就没法按严重度排
     */
    public static final class SectionKind {
        public static final String ADDED = "ADDED";
        public static final String REMOVED = "REMOVED";
        /** 章节标题变了 */
        public static final String TITLE = "TITLE";
        /** 🔴 准则条款号变了。它是 G-04 的输入，也就是一条<b>法律事实</b>，不是排版 */
        public static final String CLAUSE_REF = "CLAUSE_REF";
        /** 内容来源变了（STATIC → PHRASE → MIXED）。插话术会把本节往前推，那是正文文字的变化 */
        public static final String CONTENT_MODE = "CONTENT_MODE";
        /** 同级顺序或层级变了。§11.18 的中断「停在章节边界」，边界就是 sort */
        public static final String ORDER = "ORDER";

        private SectionKind() {
        }
    }

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "被看的那一版", requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private Integer toVersionNo;

    @Schema(description = "被看的那一版的行编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "8194")
    private Long toVersionId;

    @Schema(description = "拿来比对的上一版；🔴 第 1 版为 null", example = "2")
    private Integer fromVersionNo;

    @Schema(description = "上一版的行编号；🔴 第 1 版为 null", example = "8193")
    private Long fromVersionId;

    @Schema(description = "被看的那一版是不是第 1 版。🔴 为 true 时下面两个 diff 清单都是空的，"
            + "而空清单的含义是「没有可比的上文」，不是「本版没有变更」——"
            + "前端必须按这一列分开显示这两句话",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean firstVersion;

    @Schema(description = "被看的那一版的变更摘要", example = "按委托方要求把折现率从 6.5% 调到 6.8%")
    private String toChangeSummary;

    @Schema(description = "🔴 字段级 diff 能不能做。两版快照都读得出来才行",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean fieldComparable;

    @Schema(description = "🔴 fieldComparable 为 false 时的理由，必须原样印给复核人。"
            + "为空表示可以比对（那时不需要理由）。🔴 与下面那一对章节列<b>各说各的</b>："
            + "I6-b 之前定稿的版本读得出字段、而<b>没有</b>冻章节，"
            + "那种版本是「字段可比、段落不可比」，合成一句话就分不清是哪种",
            example = "本版的快照读不出来（内容不是合法 JSON），无法比对")
    private String fieldNotComparableReason;

    @Schema(description = "🔴 章节级（段落级）diff 能不能做。两版快照都读得出来、且都冻了章节才行",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean sectionComparable;

    @Schema(description = "🔴 sectionComparable 为 false 时的理由，必须原样印给复核人。"
            + "为空表示可以比对（那时不需要理由）",
            example = "第 2 版的快照里没有章节部分（它定稿于本次能力上线之前），所以段落无法比对")
    private String sectionNotComparableReason;

    @Schema(description = "上一版冻结的模板版本编号；快照里没冻时为 null", example = "60")
    private Long fromTemplateVersionId;

    @Schema(description = "本版冻结的模板版本编号；快照里没冻时为 null", example = "61")
    private Long toTemplateVersionId;

    @Schema(description = "🔴 版式换了没有。两侧都知道且不同才为 true —— "
            + "任一侧为 null 时为 null（不是 false）：版式变了会让<b>每一段</b>正文都可能变，"
            + "而「不知道」报成「没变」正是这条红标最坏的一种失效",
            example = "true")
    private Boolean templateVersionChanged;

    @Schema(description = "字段级 diff。🔴 只含变了的行，不变的行一条都不给 —— "
            + "一份报告几百格，全给就等于没给", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<FieldDiff> fieldDiff;

    @Schema(description = "章节级 diff。sectionComparable 为 false 时是空清单", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<SectionDiff> sectionDiff;

    @Schema(description = "变了的格数（含新增与删除），供清单页不点开就显示角标", example = "7")
    private Integer changedFieldCount;

    @Schema(description = "🔴 其中段落文字变了的处数。单列出来的理由见类注释：复核人最先要问的是"
            + "「有没有哪一段散文被改过」", example = "2")
    private Integer changedParagraphCount;

    @Schema(description = "变了的章节数", example = "1")
    private Integer changedSectionCount;

    /**
     * 一条字段级红标
     *
     * <p>🔴 旧值与新值一律是<b>字串</b>，且是快照里那一份的原样字串：
     * 快照存的就是 {@code BigDecimal#toPlainString} / {@code LocalDate#toString} 的结果
     * （{@code QlzgReportServiceImpl#snapshotOf} 的注释说明了为什么不用 {@code toString}
     * 也不靠 Jackson 配置）。这里<b>不再格式化一次</b>：
     * 格式化要读品类的 {@code param_schema} 才知道单位与小数位，
     * 而那份 schema 是<b>活的</b> —— 三年后单位改了，同一份 diff 就会显示成另一个数，
     * 红标就不再是「当年看见的那一条」
     */
    @Schema(description = "一条字段级红标")
    @Data
    public static class FieldDiff {

        @Schema(description = "字段行编号。🔴 比对就是按它配对的：退回修订不重建字段行，"
                + "所以它在两版之间是稳定的；而 fieldKey 会在一份报告里出现多次"
                + "（技术报告与结果报告里都有「评估结论」），按它配对会把两格折成一格",
                example = "9216")
        private Long fieldId;

        @Schema(description = "字段键", example = "building_area")
        private String fieldKey;

        @Schema(description = "字段种类：TEXT / AMOUNT / RATE / AREA / COUNT / DATE", example = "AREA")
        private String fieldKind;

        @Schema(description = "所属章节标题，新版优先、回落旧版；两侧都没有时为 null", example = "三、评估对象概况")
        private String sectionTitle;

        @Schema(description = "占位符名", example = "building_area")
        private String placeholder;

        @Schema(description = "变更种类，取值见 FieldKind，一条可以同时属于多种",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private List<String> changeKinds;

        @Schema(description = "旧值（按 fieldKind 取那一个值状态的原样字串）；新增时为 null", example = "128.60")
        private String oldValue;

        @Schema(description = "新值；删除时为 null", example = "132.40")
        private String newValue;

        @Schema(description = "旧来源类型", example = "CALC")
        private String oldSourceType;

        @Schema(description = "新来源类型。🔴 与旧值同等重要：CALC → MANUAL 意味着"
                + "有人手改了一个本该由测算给出的数", example = "MANUAL")
        private String newSourceType;

        @Schema(description = "旧来源引用编号", example = "4096")
        private Long oldSourceRefId;

        @Schema(description = "新来源引用编号", example = "4097")
        private Long newSourceRefId;

        @Schema(description = "旧的主出处溯源编号", example = "6001")
        private Long oldProvenanceId;

        @Schema(description = "新的主出处溯源编号", example = "6002")
        private Long newProvenanceId;

        @Schema(description = "旧的红标状态", example = "true")
        private Boolean oldMarked;

        @Schema(description = "新的红标状态", example = "true")
        private Boolean newMarked;

        @Schema(description = "旧的确认状态。🔴 与红标状态分开给：定稿那道闸要的是"
                + "「标红字段全部已确认」（R16），「红标从已确认变回未确认」是复核人最该看见的一条",
                example = "true")
        private Boolean oldConfirmed;

        @Schema(description = "新的确认状态", example = "false")
        private Boolean newConfirmed;
    }

    /**
     * 一条章节级红标
     */
    @Schema(description = "一条章节级红标")
    @Data
    public static class SectionDiff {

        @Schema(description = "章节行编号，比对按它配对", example = "5120")
        private Long sectionId;

        @Schema(description = "章节码，新版优先、回落旧版", example = "S03")
        private String sectionCode;

        @Schema(description = "变更种类，取值见 SectionKind", requiredMode = Schema.RequiredMode.REQUIRED)
        private List<String> changeKinds;

        @Schema(description = "旧章节标题", example = "三、评估对象概况")
        private String oldSectionTitle;

        @Schema(description = "新章节标题", example = "三、评估对象基本情况")
        private String newSectionTitle;

        @Schema(description = "旧准则条款号", example = "《资产评估执业准则——不动产》第十一条")
        private String oldClauseRef;

        @Schema(description = "新准则条款号。🔴 它是 G-04 的输入，改了等于换了一条法律依据",
                example = "《资产评估执业准则——不动产》第十二条")
        private String newClauseRef;

        @Schema(description = "旧内容来源：STATIC / PHRASE / MIXED", example = "STATIC")
        private String oldContentMode;

        @Schema(description = "新内容来源", example = "MIXED")
        private String newContentMode;

        @Schema(description = "旧同级顺序", example = "30")
        private Integer oldSort;

        @Schema(description = "新同级顺序", example = "20")
        private Integer newSort;

        @Schema(description = "旧层级", example = "1")
        private Integer oldLevel;

        @Schema(description = "新层级", example = "2")
        private Integer newLevel;
    }

}
