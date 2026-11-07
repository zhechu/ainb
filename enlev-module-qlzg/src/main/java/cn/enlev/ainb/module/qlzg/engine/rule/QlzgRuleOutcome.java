package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;

/**
 * 一条规则在一次复核运行里的<b>结局</b> —— {@code qlzg_review_run} 一行的引擎侧形状
 *
 * <h3>🔴 三种结局，不是两种</h3>
 * {@link #hit} / {@link #pass} / {@link #error}。
 * 把 {@code error} 折进前两种的任何一种都是一次事故：
 * <ul>
 * <li>折进 {@code pass}：一条查不到事实的规则判成通过，而通过会被归档 30 年
 *     （{@code QlzgReviewRunDO#errorMsg} 上那条纪律的原话）；</li>
 * <li>折进 {@code hit}：{@code signs.signerCount} 这类缺数据的事实会让 R13 恒命中 BLOCK，
 *     I5 上线当天每份报告都定不了稿，报错说「签名人数不足 2」，
 *     而签章模块要到 I30 才存在 —— 排查的人会先去查签名数据。</li>
 * </ul>
 * 🔴 所以 {@code error} 是<b>第一等</b>结局：它写 {@code hit = 0}（我们<b>不知道</b>它会不会命中，
 * 而写 1 等于凭空造一个最坏的结论），同时写 {@code errorMsg}，
 * 并由 {@link QlzgRuleRunner} 把整个运行头置成 {@code run_status = FAILED}。
 *
 * <h3>⚠️ {@code hit = 0} 在 {@code error} 上<b>不是</b>漏洞</h3>
 * 乍看「炸了却不拦」像是一条绕过闸 C 的路：一条 BLOCK 规则求值失败，
 * {@code hit = 0}，于是 {@code blockCountUnwaived} 数不到它，闸 C 放行。
 * 🔴 拦它的是<b>另一道闸</b>：{@code run_status != OK} 在定稿入口上排在 BLOCK 计数<b>之前</b>
 * （{@link cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum} 类注释点名要求）。
 * 两道闸各管一件事：BLOCK 计数管「有没有问题」，run_status 管「这次判定完不完整」。
 * 合并成一个判据（比如「error 也算 BLOCK」）会让 {@code block_count} 这个数
 * 与命中清单的条数对不上 —— 界面上写「3 个阻断项」而清单里只有 2 行，
 * 第三个是灰问号，用户会当成前端算错了。
 *
 * @param ruleCode    规则码，落 {@code qlzg_review_run.rule_code}
 * @param severity    严重度<b>快照</b>（不是规则行上的定义 —— 规则后来改了严重度，
 *                    历史命中记录仍要能自解释）
 * @param hit         是否命中。{@code error} 时恒为 {@code false}
 * @param errored     本条是否求值失败
 * @param errorMsg    失败原因原文，{@code errored = false} 时恒为 {@code null}
 * @param hitDetail   判定明细 JSON：本次用到的每一个事实值与每一个 {@code p.*} 阈值
 * @param sectionCode 章节锚点，仅 {@code target_kind = SECTION} 时非空
 * @param fieldKey    字段锚点，仅 {@code target_kind = FIELD} 时非空
 * @param message     命中信息（模板渲染后），未命中时为 {@code null}
 * @param suggestion  修改建议（模板渲染后），未命中时为 {@code null}
 * @author 走进新时代
 */
public record QlzgRuleOutcome(String ruleCode,
                              QlzgRuleSeverityEnum severity,
                              boolean hit,
                              boolean errored,
                              String errorMsg,
                              String hitDetail,
                              String sectionCode,
                              String fieldKey,
                              String message,
                              String suggestion) {

    /**
     * 命中
     *
     * <p>⚠️ {@code anchorMissing} 由 {@link QlzgRuleRunner} 判完之后才决定要不要落这一行 ——
     * 本工厂<b>不</b>校验锚点：一条 {@code FIELD} 类规则命中而 {@code fieldKey} 为空是
     * <b>数据缺陷</b>而不是「不该落库」（{@link cn.enlev.ainb.module.qlzg.enums.QlzgRuleTargetKindEnum#requiresAnchor()}
     * 的注释定了口径：照常落库，但在 {@code hitDetail} 里记一句「锚点缺失」，
     * 让工作台把定位按钮显示成不可点）。
     * 拦下这一行的后果是评估师看见「0 个阻断项」，而真相是有一个问题没被报出来。
     */
    public static QlzgRuleOutcome hit(String ruleCode,
                                      QlzgRuleSeverityEnum severity,
                                      String hitDetail,
                                      String sectionCode,
                                      String fieldKey,
                                      String message,
                                      String suggestion) {
        return new QlzgRuleOutcome(ruleCode, severity, true, false, null,
                hitDetail, sectionCode, fieldKey, message, suggestion);
    }

    /**
     * 未命中（规则跑完了，判定结果是「没问题」）
     *
     * <p>🔴 {@code message} / {@code suggestion} 一律 {@code null}：
     * 未命中的行在工作台上显示成一条绿勾，那两句文案是「出了什么事、怎么改」，
     * 给一条没出事的规则渲染它们，界面上会出现一句
     * 「报告编号与机构制度不符」挂在绿色对勾后面 —— 而 {@code message_template}
     * 本来就是按「命中时才读」写的，里面没有「未命中」的措辞。
     *
     * <p>⚠️ {@code hitDetail} 仍然<b>要给</b>：档案要回答的不只是「有没有问题」，
     * 还有「当时是按什么数判的」。一条 R09（偏差率 ≤ 0.20）未命中，
     * 30 年后要能看出当时的偏差率是 0.03 还是 0.19 —— 后者意味着换一个案例就可能翻。
     */
    public static QlzgRuleOutcome pass(String ruleCode,
                                       QlzgRuleSeverityEnum severity,
                                       String hitDetail) {
        return new QlzgRuleOutcome(ruleCode, severity, false, false, null,
                hitDetail, null, null, null, null);
    }

    /**
     * 求值失败
     *
     * <p>🔴 {@code hitDetail} 仍然要给，且给的是<b>已经取到的那部分</b>事实值：
     * 「这条规则炸在哪个事实上」这个问题，光有 {@code errorMsg} 里的变量名还不够 ——
     * 排查的人要看见同一份 env 里<b>相邻</b>的那几个事实是什么值，
     * 才能判断是 loader 少声明了一个键，还是那一整根都没供上。
     *
     * @param errorMsg 失败原因<b>原文</b>（缺哪个事实名 / aviator 异常文案），
     *                 🔴 不要编成错误码：aviator 的文案里已经带着变量名，
     *                 那正是排查的人要看的东西
     */
    public static QlzgRuleOutcome error(String ruleCode,
                                        QlzgRuleSeverityEnum severity,
                                        String errorMsg,
                                        String hitDetail) {
        return new QlzgRuleOutcome(ruleCode, severity, false, true, errorMsg,
                hitDetail, null, null, null, null);
    }

    /**
     * 落库时 {@code hit} 列的值
     *
     * <p>⚠️ 单独给一个方法而不是让调用方写 {@code hit ? 1 : 0}：
     * 那一列是 {@code tinyint NOT NULL}，写错成 {@code null} 会撞默认值 0，
     * 于是「命中」静默变成「未命中」—— 一次复核少报一个 BLOCK，全程无异常。
     */
    public int hitFlag() {
        return hit ? 1 : 0;
    }

}
