package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContractRegistry;
import cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo.QlzgFieldDefSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.fielddef.QlzgFieldDefMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;

import java.util.Map;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_USE_FORM_DESIGN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_WIDGET_INCOMPATIBLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_WIDGET_UNSUPPORTED;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.lenient;

/**
 * {@link QlzgFieldDefServiceImpl} 的<b>控件类型</b>那三条规则 —— 测试 #39⑤ 与 #39⑦
 *
 * <h3>🔴 这三条守的都是同一件事：不让机构配出一个「填不进去」或「读不回来」的字段</h3>
 * 扩展字段的价值全在「加一个字段不发版」，而代价是<b>没有人替机构审这个配置</b>。
 * 于是定义层必须自己把三类配错挡在保存那一刻：
 * <ul>
 *   <li><b>压根不是字段</b>的控件（布局 / 展示型，22 个 {@code caps.field=false}）——
 *       配出来的后果不是「多一个没用的下拉」，而是<b>宿主永远保存不了</b>：
 *       它没有值，{@code ext_json} 里不会有对应的 key，而「必填」还勾着，
 *       报错是「『分割线』为必填项」，用户看不懂也改不动。</li>
 *   <li><b>{@code group}（子表）</b>—— 🔴 它在契约里 {@code supported=true} 且
 *       {@code caps.field=true}，所以前一条查不出来，必须单独拦。它的值是<b>一行行子记录</b>，
 *       落进 {@code ext_json} 就是一个嵌套数组，而 {@code QlzgExtFieldValidator} 对
 *       多选的嵌套数组是<b>拒绝</b>的（理由：嵌套意味着控件配成了子表）。
 *       不拦的表现是「字段配得出来、宿主表单也渲染得出来、一提交就报值不合法」。</li>
 *   <li><b>改控件类型时换了族</b>—— 已经存进去的值会<b>集体失效</b>。
 *       {@code select}（单值）改 {@code checkbox}（多值）之后，库里那些
 *       {@code "HIGH"} 读出来不再是合法的多选值；而失效是<b>静默</b>的，
 *       表现是详情页那一栏空了、导出那一列是「—」，像是数据丢了。</li>
 * </ul>
 *
 * <h3>🔴 族的判据是契约里的 {@code (valueType, storage)} 二元组，本测试<b>刻意不硬编码</b>一张表</h3>
 * 用例里写的是 {@code input→textarea} 允许、{@code input→inputNumber} 拒绝这种<b>具体</b>断言，
 * 而判据本身在被测类里读契约。这是有意的分工：契约是上游 {@code form-widget-contracts.json}
 * 的副本，它漂了（某个控件换了 {@code valueType}）本测试就该红 ——
 * 那正是需要有人回来看一眼「历史数据还能不能读」的时刻。
 * 反过来，如果在测试里也抄一份族表，契约漂了两边一起漂，测试照绿。
 *
 * <h3>🔴 不起 Spring、不连库</h3>
 * 与 {@code QlzgExtFieldValidatorTest} 同一条纪律。Mapper 是 Mock：本测试要验的是
 * <b>判定逻辑</b>，不是 MyBatis 的映射。契约注册表是<b>真的</b>（{@code new + init()}），
 * 因为「契约里到底怎么写的」正是被测事实的一部分，Mock 掉它等于自己给自己出题。
 *
 * @author 走进新时代
 */
public class QlzgFieldDefServiceImplTest extends BaseMockitoUnitTest {

    private static final String ENTITY = QlzgEntityTypeEnum.PROJECT.getType();
    private static final Long TENANT_ID = 1L;
    private static final Long DEF_ID = 77L;
    private static final String FIELD_KEY = "risk_level";

    /**
     * 共享一个真的契约注册表，理由与 {@code QlzgExtFieldValidatorTest} 里那一份相同：
     * {@code init()} 每次都打一行 INFO，几十个用例会把真正要看的输出淹掉
     */
    private static final WidgetContractRegistry CONTRACTS = newRegistry();

    private static WidgetContractRegistry newRegistry() {
        WidgetContractRegistry registry = new WidgetContractRegistry();
        registry.init();
        return registry;
    }

