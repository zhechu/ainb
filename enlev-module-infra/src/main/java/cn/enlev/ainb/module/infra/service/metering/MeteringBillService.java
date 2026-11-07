package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.module.infra.controller.admin.metering.vo.MeteringBillRespVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;

import java.util.List;

/**
 * 计量对账（三合一账单）Service —— §1.9 第五步那张页面的唯一数据源
 *
 * <h3>🔴 「三合一」说的是三张表，不是三份账单</h3>
 * 存储量出自 {@code infra_storage_snapshot}，四类流量 / 次数出自 {@code infra_file_usage_log}，
 * AI token 出自 {@code agent_usage_log}。三者合成<b>一张</b>账单交给客户 ——
 * 分成三张的话，客户就得自己做加法，而「自己加出来的数」与「我们给的数」不一致时，
 * 责任落在谁头上说不清（§1.9 第五步）。
 *
 * <p>⚠️ 但第三张表<b>本模块读不到</b>：依赖方向是 agent → infra，反过来会构成编译期循环。
 * 所以 TOKEN 那一行在这里是「声明存在、数值留空」，由前端另调
 * {@code /agent/usage/summary} 补齐，并把「合计不含 token」这件事显示出来
 * （{@code MeteringBillRespVO#totalComplete}）。
 * 🔴 刻意<b>不</b>去加 {@code infra_file_usage_log.token_used}：那一列是参考值，
 * 与 {@code agent_usage_log} 记的是同一批调用，加起来就是双倍计费。
 *
 * <h3>🔴 本 Service 只读，一个写方法都没有</h3>
 * 出账不是「生成一份账单存起来」，而是<b>每次按当时的快照重算一遍</b>。
 * 存一份的话就有两个真相（存的那份与流水算出来的那份），
 * 而它们不一致时没有任何一处报错 —— 这正是 §11.14.1 反复在防的那类问题。
 * 单价已经逐行快照在流水里（纪律 ②），所以重算的结果是<b>稳定</b>的：
 * 改配额表里的单价不会让上个月的账单变一个数。
 *
 * @author 走进新时代
 */
public interface MeteringBillService {

    /**
     * 对账差异明细导出的行数上限
     *
     * <p>🔴 与四个宿主的 {@code QlzgExtColumnExporter.MAX_EXPORT_ROWS} 取同一个值，
     * 理由不是「统一」而是<b>前端只有一套截断提示</b>：
     * {@code exportExcel.ts} 读 {@code X-Export-Truncated} / {@code X-Export-Max-Rows} /
     * {@code X-Export-Total} 三个头，两处上限不同的话那句警告文案就得跟着分支，
     * 而分支出来的那一支从来没人测过。
     */
    int MAX_DIFF_ROWS = 20000;

    /**
     * 取某个账期的账单
     *
     * @param period 形如 {@code 2026-11}。🔴 不合法直接抛 {@code METERING_PERIOD_INVALID}，
     *               不兜底成当月 —— 理由见那个错误码的注释
     * @return 六行账单 + 存储自检 + 孤儿告警。🔴 没有用量的行<b>照样返回</b>（值为 0），
     *         因为「这项统计了，是 0」与「这项没统计」必须能区分（BZ-04）
     */
    MeteringBillRespVO getBill(String period);

    /**
     * 取某个账期的对账差异明细（导出用）
     *
     * <p>🔴 行集与账单上「下行流量」那一行<b>完全相同</b>（见
     * {@code FileUsageLogMapper#billDiffWrapper}），所以导出的明细加起来必然等于页面显示的数。
     * 对不上的话，这一页就没有任何自证能力了。
     *
     * @param period 同 {@link #getBill}
     * @return 明细行 + 总行数 + 是否被 {@link #MAX_DIFF_ROWS} 截断
     */
    BillDiff getBillDiff(String period);

    /**
     * 对账差异明细的一页
     *
     * @param rows      明细行，最多 {@link #MAX_DIFF_ROWS} 条，按 id 升序
     * @param total     满足条件的<b>总</b>行数（不受截断影响），用于响应头 {@code X-Export-Total}
     * @param truncated {@code total > rows.size()}。🔴 为 true 时调用方必须在响应头与文件名上标出来，
     *                  否则客户拿到一份少半截的明细，而它<b>加起来仍然等于页面上的合计的一部分</b> ——
     *                  看不出来少了
     */
    record BillDiff(List<FileUsageLogDO> rows, long total, boolean truncated) {
    }

}
