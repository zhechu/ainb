package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.project.vo.QlzgProjectSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.material.QlzgMaterialMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewWaiverMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgProjectStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcEngineService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultService;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseImportService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseService;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseSourceService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.client.QlzgClientService;
import cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator;
import cn.enlev.ainb.module.qlzg.service.file.QlzgFileAccessService;
import cn.enlev.ainb.module.qlzg.service.material.QlzgMaterialService;
import cn.enlev.ainb.module.qlzg.service.no.QlzgNoGenerator;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectServiceImpl;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.report.QlzgReportService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewGateService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeResolution;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeResolver;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewModeService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewNoticeText;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewQueryService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewRunService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverService;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewWaiverServiceImpl;
import cn.enlev.ainb.module.qlzg.service.reviewrule.QlzgReviewRuleService;
import cn.enlev.ainb.module.system.api.permission.PermissionApi;
import cn.enlev.ainb.module.system.api.permission.RoleApi;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.DEGRADED_REVIEW_WAIVER_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_WAIVER_ACK_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * 测试 #32 —— 方案 §15.3 清单上的原名是 {@code DegradedModeStatutoryAckIT}
 *
 * <p>🔴 类名<b>刻意不叫 {@code *IT}</b>：本仓只配了 surefire、没有 failsafe，
 * 而 surefire 的默认 includes 是 {@code *Test.java} / {@code Test*.java} /
 * {@code *Tests.java} / {@code *TestCase.java} —— 一个叫 {@code *IT} 的类
 * <b>永远不会被执行</b>，不报错、不跳过、从不出现在报告里。
 * 原名写在这里，是为了对着 §15.3 那张表点验的时候能对上号
 *
 * <h3>🔴 六条判据分三组落，分工写在每组头上</h3>
 * V5 line 7974 那六条不是一种东西：⑥ 是<b>容器</b>的事实，②③ 是<b>行为</b>的事实，
 * ①④⑤ 是「退化形态下其余一切照常」—— 而「照常」最有力的证据恰恰是<b>装配面没变</b>。
 * 所以：
 * <ul>
 *   <li>{@link Assembly} 组：真起一个组件扫描（<b>只注册定义、不 refresh、不实例化</b>），
 *       在 {@code REPORT_ONLY} 与 {@code STANDARD} 两份形态下各扫一遍，比 Bean 定义集合。
 *       覆盖 ⑥ 全部，以及 ①④⑤ 的<b>装配面</b>那一半。</li>
 *   <li>{@link Gate} 组：Mockito 打 {@code QlzgProjectServiceImpl}，覆盖 ② 与 ① 的前半
 *       （非法定项目在退化形态下能立项）。</li>
 *   <li>{@link Trace} 组：Mockito 打 {@code QlzgReviewWaiverServiceImpl}，覆盖 ② 的
 *       「{@code ack_text} 逐字相等」与 ③ 的「每份新建报告的 {@code review_waiver_id}
 *       都指向那一行 ORG 留痕」；③ 的前半（那一行本身）由 {@link DeploymentScript} 组
 *       断言部署脚本 —— 它是<b>交付物</b>，不是代码。</li>
 * </ul>
 *
 * <h3>🔴 为什么不跑一条「立项 → 资料 → 成文 → 下载 → 溯源 → 计量」的端到端</h3>
 * 因为那条链路在 H2 上要补约 19 张 DDL、还要把模板与成文整段 mock 掉，
 * 而它测出来的东西<b>与形态无关</b>：这条链上的每一个 Service 都属 {@code core}，
 * 一个 {@code @QlzgModuleGate} 都没有 —— 「它们在退化形态下照常装配」这件事，
 * {@link Assembly} 组用一次组件扫描就断完了，且断得比跑一遍更准
 * （跑一遍只能证明「这一次跑通了」，扫一遍能证明「定义在容器里」）。
 * ⚠️ 这条取舍的代价要说清楚：<b>本类不覆盖</b>「退化形态下报告真的能定稿、
 * 文件真的能下载」这类跨 Service 的时序问题。那一半由既有的
 * {@code QlzgFileAccessServiceImplTest} / {@code QlzgReportStateMachineTest} 在
 * STANDARD 形态下守着，而两条链路在退化形态下走的是<b>同一段代码</b>
 * （区别只在 {@code ObjectProvider} 取不取得到复核那几个 Bean）
 *
 * @author 走进新时代
 */
@DisplayName("#32 退化形态：法定评估的告知·勾选·留痕，与「其余一切照常」")
class QlzgDegradedModeStatutoryAckTest extends BaseMockitoUnitTest {

    /** {@code REPORT_ONLY} 形态下扫出来的 Bean 定义。🔴 只注册定义，从不 refresh */
    private static GenericApplicationContext reportOnly;
    /** {@code STANDARD} 形态（MVP 的交付形态），作为「不空转」的对照组 */
    private static GenericApplicationContext standard;
    /** {@code FULL} 形态，用来证明 workflow / sign / archive 在 MVP 期一行代码都没有 */
    private static GenericApplicationContext full;

    // ==================== ⑥ 装配面 ====================

    @BeforeAll
    static void scanTheThreeForms() {
        reportOnly = scan(QlzgModulePresets.REPORT_ONLY);
        standard = scan(QlzgModulePresets.STANDARD);
        full = scan(QlzgModulePresets.FULL);
    }

    @Nested
    @DisplayName("⑥ 关掉的模块的 Bean 全部不存在 —— 是「定义都没有」，不是「取出来是 null」")
    class Assembly {

