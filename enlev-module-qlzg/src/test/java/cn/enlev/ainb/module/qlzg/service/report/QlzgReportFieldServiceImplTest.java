package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldMaterialAttachReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.phrase.QlzgPhraseService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_NOT_IN_PROJECT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.MATERIAL_PARAGRAPH_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_IMMUTABLE_AFTER_FINALIZED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code attachMaterialProvenance} —— 八类溯源里 {@code MATERIAL} 这一类<b>唯一</b>的生产者
 *
 * <h3>🔴 本文件钉住的是「验收 D8 判据③」那一句能不能成立</h3>
 * 判据③要的是「{@code MATERIAL} 类能定位到某一段，点开看到<b>原文快照</b>（不是链接）」。
 * 在这个方法之前，全仓 {@code grep} 那个枚举常量是 <b>0 命中</b> ——
 * 判据③不是「实现得对不对」的问题，是<b>根本不存在这一类行</b>，
 * 弹层永远弹不出 MATERIAL，而 D8 签不了字。
 *
 * <h3>🔴 三条最容易被后来人「顺手优化」掉的性质，各有一个用例钉着</h3>
 * <ol>
 *   <li><b>补一次出处不许把已成文的 Word 打回未成文态</b>（{@code NoSideEffects}）——
 *       判据是 {@code verifyNoInteractions(reportMapper)}，比 {@code never()} 更严：
 *       连「读了一次报告行」都不许。这正是本方法<b>不</b>并进
 *       {@code saveFieldValue} 的全部理由，并进去就等于「补依据 = 改值」；</li>
 *   <li><b>越界不回落成整篇正文</b>（{@code Rejections}）—— 回落之后弹层照样弹出、
 *       照样显示一段原文，界面看起来是「定位成功了」，
 *       而 locator 上那个段号指的是另一段话。这是本方法唯一一处
 *       「静默通过比报错更坏」的地方；</li>
 *   <li><b>幂等判据是三元组，不是「这一格有没有 MATERIAL 行」</b>
 *       （{@code Idempotency} 的两个用例成对出现）—— 粗判据会把
 *       「面积看权证第 12 段、现状看查勘记录第 3 段」这个<b>正当</b>动作当成重复。</li>
 * </ol>
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 幂等那个用例<b>刻意不桩</b> {@code provenanceService.create}：
 * 桩了它就证明不了「第二次没有新写一行」，
 * 而 {@code verify(…, never())} 加上「没有多余的 stub」这两件事一起才是证据
 */
@DisplayName("报告字段 - 挂资料原文依据（MATERIAL 类溯源）")
class QlzgReportFieldServiceImplTest extends BaseMockitoUnitTest {

    /** 三段正文。🔴 第 1 段是<b>两行</b>，为的是钉住「段内换行原样保留、段间空行不算段」 */
    private static final String THREE_PARAGRAPHS =
            "不动产权证号：浙（2025）杭州市不动产权第 0012345 号\n建筑面积 128.60 平方米"
                    + "\n\n权利人：张三，共有情况：单独所有"
                    + "\n\n附记：本宗地用途为住宅，使用权期限至 2085 年 6 月 30 日";

    private static final Long FIELD_ID = 9216L;
    private static final Long REPORT_ID = 3072L;
    private static final Long PROJECT_ID = 512L;
    private static final Long MATERIAL_ID = 4096L;
    private static final Long FILE_ID = 777L;
    private static final String FILE_NAME = "不动产权证.pdf";
    private static final String REPORT_NO = "启凌估字〔2026〕第 0001 号";

    @InjectMocks
    private QlzgReportFieldServiceImpl service;

    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgMaterialMapper materialMapper;
    @Mock
    private QlzgReportService reportService;
    @Mock
    private QlzgProvenanceService provenanceService;
    // ⚠️ 以下四个是本类其余方法的依赖，attachMaterialProvenance 一个都不碰。
    //    @InjectMocks 需要它们在，STRICT_STUBS 只管「桩了没用」，不管「注了没用」
    @Mock
    private QlzgProjectService projectService;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgPhraseService phraseService;

