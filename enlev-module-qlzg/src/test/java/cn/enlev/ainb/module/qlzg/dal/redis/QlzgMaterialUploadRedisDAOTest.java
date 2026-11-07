package cn.enlev.ainb.module.qlzg.dal.redis;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseRedisUnitTest;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgMaterialUploadRedisDAO.BatchSession;
import cn.enlev.ainb.module.qlzg.dal.redis.QlzgMaterialUploadRedisDAO.PendingFile;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgMaterialUploadRedisDAO} 的单元测试
 *
 * <p>本类钉的是这个 DAO 里两条<b>原子性</b>路径，它们错了都不报错、只在数据上留下痕迹：
 * <ul>
 *   <li>{@code consumePendingFile} —— 令牌只能用一次；</li>
 *   <li>{@code reserveUploadBatchSeq} —— 批次号不能重发。</li>
 * </ul>
 *
 * <h3>🔴 关于 {@code consumePendingFile}：本测试<b>钉不住</b>它曾经踩的那个坑</h3>
 * 它原先调 {@code opsForValue().getAndDelete(key)}，也就是 Redis 的 {@code GETDEL} ——
 * 那是 <b>6.2</b> 才有的命令。本机开发库是 <b>Redis 5.0.9（Windows 版）</b>，
 * 于是整条 confirm 路径 500。而 jedis-mock 是把命令在 Java 里重新实现一遍的，
 * 它<b>支持</b> {@code GETDEL}：换成 Lua 之前，这里的每一个断言也都是绿的。
 * 这正是它能一路走到端到端才暴露的原因，也是为什么改动处要靠注释而不是靠本测试来防回退。
 *
 * <p>⚠️ 由此推出一条通用判据：<b>「测试绿」不等于「Redis 版本兼容」</b>。
 * 以后在这个 DAO 里用任何 Spring Data Redis 的便捷方法之前，先确认它映射到哪条命令、
 * 那条命令是哪个版本加的 —— 本仓唯一受支持的部署形态是裸机 {@code java -jar}，
 * 私有化环境里的 Redis 版本不由我们挑。
 *
 * @author 走进新时代
 */
@Import(QlzgMaterialUploadRedisDAO.class)
public class QlzgMaterialUploadRedisDAOTest extends BaseRedisUnitTest {

    private static final Long TENANT_ID = 1L;
    private static final Long PROJECT_ID = 7L;

    @Resource
    private QlzgMaterialUploadRedisDAO uploadRedisDAO;

    /**
     * 内嵌 Redis 在同一 JVM 里跨测试类复用（端口占用时 {@code start()} 的异常被吞掉），
     * 所以令牌一律带自增后缀，不依赖「上一个测试没留下键」
     */
    private static final AtomicInteger SEQ = new AtomicInteger();

    private String uniqueToken(String prefix) {
        return prefix + "-" + SEQ.incrementAndGet() + "-" + System.nanoTime();
    }

