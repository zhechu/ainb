package cn.enlev.ainb.module.infra.enums.metering;

import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计量枚举与 {@link ResourceQuotaDO} 的口径测试
 *
 * <h3>为什么这些「一眼就能看出来」的取值也要写测试</h3>
 * 因为它们的错法全都是<b>静默</b>的。枚举取值改一个字、取整方向反一下、
 * 兜底值从 WARN 变成 BLOCK，编译期不报错、接口返回 200、页面照常刷新，
 * 唯一的后果是几个月后客户拿对账单来问「你凭什么按这个数算」。
 * 方案 §11.14.1 判据 6 要求的就是「口径能被机器验证」，不是「口径写在注释里」。
 *
 * @author 走进新时代
 */
public class MeteringEnumTest {

    private static final long ONE_GB = 1024L * 1024L * 1024L;

    // ==================== toQuotaUnits：闸的口径，向上取整 ====================

    @Test
    @DisplayName("🔴 以 GB 计的维度向上取整——向下取整的话成千上万次小上传一分钱配额都不占，闸形同虚设")
    void toQuotaUnitsRoundsCeilingForByteDenominated() {
        // 1 KB 向下取整是 0.0000 GB。单次看着无害，但它是静默的：
        // 一百万个 1 KB 的文件占掉 1 GB 配额却记成 0，而「闸没触发」不会报错
        assertEquals(new BigDecimal("0.0001"), ResourceTypeEnum.STORAGE_GB.toQuotaUnits(1024L));
        assertEquals(new BigDecimal("0.0001"), ResourceTypeEnum.TRAFFIC_OUT_GB.toQuotaUnits(1L));

        assertEquals(new BigDecimal("1.0000"), ResourceTypeEnum.STORAGE_GB.toQuotaUnits(ONE_GB));
        // 多一个字节就跨一格：这正是「闸比真实用量略早触发」的代价，
        // 而它换来的是「宁可早告警，不可不告警」
        assertEquals(new BigDecimal("1.0001"), ResourceTypeEnum.STORAGE_GB.toQuotaUnits(ONE_GB + 1));
    }

    @Test
    @DisplayName("🔴 按次/按页/按 token 的维度不换单位，原样落 4 位小数")
    void toQuotaUnitsKeepsCountDenominatedAsIs() {
        assertEquals(new BigDecimal("3.0000"), ResourceTypeEnum.CONVERT_COUNT.toQuotaUnits(3L));
        assertEquals(new BigDecimal("120.0000"), ResourceTypeEnum.OCR_COUNT.toQuotaUnits(120L));
        assertEquals(new BigDecimal("4096.0000"), ResourceTypeEnum.TOKEN.toQuotaUnits(4096L));
        assertEquals(new BigDecimal("7.0000"), ResourceTypeEnum.FILE_COUNT.toQuotaUnits(7L));
    }

    @Test
    @DisplayName("零与负数一律记 0——负数会让 quota_used 倒退，于是超额的部分永久免费")
    void toQuotaUnitsClampsNonPositiveToZero() {
        assertEquals(BigDecimal.ZERO, ResourceTypeEnum.STORAGE_GB.toQuotaUnits(0L));
        assertEquals(BigDecimal.ZERO, ResourceTypeEnum.STORAGE_GB.toQuotaUnits(-1L));
        assertEquals(BigDecimal.ZERO, ResourceTypeEnum.TOKEN.toQuotaUnits(-9999L));
    }

    // ==================== 存量 / 流量：两种互斥的写法 ====================

    @Test
    @DisplayName("🔴 只有存储量与文件数是存量维度——这两个写绝对值，其余五个累加")
    void stockFlagMarksExactlyTheTwoSampledDimensions() {
        assertTrue(ResourceTypeEnum.STORAGE_GB.isStock());
        assertTrue(ResourceTypeEnum.FILE_COUNT.isStock());
        assertFalse(ResourceTypeEnum.TRAFFIC_OUT_GB.isStock());
        assertFalse(ResourceTypeEnum.TRAFFIC_IN_GB.isStock());
        assertFalse(ResourceTypeEnum.CONVERT_COUNT.isStock());
        assertFalse(ResourceTypeEnum.OCR_COUNT.isStock());
        assertFalse(ResourceTypeEnum.TOKEN.isStock());
    }

