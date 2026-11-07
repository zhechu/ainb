package cn.enlev.ainb.module.qlzg.dal.dataobject.param;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 评估参数 DO —— {@code qlzg_param}
 *
 * <p>定位键是<b>四维</b>：辖区 × 行业 × 时点 × 版本（§11.3.1，源自 §3.4.3 Equidam 迁移）。
 * 对应 {@link #regionCode} / {@link #industryCode} /
 * {@link #effectiveFrom}+{@link #effectiveUntil} / {@link #versionNo}。
 *
 * <h3>🔴 {@code param_key} 是<b>开放字典</b>，不在代码里枚举</h3>
 * 它由 {@code qlzg_category.param_schema} 声明（§2.4 决策 #3），
 * 所以本类<b>没有</b> {@code paramKey} 的取值枚举，也不该有：
 * 加一个品类的参数就要发一次版的话，「品类是数据不是代码」这个设计就废了。
 * 消费方要按 {@code scope=PARAM} 从 {@code QlzgCategoryService#getParamSchemaItems}
 * 拿这一份品类有哪些键、每个键的 scale 与 rounding。
 *
 * <p>🔴 由此推出的一条纪律：{@code param_key} 的<b>拼写错误不会报错</b>。
 * 写 {@code capitalization_rat} 进库，四维回退查 {@code capitalization_rate} 时
 * 查不到，返回的是「无参数」——评估师看到的是「请人工录入」，
 * 而他会以为参数库真的没有这个参数，于是手工填了一个，
 * 那条错误拼写的行就永远躺在库里没人删。
 * 所以参数录入表单的 {@code param_key} <b>必须是下拉</b>（取自品类的 param_schema），
 * 不是自由输入框。
 *
 * <h3>🔴 三个值列互斥，但<b>不做数据库约束</b></h3>
 * {@link #valueNum} / {@link #valueStr} / {@link #valueJson} 按 {@code param_schema} 里
 * 该键的 {@code type} 决定用哪一个（DECIMAL/INT → num，STRING/ENUM/DATE → str，
 * 复合参数如基准地价修正系数表 → json）。
 *
 * <p>不加 CHECK 约束的理由与 {@code QlzgCaseMatchDO#rejectedReason} 同一条：
 * 约束会让「先建行、后填值」的录入流程直接失败，而校验点在 Service
 * （类型必须与 param_schema 声明的一致，不一致就拒绝），那里能给出
 * 「参数『资本化率』声明为 DECIMAL，但你填的是字符串值」这句人话。
 *
 * <h3>🔴🔴 {@code tenant_id} <b>可空</b>：NULL = 平台级参数，非 NULL = 机构内部参数</h3>
 * 与 {@code qlzg_case} 同一个形状（全仓 48 张表里只有三张这么做：{@code qlzg_case}、本表、
 * I15 的 {@code qlzg_comparable_company}），但<b>理由不同</b>：案例库要共享是因为单个机构的案例量永远不够；
 * 参数要共享是因为政府发布的基准地价、准则给的系数对每个机构<b>本来就是同一份</b>，
 * 让 200 家机构各录一遍同样的文号，结果是 200 份互相不一致的拷贝。
 *
 * <p>🔴 由此推出：{@link #sourceType} 为 {@code ORG_INTERNAL} 时 {@code tenant_id}
 * 必须非空，其余四类通常是 NULL。这不是巧合而是因果 ——
 * 只有「机构内部」这一类的取值是<b>这家机构自己的</b>判断。
 *
 * <p>🔴 混合可见性的读法（{@code TenantUtils.executeIgnore} + 显式写
 * {@code (tenant_id = 当前租户 OR tenant_id IS NULL)}）收在 Mapper 的 default 方法里，
 * 与 {@code QlzgCaseMapper} 同一条纪律，理由也同一条：
 * 四个调用方里任何一个忘了，后果要么是跨租户泄漏（看到别家机构的内部参数），
 * 要么是静默查不到（平台级参数一条也查不出，HTTP 200 无异常）。
 *
 * <h3>🔴 {@link #effectiveUntil} 必填，长期有效要<b>显式</b>填 9999-12-31</h3>
 * 脚本 03:672-674 的表头注释：「基准地价三年一更，用错版本是常见退单原因」。
 * 列有 {@code NOT NULL DEFAULT '9999-12-31'}，但<b>不能靠默认值</b>：
 * 靠默认值的话「我没填」与「我判断它长期有效」在库里是同一个东西，
 * 而前者是漏了、后者是专业判断。所以 Service 层显式校验
 * （{@code PARAM_EFFECTIVE_UNTIL_REQUIRED}），文案里把 9999-12-31 写出来。
 *
 * <h3>🔴🔴 11 个可空列挂了 {@code updateStrategy = ALWAYS}，所以 {@code updateById} 是<b>全行更新</b></h3>
 * MP 的默认字段策略是 NOT_NULL：{@code updateById} 会<b>跳过</b>所有 null 字段。
 * （⚠️ 这个策略值在 MP 3.5 里叫 {@code ALWAYS}，老版本的 {@code IGNORED} 已被删掉，
 * 搜到的旧文档写着 {@code FieldStrategy.IGNORED} 的一律编译不过。）
 * 而本表的可空列里，NULL 是<b>有语义</b>的（{@link #categoryCode} NULL = 通用参数、
 * {@link #industryCode} NULL = 全行业、{@link #effectiveFrom} NULL = 不限起始、
 * 三个值列里只有一个是本行的值）。于是「把生效起始日清空」这个操作
 * 在默认策略下<b>静默地什么都不做</b>：接口返回成功，那一列还是旧日期，
 * 而四维回退照旧按它过滤 —— 一条参数会在某个基准日之后突然查不到，
 * 界面上却看不出它被改过。这与本表其余每一处「存得进去、查不出来」是同一类故障。
 *
 * <p>🔴 代价与纪律：挂了 ALWAYS 之后，<b>不要</b>对本 DO 写「只改一列」的部分更新 ——
 * 一个只设了 {@code id} 与 {@code status} 的对象会把那 11 列<b>全部清成 NULL</b>。
 * 要改一列，先 {@code QlzgParamMapper#selectVisibleById} 取回整行、改完再整体写回。
 * 🔴 {@code qlzg_param} 的写路径只有 {@code QlzgParamServiceImpl} 一处，
 * 这条纪律现在容易守；写下来是因为「容易守」不等于「下一个人知道要守」。
 *
 * <p>⚠️ 另外两条同类的处置<b>刻意没有</b>照抄到这里：
 * {@code qlzg_param_snapshot} 的「只能改值、不能改值的类型」
 * （那张表是<b>不可变</b>档案，改类型等于换参数，所以用领域规则挡住，不开 ALWAYS），
 * 与 {@code QlzgClientDO} 的「三态约定」（身份证号 / 手机号<b>不允许清空</b>，
 * 所以留空 = 没碰过，恰好要的是 NOT_NULL 策略）。
 * 三张表三种策略，各自对着自己那一列的语义，不要统一它们。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_param", autoResultMap = true)
@KeySequence("qlzg_param_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgParamDO extends TenantBaseDO {

    /**
     * {@link #effectiveUntil} 的「长期有效」哨兵值
     *
     * <p>🔴 提在这里而不是散着写 {@code LocalDate.of(9999, 12, 31)}：
     * 它与 DDL 的 {@code DEFAULT '9999-12-31'} 是同一个事实的两份拷贝，
     * 而四维回退要用它做「覆盖 base_date」的区间比较。
     * 两处不一致的表现是「一个长期有效的参数在某一天之后突然查不到了」，
     * 那一天正好是有人把其中一处改成 9999-12-30 的那天。
     */
    public static final LocalDate EFFECTIVE_UNTIL_FOREVER = LocalDate.of(9999, 12, 31);

    /**
     * {@link #status} 的取值：启用
     */
    public static final Integer STATUS_ENABLED = 1;

    /**
     * {@link #status} 的取值：停用
     */
    public static final Integer STATUS_DISABLED = 0;

    /**
     * {@link #canBeBlockRule} 的取值：由本参数派生的规则可以配 BLOCK
     */
    public static final Integer CAN_BE_BLOCK_RULE_YES = 1;

    /**
     * {@link #canBeBlockRule} 的取值：不可以配 BLOCK
     */
    public static final Integer CAN_BE_BLOCK_RULE_NO = 0;

    private Long id;

    /**
     * 🔴 参数键，<b>开放字典</b>，由 {@code qlzg_category.param_schema} 声明，见类注释
     */
    private String paramKey;

    /**
     * 参数名称（给人看的那个，如「资本化率」）
     */
    private String paramName;

    /**
     * 品类码，🔴 <b>可空 = 通用参数</b>
     *
     * <p>例如「无风险利率」对所有品类都是同一个数，不该按品类各存一份。
     * 四维回退的品类降级那一级就是从这里来的：先查本品类的，查不到查通用的。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String categoryCode;

    /**
     * 🔴 维度①辖区：国标行政区划码，{@code 000000} = 全国
     *
     * <p>回退链是 {@code 330106 → 330100 → 330000 → 000000}（区 → 市 → 省 → 全国），
     * 🔴 逐级只把<b>末尾两位抹成 0</b>，不是查父级表 ——
     * 国标码本身就编码了层级，查表会引入一次 join 和一个新的失败点。
     */
    private String regionCode;

    /**
     * 🔴 维度②行业：国民经济行业分类，空 = 全行业
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String industryCode;

    /**
     * 数值。🔴 {@code decimal(24,8)}，读出来是 {@code BigDecimal}，
     * 测算路径上<b>禁止</b {@code double}（D5 四条硬约束之一，§11.4.2）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal valueNum;

    /**
     * 字符串值（STRING / ENUM / DATE 类型的参数）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String valueStr;

    /**
     * 复合参数（如基准地价修正系数表）
     *
     * <p>🔴 用 {@code Map} + {@code JacksonTypeHandler}，与 {@code QlzgSubjectDO#attrs}
     * 同一个理由：形状是<b>数据</b>，不同品类的复合参数结构不一样。
     * ⚠️ 但落库之后<b>键序会被 MySQL 重排</b>（json 列按键长升序、同长按字节序），
     * 所以修正系数表这类<b>顺序有意义</b>的复合值必须存<b>数组</b>而不是对象 ——
     * 数组的元素顺序 MySQL 不动。本仓在 {@code ext_json} 上已经栽过一次
     * （那次是承诺「按 sort 保序」而实际不保）。
     */
    @TableField(typeHandler = JacksonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private Map<String, Object> valueJson;

    /**
     * 单位（如「元/㎡」「%」）
     *
     * <p>🔴 {@code unit="%"} 意味着<b>库里存小数、界面显示百分数</b>
     * （{@code QlzgParamSchemaItem#storesFraction()} 那条长注释）：
     * 录入与校验一律用小数，展示侧 ×100。
     * 存 6.5 而不是 0.065 的话，收益法算出来会差 100 倍，
     * 而这个错误<b>在报告里看不出来</b> —— 数字都很长很像样。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String unit;

    /**
     * 🔴 维度③时点：生效起。<b>可空 = 不限起始</b>
     *
     * <p>与 {@link #effectiveUntil}（NOT NULL，永久有效要显式写
     * {@link #EFFECTIVE_UNTIL_FOREVER}）<b>刻意不对称</b>：
     * 「从什么时候开始有效」对一条既有的政府文件常常答不出来
     * （文件没写施行日期、或者写的是「自发布之日起」而发布日不可考），
     * 逼着录入的人编一个日期，比留空更坏 —— 编出来的日期会被四维回退当成真判据，
     * 于是一条本该命中的参数因为一个编造的起始日而被过滤掉，
     * 而它在参数库里看着完全正常。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDate effectiveFrom;

    /**
     * 🔴 维度③时点：生效止。必填或显式为 {@link #EFFECTIVE_UNTIL_FOREVER}，见类注释
     */
    private LocalDate effectiveUntil;

    /**
     * 🔴 维度④版本
     *
     * <p>🔴🔴 它是 {@code varchar(32)}，所以「取最新版」是<b>字典序</b>不是数值序：
     * {@code "9" > "10"}。四维回退在同一级命中多行时按本列降序取第一行，
     * 于是版本写成 {@code 1…12} 的库会在第 10 版开始<b>静默取到旧版</b> ——
     * 不报错，算出来的数看着也正常，只有对着参数库逐条核的人才发现用的是第 9 版。
     *
     * <p>处置：版本号一律写成<b>等宽或日期式</b>（{@code 2026A} / {@code 2026-01} /
     * {@code V001…V012}），录入表单的提示里要写这一句。
     * 🔴 <b>刻意不</b>把本列改成数值型或加一个 {@code version_seq} 列：
     * 政府文件的版本号形状不由我们定（「〔2018〕35 号」「2023 版」「第 3 次修订」都有），
     * 强行数值化会逼着录入的人编一个数出来，而那个数与文号对不上，
     * 质询时就答不出「你说的第 7 版是哪个文件」。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String versionNo;

    /**
     * 🔴 取值依据（哪个文件、哪一页、哪次测算）→ R25「取价依据齐备」
     *
     * <p>🔴 冻结快照会把这一列<b>连值一起</b>抄进
     * {@code qlzg_param_snapshot.basis}（增量脚本 15 补的列）：
     * 只冻值不冻依据的话，15 年后能看到「资本化率 6.5%」，
     * 却答不出「依据是哪个文件」—— 而那正好是质询要问的那一半。
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String basis;

    /**
     * 依据文件，弱引用 {@code infra_file.id}
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long basisFileId;

    /**
     * 来源类型，枚举值见 {@link QlzgParamSourceTypeEnum}
     *
     * <p>🔴 冻结快照同样会抄一份进 {@code qlzg_param_snapshot.source_type}，
     * 因为 R36（{@code params.noSourceTypeCount == 0} 与
     * {@code !params.allKeyParamsExpertGuide}）判的是<b>冻结那一刻</b>的来源类型：
     * 回联本表读到的是今天的值，参数从 GOVERNMENT 改成 ORG_INTERNAL 之后，
     * 一份三年前的报告会被今天的规则判成另一档，而 R36 是 WARN，没人会注意到它变了。
     */
    private String sourceType;

    /**
     * 🔴 由本参数派生的规则能否配 BLOCK
     *
     * <p>{@code sourceType = EXPERT_GUIDE} 时<b>代码层面强制为
     * {@link #CAN_BE_BLOCK_RULE_NO}</b>（§4.7 优先级 5 永不升级为 BLOCK），
     * 见 {@link QlzgParamSourceTypeEnum#canBeBlockRule()}。
     *
     * <p>🔴 由代码写、不由前端禁用输入框：前端禁用只是提示，
     * 绕过前端照样能提交 1，而库里那一列一旦被写成 1，
     * I5 的规则配置页就会允许把一条专家指引配成 BLOCK，那时已经没有第二道校验了。
     */
    private Integer canBeBlockRule;

    /**
     * 发布机构
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String publishedBy;

    /**
     * 状态：{@link #STATUS_ENABLED} / {@link #STATUS_DISABLED}
     *
     * <p>🔴 四维回退<b>只查启用的行</b>。停用不是删除：
     * 已经冻结进快照的历史测算仍指着这一行（{@code param_snapshot.param_id}），
     * 删了之后那份快照就无法自解释，而它要撑 15/30 年。
     *
     * <p>🔴 STALE 判定读的是 {@code BaseDO#updateTime}（本表的 {@code update_time} 列，
     * {@code ON UPDATE CURRENT_TIMESTAMP}）：它晚于某次测算的冻结时间，
     * 那次测算就<b>可能</b>过期 —— 是否真的过期要看那一次有没有用到这一行，
     * 判据在 {@code qlzg_param_snapshot}（哪次测算冻了哪个参数）而不在本表。
     * 所以本类<b>刻意不加</b>一个「最后修改时间」字段：
     * {@code update_time} 已经有了，再加一个 {@code paramUpdateTime} 就会出现
     * 两列表达同一件事，而其中一列不会被 {@code ON UPDATE} 自动维护。
     */
    private Integer status;

}
