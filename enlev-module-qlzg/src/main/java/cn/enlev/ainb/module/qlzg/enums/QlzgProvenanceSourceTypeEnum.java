package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 溯源的来源类型：{@code qlzg_provenance.source_type}
 *
 * <h3>🔴 八类，不是七类 —— {@link #TEMPLATE} 是二轮加进来的</h3>
 * 脚本 04:470-477 的表头注释明写「source_type 八类（V3 是七类，二轮 +TEMPLATE）」。
 * 加它的理由是模板本身也要能被溯源：一段正文来自已发布的报告模板，
 * 而模板是有版本的（{@code TEMPLATE_VERSION_IMMUTABLE}），
 * 三年后翻档案要能答出「这一段是哪个版本的模板给的」。
 * 归到 {@link #MANUAL} 里就答不出来了 —— 而那一段确实不是人写的。
 *
 * <h3>🔴 另外四类是<b>预留枚举位</b>，MVP 一行都不写</h3>
 * {@link #FINANCIAL_STATEMENT} / {@link #FORECAST} / {@link #COMPARABLE_COMPANY}
 * / {@link #DISCOUNT_RATE_PARAM}（§2.4 决策 #6）。
 *
 * <p>🔴 把它们<b>声明出来</b>而不是等 I14/I15/I16 再加，理由与「不写它们」并不矛盾：
 * {@code of()} 要能把库里将来出现的值解析回来（读取方永远比写入方活得久），
 * 而 {@link #isReserved()} 让写入方在有人手滑时给出一句准确的提示
 * （「本类溯源随 I14 财报解析交付」），而不是「未知的来源类型」——
 * 后者会让人去查自己是不是拼错了，而事实是拼对了、只是还没到那个迭代。
 *
 * <p>⚠️ 声明它们<b>不等于</b>允许写：MVP 期写一条 {@code FORECAST} 的溯源行，
 * 后果是 I6 的溯源面板会渲染出一个它没有图标、没有文案、也没有跳转目标的类型，
 * 而那一行<b>看起来是正常数据</b>。
 *
 * <h3>🔴 {@link #PARAM} 是 I3 的第一个写入方，而它要求 {@code report_id} 可空</h3>
 * §11.3.1：「回退路径必须存进 {@code qlzg_provenance}（{@code source_type=PARAM}，
 * {@code locator} 写明『按辖区回退：330106 → 330100 命中』）」。
 * 而 I3 里一张 {@code qlzg_report} 行都没有（报告是 I4 建的），
 * 脚本 04 却把 {@code report_id} 定成了 {@code NOT NULL} ——
 * 增量脚本 15 放开了它，理由与对价（{@code bindReport(...)} 回填义务）写在那份脚本的头注释里。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgProvenanceSourceTypeEnum {

    // ---------- MVP 会写的八类 ----------

    /** 资料（上传的产权证 / 委托合同 / 查勘照片，{@code locator} 是正文切段的段落序号） */
    MATERIAL("MATERIAL", "资料", false),

    /** 案例（{@code qlzg_case}，{@code origin_url} 与 {@code attribution} 在这一类下才有意义） */
    CASE("CASE", "可比案例", false),

    /** 参数（{@code qlzg_param} → {@code qlzg_param_snapshot}，🔴 见类注释：I3 的第一个写入方） */
    PARAM("PARAM", "评估参数", false),

    /**
     * 测算（{@code qlzg_calculation}）
     *
     * <p>🔴 这一类下 {@code formula_text} <b>必填</b>（脚本 04:493 的列注释）：
     * 一个数字来自测算，就必须能看出它是<b>怎么</b>算出来的。
     * 只写「来源：测算 #123」的话，质询现场要打开系统才能复现，
     * 而 15 年后系统还在不在是另一个问题 —— 计算成果表要能脱离平台被读懂。
     */
    CALC("CALC", "测算", false),

    /**
     * AI 生成
     *
     * <p>🔴 闸 A（AI 生成的数字不得流进报告字段）<b>永不降级</b>，
     * 而它不是质量控制，是产品的自我一致性：若 AI 能直接写数值字段，
     * 八类溯源就在说谎，而溯源是我们卖的东西。
     * 所以本类只可能出现在<b>正文段落</b>的溯源上，永远不会出现在数值字段上。
     */
    AI("AI", "AI 生成", false),

    /**
     * 默认值（走了兜底）
     *
     * <p>🔴 §11.6.3：M0 下 {@code DEFAULT} 的字段<b>必须标红</b>，
     * 评估师必须确认或改。R16（标红字段全部已确认）在 M0 与 M2 下是同一条规则、
     * 同一套代码，只是命中的字段集合不同。
     */
    DEFAULT("DEFAULT", "默认值", false),

    /** 人工（评估师手填） */
    MANUAL("MANUAL", "人工填写", false),

    /** 模板（已发布的报告模板，🔴 二轮新增的第八类，见类注释） */
    TEMPLATE("TEMPLATE", "报告模板", false),

    // ---------- 预留四类（§2.4 决策 #6），MVP 一行都不写 ----------

    /** 财报科目。随 I14 财报解析与勾稽交付 */
    FINANCIAL_STATEMENT("FINANCIAL_STATEMENT", "财务报表", true),

    /** 预测。随 I17 预测五段交付 */
    FORECAST("FORECAST", "收益预测", true),

    /** 可比公司。随 I15 上市公司比较法交付 */
    COMPARABLE_COMPANY("COMPARABLE_COMPANY", "可比公司", true),

    /** 折现率参数。随 I16 折现率六参数交付 */
    DISCOUNT_RATE_PARAM("DISCOUNT_RATE_PARAM", "折现率参数", true),
    ;

    private final String type;
    private final String description;

    /**
     * 🔴 是否是「预留枚举位、MVP 不写」的那四类，见类注释
     */
    private final boolean reserved;

    public static QlzgProvenanceSourceTypeEnum of(String type) {
        for (QlzgProvenanceSourceTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 🔴 预留的那四类各自<b>随哪个迭代交付</b>，用于 {@code PROVENANCE_SOURCE_TYPE_RESERVED}
     * 的报错文本
     *
     * <p>🔴 用 {@code switch} 而不是再加一个枚举字段：那要改 12 处声明，
     * 而其中 8 处的值恒为 {@code null} —— 一个只有四分之一行有值的列，
     * 下一个人会以为「没填就是还没定」，于是给 {@link #MATERIAL} 也编一个迭代号。
     * 写成方法之后，「可写的八类没有交付迭代」这件事是<b>结构上</b>成立的。
     *
     * <p>⚠️ 对可写的八类返回 {@code null}，调用方不要拿它当「是否预留」的判据 ——
     * 判据是 {@link #isReserved()}，两个方法各管一件事。
     */
    public String reservedDeliverIn() {
        return switch (this) {
            case FINANCIAL_STATEMENT -> "随 I14 财报解析与勾稽交付";
            case FORECAST -> "随 I17 收益预测五段交付";
            case COMPARABLE_COMPANY -> "随 I15 上市公司比较法交付";
            case DISCOUNT_RATE_PARAM -> "随 I16 折现率六参数交付";
            default -> null;
        };
    }

}
