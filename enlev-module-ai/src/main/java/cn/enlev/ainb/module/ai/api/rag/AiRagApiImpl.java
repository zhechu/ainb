package cn.enlev.ainb.module.ai.api.rag;

import cn.enlev.ainb.framework.common.enums.CommonStatusEnum;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.hutool.core.collection.CollUtil;
import cn.enlev.ainb.module.ai.controller.admin.knowledge.vo.knowledge.AiKnowledgeSaveReqVO;
import cn.enlev.ainb.module.ai.dal.dataobject.knowledge.AiKnowledgeDO;
import cn.enlev.ainb.module.ai.dal.dataobject.knowledge.AiKnowledgeDocumentDO;
import cn.enlev.ainb.module.ai.dal.mysql.knowledge.AiKnowledgeDocumentMapper;
import cn.enlev.ainb.module.ai.dal.mysql.knowledge.AiKnowledgeMapper;
import cn.enlev.ainb.module.ai.service.knowledge.AiKnowledgeDocumentService;
import cn.enlev.ainb.module.ai.service.knowledge.AiKnowledgeService;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import cn.enlev.ainb.module.ai.api.rag.dto.AiRagSegmentRespDTO;
import cn.enlev.ainb.module.ai.service.knowledge.AiKnowledgeSegmentService;
import cn.enlev.ainb.module.ai.service.knowledge.bo.AiKnowledgeSegmentSearchReqBO;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * AI 知识库检索 API 实现类
 *
 * @author 走进新时代
 */
@Service
@Validated
public class AiRagApiImpl implements AiRagApi {

    /**
     * ⚠️ 必须 {@code @Lazy}。
     *
     * ai 模块内部本就存在一圈循环依赖：{@code AiKnowledgeSegmentServiceImpl} 与
     * {@code AiKnowledgeDocumentServiceImpl} 互相注入，后者靠 {@code @Lazy} 打破
     * （见 {@code AiKnowledgeSegmentServiceImpl:78}）。
     *
     * <p>本类若用普通注入，会在那个循环<b>还没完成包装</b>时把 raw 实例取走，
     * Spring 直接拒绝启动：「has been injected into other beans in its raw version
     * as part of a circular reference, but has eventually been wrapped」。
     *
     * <p>这是新增 api 层时容易踩的一类问题：<b>纯新增代码也可能扰动上游模块的 bean 初始化顺序</b>。
     * 编译通过、单测通过，直到启动才炸。
     */
    @Resource
    @Lazy
    private AiKnowledgeSegmentService knowledgeSegmentService;
    @Resource
    @Lazy
    private AiKnowledgeService knowledgeService;
    @Resource
    @Lazy
    private AiKnowledgeDocumentService knowledgeDocumentService;
    @Resource
    private AiKnowledgeMapper knowledgeMapper;
    @Resource
    private AiKnowledgeDocumentMapper knowledgeDocumentMapper;
    @Resource
    private TokenCountEstimator tokenCountEstimator;

    @Override
    public List<AiRagSegmentRespDTO> retrieve(Long knowledgeId, String query,
                                              Integer topK, Double similarityThreshold) {
        // 注意：AiKnowledgeSegmentSearchReqBO 只有 @Data、没有 @Accessors(chain)，setter 返回 void
        AiKnowledgeSegmentSearchReqBO reqBO = new AiKnowledgeSegmentSearchReqBO();
        reqBO.setKnowledgeId(knowledgeId);
        reqBO.setContent(query);
        reqBO.setTopK(topK);
        reqBO.setSimilarityThreshold(similarityThreshold);
        List<AiRagSegmentRespDTO> segments = BeanUtils.toBean(
                knowledgeSegmentService.searchKnowledgeSegment(reqBO), AiRagSegmentRespDTO.class);
        fillDocumentName(segments);
        return segments;
    }