    /**
     * 注册 {@link QlzgFieldDefDO} 的 TableInfo
     *
     * <p>{@code updateFieldDef} 末尾用 {@code LambdaUpdateWrapper} 链式 {@code set(...)} 落库
     * （见 {@code QlzgFieldDefServiceImpl#updateFieldDef} 那句 {@code fieldDefMapper.update}），
     * 而 lambda 形式的列名要靠 {@code TableInfoHelper} 的缓存反解。
     * 本类是纯 Mockito 测试，没有 MyBatis 的启动过程去注册它。
     *
     * <p>🔴 只有<b>「本该通过」的那三个用例</b>会撞到这条：判定失败的用例在
     * {@code validateWidgetFamily} 就抛 {@code ServiceException} 返回了，压根走不到 wrapper。
     * 所以缺了这段的症状很怪 —— <b>拒绝类全绿、放行类全红</b>，报的还是
     * {@code MybatisPlusException} 而不是断言失败，容易被误读成「判定逻辑写错了」。
     * 与 {@code AgentQuotaServiceImplTest} 同一写法。
     */
    @BeforeAll
    public static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), QlzgFieldDefDO.class);
    }

    @InjectMocks
    private QlzgFieldDefServiceImpl fieldDefService;

    @Mock
    private QlzgFieldDefMapper fieldDefMapper;

    @Spy
    private WidgetContractRegistry widgetContractRegistry = CONTRACTS;

    @BeforeEach
    void setUp() {
        // 🔴 validateKeyNotUsed 走 TenantContextHolder.getRequiredTenantId()，
        //    没有上下文时它抛的是「租户未传递」，会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== #39⑦ 子表控件 ====================

    @Test
    @DisplayName("🔴 #39⑦ 新建时 widgetType=group 被拒——它在契约里 supported 且 field，前一条查不出来")
    void createRejectsSubTableWidget() {
        givenNoDuplicateKey();

        assertServiceException(() -> fieldDefService.createFieldDef(saveReq("group")),
                EXT_FIELD_USE_FORM_DESIGN);
    }

    @Test
    @DisplayName("🔴 #39⑦ 改成 group 同样被拒——「新建拦得住、编辑绕过去」等于没拦")
    void updateRejectsSubTableWidget() {
        givenExistingDef("input");

        assertServiceException(() -> fieldDefService.updateFieldDef(saveReq("group")),
                EXT_FIELD_USE_FORM_DESIGN);
    }

    // ==================== 不是字段的控件 ====================

    @Test
    @DisplayName("🔴 布局型控件（caps.field=false）被拒——它没有值，配上「必填」会让宿主永远保存不了")
    void rejectsLayoutWidget() {
        givenNoDuplicateKey();

        assertServiceException(() -> fieldDefService.createFieldDef(saveReq("elDivider")),
                FIELD_DEF_WIDGET_UNSUPPORTED, "elDivider");
    }

    @Test
    @DisplayName("契约里压根没有的类型被拒，且报错里带上那个类型名——机构自己拼错时要能看出来")
    void rejectsUnknownWidget() {
        givenNoDuplicateKey();

        assertServiceException(() -> fieldDefService.createFieldDef(saveReq("notAWidget")),
                FIELD_DEF_WIDGET_UNSUPPORTED, "notAWidget");
    }

    // ==================== #39⑤ 改控件类型只允许同族 ====================

    @Test
    @DisplayName("🔴 #39⑤ input→textarea 允许：都是 string/scalar，已存的值原样读得回来")
    void allowsSameFamilyChange() {
        givenExistingDef("input");

        assertDoesNotThrow(() -> fieldDefService.updateFieldDef(saveReq("textarea")),
                "同族改动被拒了：那会让「换个控件」变成一件必须新建字段的事，"
                        + "而新建意味着历史值留在旧 key 上");
    }

    @Test
    @DisplayName("🔴 #39⑤ select→radio 允许、inputNumber→slider 允许：族的判据是二元组，不是控件名相近")
    void allowsOtherSameFamilyChanges() {
        givenExistingDef("select");
        assertDoesNotThrow(() -> fieldDefService.updateFieldDef(saveReq("radio")));

        givenExistingDef("inputNumber");
        assertDoesNotThrow(() -> fieldDefService.updateFieldDef(saveReq("slider")));
    }

    @Test
    @DisplayName("🔴 #39⑤ input→inputNumber 被拒：string 与 number 不同族，已存的 \"3\" 读出来不是数字")
    void rejectsValueTypeChange() {
        givenExistingDef("input");

        assertServiceException(() -> fieldDefService.updateFieldDef(saveReq("inputNumber")),
                FIELD_DEF_WIDGET_INCOMPATIBLE, "input", "inputNumber");
    }

    @Test
    @DisplayName("🔴 #39⑤ select→checkbox 被拒：单值改多值，库里那些 \"HIGH\" 会集体静默失效")
    void rejectsScalarToMultiChange() {
        givenExistingDef("select");

        assertServiceException(() -> fieldDefService.updateFieldDef(saveReq("checkbox")),
                FIELD_DEF_WIDGET_INCOMPATIBLE, "select", "checkbox");
    }

    @Test
    @DisplayName("改成同一个类型直接放过，不查族——「保存一次什么都没改」不该被这条拦住")
    void allowsUnchangedWidget() {
        givenExistingDef("input");

        assertDoesNotThrow(() -> fieldDefService.updateFieldDef(saveReq("input")));
    }

    @Test
    @DisplayName("🔴 库里存着一个契约已不认识的控件（契约回滚过）：一律拒绝改动——判不出族就判不出兼容性")
    void rejectsWhenStoredWidgetIsUnknownToContract() {
        givenExistingDef("aWidgetThatNoLongerExists");

        // ⚠️ 这一支与「改成 group」不同：目标类型是合法的 input，
        //    被拒的理由是**源**类型判不出族。放过一次的代价是历史数据静默失配，
        //    而那时已经没有任何人能说出那些值原本是什么形状
        assertServiceException(
                () -> fieldDefService.updateFieldDef(saveReq("input")),
                FIELD_DEF_WIDGET_INCOMPATIBLE, "aWidgetThatNoLongerExists", "input");
    }

    // ==================== 夹具 ====================

    /** 库里已有一行定义，控件类型是 {@code widgetType}；不是平台预置行 */
    private void givenExistingDef(String widgetType) {
        QlzgFieldDefDO existing = new QlzgFieldDefDO();
        existing.setId(DEF_ID);
        existing.setEntityType(ENTITY);
        existing.setFieldKey(FIELD_KEY);
        existing.setFieldLabel("内部风险等级");
        existing.setWidgetType(widgetType);
        existing.setRequired(false);
        existing.setSort(10);
        existing.setEnabled(true);
        existing.setRuleVisible(QlzgFieldDefDO.RULE_VISIBLE_NEVER);
        // 🔴 两个桩都得给：updateFieldDef 先跨租户探一次（为了把「这是平台的字段」说出来），
        //    再走普通的 selectById。少第一个会 NPE，少第二个会落 FIELD_DEF_NOT_EXISTS
        lenient().when(fieldDefMapper.selectByIdAcrossTenants(DEF_ID)).thenReturn(existing);
        lenient().when(fieldDefMapper.selectById(DEF_ID)).thenReturn(existing);
    }

    /** 新建路径上那个 key 还没被占用 */
    private void givenNoDuplicateKey() {
        lenient()
                .when(fieldDefMapper.selectVisibleByKey(TENANT_ID, ENTITY, FIELD_KEY)).thenReturn(null);
    }

    private static QlzgFieldDefSaveReqVO saveReq(String widgetType) {
        QlzgFieldDefSaveReqVO reqVO = new QlzgFieldDefSaveReqVO();
        reqVO.setId(DEF_ID);
        reqVO.setEntityType(ENTITY);
        reqVO.setFieldKey(FIELD_KEY);
        reqVO.setFieldLabel("内部风险等级");
        reqVO.setWidgetType(widgetType);
        reqVO.setRequired(false);
        reqVO.setOptions(Map.of());
        // ⚠️ 刻意给空：validateValidateRule 见到 null / 空 Map 直接返回。
        //    给一份真规则会把跨字段校验那条路径也拉进来，而那是另一个测试的事
        reqVO.setValidateRule(Map.of());
        reqVO.setSort(10);
        reqVO.setScene("BOTH");
        reqVO.setExportable(true);
        reqVO.setEnabled(true);
        return reqVO;
    }

}
