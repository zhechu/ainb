package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileApi;
import cn.enlev.ainb.module.infra.api.file.dto.FilePresignedGetRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileRespDTO;
import cn.enlev.ainb.module.infra.api.file.dto.FileUsagePresignContext;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.framework.file.core.utils.FilePathUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxIo;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamSnapshotService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportComposeResult.Composed;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportComposeResult.WordFile;
import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignService;
import cn.enlev.ainb.module.system.api.tenant.TenantApi;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_COMPOSE_NOT_ALLOWED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_WORD_FILE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.TEMPLATE_PARSE_FAILED;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgReportComposeServiceImpl} 的测试 —— §19.3 <b>#5 的第④道</b>（出稿期闸 B）与
 * <b>#28 {@code CancelLeavesNoArtifactIT}</b> 在 MVP 里能兑现的那一半
 *
 * <h3>🔴 #28 的断言①「正式对象存储键下一个字节都没多」靠<b>顺序</b>兑现</h3>
 * {@code fileApi.uploadFile} 排在<b>全部门禁与渲染之后</b>，于是「状态不许成文」
 * 「模板字节取不回来」「渲染失败」这三条路上一个字节都不会落到对象存储里 ——
 * 本文件对每一条都断言 {@code verifyNoInteractions(fileApi)}。
 * 这不是顺带的清理，它是这条断言<b>唯一</b>的实现方式：
 * 上传一旦被人挪到前面去（「先存下来再校验，好让评估师看到坏的那一份」听起来很合理），
 * 每一次门禁失败都会在 {@code qlzg/report/} 下多一份永远没人读的字节，
 * 而 {@code FileApi} <b>没有删除</b>，删不掉。
 *
 * <h3>⚠️ #28 的断言①<b>仍然有一处兑现不了</b>，记在 I6</h3>
 * 上传成功之后那三条单列 UPDATE 若失败，事务回滚会把 {@code infra_file} 行一起撤掉，
 * 而字节留在对象存储里 —— 「字节在、记录不该在」。要堵它得给 {@code FileApi} 补一个删除。
 * 本文件的 {@code recomposingReportsTheFileItOrphaned} 把这笔债<b>写在断言里</b>：
 * 重新出稿一定会孤儿掉上一版，所以那个编号必须返回给调用方、由它记进日志。
 *
 * <h3>🔴 出稿期闸 B 数的是<b>出现次数</b>，不去重；而且<b>不拦出稿</b></h3>
 * §19.3 #5 的第④道原文是「残留 {@code {xxx}} → {@code placeholder_remaining > 0}，阻断导出」。
 * 本仓刻意把「阻断」放在<b>定稿</b>而不是出稿（{@code REPORT_PLACEHOLDER_REMAINING}，
 * 见 {@code QlzgReportComposeResult} 类注释）：出稿就拦的话评估师<b>永远看不到</b>
 * 那份印着【缺值】的 Word，也就永远不知道缺在哪一节。
 * 于是这里断言的是「数出来了、写进库了、但仍然是成功」。
 *
 * <h3>🔴 残留从哪来：poi-tl 用的是<b>默认</b> {@code Configure}</h3>
 * {@code QlzgDocxIo.poiTlConfigure()} 返回 {@code Configure.createDefault()}，
 * 缺键被 {@code ClearHandler} <b>静默清空</b>（「留白不是残留」）。
 * 所以 {@code placeholder_remaining} 抓不到「该给的字段没给」—— 那是闸 B ①② 与
 * {@code missing} 的活。它抓得到的是<b>值里面本来就带花括号</b>：
 * 一条话术渲出来的正文里留着 {@code {{...}}}，插进字段、再成文，它就印到纸上了。
 * 这正是 {@code insertPhrase} 那句「先看 warnings」的下游后果
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS，而 {@code selectListByReportId}
 * 是接口里的 {@code default} 方法</h3>
 * 返回 {@code List} 的 {@code default} 方法在 mock 上给<b>空列表</b>，
 * 而 {@code sectionBlocks} 紧接着调 {@code sections.isEmpty()} —— 不桩不会 NPE，
 * 但也就测不到「区块体真的按节分组」了。本文件刻意<b>不</b>测那一块
 * （章节树与区块体归 {@code QlzgReportRenderModelTest}），所以两处都桩成空
 *
 * <h3>🔴 成文路径要读机构名，所以每个用例都得有租户上下文</h3>
 * {@code reportScalars} 调 {@code TenantContextHolder.getRequiredTenantId()}，
 * 没有上下文时它<b>抛</b>而不是给 null。统一走 {@code TenantUtils.execute}，
 * 它现在不再包装非受检异常，所以 {@code assertThrows} 拿到的仍是 {@code ServiceException}
 *
 * @author 走进新时代
 */
class QlzgReportComposeServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 1L;
    private static final String ORG_NAME = "启凌资产评估有限公司";
    private static final Long REPORT_ID = 3072L;
    private static final String REPORT_NO = "PG-2026-住宅-000123";
    private static final Long SUBJECT_ID = 2048L;
    private static final Long PROJECT_ID = 1536L;
    private static final String CATEGORY_CODE = "住宅";
    private static final Long VERSION_ID = 8192L;
    /** 上一版成稿。重新出稿之后它就是一份孤儿字节，见类注释 */
    private static final Long PREVIOUS_FILE_ID = 16384L;
    private static final Long STORED_FILE_ID = 16385L;
    private static final Long STORED_CONFIG_ID = 7L;
    private static final Long STORED_SIZE = 4815L;
    private static final String STORED_URL = "http://127.0.0.1:48080/admin-api/infra/file/7/get/x.docx";
    private static final String PRESIGNED_URL = "https://bucket.cos.ap-shanghai.myqcloud.com/x.docx?sign=…";
    /**
     * 非 S3 介质上 infra 回落出来的地址：还是那条中转路由，但<b>带着一枚一次性令牌</b>
     *
     * <p>🔴 令牌<b>只能</b>走 query：本仓鉴权认 {@code Authorization} 头，
     * 而前端这些消费者用的是 {@code window.open}，它带不上任何请求头
     */
    private static final String RELAY_URL = STORED_URL + "?relay_token=7b2e9d4c1a8f5063b7e2d9c4a1f80563";
    private static final String EXPECTED_FILE_NAME = "PG-2026-住宅-000123-技术报告-v1-t1.docx";
    /** {@code QlzgReportComposeServiceImpl.DIRECTORY_PREFIX}。🔴 抄值而不引用：它决定字节落在哪个键下 */
    private static final String DIRECTORY_PREFIX = "qlzg/report";
    /**
     * 请求的有效期。🔴 抄值而不引用：它必须落在 infra 的 {@code [60, 300]} 区间里，
     * 而 infra 那一侧由 {@code FileServiceImplTest} 钉住夹取行为
     */
    private static final int EXPIRE_SECONDS = 300;
    /**
     * infra <b>实际生效</b>的有效期。🔴 刻意与 {@link #EXPIRE_SECONDS} 不同：
     * 相等的断言证明不了「RespVO 上填的是回来的那个值」，
     * 而那正是「明明没过期却 403」这个故障的唯一防线
     */
    private static final int PRESIGNED_EXPIRE_SECONDS = 120;
    private static final String PRESIGN_ID = "0123456789abcdef0123456789abcdef";

    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    @Mock
    private QlzgReportSectionMapper reportSectionMapper;
    @Mock
    private QlzgCaseMapper caseMapper;
    @Mock
    private QlzgReportService reportService;
    @Mock
    private QlzgProjectService projectService;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgTemplateDesignService templateDesignService;
    @Mock
    private QlzgCalcResultService calcResultService;
    @Mock
    private QlzgCalculationService calculationService;
    @Mock
    private FileApi fileApi;
    @Mock
    private QlzgClientTypeResolver clientTypeResolver;
    @Mock
    private TenantApi tenantApi;

    /**
     * 🔴 I6-f 起测算那一层注入的是 {@code ObjectProvider}，不是服务本身 ——
     * 判据是「测算这个模块装没装」（§2.6.3 第 2 条：问 Bean 存在性，不问配置字符串）。
     * 两个 provider 的<b>字段名必须与生产代码逐字相同</b>：{@code @InjectMocks}
     * 遇到两个同为 {@code ObjectProvider} 的候选时靠名字挑，挑错的话
     * {@code loadCalcFacts} 会把「案例库的结果」当成「测算的结果」用，
     * 而那两张结构表长得一模一样、只是数字不对
     */
    @Mock
    private ObjectProvider<QlzgCalcResultService> calcResultServiceProvider;
    @Mock
    private ObjectProvider<QlzgCalculationService> calculationServiceProvider;

    /**
     * 🔴 这两个<b>不是</b> {@code ObjectProvider}：参数快照与表格装配器都没有模块门控，
     * 生产代码用的是普通 {@code @Resource}。字段名同样必须与生产代码逐字相同
     * （{@code @InjectMocks} 按名字挑同类型候选），漏一个的后果是本文件那四个
     * 「走完整条 compose」的用例全部 NPE 在 {@code tables(...)} 上
     */
    @Mock
    private QlzgParamSnapshotService paramSnapshotService;
    @Mock
    private QlzgReportTableAssembler tableAssembler;

    @InjectMocks
    private QlzgReportComposeServiceImpl service;

    /**
     * 默认桩成「测算模块装着」（STANDARD，MVP 的交付形态）
     *
     * <p>🔴 {@code lenient}：门禁那几条用例在 {@code loadCalcFacts} 之前就抛了，
     * 走不到这两个桩，而 STRICT_STUBS 会把用不上的桩直接报成失败。
     * ⚠️ 退化形态那一支（两个 provider 都返回 null → 两张结构表只有表头）
     * 目前<b>没有</b>用例覆盖：它的正确性由 {@code QlzgDegradedModeStatutoryAckTest}
     * 的 Assembly 组从装配面钉住，而「表头空着」这个渲染结果与
     * 「还没有结果确定行」那条既有分支是<b>同一个出口</b>（{@code CalcFacts.empty()}）
     */
    @BeforeEach
    void wireTheModuleGates() {
        lenient().when(calcResultServiceProvider.getIfAvailable()).thenReturn(calcResultService);
        lenient().when(calculationServiceProvider.getIfAvailable()).thenReturn(calculationService);
        // 🔴 lenient 的理由：本文件 14 个用例里只有 4 个走完整条 compose，
        //    其余的在门禁或上传那一步就返回了，压根到不了 tables(...)。
        //    而 assemble 返回 null 会让 composed 的两次取值（coverScalars / tables）抛 NPE
        //    —— 那不是本文件要测的东西，装配器自己的 12 张表与封面标量归
        //    QlzgReportTableAssemblerMappingTest（映射的键集）
        //    与 QlzgReportTableAssemblerDegradationTest（降级时的行列形状）管
        lenient().when(tableAssembler.assemble(any()))
                .thenReturn(new QlzgReportTableAssembler.Assembled(Map.of(), Map.of()));
    }

    // ==================== 成文：门禁（#28 断言①） ====================

    @Test
    @DisplayName("已定稿的报告不许重渲染 —— 那会把已经交出去的字节换掉，而报告号没变")
    void composeRefusesToReRenderAFinalizedReport() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.FINALIZED.getStatus());
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);

        ServiceException ex = assertThrows(ServiceException.class, () -> compose());

        assertEquals(REPORT_COMPOSE_NOT_ALLOWED.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("已定稿"), ex.getMessage());
        // 🔴 #28 断言①：门禁失败的路上一个字节都不许多
        verifyNoInteractions(fileApi);
        verifyNoInteractions(reportMapper);
    }

    @Test
    @DisplayName("已作废的报告不许成文 —— 作废行是档案，不是一份还能再出一稿的草稿")
    void composeRefusesAVoidedReport() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.VOIDED.getStatus());
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);

        ServiceException ex = assertThrows(ServiceException.class, () -> compose());

        assertEquals(REPORT_COMPOSE_NOT_ALLOWED.getCode(), ex.getCode());
        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("模板字节取不回来 → 抛在上传之前（空字节连扫描都过不去，谈不上渲染）")
    void unparsableTemplateBytesAreRejectedBeforeAnyUpload() {
        // 🔴 只桩三个：STRICT_STUBS 会把成功路径那十个桩里剩下的七个报成
        //    「这个用例其实走到了那一步」的假证据 —— 而它没走到，扫描就抛了
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(draft());
        QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
        version.setId(VERSION_ID);
        version.setVersionNo(1);
        when(templateDesignService.getVersion(VERSION_ID)).thenReturn(version);
        when(templateDesignService.readVersionBytes(VERSION_ID)).thenReturn(new byte[0]);

        ServiceException ex = assertThrows(ServiceException.class, () -> compose());

        assertEquals(TEMPLATE_PARSE_FAILED.getCode(), ex.getCode());
        verifyNoInteractions(fileApi);
        verifyNoInteractions(reportMapper);
    }

    // ==================== 成文：成功路径 ====================

    @Test
    @DisplayName("出稿期闸 B：值里带花括号 → 残留按【出现次数】计，而且仍然是成功")
    void composeCountsResidualPlaceholdersByOccurrenceNotDistinct() {
        // 🔴 两格值里是【同一个】残留原文，于是「不去重」与「按次数」在这一个断言里分得开：
        //    去重的话这里是 1
        givenAComposableReport(templateWith(
                "坐落：{{address}}。", "备注：{{remark}}。"),
                textField("address", "××路 1 号 {{leftover}}"),
                textField("remark", "无 {{leftover}}"));

        Composed composed = compose();

        assertEquals(Integer.valueOf(2), composed.placeholderRemaining(),
                "同一个残留原文出现两次要数成两次 —— 纸上印着两处");
        assertEquals(STORED_FILE_ID, composed.wordFileId());
        assertEquals(EXPECTED_FILE_NAME, composed.fileName());
        assertTrue(composed.reserved().isEmpty(), "这份模板没有签章位");
    }

    @Test
    @DisplayName("R55 的两个计数扫得到【表格单元格】里的残留，且五个参数各归各位")
    void composeCountsPaperResidueInTableCells() {
        // 🔴 三处残留【全在单元格里】，正文那一段刻意是干净的 —— 于是这一条同时钉住两件事：
        //    ① 扫描真的走进了表格。只扫段落的话两个计数都是 0，而 R55 的 expr 是 == 0：
        //       「扫不到」与「纸上干净」在库里长得一模一样，那是一条【恒绿的 BLOCK】，
        //       比没有这条规则更坏（QlzgRenderResidueScanner 的类注释第二段）。
        //       而 14 张表里 8 张是标签驱动的，最容易出残留的正是单元格（风险 #37）。
        //    ② 两个计数【不相等】（2 与 1），于是 updateComposeCounts 的后两个参数
        //       被换了位置会在这里红 —— 隔壁那五个 anyInt() 分不出这件事。
        // 🔴 前两格是「冒号后紧跟句读」的空占位符（参照件里真实存在的那一处形状），
        //    它们的模型值【非空】，所以改模板、填值都不管用，只能改那句话本身；
        //    第三格是一个【没有映射也没有同名字段行】的占位符，渲成「【未映射】built_year」。
        //    两类分开摆，是为了让「两个计数被并成了一个」也在这里红
        givenAComposableReport(templateWithCells("本报告经评估师签字后生效。",
                "实际查勘地址为：。",
                "查勘日期：，天气晴。",
                "建成年份：{{built_year}}"));

        compose();

        // 五个数依次是：poi-tl 语法残留 0、字面量扫描 0、模型缺值键 1（built_year）、
        // 纸上空占位符 2、纸上残留标记 1
        verify(reportMapper).updateComposeCounts(REPORT_ID, 0, 0, 1, 2, 1);
    }

    @Test
    @DisplayName("上传之后恰好三条单列 UPDATE，最后一条把 compose_stale 清零")
    void composeWritesBackThreeSingleColumnsAfterTheUpload() {
        givenAComposableReport(templateWith("坐落：{{address}}。"),
                textField("address", "××路 1 号"));

        compose();

        // 🔴 顺序就是 #28 断言① 的实现：先有字节、再改库里指着的编号。
        //    反过来（先改 word_file_id 再上传）的话，上传失败会留下一行
        //    指向【根本不存在】的字节的记录 —— 那是 B9 那类「记录在、字节没了」
        InOrder order = inOrder(fileApi, reportMapper);
        order.verify(fileApi).uploadFile(any(byte[].class), eq(EXPECTED_FILE_NAME),
                eq(DIRECTORY_PREFIX), eq(QlzgDocxIo.DOCX_CONTENT_TYPE),
                eq(FileBizTypeEnum.QLZG_REPORT.getBizType()));
        order.verify(reportMapper).updateWordFileId(REPORT_ID, STORED_FILE_ID);
        // 🔴 五个计数在同一条 UPDATE 里（脚本 23 把「缺值」那一维并进来、
        //    脚本 43 又把 R55 的两维并进来）：它们是同一次成文对同一份产物的五种测量，
        //    拆开写会留下一个「新一次的 0 与上一次的旧值混在一起被复核读到」的窗口。
        //    ⚠️ 五个 anyInt() 分不出【后两个被换了位置】，那由
        //    composeCountsPaperResidueInTableCells 用具体值钉住
        order.verify(reportMapper).updateComposeCounts(eq(REPORT_ID), anyInt(), anyInt(), anyInt(),
                anyInt(), anyInt());
        // 🔴 这一条是 QlzgReportComposeStaleTest 钉不到的那一半（置 0）。
        //    少了它，评估师改一格值之后就【再也】定不了稿，
        //    而报错指着「重新成文」，他刚成过文
        order.verify(reportMapper).updateComposeStale(REPORT_ID, false);
        order.verify(fileApi).presignGetUrl(eq(STORED_URL), eq(EXPIRE_SECONDS), any());
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("重新出稿会把上一版变成孤儿字节 —— 所以那个编号必须返回给调用方")
    void recomposingReportsTheFileItOrphaned() {
        QlzgReportDO report = givenAComposableReport(templateWith("坐落：{{address}}。"),
                textField("address", "××路 1 号"));
        report.setWordFileId(PREVIOUS_FILE_ID);

        Composed composed = compose();

        assertEquals(PREVIOUS_FILE_ID, composed.replacedFileId());
        assertEquals(STORED_FILE_ID, composed.wordFileId());
        // ⚠️ FileApi 没有删除：PREVIOUS_FILE_ID 那一份字节从此没人指着，
        //    但仍然计在 QLZG_REPORT 名下。这笔债记在 I6，见类注释
    }

    @Test
    @DisplayName("依据表的 report_id 回填在一次成文里恰好发生一次")
    void composeBindsTheEvidenceTablesExactlyOnce() {
        givenAComposableReport(templateWith("坐落：{{address}}。"),
                textField("address", "××路 1 号"));

        compose();

        // 🔴 「第二次、也是最后一次回填」：第一次在 createReport。
        //    这里多调一次的话，四张依据表会被按【当下】的标的归属重绑一遍，
        //    而一份在制报告的依据集合本该在立项那一刻就定下来
        verify(reportService, times(1)).bindEvidence(REPORT_ID, SUBJECT_ID);
    }

    // ==================== 下载与计量 ====================

    /**
     * 🔴 分工：本类只断言「qlzg 声明的用途是对的」，落行由 infra 那一处负责
     * （{@code FileServiceImplTest#testPresignGetUrl_签发即落一行意图计量} 钉住）。
     *
     * <p>为什么不在这里断言 {@code fileUsageApi} 被调过一次：那一行是
     * {@code FileServiceImpl#presignGetUrl} 落的，本类的 {@code fileApi} 是桩，
     * 桩不会去调真的 infra。在这里断言它，等于断言「桩自己调了自己」——
     * 而这类断言最坏的地方是它<b>永远绿</b>。
     */
    @Test
    @DisplayName("下载在【点击那一刻】声明用途 DOWNLOAD + 报告编号，计量由签发那一处落")
    void downloadingDeclaresItsPurposeOnceAtClickTime() {
        givenAComposedReport(QlzgReportStatusEnum.DRAFT.getStatus());
        givenStoredFile();
        givenPresignedUrl();
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);

        WordFile file = service.getWordFileUrl(REPORT_ID);

        assertEquals(PRESIGNED_URL, file.url());
        assertEquals(Boolean.TRUE, file.presigned());
        // 🔴 填的是 infra 回来的【实际生效值】，不是这里请求的 EXPIRE_SECONDS
        assertEquals(Integer.valueOf(PRESIGNED_EXPIRE_SECONDS), file.expireSeconds());
        assertEquals(Long.valueOf(STORED_SIZE), file.fileSize());

        FileUsagePresignContext context = capturedPresignContext();
        // 🔴 DOWNLOAD 与 PREVIEW 在账单上是两行、两个价，所以这个字面量必须由服务端写死
        assertEquals(FileUsageActionEnum.DOWNLOAD.getAction(), context.getAction());
        // 🔴 bizId 是报告编号：出账时要能回答「这笔流量是哪份报告产生的」。
        //    不是 file_id —— file_id 已经单独成列了
        assertEquals(REPORT_ID, context.getBizId());
        assertEquals(FileUsageClientTypeEnum.WEB.getClientType(), context.getClientType());
        // 🔴 一次点击只签发一次：两行的后果是账单收两次钱，
        //    而其中一行永远匹配不上对象存储的访问日志，于是被解释成「暂估」
        verify(fileApi, times(1)).presignGetUrl(anyString(), anyInt(), any());
    }

    @Test
    @DisplayName("从没成过文的报告不给下载地址，也不签发 —— 没有东西可下载")
    void downloadRefusesWhenNothingWasEverComposed() {
        QlzgReportDO report = draft();
        report.setWordFileId(null);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getWordFileUrl(REPORT_ID));

        assertEquals(REPORT_WORD_FILE_MISSING.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains(REPORT_NO), ex.getMessage());
        verifyNoInteractions(fileApi);
    }

    @Test
    @DisplayName("草稿下载回来的 finalized=false —— 草稿与定稿在纸上长得一模一样")
    void aDraftDownloadSaysItIsADraft() {
        givenAComposedReport(QlzgReportStatusEnum.DRAFT.getStatus());
        givenStoredFile();
        givenPresignedUrl();
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.APP);

        WordFile file = service.getWordFileUrl(REPORT_ID);

        assertFalse(file.finalized(), "界面上必须说清这是草稿，否则「把草稿当定稿交出去」是执业事故");
        assertEquals(FileUsageClientTypeEnum.APP.getClientType(),
                capturedPresignContext().getClientType(), "client_type 要能单独查出来（D17④）");
    }

    @Test
    @DisplayName("定稿之后下载回来的 finalized=true")
    void aFinalizedDownloadSaysItIsFinal() {
        givenAComposedReport(QlzgReportStatusEnum.FINALIZED.getStatus());
        givenStoredFile();
        givenPresignedUrl();
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);

        assertTrue(service.getWordFileUrl(REPORT_ID).finalized());
    }

    @Test
    @DisplayName("非 S3 存储没有直链 → 原样透传 infra 回落出的带令牌中转地址，presigned=false 但照样有有效期")
    void aNonPresignedStoreFallsBackToTheRelayRoute() {
        givenAComposedReport(QlzgReportStatusEnum.DRAFT.getStatus());
        givenStoredFile();
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);
        // 🔴 私有化部署（多为 LOCAL 存储）天天走这一支，它不是异常路径。
        //    打的是【返回】不是【抛异常】：infra 早已不抛 UnsupportedOperationException，
        //    它在 presignGetUrl 内部当场铸一枚一次性令牌。本类要是再自己 catch 一遍，
        //    就会退回【不带令牌的裸 url】—— 那正是缺陷 #111 的那半个洞
        when(fileApi.presignGetUrl(anyString(), anyInt(), any())).thenReturn(
                new FilePresignedGetRespDTO().setUrl(RELAY_URL)
                        .setExpireSeconds(PRESIGNED_EXPIRE_SECONDS));

        WordFile file = service.getWordFileUrl(REPORT_ID);

        // 🔴 url 必须【逐字】透传：令牌在 query 上，本类要是自己去拼地址或者剪掉 query，
        //    作业台点「下载」就会拿到 403，而那句报错长得像「权限没配」
        assertEquals(RELAY_URL, file.url());
        assertEquals(Boolean.FALSE, file.presigned());
        // 🔴 回落形态【也有】TTL —— 令牌跟直链一样是短时效的，界面上要给倒计时。
        //    ⚠️ 前端判「要不要提示过期」的条件是 expireSeconds 非空，【不是】presigned
        assertEquals(Integer.valueOf(PRESIGNED_EXPIRE_SECONDS), file.expireSeconds());
        // 🔴 这一支【不落 INTENT】：签发没有发生，落一行的后果是 LOCAL 部署下
        //    每一次文件读取都多出一行永远对不上账的意图流量。
        //    字节真的会从中转路由出去，那一行由中转路由在拷完之后记成 RELAY（实测值，更准）。
        //    这条断言写不出来也不该写：qlzg 侧已经不持计量 API 了，
        //    「不落行」由 FileServiceImplTest#testPresignGetUrl_存储不支持时回落成带令牌的中转地址 钉住
    }

    @Test
    @DisplayName("infra_file 里查不到那一行 → 报「没有成稿」，不签发")
    void aMissingFileRowIsReportedAsNothingComposed() {
        givenAComposedReport(QlzgReportStatusEnum.DRAFT.getStatus());
        // 🔴 getFileList 对「不存在」与「跨租户不可见」都只返回空列表、从不抛，
        //    所以它【不能】当存在性检查用 —— 空列表在这里就是「读不出来」
        when(fileApi.getFileList(List.of(STORED_FILE_ID))).thenReturn(List.of());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getWordFileUrl(REPORT_ID));

        assertEquals(REPORT_WORD_FILE_MISSING.getCode(), ex.getCode());
        verify(fileApi, never()).presignGetUrl(anyString(), anyInt(), any());
    }

    // ==================== 装配 ====================

    private Composed compose() {
        return TenantUtils.execute(TENANT_ID, () -> service.compose(REPORT_ID));
    }

    /** 一份可成文的草稿：状态 DRAFT、钉住了模板版本、还没成过文 */
    private static QlzgReportDO draft() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo(REPORT_NO);
        report.setSubjectId(SUBJECT_ID);
        report.setProjectId(PROJECT_ID);
        report.setTemplateVersionId(VERSION_ID);
        report.setReportType(QlzgReportTypeEnum.TECHNICAL.getType());
        report.setTitle("××住宅抵押价值评估");
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setVersionNo(1);
        report.setPlaceholderRemaining(0);
        return report;
    }

    /**
     * 成功路径的全部桩。🔴 一个都不多：{@code calcResultService} 与 {@code caseMapper}
     * <b>刻意不桩</b> —— 「先建报告、后做结果确定」是正常路径，
     * 前者返回 {@code null} 时 {@code loadCalcFacts} 给出两张只有表头的结构表
     *
     * <p>🔴 门禁失败的用例<b>不要</b>复用本方法，自己桩那三个就够 ——
     * 多出来的桩会被 STRICT_STUBS 报红，而那条红恰好是有用的：
     * 它证明这个用例确实没走到后面去
     *
     * @param templateBytes 模板 docx 的字节
     */
    private QlzgReportDO givenAComposableReport(byte[] templateBytes, QlzgReportFieldDO... fields) {
        QlzgReportDO report = draft();
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);

        QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
        version.setId(VERSION_ID);
        version.setVersionNo(1);
        // 🔴 映射快照留空 = 走【按名字回落】：平台公共模板里占位符名就是字段键
        when(templateDesignService.getVersion(VERSION_ID)).thenReturn(version);
        when(templateDesignService.readVersionBytes(VERSION_ID)).thenReturn(templateBytes);

        when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(fields));
        when(reportSectionMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of());

        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY_CODE);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
        when(categoryService.getParamSchemaItems(eq(CATEGORY_CODE), isNull())).thenReturn(List.of());

        when(tenantApi.getTenantName(TENANT_ID)).thenReturn(ORG_NAME);
        when(fileApi.uploadFile(any(byte[].class), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(storedFile());
        when(fileApi.presignGetUrl(eq(STORED_URL), eq(EXPIRE_SECONDS), any())).thenReturn(presignedGetResp());
        // 成稿完立刻签发一次直链给前端预览，签发要带 client_type。
        // resolve() 在真代码里永不为 null（无请求上下文时兜 web），桩不兜就得自己给
        when(clientTypeResolver.resolve()).thenReturn(FileUsageClientTypeEnum.WEB);
        return report;
    }

    /** 现建一份真 docx。🔴 建字节而不是伪造扫描结果：出稿期闸 B 数的是【渲染产物】 */
    private static byte[] templateWith(String... paragraphs) {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String text : paragraphs) {
                doc.createParagraph().createRun().setText(text);
            }
            return QlzgDocxIo.toBytes(doc);
        } catch (Exception e) {
            throw new IllegalStateException("建不出测试用的 docx", e);
        }
    }

    /**
     * 现建一份带<b>表格</b>的真 docx：一段正文 + 一列 N 行的表，每行一格
     *
     * <p>🔴 与 {@link #templateWith} 同样是<b>建字节</b>而不是伪造扫描结果，
     * 理由相同（闸 B 数的是渲染产物）；而这里必须有一个表格，是因为
     * R55 那两个计数的<b>全部</b>价值就在于「扫得到单元格里」。
     *
     * <p>⚠️ {@code createTable} 会给每一格先建一个<b>空段落</b>，
     * 所以取 {@code getParagraphs().get(0)} 来写而不是 {@code cell.setText(...)}：
     * 后者是<b>追加</b>一个段落，一格会变成两行，而空占位符的判据是
     * 「冒号后紧跟句读」这种<b>同一段落内</b>的相邻关系 —— 分成两段就数不到了，
     * 于是这条断言会假红，而假红的守卫会被下一个人直接删掉。
     */
    private static byte[] templateWithCells(String paragraph, String... cellTexts) {
        try (XWPFDocument doc = new XWPFDocument()) {
            doc.createParagraph().createRun().setText(paragraph);
            XWPFTable table = doc.createTable(cellTexts.length, 1);
            for (int i = 0; i < cellTexts.length; i++) {
                XWPFTableCell cell = table.getRow(i).getCell(0);
                cell.getParagraphs().get(0).createRun().setText(cellTexts[i]);
            }
            return QlzgDocxIo.toBytes(doc);
        } catch (Exception e) {
            throw new IllegalStateException("建不出测试用的 docx", e);
        }
    }

    private static QlzgReportFieldDO textField(String fieldKey, String valueStr) {
        QlzgReportFieldDO row = new QlzgReportFieldDO();
        row.setReportId(REPORT_ID);
        row.setFieldKey(fieldKey);
        row.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        row.setPlaceholder(fieldKey);
        row.setSort(1);
        row.setValueStr(valueStr);
        row.setSourceType(QlzgReportFieldSourceTypeEnum.MANUAL.getType());
        row.setIsMarked(false);
        row.setIsConfirmed(false);
        return row;
    }

    private static FileRespDTO storedFile() {
        FileRespDTO file = new FileRespDTO();
        file.setId(STORED_FILE_ID);
        file.setConfigId(STORED_CONFIG_ID);
        file.setName(EXPECTED_FILE_NAME);
        // 🔴 连接符要自己补：infra 的 generateUploadPath 是 directory + "/" + name，
        //    而 DIRECTORY_PREFIX 结尾【不带】斜杠（带了会被 validateDirectory 判成空路径段）
        file.setPath(DIRECTORY_PREFIX + "/" + EXPECTED_FILE_NAME);
        file.setUrl(STORED_URL);
        file.setType(QlzgDocxIo.DOCX_CONTENT_TYPE);
        file.setSize(STORED_SIZE);
        file.setBizType(FileBizTypeEnum.QLZG_REPORT.getBizType());
        return file;
    }

    /** 下载那几个用例的报告：已经成过文，库里指着 {@link #STORED_FILE_ID} */
    private void givenAComposedReport(String status) {
        QlzgReportDO report = draft();
        report.setStatus(status);
        report.setWordFileId(STORED_FILE_ID);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);
    }

    private void givenStoredFile() {
        when(fileApi.getFileList(List.of(STORED_FILE_ID))).thenReturn(List.of(storedFile()));
    }

    private void givenPresignedUrl() {
        when(fileApi.presignGetUrl(eq(STORED_URL), eq(EXPIRE_SECONDS), any())).thenReturn(presignedGetResp());
    }

    /**
     * infra 那一侧的返回值：地址 + presign 唯一号 + <b>实际生效</b>的有效期
     *
     * <p>🔴 {@code setPresigned(true)} 必须显式写：那个字段默认是 {@code false}
     * （朝安全一侧兜的），漏写这一句的话「透传 presigned」那条断言就永远为假、
     * 而它本该在 infra 忘了置位时变红
     */
    private static FilePresignedGetRespDTO presignedGetResp() {
        return new FilePresignedGetRespDTO().setUrl(PRESIGNED_URL)
                .setPresignId(PRESIGN_ID).setExpireSeconds(PRESIGNED_EXPIRE_SECONDS)
                .setPresigned(true);
    }

    /**
     * 抓住 qlzg 交给 infra 的那个计量上下文
     *
     * <p>🔴 抓的是<b>声明</b>，不是流水：流水由 {@code FileServiceImpl#presignGetUrl} 落，
     * 而本类的 {@code fileApi} 是桩，桩不会去调真的 infra
     */
    private FileUsagePresignContext capturedPresignContext() {
        ArgumentCaptor<FileUsagePresignContext> captor =
                ArgumentCaptor.forClass(FileUsagePresignContext.class);
        verify(fileApi).presignGetUrl(eq(STORED_URL), eq(EXPIRE_SECONDS), captor.capture());
        return captor.getValue();
    }

    /**
     * 🔴 本类里<b>唯一</b>能拦住「目录结尾多一个斜杠」的一条断言
     *
     * <p>其余用例都把 {@code fileApi} 打成了桩，而桩<b>不跑</b> infra 的
     * {@code FilePathUtils#validateDirectory}。于是 {@code DIRECTORY_PREFIX} 写成
     * {@code "qlzg/report/"} 的那阵子，本类<b>全绿</b>，而真跑起来
     * {@code FileServiceImpl#generateUploadPath} 按 {@code /} 切段、
     * 结尾那个斜杠切出一个<b>空段</b>、抛 {@code 1001003003 文件路径不正确} ——
     * 表现是「任何一份报告都出不了稿」，且与报告内容、模板、字段值全都无关。
     * 把 infra 那条校验搬进测试里，是这类「桩把校验一起桩掉了」唯一的补法。
     */
    @Test
    void directoryMustSurviveInfraValidator() {
        assertDoesNotThrow(() -> FilePathUtils.validateDirectory(
                QlzgReportComposeServiceImpl.DIRECTORY_PREFIX));
        // 🔴 顺带钉住它不是空串：空串同样能过 validateDirectory（它允许为空），
        //    而空目录会把成稿落进存储根，I6 那个「按前缀回收孤儿件」的任务就再也扫不到
        assertFalse(QlzgReportComposeServiceImpl.DIRECTORY_PREFIX.isBlank());
    }

}
