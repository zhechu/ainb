package cn.enlev.ainb.module.qlzg.service.reviewrule;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.reviewrule.vo.QlzgReviewRuleSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleExprSandbox;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleFactKeys;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleSetVersion;
import cn.enlev.ainb.module.qlzg.enums.QlzgLawDomainEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_CODE_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_CODE_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_CODE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_ENUM_VALUE_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_PARAMS_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_PARAM_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_PARAM_NOT_PHRASES;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_EXPR_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_FACT_UNAVAILABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_FACT_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_LAW_DOMAIN_FORCED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_PLATFORM_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_REFERENCES_EXT_JSON;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgReviewRuleServiceImpl} 的单元测试 —— 机构自建复核规则的配置期校验
 *
 * <h3>🔴 本类钉得最紧的是<b>「配置页存得下、重启后应用起不来」这一类两侧漂移</b></h3>
 * 保存期这道校验与 {@code QlzgStartupAssertion} 是同一件事的两个时刻，
 * 而两侧必须一起动。所以这里对铁律 1 的<b>三列</b>扫描面各有一条用例，
 * 且专门有一条钉住「模板散文里提 ext_json 不算引用」——
 * 那一条是 {@code QlzgStartupAssertionTest#proseInTemplateIsNotAReference} 的保存期镜像：
 * 两侧只要有一侧把散文也算成引用，结果就是「存不下」或「起不来」，
 * 而两种都比「两侧一样窄」更坏。
 *
 * <h3>🔴 三个枚举列一律逐值比对，绝不调 {@code of(...)} —— 那是<b>写</b>侧与<b>读</b>侧的分界</h3>
 * {@code of(...)} 对「非空但认不出」静默回落（LAW / BLOCK / REPORT），
 * 那是读侧的正确纪律；抄到写侧就等于把一个错别字存进一份要留 30 年的档案，
 * 而配置页回显的是<b>回落后的那个值</b>，用户会认为「系统默认就是这样」。
 * 于是 {@link Content#unknownSeverityIsRejectedNotCoerced} 断的不只是错误码，
 * 还断了报错里<b>原样带着用户写的那个词</b>。
 *
 * <h3>⚠️ 校验链的顺序照着 {@code QlzgRuleRunner#doRun} 抄，编译排最后</h3>
 * 顺序决定用户<b>先看见哪一句</b>。{@link Content#compilationRunsLast} 用一条
 * 「既编译不过、又引用了不可用事实」的规则钉住它：先编译的话，用户改完语法再保存一次，
 * 才看见真正要他去看脚本 21 的那一句。
 *
 * <h3>🔴 不起 Spring、不连库</h3>
 * Mapper 与沙箱都是 Mock：本类验的是<b>校验链与装配</b>，不是 MyBatis 的映射，
 * 也不是 aviator 的编译（那两件事分别在 {@code QlzgReviewRuleMapperTest} 与
 * {@code QlzgRuleExprSandboxTest} 里）。
 *
 * @author 走进新时代
 */
@DisplayName("复核规则配置：三列扫描面 + 逐值比对的枚举 + 编译排最后")
class QlzgReviewRuleServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final Long RULE_ID = 4096L;
    private static final String RULE_CODE = "ORG-01";
    private static final String RULE_NAME = "本所规定：报告日期与基准日间隔不得超过上限";
    /** 一条<b>完全合法</b>的规则：两个事实都算得出来，参数也给全了 */
    private static final String OK_EXPR = "report.reportToBaseDays <= p.maxDays";
    private static final String OK_PARAMS = "{\"maxDays\": 30}";
    private static final String OK_MESSAGE = "基准日到报告日相隔 ${report.reportToBaseDays} 天，"
            + "超过本所上限 ${p.maxDays} 天";
    private static final String OK_SUGGESTION = "按本所《报告编制管理办法》调整基准日或报告日";

    @Mock
    private QlzgReviewRuleMapper qlzgReviewRuleMapper;
    @Mock
    private QlzgRuleExprSandbox qlzgRuleExprSandbox;

    @InjectMocks
    private QlzgReviewRuleServiceImpl service;

    /**
     * 注册 {@link QlzgReviewRuleDO} 的 TableInfo
     *
     * <p>{@code updateRule} 末尾用 {@code LambdaUpdateWrapper} 链式 {@code set(...)} 落库，
     * 而 lambda 形式的列名要靠 {@code TableInfoHelper} 的缓存反解。本类是纯 Mockito 测试，
     * 没有 MyBatis 的启动过程去注册它。
     *
     * <p>🔴 只有<b>「本该通过」的那几个用例</b>会撞到这条：校验失败的用例在
     * {@code validateContent} 就抛了，压根走不到 wrapper。所以缺了这段的症状很怪 ——
     * <b>拒绝类全绿、放行类全红</b>，报的还是 {@code MybatisPlusException} 而不是断言失败
     */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), QlzgReviewRuleDO.class);
    }

    @BeforeEach
    void setUp() {
        // 🔴 requiredTenantId() 没有上下文时抛的是「租户未传递」，
        //    会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 一、规则集指纹 ====================

    @Nested
    @DisplayName("规则集指纹")
    class RuleSetVersion {

        @Test
        @DisplayName("🔴 指纹按【跑得起来的那批】算，不是配置页看得见的那批")
        void fingerprintIsComputedOverTheRunnableRows() {
            List<QlzgReviewRuleDO> runnable = List.of(rule("R01", 1), rule("ORG-01", 1));
            when(qlzgReviewRuleMapper.selectRunnableInOrder(TENANT_ID)).thenReturn(runnable);

            assertEquals(QlzgRuleSetVersion.of(runnable), service.getCurrentRuleSetVersion(),
                    "换成 selectVisibleList 的话，库里那 20 条出厂就停用的平台行会被算进指纹，"
                            + "而档案里 qlzg_review.rule_set_version 记的是跑得起来的那批 —— "
                            + "两者恒不相等，配置页那个「规则集变了」的红点从此恒亮，"
                            + "而一个恒亮的红点会被当成界面装饰忽略掉");
            verify(qlzgReviewRuleMapper, never()).selectVisibleList(any());
        }

        @Test
        @DisplayName("🔴 指纹与行的顺序无关 —— 否则两次查询给出两个版本，红点随机亮")
        void fingerprintIgnoresRowOrder() {
            List<QlzgReviewRuleDO> one = List.of(rule("R01", 1), rule("R02", 1), rule("ORG-01", 1));
            List<QlzgReviewRuleDO> other = new ArrayList<>(one);
            java.util.Collections.reverse(other);
            when(qlzgReviewRuleMapper.selectRunnableInOrder(TENANT_ID)).thenReturn(one, other);

            assertEquals(service.getCurrentRuleSetVersion(), service.getCurrentRuleSetVersion(),
                    "同一批规则从两次不同的查询里出来（一次走 idx_enabled_sort、一次走全表扫）"
                            + "会得到两个指纹，而规则集其实一个字都没变");
        }

        @Test
        @DisplayName("🔴 租户从登录上下文取，没有上下文就失败——绝不回落到「只有平台行」")
        void tenantComesFromTheContextNotFromAFallback() {
            when(qlzgReviewRuleMapper.selectRunnableInOrder(TENANT_ID)).thenReturn(List.of());
            service.getCurrentRuleSetVersion();
            verify(qlzgReviewRuleMapper).selectRunnableInOrder(TENANT_ID);

            TenantContextHolder.clear();
            assertThrows(NullPointerException.class, () -> service.getCurrentRuleSetVersion(),
                    "回落到 0 的话，指纹就只按平台那 48 条算 —— 与报告创建时算出来的那个"
                            + "（含本机构自建规则）恒不相等，红点照样恒亮，而这次连报错都没有");
        }
    }

    // ==================== 二、新建 ====================

    @Nested
    @DisplayName("新建")
    class Create {

        @Test
        @DisplayName("🔴 法域一律写成 ORG_INTERNAL，留空与写明都是同一个答案")
        void lawDomainIsForcedEvenWhenLeftBlank() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setLawDomain(null);

            service.createRule(reqVO);

            assertEquals(QlzgLawDomainEnum.ORG_INTERNAL.getDomain(), inserted().getLawDomain());
        }

        @Test
        @DisplayName("🔴 标成 LAW 被拒：一条机构私规不能在 30 年档案里自称有法律授权")
        void aNonOrgInternalLawDomainIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setLawDomain("LAW");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_LAW_DOMAIN_FORCED.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("LAW"), "报错里没写用户提交的是哪个法域");
            verify(qlzgReviewRuleMapper, never()).insert(any(QlzgReviewRuleDO.class));
        }

        @Test
        @DisplayName("🔴 enabled 一律开、tenant_id 一律不显式设")
        void enabledIsAlwaysOnAndTenantIsLeftToTheInterceptor() {
            service.createRule(okReqVO());

            QlzgReviewRuleDO row = inserted();
            assertEquals(1, row.getEnabled(),
                    "本 Service 能存下来的规则，它引用的每一个事实都算得出来，所以启用它是安全的；"
                            + "库里那 20 条 enabled = 0 的平台行是发版决定关的，不走这个入口");
            assertNull(row.getTenantId(),
                    "显式设它的话，一个构造出来的请求就能替别的机构立法 —— "
                            + "而这一列应当由 TenantLineInnerInterceptor 从登录上下文补");
        }

        @Test
        @DisplayName("sort 不传按 0，规则码前后空白被 trim 掉")
        void sortDefaultsToZeroAndTheCodeIsTrimmed() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setRuleCode("  " + RULE_CODE + " ");
            reqVO.setSort(null);

            service.createRule(reqVO);

            assertEquals(0, inserted().getSort());
            assertEquals(RULE_CODE, inserted().getRuleCode(),
                    "不 trim 的话，查重用的是带空白的串、插进去的也是它，"
                            + "而 uk_rule_code 上占位的是 ORG-01 —— 于是「看着重复」的两行都存得下");
        }

        @Test
        @DisplayName("🔴 规则码的形状：小写、单字符、数字开头、超长一律拒")
        void ruleCodeShapeIsEnforced() {
            // ⚠️ @Size(max = 16) 只数字符，管不了形状。分成两处的话，
            //    「org-01（小写）」会被 @Size 放行、被这里拒掉，
            //    用户拿到两个不同来源的报错，看着像系统自相矛盾
            // 🔴 超长那一格刻意用 17 个字符而不是「ORG-01-X」：后者 8 个字符，
            //    在 ^[A-Z][A-Z0-9_-]{1,15}$ 下是【合法】的（连字符允许出现在中间），
            //    拿它当反例会让本用例在这一格上恒过 —— 而恒过的用例比没有用例更坏
            for (String bad : List.of("org-01", "A", "1ORG", "A" + "B".repeat(16))) {
                QlzgReviewRuleSaveReqVO reqVO = okReqVO();
                reqVO.setRuleCode(bad);
                assertEquals(REVIEW_RULE_CODE_INVALID.getCode(), codeOf(() -> service.createRule(reqVO)),
                        "规则码「" + bad + "」应当被拒");
            }
            verify(qlzgReviewRuleMapper, never()).insert(any(QlzgReviewRuleDO.class));
        }

        @Test
        @DisplayName("🔴 查重【含软删、跨全部租户】——编号可复用等于让档案里的 ORG-01 有一天指另一件事")
        void anOccupiedCodeIsRejectedIncludingSoftDeletedRows() {
            when(qlzgReviewRuleMapper.selectByRuleCodeIncludingDeleted(RULE_CODE))
                    .thenReturn(rule(RULE_CODE, 0));

            assertEquals(REVIEW_RULE_CODE_DUPLICATE.getCode(),
                    codeOf(() -> service.createRule(okReqVO())));
            verify(qlzgReviewRuleMapper, never()).insert(any(QlzgReviewRuleDO.class));
        }

        @Test
        @DisplayName("🔴 查重与插入之间被别人抢先 → 同一句人话，不是 uk_rule_code 的 MySQL 原文")
        void aConcurrentInsertBecomesTheSameErrorNotASystemError() {
            when(qlzgReviewRuleMapper.insert(any(QlzgReviewRuleDO.class)))
                    .thenThrow(new DuplicateKeyException("uk_rule_code"));

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.createRule(okReqVO()));

            assertEquals(REVIEW_RULE_CODE_DUPLICATE.getCode(), ex.getCode(),
                    "不接的话用户看到的是一句 Duplicate entry 被全局异常处理器翻译成「系统异常」，"
                            + "而真相是「他慢了一步」—— 一句他自己改一下就能过的话");
        }
    }

    // ==================== 三、修改 ====================

    @Nested
    @DisplayName("修改")
    class Update {

        @Test
        @DisplayName("🔴 读走 selectVisibleById 而不是 selectById：平台行带租户条件查不出来")
        void readsThroughTheVisibleQueryNotSelectById() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(ownedRule());
            when(qlzgReviewRuleMapper.update(any(), any())).thenReturn(1);

            service.updateRule(ownedReqVO());

            verify(qlzgReviewRuleMapper).selectVisibleById(TENANT_ID, RULE_ID);
            verify(qlzgReviewRuleMapper, never()).selectById(anyLong());
        }

        @Test
        @DisplayName("🔴 平台预置行只读——而它的表现本来是「静默改不动」")
        void platformRowIsRejectedForModification() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(platformRule());

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.updateRule(ownedReqVO()));

            assertEquals(REVIEW_RULE_PLATFORM_IMMUTABLE.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("修改"), "报错没说清是改不了还是删不了");
            // 🔴 写路径照常走拦截器，UPDATE 会被拼上 AND tenant_id = 当前租户，
            //    于是 tenant_id = 0 那一行匹配不到、返回 0 行。不接的话就是一个 no-op
            //    看起来像保存成功：界面转一圈回到列表、阈值原样，用户会当成「平台坏了」
            verify(qlzgReviewRuleMapper, never()).update(any(), any());
        }

        @Test
        @DisplayName("🔴 改码排在【校验内容之前】——那是一次方向就错的提交")
        void changingTheCodeIsRejectedBeforeTheContentIsExamined() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(ownedRule());
            QlzgReviewRuleSaveReqVO reqVO = ownedReqVO();
            reqVO.setRuleCode("ORG-02");
            // 🔴 顺手把内容也弄坏：如果顺序反了，用户会先拿到这一句、改完再撞一次改码的错
            reqVO.setSeverity("WARNING");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.updateRule(reqVO));

            assertEquals(REVIEW_RULE_CODE_IMMUTABLE.getCode(), ex.getCode(),
                    "先报内容错的话，用户会按报错把内容改一遍、再撞一次改码的错 —— 两次往返");
            assertTrue(ex.getMessage().contains(RULE_CODE) && ex.getMessage().contains("ORG-02"),
                    "报错没同时给出原码与提交的码，用户不知道自己在改码");
        }

        @Test
        @DisplayName("🔴 SET 清单里没有 enabled / rule_code / creator / create_time / tenant_id")
        void theSetClauseLeavesOutTheColumnsThatMustNotMove() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(ownedRule());
            when(qlzgReviewRuleMapper.update(any(), any())).thenReturn(1);

            service.updateRule(ownedReqVO());

            String sqlSet = capturedWrapper().getSqlSet();
            assertTrue(sqlSet.contains("rule_name") && sqlSet.contains("severity")
                            && sqlSet.contains("expr") && sqlSet.contains("sort"),
                    "该改的列没进 SET 清单：" + sqlSet);
            // 🔴 这五条才是本用例的主要内容。用 updateById 整行覆盖的话它们会一起被带上，
            //    而 creator / create_time 记的是「这条规则是谁在哪一版定的」
            assertFalse(sqlSet.contains("enabled"),
                    "enabled 是发版决定的（§11.9.2.7 第 1 条不给逐条开关），不该由一次编辑改掉");
            assertFalse(sqlSet.contains("rule_code"), "规则码不可改");
            assertFalse(sqlSet.contains("creator"), "整行覆盖会把 creator 一并带上");
            assertFalse(sqlSet.contains("create_time"));
            assertFalse(sqlSet.contains("tenant_id"), "归属不该由一次编辑改掉");
        }

        @Test
        @DisplayName("读到之后被别人删了 → REVIEW_RULE_NOT_EXISTS，不静默当成保存成功")
        void aRowDeletedBetweenReadAndWriteIsReported() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(ownedRule());
            when(qlzgReviewRuleMapper.update(any(), any())).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.updateRule(ownedReqVO()));

            assertEquals(REVIEW_RULE_NOT_EXISTS.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains(RULE_CODE));
        }

        @Test
        @DisplayName("请求里没有 id → 报错把这件事说出来，而不是拿 null 去查库")
        void missingIdIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = ownedReqVO();
            reqVO.setId(null);

            ServiceException ex = assertThrows(ServiceException.class, () -> service.updateRule(reqVO));

            assertEquals(REVIEW_RULE_NOT_EXISTS.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("请求里没有 id"));
            verify(qlzgReviewRuleMapper, never()).selectVisibleById(any(), any());
        }
    }

    // ==================== 四、删除 ====================

    @Nested
    @DisplayName("删除")
    class Delete {

        @Test
        @DisplayName("🔴 平台预置行不能删，且报错说的是「删除」不是「修改」")
        void platformRowIsRejectedForDeletion() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(platformRule());

            ServiceException ex = assertThrows(ServiceException.class, () -> service.deleteRule(RULE_ID));

            assertEquals(REVIEW_RULE_PLATFORM_IMMUTABLE.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("删除"));
            verify(qlzgReviewRuleMapper, never()).deleteById(anyLong());
        }

        @Test
        @DisplayName("查到但删不动（读到之后被别人删了）→ REVIEW_RULE_NOT_EXISTS")
        void aRowDeletedBetweenReadAndWriteIsReported() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(ownedRule());
            when(qlzgReviewRuleMapper.deleteById(RULE_ID)).thenReturn(0);

            assertEquals(REVIEW_RULE_NOT_EXISTS.getCode(),
                    codeOf(() -> service.deleteRule(RULE_ID)));
        }

        @Test
        @DisplayName("查不到 → 报错里填的是主键（那一行读不出来，拿不到 rule_code）")
        void missingRowReportsThePrimaryKey() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID)).thenReturn(null);

            ServiceException ex = assertThrows(ServiceException.class, () -> service.deleteRule(RULE_ID));

            assertEquals(REVIEW_RULE_NOT_EXISTS.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains(String.valueOf(RULE_ID)),
                    "读起来是「复核规则「4096」不存在」—— 不如给规则码好认，"
                            + "但比一句光秃秃的「不存在」多一个能拿去查库的线索");
        }
    }

    // ==================== 五、校验链 ====================

    @Nested
    @DisplayName("校验链")
    class Content {

        @Test
        @DisplayName("🔴 认不出的严重度被拒，【不是】被静默改成 BLOCK")
        void unknownSeverityIsRejectedNotCoerced() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setSeverity("WARNING");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_ENUM_VALUE_UNKNOWN.getCode(), ex.getCode());
            // 🔴 断到「报错里原样带着用户写的那个词」：of(...) 会把 WARNING 存成 BLOCK，
            //    配置页回显的也是 BLOCK，用户会认为「系统默认就是 BLOCK」，
            //    而真相是他自己写错了一个词 —— 全程 200 无异常
            assertTrue(ex.getMessage().contains("WARNING"), "报错没有把用户写的那个词还给他");
            assertTrue(ex.getMessage().contains("严重度"), "报错没说清是哪一栏");
            assertTrue(ex.getMessage().contains("BLOCK / WARN / INFO"), "报错没给出合法取值");
            verify(qlzgReviewRuleMapper, never()).insert(any(QlzgReviewRuleDO.class));
        }

        @Test
        @DisplayName("🔴 认不出的判定目标同样被拒；留空则按 REPORT")
        void targetKindIsStrictWhenGivenAndDefaultsWhenBlank() {
            QlzgReviewRuleSaveReqVO bad = okReqVO();
            bad.setTargetKind("section");
            assertEquals(REVIEW_RULE_ENUM_VALUE_UNKNOWN.getCode(),
                    codeOf(() -> service.createRule(bad)));

            QlzgReviewRuleSaveReqVO blank = okReqVO();
            blank.setTargetKind(null);
            service.createRule(blank);
            assertEquals("REPORT", inserted().getTargetKind());
        }

        @Test
        @DisplayName("expr 留空 → 一条启用了却没有判据的规则会让每一份报告都复核失败")
        void blankExprIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setExpr("   ");

            assertEquals(REVIEW_RULE_EXPR_REQUIRED.getCode(),
                    codeOf(() -> service.createRule(reqVO)));
        }

        @Test
        @DisplayName("🔴 铁律 1 的三列：expr 引用扩展字段被拒，且报错点名【判定表达式】")
        void extInExprIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setExpr("subject.ext.inner_risk_level == 'HIGH'");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_REFERENCES_EXT_JSON.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("判定表达式"),
                    "不报列名的话用户会去改模板，改完再保存一次才看见真正错的是 expr");
            assertTrue(ex.getMessage().contains("subject.ext.inner_risk_level"));
        }

        @Test
        @DisplayName("🔴 铁律 1 的三列：命中信息模板引用扩展字段被拒，且报错点名【命中信息模板】")
        void extInMessageTemplateIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setMessageTemplate("内部风险等级为 ${subject.ext.inner_risk_level}，与本机构口径不符");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_REFERENCES_EXT_JSON.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("命中信息模板"));
            // ⚠️ 这一处的后果【不只是】难看：QlzgRuleFactLoader 压根不装载扩展字段，
            //    而 renderTemplate 对查不到的占位符原样留着 —— 评估师会在命中提示上
            //    读到一句带 ${...} 的半成品，全程不报错
        }

        @Test
        @DisplayName("🔴 铁律 1 的三列：修改建议模板也在扫描面里")
        void extInSuggestionTemplateIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setSuggestionTemplate("请参照 ${ext.整改要求} 调整");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_REFERENCES_EXT_JSON.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("修改建议模板"),
                    "只扫 expr 与命中信息模板的话，这一列就是铁律 1 的口子 —— "
                            + "而它是三列里最不容易被想到的一列");
        }

        @Test
        @DisplayName("🔴 模板【散文】里提 ext_json 不算引用——整段扫会让合法规则存不下")
        void proseMentioningExtJsonInATemplateIsNotAReference() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setMessageTemplate(OK_MESSAGE + "。委托方信息不完整时详见 ext_json 说明，"
                    + "ext 里的字段不得用于判定，extJson 与 ext_json 这两个写法在正文里都只是说明文字");
            reqVO.setSuggestionTemplate(OK_SUGGESTION + "；必要时联系技术负责人（ext_json 由 I29 维护）");

            assertDoesNotThrow(() -> service.createRule(reqVO),
                    "全角括号不在标识符字符集里，裸扫整段模板会把散文里的说明文字也算成引用 —— "
                            + "于是一条完全合规的规则存不下，而下一个人会把这道校验整个删掉");
            verify(qlzgReviewRuleMapper).insert(any(QlzgReviewRuleDO.class));
        }

        @Test
        @DisplayName("expr_params 不是合法 JSON 对象 → 报错带上原文，不是一句「系统异常」")
        void brokenExprParamsIsRejected() {
            // 🔴 刻意不放「漏了引号的键」（{maxDays: 30}）：那种写法能不能过
            //    取决于 JsonUtils 那个静态 ObjectMapper 有没有开 ALLOW_UNQUOTED_FIELD_NAMES，
            //    而它是【可被 Spring 换掉的】（JsonUtils#init）—— 用例的结果不该跟着容器配置漂。
            //    下面四格在【任何】Jackson 配置下都必然失败
            for (String bad : List.of("{\"maxDays\"", "null", "[1,2]", "\"30\"")) {
                QlzgReviewRuleSaveReqVO reqVO = okReqVO();
                reqVO.setExprParams(bad);
                assertEquals(REVIEW_RULE_EXPR_PARAMS_INVALID.getCode(),
                        codeOf(() -> service.createRule(reqVO)),
                        "expr_params = " + bad + " 应当被拒");
            }
        }

        @Test
        @DisplayName("🔴 expr 里写了 p.maxDays 而词表里没有它 → 保存期就拦，不等运行期 FAILED")
        void aReferencedParamMissingFromExprParamsIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setExprParams("{}");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_EXPR_PARAM_MISSING.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("maxDays"), "报错没说是哪个阈值缺了");
        }

        @Test
        @DisplayName("expr 里的事实名拼错一个字母 → 词表里没有它（这种表达式【编译得过】）")
        void anUnknownFactInExprIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setExpr("report.baseDat <= p.maxDays");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_FACT_UNKNOWN.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("report.baseDat"));
        }

        @Test
        @DisplayName("🔴 引用了本版本没有数据源的事实 → 拦下，并把「为什么没有」一起交回去")
        void anUnavailableFactInExprIsRejected() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setExpr("report.locationVariantCount == 0");
            reqVO.setExprParams(null);

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_FACT_UNAVAILABLE.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("report.locationVariantCount"));
            // 🔴 note 从词表里现取，不在用例里抄一遍：抄一份的话，哪天脚本 21 把
            //    「等哪个迭代供上它」改了，这里仍旧绿着，而界面上给人看的是旧话
            QlzgRuleFactKeys.Fact fact = QlzgRuleFactKeys.of("report.locationVariantCount");
            assertNotNull(fact, "词表里查不到这个事实，那它该报 FACT_UNKNOWN 而不是 FACT_UNAVAILABLE");
            assertFalse(fact.note().isBlank(),
                    "note 是空的话，contains(\"\") 恒真，本用例就成了摆设");
            assertTrue(ex.getMessage().contains(fact.note()),
                    "报错里没带 note 的话，用户只知道「不能用」而不知道「等哪个迭代」");
        }

        @Test
        @DisplayName("🔴 模板里写错事实名是【另一个码】——它的后果是静默的坏文案，不是一次响的失败")
        void anUnknownPlaceholderInATemplateGetsItsOwnCode() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setMessageTemplate("报告编号「${report.notAFact}」不合规");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN.getCode(), ex.getCode());
            assertNotEquals(REVIEW_RULE_FACT_UNKNOWN.getCode(), ex.getCode(),
                    "两个码刻意不通用：expr 里写错，求值时 aviator 抛异常 → 整次运行 FAILED，"
                            + "是一次【响的】失败；模板里写错，renderTemplate 原样留着，"
                            + "判定早就给出结论了、一次都不报错，只有那句文案是坏的");
            assertTrue(ex.getMessage().contains("命中信息模板"));
        }

        @Test
        @DisplayName("🔴 词表为空的那两个 Java 读参数，保存期就拦——否则这个机构每一份报告都定不了稿")
        void anEmptyPhraseListIsRejectedAtSaveTime() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            reqVO.setExpr("calc.determinationReasonBanOnly == false");
            reqVO.setExprParams("{\"banPhrases\": []}");
            reqVO.setMessageTemplate("测算说明只写了禁止性表述");
            reqVO.setSuggestionTemplate("补上为什么选这个结果");

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_EXPR_PARAM_NOT_PHRASES.getCode(), ex.getCode());
            assertTrue(ex.getMessage().contains("banPhrases"), "报错没说是哪个词表");
        }

        @Test
        @DisplayName("🔴 编译排最后：一条【既】语法有错【又】引用了不可用事实的规则，先报后者")
        void compilationRunsLast() {
            QlzgReviewRuleSaveReqVO reqVO = okReqVO();
            // 这一条同时踩了两个坑：括号不配对（编译不过）+ 事实不可用
            reqVO.setExpr("report.locationVariantCount == ((0");
            reqVO.setExprParams(null);

            ServiceException ex = assertThrows(ServiceException.class, () -> service.createRule(reqVO));

            assertEquals(REVIEW_RULE_FACT_UNAVAILABLE.getCode(), ex.getCode(),
                    "先编译的话，用户改完语法再保存一次，才看见真正要他去看脚本 21 的那一句");
            verify(qlzgRuleExprSandbox, never()).compile(any(), any());
        }

        @Test
        @DisplayName("全对的那一条：编译被调到，且落库的是请求里的原文")
        void aFullyValidRuleReachesTheCompilerAndIsStoredVerbatim() {
            service.createRule(okReqVO());

            verify(qlzgRuleExprSandbox).compile(RULE_CODE, OK_EXPR);
            QlzgReviewRuleDO row = inserted();
            assertEquals(OK_EXPR, row.getExpr());
            assertEquals(OK_PARAMS, row.getExprParams());
            assertEquals(OK_MESSAGE, row.getMessageTemplate());
            assertEquals(OK_SUGGESTION, row.getSuggestionTemplate());
            assertEquals(QlzgRuleSeverityEnum.WARN, row.severity());
        }
    }

    // ==================== 六、读侧装配 ====================

    @Nested
    @DisplayName("读侧装配")
    class Resp {

        @Test
        @DisplayName("🔴 exprParams 原样交出去，不解析再序列化——否则「什么都没改」会变成一次假的变更")
        void exprParamsIsPassedThroughVerbatim() {
            // 🔴 这一串刻意带着【会被规范化掉的形状】：键序、多余空格、0.20 的尾零
            String raw = "{\"tolerance\": 0.20,   \"maxDays\":30}";
            QlzgReviewRuleDO row = ownedRule();
            row.setExprParams(raw);
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID)).thenReturn(row);

            assertEquals(raw, service.getRule(RULE_ID).getExprParams(),
                    "解析成 Map 再序列化会丢键序、会把 0.20 重排成 0.2，于是「打开表单 → "
                            + "什么都不改 → 保存」变成一次假的内容变更，而 rule_set_version "
                            + "是内容指纹，它会如实响应那次变更 —— 档案里于是多出一个谁也没做过的改动点");
        }

        @Test
        @DisplayName("🔴 severity 那一列被写坏（空或错字）→ 原样给 null，不替它猜一个档位")
        void aBrokenSeverityColumnIsReportedAsNullNotCoerced() {
            for (String broken : new String[]{null, "  ", "BLOKC"}) {
                QlzgReviewRuleDO row = ownedRule();
                row.setSeverity(broken);
                when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID)).thenReturn(row);

                QlzgReviewRuleRespVO vo = service.getRule(RULE_ID);
                assertNull(vo.getSeverity(), "severity = " + broken + " 时读侧不该回落一个档位");
                assertNull(vo.getSeverityName());
            }
            // 🔴 「BLOKC」这一格是本用例的主要内容：QlzgRuleSeverityEnum#of 对它回落 BLOCK，
            //    于是配置页会显示「拦截」—— 凭空多出一道拦人的闸，
            //    而 QlzgRuleRunner 那边同一种坏数据是判成 error 行的。两种形状要同一个答案
        }

        @Test
        @DisplayName("severityCeiling 由法域推出来，交给界面去灰掉非法档位")
        void severityCeilingComesFromTheLawDomain() {
            QlzgReviewRuleDO row = ownedRule();
            row.setLawDomain(QlzgLawDomainEnum.ORG_INTERNAL.getDomain());
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID)).thenReturn(row);
            assertEquals(QlzgRuleSeverityEnum.BLOCK.getSeverity(),
                    service.getRule(RULE_ID).getSeverityCeiling());

            row.setLawDomain(QlzgLawDomainEnum.EXPERT_GUIDE.getDomain());
            assertEquals(QlzgRuleSeverityEnum.WARN.getSeverity(),
                    service.getRule(RULE_ID).getSeverityCeiling(),
                    "界面要能在用户点保存【之前】就把 BLOCK 灰掉，而不是等他撞一次报错");
        }

        @Test
        @DisplayName("🔴 referencedFacts 剔掉 p.* —— 界面上不该出现一批词表里查不到的名字")
        void referencedFactsExcludesParamNames() {
            QlzgReviewRuleDO row = ownedRule();
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID)).thenReturn(row);

            assertEquals(List.of("report.reportToBaseDays"), service.getRule(RULE_ID).getReferencedFacts(),
                    "界面拿这些名字去「可用事实」那张表里查 available，才能回答「这 20 条为什么是灰的」；"
                            + "而 p.maxDays 不在那张表里，混进去的话用户会以为词表不全");
        }

        @Test
        @DisplayName("platform 是 tenant_id = 0 的推论，不是一个可以提交的属性")
        void thePlatformFlagIsATenantIdConclusion() {
            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(platformRule());
            assertTrue(service.getRule(RULE_ID).getPlatform());

            when(qlzgReviewRuleMapper.selectVisibleById(TENANT_ID, RULE_ID))
                    .thenReturn(ownedRule());
            assertFalse(service.getRule(RULE_ID).getPlatform());
        }

        @Test
        @DisplayName("列表页与详情页走同一个装配，且租户从上下文取")
        void theListGoesThroughTheSameAssembly() {
            QlzgReviewRuleDO platform = platformRule();
            QlzgReviewRuleDO owned = ownedRule();
            // 🔴 两行的 createTime 刻意错开：装配要是把某一行的时间抄给了整批，
            //    这里就会相等 —— 而 create_time 记的是「这条规则是谁在哪一版定的」，
            //    抄错等于给档案里的一批规则编一个共同的出身
            owned.setCreateTime(LocalDateTime.of(2026, 11, 3, 15, 30));
            when(qlzgReviewRuleMapper.selectVisibleList(TENANT_ID))
                    .thenReturn(List.of(platform, owned));

            List<QlzgReviewRuleRespVO> list = service.getVisibleRuleList();

            assertEquals(2, list.size());
            assertTrue(list.get(0).getPlatform());
            assertFalse(list.get(1).getPlatform());
            assertEquals(platform.getCreateTime(), list.get(0).getCreateTime());
            assertEquals(owned.getCreateTime(), list.get(1).getCreateTime());
            // 🔴 平台行的规则码不是本机构那一个：装配要是按位取错了行，
            //    列表上第一行会显示成 ORG-01，而它其实是 R01
            assertEquals("R01", list.get(0).getRuleCode());
            assertEquals(RULE_CODE, list.get(1).getRuleCode());
        }
    }

    // ==================== 七、严重度天花板 ====================

    @Nested
    @DisplayName("严重度天花板")
    class Ceiling {

        @Test
        @DisplayName("🔴 六个法域里只有 EXPERT_GUIDE 的天花板是 WARN")
        void onlyExpertGuideCapsBelowBlock() {
            for (QlzgLawDomainEnum domain : QlzgLawDomainEnum.values()) {
                QlzgRuleSeverityEnum expected = domain == QlzgLawDomainEnum.EXPERT_GUIDE
                        ? QlzgRuleSeverityEnum.WARN : QlzgRuleSeverityEnum.BLOCK;
                assertEquals(expected, domain.maxSeverity(), "法域 " + domain + " 的严重度天花板变了");
            }
            // 🔴 建议性文件不能产生强制性拦截（§4.7 优先级 5 永不升级）：
            //    1 年、0.2 这些是行业惯例不是法律规定，拿它拦下报告
            //    等于让一份推荐性文件否决一位评估师的执业判断
            assertTrue(QlzgRuleSeverityEnum.BLOCK.exceeds(QlzgLawDomainEnum.EXPERT_GUIDE.maxSeverity()));
            assertFalse(QlzgRuleSeverityEnum.WARN.exceeds(QlzgLawDomainEnum.EXPERT_GUIDE.maxSeverity()));
        }

        @Test
        @DisplayName("🔴 只有 ORG_INTERNAL 不需要外部条款依据——放开它会误删 R04")
        void onlyOrgInternalIsExemptFromTheExternalClauseRequirement() {
            for (QlzgLawDomainEnum domain : QlzgLawDomainEnum.values()) {
                assertEquals(domain != QlzgLawDomainEnum.ORG_INTERNAL, domain.requiresExternalClause(),
                        "法域 " + domain + " 的「需不需要外部依据」变了。I19 的 G-04 据此把"
                                + "「clause_ref 在 qlzg_standard_clause 里查不到」的规则判成孤儿删掉，"
                                + "而机构自建的规则本来就填不出一个能查到的外部条款");
            }
        }
    }

    // ==================== 夹具 ====================

    /** 一条<b>合法</b>的新建请求：改哪一栏由用例自己覆盖 */
    private static QlzgReviewRuleSaveReqVO okReqVO() {
        QlzgReviewRuleSaveReqVO reqVO = new QlzgReviewRuleSaveReqVO();
        reqVO.setRuleCode(RULE_CODE);
        reqVO.setRuleName(RULE_NAME);
        reqVO.setDescription("本所制度第 3.2 条");
        reqVO.setClauseRef("本所《报告编制管理办法》第 3.2 条");
        reqVO.setSeverity(QlzgRuleSeverityEnum.WARN.getSeverity());
        reqVO.setExpr(OK_EXPR);
        reqVO.setExprParams(OK_PARAMS);
        reqVO.setMessageTemplate(OK_MESSAGE);
        reqVO.setSuggestionTemplate(OK_SUGGESTION);
        reqVO.setSort(1000);
        return reqVO;
    }

    /** 修改用的请求：{@code id} 与 {@code ruleCode} 都对得上库里那一行 */
    private static QlzgReviewRuleSaveReqVO ownedReqVO() {
        QlzgReviewRuleSaveReqVO reqVO = okReqVO();
        reqVO.setId(RULE_ID);
        return reqVO;
    }

    /** 本机构自己的行（{@code tenant_id} = 当前租户） */
    private static QlzgReviewRuleDO ownedRule() {
        return ruleRow(RULE_CODE, TENANT_ID, 1);
    }

    /** 平台预置行（{@code tenant_id} = 0） */
    private static QlzgReviewRuleDO platformRule() {
        return ruleRow("R01", QlzgReviewRuleDO.TENANT_ID_PLATFORM, 1);
    }

    private static QlzgReviewRuleDO rule(String ruleCode, int enabled) {
        return ruleRow(ruleCode, QlzgReviewRuleDO.TENANT_ID_PLATFORM, enabled);
    }

    private static QlzgReviewRuleDO ruleRow(String ruleCode, Long tenantId, int enabled) {
        QlzgReviewRuleDO row = new QlzgReviewRuleDO();
        row.setId(RULE_ID);
        row.setTenantId(tenantId);
        row.setRuleCode(ruleCode);
        row.setRuleName(RULE_NAME);
        row.setDescription("本所制度第 3.2 条");
        row.setLawDomain(QlzgLawDomainEnum.ORG_INTERNAL.getDomain());
        row.setSeverity(QlzgRuleSeverityEnum.WARN.getSeverity());
        row.setTargetKind("REPORT");
        row.setExpr(OK_EXPR);
        row.setExprParams(OK_PARAMS);
        row.setMessageTemplate(OK_MESSAGE);
        row.setSuggestionTemplate(OK_SUGGESTION);
        row.setEnabled(enabled);
        row.setSort(10);
        row.setCreateTime(LocalDateTime.of(2026, 11, 3, 9, 0));
        return row;
    }

    private QlzgReviewRuleDO inserted() {
        ArgumentCaptor<QlzgReviewRuleDO> captor = ArgumentCaptor.forClass(QlzgReviewRuleDO.class);
        verify(qlzgReviewRuleMapper).insert(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private LambdaUpdateWrapper<QlzgReviewRuleDO> capturedWrapper() {
        ArgumentCaptor<LambdaUpdateWrapper<QlzgReviewRuleDO>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        // 🔴 第一个参数用 isNull() 而不是 eq(null)：Service 传的是 update(null, wrapper)
        //    （按列 set，没有实体），而 eq(null) 在重载方法上的类型推断不稳
        verify(qlzgReviewRuleMapper).update(isNull(), captor.capture());
        return captor.getValue();
    }

    private static Integer codeOf(ThrowingCall call) {
        return assertThrows(ServiceException.class, call::run).getCode();
    }

    private interface ThrowingCall {
        void run();
    }

}
