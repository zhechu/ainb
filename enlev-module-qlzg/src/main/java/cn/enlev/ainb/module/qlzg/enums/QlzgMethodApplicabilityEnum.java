package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code qlzg_category.param_schema} 里 {@code method_applies_*} 四个判定项的取值
 *
 * <p>它们是报告「估价方法适用性分析表」那一列的<b>专业判断</b>：每种估价方法在
 * 「理论上适用」与「客观条件上适用」两个维度上的结论。落库形状是
 * {@code scope=REPORT_FIELD}、{@code type=ENUM}、{@code field_kind=TEXT}，
 * 由脚本 {@code 2026-11-09-qlzg-46-method-applicability-report-fields.sql} 声明。
 *
 * <h3>🔴 为什么是三个取值的 ENUM，而不是两个独立的 boolean</h3>
 * 两个 boolean 能表达四种组合，而其中「理论<b>不</b>适用、客观适用」在估价实务里<b>没有意义</b>：
 * 客观条件再好也不能让一个前提不成立的方法变得可用（住宅不是待开发项目，
 * 所以假设开发法无论周边有多少成交都不适用）。
 * <p>但「写不出来的状态」与「写出来了没人拦」是两回事。两个 boolean 存进两个字段时，
 * 那个非法组合在纸上印成 <b>「不适用 | 适用」</b> —— 客户读作笔误，评审读作自相矛盾，
 * 而系统全程 200、无异常。三个取值恰好就是三种合法状态，于是<b>非法状态在结构上写不出来</b>
 * （与 {@code QlzgPlatformTemplateFactory.TablePlacement} 的 {@code Delivery} 同一条理由：
 * 用枚举而不是 {@code Set}，因为 {@code Set} 能表达空集）。
 *
 * <h3>🔴 取值是<b>中文</b>，不是内部码 —— 判据是「这个值会不会被人直接读到」</h3>
 * 库里 6 个既有 ENUM 项中 4 个用中文（{@code right_type} 出让/划拨/租赁、{@code usage}、
 * {@code orientation}、{@code decoration}），只有 {@code area_type} 与 {@code condition_rate_method}
 * 用码。差别就在这一条判据上：后两个只在<b>算式</b>里被读，前四个会<b>印在纸上</b>。
 * 本枚举的值走报告字段工作台，那一格显示的是 {@code value_str} 的<b>原文</b>，
 * 所以存码的话评估师要在一个问「你的专业判断是什么」的格子里选 {@code BOTH_APPLICABLE}。
 *
 * <h3>🔴 {@link #of(String)} 认不出来返回 {@code null}，而调用方必须把它渲成 【缺值】</h3>
 * 这不是防御性写法，是<b>唯一</b>正确的处置，原因在写入侧：
 * {@code QlzgSubjectAttrsProcessor:393-398} 是全仓<b>唯一</b>一处拿 {@code options} 校验取值的地方，
 * 而它在 {@code SUBJECT_ATTR} 那条路上。{@code QlzgReportFieldServiceImpl} 对 {@code options}
 * 与 {@code ENUM} <b>零引用</b> —— 也就是说 {@code REPORT_FIELD} 作用域下的 ENUM 是
 * <b>只用于界面下拉</b>的，后端不拦。于是一个 {@code null} 在这里的真实含义是
 * 「这个值是别的东西写进来的、或者品类改版后选项变了」，
 * 而<b>猜</b>一个（例如「认不出来就按都不适用」）等于替评估师做了一次专业判断，
 * 并把那张表送进要归档 30 年的报告里。
 *
 * <h3>🔴 单一事实源</h3>
 * 三个 {@code label} 与脚本 46 里 {@code options} 数组的三个元素<b>逐字相同</b>。
 * 改了这边就要改脚本 46（以及此后每一个品类的声明），反之亦然 ——
 * 两边不一致的表现是那张表<b>整列</b>印 【缺值】，不报错、不告警。
 * {@code QlzgMethodApplicabilityEnumTest} 用脚本 46 的文本钉住这一条。
 *
 * @author 走进新时代
 * @see QlzgFactorGroupEnum 同一形状的另一份闭合词汇表（渲染器必须认识的结构角色，不是自由文本）
 */
@Getter
@AllArgsConstructor
public enum QlzgMethodApplicabilityEnum {

    /**
     * 理论与客观均适用
     *
     * <p>纸上印「适用 | 适用」。参照件里比较法那一行是它
     * （{@code tech.txt:470}：同小区成交案例能满足测算需要，也能客观反映市场价值）
     */
    BOTH_APPLICABLE("理论与客观均适用", true, true),

    /**
     * 理论适用但客观不适用
     *
     * <p>纸上印「适用 | 不适用」。参照件里收益法与成本法都是它：
     * 住宅可产生收益（理论适用），但租金中不易剥离家具家电、客观租金不易把握（客观不适用）
     */
    THEORY_ONLY("理论适用但客观不适用", true, false),

    /**
     * 理论与客观均不适用
     *
     * <p>纸上印「不适用 | 不适用」。参照件里假设开发法是它：
     * 已建成住宅、非待开发或在建工程，不具备开发前提
     */
    NEITHER_APPLICABLE("理论与客观均不适用", false, false),
    ;

    /**
     * 落库的取值文本，与脚本 46 的 {@code options} 数组逐字相同
     */
    private final String label;

    /**
     * 纸上「理论适用性」那一格：{@code true} → 适用
     */
    private final boolean theoreticallyApplicable;

    /**
     * 纸上「客观适用性」那一格：{@code true} → 适用
     */
    private final boolean objectivelyApplicable;

    /**
     * 按<b>落库文本</b>查
     *
     * <p>🔴 只认 {@code label}，<b>刻意不</b>同时认枚举名（{@code BOTH_APPLICABLE}）：
     * 两种拼法都收就等于有了两个事实源，而库里存的永远是中文那一种，
     * 认码的那一支<b>永远走不到</b>—— 一段永远走不到的分支不会报错，只会让人以为「存码也行」。
     *
     * @param label {@code qlzg_report_field.value_str} 的原文
     * @return 认不出来的取值返回 {@code null}（见类注释第三节：调用方必须渲成 【缺值】）
     */
    public static QlzgMethodApplicabilityEnum of(String label) {
        if (label == null) {
            return null;
        }
        for (QlzgMethodApplicabilityEnum item : values()) {
            if (item.label.equals(label)) {
                return item;
            }
        }
        return null;
    }

}
