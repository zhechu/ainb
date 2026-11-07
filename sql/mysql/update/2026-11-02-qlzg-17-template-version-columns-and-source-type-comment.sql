-- =============================================================================
-- 启凌智估（qlzg）增量脚本 17：模板版本补两列 + 报告字段 source_type 注释补 PARAM
-- =============================================================================
-- 事实源：QlzgTemplateVersionDO（sectionSchemaVersion / sampleRenderFileId 两个字段
--          的 javadoc 里已经写着「脚本 17 补的列」）；
--          QlzgReportFieldSourceTypeEnum（七个取值，DDL 注释只列了六个）
-- 前置依赖：04（qlzg_template_version / qlzg_report_field 建表）
-- 迭代：I4（I4-a 报告域基础层）
--
-- -----------------------------------------------------------------------------
-- 注意：这两列为什么必须现在补，而不是等用到它们的那一步再补
-- -----------------------------------------------------------------------------
-- Java 侧的 DO 已经声明了这两个字段，而 MyBatis-Plus 的默认策略是
-- 「实体有、库里没有」→ 运行期抛 BadSqlGrammarException（Unknown column）。
-- 编译期看不出来，启动期也看不出来，第一次真跑一次「发布模板」才炸 ——
-- 而那时评估师已经上传完 docx、填完映射、点了发布按钮。
--
-- 反过来「库里有、DO 没有」是安全的（MP 只 SELECT 实体声明的列），
-- 所以本脚本只加列、不删列，跑在任何版本的库上都不会让旧代码起不来。
--
-- 🔴 与脚本 15 同一条纪律：增量脚本只能往前走，不回头改 04。
--    改 04 恰好会制造「表存在、但形状是旧的」这种静默状态 ——
--    01 的 CREATE TABLE 刻意不带 IF NOT EXISTS 就是为了不让它通过。

-- -----------------------------------------------------------------------------
-- 第 1 节：qlzg_template_version 补两列
-- -----------------------------------------------------------------------------

ALTER TABLE `qlzg_template_version`
    ADD COLUMN `section_schema_version` varchar(32) NULL DEFAULT NULL COMMENT '注意：该版实例化自哪一版 qlzg_category.section_schema。与 section_schema_snapshot 不重复 —— JSON 快照里也有 schema_version 这个键，但按它筛「哪些模板版本还绑在 1.0 上」就得写 JSON_EXTRACT，而那走不了索引。品类章节树一升级，这条查询是「通知哪些机构改模板」的唯一入口（脚本 17 补的）' AFTER `section_schema_snapshot`,
    ADD COLUMN `sample_render_file_id` bigint NULL DEFAULT NULL COMMENT '注意：该版的样例渲染件，弱引用 infra_file.id。发布时用样例数据真渲染出来的那一份。设计器第 4 步的预览就是它（预览必须是真渲染，不是 HTML 模拟）；归档时直接引用，30 年后不用重渲染就能比对版式；它同时是闸 B 第 3 道（渲染预演）的输入 —— 扫它里面残留的双花括号，那是唯一能抓住跨 run 拆裂的一道（脚本 17 补的）' AFTER `seal_position`;

-- 🔴 section_schema_version 上建索引，因为它的存在理由就是「按它筛」：
--    本表现有的两个索引都以 template_id 打头，而这条查询恰恰是【跨模板】的
--    （「全平台还有哪些版本绑在 RE_MORTGAGE_RES-1.0 上」），前缀断了就是全表扫。
--    表很小（每个模板几十版 × 几个模板），全表扫今天也不慢 ——
--    但 DO 的 javadoc 写着「它必须是能跑的」，而一句没有索引支撑的断言
--    迟早会变成「查一次要 30 秒于是没人查」。
ALTER TABLE `qlzg_template_version`
    ADD INDEX `idx_section_schema_version` (`section_schema_version` ASC) USING BTREE;

