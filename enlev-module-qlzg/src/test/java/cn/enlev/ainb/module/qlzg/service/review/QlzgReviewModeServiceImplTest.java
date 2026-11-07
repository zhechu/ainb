package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgOrgReviewConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgProjectReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReportReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgOrgReviewConfigDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgOrgReviewConfigMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROJECT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_CHANGE_BY_APPRAISER;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_CONFIG_CONCURRENT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_REPORT_NOT_DRAFT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_UNCHANGED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_WAIVER_REASON_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link QlzgReviewModeServiceImpl} 的单元测试 —— 三级档位变更
 *
 * <h3>🔴 本类钉得最紧的是<b>三处写入共用同一个时间戳</b>，见 {@link Shape#oneInstantForAllThreeWrites}</h3>
 * 撤销旧留痕的 {@code effective_to}、新留痕的 {@code effective_from}、
 * 以及配置行的 {@code statutory_lock_notice_at} 各自取一次 {@code now()} 会差几毫秒，
 * 于是存在一个瞬间「旧的降级已到终点、新的恢复还没生效」，
 * 而那一瞬间里创建的报告解析出来的档位<b>无从解释</b>。
 * 这个缺陷在测试里的形状是「两次 {@code LocalDateTime.now()} 恰好相同」——
 * 所以断言必须断到<b>两个捕获值相等</b>，不能断到「都非空」。
 *
 * <h3>🔴 三级的流程逐字同形，差别只在「改哪一列」与「from / to 怎么算」</h3>
 * 三处最容易被写成「看着一样、其实不一样」的地方各有一条用例：
 * <ul>
 * <li>机构级的「是不是法定业务」只能问<b>本机构做不做法定业务</b>
 *     （{@link Org#statutoryIsAskedOfTheWholeOrg}）；</li>
 * <li>项目级的 {@code from} / {@code to} 是「之后新建报告会拿到的档位」，<b>不是那一列的字面值</b>
 *     （{@link Project#blankColumnMeansInherit}）；</li>
 * <li>报告级的 {@code from} 取 {@code review_mode_effective}（冻结的那一列），<b>不是</b>
 *     {@code review_mode}（{@link Report#fromIsTheFrozenEffectiveColumn}）。</li>
 * </ul>
 *
 * <h3>⚠️ {@code TransactionTemplate} 是 Mock，回调要手动跑起来</h3>
 * 不打桩的话 {@code execute(...)} 返回 null 且<b>回调一次都不执行</b> ——
 * 于是「事务里那三件事」一条都没跑，而测试照样绿。
 * 这正是「一个永远通过的检查比没有检查更坏」在单元测试里的形状。
 *
 * @author 走进新时代
 */
@DisplayName("三级档位变更：五步同形，差别只在改哪一列")
class QlzgReviewModeServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final Long USER_ID = 9001L;
    private static final Long PROJECT_ID = 1024L;
    private static final Long REPORT_ID = 3072L;
    private static final Long CONFIG_ID = 11L;
    private static final Long WAIVER_ID = 555L;
    private static final Long OTHER_WAIVER_ID = 88L;
    private static final String PROJECT_NO = "PJ-2026-018";
    private static final String REPORT_NO = "RP-2026-0001";
    private static final String REASON = "本机构内控要求二级复核，机器复核与之重复";
    /** 承办评估师本人。🔴 他不是当前登录人 —— 那条校验要拦的是「同一个人」 */
    private static final Long APPRAISER_ID = 7777L;

    @Mock
    private QlzgOrgReviewConfigMapper qlzgOrgReviewConfigMapper;
    @Mock
    private QlzgProjectMapper qlzgProjectMapper;
    @Mock
    private QlzgReportMapper qlzgReportMapper;
    @Mock
    private QlzgReviewWaiverService qlzgReviewWaiverService;
    @Mock
    private QlzgReviewModeResolver qlzgReviewModeResolver;
    @Mock
    private TransactionTemplate transactionTemplate;

    @InjectMocks
    private QlzgReviewModeServiceImpl service;

    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach
    void setUp() {
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
        TenantContextHolder.setTenantId(TENANT_ID);

        // 🔴 不打这一桩的话 execute() 返回 null、回调一次都不跑，
        //    而「事务里那三件事」恰恰是本类最该被测的部分
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation ->
                ((TransactionCallback<?>) invocation.getArgument(0)).doInTransaction(null));
        lenient().when(qlzgReviewWaiverService.record(any())).thenReturn(WAIVER_ID);
        lenient().when(qlzgReviewWaiverService.revokeInEffect(any(), anyLong(), any(), anyLong()))
                .thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.setTenantId(null);
        security.close();
    }

    // ==================== 一、五步的顺序与共用时刻 ====================

    @Nested
    @DisplayName("五步同形")
    class Shape {

        @Test
        @DisplayName("🔴 程序性校验排在事务【之外】——被拒的那一行要活得比随后抛出的异常久")
        void proceduralCheckRunsOutsideTheTransaction() {
            givenOrgConfig("ADVISORY");
            doThrow(exception(REVIEW_WAIVER_REASON_REQUIRED))
                    .when(qlzgReviewWaiverService).assertProcedurallyCompleteAndTrace(any());

            assertThrows(ServiceException.class, () -> service.changeOrgMode(orgVO("OFF", false)));

            verify(transactionTemplate, never()).execute(any());
        }

        @Test
        @DisplayName("🔴 它靠 TransactionTemplate 而不是 @Transactional —— 挂注解的话第 ③ 步会被一起回滚")
        void transactionBoundaryIsWrittenInCodeNotInAnAnnotation() {
            // 结构守卫。行为那一条（proceduralCheckRunsOutsideTheTransaction）只能证明「这次没进事务」，
            // 证明不了「下一个人加上注解之后仍然没进」—— 而加注解恰恰是最顺手的改法：
            // 它看着更简洁，且【所有用例照样绿】，因为回滚只在真数据库上发生
            assertFalse(QlzgReviewModeServiceImpl.class.isAnnotationPresent(Transactional.class),
                    "类上出现了 @Transactional：assertProcedurallyCompleteAndTrace 写的那一行"
                            + "「程序性拒绝」会跟着回滚，于是「有人试图关掉复核」在库里一个字都没留下，"
                            + "且全程没有报错");
            for (Method method : QlzgReviewModeServiceImpl.class.getDeclaredMethods()) {
                assertFalse(method.isAnnotationPresent(Transactional.class),
                        "方法 " + method.getName() + " 上出现了 @Transactional，理由同上");
            }
        }

        @Test
        @DisplayName("🔴 撤销旧行、插新行、写配置列【共用同一个时刻】")
        void oneInstantForAllThreeWrites() {
            QlzgOrgReviewConfigDO config = givenOrgConfig("ADVISORY");
            config.setStatutoryLockNoticeAt(null);
            givenOrgCasSucceeds();
            when(qlzgProjectMapper.countStatutoryActive()).thenReturn(3L);

            service.changeOrgMode(orgVO("OFF", true));

            QlzgReviewWaiverRecord cmd = recordedCmd();
            ArgumentCaptor<LocalDateTime> revokeAt = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(qlzgReviewWaiverService).revokeInEffect(eq(QlzgWaiveScopeEnum.ORG),
                    eq(TENANT_ID), revokeAt.capture(), eq(USER_ID));
            ArgumentCaptor<LocalDateTime> noticeAt = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(qlzgOrgReviewConfigMapper).casReviewMode(eq(CONFIG_ID), eq("ADVISORY"),
                    eq("OFF"), eq(USER_ID), noticeAt.capture());

            // 🔴 断到【两个捕获值相等】，不断到「都非空」：
            //    各自取一次 now() 在同一天里几乎总是非空，测试照样绿，
            //    而库里留下的是一个「旧降级已到终点、新恢复还没生效」的瞬间
            assertEquals(cmd.effectiveFrom(), revokeAt.getValue(),
                    "撤销旧行的 effective_to 与新行的 effective_from 不是同一个时刻");
            assertEquals(cmd.effectiveFrom(), noticeAt.getValue(),
                    "配置行的 statutory_lock_notice_at 与留痕行不是同一个时刻");
        }

        @Test
        @DisplayName("档位没动 → REVIEW_MODE_UNCHANGED，且【不】写一行程序性拒绝的留痕")
        void unchangedIsRejectedWithoutLeavingNoiseBehind() {
            givenOrgConfig("ADVISORY");

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeOrgMode(orgVO("ADVISORY", false)));

            assertEquals(REVIEW_MODE_UNCHANGED.getCode(), ex.getCode(),
                    "from == to 不是「无事发生」，是一次要被拒绝的提交");
            verify(qlzgReviewWaiverService, never()).assertProcedurallyCompleteAndTrace(any());
            verifyNoInteractions(transactionTemplate);
        }

        @Test
        @DisplayName("🔴 事务里三件事的顺序：撤销旧留痕 → 插新留痕 → 改配置列")
        void insideTheTransactionTheThreeStepsKeepTheirOrder() {
            givenOrgConfig("ADVISORY");
            givenOrgCasSucceeds();

            service.changeOrgMode(orgVO("OFF", false));

            // 🔴 顺序换了的话，CAS 失败那一次会把【已经插进去的】新留痕留在库里：
            //    整个事务会回滚，所以看起来没事 —— 但「撤销旧行」排到「插新行」之后就不一样了，
            //    revokeInEffect 扫的是【当前在生效期内的行】，而新插的那一行正在生效期内，
            //    于是本次刚写下的那一行会被本次自己撤销掉，而两行都在库里、都看着正常
            InOrder order = inOrder(qlzgReviewWaiverService, qlzgOrgReviewConfigMapper);
            order.verify(qlzgReviewWaiverService)
                    .revokeInEffect(eq(QlzgWaiveScopeEnum.ORG), eq(TENANT_ID), any(), eq(USER_ID));
            order.verify(qlzgReviewWaiverService).record(any());
            order.verify(qlzgOrgReviewConfigMapper)
                    .casReviewMode(eq(CONFIG_ID), eq("ADVISORY"), eq("OFF"), eq(USER_ID), any());
        }

        @Test
        @DisplayName("拿不到登录人 → 停下来，不写一行没有主人的留痕")
        void missingLoginUserStopsEverything() {
            givenOrgConfig("ADVISORY");
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

            assertThrows(IllegalStateException.class,
                    () -> service.changeOrgMode(orgVO("OFF", false)));
            verifyNoInteractions(transactionTemplate);
        }
    }

    // ==================== 二、机构级 ====================

    @Nested
    @DisplayName("机构级")
    class Org {

        @Test
        @DisplayName("🔴「是不是法定业务」问的是本机构做不做法定业务，不是某一个项目的 flag")
        void statutoryIsAskedOfTheWholeOrg() {
            givenOrgConfig("ADVISORY");
            givenOrgCasSucceeds();
            when(qlzgProjectMapper.countStatutoryActive()).thenReturn(3L);

            service.changeOrgMode(orgVO("OFF", true));

            assertTrue(recordedCmd().statutory(),
                    "机构级变更影响之后【新建】的全部报告，而那些报告属于哪个项目现在还不知道 —— "
                            + "拿某一个项目的 is_statutory 来判，答案是随机的");
            verify(qlzgProjectMapper, never()).selectById(anyLong());
        }

        @Test
        @DisplayName("本机构当前没有在办的法定项目 → 不弹告知、也不写 notice_at")
        void noStatutoryProjectMeansNoAcknowledgement() {
            when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(null);
            when(qlzgOrgReviewConfigMapper.insertCurrent(anyLong(), any(), anyLong(), any()))
                    .thenReturn(CONFIG_ID);
            when(qlzgProjectMapper.countStatutoryActive()).thenReturn(0L);

            service.changeOrgMode(orgVO("OFF", false));

            assertFalse(recordedCmd().statutory());
            verify(qlzgOrgReviewConfigMapper)
                    .insertCurrent(TENANT_ID, "OFF", USER_ID, null);
        }

        @Test
        @DisplayName("首次配置：插一行，撞 uk_org → REVIEW_MODE_CONFIG_CONCURRENT，不静默改成 CAS")
        void firstConfigDuplicateKeyBecomesAConcurrentError() {
            when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(null);
            when(qlzgOrgReviewConfigMapper.insertCurrent(anyLong(), any(), anyLong(), any()))
                    .thenThrow(new DuplicateKeyException("uk_org"));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeOrgMode(orgVO("OFF", false)));

            assertEquals(REVIEW_MODE_CONFIG_CONCURRENT.getCode(), ex.getCode(),
                    "静默改成「再读一次然后 CAS」的话，一个人的档位会被另一个人覆盖，"
                            + "而两行留痕都写着「我把档位从 ADVISORY 改成了 X」—— 其中一行是假的");
        }

        @Test
        @DisplayName("🔴 CAS 失败时报错里写的是【库里现在是什么】，不是 null")
        void casFailureReportsTheCurrentValue() {
            givenOrgConfig("ADVISORY");
            when(qlzgOrgReviewConfigMapper.casReviewMode(anyLong(), any(), any(), anyLong(), any()))
                    .thenReturn(0);
            when(qlzgOrgReviewConfigMapper.selectReviewMode()).thenReturn("ENFORCE");

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeOrgMode(orgVO("OFF", false)));

            assertEquals(REVIEW_MODE_CONFIG_CONCURRENT.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("ADVISORY") && ex.getMessage().contains("ENFORCE"),
                    "报错没说清「你读到的是什么、库里现在是什么」，用户就不知道这是并发");
            assertFalse(ex.getMessage().contains("null"),
                    "「库里现在是 null」会让用户去查数据库连接，而真相是两个人同时改了档位");
        }

        @Test
        @DisplayName("🔴 statutory_lock_notice_at 只写一次、永不覆盖 —— 它是「第一次被告知」的证据")
        void noticeAtIsNeverOverwritten() {
            LocalDateTime already = LocalDateTime.of(2025, 1, 1, 0, 0);
            QlzgOrgReviewConfigDO config = givenOrgConfig("ADVISORY");
            config.setStatutoryLockNoticeAt(already);
            givenOrgCasSucceeds();
            when(qlzgProjectMapper.countStatutoryActive()).thenReturn(1L);

            service.changeOrgMode(orgVO("OFF", true));

            verify(qlzgOrgReviewConfigMapper).casReviewMode(CONFIG_ID, "ADVISORY", "OFF",
                    USER_ID, null);
        }

        @Test
        @DisplayName("🔴 首次配置但本次没弹过告知 → 不写 notice_at（写上去就是在档案里记一件没发生的事）")
        void noticeAtIsNotWrittenWhenNoAckHappened() {
            when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(null);
            when(qlzgOrgReviewConfigMapper.insertCurrent(anyLong(), any(), anyLong(), any()))
                    .thenReturn(CONFIG_ID);

            service.changeOrgMode(orgVO("ENFORCE", false));

            verify(qlzgOrgReviewConfigMapper).insertCurrent(TENANT_ID, "ENFORCE", USER_ID, null);
        }
    }

    // ==================== 三、配置页读侧 ====================

    @Nested
    @DisplayName("配置页读侧")
    class Config {

        @Test
        @DisplayName("🔴 没有配置行 → 回落 PLATFORM_DEFAULT，与报告创建那一条路径【同一个】答案")
        void missingRowFallsBackToThePlatformDefault() {
            when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(null);
            when(qlzgProjectMapper.countStatutoryActive()).thenReturn(0L);
            when(qlzgReportMapper.countDraft()).thenReturn(7L);

            QlzgOrgReviewConfigRespVO vo = service.getOrgConfig();

            assertFalse(vo.getConfigured());
            assertEquals(QlzgReviewModeEnum.PLATFORM_DEFAULT.getMode(), vo.getReviewMode(),
                    "两处各写一遍的话，配置页显示 ADVISORY 而新报告按 ENFORCE 拦，两边都返回 200");
            assertEquals(QlzgReviewModeEnum.PLATFORM_DEFAULT.getMode(), vo.getPlatformDefault());
            assertEquals(7L, vo.getDraftReportCount());
            assertFalse(vo.getStatutory());
            assertNull(vo.getUpdatedBy());
            assertNull(vo.getStatutoryLockNoticeAt());
        }

        @Test
        @DisplayName("告知文案由后端下发、逐字就是那一份唯一权威")
        void noticeTextComesFromTheSingleSource() {
            when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(null);

            assertEquals(QlzgReviewNoticeText.STATUTORY_ACK_TEXT, service.getOrgConfig().getNoticeText(),
                    "前端自己写一份的话，#34④ 的「ack_text 与当时界面文案逐字相等」就退化成"
                            + "「后端存下来的等于后端自己的常量」，一句恒真的废话");
        }

        @Test
        @DisplayName("有配置行时逐列照抄，含 updated_by 与 notice_at")
        void configuredRowIsReportedAsIs() {
            QlzgOrgReviewConfigDO config = new QlzgOrgReviewConfigDO();
            config.setId(CONFIG_ID);
            config.setOrgId(TENANT_ID);
            config.setReviewMode("OFF");
            config.setUpdatedBy(USER_ID);
            LocalDateTime noticed = LocalDateTime.of(2026, 3, 14, 10, 0);
            config.setStatutoryLockNoticeAt(noticed);
            when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(config);
            when(qlzgProjectMapper.countStatutoryActive()).thenReturn(2L);

            QlzgOrgReviewConfigRespVO vo = service.getOrgConfig();

            assertTrue(vo.getConfigured());
            assertEquals("OFF", vo.getReviewMode());
            assertEquals(USER_ID, vo.getUpdatedBy());
            assertEquals(noticed, vo.getStatutoryLockNoticeAt());
            assertTrue(vo.getStatutory());
        }
    }

    // ==================== 四、项目级 ====================

    @Nested
    @DisplayName("项目级")
    class Project {

        @Test
        @DisplayName("🔴 那一列为空 = 继承机构级，于是「已经是继承、又提交一次 INHERIT」不是一次变更")
        void blankColumnMeansInherit() {
            givenProject(null);
            givenInheritedFromOrg(QlzgReviewModeEnum.ADVISORY);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeProjectMode(projectVO(QlzgReviewModeSaveReqVO.INHERIT, false)));

            assertEquals(REVIEW_MODE_UNCHANGED.getCode(), ex.getCode(),
                    "按字面值比的话，from = null、to = INHERIT，两者不等 —— "
                            + "于是为一次「什么都没改」的提交写一行降级留痕，"
                            + "而配置页的历史列表里那一行是最该被看见的东西的反面");
        }

        @Test
        @DisplayName("🔴 提交 INHERIT → 那一列写成 null，而留痕的 to_mode 写【解析后的档位】")
        void inheritClearsTheColumnAndTracesTheResolvedMode() {
            givenProject("OFF");
            givenProjectCasSucceeds();
            givenInheritedFromOrg(QlzgReviewModeEnum.ENFORCE);

            service.changeProjectMode(projectVO(QlzgReviewModeSaveReqVO.INHERIT, false));

            verify(qlzgProjectMapper).casReviewMode(PROJECT_ID, "OFF", null);
            assertEquals(QlzgReviewModeEnum.ENFORCE, recordedCmd().toMode(),
                    "档案里不该出现一个谁也解释不了的第四种取值：INHERIT 不是一档，它是「本级不表态」");
            assertEquals(QlzgReviewModeEnum.OFF, recordedCmd().fromMode());
        }

        @Test
        @DisplayName("🔴 项目级变更【不】重算已存在的报告 —— 降级不追溯")
        void projectChangeDoesNotRecomputeExistingReports() {
            givenProject("ADVISORY");
            givenProjectCasSucceeds();
            givenInheritedFromOrg(QlzgReviewModeEnum.ADVISORY);

            service.changeProjectMode(projectVO("OFF", false));

            // 🔴 顺手重算的话，一批在编报告会在评估师不知情的情况下突然多出一道拦人的闸，
            //    而报错指着复核规则
            verifyNoInteractions(qlzgReportMapper);
        }

        @Test
        @DisplayName("承办评估师本人不得变更本项目的档位（§11.9.2.7 第 3 条）")
        void appraiserMayNotChangeHisOwnProject() {
            QlzgProjectDO project = givenProject(null);
            project.setAppraiserUserIds(List.of(APPRAISER_ID, USER_ID));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeProjectMode(projectVO("OFF", false)));

            assertEquals(REVIEW_MODE_CHANGE_BY_APPRAISER.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains(PROJECT_NO), "报错里没说是哪个项目");
            verify(qlzgReviewWaiverService, never()).assertProcedurallyCompleteAndTrace(any());
        }

        @Test
        @DisplayName("🔴 还没指派承办评估师 → 放行（拦下来的话报错是一句他能一眼看出是假话的话）")
        void blankAppraiserListPasses() {
            QlzgProjectDO project = givenProject("ADVISORY");
            project.setAppraiserUserIds(List.of());
            givenProjectCasSucceeds();
            givenInheritedFromOrg(QlzgReviewModeEnum.ADVISORY);

            assertDoesNotThrow(() -> service.changeProjectMode(projectVO("OFF", false)));
        }

        @Test
        @DisplayName("项目不存在 → PROJECT_NOT_EXISTS")
        void missingProject() {
            when(qlzgProjectMapper.selectById(PROJECT_ID)).thenReturn(null);

            assertEquals(PROJECT_NOT_EXISTS.getCode(),
                    codeOf(() -> service.changeProjectMode(projectVO("OFF", false))));
        }

        @Test
        @DisplayName("🔴 CAS 失败时报错里写的是库里现在那一列的值，查不到项目时说人话而不是抛另一个异常")
        void casFailureReportsTheCurrentColumnValue() {
            QlzgProjectDO latest = project("ENFORCE");
            // 🔴 同一个 selectById 要先后返回两个值：第一次是「本次读到的」，
            //    第二次是 CAS 失败之后「只为把库里现在是什么写进报错」而重读的那一次
            when(qlzgProjectMapper.selectById(PROJECT_ID)).thenReturn(project("ADVISORY"), latest);
            givenInheritedFromOrg(QlzgReviewModeEnum.ADVISORY);
            when(qlzgProjectMapper.casReviewMode(anyLong(), any(), any())).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeProjectMode(projectVO("OFF", false)));

            assertEquals(REVIEW_MODE_CONFIG_CONCURRENT.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("ADVISORY") && ex.getMessage().contains("ENFORCE"),
                    "报错没说清「你读到的是什么、库里现在是什么」，用户就不知道这是并发");
        }

        @Test
        @DisplayName("🔴 CAS 失败且项目已被删 → 报错说「项目已不存在」，而不是改抛 PROJECT_NOT_EXISTS")
        void casFailureOnAVanishedProjectExplainsItself() {
            when(qlzgProjectMapper.selectById(PROJECT_ID))
                    .thenReturn(project("ADVISORY"))
                    .thenReturn((QlzgProjectDO) null);
            givenInheritedFromOrg(QlzgReviewModeEnum.ADVISORY);
            when(qlzgProjectMapper.casReviewMode(anyLong(), any(), any())).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeProjectMode(projectVO("OFF", false)));

            assertEquals(REVIEW_MODE_CONFIG_CONCURRENT.getCode(), ex.getCode(),
                    "这一段代码正走在【抛异常的途中】，在这里再抛一个别的异常，用户看到的就是"
                            + "「项目不存在」而真相是「两个人同时改了档位」——"
                            + "于是他会去查项目为什么没了，而那正是本次报错本来要说清楚的事的反面");
            assertTrue(ex.getMessage().contains("项目已不存在"));
            assertFalse(ex.getMessage().contains("null"),
                    "把 null 拼进句子会让用户去查数据库连接");
        }
    }

    // ==================== 五、报告级 ====================

    @Nested
    @DisplayName("报告级")
    class Report {

        @Test
        @DisplayName("🔴 from 取 review_mode_effective（冻结的那一列），不是 review_mode")
        void fromIsTheFrozenEffectiveColumn() {
            givenReportWithProject(null, "OFF");
            givenReportCasSucceeds();

            service.changeReportMode(reportVO("ENFORCE", false));

            assertEquals(QlzgReviewModeEnum.OFF, recordedCmd().fromMode(),
                    "取 review_mode 的话答案是 of(null) = ADVISORY，"
                            + "而档案要回答的是「这份报告的复核当时是开还是关」—— "
                            + "「跟着项目走」不是一个能念出来的档位");
            verify(qlzgReviewModeResolver, never()).resolveFromProject(any());
        }

        @Test
        @DisplayName("🔴 继承那一支【只解析一次】：留痕的 to_mode 与写进报告四列的值是同一个对象")
        void inheritResolvesExactlyOnce() {
            QlzgProjectDO project = givenReportWithProject("OFF", "OFF");
            givenReportCasSucceeds();
            when(qlzgReviewModeResolver.resolveFromProject(project)).thenReturn(
                    new QlzgReviewModeResolution(QlzgReviewModeEnum.ADVISORY,
                            QlzgReviewModeSourceEnum.ORG, OTHER_WAIVER_ID));

            service.changeReportMode(reportVO(QlzgReviewModeSaveReqVO.INHERIT, false));

            verify(qlzgReviewModeResolver, times(1)).resolveFromProject(project);
            assertEquals(QlzgReviewModeEnum.ADVISORY, recordedCmd().toMode());
            verify(qlzgReportMapper).updateReviewModeSnapshot(REPORT_ID, null, "ADVISORY",
                    QlzgReviewModeEnum.ADVISORY.bypassesGateC(), OTHER_WAIVER_ID);
        }

        @Test
        @DisplayName("🔴 显式声明档位时 review_waiver_id 一律指向【本次刚插的那一行】，不只在目标是 OFF 时才指")
        void explicitModeAlwaysPointsAtTheFreshRow() {
            givenReportWithProject("ADVISORY", "ADVISORY");
            givenReportCasSucceeds();

            service.changeReportMode(reportVO("OFF", false));

            verify(qlzgReportMapper).updateReviewModeSnapshot(REPORT_ID, "OFF", "OFF",
                    QlzgReviewModeEnum.OFF.bypassesGateC(), WAIVER_ID);
            verify(qlzgReviewModeResolver, never()).resolveFromProject(any());
        }

        @Test
        @DisplayName("恢复到 ENFORCE 时同样指向本次那一行 —— 它不会骗到 requireTraced")
        void restoringToEnforceAlsoPointsAtTheFreshRow() {
            givenReportWithProject("OFF", "OFF");
            givenReportCasSucceeds();

            service.changeReportMode(reportVO("ENFORCE", false));

            verify(qlzgReportMapper).updateReviewModeSnapshot(REPORT_ID, "ENFORCE", "ENFORCE",
                    QlzgReviewModeEnum.ENFORCE.bypassesGateC(), WAIVER_ID);
        }

        @Test
        @DisplayName("🔴 解析出 OFF 却没有授权它的留痕行 → 只 WARN 不拦，review_waiver_id 写 null")
        void offWithoutAnAuthorizingRowWarnsInsteadOfBlocking() {
            QlzgProjectDO project = givenReportWithProject("ENFORCE", "ENFORCE");
            givenReportCasSucceeds();
            when(qlzgReviewModeResolver.resolveFromProject(project)).thenReturn(
                    new QlzgReviewModeResolution(QlzgReviewModeEnum.OFF,
                            QlzgReviewModeSourceEnum.ORG, null));

            assertDoesNotThrow(() -> service.changeReportMode(
                    reportVO(QlzgReviewModeSaveReqVO.INHERIT, false)),
                    "拦住的话这份报告定不了稿，而报错会说「没有留痕」，用户完全无从下手 —— "
                            + "闸 C 会在定稿那一刻抛 REVIEW_OFF_UNTRACED，那时报错指着具体的那一份");
            verify(qlzgReportMapper).updateReviewModeSnapshot(REPORT_ID, null, "OFF",
                    true, null);
        }

        @Test
        @DisplayName("报告不是草稿 → REVIEW_MODE_REPORT_NOT_DRAFT，报错里带报告编号与当前状态")
        void finalizedReportIsRejected() {
            QlzgReportDO report = givenReportOnly("ADVISORY", "ADVISORY");
            report.setStatus(QlzgReportStatusEnum.FINALIZED.getStatus());

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeReportMode(reportVO("OFF", false)));

            assertEquals(REVIEW_MODE_REPORT_NOT_DRAFT.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains(REPORT_NO), "报错里没说是哪一份报告");
            verifyNoInteractions(transactionTemplate);
        }

        @Test
        @DisplayName("承办评估师本人不得变更本报告的档位")
        void appraiserMayNotChangeHisOwnReport() {
            QlzgProjectDO project = givenReportWithProject("ADVISORY", "ADVISORY");
            project.setAppraiserUserIds(List.of(USER_ID));

            assertEquals(REVIEW_MODE_CHANGE_BY_APPRAISER.getCode(),
                    codeOf(() -> service.changeReportMode(reportVO("OFF", false))));
        }

        @Test
        @DisplayName("报告不存在 → REPORT_NOT_EXISTS")
        void missingReport() {
            when(qlzgReportMapper.selectById(REPORT_ID)).thenReturn(null);

            assertEquals(REPORT_NOT_EXISTS.getCode(),
                    codeOf(() -> service.changeReportMode(reportVO("OFF", false))));
        }

        @Test
        @DisplayName("报告在、项目没了 → PROJECT_NOT_EXISTS")
        void missingProjectOfAnExistingReport() {
            givenReportOnly("ADVISORY", "ADVISORY");
            when(qlzgProjectMapper.selectById(PROJECT_ID)).thenReturn(null);

            assertEquals(PROJECT_NOT_EXISTS.getCode(),
                    codeOf(() -> service.changeReportMode(reportVO("OFF", false))));
        }

        @Test
        @DisplayName("🔴 CAS 返回 0（报告已不是草稿）→ 并发那条码，不静默成功")
        void casFailureOnTheReportBecomesAConcurrentError() {
            givenReportWithProject("ADVISORY", "ADVISORY");
            when(qlzgReportMapper.updateReviewModeSnapshot(anyLong(), any(), any(), any(), any()))
                    .thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.changeReportMode(reportVO("OFF", false)));

            assertEquals(REVIEW_MODE_CONFIG_CONCURRENT.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains(REPORT_NO));
        }
    }

    // ==================== 夹具 ====================

    private static QlzgReviewModeSaveReqVO orgVO(String mode, boolean acked) {
        QlzgReviewModeSaveReqVO vo = new QlzgReviewModeSaveReqVO();
        vo.setReviewMode(mode);
        vo.setReason(REASON);
        vo.setStatutoryAcknowledged(acked);
        return vo;
    }

    private static QlzgProjectReviewModeSaveReqVO projectVO(String mode, boolean acked) {
        QlzgProjectReviewModeSaveReqVO vo = new QlzgProjectReviewModeSaveReqVO();
        vo.setProjectId(PROJECT_ID);
        vo.setReviewMode(mode);
        vo.setReason(REASON);
        vo.setStatutoryAcknowledged(acked);
        return vo;
    }

    private static QlzgReportReviewModeSaveReqVO reportVO(String mode, boolean acked) {
        QlzgReportReviewModeSaveReqVO vo = new QlzgReportReviewModeSaveReqVO();
        vo.setReportId(REPORT_ID);
        vo.setReviewMode(mode);
        vo.setReason(REASON);
        vo.setStatutoryAcknowledged(acked);
        return vo;
    }

    private QlzgOrgReviewConfigDO givenOrgConfig(String mode) {
        QlzgOrgReviewConfigDO config = new QlzgOrgReviewConfigDO();
        config.setId(CONFIG_ID);
        config.setOrgId(TENANT_ID);
        config.setReviewMode(mode);
        when(qlzgOrgReviewConfigMapper.selectCurrent()).thenReturn(config);
        return config;
    }

    private void givenOrgCasSucceeds() {
        when(qlzgOrgReviewConfigMapper.casReviewMode(anyLong(), any(), any(), anyLong(), any()))
                .thenReturn(1);
    }

    private QlzgProjectDO givenProject(String reviewMode) {
        QlzgProjectDO project = project(reviewMode);
        when(qlzgProjectMapper.selectById(PROJECT_ID)).thenReturn(project);
        return project;
    }

    /**
     * 只造对象、不打桩 —— 用于「同一个 {@code selectById} 要先后返回两个不同值」的用例
     * （CAS 失败时重读一次，只为把「库里现在是什么」写进报错）
     */
    private static QlzgProjectDO project(String reviewMode) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setProjectNo(PROJECT_NO);
        project.setReviewMode(reviewMode);
        project.setIsStatutory(false);
        project.setAppraiserUserIds(List.of(APPRAISER_ID));
        return project;
    }

    private void givenProjectCasSucceeds() {
        when(qlzgProjectMapper.casReviewMode(anyLong(), any(), any())).thenReturn(1);
    }

    /**
     * 只桩报告，<b>不</b>桩它所属的项目
     *
     * <p>🔴 与 {@link #givenReportWithProject} 分开：状态不是草稿的那一次在
     * {@code selectById(project)} <b>之前</b>就抛了，桩上项目的话 STRICT_STUBS
     * 会把那个用不上的桩直接报成失败 —— 而那条失败与它要验的东西毫无关系
     */
    private QlzgReportDO givenReportOnly(String reviewMode, String effective) {
        QlzgReportDO report = report(reviewMode, effective);
        when(qlzgReportMapper.selectById(REPORT_ID)).thenReturn(report);
        return report;
    }

    /**
     * 造一份草稿报告，并顺带把它所属的项目也桩上
     *
     * @return 那份<b>项目</b>（报告级的用例要拿它去桩 {@code resolveFromProject}，
     *         而判据是<b>同一个对象</b>：Service 传给解析器的就是它从 Mapper 读到的那一个）
     */
    private QlzgProjectDO givenReportWithProject(String reviewMode, String effective) {
        givenReportOnly(reviewMode, effective);
        return givenProject(null);
    }

    private static QlzgReportDO report(String reviewMode, String effective) {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo(REPORT_NO);
        report.setProjectId(PROJECT_ID);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setReviewMode(reviewMode);
        report.setReviewModeEffective(effective);
        return report;
    }

    private void givenReportCasSucceeds() {
        when(qlzgReportMapper.updateReviewModeSnapshot(anyLong(), any(), any(), any(), any()))
                .thenReturn(1);
    }

    private void givenInheritedFromOrg(QlzgReviewModeEnum mode) {
        when(qlzgReviewModeResolver.resolveFromOrg()).thenReturn(
                new QlzgReviewModeResolution(mode, QlzgReviewModeSourceEnum.ORG, null));
    }

    private QlzgReviewWaiverRecord recordedCmd() {
        ArgumentCaptor<QlzgReviewWaiverRecord> captor =
                ArgumentCaptor.forClass(QlzgReviewWaiverRecord.class);
        verify(qlzgReviewWaiverService).record(captor.capture());
        return captor.getValue();
    }

    private Integer codeOf(ThrowingCall call) {
        return assertThrows(ServiceException.class, call::run).getCode();
    }

    private interface ThrowingCall {
        void run();
    }

}
