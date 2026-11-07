package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApi;
import cn.enlev.ainb.module.infra.api.metering.dto.FileUsageLogCreateReqDTO;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseEvidenceUploadRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMatchMapper;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_DUPLICATE_FINGERPRINT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ENTER_CONTEXT_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_EVIDENCE_FILE_EMPTY;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_EVIDENCE_FILE_TOO_LARGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_EVIDENCE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_LOCATION_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_REFERENCED_BY_MATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_RESTORE_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SHARED_ROW_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_TYPE_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_UNIT_PRICE_INCONSISTENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link QlzgCaseServiceImpl} 的单元测试
 *
 * <h3>🔴 挑用例的判据只有一条：<b>坏了会不会被发现</b></h3>
 * 与 {@code QlzgClientServiceImplTest} 同一条纪律。判重、单价这些坏了会当场报错，
 * 用户会来报 bug；而下面这几支坏了是<b>静默</b>的，所以它们各占一个用例：
 * <ul>
 *   <li><b>{@code sourceType} 能被 freely 指定</b> —— 一条手敲的案例标成 {@code API}，
 *       就同时躲开了 R47（判不到它）与闸 G-10（{@code source_id} 为空，拼不出署名），
 *       报告照出、两条闸都不亮。见 {@link #createRefusesANonManualSourceType()}。</li>
 *   <li><b>{@code id} 跟着 INSERT 一起进去</b> —— MP 会用给定的 id 而不是自增值，
 *       于是一个只带 {@code qlzg:case:create} 的请求能整行覆盖一条已存在的案例。
 *       见 {@link #createNeverCarriesTheSubmittedIdIntoTheInsert()}。</li>
 *   <li><b>清空清单把不可变列卷进去</b> —— 清掉 {@code entered_by} 之后披露文本变成
 *       「由（录入人未记录）于（录入时间未记录）人工搜集录入」，报告照出，
 *       质询时答不上是谁录的。见 {@link #updateClearsEmptiedColumnsButNeverTheImmutableOnes()}。</li>
 *   <li><b>还原价覆盖了单价</b> —— §1.4 配套 ② 白做：库里登记了真实价，
 *       算出来的还是做低后的那个。见 {@link #restoredPriceOverwritesNeitherTransactionPriceNorUnitPrice()}。</li>
 *   <li><b>认不出的经纬度回落成 0</b> —— 案例被算成在几内亚湾，
 *       而空间召回那一层把它当成一个真实坐标去比距离。
 *       见 {@link #unparsableCoordinatesAreRejectedNotZeroed()}。</li>
 * </ul>
 *
 * <h3>🔴 为什么是纯 Mockito 而不是 {@code BaseDbUnitTest}</h3>
 * 可见性那半个条件（{@code tenant_id = ? OR tenant_id IS NULL}）是<b>生成的 SQL</b>，
 * 只能在真库上验，那三条在 {@code QlzgCaseMapperTest} 里。
 * 本类验的是<b>组装与校验</b>：哪几列进了 SET 清单、哪几列被摘掉、哪个入参被拒。
 * 这两件事在 Mock 上验更直接 —— 用 {@code ArgumentCaptor} 拿到那个 DO 与那个
 * {@code LambdaUpdateWrapper}，读它的 {@code getSqlSet()} 就是<b>将要发出去的那一段 SQL</b>。
 *
 * @author 走进新时代
 */
public class QlzgCaseServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final Long USER_ID = 1024L;
    private static final Long CASE_ID = 555L;
    private static final Long FILE_ID = 8888L;
    private static final String CASE_KIND = "REAL_ESTATE_TRANSACTION";

    @InjectMocks
    private QlzgCaseServiceImpl caseService;

    @Mock
    private QlzgCaseMapper caseMapper;

    /**
     * 🔴 字段名必须与被测类里的 {@code @Resource} 字段名一致，否则 {@code @InjectMocks}
     * 注不进去（{@code QlzgResourceFieldNameGuardTest} 守的就是这件事）
     */
    @Mock
    private QlzgCaseMatchMapper caseMatchMapper;

    @Mock
    private FileApi fileApi;

    @Mock
    private FileUsageApi fileUsageApi;

    @Mock
    private QlzgClientTypeResolver clientTypeResolver;

    private MockedStatic<SecurityFrameworkUtils> security;

    /**
     * 注册 {@link QlzgCaseDO} 的 TableInfo
     *
     * <p>{@code updateCase} 末尾那条 {@code LambdaUpdateWrapper.set(列, null)} 要把
     * lambda 反解成列名，靠的是 {@code TableInfoHelper} 的缓存；纯 Mockito 测试
     * 没有 MyBatis 的启动过程去注册它。
     *
     * <p>🔴 只有<b>更新类的用例</b>会撞到这条，所以缺了它的症状是
     * 「新增与校验类全绿、更新类全红，报的还是 {@code MybatisPlusException}」——
     * 容易被误读成判定逻辑写错了。与 {@code QlzgFieldDefServiceImplTest} 同一写法。
     */
    @BeforeAll
    public static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), QlzgCaseDO.class);
    }

    @BeforeEach
    void setUp() {
        // 🔴 没有租户上下文时 getRequiredTenantId 抛的是「租户未传递」，
        //    会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
        // 🔴 lenient：只有走到「记录录入人」那一步的用例才用得上这个桩，
        //    而 STRICT_STUBS 会把用不上的桩直接报成失败
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
    }

    @AfterEach
    void tearDown() {
        security.close();
        TenantContextHolder.clear();
    }

    // ==================== 入口守卫：新增只能是 MANUAL ====================

    @Test
    @DisplayName("🔴 新增时传 API → 拒绝，且一行都不许落库（这是 R47 的入口守卫，不是「没做完」）")
    void createRefusesANonManualSourceType() {
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setSourceType("API");

        assertRejected(() -> caseService.createCase(reqVO), "只接受「人工录入」");
        // 🔴 必须验到「没落库」：这一支的危险不在于报错，而在于它<b>本来能存进去</b> ——
        //    存进去之后 R47 判不到它、闸 G-10 也拼不出署名，两条闸都不亮
        verifyNoInteractions(caseMapper, caseMatchMapper, fileApi);
    }

    @Test
    @DisplayName("🔴 新增时传 IMPORT 同样拒绝：批量导入的合规形状是「整批共用一份来源说明 + 挂一个数据源」")
    void createRefusesTheImportSourceTypeToo() {
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setSourceType("IMPORT");

        assertRejected(() -> caseService.createCase(reqVO), "只接受「人工录入」");
        verifyNoInteractions(caseMapper);
    }

    @Test
    @DisplayName("来源类型留空 / 空白 → 按 MANUAL 处理（§11.2.2 这条通道就是给人工录入用的）")
    void blankSourceTypeMeansManual() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setSourceType("   ");
        assertEquals(999L, caseService.createCase(reqVO));

        assertEquals("MANUAL", capturedInsert().getSourceType());
    }

    @Test
    @DisplayName("🔴 人工录入挂数据源 → 拒绝：那是伪造一个会带署名文本进报告的出处")
    void manualCaseCannotCarryASourceId() {
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setSourceId(7L);

        assertServiceException(() -> caseService.createCase(reqVO), CASE_SOURCE_TYPE_MISMATCH);
        verifyNoInteractions(caseMapper);
    }

    // ==================== 覆盖洞：id 不许跟着 INSERT 进去 ====================

    @Test
    @DisplayName("🔴 前端带着上一次的 id 调 /create → 落库时 id 必须是 null（否则 MP 会覆盖那一行）")
    void createNeverCarriesTheSubmittedIdIntoTheInsert() {
        stubFileVisible();
        // 🔴 用 AtomicReference 记下「insert 被调用的那一刻」的 id：
        //    MP 会在 insert 里回填自增值，所以事后再读 captor 里的对象已经看不出当时是什么
        AtomicReference<Long> idAtInsert = new AtomicReference<>();
        lenient().when(caseMapper.insert(any(QlzgCaseDO.class))).thenAnswer(invocation -> {
            QlzgCaseDO row = invocation.getArgument(0);
            idAtInsert.set(row.getId());
            row.setId(999L);
            return 1;
        });

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);
        caseService.createCase(reqVO);

        assertNull(idAtInsert.get(),
                "🔴 带着 id 插入的话 MP 会用这个 id 而不是自增值 —— 于是一个只带 "
                        + "qlzg:case:create 权限的请求能把一条已存在的案例整行覆盖掉");
    }

    // ==================== 佐证材料 ====================

    @Test
    @DisplayName("人工录入没有佐证附件 → CASE_EVIDENCE_REQUIRED")
    void manualCaseRequiresAnEvidenceFile() {
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setEvidenceFileId(null);

        assertServiceException(() -> caseService.createCase(reqVO), CASE_EVIDENCE_REQUIRED);
        verifyNoInteractions(caseMapper);
    }

    @Test
    @DisplayName("🔴 佐证附件编号在本机构查不到 → 拒绝（fileApi 刻意不抛，差集要自己算）")
    void evidenceFileMustBeVisibleToThisTenant() {
        when(fileApi.getFileList(List.of(FILE_ID))).thenReturn(List.of());

        assertRejected(() -> caseService.createCase(validReqVO()), "在本机构查不到");
        verifyNoInteractions(caseMapper);
    }

    @Test
    @DisplayName("传了附件但没选佐证类型 → 一句与「没上传」不同的话（否则用户会反复检查上传框）")
    void evidenceKindIsRequiredOnceAFileIsGiven() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setEvidenceKind(null);

        assertRejected(() -> caseService.createCase(reqVO), "没有选择佐证类型");
    }

    @Test
    @DisplayName("佐证类型认不出来 → 拒绝并列出可选值")
    void unknownEvidenceKindIsRejected() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setEvidenceKind("PHOTO");

        assertRejected(() -> caseService.createCase(reqVO), "佐证类型（PHOTO）不认识");
    }

    // ==================== 佐证材料上传（屏 2 / 导入向导） ====================

    /**
     * <h3>🔴 这一节里只有一支坏了会<b>报错</b>，其余四支都是静默的</h3>
     * 「超体量」坏了，Spring 那道 16 MB 会兜住，用户看到「系统异常」——难看但能发现。
     * 而下面四支坏了<b>没有任何一处会亮</b>：
     * <ul>
     *   <li><b>{@code bizType} 落进 {@code INFRA_COMMON}</b>：存储快照里「案例佐证」恒为 0，
     *       文件照样能下载、案例照样能保存。要等客户拿着账单问才发现。
     *       见 {@link #uploadStampsTheCaseEvidenceBizTypeAndItsOwnDirectory()}。</li>
     *   <li><b>少一行计量</b>：{@code TRAFFIC_IN_GB} 的判据是
     *       {@code action='UPLOAD' AND direction='IN'}，缺行不会报错，只会让账单偏低。
     *       见 {@link #uploadWritesAMeteringRowLikeTheMaterialPathDoes()}。</li>
     *   <li><b>空文件被存下来</b>：这条案例从此「有佐证材料」，R47 判它披露齐全、
     *       复核也过，而那份佐证打开是 0 字节。见
     *       {@link #emptyUploadIsRejectedBeforeTouchingStorage()}。</li>
     *   <li><b>上传流读失败被当成 0 字节存下来</b>：与上一条同一个后果，
     *       但触发条件在客户端（连接中断、临时文件被清理），更难复现。见
     *       {@link #anUnreadableUploadStreamIsRejectedNotStoredAsZeroBytes()}。</li>
     * </ul>
     */
    @Test
    @DisplayName("🔴 bizType 写死成 QLZG_CASE_EVIDENCE、目录写死成 qlzg/case-evidence——"
            + "落进 INFRA_COMMON 的话存储账单里「案例佐证」永远是 0，且不报错")
    void uploadStampsTheCaseEvidenceBizTypeAndItsOwnDirectory() {
        byte[] content = "一份合同扫描件".getBytes(StandardCharsets.UTF_8);
        FileRespDTO stored = new FileRespDTO();
        stored.setId(FILE_ID);
        stored.setName("合同扫描件.pdf");
        stored.setSize((long) content.length);
        stored.setUrl("http://minio/ainb/qlzg/case-evidence/合同扫描件.pdf");
        when(fileApi.uploadFile(any(byte[].class), any(), any(), any(), any())).thenReturn(stored);
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);

        QlzgCaseEvidenceUploadRespVO respVO = caseService.uploadEvidence(
                new MockMultipartFile("file", "合同扫描件.pdf", "application/pdf", content));

        ArgumentCaptor<byte[]> contentCaptor = ArgumentCaptor.forClass(byte[].class);
        ArgumentCaptor<String> directoryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> bizTypeCaptor = ArgumentCaptor.forClass(String.class);
        verify(fileApi).uploadFile(contentCaptor.capture(), eq("合同扫描件.pdf"),
                directoryCaptor.capture(), eq("application/pdf"), bizTypeCaptor.capture());
        assertEquals("QLZG_CASE_EVIDENCE", bizTypeCaptor.getValue(),
                "bizType 必须是案例佐证；落进 INFRA_COMMON 的话存储快照归不了类、过堆下载白名单也命中不了");
        assertEquals("qlzg/case-evidence", directoryCaptor.getValue(),
                "目录由服务端写死；让前端指定的话佐证材料会被写进 qlzg/material/…，与项目资料混在一起");
        assertEquals(content.length, contentCaptor.getValue().length);
        // 出去的那四样：fileId 是 evidenceFileId 要填的值，其余三样只为在界面上回显
        assertEquals(FILE_ID, respVO.getFileId());
        assertEquals("合同扫描件.pdf", respVO.getFileName());
        assertEquals((long) content.length, respVO.getFileSize());
        assertEquals("http://minio/ainb/qlzg/case-evidence/合同扫描件.pdf", respVO.getUrl());
        verifyNoInteractions(caseMapper);
    }

    /**
     * 🔴 与资料上传（{@code QlzgMaterialServiceImpl#record}）同一口径，但三处刻意不同
     *
     * <p>全仓此前只有资料上传写 UPLOAD 行，于是「用户把字节传上来」这一个动作
     * 在两个入口一个入账一个不入账。少记的表现是账单比实际小 ——
     * {@code TRAFFIC_IN_GB} 的判据是 {@code action='UPLOAD' AND direction='IN'}，
     * 缺行不报错、不写日志，只是那一格数字偏低。
     */
    @Test
    @DisplayName("🔴 佐证上传也写一行 infra_file_usage_log——"
            + "全仓此前只有资料上传写，同一个动作两个入口一个入账一个不入账")
    void uploadWritesAMeteringRowLikeTheMaterialPathDoes() {
        byte[] content = "一份合同扫描件".getBytes(StandardCharsets.UTF_8);
        FileRespDTO stored = new FileRespDTO();
        stored.setId(FILE_ID);
        stored.setConfigId(29L);
        stored.setName("合同扫描件.pdf");
        stored.setSize((long) content.length);
        when(fileApi.uploadFile(any(byte[].class), any(), any(), any(), any())).thenReturn(stored);
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.DESKTOP);

        caseService.uploadEvidence(
                new MockMultipartFile("file", "合同扫描件.pdf", "application/pdf", content));

        ArgumentCaptor<FileUsageLogCreateReqDTO> captor =
                ArgumentCaptor.forClass(FileUsageLogCreateReqDTO.class);
        verify(fileUsageApi).createFileUsageLog(captor.capture());
        FileUsageLogCreateReqDTO usage = captor.getValue();
        assertEquals(FILE_ID, usage.getFileId());
        assertEquals(29L, usage.getConfigId(), "没有 configId 就归不到那台存储，账单按存储器出不了");
        assertEquals("QLZG_CASE_EVIDENCE", usage.getBizType());
        assertEquals("UPLOAD", usage.getAction());
        assertEquals("IN", usage.getDirection(),
                "TRAFFIC_IN_GB 的判据是 action='UPLOAD' AND direction='IN'，少一个就归不进上行流量");
        assertEquals((long) content.length, usage.getBytes());
        assertEquals("RELAY", usage.getMeterKind(),
                "字节走的是服务端过堆，不是 presign 直传，没有「意图 vs 实际」需要事后对账");
        assertEquals("desktop", usage.getClientType(),
                "端标识只能问 QlzgClientTypeResolver：资料行与计量行两处各推一遍就会漂移");
        assertEquals(USER_ID, usage.getUserId());
        // 🔴 bizId 刻意留 NULL：此刻案例行还不存在，这个端点只把 fileId 交回给前端，
        //    它随后才落进 QlzgCaseSaveReqVO.evidenceFileId；而 FileUsageApi 只有
        //    createFileUsageLog 一个方法、这张表 append-only，没有「事后补 bizId」这条路。
        //    少一个 bizId 的代价是归不到具体案例，但它仍然计入 TRAFFIC_IN_GB
        assertNull(usage.getBizId());
    }

    @Test
    @DisplayName("🔴 0 字节的文件不入库：存下来之后这条案例就「有佐证」了，R47 判它披露齐全、复核也过")
    void emptyUploadIsRejectedBeforeTouchingStorage() {
        assertServiceException(() -> caseService.uploadEvidence(
                        new MockMultipartFile("file", "空文件.pdf", "application/pdf", (byte[]) null)),
                CASE_EVIDENCE_FILE_EMPTY, "空文件.pdf");

        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("压根没选文件 → 同一句话（这一支是前端把按钮放开时才可能走到）")
    void absentUploadIsRejectedToo() {
        assertServiceException(() -> caseService.uploadEvidence(null), CASE_EVIDENCE_FILE_EMPTY, "");

        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("超体量 → CASE_EVIDENCE_FILE_TOO_LARGE，且一个字节的存储都没写"
            + "（10 MB 刻意小于 Spring 的 16 MB：撞 Spring 那道抛的异常没有 qlzg 错误码）")
    void oversizeUploadIsRejectedWithAQlzgCode() {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("整本扫描件.pdf");
        when(file.getSize()).thenReturn(11L * 1024 * 1024);

        assertServiceException(() -> caseService.uploadEvidence(file),
                CASE_EVIDENCE_FILE_TOO_LARGE, "整本扫描件.pdf", 11L, 10);

        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("🔴 上传流读失败 → 拒绝，不是当成 0 字节存下来（真原因在日志里，文案只说可行动的那句）")
    void anUnreadableUploadStreamIsRejectedNotStoredAsZeroBytes() throws IOException {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("合同扫描件.pdf");
        when(file.getSize()).thenReturn(2048L);
        when(file.getInputStream()).thenThrow(new IOException("临时文件已被清理"));

        assertServiceException(() -> caseService.uploadEvidence(file),
                CASE_EVIDENCE_FILE_EMPTY, "合同扫描件.pdf");

        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("没带文件名的上传 → 落一个能显示的名字（否则台账与披露文本里那一栏是空的）")
    void aFileNamelessUploadGetsADisplayName() {
        FileRespDTO stored = new FileRespDTO();
        stored.setId(FILE_ID);
        when(fileApi.uploadFile(any(byte[].class), any(), any(), any(), any())).thenReturn(stored);
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);

        caseService.uploadEvidence(
                new MockMultipartFile("file", "", "image/png", new byte[]{1, 2, 3}));

        verify(fileApi).uploadFile(any(byte[].class), eq("未命名的佐证材料"),
                any(), any(), eq("QLZG_CASE_EVIDENCE"));
        // 🔴 stored.getSize() 为 NULL 时 bytes 也跟着 NULL（那一列可空），不是抛 NPE 把上传打回去
        ArgumentCaptor<FileUsageLogCreateReqDTO> captor =
                ArgumentCaptor.forClass(FileUsageLogCreateReqDTO.class);
        verify(fileUsageApi).createFileUsageLog(captor.capture());
        assertNull(captor.getValue().getBytes());
    }

    // ==================== §1.4 配套 ②：做低还原登记 ====================

    @Test
    @DisplayName("填了还原价但没写理由 → CASE_RESTORE_REASON_REQUIRED")
    void restoredPriceRequiresAReason() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setRealPriceRestored(new BigDecimal("4200000"));
        reqVO.setRestoreReason(null);

        assertServiceException(() -> caseService.createCase(reqVO), CASE_RESTORE_REASON_REQUIRED);
    }

    @Test
    @DisplayName("🔴 反向也拦：只留理由不留还原价 → 一行读起来像做过还原、却看不到还原成多少")
    void reasonWithoutARestoredPriceIsRejected() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setRealPriceRestored(null);
        reqVO.setRestoreReason("合同价系为避税做低");

        // 🔴 这一支对应的是前端那个「□ 做低还原」勾选框：取消勾选会清掉还原价，
        //    而理由框里的字不会跟着清。不拦的话库里就留下一行孤立的理由
        assertRejected(() -> caseService.createCase(reqVO), "填了还原理由但没有填");
    }

    @Test
    @DisplayName("🔴 还原价既不覆盖成交价、也不覆盖单价——单价永远是「成交价的单价」")
    void restoredPriceOverwritesNeitherTransactionPriceNorUnitPrice() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setTransactionPrice(new BigDecimal("3800000"));
        reqVO.setBuildingArea(new BigDecimal("100"));
        reqVO.setUnitPrice(null);
        reqVO.setRealPriceRestored(new BigDecimal("4200000"));
        reqVO.setRestoreReason("合同价系为避税做低，真实成交价见中介出具的成交确认单");
        caseService.createCase(reqVO);

        QlzgCaseDO row = capturedInsert();
        assertEquals(new BigDecimal("3800000"), row.getTransactionPrice(),
                "🔴 三十年后被质询「凭什么说这条案例成交 380 万」，必须拿得出那个 380 万");
        assertEquals(new BigDecimal("4200000"), row.getRealPriceRestored());
        assertEquals(0, new BigDecimal("38000.00").compareTo(row.getUnitPrice()),
                "🔴 给 I2-c 的硬约定：还原价非空时，比较法用的单价必须由 "
                        + "realPriceRestored / buildingArea 现算，而不是读 unitPrice");
    }

    // ==================== 单价 ====================

    @Test
    @DisplayName("单价留空 → 由「成交价 ÷ 建筑面积」算出，保留两位（与 decimal(18,2) 对齐）")
    void unitPriceIsComputedWhenAbsent() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setTransactionPrice(new BigDecimal("3805123"));
        reqVO.setBuildingArea(new BigDecimal("89.50"));
        reqVO.setUnitPrice(null);
        caseService.createCase(reqVO);

        assertEquals(new BigDecimal("42515.34"), capturedInsert().getUnitPrice());
    }

    @Test
    @DisplayName("单价填了且在 5% 以内 → 用填的那个（给「来源把面积四舍五入过」留的口子）")
    void submittedUnitPriceWithinToleranceIsKept() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setTransactionPrice(new BigDecimal("3000000"));
        reqVO.setBuildingArea(new BigDecimal("100"));
        reqVO.setUnitPrice(new BigDecimal("30100"));   // 算出来是 30000.00，差 0.33%
        caseService.createCase(reqVO);

        assertEquals(new BigDecimal("30100"), capturedInsert().getUnitPrice());
    }

    @Test
    @DisplayName("🔴 单价差出 5% → 拒绝（这一支抓的是「数量级填错」，它否则会静默污染召回打分）")
    void submittedUnitPriceBeyondToleranceIsRejected() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setTransactionPrice(new BigDecimal("3000000"));
        reqVO.setBuildingArea(new BigDecimal("100"));
        // 算出来是 30000.00 元/㎡，填的是 3000.00 —— 差一个数量级。
        // 🔴 偏差百分比刻意挑一个除得尽的（27000 × 100 ÷ 30000 = 90.0）：
        //    挑一个要四舍五入的值，断言就会跟着 RoundingMode 走，
        //    哪天有人把 HALF_UP 改成 DOWN，这条测试红得像是「单价校验坏了」
        reqVO.setUnitPrice(new BigDecimal("3000.00"));

        assertServiceException(() -> caseService.createCase(reqVO),
                CASE_UNIT_PRICE_INCONSISTENT, "90.0", "3000.00", "30000.00");
        verify(caseMapper, never()).insert(any(QlzgCaseDO.class));
    }

    // ==================== 经纬度 ====================

    @Test
    @DisplayName("🔴 lng / lat 写反 → CASE_LOCATION_INVALID（写反之后中国境内的 lat 会变成 120）")
    void swappedCoordinatesAreRejected() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setCommunityName("万科城市花园");
        reqVO.setLocation(Map.of("lng", new BigDecimal("30.28"), "lat", new BigDecimal("120.09")));

        assertServiceException(() -> caseService.createCase(reqVO),
                CASE_LOCATION_INVALID, "万科城市花园");
    }

    @Test
    @DisplayName("🔴 字符串坐标转成 BigDecimal、多余的键丢掉——存字符串会让 ST_Distance_Sphere 静默返回 NULL")
    void stringCoordinatesBecomeBigDecimalAndExtraKeysAreDropped() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setLocation(Map.of("lng", "120.09", "lat", 30.28, "precision", 6));
        caseService.createCase(reqVO);

        Map<String, Object> location = capturedInsert().getLocation();
        assertNotNull(location);
        assertEquals(2, location.size(), "🔴 只留 {lng, lat}：多出来的键会在库里一直躺着，"
                + "看起来像是有用，而下一个人不敢删");
        assertInstanceOf(BigDecimal.class, location.get("lng"));
        assertEquals(new BigDecimal("120.09"), location.get("lng"),
                "🔴 不能走 doubleValue：那会把 120.09 变成 120.090000000000003410605131648480892181396484375");
        assertEquals(new BigDecimal("30.28"), location.get("lat"));
    }

    @Test
    @DisplayName("🔴 认不出的坐标一律拒绝，绝不回落成 0（0 会把案例算到几内亚湾，而空间召回当真坐标用）")
    void unparsableCoordinatesAreRejectedNotZeroed() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        // 🔴 刻意把小区名清空：报错文案里的「案例 XXX」走的是 caseLabel（小区名 → 坐落地址 → 兜底），
        //    而 validReqVO 带了小区名，留着就永远验不到「只有坐落地址」这一支 ——
        //    那正是 §11.2.2 屏 1 允许的形状（只填坐落地址不填经纬度、也不填小区名）
        reqVO.setCommunityName(null);
        reqVO.setAddress("杭州市西湖区文一西路 100 号");
        reqVO.setLocation(Map.of("lng", "东经 120 度", "lat", "30.28"));

        assertServiceException(() -> caseService.createCase(reqVO),
                CASE_LOCATION_INVALID, "杭州市西湖区文一西路 100 号");
    }

    @Test
    @DisplayName("经纬度整个留空是允许的（只填坐落地址不填经纬度）")
    void absentLocationIsAllowed() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setLocation(Map.of());
        caseService.createCase(reqVO);

        assertNull(capturedInsert().getLocation());
    }

    // ==================== attrs ====================

    @Test
    @DisplayName("🔴 attrs 只丢「没填的键」，全空则存 NULL——一个「空」有两种存法的话每个读它的地方都要认两种")
    void absentAttrValuesAreDroppedAndAllAbsentBecomesNull() {
        stubFileVisible();
        stubInsertAssignsId(999L);

        QlzgCaseSaveReqVO withSomeBlank = validReqVO();
        withSomeBlank.setAttrs(Map.of("land_area", 1200, "note", "  ", "empty", Map.of()));
        caseService.createCase(withSomeBlank);

        QlzgCaseSaveReqVO allBlank = validReqVO();
        allBlank.setAttrs(Map.of("note", ""));
        caseService.createCase(allBlank);

        // 🔴 本用例里插了两行，所以不能用 capturedInsert()（那个断言「恰好一次」）：
        //    两次调用共用同一个 captor，取 getAllValues 按调用顺序拿
        ArgumentCaptor<QlzgCaseDO> captor = ArgumentCaptor.forClass(QlzgCaseDO.class);
        verify(caseMapper, times(2)).insert(captor.capture());
        assertEquals(Map.of("land_area", 1200), captor.getAllValues().get(0).getAttrs());
        assertNull(captor.getAllValues().get(1).getAttrs());
    }

    // ==================== 登录上下文与核实状态 ====================

    @Test
    @DisplayName("🔴 没有登录用户 → CASE_ENTER_CONTEXT_MISSING（不是「表单缺了录入人」那一条）")
    void createWithoutALoginUserFailsWithItsOwnCode() {
        stubFileVisible();
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

        assertServiceException(() -> caseService.createCase(validReqVO()), CASE_ENTER_CONTEXT_MISSING);
        verify(caseMapper, never()).insert(any(QlzgCaseDO.class));
    }

    @Test
    @DisplayName("🔴 isVerified 恒为「未核实」：打分表里它值 10 分，一个能自己勾的 10 分等于白送")
    void isVerifiedIsAlwaysNoOnCreate() {
        stubFileVisible();
        stubInsertAssignsId(999L);
        caseService.createCase(validReqVO());

        assertEquals(QlzgCaseDO.VERIFIED_NO, capturedInsert().getIsVerified());
        assertEquals(USER_ID, capturedInsert().getEnteredBy());
        assertNotNull(capturedInsert().getEnteredAt());
        assertNull(capturedInsert().getTenantId(),
                "🔴 tenant_id 刻意不赋值，交给拦截器填成当前租户 → 落进本机构私有库（§1.4 配套 ③）");
    }

    // ==================== 指纹查重 ====================

    @Test
    @DisplayName("🔴 指纹撞车 → 报错文案里只露前 12 位（64 位全贴出来对用户是噪音）")
    void duplicateFingerprintIsRejectedWithATwelveCharHint() {
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        String fingerprint = QlzgCaseFingerprint.of(probeOf(reqVO));
        assertNotNull(fingerprint);
        when(caseMapper.countByFingerprint(TENANT_ID, fingerprint, null)).thenReturn(1L);

        assertServiceException(() -> caseService.createCase(reqVO),
                CASE_DUPLICATE_FINGERPRINT, fingerprint.substring(0, 12));
        verify(caseMapper, never()).insert(any(QlzgCaseDO.class));
    }

    @Test
    @DisplayName("🔴 修改时查重把自己排除在外（否则改一下备注就报「已存在指纹相同的案例」）")
    void updateExcludesItselfFromTheDuplicateCheck() {
        stubExistingPrivateCase();
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);

        caseService.updateCase(reqVO);

        verify(caseMapper).countByFingerprint(eq(TENANT_ID), any(), eq(CASE_ID));
    }

    // ==================== 更新：不可变列与清空清单 ====================

    @Test
    @DisplayName("🔴 共享库的行改不了（拦截器兜不住：updateById 影响 0 行、不抛异常，用户看到「保存成功」）")
    void updateOnASharedRowIsRefused() {
        QlzgCaseDO shared = privateCase();
        shared.setTenantId(null);
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(shared);
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);

        assertServiceException(() -> caseService.updateCase(reqVO), CASE_SHARED_ROW_IMMUTABLE);
        verifyNoInteractions(fileApi);
        verify(caseMapper, never()).updateById(any(QlzgCaseDO.class));
    }

    @Test
    @DisplayName("案例不存在 → CASE_NOT_EXISTS")
    void updateOnAMissingRowIsRefused() {
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(null);
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);

        assertServiceException(() -> caseService.updateCase(reqVO), CASE_NOT_EXISTS);
    }

    @Test
    @DisplayName("🔴 七个不可变列被摘成 null，于是它们压根不出现在 UPDATE 的 SET 清单里")
    void updateStripsTheImmutableColumns() {
        stubExistingPrivateCase();
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);

        caseService.updateCase(reqVO);

        QlzgCaseDO written = capturedUpdate();
        assertEquals(CASE_ID, written.getId());
        assertNull(written.getTenantId(), "提升为共享库要单独的动作（CASE_TENANT_PROMOTE_NOT_ALLOWED）");
        assertNull(written.getSourceType(), "改了它会翻转适用哪条披露路径");
        assertNull(written.getSourceId());
        assertNull(written.getEnteredBy(), "披露文本逐字引用它");
        assertNull(written.getEnteredAt());
        assertNull(written.getIsVerified());
        assertNull(written.getConfidence());
    }

    @Test
    @DisplayName("🔴 第二条 UPDATE 清掉「本次入参为空」的列，但绝不清那七个不可变列")
    void updateClearsEmptiedColumnsButNeverTheImmutableOnes() {
        QlzgCaseDO existing = privateCase();
        existing.setRestoreReason("上一版写着的还原理由");
        existing.setRealPriceRestored(new BigDecimal("4200000"));
        existing.setFloorInfo("6/18");
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(existing);
        stubFileVisible();

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);
        // 🔴 这就是「取消勾选『□ 做低还原』」之后的入参形状：还原价与理由都没了
        reqVO.setRealPriceRestored(null);
        reqVO.setRestoreReason(null);
        reqVO.setFloorInfo(null);
        caseService.updateCase(reqVO);

        String sqlSet = capturedClearWrapper().getSqlSet();
        assertTrue(sqlSet.contains("real_price_restored"), "还原价必须被清成 SQL NULL");
        assertTrue(sqlSet.contains("restore_reason"), "还原理由必须被清成 SQL NULL");
        assertTrue(sqlSet.contains("floor_info"));
        // 🔴 这五条才是本用例的主要内容。清空清单若是「遍历所有为 null 的字段」，
        //    这五列会被一起卷进去 —— 而清掉 entered_by 的后果是披露文本变成
        //    「由（录入人未记录）于（录入时间未记录）人工搜集录入」，报告照出，
        //    质询时答不上是谁录的。且它是在有人给 DO 加一个新字段的那一天静默发生的
        assertFalse(sqlSet.contains("entered_by"), "🔴 清了它，披露就再也署不出名");
        assertFalse(sqlSet.contains("entered_at"));
        assertFalse(sqlSet.contains("source_type"));
        assertFalse(sqlSet.contains("tenant_id"));
        assertFalse(sqlSet.contains("is_verified"));
    }

    @Test
    @DisplayName("🔴 入参全都填着时不发第二条 UPDATE（少一条无谓的写，也少一次「误清」的机会）")
    void noClearStatementWhenNothingWasEmptied() {
        stubExistingPrivateCase();
        stubFileVisible();
        QlzgCaseSaveReqVO reqVO = fullyPopulatedReqVO();
        reqVO.setId(CASE_ID);

        caseService.updateCase(reqVO);

        verify(caseMapper, never()).update(any(), any(LambdaUpdateWrapper.class));
    }

    @Test
    @DisplayName("来源类型建了就不能改：静默忽略的话客户端以为改成功了，而库里没变")
    void updateRefusesToChangeTheSourceType() {
        stubExistingPrivateCase();
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);
        reqVO.setSourceType("API");

        assertRejected(() -> caseService.updateCase(reqVO), "来源类型建了就不能改");
        verify(caseMapper, never()).updateById(any(QlzgCaseDO.class));
    }

    @Test
    @DisplayName("🔴 非人工录入的行改不了数据源：换一个就等于替一份已经出稿的报告改了署名")
    void updateRefusesToChangeTheSourceId() {
        QlzgCaseDO existing = privateCase();
        existing.setSourceType("DISCLOSURE");
        existing.setSourceId(7L);
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(existing);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);
        reqVO.setSourceType("DISCLOSURE");
        reqVO.setSourceId(8L);
        reqVO.setEvidenceFileId(null);      // 🔴 非人工录入不要求佐证
        reqVO.setEvidenceKind(null);

        assertRejected(() -> caseService.updateCase(reqVO), "数据源建了就不能改");
        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("🔴 非人工录入的行编辑时不去查数据源还在不在（停用只是「不再允许新案例挂上来」，"
            + "拦住编辑会把「历史案例的出处照常显示」变成「历史案例改不了」）")
    void updateOfANonManualRowNeverConsultsTheSourceRegistry() {
        QlzgCaseDO existing = privateCase();
        existing.setSourceType("DISCLOSURE");
        existing.setSourceId(7L);
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(existing);

        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setId(CASE_ID);
        reqVO.setSourceType("DISCLOSURE");
        reqVO.setSourceId(7L);
        reqVO.setEvidenceFileId(null);
        reqVO.setEvidenceKind(null);
        caseService.updateCase(reqVO);

        // 🔴 source_id 既不在 updateById 的 SET 清单里（被 stripImmutable 摘成 null），
        //    也不在第二条清空语句里（手写枚举的 21 列不含它）。
        //    两处都不含，才叫「改不了」；只有一处不含的话，另一处就是绕过它的通道
        assertNull(capturedUpdate().getSourceId());
        assertFalse(capturedClearWrapper().getSqlSet().contains("source_id"));
        // 🔴 本模块【压根没有注入】QlzgCaseSourceService：新增只能是 MANUAL、
        //    更新时出处不可变，所以没有任何一条可达的分支需要去查数据源。
        //    写一段「校验数据源还启不启用」的代码，就是一个永远不被执行的 if
        verifyNoInteractions(fileApi);
    }

    // ==================== 删除 ====================

    @Test
    @DisplayName("🔴 已被测算召回结果引用的案例不能删（I2-b 期计数恒为 0，但校验现在就写）")
    void deleteIsRefusedWhenReferencedByAMatch() {
        stubExistingPrivateCase();
        when(caseMatchMapper.countByCaseId(CASE_ID)).thenReturn(3L);

        assertServiceException(() -> caseService.deleteCase(CASE_ID), CASE_REFERENCED_BY_MATCH, 3L);
        verify(caseMapper, never()).deleteById(CASE_ID);
    }

    @Test
    @DisplayName("共享库的行删不了")
    void deleteOnASharedRowIsRefused() {
        QlzgCaseDO shared = privateCase();
        shared.setTenantId(null);
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(shared);

        assertServiceException(() -> caseService.deleteCase(CASE_ID), CASE_SHARED_ROW_IMMUTABLE);
        verifyNoInteractions(caseMatchMapper);
        verify(caseMapper, never()).deleteById(CASE_ID);
    }

    @Test
    @DisplayName("没人引用的私有案例可以删")
    void deleteSucceedsWhenNothingReferencesIt() {
        stubExistingPrivateCase();
        when(caseMatchMapper.countByCaseId(CASE_ID)).thenReturn(0L);

        caseService.deleteCase(CASE_ID);

        verify(caseMapper).deleteById(CASE_ID);
    }

    // ==================== 屏 3 的披露预览 ====================

    @Test
    @DisplayName("🔴 预览不被校验挡住：评估师还在填，填一半也要能看到这段文本长什么样")
    void disclosurePreviewIsNotBlockedByValidation() {
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setEvidenceFileId(null);      // 🔴 这一份入参拿去 createCase 会被拒
        reqVO.setEvidenceKind(null);
        reqVO.setCommunityName("万科城市花园");
        reqVO.setTransactionDate(LocalDate.of(2026, 3, 15));

        String text = caseService.buildDisclosureText(reqVO, "张三");

        assertNotNull(text);
        assertTrue(text.contains("万科城市花园"), "坐落优先用小区名——它是 R03 的比对基准");
        assertTrue(text.contains("张三"));
        assertTrue(text.contains("2026-03-15"));
        assertTrue(text.contains("未经独立核实"), "🔴 这一句是写死的，不跟着 is_verified 变");
        verifyNoInteractions(caseMapper, caseMatchMapper, fileApi);
    }

    @Test
    @DisplayName("预览里录入人取不到时兜底成一句人话（预览不该把保存按钮挡住）")
    void disclosurePreviewFallsBackWhenThereIsNoNickname() {
        String text = caseService.buildDisclosureText(validReqVO(), null);

        assertNotNull(text);
        assertTrue(text.contains("（录入人未记录）"));
    }

    // ==================== 夹具 ====================

    private QlzgCaseSaveReqVO validReqVO() {
        QlzgCaseSaveReqVO reqVO = new QlzgCaseSaveReqVO();
        reqVO.setCaseKind(CASE_KIND);
        reqVO.setCityCode("330100");
        reqVO.setCommunityName("万科城市花园");
        reqVO.setAddress("杭州市西湖区文一西路 100 号");
        reqVO.setPurpose("住宅");
        reqVO.setRightType("出让");
        reqVO.setTransactionDate(LocalDate.of(2026, 3, 15));
        reqVO.setTransactionPrice(new BigDecimal("3000000"));
        reqVO.setBuildingArea(new BigDecimal("100"));
        reqVO.setEvidenceFileId(FILE_ID);
        reqVO.setEvidenceKind("SCREENSHOT");
        return reqVO;
    }

    /**
     * 一份每一列都填着的入参：用来验「没有列被清空时不发第二条 UPDATE」
     *
     * <p>🔴 这里<b>必须</b>逐列填满，而不能复用 {@link #validReqVO()} 再补几个：
     * 漏一列的话那条测试会因为「有一列确实是空的」而发出第二条 UPDATE，
     * 断言就红了 —— 红得莫名其妙，看起来像是清空清单写错了。
     */
    private QlzgCaseSaveReqVO fullyPopulatedReqVO() {
        QlzgCaseSaveReqVO reqVO = validReqVO();
        reqVO.setDistrictCode("330106");
        reqVO.setLocation(Map.of("lng", "120.09", "lat", "30.28"));
        reqVO.setUnitPrice(new BigDecimal("30000"));
        reqVO.setRealPriceRestored(new BigDecimal("4200000"));
        reqVO.setRestoreReason("合同价系为避税做低，真实成交价见中介出具的成交确认单");
        reqVO.setFloorInfo("6/18");
        reqVO.setOrientation("南");
        reqVO.setDecoration("精装");
        reqVO.setBuiltYear(2015);
        reqVO.setStructure("钢混");
        reqVO.setOriginUrl("https://hz.lianjia.com/chengjiao/103112345678.html");
        reqVO.setAttrs(Map.of("land_area", 1200));
        reqVO.setRemark("取自链家成交");
        return reqVO;
    }

    private QlzgCaseDO privateCase() {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setId(CASE_ID);
        row.setTenantId(TENANT_ID);
        row.setSourceType("MANUAL");
        row.setCaseKind(CASE_KIND);
        row.setCommunityName("万科城市花园");
        row.setAddress("杭州市西湖区文一西路 100 号");
        row.setTransactionDate(LocalDate.of(2026, 3, 15));
        row.setTransactionPrice(new BigDecimal("3000000"));
        row.setBuildingArea(new BigDecimal("100"));
        row.setUnitPrice(new BigDecimal("30000.00"));
        row.setEvidenceFileId(FILE_ID);
        row.setEvidenceKind("SCREENSHOT");
        row.setEnteredBy(USER_ID);
        row.setIsVerified(QlzgCaseDO.VERIFIED_NO);
        return row;
    }

    private void stubExistingPrivateCase() {
        when(caseMapper.selectVisibleById(TENANT_ID, CASE_ID)).thenReturn(privateCase());
    }

    private void stubFileVisible() {
        FileRespDTO file = new FileRespDTO();
        file.setId(FILE_ID);
        lenient().when(fileApi.getFileList(List.of(FILE_ID))).thenReturn(List.of(file));
    }

    private void stubInsertAssignsId(long id) {
        lenient().when(caseMapper.insert(any(QlzgCaseDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgCaseDO.class).setId(id);
            return 1;
        });
    }

    private QlzgCaseDO capturedInsert() {
        ArgumentCaptor<QlzgCaseDO> captor = ArgumentCaptor.forClass(QlzgCaseDO.class);
        verify(caseMapper).insert(captor.capture());
        return captor.getValue();
    }

    private QlzgCaseDO capturedUpdate() {
        ArgumentCaptor<QlzgCaseDO> captor = ArgumentCaptor.forClass(QlzgCaseDO.class);
        verify(caseMapper).updateById(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private LambdaUpdateWrapper<QlzgCaseDO> capturedClearWrapper() {
        ArgumentCaptor<LambdaUpdateWrapper<QlzgCaseDO>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(caseMapper).update(any(), captor.capture());
        return captor.getValue();
    }

    /** 只给指纹的四个输入字段，用来在测试里独立算一遍期望的指纹 */
    private QlzgCaseDO probeOf(QlzgCaseSaveReqVO reqVO) {
        QlzgCaseDO probe = new QlzgCaseDO();
        probe.setCommunityName(reqVO.getCommunityName());
        probe.setAddress(reqVO.getAddress());
        probe.setTransactionDate(reqVO.getTransactionDate());
        probe.setTransactionPrice(reqVO.getTransactionPrice());
        return probe;
    }

    /**
     * 断言一次 {@code invalidParamException}
     *
     * <p>🔴 不能改用 {@code assertServiceException}：那一个比的是 {@code ErrorCode}，
     * 而 {@code invalidParamException} 造的是一个临时的 400 码 + 一段现场写的文案，
     * 没有对应的常量可比。所以这里比「码是 400」+「文案里含那句关键的话」——
     * 含的那一句刻意挑<b>只有这一支才会说</b>的字，
     * 否则「抛了个 400」这件事本身就能让断言通过，而那是恒真的。
     */
    private static void assertRejected(Runnable action, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

}
