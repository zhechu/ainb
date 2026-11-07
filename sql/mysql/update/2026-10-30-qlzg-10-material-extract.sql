-- =============================================================================
-- 启凌智估（qlzg）增量脚本 10：qlzg_material 的抽取状态、内容摘要与全文索引
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》
--          §13.7.4（抽取必须异步，且必须让评估师先干活）
--          §13.7.2 ③（客户端秒传 SHA256 去重）
--          §11.1.2（正文抽取落 text_content，全文检索用 FULLTEXT + ngram）
--          §11.1.1（POST /qlzg/material/check-digest）
-- 前置依赖：03（qlzg_material / qlzg_task 建表）
-- 迭代：I1
--
-- -----------------------------------------------------------------------------
-- 🔴 为什么是新增一个脚本，而不是回头改 03
-- -----------------------------------------------------------------------------
-- 纪律见 agents.md 与 03 脚本头部：增量脚本只能往前走。03 已经在本地库跑过，
-- 回头改它会制造「表存在、但形状是旧的」这个静默状态 —— 而那正是 03 的
-- CREATE TABLE 刻意不带 IF NOT EXISTS 要拦住的东西。
--
-- -----------------------------------------------------------------------------
-- 🔴 这三列是 03 的缺口，不是新需求
-- -----------------------------------------------------------------------------
-- 03 照抄的是 §10.2 的列清单，而 §10.2 那张清单本身不完整：
--   ① extract_status —— §13.7.4 的第 1 条与第 6 条直接点名了这一列
--      （「上传完成 → 立刻返回 material_id，extract_status = PENDING」
--       「单文件 > 50 MB … 标 extract_status = SKIPPED_TOO_LARGE」），
--      §10.2 里没有。少了它，异步抽取的四个状态无处可落，
--      前端也就无法区分「解析中」与「解析完了但这份扫描件没有正文」——
--      而 §13.7.5 第 4 条要求「传完的文件立刻在资料面板可见（抽取中显示『解析中…』）」。
--   ② sha256 —— §13.7.2 ③ 的秒传去重要按内容摘要命中已存在的对象，
--      §11.1.1 的上传能力清单里也写着「按 SHA256 命中已存在的对象即复用」。
--      没有这一列，check-digest 这个端点无从查起，
--      批量场景砍掉 60–80% 字节的那条措施在物理上做不了。
--   ③ text_content 的 FULLTEXT 索引 —— §11.1.2 说抽取结果的用途①就是
--      「全文检索（MySQL FULLTEXT 索引，中文需 ngram parser）」，
--      I1 的交付物清单里也明写「Tika 抽正文 + FULLTEXT+ngram」。
--      没有索引，LIKE '%关键词%' 在几十万行 mediumtext 上是全表扫描。
--
-- ⚠️ 抽取错误信息为什么不落 qlzg_task.error_msg 而要在本表再存一份：
--    任务是执行记录，会被 reaper 清理、会因重试而产生多行；
--    资料行上的这一份是「这份资料现在能不能被全文检索」的当前事实，
--    资料面板要直接显示它。两者生命周期不同，不是冗余。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. qlzg_material：抽取状态 + 错误信息 + 内容摘要
-- -----------------------------------------------------------------------------
-- 🔴 extract_status 的五个取值刻意与 qlzg_task.status 不同名：
--    task 说的是「这次执行跑到哪了」（PENDING/RUNNING/SUCCESS/FAILED/INTERRUPTED），
--    material 说的是「这份资料现在有没有正文可用」，多一个 SKIPPED_TOO_LARGE ——
--    它是 §13.7.4 第 6 条要求的终态：一份 200 MB 的扫描件合集不该拖垮整个队列，
--    所以它不是失败，是「按规则跳过」，必须与 FAILED 区分开，
--    否则 reaper 会把它们当失败任务无限重试。
ALTER TABLE `qlzg_material`
    ADD COLUMN `extract_status` varchar(16) NOT NULL DEFAULT 'PENDING'
        COMMENT '🔴 正文抽取状态：PENDING 待抽取 / RUNNING 抽取中 / SUCCESS 已抽取 / FAILED 抽取失败（文件仍可用，只是无法全文检索与溯源定位）/ SKIPPED_TOO_LARGE 超过 50MB 按规则跳过（§13.7.4 第 6 条）。🔴 与 qlzg_task.status 是两件事：那个说执行跑到哪了，这个说这份资料现在有没有正文可用。前端「解析中…」的判据是本列，不是任务表'
        AFTER `text_content`,
    ADD COLUMN `extract_error` varchar(1000) NULL DEFAULT NULL
        COMMENT '抽取失败原因（MATERIAL_EXTRACT_FAILED 的第二个占位符）。🔴 刻意不复用 qlzg_task.error_msg：任务行会被 reaper 清理、会因重试产生多行，而资料面板要显示的是「这份资料现在为什么没有正文」这个当前事实'
        AFTER `extract_status`,
    ADD COLUMN `sha256` varchar(64) NULL DEFAULT NULL
        COMMENT '🔴 文件内容的 SHA256（小写十六进制 64 位）。秒传去重的判据（§13.7.2 ③ / POST /qlzg/material/check-digest）：命中本租户下已存在的摘要即复用 infra_file，一个字节都不传，🔴 但仍要落一条 bytes=0 的计量流水——「没花钱」和「没记录」在客户眼里是两件事。🔴 由服务端在 confirm 时用 HEAD 拿到的字节流算，不信前端报的数（与 file_size 同一条纪律，§1.9 第三步）；前端报的那一份只用于 check-digest 的预查，两者不一致时以服务端为准并抛错'
        AFTER `file_size`;

