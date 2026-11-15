package cn.enlev.ainb.module.qlzg.engine.rule;

import java.math.BigDecimal;

/**
 * loader 交给 {@link QlzgRuleFacts} 的<b>原文与原始数值</b> —— 那些「要按每条规则自己的
 * {@code expr_params} 才能算成事实」的输入
 *
 * <h3>🔴 为什么它存在：这些值<b>不是</b>事实，是事实的原料</h3>
 * {@link QlzgRuleFactKeys} 里每一个 {@code available = true} 的键都是 loader 的一份义务
 * （{@code selfCheck} 按它查缺）。而下面这几个输入对应的键<b>算不出定值</b>：
 * R08 的禁语词表、R22 的复合目的词表、R53 的万元位数、R54 的互斥选项组，
 * 全都来自<b>规则行自己那一列</b> {@code expr_params}，而 env 只为整份报告查一次库。
 * 于是 loader 只能把原料交出来，由 {@link QlzgRuleFacts#envFor} 在每条规则上按需算。
 * 两种「提前算定」的坏法逐条写在 {@link QlzgRuleFacts} 的类注释里，一句话版本：
 * 用平台默认参数算一次的话，机构在配置页改了参数、保存成功、界面上显示新值，
 * 而判定用的还是旧值 —— 全程 200、无异常、无日志。
 *
 * <h3>🔴 它是 record，不是「再加几个构造参数」</h3>
 * {@link QlzgRuleFacts} 的构造函数在脚本 43 之前是三个参数（env + 两段原文）。
 * R53 又要三个 {@link BigDecimal}、R54 又要一段全文 —— 再加下去就是一个
 * <b>六个同类型参数</b>的构造函数，而 {@code String} 与 {@code BigDecimal} 各自内部
 * 是<b>可以互换</b>的：把 {@code s02Text} 与 {@code allSectionsText} 传反，
 * 编译器一声不响，运行期也不报错 ——
 * R22 会去全文里找复合目的表述（多半找得到，于是恒绿），
 * R54 会只在 S02 那一节里找互斥选项（多半找不到，于是也恒绿）。
 * <b>两条 BLOCK 一起变成恒绿</b>，而复核工作台上它们都显示成绿色的「已核过」。
 * 具名访问器把这类错位从「静默」变成「编译不过」。
 *
 * @param determinationReason {@code qlzg_calc_result.determination_reason} 的<b>原文</b>，可空。
 *                            R08 的后半判据 {@code calc.determinationReasonBanOnly} 用它
 * @param s02Text             S02 节正文的<b>原文</b>（{@link QlzgSectionFactExtractor#joinText}
 *                            拼出来的），<b>永远不是 null</b>（那一格一节都没有时是空串）。
 *                            R22 的 {@code sections.S02.containsCompoundPurpose} 用它
 * @param allSectionsText     <b>全部</b>章节正文按节拼起来的原文，分隔符是 {@code \n}。
 *                            R54 用它 —— 互斥选项两段并存这件事<b>不限定在哪一节</b>
 *                            （参照件里那两处分别在 result.txt 的 187/189 与 211/213 行，
 *                            属两个不同的小节），所以判据的面必须是全文。
 *                            🔴 分隔符<b>必须是 {@code \n}</b>，理由与
 *                            {@link QlzgSectionFactExtractor#joinText} 里那一条逐字相同：
 *                            直接相连会让上一节末尾与下一节开头的字<b>合成一个新词</b>，
 *                            于是 R54 命中一个正文里从没出现过的选项组合。
 *                            那是这个事实唯一一种能自己造出假阳性的方式，而它一次都不报错
 * @param totalPriceRendered  {@code fields.total_price.rendered}，<b>元</b>为单位，可空
 *                            （渲染值解析不回来时 loader 不放那个键，见
 *                            {@code QlzgRuleFactLoader#CONDITIONAL_FACTS}）。R53 的来源①
 * @param calcFinalValue      {@code qlzg_calc_result.final_value}，<b>元</b>为单位，可空。
 *                            R53 的来源②，🔴 也是三个来源里<b>唯一独立</b>的那一个 ——
 *                            ①与③都是评估师手打的，同一个错数会让它们一致
 * @param amountInWordsParsed {@code fields.amount_in_words} 的中文大写金额经
 *                            {@code QlzgMoneyWords#parseWords} 解析回来的数，<b>元</b>为单位，
 *                            可空（解析不出来时是 {@code null}，R07 用
 *                            {@code fields.amount_in_words.parseOk} 判这件事）。R53 的来源③
 * @author 走进新时代
 */
public record QlzgRuleRawInputs(String determinationReason,
                                String s02Text,
                                String allSectionsText,
                                BigDecimal totalPriceRendered,
                                BigDecimal calcFinalValue,
                                BigDecimal amountInWordsParsed) {

    /** 三个来源一个都没有的那一份（只在测试与「报告压根没成文」时用） */
    public static QlzgRuleRawInputs empty() {
        return new QlzgRuleRawInputs(null, "", "", null, null, null);
    }

}
