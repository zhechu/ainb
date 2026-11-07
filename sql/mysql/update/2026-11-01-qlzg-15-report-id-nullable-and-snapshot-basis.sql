-- =============================================================================
-- 启凌智估 增量脚本 15：放开 report_id 的 NOT NULL + 给参数快照补 source_type / basis
--
-- 执行：mysql --default-character-set=utf8mb4 -u root -p ainb-professional-init < 本文件
-- 🔴 必须带 --default-character-set=utf8mb4。本机（Windows）mysql 客户端不带这个参数时
--    默认送的是 gbk：中文 COMMENT 完好，但 4 字节字符（🔴 这类）静默变成 ?（HEX 3F）。
--    脚本 03 / 10 / 11 已经中过这个招，库里那几批表的 🔴 全是 ?。
--
-- 🔴 按纪律「增量脚本只能往前走」：不改已经跑过的 03 / 04，改形状就再加一个编号。
--
-- -----------------------------------------------------------------------------
-- 第 1 节：为什么放开 report_id 的 NOT NULL
-- -----------------------------------------------------------------------------
-- 方案 V5 的 §11.3（参数库与口径冻结）与 §11.4（测算引擎）两节标题上都写着
-- 「（I3，全档）」，而这两节里有两条**硬要求**：
--
--   §11.3.1  🔴 回退路径必须存进 qlzg_provenance（source_type=PARAM，
--            locator 写明「按辖区回退：330106 → 330100 命中」）。
--            参数取值被质询时，「你为什么用杭州市的资本化率而不是西湖区的」
--            是一个真实会被问到的问题。
--   §11.4.3  qlzg_calc_result 必须记录 combine_type / weights /
--            determination_reason / deviation_rate —— 法第 26 条「综合分析」的落地。
--
-- §15.1 的 I3 行也把这两条列进了交付物（「回退路径写 locator」「结果确定」），
-- 并要求「R08–R11 + R31–R36 生效」——R08/R09 读 calc.*，R31 读
-- cases.selectedUntraceableCount（判据是 qlzg_provenance 至少有一条带
-- origin_url 或 snapshot_file_id），R35/R36 读 params.*。
--
-- 🔴 而 I3 里一张 qlzg_report 行都不会有：报告由 I4（M0 零 AI 成稿 + 报告模板
--    设计器 + 话术库）创建，全仓目前没有任何 QlzgReport* 的 Java 类。
--    M0 的作业流（§11.6.1）里，「实例化章节树」发生在立项那一步，而章节树挂在
--    qlzg_report_section 上、需要 report_id —— 所以 report 行的诞生点在 I4。
--
-- 于是脚本 04 建表时给这两张表定的 report_id NOT NULL，与 V5 把它们排在 I3
-- 直接冲突：I3 要么写不进去（抛 SQLException），要么给 report_id 填一个假值
-- —— 而那会在 I4 上线时变成一批**指向不存在报告**的孤儿行，且它们看起来是正常数据。
--
-- 🔴 判这是 DDL 自身的不一致，不是「V5 排错了迭代」，依据是同一个脚本 04 里
--    另外两张**同族**表的口径：
--      qlzg_calculation.report_id      bigint NULL DEFAULT NULL   （04:157）
--      qlzg_param_snapshot.report_id   bigint NULL DEFAULT NULL   （03:722）
--    这两张表允许「先有测算 / 先有冻结快照、后有报告」，正是因为报告绑定发生在
--    成文那一步。而 qlzg_calc_result（一次测算的结果确定）与 qlzg_provenance
--    （一条测算参数的溯源）在时间线上与 calculation **同一刻**产生 ——
--    §11.3.2 明写冻结时机是「qlzg_calculation 创建时」。
--    同一刻产生的四张表，两张可空两张非空，没有能自圆其说的理由。
--
-- 🔴 对价（不是白拿的）：放开之后，「report_id 为 NULL 的行」成为一个**必须被
--    回填**的中间态。回填义务写成方法而不是注释 —— QlzgCalculationService 与
--    QlzgProvenanceService 各有一个 bindReport(...)，I4 建报告时调它。
--    只写注释的后果是 I4 那个人根本不知道有这批行，它们会永远是 NULL，
--    而「按报告查溯源」查出来是空的，表现是报告里的数字**没有**溯源批注，
--    HTTP 200、无异常。
-- =============================================================================

