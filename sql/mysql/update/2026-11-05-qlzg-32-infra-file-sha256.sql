-- =============================================================================
-- 启凌智估（qlzg）增量脚本 32：给 infra_file 补 sha256 列（内容摘要）
-- =============================================================================
-- 事实源：FileServiceImpl#uploadFile（唯一手里有字节的写入路径）、
--          QlzgReportComposeServiceImpl（成文产物经 FileApi#uploadFile 落库）、
--          QlzgCalcSheetExporter（计算成果表同一条路）、
--          V5 §19.2.1 D1 判据②、§11.12 D11 判据④（file_manifest 逐项有 sha256）
-- 前置依赖：01（infra_file 加 tenant_id / biz_type 两列）、28（file 反查索引）
-- 迭代：I6（I6-g 收尾 / M-2 验收）
--
-- 与脚本 09 / 15 / 17 / 18 / 20 / 21 / 22 / 23 / 31 同一条纪律：增量脚本只能往前走，
-- 不回头改 01（01 里那两条 ALTER 已经跑过，改它恰好会制造「列存在、但形状是旧的」这个静默状态）。
--
-- -------------------------------------------------------------------------------------
-- 第 1 节：为什么非补不可 —— 平台此前【记录不了】一份产物的摘要
-- -------------------------------------------------------------------------------------
-- V5 §19.2.1 D1 判据② 逐字：「导出的 docx 与 xlsx 在另一台机器能打开，
-- 且 sha256 与平台记录一致」。
--
-- 实测（2026-11-05）SHOW COLUMNS FROM infra_file 得到 14 列：
--   id config_id name path url type size creator create_time updater update_time
--   deleted tenant_id biz_type
-- —— 没有任何摘要列。SHOW COLUMNS FROM qlzg_report 得到 41 列，
-- 也没有 sha / hash / digest 中任何一个。全仓只有两处存了摘要：
--   qlzg_material.sha256（上传件，客户端在 prepare 时申报、服务端在抽取后回填）
--   QlzgArchiveDO（I31 归档清单，MVP 里那张表恒为空）
--
-- 于是判据② 不是「没验过」，是【当前 schema 下根本无法验】：
-- 报告成文之后 word_file_id / excel_file_id 指向 infra_file 的一行，
-- 而那一行只知道「多大」，不知道「是什么内容」。
-- 交付给委托方的一份法定报告，机构无法向任何人证明
-- 「你手上这一份与我们签发的那一份是同一份字节」——
-- 而这恰恰是《资产评估法》第 28 条交付物的最基本的可核验性。
--
-- 同一件事在 I31 会再撞一次：归档清单 file_manifest 按 D11 判据④ 要「逐项有 sha256」，
-- 而清单里的每一项都是一个 file_id。没有这一列，I31 要么现读对象存储算摘要
-- （架构守卫 A2 禁止在两个 Job 之外调 FileClient#getContent），要么写不出清单。
--
-- -------------------------------------------------------------------------------------
-- 第 2 节：为什么只给【一条】写入路径填值，另两条刻意留 NULL
-- -------------------------------------------------------------------------------------
-- FileServiceImpl 有三条写入路径，本列只由第一条填：
--
-- ① uploadFile(byte[] content, ...)：字节此刻在服务端堆里，DigestUtil.sha256Hex(content)
--    是【服务端自己算出来的】，所以它是一个证据。报告成文、计算成果表导出、
--    资料中转上传、模板样例渲染、案例佐证上传全走这一条。
--
-- ② createFile(FileCreateReqVO)：前端直传的回调，请求体整个由客户端拼。
--    🔴 刻意不收 sha256 —— 客户端申报的摘要不是证据。收了它的后果是
--    「一份内容与摘要不符的文件在库里有一条看起来很可信的摘要」，
--    那比 NULL 坏得多：NULL 说的是「不知道」，一个假的摘要说的是「知道，且是这句话」。
--    这与同一个方法里 bizType 刻意不从 reqVO 取、
--    以及计量 D10 判据④「以服务端 HEAD 的字节数为准」是同一条纪律。
--
-- ③ createFile(FileRegisterReqDTO)：登记一个字节已经在桶里的文件（presign 直传的第二步）。
--    服务端手里同样没有字节，理由与 ② 相同。infra 之外目前无调用方。
--
-- 直传件要摘要，正确的做法是【事后从存储读回来算一次】并单独留痕，
-- 而不是把客户端送来的字符串存进这一列。那属于 I31 的归档动作，本脚本不做。
--
-- -------------------------------------------------------------------------------------
-- 第 3 节：存量行一律留 NULL，不回填
-- -------------------------------------------------------------------------------------
-- 回填要从对象存储把每一个文件读回来，而部分字节可能已经不在
-- （延迟物删的窗口内被 Job 清掉、或桶被人工动过）。
-- 为一批历史行开一个「读回全部文件字节」的口子，代价是凿穿架构守卫 A2
-- （脚本 31 第 2 节 (c) 已经就同一件事否决过一次同样的做法），
-- 而收益只是让那些行的摘要从「不知道」变成「知道」。
-- NULL 是诚实的：它说的是「这一行写入时平台还没有记录摘要」。
-- 界面与验收脚本对 NULL 一律显示「—」，不显示成 0、也不显示成空串。
--
-- COMMENT 里不用表情符号（MySQL 8 的 information_schema.COLUMNS.COLUMN_COMMENT
-- 本身是 utf8mb3，4 字节字符存不进去，会变成一个 ?，与客户端字符集无关且不可修）。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 第 4 节：补列
-- -----------------------------------------------------------------------------
-- 放在 size 之后：size 与 sha256 是同一类东西 —— 对【内容】的描述，
-- 而 name / path / url 是对【位置】的描述。
-- 不加索引：全仓没有任何一处按 infra_file.sha256 查行
-- （资料秒传查的是 qlzg_material.sha256，那张表自己有索引，见脚本 28）。

