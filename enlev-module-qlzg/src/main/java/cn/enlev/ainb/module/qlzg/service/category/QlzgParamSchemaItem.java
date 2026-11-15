package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.module.qlzg.enums.QlzgFactorGroupEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * {@code qlzg_category.param_schema} 数组里的一项
 *
 * <h3>为什么要这个类，而不是让消费方直接读 {@code Map<String, Object>}</h3>
 * {@code param_schema} 有四个消费方（I1 的属性校验与投影、I3 的参数查表、
 * I4 的报告字段渲染、I5 的规则事实装载），每个都要从裸 Map 里取
 * {@code "required"} / {@code "indexed"} / {@code "scale"}。
 * 裸 Map 的取值不报错：写错键名（{@code "requird"}）得到 null，
 * 而 {@code Boolean.TRUE.equals(null)} 是 false —— 于是「必填」静默变成「选填」，
 * 用户能存下一个没有建筑面积的标的，而报错要等到 I5 的 R01 跑出来才知道。
 * 收在一个类里，键名只写一次，四个消费方共享同一份解析结果。
 *
 * <h3>🔴 snake_case 的键一律用 {@code @JsonAlias}，不用 {@code @JsonProperty}</h3>
 * 本仓<b>没有</b>配 Jackson 的全局 {@code PropertyNamingStrategy}，而库里存的是
 * snake_case（{@code default_strategy} / {@code field_kind} / {@code clause_ref}）。
 * 不标的话这些键永远是 null，且不报错。
 *
 * <p>🔴 选 {@code @JsonAlias} 而不是 {@code @JsonProperty} 的理由：本类<b>同时</b>是
 * 数据库 JSON 的解析目标和 REST 响应体的一部分（{@code QlzgCategoryRespVO.paramSchema}）。
 * {@code @JsonProperty("default_strategy")} 会让响应体也吐出 snake_case，
 * 与本仓其余接口一律 camelCase 的口径不一致，前端要为一个字段单独记一条例外；
 * {@code @JsonAlias} 只在反序列化时生效 —— 读库认 {@code default_strategy}，
 * 出参仍是 {@code defaultStrategy}。
 *
 * @author 走进新时代
 */
@Data
public class QlzgParamSchemaItem {

    /** 属性 / 参数 / 字段的键名，如 {@code building_area} */
    private String key;

    /** 界面显示名，如「建筑面积」 */
    private String label;

    /** 值类型，见 {@link QlzgParamTypeEnum} */
    private String type;

    /** 单位，如 ㎡ / % / 元/㎡。可空 */
    private String unit;

    /** 🔴 归属，见 {@link QlzgParamScopeEnum}。消费方按它分派，不要靠 key 名前缀猜 */
    private String scope;

    /** 是否必填。🔴 用 {@code Boolean} 不用 {@code boolean}：缺键与显式 false 要能区分 */
    private Boolean required;

