package cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 管理后台 - 溯源<b>清单行</b> Response VO（不含原文快照）
 *
 * <h3>🔴 本 VO <b>刻意没有</b> {@code snapshotText} 这一列，那是结构而不是遗漏</h3>
 * {@code QlzgProvenanceMapper#selectListByReportId} 也<b>刻意不</b> select 那一列
 * （{@code mediumtext}，一份报告几百条溯源、每条几百字，而清单上只显示
 * 「来源类型 / 定位符 / 署名」）。于是它返回的 DO 里 {@code snapshotText} 恒为 {@code null} ——
 * 那是<b>投影</b>的结果，不是数据的状态。
 *
 * <p>⚠️ 如果把清单与弹层合成<b>一个</b> VO，前端拿到的就是 {@code snapshotText: null}，
 * 而它与「这条溯源没有原文快照」在 JSON 上<b>长得一模一样</b>。
 * 后者是一个要报出来的缺陷（§11.8.2 要求快照必填，Service 的 {@code validate} 也拦），
 * 前者是正常投影。判错方向的后果是评估师在清单上看见「无快照」，
 * 回去质问平台为什么证据没存下来 —— 而证据一直在。
 * 🔴 消歧义的办法不是加一个 {@code snapshotIncluded} 布尔（那要前端<b>记得</b>去看它），
 * 而是让清单 VO 上<b>压根没有这个属性</b>：读不到就不会误读。
 * 原文快照走 {@link QlzgProvenanceRespVO}（它继承本类、只多那一列）。
 *
 * <h3>🔴 每一列都来自 {@code qlzg_provenance} 自己，一个都不 join 活表</h3>
 * 与 {@code QlzgParamSnapshotRespVO} 同一条纪律，理由也同一条：
 * 指针会失效（资料文件被删了、案例来源网站下线了、模板改版了），
 * 而《资产评估法》第 29 条要求档案 15 / 30 年间可读。
 * 所以 {@link #sourceId} 是<b>线索</b>不是外键，它悬空是<b>预期内</b>的，
 * 本 VO 也<b>不为它补任何名字</b>（案例名、参数名、模板名都只存在于活表）。
 * 要显示中文名，前端自己去查 —— 那是<b>显示层</b>的翻译，
 * 与本 VO 里的值混着用就破了上面那条纪律。
 *
 * <p>⚠️ 唯一一处「看起来像补名字」的是 {@link #sourceTypeDescription}，它<b>不是</b>：
 *    来源类型的中文名来自<b>枚举</b>（{@code QlzgProvenanceSourceTypeEnum}），
 *    枚举是随版本发布的常量，不会在报告出具之后被人改掉。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 溯源清单行 Response VO（不含原文快照，快照走 QlzgProvenanceRespVO）")
@Data
public class QlzgProvenanceListRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    private Long id;

    @Schema(description = "所属报告编号。🔴 可空：I3 阶段（测算与口径冻结）写下的溯源"
            + "还没有报告可挂，I4 成文时由 bindReport 回填", example = "1024")
    private Long reportId;

    @Schema(description = "所属报告字段编号。🔴 可空，且 PARAM / CALC / CASE 三类在"
            + "报告字段存在之前就写了。弹层是按这一列取数的", example = "8192")
    private Long fieldId;

    @Schema(description = "来源类型码，取值为 QlzgProvenanceSourceTypeEnum。"
            + "🔴 十二类里 MVP 只落八类，预留四类（FINANCIAL_STATEMENT / FORECAST / "
            + "COMPARABLE_COMPANY / DISCOUNT_RATE_PARAM）在 Service 的校验里就被拒了",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "CASE")
    private String sourceType;

    @Schema(description = "来源类型中文名", example = "案例")
    private String sourceTypeDescription;

    @Schema(description = "来源记录编号。🔴 是一个【多态外键】：指向哪张表由 sourceType 决定"
            + "（MATERIAL→qlzg_material、CASE→qlzg_case、PARAM→qlzg_param、"
            + "CALC→qlzg_calculation 或 qlzg_calc_result、TEMPLATE→qlzg_template_version、"
            + "AI→qlzg_report_section、MANUAL→qlzg_report_field 即本格自己）。"
            + "🔴 只有 DEFAULT 一类真的没有来源记录（它的事实源是品类的 param_schema，"
            + "一个 JSON 列，没有行可指），本列为空是正常的。"
            + "🔴 它悬空也是正常的：来源被删了本行仍在，靠原文快照自证", example = "16")
    private Long sourceId;

    @Schema(description = "定位符。🔴 逐类的落点见 QlzgProvenanceService.CreateCommand 那张表："
            + "MATERIAL 是「{文件名} s{段号}」、PARAM 是四维回退路径原样、"
            + "CASE 是「终选记录 qlzg_case_match #{id}」、"
            + "CALC 是「{方法} 第 {步序} 步（{步骤码}）」或「结果确定：{综合方式}」、"
            + "TEMPLATE 是「{模板}#v{版本}§{章节}」、MANUAL 是「录入人 {编号} @ {时间}」",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "终选记录 qlzg_case_match #2048")
    private String locator;

    @Schema(description = "原文快照文件编号（图片 / PDF 页截图），弱引用 infra_file.id。"
            + "🔴 与 origin_url 二者只要有一个非空，R31 就认为这条案例追得下去", example = "32768")
    private Long snapshotFileId;

    @Schema(description = "原文被取下来的时刻。🔴 与 create_time 刻意分开：那是入库时间，"
            + "本列是取证时间，批量补写时两者可以差几天，"
            + "而「这份证据什么时候固定的」在质询现场是要答的")
    private LocalDateTime snapshotAt;

    @Schema(description = "案例直达链接。🔴 会失效，而它失效不影响本行的证据力 ——"
            + "证据力在原文快照上。前端渲染成一个「去看看原网页」的便利链接，"
            + "打不开时提示「链接可能已失效，快照仍在」，【不是】报错",
            example = "https://example.com/deal/2025-08-12")
    private String originUrl;

    @Schema(description = "数据源要求的署名文本，写溯源那一刻从 qlzg_case_source.attribution_required "
            + "抄过来的。🔴 这是【合同义务】不是客套话（闸 G-10 / R47），"
            + "所以它【不】在渲染时 join 数据源 —— 署名要求后来改了，已出报告的署名不能跟着改",
            example = "数据来源：中房指数系统，引用日期 2025-08-12")
    private String attribution;

    @Schema(description = "算式文本。🔴 CALC 类装的是可读算式（「1,200,000 × 1.08 × 0.95 = 1,231,200」），"
            + "TEMPLATE 类装的是【准则条款号】—— §11.8.1 把 clause_ref 放在这一格里，"
            + "本表刻意不另开一列（只增不改的档案表，为一只有八分之一行会用的值加一个恒空列不值）",
            example = "1,200,000 × 1.08 × 0.95 = 1,231,200")
    private String formulaText;

    @Schema(description = "置信度（0.0000 – 1.0000）。🔴 只有 source_type=AI 的行才有值，"
            + "其余各类一律为空 —— 给一份政府发布文件填 0.95 会渲染成「本依据置信度 95%」，"
            + "那会让评估师以为所有依据都是估出来的。MVP 期 AI 类没有写入方，本列恒空",
            example = "0.9500")
    private BigDecimal confidence;

    @Schema(description = "本行入库时刻（与 snapshotAt 刻意分开，见那一列的说明）",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime createTime;

    @Schema(description = "写下这一行溯源的用户编号（BaseDO 的 creator，字符串形态照原样下发）。"
            + "🔴 与 creatorNickname 一起给：人名会被改，编号不会 ——"
            + "「这一行是谁写的」在档案意义上认的是编号，人名只是当下好读",
            example = "777")
    private String creator;

    @Schema(description = "写下这一行溯源的人名，由 Controller 在装配那一刻批量查一次 system_users 换来。"
            + "MANUAL 类它就是 locator 里「录入人 {编号}」那个人；其余各类是触发那次业务动作的人"
            + "（跑测算的、冻结口径的、终选案例的）。"
            + "🔴 人名【不】写回 locator，也【不】写进库里：昵称是活表里会被改的列，"
            + "而 locator 是三年后质询现场要比对的档案原文 —— 改了昵称不能让档案跟着变。"
            + "换不出来时是「用户 {编号}」而不是空，让缺的那一份是可见的",
            example = "张三")
    private String creatorNickname;

}
