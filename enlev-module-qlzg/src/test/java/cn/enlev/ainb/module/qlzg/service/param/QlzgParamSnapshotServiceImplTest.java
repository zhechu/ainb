package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSnapshotChangeReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalculationMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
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
 * <h3>🔴 本类钉的是<b>三条会在几年后才暴露</b>的纪律，它们都不会当场报错</h3>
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
