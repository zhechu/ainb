package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.template.QlzgTemplateVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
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
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_SECTION_AMBIGUOUS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code field/save} 的 {@code section_id} —— 请求体留空时由服务端按<b>冻结</b>快照反查
 *
 * <h3>🔴 本文件钉住的是一次「全程 200、无异常、无日志」的静默失效</h3>
 * <b>值渲进 Word</b> 与 <b>复核看见这一格</b> 读的是两份索引，而它们对
 * {@code section_id} 为空的行处置<b>相反</b>：
 * {@code QlzgReportRenderModel#indexByFieldKey} 是扁平的「一个键一行」、<b>不过滤</b>孤儿；
 * {@code QlzgRuleFactLoader#renderedByEnvCode} 按 {@code section_id} 分组、查不到节就跳过。
 * 于是反查这一步少掉的后果是：Word 上印着这一段字，
 * 复核清单上那一节恒为 0 字，R20 / R21 / R25 / R27 / R28 / R29 一起判红。
 * 实测（报告 13，估价结果报告）：23 节全在、28 行字段<b>全部</b>是孤儿，
 * {@code block_count = 10}、闸 C 是 {@code ENFORCE}，那一份永远定不了稿 ——
 * 而存那 28 次值，每一次都返回 200。
 *
 * <h3>🔴 三种处置各有一个用例，少一种就漏一种坏法</h3>
 * <ol>
 * <li><b>恰好一节声明</b> → 绑上。这一支是修复的主体；</li>
 * <li><b>不止一节声明</b> → 报 {@code REPORT_FIELD_SECTION_AMBIGUOUS}，<b>一行都不写</b>。
 *     🔴 挑排在前面的那一节是<b>更坏</b>的写法：它把「存值成功」和「复核看不见」
 *     这两件事同时做到了，而报错至少让调用方当场知道要指定章节；</li>
 * <li><b>没有节声明</b> → 留 {@code NULL}。这<b>是</b>合法状态，
 *     页眉那几格与 {@code S99} 兜底那几格本来就不属于任何一节，
 *     把它们硬塞进某一节会让复核判一段纸上不在那一节里的文字。</li>
 * </ol>
 *
 * <h3>🔴 改值那一支：省略 {@code sectionId} 的意思是「不改这一列」，不是「解绑」</h3>
 * 与同一个方法里 {@code sort} 那一句（{@code if (reqVO.getSort() != null)}）同一个约定。
 * 于是已绑着的行<b>不会</b>被反查搬走 —— 搬走的话，一次改值会连带把这一格
 * 从复核清单的一节挪到另一节，而评估师只改了一个字。
 * 反过来，<b>本来就是孤儿</b>的那一行会在改值时被补上绑定，那正是存量的修复路径。
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 每个用例只桩它真会走到的调用。特别是「两节都声明」那条<b>刻意不桩</b>
 * {@code selectByReportIdAndSectionCode}：桩了它就证明不了「抛错发生在查库之前」，
 * 而 {@code verify(…, never())} 加上「没有多余的 stub」这两件事一起才是证据。
 *
 * <p>⚠️ {@code materialMapper} 刻意<b>不装</b>：{@code @InjectMocks} 对没有对应
 * {@code @Mock} 的字段是静默留 {@code null} 的，而 {@code saveFieldValue} 一条路径都不碰它
 * （碰它的是 {@code attachMaterialProvenance}，由 {@code QlzgReportFieldServiceImplTest} 钉住）
 *
 * @author 走进新时代
 */
@DisplayName("报告字段 - sectionId 留空时按冻结章节树反查")
class QlzgReportFieldSectionBindingTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;
    private static final String REPORT_NO = "启凌估字〔2026〕第 0001 号";
    private static final Long PROJECT_ID = 1536L;
    private static final String CATEGORY_CODE = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final Long TEMPLATE_VERSION_ID = 20480L;

    /** S06「评估依据」的实例行。反查命中它 */
    private static final Long SECTION_S06_ID = 5120L;
    /** S01 的实例行。只有「显式指定章节」那一条用例用它 */
    private static final Long SECTION_S01_ID = 7168L;
    private static final Long FIELD_ID = 9216L;

    /** 只有一节声明的键（S06） */
    private static final String KEY_ONE_SECTION = "basis_law";
    /** 两节都声明的键（S07-1 与 S07-2 各自声明了一遍 method_name） */
    private static final String KEY_TWO_SECTIONS = "method_name";
    /** 没有任何一节声明的键。品类 {@code param_schema} 里有它，章节树里没有 */
    private static final String KEY_NO_SECTION = "built_year";

    /**
     * 🔴 S07-1 与 S07-2 <b>都</b>声明 {@code method_name} —— 这不是为了造用例编出来的形状，
     * 品类种子里五个方法子节就是各自声明同一批方法内字段的。
     * 而 {@code built_year} 一棵树里都没有：它由 {@code QlzgPlatformTemplateFactory}
     * 收进 {@code S99}「其他必要信息」，而 S99 刻意<b>不在</b> {@code section_schema} 里
     * （报告编号、评估基准日、机构名那几格同理，它们在 Word 的首页表格里）
     */
    private static final String SECTION_SCHEMA_JSON = """
            {
              "schema_version":"FIXTURE-114",
              "clause_standard":"测试准则",
              "nodes":[
                {"code":"S01","title":"委托人及其他报告使用人","level":1,"sort":10,"required":true,
                 "field_keys":["client_name","report_users"]},
                {"code":"S06","title":"评估依据","level":1,"sort":60,"required":true,
                 "field_keys":["basis_law","basis_standard"]},
                {"code":"S07","title":"评估方法","level":1,"sort":70,"required":true,
                 "field_keys":["method_codes"],
                 "children":[
                   {"code":"S07-1","title":"市场比较法","level":2,"sort":71,"required":true,
                    "field_keys":["method_name","comparable_cases"]},
                   {"code":"S07-2","title":"收益法","level":2,"sort":72,"required":true,
                    "field_keys":["method_name","capitalization_rate"]}
                 ]}
              ]
            }
            """;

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
     * 🔴 刻意<b>不打桩</b>：{@code create} 未打桩时返回 {@code null}，
     * 落到 {@code provenance_id} 那一列上就是一个空值 —— 本文件验的是 {@code section_id}，
     * 与溯源编号无关，那一段由 {@code QlzgReportFieldServiceImplTest} 钉住
     */
    @Mock
    private QlzgProvenanceService provenanceService;

    @InjectMocks
    private QlzgReportFieldServiceImpl service;

    // ==================== 装配 ====================

    /**
     * 一份还没成过文的草稿
     *
     * <p>🔴 {@code word_file_id} 刻意留空：本文件与 {@code compose_stale} 无关，
     * 留着它就得多桩一个 {@code reportMapper}，而那会让每一条用例的
     * 「多余 stub」判定失去意义
     */
    private void givenDraftReport() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo(REPORT_NO);
        report.setProjectId(PROJECT_ID);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setTemplateVersionId(TEMPLATE_VERSION_ID);
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);
    }

    /** 🔴 冻结快照。反查与「键合不合法」两道校验读的都是这一份 */
    private void givenFrozenSchema() {
        QlzgTemplateVersionDO version = new QlzgTemplateVersionDO();
        version.setId(TEMPLATE_VERSION_ID);
        @SuppressWarnings("unchecked")
        Map<String, Object> snapshot = JsonUtils.parseObject(SECTION_SCHEMA_JSON, Map.class);
        version.setSectionSchemaSnapshot(snapshot);
        when(templateVersionMapper.selectByIdAcrossTenants(TEMPLATE_VERSION_ID)).thenReturn(version);
    }

    /**
     * 🔴 品类 {@code param_schema} 桩成<b>指定的那几个键</b>，默认<b>空</b>：
     * 空的时候「一个键合法」就<b>等价于</b>「冻结的章节树里声明过它」，
     * 否则一条用例过了也说不清是哪一半放行的。
     *
     * <p>🔴 唯一需要非空的是「没有一节声明」那一支，而它的形状与
     * {@code built_year} / {@code city_code} / {@code district_code} / {@code usage}
     * 这四个 S99 兜底键逐字相同：<b>品类里有、章节树里没有</b> ——
     * 于是 {@code QlzgPlatformTemplateFactory} 把它们收进 {@code S99}，
     * 而 S99 刻意<b>不在</b> {@code section_schema} 里。
     * 「品类里也没有」的键走不到本文件要钉的那一步：
     * 它先被 {@code REPORT_FIELD_KEY_UNKNOWN} 拦下，压根存不进库
     */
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

    private void givenSectionRow(Long sectionId, String sectionCode) {
        QlzgReportSectionDO section = new QlzgReportSectionDO();
        section.setId(sectionId);
        section.setReportId(REPORT_ID);
        section.setSectionCode(sectionCode);
        when(reportSectionMapper.selectByReportIdAndSectionCode(REPORT_ID, sectionCode))
                .thenReturn(section);
    }

    /** 一条新建请求，{@code sectionId} 留空 —— 正是出过事的那一种 */
    private static QlzgReportFieldSaveReqVO newField(String fieldKey) {
        QlzgReportFieldSaveReqVO reqVO = new QlzgReportFieldSaveReqVO();
        reqVO.setReportId(REPORT_ID);
        reqVO.setFieldKey(fieldKey);
        reqVO.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        reqVO.setValueStr("一段正文");
        reqVO.setSourceType(QlzgReportFieldSourceTypeEnum.MANUAL.getType());
        return reqVO;
    }

    private QlzgReportFieldDO givenExistingField(String fieldKey, Long sectionId) {
        QlzgReportFieldDO row = new QlzgReportFieldDO();
        row.setId(FIELD_ID);
        row.setReportId(REPORT_ID);
        row.setSectionId(sectionId);
        row.setFieldKey(fieldKey);
        row.setFieldKind(QlzgReportFieldKindEnum.TEXT.getKind());
        row.setPlaceholder(fieldKey);
        row.setSort(1);
        row.setValueStr("旧的正文");
        row.setSourceType(QlzgReportFieldSourceTypeEnum.MANUAL.getType());
        row.setIsMarked(false);
        row.setIsConfirmed(false);
        when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(row);
        return row;
    }

    private void givenHappyFixtures(String... paramSchemaKeys) {
        givenDraftReport();
        givenFrozenSchema();
        givenParamSchema(paramSchemaKeys);
    }

    private QlzgReportFieldDO capturedInsertedRow() {
        ArgumentCaptor<QlzgReportFieldDO> captor = ArgumentCaptor.forClass(QlzgReportFieldDO.class);
        verify(reportFieldMapper).insert(captor.capture());
        return captor.getValue();
    }

    private QlzgReportFieldDO capturedUpdatedRow() {
        ArgumentCaptor<QlzgReportFieldDO> captor = ArgumentCaptor.forClass(QlzgReportFieldDO.class);
        verify(reportFieldMapper).updateById(captor.capture());
        return captor.getValue();
    }

    // ==================== 新建 ====================

    @Nested
    @DisplayName("新建一格")
    class Inserting {

        @Test
        @DisplayName("🔴 恰好一节声明它 → 绑上那一节，不再是一行孤儿")
        void aKeyDeclaredByExactlyOneSectionIsBoundToIt() {
            givenHappyFixtures();
            givenSectionRow(SECTION_S06_ID, "S06");

            service.saveFieldValue(newField(KEY_ONE_SECTION));

            assertEquals(SECTION_S06_ID, capturedInsertedRow().getSectionId(),
                    "落库那一行的 section_id 必须是反查出来的那一节");
        }

        @Test
        @DisplayName("🔴 两节都声明它 → 报错、【一行都不写】，文案里带上两个章节码")
        void aKeyDeclaredByTwoSectionsIsRefusedRatherThanGuessed() {
            givenHappyFixtures();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.saveFieldValue(newField(KEY_TWO_SECTIONS)));

            assertEquals(REPORT_FIELD_SECTION_AMBIGUOUS.getCode(), ex.getCode());
            // 🔴 顺序（文档顺序）也要钉：报错文案是给人看的，
            //    「S07-2、S07-1」会让人以为清单是按编号排的
            assertTrue(ex.getMessage().contains("S07-1、S07-2"),
                    "命中说明要带上声明它的章节码，实际是：" + ex.getMessage());
            verify(reportFieldMapper, never()).insert(any(QlzgReportFieldDO.class));
            // 🔴 抛在查库之前：本节实例行都没去读，所以这一条用例【刻意不桩】
            //    selectByReportIdAndSectionCode —— STRICT_STUBS 下桩了会直接报「多余的 stub」
            verify(reportSectionMapper, never())
                    .selectByReportIdAndSectionCode(any(), anyString());
        }

        @Test
        @DisplayName("🔴 没有任何一节声明它（S99 兜底那一格）→ 留 NULL，照常写入")
        void aKeyDeclaredByNoSectionStaysAnOrphanOnPurpose() {
            givenHappyFixtures(KEY_NO_SECTION);

            service.saveFieldValue(newField(KEY_NO_SECTION));

            assertNull(capturedInsertedRow().getSectionId(),
                    "S99 那几格本来就不属于章节树里的任何一节，硬塞进一节会让复核判一段不在那里的文字");
            verify(reportSectionMapper, never())
                    .selectByReportIdAndSectionCode(any(), anyString());
        }

        @Test
        @DisplayName("🔴 显式传了章节 → 用显式那一节，【不反查】")
        void anExplicitSectionWinsAndSkipsTheLookupEntirely() {
            givenHappyFixtures();
            QlzgReportSectionDO explicit = new QlzgReportSectionDO();
            explicit.setId(SECTION_S01_ID);
            explicit.setReportId(REPORT_ID);
            explicit.setSectionCode("S01");
            when(reportSectionMapper.selectById(SECTION_S01_ID)).thenReturn(explicit);

            QlzgReportFieldSaveReqVO reqVO = newField(KEY_ONE_SECTION);
            reqVO.setSectionId(SECTION_S01_ID);
            service.saveFieldValue(reqVO);

            // 🔴 反查是【兜底】不是【纠正】：调用方明说了这一格在 S01，
            //    服务端按快照把它改判成 S06 的话，作业台上「按节分页」的界面
            //    会与库里对不上 —— 用户刚在 S01 里存了一格，刷新之后它跑到了 S06
            assertEquals(SECTION_S01_ID, capturedInsertedRow().getSectionId());
            verify(reportSectionMapper, never())
                    .selectByReportIdAndSectionCode(any(), anyString());
        }

        @Test
        @DisplayName("🔴 冻结的树里有这一节、而报告的章节实例里没有 → 存成孤儿 + 一条 WARN，不拦")
        void aSectionMissingFromTheReportDoesNotThrowTheValueAway() {
            givenHappyFixtures();
            // 刻意不桩 selectByReportIdAndSectionCode：未打桩即返回 null，
            // 那正是「章节树缺了一行」这个既有损坏的形状

            service.saveFieldValue(newField(KEY_ONE_SECTION));

            // 🔴 拦下来的后果是评估师填的值整格丢掉，而他在这个弹层里修不了章节树。
            //    两棵树同源（QlzgReportServiceImpl 就是按同一份快照实例化的），
            //    走到这里说明章节树本身缺行，与「存一格值」无关
            assertNull(capturedInsertedRow().getSectionId());
        }
    }

    // ==================== 改值 ====================

    @Nested
    @DisplayName("改一格已有的值")
    class Updating {

        @Test
        @DisplayName("🔴 省略 sectionId 而库里已经绑着 → 保留原绑定，【不反查、不搬家】")
        void omittingTheSectionOnAnAlreadyBoundRowChangesNothing() {
            givenHappyFixtures();
            givenExistingField(KEY_ONE_SECTION, SECTION_S06_ID);

            QlzgReportFieldSaveReqVO reqVO = newField(KEY_ONE_SECTION);
            reqVO.setId(FIELD_ID);
            reqVO.setValueStr("改过的正文");
            service.saveFieldValue(reqVO);

            assertEquals(SECTION_S06_ID, capturedUpdatedRow().getSectionId(),
                    "省略的意思是「不改这一列」，与 sort 那一句同一个约定");
            verify(reportSectionMapper, never())
                    .selectByReportIdAndSectionCode(any(), anyString());
        }

        @Test
        @DisplayName("🔴 省略 sectionId 而库里那一行本来就是孤儿 → 反查补上（存量修复路径）")
        void omittingTheSectionOnAnOrphanRowRepairsIt() {
            givenHappyFixtures();
            givenSectionRow(SECTION_S06_ID, "S06");
            givenExistingField(KEY_ONE_SECTION, null);

            QlzgReportFieldSaveReqVO reqVO = newField(KEY_ONE_SECTION);
            reqVO.setId(FIELD_ID);
            reqVO.setValueStr("改过的正文");
            service.saveFieldValue(reqVO);

            assertEquals(SECTION_S06_ID, capturedUpdatedRow().getSectionId());
        }

        @Test
        @DisplayName("🔴 已绑着的行改值时【即使】键被两节声明也不报错 —— 反查压根没跑")
        void anAlreadyBoundRowIsNeverRefusedForAmbiguity() {
            givenHappyFixtures();
            givenExistingField(KEY_TWO_SECTIONS, SECTION_S06_ID);

            QlzgReportFieldSaveReqVO reqVO = newField(KEY_TWO_SECTIONS);
            reqVO.setId(FIELD_ID);
            reqVO.setValueStr("改过的正文");
            service.saveFieldValue(reqVO);

            // 🔴 这一条钉的是「反查只在需要时跑」：一份存量报告里已经有几十行绑好的值，
            //    评估师改其中一个字，不该因为品类树后来多声明了一节就当场改不动了
            assertEquals(SECTION_S06_ID, capturedUpdatedRow().getSectionId());
            verify(reportFieldMapper).updateById(any(QlzgReportFieldDO.class));
        }
    }

    // ==================== 反查本身 ====================

    @Nested
    @DisplayName("QlzgSectionSchema#sectionCodesDeclaring")
    class TheDerivationItself {

        private QlzgSectionSchema schema() {
            @SuppressWarnings("unchecked")
            Map<String, Object> snapshot = JsonUtils.parseObject(SECTION_SCHEMA_JSON, Map.class);
            return QlzgSectionSchema.parse(snapshot);
        }

        @Test
        @DisplayName("🔴 返回【清单】而不是第一个命中 —— 挑一个等于替评估师决定这一格属于哪一节")
        void itReturnsEveryDeclaringSectionInDocumentOrder() {
            assertEquals(List.of("S07-1", "S07-2"), schema().sectionCodesDeclaring(KEY_TWO_SECTIONS));
            assertEquals(List.of("S06"), schema().sectionCodesDeclaring(KEY_ONE_SECTION));
        }

        @Test
        @DisplayName("子节也算 —— 五个方法子节各自声明同一批方法内字段")
        void childSectionsCount() {
            assertEquals(List.of("S07-1"), schema().sectionCodesDeclaring("comparable_cases"));
            assertEquals(List.of("S07-2"), schema().sectionCodesDeclaring("capitalization_rate"));
            assertEquals(List.of("S07"), schema().sectionCodesDeclaring("method_codes"));
        }

        @Test
        @DisplayName("没有一节声明 → 空清单（不是 null、不是抛异常）")
        void anUndeclaredKeyYieldsAnEmptyList() {
            assertTrue(schema().sectionCodesDeclaring("不存在的键").isEmpty());
            assertTrue(schema().sectionCodesDeclaring(null).isEmpty());
            assertTrue(schema().sectionCodesDeclaring("  ").isEmpty());
        }

        @Test
        @DisplayName("🔴 与 declaredFieldKeys 同源同序：并集里的每一个键都反查得到至少一节")
        void everyDeclaredKeyIsFindable() {
            QlzgSectionSchema schema = schema();
            for (String key : schema.declaredFieldKeys()) {
                assertFalse(schema.sectionCodesDeclaring(key).isEmpty(),
                        "键 " + key + " 在并集里，反查却查不到任何一节");
            }
        }
    }
}