        @Test
        @DisplayName("REPORT_ONLY 下 review / calc / case 三个模块的 Bean 一个都没有")
        void theTurnedOffModulesHaveNoBeanDefinitionAtAll() {
            for (Class<?> type : REVIEW_BEANS) {
                assertNoBean(reportOnly, type, "review");
            }
            for (Class<?> type : CALC_BEANS) {
                assertNoBean(reportOnly, type, "calc");
            }
            for (Class<?> type : CASE_BEANS) {
                assertNoBean(reportOnly, type, "case");
            }
        }

        @Test
        @DisplayName("对照组 —— 同一份扫描在 STANDARD 下这三个模块的 Bean 全都在")
        void theSameScanFindsThemAllUnderTheStandardForm() {
            // 🔴 这一条是上一条的「不空转」证明。少了它，上面那条会因为
            //    「扫描器压根什么都没扫到」而全绿 —— 而那正是最容易发生的假绿：
            //    包名写错一个字母、或者 ClassPathBeanDefinitionScanner 的
            //    默认过滤器被人关掉，两种情况下上面那条都一声不响地通过
            for (Class<?> type : REVIEW_BEANS) {
                assertHasBean(standard, type);
            }
            for (Class<?> type : CALC_BEANS) {
                assertHasBean(standard, type);
            }
            for (Class<?> type : CASE_BEANS) {
                assertHasBean(standard, type);
            }
            assertTrue(definitions(standard).size() >= 80,
                    "STANDARD 形态下只扫到 " + definitions(standard).size()
                            + " 个 Bean 定义（实测 88）—— 扫描域一空，上面两条自动全绿");
            assertTrue(definitions(reportOnly).size() < definitions(standard).size(),
                    "退化形态扫出来的定义数（" + definitions(reportOnly).size()
                            + "）不比标准形态（" + definitions(standard).size() + "）少 —— "
                            + "@QlzgModuleGate 整个没起作用");
        }

        @Test
        @DisplayName("①④⑤ 的装配面 —— 立项·资料·成文·下载·溯源·计量在 REPORT_ONLY 下照常在")
        void theCoreChainIsUntouchedByTheDegradedForm() {
            // ① 能生成能下载：报告与文件访问都属 core
            // ④ 溯源照常写：QlzgProvenanceService 属 core（§2.6.4 底线 1「溯源不可关」）
            // ⑤ 计量照常写：资料上传是写 infra_file_usage_log（含 client_type 那一列）的唯一入口，
            //    而计量没有开关（§2.6.6：所有形态都跑 qlzg-01-platform-metering.sql）
            for (Class<?> type : CORE_BEANS) {
                assertHasBean(reportOnly, type);
            }
            // 🔴 留痕服务必须在：D17 ②「关掉复核必须留痕落到签字人」要求
            //    退化形态下【照样能写】qlzg_review_waiver，所以它归 core 不归 review
            //    （CORE_BEANS 里最后那一项就是它）。归错的表现是「表还在（CORE 的 26 张里）、
            //    写它的 Bean 没了」，于是 resolveDegradedReviewMode 抛
            //    DEGRADED_REVIEW_WAIVER_MISSING，一份报告都建不出来
        }

        @Test
        @DisplayName("⑥ 的另一半 —— workflow / sign / archive 在 MVP 期压根没有代码，不是「被门控掉了」")
        void theUndeliveredModulesHaveNothingToGate() {
            // 🔴 FULL = STANDARD + workflow + sign + archive（progress 连 FULL 都不含）。
            //    四个模块在 MVP 期一行代码都没有 —— sign 甚至刻意【不存在】
            //    SignProvider 这个类型（D14 ②：接口先定下来等于先欠一个实现），
            //    所以两份形态的 Bean 定义集合【完全相同】。
            // ⚠️ I30 / I31 / I32 落地时这一条会红，那是【想要的】：
            //    它提醒来人「这四个模块现在有 Bean 了，⑥ 的判据要从
            //    『压根没有』改成『被 @QlzgModuleGate 挡住』」
            assertEquals(definitions(standard), definitions(full),
                    "FULL 比 STANDARD 多出了 Bean —— 说明 workflow / sign / archive 里"
                            + "有代码落地了。多出来的是："
                            + difference(definitions(full), definitions(standard))
                            + "\n    🔴 那就把这一条改成断言它们在 REPORT_ONLY / STANDARD 下【不装配】，"
                            + "并把 QlzgModulePresets.degraded 的 MVP_OPTIONAL 重新判一次"
                            + "（那个判据刻意写死成三个模块，理由见它的注释）");
        }

        @Test
        @DisplayName("坏配置在【扫描期】就把启动拦下来，不拖到运行期")
        void aBadConfigurationFailsDuringTheScanNotAtRuntime() {
            // 🔴 QlzgModuleCondition 的第一个被扫到的门控类就会触发一次完整解析，
            //    于是「未知模块码」与「缺不可关模块」都变成启动失败。
            //    拖到运行期的版本是：进程起来了、界面正常、
            //    直到有人点到那个模块才发现它没装配
            // ⚠️ 抛出来的【不是】那句 IllegalStateException 本身：Spring 的扫描器把它包成
            //    BeanDefinitionStoreException("Failed to read candidate component class: …")，
            //    而那个外层文案会把排查方向指到「某个 .class 文件坏了」上去。
            //    真话在 getCause() 里（那段横幅），所以这里断到根因
            assertTrue(badForm("core,ai,template,reveiw").contains("reveiw"),
                    "报错没回显写错的那个名字");
            assertTrue(badForm("ai,calc,case,review").contains("core"),
                    "报错没点名缺的是 core");
        }
    }

