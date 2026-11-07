package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 复核引擎 —— 把「一份报告」变成「一个 {@link QlzgReviewVerdict}」
 *
 * <h3>🔴 本类<b>不写库</b>，这是「预览 / 落库双模式」的实现方式本身</h3>
 * 本类只注入读侧的两个依赖（{@link QlzgRuleFactLoader} 与 {@link QlzgReviewRuleMapper}）
 * 与 {@link QlzgRuleRunner}，<b>没有</b> {@code QlzgReviewMapper} / {@code QlzgReviewRunMapper}。
 * 于是：
 * <ul>
 * <li><b>预览</b>（复核工作台上那个按钮，I5-e）：调 {@link #evaluate}，把结论返回给前端，什么都不写；</li>
 * <li><b>落库</b>（定稿入口 DRAFT→FINALIZED，I5-d）：调<b>同一个</b> {@link #evaluate}，
 *     再把结论写成 {@code qlzg_review} 一行 + {@code qlzg_review_run} N 行。</li>
 * </ul>
 * 🔴 两条路共用一个判定，是因为<b>只有一条判定路</b>。差别不在引擎里，而在调用方写不写。
 *
 * <p>🔴 为什么不用 {@code evaluate(report, boolean persist)}：那个布尔会沿调用链传下去，
 * 它经过的每一个分支都成为「预览走这一支、落库走那一支」的候选，而真出问题的形态是
 * <b>判定本身</b>分叉 —— 例如落库那一支多过滤一类规则，或预览那一支把 {@code error}
 * 折成 {@code pass} 好让界面好看。后果是评估师在预览里看见全绿、点定稿被 BLOCK 拦住，
 * 而两次调用之间报告一个字都没改。那种缺陷<b>没法复现给运维看</b>：再点一次预览还是全绿。
 * 把写能力从引擎里拿掉之后，分叉在编译期就不可能。
 *
 * <p>🔴 推论：<b>落库那一侧不许复用预览的结论</b>。定稿时必须重新 {@link #evaluate} 一次 ——
 * 预览与定稿之间报告可能被改过（改了正文、重跑了测算、换了终选案例），
 * 而复用旧结论的表现是「档案里那份复核结论对应的是一个已经不存在的报告状态」，
 * 而它是要归档 30 年的。本类<b>无状态</b>（没有任何字段缓存上一次的结果）就是为了
 * 让「重新跑一次」是唯一的写法；{@link QlzgReviewVerdict} 里也刻意不带 reportId，
 * 免得有人把它当成「某份报告的当前结论」存起来。
 *
 * <h3>🔴 装载失败时：每条规则一行 {@code error}，不是一行也不抛</h3>
 * {@link QlzgRuleFactLoader#load} 在数据不完整到没法判时会<b>抛</b>
 * （项目行不见了、编号制度是个坏正则、终选的案例行取不回来），那是它的正确形状。
 * 本类接住它，按脚本 07 纪律 (a) 把这一次运行记成 {@code run_status = FAILED}。
 * 逐条明细的处理有三个候选，前两个都错：
 * <ol>
 * <li><b>抛给调用方</b>：预览接口会 500，定稿会回滚 —— 而用户看到的是一句栈信息，
 *     档案里<b>一行都没有</b>。30 年后调档问「这份报告当时复核了吗」，答案是查不到；</li>
 * <li><b>零行明细</b>：运行头写着 {@code total_rules = N}、{@code passed IS NULL}，
 *     清单却是空的。工作台显示「本次参与判定 N 条」加一张空表，
 *     读的人会以为是前端漏渲染了；</li>
 * <li><b>每条规则一行 {@code error}</b>（本类的选择）：行数与 {@code total_rules} 对得上，
 *     每一行都写着<b>同一个</b>原因，且那句话说清了「N 条一条都没判，不是它们各自都坏了」。
 *     {@code hit_detail} 一律 {@code null} —— 那恰好让这批行在档案里可辨认：
 *     「N 行明细、{@code hit_detail} 全空」只可能是装载炸了。</li>
 * </ol>
 * 🔴 这里的 N 刻意不写具体数字：它是「本次生效的规则条数」，随解封在动
 * （脚本 27 之后是 29），而本类<b>压根不知道</b>那个数是多少 ——
 * 它只把 {@code rules.size()} 记进 {@code total_rules}。
 * 生效值由 {@code QlzgRuleEnablementGuardTest} 钉着，不在这里拷一份。
 *
 * <h3>⚠️ 本类<b>不认识</b>复核档位（ENFORCE / ADVISORY / OFF）</h3>
 * OFF 档的语义是「压根不调引擎」（{@code recordSkipped} 那条路，I5-d），
 * 而档位解析是三级配置（I5-c）的事。本类刻意不收 {@code mode} 参数：
 * 收了就要在这里分支，而「OFF 档下调了引擎」这个缺陷会退化成一个
 * {@code passed = 0} 的运行头 —— 那正是 {@link QlzgReviewVerdict} 类注释里
 * 「OFF 档被写成 passed = 1」那条禁令的镜像形态，一样是造假。
 * 🔴 调用方的义务：{@code mode.runsRules()} 为真才调本类。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewEngine {

    /**
     * 装载失败时每一行明细的 {@code error_msg} 前缀
     *
     * <p>🔴 <b>public</b>：测试 #29 / #34（I5-f）要按它断言「这一批行是装载失败，
     * 不是 N 条规则各自都坏了」。写死在测试里再写死在这里就是两份会漂的拷贝，
     * 而漂了的表现是测试恒红 —— 一个恒红的守卫会被下一个人直接删掉。
     */
    public static final String LOAD_FAILED_PREFIX = "本次复核一条规则都没判：装载报告事实失败。";

    /**
     * 规则集为空时那一行明细的 {@code rule_code}
     *
     * <p>🔴 刻意<b>不是</b>一个形如 {@code R99} 的规则码：48 条规则码是脚本 07 的种子，
     * 编一个新码会在档案里造出一条「谁也没定义过的规则」，
     * 而 {@code QlzgRuleEnablementGuardTest} 那两条断言都按<b>规则行</b>遍历，
     * 一个不存在于 {@code qlzg_review_rule} 的码会同时躲过它们。
     *
     * <p>⚠️ <b>public</b>：I5-f 的测试要按它断言「这一行是规则集为空，不是某条规则炸了」。
     */
    public static final String RULE_CODE_NO_RULES = "NO_RULES";

    @Resource
    private QlzgRuleFactLoader qlzgRuleFactLoader;

    @Resource
    private QlzgRuleRunner qlzgRuleRunner;

    // 🔴 字段名带 qlzg 前缀：本模块已经因为「@Resource 字段名撞了别处的 Bean 名」起不来过一次
    @Resource
    private QlzgReviewRuleMapper qlzgReviewRuleMapper;

    /**
     * 跑一次机器复核
     *
     * <p>🔴 本方法<b>不抛</b>业务异常：装载失败也返回一个 {@code FAILED} 的结论，
     * 理由见类注释「装载失败」那一段。唯一会冒出来的是编程错误
     * （{@code report} 为 {@code null} 或没有 {@code id}）。
     *
     * @param report 报告行，<b>必须已入库</b>（要有 {@code id}）。
     *               🔴 传进来的是<b>行对象</b>而不是 {@code reportId}：调用方
     *               （定稿入口 / 工作台接口）本来就已经把报告读出来了，
     *               再按 id 查一次的话，两次读之间报告可能被改 ——
     *               而判定用的是第二次读的事实、档案里记的是第一次读的版本号
     * @return 结论，纯值对象，见 {@link QlzgReviewVerdict}
     */
    public QlzgReviewVerdict evaluate(QlzgReportDO report) {
        long startNanos = System.nanoTime();
        // 🔴 tenantId 一律从上下文取，绝不来自请求参数：
        //    ?tenantId=0 就成了「用全平台的规则判我这份报告」，
        //    而 ORG_INTERNAL 域的规则是机构内部制度（QlzgReviewRuleMapper 类注释第二条）
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        List<QlzgReviewRuleDO> rules = qlzgReviewRuleMapper.selectRunnableInOrder(tenantId);
        // 🔴 指纹在装载【之前】算：装载炸了也要给出「本来要按哪一版规则判」，
        //    否则那一行档案在工作台上显示成「规则集未知」，
        //    读的人会以为是脚本没跑，而不是这次运行失败了
        String ruleSetVersion = QlzgRuleSetVersion.of(rules);
        // 🔴 规则集为空要在装载【之前】就短路：那种情况下逐条跑会得到零行明细，
        //    而 QlzgReviewVerdict#of 对「0 行、0 个 error」算出来的是 OK / passed = 1 ——
        //    一份报告在【没有任何机器复核】的情况下通过闸 C，全程 200 无异常。
        //    见 emptyRuleSetVerdict 的注释
        if (rules.isEmpty()) {
            return emptyRuleSetVerdict(ruleSetVersion, report.getId(), elapsedMillis(startNanos));
        }

        QlzgRuleFacts facts;
        try {
            facts = qlzgRuleFactLoader.load(report);
        } catch (RuntimeException e) {
            log.error("[evaluate][报告({}) 装载复核事实失败，本次运行记为 FAILED]", report.getId(), e);
            return QlzgReviewVerdict.of(ruleSetVersion,
                    loadFailedOutcomes(rules, report.getId(), e), elapsedMillis(startNanos));
        }

        List<QlzgRuleOutcome> outcomes = new ArrayList<>(rules.size());
        for (QlzgReviewRuleDO rule : rules) {
            // 🔴 QlzgRuleRunner#run 不抛：一条规则的失败只影响它自己那一行，
            //    所以这里不需要 try —— 而「不需要」正是它能保证
            //    「第 1 条炸了后面的照样跑」的原因
            outcomes.add(qlzgRuleRunner.run(rule, facts));
        }
        return QlzgReviewVerdict.of(ruleSetVersion, outcomes, elapsedMillis(startNanos));
    }

    /**
     * 本次运行的耗时，<b>只</b>喂 {@code qlzg_review_run.duration_ms}
     *
     * <p>🔴 用 {@code System.nanoTime()} 而不是 {@code System.currentTimeMillis()}：
     * 前者是单调钟，改系统时间不会让它算出负的耗时；而 {@code duration_ms} 那一列
     * 在工作台上是「本次复核跑了多久」，一个负数会让人以为档案写坏了。
     *
     * <p>🔴 这两个时钟读取被 {@code QlzgCalcPathDisciplineGuardTest} 的判据④
     * （算法路径不读时钟）扫到，并<b>逐条豁免</b>在它的 {@code REVIEWED} 里。
     * 豁免成立的前提是「耗时不进任何判定、不进任何快照、不进指纹」：
     * {@link QlzgRuleSetVersion} 只按规则行的六个字段算，
     * {@link QlzgReviewVerdict#of} 只按逐条结局算 —— 两处都不看 {@code durationMs}。
     * ⚠️ 所以<b>动了那两个读取点就要重新复核一次</b>：把耗时拼进 {@code error_msg}
     * 或 {@code hit_detail} 都会让「同一份报告跑两次复核得到两份不同的档案」，
     * 而那是要存 30 年的东西。
     */
    private static long elapsedMillis(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    /**
     * 装载失败时那一批明细行：每条规则一行 {@code error}，共用同一句原因
     *
     * <p>🔴 那句原因里必须写清「<b>一条都没判</b>」：不写的话，
     * 工作台上那一批灰色问号读起来像「N 条规则各自都坏了」，
     * 排查的人会去逐条看规则配置，而真相是报告的数据不完整（或项目行没了）。
     *
     * <p>⚠️ {@code hitDetail} 一律 {@code null}：装载炸了就没有任何事实值可记，
     * 而编一份「全中性值」的明细进去，恰好是脚本 07 纪律 (a) 点名禁止的那件事
     * （把「查不到」伪装成「查过了没有」）。
     *
     * <p>🔴 {@code severity} 仍然从规则行上取：工作台按它上色，
     * 而「一条 BLOCK 规则没判成」与「一条 INFO 规则没判成」在闸 C 上分量不同 ——
     * 虽然本次运行整体已经是 FAILED（那道独立闸排在 BLOCK 计数之前），
     * 少了 severity 的话修好装载问题之后没人知道该先看哪几条。
     */
    private static List<QlzgRuleOutcome> loadFailedOutcomes(List<QlzgReviewRuleDO> rules,
                                                            Long reportId,
                                                            RuntimeException cause) {
        String reason = LOAD_FAILED_PREFIX
                + "报告 " + reportId + " 的事实装载失败，" + rules.size()
                + " 条规则一条都没判（不是它们各自都坏了）。原因：" + cause;
        List<QlzgRuleOutcome> outcomes = new ArrayList<>(rules.size());
        for (QlzgReviewRuleDO rule : rules) {
            outcomes.add(QlzgRuleOutcome.error(rule.getRuleCode(), rule.severity(), reason, null));
        }
        return outcomes;
    }

    /**
     * 规则集为空时的结论：{@code FAILED}，不是「0 条规则、全过」
     *
     * <p>🔴 这个方法的存在理由与 {@link QlzgReviewRunStatusEnum#of} 对「认不出来回落 FAILED」
     * 是同一条纪律：<b>回落的方向必须是最坏的那一个</b>。
     * 一个机构的规则集全空只可能是①脚本 07 没跑、②有人把 48 条全停用了，
     * 两种都是事故；而「0 条规则 → passed = 1」会让报告在<b>没有任何机器复核</b>的
     * 情况下通过闸 C，全程 200 无异常，档案里写着「复核通过、参与判定 0 条」——
     * 那半句「0 条」是唯一线索，而它藏在第 5 列。
     *
     * <p>⚠️ 造<b>一行</b>不属于任何规则的明细（{@link #RULE_CODE_NO_RULES}）而不是零行：
     * 运行头上 {@code total_rules} 就是明细行数，零行的话那句「为什么没判」
     * 在库里没有任何落脚处 —— {@code qlzg_review} 没有 {@code error_msg} 列，
     * 原因只能落在明细行上（{@code QlzgReviewRunDO#errorMsg} 上那条纪律的原话）。
     */
    private static QlzgReviewVerdict emptyRuleSetVerdict(String ruleSetVersion, Long reportId,
                                                         long durationMs) {
        String reason = "本次复核没有判定任何规则：当前机构的规则集为空"
                + "（tenant_id IN (0, 当前租户) 里没有一条 enabled != 0 的规则）。"
                + "这不是「报告没有问题」，是压根没跑检查。报告 " + reportId + "。";
        // 🔴 打 ERROR 而不是 WARN：这一条影响的是【该租户的每一份报告】，
        //    而它只可能是脚本 07 没跑或有人把 48 条全停用了，两种都要人去修
        log.error("[emptyRuleSetVerdict][报告({}) 的规则集为空，本次运行记为 FAILED]", reportId);
        return QlzgReviewVerdict.of(ruleSetVersion,
                List.of(QlzgRuleOutcome.error(RULE_CODE_NO_RULES, null, reason, null)),
                durationMs);
    }

}
