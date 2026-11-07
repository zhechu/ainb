package cn.enlev.ainb.module.infra.service.metering;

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
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_PERIOD_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_PERIOD_NOT_STARTED;

/**
 * {@link MeteringBillService} 的实现
 *
 * <h3>🔴 金额一律在【读】的那一刻算，一行都不落库</h3>
 * 单价已经逐行快照在 {@code price_snapshot} 里了（§11.14.1 纪律 ②），
 * 所以「用量 × 快照单价」这个乘法什么时候做都一样 —— 那就<b>不要</b>存结果。
 * 存一份 {@code cost} 列的代价是从此有两个真相：存的那份与流水算出来的那份。
 * 它们不一致的时候没有任何一处报错，而发现它的人是客户的财务。
 * {@code infra_storage_snapshot.cost} 与 {@code infra_file_usage_log.cost} 两列
 * 因此<b>恒为 NULL</b>，是刻意的。
 *
 * <h3>🔴 一个维度一行，但一行可以由<b>多个分组</b>加出来</h3>
 * 分组键是「计量方式 × 单价快照」（{@code UsageBillGroup}）。所以：
 * <ul>
 *   <li>月中改过价 → 两个分组，各按各的价算完再加；</li>
 *   <li>一部分已对账、一部分还是暂估 → 两个分组，各读各的字节列。</li>
 * </ul>
 * 两种情况都必须把分组<b>原样返回</b>（{@code MeteringBillPriceVO}），
 * 因为 D10 ③ 的判据是「手工核算一致」—— 手工核算需要看到每一项乘数，
 * 只给一个合计的话那条判据就退化成「相信我们」。
 *
 * <h3>⚠️ 部分未定价 ⇒ 整行不出金额</h3>
 * 一个分组有价、另一个没有时，本行的 {@code amount} 是 {@code null} 而不是「有价那部分的和」。
 * 这不是保守，是必须：给出一个部分和，客户会把它当全额付款，
 * 而差额要到月底才发现 —— 那时既不能追收（没有依据），也不能不追（是真金白银）。
 * 界面上会说明「其中 X GB 没有单价快照」，运维要做的是<b>下个账期开始前</b>把配额配好；
 * 已经写下去的行补不了价（{@code price_snapshot} 一旦落库永不修改，事后补等于伪造当时的单价）。
 *
 * @author 走进新时代
 */
@Service
public class MeteringBillServiceImpl implements MeteringBillService {

    /** 1 GB 的字节数。🔴 与 {@code ResourceTypeEnum} / {@code StorageSnapshotServiceImpl} 同一个口径：1024^3 */
    private static final BigDecimal BYTES_PER_GB = BigDecimal.valueOf(1024L * 1024L * 1024L);

    /**
     * GB 的展示精度
     *
     * <p>6 位小数 ≈ 1 KB 的粒度。比 {@code quota_used} 的 4 位（≈ 105 KB）细，
     * 因为账单要能与客户手上那份以 KB 计的 OSS 账单对得上；
     * 再细就没有意义了 —— 金额只有 2 位，第 7 位 GB 影响不到分。
     */
    private static final int GB_SCALE = 6;

    /** 金额精度：2 位，四舍五入 */
    private static final int AMOUNT_SCALE = 2;

    /** 单价精度：6 位，与 {@code infra_resource_quota.price_per_unit} 的 {@code decimal(12,6)} 对齐 */
    private static final int PRICE_SCALE = 6;

    /** 已对账占比精度：4 位，即 0.01% */
    private static final int RATIO_SCALE = 4;

    private static final String SOURCE_USAGE_LOG = "infra_file_usage_log";
    private static final String SOURCE_STORAGE_SNAPSHOT = "infra_storage_snapshot";
    private static final String SOURCE_AGENT_USAGE_LOG = "agent_usage_log";

    /**
     * TOKEN 行的自助查询入口。🔴 BZ-04 要求对账页上有「{@code agent_usage_log} 记录数 = 0」的按钮：
     * 客户怀疑「token 为什么是 0」时必须能自己走一趟那条链路看到 0 ——
     * 一个看不到证据的 0，与「根本没统计」在客户眼里是同一件事
     */
    private static final String TOKEN_QUERY_PATH = "/agent/usage/summary";

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    @Resource
    private FileUsageOrphanMapper fileUsageOrphanMapper;

