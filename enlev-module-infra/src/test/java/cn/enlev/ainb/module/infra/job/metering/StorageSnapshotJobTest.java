package cn.enlev.ainb.module.infra.job.metering;

import cn.enlev.ainb.framework.common.biz.system.tenant.TenantCommonApi;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.service.metering.StorageSnapshotService;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link StorageSnapshotJob} 的单元测试
 *
 * <h3>🔴 这个 Job 的错法全都不是「抛异常」，而是「摘要看起来是成功的」</h3>
 * 它每天凌晨跑，跑完返回一段 JSON 写进 {@code infra_job_log}。真正会发生的事故是这几种，
 * 每一种在返回值上都<b>长得像成功</b>：
 * <ul>
 *   <li><b>采错日子</b>：参数写错却退化成「采昨天」。运维以为补跑了某一天，
 *       摘要里确实有一天「已采样」，而要补的那天永远缺着 —— 那个月的 GB·月 少算一天；</li>
 *   <li><b>一个租户炸了，后面的全不采</b>：摘要只提到最后那一个错误，
 *       排在前面的租户看起来「没轮到」，实际是永远轮不到；</li>
 *   <li><b>平台级自检被按租户重复</b>：N 条一模一样的「发现 X 个无主文件」，
 *       读日志的人会以为每个租户各有 X 个；</li>
 *   <li><b>并行遍历</b>：每租户四条聚合、两条带 GROUP BY，凌晨同时砸向主库。</li>
 * </ul>
 * 所以这里的断言几乎全部落在<b>「采了哪几天」「按什么顺序」「谁失败了」</b>上，
 * 而不是落在「有没有抛异常」上。
 *
 * <h3>⚠️ 日期一律用 {@code LocalDate.now()} 推出来，不写死</h3>
 * 写死一个具体日子的话，「必须早于今天」那几条断言过两年就<b>恒为真</b>，
 * 测了个寂寞；而写死一个「未来」日子则会立刻开始失败。两边都不是测试想要的。
 *
 * <h3>⚠️ 一个测试里只调一次 {@code execute}</h3>
 * {@link #sampledDates()} 抓的是<b>累计</b>的调用记录。同一个测试里连着调好几次，
 * 「只采了一天」这类断言就会因为抓到多份记录而失败 —— 那种失败信息
 * （expected 1 but was 3）看着像被测代码重复采样，很误导。
 *
 * @author 走进新时代
 */
@DisplayName("StorageSnapshotJob：采对日子、逐租户不互相拖累、自检只报一次")
public class StorageSnapshotJobTest extends BaseMockitoUnitTest {

    @InjectMocks
    private StorageSnapshotJob storageSnapshotJob;

    @Mock
    private StorageSnapshotService storageSnapshotService;

    @Mock
    private TenantCommonApi tenantCommonApi;

    @Mock
    private FileMapper fileMapper;

    @AfterEach
    void tearDown() {
        // Job 线程上本来没有租户上下文；TenantUtils.execute 自己会还原，
        // 但测试里手工设过的那一份要清掉，免得串到同 JVM 的其它测试里去
        TenantContextHolder.clear();
    }

    // ========== 采哪一天 ==========

    @Test
    @DisplayName("🔴 参数留空采的是「昨天」，不是今天——今天还没过完")
    void nullParamSamplesYesterday() {
        stubTenants(121L);

        storageSnapshotJob.execute(null);

        assertEquals(List.of(LocalDate.now().minusDays(1)), sampledDates());
    }

    @Test
    @DisplayName("空串与纯空格等同于留空，同样采昨天")
    void blankParamSamplesYesterday() {
        stubTenants(121L);

        storageSnapshotJob.execute("   ");

        assertEquals(List.of(LocalDate.now().minusDays(1)), sampledDates(),
                "采今天的话，白天上传的文件全都不算，而今天明天还会再被采一次");
    }

    @Test
    @DisplayName("单日期参数：采的就是那一天")
    void singleDateParam() {
        stubTenants(121L);
        LocalDate target = LocalDate.now().minusDays(3);

        storageSnapshotJob.execute(target.toString());

        assertEquals(List.of(target), sampledDates());
    }

    @Test
    @DisplayName("区间参数是闭区间，两头都采，且按日期升序")
    void rangeIsInclusiveAndOrdered() {
        stubTenants(121L);
        LocalDate end = LocalDate.now().minusDays(1);
        LocalDate start = end.minusDays(2);

        storageSnapshotJob.execute(start + "~" + end);

        assertEquals(List.of(start, start.plusDays(1), end), sampledDates());
    }

    @Test
    @DisplayName("🔴 未来日期必须被拒——以前单填一天是不检查的")
    void futureSingleDateRejected() {
        // 这条钉的是 requireBeforeToday：单日期与区间必须走同一条检查。
        // 放行的话会在<b>未来的月份</b>里插一行 sampled_days=1，等那天真的到了再插一行，
        // GB·月 的分子凭空多一份、分母不变，那个月的存储费被抬高，且没有任何一处报错
        assertRejected(LocalDate.now().plusDays(1).toString(), "必须早于今天");
        assertRejected(LocalDate.now().plusYears(1).toString(), "必须早于今天");
    }

    @Test
    @DisplayName("今天本身也要被拒（单日期与区间两条路径都拒）")
    void todayRejected() {
        String today = LocalDate.now().toString();

        assertRejected(today, "必须早于今天");
        assertRejected(LocalDate.now().minusDays(5) + "~" + today, "必须早于今天");
    }

    @Test
    @DisplayName("区间跨度 62 天放行，且真的采满 62 天")
    void backfillWindowAccepts62Days() {
        stubTenants(121L);
        LocalDate end = LocalDate.now().minusDays(1);

        storageSnapshotJob.execute(end.minusDays(61) + "~" + end);

        List<LocalDate> dates = sampledDates();
        assertEquals(62, dates.size());
        assertEquals(end.minusDays(61), dates.get(0));
        assertEquals(end, dates.get(61));
    }

    @Test
    @DisplayName("🔴 区间跨度 63 天拒——上限存在的理由是别把后续调度堵死")
    void backfillWindowRejects63Days() {
        // 这个 Job 上挂着 @DisallowConcurrentExecution：一个跑不完的补采
        // 会把之后每一天的正常调度全部堵死，而被 kill 的任务会留下一堆采了一半的月份
        LocalDate end = LocalDate.now().minusDays(1);

        assertRejected(end.minusDays(62) + "~" + end, "超过上限 62 天");
    }

    @Test
    @DisplayName("结束早于开始、格式不对，都拒")
    void malformedParamRejected() {
        LocalDate end = LocalDate.now().minusDays(1);

        assertRejected(end + "~" + end.minusDays(1), "早于开始日期");
        // ⚠️ 别拿 "2026-10-05" 当反例：ISO_LOCAL_DATE 收得下它，那是个<b>合法</b>日期
        assertRejected("2026/10/05", "格式不对");
        assertRejected("20261005", "格式不对");
        assertRejected("2026-13-01", "格式不对");
        assertRejected("昨天", "格式不对");
    }

    // ========== 逐租户 ==========

    @Test
    @DisplayName("🔴 每个租户在自己的上下文里被采样，且是顺序的、不重叠")
    void samplesEachTenantSequentiallyUnderItsOwnContext() {
        stubTenants(1L, 121L, 162L);
        List<String> events = new CopyOnWriteArrayList<>();
        when(storageSnapshotService.sampleDaily(any())).thenAnswer(invocation -> {
            Long tenantId = TenantContextHolder.getTenantId();
            events.add("enter-" + tenantId);
            // 🔴 睡一会儿是给「重叠」留出显形的机会：并行跑的话，
            //    另一个租户的 enter 会挤在本租户的 exit 之前。
            //    顺序执行时只有一个线程，这句不会让断言变得不稳定
            Thread.sleep(20);
            events.add("exit-" + tenantId);
            return true;
        });

        storageSnapshotJob.execute(LocalDate.now().minusDays(1).toString());

        // 顺序：类注释里写了「这里是顺序遍历，宁可慢一点」，这条断言就是那句话的机器版
        assertEquals(List.of("enter-1", "exit-1", "enter-121", "exit-121", "enter-162", "exit-162"),
                events, "租户之间不许重叠——每租户四条聚合、两条带 GROUP BY，并行等于凌晨一起砸主库");
        // 出了 Job，线程上不许留下最后一个租户的上下文
        assertNull(TenantContextHolder.getTenantId(), "Job 跑完要还回「无租户」");
    }

    @Test
    @DisplayName("🔴 一个租户失败，其余租户照采；摘要里逐个记清楚")
    void oneTenantFailureDoesNotStopTheOthers() {
        stubTenants(1L, 121L, 162L);
        when(storageSnapshotService.sampleDaily(any())).thenAnswer(invocation -> {
            if (Long.valueOf(121L).equals(TenantContextHolder.getTenantId())) {
                throw new IllegalStateException("库连接断了");
            }
            return true;
        });
        LocalDate date = LocalDate.now().minusDays(1);

        String result = storageSnapshotJob.execute(date.toString());

        // 三个租户都被试过了 —— 失败的那个不许把后面的挡掉
        verify(storageSnapshotService, times(3)).sampleDaily(any());
        Map<String, String> perTenant = parseSummary(result).get(date.toString());
        assertEquals("已采样", perTenant.get("1"));
        assertEquals("失败：库连接断了", perTenant.get("121"));
        assertEquals("已采样", perTenant.get("162"));
        // 🔴 顺带钉住 TenantUtils 不再套壳：套壳时这里会是
        //    「失败：java.lang.IllegalStateException: 库连接断了」——摘要里漏出类名就是没修好
        assertFalse(result.contains("java.lang."), "异常被包了一层壳");
    }

    @Test
    @DisplayName("🔴 幂等命中（本日已采过）要单独说，不能报成「已采样」")
    void skippedDayIsReportedDistinctly() {
        stubTenants(121L);
        when(storageSnapshotService.sampleDaily(any())).thenReturn(false);
        LocalDate date = LocalDate.now().minusDays(1);

        String result = storageSnapshotJob.execute(date.toString());

        assertEquals("本日已采过，跳过", parseSummary(result).get(date.toString()).get("121"));
        // 把「跳过」报成「已采样」的话，运维在 job_log 里看不出这个月其实少了一天
        assertFalse(result.contains("已采样"), "「本日已采过，跳过」里不含「已采样」才算分开报了");
    }

    @Test
    @DisplayName("一个租户都没有时，摘要仍然成形（不抛、不返回 null）")
    void noTenantsStillReturnsWellFormedSummary() {
        stubTenants();
        LocalDate date = LocalDate.now().minusDays(1);

        String result = storageSnapshotJob.execute(date.toString());

        Map<String, Map<String, String>> summary = parseSummary(result);
        assertTrue(summary.containsKey(date.toString()), "即使没有租户，也要有这一天的键");
        assertTrue(summary.get(date.toString()).isEmpty());
        // 无主文件自检与租户无关，照样要跑
        verify(fileMapper).selectOrphanCount();
        verifyNoInteractions(storageSnapshotService);
    }

    // ========== 平台级自检 ==========

    @Test
    @DisplayName("🔴 无主文件自检只查一次——它是平台级的，不随租户数与天数放大")
    void orphanCheckRunsExactlyOnce() {
        stubTenants(1L, 121L, 162L);
        LocalDate end = LocalDate.now().minusDays(1);

        // 3 个租户 × 3 天 = 9 次采样，但自检必须还是 1 次。
        // 用 @TenantJob 那种写法会被每个租户重复打一遍，
        // N 条一模一样的「发现 X 个无主文件」看起来像是每个租户各有 X 个
        storageSnapshotJob.execute(end.minusDays(2) + "~" + end);

        verify(storageSnapshotService, times(9)).sampleDaily(any());
        verify(fileMapper, times(1)).selectOrphanCount();
    }

    @Test
    @DisplayName("没有无主文件时不去查字节数；COUNT 返回 NULL 也不许炸")
    void orphanSumSizeOnlyQueriedWhenThereAreOrphans() {
        stubTenants(121L);
        // 🔴 故意不 stub selectOrphanCount()：Mockito 默认返回 null，
        //    正好覆盖「COUNT 在某些库上空表返回 NULL」这种情况，orZero 必须把它当 0。
        //    而 selectOrphanSumSize() 返回 NULL 时同理 —— 少一个判空，
        //    在一个凌晨跑的 Job 里的表现是「这个月的存储没采样」，不是「报错」
        storageSnapshotJob.execute(LocalDate.now().minusDays(1).toString());
        verify(fileMapper, never()).selectOrphanSumSize();
    }

    @Test
    @DisplayName("有无主文件时才去查规模，好让 WARN 里带上「多少字节」")
    void orphanSumSizeQueriedWhenThereAreOrphans() {
        stubTenants(121L);
        when(fileMapper.selectOrphanCount()).thenReturn(7L);
        when(fileMapper.selectOrphanSumSize()).thenReturn(3L * 1024 * 1024 * 1024);

        storageSnapshotJob.execute(LocalDate.now().minusDays(1).toString());

        verify(fileMapper).selectOrphanSumSize();
    }

    @Test
    @DisplayName("COUNT 为 0（不是 NULL）时同样不去查字节数")
    void orphanSumSizeSkippedWhenCountIsZero() {
        stubTenants(121L);
        when(fileMapper.selectOrphanCount()).thenReturn(0L);

        storageSnapshotJob.execute(LocalDate.now().minusDays(1).toString());

        verify(fileMapper, never()).selectOrphanSumSize();
    }

    // ========== 装配 ==========

    @Test
    @DisplayName("🔴 execute 必须带 @TenantIgnore——它自己逐租户设上下文")
    void executeIsTenantIgnored() throws NoSuchMethodException {
        // 没有它，Job 线程上「无租户」会让 getTenantIdList() 直接被拦掉，
        // 整个任务在第一步就抛「租户编号不存在」，一天都采不到
        assertNotNull(StorageSnapshotJob.class.getMethod("execute", String.class)
                .getAnnotation(TenantIgnore.class), "execute 上的 @TenantIgnore 不见了");
    }

    // ========== 辅助 ==========

    private void stubTenants(Long... tenantIds) {
        when(tenantCommonApi.getTenantIdList()).thenReturn(Arrays.asList(tenantIds));
    }

    /**
     * 断言参数被拒，并且<b>一次采样都没发生</b>
     *
     * <p>🔴 后半句才是重点：参数写错时「退而求其次采昨天」是最坏的处置 ——
     * 运维以为补跑了指定的那天，摘要看起来还成功了，而缺的那天永远缺着。
     * 连 {@code fileMapper} 都不许碰：既然决定不干了，就别顺手查一次库。
     *
     * <p>⚠️ 只能在「这个测试还没成功跑过 execute」时调用：
     * {@code verifyNoInteractions} 对<b>累计</b>交互做判断，
     * 前面已经采过样的话这里必然失败，而失败信息看着像是「参数校验没生效」。
     */
    private void assertRejected(String param, String expectedInMessage) {
        String result = storageSnapshotJob.execute(param);

        assertTrue(result.startsWith("参数不合法："), "应该以「参数不合法：」开头，实际是：" + result);
        assertTrue(result.contains(expectedInMessage),
                "错误信息里应该包含「" + expectedInMessage + "」，实际是：" + result);
        verifyNoInteractions(storageSnapshotService, tenantCommonApi, fileMapper);
    }

    /** 抓出这个测试里<b>所有</b>被采样的日期，按调用顺序 */
    private List<LocalDate> sampledDates() {
        ArgumentCaptor<LocalDate> captor = ArgumentCaptor.forClass(LocalDate.class);
        verify(storageSnapshotService, atLeastOnce()).sampleDaily(captor.capture());
        return captor.getAllValues();
    }

    private Map<String, Map<String, String>> parseSummary(String result) {
        assertNotNull(result, "Job 必须返回一段摘要，它会被写进 infra_job_log");
        return JsonUtils.parseObject(result, new TypeReference<Map<String, Map<String, String>>>() {
        });
    }

}
