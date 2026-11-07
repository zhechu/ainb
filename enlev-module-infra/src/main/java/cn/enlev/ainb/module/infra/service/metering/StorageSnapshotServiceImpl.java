package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageAmount;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.StorageSnapshotDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.StorageSnapshotMapper;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import cn.enlev.ainb.module.infra.framework.file.core.enums.FileStorageEnum;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link StorageSnapshotService} 的实现
 *
 * <h3>🔴 补跑历史日期只能是近似，这一点必须写在明面上</h3>
 * 采样的数据源是 {@code infra_file} 这张<b>当前状态</b>表，不是历史流水。
 * 所以补跑 10 月 5 号那天时，取到的是<b>今天</b>的存储量，不是 10 月 5 号那天的。
 * 这个近似无法消除（要消除就得每天存一份明细，那是另一张表、另一笔存储成本），
 * 但它比另一种做法好得多 —— 漏掉的那天按 0 计入，
 * 于是这个月的 GB·月凭空少 1/31，而账单上看不出来。
 *
 * <p>⚠️ 推论：{@link #sampleDaily} 的返回值只说明「有没有累加」，
 * 不说明「累加进去的是不是那天真实的量」。判断数据可用性要看 {@code sampled_days}。
 *
 * @author 走进新时代
 */
@Service
@Slf4j
public class StorageSnapshotServiceImpl implements StorageSnapshotService {

    /** 1 GB 的字节数。🔴 按 1024^3（GiB），与对象存储厂商的计费口径一致 */
    private static final BigDecimal BYTES_PER_GB = BigDecimal.valueOf(1024L * 1024L * 1024L);

    /**
     * 中间计算的精度
     *
     * <p>比落库精度高，是为了让「每日 GB / 当月天数」这一步不把误差直接写进账。
     * 一天一个 1 KB 的文件，除以 31 之后在小数点后第 8 位才有值 —— 按 4 位算就是 0，
     * 攒一个月还是 0。落库时再收到 4 位（与 {@code decimal(12,4)} 对齐）。
     */
    private static final int CALC_SCALE = 8;

    private static final int STORE_SCALE = 4;

    /** {@code infra_file.config_id} 悬空或为 NULL 时，介质归到这一项 */
    private static final String UNKNOWN_STORAGE_KIND = "UNKNOWN";

    /**
     * 写进 {@code creator} / {@code updater} 的标识
     *
     * <p>🔴 不写登录用户编号：定时任务线程上没有登录态。
     * 写一个固定标识，是为了让 {@code updater} 这一列能回答
     * 「这张只追加的表是被谁改的」—— 方案 §11.14.1 判据 2 要求的正是这件事，
     * 而且要求它<b>能从数据里看出来</b>，不是靠 grep 源码。
     */
    private static final String JOB_OPERATOR = "StorageSnapshotJob";

    @Resource
    private StorageSnapshotMapper storageSnapshotMapper;

    @Resource
    private FileMapper fileMapper;

    @Resource
    private ResourceQuotaService resourceQuotaService;

    /**
     * 单价快照的取值点。🔴 全仓只有这里与 {@code FileUsageLogServiceImpl} 两处调它，
     * 理由见 {@link MeteringPriceResolver} 的类注释
     */
    @Resource
    private MeteringPriceResolver meteringPriceResolver;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean sampleDaily(LocalDate date) {
        Assert.notNull(date, "date 不能为空");
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        String month = QuotaPeriodTypeEnum.MONTH.periodKey(date);
        int daysInMonth = date.lengthOfMonth();

        // 1. 采样。🔴 四条聚合必须在同一个事务里读（REPEATABLE READ 给一个一致的快照），
        //    否则采样过程中有人上传，by_biz_type 各项加起来就不等于 total_bytes ——
        //    而客户做内部结算时第一件事就是把各项加一遍。
        long totalBytes = orZero(fileMapper.selectSumSizeByTenant(tenantId));
        long fileCount = orZero(fileMapper.selectCountByTenant(tenantId));
        Map<String, BigDecimal> todayByBizType =
                toGbPerDay(fileMapper.selectSumSizeGroupByBizType(tenantId), daysInMonth);
        Map<String, BigDecimal> todayByStorageKind = toGbPerDay(
                translateStorageKind(fileMapper.selectSumSizeGroupByStorageKind(tenantId)), daysInMonth);

        // 2. 取当月行，判幂等
        StorageSnapshotDO row = storageSnapshotMapper.selectByTenantAndMonth(tenantId, month);
        if (row != null && date.equals(row.getLastSampledDate())) {
            log.info("[sampleDaily][租户({}) {} 已采样过，跳过]", tenantId, date);
            return false;
        }
        if (row != null) {
            warnIfGapDetected(tenantId, month, date, row);
        }

        // 3. 组装要写的字段。当日贡献 = 当日 GB / 当月天数，逐日累加即得月末的 GB·月
        BigDecimal gbToday = toGb(totalBytes).divide(BigDecimal.valueOf(daysInMonth), CALC_SCALE, RoundingMode.HALF_UP);
        StorageSnapshotDO patch = new StorageSnapshotDO();
        patch.setLastSampledDate(date);
        patch.setSampledDays(orZero(row == null ? null : row.getSampledDays()) + 1);
        patch.setTotalGbMonth(store(orZero(row == null ? null : row.getTotalGbMonth()).add(gbToday)));
        patch.setTotalBytes(totalBytes);
        patch.setFileCount(fileCount);
        patch.setByBizType(merge(row == null ? null : row.getByBizType(), todayByBizType));
        patch.setByStorageKind(merge(row == null ? null : row.getByStorageKind(), todayByStorageKind));
        // 🔴 byDept 刻意不设：见 StorageSnapshotDO#byDept 的注释（I0 阶段恒为 NULL，宁可为空不可看着对）
        // 🔴 cost 也刻意不设：金额在【读】的那一刻按 priceSnapshot 现算，不落库。
        //    落库的代价是「改单价之后已存的 cost 与新价对不上」，而这一列是每月累加的，
        //    谁也不敢说哪一次累加用的是哪个价 —— 不存就没有这个问题（见 MeteringBillServiceImpl）
        patch.setUpdater(JOB_OPERATOR);

        if (row == null) {
            patch.setTenantId(tenantId);
            patch.setSnapshotMonth(month);
            patch.setCreator(JOB_OPERATOR);
            patch.setCreateTime(LocalDateTime.now());
            // 🔴 单价快照在【开期那一刻】取：一个月一行，这一行的单价就是这个月的单价，
            //    之后每天的累加都不再碰它（accumulateSample 走 MP 的 NOT_NULL 策略，
            //    patch 上不设就不进 SET）。
            //    ⚠️ 传的是被采样的那一天而不是 now()：openPeriod 按 time 算 period_key，
            //       补跑上月末的数据时用 now() 会把【这个月】的单价套到上个月的账期上。
            //       代价是补跑一个从没开过期的月份时，取到的是【今天】模板上的价 ——
            //       与「补跑取到的是今天的存储量」是同一个近似，无法消除，但如实记在快照里
            patch.setPriceSnapshot(meteringPriceResolver.capture(
                    ResourceTypeEnum.STORAGE_GB, date.atStartOfDay()));
            storageSnapshotMapper.insert(patch);
        } else {
            patch.setId(row.getId());
            // 开期时没取到单价（那天还没配配额行）的月份，在后续任一次采样上补一次。
            // 🔴 只补 NULL，非空的值一个字都不改（if 判的正是这件事）：这一列的语义是
            //    「这个月按什么价算」，已经写下过就不能再动，否则历史账单会随运维改配额而变。
            // 🔴 不补的后果是【不可修】的：这个月已经开过期、开期那一刻拿不到价，
            //    运维在 15 号配好存储单价之后，账单上这一项会永久显示「未定价」，
            //    界面上看得见、却没有任何入口能补上。补进来的值如实说明
            //    「我们是这一天才知道单价的」，比一个永久的空洞诚实
            if (StrUtil.isBlank(row.getPriceSnapshot())) {
                patch.setPriceSnapshot(meteringPriceResolver.capture(
                        ResourceTypeEnum.STORAGE_GB, date.atStartOfDay()));
            }
            // 🔴 这里的 0 行是正常结果，不是失败：并发或重跑时另一个执行已经采过了
            if (storageSnapshotMapper.accumulateSample(patch, date) == 0) {
                log.info("[sampleDaily][租户({}) {} 的采样被并发执行抢先，跳过]", tenantId, date);
                return false;
            }
        }

        // 4. 同步存量维度的配额闸。
        //    🔴 传的是当次采样的绝对值，不是增量 —— 存量维度累加会重复计数。
        //    ⚠️ 没有配模板行时这两句都是 no-op（openPeriod 返回 null），不会凭空造配额。
        resourceQuotaService.syncStockUsage(ResourceTypeEnum.STORAGE_GB, totalBytes);
        resourceQuotaService.syncStockUsage(ResourceTypeEnum.FILE_COUNT, fileCount);

        log.info("[sampleDaily][租户({}) {} 采样完成：{} 字节 / {} 个文件，本月 GB·月 累计到 {}（第 {} 天）]",
                tenantId, date, totalBytes, fileCount, patch.getTotalGbMonth(), patch.getSampledDays());
        return true;
    }

    @Override
    public StorageSnapshotDO getSnapshot(String snapshotMonth) {
        return storageSnapshotMapper.selectByTenantAndMonth(
                TenantContextHolder.getRequiredTenantId(), snapshotMonth);
    }

    // ==========================================================================================

    /**
     * 漏跑检测：只在「发现的那一天」报一次
     *
     * <p>🔴 这条 WARN 是方案 §10.8「{@code sampled_days < 当月天数} 就必须在出账前补齐」
     * 唯一的实时提示。不打它的话，漏跑要到月底对账时才暴露，而那时补齐已经很难 ——
     * 补跑用的是<b>今天</b>的存储量当那天的近似（见类注释），越晚补越不准。
     */
    private void warnIfGapDetected(Long tenantId, String month, LocalDate date, StorageSnapshotDO row) {
        int expectedBeforeToday = date.getDayOfMonth() - 1;
        int sampled = orZero(row.getSampledDays());
        if (sampled < expectedBeforeToday) {
            log.warn("[sampleDaily][租户({}) 月份({}) 检测到漏跑：今天是本月第 {} 天，但只采到 {} 天。"
                            + "缺的那些天在 total_gb_month 里是空的，出账前必须补齐或按比例折算，"
                            + "🔴 不能当成 0 存储出账。补跑请用 param 传具体日期，越晚补越不准（见类注释）]",
                    tenantId, month, date.getDayOfMonth(), sampled);
        }
    }

    /**
     * 把介质编号翻译成 {@link FileStorageEnum} 的名字
     *
     * <p>🔴 翻译在 Java 侧做，不在 SQL 里做：枚举是 Java 侧的事实源，
     * 让 SQL 再维护一份「20 → S3」的映射就是第二份拷贝，加第六种存储器时必然漏改一处。
     */
    private List<StorageAmount> translateStorageKind(List<StorageAmount> rows) {
        rows.forEach(row -> {
            FileStorageEnum storage = null;
            try {
                storage = FileStorageEnum.getByStorage(Integer.valueOf(row.getName()));
            } catch (NumberFormatException ignored) {
                // name 不是数字说明聚合结果被改坏了，归到 UNKNOWN 比抛异常好：
                // 这是凌晨的定时任务，抛出去的后果是这个月这个租户没有存储账单
            }
            row.setName(storage != null ? storage.name() : UNKNOWN_STORAGE_KIND);
        });
        return rows;
    }

    /**
     * 字节 → 当日对 GB·月的贡献（= GB / 当月天数）
     */
    private Map<String, BigDecimal> toGbPerDay(List<StorageAmount> rows, int daysInMonth) {
        // 🔴 LinkedHashMap：JSON 落库后键的顺序稳定，客户两个月对账单能逐行比对。
        //    HashMap 的顺序随容量变化，看起来像「这个月多了一项、少了一项」。
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal divisor = BigDecimal.valueOf(daysInMonth);
        rows.forEach(row -> {
            BigDecimal gb = toGb(orZero(row.getBytes())).divide(divisor, CALC_SCALE, RoundingMode.HALF_UP);
            // 🔴 同一组内可能出现两行同名（例如 config_id 悬空与 config_id 指向已删配置，
            //    两者都翻译成 UNKNOWN），所以要累加而不是直接 put 覆盖 ——
            //    覆盖的表现是 by_storage_kind 各项加起来小于 total_gb_month，而对不上账没人报错。
            result.merge(row.getName(), gb, BigDecimal::add);
        });
        return result;
    }

    /**
     * 把当日贡献并进已累计的拆分
     *
     * <p>⚠️ 各项<b>独立</b>四舍五入到 4 位，所以加起来可能与 {@code total_gb_month}
     * 差最后一位。这是任何分摊表都有的性质，不是 bug；
     * 真要逐分对齐就得引入「余数摊到最大项」的规则，那会让某一项莫名其妙比实测值大一点点。
     */
    private Map<String, BigDecimal> merge(Map<String, BigDecimal> base, Map<String, BigDecimal> today) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        if (base != null) {
            base.forEach((key, value) -> result.put(key, orZero(value)));
        }
        today.forEach((key, value) -> result.merge(key, value, BigDecimal::add));
        result.replaceAll((key, value) -> store(value));
        return result;
    }

    private static BigDecimal toGb(long bytes) {
        return BigDecimal.valueOf(bytes).divide(BYTES_PER_GB, CALC_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal store(BigDecimal value) {
        return value.setScale(STORE_SCALE, RoundingMode.HALF_UP);
    }

    private static long orZero(Long value) {
        return value != null ? value : 0L;
    }

    private static int orZero(Integer value) {
        return value != null ? value : 0;
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

}
