-- =============================================================================
-- 启凌智估（qlzg）增量脚本 28：给「文件 → 业务行」的反查补四个索引
-- =============================================================================
-- 事实源：QlzgFileAccessServiceImpl#resolveClaimantId 的三个分支，
--          以及它们各自调的 QlzgMaterialMapper#selectFirstClaimantByFileId、
--          QlzgReportMapper#selectFirstClaimantByAnyFileId、
--          QlzgCaseMapper#selectFirstVisibleClaimantByEvidenceFileId
-- 前置依赖：03（qlzg_case 建表）、04（qlzg_report 建表）、12（qlzg_case 的召回索引）
-- 迭代：I6（I6-c 直下签发 POST /qlzg/file/presign-get）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 同一条纪律：增量脚本只能往前走，
--    不回头改 03 与 04 —— 那两个 CREATE TABLE 刻意不带 IF NOT EXISTS，
--    为的就是不让「表存在、但形状是旧的」静默通过。
--
-- 🔴 跑法（本仓每一个增量脚本都一样）：
--      mysql -uroot -p --default-character-set=utf8mb4 -D ainb-professional-init < 本文件
--    不带 --default-character-set 时本机（Windows）客户端送的是 gbk，
--    中文会整个变成 mojibake；本脚本只建索引、不写 COMMENT，所以影响不到内容，
--    但第 3 节的自检输出会被打花。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：为什么这四个索引是【本次交付的一部分】，不是「以后再说」
-- -------------------------------------------------------------------------------------
-- §1.9 B1 要求 presign-get 端点做「资源权限校验」。而 infra_file 上【没有 biz_id 列】
-- （只有 config_id / name / path / url / type / size / biz_type / tenant_id），
-- 所以「这个文件属于哪一条业务记录、那条记录归谁看」这件事只能【反查】：
-- 拿着 fileId 去 qlzg_material / qlzg_report / qlzg_case 三张表里找认领它的那一行。
--
-- 🔴 反查不是一个可选的实现细节，它是授权判据本身：
--    让前端传 bizId 进来，等于把授权判据交给调用方的一句声明，
--    而声明错了【不报错】—— 只是把别人项目里的文件签了出去，两边都拿到 HTTP 200。
--    所以「反查很慢」这个后果不能靠「那就别反查了」来消除，只能靠索引。
--
-- 🔴 而它慢得很实在（2026-11-04 实测本库 information_schema.STATISTICS）：
--    qlzg_report 上只有 idx_project / idx_subject / idx_status / idx_template_version /
--    idx_finalized_at / uk_tenant_report_no / PRIMARY 七个索引，
--    word_file_id / excel_file_id / pdf_file_id 三列【一个索引都没有】；
--    qlzg_case 上只有 idx_recall / idx_recall_hard / idx_community / idx_source /
--    idx_transaction_date / idx_verified / uk_tenant_fingerprint / PRIMARY，
--    evidence_file_id 【也没有】。
--    三张表里只有 qlzg_material 有 idx_file（脚本 03 就建好了）。
--
-- 🔴 三列 OR 起来的反查在 MySQL 里不会退化成「三次索引查找取并集」，
--    它没有索引可用，于是走全表扫，而且扫的是【宽行】：
--      qlzg_case 有 attrs / location 两个 JSON 列，
--      而案例库是本仓唯一一张能靠【一次 Excel 导入】就长两万行的表（脚本 12 的头里记着量级）。
--    LIMIT 1 管不住这件事 —— 它管的是「拉进堆的行数」，
--    不管「为了找到那几行要读多少页」。只有 LIMIT 1 的话 MySQL 沿主键顺序扫，
--    最坏情形仍然是把整张表读完，而它的表现是「点一次『查看原件』转圈几十秒」，
--    看起来完全不像是一次下载。
--
-- ⚠️ 这条路上每一次点击都会走一遍：直下签发不是批处理，是【同步的、用户正在等的】那一次。
--    一个几十秒的授权反查会让前端超时重试，重试又各自扫一遍全表 —— 越点越慢。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：为什么【不】顺手给 qlzg_report_version 的三列也建索引
-- -------------------------------------------------------------------------------------
-- QlzgReportMapper#selectFirstClaimantByAnyFileId 刻意【不】查版本表：
-- 历史版本的原件属于「报告作业台」那侧的端点（它手里有 reportId，能直接判
-- 「这一版属不属于这份报告」），把版本表并进通用反查的代价是多一条跨表 OR，
-- 换来的是一个【谁也不知道该给谁看】的入口 —— 版本列表页现在并不提供下载按钮。
-- 既然没有查询走它，给它建索引就是白付写入开销：
-- qlzg_report_version 是只增不改的表，但每次成文都要往里插一行，
-- 每多一个索引就多一次索引维护，而本仓一次评估最多出两份 Word（TECHNICAL / RESULT）。
-- 🔴 真要加版本原件的下载，加在作业台那侧，别在这里放宽 —— 那时再补索引也不迟。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：索引的形状
-- -------------------------------------------------------------------------------------
-- 单列、非唯一、USING BTREE，与相邻索引一致。
-- 🔴 【不加 tenant_id 前缀】：三个反查都已经在 WHERE 里由租户插件（qlzg_case 是
--    applyVisibility 手写的那一份）限定了租户，而 fileId 是全局唯一的
--    （infra_file.id 是自增主键），加上 tenant_id 只会让索引变宽、
--    且对「跨租户越权」没有任何额外防护 —— 那道防护在 FileApi#getFileList 那一步就做完了。
-- ⚠️ 【非唯一】：一个文件可以被多行认领（资料的秒传 reuseToken、案例的整批导入共用一份
--    来源说明文件），建成 UNIQUE 会让第二次上传直接报 1062，而那是合法操作。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 第 1 节：qlzg_report 的三个交付物文件编号列
-- -----------------------------------------------------------------------------

