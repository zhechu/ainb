package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRunRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewWorkbenchRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewRunMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import cn.enlev.ainb.module.qlzg.service.reviewrule.QlzgReviewRuleService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.time.LocalDateTime;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NOT_EXISTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgReviewQueryServiceImpl} 的单元测试 —— 复核工作台的读侧装配
 *
 * <h3>🔴 本类的主用例是 V5 测试 #34 的第 ⑤ 条</h3>
 * 「报告页元数据含『已关闭机器复核』标记」—— 而 V5 在那一条后面括了一句
 * <b>灰条数据来源必须是接口字段</b>。那句话不是实现细节，它是这条测试的判据本身：
 * 前端如果自己按 {@code reviewModeEffective === 'OFF'} 判，那么后端哪一天
 * 把三档改成四档、或者把「继承来的 OFF」与「报告级 OFF」分开下发，
 * 那条灰条就静默不再出现 —— 而一份 OFF 档的报告<b>必须</b>自己说清楚
 * 「我没有被机器复核过」（§11.9.2.6 第 4 条）。
 * 所以这里断的是<b>两个字段同时到位</b>：开关 {@code workbenchVisible}
 * 与给人读的那句 {@code reviewModeEffectiveName}。
 *
 * <h3>🔴 四个中文名一律<b>不采信</b> {@code of(...)} 的回落值</h3>
 * 本模块四个枚举的 {@code of} 各有一个刻意的回落（BLOCK / FAILED / ENFORCE / null），
 * 用在<b>判定</b>上是对的（回落方向一律落在「会被看见」的那一侧），
 * 用在<b>显示</b>上会把一行坏数据说成一件没发生的事 ——
 * 而工作台正是发现「这一行被写坏了」的唯一场合。
 * {@link Names} 那一组逐个钉住「回落发生过就下发原串」。
 *
 * <h3>⚠️ 不起 Spring、不连库</h3>
 * 三个 Mapper 与规则 Service 都是 Mock：本类验的是<b>装配与判据</b>，
 * 不是 SQL（{@code selectBlockingRows} 的 WHERE 形状由
 * {@code QlzgReviewRunMapperTest} 钉）。
 *
 * @author 走进新时代
 */