-- 1.1 qlzg_calc_result.report_id 放开
ALTER TABLE `qlzg_calc_result`
    MODIFY COLUMN `report_id` bigint NULL DEFAULT NULL COMMENT '报告编号，→ qlzg_report.id。注意：可空：结果确定与 qlzg_calculation 同一刻产生（§11.3.2 的冻结时机），而报告行要到 I4 成文才有；I4 建报告时调 bindReport(...) 回填，脚本 15 放开的';

-- 1.2 🔴 补 idx_subject：回填与 I3 自己的读路径都要按标的查
--     现有唯一的索引是 idx_report_subject(report_id, subject_id)，
--     report_id 为 NULL 时按 subject_id 查用不上它（subject_id 是第二列，前缀断了）。
--     I3 的「结果确定」页就是按标的查的：一个标的下可能跑过比较法与收益法两次测算，
--     页面要列出它们并让评估师选综合方式。
ALTER TABLE `qlzg_calc_result`
    ADD INDEX `idx_subject` (`subject_id` ASC) USING BTREE;

-- 1.3 qlzg_provenance.report_id 放开
ALTER TABLE `qlzg_provenance`
    MODIFY COLUMN `report_id` bigint NULL DEFAULT NULL COMMENT '所属报告，→ qlzg_report.id。注意：可空：§11.3.1 要求 I3 就把参数回退路径写进本表的 locator，而报告行要到 I4 才有；I4 建报告时调 bindReport(...) 回填，脚本 15 放开的';

-- 🔴 这里**刻意不加新索引**：回填 CALC 类走现有 idx_source(source_type, source_id)
--     （source_id 就是 calculation.id）；回填 PARAM 类走
--     qlzg_param_snapshot.provenance_id → 按主键 IN (...) 查，PK 就是索引。
--     曾经想过加一个 (id, source_type)，那是个废索引 —— id 已经是主键，
--     任何以 id 打头的二级索引都用不上，只会白占写入成本。

-- -----------------------------------------------------------------------------
-- 第 2 节：为什么给 qlzg_param_snapshot 补 source_type / basis
-- -----------------------------------------------------------------------------
-- §11.3.2 的原话是「把它用到的每一个参数**连值带依据**写一份快照」，
-- 而同一段接着解释了这张表存在的理由：
--   「报告出稿后参数库变了，报告里的数字不能跟着变 —— 否则 15 年后翻档案，
--    报告结论无法复现」（脚本 03:714-717 的表头注释一字不差地抄了这段）。
--
-- 🔴 但脚本 03 建的列里只有「值」（frozen_value_num / _str / _json），
--    **没有「依据」**：source_type（来源类型）与 basis（取值依据）都只在
--    qlzg_param 上，而那张表正是快照要防的那个「会被改」的东西。
--
-- 后果不是理论上的，R36 就读它（脚本 07:747-755）：
--   expr：params.noSourceTypeCount == 0 && !params.allKeyParamsExpertGuide
--   description：每个进入测算的 qlzg_param_snapshot.source_type 不得为空；
--                全部关键参数都是 EXPERT_GUIDE → WARN
-- 🔴 R36 的描述**直接点名了 qlzg_param_snapshot.source_type 这一列**，而它不存在。
--    loader 要么回联 qlzg_param（那就读到了**今天**的 source_type，不是冻结那一刻的
--    —— 参数从 GOVERNMENT 改成 ORG_INTERNAL 之后，一份三年前的报告会被今天的规则
--    判成另一档，而 R36 是 WARN，没人会注意到它变了），
--    要么恒填中性值（那 R36 永远为空真，而「永远为空的规则」比没有规则更坏：
--    复核清单上它一直绿着，评估师会以为自己的参数依据是齐的）。
--
-- 🔴 allKeyParamsExpertGuide 这半边还连着 §4.7 的优先级纪律：
--    EXPERT_GUIDE（专家指引）永不升级为 BLOCK。一份报告的全部关键参数都来自
--    专家指引，意味着它的每一个数字都只有「建议」级别的支撑 ——
--    这件事必须在复核时被说出来，而说出来要求 source_type 是**冻结的**。
--
-- basis 一并补上的理由：§11.3.1 说「取值依据被质询时」要能答，
-- 而 basis 存的是「哪个文件、哪一页、哪次测算」（脚本 03:695 的列注释）。
-- 只冻 source_type 不冻 basis 的话，15 年后能看到「这是政府发布的」，
-- 却看不到「是哪一个文件」—— 那正好是质询要问的那一半。

