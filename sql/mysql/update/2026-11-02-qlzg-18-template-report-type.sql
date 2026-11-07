-- =============================================================================
-- 启凌智估（qlzg）增量脚本 18：qlzg_template 补 report_type 列
-- =============================================================================
-- 事实源：QlzgReportTypeEnum（TECHNICAL / RESULT / CALC_SHEET）；
--          QlzgTemplateDO.reportType 的 javadoc
-- 前置依赖：04（qlzg_template 建表）
-- 迭代：I4（I4-b 模板设计器后端）
--
-- -----------------------------------------------------------------------------
-- 注意：这一列为什么必须补，缺了它会出什么事
-- -----------------------------------------------------------------------------
-- 《房地产估价规范》要求一次评估出【两份】Word：给评审会看的技术报告（约 40 页）
-- 与给委托方看的结果报告（约 2 页）。§11.17.4 因此要求 MVP 交付 2 份平台公共模板，
-- 而 qlzg_report 有 report_type 列、qlzg_template 【没有】。
--
-- 后果链条上没有一处会报错：
--   QlzgReportServiceImpl.createReport(reportType, templateId, ...) 两个参数各走各的，
--   谁也不查谁。于是拿一份 TECHNICAL 模板去建一份 RESULT 报告【完全可行】——
--   报告行建出来了、章节实例化成功了、渲染也成功了，
--   交付给委托方的是一份 40 页的技术报告。
--   而委托方要的两页纸永远不会出现，也没有任何日志说这件事发生过。
--
-- 🔴 补上这一列之后，createReport 才能断言「模板的 report_type 与报告的 report_type 相同」，
--    不同就抛 TEMPLATE_REPORT_TYPE_MISMATCH。
--
-- 🔴 与脚本 15 / 17 同一条纪律：增量脚本只能往前走，不回头改 04。
--    改 04 恰好会制造「表存在、但形状是旧的」这种静默状态 ——
--    01 的 CREATE TABLE 刻意不带 IF NOT EXISTS 就是为了不让它通过。

-- -----------------------------------------------------------------------------
-- 第 1 节：加列
-- -----------------------------------------------------------------------------
-- 🔴🔴 NOT NULL 且【刻意不给 DEFAULT】，这一条是本脚本的全部要点。
--    给了 DEFAULT 'TECHNICAL' 的话，任何漏写这一列的 INSERT 都会静默变成技术报告模板，
--    而「结果报告模板被建成了技术报告模板」的表现是：
--      委托方收到 40 页 —— 一个内容正确、类型错误的交付物。
--    这类缺陷不会被任何测试抓到（数据是「合法」的），只会在交付现场被发现。
--    不给默认值，漏写就在 INSERT 那一刻炸（严格模式下报
--    Field 'report_type' doesn't have a default value），错误在写代码的人手上，
--    而不是在客户手上。
--
-- ⚠️ 取值域是 QlzgReportTypeEnum，但 🔴 CALC_SHEET 不允许出现在本列里：
--    计算成果表是 Excel（fastexcel + Java 注解模型，§11.11.1），
--    因为它必须是可编辑的真公式（=案例表!C5），模板化做不到 —— 见 §11.17.10 的负面清单。
--    这一条不在库里加 CHECK 约束（加一档交付物就得 ALTER），
--    由 Java 侧拦：建报告时 CALC_SHEET 走 QlzgCalcSheetExporter 而不是模板路径
--    （REPORT_TYPE_CALC_SHEET_NOT_CREATABLE），建模板时 CALC_SHEET 直接拒。
--
-- 🔴 不建索引：本表极小（每家机构几份到几十份模板），
--    按 category_code + is_published 走现有的 idx_category_published 再过滤 report_type
--    就够了。为几十行的表加一个三列索引，代价是每次发布多维护一个索引，收益是零。
ALTER TABLE `qlzg_template`
    ADD COLUMN `report_type` varchar(16) NOT NULL COMMENT '交付物类型，取值见 QlzgReportTypeEnum：TECHNICAL 技术报告 / RESULT 结果报告。注意：NOT NULL 且【刻意无默认值】—— 给了默认值的话漏写这一列的 INSERT 会静默变成技术报告模板，而后果是委托方收到 40 页而不是 2 页，内容正确、类型错误，任何测试都抓不到。注意：CALC_SHEET 不允许出现在本列，计算成果表是 Excel 真公式、不走 docx 模板，由 Java 侧拦（脚本 18 补的列）' AFTER `category_code`;

-- 🔴 存量行：本脚本执行时库里 qlzg_template 是 0 行（I4-b 才开始写模板），
--    所以无对象可回填。写下来是为了下次有人在有数据的库上跑本脚本时不要顺手猜：
--    一份已有的模板是技术报告还是结果报告，只能由上传它的人回答，
--    从 template_name 里猜（含「技术」二字就算 TECHNICAL）会把
--    「XX机构技术报告模板(2025修订)」这类名字判对、把「住宅抵押估价报告」判错，
--    而判错的那一份从此再也建不出结果报告。
--    真有存量行时，ALTER 会给它们填空串（MySQL 对 ADD COLUMN 用隐式默认值，
--    不受严格模式约束），于是那一行【任何类型都不匹配】—— 这是诚实的：
--    它逼着人去补，而不是悄悄选一个。

-- -----------------------------------------------------------------------------
-- 第 2 节：自检（跑完肉眼核对）
-- -----------------------------------------------------------------------------

-- 2.1 列必须已存在、NOT NULL、且 COLUMN_DEFAULT 为 NULL。
--     期望：1 行，IS_NULLABLE = NO，COLUMN_DEFAULT = NULL，has_no_default = 1
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT,
       (COLUMN_DEFAULT IS NULL) AS has_no_default
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_template'
  AND COLUMN_NAME = 'report_type';

-- 2.2 位置必须在 category_code 之后（AFTER 子句生效）。期望：report_type
SELECT COLUMN_NAME
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_template'
  AND ORDINAL_POSITION = (SELECT ORDINAL_POSITION + 1
                          FROM information_schema.COLUMNS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'qlzg_template'
                            AND COLUMN_NAME = 'category_code');

-- 2.3 存量行里不允许有空串或 CALC_SHEET。期望：0 行
SELECT id, template_name, report_type
FROM `qlzg_template`
WHERE report_type = ''
   OR report_type NOT IN ('TECHNICAL', 'RESULT');

-- 🔴 2.1 与 2.3 查的是 information_schema.COLUMNS.COLUMN_COMMENT 之外的列，
--    但本脚本的 COMMENT 一律不用表情符号：MySQL 8 的 COLUMN_COMMENT 本身是 utf8mb3，
--    4 字节字符存不下、会静默变成 ?，且不可修（详见 AGENTS.md 与脚本 09 / 15 / 17）。
--    要标「这里有坑」就用「注意：」。
-- 🔴 跑本脚本一律带 --default-character-set=utf8mb4，否则中文 COMMENT 也会一起坏。
