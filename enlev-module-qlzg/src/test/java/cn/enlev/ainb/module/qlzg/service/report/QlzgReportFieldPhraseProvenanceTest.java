package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code QlzgReportFieldServiceImpl#phraseProvenanceId} —— {@code PHRASE} 来源那一格的溯源
 *
 * <h3>🔴 本文件钉住的是一条<b>降级路径</b>，而不是一条正常路径</h3>
 * §11.8.1 要求 TEMPLATE 类的 {@code clause_ref} <b>必填</b>（「条款号不许由 AI 生成」），
 * 而 {@code QlzgProvenanceServiceImpl} 会为此抛 {@code PROVENANCE_CLAUSE_REF_REQUIRED}。
 * 于是这一支在写不出条款号时<b>先降级</b>：留空 + 一行 WARN，不写。
 * 少了这一步的后果不是「少一行溯源」，而是<b>插不进话术</b> ——
 * I4 交付的能力被 I6 打断，而机构自建话术的 {@code clause_ref} 那一列<b>合法地</b>可以为空
 * （脚本 19 只给 56 条<b>平台</b>话术灌了值）。
 *
 * <h3>🔴 降级的方向必须是「留空」而不是「编一个」</h3>
 * 弹层显示「本格没有溯源」是如实的；写一行没有条款号的 TEMPLATE
 * 会在<b>只增不改</b>的档案表里留下一句看起来完备的假话，
 * 而 R36「依据是否充分」读的正是这张表 —— 它会把假话判成「有依据」。
 * 所以本文件里两条降级用例的断言都是 {@code never().create(any())}，
 * <b>不是</b>「create 被调用了但某个字段是空的」。
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 「报告没绑模板版本」那一条<b>刻意不桩</b> {@code templateVersionMapper}：
 * 桩了它就证明不了「那一支压根没去查模板版本」，
 * 而 {@code phraseProvenanceId} 与 {@code frozenSectionSchema} 是<b>两处</b>各自查一次同一个
 * {@code templateVersionId}，其中一处不查正是那条用例要钉的事实。
 *
 * @author 走进新时代
 */
