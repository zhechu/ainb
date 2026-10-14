package cn.enlev.ainb.module.ai.api.model;

import cn.enlev.ainb.module.ai.api.model.dto.AiChatReqDTO;
import cn.enlev.ainb.module.ai.api.model.dto.AiChatRespDTO;
import lombok.Data;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * AI 模型调用 API
 *
 * <p>⚠️ 与 {@code AiRagApi} 一样位于 {@code api/} 目录 —— 这是对 ai 模块的<b>纯新增</b>，
 * 不改它任何既有文件。
 *
 * <h3>与 ai 模块自带的聊天能力有什么不同</h3>
 * {@code AiChatMessageService} 是<b>面向「聊天会话」</b>的：它管会话、存消息、
 * 拼历史、召回知识库。agent 需要的是<b>纯粹的模型调用</b> ——
 * 会话与上下文组装由 agent 自己管（它要按 token 预算截断、要回灌工具结果、
 * 要把历史轮的知识库引用一并带上，这些 ai 模块现有实现都做不到，
 * 其中最后一条还是它自己标了 TODO 的已知缺陷）。
 *
 * <p>所以这里只做一件事：<b>给定消息，调模型，返回结果与用量</b>。
 *
 * @author 走进新时代
 */
public interface AiModelApi {

    /**
     * 同步对话
     *
     * @param reqDTO 请求
     * @return 回复，含 token 用量
     */
    AiChatRespDTO chat(AiChatReqDTO reqDTO);

    /**
     * 流式对话
     *
     * <p>⚠️ 两个已知约束：
     * <ol>
     *   <li><b>usage 通常只在末块回传，且并非所有厂商都给</b>。
     *       调用方要在 {@code doOnComplete} 里取最后一个带 usage 的元素</li>
     *   <li><b>没有显式超时</b>。厂商连接挂起（连接在、不发数据）时
     *       {@code doOnComplete}/{@code doOnError}/{@code doOnCancel} 三条都不触发，
     *       调用方应自行 {@code timeout(...)} 兜底</li>
     * </ol>
     *
     * @param reqDTO 请求
     * @return 流式回复
     */
    Flux<AiChatRespDTO> chatStream(AiChatReqDTO reqDTO);

    /**
     * 获得可用的模型列表
     *
     * 只返回<b>已启用且密钥也已启用</b>的模型 —— 模型本身开着但密钥禁用时，
     * 调用会在运行时才失败，提前过滤掉能省一轮无谓的重试。
     *
     * @param type 模型类型：1=聊天，5=向量。为空返回全部
     * @return 模型列表
     */
    List<AiModelSimpleRespDTO> getEnabledModelList(Integer type);

    /**
     * 模型简要信息
     */
    @Data
    class AiModelSimpleRespDTO {

        private Long id;
        /** 展示名 */
        private String name;
        /** 模型标识，如 qwen-max-latest */
        private String model;
        /** 平台，如 TongYi */
        private String platform;
        /** 类型：1=聊天，5=向量 */
        private Integer type;
    }

}
