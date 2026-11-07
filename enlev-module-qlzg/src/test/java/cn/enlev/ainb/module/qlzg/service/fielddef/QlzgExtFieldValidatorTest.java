package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.framework.formdesign.core.contract.WidgetContractRegistry;
import cn.enlev.ainb.module.infra.framework.formdesign.core.validation.FormValidationGuard;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgEntityTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgFieldSceneEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_KEY_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_VALUE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.EXT_FIELD_WIDGET_NOT_STORABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_REQUIRED_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.FIELD_DEF_VALIDATE_FAILED;
import static cn.enlev.ainb.module.qlzg.service.fielddef.QlzgExtFieldValidator.VALUE_MAX_LENGTH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgExtFieldValidator} 的单元测试
 *
 * <h3>🔴 第一组（停用字段的历史值）是本类存在的直接原因</h3>
 * 五个宿主的写路径都是 {@code setExtJson(normalize(...))} —— <b>整列覆盖</b>，
 * 而停用的字段不在表单里渲染、前端交不上来它那个 key。补上
 * {@link QlzgExtFieldValidator#normalize} 的第三个参数之前，本类只遍历启用的定义，
 * 于是「停用一个字段」的真实后果是<b>下一次任何人编辑这一行，那个字段已存的历史值就被删掉</b>。
 * 它不报错、不影响本次操作，唯一的痕迹是导出里那一列还在、值永远变成「—」，
 * 而没人想得起是哪一次编辑删的。30 年档案期里这句话没法向所长交代，所以钉死在这里。
 *
 * <h3>🔴 用真实契约注册表，不 Mock {@code valueType}</h3>
 * 归一化走哪一支完全由契约里的 {@code valueType} 决定。Mock 出来的注册表等于
 * 「测试自己声明控件是什么类型、再断言代码按那个类型做了事」—— 契约里把
 * {@code checkbox} 的 {@code valueType} 从 {@code array} 改成别的，这类测试照样全绿，
 * 而生产里 {@code normalizeArray} 从此不再被调用，多选的值会以逗号串落库。
 *
 * <p>⚠️ {@code validationGuard} 是 Mock 的，理由相反：断言的对象是
 * 「哪些字段的规则被送去求值了」，而不是求值本身（那一份有
 * {@code FormValidationGuardTest} 与前端孪生 {@code FormValidation/crossField.ts} 在守）。
 *
 * @author 走进新时代
 */
class QlzgExtFieldValidatorTest extends BaseMockitoUnitTest {

    private static final String ENTITY = QlzgEntityTypeEnum.PROJECT.getType();

    private static final String ENTITY_LABEL = QlzgEntityTypeEnum.PROJECT.getDescription();

    /**
     * 🔴 真实契约注册表，且<b>只加载一次</b>
     *
     * <p>为什么用真件：归一化走哪一支完全由契约里的 {@code valueType} 决定，见类注释第二条。
     *
     * <p>为什么只加载一次：本类有 34 个用例，而 {@code init()} 每次都打一行 INFO，
     * 会把 {@code carryOverReadOnly} 那两条<b>刻意触发</b>的 WARN 淹掉 ——
     * 那两行正是用例要看的东西。共享实例是安全的：Mockito 的 spy 是<b>另一个对象</b>
     * （字段值拷过去的），用例里对它的调用改不到这里。
     */
    private static final WidgetContractRegistry CONTRACTS = newRegistry();

    private static WidgetContractRegistry newRegistry() {
        WidgetContractRegistry registry = new WidgetContractRegistry();
        registry.init();
        return registry;
    }

    @InjectMocks
    private QlzgExtFieldValidator validator;

    @Mock
    private QlzgFieldDefService fieldDefService;

    @Spy
    private WidgetContractRegistry widgetContractRegistry = CONTRACTS;

    @Mock
    private FormValidationGuard validationGuard;

    // ==================== 造数据的工具 ====================

    private static QlzgFieldDefDO def(String key, String label, String widgetType, boolean enabled) {
        QlzgFieldDefDO def = new QlzgFieldDefDO();
        def.setEntityType(ENTITY);
        def.setFieldKey(key);
        def.setFieldLabel(label);
        def.setWidgetType(widgetType);
        def.setEnabled(enabled);
        def.setRequired(false);
        def.setScene(QlzgFieldSceneEnum.BOTH.getScene());
        return def;
    }

    /** 把定义装成 {@code getFieldDefMap} 的返回值：入参顺序就是 {@code sort asc, id asc} */
    private void givenDefs(QlzgFieldDefDO... defs) {
        Map<String, QlzgFieldDefDO> map = new LinkedHashMap<>();
        for (QlzgFieldDefDO item : defs) {
            map.put(item.getFieldKey(), item);
        }
        when(fieldDefService.getFieldDefMap(ENTITY)).thenReturn(map);
    }

    private static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            result.put((String) keyValues[i], keyValues[i + 1]);
        }
        return result;
    }

    private Map<String, Object> normalize(Map<String, Object> raw, Map<String, Object> stored) {
        return validator.normalize(ENTITY, raw, stored);
    }

    /**
     * 装一个请求上下文，返回它那个响应对象
     *
     * <p>「被丢弃的编辑」是经响应头 {@code X-Ext-Field-Ignored} 交出去的
     * （理由见 {@code QlzgExtFieldValidator#reportIgnoredEdits}），而
     * {@code ServletUtils.getResponse()} 读的是 {@code RequestContextHolder} ——
     * 纯 Mockito 用例里那个 ThreadLocal 是空的，所以要看头就得自己装一个。
     *
     * <p>🔴 {@link #clearRequestContext()} 必须跟着清：它是 ThreadLocal，
     * 而 surefire 默认<b>在同一个线程上跑完整个类</b>，漏清会把上下文泄给后面每一个用例，
     * 表现是「单独跑绿、全量跑红」——本仓 AGENTS.md 里那条 mtime 的坑是同一个形状。
     */
    private static MockHttpServletResponse givenResponseContext() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(
                new ServletRequestAttributes(new MockHttpServletRequest(), response));
        return response;
    }

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    /**
     * 断言报了 {@code EXT_FIELD_VALUE_INVALID}，且文案里带着给定的片段
     *
     * <p>⚠️ 这里不用 {@code assertServiceException} 逐字比对：{@code invalid} 的第二个占位符
     * 是各 {@code normalizeXxx} 现拼的一句话，其中「不在可选值里」那一句还会把整个
     * {@code Set} 印出来（顺序由 {@code LinkedHashSet} 决定）。逐字比对会把
     * 「改了一句报错措辞」变成一次测试失败，而那句措辞不是本类要钉的东西 ——
     * 要钉的是<b>报没报错</b>与<b>指的是哪个字段</b>。
     */
    private static void assertInvalid(Executable executable, String... expectedFragments) {
        ServiceException exception = assertThrows(ServiceException.class, executable);
        assertEquals(EXT_FIELD_VALUE_INVALID.getCode(), exception.getCode(), "错误码不匹配");
        for (String fragment : expectedFragments) {
            assertTrue(exception.getMessage().contains(fragment),
                    () -> "报错里应当有「" + fragment + "」，实际是：" + exception.getMessage());
        }
    }

    // ==================== 🔴 停用字段与只读键 ====================

    @Test
    @DisplayName("🔴 停用的字段：它的历史值必须原样留在 ext_json 里——写路径是整列覆盖")
    void disabledFieldKeepsItsStoredValueWhenTheHostIsEdited() {
        givenDefs(def("note", "备注", "input", true), def("old_grade", "旧分级", "input", false));

        Map<String, Object> result = normalize(map("note", "新备注"), map("old_grade", "A", "note", "旧备注"));

        assertEquals("新备注", result.get("note"));
        assertEquals("A", result.get("old_grade"));
    }

    @Test
    @DisplayName("🔴 「出现位置=详情」的字段：它的历史值同样必须原样留着——与停用字段是同一类事故")
    void detailOnlyFieldKeepsItsStoredValueWhenTheHostIsEdited() {
        QlzgFieldDefDO detailOnly = def("inner_note", "内部备注", "input", true);
        detailOnly.setScene(QlzgFieldSceneEnum.DETAIL.getScene());
        givenDefs(def("note", "备注", "input", true), detailOnly);

        // 🔴 raw 里【结构上不可能】出现 inner_note：前端 extFieldRule.ts#loadExtModel
        //    是按 scene 过滤建模型的，一个 DETAIL-only 字段压根不进表单。
        //    所以下面这一份就是那个 payload 的真实形状 —— 它少一个键不是用例偷懒，是被测事实
        Map<String, Object> result = normalize(map("note", "新备注"),
                map("inner_note", "旧内部备注", "note", "旧备注"));

        assertEquals("新备注", result.get("note"));
        assertEquals("旧内部备注", result.get("inner_note"),
                "🔴 复现路径全在界面上，不需要接口直调：把「出现位置」从「表单与详情」改成「详情」，"
                        + "再打开宿主的编辑弹窗、点确定（哪怕一个字都没改），值就没了，"
                        + "而提示是「修改成功」。30 年档案期里这与停用字段那条是同一类事故");
    }

    @Test
    @DisplayName("🔴 调用方【显式】给了一个只读字段的值：以它为准，不用库里那份盖掉")
    void explicitlySubmittedValueWinsOverTheStoredOne() {
        QlzgFieldDefDO detailOnly = def("inner_note", "内部备注", "input", true);
        detailOnly.setScene(QlzgFieldSceneEnum.DETAIL.getScene());
        givenDefs(detailOnly);

        // ⚠️ 这一支只有绕过界面的接口直调才走得到（详情页是 props.disabled 渲染的，压根不提交）。
        //    但静默丢掉一个已经通过 normalizeOne 校验的值，比留着它更坏 ——
        //    而「只读」说的是界面上改不动，不是「这个值不许被写」
        Map<String, Object> result = normalize(map("inner_note", "接口直调写的新值"),
                map("inner_note", "库里那份"));

        assertEquals("接口直调写的新值", result.get("inner_note"));
    }

    @Test
    @DisplayName("🔴 往停用的字段写值：忽略、以库里那份为准，而不是报错")
    void writingToADisabledFieldIsIgnoredNotRejected() {
        givenDefs(def("old_grade", "旧分级", "input", false));

        Map<String, Object> result = normalize(map("old_grade", "ZZZ"), map("old_grade", "A"));

        // 🔴 报错的话，任何把详情 payload 原样回传的调用方都会让这个宿主保存不了，
        //    而报错里那个键在界面上根本找不到
        assertEquals(map("old_grade", "A"), result);
        // ⚠️ 「忽略」不等于「一声不响」：这一次丢掉的是用户刚填的值，必须回传一句提示，
        //    见下面「被丢弃的编辑必须回传」那一组
    }

    // ============ 被丢弃的编辑必须回传（V5 §11.20.7 ① / 测试 #39① / 验收判据 D20④） ============

    /** 把头值解回来，方便断言「报的是哪几个字段」；头没设时返回 null */
    private static List<String> ignoredLabels(MockHttpServletResponse response) {
        String raw = response.getHeader("X-Ext-Field-Ignored");
        if (raw == null) {
            return null;
        }
        List<String> labels = new ArrayList<>();
        for (String part : raw.split(",")) {
            labels.add(URLDecoder.decode(part, StandardCharsets.UTF_8));
        }
        return labels;
    }

    @Test
    @DisplayName("🔴 停用字段的提交值与库里那份不同：经 X-Ext-Field-Ignored 回传，报的是 label")
    void discardedEditOnDisabledFieldIsReported() {
        givenDefs(def("old_grade", "旧分级", "input", false), def("note", "备注", "input", true));
        MockHttpServletResponse response = givenResponseContext();

        Map<String, Object> result = normalize(map("old_grade", "ZZZ", "note", "新备注"),
                map("old_grade", "A"));

        assertEquals("A", result.get("old_grade"), "库里那份仍然胜出 —— 回传提示不改变处置");
        // 🔴 报 label 不报 key，与本类抛必填错时的口径一致：用户在界面上看到的是「旧分级」
        assertEquals(List.of("旧分级"), ignoredLabels(response));
    }

    @Test
    @DisplayName("🔴 原样回传的详情 payload【不】报：值与库里那份相同，什么都没丢")
    void echoedUnchangedValueIsNotReported() {
        givenDefs(def("old_grade", "旧分级", "input", false));
        MockHttpServletResponse response = givenResponseContext();

        // ① 详情页把停用字段以只读形式显示着，任何把 payload 原样回传的调用方都会带上这个 key
        normalize(map("old_grade", "A"), map("old_grade", "A"));
        // ② 更常见的一支：前端压根不渲染停用字段，payload 里没有这个 key
        normalize(Map.of(), map("old_grade", "A"));

        // 🔴 判据若写成「凡停用键就报」，上面两次保存都会弹一句「有 1 个字段未保存」。
        //    一个在正常操作里恒弹的警告，会被下一个人连同它守的那条规则一起删掉
        assertNull(response.getHeader("X-Ext-Field-Ignored"));
    }

    @Test
    @DisplayName("停用字段在库里也没有值：用户填的那一份被整个丢掉，同样要报")
    void discardedEditWithNothingStoredIsReported() {
        givenDefs(def("old_grade", "旧分级", "input", false));
        MockHttpServletResponse response = givenResponseContext();

        Map<String, Object> result = normalize(map("old_grade", "ZZZ"), null);

        assertEquals(Map.of(), result);
        assertEquals(List.of("旧分级"), ignoredLabels(response));
    }

    @Test
    @DisplayName("🔴 头值逐个 URL 编码：中文与空格都要能在浏览器里还原（HTTP 头是 ASCII）")
    void headerValueIsPercentEncodedPerLabel() {
        // 第二个 label 刻意带一个空格：URLEncoder 是【表单】编码，它把空格编成 '+'，
        // 而 decodeURIComponent('+') 还原出来是加号不是空格 —— 后端必须换成 %20
        givenDefs(def("old_grade", "旧分级", "input", false),
                def("contract_no", "合同 编号", "input", false));
        MockHttpServletResponse response = givenResponseContext();

        normalize(map("old_grade", "ZZZ", "contract_no", "NNN"), Map.of());

        String raw = response.getHeader("X-Ext-Field-Ignored");
        assertNotNull(raw);
        assertFalse(raw.contains("+"), "空格被编成了 '+'，前端 decodeURIComponent 还原不出来：" + raw);
        assertFalse(raw.chars().anyMatch(c -> c > 127), "头值里有非 ASCII 字符，发出去会被毁掉：" + raw);
        assertEquals(List.of("旧分级", "合同 编号"), ignoredLabels(response));
    }

    @Test
    @DisplayName("能编辑的字段一律不报：它的值确实存下来了，报一句反而是噪音")
    void usableFieldsAreNeverReported() {
        QlzgFieldDefDO detailOnly = def("grade", "分级", "input", true);
        // scene=DETAIL 的那一种「只读」在主循环里是照常归一化的：显式给了值就以它为准，谈不上丢弃
        detailOnly.setScene(QlzgFieldSceneEnum.DETAIL.getScene());
        givenDefs(def("note", "备注", "input", true), detailOnly);
        MockHttpServletResponse response = givenResponseContext();

        Map<String, Object> result = normalize(map("note", "新备注", "grade", "AAA"),
                map("note", "旧备注", "grade", "OLD"));

        assertEquals("新备注", result.get("note"));
        assertEquals("AAA", result.get("grade"));
        assertNull(response.getHeader("X-Ext-Field-Ignored"));
    }

    @Test
    @DisplayName("🔴 没有请求上下文（Excel 导入的异步线程、定时任务）：只打 WARN，绝不抛")
    void missingRequestContextIsNotFatal() {
        givenDefs(def("old_grade", "旧分级", "input", false));
        // 刻意【不】装请求上下文：RequestContextHolder 在这个线程上是空的

        Map<String, Object> result = normalize(map("old_grade", "ZZZ"), map("old_grade", "A"));

        assertEquals(map("old_grade", "A"), result);
    }

    @Test
    @DisplayName("🔴 带回来的值【不】重新归一化：定义后来变严了也不能让宿主保存不了")
    void carriedOverValueIsNotReNormalized() {
        QlzgFieldDefDO disabled = def("old_grade", "旧分级", "select", false);
        // 机构后来把选项清单改短了，库里那个 "OLD" 现在已经不在清单里
        disabled.setOptionsJson("{\"options\":[{\"value\":\"A\",\"label\":\"甲\"}]}");
        givenDefs(disabled);

        Map<String, Object> result = normalize(Map.of(), map("old_grade", "OLD"));

        assertEquals("OLD", result.get("old_grade"));
    }

    @Test
    @DisplayName("库里没有定义的键也带过来：看不懂一个键不等于可以删它")
    void unknownStoredKeyIsCarriedOverVerbatim() {
        givenDefs(def("note", "备注", "input", true));

        Map<String, Object> stored = map("hand_written", List.of(1, 2), "note", "旧备注");
        Map<String, Object> result = normalize(map("note", "新备注"), stored);

        assertEquals(List.of(1, 2), result.get("hand_written"));
    }

    @Test
    @DisplayName("提交上来一个压根没有定义的键：仍然拒绝——这一支与停用字段不是一回事")
    void unknownSubmittedKeyIsStillRejected() {
        givenDefs(def("note", "备注", "input", true));

        assertServiceException(() -> normalize(map("nope", "x"), null),
                EXT_FIELD_KEY_UNKNOWN, "nope", ENTITY_LABEL);
    }

    @Test
    @DisplayName("🔴 停用 + 必填：不拦保存。字段都不渲染了，用户无从填起")
    void disabledRequiredFieldDoesNotBlockSave() {
        QlzgFieldDefDO disabled = def("old_grade", "旧分级", "input", false);
        disabled.setRequired(true);
        givenDefs(disabled, def("note", "备注", "input", true));

        Map<String, Object> result = normalize(map("note", "x"), map("old_grade", "A"));

        assertEquals(map("note", "x", "old_grade", "A"), result);
    }

    @Test
    @DisplayName("停用的字段在库里也没有值：不凭空造一个 key 出来")
    void disabledFieldWithoutStoredValueAddsNoKey() {
        givenDefs(def("note", "备注", "input", true), def("old_grade", "旧分级", "input", false));

        Map<String, Object> result = normalize(map("note", "x"), map("note", "旧"));

        assertEquals(map("note", "x"), result);
        assertFalse(result.containsKey("old_grade"));
    }

    @Test
    @DisplayName("🔴 key 顺序：启用的按定义的 sort，停用的插在自己那一位，没有定义的键排最后")
    void keyOrderFollowsDefinitionSortThenOrphans() {
        givenDefs(def("alpha", "甲", "input", true),
                def("beta", "乙", "input", false),
                def("gamma", "丙", "input", true));

        Map<String, Object> result = normalize(map("gamma", "g", "alpha", "a"),
                map("zz_orphan", "z", "beta", "b"));

        assertEquals(List.of("alpha", "gamma", "beta", "zz_orphan"), new ArrayList<>(result.keySet()));
    }

    @Test
    @DisplayName("🔴 跨字段规则只喂启用的那一份：停用字段的陈年值不该触发断言")
    void crossFieldRulesOnlySeeEnabledFields() {
        QlzgFieldDefDO live = def("start_date", "开始日期", "datePicker", true);
        live.setValidateJson("{\"id\":\"v1\",\"message\":\"开始日期不能晚于结束日期\"}");
        QlzgFieldDefDO dead = def("old_grade", "旧分级", "input", false);
        dead.setValidateJson("{\"id\":\"v2\",\"message\":\"这一条永远不该被求值\"}");
        givenDefs(live, dead);
        FormValidationGuard.ValidationResult passed = new FormValidationGuard.ValidationResult();
        when(validationGuard.validate(isNull(), anyString(), anyMap())).thenReturn(passed);

        normalize(map("start_date", "2026-10-31"), map("old_grade", "A"));

        verify(validationGuard, times(1)).validate(isNull(), anyString(), anyMap());
    }

    @Test
    @DisplayName("跨字段规则不通过：报 FIELD_DEF_VALIDATE_FAILED，并带上字段的显示名")
    void crossFieldRuleFailureIsReported() {
        QlzgFieldDefDO live = def("start_date", "开始日期", "datePicker", true);
        live.setValidateJson("{\"id\":\"v1\",\"message\":\"开始日期不能晚于结束日期\"}");
        givenDefs(live);
        FormValidationGuard.ValidationResult failed = new FormValidationGuard.ValidationResult();
        failed.addError("开始日期不能晚于结束日期");
        when(validationGuard.validate(isNull(), anyString(), anyMap())).thenReturn(failed);

        assertServiceException(() -> normalize(map("start_date", "2026-10-31"), null),
                FIELD_DEF_VALIDATE_FAILED, "开始日期", "开始日期不能晚于结束日期");
    }

    // ==================== 必填与「没填」 ====================

    @Test
    @DisplayName("必填项没填：报 FIELD_DEF_REQUIRED_MISSING，文案用显示名不用 field_key")
    void requiredFieldMissingOnFormThrows() {
        QlzgFieldDefDO required = def("inner_risk_level", "内部风险等级", "select", true);
        required.setRequired(true);
        givenDefs(required);

        assertServiceException(() -> normalize(Map.of(), null),
                FIELD_DEF_REQUIRED_MISSING, "内部风险等级");
    }

    @Test
    @DisplayName("🔴 必填 + 只在详情显示：不拦。这一栏在表单里压根不渲染")
    void requiredButDetailOnlyFieldDoesNotThrow() {
        QlzgFieldDefDO detailOnly = def("archive_no", "归档号", "input", true);
        detailOnly.setRequired(true);
        detailOnly.setScene(QlzgFieldSceneEnum.DETAIL.getScene());
        givenDefs(detailOnly);

        assertEquals(Map.of(), normalize(Map.of(), null));
    }

    @Test
    @DisplayName("scene=BOTH 的必填项照拦：covers(FORM) 对 BOTH 也成立")
    void requiredBothSceneFieldThrows() {
        QlzgFieldDefDO required = def("note", "备注", "input", true);
        required.setRequired(true);
        required.setScene(QlzgFieldSceneEnum.BOTH.getScene());
        givenDefs(required);

        assertServiceException(() -> normalize(Map.of(), null), FIELD_DEF_REQUIRED_MISSING, "备注");
    }

    @Test
    @DisplayName("🔴 必填项的判定排在「多了一个键」之前：前者用户能改，后者多半是前端的问题")
    void requiredCheckRunsBeforeUnknownKeyCheck() {
        QlzgFieldDefDO required = def("note", "备注", "input", true);
        required.setRequired(true);
        givenDefs(required);

        assertServiceException(() -> normalize(map("nope", "x"), null),
                FIELD_DEF_REQUIRED_MISSING, "备注");
    }

    @Test
    @DisplayName("ext 传 null：得到空 Map 而不是 null——调用方靠这个区分「没填」与「本次不动这一列」")
    void nullRawYieldsEmptyMapNotNull() {
        givenDefs(def("note", "备注", "input", true));

        Map<String, Object> result = normalize(null, null);

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    // ==================== 单值归一化 ====================

    @Test
    @DisplayName("文本：两端空白去掉；整数按字面转成字符串")
    void stringIsTrimmedAndIntegerBecomesString() {
        givenDefs(def("note", "备注", "input", true), def("code", "编号", "input", true));

        Map<String, Object> result = normalize(map("note", "  你好  ", "code", 2026), null);

        assertEquals("你好", result.get("note"));
        assertEquals("2026", result.get("code"));
    }

    @Test
    @DisplayName("🔴 文本字段收到 Double：拒绝，不 toString——1.0E10 会原样出现在详情页与 Excel 里")
    void doubleIsRejectedForStringField() {
        givenDefs(def("code", "编号", "input", true));

        assertServiceException(() -> normalize(map("code", 1.0E10), null),
                EXT_FIELD_VALUE_INVALID, "编号（code）", "要的是文本，收到的是 数字 1.0E10");
    }

    @Test
    @DisplayName("🔴 超过 Excel 单元格硬上限：写入时就拦，而不是等几个月后那次导出炸掉")
    void stringLongerThanExcelCellLimitIsRejected() {
        givenDefs(def("note", "备注", "input", true));
        String tooLong = "x".repeat(VALUE_MAX_LENGTH + 1);

        assertServiceException(() -> normalize(map("note", tooLong), null),
                EXT_FIELD_VALUE_INVALID, "备注（note）",
                "长度 " + (VALUE_MAX_LENGTH + 1) + " 超过 " + VALUE_MAX_LENGTH
                        + " 个字符（Excel 单元格的硬上限），导出的时候会炸");
    }

    @Test
    @DisplayName("🔴 数字原样存、不做 setScale：替用户舍入等于凭空丢掉他填过的位数")
    void numberIsKeptWithoutRescaling() {
        givenDefs(def("amount", "金额", "inputNumber", true), def("ratio", "比率", "inputNumber", true));

        Map<String, Object> result = normalize(
                map("amount", new BigDecimal("1.2300"), "ratio", "12.50"), null);

        assertEquals("1.2300", ((BigDecimal) result.get("amount")).toPlainString());
        assertInstanceOf(BigDecimal.class, result.get("ratio"));
        assertEquals("12.50", ((BigDecimal) result.get("ratio")).toPlainString());
    }

    @Test
    @DisplayName("🔴 开关只认真布尔值：字符串 \"true\" / \"1\" 一律拒绝")
    void booleanRejectsStringTrueAndOne() {
        givenDefs(def("is_urgent", "加急", "switch", true));

        assertEquals(map("is_urgent", true), normalize(map("is_urgent", true), null));
        assertServiceException(() -> normalize(map("is_urgent", "true"), null),
                EXT_FIELD_VALUE_INVALID, "加急（is_urgent）", "要的是布尔值，收到的是 String：true");
        assertServiceException(() -> normalize(map("is_urgent", "1"), null),
                EXT_FIELD_VALUE_INVALID, "加急（is_urgent）", "要的是布尔值，收到的是 String：1");
    }

    @Test
    @DisplayName("🔴 日期只验合法性、原样存：空格分隔的日期时间是 Element Plus 的常规写法")
    void dateTextIsStoredVerbatim() {
        givenDefs(def("visit_date", "勘查日期", "datePicker", true));

        Map<String, Object> result = normalize(
                map("visit_date", "  2026-10-31 14:30:00  "), null);

        // 压成 yyyy-MM-dd 会把机构声明过的精度悄悄丢掉，表现是「填了 14:30、详情页显示 00:00」
        assertEquals("2026-10-31 14:30:00", result.get("visit_date"));
        assertEquals("2026-10-31", normalize(map("visit_date", "2026-10-31"), null).get("visit_date"));
    }

    @Test
    @DisplayName("日期认不出的形状：拒绝，并把原文印给用户（截断到 40 字）")
    void illegalDateIsRejected() {
        givenDefs(def("visit_date", "勘查日期", "datePicker", true));

        assertServiceException(() -> normalize(map("visit_date", "2026-13-45"), null),
                EXT_FIELD_VALUE_INVALID, "勘查日期（visit_date）", "「2026-13-45」不是合法日期");
        assertServiceException(() -> normalize(map("visit_date", LocalDate.of(2026, 1, 2)), null),
                EXT_FIELD_VALUE_INVALID, "勘查日期（visit_date）",
                "要的是日期，收到的是 LocalDate：2026-01-02");
    }

    @Test
    @DisplayName("🔴 多选存的是原生 JSON 数组，不拼成逗号串——拼串会得到「存 3 项、读回来 1 项」")
    void arrayIsStoredAsNativeArrayNotCommaJoined() {
        givenDefs(def("tags", "标签", "checkbox", true));

        Map<String, Object> result = normalize(map("tags", List.of(" A ", "B")), null);

        assertInstanceOf(List.class, result.get("tags"));
        assertEquals(List.of("A", "B"), result.get("tags"));
    }

    @Test
    @DisplayName("多选里的空项与嵌套数组都拒绝：嵌套意味着控件配成了子表，而子表在定义层就被拦掉了")
    void arrayRejectsAbsentElementAndNestedArray() {
        givenDefs(def("tags", "标签", "checkbox", true));

        assertServiceException(() -> normalize(map("tags", List.of("A", "")), null),
                EXT_FIELD_VALUE_INVALID, "标签（tags）", "多选里有一项是空的");
        assertServiceException(() -> normalize(map("tags", List.of("A", List.of("B"))), null),
                EXT_FIELD_VALUE_INVALID, "标签（tags）",
                "多选里不能再嵌套一个数组（那要用低代码表单的子表）");
    }

    @Test
    @DisplayName("控件从契约里消失了（回滚过、定义还在库里）：拒绝写入，不存一个没人认得形状的值")
    void widgetMissingFromContractIsRejected() {
        givenDefs(def("legacy", "遗留字段", "noSuchWidget", true));

        assertServiceException(() -> normalize(map("legacy", "x"), null),
                EXT_FIELD_WIDGET_NOT_STORABLE, "noSuchWidget", "控件契约里已经没有这个类型");
    }

    // ==================== 可选值 ====================

    @Test
    @DisplayName("值不在声明过的可选值里：拒绝")
    void valueOutsideDeclaredOptionsIsRejected() {
        QlzgFieldDefDO select = def("grade", "分级", "select", true);
        select.setOptionsJson("{\"options\":[{\"value\":\"A\",\"label\":\"甲\"},{\"value\":\"B\",\"label\":\"乙\"}]}");
        givenDefs(select);

        assertEquals("A", normalize(map("grade", "A"), null).get("grade"));
        assertInvalid(() -> normalize(map("grade", "C"), null), "分级（grade）", "「C」不在可选值里");
    }

    @Test
    @DisplayName("🔴 级联的二级选项也算声明过：只收顶层会让任何二级值都被判成「不在可选值里」")
    void nestedOptionValueIsAccepted() {
        QlzgFieldDefDO cascader = def("region", "所在区域", "cascader", true);
        cascader.setOptionsJson("""
                {"options":[{"value":"ZJ","label":"浙江","children":[
                    {"value":"HZ","label":"杭州"},{"value":"NB","label":"宁波"}]}]}""");
        givenDefs(cascader);

        assertEquals(List.of("ZJ", "HZ"), normalize(map("region", List.of("ZJ", "HZ")), null).get("region"));
    }

    @Test
    @DisplayName("🔴 声明里一个 value 都收不到：跳过这项检查——那是字典/接口来源的正常形状")
    void fieldWithoutDeclaredOptionsSkipsTheCheck() {
        QlzgFieldDefDO dictSourced = def("grade", "分级", "select", true);
        dictSourced.setOptionsJson("{\"props\":{\"dictSource\":{\"dictType\":\"customer_level\"}}}");
        givenDefs(dictSourced);

        // 此时若在写入时去查一次远程源，「保存一个项目」就会因为
        // 「字典服务那一刻不可用」而失败 —— 代价远大于放过一个不在清单里的码
        assertEquals("WHATEVER", normalize(map("grade", "WHATEVER"), null).get("grade"));
    }

    // ==================== 只读的 stored 不参与校验 ====================

    @Test
    @DisplayName("stored 里停用的值不经过必填判定，也不经过类型判定：它是只读的")
    void storedValueBypassesEveryCheck() {
        QlzgFieldDefDO disabled = def("old_amount", "旧金额", "inputNumber", false);
        disabled.setRequired(true);
        givenDefs(disabled);

        // 库里那一份是字符串（早年手工写的），既不是 Number 也不是必填判定能拦的形状
        Map<String, Object> result = normalize(Map.of(), map("old_amount", "不是数字"));

        assertEquals("不是数字", result.get("old_amount"));
    }

    @Test
    @DisplayName("stored 传 null 与传空 Map 等价：新增宿主时那一列还是 NULL")
    void nullStoredBehavesLikeEmpty() {
        givenDefs(def("note", "备注", "input", true), def("old_grade", "旧分级", "input", false));

        assertEquals(map("note", "x"), normalize(map("note", "x"), null));
        assertEquals(map("note", "x"), normalize(map("note", "x"), Map.of()));
    }

    @Test
    @DisplayName("一个值都没填、库里也没有只读的部分：得到空 Map，调用方据此把 ext_json 写成 {}")
    void everythingEmptyYieldsEmptyMap() {
        givenDefs(def("note", "备注", "input", true));

        Map<String, Object> result = normalize(map("note", "   "), null);

        assertTrue(result.isEmpty());
    }

    // ==================== 契约自身的形状 ====================

    @Test
    @DisplayName("🔴 本类用到的每个控件类型都在契约里，且 valueType 与本类的分支预期一致")
    void contractShapesMatchTheSwitchBranches() {
        // 契约里改了某个控件的 valueType，上面那些用例的断言会跟着失效而不是继续假绿：
        // 这一条把「预期」写在一处，改契约时它是第一个红的
        assertEquals("string", widgetContractRegistry.get("input").getValueType());
        assertEquals("number", widgetContractRegistry.get("inputNumber").getValueType());
        assertEquals("boolean", widgetContractRegistry.get("switch").getValueType());
        assertEquals("date", widgetContractRegistry.get("datePicker").getValueType());
        assertEquals("array", widgetContractRegistry.get("checkbox").getValueType());
        assertEquals("array", widgetContractRegistry.get("cascader").getValueType());
        assertEquals("string", widgetContractRegistry.get("select").getValueType());
    }

    @Test
    @DisplayName("没有定义的宿主：任何非空 ext 都被拒绝，空 ext 得到空 Map")
    void hostWithoutAnyDefinition() {
        givenDefs();

        assertTrue(normalize(Map.of(), null).isEmpty());
        assertServiceException(() -> normalize(map("anything", 1), null),
                EXT_FIELD_KEY_UNKNOWN, "anything", ENTITY_LABEL);
    }

    @Test
    @DisplayName("verify 一次：归一化只查一次定义，不为每个字段各查一次")
    void definitionsAreFetchedOnce() {
        givenDefs(def("a", "甲", "input", true), def("b", "乙", "input", true),
                def("c", "丙", "input", true));

        normalize(map("a", "1", "b", "2", "c", "3"), null);

        verify(fieldDefService, times(1)).getFieldDefMap(ENTITY);
        verify(fieldDefService, times(0)).getEnabledFieldDefMap(any());
    }

}
