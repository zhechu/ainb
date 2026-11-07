package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewWaiverMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import cn.enlev.ainb.module.system.api.permission.PermissionApi;
import cn.enlev.ainb.module.system.api.permission.RoleApi;
import cn.enlev.ainb.module.system.api.permission.dto.RoleRespDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;

import java.lang.reflect.RecordComponent;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_CONFIG_CONCURRENT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_OFF_UNTRACED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_WAIVER_ACK_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_WAIVER_REASON_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link QlzgReviewWaiverServiceImpl} 的单元测试 —— 测试 #29②③ 与 #34③④ 的落点
 *
 * <h3>🔴 这一份钉的是「档案能不能被念出来」，不是「接口返不返 200」</h3>
 * 这张表是我方<b>唯一的抗辩基础</b>：三年后客户投诉「你们的系统没查出这份报告的问题」，
 * 要能回答「本机构于某日由某人（某角色）决定关闭机器复核，理由是〈原文〉，
 * 当时看到的告知是〈原文〉」。这句话的每一个成分都对应一列，
 * 而<b>每一列写错的形状都是「存进去了、看着正常、念出来是假的」</b> ——
 * 所以断言一律断到列的<b>值</b>，不断到「调用过 insert」。
 *
 * <h3>🔴 {@code ack_text} 那一条必须是 {@code assertEquals}，不能是 {@code contains}</h3>
 * 测试 #34④ 的原话是「落库内容与当时界面文案<b>逐字相等</b>」。
 * 用 {@code contains} 的话，一份被截断的、被改过标点的、被前端回传覆盖的快照都能过 ——
 * 而 {@code QlzgReviewNoticeText} 类注释里写着：那段文字被削弱
 * （比如删掉「不改变、不减轻、也不替代」那一句）的效果，
 * 等同于把 V4 那道代码硬锁撤了之后<b>什么也没补上</b>，且这次连报错都没有。
 *
 * <h3>🔴 {@code requireTraced} 的参照时刻是报告的 {@code createTime}，不是 {@code now()}</h3>
 * 被测类的类注释第二条把这个场景写得很具体，{@link Trace#orgRowStillAuthorizesAfterRestore}
 * 就是照它搭的：机构级 OFF 之下创建的报告，三个月后机构恢复了 ENFORCE，
 * 那份报告<b>仍然</b>定得了稿。改成 {@code now()} 的话它永远定不了稿，
 * 报错说「没有留痕」，而明明有一行、且那一行正是当初授权它的行。
 *
 * @author 走进新时代
 */
@DisplayName("复核降级留痕：一行档案要能被 30 年后的人念出来")
class QlzgReviewWaiverServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final Long USER_ID = 9001L;
    private static final Long PROJECT_ID = 1024L;
    private static final Long REPORT_ID = 3072L;

    /** 一次机构级变更的生效时刻。🔴 由调用方给，Service 里不许自己取 now() */
    private static final LocalDateTime AT = LocalDateTime.of(2026, 3, 14, 10, 0, 0);

    /** 恰好 {@link QlzgReviewWaiverDO#REASON_MIN_LENGTH} 个字（10 个） */
    private static final String REASON_EXACTLY_MIN = "编号沿用改制前旧序列";
    /** 比下限少一个字（9 个） */
    private static final String REASON_TOO_SHORT = "编号沿用改制前旧序";

    @Mock
    private QlzgReviewWaiverMapper qlzgReviewWaiverMapper;
    @Mock
    private PermissionApi qlzgPermissionApi;
    @Mock
    private RoleApi qlzgRoleApi;

    @InjectMocks
    private QlzgReviewWaiverServiceImpl service;

    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach
    void setUp() {
        // 🔴 lenient：只有真去写行的用例才用得上这两个桩（requireTraced 那几条一次都不写），
        //    而 STRICT_STUBS 会把用不上的桩直接报成失败
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.setTenantId(null);
        security.close();
    }

    // ==================== 一、#29② 这一行要能回答「谁、在哪一级、什么时候」 ====================

    @Nested
    @DisplayName("#29② 落库形状")
    class Record {

        @Test
        @DisplayName("🔴 waived_by 取自安全上下文、waive_scope 记明是哪一级、rejected=0、effective_from 是调用方给的那一刻")
        void writesWhoWhichLevelAndWhen() {
            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.ADVISORY,
                    REASON_EXACTLY_MIN, false, false));

            QlzgReviewWaiverDO row = insertedRow();
            assertEquals(USER_ID, row.getWaivedBy(),
                    "waived_by 空着或写着别人，《资产评估法》第二十六条要的「责任落到人」就没了落点。"
                            + "🔴 它刻意不是入参 —— QlzgReviewWaiverRecord 的类注释第 ① 条");
            assertEquals(QlzgWaiveScopeEnum.ORG.getScope(), row.getWaiveScope(),
                    "没记明是哪一级关的：机构级降级影响之后新建的全部报告，"
                            + "报告级只影响一份，档案里分不清就等于分不清责任范围");
            assertEquals(TENANT_ID, row.getScopeRefId());
            assertNull(row.getReportId(), "ORG 行的 report_id 按 DDL 必须是 NULL");
            assertNull(row.getProjectId(), "ORG 行的 project_id 按 DDL 必须是 NULL");
            assertEquals(QlzgReviewModeEnum.ENFORCE.getMode(), row.getFromMode());
            assertEquals(QlzgReviewModeEnum.ADVISORY.getMode(), row.getToMode());
            assertEquals(0, row.getRejected(), "一次成功的变更被标成了程序性拒绝");
            assertEquals(AT, row.getEffectiveFrom(),
                    "effective_from 不是调用方给的那一刻：它必须与「撤销旧行的 effective_to」"
                            + "和「配置列的更新时刻」共用同一个时间戳，"
                            + "各取一次 now() 会差几毫秒，于是存在一个瞬间两边都对不上");
        }

        @Test
        @DisplayName("🔴 报告级与项目级的行照样填 project_id —— 它是「承办评估师」自检与统计分组的入口")
        void reportRowCarriesProjectId() {
            service.record(new QlzgReviewWaiverRecord(QlzgWaiveScopeEnum.REPORT, REPORT_ID,
                    REPORT_ID, PROJECT_ID, QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    REASON_EXACTLY_MIN, false, false, AT));

            QlzgReviewWaiverDO row = insertedRow();
            assertEquals(REPORT_ID, row.getReportId());
            assertEquals(PROJECT_ID, row.getProjectId(),
                    "REPORT 行漏填 project_id 的话，checkableAgainstProjectAppraisers() 那条自检没有入口，"
                            + "「这个机构有多少份报告被降级过」的统计也会少一批行 —— 两者都【不报错】");
        }

        @Test
        @DisplayName("理由存原文、不 trim —— 这一列的性质是「他当时填的那段话」")
        void reasonIsStoredVerbatim() {
            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    "  " + REASON_EXACTLY_MIN + "  ", false, false));

            assertEquals("  " + REASON_EXACTLY_MIN + "  ", insertedRow().getReason(),
                    "trim 只用于【判】最短字数，不用于【存】：存的是档案，"
                            + "改了原文就等于替当事人重写他说过的话");
        }

        @Test
        @DisplayName("🔴 拿不到登录人 → 响亮地失败，绝不写一行没有主人的留痕")
        void missingLoginUserFailsLoudly() {
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                            REASON_EXACTLY_MIN, false, false)));

            assertTrue(ex.getMessage().contains("waived_by"),
                    "报错没说清是哪一列：交给 MyBatis 去撞 NOT NULL 约束的话，"
                            + "排查方向会整个跑到数据库上去");
            verify(qlzgReviewWaiverMapper, never()).insert(any(QlzgReviewWaiverDO.class));
        }

        @Test
        @DisplayName("角色快照按 id 升序 —— Set 的迭代顺序不保证，两行会看着像两个人做的")
        void roleSnapshotIsSortedById() {
            givenRoles(role(3L, "资产评估师"), role(1L, "技术负责人"), role(2L, "质量总监"));

            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    REASON_EXACTLY_MIN, false, false));

            assertEquals("技术负责人,质量总监,资产评估师", insertedRow().getWaivedByRole(),
                    "没排序的话同一个人做两次同样的变更，两行可能一个是「技术负责人,评估师」"
                            + "另一个是「评估师,技术负责人」—— 在档案里这看起来像两个人");
        }

        @Test
        @DisplayName("🔴 角色名超宽截断后加「等」，不撞 varchar(64)")
        void roleSnapshotTruncatesInsteadOfHittingTheColumnWidth() {
            givenRoles(role(1L, "质".repeat(35)), role(2L, "控".repeat(35)));

            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    REASON_EXACTLY_MIN, false, false));

            String snapshot = insertedRow().getWaivedByRole();
            assertEquals("质".repeat(35) + "等", snapshot);
            assertTrue(snapshot.length() <= 64,
                    "超宽在 MySQL 严格模式下抛 Data too long，于是一次【合法的】档位变更"
                            + "因为「这个人挂了四个角色」而失败，报错指着数据库、不指着角色数量");
        }

        @Test
        @DisplayName("一个角色都没有 → 快照为 null（列本身可空），不是空串")
        void noRolesMeansNullSnapshot() {
            when(qlzgPermissionApi.getUserRoleIdListByUserId(USER_ID)).thenReturn(Set.of());

            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    REASON_EXACTLY_MIN, false, false));

            assertNull(insertedRow().getWaivedByRole());
            verifyNoInteractions(qlzgRoleApi);
        }
    }

    // ==================== 二、#34④ ack_text 逐字快照 ====================

    @Nested
    @DisplayName("#34④ 告知文案的逐字快照")
    class AckText {

        @Test
        @DisplayName("🔴 法定业务 + 降级 + 已勾选 → ack_text 与那份唯一权威的文案【逐字相等】")
        void statutoryDowngradeSnapshotsTheTextVerbatim() {
            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    REASON_EXACTLY_MIN, true, true));

            QlzgReviewWaiverDO row = insertedRow();
            assertEquals(QlzgReviewNoticeText.STATUTORY_ACK_TEXT, row.getAckText(),
                    "🔴 必须是 assertEquals 而不是 contains：一份被截断的、被改过标点的快照都能过 contains，"
                            + "而 #34④ 的原话是「逐字相等」。界面文案会改，"
                            + "30 年后要能还原「他当时看到的究竟是什么」");
            assertEquals(QlzgReviewWaiverDO.FLAG_TRUE, row.getStatutoryAcknowledged());
        }

        @Test
        @DisplayName("🔴 非法定业务的降级【不】快照告知 —— ack_text 非空 ⟺ 这是一次法定业务的知情降级")
        void nonStatutoryDowngradeLeavesAckTextNull() {
            service.record(orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                    REASON_EXACTLY_MIN, false, false));

            assertNull(insertedRow().getAckText(),
                    "写上去的话那个等价关系就没了，而它正是「本机构历史上对法定业务做过几次知情降级」"
                            + "能一句 SQL 查出来的原因");
        }

        @Test
        @DisplayName("🔴 恢复到 ENFORCE 不要求勾选、也不快照 —— 那是一份自相矛盾的档案")
        void restoringToEnforceDoesNotSnapshot() {
            service.record(orgCmd(QlzgReviewModeEnum.OFF, QlzgReviewModeEnum.ENFORCE,
                    REASON_EXACTLY_MIN, true, true));

            QlzgReviewWaiverDO row = insertedRow();
            assertNull(row.getAckText(),
                    "一次恢复没有放弃任何控制。存下去的话，30 年后念这一行的人读到的是"
                            + "「他确认了关闭告知」，配的却是 to_mode='ENFORCE' —— 相反的意思");
        }

        @Test
        @DisplayName("🔴 快照取自后端那一份常量，不接受任何外部输入 —— VO 上压根没有 ackText 字段")
        void theTextHasExactlyOneSource() {
            // 这一条不是行为测试，是【结构】测试：#34④ 的「逐字相等」只有在文案只有一个来源时才可验证。
            // 一旦前端自己写一份、后端快照另一份，这个断言就退化成
            // 「后端存下来的等于后端自己的常量」，一句恒真的废话
            List<RecordComponent> components =
                    List.of(QlzgReviewWaiverRecord.class.getRecordComponents());
            assertTrue(components.stream().noneMatch(c -> c.getName().toLowerCase().contains("acktext")),
                    "QlzgReviewWaiverRecord 上出现了 ackText 入参：一个改过的客户端就能把【任意文本】"
                            + "存进「我方唯一的抗辩基础」那一列");
        }
    }

    // ==================== 三、程序性拒绝也要留痕 ====================

    @Nested
    @DisplayName("程序性拒绝：拒绝也是一次「谁想关掉复核」的事实")
    class Rejection {

        @Test
        @DisplayName("🔴 理由不够长 → 抛 REVIEW_WAIVER_REASON_REQUIRED，且【先】落一行 rejected=1")
        void shortReasonIsRejectedAndTraced() {
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.assertProcedurallyCompleteAndTrace(
                            orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                                    REASON_TOO_SHORT, false, false)));

            assertEquals(REVIEW_WAIVER_REASON_REQUIRED.getCode(), ex.getCode());
            QlzgReviewWaiverDO row = insertedRow();
            assertEquals(QlzgReviewWaiverDO.FLAG_TRUE, row.getRejected());
            assertEquals(USER_ID, row.getWaivedBy(), "被拒的那一行同样要落到人");
            assertEquals(REASON_TOO_SHORT, row.getReason());
            assertNull(row.getAckText(),
                    "被拒的行里出现告知文案快照，恰恰说明那次尝试【没有】经过告知确认");
        }

        @Test
        @DisplayName("🔴 没填理由 → reason 写空串而不是 null（列是 NOT NULL，而这正是最常见的一次调用）")
        void missingReasonBecomesEmptyStringNotNull() {
            assertThrows(ServiceException.class,
                    () -> service.assertProcedurallyCompleteAndTrace(
                            orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                                    null, false, false)));

            assertEquals("", insertedRow().getReason(),
                    "写 null 会撞 NOT NULL 约束，于是「有人试图关掉复核」这件事一个字都没留下，"
                            + "而抛出来的是 SQLException 不是那句人能读懂的报错");
        }

        @Test
        @DisplayName("🔴 #34④ 法定业务未勾选告知 → REVIEW_WAIVER_ACK_REQUIRED（「你还没确认」，不是「不许」）")
        void statutoryWithoutAcknowledgementIsRejected() {
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.assertProcedurallyCompleteAndTrace(
                            orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                                    REASON_EXACTLY_MIN, true, false)));

            assertEquals(REVIEW_WAIVER_ACK_REQUIRED.getCode(), ex.getCode(),
                    "V5 三轮要求 3 撤回了 V4 的 REVIEW_MODE_LOCKED_STATUTORY（法定评估不许降级那道代码硬锁），"
                            + "替代控制就是「告知 + 必须勾选 + 逐字留痕」这一套。"
                            + "报成「不许」等于把撤回的那道锁又装回去了");
            assertEquals(QlzgReviewWaiverDO.FLAG_TRUE, insertedRow().getRejected());
            assertEquals(0, insertedRow().getStatutoryAcknowledged());
        }

        @Test
        @DisplayName("理由与告知两个都缺 → 先报理由（那条总是成立的，用户改完一次就能看到下一条）")
        void reasonIsReportedBeforeAcknowledgement() {
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.assertProcedurallyCompleteAndTrace(
                            orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                                    REASON_TOO_SHORT, true, false)));

            assertEquals(REVIEW_WAIVER_REASON_REQUIRED.getCode(), ex.getCode(),
                    "反过来报的话用户先勾了告知、才发现理由也没填 —— 两次往返");
        }

        @Test
        @DisplayName("程序完整 → 一行都不插（配置页的历史列表里不该有与「有人想关掉复核」无关的噪音）")
        void completeSubmissionWritesNothingHere() {
            assertDoesNotThrow(() -> service.assertProcedurallyCompleteAndTrace(
                    orgCmd(QlzgReviewModeEnum.ENFORCE, QlzgReviewModeEnum.OFF,
                            REASON_EXACTLY_MIN, false, false)));

            verify(qlzgReviewWaiverMapper, never()).insert(any(QlzgReviewWaiverDO.class));
        }

        @Test
        @DisplayName("🔴 被拒的行【不】被后续的撤销回填 —— 它从来没有生效过")
        void rejectedRowsAreNeverBackfilled() {
            QlzgReviewWaiverDO rejected = waiverRow(QlzgReviewModeEnum.OFF, AT, null);
            rejected.setRejected(QlzgReviewWaiverDO.FLAG_TRUE);
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(rejected));

            assertEquals(0, service.revokeInEffect(QlzgWaiveScopeEnum.ORG, TENANT_ID, AT, USER_ID));
            verify(qlzgReviewWaiverMapper, never())
                    .revoke(anyLong(), any(), anyLong(), any());
            assertNull(rejected.getEffectiveTo(),
                    "给它写一个 effective_to 等于在档案里承认它曾经授权过什么，"
                            + "而它恰恰是一次【没有】经过告知确认的尝试");
        }
    }

    // ==================== 四、撤销旧行 ====================

    @Nested
    @DisplayName("撤销：只碰真在生效期内的成功行")
    class Revoke {

        @Test
        @DisplayName("在生效期内的成功行被回填 effective_to，且用的是同一个时刻")
        void inEffectRowIsRevokedWithTheSameTimestamp() {
            QlzgReviewWaiverDO live = waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(30), null);
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(live));
            when(qlzgReviewWaiverMapper.revoke(live.getId(), AT, USER_ID, AT)).thenReturn(1);

            assertEquals(1, service.revokeInEffect(QlzgWaiveScopeEnum.ORG, TENANT_ID, AT, USER_ID));
            verify(qlzgReviewWaiverMapper).revoke(live.getId(), AT, USER_ID, AT);
        }

        @Test
        @DisplayName("长期有效（effective_to 为 NULL）的行同样算在生效期内")
        void openEndedRowIsInEffect() {
            QlzgReviewWaiverDO live = waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(30), null);
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(live));
            when(qlzgReviewWaiverMapper.revoke(anyLong(), any(), anyLong(), any())).thenReturn(1);

            assertEquals(1, service.revokeInEffect(QlzgWaiveScopeEnum.ORG, TENANT_ID, AT, USER_ID),
                    "把「终点为空」判成「不在生效期」的话，机构级降级的留痕永远撤不掉，"
                            + "于是同一作用域下会攒出一堆互相矛盾的 OFF 行");
        }

        @Test
        @DisplayName("已经撤销过的行不再碰一次")
        void alreadyRevokedRowIsSkipped() {
            QlzgReviewWaiverDO gone = waiverRow(QlzgReviewModeEnum.OFF,
                    AT.minusDays(60), AT.minusDays(30));
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(gone));

            assertEquals(0, service.revokeInEffect(QlzgWaiveScopeEnum.ORG, TENANT_ID, AT, USER_ID));
            verify(qlzgReviewWaiverMapper, never()).revoke(anyLong(), any(), anyLong(), any());
        }

        @Test
        @DisplayName("🔴 CAS 返回 0 → REVIEW_MODE_CONFIG_CONCURRENT，不静默成功")
        void concurrentRevokeIsReported() {
            QlzgReviewWaiverDO live = waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(30), null);
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(live));
            when(qlzgReviewWaiverMapper.revoke(anyLong(), any(), anyLong(), any())).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.revokeInEffect(QlzgWaiveScopeEnum.ORG, TENANT_ID, AT, USER_ID));

            assertEquals(REVIEW_MODE_CONFIG_CONCURRENT.getCode(), ex.getCode(),
                    "静默成功的话，本次变更的时间戳与那一行的 effective_to 就不是同一个时刻，"
                            + "于是存在一段「两边都对不上」的区间 —— 30 年后调档案的人看不出这是并发，"
                            + "只会认为记录自相矛盾");
        }
    }

    // ==================== 五、#34③ requireTraced：OFF 的报告必须找得到授权它的那一行 ====================

    @Nested
    @DisplayName("#34③ requireTraced")
    class Trace {

        @Test
        @DisplayName("不是 OFF 的报告直接放行，一次库都不查")
        void nonOffReportNeedsNoTrace() {
            QlzgReportDO report = offReport();
            report.setReviewModeEffective(QlzgReviewModeEnum.ENFORCE.getMode());

            assertDoesNotThrow(() -> service.requireTraced(report));
            verifyNoInteractions(qlzgReviewWaiverMapper);
        }

        @Test
        @DisplayName("报告上记着 review_waiver_id 且那一行确实授权了 OFF → 放行")
        void waiverIdOnTheReportAuthorizes() {
            QlzgReportDO report = offReport();
            report.setReviewWaiverId(555L);
            when(qlzgReviewWaiverMapper.selectById(555L))
                    .thenReturn(waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(1), null));

            assertDoesNotThrow(() -> service.requireTraced(report));
        }

        @Test
        @DisplayName("报告级留痕（②）授权 → 放行")
        void reportLevelRowAuthorizes() {
            QlzgReportDO report = offReport();
            when(qlzgReviewWaiverMapper.selectTracedCandidatesByReportId(REPORT_ID))
                    .thenReturn(List.of(waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(1), null)));

            assertDoesNotThrow(() -> service.requireTraced(report));
        }

        @Test
        @DisplayName("🔴 机构级那一行在报告创建之后被撤销了，报告【照样】定得了稿 —— 参照时刻是 createTime")
        void orgRowStillAuthorizesAfterRestore() {
            // 类注释第二条那个场景，逐字搭出来：
            //   报告创建于 2026-03-14（机构级 OFF 之下），
            //   2026-06-01 机构恢复了 ENFORCE（那一行被回填 effective_to），
            //   今天是 2026-11-03 —— 那一行早已「不在生效期」
            QlzgReportDO report = offReport();
            report.setCreateTime(AT);
            givenNoReportOrProjectLevelRow();
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(waiverRow(QlzgReviewModeEnum.OFF,
                            AT.minusMonths(2), AT.plusMonths(3))));

            assertDoesNotThrow(() -> service.requireTraced(report),
                    "🔴 用 now() 判生效期的后果是实的：R 的档位仍然是 OFF、仍然不需要跑复核，"
                            + "但按 now() 那一行「不在生效期」，于是 R 【永远定不了稿】，"
                            + "报错说「没有留痕」，而明明有一行、且那一行正是当初授权它的行");
        }

        @Test
        @DisplayName("🔴 但创建【之前】就已被撤销的行不算授权 —— 收窄到 createTime 不等于放宽成「有过就算」")
        void rowRevokedBeforeCreationDoesNotAuthorize() {
            QlzgReportDO report = offReport();
            report.setCreateTime(AT);
            givenNoReportOrProjectLevelRow();
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(waiverRow(QlzgReviewModeEnum.OFF,
                            AT.minusMonths(6), AT.minusMonths(3))));

            assertEquals(REVIEW_OFF_UNTRACED.getCode(), codeOfFailure(report),
                    "报告创建那一刻机构已经恢复 ENFORCE 了，它拿到的档位不该是 OFF —— "
                            + "真出现了就是有人绕过 Service 直接改过库");
        }

        @Test
        @DisplayName("🔴 一行【被程序性拒绝】的尝试不是放行依据，即使它的 to_mode 也写着 OFF")
        void rejectedRowDoesNotAuthorize() {
            QlzgReportDO report = offReport();
            QlzgReviewWaiverDO rejected = waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(1), null);
            rejected.setRejected(QlzgReviewWaiverDO.FLAG_TRUE);
            when(qlzgReviewWaiverMapper.selectTracedCandidatesByReportId(REPORT_ID))
                    .thenReturn(List.of(rejected));
            givenNoProjectOrOrgRow();

            assertEquals(REVIEW_OFF_UNTRACED.getCode(), codeOfFailure(report),
                    "不排掉它的话，一次「没填理由被拒」的降级尝试就成了放行依据，"
                            + "而那次尝试恰恰是【没有】经过告知确认的");
        }

        @Test
        @DisplayName("🔴 一行 OFF → ENFORCE 的【恢复】记录不是放行依据")
        void restoreRowDoesNotAuthorize() {
            QlzgReportDO report = offReport();
            when(qlzgReviewWaiverMapper.selectTracedCandidatesByReportId(REPORT_ID))
                    .thenReturn(List.of(waiverRow(QlzgReviewModeEnum.ENFORCE, AT.minusDays(1), null)));
            givenNoProjectOrOrgRow();

            assertEquals(REVIEW_OFF_UNTRACED.getCode(), codeOfFailure(report),
                    "只判生效期的话，「本机构决定恢复强制复核」这句话"
                            + "成了「这份报告不用跑复核」的理由");
        }

        @Test
        @DisplayName("review_waiver_id 指向一行不存在的留痕 → 落到 ②③ 兜底，那里有真授权行就放行")
        void danglingWaiverIdFallsBackToTheScan() {
            QlzgReportDO report = offReport();
            report.setReviewWaiverId(555L);
            when(qlzgReviewWaiverMapper.selectById(555L)).thenReturn(null);
            when(qlzgReviewWaiverMapper.selectTracedCandidatesByReportId(REPORT_ID))
                    .thenReturn(List.of(waiverRow(QlzgReviewModeEnum.OFF, AT.minusDays(1), null)));

            assertDoesNotThrow(() -> service.requireTraced(report),
                    "直接抛「没有留痕」是一句假话：库里确实有一行授权了它，"
                            + "只是报告上那个指针坏了。先兜底再看，找不到才抛");
        }

        @Test
        @DisplayName("🔴 #34③ 那一行被删掉 → REVIEW_OFF_UNTRACED，一份 OFF 的报告定不了稿")
        void nothingAuthorizesItAtAll() {
            QlzgReportDO report = offReport();
            givenNoReportOrProjectLevelRow();
            givenNoProjectOrOrgRow();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.requireTraced(report));

            assertEquals(REVIEW_OFF_UNTRACED.getCode(), ex.getCode(),
                    "《资产评估法》第二十六条要求责任落到人，"
                            + "无法回答「谁在什么时候决定不跑」就不允许出稿");
        }

        @Test
        @DisplayName("report 为 null 时不抛 NPE —— 调用方已经在更早的地方判过报告存在")
        void nullReportIsANoOp() {
            assertDoesNotThrow(() -> service.requireTraced(null));
            verifyNoInteractions(qlzgReviewWaiverMapper);
        }
    }

    // ==================== 夹具 ====================

    private static QlzgReviewWaiverRecord orgCmd(QlzgReviewModeEnum from, QlzgReviewModeEnum to,
                                                 String reason, boolean statutory, boolean acknowledged) {
        return new QlzgReviewWaiverRecord(QlzgWaiveScopeEnum.ORG, TENANT_ID, null, null,
                from, to, reason, statutory, acknowledged, AT);
    }

    private static QlzgReviewWaiverDO waiverRow(QlzgReviewModeEnum toMode,
                                                LocalDateTime from, LocalDateTime to) {
        QlzgReviewWaiverDO row = new QlzgReviewWaiverDO();
        row.setId(555L);
        row.setWaiveScope(QlzgWaiveScopeEnum.ORG.getScope());
        row.setScopeRefId(TENANT_ID);
        row.setFromMode(QlzgReviewModeEnum.ENFORCE.getMode());
        row.setToMode(toMode.getMode());
        row.setReason(REASON_EXACTLY_MIN);
        row.setWaivedBy(USER_ID);
        row.setStatutoryAcknowledged(0);
        row.setRejected(0);
        row.setEffectiveFrom(from);
        row.setEffectiveTo(to);
        return row;
    }

    /** 一份档位冻结成 OFF 的报告，创建于 {@link #AT} */
    private static QlzgReportDO offReport() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        report.setReviewModeEffective(QlzgReviewModeEnum.OFF.getMode());
        report.setCreateTime(AT);
        return report;
    }

    private static RoleRespDTO role(Long id, String name) {
        RoleRespDTO role = new RoleRespDTO();
        role.setId(id);
        role.setName(name);
        return role;
    }

    private void givenRoles(RoleRespDTO... roles) {
        Set<Long> ids = new LinkedHashSet<>();
        for (RoleRespDTO role : roles) {
            ids.add(role.getId());
        }
        when(qlzgPermissionApi.getUserRoleIdListByUserId(USER_ID)).thenReturn(ids);
        when(qlzgRoleApi.getRoleList(ids)).thenReturn(List.of(roles));
    }

    private void givenNoReportOrProjectLevelRow() {
        when(qlzgReviewWaiverMapper.selectTracedCandidatesByReportId(REPORT_ID)).thenReturn(List.of());
        when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.PROJECT, PROJECT_ID))
                .thenReturn(List.of());
    }

    private void givenNoProjectOrOrgRow() {
        when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.PROJECT, PROJECT_ID))
                .thenReturn(List.of());
        when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                .thenReturn(List.of());
    }

    /** 取本次 insert 的那一行；断言一律断到列的值，不断到「调用过 insert」 */
    private QlzgReviewWaiverDO insertedRow() {
        ArgumentCaptor<QlzgReviewWaiverDO> captor = ArgumentCaptor.forClass(QlzgReviewWaiverDO.class);
        verify(qlzgReviewWaiverMapper).insert(captor.capture());
        return captor.getValue();
    }

    private Integer codeOfFailure(QlzgReportDO report) {
        return assertThrows(ServiceException.class, () -> service.requireTraced(report)).getCode();
    }

}
