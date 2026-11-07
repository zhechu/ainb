package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.MeteringPriceSnapshot;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link MeteringPriceResolver} —— 单价快照的唯一取值点（§11.14.1 纪律 ②）
 *
 * <h3>🔴 这一类钉的是「四种返回 null」与「一种必须返回快照」</h3>
 * 五条分支里最容易写错的是<b>顺序</b>，而不是判断本身：
 * 「没有租户上下文」必须在调 {@code openPeriod} <b>之前</b>判，因为后者内部用的是
 * {@code getRequiredTenantId()}，没有上下文时直接抛。而过堆下载那条路由是
 * {@code @TenantIgnore} + {@code @PermitAll}，真的可能没有租户上下文 ——
 * 在那儿抛出去的后果是一次匿名下载 500，而这与计量毫无关系。
 * {@link #withoutTenantContextItReturnsNullInsteadOfThrowing} 就是钉这个顺序的：
 * 把两句调换一下，这条用例会以「抛异常」而不是「断言失败」的形式变红。
 *
 * <h3>🔴 「单价为 0」那一条是反向的：它<b>必须</b>返回快照</h3>
 * 「有人明确决定不收这一项的钱」与「没人定过价」在账单上必须长得不一样 ——
 * 前者金额是 ¥0.00，后者金额留空并标「未定价」。混成一个的表现是：
 * 一个从来没配过配额的租户，账单上每一行都写着 ¥0.00，看起来像免费，
 * 而这两句话在商务上天差地别（{@code MeteringPriceSnapshot} 类注释）。
 *
 * @author 走进新时代
 */
@DisplayName("MeteringPriceResolver：单价快照的五条分支与「单价 0 也要出快照」")
public class MeteringPriceResolverTest extends BaseMockitoUnitTest {

    private static final Long TENANT_A = 901L;
    private static final LocalDateTime TIME = LocalDateTime.of(2026, 11, 2, 9, 30, 0);

    @InjectMocks
    private MeteringPriceResolver meteringPriceResolver;

    @Mock
    private ResourceQuotaService resourceQuotaService;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 造数据 ====================

    private void givenTenant() {
        TenantContextHolder.setTenantId(TENANT_A);
    }

    private ResourceQuotaDO quota(Long id, String unit, BigDecimal pricePerUnit, Integer status) {
        ResourceQuotaDO quota = new ResourceQuotaDO();
        quota.setId(id);
        quota.setResourceType(ResourceTypeEnum.STORAGE_GB.getResourceType());
        quota.setUnit(unit);
        quota.setPricePerUnit(pricePerUnit);
        quota.setStatus(status);
        return quota;
    }

    private void givenQuota(ResourceQuotaDO quota) {
        when(resourceQuotaService.openPeriod(any(), any(), any())).thenReturn(quota);
    }

    // ==================== 不查库就直接返回的两条 ====================

    @Test
    @DisplayName("🔴 resourceType 为 null（这一行压根不进账单，例如 EXPORT）→ null，且一次库都不查")
    void nullResourceTypeReturnsNullWithoutTouchingTheDatabase() {
        givenTenant();

        assertNull(meteringPriceResolver.capture(null, TIME));

        // 🔴 「不查库」是这条用例的一半：EXPORT 是高频动作，
        //    每一次导出都去 openPeriod 一趟（可能还 INSERT 一行配额）是纯浪费，
        //    而更坏的是它会给一个不计费的维度开出配额行来
        verifyNoInteractions(resourceQuotaService);
    }

    @Test
    @DisplayName("🔴 没有租户上下文 → null，而不是抛异常；且必须在 openPeriod 之前判")
    void withoutTenantContextItReturnsNullInsteadOfThrowing() {
        TenantContextHolder.clear();

        assertNull(meteringPriceResolver.capture(ResourceTypeEnum.STORAGE_GB, TIME));

        // 🔴 顺序的全部意义在这一句：openPeriod 内部用 getRequiredTenantId()，
        //    先调它的话这里就不是「返回 null」而是抛异常，
        //    而过堆下载那条匿名路由会把一次下载变成 500
        verify(resourceQuotaService, never()).openPeriod(any(), any(), any());
    }

    // ==================== 查了库但没有单价可用的三条 ====================

    @Test
    @DisplayName("没有配额模板行（openPeriod 返回 null）→ null，账单上标「未定价」")
    void noTemplateRowMeansNoPrice() {
        givenTenant();
        givenQuota(null);

        assertNull(meteringPriceResolver.capture(ResourceTypeEnum.STORAGE_GB, TIME));
    }

    @Test
    @DisplayName("🔴 配额被停用 → null：停用的语义是「这一整行都不作数」，含它的单价")
    void disabledQuotaIsNotBilled() {
        givenTenant();
        givenQuota(quota(77L, "GB", new BigDecimal("0.500000"), ResourceQuotaDO.STATUS_DISABLE));

        assertNull(meteringPriceResolver.capture(ResourceTypeEnum.STORAGE_GB, TIME));
    }

    @Test
    @DisplayName("配额行没有配 price_per_unit（该列可空）→ null")
    void quotaWithoutPricePerUnitMeansNoPrice() {
        givenTenant();
        givenQuota(quota(77L, "GB", null, ResourceQuotaDO.STATUS_ENABLE));

        assertNull(meteringPriceResolver.capture(ResourceTypeEnum.STORAGE_GB, TIME));
    }

    // ==================== 必须出快照的两条 ====================

    @Test
    @DisplayName("🔴 单价为 0 → 【要】返回快照：金额 ¥0.00 与「未定价」在账单上必须长得不一样")
    void zeroPriceStillProducesASnapshot() {
        givenTenant();
        givenQuota(quota(77L, "GB", BigDecimal.ZERO, ResourceQuotaDO.STATUS_ENABLE));

        MeteringPriceSnapshot snapshot = parse(meteringPriceResolver.capture(ResourceTypeEnum.STORAGE_GB, TIME));

        assertNotNull(snapshot, "单价 0 是「明确定价为免费」，不是「没定价」");
        assertEquals(0, BigDecimal.ZERO.compareTo(snapshot.pricePerUnit()));
        assertEquals(ResourceTypeEnum.STORAGE_GB.getResourceType(), snapshot.resourceType());
    }

    @Test
    @DisplayName("四个值全部进快照，且 unit 为空时回落到枚举上的单位")
    void snapshotCarriesAllFourValuesAndFallsBackOnUnit() {
        givenTenant();
        givenQuota(quota(77L, "  ", new BigDecimal("0.500000"), ResourceQuotaDO.STATUS_ENABLE));

        MeteringPriceSnapshot snapshot = parse(meteringPriceResolver.capture(ResourceTypeEnum.STORAGE_GB, TIME));

        assertEquals(ResourceTypeEnum.STORAGE_GB.getResourceType(), snapshot.resourceType());
        // 🔴 unit 也是快照：配额行的 unit 可以被改，改了不能让历史账单的单位跟着变
        assertEquals(ResourceTypeEnum.STORAGE_GB.getUnit(), snapshot.unit());
        assertEquals(new BigDecimal("0.500000"), snapshot.pricePerUnit());
        // quotaId 不是凑数的：客户对账的下一句是「那这一行配额又是怎么来的」
        assertEquals(77L, snapshot.quotaId());
    }

    @Test
    @DisplayName("🔴 周期类型取自维度自己，不由调用方传——存储量按 MONTH、文件数按 TOTAL")
    void periodTypeComesFromTheDimensionNotTheCaller() {
        givenTenant();
        givenQuota(quota(77L, "个", new BigDecimal("0.010000"), ResourceQuotaDO.STATUS_ENABLE));

        meteringPriceResolver.capture(ResourceTypeEnum.FILE_COUNT, TIME);

        verify(resourceQuotaService).openPeriod(ResourceTypeEnum.FILE_COUNT,
                QuotaPeriodTypeEnum.TOTAL, TIME);
    }

    private static MeteringPriceSnapshot parse(String json) {
        assertNotNull(json, "这一支不该返回 null");
        MeteringPriceSnapshot snapshot = MeteringPriceSnapshot.parse(json);
        assertNotNull(snapshot);
        return snapshot;
    }

}
