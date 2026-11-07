package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageOrphanDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageOrphanMapper;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@link FileUsageReconcileService} 的实现
 *
 * <h3>🔴 它只通过 {@link FileUsageLogService} 碰计量流水，不注入 Mapper</h3>
 * {@code MeteringAppendOnlyGuardTest} 把 {@code FileUsageLogMapper} 的引用面收成了一份白名单，
 * 而那条守卫的报错信息自己写着「要写就走对应的 Service」。对账是全仓唯一被允许改这两列的地方，
 * 恰恰因为它是最该被守住的口子 —— 如果连它都直接注入 Mapper，
 * 那份白名单就多一项、而「只有一个写入入口」这句话就少一分分量。
 *
 * <h3>⚠️ 孤儿行是这张类里唯一<b>新增</b>数据的地方，两个上界都是刻意的</h3>
 * <ul>
 *   <li><b>按自然键去重</b>：对账 Job 对意图行是幂等的（UPDATE 带 {@code meter_kind='INTENT'}），
 *       但对孤儿行不是 —— 补跑一次就多插一批，而多出来的行长得与真告警一模一样。</li>
 *   <li><b>每天 {@value #MAX_ORPHAN_ROWS_PER_DAY} 行的硬上界</b>：桶被公开读时这张表一天能有几十万行，
 *       而告警的价值在「有一个不是我们签发的 URL 在访问桶」这一句，不在行数。
 *       超出上界的<b>只是不落库</b>，摘要里 {@code orphanOverCap} 照样有数、照样 WARN。</li>
 * </ul>
 *
 * @author 走进新时代
 */
@Slf4j
@Service
public class FileUsageReconcileServiceImpl implements FileUsageReconcileService {

    /**
     * 每天最多往孤儿表里落多少行
     *
     * <p>🔴 这个数不是为了省空间，是为了让「桶被公开读」这件事<b>以一条 WARN 的形式</b>出现，
     * 而不是以「一张 40 万行的表」的形式出现 —— 后者会被下一个人当成脏数据清掉，
     * 连同告警一起。真实的可疑访问在健康部署里是 0 行，1000 已经远远超出「正常波动」。
     */
    static final int MAX_ORPHAN_ROWS_PER_DAY = 1000;

    /** 按 presign 号反查流水时的分批大小 —— 一次 IN 几万个号会把 SQL 撑爆 */
    private static final int PRESIGN_LOOKUP_BATCH = 500;

    /**
     * 按 object_key 反查 {@code infra_file} 的分批大小
     *
     * <p>⚠️ {@code path} 上<b>没有索引</b>，每一批都是一次全表扫（见
     * {@link FileMapper#selectListByPaths}）。所以这一步刻意放在<b>去重与限流之后</b>：
     * 只为真要落库的那 ≤ {@value #MAX_ORPHAN_ROWS_PER_DAY} 行做，
     * 不为几十万个候选做
     */
    private static final int TENANT_LOOKUP_BATCH = 500;

    /** 「同一个号被用了多次」那条 WARN 里最多列几个号，避免一行日志几万字 */
    private static final int REUSED_IDS_IN_WARN = 5;

    /** {@code raw_line} 的落库长度上限，与 DDL 上的 {@code varchar(2000)} 对齐 */
    private static final int RAW_LINE_MAX = 2000;

    /**
     * 自然键的分隔符
     *
     * <p>🔴 用 {@code \u0001} 而不是 {@code |} 或 {@code :}：object_key 是用户文件名派生出来的，
     * 里面什么字符都可能有。用一个不会出现在文件名里的控制字符，
     * 才能保证「两个不同的键拼出同一个字符串」这件事不会发生 ——
     * 而它一旦发生，表现是<b>两条不同的告警被当成重复丢掉一条</b>
     */
    private static final char KEY_SEP = '\u0001';

    @Resource
    private FileAccessLogSource fileAccessLogSource;

    @Resource
    private FileUsageLogService fileUsageLogService;

    @Resource
    private FileUsageOrphanMapper fileUsageOrphanMapper;

    @Resource
    private FileMapper fileMapper;

    @Override
    public ReconcileResult reconcileDay(LocalDate day) {
        Assert.notNull(day, "对账日不能为空");

        ReconcileResult result = new ReconcileResult();
        result.setDay(day);
        // 🔴 先按 1.0 放好：intentRows 为 0 时「没什么要对的」= 完成了，见 ReconcileResult#reconciledRate
        result.setReconciledRate(1.0D);

        FileAccessLogSource.Pull pull = fileAccessLogSource.pull(day);
        if (!pull.available()) {
            // §1.9 第三步之二 ⑤：拿不到日志就一行都不动，意图行保持 INTENT、账单标「暂估」。
            // 🔴 这一支刻意提前 return，不继续往下走 —— 往下走的每一步都会把
            //    「日志里没有」当成「确认没发生」，而那一次回填是不可逆的
            result.setAvailable(false);
            result.setReason(pull.reason());
            log.warn("[reconcileDay][{} 拿不到访问日志，当天的意图行原样保持 INTENT、账单按意图值标「暂估」。"
                    + "原因：{}]", day, pull.reason());
            return result;
        }
        result.setAvailable(true);

        List<FileAccessLogSource.Entry> entries = pull.entries();
        result.setLogEntries(entries.size());

        // ===== 1. 把日志按 presign_id 归并 =====
        Map<String, Long> bytesById = new HashMap<>();
        Map<String, Integer> hitsById = new HashMap<>();
        Set<String> idsInLog = new HashSet<>();
        List<FileAccessLogSource.Entry> noIdEntries = new ArrayList<>();
        for (FileAccessLogSource.Entry entry : entries) {
            String presignId = entry.presignId();
            if (StrUtil.isBlank(presignId)) {
                // §1.9 第三步之二 ④：没有号的日志行是孤儿，而且是「最值得看」的那一类
                noIdEntries.add(entry);
                continue;
            }
            // 🔴 非 2xx 的号也要记进 idsInLog：403 打在我们自己签发的 URL 上不是孤儿，
            //    只是这一次一个字节都没发出去。漏了它，一批过期 URL 会被整批当成
            //    「有人在用不是我们签发的地址访问桶」—— 那是把噪音当告警，告警就废了
            idsInLog.add(presignId);
            if (!entry.isBillable()) {
                result.setNonBillableHits(result.getNonBillableHits() + 1);
                continue;
            }
            bytesById.merge(presignId, entry.bytes(), Long::sum);
            hitsById.merge(presignId, 1, Integer::sum);
        }

        // ===== 2. 逐条回填当天的意图行 =====
        Set<String> todayIds = reconcileIntentRows(day, bytesById, hitsById, idsInLog, result);

        // ===== 3. 日志里带了号、但当天意图行里没有的号 =====
        Set<String> unknownIds = findUnknownPresignIds(idsInLog, todayIds, result);

        // ===== 4. 落孤儿行 =====
        List<Candidate> candidates = collectOrphanCandidates(entries, noIdEntries, unknownIds);
        result.setOrphanCandidates(candidates.size());
        insertOrphans(day, candidates, result);
        warnOrphans(day, result);

        log.info("[reconcileDay][{} 对账完成：日志 {} 条、意图行 {} 条、回填 {} 条（其中清零 {} 条、"
                        + "日志里没有 {} 条）、完成率 {}]",
                day, result.getLogEntries(), result.getIntentRows(), result.getReconciled(),
                result.getZeroed(), result.getUnmatched(), String.format("%.4f", result.getReconciledRate()));
        return result;
    }

    /**
     * 回填当天的意图行
     *
     * <p>🔴 逐行 UPDATE 而不是批量：摘要要能分开数「改动了 / 没改动 / 失败了」三种结果，
     * 而一条 {@code WHERE id IN (...)} 只给一个总数。量真的上去了再改成
     * 「按 actual_bytes 分组批量」，那时 {@code notChanged} 会退化成
     * {@code intentRows - reconciled - failed}（它现在也恒等于这个式子）。
     *
     * @return 当天意图行里出现过的 presign 号，给第 3 步用来把「别的日子签发的」摘出去
     */
    private Set<String> reconcileIntentRows(LocalDate day, Map<String, Long> bytesById,
                                            Map<String, Integer> hitsById, Set<String> idsInLog,
                                            ReconcileResult result) {
        List<FileUsageLogDO> intentRows = fileUsageLogService.listIntentForReconcile(day);
        result.setIntentRows(intentRows.size());

        Set<String> todayIds = new HashSet<>();
        List<String> reusedIds = new ArrayList<>();
        long totalBytes = 0L;
        for (FileUsageLogDO row : intentRows) {
            String presignId = row.getPresignId();
            todayIds.add(presignId);
            // 🔴 日志里没有这一号 → 按 0 回填（测试 #35 ③「签发了但没人下载」）。
            //    保留意图值等于按文件总大小收钱，而「签了 20 个 URL 只点开 3 个」是常态
            long actual = bytesById.getOrDefault(presignId, 0L);
            boolean changed;
            try {
                changed = fileUsageLogService.reconcileActualBytes(row.getId(), actual);
            } catch (RuntimeException ex) {
                result.setFailed(result.getFailed() + 1);
                if (result.getFailed() == 1) {
                    log.error("[reconcileIntentRows][{} 的流水行({}) 回填失败，已跳过并继续其余行]",
                            day, row.getId(), ex);
                }
                continue;
            }
            if (!changed) {
                // 并发或补跑：这一行已经不是 INTENT 了。🔴 不是错误，别重试
                result.setNotChanged(result.getNotChanged() + 1);
                continue;
            }
            result.setReconciled(result.getReconciled() + 1);
            totalBytes += actual;
            if (actual == 0L) {
                result.setZeroed(result.getZeroed() + 1);
                if (!idsInLog.contains(presignId)) {
                    result.setUnmatched(result.getUnmatched() + 1);
                }
            }
            Integer hits = hitsById.get(presignId);
            if (hits != null && hits > 1) {
                result.setReused(result.getReused() + 1);
                if (reusedIds.size() < REUSED_IDS_IN_WARN) {
                    reusedIds.add(presignId);
                }
            }
        }
        result.setReconciledBytes(totalBytes);
        if (result.getIntentRows() > 0) {
            result.setReconciledRate((double) result.getReconciled() / result.getIntentRows());
        }
        warnReuse(day, result.getReused(), reusedIds);
        return todayIds;
    }

    /**
     * 找出「日志里有、但全表查不到」的 presign 号 —— 只有这一类才是真孤儿
     *
     * <p>🔴 这一步是 {@code infra_file_usage_orphan} <b>能不能当安全告警用</b>的关键。
     * 日志里的号不在当天意图行里，有三种可能：① 我们从来没签发过（真告警）；
     * ② 是<b>别的日子</b>签发的（跨天的下载，正常）；③ <b>已经对过账</b>了（补跑，正常）。
     * ②③ 都往孤儿表里塞的话，① 会被淹掉，而一张全是噪音的告警表下一个人会直接不看。
     *
     * <p>②③ 用同一次反查一起摘出去：{@code listByPresignIds} 不看 {@code meter_kind}、
     * 也不看日子，只要表里有这一号就说明它是我们签发的。
     */
    private Set<String> findUnknownPresignIds(Set<String> idsInLog, Set<String> todayIds,
                                              ReconcileResult result) {
        Set<String> leftover = new LinkedHashSet<>(idsInLog);
        leftover.removeAll(todayIds);
        if (leftover.isEmpty()) {
            return Set.of();
        }
        Set<String> unknown = new LinkedHashSet<>(leftover);
        for (List<String> batch : CollUtil.split(new ArrayList<>(leftover), PRESIGN_LOOKUP_BATCH)) {
            for (FileUsageLogDO row : fileUsageLogService.listByPresignIds(batch)) {
                unknown.remove(row.getPresignId());
            }
        }
        result.setKnownElsewhere(leftover.size() - unknown.size());
        return unknown;
    }

    private List<Candidate> collectOrphanCandidates(List<FileAccessLogSource.Entry> entries,
                                                    List<FileAccessLogSource.Entry> noIdEntries,
                                                    Set<String> unknownIds) {
        List<Candidate> candidates = new ArrayList<>(noIdEntries.size());
        for (FileAccessLogSource.Entry entry : noIdEntries) {
            candidates.add(new Candidate(FileUsageOrphanDO.REASON_NO_PRESIGN_ID, entry));
        }
        if (unknownIds.isEmpty()) {
            return candidates;
        }
        for (FileAccessLogSource.Entry entry : entries) {
            String presignId = entry.presignId();
            if (StrUtil.isNotBlank(presignId) && unknownIds.contains(presignId)) {
                candidates.add(new Candidate(FileUsageOrphanDO.REASON_UNKNOWN_PRESIGN_ID, entry));
            }
        }
        return candidates;
    }

    private void insertOrphans(LocalDate day, List<Candidate> candidates, ReconcileResult result) {
        if (candidates.isEmpty()) {
            return;
        }
        List<FileUsageOrphanDO> existing =
                fileUsageOrphanMapper.selectListByDay(day, MAX_ORPHAN_ROWS_PER_DAY);
        if (existing.size() >= MAX_ORPHAN_ROWS_PER_DAY) {
            result.setOrphanOverCap(candidates.size());
            return;
        }
        Set<String> seen = new HashSet<>(existing.size() * 2);
        for (FileUsageOrphanDO row : existing) {
            seen.add(naturalKey(row.getReason(), row.getPresignId(), row.getObjectKey()));
        }
        int budget = MAX_ORPHAN_ROWS_PER_DAY - existing.size();

        // 🔴 先去重、再截到预算内，最后才反查租户：反查是全表扫（path 上没有索引），
        //    只为真要落库的那几十行做，不为几十万个候选做
        List<Candidate> picked = new ArrayList<>();
        Set<String> objectKeys = new LinkedHashSet<>();
        for (Candidate candidate : candidates) {
            FileAccessLogSource.Entry entry = candidate.entry();
            if (!seen.add(naturalKey(candidate.reason(), entry.presignId(), entry.objectKey()))) {
                result.setOrphanDuplicate(result.getOrphanDuplicate() + 1);
                continue;
            }
            if (picked.size() >= budget) {
                result.setOrphanOverCap(result.getOrphanOverCap() + 1);
                continue;
            }
            picked.add(candidate);
            objectKeys.add(entry.objectKey());
        }
        if (picked.isEmpty()) {
            return;
        }

        Map<String, Long> tenantByKey = resolveTenants(objectKeys);
        LocalDateTime now = LocalDateTime.now();
        List<FileUsageOrphanDO> rows = new ArrayList<>(picked.size());
        for (Candidate candidate : picked) {
            rows.add(toOrphanDO(day, candidate, tenantByKey, now));
        }
        fileUsageOrphanMapper.insertBatch(rows);
        result.setOrphanInserted(rows.size());
    }

    /**
     * 按 object_key 反查租户归属（best-effort）
     *
     * <p>🔴 查不到就留 {@code null}，绝不猜：{@code infra_file_usage_orphan.tenant_id} 可空
     * 正是为了这个（见 {@link FileUsageOrphanDO} 的类注释）。
     * 而「归不到任何租户的可疑访问」恰恰是最该被看见的那一类 ——
     * 如果这一列是 NOT NULL，它就会因为插不进去而<b>静默消失</b>。
     *
     * <p>⚠️ 反查带逻辑删除过滤，所以<b>已软删的文件归不到租户</b>。这是取舍：
     * 去掉过滤要写一条不带 {@code deleted = 0} 的手写 SQL，而
     * {@code MeteringAppendOnlyGuardTest} 那条「碰 infra_file 就必须自己写 deleted = 0」的守卫
     * 会（正确地）拦下它 —— 那条守卫防的是「已删文件继续算进存储账单」，
     * 它分不清「算账」与「归因」。告警本身不丢（{@code object_key} 与 {@code raw_line} 都在），
     * 只是少了「是哪个客户」这一句。
     */
    private Map<String, Long> resolveTenants(Collection<String> objectKeys) {
        if (objectKeys.isEmpty()) {
            return Map.of();
        }
        Map<String, FileDO> latestByPath = new HashMap<>();
        for (List<String> batch : CollUtil.split(new ArrayList<>(objectKeys), TENANT_LOOKUP_BATCH)) {
            for (FileDO file : fileMapper.selectListByPaths(batch)) {
                // path 允许重复（同一个文件被上传多次会留下多行），取 id 最大者，
                // 与 FileMapper#selectLatestByUrl 一个口径
                latestByPath.merge(file.getPath(), file, (a, b) -> a.getId() >= b.getId() ? a : b);
            }
        }
        Map<String, Long> tenantByKey = new HashMap<>(latestByPath.size() * 2);
        latestByPath.forEach((path, file) -> tenantByKey.put(path, file.getTenantId()));
        return tenantByKey;
    }

    private FileUsageOrphanDO toOrphanDO(LocalDate day, Candidate candidate,
                                         Map<String, Long> tenantByKey, LocalDateTime now) {
        FileAccessLogSource.Entry entry = candidate.entry();
        FileUsageOrphanDO row = new FileUsageOrphanDO();
        row.setLogDay(day);
        row.setReason(candidate.reason());
        row.setPresignId(entry.presignId());
        row.setObjectKey(entry.objectKey());
        // ⚠️ 存日志原值、不按 2xx 过滤：不等式的第三项要与客户的 OSS 账单对齐，
        //    而那份账单里 403 的请求也算一次请求
        row.setBytes(entry.bytes());
        row.setHttpStatus(entry.httpStatus());
        row.setLogTime(entry.logTime());
        row.setSourceFile(entry.sourceFile());
        row.setRawLine(truncateRawLine(entry.rawLine()));
        row.setTenantId(tenantByKey.get(entry.objectKey()));
        // 🔴 审计字段必须自己填：AppendOnlyDO 刻意不继承 BaseDO，
        //    而框架的 insertFill 第一句就是 instanceof BaseDO —— 标了 fill 也没人填
        row.setCreator(FileUsageLogDO.UPDATER_RECONCILE_JOB);
        row.setUpdater(FileUsageLogDO.UPDATER_RECONCILE_JOB);
        row.setCreateTime(now);
        return row;
    }

    private static String naturalKey(String reason, String presignId, String objectKey) {
        return reason + KEY_SEP + StrUtil.nullToEmpty(presignId) + KEY_SEP + StrUtil.nullToEmpty(objectKey);
    }

    /**
     * 截断原始日志行
     *
     * <p>🔴 截了就在末尾加一个省略号，不留「看着是完整的一行、其实被切过」的状态：
     * 这一列存在的唯一理由是「30 年后还能回答当时日志上写了什么」，
     * 一次静默截断会让那个回答变成假的。真实的对象存储日志行约 300 字符，
     * 撞到 2000 上界的基本只有畸形导出
     */
    private static String truncateRawLine(String rawLine) {
        if (rawLine == null || rawLine.length() <= RAW_LINE_MAX) {
            return rawLine;
        }
        return rawLine.substring(0, RAW_LINE_MAX - 1) + "…";
    }

    private void warnReuse(LocalDate day, int reused, List<String> sampleIds) {
        if (reused <= 0) {
            return;
        }
        log.warn("[warnReuse][{} 有 {} 个 presign_id 在日志里被用了两次以上，例如 {}。"
                        + "一次一签是 §1.9 的口径，但签名 URL 是无状态的、服务端无法吊销 —— "
                        + "TTL（60~300 秒）过期后由对象存储自己拒（403），"
                        + "在 TTL 内被重复使用只能像这样数出来。"
                        + "字节照实累加：流量真的发生了，不能因为「它本该只被下载一次」就白送]",
                day, reused, sampleIds);
    }

    private void warnOrphans(LocalDate day, ReconcileResult result) {
        if (result.getOrphanInserted() > 0) {
            log.warn("[warnOrphans][{} 落了 {} 行孤儿访问日志（去重跳过 {} 行）。"
                            + "🔴 这是一条安全告警：有人在用不是我们签发的 URL 访问桶 —— "
                            + "公开桶、桶策略被人改过、或者签名 URL 被永久化了。"
                            + "明细在 infra_file_usage_orphan，含原始日志行]",
                    day, result.getOrphanInserted(), result.getOrphanDuplicate());
        }
        if (result.getOrphanOverCap() > 0) {
            log.warn("[warnOrphans][{} 另有 {} 行孤儿因为当天已达 {} 行上界而没有落库。"
                            + "这个量级说明桶很可能已经是公开可读的 —— "
                            + "请直接查对象存储的桶策略与访问日志，不要指望这张表]",
                    day, result.getOrphanOverCap(), MAX_ORPHAN_ROWS_PER_DAY);
        }
    }

    /**
     * 一条待落库的孤儿：日志行 + 它为什么算孤儿
     *
     * <p>🔴 刻意带着 reason 一起传，而不是让插入方去猜：
     * 「没有号」与「有号但查不到」的处置一样、<b>含义相反</b>，
     * 前者说明有人绕过了签发，后者说明有人伪造了号或者我们这边漏记了
     */
    private record Candidate(String reason, FileAccessLogSource.Entry entry) {
    }

}