    @BeforeEach
    void setUp() {
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 待确认令牌：一次性消费 ====================

    @Test
    @DisplayName("消费一次拿到原值，第二次拿到 null —— 令牌只能用一次的全部实现")
    void consumePendingFileIsOneShot() {
        String token = uniqueToken("one-shot");
        PendingFile saved = pendingFile(token, PendingFile.KIND_UPLOAD);
        uploadRedisDAO.savePendingFile(token, saved);

        PendingFile first = uploadRedisDAO.consumePendingFile(token);
        assertNotNull(first, "第一次消费必须拿到值");
        assertEquals(saved.getProjectId(), first.getProjectId());
        assertEquals(saved.getFileName(), first.getFileName());
        assertEquals(saved.getPath(), first.getPath());
        assertEquals(saved.getUrl(), first.getUrl());
        assertEquals(saved.getConfigId(), first.getConfigId());
        assertEquals(saved.getSha256(), first.getSha256());
        assertEquals(saved.getDeclaredSize(), first.getDeclaredSize());
        assertEquals(saved.getMimeType(), first.getMimeType());
        assertEquals(saved.getBatchToken(), first.getBatchToken());
        assertEquals(saved.getIndex(), first.getIndex());
        assertEquals(saved.getUserId(), first.getUserId());

        // 🔴 这一句才是重点：不是「返回 null 但键还在」，而是键真的没了。
        //    键还在的话，第二次 confirm 会再落一行资料 —— 而多出来的行
        //    会抬高缺件检测的份数、也会在附件清单里重复出现，两边都不报错
        assertNull(uploadRedisDAO.consumePendingFile(token), "第二次消费必须是 null");
    }

    @Test
    @DisplayName("消费一个从不存在过的令牌返回 null，不抛异常")
    void consumeUnknownTokenReturnsNull() {
        assertNull(uploadRedisDAO.consumePendingFile(uniqueToken("never-saved")));
    }

    @Test
    @DisplayName("令牌按租户隔离：换租户就消费不到，换回来还能消费")
    void pendingFileIsScopedByTenant() {
        String token = uniqueToken("tenant");
        uploadRedisDAO.savePendingFile(token, pendingFile(token, PendingFile.KIND_UPLOAD));

        TenantContextHolder.setTenantId(2L);
        assertNull(uploadRedisDAO.consumePendingFile(token), "别的租户不能消费到 1 号租户的令牌");

        TenantContextHolder.setTenantId(TENANT_ID);
        assertNotNull(uploadRedisDAO.consumePendingFile(token));
    }

    @Test
    @DisplayName("无租户上下文时归到租户 0：写与读落在同一个键上，所以自洽")
    void pendingFileFallsBackToTenantZero() {
        String token = uniqueToken("no-tenant");
        TenantContextHolder.clear();
        uploadRedisDAO.savePendingFile(token, pendingFile(token, PendingFile.KIND_UPLOAD));

        assertNotNull(uploadRedisDAO.consumePendingFile(token));

        TenantContextHolder.setTenantId(TENANT_ID);
        assertNull(uploadRedisDAO.consumePendingFile(token),
                "租户 0 下写的键，对租户 1 不可见 —— 隔离是双向的");
    }

    @Test
    @DisplayName("秒传令牌与直传令牌走的是同一条消费路径")
    void reuseKindTokenIsConsumedTheSameWay() {
        String token = uniqueToken("reuse");
        PendingFile saved = pendingFile(token, PendingFile.KIND_REUSE);
        saved.setFileId(4242L);
        // 🔴 秒传这一支没有 path / url / configId：字节早就在桶里了，
        //    登记走的是 FileApi#registerFile，它要的是已存在对象的坐标
        saved.setPath(null);
        saved.setUrl(null);
        saved.setConfigId(null);
        uploadRedisDAO.savePendingFile(token, saved);

        PendingFile consumed = uploadRedisDAO.consumePendingFile(token);
        assertNotNull(consumed);
        assertEquals(PendingFile.KIND_REUSE, consumed.getKind());
        assertEquals(4242L, consumed.getFileId());
        assertNull(consumed.getPath());
        assertNull(uploadRedisDAO.consumePendingFile(token));
    }

    // ==================== 批次会话 ====================

    @Test
    @DisplayName("批次会话写进去能原样读出来，含 LocalDate")
    void batchSessionRoundTrips() {
        String token = uniqueToken("session");
        BatchSession session = new BatchSession();
        session.setProjectId(PROJECT_ID);
        session.setUploadBatchNo(PROJECT_ID + "-20261030-3");
        session.setBatchDate(LocalDate.of(2026, 10, 30));
        session.setUserId(1024L);
        session.setCapacity(20);
        session.setClientType("web");
        uploadRedisDAO.saveBatchSession(token, session);

        BatchSession read = uploadRedisDAO.getBatchSession(token);
        assertNotNull(read);
        assertEquals(PROJECT_ID, read.getProjectId());
        assertEquals(PROJECT_ID + "-20261030-3", read.getUploadBatchNo());
        assertEquals(LocalDate.of(2026, 10, 30), read.getBatchDate());
        assertEquals(1024L, read.getUserId());
        assertEquals(20, read.getCapacity());
        assertEquals("web", read.getClientType());
    }

    @Test
    @DisplayName("批次会话是一次性占名额的载体：nextConfirmSeq 逐次递增且不回滚")
    void nextConfirmSeqMonotonicallyIncreases() {
        String token = uniqueToken("seq");

        assertEquals(1L, uploadRedisDAO.nextConfirmSeq(token));
        assertEquals(2L, uploadRedisDAO.nextConfirmSeq(token));
        assertEquals(3L, uploadRedisDAO.nextConfirmSeq(token));
    }

    // ==================== 批次号发号 ====================

    @Test
    @DisplayName("序号从 1 开始逐次递增")
    void reserveBatchSeqStartsAtOne() {
        LocalDate today = LocalDate.of(2026, 10, 30);

        assertEquals(1L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 0L));
        assertEquals(2L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 0L));
        assertEquals(3L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 1L));
    }

    @Test
    @DisplayName("🔴 dbMax 是地板不是来源：Redis 清库后靠它抬回正确位置，不重发已落库的号")
    void reserveBatchSeqLiftsToTheDbFloor() {
        LocalDate today = LocalDate.of(2026, 10, 31);

        assertEquals(1L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 0L));
        assertEquals(2L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 1L));
        // 模拟「清库之后又读出了库里的 MAX=10」：计数器必须被抬到 10 之上
        assertEquals(11L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 10L));
        assertEquals(12L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 10L));
    }

    @Test
    @DisplayName("地板比计数器小的时候那个 if 不命中：正常发号不受影响")
    void reserveBatchSeqIgnoresALowerFloor() {
        LocalDate today = LocalDate.of(2026, 11, 1);

        for (int i = 0; i < 5; i++) {
            uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 0L);
        }
        // 库里只落过 2 批，计数器已经到 5
        assertEquals(6L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 2L));
    }

    @Test
    @DisplayName("发号按项目与日期各自独立：跨天换号、跨项目不串号")
    void reserveBatchSeqIsolatedByProjectAndDate() {
        LocalDate dayOne = LocalDate.of(2026, 11, 2);
        LocalDate dayTwo = LocalDate.of(2026, 11, 3);

        assertEquals(1L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, dayOne, 0L));
        assertEquals(2L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, dayOne, 0L));
        assertEquals(1L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, dayTwo, 0L),
                "跨天后 key 换了，计数器是新的");
        assertEquals(1L, uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID + 1, dayOne, 0L),
                "别的项目有自己的计数器");
    }

    @Test
    @DisplayName("🔴 并发预留不重号 —— 单线程测试照不出计数器的竞态，这一条才是 #20 那个 bug 的护栏")
    void reserveBatchSeqIsUniqueUnderConcurrency() throws InterruptedException {
        LocalDate today = LocalDate.of(2026, 11, 4);
        int threads = 16;
        int perThread = 25;
        Set<Long> reserved = ConcurrentHashMap.newKeySet(threads * perThread);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int t = 0; t < threads; t++) {
                pool.execute(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < perThread; i++) {
                            reserved.add(uploadRedisDAO.reserveUploadBatchSeq(PROJECT_ID, today, 0L));
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(60, TimeUnit.SECONDS), "并发预留在 60 秒内没有跑完");
        } finally {
            pool.shutdownNow();
        }

        assertEquals(threads * perThread, reserved.size(),
                "并发预留出现了重号 —— 重号的后果是两次拖拽在时间线上并成同一批");
    }

    // ==================== 构造 ====================

    private PendingFile pendingFile(String token, String kind) {
        PendingFile pending = new PendingFile();
        pending.setBatchToken("batch-" + token);
        pending.setIndex(0);
        pending.setKind(kind);
        pending.setProjectId(PROJECT_ID);
        pending.setUserId(1024L);
        pending.setFileName("查勘照片/一层/1.jpg");
        pending.setMimeType("image/jpeg");
        pending.setConfigId(21L);
        pending.setPath("qlzg/material/" + PROJECT_ID + "/查勘照片/一层/1.jpg");
        pending.setUrl("https://oss.example.com/" + pending.getPath());
        pending.setSha256("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08");
        pending.setDeclaredSize(1048576L);
        return pending;
    }

}
