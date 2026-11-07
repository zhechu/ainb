package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewRunMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewEngine;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewVerdict;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleOutcome;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Collection;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.GATE_C_BLOCKED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_OFF_UNTRACED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_FAILED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgReviewGateServiceImpl} 的单元测试 —— 闸 C 的<b>落库</b>那一半
 *
 * <h3>🔴 与 {@code QlzgReportStateMachineTest} 的分工，两边不要重复</h3>
 * 那边把本 Service 整个 mock 掉，钉的是「定稿入口上两组闸的<b>顺序</b>与<b>降级口径</b>」；
 * 这边把引擎与两张表的 Mapper mock 掉，钉的是<b>档案的形状</b>：
 * 三档各写什么、两道判据谁先谁后、豁免怎么结转。
 * 于是那边的 {@code verifyNoInteractions(qlzgReviewGateService)} 与这边的
 * {@code verifyNoInteractions(qlzgReviewEngine)} 说的是两件不同的事。
 *
 * <h3>⚠️ 本类里有三条断言只能靠 mock 成立，换成 H2 反而测不出来</h3>
 * <ul>
 * <li>{@link Commit#blockedFinalizeStillCommitsTheArchiveRows}：「被拦下的那一次已经提交」
 *     在真库里表现为「抛了异常但行还在」，而 H2 单测的事务边界与 MySQL 的
 *     {@code REPEATABLE READ} 读视图<b>不是一回事</b> —— 用 {@code @Transactional} 的
 *     DB 测试跑，外层回滚会把内层一起卷走，那条断言会假绿；</li>
 * <li>{@link CarryOver#previousRunIdIsReadBeforeTheInnerTransactionOpens}：
 *     这条纪律的动机（外层读视图看不见内层提交的东西）在 H2 上压根不存在，
 *     只有 {@code InOrder} 能把顺序钉住；</li>
 * <li>{@link CarryOver#bothSidesOfTheCarryKeyComeFromTheDatabase}：
 *     MySQL 的 {@code json} 列按键长与字节序<b>归一</b>，而 H2 没有 {@code json} 类型 ——
 *     在 H2 上比的就是逐字相等的两份文本，那条缺陷（拿内存里的 hitDetail 当结转键）
 *     永远复现不出来。这里用「内存里的键序与库里的不同」把它造出来。</li>
 * </ul>
 *
 * @author 走进新时代
 */
@DisplayName("闸 C 实现：三档的档案形状 + 两道判据的顺序 + 豁免结转")
class QlzgReviewGateServiceImplTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;

    /** 本次运行头的 id，由下面 {@code insert} 的 {@code thenAnswer} 回填 */
    private static final Long NEW_REVIEW_ID = 5120L;

    /** 上一次运行的 id（预览那一次），豁免结转要从它身上搬 */
    private static final Long PREVIOUS_REVIEW_ID = 4096L;

    private static final String RULE_SET_VERSION = "9f2c1a7b4e8d5036f1ab2c3d4e5f6071";

    /** 规则 R07 命中时的判定明细，内存里的这一份键序是<b>乱</b>的（见类注释第三条） */
    private static final String DETAIL_IN_MEMORY = "{\"buildingArea\":135,\"deviation\":0.21}";

    /** 同一份明细从 MySQL 的 {@code json} 列里读回来的样子：键长升序归一过 */
    private static final String DETAIL_IN_DATABASE = "{\"deviation\":0.21,\"buildingArea\":135}";

    private static final Long TECH_LEAD_ID = 9001L;

    private static final String WAIVE_REASON = "机构制度第 12 条允许编号沿用改制前的旧序列";

    @Mock
    private QlzgReviewEngine qlzgReviewEngine;
    @Mock
    private QlzgReviewMapper qlzgReviewMapper;
    @Mock
    private QlzgReviewRunMapper qlzgReviewRunMapper;
    @Mock
    private QlzgReviewWaiverService qlzgReviewWaiverService;

    /**
     * 🔴 这个 mock 存在的意义<b>不是</b>提供事务，而是让「内层事务提交了没有」变成可断言的
     *
     * <p>{@code TransactionTemplate#execute} 会调 {@code getTransaction} → 回调 → {@code commit}，
     * 回调里抛异常则改调 {@code rollback}。于是在 mock 上：
     * {@code commit} 被调过 = 那批档案行已经落定；{@code rollback} 被调过 = 它们没了。
     * 「被 BLOCK 拦下的那一次也要留下档案」这句承诺，
     * 只有把它翻译成 {@code verify(commit)} + {@code verify(never()).rollback} 才钉得住
     */
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private QlzgReviewGateServiceImpl service;

    @Captor
    private ArgumentCaptor<QlzgReviewDO> headCaptor;
    @Captor
    private ArgumentCaptor<Collection<QlzgReviewRunDO>> rowsCaptor;

    // ==================== 一、三档各写什么 ====================

    @Nested
    @DisplayName("档案形状：运行头 + 明细行")
    class Shape {

        @Test
        @DisplayName("ENFORCE 全过 → OK 且 passed = 1，明细行逐列照抄引擎给的结局")
        void enforceWritesTheVerdictVerbatim() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneWarnHit());

            Long reviewId = service.runGateC(report(QlzgReviewModeEnum.ENFORCE));

            assertEquals(NEW_REVIEW_ID, reviewId,
                    "三档都返回本次运行头的 id：调用方要拿它决定写不写 gate_c_bypassed_run_id");
            verify(qlzgReviewMapper).insert(headCaptor.capture());
            QlzgReviewDO head = headCaptor.getValue();
            assertEquals(REPORT_ID, head.getReportId());
            assertEquals(RULE_SET_VERSION, head.getRuleSetVersion());
            assertEquals(2, head.getTotalRules());
            assertEquals(0, head.getBlockCount());
            assertEquals(1, head.getWarnCount());
            assertEquals(0, head.getInfoCount());
            assertEquals(QlzgReviewDO.PASSED_YES, head.getPassed());
            assertEquals(QlzgReviewRunStatusEnum.OK.getStatus(), head.getRunStatus());
            assertEquals(QlzgReviewModeEnum.ENFORCE.getMode(), head.getGateCMode());
            assertEquals(41, head.getDurationMs());
            assertNotNull(head.getTriggeredAt());
            // 🔴 这两列一律 NULL 是有理由的，不是「还没写」：
            //    report_version_id —— 闸 C 跑在版本快照【之前】，那一刻还没有版本行可指；
            //    run_no —— MVP 不生成它，「第几次运行」由 id + create_time + 指纹已经答得出来
            assertNull(head.getReportVersionId());
            assertNull(head.getRunNo());
            verify(transactionManager).commit(any());

            verify(qlzgReviewRunMapper).insertBatch(rowsCaptor.capture());
            List<QlzgReviewRunDO> rows = List.copyOf(rowsCaptor.getValue());
            assertEquals(2, rows.size(), "明细行数必须等于 total_rules，工作台是并排显示的");
            for (QlzgReviewRunDO row : rows) {
                assertEquals(NEW_REVIEW_ID, row.getReviewId(),
                        "明细行的 review_id 要用刚插出来的运行头 id，所以运行头必须先插");
                // 🔴 新行一律未豁免，且 waived_by / waive_reason 必须是 NULL：
                //    三列同时非空才算豁免（waivedProperly），给它们填任何东西
                //    都会让一行刚跑出来的命中看起来像「已经被人放行过了」
                assertEquals(0, row.getWaived());
                assertNull(row.getWaivedBy());
                assertNull(row.getWaiveReason());
            }
            QlzgReviewRunDO passed = rows.get(0);
            assertEquals("R09", passed.getRuleCode());
            assertEquals(QlzgRuleSeverityEnum.INFO.getSeverity(), passed.getSeverity());
            assertEquals(0, passed.getHit());
            assertNull(passed.getMessage(), "未命中的行不给文案：绿勾后面挂一句「编号与制度不符」是事故");
            assertNull(passed.getSuggestion());
            QlzgReviewRunDO hit = rows.get(1);
            assertEquals("R07", hit.getRuleCode());
            assertEquals(QlzgRuleSeverityEnum.WARN.getSeverity(), hit.getSeverity());
            assertEquals(QlzgReviewRunDO.FLAG_TRUE, hit.getHit());
            assertEquals(DETAIL_IN_MEMORY, hit.getHitDetail());
            assertEquals("building_area", hit.getFieldKey());
            assertEquals("报告编号与机构制度不符", hit.getMessage());
            assertEquals("去内控配置页改一下编号规则", hit.getSuggestion());
        }

        @Test
        @DisplayName("🔴 ADVISORY 下有 BLOCK 未清零 → passed 照样写 0（passed 是事实，不是许可）")
        void passedIsAFactNotAPermission() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));

            service.runGateC(report(QlzgReviewModeEnum.ADVISORY));

            verify(qlzgReviewMapper).insert(headCaptor.capture());
            QlzgReviewDO head = headCaptor.getValue();
            assertEquals(QlzgReviewModeEnum.ADVISORY.getMode(), head.getGateCMode());
            assertEquals(QlzgReviewDO.PASSED_NO, head.getPassed(),
                    "接口类注释那张表里最容易写错的一格：ADVISORY 档下顺手写成 1 好让状态机过去，"
                            + "30 年后档案里全是「复核通过」，而那 12 条一条都没处置");
            assertEquals(1, head.getBlockCount());
            assertEquals(QlzgReviewRunStatusEnum.OK.getStatus(), head.getRunStatus());
        }

        @Test
        @DisplayName("OFF → 一行 SKIPPED，passed 是 NULL、指纹是 NULL、零行明细，且引擎一次都没被调")
        void offWritesASkippedHeadWithZeroDetailRows() {
            givenInsertAssignsNewReviewId();

            Long reviewId = service.runGateC(report(QlzgReviewModeEnum.OFF));

            assertEquals(NEW_REVIEW_ID, reviewId,
                    "OFF 档也要返回 id：那一行 SKIPPED 同样占着档案里的一格");
            verifyNoInteractions(qlzgReviewEngine);
            verify(qlzgReviewWaiverService).requireTraced(any(QlzgReportDO.class));
            verify(qlzgReviewMapper).insert(headCaptor.capture());
            QlzgReviewDO head = headCaptor.getValue();
            assertEquals(QlzgReviewRunStatusEnum.SKIPPED.getStatus(), head.getRunStatus());
            assertEquals(QlzgReviewModeEnum.OFF.getMode(), head.getGateCMode());
            assertEquals(0, head.getTotalRules());
            assertEquals(0, head.getBlockCount());
            assertNull(head.getPassed(),
                    "NULL 而不是 0：写成 0 会让「本机构复核通过率」的分母里混进根本没跑过的报告，"
                            + "而那个数字要拿去给客户做续约谈判");
            assertNull(head.getRuleSetVersion(),
                    "没查过任何一条规则，给一个指纹等于宣称「这份报告是按那一版规则判的」");
            assertEquals(0, head.getDurationMs(),
                    "0 而不是 NULL：它是运维区分「引擎慢」与「引擎压根没被调用」的唯一便宜手段");
            // 🔴 一行明细都不写：total_rules = 0 而明细 48 行的话，
            //    工作台会显示「本次参与判定 48 条」加一张空表
            verify(qlzgReviewRunMapper, never()).insertBatch(any());
            verify(transactionManager).commit(any());
        }

        @Test
        @DisplayName("OFF 而无留痕 → REVIEW_OFF_UNTRACED，且【一行都不落】（requireTraced 排在落库之前）")
        void offWithoutATraceLeavesNothingBehind() {
            doThrow(new ServiceException(REVIEW_OFF_UNTRACED))
                    .when(qlzgReviewWaiverService).requireTraced(any(QlzgReportDO.class));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.OFF)));

            assertEquals(REVIEW_OFF_UNTRACED.getCode(), ex.getCode());
            verify(qlzgReviewMapper, never()).insert(any(QlzgReviewDO.class));
            // 🔴 事务管理器一次都没被碰过 = REQUIRES_NEW 压根没开 = 什么都没提交。
            //    这里与 BLOCK 那一路【刻意相反】：一次没有被任何留痕授权的跳过，
            //    不该在档案里留下一行「我们跳过了」—— 那一行与「被授权地跳过」在库里长得一模一样
            verifyNoInteractions(transactionManager);
            verifyNoInteractions(qlzgReviewEngine);
        }

        @Test
        @DisplayName("严重度为空的那条结局 → severity 列原样写 NULL，不回落任何一档")
        void aNullSeverityIsPassedThroughNotDefaulted() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(
                    QlzgReviewVerdict.of(RULE_SET_VERSION, List.of(QlzgRuleOutcome.error(
                            "R13", null, "规则行 severity 列为空", "{}")), 5L));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            assertEquals(REVIEW_RUN_FAILED.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper).insertBatch(rowsCaptor.capture());
            QlzgReviewRunDO row = rowsCaptor.getValue().iterator().next();
            assertNull(row.getSeverity(),
                    "回落成 BLOCK 的话，一条配置残缺的规则会永久拦住每一份报告；"
                            + "回落成 INFO 的话它会被静默忽略。两个方向都是猜，所以两个都不许");
            assertEquals(0, row.getHit(),
                    "炸掉的那条 hit 写 0：我们【不知道】它会不会命中，写 1 等于替它编一个结论");
            assertEquals("规则行 severity 列为空", row.getErrorMsg());
        }
    }

    // ==================== 二、两道判据的顺序，与 REQUIRES_NEW 的边界 ====================

    @Nested
    @DisplayName("ENFORCE 档：拦不拦")
    class Commit {

        @Test
        @DisplayName("🔴 FAILED 排在 BLOCK 计数【之前】——一次跑炸的运行 block_count 恰恰是 0")
        void failedPrecedesTheBlockCount() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneErroredRule());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID)).thenReturn(List.of());

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            assertEquals(REVIEW_RUN_FAILED.getCode(), ex.getCode(),
                    "先数 BLOCK 的话这里会数到 0（炸掉那条 hit = 0），于是「复核炸了」被当成「复核通过」，"
                            + "报告定稿、全程 200 无异常，而档案里 run_status 明明写着 FAILED");
            verify(qlzgReviewMapper).insert(headCaptor.capture());
            assertEquals(QlzgReviewRunStatusEnum.FAILED.getStatus(), headCaptor.getValue().getRunStatus());
            assertNull(headCaptor.getValue().getPassed(),
                    "FAILED 时 passed 必须是 NULL：它是三值语义里的「我们不知道」，"
                            + "写成 0 会让「复核炸了」在统计上与「复核判出问题了」不可区分");
        }

        @Test
        @DisplayName("🔴 被 BLOCK 拦下的那一次【已经提交】——黄条与工作台的数据源就是它")
        void blockedFinalizeStillCommitsTheArchiveRows() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE),
                            blockRow(7002L, NEW_REVIEW_ID, "{\"reportNo\":\"X-2026-018\"}")));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            assertEquals(GATE_C_BLOCKED.getCode(), ex.getCode());
            verify(qlzgReviewMapper).insert(any(QlzgReviewDO.class));
            verify(qlzgReviewRunMapper).insertBatch(any());
            verify(transactionManager).commit(any());
            verify(transactionManager, never()).rollback(any());
            // 🔴 上面两句是本接口最贵那个决定的全部兑现方式：
            //    落库跟着外层 finalizeReport 一起回滚的话，「点定稿 → 被拦下」之后库里一行都没有，
            //    黄条没有数据来源、工作台打开是空的、技术负责人没有任何一行可以点豁免 ——
            //    而报错正叫他「逐条处置」。那是与 REVIEW_OFF_UNTRACED 同一种「没有出口的巷子」
        }

        @Test
        @DisplayName("ADVISORY 档照跑照记但不拦：有 BLOCK 未清零也返回 id")
        void advisoryRunsAndRecordsButDoesNotBlock() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));

            Long reviewId = service.runGateC(report(QlzgReviewModeEnum.ADVISORY));

            assertEquals(NEW_REVIEW_ID, reviewId);
            verify(transactionManager).commit(any());
        }

        @Test
        @DisplayName("ADVISORY 档跑炸了也不拦——降级降的是拦截，不是记录")
        void advisoryDoesNotBlockOnAFailedRunEither() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneErroredRule());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID)).thenReturn(List.of());

            Long reviewId = service.runGateC(report(QlzgReviewModeEnum.ADVISORY));

            assertEquals(NEW_REVIEW_ID, reviewId);
            verify(qlzgReviewMapper).insert(headCaptor.capture());
            assertEquals(QlzgReviewRunStatusEnum.FAILED.getStatus(), headCaptor.getValue().getRunStatus(),
                    "run_status 照样如实写 FAILED，报告页显示灰色问号。ADVISORY 的字面规定是「照跑不拦」");
        }

        @Test
        @DisplayName("🔴 #29⑤ 同一份报告在 ENFORCE 与 ADVISORY 下：引擎调用次数与落库的档案【逐列一致】")
        void advisoryAndEnforceProduceTheSameArchiveAndTheSameEngineCalls() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));

            assertEquals(GATE_C_BLOCKED.getCode(), assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE))).getCode());
            assertEquals(NEW_REVIEW_ID, service.runGateC(report(QlzgReviewModeEnum.ADVISORY)));

            // 🔴 本用例的主要内容就是这三句。降级降的是【拦截】，不是【记录】：
            //    ADVISORY 少跑一遍引擎的话，档案里那次运行的 total_rules / hit_detail
            //    与 ENFORCE 下就不是同一件事，而 30 年后没人能解释为什么
            //    「同一份报告、同一批规则」在两个档位下留下了两份不同的记录
            verify(qlzgReviewEngine, times(2)).evaluate(any(QlzgReportDO.class));
            verify(transactionManager, times(2)).commit(any());
            verify(transactionManager, never()).rollback(any());

            verify(qlzgReviewMapper, times(2)).insert(headCaptor.capture());
            QlzgReviewDO enforced = headCaptor.getAllValues().get(0);
            QlzgReviewDO advised = headCaptor.getAllValues().get(1);
            assertEquals(enforced.getRunStatus(), advised.getRunStatus());
            assertEquals(enforced.getTotalRules(), advised.getTotalRules());
            assertEquals(enforced.getBlockCount(), advised.getBlockCount());
            assertEquals(enforced.getPassed(), advised.getPassed(),
                    "passed 是【事实】不是许可：ADVISORY 下有 BLOCK 未清零也照样写 0");
            assertEquals(enforced.getRuleSetVersion(), advised.getRuleSetVersion());
            assertEquals(QlzgReviewModeEnum.ENFORCE.getMode(), enforced.getGateCMode(),
                    "两档唯一该分岔的那一列：档案要能回答「这一次是按哪一档跑的」");
            assertEquals(QlzgReviewModeEnum.ADVISORY.getMode(), advised.getGateCMode());

            verify(qlzgReviewRunMapper, times(2)).insertBatch(rowsCaptor.capture());
            assertEquals(describeRows(rowsCaptor.getAllValues().get(0)),
                    describeRows(rowsCaptor.getAllValues().get(1)),
                    "明细行逐列一致：规则码、严重度、命中与否、判定明细");
        }

        /** 明细行的可比形状：只取「这条规则判出了什么」那几列，id 与 review_id 不在内 */
        private String describeRows(Collection<QlzgReviewRunDO> rows) {
            StringBuilder out = new StringBuilder();
            for (QlzgReviewRunDO row : rows) {
                out.append(row.getRuleCode()).append('|').append(row.getSeverity()).append('|')
                        .append(row.getHit()).append('|').append(row.getHitDetail()).append('\n');
            }
            return out.toString();
        }
    }

    // ==================== 三、豁免结转 ====================

    @Nested
    @DisplayName("豁免结转：rule_code 加上 hit_detail 逐字相等")
    class CarryOver {

        @Test
        @DisplayName("上一次妥善豁免过、事实没变 → 结转，且写的是【原】签字人与【原】理由")
        void aProperlyWaivedRowCarriesOver() {
            givenInsertAssignsNewReviewId();
            givenPreviousRun(PREVIOUS_REVIEW_ID);
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.selectBlockingRows(PREVIOUS_REVIEW_ID))
                    .thenReturn(List.of(waivedRow(6001L, PREVIOUS_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.markWaived(7001L, TECH_LEAD_ID, WAIVE_REASON)).thenReturn(1);

            Long reviewId = service.runGateC(report(QlzgReviewModeEnum.ENFORCE));

            assertEquals(NEW_REVIEW_ID, reviewId, "唯一那条 BLOCK 已结转，未清零数为 0，不拦");
            verify(qlzgReviewRunMapper).markWaived(7001L, TECH_LEAD_ID, WAIVE_REASON);
            // 🔴 不许写成当前操作人：这不是一次新的决定，是同一次决定在另一批行上的延续。
            //    填成当前登录人的话，档案里会多出一次「他在这次定稿时豁免了这一条」，
            //    而他这次做的事只是点了「定稿」—— 一句他没做过的签字
        }

        @Test
        @DisplayName("事实变了（hit_detail 不同）→ 不结转，照拦")
        void aChangedFactDoesNotCarryOver() {
            givenInsertAssignsNewReviewId();
            givenPreviousRun(PREVIOUS_REVIEW_ID);
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.selectBlockingRows(PREVIOUS_REVIEW_ID))
                    .thenReturn(List.of(waivedRow(6001L, PREVIOUS_REVIEW_ID,
                            "{\"deviation\":0.09,\"buildingArea\":120}")));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            assertEquals(GATE_C_BLOCKED.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), any());
            // 🔴 比不相等时的方向是「不结转」，那是安全的一侧：
            //    最坏结果是多要求技术负责人点一次，而不是放过一条该拦的 BLOCK。
            //    面积从 120 改成 135 之后，那一次豁免是对着另一批数字做出的判断
        }

        @Test
        @DisplayName("上一次那行 waived = 1 但理由是空的 → 不算豁免，不结转")
        void aWaiverMissingItsReasonDoesNotCarryOver() {
            givenInsertAssignsNewReviewId();
            givenPreviousRun(PREVIOUS_REVIEW_ID);
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));
            QlzgReviewRunDO halfWaived = waivedRow(6001L, PREVIOUS_REVIEW_ID, DETAIL_IN_DATABASE);
            halfWaived.setWaiveReason("   ");
            when(qlzgReviewRunMapper.selectBlockingRows(PREVIOUS_REVIEW_ID))
                    .thenReturn(List.of(halfWaived));

            assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), any());
        }

        @Test
        @DisplayName("🔴 markWaived 的 CAS 返回 0 → 按未豁免计数，且【不】改内存里那一份")
        void aFailedCasIsCountedAsUnwaived() {
            givenInsertAssignsNewReviewId();
            givenPreviousRun(PREVIOUS_REVIEW_ID);
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            QlzgReviewRunDO fresh = blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE);
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID)).thenReturn(List.of(fresh));
            when(qlzgReviewRunMapper.selectBlockingRows(PREVIOUS_REVIEW_ID))
                    .thenReturn(List.of(waivedRow(6001L, PREVIOUS_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.markWaived(7001L, TECH_LEAD_ID, WAIVE_REASON)).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            assertEquals(GATE_C_BLOCKED.getCode(), ex.getCode(),
                    "刚插出来的行必然是 waived = 0，CAS 返回 0 只可能是这一行被别人动过。"
                            + "此时若顺手把内存里那一份也置成已豁免，闸 C 就会按一个库里不存在的状态放行");
            assertEquals(0, fresh.getWaived(), "内存里那一份必须原样不动，让计数按库里的真相算");
        }

        @Test
        @DisplayName("🔴 结转键的两侧都从【库里】读——内存里的 hit_detail 与 json 列归一后的不同")
        void bothSidesOfTheCarryKeyComeFromTheDatabase() {
            givenInsertAssignsNewReviewId();
            givenPreviousRun(PREVIOUS_REVIEW_ID);
            // 引擎给的这一份键序是乱的（DETAIL_IN_MEMORY），库里读回来的两份都是归一过的
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.selectBlockingRows(PREVIOUS_REVIEW_ID))
                    .thenReturn(List.of(waivedRow(6001L, PREVIOUS_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.markWaived(7001L, TECH_LEAD_ID, WAIVE_REASON)).thenReturn(1);

            service.runGateC(report(QlzgReviewModeEnum.ENFORCE));

            verify(qlzgReviewRunMapper).markWaived(7001L, TECH_LEAD_ID, WAIVE_REASON);
            // 🔴 拿内存里那个 QlzgRuleOutcome#hitDetail() 当本次的键，结转就【永远不成立】：
            //    表现是技术负责人每定稿一次就要把 12 条 BLOCK 重新豁免一遍，
            //    而「豁免」要写理由、要担责，逼人重复做等于逼人复制粘贴，复制粘贴的理由不是理由
        }

        @Test
        @DisplayName("🔴「上一次是哪一次」在内层事务【开之前】取定")
        void previousRunIdIsReadBeforeTheInnerTransactionOpens() {
            givenInsertAssignsNewReviewId();
            givenPreviousRun(PREVIOUS_REVIEW_ID);
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.selectBlockingRows(PREVIOUS_REVIEW_ID))
                    .thenReturn(List.of(waivedRow(6001L, PREVIOUS_REVIEW_ID, DETAIL_IN_DATABASE)));
            when(qlzgReviewRunMapper.markWaived(7001L, TECH_LEAD_ID, WAIVE_REASON)).thenReturn(1);

            service.runGateC(report(QlzgReviewModeEnum.ENFORCE));

            InOrder readThenOpenThenWrite = inOrder(qlzgReviewMapper, transactionManager);
            readThenOpenThenWrite.verify(qlzgReviewMapper).selectLatestByReportId(REPORT_ID);
            readThenOpenThenWrite.verify(transactionManager).getTransaction(any());
            readThenOpenThenWrite.verify(qlzgReviewMapper).insert(any(QlzgReviewDO.class));
            verify(qlzgReviewMapper, times(1)).selectLatestByReportId(anyLong());
            // 🔴 挪到内层里再读的话，那时已经插了新的运行头，
            //    selectLatestByReportId 取到的就是【本次】那一行 —— 结转变成「拿自己比自己」，恒成立，
            //    于是每一次定稿都会把上一次的豁免无条件搬过来，连事实已经变了的也搬
        }

        @Test
        @DisplayName("首次复核：没有上一次，就只回读本次那一批")
        void theFirstReviewHasNoPreviousRunToCarryFrom() {
            givenInsertAssignsNewReviewId();
            when(qlzgReviewEngine.evaluate(any(QlzgReportDO.class))).thenReturn(oneBlockHit());
            when(qlzgReviewRunMapper.selectBlockingRows(NEW_REVIEW_ID))
                    .thenReturn(List.of(blockRow(7001L, NEW_REVIEW_ID, DETAIL_IN_DATABASE)));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.runGateC(report(QlzgReviewModeEnum.ENFORCE)));

            assertEquals(GATE_C_BLOCKED.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, times(1)).selectBlockingRows(anyLong());
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), any());
        }
    }

    // ==================== 四、blocksOnViolation 是纯判定 ====================

    @Test
    @DisplayName("blocksOnViolation：只有 ENFORCE 返回 true，且一次库都不查、一次规则都不跑")
    void onlyEnforceBlocks() {
        assertTrue(service.blocksOnViolation(report(QlzgReviewModeEnum.ENFORCE)));
        assertFalse(service.blocksOnViolation(report(QlzgReviewModeEnum.ADVISORY)));
        assertFalse(service.blocksOnViolation(report(QlzgReviewModeEnum.OFF)));
        assertFalse(service.blocksOnViolation(report(null)),
                "档位列为空回落到平台默认 ADVISORY（QlzgReviewModeEnum#of），于是标红那半道闸也不拦");
        assertTrue(service.blocksOnViolation(reportWithRawMode("WHATEVER")),
                "认不出来的非空串回落到最严的 ENFORCE：那是机构自己写坏的数据，不许当成放宽");
        verifyNoInteractions(qlzgReviewEngine, qlzgReviewMapper, qlzgReviewRunMapper,
                qlzgReviewWaiverService, transactionManager);
        // 🔴 上面这句是本方法唯一的实质断言：调用方在【跑闸 C 之前】问它一次，
        //    问一次就多跑一遍规则引擎的话，一次定稿要装载两次 16 个根的事实
    }

    // ==================== 夹具 ====================

    private static QlzgReportDO report(QlzgReviewModeEnum mode) {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReviewModeEffective(mode == null ? null : mode.getMode());
        return report;
    }

    /**
     * 档位列里躺着<b>认不出来的字符串</b>的那一份
     *
     * <p>⚠️ 刻意不叫 {@code report(String)} 与上面那个重载并存：
     * {@code report(null)} 会在两个重载之间<b>歧义</b>，编译不过 ——
     * 而歧义的那一处恰恰是「档位列为空」这个最该被测到的输入
     */
    private static QlzgReportDO reportWithRawMode(String rawMode) {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReviewModeEffective(rawMode);
        return report;
    }

    /**
     * 运行头插进去之后回填 id —— 明细行的 {@code review_id} 要用它，
     * 而 {@link QlzgReviewGateResult} 的构造函数<b>不许</b> {@code reviewId} 为 null
     */
    private void givenInsertAssignsNewReviewId() {
        when(qlzgReviewMapper.insert(any(QlzgReviewDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgReviewDO.class).setId(NEW_REVIEW_ID);
            return 1;
        });
    }

    private void givenPreviousRun(Long previousReviewId) {
        QlzgReviewDO latest = new QlzgReviewDO();
        latest.setId(previousReviewId);
        latest.setReportId(REPORT_ID);
        when(qlzgReviewMapper.selectLatestByReportId(REPORT_ID)).thenReturn(latest);
    }

    /** 两条：一条未命中的 INFO + 一条命中的 WARN。全过 → OK 且 passed = 1 */
    private static QlzgReviewVerdict oneWarnHit() {
        return QlzgReviewVerdict.of(RULE_SET_VERSION, List.of(
                QlzgRuleOutcome.pass("R09", QlzgRuleSeverityEnum.INFO, "{\"deviation\":0.03}"),
                QlzgRuleOutcome.hit("R07", QlzgRuleSeverityEnum.WARN, DETAIL_IN_MEMORY,
                        null, "building_area", "报告编号与机构制度不符",
                        "去内控配置页改一下编号规则")),
                41L);
    }

    /** 一条命中的 BLOCK → OK 但 passed = 0，闸 C 要拦 */
    private static QlzgReviewVerdict oneBlockHit() {
        return QlzgReviewVerdict.of(RULE_SET_VERSION, List.of(
                QlzgRuleOutcome.pass("R09", QlzgRuleSeverityEnum.INFO, "{\"deviation\":0.03}"),
                QlzgRuleOutcome.hit("R07", QlzgRuleSeverityEnum.BLOCK, DETAIL_IN_MEMORY,
                        null, "building_area", "建筑面积与委托合同不一致",
                        "回资料面板核对合同扫描件上的面积")),
                41L);
    }

    /** 一条求值失败的 BLOCK → FAILED，且 block_count = 0（hit 恒为 false） */
    private static QlzgReviewVerdict oneErroredRule() {
        return QlzgReviewVerdict.of(RULE_SET_VERSION, List.of(
                QlzgRuleOutcome.error("R13", QlzgRuleSeverityEnum.BLOCK,
                        "缺事实 signs.signerCount", "{\"reportNo\":\"X-2026-018\"}")),
                7L);
    }

    /** 本次刚跑出来的那条 BLOCK 命中行（{@code waived = 0}），{@code hit_detail} 是库里的形状 */
    private static QlzgReviewRunDO blockRow(Long id, Long reviewId, String hitDetail) {
        QlzgReviewRunDO row = new QlzgReviewRunDO();
        row.setId(id);
        row.setReviewId(reviewId);
        row.setRuleCode("R07");
        row.setSeverity(QlzgRuleSeverityEnum.BLOCK.getSeverity());
        row.setHit(QlzgReviewRunDO.FLAG_TRUE);
        row.setHitDetail(hitDetail);
        row.setWaived(0);
        return row;
    }

    /** 上一次运行里那条<b>妥善豁免过</b>的行（三列同时非空） */
    private static QlzgReviewRunDO waivedRow(Long id, Long reviewId, String hitDetail) {
        QlzgReviewRunDO row = blockRow(id, reviewId, hitDetail);
        row.setWaived(QlzgReviewRunDO.FLAG_TRUE);
        row.setWaivedBy(TECH_LEAD_ID);
        row.setWaiveReason(WAIVE_REASON);
        return row;
    }

}
