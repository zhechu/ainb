package cn.enlev.ainb.module.qlzg.service.phrase;

import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;

import java.util.List;

/**
 * 话术库 Service —— M0 唯一能替代「AI 写段落」的东西
 *
 * <h3>🔴 本接口<b>刻意不含</b>「把话术插进报告」这个动作</h3>
 * 只到 {@link #renderForReport} 为止：给出替换好的正文、取不到值就拒绝。
 * 真正写 {@code qlzg_report_field} 那一行（{@code source_type=PHRASE}、
 * {@code source_ref_id}、{@code placeholder}、{@code sort}、溯源）归 I4-d 的成文引擎，
 * 因为它要同时知道模板的占位符清单与本节的既有行 —— 在这儿再实现一遍，
 * I4-d 落地时就会有两处「怎么装配一个报告字段」的真相。
 * 调完 {@link #renderForReport} 之后<b>必须</b>调 {@link #markUsed}，
 * 这一对是 I4-d 的义务（{@code usage_count} 的语义是「被插入过一份报告」，
 * 只渲染不插入不该计数）。
 *
 * <h3>🔴 三条写路径纪律，全部来自 {@code QlzgPhraseMapper} 与 {@code QlzgPhraseDO} 的注释</h3>
 * <ol>
 * <li><b>平台行不可改</b>：{@code markReviewed} / {@code updateContentAndResetReview}
 *     刻意不关租户拦截，对 {@code tenant_id = 0} 的行恒返回 0。
 *     Service 要把那个 0 翻译成 {@code PHRASE_PLATFORM_ROW_IMMUTABLE}，
 *     不能原样返回「保存成功、改了 0 行」；</li>
 * <li><b>改正文必复位审核状态</b>，而且<b>三条</b>写入列都要 ——
 *     走 {@code updateContentAndResetReview} 的（{@code content}）由 Mapper 原子地做，
 *     走 {@code updateById(entity)} 的（{@code trigger_expr} / {@code score_base} /
 *     {@code placeholders} / {@code clause_ref}）由本 Service 显式置回 {@code DRAFT}；</li>
 * <li><b>{@code tenant_id} 与 {@code org_id} 一起派生</b>，不接受各自独立提交。</li>
 * </ol>
 *
 * @author 走进新时代
 */
public interface QlzgPhraseService {

    /**
     * 候选列表的一条：话术本身 + 打分结果
     *
     * <p>🔴 两份都返回，<b>不</b>把 {@code Scored} 摊平成一个 VO：
     * 右栏要显示正文摘要与条款号（在 DO 上），也要显示「因为：…」（在 {@code Scored} 上），
     * 摊平之后「分数怎么来的」与「这段话术是什么」就混在同一个对象里，
     * 而下一个人加字段时分不清哪一侧是<b>算出来的</b>、哪一侧是<b>库里的</b>。
     */
    record Candidate(QlzgPhraseDO phrase, QlzgPhraseScoring.Scored scored) {
    }

    /**
     * 一次渲染的结果
     *
     * @param content  替换好的正文，可以直接作为报告字段的值
     * @param warnings 🔴 非空表示正文里有<b>原样保留</b>的 {@code {{...}}} 或结构不对的花括号。
     *                 不抛错是因为这两类不是「事实缺失」，但它们<b>会</b>在报告里印出字面量，
     *                 所以调用方要在界面上说出来，不能静默插进去
     */
    record Rendered(String content, List<String> warnings) {
    }

    /**
     * 报告编辑器右栏的候选话术，已按 §11.6.2 的六项公式排好序
     *
     * @param reportId    报告编号；品类与标的属性都从它推出来
     * @param sectionCode 当前所在章节，可空（可空时<b>只</b>返回通用话术，
     *                    理由见 {@code QlzgPhraseMapper#selectCandidateList}）
     */
    List<Candidate> getCandidateList(Long reportId, String sectionCode);

    /**
     * 把一条话术渲染成可以直接进报告正文的文字
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         话术不存在 / 未通过审核（{@code PHRASE_NOT_APPROVED}）/
     *         有占位符在报告字段与标的属性两处都取不到值
     *         （{@code PHRASE_PLACEHOLDER_UNRESOLVED}）
     */
    Rendered renderForReport(Long phraseId, Long reportId);

