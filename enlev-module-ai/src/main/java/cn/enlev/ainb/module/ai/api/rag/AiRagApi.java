package cn.enlev.ainb.module.ai.api.rag;

import cn.enlev.ainb.module.ai.api.rag.dto.AiRagSegmentRespDTO;

import java.util.List;

/**
 * AI 知识库检索 API
 *
 * <p>⚠️ <b>本目录（{@code api/}）是 agent 模块对 ai 模块的唯一改动。</b>
 * ai 模块的提交全部来自上游且仍在活跃维护，所以这里只做<b>纯新增</b> ——
 * 不改它任何一个既有文件，将来 rebase 只需处理这一个目录。
 *
 * <p>实现是对 {@code AiKnowledgeSegmentService} 的薄封装，不复制检索逻辑
 * （rerank 过采样、相似度阈值那些都在 Service 里，复制一份必然漂移）。
 *
 * @author 走进新时代
 */
public interface AiRagApi {

    /**
     * 在指定知识库里检索
     *
     * @param knowledgeId         知识库编号
     * @param query               查询内容
     * @param topK                最大返回数量，null 用知识库自身配置
     * @param similarityThreshold 相似度阈值，null 用知识库自身配置
     * @return 命中的段落，按相关度排序
     */
    List<AiRagSegmentRespDTO> retrieve(Long knowledgeId, String query,
                                       Integer topK, Double similarityThreshold);

    /**
     * 按名称查找知识库，不存在则创建
     *
     * @param name              知识库名称，作为幂等键
     * @param description       描述
     * @param embeddingModelId  向量模型编号
     * @param topK              召回数量
     * @param similarityThreshold 相似度阈值
     * @return 知识库编号
     */
    Long getOrCreateKnowledge(String name, String description, Long embeddingModelId,
                              Integer topK, Double similarityThreshold);

    /**
     * 直接用<b>内容</b>创建文档并切片
     *
     * 🔴 <b>为什么需要这个方法</b>：上游的 {@code createKnowledgeDocument} 只接受 URL，
     * 内部走 {@code HttpUtil.downloadBytes} 下载 —— 它假设语料来自网络。
     * 而 agent 的语料是<b>本地仓库里的 markdown 文件</b>，既没有 URL、
     * 也不该为了灌库先把内部文档传到某个可下载的地方。
     *
     * <p>实现仍复用上游的切分与向量化能力，只是换了个内容来源。
     *
     * @param knowledgeId 知识库编号
     * @param name        文档名
     * @param content     文档内容
     * @return 文档编号
     */
    Long createDocumentByContent(Long knowledgeId, String name, String content);

    /**
     * 按名称删除知识库下的文档（用于重新灌库）
     *
     * @param knowledgeId 知识库编号
     * @param name        文档名
     * @return 删除的数量
     */
    int deleteDocumentByName(Long knowledgeId, String name);

    /**
     * 按名称查知识库编号，不存在返回 null
     *
     * 与 {@link #getOrCreateKnowledge} 的区别：这个<b>不会建库</b>。
     * 检索路径要用它 —— 查询时把知识库建出来是没道理的，
     * 那只会得到一个空库然后「召回 0 条」，掩盖掉「还没灌库」这个真正的问题。
     *
     * @param name 知识库名称
     * @return 知识库编号
     */
    Long findKnowledgeIdByName(String name);

    /**
     * 列出知识库下的文档名
     *
     * @param knowledgeId 知识库编号
     * @return 文档名列表
     */
    List<String> listDocumentNames(Long knowledgeId);

}