    // ==================== ② 立项闸 ====================

    @Mock
    private QlzgProjectMapper projectMapper;
    @Mock
    private QlzgSubjectMapper qlzgSubjectMapper;
    @Mock
    private QlzgMaterialMapper materialMapper;
    @Mock
    private QlzgClientService clientService;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgNoGenerator noGenerator;
    @Mock
    private QlzgExtFieldValidator qlzgExtFieldValidator;
    @Mock
    private ObjectProvider<QlzgReviewModeResolver> reviewModeResolverProvider;
    @Mock
    private QlzgReviewWaiverService reviewWaiverService;

    @InjectMocks
    private QlzgProjectServiceImpl projectService;

    @Mock
    private QlzgReviewWaiverMapper qlzgReviewWaiverMapper;
    @Mock
    private PermissionApi qlzgPermissionApi;
    @Mock
    private RoleApi qlzgRoleApi;

    @InjectMocks
    private QlzgReviewWaiverServiceImpl waiverService;

    private MockedStatic<SecurityFrameworkUtils> security;

    private static final Long TENANT_ID = 121L;
    private static final Long USER_ID = 9001L;
    private static final Long PROJECT_ID = 1024L;
    private static final Long ORG_WAIVER_ID = 555L;
    private static final String CATEGORY = "REAL_ESTATE";

    @BeforeEach
    void setUp() {
        // 🔴 lenient：只有真去写行的用例才用得上这两个桩，
        //    而 STRICT_STUBS 会把用不上的桩直接报成失败
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
        security.when(SecurityFrameworkUtils::getLoginUserDeptId).thenReturn(7L);
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.setTenantId(null);
        security.close();
    }

    @Nested
    @DisplayName("② 法定评估业务在退化形态下：告知 + 勾选 + 逐字快照，而不是拒绝")
    class Gate {

        @Test
        @DisplayName("① 非法定项目在退化形态下照常立项，不要勾选、也不写留痕")
        void aNonStatutoryProjectNeedsNoAcknowledgement() {
            degraded();
            stubHappyCreatePath();

            Long id = projectService.createProject(req(false, null));

            assertEquals(PROJECT_ID, id);
            verify(projectMapper).insert(any(QlzgProjectDO.class));
            verify(reviewWaiverService, never()).recordDegradedStatutoryAck(anyLong());
        }

        @Test
        @DisplayName("② 法定项目 + 没勾 → 抛 REVIEW_WAIVER_ACK_REQUIRED，且一行都不写")
        void aStatutoryProjectWithoutTheCheckboxIsRejected() {
            degraded();
            stubHappyCreatePath();

            ServiceException thrown = assertThrows(ServiceException.class,
                    () -> projectService.createProject(req(true, false)));
            assertEquals(REVIEW_WAIVER_ACK_REQUIRED.getCode(), thrown.getCode(),
                    "🔴 V5 §2.6.4 第 2 条：撤回的是「拒绝服务」，留下的是「未勾选不放行」。"
                            + "换成别的错误码，前端就认不出该把那块红色警示区滚到可见位置");
            // 🔴 不留半行：闸在 insert 【之前】，所以项目行与留痕行都不该有
            verify(projectMapper, never()).insert(any(QlzgProjectDO.class));
            verify(reviewWaiverService, never()).recordDegradedStatutoryAck(anyLong());
        }

        @Test
        @DisplayName("② 法定项目 + 勾了 → 放行，并在 insert 之后用【生成的】项目主键写留痕")
        void aStatutoryProjectWithTheCheckboxIsAcceptedAndTraced() {
            degraded();
            stubHappyCreatePath();

            Long id = projectService.createProject(req(true, true));

            assertEquals(PROJECT_ID, id);
            // 🔴 断到参数值而不只是「调用过」：留痕必须在 insert 【之后】写，
            //    因为 scope_ref_id / project_id 都是那次 insert 生成的主键。
            //    写在之前的版本会留下一行 project_id = null 的档案，
            //    而 30 年后没人能回答「这一行说的是哪个项目」
            verify(reviewWaiverService).recordDegradedStatutoryAck(PROJECT_ID);
        }

        @Test
        @DisplayName("标准形态下这个闸整个跳过 —— 告知发生在【改复核档位】那一刻，不是立项那一刻")
        void theGateIsSkippedEntirelyWhenTheReviewModuleIsInstalled() {
            reviewInstalled();
            stubHappyCreatePath();

            projectService.createProject(req(true, null));

            verify(projectMapper).insert(any(QlzgProjectDO.class));
            verify(reviewWaiverService, never()).recordDegradedStatutoryAck(anyLong());
            // 🔴 这一条守的是一个很具体的坏法：标准形态下立项也要勾一次的话，
            //    用户会在两份长得几乎一样的告知之间连点两次「我确认」，
            //    而【一个被训练成条件反射的勾选框等于没有勾选框】
        }

