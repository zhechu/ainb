package cn.enlev.ainb.module.ai.api.rag.dto;

import lombok.Data;

/**
 * 知识库检索结果 DTO
 *
 * @author 走进新时代
 */
@Data
public class AiRagSegmentRespDTO {

    /**
     * 段落编号
     */
    private Long id;

    /**
     * 文档编号
     */
    private Long documentId;

    /**
     * 文档名称，如「表单设计-常见坑.md」
     *
     * <h3>为什么这个字段不是可有可无的</h3>
     * 这套问答的全部价值建立在「答案有出处、用户能自己去核对」上 ——
     * 实测没接 RAG 时模型也能对着「联动为什么不生效」说出一堆听着合理的通用话。
     * 引用只给段落编号而不给文档名，用户拿着 {@code documentId=37} 无从查起，
     * 那跟没有出处没区别。
     *
     * <p>取不到时为 null（文档被删了而段落还在），前端据此退化成只显示段落。
     */
    private String documentName;

    /**
     * 知识库编号
     */
    private Long knowledgeId;

    /**
     * 段落内容
     */
    private String content;

    /**
     * token 数
     */
    private Integer tokens;

    /**
     * 相关度得分，越大越相关
     */
    private Double score;

}
