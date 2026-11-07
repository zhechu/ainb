package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewRunMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewEngine;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewVerdict;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleOutcome;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.GATE_C_BLOCKED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_FAILED;

/**
 * 闸 C 实现 —— 三档的执行 / 落库 / 判定
 *
 * <p>设计记录（为什么挂这条边、为什么 {@code REQUIRES_NEW}、为什么只认
 * {@code review_mode_effective}）全在 {@link QlzgReviewGateService} 的类注释里，这里只记
 * <b>实现层</b>才看得见的四件事。
 *
 * <h3>🔴 一、落库的六步<b>顺序</b>不能换</h3>
 * <ol>
 * <li>插 {@code qlzg_review} 运行头 —— 必须先插，明细行的 {@code review_id} 要用它的 id；</li>
 * <li>{@code insertBatch} 明细 —— 🔴 批量插入是<b>保序</b>的，于是 {@code id} 升序天然等于
 *     规则的 {@code sort} 顺序，明细表不需要 {@code sort} 列
 *     （{@code QlzgReviewRunMapper} 类注释第三条）；</li>
 * <li><b>回读</b>本次的 BLOCK 命中行；</li>
 * <li>回读<b>上一次</b>运行的 BLOCK 命中行，把妥善豁免过的结转过来；</li>
 * <li>数 {@code blocksFinalizeNow()}；</li>
 * <li>返回 {@link QlzgReviewGateResult}。</li>
 * </ol>
 *
 * <p>🔴 第 ③ 步的<b>回读</b>不是多余的一次查询，它同时办成两件事：
 * 拿到新行的 {@code id}（第 ④ 步 {@code markWaived} 要按 id 改），
 * 以及拿到 {@code hit_detail} 的<b>库侧文本</b>。
 * 后者是结转判据成立的唯一方式：{@code hit_detail} 是 MySQL 的 {@code json} 列，
 * 存进去会按键长与字节序<b>归一</b>，于是内存里那个 {@code QlzgRuleOutcome#hitDetail()}
 * 与回读出来的字串<b>逐字不同</b>（键序可能不一样）。
 * 拿内存的那一份去比库里的上一次，结转<b>永远不成立</b> ——
 * 表现是技术负责人每定稿一次就要把 12 条 BLOCK 重新豁免一遍，
 * 而「豁免」要写理由、要担责，逼人重复做等于逼人复制粘贴，
 * 复制粘贴的理由不是理由。两侧都从库里读，比的就是同一种归一化之后的文本。
 *
 * <h3>🔴 二、{@code REQUIRES_NEW} 的模板<b>每次现建</b>，不做成字段</h3>
 * 做成字段要么靠 {@code @PostConstruct}（Mockito 的 {@code @InjectMocks} 不调它，
 * 于是单测里那个字段恒为 {@code null}），要么靠构造器注入
 * （与本模块其余 Service 的 {@code @Resource} 字段注入风格不一致，
 * 且要把五个依赖全塞进构造器）。
 * {@code TransactionTemplate} 只是一个持有 {@code PlatformTransactionManager}
 * 与传播行为的小对象，而定稿是一个<b>低频</b>动作，现建的成本可以忽略。
 *
 * <h3>🔴 三、上一次运行的 id 在<b>内层事务开之前</b>读</h3>
 * 见 {@link QlzgReviewGateResult} 的类注释：外层 {@code finalizeReport} 的事务是
 * MySQL 默认的 REPEATABLE READ，读视图在它<b>第一次查询</b>那一刻就定了，
 * 看不见内层事务之后提交的东西。所以「先落库、回到外层再数一遍」会数出 0。
 * 同理，「上一次是哪一次」这个事实也必须在进内层之前取定 ——
 * 内层里已经插了新的运行头，那时再 {@code selectLatestByReportId} 取到的
 * 就是<b>本次</b>那一行，结转会变成「拿自己比自己」，恒成立，
 * 于是<b>每一次</b>定稿都会把上一次的豁免无条件搬过来，
 * 连事实已经变了的（面积从 120 改成 135）也搬 ——
 * 而那一次豁免是对着另一批数字做出的判断。
 *
 * <h3>⚠️ 四、OFF 档下 {@code requireTraced} 排在落 SKIPPED 行<b>之前</b></h3>
 * §11.9.2.4 的伪码是反过来的（先 {@code recordSkipped} 再 {@code requireTraced}）。
 * 这里刻意换序：一次<b>没有被任何留痕授权</b>的跳过，不该在档案里留下一行
 * 「我们跳过了」—— 那一行与「被授权地跳过」在库里长得一模一样，
 * 而 {@code REVIEW_OFF_UNTRACED} 要说的恰恰是「这一份没有授权」。
 * 与 BLOCK 那一路不同，这里没有任何后续流程需要那一行
 * （没有清单可豁免、没有黄条要显示），所以不写它什么都不损失。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewGateServiceImpl implements QlzgReviewGateService {

    /**
     * 结转判据里 {@code rule_code} 与 {@code hit_detail} 之间的分隔符
     *
     * <p>🔴 用 {@code \u0000} 而不是 {@code "|"} 这类可见字符：
     * {@code rule_code} 是 {@code varchar(16)}、{@code hit_detail} 是一段任意 JSON，
     * 拼在一起会撞（规则 {@code R1} + 明细 {@code "2…"} 与规则 {@code R12} + 明细 {@code "…"}
     * 可能是同一个串）。撞了的后果是<b>把 A 规则的豁免结转给 B 规则</b>，
     * 而两者在库里都是一行「已豁免」，看不出来。
     * NUL 不可能出现在 JSON 文本里，所以它是个安全的分隔符
     */
    private static final char CARRY_KEY_SEP = '\u0000';

    @Resource
    private QlzgReviewEngine qlzgReviewEngine;
    @Resource
    private QlzgReviewMapper qlzgReviewMapper;
    @Resource
    private QlzgReviewRunMapper qlzgReviewRunMapper;
    @Resource
    private QlzgReviewWaiverService qlzgReviewWaiverService;

    // 🔴 字段名 transactionManager 就是那个 Bean 自己的名字，不构成撞名
    //    （QlzgResourceFieldNameGuardTest 查的是「撞了【别的类型】的 Bean 名」）
    @Resource
    private PlatformTransactionManager transactionManager;

    @Override
    public Long runGateC(QlzgReportDO report) {
        // 🔴 只读 review_mode_effective，绝不重新解析三级配置，理由见接口类注释第四条
        QlzgReviewModeEnum mode = QlzgReviewModeEnum.of(report.getReviewModeEffective());
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        // 🔴 时间戳取一次、共用：运行头的 triggered_at 与（OFF 档下）留痕行的时刻
        //    不该差几毫秒，而「哪一刻决定不跑」在 30 年尺度上不该有毫秒级的自相矛盾
        LocalDateTime now = LocalDateTime.now();

        if (!mode.runsRules()) {
            // ========== OFF：一次都不跑，但必须有一行档案，且必须已被留痕授权 ==========
            qlzgReviewWaiverService.requireTraced(report);
            return persistSkipped(report, mode, userId, now);
        }

        // ========== ENFORCE / ADVISORY：都真跑，差别只在跑完之后拦不拦 ==========
        QlzgReviewVerdict verdict = qlzgReviewEngine.evaluate(report);
        // 🔴 结转的「上一次」必须在进内层事务【之前】取定，理由见类注释第三条
        Long previousReviewId = latestReviewIdOf(report.getId());
        QlzgReviewGateResult result = persistVerdict(report, mode, verdict,
                previousReviewId, userId, now);

        if (!mode.bypassesGateC()) {
            // 🔴 两道判据的【顺序】不能换：FAILED 排在 BLOCK 计数之前。
            //    一次 FAILED 的运行完全可能 block_count = 0（炸在第 1 条，后面 27 条没跑），
            //    先看计数的话「复核炸了」会被当成「复核通过」，全程 200 无异常
            if (!verdict.hasVerdict()) {
                throw exception(REVIEW_RUN_FAILED, verdict.erroredCount());
            }
            if (result.blockCountUnwaived() > 0) {
                throw exception(GATE_C_BLOCKED, result.blockCountUnwaived());
            }
        } else if (!verdict.hasVerdict() || result.blockCountUnwaived() > 0) {
            // 🔴 ADVISORY 档【照跑不拦】，但要把放行了什么说出来：
            //    这一行是 §11.9.2.5 那张表要求「黄条常驻」的服务端对应物，
            //    而技术负责人在 L2 界面上要逐条勾选确认的正是这批
            log.info("[runGateC][报告({}) 在 {} 档下放行：run_status={}，未清零 BLOCK {} 条，"
                            + "复核运行({})]",
                    report.getId(), mode.getMode(), verdict.runStatus().getStatus(),
                    result.blockCountUnwaived(), result.reviewId());
        }
        return result.reviewId();
    }

    @Override
    public boolean blocksOnViolation(QlzgReportDO report) {
        return !QlzgReviewModeEnum.of(report.getReviewModeEffective()).bypassesGateC();
    }

    // ==================== 落库 ====================

    /**
     * ENFORCE / ADVISORY 档：把结论写成一行运行头 + N 行明细，返回闸 C 的判据
     *
     * <p>🔴 整个方法体跑在 {@code REQUIRES_NEW} 里，<b>且计数在内层算完</b> ——
     * 见 {@link QlzgReviewGateResult} 的类注释（外层 REPEATABLE READ 的读视图
     * 看不见内层提交的东西）
     */
    private QlzgReviewGateResult persistVerdict(QlzgReportDO report, QlzgReviewModeEnum mode,
                                                QlzgReviewVerdict verdict, Long previousReviewId,
                                                Long userId, LocalDateTime now) {
        return requiresNew().execute(status -> {
            QlzgReviewDO head = newHead(report, mode, userId, now);
            head.setRuleSetVersion(verdict.ruleSetVersion());
            head.setTotalRules(verdict.totalRules());
            head.setBlockCount(verdict.blockCount());
            head.setWarnCount(verdict.warnCount());
            head.setInfoCount(verdict.infoCount());
            // 🔴 passed 一律取引擎算出来的那个：三值语义由 QlzgReviewVerdict#of 唯一决定，
            //    这里【不许】按档位改写它（ADVISORY 下顺手写 1 就是造假，见 QlzgReviewDO 类注释）
            head.setPassed(verdict.passed());
            head.setRunStatus(verdict.runStatus().getStatus());
            head.setDurationMs(clampDuration(verdict.durationMs()));
            qlzgReviewMapper.insert(head);

            List<QlzgReviewRunDO> rows = toRows(head.getId(), verdict.outcomes());
            if (!rows.isEmpty()) {
                qlzgReviewRunMapper.insertBatch(rows);
            }
            return new QlzgReviewGateResult(head.getId(),
                    carryOverAndCount(head.getId(), previousReviewId));
        });
    }

    /**
     * OFF 档：只写一行 {@code SKIPPED} 的运行头，<b>零行明细</b>
     *
     * <p>🔴 {@code total_rules = 0} 且<b>一行明细都不写</b>：那一列的定义就是明细行数
     * （{@code QlzgReviewVerdict} 的 {@code totalRules} 参数注释），
     * 写 48 而零行明细会让工作台显示「本次参与判定 48 条」加一张空表。
     * 而「48 条一条都没判」这件事在 OFF 档下<b>不需要</b>解释 ——
     * 灰条上那句「本机构已关闭机器复核（张三，2026-03-14）」就是解释
     * （§11.9.2.6 第 4 条），它读的是 {@code qlzg_review_waiver}，不是明细行。
     *
     * <p>🔴 {@code rule_set_version} 留 {@code NULL}：没有查过任何一条规则，
     * 给一个指纹等于宣称「这份报告是按那一版规则判的」，而它压根没被判。
     * ⚠️ 与 FAILED 那一路<b>相反</b>：FAILED 的行照样带指纹，
     * 因为它占着档案里的一行，版本 diff 红标要能回答「按哪一版判的」
     * （{@code QlzgReviewVerdict} 的 {@code ruleSetVersion} 参数注释）
     *
     * <p>🔴 {@code duration_ms} 写 <b>0</b> 而不是 {@code NULL}：
     * {@code QlzgReviewDO#getDurationMs} 的注释点名要求 OFF 档也写，
     * 它是运维区分「引擎慢」与「引擎压根没被调用」的唯一便宜手段
     */
    private Long persistSkipped(QlzgReportDO report, QlzgReviewModeEnum mode,
                                Long userId, LocalDateTime now) {
        return requiresNew().execute(status -> {
            QlzgReviewDO head = newHead(report, mode, userId, now);
            head.setRuleSetVersion(null);
            head.setTotalRules(0);
            head.setBlockCount(0);
            head.setWarnCount(0);
            head.setInfoCount(0);
            // 🔴 NULL 而不是 0：把 NULL 写成 0 会让「本机构复核通过率」的分母里
            //    混进根本没跑过的报告，而那个数字要拿去做续约谈判（§11.14.2）
            head.setPassed(null);
            head.setRunStatus(QlzgReviewRunStatusEnum.SKIPPED.getStatus());
            head.setDurationMs(0);
            qlzgReviewMapper.insert(head);
            log.info("[persistSkipped][报告({}) 在 OFF 档下定稿，写一行 SKIPPED 的复核运行({})，"
                            + "零行明细，授权它的留痕行({})]",
                    report.getId(), head.getId(), report.getReviewWaiverId());
            return head.getId();
        });
    }

    /**
     * 三档共用的运行头骨架 —— 只填<b>与档位无关</b>的那几列
     *
     * <p>🔴 {@code report_version_id} 一律留 {@code NULL}：闸 C 发生在版本快照写入<b>之前</b>
     * （{@code QlzgReviewDO#getReportVersionId} 的注释：挪到快照之后，
     * 「拦」就变成「先放行再记录」），所以那一刻还没有版本行可指
     *
     * <p>🔴 {@code run_no} 同样留 {@code NULL}，MVP 不生成它：
     * 那一列可空（脚本 05），而生成它要新加一个单据码 + 一个按报告计数的发号器
     * （并发下要防重号，见 I1 修过的那个「行锁锁住了读、没锁住计数」）。
     * 「这是第几次运行」这个档案问题由 {@code id} + {@code create_time}
     * + {@code rule_set_version} 三者已经答得出来
     *
     * <p>🔴 {@code l1_*} / {@code l2_*} / {@code l3_*} / {@code chain_*} / {@code bpm_*}
     * 一律<b>不赋值</b>：MVP 恒为 NULL，随 {@code workflow} 模块移到 I30
     * （{@code QlzgReviewDO} 类注释第四条）
     */
    private static QlzgReviewDO newHead(QlzgReportDO report, QlzgReviewModeEnum mode,
                                        Long userId, LocalDateTime now) {
        QlzgReviewDO head = new QlzgReviewDO();
        head.setReportId(report.getId());
        head.setReportVersionId(null);
        head.setRunNo(null);
        head.setGateCMode(mode.getMode());
        head.setTriggeredBy(userId);
        head.setTriggeredAt(now);
        return head;
    }

    /**
     * 把逐条结局转成明细行
     *
     * <p>🔴 {@code waived} 显式写 0 而不是留 {@code null}：那一列是
     * {@code tinyint NOT NULL DEFAULT 0}，靠默认值也能落对，
     * 但「新行一律未豁免」这句话写在代码里比写在 DDL 里更容易被下一个改这段代码的人看见 ——
     * 而 {@code waived_by} / {@code waive_reason} 两列<b>必须</b>留 {@code null}：
     * 三列同时非空才算豁免（{@link QlzgReviewRunDO#waivedProperly()}），
     * 给它们填任何东西都会让一行刚跑出来的命中看起来像「已经被人放行过了」
     *
     * <p>🔴 {@code severity} 直接透传 {@code null}（脚本 25 之后本列可空）：
     * 两种来源见 {@code QlzgReviewRunDO#getSeverity} 的注释，
     * 而<b>不许</b>在这里回落一个档位 —— {@code QlzgRuleRunner} 与
     * {@code QlzgRuleSeverityEnum#of} 两处都已经把「不猜」写成了纪律
     */
    private static List<QlzgReviewRunDO> toRows(Long reviewId, List<QlzgRuleOutcome> outcomes) {
        List<QlzgReviewRunDO> rows = new ArrayList<>(outcomes.size());
        for (QlzgRuleOutcome outcome : outcomes) {
            QlzgReviewRunDO row = new QlzgReviewRunDO();
            row.setReviewId(reviewId);
            row.setRuleCode(outcome.ruleCode());
            row.setSeverity(outcome.severity() == null ? null : outcome.severity().getSeverity());
            row.setHit(outcome.hitFlag());
            row.setHitDetail(outcome.hitDetail());
            row.setSectionCode(outcome.sectionCode());
            row.setFieldKey(outcome.fieldKey());
            row.setMessage(outcome.message());
            row.setSuggestion(outcome.suggestion());
            row.setErrorMsg(outcome.errorMsg());
            row.setWaived(0);
            rows.add(row);
        }
        return rows;
    }

    /**
     * 把上一次运行里<b>妥善豁免过</b>的 BLOCK 结转到本次，然后数出未清零的条数
     *
     * <p>🔴 结转写的是<b>原</b> {@code waived_by} 与<b>原</b> {@code waive_reason}：
     * 这不是一次新的决定，是同一次决定在<b>另一批行</b>上的延续。
     * 填成当前操作人的话，档案里会多出一次「技术负责人在这次定稿时豁免了 12 条」，
     * 而他这次做的事只是点了「定稿」—— 一句他没做过的签字，
     * 而 {@code waive_reason} 那一列是 30 年后唯一能回答「当时为什么放行」的东西。
     *
     * <p>🔴 判据是 {@code rule_code} <b>加上</b> {@code hit_detail} 逐字相等
     * （{@code QlzgReviewRunMapper#selectBlockingRows} 的注释）：
     * 事实变了就必须重新豁免。比不相等时的行为是「不结转」，那是<b>安全</b>的方向 ——
     * 最坏结果是多要求技术负责人点一次，而不是放过一条该拦的 BLOCK。
     *
     * <p>⚠️ 两侧都从<b>库里</b>读，理由见类注释第一条
     *
     * @param reviewId         本次运行的 id
     * @param previousReviewId 上一次运行的 id，可为 {@code null}（首次复核）
     * @return 未清零的 BLOCK 条数，闸 C 的判据（{@code > 0} 且 ENFORCE 档即拦）
     */
    private int carryOverAndCount(Long reviewId, Long previousReviewId) {
        List<QlzgReviewRunDO> fresh = qlzgReviewRunMapper.selectBlockingRows(reviewId);
        if (previousReviewId != null && !fresh.isEmpty()) {
            Map<String, QlzgReviewRunDO> waivedBefore = new HashMap<>();
            for (QlzgReviewRunDO row : qlzgReviewRunMapper.selectBlockingRows(previousReviewId)) {
                if (row.waivedProperly()) {
                    // 🔴 putIfAbsent：同一个 rule_code + hit_detail 在上一次里不该出现两行，
                    //    真出现了（有人直接往库里插了重复明细）取第一行就够了 ——
                    //    两行的理由原文可能不同，而结转只需要「有一条被妥善豁免过」这个事实
                    waivedBefore.putIfAbsent(carryKeyOf(row), row);
                }
            }
            for (QlzgReviewRunDO row : fresh) {
                QlzgReviewRunDO source = waivedBefore.get(carryKeyOf(row));
                if (source == null) {
                    continue;
                }
                // 🔴 markWaived 带 CAS（WHERE waived <> 1），返回 1 才认：
                //    刚插出来的行必然是 0，所以返回 0 只可能是这一行被别人动过 ——
                //    此时【不】改内存里的那一份，让下面的计数按库里的真相算
                if (qlzgReviewRunMapper.markWaived(row.getId(),
                        source.getWaivedBy(), source.getWaiveReason()) == 1) {
                    row.setWaived(QlzgReviewRunDO.FLAG_TRUE);
                    row.setWaivedBy(source.getWaivedBy());
                    row.setWaiveReason(source.getWaiveReason());
                } else {
                    log.warn("[carryOverAndCount][明细({}) 结转豁免时 CAS 失败，按未豁免计数]",
                            row.getId());
                }
            }
        }
        int unwaived = 0;
        for (QlzgReviewRunDO row : fresh) {
            if (row.blocksFinalizeNow()) {
                unwaived++;
            }
        }
        return unwaived;
    }

    private static String carryKeyOf(QlzgReviewRunDO row) {
        return row.getRuleCode() + CARRY_KEY_SEP + (row.getHitDetail() == null ? "" : row.getHitDetail());
    }

    // ==================== 杂项 ====================

    /**
     * 这份报告<b>上一次</b>运行的 id，可为 {@code null}
     *
     * <p>🔴 必须在<b>内层事务开之前</b>调，理由见类注释第三条
     */
    private Long latestReviewIdOf(Long reportId) {
        QlzgReviewDO latest = qlzgReviewMapper.selectLatestByReportId(reportId);
        return latest == null ? null : latest.getId();
    }

    /**
     * 现建一个 {@code REQUIRES_NEW} 的模板，理由见类注释第二条
     */
    private TransactionTemplate requiresNew() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    /**
     * 引擎给的耗时是 {@code long}，而 {@code duration_ms} 那一列是 {@code int}
     *
     * <p>⚠️ 收窄要<b>夹</b>而不是直接强转：直接转的话一个超过 21 亿毫秒
     * （约 24.8 天，只可能是单调钟或计时逻辑坏了）的值会变成<b>负数</b>，
     * 而工作台上「本次复核跑了 -1 毫秒」读起来像档案写坏了
     */
    private static Integer clampDuration(long durationMs) {
        if (durationMs <= 0L) {
            return 0;
        }
        return durationMs > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) durationMs;
    }

}