    /**
     * 🔴 这一项<b>要不要上纸</b>：{@code false} 表示它不产生报告里的必填位
     *
     * <p>{@code scope=SUBJECT_ATTR} 里有一小撮是<b>机器读的内部键</b>，取值分别是
     * {@code city_code}=「510100」、{@code district_code}=「510104」、
     * {@code area_type}=「BUILDING」。它们<b>必须</b>照旧必填、照旧校验、照旧进投影 ——
     * 案例召回第 1 层的 SQL 硬过滤读 {@code city_code}，参数查表的辖区阶梯读
     * {@code district_code}（{@code QlzgParamLookup#regionLadder} 要求<b>恰好 6 位</b>，
     * 写「锦江区」就退化成只查全国），比较法算式的面积口径读 {@code area_type}。
     * 而把它们印进正文就是「城市：510100」这样一行<b>只有机器读得懂</b>的字，
     * 且 S03 在结果报告的子集里 —— 委托方拿到手的就是这一行。
     * 参照件（{@code 技术报告.doc} / {@code 结果报告.doc}）里<b>没有</b>这样的独立行：
     * 城市与区县只出现在「坐落」那串地址与散文里。
     *
     * <p>🔴 三条被否决的替代修法，都<b>不要</b>再试：
     * <ol>
     *   <li>把 {@link #required} 改成 {@code false} —— 脚本 35 的纪律 5 明令禁止：
     *       {@link #mustBePresent()} 会跟着松掉，表现是「标的没填辖区码也能存」，
     *       然后召回静默返回 0 条、参数确认页查不到参数。而 {@code city_code} 缺值
     *       只有<b>软</b>检测（{@code missingFacts} 数的是 {@code district_code}），
     *       召回池会静默跨城市放大。</li>
     *   <li>让 {@code requiredFieldsFor} 跳过<b>全部</b> {@code SUBJECT_ATTR} ——
     *       那是按 scope 放宽，会一并放走 {@code building_area}：机构自建模板可以
     *       整个不装建筑面积而照样发布，纸上不出现 {@code 【缺值】}，R55 也就无从拦起。</li>
     *   <li>改 {@code label}（如「城市代码」）—— 报告里本来就不该有这一行，
     *       换个说法仍然是内部编号。</li>
     * </ol>
     * 本字段是<b>逐项</b>的显式声明，所以放宽的面恰好等于声明的那几项。
     *
     * <p>🔴 判据落在「<b>不产生必填位</b>」上，<b>不是</b>「禁止出现」：
     * 某一节的 {@code field_keys} 若<b>显式</b>声明了本项，{@code writeSection} 照印 ——
     * 那是设计者的明确意图（机构自建模板可以把面积口径写进自己的表格），
     * 平台不该拿一个品类级标记去否决它。本项管住的是<b>没人声明时</b>的两条自动路径：
     * 闸 B 的反向检查（{@code MISSING_REQUIRED_FIELD}）与工厂的补位节 S99
     * （{@code writeFallbackSection} 收的正是 {@code requiredFieldsFor} 的差集）。
     * 少了这一条，三个内部键会被 S99 捞回去，纸上多出一章「其他必要信息」，
     * 内容还是那三行编号 —— 也就是脚本 35 纪律 5 当初要消灭的形状<b>原样回来</b>。
     *
     * <p>🔴 缺键 = <b>上纸</b>（{@code null} 与 {@code true} 同义），方向刻意取安全的那一侧：
     * 忘了标的后果是<b>纸上多印一行</b>（读者一眼看得见），
     * 而不是<b>静默少一段正文</b>（那才是本仓的形状）。也因此存量 42 项一个都不用回填。
     *
     * <p>🔴 两个消费方<b>必须一起读</b>本字段（{@code QlzgTemplateGateB#requiredFieldsFor}
     * 是它们唯一的判据来源，所以结构上不会漂）：只让闸 B 跳过，S99 会把它们捞回去；
     * 只让工厂跳过，闸 B 会报「模板缺 3 个字段」，平台模板永远发布不出去。
     */
    @JsonAlias("report_visible")
    private Boolean reportVisible;

    /**
     * 是否进 {@code qlzg_subject_index} 投影
     *
     * <p>🔴 只对 {@code scope=SUBJECT_ATTR} 有意义。对另两个 scope 而言这个标记
     * 没有对应行为，见到 {@code true} 应当忽略而不是报错 —— 报错会让一个无害的
     * 冗余键变成整个品类不可用。
     */
    private Boolean indexed;

    /**
     * 小数位。🔴 只 {@code DECIMAL} 用
     *
     * <p>它是 D5「同输入两次跑结果 bit 级一致」的前提（§10.5 纪律 1）。
     * 🔴 上限 8：{@code qlzg_subject_index.attr_value_num} 是 {@code decimal(24,8)}，
     * 声明成 10 的话写进投影时 MySQL 会静默四舍五入到 8 位，
     * 于是 {@code attrs} 与投影<b>不是同一个数</b> —— 而规则只读投影。
     */
    private Integer scale;

    /** 舍入模式，默认 {@code HALF_UP}。🔴 只 {@code DECIMAL} 用 */
    private String rounding;

    /** 取值范围。可空 */
    private Range range;

    /** 枚举可选值。🔴 只 {@code ENUM} 用 */
    private List<String> options;

    /**
     * 默认值来源：{@code PROMPT_USER} / {@code FROM_MATERIAL} / {@code FROM_PARAM_LIB}
     * / {@code FROM_SURVEY} / {@code BASE_DATE_PLUS_ONE_YEAR}
     *
     * <p>🔴 它同时是<b>溯源类型</b>的依据（§11.21.1 的 {@code DEFAULT} 档：
     * 「默认值来源：品类 Schema」）。I1 只解析不消费，I3 / I4 用。
     */
    @JsonAlias("default_strategy")
    private String defaultStrategy;

