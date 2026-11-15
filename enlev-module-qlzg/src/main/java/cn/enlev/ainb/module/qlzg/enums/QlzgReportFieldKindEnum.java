package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 报告字段的种类：{@code qlzg_report_field.field_kind}
 *
 * <h3>🔴 本枚举存在的唯一理由是<b>闸 A</b></h3>
 * §11.7 第 ⑥ 步的原话：「扫描输出：若试图写入 {@code source_type=AI}
 * 且 {@code field_kind ∈ {AMOUNT,RATE,AREA,COUNT,DATE}} → <b>throw</b>，不是 warn。
 * 数字只能来自 ⑦（引擎灌入）」。
 * 所以判据是 {@link #isNumeric()} —— 六个值里五个是数字，只有 {@link #TEXT} 不是。
 *
 * <h3>🔴 为什么是 throw 而不是 warn</h3>
 * AI 写错一个金额，报告上的评估结论就是错的，而<b>没有任何一条复核规则能发现它</b>：
 * R07 比的是「大写与小写一致」（两个都由同一个错数生成，一致）、
 * R09 比的是「各方法离散度」（错数照样落在 20% 内）。
 * 一个发现不了的错误只能靠<b>不让它发生</b>。
 * warn 的含义是「可以带着它出稿」，而这里不可以。
 *
 * <h3>🔴 {@link #TEXT} 与其余五档在<b>存值</b>上也是分开的</h3>
 * 四态存值：{@code value_str} / {@code value_num} / {@code value_date} / {@code value_json}。
 * 🔴 {@code field_kind} 决定用哪一态，所以「改一个值」必须<b>同态改</b> ——
 * 这条纪律已经在 {@code QlzgParamSnapshotService#changeFrozenValue} 上落地过一次，
 * 理由逐字适用：MP 的默认字段策略是 NOT_NULL，{@code updateById} 会跳过所有 null 字段，
 * 于是「把 value_num 清掉、改存 value_str」这件事用 {@code updateById} <b>做不到</b>，
 * 而它不会报错。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgReportFieldKindEnum {

    /**
     * 文本。🔴 唯一一档 AI 可以产出的
     */
    TEXT("TEXT", "文本"),

    /**
     * 金额。🔴 指的是报告结论上那个<b>数</b>（{@code total_price} / {@code unit_price}）：
     * 存 {@code value_num}，纸上按 {@code param_schema} 的 {@code scale} 格式化
     *
     * <p>🔴 <b>不含「中文大写金额」</b>（{@code amount_in_words}），那一格是 {@link #TEXT} ——
     * 它的值是「壹佰叁拾伍万伍仟肆佰元整」这种<b>散文</b>，走 {@code value_str}。
     * 这一条曾经写错过，而错法值得记下来：本档的注释原先写的是
     * 「报告结论上的那个数，R07 的中文大写一致性校验读它」，
     * 脚本 06 于是给 {@code amount_in_words} 声明了 {@code field_kind='AMOUNT'}
     * （同一项的 {@code type} 倒是诚实的 {@code STRING}）—— <b>两句互相印证</b>，
     * 谁都看不出矛盾。实际后果是一条死路：view VO 的 kind 取自 schema，
     * 前端按 {@code isNumericKind} 选控件 ⇒ 那一格渲成 {@code el-input-number}，
     * 而种类下拉框只在<b>新增行</b>出现 ⇒ 评估师<b>打不进中文、也从 UI 改不回文本</b>；
     * 填进去的数字落 {@code value_num}，{@code QlzgReportValueFormatter#format} 按行上的 kind
     * 把它格式化成 {@code 1,355,453.68} 印在「总价大写」那一行，
     * {@code QlzgMoneyWords#parseWords} 解析不出来 ⇒ R07（<b>BLOCK</b>）恒命中、
     * 报告<b>永远定不了稿</b>，而报错文案是「大写与小写不一致」，
     * 排查方向整个跑到「评估师填错了值」上去。已由脚本 47 更正。
     *
     * <p>🔴 所以 R07 的<b>两侧各有各的档</b>：大写侧 {@code amount_in_words} 是 TEXT、
     * 小写侧 {@code total_price} 是 AMOUNT。「R07 读 AMOUNT」这句只对一半，
     * 而对的那一半说的是小写侧 —— 别再拿它去推大写侧该是什么档。
     */
    AMOUNT("AMOUNT", "金额"),

    /**
     * 比率。🔴 存的是<b>比率</b>不是百分数（0.20 不是 20）——
     * 与 {@code qlzg_calc_result.deviation_rate} 同一条口径，
     * 存成 20 的话 R09 恒触发，而一直黄的警告等于没有警告
     */
    RATE("RATE", "比率"),

    /**
     * 面积。🔴 R18 / R19 的判定对象：全文出现的面积值必须都能对应到声明的口径
     * （建筑面积 / 套内建筑面积 / 使用面积），单价的口径也要与面积口径一致
     */
    AREA("AREA", "面积"),

    /**
     * 数量
     */
    COUNT("COUNT", "数量"),

    /**
     * 日期。🔴 存 {@code value_date}（{@code date} 列）而不是 {@code value_str} ——
     * R32「成交日与基准日的时点差」要算天数差，字符串日期算不了
     */
    DATE("DATE", "日期"),
    ;

    private final String kind;
    private final String description;

    public static QlzgReportFieldKindEnum of(String kind) {
        for (QlzgReportFieldKindEnum item : values()) {
            if (item.kind.equals(kind)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 🔴 是不是闸 A 拦的那一类 —— 见类注释
     *
     * <p>⚠️ 名字里的「numeric」是按 §11.7 第 ⑥ 步那五个值的<b>集合</b>取的，
     * 而那个集合<b>包含 {@link #DATE}</b>。日期不是数，但它同样是
     * 「AI 编出来就没人能发现」的一类：基准日错一天，
     * R32 的时点差跟着错，而 R32 是 WARN，复核清单上黄的条目本来就多。
     * 🔴 所以不要为了「名字更准」把 DATE 从这个集合里摘出去。
     */
    public boolean isNumeric() {
        return this != TEXT;
    }

}
