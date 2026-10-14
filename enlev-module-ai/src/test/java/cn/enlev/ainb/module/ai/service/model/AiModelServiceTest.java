package cn.enlev.ainb.module.ai.service.model;

import cn.enlev.ainb.framework.common.enums.CommonStatusEnum;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.ai.controller.admin.model.vo.model.AiModelTestRespVO;
import cn.enlev.ainb.module.ai.dal.dataobject.model.AiApiKeyDO;
import cn.enlev.ainb.module.ai.dal.dataobject.model.AiModelDO;
import cn.enlev.ainb.module.ai.dal.mysql.model.AiChatMapper;
import cn.enlev.ainb.module.ai.framework.ai.core.model.AiModelFactory;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

import static cn.enlev.ainb.module.ai.enums.ErrorCodeConstants.API_KEY_BLANK;
import static cn.enlev.ainb.module.ai.enums.ErrorCodeConstants.API_KEY_NOT_EXISTS;
import static cn.enlev.ainb.module.ai.enums.ErrorCodeConstants.MODEL_NOT_EXISTS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * {@link AiModelServiceImpl#testModel} 单测
 *
 * <p>覆盖五块语义：
 * <ol>
 *   <li><b>结论结构化</b>：调通回 success + 回复片段 + token 用量；失败回 success=false + 厂商原文</li>
 *   <li><b>原文逐字、不编病因</b>：厂商说什么就带回什么，分型只复用现成的
 *       {@link AiModelFailureReason}，本端点自己一个字都不加</li>
 *   <li><b>0 侵入生产链</b>：只调这一个模型一次，绝不切换候选、绝不触碰故障切换服务</li>
 *   <li><b>禁用也能测</b>：模型与密钥都是禁用态时照样发请求，状态当事实回显而不是当门槛</li>
 *   <li><b>参数与生产同口径</b>：enableThinking 不表态、maxTokens 压到 256、端点路由事实回显</li>
 * </ol>
 *
 * <p>🔴 全程<b>零厂商调用</b>：{@link ChatModel} 是 mock，口径与 {@code AiModelApiImplTest} 一致。
 * 本类测的是「测试路径自己怎么组装与汇报」，不是厂商行为 —— 后者只能靠真机验收。
 *
 * @author 走进新时代
 */
class AiModelServiceTest extends BaseMockitoUnitTest {

    @InjectMocks
    private AiModelServiceImpl modelService;

    @Mock
    private AiChatMapper modelMapper;
    @Mock
    private AiApiKeyService apiKeyService;
    @Mock
    private AiModelFactory modelFactory;
    /**
     * 🔴 变异探针
     *
     * <p>{@code AiModelServiceImpl} 现在<b>没有</b>这个依赖，{@code @InjectMocks} 会忽略它，
     * 于是下面每条 {@code verifyNoInteractions} 恒真 —— 这不是白写：它的靶子是「将来」。
     * 一旦有人把测试路径接到故障切换链上（{@code callWithFallback} 失败会 {@code recordFailure}
     * 给<b>生产链</b>上 60 秒冷却，一次测试就能把真模型拉黑），这个字段立刻被注入，
     * 每条探针同时变红。删掉它等于拆掉「0 侵入」这条设计取舍的唯一自动化判据。
     */
    @Mock
    private AiModelFailoverService failoverService;

    private static final Long MODEL_ID = 89L;
    private static final Long KEY_ID = 6L;
    private static final String PLATFORM_TONG_YI = "TongYi";
    private static final String API_KEY = "sk-test-0123456789";
    private static final Integer TYPE_CHAT = 1;

    /**
     * 厂商「端点选错」的原文
     *
     * <p>特征串 {@code url error, please check url！} 逐字取自 {@code AiUtils#TONG_YI_MULTI_MODELS}
     * 的 javadoc（那里记的是 2026-09-29 直连两个端点的实测结果：{@code qwen3.7-max} 仅
     * text-generation 通，打到 multimodal 就报这一句）。外层 {@code 400 - {...}} 的包装形态
     * 照 {@code AiModelFailureReason#QUOTA_MARKERS} javadoc 里那条现场 403 原文的样式。
     */
    private static final String URL_ERROR_BODY = "400 - {\"code\":\"InvalidParameter\","
            + "\"message\":\"url error, please check url！\"}";

    /**
     * 厂商「模型名不存在」的原文
     *
     * <p>{@code Model not exist} 是<b>确定性</b>配置错误：同一份配置重试必然同样失败。
     * 它原先落在 fail-open 的 TRANSIENT 档 ⟹ 60 秒冷却 ⟹ 风暴原样重演，
     * 现在由 {@link AiModelFailureReason#CONFIG} 接住（切换 + 30 分钟冷却 + 配置指纹可解锁）。
     * 本端点不替它编病因，只把原文带回来。
     */
    private static final String MODEL_NOT_EXIST_BODY = "404 - {\"code\":\"ModelNotFound\","
            + "\"message\":\"Model not exist\"}";

    /**
     * 厂商 403 额度耗尽响应体
     *
     * <p>🔴 与 {@code AiModelFailoverServiceTest#QUOTA_403_BODY} 逐字一致（那份取自现场后端日志）。
     * 两处用同一份夹具是刻意的：本端点的分型直接复用 {@link AiModelFailureReason#classify}，
     * 判据与真实报文之间必须始终只差一次字符串匹配。
     */
    private static final String QUOTA_403_BODY = "403 - {\"code\":\"AllocationQuota.FreeTierOnly\","
            + "\"message\":\"Free quota exhausted. To continue accessing the model on a paid basis, "
            + "please add funds or disable the \\\"use free tier only\\\" mode in the management console.\"}";

    // ==================== ① 调通 ====================

    @Test
    void testTestModel_success() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenReturn(response("pong", 12, 3));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertTrue(resp.getSuccess());
        assertFalse(resp.getTimedOut());
        assertEquals("pong", resp.getReply());
        assertEquals(Integer.valueOf(12), resp.getPromptTokens());
        assertEquals(Integer.valueOf(3), resp.getCompletionTokens());
        assertNull(resp.getErrorMsg());
        assertNull(resp.getFailureReason());
        assertNotNull(resp.getDurationMs());
        // qwen3.7-max 是纯文本主干：这一格正是排查 url error 的入口，必须是 false 而不是 null
        assertEquals(Boolean.FALSE, resp.getMultiModel());
        // 🔴 A3：qwen3.7-max 命中「被厂商限死必须开思考」（实测原文
        //    400 - enable_thinking parameter is restricted to True，模型 79）。
        //    这一格回显的是 prompt 里那份<b>真正要发出去</b>的 options，不是在 Service 里重算一遍，
        //    所以它是「改了 enlev.ai.tongyi.thinking-only-models 到底生效没有」的唯一自动化判据
        assertEquals(Boolean.TRUE, resp.getEnableThinking());
        assertEquals(CommonStatusEnum.ENABLE.getStatus(), resp.getModelStatus());
        assertEquals(CommonStatusEnum.ENABLE.getStatus(), resp.getKeyStatus());
        verifyNoInteractions(failoverService);
    }

    @Test
    void testTestModel_successButEmptyReply_saysSoExplicitly() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenReturn(response("", 12, 0));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        // HTTP 层面厂商接受了这个平台/模型/端点组合，所以判调通；
        // 但「一个字都没回」必须显式说出来，不能让它看着像一次正常的成功
        assertTrue(resp.getSuccess());
        assertEquals("（厂商返回了空回复）", resp.getReply());
    }

    // ==================== ② 失败：原文逐字 + 不编病因 ====================

    @Test
    void testTestModel_vendorModelNotExist_reportsVerbatim() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3-vl-flash-2025-10-15"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException(MODEL_NOT_EXIST_BODY));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertFalse(resp.getSuccess());
        assertFalse(resp.getTimedOut());
        // 🔴 逐字，一个字都不改：红线 §10.2 第 7 条禁止替 error 编病因
        assertEquals(MODEL_NOT_EXIST_BODY, resp.getErrorMsg());
        // 「模型名不存在」是确定性配置错误 → CONFIG（切换 + 30 分钟冷却）。
        // 这条断言钉的是「分型直接复用 classify」：本端点自己不判、不加档、不编病因
        assertEquals(AiModelFailureReason.CONFIG.name(), resp.getFailureReason());
        // 🔴 只调一次：绝不切换到别的候选，否则「测试通过」就成了别的模型替它通过的
        verify(chatModel, times(1)).call(any(Prompt.class));
        verifyNoInteractions(failoverService);
    }

    @Test
    void testTestModel_vendorUrlError_reportsVerbatim() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.8-max"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException(URL_ERROR_BODY));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertFalse(resp.getSuccess());
        assertEquals(URL_ERROR_BODY, resp.getErrorMsg());
        // 🔴 这一格就是 2026-10-10 那场 23 秒风暴的链首病因：原先判 TRANSIENT ⟹ 60 秒冷却 ⟹ 原样重演
        assertEquals(AiModelFailureReason.CONFIG.name(), resp.getFailureReason());
        // qwen3.8-max 不在 TONG_YI_MULTI_MODELS 里，快照后缀也剥不出一个在里面的基础版 → 文本端点
        assertEquals(Boolean.FALSE, resp.getMultiModel());
        // 也不在「限死必须开思考」里 → 仍旧关。这两条一起钉住「A3 没有把所有模型都翻成 true」
        assertEquals(Boolean.FALSE, resp.getEnableThinking());
        verifyNoInteractions(failoverService);
    }

    @Test
    void testTestModel_vendorQuotaExhausted_classifiedAsQuota() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        // 包两层：厂商 SDK 常把响应体裹在两三层异常里，外层往往只有一句「调用失败」。
        // 这一条同时钉住 describeError 取<b>最深</b>那条 message，而不是最外层那句废话
        when(chatModel.call(any(Prompt.class))).thenThrow(
                new RuntimeException("调用失败", new RuntimeException(QUOTA_403_BODY)));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertFalse(resp.getSuccess());
        assertEquals(QUOTA_403_BODY, resp.getErrorMsg());
        assertEquals(AiModelFailureReason.QUOTA.name(), resp.getFailureReason());
        verifyNoInteractions(failoverService);
    }

    @Test
    void testTestModel_errorMsgTruncatedAndSaysSo() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        String longBody = "400 - " + "x".repeat(900);
        when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException(longBody));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertTrue(resp.getErrorMsg().startsWith("400 - xxxx"));
        assertTrue(resp.getErrorMsg().contains("已截断，原文共 " + longBody.length() + " 字"),
                "静默截断会让管理员以为看到了全部原文");
        assertTrue(resp.getErrorMsg().length() < longBody.length());
    }

    // ==================== ③ 硬超时 ====================

    @Test
    void testTestModel_timeout() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        // 🔴 本条会真实等待 5 秒：服务端把超时夹到 [5, 120]，传 1 也按 5 算（下面顺带钉住这个夹取）。
        //    慢，但这是唯一能证明「硬超时真的生效」的办法 —— buildTongYiChatModel 不设任何超时，
        //    少了 Future.get(timeout) 这一层，厂商挂起就会永久占住一个 Tomcat 线程
        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            Thread.sleep(60_000);
            return null;
        });

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 1);

        assertFalse(resp.getSuccess());
        // timedOut 与「厂商报错」是两件事，前端据此分文案
        assertTrue(resp.getTimedOut());
        assertTrue(resp.getErrorMsg().contains("超时（5 秒）"), resp.getErrorMsg());
        // 超时时根本没有厂商原文可分型。给一个 TRANSIENT 就是编病因
        assertNull(resp.getFailureReason());
        verifyNoInteractions(failoverService);
    }

    // ==================== ④ 禁用也能测 ====================

    @Test
    void testTestModel_disabledModelAndKey_stillTestable() {
        mockModelAndKey(model(CommonStatusEnum.DISABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.DISABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenReturn(response("pong", 12, 3));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        // 🔴 这条是「允许测已禁用模型」的判据：走 validateModel 会抛 MODEL_DISABLE、
        //    走 apiKeyService.validateApiKey 会抛 API_KEY_DISABLE，
        //    于是管理员永远问不出「我禁掉的这个到底还能不能用」
        assertTrue(resp.getSuccess());
        verify(chatModel, times(1)).call(any(Prompt.class));
        // 状态不是门槛，是事实：测禁用模型时这两格尤其重要
        assertEquals(CommonStatusEnum.DISABLE.getStatus(), resp.getModelStatus());
        assertEquals(CommonStatusEnum.DISABLE.getStatus(), resp.getKeyStatus());
    }

    // ==================== ⑤ 参数与生产同口径 ====================

    @Test
    void testTestModel_promptShapeMatchesProduction() {
        // 模型自身配的是 8192：探活必须压到 256，一次点按不该产生一次长对话的账单
        AiModelDO model = model(CommonStatusEnum.ENABLE, "qwen3.7-max");
        model.setMaxTokens(8192);
        mockModelAndKey(model, apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenReturn(response("pong", 12, 3));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        Prompt prompt = capturePrompt(chatModel);
        assertEquals(Integer.valueOf(256), prompt.getOptions().getMaxTokens());
        // 温度沿用模型自身配置，与 AiModelApiImpl#buildPrompt 在 reqDTO 未表态时一致
        assertEquals(model.getTemperature(), prompt.getOptions().getTemperature());

        List<Message> messages = prompt.getInstructions();
        assertEquals(1, messages.size());
        assertEquals(MessageType.USER, messages.get(0).getMessageType());
        assertEquals("ping", messages.get(0).getText());

        DashScopeChatOptions options = (DashScopeChatOptions) prompt.getOptions();
        // 🔴 enableThinking 刻意「不表态」：由 resolveTongYiThinking 三档决定。
        //    qwen3.7-max 是文本主干，旧的两档判定会给它 false，而厂商逐字回
        //    400 - enable_thinking parameter is restricted to True（模型 79，2026-10-10 实测）——
        //    这一条断言<b>原本写的就是 FALSE</b>，它钉住的正是 A3 那个缺陷。
        //    现在它命中第二档（TONG_YI_THINKING_ONLY_MODELS）⇒ true，端点仍是文本端点不变。
        //    显式传 false 会掩盖这类模型的真实形态，所以本端点始终不表态。
        assertEquals(Boolean.TRUE, options.getEnableThinking());
        assertEquals(Boolean.FALSE, options.getMultiModel());
        // 回显给管理员的那一格必须与真发出去的那一格逐位相同 —— 它读的就是这份 options，
        // 不是重算一遍（重算等于把三档逻辑抄第二份，加一档就只改得掉一处）
        assertEquals(options.getEnableThinking(), resp.getEnableThinking());
        assertEquals(options.getMultiModel(), resp.getMultiModel());
    }

    @Test
    void testTestModel_multiModelSnapshot_routedAsBaseModel() {
        // 快照版按基础版归类：qwen3-vl-flash-2025-10-15 → qwen3-vl-flash ∈ TONG_YI_MULTI_MODELS。
        // 漏掉这一层就会把多模态模型打到文本端点，报一句看不出根因的 url error
        AiModelDO model = model(CommonStatusEnum.DISABLE, "qwen3-vl-flash-2025-10-15");
        mockModelAndKey(model, apiKey(CommonStatusEnum.ENABLE, API_KEY));
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenReturn(response("pong", 12, 3));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertEquals(Boolean.TRUE, resp.getMultiModel());
        assertEquals("qwen3-vl-flash-2025-10-15", resp.getModel());
        DashScopeChatOptions options = (DashScopeChatOptions) capturePrompt(chatModel).getOptions();
        assertEquals(Boolean.TRUE, options.getMultiModel());
        assertEquals(Boolean.TRUE, options.getEnableThinking());
    }

    @Test
    void testTestModel_nonTongYiPlatform_multiModelIsNull() {
        AiModelDO model = model(CommonStatusEnum.ENABLE, "deepseek-chat");
        model.setPlatform("DeepSeek");
        AiApiKeyDO apiKey = apiKey(CommonStatusEnum.ENABLE, API_KEY);
        apiKey.setPlatform("DeepSeek");
        mockModelAndKey(model, apiKey);
        ChatModel chatModel = mockClient();
        when(chatModel.call(any(Prompt.class))).thenReturn(response("pong", 12, 3));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertTrue(resp.getSuccess());
        // 端点分档是通义专属的事实；别的平台没有这一档，留 null 而不是 false —— 
        // false 会被读成「已确认走文本端点」，那是编造
        assertNull(resp.getMultiModel());
        // 思考模式同理：DeepSeekChatOptions 上根本没有这个字段，回显 null 而不是 false
        assertNull(resp.getEnableThinking());
        assertEquals("DeepSeek", resp.getPlatform());
    }

    // ==================== ⑥ 本地拦截：不发请求 ====================

    @Test
    void testTestModel_modelNotExists_throws() {
        when(modelMapper.selectById(MODEL_ID)).thenReturn(null);

        // 唯一一处抛异常：模型压根不存在时没有「明细」可报
        ServiceException ex = assertThrows(ServiceException.class,
                () -> modelService.testModel(MODEL_ID, 30));
        assertEquals(MODEL_NOT_EXISTS.getCode(), ex.getCode());
        verifyNoInteractions(modelFactory);
    }

    @Test
    void testTestModel_apiKeyNotExists_returnsDetail() {
        when(modelMapper.selectById(MODEL_ID)).thenReturn(model(CommonStatusEnum.ENABLE, "qwen3.7-max"));
        when(apiKeyService.getApiKey(KEY_ID)).thenReturn(null);

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        // 不抛：本端点的价值在明细里，抛出去会被压成一句 message
        assertFalse(resp.getSuccess());
        assertEquals(API_KEY_NOT_EXISTS.getMsg(), resp.getErrorMsg());
        verifyNoInteractions(modelFactory);
        verifyNoInteractions(failoverService);
    }

    @Test
    void testTestModel_blankApiKey_interceptedBeforeClientBuild() {
        mockModelAndKey(model(CommonStatusEnum.ENABLE, "qwen3.7-max"),
                apiKey(CommonStatusEnum.ENABLE, ""));

        AiModelTestRespVO resp = modelService.testModel(MODEL_ID, 30);

        assertFalse(resp.getSuccess());
        assertEquals(API_KEY_BLANK.getMsg(), resp.getErrorMsg());
        // 🔴 必须在建客户端之前就拦掉：各平台对空密钥的反应并不一致
        //    （有的 Assert 抛、有的照建不误、要到真发请求才吃 401）。照建不误的那种最坏 ——
        //    那个 401 会被 AiModelFailureReason 判成「厂商抖动」，把「没填密钥」说成「厂商挂了」
        verifyNoInteractions(modelFactory);
        verifyNoInteractions(failoverService);
    }

    // ==================== 夹具 ====================

    private AiModelDO model(CommonStatusEnum status, String modelFlag) {
        return AiModelDO.builder().id(MODEL_ID).keyId(KEY_ID).name("通义千问-Max")
                .model(modelFlag).platform(PLATFORM_TONG_YI).type(TYPE_CHAT)
                .sort(1).status(status.getStatus())
                .temperature(0.7).maxTokens(4096).maxContexts(20)
                .build();
    }

    private AiApiKeyDO apiKey(CommonStatusEnum status, String key) {
        return AiApiKeyDO.builder().id(KEY_ID).name("通义千问").apiKey(key)
                .platform(PLATFORM_TONG_YI).url("https://dashscope.aliyuncs.com")
                .status(status.getStatus())
                .build();
    }

    private void mockModelAndKey(AiModelDO model, AiApiKeyDO apiKey) {
        when(modelMapper.selectById(MODEL_ID)).thenReturn(model);
        when(apiKeyService.getApiKey(KEY_ID)).thenReturn(apiKey);
    }

    /**
     * 只 stub 客户端工厂 —— 用 {@code getApiKey}（非校验版）拿到的密钥与
     * {@code getOrCreateChatModel} 才是「禁用也照测」那条路径
     */
    private ChatModel mockClient() {
        ChatModel chatModel = mock(ChatModel.class);
        when(modelFactory.getOrCreateChatModel(any(), any(), any())).thenReturn(chatModel);
        return chatModel;
    }

    private static ChatResponse response(String content, Integer promptTokens, Integer completionTokens) {
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .usage(new DefaultUsage(promptTokens, completionTokens))
                .build();
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))), metadata);
    }

    private static Prompt capturePrompt(ChatModel chatModel) {
        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        return captor.getValue();
    }

}
