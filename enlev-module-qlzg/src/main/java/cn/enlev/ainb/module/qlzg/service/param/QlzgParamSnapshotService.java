package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotChangeReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 口径冻结快照 Service —— §11.3.2「冻结时机」与「冻结后再改」，对应 R35 / R36 / R11
 *
 * <h3>🔴🔴 冻结是「15 / 30 年后可复现」的<b>唯一</b>实现方式</h3>
 * §11.3.2 的原话：「{@code qlzg_calculation} 创建时，把它用到的每一个参数<b>连值带依据</b>
 * 写一份快照。之后 {@code qlzg_param} 怎么改都不影响已出稿的报告。」
 * 没有快照，档案里的报告在三年后就无法解释 —— 因为参数库已经换过好几版了
 * （基准地价三年一更）。所以本接口<b>不是</b>一个缓存层，它是《资产评估法》第 29 条的落点。
 *
 * <h3>🔴 由此推出：取值<b>一律</b>从快照读，绝不 join 活的 {@code qlzg_param}</h3>
 * 「快照 + 活表各取一半」是最容易写出来的一种错：它编译得过、跑得出结果、
 * 数字还与快照一致（只要参数库没改过），于是<b>没有任何测试会红</b>。
 * 三年后参数库换了版，那份报告里的数就再也解释不了 ——
 * 而那时已经没有测试能跑，只有一个人对着档案发愁。
 *
 * <h3>🔴 冻结发生在<b>创建测算的同一个事务里</b>，所以 {@code calculationId} 必填</h3>
 * {@code qlzg_param_snapshot.calculation_id} 这一列 DDL 上是可空的，
 * 但本接口<b>不接受</b>空值：一条没有测算绑定的快照是一次<b>没人负责的确认</b> ——
 * 它既不构成任何一份报告的口径，又占着 {@code (subject, param_key)} 这个语义位置，
 * 于是「这个标的当前确认过的口径是哪一套」会有两个答案。
 * 而评估师确认两次（第一次没接着测算）是完全正常的操作，
 * 所以这个歧义<b>一定会</b>在生产上出现。
 *
 * <p>⚠️ 这也意味着 I3-b 期本接口<b>没有 HTTP 入口</b>：创建测算要写
 * {@code output_snapshot} 与 {@code engine_version}（两列都 NOT NULL），
 * 而求值器是 I3-c 的交付物。所以 I3-b 只把冻结这一段做出来并测掉，
 * I3-c 的 {@code QlzgCalculationService} 在自己的事务里调它 ——
 * 🔴 <b>那是 I3-c 欠下的一笔账，与本模块 {@code bindReport} 那三处同一性质</b>，
 * 漏调的后果是「测算跑出来了，而口径没有冻结」，D5 的判据③（R35 的前提）当场不成立。
 *
 * <h3>🔴 有因素明细时，{@code adj_*} 的值是<b>聚合出来的</b>，不是抄参数库</h3>
 * 比较法的五个修正系数（{@code adj_transaction} / {@code adj_market_time} / {@code adj_location}
 * / {@code adj_physical} / {@code adj_equity}，⚠️ 第二个键是 {@code adj_market_time} 不是 {@code adj_market}，
 * 脚本 06 的 {@code param_schema} 与 {@code MarketComparisonMethod.STEPS} 都是这个拼法）在参照件里是<b>每个案例一套</b>
 * （区位 103 / 101 / 98，实物 104 / 104 / 99），而参数库里那一行只是一个标量。
 * 所以冻结那一刻要做三件事，全部落在<b>同一条 insert</b> 里：
 * <ol>
 *   <li>{@code frozen_value_json} = {@code 名次 → 该案例的修正系数}，由
 *       {@code QlzgFactorAggregator} 从 {@code qlzg_case_adjustment} 的
 *       53 项因素系数算出（{@code C_k = Σc_f − (n_k − 1) × 100}，系数 {@code = 100 ÷ C_k}）；</li>
 *   <li>{@code frozen_value_num} = 各案例系数的<b>算术平均</b>（代表值）。
 *       🔴 它<b>只</b>用于参数确认页的预填与 {@code missingInputs} 的判空，
 *       <b>算式一律走逐案通道</b>，所以取平均不会让三个案例共用一个系数；</li>
 *   <li>{@code source_type = FACTOR_DERIVED} —— 🔴 这一条是全部差别所在：
 *       它是 {@code MarketComparisonMethod} 那个<b>响的</b>回退判据。
 *       照抄参数库的 {@code source_type}（{@code ORG_INTERNAL} / {@code EXPERT_GUIDE}）
 *       的话判据恒假，取不到逐案系数就<b>静默</b>回落到代表值 ——
 *       三个案例共用一个系数、比准价格接近但不等、报告照出、全程 200 无异常。</li>
 * </ol>
 *
 * <p>🔴 <b>没有因素明细时逐字退回旧行为</b>（{@code source_type} 仍抄参数库、json 仍为 null）：
 * 收益法 / 成本法本来就没有逐案系数，存量参数也不该因为这次改动而改变
 * {@code canonicalValue()} 的字节 —— 变了就等于存量档案的指纹全部漂移。
 *
 * <p>🔴 于是「在参数确认页上改 {@code adj_*} 的值」是<b>不允许</b>的，会被拒：
 * 那个值已经是聚合结果，改它等于要求「用一个手填的数覆盖 53 项明细算出来的数」，
 * 而覆盖之后纸面上印的还是那张明细表 —— 表上的数与算式用的数就此分叉，
 * 且分叉<b>不可见</b>（两处都在同一份报告里，看着像同一个数）。
 * 要调整请去改对应案例的因素系数。
 *
 * <h3>🔴 给 I3-c / I3-f 的两条约束（写在这里，因为不稳定是我造出来的）</h3>
 * <ol>
 *   <li><b>结果指纹只能算在冻结的【值】上，不能算在快照 ID 上。</b>
 *       每跑一次测算就冻结一套新快照、拿到一批新 ID，
 *       所以「同输入连跑 5 次」得到的是 5 组不同的 {@code snapshotIds}。
 *       把它们折进指纹的话，D5① 会因为一个纯记账的原因恒红。</li>
 *   <li><b>{@code output_snapshot} 与 {@code calc_result} 里不要嵌 {@code frozenAt}。</b>
 *       同一条理由：那是审计列，不是输入。嵌进去之后 5 次跑的时间戳各不相同，
 *       而 #42 断言①比的是 JSON 序列化哈希。</li>
 * </ol>
 *
 * @author 走进新时代
 */