@DisplayName("报告字段 - PHRASE 来源的溯源（TEMPLATE 类）与它的降级")
class QlzgReportFieldPhraseProvenanceTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;
    private static final Long PROJECT_ID = 512L;
    private static final Long FIELD_ID = 9216L;
    private static final Long SECTION_ID = 5120L;
    private static final Long TEMPLATE_ID = 640L;
    private static final Long TEMPLATE_VERSION_ID = 20480L;
    private static final Integer VERSION_NO = 3;
    private static final Long PHRASE_ID = 8192L;
    private static final Long PROVENANCE_ID = 6001L;

    private static final String REPORT_NO = "启凌估字〔2026〕第 0001 号";
    private static final String CATEGORY_CODE = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    /** S06「评估依据」的章节码 —— 定位符里 {@code §} 后面那一段 */
    private static final String SECTION_CODE = "S06";
    /** 一节都不声明的键。品类 {@code param_schema} 里有它，于是它能存但绑不到任何一节 */
    private static final String KEY_NO_SECTION = "report_no";
    private static final String KEY_IN_SECTION = "basis_law";
    private static final String PHRASE_TEXT = "本次评估依据《资产评估法》与中评协〔2018〕35 号准则。";
    private static final String PHRASE_NAME = "评估依据-法定表述";
    private static final String PHRASE_CLAUSE_REF = "中评协〔2018〕35 号 第二十六条";
    private static final String SECTION_CLAUSE_REF = " 中评协〔2018〕35 号 第四章 ";

    /** 只有 S06 声明了 {@link #KEY_IN_SECTION}，而 {@link #KEY_NO_SECTION} 一棵树里都没有 */
    private static final String SECTION_SCHEMA_JSON = """
            {
              "schema_version":"FIXTURE-PHRASE-PROVENANCE",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S06","title":"评估依据","level":1,"sort":60,"required":true,
                 "clause_ref":"__SECTION_CLAUSE_REF__",
                 "field_keys":["basis_law","basis_standard"]}
              ]
            }
            """;

    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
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
    @Mock
    private QlzgProvenanceService provenanceService;

    @InjectMocks
    private QlzgReportFieldServiceImpl service;

    // ==================== 装配 ====================

    /**
     * 一份还没成过文的草稿
     *
     * <p>🔴 {@code word_file_id} 刻意留空：{@code markComposeStale} 只在它非空时才写库，
     * 留着它就得多桩一个 {@code reportMapper}，而那会让「多余 stub」的判定失去意义
     */
    private void givenDraftReport(Long templateVersionId) {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo(REPORT_NO);
        report.setProjectId(PROJECT_ID);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setTemplateVersionId(templateVersionId);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);
    }

    /**
     * 冻结快照 + 模板版本行
     *
     * <p>🔴 同一个 {@code selectByIdAcrossTenants} 桩同时喂两个消费者：
     * {@code frozenSectionSchema}（键合不合法、反查属于哪一节）与
     * {@code phraseProvenanceId}（定位符里的 {@code template_id#v{version_no}}）。
     * {@code withSectionClauseRef} 决定章节行上有没有条款号 ——
     * 那正是「话术没填条款号时回落到章节」这条路径的开关
     */
    private void givenTemplateVersion(boolean withSectionClauseRef) {
        QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
        version.setId(TEMPLATE_VERSION_ID);
        version.setTemplateId(TEMPLATE_ID);
        version.setVersionNo(VERSION_NO);
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = JsonUtils.parseObject(
                withSectionClauseRef
                        ? SECTION_SCHEMA_JSON.replace("__SECTION_CLAUSE_REF__", SECTION_CLAUSE_REF)
                        : SECTION_SCHEMA_JSON.replace("\"clause_ref\":\"__SECTION_CLAUSE_REF__\",\n", ""),
                Map.class);
        version.setSectionSchemaSnapshot(snapshot);
        when(templateVersionMapper.selectByIdAcrossTenants(TEMPLATE_VERSION_ID)).thenReturn(version);
    }

    /** 品类 {@code param_schema}：让 {@link #KEY_NO_SECTION} 这种一节都不声明的键也合法 */
    private void givenParamSchema(String... keys) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY_CODE);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
        List<QlzgParamSchemaItem> items = new ArrayList<>(keys.length);
        for (String key : keys) {
            QlzgParamSchemaItem item = new QlzgParamSchemaItem();
            item.setKey(key);
            item.setLabel(key);
            items.add(item);
        }
        when(categoryService.getParamSchemaItems(eq(CATEGORY_CODE), isNull())).thenReturn(items);
    }

    /**
     * S06 的实例行
     *
     * @param clauseRef 章节自己的条款号。🔴 传 {@code null} 就是「模板 {@code section_schema}
     *                  里那一节没写 {@code clause_ref}」，此时话术那边也没有的话就该降级
     */
    private void givenSection(String clauseRef) {
        QlzgReportSectionDO section = new QlzgReportSectionDO();
        section.setId(SECTION_ID);
        section.setReportId(REPORT_ID);
        section.setSectionCode(SECTION_CODE);
        section.setClauseRef(clauseRef);
        when(reportSectionMapper.selectById(SECTION_ID)).thenReturn(section);
    }

    /** @param clauseRef 话术自己的条款号。机构自建的话术这一列<b>合法地</b>可以为空 */
    private void givenPhrase(String clauseRef) {
        QlzgPhraseDO phrase = new QlzgPhraseDO();
        phrase.setId(PHRASE_ID);
        phrase.setPhraseName(PHRASE_NAME);
        phrase.setClauseRef(clauseRef);
        when(phraseService.getPhrase(PHRASE_ID)).thenReturn(phrase);
    }

    /** {@code insert} 桩成「回填自增主键」：溯源行的 {@code field_id} 要指向它 */
    private void givenInsertAssignsId() {
        when(reportFieldMapper.insert(any(QlzgReportFieldDO.class))).thenAnswer(invocation -> {
            QlzgReportFieldDO inserted = invocation.getArgument(0);
            inserted.setId(FIELD_ID);
            return 1;
        });
    }

    private static QlzgReportFieldSaveReqVO phraseField(String fieldKey, Long sectionId,
                                                        Long sourceRefId) {
        QlzgReportFieldSaveReqVO reqVO = new QlzgReportFieldSaveReqVO();
        reqVO.setReportId(REPORT_ID);
        reqVO.setSectionId(sectionId);
        reqVO.setFieldKey(fieldKey);
        // 🔴 话术产出的是一整段散文，所以 insertPhrase 一律写 TEXT；
        //    这里照抄那个口径，顺便避开闸 A（它只拦 source_type=AI 的数值泄漏）
        reqVO.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        reqVO.setValueStr(PHRASE_TEXT);
        reqVO.setSourceType(QlzgReportFieldSourceTypeEnum.PHRASE.getType());
        reqVO.setSourceRefId(sourceRefId);
        return reqVO;
    }

    private QlzgProvenanceService.CreateCommand captureCreate() {
        ArgumentCaptor<QlzgProvenanceService.CreateCommand> captor =
                ArgumentCaptor.forClass(QlzgProvenanceService.CreateCommand.class);
        verify(provenanceService).create(captor.capture());
        return captor.getValue();
    }

    // ==================== 正常路径 ====================

    @Test
    @DisplayName("写一行 TEMPLATE：条款号进 formula_text，定位符是 template_id#v{版本}§{章节码}")
    void writesATemplateRowCarryingTheClauseRefAndTheLocator() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(true);
        givenParamSchema();
        givenSection(SECTION_CLAUSE_REF);
        givenPhrase(PHRASE_CLAUSE_REF);
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        Long fieldId = service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        assertEquals(FIELD_ID, fieldId);
        QlzgProvenanceService.CreateCommand command = captureCreate();
        assertEquals(REPORT_ID, command.getReportId());
        assertEquals(FIELD_ID, command.getFieldId(), "溯源行的 field_id 要指向刚建出来的字段行");
        assertEquals(QlzgProvenanceSourceTypeEnum.TEMPLATE, command.getSourceType());
        assertEquals(TEMPLATE_VERSION_ID, command.getSourceId());
        // 🔴 §11.8.1 定的格式，「必须能定位到具体哪一版模板的哪一节」
        assertEquals(TEMPLATE_ID + "#v" + VERSION_NO + "§" + SECTION_CODE, command.getLocator());
        // 🔴 formula_text 在 TEMPLATE 这一类下装的是【准则条款号】，不是算式
        assertEquals(PHRASE_CLAUSE_REF, command.getFormulaText());
        assertEquals(PHRASE_TEXT, command.getSnapshotText(),
                "快照存的是话术渲出来的正文本身 —— §11.8.2「指针会失效，快照不会」");
        assertTrue(command.getSnapshotAt() != null, "snapshot_at 是必填列");
    }

    @Test
    @DisplayName("🔴 话术的身份写在 attribution，不写进 locator——locator 答的是「哪一版模板的哪一节」")
    void carriesThePhraseIdentityInTheAttributionNotInTheLocator() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(true);
        givenParamSchema();
        givenSection(SECTION_CLAUSE_REF);
        givenPhrase(PHRASE_CLAUSE_REF);
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        QlzgProvenanceService.CreateCommand command = captureCreate();
        assertEquals("机构话术库：话术 #" + PHRASE_ID + "《" + PHRASE_NAME + "》",
                command.getAttribution());
        // 🔴 改一段措辞要去话术库改、不在模板里，所以两个定位符必须分开装；
        //    混进 locator 之后按 § 切分定位符的档案导出会切出四段而不是三段
        assertFalse(command.getLocator().contains(PHRASE_NAME),
                "话术名混进了 locator：" + command.getLocator());
    }

    @Test
    @DisplayName("🔴 话术只查一次——clause_ref 与署名读的是同一个对象，查两次就是两处口径")
    void looksThePhraseUpExactlyOnce() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(true);
        givenParamSchema();
        givenSection(SECTION_CLAUSE_REF);
        givenPhrase(PHRASE_CLAUSE_REF);
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        verify(phraseService, times(1)).getPhrase(PHRASE_ID);
    }

    // ==================== 条款号的回落 ====================

    @Test
    @DisplayName("话术自己没填条款号时回落到章节的——机构自建话术那一列合法地可以为空")
    void fallsBackToTheSectionsClauseRefWhenThePhraseHasNone() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(true);
        givenParamSchema();
        givenSection(SECTION_CLAUSE_REF);
        givenPhrase("   ");
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        QlzgProvenanceService.CreateCommand command = captureCreate();
        // 🔴 trim 过：章节的 clause_ref 是模板 section_schema 带下来的，两端常有空格，
        //    不 trim 的话同一条准则在档案里会有两种写法，按条款号聚合就分成了两组
        assertEquals(SECTION_CLAUSE_REF.trim(), command.getFormulaText());
    }

    @Test
    @DisplayName("没给 source_ref_id 时压根不去查话术，条款号只可能来自章节")
    void skipsThePhraseLookupWhenThereIsNoSourceRef() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(true);
        givenParamSchema();
        givenSection(SECTION_CLAUSE_REF);
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, null));

        verify(phraseService, never()).getPhrase(any());
        QlzgProvenanceService.CreateCommand command = captureCreate();
        assertEquals(SECTION_CLAUSE_REF.trim(), command.getFormulaText());
        assertNull(command.getAttribution(), "查不到话术就没有署名可写，而不是编一句");
    }

    @Test
    @DisplayName("字段不属于任何一节时，locator 写「（无章节）」而不是省掉 § 后面那一段")
    void writesAnExplicitNoSectionMarkerInsteadOfDroppingTheTail() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(true);
        // 🔴 报告编号这一格在 Word 的首页表格里，一节都不声明它，
        //    所以它的 section 是 null —— 而它仍然必须有溯源
        givenParamSchema(KEY_NO_SECTION);
        givenPhrase(PHRASE_CLAUSE_REF);
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        service.saveFieldValue(phraseField(KEY_NO_SECTION, null, PHRASE_ID));

        QlzgProvenanceService.CreateCommand command = captureCreate();
        assertEquals(TEMPLATE_ID + "#v" + VERSION_NO + "§（无章节）", command.getLocator());
        // 章节没了，条款号就只剩话术自己那一份
        assertEquals(PHRASE_CLAUSE_REF, command.getFormulaText());
    }

    // ==================== 降级 ====================

    @Test
    @DisplayName("🔴 话术与章节都答不出条款号 → 一行都不写，provenance_id 留空")
    void writesNothingWhenNeitherThePhraseNorTheSectionCanAnswerTheClauseRef() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(false);
        givenParamSchema();
        givenSection(null);
        givenPhrase(null);
        givenInsertAssignsId();

        service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        // 🔴 断言的是【一行都不写】，不是「写了但 formula_text 是空的」：
        //    QlzgProvenanceServiceImpl 对 TEMPLATE 类的空 clause_ref 会抛
        //    PROVENANCE_CLAUSE_REF_REQUIRED，于是「写一行空的」的真实后果是
        //    整个 saveFieldValue 失败 —— 插不进话术，I4 交付的能力被 I6 打断
        verify(provenanceService, never()).create(any());
        verify(reportFieldMapper, never()).updateById(any(QlzgReportFieldDO.class));
    }

    @Test
    @DisplayName("🔴 报告还没绑模板版本 → 一行都不写，且压根不去查模板版本")
    void writesNothingWhenTheReportHasNoTemplateVersion() {
        givenDraftReport(null);
        // 🔴 刻意不桩 templateVersionMapper：桩了就证明不了「那一支没去查」。
        //    templateVersionId 为空时 frozenSectionSchema 返回 null，
        //    合法键集合只剩品类的 param_schema，所以这里必须把键喂进去
        givenParamSchema(KEY_NO_SECTION);
        givenPhrase(PHRASE_CLAUSE_REF);
        givenInsertAssignsId();

        service.saveFieldValue(phraseField(KEY_NO_SECTION, null, PHRASE_ID));

        verify(templateVersionMapper, never()).selectByIdAcrossTenants(any());
        verify(provenanceService, never()).create(any());
    }

    @Test
    @DisplayName("🔴 降级不许把字段行也拦下来——话术正文照样存进库")
    void theDegradationDoesNotRejectTheFieldItself() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(false);
        givenParamSchema();
        givenSection(null);
        givenPhrase(null);
        givenInsertAssignsId();

        Long fieldId = service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        // 🔴 这一条是上面两条降级用例的对照组：降级降的是【溯源】，不是【值】。
        //    把两者一起拒掉的话，评估师看到的是一条与话术无关的报错，
        //    而他真正要做的是去话术库补一个条款号 —— 报错没有告诉他这件事
        assertEquals(FIELD_ID, fieldId);
        ArgumentCaptor<QlzgReportFieldDO> captor = ArgumentCaptor.forClass(QlzgReportFieldDO.class);
        verify(reportFieldMapper).insert(captor.capture());
        QlzgReportFieldDO row = captor.getValue();
        assertEquals(PHRASE_TEXT, row.getValueStr(), "话术正文必须落库");
        assertNull(row.getProvenanceId(), "留空是如实的：弹层会显示「本格没有溯源」");
        assertEquals(SECTION_ID, row.getSectionId());
    }

    /**
     * 🔴 这条自检证明上面那三条降级用例<b>不是</b>因为「压根没走到那一支」而全绿的
     *
     * <p>{@code never()} 是一种很容易空转的断言：请求在更早的一道校验上被拦下、
     * 或者 {@code sourceType} 认不出来而落进了 {@code default} 那一支，
     * {@code create} 同样一次都不会被调用，而三条用例会一起 PASS。
     * 这里用<b>同一套夹具</b>只把话术的条款号补上，断言 {@code create} 就被调用了 ——
     * 于是「不写」这件事只能是条款号缺失造成的
     */
    @Test
    @DisplayName("自检：同一套夹具下补上条款号，create 就被调用了")
    void theDegradationCasesAreNotPassingBecauseTheyNeverReachTheBranch() {
        givenDraftReport(TEMPLATE_VERSION_ID);
        givenTemplateVersion(false);
        givenParamSchema();
        givenSection(null);
        // 🔴 与 writesNothingWhenNeitherThePhraseNorTheSectionCanAnswerTheClauseRef
        //    唯一的差别就是这一行：章节的条款号从 null 变成了有值
        givenPhrase(PHRASE_CLAUSE_REF);
        givenInsertAssignsId();
        when(provenanceService.create(any())).thenReturn(PROVENANCE_ID);

        service.saveFieldValue(phraseField(KEY_IN_SECTION, SECTION_ID, PHRASE_ID));

        QlzgProvenanceService.CreateCommand command = captureCreate();
        assertEquals(PHRASE_CLAUSE_REF, command.getFormulaText());
        // 章节行仍然存在、只是没有条款号，所以 locator 里的章节码照写
        assertEquals(TEMPLATE_ID + "#v" + VERSION_NO + "§" + SECTION_CODE, command.getLocator());
    }

}