        @Test
        @DisplayName("改项目：库里已经是法定 → 不再要勾选；库里是非法定而本次改成法定 → 要")
        void theUpdatePathOnlyAsksOnceAtTheTransition() {
            degraded();
            stubHappyUpdatePath(true);
            // 已经是法定：立项那一刻已经勾过、也已经留过痕了，
            // 此后每一次改委托方 / 改品类 / 改承办人都不该再要一次
            projectService.updateProject(updateReq(true, null));
            verify(reviewWaiverService, never()).recordDegradedStatutoryAck(anyLong());

            stubHappyUpdatePath(false);
            ServiceException thrown = assertThrows(ServiceException.class,
                    () -> projectService.updateProject(updateReq(true, null)));
            assertEquals(REVIEW_WAIVER_ACK_REQUIRED.getCode(), thrown.getCode(),
                    "🔴 这是 update 路径上的洞：项目从【非法定】改成【法定】时"
                            + "不拦的话，一个法定评估业务就能在没有任何知情确认的情况下进来");
            // 🔴 断到【次数】而不是 never()：第一次 updateProject 已经写过一次 updateById，
            //    这里要证明的只是「被拦下的那一次没有把它推到第二次」
            verify(projectMapper, times(1)).updateById(any(QlzgProjectDO.class));

            projectService.updateProject(updateReq(true, true));
            verify(reviewWaiverService).recordDegradedStatutoryAck(PROJECT_ID);
            verify(projectMapper, times(2)).updateById(any(QlzgProjectDO.class));
        }

        @Test
        @DisplayName("读路径与写路径共用同一个判据 —— isStatutoryAckRequired 的四种组合逐个对上")
        void theReadPathAndTheWritePathShareOnePredicate() {
            // 🔴 前端问「要不要弹那块红色警示区」走的是 GET /qlzg/project/statutory-notice，
            //    它调的就是 isStatutoryAckRequired。与写路径各判一份的话两者会漂开，
            //    而漂开的表现是【静默】的：前端不问就不弹、用户没勾、
            //    提交上来被后端拦下 —— 用户看到一个「我明明什么都没做却报错」的表单
            degraded();
            assertTrue(projectService.isStatutoryAckRequired(null), "新建 + 退化 → 要弹");
            stubProjectInDb(false);
            assertTrue(projectService.isStatutoryAckRequired(PROJECT_ID), "库里非法定 + 退化 → 要弹");
            stubProjectInDb(true);
            assertFalse(projectService.isStatutoryAckRequired(PROJECT_ID), "库里已法定 + 退化 → 不弹");

            reviewInstalled();
            stubProjectInDb(false);
            assertFalse(projectService.isStatutoryAckRequired(PROJECT_ID), "装了复核 → 一律不弹");
            assertFalse(projectService.isStatutoryAckRequired(null), "装了复核 → 一律不弹");
        }
    }

    // ==================== ②③ 留痕内容 ====================

    @Nested
    @DisplayName("②③ 那一行档案要能被 30 年后的人念出来")
    class Trace {

        @Test
        @DisplayName("② ack_text 与界面文案【逐字相等】，不是「包含」")
        void theAckTextIsAVerbatimSnapshotOfTheNotice() {
            waiverService.recordDegradedStatutoryAck(PROJECT_ID);

            QlzgReviewWaiverDO row = captureInserted();
            // 🔴 assertEquals 而不是 contains，理由与 QlzgReviewWaiverServiceImplTest 里
            //    那一条逐字相同：V5 的原话是「落库内容与当时界面文案【逐字相等】」。
            //    用 contains 的话，一份被截断的、被改过标点的、被前端回传覆盖的快照都能过 ——
            //    而 QlzgReviewNoticeText 的类注释写着：那段文字被削弱
            //    （比如删掉「不改变、不减轻、也不替代」那一句）的效果，
            //    等同于把 V4 那道代码硬锁撤了之后【什么也没补上】，且这次连报错都没有
            assertEquals(QlzgReviewNoticeText.DEGRADED_STATUTORY_ACK_TEXT, row.getAckText(),
                    "ack_text 不是那段告知文案的逐字快照");
            // 🔴 而且它【刻意不复用】标准形态那一段：复用会在档案里留一句假话 ——
            //    STATUTORY_ACK_TEXT 讲的是「本机构决定把复核档位降到 OFF」，
            //    而退化形态下压根没有档位可调（qlzg_org_review_config 这张表都不建）
            assertNotEquals(QlzgReviewNoticeText.STATUTORY_ACK_TEXT, row.getAckText());
            assertEquals(Integer.valueOf(QlzgReviewWaiverDO.FLAG_TRUE), row.getStatutoryAcknowledged(),
                    "statutory_acknowledged 不是 1 —— 「ack_text 非空 ⟺ 法定评估业务的知情确认」"
                            + "这个等价关系是靠这一列成立的");
            assertEquals(Integer.valueOf(0), row.getRejected(), "知情确认行不该是 rejected");
            assertEquals(USER_ID, row.getWaivedBy(),
                    "waived_by 空了 —— 法第 26 条要求责任落到人，"
                            + "一行没有主人的留痕等于没有留痕");
        }