public interface QlzgParamSnapshotService {

    /**
     * 冻结一次测算要用到的全部口径，并逐条写出 PARAM 类溯源
     *
     * <p>🔴 本方法<b>就是</b>参数确认闸（HITL 第 ① 闸）的强制点：
     * {@code requiredKeys} 里任何一个键没有一条 {@code confirmed=true} 且 {@code paramId} 非空的条目，
     * 一律抛 {@code PARAM_CONFIRM_REQUIRED}，<b>整个事务回滚</b> ——
     * 于是「确认后才允许创建 {@code qlzg_calculation}」不是一句注释，
     * 而是「不确认就拿不到快照，没有快照测算就建不起来」。
     *
     * <p>🔴 {@code requiredKeys} 由<b>调用方</b>（各 {@code ValuationMethod}）声明，
     * 本接口不猜：哪些参数是收益法必需的、哪些是比较法必需的，
     * 只有方法实现自己知道。品类的 {@code param_schema} 里那 12 个键
     * 在住宅品类下全是 {@code required=false}，因为它们各自只服务于某一种方法 ——
     * 拿 schema 的 {@code required} 当方法级必需清单的话，这一闸<b>恒不拦</b>，
     * 而一个恒绿的检查比没有检查更坏。
     *
     * @param command 冻结指令，见 {@link FreezeCommand}
     * @return 写出的<b>快照编号</b>（{@code qlzg_param_snapshot.id}），
     *         <b>顺序与 {@code command.items()} 里被冻结的那些条目一致</b>。
     *         🔴 是一个<b>子序列</b>：{@code confirmed=false} 的条目不产生编号，
     *         所以 {@code ids.get(i)} <b>不</b>等于 {@code items.get(i)} 的快照 ——
     *         调用方要按 {@code paramKey} 对应，不要按下标。
     *         🔴 顺序必须确定：{@code input_snapshot} 里嵌着 {@code snapshot_id}，
     *         而用 {@code HashSet} 遍历出来的顺序在不同 JVM 上可能不同，
     *         {@code input_snapshot} 又参与「可复现」。
     *         ⚠️ 那个 {@code snapshot_id} 是<b>引擎</b>从快照行自己取的，
     *         不是拿本方法的返回值填的 —— 本方法的返回值目前<b>没有生产调用方</b>，
     *         留着是为了让「冻了几条」这件事在调用侧可断言。
     *         <p>🔴 尤其<b>不要</b>把它当成溯源编号用：{@code qlzg_calculation.provenance_ids}
     *         装的是 {@code qlzg_provenance.id}，而这两个编号来自<b>两张表各自的自增序列</b>。
     *         混进去的那一行<b>存在</b>（多半是别的报告的一条 MANUAL 留痕），
     *         所以读取一次也不报错 —— 要拿 PARAM 类溯源，
     *         请从 {@code getSnapshotListByCalculationId} 取回的行上读
     *         {@code getProvenanceId()}，那才是本方法逐条写出来的那些行的编号
     */
    List<Long> freeze(FreezeCommand command);

