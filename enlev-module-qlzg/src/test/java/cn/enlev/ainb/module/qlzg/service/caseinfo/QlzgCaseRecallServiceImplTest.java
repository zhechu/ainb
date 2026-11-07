package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseRecallLayer;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseScoreWeights;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMethodCodes;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_RECALL_BASE_DATE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_RECALL_KIND_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CATEGORY_SCHEMA_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCaseRecallServiceImpl} 的单元测试 —— §11.2.1 六层召回 + §11.2.5 三档处置
 *
 * <h3>🔴 本类盯的五件事，坏了全都<b>不报错</b></h3>
 * 打分本身（含球面距离那个少写 {@code sqrt} 就恒命中最近档的坑）由
 * {@code QlzgCaseScorerTest} 钉住，SQL 的可见性与索引由 {@code QlzgCaseMapperTest}
 * 在真库上钉住。本类只验<b>装配</b>，而装配出错的表现一律是「结果看着合理」：
 * <ol>
 *   <li><b>去重的时机</b> —— 放在打分之后，同一个成交占两个名次，
 *       「召回 5 条」其实是 3 条，于是 §11.2.5 的 0 / 1–2 / ≥3 三档界判的是<b>错的数</b>：
 *       一个只有 2 条真实成交的项目落进 OK 档，R48 不触发，
 *       报告里「案例不足」那句披露也就不出现。见
 *       {@link Dedup#dedupHappensBeforeScoringSoTheDispositionCountsRealTransactions()}。</li>
 *   <li><b>排序的第三个键</b> —— 只有 {@code score DESC → transactionDate DESC} 时，
 *       同分同日期的两条案例谁在前取决于它们进入列表的顺序，而那取决于 MySQL 当次的执行计划。
 *       报告正文是按名次引用案例的，所以名次漂移等于两次打开面板看到不同的前三名。见
 *       {@link Order#twoRunsGiveTheSameOrderEvenWhenTheSqlOrderIsShuffled()}。</li>
 *   <li><b>硬过滤喂的是事实键还是列名</b> —— 标的侧叫 {@code usage}、案例列叫 {@code purpose}，
 *       翻译只发生在 {@link QlzgCaseRecallServiceImpl#recallPreview} 那一行调用上。
 *       喂错方向的话，「用途」这一层的谓词拿到 {@code null}，SQL <b>跳过</b>那个 {@code =}，
 *       于是住宅项目会召回商业案例，而面板上没有任何一处会红。见
 *       {@link Namespace#theHardFiltersAreFedFactKeysNotColumnNames()}。</li>
 *   <li><b>{@code forbidden} 与「召回 0 条」谁先说</b> —— 品类把比较法列进
 *       {@code method_codes.forbidden} 时，先说「0 条」会让评估师去台账里补案例，
 *       而补再多也不会让比较法变成可选。见
 *       {@link Disposition#forbiddenOutranksZeroCandidates()}。</li>
 *   <li><b>R32 预选警示挂在哪几条候选上</b> —— 阈值判成 {@code >=} 会让一条完全合规的案例带着警示出现，
 *       漏掉绝对值会让<b>晚于</b>基准日的那批（修正幅度最大的一批）静默不告警，
 *       整体判（取三条里的最大天数）会让三条全挂上同一条警示。三种都返回 200，
 *       而评估师学会忽略警示之后，真该看的那条也就一起被忽略了。见
 *       {@link ReviewWarnings#theThresholdIsStrictlyGreaterThan()}。
 *       🔴 同一组还钉住「警示<b>不是</b>过滤」：R32 的法域是 {@code EXPERT_GUIDE}，
 *       按 §4.7 优先级 5 永不升级成强制性拦截，超期案例做时点修正后<b>仍可用</b>。</li>
 * </ol>
 *
 * <h3>🔴 为什么是纯 Mockito 而不是 {@code BaseDbUnitTest}</h3>
 * 「候选集是不是真的只含同城同用途」是<b>生成的 SQL</b>，H2 上没有
 * {@code ST_Distance_Sphere}，验不了；那部分在 {@code QlzgCaseMapperTest} 里跑真库。
 * 本类要验的是<b>装配与顺序</b>：哪几个入参进了 Mapper、去重发生在打分之前还是之后、
 * 三个排序键是否都在、处置档用的是去重前还是去重后的数。
 * 这些在 Mock 上更直接 —— 用 {@code ArgumentCaptor} 拿到真正发给 Mapper 的六个入参，
 * 读它们就是<b>将要拼进 WHERE 的那几个值</b>。
 *
 * <h3>🔴 一个用例里<b>绝不</b>对同一个方法打两次桩</h3>
 * {@code BaseMockitoUnitTest} 是 {@code STRICT_STUBS}，被覆盖掉的那个桩算「没用上的桩」，
 * 整个用例会以 {@code UnnecessaryStubbingException} 收尾 —— 而报错指向的是<b>桩</b>，
 * 不是被覆盖的那一行断言，排查的人会去改断言。
 * 所以「两种输入顺序都要留同一条」这类用例走 {@link #givenCandidateOrders}：
 * 一个 {@code thenAnswer} 桩 + 一串按调用次序弹出的候选集。
 *
 * @author 走进新时代
 */
public class QlzgCaseRecallServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 1L;
    private static final Long SUBJECT_ID = 77L;
    private static final Long PROJECT_ID = 9L;
    private static final String CATEGORY_CODE = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final String CASE_KIND = "REAL_ESTATE_TRANSACTION";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 6, 30);

    @Mock
    private QlzgCaseMapper caseMapper;

    @Mock
    private QlzgSubjectService subjectService;

    @Mock
    private QlzgProjectService projectService;

    @Mock
    private QlzgCategoryService categoryService;

    @InjectMocks
    private QlzgCaseRecallServiceImpl recallService;

    @BeforeEach
    void setUp() {
        // 🔴 没有租户上下文时 getRequiredTenantId 抛的是「租户未传递」，会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 入口守卫：四个都要在查库之前拦住 ====================

    @Nested
    @DisplayName("🔴 入口守卫：五个拒绝都必须发生在 selectRecallCandidates 之前")
    class Guards {

        @Test
        @DisplayName("项目没有评估基准日 → 拒绝，且【绝不】拿「今天」顶替")
        void aProjectWithoutABaseDateIsRejected() {
            givenSubject(attrs());
            givenProject(null);
            // 🔴 verifyNoInteractions 才是这条用例的重点：
            //    若哪天有人「顺手」把 null 基准日改成 LocalDate.now()，召回就能跑通了、
            //    打分也算得出数，一切 200 无异常 —— 而同一批案例每次点开的
            //    「时点差」得分与名次都会变，报告正文是按名次引用案例的。
            assertRejected(() -> recallService.recallPreview(SUBJECT_ID),
                    CASE_RECALL_BASE_DATE_REQUIRED, "万科城市花园 3 幢");
            verifyNoInteractions(caseMapper);
        }

        @Test
        @DisplayName("报错文案里点的是【项目】不是案例：项目名为空时退回项目编号")
        void theErrorNamesTheProjectEvenWhenItsNameIsBlank() {
            givenSubject(attrs());
            QlzgProjectDO project = project(null);
            project.setProjectName("  ");
            when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);

            // 🔴 一句「项目「null」还没有填评估基准日」会让评估师以为是系统坏了，
            //    而 project_name 在立项时是【可空】的（§11.3.1 允许先立项后补口径）
            assertRejected(() -> recallService.recallPreview(SUBJECT_ID),
                    CASE_RECALL_BASE_DATE_REQUIRED, "QLZG-2026-0001");
        }

        @Test
        @DisplayName("品类没有 case_kind → 拒绝：住宅抵押的案例绝不能被商业抵押的项目召回")
        void aCategoryWithoutACaseKindIsRejected() {
            givenSubject(attrs());
            givenProject(BASE_DATE);
            QlzgCategoryDO category = new QlzgCategoryDO();
            category.setCategoryCode(CATEGORY_CODE);
            category.setCaseKind("  ");
            when(categoryService.getVisibleCategory(CATEGORY_CODE)).thenReturn(category);

            assertRejected(() -> recallService.recallPreview(SUBJECT_ID), CASE_RECALL_KIND_REQUIRED,
                    "case_kind");
            verifyNoInteractions(caseMapper);
        }

        @Test
        @DisplayName("🔴 召回层里的 field 不是已知事实键 → 报 CATEGORY_SCHEMA_INVALID，不是记一行 SKIP")
        void anUnknownFactKeyInALayerIsRejectedBeforeAnyQuery() {
            givenSubject(attrs());
            givenProject(BASE_DATE);
            givenCategory();
            // 库里那一列叫 built_year，而事实键清单里【没有】建成年份这个事实
            givenConfig(List.of(layer(1, "build_year", "EQ")), List.of(sameCityItem()));

            assertRejected(() -> recallService.recallPreview(SUBJECT_ID), CATEGORY_SCHEMA_INVALID,
                    "case_recall_layers");
            verifyNoInteractions(caseMapper);
        }

        @Test
        @DisplayName("🔴 打分项里的 field 不是已知事实键 → 报错，因为那一行 SKIP 会骗人")
        void anUnknownFactKeyInAScoreItemIsRejectedBeforeAnyQuery() {
            givenSubject(attrs());
            givenProject(BASE_DATE);
            givenCategory();
            givenConfig(seedLayers(),
                    List.of(item("BUILD_YEAR", "建成年份", "build_year", tier("EQ", null, "5"))));

            // 🔴 若不拦：事实袋里没有这个键 → 打分器读到 null → score_detail 记一句
            //    「标的没填建成年份，这一项没法比」。而那句话是【错的】：
            //    不是标的没填，是引擎压根不认识这个键，两侧都不会翻译它。
            //    那一行 SKIP 会一直躺在那里，看着像数据缺口，实际是配置错误，
            //    评估师去补标的属性永远补不好。
            assertRejected(() -> recallService.recallPreview(SUBJECT_ID), CATEGORY_SCHEMA_INVALID,
                    "case_score_weights");
            verifyNoInteractions(caseMapper);
        }

        @Test
        @DisplayName("🔴 把【列名】当成事实键写进打分表也要拦下：purpose / location / floor_info 三个都是")
        void aColumnNameIsNotAFactKey() {
            givenSubject(attrs());
            givenProject(BASE_DATE);
            givenCategory();

            // 案例表上确实有这三列，所以「照着列名写」是极其自然的错法
            for (String columnName : List.of("purpose", "location", "floor_info")) {
                givenConfig(seedLayers(),
                        List.of(item("WRONG", "用途", columnName, tier("EQ", null, "5"))));
                assertRejected(() -> recallService.recallPreview(SUBJECT_ID),
                        CATEGORY_SCHEMA_INVALID, columnName);
            }
            verifyNoInteractions(caseMapper);
        }
    }

    // ==================== 指纹去重 ====================

    @Nested
    @DisplayName("🔴 指纹去重：发生在打分之前，且留哪一条有确定的三级择一")
    class Dedup {

        @Test
        @DisplayName("🔴 去重在打分之前：3 行里有 2 行同指纹 → 候选 2 条 → FEW 档、R48 触发")
        void dedupHappensBeforeScoringSoTheDispositionCountsRealTransactions() {
            stubHappyPath();
            // 第 1、3 行是同一笔成交（同小区 + 同坐落 + 同成交日期 + 同成交价 → 同指纹）
            givenCandidates(List.of(row(1L, "FP-SAME"), row(2L, "FP-OTHER"), row(3L, "FP-SAME")));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals(3, result.getRawCandidateCount());
            assertEquals(1, result.getDedupedCount(), "被去掉的条数 = 原始 − 去重后");
            assertEquals(2, result.getCandidateCount());
            // 🔴 这三行是本用例的全部意义：
            //    若去重放在打分之后（或压根没去重），candidateCount 会是 3 → 落进 OK 档 →
            //    reviewRuleCode 为 null、procedureLimitedRequired 为 false，
            //    于是一个只有 2 条真实成交的项目「看起来案例充足」，
            //    R48 不触发，报告里那句披露也就不出现 —— 全程 200 无异常。
            assertEquals("FEW", result.getDispositionCode());
            assertEquals("R48", result.getReviewRuleCode());
            assertTrue(result.getProcedureLimitedRequired());
            assertEquals(2, result.getCandidates().size(), "候选清单本身也只能有两条");
        }

        @Test
        @DisplayName("🔴 已核实的那条胜出，即使它的编号更大")
        void theVerifiedRowWinsEvenWhenItsIdIsLarger() {
            stubHappyPath();
            givenCandidates(List.of(row(3L, "FP"), verified(row(9L, "FP"))));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals(1, result.getCandidateCount());
            assertEquals(9L, result.getCandidates().get(0).getCaseRow().getId(),
                    "🔴 已核实意味着有人对着佐证材料核过一遍，而未核实的那条"
                            + "可能正是被核实推翻的那一版 —— 所以编号小也轮不到它");
            assertEquals(1, result.getCandidates().get(0).getCaseRow().getIsVerified());
        }

        @Test
        @DisplayName("🔴 机构私有那条胜出（共享在前）：留共享那条等于把机构的纠错动作静默丢弃")
        void thePrivateRowWinsWhenTheSharedOneComesFirst() {
            stubHappyPath();
            givenCandidates(List.of(shared(row(5L, "FP")), privateRow(row(7L, "FP"))));

            assertEquals(7L, onlyCandidate().getId(),
                    "🔴 机构在私有库里另录一条同指纹的案例，唯一的动机就是"
                            + "「共享库那条不对，我按我自己拿到的证据另录一条」。"
                            + "界面上看不出任何差别（两条的小区名、坐落、成交日期、成交价"
                            + "【完全相同】—— 指纹相同就是这个意思），只有价格不同，"
                            + "而那正是他要纠的那个字段");
        }

        @Test
        @DisplayName("🔴 机构私有那条胜出（私有在前）：择一与 SQL 返回顺序无关")
        void thePrivateRowWinsWhenItComesFirst() {
            stubHappyPath();
            givenCandidates(List.of(privateRow(row(7L, "FP")), shared(row(5L, "FP"))));

            assertEquals(7L, onlyCandidate().getId());
        }

        @Test
        @DisplayName("前两级都打平时取编号小的那条（大编号在前）")
        void theLowerIdWinsWhenTheHigherOneComesFirst() {
            stubHappyPath();
            givenCandidates(List.of(row(11L, "FP"), row(4L, "FP")));

            assertEquals(4L, onlyCandidate().getId(),
                    "🔴 前两级都打平时必须有一个确定的答案，"
                            + "否则留哪条取决于 SQL 返回顺序，D5 直接破功");
        }

        @Test
        @DisplayName("前两级都打平时取编号小的那条（小编号在前）")
        void theLowerIdWinsWhenItComesFirst() {
            stubHappyPath();
            givenCandidates(List.of(row(4L, "FP"), row(11L, "FP")));

            assertEquals(4L, onlyCandidate().getId());
        }

        @Test
        @DisplayName("🔴 指纹为空的行【不参与】去重：null / 空串 / 全空白三行都留着")
        void blankFingerprintsNeverParticipateInDedup() {
            stubHappyPath();
            givenCandidates(List.of(row(1L, null), row(2L, ""), row(3L, "   "), row(4L, "FP")));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            // 🔴 指纹由「小区名 + 坐落 + 成交日期 + 成交价」拼成，缺任一项就没有指纹。
            //    把「没有指纹」当成「指纹相同」的话，所有缺小区名的案例会被合成一条 ——
            //    而缺小区名恰恰是 §11.2.2 屏 1 明确允许的录入形状（只填坐落地址也能存）。
            assertEquals(4, result.getCandidateCount());
            assertEquals(0, result.getDedupedCount());
        }

        /**
         * 🔴 这条用例<b>验不了</b>「位置索引 vs {@code List#indexOf}」，它钉的是可观测的结果
         *
         * <p>第一版写的是「两条字段完全相同的行」，指望它逼出 {@code indexOf} 的错行 ——
         * 但那个用例<b>构造不出来</b>：{@code fingerprint} 本身就是 {@code QlzgCaseDO} 的一个字段，
         * 而 {@code @Data} 的 {@code equals} 比全部字段，所以「同指纹」的两行必然在别处不同
         * （否则去重后只剩一行，压根无从判断替换了谁）。
         * 换句话说，{@code indexOf} 眼下也找得对，只是 O(n)。
         *
         * <p>所以这里改成钉<b>可观测的结果</b>（哪一行留下、留在第几名），
         * 而「不要用 indexOf」这条约束的正本写在
         * {@code QlzgCaseRecallServiceImpl#dedupByFingerprint} 的注释里 ——
         * 它防的是<b>将来</b>有人给 {@code fingerprint} 挂 {@code @EqualsAndHashCode.Exclude}
         * 之后 {@code indexOf} 静默错位，那不是一个今天的用例能钉住的事。
         */
        @Test
        @DisplayName("🔴 两组指纹交错时，各自替换各自的槽位，不会互相串")
        void interleavedFingerprintsReplaceTheRightSlot() {
            stubHappyPath();
            givenCandidates(List.of(row(1L, "FP-1"), row(2L, "FP-2"),
                    verified(row(3L, "FP-1")), row(4L, "FP-2")));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals(4, result.getRawCandidateCount());
            assertEquals(2, result.getDedupedCount());
            assertEquals(2, result.getCandidateCount());
            // 🔴 FP-1 那组留下已核实的 3 号，FP-2 那组两级打平后留下编号小的 2 号。
            //    交错才是「替换错行」会显形的形状：两组各自都要替换一次，
            //    而它们要替换的槽位在结果列表里是相邻的。
            assertEquals(List.of(2L, 3L), ids(result));
            QlzgCaseRecallResult.ScoredCandidate winner = result.getCandidates().stream()
                    .filter(candidate -> candidate.getCaseRow().getId() == 3L)
                    .findFirst().orElseThrow();
            assertEquals(QlzgCaseDO.VERIFIED_YES, winner.getCaseRow().getIsVerified(),
                    "🔴 替换错行的表现是「留下一条未核实的、名次还挺靠前」，"
                            + "而 CASE_SHARED_ROW_IMMUTABLE 的文案承诺的是保留已核实的那条");
        }

        private QlzgCaseDO onlyCandidate() {
            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);
            assertEquals(1, result.getCandidateCount(), "同指纹的两条应只剩一条");
            return result.getCandidates().get(0).getCaseRow();
        }
    }

    // ==================== 名次的确定性 ====================

    @Nested
    @DisplayName("🔴 三个排序键缺一不可：score DESC → transactionDate DESC（null 最后）→ id ASC")
    class Order {

        @Test
        @DisplayName("同分时按成交日期降序，成交日期缺失的排【最后】，再同则按编号升序")
        void theThreeSortKeysAreAllNeeded() {
            stubHappyPath(sameCityItems());
            // 🔴 四条案例同分（都只命中「同城 +20」），所以名次完全由后两个键决定
            givenCandidates(List.of(
                    dated(1L, LocalDate.of(2026, 5, 1)),
                    dated(2L, LocalDate.of(2026, 5, 1)),
                    dated(3L, null),
                    dated(4L, LocalDate.of(2026, 6, 1))));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals(List.of(4L, 1L, 2L, 3L), ids(result),
                    "4 号成交最晚 → 第一；1、2 号同分同日期 → 按编号；3 号没有成交日期 → 最后");
            assertEquals(List.of(1, 2, 3, 4), ranks(result), "名次从 1 开始且连续");
            // 🔴 nullsLast 而不是 nullsFirst：成交日期缺失的案例在「时点差」那一项
            //    已经拿了 0 分（score_detail 记 SKIP），若同分时还把它排在前面，
            //    评估师看到的第一名是一条【连成交日期都没有】的案例，
            //    而比较法引用案例是要写成交日期的。
        }

        @Test
        @DisplayName("🔴 打乱 SQL 的返回顺序，名次不变——这是 D5「同输入两次跑结果一致」在服务层的判据")
        void twoRunsGiveTheSameOrderEvenWhenTheSqlOrderIsShuffled() {
            stubHappyPath(sameCityItems());

            List<QlzgCaseDO> base = List.of(
                    dated(1L, LocalDate.of(2026, 5, 1)),
                    dated(2L, LocalDate.of(2026, 5, 1)),
                    dated(3L, null),
                    dated(4L, LocalDate.of(2026, 6, 1)),
                    dated(5L, LocalDate.of(2026, 6, 1)));
            List<List<QlzgCaseDO>> orders = new ArrayList<>(12);
            for (int seed = 0; seed < 12; seed++) {
                List<QlzgCaseDO> shuffled = new ArrayList<>(base);
                Collections.shuffle(shuffled, new Random(seed));
                orders.add(shuffled);
            }
            // 🔴 一个 thenAnswer 桩按调用次序弹出 12 种顺序，而不是打 12 次桩：
            //    STRICT_STUBS 会把被覆盖掉的桩报成「没用上的桩」，见类注释
            givenCandidateOrders(orders);

            List<Long> expected = List.of(4L, 5L, 1L, 2L, 3L);
            for (int seed = 0; seed < orders.size(); seed++) {
                assertEquals(expected, ids(recallService.recallPreview(SUBJECT_ID)),
                        "第 " + seed + " 种输入顺序（" + ids(orders.get(seed)) + "）名次应与其它几种一致");
            }
        }

        @Test
        @DisplayName("分数高的排前面，即使它的成交日期更早、编号更大")
        void scoreOutranksBothTiebreakers() {
            // 🔴 这里必须用 seedWeights()（同城 +20 与同小区 +40 两项），
            //    不能用 sameCityItems()：后者只有「同城」一项，而两条案例都在 330100，
            //    于是「同小区」那 40 分压根没有配置去发，两条同分 20，
            //    名次退回由成交日期决定 —— 用例照样绿（2 号日期更早反而排后面？不，
            //    2020 年那条会排到 2026 年那条后面，于是 ids 是 [1,2]，断言 [2,1] 才红）。
            //    红是红了，但报错信息会指向「排序键的顺序不对」，而真正的原因是权重表少了一项。
            stubHappyPath();
            // 2 号多命中「同小区 +40」（夹具里标的的小区名就是「万科城市花园」），所以它该在 1 号前面
            QlzgCaseDO far = dated(1L, LocalDate.of(2026, 6, 29));
            QlzgCaseDO near = dated(2L, LocalDate.of(2020, 1, 1));
            near.setCommunityName("万科城市花园");
            givenCandidates(List.of(far, near));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);
            assertEquals(List.of(2L, 1L), ids(result),
                    "🔴 2 号成交日期早了六年半、编号还更大，它排第一【只能】是因为分数高");
            assertEquals(0, new BigDecimal("60").compareTo(result.getCandidates().get(0).getScore()),
                    "同城 20 + 同小区 40");
            assertEquals(0, new BigDecimal("20").compareTo(result.getCandidates().get(1).getScore()),
                    "只有同城 20：小区名是「别的小区」，而打分表里那一项没有兜底档");
        }

        @Test
        @DisplayName("🔴 候选的 recallLayerHits 与面板顶上的 layers[].applied 是两件不同的事")
        void layerHitsAndLayerStatusesAreTwoDifferentThings() {
            stubHappyPath();
            QlzgCaseDO inWindow = dated(1L, LocalDate.of(2026, 4, 1));
            QlzgCaseDO outOfWindow = dated(2L, LocalDate.of(2019, 1, 1));
            givenCandidates(List.of(inWindow, outOfWindow));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            // 🔴 applied 说的是【这一层在本次召回里起作用了】，它只看标的侧与阈值配没配，
            //    压根不看案例。标的属性齐全 + 六个阈值都配了 → 六层全部 applied，
            //    即使名单上那条 2019 年的案例落在时点窗之外。
            //    第一版这里写的是 [1,2,3,4,5]（以为第 6 层要案例侧也有经纬度才算 applied），
            //    那是把 hits 的判据套到了 applied 上 —— 正是本用例要区分的两件事。
            assertEquals(List.of(1, 2, 3, 4, 5, 6), appliedLayers(result));
            // 🔴 两条案例都还在名单上，而它们的 hits 不同：
            //    第 5 层（时点窗）是【软】过滤，没命中不等于被排除。
            //    前端若把 recallLayerHits 渲染成「通过 / 不通过」的勾叉，
            //    评估师会手工排掉一条本来可用的远案例 ——
            //    而市场不活跃的地方【只有】远案例。
            assertEquals(2, result.getCandidateCount());
            assertEquals(List.of(1, 2, 3, 4, 5, 6), hitsOf(result, 1L),
                    "2026-04-01 成交、面积与坐标都在阈值内 → 六层全命中");
            List<Integer> hitsOfSecond = hitsOf(result, 2L);
            assertFalse(hitsOfSecond.contains(5), "2019 年成交，落在 12 个月窗之外");
            assertTrue(hitsOfSecond.contains(4), "而面积这一层照样命中——少命中一层不等于不可用");
        }

        private List<Integer> hitsOf(QlzgCaseRecallResult result, long caseId) {
            return result.getCandidates().stream()
                    .filter(candidate -> candidate.getCaseRow().getId() == caseId)
                    .findFirst().orElseThrow()
                    .getRecallLayerHits();
        }
    }

    // ==================== 三个命名空间在服务层的交接 ====================

    @Nested
    @DisplayName("🔴 硬过滤的入参：喂给 SQL 的是【事实键的值】，而参数名叫 purpose")
    class Namespace {

        @Test
        @DisplayName("标的的 usage 值进了 SQL 的 purpose 参数，city_code / right_type 同名直传")
        void theHardFiltersAreFedFactKeysNotColumnNames() {
            stubHappyPath();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            ArgumentCaptor<Long> tenant = ArgumentCaptor.forClass(Long.class);
            ArgumentCaptor<String> kind = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<String> city = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<String> purpose = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<String> rightType = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
            verify(caseMapper).selectRecallCandidates(tenant.capture(), kind.capture(), city.capture(),
                    purpose.capture(), rightType.capture(), limit.capture());

            assertEquals(TENANT_ID, tenant.getValue());
            assertEquals(CASE_KIND, kind.getValue());
            assertEquals("330100", city.getValue());
            // 🔴 这一句是本用例的重点：标的属性里的键叫 usage，而 qlzg_case 上的列叫 purpose，
            //    两个命名空间【刻意】不同。喂错方向（例如去读 attrs.get("purpose")）的话
            //    这个参数会是 null，而 SQL 对空参数是【跳过】那个 = 谓词，
            //    于是住宅项目会连商业案例一起召回 —— 面板上没有任何一处会红，
            //    只有名次里混进几条不可能被选用的案例。
            assertEquals("住宅", purpose.getValue(), "标的的 usage 值必须落到 purpose 参数上");
            assertEquals("出让", rightType.getValue());
            assertEquals(QlzgCaseMapper.RECALL_CANDIDATE_LIMIT, limit.getValue());
            assertEquals(CASE_KIND, result.getCaseKind(), "case_kind 也要原样回给前端");
        }

        @Test
        @DisplayName("🔴 标的缺了用途时，purpose 参数是 null（SQL 跳过该谓词），而这一层的 applied 为 false")
        void aMissingSubjectFactSkipsThePredicateAndMarksTheLayerNotApplied() {
            Map<String, Object> attrs = attrs();
            attrs.remove("usage");
            givenSubject(attrs);
            givenProject(BASE_DATE);
            givenCategory();
            givenConfig(seedLayers(), seedWeights());
            givenMethodCodes();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            ArgumentCaptor<String> purpose = ArgumentCaptor.forClass(String.class);
            verify(caseMapper).selectRecallCandidates(any(), any(), any(), purpose.capture(), any(), anyInt());
            assertNull(purpose.getValue(), "🔴 绝不能拼成 = NULL：那会召回 0 条并触发闸 B，"
                    + "把一个数据缺口伪装成一个业务结论");
            assertEquals(List.of(1, 3, 4, 5, 6), appliedLayers(result),
                    "第 2 层（用途）没生效，其余五层照旧");
            assertTrue(result.getMissingFacts().contains("用途"),
                    "缺的这一项要出现在「标的还缺什么」的清单里，否则评估师会以为"
                            + "名单上的案例都是同用途的");
        }
    }

    // ==================== §11.2.5 三档处置与闸 B ====================

    @Nested
    @DisplayName("🔴 处置档：0 / 1–2 / ≥3，且 forbidden 永远比「0 条」先说")
    class Disposition {

        @Test
        @DisplayName("召回 0 条 → NONE，比较法被闸 B 拦下，但【项目照样能继续】")
        void zeroCandidatesBlockTheComparisonMethodNotTheProject() {
            stubHappyPath();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals("NONE", result.getDispositionCode());
            assertFalse(result.getComparisonMethodAllowed());
            assertFalse(result.getProcedureLimitedRequired(), "0 条时没有案例可选，谈不上「限制程序」");
            assertNull(result.getReviewRuleCode(), "R48 守的是「1–2 条要披露」，0 条走的是闸 B");
            assertTrue(result.getComparisonMethodBlockReason().contains("闸 B"));
            // 🔴 拦的是【方法】不是【项目】：一个真的没有市场的标的
            //    （专用厂房、划拨地上的公益设施）恰恰是最需要评估的那一类，
            //    把它做成「不能出报告」等于永久锁死。
            assertTrue(result.getDispositionText().contains("成本法"),
                    "文案必须给出替代路径，实际是：" + result.getDispositionText());
            assertTrue(result.getDispositionText().contains("假设和限制条件"),
                    "文案必须点明这句话要写进报告，实际是：" + result.getDispositionText());
        }

        @Test
        @DisplayName("🔴 品类禁用了比较法 + 召回 0 条 → 先说禁用，不是先说 0 条")
        void forbiddenOutranksZeroCandidates() {
            stubHappyPath(seedWeights(), QlzgMethodCodes.MARKET_COMPARISON);
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals("NONE", result.getDispositionCode());
            assertFalse(result.getComparisonMethodAllowed());
            assertTrue(result.getComparisonMethodBlockReason().contains("method_codes.forbidden"),
                    "实际是：" + result.getComparisonMethodBlockReason());
            assertFalse(result.getComparisonMethodBlockReason().contains("闸 B"),
                    "🔴 先说「0 条」会让评估师去台账里补案例，而补再多也不会让比较法变成可选");
            assertTrue(result.getDispositionText().contains("召回 0 条"), "条数这个事实仍然要报");
            assertTrue(result.getDispositionText().contains("补再多案例也不会"),
                    "并且要立刻补一句「补案例没用」，实际是：" + result.getDispositionText());
        }

        @Test
        @DisplayName("🔴 禁用不能被候选条数翻案：召回 5 条也一样不给比较法")
        void forbiddenCannotBeOutvotedByCandidates() {
            stubHappyPath(seedWeights(), QlzgMethodCodes.MARKET_COMPARISON);
            givenCandidates(rows(5));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals("OK", result.getDispositionCode());
            assertFalse(result.getComparisonMethodAllowed(),
                    "🔴 特殊用途资产不给比较法（§11.2.5 第四条），这与召回条数无关");
            assertNull(result.getReviewRuleCode());
            assertFalse(result.getProcedureLimitedRequired());
            assertTrue(result.getDispositionText().contains("召回 5 条"));
        }

        @Test
        @DisplayName("1 条 → FEW：比较法【可用】，但强制 R48 披露 + 限制程序")
        void oneCandidateIsFewButStillUsable() {
            stubHappyPath();
            givenCandidates(rows(1));

            assertFew(recallService.recallPreview(SUBJECT_ID), 1);
        }

        @Test
        @DisplayName("2 条 → 仍是 FEW：1–2 条在三四线城市是【常态】，不是异常")
        void twoCandidatesAreFewButStillUsable() {
            stubHappyPath();
            givenCandidates(rows(2));

            assertFew(recallService.recallPreview(SUBJECT_ID), 2);
        }

        @Test
        @DisplayName("🔴 3 就是那条界：3 条落 OK，R48 与 procedure_limited 都不触发")
        void threeIsTheBoundary() {
            stubHappyPath();
            givenCandidates(rows(3));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals("OK", result.getDispositionCode());
            assertTrue(result.getComparisonMethodAllowed());
            assertNull(result.getReviewRuleCode());
            assertFalse(result.getProcedureLimitedRequired());
            assertTrue(result.getDispositionText().contains("召回 3 条"));
        }

        @Test
        @DisplayName("199 条不算截断")
        void justUnderTheLimitIsNotTruncated() {
            stubHappyPath();
            givenCandidates(rows(QlzgCaseMapper.RECALL_CANDIDATE_LIMIT - 1));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertFalse(result.getTruncated());
            assertEquals(QlzgCaseMapper.RECALL_CANDIDATE_LIMIT, result.getCandidateLimit());
            assertFalse(result.getDispositionText().contains("候选被截断"),
                    "实际是：" + result.getDispositionText());
        }

        @Test
        @DisplayName("🔴 正好 200 条就算截断（判据是 >=，不是 ==）")
        void exactlyTheLimitCountsAsTruncated() {
            stubHappyPath();
            givenCandidates(rows(QlzgCaseMapper.RECALL_CANDIDATE_LIMIT));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertTrue(result.getTruncated(),
                    "🔴 SQL 里的 LIMIT 就是 200，所以「正好 200 条」这个结果"
                            + "既可能是「一共就 200 条」也可能是「被截断了」——两者分不开，"
                            + "而分不开时必须按坏的那种说，宁可多提示一次");
            assertTrue(result.getDispositionText().contains("候选被截断"),
                    "实际是：" + result.getDispositionText());
            assertTrue(result.getDispositionText().contains("缩小辖区"),
                    "并且要给出下一步动作，实际是：" + result.getDispositionText());
        }

        /**
         * 🔴 FEW 的处置是「允许，但强制披露」，不是「不允许」：
         * 拒绝的后果是评估师把标的改成一个「有案例」的品类，或者干脆不用本平台。
         * 而 §11.2.5 的原文写的是「允许，但触发 R48（BLOCK 级）并置
         * {@code qlzg_project.procedure_limited = 1}」——
         * BLOCK 级复核规则的含义是「报告里必须有一段说清楚为什么只有两条」，不是「不许出报告」。
         */
        private void assertFew(QlzgCaseRecallResult result, int count) {
            assertEquals("FEW", result.getDispositionCode());
            assertEquals(count, result.getCandidateCount());
            assertTrue(result.getComparisonMethodAllowed());
            assertEquals("R48", result.getReviewRuleCode());
            assertTrue(result.getProcedureLimitedRequired());
            assertNull(result.getComparisonMethodBlockReason());
            assertTrue(result.getDispositionText().contains("不足 3 条"));
            assertTrue(result.getDispositionText().contains("限制程序"));
        }
    }

    // ==================== R32 预选警示：D4④ 的改判落点 ====================

    @Nested
    @DisplayName("🔴 R32 预选警示：挂在召回面板的每条候选上，而不是打在导入行上")
    class ReviewWarnings {

        @Test
        @DisplayName("🔴 相差 400 天（就是 D4④ 那一条）→ 挂一条 R32 警示，文案里含【天数与阈值】两个原始数值")
        void aCaseFourHundredDaysAwayCarriesTheR32Warning() {
            stubHappyPath();
            givenCandidates(List.of(dated(1L, BASE_DATE.minusDays(400))));

            QlzgCaseRecallResult.ScoredCandidate candidate =
                    onlyCandidate(recallService.recallPreview(SUBJECT_ID));

            assertEquals(400L, candidate.getDealDateDiffDays());
            assertEquals(1, candidate.getReviewWarnings().size());
            QlzgCaseRecallResult.ReviewWarning warning = candidate.getReviewWarnings().get(0);
            assertEquals("R32", warning.getRuleCode());
            // 🔴 §11.9.1 纪律 3 要求 hit_detail 含原始数值与阈值，理由是
            //    「评估师看不到依据就不会信任规则引擎，转而要求关掉它」。
            //    预选警示是同一件事的前半段，没有理由降低标准 —— 所以两个数都写死在这里断言，
            //    不引用 R32_MAX_DAYS_DEFAULT（引用它就变成自己跟自己比了）
            assertTrue(warning.getText().contains("400 天"), "实际是：" + warning.getText());
            assertTrue(warning.getText().contains("365 天"), "阈值也要在文案里，实际是：" + warning.getText());
            assertTrue(warning.getText().contains("WARN"),
                    "严重级要说出来：它是 WARN 不是 BLOCK，选它不会拦下定稿。实际是：" + warning.getText());
            // 🔴 后半句钉的是「照抄 R32 的 fix_hint」这件事本身：脚本 07 里那一行的 fix_hint 是
            //    「优先换更近的案例；确需保留则做时点修正并在修正说明里写明修正依据与幅度。」
            //    两处必须是同一句话，否则评估师会以为召回面板那条与复核那条是两件事。
            //    ⚠️ 这个断言【刻意不】去解析脚本比字符串：那会把本用例变成
            //    QlzgSeedRulePinTest 的副本，而 fix_hint 是给人读的散文、不是判据，
            //    钉它会让「改一个标点」红一片 —— 下一条就会被删掉。
            assertTrue(warning.getText().contains("优先换更近的案例"),
                    "预选阶段最该说的第一步是「换一条」——此刻他还挑得动，"
                            + "等到成稿复核才说这句话，案例已经引用进正文了。实际是：" + warning.getText());
            assertTrue(warning.getText().contains("时点修正"),
                    "要给出下一步动作，而不只是说「有问题」。实际是：" + warning.getText());
        }

        @Test
        @DisplayName("🔴 刀锋：刚好 365 天【不】挂（R32 的 expr 是 <=），366 天挂")
        void theThresholdIsStrictlyGreaterThan() {
            stubHappyPath();
            // 🔴 手算：基准日 2026-06-30，2025-06-30 刚好 365 天（2026 不是闰年），2025-06-29 是 366 天
            givenCandidateOrders(List.of(
                    List.of(dated(1L, LocalDate.of(2025, 6, 30))),
                    List.of(dated(1L, LocalDate.of(2025, 6, 29)))));

            QlzgCaseRecallResult.ScoredCandidate onTheLine =
                    onlyCandidate(recallService.recallPreview(SUBJECT_ID));
            assertEquals(365L, onTheLine.getDealDateDiffDays());
            assertTrue(onTheLine.getReviewWarnings().isEmpty(),
                    "R32 的 expr 是「cases.maxDealDateDiffDays <= p.maxDays」，等号那一边是【通过】。"
                            + "用 >= 判的话，一条完全合规的案例会带着警示出现，"
                            + "而评估师学会忽略警示之后，真该看的那条也就一起被忽略了");

            QlzgCaseRecallResult.ScoredCandidate over =
                    onlyCandidate(recallService.recallPreview(SUBJECT_ID));
            assertEquals(366L, over.getDealDateDiffDays());
            assertEquals(1, over.getReviewWarnings().size(), "实际警示：" + over.getReviewWarnings());
        }

        @Test
        @DisplayName("🔴 晚于基准日也一样挂：漏了绝对值的话这批案例会静默不告警，而它们恰恰是修正幅度最大的")
        void aCaseAfterTheBaseDateIsWarnedToo() {
            stubHappyPath();
            givenCandidates(List.of(dated(1L, BASE_DATE.plusDays(400))));

            QlzgCaseRecallResult.ScoredCandidate candidate =
                    onlyCandidate(recallService.recallPreview(SUBJECT_ID));

            assertEquals(400L, candidate.getDealDateDiffDays());
            assertEquals(1, candidate.getReviewWarnings().size(),
                    "🔴 不取绝对值的话这里是 -400，而 -400 <= 365 成立 → 一条不挂。"
                            + "这条 bug 在打分那边已经被 QlzgCaseScorerTest 钉过一次，"
                            + "这里是同一个坑的第二个出口。实际警示：" + candidate.getReviewWarnings());
        }

        @Test
        @DisplayName("🔴 没有成交日期 → 【不】挂警示、dealDateDiffDays 为 null：判不了的事不要装作判了")
        void aCaseWithoutATransactionDateIsNotWarned() {
            stubHappyPath();
            givenCandidates(List.of(dated(1L, null)));

            QlzgCaseRecallResult.ScoredCandidate candidate =
                    onlyCandidate(recallService.recallPreview(SUBJECT_ID));

            assertNull(candidate.getDealDateDiffDays());
            assertTrue(candidate.getReviewWarnings().isEmpty(),
                    "🔴 打分明细里已经有一句「这条案例没有成交日期，时点差没法算」，"
                            + "再挂一条同义的警示是噪音；而 R32 那时也确实判不了 —— "
                            + "它的 expr 读 cases.maxDealDateDiffDays，这个事实根本不存在。"
                            + "实际警示：" + candidate.getReviewWarnings());
        }

        @Test
        @DisplayName("🔴 逐条判而不是整体判；且 reviewWarnings 恒为【空列表】不是 null")
        void theWarningIsPerCandidateAndTheListIsNeverNull() {
            stubHappyPath();
            givenCandidates(List.of(
                    dated(1L, LocalDate.of(2026, 4, 1)),
                    dated(2L, BASE_DATE.minusDays(400)),
                    dated(3L, LocalDate.of(2026, 1, 1))));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals(3, result.getCandidateCount());
            for (QlzgCaseRecallResult.ScoredCandidate candidate : result.getCandidates()) {
                assertNotNull(candidate.getReviewWarnings(),
                        "🔴 恒非 null：前端不该为它写 null 判断。「没有警示」与「还没算」"
                                + "在界面上必须是同一件事 —— 空列表");
                long id = candidate.getCaseRow().getId();
                assertEquals(id == 2L ? 1 : 0, candidate.getReviewWarnings().size(),
                        "案例 " + id + " 的警示条数不对。整体判（取三条里的最大天数）"
                                + "会让三条全挂上同一条警示，而评估师要的是【哪一条】有问题");
            }
        }

        @Test
        @DisplayName("🔴 挂了警示的案例【仍然在候选里】，处置档也不变：预选警示不是过滤")
        void aWarnedCaseIsStillACandidate() {
            stubHappyPath();
            givenCandidates(List.of(
                    dated(1L, LocalDate.of(2026, 4, 1)),
                    dated(2L, BASE_DATE.minusDays(400)),
                    dated(3L, LocalDate.of(2026, 1, 1))));

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            // 名次与顺序是 Order 那组的职责，这里只钉「它还在、它有名次」
            assertEquals(List.of(1L, 2L, 3L), ids(result).stream().sorted().toList());
            QlzgCaseRecallResult.ScoredCandidate warned = candidateOf(result, 2L);
            assertNotNull(warned.getRank(), "挂了警示的候选照样要有名次");
            assertEquals(1, warned.getReviewWarnings().size());

            // 🔴 §4.7 优先级 5：建议性文件永不升级成强制性拦截。R32 的法域是 EXPERT_GUIDE，
            //    「1 年」是行业惯例不是法条（脚本 07 自己的注释就这么写着），
            //    超期案例做时点修正后【仍可用】。所以三条就是 OK，R48 不触发、
            //    procedure_limited 不置位 —— 警示说的是「选它要多做一步」，不是「不许选」
            assertEquals("OK", result.getDispositionCode());
            assertTrue(result.getComparisonMethodAllowed());
            assertNull(result.getReviewRuleCode());
            assertFalse(result.getProcedureLimitedRequired());
        }

        private QlzgCaseRecallResult.ScoredCandidate onlyCandidate(QlzgCaseRecallResult result) {
            assertEquals(1, result.getCandidates().size(), "这一组用例都只给一条候选");
            return result.getCandidates().get(0);
        }

        private QlzgCaseRecallResult.ScoredCandidate candidateOf(QlzgCaseRecallResult result, long caseId) {
            for (QlzgCaseRecallResult.ScoredCandidate candidate : result.getCandidates()) {
                if (candidate.getCaseRow().getId() == caseId) {
                    return candidate;
                }
            }
            throw new AssertionError("候选里没有案例 " + caseId + "，实际有 " + ids(result));
        }
    }

    // ==================== 六层的实际状态与「标的还缺什么」 ====================

    @Nested
    @DisplayName("layers[].applied 与 missingFacts：这两份清单是评估师唯一的行动指引")
    class LayerStatus {

        @Test
        @DisplayName("标的属性齐全时六层全部 applied，missingFacts 为空")
        void everyLayerIsAppliedWhenTheSubjectIsComplete() {
            stubHappyPath();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            assertEquals(List.of(1, 2, 3, 4, 5, 6), appliedLayers(result));
            assertTrue(result.getMissingFacts().isEmpty(), "实际是：" + result.getMissingFacts());
            assertEquals(6, result.getLayers().size());
            // 🔴 第 1 层的 field 是【事实键】district_code，而 SQL 里真正当硬过滤用的是 city_code。
            //    §11.2.1 把辖区列在第 1 层且 hard=true，而 §11.2.4 又有一项「辖区相同 +20」——
            //    两者不能同时成立：辖区一旦成了硬过滤，+20 就恒满分，
            //    一个恒满分的项不是打分项，它还会占掉 total_max 里的 20 分、
            //    把其余每一项的相对权重都压扁。实现选的是「城市硬过滤 + 区县打分」，
            //    所以这一层的 applied 说的是【标的填了辖区】，不是【SQL 拼了辖区谓词】。
            assertEquals("district_code", result.getLayers().get(0).getField());
            assertEquals(List.of(1, 2, 3), hardLayers(result),
                    "配置里 hard=true 的只有前三层，而这个 hard 只是文档——"
                            + "前三层的硬过滤写死在 selectRecallCandidates 的 SQL 里");
        }

        @Test
        @DisplayName("🔴 阈值缺失的软层 applied 为 false，且【不抛】：脏配置不该让面板打不开")
        void aSoftLayerWithoutItsThresholdIsNotAppliedAndNeverThrows() {
            givenSubject(attrs());
            givenProject(BASE_DATE);
            givenCategory();
            givenConfig(List.of(
                    layer(4, "building_area", "BETWEEN_RATIO"),
                    layer(5, "transaction_date", "GE_MONTHS_BEFORE_BASE"),
                    layer(6, "geo_location", "ST_DISTANCE_SPHERE"),
                    layer(7, "community_name", "认不出来的算子")), seedWeights());
            givenMethodCodes();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            // 🔴 三个软层的阈值键都没配（ratio / months / meters 全空）→ 一律 applied=false。
            //    这里【刻意不抛】：抛出去的话整个召回面板打不开，
            //    而配错一个阈值的正确处置是「这一层不生效」+ 品类解析器那边报错，
            //    不是「评估师连案例都看不到」。
            assertEquals(List.of(), appliedLayers(result));
            assertEquals(4, result.getLayers().size(), "认不出算子的那一层也要出现在清单里");
            assertNull(result.getLayers().get(3).getOpDescription(), "认不出的算子没有中文名");
            assertNull(result.getLayers().get(0).getThreshold(), "BETWEEN_RATIO 没配 ratio → 阈值为空");
        }

        @Test
        @DisplayName("🔴 missingFacts 只列【标的侧有的】键：成交日期 / 做低已还原 / 已核实 / 来源类型四个不列")
        void missingFactsExcludesTheCaseSideOnlyKeys() {
            givenSubject(attrs());
            givenProject(BASE_DATE);
            givenCategory();
            // 打分表里含四个只在案例侧存在的事实键，而标的侧压根没有它们
            givenConfig(seedLayers(), List.of(
                    item("DATE_DIFF", "时点差", "transaction_date", tier("LE_DAYS", 90, "20")),
                    item("PRICE_RESTORED", "做低已还原", "price_restored", tier("NOT_NULL", null, "5")),
                    item("IS_VERIFIED", "已核实", "is_verified", tier("TRUE", null, "10")),
                    item("SOURCE_QUALITY", "来源可靠", "source_type", tier("IN", List.of("API"), "8"))));
            givenMethodCodes();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            // 🔴 把它们算进「标的缺的事实」的话，召回面板上会一直挂着四条
            //    评估师【永远补不了】的提示，而一份消不掉的清单和没有清单一样没用 ——
            //    评估师会学会直接忽略整份清单，连带忽略掉那几条他真的能补的。
            assertTrue(result.getMissingFacts().isEmpty(), "实际是：" + result.getMissingFacts());
        }

        @Test
        @DisplayName("🔴 missingFacts 的文案优先取打分项里配置的 label（机构自己的措辞）")
        void missingFactsPrefersTheConfiguredLabel() {
            Map<String, Object> attrs = attrs();
            attrs.remove("district_code");
            givenSubject(attrs);
            givenProject(BASE_DATE);
            givenCategory();
            givenConfig(seedLayers(),
                    List.of(item("SAME_DISTRICT", "同辖区", "district_code", tier("EQ", null, "20"))));
            givenMethodCodes();
            givenCandidates(List.of());

            assertEquals(List.of("同辖区"), recallService.recallPreview(SUBJECT_ID).getMissingFacts());
        }

        @Test
        @DisplayName("没有对应打分项时退回 QlzgCaseRecallFacts.labelOf 的内置名")
        void missingFactsFallsBackToTheBuiltInLabel() {
            Map<String, Object> attrs = attrs();
            attrs.remove("district_code");
            givenSubject(attrs);
            givenProject(BASE_DATE);
            givenCategory();
            // 打分表里【没有】辖区这一项，但召回第 1 层用到它 → 仍然要列出来
            givenConfig(seedLayers(), List.of(sameCityItem()));
            givenMethodCodes();
            givenCandidates(List.of());

            assertEquals(List.of("区县"), recallService.recallPreview(SUBJECT_ID).getMissingFacts());
        }

        @Test
        @DisplayName("🔴 missingFacts 的顺序是确定的：先按打分表的数组顺序，再按召回层的顺序")
        void missingFactsHasADeterministicOrder() {
            Map<String, Object> attrs = new HashMap<>();
            attrs.put("city_code", "330100");
            givenSubject(attrs);
            givenProject(BASE_DATE);
            givenCategory();
            givenConfig(seedLayers(), List.of(
                    item("SAME_DECORATION", "装修", "decoration", tier("EQ", null, "5")),
                    item("SAME_ORIENTATION", "朝向", "orientation", tier("EQ", null, "5")),
                    item("DISTANCE", "距离", "geo_location", tier("LE_METERS", 1000, "15")),
                    item("SAME_RIGHT_TYPE", "权利性质", "right_type", tier("EQ", null, "10"))));
            givenMethodCodes();
            givenCandidates(List.of());

            // 🔴 用 HashSet 的话这份清单每次刷新都可能换一个顺序，
            //    而评估师是按位置记「第一条要补什么」的。
            //    期望顺序 = 打分表顺序（装修、朝向、距离、权利性质）
            //             + 层顺序里剩下的（第 1 层 district_code、第 2 层 usage、
            //               第 4 层 building_area；第 6 层 geo_location 已在打分表里出现过，
            //               第 5 层 transaction_date 不是标的侧的键，city_code 已填）
            // ⚠️ 「建筑面积」这一条是第一版漏掉的：它只出现在召回层、不在打分表里，
            //    所以没有配置 label，退回 labelOf 的内置名。漏掉它时用例照样跑得动，
            //    只是断言恒红 —— 而红的原因看着像「顺序算法错了」，实际是清单少算了一项。
            assertEquals(List.of("装修", "朝向", "距离", "权利性质", "区县", "用途", "建筑面积"),
                    recallService.recallPreview(SUBJECT_ID).getMissingFacts());
        }

        @Test
        @DisplayName("🔴 楼层段推不出来时它要进 missingFacts（键【整个不存在】，不是值为 null）")
        void anUnresolvableFloorBandCountsAsAMissingFact() {
            Map<String, Object> unresolvable = attrs();
            unresolvable.put("floor_no", 6);
            unresolvable.remove("total_floor");
            givenSubject(unresolvable);
            givenProject(BASE_DATE);
            givenCategory();
            givenConfig(seedLayers(),
                    List.of(item("SAME_FLOOR_BAND", "楼层段", "floor_band", tier("EQ", null, "5"))));
            givenMethodCodes();
            givenCandidates(List.of());

            assertTrue(recallService.recallPreview(SUBJECT_ID).getMissingFacts().contains("楼层段"),
                    "🔴 只填了所在层、没填总层数 → 段推不出 → 键【整个不存在】，"
                            + "所以它算「标的缺的事实」。这与「键存在但值为 null」是两种状态，"
                            + "后者在 score_detail 里的原因是「填了但推不出段」，"
                            + "指向的修复动作是改填写格式，不是补填");
        }

        @Test
        @DisplayName("🔴 totalMax 是打分器【自己算】的派生值，不读品类 JSON 里那个 total_max")
        void totalMaxIsDerivedNotRead() {
            stubHappyPath();
            givenCandidates(List.of());

            QlzgCaseRecallResult result = recallService.recallPreview(SUBJECT_ID);

            // 20（同城）+ 40（同小区）= 60，而夹具里那份 JSON 的 total_max 被刻意写成 9999
            assertEquals(0, new BigDecimal("60").compareTo(result.getTotalMax()),
                    "🔴 库里 total_max 曾经写着 165 而逐档求和是 158（脚本 12 已改对），"
                            + "但打分器仍然自己算 —— 因为「改对了」只在没人再改的前提下成立");
        }
    }

    // ==================== 桩与夹具 ====================

    /** 一路走通的桩：标的、项目、品类、配置、方法码都给上，只留候选集由用例自己给 */
    private void stubHappyPath() {
        stubHappyPath(seedWeights());
    }

    private void stubHappyPath(List<QlzgCaseScoreWeights.Item> items) {
        // 🔴 必须显式传一个空数组：写成 stubHappyPath(items) 会【精确匹配】回本方法
        //    （单参那个重载比可变参那个更具体），于是变成无限递归，
        //    跑起来是 StackOverflowError —— 而报错栈里全是本方法，看着像打分器炸了
        stubHappyPath(items, new String[0]);
    }

    /**
     * 🔴 禁用的方法码要在<b>这一个</b>桩里一次给完，不能先 {@code stubHappyPath()} 再补一次
     * {@code givenMethodCodes(...)}
     *
     * <p>{@code STRICT_STUBS} 下，后一次 {@code when(...)} 会把前一次那个还没被调用过的桩
     * 覆盖掉，而它算「没用上的桩」，整个用例以 {@code UnnecessaryStubbingException} 收尾 ——
     * 报错指向桩、不指向断言，排查的人会去改断言。见类注释。
     */
    private void stubHappyPath(List<QlzgCaseScoreWeights.Item> items, String... forbiddenMethodCodes) {
        givenSubject(attrs());
        givenProject(BASE_DATE);
        givenCategory();
        givenConfig(seedLayers(), items);
        givenMethodCodes(forbiddenMethodCodes);
    }

    private void givenSubject(Map<String, Object> attrs) {
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject(attrs));
    }

    private void givenProject(LocalDate baseDate) {
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project(baseDate));
    }

    private void givenCategory() {
        QlzgCategoryDO category = new QlzgCategoryDO();
        category.setCategoryCode(CATEGORY_CODE);
        category.setCaseKind(CASE_KIND);
        when(categoryService.getVisibleCategory(CATEGORY_CODE)).thenReturn(category);
    }

    private void givenConfig(List<QlzgCaseRecallLayer> layers, List<QlzgCaseScoreWeights.Item> items) {
        when(categoryService.getCaseRecallLayers(CATEGORY_CODE)).thenReturn(new ArrayList<>(layers));
        QlzgCaseScoreWeights weights = new QlzgCaseScoreWeights();
        weights.setItems(new ArrayList<>(items));
        // 🔴 刻意写一个【错】的 total_max：打分器必须自己算，读这个数就说明它被改坏了
        weights.setTotalMax(new BigDecimal("9999"));
        when(categoryService.getCaseScoreWeights(CATEGORY_CODE)).thenReturn(weights);
    }

    private void givenMethodCodes(String... forbidden) {
        QlzgMethodCodes methodCodes = new QlzgMethodCodes();
        // 🔴 allowed 的内容对本类的断言无关（它们只用 forbidden），但**不能随手写一个
        //    不存在的方法码**：这里原先写着 "COST_APPROACH"，而 24 个方法码里成本法叫
        //    COST（§8.5 / 脚本 06:457 的 allowed）。一个假码在测试里不会失败，
        //    它只会让下一个照着抄的人以为 COST_APPROACH 是真的，
        //    然后把它写进品类配置 —— 那时方法选择器里会多出一个点了就报
        //    「没有这个方法的实现」的选项
        methodCodes.setAllowed(new ArrayList<>(List.of(
                QlzgValuationMethodEnum.MARKET_COMPARISON.getCode(),
                QlzgValuationMethodEnum.COST.getCode())));
        methodCodes.setForbidden(new ArrayList<>(List.of(forbidden)));
        when(categoryService.getMethodCodes(CATEGORY_CODE)).thenReturn(methodCodes);
    }

    private void givenCandidates(List<QlzgCaseDO> rows) {
        givenCandidateOrders(List.of(rows));
    }

    /**
     * 🔴 一个桩、按调用次序弹出多份候选集
     *
     * <p>「两种输入顺序都要留同一条」这类用例需要调 {@code recallPreview} 两次以上，
     * 而在 {@code STRICT_STUBS} 下对同一个方法打第二次桩会让第一次那个变成
     * 「没用上的桩」，整个用例以 {@code UnnecessaryStubbingException} 收尾 ——
     * 而报错指向桩、不指向断言，排查的人会去改断言。
     */
    private void givenCandidateOrders(List<List<QlzgCaseDO>> orders) {
        AtomicInteger cursor = new AtomicInteger();
        when(caseMapper.selectRecallCandidates(any(), any(), any(), any(), any(), anyInt()))
                .thenAnswer(invocation -> {
                    int index = cursor.getAndIncrement();
                    assertTrue(index < orders.size(),
                            "候选集只准备了 " + orders.size() + " 份，却被调用了 " + (index + 1) + " 次");
                    return new ArrayList<>(orders.get(index));
                });
    }

    private static QlzgSubjectDO subject(Map<String, Object> attrs) {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName("万科城市花园 3 幢 1 单元 602 室");
        subject.setAttrs(attrs);
        return subject;
    }

    private static QlzgProjectDO project(LocalDate baseDate) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setProjectNo("QLZG-2026-0001");
        project.setProjectName("万科城市花园 3 幢 1 单元 602 室抵押评估");
        project.setCategoryCode(CATEGORY_CODE);
        project.setBaseDate(baseDate);
        return project;
    }

    /** 标的属性齐全的一份（缺 district_code 之类的形状由各用例自己改） */
    private static Map<String, Object> attrs() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("community_name", "万科城市花园");
        attrs.put("city_code", "330100");
        attrs.put("district_code", "330106");
        attrs.put("usage", "住宅");
        attrs.put("right_type", "出让");
        attrs.put("building_area", new BigDecimal("100.00"));
        attrs.put("geo_location", Map.of("lng", 120.0D, "lat", 30.0D));
        attrs.put("orientation", "南");
        attrs.put("decoration", "精装");
        attrs.put("floor_no", 6);
        attrs.put("total_floor", 18);
        return attrs;
    }

    /** §11.2.1 的六层，逐字对着脚本 06 第 603–616 行搬 */
    private static List<QlzgCaseRecallLayer> seedLayers() {
        return new ArrayList<>(List.of(
                layer(1, "district_code", "EQ"),
                layer(2, "usage", "EQ"),
                layer(3, "right_type", "EQ"),
                ratioLayer(4, "building_area", "BETWEEN_RATIO", new BigDecimal("0.30")),
                monthsLayer(5, "transaction_date", "GE_MONTHS_BEFORE_BASE", 12),
                metersLayer(6, "geo_location", "ST_DISTANCE_SPHERE", 3000)));
    }

    /** 打分表只挑两项：够算名次就行，十二项的逐档行为由 QlzgCaseScorerTest 覆盖 */
    private static List<QlzgCaseScoreWeights.Item> seedWeights() {
        return new ArrayList<>(List.of(sameCityItem(), sameCommunityItem()));
    }

    /** 排序类用例要的权重：所有案例同分，于是名次完全由后两个键决定 */
    private static List<QlzgCaseScoreWeights.Item> sameCityItems() {
        return new ArrayList<>(List.of(sameCityItem()));
    }

    private static QlzgCaseScoreWeights.Item sameCityItem() {
        return item("SAME_CITY", "同城", "city_code", tier("EQ", null, "20"));
    }

    private static QlzgCaseScoreWeights.Item sameCommunityItem() {
        return item("SAME_COMMUNITY", "同小区", "community_name", tier("EQ", null, "40"));
    }

    private static QlzgCaseRecallLayer layer(Integer number, String field, String op) {
        return build(number, field, op, null, null, null);
    }

    private static QlzgCaseRecallLayer ratioLayer(Integer number, String field, String op, BigDecimal ratio) {
        return build(number, field, op, ratio, null, null);
    }

    private static QlzgCaseRecallLayer monthsLayer(Integer number, String field, String op, Integer months) {
        return build(number, field, op, null, months, null);
    }

    private static QlzgCaseRecallLayer metersLayer(Integer number, String field, String op, Integer meters) {
        return build(number, field, op, null, null, meters);
    }

    private static QlzgCaseRecallLayer build(Integer number, String field, String op,
                                             BigDecimal ratio, Integer months, Integer meters) {
        QlzgCaseRecallLayer layer = new QlzgCaseRecallLayer();
        layer.setLayer(number);
        layer.setField(field);
        layer.setOp(op);
        layer.setHard(number != null && number <= 3);
        layer.setRatio(ratio);
        layer.setMonths(months);
        layer.setMeters(meters);
        layer.setNote("第 " + number + " 层");
        return layer;
    }

    private static QlzgCaseScoreWeights.Item item(String code, String label, String field,
                                                  QlzgCaseScoreWeights.Tier... tiers) {
        QlzgCaseScoreWeights.Item item = new QlzgCaseScoreWeights.Item();
        item.setCode(code);
        item.setLabel(label);
        item.setField(field);
        item.setTiers(new ArrayList<>(List.of(tiers)));
        return item;
    }

    private static QlzgCaseScoreWeights.Tier tier(String when, Object value, String score) {
        QlzgCaseScoreWeights.Tier tier = new QlzgCaseScoreWeights.Tier();
        tier.setWhen(when);
        tier.setValue(value);
        tier.setScore(new BigDecimal(score));
        return tier;
    }

    private static QlzgCaseDO row(Long id, String fingerprint) {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setId(id);
        row.setFingerprint(fingerprint);
        row.setCaseKind(CASE_KIND);
        row.setCityCode("330100");
        row.setDistrictCode("330106");
        row.setPurpose("住宅");
        row.setRightType("出让");
        row.setTenantId(TENANT_ID);
        row.setCommunityName("别的小区");
        row.setLocation(Map.of("lng", 120.0D, "lat", 30.005D));
        row.setTransactionDate(LocalDate.of(2026, 4, 1));
        row.setTransactionPrice(new BigDecimal("3800000"));
        row.setBuildingArea(new BigDecimal("100.00"));
        row.setIsVerified(0);
        row.setSourceType("MANUAL");
        return row;
    }

    private static QlzgCaseDO dated(Long id, LocalDate transactionDate) {
        QlzgCaseDO row = row(id, "FP-" + id);
        row.setTransactionDate(transactionDate);
        return row;
    }

    private static QlzgCaseDO verified(QlzgCaseDO row) {
        row.setIsVerified(QlzgCaseDO.VERIFIED_YES);
        return row;
    }

    /** 共享库的行：{@code tenant_id IS NULL}，见 {@code QlzgCaseDO#shared()} */
    private static QlzgCaseDO shared(QlzgCaseDO row) {
        row.setTenantId(null);
        return row;
    }

    private static QlzgCaseDO privateRow(QlzgCaseDO row) {
        row.setTenantId(TENANT_ID);
        return row;
    }

    private static List<QlzgCaseDO> rows(int count) {
        List<QlzgCaseDO> rows = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            rows.add(row((long) index + 1, "FP-" + index));
        }
        return rows;
    }

    private static List<Long> ids(QlzgCaseRecallResult result) {
        return result.getCandidates().stream().map(candidate -> candidate.getCaseRow().getId()).toList();
    }

    private static List<Long> ids(List<QlzgCaseDO> rows) {
        return rows.stream().map(QlzgCaseDO::getId).toList();
    }

    private static List<Integer> ranks(QlzgCaseRecallResult result) {
        return result.getCandidates().stream()
                .map(QlzgCaseRecallResult.ScoredCandidate::getRank).toList();
    }

    private static List<Integer> appliedLayers(QlzgCaseRecallResult result) {
        return result.getLayers().stream()
                .filter(layer -> Boolean.TRUE.equals(layer.getApplied()))
                .map(QlzgCaseRecallResult.LayerStatus::getLayer)
                .toList();
    }

    private static List<Integer> hardLayers(QlzgCaseRecallResult result) {
        return result.getLayers().stream()
                .filter(layer -> Boolean.TRUE.equals(layer.getHard()))
                .map(QlzgCaseRecallResult.LayerStatus::getLayer)
                .toList();
    }

    /**
     * 🔴 断错误码而<b>不只</b>断文案片段
     *
     * <p>{@code assertServiceException} 比的是<b>格式化后的整句</b>，
     * 而这些文案刻意写得很长（要能独立回答「为什么」），
     * 改一个标点就让用例变红，红得毫无信息量。
     * 所以这里断两件事：错误码必须<b>逐字相等</b>（它是前端的分派依据），
     * 文案里必须<b>含</b>那一句关键的话（它是给人看的）。
     */
    private static void assertRejected(Runnable action, ErrorCode errorCode, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "（" + errorCode.getMsg() + "），实际文案：" + ex.getMessage());
        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

}
