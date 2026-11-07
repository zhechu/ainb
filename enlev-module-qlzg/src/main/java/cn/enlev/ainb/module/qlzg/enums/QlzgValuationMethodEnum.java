package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 24 个评估方法的方法码：{@code qlzg_calculation.method_code}、
 * {@code qlzg_category.method_codes} 的 {@code allowed} / {@code recommended} / {@code forbidden}
 *
 * <p>清单来自 §8.5（必做 22 个 + 可选 2 个）。🔴 **MVP（I3）只实现前 4 个**：
 * {@link #MARKET_COMPARISON} / {@link #INCOME_APPROACH} / {@link #COST}
 * / {@link #HYPOTHETICAL_DEVELOPMENT}，全部属房地产。
 *
 * <h3>🔴 本枚举<b>不</b>带「实现了没有」这个标记，实现的唯一权威是 Bean 注册表</h3>
 * 加一个 {@code implemented} 布尔字段的话，它就是 {@code ValuationMethod} 实现类的
 * 第二份清单：新写一个方法类忘了翻这个字段，表现是方法选择器里它灰着、
 * 而引擎其实能算；反过来删了实现类忘了翻，选择器里它亮着、点下去报
 * 「没有这个方法的实现」。<b>两种都不报错，都只在用户点的那一刻暴露。</b>
 *
 * <p>所以「实现了没有」由 {@code CalcEngineService} 去 Bean 注册表里查
 * （查不到落 {@code CALCULATION_METHOD_NOT_IMPLEMENTED}），
 * 本枚举只负责<b>方法码是否合法</b>与<b>中文名</b>两件事 ——
 * 前者用来把「品类配置里写了个拼错的方法码」与「这个方法本平台还没实现」分开，
 * 这两句话对评估师的意义完全不同：前者要管理员去改品类配置，后者等版本。
 *
 * <h3>🔴 {@link #mvpImplemented()} 刻意不存在，但 {@link #textbookOnly()} 存在</h3>
 * 后者的判据不是「我们实现了没有」，而是「<b>准则</b>有没有明文列举这个方法」——
 * §4.4 未核实事项②：{@link #EVA} 与 {@link #DDM} 是教材方法，
 * 《资产评估法》与中评协执业准则都没有列举它们。
 * §8.5 第 3 点要求前端给这两个加灰色标记与一行提示，
 * 「平台不禁止，但也不背书」，由评估师自行决定是否采用并在报告中说明理由。
 * 这件事<b>没有别的来源</b>（Bean 注册表答不了「准则列举了吗」），所以它必须是字段。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgValuationMethodEnum {

    // ---------- I3（MVP）：房地产四法 ----------

    /** 市场比较法。算子：Selector + Ratio + AdjustmentChain */
    MARKET_COMPARISON("MARKET_COMPARISON", "市场比较法", false),

    /** 收益法（直接资本化 + 报酬资本化）。算子：Ratio（资本化率从 qlzg_param 取） */
    INCOME_APPROACH("INCOME_APPROACH", "收益法", false),

    /** 成本法。算子：CostBasisResolver */
    COST("COST", "成本法", false),

    /** 假设开发法。算子：Ratio + CostBasisResolver */
    HYPOTHETICAL_DEVELOPMENT("HYPOTHETICAL_DEVELOPMENT", "假设开发法", false),

    // ---------- I16/I17：企业价值 DCF 族（依赖 DiscountRateBuilder + CashFlowEngine） ----------

    /** 现金流折现（企业自由现金流）。I16 */
    DCF_FCFF("DCF_FCFF", "现金流折现法（企业自由现金流）", false),

    /** 现金流折现（股权自由现金流）。I16 */
    DCF_FCFE("DCF_FCFE", "现金流折现法（股权自由现金流）", false),

    /** 交易案例比较法。I16 */
    TRANSACTION_CASE_COMPARISON("TRANSACTION_CASE_COMPARISON", "交易案例比较法", false),

    /** 收益净现值法。森林 / 企业价值。I17 */
    NET_PRESENT_VALUE_INCOME("NET_PRESENT_VALUE_INCOME", "收益净现值法", false),

    /** 年金资本化法。森林 / 企业价值。I17 */
    ANNUITY_CAPITALIZATION("ANNUITY_CAPITALIZATION", "年金资本化法", false),

    /**
     * 🔴 企业价值 → 股权价值桥接。I17
     *
     * <p>§8.5 第 2 点：它严格说<b>不是</b>「评估方法」，是纯代数的子计算。
     * 让它占一个方法码的唯一理由是走同一套 {@code input_snapshot} /
     * {@code output_snapshot} / {@code engine_version} 留痕与溯源链路 ——
     * 这是一个<b>刻意的接口滥用</b>，代价是多一个类，
     * 收益是桥接过程可回放、可溯源，而它在证券业务被问询时是高频质疑点。
     */
    EV_TO_EQUITY_BRIDGE("EV_TO_EQUITY_BRIDGE", "企业价值转股权价值桥接", false),

    // ---------- I15/I18/I21/I22：其余品类 ----------

    /** 上市公司比较法。企业价值。I15 */
    LISTED_COMPANY_COMPARISON("LISTED_COMPANY_COMPARISON", "上市公司比较法", false),

    /** 资产基础法。企业价值。I18 */
    ASSET_BASED("ASSET_BASED", "资产基础法", false),

    /** 重置成本法。机器设备。I18 */
    REPLACEMENT_COST("REPLACEMENT_COST", "重置成本法", false),

    /**
     * 成新率三法（年限法 / 观察法 / 修复费用法）。机器设备。I18
     *
     * <p>🔴 与 {@link #EV_TO_EQUITY_BRIDGE} 同属 §8.5 第 2 点说的「子计算不是方法」，
     * 占方法码的理由也一样（留痕与溯源链路）。
     */
    CONDITION_PERCENT("CONDITION_PERCENT", "成新率三法", false),

    /** 市场法（设备）。I18 */
    DEVICE_MARKET("DEVICE_MARKET", "市场法（机器设备）", false),

    /** 许可费节省法。无形资产。I21 */
    RELIEF_FROM_ROYALTY("RELIEF_FROM_ROYALTY", "许可费节省法", false),

    /** 增量收益法。无形资产。I21 */
    INCREMENTAL_BENEFIT("INCREMENTAL_BENEFIT", "增量收益法", false),

    /** 多期超额收益法。无形资产。I21 */
    MPEEM("MPEEM", "多期超额收益法", false),

    /** 数据资产收益法。I21 */
    DATA_ASSET_INCOME("DATA_ASSET_INCOME", "数据资产收益法", false),

    /** 无形资产成本法。I21 */
    INTANGIBLE_COST("INTANGIBLE_COST", "无形资产成本法", false),

    /** 矿业权收益途径 DCF。I22 */
    MINING_DCF("MINING_DCF", "矿业权收益途径现金流折现法", false),

    /** 收获现值法。森林资源。I22 */
    HARVEST_PRESENT_VALUE("HARVEST_PRESENT_VALUE", "收获现值法", false),

    // ---------- §8.5 标注「可选」的两个 ----------

    /**
     * 经济增加值法。🔴 教材方法，准则未明文列举（§4.4 未核实事项②），见类注释
     */
    EVA("EVA", "经济增加值法", true),

    /**
     * 股利折现法。🔴 教材方法，准则未明文列举（§4.4 未核实事项②），见类注释
     */
    DDM("DDM", "股利折现法", true),
    ;

    private final String code;
    private final String description;

    /**
     * 🔴 是否「准则未明文列举的教材方法」，见类注释里 {@link #textbookOnly()} 那一段
     */
    private final boolean textbookOnly;

    public static QlzgValuationMethodEnum of(String code) {
        for (QlzgValuationMethodEnum item : values()) {
            if (item.code.equals(code)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 方法码是否是这 24 个之一
     *
     * <p>🔴 与「本品类允不允许用它」（{@code QlzgMethodCodes#isAllowed}）、
     * 「本平台实现了没有」（Bean 注册表）是<b>三个不同的问题</b>，
     * 三句错误提示也完全不同：
     * <ol>
     *   <li>码不合法 → 品类配置写错了，要管理员改 {@code method_codes}；</li>
     *   <li>码合法但品类不允许 → 这个品类不适用该方法（特殊用途资产不给比较法）；</li>
     *   <li>码合法、品类允许、但没实现 → 本平台当前不支持，将于后续版本提供。</li>
     * </ol>
     * 合成一句「方法不可用」的话，评估师不知道该找谁、也不知道要不要等。
     */
    public static boolean isKnownCode(String code) {
        return of(code) != null;
    }

}