    /**
     * 🔴 报告字段的「数值 / 文本」分档，如 {@code AMOUNT} / {@code DATE} / {@code TEXT}
     *
     * <p>只对 {@code scope=REPORT_FIELD} 有意义。闸 A（{@code GATE_A_NUMERIC_LEAK}）
     * 判「AI 生成的内容不得直接写进数值类字段」，判的就是这一列。
     * I1 只解析不消费，I4 用。
     */
    @JsonAlias("field_kind")
    private String fieldKind;

    /** 依据条款，如「中评协〔2018〕35号 第十四条(十二)」。可空，I4 / I5 用 */
    @JsonAlias("clause_ref")
    private String clauseRef;

    /** 该字段绑定的规则码，如 {@code ["R29"]}。可空，I5 用 */
    @JsonAlias("bound_rules")
    private List<String> boundRules;

    /**
     * 🔴 因素表的<b>分组小标题</b>那一层，取值见 {@link QlzgFactorGroupEnum}，
     * 只对 {@code scope=SUBJECT_ATTR} 且声明了本键的项有意义
     *
     * <p>住宅品类的 53 项分布是 1 / 2 / 10 / 6+4+3+2 / 5 / 20 ——
     * 🔴 只有区位与实物两个类别在纸上分了组（区位四组、实物两组），
     * 另三个类别的因素项直接挂在类别下面，它们各自只有一个分组，
     * 渲染时<b>不出</b>小标题行（判据见那个枚举的类注释）。
     *
     * <p>🔴 它与 {@link #chainParamKey} <b>不是一回事，也不是冗余</b>，
     * 而这一点是整个因素模型最容易配错的地方：
     * 分组有<b>九个</b>，修正链只有<b>五步</b> ——
     * {@code LAND} 与 {@code BUILDING} 两个分组<b>都</b>归到 {@code adj_physical} 这一步，
     * 区位的四个分组<b>都</b>归到 {@code adj_location}。
     * 若把两个字段都写成五个取值，「土地 5 项 + 建筑物 20 项」就会各自算出一个类别合计，
     * 于是实物修正被施加<b>两次</b>（两个 ChainStep 各带一个系数），
     * 而连乘积仍在 R34 的 {@code [0.6, 1.6]} 之内 —— <b>不报错</b>，只是评估值偏低约 4%。
     *
     * <p>它的用途是<b>渲染</b>：报告的「可比因素比较及修正表」按分组出小标题行，
     * 而类别合计行按 {@link #chainParamKey} 出。两者层数不同，所以两个字段都得有。
     */
    @JsonAlias("factor_group")
    private String factorGroup;

    /**
     * <b>整张因素表上</b>的显示次序，全品类从 1 连续编号（住宅品类是 1..53）
     *
     * <p>🔴 与 {@code qlzg_report_section.sort} 那条纪律同源：
     * 刻意<b>不</b>靠「JSON 数组里的声明顺序」表达次序 ——
     * MySQL 的 {@code json} 列会重排<b>对象</b>的键，数组顺序虽然保得住，
     * 但「往 15 项中间插一项」在只靠数组序的表达下要重写整个数组，
     * 而重写的 diff 里看不出到底是插了一项还是全表重排了。
     *
     * <p>🔴 它是<b>全表序</b>，不是「分组内序」也不是「类别内序」，理由是参照件里
     * <b>显示顺序与修正链顺序不是同一个顺序</b>：
     * 纸上从上往下是 交易情况 → 市场状况 → <b>权益状况</b> → <b>区位状况</b> → <b>实物状况</b>，
     * 而 {@link #chainParamKey} 那五步是 交易 → 市场 → <b>区位</b> → <b>实物</b> → <b>权益</b>
     * （{@code MarketComparisonMethod.CHAIN} 的硬编码顺序）。
     * 若把本字段定义成「组内从 1 起」，渲染方还得再有一个「组的顺序」才能排出全表 ——
     * 而那个顺序<b>没有字段能表达</b>，只能回落到数组序，也就正好掉回上面那条禁令。
     * 全表序只有一个数就能定完：按本字段升序走，遇到 {@link #factorGroup} 变了就出一行小标题，
     * 遇到 {@link #chainParamKey} 变了就出一行类别合计。
     *
     * <p>⚠️ 它是可空 {@code Integer}：非因素项没有这个概念。
     * 🔴 而<b>因素项缺它就是品类定义错</b>，{@code QlzgCategoryServiceImpl#parseParamSchema}
     * 当场抛 {@code CATEGORY_SCHEMA_INVALID}。理由是本字段唯一的用途就是渲染次序，
     * 而聚合器<b>不看它</b>（聚合按 {@link #chainParamKey} 归组、按 {@link #factorItem()} 收项）：
     * 于是「渲染方跳过没有序号的项、聚合方照收」会让纸上印 52 行、
     * 而类别合计是按 53 项算出来的 —— 纸与算式分叉，全程无异常。
     *
     * <p>🔴 消费方也<b>不要</b>把 {@code null} 兜成 0：
     * 兜成 0 会让一个漏配的项排在所有已配项之前，看起来像「第一项」，
     * 而它其实是个配错了的项。
     */
    @JsonAlias("factor_sort")
    private Integer factorSort;

