package cn.enlev.ainb.module.qlzg.controller.admin.project.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 评估项目新增 / 修改 Request VO
 *
 * <h3>🔴 刻意不含四个字段：{@code projectNo}、{@code status}、作废三列、{@code reviewMode}</h3>
 * 这不是「忘了写」，是四条不同的理由，而它们指向同一个结论 ——
 * <b>凡是能决定「这单是谁的、跑到哪了、还算不算数、要不要被机器复核」的字段，都不能走这个入口</b>：
 * <ul>
 *   <li>{@code projectNo}：服务端发号器生成（{@code QlzgNoGenerator}）。
 *       它是委托合同、报告、档案三处交叉引用的锚点，让前端填就等于让前端决定
 *       「这两单是不是同一单」。且立项后不可改 —— 改了会让已出的报告指向一个查不到的项目号。</li>
 *   <li>{@code status}：由业务动作推进（资料确认 → MATERIAL、开始测算 → VALUING …），
 *       不由用户直接写。放进来意味着任何人都能把一个空项目一步改成 {@code ARCHIVED}，
 *       而 {@code ARCHIVED} 是 30 年档案的入口。</li>
 *   <li>{@code voidReason} / {@code voidedAt} / {@code voidedBy}：走独立的
 *       {@code PUT /qlzg/project/void}。作废是终态且不可逆，与「改几个字段」
 *       不是一个量级的动作，混在一个端点里会让「误点保存」和「决定作废」长得一样。</li>
 *   <li>{@code reviewMode}：唯一合法写入点是 {@code QlzgReviewModeService#changeProjectMode}
 *       （{@code PUT /qlzg/review/config/project}），那里在同一个事务里撤销旧留痕、
 *       写一行新留痕（含 ≥10 字的理由与法定评估告知勾选）、最后才 CAS 改这一列。
 *       走本 VO 的话 {@code BeanUtils.toBean} 会把这一列直接抄进 DO：不留痕、不要理由、
 *       不要勾选，连带绕过 {@code assertNotAppraiser}（承办评估师本人不得变更自己那份）。
 *       <p>🔴 后果<b>不是</b>「档案里少一行」，而是一条没有出口的巷子：项目被钉成 OFF 之后，
 *       其下每一份报告在<b>创建那一刻</b>就把 {@code review_mode_effective} 冻结成 OFF，
 *       定稿时 {@code requireTraced()} 抛 {@code REVIEW_OFF_UNTRACED}
 *       （「无法回答谁在什么时候决定不跑」）—— 报错指着报告，而那份授权压根不存在、补不回来。
 *       <p>⚠️ 这一条在 I1 时<b>不成立</b>：那时它「只存不用」，收进来只是一个 inert 的列。
 *       I5 让这一列生效之后它才变成绕过闸的写路径。所以别把「以前一直收着、也没出过事」
 *       当成它可以留下的理由。</li>
 * </ul>
 *
 * <p>🔴 而 {@code statutoryAcknowledged} <b>刻意收进来了</b>，它与 {@code reviewMode} 的差别是：
 * 它<b>不能改任何一列</b>。它只是「这个人看过告知了」这一个事实的声明，
 * 收下它之后服务端做的唯一一件事是往 {@code qlzg_review_waiver} <b>追加</b>一行
 * （{@code QlzgReviewWaiverService#recordDegradedStatutoryAck}），
 * 而那张表只增不改。伪造它的收益是「让档案里多一行说我确认过」—— 那不是绕过控制，那是自证。
 * ⚠️ 与它配对的那份文案<b>不在</b>本 VO 里，理由见 {@code QlzgReviewNoticeText} 的类注释第 ③ 条
 *
 * <h3>🔴 三个 {@code is_*} flag 是 {@code @NotNull}，不是「留空按 false」</h3>
 * DDL 里它们都是 {@code NOT NULL DEFAULT 0}，所以「前端不传」在数据库看来是合法的、
 * 结果是 0（非法定 / 非证券 / 非国资）。但 {@code is_statutory=0} 不是一个中性的缺省值，
 * 它是一个<b>法律判断</b>：它决定 G-02 要不要查两名持证评估师（法第 28 条）、
 * 档案存 15 年还是 30 年（法第 29 条）。
 *
 * <p>🔴 让它静默取 0 的后果是「一个本该法定评估的项目被当成非法定跑完了全流程」，
 * 而这件事<b>在系统里没有任何一处会报错</b> —— 直到档案年限不足被监管查到。
 * 所以这里用 {@code @NotNull} 强制声明，宁可让用户多点三下。
 *
 * <h3>🔴 哪些必填在这里用 Bean Validation，哪些在 Service 里用错误码</h3>
 * 判据只有一条：<b>方案给这条规则发过错误码吗</b>。
 * <ul>
 *   <li>发过的（{@code PROJECT_BASE_DATE_REQUIRED}、{@code PROJECT_APPRAISER_TOO_FEW}、
 *       {@code PROJECT_PROCEDURE_LIMIT_REASON_REQUIRED}）一律<b>只在 Service 里判</b>。
 *       两个地方都判会得到两份会漂移的规则，而 Bean Validation 只守得住 REST 这一个入口 ——
 *       将来的批量导入、开放 API 走的是 Service，不会经过这个 VO。</li>
 *   <li>没发过的（三个 {@code is_*} flag、{@code projectName}、{@code clientId}、
 *       {@code categoryCode}）用 {@code @NotNull} / {@code @NotBlank}，
 *       它们只是「表单不能空着」，没有业务语义需要单独的错误码。</li>
 * </ul>
 *
 * <p>⚠️ 所以 {@code @Schema(requiredMode = REQUIRED)} 与 {@code @NotNull} 在这里<b>不成对出现</b>：
 * 前者是给前端的文档，后者是给 REST 入口的校验。看到 REQUIRED 但没有注解，
 * 说明这条规则在 Service 里，别以为它没被强制。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 评估项目新增 / 修改 Request VO")
@Data
public class QlzgProjectSaveReqVO {

    @Schema(description = "编号，修改时必填", example = "1024")
    private Long id;

    @Schema(description = "项目名称", requiredMode = Schema.RequiredMode.REQUIRED, example = "西湖区某住宅小区住宅抵押评估")
    @NotBlank(message = "项目名称不能为空")
    @Size(max = 255, message = "项目名称不能超过 255 个字符")
    private String projectName;

    @Schema(description = "委托方编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "委托方不能为空")
    private Long clientId;

    @Schema(description = "品类码，见 /qlzg/category/simple-list", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    @NotBlank(message = "评估品类不能为空")
    @Size(max = 64, message = "品类码不能超过 64 个字符")
    private String categoryCode;

    @Schema(description = "评估目的（字典项）。🔴 命中国资 12 号令第 6 条的经济行为会自动触发闸口 G-05…G-08，所以它不是自由文本",
            example = "MORTGAGE")
    @Size(max = 64, message = "评估目的不能超过 64 个字符")
    private String purpose;

    @Schema(description = "价值类型（→ R24 须给理由与定义）", example = "MARKET_VALUE")
    @Size(max = 32, message = "价值类型不能超过 32 个字符")
    private String valueType;

    @Schema(description = "🔴 评估基准日，必填。它决定参数快照取哪一版与准则有效性判定的比对时点。"
            + "必填由 Service 层用 PROJECT_BASE_DATE_REQUIRED 强制，不是这里的 @NotNull，见类注释",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-10-30")
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate baseDate;

    @Schema(description = "报告日（→ R30）", example = "2026-11-30")
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate reportDate;

    @Schema(description = "🔴 是否法定评估。必填，不接受留空（留空在 DDL 看来是合法的 0，而 0 是一个法律判断，见类注释）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    @NotNull(message = "是否法定评估必须显式声明，不能留空")
    private Boolean isStatutory;

    @Schema(description = "🔴 是否已阅读并确认「本部署未安装机器复核模块，承接法定评估业务」的告知。"
            + "只在【退化形态】（部署没有装配 review 模块）且 isStatutory=true 时才有意义："
            + "那时它是必填的，不为 true 就抛 REVIEW_WAIVER_ACK_REQUIRED（D17 ⑦）。"
            + "标准形态下本字段被【忽略】——法定项目的告知发生在改复核档位那一刻，不在立项这一步。"
            + "🔴 告知文案本身不在这里传：ack_text 由后端从 QlzgReviewNoticeText 取逐字快照，"
            + "前端只负责渲染 GET /qlzg/project/statutory-notice 发下来的那一份",
            example = "true")
    private Boolean statutoryAcknowledged;

    @Schema(description = "🔴 是否命中证券备案办法第 3 条八类（→ 闸 G-01）。必填",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    @NotNull(message = "是否证券业务必须显式声明，不能留空")
    private Boolean isSecuritiesBusiness;

    @Schema(description = "🔴 是否涉及国有资产（→ 闸 G-05…G-08）。必填",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    @NotNull(message = "是否涉国资必须显式声明，不能留空")
    private Boolean isStateOwned;

    @Schema(description = "委托合同文件编号（弱引用 infra_file.id）。🔴 文件被删掉后本列照样保留原值——"
            + "否则账上出现一个空洞，而空洞无法与「本来就没这份合同」区分", example = "4096")
    private Long contractFileId;

    @Schema(description = "评估收费。与 §1.9 的计量成本一起构成单项目毛利", example = "18000.00")
    private BigDecimal feeAmount;

    @Schema(description = "归属部门。留空则取当前登录用户的部门（数据权限按它过滤）", example = "100")
    private Long ownerDeptId;

    @Schema(description = "项目负责人。留空则取当前登录用户", example = "2048")
    private Long ownerUserId;

    @Schema(description = "🔴 承办评估专业人员 ID 列表，去重后长度必须 ≥ 2（法第 27 条 → R13）。"
            + "列表顺序就是报告署名的顺序，所以用 List 不用 Set。"
            + "「≥ 2」这条在 Service 里用 PROJECT_APPRAISER_TOO_FEW 强制，不在这里用 @Size",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "[2048, 2049]")
    @NotNull(message = "承办评估专业人员不能为空")
    private List<Long> appraiserUserIds;

    @Schema(description = "🔴 程序是否受限（〔2018〕35 号第七条）。为 true 时 procedureLimitReason 必填三段",
            example = "false")
    private Boolean procedureLimited;

    @Schema(description = "受限情况、处理方式及对结论的影响。🔴 三段都要写，只写「程序受限」四个字等于没写——"
            + "监管要看的是「你怎么处理的、对结论有什么影响」", example = "受限情况：…；处理方式：…；对结论的影响：…")
    @Size(max = 500, message = "受限说明不能超过 500 个字符")
    private String procedureLimitReason;

    @Schema(description = "机构自定义扩展字段，key 集合由 qlzg_field_def（entity_type=QLZG_PROJECT）决定。"
            + "🔴 传 null = 本次不动这一块（更新时旧值保留）；传 {} = 全部清空。"
            + "与 DO 上的 extJson 刻意不同名，见 QlzgClientDO#extJson 的注释",
            example = "{\"inner_risk_level\":\"HIGH\"}")
    private Map<String, Object> ext;

}