    /**
     * 改一条<b>已冻结</b>的口径（§11.3.2「冻结后再改」，R35）
     *
     * <p>三件事一起做，缺一件就是留了个口子：
     * <ol>
     *   <li>{@code change_reason} 必填（{@code PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED}）——
     *       「变更本身不是违规，<b>不留痕的变更</b>才是」；</li>
     *   <li>{@code change_count} 服务端 +1，不接受传入；</li>
     *   <li>把绑定的测算标成 {@code STALE}（R11）——
     *       「这条规则的价值全在那个<b>自动标记</b>上」。</li>
     * </ol>
     *
     * <p>🔴 值没变时<b>不算一次变更</b>：不加这一条的话，评估师点开表单、
     * 什么都没动、点保存，{@code change_count} 就 +1、测算就被标 STALE、
     * R35 就判 BLOCK —— 而他会得到一句「你改了口径请写理由」，
     * 可是他没改。这种误报的代价是用户学会<b>随手编一个理由</b>填进去，
     * 而一个编出来的理由比没有理由更坏（它在档案里看着像真的）。
     *
     * <p>🔴 只能改<b>值</b>，不能改值的<b>类型</b>：这一行原本只有
     * {@code frozen_value_num}，改完却带上了 {@code frozen_value_str}，一律拒。
     * 这不是洁癖，而是它顺带解决了「把某一列改成 NULL」这件事在本仓<b>做不到</b>的问题 ——
     * MP 的默认字段策略是 NOT_NULL，{@code updateById} 会跳过所有 null 字段，
     * 于是「清掉一个值」会静默地什么都不做。
     * 与其为它开一条 {@code LambdaUpdateWrapper} 的旁路（那条路又不填 {@code updater}，
     * 而这是一张审计表），不如把「值的形状不变」定成领域规则：
     * 数值改数值、文本改文本，跨类型的诉求本来就是「换一个参数」，不是「改一个参数」。
     *
     * @param reqVO 变更请求
     * @return 改完的那一行。🔴 值没变时返回的是<b>库里原样</b>的那一行
     *         （{@code changeCount} 不动），调用方不要拿它当「已变更」的证据
     */
    QlzgParamSnapshotDO changeFrozenValue(QlzgParamSnapshotChangeReqVO reqVO);

    /**
     * 列出一次测算冻结的全部口径（给报告与复核用，只读）
     *
     * <p>🔴 R36 的判据读的就是这一份：「每个进入测算的
     * {@code qlzg_param_snapshot.source_type} 不得为空；
     * 若全部关键参数的 {@code source_type} 都是 {@code EXPERT_GUIDE} → WARN」。
     */
    List<QlzgParamSnapshotDO> getSnapshotListByCalculationId(Long calculationId);