    @Resource
    private StorageSnapshotService storageSnapshotService;

    @Override
    public MeteringBillRespVO getBill(String period) {
        YearMonth month = parsePeriod(period);
        LocalDateTime from = month.atDay(1).atStartOfDay();
        LocalDateTime to = month.plusMonths(1).atDay(1).atStartOfDay();

        MeteringBillRespVO result = new MeteringBillRespVO();
        result.setPeriod(month.toString());
        result.setPeriodFrom(from);
        result.setPeriodTo(to);

        // 🔴 六行，顺序与 §1.9 第三步那张表一致（TOKEN 是那张表之外的第六项）。
        //    一行不会因为「本期没用量」而消失，理由见 MeteringBillRespVO#lines 的注释
        List<MeteringBillLineVO> lines = new ArrayList<>(6);
        StorageSnapshotDO snapshot = storageSnapshotService.getSnapshot(month.toString());
        lines.add(buildStorageLine(snapshot, month));
        lines.add(buildUsageLine(ResourceTypeEnum.TRAFFIC_OUT_GB,
                fileUsageLogMapper.selectOutTrafficGroups(from, to)));
        lines.add(buildUsageLine(ResourceTypeEnum.TRAFFIC_IN_GB,
                fileUsageLogMapper.selectInTrafficGroups(from, to)));
        lines.add(buildUsageLine(ResourceTypeEnum.CONVERT_COUNT,
                fileUsageLogMapper.selectConvertGroups(from, to)));
        lines.add(buildUsageLine(ResourceTypeEnum.OCR_COUNT,
                fileUsageLogMapper.selectOcrGroups(from, to)));
        lines.add(buildTokenLine());
        result.setLines(lines);

        result.setStorage(toSelfCheck(snapshot, month));
        fillOrphan(result, from, to);
        fillAllocation(result);
        result.setExcludedNotes(EXCLUDED_NOTES);
        fillTotal(result, lines);
        return result;
    }

    @Override
    public BillDiff getBillDiff(String period) {
        YearMonth month = parsePeriod(period);
        LocalDateTime from = month.atDay(1).atStartOfDay();
        LocalDateTime to = month.plusMonths(1).atDay(1).atStartOfDay();
        List<FileUsageLogDO> rows = fileUsageLogMapper.selectListForBillDiff(from, to, MAX_DIFF_ROWS);
        long total = orZero(fileUsageLogMapper.selectCountForBillDiff(from, to));
        return new BillDiff(rows, total, total > rows.size());
    }

    // ==========================================================================================
    // 逐行装配
    // ==========================================================================================

