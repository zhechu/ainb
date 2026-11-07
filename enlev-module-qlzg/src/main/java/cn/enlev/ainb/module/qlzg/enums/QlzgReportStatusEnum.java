package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 报告状态机（§9.4）：{@code qlzg_report.status}
 *
 * <h3>🔴 本枚举<b>刻意只有三个值</b>，而 §9.4 纪律 4 说「8 个状态全部保留」——两条不冲突</h3>
 * 架构守卫 A3（§19.3，随 I5 交付）的可执行判据是一条<b>全仓 grep</b>：
 * {@code PENDING_REVIEW} / {@code REVIEW_L1_PASSED} / {@code REVIEW_L2_PASSED} /
 * {@code REVIEW_L3_PASSED} / {@code SIGNED} / {@code ARCHIVED} 这六个状态名
 * <b>只允许出现在 {@code workflow} / {@code sign} / {@code archive} 三个模块的包路径下</b>，
 * 出现在 {@code core} / {@code review} 里就是架构违规。
 * 而 {@code enums} 包属 {@code core}。
 *
 * <p>🔴 纪律 4 要求「不能按模块裁枚举」的<b>理由</b>是：
 * 「客户从 {@code REPORT_ONLY} 升级到 {@code FULL} 时，历史数据要能直接读懂；裁了枚举，升级就要改数据」。
 * 这个理由针对的是<b>数据</b>，而 {@code status} 是 {@code varchar(32)} ——
 * 历史行里存着什么，与 Java 枚举声明了什么，是两件事。
 * 所以：
 * <ul>
 * <li>库里那六个状态值<b>照样存得下、照样读得懂</b>（升级那天不用改一行数据）；</li>
 * <li>Java 侧的完整 8 值枚举随 I30 落在 {@code workflow} 包路径下 —— 那里 A3 允许；</li>
 * <li>🔴 本枚举在 MVP 期覆盖的是<b>全部可达状态</b>：模块表（§9.4）写明
 *     {@code STANDARD} 形态的可达状态数就是 {@code DRAFT} / {@code FINALIZED}
 *     两个，加上任意状态都能去的 {@link #VOIDED}。</li>
 * </ul>
 *
 * <p>⚠️ 🔴 反过来也成立，而且更要紧：MVP 期<b>不许</b>为了「先把枚举写全」
 * 而把这六个名字提前写进 {@code core}。那不是无害的准备工作 ——
 * 名字一旦在 {@code core} 里可见，就会有人写
 * {@code if (status == PENDING_REVIEW)}，而那个 {@code if} 在
 * {@code workflow} 未装时<b>永远为假</b>：不报错、不告警，只是永远进不去。
 * §15.3 纪律 5 的原话是「『可选模块』最危险的失败模式不是功能不见了，
 * 是挂在它上面的控制也跟着不见了」。
 *
 * <h3>🔴 闸 C 挂在 {@link #DRAFT} → {@link #FINALIZED} 这一条边上，别处都不挂</h3>
 * 这是四种形态下<b>唯一都存在</b>的挂载点。V4 把它挂在
 * {@code DRAFT → PENDING_REVIEW}，而 {@code PENDING_REVIEW} 属 {@code workflow} ——
 * 模块一关，状态不存在，闸 C 就跟着一起消失了，而且是悄悄地消失。
 *
 * <h3>🔴 状态迁移的唯一入口是 Service 层的一个方法</h3>
 * Controller 不许直接 update {@code status}（§9.4 纪律 3）。
 * 闸 C 就挂在那个方法里 —— 这是「闸不能被绕过」的实现方式，
 * <b>不是</b>靠前端不显示按钮。前端藏按钮只拦住诚实的人。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgReportStatusEnum {

    /**
     * 草稿。报告创建时的初始状态，也是中断后的<b>退回</b>状态
     *
     * <p>🔴 中断退回 DRAFT 而<b>不是</b> CANCELLED（§11.18.2）：
     * 评估师按停止是要「继续改」，不是要「删掉重来」。
     * 一份填了 40 个字段的报告被中断后如果没了，他会再按一次停止之前就先把平台卸了。
     */
    DRAFT("DRAFT", "草稿"),

    /**
     * 已定稿。🔴 <b>MVP 的终态</b>（§9.4 模块表：{@code STANDARD} 形态终态就是它）
     *
     * <p>进入本状态要过闸 C，且 {@code finalized_at} <b>只写一次、永不更新</b>
     * （{@code UPDATE ... SET finalized_at=? WHERE finalized_at IS NULL}）。
     * 🔴 用「首次」而不是「最近一次」：「报告已经交出去了、资料还在动」这个执业风险
     * 从<b>第一次</b>定稿就开始了；用最近一次会把「第一版交出后、第二版前补的资料」漏掉，
     * 而那恰恰是最需要披露的一批（R28 子条件读的就是这一列）。
     *
     * <p>🔴 定稿之后要改，不改原件，<b>新建 {@code qlzg_report_version} 走回 DRAFT</b>。
     * 一个能原地改 {@code FINALIZED} 报告的方法存在的当天，
     * 「客户手上那份与库里那份是不是同一份」就没有答案了。
     */
    FINALIZED("FINALIZED", "已定稿"),

    /**
     * 已作废。🔴 <b>不物理删除</b>（§9.4 纪律 2）：作废报告连同其全部溯源、
     * 审批链、签章记录一起保留，因为「为什么作废」本身就是审计对象
     */
    VOIDED("VOIDED", "已作废"),
    ;

    private final String status;
    private final String description;

    public static QlzgReportStatusEnum of(String status) {
        for (QlzgReportStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 这个状态下还改不改得动字段值
     *
     * <p>🔴 判据写成「<b>是</b> DRAFT」而不是「不是 FINALIZED 且不是 VOIDED」：
     * I30 装上 {@code workflow} 之后会多出 4 个中间状态，
     * 那些状态下报告已经交出去审了，改字段等于在审批人脚下换地板。
     * 后一种写法会把它们默认判成<b>可改</b>（危险方向），
     * 前一种判成<b>不可改</b>（保守方向）—— 而 I30 要放开某个中间状态时，
     * 改这里是<b>显式</b>的，漏改的表现是「改不动」，不是「悄悄改掉了」。
     */
    public boolean editable() {
        return this == DRAFT;
    }

    /**
     * 能不能从本状态迁到 {@code target}
     *
     * <p>🔴 这是 §9.4 纪律 3 那个「唯一入口」的判据部分，
     * 非法迁移抛 {@code ILLEGAL_REPORT_TRANSITION}（{@code 1_042_000_001}），
     * <b>明确报错</b>，不是静默失败、也不是「状态改了但没人审」。
     *
     * <p>🔴 MVP 只有三条边：{@code DRAFT → FINALIZED}（过闸 C）、
     * {@code FINALIZED → DRAFT}（新建版本后回来改）、
     * 以及任意状态 {@code → VOIDED}。
     * I30 的 {@code workflow} 模块用同一套机制<b>注册</b>新的边，
     * 而不是改本方法 —— 按模块装配「边」正是纪律 4 的要求。
     */
    public boolean canTransitionTo(QlzgReportStatusEnum target) {
        if (target == null || this == target) {
            return false;
        }
        if (target == VOIDED) {
            return this != VOIDED;
        }
        if (this == VOIDED) {
            // 🔴 作废是终态：复活一份作废报告等于让「为什么作废」这个审计对象失去意义
            return false;
        }
        return (this == DRAFT && target == FINALIZED) || (this == FINALIZED && target == DRAFT);
    }

}
