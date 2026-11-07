package cn.enlev.ainb.module.qlzg.engine.operator;

/**
 * 六算子的公共父接口（§8.3、§2.4 预留决策 #1）
 *
 * <h3>🔴 父接口只有两个身份方法，这是刻意的</h3>
 * 六个算子的<b>输入输出形状完全不同</b>（修正链吃一个基数与一串系数、
 * 折现率构造吃六个带依据的参数、现金流引擎吃五段结构化预测），
 * 硬抽一个 {@code Object compute(Object input)} 的公共方法，
 * 得到的不是抽象而是把类型检查推迟到运行期 ——
 * 而 §2.4 决策 #1 要解决的恰恰是「24 个方法各自造轮子」，不是「六个算子长一样」。
 *
 * <p>真正被复用的是这两件事：
 * <ol>
 *   <li>{@link #operatorCode()} —— 让 {@code ValuationMethod#requiredOperators()}
 *       能声明「我用哪几个算子」，装配期据此校验，而不是靠反射扫字段类型；</li>
 *   <li>{@link #supports(String)} —— 让同一个算子位可以有多个实现
 *       （{@code RealEstateComparableSelector} / {@code ListedCompanySelector}(I15)
 *       / {@code TransactionCaseSelector}(I16) / {@code MiningRightComparableSelector}(I22)
 *       都是 {@code ComparableSelector}），按品类挑一个。</li>
 * </ol>
 *
 * <h3>🔴 算子实现必须是<b>无状态</b>的纯函数</h3>
 * D5「同输入两次跑结果 bit 级一致」要求算子不读时钟、不读随机数、
 * 也<b>不读库</b>（{@code RealEstateComparableSelector} 是唯一一个读库的，
 * 而它读的召回结果本身已经是确定性的 —— 见 {@code QlzgCaseScorer} 的类注释）。
 * 「不读时钟」这条最容易破：算子里写一句 {@code LocalDate.now()} 当基准日，
 * 于是同一天不同时刻跑出不同结果，而单元测试在一天内跑两遍永远是绿的。
 * 🔴 基准日一律从 {@code CalcContext#getBaseDate()} 取，
 * 它的源头是 {@code qlzg_project.base_date}。
 *
 * <h3>🔴 注入算子的写法：<b>字段类型是接口，字段名是实现类的 Bean 名</b></h3>
 * {@code ValuationMethod} 的实现里一律写成
 * {@code @Resource private RatioCalculator unitPriceRatioCalculator;} ——
 * 那个字段名看着像冗余（「类型已经说了它是比率计算器」），
 * 实际是<b>限定符</b>，删掉它就会在第二个实现落地的那天炸：
 * <ul>
 *   <li>{@code @Resource} 是<b>名字优先</b>的：容器里有 {@code unitPriceRatioCalculator}
 *       这个 Bean，就直接注入它，一个候选都不用挑；</li>
 *   <li>把字段名改成 {@code ratioCalculator} 的话，今天照样能跑
 *       （找不到同名 Bean → 退化成按类型 → 只有一个候选）；
 *       而 I15 的 {@code MultipleRatioCalculator} 一进来就变成两个候选，
 *       按类型挑不出来、按名字也没有叫 {@code ratioCalculator} 的 Bean，
 *       落 {@code NoUniqueBeanDefinitionException} —— <b>整个应用起不来</b>；</li>
 *   <li>写成 {@code @Resource(name = "unitPriceRatioCalculator")} 效果相同，
 *       但本仓 0 处这么写，为一个限定符引入第二种写法不值得。</li>
 * </ul>
 * 🔴 这个形状<b>会撞名</b>（字段名正好是别的 Bean 的名字），
 * 而 {@code QlzgResourceFieldNameGuardTest} 看守的正是撞名。它靠
 * 「占用者能不能赋值给字段声明的类型」区分两者：能赋值 = 限定符（放行），
 * 不能 = 事故（报）。所以<b>不要</b>按它提示的两个改法去动这六处 ——
 * 那两个改法针对的是 {@code subjectMapper} 那类真事故，用在这里恰好会删掉限定符。
 *
 * <p>⚠️ 更彻底的形状是让方法通过
 * {@code QlzgCalcEngineService#resolveOperator(type, code, categoryCode)}
 * 按品类现取，那样字段就一个都不用了。本次<b>刻意没这么做</b>：
 * 引擎持有 {@code List<ValuationMethod>}，方法反过来注入引擎会构成 Bean 环；
 * 而四个 MVP 方法的 {@code supports} 一律只认 {@code subject_type=REAL_ESTATE}，
 * 与它们注入的那几个 {@code QlzgRealEstateOperator} 子类<b>适用范围完全一致</b>，
 * 所以「写死房地产实现」今天不可能被非房地产品类走到。
 * 等第一个非房地产实现落地（I15）时再一起改成走注册表。
 *
 * @author 走进新时代
 */
public interface QlzgOperator {

    /**
     * 算子码，取值为 {@code QlzgOperatorEnum} 的 6 个 code 之一
     *
     * <p>🔴 与 {@link #supports} 一起构成 Bean 注册表的复合键：
     * 装配期先按码筛出候选实现，再按品类筛出一个。
     * 同一个码<b>允许</b>有多个实现（房地产一个、设备一个），
     * 但同一个 (码, 品类) <b>只允许一个</b> —— 两个都 {@code supports} 的话
     * 装配期落 {@code CALCULATION_OPERATOR_AMBIGUOUS}，
     * 而不是「取注册表里第一个」：后者的结果取决于 Bean 的注册顺序，
     * 而那个顺序在不同机器上可能不同（类扫描顺序），
     * 于是同一份输入在两台机器上跑出两个结果 —— 正是 D5 要消灭的东西。
     */
    String operatorCode();

    /**
     * 本实现是否适用于该品类
     *
     * @param categoryCode 品类码，非空
     */
    boolean supports(String categoryCode);

}
