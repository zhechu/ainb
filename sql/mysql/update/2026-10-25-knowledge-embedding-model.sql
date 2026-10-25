-- ----------------------------
-- 增量迁移：把内置知识库的向量模型从 qwen3.7-text-embedding 换成 text-embedding-v4
-- 供【已部署环境】执行。
--
-- 🔴 为什么必须换：DashScope（阿里云百炼）的免费额度是【按模型】计的，不是按账号计的。
--    内置知识库「平台产品手册（AI 助手内置）」被钉在 qwen3.7-text-embedding 上，
--    那一个模型的免费额度用尽之后，灌库与召回一律 403：
--        NonTransientAiException: 403 - {"code":"AllocationQuota.FreeTierOnly",
--        "message":"Free quota exhausted..."}
--    实测后果：125 篇文档切出 684 段，只有 472 段拿到向量，doc-sync-verify 8 条问句全 ERROR
--    （查询侧的 embedding 同样 403，所以召回压根没跑起来）。
--    同一把 ai_api_key 下另有 8 个启用中的向量模型可用，换一个即可，不需要充值。
--
-- 🔴 这个失败【不会自己报错】：doSync 照样返回 HTTP 200 且 failures 为空 ——
--    切分与向量化是 @Async 的，失败不回传给同步结果。唯一的信号是
--    /agent/diagnostic/doc-sync-status 里 embeddedSegmentCount 与 segmentCount 的差额。
--    别把 200 + failures:[] 当成灌完了。
--
-- 🔴 换模型【不是改一行配置就完事】。AiModelFactoryImpl:775 的向量文件路径是
--        {userHome}/vector_store/simple_{embeddingModel.getClass().getSimpleName()}.json
--    用的是【Java 类名】而不是模型名，所以所有 TongYi 向量模型共用同一个
--    simple_DashScopeEmbeddingModel.json。直接换模型会让两个维度/语义空间不同的向量
--    混在一个文件里，且两个 VectorStore 实例各自的 Timer 每分钟都在覆写同一个文件。
--    所以本脚本要连旧段落一起清掉，并且执行后必须按下面的步骤走完。
--
-- 🔴 与 nav-node 那六个脚本【没有依赖关系】（动的是 ai_knowledge* 三张表，不碰 system_*），
--    可以独立执行，顺序随意。
-- 🔴 无 Flyway/Liquibase，本脚本需人工在目标库执行一次。
-- 🔴 可安全重复执行：下面的 DELETE 以「知识库当前还挂在旧模型上」为条件，
--    第二次跑时模型已经是 text-embedding-v4，DELETE 匹配 0 行，不会把新向量白删一遍。
--
-- 执行完本脚本之后【必须】接着做（少一步都不行）：
--   1. 停后端 —— 止住 SimpleVectorStore 那个每分钟覆写文件的 Timer；
--   2. 删掉 {userHome}/vector_store/simple_DashScopeEmbeddingModel.json
--      （里面全是旧模型的向量，留着就是污染源；若该库还有别的知识库共用此文件，先确认再删）；
--   3. 重启后端 —— 确保进程里只有一个 VectorStore 实例；
--   4. GET  /admin-api/agent/diagnostic/doc-sync-plan
--      期望：reembedCount ≈ 文档总数、addedCount/changedCount/removedCount 全 0。
--      🔴 removedCount 不为 0 就别往下走 —— 那说明 enlev.agent.doc.root-path 指的语料不完整，
--         继续 sync 会按差集把库里已有的文档连段落带向量删掉；
--   5. POST /admin-api/agent/diagnostic/doc-sync
--      （实测 125 篇约 1 分钟；旧模型那次跑了 325 秒，会超过多数 HTTP 客户端的默认超时，
--        客户端挂断后服务端仍在跑，此时【不要重复点击】—— doSync 没有并发锁）；
--   6. 轮询 doc-sync-status 到 embeddedSegmentCount == segmentCount；
--   7. GET  /admin-api/agent/diagnostic/doc-sync-verify，期望 8/8 且 verdict 全 OK
--      （NO_SOURCE 说明段落召回到了但没带上 url，同样算没通）。
--
-- 实测（2026-10-25，本机 local 库）：换完后 125 篇 / 686 段 / 686 段全部向量化，
-- 向量文件 11.43 MB，doc-sync-verify 8/8 全 OK，最高相似度 0.77，耗时 57 秒。
-- ----------------------------

-- 第一步：清掉旧模型的段落。
-- 只删段落、留 ai_knowledge_document 行 —— 这样 doc-sync 会把每篇判成 REEMBED
-- （判据是「段落数 ≠ 已向量化数」，段落数为 0 的也算），走的正是为此设计的那条分支，
-- 先删后建，不触发 REMOVED 差集。
-- 条件里的 k.embedding_model = 'qwen3.7-text-embedding' 就是本脚本的幂等开关。
DELETE s
FROM ai_knowledge_segment s
JOIN ai_knowledge k ON k.id = s.knowledge_id
WHERE k.name = '平台产品手册（AI 助手内置）'
  AND k.embedding_model = 'qwen3.7-text-embedding';

-- 第二步：把知识库指到新模型。
-- 🔴 按【模型名】关联取 id，不要写死 102 —— ai_model 的自增 id 因环境而异
--    （本机 text-embedding-v4 是 102，别的库未必）。
-- 只认「启用中且未删除」的向量模型（type=5 EMBEDDING，status=0 启用），
-- 关联不上就说明目标环境没有这个模型，此时 UPDATE 影响 0 行、知识库维持原状，
-- 不会把它指到一个不存在的 id 上。
UPDATE ai_knowledge k
JOIN ai_model m
  ON m.model = 'text-embedding-v4'
 AND m.type = 5
 AND m.status = 0
 AND m.deleted = 0
SET k.embedding_model_id = m.id,
    k.embedding_model    = m.model
WHERE k.name = '平台产品手册（AI 助手内置）'
  AND k.deleted = 0;

-- 自检：模型两列都应该是 text-embedding-v4。
-- segments_left 的期望值看时机：刚跑完上面两步、还没重灌时应该是 0；
-- 已经按新模型重灌过的库会显示实际段落数（本机实测 686），这也是本脚本的幂等验证——
-- 重复执行时 DELETE 匹配 0 行，segments_left 不会被清掉。
SELECT k.id, k.name, k.embedding_model_id, k.embedding_model,
       (SELECT COUNT(*) FROM ai_knowledge_segment s
         WHERE s.knowledge_id = k.id AND s.deleted = 0) AS segments_left
FROM ai_knowledge k
WHERE k.name = '平台产品手册（AI 助手内置）';