    @Test
    @DisplayName("🔴 文件数按 TOTAL 开期，不按 MONTH——按月重置等于每月给一次灌满 30 年档案的机会")
    void fileCountQuotaNeverResetsMonthly() {
        assertSame(QuotaPeriodTypeEnum.TOTAL, ResourceTypeEnum.FILE_COUNT.getDefaultPeriodType());
        assertSame(QuotaPeriodTypeEnum.MONTH, ResourceTypeEnum.STORAGE_GB.getDefaultPeriodType());
        // 其余五个都是月账期：流量、转换、OCR、token 的商业口径都是「这个月用了多少」
        assertSame(QuotaPeriodTypeEnum.MONTH, ResourceTypeEnum.TRAFFIC_OUT_GB.getDefaultPeriodType());
        assertSame(QuotaPeriodTypeEnum.MONTH, ResourceTypeEnum.TRAFFIC_IN_GB.getDefaultPeriodType());
        assertSame(QuotaPeriodTypeEnum.MONTH, ResourceTypeEnum.CONVERT_COUNT.getDefaultPeriodType());
        assertSame(QuotaPeriodTypeEnum.MONTH, ResourceTypeEnum.OCR_COUNT.getDefaultPeriodType());
        assertSame(QuotaPeriodTypeEnum.MONTH, ResourceTypeEnum.TOKEN.getDefaultPeriodType());
    }

    @Test
    @DisplayName("🔴 以字节为单位的维度恰好是三个——多一个就会有人拿「次」去当字节换算")
    void byteDenominatedCoversExactlyTheThreeGbDimensions() {
        assertTrue(ResourceTypeEnum.STORAGE_GB.isByteDenominated());
        assertTrue(ResourceTypeEnum.TRAFFIC_OUT_GB.isByteDenominated());
        assertTrue(ResourceTypeEnum.TRAFFIC_IN_GB.isByteDenominated());
        assertFalse(ResourceTypeEnum.CONVERT_COUNT.isByteDenominated());
        assertFalse(ResourceTypeEnum.OCR_COUNT.isByteDenominated());
        assertFalse(ResourceTypeEnum.TOKEN.isByteDenominated());
        assertFalse(ResourceTypeEnum.FILE_COUNT.isByteDenominated());
    }

    // ==================== period_key：补跑必须落进那一天的账期 ====================

    @Test
    @DisplayName("🔴 periodKey 按「传入的那一天」算，不按「跑的那一刻」算")
    void periodKeyFollowsTheGivenDay() {
        // 10 月 1 号凌晨补跑 9 月 30 号的采样：月份必须是 2026-09。
        // 按 now() 算的话，9 月 30 号一整天的存储量会记到 10 月账期上——
        // 9 月少一天（sampled_days 自检能看出来），10 月多一天（自检看不出来，因为它是「多」不是「少」）
        LocalDate lastDayOfSeptember = LocalDate.of(2026, 9, 30);
        assertEquals("2026-09", QuotaPeriodTypeEnum.MONTH.periodKey(lastDayOfSeptember));
        assertEquals("2026-09-30", QuotaPeriodTypeEnum.DAY.periodKey(lastDayOfSeptember));
        assertEquals("2026", QuotaPeriodTypeEnum.YEAR.periodKey(lastDayOfSeptember));
        assertEquals(QuotaPeriodTypeEnum.TOTAL_KEY, QuotaPeriodTypeEnum.TOTAL.periodKey(lastDayOfSeptember));

        LocalDateTime firstMinuteOfOctober = LocalDateTime.of(2026, 10, 1, 0, 1);
        assertEquals("2026-10", QuotaPeriodTypeEnum.MONTH.periodKey(firstMinuteOfOctober));
        assertEquals(QuotaPeriodTypeEnum.TOTAL_KEY, QuotaPeriodTypeEnum.TOTAL.periodKey(firstMinuteOfOctober));
    }

