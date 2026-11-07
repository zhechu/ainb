package cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgLawDomainEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleTargetKindEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 复核规则定义 DO —— {@code qlzg_review_rule}（R01–R48）
 *
 * <h3>🔴 I5 已把 20 列补齐，但三个枚举列<b>刻意仍按 {@code String} 映射</b></h3>
 * 本类原先只映射 5 列（I29-c 只需要读 {@code expr} 去扫扩展字段路径），
 * 那时的类注释写着「{@code law_domain} / {@code severity} / {@code target_kind} 都该是枚举」。
 * I5 补齐时<b>没有</b>把它们映射成枚举类型，理由是本仓的一条既有事实：
 * <b>全仓没有一处 {@code @EnumValue}、没有一处 {@code implements IEnum}、
 * 也没有 {@code default-enum-type-handler} 配置</b>（实测 grep 全模块）。
 * 也就是说 MP 的枚举类型处理在本仓<b>从未被启用过</b>，
 * 为一张表引入它等于引入一个没有先例的持久化机制 ——
 * 而它出问题的形状是「读出来是 null」，不报错。
 *
 * <p>🔴 折中做法是：<b>列存 {@code String}，取值走本类的类型化方法</b>
 * （{@link #lawDomain()} / {@link #severity()} / {@link #targetKind()}）。
 * 这样「{@code EXPERT_GUIDE} 不许配 BLOCK」那条校验仍然落在类型上
 * （{@code severity().exceeds(lawDomain().maxSeverity())}，编译期就查），
 * 而消费侧不必到处写 {@code of(...)}，也不会出现
 * {@code "BLOCK".equals(x)} 这种手写比较漏一个分支的静默失效。
 *
 * <p>⚠️ 于是本类<b>同时</b>有 {@code getSeverity()}（Lombok 生成，返回 String）
 * 与 {@code severity()}（手写，返回枚举）。这不是重复：
 * 前者是持久化用的原始值，后者是判定用的类型化值。
 * 🔴 手写方法名一律避开 accessor 形状（不叫 {@code isXxx()}）——
 * 手写一个 {@code isXxx()} 与 Lombok 的 {@code getXxx()} 并存，
 * 会让 {@code POJOPropertiesCollector} 把这个属性整个摘掉
 * （见 {@code QlzgFieldDefDO#platformPreset()} 上那条警告）。
 *
 * <h3>🔴 {@code expr_params} 存原文 {@code String}，不挂 {@code JacksonTypeHandler}</h3>
 * 与 {@code QlzgCategoryDO} 的五个 JSON 列同一条口径：<b>DO 层保真存原文，
 * 类型化解析放在服务层的 reader 里按需做</b>。
 * 这里的具体风险是「键的集合不属于任何单个迭代」：
 * 种子脚本 07 灌进去的 {@code expr_params} 里，{@code tolerance} 是 R06 用的、
 * {@code maxDistanceRatio} 是 R33 用的、{@code banPhrases} 是 R21 用的、
 * {@code minChainProduct} / {@code maxChainProduct} 是 R35 用的。
 * 若映射成一个只声明了其中几个键的类型化类，
 * 任何一次 {@code updateById(整个 DO)} 都会把未声明的键写没 ——
 * 不报错、不影响本次操作，直到某条规则的运行期表现悄悄换了阈值。
 *
 * <h3>🔴 平台预置行（{@code tenant_id = 0}）对机构<b>只读</b></h3>
 * {@code uk_rule_code} 是 {@code rule_code} <b>单列</b>全局唯一（不含 {@code tenant_id}），
 * 所以机构<b>无法</b>为 R33 建一条自己的覆盖行 —— 那条路在 schema 上就是堵死的。
 * 于是「{@code expr_params} 存机构可调阈值、改阈值不发版」（§11.9.1 纪律 1）
 * 在本仓的落地口径是：
 * <ul>
 * <li>机构要改阈值 → <b>新建一条自己的</b> {@code ORG_INTERNAL} 规则
 *     （新 {@code rule_code}，脚本 07 头部说的就是这个）；</li>
 * <li>平台预置规则的阈值 → 由平台发增量脚本改，机构看不到编辑入口。</li>
 * </ul>
 * 🔴 I5-e 的配置页必须把这件事<b>说出来</b>（预置行的阈值区显示只读 + 一句
 * 「如需本机构口径，请新建机构内部规则」），而不是让保存按钮静默无效 ——
 * 一个点了没反应的保存按钮，用户会当成「平台坏了」。
 *
 * <h3>🔴 {@code expr} 存的是可执行表达式（aviator），不是自然语言描述</h3>
 * 只存描述就意味着改一条规则要发一次版，而 §11.9 的整个卖点就是「改阈值不发版」。
 * 48 条种子（脚本 07）的实际形状是<b>点号路径</b>：
 * {@code sections.missingRequiredCount == 0}、{@code calc.activeMethodCount >= 2}、
 * {@code math.abs(fields.total_price.rendered - ...) <= p.tolerance + calc.unitPriceRoundingSlack}
 * （R06 的这一条是脚本 33 改过之后的形状：容差里放行了单价的舍入余量，理由写在那个脚本第 1 节）。
 *
 * <p>🔴 而它<b>永远不许</b>出现 {@code ext.} / {@code extJson.} / {@code ext_json} 这类路径。
 * 理由是扩展字段机构可以随时改名、停用、换控件类型，而一份报告要在 30 年后被调出来举证：
 * 让复核结论依赖这样一个字段，等到发现的时候字段早就被改名过了，
 * 历史命中记录<b>无法解释</b> —— 那不是能事后修的状态。
 * 守着这条的是 {@code QlzgStartupAssertion}（启动期硬断言）与测试 #37，
 * 而不是这里的注释。
 *
 * <h3>🔴 写库纪律：本表<b>只允许指定列更新</b></h3>
 * 补齐 20 列之后 {@code updateById} 已经不会丢列了，但仍然不许用 ——
 * 平台预置行是「30 年不动的定义」，整行覆盖会把 {@code creator} / {@code create_time}
 * 一并带上（与 {@code QlzgCategoryDO} 同一条纪律）。
 * 机构自建规则的更新走 {@code LambdaUpdateWrapper.set(...)}。
 *
 * @author 走进新时代
 */
@TableName("qlzg_review_rule")
@KeySequence("qlzg_review_rule_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReviewRuleDO extends TenantBaseDO {

    /**
     * {@code tenant_id} 为这个值时表示平台预置规则（R01–R48，种子脚本 07 灌的就是这类行）
     *
     * <p>🔴 与 {@code QlzgFieldDefDO#TENANT_ID_PLATFORM} 是同一个约定，但<b>刻意各留一份常量</b>：
     * 两张表的「平台行」是两件独立的事（一张是字段定义、一张是复核规则），
     * 共用一个常量会让「改掉其中一个」看起来像「两个都改了」。
     */
    public static final Long TENANT_ID_PLATFORM = 0L;

    private Long id;

    /**
     * 规则码 R01…R48，{@code uk_rule_code} 全局唯一
     *
     * <p>🔴 启动期断言的报错信息<b>必须</b>带上它（测试 #37④）：
     * 运维面对的是 3000 行启动日志，一句「有规则引用了扩展字段」等于什么都没说。
     *
     * <p>🔴 它是 {@code qlzg_review_run.rule_code} 的被引用方，而那一列是<b>裸 varchar</b>
     * （不是外键）—— 因为规则行可以被停用、被机构改名，而历史命中记录必须仍能自解释。
     * 各迭代上线时<b>只翻 {@code enabled}，不要重新 INSERT</b>（会撞这个唯一索引，
     * 且它<b>不含 {@code deleted}</b>，软删过的码也占着）。
     */
    private String ruleCode;

    /**
     * 规则名称，只为让报错信息可读
     *
     * <p>⚠️ 它不参与任何判定。运维认得「R33 案例距离与区位一致性」，
     * 但未必认得 R33 —— 两个都给，比让他去查一次库快。
     */
    private String ruleName;

    /**
     * 规则说明（可空）：写给人看的判定口径与法条摘录
     *
     * <p>⚠️ 种子脚本里这一列存了大量说明文字（含「处置 N」这类评审批注），
     * 是评审时唯一能读懂一条规则为什么这么判的地方。
     * 🔴 界面上要原样显示纯文本，别当 markdown 渲染
     * （前端有 {@code renderedMarkdownBan} 守卫拦这类事）。
     */
    private String description;

    /**
     * 法域，§4.7 六个枚举值之一，{@code NOT NULL}。取值走 {@link #lawDomain()}
     */
    private String lawDomain;

    /**
     * 准则条款依据（可空），裸 varchar 指向 {@code qlzg_standard_clause}
     *
     * <p>🔴 「找不到依据的规则应该删掉」（§4 章首，I19 的 G-04）按
     * {@link QlzgLawDomainEnum#requiresExternalClause()} 跳过 {@code ORG_INTERNAL} ——
     * R04 的依据是「机构编号制度」，那是方案内部指针，在条款表里永远查不到，
     * 不跳过它 R04 会在 I19 上线当天被判成孤儿。
     *
     * <p>⚠️ 它<b>可以存多值</b>（R14 同时依据第 3 条和第 28 条）。
     * 反查只能 {@code LIKE}，索引 {@code idx_clause_ref} 因此是半失效的；
     * 脚本 07 记明的正确修法是加一张 {@code qlzg_review_rule_clause} 关联表，
     * <b>不是</b>把它拆成单值（拆了会丢掉 R14 与 R13 的区别所在）。
     */
    private String clauseRef;

    /**
     * 严重度 BLOCK / WARN / INFO，{@code NOT NULL}。取值走 {@link #severity()}
     *
     * <p>🔴 它是<b>定义</b>；{@code qlzg_review_run.severity} 存的是那一次运行的<b>快照</b>。
     * 两者必须分开 —— 规则后来改了严重度，历史命中记录仍要能自解释。
     */
    private String severity;

    /**
     * 可执行的判定表达式（aviator 5.3.3，本仓已管理）。见类注释第四条
     *
     * <p>⚠️ 可空：{@code expr IS NULL} 的行是「还没写表达式」的规则，
     * 断言对它们<b>跳过</b>而不是报错 —— 拦下一条空 expr 只会让人填一句假表达式绕过去，
     * 而「规则必须有 expr」是 I5 保存校验的事，不是扩展字段隔离的事。
     *
     * <p>🔴 I5 的求值器<b>必须</b>锁死 aviator 的特性集（{@code NewInstance} /
     * {@code StaticMethods} / {@code StaticField} / {@code Import} / {@code Use} /
     * {@code Module} / {@code Lambda} / {@code Fn} / {@code Assignment} / {@code InternalVars}）。
     * 理由是这一列是<b>机构可写的数据</b>：不锁就等于把「改一条规则」变成
     * 「在服务器上执行任意代码」。同理，本仓<b>绝不用 SpEL</b> 求它 ——
     * {@code SpringExpressionUtils.parseExpression} 会建带 {@code BeanFactoryResolver}
     * 的 {@code StandardEvaluationContext}，{@code T(java.lang.Runtime)...exec(...)} 直接可用。
     */
    private String expr;

    /**
     * 阈值参数，{@code json} 列，🔴 存原文 {@code String}（见类注释第二条）
     *
     * <p>🔴 求值时它的键<b>原样平铺</b>到 {@code p} 这个根下：
     * {@code {"maxDays":180}} → {@code expr} 里写 {@code p.maxDays}。
     *
     * <p>🔴 里面<b>只放机构可调的专业判断量</b>（容差 0.01、偏差 0.20、
     * 理由字数 50、成交日间隔 365、距离比 0.2、连乘积区间 0.6–1.6、案例数 3、停用词表）。
     * <b>法条写死的数字直接进 {@code expr}</b>：R13 的「≥ 2 名签名人」（法第 27 条）、
     * R26 的「四类依据 = 4」、R28 的「三段披露」。
     * 把 2 做成可配的后果是某个技术负责人把它改成 1，
     * 于是产出一批<b>违法</b>报告，全程 HTTP 200、无告警。
     * ⚠️ 例外：R46 的 0.90 是<b>监管红线</b>不是执业门槛，所以它进 {@code expr_params}，
     * 但配置页对 {@code REGULATION} 域必须加「低于法定值不允许保存」的校验。
     */
    private String exprParams;

    /**
     * 判定目标 FIELD / SECTION / REPORT / CALC，{@code NOT NULL DEFAULT 'REPORT'}。
     * 取值走 {@link #targetKind()}
     *
     * <p>🔴 它只决定命中之后「定位」往哪跳，不参与判定、不影响闸 C
     */
    private String targetKind;

    /**
     * 命中信息模板（可空），{@code ${x.y.z}} / {@code ${p.k}} 占位
     *
     * <p>🔴 解析用的是<b>与 {@code expr} 完全相同的那份 env</b>（脚本 07 处置 6）。
     * 解析不到的占位符<b>原样留着</b>，不要替换成空串：
     * 空串看着像文案写错了，原样留着才看得出「哪个变量没供上」——
     * 而「没供上」是一次 loader 缺陷，是必须被发现的那一类。
     */
    private String messageTemplate;

    /**
     * 修改建议模板（可空），占位符口径同 {@link #messageTemplate}
     */
    private String suggestionTemplate;

    /**
     * 是否启用，{@code tinyint}（🔴 不是 {@code bit}，所以是 {@code Integer} 不是 {@code Boolean}，
     * 与 {@code QlzgFieldDefDO#ruleVisible} 同一个口径）
     *
     * <p>🔴 断言<b>不看</b>这一列：停用的规则照样扫。
     * 停用只是「现在不跑」，重新启用是一个勾选框的距离，
     * 而放过它意味着「先停用、改 expr、再启用」这条路上没有任何一处会被拦。
     * 这一列被映射出来，只是为了让报错信息能如实说一句「它现在是停用的，但停用不是豁免」。
     *
     * <p>🔴 MVP 的口径是 <b>29 开 / 19 关</b>，分两批关的、又解开一条，理由各不相同：
     * <ul>
     *   <li><b>10 条</b>（R37–R46）由脚本 07 处置 5 关掉：它们的迭代（I17/I18/I20/I21/I22）
     *       在 MVP 之外，事实源那张表<b>还没建</b>。</li>
     *   <li><b>10 条</b>（R03、R13、R14、R18、R19、R24、R30、R31、R33、R35）由脚本 21 第 4 节关掉：
     *       表建了，但 expr 引用的<b>某几个事实算不出来</b>。判据是「expr 引用的事实
     *       <b>每一个</b>都真能算」才启用 ——「一半能算、另一半不能」也算不启用，
     *       因为填中性值的两个结局都更坏：填 0 让 R14 恒绿（法定评估的签名人资格从没被核过，
     *       而档案里写着「R14 未命中」），填 0 让 R13 恒红（上线当天每份报告都定不了稿）。</li>
     *   <li>其中 <b>R31</b> 已由脚本 27 随 I6-a 翻回来：{@code qlzg_provenance} 的 CASE 写入方
     *       （{@code QlzgCalculationServiceImpl#writeCaseMatches}）接上了，
     *       {@code cases.selectedUntraceableCount} 这个事实也真能算了 ——
     *       它的解封条件正是这一条，与 {@code origin_url} / {@code snapshot_file_id} 无关
     *       （判据<b>刻意不</b> join {@code qlzg_case} 去看那两个指针：手动录入案例的佐证材料
     *       是必填的，读活表会让 R31 恒为真）。剩下的 19 条 = 前一批 10 条 + 后一批 9 条。</li>
     * </ul>
     * 🔴 所以「停用」在这两批上不是同一件事：前一批等的是<b>建表</b>，后一批等的是<b>补事实源</b>。
     * R13 / R14 必须<b>同时</b>解封（只开 R14 等于把「没有签名人」判成合格），
     * 而它们等的是 I30 的签章模块，MVP 之内不会开。
     *
     * <p>⚠️ §11.9 表头写的「MVP 落地 32 条」是 V4 的算术，漏了 C 组的 6 条；
     * 脚本 07 处置 5 写的「38 开 / 10 关」是脚本 21 之前的口径；脚本 21 写的「28 开 / 20 关」
     * 又是脚本 27 之前的口径。三处都已过期，以库里为准，
     * 而「库里的生效值」被 {@code QlzgRuleEnablementGuardTest#effectiveEnablementMatchesTheTwoBatches} 钉着，
     * 「脚本 07 的原文」被 {@code QlzgSeedRulePinTest} 钉着 —— 两个数<b>都</b>要留，
     * 少了任一个，另一个方向上就会静默漂。翻一条 enabled 就必须同时改守卫里的那份清单，
     * 于是「顺手停用一条一直红的 BLOCK」这件事会在 diff 里留下痕迹。
     */
    private Integer enabled;

    /**
     * 执行顺序，{@code NOT NULL DEFAULT 0}，配合 {@code idx_enabled_sort} 供引擎按序取规则
     *
     * <p>⚠️ 它<b>不</b>表达规则之间的依赖（引擎一次求值一条，互不可见），
     * 只决定命中清单的呈现顺序 —— 而呈现顺序是有意义的：
     * 评估师看到的第一条应当是最该先修的那条。
     */
    private Integer sort;

    /**
     * 这一行是不是平台预置的
     *
     * <p>🔴 方法名刻意避开 accessor 形状（不叫 {@code isPlatformPreset()}），
     * 理由见类注释第一段末
     */
    public boolean platformPreset() {
        return TENANT_ID_PLATFORM.equals(getTenantId());
    }

    /**
     * 类型化取法域
     *
     * <p>🔴 判定与校验<b>一律</b>走这三个类型化方法，不要直接读 {@code String} 列
     */
    public QlzgLawDomainEnum lawDomain() {
        return QlzgLawDomainEnum.of(lawDomain);
    }

    /**
     * 类型化取严重度
     *
     * <p>🔴 走 {@link QlzgRuleSeverityEnum#ofStrict}：{@code severity} 是 {@code NOT NULL} 列，
     * 读到<b>空</b>或读到<b>一个错字</b>都只可能是数据被写坏了，两种形状要同一个答案
     * （{@code null}），交给调用方那条已经写好的响亮失败 ——
     * {@code QlzgRuleRunner} 判成 error 行 + 运行头 FAILED，
     * {@code QlzgReviewRuleServiceImpl#toRespVO} 把那一格留空让界面看得出这行坏了。
     *
     * <p>⚠️ 换成 {@code of(...)} 的后果是<b>实的</b>：它对错字回落 BLOCK，
     * 于是一个写坏的 {@code severity} 变成一道凭空多出来的拦人闸，
     * 这个机构的每一份报告都定不了稿，而报错指着复核规则、不指着那一列
     */
    public QlzgRuleSeverityEnum severity() {
        return QlzgRuleSeverityEnum.ofStrict(severity);
    }

    /**
     * 类型化取判定目标
     */
    public QlzgRuleTargetKindEnum targetKind() {
        return QlzgRuleTargetKindEnum.of(targetKind);
    }

    /**
     * 这一条现在跑不跑
     *
     * <p>🔴 {@code enabled} 可空时按<b>不跑</b>处理：一列没填的规则
     * 宁可不出现在命中清单里，也不要因为 {@code null != 0} 就跑起来 ——
     * 后者会让「新灌的规则忘了填 enabled」变成「上线当天多出一批谁也解释不了的 BLOCK」。
     */
    public boolean runsNow() {
        return enabled != null && enabled != 0;
    }

}
