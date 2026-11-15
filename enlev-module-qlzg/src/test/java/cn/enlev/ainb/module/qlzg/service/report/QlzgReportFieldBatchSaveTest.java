package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.GATE_A_NUMERIC_LEAK;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_KEY_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_FIELD_KIND_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code saveFieldValueBatch} —— D-6 那个批量填格接口的<b>行为</b>
 *
 * <h3>它与写路径守卫的分工</h3>
 * {@code QlzgReportFieldWritePathGuardTest} 钉的是<b>源码形状</b>：闸 A 只有一个抛出点、
 * 它在 {@code prepare} 里、批量自己一个 {@code throw} 都没有、逐格保存的方法体正好是一行。
 * 本类钉的是<b>跑起来的后果</b>：一格被拒时库里到底写没写、
 * 三格都不合格时报出来的是三条还是一条、报出来的错误码与逐格保存是不是同一个。
 * 🔴 两组都要，谁都替不了谁 —— 守卫能证明「形状对」，
 * 但形状对的代码照样可能在 {@code failures} 里塞错下标；
 * 反过来本类跑的是真的实现，可它看不见「有人把闸 A 挪进了批量专用的预检」
 * （那样本类照样全绿，而 90 个格子从此有了两套判据）。
 *
 * <h3>✅ 两次变异验证（各自单独 {@code cp .bak}，{@code mv} 还原后 {@code touch}，无残留）</h3>
 * <ul>
 *   <li><b>E：把两段式改成「边校验边写」</b>（第一段循环里 {@code prepare} 完立刻 {@code write}，
 *       并摘掉第二段那个循环）⇒ 本类<b>红 3 条</b>，全是 {@code Never wanted here}
 *       （{@code oneRejectedItemMeansNothingAtAllIsWritten} /
 *       {@code succeededIsNeverAPartialCount} /
 *       {@code aValidItemAfterARejectedOneIsStillNotWritten}），守卫另红 1 条
 *       （「批量没有逐条调 write」）。🔴 而 {@code everyItemIsWrittenWhenEveryItemPasses}
 *       对它<b>是聋的</b> —— 边写的那一版同样 {@code insert} 两次。
 *       「全过就写下来」与「有格子被拒就一格不写」是两条断言，谁也不能删；</li>
 *   <li><b>F：{@code catch} 里加一句 {@code break}</b>（fail-fast，抛第一个错就退化成逐个试）
 *       ⇒ <b>29 条里只红 1 条</b>（{@code threeDifferentRejectionsAllComeBackInOneResponse}，
 *       {@code expected: <3> but was: <1>}）。🔴 而那一次运行里<b>写路径守卫 10 条全绿、
 *       {@code QlzgReportFieldServiceImplTest} 12 条全绿</b> —— fail-fast 是一段
 *       <b>源码形状完全合法</b>的实现：闸 A 仍在 {@code prepare} 里、
 *       批量仍一个 {@code throw} 都没有、{@code saveFieldValue} 仍是那一行。
 *       这就是本类存在的理由：<b>「一次报出全部错误」这件事全仓只有本类能看见。</b></li>
 * </ul>
 *
 * <h3>🔴 夹具里的三个 {@code null} 都是<b>刻意</b>的，别「让它更真实一点」</h3>
 * <ul>
 *   <li>{@code report.templateVersionId = null} ⇒ {@code frozenSectionSchema} 直接返回 null，
 *       于是既不用桩 {@code templateVersionMapper}，{@code deriveSection} 也不用桩
 *       {@code reportSectionMapper}（合法键集只剩品类的 {@code param_schema}，正好够用）；</li>
 *   <li>{@code item.sectionId = null} ⇒ {@code requireSectionInReport} 第一句就返回 null，
 *       同一个 {@code reportSectionMapper} 因此一次都不必桩；</li>
 *   <li>{@code report.wordFileId = null} ⇒ {@code markComposeStale} 直接返回，
 *       于是 {@code reportMapper} 一次都不必桩 —— 而「一次都没碰它」正好是本类要断言的事
 *       （见 {@code NothingIsWritten}：写了一半的批次会把已成文的 Word 打回未成文态）。</li>
 * </ul>
 * 补上其中任何一个，就要多桩一到两个 mapper，而多出来的桩与被测的性质无关。
 *
 * <h3>⚠️ 每一格的值都是<b>空的</b>，这也是刻意的</h3>
 * {@code validateValueShape} 对「四态全空」早退（「先建一格、回头再填」是作业台最常见的顺序），
 * 于是 {@code plainValueOf} 返回 null ⇒ {@code manualProvenanceId} 返回 null ⇒
 * {@code provenanceService.create} 一次都不会被调。
 * 🔴 所以本类<b>不覆盖</b>「值搬得对不对、溯源行写不写」—— 那是
 * {@code QlzgReportFieldServiceImplTest} 与 {@code QlzgReportFieldPhraseProvenanceTest} 的活。
 * 本类只回答一个问题：<b>批量的那一段结构（先全部校验、再全部写）兑现了没有</b>。
 * 给夹具填上真值会让 {@code provenanceService.create} 变成必须桩的依赖，
 * 而 STRICT_STUBS 下「桩了却有一条用例走不到」是直接报错的。
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 三个桩放在 {@code @BeforeEach} 里，因为<b>每一条</b>用例都会走到
 * {@code requireEditableReport} → {@code allowedFieldKeys}
 * （后者无条件调 {@code projectService} 与 {@code categoryService}）。
 * 🔴 一旦加了「报告已定稿」这类在更前面就抛的用例，那三个桩就变成多余的、当场报错 ——
 * 那种用例要自己单独建夹具，不要往 {@code @BeforeEach} 里加
 */
