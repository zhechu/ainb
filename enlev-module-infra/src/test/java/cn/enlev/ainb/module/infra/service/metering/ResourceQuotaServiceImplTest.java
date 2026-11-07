package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.ResourceQuotaSaveReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.dal.mysql.metering.ResourceQuotaMapper;
import cn.enlev.ainb.module.infra.enums.metering.QuotaExceedActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_ACTION_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_DUPLICATE;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_EXCEEDED;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_HISTORY_READONLY;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_KEY_IMMUTABLE;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_NOT_EXISTS;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_PERIOD_KEY_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_PERIOD_TYPE_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_TYPE_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ResourceQuotaServiceImpl} 的单元测试
 *
 * <h3>这个类要测的不是「配额够不够」，而是五种「错法都是静默的」行为</h3>
 * <ol>
 *   <li><b>存量按累加算</b>：同一个文件传三次收三份存储费，删掉永远不降——所以两个入口都要断言互相拒绝；</li>
 *   <li><b>超额却不记用量</b>：超额部分本身要按 {@code price_per_unit} 出账，漏记等于白送；</li>
 *   <li><b>告警发两遍或一遍都不发</b>：轰炸的结局是运维把告警关掉，于是真超额那次也没人看见；</li>
 *   <li><b>THROTTLE 被悄悄当成 WARN</b>：MVP 期没有执行者，但标记必须照传，否则 I11 接手时找不到欠账。</li>
 *   <li><b>把「写绝对值」翻译成「+= 目标 - 刚读到的旧值」</b>：那个旧值必然过期，
 *       两次采样各加一遍就翻倍，而闸门是拿这个数放行的——见
 *       {@link #stockSyncWritesAbsoluteValue()}，它断言的是写进去的值本身，不是增量。</li>
 * </ol>
 *
 * <p>⚠️ 这里对 {@code quota_used} 的每一次断言都是<b>从库里重新读出来的那个值</b>，
 * 不是「旧值 + delta」在测试里算出来的。被测代码若改成后者，测试必须跟着失败——
 * 那正是 {@link #verdictReadsBackFromTheDatabase()} 存在的理由。
 *
 * @author 走进新时代
 */
public class ResourceQuotaServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final Long QUOTA_ID = 9001L;
    private static final long ONE_GB = 1024L * 1024L * 1024L;
    private static final String OCTOBER = "2026-10";

    @InjectMocks
    private ResourceQuotaServiceImpl resourceQuotaService;

    @Mock
    private ResourceQuotaMapper resourceQuotaMapper;

    @BeforeEach
    void setUpTenantContext() {
        // 🔴 不设的话 openPeriod 第一句 getRequiredTenantId 就抛 NPE。
        //    这也正说明「定时任务线程上默认没有当前租户」——见 StorageSnapshotJob 的注释
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void clearTenantContext() {
        // 线程是复用的（surefire 同一个 JVM 跑完所有测试），不清就会串到别的测试里去
        TenantContextHolder.clear();
    }

    // ==================== 存量 / 流量：两个入口互相拒绝 ====================

    @Test
    @DisplayName("🔴 存量维度不许走累加入口——同一个文件传三次算三份存储费，删掉也永远不降")
    void checkAndConsumeRejectsStockDimension() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.checkAndConsume(ResourceTypeEnum.STORAGE_GB, ONE_GB));
        assertTrue(ex.getMessage().contains("存量维度"), ex.getMessage());

        ex = assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.checkAndConsume(ResourceTypeEnum.FILE_COUNT, 10L));
        assertTrue(ex.getMessage().contains("FILE_COUNT"), ex.getMessage());

        verifyNoInteractions(resourceQuotaMapper);
    }

    @Test
    @DisplayName("🔴 流量维度不许走绝对值入口——只记到当天最后一次，前面几万次全部消失")
    void syncStockUsageRejectsFlowDimension() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.syncStockUsage(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB));
        assertTrue(ex.getMessage().contains("流量维度"), ex.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.syncStockUsage(ResourceTypeEnum.TOKEN, 4096L));
        assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.syncStockUsage(ResourceTypeEnum.CONVERT_COUNT, 3L));

        verifyNoInteractions(resourceQuotaMapper);
    }

    @Test
    @DisplayName("🔴 存量不许为负——负的绝对值会把 quota_used 拉到 0，于是超额的部分永久免费")
    void syncStockUsageRejectsNegative() {
        assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.syncStockUsage(ResourceTypeEnum.STORAGE_GB, -1L));
        verifyNoInteractions(resourceQuotaMapper);
    }

    // ==================== 零用量与「没配配额」 ====================

    @Test
    @DisplayName("🔴 0 用量完全不碰配额表——开期有副作用（INSERT），不该被一次什么都没发生的调用触发")
    void zeroUsageNeverTouchesTheTable() {
        QuotaCheckResult zero = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, 0L);
        assertTrue(zero.isUnlimited());
        assertNull(zero.getQuotaUsed());

        assertTrue(resourceQuotaService.checkAndConsume(ResourceTypeEnum.TOKEN, -5L).isUnlimited());

        // 🔴 一次空转的调用若造出一行 quota_used = 0 的当期行，表里会长满没人配过配额的空壳，
        //    而「有行」与「没配」在私有化交付时是两个完全不同的对话
        verifyNoInteractions(resourceQuotaMapper);
    }

    @Test
    @DisplayName("🔴 没有模板行 = 从没设过配额 = 不限量，刻意不自动造一行 quota_limit = 0 的")
    void missingTemplateMeansUnlimitedNotZeroQuota() {
        when(resourceQuotaMapper.selectByUniqueKey(eq(TENANT_ID), eq("TRAFFIC_OUT_GB"),
                eq("MONTH"), any())).thenReturn(null);
        when(resourceQuotaMapper.selectTemplate(TENANT_ID, "TRAFFIC_OUT_GB")).thenReturn(null);

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);

        assertTrue(result.isUnlimited());
        assertNull(result.getActionOnExceed());
        assertNull(result.getQuotaLimit());
        assertNull(result.getRemaining(), "不受约束时不能说「剩余无限」，出账也不该出现任何配额字样");
        assertEquals(ResourceTypeEnum.TRAFFIC_OUT_GB, result.getResourceType());
        assertEquals("GB", result.getUnit(), "单位仍然要带上：调用方可能把它写进审计日志");
        assertEquals("下行流量未设配额", result.describe());
        verify(resourceQuotaMapper, never()).insert(any(ResourceQuotaDO.class));
    }

    @Test
    @DisplayName("🔴 status = 关闭表示「这一项不限量」，不是「不许用」——与 BLOCK 是相反的两件事")
    void disabledQuotaMeansUnlimited() {
        ResourceQuotaDO disabled = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("9.0000"),
                QuotaExceedActionEnum.BLOCK, ResourceQuotaDO.STATUS_DISABLE);
        stubCurrentPeriod(disabled);

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);

        assertTrue(result.isUnlimited());
        assertFalse(result.isExceeded(), "已用 9 / 上限 5，但配额被关掉了 —— 关掉就是不限量");
        // 🔴 这一条是关键：一个把「关闭」读成「禁用」的实现会在这里抛 QUOTA_EXCEEDED，
        //    表现是运维在后台关掉了某一项配额，客户反而当场停服
        verify(resourceQuotaMapper, never()).consumeById(anyLong(), any());
        verify(resourceQuotaMapper, never()).consumeByIdIfWithinLimit(anyLong(), any());
    }

    // ==================== 上限为 0：不设限，但用量照记 ====================

    @Test
    @DisplayName("🔴 quota_limit = 0 表示不设限，但用量仍然要记——它是「用了多少」的事实，出账与排查都要用")
    void zeroLimitStillAccumulates() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", BigDecimal.ZERO, new BigDecimal("3.0000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("4.0000"));

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);

        assertFalse(result.isUnlimited(), "有配额行、只是上限填了 0，这与「从没配过」必须能区分");
        assertFalse(result.isExceeded());
        assertFalse(result.isNotified());
        assertNull(result.getQuotaLimit());
        assertEquals(new BigDecimal("4.0000"), result.getQuotaUsed());
        // 🔴 这句话会直接进提示语与告警正文。若 describe() 不单独处理「有行但上限为 0」，
        //    拼出来的是「已用 4.0000 / null GB，剩余 null」，客户看见 null 只会认为系统坏了
        assertEquals("下行流量（2026-10）已用 4.0000 GB，未设上限", result.describe());
        verify(resourceQuotaMapper).consumeById(QUOTA_ID, new BigDecimal("1.0000"));
        // 上限为 0 时不该去动 notified_at，否则「告警过」这个状态被一个从未生效的配额占用
        verify(resourceQuotaMapper, never()).markNotified(anyLong(), any());
    }

    // ==================== BLOCK：判与加压进同一条 SQL ====================

    @Test
    @DisplayName("🔴 BLOCK 未超额时放行，且走的是带条件的原子 UPDATE，不是「先加再判」")
    void blockAllowsWhenWithinLimit() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("1.0000"),
                QuotaExceedActionEnum.BLOCK, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        when(resourceQuotaMapper.consumeByIdIfWithinLimit(QUOTA_ID, new BigDecimal("1.0000"))).thenReturn(1);
        stubReload(row, new BigDecimal("2.0000"));

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);

        assertFalse(result.isExceeded());
        assertFalse(result.isThrottled());
        assertEquals(QuotaExceedActionEnum.BLOCK, result.getActionOnExceed());
        assertEquals(new BigDecimal("2.0000"), result.getQuotaUsed());
        assertEquals(new BigDecimal("3.0000"), result.getRemaining());
        assertEquals(OCTOBER, result.getPeriodKey(), "提示语里要带上周期，否则「已用满」不知道说的是哪个月");
        // 🔴 无条件的 consumeById 一次都不许调：先加再判的话，不该记的用量已经记进去了
        verify(resourceQuotaMapper, never()).consumeById(anyLong(), any());
    }

    @Test
    @DisplayName("🔴 BLOCK 超额时抛 QUOTA_EXCEEDED，不返回 allowed=false——忘了检查布尔值的闸门等于没有闸门")
    void blockThrowsInsteadOfReturningFalse() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("4.5000"),
                QuotaExceedActionEnum.BLOCK, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        when(resourceQuotaMapper.consumeByIdIfWithinLimit(QUOTA_ID, new BigDecimal("1.0000"))).thenReturn(0);
        stubReload(row, new BigDecimal("4.5000"));

        // 抛的是 ServiceException 而不是返回一个标志位：标志位在编译期、运行期都不会有任何提示，
        // 客户超量用了一整个月，直到对账时才发现，钱已经收不回来了
        assertServiceException(
                () -> resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB),
                METERING_QUOTA_EXCEEDED, "下行流量", "4.5000 GB / 5.0000 GB，2026-10");

        verify(resourceQuotaMapper, never()).consumeById(anyLong(), any());
    }

    @Test
    @DisplayName("🔴 BLOCK 抛的是 QUOTA_EXCEEDED，不是 METERING_CAP_EXCEEDED——两个闸防的是不同事故（§21.3）")
    void blockUsesTheQuotaErrorCodeNotThePerReportCap() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("5.0000"),
                QuotaExceedActionEnum.BLOCK, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        when(resourceQuotaMapper.consumeByIdIfWithinLimit(eq(QUOTA_ID), any())).thenReturn(0);
        stubReload(row, new BigDecimal("5.0000"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB));
        assertEquals(METERING_QUOTA_EXCEEDED.getCode(), ex.getCode());
    }

    // ==================== WARN / THROTTLE：无条件累加 ====================

    @Test
    @DisplayName("🔴 WARN 超额了也要把用量记进去——超额部分本身要按 price_per_unit 出账，漏记等于白送")
    void warnStillAccumulatesWhenExceeded() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("4.5000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("5.5000"));
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(0);

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);

        assertTrue(result.isExceeded());
        assertFalse(result.isThrottled(), "配的是 WARN，不是 THROTTLE：超额是事实，降速是对它的一种处置");
        assertFalse(result.isNotified(), "markNotified 返回 0 说明本周期已经告警过了");
        assertEquals(new BigDecimal("5.5000"), result.getQuotaUsed());
        assertEquals(new BigDecimal("-0.5000"), result.getRemaining(), "负数表示超出多少，那部分是要出账的");
        verify(resourceQuotaMapper).consumeById(QUOTA_ID, new BigDecimal("1.0000"));
    }

    @Test
    @DisplayName("🔴 THROTTLE 超额时 throttled 必须为 true——MVP 期没有执行者，但不许悄悄降级成 WARN")
    void throttleIsNotSilentlyDegradedToWarn() {
        ResourceQuotaDO throttleRow = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("4.5000"),
                QuotaExceedActionEnum.THROTTLE, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(throttleRow);
        stubReload(throttleRow, new BigDecimal("5.5000"));
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(0);

        QuotaCheckResult throttled = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);
        assertTrue(throttled.isThrottled());
        assertTrue(throttled.isExceeded());
        assertEquals(QuotaExceedActionEnum.THROTTLE, throttled.getActionOnExceed());

        // 同样的水位、只把配置改成 WARN，结果必须不一样。
        // 🔴 这两句是「不静默降级」那条纪律唯一的机器验证：若当初把 THROTTLE 合并进 WARN 分支，
        //    I11 接 dispatcher 时就只剩翻 git 历史这一条路了
        ResourceQuotaDO warnRow = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("4.5000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(warnRow);
        QuotaCheckResult warned = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);
        assertFalse(warned.isThrottled());
        assertTrue(warned.isExceeded(), "超额是事实，与怎么处置无关");
    }

    @Test
    @DisplayName("🔴 未超额时 throttled 为 false，即使配的是 THROTTLE——降速只在超额之后")
    void throttleOnlyAppliesAfterExceeding() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("0.5000"),
                QuotaExceedActionEnum.THROTTLE, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("1.5000"));

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);
        assertFalse(result.isThrottled());
        assertFalse(result.isExceeded());
        assertFalse(result.isNotified(), "1.5 < 5 * 0.8，还没到告警线，不该去动 notified_at");
        verify(resourceQuotaMapper, never()).markNotified(anyLong(), any());
    }

    // ==================== 告警去重 ====================

    @Test
    @DisplayName("🔴 告警只在本周期第一次跨线时发——去重靠 notified_at 的 WHERE 条件，不靠 Java 侧读一遍再判")
    void warnsExactlyOncePerPeriod() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("3.9000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("4.9000"));

        // 第一次跨线：markNotified 的 WHERE notified_at IS NULL 命中，返回 1
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(1);
        assertTrue(resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB).isNotified());

        // 之后每次调用都满足 warnReached，但 UPDATE 匹配 0 行 → notified = false。
        // 🔴 若去重写在 Java 侧（读一遍 notified_at 再判），两个并发线程会各发一条
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(0);
        assertFalse(resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB).isNotified());
        assertFalse(resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB).isNotified());
    }

    @Test
    @DisplayName("warn_ratio 为 null 时按 0.8 兜底，与 DDL 默认值一致")
    void warnRatioFallsBackToDefault() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("10.0000"), new BigDecimal("7.0000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        row.setWarnRatio(null);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("8.0000"));
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(1);

        // 8.0000 >= 10 * 0.8，正好踩线
        assertTrue(resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB).isNotified());
    }

    // ==================== 累加口径 ====================

    @Test
    @DisplayName("🔴 传给 SQL 的增量是向上取整后的 4 位小数，不是原始字节数")
    void deltaIsConvertedToQuotaUnitsBeforeWrite() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_IN_GB", new BigDecimal("1.0000"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("0.0001"));

        resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_IN_GB, 1024L);

        // 1 KB = 0.000000953 GB，向下取整就是 0 —— 成千上万次小上传一分钱配额都不占，闸形同虚设
        verify(resourceQuotaMapper).consumeById(QUOTA_ID, new BigDecimal("0.0001"));
    }

    @Test
    @DisplayName("按次计的维度原样落库，不做 GB 换算；单位是开期快照，不是查询时从枚举取")
    void countDenominatedDeltaIsNotConverted() {
        ResourceQuotaDO row = quotaRow("CONVERT_COUNT", new BigDecimal("100.0000"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("3.0000"));

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.CONVERT_COUNT, 3L);

        verify(resourceQuotaMapper).consumeById(QUOTA_ID, new BigDecimal("3.0000"));
        assertEquals("次", result.getUnit(), "单位口径改了（例如 GB 从 1024^3 改成 10^9），历史行必须还按当时的口径解释");
    }

    @Test
    @DisplayName("🔴 判定用的是累加之后重新读出来的值，不是「旧值 + delta」在 Java 里算的")
    void verdictReadsBackFromTheDatabase() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("4.5000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        // 数据库说累加之后是 9（有别的线程也在写），Java 侧算出来的会是 5.5
        stubReload(row, new BigDecimal("9.0000"));
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(1);

        QuotaCheckResult result = resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB);

        assertEquals(new BigDecimal("9.0000"), result.getQuotaUsed(),
                "用的是旧值 + delta，说明并发下会偏小 —— 偏小的后果是告警迟到，而不是报错");
        assertTrue(result.isExceeded());
        verify(resourceQuotaMapper).selectById(QUOTA_ID);
    }

    @Test
    @DisplayName("累加之后读不到配额行就大声失败——那说明当前线程的租户上下文不对")
    void missingRowAfterConsumeFailsLoudly() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        when(resourceQuotaMapper.selectById(QUOTA_ID)).thenReturn(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> resourceQuotaService.checkAndConsume(ResourceTypeEnum.TRAFFIC_OUT_GB, ONE_GB));
        assertTrue(ex.getMessage().contains("租户上下文"), ex.getMessage());
    }

    // ==================== 存量同步 ====================

    @Test
    @DisplayName("🔴 存量写的是「绝对值」，不是「增量」——降下来的那次同样要如实写小")
    void stockSyncWritesAbsoluteValue() {
        ResourceQuotaDO before = quotaRow("STORAGE_GB", new BigDecimal("20.0000"), new BigDecimal("12.0000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(before);
        stubReload(before, new BigDecimal("17.0000"));
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(1);

        QuotaCheckResult up = resourceQuotaService.syncStockUsage(ResourceTypeEnum.STORAGE_GB, 17L * ONE_GB);
        assertFalse(up.isThrottled(), "存量维度永远不降速：它没有「新动作」可以慢一点做");
        assertTrue(up.isNotified(), "17 >= 20 * 0.8，采样发现了水位就该告警");
        assertFalse(up.isExceeded());

        // 库里已经是 17，这次采样到 10 —— 配额要跟着降。
        // 🔴 存量按累加算的实现到这里只会继续往上加，删掉的文件永远占着配额
        ResourceQuotaDO before2 = quotaRow("STORAGE_GB", new BigDecimal("20.0000"), new BigDecimal("17.0000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(before2);
        stubReload(before2, new BigDecimal("10.0000"));

        QuotaCheckResult down = resourceQuotaService.syncStockUsage(ResourceTypeEnum.STORAGE_GB, 10L * ONE_GB);
        assertFalse(down.isExceeded());
        assertFalse(down.isNotified());

        // 🔴 断言的是「写进去的那个值」而不是「写了多大的增量」：增量形式（+= target - 刚读到的旧值）
        //    在这两个用例上算出来是 +5 和 -7，看着也对，但那个「旧值」来自 UPDATE 之前的一次 SELECT，
        //    两个采样都读到 12、目标都是 17 时各加 5 就得到 22 —— 而 SET = 17 写几遍都是 17。
        //    断言绝对值，才能把「幂等」这件事钉住。
        assertEquals(List.of(new BigDecimal("17.0000"), new BigDecimal("10.0000")), allStockValues());
        verify(resourceQuotaMapper, never()).consumeById(anyLong(), any());
    }

    @Test
    @DisplayName("🔴 存量超额时绝不抛 BLOCK——拒绝采样只会让闸门按一个比现实小的数放行，超额部分永久免费")
    void stockSyncNeverBlocksEvenWhenExceeded() {
        ResourceQuotaDO row = quotaRow("STORAGE_GB", new BigDecimal("10.0000"), new BigDecimal("9.0000"),
                QuotaExceedActionEnum.BLOCK, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("50.0000"));
        when(resourceQuotaMapper.markNotified(eq(QUOTA_ID), any())).thenReturn(1);

        QuotaCheckResult result = resourceQuotaService.syncStockUsage(ResourceTypeEnum.STORAGE_GB, 50L * ONE_GB);

        verify(resourceQuotaMapper).setStockUsageById(QUOTA_ID, new BigDecimal("50.0000"));
        assertTrue(result.isExceeded(), "超额是事实，必须如实报出来");
        assertFalse(result.isThrottled());
        assertEquals(QuotaExceedActionEnum.BLOCK, result.getActionOnExceed(),
                "配置照实带出来，但不执行 —— 文件早就在那儿了，没有一个「新动作」可以被拒绝");
        verify(resourceQuotaMapper, never()).consumeByIdIfWithinLimit(anyLong(), any());
    }

    @Test
    @DisplayName("🔴 采到的值与库里相同时也照写——「值没变就跳过」那个判断本身是基于过期读做的")
    void stockSyncWritesEvenWhenValueUnchanged() {
        ResourceQuotaDO row = quotaRow("FILE_COUNT", new BigDecimal("20.0000"), new BigDecimal("12.0000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);
        stubReload(row, new BigDecimal("12.0000"));

        QuotaCheckResult result = resourceQuotaService.syncStockUsage(ResourceTypeEnum.FILE_COUNT, 12L);

        // 跳过的那点收益是一行主键 UPDATE，判错的代价是「该写的没写」：
        // 库里的 12 可能已经是别人写的、而这次采样到的 12 是巧合，跳过之后就没人再写第二次。
        verify(resourceQuotaMapper).setStockUsageById(QUOTA_ID, new BigDecimal("12.0000"));
        verify(resourceQuotaMapper, never()).consumeById(anyLong(), any());
        // 水位该判还得判：写不写 UPDATE 与「要不要告警」是两件独立的事
        assertEquals(new BigDecimal("12.0000"), result.getQuotaUsed());
        assertFalse(result.isNotified());
        assertFalse(result.isExceeded());
        verify(resourceQuotaMapper, never()).markNotified(anyLong(), any());
    }

    // ==================== 开期 ====================

    @Test
    @DisplayName("当期行已存在就直接用，不再 INSERT")
    void openPeriodReusesExistingRow() {
        ResourceQuotaDO row = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), new BigDecimal("1.0000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        stubCurrentPeriod(row);

        assertSame(row, resourceQuotaService.openPeriod(ResourceTypeEnum.TRAFFIC_OUT_GB,
                QuotaPeriodTypeEnum.MONTH, LocalDateTime.of(2026, 10, 15, 3, 0)));
        verify(resourceQuotaMapper, never()).insert(any(ResourceQuotaDO.class));
        verify(resourceQuotaMapper, never()).selectTemplate(anyLong(), any());
    }

    @Test
    @DisplayName("🔴 开期是「复制模板」而不是「引用模板」，且用量与告警状态从 0 起算")
    void openPeriodCopiesTemplateAndResetsUsage() {
        ResourceQuotaDO template = new ResourceQuotaDO();
        template.setId(1L);
        template.setTenantId(TENANT_ID);
        template.setResourceType("TRAFFIC_OUT_GB");
        template.setPeriodType("TOTAL");
        template.setPeriodKey(QuotaPeriodTypeEnum.TOTAL_KEY);
        template.setUnit("GB");
        template.setQuotaLimit(new BigDecimal("500.0000"));
        template.setQuotaUsed(new BigDecimal("480.0000"));
        template.setWarnRatio(new BigDecimal("0.900"));
        template.setPricePerUnit(new BigDecimal("0.800000"));
        template.setActionOnExceed(QuotaExceedActionEnum.THROTTLE.getAction());
        template.setStatus(ResourceQuotaDO.STATUS_ENABLE);
        template.setNotifiedAt(LocalDateTime.of(2026, 9, 1, 0, 0));

        when(resourceQuotaMapper.selectByUniqueKey(eq(TENANT_ID), eq("TRAFFIC_OUT_GB"),
                eq("MONTH"), any())).thenReturn(null);
        when(resourceQuotaMapper.selectTemplate(TENANT_ID, "TRAFFIC_OUT_GB")).thenReturn(template);

        ResourceQuotaDO fresh = resourceQuotaService.openPeriod(ResourceTypeEnum.TRAFFIC_OUT_GB,
                QuotaPeriodTypeEnum.MONTH, LocalDateTime.of(2026, 10, 15, 3, 0));

        ArgumentCaptor<ResourceQuotaDO> captor = ArgumentCaptor.forClass(ResourceQuotaDO.class);
        verify(resourceQuotaMapper).insert(captor.capture());
        assertSame(captor.getValue(), fresh, "返回的必须是真正插进去的那一行");

        // 复制过来的六项：改模板不能影响已开期的行，否则「上个月按什么价算的」会失去答案
        assertEquals(new BigDecimal("500.0000"), fresh.getQuotaLimit());
        assertEquals(new BigDecimal("0.900"), fresh.getWarnRatio());
        assertEquals(new BigDecimal("0.800000"), fresh.getPricePerUnit());
        assertEquals(QuotaExceedActionEnum.THROTTLE.getAction(), fresh.getActionOnExceed());
        assertEquals("GB", fresh.getUnit());
        assertEquals(ResourceQuotaDO.STATUS_ENABLE, fresh.getStatus());
        assertEquals(TENANT_ID, fresh.getTenantId());
        assertEquals("TRAFFIC_OUT_GB", fresh.getResourceType());
        assertEquals(OCTOBER, fresh.getPeriodKey(), "开的是传入那一刻所属的月份，不是模板的 TOTAL");
        assertEquals("MONTH", fresh.getPeriodType());

        // 🔴 这两项刻意不从模板带
        assertEquals(BigDecimal.ZERO, fresh.getQuotaUsed());
        assertNull(fresh.getNotifiedAt(),
                "带上 notified_at 会让新周期一开局就被当成「已经告警过了」，这个月的告警永远发不出去");
    }

    @Test
    @DisplayName("🔴 并发开期撞唯一键不是错误，重读即可——否则每个月的第一批并发上传里必然有几个失败")
    void concurrentOpenPeriodRereadsInsteadOfFailing() {
        ResourceQuotaDO template = new ResourceQuotaDO();
        template.setResourceType("TRAFFIC_OUT_GB");
        template.setQuotaLimit(new BigDecimal("5.0000"));
        template.setActionOnExceed(QuotaExceedActionEnum.WARN.getAction());
        template.setStatus(ResourceQuotaDO.STATUS_ENABLE);
        ResourceQuotaDO winner = quotaRow("TRAFFIC_OUT_GB", new BigDecimal("5.0000"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);

        when(resourceQuotaMapper.selectByUniqueKey(eq(TENANT_ID), eq("TRAFFIC_OUT_GB"), eq("MONTH"), any()))
                .thenReturn(null)
                .thenReturn(winner);
        when(resourceQuotaMapper.selectTemplate(TENANT_ID, "TRAFFIC_OUT_GB")).thenReturn(template);
        when(resourceQuotaMapper.insert(any(ResourceQuotaDO.class)))
                .thenThrow(new DuplicateKeyException("uk_tenant_resource_period"));

        assertSame(winner, resourceQuotaService.openPeriod(ResourceTypeEnum.TRAFFIC_OUT_GB,
                QuotaPeriodTypeEnum.MONTH, LocalDateTime.of(2026, 10, 1, 0, 0)),
                "撞键之后必须拿到别人建好的那一行，不是抛给调用方");
    }

    @Test
    @DisplayName("TOTAL 行的 period_key 恒为 'TOTAL'，它就是本租户该资源的开期模板")
    void totalPeriodKeyIsConstant() {
        ResourceQuotaDO template = quotaRow("FILE_COUNT", new BigDecimal("5.0000"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        template.setPeriodType("TOTAL");
        template.setPeriodKey(QuotaPeriodTypeEnum.TOTAL_KEY);
        when(resourceQuotaMapper.selectByUniqueKey(TENANT_ID, "FILE_COUNT",
                "TOTAL", QuotaPeriodTypeEnum.TOTAL_KEY)).thenReturn(template);

        // 文件数按 TOTAL 开期：按月重置的话，存了 30 年档案的租户每个月初都重新获得一次灌满的机会
        assertSame(template, resourceQuotaService.openPeriod(ResourceTypeEnum.FILE_COUNT,
                QuotaPeriodTypeEnum.TOTAL, LocalDateTime.of(2026, 10, 15, 3, 0)));
    }

    @Test
    @DisplayName("🔴 补跑上月末的采样时，开的必须是上个月的账期，不是「跑的那一刻」所属的月份")
    void openPeriodFollowsTheGivenTimeNotNow() {
        ResourceQuotaDO september = quotaRow("STORAGE_GB", new BigDecimal("20.0000"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        september.setPeriodKey("2026-09");
        when(resourceQuotaMapper.selectByUniqueKey(TENANT_ID, "STORAGE_GB", "MONTH", "2026-09"))
                .thenReturn(september);

        // 10 月 1 号凌晨 2:30 补跑 9 月 30 号：月份必须是 2026-09
        assertSame(september, resourceQuotaService.openPeriod(ResourceTypeEnum.STORAGE_GB,
                QuotaPeriodTypeEnum.MONTH, LocalDateTime.of(2026, 9, 30, 23, 59)));
        verify(resourceQuotaMapper).selectByUniqueKey(TENANT_ID, "STORAGE_GB", "MONTH", "2026-09");
    }

    // ==================== 配置写入：createQuota / updateQuota ====================

    /**
     * 🔴 四种周期类型的合法 {@code period_key} 都必须建得出来
     *
     * <p>这一条是<b>回归守卫</b>，守的是 2026-11-05 实测到的一个缺陷：round-trip 的第一版写成
     * {@code LocalDate.parse(periodKey, periodType.getFormatter())}，而 {@code yyyy-MM} 与
     * {@code yyyy} 压根凑不出一个 {@code LocalDate}（缺日 / 缺月与日），那一句对这两种类型
     * 一律抛 {@code DateTimeParseException} —— 于是<b>按月、按年的配额行一行都建不出来</b>，
     * 报错还是「周期(2026-11)与周期类型(按月)不匹配，应形如 2026-11」这种自己打自己脸的话。
     * 编译、类型检查、lint 全绿，只有真发一次请求才看得见；而按月正是七个维度里六个的默认周期，
     * 等于这个入口一上线就是坏的。
     *
     * <p>⚠️ 另一种「看着更对称」的写法 {@code formatter.format(formatter.parse(key))} 同样不行：
     * 解析出来的 {@code Parsed} 经 SMART 归约后不再支持 {@code yyyy} / {@code MM} 要的那两个字段，
     * 实测抛 {@code UnsupportedTemporalTypeException}，症状一模一样。
     */
    @Test
    @DisplayName("🔴 四种周期类型的合法 period_key 都要能建——yyyy-MM / yyyy 解析不出 LocalDate")
    void createAcceptsEveryPeriodTypeShape() {
        Map<QuotaPeriodTypeEnum, String> cases = new LinkedHashMap<>();
        cases.put(QuotaPeriodTypeEnum.DAY, "2026-11-05");
        cases.put(QuotaPeriodTypeEnum.MONTH, "2026-11");
        cases.put(QuotaPeriodTypeEnum.YEAR, "2026");
        cases.put(QuotaPeriodTypeEnum.TOTAL, QuotaPeriodTypeEnum.TOTAL_KEY);

        for (Map.Entry<QuotaPeriodTypeEnum, String> entry : cases.entrySet()) {
            resourceQuotaService.createQuota(saveVO("STORAGE_GB", entry.getKey().getPeriodType(),
                    entry.getValue(), new BigDecimal("100")));

            ArgumentCaptor<ResourceQuotaDO> captor = ArgumentCaptor.forClass(ResourceQuotaDO.class);
            verify(resourceQuotaMapper).insert(captor.capture());
            ResourceQuotaDO written = captor.getValue();
            assertEquals(entry.getValue(), written.getPeriodKey(), entry.getKey().getPeriodType());
            assertEquals(entry.getKey().getPeriodType(), written.getPeriodType());
            // ⚠️ 这里刻意不断言 tenantId：它由租户插件在 INSERT 那一刻填进 SQL，
            //    Service 自己不 set。mapper 是 mock 的 ⇒ 那一列在内存里恒为 null，
            //    断言 null 只是在断言测试环境，断言 TENANT_ID 则恒红。
            //    「按当前租户查重」那半边由 createRejectsUnknownValuesAndDuplicates 里
            //    那条 selectByUniqueKey(TENANT_ID, …) 的桩覆盖。
            // 🔴 单位没传就抄枚举的，不在测试里另写一份「GB」：枚举改了单位这条测试要跟着动
            assertEquals(ResourceTypeEnum.STORAGE_GB.getUnit(), written.getUnit());
            // 🔴 用量与告警状态一律从 0 / null 起算。VO 里刻意没有这两个字段，
            //    所以这里断言的其实是「就算哪天有人把它们加回 VO，写入侧也不许认」
            assertEquals(BigDecimal.ZERO, written.getQuotaUsed());
            assertNull(written.getNotifiedAt());
            reset(resourceQuotaMapper);
        }
    }

    @Test
    @DisplayName("🔴 非规范形状的 period_key 一律拒——它写得进库，却永远读不出来")
    void createRejectsNonCanonicalPeriodKey() {
        String[][] cases = {
                {"DAY", "2026-11-5"},     // 少一位零填充
                {"DAY", "2026-02-30"},    // 2 月没有 30 号
                {"DAY", "2026-13-01"},    // 没有 13 月
                {"MONTH", "2026-1"},      // 少一位零填充
                {"MONTH", "2026-13"},     // 没有 13 月
                {"MONTH", "2026-11-05"},  // 与周期类型不配对
                {"YEAR", "26"},           // 少两位
                {"YEAR", "2026-11"},      // 与周期类型不配对
                {"TOTAL", "ALL"},         // TOTAL 的 key 恒为 TOTAL
        };
        for (String[] item : cases) {
            assertEquals(METERING_QUOTA_PERIOD_KEY_INVALID.getCode(),
                    codeOf(() -> resourceQuotaService.createQuota(
                            saveVO("STORAGE_GB", item[0], item[1], BigDecimal.TEN))),
                    item[0] + " / " + item[1]);
        }
        // 校验发生在任何一次读库之前：一个非法的 key 不该换来一次查询
        verifyNoInteractions(resourceQuotaMapper);
    }

    @Test
    @DisplayName("🔴 认不出的资源类型 / 周期类型 / 超额动作一律拒，重复行也拒")
    void createRejectsUnknownValuesAndDuplicates() {
        assertEquals(METERING_QUOTA_TYPE_INVALID.getCode(), codeOf(() ->
                resourceQuotaService.createQuota(saveVO("NOPE", "TOTAL", "TOTAL", BigDecimal.TEN))));
        assertEquals(METERING_QUOTA_PERIOD_TYPE_INVALID.getCode(), codeOf(() ->
                resourceQuotaService.createQuota(saveVO("STORAGE_GB", "WEEK", "2026-W45", BigDecimal.TEN))));

        ResourceQuotaSaveReqVO badAction = saveVO("STORAGE_GB", "TOTAL", "TOTAL", BigDecimal.TEN);
        badAction.setActionOnExceed("KILL");
        assertEquals(METERING_QUOTA_ACTION_INVALID.getCode(),
                codeOf(() -> resourceQuotaService.createQuota(badAction)));

        when(resourceQuotaMapper.selectByUniqueKey(TENANT_ID, "STORAGE_GB", "TOTAL", "TOTAL"))
                .thenReturn(quotaRow("STORAGE_GB", BigDecimal.TEN, BigDecimal.ZERO,
                        QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE));
        assertEquals(METERING_QUOTA_DUPLICATE.getCode(), codeOf(() -> resourceQuotaService
                .createQuota(saveVO("STORAGE_GB", "TOTAL", "TOTAL", BigDecimal.TEN))));
        verify(resourceQuotaMapper, never()).insert(any(ResourceQuotaDO.class));
    }

    /**
     * 🔴 历史账期只读，而<b>当期行必须可改</b> —— 两半都得断言
     *
     * <p>只断言前一半的测试是危险的：把当期也一起锁掉，代码会更「安全」，测试照样绿，
     * 而后果是运维永远补不上这个月的单价（当期行往往在配价之前就被第一次上传开出来了、
     * 价是 NULL，而 {@code MeteringPriceResolver#capture} 读的正是当期行）。
     */
    @Test
    @DisplayName("🔴 历史账期的行只读，当期行必须可改——capture 读的正是当期行")
    void pastPeriodIsReadOnlyButCurrentPeriodIsNot() {
        ResourceQuotaDO row = quotaRow("STORAGE_GB", new BigDecimal("100"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        when(resourceQuotaMapper.selectById(QUOTA_ID)).thenReturn(row);
        when(resourceQuotaMapper.updateConfigById(any())).thenReturn(1);

        // 🔴 用「上一个月」现算，不写死 2026-10：写死的话这条测试会随时间从「历史」漂成「未来」
        String past = QuotaPeriodTypeEnum.MONTH.periodKey(LocalDate.now().minusMonths(1));
        row.setPeriodKey(past);
        ResourceQuotaSaveReqVO vo = saveVO("STORAGE_GB", "MONTH", past, new BigDecimal("100"));
        vo.setId(QUOTA_ID);
        assertEquals(METERING_QUOTA_HISTORY_READONLY.getCode(),
                codeOf(() -> resourceQuotaService.updateQuota(vo)));
        verify(resourceQuotaMapper, never()).updateConfigById(any());

        String current = QuotaPeriodTypeEnum.MONTH.periodKey(LocalDate.now());
        row.setPeriodKey(current);
        vo.setPeriodKey(current);
        vo.setPricePerUnit(new BigDecimal("0.500000"));
        resourceQuotaService.updateQuota(vo);

        ArgumentCaptor<ResourceQuotaDO> captor = ArgumentCaptor.forClass(ResourceQuotaDO.class);
        verify(resourceQuotaMapper).updateConfigById(captor.capture());
        assertEquals(new BigDecimal("0.500000"), captor.getValue().getPricePerUnit());
    }

    @Test
    @DisplayName("🔴 唯一键那三列改不动，改一个不存在的 id 也拒")
    void updateRefusesToMoveTheUniqueKey() {
        ResourceQuotaDO row = quotaRow("STORAGE_GB", new BigDecimal("100"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        row.setPeriodKey(QuotaPeriodTypeEnum.MONTH.periodKey(LocalDate.now()));
        when(resourceQuotaMapper.selectById(QUOTA_ID)).thenReturn(row);

        ResourceQuotaSaveReqVO otherType = saveVO("TRAFFIC_IN_GB", "MONTH", row.getPeriodKey(),
                new BigDecimal("100"));
        otherType.setId(QUOTA_ID);
        assertEquals(METERING_QUOTA_KEY_IMMUTABLE.getCode(),
                codeOf(() -> resourceQuotaService.updateQuota(otherType)));

        ResourceQuotaSaveReqVO otherPeriodType = saveVO("STORAGE_GB", "YEAR", "2026",
                new BigDecimal("100"));
        otherPeriodType.setId(QUOTA_ID);
        assertEquals(METERING_QUOTA_KEY_IMMUTABLE.getCode(),
                codeOf(() -> resourceQuotaService.updateQuota(otherPeriodType)));

        when(resourceQuotaMapper.selectById(404L)).thenReturn(null);
        ResourceQuotaSaveReqVO missing = saveVO("STORAGE_GB", "MONTH", row.getPeriodKey(),
                new BigDecimal("100"));
        missing.setId(404L);
        assertEquals(METERING_QUOTA_NOT_EXISTS.getCode(),
                codeOf(() -> resourceQuotaService.updateQuota(missing)));

        verify(resourceQuotaMapper, never()).updateConfigById(any());
    }

    /**
     * 🔴 单价必须能改回 {@code NULL}
     *
     * <p>{@code NULL} = 未定价（账单金额留空），{@code 0} = 明确免费（账单 ¥0.00）。
     * 而 {@code updateById} 的 NOT_NULL 策略<b>写不进 NULL</b>：改回未定价这个操作会静默失败，
     * 界面上显示「保存成功」，库里还是旧价。这正是必须手写
     * {@code updateConfigById} 的两个理由之一（另一个是它会把 {@code quota_used} 一起 SET 回去，
     * 盖掉这中间累加的量）。
     */
    @Test
    @DisplayName("🔴 单价能改回 NULL，且走的不是 updateById")
    void updateCanSetPriceBackToNull() {
        ResourceQuotaDO row = quotaRow("STORAGE_GB", new BigDecimal("100"), new BigDecimal("7.5000"),
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        row.setPeriodKey(QuotaPeriodTypeEnum.MONTH.periodKey(LocalDate.now()));
        row.setPricePerUnit(new BigDecimal("0.500000"));
        when(resourceQuotaMapper.selectById(QUOTA_ID)).thenReturn(row);
        when(resourceQuotaMapper.updateConfigById(any())).thenReturn(1);

        ResourceQuotaSaveReqVO vo = saveVO("STORAGE_GB", "MONTH", row.getPeriodKey(),
                new BigDecimal("100"));
        vo.setId(QUOTA_ID);
        vo.setPricePerUnit(null);
        resourceQuotaService.updateQuota(vo);

        ArgumentCaptor<ResourceQuotaDO> captor = ArgumentCaptor.forClass(ResourceQuotaDO.class);
        verify(resourceQuotaMapper).updateConfigById(captor.capture());
        assertNull(captor.getValue().getPricePerUnit());
        // 🔴 这一句才是守卫的本体：哪天有人把它「简化」回 updateById，
        //    上面那个 assertNull 会因为 NOT_NULL 策略压根不写这一列而变成假绿。
        //    ⚠️ 必须写 any(ResourceQuotaDO.class)：BaseMapper 上 updateById 有
        //    (T) 与 (Collection<T>) 两个重载，裸 any() 编译期就无法确定选哪个
        verify(resourceQuotaMapper, never()).updateById(any(ResourceQuotaDO.class));
    }

    @Test
    @DisplayName("🔴 updateConfigById 影响 0 行时必须报错——那是「行被并发删掉」，不是「改成功了」")
    void updateFailsWhenNoRowWasAffected() {
        ResourceQuotaDO row = quotaRow("STORAGE_GB", new BigDecimal("100"), BigDecimal.ZERO,
                QuotaExceedActionEnum.WARN, ResourceQuotaDO.STATUS_ENABLE);
        row.setPeriodKey(QuotaPeriodTypeEnum.MONTH.periodKey(LocalDate.now()));
        when(resourceQuotaMapper.selectById(QUOTA_ID)).thenReturn(row);
        when(resourceQuotaMapper.updateConfigById(any())).thenReturn(0);

        ResourceQuotaSaveReqVO vo = saveVO("STORAGE_GB", "MONTH", row.getPeriodKey(),
                new BigDecimal("100"));
        vo.setId(QUOTA_ID);
        assertEquals(METERING_QUOTA_NOT_EXISTS.getCode(),
                codeOf(() -> resourceQuotaService.updateQuota(vo)));
    }

    // ==================== 辅助 ====================

    private void stubCurrentPeriod(ResourceQuotaDO row) {
        when(resourceQuotaMapper.selectByUniqueKey(eq(TENANT_ID), eq(row.getResourceType()),
                any(), any())).thenReturn(row);
    }

    /**
     * 造一个<b>只填必填四列</b>的新建 / 修改请求
     *
     * <p>🔴 {@code unit} / {@code warnRatio} / {@code actionOnExceed} / {@code status} 一律留 null，
     * 这是刻意的：它们留空时 {@code applyConfig} 要分别兜到「枚举的单位」「0.800」「WARN」「开启」。
     * 在这里替它们填上默认值，那四条兜底就再也没人测了，而兜底写错的表现是静默的 ——
     * 例如 {@code warnRatio} 兜成 null，{@code warnReached()} 就成了永不告警。
     */
    private static ResourceQuotaSaveReqVO saveVO(String resourceType, String periodType,
                                                 String periodKey, BigDecimal limit) {
        ResourceQuotaSaveReqVO reqVO = new ResourceQuotaSaveReqVO();
        reqVO.setResourceType(resourceType);
        reqVO.setPeriodType(periodType);
        reqVO.setPeriodKey(periodKey);
        reqVO.setQuotaLimit(limit);
        return reqVO;
    }

    /**
     * 断言抛的是 {@code ServiceException} 并取出错误码
     *
     * <p>⚠️ 不用 {@code assertServiceException}：它比对的是「错误码 + 格式化后的消息」，
     * 而这一批用例要钉的是<b>九个不同的错误码分别在哪条路径上抛</b>，把消息一起比会让
     * 「改一个占位符文案」变成九处测试失败，噪音盖住信号。
     */
    private static Integer codeOf(Executable executable) {
        return assertThrows(ServiceException.class, executable).getCode();
    }

    /**
     * 造一行「累加之后」的样子
     *
     * <p>🔴 只改 {@code quota_used}，其余全部照抄 before：{@code quota_limit} / {@code unit} /
     * {@code warn_ratio} 都是开期快照，累加不会改它们。写测试时若顺手给 after 一个不同的上限，
     * 就会把「上限从哪来」这件事测糊——{@code syncStockUsage} 读的是 after 的上限，
     * {@code checkAndConsume} 读的是 before 的，两者必须一致才有意义。
     */
    private void stubReload(ResourceQuotaDO before, BigDecimal usedAfter) {
        ResourceQuotaDO after = quotaRow(before.getResourceType(), before.getQuotaLimit(), usedAfter,
                QuotaExceedActionEnum.of(before.getActionOnExceed()), before.getStatus());
        after.setUnit(before.getUnit());
        after.setWarnRatio(before.getWarnRatio());
        after.setNotifiedAt(before.getNotifiedAt());
        when(resourceQuotaMapper.selectById(QUOTA_ID)).thenReturn(after);
    }

    /**
     * 本测试里对存量配额行的<b>每一次</b>绝对值写入，按发生顺序
     *
     * <p>🔴 返回全部而不是「最后一次」：存量同步最容易退化的形态是
     * 「读旧值 → 算增量 → {@code += }」，那时最后一次写入的数值看着仍然合理，
     * 只有把两次的值摆在一起才看得出它写的是差值。
     */
    private List<BigDecimal> allStockValues() {
        ArgumentCaptor<BigDecimal> captor = ArgumentCaptor.forClass(BigDecimal.class);
        verify(resourceQuotaMapper, atLeastOnce()).setStockUsageById(eq(QUOTA_ID), captor.capture());
        return captor.getAllValues();
    }

    private static ResourceQuotaDO quotaRow(String resourceType, BigDecimal limit, BigDecimal used,
                                            QuotaExceedActionEnum action, Integer status) {
        ResourceQuotaDO quota = new ResourceQuotaDO();
        quota.setId(QUOTA_ID);
        quota.setTenantId(TENANT_ID);
        quota.setResourceType(resourceType);
        quota.setPeriodType("MONTH");
        quota.setPeriodKey(OCTOBER);
        // 🔴 单位从枚举取，不在测试里另写一份：DDL 的 unit 列是开期时抄枚举的，
        //    测试自己写死「GB」的话，枚举改了单位这条测试照样绿
        quota.setUnit(ResourceTypeEnum.of(resourceType).getUnit());
        quota.setQuotaLimit(limit);
        quota.setQuotaUsed(used);
        quota.setWarnRatio(new BigDecimal("0.800"));
        quota.setActionOnExceed(action.getAction());
        quota.setStatus(status);
        return quota;
    }

}
