package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;

/**
 * BLOCK 逐条<b>豁免</b> Service —— §11.9.1 纪律 4 的那条设计好的放行路径
 *
 * <h3>🔴 本 Service 是「被闸 C 拦下之后」的<b>唯一</b>出路</h3>
 * 闸 C 在 ENFORCE 档下拦下一份有未清零 BLOCK 的报告之后，评估师只有两条路：
 * 改数据让规则不再命中，或者请技术负责人<b>逐条豁免</b>。
 * 于是本 Service 的两个方法与 {@code QlzgReviewGateService} 的
 * {@code REQUIRES_NEW} 是一对：<b>被拦下的那次运行必须已经提交</b>，
 * 否则这里没有任何一行可以豁免，而报错正叫他「逐条处置」——
 * 一条没有出口的巷子（{@code QlzgReviewGateService} 类注释第三条）
 *
 * <h3>🔴 只有两个方法：豁免与撤销。<b>没有</b>编辑</h3>
 * {@code waive_reason} 是「他<b>当时</b>写的理由原文」，与
 * {@code qlzg_review_waiver.reason} 同一条纪律（那张表也是只增不改）。
 * 改一个字它就不再是原文，而我方在质询现场能说的只有「这是当时的原文」。
 * 于是「改写理由」的形状是<b>先撤销、再重新豁免</b> ——
 * 三步在库里各留一行痕迹（{@code waived = 1} → {@code waived = 0} 但两列保留 → 新的 {@code waived = 1}），
 * 而「先放行、后收回、又放行」与「一次放行」是两件<b>不同</b>的事，
 * 30 年后要能分辨。
 *
 * <p>🔴 撤销<b>刻意保留</b> {@code waived_by} 与 {@code waive_reason}
 * （{@code QlzgReviewRunMapper#revokeWaived}）：清空那两列等于销毁一段留痕，
 * 而撤销豁免恰恰是最该留下痕迹的动作之一。
 * 保留之后这一行按 {@link QlzgReviewRunDO#waivedProperly()} 判<b>不算</b>豁免
 * （因为 {@code waived = 0}），于是它重新计进闸 C —— 判据与留痕两不耽误。
 *
 * <h3>🔴 权限点<b>不足以</b>代替「承办评估师本人不得豁免」这道校验</h3>
 * 一个人可以同时持有「技术负责人」角色与某个项目的承办评估师身份
 * （{@code QlzgWaiveScopeEnum#checkableAgainstProjectAppraisers()} 的注释明确承认这种重叠）。
 * 此时 {@code qlzg:review:waive} 校验通过，而放行的正是<b>他自己做的那份报告</b> ——
 * 责任落到人（《资产评估法》第二十六条）就此空转，且全程 200 无异常。
 * 详见 {@link ErrorCodeConstants#REVIEW_RUN_WAIVE_BY_APPRAISER}
 *
 * @author 走进新时代
 */
public interface QlzgReviewRunService {

    /**
     * 豁免一条 BLOCK 命中 —— 🔴 三列（{@code waived} / {@code waived_by} / {@code waive_reason}）
     * 在<b>同一条 UPDATE</b> 里一起写
     *
     * <p>🔴 {@code waived_by} 由本方法自己从登录上下文取，<b>不接受</b>调用方传：
     * 那一列是责任落点，接受入参就等于允许「替别人签一个字」，
     * 而它在档案里与本人签的<b>长得一模一样</b>
     *
     * <p>🔴 校验顺序是<b>授权在前、输入在后</b>：承办评估师本人那一道排在理由长度之前。
     * 反过来的话他先收到「理由不够长」、补完了再撞一堵墙 ——
     * 两次往返，而第二次那句才是他<b>改不了</b>的（他的身份不是输入）
     *
     * @param runId  {@code qlzg_review_run.id}
     * @param reason 豁免理由原文，🔴 非空白、≥ {@code QlzgReviewWaiverDO#REASON_MIN_LENGTH} 字、
     *               ≤ {@code QlzgReviewWaiverDO#REASON_MAX_LENGTH} 字（= 列宽）。
     *               存的是<b>trim 之后</b>的原文，不改写、不截断。
     *               🔴 上下限<b>都刻意不写在 VO 的 Bean Validation 上</b>：
     *               那样它们会在进 Controller 之前就把请求打回去，
     *               于是「授权在前」那道校验对写错字数的人永远轮不到
     *               （{@code QlzgReviewWaiverDO#REASON_MAX_LENGTH} 的注释）
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#REVIEW_RUN_ROW_NOT_EXISTS}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_WAIVE_BY_APPRAISER}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_NOT_HIT}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_WAIVE_NOT_BLOCK}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_ALREADY_WAIVED}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_WAIVE_REASON_REQUIRED}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_WAIVE_REASON_TOO_LONG}
     */
    void waiveBlock(Long runId, String reason);

    /**
     * 撤销一次豁免，把那条 BLOCK 重新计回闸 C
     *
     * <p>🔴 判据是 {@code waived = 1}，<b>不是</b> {@link QlzgReviewRunDO#waivedProperly()}：
     * 一行 {@code waived = 1} 而理由是空的<b>坏行</b>（三列没在同一条语句里写出来的历史遗留）
     * 按后者判「不算豁免」，于是它在界面上显示成已豁免、闸 C 却不认，
     * 而<b>撤销</b>正是修好它的唯一手段 —— 用 {@code waivedProperly()} 当判据的话
     * 这行永远撤不掉，用户看到的就是一个自己解释不了的矛盾
     *
     * <p>⚠️ 本方法<b>不做</b>「承办评估师本人」那道校验：
     * 撤销是把闸<b>收紧</b>，与「放行自己做的东西」是相反方向的动作，
     * 拦它只会挡住一次合法的自我纠正。
     * 🔴 但也因此它<b>不能</b>被当成「改理由」用：撤销之后再豁免走的仍是
     * {@link #waiveBlock}，那道校验照做
     *
     * <p>🔴 报告已 {@code FINALIZED} 时<b>照样允许</b>撤销，且不改报告状态：
     * 那一版已经交出去了，撤销不会把它收回来（{@code QlzgReviewDO#getPassed()} 上
     * 「passed 是历史事实」那条纪律）。允许的理由是它有一条实际出路 ——
     * {@code reopenForRevision}（退回修订）→ 改 → 重新定稿，
     * 而重新定稿会重跑一次闸 C、此时那条 BLOCK 已经重新计入。
     * 禁掉的话技术负责人发现「当年那条放行是错的」之后<b>什么都做不了</b>
     *
     * @param runId {@code qlzg_review_run.id}
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#REVIEW_RUN_ROW_NOT_EXISTS}、
     *         {@link ErrorCodeConstants#REVIEW_RUN_NOT_WAIVED}
     */
    void revokeWaiver(Long runId);

}
