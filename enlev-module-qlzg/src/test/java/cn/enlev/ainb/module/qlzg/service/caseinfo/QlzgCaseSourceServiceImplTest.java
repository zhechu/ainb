package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSourceSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseSourceMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_HAS_CASE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CASE_SOURCE_PLATFORM_ROW_IMMUTABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCaseSourceServiceImpl} 的单元测试
 *
 * <h3>🔴 挑用例的判据与 {@code QlzgCaseServiceImplTest} 同一条：<b>坏了会不会被发现</b></h3>
 * 来源码重名、数据源不存在这类坏了会当场报错，用户自己会来报 bug。
 * 下面这几支坏了全是<b>静默</b>的，所以各占一个用例：
 * <ul>
 *   <li><b>改性质之后旧接口编号留在库里</b> —— 界面上那一栏已经灰掉、看不见，
 *       而 I15 的同步任务会照着它去调一个不该调的接口。
 *       见 {@link #updateClearsTheApiInterfaceIdWhenTheTypeMovesAwayFromApi()}。</li>
 *   <li><b>平台预置行的动作文案写反</b> —— 点「启用」报「不允许停用」，
 *       用户以为点击没生效、再点一次，得到同一句话。
 *       见 {@link #platformRowRejectsEveryWriteAndNamesTheActionItRefused()}。</li>
 *   <li><b>{@code /update-status} 绕过 VO 校验</b> —— 它收 {@code @RequestParam}，
 *       不过 {@code @Valid}，所以 {@code status=5} 只能靠 Service 自己拦。
 *       见 {@link #statusOnlyAcceptsZeroOrOneEvenOnTheParamPath()}。</li>
 * </ul>
 *
 * <h3>⚠️ 为什么必须是 Mockito 而不是 {@code BaseDbUnitTest}</h3>
 * 这里要证的是「<b>将要发出去的那一段 SQL</b> 里有没有 {@code api_interface_id}、值是什么」，
 * 以及「拦截器兜不住时 Service 自己拦没拦」。前者读 {@code LambdaUpdateWrapper.getSqlSet()}
 * 最直接；后者用 H2 反而会被真的租户拦截器改掉行为，测的就不是这段代码了。
 */
public class QlzgCaseSourceServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 121L;
    private static final Long SOURCE_ID = 77L;
    private static final Long INTERFACE_ID = 9001L;

    @InjectMocks
    private QlzgCaseSourceServiceImpl caseSourceService;

    /**
     * 🔴 字段名必须与被测类里的 {@code @Resource} 字段名一致，否则 {@code @InjectMocks}
     * 注不进去（{@code QlzgResourceFieldNameGuardTest} 守的就是这件事）
     */
    @Mock
    private QlzgCaseSourceMapper caseSourceMapper;

    @Mock
    private QlzgCaseMapper caseMapper;

    /**
     * 注册 {@link QlzgCaseSourceDO} 的 TableInfo
     *
     * <p>{@code LambdaUpdateWrapper.set(列, 值)} 要把 lambda 反解成列名，
     * 靠的是 {@code TableInfoHelper} 的缓存；纯 Mockito 测试没有 MyBatis 的启动过程去注册它。
     * 缺了它的症状是「新增与校验类全绿、更新类全红，报的还是 {@code MybatisPlusException}」。
     */
    @BeforeAll
    public static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), QlzgCaseSourceDO.class);
    }

    @BeforeEach
    void setUp() {
        // 🔴 没有租户上下文时 getRequiredTenantId 抛的是「租户未传递」，
        //    会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== api_interface_id 跟着性质走 ====================

    @Test
    @DisplayName("🔴 新建时性质不是第三方接口，就算传了接口编号也不写进库")
    void createClearsTheApiInterfaceIdWhenTheTypeIsNotApi() {
        QlzgCaseSourceSaveReqVO reqVO = newReqVO("PUBLIC_DISCLOSURE");
        reqVO.setApiInterfaceId(INTERFACE_ID);
        when(caseSourceMapper.countBySourceCode(any(), any())).thenReturn(0L);

        caseSourceService.createCaseSource(reqVO);

        QlzgCaseSourceDO inserted = capturedInsert();
        assertNull(inserted.getApiInterfaceId(),
                "公开披露 / 人工搜集 / 政府发布都不是程序化拉取的，挂一个接口编号，"
                        + "I15 的同步任务就会去调一个不该调的接口");
    }

    @Test
    @DisplayName("🔴🔴 改性质时旧接口编号必须被清成 SQL NULL——这一栏界面上已经看不见了")
    void updateClearsTheApiInterfaceIdWhenTheTypeMovesAwayFromApi() {
        stubWritableExisting("THIRD_PARTY_API", QlzgCaseSourceDO.STATUS_ENABLE);
        QlzgCaseSourceSaveReqVO reqVO = newReqVO("PUBLIC_DISCLOSURE");
        reqVO.setId(SOURCE_ID);
        // 🔴 前端那一栏会跟着性质灰掉，所以真实请求里它可能是 null；
        //    但脚本按 /list 的结果回写、移动端另写一份表单，传上来的就是旧值。
        //    两种都要清，所以这里刻意传旧值——只测 null 那一支是恒真的
        reqVO.setApiInterfaceId(INTERFACE_ID);

        caseSourceService.updateCaseSource(reqVO);

        assertNull(setValueOf(capturedUpdateWrapper(), "api_interface_id"),
                "SET 清单里 api_interface_id 必须写出 NULL：逐列 .set(...) 传 null 才会生成 "
                        + "`col=NULL`，而 updateById(整个 DO) 的 NOT_NULL 字段策略会把它整列跳过");
    }

    @Test
    @DisplayName("性质是第三方接口却没填接口编号 → 拒绝，并且文案说清后果")
    void createRefusesAnApiSourceWithoutAnInterfaceId() {
        QlzgCaseSourceSaveReqVO reqVO = newReqVO("THIRD_PARTY_API");
        reqVO.setApiInterfaceId(null);

        assertRejected(() -> caseSourceService.createCaseSource(reqVO), "必须填数据接口编号");
        verify(caseSourceMapper, never()).insert(any(QlzgCaseSourceDO.class));
    }

    // ==================== 来源码 ====================

    @Test
    @DisplayName("🔴 来源码转大写、去空白后入库；全角空格与连字符一律拒")
    void sourceCodeIsNormalisedBeforeItIsStored() {
        when(caseSourceMapper.countBySourceCode(any(), any())).thenReturn(0L);

        QlzgCaseSourceSaveReqVO lower = newReqVO("MANUAL");
        lower.setSourceCode("  ali_auction  ");
        caseSourceService.createCaseSource(lower);
        assertEquals("ALI_AUCTION", capturedInsert().getSourceCode(),
                "导入模板里手敲的码大小写不一，而匹配走的是 String.equals");

        QlzgCaseSourceSaveReqVO fullWidth = newReqVO("MANUAL");
        // 🔴 全角空格：Excel 吃掉行尾半角空格却留着它，两个看起来一样的码匹配不上，
        //    报错只会说「数据源不存在」
        fullWidth.setSourceCode("ALI\u3000AUCTION");
        assertRejected(() -> caseSourceService.createCaseSource(fullWidth), "不合法");

        QlzgCaseSourceSaveReqVO hyphen = newReqVO("MANUAL");
        hyphen.setSourceCode("ALI-AUCTION");
        assertRejected(() -> caseSourceService.createCaseSource(hyphen), "不合法");
    }

    @Test
    @DisplayName("🔴 改码一律拒：码是跨表用裸 varchar 引用的，改了码已发出去的模板全部失效")
    void updateRefusesToChangeTheSourceCode() {
        QlzgCaseSourceDO existing = stubWritableExisting("MANUAL", QlzgCaseSourceDO.STATUS_ENABLE);
        existing.setSourceCode("ALI_AUCTION");
        QlzgCaseSourceSaveReqVO reqVO = newReqVO("MANUAL");
        reqVO.setId(SOURCE_ID);
        reqVO.setSourceCode("ALI_AUCTION_V2");

        assertRejected(() -> caseSourceService.updateCaseSource(reqVO), "建了就不能改");
        verify(caseSourceMapper, never()).update(any(), any());
    }

    // ==================== 平台预置行 ====================

    @Test
    @DisplayName("🔴 平台预置行的三个写动作都拒，且文案里带的是【刚才那个动作】")
    void platformRowRejectsEveryWriteAndNamesTheActionItRefused() {
        QlzgCaseSourceDO platform = new QlzgCaseSourceDO();
        platform.setId(SOURCE_ID);
        platform.setSourceCode("GOV_COURT");
        platform.setSourceName("人民法院诉讼资产网");
        platform.setTenantId(QlzgCaseSourceDO.TENANT_ID_PLATFORM);
        platform.setStatus(QlzgCaseSourceDO.STATUS_ENABLE);
        when(caseSourceMapper.selectVisibleById(eq(TENANT_ID), eq(SOURCE_ID))).thenReturn(platform);

        QlzgCaseSourceSaveReqVO reqVO = newReqVO("GOVERNMENT");
        reqVO.setId(SOURCE_ID);
        assertServiceException(() -> caseSourceService.updateCaseSource(reqVO),
                CASE_SOURCE_PLATFORM_ROW_IMMUTABLE, "人民法院诉讼资产网", "修改");

        // 🔴 这一条是原 bug 的形状：动作文案写死「停用」时，点「启用」报的是
        //    「不允许停用」—— 一句与用户刚才那个动作相反的文案
        assertServiceException(() -> caseSourceService.updateCaseSourceStatus(
                        SOURCE_ID, QlzgCaseSourceDO.STATUS_DISABLE),
                CASE_SOURCE_PLATFORM_ROW_IMMUTABLE, "人民法院诉讼资产网", "停用");
        assertServiceException(() -> caseSourceService.updateCaseSourceStatus(
                        SOURCE_ID, QlzgCaseSourceDO.STATUS_ENABLE),
                CASE_SOURCE_PLATFORM_ROW_IMMUTABLE, "人民法院诉讼资产网", "启用");

        assertServiceException(() -> caseSourceService.deleteCaseSource(SOURCE_ID),
                CASE_SOURCE_PLATFORM_ROW_IMMUTABLE, "人民法院诉讼资产网", "删除");

        // ⚠️ 拦截器兜不住这件事：它对平台预置行的效果是「查不到」，
        //    于是 update/delete 影响 0 行且【不抛异常】—— 用户看到「操作成功」，刷新后一切照旧
        verify(caseSourceMapper, never()).update(any(), any());
        verify(caseSourceMapper, never()).deleteById(any(Long.class));
    }

    // ==================== 删除 ====================

    @Test
    @DisplayName("🔴 名下还挂着案例就拒绝删除，且那个计数是【跨租户】的")
    void deleteRefusesWhileCasesStillReferenceTheSource() {
        stubWritableExisting("MANUAL", QlzgCaseSourceDO.STATUS_ENABLE);
        when(caseMapper.countBySourceId(SOURCE_ID)).thenReturn(300L);

        assertServiceException(() -> caseSourceService.deleteCaseSource(SOURCE_ID),
                CASE_SOURCE_HAS_CASE, "阿里拍卖", 300L);
        verify(caseSourceMapper, never()).deleteById(any(Long.class));
    }

    @Test
    @DisplayName("停用不删行：引用了它的历史案例仍然要能显示出处")
    void disablingKeepsTheRow() {
        stubWritableExisting("MANUAL", QlzgCaseSourceDO.STATUS_ENABLE);

        caseSourceService.updateCaseSourceStatus(SOURCE_ID, QlzgCaseSourceDO.STATUS_DISABLE);

        assertEquals(QlzgCaseSourceDO.STATUS_DISABLE,
                setValueOf(capturedUpdateWrapper(), "status"));
        verify(caseSourceMapper, never()).deleteById(any(Long.class));
    }

    @Test
    @DisplayName("目标状态与当前一致时一个字都不写——省一次 UPDATE，也省一条操作日志")
    void statusUpdateIsANoOpWhenNothingChanges() {
        stubWritableExisting("MANUAL", QlzgCaseSourceDO.STATUS_ENABLE);

        caseSourceService.updateCaseSourceStatus(SOURCE_ID, QlzgCaseSourceDO.STATUS_ENABLE);

        verify(caseSourceMapper, never()).update(any(), any());
    }

    // ==================== status 的取值 ====================

    @Test
    @DisplayName("🔴 /update-status 走的是 @RequestParam、不过 @Valid，所以 5 只能靠 Service 拦")
    void statusOnlyAcceptsZeroOrOneEvenOnTheParamPath() {
        // ⚠️ 刻意不桩 selectVisibleById：resolveStatus 跑在 validateWritable **之前**，
        //    非法状态压根走不到取行那一步。桩了 STRICT_STUBS 会直接报
        //    UnnecessaryStubbingException —— 而那条报错本身就是这个顺序的证据
        assertRejected(() -> caseSourceService.updateCaseSourceStatus(SOURCE_ID, 5),
                "状态只能是 0");
        verify(caseSourceMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("🔴 留空按【停用】处理（不是按启用）——这一支与新建那一支刻意相反")
    void nullStatusOnTheParamPathMeansDisable() {
        stubWritableExisting("MANUAL", QlzgCaseSourceDO.STATUS_ENABLE);

        caseSourceService.updateCaseSourceStatus(SOURCE_ID, null);

        assertEquals(QlzgCaseSourceDO.STATUS_DISABLE,
                setValueOf(capturedUpdateWrapper(), "status"),
                "改状态时留空 = 停用，而新建时留空 = 启用。两者相反是有意的："
                        + "新建的默认值决定「登记一个源之后它能不能马上用」，"
                        + "改状态的默认值决定「一个说不清意图的请求会不会把一个在用的源关掉」");
    }

    @Test
    @DisplayName("改一个看不见的数据源 → CASE_SOURCE_NOT_EXISTS，而不是平台行那句")
    void invisibleSourceReportsNotExists() {
        when(caseSourceMapper.selectVisibleById(eq(TENANT_ID), eq(SOURCE_ID))).thenReturn(null);

        assertServiceException(() -> caseSourceService.deleteCaseSource(SOURCE_ID),
                CASE_SOURCE_NOT_EXISTS, SOURCE_ID);
    }

    // ==================== 夹具 ====================

    private static QlzgCaseSourceSaveReqVO newReqVO(String sourceType) {
        QlzgCaseSourceSaveReqVO reqVO = new QlzgCaseSourceSaveReqVO();
        reqVO.setSourceCode("ALI_AUCTION");
        reqVO.setSourceName("阿里拍卖");
        reqVO.setSourceType(sourceType);
        return reqVO;
    }

    /** 桩一个「本机构可写」的既有行（tenant_id 是当前租户，不是 0） */
    private QlzgCaseSourceDO stubWritableExisting(String sourceType, Integer status) {
        QlzgCaseSourceDO existing = new QlzgCaseSourceDO();
        existing.setId(SOURCE_ID);
        existing.setSourceCode("ALI_AUCTION");
        existing.setSourceName("阿里拍卖");
        existing.setSourceType(sourceType);
        existing.setTenantId(TENANT_ID);
        existing.setStatus(status);
        when(caseSourceMapper.selectVisibleById(eq(TENANT_ID), eq(SOURCE_ID))).thenReturn(existing);
        return existing;
    }

    private QlzgCaseSourceDO capturedInsert() {
        ArgumentCaptor<QlzgCaseSourceDO> captor = ArgumentCaptor.forClass(QlzgCaseSourceDO.class);
        verify(caseSourceMapper).insert(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private LambdaUpdateWrapper<QlzgCaseSourceDO> capturedUpdateWrapper() {
        ArgumentCaptor<Wrapper<QlzgCaseSourceDO>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(caseSourceMapper).update(isNull(), captor.capture());
        return (LambdaUpdateWrapper<QlzgCaseSourceDO>) captor.getValue();
    }

    private static final Pattern PARAM_KEY = Pattern.compile("MPGENVAL\\d+");

    /**
     * 取出 {@code SET} 清单里某一列<b>将要写进去的值</b>
     *
     * <p>🔴 只断言 {@code getSqlSet().contains("api_interface_id")} 是<b>恒真</b>的 ——
     * 那一列在改性质之前也一直在清单里，差别只在它写的是旧值还是 NULL。
     * 所以这里要把占位符（{@code #{ew.paramNameValuePairs.MPGENVAL3}}）反查回真值。
     *
     * @throws AssertionError 清单里没有这一列时抛出，而不是返回 null ——
     *                        「漏了这一列」与「这一列写 NULL」是两件不同的事
     */
    private static Object setValueOf(LambdaUpdateWrapper<QlzgCaseSourceDO> wrapper, String column) {
        String prefix = column + "=";
        for (String fragment : wrapper.getSqlSet().split(",")) {
            String trimmed = fragment.trim();
            if (!trimmed.startsWith(prefix)) {
                continue;
            }
            Matcher matcher = PARAM_KEY.matcher(trimmed);
            if (!matcher.find()) {
                return trimmed.substring(prefix.length());
            }
            return wrapper.getParamNameValuePairs().get(matcher.group());
        }
        throw new AssertionError("SET 清单里没有 " + column + " 这一列，实际是：" + wrapper.getSqlSet());
    }

    /**
     * 断言「被 {@code invalidParamException} 拒了」，并且<b>文案里含指定片段</b>
     *
     * <p>🔴 必须带上文案断言：这一支抛的全是 400，
     * 否则「抛了个 400」这件事本身就能让断言通过，而那是恒真的。
     */
    private static void assertRejected(Runnable action, String messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains(messageContains),
                "文案里应含「" + messageContains + "」，实际是：" + ex.getMessage());
    }

}
