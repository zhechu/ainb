package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageOrphanDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageOrphanMapper;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.module.infra.service.metering.FileUsageReconcileServiceImpl.MAX_ORPHAN_ROWS_PER_DAY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * {@link FileUsageReconcileServiceImpl} 的<b>真跑</b>测试（方案 §1.9 第三步之二 ②③④⑤）
 *
 * <h3>🔴 为什么这一类必须真跑，不能 mock</h3>
 * 对账是全仓<b>唯一</b>一处会改计量流水的地方，而它改的两列（{@code actual_bytes} /
 * {@code meter_kind}）就是客户的账单。这条 UPDATE 有三件事只有真数据库能证明，
 * mock 会把三件全部 stub 掉：
 * <ol>
 *   <li>{@code FileUsageLogMapper#reconcileActualBytes} 那句手写 {@code @Update} 的
 *       <b>SQL 本身能不能跑</b> —— 写错一个列名，mock 测试全绿、线上每次对账全失败；</li>
 *   <li>🔴 {@code WHERE} 里那句 {@code meter_kind = 'INTENT'} <b>真的生效</b>。
 *       它是「不可逆」这件事的唯一来源，也是本类最重要的用例
 *       （{@link #rerunCannotUndoWhatTheFirstRunWrote}）：少了它，补跑一次对账
 *       会把上一趟如实回填的字节数<b>重新清零</b>，而摘要看起来是「今天没什么要对的」；</li>
 *   <li>{@code SET} 里<b>只有</b>那两列加 {@code updater} —— 尤其不能碰 {@code bytes}
 *       （意图值）与 {@code create_time}（事件时间）。mock 只会证明「方法被调了」。</li>
 * </ol>
 *
 * <h3>⚠️ 孤儿表那几条也走真库，理由不同但同样硬</h3>
 * {@code infra_file_usage_orphan} 没有 {@code update_time} / {@code deleted}，
 * 而且 {@code tenant_id} <b>可空</b>。「一行归不到任何租户的可疑访问照样插得进去」
 * 这句话是 {@link FileUsageOrphanDO} 类注释里的核心承诺 —— 如果那一列是 NOT NULL，
 * 最该被看见的那条告警会因为插不进去而<b>静默消失</b>。承诺只能由 DDL 兑现，
 * 所以这里用的是 {@code create_tables.sql} 里那份与生产同形的 H2 建表语句。
 *
 * <h3>⚠️ 意图行一律用 Mapper 直接插，不走 {@code createUsageLog}</h3>
 * 那条 Service 方法会调 {@code SecurityFrameworkUtils.getLoginUserId()}，
 * 而它不是本类的被测对象；直接插也让每一行的 {@code bytes} / {@code presign_id}
 * 在测试里一眼可见，不必先读懂「补默认值」那一大段。
 *
 * @author 走进新时代
 */
@DisplayName("FileUsageReconcileServiceImpl：真 H2 + 真 MyBatis 验对账回填与孤儿落库")
@Import({FileUsageReconcileServiceImpl.class, FileUsageLogServiceImpl.class})
public class FileUsageReconcileServiceImplTest extends BaseDbUnitTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 2);
    private static final Long TENANT_A = 901L;
    private static final Long TENANT_B = 902L;

    @Resource
    private FileUsageReconcileServiceImpl reconcileService;

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    @Resource
    private FileUsageOrphanMapper fileUsageOrphanMapper;

    @Resource
    private FileMapper fileMapper;

    @MockitoBean
    private FileAccessLogSource fileAccessLogSource;

    /**
     * 🔴 必须 mock 掉：{@code FileUsageLogServiceImpl} 现在依赖它取单价快照，
     * 而它的实现会走 {@code ResourceQuotaService#openPeriod} → {@code infra_resource_quota}，
     * 那张表<b>不在</b> H2 的 {@code create_tables.sql} 里（本类验的是对账回填与孤儿落库，
     * 与配额无关）。不 mock 的后果是 ApplicationContext 起不来。
     * <p>⚠️ 默认返回 {@code null}，所以这里插的行 {@code price_snapshot} 一律为空 ——
     * 本类不断言那一列，断言它的是 {@code MeteringBillServiceImplTest}
     */
    @MockitoBean
    private MeteringPriceResolver meteringPriceResolver;

    // ==================== 造数据 ====================

    /**
     * 插一条待对账的意图行
     *
     * @param bytes     签发时记下的<b>意图</b>字节数（= 文件总大小）
     * @param presignId 塞进签名 URL 的那个号，null 表示这是一条不需要对账的行
     * @param createTime 事件时间，用来验「只捞当天的行」
     */
    private FileUsageLogDO insertIntent(long bytes, String presignId, LocalDateTime createTime) {
        FileUsageLogDO row = new FileUsageLogDO();
        row.setTenantId(TENANT_A);
        row.setUserId(1024L);
        row.setClientType(FileUsageClientTypeEnum.WEB.getClientType());
        row.setFileId(7001L);
        row.setBizType("QLZG_REPORT");
        row.setAction(FileUsageActionEnum.DOWNLOAD.getAction());
        row.setDirection(FileUsageDirectionEnum.OUT.getDirection());
        row.setBytes(bytes);
        row.setMeterKind(FileUsageMeterKindEnum.INTENT.getMeterKind());
        row.setPresignId(presignId);
        row.setStorageKind(20);
        row.setStatus(FileUsageLogDO.STATUS_SUCCESS);
        row.setCreator("1024");
        row.setUpdater("1024");
        row.setCreateTime(createTime);
        fileUsageLogMapper.insert(row);
        return row;
    }

    private FileUsageLogDO insertIntentOnDay(long bytes, String presignId) {
        return insertIntent(bytes, presignId, DAY.atTime(14, 3, 11));
    }

    private FileDO insertFile(String path, Long tenantId) {
        FileDO file = new FileDO();
        file.setConfigId(1L);
        file.setName(path.substring(path.lastIndexOf('/') + 1));
        file.setPath(path);
        file.setUrl("https://oss.example.com/" + path);
        file.setType("application/pdf");
        file.setSize(123456L);
        file.setBizType("QLZG_REPORT");
        file.setTenantId(tenantId);
        fileMapper.insert(file);
        return file;
    }

    private FileAccessLogSource.Entry entry(String presignId, String objectKey, long bytes, Integer status) {
        return new FileAccessLogSource.Entry(presignId, objectKey, bytes, status,
                DAY.atTime(14, 5, 0), "access-2026-11-02.jsonl",
                "{\"presign_id\":\"" + presignId + "\",\"bytes_sent\":" + bytes + "}");
    }

    private void givenLog(FileAccessLogSource.Entry... entries) {
        when(fileAccessLogSource.pull(any(LocalDate.class)))
                .thenReturn(FileAccessLogSource.Pull.of(List.of(entries)));
    }

    private FileUsageLogDO reload(Long id) {
        return fileUsageLogMapper.selectById(id);
    }

    private List<FileUsageOrphanDO> orphans() {
        return fileUsageOrphanMapper.selectListByDay(DAY, MAX_ORPHAN_ROWS_PER_DAY * 2);
    }

    // ==================== ⑤ 拿不到日志：一行都不动 ====================

    @Test
    @DisplayName("🔴 拿不到日志时意图行原样保持 INTENT——这一支是可逆的，往下走的每一步都不可逆")
    void unavailableLogLeavesEveryRowUntouched() {
        FileUsageLogDO row = insertIntentOnDay(1_000_000L, "c9f1-aaa");
        when(fileAccessLogSource.pull(any(LocalDate.class)))
                .thenReturn(FileAccessLogSource.Pull.unavailable("目录(/var/log/oss)下找不到访问日志文件"));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(false, result.isAvailable());
        assertTrue(result.getReason().contains("/var/log/oss"), result.getReason());        // 🔴 所有计数都是 0，因为一行都没动。只断 available 是不够的：
        //    「available=false 但还是往下走了」在返回值上同样说得通
        assertEquals(0, result.getIntentRows());
        assertEquals(0, result.getReconciled());
        assertEquals(0, result.getOrphanInserted());
        assertEquals(1.0D, result.getReconciledRate());

        FileUsageLogDO after = reload(row.getId());
        assertEquals(FileUsageMeterKindEnum.INTENT.getMeterKind(), after.getMeterKind());
        assertNull(after.getActualBytes(), "拿不到日志就不许回填，NULL 才是「尚未对账」");
        assertEquals("1024", after.getUpdater(), "updater 不变 = 这一行没被对账动过");
    }

    // ==================== ③ 日志里没有的号：按 0 回填 ====================

    @Test
    @DisplayName("🔴 签发了但日志里没有 → actual_bytes=0 而不是保留意图值（测试 #35 ③），且 bytes 一列不动")
    void presignIdAbsentFromLogIsZeroedNotLeftAtIntent() {
        FileUsageLogDO row = insertIntentOnDay(5_000_000L, "c9f1-nobody-clicked");
        givenLog(entry("c9f1-someone-else", "qlzg/report/other.pdf", 4096L, 200));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getIntentRows());
        assertEquals(1, result.getReconciled());
        assertEquals(1, result.getZeroed());
        assertEquals(1, result.getUnmatched());
        assertEquals(0L, result.getReconciledBytes());

        FileUsageLogDO after = reload(row.getId());
        assertEquals(FileUsageMeterKindEnum.RECONCILED.getMeterKind(), after.getMeterKind());
        assertEquals(0L, after.getActualBytes());
        // 🔴 意图值必须原样留着：两个数分开存、分开出账、分开对客解释（DDL 上 bytes 那列的注释）。
        //    把 bytes 一起改成 0 的话，「这一行签发了一个 5 MB 的文件、但一个字节都没发出去」
        //    这件事就再也说不出来了
        assertEquals(5_000_000L, after.getBytes());
        assertEquals(FileUsageLogDO.UPDATER_RECONCILE_JOB, after.getUpdater());
    }

    @Test
    @DisplayName("同一个号在日志里出现多次 → 字节照实累加（流量真的发生了），并计入 reused")
    void repeatedHitsOnOnePresignIdAreSummed() {
        FileUsageLogDO row = insertIntentOnDay(1_000L, "c9f1-twice");
        givenLog(
                entry("c9f1-twice", "qlzg/report/r1.pdf", 1000L, 200),
                entry("c9f1-twice", "qlzg/report/r1.pdf", 500L, 206));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1500L, result.getReconciledBytes());
        assertEquals(1, result.getReused());
        assertEquals(0, result.getZeroed());
        assertEquals(1500L, reload(row.getId()).getActualBytes());
    }

    @Test
    @DisplayName("🔴 非 2xx 的号【算见过】但不计字节——否则一批过期 URL 的 403 会被整批当成安全告警")
    void non2xxHitsRegisterTheIdButContributeNoBytes() {
        FileUsageLogDO row = insertIntentOnDay(900_000L, "c9f1-expired");
        givenLog(entry("c9f1-expired", "qlzg/report/r1.pdf", 0L, 403));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getNonBillableHits());
        assertEquals(1, result.getZeroed(), "403 一个字节都没发出去，照 0 回填");
        // 🔴 与 unmatched 分开数：unmatched 是「日志里压根没有这一号」= 没人下载，
        //    而 403 是「URL 被拒」，多半是签名过期后被继续转发。两者在账单上都是 0，
        //    在排查上是完全不同的两件事
        assertEquals(0, result.getUnmatched());
        assertEquals(0, result.getOrphanInserted(), "403 打在我们自己签发的 URL 上不是孤儿");
        assertEquals(0L, reload(row.getId()).getActualBytes());
    }

    // ==================== 不可逆性的正面证明 ====================

    @Test
    @DisplayName("🔴 补跑改不动上一趟写下的值——WHERE meter_kind='INTENT' 是「不可逆」的唯一来源")
    void rerunCannotUndoWhatTheFirstRunWrote() {
        FileUsageLogDO matched = insertIntentOnDay(1_000L, "c9f1-real");
        FileUsageLogDO unmatched = insertIntentOnDay(5_000_000L, "c9f1-nobody");
        givenLog(entry("c9f1-real", "qlzg/report/r1.pdf", 1000L, 200));

        FileUsageReconcileService.ReconcileResult first = reconcileService.reconcileDay(DAY);
        assertEquals(2, first.getReconciled());
        assertEquals(1000L, reload(matched.getId()).getActualBytes());
        assertEquals(0L, reload(unmatched.getId()).getActualBytes());

        // 🔴 第二趟喂一份【空】日志（available=true）。少了 WHERE 里那句 meter_kind='INTENT'，
        //    这两行都会被重新按「日志里没有」清零：c9f1-real 那 1000 字节凭空消失，
        //    而摘要说的是「今天没什么要对的」—— 一次不可逆的少收钱，且没有任何报错。
        //    实际上第二趟连捞都捞不到它们（selectListForReconcile 同样带 meter_kind='INTENT'），
        //    于是摘要是一份干干净净的「0 条待对账」，而账上的 1000 字节已经没了
        givenLog();
        FileUsageReconcileService.ReconcileResult second = reconcileService.reconcileDay(DAY);

        assertEquals(0, second.getIntentRows(), "已确认的行不再进待对账集合");
        assertEquals(0, second.getReconciled());
        assertEquals(0, second.getZeroed());
        assertEquals(1000L, reload(matched.getId()).getActualBytes(), "上一趟的值必须原样留着");
        assertEquals(0L, reload(unmatched.getId()).getActualBytes());
    }

    @Test
    @DisplayName("🔴 UPDATE 的 WHERE 带 meter_kind='INTENT'——这一句就是「不可逆」的全部来源，只能由真库证明")
    void updateGatingLivesInTheSqlItself() {
        FileUsageLogDO row = insertIntentOnDay(5_000_000L, "c9f1-gated");
        LocalDateTime createTimeBefore = row.getCreateTime();

        // 第一次：命中
        assertEquals(1, fileUsageLogMapper.reconcileActualBytes(
                row.getId(), 1_234L, FileUsageLogDO.UPDATER_RECONCILE_JOB));
        FileUsageLogDO after = reload(row.getId());
        assertEquals(FileUsageMeterKindEnum.RECONCILED.getMeterKind(), after.getMeterKind());
        assertEquals(1_234L, after.getActualBytes());
        assertEquals(FileUsageLogDO.UPDATER_RECONCILE_JOB, after.getUpdater());
        // 🔴 SET 里【只有】那两列加 updater：意图值、创建者、事件时间一个都不能动。
        //    create_time 就是事件时间（AppendOnlyDO 上那列的注释），改它等于篡改收费依据的发生时刻
        assertEquals(5_000_000L, after.getBytes());
        assertEquals("1024", after.getCreator());
        assertEquals(createTimeBefore, after.getCreateTime());

        // 第二次：命中 0 行。这就是 Service 里 notChanged 那个计数器的来源，
        // 也是「并发或补跑不会把已确认的值改掉」的机制本身
        assertEquals(0, fileUsageLogMapper.reconcileActualBytes(
                row.getId(), 9_999L, FileUsageLogDO.UPDATER_RECONCILE_JOB));
        assertEquals(1_234L, reload(row.getId()).getActualBytes());
    }

    @Test
    @DisplayName("🔴 listIntentForReconcile 只捞【当天】【INTENT】【带 presign_id】的行")
    void onlyTodaysIntentRowsWithAPresignIdArePickedUp() {
        insertIntentOnDay(1_000L, "c9f1-today");
        insertIntent(2_000L, "c9f1-yesterday", DAY.minusDays(1).atTime(23, 59, 0));
        insertIntent(3_000L, "c9f1-tomorrow", DAY.plusDays(1).atStartOfDay());
        // 过堆中转的行字节数当场就是准的，不需要对账（meter_kind=RELAY）
        FileUsageLogDO relay = insertIntentOnDay(4_000L, null);
        relay.setMeterKind(FileUsageMeterKindEnum.RELAY.getMeterKind());
        relay.setActualBytes(4_000L);
        fileUsageLogMapper.updateById(relay);
        // 没有 presign_id 的 INTENT 行：非 S3 存储签发不出签名 URL，本来就不该被对账捞到
        insertIntentOnDay(5_000L, null);
        givenLog();

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getIntentRows(), "只有 c9f1-today 符合条件");
        assertEquals(1, result.getReconciled());
        // RELAY 行的实测值不能被对账覆盖成 0
        assertEquals(4_000L, reload(relay.getId()).getActualBytes());
        assertEquals(FileUsageMeterKindEnum.RELAY.getMeterKind(), reload(relay.getId()).getMeterKind());
    }

    @Test
    @DisplayName("一行回填失败不中断其余行，failed 与 reconciled 分开数")
    void oneRowFailingDoesNotStopTheOthers() {
        FileUsageLogDO good = insertIntentOnDay(1_000L, "c9f1-good");
        FileUsageLogDO bad = insertIntentOnDay(2_000L, "c9f1-bad");
        // 🔴 直接构造一条负字节数：正常路径下 LocalDirFileAccessLogSource#nonNegative 会把它夹成 0，
        //    这里是【第二道防线】的测试 —— FileUsageLogServiceImpl#reconcileActualBytes 那句
        //    Assert 存在的意义正是「万一哪天换了一个日志源实现、忘了夹」。
        //    一笔负流量会在账单上抵掉同一天的正流量，而 §11.14.1 那条不等式对不上时
        //    谁也不会先怀疑「有一行是负的」
        givenLog(entry("c9f1-bad", "qlzg/report/bad.pdf", -1L, 200),
                entry("c9f1-good", "qlzg/report/good.pdf", 1000L, 200));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getFailed());
        assertEquals(1, result.getReconciled(), "失败的那一行不许拖累另一行");
        assertEquals(1000L, reload(good.getId()).getActualBytes());
        FileUsageLogDO badAfter = reload(bad.getId());
        assertEquals(FileUsageMeterKindEnum.INTENT.getMeterKind(), badAfter.getMeterKind());
        assertNull(badAfter.getActualBytes());
    }

    // ==================== 完成率（判据 5 的运行期指标） ====================

    @Test
    @DisplayName("🔴 当天没有意图行时完成率取 1.0——取 0.0 会让判据 5 的告警在每个安静的日子里响一次")
    void reconciledRateIsOneWhenThereIsNothingToReconcile() {
        givenLog();

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(0, result.getIntentRows());
        assertEquals(1.0D, result.getReconciledRate());
        assertTrue(result.isAvailable());
    }

    // ==================== ④ 孤儿行 ====================

    @Test
    @DisplayName("🔴 日志行没有 presign_id → 落 NO_PRESIGN_ID，且 bytes 存日志原值（含 403）")
    void logEntryWithoutPresignIdBecomesAnOrphan() {
        insertFile("qlzg/report/20261102/r1.pdf", TENANT_B);
        givenLog(entry(null, "qlzg/report/20261102/r1.pdf", 8_888L, 403));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getOrphanCandidates());
        assertEquals(1, result.getOrphanInserted());
        List<FileUsageOrphanDO> rows = orphans();
        assertEquals(1, rows.size());
        FileUsageOrphanDO orphan = rows.get(0);
        assertEquals(FileUsageOrphanDO.REASON_NO_PRESIGN_ID, orphan.getReason());
        assertEquals(DAY, orphan.getLogDay());
        assertNull(orphan.getPresignId());
        assertEquals("qlzg/report/20261102/r1.pdf", orphan.getObjectKey());
        // ⚠️ 不按 2xx 过滤：不等式的第三项要与客户的 OSS 账单对齐，那份账单里 403 也算一次请求
        assertEquals(8_888L, orphan.getBytes());
        assertEquals(403, orphan.getHttpStatus());
        assertEquals(TENANT_B, orphan.getTenantId(), "object_key 反查到 infra_file 就补上归属");
        assertEquals(FileUsageLogDO.UPDATER_RECONCILE_JOB, orphan.getCreator());
        assertEquals(FileUsageLogDO.UPDATER_RECONCILE_JOB, orphan.getUpdater());
        assertNotNull(orphan.getCreateTime());
        assertNotNull(orphan.getRawLine());
    }

    @Test
    @DisplayName("🔴 全表查不到的号才落 UNKNOWN_PRESIGN_ID；别的日子签发的与已对过账的都算 knownElsewhere")
    void onlyTrulyUnknownPresignIdsBecomeOrphans() {
        // ① 真的从来没签发过
        givenLog(entry("c9f1-forged", "qlzg/report/forged.pdf", 100L, 200),
                // ② 昨天签发的，今天才被下载（跨天，正常）
                entry("c9f1-yesterday", "qlzg/report/r0.pdf", 200L, 200),
                // ③ 今天签发、今天就已经被对过账了（补跑，正常）
                entry("c9f1-already", "qlzg/report/r1.pdf", 300L, 200));
        insertIntent(200L, "c9f1-yesterday", DAY.minusDays(1).atTime(9, 0));
        FileUsageLogDO already = insertIntentOnDay(300L, "c9f1-already");
        already.setMeterKind(FileUsageMeterKindEnum.RECONCILED.getMeterKind());
        already.setActualBytes(300L);
        fileUsageLogMapper.updateById(already);

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(2, result.getKnownElsewhere(), "②③ 都是我们自己签发的，不是告警");
        // 🔴 候选只有 ① 一条：②③ 在成为候选【之前】就被 findUnknownPresignIds 摘出去了，
        //    所以 orphanCandidates 不是「日志里的总条数」而是「真要往孤儿表里写的条数」。
        //    这两个数在这里刻意不相等 —— 它们相等才说明「已知的那两类被当成告警写进去了」
        assertEquals(1, result.getOrphanCandidates());
        assertEquals(1, result.getOrphanInserted());
        List<FileUsageOrphanDO> rows = orphans();
        assertEquals(1, rows.size());
        assertEquals(FileUsageOrphanDO.REASON_UNKNOWN_PRESIGN_ID, rows.get(0).getReason());
        assertEquals("c9f1-forged", rows.get(0).getPresignId());
    }

    @Test
    @DisplayName("🔴 归不到任何租户的可疑访问照样插得进去——tenant_id 可空就是为了这一行不静默消失")
    void orphanWithoutAnyTenantIsStillInserted() {
        givenLog(entry(null, "qlzg/report/never-uploaded-by-us.pdf", 777L, 200));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getOrphanInserted());
        FileUsageOrphanDO orphan = orphans().get(0);
        assertNull(orphan.getTenantId());
        assertEquals("qlzg/report/never-uploaded-by-us.pdf", orphan.getObjectKey());
        assertEquals(777L, orphan.getBytes(), "告警本身一个字段都不少，只少了「是哪个客户」");
    }

    @Test
    @DisplayName("补跑同一天不会把孤儿行插两遍——多出来的行长得与真告警一模一样")
    void orphanInsertIsIdempotentAcrossReruns() {
        givenLog(entry(null, "qlzg/report/a.pdf", 1L, 200),
                entry("c9f1-forged", "qlzg/report/b.pdf", 2L, 200));

        FileUsageReconcileService.ReconcileResult first = reconcileService.reconcileDay(DAY);
        assertEquals(2, first.getOrphanInserted());

        FileUsageReconcileService.ReconcileResult second = reconcileService.reconcileDay(DAY);
        assertEquals(2, second.getOrphanCandidates());
        assertEquals(0, second.getOrphanInserted());
        assertEquals(2, second.getOrphanDuplicate());
        assertEquals(2, orphans().size(), "表里还是 2 行");
    }

    @Test
    @DisplayName("🔴 当天孤儿行已达上界时整批放弃落库，但摘要里 orphanOverCap 照样有数")
    void orphanRowsAreCappedPerDay() {
        seedOrphans(MAX_ORPHAN_ROWS_PER_DAY);
        givenLog(entry(null, "qlzg/report/overflow-1.pdf", 1L, 200),
                entry(null, "qlzg/report/overflow-2.pdf", 2L, 200));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(2, result.getOrphanCandidates());
        assertEquals(0, result.getOrphanInserted());
        assertEquals(2, result.getOrphanOverCap(), "放弃的是落库，不是告警");
        assertEquals(MAX_ORPHAN_ROWS_PER_DAY, countOrphans());
    }

    @Test
    @DisplayName("预算只剩一点时按顺序落，超出的计入 orphanOverCap")
    void orphanBudgetIsRespectedWhenPartiallyFull() {
        seedOrphans(MAX_ORPHAN_ROWS_PER_DAY - 1);
        givenLog(entry(null, "qlzg/report/fits.pdf", 1L, 200),
                entry(null, "qlzg/report/does-not-fit.pdf", 2L, 200));

        FileUsageReconcileService.ReconcileResult result = reconcileService.reconcileDay(DAY);

        assertEquals(1, result.getOrphanInserted());
        assertEquals(1, result.getOrphanOverCap());
        assertEquals(MAX_ORPHAN_ROWS_PER_DAY, countOrphans());
    }

    @Test
    @DisplayName("raw_line 超过列宽时截断并在末尾留省略号——不留「看着完整其实被切过」的状态")
    void rawLineLongerThanTheColumnIsTruncatedWithAMarker() {
        String longLine = "{\"\":" + "x".repeat(5000) + "}";
        givenLog(new FileAccessLogSource.Entry(null, "qlzg/report/long.pdf", 1L, 200,
                DAY.atTime(1, 2, 3), "access.jsonl", longLine));

        reconcileService.reconcileDay(DAY);

        String stored = orphans().get(0).getRawLine();
        assertEquals(2000, stored.length());
        assertTrue(stored.endsWith("…"), "末尾必须看得出来被截过");
    }

    @Test
    @DisplayName("已软删的文件不参与租户归因——告警不丢，只是少了「是哪个客户」")
    void softDeletedFileIsNotAttributed() {
        FileDO file = insertFile("qlzg/report/deleted.pdf", TENANT_B);
        fileMapper.deleteById(file.getId());
        givenLog(entry(null, "qlzg/report/deleted.pdf", 55L, 200));

        reconcileService.reconcileDay(DAY);

        FileUsageOrphanDO orphan = orphans().get(0);
        assertNull(orphan.getTenantId());
        assertEquals(55L, orphan.getBytes());
    }

    // ==================== 造孤儿行 ====================

    private void seedOrphans(int count) {
        List<FileUsageOrphanDO> rows = new ArrayList<>(count);
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < count; i++) {
            FileUsageOrphanDO row = new FileUsageOrphanDO();
            row.setTenantId(null);
            row.setLogDay(DAY);
            row.setObjectKey("qlzg/report/seed-" + i + ".pdf");
            row.setBytes(1L);
            row.setReason(FileUsageOrphanDO.REASON_NO_PRESIGN_ID);
            row.setCreator(FileUsageLogDO.UPDATER_RECONCILE_JOB);
            row.setUpdater(FileUsageLogDO.UPDATER_RECONCILE_JOB);
            row.setCreateTime(now);
            rows.add(row);
        }
        fileUsageOrphanMapper.insertBatch(rows);
        assertEquals(count, countOrphans());
    }

    private int countOrphans() {
        return fileUsageOrphanMapper.selectListByDay(DAY, MAX_ORPHAN_ROWS_PER_DAY * 2).size();
    }

}