    /**
     * 🔴 这一项归属<b>五步修正链</b>的哪一步，取值是 {@code adj_*} 参数键
     *
     * <p>五个取值：{@code adj_transaction} / {@code adj_market_time} / {@code adj_location}
     * / {@code adj_physical} / {@code adj_equity}，
     * 与 {@code MarketComparisonMethod.CHAIN} 那份<b>硬编码顺序</b>一一对应。
     *
     * <p>它是聚合器的分组键：同一 {@code chainParamKey} 下的全部因素项，
     * 先按「各项系数之和 − (项数 − 1) × 100」求出类别合计 {@code C_k}，
     * 再取 {@code 100 ÷ C_k} 作为这一步对该案例的修正系数。
     *
     * <p>🔴 <b>刻意不让算式去读它来决定施加顺序</b>：
     * {@code MarketComparisonMethod} 的类注释写明五步顺序硬编码在方法里，
     * 理由是「让算式读 {@code chain_step} 的话，机构改一次品类配置就能改一次算式，
     * 而 {@code engine_version} 不会跟着升」。本字段只用于<b>归组</b>，不用于排序 ——
     * 排序仍然由 {@code CHAIN} 那份常量决定。
     * 于是机构能改的是「哪些因素算进实物修正」，改不了「实物修正排第几步」。
     */
    @JsonAlias("chain_param_key")
    private String chainParamKey;

    /**
     * 挂<b>版本化参考表</b>的钩子，如 {@code ref_floor_price_diff_city}（楼层价差表）
     *
     * <p>MVP <b>一律留空</b>。参考表本身存 {@code qlzg_param.value_json}
     * （{@code scope=PARAM}、{@code source_type=ORG_INTERNAL}），
     * 而 {@code qlzg_org_reference_table} 那张版本化的配置表是 I5 的活。
     *
     * <p>🔴 留着这个键而不是等有表了再加，是因为它已经出现在
     * {@code qlzg_case_adjustment.ref_table_code} 那一列上：
     * 因素明细行要能说出「这个 102 是照着哪张表定的」，
     * 否则评估师填的每一个系数都只有 {@code judgement_note} 一句话作依据，
     * 而 R36 判的正是「有没有依据」。
     */
    @JsonAlias("ref_table_code")
    private String refTableCode;

    /**
     * 🔴 本项是不是一个<b>可填的因素项</b>
     *
     * <p>判据是 {@link #factorGroup} 非空，<b>不是</b> key 名前缀，
     * 也<b>不是</b> {@link #chainParamKey} 非空 —— 与 {@link #scope} 的注释同一条纪律：
     * 「消费方按它分派，不要靠 key 名前缀猜」。
     *
     * <p>🔴 而 {@code parseParamSchema} 保证了<b>这两个判据对合法数据是等价的</b>：
     * 声明了 {@code factor_group} 的项必须同时声明 {@code chain_param_key} 与
     * {@code factor_sort}，否则整个品类解析失败。少了这道闸的话，
     * 「有分组、没有链步」是一种<b>完全合法</b>的品类定义，
     * 而它的后果是 {@code QlzgParamSnapshotServiceImpl#buildFactorPlan} 把它归到
     * {@code null} 键下、打一条 WARN 就跳过 —— 评估师在录入页填的那一格
     * 系数<b>不进任何类别合计</b>，纸上的因素表却有它。
     *
     * <p>两个消费方，各自的失效方向都是<b>静默</b>的：
     * <ol>
     *   <li>{@code QlzgTemplateGateB.requiredFieldsFor} 必须跳过本方法为 {@code true} 的项。
     *       不跳过的话 53 个因素项会各产生一个必填占位符，
     *       而它们<b>刻意不作为占位符出现</b>（只通过 {@code factor_compare_table} 整体渲染）
     *       → 闸 B 的反向检查报「模板缺 53 个字段」，平台模板永远发布不出去。</li>
     *   <li>聚合器必须<b>只</b>收本方法为 {@code true} 的项。
     *       多收一个非因素项（比如 {@code building_area}）就会让类别合计的项数 +1，
     *       而算式里的 {@code (项数 − 1) × 100} 跟着变 —— 合计偏 100，
     *       修正系数偏约 1%，报告照出、无异常。</li>
     * </ol>
     *
     * <p>🔴 方法名刻意<b>不是</b> {@code isFactor()}：见上面那段 Jackson 属性摘除事故。
     */
    public boolean factorItem() {
        return factorGroup != null && !factorGroup.isBlank();
    }

