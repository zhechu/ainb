package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;

/**
 * 闸 C —— {@code DRAFT → FINALIZED} 这条主干边上<b>唯一</b>的复核门禁（§11.9.2.4）
 *
 * <h3>🔴 门禁挂在这条边上，不挂 {@code DRAFT → PENDING_REVIEW}</h3>
 * V4 挂在后者上，而 {@code PENDING_REVIEW} 属于 {@code workflow} 模块 ——
 * 三轮要求 6 把那个模块变成可选之后，{@code REPORT_ONLY} 形态下这个状态<b>压根不存在</b>。
 * 「门禁挂在一个可能被关掉的模块所拥有的状态上，等于门禁本身也可以被关掉，
 * 而且是悄悄地被关掉」：那种形态下报告从 DRAFT 直接归档，
 * 没有一处代码拒绝过它，也没有一行日志说过「闸 C 没跑」。
 * {@code FINALIZED} 是四种形态里唯一都存在的主干状态，所以闸 C 只能挂在这里。
 *
 * <h3>🔴 三档的差别<b>只有</b>「拦不拦」，没有「跑不跑」「记不记」</h3>
 * <table border="1">
 * <caption>三档在闸 C 上各做什么</caption>
 * <tr><th></th><th>ENFORCE</th><th>ADVISORY</th><th>OFF</th></tr>
 * <tr><td>规则执行</td><td>✅ 跑</td><td>✅ <b>照跑</b></td><td>❌ 一次都不跑</td></tr>
 * <tr><td>{@code qlzg_review} 落一行</td><td>✅</td><td>✅</td><td>✅（{@code total_rules = 0}）</td></tr>
 * <tr><td>{@code passed}</td><td>1 或 0</td><td>🔴 <b>照样写 0</b></td><td>🔴 <b>NULL</b></td></tr>
 * <tr><td>{@code run_status}</td><td>OK / FAILED</td><td>OK / FAILED</td><td>SKIPPED</td></tr>
 * <tr><td>BLOCK 未清零 → 拒绝定稿</td><td>✅</td><td>❌ <b>不拦</b></td><td>—（没有清单）</td></tr>
 * <tr><td>{@code run_status = FAILED} → 拒绝定稿</td><td>✅</td><td>❌ 不拦</td><td>—</td></tr>
 * <tr><td>必须已有降级留痕</td><td>—</td><td>—</td><td>✅ {@code requireTraced}</td></tr>
 * </table>
 *
 * <p>🔴🔴 表里最容易写错的两格是 {@code passed}：
 * <b>「passed 是事实，不是许可」</b>。ADVISORY 档下有 12 条 BLOCK 未清零，
 * {@code passed} 就写 0 —— 顺手写成 1 好让状态机过去的话，
 * 30 年后档案里全是「复核通过」，而实际上那 12 条一条都没处置。
 * OFF 档下写 NULL 而不是 0：把 NULL 写成 0 会污染统计，
 * 「本机构复核通过率」的分母里会混进<b>根本没跑过</b>的报告，
 * 而那个数字是要拿去给客户做续约谈判的（§11.14.2）。
 *
 * <p>🔴 「FAILED 那道闸只在 ENFORCE 下拦」也是同一条道理的延伸：
 * ADVISORY 的字面规定是「照跑不拦」（§11.9.2.5 那张表），
 * 于是跑炸了也不拦 —— 但 {@code run_status = FAILED} <b>照样如实写</b>，
 * 报告页显示灰色问号。<b>降级降的是拦截，不是记录。</b>
 *
 * <h3>🔴🔴 落库跑在 {@code REQUIRES_NEW} 里：被拦下的那一次也必须留下档案</h3>
 * 这是本接口<b>最贵</b>的一个决定。定稿入口 {@code finalizeReport} 带
 * {@code @Transactional}，如果落库跟着它一起回滚，那么
 * 「点定稿 → 被 BLOCK 拦下」之后库里<b>一行都没有</b>：
 * <ul>
 * <li>报告页的黄条没有数据来源（§11.9.2.6 第 2 条要求它<b>常驻</b>）；</li>
 * <li>复核工作台打开是空的，技术负责人<b>没有任何一行可以点豁免</b>；</li>
 * <li>于是「逐条豁免 → 再定稿」这条<b>唯一</b>的出路不存在 ——
 *     评估师被送进一条死巷，而报错叫他「逐条处置」。</li>
 * </ul>
 * 🔴 这与 {@code REVIEW_OFF_UNTRACED} 那条「没有出口的巷子」是同一种缺陷，
 * 只是那一处的出口是「去配置页写一行留痕」，这一处的出口是「去工作台点豁免」。
 * 用 {@code REQUIRES_NEW} 之后，被拦下的那次运行<b>已经提交</b>，
 * 黄条有数、工作台有清单、豁免有落脚点。
 *
 * <p>⚠️ 代价要说清楚：一次定稿失败也会在档案里留下一行复核运行。
 * 这<b>不是</b>噪音 —— 那是一次真的发生过的运行，
 * 而 {@code QlzgReviewMapper#selectListByReportId} 的注释本来就承认
 * 「一份报告会有多次运行」。
 *
 * <p>🔴 用 {@code TransactionTemplate} 而不是 {@code @Transactional(REQUIRES_NEW)}：
 * 挂注解的话，「判定」与「落库」必须在<b>两个 Bean</b> 上才能拿到代理边界，
 * 而同一个 Bean 里 {@code this.persist(...)} 不走代理、注解<b>静默失效</b> ——
 * 失效的表现恰好是「被拦下的那次运行没了」，也就是上面那一整段要防的事。
 * {@code TransactionTemplate} 把边界写在代码里，读代码就能看见它包住了哪几步。
 *
 * <h3>🔴 本接口<b>只认</b> {@code qlzg_report.review_mode_effective}，不重新解析三级配置</h3>
 * 那一列在报告创建那一刻就<b>冻结</b>了（{@link QlzgReviewModeResolver}）。
 * 定稿时重新解析的话，机构级配置在「报告创建」与「报告定稿」之间被改过，
 * 这份报告的档位就<b>当场变了</b> —— 而评估师手上的纸质稿、
 * 已渲染的 docx、以及他刚才在工作台上看到的那份清单，都是按<b>旧档位</b>做的。
 * 于是「一份 OFF 档的报告在定稿那一刻突然被 ENFORCE 拦下」，
 * 报错指着 12 条 BLOCK，而他从没见过那个清单。
 * 🔴 撤销只影响<b>之后新建</b>的报告（{@code QlzgWaiveScopeEnum#prospectiveOnly()}），
 * 这条纪律在定稿入口必须同样成立。
 *
 * @author 走进新时代
 */
