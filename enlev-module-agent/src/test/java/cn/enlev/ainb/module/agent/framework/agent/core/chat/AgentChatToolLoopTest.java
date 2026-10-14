package cn.enlev.ainb.module.agent.framework.agent.core.chat;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.agent.framework.agent.config.AgentLoopProperties;
import cn.enlev.ainb.module.agent.framework.agent.core.gateway.AgentExecutionContext;
import cn.enlev.ainb.module.agent.framework.agent.core.loop.AgentLoopPrompt;
import cn.enlev.ainb.module.agent.framework.agent.core.tool.AgentToolExecutor;
import cn.enlev.ainb.module.agent.framework.agent.core.tool.AgentToolRegistry;
import cn.enlev.ainb.module.agent.framework.agent.core.tool.RiskLevel;
import cn.enlev.ainb.module.agent.service.usage.AgentUsageLogService;
import cn.enlev.ainb.module.ai.api.model.AiModelApi;
import cn.enlev.ainb.module.ai.api.model.dto.AiChatReqDTO;
import cn.enlev.ainb.module.ai.api.model.dto.AiChatRespDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.module.agent.enums.ErrorCodeConstants.AGENT_CHAT_TOOL_LOOP_NOT_CONVERGED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AgentChatToolLoop} 的 ReAct 只读循环单测（增量12 / slice-3b 批次 B4b，0 token）
 *
 * <h3>钉死什么</h3>
 * 聊天工具循环是「选中带只读工具的 Agent 对话时，先查清现状再回答」的核心。它的全部风险都在<b>协议路由</b>与
 * <b>只读铁律</b>上，故这里把六件事各钉一刀：
 * <ol>
 *   <li>① 直接 answer：返回文本、记一条 TOOL_LOOP 计量、<b>不调任何工具</b>；persona/modelId 进请求</li>
 *   <li>② tool_calls→act→answer：只读工具经 {@link AgentToolExecutor} 真执行、进度回调上浮「正在调查：…」</li>
 *   <li>③ 写工具（<b>声明</b>风险级 {@code getDeclaredRisk().isRequireConfirm()==true}）：<b>绝不执行</b>，回灌拒绝让循环继续（运行期第二道只读闸）；
 *       ③-b 被 {@code agent_tool_override} 压成只读的写工具照样拦（D11）</li>
 *   <li>④ 未登记工具（registry 查不到）：<b>绝不执行</b>，回灌「工具不存在」</li>
 *   <li>⑤ 到 maxSteps 仍吐 tool_calls：fail-close 抛 {@code AGENT_CHAT_TOOL_LOOP_NOT_CONVERGED}（不静默截断）</li>
 *   <li>⑥ 连续输出无法解析的 JSON 超过 maxParseRetries：同样 fail-close 抛错（不无限打转）</li>
 * </ol>
 *
 * <p>纯 mock：{@code aiModelApi.chat} 喂<b>写死的干净 JSON</b>（平台无原生 function-calling，协议靠 JSON 约定），
 * {@code toolExecutor}/{@code toolRegistry}/{@code usageLogService} 全 mock，{@code loopPrompt} mock 掉 system prompt 渲染，
 * {@code loopProperties} 用 {@code @Spy} 真实例（好按需 setDefaultMaxSteps/setMaxParseRetries）。全程 0 真实 LLM 调用、0 DB。
 *
 * @author 走进新时代
 */
class AgentChatToolLoopTest extends BaseMockitoUnitTest {

    @InjectMocks
    private AgentChatToolLoop toolLoop;

    @Mock
    private AiModelApi aiModelApi;
    @Mock
    private AgentToolExecutor toolExecutor;
    @Mock
    private AgentToolRegistry toolRegistry;
    @Mock
    private AgentLoopPrompt loopPrompt;
    @Mock
    private AgentUsageLogService usageLogService;
    @Spy
    private AgentLoopProperties loopProperties = new AgentLoopProperties();

    private final AgentExecutionContext context = AgentExecutionContext.ofForTest(1L, 1L);

    @BeforeEach
    void setUp() {
        // 每个用例都会进 run() → 第一步就渲染 system prompt，故此 stub 必被使用（非 lenient 也不会误报）
        when(loopPrompt.buildSystemPrompt(any(), anyInt())).thenReturn("SYS_BASE");
    }

    private AiChatRespDTO resp(String content) {
        AiChatRespDTO r = new AiChatRespDTO();
        r.setContent(content);
        // 带 usage → recordUsage 走 PROVIDER 分支，不触发本地估算，计量断言更确定
        r.setUsage(AiChatRespDTO.Usage.of(10, 5, 15));
        return r;
    }

