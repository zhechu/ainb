-- =============================================================================
-- 启凌智估（qlzg）增量脚本 02：向量事实源落 MySQL
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》§6.3.1（迭代 I0）
-- 前置依赖：无（与 01 互不依赖，但按序号跑）。
-- 迭代：I0
--
-- 🔴 要修的问题：向量没有持久化事实源。
--    当前 ai_knowledge_segment 只存 vector_id（向量库里的编号），向量本体只在向量库里。
--    向量库是「可以重建的派生物」，把它当事实源意味着：换 embedding 模型、换向量库后端、
--    向量库数据丢失，三种情况下知识库都只能整库重跑 embedding（重新付一遍钱）。
--
-- 🔴 为什么是 MEDIUMBLOB 裸字节而不是 JSON 数组：
--    1024 维 float32 = 4 KB 裸字节，JSON 数组约 12–18 KB（每个数字带小数点和逗号）。
--    按 10 万条 segment 算，裸字节 400 MB vs JSON 1.2–1.8 GB —— 3–4 倍的存储与网络差距，
--    且裸字节的反序列化不需要 JSON parser。格式定为 float32 小端序，长度 = 4 × dim。
--
-- 🔴 为什么必须显式记 vector_dimension：
--    一个知识库的生命周期里可能换过 embedding 模型（1024 维 → 1536 维），
--    此时库里会同时存在两种维度的向量。混着检索的结果是垃圾但不报错——
--    余弦相似度对不同维度的向量会直接抛异常或被静默截断。
--    显式记维度，检索时 WHERE vector_dimension = ? 一次过滤干净。
--
-- 🔴 本脚本只能跑一次；三列都是可空新增，存量行不受影响（存量的 vector_data 为 NULL，
--    表示「这一行的向量还没有回写事实源」，由 rebuild 流程补齐，不是错误状态）。
-- =============================================================================

ALTER TABLE `ai_knowledge_segment`
    ADD COLUMN `vector_data`      mediumblob  NULL COMMENT '🔴 向量事实源：float32 小端序裸字节，长度 = 4 × vector_dimension。向量库是派生物，这一列才是事实源（§6.3.1）',
    ADD COLUMN `embedding_model`  varchar(64) NULL COMMENT '生成该向量所用的模型 ID（ai_model.id 或模型标识），换模型后用于区分同库内的两代向量',
    ADD COLUMN `vector_dimension` int         NULL COMMENT '🔴 向量维度，显式记录不靠推断。检索时必须带 WHERE vector_dimension = ?，否则不同维度的向量混在一起算余弦相似度会抛异常或被静默截断';

-- 🔴 检索按「知识库 + 维度」过滤，这是上面第三条理由的落点
ALTER TABLE `ai_knowledge_segment`
    ADD INDEX `idx_knowledge_dim` (`knowledge_id` ASC, `vector_dimension` ASC) USING BTREE;
