package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamConfirmPreviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.param.vo.QlzgParamSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.param.QlzgParamSnapshotMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_EFFECTIVE_RANGE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_EFFECTIVE_UNTIL_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_KEY_NOT_DECLARED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_PLATFORM_ROW_IMMUTABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_REFERENCED_BY_SNAPSHOT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_REGION_CODE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_REGION_CODE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_VALUE_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PARAM_VALUE_REQUIRED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgParamServiceImpl} 的单测
 *
 * <h3>🔴 这里<b>刻意不测</b>四维回退的排序</h3>
 * 排序在 {@link QlzgParamLookup}，它有 31 条自己的用例；本类只测
 * 「Service 有没有把候选集<b>原样交给</b>那个纯类」（{@link #theRankingIsDelegatedNotReimplemented()}）。
 * 混在一起测的话，两边任何一处出错都是同一条红，而下一个人要去猜是哪一层。
 *
 * <h3>🔴 这里也<b>刻意不测</b>租户可见性</h3>
 * 那是生成的 SQL 片段，Mock 出来的 Mapper 压根不生成 SQL，
 * 由 {@code QlzgParamMapperTest}（{@code BaseDbUnitTest}）的 18 条用例管。
 * 本类只钉「Service 把<b>当前租户</b>传下去了」。
 *
 * <h3>🔴 写路径那一批用例的主要内容是 {@code verifyNoInteractions(paramMapper)}</h3>
 * 六条守卫拦的都是「<b>死行</b>」—— 存得进去、列表里看得见、任何测算都用不到、且不报错。
 * 所以断言的重点不是「抛了那个错误码」，而是「<b>没有 insert</b>」：
 * 只断言异常的话，一个「先 insert 再校验」的实现照样绿，
 * 而它会在事务不回滚的调用路径上留下死行。
 *
 * @author 走进新时代
 */
public class QlzgParamServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_A = 121L;
    private static final String KEY = "capitalization_rate";
    private static final String CATEGORY = "RESIDENTIAL_MORTGAGE";
    private static final String CATEGORY_NAME = "住宅抵押估价";
    private static final String INDUSTRY = "I71";
    private static final String DISTRICT = "330106";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 1);
    private static final Long SUBJECT_ID = 900L;
    private static final Long PROJECT_ID = 800L;

    @InjectMocks
    private QlzgParamServiceImpl paramService;

    @Mock
    private QlzgParamMapper paramMapper;

    @Mock
    private QlzgParamSnapshotMapper snapshotMapper;

    @Mock
    private QlzgCategoryService categoryService;

    @Mock
    private QlzgSubjectService subjectService;

    @Mock
    private QlzgProjectService projectService;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== 入参守卫 ====================

    @Test
    @DisplayName("🔴 空参数键在任何查询之前就被拒——不是「查不到」")
    void blankParamKeyIsRejectedBeforeAnyQuery() {
        assertBadRequest(() -> paramService.lookupParam(null, CATEGORY, DISTRICT, INDUSTRY, BASE_DATE),
                "参数键不能为空");
        assertBadRequest(() -> paramService.lookupParam("   ", CATEGORY, DISTRICT, INDUSTRY, BASE_DATE),
                "参数键不能为空");
        // 🔴 这两条 verify 才是本用例的主要内容：
        //    空键走到 Mapper 会得到空集，而空集在界面上就是「参数库没录这个参数」——
        //    评估师于是去录一个，而真正的原因是调用方传了个空串
        verifyNoInteractions(paramMapper, categoryService);
    }

    @Test
    @DisplayName("🔴 空品类码被拒：没有品类就没有 param_schema 可以校验参数键")
    void blankCategoryCodeIsRejectedBeforeAnyQuery() {
        assertBadRequest(() -> paramService.lookupParam(KEY, null, DISTRICT, INDUSTRY, BASE_DATE),
                "查参必须给品类码：没有品类就没有 param_schema 可以校验参数键");
        assertBadRequest(() -> paramService.lookupParam(KEY, "", DISTRICT, INDUSTRY, BASE_DATE),
                "查参必须给品类码：没有品类就没有 param_schema 可以校验参数键");
        // 🔴 品类必填的理由【不是】「查参一定要品类」（QlzgParamMapper 支持品类为空、
        //    只查通用那一半），而是没有品类就无从判断这个 key 是不是打错了
        verifyNoInteractions(paramMapper, categoryService);
    }

    @Test
    @DisplayName("🔴 未声明的参数键有自己的错误码，与「参数库没录」分开")
    void undeclaredParamKeyGetsItsOwnErrorCode() {
        // 🔴 只桩 scope=PARAM 那一类。param_schema 是【一本共用字典】，
        //    里面同时住着标的属性 / 测算参数 / 报告字段三类，
        //    而 getParamSchemaItems(category, PARAM) 已经替调用方过滤过了 ——
        //    所以「building_area 存在于字典里但属于标的属性」这个场景，
        //    在 Service 这一层看到的就是一份【不含它】的清单
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                .thenReturn(List.of(schemaItem(KEY)));

        assertServiceException(() -> paramService.lookupParam("capitalization_rat", CATEGORY,
                DISTRICT, INDUSTRY, BASE_DATE), PARAM_KEY_NOT_DECLARED, "capitalization_rat", CATEGORY);
        // 🔴 打错一个字母得到的是空集而不是报错，于是「参数名打错了」与「参数库没录」
        //    在界面上是同一句话，而两者的处置【完全相反】：
        //    前者去改代码/改调用方，后者去录参数。合成一个错误码，
        //    评估师会去录一个已经存在的参数，而那条打错的行永远躺在库里没人删
        assertServiceException(() -> paramService.lookupParam("building_area", CATEGORY,
                DISTRICT, INDUSTRY, BASE_DATE), PARAM_KEY_NOT_DECLARED, "building_area", CATEGORY);

        verifyNoInteractions(paramMapper);
    }

    // ==================== 「查不到」是正常返回值 ====================

    @Test
    @DisplayName("🔴 四级回退后未命中【不抛异常】，返回一个 isHit=false 的空结果，且绝不给默认值")
    void aMissReturnsAnEmptyResultInsteadOfThrowing() {
        TenantContextHolder.setTenantId(TENANT_A);
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                .thenReturn(List.of(schemaItem(KEY)));
        when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                QlzgParamLookup.regionLadder(DISTRICT), INDUSTRY, BASE_DATE))
                .thenReturn(List.of());

        QlzgParamLookup.Result result =
                paramService.lookupParam(KEY, CATEGORY, DISTRICT, INDUSTRY, BASE_DATE);

        assertFalse(result.isHit(), "「无参数」是正常返回值，不是异常");
        // 🔴🔴 这一条是本用例的主要内容：param 必须是 null。
        //    「查不到就取 0 / 取 1.0 / 取上一个项目的值」这三种改法都能让测算跑通、
        //    让界面不报红，而补出来的那个数会一路算进结果，
        //    且 output_snapshot 里【看不出它是补的】——
        //    三年后翻档案，那个数的依据栏写着一条【不存在的】参数
        assertNull(result.param(), "未命中时绝不能造一行出来");
        // 🔴 回退路径必须可读：它要进 qlzg_provenance.locator（§11.3.1），
        //    而「查不到」这件事本身就是报告要披露的内容之一
        assertNotNull(result.fallbackPath());
        assertTrue(result.fallbackPath().contains("330106"), "路径里要写出试过哪几级辖区");
        assertTrue(result.fallbackPath().contains("000000"), "一直试到全国那一级");
        assertEquals(0, result.matchedCount());
    }

    // ==================== 传下去的东西 ====================

    @Test
    @DisplayName("🔴 传给 Mapper 的是【生产那份】四级阶梯与【当前租户】，六个参数一个不差")
    void theQueryUsesTheProductionLadderAndTheCurrentTenant() {
        TenantContextHolder.setTenantId(TENANT_A);
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                .thenReturn(List.of(schemaItem(KEY)));
        when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                List.of("330106", "330100", "330000", "000000"), INDUSTRY, BASE_DATE))
                .thenReturn(List.of());

        paramService.lookupParam(KEY, CATEGORY, DISTRICT, INDUSTRY, BASE_DATE);

        // 🔴 用【精确参数】verify，不用 any()：
        //    ① 阶梯少一级 → 省级的参数永远查不到，表现是每个项目都报
        //       PARAM_NOT_FOUND_ANY_LEVEL，而参数库里明明有；
        //    ② 租户传错（例如传了 null 或写死 0）→ 要么查到别家机构的内部参数，
        //       要么平台级参数一条也查不到，两者都静默
        verify(paramMapper).selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                List.of("330106", "330100", "330000", "000000"), INDUSTRY, BASE_DATE);
    }

    @Test
    @DisplayName("🔴 标的没填辖区码时退到【只查全国】，不是拿空阶梯去查（那会一条也查不到）")
    void aBlankRegionCodeDegradesToTheNationalLevelOnly() {
        TenantContextHolder.setTenantId(TENANT_A);
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                .thenReturn(List.of(schemaItem(KEY)));
        when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                List.of("000000"), INDUSTRY, BASE_DATE))
                .thenReturn(List.of(param(1L, "全国级资本化率", "000000")));

        QlzgParamLookup.Result result =
                paramService.lookupParam(KEY, CATEGORY, null, INDUSTRY, BASE_DATE);

        // 🔴 空阶梯会被 QlzgParamMapper 的守卫直接判成「返回空列表」，
        //    于是一个「标的没填辖区」的项目得到的是「参数库没录这个参数」，
        //    两句之间看不出任何因果关系
        assertTrue(result.isHit(), "全国级参数仍然要能查到");
        assertEquals(List.of("000000"), result.regionLadder());
        assertTrue(result.fallbackPath().contains("000000"), result.fallbackPath());
        assertFalse(result.fallbackPath().contains("330"), "阶梯里不该出现任何省市区县");
    }

    // ==================== 排序交给纯类 ====================

    @Test
    @DisplayName("🔴 排序交给 QlzgParamLookup，不是 candidates.get(0)")
    void theRankingIsDelegatedNotReimplemented() {
        TenantContextHolder.setTenantId(TENANT_A);
        when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                .thenReturn(List.of(schemaItem(KEY)));
        QlzgParamDO national = param(1L, "全国级 2025 版", "000000");
        national.setVersionNo("2025版");
        QlzgParamDO district = param(2L, "区县级 2024 版", DISTRICT);
        district.setVersionNo("2024版");
        // 🔴 刻意把【该输的那一行】放在列表第一位：写成 get(0) 的实现会取到全国级，
        //    于是本用例红。反过来放的话，get(0) 与正确的排序给出同一个答案，
        //    这条测试就恒绿了 —— 而「取第一行」恰好是最容易被下一个人写出来的实现
        when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                QlzgParamLookup.regionLadder(DISTRICT), INDUSTRY, BASE_DATE))
                .thenReturn(List.of(national, district));

        QlzgParamLookup.Result result =
                paramService.lookupParam(KEY, CATEGORY, DISTRICT, INDUSTRY, BASE_DATE);

        assertSame(district, result.param(),
                "辖区更具体的那一行胜出，即便它的版本号更旧、且在候选集里排在后面");
        assertEquals(1, result.matchedCount());
    }

    // ==================== 写路径：六条死行守卫 ====================

    @Nested
    @DisplayName("写路径")
    class WritePath {

        @Test
        @DisplayName("🔴 effective_until 必填——DDL 的 DEFAULT '9999-12-31' 救不了显式传 null")
        void effectiveUntilIsRequired() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setEffectiveUntil(null);

            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_EFFECTIVE_UNTIL_REQUIRED, "杭州市住宅资本化率（capitalization_rate）");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 生效日晚于失效日 = 这一行在任何基准日上都命中不了")
        void anInvertedEffectivePeriodIsRejected() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setEffectiveFrom(LocalDate.of(2026, 1, 1));
            reqVO.setEffectiveUntil(LocalDate.of(2025, 1, 1));

            assertServiceException(() -> paramService.createParam(reqVO), PARAM_EFFECTIVE_RANGE_INVALID,
                    "杭州市住宅资本化率（capitalization_rate）",
                    LocalDate.of(2026, 1, 1), LocalDate.of(2025, 1, 1));
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 辖区码留空是死行：IN 对 NULL 恒为假，存得进去、看得见、用不到")
        void aBlankRegionCodeIsRejected() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setRegionCode(null);
            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_REGION_CODE_REQUIRED, "杭州市住宅资本化率（capitalization_rate）");

            reqVO.setRegionCode("   ");
            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_REGION_CODE_REQUIRED, "杭州市住宅资本化率（capitalization_rate）");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 5 位的辖区码同样是死行：回退阶梯只会生成 000000 一级")
        void aMalformedRegionCodeIsRejected() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setRegionCode("33010");

            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_REGION_CODE_INVALID, "杭州市住宅资本化率（capitalization_rate）", "33010");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 三个值列全空的行【会被回退命中】，而命中之后没有东西可冻")
        void allThreeValueColumnsEmptyIsRejected() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setValueNum(null);
            reqVO.setValueStr(null);
            reqVO.setValueJson(new HashMap<>());

            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_VALUE_REQUIRED, "杭州市住宅资本化率（capitalization_rate）");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 未知来源类型被拒，且报错里把五个【可配】取值列出来")
        void anUnknownSourceTypeIsRejected() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setSourceType("GOVERMENT");

            // 🔴 文案是「五个可配取值」而不是「五个取值」：枚举里有第六个
            //    FACTOR_DERIVED，而它刻意不在这里列出来 —— 它是算出来的数，
            //    不是「依据来自哪一层权威」。列进去等于邀请人往参数库里配它（见下一条）
            assertBadRequest(() -> paramService.createParam(reqVO),
                    "来源类型「GOVERMENT」不是五个可配取值之一"
                            + "（STANDARD / GOVERNMENT / EXPERT_GUIDE / ORG_INTERNAL / MARKET）");
            // 🔴 拼错的来源类型【不会】落成一个未知字符串：那样 R36 读它时
            //    既不等于 EXPERT_GUIDE 也不为空，于是「有来源类型 = 有依据」照样判过，
            //    而溯源面板上那一格是空白
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 FACTOR_DERIVED 是派生值，参数库里配它会被拒 —— 否则测算时报的是「缺系数」")
        void aFactorDerivedSourceTypeCannotBeConfiguredInTheParamLibrary() {
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setSourceType(QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType());

            assertBadRequest(() -> paramService.createParam(reqVO),
                    "来源类型「FACTOR_DERIVED」是由因素明细聚合派生的，"
                            + "只能在测算冻结时由系统写出，参数库里不可配置");
            // 🔴 这道守卫拦的是【误诊链】，不是数据完整性：配进去的行完全合法、
            //    插入成功、界面上也看得见，而 freezeOne 的
            //    setSourceType(param.getSourceType()) 会把它照抄进快照 →
            //    MarketComparisonMethod 于是认定「这个键有逐案系数」，
            //    而 qlzg_case_adjustment 一行也没有 → 每次测算都抛
            //    CALCULATION_CASE_COEFFICIENT_MISSING，报错指向「缺系数」、真因是「配了个派生值」。
            //    前端下拉框不列它只是提示，脚本 / 移动端 / 直接调接口都能提交上来
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 键未在 param_schema 里声明过 → PARAM_KEY_NOT_DECLARED，不是「查不到」")
        void anUndeclaredKeyIsRejectedOnWrite() {
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setParamKey("capitalization_rat");

            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_KEY_NOT_DECLARED, "capitalization_rat", CATEGORY);
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 DECIMAL 键的值填在文本列 → 拒。这一行能被命中，而引擎读 value_num 读到 null")
        void aNumericValueInTheWrongColumnIsRejected() {
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setValueNum(null);
            reqVO.setValueStr("0.06");

            assertBadRequest(() -> paramService.createParam(reqVO),
                    "参数「杭州市住宅资本化率（capitalization_rate）」的类型是 小数，"
                            + "值必须填在【数值】栏（value_num），而不是文本值或复合值");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 INT 键带小数位 → 拒")
        void anIntegerKeyRejectsAFraction() {
            QlzgParamSchemaItem item = schemaItem("remaining_years");
            item.setType("INT");
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(item));
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setParamKey("remaining_years");
            reqVO.setParamName("剩余年限");
            reqVO.setValueNum(new BigDecimal("20.5"));

            assertBadRequest(() -> paramService.createParam(reqVO),
                    "参数「剩余年限（remaining_years）」的类型是整数，20.5 带小数位");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 超范围报错里把区间【也】换算成百分数——库里存 0.075、界面提示 %")
        void anOutOfRangeValueReportsTheBoundsAsPercentages() {
            QlzgParamSchemaItem item = schemaItem(KEY);
            item.setUnit("%");
            item.setRange(range("0.01", "0.30"));
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(item));
            QlzgParamSaveReqVO reqVO = saveReqVO();
            // 🔴 6.5 正是「照着界面上的 % 提示填」的结果：库里该存 0.065。
            //    只说「超出 [0.01, 0.30]」是对的但没用，用户的第一反应是「这系统校验太严」
            reqVO.setValueNum(new BigDecimal("6.5"));

            assertServiceException(() -> paramService.createParam(reqVO), PARAM_VALUE_OUT_OF_RANGE,
                    "杭州市住宅资本化率（capitalization_rate）", "6.5", "1%", "30%");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 区间比较用 compareTo：0.30 与 0.3 是同一个数，不该在边界上翻脸")
        void theRangeCheckIgnoresScale() {
            QlzgParamSchemaItem item = schemaItem(KEY);
            item.setRange(range("0.01", "0.30"));
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(item));
            stubInsertAssignsId(77L);
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setValueNum(new BigDecimal("0.3"));

            assertEquals(77L, paramService.createParam(reqVO));
        }

        @Test
        @DisplayName("🔴 EXPERT_GUIDE 一律强制 can_be_block_rule=0，即便请求里写了 true")
        void expertGuideCanNeverBeABlockRule() {
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            stubInsertAssignsId(78L);
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setSourceType("EXPERT_GUIDE");
            reqVO.setCanBeBlockRule(true);

            paramService.createParam(reqVO);

            QlzgParamDO inserted = captureInserted();
            assertEquals(QlzgParamDO.CAN_BE_BLOCK_RULE_NO, inserted.getCanBeBlockRule(),
                    "§4.7 优先级 5：专家指引永不升级为 BLOCK");
            // 🔴 是【改掉】而不是【拒绝】：拒绝的话前端只要漏了一个联动禁用，
            //    评估师就收到一句他无法理解的报错；强制的话结果永远是对的，
            //    而那条 WARN 说的是一件真事——前后端对这条纪律的理解已经不一致了
        }

        @Test
        @DisplayName("🔴 非 EXPERT_GUIDE 时 can_be_block_rule 尊重请求")
        void otherSourceTypesHonourTheRequest() {
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            stubInsertAssignsId(79L);
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setSourceType("GOVERNMENT");
            reqVO.setCanBeBlockRule(true);

            paramService.createParam(reqVO);

            assertEquals(QlzgParamDO.CAN_BE_BLOCK_RULE_YES, captureInserted().getCanBeBlockRule());
        }

        @Test
        @DisplayName("🔴🔴 Service 从不设 tenant_id——这就是「没有一条正常写路径能写出平台级参数」")
        void theServiceNeverSetsTenantId() {
            TenantContextHolder.setTenantId(TENANT_A);
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            stubInsertAssignsId(80L);
            QlzgParamSaveReqVO reqVO = saveReqVO();
            // 🔴 VO 上压根没有 tenantId 这个字段，所以「前端传上来一个 tenantId=null
            //    想建平台级参数」这条路是不存在的。本用例钉的是【Service 自己也不设】：
            //    设了的话，租户拦截器就不填，那一行的 tenant_id 是 NULL，
            //    于是它被【每一家】机构的测算读到，而 R36 会把它判成「有依据」——
            //    一份政府文件的权威性由私人录入产生
            paramService.createParam(reqVO);

            assertNull(captureInserted().getTenantId(),
                    "tenant_id 由拦截器填成当前租户，Service 一行都不许碰");
            assertEquals(QlzgParamDO.STATUS_ENABLED, captureInserted().getStatus(),
                    "新建时状态兜成启用（更新时留空的含义是「不改这一列」，两者不同）");
        }

        @Test
        @DisplayName("🔴 通用参数（品类留空）要扫全部可见品类找声明，而不是直接放行")
        void aGenericParamIsCheckedAgainstEveryVisibleCategory() {
            QlzgCategoryDO category = new QlzgCategoryDO();
            category.setCategoryCode(CATEGORY);
            when(categoryService.getVisibleCategoryList(false)).thenReturn(List.of(category));
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            stubInsertAssignsId(81L);
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setCategoryCode(null);

            assertEquals(81L, paramService.createParam(reqVO));

            // 🔴 反方向也要钉：一个任何品类都没声明过的键，即便是通用参数也拒
            reqVO.setParamKey("nobody_declared_me");
            assertServiceException(() -> paramService.createParam(reqVO),
                    PARAM_KEY_NOT_DECLARED, "nobody_declared_me", "任何可见品类");
        }
    }

    // ==================== 平台级行的读写不对称 ====================

    @Nested
    @DisplayName("平台级参数")
    class PlatformRows {

        @Test
        @DisplayName("🔴 读得到（selectVisibleById 关拦截 + 显式 OR tenant_id IS NULL）")
        void platformRowsAreReadable() {
            TenantContextHolder.setTenantId(TENANT_A);
            QlzgParamDO platform = param(5L, "全国级基准地价", "000000");
            platform.setTenantId(null);
            when(paramMapper.selectVisibleById(TENANT_A, 5L)).thenReturn(platform);

            assertSame(platform, paramService.getParam(5L));
        }

        @Test
        @DisplayName("🔴 改不了：读得到而改不了是刻意的不对称")
        void platformRowsAreNotUpdatable() {
            TenantContextHolder.setTenantId(TENANT_A);
            when(paramMapper.selectVisibleById(TENANT_A, 5L)).thenReturn(platformRow());
            QlzgParamSaveReqVO reqVO = saveReqVO();
            reqVO.setId(5L);

            assertServiceException(() -> paramService.updateParam(reqVO), PARAM_PLATFORM_ROW_IMMUTABLE,
                    "全国级基准地价（capitalization_rate）");
            // 🔴 没有这条 verify 的话，「拦住了但顺手 update 了一下」也是绿的。
            //    而对平台级行调 updateById 的后果是【静默影响 0 行】：
            //    拦截器会补 tenant_id = 121，那一行的 tenant_id 是 NULL
            verify(paramMapper, never()).updateById(any(QlzgParamDO.class));
            verifyNoInteractions(categoryService);
        }

        @Test
        @DisplayName("🔴 删不了，且在查引用之前就拦住（平台级行的引用数是全平台 200 家的）")
        void platformRowsAreNotDeletable() {
            TenantContextHolder.setTenantId(TENANT_A);
            when(paramMapper.selectVisibleById(TENANT_A, 5L)).thenReturn(platformRow());

            assertServiceException(() -> paramService.deleteParam(5L), PARAM_PLATFORM_ROW_IMMUTABLE,
                    "全国级基准地价（capitalization_rate）");
            verify(paramMapper, never()).deleteById(any(Long.class));
            verifyNoInteractions(snapshotMapper);
        }

        @Test
        @DisplayName("🔴 不存在的行有自己的错误码，与「平台级不能改」分开")
        void aMissingRowIsNotReportedAsImmutable() {
            TenantContextHolder.setTenantId(TENANT_A);
            when(paramMapper.selectVisibleById(TENANT_A, 404L)).thenReturn(null);

            assertServiceException(() -> paramService.deleteParam(404L), PARAM_NOT_EXISTS);
            verify(paramMapper, never()).deleteById(any(Long.class));
        }
    }

    // ==================== 删除与快照的引用关系 ====================

    @Test
    @DisplayName("🔴 被口径快照引用过的参数不能删——报错里给出引用条数")
    void aParamReferencedBySnapshotsIsNotDeletable() {
        TenantContextHolder.setTenantId(TENANT_A);
        QlzgParamDO own = param(9L, "本机构资本化率", DISTRICT);
        own.setTenantId(TENANT_A);
        when(paramMapper.selectVisibleById(TENANT_A, 9L)).thenReturn(own);
        when(snapshotMapper.countByParamId(9L)).thenReturn(3L);

        // 🔴 报错里的「3 条」与「0 条」处置相反：3 条意味着【新建一条】而不是编辑这一条，
        //    0 条才可以随便改。所以 countByParamId 返回的是【条数】不是布尔
        assertServiceException(() -> paramService.deleteParam(9L), PARAM_REFERENCED_BY_SNAPSHOT,
                "本机构资本化率（capitalization_rate）", 3L);
        verify(paramMapper, never()).deleteById(any(Long.class));
    }

    @Test
    @DisplayName("🔴 没人引用时才真删")
    void anUnreferencedParamIsDeletable() {
        TenantContextHolder.setTenantId(TENANT_A);
        QlzgParamDO own = param(9L, "本机构资本化率", DISTRICT);
        own.setTenantId(TENANT_A);
        when(paramMapper.selectVisibleById(TENANT_A, 9L)).thenReturn(own);
        when(snapshotMapper.countByParamId(9L)).thenReturn(0L);

        paramService.deleteParam(9L);

        verify(paramMapper).deleteById(9L);
    }

    // ==================== 参数确认闸预览 ====================

    @Nested
    @DisplayName("参数确认闸预览")
    class Preview {

        /**
         * 确认闸要把品类**名称**一起回给前端（界面上显示名称，不显示
         * {@code RESIDENTIAL_MORTGAGE} 这种码），所以预览会多解析一次品类。
         *
         * <p>🔴 用 {@code lenient()}：本类里有若干用例在拿到品类名之前就抛了
         * （基准日缺失、品类码为空），STRICT_STUBS 会把「没用上的桩」直接判成失败，
         * 而那些用例要验的正是抛得对不对。桩本身不是可有可无的 ——
         * 少了它，其余 11 个用例全部 NPE 在 {@code getCategoryName()} 上。
         */
        @BeforeEach
        void stubCategoryName() {
            QlzgCategoryDO category = new QlzgCategoryDO();
            category.setCategoryCode(CATEGORY);
            category.setCategoryName(CATEGORY_NAME);
            lenient().when(categoryService.getVisibleCategory(CATEGORY)).thenReturn(category);
        }

        @Test
        @DisplayName("🔴 品类与基准日取自【项目】、辖区码取自标的 attrs，不是让前端传三个散参数")
        void theFourDimensionsComeFromTheSubjectAndItsProject() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(param(1L, "区级资本化率", DISTRICT)));

            QlzgParamConfirmPreviewRespVO respVO = paramService.previewConfirmation(SUBJECT_ID);

            assertEquals(DISTRICT, respVO.getRegionCode());
            assertEquals(BASE_DATE, respVO.getBaseDate());
            assertEquals(CATEGORY, respVO.getCategoryCode());
            // 🔴 行业码恒为 null：MVP 期没有任何一列存得下标的的行业码。
            //    这是缺口不是设计，钉住它是为了让补上那一天本用例【红】，
            //    而不是让「行业维度一直没参与回退」这件事悄悄变成常态
            assertNull(respVO.getIndustryCode(), "行业维度目前是缺口，补上时这条要改");
            assertEquals(1, respVO.getItems().size());
            assertEquals(0, respVO.getMissCount());
            assertTrue(respVO.getItems().get(0).getHit());
        }

        @Test
        @DisplayName("🔴 未命中的那一栏标红，且理由里带上【试过哪几级】——评估师要拿它去决定录哪一级")
        void anUnhitItemIsFlaggedWithItsFallbackPath() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of());

            QlzgParamConfirmPreviewRespVO respVO = paramService.previewConfirmation(SUBJECT_ID);

            QlzgParamConfirmPreviewRespVO.Item item = respVO.getItems().get(0);
            assertFalse(item.getHit());
            assertTrue(item.getNeedAttention());
            assertTrue(item.getAttentionReason().contains("330106"), item.getAttentionReason());
            // 🔴 这一句是「系统不会自己补一个数」的用户可见版本：
            //    确认闸上出现一个默认值的话，评估师会以为那是查到的
            assertTrue(item.getAttentionReason().contains("不会给静默默认值"), item.getAttentionReason());
            assertNull(item.getParamId(), "未命中时不许造一个 paramId 出来");
            assertEquals(1, respVO.getMissCount());
            assertEquals(1, respVO.getAttentionCount());
            assertFalse(respVO.getAllFromExpertGuide(),
                    "分母是【命中的】条目数：一条都没命中时这个聚合判据没有意义");
        }

        @Test
        @DisplayName("🔴 单位取 schema 的、不取命中行的——参数行的 unit 是录入时手填的自由文本")
        void theUnitComesFromTheSchemaNotFromTheHitRow() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            QlzgParamSchemaItem item = schemaItem(KEY);
            item.setUnit("%");
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(item));
            QlzgParamDO row = param(1L, "区级资本化率", DISTRICT);
            row.setUnit("百分比");
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(row));

            QlzgParamConfirmPreviewRespVO.Item previewItem =
                    paramService.previewConfirmation(SUBJECT_ID).getItems().get(0);

            // 🔴 「库里存小数、界面显示百分数」这个约定由 schema 定义
            //    （QlzgParamSchemaItem#storesFraction），而参数行的 unit 是自由文本。
            //    按参数行的 unit 渲染，「0.065」会被显示成「0.065百分比」，
            //    评估师于是把它改成「6.5」，那正是 100 倍错误的入口
            assertEquals("%", previewItem.getUnit());
        }

        @Test
        @DisplayName("🔴 跨级命中要标红：回退合法，但报告里必须写成实际命中的那一级")
        void aCrossRegionHitIsFlagged() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(param(1L, "杭州市资本化率", "330100")));

            QlzgParamConfirmPreviewRespVO.Item item =
                    paramService.previewConfirmation(SUBJECT_ID).getItems().get(0);

            assertTrue(item.getHit());
            assertTrue(item.getNeedAttention());
            assertTrue(item.getAttentionReason().contains("330100"), item.getAttentionReason());
            assertTrue(item.getAttentionReason().contains(DISTRICT), item.getAttentionReason());
        }

        @Test
        @DisplayName("🔴 同级多行要标红：全序排序只是【确定】，不是【有意义】")
        void anAmbiguousHitIsFlagged() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            QlzgParamDO older = param(1L, "区级 2024 版", DISTRICT);
            older.setVersionNo("2024版");
            QlzgParamDO newer = param(2L, "区级 2025 版", DISTRICT);
            newer.setVersionNo("2025版");
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(older, newer));

            QlzgParamConfirmPreviewRespVO.Item item =
                    paramService.previewConfirmation(SUBJECT_ID).getItems().get(0);

            assertEquals(2, item.getMatchedCount());
            assertTrue(item.getNeedAttention());
            assertTrue(item.getAttentionReason().contains("2 行"), item.getAttentionReason());
            // 🔴 取的是版本更新的那一行，而【另一行也存在】这件事必须说出来：
            //    不说的话评估师看到的像是一个确定的值，
            //    而「用错版本是常见退单原因」正是脚本 03 的表头注释
            assertEquals(2L, item.getParamId());
        }

        @Test
        @DisplayName("🔴 全靠专家指引 → allFromExpertGuide=true（R36 的聚合判据），分母是命中数")
        void anAllExpertGuideHitSetTripsTheAggregateFlag() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            QlzgParamSchemaItem guide = schemaItem("condition_rate_method");
            QlzgParamSchemaItem missing = schemaItem(KEY);
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(missing, guide));
            // 第一栏未命中
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of());
            QlzgParamDO expertRow = param(3L, "机构专家指引", DISTRICT);
            expertRow.setParamKey("condition_rate_method");
            expertRow.setSourceType("EXPERT_GUIDE");
            expertRow.setValueNum(null);
            expertRow.setValueStr("OBSERVE");
            when(paramMapper.selectLookupCandidates(TENANT_A, "condition_rate_method", CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(expertRow));

            QlzgParamConfirmPreviewRespVO respVO = paramService.previewConfirmation(SUBJECT_ID);

            // 🔴🔴 分母是【命中的】条目数（1），不是全部条目数（2）：
            //    算全部的话「2 个键里只命中 1 个且那 1 个是专家指引」会判成 false，
            //    而那恰恰是最该被 R36 抓到的形状——整份报告的取价依据只有一个人的经验
            assertTrue(respVO.getAllFromExpertGuide());
            assertEquals(1, respVO.getMissCount());
            assertEquals(2, respVO.getAttentionCount(), "未命中 1 条 + 专家指引 1 条");
            assertTrue(respVO.getItems().get(1).getAttentionReason().contains("专家指引"),
                    respVO.getItems().get(1).getAttentionReason());
        }

        @Test
        @DisplayName("🔴 没填取值依据要标红：R25 会判它，而被质询时答不出「这个数从哪来」")
        void aHitWithoutBasisIsFlagged() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            QlzgParamDO row = param(1L, "区级资本化率", DISTRICT);
            row.setBasis("   ");
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(row));

            QlzgParamConfirmPreviewRespVO.Item item =
                    paramService.previewConfirmation(SUBJECT_ID).getItems().get(0);

            assertTrue(item.getNeedAttention());
            assertTrue(item.getAttentionReason().contains("取值依据"), item.getAttentionReason());
        }

        @Test
        @DisplayName("🔴 命中本级、有依据、有基准日 → 一个干净的确认页不标红")
        void aCleanHitIsNotFlagged() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            QlzgParamDO row = param(1L, "区级资本化率", DISTRICT);
            row.setBasis("杭政函〔2024〕15号 附件 2 第 3 页");
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(row));

            QlzgParamConfirmPreviewRespVO respVO = paramService.previewConfirmation(SUBJECT_ID);

            QlzgParamConfirmPreviewRespVO.Item item = respVO.getItems().get(0);
            assertFalse(item.getNeedAttention(), "全部标红等于全部没标红");
            assertEquals("", item.getAttentionReason());
            assertTrue(item.getBaseDateApplied());
            assertFalse(item.getPlatformLevel());
            assertEquals(0, respVO.getAttentionCount());
            assertFalse(respVO.getAllFromExpertGuide());
        }

        @Test
        @DisplayName("🔴 平台级参数命中时 platformLevel=true，前端据此显示「平台给定，本机构不能改」")
        void aPlatformHitIsMarkedAsSuch() {
            TenantContextHolder.setTenantId(TENANT_A);
            stubSubjectAndProject();
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            QlzgParamDO row = param(1L, "全国级资本化率", "000000");
            row.setTenantId(null);
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, BASE_DATE))
                    .thenReturn(List.of(row));

            QlzgParamConfirmPreviewRespVO.Item item =
                    paramService.previewConfirmation(SUBJECT_ID).getItems().get(0);

            assertTrue(item.getPlatformLevel());
            // 🔴 跨级命中的红仍然要标：平台级 + 全国 是两级偏离，不是一级
            assertTrue(item.getNeedAttention());
        }

        @Test
        @DisplayName("🔴 项目还没有基准日 → baseDateApplied=false，且这一栏要标红")
        void aProjectWithoutBaseDateIsFlagged() {
            TenantContextHolder.setTenantId(TENANT_A);
            QlzgSubjectDO subject = subject();
            QlzgProjectDO project = project();
            project.setBaseDate(null);
            when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject);
            when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("330106", "330100", "330000", "000000"), null, null))
                    .thenReturn(List.of(param(1L, "区级资本化率", DISTRICT)));

            QlzgParamConfirmPreviewRespVO respVO = paramService.previewConfirmation(SUBJECT_ID);

            assertNull(respVO.getBaseDate());
            QlzgParamConfirmPreviewRespVO.Item item = respVO.getItems().get(0);
            assertFalse(item.getBaseDateApplied());
            assertTrue(item.getNeedAttention());
            // 🔴 「时点维度没参与」与「查不到」在界面上必须分开说：
            //    合成一句的话评估师会去检查参数库有没有录，而库里明明有
            assertTrue(item.getAttentionReason().contains("评估基准日"), item.getAttentionReason());
        }

        @Test
        @DisplayName("🔴 项目没有品类码 → 拒，因为清单来自品类的 param_schema")
        void aProjectWithoutCategoryIsRejected() {
            TenantContextHolder.setTenantId(TENANT_A);
            QlzgSubjectDO subject = subject();
            QlzgProjectDO project = project();
            project.setCategoryCode(null);
            when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject);
            when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project);

            assertBadRequest(() -> paramService.previewConfirmation(SUBJECT_ID),
                    "标的「西湖区某住宅」所属项目「某住宅抵押评估」还没有品类码，"
                            + "而参数确认闸的清单来自品类的 param_schema");
            verifyNoInteractions(paramMapper);
        }

        @Test
        @DisplayName("🔴 标的 attrs 里的辖区码带空格要 trim，空串要当成没填")
        void aBlankDistrictCodeInAttrsDegradesToTheNationalLevel() {
            TenantContextHolder.setTenantId(TENANT_A);
            QlzgSubjectDO subject = subject();
            Map<String, Object> attrs = new HashMap<>();
            attrs.put("district_code", "   ");
            subject.setAttrs(attrs);
            when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject);
            when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project());
            when(categoryService.getParamSchemaItems(CATEGORY, QlzgParamScopeEnum.PARAM))
                    .thenReturn(List.of(schemaItem(KEY)));
            when(paramMapper.selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("000000"), null, BASE_DATE))
                    .thenReturn(List.of());

            QlzgParamConfirmPreviewRespVO respVO = paramService.previewConfirmation(SUBJECT_ID);

            assertNull(respVO.getRegionCode(), "空白串要归一成 null，不是原样下发");
            // 🔴 空阶梯会被 Mapper 的守卫判成「返回空列表」，
            //    于是一个「标的没填辖区」的项目得到的是「参数库没录这个参数」
            verify(paramMapper).selectLookupCandidates(TENANT_A, KEY, CATEGORY,
                    List.of("000000"), null, BASE_DATE);
        }
    }

    // ==================== 夹具 ====================

    private static void assertBadRequest(Executable executable, String expectedMessage) {
        ServiceException e = assertThrows(ServiceException.class, executable);
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode(), "错误码不匹配");
        assertEquals(expectedMessage, e.getMessage(), "错误提示不匹配");
    }

    private void stubInsertAssignsId(long id) {
        doAnswer(invocation -> {
            QlzgParamDO row = invocation.getArgument(0);
            row.setId(id);
            return 1;
        }).when(paramMapper).insert(any(QlzgParamDO.class));
    }

    private QlzgParamDO captureInserted() {
        ArgumentCaptor<QlzgParamDO> captor = ArgumentCaptor.forClass(QlzgParamDO.class);
        verify(paramMapper).insert(captor.capture());
        return captor.getValue();
    }

    private void stubSubjectAndProject() {
        when(subjectService.validateSubjectExists(SUBJECT_ID)).thenReturn(subject());
        when(projectService.validateProjectExists(PROJECT_ID)).thenReturn(project());
    }

    private static QlzgSubjectDO subject() {
        QlzgSubjectDO subject = new QlzgSubjectDO();
        subject.setId(SUBJECT_ID);
        subject.setProjectId(PROJECT_ID);
        subject.setSubjectName("西湖区某住宅");
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("district_code", DISTRICT);
        subject.setAttrs(attrs);
        return subject;
    }

    private static QlzgProjectDO project() {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setProjectName("某住宅抵押评估");
        project.setCategoryCode(CATEGORY);
        project.setBaseDate(BASE_DATE);
        return project;
    }

    private static QlzgParamDO platformRow() {
        QlzgParamDO row = param(5L, "全国级基准地价", "000000");
        row.setTenantId(null);
        return row;
    }

    /**
     * 一条能过全部六条守卫的请求
     *
     * <p>🔴 每个用例只改<b>一处</b>：改成两个变量的话，红了之后分不清是哪一条守卫抓的
     */
    private static QlzgParamSaveReqVO saveReqVO() {
        QlzgParamSaveReqVO reqVO = new QlzgParamSaveReqVO();
        reqVO.setParamKey(KEY);
        reqVO.setParamName("杭州市住宅资本化率");
        reqVO.setCategoryCode(CATEGORY);
        reqVO.setRegionCode(DISTRICT);
        reqVO.setValueNum(new BigDecimal("0.0650"));
        reqVO.setUnit("%");
        reqVO.setEffectiveFrom(LocalDate.of(2024, 1, 1));
        reqVO.setEffectiveUntil(QlzgParamDO.EFFECTIVE_UNTIL_FOREVER);
        reqVO.setVersionNo("杭政函〔2024〕15号");
        reqVO.setBasis("杭政函〔2024〕15号 附件 2 第 3 页");
        reqVO.setSourceType("GOVERNMENT");
        reqVO.setPublishedBy("杭州市人民政府");
        return reqVO;
    }

    private static QlzgParamSchemaItem.Range range(String min, String max) {
        QlzgParamSchemaItem.Range range = new QlzgParamSchemaItem.Range();
        range.setMin(new BigDecimal(min));
        range.setMax(new BigDecimal(max));
        return range;
    }

    private static QlzgParamSchemaItem schemaItem(String key) {
        QlzgParamSchemaItem item = new QlzgParamSchemaItem();
        item.setKey(key);
        item.setLabel("资本化率");
        item.setType("DECIMAL");
        item.setScope(QlzgParamScopeEnum.PARAM.getScope());
        return item;
    }

    private static QlzgParamDO param(Long id, String name, String regionCode) {
        QlzgParamDO row = new QlzgParamDO();
        row.setId(id);
        row.setParamKey(KEY);
        row.setParamName(name);
        row.setCategoryCode(CATEGORY);
        row.setRegionCode(regionCode);
        row.setIndustryCode(INDUSTRY);
        row.setValueNum(new BigDecimal("0.0550"));
        row.setSourceType("GOVERNMENT");
        row.setStatus(QlzgParamDO.STATUS_ENABLED);
        // 🔴 夹具【必须】显式给出租户号：DO 上这一列留空的话，
        //    预览装配的 platformLevel = (tenantId == null) 会让每一栏都判成「平台级参数」，
        //    而 platformLevel 是给前端判灰用的 —— 于是一个本该干净的确认页整页灰掉。
        //    这条不写，红的只有断言 platformLevel 的那一个用例，看着像装配写错了
        row.setTenantId(TENANT_A);
        return row;
    }

}
