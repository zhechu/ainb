package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 可比案例 Response VO
 *
 * <h3>🔴 金额单位是【元】，「≈ xxx 万元」由前端派生显示，后端不给第二个字段</h3>
 * 理由见 {@link QlzgCaseSaveReqVO} 的类注释。这里刻意<b>不</b>加一个
 * {@code transactionPriceWan}：加了就是同一个单位约定的第二份拷贝，
 * 而它漂移时不报错 —— 表现是列表页显示「380.51 万元」、详情页显示「380.5123 万元」，
 * 两个都对不上库里的数，而排查的人只会怀疑其中一个。
 * 派生放在前端，两端的换算都是一行 {@code ÷ 10000}，错也是错得一样、看得见。
 *
 * <h3>🔴 {@link #editable} 与 {@link #tenantScope} 必须一起返回，少一个前端就会做错</h3>
 * 共享库的行（{@code tenant_id IS NULL}）在列表里<b>看得见</b>（这正是共享库的意义），
 * 但机构<b>改不了也删不了</b>（{@code CASE_SHARED_ROW_IMMUTABLE}）。
 * 只返回 {@code tenantScope} 的话，前端要自己写「SHARED 就置灰」这条判断 ——
 * 移动端另写一份表单时就会漏，表现是「点了保存、报了一个看不懂的错」。
 * 只返回 {@code editable} 的话，置灰了但说不出为什么，评估师会以为是权限不够去找管理员。
 * 两个都给，前端把 {@code tenantScopeDescription} 直接当置灰的 tooltip 用。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 可比案例 Response VO")
@Data
public class QlzgCaseRespVO {

    @Schema(description = "编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long id;

    @Schema(description = "案例库类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "REAL_ESTATE_TRANSACTION")
    private String caseKind;

    @Schema(description = "来源类型，见 QlzgCaseSourceTypeEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "MANUAL")
    private String sourceType;

    @Schema(description = "来源类型的中文描述，由 QlzgCaseSourceTypeEnum 给出", example = "人工录入")
    private String sourceTypeDescription;

    @Schema(description = "数据源编号，→ qlzg_case_source.id；人工录入时为 null", example = "1")
    private Long sourceId;

    @Schema(description = "数据源名称。🔴 由服务端拼好返回，不让前端拿 sourceId 再去查一次："
            + "列表页 20 行就是 20 个请求，而数据源一共只有几十行", example = "阿里拍卖")
    private String sourceName;

    @Schema(description = "城市码", example = "330100")
    private String cityCode;

    @Schema(description = "区县码", example = "330106")
    private String districtCode;

    @Schema(description = "小区名", example = "万科城市花园")
    private String communityName;

    @Schema(description = "坐落地址", example = "杭州市西湖区文一西路 100 号")
    private String address;

    @Schema(description = "经纬度 {lng, lat}", example = "{\"lng\":120.09,\"lat\":30.28}")
    private Map<String, Object> location;

    @Schema(description = "用途", example = "住宅")
    private String purpose;

    @Schema(description = "权利性质", example = "出让")
    private String rightType;

    @Schema(description = "成交日期", example = "2026-03-15")
    private LocalDate transactionDate;

    @Schema(description = "🔴 成交价，单位【元】。可能是做低后的合同价——"
            + "是不是做低的看 realPriceRestored 有没有值", example = "3805123.00")
    private BigDecimal transactionPrice;

    @Schema(description = "建筑面积（㎡）", example = "89.50")
    private BigDecimal buildingArea;

    @Schema(description = "单价（元/㎡）。🔴 它永远是 transactionPrice 的单价，"
            + "还原价非空时比较法要用的单价得由 realPriceRestored 另算，见 QlzgCaseSaveReqVO 类注释",
            example = "42515.34")
    private BigDecimal unitPrice;

    @Schema(description = "🔴 还原后的真实成交价（元），null 表示这条案例的成交价没有做低",
            example = "4200000.00")
    private BigDecimal realPriceRestored;

    @Schema(description = "🔴 还原理由与依据", example = "合同价系为避税做低，真实成交价见中介成交确认单")
    private String restoreReason;

    @Schema(description = "楼层信息", example = "6/18")
    private String floorInfo;

    @Schema(description = "朝向", example = "南")
    private String orientation;

    @Schema(description = "装修", example = "精装")
    private String decoration;

    @Schema(description = "建成年份", example = "2015")
    private Integer builtYear;

    @Schema(description = "建筑结构", example = "钢混")
    private String structure;

    // ============ 以下 8 个是报告「可比实例主要情况表」的行，🔴 不是修正因子 ============
    // 与 QlzgCaseSaveReqVO 里同名的 8 个字段是同一批数据（脚本 45 加的 8 个列）。
    // 🔴 它们【只被】QlzgReportTableAssembler 读去填 case_main_table 的格子，
    //    不参与 C_k 的聚合、不参与打分、不参与召回。改动这里等于改报告纸面的一格。

    @Schema(description = "户型", example = "3室2厅1厨2卫")
    private String houseLayout;

    @Schema(description = "建筑类型。🔴 与 purpose（用途）<b>不是一回事</b>", example = "住宅")
    private String buildingType;

    @Schema(description = "权属情况。🔴 与 rightType（权利性质）<b>不是一回事</b>", example = "完全产权，权属明确")
    private String ownershipCondition;

    @Schema(description = "交易方式", example = "中介处协商买卖")
    private String transactionMode;

    @Schema(description = "付款方式", example = "贷款")
    private String paymentMode;

    @Schema(description = "融资条件", example = "常规融资")
    private String financingCondition;

    @Schema(description = "交易税费负担", example = "各自承担")
    private String taxBurden;

    @Schema(description = "交易目的", example = "无急买急卖情况")
    private String transactionPurpose;

    @Schema(description = "原始来源直链，可空", example = "https://hz.lianjia.com/chengjiao/103112345678.html")
    private String originUrl;

    @Schema(description = "佐证材料文件编号", example = "1024")
    private Long evidenceFileId;

    @Schema(description = "佐证类型，见 QlzgEvidenceKindEnum", example = "SCREENSHOT")
    private String evidenceKind;

    @Schema(description = "佐证类型的中文描述。🔴 R47 的披露文本里逐字引用它，"
            + "所以披露里出现的是「截图」而不是 SCREENSHOT", example = "截图")
    private String evidenceKindDescription;

    @Schema(description = "🔴 录入人编号。刻意不是 creator：creator 会被后续编辑覆盖，"
            + "而报告要披露的是「当时是谁录的」", example = "1")
    private Long enteredBy;

    @Schema(description = "🔴 录入人昵称，由服务端拼好返回。披露文本里要的是人名不是编号，"
            + "而让前端拿编号去查用户等于把一份个人信息（谁录了哪条案例）散到浏览器上",
            example = "张三")
    private String enteredByNickname;

    @Schema(description = "🔴 录入时间", example = "2026-03-16 09:12:33")
    private LocalDateTime enteredAt;

    @Schema(description = "置信度。🔴 人工录入恒为 null（没有算法置信度这个概念）", example = "0.9500")
    private BigDecimal confidence;

    @Schema(description = "是否已核实。🔴 手动录入恒为 false，且没有任何接口能把它改成 true —— "
            + "「核实」与「录入」必须是两个人两个动作", example = "false")
    private Boolean isVerified;

    @Schema(description = "案例去重指纹（SHA-256 十六进制），null 表示四个业务字段缺项、该行不参与去重",
            example = "3f2a9c…")
    private String fingerprint;

    @Schema(description = "🔴 归属：PRIVATE 本机构私有库 / SHARED 平台共享库", example = "PRIVATE")
    private String tenantScope;

    @Schema(description = "归属的中文描述，前端拿它当置灰的 tooltip", example = "本机构私有库")
    private String tenantScopeDescription;

    @Schema(description = "🔴 本机构能不能改这一行。共享库的行看得见但改不了", example = "true")
    private Boolean editable;

    @Schema(description = "🔴 R47 的来源披露文本，由平台生成、评估师只做确认。"
            + "不让他自己写：自己写的披露往往把关键信息（「来源其实是中介口头报价」）藏掉，"
            + "而那份披露是应对质询的唯一凭据。sourceType 不是 MANUAL 时为 null（不需要披露）",
            example = "本案例系本机构评估人员张三于 2026-03-16 09:12 人工搜集录入，"
                    + "佐证类型为截图，佐证材料已归档于本项目档案。")
    private String disclosureText;

    @Schema(description = "品类特有属性", example = "{\"land_area\":1200}")
    private Map<String, Object> attrs;

    @Schema(description = "备注", example = "取自本机构 2025 年报告，数字为成交价而非评估值")
    private String remark;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
