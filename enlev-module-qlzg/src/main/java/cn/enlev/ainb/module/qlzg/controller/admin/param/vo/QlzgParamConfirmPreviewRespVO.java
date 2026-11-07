package cn.enlev.ainb.module.qlzg.controller.admin.param.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - <b>参数确认闸</b>（HITL 第 ① 闸，§11.3.3）预览 Response VO
 *
 * <h3>🔴 这一份 VO 就是「人在环上」的第一处落点，它的字段清单不是随手攒的</h3>
 * §11.3.3 的原话是「列出本次用到的<b>全部参数 + 取值 + 依据 + 回退路径</b>，
 * 评估师逐项确认或修改」。四项各对应本 VO 的一组字段，<b>少一项这一闸就失去意义</b>：
 * <ul>
 *   <li>少了<b>取值</b>，评估师确认的是一个键名，不是数；</li>
 *   <li>少了<b>依据</b>（{@code basis} / {@code sourceType}），评估师无法判断这个数可不可信 ——
 *       而 §11.3.3 说得很直白：参数若由系统自动带入而评估师没看过就出稿，
 *       结论一旦错误，评估师无法主张「我确认过参数」，<b>平台反而成了责任放大器</b>；</li>
 *   <li>少了<b>回退路径</b>，评估师会把市级参数当区级参数用 ——
 *       §11.8.1 与工具 #7 都把这一点单列出来，因为它是<b>报告里的实质性错误</b>，
 *       而两个数都是合法的、R36 还会判它「有依据」。</li>
 * </ul>
 *
 * <h3>🔴 {@code attentionReason} 是「标红」的<b>唯一</b>来源，前端不要自己再判一遍</h3>
 * §11.6.3 要求两类条目必须标红：走了兜底默认值的，以及
 * 「PARAM 若来自四维回退的<b>非本级辖区</b>（如标的物在 330106 但参数取自 330000）」。
 * 本 VO 把这两类连同「同档命中多行（歧义）」「时点维度未参与」一起，
 * 在服务端算成一句人话下发。
 *
 * <p>为什么不让前端自己判：判据要用到 {@code regionLadder} 的<b>顺序</b>与
 * {@code matchedCount}，那是四维回退的内部形状。前端抄一份判据就是第二份拷贝，
 * 而它漂移时<b>没有任何测试会红</b> —— 表现是「同一个参数在确认页标红、在报告里不标」。
 *
 * <h3>🔴 {@code industryCode} 在 MVP 期恒为 {@code null}，这是<b>缺口不是设计</b></h3>
 * 行业是四维回退的第二维（{@code qlzg_param.industry_code}），但<b>没有任何一列存标的的行业码</b>：
 * {@code qlzg_project} 与 {@code qlzg_subject} 都没有，品类的 {@code param_schema} 里
 * 也没有 {@code industry_code} 这个标的属性（脚本 06 全文 0 处 {@code industry}）。
 * 于是查参时行业维度只能传 {@code null}，后果是<b>只有「全行业」的参数能命中</b>
 * （{@code industry_code} 非空的行永远查不到）。
 * 这里如实下发 {@code null} 而不是伪造一个默认行业：伪造的话，
 * 「为什么我录的 I71 行业参数查不到」这个问题会变得更加无从排查。
 * 补法是在品类的 {@code param_schema} 里加一个 {@code scope=SUBJECT_ATTR} 的
 * {@code industry_code} 键（那是数据变更，不是代码变更），归 I3-g 之后。
 * 🔴 增量脚本 16 补的是四个 ValuationMethod 的<b>独有输入</b>（六个键），
 * <b>不含</b> {@code industry_code} —— 它不是任何方法的输入，而是四维回退的第二维，
 * 别把那次补齐当成这个缺口已经关掉。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 参数确认闸预览 Response VO")
@Data
public class QlzgParamConfirmPreviewRespVO {

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long subjectId;

    @Schema(description = "标的名称", example = "XX市XX区XX路1号1幢101室")
    private String subjectName;

