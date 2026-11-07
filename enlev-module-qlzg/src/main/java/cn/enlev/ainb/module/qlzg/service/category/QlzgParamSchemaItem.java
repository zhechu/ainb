package cn.enlev.ainb.module.qlzg.service.category;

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