    // ==================== of()：三种兜底策略，各自有理由 ====================

    @Test
    @DisplayName("🔴 direction / meterKind 认不出来返回 null，不兜底——兜底等于把一笔该计费的流量悄悄挪出所有口径")
    void directionAndMeterKindNeverFallBack() {
        assertNull(FileUsageDirectionEnum.of(null));
        assertNull(FileUsageDirectionEnum.of(""));
        assertNull(FileUsageDirectionEnum.of("out"));
        assertNull(FileUsageDirectionEnum.of("DOWN"));

        assertNull(FileUsageMeterKindEnum.of(null));
        assertNull(FileUsageMeterKindEnum.of("ACTUAL"));
        // 一行实测准确的 RELAY 若被兜成 INTENT，对账 Job 会用一份更粗的对象存储日志去覆盖它
        assertNull(FileUsageMeterKindEnum.of("relay"));

        assertSame(FileUsageDirectionEnum.NA, FileUsageDirectionEnum.of("NA"));
        assertSame(FileUsageMeterKindEnum.RECONCILED, FileUsageMeterKindEnum.of("RECONCILED"));
    }

    @Test
    @DisplayName("🔴 action 认不出来返回 null——一个没人定价的动作悄悄落库，表现是账单上少一块且不报错")
    void unknownActionIsNotAccepted() {
        assertNull(FileUsageActionEnum.of(null));
        assertNull(FileUsageActionEnum.of("DOWNLOAD_OUT"));
        assertNull(FileUsageActionEnum.of("download"));
        assertSame(FileUsageActionEnum.PREVIEW, FileUsageActionEnum.of("PREVIEW"));
    }

    @Test
    @DisplayName("超额动作认不出来兜到 WARN 而不是 BLOCK——因为一个脏配置值而停服，比多放一点用量严重得多")
    void unknownExceedActionDegradesToWarnNeverBlock() {
        assertSame(QuotaExceedActionEnum.WARN, QuotaExceedActionEnum.of(null));
        assertSame(QuotaExceedActionEnum.WARN, QuotaExceedActionEnum.of(""));
        assertSame(QuotaExceedActionEnum.WARN, QuotaExceedActionEnum.of("STOP"));
        assertSame(QuotaExceedActionEnum.BLOCK, QuotaExceedActionEnum.of("BLOCK"));
        assertSame(QuotaExceedActionEnum.THROTTLE, QuotaExceedActionEnum.of("THROTTLE"));
    }

    @Test
    @DisplayName("客户端类型认不出来兜到 WEB——它是计量维度不是安全边界，不该让一次业务操作失败")
    void unknownClientTypeFallsBackToWeb() {
        assertSame(FileUsageClientTypeEnum.WEB, FileUsageClientTypeEnum.of(null));
        assertSame(FileUsageClientTypeEnum.WEB, FileUsageClientTypeEnum.of("miniprogram"));
        assertSame(FileUsageClientTypeEnum.DESKTOP, FileUsageClientTypeEnum.of("desktop"));
        // 取值与 DDL 注释一致（web / app / desktop / open_api），小写
        assertEquals("open_api", FileUsageClientTypeEnum.OPEN_API.getClientType());
    }

    // ==================== 动作 → 默认方向 ====================

