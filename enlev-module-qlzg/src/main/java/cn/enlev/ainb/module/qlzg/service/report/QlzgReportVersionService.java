package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionRespVO;

import java.util.List;

/**
 * 报告版本的<b>读侧</b> Service
 *
 * <h3>🔴🔴 本 Service <b>一个写方法都没有</b>，这是刻意的</h3>
 * 定稿之后不改原件，需要改就<b>新建一行</b>（§9.4 纪律 1），
 * 而「新建那一行」的动作属于<b>定稿</b>，住在
 * {@code QlzgReportServiceImpl#writeVersionSnapshot} 里、与状态机在同一个事务中。
 * 把它挪到本 Service 就等于给出一个「不经定稿也能写一版」的入口，
 * 而那一版没有闸 B、没有闸 C、也没有 {@code qlzg_report.current_version_id} 跟着走 ——
 * 一份档案里会出现一行谁都说不清是怎么来的版本。
 * 🔴 所以本 Service 里出现任何一个写方法，都应当被当成缺陷退回。
 *
 * <h3>🔴 红标一律<b>现算</b>，不读 {@code diff_from_prev} 那一列</h3>
 * 那一列在库里恒为 {@code null}：定稿那条写路径刻意不算 diff
 * （理由写在 {@code QlzgReportServiceImpl#writeVersionSnapshot} 的注释里 ——
 * 两版快照都在库里，diff 是纯读侧、任何时候都能补算的东西）。
 * 现算的代价是一次全字段比对（几百格，毫秒级），换来的是
 * 「比对规则改了之后，三年前的两版仍然能按<b>新规则</b>重新比一遍」——
 * 而存下来的 diff 是<b>冻死的</b>：规则一改，新旧两版的红标口径就不一致了。
 *
 * @author 走进新时代
 */
public interface QlzgReportVersionService {

    /**
     * 一份报告的全部版本，按 {@code version_no} <b>降序</b>（最新在前）
     *
     * <p>🔴 不含快照正文（Mapper 显式投影掉了那一列），也不含 {@code diff_from_prev}。
     *
     * <p>🔴 {@code creatorNickname} 由 Controller 批量补：昵称是展示用的、会随人员表漂移，
     * 而 {@code creator}（编号）才是档案意义上认的那个（与 {@code QlzgReviewModeService}
     * 的同一条纪律）。一次 {@code getUserMap} 补完，<b>不</b>逐行查。
     *
     * @param reportId 报告编号
     * @return 一份报告还没有任何版本时返回<b>空清单</b>（草稿报告就是这个状态），
     *         而报告本身不存在时抛 {@code REPORT_NOT_EXISTS}
     */
    List<QlzgReportVersionRespVO> getVersionList(Long reportId);

    /**
     * 某一版与它上一版之间的红标
     *
     * <p>🔴 第 1 版<b>不抛异常</b>，而是返回 {@code firstVersion = true} 且
     * 两个 {@code comparable} 都为 {@code false}、各带一句会被印出来的理由：
     * 「这是第一版，没有可比的上文」与「本版没有变更」在复核人眼里是两个结论，
     * 而后者会让人签一份压根没比对过的字。
     *
     * @param reportId  报告编号
     * @param versionNo 要看的那一版
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         报告不存在时 {@code REPORT_NOT_EXISTS}；
     *         那一版不存在（或它的上一版不存在 —— 版本号连续，缺号就是档案坏了）时
     *         {@code REPORT_VERSION_NOT_EXISTS}
     */
    QlzgReportVersionDiffRespVO getVersionDiff(Long reportId, Integer versionNo);

}
