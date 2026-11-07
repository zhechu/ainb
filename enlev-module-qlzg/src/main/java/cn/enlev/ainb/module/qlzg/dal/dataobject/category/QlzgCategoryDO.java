package cn.enlev.ainb.module.qlzg.dal.dataobject.category;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 评估品类定义 DO —— {@code qlzg_category}（§8.1 五要素的载体）
 *
 * <h3>五要素</h3>
 * ① 准则包 {@link #standardCodes} ② 章节子树 {@link #sectionSchema}
 * ③ 方法集 {@link #methodCodes} ④ 参数 schema {@link #paramSchema}
 * ⑤ 案例库类型 {@link #caseKind}（+ {@link #caseRecallLayers} 召回层与
 * {@link #caseScoreWeights} 打分权重）。
 *
 * <h3>🔴 五个 schema 列一律用 {@code String} 存原文，不用 {@code JacksonTypeHandler}</h3>
 * 这是本 DO 与全仓惯例最不一样的一处，理由是一条<b>静默的数据丢失</b>：
 *
 * <p>这些 JSON 是<b>数据不是代码</b>，而且<b>不属于任何单个迭代</b> ——
 * 种子脚本 06 灌进去的 {@code param_schema} 里，{@code chain_step} 是 I3 比较法修正链用的、
 * {@code field_kind} 是 I4 闸 A 用的、{@code default_strategy} 是 I1/I4 两边都读的。
 * 若把这一列映射成 {@code List<QlzgParamSchemaItem>} 而那个类只声明了 I1 需要的字段，
 * 那么<b>任何一次 {@code updateById(整个 DO)}</b> 都会把未声明的键写没。
 * 它不报错、不影响本次操作、也不影响 I1 —— 直到 I3 上线那天发现
 * 「修正链五步系数读不到 chain_step，顺序全乱」，而现场没有任何线索指回一次品类状态切换。
 *
 * <p>所以口径是：<b>DO 层保真存原文，类型化解析放在服务层的 reader 里按需做</b>。
 * 写回时是原样回写同一串文本，字节级无损。
 *
 * <p>⚠️ 附带一条实现纪律：本表的更新<b>只允许指定列</b>（{@code LambdaUpdateWrapper.set(...)}），
 * 不允许 {@code updateById(DO)}。即使 String 已经无损，整行覆盖仍会把
 * {@code creator}/{@code create_time} 一并带上，而这一行是「30 年不动的平台预置定义」。
 *
 * <h3>🔴 {@code tenant_id = 0} 是平台预置行，读取要跨租户</h3>
 * 种子脚本 06 灌的就是这类行。读法见 {@code QlzgCategoryMapper} 的类注释：
 * 在 <b>Mapper 的 default 方法里</b>用 {@code TenantUtils.executeIgnore} 包住查询，
 * 条件写成 {@code tenant_id IN (0, 当前租户)}，而当前租户取自
 * {@code TenantContextHolder.getRequiredTenantId()} —— 🔴 <b>绝不能来自请求参数</b>，
 * 否则 {@code ?tenantId=0} 就成了「看全平台所有机构的自建品类」。
 *
 * <p>🔴 刻意不用 {@code @InterceptorIgnore(tenantLine = "true")}（脚本 03 的列注释推荐过它，
 * 脚本 11 §4 已改）：两者效果相同，但注解是<b>方法级</b>的，每加一个读方法都要记得标一次，
 * 而忘标的现象是「品类列表为空」—— HTTP 200、无异常、与正确代码字节级一致。
 * 包在 default 方法体里则是<b>调用级</b>的，第二个调用方（I3 参数查表）、第三个（I5 规则求值）
 * 拿不到未包装的版本，「忘记关」在结构上不可能发生。
 *
 * <p>写方法<b>不</b>关拦截，走正常拦截器路径：机构自建品类必须落在自己的
 * {@code tenant_id} 上。也刻意<b>不</b>把本表加进 {@code enlev.tenant.ignore-tables} ——
 * 那个开关是表级的，一开就同时关掉了 INSERT 时的 {@code tenant_id} 自动填充，
 * 结果是新建的品类静默写成 {@code tenant_id = 0}，即「全平台可见」。
 *
 * <h3>🔴 {@code category_code} 全局唯一，唯一键不含 {@code tenant_id}</h3>
 * {@code qlzg_project} / {@code qlzg_task} / {@code qlzg_phrase} / {@code qlzg_feedback} /
 * {@code qlzg_progress_stage} 全都用<b>裸 varchar</b> 引用它而不是引用 id，
 * 所以码空间必须全局唯一，否则 {@code category_code = 'X'} 在跨表 join 时是歧义的。
 *
 * <h3>🔴 没有 {@code extJson} 字段</h3>
 * 理由见 {@code QlzgClientDO} 的类注释。I29 连同校验器一起加。
 * 但本表恰恰是<b>唯一不该有</b> {@code ext_json} 的：品类定义是平台资产，
 * 机构自定义属性挂在项目 / 标的 / 委托方 / 资料上，挂在品类定义上没有语义。
 *
 * @author 走进新时代
 */
@TableName("qlzg_category")
@KeySequence("qlzg_category_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCategoryDO extends TenantBaseDO {

    /**
     * 🔴 平台预置品类的 {@code tenant_id}
     */
    public static final Long TENANT_ID_PLATFORM = 0L;

    /**
     * 状态：启用
     */
    public static final Integer STATUS_ENABLE = 1;

    /**
     * 状态：停用（{@code CATEGORY_DISABLED}）
     */
    public static final Integer STATUS_DISABLE = 0;

    private Long id;

    /**
     * 🔴 全局唯一品类码，如 {@code REAL_ESTATE_MORTGAGE_RESIDENTIAL}
     *
     * <p>方案 §11.9 的 R20 判定要点里写的是「品类 = RE_MORTGAGE」—— 那是缩写不是码。
     * 统一取全称，五张引用表与 R20 的 expr 都用同一个串。
     */
    private String categoryCode;

    private String categoryName;

    /**
     * 父品类码（房地产 → 房地产抵押 → 住宅抵押）
     */
    private String parentCode;

    /**
     * 对应 {@code qlzg_subject.subject_type} 的枚举值
     */
    private String subjectType;

    /**
     * ① 准则包：{@code qlzg_standard.standard_code} 的 JSON 数组
     */
    private String standardCodes;

    /**
     * ② 章节子树的 JSON 对象：{@code {schema_version, clause_standard, nodes[]}}
     *
     * <p>🔴 {@code schema_version} 是 {@code qlzg_template.section_schema_version} 绑定的那一串，
     * 改这棵树必须升版本号：{@code qlzg_template_version.section_schema_snapshot} 冻结的是某一版，
     * 原地改会让已发布模板的快照与品类当前定义悄悄分叉（§11.17.5）。
     */
    private String sectionSchema;

    /**
     * ③ 方法集的 JSON 对象：{@code {allowed[], recommended[], forbidden[]}}，
     * 取值对应 24 个 ValuationMethod（{@code CALCULATION_METHOD_NOT_ALLOWED}）
     */
    private String methodCodes;

    /**
     * ④ 参数 schema 的 JSON 数组，每项含
     * {@code {key, label, type, unit, scope, required, indexed, scale, rounding, options, range,
     * default_strategy, field_kind, chain_step}}
     *
     * <p>🔴 {@code scope} 是种子脚本 06 新增的键（方案未定义）：一本共用字典里同时住着
     * 标的属性 / 测算参数 / 报告字段三类东西，而 {@code indexed} 只对第一类有意义。
     * 消费方（I1 投影、I3 参数查表、I4 字段渲染）<b>必须按 scope 分派，不要靠 key 名前缀猜</b>。
     *
     * <p>🔴 {@code indexed=true} 且 {@code scope=SUBJECT_ATTR} 的 key 才进
     * {@code qlzg_subject_index} 投影，进而被 R01–R48 读到。
     * {@code ext_json} 永远不进投影、永远不被规则读（§11.20.4 铁律 1，I29 的启动期硬断言守着）。
     *
     * <p>🔴 {@code scale} 与 {@code rounding} 逐键声明，是 D5「同输入两次跑结果 bit 级一致」的前提。
     */
    private String paramSchema;

    /**
     * ⑤ 案例库类型，对应 {@code qlzg_case.case_kind}
     */
    private String caseKind;

    /**
     * 🔴 召回层定义的 JSON 数组（有序），每层 {@code {layer, field, op, hard, ratio/months/meters, note}}
     *
     * <p>{@code hard=true} 只有前三层。后三层做成「超范围降权」而不是「排除」——
     * 严格过滤在市场不活跃区域会直接召回 0 条、触发 R48 走受限披露，
     * 而放宽一点找到 3 条远案例 + 大幅修正，实务上比「无案例可用」更有价值（但必须标红，R33 WARN）。
     */
    private String caseRecallLayers;

    /**
     * 🔴 确定性打分权重表的 JSON 对象：{@code {total_max, items[], determinism{}}}
     *
     * <p>{@code items[].tiers} 是<b>有序</b>数组，命中即取第一个满足的档，全部不满足取 0。
     * 用数组而不是并列的 if，是为了让 {@code qlzg_case_match.score_detail} 能逐项存
     * 「为什么这条案例排第一」（§11.2.4）。
     *
     * <p>🔴 {@code determinism} 三条：不用 double、按数组顺序遍历（不用 HashMap）、不引入随机数。
     */
    private String caseScoreWeights;

    /**
     * 🔴 必备资料清单的 JSON 数组，缺件检测的依据（→ R17）。
     * 每项 {@code {item_code, name, required, min_count, law_basis}}
     *
     * <p>🔴 {@code required} 是<b>多态</b>的，消费方要认三种形态：
     * 布尔 {@code true}、字符串 {@code "IF_STATUTORY"}、字符串 {@code "IF_<FIELD>_EQ_<VALUE>"}
     * （如 {@code "IF_RIGHT_TYPE_EQ_出让"}）。
     * 缺件检测那个集合差（§11.1.4）<b>必须先求值条件再取集合</b> ——
     * 直接 {@code required == true} 过滤会漏掉条件必备项，
     * 表现是「划拨地项目缺土地出让合同，系统说资料齐了」。
     *
     * <p>🔴 项码键名统一用 {@code item_code}（方案 §11.1.4 的示例写 {@code code}、
     * §10.2 写 {@code item_code}，两处不一致；取后者，因为它与
     * {@code qlzg_material.checklist_item_code} 同名，集合差两侧字段名对得上）。
     */
    private String materialChecklist;

    /**
     * 该品类默认是否法定评估（可被 {@code qlzg_project.is_statutory} 覆盖）
     *
     * <p>🔴 住宅抵押默认 0：银行抵押贷是商业行为，不涉及国有资产或公共利益（法第 3 条）。
     * 涉国资的房产抵押走 {@code is_statutory=1}，R14 随即要求两名评估师。
     */
    private Boolean isStatutoryDefault;

    /**
     * 档案保存年限（15 / 30，法第 29 条；法定评估 30）
     */
    private Integer retentionYears;

    /**
     * 状态：{@link #STATUS_ENABLE} / {@link #STATUS_DISABLE}
     *
     * <p>🔴 用 {@code Integer} 而不是枚举：全仓 {@code status} 列都是 tinyint + 0/1，
     * 代码生成器、字典翻译、前端 {@code DICT_TYPE.COMMON_STATUS} 三处都按这个口径写死了。
     */
    private Integer status;

}