@DisplayName("复核工作台读侧：OFF 档的灰条来自接口字段 + 中文名不采信回落值")
class QlzgReviewQueryServiceImplTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 9001L;
    private static final Long REVIEW_ID = 7001L;
    private static final String RUN_NO = "RV-20261103-0001";
    private static final String FINGERPRINT = "a1b2c3d4e5f60718";

    @Mock
    private QlzgReportMapper qlzgReportMapper;
    @Mock
    private QlzgReviewMapper qlzgReviewMapper;
    @Mock
    private QlzgReviewRunMapper qlzgReviewRunMapper;
    @Mock
    private QlzgReviewRuleService qlzgReviewRuleService;

    @InjectMocks
    private QlzgReviewQueryServiceImpl service;

    // ==================== 一、#34⑤ OFF 档 ====================

    @Nested
    @DisplayName("OFF 档（V5 #34⑤）")
    class Off {

        @Test
        @DisplayName("🔴 灰条的两个数据字段同时到位：入口关掉 + 一句给人读的中文")
        void theGreyBarGetsBothOfItsFieldsFromTheInterface() {
            givenReport(report(QlzgReviewModeEnum.OFF.getMode(), true));
            givenReviews(List.of(skippedReview()));
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertFalse(vo.getWorkbenchVisible(),
                    "OFF 档下工作台入口必须关（§11.9.2.6 第 8 条）。前端自己按档位判的话，"
                            + "后端哪天把「继承来的 OFF」与「报告级 OFF」分开下发，这条就静默失效");
            assertEquals(QlzgReviewModeEnum.OFF.getMode(), vo.getReviewModeEffective());
            assertEquals(QlzgReviewModeEnum.OFF.getDescription(), vo.getReviewModeEffectiveName(),
                    "灰条上那句话的数据来源必须是接口字段：让前端自己拼「已关闭机器复核」"
                            + "等于把 §11.9.2.6 第 4 条的文案抄成两份，改一处漏一处");
            assertTrue(vo.getGateCBypassed(),
                    "OFF 档定稿时 gate_c_bypassed 必须置真，否则档案里看不出这份报告绕过了一道闸");
        }

        @Test
        @DisplayName("🔴 OFF 档那次运行的指纹是空的 → 版本红点【不】亮")
        void noVersionRedDotOnASkippedRun() {
            givenReport(report(QlzgReviewModeEnum.OFF.getMode(), true));
            givenReviews(List.of(skippedReview()));
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertNull(vo.getLatest().getRuleSetVersion(),
                    "SKIPPED 行没有指纹：它一条规则都没跑，没有「按哪一批规则判的」可记");
            assertFalse(vo.getRuleSetVersionChanged(),
                    "拿 null 去比会得到 true，于是一份 OFF 档的报告在档案页上同时亮着"
                            + "「本机构已关闭机器复核」与「这份报告是按另一批规则判的」——"
                            + "后半句是假的：它一条规则都没判过");
        }

        @Test
        @DisplayName("🔴 SKIPPED 行的严重度是空的 → 原样下发 null，不回落成「拦截」")
        void theSkippedRowCarriesNoSeverity() {
            givenReport(report(QlzgReviewModeEnum.OFF.getMode(), true));
            givenReviews(List.of(skippedReview()));
            QlzgReviewRunDO placeholder = run(1L, "NO_RULES", null, 0);
            givenRuns(List.of(placeholder), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewRunRespVO vo = service.getWorkbench(REPORT_ID).getRuns().get(0);

            assertNull(vo.getSeverity());
            assertNull(vo.getSeverityName(),
                    "QlzgRuleSeverityEnum#of 对认不出的取值回落 BLOCK —— 回落之后"
                            + "一行「压根没跑规则」的占位行在档案页上显示成「阻断」，凭空多拦一道闸");
            assertFalse(vo.getBlocksFinalizeNow());
        }
    }

    // ==================== 二、ADVISORY 档 ====================

    @Nested
    @DisplayName("ADVISORY 档")
    class Advisory {

        @Test
        @DisplayName("🔴 入口【不】关：那一档照跑照记，只是不拦人")
        void theWorkbenchStaysOpenUnderAdvisory() {
            givenReport(report(QlzgReviewModeEnum.ADVISORY.getMode(), true));
            givenReviews(List.of(review(QlzgReviewModeEnum.ADVISORY.getMode(), FINGERPRINT)));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertTrue(vo.getWorkbenchVisible(),
                    "判据是 runsRules()（= 不是 OFF）。写成「只有 ENFORCE 才显示」的话，"
                            + "ADVISORY 档那份命中清单与逐条豁免就一起没了 ——"
                            + "而 §11.9.2.6 第 8 条只要求 OFF 下隐藏入口");
            assertTrue(vo.getGateCBypassed(),
                    "ADVISORY 档也是绕过了闸 C 的：规则跑了、结论记了，但没拦人");
            assertEquals(QlzgReviewModeEnum.ADVISORY.getDescription(), vo.getReviewModeEffectiveName());
        }
    }

    // ==================== 三、一次查询 ====================

    @Nested
    @DisplayName("运行头与明细指向同一次运行")
    class OneQuery {

        @Test
        @DisplayName("🔴 latest 就是 history 的第一行，且【没有】第二次查最新")
        void latestIsTheFirstRowOfTheHistory() {
            QlzgReviewDO newest = review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT);
            QlzgReviewDO older = review(QlzgReviewModeEnum.ENFORCE.getMode(), "ffffffffffffffff");
            older.setId(6001L);
            older.setRunNo("RV-20261101-0009");
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(newest, older));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertEquals(2, vo.getHistory().size());
            assertEquals(newest.getId(), vo.getLatest().getId());
            assertEquals(RUN_NO, vo.getLatest().getRunNo());
            assertEquals(newest.getId(), vo.getHistory().get(0).getId(),
                    "分两次查（一次 selectLatestByReportId、一次 selectListByReportId）的话，"
                            + "中间可能插进一次新的运行 —— 于是运行头说「3 条 BLOCK」、"
                            + "清单里躺着的是另一次运行的 48 行，两个数对不上而谁都没报错");
            verify(qlzgReviewMapper, never()).selectLatestByReportId(anyLong());
        }

        @Test
        @DisplayName("🔴 历史行的 blockCountUnwaived 一律是 null —— null 与 0 不是一件事")
        void historyRowsCarryNoUnwaivedCount() {
            QlzgReviewDO newest = review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT);
            QlzgReviewDO older = review(QlzgReviewModeEnum.ENFORCE.getMode(), "ffffffffffffffff");
            older.setId(6001L);
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(newest, older));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertEquals(0, vo.getLatest().getBlockCountUnwaived(),
                    "最新一次要现算：闸 C 只读它");
            assertNull(vo.getHistory().get(0).getBlockCountUnwaived());
            assertNull(vo.getHistory().get(1).getBlockCountUnwaived(),
                    "填 0 会读成「那一次也清零了」，而那是一句没有人查过的话。"
                            + "逐次现算要按 review_id 各跑一趟索引，而没有人会看历史行的这个数");
        }

        @Test
        @DisplayName("🔴 从来没被复核过：latest 为 null，而 runs 是【空清单】不是 null")
        void neverReviewedGivesAnEmptyRunListNotNull() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertNull(vo.getLatest());
            assertNotNull(vo.getRuns(), "前端对 null 清单的常见处置是「不渲染」，于是这一屏看起来像加载失败");
            assertTrue(vo.getRuns().isEmpty());
            assertTrue(vo.getHistory().isEmpty());
            assertFalse(vo.getRuleSetVersionChanged(), "没查过不该亮「按另一批规则查过」的红点");
            verify(qlzgReviewRunMapper, never()).selectListByReviewId(anyLong());
        }

        @Test
        @DisplayName("🔴 getLatestReview 在报告不存在时【抛】，不返回 null")
        void aMissingReportIsNotTheSameAsNeverReviewed() {
            when(qlzgReportMapper.selectById(REPORT_ID)).thenReturn(null);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.getLatestReview(REPORT_ID));

            assertEquals(REPORT_NOT_EXISTS.getCode(), ex.getCode(),
                    "不查报告的话，一个写错的 reportId 走到 selectLatestByReportId 同样返回 null，"
                            + "而 null 在这里是「从来没被复核过」这个【合法】状态 —— "
                            + "前端对它的正确处置是一条都不显示，于是一次输错编号得到的是一个安静的空页面");
        }

        @Test
        @DisplayName("报告在、但从没复核过 → getLatestReview 返回 null（那才是合法的空）")
        void neverReviewedReturnsNullFromGetLatestReview() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            when(qlzgReviewMapper.selectLatestByReportId(REPORT_ID)).thenReturn(null);

            assertNull(service.getLatestReview(REPORT_ID));
        }

        @Test
        @DisplayName("🔴 getLatestReview 与工作台共用装配：黄条上那个数两边一致")
        void theYellowBarCountIsTheSameOnBothEndpoints() {
            QlzgReviewDO latest = review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT);
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            when(qlzgReviewMapper.selectLatestByReportId(REPORT_ID)).thenReturn(latest);
            givenReviews(List.of(latest));
            // 🔴 两个入口读的是【同一条】 selectBlockingRows：明细清单为空也不影响计数，
            //    计数走的是那条索引查询，不是把清单在内存里再数一遍
            when(qlzgReviewRunMapper.selectBlockingRows(REVIEW_ID)).thenReturn(threeBlockRows());
            when(qlzgReviewRunMapper.selectListByReviewId(REVIEW_ID)).thenReturn(List.of());
            givenRuleSetVersion(FINGERPRINT);

            assertEquals(2, service.getLatestReview(REPORT_ID).getBlockCountUnwaived());
            assertEquals(2, service.getWorkbench(REPORT_ID).getLatest().getBlockCountUnwaived(),
                    "两个入口各写一份计数的话，黄条说「还有 2 条」、工作台清单里数出来 3 条，"
                            + "而用户会去清那一条压根不存在的");
        }
    }

    // ==================== 四、未清零计数 ====================

    @Nested
    @DisplayName("未清零的 BLOCK 条数")
    class UnwaivedCount {

        @Test
        @DisplayName("🔴 waived = 1 但理由是空的 → 仍然计数，且明细行上看得出不一致")
        void aWaivedFlagWithoutAReasonStillBlocks() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT)));
            List<QlzgReviewRunDO> rows = threeBlockRows();
            givenRuns(rows, rows);
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertEquals(2, vo.getLatest().getBlockCountUnwaived(),
                    "判据宽松（只看 waived 那一列）的后果是「一次漏填理由的点击」永久放行一条 BLOCK，"
                            + "而档案里看不出是谁放行的、为什么放行");
            QlzgReviewRunRespVO half = vo.getRuns().get(2);
            assertTrue(half.getWaived(), "waived 与 waivedProperly 必须【同时】下发");
            assertFalse(half.getWaivedProperly());
            assertTrue(half.getBlocksFinalizeNow(),
                    "只下发一个布尔的话，「waived = 1 但理由是空的」那一行坏数据就永远看不见 —— "
                    + "界面上它显示成已豁免，闸 C 那边却仍在拦，两边都以为自己是对的");
        }

        @Test
        @DisplayName("🔴 合法豁免掉的那一条不再计数")
        void aProperlyWaivedRowIsNotCounted() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT)));
            List<QlzgReviewRunDO> rows = threeBlockRows();
            givenRuns(rows, rows);
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            QlzgReviewRunRespVO waived = vo.getRuns().get(1);
            assertTrue(waived.getWaived());
            assertTrue(waived.getWaivedProperly());
            assertFalse(waived.getBlocksFinalizeNow());
            assertNotNull(waived.getWaivedBy(), "档案要能回答「当时是谁放行的」");
            assertTrue(vo.getRuns().get(0).getBlocksFinalizeNow());
            assertEquals(2, vo.getLatest().getBlockCountUnwaived(),
                    "三条 BLOCK 命中行里只有一条被合法豁免，所以还剩两条在拦");
        }

        @Test
        @DisplayName("🔴 明细行上的 blocksFinalizeNow 逐行下发，不让前端自己重算")
        void blocksFinalizeNowIsSentPerRow() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT)));
            QlzgReviewRunDO notHit = run(4L, "R07", QlzgRuleSeverityEnum.BLOCK.getSeverity(), 0);
            QlzgReviewRunDO warn = run(5L, "R08", QlzgRuleSeverityEnum.WARN.getSeverity(), 1);
            QlzgReviewRunDO errored = run(6L, "R09", QlzgRuleSeverityEnum.BLOCK.getSeverity(), 0);
            errored.setErrorMsg("aviator: Could not find variable 'report.baseDat'");
            givenRuns(List.of(notHit, warn, errored), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);
            List<QlzgReviewRunRespVO> runs = vo.getRuns();

            assertFalse(runs.get(0).getBlocksFinalizeNow(),
                    "前端自己重算时最容易漏的就是 wasHit()：一次运行里 48 条规则大多数没命中，"
                            + "漏掉它的后果是报告永远定不了稿，而报错说「还有 30 条 BLOCK 未清零」");
            assertFalse(runs.get(0).getHit(), "hit 与 blocksFinalizeNow 都要下发：前者是事实、后者是结论");
            assertFalse(runs.get(1).getBlocksFinalizeNow(), "WARN 命中了也不拦人");
            assertTrue(runs.get(2).getErrored());
            assertFalse(runs.get(2).getBlocksFinalizeNow(),
                    "炸掉的那一条 hit 写 0 —— 我们不知道它会不会命中，写 1 等于替它编一个结论。"
                            + "拦下这份报告的是运行头那道 run_status = FAILED，不是逐条计数");
            assertEquals(0, vo.getLatest().getBlockCountUnwaived());
        }
    }

    // ==================== 五、中文名 ====================

    @Nested
    @DisplayName("中文名：回落发生过就下发原串")
    class Names {

        @Test
        @DisplayName("🔴 severity 认不出 → 原样交回，不显示成「拦截」")
        void severityNameDoesNotTrustTheFallback() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT)));
            givenRuns(List.of(
                    run(1L, "R01", "BLOKC", 1),
                    run(2L, "R02", QlzgRuleSeverityEnum.BLOCK.getSeverity(), 1),
                    run(3L, "NO_RULES", null, 0)), List.of());
            givenRuleSetVersion(FINGERPRINT);

            List<QlzgReviewRunRespVO> runs = service.getWorkbench(REPORT_ID).getRuns();

            assertEquals("BLOKC", runs.get(0).getSeverity(), "severity 一律原样下发");
            assertEquals("BLOKC", runs.get(0).getSeverityName(),
                    "of(...) 对认不出的取值回落 BLOCK，而回落之后一行坏数据在档案页上"
                            + "显示成「阻断」—— 把一件事说成另一件事，工作台是发现它的唯一场合");
            assertEquals(QlzgRuleSeverityEnum.BLOCK.getDescription(), runs.get(1).getSeverityName());
            assertNull(runs.get(2).getSeverityName(), "空是合法状态（NO_RULES 那一行），不该被填一个名字");
        }

        @Test
        @DisplayName("🔴 run_status 认不出 → 原样交回，不显示成「复核未完成」")
        void runStatusNameDoesNotTrustTheFallback() {
            QlzgReviewDO review = review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT);
            review.setRunStatus("OKK");
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewRespVO vo = service.getWorkbench(REPORT_ID).getLatest();

            assertEquals("OKK", vo.getRunStatusName(),
                    "of(...) 回落 FAILED。回落之后一次【其实跑完了】的运行在档案页上"
                            + "显示成「复核未完成」，技术负责人会去重跑一次已经跑完的复核");
        }

        @Test
        @DisplayName("🔴 档位认不出 → 名字原样交回，而【判据】仍按 of(...) 回落到 ENFORCE")
        void aBrokenModeColumnIsNamedVerbatimButStillJudgedStrictly() {
            givenReport(report("OFFF", false));
            givenReviews(List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertEquals("OFFF", vo.getReviewModeEffectiveName(),
                    "界面上那一格显示原始串，看得出这一行被写坏了");
            assertTrue(vo.getWorkbenchVisible(),
                    "而判据这一侧刻意【采信】回落：of(...) 对非空但认不出的取值回落 ENFORCE，"
                            + "于是配置里一个错字的后果是「多拦一次、入口照常显示」，"
                            + "不是「这份报告悄悄不拦人了」。两半合起来才是那条纪律");
        }

        @Test
        @DisplayName("⚠️ 报告状态是另一种形状：of(...) 返回 null，判据也跟着换")
        void reportStatusNameHasItsOwnShape() {
            QlzgReportDO report = report("DRAFT", false);
            report.setStatus("DRAFTT");
            givenReport(report);
            givenReviews(List.of());
            givenRuleSetVersion(FINGERPRINT);

            assertEquals("DRAFTT", service.getWorkbench(REPORT_ID).getReportStatusName(),
                    "QlzgReportStatusEnum#of 对认不出的取值返回 null 而不是回落某一档，"
                            + "所以这里的判据是「of 返回了 null」—— 与上面三个形状不同，抄错就恒显示原串");
        }

        @Test
        @DisplayName("认得出来的那三个照给中文名")
        void knownValuesGetTheirChineseNames() {
            QlzgReviewDO review = review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT);
            review.setRunStatus(QlzgReviewRunStatusEnum.OK.getStatus());
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertEquals("已定稿", vo.getReportStatusName());
            assertEquals(QlzgReviewRunStatusEnum.OK.getDescription(), vo.getLatest().getRunStatusName());
            assertEquals(QlzgReviewModeEnum.ENFORCE.getDescription(), vo.getLatest().getGateCModeName());
        }
    }

    // ==================== 六、版本红点 ====================

    @Nested
    @DisplayName("规则集版本红点")
    class RedDot {

        @Test
        @DisplayName("两个指纹都在且不等 → 亮")
        void lightsUpWhenBothFingerprintsArePresentAndDifferent() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review(QlzgReviewModeEnum.ENFORCE.getMode(), "ffffffffffffffff")));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            QlzgReviewWorkbenchRespVO vo = service.getWorkbench(REPORT_ID);

            assertEquals(FINGERPRINT, vo.getCurrentRuleSetVersion());
            assertTrue(vo.getRuleSetVersionChanged());
        }

        @Test
        @DisplayName("相等 → 不亮（一个恒亮的红点会被当成界面装饰忽略掉）")
        void staysDarkWhenTheyMatch() {
            givenReport(report(QlzgReviewModeEnum.ENFORCE.getMode(), false));
            givenReviews(List.of(review(QlzgReviewModeEnum.ENFORCE.getMode(), FINGERPRINT)));
            givenRuns(List.of(), List.of());
            givenRuleSetVersion(FINGERPRINT);

            assertFalse(service.getWorkbench(REPORT_ID).getRuleSetVersionChanged());
        }
    }

    // ==================== 夹具 ====================

    private static QlzgReportDO report(String reviewModeEffective, boolean gateCBypassed) {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo("RP-RES-20261103-0001");
        report.setTitle("某处房地产抵押价值评估报告");
        report.setStatus("FINALIZED");
        report.setVersionNo(1);
        report.setReviewModeEffective(reviewModeEffective);
        report.setGateCBypassed(gateCBypassed);
        report.setGateCBypassedRunId(gateCBypassed ? REVIEW_ID : null);
        return report;
    }

    private void givenReport(QlzgReportDO report) {
        when(qlzgReportMapper.selectById(REPORT_ID)).thenReturn(report);
    }

    private static QlzgReviewDO review(String gateCMode, String ruleSetVersion) {
        QlzgReviewDO review = new QlzgReviewDO();
        review.setId(REVIEW_ID);
        review.setReportId(REPORT_ID);
        review.setReportVersionId(8001L);
        review.setRunNo(RUN_NO);
        review.setRuleSetVersion(ruleSetVersion);
        review.setTotalRules(38);
        review.setBlockCount(1);
        review.setWarnCount(2);
        review.setInfoCount(0);
        review.setPassed(0);
        review.setRunStatus(QlzgReviewRunStatusEnum.OK.getStatus());
        review.setGateCMode(gateCMode);
        review.setDurationMs(240);
        review.setTriggeredBy(1L);
        review.setTriggeredAt(LocalDateTime.of(2026, 11, 3, 9, 0));
        return review;
    }

    /** OFF 档那一行：一条规则都没跑，所以没有指纹、没有计数、结局是 SKIPPED */
    private static QlzgReviewDO skippedReview() {
        QlzgReviewDO review = review(QlzgReviewModeEnum.OFF.getMode(), null);
        review.setRunStatus(QlzgReviewRunStatusEnum.SKIPPED.getStatus());
        review.setTotalRules(0);
        review.setBlockCount(0);
        review.setWarnCount(0);
        review.setInfoCount(0);
        review.setPassed(null);
        return review;
    }

    private void givenReviews(List<QlzgReviewDO> reviews) {
        when(qlzgReviewMapper.selectListByReportId(REPORT_ID)).thenReturn(reviews);
    }

    private void givenRuns(List<QlzgReviewRunDO> all, List<QlzgReviewRunDO> blocking) {
        when(qlzgReviewRunMapper.selectListByReviewId(REVIEW_ID)).thenReturn(all);
        when(qlzgReviewRunMapper.selectBlockingRows(REVIEW_ID)).thenReturn(blocking);
    }

    private void givenRuleSetVersion(String version) {
        when(qlzgReviewRuleService.getCurrentRuleSetVersion()).thenReturn(version);
    }

    private static QlzgReviewRunDO run(Long id, String ruleCode, String severity, int hit) {
        QlzgReviewRunDO row = new QlzgReviewRunDO();
        row.setId(id);
        row.setReviewId(REVIEW_ID);
        row.setRuleCode(ruleCode);
        row.setSeverity(severity);
        row.setHit(hit);
        row.setMessage("命中提示");
        row.setSuggestion("修改建议");
        return row;
    }

    /**
     * 三条 BLOCK 且命中的行：① 没豁免 ② 合法豁免 ③ {@code waived = 1} 但理由是空的
     *
     * <p>🔴 第 ③ 条是本组用例的主要内容 —— 它是唯一能让
     * {@code waived} 与 {@code waivedProperly} 分岔的形状，
     * 而那两个字段同时下发就是为了让它看得见
     */
    private static List<QlzgReviewRunDO> threeBlockRows() {
        QlzgReviewRunDO open = run(1L, "R04", QlzgRuleSeverityEnum.BLOCK.getSeverity(), 1);
        QlzgReviewRunDO waived = run(2L, "R10", QlzgRuleSeverityEnum.BLOCK.getSeverity(), 1);
        waived.setWaived(QlzgReviewRunDO.FLAG_TRUE);
        waived.setWaivedBy(77L);
        waived.setWaiveReason("委托方书面确认编号规则沿用旧制，风险已知悉");
        QlzgReviewRunDO half = run(3L, "R12", QlzgRuleSeverityEnum.BLOCK.getSeverity(), 1);
        half.setWaived(QlzgReviewRunDO.FLAG_TRUE);
        half.setWaivedBy(77L);
        half.setWaiveReason("   ");
        return List.of(open, waived, half);
    }

}
