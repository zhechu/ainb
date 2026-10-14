package cn.enlev.ainb.module.agent.service.knowledge;

import lombok.Data;

import java.util.List;

/**
 * 文档语料同步 Service
 *
 * 把产品手册（{@code form-design-guide} 10 篇 + {@code permission-guide} 7 篇）
 * 同步进内置知识库，供 AI 回答「怎么配」「为什么不生效」这类问题。
 *
 * <h3>🔴 为什么必须有 hash 校验与增量同步</h3>
 * 「文档改了、知识库还是旧的」是<b>「配了但不生效」的变体</b> ——
 * 而且比那更隐蔽：用户看到的是一个<b>言之凿凿但过时</b>的回答，
 * 比回答不上来更糟，因为他不会去怀疑。
 *
 * <p>所以同步不是「灌一次就完事」：每次同步都比对文件 hash，
 * 只有变了的文档才重新切分与向量化。没变的跳过，既省 embedding 费用，
 * 也避免向量库里堆重复内容。
 *
 * <h3>切分策略选 markdown_qa</h3>
 * 这批文档本身就是问答式结构（「常见坑」「能力覆盖矩阵」都是一问一答），
 * 按 markdown 标题切分能让每一段自成完整语义，比固定长度切分召回质量高得多。
 *
 * @author 走进新时代
 */
public interface AgentDocSyncService {

    /**
     * 扫描文档目录，返回待同步的清单（<b>不实际写入</b>）
     *
     * 先看再做：灌库要花 embedding 费用，而且向量库的写入不在事务里、
     * 出错不能回滚。所以把「要同步什么」与「真的同步」分成两步。
     *
     * @return 同步计划
     */
    DocSyncPlan planSync();

    /**
     * 按计划执行同步（真的灌库）
     *
     * 只处理 ADDED 与 CHANGED 的文档：没变的跳过，既省 embedding 费用，
     * 也避免向量库里堆重复内容。
     *
     * <p>CHANGED 的文档会<b>先删旧文档再建新的</b> —— 删除走 Service，
     * 它会连带清理段落与向量。只覆盖文档记录的话，旧向量会留在库里
     * 永远召回得到、却指向已经不存在的内容。
     *
     * @return 同步结果
     */
    DocSyncResult doSync();

    /**
     * 同步结果
     */
    @Data
    class DocSyncResult {

        /** 知识库编号 */
        private Long knowledgeId;
        /** 新灌入的文档数 */
        private int addedCount;
        /** 重新灌入的文档数 */
        private int updatedCount;
        /** 跳过的文档数 */
        private int skippedCount;
        /** 失败的文档及原因 */
        private List<String> failures;
        /** 耗时（毫秒） */
        private long durationMs;
    }

    /**
     * 同步计划
     */
    @Data
    class DocSyncPlan {

        /** 文档根目录（绝对路径），便于排查「到底扫的哪里」 */
        private String rootPath;
        /** 扫描到的全部文档 */
        private List<DocItem> documents;
        /** 新增的文档数 */
        private int addedCount;
        /** 内容变了、需要重新切分的文档数 */
        private int changedCount;
        /** 未变化、可跳过的文档数 */
        private int unchangedCount;
        /** 扫描过程中的问题（目录不存在、文件读不了等） */
        private List<String> warnings;
    }

    /**
     * 单篇文档
     */
    @Data
    class DocItem {

        /** 相对路径，作为文档的稳定标识 */
        private String path;
        /** 标题，取自文件名或首个一级标题 */
        private String title;
        /** 内容 hash，用于判断是否变化 */
        private String contentHash;
        /** 字符数 */
        private int charCount;
        /** 预估 token 数（粗算，用于评估灌库成本） */
        private int estimatedTokens;
        /** 状态：ADDED / CHANGED / UNCHANGED */
        private String status;
    }

}
