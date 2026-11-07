package cn.enlev.ainb.module.qlzg.service.file;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseService;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import cn.enlev.ainb.module.system.api.permission.PermissionApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_ACTION_NOT_ALLOWED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_BIZ_TYPE_FORBIDDEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FILE_PRESIGN_OWNER_NOT_FOUND;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.QLZG_MODULE_NOT_INSTALLED;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link QlzgFileAccessServiceImpl} 的测试 —— 方案 §19.3 <b>#36 {@code DirectDownloadWhitelistIT}</b>
 * 在纯 Mockito 这一层能兑现的那一半，以及 §1.9 B1 的授权闸
 *
 * <h3>🔴 本文件断言的是<b>声明</b>，不是<b>计量行</b></h3>
 * 计量行（{@code infra_file_usage_log} 里那一行 {@code INTENT}）由
 * {@code FileServiceImpl#presignGetUrl} 落，归 infra 侧的测试与 #35 管。
 * 这里若去 verify 一个 {@code FileUsageApi}，那是在<b>断言桩自己调了自己</b> ——
 * 一个 mock 上永远为真，于是守卫恒绿、恒无用。
 * 本文件的等价断言是 {@code verify(fileApi).presignGetUrl(...)} 加一个
 * {@link ArgumentCaptor} 抓住 {@link FileUsagePresignContext}：
 * 抓住的是「本类交给闸口的那份声明」，闸口会不会照着落一行由 infra 的测试回答。
 *
 * <h3>🔴 授权顺序是本文件真正在钉的东西</h3>
 * 四道闸的顺序<b>不能换</b>，而换顺序的表现全都是「用户看到一句不同的报错」——
 * 也就是全都不会红。逐道钉：
 * <ol>
 *   <li><b>粗闸</b>在查库之前：{@link #coarseGateRejectsBeforeTouchingAnyTable()} 断言
 *       {@code verifyNoInteractions} 三个 Mapper 与 {@code fileApi}。少了它，
 *       任何登录用户都能用文件编号探出「这个编号在本机构存在吗」，
 *       而报告文件名里常带着委托方名字，泄露「存在」本身就已经是泄露。</li>
 *   <li><b>文件行</b>在权限点之前：因为需要哪个权限点取决于文件是哪一类。</li>
 *   <li><b>biz_type 受理范围</b>在细闸之前：{@code QLZG_SEAL} 对<b>任何人</b>都不受理，
 *       包括持有全部权限的超管 —— 顺序反过来的话它就变成了「有没有权限」的问题。</li>
 *   <li><b>反查认领方</b>在签发之前：{@link #noClaimantRefusesToSign()} 额外断言
 *       {@code never().presignGetUrl(...)}，也就是<b>一行计量都没落</b>。</li>
 * </ol>
 *
 * @author 走进新时代
 */
class QlzgFileAccessServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 88L;
    private static final Long USER_ID = 7L;
    private static final Long FILE_ID = 4096L;

    /** {@code infra_file.url} 的原值。非 S3 介质上它就是一条打到中转路由的地址 */
    private static final String STORED_URL =
            "http://127.0.0.1:48080/admin-api/infra/file/24/get/qlzg/material/1024/x.pdf";
    private static final String SIGNED_URL =
            "https://oss.example.com/qlzg/material/1024/x.pdf?X-Amz-Signature=abc";
    /**
     * 非 S3 介质上 infra 回落出来的地址：还是那条中转路由，但<b>带着一枚一次性令牌</b>
     *
     * <p>🔴 令牌<b>只能</b>走 query：本仓鉴权认 {@code Authorization} 头，
     * 而前端这七处消费者里有 {@code window.open} 与 {@code <img src>}，两者都带不上头
     */
    private static final String RELAY_URL = STORED_URL + "?relay_token=9c1f6a0e5d7b4c2fa8e3b6d1c0f4a7e2";
    private static final String PRESIGN_ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";

    /**
     * infra 侧夹取之后<b>实际生效</b>的 TTL。
     *
     * <p>🔴 刻意<b>不等于</b>本类请求的 300：回填进 RespVO 的必须是生效值，
     * 否则前端会按 300 秒倒计时、在第 121 秒之后拿着一条已经 403 的直链去请求。
     * 那个症状是「PDF 看到一半断了」，而它长得像网络问题
     */
    private static final Integer EFFECTIVE_EXPIRE_SECONDS = 120;

    private static final Long MATERIAL_ID = 300L;
    private static final Long REPORT_ID = 500L;
    private static final Long CASE_ID = 600L;

    @InjectMocks
    private QlzgFileAccessServiceImpl fileAccessService;

    @Mock
    private PermissionApi qlzgPermissionApi;

    @Mock
    private FileApi fileApi;

    @Mock
    private QlzgMaterialMapper materialMapper;

    @Mock
    private QlzgReportMapper reportMapper;

    @Mock
    private QlzgCaseMapper caseMapper;

    @Mock
    private QlzgClientTypeResolver clientTypeResolver;

    /**
     * 🔴 案例库模块的<b>装配信号</b>，不是它的功能桩
     *
     * <p>生产代码里注入的是 {@code ObjectProvider<QlzgCaseService>}：判据是
     * 「案例库这个模块装没装」（§2.6.3 第 2 条：问 Bean 存在性，不问配置字符串），
     * 而 {@code caseMapper} 那个 Bean 在退化形态下<b>照样存在</b>
     * （{@code MapperScannerRegistrar} 不求值 {@code @Conditional}），拿它当判据是错的。
     * 默认桩成「装着」，本类绝大多数用例走的是标准形态；
     * 退化形态那一支由 {@code caseEvidenceIsRefusedWhenTheCaseModuleIsNotInstalled} 单独覆盖
     */
    @Mock
    private QlzgCaseService caseService;

    @Mock
    private ObjectProvider<QlzgCaseService> caseServiceProvider;

    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach
    void setUp() {
        // 🔴 没有租户上下文时 getRequiredTenantId 抛的是「租户未传递」，
        //    会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
        // 🔴 lenient：只有走到签发那一步的用例才用得上这个桩，
        //    而 STRICT_STUBS 会把用不上的桩直接报成失败
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
        lenient().when(caseServiceProvider.getIfAvailable()).thenReturn(caseService);
    }

    @AfterEach
    void tearDown() {
        security.close();
        TenantContextHolder.clear();
    }

    // ==================== 闸 1：粗闸在任何一次查库之前 ====================

    @Test
    @DisplayName("🔴 三个 :query 一个都不持有 → 403，且一次库都不查（少这道闸就等于给探测者一个存在性判定器）")
    void coarseGateRejectsBeforeTouchingAnyTable() {
        grant(); // 一个都不给

        assertThrows(AccessDeniedException.class,
                () -> fileAccessService.presignGet(req("DOWNLOAD")));

        // 🔴 必须验到「什么都没查」：这一支的危险不在于报错，
        //    而在于它<b>本来能查出东西</b> —— 报错文案在「不存在」与「无权」之间
        //    换一个字，就把「这个编号在本机构有没有」泄露出去了
        verifyNoInteractions(fileApi, materialMapper, reportMapper, caseMapper);
    }

    @Test
    @DisplayName("未登录 → 403（userId 为 null 时不去问 PermissionApi，问了也只是白问一次）")
    void anonymousIsRejectedWithoutAskingPermissionApi() {
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

        assertThrows(AccessDeniedException.class,
                () -> fileAccessService.presignGet(req("DOWNLOAD")));

        verifyNoInteractions(qlzgPermissionApi, fileApi, materialMapper, reportMapper, caseMapper);
    }

    // ==================== 闸 2：文件行 ====================

    @Test
    @DisplayName("文件编号取不到行 → FILE_PRESIGN_NOT_EXISTS，且反查三张表一次都不跑")
    void missingFileRowIsRejected() {
        grantAll();
        when(fileApi.getFileList(any())).thenReturn(List.of());

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                FILE_PRESIGN_NOT_EXISTS, FILE_ID);
        verifyNoInteractions(materialMapper, reportMapper, caseMapper);
    }

    // ==================== 闸 3：biz_type 受理范围 ====================

    @Test
    @DisplayName("🔴 QLZG_SEAL 对任何人都不受理 —— 一个泄露的直链等于交付一枚可复制的印章（§14.4）")
    void sealImageIsNeverPresigned() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_SEAL);

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                FILE_PRESIGN_BIZ_TYPE_FORBIDDEN, "QLZG_SEAL", "公章签名图");
        verifyNoInteractions(materialMapper, reportMapper, caseMapper);
    }

    @Test
    @DisplayName("INFRA_COMMON（头像 / 富文本图片）不受理：它不是评估执业资料")
    void infraCommonIsNotPresigned() {
        grantAll();
        givenFile(FileBizTypeEnum.INFRA_COMMON);

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                FILE_PRESIGN_BIZ_TYPE_FORBIDDEN, "INFRA_COMMON", "平台通用");
    }

    @Test
    @DisplayName("⚠️ QLZG_TEMPLATE 也不受理：平台预置模板的 docx 属于平台租户（tenant_id = 0），"
            + "放宽唯一那份文件可见性判据的代价是任何机构能签任何机构的文件")
    void templateIsNotPresignedEither() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_TEMPLATE);

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                FILE_PRESIGN_BIZ_TYPE_FORBIDDEN, "QLZG_TEMPLATE", "报告模板");
        verifyNoInteractions(materialMapper, reportMapper, caseMapper);
    }

    @Test
    @DisplayName("🔴 biz_type 认不出来时 FileBizTypeEnum.of 兜到 INFRA_COMMON —— 兜的方向必须仍然是拒绝")
    void unknownBizTypeFallsBackToRefusal() {
        grantAll();
        FileRespDTO file = new FileRespDTO();
        file.setId(FILE_ID);
        file.setUrl(STORED_URL);
        file.setBizType("SOMETHING_THE_ENUM_HAS_NEVER_HEARD_OF");
        when(fileApi.getFileList(any())).thenReturn(List.of(file));

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                FILE_PRESIGN_BIZ_TYPE_FORBIDDEN, "INFRA_COMMON", "平台通用");
    }

    // ==================== 闸 4：细闸（按文件类别选权限点） ====================

    @Test
    @DisplayName("🔴 持有 qlzg:material:query 但文件是评估报告 → 403，不是「不存在」")
    void fineGateIsChosenByTheFilesBizType() {
        grant("qlzg:material:query"); // 粗闸过，细闸不过
        givenFile(FileBizTypeEnum.QLZG_REPORT);

        assertThrows(AccessDeniedException.class,
                () -> fileAccessService.presignGet(req("DOWNLOAD")));
        verifyNoInteractions(materialMapper, reportMapper, caseMapper);
    }

    @Test
    @DisplayName("持有 qlzg:case:query 能签案例佐证，但签不了资料 —— 两类文件的权限点不通用")
    void casePermissionDoesNotCarryOverToMaterials() {
        grant("qlzg:case:query");
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);

        assertThrows(AccessDeniedException.class,
                () -> fileAccessService.presignGet(req("DOWNLOAD")));
    }

    // ==================== 闸 5：用途（action）按类别校验 ====================

    @Test
    @DisplayName("🔴 案例佐证声明 PREVIEW → 拒，并在报错里说清它只允许「下载」；"
            + "不校验的话批量取件一律声明成 PREVIEW 就落进便宜的那一档")
    void caseEvidenceRefusesThePreviewAction() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_CASE_EVIDENCE);

        assertServiceException(() -> fileAccessService.presignGet(req("PREVIEW")),
                FILE_PRESIGN_ACTION_NOT_ALLOWED, FILE_ID, "PREVIEW", "下载（DOWNLOAD）");
    }

    @Test
    @DisplayName("用途拼错大小写 → 拒（FileUsageActionEnum.of 是大小写敏感的，"
            + "认不出来与「不在白名单里」必须给同一句报错，否则用户看不出是自己打错了）")
    void misspelledActionIsRejected() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);

        assertServiceException(() -> fileAccessService.presignGet(req("download")),
                FILE_PRESIGN_ACTION_NOT_ALLOWED, FILE_ID, "download",
                "预览（PREVIEW）、下载（DOWNLOAD）");
    }

    @Test
    @DisplayName("用途声明成 UPLOAD → 拒：它不是下行，拿它签发会让一行 OUT 流量落成 IN")
    void uploadActionIsRejected() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);

        assertServiceException(() -> fileAccessService.presignGet(req("UPLOAD")),
                FILE_PRESIGN_ACTION_NOT_ALLOWED, FILE_ID, "UPLOAD",
                "预览（PREVIEW）、下载（DOWNLOAD）");
    }

    // ==================== 闸 6：反查认领方（默认拒绝） ====================

    @Test
    @DisplayName("🔴 没有任何业务行认领这个文件 → 拒签，且一次签发都没发生（也就是一行计量都没落）")
    void noClaimantRefusesToSign() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);
        when(materialMapper.selectFirstClaimantByFileId(FILE_ID)).thenReturn(null);

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                FILE_PRESIGN_OWNER_NOT_FOUND, FILE_ID);
        // 🔴 这一句是本用例的重点：拒签必须发生在签发<b>之前</b>。
        //    反过来（先签、后发现没人认领）的后果是那条直链已经进了对象存储的访问日志，
        //    而库里没有对应的 INTENT 行 —— 出账时它落在「± 孤儿日志」那一项里，
        //    也就是白送出去的流量，且送得没有痕迹
        verify(fileApi, never()).presignGetUrl(any(), any(), any());
    }

    // ==================== 签发成功：交给闸口的那份声明 ====================

    @Test
    @DisplayName("🔴 资料 + DOWNLOAD → 交给 infra 的上下文里 action / bizId / clientType 三个都在")
    void happyPathHandsACompleteContextToTheMeteringChokePoint() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);
        givenClaimant(MATERIAL_ID);
        givenSigned();

        QlzgFilePresignGetRespVO respVO = fileAccessService.presignGet(req("DOWNLOAD"));

        ArgumentCaptor<FileUsagePresignContext> captor =
                ArgumentCaptor.forClass(FileUsagePresignContext.class);
        verify(fileApi, times(1)).presignGetUrl(eq(STORED_URL), eq(300), captor.capture());
        FileUsagePresignContext context = captor.getValue();
        assertEquals(FileUsageActionEnum.DOWNLOAD.getAction(), context.getAction());
        assertEquals(MATERIAL_ID, context.getBizId());
        assertEquals(FileUsageClientTypeEnum.WEB.getClientType(), context.getClientType());

        assertEquals(SIGNED_URL, respVO.getUrl());
        assertTrue(respVO.getPresigned());
        // 🔴 回填的是【实际生效】的秒数，不是请求里的 300
        assertEquals(EFFECTIVE_EXPIRE_SECONDS, respVO.getExpireSeconds());
        assertEquals("不动产权证.pdf", respVO.getFileName());
        // 🔴 Long.valueOf 而不是字面量 1048576L：assertEquals(long, Long) 在 JUnit 5 的
        //    重载表上同时命中 (long,long) 与 (Object,Object)，编译期就是二义的
        assertEquals(Long.valueOf(1048576L), respVO.getFileSize());
        assertEquals("application/pdf", respVO.getMimeType());
        assertEquals("QLZG_MATERIAL", respVO.getBizType());
    }

    @Test
    @DisplayName("🔴 资料 + PREVIEW → action 落成 PREVIEW 而不是 DOWNLOAD；"
            + "两者在账单上是两行、两个价，而这个端点物理上分不出用户点的是哪一个")
    void previewIsDeclaredAsPreviewNotDownload() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);
        givenClaimant(MATERIAL_ID);
        givenSigned();

        fileAccessService.presignGet(req("PREVIEW"));

        ArgumentCaptor<FileUsagePresignContext> captor =
                ArgumentCaptor.forClass(FileUsagePresignContext.class);
        verify(fileApi).presignGetUrl(eq(STORED_URL), eq(300), captor.capture());
        assertEquals(FileUsageActionEnum.PREVIEW.getAction(), captor.getValue().getAction());
    }

    @Test
    @DisplayName("评估报告：反查三列（word / excel / pdf）任意一列都能认领到同一份报告")
    void reportIsResolvedFromAnyOfItsThreeFileColumns() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_REPORT);
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        when(reportMapper.selectFirstClaimantByAnyFileId(FILE_ID)).thenReturn(report);
        givenSigned();

        fileAccessService.presignGet(req("DOWNLOAD"));

        ArgumentCaptor<FileUsagePresignContext> captor =
                ArgumentCaptor.forClass(FileUsagePresignContext.class);
        verify(fileApi).presignGetUrl(eq(STORED_URL), eq(300), captor.capture());
        assertEquals(REPORT_ID, captor.getValue().getBizId());
        verifyNoInteractions(materialMapper, caseMapper);
    }

    @Test
    @DisplayName("🔴 案例佐证的反查必须带上租户编号：qlzg_case 是本仓唯一一张有"
            + "「共享库」（tenant_id IS NULL）行的表，可见性判据只有 Mapper 自己知道")
    void caseEvidenceLookupPassesTheTenantId() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_CASE_EVIDENCE);
        QlzgCaseDO caseRow = new QlzgCaseDO();
        caseRow.setId(CASE_ID);
        when(caseMapper.selectFirstVisibleClaimantByEvidenceFileId(TENANT_ID, FILE_ID))
                .thenReturn(caseRow);
        givenSigned();

        fileAccessService.presignGet(req("DOWNLOAD"));

        verify(caseMapper).selectFirstVisibleClaimantByEvidenceFileId(TENANT_ID, FILE_ID);
        ArgumentCaptor<FileUsagePresignContext> captor =
                ArgumentCaptor.forClass(FileUsagePresignContext.class);
        verify(fileApi).presignGetUrl(eq(STORED_URL), eq(300), captor.capture());
        assertEquals(CASE_ID, captor.getValue().getBizId());
    }

    @Test
    @DisplayName("🔴 退化形态：案例库没装 → 直接拒，一次都不查 qlzg_case"
            + "（那张表在这种部署里压根没建，查下去是把 BadSqlGrammarException 打在真实请求路径上）")
    void caseEvidenceIsRefusedWhenTheCaseModuleIsNotInstalled() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_CASE_EVIDENCE);
        // 🔴 覆盖 setUp 里那个「装着」的默认桩：REPORT_ONLY / REPORT_SIGN 下
        //    QlzgCaseService 这个 Bean 连定义都没有，getIfAvailable() 返回 null
        when(caseServiceProvider.getIfAvailable()).thenReturn(null);

        assertServiceException(() -> fileAccessService.presignGet(req("DOWNLOAD")),
                QLZG_MODULE_NOT_INSTALLED, QlzgModuleEnum.CASE.getName());

        // 🔴 必须验到「一次都没查」：查了才是那个坏法 ——
        //    报错会变成「表 qlzg_case 不存在」，运维去翻数据库迁移记录，
        //    而真相是这个部署形态压根没有案例库
        verifyNoInteractions(caseMapper);
        // 🔴 也【不能】回落成 FILE_PRESIGN_OWNER_NOT_FOUND（「没有任何业务行认领」）：
        //    那是一句假话 —— 不是没人认领，是这个部署里不存在「认领」这回事
        verify(fileApi, never()).presignGetUrl(any(), any(), any());
    }

    // ==================== 非 S3 介质：能力回落，不是失败 ====================

    @Test
    @DisplayName("🔴 存储不支持预签名 → presigned=false + 原样透传 infra 回落出的带令牌中转地址，不抛错；"
            + "私有化部署多为 LOCAL，天天走这一支，把它报成错误等于告诉客户他的部署坏了")
    void unsupportedStorageFallsBackToTheRelayUrl() {
        grantAll();
        givenFile(FileBizTypeEnum.QLZG_MATERIAL);
        givenClaimant(MATERIAL_ID);
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);
        // 🔴 打的是【返回】不是【抛异常】：infra 早已不抛 UnsupportedOperationException，
        //    它在 presignGetUrl 内部当场铸一枚一次性令牌、返回一条带 relay_token 的中转地址。
        //    本类要是再自己 catch 一遍，就等于把「回落」这件事做了两次，
        //    而其中那一次会退回【不带令牌的裸 url】—— 那正是缺陷 #111 的那半个洞
        when(fileApi.presignGetUrl(any(), any(), any())).thenReturn(
                new FilePresignedGetRespDTO()
                        .setUrl(RELAY_URL)
                        .setExpireSeconds(EFFECTIVE_EXPIRE_SECONDS));

        QlzgFilePresignGetRespVO respVO =
                assertDoesNotThrow(() -> fileAccessService.presignGet(req("DOWNLOAD")));

        // 🔴 url 必须【逐字】透传：令牌在 query 上，本类要是自己去拼地址或者剪掉 query，
        //    前端拿到的就是一条没有令牌的中转地址，下载时 403，而报错长得像「权限没配」
        assertEquals(RELAY_URL, respVO.getUrl());
        assertFalse(respVO.getPresigned());
        // 🔴 回落形态【也有】TTL：令牌跟直链一样是短时效的。
        //    ⚠️ 前端判「要不要提示过期」的条件是 expireSeconds 非空，【不是】presigned
        assertEquals(EFFECTIVE_EXPIRE_SECONDS, respVO.getExpireSeconds());
        assertEquals("QLZG_MATERIAL", respVO.getBizType());
    }

    // ==================== 打桩助手 ====================

    private static QlzgFilePresignGetReqVO req(String action) {
        QlzgFilePresignGetReqVO reqVO = new QlzgFilePresignGetReqVO();
        reqVO.setFileId(FILE_ID);
        reqVO.setAction(action);
        return reqVO;
    }

    /**
     * 只持有列出的权限串；一个都不传就是「什么都无权」
     *
     * <p>🔴 用 {@code thenAnswer} 而不是 {@code eq(...)} 逐个打桩：
     * {@code hasAnyPermissions} 是<b>变长参数</b>，粗闸传 3 个、细闸传 1 个，
     * 逐个数打桩等于把「粗闸要查哪几个权限点」这件事在测试里再抄一遍，
     * 两份清单一定会漂。
     *
     * <p>🔴 第二个匹配器<b>必须</b>写 {@code any(String[].class)}，写 {@code any()} 挂不上。
     * 实测 Mockito 5.23：{@code MatcherApplicationStrategy} 只有在<b>最后一个匹配器的类型是数组</b>时
     * 才拿「原始参数」（变长参数还没摊平的那个 {@code String[]}）去比，
     * 否则它要求「匹配器个数 == 摊平后的参数个数」——
     * 而 {@code any()} 报的是 {@code Any}，它的 {@code type()} 不是数组。
     * 于是 2 个匹配器对 4 个摊平参数，桩挂不上，mock 返回默认值 {@code false}。
     * 🔴 这个失败<b>看起来完全不像匹配器写错了</b>：STRICT_STUBS 报的是
     * 「Strict stubbing argument mismatch」，而被测代码的表现是 403，
     * 于是「本该有权」的用例红成权限判定写错了，查半天查不出是桩的事。
     *
     * <p>⚠️ 循环里两种形状都要认（{@code String[]} 整包与摊平后的单个 {@code String}）：
     * {@code InvocationOnMock#getArguments()} 是否展开变长参数依 Mockito 版本而定。
     */
    private void grant(String... held) {
        Set<String> heldSet = Set.of(held);
        when(qlzgPermissionApi.hasAnyPermissions(eq(USER_ID), any(String[].class)))
                .thenAnswer(invocation -> {
                    for (Object argument : invocation.getArguments()) {
                        if (argument instanceof String[] permissions) {
                            for (String permission : permissions) {
                                if (heldSet.contains(permission)) {
                                    return true;
                                }
                            }
                        } else if (argument instanceof String permission
                                && heldSet.contains(permission)) {
                            return true;
                        }
                    }
                    return false;
                });
    }

    /** 三个 {@code :query} 全持有：粗闸与细闸都过 */
    private void grantAll() {
        grant("qlzg:material:query", "qlzg:report:query", "qlzg:case:query");
    }

    private void givenFile(FileBizTypeEnum bizType) {
        FileRespDTO file = new FileRespDTO();
        file.setId(FILE_ID);
        file.setName("不动产权证.pdf");
        file.setUrl(STORED_URL);
        file.setType("application/pdf");
        file.setSize(1048576L);
        file.setBizType(bizType.getBizType());
        file.setTenantId(TENANT_ID);
        when(fileApi.getFileList(any())).thenReturn(List.of(file));
    }

    private void givenClaimant(Long materialId) {
        QlzgMaterialDO material = new QlzgMaterialDO();
        material.setId(materialId);
        when(materialMapper.selectFirstClaimantByFileId(FILE_ID)).thenReturn(material);
    }

    /**
     * 桩住 infra 的签发：返回一条签好的直链，外加一个<b>与请求值不同</b>的生效 TTL
     *
     * <p>{@code expireSeconds} 刻意给 120 而不是把 300 原样吐回来 ——
     * 那样这个断言就永远为真了，测不出「回填的是生效值」这件事
     *
     * <p>🔴 {@code setPresigned(true)} 必须显式写：那个字段默认是 {@code false}
     * （朝安全一侧兜的），漏写这一句的话「透传 presigned」这条断言就永远为假、
     * 而它本该在 infra 忘了置位时变红
     */
    private void givenSigned() {
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);
        when(fileApi.presignGetUrl(any(), any(), any())).thenReturn(
                new FilePresignedGetRespDTO()
                        .setUrl(SIGNED_URL)
                        .setPresignId(PRESIGN_ID)
                        .setExpireSeconds(EFFECTIVE_EXPIRE_SECONDS)
                        .setPresigned(true));
    }

}
