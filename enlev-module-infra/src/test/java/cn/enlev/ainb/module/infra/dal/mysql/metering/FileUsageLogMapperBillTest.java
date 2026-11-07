package cn.enlev.ainb.module.infra.dal.mysql.metering;

import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.MeteringPriceSnapshot;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.UsageBillGroup;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账单四条聚合 + 对账差异明细的<b>真库</b>测试（§1.9 第三步那张计量口径表）
 *
 * <h3>🔴 为什么这一类必须真跑</h3>
 * 四条 {@code @Select} 是<b>手写 SQL</b>，而手写 SQL 的错误全部是「跑起来才知道」的那一类：
 * 列名拼错、别名与 {@code UsageBillGroup} 的字段对不上、{@code GROUP BY} 少一列、
 * {@code COALESCE} 漏了一个可空的 {@code SUM}。这些在 mock 测试里<b>一律全绿</b>，
 * 因为它们 stub 掉的正是被测对象本身。而后果是账单上的数是错的 ——
 * 一个错的钱数比一个报错难发现得多。
 *
 * <h3>🔴 本类最重要的一条是「明细 == 聚合」那个不变式</h3>
 * {@link #diffDetailCoversExactlyTheSameRowsAsTheOutTrafficAggregate} 断言
 * 「导出的对账差异明细，字节合计与行数都等于聚合出来的那一组」。
 * 这条不变式是那个页面能自证清白的全部：客户拿自己的 OSS 账单来对，
 * 页面上写着 213.7 GB，导出的明细加起来必须是 213.7 GB。
 * 两处条件哪怕差一个字面量（例如明细忘了排 {@code status}），
 * 客户手上就多出一份<b>解释不了</b>的差额，而我们连差在哪一行都指不出来。
 *
 * <h3>⚠️ 边界一律按「左闭右开」验</h3>
 * {@code >= 月初 AND < 次月初}。专门插了两行卡在边界上：
 * 10-31 23:59:59 与 12-01 00:00:00。写成 {@code <= 月末 23:59:59} 的话，
 * 前一行会多算进来、后一行不受影响 —— 而 {@code create_time} 到底是
 * {@code datetime(0)} 还是 {@code datetime(3)} 取决于建表写法，
 * 那种「只在月末最后一秒出现的差额」在生产上没人查得出来，只能在这里钉住。
 *
 * @author 走进新时代
 */
@DisplayName("FileUsageLogMapper：账单四条聚合的行集、分组与「明细 == 聚合」不变式")
public class FileUsageLogMapperBillTest extends BaseDbUnitTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 11, 1, 0, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 12, 1, 0, 0, 0);

    /**
     * 「账期内」那一批行共用的事件时间
     *
     * <p>🔴 抽出来是为了让<b>失败行</b>也能用它：{@link #inPeriod} 的第七个参数是
     * {@code pageCount} 而不是 {@code status}，所以「插一行失败的」只能走 {@link #insert}
     * 并把时间显式写出来。第一版正是把 {@code STATUS_FAILURE} 当成第七个参数传了进去 ——
     * 编译照过（两边都是 {@code Integer}），落库的是一行 {@code page_count=1} 的<b>成功</b>行，
     * 而两条断言随即报「多了一行」。多出来的那一行与本该行只差一列，
     * 光看断言消息极难认出来。
     */
    private static final LocalDateTime IN_PERIOD_AT = LocalDateTime.of(2026, 11, 12, 14, 3, 11);

    private static final long GB = 1024L * 1024L * 1024L;

    /** 下行流量两个价：月中改过一次价，所以同一个维度横跨两档 */
    private static final String PRICE_OUT_05 = price(ResourceTypeEnum.TRAFFIC_OUT_GB, "GB", "0.500000", 71L);
    private static final String PRICE_OUT_08 = price(ResourceTypeEnum.TRAFFIC_OUT_GB, "GB", "0.800000", 71L);
    private static final String PRICE_IN = price(ResourceTypeEnum.TRAFFIC_IN_GB, "GB", "0.100000", 72L);
    private static final String PRICE_CONVERT = price(ResourceTypeEnum.CONVERT_COUNT, "次", "0.200000", 73L);
    private static final String PRICE_OCR = price(ResourceTypeEnum.OCR_COUNT, "页", "0.010000", 74L);

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    // ==================== 造数据 ====================

    private static String price(ResourceTypeEnum type, String unit, String pricePerUnit, Long quotaId) {
        return MeteringPriceSnapshot.toJson(new MeteringPriceSnapshot(
                type.getResourceType(), unit, new BigDecimal(pricePerUnit), quotaId));
    }

    private FileUsageLogDO insert(FileUsageActionEnum action, FileUsageDirectionEnum direction,
                                  FileUsageMeterKindEnum meterKind, String priceSnapshot,
                                  long bytes, Long actualBytes, Integer pageCount,
                                  Integer status, LocalDateTime createTime) {
        FileUsageLogDO row = new FileUsageLogDO();
        row.setTenantId(901L);
        row.setUserId(1024L);
        row.setClientType(FileUsageClientTypeEnum.WEB.getClientType());
        row.setFileId(7001L);
        row.setBizType("QLZG_REPORT");
        row.setAction(action.getAction());
        row.setDirection(direction.getDirection());
        row.setBytes(bytes);
        row.setActualBytes(actualBytes);
        row.setMeterKind(meterKind.getMeterKind());
        row.setPresignId("c9f1-" + action.getAction() + "-" + createTime.getSecond());
        row.setPageCount(pageCount);
        row.setStorageKind(20);
        row.setPriceSnapshot(priceSnapshot);
        row.setStatus(status);
        row.setCreator("1024");
        row.setUpdater("1024");
        row.setCreateTime(createTime);
        fileUsageLogMapper.insert(row);
        return row;
    }

    /**
     * 插一行「账期内、成功」的行
     *
     * <p>⚠️ 第七个参数是 {@code pageCount}，<b>不是</b> {@code status}。
     * 要插失败行走 {@link #insert}，见 {@link #IN_PERIOD_AT} 的注释
     */
    private FileUsageLogDO inPeriod(FileUsageActionEnum action, FileUsageDirectionEnum direction,
                                    FileUsageMeterKindEnum meterKind, String priceSnapshot,
                                    long bytes, Long actualBytes, Integer pageCount) {
        return insert(action, direction, meterKind, priceSnapshot, bytes, actualBytes, pageCount,
                FileUsageLogDO.STATUS_SUCCESS, IN_PERIOD_AT);
    }

    /** 与 {@link #inPeriod} 造的行<b>只差 {@code status} 一列</b>——这是验「失败行不入账」最尖的探针 */
    private FileUsageLogDO failedInPeriod(FileUsageActionEnum action, FileUsageDirectionEnum direction,
                                          FileUsageMeterKindEnum meterKind, String priceSnapshot,
                                          long bytes) {
        return insert(action, direction, meterKind, priceSnapshot, bytes, null, null,
                FileUsageLogDO.STATUS_FAILURE, IN_PERIOD_AT);
    }

    /** 下行流量的四行：两个计量方式 × 两档单价，正好四个分组 */
    private long[] seedOutTraffic() {
        long a = inPeriod(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, 1 * GB, null, null).getBytes();
        long b = inPeriod(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.RECONCILED, PRICE_OUT_05, 2 * GB, 1 * GB, null).getBytes();
        long c = inPeriod(FileUsageActionEnum.PREVIEW, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_08, GB / 2, null, null).getBytes();
        long d = inPeriod(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.RELAY, PRICE_OUT_08, 1024L, 1024L, null).getBytes();
        return new long[]{a, b, c, d};
    }

    /** 分组键 → 分组。用 Map 断言，不靠 GROUP BY 的返回顺序（SQL 没保证过它） */
    private Map<String, UsageBillGroup> byKey(List<UsageBillGroup> groups) {
        Map<String, UsageBillGroup> map = new HashMap<>();
        groups.forEach(group -> {
            String key = group.getMeterKind() + "|" + group.getPriceSnapshot();
            assertTrue(map.put(key, group) == null, "同一个分组键出现了两次：" + key);
        });
        return map;
    }

    // ==================== 下行流量：§1.9 第三步那张表的第二行 ====================

    @Test
    @DisplayName("🔴 下行流量按「计量方式 × 单价快照」分组；EXPORT / 失败行 / 账期外一律不算")
    void outTrafficGroupsExcludeExportFailuresAndOtherPeriods() {
        seedOutTraffic();
        // EXPORT 是「一份」的计量锚点，不是按 GB 收钱的维度（§1.9 第三步只给了 5 个维度，
        // 下行流量的采集点写死是 action IN ('DOWNLOAD','PREVIEW')）。
        // 算进来的表现是：客户导出 20 份报告，账单上多出一笔他自己 OSS 账单里根本没有的流量
        inPeriod(FileUsageActionEnum.EXPORT, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.RELAY, PRICE_OUT_05, 10 * GB, 10 * GB, null);
        // 一次失败的签发压根没发出 URL，对象存储那边也是 0 字节。
        // 把失败的行算进来 = 我们的账单比客户手上那份 OSS 账单【大】，而多算比少算更难解释。
        // 🔴 刻意与 seedOutTraffic 的第一行【只差 status 一列】：它若混进来是多出一行、
        //    不是多出一个分组，那种差额光看断言消息认不出来
        failedInPeriod(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, 5 * GB);
        // 账期左闭右开的两侧各卡一行
        insert(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, 7 * GB, null, null,
                FileUsageLogDO.STATUS_SUCCESS, LocalDateTime.of(2026, 10, 31, 23, 59, 59));
        insert(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, 9 * GB, null, null,
                FileUsageLogDO.STATUS_SUCCESS, TO);

        Map<String, UsageBillGroup> groups = byKey(fileUsageLogMapper.selectOutTrafficGroups(FROM, TO));

        assertEquals(4, groups.size(), "只有那四行进来，EXPORT / 失败 / 账期外一共 4 行都不该在里面");

        UsageBillGroup intentAt05 = groups.get(FileUsageMeterKindEnum.INTENT.getMeterKind() + "|" + PRICE_OUT_05);
        assertNotNull(intentAt05);
        assertEquals(1L, intentAt05.getRowCount());
        assertEquals(1 * GB, intentAt05.getRowBytes());
        // 🔴 COALESCE 的存在意义：SUM(actual_bytes) 在全 NULL 的分组上是 NULL，
        //    而 UsageBillGroup 的字段是 Long，少一层 COALESCE 调用方就得处处判空
        assertEquals(0L, intentAt05.getActualBytes());
        assertEquals(0L, intentAt05.getPageCount());

        UsageBillGroup reconciledAt05 = groups.get(
                FileUsageMeterKindEnum.RECONCILED.getMeterKind() + "|" + PRICE_OUT_05);
        assertNotNull(reconciledAt05);
        assertEquals(2 * GB, reconciledAt05.getRowBytes(), "意图值原样留着，两个数分开存、分开出账");
        assertEquals(1 * GB, reconciledAt05.getActualBytes(), "对账值才是出账依据");

        UsageBillGroup relayAt08 = groups.get(
                FileUsageMeterKindEnum.RELAY.getMeterKind() + "|" + PRICE_OUT_08);
        assertNotNull(relayAt08);
        assertEquals(1024L, relayAt08.getRowBytes());
        assertEquals(1024L, relayAt08.getActualBytes());
    }

    @Test
    @DisplayName("本期一行都没有 → 返回空清单而不是一个「全是 0」的分组")
    void emptyPeriodYieldsNoGroupsAtAll() {
        assertTrue(fileUsageLogMapper.selectOutTrafficGroups(FROM, TO).isEmpty());
        assertTrue(fileUsageLogMapper.selectInTrafficGroups(FROM, TO).isEmpty());
        assertTrue(fileUsageLogMapper.selectConvertGroups(FROM, TO).isEmpty());
        assertTrue(fileUsageLogMapper.selectOcrGroups(FROM, TO).isEmpty());
    }

    // ==================== 上行流量：第三行 ====================

    @Test
    @DisplayName("🔴 上行流量只认 action='UPLOAD' AND direction='IN'，且秒传那条 0 字节行照样在")
    void inTrafficIncludesTheZeroByteDeduplicationRow() {
        inPeriod(FileUsageActionEnum.UPLOAD, FileUsageDirectionEnum.IN,
                FileUsageMeterKindEnum.RELAY, PRICE_IN, 3 * GB, 3 * GB, null);
        // 🔴 秒传去重命中的 0 字节行【必须存在】（§11.1.1（一））：它对合计没有贡献，
        //    但「这次为什么没流量」要能查到。少了这一行，用户看到的是一次成功的上传
        //    与一笔不存在的流量，而没有任何一处能解释这两件事
        inPeriod(FileUsageActionEnum.UPLOAD, FileUsageDirectionEnum.IN,
                FileUsageMeterKindEnum.RELAY, PRICE_IN, 0L, 0L, null);
        // 下载行不得混进上行（direction 不同）
        inPeriod(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, GB, null, null);

        Map<String, UsageBillGroup> groups = byKey(fileUsageLogMapper.selectInTrafficGroups(FROM, TO));

        assertEquals(1, groups.size());
        UsageBillGroup relay = groups.get(FileUsageMeterKindEnum.RELAY.getMeterKind() + "|" + PRICE_IN);
        assertNotNull(relay);
        assertEquals(2L, relay.getRowCount(), "0 字节那一行也要数进去");
        assertEquals(3 * GB, relay.getRowBytes());
        assertEquals(3 * GB, relay.getActualBytes());
    }

    // ==================== 转换次数：第四行（按【次】不按字节） ====================

    @Test
    @DisplayName("🔴 转换的用量是 rowCount（次），字节数一并返回但不作为计费口径")
    void convertCountsRowsNotBytes() {
        inPeriod(FileUsageActionEnum.CONVERT, FileUsageDirectionEnum.NA,
                FileUsageMeterKindEnum.RELAY, PRICE_CONVERT, 40 * 1024 * 1024L, null, null);
        inPeriod(FileUsageActionEnum.CONVERT, FileUsageDirectionEnum.NA,
                FileUsageMeterKindEnum.RELAY, PRICE_CONVERT, 1024L, null, null);

        Map<String, UsageBillGroup> groups = byKey(fileUsageLogMapper.selectConvertGroups(FROM, TO));

        assertEquals(1, groups.size());
        UsageBillGroup relay = groups.get(FileUsageMeterKindEnum.RELAY.getMeterKind() + "|" + PRICE_CONVERT);
        assertNotNull(relay);
        // 🔴 40 MB 转一次与 1 KB 转两次，成本差的是【次】不是字节：
        //    LibreOffice / Gotenberg 是 CPU 密集型，按字节计费会亏
        assertEquals(2L, relay.getRowCount());
        assertEquals(40 * 1024 * 1024L + 1024L, relay.getRowBytes(), "字节照实返回，供核对用");
    }

    // ==================== OCR：第五行（按【页】） ====================

    @Test
    @DisplayName("🔴 OCR 的用量是 pageCount（页），rowCount 同时返回以便核对「平均每次多少页」")
    void ocrCountsPages() {
        inPeriod(FileUsageActionEnum.OCR, FileUsageDirectionEnum.NA,
                FileUsageMeterKindEnum.RELAY, PRICE_OCR, 0L, null, 10);
        inPeriod(FileUsageActionEnum.OCR, FileUsageDirectionEnum.NA,
                FileUsageMeterKindEnum.RELAY, PRICE_OCR, 0L, null, 7);
        // page_count 为 NULL 的行（例如识别失败）不得让整组的 SUM 变成 NULL
        inPeriod(FileUsageActionEnum.OCR, FileUsageDirectionEnum.NA,
                FileUsageMeterKindEnum.RELAY, PRICE_OCR, 0L, null, null);

        Map<String, UsageBillGroup> groups = byKey(fileUsageLogMapper.selectOcrGroups(FROM, TO));

        assertEquals(1, groups.size());
        UsageBillGroup relay = groups.get(FileUsageMeterKindEnum.RELAY.getMeterKind() + "|" + PRICE_OCR);
        assertNotNull(relay);
        assertEquals(17L, relay.getPageCount());
        assertEquals(3L, relay.getRowCount());
    }

    // ==================== 🔴 明细 == 聚合 ====================

    @Test
    @DisplayName("🔴 对账差异明细与下行流量聚合取的是【同一批行】——字节合计与行数都必须相等")
    void diffDetailCoversExactlyTheSameRowsAsTheOutTrafficAggregate() {
        seedOutTraffic();
        // 三种最容易被明细漏掉、却被聚合算进来的行
        inPeriod(FileUsageActionEnum.EXPORT, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.RELAY, PRICE_OUT_05, 10 * GB, 10 * GB, null);
        failedInPeriod(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, 5 * GB);
        insert(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT,
                FileUsageMeterKindEnum.INTENT, PRICE_OUT_05, 7 * GB, null, null,
                FileUsageLogDO.STATUS_SUCCESS, LocalDateTime.of(2026, 10, 31, 23, 59, 59));

        List<UsageBillGroup> groups = fileUsageLogMapper.selectOutTrafficGroups(FROM, TO);
        long aggregateBytes = groups.stream().mapToLong(UsageBillGroup::getRowBytes).sum();
        long aggregateRows = groups.stream().mapToLong(UsageBillGroup::getRowCount).sum();

        List<FileUsageLogDO> detail = fileUsageLogMapper.selectListForBillDiff(FROM, TO, 20000);
        long detailBytes = detail.stream().mapToLong(FileUsageLogDO::getBytes).sum();

        // 🔴 这两句是本类存在的全部理由：页面上写着 3.5 GB，导出的明细加起来也必须是 3.5 GB。
        //    客户正是拿这份明细去对 OSS 账单的 —— 差额解释不了，那个页面就失去意义
        assertEquals(aggregateBytes, detailBytes);
        assertEquals(aggregateRows, detail.size());
        assertEquals(aggregateRows, fileUsageLogMapper.selectCountForBillDiff(FROM, TO));
        assertEquals(4, detail.size());
    }

    @Test
    @DisplayName("明细按 id 升序，且 limit 只截明细、不改总数——总数正是 X-Export-Total 的值")
    void detailIsOrderedAndCappedWhileTheCountIsNot() {
        seedOutTraffic();

        List<FileUsageLogDO> capped = fileUsageLogMapper.selectListForBillDiff(FROM, TO, 2);
        List<FileUsageLogDO> all = fileUsageLogMapper.selectListForBillDiff(FROM, TO, 20000);

        assertEquals(2, capped.size());
        assertEquals(all.get(0).getId(), capped.get(0).getId());
        assertEquals(all.get(1).getId(), capped.get(1).getId());
        // 🔴 只给「被截断了」而不给「一共多少条」，运维就得自己去库里数一遍才知道差多少
        assertEquals(4L, fileUsageLogMapper.selectCountForBillDiff(FROM, TO));
    }

}