    // ==================== 夹具 ====================

    private QlzgReportFieldMaterialAttachReqVO reqVO(Integer paragraphNo) {
        QlzgReportFieldMaterialAttachReqVO reqVO = new QlzgReportFieldMaterialAttachReqVO();
        reqVO.setFieldId(FIELD_ID);
        reqVO.setMaterialId(MATERIAL_ID);
        reqVO.setParagraphNo(paragraphNo);
        return reqVO;
    }

    private void stubField(Long reportId) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setId(FIELD_ID);
        field.setReportId(reportId);
        when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(field);
    }

    private void stubReport(String status) {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        report.setReportNo(REPORT_NO);
        report.setStatus(status);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);
    }

    private void stubMaterial(Long projectId) {
        QlzgMaterialDO material = new QlzgMaterialDO();
        material.setId(MATERIAL_ID);
        material.setProjectId(projectId);
        material.setFileName(FILE_NAME);
        material.setFileId(FILE_ID);
        when(materialMapper.selectById(MATERIAL_ID)).thenReturn(material);
    }

    /** 🔴 这一格上<b>已经</b>挂着的溯源行。空列表 = 一格依据都没有 */
    private void stubAttached(QlzgProvenanceDO... rows) {
        List<QlzgProvenanceDO> list = new ArrayList<>(List.of(rows));
        when(provenanceService.getProvenanceListByField(FIELD_ID)).thenReturn(list);
    }

    private QlzgProvenanceDO materialRow(Long id, Long sourceId, String locator) {
        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setId(id);
        row.setSourceType(QlzgProvenanceSourceTypeEnum.MATERIAL.getType());
        row.setSourceId(sourceId);
        row.setLocator(locator);
        return row;
    }

    /** 一份可写报告 + 同项目的资料 + 三段正文 + 这一格上还没有任何依据 */
    private void stubHappyPath() {
        stubField(REPORT_ID);
        stubReport("DRAFT");
        stubMaterial(PROJECT_ID);
        when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(THREE_PARAGRAPHS);
        stubAttached();
    }

    // ==================== 用例 ====================

    @Nested
    @DisplayName("落库的那一行")
    class TheRowItWrites {

        @Test
        @DisplayName("🔴 D8③ 快照是【那一段的原文】，定位符是「文件名 s段号」，段号从 1 起")
        void snapshotIsThatParagraphVerbatimAndLocatorCarriesTheFileName() {
            stubHappyPath();
            when(provenanceService.create(any())).thenReturn(6001L);

            Long provenanceId = service.attachMaterialProvenance(reqVO(2));

            assertEquals(6001L, provenanceId);
            ArgumentCaptor<QlzgProvenanceService.CreateCommand> captor =
                    ArgumentCaptor.forClass(QlzgProvenanceService.CreateCommand.class);
            verify(provenanceService).create(captor.capture());
            QlzgProvenanceService.CreateCommand command = captor.getValue();

            assertEquals(REPORT_ID, command.getReportId());
            assertEquals(FIELD_ID, command.getFieldId());
            assertEquals(QlzgProvenanceSourceTypeEnum.MATERIAL, command.getSourceType());
            // 🔴 source_id 指【资料行】，不是那一份字节（file_id 另有 snapshot_file_id 一列）
            assertEquals(MATERIAL_ID, command.getSourceId());
            assertEquals(FILE_ID, command.getSnapshotFileId());
            // 🔴 带上文件名：清单端点刻意不 join 资料表，光一个「s2」说不出是哪份文件
            assertEquals(FILE_NAME + " s2", command.getLocator());
            // 🔴 逐字：段内的换行保留，段间的空行不进来，一个字都没被加工过
            assertEquals("权利人：张三，共有情况：单独所有", command.getSnapshotText());
            // 🔴 快照时间由本方法给（不是让 Service 兜 now()）：
            //    「这份证据什么时候固定的」在质询时是要答的
            assertNull(command.getConfidence(), "MATERIAL 类的依据是确定的，不许带置信度");
        }

        @Test
        @DisplayName("第 1 段就是 s1，不是 s0 —— 档案里出现 s0 会让翻档案的人以为漏了一段")
        void firstParagraphIsNumberedOneNotZero() {
            stubHappyPath();
            when(provenanceService.create(any())).thenReturn(6002L);

            service.attachMaterialProvenance(reqVO(1));

            ArgumentCaptor<QlzgProvenanceService.CreateCommand> captor =
                    ArgumentCaptor.forClass(QlzgProvenanceService.CreateCommand.class);
            verify(provenanceService).create(captor.capture());
            assertEquals(FILE_NAME + " s1", captor.getValue().getLocator());
            assertEquals("不动产权证号：浙（2025）杭州市不动产权第 0012345 号\n建筑面积 128.60 平方米",
                    captor.getValue().getSnapshotText());
        }
    }

    @Nested
    @DisplayName("拒绝")
    class Rejections {

        @Test
        @DisplayName("字段不存在 → REPORT_FIELD_NOT_EXISTS，且不读资料")
        void unknownFieldIsRejected() {
            when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(null);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.attachMaterialProvenance(reqVO(1)));

            assertEquals(REPORT_FIELD_NOT_EXISTS.getCode(), ex.getCode());
            verifyNoInteractions(materialMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 已定稿 → REPORT_IMMUTABLE_AFTER_FINALIZED，且【一次资料都不读】")
        void finalizedReportIsRejected() {
            stubField(REPORT_ID);
            stubReport("FINALIZED");

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.attachMaterialProvenance(reqVO(1)));

            assertEquals(REPORT_IMMUTABLE_AFTER_FINALIZED.getCode(), ex.getCode());
            // 🔴 定稿之后补依据也不行：档案已经交出去了，
            //    事后加一行溯源等于「定稿那一刻它有依据」这句话变成了假的
            verifyNoInteractions(materialMapper, provenanceService);
        }

        @Test
        @DisplayName("资料不存在 → MATERIAL_NOT_EXISTS")
        void unknownMaterialIsRejected() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            when(materialMapper.selectById(MATERIAL_ID)).thenReturn(null);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.attachMaterialProvenance(reqVO(1)));

            assertEquals(MATERIAL_NOT_EXISTS.getCode(), ex.getCode());
            verifyNoInteractions(provenanceService);
        }

        @Test
        @DisplayName("🔴 跨项目的资料 → MATERIAL_NOT_IN_PROJECT，且【不去读它的正文】")
        void materialFromAnotherProjectIsRejected() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            stubMaterial(999L);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.attachMaterialProvenance(reqVO(1)));

            assertEquals(MATERIAL_NOT_IN_PROJECT.getCode(), ex.getCode());
            // 🔴 归属排在切段之前：跨项目的那一份切出来的段落是【合法】的，
            //    而合法性正是它危险的地方 —— 弹层会如实显示一段原文，那段原文属于别的标的
            verify(materialMapper, never()).selectTextContentById(anyLong());
            verifyNoInteractions(provenanceService);
        }

        @Test
        @DisplayName("🔴 段号越界 → MATERIAL_PARAGRAPH_OUT_OF_RANGE，第二个参数是总段数")
        void paragraphBeyondTheLastOneIsRejected() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            stubMaterial(PROJECT_ID);
            when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(THREE_PARAGRAPHS);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.attachMaterialProvenance(reqVO(4)));

            assertEquals(MATERIAL_PARAGRAPH_OUT_OF_RANGE.getCode(), ex.getCode());
            // 🔴 报错里要带上「一共几段」：前端拿到的是一句能直接显示的话，
            //    而不是要它自己再查一次总段数才知道该往回退到哪
            assertTrue(ex.getMessage().contains("一共切出 3 段"),
                    "命中说明要把总段数填进去，实际是：" + ex.getMessage());
            verifyNoInteractions(provenanceService);
        }

        @Test
        @DisplayName("🔴 抽不出正文（扫描件 / 失败 / 还在抽）共用同一条码，总段数 0 —— 不回落成整篇")
        void materialWithoutExtractedTextIsRejected() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            stubMaterial(PROJECT_ID);
            when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(null);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.attachMaterialProvenance(reqVO(1)));

            assertEquals(MATERIAL_PARAGRAPH_OUT_OF_RANGE.getCode(), ex.getCode());
            verify(provenanceService, never()).create(any());
        }
    }

    @Nested
    @DisplayName("幂等")
    class Idempotency {

        @Test
        @DisplayName("🔴 同一段重复挂 → 返回已有的那一行，【一次都不新写】")
        void sameParagraphAgainReturnsTheExistingRow() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            stubMaterial(PROJECT_ID);
            when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(THREE_PARAGRAPHS);
            stubAttached(materialRow(6001L, MATERIAL_ID, FILE_NAME + " s2"));

            Long provenanceId = service.attachMaterialProvenance(reqVO(2));

            assertEquals(6001L, provenanceId);
            // 🔴 create 刻意【不桩】：STRICT_STUBS 下多余的 stub 会直接报错，
            //    所以「这里没有 stub」本身就是「这条路径走不到 create」的一半证据
            verify(provenanceService, never()).create(any());
        }

        @Test
        @DisplayName("🔴 同一份资料的【另一段】是新的一行 —— 幂等判据是三元组，不是「有没有 MATERIAL 行」")
        void anotherParagraphOfTheSameMaterialIsANewRow() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            stubMaterial(PROJECT_ID);
            when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(THREE_PARAGRAPHS);
            stubAttached(materialRow(6001L, MATERIAL_ID, FILE_NAME + " s2"));
            when(provenanceService.create(any())).thenReturn(6003L);

            Long provenanceId = service.attachMaterialProvenance(reqVO(3));

            assertEquals(6003L, provenanceId);
            verify(provenanceService).create(any());
        }

        @Test
        @DisplayName("🔴 另一份资料的同一段号也是新的一行（面积看权证、现状看查勘记录）")
        void theSameParagraphNumberOnAnotherMaterialIsANewRow() {
            stubField(REPORT_ID);
            stubReport("DRAFT");
            stubMaterial(PROJECT_ID);
            when(materialMapper.selectTextContentById(MATERIAL_ID)).thenReturn(THREE_PARAGRAPHS);
            // 已挂的是【另一份】资料的 s2，source_id 不同
            stubAttached(materialRow(6001L, 8888L, "实地查勘记录.docx s2"));
            when(provenanceService.create(any())).thenReturn(6004L);

            Long provenanceId = service.attachMaterialProvenance(reqVO(2));

            assertEquals(6004L, provenanceId);
            verify(provenanceService).create(any());
        }
    }

    @Nested
    @DisplayName("没有副作用")
    class NoSideEffects {

        @Test
        @DisplayName("🔴 补一次出处【不】把已成文的 Word 打回未成文态，也【不】动那一格的主出处指针")
        void attachingEvidenceDoesNotInvalidateTheComposedWord() {
            stubHappyPath();
            when(provenanceService.create(any())).thenReturn(6005L);

            service.attachMaterialProvenance(reqVO(2));

            // 🔴 reportMapper 是 compose_stale 唯一的写入方。verifyNoInteractions 比 never() 严：
            //    连读都不许读。这一句正是本方法【不】并进 saveFieldValue 的全部理由 ——
            //    并进去的话「补依据」会连带触发「值变了 ⇒ Word 不作数」
            //    与「值变了 ⇒ 红标确认作废」，一次纯证据动作会静默毁掉评估师此前的确认
            verifyNoInteractions(reportMapper);
            // 🔴 provenance_id 是「这一格的主出处」，由 saveFieldValue 落定。
            //    这里指过去的话，一格【没有值】的字段也能过定稿那道覆盖率闸
            verify(reportFieldMapper, never()).updateById(any(QlzgReportFieldDO.class));
            verifyNoInteractions(projectService, categoryService, phraseService);
        }
    }
}
