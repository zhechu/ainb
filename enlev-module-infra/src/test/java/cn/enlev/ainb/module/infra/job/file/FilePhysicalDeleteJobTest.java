package cn.enlev.ainb.module.infra.job.file;

import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileRetentionChecker;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClient;
import cn.enlev.ainb.module.infra.service.file.FileConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FilePhysicalDeleteJob} 的单元测试（方案 §5.2 B9 第 ② 步）
 *
 * <p>🔴 这个 Job 是全仓<b>唯一</b>会真删 {@code infra_file} 行、也是唯一会真删对象存储字节的地方。
 * 它的每一种失效都比「功能不对」严重：
 * <ul>
 *   <li>窗口算错 → 刚删的文件立刻物删，「误删可救」变成一句空话，而且没有任何一处报错</li>
 *   <li>顺序反了 → 行没了字节还在，一笔永久无法定位的存储泄漏</li>
 *   <li>吞掉失败 → 一个坏文件把整轮堵死，或者反过来「失败了但摘要说成功」</li>
 *   <li>🔴 不复检保留期锁 → 逻辑删时还没成档案、窗口内成了档案的文件被销毁，而这是不可撤销的</li>
 * </ul>
 *
 * @author 走进新时代
 */
@DisplayName("文件延迟物理删除：窗口、顺序、销毁前复检、与一个坏文件不拖累其余")
public class FilePhysicalDeleteJobTest extends BaseMockitoUnitTest {

    private static final Long TENANT_A = 141L;
    private static final Long TENANT_B = 142L;

    @Mock
    private FileMapper fileMapper;

    @Mock
    private FileConfigService fileConfigService;

    @Mock
    private ObjectProvider<FileRetentionChecker> retentionCheckers;

    @InjectMocks
    private FilePhysicalDeleteJob job;

    /**
     * 默认「容器里一个检查器都没有」—— 与 {@code FileServiceImplTest} 同一种部署形态
     *
     * <p>🔴 用 {@code lenient()}：有三个用例压根走不到复检那一步
     * （参数不合法、待删清单为空的两个），而 {@code BaseMockitoUnitTest} 是 STRICT_STUBS，
     * 不加 {@code lenient()} 它们会报「多余的 stub」。
     *
     * <p>🔴 用 {@code thenAnswer} 而不是 {@code thenReturn(Stream.empty())}：
     * {@code orderedStream()} 每个租户分组都会被调一次，而<b>一个 Stream 实例只能消费一次</b> ——
     * 返回同一个实例的话，第二个分组就抛
     * {@code IllegalStateException: stream has already been operated upon or closed}，
     * 看着像「复检把 Job 弄崩了」，实际是测试自己给错了桩
     */
    @BeforeEach
    void setUp() {
        // 🔴 复检会真的去摆租户上下文（TenantUtils.execute / executeIgnore），
        //    而上一个用例留下的 ThreadLocal 会串到下一个用例里
        TenantContextHolder.clear();
        lenient().when(retentionCheckers.orderedStream()).thenAnswer(invocation -> Stream.empty());
    }

