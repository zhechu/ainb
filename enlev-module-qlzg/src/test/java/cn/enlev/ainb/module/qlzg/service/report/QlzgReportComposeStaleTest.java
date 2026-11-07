package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportPhraseInsertReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.phrase.QlzgPhraseService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code compose_stale} 的置位与不置位 —— {@link QlzgReportServiceImpl} 第二道定稿闸的<b>事实来源</b>
 *
 * <h3>🔴 这一列的存在理由：Word 是字节，库里的值是数，两者会分岔而不报错</h3>
 * 出稿之后评估师又改了一格值，那份 {@code word_file_id} 指着的 docx 上印的还是旧数。
 * 没有这一列的话，定稿那道闸只能看见「有 Word」，于是<b>一份印着旧数的报告被定稿</b>：
 * 状态是 FINALIZED、下载链接照发、库里那一格是新数 —— 三处各自都合法，
 * 只有把纸与库并排看才发现不是同一个数。
 * 而它不会以任何形式报错，这正是它必须被钉住的原因。
 *
 * <h3>🔴 判据<b>刻意窄</b>：只调 {@code sort} 或 {@code placeholder} 不算改值</h3>
 * 与「改值会把已确认的红标打回未确认」共用 {@code valueChanged} 那一个判据，
 * 所以本文件的第 3 个用例同时断言两件事 —— 那不是在扩大范围，
 * 而是在钉「同一个判据」这句写在代码里的承诺：
 * 判据宽了，评估师调一次段落顺序就要重渲染一遍（一份 docx 六分钟量级），
 * 而 {@code FileApi} <b>没有删除</b>，重渲染就多一份留在对象存储里的孤儿字节。
 *
 * <h3>🔴 没成过文就<b>一条 UPDATE 都不发</b>，不是「发了但值为 0」</h3>
 * {@code REPORT_WORD_FILE_MISSING} 在闸门顺序里排在 {@code REPORT_COMPOSE_STALE} 前面，
 * 所以 {@code word_file_id} 为空时这一列根本不会被读到。
 * 而填第一版报告要写几十格值 —— 每格多发一条 UPDATE 就是几十条无人读取的写。
 * 于是这里断言的是 {@code verifyNoInteractions}，比 {@code never()} 更严：
 * 它连「读了 {@code qlzg_report} 一次」都不许。
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 每个用例只桩它真的会走到的调用。特别是 {@code template_version_id} <b>刻意留空</b>：
 * 那样 {@code frozenSectionSchema} 直接返回 {@code null}，合法集合里就没有章节那一半，
 * 反查章节也无从谈起（{@code deriveSection} 早退），
 * 不必为了「字段键合法」这道无关的校验去伪造一份能解析的 {@code section_schema} 快照
 *
 * <h3>🔴 {@code markConfirmed} 是接口里的 {@code default} 方法，mock 上<b>不执行</b></h3>
 * 返回 {@code int} 的 {@code default} 方法在 mock 上给 {@code 0}，
 * 而 0 在本方法里的含义是「CAS 输了」→ 抛 {@code REPORT_FIELD_NOT_MARKED}。
 * 所以第 5 个用例必须显式桩成 1，否则它测的是一条报错路径
 *
 * <h3>⚠️ 本文件钉不到「置 0」那一半</h3>
 * 清零发生在成文成功之后（{@code QlzgReportComposeServiceImpl}），
 * 而那一条路径要桩模板版本、docx 字节、{@code FileApi} 与整个渲染模型 ——
 * 归 I4-f 的成文测试
 *
 * @author 走进新时代
 */
class QlzgReportComposeStaleTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;
    private static final String REPORT_NO = "PG-2026-住宅-000123";
    private static final Long PROJECT_ID = 1536L;
    private static final String CATEGORY_CODE = "住宅";
    private static final Long SECTION_ID = 5120L;
    private static final Long FIELD_ID = 9216L;
    private static final Long WORD_FILE_ID = 16384L;
    private static final Long PHRASE_ID = 4096L;
    private static final String FIELD_KEY = "address";
    private static final Long CONFIRMER_ID = 777L;

    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgReportSectionMapper reportSectionMapper;
    @Mock
    private QlzgTemplateVersionMapper templateVersionMapper;
    @Mock
    private QlzgReportService reportService;
    @Mock
    private QlzgProjectService projectService;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgPhraseService phraseService;
    /**
     * 🔴 I6-a 加的协作者：改值 / 补格 / 确认字段都会写一行溯源
     * （MANUAL 类，或话术那一支的 TEMPLATE 类）
     *
     * <p>⚠️ {@code @InjectMocks} 对没有对应 {@code @Mock} 的字段是<b>静默留 null</b> 的，
     * 所以漏掉它不会在装配那一刻报错，而是在被测代码第一次解引用时抛 NPE ——
     * 报错指向「改一个字段值炸了」，不指向「测试少装了一个依赖」。
     * 实测（2026-11-04）本类 4 条用例就是这么红的。
     *
     * <p>🔴 刻意<b>不打桩</b>：{@code create} 未打桩时返回 {@code null}，
     * 落到 {@code qlzg_report_field.provenance_id} 那一列上就是一个空值 ——
     * 而本类验的是 {@code compose_stale} 的翻转，与溯源编号无关。
     * 那一段由 {@code QlzgReportFieldServiceImplTest} 与
     * {@code QlzgProvenanceServiceImplTest} 各自钉住，不在这里重复
     */
    @Mock
    private QlzgProvenanceService provenanceService;

    @InjectMocks
    private QlzgReportFieldServiceImpl service;

    // ==================== 置 1 ====================

    @Test
    @DisplayName("新建一格 → 那份 Word 上没有它，一律算改值")
    void insertingAFieldInvalidatesTheComposedWord() {
        givenComposedReport();
        givenFieldKeyIsLegal();
        when(reportFieldMapper.insert(any(QlzgReportFieldDO.class))).thenAnswer(invocation -> {
            // 🔴 真跑 MyBatis-Plus 时主键由框架回填；mock 上不回填的话
            //    这里断言的返回值是 null，而 null 也会被当成「新建成功」——
            //    桩出来才能让「返回的是那一格的编号」成为一条真断言
            invocation.getArgument(0, QlzgReportFieldDO.class).setId(FIELD_ID);
            return 1;
        });

        Long id = service.saveFieldValue(textField(null, "坐落于××路 1 号"));

        assertEquals(FIELD_ID, id);
        verify(reportMapper).updateComposeStale(REPORT_ID, true);
    }

    @Test
    @DisplayName("改了值 → 纸上印的还是旧数，置 1")
    void changingAValueInvalidatesTheComposedWord() {
        givenComposedReport();
        givenFieldKeyIsLegal();
        givenExistingField("坐落于××路 1 号");

        service.saveFieldValue(textField(FIELD_ID, "坐落于××路 2 号"));

        verify(reportFieldMapper).updateById(any(QlzgReportFieldDO.class));
        verify(reportMapper).updateComposeStale(REPORT_ID, true);
    }

    @Test
    @DisplayName("插一条话术 → 它走的是 saveFieldValue，所以【不需要】自己再置一次，但一样要置 1")
    void insertingAPhraseInvalidatesTheComposedWordToo() {
        givenComposedReport();
        givenFieldKeyIsLegal();
        givenSectionInReport();
        when(phraseService.renderForReport(PHRASE_ID, REPORT_ID)).thenReturn(
                new QlzgPhraseService.Rendered("经实地查勘，该房产……", List.of()));

        QlzgReportPhraseInsertReqVO reqVO = new QlzgReportPhraseInsertReqVO();
        reqVO.setReportId(REPORT_ID);
        reqVO.setSectionId(SECTION_ID);
        reqVO.setPhraseId(PHRASE_ID);
        reqVO.setFieldKey(FIELD_KEY);
        service.insertPhrase(reqVO);

        verify(reportMapper).updateComposeStale(REPORT_ID, true);
        verify(phraseService).markUsed(PHRASE_ID);
    }

    // ==================== 不置 1 ====================

    @Test
    @DisplayName("只调顺序与占位符名 → 那份 Word 仍然作数，此前的确认也不作废（同一个 valueChanged 判据）")
    void reorderingWithoutTouchingTheValueLeavesTheWordValid() {
        givenComposedReport();
        givenFieldKeyIsLegal();
        QlzgReportFieldDO existing = givenExistingField("坐落于××路 1 号");
        existing.setIsConfirmed(true);
        existing.setConfirmedBy(CONFIRMER_ID);

        QlzgReportFieldSaveReqVO reqVO = textField(FIELD_ID, "坐落于××路 1 号");
        reqVO.setSort(9);
        reqVO.setPlaceholder("另一个占位符名");
        service.saveFieldValue(reqVO);

        verify(reportMapper, never()).updateComposeStale(anyLong(), anyBoolean());
        // 🔴 与上一条同一个判据的另一半：判据要是宽了，
        //    一次「调个段落顺序」就会把张三做过的确认一并作废，
        //    而评估师会开始怀疑这个工具在乱改他的东西
        QlzgReportFieldDO written = capturedWrittenRow();
        assertEquals(Integer.valueOf(9), written.getSort());
        assertEquals("另一个占位符名", written.getPlaceholder());
        assertTrue(Boolean.TRUE.equals(written.getIsConfirmed()),
                "值没动，确认就不该被打回未确认");
        assertEquals(CONFIRMER_ID, written.getConfirmedBy());
    }

    @Test
    @DisplayName("还没成过文的报告：一条针对 qlzg_report 的语句都不发 —— 不是「发了但置 0」")
    void aReportThatWasNeverComposedIssuesNoStatementAgainstIt() {
        QlzgReportDO report = givenComposedReport();
        report.setWordFileId(null);
        givenFieldKeyIsLegal();

        service.saveFieldValue(textField(null, "坐落于××路 1 号"));

        // 🔴 verifyNoInteractions 比 never() 严：连读一次都不许。
        //    定稿的闸门顺序里 REPORT_WORD_FILE_MISSING 排在 REPORT_COMPOSE_STALE 前面，
        //    所以这一列在没有 Word 的报告上永远不会被读到，
        //    而填第一版报告要写几十格值
        verifyNoInteractions(reportMapper);
        verify(reportFieldMapper).insert(any(QlzgReportFieldDO.class));
    }

    @Test
    @DisplayName("确认一个红标不改值 → 渲染出来的是同一个字，不置 1")
    void confirmingARedMarkLeavesTheWordValid() {
        givenComposedReport();
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setId(FIELD_ID);
        field.setReportId(REPORT_ID);
        field.setFieldKey(FIELD_KEY);
        field.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        field.setValueStr("坐落于××路 1 号");
        field.setSourceType(QlzgReportFieldSourceTypeEnum.PARAM.getType());
        field.setIsMarked(true);
        field.setIsConfirmed(false);
        when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(field);
        // 🔴 必须桩成 1：default 方法在 mock 上返回 0，而 0 的含义是「CAS 输了」
        when(reportFieldMapper.markConfirmed(eq(FIELD_ID), any(), any())).thenReturn(1);

        service.confirmField(FIELD_ID);

        verify(reportFieldMapper).markConfirmed(eq(FIELD_ID), any(), any());
        verifyNoInteractions(reportMapper);
    }

    // ==================== 装配 ====================

    /**
     * 一份<b>已经成过文</b>的草稿：{@code word_file_id} 非空是全部正面用例的前提
     *
     * <p>🔴 {@code template_version_id} 刻意留空，见类注释「STRICT_STUBS」那一段
     */
    private QlzgReportDO givenComposedReport() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo(REPORT_NO);
        report.setProjectId(PROJECT_ID);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setWordFileId(WORD_FILE_ID);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);
        return report;
    }

    /**
     * 让 {@code FIELD_KEY} 通过「字段键合法」这道校验
     *
     * <p>🔴 走品类 {@code param_schema} 那一半，不走模板版本<b>冻结</b>的那一半 ——
     * 后者要伪造一份能被 {@code QlzgSectionSchema.parse} 解析的快照，
     * 而那份快照与本文件要钉的事毫无关系
     */
    private void givenFieldKeyIsLegal() {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY_CODE);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(FIELD_KEY);
        item.setLabel("坐落");
        when(categoryService.getParamSchemaItems(eq(CATEGORY_CODE), isNull())).thenReturn(List.of(item));
    }

    /** 只有插话术那条用例需要：{@code insertPhrase} 要拿章节行去推 {@code content_mode} */
    private void givenSectionInReport() {
        QlzgReportSectionDO section = new QlzgReportSectionDO();
        section.setId(SECTION_ID);
        section.setReportId(REPORT_ID);
        // 🔴 MIXED 是终点：{@code advanceContentMode} 只往前推，
        //    已在 MIXED 就不发那条 UPDATE，于是本用例不必桩它
        section.setContentMode("MIXED");
        when(reportSectionMapper.selectById(SECTION_ID)).thenReturn(section);
    }

    private QlzgReportFieldDO givenExistingField(String valueStr) {
        QlzgReportFieldDO row = new QlzgReportFieldDO();
        row.setId(FIELD_ID);
        row.setReportId(REPORT_ID);
        row.setFieldKey(FIELD_KEY);
        row.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        row.setPlaceholder(FIELD_KEY);
        row.setSort(1);
        row.setValueStr(valueStr);
        row.setSourceType(QlzgReportFieldSourceTypeEnum.MANUAL.getType());
        row.setIsMarked(false);
        row.setIsConfirmed(false);
        when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(row);
        return row;
    }

    private static QlzgReportFieldSaveReqVO textField(Long id, String valueStr) {
        QlzgReportFieldSaveReqVO reqVO = new QlzgReportFieldSaveReqVO();
        reqVO.setId(id);
        reqVO.setReportId(REPORT_ID);
        // 🔴 章节留空：页眉与首页表格那几格不属于任何一节，
        //    而留空还顺带让 requireSectionInReport 直接返回，不必桩章节行
        reqVO.setFieldKey(FIELD_KEY);
        reqVO.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        reqVO.setValueStr(valueStr);
        reqVO.setSourceType(QlzgReportFieldSourceTypeEnum.MANUAL.getType());
        return reqVO;
    }

    private QlzgReportFieldDO capturedWrittenRow() {
        ArgumentCaptor<QlzgReportFieldDO> captor = ArgumentCaptor.forClass(QlzgReportFieldDO.class);
        verify(reportFieldMapper).updateById(captor.capture());
        return captor.getValue();
    }

}
