package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.MeteringBillLineVO;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.MeteringBillPriceVO;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.MeteringBillRespVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.MeteringPriceSnapshot;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageSnapshotDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.UsageBillGroup;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageOrphanMapper;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_PERIOD_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_PERIOD_NOT_STARTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * {@link MeteringBillServiceImpl} —— 三合一账单的<b>读侧</b>装配（§1.9 第五步 / D10）
 *
 * <h3>🔴 这一类钉的是「客户不必相信我们」那一句话在数据上的兑现</h3>
 * D10 的七条判据里有五条是<b>可判定</b>的，逐条对上一个用例：
 * <ul>
 *   <li>①② 六项都可见、每项都有 {@code price_snapshot}
 *       → {@link #billAlwaysCarriesSixLinesInTheDocumentedOrder}；</li>
 *   <li>③ 金额 = Σ(用量 × 快照单价)，手工核算一致
 *       → {@link #amountIsTheSumOfEachGroupTimesItsOwnSnapshotPrice}
 *       （🔴 逐分组相乘再相加，<b>不是</b>「合计用量 × 当前单价」）；</li>
 *   <li>⑤ 出向流量两个数都要能看到，出账以对账后为准
 *       → {@link #outTrafficBillsTheReconciledBytesNotTheIntentBytes}；</li>
 *   <li>⑤ 的后半句「未对账显式标待对账」
 *       → {@link #reconciledFlagIsNotRoundedUpFromTheRatio}；</li>
 *   <li>BZ-04「M0 账单 = token ¥0 + 其他 ¥X」
 *       → {@link #tokenLineIsDeclaredButCarriesNoNumber}。</li>
 * </ul>
 *
 * <h3>🔴 另一类同样重要的用例：「算不出来」必须看得出来</h3>
 * {@code amount == null}（未定价）与 {@code amount == 0}（定价为免费）在 JSON 里差一个 null，
 * 在商务上差一整个月的收入。三条用例分别钉住：
 * {@link #unpricedLineHasNoAmountNotAZeroAmount}、
 * {@link #zeroPriceIsFreeRatherThanUnpriced}、
 * {@link #partiallyPricedLineProducesNoAmountAtAll}。
 * 最后一条尤其反直觉 —— 明明算得出其中一部分的钱，却<b>刻意</b>一分都不出：
 * 一个部分和会被当成全额付款，而差额要到月底才发现，那时既不能追收也不能不追。
 *
 * @author 走进新时代
 */
@DisplayName("MeteringBillServiceImpl：六行账单的装配、金额口径与「算不出来」的可见性")
public class MeteringBillServiceImplTest extends BaseMockitoUnitTest {

    private static final String PERIOD = "2026-11";
    private static final int DAYS_IN_NOVEMBER = 30;
    private static final Long TENANT_A = 901L;
    private static final long GB = 1024L * 1024L * 1024L;

    @InjectMocks
    private MeteringBillServiceImpl meteringBillService;

    @Mock
    private FileUsageLogMapper fileUsageLogMapper;

    @Mock
    private FileUsageOrphanMapper fileUsageOrphanMapper;

    @Mock
    private StorageSnapshotService storageSnapshotService;

    @BeforeEach
    void setUp() {
        // 🔴 必须设：fillOrphan 里那句 TenantContextHolder.getRequiredTenantId()。
        //    孤儿表的 tenant_id 可空，租户条件只能显式传（FileUsageOrphanDO 标了 @TenantIgnore，插件不补）
        TenantContextHolder.setTenantId(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 造数据 ====================

    private static String price(ResourceTypeEnum type, String pricePerUnit) {
        return MeteringPriceSnapshot.toJson(new MeteringPriceSnapshot(
                type.getResourceType(), type.getUnit(), new BigDecimal(pricePerUnit), 77L));
    }

    private static UsageBillGroup group(FileUsageMeterKindEnum meterKind, String priceSnapshot,
                                        Long rowCount, Long rowBytes, Long actualBytes, Long pageCount) {
        UsageBillGroup group = new UsageBillGroup();
        group.setMeterKind(meterKind == null ? null : meterKind.getMeterKind());
        group.setPriceSnapshot(priceSnapshot);
        group.setRowCount(rowCount);
        group.setRowBytes(rowBytes);
        group.setActualBytes(actualBytes);
        group.setPageCount(pageCount);
        return group;
    }

    private void givenOutTraffic(UsageBillGroup... groups) {
        when(fileUsageLogMapper.selectOutTrafficGroups(any(), any())).thenReturn(List.of(groups));
    }

    private void givenInTraffic(UsageBillGroup... groups) {
        when(fileUsageLogMapper.selectInTrafficGroups(any(), any())).thenReturn(List.of(groups));
    }

    private void givenConvert(UsageBillGroup... groups) {
        when(fileUsageLogMapper.selectConvertGroups(any(), any())).thenReturn(List.of(groups));
    }

    private void givenOcr(UsageBillGroup... groups) {
        when(fileUsageLogMapper.selectOcrGroups(any(), any())).thenReturn(List.of(groups));
    }

    private void givenStorage(BigDecimal totalGbMonth, Integer sampledDays, String priceSnapshot) {
        StorageSnapshotDO snapshot = new StorageSnapshotDO();
        snapshot.setSnapshotMonth(PERIOD);
        snapshot.setTotalGbMonth(totalGbMonth);
        snapshot.setSampledDays(sampledDays);
        snapshot.setLastSampledDate(LocalDate.of(2026, 11, sampledDays));
        snapshot.setTotalBytes(1073741824L);
        snapshot.setFileCount(312L);
        snapshot.setPriceSnapshot(priceSnapshot);
        when(storageSnapshotService.getSnapshot(anyString())).thenReturn(snapshot);
    }

    private MeteringBillLineVO line(MeteringBillRespVO bill, ResourceTypeEnum type) {
        return bill.getLines().stream()
                .filter(item -> type.getResourceType().equals(item.getResourceType()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("账单上少了 " + type + " 这一行"));
    }

    // ==================== D10 ①②：六项都可见 ====================

    @Test
    @DisplayName("🔴 账单恒为六行、顺序固定；本期没用量的行也在，且金额是 ¥0.00 不是 null")
    void billAlwaysCarriesSixLinesInTheDocumentedOrder() {
        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);

        // 顺序与 §1.9 第三步那张表一致（TOKEN 是那张表之外的第六项）
        assertEquals(List.of("STORAGE_GB", "TRAFFIC_OUT_GB", "TRAFFIC_IN_GB",
                "CONVERT_COUNT", "OCR_COUNT", "TOKEN"),
                bill.getLines().stream().map(MeteringBillLineVO::getResourceType).toList());
        assertEquals(PERIOD, bill.getPeriod());
        assertEquals(LocalDateTime.of(2026, 11, 1, 0, 0), bill.getPeriodFrom());
        // 🔴 左闭右开：返回的是「次月初」而不是「月末 23:59:59」，
        //    后者会漏掉那一秒里的最后 999 毫秒
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0), bill.getPeriodTo());

        // 🔴 「一个消失的行」与「一个 0 的行」是两回事：前者读起来像「这项没统计」，
        //    后者读起来像「这项统计了，是 0」。BZ-04 要求 M0 账单是「token ¥0 + 其他 ¥X」，
        //    前提就是这六行一行都不少
        MeteringBillLineVO out = line(bill, ResourceTypeEnum.TRAFFIC_OUT_GB);
        assertEquals(new BigDecimal("0.00"), out.getQuantity());
        assertEquals(new BigDecimal("0.00"), out.getAmount());
        assertEquals(Boolean.TRUE, out.getPriced());
        assertEquals(Boolean.TRUE, out.getReconciled());
        // 0/0 无意义，比例留空而不是写 1.0000
        assertNull(out.getReconciledRatio());
        assertTrue(out.getPriceSnapshots().isEmpty());
        assertTrue(out.getNote().contains("本期没有用量"));
        assertEquals("infra_file_usage_log", out.getSource());
        assertEquals("下行流量", out.getName());
        assertEquals("GB", out.getUnit());
    }

    // ==================== D10 ③：金额 = Σ(分组用量 × 该分组快照单价) ====================

    @Test
    @DisplayName("🔴 月中改过价 → 两个分组各按各的价算完再加，绝不用「合计用量 × 当前单价」")
    void amountIsTheSumOfEachGroupTimesItsOwnSnapshotPrice() {
        givenOutTraffic(
                group(FileUsageMeterKindEnum.RECONCILED, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"),
                        1L, 2 * GB, 2 * GB, null),
                group(FileUsageMeterKindEnum.RECONCILED, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.800000"),
                        1L, 1 * GB, 1 * GB, null));

        MeteringBillLineVO out = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.TRAFFIC_OUT_GB);

        // 手工核算：2 GB × 0.5 + 1 GB × 0.8 = 1.80
        assertEquals(new BigDecimal("1.80"), out.getAmount());
        assertEquals(new BigDecimal("3"), out.getQuantity());
        assertEquals(new BigDecimal("3"), out.getBilledQuantity());
        // 🔴 分组必须【原样返回】：D10 ③ 的判据是「手工核算一致」，
        //    而手工核算需要看到每一个乘数。只给一个合计，那条判据就退化成「相信我们」
        assertEquals(2, out.getPriceSnapshots().size());
        MeteringBillPriceVO first = out.getPriceSnapshots().get(0);
        assertEquals(new BigDecimal("0.500000"), first.getPricePerUnit());
        assertEquals(new BigDecimal("1.00"), first.getAmount());
        assertEquals(new BigDecimal("0.80"), out.getPriceSnapshots().get(1).getAmount());
        assertEquals(77L, first.getQuotaId(), "客户对账的下一句是「那这一行配额是怎么来的」");
        // 横跨两档价，本行给的是等效单价（1.80 ÷ 3）
        assertEquals(new BigDecimal("0.600000"), out.getPricePerUnit());
        assertEquals("元 / GB", first.getPriceUnit());
        assertEquals(FileUsageMeterKindEnum.RECONCILED.getDescription(), first.getMeterKindName());
        assertEquals(1L, first.getRowCount());
    }

    @Test
    @DisplayName("只有一个价时原样回显快照里的单价，不给反算出来的等效值")
    void singlePriceIsEchoedRatherThanRecomputed() {
        // 🔴 这两个数是【挑过的】：3 GB × 0.5 反算回来还是 0.500000，证明不了任何事。
        //    2 GB × 0.333333 = 0.666666 → 金额舍成 0.67，而 0.67 ÷ 2 = 0.335000 ≠ 0.333333。
        //    于是「拿到的是快照原值」与「拿到的是反算值」在断言上第一次分得开
        givenOutTraffic(group(FileUsageMeterKindEnum.RECONCILED,
                price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.333333"), 1L, 2 * GB, 2 * GB, null));

        MeteringBillLineVO out = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.TRAFFIC_OUT_GB);

        assertEquals(new BigDecimal("0.67"), out.getAmount());
        // 🔴 带标度的 equals：必须是快照里那个 0.333333 原值，不是 0.335000。
        //    反算值在第 3 位就开始漂，客户看到它会以为我们偷偷改过价
        assertEquals(new BigDecimal("0.333333"), out.getPricePerUnit());
    }

    // ==================== D10 ⑤：出账以对账后为准，两个数都要能看到 ====================

    @Test
    @DisplayName("🔴 下行流量的出账量取 actual_bytes（RECONCILED 组），意图量取 bytes——两个数都返回")
    void outTrafficBillsTheReconciledBytesNotTheIntentBytes() {
        givenOutTraffic(
                group(FileUsageMeterKindEnum.INTENT, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"),
                        1L, 2 * GB, null, null),
                group(FileUsageMeterKindEnum.RECONCILED, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.800000"),
                        1L, 1 * GB, GB / 2, null));

        MeteringBillLineVO out = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.TRAFFIC_OUT_GB);

        // 记到 3 GB（意图 2 + 已对账那行的意图 1），出账 2.5 GB（意图 2 + 回填 0.5）
        assertEquals(new BigDecimal("3"), out.getQuantity());
        assertEquals(new BigDecimal("2.5"), out.getBilledQuantity());
        // 手工核算：2 GB × 0.5 + 0.5 GB × 0.8 = 1.40
        assertEquals(new BigDecimal("1.40"), out.getAmount());
        // 🔴 已对账占比按【用量】加权：0.5 / 2.5 = 20%。
        //    按行数加权会得到 50%（两行里对上一行），而判据 5 说的是字节比例
        assertEquals(new BigDecimal("0.2000"), out.getReconciledRatio());
        assertEquals(Boolean.FALSE, out.getReconciled());
        assertTrue(out.getNote().contains("已对账 20%"), out.getNote());
        assertTrue(out.getNote().contains("暂估"), out.getNote());
    }

    @Test
    @DisplayName("🔴 [已对账] 标记用整数判等，不由四舍五入后的比例推出来——0.99996 会舍成 1.0000")
    void reconciledFlagIsNotRoundedUpFromTheRatio() {
        givenOutTraffic(
                group(FileUsageMeterKindEnum.RECONCILED, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"),
                        1L, 999_996L, 999_996L, null),
                group(FileUsageMeterKindEnum.INTENT, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"),
                        1L, 4L, null, null));

        MeteringBillLineVO out = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.TRAFFIC_OUT_GB);

        // 比例确实读作 1 —— 这正是坑本身
        assertEquals(0, BigDecimal.ONE.compareTo(out.getReconciledRatio()));
        // 🔴 但标记必须是【暂估】：还差 4 个字节没对上。
        //    这个标记是客户决定要不要按它付款的依据，舍上去等于把暂估说成确认
        assertEquals(Boolean.FALSE, out.getReconciled());
    }

    @Test
    @DisplayName("🔴 RELAY 算「已确认」：服务端自己量的数当场就是准的，不需要对账")
    void relayCountsAsSettled() {
        givenInTraffic(group(FileUsageMeterKindEnum.RELAY,
                price(ResourceTypeEnum.TRAFFIC_IN_GB, "0.100000"), 2L, 3 * GB, 3 * GB, null));

        MeteringBillLineVO in = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.TRAFFIC_IN_GB);

        assertEquals(new BigDecimal("1.0000"), in.getReconciledRatio());
        assertEquals(Boolean.TRUE, in.getReconciled());
        assertEquals(new BigDecimal("0.30"), in.getAmount());
        // 上行不分「对账前 / 对账后」，两个数恒等
        assertEquals(in.getQuantity(), in.getBilledQuantity());
        assertTrue(in.getNote().contains("占比应当是 100%"), in.getNote());
    }

    @Test
    @DisplayName("🔴 上行里出现 INTENT 行 → 占比低于 100%，且说明里直接点名「埋点写错了」")
    void intentRowOnAServerMeasuredDimensionIsCalledOut() {
        // 这正是 QlzgMaterialServiceImpl#resolveUploaded 那个 BUG 的形状：
        // 直传确认拿的是服务端 HEAD 出来的真实 size，却记成了 INTENT。
        // 那一行没有 presign_id，对账 Job 永远捞不到它，于是这一项【永久】显示暂估
        givenInTraffic(group(FileUsageMeterKindEnum.INTENT,
                price(ResourceTypeEnum.TRAFFIC_IN_GB, "0.100000"), 1L, 3 * GB, null, null));

        MeteringBillLineVO in = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.TRAFFIC_IN_GB);

        assertEquals(new BigDecimal("0.0000"), in.getReconciledRatio());
        assertEquals(Boolean.FALSE, in.getReconciled());
        assertTrue(in.getNote().contains("被记成了 INTENT"), in.getNote());
    }

    // ==================== 转换按次、OCR 按页 ====================

    @Test
    @DisplayName("🔴 转换的用量是【次】不是字节——字节数再大也不许漏进用量列")
    void convertBillsByRowCount() {
        givenConvert(group(FileUsageMeterKindEnum.RELAY,
                price(ResourceTypeEnum.CONVERT_COUNT, "0.200000"), 7L, 999_999_999L, null, null));

        MeteringBillLineVO convert = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.CONVERT_COUNT);

        assertEquals(new BigDecimal("7"), convert.getQuantity());
        assertEquals("次", convert.getUnit());
        // 手工核算：7 次 × 0.2 = 1.40。按字节算的话这一项会是 ¥0.19（0.93 GB × 0.2）—— 亏本
        assertEquals(new BigDecimal("1.40"), convert.getAmount());
        assertEquals(7L, convert.getPriceSnapshots().get(0).getRowCount());
    }

    @Test
    @DisplayName("🔴 OCR 的用量是【页】；500 这类整数不许以科学计数法出现在 JSON 里")
    void ocrBillsByPageCount() {
        givenOcr(group(FileUsageMeterKindEnum.RELAY,
                price(ResourceTypeEnum.OCR_COUNT, "0.010000"), 3L, 0L, null, 500L));

        MeteringBillLineVO ocr = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.OCR_COUNT);

        assertEquals("页", ocr.getUnit());
        assertEquals(new BigDecimal("500"), ocr.getQuantity());
        // 🔴 stripTrailingZeros 对 500 会得到 scale = -2（5E+2）。
        //    序列化出来是科学计数法的话，前端 toFixed 会得到 "NaN" 或者一串 0
        assertFalse(ocr.getQuantity().toPlainString().contains("E"));
        assertEquals("500", ocr.getQuantity().toPlainString());
        assertEquals(new BigDecimal("5.00"), ocr.getAmount());
    }

    // ==================== 🔴 「算不出来」必须看得出来 ====================

    @Test
    @DisplayName("🔴 没有单价快照 → amount 为 null、priced 为 false，且进 incompleteLines")
    void unpricedLineHasNoAmountNotAZeroAmount() {
        givenOutTraffic(group(FileUsageMeterKindEnum.RECONCILED, "", 1L, 2 * GB, 2 * GB, null));

        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);
        MeteringBillLineVO out = line(bill, ResourceTypeEnum.TRAFFIC_OUT_GB);

        assertNull(out.getAmount(), "未定价不是 ¥0：显示成 0.00 客户会以为白用了一个月");
        assertEquals(Boolean.FALSE, out.getPriced());
        assertNull(out.getPricePerUnit());
        assertEquals(new BigDecimal("2"), out.getQuantity(), "用量照列 —— 它是我们能证明的事实");
        assertEquals(1, out.getPriceSnapshots().size(), "分组照样返回，只是没有单价与金额");
        assertNull(out.getPriceSnapshots().get(0).getAmount());
        assertTrue(out.getNote().contains("没有单价快照"), out.getNote());
        assertTrue(bill.getIncompleteLines().stream().anyMatch(item -> item.contains("下行流量")),
                bill.getIncompleteLines().toString());
        assertEquals(new BigDecimal("0.00"), bill.getTotalAmount(), "未定价的行不进合计");
    }

    @Test
    @DisplayName("🔴 单价配成 0 → priced 为 true、金额为 ¥0.00：「明确免费」与「没定价」必须长得不一样")
    void zeroPriceIsFreeRatherThanUnpriced() {
        givenOutTraffic(group(FileUsageMeterKindEnum.RECONCILED,
                price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0"), 1L, 2 * GB, 2 * GB, null));

        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);
        MeteringBillLineVO out = line(bill, ResourceTypeEnum.TRAFFIC_OUT_GB);

        assertEquals(new BigDecimal("0.00"), out.getAmount());
        assertEquals(Boolean.TRUE, out.getPriced());
        assertFalse(bill.getIncompleteLines().stream().anyMatch(item -> item.contains("下行流量")));
    }

    @Test
    @DisplayName("🔴 部分未定价 ⇒ 整行不出金额，连有价那部分也不出")
    void partiallyPricedLineProducesNoAmountAtAll() {
        givenOutTraffic(
                group(FileUsageMeterKindEnum.RECONCILED, price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"),
                        1L, 2 * GB, 2 * GB, null),
                group(FileUsageMeterKindEnum.RECONCILED, "", 1L, 1 * GB, 1 * GB, null));

        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);
        MeteringBillLineVO out = line(bill, ResourceTypeEnum.TRAFFIC_OUT_GB);

        // 🔴 反直觉但必须：给出一个部分和（¥1.00），客户会把它当全额付款，
        //    而差额要到月底才发现 —— 那时既不能追收（没有依据），也不能不追（是真金白银）
        assertNull(out.getAmount());
        assertEquals(Boolean.FALSE, out.getPriced());
        assertEquals(2, out.getPriceSnapshots().size());
        assertEquals(new BigDecimal("1.00"), out.getPriceSnapshots().get(0).getAmount());
        assertNull(out.getPriceSnapshots().get(1).getAmount());
        // ⚠️ 这个单价只是「配上去大概是多少」的参考，界面上不能把它显示成本行的价格
        assertEquals(new BigDecimal("0.500000"), out.getPricePerUnit());
        assertTrue(out.getNote().contains("其中 1 GB 没有单价快照"), out.getNote());
        assertTrue(out.getNote().contains("下个账期开始前把配额配好"), out.getNote());
        assertTrue(bill.getIncompleteLines().stream().anyMatch(item -> item.contains("下行流量")));
    }

    // ==================== 存储量那一行 ====================

    @Test
    @DisplayName("🔴 存储量的单位是 GB·月 而不是 GB；采样缺天数要在说明里报出偏低比例")
    void storageLineUsesGbMonthAndReportsTheSamplingGap() {
        givenStorage(new BigDecimal("12.5000"), 23, price(ResourceTypeEnum.STORAGE_GB, "2.000000"));

        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);
        MeteringBillLineVO storage = line(bill, ResourceTypeEnum.STORAGE_GB);

        // 🔴 单位刻意覆盖成 GB·月：配额闸关心「此刻占了多少 GB」，账单关心「这个月平均占了多少 GB」。
        //    写 GB 的话客户拿它与 OSS 账单上的「标准存储 容量 GB·月」对不上，
        //    而那一份是他唯一信的东西
        assertEquals("GB·月", storage.getUnit());
        assertEquals(new BigDecimal("12.5"), storage.getQuantity());
        assertEquals(new BigDecimal("12.5"), storage.getBilledQuantity());
        assertEquals(new BigDecimal("25.00"), storage.getAmount());
        assertEquals(Boolean.TRUE, storage.getPriced());
        assertEquals("infra_storage_snapshot", storage.getSource());
        // 每日 Job 采样积分，服务端自己数的，没有「对账前 / 对账后」之分
        assertEquals(Boolean.TRUE, storage.getReconciled());
        assertNull(storage.getReconciledRatio());

        MeteringBillPriceVO group = storage.getPriceSnapshots().get(0);
        assertNull(group.getMeterKind());
        assertEquals("每日采样积分", group.getMeterKindName());
        assertEquals(23L, group.getRowCount(), "行数就是采样天数");
        assertEquals("元 / GB·月", group.getPriceUnit());

        assertTrue(storage.getNote().contains("已采样 23/30 天，缺 7 天"), storage.getNote());
        assertTrue(storage.getNote().contains("偏低约 7/30"), storage.getNote());
        assertTrue(storage.getNote().contains("不能当成 0 存储"), storage.getNote());

        MeteringBillRespVO.StorageSelfCheck check = bill.getStorage();
        assertEquals(Boolean.TRUE, check.getExists());
        assertEquals(23, check.getSampledDays());
        assertEquals(DAYS_IN_NOVEMBER, check.getDaysInMonth());
        assertEquals(LocalDate.of(2026, 11, 23), check.getLastSampledDate());
        assertEquals(312L, check.getFileCount());
        assertEquals(new BigDecimal("12.5000"), check.getTotalGbMonth());
    }

    @Test
    @DisplayName("采样齐全时说明里不报警，只给出口径公式")
    void completeSamplingSaysSo() {
        givenStorage(new BigDecimal("30.0000"), DAYS_IN_NOVEMBER,
                price(ResourceTypeEnum.STORAGE_GB, "2.000000"));

        MeteringBillLineVO storage = line(meteringBillService.getBill(PERIOD), ResourceTypeEnum.STORAGE_GB);

        assertTrue(storage.getNote().contains("已采样 30/30 天，齐全"), storage.getNote());
        assertFalse(storage.getNote().contains("偏低"));
        assertEquals(new BigDecimal("60.00"), storage.getAmount());
    }

    @Test
    @DisplayName("🔴 本月没有快照行 → 用量留空、金额留空，绝不按 0 存储出账")
    void storageWithoutSnapshotIsNotBilledAsZero() {
        // 不 stub getSnapshot：Mockito 默认返回 null，正是「Job 从未跑过」的形状
        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);
        MeteringBillLineVO storage = line(bill, ResourceTypeEnum.STORAGE_GB);

        assertNull(storage.getQuantity());
        assertNull(storage.getAmount());
        assertEquals(Boolean.FALSE, storage.getPriced());
        // 🔴 不许写成 `== null || isEmpty()`：那两种都放过，正是它让「REQUIRED 字段
        //    在早退分支上返回 null」这个契约违约溜了过去（前端类型声明与实际值不一致，
        //    而页面上看不出来，因为模板处处用了 `?.`）
        assertNotNull(storage.getPriceSnapshots(), "priceSnapshots 在 VO 上标的是 REQUIRED");
        assertTrue(storage.getPriceSnapshots().isEmpty());
        // 🔴 说明里必须点名根因：infra_job 里插一行【不会】让它跑起来
        assertTrue(storage.getNote().contains("不能按 0 出账"), storage.getNote());
        assertTrue(storage.getNote().contains("JobSchedulerSyncRunner"), storage.getNote());
        assertTrue(bill.getIncompleteLines().stream()
                .anyMatch(item -> item.contains("存储量") && item.contains("快照行缺失")),
                bill.getIncompleteLines().toString());

        MeteringBillRespVO.StorageSelfCheck check = bill.getStorage();
        // 🔴 「没有行」与「有行但采样 0 天」必须分得开：只有一种是故障
        assertEquals(Boolean.FALSE, check.getExists());
        assertNull(check.getSampledDays());
        assertEquals(DAYS_IN_NOVEMBER, check.getDaysInMonth());
    }

    // ==================== BZ-04：TOKEN 那一行 ====================

    @Test
    @DisplayName("🔴 TOKEN 只有声明没有数：priced 为【null】（不是 false），并给出自助查询入口")
    void tokenLineIsDeclaredButCarriesNoNumber() {
        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);
        MeteringBillLineVO token = line(bill, ResourceTypeEnum.TOKEN);

        assertEquals("agent_usage_log", token.getSource());
        assertNull(token.getQuantity());
        assertNull(token.getBilledQuantity());
        assertNull(token.getAmount());
        // 🔴 null 而不是 false：这一项【有】定价，只是定价不由本模块掌握。
        //    写 false 会让运维去配额表里找一个压根不由那张表决定的价
        assertNull(token.getPriced());
        assertEquals(Boolean.TRUE, token.getReconciled());
        assertTrue(token.getPriceSnapshots().isEmpty());
        // 🔴 BZ-04 要求对账页上有「agent_usage_log 记录数 = 0」的按钮：
        //    看不到证据的 0，与「根本没统计」在客户眼里是同一件事
        assertEquals("/agent/usage/summary", token.getQueryPath());
        assertTrue(token.getNote().contains("M0"), token.getNote());
        assertTrue(bill.getIncompleteLines().stream()
                .anyMatch(item -> item.contains("AI Token") && item.contains("自助查询")),
                bill.getIncompleteLines().toString());
    }

    @Test
    @DisplayName("🔴 MVP 阶段 totalComplete 恒为 false——这个常驻的 false 正是「合计不是全部」的提醒")
    void totalIsNeverCompleteInMvpBecauseOfTheTokenLine() {
        givenStorage(new BigDecimal("12.5000"), 23, price(ResourceTypeEnum.STORAGE_GB, "2.000000"));
        givenOutTraffic(group(FileUsageMeterKindEnum.RECONCILED,
                price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"), 1L, 2 * GB, 2 * GB, null));

        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);

        // 25.00（存储）+ 1.00（下行）
        assertEquals(new BigDecimal("26.00"), bill.getTotalAmount());
        assertEquals(Boolean.FALSE, bill.getTotalComplete());
        assertEquals(1, bill.getIncompleteLines().size(), "只差 TOKEN 一项");
    }

    // ==================== 账期 ====================

    @Test
    @DisplayName("🔴 账期格式不对 / 晚于当月一律抛错，绝不静默兜底到「最近一个有数的月份」")
    void periodIsNeverSilentlySubstituted() {
        assertServiceException(() -> meteringBillService.getBill("2026/11"), METERING_PERIOD_INVALID, "2026/11");
        assertServiceException(() -> meteringBillService.getBill("2026-13"), METERING_PERIOD_INVALID, "2026-13");
        assertServiceException(() -> meteringBillService.getBill("  "), METERING_PERIOD_INVALID, "  ");
        String nextMonth = YearMonth.now().plusMonths(1).toString();
        assertServiceException(() -> meteringBillService.getBill(nextMonth),
                METERING_PERIOD_NOT_STARTED, nextMonth);
        // getBillDiff 走同一个解析器
        assertServiceException(() -> meteringBillService.getBillDiff("11-2026"),
                METERING_PERIOD_INVALID, "11-2026");
    }

    @Test
    @DisplayName("前后空格被吃掉，且当月本身是合法的")
    void currentMonthIsAllowed() {
        MeteringBillRespVO bill = meteringBillService.getBill("  " + YearMonth.now() + "  ");

        assertEquals(YearMonth.now().toString(), bill.getPeriod());
    }

    // ==================== 孤儿告警与两个分摊按钮 ====================

    @Test
    @DisplayName("🔴 孤儿访问日志是一行告警，永远不折进金额")
    void orphanCountIsNeverFoldedIntoTheAmount() {
        when(fileUsageOrphanMapper.selectCountInPeriod(any(), any(), any())).thenReturn(3L);
        givenOutTraffic(group(FileUsageMeterKindEnum.RECONCILED,
                price(ResourceTypeEnum.TRAFFIC_OUT_GB, "0.500000"), 1L, 2 * GB, 2 * GB, null));

        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);

        assertEquals(3L, bill.getOrphanCount());
        assertTrue(bill.getOrphanNote().contains("不计入金额"), bill.getOrphanNote());
        // 🔴 把它算成流量费等于向客户收取一次可能的入侵，
        //    而客户看到的只是一笔说不清来源的钱
        assertEquals(new BigDecimal("1.00"), bill.getTotalAmount());
    }

    @Test
    @DisplayName("没有孤儿行时也要说一句「没有」——空着与「没查」在界面上分不出来")
    void orphanNoteSaysSoWhenThereIsNone() {
        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);

        assertEquals(0L, bill.getOrphanCount());
        assertTrue(bill.getOrphanNote().contains("本期没有"), bill.getOrphanNote());
    }

    @Test
    @DisplayName("🔴 两个分摊按钮不可用，就把原因写进返回里，不留一个点了没反应的按钮")
    void allocationButtonsExplainWhyTheyAreDisabled() {
        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);

        assertTrue(bill.getProjectAllocationBlockReason().contains("biz_id"),
                bill.getProjectAllocationBlockReason());
        assertTrue(bill.getDeptAllocationBlockReason().contains("by_dept"),
                bill.getDeptAllocationBlockReason());
    }

    @Test
    @DisplayName("刻意不作为账单行的两个维度，理由随返回一起给出去")
    void excludedDimensionsAreExplainedInTheResponse() {
        MeteringBillRespVO bill = meteringBillService.getBill(PERIOD);

        assertEquals(2, bill.getExcludedNotes().size());
        assertTrue(bill.getExcludedNotes().get(0).contains("FILE_COUNT"));
        assertTrue(bill.getExcludedNotes().get(1).contains("EXPORT"));
    }

    // ==================== 对账差异明细 ====================

    @Test
    @DisplayName("🔴 明细被截断时 truncated 为 true，且 total 给的是【全部】行数")
    void diffReportsTruncationAgainstTheRealTotal() {
        when(fileUsageLogMapper.selectListForBillDiff(any(), any(), anyInt()))
                .thenReturn(rows(2));
        when(fileUsageLogMapper.selectCountForBillDiff(any(), any())).thenReturn(5L);

        MeteringBillService.BillDiff diff = meteringBillService.getBillDiff(PERIOD);

        assertEquals(2, diff.rows().size());
        assertEquals(5L, diff.total());
        assertTrue(diff.truncated());
    }

    @Test
    @DisplayName("一行不多不少时不算截断")
    void diffIsNotTruncatedWhenEverythingFits() {
        when(fileUsageLogMapper.selectListForBillDiff(any(), any(), anyInt()))
                .thenReturn(rows(5));
        when(fileUsageLogMapper.selectCountForBillDiff(any(), any())).thenReturn(5L);

        MeteringBillService.BillDiff diff = meteringBillService.getBillDiff(PERIOD);

        assertFalse(diff.truncated());
        assertEquals(MeteringBillService.MAX_DIFF_ROWS, 20000);
    }

    private static List<FileUsageLogDO> rows(int count) {
        List<FileUsageLogDO> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            FileUsageLogDO row = new FileUsageLogDO();
            row.setId((long) (i + 1));
            row.setBytes(1024L);
            rows.add(row);
        }
        return rows;
    }

}
