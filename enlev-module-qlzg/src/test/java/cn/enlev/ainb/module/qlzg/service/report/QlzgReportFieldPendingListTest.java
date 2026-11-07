package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldPendingRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code field/pending-list} —— 作业台「按模板补齐待填格」的那一份清单怎么派生出来
 *
 * <h3>🔴 这份清单钉住的是一次「全程 200、无异常」的静默失效</h3>
 * 它<b>不建行</b>：{@code qlzg_report_field.source_type} 是 {@code NOT NULL} 且<b>没有默认值</b>
 * （COMMENT 逐字写着「把字段行的诞生点钉在『值被确定下来的那一刻』」），
 * 所以「待填」只能是<b>读侧</b>派生。派生错了不会有异常，只会有一个错答案：
 * <ul>
 * <li>多出一格 → 评估师填下去，存值 200、界面上那一格从待填清单里消失，
 *     而 {@code QlzgReportRenderModel#indexByFieldKey} 一个键只渲<b>一行</b>
 *     （同键多行时取 {@code sort} 最小的那一行），<b>他填的字一个都不进 Word</b>；</li>
 * <li>少出一格 → 那一节在纸上恒为空，R20 / R25 / R27 判红，而他在作业台上找不着地方填。</li>
 * </ul>
 *
 * <h3>🔴 「这一格属于哪一节」只准有一份实现</h3>
 * {@link cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema#sectionCodesDeclaring}
 * 的 javadoc 逐字要求：写字段（{@code saveFieldValue} 在 {@code sectionId} 留空时反查）
 * 与本清单要的是<b>同一个答案</b>。所以外层遍历<b>键</b>、内层问它 ——
 * 而<b>不是</b>反过来遍历 {@code flatten()} 再读每个节点的 {@code fieldKeys()}。
 * 后者会得到同一批格子，但那是第二份实现；两份漂开的表现恰好是上面那一种。
 * {@code QlzgReportFieldSectionBindingTest} 钉的是那一份实现本身，本文件钉的是它的第二个消费者。
 *
 * <h3>🔴 方法子节的过滤是【三态】，两态会删掉一类合法形态的格子</h3>
 * {@code calc} 模块在 {@code REPORT_ONLY} / {@code REPORT_SIGN} 两个退化形态下<b>整个不装配</b>，
 * 所以注入的是 {@code ObjectProvider}。三态见 {@code QlzgReportFieldServiceImpl#usedMethodCodes}：
 * {@code null} = 不知道（不过滤，那个形态下方法子节只能手填）、
 * 空集 = 装配了但还没有结果确定行（全滤掉）、非空 = 按它过滤。
 * 用例 ④ 与 ⑤ 一起才钉得住这个区别：把它们合成一个「有就用、没有就不过滤」的两态实现，
 * 两条会同时变绿 —— 所以这里刻意让它们<b>断言相反的结果</b>。
 *
 * <p>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS：每个用例只桩它真会走到的调用。
 * 「没绑模板版本」那条<b>刻意不桩</b>章节与字段的两个 mapper，
 * 桩了它就证明不了「提前返回发生在查库之前」。
 *
 * <p>⚠️ {@code reportMapper} / {@code phraseService} / {@code provenanceService} /
 * {@code materialMapper} 刻意<b>不装</b>：{@code @InjectMocks} 对没有对应 {@code @Mock}
 * 的字段是静默留 {@code null} 的，而本方法一条路径都不碰它们
 *
 * @author 走进新时代
 */
@DisplayName("报告字段 - 作业台「按模板补齐待填格」的清单派生")
class QlzgReportFieldPendingListTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;
    private static final Long PROJECT_ID = 1536L;
    /** 🔴 方法子节按<b>标的</b>取结果确定行（与成文同口径），所以这个字段必须有值 */
    private static final Long SUBJECT_ID = 6144L;
    private static final String CATEGORY_CODE = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final Long TEMPLATE_VERSION_ID = 20480L;

    private static final Long SECTION_S01_ID = 7001L;
    private static final Long SECTION_S06_ID = 7006L;
    private static final Long SECTION_S07_ID = 7007L;
    private static final Long SECTION_S07_1_ID = 7011L;
    private static final Long SECTION_S07_2_ID = 7012L;

    /**
     * 🔴 S07 与 S07-1 <b>都</b>声明 {@code method_name} —— 不是为造用例编的形状：
     * 品类种子里五个方法子节各自声明同一批方法内字段，父节也把它们声明了一遍。
     * 于是一个键可以出<b>两格</b>，而这两格指向两个不同的 {@code section_id}
     */
    private static final String SECTION_SCHEMA_JSON = """
            {
              "schema_version":"FIXTURE-71",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":10,"required":true,
                 "field_keys":["client_name","report_users"]},
                {"code":"S06","title":"评估依据","level":1,"sort":60,"required":true,
                 "field_keys":["basis_law","basis_pricing"]},
                {"code":"S07","title":"评估方法","level":1,"sort":70,"required":true,
                 "field_keys":["method_name","determination_reason"],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":71,"required":true,
                    "method_code":"MARKET_COMPARISON",
                    "field_keys":["method_name","comparable_cases"]},
                   {"code":"S07-2","title":"收益法","level":2,"sort":72,"required":true,
                    "method_code":"INCOME_APPROACH",
                    "field_keys":["capitalization_rate"]}
                 ]}
              ]
            }
            """;

    /**
     * 空库 + calc 模块缺席时的全部 9 格
     *
     * <p>顺序 = {@code declaredFieldKeys()} 的并集顺序（外层）×
     * {@code sectionCodesDeclaring()} 的 {@code flatten()} 顺序（内层），
     * 也就是<b>文档顺序</b>：作业台按这个顺序跳格，排错了评估师会在纸上来回翻
     */
    private static final List<String> ALL_CELLS = List.of(
            "S01::client_name",
            "S01::report_users",
            "S06::basis_law",
            "S06::basis_pricing",
            "S07::method_name",
            "S07-1::method_name",
            "S07::determination_reason",
            "S07-1::comparable_cases",
            "S07-2::capitalization_rate");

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
    private ObjectProvider<QlzgCalcResultService> calcResultServiceProvider;
    /** 🔴 只被 provider 交出去，不参与 {@code @InjectMocks} 的按类型注入（服务里没有这个类型的字段） */
    @Mock
    private QlzgCalcResultService calcResultService;

    @InjectMocks
    private QlzgReportFieldServiceImpl service;

    // ==================== 装配 ====================

    private void givenDraftReport() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo("启凌估字〔2026〕第 0001 号");
        report.setProjectId(PROJECT_ID);
        report.setSubjectId(SUBJECT_ID);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setTemplateVersionId(TEMPLATE_VERSION_ID);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);
    }

    /** 🔴 事实源是<b>冻结</b>的 {@code section_schema_snapshot}，不是品类当前那一列 */
    private void givenFrozenSchema() {
        QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
        version.setId(TEMPLATE_VERSION_ID);
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = JsonUtils.parseObject(SECTION_SCHEMA_JSON, Map.class);
        version.setSectionSchemaSnapshot(snapshot);
        when(templateVersionMapper.selectByIdAcrossTenants(TEMPLATE_VERSION_ID)).thenReturn(version);
    }

    private static QlzgReportSectionDO sectionRow(Long id, String code, String title) {
        QlzgReportSectionDO section = new QlzgReportSectionDO();
        section.setId(id);
        section.setReportId(REPORT_ID);
        section.setSectionCode(code);
        section.setSectionTitle(title);
        return section;
    }

    /**
     * 五个章节实例行。🔴 标题刻意与冻结快照上的<b>不一样</b>：
     * 侧栏那一列印的是实例行的标题，清单上印快照标题的话，
     * 评估师会以为待填清单说的是另一节
     */
    private static List<QlzgReportSectionDO> allSections() {
        return new ArrayList<>(List.of(
                sectionRow(SECTION_S01_ID, "S01", "委托人及其他报告使用人（实例）"),
                sectionRow(SECTION_S06_ID, "S06", "评估依据（实例）"),
                sectionRow(SECTION_S07_ID, "S07", "评估方法（实例）"),
                sectionRow(SECTION_S07_1_ID, "S07-1", "市场比较法（实例）"),
                sectionRow(SECTION_S07_2_ID, "S07-2", "收益法（实例）")));
    }

    private void givenReportSections(String... absentCodes) {
        List<QlzgReportSectionDO> rows = allSections();
        for (String code : absentCodes) {
            rows.removeIf(row -> code.equals(row.getSectionCode()));
        }
        when(reportSectionMapper.selectListByReportId(REPORT_ID)).thenReturn(rows);
    }

    /** 库里已有的字段行。🔴 值刻意四态全空：有行没值是<b>合法</b>状态，清单也照样不再出这一格 */
    private void givenFieldRows(String... keys) {
        List<QlzgReportFieldDO> rows = new ArrayList<>(keys.length);
        long id = 9000L;
        for (String key : keys) {
            rows.add(fieldRow(id++, key, null));
        }
        when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(rows);
    }

    private static QlzgReportFieldDO fieldRow(Long id, String key, Long sectionId) {
        QlzgReportFieldDO row = new QlzgReportFieldDO();
        row.setId(id);
        row.setReportId(REPORT_ID);
        row.setSectionId(sectionId);
        row.setFieldKey(key);
        row.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        row.setSourceType(QlzgReportFieldSourceTypeEnum.MANUAL.getType());
        return row;
    }

    /**
     * 🔴 {@code scope} 传 {@code null}（不过滤）与 {@code allowedFieldKeys} 同一条理由：
     * 章节树声明的键三种 scope 都可能是，按 scope 收窄就会漏掉一类，
     * 而漏掉的表现是「这一格的中文名与 field_kind 都没有」——
     * 一个本该是 AMOUNT 的格子在界面上成了多行文本框
     */
    private void givenParamSchema(QlzgParamSchemaItem... items) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY_CODE);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
        when(categoryService.getParamSchemaItems(eq(CATEGORY_CODE), isNull()))
                .thenReturn(new ArrayList<>(List.of(items)));
    }

    private static QlzgParamSchemaItem param(String key, String label, String fieldKind,
                                             String unit, Boolean required) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(label);
        item.setFieldKind(fieldKind);
        item.setUnit(unit);
        item.setRequired(required);
        return item;
    }

    /**
     * 🔴 装配了 {@code calc} 模块，并给出这个标的的结果确定行。
     * 零个 participant 也是合法调用（= 有结果行、而参与清单是空的）
     */
    private void givenMethods(String... methodCodes) {
        when(calcResultServiceProvider.getIfAvailable()).thenReturn(calcResultService);
        QlzgCalcResultRespVO result = new QlzgCalcResultRespVO();
        List<QlzgCalcResultRespVO.Participant> participants = new ArrayList<>(methodCodes.length);
        for (String code : methodCodes) {
            QlzgCalcResultRespVO.Participant participant = new QlzgCalcResultRespVO.Participant();
            participant.setMethodCode(code);
            // ⚠️ status 刻意留空：成文也不按 status 过滤 participants，
            //    一次 STALE / FAILED 的测算仍然会被渲进方法子节的表格
            participants.add(participant);
        }
        result.setParticipants(participants);
        when(calcResultService.getLatestCalcResultRespVOBySubjectId(SUBJECT_ID)).thenReturn(result);
    }

    /** 空库 + calc 模块缺席（provider 未打桩即返回 null）+ 空的 {@code param_schema} */
    private void givenHappyFixtures() {
        givenHappyFixturesWithParams();
    }

    /**
     * 🔴 需要非空 {@code param_schema} 的用例走这一个，<b>不要</b>先 {@link #givenHappyFixtures()}
     * 再 {@link #givenParamSchema}：那是把同一个方法桩两遍，STRICT_STUBS 下
     * 「多余 stub」的判定就失去意义了
     */
    private void givenHappyFixturesWithParams(QlzgParamSchemaItem... items) {
        givenDraftReport();
        givenFrozenSchema();
        givenReportSections();
        givenFieldRows();
        givenParamSchema(items);
    }

    private static List<String> cellKeys(List<QlzgReportFieldPendingRespVO> list) {
        List<String> out = new ArrayList<>(list.size());
        for (QlzgReportFieldPendingRespVO vo : list) {
            out.add(vo.getSectionCode() + "::" + vo.getFieldKey());
        }
        return out;
    }

    private static QlzgReportFieldPendingRespVO cellOf(List<QlzgReportFieldPendingRespVO> list,
                                                      String sectionCode, String fieldKey) {
        for (QlzgReportFieldPendingRespVO vo : list) {
            if (sectionCode.equals(vo.getSectionCode()) && fieldKey.equals(vo.getFieldKey())) {
                return vo;
            }
        }
        throw new AssertionError("清单里没有 " + sectionCode + "::" + fieldKey
                + "，实际是 " + cellKeys(list));
    }

    // ==================== 清单形状 ====================

    @Test
    @DisplayName("🔴 空库 + calc 模块缺席 → 冻结树上声明的每一格都出，顺序是文档顺序")
    void everyDeclaredCellComesOutInDocumentOrder() {
        givenHappyFixtures();

        assertEquals(ALL_CELLS, cellKeys(service.getPendingFieldList(REPORT_ID)),
                "顺序错了评估台跳格就会在纸上来回翻");
    }

    @Test
    @DisplayName("🔴 一个键被两节声明 → 出【两格】，各带自己的 sectionId")
    void aKeyDeclaredTwiceYieldsTwoCellsWithDifferentSectionIds() {
        givenHappyFixtures();

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        // 挑排在前面的那一节是【更坏】的写法：saveFieldValue 在两节声明时会报
        // REPORT_FIELD_SECTION_AMBIGUOUS 让人指定章节，而清单只给一节的话，
        // 评估师在 S07 里填的字永远进不了 S07-1 那一节，复核看不见
        assertEquals(SECTION_S07_ID, cellOf(list, "S07", "method_name").getSectionId());
        assertEquals(SECTION_S07_1_ID, cellOf(list, "S07-1", "method_name").getSectionId());
    }

    @Test
    @DisplayName("🔴 已经有行的键【不再出格】—— 哪怕它绑在别的节、而且值是空的")
    void aKeyThatAlreadyHasARowIsNeverSuggestedAgain() {
        givenDraftReport();
        givenFrozenSchema();
        givenReportSections();
        // 🔴 绑在 S07-1、值四态全空。按「有没有值」判就会给 S07 再出一格，
        //    而填下去的那一行【静默不渲】：indexByFieldKey 一个键只取 sort 最小的那一行
        when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(new ArrayList<>(
                List.of(fieldRow(9001L, "method_name", SECTION_S07_1_ID))));
        givenParamSchema();

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        List<String> expected = new ArrayList<>(ALL_CELLS);
        expected.remove("S07::method_name");
        expected.remove("S07-1::method_name");
        assertEquals(expected, cellKeys(list), "两格都要消失：修它是去改已有那一行，不是再建一行");
    }

    @Test
    @DisplayName("🔴 冻结树里有这一节、而报告的章节实例里没有 → 那一格【不出】，也不抛")
    void aSectionMissingFromTheReportYieldsNoCellInsteadOfThrowing() {
        givenDraftReport();
        givenFrozenSchema();
        givenReportSections("S07-2");
        givenFieldRows();
        givenParamSchema();

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        // 与 deriveSection 的处置刻意不同：那边拦下来会丢掉评估师已填的字，
        // 这边只是建议清单 —— 出一格点下去必然撞 REPORT_SECTION_NOT_IN_REPORT
        List<String> expected = new ArrayList<>(ALL_CELLS);
        expected.remove("S07-2::capitalization_rate");
        assertEquals(expected, cellKeys(list));
    }

    @Test
    @DisplayName("🔴 没绑模板版本 → 空清单，【一次库都不查】")
    void aReportWithoutATemplateVersionYieldsAnEmptyListWithoutTouchingTheMappers() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        report.setSubjectId(SUBJECT_ID);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);

        assertTrue(service.getPendingFieldList(REPORT_ID).isEmpty());

        // 🔴 STRICT_STUBS 下【刻意不桩】这两个 mapper：桩了就证明不了提前返回发生在查库之前
        verify(reportSectionMapper, never()).selectListByReportId(any());
        verify(reportFieldMapper, never()).selectListByReportId(any());
    }

    // ==================== 方法子节的三态过滤 ====================

    @Test
    @DisplayName("🔴 calc 模块【没装配】(REPORT_ONLY / REPORT_SIGN) → 不过滤，方法子节一格不少")
    void anUnassembledCalcModuleFiltersNothing() {
        givenHappyFixtures();
        // 显式桩成 null，与「mock 未打桩的默认值」区分开：这一条钉的是实现认得这个状态
        when(calcResultServiceProvider.getIfAvailable()).thenReturn(null);

        assertEquals(ALL_CELLS, cellKeys(service.getPendingFieldList(REPORT_ID)),
                "那个形态下测算在客户自己系统里做，方法子节那几格只能手填，藏起来等于删掉一类合法形态");
    }

    @Test
    @DisplayName("🔴 装配了、而这个标的【还没有结果确定行】→ 方法子节全滤掉，父节自己的键照出")
    void anAssembledCalcModuleWithoutAResultRowFiltersEveryMethodSubsection() {
        givenHappyFixtures();
        when(calcResultServiceProvider.getIfAvailable()).thenReturn(calcResultService);
        when(calcResultService.getLatestCalcResultRespVOBySubjectId(SUBJECT_ID)).thenReturn(null);

        List<String> expected = List.of(
                "S01::client_name", "S01::report_users",
                "S06::basis_law", "S06::basis_pricing",
                "S07::method_name", "S07::determination_reason");
        assertEquals(expected, cellKeys(service.getPendingFieldList(REPORT_ID)),
                "还没定方法就在「成本法」那一节里填一个结果值，是把没算过的数写进法定报告（R36 判的正是这类格子）");
    }

    @Test
    @DisplayName("🔴 参与清单是【空的】→ 与「没有结果行」同样处置，不是同样原因")
    void anEmptyParticipantListFiltersEveryMethodSubsectionToo() {
        givenHappyFixtures();
        givenMethods();

        List<String> cells = cellKeys(service.getPendingFieldList(REPORT_ID));

        assertFalse(cells.contains("S07-1::method_name"), "市场比较法子节不该出");
        assertFalse(cells.contains("S07-2::capitalization_rate"), "收益法子节不该出");
        assertTrue(cells.contains("S07::method_name"), "父节 S07 自己不带 method_code，不该被滤掉");
    }

    @Test
    @DisplayName("🔴 只用了一个方法 → 只出那一节，另一个方法的子节一格不出")
    void onlyTheSubsectionsOfMethodsActuallyUsedComeOut() {
        givenHappyFixtures();
        givenMethods("MARKET_COMPARISON");

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        List<String> expected = new ArrayList<>(ALL_CELLS);
        expected.remove("S07-2::capitalization_rate");
        assertEquals(expected, cellKeys(list));
        assertEquals(SECTION_S07_1_ID, cellOf(list, "S07-1", "comparable_cases").getSectionId());
    }

    @Test
    @DisplayName("🔴 口径与【成文】一致：按标的取，不是按报告取 —— 作业台是出稿之前用的")
    void theMethodSetIsReadPerSubjectNotPerReport() {
        givenHappyFixtures();
        givenMethods("MARKET_COMPARISON", "INCOME_APPROACH");

        assertEquals(ALL_CELLS, cellKeys(service.getPendingFieldList(REPORT_ID)),
                "两个方法都在用，五个方法子节一格不滤");
        // 🔴 钉住取的是 subjectId：qlzg_calc_result.report_id 要到【出过稿】才由 bindReport 填上，
        //    按报告取会恒返回 null，于是草稿期一份方法子节都建议不出来
        verify(calcResultService).getLatestCalcResultRespVOBySubjectId(SUBJECT_ID);
    }

    // ==================== 给人看的那一半 ====================

    @Test
    @DisplayName("🔴 实例行的标题为准；实例行是空白 → 回落冻结快照上的标题")
    void theSectionTitleComesFromTheInstanceRowAndFallsBackToTheFrozenOne() {
        givenDraftReport();
        givenFrozenSchema();
        List<QlzgReportSectionDO> rows = allSections();
        rows.stream().filter(row -> "S06".equals(row.getSectionCode()))
                .forEach(row -> row.setSectionTitle("   "));
        when(reportSectionMapper.selectListByReportId(REPORT_ID)).thenReturn(rows);
        givenFieldRows();
        givenParamSchema();

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        assertEquals("委托人及其他报告使用人（实例）",
                cellOf(list, "S01", "client_name").getSectionTitle(), "侧栏印的是实例行标题，两处必须一致");
        assertEquals("评估依据", cellOf(list, "S06", "basis_law").getSectionTitle(),
                "空白标题会让评估师看见一格没有名字的待填项");
    }

    @Test
    @DisplayName("🔴 label / unit / field_kind 取自 param_schema；认不出来的 kind 回落 TEXT")
    void theHumanHalfComesFromTheParamSchema() {
        givenHappyFixturesWithParams(
                param("client_name", "委托人姓名", "TEXT", null, true),
                param("capitalization_rate", "资本化率", "RATE", "%", false),
                // 🔴 品类里写了个平台认不出来的种类：原样交出去的话前端存回来会撞
                //    REPORT_FIELD_KIND_INVALID，而报错指的是一个他在下拉里选不到的值
                param("comparable_cases", "可比实例", "MONEY", null, null));

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        QlzgReportFieldPendingRespVO clientName = cellOf(list, "S01", "client_name");
        assertEquals("委托人姓名", clientName.getLabel());
        assertEquals("TEXT", clientName.getFieldKind());
        assertNull(clientName.getUnit());
        assertTrue(clientName.getRequired(), "required 取自 mustBePresent()，不是 isRequired()");

        // 🔴 回落那一条刻意排在【必填】之前：三格都在同一个用例里断言，
        //    排错了的话前一条一红，后面几条就再也没机会跑（变异验证时真的被掩过两次）
        assertEquals("TEXT", cellOf(list, "S07-1", "comparable_cases").getFieldKind(),
                "认不出来的种类要回落 TEXT，不能原样交出去");

        QlzgReportFieldPendingRespVO rate = cellOf(list, "S07-2", "capitalization_rate");
        assertEquals("RATE", rate.getFieldKind());
        assertEquals("%", rate.getUnit());
    }

    @Test
    @DisplayName("🔴 required 取自 mustBePresent()，不是「品类里有没有这一项」")
    void requiredIsReadFromMustBePresentNotFromHavingASchemaItemAtAll() {
        givenHappyFixturesWithParams(
                param("client_name", "委托人姓名", "TEXT", null, true),
                param("capitalization_rate", "资本化率", "RATE", "%", false),
                param("comparable_cases", "可比实例", "TEXT", null, null));

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        assertTrue(cellOf(list, "S01", "client_name").getRequired());
        // 🔴 这两条是本用例的全部意义：把 required 写成「item != null」的话，
        //    品类里每一个键都会变成必填，前端标满星号 ——
        //    而 required 在方案里<b>不是</b>定稿闸的判据（闸 A 读的是 value_missing_count），
        //    标错的后果是评估师被一堆假必填淹没，真的那一格反而看不出来
        assertFalse(cellOf(list, "S07-2", "capitalization_rate").getRequired(),
                "param_schema 上明写着非必填");
        assertFalse(cellOf(list, "S07-1", "comparable_cases").getRequired(),
                "required 那一列压根没写（null）不等于必填");
    }

    @Test
    @DisplayName("🔴 只在 section_schema 里声明、param_schema 里没有的键 → label 回落机器键，required 为 false")
    void aSectionOnlyKeyFallsBackToTheMachineKey() {
        givenHappyFixturesWithParams(param("client_name", "委托人姓名", "TEXT", null, true));

        QlzgReportFieldPendingRespVO basisLaw =
                cellOf(service.getPendingFieldList(REPORT_ID), "S06", "basis_law");

        // 🔴 这是一处【如实的交付缺口】，不是待修的 BUG：param_schema 是平台唯一的中文标签事实源，
        //    而 basis_* / liquidity_* / assumption* 这十几个键只被 section_schema 声明。
        //    造一份硬编码的「键 → 中文名」是第二份事实源，品类一改就过期；
        //    所以这里如实回落机器键，靠 sectionTitle 补上给人看的那一半
        assertEquals("basis_law", basisLaw.getLabel());
        assertFalse(basisLaw.getRequired(), "没有 param_schema 就没有「必填」这个说法，不该替它发明一个");
        assertEquals("评估依据（实例）", basisLaw.getSectionTitle());
    }

    @Test
    @DisplayName("🔴 factBacked 只在 R25 / R28 那几节为真 —— 前端据此标「这一格复核要读」")
    void factBackedIsTrueOnlyForTheSectionsThatCarryStatutoryFacts() {
        givenHappyFixtures();

        List<QlzgReportFieldPendingRespVO> list = service.getPendingFieldList(REPORT_ID);

        // S06 是 QlzgSectionFactExtractor#factBackedKeys 返回非空的四个节之一，
        // R25 的 expr 是四个 sections.S06.*Present 的合取
        assertTrue(cellOf(list, "S06", "basis_law").getFactBacked());
        assertTrue(cellOf(list, "S06", "basis_pricing").getFactBacked());
        // S01 返回空清单，含义是「只要求至少一格有位置」，不是「这一节不存在」
        assertFalse(cellOf(list, "S01", "client_name").getFactBacked());
        assertFalse(cellOf(list, "S07-1", "comparable_cases").getFactBacked());
    }
}