    /**
     * 🔴 便利方法一律<b>不能</b>叫 {@code isXxx()} / {@code getXxx()}，这里踩过一次
     *
     * <p>本类<b>同时</b>是数据库 JSON 的解析目标和 REST 响应体的一部分
     * （{@code QlzgCategoryRespVO.paramSchema}）。原先这两个方法叫 {@code isRequired()} /
     * {@code isIndexed()}，Jackson 把它们也当成 {@code required} / {@code indexed}
     * 属性的 getter，与 Lombok 为 {@code Boolean} 字段生成的 {@code getRequired()} /
     * {@code getIndexed()} 撞在同一个属性名上，于是给它们挂了 {@code @JsonIgnore}。
     *
     * <p>启动不报错了，但换来一个<b>更坏</b>的结果：Jackson 收集属性的规则是
     * 「一个属性只要有任何访问器被 {@code @JsonIgnore} 标记、且没有任何访问器被
     * {@code @JsonProperty} 显式包含，就把<b>整条属性</b>摘掉」
     * （{@code POJOPropertiesCollector#_removeUnwantedProperties}）。摘掉是<b>双向</b>的：
     * <ul>
     *   <li>出参里再也没有 {@code required} / {@code indexed} —— 前端标不出必填星号，
     *       也拿不到「进投影」这个信号（255 字上限与 8 位小数兜底都不生效）；</li>
     *   <li>🔴 读库时这两个键<b>也不认</b>。库里住宅抵押品类 36 项中 16 项写着
     *       {@code "required": true}、16 项写着 {@code "indexed": true}，
     *       解析完全是 null。于是 {@code QlzgSubjectAttrsProcessor#normalize}
     *       的必填校验一次都没触发过（能存下没有建筑面积的标的，报错要等 I5 的 R01），
     *       {@code project} 一行都没往 {@code qlzg_subject_index} 写过
     *       （而规则引擎只读投影），{@code QlzgCategoryServiceImpl} 对 indexed 项的
     *       合法性校验也整块空转。</li>
     * </ul>
     * 全程<b>没有一行日志</b>，因为「少解析了一个键」在 Jackson 看来不是错误。
     *
     * <p>🔴 所以修法是<b>把方法名挪出访问器形状</b>，而不是加注解去压冲突：
     * 加 {@code @JsonProperty} 也能修好（字段变成「显式包含」，
     * {@code @JsonIgnore} 就只摘那一个访问器），但那个注解<b>看起来是冗余的</b>
     * —— 字段名本来就叫 {@code required} —— 下一个人清理冗余注解时 bug 会原样回来，
     * 而且回来时依旧静默。改名之后压根没有冲突可压，也就没有能忘的东西。
     * 与本类既有的 {@link #scopeEnum()} / {@link #typeEnum()} 是同一个口径。
     *
     * <p>⚠️ 别为了避开它把字段改名成 {@code requiredFlag}：库里存的就是 {@code required}，
     * 改名要在两处各写一个 {@code @JsonProperty}，而漏掉读的那一侧的表现是
     * 「所有属性都变成选填」—— 不报错，只是校验少了一半。
     *
     * <p>护栏见 {@code QlzgParamSchemaItemTest}：它从 JSON 字符串进来（不是 setter，
     * setter 绕过整个属性发现机制，这正是当初单测全绿而线上是坏的原因），
     * 并用反射断言「<b>每个属性只准有一个零参访问器</b>」—— 钉的是因，不是果：
     * 再加一个 {@code isXxx()} 时编译、启动与其余全部单测都是绿的，只有这条会红。
     */
    public boolean mustBePresent() {
        return Boolean.TRUE.equals(required);
    }

    public boolean projectsIntoIndex() {
        return Boolean.TRUE.equals(indexed);
    }