    /**
     * 回填文档名称
     *
     * <p>段落表里只有 {@code documentId}，而引用要给用户看的是「依据来自哪一篇手册」——
     * 拿着一个数字编号他无从查起，那跟没有出处没区别。
     *
     * <p>一次批量查回来，不在循环里逐条查：召回默认 5 条，
     * 逐条查就是 5 次往返，而这条链路本来就已经有一次向量检索加一次 LLM 调用了。
     */
    private void fillDocumentName(List<AiRagSegmentRespDTO> segments) {
        if (CollUtil.isEmpty(segments)) {
            return;
        }
        Set<Long> documentIds = segments.stream()
                .map(AiRagSegmentRespDTO::getDocumentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (documentIds.isEmpty()) {
            return;
        }
        Map<Long, String> nameMap = knowledgeDocumentMapper.selectByIds(documentIds).stream()
                .collect(Collectors.toMap(AiKnowledgeDocumentDO::getId,
                        AiKnowledgeDocumentDO::getName, (a, b) -> a));
        // 查不到就留 null（文档被删了而段落还在），不要填个「未知文档」——
        // 那会让前端以为真有这么一篇，用户点进去是空的
        segments.forEach(segment -> segment.setDocumentName(nameMap.get(segment.getDocumentId())));
    }

    @Override
    public Long getOrCreateKnowledge(String name, String description, Long embeddingModelId,
                                     Integer topK, Double similarityThreshold) {
        // 按名称幂等：重复调用不会建出一堆同名知识库
        AiKnowledgeDO existing = knowledgeMapper.selectOne(AiKnowledgeDO::getName, name);
        if (existing != null) {
            return existing.getId();
        }
        AiKnowledgeSaveReqVO reqVO = new AiKnowledgeSaveReqVO();
        reqVO.setName(name);
        reqVO.setDescription(description);
        reqVO.setEmbeddingModelId(embeddingModelId);
        reqVO.setTopK(topK);
        reqVO.setSimilarityThreshold(similarityThreshold);
        reqVO.setStatus(CommonStatusEnum.ENABLE.getStatus());
        return knowledgeService.createKnowledge(reqVO);
    }

    @Override
    public Long createDocumentByContent(Long knowledgeId, String name, String content) {
        knowledgeService.validateKnowledgeExists(knowledgeId);
        AiKnowledgeDocumentDO document = new AiKnowledgeDocumentDO()
                .setKnowledgeId(knowledgeId)
                .setName(name)
                // url 是上游用来下载内容的，这里内容直接给了，留个标记说明来源
                .setUrl("local://" + name)
                .setContent(content)
                .setContentLength(content.length())
                .setTokens(tokenCountEstimator.estimate(content))
                // segment_max_tokens 在表里是 NOT NULL 且无默认值，漏设会直接插不进去。
                // 800 是手册类语料的经验值：一节内容通常落在这个量级，
                // 切太碎会丢上下文（「常见坑」的问题与答案被拆开就都没用了）
                .setSegmentMaxTokens(800)
                .setStatus(CommonStatusEnum.ENABLE.getStatus());
        knowledgeDocumentMapper.insert(document);
        // 复用上游的切分与向量化 —— 只换了内容来源，不重写这部分逻辑
        knowledgeSegmentService.createKnowledgeSegmentBySplitContentAsync(document.getId(), content);
        return document.getId();
    }

    @Override
    public int deleteDocumentByName(Long knowledgeId, String name) {
        List<AiKnowledgeDocumentDO> documents = knowledgeDocumentMapper
                .selectListByKnowledgeId(knowledgeId).stream()
                .filter(d -> name.equals(d.getName())).toList();
        for (AiKnowledgeDocumentDO document : documents) {
            // 走 Service 而不是直接删表：它会连带清理段落与向量，
            // 只删文档记录会在向量库里留下永远召回得到、却已无主的内容
            knowledgeDocumentService.deleteKnowledgeDocument(document.getId());
        }
        return documents.size();
    }

    @Override
    public Long findKnowledgeIdByName(String name) {
        AiKnowledgeDO knowledge = knowledgeMapper.selectOne(AiKnowledgeDO::getName, name);
        return knowledge == null ? null : knowledge.getId();
    }

    @Override
    public List<String> listDocumentNames(Long knowledgeId) {
        return knowledgeDocumentMapper.selectListByKnowledgeId(knowledgeId).stream()
                .map(AiKnowledgeDocumentDO::getName).toList();
    }

}
