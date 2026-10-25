-- =============================================================================
-- 纠正两行被登记成「向量」的重排序模型：ai_model 103 / 104 的 type 5 → 6
-- =============================================================================
-- 【为什么要这个脚本】
--   实测（2026-10-26）当前库 ainb-professional-init 里 type=5（向量）的启用模型有 9 行，
--   而模型配置页对它们点「测试」有 6 行失败。直连 dashscope.aliyuncs.com 用同一把密钥
--   把三个端点逐个打了一遍，结论是这 6 行里没有任何一个模型是坏的，坏的是登记：
--
--     id  model                            文本向量端点          多模态向量端点        重排序端点
--     103 gte-rerank-v2                    400 url error        400 url error        ✅ 200
--     104 qwen3-vl-rerank                  400 url error        400 url error        ✅ 200
--     105 qwen3-vl-embedding               400 url error        ✅ 200（维度 2560）   400 url error
--     107 qwen2.5-vl-embedding             400 url error        ✅ 200（维度 1024）   400 url error
--     108 tongyi-embedding-vision-flash    400 url error        ✅ 200（维度 768）    400 url error
--     109 tongyi-embedding-vision-plus     400 url error        ✅ 200（维度 1152）   400 url error
--     102 text-embedding-v4                ✅ 200（维度 1024）   400 url error        400 url error
--     106 qwen3.7-text-embedding-flash     ✅ 200（维度 1024）   400 url error        400 url error
--     65  qwen3.7-text-embedding           403 免费额度耗尽       —                    —
--
--   105/107/108/109 由本次代码改动接上了多模态向量端点
--   （AiUtils#TONG_YI_MULTI_MODAL_EMBEDDING_MODELS + DashScopeMultiModalEmbeddingModel），
--   类型仍然是「向量」，不动数据 —— 它们本来就出向量，只是端点不同。
--
--   103/104 出不了向量，它们是重排序模型：AiModelTypeEnum 里 RERANK(6,"重排序") 早就有，
--   system_dict_data 的 ai_model_type 也早有 value=6 / label=重排 这一行，
--   所以这两行只是当初登记时选错了类型，改回来即可，不需要新增任何枚举或字典。
--
-- 【不改会怎样】
--   ① 模型配置页「向量」列表里永远有两行点测试必红，管理员照着厂商那句
--      「url error, please check url！」去反复改密钥里的 URL —— 而通义向量调用的端点
--      写死在代码里、密钥 url 为空时走官方默认域名，怎么改都改不好；
--   ② 「向量模型额度耗尽自动切下一个」（AiEmbeddingFailoverServiceImpl）会把这两行
--      当候选逐个探测，每次白烧一发厂商请求再冷却 30 分钟；
--   ③ 知识库选向量模型的下拉里混进两个根本出不了向量的名字，选中即索引失败。
--
-- 【幂等】重复执行无副作用：WHERE 里带了 type=5 这个前提。
-- =============================================================================

UPDATE ai_model
SET type = 6, update_time = NOW(), updater = '1'
WHERE id IN (103, 104)
  AND type = 5
  AND deleted = 0;

-- 兜底：万一这两行是在别的库里按模型名登记的（id 不一定对得上），按名字再纠一次
UPDATE ai_model
SET type = 6, update_time = NOW(), updater = '1'
WHERE model IN ('gte-rerank-v2', 'qwen3-vl-rerank')
  AND platform = 'TongYi'
  AND type = 5
  AND deleted = 0;

-- 【执行后自检】
--   第 1 条应当只剩 7 行（9 - 2），且不含 gte-rerank-v2 / qwen3-vl-rerank：
--     SELECT id, model, type, status FROM ai_model WHERE type = 5 AND deleted = 0 ORDER BY sort, id;
--   第 2 条应当正好是这两行：
--     SELECT id, model, type, status FROM ai_model WHERE type = 6 AND deleted = 0 ORDER BY id;
--
-- 【不需要重启】AiModelServiceImpl 对 ai_model 没有任何缓存（既无 @Cacheable 也无本地 Map），
--   每次都直查 mapper，所以改完立即生效。这一点与 sys_resource 那条祖先链缓存不同 ——
--   那个是进程级且无 TTL，改了必须重启。