    @Test
    @DisplayName("🔴 每个动作都有默认方向，DDL 的 DEFAULT 'NA' 不许有机会生效")
    void everyActionCarriesADefaultDirection() {
        // DDL 上 direction 是 NOT NULL DEFAULT 'NA'，漏填不会报错。
        // 而一行 direction='NA' 的 DOWNLOAD 既不算上行也不算下行，账单上凭空少一块
        assertSame(FileUsageDirectionEnum.IN, FileUsageActionEnum.UPLOAD.getDefaultDirection());
        assertSame(FileUsageDirectionEnum.OUT, FileUsageActionEnum.DOWNLOAD.getDefaultDirection());
        assertSame(FileUsageDirectionEnum.OUT, FileUsageActionEnum.PREVIEW.getDefaultDirection());
        // 导出物真的离开了平台，所以是 OUT 而不是 NA
        assertSame(FileUsageDirectionEnum.OUT, FileUsageActionEnum.EXPORT.getDefaultDirection());
        // 转换产物留在对象存储里，它的字节已由 EXPORT 计过，再算一次就是重复计费
        assertSame(FileUsageDirectionEnum.NA, FileUsageActionEnum.CONVERT.getDefaultDirection());
        assertSame(FileUsageDirectionEnum.NA, FileUsageActionEnum.OCR.getDefaultDirection());

        for (FileUsageActionEnum action : FileUsageActionEnum.values()) {
            assertTrue(action.getDefaultDirection() != null,
                    action.getAction() + " 没有默认方向，漏填时会被 DDL 静默兜成 NA");
        }
    }

    // ==================== ResourceQuotaDO 的水位判定 ====================

    @Test
    @DisplayName("🔴 quota_limit = 0 时不告警也不超额——0 表示「没配额度」，不是「额度是零、用一点就超」")
    void zeroLimitMeansUnconfiguredNotExhausted() {
        ResourceQuotaDO quota = quota(BigDecimal.ZERO, new BigDecimal("5.0000"), null);
        assertFalse(quota.warnReached(), "0 * 0.8 = 0，任何非零用量都会触发告警 —— 告警刷屏的直接后果是运维把告警关掉");
        assertFalse(quota.exceeded());
        // 上限为 null 同理
        assertFalse(quota(null, new BigDecimal("5.0000"), null).warnReached());
        assertFalse(quota(null, new BigDecimal("5.0000"), null).exceeded());
        // 负上限是脏数据，同样按「没配」处理，不能变成「永远超额」
        assertFalse(quota(new BigDecimal("-1"), new BigDecimal("5.0000"), null).exceeded());
    }

    @Test
    @DisplayName("🔴 告警线用 >=、超额线用 >——正好用满不算违约")
    void warnLineIsInclusiveAndLimitLineIsExclusive() {
        // warn_ratio 缺省 0.8，上限 10 → 告警线 8
        assertTrue(quota(BigDecimal.TEN, new BigDecimal("8.0000"), null).warnReached());
        assertFalse(quota(BigDecimal.TEN, new BigDecimal("7.9999"), null).warnReached());
        // 正好用满：告警早就过了，但没超额
        assertTrue(quota(BigDecimal.TEN, BigDecimal.TEN, null).warnReached());
        assertFalse(quota(BigDecimal.TEN, BigDecimal.TEN, null).exceeded());
        assertTrue(quota(BigDecimal.TEN, new BigDecimal("10.0001"), null).exceeded());
    }

    @Test
    @DisplayName("warn_ratio 为 null 时按 0.8 兜底，与 DDL 的默认值一致；显式配 1.0 则只在用满时告警")
    void warnRatioFallsBackToDdlDefault() {
        assertFalse(quota(BigDecimal.TEN, new BigDecimal("7.9000"), null).warnReached());
        assertTrue(quota(BigDecimal.TEN, new BigDecimal("8.0000"), null).warnReached());
        assertTrue(quota(BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("1.000")).warnReached());
        assertFalse(quota(BigDecimal.TEN, new BigDecimal("9.9999"), new BigDecimal("1.000")).warnReached());
    }

    @Test
    @DisplayName("quota_used 为 null 时不告警——刚开期的行用量还没写过")
    void nullUsageNeverWarns() {
        assertFalse(quota(BigDecimal.TEN, null, null).warnReached());
        assertFalse(quota(BigDecimal.TEN, null, null).exceeded());
    }

    private static ResourceQuotaDO quota(BigDecimal limit, BigDecimal used, BigDecimal warnRatio) {
        ResourceQuotaDO quota = new ResourceQuotaDO();
        quota.setQuotaLimit(limit);
        quota.setQuotaUsed(used);
        quota.setWarnRatio(warnRatio);
        return quota;
    }

}