    @Schema(description = "所属项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "512")
    private Long projectId;

    @Schema(description = "品类码（取自项目）", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "品类名称。界面上显示它，不显示 categoryCode —— "
            + "确认闸是评估师做判断的地方，一行码看不出这是哪一类业务",
            example = "房地产抵押估价（住宅）")
    private String categoryName;

    @Schema(description = "辖区码（取自标的属性 district_code）。"
            + "🔴 空 = 标的没填区县，四维回退只剩全国一级", example = "330106")
    private String regionCode;

    @Schema(description = "评估基准日（取自项目）。🔴 空 = 时点维度不参与筛选，"
            + "命中的是「当前有效的全部版本里最新的一版」", example = "2026-01-01")
    private LocalDate baseDate;

    @Schema(description = "行业码。🔴 MVP 期恒为 null，见类注释", example = "null")
    private String industryCode;

    @Schema(description = "本次要确认的参数条目，顺序 = 品类 param_schema 的声明顺序",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Item> items;

    @Schema(description = "四级回退后仍未命中的条目数。🔴 这些条目在界面上必须标红，"
            + "系统绝不给它们补默认值", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer missCount;

    @Schema(description = "需要评估师留意的条目数（含未命中、跨辖区命中、同档歧义、时点未参与）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2")
    private Integer attentionCount;

    @Schema(description = "🔴 本次要用的参数是否<b>全部</b>来自专家指引（R36 的判据）。"
            + "true 时界面要给一句提示：建议补充政府发布或市场统计的数据源 —— "
            + "专家指引是 §4.7 的第 5 级（建议性），永不升级为 BLOCK，"
            + "所以它撑不起一份报告的全部关键参数", example = "false")
    private Boolean allFromExpertGuide;

    /**
     * 一条待确认的参数
     *
     * <p>🔴 三段字段各有出处，不要合并：
     * <b>schema 段</b>来自品类的 {@code param_schema}（这个品类<b>该</b>有哪些参数），
     * <b>命中段</b>来自四维回退（库里<b>实际</b>查到什么），
     * <b>标红段</b>是前两段比出来的。
     * 合并的话「该有但没查到」与「不该有所以没查」就分不开了 ——
     * 而前者要标红让人去录，后者压根不该出现在清单上。
     */
    @Schema(description = "参数确认闸的一条待确认参数")
    @Data
    public static class Item {

        // ==================== schema 段：品类声明的 ====================

        @Schema(description = "参数键", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "capitalization_rate")
        private String paramKey;

        @Schema(description = "中文名（取自品类 schema 的 label）", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "资本化率")
        private String label;

        @Schema(description = "值类型：DECIMAL / INT / STRING / ENUM / GEO", example = "DECIMAL")
        private String type;

        @Schema(description = "单位", example = "%")
        private String unit;

        @Schema(description = "小数位（DECIMAL / INT 才有）", example = "4")
        private Integer scale;

        @Schema(description = "品类 schema 是否把它标成必填。"
                + "🔴 这与「本次测算的方法是否必须有它」是两件事：住宅品类的 12 个参数"
                + "在 schema 里全是 required=false，因为它们各自只服务于某一种方法"
                + "（资本化率服务收益法、重置单价服务成本法、五个修正系数服务比较法）。"
                + "方法级的必需清单由各 ValuationMethod 自己声明，在创建测算时校验",
                example = "false")
        private Boolean required;

        @Schema(description = "默认取值策略：FROM_PARAM_LIB（从参数库取）/ PROMPT_USER（必须问人）。"
                + "🔴 PROMPT_USER 的条目即便命中了也要评估师亲手确认，"
                + "因为它声明的就是「这一项不许系统替人决定」", example = "FROM_PARAM_LIB")
        private String defaultStrategy;

        @Schema(description = "取值范围下界（改值时前端就地校验，不必等后端）", example = "0.01")
        private BigDecimal rangeMin;

        @Schema(description = "取值范围上界", example = "0.30")
        private BigDecimal rangeMax;

        @Schema(description = "ENUM 类型的可选值", example = "[YEAR, OBSERVE, RESTORATION_COST]")
        private List<String> options;

        // ==================== 命中段：四维回退的结果 ====================

        @Schema(description = "🔴 是否命中。false 时下面整段命中字段全为空，"
                + "且系统<b>不会</b>补任何默认值 —— 评估师必须先去参数库建一条，再回来确认",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean hit;

        @Schema(description = "命中的参数行编号。确认时原样回传", example = "2048")
        private Long paramId;

        @Schema(description = "命中的参数名称", example = "杭州市区住宅资本化率")
        private String paramName;

        @Schema(description = "数值", example = "0.0600")
        private BigDecimal valueNum;

        @Schema(description = "文本值", example = "YEAR")
        private String valueStr;

        @Schema(description = "复合值")
        private Map<String, Object> valueJson;

        @Schema(description = "来源类型码", example = "GOVERNMENT")
        private String sourceType;

        @Schema(description = "来源类型中文名", example = "政府发布")
        private String sourceTypeDescription;

        @Schema(description = "取值依据（哪个文件、哪一页、哪次测算）", example = "杭政函〔2024〕15号 附件 2 第 3 页")
        private String basis;

        @Schema(description = "版本号", example = "杭政函〔2024〕15号")
        private String versionNo;

        @Schema(description = "命中的那行是否平台级参数", example = "true")
        private Boolean platformLevel;

        @Schema(description = "🔴 回退路径，<b>原样</b>写进 qlzg_provenance.locator 的那句话。"
                + "「你为什么用杭州市的资本化率而不是西湖区的」是一个真实会被问到的问题，"
                + "而答案只存在这句话里",
                example = "按辖区回退 330106 → 330100 命中于 330100；品类 REAL_ESTATE_MORTGAGE_RESIDENTIAL 命中；基准日 2026-01-01")
        private String fallbackPath;

        @Schema(description = "实际试过的辖区级别，最具体在前", example = "[330106, 330100, 330000, 000000]")
        private List<String> regionLadder;

        @Schema(description = "🔴 命中级别上有几行。> 1 就是<b>有歧义</b>：系统按版本最新取了一行，"
                + "而评估师有权知道还有别的行 —— 这一条是 QlzgParamLookup.Result 的 javadoc "
                + "点名要求确认闸必须说出来的", example = "1")
        private Integer matchedCount;

        @Schema(description = "评估基准日是否参与了筛选。🔴 false 不是「查不到」，"
                + "是「时点维度没参与」—— 项目还没定基准日时就是这样。"
                + "两种情况必须分开说，合成一句的话评估师会去检查参数库有没有录", example = "true")
        private Boolean baseDateApplied;

        // ==================== 标红段 ====================

        @Schema(description = "是否需要评估师留意（界面标红）", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "true")
        private Boolean needAttention;

        @Schema(description = "标红的原因，一句人话。🔴 needAttention=false 时为空串而不是 null，"
                + "前端不该为它做 null 判断",
                example = "标的在 330106（西湖区），而这一条参数取自 330100（杭州市本级）")
        private String attentionReason;

    }

}
