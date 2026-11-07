package cn.enlev.ainb.module.qlzg.engine.valuation;

import java.util.List;
import java.util.Set;

/**
 * 一个评估方法（§8.5 的 24 个之一，MVP 实现 4 个）
 *
 * <h3>🔴 前四个方法是 §11.4.1 原文照抄，后四个是本仓加的，加的理由各写在方法上</h3>
 * §11.4.1 的形状是：
 * <pre>{@code
 * String methodCode();
 * CalcResult calculate(CalcContext ctx);
 * List<String> requiredOperators();
 * boolean supports(String categoryCode);
 * }</pre>
 *
 * <h3>🔴 实现类<b>必须</b>是无状态的 Spring 单例</h3>
 * 「实现了没有」这件事的<b>唯一</b>权威是 Bean 注册表 ——
 * {@code QlzgValuationMethodEnum} 的类注释明写它<b>刻意不带</b> {@code implemented} 标记，
 * 因为那会是实现类的第二份清单，两份清单会朝两个方向各自漂移。
 * 所以 {@code QlzgCalcEngineServiceImpl} 按 {@link #methodCode()} 建一张
 * {@code Map<String, ValuationMethod>}，查不到落 {@code CALCULATION_METHOD_NOT_IMPLEMENTED}。
 * 🔴 建表时若发现两个实现类报同一个 {@code methodCode()}，<b>必须</b>启动失败
 * （落 {@code CALCULATION_METHOD_DUPLICATE}），而不是「取后注册的那个」：
 * 后者的结果取决于 Bean 的注册顺序，而那个顺序在不同机器上可能不同 ——
 * 于是同一份输入在两台机器上跑出两个结果，正是 D5 要消灭的东西。
 *
 * @author 走进新时代
 */
public interface ValuationMethod {

    /**
     * 方法码，取值为 {@code QlzgValuationMethodEnum} 的 24 个 code 之一
     */
    String methodCode();

    /**
     * 算一次
     *
     * <p>🔴 入参统一是 {@link CalcContext}（§2.4 决策 #1）。
     * 🔴 本方法<b>不许</b>读库、<b>不许</b>读时钟、<b>不许</b>读随机数
     * （§11.4.2 第 3 条）。要读的东西装配阶段都已经放进 ctx 了；
     * 缺什么就抛 {@code CALCULATION_INPUT_REQUIRED}，<b>不要</b>自己去查。
     * 「自己去查」看着更健壮，实际是把「同输入同输出」这条断言
     * 变成了「同输入 + 同数据库状态 + 同时刻同输出」，
     * 而 D5 的测试没法构造后面两个条件。
     *
     * @param ctx 全部输入
     * @return 全部输出，见 {@link CalcResult}
     */
    CalcResult calculate(CalcContext ctx);

    /**
     * 声明用到哪些算子，供装配期校验
     *
     * <p>🔴 取值为 {@code QlzgOperatorEnum} 的 6 个 code 之一。
     * 装配期据此确认「这个方法声明的算子都存在且都支持本品类」，
     * 而不是等运行到那一行才 NPE。
     *
     * <p>🔴 返回 {@code List} 而不是 {@code Set}：顺序有语义
     * （它就是算子在算式里被调用的先后），而 {@code Set.of} 的遍历顺序
     * 在不同 JVM 上是<b>随机</b>的（{@code ImmutableCollections} 用一个 per-JVM 的 SALT）。
     * 装配期的错误提示会把声明的算子列出来，用 {@code Set} 的话
     * 同一份代码在两台机器上给出两句不同顺序的提示。
     */
    List<String> requiredOperators();

