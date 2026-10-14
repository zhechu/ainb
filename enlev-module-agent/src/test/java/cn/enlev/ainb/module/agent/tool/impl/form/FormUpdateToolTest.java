package cn.enlev.ainb.module.agent.tool.impl.form;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.agent.framework.agent.core.validate.AgentValidateResult;
import cn.enlev.ainb.module.agent.framework.agent.core.validate.FormClearGuard;
import cn.enlev.ainb.module.agent.framework.agent.core.validate.FormSchemaValidator;
import cn.enlev.ainb.module.infra.api.datamodel.DataModelApi;
import cn.enlev.ainb.module.infra.api.formdesign.FormDesignApi;
import cn.enlev.ainb.module.infra.api.formdesign.dto.FormDesignSaveReqDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static cn.enlev.ainb.module.agent.enums.ErrorCodeConstants.AGENT_TOOL_PARAM_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FormUpdateTool} 的单元测试
 *
 * <h3>🔴 本类钉的是同一件事的四面</h3>
 * <ol>
 *   <li><b>patch 认哪些键</b>，以及认了的键改不改得动。修复前（台账 D4-30）判据是
 *       {@code JSONUtil.parseObj(target).containsKey(key)}，而 Hutool 的 {@code parseObj(bean)}
 *       会把值为 null 的属性整个丢掉 ⟹「这一格现在是空的」被误报成「表单没有这一格」。
 *       后果不是「报个错」这么轻：模型拿到「remark 不是表单的有效字段」之后，
 *       会认定这个字段压根不存在，于是换个名字再猜、或者告诉用户「这个表单不支持备注」，
 *       而真实原因只是那一格恰好是 NULL —— 而 AI 用 {@code form_save_draft} 建的表单，
 *       有十格天生就是 NULL。所以这一面的<b>核心用例不是「某个字段能改」，
 *       而是一条遍历全部可改字段的不变量</b>（{@link #testEveryPatchableFieldCanBePatchedFromNull}）：
 *       只测 remark 的话，下一个「当前为 null 就改不动」的字段照样能溜过去，而且溜过去时测试是全绿的。</li>
 *   <li><b>{@code formFields} 是合并而不是整份替换</b>（台账 D4-31）。模型实际发的是
 *       <b>字段描述</b>（{@code widget}/{@code column}/{@code searchable}…），
 *       不是 form-create 的 rule；老代码按键覆盖之后：原有控件全没了、存进去的是描述符
 *       （没有 {@code type}，表单渲染不出来）、{@code searchable:true} 被整个忽略
 *       （用户要的查询条件没长出来）—— <b>三条都不报错，接口返回 {@code code=0}「表单已修改」</b>。
 *       用例直接取真实流程 def #570 冻在 DSL 里的那份参数，见
 *       {@link #testDescriptorPatchMergesInsteadOfReplacing}。</li>
 *   <li><b>合并语义不能把「删除」一起吞掉</b>。按 field 合并之后，「不写这个字段」从
 *       「删掉它」变成了「不动它」—— 若不给出 {@code remove:true} 这条显式出路，
 *       删字段的能力相对老行为就是<b>倒退</b>，而且倒退得静默无声。</li>
 *   <li><b>乐观锁基线（B4-4）由工具搬运，模型碰不到</b>。{@code version} 不在可改字段清单里，
 *       所以上面第 ① 面那条「遍历全部可改字段」的不变量与第 ⑤ 节那条
 *       「copy() 覆盖每一格可改字段」<b>都覆盖不到它</b> —— 两条都在清单里打转。
 *       漏了它的表现是「保存返回成功、改动也真落库了，但并发覆盖照样发生且不报错」：
 *       MyBatis-Plus 的拦截器读到 null 版本会<b>静默跳过</b>版本条件。
 *       所以这一面单独钉，见 {@link #testVersionIsNotPatchable} 起那四条。</li>
 * </ol>
 *
 * <p>⚠️ 反射调私有方法不是偷懒：{@code applyPatch} 与 {@code copy} 的行为<b>就是</b>本类的被测对象，
 * 而 {@code execute} 那条路上还压着两次 API 取回、clearGuard 对比与 schema 体检，
 * 把「键名判据」的失败与「安全网」的失败混在一个断言里，红的时候看不出是哪一层坏的。
 * 走 {@code execute} 的那些用例另外单独钉。
 *
 * @author 走进新时代
 */
public class FormUpdateToolTest extends BaseMockitoUnitTest {

    @InjectMocks
    private FormUpdateTool tool;

    @Mock
    private FormDesignApi formDesignApi;
    @Mock
    private FormClearGuard clearGuard;
    @Mock
    private FormSchemaValidator schemaValidator;
    @Mock
    private DataModelApi dataModelApi;

    /**
     * 转换工厂用<b>真实实例</b>，不 mock
     *
     * <p>🔴 rule 的形状（{@code type}/{@code _fc_id}/{@code _fc_drag_tag}）、查询项的
     * widget/operator 推断、落库映射的三格，正是本类断言的对象。mock 掉工厂等于
     * 把这些断言全部悬空、而测试照样全绿 —— 那恰好是 D4-31 得以存在的条件。
     * 工厂与工具<b>共用同一个 mock 的 schemaValidator / dataModelApi</b>：
     * 两边各挂一份桩的话，「控件名归一」在工厂里生效、在工具里不生效，看不出来。
     */
    private FormFieldFactory fieldFactory;

    private static final Long FORM_ID = 7L;

    @BeforeEach
    public void setUp() {
        lenient().when(schemaValidator.canonicalType(anyString())).thenAnswer(inv -> inv.getArgument(0));
        // 🔴 桩的是<b>三参</b>那一档：工具 ⑤ 那一步要把「本次新增的字段」点给校验器分档
        //    （新增按 error、存量按 warning）。mock 不会像真类那样从两参委托到三参，
        //    所以只桩两参的表现是十三条用例一起 NPE（validate 返回 null）——
        //    而 NPE 恰好是这里唯一能看出「生产改走了三参」的信号，别为了少一行把它改回 lenient 的两参
        lenient().when(schemaValidator.validate(any(), any(), any())).thenReturn(new AgentValidateResult());
        fieldFactory = new FormFieldFactory();
        setField(fieldFactory, "schemaValidator", schemaValidator);
        setField(fieldFactory, "dataModelApi", dataModelApi);
        setField(tool, "fieldFactory", fieldFactory);
        setField(tool, "schemaValidator", schemaValidator);
    }

    // ==================== ① 🔴 核心：当前为 null 的格子改不改得动 ====================

    @Test
    @DisplayName("🔴 不变量：可改字段清单里的每一格，在「当前是 null」时都改得动（D4-30 的真正判据）")
    public void testEveryPatchableFieldCanBePatchedFromNull() throws Exception {
        for (String field : patchableFields()) {
            // 刻意从一个「除了 id 全是 null」的基底起步：那正是修复前会被误判成「没有这一格」的形态
            FormDesignSaveReqDTO target = new FormDesignSaveReqDTO();
            target.setId(FORM_ID);
            Object value = sampleValueOf(field);

            invokeApplyPatch(target, Map.of(field, value));

            Object actual = readField(target, field);
            if ("formFields".equals(field)) {
                // 这一格走的是「按 field 合并 + 描述符归一」，不是原样塞进去，
                // 所以判据是「归一后的 rule 落地了」而不是「与传入值逐字相同」
                assertNotNull(actual, "formFields 没能被 patch 上去（它起始值是 null）");
                assertEquals(1, ((List<?>) actual).size());
                JSONObject rule = JSONUtil.parseObj(String.valueOf(((List<?>) actual).get(0)));
                assertEquals("f_formFields", rule.getStr("field"));
                assertEquals("input", rule.getStr("type"), "描述符没被归一成真 rule");
            } else {
                assertEquals(String.valueOf(value), String.valueOf(actual),
                        "字段 " + field + " 没能被 patch 上去（它起始值是 null）");
            }
        }
    }

    @Test
    @DisplayName("🔴 走真入口：给 AI 刚建的表单加一句备注，不再被回一句「remark 不是表单的有效字段」")
    public void testExecutePatchesCurrentlyNullField() {
        stubReads(FormUpdateToolTest::freshDraft);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", FORM_ID);
        params.put("patch", Map.of("remark", "设备台账，2026 年新建"));
        tool.execute(params);

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals("设备台账，2026 年新建", saved.getRemark());
    }

    // ==================== ② 认了的键，不该把别的弄丢 ====================

    @Test
    @DisplayName("🔴 读-合-写：只改 name 时，patch 里没提到的联动规则 / 打印模板 / 备注必须原样保留")
    public void testExecutePreservesUntouchedConfig() {
        stubReads(FormUpdateToolTest::configuredDraft);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", FORM_ID);
        params.put("patch", Map.of("name", "新名字"));
        Map<?, ?> resp = (Map<?, ?>) tool.execute(params);

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals("新名字", saved.getName());
        assertEquals("[{\"when\":\"x\"}]", saved.getLogicRules(), "patch 里没提到的联动规则被弄丢了");
        assertEquals("{\"tpl\":\"a4\"}", saved.getPrintTemplate(), "patch 里没提到的打印模板被弄丢了");
        assertEquals("原有备注", saved.getRemark());
        assertEquals(1, saved.getFormFields().size(), "patch 没提 formFields，控件不该被动过");
        // 🔴 这句提醒不能少：不说，AI 会告诉用户「改好了」，而用户去看还是旧的
        assertTrue(String.valueOf(resp.get("message")).contains("重新发布"), String.valueOf(resp));
    }

    // ==================== ③ 🔴 D4-31：formFields 按 field 合并，不是整份替换 ====================

    /**
     * 参数取自<b>真实流程 def #570 冻在 DSL 里的那一份</b>，不是编出来的形状
     *
     * <p>🔴 这条用例的每一项断言都对应老代码的一个静默失败面：
     * 控件数（老代码 2→1，丢数据）、{@code type}（老代码存的是描述符，渲染不出来）、
     * {@code _fc_id}（撞号会让两个控件互相覆盖）、{@code searchItems}（老代码一动不动，
     * 用户要的查询条件没长出来）、{@code fieldMapping}（少了它「填了、提交成功、值没落库」）。
     * 而这一切在老代码下接口返回的都是 {@code code=0}「表单已修改」。
     */
    @Test
    @DisplayName("🔴 模型发的真实形状（字段描述 + searchable:true）：控件不丢、存进去是真 rule、查询条件长出来")
    public void testDescriptorPatchMergesInsteadOfReplacing() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        // 逐字照抄 def #570 的 update_form 节点参数
        Map<String, Object> descriptor = new LinkedHashMap<>();
        descriptor.put("field", "competitor_price");
        descriptor.put("title", "竞对报价");
        descriptor.put("widget", "inputNumber");
        descriptor.put("column", "competitor_price");
        descriptor.put("jdbcType", "DECIMAL");
        descriptor.put("required", false);
        descriptor.put("searchable", true);
        descriptor.put("placeholder", "请输入竞争对手报价金额");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", FORM_ID);
        params.put("patch", Map.of("formFields", List.of(descriptor)));
        Map<?, ?> resp = (Map<?, ?>) tool.execute(params);

        FormDesignSaveReqDTO saved = captureSaved();

        // ① 原有 2 个控件一个都没丢，新字段排在后面
        assertEquals(3, saved.getFormFields().size(),
                "整份替换会把用户已有的控件弄丢：" + saved.getFormFields());
        assertEquals("customer_name", JSONUtil.parseObj(saved.getFormFields().get(0)).getStr("field"));
        assertEquals("visit_memo", JSONUtil.parseObj(saved.getFormFields().get(1)).getStr("field"));

        // ② 存进去的是 rule，不是描述符
        JSONObject added = JSONUtil.parseObj(saved.getFormFields().get(2));
        assertEquals("inputNumber", added.getStr("type"),
                "描述符没被归一成真 rule —— 表单能保存但渲染不出来");
        assertFalse(added.containsKey("widget"), "描述符的键漏进了 rule：" + added);
        assertFalse(added.containsKey("searchable"), "描述符的键漏进了 rule：" + added);
        assertEquals("id_ai0003", added.getStr("_fc_id"),
                "新控件必须续号；与既有控件撞号会让两个控件互相覆盖、界面上少一个");
        assertEquals("请输入竞争对手报价金额", added.getJSONObject("props").getStr("placeholder"));

        // ③ 🔴 查询条件长出来了 —— 这是用户真正要的东西
        JSONObject listConf = JSONUtil.parseObj(saved.getListConf());
        JSONArray searchItems = listConf.getJSONArray("searchItems");
        assertEquals(2, searchItems.size(), "searchable:true 被忽略了：" + searchItems);
        JSONObject item = searchItems.getJSONObject(1);
        assertEquals("competitor_price", item.getStr("field"));
        assertEquals("竞对报价", item.getStr("label"));
        // inputNumber → NUMBER_RANGE + BETWEEN，与前端 searchWidget.ts 的推断一致
        assertEquals("NUMBER_RANGE", item.getStr("widget"));
        assertEquals("BETWEEN", item.getStr("operator"));

        // ④ 列表列也补上了
        assertEquals(3, listConf.getJSONArray("columns").size());
        assertEquals("competitor_price",
                listConf.getJSONArray("columns").getJSONObject(2).getStr("field"));

        // ⑤ 落库映射补上了：少了它的表现是「填了、提交成功、值根本没进库」
        JSONObject mapping = JSONUtil.parseObj(saved.getTableBinding())
                .getJSONObject("fieldMapping").getJSONObject("competitor_price");
        assertNotNull(mapping, "新字段没有 fieldMapping，提交后不会落库");
        assertEquals("biz_visit", mapping.getStr("table"));
        assertEquals("competitor_price", mapping.getStr("column"));
        assertEquals("DECIMAL", mapping.getStr("jdbcType"));

        // ⑥ 🔴 实际改了什么必须回到模型手上，否则它只会说「改好了」
        assertEquals(List.of("competitor_price"), resp.get("fieldsAdded"), String.valueOf(resp));
        assertEquals(List.of("competitor_price"), resp.get("searchItemsAdded"),
                "查询项加了哪个必须报出来 —— 不报的话「加了但没落地」与「加了」在模型眼里一样：" + resp);
    }

    /**
     * 🔴 ⑤ 那一步必须把<b>本次新增的字段</b>点给校验器，这一对用例是同一件事的两半
     *
     * <p>校验器按「这一格是不是本次新写的」分档：新增按 error（拦下）、存量按 warning（提醒）。
     * 合并后的整份 formFields 里两种格子都有，所以分档的信息只能由本工具给 ——
     * 校验器拿到的是整份，它无从知道哪一格是刚写的。
     * <ul>
     *   <li>不点名（一律当存量）⟹ 用户说「加一个字典选择器字段」，工具报一句黄标就把它存进去了，
     *       而那一格是个点不开的下拉：本次自己造出来的缺陷没理由只是提醒；</li>
     *   <li>全点名（一律当新增）⟹ 一个先于本次请求就存在的缺陷，会把「把备注改成必填」这种
     *       毫不相干的请求整个挡掉，而用户看不懂为什么。</li>
     * </ul>
     * 只钉前一半的话，把 {@code outcome.added()} 换成「整份字段名」也能绿；反之亦然。
     */
    @Test
    @DisplayName("🔴 体检时点名本次新增的字段（它们按新建那一档判 error）")
    public void testValidateIsToldWhichFieldsThisPatchAdded() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields", List.of(Map.of(
                "field", "competitor_price", "title", "竞对报价", "widget", "inputNumber",
                "column", "competitor_price", "jdbcType", "DECIMAL")))));

        assertEquals(List.of("competitor_price"), List.copyOf(capturedNewFields()),
                "本次新增的字段没点给校验器 —— 它只能整份按存量判，本次造出来的空控件就只是被提醒一句");
    }

    /** 后一半：只是改了<b>存量</b>字段时，一个都不许点名（否则存量缺陷会挡掉这次无关的修改） */
    @Test
    @DisplayName("🔴 只改存量字段时不点名任何字段（存量按 warning 判，不拦无关的修改）")
    public void testValidateIsNotToldAboutFieldsItDidNotAdd() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name", "title", "客户")))));

        assertEquals(List.of(), List.copyOf(capturedNewFields()),
                "把存量字段也当成新增点名 ⟹ 一个先于本次请求就存在的缺陷会挡掉「改个标题」");
    }

    /** 抓出 ⑤ 那一步传给校验器的第三个入参（本次新增的字段名） */
    @SuppressWarnings("unchecked")
    private List<String> capturedNewFields() {
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(schemaValidator).validate(any(), any(), captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("给已有字段加查询条件：只写 field + searchable，控件本身一个属性都不动")
    public void testMakeExistingFieldSearchableKeepsEverythingElse() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "visit_memo", "searchable", true)))));

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals(2, saved.getFormFields().size(), "只是加个查询条件，控件数量不该变");
        JSONObject rule = JSONUtil.parseObj(saved.getFormFields().get(1));
        assertEquals("input", rule.getStr("type"), "没提 widget 就不该改控件类型");
        assertEquals("拜访备注", rule.getStr("title"), "没提 title 就不该改标题");
        assertFalse(rule.getBool("$required"), "没提 required 就不该把它抬成必填");
        // 🔴 _fc_id / name 必须留住：换掉等于让 form-create 把这一格当成新控件重建
        assertEquals("id_ai0002", rule.getStr("_fc_id"));
        assertEquals("ref_ai0002", rule.getStr("name"));

        JSONArray searchItems = JSONUtil.parseObj(saved.getListConf()).getJSONArray("searchItems");
        assertEquals(2, searchItems.size(), String.valueOf(searchItems));
        assertEquals("visit_memo", searchItems.getJSONObject(1).getStr("field"));
        assertEquals("TEXT", searchItems.getJSONObject(1).getStr("widget"));
        assertEquals("LIKE", searchItems.getJSONObject(1).getStr("operator"));
    }

    @Test
    @DisplayName("searchable:false 取消查询条件，而「不写 searchable」是别动我配好的 —— 两者必须分开")
    public void testSearchableFalseIsNotTheSameAsAbsent() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        // customer_name 本来就配了查询项；这里只改它的标题，不碰 searchable
        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name", "title", "客户")))));

        FormDesignSaveReqDTO saved = captureSaved();
        JSONArray searchItems = JSONUtil.parseObj(saved.getListConf()).getJSONArray("searchItems");
        assertEquals(1, searchItems.size(), "没提 searchable 就把已有查询项弄丢了：" + searchItems);
        assertEquals("customer_name", searchItems.getJSONObject(0).getStr("field"));
        assertEquals("TEXT", searchItems.getJSONObject(0).getStr("widget"),
                "重建查询项会把用户配好的 widget 打回默认值");
        // 标题改了，列表列的表头要跟着改，否则表单与列表两个名字
        assertEquals("客户", JSONUtil.parseObj(saved.getListConf())
                .getJSONArray("columns").getJSONObject(0).getStr("label"));
    }

    @Test
    @DisplayName("🔴 删字段要显式 remove:true，且控件 / 查询项 / 列表列 / 落库映射四处一起清")
    public void testRemoveFieldClearsAllFourPlaces() {
        stubReads(FormUpdateToolTest::searchablePairForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        Map<?, ?> resp = (Map<?, ?>) tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "visit_memo", "remove", true)))));

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals(1, saved.getFormFields().size());
        assertEquals("customer_name", JSONUtil.parseObj(saved.getFormFields().get(0)).getStr("field"));
        JSONObject listConf = JSONUtil.parseObj(saved.getListConf());
        assertEquals(1, listConf.getJSONArray("columns").size(), "列表列没跟着删 → 多一列永远空白");
        assertEquals(1, listConf.getJSONArray("searchItems").size(),
                "查询项没跟着删 → 查询区多一个查不动的框");
        assertEquals("customer_name", listConf.getJSONArray("searchItems").getJSONObject(0).getStr("field"));
        assertFalse(JSONUtil.parseObj(saved.getTableBinding()).getJSONObject("fieldMapping")
                        .containsKey("visit_memo"),
                "落库映射没跟着删 → 留着一个指向不存在控件的映射");
        assertEquals(List.of("visit_memo"), resp.get("fieldsRemoved"), String.valueOf(resp));
    }

    @Test
    @DisplayName("🔴 「不写这个字段」在合并语义下等于不改它 —— 所以空数组直接报错，不静默什么都不做")
    public void testEmptyFormFieldsIsRejected() {
        stubReads(FormUpdateToolTest::aiBuiltForm);

        ServiceException ex = assertThrows(ServiceException.class, () -> tool.execute(
                Map.of("id", FORM_ID, "patch", Map.of("formFields", List.of()))));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("remove"), "要给出路：" + ex.getMessage());
        verify(formDesignApi, never()).updateFormDesign(any());
    }

    @Test
    @DisplayName("🔴 新字段既没 widget 也没 type：报错并说清怎么写，不再 stringify 存进去")
    public void testNewFieldWithoutWidgetOrTypeIsRejected() {
        stubReads(FormUpdateToolTest::aiBuiltForm);

        ServiceException ex = assertThrows(ServiceException.class, () -> tool.execute(
                Map.of("id", FORM_ID, "patch", Map.of("formFields",
                        List.of(Map.of("field", "memo", "title", "备注"))))));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("widget"), ex.getMessage());
        assertTrue(ex.getMessage().contains("widget_contract_get"), "要给出路：" + ex.getMessage());
        verify(formDesignApi, never()).updateFormDesign(any());
    }

    @Test
    @DisplayName("同一个字段在 formFields 里写两遍：报错，不猜哪一遍算数")
    public void testDuplicateFieldIsRejected() {
        stubReads(FormUpdateToolTest::aiBuiltForm);

        ServiceException ex = assertThrows(ServiceException.class, () -> tool.execute(
                Map.of("id", FORM_ID, "patch", Map.of("formFields", List.of(
                        Map.of("field", "memo", "widget", "input", "title", "备注一"),
                        Map.of("field", "memo", "widget", "input", "title", "备注二"))))));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("两次"), ex.getMessage());
        verify(formDesignApi, never()).updateFormDesign(any());
    }

    @Test
    @DisplayName("🔴 就地修好旧版留下的「描述符冒充 rule」，连它当初要的查询条件一起补上")
    public void testRepairsLegacyDescriptorStoredAsRule() {
        stubReads(FormUpdateToolTest::legacyBrokenForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        // 这一轮只是想改个名字，但 formFields 里躺着一条旧版存坏的描述符
        Map<?, ?> resp = (Map<?, ?>) tool.execute(Map.of("id", FORM_ID, "patch", Map.of(
                "name", "销售报价单（已修）",
                "formFields", List.of(Map.of("field", "customer_name", "title", "客户")))));

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals(2, saved.getFormFields().size());
        JSONObject repaired = JSONUtil.parseObj(saved.getFormFields().get(1));
        assertEquals("inputNumber", repaired.getStr("type"), "没修成真 rule，表单还是渲染不出来");
        assertEquals("id_ai0002", repaired.getStr("_fc_id"));
        assertFalse(repaired.containsKey("widget"), "描述符的键还留在 rule 里：" + repaired);

        JSONArray searchItems = JSONUtil.parseObj(saved.getListConf()).getJSONArray("searchItems");
        assertEquals(2, searchItems.size(),
                "只修 rule 不补查询项的话，用户当初要的那个查询框还是没有：" + searchItems);
        assertEquals("competitor_price", searchItems.getJSONObject(1).getStr("field"));
        assertNotNull(JSONUtil.parseObj(saved.getTableBinding()).getJSONObject("fieldMapping")
                .getJSONObject("competitor_price"), "落库映射也得补上，否则填了不进库");
        assertTrue(String.valueOf(resp.get("repairedFields")).contains("competitor_price"),
                "修了什么必须报出来，否则没人知道这张表单此前是坏的：" + resp);
    }

    @Test
    @DisplayName("patch 自带 listConf 时以它为准，不再自动派生（两套来源不能互相盖）")
    public void testExplicitListConfWinsOverDerivation() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        Map<?, ?> resp = (Map<?, ?>) tool.execute(Map.of("id", FORM_ID, "patch", Map.of(
                "formFields", List.of(Map.of("field", "competitor_price", "widget", "inputNumber",
                        "title", "竞对报价", "jdbcType", "DECIMAL", "searchable", true)),
                "listConf", "{\"columns\":[],\"searchItems\":[]}")));

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals("{\"columns\":[],\"searchItems\":[]}", saved.getListConf(),
                "patch 明确给了 listConf，派生的那份不该盖上去");
        // aiBuiltForm() 原本 2 个控件 + 本次新增 competitor_price = 3。
        // 🔴 这句钉的是「两套来源不打架」的**另一半**：listConf 以 patch 为准，
        //    但 formFields 的合并照常做 —— 别为了「不派生」把控件也一起丢了
        assertEquals(3, saved.getFormFields().size(), "控件该加的还是要加");
        assertTrue(String.valueOf(resp.get("notes")).contains("listConf"),
                "没派生查询项这件事必须说出来，否则又是一次静默的「配了但没生效」：" + resp);
    }

    // ==================== ④ 认错的键，要说清能改哪些 ====================

    @Test
    @DisplayName("未知键报错，且报错里列出全部可改字段 —— 模型据此能自己改对，而不是换个名字接着猜")
    public void testUnknownPatchKeyListsEveryLegalOne() throws Exception {
        // "fields" 正是模型最可能凭空写出来的那个键：DTO 上没有它，字段结构叫 formFields
        FormDesignSaveReqDTO target = freshDraft();

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invokeApplyPatch(target, Map.of("fields", List.of())));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("fields"), ex.getMessage());
        for (String legal : patchableFields()) {
            assertTrue(ex.getMessage().contains(legal),
                    "报错里没列出可改字段 " + legal + "，模型看不到出路：" + ex.getMessage());
        }
    }

    @Test
    @DisplayName("id 不在可改字段里：它是「改哪一张表单」的选择器，不是可改的内容")
    public void testIdIsNotPatchable() throws Exception {
        FormDesignSaveReqDTO target = freshDraft();

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invokeApplyPatch(target, Map.of("id", 999)));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertEquals(FORM_ID, target.getId(), "id 被 patch 改掉了 —— 那就没人知道该信哪个 id");
    }

    // ==================== 🔴 B4-4：乐观锁基线 ====================

    /**
     * 这一段钉的是「{@code version} 由工具自己取回、原样带回，模型碰不到」
     *
     * <p>为什么值得单独一段：{@code version} 不在 {@code PATCHABLE_FIELDS} 里，
     * 所以上面那条「遍历全部可改字段」的不变量<b>覆盖不到它</b>，
     * 下面那条「copy() 必须覆盖每一格可改字段」也<b>覆盖不到它</b> ——
     * 两条都在可改字段清单里打转，而 version 恰恰是清单外的那一格。
     * 漏了它的表现是「保存返回成功、改动也真落库了，但并发覆盖照样发生且不报错」，
     * 也就是本项目最难查的那一类。
     */
    @Test
    @DisplayName("🔴 version 不在可改字段里，且在 NON_PATCHABLE_FIELDS 名单上 —— 它是基线不是内容")
    public void testVersionIsNotPatchable() throws Exception {
        Field field = FormUpdateTool.class.getDeclaredField("NON_PATCHABLE_FIELDS");
        field.setAccessible(true);
        Set<?> nonPatchable = (Set<?>) field.get(null);
        assertTrue(nonPatchable.contains("version"),
                "version 掉出名单的话，模型就能自己指定乐观锁基线 —— 那等于让它自己宣布「我读到的是最新的」");
        assertFalse(patchableFields().contains("version"), "两份名单不能同时收录它");

        FormDesignSaveReqDTO target = freshDraft();
        target.setVersion(5);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> invokeApplyPatch(target, Map.of("version", 999)));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertEquals(5, target.getVersion(), "version 被 patch 改掉了 —— 乐观锁从此形同没开");
    }

    @Test
    @DisplayName("🔴 copy() 必须把 version 一起搬过去 —— 它不在可改字段清单里，上面那条遍历测不到它")
    public void testCopyCarriesVersion() throws Exception {
        FormDesignSaveReqDTO from = freshDraft();
        from.setVersion(5);
        FormDesignSaveReqDTO to = new FormDesignSaveReqDTO();

        invokeCopy(from, to);

        assertEquals(5, to.getVersion(),
                "漏了这一行 ⟹ 回写的对象 version 为 null ⟹ MyBatis-Plus 的拦截器【静默跳过】版本条件，"
                        + "乐观锁等于没开，而且不报错");
    }

    @Test
    @DisplayName("🔴 走真入口：回写时带上的 version 必须就是这次读回来的那个")
    public void testExecuteSendsBackTheVersionItRead() {
        stubReads(() -> {
            FormDesignSaveReqDTO dto = freshDraft();
            dto.setVersion(5);
            return dto;
        });
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", FORM_ID);
        params.put("patch", Map.of("remark", "改一句备注"));
        tool.execute(params);

        assertEquals(5, captureSaved().getVersion(), "基线没带上，等于放弃了这次并发保护");
    }

    @Test
    @DisplayName("🔴 并发后写：版本冲突要原样抛出去，不能被包装成「参数不合法」")
    public void testConcurrentWriteVersionConflictPropagates() {
        // 场景：两个窗口（或一次 Plan 重放）同时改同一张表单，后写的那个手里的 version 已经过期。
        // infra 那边检查影响行数后抛的是它自己的错误码 —— 这里刻意<b>不</b>引用 infra 的
        // ErrorCodeConstants（跨模块只能经 api 包），用一个不可能与真实号段撞上的哨兵号码
        // 造一个同形的异常。断言的是「工具原样透传」，而不是「工具认识这个码」
        int conflictCode = 4_242_424;
        String conflictMessage = "这个表单在你编辑期间已被他人修改，你的修改没有保存";
        stubReads(FormUpdateToolTest::freshDraft);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());
        // ⚠️ updateFormDesign 返回 void，只能用 doThrow：when(...).thenThrow(...) 编译不过
        doThrow(new ServiceException(conflictCode, conflictMessage))
                .when(formDesignApi).updateFormDesign(any());

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("id", FORM_ID);
        params.put("patch", Map.of("remark", "后写的那一次"));
        ServiceException ex = assertThrows(ServiceException.class, () -> tool.execute(params));

        // 🔴 判据是「码与文案都没被改过」。被兜底 catch 转成 AGENT_TOOL_PARAM_INVALID 的话，
        //    模型读到的是「参数不合法」⟹ 它的结论是「我的 patch 写错了」⟹ 改个写法再试一遍 ⟹
        //    再撞一次冲突，无限循环；而真实情况是它该重新读一次表单
        assertEquals(conflictCode, ex.getCode(), "冲突被换码了，模型会以为是自己参数写错：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("已被他人修改"), ex.getMessage());
    }

    // ==================== ⑤ 两份派生清单不许与判据漂开 ====================

    @Test
    @DisplayName("🔴 copy() 必须覆盖每一格可改字段：漏一格的表现是「保存成功、但改动被静默丢掉」")
    public void testCopyCoversEveryPatchableField() throws Exception {
        FormDesignSaveReqDTO from = new FormDesignSaveReqDTO();
        for (String field : patchableFields()) {
            writeField(from, field, sampleValueOf(field));
        }
        FormDesignSaveReqDTO to = new FormDesignSaveReqDTO();

        invokeCopy(from, to);

        for (String field : patchableFields()) {
            assertEquals(String.valueOf(readField(from, field)), String.valueOf(readField(to, field)),
                    "copy() 漏了 " + field + " —— DTO 加了字段就要在 copy() 里跟着加一行，否则那一格会"
                            + "「patch 认它、报错也不报、保存也返回成功，改动却在这一步被丢掉」");
        }
    }

    @Test
    @DisplayName("paramsSchema 里那两份名单与判据同源，不是手敲的第二份")
    public void testParamsSchemaListsTheSameSingleSource() throws Exception {
        String schema = tool.paramsSchema();

        assertTrue(schema.contains(String.join("、", patchableFields())),
                "paramsSchema 没有原样列出可改字段清单 —— 它必须由同一份常量生成，"
                        + "否则文档说能改、工具说不是有效字段：\n" + schema);
        assertTrue(schema.contains(String.join("/", FormDesignSaveReqDTO.CLEARABLE_FIELDS)),
                "paramsSchema 没有原样列出可清空字段清单：\n" + schema);
        // 🔴 「改结构该走哪个工具」必须写在模型看得见的地方。实测 form_save_draft 对已存在的编码
        //    一律拒建，所以「重建一份来顺便改结构」这条看似合理的路是死的 —— 不写出来模型就会去试
        assertTrue(schema.contains("widget_contract_get"), schema);
        assertTrue(schema.contains("form_save_draft"), schema);
    }

    /**
     * 🔴 D4-31 的文案面：{@code searchable} / {@code searchItems} / {@code remove} 必须写在
     * 模型看得见的地方
     *
     * <p>缺陷的根因有一半在文案：老版 paramsSchema 全文<b>一次都没提</b>这三个词，
     * 于是模型照着 {@code form_save_draft} 的 {@code fields} 形状发了字段描述过来，
     * 而执行侧按键整份覆盖。执行侧修好了、文案不修，模型仍会去手拼 rule；
     * 只修文案不修执行侧，模型偶尔不遵从时照样丢数据 —— 所以这条与上面那几条一起钉。
     */
    @Test
    @DisplayName("🔴 paramsSchema 必须教会 searchable / searchItems / remove —— 老版这三个词零次出现")
    public void testParamsSchemaTeachesSearchAndRemove() {
        String schema = tool.paramsSchema();

        assertTrue(schema.contains("searchable"), schema);
        assertTrue(schema.contains("searchItems"), schema);
        assertTrue(schema.contains("remove"), schema);
        assertTrue(schema.contains("按 field 合并"),
                "必须说清 formFields 是合并而不是整份替换，否则模型会以为要把所有字段都列一遍：" + schema);
    }

    // ==================== 🔴 props.validateRules：给已有字段补格式校验 ====================

    /**
     * 「给这个字段加个身份证校验」是改表单最常见的要求之一，而修复前它<b>压根没有出路</b>：
     * {@code validateRules} 既不在 patch 认的键里、也不在合并逻辑里，
     * 模型只能整份重写 {@code formFields}（那会丢用户在设计器里配好的东西），
     * 或者告诉用户「这个表单不支持」。
     *
     * <p>这一节与 {@code FormSaveDraftToolTest} 里那节是同一件事的两面：
     * 新建走 {@code FormFieldFactory#toRule}、修改走 {@code FormUpdateTool#mergeRule}，
     * 两处共用 {@code FormFieldFactory.VALIDATE_RULES_KEY} 这一个字面量。
     * 🔴 各写一遍字符串的话，改名的表现是「新建的表单有校验、改出来的没有」，两侧都保存成功、都不报错。
     */
    @Test
    @DisplayName("🔴 给已有字段补格式校验：落进 props.validateRules，其余各格一格不动")
    public void testAddsValidateRulesIntoProps() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name",
                        "validateRules", List.of(Map.of("type", "BUILTIN", "patternKey", "ID_CARD")))))));

        FormDesignSaveReqDTO saved = captureSaved();
        assertEquals(2, saved.getFormFields().size(), "只是补一条校验，控件数量不该变");
        JSONObject rule = JSONUtil.parseObj(saved.getFormFields().get(0));
        JSONArray entries = rule.getJSONObject("props").getJSONArray("validateRules");
        // 先 assertNotNull 再断长度：落点漏了的时候，红出来的该是这句诊断而不是一个 NullPointer
        assertNotNull(entries, "校验没落进 props.validateRules：" + rule);
        assertEquals(1, entries.size(), "校验没落进 props.validateRules：" + rule);
        assertEquals("ID_CARD", entries.getJSONObject(0).getStr("patternKey"));
        // 🔴 不许挂到 rule 顶层 —— 那正是 NON_PASSTHROUGH_KEYS 收录它的理由：
        //    form-create 内核的 validate 是 async-validator 的规则数组，语义不同，挂上去两侧都不读
        assertFalse(rule.containsKey("validateRules"), "挂顶层等于改了个寂寞，而且不报错：" + rule);
        // 身份标识与没提到的各格必须留住
        assertEquals("id_ai0001", rule.getStr("_fc_id"), "换掉它 form-create 会把这格当新控件重建");
        assertEquals("客户名称", rule.getStr("title"), "没提 title 就不该改标题");
        assertEquals("input", rule.getStr("type"), "没提 widget 就不该改控件类型");
    }

    @Test
    @DisplayName("补校验时不许把 props 里用户配好的其它格弄丢 —— 整份替换 props 是不报错的")
    public void testValidateRulesMergeKeepsSiblingProps() {
        stubReads(FormUpdateToolTest::formWithPlaceholder);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name",
                        "validateRules", List.of(Map.of("type", "BUILTIN", "patternKey", "MOBILE")))))));

        JSONObject props = JSONUtil.parseObj(captureSaved().getFormFields().get(0)).getJSONObject("props");
        assertEquals("请输入客户名称", props.getStr("placeholder"),
                "placeholder 与 validateRules 同住 props，各写各的必须合并而不是互相覆盖：" + props);
        assertEquals("MOBILE", props.getJSONArray("validateRules").getJSONObject(0).getStr("patternKey"));
    }

    /**
     * 🔴 显式传 {@code []} / 传错形状，与「压根没提」必须是两件事
     *
     * <p>合并用的是 {@code containsKey} 而不是判非空：形状不对也要原样送到
     * {@code FormSchemaValidator} 面前去挨一句「该怎么写」，而不是在这一步静默变成「没改」——
     * 「没改」是不报错的，用户只会以为 AI 又没听懂，而模型也永远拿不到那条能自修正的信息。
     */
    @Test
    @DisplayName("🔴 形状不对的 validateRules 照样合并进去，交由体检报错，不静默变成「没改」")
    public void testWrongShapedValidateRulesStillReachesTheValidator() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name", "validateRules", "ID_CARD")))));

        JSONObject props = JSONUtil.parseObj(captureSaved().getFormFields().get(0)).getJSONObject("props");
        assertTrue(props.containsKey("validateRules"),
                "在这儿悄悄丢掉的话，模型永远得不到那句「该怎么写」：" + props);
        assertEquals("ID_CARD", props.getStr("validateRules"), "要原样透传，工具不猜也不改写");
    }

    @Test
    @DisplayName("🔴 paramsSchema 必须教会这条出路，并指向同一份键名目录而不是再印一遍")
    public void testParamsSchemaTeachesValidateRules() {
        String schema = tool.paramsSchema();

        assertTrue(schema.contains("validateRules"), schema);
        assertTrue(schema.contains("patternKey"), "不教键名的话模型只能凭记忆编：" + schema);
        assertTrue(schema.contains("props.validateRules"),
                "要说清落点，否则模型会去改 rule 顶层那个 validate：" + schema);
        // 🔴 目录只在 form_save_draft 那边渲染一份。这里印第二遍就是两份事实，
        //    漂了的表现是「照着 A 写、被 B 拒」，模型在两堵墙之间来回撞，每轮一次真实计费
        assertTrue(schema.contains("form_save_draft"),
                "跨引用必须点名那份目录在哪个工具上，否则模型找不到：" + schema);
    }

    // ==================== 🔴 选项来源：给已有下拉配字典 / 固定选项 ====================

    /**
     * 「给这个下拉配个字典」是改表单最常见的要求之一，而修复前它<b>半生效</b>：
     * patch 里的 {@code dictType} 只被拿去重建查询项（还得同时写 {@code searchable} 才走得到那儿），
     * rule 上压根不写 {@code props.dictSource} ⟹ 列表查询区有了下拉、表单里那一格照旧是空的，
     * 两侧都不报错，接口返回「表单已修改」。
     *
     * <p>与 {@code FormSaveDraftToolTest} 里那节是同一件事的两面：
     * 新建走 {@code FormFieldFactory#toRule}、修改走 {@code FormUpdateTool#mergeRule}，
     * 两条路共用 {@code FormFieldFactory#applyOptionSource} 这一份落点逻辑。
     */
    @Test
    @DisplayName("🔴 给已有下拉配字典：落进 props.dictSource，顶层静态选项被清空")
    public void testAddsDictSourceToAnExistingSelect() {
        stubReads(FormUpdateToolTest::formWithStaticOptions);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name", "dictType", "common_status")))));

        JSONObject rule = JSONUtil.parseObj(captureSaved().getFormFields().get(0));
        JSONObject source = rule.getJSONObject("props").getJSONObject(FormFieldFactory.DICT_SOURCE_KEY);
        assertNotNull(source, "字典没落进 props.dictSource：" + rule);
        assertEquals("common_status", source.getStr(FormFieldFactory.DICT_TYPE_KEY));
        assertEquals(FormFieldFactory.DICT_VALUE_TYPE, source.getStr("valueType"),
                "valueType 对不上的后果不是报错，而是字典选项匹配不上、下拉又是空的");
        // 🔴 不清空就是两种来源并存，而前端的优先级是「字典赢」——
        //    用户看到的下拉与他在设计器里手填的那份对不上，且没有任何一处解释这件事
        assertEquals(0, rule.getJSONArray(FormFieldFactory.OPTIONS_KEY).size(),
                "换成字典后顶层静态选项必须清空：" + rule);
        assertEquals("select", rule.getStr("type"), "没提 widget 就不该改控件类型");
        assertEquals("id_ai0001", rule.getStr("_fc_id"), "换掉它 form-create 会把这格当新控件重建");
    }

    @Test
    @DisplayName("🔴 反过来改回固定选项：dictSource 要被删掉，否则字典仍然赢、界面上是空的")
    public void testSwitchesDictBackToStaticOptions() {
        stubReads(FormUpdateToolTest::formWithDictSource);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name",
                        "options", List.of(Map.of("label", "重点客户", "value", "key")))))));

        JSONObject rule = JSONUtil.parseObj(captureSaved().getFormFields().get(0));
        assertFalse(rule.getJSONObject("props").containsKey(FormFieldFactory.DICT_SOURCE_KEY),
                "字典来源没被清掉，前端仍按字典取、下拉是空的：" + rule);
        JSONArray options = rule.getJSONArray(FormFieldFactory.OPTIONS_KEY);
        assertNotNull(options, "固定选项没落进 rule 顶层：" + rule);
        assertEquals(1, options.size(), "" + rule);
        assertEquals("重点客户", options.getJSONObject(0).getStr("label"));
    }

    /**
     * 🔴 判「是不是选项类控件」必须用<b>合并后</b>的类型
     *
     * <p>用 {@code current.getStr("type")}（合并前的旧值）的话，「把一个文本框改成下拉、
     * 顺便给它配上选项」这一次调用会跳过整段选项来源逻辑 —— 控件类型改成了 select、
     * 选项一个没写，而保存成功。那正是本节的缺陷换一副面孔重演。
     */
    @Test
    @DisplayName("🔴 patch 把文本框改成下拉时，同一次调用里给的选项照样落地")
    public void testWidgetSwitchToSelectStillAppliesOptionSource() {
        stubReads(FormUpdateToolTest::aiBuiltForm);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name", "widget", "select",
                        "options", List.of(Map.of("label", "甲公司", "value", "a"),
                                Map.of("label", "乙公司", "value", "b")))))));

        JSONObject rule = JSONUtil.parseObj(captureSaved().getFormFields().get(0));
        assertEquals("select", rule.getStr("type"));
        assertEquals("select", rule.getStr("_fc_drag_tag"), "拖拽标记要跟着控件类型一起改");
        assertEquals(2, rule.getJSONArray(FormFieldFactory.OPTIONS_KEY).size(),
                "改成下拉却没写进选项 ⟹ 界面上是个点开为空的下拉：" + rule);
    }

    /**
     * 🔴 写在<b>非</b>选项类控件上的选项来源是纯静默的：这两个键在 NON_PASSTHROUGH_KEYS 上
     * （不会被原样并进 rule），唯一的去处是查询项，而查询项那边也认不出来
     * （render 页要 {@code widget=SELECT} 且带 dictType 才渲染成下拉，input 推出来的是 TEXT）。
     * 所以这里必须开口 —— 判据与规划期那条（{@code WorkflowDslValidator} V29）同口径。
     */
    @Test
    @DisplayName("🔴 给文本框配字典：当场拒，并说清哪些控件才认这两个键")
    public void testOptionSourceOnNonOptionWidgetIsRejected() {
        stubReads(FormUpdateToolTest::aiBuiltForm);

        ServiceException ex = assertThrows(ServiceException.class, () -> tool.execute(
                Map.of("id", FORM_ID, "patch", Map.of("formFields",
                        List.of(Map.of("field", "customer_name", "dictType", "common_status"))))));

        assertEquals(AGENT_TOOL_PARAM_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("customer_name"), "要点名是哪个字段：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("input"), "要说清它现在是什么控件：" + ex.getMessage());
        assertTrue(ex.getMessage().contains(FormFieldFactory.optionWidgetCatalog()),
                "要给出路，且那份名单必须与判据同源：" + ex.getMessage());
        verify(formDesignApi, never()).updateFormDesign(any());
    }

    /**
     * 🔴 三态里的第三态：patch <b>没提</b>选项来源，就不许动它。
     *
     * <p>清空一个用户在设计器里配好的字典正是「悄悄改掉用户的东西」，而且不报错 ——
     * 这与 {@code required} / {@code searchable} 那两条同一条纪律。
     */
    @Test
    @DisplayName("patch 没提选项来源时，已有的字典来源一格不动")
    public void testPatchWithoutOptionKeysKeepsTheExistingSource() {
        stubReads(FormUpdateToolTest::formWithDictSource);
        when(clearGuard.restoreCleared(any(), any())).thenReturn(List.of());

        tool.execute(Map.of("id", FORM_ID, "patch", Map.of("formFields",
                List.of(Map.of("field", "customer_name", "title", "客户状态")))));

        JSONObject rule = JSONUtil.parseObj(captureSaved().getFormFields().get(0));
        assertEquals("客户状态", rule.getStr("title"));
        JSONObject source = rule.getJSONObject("props").getJSONObject(FormFieldFactory.DICT_SOURCE_KEY);
        assertNotNull(source, "只是改个标题，却把用户配好的字典弄丢了：" + rule);
        assertEquals("common_status", source.getStr(FormFieldFactory.DICT_TYPE_KEY));
    }

    @Test
    @DisplayName("🔴 paramsSchema 必须教会这条出路，且控件名单是渲染进来的、不是手敲的第二份")
    public void testParamsSchemaTeachesOptionSource() {
        String schema = tool.paramsSchema();

        assertTrue(schema.contains(FormFieldFactory.OPTIONS_KEY), schema);
        assertTrue(schema.contains(FormFieldFactory.DICT_TYPE_KEY), schema);
        assertTrue(schema.contains(FormFieldFactory.optionWidgetCatalog()),
                "控件名单必须由 optionWidgetCatalog() 渲染进来，手敲一份迟早与判据漂开：" + schema);
        assertTrue(schema.contains("没有建字典的工具"),
                "要说清为什么不能凭记忆编 dictType：" + schema);
        assertTrue(schema.contains("dictSource"),
                "要说清切换来源时工具会顺手清掉什么，否则模型不敢改：" + schema);
        assertTrue(schema.contains("form_save_draft"),
                "跨引用必须点名那份详细说明在哪个工具上：" + schema);
    }

    // ==================== 夹具 ====================

    /**
     * 一张「AI 刚用 form_save_draft 建出来」的表单
     *
     * <p>🔴 关键是那些 save_draft <b>从不设</b>的格子：category / logicRules / validateRules /
     * customButtons / detailTabs / printTemplate / extensionMode / formScript /
     * submitHookTimeoutAction / remark —— 它们在库里是 NULL，读回来就是 null 属性。
     * 修复前正是「属性为 null」被误判成「表单没有这个字段」。
     */
    private static FormDesignSaveReqDTO freshDraft() {
        FormDesignSaveReqDTO dto = new FormDesignSaveReqDTO();
        dto.setId(FORM_ID);
        dto.setName("设备台账");
        dto.setCode("biz_device");
        dto.setFormType(2);
        dto.setMainTable("biz_device");
        dto.setMainPk("id");
        dto.setFormFields(List.of("{\"type\":\"input\"}"));
        dto.setTableBinding("{}");
        dto.setListConf("{}");
        dto.setFormConf("{}");
        dto.setDataSourceConfigId(0L);
        dto.setSort(0);
        return dto;
    }

    /** 用户已经配过东西的表单：拿它验「只改一格时别把配好的弄丢」 */
    private static FormDesignSaveReqDTO configuredDraft() {
        FormDesignSaveReqDTO dto = freshDraft();
        dto.setLogicRules("[{\"when\":\"x\"}]");
        dto.setPrintTemplate("{\"tpl\":\"a4\"}");
        dto.setRemark("原有备注");
        return dto;
    }

    /**
     * 一张 form_save_draft 建出来、已配好列表设计的表单：
     * 2 个控件、1 个查询项（customer_name）、2 个列表列、2 个落库映射
     *
     * <p>形状与 {@link FormFieldFactory#toRule}/{@code buildListConf}/{@code buildListConf}
     * 的产出一致 —— 夹具要是与真实产出不像，测出来的就只是「夹具能过」。
     */
    private static FormDesignSaveReqDTO aiBuiltForm() {
        FormDesignSaveReqDTO dto = freshDraft();
        dto.setName("销售报价单");
        dto.setCode("biz_visit");
        dto.setMainTable("biz_visit");
        dto.setFormFields(List.of(
                rule("id_ai0001", "ref_ai0001", "input", "customer_name", "客户名称", true),
                rule("id_ai0002", "ref_ai0002", "input", "visit_memo", "拜访备注", false)));
        dto.setListConf("""
                {"columns":[{"field":"customer_name","label":"客户名称"},{"field":"visit_memo","label":"拜访备注"}],\
                "searchItems":[{"field":"customer_name","label":"客户名称","widget":"TEXT","operator":"LIKE"}],\
                "pagination":{"enabled":true,"pageSize":20},\
                "operationColumn":{"show":true,"label":"操作","width":160,\
                "buttons":["create","edit","detail","delete"]},"showIndexColumn":true}""");
        dto.setTableBinding("""
                {"mainTable":"biz_visit","mainPk":"id","pkStrategy":"SNOWFLAKE","fieldMapping":{\
                "customer_name":{"table":"biz_visit","column":"customer_name","jdbcType":"VARCHAR"},\
                "visit_memo":{"table":"biz_visit","column":"visit_memo","jdbcType":"VARCHAR"}}}""");
        return dto;
    }

    /**
     * {@link #aiBuiltForm()} 之上，用户在第一个控件的 {@code props} 里配过一格输入提示
     *
     * <p>为 {@code validateRules} 那条合并用例准备：它与 {@code placeholder} <b>同住 props</b>，
     * 所以「整份替换 props」这种写法在这里才会露出来 —— 而露出来的样子是
     * 「校验加上了、输入提示没了，接口照样返回成功」。
     */
    private static FormDesignSaveReqDTO formWithPlaceholder() {
        FormDesignSaveReqDTO dto = aiBuiltForm();
        JSONObject first = JSONUtil.parseObj(dto.getFormFields().get(0));
        first.getJSONObject("props").set("placeholder", "请输入客户名称");
        dto.setFormFields(List.of(first.toString(), dto.getFormFields().get(1)));
        return dto;
    }

    /**
     * 一张「第一个控件是下拉、选项是用户在设计器里手填的<b>静态</b>选项」的表单
     *
     * <p>为「改用字典」那条用例准备：静态选项落在 rule <b>顶层</b>，
     * 而字典落在 {@code props.dictSource} 且要把顶层清成空数组 —— 落点不同，
     * 所以「切换来源」不是覆盖一格，而是<b>写一处、清一处</b>，漏掉清的那半就是两种来源并存。
     */
    private static FormDesignSaveReqDTO formWithStaticOptions() {
        FormDesignSaveReqDTO dto = aiBuiltForm();
        JSONObject first = JSONUtil.parseObj(dto.getFormFields().get(0));
        first.set("type", "select");
        first.set("_fc_drag_tag", "select");
        first.set(FormFieldFactory.OPTIONS_KEY,
                JSONUtil.parseArray("[{\"label\":\"待处理\",\"value\":\"pending\"}]"));
        dto.setFormFields(List.of(first.toString(), dto.getFormFields().get(1)));
        return dto;
    }

    /**
     * 一张「第一个控件是下拉、选项来源是<b>字典</b>」的表单
     *
     * <p>形状取自库里的真实表单：{@code props.dictSource} 有值、顶层 {@code options} 是空数组
     * （前端 {@code stripResolvedOptions} 就是把派生来源的选项路径清空的）。
     */
    private static FormDesignSaveReqDTO formWithDictSource() {
        FormDesignSaveReqDTO dto = aiBuiltForm();
        JSONObject first = JSONUtil.parseObj(dto.getFormFields().get(0));
        first.set("type", "select");
        first.set("_fc_drag_tag", "select");
        first.getJSONObject("props").set(FormFieldFactory.DICT_SOURCE_KEY,
                new JSONObject().set(FormFieldFactory.DICT_TYPE_KEY, "common_status")
                        .set("valueType", FormFieldFactory.DICT_VALUE_TYPE));
        first.set(FormFieldFactory.OPTIONS_KEY, new JSONArray());
        dto.setFormFields(List.of(first.toString(), dto.getFormFields().get(1)));
        return dto;
    }

    /** 两个字段都配了查询项的表单：拿它验「删字段时查询项要跟着删」 */
    private static FormDesignSaveReqDTO searchablePairForm() {
        FormDesignSaveReqDTO dto = aiBuiltForm();
        dto.setListConf(dto.getListConf().replace(
                "\"searchItems\":[{\"field\":\"customer_name\",\"label\":\"客户名称\",\"widget\":\"TEXT\",\"operator\":\"LIKE\"}]",
                "\"searchItems\":[{\"field\":\"customer_name\",\"label\":\"客户名称\",\"widget\":\"TEXT\",\"operator\":\"LIKE\"},"
                        + "{\"field\":\"visit_memo\",\"label\":\"拜访备注\",\"widget\":\"TEXT\",\"operator\":\"LIKE\"}]"));
        return dto;
    }

    /**
     * 被旧版 form_update 弄坏过的表单：第 2 格存的是一条<b>描述符</b>而不是 rule
     *
     * <p>这就是 D4-31 留在库里的形状 —— 没有 {@code type}、没有 {@code _fc_id}，
     * 表单渲染不出来，而当初那次调用返回的是「表单已修改」。
     */
    private static FormDesignSaveReqDTO legacyBrokenForm() {
        FormDesignSaveReqDTO dto = aiBuiltForm();
        dto.setFormFields(List.of(
                rule("id_ai0001", "ref_ai0001", "input", "customer_name", "客户名称", true),
                "{\"field\":\"competitor_price\",\"title\":\"竞对报价\",\"widget\":\"inputNumber\","
                        + "\"column\":\"competitor_price\",\"jdbcType\":\"DECIMAL\",\"searchable\":true}"));
        return dto;
    }

    /** 一条 form-create rule，形状与 {@link FormFieldFactory#toRule} 的产出一致 */
    private static String rule(String fcId, String name, String type, String field,
                               String title, boolean required) {
        JSONObject rule = new JSONObject();
        rule.set("type", type);
        rule.set("field", field);
        rule.set("title", title);
        rule.set("$required", required);
        rule.set("_fc_id", fcId);
        rule.set("name", name);
        rule.set("_fc_drag_tag", type);
        rule.set("display", true);
        rule.set("hidden", false);
        rule.set("props", new JSONObject());
        return rule.toString();
    }

    /**
     * 让两次 {@code getFormDesignById} 各拿到一个<b>内容相同但不同实例</b>的 DTO
     *
     * <p>生产里就是这样的（{@code FormDesignApiImpl.toSaveReqDTO} 每次都 {@code BeanUtils.toBean}
     * 新分配一个），而 {@code execute} 的第 ④ 步正<b>依赖</b>这一点：clearGuard 是拿「改之前」
     * 与「改之后」两份对比来发现「不是有意清空、却变没了」的配置项的，两次拿到同一个实例的话
     * 对比恒等 ⟹ 那张安全网静默变成空操作。这里用工厂而不是 {@code thenReturn(同一个对象)}，
     * 就是为了不把那个前提在测试里悄悄破坏掉。
     */
    private void stubReads(Supplier<FormDesignSaveReqDTO> factory) {
        when(formDesignApi.getFormDesignById(FORM_ID)).thenAnswer(invocation -> factory.get());
    }

    private FormDesignSaveReqDTO captureSaved() {
        ArgumentCaptor<FormDesignSaveReqDTO> captor = ArgumentCaptor.forClass(FormDesignSaveReqDTO.class);
        verify(formDesignApi).updateFormDesign(captor.capture());
        return captor.getValue();
    }

    /**
     * 按字段类型给一个样本值
     *
     * <p>🔴 认不出来的类型<b>直接抛</b>，不跳过：跳过等于那一格没被测到，
     * 而测试仍然全绿 —— 与「手写清单漏一格」同型。
     *
     * <p>{@code formFields} 给的是<b>字段描述</b>而不是随便一个字符串：
     * 它是模型实际在发的形状（见 def #570），而「随便一个字符串」在合并语义下会被
     * {@code asFieldObject} 拒掉 —— 那会让这条遍历不变量测到「报错」而不是「改得动」。
     */
    private static Object sampleValueOf(String fieldName) throws Exception {
        Class<?> type = FormDesignSaveReqDTO.class.getDeclaredField(fieldName).getType();
        if (type == String.class) {
            return "v_" + fieldName;
        }
        if (type == Integer.class) {
            return 7;
        }
        if (type == Long.class) {
            return 99L;
        }
        if (List.class.isAssignableFrom(type)) {
            // DTO 上唯一的 List 就是 formFields
            return List.of(Map.of("field", "f_" + fieldName, "widget", "input", "title", "样本"));
        }
        throw new IllegalStateException("DTO 上出现了本测试没料到的字段类型：" + fieldName + " : " + type
                + "。请给它补一个样本值，别把这一格从遍历里跳过");
    }

    @SuppressWarnings("unchecked")
    private static List<String> patchableFields() throws Exception {
        Field field = FormUpdateTool.class.getDeclaredField("PATCHABLE_FIELDS");
        field.setAccessible(true);
        return (List<String>) field.get(null);
    }

    private static Object readField(FormDesignSaveReqDTO dto, String name) throws Exception {
        Field field = FormDesignSaveReqDTO.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(dto);
    }

    private static void writeField(FormDesignSaveReqDTO dto, String name, Object value) throws Exception {
        Field field = FormDesignSaveReqDTO.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(dto, value);
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("注入 " + name + " 失败 —— 字段被改名了？", ex);
        }
    }

    private void invokeApplyPatch(FormDesignSaveReqDTO target, Map<String, Object> patch) throws Exception {
        Method method = FormUpdateTool.class.getDeclaredMethod("applyPatch",
                FormDesignSaveReqDTO.class, Object.class);
        method.setAccessible(true);
        try {
            method.invoke(tool, target, patch);
        } catch (InvocationTargetException ex) {
            // 把工具真正抛出来的 ServiceException 原样透出去，否则断言拿到的是反射的包装异常
            if (ex.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw ex;
        }
    }

    private void invokeCopy(FormDesignSaveReqDTO from, FormDesignSaveReqDTO to) throws Exception {
        Method method = FormUpdateTool.class.getDeclaredMethod("copy",
                FormDesignSaveReqDTO.class, FormDesignSaveReqDTO.class);
        method.setAccessible(true);
        method.invoke(tool, from, to);
    }

}