    /**
     * 存储量那一行
     *
     * <p>🔴 单位刻意写成 {@code GB·月} 而不是 {@code ResourceTypeEnum#getUnit()} 给的 {@code GB}：
     * 配额闸关心的是「此刻占了多少 GB」，账单关心的是「这个月平均占了多少 GB」，
     * 两者单位不同。写 {@code GB} 的话，客户会拿它与自己 OSS 账单上的
     * 「标准存储 容量 GB·月」对不上 —— 而那一份是他唯一信的东西。
     */
    private MeteringBillLineVO buildStorageLine(StorageSnapshotDO snapshot, YearMonth month) {
        MeteringBillLineVO line = new MeteringBillLineVO();
        line.setResourceType(ResourceTypeEnum.STORAGE_GB.getResourceType());
        line.setName(ResourceTypeEnum.STORAGE_GB.getDescription());
        line.setUnit("GB·月");
        line.setSource(SOURCE_STORAGE_SNAPSHOT);
        // 存储量由每日 Job 采样积分，服务端自己数的，没有「对账前 / 对账后」之分
        line.setReconciled(true);
        line.setReconciledRatio(null);
        // 🔴 先给个空表再走下面的分支：priceSnapshots 在 VO 上标的是 REQUIRED，
        //    而「本月没有快照行」那一条早退分支原先没设它，于是序列化出 null ——
        //    前端拿到的是 `null` 而不是 `[]`，类型声明与实际值不一致。
        //    页面上看不出来（模板处处用了 `?.`），但任何一个照着 VO 写的调用方都会踩
        line.setPriceSnapshots(List.of());

        if (snapshot == null) {
            // 🔴 这一支不能出 0：见下面 note 里那句话
            line.setPriced(false);
            line.setNote("本月没有快照行。StorageSnapshotJob 从未跑过（infra_job 里插一行不会让它跑起来，"
                    + "要靠 JobSchedulerSyncRunner 建触发器），或本租户本月一次都没采到。"
                    + "存储费算不出来 —— 不能按 0 出账。");
            return line;
        }

        BigDecimal gbMonth = plain(orZero(snapshot.getTotalGbMonth()));
        line.setQuantity(gbMonth);
        line.setBilledQuantity(gbMonth);

        int sampled = orZero(snapshot.getSampledDays());
        int daysInMonth = month.lengthOfMonth();
        MeteringPriceSnapshot price = MeteringPriceSnapshot.parse(snapshot.getPriceSnapshot());
        MeteringBillPriceVO group = new MeteringBillPriceVO();
        group.setMeterKind(null);
        group.setMeterKindName("每日采样积分");
        group.setRowCount((long) sampled);
        group.setQuantity(gbMonth);
        if (price != null) {
            group.setPricePerUnit(price.pricePerUnit());
            group.setPriceUnit("元 / GB·月");
            group.setQuotaId(price.quotaId());
            group.setAmount(amount(gbMonth, price.pricePerUnit()));
            line.setPriced(true);
            line.setPricePerUnit(price.pricePerUnit());
            line.setAmount(group.getAmount());
        } else {
            line.setPriced(false);
        }
        line.setPriceSnapshots(List.of(group));

        StringBuilder note = new StringBuilder();
        if (sampled < daysInMonth) {
            note.append(StrUtil.format("已采样 {}/{} 天，缺 {} 天。", sampled, daysInMonth, daysInMonth - sampled));
            note.append("GB·月 是「SUM(每日 GB) ÷ 当月天数」逐日累加出来的，缺的那些天在分子里是空的，");
            note.append(StrUtil.format("本项因此偏低约 {}/{}。出账前必须补跑或按比例折算，不能当成 0 存储。",
                    daysInMonth - sampled, daysInMonth));
        } else {
            note.append(StrUtil.format("已采样 {}/{} 天，齐全。GB·月 = SUM(每日 GB) ÷ {}。",
                    sampled, daysInMonth, daysInMonth));
        }
        note.append("「最后一次采样时的字节数与文件数」仅供趋势对比，不参与计费 —— ");
        note.append("拿它计费的话，1 号传 1 TB、30 号删掉就一分钱不收了。");
        if (price == null) {
            note.append("本月没有单价快照（配额行未配 price_per_unit、已停用、或没有模板行），");
            note.append("用量照列、金额留空。");
        }
        line.setNote(note.toString());
        return line;
    }

