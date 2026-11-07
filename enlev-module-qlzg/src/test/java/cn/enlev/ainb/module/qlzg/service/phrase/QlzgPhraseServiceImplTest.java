package cn.enlev.ainb.module.qlzg.service.phrase;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.phrase.vo.QlzgPhraseSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectIndexDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.phrase.QlzgPhraseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.subject.QlzgSubjectIndexMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseSourceEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_CONTENT_TEMPLATE_SYNTAX;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_NOT_APPROVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLACEHOLDER_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLACEHOLDER_UNRESOLVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLATFORM_REVIEW_FORBIDDEN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_PLATFORM_ROW_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_REQUEST_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PHRASE_TRIGGER_KEY_NOT_INDEXED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link QlzgPhraseServiceImpl} 的测试 —— §11.6 话术库的<b>写路径与闸门</b>
 *
 * <h3>🔴 本类最要紧的一组是 {@link CopyToOrg}，因为它是 56 条平台种子<b>唯一</b>能用起来的入口</h3>
 * 脚本 19 灌进去的 56 条一律是 {@code review_status = 'DRAFT'} 且 {@code tenant_id = 0}：
 * 平台行对机构既不可改也不可审（租户拦截器就是那堵墙，而 {@code system_tenant} 里
 * <b>没有</b> id = 0 的租户，所以「机构自己把平台行审成 APPROVED」这条路在任何租户上下文里都走不通），
 * 而候选列表那道 SQL 闸只取 APPROVED。两件事相乘的结论是：
 * <b>没有 {@code copyToOrg}，新机构的候选面板对每一个人都恒空、HTTP 200、日志干净</b>，
 * 而「空」与「机构没配话术」在界面上长得一模一样。
 *
 * <p>🔴 于是 {@link CopyToOrg#copyRerunsTheValidatorsBecauseTheSeedsWereInsertedDirectly}
 * 那三条不是普通的负面用例：种子是<b>直接 INSERT</b> 进来的，从没经过写路径的校验，
 * 复制是它们<b>第一次</b>被校验的机会。放过这里的后果是错误出现在最贵的那一刻 ——
 * 一条占位符键写错的种子被复制成机构行、被审核通过、进了候选，
 * 然后在评估师点「插入」那一刻抛 {@code PHRASE_PLACEHOLDER_UNRESOLVED}。
 *
 * <h3>🔴 {@link ReviewGuards#platformRowCannotBeReviewed_andTheMessageIsNotTheImmutableOne}</h3>
 * 「改」与「审」两条路拦的是不同的动作，出路也不同（前者是「复制一份再改」，
 * 后者是「复制一份，那份归你审」），所以<b>必须报不同的错</b>。
 * 共用一条文案的后果是技术负责人点「通过」时收到一句「不可修改」——
 * 而他并没有想改任何东西，于是他会去检查自己有没有误点了编辑框。
 *
 * <h3>🔴 {@link UpdateSplit}：三条语句各写各的列，谁也不许越界</h3>
 * {@code trigger_expr} 与 {@code placeholders} 挂着 {@code JacksonTypeHandler}，
 * 而 {@code LambdaUpdateWrapper#set} 默认不带 typeHandler 映射 ——
 * 一个 {@code Map} 会被当普通参数绑进去，写进 {@code json} 列的是它的
 * {@code toString}（{@code {a=1}}），MySQL 会<b>拒掉</b>它。
 * 反过来 {@code updateById} 的字段策略是 {@code NOT_NULL}，写不出 SQL NULL，
 * 所以那些<b>需要能被清空</b>的标量列必须走 wrapper。
 * 两条路各有半张表，本类把这条分界线钉住：{@code getSqlSet()} 里<b>不许</b>出现
 * 那两个 JSON 列，而 {@code updateById} 收到的实体<b>只许</b>有 id 与那两列。
 *
 * <h3>⚠️ 桩一律 {@code lenient()}，STRICT_STUBS 会把用不上的桩报成失败</h3>
 * {@code BaseMockitoUnitTest} 是 STRICT_STUBS，而它报的
 * {@code UnnecessaryStubbingException} 指向的是<b>那行正确的桩</b>，排查方向会整个跑偏。
 * 所以公共夹具里的桩一律 {@code lenient()}，各用例自己额外加的桩才用严格的
 * （那一条一定用得上，用不上就说明实现改了路径，正该红）。
 *
 * <h3>⚠️ 本 Mapper 的查询方法<b>全是</b> {@code default} 接口方法</h3>
 * Mockito 的 mock <b>不</b>执行 default 实现，所以每一个都要显式桩；
 * 而 {@code insert} 在真 MyBatis 里会回填生成的主键，mock 不会 ——
 * 不写 {@code thenAnswer} 回填的话，「返回新行编号」这类断言会退化成 {@code null == null}。
 *
 * @author 走进新时代
 */
public class QlzgPhraseServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 122L;
    private static final Long USER_ID = 1024L;
    private static final Long PHRASE_ID = 555L;
    private static final Long COPY_ID = 556L;
    private static final Long REPORT_ID = 66001L;
    private static final Long PROJECT_ID = 8001L;
    private static final Long SUBJECT_ID = 9001L;

    private static final String CATEGORY = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";
    private static final String SECTION = "S03";

    /** {@code phrase_name} 是 {@code varchar(255)} */
    private static final int NAME_COLUMN_WIDTH = 255;
    private static final String COPY_SUFFIX = "（副本）";

    @InjectMocks
    private QlzgPhraseServiceImpl service;

    /**
     * 🔴 字段名必须与被测类里的 {@code @Resource} 字段名一致，否则 {@code @InjectMocks}
     * 注不进去（{@code QlzgResourceFieldNameGuardTest} 守的就是这件事）
     */
    @Mock
    private QlzgPhraseMapper phraseMapper;
    @Mock
    private QlzgCategoryService categoryService;
    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgProjectMapper projectMapper;
    @Mock
    private QlzgSubjectIndexMapper subjectIndexMapper;
    @Mock
    private QlzgReportFieldMapper reportFieldMapper;

    private MockedStatic<SecurityFrameworkUtils> security;

    /**
     * 注册 {@link QlzgPhraseDO} 的 TableInfo
     *
     * <p>{@code updatePhrase} 那条 {@code LambdaUpdateWrapper.set(列, …)} 要把 lambda
     * 反解成列名，靠的是 {@code TableInfoHelper} 的缓存；纯 Mockito 测试没有
     * MyBatis 的启动过程去注册它。
     *
     * <p>🔴 只有<b>更新类的用例</b>会撞到这条，所以缺了它的症状是
     * 「复制与审核类全绿、更新类全红，报的还是 {@code MybatisPlusException}」——
     * 容易被误读成判定逻辑写错了。与 {@code QlzgCaseServiceImplTest} 同一写法。
     */
    @BeforeAll
    public static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), QlzgPhraseDO.class);
    }

    @BeforeEach
    void setUp() {
        // 🔴 没有租户上下文时 getRequiredTenantId 抛的是「租户未传递」，
        //    会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
        stubCategorySchema(List.of(SECTION), List.of("building_area", "location"),
                Map.of("right_type", true, "usage", true, "building_area", true));
    }

    @AfterEach
    void tearDown() {
        security.close();
        TenantContextHolder.clear();
    }

    // ==================== copyToOrg ====================

    @Nested
    @DisplayName("🔴 copyToOrg：平台种子唯一能用起来的入口")
    class CopyToOrg {

        @Test
        @DisplayName("审核状态 / 命中次数 / 来源一律不继承，基础分与条款号继承")
        void copyResetsReviewUsageAndSourceEvenWhenTheSourceIsApprovedAndPopular() {
            QlzgPhraseDO source = phrase(1L, "划拨土地使用权限制");
            source.setTenantId(QlzgPhraseDO.TENANT_ID_PLATFORM);
            source.setOrgId(null);
            source.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            source.setSource(QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource());
            source.setUsageCount(37);
            source.setScoreBase(12);
            source.setClauseRef("中评协〔2018〕35号 第十四条(三)(十一)");
            source.setReviewedBy(9L);
            source.setReviewedAt(LocalDateTime.of(2026, 3, 16, 10, 0));
            stubVisible(source);
            stubInsertBackfills(COPY_ID);

            Long id = service.copyToOrg(PHRASE_ID);

            assertEquals(COPY_ID, id,
                    "🔴 返回值来自 insert 之后 DO 上被回填的主键。"
                            + "mock 不回填的话这里会是 null == null，断言恒真");
            QlzgPhraseDO copy = capturedInsert();
            assertEquals("划拨土地使用权限制" + COPY_SUFFIX, copy.getPhraseName());
            assertEquals(QlzgPhraseReviewStatusEnum.DRAFT.getStatus(), copy.getReviewStatus(),
                    "🔴 继承 APPROVED 的话，一份没人审过的复制品就直接进了候选列表 —— "
                            + "而 source_type=PHRASE 在报告里不标红（R16 抓不到），"
                            + "评估师看不出这段文字没有本机构的审核留痕");
            assertEquals(QlzgPhraseSourceEnum.MANUAL.getSource(), copy.getSource(),
                    "继承 FROM_AI_EDITED 的话它会白拿打分公式的 +2，"
                            + "而那 2 分是给「AI 生成、被评估师改写之后沉淀下来的段落」的");
            assertEquals(0, copy.getUsageCount(),
                    "继承 37 的话它会白拿 ln(38)×3 ≈ 10.9 分，排在真正被本机构用过 37 次的那条前面");
            assertEquals(TENANT_ID, copy.getOrgId(),
                    "org_id 必须是本机构：打分公式的「本机构 +5」靠它，"
                            + "而且它决定这一行在管理页上归谁改");
            assertEquals(12, copy.getScoreBase(),
                    "基础分要继承 —— 它是【人给的】排序意图，复制一份就该保留那份意图");
            assertEquals("中评协〔2018〕35号 第十四条(三)(十一)", copy.getClauseRef(),
                    "条款号要继承：复制出来的那份讲的还是同一段准则依据");
            assertNull(copy.getReviewedBy(), "审核人不能继承：那不是本机构的人批的");
            assertNull(copy.getReviewedAt());
            assertEquals(CATEGORY, copy.getCategoryCode());
            assertEquals(SECTION, copy.getSectionCode());
        }

        @Test
        @DisplayName("名字先截到 251 字再加「（副本）」，总长恰好不超过列宽 255")
        void longNameIsTruncatedSoTheCopyStillFitsTheColumn() {
            QlzgPhraseDO source = phrase(1L, "名".repeat(300));
            stubVisible(source);
            stubInsertBackfills(COPY_ID);

            service.copyToOrg(PHRASE_ID);

            String name = capturedInsert().getPhraseName();
            assertTrue(name.length() <= NAME_COLUMN_WIDTH,
                    "复制出来的名字长 " + name.length() + " 字，超过列宽 " + NAME_COLUMN_WIDTH
                            + "。🔴 后果不是「复制失败，名字太长」这句人话："
                            + "MySQL 非严格模式下【静默截断】、严格模式下报 Data too long，"
                            + "两种都让人以为是数据库出了问题");
            assertTrue(name.endsWith(COPY_SUFFIX),
                    "截断必须发生在【加后缀之前】，否则后缀会被截掉，"
                            + "而「这是一份复制品」这个信息就没了 —— 实际是 " + name);
            assertEquals(251 + COPY_SUFFIX.length(), name.length(),
                    "截断点应当正好是 251，把列宽用满");
        }

        @Test
        @DisplayName("🔴 placeholders 由正文重新解析，不抄源行那一列")
        void placeholdersAreReparsedNotCopied() {
            QlzgPhraseDO source = phrase(1L, "建筑面积");
            source.setContent("建筑面积为{building_area}平方米，坐落于{location}。");
            // 🔴 这就是「有人手工改过正文而没同步派生列」之后源行的样子
            source.setPlaceholders(new ArrayList<>(List.of("building_area", "stale_key")));
            stubVisible(source);
            stubInsertBackfills(COPY_ID);

            service.copyToOrg(PHRASE_ID);

            assertEquals(List.of("building_area", "location"), capturedInsert().getPlaceholders(),
                    "🔴 placeholders 是「发布时解析、运行时不重算」的派生列，"
                            + "没有任何地方会替它纠偏。抄源行就等于把一份陈旧清单带进新行，"
                            + "而 I4-d 的成文引擎按它去取数 —— 多出来的 stale_key 取不到值，"
                            + "少一个键则正文里留下一个没被替换的 {field_key}");
        }

        @Test
        @DisplayName("🔴 trigger_expr 复制成一个【新】Map，不与源行共用引用")
        void triggerExprIsCopiedNotShared() {
            QlzgPhraseDO source = phrase(1L, "划拨土地使用权限制");
            Map<String, Object> trigger = new LinkedHashMap<>();
            trigger.put("right_type", "划拨");
            source.setTriggerExpr(trigger);
            stubVisible(source);
            stubInsertBackfills(COPY_ID);

            service.copyToOrg(PHRASE_ID);

            QlzgPhraseDO copy = capturedInsert();
            assertEquals(Map.of("right_type", "划拨"), copy.getTriggerExpr());
            assertNotSame(trigger, copy.getTriggerExpr(),
                    "共用引用的话，改副本的触发条件会同时改掉平台上那条种子的内存对象 —— "
                            + "而两者在同一个请求里都被读过，谁先谁后决定库里落成什么");
        }

        @Test
        @DisplayName("🔴🔴 复制会【重走一遍校验】——种子是直接 INSERT 进来的，这是它们第一次被校验")
        void copyRerunsTheValidatorsBecauseTheSeedsWereInsertedDirectly() {
            // ① 正文里有 poi-tl 的模板语法
            QlzgPhraseDO templateSyntax = phrase(1L, "从模板复制来的");
            templateSyntax.setContent("建筑面积为{{building_area}}平方米。");
            stubVisible(templateSyntax);
            assertRejected(() -> service.copyToOrg(PHRASE_ID), PHRASE_CONTENT_TEMPLATE_SYNTAX);

            // ② 触发键不在 indexed=true 的集合里
            QlzgPhraseDO badKey = phrase(2L, "键写错的");
            badKey.setContent("一段没有占位符的正文。");
            badKey.setTriggerExpr(new LinkedHashMap<>(Map.of("purpose", "抵押")));
            stubVisible(badKey);
            assertRejected(() -> service.copyToOrg(PHRASE_ID), PHRASE_TRIGGER_KEY_NOT_INDEXED);

            // ③ 占位符键不在品类的字段词表里
            QlzgPhraseDO badPlaceholder = phrase(3L, "占位符键写错的");
            badPlaceholder.setContent("坐落为{address}。");
            stubVisible(badPlaceholder);
            assertRejected(() -> service.copyToOrg(PHRASE_ID), PHRASE_PLACEHOLDER_UNKNOWN);

            verify(phraseMapper, never()).insert(any(QlzgPhraseDO.class));
        }

        @Test
        @DisplayName("源行看不见（不存在或属于别的机构）时报不存在，而不是报「不可审」")
        void copyOfAnInvisiblePhraseIsNotFound() {
            when(phraseMapper.selectVisibleById(TENANT_ID, PHRASE_ID)).thenReturn(null);

            assertRejected(() -> service.copyToOrg(PHRASE_ID), PHRASE_NOT_EXISTS);
            verify(phraseMapper, never()).insert(any(QlzgPhraseDO.class));
        }
    }

    // ==================== 平台行的两道闸 ====================

    @Nested
    @DisplayName("🔴 平台行：「改」与「审」报的是两条不同的错")
    class ReviewGuards {

        @Test
        @DisplayName("审平台行 → PHRASE_PLATFORM_REVIEW_FORBIDDEN，且不是「不可修改」那一条")
        void platformRowCannotBeReviewed_andTheMessageIsNotTheImmutableOne() {
            stubVisible(platformPhrase());

            ServiceException e = assertRejected(
                    () -> service.reviewPhrase(PHRASE_ID, "APPROVED"),
                    PHRASE_PLATFORM_REVIEW_FORBIDDEN);

            assertNotEquals(PHRASE_PLATFORM_ROW_IMMUTABLE.getCode(), e.getCode(),
                    "🔴 两条闸共用一条文案的后果：技术负责人点「通过」时收到一句「平台话术不可修改」，"
                            + "而他并没有想改任何东西 —— 他会去检查自己有没有误点了编辑框，"
                            + "而真正的出路（复制一份，那份归你审）一句话都没提到");
            verify(phraseMapper, never()).markReviewed(anyLong(), any(), any(), any());
        }

        @Test
        @DisplayName("改平台行的正文 → PHRASE_PLATFORM_ROW_IMMUTABLE")
        void platformRowCannotBeUpdated_andThatOneIsTheImmutableMessage() {
            stubVisible(platformPhrase());

            assertRejected(() -> service.updateContent(PHRASE_ID, "改过的正文"),
                    PHRASE_PLATFORM_ROW_IMMUTABLE);
            verify(phraseMapper, never()).updateContentAndResetReview(anyLong(), any());
        }

        @Test
        @DisplayName("批准时把【谁批的、什么时候批的】一起写下去")
        void approvingRecordsWhoAndWhen() {
            stubVisible(ownedPhrase());
            when(phraseMapper.markReviewed(eq(PHRASE_ID),
                    eq(QlzgPhraseReviewStatusEnum.APPROVED.getStatus()),
                    eq(USER_ID), any(LocalDateTime.class))).thenReturn(1);

            service.reviewPhrase(PHRASE_ID, "APPROVED");

            ArgumentCaptor<LocalDateTime> at = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(phraseMapper).markReviewed(eq(PHRASE_ID),
                    eq(QlzgPhraseReviewStatusEnum.APPROVED.getStatus()), eq(USER_ID), at.capture());
            assertNotNull(at.getValue(),
                    "🔴 reviewed_by 是质询现场「这段免责声明是谁批的」唯一的答案，"
                            + "reviewed_at 是「他批的是哪一版正文」唯一的答案，两个都不能空");
        }

        @Test
        @DisplayName("驳回时把上一次批准的审核人与审核时间清掉")
        void rejectingClearsTheReviewer() {
            QlzgPhraseDO owned = ownedPhrase();
            owned.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            owned.setReviewedBy(77L);
            owned.setReviewedAt(LocalDateTime.of(2026, 1, 1, 9, 0));
            stubVisible(owned);
            when(phraseMapper.markReviewed(PHRASE_ID,
                    QlzgPhraseReviewStatusEnum.REJECTED.getStatus(), null, null)).thenReturn(1);

            service.reviewPhrase(PHRASE_ID, "REJECTED");

            verify(phraseMapper).markReviewed(PHRASE_ID,
                    QlzgPhraseReviewStatusEnum.REJECTED.getStatus(), null, null);
            // 🔴 留着的话，管理页上「已驳回」那一行还挂着上一次批准的人名与时间，
            //    而下一次批准之前它一直是这个状态 —— 读的人分不清
            //    「张三批过又被驳回」与「张三批的、现在生效」
        }

        @Test
        @DisplayName("不认识的审核状态在碰 Mapper 之前就被拒，且报错里带着收到的那个值")
        void unknownStatusIsRejectedBeforeTouchingTheMapper() {
            QlzgPhraseDO owned = ownedPhrase();
            stubVisible(owned);

            ServiceException e = assertRejected(
                    () -> service.reviewPhrase(PHRASE_ID, "MAYBE"), PHRASE_REQUEST_INVALID);

            assertTrue(e.getMessage().contains("MAYBE"),
                    "报错要把收到的那个值说出来，否则配置的人不知道是自己拼错了："
                            + e.getMessage());
            verify(phraseMapper, never()).markReviewed(anyLong(), any(), any(), any());
        }

        @Test
        @DisplayName("markReviewed 命中 0 行时翻译成一句人话，而不是「保存成功、改了 0 行」")
        void markReviewedReturningZeroBecomesAReadableError() {
            QlzgPhraseDO owned = ownedPhrase();
            stubVisible(owned);
            when(phraseMapper.markReviewed(anyLong(), any(), any(), any())).thenReturn(0);

            assertRejected(() -> service.reviewPhrase(PHRASE_ID, "REJECTED"), PHRASE_NOT_EXISTS);
        }
    }

    // ==================== updatePhrase 的三条语句 ====================

    @Nested
    @DisplayName("🔴 更新走三条语句：JSON 列与可清空的标量列各走各的路")
    class UpdateSplit {

        @Test
        @DisplayName("wrapper 的 SET 里不许出现两个 JSON 列，updateById 收到的实体只许有 id 与那两列")
        void jsonColumnsTravelAloneThroughUpdateById() {
            QlzgPhraseDO existing = ownedPhrase();
            existing.setContent("坐落为{location}。");
            stubVisible(existing);

            service.updatePhrase(reqVO("坐落为{location}。", Map.of("right_type", "划拨")));

            String sqlSet = capturedWrapper().getSqlSet();
            assertTrue(sqlSet.contains("phrase_name"), "SET = " + sqlSet);
            assertTrue(sqlSet.contains("review_status"),
                    "🔴 改任何东西都要把审核状态打回草稿：一条被批准为「只在划拨土地时出现」的话术，"
                            + "改成无条件触发之后会出现在它从没被审过的语境里。SET = " + sqlSet);
            assertTrue(sqlSet.contains("reviewed_by") && sqlSet.contains("reviewed_at"),
                    "复位审核状态必须连审核人与审核时间一起清，否则链条看起来还是完整的。SET = " + sqlSet);
            assertTrue(sqlSet.contains("clause_ref") && sqlSet.contains("score_base"),
                    "这两列要能被清成 SQL NULL，而 updateById 的 NOT_NULL 策略写不出 NULL。SET = " + sqlSet);
            assertTrue(!sqlSet.contains("trigger_expr") && !sqlSet.contains("placeholders"),
                    "🔴 两个 JSON 列绝不能走 wrapper：set() 默认不带 typeHandler 映射，"
                            + "一个 Map 会被当普通参数绑进去，写进 json 列的是它的 toString（{a=1}），"
                            + "MySQL 会拒掉它。SET = " + sqlSet);
            assertTrue(!sqlSet.contains("content"),
                    "正文走 updateContentAndResetReview（它把复位做成同一条语句的副作用），"
                            + "不走这条 wrapper。SET = " + sqlSet);

            QlzgPhraseDO jsonColumns = capturedUpdateById();
            assertEquals(PHRASE_ID, jsonColumns.getId());
            assertEquals(Map.of("right_type", "划拨"), jsonColumns.getTriggerExpr());
            assertEquals(List.of("location"), jsonColumns.getPlaceholders());
            assertNull(jsonColumns.getContent(),
                    "🔴 这个实体上多 set 一个字段，就多一列被这条语句悄悄改写 —— "
                            + "而它是【只写两个 JSON 列】的那一条");
            assertNull(jsonColumns.getPhraseName());
            assertNull(jsonColumns.getReviewStatus());
            assertNull(jsonColumns.getScoreBase());
        }

        @Test
        @DisplayName("正文没变时不发 updateContentAndResetReview，但审核状态照样复位")
        void unchangedContentSkipsTheContentStatementButStillResetsReview() {
            QlzgPhraseDO existing = ownedPhrase();
            existing.setContent("坐落为{location}。");
            existing.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            stubVisible(existing);

            service.updatePhrase(reqVO("坐落为{location}。", Map.of()));

            verify(phraseMapper, never()).updateContentAndResetReview(anyLong(), any());
            assertTrue(capturedWrapper().getSqlSet().contains("review_status"),
                    "🔴 正文没变不等于审核状态可以不动：这一次改的可能是触发条件，"
                            + "而「什么时候会出现」变了，原来那次审核就不再覆盖它");
        }

        @Test
        @DisplayName("正文变了才发 updateContentAndResetReview")
        void changedContentGoesThroughTheAtomicResetStatement() {
            QlzgPhraseDO existing = ownedPhrase();
            existing.setContent("旧正文。");
            stubVisible(existing);
            when(phraseMapper.updateContentAndResetReview(PHRASE_ID, "坐落为{location}。"))
                    .thenReturn(1);

            service.updatePhrase(reqVO("坐落为{location}。", Map.of()));

            verify(phraseMapper).updateContentAndResetReview(PHRASE_ID, "坐落为{location}。");
        }

        @Test
        @DisplayName("🔴 清空触发条件写的是空 Map 而不是 null")
        void clearingTheTriggerWritesAnEmptyMapNotNull() {
            QlzgPhraseDO existing = ownedPhrase();
            existing.setContent("一段没有占位符的正文。");
            existing.setTriggerExpr(new LinkedHashMap<>(Map.of("right_type", "划拨")));
            stubVisible(existing);

            service.updatePhrase(reqVO("一段没有占位符的正文。", null));

            QlzgPhraseDO jsonColumns = capturedUpdateById();
            assertNotNull(jsonColumns.getTriggerExpr(),
                    "🔴 写 null 的话 updateById 的 NOT_NULL 策略会把它整个跳过，"
                            + "于是「机构把这条话术改成无条件了」这个动作静默失效 —— "
                            + "界面空了、库里还挂着 right_type=划拨，"
                            + "而它在出让土地的报告里恒不出现，没人知道为什么");
            assertTrue(jsonColumns.getTriggerExpr().isEmpty(),
                    "本仓的口径是「清空 = 空容器」，不是 null。实际是 " + jsonColumns.getTriggerExpr());
        }
    }

    // ==================== renderForReport ====================

    @Nested
    @DisplayName("🔴 插入那一刻的三道复核")
    class RenderGates {

        @Test
        @DisplayName("APPROVED 在插入那一刻再复核一次——候选列表是几秒前拉的")
        void approvedIsRecheckedAtInsertTime() {
            QlzgPhraseDO rejected = ownedPhrase();
            rejected.setReviewStatus(QlzgPhraseReviewStatusEnum.REJECTED.getStatus());
            stubVisible(rejected);

            assertRejected(() -> service.renderForReport(PHRASE_ID, REPORT_ID), PHRASE_NOT_APPROVED);
            // 🔴 少这一步的表现是「一段被驳回的话术进了报告」，而报告上印着的 reviewed_at
            //    是它被批准那一刻的时间 —— 看起来完全自洽
            verifyNoReportChain();
        }

        @Test
        @DisplayName("有一个占位符取不到值就整段拒绝，不做「留空着插进去」")
        void unresolvedPlaceholderRefusesToEnterTheReport() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("建筑面积为{building_area}平方米。");
            stubVisible(phrase);
            stubReportChain(List.of(), List.of());

            ServiceException e = assertRejected(
                    () -> service.renderForReport(PHRASE_ID, REPORT_ID),
                    PHRASE_PLACEHOLDER_UNRESOLVED);

            assertTrue(e.getMessage().contains("building_area"),
                    "报错要说出是哪一个键取不到值：" + e.getMessage());
            // 🔴 两个命名空间都要点出来。只说「在当前标的上取不到值」会把人引到标的属性页
            //    去找一个根本不是标的属性的键 —— client_name / subject_desc / purpose
            //    这一类只可能来自报告字段，照着那句话找是找不到的（我自己走查时就被带偏过）
            assertTrue(e.getMessage().contains("报告字段") && e.getMessage().contains("标的属性"),
                    "报错要说清是【两处】都没有，而不是只指兜底那一处：" + e.getMessage());
        }

        @Test
        @DisplayName("模板双花括号是【警告】不是错误——它属于 poi-tl，替换器不碰它")
        void templateSyntaxIsCarriedAsAWarningNotAnError() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("本段由{{report_date}}自动填。");
            stubVisible(phrase);
            stubReportChain(List.of(), List.of());

            QlzgPhraseService.Rendered rendered = service.renderForReport(PHRASE_ID, REPORT_ID);

            assertEquals("本段由{{report_date}}自动填。", rendered.content(),
                    "模板语法必须原样保留：它是给 poi-tl 的，替换器动了它就等于把模板改坏了");
            assertEquals(List.of("{{report_date}}"), rendered.warnings(),
                    "🔴 但必须作为警告回给前端：存话术的那一刻评估师在场，"
                            + "提示一句「这里可能是从模板复制来的」他能当场改掉；"
                            + "插进报告时才提示，那段文字已经进正文了");
        }

        @Test
        @DisplayName("占位符全都取得到值时 warnings 是空的")
        void cleanRenderHasNoWarnings() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("建筑面积为{building_area}平方米。");
            stubVisible(phrase);
            stubReportChain(List.of(reportField("building_area", "1200")), List.of());

            QlzgPhraseService.Rendered rendered = service.renderForReport(PHRASE_ID, REPORT_ID);

            assertEquals("建筑面积为1200平方米。", rendered.content());
            assertEquals(List.of(), rendered.warnings());
        }
    }

    // ==================== 事实袋的装配 ====================

    @Nested
    @DisplayName("🔴 buildContext：报告字段优先，标的属性索引兜底")
    class ContextAssembly {

        @Test
        @DisplayName("同一个键两边都有值时，报告字段赢")
        void reportFieldWinsOverSubjectIndexForTheSameKey() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("建筑面积为{building_area}平方米。");
            stubVisible(phrase);
            stubReportChain(List.of(reportField("building_area", "1500")),
                    List.of(subjectAttr("building_area", "1200")));

            assertEquals("建筑面积为1500平方米。",
                    service.renderForReport(PHRASE_ID, REPORT_ID).content(),
                    "🔴 报告字段排在前面是因为它是「这份报告【说】了什么」—— "
                            + "评估师可能已经把某个值改过，而话术要匹配的是报告即将印出去的那个事实，"
                            + "不是标的档案里那个旧事实。QlzgPhraseContext.put 是 putIfAbsent，"
                            + "所以先写的赢");
        }

        @Test
        @DisplayName("标的属性那一列取的是【索引表】，不是 attrs 原文")
        void factsComeFromTheSubjectIndexTable() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("建筑面积为{building_area}平方米。");
            stubVisible(phrase);
            stubReportChain(List.of(), List.of(subjectAttr("building_area", "1200")));

            service.renderForReport(PHRASE_ID, REPORT_ID);

            verify(subjectIndexMapper).selectListBySubjectId(TENANT_ID, SUBJECT_ID);
            // 🔴 两个理由：① 投影已经归一化过，attrs 里可能还是前端传上来的原始类型；
            //    ② 案例召回读的也是这张表 —— 同一份事实喂两个引擎，才不会出现
            //    「召回按建筑面积 1200 找到了案例，而话术按 1,200 没触发」这种两处都不报错的分歧
        }

        @Test
        @DisplayName("报告没挂标的时不去查索引表")
        void subjectIndexIsSkippedWhenTheReportHasNoSubject() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("一段没有占位符的正文。");
            stubVisible(phrase);
            QlzgReportDO report = report();
            report.setSubjectId(null);
            when(reportMapper.selectById(REPORT_ID)).thenReturn(report);
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project());
            when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of());

            assertEquals("一段没有占位符的正文。",
                    service.renderForReport(PHRASE_ID, REPORT_ID).content());
            verify(subjectIndexMapper, never()).selectListBySubjectId(anyLong(), anyLong());
        }

        @Test
        @DisplayName("数值列与日期列也能进事实袋，且按 文本 → 数值 → 日期 的顺序取第一个非空")
        void numericAndDateColumnsAreNormalizedIntoFacts() {
            QlzgPhraseDO phrase = ownedPhrase();
            phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
            phrase.setContent("{building_area} 与 {base_date}。");
            stubVisible(phrase);
            QlzgReportFieldDO numeric = new QlzgReportFieldDO();
            numeric.setFieldKey("building_area");
            numeric.setValueNum(new BigDecimal("1200.50"));
            QlzgReportFieldDO date = new QlzgReportFieldDO();
            date.setFieldKey("base_date");
            date.setValueDate(LocalDate.of(2026, 3, 16));
            stubReportChain(List.of(numeric, date), List.of());

            assertEquals("1200.50 与 2026-03-16。",
                    service.renderForReport(PHRASE_ID, REPORT_ID).content(),
                    "🔴 日期必须是 yyyy-MM-dd，不能是 2026-03-16T00:00 —— "
                            + "后者是 LocalDateTime.toString() 的形状，读起来像一份出错了的时间戳");
        }
    }

    // ==================== 计数与召回入口 ====================

    @Nested
    @DisplayName("markUsed 与 getCandidateList 的两个容易做反的地方")
    class UsageAndCandidates {

        @Test
        @DisplayName("🔴 markUsed 不先 selectVisibleById——平台种子也要能累加")
        void markUsedDoesNotPreselectSoPlatformSeedsAlsoCount() {
            when(phraseMapper.incrementUsageCount(PHRASE_ID)).thenReturn(1);

            service.markUsed(PHRASE_ID);

            verify(phraseMapper).incrementUsageCount(PHRASE_ID);
            verify(phraseMapper, never()).selectVisibleById(anyLong(), anyLong());
            // 🔴 先探一次的话，incrementUsageCount 自己虽然关了租户拦截，
            //    但那道 selectVisibleById 对 tenant_id = 0 的行照样能查到 —— 真正的坑是
            //    反过来：有人给 markUsed 加一道「必须是本机构的」校验，
            //    于是平台种子恒不累加、返回 0、抛 PHRASE_NOT_EXISTS，
            //    而平台种子恰恰是新机构在能自建话术之前唯一能用的那一批，
            //    I26「该往话术库补什么」读到的会是「平台那 56 条从来没人用过」
        }

        @Test
        @DisplayName("命中 0 行时报不存在，不静默")
        void markUsedOnAMissingRowIsNotFound() {
            when(phraseMapper.incrementUsageCount(PHRASE_ID)).thenReturn(0);

            assertRejected(() -> service.markUsed(PHRASE_ID), PHRASE_NOT_EXISTS);
        }

        @Test
        @DisplayName("🔴 空白的章节码到 Mapper 时是 null，而 null 意味着【只】要通用话术")
        void aBlankSectionCodeReachesTheMapperAsNull() {
            when(reportMapper.selectById(REPORT_ID)).thenReturn(report());
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project());
            when(phraseMapper.selectCandidateList(TENANT_ID, CATEGORY, null))
                    .thenReturn(List.of());

            service.getCandidateList(REPORT_ID, "   ");

            verify(phraseMapper).selectCandidateList(TENANT_ID, CATEGORY, null);
            // 🔴 selectCandidateList 的 sectionCode 是【plain eq】，不是 eqIfPresent：
            //    null 时那一支走的是 isNull(section_code)，即「只返回不限章节的通用话术」。
            //    而 56 条平台种子的 section_code 全都非空，所以作业台要是不传当前光标所在的那一节，
            //    拿到的是【0 条】—— 界面上是一个空面板，与「机构没配话术」长得一模一样
        }

        @Test
        @DisplayName("候选为空时在建事实袋之前就返回，不去查报告字段与标的索引")
        void emptyCandidateListShortCircuitsBeforeBuildingTheContext() {
            when(reportMapper.selectById(REPORT_ID)).thenReturn(report());
            when(projectMapper.selectById(PROJECT_ID)).thenReturn(project());
            when(phraseMapper.selectCandidateList(TENANT_ID, CATEGORY, SECTION))
                    .thenReturn(List.of());

            assertEquals(List.of(), service.getCandidateList(REPORT_ID, SECTION));
            verify(reportFieldMapper, never()).selectListByReportId(anyLong());
            verify(subjectIndexMapper, never()).selectListBySubjectId(anyLong(), anyLong());
        }
    }

    // ==================== 夹具 ====================

    private QlzgPhraseDO phrase(Long id, String name) {
        QlzgPhraseDO phrase = new QlzgPhraseDO();
        phrase.setId(id);
        phrase.setPhraseName(name);
        phrase.setCategoryCode(CATEGORY);
        phrase.setSectionCode(SECTION);
        phrase.setContent("一段没有占位符的正文。");
        phrase.setPlaceholders(new ArrayList<>());
        phrase.setTriggerExpr(new LinkedHashMap<>());
        phrase.setScoreBase(0);
        phrase.setUsageCount(0);
        phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
        phrase.setSource(QlzgPhraseSourceEnum.MANUAL.getSource());
        return phrase;
    }

    /** 一条平台种子行：{@code tenant_id = 0} */
    private QlzgPhraseDO platformPhrase() {
        QlzgPhraseDO phrase = phrase(PHRASE_ID, "划拨土地使用权限制");
        phrase.setTenantId(QlzgPhraseDO.TENANT_ID_PLATFORM);
        return phrase;
    }

    /** 一条本机构自己的行 */
    private QlzgPhraseDO ownedPhrase() {
        QlzgPhraseDO phrase = phrase(PHRASE_ID, "本机构的一条话术");
        phrase.setTenantId(TENANT_ID);
        phrase.setOrgId(TENANT_ID);
        return phrase;
    }

    private QlzgPhraseSaveReqVO reqVO(String content, Map<String, Object> triggerExpr) {
        QlzgPhraseSaveReqVO reqVO = new QlzgPhraseSaveReqVO();
        reqVO.setId(PHRASE_ID);
        reqVO.setPhraseName("本机构的一条话术");
        reqVO.setCategoryCode(CATEGORY);
        reqVO.setSectionCode(SECTION);
        reqVO.setContent(content);
        reqVO.setClauseRef("中评协〔2018〕35号 第十四条(三)");
        reqVO.setTriggerExpr(triggerExpr == null ? null : new LinkedHashMap<>(triggerExpr));
        reqVO.setScoreBase(0);
        return reqVO;
    }

    private QlzgReportDO report() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        report.setSubjectId(SUBJECT_ID);
        return report;
    }

    private QlzgProjectDO project() {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setCategoryCode(CATEGORY);
        return project;
    }

    private static QlzgReportFieldDO reportField(String key, String value) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setReportId(REPORT_ID);
        field.setFieldKey(key);
        field.setValueStr(value);
        return field;
    }

    private static QlzgSubjectIndexDO subjectAttr(String key, String value) {
        QlzgSubjectIndexDO index = new QlzgSubjectIndexDO();
        index.setSubjectId(SUBJECT_ID);
        index.setAttrKey(key);
        index.setAttrValueStr(value);
        return index;
    }

    // ==================== 桩 ====================

    private void stubVisible(QlzgPhraseDO phrase) {
        // 🔴 lenient：负面用例里它照样要被调，但有的用例在调到它之前就抛了
        lenient().when(phraseMapper.selectVisibleById(TENANT_ID, PHRASE_ID)).thenReturn(phrase);
    }

    /**
     * 🔴 {@code thenAnswer} 回填主键：真 MyBatis 的 {@code insert} 会把生成的 id 写回实体，
     * mock 不会。少了这一句，「返回新行编号」的断言会退化成 {@code null == null}
     */
    private void stubInsertBackfills(Long newId) {
        lenient().when(phraseMapper.insert(any(QlzgPhraseDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgPhraseDO.class).setId(newId);
            return 1;
        });
    }

    /** 报告 → 项目 → 报告字段 → 标的索引，一整条链 */
    private void stubReportChain(List<QlzgReportFieldDO> fields, List<QlzgSubjectIndexDO> attrs) {
        when(reportMapper.selectById(REPORT_ID)).thenReturn(report());
        when(projectMapper.selectById(PROJECT_ID)).thenReturn(project());
        when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(fields);
        lenient().when(subjectIndexMapper.selectListBySubjectId(TENANT_ID, SUBJECT_ID))
                .thenReturn(attrs);
    }

    private void verifyNoReportChain() {
        verify(reportFieldMapper, never()).selectListByReportId(anyLong());
        verify(subjectIndexMapper, never()).selectListBySubjectId(anyLong(), anyLong());
    }

    /**
     * 品类 schema 桩
     *
     * @param sectionCodes      {@code section_schema} 的章节码，{@code validateCodes} 查它
     * @param sectionFieldKeys  每个章节声明的 {@code field_key}，
     *                          {@code buildVocabulary} 把它们并进词表
     * @param paramKeys         {@code param_schema} 的键 → 是否 {@code indexed}
     */
    private void stubCategorySchema(List<String> sectionCodes, List<String> sectionFieldKeys,
                                    Map<String, Boolean> paramKeys) {
        List<QlzgParamSchemaItem> items = new ArrayList<>();
        paramKeys.forEach((key, indexed) -> {
            QlzgParamSchemaItem item = new QlzgParamSchemaItem();
            item.setKey(key);
            item.setLabel(key);
            item.setIndexed(indexed);
            items.add(item);
        });
        List<QlzgSectionSchema.Node> nodes = new ArrayList<>();
        for (String code : sectionCodes) {
            nodes.add(new QlzgSectionSchema.Node(code, code, 1, 10, true, null,
                    List.copyOf(sectionFieldKeys), List.of(), null, List.of()));
        }
        lenient().when(categoryService.getParamSchemaItems(CATEGORY, null)).thenReturn(items);
        lenient().when(categoryService.getSectionSchema(CATEGORY))
                .thenReturn(new QlzgSectionSchema("v1", null, nodes));
        lenient().when(categoryService.getVisibleCategory(CATEGORY)).thenReturn(new QlzgCategoryDO());
    }

    // ==================== 捕获与断言 ====================

    private QlzgPhraseDO capturedInsert() {
        ArgumentCaptor<QlzgPhraseDO> captor = ArgumentCaptor.forClass(QlzgPhraseDO.class);
        verify(phraseMapper).insert(captor.capture());
        return captor.getValue();
    }

    private QlzgPhraseDO capturedUpdateById() {
        ArgumentCaptor<QlzgPhraseDO> captor = ArgumentCaptor.forClass(QlzgPhraseDO.class);
        verify(phraseMapper).updateById(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private LambdaUpdateWrapper<QlzgPhraseDO> capturedWrapper() {
        ArgumentCaptor<LambdaUpdateWrapper> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(phraseMapper).update(isNull(), captor.capture());
        return captor.getValue();
    }

    /** 断错误码，并把「期望哪一条、实际哪一条」一起说出来 */
    private static ServiceException assertRejected(Executable executable, ErrorCode expected) {
        ServiceException actual = assertThrows(ServiceException.class, executable::execute);
        assertEquals(expected.getCode(), actual.getCode(),
                "错误码不对。\n  期望 " + expected.getCode() + "（" + expected.getMsg() + "）"
                        + "\n  实际 " + actual.getCode() + "（" + actual.getMessage() + "）");
        return actual;
    }

}