    /**
     * 话术库管理页的列表 —— <b>不</b>过滤审核状态
     *
     * <p>🔴 与 {@link #getCandidateList} 的这一条差别，就是
     * 「未审核文本能不能被一键插进法定报告」的全部防线，见 Mapper 类注释。
     */
    List<QlzgPhraseDO> getLibraryList(String categoryCode, String sectionCode);

    QlzgPhraseDO getPhrase(Long id);

    Long createPhrase(QlzgPhraseSaveReqVO reqVO);

    void updatePhrase(QlzgPhraseSaveReqVO reqVO);

    /**
     * 只改正文 —— 走 {@code updateContentAndResetReview}，审核状态由 Mapper 原子地打回草稿
     *
     * <p>🔴 与 {@link #updatePhrase} 分开，<b>不</b>合并成一个「有哪个字段就改哪个」的方法：
     * 复位审核状态必须是这个动作的<b>副作用</b>而不是调用方要记得做的事。
     */
    void updateContent(Long id, String content);

    /**
     * 把一条话术<b>复制</b>成机构自有的一份，返回新编号
     *
     * <h3>🔴 这一条不是便利功能，是平台种子唯一的活路</h3>
     * 三个事实相乘：① 56 条平台种子一律以 {@code DRAFT} 出厂
     * （§16.4 第 1 条：话术库种子「没有一条能由 AI 独立确定」，
     * 而 {@code QlzgPhraseMapper#markReviewed} 结构上禁止无审核人 / 审核时间地写 {@code APPROVED}）；
     * ② 平台行对机构<b>不可改、不可审</b>（{@code tenant_id = 0}，租户拦截器就是那堵墙，
     * §11.17.10 保留的路径是<b>复制</b>）；③ 候选列表那道 SQL 闸只取 {@code APPROVED}。
     *
     * <p>没有本方法的话，①②③ 相乘的结论是：<b>每一个机构的候选面板恒空</b>，
     * 而它 HTTP 200、日志干净，且「空」与「机构没配话术」在界面上长得一模一样。
     * 有了它，路径是「复制 → 那份是机构自有的草稿 → 机构的技术负责人审它 → 进候选」，
     * 每一步都有人负责，也每一步都能走通。
     *
     * <p>🔴 复制出来的一律是 {@code DRAFT} + {@code MANUAL} + {@code usage_count = 0}
     * + {@code org_id = 当前机构}，<b>不</b>继承原行的审核状态与命中次数：
     * 继承审核状态等于让机构自己批准一段它没写过的文字（那道闸就白设了）；
     * 继承命中次数等于把别的机构的使用频次算进本机构的排序
     * （{@code ln(usage_count+1)×3} 那一项的语义是「<b>本机构</b>用得多」，
     * 设计原则 #12 的私有数据优先，掺进别人的数就不再是私有数据了）。
     *
     * @param phraseId 被复制的话术编号，平台行与机构行都可以复制
     * @return 新话术的编号
     */
    Long copyToOrg(Long phraseId);

    /**
     * 审核：批准 / 驳回 / 打回草稿
     *
     * <p>🔴 批准时审核人取当前登录用户、审核时间取当前时刻，<b>不</b>收参数 ——
     * 收了就等于允许「把三年前张三的批准记到这条话术上」，
     * 而 {@code reviewed_by} 是质询现场「这段免责声明是谁批的」唯一的答案。
     *
     * <p>🔴 <b>平台行不能由机构审</b>（{@code PHRASE_PLATFORM_REVIEW_FORBIDDEN}），
     * 出路是 {@link #copyToOrg}。理由见那条方法的注释。
     */
    void reviewPhrase(Long id, String reviewStatus);

    /**
     * 删除一条<b>从没被用过</b>的话术
     *
     * <p>🔴 {@code usage_count > 0} 时拒绝（{@code PHRASE_DELETE_USED_FORBIDDEN}）：
     * 历史报告的 {@code qlzg_report_field.source_ref_id} 指着它，
     * 删掉之后那条溯源查不到原文，而报告是 30 年档案。
     * 要让它不再出现在候选里，正确动作是<b>驳回审核</b>（{@link #reviewPhrase}）——
     * 驳回是留痕，删除是毁证。
     */
    void deletePhrase(Long id);

    /**
     * 命中次数 +1
     *
     * <p>🔴 「命中」= <b>被插入过一份报告</b>，不是「在候选列表里被看见过」。
     * 计在后者的话，一条排第一但从没被用的话术会一直排第一，那是自我强化。
     */
    void markUsed(Long phraseId);

}