ALTER TABLE `qlzg_report`
    ADD INDEX `idx_word_file` (`word_file_id` ASC) USING BTREE,
    ADD INDEX `idx_excel_file` (`excel_file_id` ASC) USING BTREE,
    ADD INDEX `idx_pdf_file` (`pdf_file_id` ASC) USING BTREE;

-- -----------------------------------------------------------------------------
-- 第 2 节：qlzg_case 的佐证文件编号列
-- -----------------------------------------------------------------------------

ALTER TABLE `qlzg_case`
    ADD INDEX `idx_evidence_file` (`evidence_file_id` ASC) USING BTREE;

-- -----------------------------------------------------------------------------
-- 第 3 节：自检
-- -----------------------------------------------------------------------------

-- 3.1 四个索引都建出来了，各只有一列
-- 期望：4 行，index_count 全为 1
SELECT TABLE_NAME, INDEX_NAME, COUNT(*) AS index_count,
       GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols,
       MAX(NON_UNIQUE) AS non_unique
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND ((TABLE_NAME = 'qlzg_report' AND INDEX_NAME IN ('idx_word_file', 'idx_excel_file', 'idx_pdf_file'))
    OR (TABLE_NAME = 'qlzg_case'   AND INDEX_NAME = 'idx_evidence_file'))
GROUP BY TABLE_NAME, INDEX_NAME
ORDER BY TABLE_NAME, INDEX_NAME;
-- 🔴 non_unique 必须是 1（非唯一）。若为 0，说明有人把它建成了 UNIQUE ——
--    那样第二次上传同一份字节（资料秒传）或第二次整批导入（案例共用来源说明文件）
--    会直接报 1062 Duplicate entry，而这两件事都是合法操作

-- 3.2 🔴 反查确实走上了索引，而不是全表扫
-- 期望：第一条 type = index_merge、key = idx_word_file,idx_excel_file,idx_pdf_file；
--       第二条 type = ref、key = idx_evidence_file。两条都不许是 ALL
-- 🔴 这一节是本脚本唯一能证明「第 1 节那笔账真的付掉了」的地方：
--    索引建出来≠用得上，三列 OR 起来的查询有可能被优化器判成
--    「还不如全表扫」（index_merge 的代价估算在低基数列上会翻车）。
--    若这里 type = ALL，说明索引白建，要改成三条单列查询在 Java 侧取第一个非空
-- ✅ 实测（2026-11-04，本库 5 行报告 / 0 行案例）：
--    qlzg_report 走的是 index_merge + Using union(三个索引) + Using filesort，
--    qlzg_case 走的是 ref + Using index（覆盖索引，连表都不回）。
--    ⚠️ filesort 是 ORDER BY id 带来的，作用在 index_merge 取回的那几行上，
--       不是全表排序 —— 一个 fileId 最多被一份报告的三列之一指着，量级是个位数
EXPLAIN SELECT `id` FROM `qlzg_report`
WHERE (`word_file_id` = 1 OR `excel_file_id` = 1 OR `pdf_file_id` = 1)
ORDER BY `id` ASC LIMIT 1;

EXPLAIN SELECT `id` FROM `qlzg_case`
WHERE `evidence_file_id` = 1
ORDER BY `id` ASC LIMIT 1;

-- 3.3 48 条规则的种子集没有被本脚本碰过（启用面 29 / 19 / 48）
-- 期望：enabled_1 = 29，enabled_0 = 19，total = 48
-- 🔴 这个数【不是】脚本 22 / 23 里那个 28 / 20：脚本 27 把 R31 翻成了 enabled = 1
--    （先摘事实、再翻 enabled，那两条纪律都在 27 的头里）。
--    ⚠️ 抄上一个脚本的期望值是这类自检最容易漂的地方 ——
--    抄过来的数在它自己那个脚本里是对的，在这里就是错的，
--    而它错的方向恰好是「让人以为本脚本动了规则表」
SELECT SUM(`enabled` <> 0) AS enabled_1,
       SUM(`enabled` = 0)  AS enabled_0,
       COUNT(*)            AS total
FROM `qlzg_review_rule`;
