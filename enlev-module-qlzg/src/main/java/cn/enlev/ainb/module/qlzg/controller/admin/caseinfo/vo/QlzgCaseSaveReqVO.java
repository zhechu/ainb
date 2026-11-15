package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 管理后台 - 可比案例新增 / 修改 Request VO（§11.2.2 三屏 30 秒通道）
 *
 * <h3>🔴🔴 金额一律以【元】为单位，本 VO 与 DO 与响应体三处口径相同，没有任何一处做换算</h3>
 * V5 §11.2.2 屏 1 的字段标注写的是「成交价 [      ] 万元」，而 §10.1 的
 * {@code qlzg_case} 列表里 {@code transaction_price decimal(18,2)} <b>没有标单位</b> ——
 * 两处对不上，而这是一个<b>错了就是 10000 倍、且全程不报错</b>的口径。本实现取【元】，理由三条：
 * <ol>
 *   <li><b>不丢精度</b>。合同与拍卖成交确认书上写的是元；存万元而列只有两位小数，
 *       {@code 3805123} 元会被存成 {@code 380.51} 万元 = {@code 3805100} 元，
 *       <b>静默少 23 元</b>。单价一除，这个误差就进了打分。</li>
 *   <li><b>单价与总价同量纲</b>。{@code unit_price} 的口径是元/㎡（中国的通行报法），
 *       若总价存万元而单价存元/㎡，则 {@code unit_price = transaction_price / building_area}
 *       这条算式里必须出现一个 {@code × 10000}。写漏了得到 {@code 4.25}，
 *       而 {@code 4.25 万元/㎡} 在杭州<b>也是个说得通的数</b> —— 两种读法都看着正常，
 *       这是最难发现的一类错。</li>
 *   <li><b>换算放在前端比放在后端更坏</b>。前端换算意味着同一个字段在网络上跑的是万元、
 *       在库里是元，而移动端会另写一份表单（§1.4 的录入通道未来要上 App），
 *       两份换算迟早漂。</li>
 * </ol>
 *
 * <p>🔴 由此，屏 1 的标注改为「成交价（元）」，旁边给一个<b>派生</b>的
 * 「≈ 380.51 万元」提示。派生值错是<b>看得见</b>的（把 380 当成元填，提示会显示
 * 「≈ 0.04 万元」，评估师一眼就知道填错了），而写入路径上的换算错是<b>看不见</b>的。
 * 这条取舍是本 VO 唯一一处<b>刻意偏离</b> V5 原文的地方，偏离的是标注文字，不是流程。
 *
 * <h3>🔴 四个字段【刻意不在】本 VO 里，加了就是给了伪造入口</h3>
 * <table border="1">
 *   <tr><th>字段</th><th>为什么收不得</th></tr>
 *   <tr><td>{@code enteredBy} / {@code enteredAt}</td>
 *       <td>由服务端从登录上下文取（{@code SecurityFrameworkUtils.getLoginUserId()}）。
 *           收客户端的值等于允许把一条案例署到别人名下、或把录入时间倒填三年 ——
 *           而 §1.4 配套 ③ 与 R47 的披露文本<b>逐字引用</b>这两个值，
 *           披露里写「由张三于 2023 年录入」而实际是李四今天录的，
 *           那份披露就从合规证据变成了伪证。</td></tr>
 *   <tr><td>{@code isVerified}</td>
 *       <td>恒为 {@code 0}。「核实」与「录入」必须是两个人两个动作，
 *           放在编辑表单上就是一个复选框 —— 勾它的人正是录它的人，
 *           那这个字段证明的事情（有人独立核对过）就没了。
 *           打分表里 {@code is_verified=true} 值 10 分，
 *           一个能自己勾的 10 分等于给每条手动案例白送 10 分。</td></tr>
 *   <tr><td>{@code confidence}</td>
 *       <td>人工录入<b>没有算法置信度这个概念</b>（{@code CASE_SOURCE_TYPE_MISMATCH}）。
 *           给它填一个数就是伪造一个不存在的度量，
 *           而 I15 的 AI 排序会照着这个数排。</td></tr>
 *   <tr><td>{@code fingerprint}</td>
 *       <td>由 {@code QlzgCaseFingerprint} 从四个业务字段算出。
 *           收客户端的值就能绕过唯一键与召回去重 —— 传 {@code null} 即永久免查重。</td></tr>
 * </table>
 *
 * <h3>🔴 {@link #realPriceRestored} 不会覆盖 {@link #transactionPrice}，也不会覆盖单价</h3>
 * §1.4 配套 ② 要的是「登记还原后的真实价」，不是「把原值改掉」：
 * 三十年后被质询「凭什么说这条案例成交 380 万」，必须拿得出那个 380 万。
 * 由此推出一条给 I2-c 的硬约定：<b>还原价非空时，比较法用的单价必须由
 * {@code realPriceRestored / buildingArea} 算，而不是读 {@code unitPrice}</b> ——
 * {@code unitPrice} 永远是「{@code transactionPrice} 的单价」。
 * 若拿 {@code unitPrice} 去比还原价，整套配套 ② 就白做了：
 * 库里明明登记了真实价，算出来的还是做低后的那个。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 可比案例新增 / 修改 Request VO")
@Data
public class QlzgCaseSaveReqVO {

    @Schema(description = "编号，修改时必填", example = "1024")
    private Long id;

    @Schema(description = "案例库类型，对应 qlzg_category.case_kind。"
            + "🔴 必填：住宅抵押的案例绝不能被商业抵押的项目召回，两者价格口径差一个数量级",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "REAL_ESTATE_TRANSACTION")
    @NotBlank(message = "案例库类型不能为空")
    @Size(max = 32, message = "案例库类型不能超过 32 个字符")
    private String caseKind;

    @Schema(description = "来源类型，见 QlzgCaseSourceTypeEnum。留空按 MANUAL（人工录入）处理 —— "
            + "§11.2.2 这条通道就是给人工录入用的；API / DISCLOSURE 由数据源同步路径填，"
            + "IMPORT 由批量导入填（I2-d）", example = "MANUAL")
    @Size(max = 16, message = "来源类型不能超过 16 个字符")
    private String sourceType;

    @Schema(description = "数据源编号，→ qlzg_case_source.id。"
            + "🔴 sourceType=MANUAL 时必须留空（CASE_SOURCE_TYPE_MISMATCH）：人工录入没有外部提供方",
            example = "1")
    private Long sourceId;

    @Schema(description = "城市码（召回第 1 层，硬过滤）", example = "330100")
    @Size(max = 16, message = "城市码不能超过 16 个字符")
    private String cityCode;

    @Schema(description = "区县码。🔴 不是硬过滤而是打分项（辖区相同 +20），理由见 "
            + "QlzgCaseMapper#selectRecallCandidates 的注释：若区县也硬过滤，"
            + "则「辖区相同 +20」对所有候选恒成立，一个恒成立的打分项等于没有这一项，"
            + "而它占着 20 分会把其余各项的相对权重全部撑歪", example = "330106")
    @Size(max = 16, message = "区县码不能超过 16 个字符")
    private String districtCode;

    @Schema(description = "小区名。🔴 不强制从补全列表里选：强制的后果是评估师随便挑一个相近的，"
            + "那比留空更坏——留空只丢 40 分，选错会让 R03 判定「地名一致」而放过一个真的写错的地名",
            example = "万科城市花园")
    @Size(max = 128, message = "小区名不能超过 128 个字符")
    private String communityName;

    @Schema(description = "坐落地址", example = "杭州市西湖区文一西路 100 号")
    @Size(max = 255, message = "坐落地址不能超过 255 个字符")
    private String address;

    @Schema(description = "经纬度，形状固定为 {lng, lat} 两个数值（空间召回第 6 层）。"
            + "🔴 留空是允许的（只填坐落地址不填经纬度），但填了就要能被用于空间召回，"
            + "所以会校验取值范围：lng ∈ [-180,180]、lat ∈ [-90,90]。"
            + "这道范围校验的主要目标不是防越界，是<b>抓 lng/lat 写反</b>——"
            + "写反之后 lat=120 直接出界，会被拦下；而两个都在界内的写反（例如赤道附近）拦不住，"
            + "那种情况只能靠地图上落点自查",
            example = "{\"lng\":120.09,\"lat\":30.28}")
    private Map<String, Object> location;

    @Schema(description = "用途（召回第 2 层，硬过滤）。🔴 刻意不做成枚举：取值由各地不动产登记口径决定，"
            + "「商住两用」「酒店式公寓」在 A 市有、B 市没有；写死枚举会让一条合法的 B 市案例"
            + "在导入时报 CASE_IMPORT_ROW_FAILED，而评估师分不清是「系统没这个值」还是「我填错了」",
            example = "住宅")
    @Size(max = 32, message = "用途不能超过 32 个字符")
    private String purpose;

    @Schema(description = "权利性质（召回第 3 层，硬过滤）。🔴 划拨地的价格口径与出让地差 30%–50%，"
            + "所以召回时严格比对、NULL 行一律排除", example = "出让")
    @Size(max = 32, message = "权利性质不能超过 32 个字符")
    private String rightType;

    @Schema(description = "成交日期（召回第 5 层时点窗）。🔴 DDL 上可空而这里必填，不是笔误："
            + "缺成交日期的案例算不出指纹（QlzgCaseFingerprint 返回 null，于是永久免查重）、"
            + "排不进时点窗（第 5 层恒不命中）、在按成交日期降序的候选集里排到最后被 200 条截断掉——"
            + "三处都不报错，只是这条案例永远召回不到。DDL 留可空是为了容纳"
            + "「来源确实没给日期」的 API 行，手动录入没有这个借口，屏 1 的日期选择器就在那儿",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-03-15")
    @NotNull(message = "成交日期不能为空")
    private LocalDate transactionDate;

    @Schema(description = "🔴 成交价，单位【元】，见类注释。可能是做低后的合同价，"
            + "此时请一并填还原后的真实价与还原理由。🔴 必须大于 0：0 元的「成交」"
            + "（赠与、继承、划拨）不是可比案例——它没有市场价格这个信息，"
            + "放进召回池只会把单价拉低，而它在列表里看着与正常案例一模一样",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "3805123.00")
    @NotNull(message = "成交价不能为空")
    @DecimalMin(value = "0", inclusive = false, message = "成交价必须大于 0")
    private BigDecimal transactionPrice;

    @Schema(description = "建筑面积（㎡）。🔴 必填：没有面积就算不出单价，"
            + "而单价是比较法的核心口径；召回第 4 层的 ±30% 面积窗也要它",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "89.50")
    @NotNull(message = "建筑面积不能为空")
    @DecimalMin(value = "0", inclusive = false, message = "建筑面积必须大于 0")
    private BigDecimal buildingArea;

    @Schema(description = "单价（元/㎡）。留空则由「成交价 ÷ 建筑面积」自动算出；"
            + "🔴 填了就必须与算出来的差在 5% 以内（CASE_UNIT_PRICE_INCONSISTENT），"
            + "「可覆盖」是给「来源把面积或成交价四舍五入过」用的，不是给单位搞错用的",
            example = "42515.34")
    @DecimalMin(value = "0", message = "单价不能为负数")
    private BigDecimal unitPrice;

    @Schema(description = "🔴 还原后的真实成交价（元）。§1.4 配套 ②：勾了「成交价系做低后的合同价」"
            + "就必须填这一项与还原理由，否则是「拍脑袋改数」", example = "4200000.00")
    @DecimalMin(value = "0", inclusive = false, message = "还原后的真实成交价必须大于 0")
    private BigDecimal realPriceRestored;

    @Schema(description = "🔴 还原理由与依据。realPriceRestored 非空时必填（CASE_RESTORE_REASON_REQUIRED）",
            example = "合同价系为避税做低，真实成交价见中介出具的成交确认单（证据附件第 2 页）")
    @Size(max = 500, message = "还原理由不能超过 500 个字符")
    private String restoreReason;

    @Schema(description = "楼层信息。🔴 存原文而不是拆成两个整数：来源写法极不统一"
            + "（「6/18」「中楼层/共18层」「6层（总18层）」「跃层」），拆开就要先猜格式，"
            + "而楼层段在打分表里只值 5 分——为 5 分做一次有损解析不值当", example = "6/18")
    @Size(max = 64, message = "楼层信息不能超过 64 个字符")
    private String floorInfo;

    @Schema(description = "朝向（修正因子）", example = "南")
    @Size(max = 32, message = "朝向不能超过 32 个字符")
    private String orientation;

    @Schema(description = "装修（修正因子）", example = "精装")
    @Size(max = 32, message = "装修不能超过 32 个字符")
    private String decoration;

    @Schema(description = "建成年份（修正因子）", example = "2015")
    private Integer builtYear;

    @Schema(description = "建筑结构（修正因子）", example = "钢混")
    @Size(max = 32, message = "建筑结构不能超过 32 个字符")
    private String structure;

    // ============ 以下 8 个是报告「可比实例主要情况表」的行，🔴 不是修正因子 ============
    // 与上面 5 个「（修正因子）」的区别不是措辞：修正因子进 qlzg_case_adjustment 参与
    // C_k 的聚合，这 8 个只被 QlzgReportTableAssembler 读去填 case_main_table 的格子。
    // 🔴 全部可空，刻意不加 @NotBlank：真实案例库里这几项经常查不到（尤其拍卖成交的），
    //    强制必填的结果是评估师编一个「常规融资」填进去 —— 留空得到【缺值】会被 R55（BLOCK）
    //    拦下定稿，编出来的值会一路印进交付给客户的报告。后者更坏。

    @Schema(description = "户型。报告「可比实例主要情况表」的一行", example = "3室2厅1厨2卫")
    @Size(max = 64, message = "户型不能超过 64 个字符")
    private String houseLayout;

    @Schema(description = "建筑类型。🔴 与上面的 purpose（用途）<b>不是一回事</b>："
            + "用途是不动产登记口径（住宅 / 商业 / 办公），建筑类型是实物口径"
            + "（住宅 / 别墅 / 公寓 / 商住楼）。两格都印在报告里，参照件也是两格",
            example = "住宅")
    @Size(max = 32, message = "建筑类型不能超过 32 个字符")
    private String buildingType;

    @Schema(description = "权属情况。🔴 与上面的 rightType（权利性质）<b>不是一回事</b>："
            + "权利性质是召回第 3 层的硬过滤字段（出让 / 划拨 / 集体），"
            + "本项是一段给人读的描述（是否完全产权、有无共有人、权属是否清晰）",
            example = "完全产权，权属明确")
    @Size(max = 255, message = "权属情况不能超过 255 个字符")
    private String ownershipCondition;

    @Schema(description = "交易方式", example = "中介处协商买卖")
    @Size(max = 64, message = "交易方式不能超过 64 个字符")
    private String transactionMode;

    @Schema(description = "付款方式。🔴 它与 realPriceRestored 是<b>配套</b>的："
            + "非正常付款（分期、卖方贴息、以物抵债）才需要还原成一次性付款口径",
            example = "贷款")
    @Size(max = 64, message = "付款方式不能超过 64 个字符")
    private String paymentMode;

    @Schema(description = "融资条件", example = "常规融资")
    @Size(max = 64, message = "融资条件不能超过 64 个字符")
    private String financingCondition;

    @Schema(description = "交易税费负担。🔴 这一项是「成交价可不可直接比」的判据之一："
            + "买方包税的成交价里含着卖方本该缴的税，与各自承担的那一条不在同一口径上",
            example = "各自承担")
    @Size(max = 64, message = "交易税费负担不能超过 64 个字符")
    private String taxBurden;

    @Schema(description = "交易目的。🔴 急买急卖不是正常交易，而交易情况修正"
            + "（factor_transaction_situation）判的正是这一件事",
            example = "无急买急卖情况")
    @Size(max = 255, message = "交易目的不能超过 255 个字符")
    private String transactionPurpose;

    @Schema(description = "原始来源直链。🔴 可空与「证据文件必填」不矛盾：URL 证明的是"
            + "「这条案例公开可核验」，证据文件证明的是「录入人当时看到的是什么」。"
            + "强制填 URL 的后果是评估师粘一个首页链接进来——那比留空更坏，"
            + "因为它假装自己可核验", example = "https://hz.lianjia.com/chengjiao/103112345678.html")
    @Size(max = 500, message = "原始来源直链不能超过 500 个字符")
    private String originUrl;

    @Schema(description = "🔴 佐证材料文件编号。sourceType=MANUAL 时必填（CASE_EVIDENCE_REQUIRED）："
            + "截图 / 合同 / 中介证明 / 拍卖成交确认书 / 历史报告 之一。"
            + "无证据的案例在质询时无法自证，等于没有", example = "1024")
    private Long evidenceFileId;

    @Schema(description = "佐证类型，见 QlzgEvidenceKindEnum。evidenceFileId 非空时必填",
            example = "SCREENSHOT")
    @Size(max = 32, message = "佐证类型不能超过 32 个字符")
    private String evidenceKind;

    @Schema(description = "品类特有属性。🔴 原样存，不绑定 qlzg_category.param_schema："
            + "案例行上没有 category_code，而 case_kind → 品类<b>不是一个函数</b>"
            + "（多个品类可以共用一个案例库类型，例如住宅抵押与住宅转让都用 "
            + "REAL_ESTATE_TRANSACTION），反查会得到多份互相冲突的 schema。"
            + "MVP 期也没有任何消费方读它：打分表里没有一项来自 attrs，"
            + "R03 读的是 subject.attrs 而不是 case.attrs。"
            + "所以这里只做「丢掉没填的键」这一件归一化，"
            + "让 {} 与 null 在库里是同一个形状", example = "{\"land_area\":1200}")
    private Map<String, Object> attrs;

    @Schema(description = "备注。🔴 证据类型为「历史报告」时，这里必须写清那一栏数字"
            + "取的是成交价还是评估值——两者能差 20%，而系统没有任何办法自动分辨",
            example = "取自本机构 2025 年报告 QLZG-2025-0312，数字为成交价而非评估值")
    @Size(max = 1000, message = "备注不能超过 1000 个字符")
    private String remark;

}
