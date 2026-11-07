package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link FileUsageLogServiceImpl} 的单元测试
 *
 * <h3>为什么这个类的测试几乎全在测「补默认值」和「拒绝写入」</h3>
 * 因为它的正常路径只有一句 {@code insert}。真正的风险全在两个方向上：
 * <ul>
 *   <li><b>补错</b>：DDL 上的 {@code NOT NULL DEFAULT} 让漏填静默通过，
 *       补出来的默认值直接进账单；</li>
 *   <li><b>该拒不拒</b>：一行 {@code meter_kind='RECONCILED'} 且 {@code actual_bytes=NULL}
 *       的流水会让对账 Job 永远跳过它，出账时按「已核实」取数就取到空。</li>
 * </ul>
 * 两种错法都不抛异常、不影响接口返回码，只在几个月后的对账现场暴露。
 *
 * @author 走进新时代
 */
public class FileUsageLogServiceImplTest extends BaseMockitoUnitTest {

    private static final Long LOGIN_USER_ID = 1024L;

    @InjectMocks
    private FileUsageLogServiceImpl fileUsageLogService;

    @Mock
    private FileUsageLogMapper fileUsageLogMapper;

    /**
     * 单价快照的取值点。🔴 不 stub：默认返回 {@code null}，
     * 于是 {@code price_snapshot} 留空 —— 与本类断言的其它字段无关，
     * 而「取单价」这一支由 {@code MeteringPriceResolverTest} 单独钉。
     * ⚠️ 这里 stub 了反而会被 STRICT_STUBS 判成多余的桩（大多数用例走不到那一句）
     */
    @Mock
    private MeteringPriceResolver meteringPriceResolver;

    @BeforeEach
    void setUpRetentionDays() {
        // @Value 在纯 Mockito 测试里不会注入，而这一列是 retention_days 的唯一来源。
        // 🔴 取一个与配置默认值不同的数，才能证明「写进去的是配置值」而不是「恰好等于默认值」
        ReflectionTestUtils.setField(fileUsageLogService, "retentionDays", 730);
    }

    // ==================== 必须拦住 ====================

