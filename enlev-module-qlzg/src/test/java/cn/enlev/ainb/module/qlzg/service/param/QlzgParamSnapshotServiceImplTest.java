package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotChangeReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseAdjustmentDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.param.QlzgParamSnapshotService.FreezeCommand;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService.CreateCommand;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_ADJUSTMENT_AGGREGATE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_CONFIRM_ITEM_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_CONFIRM_MODIFY_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_CONFIRM_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_SNAPSHOT_NOT_EXISTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgParamSnapshotServiceImpl} 的单测 —— 口径冻结与「冻结后再改」
 *
 * <h3>🔴 本类钉的是<b>四条会在几年后才暴露</b>的纪律，它们都不会当场报错</h3>
 * <ol>
 *   <li><b>溯源先写、快照后写</b>（{@link Freeze#provenanceIsWrittenBeforeTheSnapshot()}）：
 *       反过来的唯一后果是 {@code provenance_id} 为 NULL，而 NULL 是<b>合法</b>的，
 *       于是这个错<b>不会报</b> —— 三年后翻档案，值与依据都在，
 *       就是追不到 {@code locator} 里那句回退路径；</li>
 *   <li><b>未改动时冻【库里】的那一份值</b>（{@link Freeze#anUnmodifiedItemFreezesTheLibraryValue()}）：
 *       {@code 0.0550} 与 {@code 0.055} 是 {@code equals} 不等、{@code compareTo} 相等的两个值，
 *       而 D5 比的是 JSON 序列化哈希，标度差一位就红；</li>
 *   <li><b>值没变不算一次变更</b>（{@link Change#anUnchangedValueIsNotAChange()}）：
 *       误报「你改了口径请写理由」的代价是用户学会<b>随手编一个理由</b>，
 *       而一个编出来的理由比没有理由更坏 —— 它在档案里看着像真的。</li>
 *   <li><b>冻结成功后要把那批因素明细锁上</b>
 *       （{@link FactorDerived#aSuccessfulFreezeStampsTheRowsItJustAggregated()}）：
 *       {@code qlzg_case_adjustment.frozen_at} 全仓<b>只有这一个写入方</b>，
 *       少了它那一列恒为 NULL、{@code QlzgCaseAdjustmentDO} 那句「非空即不可变」永远不成立，
 *       录入侧的冻结闸<b>恒开</b> —— 评估师在报告定稿之后还能改纸上那张因素表里的任何一个数，
 *       改完全程 200 无异常，而归档的 {@code input_snapshot} 与纸面从此对不上。
 *       🔴 这条是<b>实测发现的既有缺陷</b>（2026-11-08）：明细表建了、DO 的注释写了锁的语义、
 *       聚合也读了它，就是没有任何一处盖时间戳 —— 一道装成样子的闸比没装更坏，
 *       因为下一个人会以为档案有锁看着。</li>
 * </ol>
 *
 * <h3>🔴 这里<b>刻意不测</b>事务边界</h3>
 * {@code @Transactional} 在纯 Mockito 下不生效，「必需键没确认 → 整个测算回滚」
 * 这件事只能由 I3-c 的 {@code BaseDbUnitTest} / IT 用例钉。
 * 本类钉的是<b>抛了那个错</b>与<b>一行都没写</b>（{@code verifyNoInteractions}），
 * 后者是前者的可测替身：一个先写完再抛的实现，在这里就会红。
 *
 * @author 走进新时代
 */
public class QlzgParamSnapshotServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_A = 121L;
    private static final Long CALCULATION_ID = 7001L;
    private static final Long SUBJECT_ID = 900L;
    private static final Long PROJECT_ID = 800L;
    private static final Long PARAM_ID = 16L;
    private static final String KEY = "capitalization_rate";
    private static final String CATEGORY = "RESIDENTIAL_MORTGAGE";
    private static final String DISTRICT = "330106";
    private static final String LIBRARY_BASIS = "杭政函〔2024〕15号 附件 2 第 3 页";
    private static final String FALLBACK = "按辖区回退：330106 → 330100 命中";

    // ---------- 因素级聚合那组用例的夹具常量 ----------
    /** 五个修正步之一（🔴 键是 {@code adj_market_time}，不是 {@code adj_market}） */
    private static final String LOCATION_KEY = "adj_location";
    private static final Long LOCATION_PARAM_ID = 21L;
    /** 两个终选案例。默认名次是 55→1、66→2；{@code theJsonIsKeyedBySortNotByCaseId} 刻意对调 */
    private static final Long CASE_ONE = 55L;
    private static final Long CASE_TWO = 66L;
    /** 🔴 一个【没被终选】的案例：它的明细行不进本次算式、也不上本次的纸，所以不该被锁 */
    private static final Long CASE_THREE = 77L;
    private static final String DERIVED_BASIS = "演示数据，非真实市场统计（机构内部口径）";

    @InjectMocks
    private QlzgParamSnapshotServiceImpl snapshotService;

    @Mock
    private QlzgParamSnapshotMapper snapshotMapper;

    @Mock
    private QlzgParamMapper paramMapper;

    /**
     * 🔴 I6-a 之后打的是<b>Service</b> 不是 Mapper：溯源的写入口只有
     * {@code QlzgProvenanceService#create} 一个（校验 + 截断 + 落库都在它里面），
     * 而 {@code QlzgProvenanceMapper#insert} 是<b>不许</b>被业务方直接调的 ——
     * 那条纪律由 {@code QlzgProvenanceWritePathGuardTest} 扫源码钉着。
     * 所以这里继续 mock Mapper 的话，本类会在「Service 被绕过」这个方向上<b>恒绿</b>
     */
    @Mock
    private QlzgProvenanceService provenanceService;

    @Mock
    private QlzgCalculationMapper calculationMapper;

    @Mock
    private QlzgSubjectService subjectService;

    @Mock
    private QlzgProjectService projectService;

    @Mock
    private QlzgCategoryService categoryService;

    /**
     * 🔴 值<b>只读不写</b>：因素明细的写入口在录入页那一条 Service，
     * 本类只钉「冻结那一刻把它聚合进 {@code frozen_value_json}」这一段，
     * 外加冻结成功后给那批行盖上 {@code frozen_at} 锁（{@code markFrozen}）
     */
    @Mock
    private QlzgCaseAdjustmentMapper caseAdjustmentMapper;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== freeze ====================

    @Nested
    @DisplayName("冻结")
    class Freeze {

        @Test
        @DisplayName("🔴 没有测算编号就不冻：一条 calculation_id 为空的快照是一次没人负责的确认")
        void aFreezeWithoutCalculationIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);

            assertBadRequest(() -> snapshotService.freeze(
                            new FreezeCommand(null, null, SUBJECT_ID, Set.of(KEY), List.of(item(true)))),
                    "冻结口径必须绑定一次测算：没有测算的快照是一次没人负责的确认");
            // 🔴 这条 verify 是本用例的主要内容：DDL 上 calculation_id 是【可空】的，
            //    所以「先冻着、以后再绑」在库里是合法的，
            //    而它会让「这个标的当前确认过的口径是哪一套」有两个答案
            verifyNoInteractions(snapshotMapper, provenanceService, subjectService);
        }

        @Test
        @DisplayName("🔴 没有标的编号就不冻：取不到品类就无从校验提交上来的键")
        void aFreezeWithoutSubjectIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);

            assertBadRequest(() -> snapshotService.freeze(
                            new FreezeCommand(CALCULATION_ID, null, null, Set.of(KEY), List.of(item(true)))),
                    "冻结口径必须带标的编号：没有标的就取不到品类，"
                            + "于是无法校验提交上来的参数键还在不在清单里");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 空清单与空指令都被拒")
        void anEmptyFreezeIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);

            assertBadRequest(() -> snapshotService.freeze(null), "冻结指令不能为空");
            assertBadRequest(() -> snapshotService.freeze(
                            new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID, Set.of(KEY), List.of())),
                    "冻结口径至少要有一条参数");
            assertBadRequest(() -> snapshotService.freeze(
                            new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID, Set.of(KEY), null)),
                    "冻结口径至少要有一条参数");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴🔴 必需键没确认 → PARAM_CONFIRM_REQUIRED，且一行都不写")
        void anUnconfirmedRequiredKeyBlocksTheWholeFreeze() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY, "condition_rate_method");

            assertServiceException(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY, "condition_rate_method"),
                            List.of(item(true), unconfirmed("condition_rate_method")))),
                    PARAM_CONFIRM_REQUIRED, "condition_rate_method");
            // 🔴 这一条是本用例的主要内容：闸的价值全在「不确认就拿不到快照，
            //    没有快照测算就建不起来」。先写几条再抛的话，
            //    在事务不回滚的调用路径上（I3-c 若把 freeze 放在自己的事务之外）
            //    会留下半套口径，而它与「完整确认过的一套」在库里长得一模一样
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 confirmed=true 但 paramId 为空 = 确认了一个不存在的值，同样拦")
        void aConfirmedItemWithoutParamIdStillBlocks() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);

            assertServiceException(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY),
                            List.of(new QlzgParamConfirmItem(KEY, null, true,
                                    new BigDecimal("0.0650"), null, null, null, FALLBACK)))),
                    PARAM_CONFIRM_REQUIRED, KEY);
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 缺多个必需键时报出来的顺序是【字典序】，不随 JVM 变")
        void missingRequiredKeysAreReportedInSortedOrder() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY, "aaa_first", "mmm_mid", "zzz_last");

            // 🔴 必需键来自调用方的 Set。ImmutableCollections 的遍历顺序带一个
            //    每 JVM 一次的随机盐，所以「缺几个键时报哪几个、按什么顺序报」
            //    直接遍历的话会随启动变 —— 而这句话是要写进档案与日志的。
            //    提交上来的那一条【未确认】，于是四个必需键全缺，才看得出顺序
            assertServiceException(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of("zzz_last", "mmm_mid", KEY, "aaa_first"),
                            List.of(unconfirmed("zzz_last")))),
                    PARAM_CONFIRM_REQUIRED, "aaa_first、capitalization_rate、mmm_mid、zzz_last");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 提交上来的键不在品类清单里 → PARAM_CONFIRM_ITEM_UNKNOWN")
        void anUnknownKeyIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);

            assertServiceException(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(), List.of(new QlzgParamConfirmItem(
                                    "building_area", PARAM_ID, true, new BigDecimal("120"), null, null,
                                    null, null)))),
                    PARAM_CONFIRM_ITEM_UNKNOWN, "building_area", "西湖区某住宅");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 同一个键在一次确认里出现两次 → 拒（畸形请求，不给专门的错误码）")
        void aDuplicateKeyIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);

            assertBadRequest(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY), List.of(item(true), item(false)))),
                    "参数键「capitalization_rate」在一次确认里出现了两次");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 未确认且非必需的条目【不产生快照】，返回的编号是入参的子序列")
        void unconfirmedOptionalItemsProduceNoSnapshot() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY, "condition_rate_method");
            stubLibraryRow(libraryParam());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            List<Long> ids = snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(item(true), unconfirmed("condition_rate_method"))));

            assertEquals(List.of(5001L), ids);
            // 🔴 冻一条没确认的值进口径，比不冻更坏：
            //    它在档案里与确认过的行【长得一模一样】
            verify(snapshotMapper).insert(any(QlzgParamSnapshotDO.class));
        }

        @Test
        @DisplayName("🔴🔴 未改动时冻【库里】的那一份值，不是调用方回传的那一份")
        void anUnmodifiedItemFreezesTheLibraryValue() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            QlzgParamDO library = libraryParam();
            library.setValueNum(new BigDecimal("0.0550"));
            stubLibraryRow(library);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            // 🔴 前端把 0.0550 回传成 0.055 是【什么都没改】：
            //    BigDecimal#equals 连标度一起比，compareTo 不比。
            //    用 equals 判的话这里会走「已改动」分支 → 要求写理由 → 用户学会编理由；
            //    而即便判对了，冻【回传的】那一份也会让标度从 4 位变成 3 位 ——
            //    D5 比的是 JSON 序列化哈希，"0.055" 与 "0.0550" 是两个字符串
            QlzgParamConfirmItem roundTripped = new QlzgParamConfirmItem(KEY, PARAM_ID, true,
                    new BigDecimal("0.055"), null, null, null, FALLBACK);
            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(roundTripped)));

            QlzgParamSnapshotDO frozen = captureSnapshot();
            assertEquals(new BigDecimal("0.0550"), frozen.getFrozenValueNum(),
                    "标度必须与库里一致：0.0550 ≠ 0.055（equals 意义下）");
            assertEquals("0.0550", frozen.getFrozenValueNum().toPlainString());
            assertEquals(LIBRARY_BASIS, frozen.getBasis(), "未改动时依据原样冻结，不追加任何东西");
            assertFalse(frozen.getBasis().contains("【本次确认时的改动】"));
        }

        @Test
        @DisplayName("🔴 改动了却没写理由 → PARAM_CONFIRM_MODIFY_REASON_REQUIRED，且一行都不写")
        void aModifiedItemWithoutReasonIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            stubLibraryRow(libraryParam());

            QlzgParamConfirmItem modified = new QlzgParamConfirmItem(KEY, PARAM_ID, true,
                    new BigDecimal("0.0600"), null, null, "   ", FALLBACK);
            assertServiceException(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY), List.of(modified))),
                    PARAM_CONFIRM_MODIFY_REASON_REQUIRED, KEY, "0.0600");
            // 🔴 改动只落进口径快照、不回写参数库，所以这句理由是它【唯一】的留痕
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 改动了且写了理由 → 理由是【追加】进依据，不是替换掉原依据")
        void aModifiedItemAppendsItsReasonToTheLibraryBasis() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            stubLibraryRow(libraryParam());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            QlzgParamConfirmItem modified = new QlzgParamConfirmItem(KEY, PARAM_ID, true,
                    new BigDecimal("0.0600"), null, null, "独栋商业，按机构内部口径上调", FALLBACK);
            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(modified)));

            QlzgParamSnapshotDO frozen = captureSnapshot();
            String basis = frozen.getBasis();
            // 🔴 替换掉的话「这一条原本的依据是什么」就没了，
            //    而一次偏离要能被解释，靠的正是「原依据 + 为什么偏离它」两句都在
            assertTrue(basis.startsWith(LIBRARY_BASIS), basis);
            assertTrue(basis.contains("【本次确认时的改动】独栋商业，按机构内部口径上调"), basis);
            assertEquals(new BigDecimal("0.0600"), frozen.getFrozenValueNum());
        }

        @Test
        @DisplayName("🔴🔴 溯源【先】写、快照【后】写，且快照带上溯源编号")
        void provenanceIsWrittenBeforeTheSnapshot() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            stubLibraryRow(libraryParam());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(item(true))));

            // 🔴 顺序反了的唯一后果是 provenance_id 为 NULL，而 NULL 是【合法】的
            //    （DDL 可空），于是这个错【不会报】：三年后翻档案，值与依据都在，
            //    就是追不到 locator 里那句回退路径。
            //    而「先写快照、再补溯源、回填 provenance_id」这条路【不存在】——
            //    qlzg_provenance 不提供修改入口（PROVENANCE_IMMUTABLE）
            InOrder order = inOrder(provenanceService, snapshotMapper);
            order.verify(provenanceService).create(any(CreateCommand.class));
            order.verify(snapshotMapper).insert(any(QlzgParamSnapshotDO.class));
            assertEquals(4096L, captureSnapshot().getProvenanceId());
        }

        @Test
        @DisplayName("🔴 溯源行的 source_type=PARAM、source_id 是【参数库行】的编号、locator 带回退路径")
        void theProvenanceRowPointsAtTheLibraryRowAndCarriesTheFallbackPath() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            QlzgParamDO library = libraryParam();
            library.setBasisFileId(1024L);
            stubLibraryRow(library);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(item(true))));

            CreateCommand provenance = captureProvenance();
            // 🔴 CreateCommand 收的是【枚举】不是字符串（内部写入方拼错类型要在编译期就过不去），
            //    所以这里直接比枚举，不再走 .getType()
            assertEquals(QlzgProvenanceSourceTypeEnum.PARAM, provenance.getSourceType());
            assertEquals(PARAM_ID, provenance.getSourceId());
            assertNull(provenance.getReportId(), "I3 期报告还不存在，I4 由 bindReport 回填");
            assertEquals(1024L, provenance.getSnapshotFileId(),
                    "basis_file_id 就是「原文快照文件」，溯源面板要能点开看的那一份");
            // 🔴 locator 的前半段【一律由服务端拼】：它是「用了哪一行参数」的可读版本，
            //    与 source_id 是同一个事实的两种表述，两者不一致的话三年后没人知道该信哪个
            assertTrue(provenance.getLocator().startsWith("参数库 #16：品类=" + CATEGORY
                    + " 辖区=" + DISTRICT), provenance.getLocator());
            assertTrue(provenance.getLocator().endsWith("；" + FALLBACK), provenance.getLocator());
            assertNotNull(provenance.getSnapshotAt());
            // 🔴 刻意【不】设 attribution：那一列绑在 qlzg_case_source.attribution_required
            //    （案例数据源要求的署名文本 → 闸 G-10 / R47）上，语义不同。
            //    混填的后果是 I6 的溯源面板给一条 PARAM 行渲染出一句谁也没要求过的署名
            assertNull(provenance.getAttribution());
        }

        @Test
        @DisplayName("🔴 snapshot_text 让这一行【不 join 任何表】就能自证（法第 29 条：指针会失效，快照不会）")
        void theSnapshotTextSelfProvesWithoutAnyJoin() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            QlzgParamDO library = libraryParam();
            library.setPublishedBy("杭州市人民政府");
            library.setUnit("%");
            library.setEffectiveFrom(LocalDate.of(2024, 1, 1));
            library.setEffectiveUntil(QlzgParamDO.EFFECTIVE_UNTIL_FOREVER);
            stubLibraryRow(library);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(item(true))));

            String text = captureProvenance().getSnapshotText();
            // 🔴 source_id 指着的那行参数将来会被停用、被改、甚至被逻辑删除，
            //    所以值、单位、来源类型、发布机关、生效期、依据都要落成文本
            assertTrue(text.contains("杭州市住宅资本化率（capitalization_rate）=0.0550 %"), text);
            assertTrue(text.contains("来源类型：GOVERNMENT"), text);
            assertTrue(text.contains("发布机关：杭州市人民政府"), text);
            assertTrue(text.contains("生效期：2024-01-01 至 9999-12-31"), text);
            assertTrue(text.contains("取值依据：" + LIBRARY_BASIS), text);
        }

        @Test
        @DisplayName("🔴 一次冻结的几十条快照共用【同一个】frozenAt")
        void oneFreezeSharesOneTimestamp() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY, "condition_rate_method");
            QlzgParamDO first = libraryParam();
            QlzgParamDO second = libraryParam();
            second.setId(17L);
            second.setParamKey("condition_rate_method");
            second.setParamName("成新率方法");
            second.setValueNum(null);
            second.setValueStr("OBSERVE");
            when(paramMapper.selectVisibleById(TENANT_A, PARAM_ID)).thenReturn(first);
            when(paramMapper.selectVisibleById(TENANT_A, 17L)).thenReturn(second);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L, 5002L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID, Set.of(KEY),
                    List.of(item(true), new QlzgParamConfirmItem("condition_rate_method", 17L, true,
                            null, "OBSERVE", null, null, null))));

            // 🔴 逐行取 now() 的话，同一次确认的几十条快照会带上几十个不同的时间戳，
            //    而它们本应是「同一个动作」。档案里「这次口径是什么时候确认的」会有几十个答案
            List<QlzgParamSnapshotDO> frozen = captureSnapshots(2);
            assertEquals(frozen.get(0).getFrozenAt(), frozen.get(1).getFrozenAt());
            assertEquals(List.of(5001L, 5002L), List.of(frozen.get(0).getId(), frozen.get(1).getId()));
            assertEquals(0, frozen.get(0).getChangeCount(), "冻结那一刻 change_count 恒为 0");
        }

        @Test
        @DisplayName("🔴 平台级参数（tenant_id 为空）也冻得进来——走 selectVisibleById 而不是 selectById")
        void aPlatformLevelParamIsFreezable() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            QlzgParamDO platform = libraryParam();
            platform.setTenantId(null);
            platform.setRegionCode("000000");
            stubLibraryRow(platform);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(KEY), List.of(item(true))));

            // 🔴 用 selectById 的话拦截器会补 tenant_id = 121，
            //    而平台级行的 tenant_id 是 NULL → 取不到 → PARAM_NOT_EXISTS。
            //    而四维回退最底层命中的恰恰是这一批行，
            //    表现是「参数库里看得见，一测算就说参数不存在」
            verify(paramMapper).selectVisibleById(TENANT_A, PARAM_ID);
            verify(paramMapper, never()).selectById(any());
            assertEquals(0, captureSnapshot().getFrozenValueNum().compareTo(new BigDecimal("0.0550")));
        }

        @Test
        @DisplayName("🔴 键与编号对不上 → 拒：paramId 是唯一由服务端核过的那一半")
        void aKeyAndIdMismatchIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            QlzgParamDO other = libraryParam();
            other.setParamKey("condition_rate_method");
            stubLibraryRow(other);

            assertBadRequest(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY), List.of(item(true)))),
                    "参数键「capitalization_rate」与编号 16 指向的那一行（condition_rate_method）不是同一个参数");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 参数库那一行不见了 → PARAM_NOT_EXISTS")
        void aMissingLibraryRowIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            when(paramMapper.selectVisibleById(TENANT_A, PARAM_ID)).thenReturn(null);

            assertServiceException(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY), List.of(item(true)))),
                    PARAM_NOT_EXISTS);
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 确认页开着的时候有人停用了它 → 拒，且文案指回「请重新打开确认页」")
        void aDisabledLibraryRowIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            QlzgParamDO disabled = libraryParam();
            disabled.setStatus(QlzgParamDO.STATUS_DISABLED);
            stubLibraryRow(disabled);

            assertBadRequest(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null,
                            SUBJECT_ID, Set.of(KEY), List.of(item(true)))),
                    "参数「capitalization_rate」已停用，不能进入口径快照。"
                            + "通常是确认页开着的时候有人停用了它，请重新打开确认页");
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 必需清单为空只 WARN 不拦：那是方法实现的缺陷，不是用户的故障")
        void anEmptyRequiredKeySetDoesNotBlock() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(KEY);
            stubLibraryRow(libraryParam());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            List<Long> ids = snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(), List.of(item(true))));

            // 🔴 在这里抛的话，「方法声明漏了必需键」会变成「测算建不起来」，
            //    前者是代码缺陷、后者是用户可见的故障，用后者掩盖前者查不出来
            assertEquals(List.of(5001L), ids);
        }
    }

    // ==================== 因素级聚合 ====================

    /**
     * 比较法冻结时，{@code adj_*} 那几行的值是<b>聚合出来的</b>
     *
     * <h3>🔴 本组钉的第一件事就是 {@link #theDerivedRowsAreMarkedFactorDerived()}</h3>
     * 失效形状写在设计方案的风险表第 21 条：{@code freezeOne} 那一行原本是
     * {@code snapshot.setSourceType(param.getSourceType())} —— <b>照抄参数库</b>。
     * 不改的话 {@code MarketComparisonMethod} 那个「取不到逐案系数就抛」的回退判据
     * （{@code source_type == FACTOR_DERIVED}）<b>恒假</b>，于是三个案例静默共用
     * 代表值那一个数：比准价格接近但不等、报告照出、复核照过、全程 200 无异常，
     * 而那三个数要归档 30 年。
     *
     * <h3>🔴 第二件事是<b>退回旧行为的那几支必须逐字退回</b></h3>
     * 收益法 / 成本法、品类还没配因素模型、案例一条明细都没有 —— 这三种情况下
     * {@code source_type} 仍抄参数库、{@code frozen_value_json} 仍为 null，
     * 于是 {@code FrozenParam#canonicalValue()} 逐字节不变、存量档案的指纹不漂。
     * 「新通路没接上」与「旧通路被顺手改了」是同一个 bug 的两个方向，两边都要钉。
     */
    @Nested
    @DisplayName("因素级聚合")
    class FactorDerived {

        @Test
        @DisplayName("🔴🔴 有因素明细的 adj_* 行 source_type 必须是 FACTOR_DERIVED，同一次冻结里其余行不变")
        void theDerivedRowsAreMarkedFactorDerived() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            stubLibraryRow(libraryParam());
            stubAdjustments(twoCasesOfTwoFactors());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L, 5002L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm(), item(true)),
                    caseSorts(CASE_ONE, 1, CASE_TWO, 2)));

            List<QlzgParamSnapshotDO> frozen = captureSnapshots(2);
            QlzgParamSnapshotDO derived = frozen.get(0);
            QlzgParamSnapshotDO plain = frozen.get(1);

            // 🔴 本用例的主要内容：这一句是引擎那个响的回退判据的唯一来源
            assertEquals(QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType(), derived.getSourceType());
            // 🔴 反方向同样重要：一律写成 FACTOR_DERIVED 的话，收益法的资本化率
            //    也会被要求逐案系数，而它压根没有案例 —— 引擎当场抛
            //    CALCULATION_CASE_COEFFICIENT_MISSING，收益法整个跑不了
            assertEquals("GOVERNMENT", plain.getSourceType(), "没有因素明细的行照抄参数库");
            assertNull(plain.getFrozenValueJson());

            // 🔴 键是【名次】不是案例编号：caseId 是自增编号，
            //    ScoredCase#canonicalInputParts 显式把它排除在指纹之外，
            //    而 ScoredCase#canonicalValue 是【含 sort】的（「顺序就是比较法算式的一部分」）
            assertEquals(List.of("1", "2"), new ArrayList<>(derived.getFrozenValueJson().keySet()));
            // 🔴 值一律是【字符串】：Jackson 会把裸数字反序列化成 Double，
            //    而计算路径禁 double（QlzgCalcPathDisciplineGuardTest）
            assertEquals("0.9709", derived.getFrozenValueJson().get("1"),
                    "案例一：区位合计 103 → 100 ÷ 103 = 0.9709（照 xlsx F106）");
            assertEquals("1.0204", derived.getFrozenValueJson().get("2"),
                    "案例二：区位合计 98 → 100 ÷ 98 = 1.0204");
            // 代表值 = 各案例系数的算术平均，只用于确认页预填与 missingInputs 判空
            assertEquals(new BigDecimal("0.9957"), derived.getFrozenValueNum());
            assertNull(derived.getFrozenValueStr(), "这一行现在是数值型逐案系数，文本值一律置空");
            // 🔴 依据里要写明这个数是聚合出来的：R36 判「关键参数有没有权威依据」，
            //    而 FACTOR_DERIVED 让它从命中翻成不命中，靠的正是这句话把来路说清
            assertTrue(derived.getBasis().contains("【本值由 2 项因素系数逐案聚合得出"), derived.getBasis());
            assertTrue(derived.getBasis().startsWith(DERIVED_BASIS), derived.getBasis());
        }

        @Test
        @DisplayName("🔴 逐案系数的键【跟着名次走】：把名次对调，json 也跟着对调")
        void theJsonIsKeyedBySortNotByCaseId() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            stubAdjustments(twoCasesOfTwoFactors());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            // 🔴 名次与 caseId 的大小关系【反过来】：案例二（编号 66）拿名次 1，
            //    案例一（编号 55）拿名次 2。按 caseId 作键的话这里会得到 {"55":…,"66":…}，
            //    而按名次作键必须得到 {"1":<案例二的系数>,"2":<案例一的系数>}
            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm()),
                    caseSorts(CASE_TWO, 1, CASE_ONE, 2)));

            Map<String, Object> json = captureSnapshot().getFrozenValueJson();
            assertEquals("1.0204", json.get("1"), "名次 1 是案例二（编号 66）");
            assertEquals("0.9709", json.get("2"), "名次 2 是案例一（编号 55）");
        }

        @Test
        @DisplayName("🔴🔴 项集来自【声明】不是【查到的行】：孤儿行不进合计，缺的项按 100 补")
        void theItemSetComesFromTheSchemaNotFromTheRows() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            List<QlzgCaseAdjustmentDO> rows = new ArrayList<>(twoCasesOfTwoFactors());
            // 🔴 孤儿行：品类改版把「楼层」改名成「所在楼层」，明细没跟着迁。
            //    这一行在库里【完全合法】、schema 里的项也【完全合法】，只是两边不再指同一件事
            rows.add(adjustment(CASE_ONE, "location_view_renamed", "200"));
            // 🔴 缺项：案例一没有 location_orientation 那一行（录入页漏填）
            rows.removeIf(row -> CASE_ONE.equals(row.getCaseId())
                    && "location_orientation".equals(row.getFactorKey()));
            stubAdjustments(rows);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm()),
                    caseSorts(CASE_ONE, 1, CASE_TWO, 2)));

            Map<String, Object> json = captureSnapshot().getFrozenValueJson();
            // 孤儿行进了合计的话：103 + 200 − 100 = 203 → 100 ÷ 203 = 0.4926，
            // 而它落在 range [0.5, 2.0] 之外 → 抛错。缺项没补的话：
            // 只剩 103 一项 → 103 − 0 = 103（n_k=1）→ 0.9709 但含义已经变了。
            // 两个错法都不会静默，可「项集分叉」本身在报告的因素表上是看不出来的
            assertEquals("0.9709", json.get("1"),
                    "案例一：声明的两项 = 103（临街）+ 100（朝向按无差异补）→ 合计 103");
            assertEquals("1.0204", json.get("2"));
        }

        @Test
        @DisplayName("🔴 一条明细都没有 → 逐字退回参数库的标量值（且 WARN 说明后果）")
        void noAdjustmentRowsFallsBackVerbatim() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            stubAdjustments(List.of());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm()),
                    caseSorts(CASE_ONE, 1, CASE_TWO, 2)));

            QlzgParamSnapshotDO frozen = captureSnapshot();
            // 🔴 这一支必须与加因素模型之前【逐字节相同】：source_type 抄参数库、json 为 null，
            //    于是 FrozenParam#canonicalValue() 不变、存量档案的指纹不漂
            assertEquals("ORG_INTERNAL", frozen.getSourceType());
            assertNull(frozen.getFrozenValueJson());
            assertEquals(new BigDecimal("1.0000"), frozen.getFrozenValueNum());
            assertEquals(DERIVED_BASIS, frozen.getBasis(), "退回旧行为时依据原样冻结，不追加聚合说明");
        }

        @Test
        @DisplayName("🔴 没有终选案例（收益法 / 成本法）→ 根本不读 qlzg_case_adjustment")
        void incomeAndCostMethodsNeverTouchTheAdjustmentTable() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectProjectAndSchema(LOCATION_KEY);
            stubLibraryRow(chainLibraryParam());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            // 🔴 用【五参】重载：FreezeCommand#caseSortById 默认空 Map
            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm())));

            assertEquals("ORG_INTERNAL", captureSnapshot().getSourceType());
            // 🔴 这一条 verify 是本用例的主要内容：收益法一次测算会冻十几条口径，
            //    每条都去扫一遍 212 行的因素明细表是白扫；
            //    而「扫了但没用上」在库里看不出来，只有这里能钉住
            verifyNoInteractions(caseAdjustmentMapper);
        }

        @Test
        @DisplayName("🔴 在参数确认页改一个聚合出来的值 → 拒，并指回因素明细页")
        void aDerivedValueCannotBeEditedOnTheConfirmPage() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            stubAdjustments(twoCasesOfTwoFactors());

            QlzgParamConfirmItem edited = new QlzgParamConfirmItem(LOCATION_KEY, LOCATION_PARAM_ID, true,
                    new BigDecimal("0.9500"), null, null, "本项目区位偏差，按机构口径下调", FALLBACK);
            assertBadRequest(() -> snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                            Set.of(LOCATION_KEY), List.of(edited),
                            caseSorts(CASE_ONE, 1, CASE_TWO, 2))),
                    "参数「adj_location」的值由 2 项因素系数逐案聚合得出"
                            + "（算式：类别合计 = Σ系数 − (项数 − 1) × 100，修正系数 = 100 ÷ 合计），"
                            + "不能在参数确认页直接改。要调整请去「因素明细」页改对应案例的系数");
            // 🔴 另一种处置是「收下理由、然后照旧用聚合值」——那会让评估师以为
            //    他手填的 0.9500 生效了，而纸面上印的还是那张 53 行的因素明细表
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 品类没为这一步声明 scale → 拒：该保留几位小数没有任何人决定过")
        void aFactorStepWithoutADeclaredScaleIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(null);
            stubLibraryRow(chainLibraryParam());
            stubAdjustments(twoCasesOfTwoFactors());

            // 🔴 兜一个默认精度的话，「品类忘了声明 scale」这个配置缺陷会变成
            //    「所有品类的修正系数都是 4 位」这个没人批准过的事实，
            //    而它在纸面上完全正常
            ServiceException e = assertThrows(ServiceException.class, () -> snapshotService.freeze(
                    new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID, Set.of(LOCATION_KEY),
                            List.of(chainConfirm()), caseSorts(CASE_ONE, 1, CASE_TWO, 2))));
            assertEquals(CASE_ADJUSTMENT_AGGREGATE_INVALID.getCode(), e.getCode());
            verifyNoInteractions(snapshotMapper, provenanceService);
        }

        @Test
        @DisplayName("🔴 归档文本要带上逐案系数：只印代表值等于印了一个算式里没用过的数")
        void theSnapshotTextCarriesThePerCaseCoefficients() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            stubAdjustments(twoCasesOfTwoFactors());
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm()),
                    caseSorts(CASE_ONE, 1, CASE_TWO, 2)));

            String text = captureProvenance().getSnapshotText();
            // 🔴 snapshot_text 存在的全部理由是「不 join 任何表也能自证」（法第 29 条）。
            //    只印 0.9957 的话，三年后翻档案的人拿它去对纸面上的 100/103 与 100/98，
            //    一个都对不上 —— 而 0.9957 这个数在整条算式里【从来没被用过】
            assertTrue(text.contains("0.9957"), text);
            assertTrue(text.contains("逐案（名次 → 系数）={1:0.9709,2:1.0204}"), text);
        }

        @Test
        @DisplayName("🔴🔴 冻结成功后锁上本次用到的那批明细——frozen_at 全仓唯一的写入方就是这一句")
        void aSuccessfulFreezeStampsTheRowsItJustAggregated() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            List<QlzgCaseAdjustmentDO> rows = new ArrayList<>(twoCasesOfTwoFactors());
            withIds(rows, 901L, 902L, 903L, 904L);
            // 估价对象自身那一列：不参与聚合（loadCoefficients 跳过 case_id = 0），
            // 但它是因素表【最左边那两列】，改了它纸就变了
            rows.add(adjustment(905L, QlzgCaseAdjustmentDO.SUBJECT_SELF, "location_traffic", "100"));
            // 🔴 没被终选的案例（评估师换了可比案例，上一批的行还在库里）
            rows.add(adjustment(906L, CASE_THREE, "location_traffic", "103"));
            stubAdjustments(rows);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm()),
                    caseSorts(CASE_ONE, 1, CASE_TWO, 2)));

            // 🔴 一句 verify 钉四件事：① 行号集合与顺序；② 906【不在】里面 ——
            //    锁住未终选案例的后果是「换了一批可比案例，却改不动上一批的明细」，
            //    而那批明细压根不进本次算式、也不上本次的纸；
            //    ③ 时间戳与快照【同一个】（oneFreezeSharesOneTimestamp 那条纪律的延伸：
            //    两个不同的时刻意味着「哪批行为哪次测算冻的」这件事对不上）；
            //    ④ calculation_id 是本次测算 —— 它是解冻判据的锚，
            //    写错了会让「那次测算有没有出报告」查到别人的报告上去
            LocalDateTime frozenAt = captureSnapshot().getFrozenAt();
            verify(caseAdjustmentMapper).markFrozen(List.of(901L, 902L, 903L, 904L, 905L),
                    frozenAt, CALCULATION_ID);
        }

        @Test
        @DisplayName("🔴🔴 系数为空的那一行【照样锁】：补出来的那个 100 也印在纸上的因素表里")
        void anEmptyCoefficientRowIsStampedToo() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubCategoryWithFactorStep(4);
            stubLibraryRow(chainLibraryParam());
            List<QlzgCaseAdjustmentDO> rows = new ArrayList<>(List.of(
                    adjustment(901L, CASE_ONE, "location_traffic", "103"),
                    // 🔴 评估师建了行没填数：聚合按「无差异 = 100」补位
                    adjustment(902L, CASE_ONE, "location_orientation", null),
                    adjustment(903L, CASE_TWO, "location_traffic", "100"),
                    adjustment(904L, CASE_TWO, "location_orientation", "98")));
            stubAdjustments(rows);
            stubProvenanceAssignsId(4096L);
            stubSnapshotAssignsId(5001L);

            snapshotService.freeze(new FreezeCommand(CALCULATION_ID, null, SUBJECT_ID,
                    Set.of(LOCATION_KEY), List.of(chainConfirm()),
                    caseSorts(CASE_ONE, 1, CASE_TWO, 2)));

            // 前提：补位的那一行在算式里【看不出痕迹】—— C_k = 103 + 100 − 100 = 103，
            // 与「填了 100」逐字相同（paddingAndOmittingAreArithmeticallyEquivalent 钉的就是这件事）
            QlzgParamSnapshotDO frozen = captureSnapshot();
            assertEquals("0.9709", frozen.getFrozenValueJson().get("1"));
            // 🔴 本用例的主要内容：正因为算式里看不出痕迹，这一行【必须】靠锁来管。
            //    少了它，评估师在报告定稿之后补上一个 102 → 归档的合计仍是 103、
            //    而纸上的因素表多出一行 102 → 档案与纸面不再相等，且全程 200 无异常。
            //    ⚠️ 把 rowIdsToFreeze「优化」成只收进了聚合的那些行，就会在这一条上红
            verify(caseAdjustmentMapper).markFrozen(List.of(901L, 902L, 903L, 904L),
                    frozen.getFrozenAt(), CALCULATION_ID);
        }
    }

    // ==================== changeFrozenValue ====================

    @Nested
    @DisplayName("冻结后再改")
    class Change {

        @Test
        @DisplayName("🔴 快照不存在 → PARAM_SNAPSHOT_NOT_EXISTS")
        void aMissingSnapshotIsRejected() {
            when(snapshotMapper.selectById(404L)).thenReturn(null);

            assertServiceException(() -> snapshotService.changeFrozenValue(changeReqVO(404L, "0.0600", "理由")),
                    PARAM_SNAPSHOT_NOT_EXISTS);
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("🔴🔴 没写理由 → 拒。这是 R35 的第二道：Service 之间的调用不经过 @Valid")
        void aBlankReasonIsRejected() {
            when(snapshotMapper.selectById(5001L)).thenReturn(snapshotRow(new BigDecimal("0.0550")));

            assertServiceException(() -> snapshotService.changeFrozenValue(changeReqVO(5001L, "0.0600", null)),
                    PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED);
            assertServiceException(() -> snapshotService.changeFrozenValue(changeReqVO(5001L, "0.0600", "  ")),
                    PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED);
            // 🔴「变更本身不是违规，不留痕的变更才是」——
            //    只靠 HTTP 那一层的 @NotBlank 的话，I3-c 从 Service 直接调就绕过去了
            verify(snapshotMapper, never()).updateById(any(QlzgParamSnapshotDO.class));
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("🔴🔴 值没变【不算】一次变更：不加次数、不标 STALE、不写库")
        void anUnchangedValueIsNotAChange() {
            // 🔴 夹具的标度是这条用例的全部内容：库里存的是 0.0600，
            //    前端回传上来的是 0.06 —— 两个 BigDecimal 用 equals 比【不等】、
            //    用 compareTo 比【相等】。写成 0.0550 / 0.06 的话这条用例测的是
            //    「值真变了」，而那一条已经有自己的用例了
            QlzgParamSnapshotDO row = snapshotRow(new BigDecimal("0.0600"));
            when(snapshotMapper.selectById(5001L)).thenReturn(row);

            QlzgParamSnapshotDO result =
                    snapshotService.changeFrozenValue(changeReqVO(5001L, "0.06", "委托方补了新台账"));

            assertSame(row, result, "值没变时原样返回库里那一行");
            assertEquals(0, result.getChangeCount(), "change_count 不许动");
            verify(snapshotMapper, never()).updateById(any(QlzgParamSnapshotDO.class));
            // 🔴🔴 这一条才是本用例的主要内容：误报「你改了口径请写理由」的代价
            //    是用户学会【随手编一个理由】填进去，
            //    而一个编出来的理由比没有理由更坏——它在档案里看着像真的
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("🔴 值真变了 → change_count+1、写理由、把绑定的测算标成 STALE（R11）")
        void aRealChangeIncrementsAndStalesTheCalculation() {
            QlzgParamSnapshotDO row = snapshotRow(new BigDecimal("0.0550"));
            row.setChangeCount(2);
            QlzgParamSnapshotDO after = snapshotRow(new BigDecimal("0.0600"));
            after.setChangeCount(3);
            // 🔴 一次桩、两个返回值：第一次 selectById 取的是【改前】那一行，
            //    方法末尾又 selectById 一次取【改后】那一行。
            //    写成两句 when(...) 的话，STRICT_STUBS 会把第一句判成多余的桩而直接红
            when(snapshotMapper.selectById(5001L)).thenReturn(row, after);
            when(calculationMapper.markStale(CALCULATION_ID)).thenReturn(1);

            QlzgParamSnapshotDO result = snapshotService.changeFrozenValue(
                    changeReqVO(5001L, "0.0600", "委托方补充了 2025 年第四季度同类物业的实际租金台账"));

            assertEquals(3, result.getChangeCount());
            ArgumentCaptor<QlzgParamSnapshotDO> captor = ArgumentCaptor.forClass(QlzgParamSnapshotDO.class);
            verify(snapshotMapper).updateById(captor.capture());
            QlzgParamSnapshotDO updateObj = captor.getValue();
            assertEquals(3, updateObj.getChangeCount(), "change_count 由服务端 +1，不接受传入");
            assertEquals(new BigDecimal("0.0600"), updateObj.getFrozenValueNum());
            assertTrue(updateObj.getChangeReason().startsWith("委托方补充了"), updateObj.getChangeReason());
            // 🔴🔴 R11 的价值全在这个【自动标记】上：口径变了而测算结果没跟着变，
            //    报告里那个数就不再由这套口径支撑。漏掉这一句的话，
            //    界面上一切正常、档案里 change_count 也对，只有结论是旧的
            verify(calculationMapper).markStale(CALCULATION_ID);
        }

        @Test
        @DisplayName("🔴 change_count 为 NULL 的历史行按 0 起算，不是 NPE")
        void aNullChangeCountIsTreatedAsZero() {
            QlzgParamSnapshotDO row = snapshotRow(new BigDecimal("0.0550"));
            row.setChangeCount(null);
            when(snapshotMapper.selectById(5001L)).thenReturn(row);

            snapshotService.changeFrozenValue(changeReqVO(5001L, "0.0600", "理由"));

            ArgumentCaptor<QlzgParamSnapshotDO> captor = ArgumentCaptor.forClass(QlzgParamSnapshotDO.class);
            verify(snapshotMapper).updateById(captor.capture());
            assertEquals(1, captor.getValue().getChangeCount());
        }

        @Test
        @DisplayName("🔴 跨类型改值 → 拒：数值改数值、文本改文本")
        void acrossTypeChangeIsRejected() {
            when(snapshotMapper.selectById(5001L)).thenReturn(snapshotRow(new BigDecimal("0.0550")));
            QlzgParamSnapshotChangeReqVO reqVO = changeReqVO(5001L, "0.0600", "理由");
            reqVO.setValueStr("OBSERVE");

            assertBadRequest(() -> snapshotService.changeFrozenValue(reqVO),
                    "改口径只能改值，不能改值的类型：这一行原本没有「文本值」，本次却带上了；"
                            + "要换一个口径请新建一条参数，不要改已冻结的这一条");
            verify(snapshotMapper, never()).updateById(any(QlzgParamSnapshotDO.class));
            verifyNoInteractions(calculationMapper);
        }

        @Test
        @DisplayName("🔴 想清空一列 → 拒，且文案说清「清空在本仓做不到」")
        void clearingAColumnIsRejectedWithTheRealReason() {
            when(snapshotMapper.selectById(5001L)).thenReturn(snapshotRow(new BigDecimal("0.0550")));

            // 🔴 不是洁癖：MP 的默认字段策略是 NOT_NULL，updateById 会跳过所有 null 字段，
            //    所以「清掉一个值」这个请求【本来就会静默地什么都不做】。
            //    与其让它静默，不如说清楚为什么不行
            assertBadRequest(() -> snapshotService.changeFrozenValue(changeReqVO(5001L, null, "理由")),
                    "改口径只能改值，不能改值的类型：这一行原本有「数值」，本次却把它清空了"
                            + "（清空在本仓做不到：字段策略是 NOT_NULL，null 会被跳过）；"
                            + "要换一个口径请新建一条参数，不要改已冻结的这一条");
            verify(snapshotMapper, never()).updateById(any(QlzgParamSnapshotDO.class));
        }

        @Test
        @DisplayName("🔴 文本值改文本值：形状不变就放行，且照样标 STALE")
        void aStringToStringChangeIsAllowed() {
            QlzgParamSnapshotDO row = snapshotRow(null);
            row.setFrozenValueStr("OBSERVE");
            when(snapshotMapper.selectById(5001L)).thenReturn(row);
            // 🔴 请求【必须带上】新的文本值：这一行原本有「文本值」，
            //    不带的话形状校验会判成「把它清空了」而抛出去 ——
            //    那是上面 clearingAColumnIsRejectedWithTheRealReason 的场景，不是这一条
            QlzgParamSnapshotChangeReqVO reqVO = changeReqVO(5001L, null, "委托方要求改用市场比较法口径");
            reqVO.setValueStr("MARKET_ADJUST");

            snapshotService.changeFrozenValue(reqVO);

            ArgumentCaptor<QlzgParamSnapshotDO> captor = ArgumentCaptor.forClass(QlzgParamSnapshotDO.class);
            verify(snapshotMapper).updateById(captor.capture());
            assertEquals("MARKET_ADJUST", captor.getValue().getFrozenValueStr());
            assertNull(captor.getValue().getFrozenValueNum());
            // 🔴 R11 不区分值的类型：口径变了就得让绑定的测算重新跑
            verify(calculationMapper).markStale(CALCULATION_ID);
        }

        @Test
        @DisplayName("🔴 文本值超 500 字截断并记 WARN，不让整次变更因 Data too long 回滚")
        void anOverlongStringValueIsTruncated() {
            QlzgParamSnapshotDO row = snapshotRow(null);
            row.setFrozenValueStr("OBSERVE");
            when(snapshotMapper.selectById(5001L)).thenReturn(row);
            QlzgParamSnapshotChangeReqVO reqVO = changeReqVO(5001L, null, "理由");
            reqVO.setValueStr("长".repeat(600));

            snapshotService.changeFrozenValue(reqVO);

            ArgumentCaptor<QlzgParamSnapshotDO> captor = ArgumentCaptor.forClass(QlzgParamSnapshotDO.class);
            verify(snapshotMapper).updateById(captor.capture());
            // 🔴 VO 上有 @Size(max = 500)，但 Service 之间的调用不经过 @Valid，
            //    而一条 SQLException 会让整个事务回滚
            assertEquals(500, captor.getValue().getFrozenValueStr().length());
        }
    }

    // ==================== 只读 ====================

    @Test
    @DisplayName("🔴 列表原样转发，不 join 活的参数库补 paramName / unit")
    void theListIsForwardedAsIs() {
        List<QlzgParamSnapshotDO> rows = List.of(snapshotRow(new BigDecimal("0.0550")));
        when(snapshotMapper.selectListByCalculationId(CALCULATION_ID)).thenReturn(rows);

        assertSame(rows, snapshotService.getSnapshotListByCalculationId(CALCULATION_ID));
        // 🔴 「快照 + 活表各取一半」是本模块唯一一种【没有任何测试会红】的错：
        //    它编译得过、跑得出结果、数字还与快照一致（只要参数库没改过）。
        //    三年后参数库换了版，那份报告里的数就再也解释不了
        verifyNoInteractions(paramMapper, categoryService, projectService, subjectService);
    }

    // ==================== 夹具 ====================

    private static void assertBadRequest(Executable executable, String expectedMessage) {
        ServiceException e = assertThrows(ServiceException.class, executable);
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode(), "错误码不匹配");
        assertEquals(expectedMessage, e.getMessage(), "错误提示不匹配");
    }

    private void stubSubjectProjectAndSchema(String... keys) {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName("西湖区某住宅");
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject);
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
        List<QlzgParamSchemaItem> items = new ArrayList<>(keys.length);
        for (String key : keys) {
            QlzgParamSchemaItem item = new QlzgParamSchemaItem();
            item.setKey(key);
            item.setLabel(key);
            item.setType("DECIMAL");
            item.setScope(QlzgParamScopeEnum.PARAM.getScope());
            items.add(item);
        }
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM)).thenReturn(items);
    }

    private void stubLibraryRow(QlzgParamDO row) {
        when(paramMapper.selectVisibleById(TENANT_A, row.getId())).thenReturn(row);
    }

    /**
     * 让 {@code create} 回一个确定的溯源编号
     *
     * <p>🔴 原先这里是 {@code doAnswer(...).when(provenanceMapper).insert(...)} 并把 id
     * 塞回入参那一行 DO —— 那是「Mapper 自己发号」的形状。走 Service 之后编号是<b>返回值</b>，
     * 而 {@code when(...).thenReturn(id)} 恰好也把「Service 没被调」这件事变得可见
     * （STRICT_STUBS 会报 UnnecessaryStubbing），比 {@code doAnswer} 更严
     */
    private void stubProvenanceAssignsId(long id) {
        when(provenanceService.create(any(CreateCommand.class))).thenReturn(id);
    }

    private void stubSnapshotAssignsId(long... ids) {
        doAnswer(new org.mockito.stubbing.Answer<Integer>() {
            private int call = 0;

            @Override
            public Integer answer(org.mockito.invocation.InvocationOnMock invocation) {
                QlzgParamSnapshotDO row = invocation.getArgument(0);
                row.setId(ids[Math.min(call, ids.length - 1)]);
                call++;
                return 1;
            }
        }).when(snapshotMapper).insert(any(QlzgParamSnapshotDO.class));
    }

    private QlzgParamSnapshotDO captureSnapshot() {
        return captureSnapshots(1).get(0);
    }

    private List<QlzgParamSnapshotDO> captureSnapshots(int times) {
        ArgumentCaptor<QlzgParamSnapshotDO> captor = ArgumentCaptor.forClass(QlzgParamSnapshotDO.class);
        verify(snapshotMapper, org.mockito.Mockito.times(times)).insert(captor.capture());
        return captor.getAllValues();
    }

    /**
     * 抓住送进 {@code QlzgProvenanceService#create} 的那一条指令
     *
     * <p>🔴 抓的是 <b>CreateCommand</b> 不是 {@code QlzgProvenanceDO}：
     * 本类要钉的是「调用方<b>要写什么</b>」（source_id 指哪一行、locator 怎么拼、
     * snapshot_text 里有没有依据），而 DO 是 Service 内部装配出来的形状 ——
     * 抓 DO 的话，Service 里那一层校验与截断就成了本类的盲区，
     * 而它恰好是「locator 超 255 被截断」这类事情发生的地方
     */
    private CreateCommand captureProvenance() {
        ArgumentCaptor<CreateCommand> captor = ArgumentCaptor.forClass(CreateCommand.class);
        verify(provenanceService).create(captor.capture());
        return captor.getValue();
    }

    private static QlzgParamConfirmItem item(boolean confirmed) {
        return new QlzgParamConfirmItem(KEY, PARAM_ID, confirmed,
                new BigDecimal("0.0550"), null, null, null, FALLBACK);
    }

    private static QlzgParamConfirmItem unconfirmed(String key) {
        return new QlzgParamConfirmItem(key, null, false, null, null, null, null, null);
    }

    private static QlzgParamDO libraryParam() {
        QlzgParamDO row = new QlzgParamDO();
        row.setId(PARAM_ID);
        row.setParamKey(KEY);
        row.setParamName("杭州市住宅资本化率");
        row.setCategoryCode(CATEGORY);
        row.setRegionCode(DISTRICT);
        row.setValueNum(new BigDecimal("0.0550"));
        row.setUnit("%");
        row.setSourceType("GOVERNMENT");
        row.setBasis(LIBRARY_BASIS);
        row.setVersionNo("杭政函〔2024〕15号");
        row.setEffectiveUntil(QlzgParamDO.EFFECTIVE_UNTIL_FOREVER);
        row.setStatus(QlzgParamDO.STATUS_ENABLED);
        row.setTenantId(TENANT_A);
        return row;
    }

    /**
     * 品类形状：{@code scope=PARAM} 两个键（资本化率 + 区位修正系数），
     * {@code scope=SUBJECT_ATTR} 两个挂在 {@code adj_location} 上的因素项
     *
     * <p>🔴 刻意是【两个】PARAM 键：一条聚合出来的、一条照抄参数库的，
     * 同一次冻结里各产一行快照。只测其一的话，「一律写成 FACTOR_DERIVED」
     * 与「一律照抄参数库」这两个错法各有一半测不出来 ——
     * 而后者会让收益法的资本化率也被要求逐案系数，收益法整个跑不了
     *
     * @param scale {@code adj_location} 声明的精度；传 {@code null} 用来测「没声明就拒」
     */
    private void stubCategoryWithFactorStep(Integer scale) {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName("西湖区某住宅");
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject);
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY);
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);

        QlzgParamSchemaItem rate = new QlzgParamSchemaItem();
        rate.setKey(KEY);
        rate.setLabel(KEY);
        rate.setType("DECIMAL");
        rate.setScope(QlzgParamScopeEnum.PARAM.getScope());
        QlzgParamSchemaItem chain = new QlzgParamSchemaItem();
        chain.setKey(LOCATION_KEY);
        chain.setLabel("区位因素修正系数");
        chain.setType("DECIMAL");
        chain.setScope(QlzgParamScopeEnum.PARAM.getScope());
        chain.setScale(scale);
        // 🔴 区间来自品类声明，不硬编码：系数从「人填」变成「聚合算出来」之后，
        //    原先挡在 param_schema 写入校验那一层的 [0.5, 2.0] 已经不在路径上了，
        //    只有聚合器自己还校它，而它的阈值必须从 schema 读
        QlzgParamSchemaItem.Range range = new QlzgParamSchemaItem.Range();
        range.setMin(new BigDecimal("0.5"));
        range.setMax(new BigDecimal("2.0"));
        chain.setRange(range);
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                .thenReturn(List.of(rate, chain));
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.SUBJECT_ATTR))
                .thenReturn(List.of(factorItem("location_traffic", 1),
                        factorItem("location_orientation", 2)));
    }

    private static QlzgParamSchemaItem factorItem(String key, int sort) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel(key);
        item.setType("DECIMAL");
        item.setScope(QlzgParamScopeEnum.SUBJECT_ATTR.getScope());
        // 🔴 factorItem() 的判据是 factorGroup 非空白，不是 chainParamKey 非空
        item.setFactorGroup("LOCATION");
        item.setFactorSort(sort);
        item.setChainParamKey(LOCATION_KEY);
        return item;
    }

    private static QlzgParamDO chainLibraryParam() {
        QlzgParamDO row = new QlzgParamDO();
        row.setId(LOCATION_PARAM_ID);
        row.setParamKey(LOCATION_KEY);
        row.setParamName("区位因素修正系数");
        row.setCategoryCode(CATEGORY);
        row.setRegionCode(DISTRICT);
        row.setValueNum(new BigDecimal("1.0000"));
        row.setSourceType("ORG_INTERNAL");
        row.setBasis(DERIVED_BASIS);
        row.setEffectiveUntil(QlzgParamDO.EFFECTIVE_UNTIL_FOREVER);
        row.setStatus(QlzgParamDO.STATUS_ENABLED);
        row.setTenantId(TENANT_A);
        return row;
    }

    /** 与 {@link #chainLibraryParam()} 逐值相同 → {@code isModified} 为假（未改动那一支） */
    private static QlzgParamConfirmItem chainConfirm() {
        return new QlzgParamConfirmItem(LOCATION_KEY, LOCATION_PARAM_ID, true,
                new BigDecimal("1.0000"), null, null, null, FALLBACK);
    }

    private void stubAdjustments(List<QlzgCaseAdjustmentDO> rows) {
        when(caseAdjustmentMapper.selectListBySubjectId(SUBJECT_ID)).thenReturn(rows);
    }

    /**
     * 案例一 103 / 100、案例二 100 / 98（临街 / 朝向，逐字照 xlsx）
     *
     * <p>合计 = 103 与 98 → 修正系数 = 100 ÷ 103 = 0.9709 与 100 ÷ 98 = 1.0204
     * （xlsx {@code F106 = 100/F65} 就是这个算式）；代表值 = 两者算术平均 = 0.9957
     */
    private static List<QlzgCaseAdjustmentDO> twoCasesOfTwoFactors() {
        return new ArrayList<>(List.of(
                adjustment(CASE_ONE, "location_traffic", "103"),
                adjustment(CASE_ONE, "location_orientation", "100"),
                adjustment(CASE_TWO, "location_traffic", "100"),
                adjustment(CASE_TWO, "location_orientation", "98")));
    }

    private static QlzgCaseAdjustmentDO adjustment(Long caseId, String factorKey, String coefficient) {
        QlzgCaseAdjustmentDO row = new QlzgCaseAdjustmentDO();
        row.setSubjectId(SUBJECT_ID);
        row.setCaseId(caseId);
        row.setFactorKey(factorKey);
        row.setCoefficient(coefficient == null ? null : new BigDecimal(coefficient));
        return row;
    }

    /**
     * 带<b>行号</b>的那一份：只有钉「冻结后锁哪些行」的用例需要它
     *
     * <p>⚠️ 上面那个无编号的重载刻意保持无编号 —— {@code rowIdsToFreeze} 对
     * {@code id == null} 的行一律跳过，所以那 8 个既有用例在加锁这一步上
     * <b>天然不触发</b> {@code markFrozen}。这是好事（它们各钉各的），
     * 但也意味着「锁」这件事<b>只有</b>本重载参与的那两个用例在看着
     */
    private static QlzgCaseAdjustmentDO adjustment(long id, Long caseId, String factorKey,
                                                   String coefficient) {
        QlzgCaseAdjustmentDO row = adjustment(caseId, factorKey, coefficient);
        row.setId(id);
        return row;
    }

    /** 给已经造好的那批行按顺序补上行号（{@code twoCasesOfTwoFactors()} 那类夹具用） */
    private static void withIds(List<QlzgCaseAdjustmentDO> rows, long... ids) {
        for (int i = 0; i < rows.size() && i < ids.length; i++) {
            rows.get(i).setId(ids[i]);
        }
    }

    /** {@code FreezeCommand#caseSortById} 的形状：caseId → 名次 */
    private static Map<Long, Integer> caseSorts(Long firstCase, int firstSort,
                                                Long secondCase, int secondSort) {
        Map<Long, Integer> sorts = new LinkedHashMap<>();
        sorts.put(firstCase, firstSort);
        sorts.put(secondCase, secondSort);
        return sorts;
    }

    private static QlzgParamSnapshotDO snapshotRow(BigDecimal valueNum) {
        QlzgParamSnapshotDO row = new QlzgParamSnapshotDO();
        row.setId(5001L);
        row.setCalculationId(CALCULATION_ID);
        row.setParamId(PARAM_ID);
        row.setParamKey(KEY);
        row.setFrozenValueNum(valueNum);
        row.setSourceType("GOVERNMENT");
        row.setBasis(LIBRARY_BASIS);
        row.setChangeCount(0);
        return row;
    }

    private static QlzgParamSnapshotChangeReqVO changeReqVO(Long id, String valueNum, String reason) {
        QlzgParamSnapshotChangeReqVO reqVO = new QlzgParamSnapshotChangeReqVO();
        reqVO.setId(id);
        reqVO.setValueNum(valueNum == null ? null : new BigDecimal(valueNum));
        reqVO.setChangeReason(reason);
        return reqVO;
    }

}