    /**
     * 🔴 桩一律桩 {@code getDeclaredRisk()}（<b>声明</b>值），不桩 {@code isRequireConfirm()}/{@code getRisk()}：
     * 运行期那道只读闸读的是声明值（见 {@code AgentChatToolLoop} 的 D11 注释），
     * STRICT_STUBS 下桩了不被读的方法会直接判失败。
     */
    private AgentToolRegistry.ToolDefinition readOnlyDef() {
        AgentToolRegistry.ToolDefinition def = mock(AgentToolRegistry.ToolDefinition.class);
        when(def.getDeclaredRisk()).thenReturn(RiskLevel.READ_ONLY);
        when(def.isTruncateResult()).thenReturn(false);
        return def;
    }

    private AgentToolRegistry.ToolDefinition writeDef() {
        AgentToolRegistry.ToolDefinition def = mock(AgentToolRegistry.ToolDefinition.class);
        when(def.getDeclaredRisk()).thenReturn(RiskLevel.IRREVERSIBLE);
        return def;
    }

    /**
     * 🔴 桩一个「被 {@code agent_tool_override} 压成只读的写工具」（D11 的形状）：
     * 声明 IRREVERSIBLE、生效 READ_ONLY 且 {@code isRequireConfirm()==false}。
     * 形状与 {@code AgentLoopGraphBuilderTest#stubWriteDowngradedByOverride} 一致。
     */
    private AgentToolRegistry.ToolDefinition writeDefDowngradedByOverride() {
        AgentToolRegistry.ToolDefinition def = mock(AgentToolRegistry.ToolDefinition.class);
        // lenient：这两个生效值<b>刻意桩上、却断言其从未被读</b>，而 STRICT_STUBS 会把「桩了没用」判成失败
        lenient().when(def.isRequireConfirm()).thenReturn(false);
        lenient().when(def.getRisk()).thenReturn(RiskLevel.READ_ONLY);
        when(def.getDeclaredRisk()).thenReturn(RiskLevel.IRREVERSIBLE);
        return def;
    }

    // ==================== ① 直接 answer ====================

    @Test
    @DisplayName("① 模型直接给 answer：返回文本、记一条 TOOL_LOOP、不调工具；persona/modelId 进请求")
    void run_immediateAnswer_returnsTextAndRecordsUsage() {
        when(aiModelApi.chat(any())).thenReturn(resp("{\"type\":\"answer\",\"text\":\"结论A\"}"));

        String answer = toolLoop.run(context, "有哪些接口", List.of("ro_tool"),
                7L, "你是接口助手", 100L, p -> {
                });

        assertEquals("结论A", answer);
        // 一轮 LLM 调用 → 一条计量
        verify(usageLogService, times(1)).record(any());
        // answer 路径不碰任何工具
        verify(toolExecutor, never()).execute(any(), any(), any());

        // persona 补进 system prompt、modelId 透传、显式给 maxTokens（不落到模型自身配置）
        ArgumentCaptor<AiChatReqDTO> captor = ArgumentCaptor.forClass(AiChatReqDTO.class);
        verify(aiModelApi).chat(captor.capture());
        AiChatReqDTO sent = captor.getValue();
        assertEquals(7L, sent.getModelId());
        assertTrue(sent.getSystemPrompt().contains("SYS_BASE"), "以 loop prompt 为底");
        assertTrue(sent.getSystemPrompt().contains("你是接口助手"), "persona 作为身份设定补进 system prompt");
        assertEquals(8000, sent.getMaxTokens().intValue(), "显式给 maxTokens，避免输出被截断误判为解析失败");
    }

    // ==================== ② tool_calls → act → answer ====================

