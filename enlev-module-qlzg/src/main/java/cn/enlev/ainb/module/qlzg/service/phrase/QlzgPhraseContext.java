package cn.enlev.ainb.module.qlzg.service.phrase;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 话术打分的<b>事实袋</b> —— §11.6.2 里那个「当前报告的上下文变量集」
 *
 * <h3>🔴 为什么是一个袋子而不是若干个参数</h3>
 * §11.6.2 把上下文列成五个来源：{@code subject.attrs} + {@code project.attrs} +
 * {@code calc_result} + {@code material} 缺件清单 + {@code param_snapshot}。
 * 五张表、五种取法，而打分器要的只是「{@code right_type} 这个键现在的值是什么」。
 * 把五张表当五个参数传进打分器的后果是：打分器要知道去哪张表取哪个键，
 * 于是它<b>不再是纯函数</b>，而 §11.6.2 的排序必须可复现 ——
 * 评估师昨天看见「划拨土地使用权限制」排第一，今天同一份报告打开它排第三，
 * 他不会以为是数据变了，他会以为平台在乱排。
 *
 * <p>所以取数归调用方（{@code QlzgPhraseServiceImpl} 装配），比对归打分器
 * （{@link QlzgPhraseScoring}，纯函数）。与 {@code QlzgCaseRecallFacts} 是同一种切法。
 *
 * <h3>🔴 值一律存成 {@code String}，且存的是<b>码</b>不是显示名</h3>
 * {@code trigger_expr} 的值是字面量（{@code {"right_type":"划拨"}}），
 * 而 {@code qlzg_report_field} 里 {@code ENUM} 型字段存的可能是选项码。
 * 两侧要比得上，就必须在<b>一处</b>定口径：这里定成「存标的属性与报告字段里
 * <b>原样</b>的那个值」。
 * <p>🔴 由此推出一条写路径义务：{@code trigger_expr} 的值必须是评估师在标的表单里
 * 会看到的那个东西。品类 {@code param_schema} 给 {@code ENUM} 字段声明了
 * {@code options}（如 {@code right_type} 的 {@code ["出让","划拨","租赁"]}），
 * 那些选项<b>本身就是中文码</b>，所以「原样」与「显示名」在这一批字段上是同一个字符串。
 * 但 {@code area_type} 的选项是 {@code ["BUILDING","USABLE","NET"]} ——
 * 这一类字段的 {@code trigger_expr} 要写 {@code BUILDING} 而不是「建筑面积」。
 * 写错的表现是<b>恒不命中且不报错</b>，所以候选列表要能把「这条话术要求
 * {@code area_type=BUILDING}，而当前标的是 {@code USABLE}」说出来（见
 * {@link QlzgPhraseScoring} 的未命中原因）。
 *
 * @param categoryCode 品类码，决定 {@code trigger_expr} 的键词表与显示名
 * @param tenantId     当前租户编号，打分公式第三项「本机构 +5」读它
 * @param facts        {@code field_key} → 值（原样字符串），永不为 {@code null}
 * @author 走进新时代
 */
public record QlzgPhraseContext(String categoryCode, Long tenantId, Map<String, String> facts) {

    /**
     * 🔴 装配时<b>复制一份</b>成不可变视图
     *
     * <p>调用方手里那个 {@code Map} 往往还在被继续填（先灌标的属性、再灌测算结果），
     * 而 record 的字段是<b>引用</b>：不复制的话，打分器读到的事实取决于
     * 「调用方什么时候把袋子递过来」—— 同一个袋子在两次 {@code score} 之间被改了，
     * 两次排序就不同，而这是最难查的一类缺陷（复现要卡住时序）。
     */
    public QlzgPhraseContext {
        facts = facts == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(facts));
    }

    public static QlzgPhraseContext of(String categoryCode, Long tenantId,
                                       Map<String, String> facts) {
        return new QlzgPhraseContext(categoryCode, tenantId, facts);
    }

    /** 空事实袋：品类自检、话术库管理页这类<b>没有标的</b>的场合用它 */
    public static QlzgPhraseContext empty(String categoryCode, Long tenantId) {
        return new QlzgPhraseContext(categoryCode, tenantId, Map.of());
    }

    /**
     * 取一个事实，缺键返回 {@code null}
     *
     * <p>🔴 缺键与「值为 null」在这里是<b>同一件事</b>，这是刻意的：
     * 两者的正确处置都是「这一条触发条件不命中」。
     * 分开的话，打分器要写两套「不命中原因」，而评估师看不出区别 ——
     * 他要的只是一句「当前标的没填权利性质，所以这条讲划拨的话术没排上来」。
     */
    public String fact(String fieldKey) {
        return fieldKey == null ? null : facts.get(fieldKey);
    }

    // ==================== 装配工具 ====================

    /**
     * 把一个值<b>归一</b>成事实袋里的字符串
     *
     * <p>🔴 这里统一口径，是为了让 {@code trigger_expr} 的字面量与
     * 「标的属性 / 报告字段里存的东西」可比。四条规则：
     * <ul>
     * <li>{@code null} → {@code null}（缺键，不命中）；</li>
     * <li>{@code LocalDate} → {@code yyyy-MM-dd}，{@code LocalDateTime} → 同上再加时间。
     *     🔴 不能走 {@code toString()} 之外的路子，也不能给 {@code LocalDate} 补 {@code T00:00}：
     *     {@code base_date} 的触发条件写成 {@code "2026-03-16"} 是人能读懂的，
     *     写成 {@code "2026-03-16T00:00"} 就没有人会那么写；</li>
     * <li>{@code Number} / {@code Boolean} → {@code toString()}；</li>
     * <li>其余（含 {@code Map} / {@code List}）→ {@code null}。
     *     🔴 一个结构化值<b>不可能</b>与一个字面量相等，把它 {@code toString()} 成
     *     {@code {a=1}} 只是制造一个永远不命中、却看起来配好了的条件。</li>
     * </ul>
     */
    public static String normalize(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate().toString();
        }
        if (value instanceof String text) {
            return text.isBlank() ? null : text.trim();
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        return null;
    }

    /**
     * 往袋子里放一个事实，值为 {@code null} 或空白时<b>不放</b>
     *
     * <p>🔴 与 {@link #normalize} 配套：袋子里出现一个 {@code key → null} 的话，
     * {@link #fact} 返回 {@code null}，与「缺键」不可区分 —— 那没问题。
     * 真正的问题是 {@link #facts} 会被前端回显成「这个键存在但没有值」，
     * 而评估师据此以为平台读到了标的属性。不放，就是让「没读到」如实显示成没读到。
     */
    public static void put(Map<String, String> sink, String fieldKey, Object value) {
        if (sink == null || fieldKey == null || fieldKey.isBlank()) {
            return;
        }
        String normalized = normalize(value);
        if (normalized != null) {
            sink.putIfAbsent(fieldKey, normalized);
        }
    }

}