-- 🔴 存量行这两列是 NULL，不回填：
--    section_schema_version 只能从 JSON 快照里的 schema_version 键猜，
--    而 sample_render_file_id 是「发布那一刻真渲染出来的文件」，根本无从猜起。
--    NULL 诚实地说「这一版没有样例件」，设计器会显示「尚未生成预览」；
--    一个猜出来的 file_id 会让预览打开一份不属于这一版的 Word。
--    实测本脚本执行时库里 qlzg_template_version 是 0 行（I4-b 才开始写），
--    所以这一段目前无对象；写下来是为了下次有人在有数据的库上跑本脚本时不要顺手回填。

-- -----------------------------------------------------------------------------
-- 第 2 节：qlzg_report_field.source_type 的注释补上 PARAM
-- -----------------------------------------------------------------------------
-- 🔴 只改注释，不改列的类型与可空性（varchar(16) NOT NULL，无默认值）。
--    枚举 QlzgReportFieldSourceTypeEnum 有七个取值，脚本 04:412 的注释只列了六个 ——
--    漏的是 PARAM（参数）。
--
-- 🔴 注释漏一个取值不是小事：这一列是【八类溯源】在字段侧的投影，
--    而下一个人判断「一个值能不能标成 PARAM」时，看的是库里的注释
--    （Java 枚举他未必找得到，而 SHOW CREATE TABLE 一定看得到）。
--    注释里没有 PARAM，他就会把「基准地价 3200 元/㎡」标成 MANUAL ——
--    于是 R36（参数有依据）查不到这一格，而那一格的值其实来自政府公布的基准地价表。
--    表现是「明明有依据的数被复核判成没依据」，排查方向会整个跑到参数库上去。
--
-- ⚠️ 顺带记一条：source_type 是 NOT NULL 且【没有默认值】，这是刻意的 ——
--    它把「字段行的诞生点」钉死在「值被确定下来的那一刻」。
--    一个没有值的字段行在这一列上无值可写，于是它在库里根本表示不出来。
--    I4-a 因此只实例化 qlzg_report_section，一行 qlzg_report_field 都不建；
--    字段行随 I4-d 的填值路径一起产生。

ALTER TABLE `qlzg_report_field`
    MODIFY COLUMN `source_type` varchar(16) NOT NULL COMMENT '值的来源，七个取值（QlzgReportFieldSourceTypeEnum 是唯一权威）：MANUAL 人工 / PHRASE 话术 / CALC 测算 / PARAM 参数 / EXTRACT 资料抽取 / AI 生成 / DEFAULT 默认值。三档（M0/M1/M2）共用这一列。注意：NOT NULL 且无默认值是刻意的 —— 它把字段行的诞生点钉在「值被确定下来的那一刻」（脚本 17 把注释里漏掉的 PARAM 补上）';

-- -----------------------------------------------------------------------------
-- 第 3 节：自检（跑完肉眼核对这三条）
-- -----------------------------------------------------------------------------

-- 3.1 两列必须已存在且可空。期望：2 行，IS_NULLABLE 都是 YES
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_template_version'
  AND COLUMN_NAME IN ('section_schema_version', 'sample_render_file_id');

-- 3.2 新索引必须在。期望：1 行，cols = section_schema_version
SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_template_version'
  AND INDEX_NAME = 'idx_section_schema_version'
GROUP BY INDEX_NAME;

-- 3.3 source_type 必须仍然 NOT NULL、无默认值，且注释里含 PARAM。
--     期望：1 行，IS_NULLABLE = NO，COLUMN_DEFAULT = NULL，has_param = 1
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT,
       (COLUMN_COMMENT LIKE '%PARAM%') AS has_param
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_report_field'
  AND COLUMN_NAME = 'source_type';

-- 🔴 3.1 与 3.3 查的是 information_schema.COLUMNS.COLUMN_COMMENT，
--    而 MySQL 8 里这一列本身是 utf8mb3 —— 所以本脚本的 COMMENT 一律不用表情符号
--    （4 字节字符存不下，会静默变成 ?，且不可修）。
--    要标「这里有坑」就用「注意：」，与脚本 09 / 15 / 16 同一条口径。
