package cn.enlev.ainb.module.qlzg.service.caseinfo;

/**
 * 可比案例召回 Service —— §11.2.1 六层召回 + §11.2.4 确定性打分 + §11.2.5 处置
 *
 * <h3>🔴 入参只有 {@code subjectId} 一条路径，刻意不给「临时事实」的口子</h3>
 * 一个很自然的扩展是「让调用方直接传一组标的属性来做假设性召回」
 * （评估师想看看『如果面积填 120 而不是 89，召回会不会不一样』）。
 * 不开这个口子的理由是<b>两条路径一定会漂</b>：
 * 传 subjectId 的那条会经过 {@code QlzgSubjectAttrsProcessor} 的归一化
 * （GEO 收敛到 6 位小数、日期字符串解析成 {@code LocalDate}、空白键整个省略），
 * 而直接传事实的那条不会 —— 于是同一个标的，
 * 「按 id 召回」与「把它的 attrs 原样传进来召回」会得到<b>不同的名次</b>，
 * 两边都各自看着是对的。
 * 假设性召回的正确做法是 I3 里「先改标的属性、再重算」，
 * 那一条路径上归一化只有一份。
 *
 * <h3>🔴 {@code categoryCode} 取自项目，<b>不可覆盖</b></h3>
 * 覆盖的话，一个住宅抵押项目就能召回到商业抵押的案例 ——
 * 而 {@code CASE_RECALL_KIND_REQUIRED}（{@code 1_042_005_010}）那条错误码
 * 拦的正是这件事：「住宅抵押的案例绝不能被商业抵押的项目召回」。
 * 品类是项目立项时定下的口径，改口径要走项目变更，不是在召回面板上换一个下拉框。
 *
 * <h3>🔴 这是<b>预览</b>，一个字都不写库</h3>
 * 见 {@link QlzgCaseRecallResult} 的类注释：预览就写 {@code qlzg_case_match}
 * 会让一次误点锁死 200 条案例（{@code CASE_REFERENCED_BY_MATCH}）。
 *
 * @author 走进新时代
 */
public interface QlzgCaseRecallService {

    /**
     * 按标的召回可比案例并打分排序
     *
     * <p>🔴 整条链是：{@code subjectId} → 标的 → 项目（品类码、基准日）
     * → 品类（案例库类型、六层、打分表）→ SQL 硬过滤 → 指纹去重 → 逐条打分 → 排序。
     * 链上任何一环缺了都<b>报错</b>，不回落成默认值 ——
     * 尤其是基准日，见 {@code CASE_RECALL_BASE_DATE_REQUIRED}。
     *
     * @param subjectId 标的编号，必填
     * @return 召回结果，含处置档、六层的实际生效情况、标的侧缺失的事实清单
     */
    QlzgCaseRecallResult recallPreview(Long subjectId);

}
