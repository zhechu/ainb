package cn.enlev.ainb.module.qlzg.service.archive;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.archive.QlzgArchiveDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.material.QlzgMaterialDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.archive.QlzgArchiveMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.provenance.QlzgProvenanceMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgFileRetentionChecker} 的 DB 测试 —— 法第 29 条那道锁的唯一一份机器证据
 *
 * <h3>🔴 为什么必须是 {@code BaseDbUnitTest}，而不是 Mockito</h3>
 * 这道锁最要紧的一半<b>不在 Java 里，在它拼出来的 WHERE 子句里</b>。
 * {@code lockByFinalizedReport} 的形状是
 * <pre>{@code .ne(status, DRAFT).and(w -> w.in(wordFileId).or().in(excelFileId).or().in(pdfFileId))}</pre>
 * 那对括号少一个，SQL 就变成
 * {@code status <> 'DRAFT' AND word IN (…) OR excel IN (…) OR pdf IN (…)}，
 * 而 AND 比 OR 结合得紧 —— 结果是<b>草稿报告的 Excel 被当成档案锁住、
 * 定稿报告的 Word 反而不锁</b>：两个方向都错，而 Mock 出来的 {@code selectList}
 * 对这两种 SQL 返回的是同一个 {@code List}，断言一模一样地绿。
 * <p>{@link ReportDeliverables#theOrGroupIsActuallyParenthesised} 就是钉这件事的。
 *
 * <p>⚠️ 这类缺陷在功能测试里也是绿的：删一个文件返回 200、页面刷新正常，
 * 只有在客户拿法第 29 条来质询时才暴露 —— 而那时字节已经从对象存储里删掉了，
 * <b>不可撤销</b>（第 50 条罚则：机构停业 6–12 个月 + 违法所得 1–5 倍罚款）。
 * 这正是 {@code MeteringAppendOnlyGuardTest} 类注释里说的「读代码读不出来、
 * 但一旦破了就错」的那一类，只不过这一条要靠真库而不是扫源码。
 *
 * <h3>🔴 为什么 {@code qlzg_archive} 在 MVP 里恒为空却仍要建表来测</h3>
 * 归档动作是 I31 的交付物。但那一支 SQL（{@code retain_until >= today}）现在就在线上跑，
 * 而它是<b>唯一</b>会随时间翻转的判据 —— 到期日那一天，锁必须自己松开，
 * 松早一天就是销毁档案。等到 I31 才发现 SQL 拼错了，第一份真档案已经在库里了。
 *
 * @author 走进新时代
 */
@Import({QlzgDbUnitTestConfiguration.class, QlzgFileRetentionChecker.class})
public class QlzgFileRetentionCheckerTest extends BaseDbUnitTest {

    private static final Long TENANT = 141L;

    @Resource
    private QlzgFileRetentionChecker checker;
    @Resource
    private QlzgArchiveMapper archiveMapper;
    @Resource
    private QlzgReportMapper reportMapper;
    @Resource
    private QlzgReportVersionMapper reportVersionMapper;
    @Resource
    private QlzgProvenanceMapper provenanceMapper;
    @Resource
    private QlzgProjectMapper projectMapper;
    @Resource
    private QlzgMaterialMapper materialMapper;

    @BeforeEach
    void setUp() {
        // 🔴 必须在【插入之前】就把租户上下文摆好：这几张表的 tenant_id 是 NOT NULL DEFAULT 0，
        //    没有上下文时插入不会报错、而是悄悄落进 tenant_id = 0，
        //    随后带上下文的查询一行也捞不到 —— 表现是「锁没生效」，
        //    而真实原因是夹具与断言根本不在同一个租户里
        TenantContextHolder.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ========== 夹具 ==========
    // 🔴 一律显式 set 而不是 randomPojo：这几张表的 NOT NULL 列很多，
    //    而随机值一旦撞上 decimal(12,6) / varchar(16) 这类窄列就是溢出报错，
    //    读的人会以为是检查器坏了

    private Long insertProject(Long contractFileId) {
        QlzgProjectDO row = new QlzgProjectDO();
        row.setProjectNo("PRJ-" + System.nanoTime());
        row.setProjectName("保留期锁测试项目");
        row.setClientId(9001L);
        row.setCategoryCode("REAL_ESTATE");
        row.setContractFileId(contractFileId);
        projectMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        return row.getId();
    }

    private Long insertReport(Long projectId, String status,
                              Long wordFileId, Long excelFileId, Long pdfFileId) {
        QlzgReportDO row = new QlzgReportDO();
        row.setReportNo("RPT-" + System.nanoTime());
        row.setProjectId(projectId);
        row.setSubjectId(9101L);
        row.setTemplateVersionId(9201L);
        row.setReportType("STANDARD");
        row.setTitle("保留期锁测试报告");
        row.setStatus(status);
        row.setAiTokenCap(0);
        row.setWordFileId(wordFileId);
        row.setExcelFileId(excelFileId);
        row.setPdfFileId(pdfFileId);
        reportMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        return row.getId();
    }

    private Long insertVersion(Long reportId, Long wordFileId, Long excelFileId, Long pdfFileId) {
        QlzgReportVersionDO row = new QlzgReportVersionDO();
        row.setReportId(reportId);
        row.setVersionNo(2);
        row.setWordFileId(wordFileId);
        row.setExcelFileId(excelFileId);
        row.setPdfFileId(pdfFileId);
        reportVersionMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        return row.getId();
    }

    private void insertProvenance(Long reportId, Long snapshotFileId) {
        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setReportId(reportId);
        row.setSourceType(QlzgProvenanceSourceTypeEnum.MATERIAL.getType());
        row.setSnapshotFileId(snapshotFileId);
        provenanceMapper.insert(row);
    }

    private void insertMaterial(Long projectId, Long fileId) {
        QlzgMaterialDO row = new QlzgMaterialDO();
        row.setProjectId(projectId);
        row.setFileId(fileId);
        row.setFileName("工作底稿-" + fileId + ".pdf");
        materialMapper.insert(row);
    }

    private void insertArchive(Long projectId, LocalDate retainUntil, String archiveNo,
                               List<Map<String, Object>> manifest) {
        QlzgArchiveDO row = new QlzgArchiveDO();
        row.setReportId(9301L);
        row.setReportVersionId(9401L);
        row.setProjectId(projectId);
        row.setRetentionYears(30);
        row.setRetainUntil(retainUntil);
        row.setArchiveNo(archiveNo);
        row.setIsImmutable(true);
        row.setFileManifest(manifest);
        archiveMapper.insert(row);
    }

    /** 归档清单的一项：{@code {"file_id": …, "sha256": …}}，形状照脚本 05 那一列的注释 */
    private static Map<String, Object> manifestItem(Object fileId) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("file_id", fileId);
        item.put("sha256", "0".repeat(64));
        return item;
    }

    private Map<Long, String> ask(Long... fileIds) {
        return ask(Arrays.asList(fileIds));
    }

    private Map<Long, String> ask(List<Long> fileIds) {
        TenantContextHolder.setTenantId(TENANT);
        return checker.findLockedFiles(fileIds);
    }

    // =========================================================================
    // ① 归档清单（V5 第 ① 步的字面要求）
    // =========================================================================

    @Nested
    @DisplayName("① 归档清单：命中且未到期的文件一律锁住")
    class ArchiveManifest {

        @Test
        @DisplayName("保留期内的归档件被锁，理由里说得出档案号与到期日")
        void anArchivedFileIsLocked() {
            Long project = insertProject(null);
            insertArchive(project, LocalDate.now().plusYears(30), "DA-2026-0001",
                    List.of(manifestItem(100L)));

            Map<Long, String> locked = ask(100L);

            assertEquals(Set.of(100L), locked.keySet());
            String reason = locked.get(100L);
            assertTrue(reason.contains("DA-2026-0001"), "报错要能指到具体哪一份档案：" + reason);
            assertTrue(reason.contains(LocalDate.now().plusYears(30).toString()),
                    "运维要能看出还锁多久：" + reason);
            assertTrue(reason.contains("法第 29 条"), "要说出锁的法律依据，否则读的人只会当成系统故障：" + reason);
        }

        @Test
        @DisplayName("🔴 到期日【当天】仍然锁着 —— 这一条钉的是 >= 而不是 V5 字面的 >")
        void theExpiryDayItselfIsStillLocked() {
            Long project = insertProject(null);
            insertArchive(project, LocalDate.now(), "DA-2026-0002", List.of(manifestItem(101L)));

            assertEquals(Set.of(101L), ask(101L).keySet(),
                    "「保存至今天」的那一天还没过完。写成 > today 会把这一天放出去，"
                            + "而对象存储的删除不可撤销 —— 30 年档案在最后 24 小时里被合法销毁");
        }

        @Test
        @DisplayName("过期一天就松开：锁必须自己会解，否则清理任务永远跑不动")
        void anExpiredArchiveReleasesTheFile() {
            Long project = insertProject(null);
            insertArchive(project, LocalDate.now().minusDays(1), "DA-2026-0003",
                    List.of(manifestItem(102L)));

            assertTrue(ask(102L).isEmpty());
        }

        @Test
        @DisplayName("清单里的 file_id 写成字符串也认得出来（json 列，写进去时可能是拼的字符串）")
        void aStringFileIdIsStillRecognised() {
            Long project = insertProject(null);
            insertArchive(project, LocalDate.now().plusYears(15), "DA-2026-0004",
                    List.of(manifestItem("103")));

            assertEquals(Set.of(103L), ask(103L).keySet());
        }

        @Test
        @DisplayName("🔴 一项认不出来的清单不拖垮其余项，也不抛")
        void anUnreadableManifestEntryDoesNotBreakTheOthers() {
            Long project = insertProject(null);
            List<Map<String, Object>> manifest = new ArrayList<>();
            manifest.add(manifestItem("不是编号"));
            manifest.add(manifestItem(104L));
            insertArchive(project, LocalDate.now().plusYears(15), "DA-2026-0005", manifest);

            Map<Long, String> locked = assertDoesNotThrow(() -> ask(104L),
                    "一行写坏的清单不该让整个文件管理页删不了任何东西");
            assertEquals(Set.of(104L), locked.keySet());
        }

        @Test
        @DisplayName("🔴 只报【本次要删的】那些编号 —— 归档件清单里有几十个不相干的 file_id")
        void onlyTheFilesBeingDeletedAreReported() {
            Long project = insertProject(null);
            insertArchive(project, LocalDate.now().plusYears(30), "DA-2026-0006",
                    List.of(manifestItem(105L), manifestItem(999L)));

            assertEquals(Set.of(105L), ask(105L).keySet(),
                    "把 999 也报出来的话，用户会读到一句「文件 999 在保留期内」，而他删的是 105");
        }

        @Test
        @DisplayName("空集合 / null / 含 null 的集合都不发 SQL、都返回空 Map")
        void degenerateArgumentsYieldAnEmptyAnswer() {
            assertTrue(checker.findLockedFiles(List.of()).isEmpty());
            assertTrue(checker.findLockedFiles(null).isEmpty());

            List<Long> withNull = new ArrayList<>();
            withNull.add(null);
            assertTrue(checker.findLockedFiles(withNull).isEmpty(),
                    "null 进了 IN (…) 之后不同驱动的表现不一致，而 infra_file.id 是主键不可能为 null");
        }

        @Test
        @DisplayName("🔴 别的机构的档案不锁本机构的文件（本类刻意不走 executeIgnore）")
        void anotherTenantsArchiveDoesNotLockThisTenantsFile() {
            TenantContextHolder.setTenantId(TENANT + 1);
            Long otherProject = insertProject(null);
            insertArchive(otherProject, LocalDate.now().plusYears(30), "DA-OTHER",
                    List.of(manifestItem(106L)));

            assertTrue(ask(106L).isEmpty(),
                    "用别人的保留期锁自己的文件、或者反过来放掉自己的档案，两个都是错的");
        }
    }

    // =========================================================================
    // ② 已定稿报告自己那一串（MVP 里真正在保护东西的是这一支）
    // =========================================================================

    @Nested
    @DisplayName("② 报告交付物：判据是「不是草稿」，不是「已定稿」")
    class ReportDeliverables {

        @Test
        @DisplayName("定稿报告的 Word / Excel / PDF 三个都锁")
        void aFinalizedReportsDeliverablesAreLocked() {
            Long project = insertProject(null);
            insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(), 200L, 201L, 202L);

            assertEquals(Set.of(200L, 201L, 202L), ask(200L, 201L, 202L).keySet());
        }

        @Test
        @DisplayName("🔴 草稿报告的交付物【不锁】—— 还在改的稿子，删掉它是正常编辑动作")
        void aDraftReportsDeliverablesAreNotLocked() {
            Long project = insertProject(null);
            insertReport(project, QlzgReportStatusEnum.DRAFT.getStatus(), 203L, 204L, 205L);

            assertTrue(ask(203L, 204L, 205L).isEmpty());
        }

        @Test
        @DisplayName("🔴 已作废报告的交付物【同样锁】—— 「为什么作废」本身就是审计对象")
        void aVoidedReportsDeliverablesAreStillLocked() {
            Long project = insertProject(null);
            insertReport(project, QlzgReportStatusEnum.VOIDED.getStatus(), 206L, null, null);

            assertEquals(Set.of(206L), ask(206L).keySet(),
                    "判据写成 status == FINALIZED 的话，作废报告的档案会被放出去，"
                            + "而「作废」恰好是最容易被质询的一类");
        }

        @Test
        @DisplayName("🔴 那对括号真的在：草稿的 Excel 不锁、定稿的 Word 锁")
        void theOrGroupIsActuallyParenthesised() {
            Long project = insertProject(null);
            // 草稿报告的 excel_file_id = 300
            insertReport(project, QlzgReportStatusEnum.DRAFT.getStatus(), null, 300L, null);
            // 定稿报告的 word_file_id = 301
            insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(), 301L, null, null);

            assertEquals(Set.of(301L), ask(300L, 301L).keySet(),
                    "少一对括号时 SQL 是 status <> 'DRAFT' AND word IN (…) OR excel IN (…) OR pdf IN (…)，"
                            + "AND 结合得更紧 —— 于是草稿那行会从 excel 那一支漏进来被锁上，"
                            + "而 Mock 出来的 selectList 对两种 SQL 返回同一个 List，断言照样绿");
        }

        @Test
        @DisplayName("🔴 归档理由优先于报告理由：同一份文件两处都命中时只说档案号")
        void theArchiveReasonWinsOverTheReportReason() {
            Long project = insertProject(null);
            insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(), 302L, null, null);
            insertArchive(project, LocalDate.now().plusYears(30), "DA-2026-0007",
                    List.of(manifestItem(302L)));

            Map<Long, String> locked = ask(302L);
            assertEquals(1, locked.size());
            assertTrue(locked.get(302L).contains("DA-2026-0007"),
                    "归档清单是更权威的那一份判定（它带 sha256 与到期日），"
                            + "而两个理由一起拼出来的文案会长到没法读：" + locked.get(302L));
        }
    }

    // =========================================================================
    // ③ 版本行与溯源行
    // =========================================================================

    @Nested
    @DisplayName("③ 版本行与溯源行：跟着所属报告的状态走")
    class VersionsAndProvenance {

        @Test
        @DisplayName("定稿报告的历史版本文件也锁 —— 定稿之后改报告是新建版本、不改原件")
        void aVersionOfAFinalizedReportIsLocked() {
            Long project = insertProject(null);
            Long report = insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(),
                    null, null, null);
            insertVersion(report, 400L, 401L, null);

            assertEquals(Set.of(400L, 401L), ask(400L, 401L).keySet());
        }

        @Test
        @DisplayName("🔴 草稿报告的版本文件【不锁】：那一版是正在改的稿子")
        void aVersionOfADraftReportIsNotLocked() {
            Long project = insertProject(null);
            Long report = insertReport(project, QlzgReportStatusEnum.DRAFT.getStatus(),
                    null, null, null);
            insertVersion(report, 402L, null, null);

            assertTrue(ask(402L).isEmpty(),
                    "版本行自己不带报告状态，必须回查报告；不回查的话「上传错了一版」就没有出口了");
        }

        @Test
        @DisplayName("溯源快照跟着报告状态：定稿锁、草稿不锁、report_id 为空不锁")
        void provenanceFollowsItsReport() {
            Long project = insertProject(null);
            Long finalized = insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(),
                    null, null, null);
            Long draft = insertReport(project, QlzgReportStatusEnum.DRAFT.getStatus(),
                    null, null, null);
            insertProvenance(finalized, 403L);
            insertProvenance(draft, 404L);
            insertProvenance(null, 405L);

            assertEquals(Set.of(403L), ask(403L, 404L, 405L).keySet(),
                    "report_id 可空是脚本 15 放开的（I3 阶段报告行还不存在），"
                            + "那种溯源行不属于任何一份档案");
        }

        @Test
        @DisplayName("🔴 命中的溯源行【全都】没有 report_id 时不炸 —— 这一条钉的是那个空 Map 的可变性")
        void provenanceRowsWithoutAnyReportIdDoNotBlowUp() {
            Long project = insertProject(null);
            insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(), null, null, null);
            // 待删的这一份只被 report_id IS NULL 的溯源行指着：
            // reportsByIds 滤掉 null 之后 wanted 是【空集】，于是走它的空分支
            insertProvenance(null, 406L);
            insertProvenance(null, 406L);

            // 🔴 修好之前这里抛 NullPointerException：空分支返回的是 Map.of()，
            //    而 ImmutableCollections.MapN 的 get 头一句就是 Objects.requireNonNull(key)，
            //    调用点拿的却是【未过滤的】row.getReportId()。
            //    用户看到的是删除文件时一个 500「系统异常」，而真相是「这些文件谁也没锁」
            assertTrue(ask(406L).isEmpty(), "没有 report_id 的溯源行不属于任何档案，不锁");
        }
    }

    // =========================================================================
    // ④ 委托合同与工作底稿：锁范围是「该项目下已有报告定稿」
    // =========================================================================

    @Nested
    @DisplayName("④ 委托合同与资料：只有【已有报告定稿】的项目才锁")
    class ProjectScopedLocks {

        @Test
        @DisplayName("刚立项、还没出过报告的项目，它的委托合同与资料都删得掉")
        void aProjectWithoutAnyFinalizedReportDoesNotLock() {
            Long project = insertProject(500L);
            insertReport(project, QlzgReportStatusEnum.DRAFT.getStatus(), null, null, null);
            insertMaterial(project, 501L);

            assertTrue(ask(500L, 501L).isEmpty(),
                    "合同与资料的锁范围不是「全部项目」：一个还没出过报告的项目，"
                            + "它的合同还不是档案，而「上传错文件」必须留一个出口");
        }

        @Test
        @DisplayName("项目下一有报告定稿，合同与资料立刻进锁")
        void aFinalizedReportExtendsTheLockToContractAndMaterials() {
            Long project = insertProject(502L);
            insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(), null, null, null);
            insertMaterial(project, 503L);

            assertEquals(Set.of(502L, 503L), ask(502L, 503L).keySet());
        }

        @Test
        @DisplayName("🔴 作废报告【同样】把项目拉进锁范围")
        void aVoidedReportAlsoExtendsTheLock() {
            Long project = insertProject(504L);
            insertReport(project, QlzgReportStatusEnum.VOIDED.getStatus(), null, null, null);
            insertMaterial(project, 505L);

            assertEquals(Set.of(504L, 505L), ask(504L, 505L).keySet());
        }

        @Test
        @DisplayName("🔴 只有【版本行】命中时也要能把项目拉进锁范围 —— 这一条钉的是执行顺序")
        void aVersionRowAloneExtendsTheLockToTheProject() {
            Long project = insertProject(506L);
            // 报告自己的三个文件都不在本次待删集合里，所以 lockByFinalizedReport 捞不到它
            Long report = insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(),
                    null, null, null);
            insertVersion(report, 507L, null, null);
            insertMaterial(project, 508L);

            assertEquals(Set.of(506L, 507L, 508L), ask(506L, 507L, 508L).keySet(),
                    "lockByProjectContract / lockByMaterial 读的是前三支攒下来的 archivedProjectIds，"
                            + "把它们排到 lockByVersion 之前，这个项目的合同与资料就会静默放出去");
        }

        @Test
        @DisplayName("🔴 只有【溯源行】命中时同样要能把项目拉进锁范围")
        void aProvenanceRowAloneExtendsTheLockToTheProject() {
            Long project = insertProject(509L);
            Long report = insertReport(project, QlzgReportStatusEnum.FINALIZED.getStatus(),
                    null, null, null);
            insertProvenance(report, 510L);

            assertEquals(Set.of(509L, 510L), ask(509L, 510L).keySet());
        }

        @Test
        @DisplayName("别的项目的合同与资料不跟着锁")
        void otherProjectsAreUntouched() {
            Long locked = insertProject(511L);
            insertReport(locked, QlzgReportStatusEnum.FINALIZED.getStatus(), null, null, null);
            Long free = insertProject(512L);
            insertMaterial(free, 513L);

            Map<Long, String> answer = ask(511L, 512L, 513L);
            assertEquals(Set.of(511L), answer.keySet());
            assertFalse(answer.containsKey(512L));
            assertFalse(answer.containsKey(513L));
        }
    }

}