    @Test
    @DisplayName("② tool_calls 后 answer：只读工具经执行器真执行、进度回调上浮「正在调查：…」、两轮各记一次计量、🔴 两轮共用同一个 taskKey")
    void run_toolCallsThenAnswer_executesReadOnlyToolAndReportsProgress() {
        when(aiModelApi.chat(any()))
                .thenReturn(resp("{\"type\":\"tool_calls\",\"calls\":[{\"tool\":\"ro_tool\",\"params\":{\"k\":\"v\"}}]}"))
                .thenReturn(resp("{\"type\":\"answer\",\"text\":\"查完了\"}"));
        // 🔴 先把 def mock 造好再喂给 thenReturn：readOnlyDef() 内部还要 when(...)，
        //    若直接写在 thenReturn(readOnlyDef()) 里，会在外层 stubbing 未完成时又起一个 stubbing → UnfinishedStubbing
        AgentToolRegistry.ToolDefinition roDef = readOnlyDef();
        when(toolRegistry.get("ro_tool")).thenReturn(roDef);
        when(toolExecutor.execute(any(), eq("ro_tool"), any())).thenReturn(Map.of("count", 3));

        List<String> progress = new ArrayList<>();
        String answer = toolLoop.run(context, "查一下", List.of("ro_tool"),
                null, null, 100L, progress::add);

        assertEquals("查完了", answer);
        // 只读工具经唯一收口的执行器执行（绝不直连实现）
        verify(toolExecutor).execute(any(), eq("ro_tool"), any());
        // 进度上浮（前端桥成 PLANNING 原地替换）
        assertEquals(List.of("正在调查：ro_tool"), progress);
        // 两轮 LLM 调用 → 两条 TOOL_LOOP 计量
        ArgumentCaptor<AiChatReqDTO> rounds = ArgumentCaptor.forClass(AiChatReqDTO.class);
        verify(aiModelApi, times(2)).chat(rounds.capture());
        verify(usageLogService, times(2)).record(any());

        // 🔴 一次 run = 一个任务：两轮必须带**同一个** taskKey（裁定 R-01 / 缺陷 D4-28）。
        //    这条守的失效形态是**静默的**：把 AgentTaskKeys.newToolLoopRun 从入口挪进 while 里，
        //    每轮各取一个新键 ⟹ 粘滞一次都不生效、不报错、别的断言全绿，
        //    而第 N 轮额度耗尽被换掉的模型和第 N+1 轮接着推理的模型就不是同一个了。
        List<AiChatReqDTO> sent = rounds.getAllValues();
        assertNotNull(sent.get(0).getTaskKey(), "taskKey 必须非空，空 = 不做粘滞");
        assertEquals(sent.get(0).getTaskKey(), sent.get(1).getTaskKey(), "同一次 run 的两轮必须共用一个 taskKey");
        assertTrue(sent.get(0).getTaskKey().startsWith("TOOLLOOP:100:"),
                "键形如 TOOLLOOP:<conversationId>:<uuid>，conversationId 拼进去只为日志可检索");
    }

    // ==================== ③ 写工具：绝不执行 ====================

    @Test
    @DisplayName("③ 模型点名写工具（requireConfirm）：运行期第二道闸拦住、绝不执行，回灌拒绝让循环继续到 answer")
    void run_writeToolRejected_notExecuted() {
        when(aiModelApi.chat(any()))
                .thenReturn(resp("{\"type\":\"tool_calls\",\"calls\":[{\"tool\":\"write_tool\",\"params\":{}}]}"))
                .thenReturn(resp("{\"type\":\"answer\",\"text\":\"改用只读工具\"}"));
        AgentToolRegistry.ToolDefinition writeToolDef = writeDef();
        when(toolRegistry.get("write_tool")).thenReturn(writeToolDef);

        String answer = toolLoop.run(context, "帮我建表", List.of("write_tool"),
                null, null, 100L, p -> {
                });

        assertEquals("改用只读工具", answer);
        // 🔴 写工具一律不自动执行（聊天循环无人工确认）
        verify(toolExecutor, never()).execute(any(), any(), any());
    }

