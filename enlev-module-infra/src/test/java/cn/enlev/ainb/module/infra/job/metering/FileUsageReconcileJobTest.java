package cn.enlev.ainb.module.infra.job.metering;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.service.metering.FileUsageReconcileService;
import cn.enlev.ainb.module.infra.service.metering.FileUsageReconcileService.ReconcileResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link FileUsageReconcileJob} 的单元测试
 *
 * <h3>🔴 这个 Job 上最贵的一条纪律是「不收今天」，而它比存储采样那条更硬</h3>
 * {@code StorageSnapshotJob} 不收今天是<b>精度</b>问题（今天还没过完，明天还会再采一次）；
 * 本 Job 不收今天是<b>正确性</b>问题：对账会把「日志里没有这一号」的意图行
 * {@code actual_bytes} 回填成 0 并置 RECONCILED，而那条 UPDATE 带
 * {@code WHERE meter_kind='INTENT'} —— <b>改过的行不会再被改回来</b>。
 * 对今天跑一次，等于把「今天签发了、但还没人点开」的所有 URL 一次性清零。
 * 所以 {@link #todayRejected()} 断言的不只是「被拒了」，还有<b>拒的理由里说清了这件事</b>：
 * 一句「参数不合法」不足以让下一个运维知道为什么不能填今天。
 *
 * <h3>⚠️ 日期一律用 {@code LocalDate.now()} 推出来，不写死</h3>
 * 写死一个具体日子，「必须早于今天」那几条断言过两年就<b>恒为真</b>，测了个寂寞；
 * 写死一个「未来」日子则会立刻开始失败。
 *
 * <h3>⚠️ 一个测试里只调一次 {@code execute}</h3>
 * {@link #reconciledDates()} 抓的是<b>累计</b>的调用记录，同一个测试里连着调几次，
 * 「只对了一天」这类断言会因为抓到多份记录而失败，而那种失败信息看着像被测代码重复对账。
 *
 * @author 走进新时代
 */
@DisplayName("FileUsageReconcileJob：对已过去的那一天、参数错就一天都不对、一天炸了不拖累其余天")
public class FileUsageReconcileJobTest extends BaseMockitoUnitTest {

    @InjectMocks
    private FileUsageReconcileJob fileUsageReconcileJob;

    @Mock
    private FileUsageReconcileService fileUsageReconcileService;

    // ==================== 对哪一天 ====================

    @Test
    @DisplayName("🔴 参数留空对的是「昨天」——§1.9 第三步之二 ① 的原话是「拉取前一天的访问日志」")
    void nullParamReconcilesYesterday() {
        stubOk();

        fileUsageReconcileJob.execute(null);

        assertEquals(List.of(LocalDate.now().minusDays(1)), reconciledDates());
    }

    @Test
    @DisplayName("空串与纯空格等同于留空，同样对昨天")
    void blankParamReconcilesYesterday() {
        stubOk();

        fileUsageReconcileJob.execute("   ");

        assertEquals(List.of(LocalDate.now().minusDays(1)), reconciledDates());
    }

    @Test
    @DisplayName("单日期参数：对的就是那一天")
    void singleDateParam() {
        stubOk();
        LocalDate target = LocalDate.now().minusDays(3);

        fileUsageReconcileJob.execute(target.toString());

        assertEquals(List.of(target), reconciledDates());
    }

    @Test
    @DisplayName("区间参数是闭区间，两头都对，且按日期升序")
    void rangeIsInclusiveAndOrdered() {
        stubOk();
        LocalDate end = LocalDate.now().minusDays(1);
        LocalDate start = end.minusDays(2);

        fileUsageReconcileJob.execute(start + "~" + end);

        assertEquals(List.of(start, start.plusDays(1), end), reconciledDates());
    }

    @Test
    @DisplayName("🔴 今天必须被拒，而且理由里要说清「清零且改不回来」——不是精度问题，是不可逆的少收钱")
    void todayRejected() {
        String today = LocalDate.now().toString();

        assertRejected(today, "必须早于今天");
        assertRejected(LocalDate.now().minusDays(5) + "~" + today, "必须早于今天");
    }

    @Test
    @DisplayName("拒今天时给出的理由必须点明不可逆，否则下一个运维只会以为「差一天而已」")
    void rejectionMessageExplainsWhyTodayIsIrreversible() {
        String result = fileUsageReconcileJob.execute(LocalDate.now().toString());

        assertTrue(result.contains("清零"), result);
        assertTrue(result.contains("meter_kind='INTENT'"), result);
        verifyNoInteractions(fileUsageReconcileService);
    }

    @Test
    @DisplayName("🔴 未来日期必须被拒——单日期与区间走同一条检查")
    void futureSingleDateRejected() {
        assertRejected(LocalDate.now().plusDays(1).toString(), "必须早于今天");
        assertRejected(LocalDate.now().plusYears(1).toString(), "必须早于今天");
    }

    @Test
    @DisplayName("区间跨度 31 天放行，且真的对满 31 天")
    void backfillWindowAccepts31Days() {
        stubOk();
        LocalDate end = LocalDate.now().minusDays(1);

        fileUsageReconcileJob.execute(end.minusDays(30) + "~" + end);

        List<LocalDate> dates = reconciledDates();
        assertEquals(31, dates.size());
        assertEquals(end.minusDays(30), dates.get(0));
        assertEquals(end, dates.get(30));
    }

    @Test
    @DisplayName("🔴 区间跨度 32 天拒——各家对象存储的访问日志一般只留 30 天，再往前跑了也是一天一条 unavailable")
    void backfillWindowRejects32Days() {
        LocalDate end = LocalDate.now().minusDays(1);

        assertRejected(end.minusDays(31) + "~" + end, "超过上限 31 天");
    }

    @Test
    @DisplayName("结束早于开始、格式不对，都拒")
    void malformedParamRejected() {
        LocalDate end = LocalDate.now().minusDays(1);

        assertRejected(end + "~" + end.minusDays(1), "早于开始日期");
        // ⚠️ 反例一律用 ISO_LOCAL_DATE 收不下的写法：一个「其实是合法日期」的串
        //    会走到 requireBeforeToday 那一支，于是这条用例断的是另一件事
        assertRejected("2026/10/05", "格式不对");
        assertRejected("20261005", "格式不对");
        assertRejected("2026-13-01", "格式不对");
        assertRejected("昨天", "格式不对");
    }

    // ==================== 一天炸了不能拖累其余天 ====================

    @Test
    @DisplayName("🔴 补对区间时中间那天抛异常，其余天照样对完，且摘要里那一天是一条说得清的 unavailable")
    void oneDayFailingDoesNotStopTheOthers() {
        LocalDate d1 = LocalDate.now().minusDays(3);
        LocalDate d2 = d1.plusDays(1);
        LocalDate d3 = d1.plusDays(2);
        when(fileUsageReconcileService.reconcileDay(d1)).thenReturn(ok(d1));
        when(fileUsageReconcileService.reconcileDay(d2))
                .thenThrow(new IllegalStateException("对象存储的日志服务连不上"));
        when(fileUsageReconcileService.reconcileDay(d3)).thenReturn(ok(d3));

        String result = fileUsageReconcileJob.execute(d1 + "~" + d3);

        // 🔴 三天都被尝试过。中断的表现是「后面的日子全等着下一次补跑」，
        //    而摘要只提最后那一个错误 —— 排在前面的日子看起来「没轮到」，实际是永远轮不到
        assertEquals(List.of(d1, d2, d3), reconciledDates());

        List<ReconcileResult> results = JsonUtils.parseArray(result, ReconcileResult.class);
        assertEquals(3, results.size());
        assertTrue(results.get(0).isAvailable());
        assertFalse(results.get(1).isAvailable(), "抛异常那一天要落成 available=false，不是从摘要里消失");
        assertEquals(d2, results.get(1).getDay());
        assertTrue(results.get(1).getReason().contains("对象存储的日志服务连不上"),
                results.get(1).getReason());
        assertTrue(results.get(1).getReason().startsWith("对账过程抛异常"),
                results.get(1).getReason());
        assertTrue(results.get(2).isAvailable());
    }

    @Test
    @DisplayName("摘要里每一天都在，且拿不到日志的那一天把原因原样带出来")
    void summaryCarriesEveryDayIncludingTheUnavailableOnes() {
        LocalDate d1 = LocalDate.now().minusDays(2);
        LocalDate d2 = d1.plusDays(1);
        ReconcileResult unavailable = new ReconcileResult();
        unavailable.setDay(d2);
        unavailable.setAvailable(false);
        unavailable.setReason("目录(/var/log/oss)下找不到访问日志文件");
        when(fileUsageReconcileService.reconcileDay(d1)).thenReturn(ok(d1));
        when(fileUsageReconcileService.reconcileDay(d2)).thenReturn(unavailable);

        String result = fileUsageReconcileJob.execute(d1 + "~" + d2);

        List<ReconcileResult> results = JsonUtils.parseArray(result, ReconcileResult.class);
        assertEquals(2, results.size());
        assertEquals(d1, results.get(0).getDay());
        assertEquals(7, results.get(0).getReconciled());
        assertFalse(results.get(1).isAvailable());
        // 🔴 原因必须原样进 infra_job_log.result：那是运维唯一能看见的东西
        assertTrue(results.get(1).getReason().contains("/var/log/oss"), results.get(1).getReason());
    }

    // ==================== 脚手架 ====================

    private ReconcileResult ok(LocalDate day) {
        ReconcileResult result = new ReconcileResult();
        result.setDay(day);
        result.setAvailable(true);
        result.setIntentRows(7);
        result.setReconciled(7);
        result.setReconciledBytes(1024L);
        result.setReconciledRate(1.0D);
        return result;
    }

    private void stubOk() {
        when(fileUsageReconcileService.reconcileDay(any(LocalDate.class)))
                .thenAnswer(invocation -> ok(invocation.getArgument(0)));
    }

    private void assertRejected(String param, String expectedInMessage) {
        String result = fileUsageReconcileJob.execute(param);

        assertTrue(result.startsWith("参数不合法："), "应该以「参数不合法：」开头，实际是：" + result);
        assertTrue(result.contains(expectedInMessage),
                "错误信息里应该包含「" + expectedInMessage + "」，实际是：" + result);
        verifyNoInteractions(fileUsageReconcileService);
    }

    /** 抓出这个测试里<b>所有</b>被对账的日期，按调用顺序 */
    private List<LocalDate> reconciledDates() {
        ArgumentCaptor<LocalDate> captor = ArgumentCaptor.forClass(LocalDate.class);
        verify(fileUsageReconcileService, atLeastOnce()).reconcileDay(captor.capture());
        return captor.getAllValues();
    }

}
