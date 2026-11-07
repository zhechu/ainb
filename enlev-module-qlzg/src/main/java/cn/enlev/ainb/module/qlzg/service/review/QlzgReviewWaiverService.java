package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 复核降级 / 关闭<b>留痕</b> Service —— {@code qlzg_review_waiver} 的唯一读写入口
 *
 * <h3>🔴🔴 本 Service 归 {@code core}，<b>不许</b>挂复核模块的装配开关</h3>
 * 与 {@code QlzgReviewWaiverMapper} 类注释第一条同一条纪律，这里再钉一次，
 * 因为 Service 是<b>更容易</b>被顺手加门控的那一层（{@code @ConditionalOnProperty}
 * 挂在 {@code @Service} 上看着很自然）：
 * {@code REPORT_ONLY} 退化形态下 {@code review} 模块整个不装配，
 * 而 D17② 仍要求「能记录这个机构没有装 review 模块」这个事实。
 * 加了门控之后那个形态下留痕写不进去，而「写不进去」<b>不报错</b> ——
 * Bean 不存在，调用方要么编译期就没引用它、要么拿到一个空实现，
 * 三年后客户投诉时我们手里那一行是空的，而系统日志干干净净。
 *
 * <h3>🔴 本 Service 只提供<b>新增</b>与「回填三列」，没有编辑与删除</h3>
 * 见 {@code QlzgReviewWaiverMapper} 类注释第三条：{@code reason} 与 {@code ack_text}
 * 是「他<b>当时</b>填的理由原文」与「他<b>当时</b>看到的告知原文」，
 * 改一个字它就不再是原文，而我方在质询现场能说的只有「这是当时的原文」——
 * 一句「这是后来补的」就把整行留痕的证据价值清零。
 * 🔴 而这两列被改是<b>查不出来</b>的：{@code update_time} 会变，
 * 但没有人会去对着一张只增不改的表看 {@code update_time}。
 *
 * <p>所以「恢复档位」不是改那一行，是<b>再插一行</b> + 回填原行三列，
 * 由 {@link #record} 与 {@link #revokeInEffect} 两个方法在调用方的<b>同一个事务</b>里完成。
 *
 * <h3>⚠️ 本接口<b>刻意不暴露</b>三个看起来该暴露的东西</h3>
 * 告知文案、理由最短字数、程序性校验的码 —— 它们分别是
 * {@link QlzgReviewNoticeText#STATUTORY_ACK_TEXT}、
 * {@link QlzgReviewWaiverDO#REASON_MIN_LENGTH} 与
 * {@link QlzgReviewWaiverRecord#proceduralViolation()}，三个都已经是 {@code public}。
 * 在接口上再包一层 {@code default} 方法只会造出第二个名字：
 * 下一个人不知道两个是同一件事，改了一个忘了另一个，
 * 而「界面说至少 10 字、后端却收下了 5 字」正是
 * {@code REASON_MIN_LENGTH} 那条注释点名要防的表现。
 *
 * @author 走进新时代
 */
public interface QlzgReviewWaiverService {

    /**
     * 写一行留痕（{@code rejected = 0}），返回它的 {@code id}
     *
     * <p>🔴 本方法<b>不做</b>程序性校验（{@link QlzgReviewWaiverRecord#proceduralViolation()}），
     * 校验由调用方在<b>开事务之前</b>用 {@link #assertProcedurallyCompleteAndTrace} 做。
     * 分开不是偷懒，是事务边界的硬要求：
     * 被拒的那一行必须<b>活得比外层事务久</b>（拒绝也要留痕），
     * 而写在外层事务里再抛异常的话，它会跟着一起回滚 ——
     * 结果是「有人试图关掉复核」这件事在库里一个字都没留下，
     * 而它恰恰是配置页历史列表里<b>最</b>该看见的一行
     * （{@code QlzgReviewWaiverMapper#selectListByScope} 的注释）。
     *
     * <p>🔴 {@code waived_by} 与 {@code waived_by_role} 由本方法自己取，
     * <b>不接受</b>调用方传：见 {@link QlzgReviewWaiverRecord} 类注释第二条。
     * {@code ack_text} 同样由本方法从 {@link QlzgReviewNoticeText} 取。
     *
     * @param record 一次配置动作的完整描述
     * @return 新行的 {@code id}，即 {@code qlzg_report.review_waiver_id} 要写的那个值
     */
    Long record(QlzgReviewWaiverRecord record);

    /**
     * 程序性校验；不通过则<b>先写一行拒绝留痕、再抛</b>
     *
     * <p>🔴 调用方必须在<b>开事务之前</b>调它，理由见 {@link #record} 的第一段。
     * 于是本方法刻意<b>不带</b> {@code @Transactional} ——
     * 那一次插入走自动提交，抛出去之后它<b>仍然在库里</b>。
     *
     * <p>🔴 名字里的 {@code Trace} 不是修饰语：本方法<b>有副作用</b>。
     * 叫 {@code validate} 的话，下一个人会把它挪进事务里、或者挪到别的校验旁边，
     * 而两种挪法都会让拒绝留痕跟着回滚 —— 那正是
     * 「有人试图关掉复核」这条记录消失的方式，且全程没有报错
     *
     * @param record 一次配置动作的完整描述
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#REVIEW_WAIVER_REASON_REQUIRED} 或
     *         {@link ErrorCodeConstants#REVIEW_WAIVER_ACK_REQUIRED}
     */
    void assertProcedurallyCompleteAndTrace(QlzgReviewWaiverRecord record);

    /**
     * 撤销某一级作用域下<b>当前生效</b>的全部留痕行，返回撤销的行数
     *
     * <p>🔴 「恢复档位」的第②步（第①步是 {@link #record} 插一行恢复行）。
     * 两步必须在调用方的<b>同一个事务</b>里、共用<b>同一个</b>时间戳 ——
     * 各自取一次 {@code now()} 会差几毫秒，于是存在一个瞬间
     * 「旧的降级已到终点、新的恢复还没生效」，
     * 而那一瞬间里创建的报告解析出来的档位<b>无从解释</b>
     * （{@code QlzgReviewWaiverMapper#revoke} 的 {@code effectiveTo} 参数原话）。
     *
     * <p>🔴 撤销<b>全部</b>而不是「最新那一行」：一次变更之后，
     * 同一作用域下<b>至多一行</b>处于生效期，这是
     * {@link QlzgReviewModeResolver} 挑留痕行时依赖的不变量。
     * 只撤最新一行的话，并发提交会留下两行都在生效期内、
     * 而 {@code to_mode} 相反的行，解析器挑哪一行取决于 {@code create_time} 的秒级顺序。
     *
     * <p>🔴 撤销<b>不</b>改任何报告的 {@code review_mode_effective}：
     * 那一列在报告创建那一刻就冻结了，机构级 / 项目级的撤销只影响<b>之后新建</b>的报告
     * （{@link QlzgWaiveScopeEnum#prospectiveOnly()}）。
     * 所以撤销之后<b>仍然</b>会看到「档位是 OFF 的在编报告」，那不是缺陷
     *
     * @param scope      作用域
     * @param scopeRefId 该作用域下的引用编号
     * @param at         生效终点，🔴 与恢复行的 {@code effectiveFrom} 同值
     * @param revokedBy  谁改回来的（{@code user_id}）。🔴 不能与 {@code waived_by} 共用一个取值点：
     *                   两个方向都要落到人，只记降级不记恢复等于只记坏事不记改回来
     * @return 实际撤销的行数，0 = 该作用域下本来就没有生效中的行（首次配置）
     */
    int revokeInEffect(QlzgWaiveScopeEnum scope, Long scopeRefId, LocalDateTime at, Long revokedBy);

    /**
     * 断言这份 OFF 档的报告<b>有</b>留痕，没有就抛 {@code REVIEW_OFF_UNTRACED}
     *
     * <p>🔴 判据是三步，<b>顺序不能换</b>（{@code QlzgReviewWaiverMapper}
     * 里 {@code selectTracedCandidatesByReportId} 的注释逐条记着理由）：
     * <ol>
     * <li>{@code qlzg_report.review_waiver_id} 非空 → 校验那一行；</li>
     * <li>报告级留痕（{@code idx_report(report_id, to_mode)}）；</li>
     * <li>项目级 / 机构级当前生效的 OFF 行。</li>
     * </ol>
     * ②③ 存在的理由是 OFF 可以从上级<b>继承</b>来，
     * 而那两种行的 {@code report_id} 按 DDL 是 NULL，走 {@code idx_report} 查不到。
     * 🔴 I5-c 补上创建时的写入之后 ① 成为主路，但 ②③ <b>不能删</b>：
     * I4 期间产出的那批 OFF 报告永久缺 ①，而它们的定稿同样必须能过。
     *
     * <p>🔴 第 ① 步<b>刻意不查</b> {@link QlzgReviewWaiverDO#inEffect}：
     * 报告创建在机构级 OFF 之下、之后机构恢复了 ENFORCE ——
     * 那份报告的 {@code review_mode_effective} 仍然是 OFF（冻结，撤销只影响新建），
     * 而它引用的那一行已经被回填了 {@code effective_to}。
     * 查生效期的话这份报告<b>永远定不了稿</b>，
     * 报错说「没有留痕」，而明明有一行、且那一行正是授权它的行。
     *
     * @param report 报告行。🔴 传<b>行对象</b>而不是 {@code reportId}：
     *               调用方（定稿入口）本来就已经把报告读出来了，
     *               再按 id 查一次的话，两次读之间报告可能被改
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#REVIEW_OFF_UNTRACED}
     */
    void requireTraced(QlzgReportDO report);

    /**
     * 退化形态（{@code review} 模块<b>没有</b>装配）下的复核档位解析
     *
     * <p>🔴 这个方法住在本接口（{@code core}）而不是 {@code QlzgReviewModeResolver}
     * （{@code review}），因为后者在退化形态下<b>不存在</b> ——
     * 而 D17 ② 要求「关掉复核必须留痕落到签字人」在<b>每一个</b>形态下都成立。
     * 于是「没有复核模块时，这份报告的档位是什么、由哪一行授权」这个答案
     * 必须由一个不跟着 {@code review} 一起消失的 Bean 给出。
     *
     * <p>答案是固定的 {@code (OFF, ORG, 那一行的 id)}：
     * <ul>
     * <li>{@code OFF} —— 机器复核不装配，没有任何规则会跑，
     *     写 {@code ENFORCE} 是一句假话（而 {@code gate_c_bypassed} 会跟着变成 0，
     *     于是定稿时闸 C 会去查一张不存在的 {@code qlzg_review_run}）；</li>
     * <li>{@code ORG} —— 这个决定是<b>机构级</b>的（部署形态是机构买的），
     *     不是某个项目单独调的，也不是平台默认。
     *     🔴 不能写 {@code PLATFORM}：{@link QlzgReviewModeResolution} 的构造器
     *     断言「{@code PLATFORM} 时 {@code waiverId} 必须为 null」，
     *     而这里恰恰<b>有</b>一行留痕要指；写 {@code PLATFORM} 等于宣布
     *     「没有人做过这个决定」，那正是 D17 ② 要防的状态。</li>
     * </ul>
     *
     * <p>🔴 找不到那一行时<b>抛</b>（{@link ErrorCodeConstants#DEGRADED_REVIEW_WAIVER_MISSING}），
     * 不退化成 {@code (OFF, PLATFORM, null)}：后者能让报告照常创建，
     * 表现是「一切正常」，而三年后 {@code qlzg_report.review_waiver_id} 是空的、
     * {@code requireTraced} 在定稿那一刻才抛 —— 那时报告已经写了一半，
     * 评估师拿到的是「定稿失败：没有留痕」，而真正的原因是<b>部署当天少跑了一个脚本</b>。
     * 在创建报告这一刻就抛，报错指着部署，排查方向是对的
     *
     * @return 档位解析结果，{@code mode} 恒为 {@link QlzgReviewModeEnum#OFF}、
     *         {@code source} 恒为 {@link QlzgReviewModeSourceEnum#ORG}、{@code waiverId} 非空
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#DEGRADED_REVIEW_WAIVER_MISSING}
     */
    QlzgReviewModeResolution resolveDegradedReviewMode();

    /**
     * 退化形态下，为<b>一个法定评估项目</b>写一行 PROJECT 级的知情确认留痕，返回它的 {@code id}
     *
     * <p>🔴 这一行<b>不是一次档位变更</b>，而是一次<b>告知确认</b>：
     * 退化形态下没有配置页、没有 {@code PUT /qlzg/review/config/project} 这个端点，
     * 谁都没有「把档位从 ENFORCE 改成 OFF」—— 档位从上线那一刻起就是 OFF。
     * 所以 {@code from_mode} 与 {@code to_mode} <b>同为 {@code OFF}</b>，
     * 这不是笔误：写 {@code ENFORCE → OFF} 会在档案里造出一个从来没发生过的动作，
     * 而 {@code QlzgReviewModeResolver} 挑留痕行靠的正是「{@code to_mode = OFF} 且在生效期」，
     * 与本行 {@code from_mode} 写什么无关。
     *
     * <p>🔴 {@code ack_text} 取 {@link QlzgReviewNoticeText#DEGRADED_STATUTORY_ACK_TEXT}，
     * <b>不是</b> {@code STATUTORY_ACK_TEXT}；两份文案差在哪、为什么不能复用，
     * 写在前者的 javadoc 里。取值点仍然只有后端这一处，
     * {@code QlzgProjectSaveReqVO} 上只有一个布尔 {@code statutoryAcknowledged}。
     *
     * <p>🔴 为什么落在 <b>PROJECT</b> 级而不是复用部署脚本写的那一行 ORG 级：
     * ORG 那一行记的是「<b>机构</b>买了一个没有复核模块的形态」，
     * 由实施人员在部署当天写下，{@code waived_by} 是他；
     * 而 D17 ⑦ 要的是「<b>这个人</b>在承接<b>这一个</b>法定项目时看到过告知」。
     * 两者是不同的主体、不同的时刻、不同的问题。
     * ⚠️ 于是报告上 {@code review_waiver_id} 指向的仍然是 ORG 那一行
     * （{@link #resolveDegradedReviewMode} 只查 ORG，测试 #32 ③ 逐字要求这一点），
     * 本行<b>不参与</b>档位解析 —— 它出现在
     * {@link #getWaiverChain} 的 PROJECT 那一段里，也就是项目页的「变更记录」抽屉
     *
     * @param projectId 项目编号（{@code qlzg_project.id}）
     * @return 新行的 {@code id}
     */
    Long recordDegradedStatutoryAck(Long projectId);

    /**
     * 某一级作用域的全部留痕，新的在前
     *
     * <p>🔴 <b>不</b>过滤 {@code rejected}：拒绝也要留痕，
     * 配置页的历史列表要显示「有一次尝试被程序性拒绝」——
     * 那正是「有人在赶稿时想关掉复核」的记录，
     * 而它比一次成功的降级<b>更</b>值得看见。
     * 需要「只看成功的行」的调用方自己在内存里用
     * {@link QlzgReviewWaiverDO#procedurallyRejected()} 过滤
     *
     * @param scope      作用域
     * @param scopeRefId 该作用域下的引用编号
     * @return 留痕行；没有则返回<b>空列表</b>（不是 {@code null}）
     */
    List<QlzgReviewWaiverDO> getWaiverList(QlzgWaiveScopeEnum scope, Long scopeRefId);

    /**
     * 一份报告 / 一个项目相关的<b>整条</b>变更链，分三段返回
     *
     * <p>🔴 §11.9.2.6 第 4 条要求 OFF 档的报告页顶部常驻灰条，
     * 并带一个「查看变更记录」的链接。点进去要能看见<b>三段</b>，
     * 因为一份报告的档位是三级解析出来的，只看报告级会显示成「没有人改过」——
     * 而灰条上明明写着「本机构已关闭机器复核（张三，2026-03-14）」。
     * 两处对不上的表现是用户以为界面在胡说。
     *
     * <p>⚠️ 三段<b>各自</b>是「新的在前」，段与段之间不合并排序：
     * 合并排序需要比较不同作用域的时间戳，而读的人关心的是
     * 「机构什么时候关的、这个项目什么时候又单独调过」，分段展示恰好就是那个问题
     *
     * @param reportId  报告编号，🔴 <b>可为 null</b>：项目级页面也会调本方法，
     *                  那时还没有报告
     * @param projectId 项目编号，🔴 <b>可为 null</b>：机构内控配置页只调 ORG 那一段
     * @return 三段留痕，缺哪段就是空列表（<b>不是</b> {@code null}）
     */
    QlzgReviewWaiverChain getWaiverChain(Long reportId, Long projectId);

    /**
     * 当前机构（ORG 作用域）的留痕，等价于
     * {@code getWaiverList(ORG, 当前 tenantId)}
     *
     * <p>🔴 单独开一个方法是为了让 {@code tenantId} <b>只在服务端取一次</b>：
     * 让调用方自己传 {@code scopeRefId} 的话，控制器就要暴露一个
     * 「按任意 tenantId 查留痕」的入参 —— 而 {@code ?tenantId=0}
     * 就成了「读别家机构『张三决定关闭复核』那一行」，
     * 于是<b>别人的决定成了我方的抗辩基础</b>
     * （{@code QlzgReviewWaiverMapper} 类注释第二条）
     */
    List<QlzgReviewWaiverDO> getOrgWaiverList();

}