    @Test
    @DisplayName("🔴 action 认不出来就拒绝写入——一个没人定价的动作悄悄落库，表现是账单上少一块且不报错")
    void rejectsUnknownAction() {
        FileUsageLogDO usageLog = download();
        usageLog.setAction("DOWNLOAD_OUT");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> fileUsageLogService.createUsageLog(usageLog));
        assertTrue(ex.getMessage().contains("DOWNLOAD_OUT"), ex.getMessage());
        verify(fileUsageLogMapper, never()).insert(any(FileUsageLogDO.class));
    }

    @Test
    @DisplayName("🔴 meterKind 强制显式传，不给默认值——账单上「暂估」与「已核实」必须分开列示")
    void rejectsBlankMeterKind() {
        FileUsageLogDO usageLog = download();
        usageLog.setMeterKind(null);
        assertThrows(IllegalArgumentException.class, () -> fileUsageLogService.createUsageLog(usageLog));

        usageLog.setMeterKind("  ");
        assertThrows(IllegalArgumentException.class, () -> fileUsageLogService.createUsageLog(usageLog));

        usageLog.setMeterKind("ACTUAL");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> fileUsageLogService.createUsageLog(usageLog));
        assertTrue(ex.getMessage().contains("ACTUAL"), ex.getMessage());

        verify(fileUsageLogMapper, never()).insert(any(FileUsageLogDO.class));
    }

    @Test
    @DisplayName("🔴 生下来就自称 RECONCILED 的流水必须拒绝——对账 Job 只处理 INTENT，会永远跳过它")
    void rejectsReconciledAtWriteTime() {
        FileUsageLogDO usageLog = download();
        usageLog.setMeterKind(FileUsageMeterKindEnum.RECONCILED.getMeterKind());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> fileUsageLogService.createUsageLog(usageLog));
        assertTrue(ex.getMessage().contains("RECONCILED"), ex.getMessage());
        verify(fileUsageLogMapper, never()).insert(any(FileUsageLogDO.class));
    }

    @Test
    @DisplayName("🔴 actual_bytes 只能由对账 Job 回填，写入时不许有值")
    void rejectsActualBytesAtWriteTime() {
        FileUsageLogDO usageLog = download();
        usageLog.setActualBytes(2048L);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> fileUsageLogService.createUsageLog(usageLog));
        assertTrue(ex.getMessage().contains("actualBytes"), ex.getMessage());
        verify(fileUsageLogMapper, never()).insert(any(FileUsageLogDO.class));
    }

    @Test
    @DisplayName("fileId / bizType / storageKind 三项无从推导，缺一项就失败")
    void rejectsMissingIndispensableFields() {
        FileUsageLogDO noFileId = download();
        noFileId.setFileId(null);
        assertThrows(IllegalArgumentException.class, () -> fileUsageLogService.createUsageLog(noFileId));

        FileUsageLogDO noBizType = download();
        noBizType.setBizType("  ");
        assertThrows(IllegalArgumentException.class, () -> fileUsageLogService.createUsageLog(noBizType));

        FileUsageLogDO noStorageKind = download();
        noStorageKind.setStorageKind(null);
        assertThrows(IllegalArgumentException.class, () -> fileUsageLogService.createUsageLog(noStorageKind));

        assertThrows(IllegalArgumentException.class, () -> fileUsageLogService.createUsageLog(null));

        verify(fileUsageLogMapper, never()).insert(any(FileUsageLogDO.class));
    }

    @Test
    @DisplayName("🔴 direction 显式传了一个认不出的值也要拒绝，不能悄悄当成 NA")
    void rejectsUnknownExplicitDirection() {
        FileUsageLogDO usageLog = download();
        usageLog.setDirection("DOWN");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> fileUsageLogService.createUsageLog(usageLog));
        assertTrue(ex.getMessage().contains("DOWN"), ex.getMessage());
        verify(fileUsageLogMapper, never()).insert(any(FileUsageLogDO.class));
    }

    // ==================== 补默认值 ====================

    @Test
    @DisplayName("🔴 direction 漏填时按动作推导，绝不落到 DDL 的 'NA'——那是账单上凭空少一块")
    void fillsDirectionFromAction() {
        assertDirectionFilled(FileUsageActionEnum.DOWNLOAD, FileUsageDirectionEnum.OUT);
        assertDirectionFilled(FileUsageActionEnum.PREVIEW, FileUsageDirectionEnum.OUT);
        assertDirectionFilled(FileUsageActionEnum.UPLOAD, FileUsageDirectionEnum.IN);
        assertDirectionFilled(FileUsageActionEnum.EXPORT, FileUsageDirectionEnum.OUT);
        // 转换产物留在对象存储里、字节已由 EXPORT 计过，NA 是正确答案
        assertDirectionFilled(FileUsageActionEnum.CONVERT, FileUsageDirectionEnum.NA);
        assertDirectionFilled(FileUsageActionEnum.OCR, FileUsageDirectionEnum.NA);
    }

    private void assertDirectionFilled(FileUsageActionEnum action, FileUsageDirectionEnum expected) {
        FileUsageLogDO usageLog = download();
        usageLog.setAction(action.getAction());
        usageLog.setDirection(null);

        FileUsageLogDO inserted = insertAndCapture(usageLog);
        assertEquals(expected.getDirection(), inserted.getDirection(),
                action.getAction() + " 漏填 direction 时被兜成了别的值");
    }

    @Test
    @DisplayName("显式传了 direction 就照写，不被动作的默认值覆盖——上行的转换产物这类组合要靠调用方表态")
    void keepsExplicitDirection() {
        FileUsageLogDO usageLog = download();
        usageLog.setAction(FileUsageActionEnum.CONVERT.getAction());
        usageLog.setDirection(FileUsageDirectionEnum.OUT.getDirection());

        assertEquals(FileUsageDirectionEnum.OUT.getDirection(), insertAndCapture(usageLog).getDirection());
    }

    @Test
    @DisplayName("clientType 漏填兜到 web——列是 NOT NULL，NULL 会让整条插入失败，于是「记不上账」")
    void fillsClientTypeWithWeb() {
        FileUsageLogDO usageLog = download();
        usageLog.setClientType(null);
        assertEquals(FileUsageClientTypeEnum.WEB.getClientType(), insertAndCapture(usageLog).getClientType());

        usageLog.setClientType("   ");
        assertEquals(FileUsageClientTypeEnum.WEB.getClientType(), insertAndCapture(usageLog).getClientType());

        // 显式传的值不被覆盖
        usageLog.setClientType(FileUsageClientTypeEnum.DESKTOP.getClientType());
        assertEquals(FileUsageClientTypeEnum.DESKTOP.getClientType(), insertAndCapture(usageLog).getClientType());
    }

    @Test
    @DisplayName("bytes 为 null 补 0——0 与「没采」在客户眼里是两件事，但列 NOT NULL，不补就整条插不进去")
    void fillsZeroBytes() {
        FileUsageLogDO directional = download();
        directional.setBytes(null);
        assertEquals(0L, insertAndCapture(directional).getBytes());

        // CONVERT 按次计费，bytes 为 0 是正常的，同样要补（但不该刷 WARN）
        FileUsageLogDO countBased = download();
        countBased.setAction(FileUsageActionEnum.CONVERT.getAction());
        countBased.setBytes(null);
        countBased.setPageCount(1);
        assertEquals(0L, insertAndCapture(countBased).getBytes());
    }

    @Test
    @DisplayName("status 与 retention_days 漏填时补上——retention_days 是快照，写进去就不随配置变")
    void fillsStatusAndRetentionSnapshot() {
        FileUsageLogDO usageLog = download();
        usageLog.setStatus(null);
        usageLog.setRetentionDays(null);

        FileUsageLogDO inserted = insertAndCapture(usageLog);
        assertEquals(FileUsageLogDO.STATUS_SUCCESS, inserted.getStatus());
        assertEquals(730, inserted.getRetentionDays(), "写进去的不是配置值，说明 retention_days 不是快照");

        // 显式给的值不被覆盖：失败的动作也要落行，且保留期可以逐行不同
        FileUsageLogDO explicit = download();
        explicit.setStatus(FileUsageLogDO.STATUS_FAILURE);
        explicit.setRetentionDays(30);
        explicit.setErrorMsg("403 Forbidden");

        FileUsageLogDO insertedExplicit = insertAndCapture(explicit);
        assertEquals(FileUsageLogDO.STATUS_FAILURE, insertedExplicit.getStatus());
        assertEquals(30, insertedExplicit.getRetentionDays());
    }

    // ==================== 审计字段 ====================

    @Test
    @DisplayName("🔴 审计字段手写而不是靠 @TableField(fill)——AppendOnlyDO 刻意不继承 BaseDO，框架不会填")
    void fillsAuditFieldsByHand() {
        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(LOGIN_USER_ID);

            FileUsageLogDO inserted = insertAndCapture(download());
            assertEquals(String.valueOf(LOGIN_USER_ID), inserted.getCreator());
            assertEquals(String.valueOf(LOGIN_USER_ID), inserted.getUpdater());
            assertNotNull(inserted.getCreateTime(), "create_time 是收费依据的事件时间，不能为 null");
            // 事件时间就是写入时间，不该是明天
            assertTrue(inserted.getCreateTime().isBefore(LocalDateTime.now().plusMinutes(1)));
        }
    }

    @Test
    @DisplayName("🔴 没有登录态时 creator 落空串而不是 null——分享链接的外部访问者没有账号，但这笔流量照样要记")
    void fillsEmptyOperatorForAnonymousAccess() {
        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

            FileUsageLogDO usageLog = download();
            usageLog.setUserId(null);

            FileUsageLogDO inserted = insertAndCapture(usageLog);
            assertEquals("", inserted.getCreator());
            assertEquals("", inserted.getUpdater());
            assertNull(inserted.getUserId(), "user_id 可空：DDL 就是这么设计的，别硬塞一个 0 进去");
        }
    }

    @Test
    @DisplayName("userId 有登录态时自动补，但调用方显式给的（例如分享链接的归属人）不被覆盖")
    void fillsUserIdFromLoginUnlessGiven() {
        try (MockedStatic<SecurityFrameworkUtils> security = mockStatic(SecurityFrameworkUtils.class)) {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(LOGIN_USER_ID);

            assertEquals(LOGIN_USER_ID, insertAndCapture(download()).getUserId());

            FileUsageLogDO explicit = download();
            explicit.setUserId(9527L);
            assertEquals(9527L, insertAndCapture(explicit).getUserId());
        }
    }

    @Test
    @DisplayName("🔴 id 显式清空——调用方可能复用查出来的 DO 当模板，带着 id 插入会撞主键，而报错看不出是这里")
    void clearsIdBeforeInsert() {
        FileUsageLogDO usageLog = download();
        usageLog.setId(9000000001L);

        FileUsageLogDO inserted = insertAndCapture(usageLog);
        // mock 的 insert 不回填主键，所以这里断言的是「传给 mapper 时 id 已经是 null」
        assertNull(inserted.getId());
        assertEquals(9000000002L, fileUsageLogService.createUsageLog(stubId(9000000002L)));
    }

    @Test
    @DisplayName("🔴 tenantId 不在 Service 里补——为 null 时租户插件填，没有上下文就让 NOT NULL 报错")
    void leavesTenantIdToTheTenantPlugin() {
        FileUsageLogDO usageLog = download();
        usageLog.setTenantId(null);
        assertNull(insertAndCapture(usageLog).getTenantId(),
                "Service 自己补 tenantId 的话，无主的计费流水就会被静默写进去；"
                        + "一行无主的流水比一次失败的上传危险得多");

        // 显式给了就照写（对账 Job 在 @TenantIgnore 线程里跑，需要自己带租户）
        FileUsageLogDO explicit = download();
        explicit.setTenantId(121L);
        assertEquals(121L, insertAndCapture(explicit).getTenantId());
    }

    // ==================== 纪律 ①：同生共死 ====================

    @Test
    @DisplayName("🔴 写库失败必须原样抛出去，不吞异常——计量漏记谁都找不回来，业务失败用户可以重试")
    void neverSwallowsInsertFailure() {
        DataAccessResourceFailureException boom = new DataAccessResourceFailureException("connection reset");
        doAnswer(invocation -> {
            throw boom;
        }).when(fileUsageLogMapper).insert(any(FileUsageLogDO.class));

        assertThrows(DataAccessResourceFailureException.class,
                () -> fileUsageLogService.createUsageLog(download()));
    }

    @Test
    @DisplayName("业务字段原样透传，Service 不改写调用方表过态的那些列")
    void passesThroughBusinessFields() {
        FileUsageLogDO usageLog = download();
        usageLog.setBizId(77L);
        usageLog.setDeptId(3L);
        usageLog.setPresignId("psn_abc123");
        usageLog.setPageCount(12);
        usageLog.setModelId("qwen-vl-max");
        usageLog.setTokenUsed(4096L);
        usageLog.setCost(new BigDecimal("0.036000"));
        usageLog.setDurationMs(812);
        usageLog.setRequestId("req_1");

        FileUsageLogDO inserted = insertAndCapture(usageLog);
        assertEquals(77L, inserted.getBizId());
        assertEquals(3L, inserted.getDeptId());
        assertEquals("psn_abc123", inserted.getPresignId());
        assertEquals(12, inserted.getPageCount());
        assertEquals("qwen-vl-max", inserted.getModelId());
        assertEquals(4096L, inserted.getTokenUsed());
        assertEquals(new BigDecimal("0.036000"), inserted.getCost());
        assertEquals(812, inserted.getDurationMs());
        assertEquals("req_1", inserted.getRequestId());
        assertEquals("QLZG_REPORT", inserted.getBizType());
    }

    // ==================== 辅助 ====================

    /** 一条最小可用的下行流水：除了 meterKind，其余靠 Service 补 */
    private static FileUsageLogDO download() {
        FileUsageLogDO usageLog = new FileUsageLogDO();
        usageLog.setFileId(2001L);
        usageLog.setBizType("QLZG_REPORT");
        usageLog.setStorageKind(20);
        usageLog.setAction(FileUsageActionEnum.DOWNLOAD.getAction());
        usageLog.setMeterKind(FileUsageMeterKindEnum.INTENT.getMeterKind());
        usageLog.setBytes(1024L);
        return usageLog;
    }

    /**
     * 调一次并抓出真正传给 mapper 的那个对象
     *
     * <p>🔴 用 {@code atLeastOnce} + {@code getValue()}（取最后一次）而不是 {@code verify(mock).insert(...)}：
     * 一个测试里常常连续调好几次（例如逐个动作断言默认方向），默认那次数校验会在第二次调用时炸掉，
     * 而炸出来的信息（Wanted 1 time but was 2 times）看着像被测代码重复写库。
     */
    private FileUsageLogDO insertAndCapture(FileUsageLogDO usageLog) {
        fileUsageLogService.createUsageLog(usageLog);
        ArgumentCaptor<FileUsageLogDO> captor = ArgumentCaptor.forClass(FileUsageLogDO.class);
        verify(fileUsageLogMapper, atLeastOnce()).insert(captor.capture());
        return captor.getValue();
    }

    private FileUsageLogDO stubId(long id) {
        FileUsageLogDO usageLog = download();
        doAnswer(invocation -> {
            invocation.getArgument(0, FileUsageLogDO.class).setId(id);
            return 1;
        }).when(fileUsageLogMapper).insert(any(FileUsageLogDO.class));
        return usageLog;
    }

}