ALTER TABLE `qlzg_param_snapshot`
    ADD COLUMN `source_type` varchar(16) NULL DEFAULT NULL COMMENT '注意：来源类型快照（STANDARD / GOVERNMENT / EXPERT_GUIDE / ORG_INTERNAL / MARKET），取自冻结那一刻的 qlzg_param.source_type。R36 判的就是这一列；不冻它就得回联 qlzg_param，那读到的是**今天**的来源类型（脚本 15 补的）' AFTER `frozen_value_json`,
    ADD COLUMN `basis` varchar(1000) NULL DEFAULT NULL COMMENT '注意：取值依据快照（哪个文件、哪一页、哪次测算），取自冻结那一刻的 qlzg_param.basis。§11.3.2 要求「连值带依据」，只冻值不冻依据的话 15 年后能看到来源类型却答不出是哪个文件（脚本 15 补的）' AFTER `source_type`;

-- 🔴 存量行（本脚本执行前就有的快照）这两列是 NULL。不回填：
--    回填只能从 qlzg_param 今天的值猜，而「猜出来的冻结值」比 NULL 更坏 ——
--    NULL 至少诚实地说「这一列当时没冻」，loader 会按纪律把它当中性值处理并
--    让整个复核运行 FAILED（脚本 07:162-176 的硬纪律 a：变量解析不到不得当未命中），
--    而一个猜出来的值会让 R36 静默通过。
--    ⚠️ 实测本脚本执行时库里 qlzg_param_snapshot 是 0 行（I3 才开始写），
--    所以这一段目前无对象；写下来是为了下次有人在有数据的库上跑本脚本时不要顺手回填。

-- -----------------------------------------------------------------------------
-- 第 3 节：自检（跑完肉眼核对这三条）
-- -----------------------------------------------------------------------------

-- 3.1 两列都必须已可空。期望：2 行，IS_NULLABLE 都是 YES
SELECT TABLE_NAME, COLUMN_NAME, IS_NULLABLE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND ((TABLE_NAME = 'qlzg_calc_result' AND COLUMN_NAME = 'report_id')
    OR (TABLE_NAME = 'qlzg_provenance' AND COLUMN_NAME = 'report_id'));

-- 3.2 快照的两列必须已存在。期望：2 行
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_param_snapshot'
  AND COLUMN_NAME IN ('source_type', 'basis');

-- 3.3 新索引必须在。期望：qlzg_calc_result 有 idx_subject，qlzg_provenance 有 idx_id_source
SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND ((TABLE_NAME = 'qlzg_calc_result' AND INDEX_NAME = 'idx_subject')
    OR (TABLE_NAME = 'qlzg_provenance' AND INDEX_NAME = 'idx_id_source'))
GROUP BY TABLE_NAME, INDEX_NAME;