    /**
     * 🔴 这一项是不是<b>不上纸</b>的内部键，判据见 {@link #reportVisible}
     *
     * <p>方向刻意与另两个便利方法<b>相反</b>：那两个是「显式 {@code true} 才算」，
     * 本方法是「显式 {@code false} 才算」。于是缺键落在<b>上纸</b>那一侧 ——
     * 忘了标的后果是纸上多一行（看得见），不是正文静默少一段（本仓的形状）。
     *
     * <p>🔴 方法名刻意<b>不是</b> {@code isReportVisible()} / {@code getReportVisible()}：
     * 见上面那段 Jackson 属性摘除事故，护栏是 {@code QlzgParamSchemaItemTest}
     * 的「每个属性只准有一个零参访问器」。
     */
    public boolean hiddenFromReport() {
        return Boolean.FALSE.equals(reportVisible);
    }

    /**
     * 🔴 {@code unit = "%"} 意味着<b>库里存的是小数，界面上显示的是百分数</b>
     *
     * <p>这是脚本 06 的既有约定，四个 {@code %} 单位项全都如此，无一例外：
     * {@code usable_area_ratio} 得房率 {@code [0.3, 1.0]}、
     * {@code capitalization_rate} 资本化率 {@code [0.01, 0.30]}、
     * {@code vacancy_rate} 空置率 {@code [0, 1]}、
     * {@code operating_expense_ratio} 运营费用率 {@code [0, 1]}。
     * 也就是说 {@code 0.075} 表示 7.5%，而 {@code range} 描述的<b>就是存进去的那个数</b>。
     *
     * <p>🔴 由此推出两条，两边都要照做，否则会得到一个用户看得见但没人能解释的错：
     * <ol>
     *   <li><b>展示侧</b>（I1-f 的属性表单、I4 的报告字段渲染）要 {@code × 100} 再拼 {@code %}。
     *       不做的话，一个 7.5% 的资本化率在界面上显示成「0.075 %」——
     *       数值是对的、单位是错的，而这类错<b>不会报错</b>，
     *       只会在评估师照着界面把 7.5 抄进报告时被同事发现。</li>
     *   <li><b>录入与校验侧</b>一律用<b>小数</b>：接口收 0.075，
     *       {@code range} 比的也是 0.075。刻意<b>不</b>在服务层做 {@code ÷ 100} 的自动换算 ——
     *       那样 {@code range} 的语义（「schema 里写的数」）就与存进去的数不再一致，
     *       而读 schema 的人看不出这一层换算。</li>
     * </ol>
     *
     * <p>⚠️ 所以用户按界面提示填了 {@code 7.5} 时会被判超出 {@code [0.01, 0.30]}。
     * 这不是校验太严，是前端没做换算。报错文案要把这件事说清楚，
     * 见 {@code QlzgSubjectAttrsProcessor} 的区间校验分支。
     */
    public boolean storesFraction() {
        return "%".equals(unit);
    }

    public QlzgParamScopeEnum scopeEnum() {
        return QlzgParamScopeEnum.of(scope);
    }

    public QlzgParamTypeEnum typeEnum() {
        return QlzgParamTypeEnum.of(type);
    }

    /**
     * 分组的枚举形态，认不出来返回 {@code null}
     *
     * <p>🔴 与 {@link #scopeEnum()} / {@link #typeEnum()} 同一条纪律：
     * 走不到 {@code null} —— {@code parseParamSchema} 已经在解析时拦下不认识的码，
     * 留着这个返回值只是为了不在 {@code switch} 上吃 NPE。
     *
     * <p>渲染方要的是 {@link QlzgFactorGroupEnum#getLabel()}（纸上印「位置状况」而不是
     * {@code LOCATION_POSITION}）。🔴 认不出来时<b>不要</b>退化成印 code 本身 ——
     * 那会把一个内部标识印进要归档 30 年的法定报告里，而它不报错。
     */
    public QlzgFactorGroupEnum factorGroupEnum() {
        return QlzgFactorGroupEnum.of(factorGroup);
    }

    /**
     * 取值范围
     *
     * <p>🔴 用 {@code BigDecimal} 不用 {@code Double}：脚本 06 里既有
     * {@code {min:1, max:100000}}（整数）也有 {@code {min:0.3, max:1.0}}（小数），
     * 而 {@code usable_area_ratio} 的边界 0.3 在 double 下是 0.29999999999999998889776975374843，
     * 用户填 0.3 会被判成「小于下限」。这类 bug 的表现是「填了个明明在范围内的值却说不合法」，
     * 而且换个品类、换个边界值就不复现。
     */
    @Data
    public static class Range {

        private BigDecimal min;

        private BigDecimal max;

    }

}
