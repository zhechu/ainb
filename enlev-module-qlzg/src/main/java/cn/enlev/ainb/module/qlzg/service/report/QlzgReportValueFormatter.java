package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 报告字段的<b>取值格式化</b>：库里那一态 → 纸上那一个字串
 *
 * <h3>🔴 单位契约：除了 {@code %}，其余单位由<b>模板</b>携带，这里一律<b>不拼</b></h3>
 * 这条契约是 {@code QlzgPlatformTemplateFactory#labelOf} 定下的，两半必须同改：
 * 模板那边给标量字段渲的是「建筑面积（㎡）：{{building_area}}」——
 * 单位已经写在标签里了，这里再拼一个就成「建筑面积（㎡）：128.60㎡」。
 * 而 {@code unit = "%"} 的项<b>恰好相反</b>：模板那边刻意<b>不</b>拼
 * （{@code storesFraction()} 为真时 {@code labelOf} 直接返回中文名），
 * 因为库里存的是小数（{@code 0.055}）、纸上要印的是百分数（{@code 5.5%}），
 * 换算发生在<b>展示侧</b>，也就是这里。
 *
 * <p>🔴 所以「拼不拼单位」不是一致性问题，而是<b>两边各拼一半</b>：
 * {@code %} 归这里，其余归模板。任何一边「顺手补全」都会让单位出现两次，
 * 而这在报告上是形式瑕疵、不报错、也没有测试会红——除非有一边被钉住。
 * {@code QlzgReportValueFormatterTest} 钉的是这一边。
 *
 * <h3>🔴 金额<b>不加</b>千分位</h3>
 * {@code QlzgReportFieldDO} 的类注释里那条「不用一列 varchar 存所有值」的理由，
 * 说的正是「{@code 1,200,000.00} 与 {@code 1200000} 会被当成两个不同的值」。
 * 四态存值已经把这件事在<b>库里</b>解决了，而格式化要是再把逗号加回去，
 * 就等于在<b>纸上</b>把它重新制造出来。
 *
 * <p>🔴 具体后果（这一段原来写的机制是<b>错的</b>，已核过代码更正 ——
 * 原话说「R07 比的是 {@code QlzgMoneyWords.toWords(valueNum)} 与纸上那一串」，
 * 而 R07 压根不调 {@code toWords}：那个方法只有
 * {@code QlzgCalcResultServiceImpl}（算 {@code final_value_in_words}）与
 * {@code QlzgCalcSheetExporter} 两个调用方。照旧注释去查的人会跑到「大写生成」上去，
 * 而真的链条在<b>小写</b>那一侧）：{@code QlzgRuleFactLoader#putRenderedNumber}
 * 用 {@link #parseForWords} 把 {@code total_price} 的<b>渲染结果</b>解析回数值，
 * 而 {@code parseForWords} 是裸的 {@code new BigDecimal(text)} —— 带逗号就抛、
 * 返回 {@code null}、于是 {@code fields.total_price.rendered} 这个键<b>整个不放</b>
 * （{@code CONDITIONAL_FACTS} 那一族的纪律），R07 的 {@code matchesNumeric}
 * 要求 {@code totalPrice instanceof BigDecimal}，拿不到就恒为假 ⇒
 * 一条 <b>BLOCK</b> 规则恒命中，而命中说明读作「大写与小写不一致」。
 *
 * <h3>🔴 取不到值时返回 {@code null}，<b>不</b>返回空串、也<b>不</b>回退到别的那一态</h3>
 * 回退的话，「一个 TEXT 字段被误写成 AMOUNT」这件事就在渲染里被悄悄修好了，
 * 而库里两态并存的状态留了下来——下一个人读到的是哪一态取决于代码里的判断顺序。
 * 🔴 这<b>不是</b>假想形状：{@code amount_in_words} 就中过一次
 * （脚本 06 声明 AMOUNT、值是中文大写、存量 8 行全存 {@code value_str}），
 * 见 {@code QlzgReportFieldKindEnum#AMOUNT} 的注释与脚本 47。
 * 返回 {@code null} 让调用方（{@code QlzgReportRenderModel}）把它记成一条
 * <b>缺值</b>发现项，那是能被人看见的。
 * 🔴 空串更坏：poi-tl 会把占位符替换成空，纸上留白，
 * 而「留白不是残留」——出稿期闸 B 的 {@code residuals} 扫不到它。
 *
 * @author 走进新时代
 */
public final class QlzgReportValueFormatter {

    /**
     * 🔴 日期一律渲成中文年月日，与 {@code QlzgSampleRenderModel#SAMPLE_DATE} 同一个形状
     *
     * <p>法定报告的正文里写「2026-01-01」是形式瑕疵（GB/T 50291 的示例报告用的是中文日期），
     * 而样例渲染件与正式产物形状不一致的话，评估师按预览判断的版式就不作数了
     * ——「2026年01月01日」比「2026-01-01」宽四个字，正好是会不会挤到下一行的差别。
     * 🔴 {@code Locale.ROOT} 是必需的：这个 pattern 里没有本地化敏感的字段，
     * 但 {@code DateTimeFormatter.ofPattern} 不带 Locale 时取的是<b>默认</b> Locale，
     * 而容器里那个默认值取决于 JVM 参数，同一段代码在两台机器上可以给出不同结果。
     */
    private static final DateTimeFormatter CHINESE_DATE =
            DateTimeFormatter.ofPattern("yyyy年MM月dd日", Locale.ROOT);

    /** {@code param_schema} 里没有 {@code scale} 时，按字段种类给的兜底小数位 */
    private static final int DEFAULT_SCALE_AMOUNT = 2;
    private static final int DEFAULT_SCALE_AREA = 2;
    private static final int DEFAULT_SCALE_RATE = 4;
    private static final int DEFAULT_SCALE_COUNT = 0;

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private QlzgReportValueFormatter() {
    }

    /**
     * 按 {@code field_kind} 取<b>对应那一态</b>并格式化
     *
     * @param field 报告字段行，{@code null} 时返回 {@code null}
     * @param item  品类 {@code param_schema} 里对应的那一项，<b>可空</b>
     *              —— {@code section_schema} 声明、而 {@code param_schema} 里没有的字段
     *              （实测住宅抵押品类 70 个声明键里有 55 个是这种）拿不到它，
     *              此时按 {@link #DEFAULT_SCALE_AMOUNT} 那组兜底小数位走
     * @return 纸上要印的字串；取不到值时 {@code null}，见类注释
     */
    public static String format(QlzgReportFieldDO field, QlzgParamSchemaItem item) {
        if (field == null) {
            return null;
        }
        QlzgReportFieldKindEnum kind = QlzgReportFieldKindEnum.of(field.getFieldKind());
        if (kind == null) {
            // 🔴 field_kind 是 NOT NULL DEFAULT 'TEXT'，走到这里只可能是库里被人手工改坏了。
            //    按 TEXT 处理而不是抛：抛的话整份报告渲不出来，而这一处坏值
            //    本该是一条能被看见的发现项，不是一次 500
            return field.getValueStr();
        }
        return switch (kind) {
            case TEXT -> field.getValueStr();
            case AMOUNT, RATE, AREA, COUNT -> formatNumber(field.getValueNum(), kind, item);
            case DATE -> formatDate(field.getValueDate());
        };
    }

    /**
     * 数值态格式化。🔴 {@code storesFraction()} 的那一支在这里 ×100 并拼 {@code %}
     *
     * @return {@code value} 为 {@code null} 时返回 {@code null}
     */
    public static String formatNumber(BigDecimal value, QlzgReportFieldKindEnum kind,
                                      QlzgParamSchemaItem item) {
        if (value == null) {
            return null;
        }
        if (item != null && item.storesFraction()) {
            // 🔴 先乘再设小数位：反过来（先按 scale 收尾再乘）会把 0.0555
            //    在 scale=2 下收成 0.06、再乘成 6%，而真值是 5.55% → 5.6%。
            //    资本化率错 0.4 个百分点，收益法的结论会差出几个百分点
            return value.multiply(ONE_HUNDRED)
                    .setScale(scaleOf(kind, item), RoundingMode.HALF_UP)
                    .toPlainString() + "%";
        }
        return value.setScale(scaleOf(kind, item), RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * 日期态格式化，形状见 {@link #CHINESE_DATE}
     */
    public static String formatDate(LocalDate date) {
        return date == null ? null : date.format(CHINESE_DATE);
    }

    /**
     * 🔴 把渲染用的字串<b>还原</b>成 {@code BigDecimal}，供 R07 那类「纸上与库里对不对得上」的比对用
     *
     * <p>🔴 它<b>只</b>认本类自己产出的形状：不带千分位、{@code %} 结尾的按百分数还原。
     * 拿它去解析评估师手打的「120万」会得到 {@code null} ——
     * 那是<b>正确</b>的：解析不出来就该说解析不出来，
     * 而猜一个数出来的后果是 R07 判「一致」，一致的两个数里有一个是猜的。
     */
    public static BigDecimal parseForWords(String rendered) {
        if (rendered == null) {
            return null;
        }
        String text = rendered.trim();
        if (text.isEmpty()) {
            return null;
        }
        boolean percent = text.endsWith("%");
        if (percent) {
            text = text.substring(0, text.length() - 1).trim();
        }
        BigDecimal value;
        try {
            value = new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
        return percent ? value.divide(ONE_HUNDRED) : value;
    }

    /**
     * 小数位：{@code param_schema} 声明的优先，没有就按字段种类兜底
     *
     * <p>🔴 {@code scale} 为负数时<b>当作没配</b>，落到下面按字段种类的兜底：
     * {@code BigDecimal.setScale(-2)} 是合法的（它把数收到百位），
     * 而一份报告上的建筑面积被收成「100」不是四舍五入，是丢事实。
     * 品类字典里的 {@code scale} 是机构可配的数据，配错一个负号不该有这个后果。
     * <p>⚠️ 刻意<b>不是</b>「按 0 处理」：0 会把 {@code 128.6} 印成「129」，
     * 那同样是一次没人要求过的舍入；而字段种类的兜底（AREA 两位）本来就是这一格该有的形状
     */
    private static int scaleOf(QlzgReportFieldKindEnum kind, QlzgParamSchemaItem item) {
        if (item != null && item.getScale() != null && item.getScale() >= 0) {
            return item.getScale();
        }
        if (kind == null) {
            return DEFAULT_SCALE_AMOUNT;
        }
        return switch (kind) {
            case AMOUNT -> DEFAULT_SCALE_AMOUNT;
            case AREA -> DEFAULT_SCALE_AREA;
            case RATE -> DEFAULT_SCALE_RATE;
            case COUNT -> DEFAULT_SCALE_COUNT;
            case TEXT, DATE -> 0;
        };
    }

}