@DisplayName("报告字段 - 批量保存（D-6）")
class QlzgReportFieldBatchSaveTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;
    private static final Long PROJECT_ID = 512L;
    private static final String REPORT_NO = "启凌估字〔2026〕第 0001 号";
    private static final String CATEGORY_CODE = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";

    /** 品类 {@code param_schema} 里声明过的两个键。🔴 不在里面的键会被 {@code requireFieldKeyKnown} 拒 */
    private static final String KEY_AREA = "building_area";
    private static final String KEY_CLIENT = "client_name";

    @InjectMocks
    private QlzgReportFieldServiceImpl service;

    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgReportService reportService;
    @Mock
    private QlzgProjectService projectService;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgProvenanceService provenanceService;

    @BeforeEach
    void stubAnEditableReportWithTwoKnownKeys() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        report.setReportNo(REPORT_NO);
        report.setStatus("DRAFT");
        when(reportService.validateReportExists(REPORT_ID)).thenReturn(report);

        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY_CODE);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);

        when(categoryService.getParamSchemaItems(CATEGORY_CODE, null))
                .thenReturn(List.of(schemaItem(KEY_AREA), schemaItem(KEY_CLIENT)));
    }

    // ==================== 夹具 ====================

    private static QlzgParamSchemaItem schemaItem(String key) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        return item;
    }

    /** 一格。<b>四态值全空</b>，理由见类注释 */
    private static QlzgReportFieldSaveReqVO item(String fieldKey, String fieldKind,
                                                 String sourceType) {
        QlzgReportFieldSaveReqVO item = new QlzgReportFieldSaveReqVO();
        item.setReportId(REPORT_ID);
        item.setFieldKey(fieldKey);
        item.setFieldKind(fieldKind);
        item.setSourceType(sourceType);
        return item;
    }

    /** 一格合格的（文本 + 人工录入：闸 A 只管数值格） */
    private static QlzgReportFieldSaveReqVO okItem(String fieldKey) {
        return item(fieldKey, "TEXT", "MANUAL");
    }

    /** 🔴 一格撞闸 A 的：数值种类 + AI 来源 */
    private static QlzgReportFieldSaveReqVO gateAItem(String fieldKey) {
        return item(fieldKey, "AMOUNT", "AI");
    }

    private static QlzgReportFieldBatchSaveReqVO batch(QlzgReportFieldSaveReqVO... items) {
        QlzgReportFieldBatchSaveReqVO reqVO = new QlzgReportFieldBatchSaveReqVO();
        reqVO.setReportId(REPORT_ID);
        reqVO.setItems(new ArrayList<>(List.of(items)));
        return reqVO;
    }

    // ==================== 用例 ====================

    @Nested
    @DisplayName("要么全写、要么一格不写")
    class AllOrNothing {

        @Test
        @DisplayName("🔴 D-6 全过了就逐条写下来，succeeded == total")
        void everyItemIsWrittenWhenEveryItemPasses() {
            QlzgReportFieldBatchSaveRespVO resp =
                    service.saveFieldValueBatch(batch(okItem(KEY_AREA), okItem(KEY_CLIENT)));

            assertEquals(2, resp.getTotal());
            assertEquals(2, resp.getSucceeded());
            assertTrue(resp.getFailures().isEmpty(),
                    "全过的那一批不该带任何 failures，实际是：" + resp.getFailures());
            verify(reportFieldMapper, times(2)).insert(any(QlzgReportFieldDO.class));
            // 🔴 四态全空 ⇒ 不写溯源行（manualProvenanceId 早退）。
            //    这一句钉的是「空值不写溯源」这条既有纪律在批量下没有被绕过
            verifyNoInteractions(provenanceService);
        }

        @Test
        @DisplayName("🔴 有一格撞闸 A → succeeded 是 0，而【一格都没落库】：闸 A 在批量下一格都不许跳过")
        void oneRejectedItemMeansNothingAtAllIsWritten() {
            QlzgReportFieldBatchSaveRespVO resp = service.saveFieldValueBatch(
                    batch(okItem(KEY_CLIENT), gateAItem(KEY_AREA)));

            assertEquals(2, resp.getTotal());
            // 🔴 这就是 RespVO 类注释里那句「succeeded 只有 total 与 0 两个取值」的后一半
            assertEquals(0, resp.getSucceeded());
            assertEquals(1, resp.getFailures().size());
            // 🔴 合格的那一格【也没有】写下去。这一句是本类最要紧的一条：
            //    「先写、后判」的实现（把闸 A 挪进 write）会写完前一格再在第二格上抛，
            //    那 89 格是靠事务回滚收回去的、不是靠结构 ——
            //    而回滚只在【真的抛出去】时才发生，批量恰恰不抛（它返回结构化响应体、HTTP 200）
            verify(reportFieldMapper, never()).insert(any(QlzgReportFieldDO.class));
            verifyNoInteractions(provenanceService);
            // 🔴 markComposeStale 是 compose_stale 唯一的写入方。碰过它就等于
            //    「这一批把已经渲好的 Word 打回了未成文态」，而库里一格都没变
            verifyNoInteractions(reportMapper);
        }

        @Test
        @DisplayName("🔴 failures 非空时 succeeded 恒为 0 —— 前端不该拿它当进度条的分子")
        void succeededIsNeverAPartialCount() {
            QlzgReportFieldBatchSaveRespVO resp = service.saveFieldValueBatch(
                    batch(okItem(KEY_CLIENT), gateAItem(KEY_AREA), okItem(KEY_AREA)));

            assertEquals(3, resp.getTotal());
            assertEquals(0, resp.getSucceeded(),
                    "3 格里 2 格合格，而 succeeded 必须是 0：不存在「成功 2 / 失败 1」这个状态");
            verify(reportFieldMapper, never()).insert(any(QlzgReportFieldDO.class));
        }
    }

    @Nested
    @DisplayName("收集全部错误，不 fail-fast")
    class CollectsEveryFailure {

        @Test
        @DisplayName("🔴 三格三种错 → 三条都报出来，下标与键各自对得上")
        void threeDifferentRejectionsAllComeBackInOneResponse() {
            QlzgReportFieldBatchSaveRespVO resp = service.saveFieldValueBatch(batch(
                    gateAItem(KEY_AREA),
                    item("no_such_key", "TEXT", "MANUAL"),
                    item(KEY_CLIENT, "BOGUS_KIND", "MANUAL")));

            assertEquals(0, resp.getSucceeded());
            List<QlzgReportFieldBatchSaveRespVO.Failure> failures = resp.getFailures();
            // 🔴 抛第一个错就退化成逐个试，而一次批量要等半分钟 ——
            //    D-6 要的正是「一次性把 90 格里全部不合格的那些列出来」
            assertEquals(3, failures.size(),
                    "三种错应当一次全报出来（fail-fast 的话这里只有 1 条）");
            assertEquals(List.of(0, 1, 2),
                    failures.stream().map(QlzgReportFieldBatchSaveRespVO.Failure::getIndex).toList(),
                    "index 是请求 items 里的下标，且按提交顺序");
            assertEquals(List.of(KEY_AREA, "no_such_key", KEY_CLIENT),
                    failures.stream()
                            .map(QlzgReportFieldBatchSaveRespVO.Failure::getFieldKey).toList(),
                    "带上 fieldKey 是为了让界面能说「建筑面积那一格不行」，而不是让人去数下标");
            assertEquals(List.of(GATE_A_NUMERIC_LEAK.getCode(), REPORT_FIELD_KEY_UNKNOWN.getCode(),
                            REPORT_FIELD_KIND_INVALID.getCode()),
                    failures.stream().map(QlzgReportFieldBatchSaveRespVO.Failure::getCode).toList());
            verify(reportFieldMapper, never()).insert(any(QlzgReportFieldDO.class));
        }

        @Test
        @DisplayName("🔴 错误码与错误说明和【逐格保存】抛出的那一个逐字相同 —— 批量不开第二套判据")
        void theCodeAndMessageAreTheSameOnesTheSingleItemPathThrows() {
            // 🔴 期望值取自真的逐格路径，不是取自一个字面量：
            //    写成字面量的话，「批量另开了一套判据」这件事本类看不见
            ServiceException single = assertThrows(ServiceException.class,
                    () -> service.saveFieldValue(gateAItem(KEY_AREA)));

            QlzgReportFieldBatchSaveRespVO resp =
                    service.saveFieldValueBatch(batch(gateAItem(KEY_AREA)));

            assertEquals(1, resp.getFailures().size());
            QlzgReportFieldBatchSaveRespVO.Failure failure = resp.getFailures().get(0);
            assertEquals(single.getCode(), failure.getCode());
            assertEquals(single.getMessage(), failure.getMsg(),
                    "逐格保存时这句话在 CommonResult.msg 里，批量时搬进这一格 —— "
                            + "两种入口下评估师看到的必须是同一句话");
            assertEquals(KEY_AREA, failure.getFieldKey());
        }

        @Test
        @DisplayName("🔴 合格的格子排在被拒的格子【后面】也照样不写 —— 顺序不影响 all-or-nothing")
        void aValidItemAfterARejectedOneIsStillNotWritten() {
            QlzgReportFieldBatchSaveRespVO resp = service.saveFieldValueBatch(
                    batch(gateAItem(KEY_AREA), okItem(KEY_CLIENT)));

            assertEquals(0, resp.getSucceeded());
            assertEquals(0, resp.getFailures().get(0).getIndex(),
                    "被拒的是第 0 格");
            // 🔴 「先全部校验、再全部写」与「边校验边写、失败就停」在这一批上给出同一个
            //    succeeded=0，区别只在这里：后者已经写下了第 1 格之前那些合格的格子
            verify(reportFieldMapper, never()).insert(any(QlzgReportFieldDO.class));
        }
    }

    @Nested
    @DisplayName("reportId 只认外层那一个")
    class TheOuterReportIdWins {

        @Test
        @DisplayName("🔴 item 里的 reportId 被外层覆盖，落库那一行写的是外层那个")
        void theItemLevelReportIdIsOverwrittenBeforeAnythingReadsIt() {
            QlzgReportFieldSaveReqVO first = okItem(KEY_AREA);
            first.setReportId(999L);
            QlzgReportFieldSaveReqVO second = okItem(KEY_CLIENT);
            second.setReportId(888L);

            QlzgReportFieldBatchSaveRespVO resp = service.saveFieldValueBatch(batch(first, second));

            assertEquals(2, resp.getSucceeded(),
                    "999 / 888 这两份报告压根不存在，而这一批仍然全过 —— "
                            + "说明 item 上那一列在读之前就被覆盖掉了");
            ArgumentCaptor<QlzgReportFieldDO> captor =
                    ArgumentCaptor.forClass(QlzgReportFieldDO.class);
            verify(reportFieldMapper, times(2)).insert(captor.capture());
            assertEquals(List.of(REPORT_ID, REPORT_ID),
                    captor.getAllValues().stream().map(QlzgReportFieldDO::getReportId).toList(),
                    "🔴 这一句钉的是【跨报告搬值】在结构上写不出来：一条批量请求跨两份报告"
                            + "没有业务意义（成文、复核、定稿都以一份报告为单位）");
            assertEquals(List.of(KEY_AREA, KEY_CLIENT),
                    captor.getAllValues().stream().map(QlzgReportFieldDO::getFieldKey).toList(),
                    "写入顺序与提交顺序一致");
        }
    }
}
