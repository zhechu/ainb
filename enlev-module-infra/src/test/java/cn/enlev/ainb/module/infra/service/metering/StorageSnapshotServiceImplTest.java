package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageAmount;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageSnapshotDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.StorageSnapshotMapper;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link StorageSnapshotServiceImpl} 的单元测试
 *
 * <h3>为什么这里的数字要一个个手算写死</h3>
 * GB·月的口径是 {@code SUM(每日 GB) / 当月天数}，而「除以当月天数」这一步在两种错法下都<b>不报错</b>：
 * 除以「已采样天数」会让漏跑那个月反而算出更大的数，除以 30 会让二月多收 7%。
 * 用随机数或「大致对得上」的断言都测不出来，只有把 10 GB / 31 天 = 0.3226 这样的具体值钉住才行。
 *
 * <p>同理，幂等那几条测的是「同一天不会累加两次」——累加两次的表现是<b>双倍的存储费</b>，
 * 而它是全表最容易在重构中被弄丢的一句 {@code WHERE}。
 *
 * @author 走进新时代
 */
public class StorageSnapshotServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final long ONE_GB = 1024L * 1024L * 1024L;
    private static final String JOB_OPERATOR = "StorageSnapshotJob";

    /** 10 月有 31 天，10 GB / 31 = 0.32258065（中间 8 位）→ 落库 0.3226（4 位） */
    private static final LocalDate OCT_15 = LocalDate.of(2026, 10, 15);

    @InjectMocks
    private StorageSnapshotServiceImpl storageSnapshotService;

    @Mock
    private StorageSnapshotMapper storageSnapshotMapper;

    @Mock
    private FileMapper fileMapper;

    @Mock
    private ResourceQuotaService resourceQuotaService;

    /**
     * 单价快照的取值点。🔴 不 stub：默认返回 {@code null}，于是 {@code price_snapshot} 留空。
     * 本类钉的是 GB·月 的算法与幂等，取单价那一支由 {@code MeteringPriceResolverTest} 单独钉 ——
     * 两边都 stub 的话，「哪一处逻辑错了」就分不出来了
     */
    @Mock
    private MeteringPriceResolver meteringPriceResolver;

    @BeforeEach
    void setUpTenantContext() {
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    // ==================== GB·月 的口径 ====================

    @Test
    @DisplayName("🔴 GB·月 = 当日 GB / 当月天数，不是当日 GB——除以「已采样天数」会让漏跑那个月反而算出更大的数")
    void gbMonthDividesByDaysInMonthNotSampledDays() {
        stubFiles(10L * ONE_GB, 42L,
                Arrays.asList(amount("QLZG_MATERIAL", 8L * ONE_GB), amount("QLZG_REPORT", 2L * ONE_GB)),
                Arrays.asList(amount("20", 9L * ONE_GB), amount("10", 1L * ONE_GB)));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        assertTrue(storageSnapshotService.sampleDaily(OCT_15));

        StorageSnapshotDO inserted = captureInsert();
        assertEquals(new BigDecimal("0.3226"), inserted.getTotalGbMonth(),
                "10 GB / 31 天 = 0.32258065，落库收到 4 位是 0.3226");
        assertEquals(10L * ONE_GB, inserted.getTotalBytes(), "total_bytes 是月末最后一天的字节数，不参与计费但要能对趋势");
        assertEquals(42L, inserted.getFileCount());
    }

    @Test
    @DisplayName("🔴 二月除以 28，不是除以 30——除以 30 会让二月少收 7%")
    void februaryDividesBy28() {
        stubFiles(28L * ONE_GB, 1L, List.of(amount("QLZG_MATERIAL", 28L * ONE_GB)), List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-02")).thenReturn(null);

        storageSnapshotService.sampleDaily(LocalDate.of(2026, 2, 10));

        // 28 GB / 28 天 = 1.0000。若按 30 天算会得到 0.9333，差 7%
        assertEquals(new BigDecimal("1.0000"), captureInsert().getTotalGbMonth());
    }

    @Test
    @DisplayName("🔴 逐日累加：第二天的 GB·月 = 前一天的累计 + 当日贡献，sampled_days 是「天数」不是「日期」")
    void accumulatesDayByDay() {
        stubFiles(10L * ONE_GB, 42L,
                Arrays.asList(amount("QLZG_MATERIAL", 8L * ONE_GB), amount("QLZG_REPORT", 2L * ONE_GB)),
                Arrays.asList(amount("20", 9L * ONE_GB), amount("10", 1L * ONE_GB)));
        StorageSnapshotDO existing = new StorageSnapshotDO();
        existing.setId(7001L);
        existing.setTenantId(TENANT_ID);
        existing.setSnapshotMonth("2026-10");
        existing.setSampledDays(14);
        existing.setTotalGbMonth(new BigDecimal("4.5161"));
        existing.setLastSampledDate(LocalDate.of(2026, 10, 14));
        existing.setByBizType(mapOf("QLZG_MATERIAL", "3.6129"));
        existing.setByStorageKind(mapOf("S3", "4.0645"));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(existing);
        when(storageSnapshotMapper.accumulateSample(any(StorageSnapshotDO.class), eq(OCT_15))).thenReturn(1);

        assertTrue(storageSnapshotService.sampleDaily(OCT_15));

        StorageSnapshotDO patch = captureAccumulate(OCT_15);
        assertEquals(7001L, patch.getId());
        assertEquals(15, patch.getSampledDays(), "14 + 1：sampled_days 是本月已采样的天数，不是「本月的第几天」");
        assertEquals(new BigDecimal("4.8387"), patch.getTotalGbMonth(), "4.5161 + 0.32258065 = 4.83868065 → 4.8387");
        assertEquals(OCT_15, patch.getLastSampledDate());

        Map<String, BigDecimal> byBizType = patch.getByBizType();
        assertEquals(new BigDecimal("3.8710"), byBizType.get("QLZG_MATERIAL"), "3.6129 + 0.25806452 → 3.8710");
        assertEquals(new BigDecimal("0.0645"), byBizType.get("QLZG_REPORT"), "旧拆分里没有的键要并进来，不能丢");

        Map<String, BigDecimal> byStorageKind = patch.getByStorageKind();
        assertEquals(new BigDecimal("4.3548"), byStorageKind.get("S3"), "4.0645 + 0.29032258 → 4.3548");
        assertEquals(new BigDecimal("0.0323"), byStorageKind.get("LOCAL"), "1 GB / 31 = 0.03225806 → 0.0323");
    }

    @Test
    @DisplayName("一个租户也没有文件时照样要落一行 0 —— 「这个月真的没存东西」与「Job 漏跑」必须能区分")
    void emptyTenantStillProducesARow() {
        stubFiles(0L, 0L, List.of(), List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        assertTrue(storageSnapshotService.sampleDaily(OCT_15));

        StorageSnapshotDO inserted = captureInsert();
        assertEquals(new BigDecimal("0.0000"), inserted.getTotalGbMonth());
        assertEquals(0L, inserted.getTotalBytes());
        assertEquals(1, inserted.getSampledDays(),
                "sampled_days 是漏跑的自检列：这一行存在就说明 Job 跑了，与「跑了但没采到」是两回事");
        assertTrue(inserted.getByBizType().isEmpty());
    }

    @Test
    @DisplayName("🔴 聚合返回 null 时按 0 处理，不抛 NPE——凌晨的定时任务抛出去的后果是「这个月没采样」")
    void nullAggregatesAreTreatedAsZero() {
        when(fileMapper.selectSumSizeByTenant(TENANT_ID)).thenReturn(null);
        when(fileMapper.selectCountByTenant(TENANT_ID)).thenReturn(null);
        when(fileMapper.selectSumSizeGroupByBizType(TENANT_ID)).thenReturn(new ArrayList<>());
        when(fileMapper.selectSumSizeGroupByStorageKind(TENANT_ID)).thenReturn(new ArrayList<>());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        assertTrue(storageSnapshotService.sampleDaily(OCT_15));
        assertEquals(0L, captureInsert().getTotalBytes());
    }

    // ==================== 幂等 ====================

    @Test
    @DisplayName("🔴 同一天重复跑不累加第二次——累加两次的表现是双倍的存储费")
    void sameDayIsIdempotent() {
        stubFiles(10L * ONE_GB, 42L, List.of(amount("QLZG_MATERIAL", 10L * ONE_GB)), List.of());
        StorageSnapshotDO existing = new StorageSnapshotDO();
        existing.setId(7001L);
        existing.setSampledDays(15);
        existing.setTotalGbMonth(new BigDecimal("4.8387"));
        existing.setLastSampledDate(OCT_15);
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(existing);

        assertFalse(storageSnapshotService.sampleDaily(OCT_15), "已经采过的那一天必须返回 false，调用方当它是正常结果");

        verify(storageSnapshotMapper, never()).insert(any(StorageSnapshotDO.class));
        verify(storageSnapshotMapper, never()).accumulateSample(any(StorageSnapshotDO.class), any(LocalDate.class));
        // 🔴 也不该去动配额：重复跑一次就把 STORAGE_GB 又同步一遍，虽然写的是绝对值、结果一样，
        //    但那是一次没有必要的写，而「没必要」在凌晨的定时任务里等于「有机会出错」
        verifyNoInteractions(resourceQuotaService);
    }

    @Test
    @DisplayName("🔴 accumulateSample 返回 0 行是「被并发抢先」，是正常结果，不是失败")
    void lostRaceIsNotAFailure() {
        stubFiles(10L * ONE_GB, 42L, List.of(amount("QLZG_MATERIAL", 10L * ONE_GB)), List.of());
        StorageSnapshotDO existing = new StorageSnapshotDO();
        existing.setId(7001L);
        existing.setSampledDays(14);
        existing.setTotalGbMonth(new BigDecimal("4.5161"));
        existing.setLastSampledDate(LocalDate.of(2026, 10, 14));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(existing);
        when(storageSnapshotMapper.accumulateSample(any(StorageSnapshotDO.class), eq(OCT_15))).thenReturn(0);

        assertFalse(storageSnapshotService.sampleDaily(OCT_15));
        verifyNoInteractions(resourceQuotaService);
    }

    @Test
    @DisplayName("🔴 补跑历史某天后，当天的正常采样不能被那个过去的日期永久挡住")
    void backfillDoesNotBlockLaterDays() {
        stubFiles(10L * ONE_GB, 42L, List.of(amount("QLZG_MATERIAL", 10L * ONE_GB)), List.of());
        StorageSnapshotDO existing = new StorageSnapshotDO();
        existing.setId(7001L);
        existing.setSampledDays(20);
        existing.setTotalGbMonth(new BigDecimal("6.4516"));
        // 昨天补跑了 10 月 5 号，于是 last_sampled_date 停在一个过去的日子上
        existing.setLastSampledDate(LocalDate.of(2026, 10, 5));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(existing);
        when(storageSnapshotMapper.accumulateSample(any(StorageSnapshotDO.class), eq(OCT_15))).thenReturn(1);

        // 判据是 <> 而不是 <：用 < 的话这里会被 2026-10-05 永久挡住，
        // 而这个月的 GB·月就悄悄少了一天，没有任何一处报错
        assertTrue(storageSnapshotService.sampleDaily(OCT_15));
        assertEquals(21, captureAccumulate(OCT_15).getSampledDays());
    }

    // ==================== 漏跑检测 ====================

    @Test
    @DisplayName("🔴 检测到漏跑时仍然要采样——漏跑是「少了一天」，停下不改只会让它变成「少了两天」")
    void gapDoesNotStopSampling() {
        stubFiles(10L * ONE_GB, 42L, List.of(amount("QLZG_MATERIAL", 10L * ONE_GB)), List.of());
        StorageSnapshotDO existing = new StorageSnapshotDO();
        existing.setId(7001L);
        // 今天是本月第 15 天，却只采到 3 天：中间漏了 11 天。
        // 那 11 天在 total_gb_month 里是空的，出账前必须补齐或按比例折算，🔴 不能当成 0 存储出账
        existing.setSampledDays(3);
        existing.setTotalGbMonth(new BigDecimal("0.9677"));
        existing.setLastSampledDate(LocalDate.of(2026, 10, 3));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(existing);
        when(storageSnapshotMapper.accumulateSample(any(StorageSnapshotDO.class), eq(OCT_15))).thenReturn(1);

        assertTrue(storageSnapshotService.sampleDaily(OCT_15));
        assertEquals(4, captureAccumulate(OCT_15).getSampledDays());
    }

    // ==================== 拆分维度 ====================

    @Test
    @DisplayName("🔴 介质编号在 Java 侧翻译成枚举名，SQL 只返回原始数字——枚举是事实源，两处维护必然漂移")
    void storageKindIsTranslatedInJava() {
        stubFiles(4L * ONE_GB, 4L, List.of(),
                Arrays.asList(amount("20", 1L * ONE_GB), amount("10", 1L * ONE_GB),
                        amount("1", 1L * ONE_GB), amount("11", 1L * ONE_GB)));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        Map<String, BigDecimal> byKind = captureInsert().getByStorageKind();
        assertTrue(byKind.containsKey("S3"), "20 应翻译成 S3，实际键：" + byKind.keySet());
        assertTrue(byKind.containsKey("LOCAL"), "10 应翻译成 LOCAL");
        assertTrue(byKind.containsKey("DB"), "1 应翻译成 DB");
        assertTrue(byKind.containsKey("FTP"), "11 应翻译成 FTP");
        assertFalse(byKind.containsKey("20"), "键里不该再出现原始数字");
    }

    @Test
    @DisplayName("🔴 config_id 悬空（-1）与认不出的编号都归到 UNKNOWN，比 INNER JOIN 静默丢掉诚实")
    void danglingConfigFallsIntoUnknown() {
        stubFiles(3L * ONE_GB, 3L, List.of(),
                Arrays.asList(amount("-1", 1L * ONE_GB), amount("999", 1L * ONE_GB), amount("abc", 1L * ONE_GB)));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        Map<String, BigDecimal> byKind = captureInsert().getByStorageKind();
        assertEquals(1, byKind.size(), "三种坏值都应归到同一个 UNKNOWN，实际：" + byKind);
        // 3 GB / 31 = 0.09677419 → 0.0968。🔴 若这里被拆成三项各自四舍五入，
        //    或者被 INNER JOIN 丢掉，加起来就不等于 total_gb_month，而客户做内部结算时第一件事就是把各项加一遍
        assertEquals(new BigDecimal("0.0968"), byKind.get("UNKNOWN"));
    }

    @Test
    @DisplayName("🔴 同名分组要累加而不是覆盖——覆盖的表现是 by_storage_kind 各项加起来小于 total_gb_month")
    void duplicateGroupNamesAreSummedNotOverwritten() {
        stubFiles(2L * ONE_GB, 2L,
                Arrays.asList(amount("QLZG_MATERIAL", 1L * ONE_GB), amount("QLZG_MATERIAL", 1L * ONE_GB)),
                List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        StorageSnapshotDO inserted = captureInsert();
        assertEquals(new BigDecimal("0.0645"), inserted.getByBizType().get("QLZG_MATERIAL"),
                "1 GB + 1 GB = 2 GB，2 / 31 = 0.06451613 → 0.0645");
        assertEquals(inserted.getTotalGbMonth(), inserted.getByBizType().get("QLZG_MATERIAL"),
                "各项加起来必须等于 total_gb_month，否则对不上账且没人报错");
    }

    @Test
    @DisplayName("🔴 拆分用 LinkedHashMap：JSON 落库后键的顺序稳定，客户两个月对账单能逐行比对")
    void splitKeepsInsertionOrder() {
        stubFiles(3L * ONE_GB, 3L,
                Arrays.asList(amount("QLZG_TEMPLATE", 1L * ONE_GB), amount("QLZG_MATERIAL", 1L * ONE_GB),
                        amount("QLZG_REPORT", 1L * ONE_GB)),
                List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        // HashMap 的顺序随容量变化，看起来像「这个月多了一项、少了一项」
        assertEquals(List.of("QLZG_TEMPLATE", "QLZG_MATERIAL", "QLZG_REPORT"),
                new ArrayList<>(captureInsert().getByBizType().keySet()));
    }

    // ==================== 刻意留空的列 ====================

    @Test
    @DisplayName("🔴 byDept / cost / priceSnapshot 三列一律留 null——宁可为空，不可看着对")
    void deferredColumnsStayNull() {
        stubFiles(10L * ONE_GB, 42L, List.of(amount("QLZG_MATERIAL", 10L * ONE_GB)), List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        StorageSnapshotDO inserted = captureInsert();
        // byDept：infra_file 上没有部门，而存量文件的部门在 I0 阶段根本查不到。
        // 🔴 拿「现有文件里能查到部门的那部分」先出一份拆分，出来的 JSON 看着是完整的
        //    （每个部门都有数），实际上悄悄漏掉了所有存量文件，而信创客户正是拿它做内部结算的
        assertNull(inserted.getByDept());
        // cost / priceSnapshot：定价口径随 I6 的对账页一起定。现在填就得凭空发明一个价格来源，
        // 而单价一旦落进 price_snapshot 就是「当时的价」，编错了以后没法解释
        assertNull(inserted.getCost());
        assertNull(inserted.getPriceSnapshot());
    }

    // ==================== 审计字段与租户 ====================

    @Test
    @DisplayName("🔴 creator / updater 写固定标识而不是登录用户编号——定时任务线程上没有登录态")
    void auditFieldsCarryTheJobIdentity() {
        stubFiles(ONE_GB, 1L, List.of(), List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        StorageSnapshotDO inserted = captureInsert();
        assertEquals(JOB_OPERATOR, inserted.getCreator());
        // §11.14.1 判据 2 要求「这张只追加的表是被谁改的」能从数据里看出来，不是靠 grep 源码
        assertEquals(JOB_OPERATOR, inserted.getUpdater());
        assertEquals(TENANT_ID, inserted.getTenantId());
        assertEquals("2026-10", inserted.getSnapshotMonth());
        assertNotNull(inserted.getCreateTime(),
                "create_time 由 Service 手填：AppendOnlyDO 不继承 BaseDO，框架的 insertFill 不会触发");
    }

    @Test
    @DisplayName("更新当月行时不重写 tenant_id / snapshot_month / creator —— 它们是唯一键与出生证明")
    void accumulateDoesNotRewriteIdentityColumns() {
        stubFiles(ONE_GB, 1L, List.of(), List.of());
        StorageSnapshotDO existing = new StorageSnapshotDO();
        existing.setId(7001L);
        existing.setSampledDays(14);
        existing.setLastSampledDate(LocalDate.of(2026, 10, 14));
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(existing);
        when(storageSnapshotMapper.accumulateSample(any(StorageSnapshotDO.class), eq(OCT_15))).thenReturn(1);

        storageSnapshotService.sampleDaily(OCT_15);

        StorageSnapshotDO patch = captureAccumulate(OCT_15);
        assertNull(patch.getTenantId(), "MP 的 NOT_NULL 策略下，null 字段不进 SET");
        assertNull(patch.getSnapshotMonth());
        assertNull(patch.getCreator());
        assertNull(patch.getCreateTime());
    }

    @Test
    @DisplayName("🔴 没有租户上下文就大声失败——定时任务忘了 TenantUtils.execute 时必须炸，不能采到无主的行上")
    void requiresTenantContext() {
        TenantContextHolder.clear();
        assertThrows(NullPointerException.class, () -> storageSnapshotService.sampleDaily(OCT_15));
        verifyNoInteractions(fileMapper);
    }

    @Test
    @DisplayName("date 为 null 直接拒绝——月份是按它算出来的，兜成 now() 会让补跑落进错误的账期")
    void requiresDate() {
        assertThrows(IllegalArgumentException.class, () -> storageSnapshotService.sampleDaily(null));
        verifyNoInteractions(fileMapper);
    }

    // ==================== 存量配额同步 ====================

    @Test
    @DisplayName("🔴 同步配额传的是本次采样的绝对值，不是增量——存量维度累加会重复计数")
    void syncsStockQuotaWithAbsoluteValues() {
        stubFiles(10L * ONE_GB, 42L, List.of(), List.of());
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-10")).thenReturn(null);

        storageSnapshotService.sampleDaily(OCT_15);

        verify(resourceQuotaService).syncStockUsage(ResourceTypeEnum.STORAGE_GB, 10L * ONE_GB);
        verify(resourceQuotaService).syncStockUsage(ResourceTypeEnum.FILE_COUNT, 42L);
        // 🔴 只许有这两次。若哪天这里多出一句 checkAndConsume(STORAGE_GB, ...)，
        //    存量维度就会被累加：同一个文件传三次算三份存储费，删掉也永远不降
        verifyNoMoreInteractions(resourceQuotaService);
    }

    // ==================== 查询 ====================

    @Test
    @DisplayName("getSnapshot 按当前租户上下文查，不接受调用方传租户")
    void getSnapshotUsesTenantContext() {
        StorageSnapshotDO row = new StorageSnapshotDO();
        when(storageSnapshotMapper.selectByTenantAndMonth(TENANT_ID, "2026-09")).thenReturn(row);

        assertEquals(row, storageSnapshotService.getSnapshot("2026-09"));
    }

    // ==================== 辅助 ====================

    private void stubFiles(long totalBytes, long fileCount,
                           List<StorageAmount> byBizType, List<StorageAmount> byStorageKind) {
        when(fileMapper.selectSumSizeByTenant(TENANT_ID)).thenReturn(totalBytes);
        when(fileMapper.selectCountByTenant(TENANT_ID)).thenReturn(fileCount);
        when(fileMapper.selectSumSizeGroupByBizType(TENANT_ID)).thenReturn(new ArrayList<>(byBizType));
        when(fileMapper.selectSumSizeGroupByStorageKind(TENANT_ID)).thenReturn(new ArrayList<>(byStorageKind));
    }

    private StorageSnapshotDO captureInsert() {
        ArgumentCaptor<StorageSnapshotDO> captor = ArgumentCaptor.forClass(StorageSnapshotDO.class);
        verify(storageSnapshotMapper).insert(captor.capture());
        return captor.getValue();
    }

    private StorageSnapshotDO captureAccumulate(LocalDate date) {
        ArgumentCaptor<StorageSnapshotDO> captor = ArgumentCaptor.forClass(StorageSnapshotDO.class);
        verify(storageSnapshotMapper).accumulateSample(captor.capture(), eq(date));
        return captor.getValue();
    }

    private static StorageAmount amount(String name, long bytes) {
        StorageAmount amount = new StorageAmount();
        amount.setName(name);
        amount.setBytes(bytes);
        return amount;
    }

    private static Map<String, BigDecimal> mapOf(String key, String value) {
        Map<String, BigDecimal> map = new LinkedHashMap<>();
        map.put(key, new BigDecimal(value));
        return map;
    }

}