-- 🔴 秒传查询的主路径：同租户下按摘要命中。
--    刻意带 tenant_id 打头而不是 sha256 打头：跨租户去重在语义上是错的 ——
--    A 机构传过的产权证被 B 机构秒传命中，等于 B 拿到了 A 的文件引用，
--    而 infra_file 的 presign-get 签发前要比对 tenant_id（§1.9 B2），
--    于是 B 会得到一条「记录在、下载 403」的资料行。
ALTER TABLE `qlzg_material`
    ADD INDEX `idx_tenant_sha256` (`tenant_id` ASC, `sha256` ASC) USING BTREE
        COMMENT '🔴 秒传去重查询路径。tenant_id 打头是刻意的：跨租户命中会得到「记录在、下载 403」的悬空资料行';

-- -----------------------------------------------------------------------------
-- 2. qlzg_material.text_content：全文索引（中文要 ngram parser）
-- -----------------------------------------------------------------------------
-- 🔴 必须 WITH PARSER ngram：InnoDB 的默认全文分词按空格与标点切，
--    中文没有空格，一整句会被当成一个 token，检索「不动产权证」命中不了。
--    ngram 按 ngram_token_size（本机实测 = 2）切成二字滑窗，中文才可用。
-- ⚠️ 代价一：ngram 的索引体积明显大于英文全文索引（每个二字组合都是一个 token），
--    一份产权证 OCR 后几千字，几十万份资料的索引不是小数目。
--    这是 §13.7.4 第 6 条要给 50MB 以上文件跳过抽取的另一个理由。
-- ⚠️ 代价二：🔴 ngram 检索必须用 MATCH ... AGAINST，不能用 LIKE。
--    LIKE '%xx%' 不走全文索引，在 mediumtext 上是全表扫描 ——
--    「加了索引但代码还在用 LIKE」是本仓头号缺陷「配了但不生效」的又一个形状。
ALTER TABLE `qlzg_material`
    ADD FULLTEXT INDEX `ft_text_content` (`text_content`) WITH PARSER ngram
        COMMENT '🔴 正文全文检索（§11.1.2 用途①）。中文必须 ngram parser，且查询侧只能用 MATCH AGAINST，用 LIKE 等于这个索引白建';

-- -----------------------------------------------------------------------------
-- 3. qlzg_task.type：补 EXTRACT
-- -----------------------------------------------------------------------------
-- 🔴 03 的 COMMENT 里列了 8 种类型，漏了 EXTRACT，而 §13.7.4 第 2 条明写
--    「抽取走异步任务（qlzg_task type=EXTRACT）」。
--    列本身是 varchar 不是 enum，所以这不是「改约束」，只是把注释里的事实源补全 ——
--    注释往往是下一个人理解「这一列为什么存在」的唯一线索（agents.md 里的同一条纪律）。
ALTER TABLE `qlzg_task`
    MODIFY COLUMN `type` varchar(32) NOT NULL
        COMMENT '任务类型：EXTRACT 资料正文抽取（§13.7.4，I1）/ SINGLE_GENERATE / BATCH_GENERATE 批量父任务 / BATCH_SHARD 子任务 / IMPORT_CASE / ARCHIVE / EXPORT / FEEDBACK 精度回填待办 / REINDEX 标的投影重建';

-- =============================================================================
-- 自检：跑完应当看到 3 个新列 + 1 个普通索引 + 1 个全文索引，且 EXTRACT 在注释里
-- =============================================================================
-- SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_material'
--    AND COLUMN_NAME IN ('sha256', 'extract_status', 'extract_error');
-- SELECT INDEX_NAME, INDEX_TYPE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
--   FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_material'
--    AND INDEX_NAME IN ('idx_tenant_sha256', 'ft_text_content')
--  GROUP BY INDEX_NAME, INDEX_TYPE;
-- SHOW VARIABLES LIKE 'ngram_token_size';   -- 期望 2
-- =============================================================================
