package cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 可比案例 DO —— {@code qlzg_case}
 *
 * <h3>🔴🔴 {@code tenant_id} <b>可空</b>：NULL = 平台共享库，非 NULL = 机构私有库</h3>
 * 全仓 48 张 {@code qlzg_*} 表里只有<b>三张</b>这么做：本表、{@code qlzg_param}
 * （平台级参数，I3 建）与 {@code qlzg_comparable_company}（I15 才建）。
 * 三张的理由各不相同（案例要共享是因为量不够、参数要共享是因为政府文件对每家本来就是同一份），
 * 但处置完全一样，所以本表这套说法写得最全，另两张照抄（{@code QlzgParamDO} 已经抄了，
 * {@code QlzgComparableCompanyDO} 到 I15 再抄）：
 *
 * <p>案例库的价值随规模增长，而单个中小机构的案例量永远不够 ——
 * 一年做 200 个项目、每个项目 3 条案例，三年也才 1800 条，
 * 摊到「某市某区某小区某用途」这个粒度上，绝大多数组合是 0 条。
 * 召回 0 条会直接触发闸 B 阻断比较法（§11.2.5），于是这个产品对它的核心用户不可用。
 * 所以必须有一个平台共享库；而共享库<b>不能</b>用 {@code tenant_id = 0} 表示 ——
 * 那样「平台共享」与「平台预置的配置行」（{@code qlzg_category} / {@code qlzg_case_source}）
 * 就是同一个值，而两者的可见性规则不同（配置行是只读的，案例行是能被机构提升进来的）。
 *
 * <h3>🔴 混合查询必须显式写条件，且必须配三条单测</h3>
 * 租户拦截器只会拼 {@code tenant_id = 当前租户}，它<b>不认识</b> NULL 那一半语义。
 * 处置是：查询方法自己用 {@code TenantUtils.executeIgnore} 关掉拦截，
 * 然后在 wrapper 里显式写 {@code (tenant_id = #{currentTenantId} OR tenant_id IS NULL)}。
 * 🔴 忘写 {@code OR tenant_id IS NULL} 的现象是「平台共享库一条也召回不到」——
 * HTTP 200、无异常，评估师看到的是「找不到案例」，而他会以为是自己录得太少。
 *
 * <p>脚本 03 约定 2 要求的三条必做单测（在 {@code QlzgCaseMapperTest} 里）：
 * ① A 机构看不到 B 机构的私有案例；② A、B 都能看到平台共享案例；
 * ③ A 不能用一次普通 update 把自己的私有案例升为共享（{@code CASE_TENANT_PROMOTE_NOT_ALLOWED}）。
 * 第 ③ 条守的是一件很具体的事：提升为共享意味着<b>其他机构会在报告里引用它</b>，
 * 那需要机构管理员权限并留痕，而 {@code updateById(DO)} 里带一个 {@code tenantId = null}
 * 就能做到，全程没有一处校验。
 *
 * <h3>🔴 {@code fingerprint} 的唯一键只约束同一租户下的活行</h3>
 * {@code uk_tenant_fingerprint(tenant_id, fingerprint)} —— MySQL 唯一键里 NULL 不互相冲突，
 * 所以平台共享行（{@code tenant_id IS NULL}）天然不受此约束，<b>这正好是想要的语义</b>：
 * 同一条案例可以同时存在于共享库与三个机构的私有库里（各自独立录入的），
 * 它们不是重复数据，而是四条独立的证据链（各有各的录入人、各有各的佐证文件）。
 *
 * <p>⚠️ 但代价是：指纹去重<b>跨不了库</b>。批量导入 200 条时，
 * 其中 5 条已经在共享库里了 —— 这 5 条照样入库，召回时会同时出现两次。
 * 处置不是加一个跨库唯一键（那会破坏上面的语义），而是召回打分时按指纹去重，
 * 保留 {@code is_verified} 更高的那一条。这一条落在 I2-c。
 *
 * <h3>🔴 {@code attrs} 与 {@code location} 都用 {@code Map} + {@code JacksonTypeHandler}</h3>
 * 与 {@code QlzgSubjectDO#attrs} 同一个理由：品类的属性集合是<b>数据</b>
 * （{@code qlzg_category.param_schema}），不是代码。
 * {@code location} 是 {@code {lng, lat}}，🔴 与 {@code address}（坐落，中文地址）
 * 是<b>两个不同的字段</b>，不是一个键的两种写法 —— 把经纬度存进 {@code address}
 * 会让 R33 的 {@code ST_Distance_Sphere} 拿到一段中文，空间召回整层失效，
 * 而它失效的表现是「案例排序不太对」，不是一条错误。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_case", autoResultMap = true)
@KeySequence("qlzg_case_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCaseDO extends TenantBaseDO {

    /**
     * 🔴 {@code is_verified} 的取值：已核实
     */
    public static final Integer VERIFIED_YES = 1;

    /**
     * 🔴 {@code is_verified} 的取值：未核实（默认）
     */
    public static final Integer VERIFIED_NO = 0;

    /**
     * 🔴 归属口径：本机构私有库（{@code tenant_id} 非空）
     *
     * <p>这两个常量是<b>响应体上的派生字段</b>的取值，库里没有这一列 ——
     * 库里的事实是 {@code tenant_id} 是否为 NULL，而前端需要的是一个能直接
     * 当筛选值、当置灰理由用的词。放在 DO 上是因为 Mapper 的分页筛选
     * 与 Service 的装配两侧都要用，而它们唯一的公共上游就是这个类。
     */
    public static final String SCOPE_PRIVATE = "PRIVATE";

    /**
     * 🔴 归属口径：平台共享库（{@code tenant_id IS NULL}）
     */
    public static final String SCOPE_SHARED = "SHARED";

    private Long id;

    /**
     * 来源，弱引用 {@code qlzg_case_source.id}
     *
     * <p>🔴 {@code sourceType = MANUAL} 时<b>必须为 NULL</b>：
     * 人工录入没有外部数据提供方，给它挂一个数据源等于伪造了一个出处。
     * 这个「必须为 NULL」由 {@code QlzgCaseServiceImpl} 校验，不是数据库约束 ——
     * 数据库表达不了「A 列为 X 时 B 列必须为 NULL」这种条件约束。
     */
    private Long sourceId;

    /**
     * 来源类型，枚举 {@link QlzgCaseSourceTypeEnum}
     *
     * <p>🔴 与 {@code qlzg_case_source.source_type}（枚举 {@link QlzgCaseProviderTypeEnum}）
     * <b>不是同一个字段</b>，两者不能合并。
     */
    private String sourceType;

    /**
     * 案例库类型，对应 {@code qlzg_category.case_kind}
     *
     * <p>🔴 召回第 1 层之前的<b>硬前提</b>：住宅抵押的案例绝不能被商业抵押的项目召回，
     * 两者的价格口径差一个数量级。所以它排在 {@code idx_recall} 的第一位。
     */
    private String caseKind;

    /**
     * 城市码（召回第 1 层，硬过滤）
     */
    private String cityCode;

    /**
     * 区县码（召回第 1 层，硬过滤）
     *
     * <p>🔴 可空是刻意的：跨区县的案例（如一条紧邻区界的成交）不该因为
     * 「区县码没填」而被硬过滤掉。召回层的处置是「区县相同 +20 分」，
     * 不是「区县不同就排除」—— 排除会让不活跃区域召回 0 条并触发闸 B。
     */
    private String districtCode;

    /**
     * 🔴 小区名（同小区 +40 分，是打分表里<b>权重最高</b>的一项；
     * 也是 R03「地名 / 小区名写错」的比对基准）
     *
     * <p>🔴 它是<b>自由文本</b>而不是一个码：中国小区名没有权威字典，
     * 同一个小区在贝壳上叫「万科城市花园」、在链家上叫「城市花园(万科)」、
     * 在不动产登记簿上叫「XX 区 XX 路 XX 号城市花园」。
     * 所以录入时前端做自动补全（补全源是本机构 + 共享库里已出现过的小区名，
     * 不是外部字典），补全<b>不强制</b> —— 强制的后果是评估师随便选一个相近的，
     * 那比留空更坏（留空只丢 40 分，选错会让 R03 判定「地名一致」而放过一个真错误）。
     */
    private String communityName;

    /**
     * 坐落地址（中文地址，不是经纬度 —— 经纬度在 {@link #location}）
     */
    private String address;

    /**
     * {@code {lng, lat}}，空间召回第 6 层（{@code ST_Distance_Sphere}）用
     *
     * <p>🔴 用 {@code Map} 而不是 {@code String}：这一列的消费方是 SQL 里的
     * {@code JSON_EXTRACT(location, '$.lng')}，Java 侧只在录入时校验一次形状。
     * 但校验<b>必须</b>做：前端地图组件传上来的可能是 {@code {lng: "120.1"}}（字符串），
     * {@code ST_Distance_Sphere} 拿到字符串会静默返回 NULL，
     * 于是这一层召回恒为空 —— 又是一条不报错的失效。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> location;

    /**
     * 用途：住宅 / 商业 / 办公 / 工业（召回第 3 层，硬过滤）
     *
     * <p>🔴 与 {@code qlzg_subject.attrs.purpose} 是同一个口径的两份拷贝，
     * 而这一侧<b>没有</b>枚举类：用途的取值集合由各地不动产登记口径决定，
     * 「商住两用」「酒店式公寓」「其他商服」这类值在 A 市有、B 市没有。
     * 写死成枚举的后果是导入时一条 B 市的合法案例被拒（{@code CASE_IMPORT_ROW_FAILED}），
     * 而评估师看不出这是「我们没收录这个值」还是「我填错了」。
     */
    private String purpose;

    /**
     * 🔴 权利性质：出让 / 划拨 / 集体（召回第 5 层，硬过滤；划拨需在报告中披露限制）
     *
     * <p>🔴 它在 {@code QlzgSubjectDO#attrs} 里也有一个同名的 key
     * （{@code right_type}），两处都必须被 {@code param_schema} 标成 {@code indexed=true}，
     * 否则召回层读不到它 —— 而划拨地的价格口径与出让地完全不同（差 30%–50%），
     * 混用一条案例的结果是评估值系统性偏高或偏低，且没有任何一处会报错。
     */
    private String rightType;

    /**
     * 成交日期（时点窗召回第 4 层，软过滤：≥ 基准日 − 12 个月）
     */
    private LocalDate transactionDate;

    /**
     * 成交价
     *
     * <p>🔴 <b>可能是做低后的合同价</b>。这是中国二手房交易的普遍现象：
     * 为了少缴契税与增值税，网签价写成实际成交价的 60%–80% 是常态。
     * 直接拿它算单价，比较法的结果会系统性偏低 20%–40%。
     * 处置是 {@link #realPriceRestored} —— 见那个字段的注释。
     */
    private BigDecimal transactionPrice;

    /**
     * 建筑面积（召回第 4 层，软过滤：BETWEEN 标的面积 ±30%）
     */
    private BigDecimal buildingArea;

    /**
     * 单价
     *
     * <p>🔴 前端自动算（{@code transactionPrice / buildingArea}）但<b>可覆盖</b>：
     * 有些来源给的就是单价而不给总价（如某些挂牌页只写「5.2 万/㎡」），
     * 反推总价要乘一个可能不准确的面积。强制自动算的话，
     * 评估师只能把面积填成 1 来「凑」出正确的单价 —— 那个 1 随后进入面积召回层。
     */
    private BigDecimal unitPrice;

    /**
     * 🔴 还原后的真实成交价（§1.4 配套 ②：做低还原入口）
     *
     * <p>🔴 <b>填了它就必填 {@link #restoreReason}</b>（{@code CASE_RESTORE_REASON_REQUIRED}）。
     * 这不是形式主义：还原是一个<b>专业判断</b>（「网签价 300 万，但中介证明实际成交 380 万」），
     * 而判断必须有依据。没有依据的还原就是「拍脑袋改数」——
     * 它会把一条真实案例变成一个凭空造出来的数字，而这个数字随后进入打分、
     * 进入比较法修正链、进入报告，且<b>在报告上看不出它被改过</b>。
     *
     * <p>🔴 还原<b>不覆盖</b> {@link #transactionPrice}：原始值必须留着。
     * 覆盖之后，30 年后质询「你凭什么说这条案例成交 380 万」时，
     * 手上只有一个改过的数字和一句理由，没有原始证据。
     */
    private BigDecimal realPriceRestored;

    /**
     * 🔴 还原理由与依据（{@link #realPriceRestored} 非空时必填）
     */
    private String restoreReason;

    /**
     * 楼层信息，如 {@code 12/33}（12 层，共 33 层）
     *
     * <p>🔴 存<b>文本</b>而不是两个整数：来源格式极不统一
     * （「高层」「中楼层/共33层」「12F」「顶层带阁楼」），
     * 强行拆成两列会让导入时大量行失败，而楼层在打分表里只占 5 分（「楼层段相同」），
     * 拆列的收益抵不过导入失败率的代价。
     * 打分时按「低 / 中 / 高 / 顶 / 底」归段，归不出段就是 0 分，不报错。
     */
    private String floorInfo;

    /**
     * 朝向（修正因子，打分 +5）
     */
    private String orientation;

    /**
     * 装修（修正因子，打分 +5）
     */
    private String decoration;

    /**
     * 建成年份（修正因子）
     */
    private Integer builtYear;

    /**
     * 建筑结构（修正因子）
     */
    private String structure;

    // ==================== 可比实例主要情况表要的 8 个描述列（脚本 45 补的） ====================

    /**
     * 户型，如「3室2厅1厨2卫」
     *
     * <h3>🔴 这一列与紧随其后的 7 列是<b>报告「可比实例主要情况表」的行</b>，不是修正因子</h3>
     * {@code QlzgReportTableColumns.CASE_MAIN_ROWS} 有 22 行，而本类此前只有 13 列喂得上，
     * 剩下 9 行里「信息来源」可以由 {@link #sourceId} → {@code qlzg_case_source.source_name}
     * 解析，另外 8 行<b>一个数据源都没有</b> —— 纸上就是 8 个 {@code 【缺值】}，
     * 而 R55（{@code report.markMissingCount == 0}，BLOCK）会因此拦下每一份报告的定稿。
     *
     * <h3>🔴 为什么是<b>加列</b>，不是塞进 {@link #attrs}</h3>
     * {@link #attrs} 的类注释是本仓最重的禁令：「一份没有事实源的 JSON 一旦被规则读，
     * 就再也没有人能说清『这个键合法吗』」。报告表格读的正是它，
     * 于是「键名改了一个字母」的失效形状是<b>那一格静默印 {@code 【缺值】}</b>，
     * 而列名写错是<b>编译不过</b>。
     *
     * <h3>🔴 为什么不是读 {@code qlzg_case_adjustment.case_value}</h3>
     * 那里确实存着每个案例在每个可比维度上的取值，但有两条对不上：
     * ① 「交易方式 / 付款方式 / 融资条件 / 交易税费负担 / 交易目的」<b>五行</b>
     *    在因素体系里只对应<b>一项</b>（{@code factor_transaction_situation} 交易情况），
     *    读它等于把同一段话印五行；
     * ② 明细行是<b>按标的</b>存的（{@code subject_id}），同一条案例被两个项目选用时
     *    会有两套 {@code case_value}，而「这条案例当初是怎么成交的」是案例自己的事实，
     *    不该随项目变。
     *
     * <p>⚠️ 8 列一律<b>可空</b>：真实案例库里这几项经常查不到（尤其拍卖成交的），
     * 强制必填的结果是评估师编一个「常规融资」填进去，那比 {@code 【缺值】} 更坏 ——
     * {@code 【缺值】} 会被 R55 拦下，编出来的值会一路印进交付给客户的报告。
     */
    private String houseLayout;

    /**
     * 建筑类型，如「住宅」/「多层住宅」/「高层住宅」
     *
     * <p>⚠️ 与 {@link #purpose}（用途）<b>不是一回事</b>，尽管参照件里两行都写「住宅」：
     * 用途是登记口径（住宅 / 商业 / 办公 / 工业），建筑类型是形态口径
     * （多层 / 高层 / 别墅 / 公寓）。两行同值是巧合，不是冗余
     */
    private String buildingType;

    /**
     * 权属情况，如「完全产权，权属明确」
     *
     * <p>🔴 与 {@link #rightType}（权利性质：出让 / 划拨 / 集体）<b>不是一回事</b>：
     * 那一列是召回第 5 层的<b>硬过滤</b>字段，取值集合由登记口径定死；
     * 这一列是纸上的<b>一句描述</b>，含「有没有共有人、有没有查封」这类判断
     */
    private String ownershipCondition;

    /**
     * 交易方式，如「中介处协商买卖」/「拍卖」/「协议转让」
     */
    private String transactionMode;

    /**
     * 付款方式，如「一次性付款」/「贷款」/「分期」
     *
     * <p>🔴 它与 {@link #realPriceRestored}（还原后的真实成交价）是<b>配套</b>的：
     * 分期付款与一次性付款的成交价不可直接比，要做还原。
     * 所以这一列空着而 {@code realPriceRestored} 非空时，还原就没有依据可查 ——
     * 那种形状今天不报错（{@code restoreReason} 只管「为什么还原」，不管「按什么口径还原」）
     */
    private String paymentMode;

    /**
     * 融资条件，如「常规融资」/「卖方贴息」/「无融资」
     */
    private String financingCondition;

    /**
     * 交易税费负担，如「各自承担」/「买方承担全部税费」
     *
     * <p>🔴 这一列是「成交价可不可直接比」的判据之一：买方承担全部税费的成交价
     * 含税，与「各自承担」的不含税价差着几个点，而差值<b>不会</b>出现在任何一处告警里
     */
    private String taxBurden;

    /**
     * 交易目的，如「无急买急卖情况」/「债务人急于变现」
     */
    private String transactionPurpose;

    /**
     * 🔴 原始来源直链，<b>可空</b>（手动录入常无 URL）；非空时前端给直达链接
     *
     * <p>🔴 可空是必须的，而它与 {@link #evidenceFileId} 的必填<b>不矛盾</b>：
     * URL 证明「这条数据在公网可核验」，证据文件证明「录入人当时看到了什么」。
     * 一条中介口头报价既没有 URL、也几乎没有书面材料，
     * 但评估师拍了一张聊天截图 —— 那张截图就是证据，URL 为空是事实而不是缺陷。
     * 强制 URL 的后果是评估师填一个首页链接来过关，那比空更坏（它假装可核验）。
     */
    private String originUrl;

    /**
     * 🔴 佐证材料，弱引用 {@code infra_file.id}
     *
     * <p>{@code sourceType = MANUAL} 时<b>必填</b>（{@code CASE_EVIDENCE_REQUIRED}）；
     * {@code sourceType = IMPORT} 时是<b>整批共用一份「来源说明文件」</b>（§11.2.3）。
     */
    private Long evidenceFileId;

    /**
     * 佐证类型，枚举 {@link QlzgEvidenceKindEnum}
     *
     * <p>🔴 它进 R47 生成的披露文本（「来源：人工录入，佐证类型：截图」），
     * 所以它<b>不只是</b>一个分类标签 —— 它是报告里那句话的一部分。
     */
    private String evidenceKind;

    /**
     * 🔴 录入人，{@code MANUAL} / {@code IMPORT} 时必填（{@code CASE_ENTERED_BY_REQUIRED}）
     *
     * <p>🔴 <b>不用 {@code creator}</b>：{@code creator} 存的是「谁建的这一行」，
     * 而它会被后续的编辑、导入覆盖式更新、数据修复改掉；
     * 报告要披露的是「谁当时录入了这条案例」，那个事实不能变。
     */
    private Long enteredBy;

    /**
     * 🔴 录入时间，{@code MANUAL} / {@code IMPORT} 时必填
     *
     * <p>🔴 与 {@link #enteredBy} 同一个理由，不用 {@code create_time}。
     */
    private LocalDateTime enteredAt;

    /**
     * 🔴 置信度，{@code MANUAL} 时<b>必须为 NULL</b>
     *
     * <p>人工录入没有算法置信度这个概念 —— 给它填一个 0.95 是伪造了一个不存在的度量，
     * 而下游（AI 排序）会照着这个数字相信它。
     */
    private BigDecimal confidence;

    /**
     * 🔴 是否已核实，默认 {@link #VERIFIED_NO}
     *
     * <p>未核实的手动案例<b>不参与 AI 排序</b>，但<b>可被人工选用</b>（§1.4）。
     * 这两句必须同时成立：只留前半句会让刚录完的案例永远排不上，
     * 评估师的第一反应是「这系统没用」；只留后半句会让未核实的数据混进自动排序。
     *
     * <p>🔴 批量导入的案例一律 {@code false}，且这句话必须写进导入向导第一屏。
     */
    private Integer isVerified;

    /**
     * 🔴 案例去重指纹：{@code (community_name, address, transaction_date, transaction_price)}
     * 的规范化哈希（§11.2.3）
     *
     * <p>命中则标「跳过」（{@code CASE_DUPLICATE_FINGERPRINT}），不整批失败。
     *
     * <p>🔴 「规范化」的具体口径由 {@code QlzgCaseFingerprint} 一处定义，
     * 不在录入与导入两条路上各写一遍：两条路算出不同指纹的话，
     * 同一条案例手动录一次、导入一次，会存成两行，
     * 而两行的 {@code fingerprint} 不同 → 唯一键拦不住 → 召回时出现两次。
     * 唯一键与打分都依赖这个哈希，所以它的口径错一处，两层防线同时失效。
     */
    private String fingerprint;

    /**
     * 品类特有属性
     *
     * <p>🔴 与 {@code QlzgSubjectDO#attrs} <b>不同口径</b>，虽然列名与 JSON 形状一样：
     * 那一侧有一份事实源（{@code qlzg_category.param_schema}）逐键校验，
     * 且标了 {@code indexed=true} 的键会投影进 {@code qlzg_subject_index} 被 R01–R48 读到。
     * 本列<b>两者都没有</b>，原因是一条结构事实：案例行上没有 {@code category_code}，
     * 而 {@code case_kind → 品类} <b>不是一个函数</b> —— 住宅抵押与住宅转让是两个品类、
     * 共用 {@code REAL_ESTATE_TRANSACTION} 一个案例库类型，
     * 反查会得到两份互相冲突的 schema，随便挑一份就是拿 A 品类的必填项去卡 B 品类的案例。
     *
     * <p>⚠️ 于是本列在 MVP 期<b>没有任何消费方</b>：打分表（§11.2.4）里没有一项来自它，
     * R03「地名 / 小区名一致」读的是 {@code subject.attrs} 而不是 {@code case.attrs}。
     * 它现在的作用只是「来源给了几个额外字段，别丢掉」。
     * 🔴 所以<b>不要</b>给它加校验规则，也<b>不要</b>让任何规则去读它 ——
     * 一份没有事实源的 JSON 一旦被规则读，就再也没有人能说清「这个键合法吗」。
     * 真要让它参与判定，先给 {@code qlzg_category.param_schema} 加一个 {@code scope = CASE_ATTR}
     * （🔴 <b>不是</b>另起一列 {@code case_attr_schema}：标的属性 / 测算参数 / 报告字段
     * 三类本来就共用 {@code param_schema} 这一列、靠 {@code scope} 区分，
     * 第四类单独占一列会多出第二条 schema 加载路径与第二个校验器，
     * 并且把「哪一份 schema 才算数」这个已经答清楚的问题重新变成开放问题），
     * 并让它能按 {@code case_kind} 唯一定位 —— 那是 I15（可比公司库）的事。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> attrs;

    private String remark;

    /**
     * 🔴 是不是平台共享库的行（{@code tenant_id IS NULL}）
     *
     * <p>共享行<b>看得见但改不了</b>：租户拦截器拦不住它
     * （{@code tenant_id = 121} 对 NULL 行恒为假，拦截器只会让共享行「查不到」，
     * 而 {@code QlzgCaseMapper} 的读方法刻意关了拦截并写了 {@code OR tenant_id IS NULL}），
     * 所以「不许改」这道约束只能在 Service 里显式判，判据就是本方法。
     * 漏判的后果是 A 机构改掉全平台都在用的那条案例，
     * B 机构报告里引用的数字跟着变，而两边的操作日志里都没有痕迹。
     */
    public boolean shared() {
        return getTenantId() == null;
    }

    /**
     * 归属口径，供 {@code QlzgCaseRespVO#tenantScope} 这个派生字段用
     */
    public String scope() {
        return shared() ? SCOPE_SHARED : SCOPE_PRIVATE;
    }

}