ALTER TABLE `infra_file`
    ADD COLUMN `sha256` varchar(64) NULL DEFAULT NULL COMMENT '文件内容的 SHA-256 十六进制摘要（小写，64 字符）。注意：只由服务端手里有字节的那一条写入路径填（FileServiceImpl#uploadFile），前端直传回调与 presign 登记两条路一律留 NULL —— 客户端申报的摘要不是证据，存进来等于让一份内容与摘要不符的文件在库里有一条看起来很可信的摘要。注意：NULL 表示这一行写入时平台还没有记录摘要（脚本 32 之前的存量行全部如此，刻意不回填，回填要读回全部文件字节、会凿穿架构守卫 A2），界面与验收脚本对 NULL 显示破折号而不是空串。用途：M-2 验收 D1 判据②「导出的 docx 与 xlsx 的 sha256 与平台记录一致」、I31 归档清单 file_manifest 逐项摘要' AFTER `size`;

-- -----------------------------------------------------------------------------
-- 第 5 节：自检
-- -----------------------------------------------------------------------------

-- 5.1 列存在、可空、类型对
-- 期望：1 行，COLUMN_TYPE = varchar(64)，IS_NULLABLE = YES，COLUMN_DEFAULT = NULL
SELECT ORDINAL_POSITION, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'infra_file'
  AND COLUMN_NAME = 'sha256';

-- 5.2 它确实落在 size 之后（AFTER 生效了）
-- 期望：三行按 ORDINAL_POSITION 升序是 size / sha256 / creator
SELECT ORDINAL_POSITION, COLUMN_NAME
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'infra_file'
  AND COLUMN_NAME IN ('size', 'sha256', 'creator')
ORDER BY ORDINAL_POSITION;

-- 5.3 存量行全是 NULL（本脚本一行数据都不改）
-- 期望：nonnull = 0，total = 库里 infra_file 的行数
SELECT SUM(`sha256` IS NOT NULL) AS nonnull,
       COUNT(*)                  AS total
FROM `infra_file`;

-- 5.4 COMMENT 里的中文没有变成 mojibake（跑本脚本时漏了 --default-character-set=utf8mb4 会在这里露出来）
-- 期望：cmt_has_qmark = 0，cmt_len 是一个三位数。注意：本列 COMMENT 刻意不含任何 4 字节字符，
--       所以带对参数跑出来应该一个 ? 都没有；出现 ? 说明客户端字符集不是 utf8mb4
-- ⚠️ 这一条【不能】写成聚合查询：sql_mode=only_full_group_by 下
--    SUM(...) 与 CHAR_LENGTH(COLUMN_COMMENT) 同列会直接报 ERROR 1140，
--    而报错的位置在脚本末尾 —— 前面的 ALTER 已经生效了，
--    于是「跑失败了」与「跑成功了但自检没跑完」在退出码上长得一模一样。
SELECT (COLUMN_COMMENT LIKE '%?%')  AS cmt_has_qmark,
       CHAR_LENGTH(COLUMN_COMMENT)  AS cmt_len
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'infra_file'
  AND COLUMN_NAME = 'sha256';
