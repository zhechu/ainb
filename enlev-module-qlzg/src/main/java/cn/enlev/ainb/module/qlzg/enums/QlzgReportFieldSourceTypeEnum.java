package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 报告字段值的来源：{@code qlzg_report_field.source_type}
 *
 * <h3>🔴 这一列是三档（M0/M1/M2）<b>共用</b>的，不是三张表</h3>
 * §9.2「三档共用同一套字段模型」的具体体现：R16「标红字段全部已确认」
 * 在 M0 与 M2 下是同一条规则、同一套代码，只是命中的字段集合不同。
 *
 * <h3>🔴 {@link #PARAM} 是脚本 17 补进列注释的，而它一直在规格里</h3>
 * 脚本 04 建表时 {@code source_type} 的注释只列了六个值
 * （MANUAL / PHRASE / CALC / EXTRACT / AI / DEFAULT），<b>漏了 PARAM</b>，
 * 而 §11.6.3 与 §11.7 第 ⑦ 步两处都明写它是合法取值：
 * 「占位符 {@code {{calc.*}}} / {@code {{param.*}}} 由引擎灌入，
 * {@code source_type=CALC/PARAM}」。
 * 🔴 少了它的后果不是报错，是<b>标红少一处</b>：
 * §11.6.3 要求「{@code PARAM} 若来自四维回退的<b>非本级辖区</b>
 * （标的在 330106 但参数取自 330000）也标红」，
 * 而没有 PARAM 这个取值，那条标红就无处可挂 ——
 * 于是评估师看到报告上一个资本化率，看不出它取自省级而不是区级。
 * 这正是四维回退最该被看见的那一刻。
 *
 * <h3>🔴 {@link #isMarked()} 是「必须标红」的判据，只有两个来源</h3>
 * {@link #AI} 与 {@link #DEFAULT}。设计原则 #5：
 * <ul>
 * <li>{@link #AI} —— M2 写的<b>文字</b>段落全部标红，进 R16 的人工确认队列；</li>
 * <li>{@link #DEFAULT} —— 走了兜底默认值的字段，评估师<b>必须</b>确认或改。
 *     🔴 M0 下这一档尤其要紧：M0 没有 AI，所以「系统替你填的」只有兜底值一种，
 *     而兜底值出现在一份法定报告里，比出现在草稿里严重得多。</li>
 * </ul>
 * 🔴 {@link #PARAM} <b>不</b>在本方法里标红，它的标红是<b>条件性</b>的
 * （非本级辖区才标），判据在 Service 层读 {@code qlzg_param_snapshot.locator}
 * 里的回退路径 —— 一个枚举方法拿不到那个信息，硬塞进来只会变成恒真或恒假。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgReportFieldSourceTypeEnum {

    /**
     * 人工录入。M0 下最常见的来源，不标红
     */
    MANUAL("MANUAL", "人工录入"),

    /**
     * 话术。🔴 M0 下段落的<b>唯一</b>来源（§11.6.2），所以话术库的初始质量
     * 决定 M0 的可用性 —— I4 的 56 条种子全部由人写、带 {@code clause_ref}
     */
    PHRASE("PHRASE", "话术"),

    /**
     * 测算。🔴 数字只能来自这里、{@link #PARAM}、{@link #EXTRACT} 或 {@link #MANUAL}，
     * <b>绝不能</b>来自 {@link #AI}（闸 A，{@code GATE_A_NUMERIC_LEAK}）
     */
    CALC("CALC", "测算"),

    /**
     * 参数。🔴 见类注释里「脚本 17 补进列注释」那一段
     */
    PARAM("PARAM", "参数"),

    /**
     * 资料抽取（I8，M1）。置信度 &lt; 0.8 仍回落人工
     */
    EXTRACT("EXTRACT", "资料抽取"),

    /**
     * AI 生成（I9，M2）。🔴 只允许是<b>文字</b>：
     * {@code field_kind != TEXT} 且 {@code source_type = AI} → 闸 A 直接 throw，
     * 不是 warn
     */
    AI("AI", "AI 生成"),

    /**
     * 🔴 兜底默认值。必须标红，见 {@link #isMarked()}
     */
    DEFAULT("DEFAULT", "默认值"),
    ;

    private final String type;
    private final String description;

    public static QlzgReportFieldSourceTypeEnum of(String type) {
        for (QlzgReportFieldSourceTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 🔴 这个来源的字段是不是<b>强制</b>标红（{@code is_marked = 1}）
     *
     * <p>🔴 {@code is_marked = 1} 且 {@code is_confirmed = 0} → R16 BLOCK，不允许出稿。
     * 「标红但没确认」是 AI 内容进入法定报告的<b>唯一通道</b>，必须堵死。
     */
    public boolean isMarked() {
        return this == AI || this == DEFAULT;
    }

    /**
     * 这个来源能不能承载<b>数字</b>（{@code field_kind != TEXT}）
     *
     * <p>🔴 闸 A 的判据。{@link #AI} 是唯一一个不允许的 ——
     * AI 编条款号是这个领域最危险的幻觉，AI 编数字是第二危险的，
     * 而数字错在报告上是<b>结论错</b>，条款号错是<b>形式瑕疵</b>。
     *
     * <p>🔴 {@link #PHRASE} <b>算</b>允许：话术正文里的 {@code {field_key}}
     * 占位符在插入时由引擎用真实值替换，替换之后那个值的来源应当记成
     * {@link #CALC} / {@link #PARAM}（引擎灌的），不是 {@link #PHRASE}。
     * 记成 PHRASE 的话，报告上一个单价的溯源会指向一条话术，
     * 而质询问的是「这个单价怎么算的」。
     */
    public boolean mayCarryNumber() {
        return this != AI;
    }

}
