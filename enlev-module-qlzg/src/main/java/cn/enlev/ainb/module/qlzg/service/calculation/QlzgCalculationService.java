package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationDetailRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRunReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalculationRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;

import java.util.Collection;
import java.util.List;

/**
 * 测算 Service —— 管事务边界与写库；算式一律交给 {@link QlzgCalcEngineService}
 *
 * <h3>🔴 「终选」就是「发起一次比较法测算」，两者不是两个动作</h3>
 * §11.4.1 说 {@code CalcContext.caseSet} 是「已终选的可比案例」，
 * 也就是终选<b>先于</b>测算；而 {@code qlzg_case_match.calculation_id} 是 {@code NOT NULL}
 * （脚本 03），也就是终选记录<b>必须</b>挂在一次测算上。两句看起来互斥，
 * 实际的形状是：评估师在召回面板上勾好几条案例、点「用这 N 条案例测算」——
 * 这<b>一个</b>动作在服务端展开成「建测算行 → 写终选行 → 冻口径 → 跑引擎」。
 * 所以本接口<b>没有</b>单独的 {@code selectCases(...)} 方法：
 * 一个不建测算行的终选接口写不出 {@code case_match} 行，
 * 而一个「先存草稿再测算」的两步流程会留下
 * 「勾了案例但没测算」的中间态，那个状态<b>没有表能装</b>。
 *
 * <h3>🔴 重算写<b>新行</b>，不在原行上改</h3>
 * 理由见 {@code QlzgCalculationMapper#markStale} 的注释：
 * 一个能把 {@code STALE} 改回 {@code SUCCESS} 的接口存在的当天，
 * R11 就从一条 BLOCK 规则变成一个可以绕过的建议。
 *
 * @author 走进新时代
 */
public interface QlzgCalculationService {

    /**
     * 发起一次测算（含参数确认闸提交与案例终选）
     *
     * <p>顺序<b>不能换</b>，四步各有各的理由：
     * <ol>
     * <li><b>先校验方法与算子</b>：方法码不合法 / 品类不允许 / 平台没实现 /
     *     算子歧义 —— 这四种情况<b>一行都不写</b>。
     *     先建行再校验的话，库里会多出一条 {@code FAILED} 的测算，
     *     而那条 FAILED 说的是「你方法码打错了」，与「算到一半算不出来」
     *     在档案里长得一模一样；</li>
     * <li><b>建行拿 id</b>：{@code qlzg_case_match.calculation_id} 与
     *     {@code qlzg_param_snapshot.calculation_id} 都必填，没有 id 就写不了那两张表；</li>
     * <li><b>冻口径</b>（{@code QlzgParamSnapshotService#freeze}）：
     *     🔴 这一步<b>就是</b>参数确认闸的强制点。它抛 {@code PARAM_CONFIRM_REQUIRED}
     *     时整个事务回滚，第 2 步建的行跟着消失 ——
     *     于是「确认后才允许有测算行」不是一句注释，而是拿不到快照就没有行；</li>
     * <li><b>跑引擎</b>：引擎<b>不抛</b>业务异常，失败以 outcome 返回，
     *     本方法据此把行更新成 {@code FAILED} 并<b>提交</b>事务
     *     （「失败的测算同样是审计对象」）。</li>
     * </ol>
     *
     * <p>🔴 案例终选在第 2 步与第 3 步之间：它要先重跑一次召回，
     * 并校验提交上来的 {@code caseId} 全在本次候选里
     * （{@code CASE_MATCH_CASE_NOT_IN_CANDIDATES}）。
     * 重跑而不是信任前端带来的候选，理由写在
     * {@code QlzgCalculationRunReqVO.CaseSelection} 的注释里。
     *
     * @return 新建的测算编号
     */
    Long runCalculation(QlzgCalculationRunReqVO reqVO);

    /**
     * 取一条测算，不存在返回 {@code null}
     */
    QlzgCalculationDO getCalculation(Long id);

    /**
     * 校验存在，不存在抛 {@code CALCULATION_NOT_EXISTS}
     */
    QlzgCalculationDO validateCalculationExists(Long id);

    /**
     * 一个标的下跑过的全部测算，按 {@code id} 降序
     *
     * <p>🔴 <b>不过滤状态</b>：{@code FAILED} 与 {@code STALE} 的行都必须可见，
     * 理由见 {@code QlzgCalculationMapper#selectListBySubjectId} 的注释
     * （R11 判的是 {@code calc.staleCount == 0}，过滤掉之后它恒为空真）。
     */
    List<QlzgCalculationDO> getCalculationListBySubjectId(Long subjectId);

    /**
     * 「结果确定」页的清单
     */
    List<QlzgCalculationRespVO> getCalculationRespListBySubjectId(Long subjectId);

    /**
     * 取一条测算的接口形状，不存在抛 {@code CALCULATION_NOT_EXISTS}
     *
     * <p>🔴 与 {@link #getCalculationDetail} 刻意分成两个：
     * 本方法<b>不</b>查冻结口径与案例终选那两张表。
     * 测算跑完之后前端要立刻拿状态与结果值判「显示结果还是显示失败原因」，
     * 那一次查询不该带上十行快照与八行案例。
     */
    QlzgCalculationRespVO getCalculationRespVO(Long id);

    /**
     * 详情：测算 + 冻结口径 + 案例终选 + 算式步骤
     */
    QlzgCalculationDetailRespVO getCalculationDetail(Long id);

    /**
     * 🔴 I4 建报告时<b>必须</b>调它，把这批测算挂到报告上
     *
     * <p>脚本 15 把 {@code qlzg_calculation.report_id} 放开为可空，对价就是这一句。
     * 不调的话 {@code idx_report} 查出来是空的，
     * 表现是报告的测算依据表整张空白，HTTP 200、无异常。
     *
     * @return 实际更新的行数。🔴 调用方<b>必须</b>与 {@code ids.size()} 比对，
     *         不相等意味着其中某些行已经挂在别的报告上了
     */
    int bindReport(Long reportId, Collection<Long> ids);

}
