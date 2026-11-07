package cn.enlev.ainb.module.qlzg.enums;

/**
 * 生效档位是<b>三级里的哪一级</b>给的 —— 或者三级都没给（平台默认）
 *
 * <h3>🔴 它不是 {@link QlzgWaiveScopeEnum}，两者<b>不许</b>合并</h3>
 * {@code QlzgWaiveScopeEnum} 回答「这一次<b>变更动作</b>改的是哪一级」，
 * 本枚举回答「这一份报告<b>解析出来</b>的档位是哪一级给的」。
 * 看起来只差一个 PLATFORM，但那一个值正是不能合并的理由：
 * <ul>
 * <li>本枚举有 {@link #PLATFORM}（三级全空 → {@code PLATFORM_DEFAULT}），
 *     而 {@code QlzgWaiveScopeEnum} <b>没有</b>、也<b>不该</b>有 ——
 *     平台默认值住在 {@link QlzgReviewModeEnum#PLATFORM_DEFAULT} 这个常量里，
 *     没有任何一次「变更动作」能改它，所以留痕表里不存在 {@code waive_scope = 'PLATFORM'} 的行。
 *     往那个枚举里加一个 PLATFORM，等于给 {@code qlzg_review_waiver.waive_scope}
 *     开了一个 DDL 里不存在的取值，而它的 {@code scope_ref_id} 该填什么无从回答；</li>
 * <li>反过来，{@code QlzgWaiveScopeEnum} 带着
 *     {@link QlzgWaiveScopeEnum#carriesReportId()} / {@link QlzgWaiveScopeEnum#prospectiveOnly()}
 *     这些<b>只对「变更动作」有意义</b>的方法。拿它当解析结果用，
 *     调用方会在一个「PLATFORM」上调用 {@code carriesReportId()} ——
 *     而那个方法对解析结果压根没有定义。</li>
 * </ul>
 * 🔴 合并之后最难查的失效是：解析出 {@code PLATFORM} 的报告去
 * {@code selectListByScope(scope, refId)} 找留痕，而 {@code PLATFORM} 会被
 * {@link QlzgWaiveScopeEnum#of} 的回落规则认成 {@code REPORT}，
 * 于是它拿 {@code report_id} 当 {@code scope_ref_id} 查 —— 查不到，
 * 表现是「明明回落了平台默认 ADVISORY，报告却说找不到档位来源」。
 *
 * <h3>🔴 它存在的理由：{@code review_mode_effective} 只存了「是什么」，没存「谁给的」</h3>
 * §11.9.2.3 要求报告创建时把解析结果快照进 {@code qlzg_report.review_mode_effective}。
 * 但那一列只是一个档位串，回答不了「这个 OFF 是机构配的还是项目配的」——
 * 而这个问题的答案决定了排查方向完全不同：
 * 机构级要去找 {@code qlzg_org_review_config} 那一行与它的留痕，
 * 项目级要去找 {@code qlzg_project.review_mode}。
 * 🔴 {@link QlzgReviewModeEnum#of} 的注释里那句「把继承也塞进来的话，
 * 「这三级里哪一级给了这个值」就查不出来了」说的正是本枚举要接住的事。
 *
 * @author 走进新时代
 */
public enum QlzgReviewModeSourceEnum {

    /**
     * 报告级给的：{@code qlzg_report.review_mode} 非空白
     *
     * <p>🔴 报告创建那一刻<b>恒不会</b>是这一级（那一列是本方法算完之后才有机会被人写的），
     * 只有「技术负责人对某一份报告单独降级」之后才会出现
     */
    REPORT("REPORT", "报告级"),

    /**
     * 项目级给的：{@code qlzg_project.review_mode} 非空白
     */
    PROJECT("PROJECT", "项目级"),

    /**
     * 机构级给的：{@code qlzg_org_review_config} 有行且 {@code review_mode} 非空白
     */
    ORG("ORG", "机构级"),

    /**
     * 三级<b>全都没给</b> → {@link QlzgReviewModeEnum#PLATFORM_DEFAULT}
     *
     * <p>🔴 这一级<b>没有</b>对应的留痕行，也<b>不该</b>有：
     * 没有人做过任何决定，所以没有「谁在什么时候决定」可记。
     * 于是 {@code review_waiver_id} 在这一级恒为 {@code null} ——
     * 而它对应的档位是 ADVISORY（不是 OFF），
     * {@code requireTraced()} 那道断言只对 OFF 生效，所以恒 null 不构成缺口。
     *
     * <p>⚠️ 一个新机构在配上 {@code qlzg_org_review_config} 之前，
     * 它每一份报告的来源都是这一级。工作台上把它显示成「平台默认」而不是「未配置」，
     * 因为「未配置」读起来像一个待办的错误，而 ADVISORY 是<b>设计好的</b>出厂档位
     */
    PLATFORM("PLATFORM", "平台默认");

    private final String source;
    private final String description;

    QlzgReviewModeSourceEnum(String source, String description) {
        this.source = source;
        this.description = description;
    }

    public String getSource() {
        return source;
    }

    public String getDescription() {
        return description;
    }

    /**
     * 这一级有没有对应的留痕行可找
     *
     * <p>🔴 只有 {@link #PLATFORM} 返回 false，理由见该值的注释。
     * 写成 {@code this != PLATFORM} 而不是列举前三个：
     * 新增第四级（例如「品类级」，§11.9.2.7 第 6 条明确<b>不做</b>）时，
     * 它应当默认「有留痕可找」—— 一个新的配置级如果默认不留痕，
     * 那正是「关拦截可以、关留痕不行」这条底线要防的事
     */
    public boolean hasWaiverRow() {
        return this != PLATFORM;
    }

    /**
     * 映射到留痕表的作用域取值
     *
     * <p>🔴 {@link #PLATFORM} 抛 {@code IllegalStateException} 而<b>不</b>回落：
     * 调用方必须先过 {@link #hasWaiverRow()}。回落成任何一个作用域的后果是
     * 拿一个不存在的 {@code scope_ref_id} 去查留痕 ——
     * 而 {@link QlzgWaiveScopeEnum#of} 的注释记着这类回落造成过什么：
     * 一行作用域写错的留痕被当成机构级放行依据读到。
     * 这里宁可响，因为「平台默认还要找留痕」只可能是代码写错了
     */
    public QlzgWaiveScopeEnum toWaiveScope() {
        return switch (this) {
            case REPORT -> QlzgWaiveScopeEnum.REPORT;
            case PROJECT -> QlzgWaiveScopeEnum.PROJECT;
            case ORG -> QlzgWaiveScopeEnum.ORG;
            case PLATFORM -> throw new IllegalStateException(
                    "PLATFORM 级没有留痕行可找，调用方必须先判 hasWaiverRow()");
        };
    }

}