public interface QlzgReviewGateService {

    /**
     * 跑闸 C：按报告的冻结档位执行 / 跳过机器复核，<b>落库</b>，然后判定拦不拦
     *
     * <p>🔴 本方法<b>有副作用</b>（写 {@code qlzg_review} 一行 +
     * {@code qlzg_review_run} N 行，且那批行在方法返回前<b>已提交</b>），
     * 名字里的 {@code run} 就是为了让这一点看得见。
     * 叫 {@code check} 的话，下一个人会把它挪到某个 {@code if} 里当纯判定用 ——
     * 而「判定」与「落库」一旦分开，被拦下的那次就没有档案了。
     *
     * <p>🔴 调用位置有硬要求：必须在<b>版本快照写入之前</b>、
     * 在<b>全部便宜闸之后</b>。
     * 前者是 {@code QlzgReviewDO#reportVersionId} 上那条纪律
     * （挪到快照之后，「拦」就变成「先放行再记录」）；
     * 后者是因为跑一次规则引擎要装载 16 个根的事实，
     * 而闸 B 那五道（缺 word 文件、{@code compose_stale}、占位符残留、缺值计数、
     * 数值格溯源覆盖率）都是「读一列」或「数一次行数」级别的比较 ——
     * 让一份连文件都没有的报告先跑一遍全部生效规则，
     * 白白多一行复核档案，而它拦下来的原因与复核毫无关系。
     *
     * @param report 报告行。🔴 传<b>行对象</b>而不是 {@code reportId}：
     *               调用方本来就已经把报告读出来了，再按 id 查一次的话，
     *               两次读之间报告可能被改 —— 而判定用的是第二次读的事实、
     *               档案里记的是第一次读的版本号
     * @return 本次那一行 {@code qlzg_review} 的 id。
     *         🔴 <b>三档都返回</b>（OFF 档返回的是那行 {@code SKIPPED} 的 id），
     *         由调用方决定要不要写进 {@code gate_c_bypassed_run_id}：
     *         {@link QlzgReviewModeEnum#bypassesGateC()} 为真才写，
     *         ENFORCE 档要写 {@code null}（理由见
     *         {@code QlzgReportMapper#updateGateCBypassedRunId}）
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         {@link ErrorCodeConstants#REVIEW_OFF_UNTRACED}（OFF 而无留痕）、
     *         {@link ErrorCodeConstants#REVIEW_RUN_FAILED}（ENFORCE 且这次没跑完）、
     *         {@link ErrorCodeConstants#GATE_C_BLOCKED}（ENFORCE 且有未清零 BLOCK）。
     *         🔴 三者抛出时那批复核行<b>都已经在库里</b>
     */
    Long runGateC(QlzgReportDO report);

    /**
     * 本 Service 认不认这个档位 —— 供调用方在<b>调 {@link #runGateC} 之前</b>判
     * 「闸 C 的两道便宜判据（未确认标红）该不该拦」
     *
     * <p>🔴 {@code GATE_C_REDLINE} 与 {@code GATE_C_BLOCKED} 是<b>同一道闸的两半</b>
     * （§16 那张表：「闸 C 提交审核前置（无未确认标红、无未豁免 BLOCK）——
     * 是四道闸里<b>唯一可降级</b>的一道」）。
     * 于是标红那半也必须只在 ENFORCE 下拦：
     * 只降级 BLOCK 那半的话，ADVISORY 档的机构照样定不了稿，
     * 而配置页上明明写着「不拦」—— 他会认为降级功能坏了，
     * 进而要求把整个复核关掉，那恰是降级本来要避免的结果。
     *
     * <p>⚠️ 与它<b>相对</b>的是出稿期那三道闸（word 文件、{@code compose_stale}、
     * 占位符 / 缺值残留）：那三道是<b>闸 B</b>，产品自己的闸，
     * <b>与复核档位无关</b>，三档下一律拦。
     * 把它们一起松掉的后果是一份印着 {@code {{building-area}}} 的法定报告被交出去 ——
     * 那不是「机构选择放宽复核」，那是平台交了一份坏文件。
     *
     * @param report 报告行，读的是它的 {@code review_mode_effective}
     * @return 本次定稿<b>要不要</b>拦人
     */
    boolean blocksOnViolation(QlzgReportDO report);

}