    /**
     * 品类适配
     *
     * <p>🔴 与「本品类<b>允不允许</b>用这个方法」（{@code QlzgMethodCodes#isAllowed}）
     * 是<b>两个不同的问题</b>，两句错误提示也不同：
     * <ol>
     *   <li>品类不允许 → {@code CALCULATION_METHOD_NOT_ALLOWED}：
     *       特殊用途资产不给比较法，这是<b>执业规则</b>；</li>
     *   <li>品类允许但没有实现支持它 → {@code CALCULATION_METHOD_NOT_IMPLEMENTED}：
     *       例如一个 {@code subject_type=DEVICE} 的品类在 {@code method_codes.allowed}
     *       里写了 {@code MARKET_COMPARISON}，而 I3 只有房地产的实现 ——
     *       这是<b>版本</b>问题，等 I18。</li>
     * </ol>
     * 合成一句「方法不可用」的话，评估师不知道该找谁、也不知道要不要等。
     */
    boolean supports(String categoryCode);

    /**
     * 🔴 本方法<b>必须有值</b>的参数键（{@code scope=PARAM}）
     *
     * <p>这一栏是 HITL 第①闸的判定输入：{@code QlzgParamSnapshotService#freeze}
     * 的 {@code requiredKeys} 由<b>调用方</b>声明，而调用方就是这里。
     * 那个接口的注释把理由写死了：品类的 {@code param_schema} 里那 12 个键
     * 在住宅品类下全是 {@code required=false}，因为它们各自只服务于某一种方法 ——
     * 拿 schema 的 {@code required} 当方法级必需清单的话，那一闸<b>恒不拦</b>，
     * 而一个恒绿的检查比没有检查更坏。
     *
     * <p>🔴 返回 {@code List} 而不是 {@code Set}，理由与 {@link #requiredOperators()} 相同：
     * 缺失清单要拼进 {@code CALCULATION_INPUT_REQUIRED} 的提示文本，
     * 而顺序不确定的话同一份缺失在两次跑里给出两句不同的提示 ——
     * 而 I3-b 已经为这件事写过测试（{@code QlzgParamSnapshotServiceImplTest} 里
     * 「缺失清单按字母序报」那个用例）。
     */
    List<String> requiredParamKeys();

    /**
     * 🔴 本方法<b>必须有值</b>的标的属性键（{@code scope=SUBJECT_ATTR}）
     *
     * <p>与 {@link #requiredParamKeys()} 分开返回，因为<b>补的地方不一样</b>：
     * 参数在参数确认页补，属性在标的属性页补。
     * {@code CalcContext#missingInputs} 会把两份合成一句提示，
     * 但前端按 {@code param_schema} 的 {@code scope} 分别渲染跳转。
     *
     * <p>🔴 返回 {@code Set} 而不是 {@code List}：属性键之间<b>没有</b>顺序语义
     * （它们各自独立地被读一次），而 {@code missingInputs} 会按入参顺序报，
     * 所以调用方要用一个<b>有序</b>的 Set（{@code LinkedHashSet}）或先排序。
     * 本接口的四个实现一律返回 {@code LinkedHashSet} 装配的不可变列表。
     */
    Set<String> requiredSubjectAttrs();

    /**
     * 🔴 本方法是否需要<b>已终选</b>的可比案例
     *
     * <p>只有比较法族返回 {@code true}。装配期据此决定两件事：
     * <ol>
     *   <li>要不要调 {@code ComparableSelector}（不需要的话就不召回，
     *       省掉一次六层 SQL）；</li>
     *   <li>{@code caseSet} 为空时落 {@code CALCULATION_CASE_REQUIRED} 还是照常往下算。
     *       🔴 这一条是 R48 的前提：「选了比较法但 {@code count(selected=1) < 3}」
     *       要能被判定，首先得<b>拦住</b>「选了比较法但一条都没终选」——
     *       后者连 {@code qlzg_case_match} 的行都没有，R48 数出来是 0，
     *       而 0 &lt; 3 会触发 BLOCK，看起来是对的；
     *       但真正的问题是那次测算<b>压根不该跑</b>，
     *       跑出来的 {@code result_value} 是一个没有任何案例支撑的数，
     *       而它会被 I3-d 的综合环节当成一个有效值参与平均。</li>
     * </ol>
     */
    default boolean requiresCaseSet() {
        return false;
    }

}
