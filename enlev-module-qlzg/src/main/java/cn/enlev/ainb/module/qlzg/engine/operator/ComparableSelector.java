package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallResult;

/**
 * 算子①：可比对象选择（§8.3）—— 从案例库 / 可比公司库召回 + 确定性打分排序 + 不足时返回受限标记
 *
 * <h3>🔴 返回类型就是 {@link QlzgCaseRecallResult}，<b>不</b>另造一份引擎侧的模型</h3>
 * {@code QlzgCaseMatchDO} 的类注释把这件事定成了纪律：
 * 「『预览』与『落库』必须调<b>同一个</b>召回器与<b>同一个</b>打分器 ——
 * 这与 §11.9.1 对规则引擎的要求是同一条纪律」。
 * 分成两套实现的后果是「预览时看到 5 条、存下来只有 3 条」，
 * 而评估师会以为是数据被别人改了。
 *
 * <p>🔴 所以本接口<b>刻意</b>不定义自己的 {@code ScoredCase} 输出形状：
 * 引擎侧的 {@code ScoredCase} 是从 {@code QlzgCaseRecallResult.ScoredCandidate}
 * <b>抄</b>出来的，而不是<b>算</b>出来的 —— 抄的过程里不许再打分、再排序、再截断。
 * 一旦这里换成一个新模型，「同一个打分器」这句话就只剩注释在守。
 *
 * <h3>🔴 「不足时返回受限标记」不是本算子的返回值，是调用方的义务</h3>
 * 受限标记落在 {@code qlzg_project.procedure_limited}（R26）与
 * {@code QlzgCaseRecallResult#getProcedureLimitedRequired()}。
 * 算子只负责<b>算出</b>这个布尔值，<b>不负责写库</b> ——
 * 写库发生在「落测算」那一次事务里（{@code QlzgCaseRecallRespVO} 已定：
 * 写 {@code procedure_limited} 的是 I3 落测算那一次）。
 * 让算子自己写库的话，一次预览就改一次项目状态，
 * 而预览是评估师反复点的动作。
 *
 * <p>后续实现：{@code ListedCompanySelector}(I15) / {@code TransactionCaseSelector}(I16)
 * / {@code MiningRightComparableSelector}(I22)。
 *
 * @author 走进新时代
 */
public interface ComparableSelector extends QlzgOperator {

    /**
     * 召回 + 打分 + 排序，返回候选清单（<b>不落库</b>）
     *
     * @param subjectId 标的编号，必填
     */
    QlzgCaseRecallResult select(Long subjectId);

}