    /**
     * 一次冻结的全部输入
     *
     * @param calculationId 🔴 必填，理由见类注释（一条没有测算绑定的快照是一次没人负责的确认）
     * @param reportId      可空。I3 期报告还不存在（{@code qlzg_report} 归 I4），
     *                      所以这里通常是 {@code null}，I4 成文时由
     *                      {@code QlzgProvenanceMapper#bindReport} 回填 ——
     *                      🔴 脚本 15 把 {@code qlzg_provenance.report_id} 与
     *                      {@code qlzg_calc_result.report_id} 放开为可空，对价就是那几处 bindReport
     * @param subjectId     标的编号。用来取品类（{@code param_schema} 的口径）与辖区码，
     *                      从而校验提交上来的键是否还在清单里
     * @param requiredKeys  本次测算<b>必须有值</b>的参数键，由调用方（各 ValuationMethod）声明。
     *                      🔴 空集 = 这一闸不拦任何东西，所以调用方给空集时本方法记一条 WARN：
     *                      一个方法若真的一个参数都不需要，那它大概不该是一个方法
     * @param items         评估师逐项确认的结果，见 {@link QlzgParamConfirmItem}
     * @param caseSortById  本次终选的案例：{@code caseId → 名次}，按名次升序的 {@code LinkedHashMap}。
     *                      用来给逐案修正系数（{@code frozen_value_json}）定键，见下。
     *                      可空 / 可为空 Map —— 收益法与成本法本来就没有案例。
     *
     *                      <p>🔴 <b>名次必须与 {@code qlzg_case_match.sort} 同源</b>：
     *                      {@code runCalculation} 第 ④ 步（本方法）在第 ⑤ 步
     *                      （{@code writeCaseMatches}）之前跑，看着像「冻结时名次还不存在」，
     *                      其实 {@code candidateMap} 在<b>第 ② 步</b>就由
     *                      {@code indexCandidates(recall)} 建好了，而 ⑤ 写的
     *                      {@code match.setSort(candidate.getRank())} 取的正是它。
     *                      所以调用方要用 {@code decision.selectedCaseIds()} + {@code candidateMap}
     *                      装配，<b>不是</b>自己重算一遍名次 —— 两处各算一次的话，
     *                      「快照 json 的键」与「{@code case_match.sort}」会在某个边界上分叉
     *                      （例如召回器改了打分口径），而分叉的表现是
     *                      引擎按名次 2 取系数、取到的却是名次 3 的那一套，
     *                      报告照出、无异常，而那三个比准价格要归档 30 年。
     *
     *                      <p>🔴 键是<b>名次</b>不是 {@code caseId}：{@code qlzg_case.id} 是自增的，
     *                      而 {@code CalcContext#canonicalInputParts()} 显式排除 {@code caseId}、
     *                      {@code ScoredCase#canonicalValue()} 却含 {@code sort}。
     *                      拿 {@code caseId} 作键等于把自增编号塞进指纹，表现是
     *                      「同一份口径重新确认一次再跑」被判成「结果变了」→ 报告被标 STALE、
     *                      R35 判 BLOCK，而评估师什么都没改。
     */
    record FreezeCommand(Long calculationId,
                         Long reportId,
                         Long subjectId,
                         Set<String> requiredKeys,
                         List<QlzgParamConfirmItem> items,
                         Map<Long, Integer> caseSortById) {

        /**
         * 不带案例名次的冻结：收益法 / 成本法，以及只钉参数确认闸的测试夹具
         *
         * <p>⚠️ 比较法<b>不要</b>用这个重载：少了 {@code caseSortById}，
         * 逐案修正系数就聚合不出来，实现会退回参数库里那个标量 {@code adj_*} 值
         * （冒烟数据是 {@code 1.0}）并记一条 WARN —— 三个案例共用一个系数，
         * 比准价格接近但不等，报告照出、全程 200。
         */
        public FreezeCommand(Long calculationId,
                             Long reportId,
                             Long subjectId,
                             Set<String> requiredKeys,
                             List<QlzgParamConfirmItem> items) {
            this(calculationId, reportId, subjectId, requiredKeys, items, Collections.emptyMap());
        }
    }

}