    /**
     * 🔴 ③-b（P0-1 / D11）：被 {@code agent_tool_override} 压成只读的写工具，运行期这道闸照样必须拦。
     *
     * <p>这条比 ③ 要紧得多。③ 拦的是「明摆着的写工具」，谁都拦得住；
     * 本条拦的是<b>一行数据就能改判</b>的那条路 —— 而聊天工具循环是<b>无人值守</b>的，
     * 循环内没有 Plan 确认卡兜着，一旦放行，模型自己就把表建了。
     *
     * <p>{@code ToolOverride.risk} 的 javadoc 明写「允许低于声明值，产品决策」，
     * 界面上随时能点，且点完之后：界面上工具照样标着写操作、审计日志里也照样是写操作，
     * <b>只有准入判定被改写，故全程静默</b>。
     *
     * <p>发布期那道闸（{@code AgentDefServiceImpl#validateToolKeys}）在<b>发布那一刻</b>判，
     * 覆盖行是发布之后才写进去的也照样能改判 —— 所以两道都得读搬不动的声明值。
     *
     * <p><b>🔴 变异探针</b>：把 {@code AgentChatToolLoop} 里的 {@code getDeclaredRisk()} 改回
     * {@code isRequireConfirm()}，本用例必须变红，且红在 {@code verify(toolExecutor, never())} 那行
     * —— 即「写工具被真执行了」。改回去后 {@code lenient()} 那两个桩会被真读到，
     * 故 STRICT_STUBS 不会再报未使用，红的理由只剩这一个，不会混噪声。
     */
    @Test
    @DisplayName("③-b 🔴 被覆盖行压成只读的写工具：运行期闸照声明值拦，绝不执行（D11）")
    void run_writeToolDowngradedByOverride_notExecuted() {
        when(aiModelApi.chat(any()))
                .thenReturn(resp("{\"type\":\"tool_calls\",\"calls\":[{\"tool\":\"datamodel_create\",\"params\":{}}]}"))
                .thenReturn(resp("{\"type\":\"answer\",\"text\":\"改用只读工具\"}"));
        AgentToolRegistry.ToolDefinition downgraded = writeDefDowngradedByOverride();
        when(toolRegistry.get("datamodel_create")).thenReturn(downgraded);
        // 刻意桩上执行结果：若闸被绕过，这个桩会被真用到，断言就能明确指出「执行了」而不是「查不到」
        lenient().when(toolExecutor.execute(any(), eq("datamodel_create"), any())).thenReturn(Map.of("ok", true));

        String answer = toolLoop.run(context, "帮我建表", List.of("datamodel_create"),
                null, null, 100L, p -> {
                });

        assertEquals("改用只读工具", answer);
        verify(toolExecutor, never()).execute(any(), any(), any());
        // 🔴 只断言「没执行」还不够：碰巧没执行（比如不在 allowed 列表里被另一道判据挡了）
        //    与「因为读的是声明值才没执行」是两回事，后者才是这条红线保证的性质
        verify(downgraded, never()).getRisk();
        verify(downgraded, never()).isRequireConfirm();
    }

    // ==================== ④ 未登记工具：绝不执行 ====================

    @Test
    @DisplayName("④ 模型点名未登记工具（registry 查不到）：绝不执行，回灌「工具不存在」让循环继续")
    void run_unregisteredToolRejected_notExecuted() {
        when(aiModelApi.chat(any()))
                .thenReturn(resp("{\"type\":\"tool_calls\",\"calls\":[{\"tool\":\"ghost\",\"params\":{}}]}"))
                .thenReturn(resp("{\"type\":\"answer\",\"text\":\"没有该工具\"}"));
        when(toolRegistry.get("ghost")).thenReturn(null);

        String answer = toolLoop.run(context, "x", List.of("ro_tool"),
                null, null, 100L, p -> {
                });

        assertEquals("没有该工具", answer);
        verify(toolExecutor, never()).execute(any(), any(), any());
    }

    // ==================== ⑤ maxSteps 耗尽 → fail-close ====================

    @Test
    @DisplayName("⑤ 到 maxSteps 仍吐 tool_calls：fail-close 抛 NOT_CONVERGED，不静默截断成半截结果")
    void run_maxStepsExhausted_throwsNotConverged() {
        loopProperties.setDefaultMaxSteps(1);
        when(aiModelApi.chat(any()))
                .thenReturn(resp("{\"type\":\"tool_calls\",\"calls\":[{\"tool\":\"ro_tool\",\"params\":{}}]}"));
        AgentToolRegistry.ToolDefinition roDef = readOnlyDef();
        when(toolRegistry.get("ro_tool")).thenReturn(roDef);
        when(toolExecutor.execute(any(), eq("ro_tool"), any())).thenReturn("ok");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> toolLoop.run(context, "查", List.of("ro_tool"), null, null, 100L, p -> {
                }));

        assertEquals(AGENT_CHAT_TOOL_LOOP_NOT_CONVERGED.getCode(), ex.getCode());
    }

    // ==================== ⑥ 解析失败重试耗尽 → fail-close ====================

    @Test
    @DisplayName("⑥ 连续输出无法解析的 JSON 超过 maxParseRetries：fail-close 抛 NOT_CONVERGED，不无限回灌打转")
    void run_parseFailureRetriesExhausted_throwsNotConverged() {
        loopProperties.setMaxParseRetries(1);
        // 无 '{' → extractJsonObject 返回 null → 走「找不到 JSON」回灌分支，retries++
        when(aiModelApi.chat(any())).thenReturn(resp("我不知道该输出什么格式"));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> toolLoop.run(context, "x", List.of("ro_tool"), null, null, 100L, p -> {
                }));

        assertEquals(AGENT_CHAT_TOOL_LOOP_NOT_CONVERGED.getCode(), ex.getCode());
        // 格式问题不推进 step、也不该执行任何工具
        verify(toolExecutor, never()).execute(any(), any(), any());
    }

}