    /**
     * 流量 / 转换 / OCR 四类维度的通用装配
     *
     * <p>四类共用一段代码是刻意的：它们的差别只有两处 ——
     * 「用量取哪一列」与「出账以哪个字节列为准」，两处都收敛在
     * {@link #rawQuantityOf} 与 {@link #rawBilledOf} 里，
     * 而这两个方法的判据必须与 {@code ResourceTypeEnum#billingDimensionOf}
     * 和 {@code FileUsageLogMapper} 那四条 {@code @Select} 完全一致。
     */
    private MeteringBillLineVO buildUsageLine(ResourceTypeEnum type, List<UsageBillGroup> groups) {
        MeteringBillLineVO line = new MeteringBillLineVO();
        line.setResourceType(type.getResourceType());
        line.setName(type.getDescription());
        line.setUnit(type.getUnit());
        line.setSource(SOURCE_USAGE_LOG);

        long totalRaw = 0L;
        long totalBilledRaw = 0L;
        long settledRaw = 0L;
        BigDecimal amount = BigDecimal.ZERO;
        boolean allPriced = true;
        long unpricedBilledRaw = 0L;
        BigDecimal pricedBilled = BigDecimal.ZERO;
        List<MeteringBillPriceVO> snapshots = new ArrayList<>(groups.size());
        List<BigDecimal> distinctPrices = new ArrayList<>(groups.size());

        for (UsageBillGroup group : groups) {
            long raw = rawQuantityOf(type, group);
            long billedRaw = rawBilledOf(type, group);
            totalRaw += raw;
            totalBilledRaw += billedRaw;
            // 🔴 「已确认」= 这一组的计量方式不需要对账。RELAY 是服务端自己量的，当场就准，
            //    与 RECONCILED 一样算已确认；只有 INTENT 是签发那一刻的登记值（暂估）
            boolean settled = !FileUsageMeterKindEnum.INTENT.getMeterKind().equals(group.getMeterKind());
            if (settled) {
                settledRaw += billedRaw;
            }

            BigDecimal billed = toUnits(type, billedRaw);
            MeteringPriceSnapshot price = MeteringPriceSnapshot.parse(group.getPriceSnapshot());
            MeteringBillPriceVO item = new MeteringBillPriceVO();
            item.setMeterKind(group.getMeterKind());
            item.setMeterKindName(meterKindName(group.getMeterKind()));
            item.setRowCount(group.getRowCount());
            item.setQuantity(plain(billed));
            if (price != null) {
                item.setPricePerUnit(price.pricePerUnit());
                item.setPriceUnit("元 / " + StrUtil.blankToDefault(price.unit(), type.getUnit()));
                item.setQuotaId(price.quotaId());
                item.setAmount(amount(billed, price.pricePerUnit()));
                amount = amount.add(item.getAmount());
                pricedBilled = pricedBilled.add(billed);
                if (distinctPrice(distinctPrices, price.pricePerUnit())) {
                    distinctPrices.add(price.pricePerUnit());
                }
            } else {
                allPriced = false;
                unpricedBilledRaw += billedRaw;
            }
            snapshots.add(item);
        }

        BigDecimal quantity = toUnits(type, totalRaw);
        BigDecimal billedQuantity = toUnits(type, totalBilledRaw);
        line.setQuantity(plain(quantity));
        line.setBilledQuantity(plain(billedQuantity));
        line.setPriceSnapshots(snapshots);

        // 已对账占比：按【用量】加权，不是按行数 —— 判据 5 说的「RECONCILED 比例 ≥ 95%」
        // 指的是字节比例。「1000 条里对上 980 条」与「213.7 GB 里对上 209 GB」是两回事
        if (totalBilledRaw > 0) {
            line.setReconciledRatio(BigDecimal.valueOf(settledRaw)
                    .divide(BigDecimal.valueOf(totalBilledRaw), RATIO_SCALE, RoundingMode.HALF_UP));
            // 🔴 用【整数】判等而不是拿四舍五入后的比例比 1：0.99996 会被舍成 1.0000，
            //    于是一行还差 1 KB 没对账的流量被标成「已对账」——
            //    而 [已对账] / [暂估] 这个标记正是客户决定要不要按它付款的依据
            line.setReconciled(settledRaw == totalBilledRaw);
        } else {
            // 本期一行都没有：没有待对账的东西，如实标「已对账」，比例留空（0/0 无意义）
            line.setReconciledRatio(null);
            line.setReconciled(true);
        }

        if (allPriced) {
            line.setPriced(true);
            line.setAmount(amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP));
            // 只有一个价时原样给出，避免「金额 ÷ 用量」反算出来的等效单价
            // 在小数点后第 6 位与快照差一个 1 —— 那会让客户以为我们偷偷改过价
            line.setPricePerUnit(distinctPrices.size() == 1
                    ? distinctPrices.get(0)
                    : equivalentPrice(line.getAmount(), pricedBilled));
        } else {
            line.setPriced(false);
            // ⚠️ 这里给的是【有价那部分】的等效单价，仅供运维判断「配上去大概是多少」，
            //    不是本行的单价 —— 本行 amount 为 null，界面上不能把它显示成价格
            line.setPricePerUnit(equivalentPrice(
                    amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP), pricedBilled));
        }
        line.setNote(buildUsageNote(type, line, allPriced, unpricedBilledRaw));
        return line;
    }

    /**
     * AI Token 那一行 —— 🔴 <b>只有声明，没有数</b>
     *
     * <p>数在 {@code agent_usage_log} 里，而依赖方向是 agent → infra，本模块读不到那张表。
     * 前端另调 {@code /agent/usage/summary} 补齐 {@code quantity} 与 {@code amount}，
     * 并把「合计不含 token」显示出来（{@code totalComplete} 在 MVP 阶段恒为 false，
     * 正是为了让这句话常驻）。
     *
     * <p>🔴 刻意<b>不</b>退而求其次去加 {@code infra_file_usage_log.token_used}：
     * 那一列是<b>参考值</b>（OCR 那类调用顺手记的），与 {@code agent_usage_log}
     * 记的是同一批调用。加起来的表现是账单上的 token 数是真实值的两倍，
     * 而客户手上那份厂商账单只对得上其中一份 —— 我们没法解释另一份是什么。
     */
    private MeteringBillLineVO buildTokenLine() {
        MeteringBillLineVO line = new MeteringBillLineVO();
        line.setResourceType(ResourceTypeEnum.TOKEN.getResourceType());
        line.setName(ResourceTypeEnum.TOKEN.getDescription());
        line.setUnit(ResourceTypeEnum.TOKEN.getUnit());
        line.setSource(SOURCE_AGENT_USAGE_LOG);
        line.setQuantity(null);
        line.setBilledQuantity(null);
        line.setReconciledRatio(null);
        // 厂商回传的 token 数就是权威值，没有「暂估」这一说
        line.setReconciled(true);
        // 🔴 null 而不是 false：这一项【有】定价，只是定价不由本模块掌握
        line.setPriced(null);
        line.setPriceSnapshots(List.of());
        line.setQueryPath(TOKEN_QUERY_PATH);
        line.setNote("数值在 agent_usage_log 里，本模块读不到（依赖方向是 agent → infra）。"
                + "请用本行的自助查询取数后并入合计。MVP 阶段只用 M0（零 AI 成稿），"
                + "所以这一项预期是 0 token / ¥0 —— 但必须能自己查到那个 0，"
                + "看不到证据的 0 与「没统计」是一样的。");
        return line;
    }

    // ==========================================================================================
    // 口径：维度 → 用哪一列
    // ==========================================================================================

    /**
     * 一个分组的用量（原始单位：字节 / 次 / 页）
     *
     * <p>🔴 对 {@link ResourceTypeEnum} 做<b>穷尽</b> switch，另外三个维度直接抛：
     * 它们是编程错误（存储走 {@link #buildStorageLine}、TOKEN 走 {@link #buildTokenLine}、
     * FILE_COUNT 压根不出账单行），必须响。返回 0 的话，一个错误的调用会得到一行
     * 「用量 0、金额 ¥0」的账单，看起来完全正常。
     */
    private long rawQuantityOf(ResourceTypeEnum type, UsageBillGroup group) {
        return switch (type) {
            // 流量按字节（§1.9 第三步：单位 GB，采集点是 bytes / actual_bytes）
            case TRAFFIC_OUT_GB, TRAFFIC_IN_GB -> orZero(group.getRowBytes());
            // 转换按【次】不按字节：LibreOffice / Gotenberg 是 CPU 密集型，
            // 100 页转一次的成本远高于 1 页转 100 次
            case CONVERT_COUNT -> orZero(group.getRowCount());
            // OCR 按【页】：成本主要在页数上，且含 token 成本
            case OCR_COUNT -> orZero(group.getPageCount());
            case STORAGE_GB, TOKEN, FILE_COUNT -> throw new IllegalArgumentException(
                    "维度 " + type + " 不从 infra_file_usage_log 出账单行");
        };
    }

    /**
     * 一个分组<b>计入金额</b>的用量（原始单位）
     *
     * <p>🔴 只有下行流量分「对账前 / 对账后」：{@code RECONCILED} 组读 {@code actual_bytes}
     * （对象存储访问日志回填的权威值），其余组读 {@code bytes}。
     * 这正是 §1.9 第三步之二那句「出账以对账后为准」的落地，也是 D10 ⑤ 要求的
     * 「两个数都要能看到」里的第二个。
     *
     * <p>⚠️ 上行流量<b>不</b>走这一支：它的三条路径（过堆、秒传、直传确认）一律记 RELAY，
     * 是服务端自己核实出来的字节数，压根不进对账 Job 的捞取范围
     * （{@code FileUsageMeterKindEnum#needsReconcile} 只对 INTENT 为真）。
     */
    private long rawBilledOf(ResourceTypeEnum type, UsageBillGroup group) {
        long raw = rawQuantityOf(type, group);
        if (type != ResourceTypeEnum.TRAFFIC_OUT_GB) {
            return raw;
        }
        return FileUsageMeterKindEnum.RECONCILED.getMeterKind().equals(group.getMeterKind())
                ? orZero(group.getActualBytes()) : raw;
    }

    /** 原始量 → 展示单位（字节换算成 GB，其余原样） */
    private BigDecimal toUnits(ResourceTypeEnum type, long raw) {
        if (!type.isByteDenominated()) {
            return BigDecimal.valueOf(raw);
        }
        return BigDecimal.valueOf(raw).divide(BYTES_PER_GB, GB_SCALE, RoundingMode.HALF_UP);
    }

    /** 用量 × 单价，2 位四舍五入。🔴 <b>逐分组</b>舍入再相加，见 {@link #amount} 的调用处 */
    private static BigDecimal amount(BigDecimal quantity, BigDecimal pricePerUnit) {
        return quantity.multiply(pricePerUnit).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 等效单价 = 金额 ÷ 用量
     *
     * <p>⚠️ 只在「一个维度横跨多个单价」时才有意义（月中改过价）。
     * 用量为 0 时返回 {@code null} —— 0 除不出单价，而写 0 会让界面显示成「单价 ¥0」，
     * 与「明确定价为免费」撞在一起。
     */
    private static BigDecimal equivalentPrice(BigDecimal amount, BigDecimal quantity) {
        if (amount == null || quantity == null || quantity.signum() == 0) {
            return null;
        }
        return amount.divide(quantity, PRICE_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 这个单价在清单里<b>还没有</b>出现过（即「它是新的一档价」）
     *
     * <p>🔴 用 {@code compareTo} 而不是 {@code List#contains}：{@code BigDecimal#equals}
     * 连标度一起比，{@code 0.5} 与 {@code 0.50} 不相等。用 contains 的话，
     * 一次「从 decimal(12,6) 读出来标度是 6、从别处拿到的标度是 2」的差别
     * 会让同一个价在清单里出现两次，于是 {@code distinctPrices.size() == 1} 那条判断失效，
     * 界面显示的是反算出来的等效单价而不是快照里那个原值 ——
     * 客户看到 0.500001 会以为我们偷偷改过价。
     */
    private static boolean distinctPrice(List<BigDecimal> seen, BigDecimal price) {
        for (BigDecimal item : seen) {
            if (item.compareTo(price) == 0) {
                return false;
            }
        }
        return true;
    }

    private static String meterKindName(String meterKind) {
        FileUsageMeterKindEnum item = FileUsageMeterKindEnum.of(meterKind);
        // 🔴 认不出来时原样回显而不是兜底成「签发意图」：兜底会把一个脏值伪装成一个合法语义，
        //    而这一栏是客户判断「这笔钱是估算的还是确认的」的唯一依据
        return item != null ? item.getDescription() : meterKind;
    }

    private String buildUsageNote(ResourceTypeEnum type, MeteringBillLineVO line,
                                  boolean allPriced, long unpricedBilledRaw) {
        StringBuilder note = new StringBuilder();
        BigDecimal ratio = line.getReconciledRatio();
        if (ratio == null) {
            note.append("本期没有用量。");
        } else if (type == ResourceTypeEnum.TRAFFIC_OUT_GB) {
            note.append(StrUtil.format("记到 {} {}，出账按 {} {}（已对账的部分以对象存储日志回填的字节为准）。",
                    line.getQuantity(), type.getUnit(), line.getBilledQuantity(), type.getUnit()));
            note.append(StrUtil.format("已对账 {}%。", percent(ratio)));
            if (!Boolean.TRUE.equals(line.getReconciled())) {
                note.append("未对账的部分是签发那一刻的登记值（暂估）。T+1 对账意味着今天的行必然还是暂估的，");
                note.append("这是正常的；但 T-2 日之前的行若长期低于 95%（判据 5），");
                note.append("说明对象存储日志没拿到 —— 那一批行会被回填成 0 且【不可逆】，");
                note.append("要立刻查 FileAccessLogSource 那一侧。");
            }
        } else {
            note.append("本项由服务端自己计数（上行是 HEAD / CountingInputStream，转换与 OCR 是调用次数），");
            note.append("不存在「对账前 / 对账后」之分，占比应当是 100%。");
            if (!Boolean.TRUE.equals(line.getReconciled())) {
                note.append(StrUtil.format("现在是 {}%，低于 100% 说明有行被记成了 INTENT —— "
                        + "那是埋点写错了：一个服务端自己量出来的数不该标成暂估。", percent(ratio)));
            }
        }
        if (!allPriced) {
            note.append(StrUtil.format("其中 {} {} 没有单价快照（配额行未配 price_per_unit、已停用、或没有模板行），",
                    plain(toUnits(type, unpricedBilledRaw)), type.getUnit()));
            note.append("本行不出金额：一个部分和会被当成全额付款，差额要到月底才发现。");
            note.append("已经写下去的行补不了价（price_snapshot 一旦落库永不修改，事后补等于伪造当时的单价），");
            note.append("要做的是在下个账期开始前把配额配好。");
        }
        return note.toString();
    }

    /** 0.9820 → {@code "98.2"} */
    private static String percent(BigDecimal ratio) {
        return ratio.movePointRight(2).stripTrailingZeros().toPlainString();
    }

    /**
     * 用量的展示形态：去掉尾随的 0
     *
     * <p>🔴 只去 0，<b>不做任何舍入</b> —— 账单上的量必须与算金额时用的那个数逐位相同，
     * 否则「用量 × 单价 = 金额」这条手工核算（D10 ③）当场对不上。
     *
     * <p>⚠️ 存在的理由很实在：{@link #toUnits} 按 6 位小数除，于是 0 字节会得到
     * {@code 0.000000}、213.7 GB 会得到 {@code 213.700000}。这两个数直接印在账单上，
     * 客户第一反应是「这个系统是不是只会算到这么粗」。
     */
    private static BigDecimal plain(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.signum() == 0) {
            return BigDecimal.ZERO.setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY);
        }
        BigDecimal stripped = value.stripTrailingZeros();
        // stripTrailingZeros 对 100 这类值会得到 scale = -2（1E+2），序列化出来是科学计数法
        return stripped.scale() < 0 ? stripped.setScale(0, RoundingMode.UNNECESSARY) : stripped;
    }

    // ==========================================================================================
    // 页面其余部分
    // ==========================================================================================

    private MeteringBillRespVO.StorageSelfCheck toSelfCheck(StorageSnapshotDO snapshot, YearMonth month) {
        MeteringBillRespVO.StorageSelfCheck check = new MeteringBillRespVO.StorageSelfCheck();
        check.setDaysInMonth(month.lengthOfMonth());
        check.setExists(snapshot != null);
        if (snapshot != null) {
            check.setSampledDays(snapshot.getSampledDays());
            check.setLastSampledDate(snapshot.getLastSampledDate());
            check.setTotalBytes(snapshot.getTotalBytes());
            check.setFileCount(snapshot.getFileCount());
            check.setTotalGbMonth(snapshot.getTotalGbMonth());
        }
        return check;
    }

    /**
     * 孤儿访问日志告警
     *
     * <p>🔴 <b>永远不折进金额</b>。这些行的含义是「有人在用不是我们签发的 URL 访问桶」，
     * 把它算成流量费等于向客户收取一次可能的入侵 —— 而客户看到的只是一笔说不清来源的钱。
     * 它在页面上是一行告警，不是一行账单。
     */
    private void fillOrphan(MeteringBillRespVO result, LocalDateTime from, LocalDateTime to) {
        // 🔴 租户条件必须显式传：FileUsageOrphanDO 标了 @TenantIgnore（与另两张计量表相反），
        //    插件不补。Mapper 里那条 (tenant_id = ? OR tenant_id IS NULL) 也是手写的 ——
        //    「归不到任何租户的可疑访问」正是本机构最该看见的那一类
        long count = fileUsageOrphanMapper.selectCountInPeriod(
                from.toLocalDate(), to.toLocalDate(), TenantContextHolder.getRequiredTenantId());
        result.setOrphanCount(count);
        result.setOrphanNote(count == 0
                ? "本期没有关联不回计量流水的对象存储访问。"
                : StrUtil.format("本期有 {} 条访问日志关联不回计量流水（presign_id 缺失或对不上任何一行签发）。"
                        + "这是安全告警，不是账单：它意味着有人在用不是我们签发的 URL 访问桶"
                        + "（公开桶、桶策略被改过、或签名 URL 被永久化）。不计入金额。", count));
    }

    /**
     * 两个分摊按钮为什么点不动
     *
     * <p>🔴 不可用就<b>说清楚为什么</b>，不要渲染成一个点了没反应的按钮 ——
     * 那是 §11.14.1 与 I6-f 共同的那条纪律：「关掉的功能要自己说清楚关掉了」。
     * 理由放在后端而不是前端硬编码：口径变了（例如 I31 归档补齐了 {@code biz_id}）
     * 只改一处，前端不必跟着发版。
     */
    private void fillAllocation(MeteringBillRespVO result) {
        result.setProjectAllocationBlockReason("按项目分摊需要 biz_id 归因，而中转下载那条路由是匿名的"
                + "（服务端无从知道这次下载属于哪个项目），存量文件的 biz_id 也是空的。"
                + "编一个归因会把「一次公章图的渲染」记到某个随机的项目头上 —— 宁可如实不提供。");
        result.setDeptAllocationBlockReason("部门归因列 infra_storage_snapshot.by_dept 尚未开始回填"
                + "（它需要上传埋点齐全，而 infra_file 上没有部门）。"
                + "拿「现有文件里能查到部门的那部分」先出一份拆分，会得到一份看起来完整、"
                + "实际上漏掉全部存量文件的表 —— 而信创客户正是拿它做内部结算的。");
    }

    /**
     * 合计与「哪些行算不出金额」
     */
    private void fillTotal(MeteringBillRespVO result, List<MeteringBillLineVO> lines) {
        BigDecimal total = BigDecimal.ZERO;
        List<String> incomplete = new ArrayList<>(2);
        for (MeteringBillLineVO line : lines) {
            if (line.getAmount() != null) {
                total = total.add(line.getAmount());
                continue;
            }
            incomplete.add(StrUtil.format("{}：{}", line.getName(), incompleteReason(line)));
        }
        result.setTotalAmount(total.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP));
        result.setIncompleteLines(incomplete);
        result.setTotalComplete(incomplete.isEmpty());
    }

    private String incompleteReason(MeteringBillLineVO line) {
        if (line.getQueryPath() != null) {
            return "数值不在本模块，请用该行的自助查询取数后并入合计";
        }
        if (line.getQuantity() == null) {
            return "本期没有数据（快照行缺失），算不出金额";
        }
        return StrUtil.format("用量 {} {} 照列，但没有可用的单价快照，金额留空",
                line.getQuantity(), line.getUnit());
    }

    /**
     * 刻意<b>不</b>作为账单行的维度
     *
     * <p>🔴 用 {@code List.of} 建成常量而不是每次现拼：这两段话是<b>口径说明</b>，
     * 改它等于改计费口径，应该走一次评审，而不是在某次重构里被顺手改掉。
     */
    private static final List<String> EXCLUDED_NOTES = List.of(
            "文件数（FILE_COUNT）不出账单行：它是「防单租户把对象存储的 list 操作拖垮」的防护上限，"
                    + "不是一项收费。当前值在配额页看。",
            "导出（EXPORT）不出账单行：§1.9 第三步那张计量口径表只给了 5 个维度，"
                    + "下行流量的采集点写死是 action IN ('DOWNLOAD','PREVIEW')，EXPORT 不在里面。"
                    + "报告真正发给委托方的那一次传输走 presign-get 或过堆下载，两者都记 DOWNLOAD，"
                    + "那一行才是下行流量。所以「导出了 20 份报告」在账单上体现为 "
                    + "20 行 EXPORT（可数、可查、不计费）+ 若干行 DOWNLOAD + 存储量里多出的产物字节。"
                    + "按份收费是商业模式（§1.9 第六步结论 1），不是计量维度。");

    /**
     * 账期解析
     *
     * <p>🔴 两个都不兜底：格式不对抛错、晚于当月也抛错，理由见那两个错误码的注释。
     * 一句话概括 —— 账单是一个<b>指代明确</b>的东西，任何静默的兜底都会让
     * 「我看的是哪个月」这件事变得不确定，而对账时没人会去核对表头。
     */
    private YearMonth parsePeriod(String period) {
        YearMonth month;
        try {
            month = YearMonth.parse(StrUtil.trimToEmpty(period));
        } catch (DateTimeParseException e) {
            throw exception(METERING_PERIOD_INVALID, period);
        }
        if (month.isAfter(YearMonth.now())) {
            throw exception(METERING_PERIOD_NOT_STARTED, period);
        }
        return month;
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
