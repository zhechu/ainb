package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 一条<b>已终选</b>的可比案例在测算路径上的样子（{@code CalcContext#caseSet} 的元素）
 *
 * <h3>🔴 它<b>直接持有</b> {@link QlzgCaseDO}，而不是把案例的字段抄一遍</h3>
 * 抄一遍看着更「干净」，代价是两份字段清单会漂：
 * {@code qlzg_case} 加一列（例如 I6 的资料抽取补一个 {@code extracted_area}），
 * 打分器与召回器都能读到，而测算读不到 —— 且<b>不报错</b>，
 * 只是比较法继续用那个老字段。持有 DO 的话，新列自动可见。
 *
 * <h3>🔴🔴 但<b>绝对不许</b>把 {@link #caseRow()} 整个塞进 {@code output_snapshot}</h3>
 * {@code QlzgCaseDO} 继承 {@code TenantBaseDO}，带着
 * {@code createTime} / {@code updateTime} / {@code creator} / {@code updater} / {@code deleted}。
 * 序列化它等于把<b>时刻</b>写进快照，而 D5 判据①比的是 JSON 序列化的<b>哈希</b> ——
 * 于是「同输入两次跑结果一致」会在一条完全确定的算式上变红，
 * 而红的原因是案例行在两次跑之间被别人 {@code update} 过一次。
 * 🔴 各方法要用哪个字段就<b>显式抄哪个</b>，抄的那一行代码就是留痕。
 *
 * @param caseMatchId      {@code qlzg_case_match.id}。🔴 可空：预览阶段还没落库。
 *                         它<b>不许</b>参与指纹（自增编号，理由见 {@code FrozenParam#snapshotId()}）
 * @param caseId           {@code qlzg_case.id}，同样<b>不许</b>参与指纹
 * @param sort             🔴 写死时的名次，取自 {@code qlzg_case_match.sort}。
 *                         <b>不是</b> {@code rank}：{@code QlzgCaseRecallResult.ScoredCandidate}
 *                         里那个 rank 是<b>本次召回</b>的名次，而 sort 是<b>落库时冻住</b>的名次。
 *                         权重表改了之后重新召回，rank 会变、sort 不变 ——
 *                         而报告正文是按名次引用「案例一 / 案例二 / 案例三」的
 * @param score            确定性打分总分
 * @param scoreDetail      逐项得分，形状见 {@code QlzgCaseMatchDO#scoreDetail}
 * @param recallLayerHits  命中了哪几层召回，🔴 后三层是<b>软</b>过滤，
 *                         「没命中第 6 层」不代表这条案例不该出现
 * @param dealDateDiffDays 成交日与基准日相差的天数（绝对值），算不出来时 {@code null}。
 *                         🔴 与 {@code scoreDetail} 里 {@code DATE_DIFF} 那一项、
 *                         以及 R32 的预选警示是<b>同一个数</b>，
 *                         三者都来自 {@code QlzgCaseScorer#dealDateDiffDays}
 * @param caseRow          案例行，见上面那条🔴🔴
 * @author 走进新时代
 */
public record ScoredCase(Long caseMatchId,
                         Long caseId,
                         Integer sort,
                         BigDecimal score,
                         Map<String, Object> scoreDetail,
                         List<Integer> recallLayerHits,
                         Long dealDateDiffDays,
                         QlzgCaseDO caseRow) {

    /**
     * 🔴 参与指纹的那一部分：只取<b>会影响算式</b>的字段，且按固定顺序
     *
     * <p>不含 {@code id} / {@code caseMatchId}（自增编号）、不含 {@code score}
     * （它由 {@code scoreDetail} 决定，重复计入不会增加信息但会让指纹变长）、
     * 不含 {@code createTime} 等时刻字段。
     * 🔴 含 {@code sort}：顺序就是比较法算式的一部分
     * （平均虽然与顺序无关，但 {@code output_snapshot} 里逐条案例的排列有关，
     * 而判据①比的正是那份 JSON）。
     */
    public String canonicalValue() {
        QlzgCaseDO row = caseRow;
        return String.join("\u0001",
                String.valueOf(sort),
                QlzgCalcNumbers.plain(row == null ? null : row.getTransactionPrice()),
                QlzgCalcNumbers.plain(row == null ? null : row.getRealPriceRestored()),
                QlzgCalcNumbers.plain(row == null ? null : row.getBuildingArea()),
                QlzgCalcNumbers.plain(row == null ? null : row.getUnitPrice()),
                row == null || row.getTransactionDate() == null ? "" : row.getTransactionDate().toString());
    }

}