        @Test
        @DisplayName("③ PROJECT 级那一行的形状：from = to = OFF、reason 含「退化形态」、永久生效")
        void theProjectRowHasTheShapeTheSpecAsksFor() {
            waiverService.recordDegradedStatutoryAck(PROJECT_ID);

            QlzgReviewWaiverDO row = captureInserted();
            assertEquals(QlzgWaiveScopeEnum.PROJECT.getScope(), row.getWaiveScope(),
                    "🔴 刻意是 PROJECT 级而不是 ORG 级：ORG 那一行由部署脚本写、"
                            + "描述的是「这个部署没有复核模块」这个客观事实；"
                            + "本行描述的是「这个项目被告知过」，两者不是一回事。"
                            + "而 resolveDegradedReviewMode 【只查 ORG】（V5 #32 ③ 逐字要求），"
                            + "所以本行不会去影响档位解析 —— 它纯粹是档案");
            assertEquals(PROJECT_ID, row.getProjectId());
            assertEquals(PROJECT_ID, row.getScopeRefId());
            assertNull(row.getReportId(), "立项那一刻还没有报告");
            assertEquals(QlzgReviewModeEnum.OFF.getMode(), row.getFromMode(),
                    "🔴 from 与 to 同为 OFF 不是笔误：退化形态下没有任何人"
                            + "「把档位从 ADVISORY 改成 OFF」，写 ADVISORY → OFF "
                            + "会在档案里造出一个从来没发生过的动作");
            assertEquals(QlzgReviewModeEnum.OFF.getMode(), row.getToMode());
            assertTrue(row.getReason().contains("退化形态"),
                    "reason 里没有「退化形态」四个字 —— V5 #32 ③ 逐字要求这个词，"
                            + "它是 30 年后从一堆留痕里筛出退化形态那一批的唯一判据。实际是："
                            + row.getReason());
            assertNull(row.getEffectiveTo(),
                    "effective_to 该留 NULL = 永久生效：「这个项目在立项那一刻被告知过」"
                            + "这件事不会到期");
            assertNotNull(row.getEffectiveFrom());
        }

        @Test
        @DisplayName("③ 每份新建报告的 review_waiver_id 指向那一行 ORG 留痕")
        void theDegradedFormResolvesToTheOrgRowWrittenByTheDeploymentScript() {
            QlzgReviewWaiverDO orgRow = orgRowInEffect(ORG_WAIVER_ID);
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(orgRow));

            QlzgReviewModeResolution resolution = waiverService.resolveDegradedReviewMode();

            assertEquals(QlzgReviewModeEnum.OFF, resolution.mode());
            assertEquals(QlzgReviewModeSourceEnum.ORG, resolution.source());
            assertEquals(ORG_WAIVER_ID, resolution.waiverId(),
                    "🔴 报告的 review_waiver_id 写的就是这个 id。它为空的话报告照常建出来、"
                            + "全程 200，直到定稿那一刻才被 requireTraced 拦下 —— "
                            + "那时报告已经写了一半，报错指着报告，"
                            + "真相却是部署当天少跑了一个脚本");

            // 🔴 只查 ORG：PROJECT 级那一行（上面两条断的那个）【不】参与档位解析。
            //    让它参与的话，一个法定项目的知情确认会把该项目的档位钉成 OFF，
            //    而它的语义只是「这个人读过那段告知」
            verify(qlzgReviewWaiverMapper, never())
                    .selectListByScope(eq(QlzgWaiveScopeEnum.PROJECT), anyLong());
        }

        @Test
        @DisplayName("③ 那一行 ORG 留痕不在 → 抛 DEGRADED_REVIEW_WAIVER_MISSING，不退化成「就当 OFF 吧」")
        void aMissingOrgRowIsRefusedRatherThanAssumed() {
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of());

            ServiceException thrown = assertThrows(ServiceException.class,
                    () -> waiverService.resolveDegradedReviewMode());
            assertEquals(DEGRADED_REVIEW_WAIVER_MISSING.getCode(), thrown.getCode());