    @Test
    @DisplayName("留空参数 = 默认 7 天窗口，到期行的字节删掉、行也删掉")
    void blankParamMeansTheDefaultSevenDayWindow() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(1L, 10L, "a.jpg")));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);

        String result = job.execute(null);

        assertTrue(result.contains("窗口 7 天"), "🔴 摘要里必须写出实际用的窗口。实际：" + result);
        assertTrue(result.contains("物理删除 1 个"), result);
        verify(client).delete(eq("a.jpg"));
        verify(fileMapper).deletePhysicallyById(eq(1L));
    }

    @Test
    @DisplayName("🔴 deadline 必须是 now 减去窗口天数——传成 now 就等于窗口形同不存在")
    void theDeadlineIsNowMinusTheWindow() throws Exception {
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of());

        job.execute("7");

        // 用捕获到的 deadline 反推窗口，而不是断言一个写死的时间点（那样这条测试自己会过期）
        ArgumentCaptor<LocalDateTime> captor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(fileMapper).selectPendingPhysicalDelete(captor.capture(),
                eq(FilePhysicalDeleteJob.BATCH_LIMIT));
        long hours = Duration.between(captor.getValue(), LocalDateTime.now()).toHours();
        assertTrue(hours >= 7 * 24 - 1 && hours <= 7 * 24 + 1,
                "🔴 deadline 应该落在 7 天前，实际是 " + captor.getValue() + "（约 " + hours + " 小时前）。"
                        + "算成 now 的后果是「刚刚逻辑删的行」立刻符合 update_time <= deadline，"
                        + "延迟窗口静默变成 0，而摘要里写的还是「窗口 7 天」");
    }

    @Test
    @DisplayName("窗口设成 0 也要跑（「删了就真没了」的部署形态），不许当成非法参数")
    void aZeroWindowIsLegal() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(2L, 10L, "b.jpg")));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);

        String result = job.execute("0");

        assertTrue(result.contains("窗口 0 天"), result);
        verify(fileMapper).deletePhysicallyById(eq(2L));
    }

    @Test
    @DisplayName("🔴 参数不合法时一条都不删，且【不】退化成默认值")
    void anInvalidParamDeletesNothing() throws Exception {
        for (String param : List.of("-1", "abc", "99999", "7.5")) {
            String result = job.execute(param);

            assertTrue(result.startsWith("参数不合法"),
                    "参数「" + param + "」应该被拒。实际：" + result);
            assertTrue(result.contains("整数") || result.contains("之间"),
                    "🔴 报错要说清是哪一种不合法，否则改参数的人只能靠猜。实际：" + result);
        }
        // 🔴 一次都没去捞过待删清单 —— 尤其不能悄悄用默认值跑一遍：
        //    运维以为自己配的是 30 天、实际跑的是 7 天，而这里的偏差方向是【提前销毁】
        verify(fileMapper, never()).selectPendingPhysicalDelete(any(), anyInt());
        verify(fileMapper, never()).deletePhysicallyById(any());
    }

    @Test
    @DisplayName("🔴 先删字节、后删行——反过来的失败态是一笔永远无法定位的存储泄漏")
    void bytesGoBeforeTheRow() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(3L, 10L, "c.jpg")));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);

        job.execute(null);

        InOrder order = inOrder(client, fileMapper);
        order.verify(client).delete(eq("c.jpg"));
        order.verify(fileMapper).deletePhysicallyById(eq(3L));
    }

    @Test
    @DisplayName("字节删不掉 → 行【留着】等下一轮，且其余文件照常处理")
    void oneBadFileDoesNotStopTheOthers() throws Exception {
        FileClient badClient = mock(FileClient.class);
        FileClient goodClient = mock(FileClient.class);
        doThrow(new IllegalStateException("对象存储连不上")).when(badClient).delete(eq("bad.jpg"));
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(4L, 10L, "bad.jpg"), file(5L, 11L, "good.jpg")));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(badClient);
        when(fileConfigService.getFileClient(eq(11L))).thenReturn(goodClient);

        String result = job.execute(null);

        assertTrue(result.contains("物理删除 1 个、失败 1 个"), "实际：" + result);
        // 🔴 失败的那一行必须还在库里：行还在就意味着这件事还没做完，看得见、也追得回来。
        //    删了行就等于把一次失败伪装成一次成功
        verify(fileMapper, never()).deletePhysicallyById(eq(4L));
        verify(fileMapper).deletePhysicallyById(eq(5L));
    }

    @Test
    @DisplayName("🔴 存储配置行没了 → 不删行。字节还在某个桶里，删了行就再也找不到它")
    void aMissingConfigKeepsTheRow() throws Exception {
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(6L, 99L, "orphan.jpg")));
        when(fileConfigService.getFileClient(eq(99L))).thenReturn(null);

        String result = job.execute(null);

        assertTrue(result.contains("失败 1 个"), result);
        verify(fileMapper, never()).deletePhysicallyById(any());
    }

    @Test
    @DisplayName("path 非法的行不许拿去删对象存储——那会变成对桶里其他对象的越界删除")
    void anInvalidPathIsRefused() throws Exception {
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(7L, 10L, "../escape.jpg")));

        String result = job.execute(null);

        assertTrue(result.contains("失败 1 个"), result);
        // 🔴 连存储客户端都没去取过：校验在它之前。取了就说明顺序错了
        verify(fileConfigService, never()).getFileClient(any());
        verify(fileMapper, never()).deletePhysicallyById(any());
    }

    @Test
    @DisplayName("没有待回收的文件时说一句人话，而不是返回一个空摘要")
    void anEmptyRunSaysSo() throws Exception {
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of());

        String result = job.execute(null);

        assertTrue(result.contains("没有待回收的文件"),
                "🔴 摘要会落进 infra_job_log，是运维判断「这个 Job 到底跑没跑」的唯一凭据。"
                        + "返回空串与「Job 没被调度」在日志里长得一模一样。实际：" + result);
    }

    @Test
    @DisplayName("🔴 捞满上限时要在摘要里说「可能还有积压」，否则积压是静默的")
    void aFullBatchWarnsAboutTheBacklog() throws Exception {
        FileClient client = mock(FileClient.class);
        List<FileDO> full = new ArrayList<>();
        for (int i = 0; i < FilePhysicalDeleteJob.BATCH_LIMIT; i++) {
            full.add(file(100L + i, 10L, "f" + i + ".jpg"));
        }
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt())).thenReturn(full);
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);

        String result = job.execute(null);

        assertTrue(result.contains("可能还有积压"), "实际：" + result);
    }

    @Test
    @DisplayName("🔴 execute 必须带 @TenantIgnore：待删的行里有 tenant_id 为 NULL 的无主行")
    void executeIgnoresTenant() throws NoSuchMethodException {
        assertNotNull(FilePhysicalDeleteJob.class.getMethod("execute", String.class)
                        .getAnnotation(TenantIgnore.class),
                "没有 @TenantIgnore，tenant_id 为 NULL 的那批无主行永远轮不到 —— "
                        + "字节一直占着存储、谁也不会去删，而 FileMapper#selectOrphanCount 那条 WARN 数的正是它们");
    }

    @Test
    @DisplayName("🔴 窗口内成了档案的文件【不许销毁】——逻辑删那一刻的答案已经过期了")
    void aFileThatBecameArchivedDuringTheWindowIsNotDestroyed() throws Exception {
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(20L, 10L, "material.jpg")));
        FileRetentionChecker checker = mock(FileRetentionChecker.class);
        when(retentionCheckers.orderedStream()).thenAnswer(invocation -> Stream.of(checker));
        when(checker.findLockedFiles(any()))
                .thenReturn(Map.of(20L, "项目下已有报告定稿，而这份资料是它的工作底稿"));

        String result = job.execute(null);

        assertTrue(result.contains("档案保留期挡住 1 个"),
                "🔴 摘要必须把「挡住了」说出来。它落在 infra_job_log 里，是运维唯一看得见的凭据 —— "
                        + "不说的话，表现就是「这个 Job 每轮都删 0 个」，与「没有待删文件」一模一样。实际：" + result);
        // 🔴 连存储客户端都不许去取：字节一旦删掉就不可撤销，
        //    而延迟窗口本来就是为了留出反悔的时间。（不桩 getFileClient 也是刻意的 ——
        //    桩了而它没被调用，STRICT_STUBS 会报「多余的 stub」，那条报错本身就是这个断言）
        verify(fileConfigService, never()).getFileClient(any());
        verify(fileMapper, never()).deletePhysicallyById(any());
    }

    @Test
    @DisplayName("🔴 复检要在【文件自己的租户】下问，不是跨租户一把问完")
    void theRecheckRunsUnderTheFilesOwnTenant() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(21L, 10L, "a.jpg", TENANT_A),
                        file(22L, 10L, "b.jpg", TENANT_B)));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);
        FileRetentionChecker checker = mock(FileRetentionChecker.class);
        when(retentionCheckers.orderedStream()).thenAnswer(invocation -> Stream.of(checker));
        Map<Long, List<Long>> askedUnder = new LinkedHashMap<>();
        Map<Long, Boolean> ignoredUnder = new LinkedHashMap<>();
        when(checker.findLockedFiles(any())).thenAnswer(invocation -> {
            Collection<Long> ids = invocation.getArgument(0);
            Long tenant = TenantContextHolder.getTenantId();
            askedUnder.computeIfAbsent(tenant, key -> new ArrayList<>()).addAll(ids);
            ignoredUnder.put(tenant, TenantContextHolder.isIgnore());
            return Map.of();
        });

        job.execute(null);

        assertEquals(Map.of(TENANT_A, List.of(21L), TENANT_B, List.of(22L)), askedUnder,
                "🔴 跨租户问的后果有两个：qlzg_archive 的保留期扫描随租户数线性放大（那张表按法第 29 条要存 30 年），"
                        + "而租户 A 的文件会被租户 B 的档案锁住 —— 那是一种数据错误，把它表现成「删不掉」等于永久藏起来");
        assertEquals(Map.of(TENANT_A, false, TENANT_B, false), ignoredUnder,
                "execute 上挂着 @TenantIgnore，而 TenantUtils.execute 会强制把 ignore 置回 false —— "
                        + "这里钉的就是那一句确实生效了");
        verify(fileMapper).deletePhysicallyById(eq(21L));
        verify(fileMapper).deletePhysicallyById(eq(22L));
    }

    @Test
    @DisplayName("🔴 tenant_id 为空的无主行只能跨租户问一遍——宁可多锁，不能少锁")
    void aNullTenantRowIsAskedCrossTenant() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(23L, 10L, "legacy.jpg", null)));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);
        FileRetentionChecker checker = mock(FileRetentionChecker.class);
        when(retentionCheckers.orderedStream()).thenAnswer(invocation -> Stream.of(checker));
        Map<Long, Boolean> ignoredUnder = new LinkedHashMap<>();
        when(checker.findLockedFiles(any())).thenAnswer(invocation -> {
            ignoredUnder.put(TenantContextHolder.getTenantId(), TenantContextHolder.isIgnore());
            return Map.of();
        });

        job.execute(null);

        // 🔴 不写成 assertEquals(Map.of(null, true), …)：Map.of 不接受 null 键，那一行自己先抛 NPE，
        //    而报出来的位置在断言里，读的人会以为是复检逻辑炸了
        assertEquals(1, ignoredUnder.size(), "无主行只该被问一次：" + ignoredUnder);
        assertTrue(ignoredUnder.containsKey(null), "问它的时候必须没有租户上下文：" + ignoredUnder);
        assertEquals(Boolean.TRUE, ignoredUnder.get(null),
                "无主行没有归属，问谁都不对。这一支只能忽略租户扫一遍：多锁的后果是那一行一直留着"
                        + "（摘要里看得见、WARN 里数得清），少锁的后果是一份档案的字节没了 —— 不在一个量级上");
        verify(fileMapper).deletePhysicallyById(eq(23L));
    }

    @Test
    @DisplayName("检查器返回 null 不许让整轮 Job 崩掉——那一批本该正常回收的文件会跟着不删")
    void aCheckerReturningNullDoesNotFailTheWholeRun() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(24L, 10L, "d.jpg")));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);
        FileRetentionChecker checker = mock(FileRetentionChecker.class);
        when(retentionCheckers.orderedStream()).thenAnswer(invocation -> Stream.of(checker));
        when(checker.findLockedFiles(any())).thenReturn(null);

        String result = job.execute(null);

        assertTrue(result.contains("物理删除 1 个"), "实际：" + result);
        verify(fileMapper).deletePhysicallyById(eq(24L));
    }

    @Test
    @DisplayName("被挡住的那几个不影响其余文件的回收")
    void lockedFilesDoNotStopTheOthersFromBeingReclaimed() throws Exception {
        FileClient client = mock(FileClient.class);
        when(fileMapper.selectPendingPhysicalDelete(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of(file(25L, 10L, "locked.jpg"), file(26L, 10L, "free.jpg")));
        when(fileConfigService.getFileClient(eq(10L))).thenReturn(client);
        FileRetentionChecker checker = mock(FileRetentionChecker.class);
        when(retentionCheckers.orderedStream()).thenAnswer(invocation -> Stream.of(checker));
        when(checker.findLockedFiles(any())).thenReturn(Map.of(25L, "已定稿报告的交付物"));

        String result = job.execute(null);

        assertTrue(result.contains("物理删除 1 个、失败 0 个、档案保留期挡住 1 个"), "实际：" + result);
        verify(client, never()).delete(eq("locked.jpg"));
        verify(client).delete(eq("free.jpg"));
        verify(fileMapper, never()).deletePhysicallyById(eq(25L));
        verify(fileMapper).deletePhysicallyById(eq(26L));
    }

    @Test
    @DisplayName("默认窗口与上限是钉住的常量——改它们等于改平台的删除语义")
    void theDefaultsArePinned() {
        assertEquals(7, FilePhysicalDeleteJob.DEFAULT_DELAY_DAYS,
                "方案 §11.12 第 ② 步写的默认值就是 7 天");
        assertEquals(365, FilePhysicalDeleteJob.MAX_DELAY_DAYS);
        assertEquals(500, FilePhysicalDeleteJob.BATCH_LIMIT);
    }

    private static FileDO file(Long id, Long configId, String path) {
        return file(id, configId, path, TENANT_A);
    }

    private static FileDO file(Long id, Long configId, String path, Long tenantId) {
        FileDO file = new FileDO();
        file.setId(id);
        file.setConfigId(configId);
        file.setPath(path);
        file.setName(path);
        file.setSize(1024L);
        file.setTenantId(tenantId);
        file.setUpdateTime(LocalDateTime.now().minusDays(30));
        return file;
    }

}
