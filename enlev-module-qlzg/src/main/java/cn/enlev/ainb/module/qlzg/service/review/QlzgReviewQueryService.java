package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewWorkbenchRespVO;

/**
 * 复核工作台<b>读</b>侧 Service（I5-e）
 *
 * <h3>🔴 与 {@link QlzgReviewRunService}（写侧）分开，不是凑对称</h3>
 * 写侧那两个方法（豁免 / 撤销）各自带着一条<b>身份</b>校验
 * （承办评估师本人不得豁免自己那份报告上的命中），
 * 而读侧一条都不该有：一份报告的复核结论对<b>本机构每一个登录用户</b>都是可见的 ——
 * 报告页那条常驻黄条就是给评估师看的，而黄条上那个链接点开就是这一屏。
 * 把两侧放在一个 Service 里的后果是：下一个人加第三个写方法时，
 * 会顺手把「读也要校验身份」当成这个类的既有约定抄一遍，
 * 于是评估师打不开自己那份报告的黄条链接 ——
 * 全程 HTTP 200、后端日志干净，只有用户看见一条写着「3 条 BLOCK」却点不进去的黄条。
 *
 * <h3>🔴 本 Service <b>不重跑</b>规则引擎</h3>
 * 它只读已经落库的行。「预览一次复核」是 {@code QlzgReviewEngine#preview} 的事，
 * 由报告作业台触发；工作台是<b>处置页</b>，处置的对象必须是<b>已经存在</b>的那一批行 ——
 * 否则技术负责人豁免的是「刚刚又跑出来的一批新行」，
 * 而 {@code qlzg_review_run.id} 每次运行都不同，他上一次点的豁免全部作废，
 * 界面却不报错（那一批新行本来就是未豁免的）。
 * 🔴 「重跑」这个动作在本模块只有一个入口：定稿
 * （{@code QlzgReviewGateService#runGateC}，§9.4 纪律 3）。
 *
 * <h3>🔴 工作台那一次调用把整屏的数据取全，不多不少</h3>
 * 三个查询：报告一行、这份报告的历次运行头、最新那一次的明细。
 * 🔴 「最新一次」<b>不</b>单独查（{@code selectLatestByReportId}），
 * 而是取历次清单的第一行 —— 两个 Mapper 方法的排序子句逐字相同，
 * 而分两次查的话中间可能插进一次新的运行，
 * 于是「运行头」与「明细清单」指向两次不同的运行，
 * 用户看到的是黄条上的条数与清单里的行数对不上。
 *
 * <p>⚠️ 黄条走的是另一个方法（{@link #getLatestReview}），
 * 因为它<b>常驻</b>、调用频率差一个量级，理由写在那个方法上。
 *
 * @author 走进新时代
 */
public interface QlzgReviewQueryService {

    /**
     * 报告页那条<b>常驻黄条 / 灰条</b>的数据（§11.9.2.6 第 2、4 条）
     *
     * <p>🔴 与 {@link #getWorkbench} 分开，理由是<b>调用频率</b>差一个量级：
     * 黄条在报告页上<b>常驻</b>，每打开一次报告就要读一次；
     * 工作台是点开黄条之后才进的<b>处置页</b>。
     * 让黄条去调 {@code getWorkbench} 的话，每次进报告页都要取回 48 行明细
     * 连同每一行的 {@code hit_detail}（一段任意 JSON），
     * 而它要显示的只是「3 条 BLOCK 未清零」这一个数 ——
     * 十几 KB 的响应换一个整数，且报告页是评估师<b>边写边改</b>时反复刷新的那一屏。
     *
     * <p>🔴 两个方法<b>共用</b>同一份装配与同一个未清零数的算法，
     * 所以黄条上的数与工作台清单里的行数必然对得上。
     * 分两处各算一遍的话，漂开的表现正是「黄条说 3 条、清单里 5 行」，
     * 而用户无从判断是哪一边错了。
     *
     * @param reportId 报告编号
     * @return 最新一次运行的运行头；🔴 {@code null} = 这份报告<b>从来没被复核过</b>
     *         （合法状态，不是错误）。此时报告页<b>不该</b>显示黄条也不该显示灰条 ——
     *         一条写着「0 条问题」的黄条会被读成「查过了，没问题」，
     *         而真相是一行都没查。
     *         ⚠️ 这一路上 {@code triggeredByNickname} 恒为 null，Controller 也<b>不</b>补：
     *         黄条上没有人名的位置，而它是报告页最热的一个请求
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException {@code REPORT_NOT_EXISTS}
     */
    QlzgReviewRespVO getLatestReview(Long reportId);

    /**
     * 一份报告的复核工作台（整屏）
     *
     * <p>🔴 报告不存在时抛 {@code REPORT_NOT_EXISTS}；
     * 而「这份报告<b>从来没被复核过</b>」<b>不是</b>错误 ——
     * 返回的 {@code latest} 为 null、{@code runs} 为空清单
     * （一份刚建出来还没点过定稿的 DRAFT 就是这样，
     * 两种空态的区别见 {@code QlzgReviewWorkbenchRespVO} 类注释第四段）
     *
     * <p>⚠️ 返回的 VO 里 {@code waivedByNickname} 与 {@code triggeredByNickname} 一律为 null，
     * 由 Controller 一次 {@code getUserMap} 批量补（昵称会随人员表漂移，不是档案事实，
     * 与本模块其余 Service / Controller 的分工一致）
     *
     * @param reportId 报告编号
     * @return 不为 null
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException {@code REPORT_NOT_EXISTS}
     */
    QlzgReviewWorkbenchRespVO getWorkbench(Long reportId);

}