            // 🔴 「有行但已过期」与「有行但被程序性拒绝」同样不放行
            QlzgReviewWaiverDO expired = orgRowInEffect(ORG_WAIVER_ID);
            expired.setEffectiveTo(LocalDateTime.now().minusDays(1));
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(expired));
            assertEquals(DEGRADED_REVIEW_WAIVER_MISSING.getCode(),
                    assertThrows(ServiceException.class,
                            () -> waiverService.resolveDegradedReviewMode()).getCode());

            QlzgReviewWaiverDO rejected = orgRowInEffect(ORG_WAIVER_ID);
            rejected.setRejected(QlzgReviewWaiverDO.FLAG_TRUE);
            when(qlzgReviewWaiverMapper.selectListByScope(QlzgWaiveScopeEnum.ORG, TENANT_ID))
                    .thenReturn(List.of(rejected));
            assertEquals(DEGRADED_REVIEW_WAIVER_MISSING.getCode(),
                    assertThrows(ServiceException.class,
                            () -> waiverService.resolveDegradedReviewMode()).getCode(),
                    "一行【被程序性拒绝】的留痕被当成了授权依据 —— 它从来没有生效过");
        }
    }

    // ==================== ③ 部署脚本 ====================

    @Nested
    @DisplayName("③ 那一行 ORG 留痕是【交付物】，由部署脚本写")
    class DeploymentScript {

        @Test
        @DisplayName("脚本 30 写的行满足 #32 ③：ORG 级、reason 含「退化形态」、waived_by 由 NOT NULL 列逼着填")
        void theDeploymentScriptWritesTheRowTheSpecAsksFor() {
            String sql = readScript30();

            assertTrue(sql.contains("'ORG'"), "脚本里没有 ORG 级的行");
            assertTrue(sql.contains("退化形态"),
                    "reason 里没有「退化形态」四个字 —— V5 #32 ③ 逐字要求这个词");
            assertTrue(sql.contains("`to_mode`") && sql.contains("'OFF', 'OFF'"),
                    "from_mode 与 to_mode 不是同为 OFF —— 退化形态下没有任何人「改过」档位，"
                            + "写 ADVISORY → OFF 会在档案里造出一个从来没发生过的动作");
            assertTrue(sql.contains("@implementer_user_id"),
                    "waived_by 不是由实施人填的 —— 法第 26 条要求责任落到人");
            assertTrue(sql.contains("SET @implementer_user_id = NULL;"),
                    "🔴 那个变量的默认值不是 NULL 了。默认值必须是 NULL，"
                            + "这样「忘了改」的失败形状是 INSERT 撞 NOT NULL 列 —— "
                            + "这是【想要的】失败：一行没有主人的留痕不会报错，"
                            + "只会在三年后的质询现场变成一句「查不到是谁决定的」");
            assertTrue(sql.contains("@review_installed = 0"),
                    "🔴 那道「STANDARD 库上跑就什么都不做」的闸没了。"
                            + "少了它的后果是一次误跑脚本换来全机构的复核静默失效："
                            + "一行 ORG 级 to_mode = OFF 在 STANDARD 形态下【会被 "
                            + "QlzgReviewModeResolver 读到】，于是此后每一份新报告的 "
                            + "review_mode_effective 都冻结成 OFF，而界面上只有报告页顶部那条灰条");
            assertTrue(sql.contains("effective_to`, ") || sql.contains("`effective_to`"),
                    "列清单里没有 effective_to");
            assertTrue(sql.contains("NOT EXISTS"), "脚本不幂等了 —— 跑两次会留下两行"
                    + "都说自己授权了这件事，而 resolveDegradedReviewMode 取的是第一个命中的");
        }

        @Test
        @DisplayName("脚本刻意【不】自己写一份表清单 —— 那份清单的唯一权威是 QlzgModuleEnum#tablesOf")
        void theScriptDoesNotDuplicateTheTableList() {
            String sql = readScript30();
            // 🔴 这两条断言必须落在【剥掉注释之后】的 SQL 上：脚本的注释里
            //    恰恰要大段解释「为什么不在这里 DROP 表、为什么不在这里改 system_menu」，
            //    直接对全文断言的话，那段解释自己就会把守卫顶红 ——
            //    而一个恒红的守卫会被下一个人连规则一起删掉
            String code = stripSqlComments(sql);

            assertFalse(code.contains("DROP TABLE"),
                    "🔴 精简 schema 的 DROP 语句不该写死在增量脚本里：表清单的唯一权威是"
                            + "QlzgModuleEnum#tablesOf(Set)（45 张表的归组，测试 #31 ① 钉着）。"
                            + "复制一份就有第二份会漂开的事实，而漂开的表现是"
                            + "「部署文档说要 DROP 21 张、代码认为该 DROP 19 张」，"
                            + "多出来的两张表在库里静静躺着，谁也看不出它们不该在");
            assertFalse(code.contains("system_menu"),
                    "🔴 关菜单不该在 SQL 里做：形态是【配置】，用 DELETE / UPDATE system_menu "
                            + "去表达它是一次不可逆的写操作。客户从 REPORT_ONLY 升到 STANDARD 时"
                            + "要靠人记住当初删了哪些行 —— 记错一行就是一个"
                            + "「升级之后菜单还是少一块」的现场，且没有报错。"
                            + "运行时过滤（MenuVisibilityChecker）是可逆的：改配置 + 重启，菜单自己回来");
            // 🔴 反过来也要断：那两条【不做】的理由必须写在脚本里。
            //    「不做」这件事本身在代码里是不可见的 —— 没有注释的话，
            //    下一个交付 REPORT_ONLY 的人只会看到脚本写了一行留痕，
            //    然后自己去 system_menu 里删菜单
            assertTrue(sql.contains("system_menu"),
                    "脚本里连一句「为什么不在这里改 system_menu」都没有了 —— "
                            + "那个决定必须在交付物里说清楚，否则会被下一个人重新做一遍");
            assertTrue(sql.contains("QlzgModuleEnum"),
                    "脚本里没有指向表清单唯一权威的那句话");
        }
    }

    // ==================== 素材 ====================

    /**
     * {@code review} 模块的代表 Bean。🔴 断的是<b>接口</b>而不是实现类：
     * 业务代码注入的是接口，而「这个模块没装」的正确表达是
     * <b>按接口取也取不到任何一个 Bean</b>
     */
    private static final List<Class<?>> REVIEW_BEANS = List.of(
            QlzgReviewGateService.class, QlzgReviewModeService.class, QlzgReviewModeResolver.class,
            QlzgReviewQueryService.class, QlzgReviewRunService.class, QlzgReviewRuleService.class);

    /** {@code calc} 模块的代表 Bean */
    private static final List<Class<?>> CALC_BEANS = List.of(
            QlzgCalculationService.class, QlzgCalcEngineService.class, QlzgCalcResultService.class);

    /** {@code case} 模块的代表 Bean */
    private static final List<Class<?>> CASE_BEANS = List.of(
            QlzgCaseService.class, QlzgCaseRecallService.class,
            QlzgCaseSourceService.class, QlzgCaseImportService.class);

    /**
     * {@code core} 模块的代表 Bean —— ①④⑤ 的装配面
     *
     * <p>🔴 {@code QlzgReviewWaiverService} 也在这一组：它归 {@code core} 不归 {@code review}
     * （§2.6.2 那个反直觉归组，测试 #31 ③ 钉着同一件事）
     */
    private static final List<Class<?>> CORE_BEANS = List.of(
            QlzgProjectService.class, QlzgReportService.class, QlzgProvenanceService.class,
            QlzgFileAccessService.class, QlzgMaterialService.class, QlzgReviewWaiverService.class);

    // ==================== 扫描 ====================

    /**
     * 按一份形态扫一遍 {@code cn.enlev.ainb.module.qlzg}，<b>只注册 Bean 定义、从不 refresh</b>
     *
     * <p>🔴 不 refresh 是关键：refresh 会实例化全部非懒加载单例，
     * 于是这个测试就需要 DataSource、Redis、全部 Mapper 与一堆配置 ——
     * 而我们要断的只有一件事：<b>被关掉的模块的 Bean 连定义都没有</b>。
     * {@code ClassPathBeanDefinitionScanner} 在 {@code isCandidateComponent} 里
     * 就会调一次 {@code ConditionEvaluator#shouldSkip}，
     * 所以「{@code @QlzgModuleGate} 求值为假」在扫描期就已经落地了
     *
     * <p>⚠️ 也正因如此，{@code @Configuration} 类里的 {@code @Bean} 方法与
     * {@code @MapperScan} <b>不会</b>被处理（那是 {@code ConfigurationClassPostProcessor}
     * 在 refresh 里干的）。这不影响判据：35 个挂门控的类全是 stereotype
     */
    private static GenericApplicationContext scan(String form) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                "form-under-test", Map.of(QlzgModuleAssembly.PROPERTY, form)));
        new ClassPathBeanDefinitionScanner(context).scan("cn.enlev.ainb.module.qlzg");
        return context;
    }

    /**
     * 用一份坏配置扫一遍，返回<b>根因</b>的文案
     *
     * <p>🔴 断言必须落在根因上：{@code QlzgModuleAssembly} 抛的那段横幅是给人看的，
     * 而 Spring 把它包进 {@code BeanDefinitionStoreException} 之后，
     * 外层文案是「Failed to read candidate component class: …QlzgCalcResultController.class」——
     * 部署现场的人照着它去查一个压根没坏的 class 文件
     */
    private static String badForm(String form) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                "form-under-test", Map.of(QlzgModuleAssembly.PROPERTY, form)));
        try {
            Throwable thrown = assertThrows(Throwable.class,
                    () -> new ClassPathBeanDefinitionScanner(context)
                            .scan("cn.enlev.ainb.module.qlzg"),
                    "配置「" + form + "」应当让扫描期就失败");
            Throwable root = thrown;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            assertTrue(root instanceof IllegalStateException,
                    "根因不是 QlzgModuleAssembly 抛的那一句，而是 " + root.getClass().getName()
                            + "：" + root.getMessage());
            return String.valueOf(root.getMessage());
        } finally {
            context.close();
        }
    }

    private static TreeSet<String> definitions(GenericApplicationContext context) {
        return new TreeSet<>(List.of(context.getBeanDefinitionNames()));
    }

    /**
     * 按类型找 Bean 名。🔴 {@code allowEagerInit = false}：只读定义、不实例化
     *
     * <p>这就是 V5 #32 ⑥ 那句「{@code context.getBean} 抛
     * {@code NoSuchBeanDefinitionException}，不是返回 {@code null}」在不 refresh 的前提下的等价形式 ——
     * 返回 null 是 {@code @Autowired(required = false)} 的行为，
     * 而「定义不存在」才是「这个模块没装」的正确表达
     */
    private static String[] beanNames(GenericApplicationContext context, Class<?> type) {
        return context.getBeanFactory().getBeanNamesForType(type, true, false);
    }

    private static void assertNoBean(GenericApplicationContext context, Class<?> type, String module) {
        String[] names = beanNames(context, type);
        assertEquals(0, names.length,
                module + " 模块已经关掉了，而 " + type.getSimpleName() + " 仍然有 Bean 定义："
                        + List.of(names)
                        + "\n    🔴 查法：那个实现类上的 @QlzgModuleGate 是不是被摘掉了，"
                        + "或者门控挂的是别的模块（35 个门控类的清单见 "
                        + "ModuleAssemblyDisciplineTest#everyStereotypeInAGatedPackageCarriesTheGate）");
    }

    private static void assertHasBean(GenericApplicationContext context, Class<?> type) {
        String[] names = beanNames(context, type);
        assertTrue(names.length > 0,
                type.getSimpleName() + " 一个 Bean 定义都没有 —— 它属 core，"
                        + "任何形态下都该在。少了它的表现不是报错，是"
                        + "「退化形态下这条链上的某一环静默消失」");
    }

    private static TreeSet<String> difference(TreeSet<String> from, TreeSet<String> minus) {
        TreeSet<String> result = new TreeSet<>(from);
        result.removeAll(minus);
        return result;
    }

    // ==================== 打桩 ====================

    /** 退化形态：{@code review} 模块没装 → {@code QlzgReviewModeResolver} 这个 Bean 不存在 */
    private void degraded() {
        lenient().when(reviewModeResolverProvider.getIfAvailable()).thenReturn(null);
    }

    /** 标准形态：复核模块装着 */
    private void reviewInstalled() {
        lenient().when(reviewModeResolverProvider.getIfAvailable())
                .thenReturn(mock(QlzgReviewModeResolver.class));
    }

    private void stubHappyCreatePath() {
        lenient().when(noGenerator.generateProjectNo()).thenReturn("QLZG-2026-0001");
        lenient().when(projectMapper.insert(any(QlzgProjectDO.class))).thenAnswer(invocation -> {
            // 🔴 模拟 MP 回填主键：留痕必须写这个【生成的】id，
            //    所以这一桩不是装饰，它是「留痕在 insert 之后」这条断言的前提
            invocation.getArgument(0, QlzgProjectDO.class).setId(PROJECT_ID);
            return 1;
        });
    }

    private void stubHappyUpdatePath(boolean dbIsStatutory) {
        stubProjectInDb(dbIsStatutory);
        lenient().when(projectMapper.updateById(any(QlzgProjectDO.class))).thenReturn(1);
    }

    private void stubProjectInDb(boolean isStatutory) {
        QlzgProjectDO existing = new QlzgProjectDO();
        existing.setId(PROJECT_ID);
        existing.setProjectNo("QLZG-2026-0001");
        existing.setStatus(QlzgProjectStatusEnum.INIT.getStatus());
        existing.setCategoryCode(CATEGORY);
        existing.setIsStatutory(isStatutory);
        lenient().when(projectMapper.selectById(PROJECT_ID)).thenReturn(existing);
    }

    private QlzgProjectSaveReqVO req(boolean statutory, Boolean acknowledged) {
        QlzgProjectSaveReqVO reqVO = new QlzgProjectSaveReqVO();
        reqVO.setProjectName("某处住宅房地产市场价值评估");
        reqVO.setClientId(2048L);
        reqVO.setCategoryCode(CATEGORY);
        reqVO.setBaseDate(LocalDate.of(2026, 3, 14));
        reqVO.setIsStatutory(statutory);
        reqVO.setStatutoryAcknowledged(acknowledged);
        reqVO.setIsSecuritiesBusiness(false);
        reqVO.setIsStateOwned(false);
        reqVO.setAppraiserUserIds(List.of(9001L, 9002L));
        return reqVO;
    }

    private QlzgProjectSaveReqVO updateReq(boolean statutory, Boolean acknowledged) {
        QlzgProjectSaveReqVO reqVO = req(statutory, acknowledged);
        reqVO.setId(PROJECT_ID);
        return reqVO;
    }

    private QlzgReviewWaiverDO captureInserted() {
        ArgumentCaptor<QlzgReviewWaiverDO> captor = ArgumentCaptor.forClass(QlzgReviewWaiverDO.class);
        verify(qlzgReviewWaiverMapper).insert(captor.capture());
        return captor.getValue();
    }

    /** 一行【生效中】的 ORG 级 OFF 留痕，形状照抄部署脚本 30 写出来的那一行 */
    private static QlzgReviewWaiverDO orgRowInEffect(Long id) {
        QlzgReviewWaiverDO row = new QlzgReviewWaiverDO();
        row.setId(id);
        row.setWaiveScope(QlzgWaiveScopeEnum.ORG.getScope());
        row.setScopeRefId(TENANT_ID);
        row.setFromMode(QlzgReviewModeEnum.OFF.getMode());
        row.setToMode(QlzgReviewModeEnum.OFF.getMode());
        row.setReason("本机构采购的部署形态为退化形态（未安装机器复核模块）");
        row.setWaivedBy(9001L);
        row.setStatutoryAcknowledged(0);
        row.setAckText(null);
        row.setRejected(0);
        row.setEffectiveFrom(LocalDateTime.now().minusDays(30));
        row.setEffectiveTo(null);
        return row;
    }

    /**
     * 读部署脚本 30
     *
     * <p>🔴 按 {@code -qlzg-30-} 这个片段找，不写死文件名：
     * 文件名里带着日期，而日期是「这份脚本什么时候写的」，不是它的身份
     */
    private static String readScript30() {
        Path dir = repoRoot().resolve("sql/mysql/update");
        if (!Files.isDirectory(dir)) {
            return fail(dir + " 不存在 —— 这个目录只在 qlzg 分支上有");
        }
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> hits = files.filter(path -> path.getFileName().toString().contains("-qlzg-30-"))
                    .toList();
            assertEquals(1, hits.size(), "sql/mysql/update 下匹配 -qlzg-30- 的脚本应当恰好一份，实际是 "
                    + hits.stream().map(path -> path.getFileName().toString()).toList());
            return Files.readString(hits.get(0), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return fail("读不动 " + dir + "：" + ex);
        }
    }

    /**
     * 剥掉 SQL 的 {@code --} 注释，只留下会被 MySQL 执行的那部分
     *
     * <p>🔴 只处理行注释、不处理 {@code /* *}{@code /} 块注释：本仓的增量脚本一律用行注释，
     * 而块注释里嵌星号的写法在这里会拼出注释结束符。
     * ⚠️ 也不判「{@code --} 在不在引号里」：判了就要写一个 SQL 词法器，
     * 而这条判据的用途只是「别把解释性文字当成脚本要干的事」，
     * 一句字符串字面量里带 {@code --} 的话本方法会少算后半句 —— 那种脚本本身就该改
     */
    private static String stripSqlComments(String sql) {
        StringBuilder code = new StringBuilder(sql.length());
        for (String line : sql.split("\n", -1)) {
            int at = line.indexOf("--");
            code.append(at < 0 ? line : line.substring(0, at)).append('\n');
        }
        return code.toString();
    }

    /**
     * 仓库根。🔴 这是本仓第<b>六</b>份拷贝，抄而不抽的理由与
     * {@code ModuleAssemblyDisciplineTest#repoRoot()} 里那一段逐字相同：
     * 为一个「向上找八层」的私有工具建一个测试用的公共类，
     * 会让四个源码守卫都依赖一个不属于生产的构件，
     * 而它省下的只是十几行谁也不会再改的代码
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }

}
