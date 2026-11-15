-- =============================================================================
-- 启凌智估增量脚本 46：param_schema 的 8 个「估价方法适用性」报告字段
--
-- 归属：阶段 3 C-4b-4（compose 接线）。补的是 method_applicability_table
--       那 4 行 × 3 列（理论上是否适用 / 客观上是否适用 / 理由）的**数据源**。
--
-- 🔴 为什么必须有这个脚本（缺口是实测出来的，不是推测）：
--    method_applicability_table 是 Delivery.BOTH —— 两份交付物**都要**这张表
--    （参照件 tech.txt:470、result.txt:521），而 QlzgReportTableBuilder 的
--    javadoc 与 QlzgReportTableBuilderTest:365 都钉着「四种方法一律出行，
--    **不适用的也要有理由**」（《房地产估价规范》要求把选与不选的理由都写清；
--    参照件里成本法与假设开发法两行各带 4~5 行论证）。
--    但全仓**没有任何一处**提供这 4 个理由与 8 个布尔值：
--      · param_schema 的 42 项（脚本 36/44/45 之后 118 项）里没有；
--      · section_schema 的 S07-2..S07-5 四个子节的 field_keys 是各方法的**测算输入**
--        （net_operating_income / capitalization_rate / income_result；
--         replacement_cost / condition_rate / cost_result；
--         development_value / development_cost / hypo_result），不是适用性论证；
--      · qlzg_calc_result 只有「跑了哪几个方法」（participants），
--      · qlzg_phrase 是**模板句**，不是本报告的值。
--    于是这张表今天压根不进模型 —— QlzgReportRenderModel.putTable:159 只在
--    「整张表为 null / 空」时往 missing 里加一条，键被整个跳过，
--    poi-tl 的 ClearHandler 把占位符清成空白。**纸上没有这张表，全程 200、无异常。**
--
-- 🔴 三条被否决的替代方案（写下来是为了不让下一个人重新提一遍）：
--    ① 由「这个方法跑了没有」推两个布尔值 —— **被参照件证伪**：
--       收益法那一行是「理论适用 / 客观不适用」，而它**没有**被跑。
--       推导会得到「理论不适用」，与专业判断相反。
--    ② 复用 S07-2..S07-5 渲出来的 section_body —— 同上，那四节的 field_keys
--       是测算输入，照它渲出来的是「净收益：【缺值】」这类行，不是论证。
--    ③ 只印方法名、理由一律【缺值】 —— 那不是可交付物。R55（BLOCK）会拦下定稿，
--       而即便不拦，一份「不适用」却不写理由的报告违反 GB/T 50291。
--
-- 🔴 为什么两个布尔值合成【一个】ENUM 项（3 个取值），而不是两个 BOOLEAN 项：
--    「理论不适用、但客观适用」是**无意义**的组合（客观上能不能做，前提是理论上该做），
--    两个独立布尔值能把它写出来，而写出来的那一行在纸上读作
--    「不适用 | 适用」—— 客户会当成排版错误，评审会当成结论矛盾。
--    三个取值恰好是三种合法状态，**非法状态写不出来**（与纠正 26 的 Delivery 枚举同一条理由）。
--    🔴 取值用**中文**不用内部码：库里 6 个 ENUM 项有 4 个是中文
--       （right_type / usage / orientation / decoration），只有 area_type 与
--       condition_rate_method 用码。判据是「这个值会不会被人直接读到」——
--       报告字段工作台显示的就是 value_str 原文，用码的话评估师看到 BOTH_APPLICABLE，
--       而这一格要的正是他的专业判断。
--
-- 🔴 跑法（本仓纪律，不带这个参数中文会变 mojibake，且可能报 ERROR 1406 Data too long）：
--      mysql --default-character-set=utf8mb4 -h 127.0.0.1 -P 3306 -uroot -p123456 \
--            -D ainb-professional-init < 2026-11-09-qlzg-46-method-applicability-report-fields.sql
--
-- 🔴 跑完必须重启后端（改了 param_schema 的词汇表，QlzgCategoryServiceImpl 对品类定义有缓存）。
--
-- 🔴 执行序（在脚本 45 那条的基础上插一位）：
--      35 → 36 → 37 → 44 → 45 → 46 → 38 → 39 → 40 → 41 → 42 → 43
--    一条硬依赖：**必须在 36 之后**（36 的自检把 total_items 钉成 96，
--    本脚本先跑会让它变 104 而恒红）。与 44 / 45 之间没有依赖，
--    但三个都是「往 param_schema 末尾追加」，按编号跑最省心。
--
-- ⚠️ 本脚本**不含 DDL**，全是 UPDATE，所以可以整份包进
--    `START TRANSACTION … ROLLBACK` 做 dry-run（脚本 45 因为带 ALTER TABLE
--    必须拆两段，见它的头部注释）。
--
-- 🔴 幂等：JSON_MERGE_PRESERVE 对数组是拼接，数据库层没有任何唯一约束替我们响，
--    所以闸必须自己写（下面那句 JSON_SEARCH）。跑两遍之后仍然只有 8 项。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. 8 个 REPORT_FIELD 项：4 个方法 ×（判定 + 理由）
--
--    🔴 键名由 QlzgValuationMethodEnum 的 code 机械派生：
--       `method_applies_` + code.toLowerCase()，理由是那一半再加 `_reason`。
--       于是「码 → 键名」只有**一个**来源（那个枚举），装配方不需要一张手写的映射表 ——
--       手写映射表漏一个方法的表现是**那张表少一行**，而少一行的形状是
--       「四种方法只论证了三种」，纸上看不出来（读者不知道少的是哪一个）。
--       四个码：MARKET_COMPARISON / INCOME_APPROACH / COST / HYPOTHETICAL_DEVELOPMENT
--       = QlzgValuationMethodEnum 里标着「全部属房地产」的那四个 MVP 方法。
--       🔴 最长的键 method_applies_hypothetical_development_reason 是 45 字符，
--          在 ATTR_KEY_MAX_LENGTH=64 之内（parseParamSchema 会校，超了报 CATEGORY_SCHEMA_INVALID）。
--
--    🔴 刻意**不进** section_schema 的任何 field_keys（与脚本 44 的纪律 5、45 的同一条同源）：
--       QlzgPlatformTemplateFactory.writeSection:691-695 会给**每一个**被声明的键
--       印一行「labelOf(item)：{{键}}」。这 8 项是**表格单元格**的数据，
--       进了 field_keys 的后果是正文里多印 8 行「比较法适用性判定：{{…}}」，
--       而那张表就在同一节的下面 —— 同一件事说两遍，正是决策 1 要消灭的形状。
--       ✅ 不进 field_keys 也**不影响可填性**：
--          QlzgReportFieldServiceImpl.allowedFieldKeys:1187 是
--          「param_schema 全部键 ∪ frozenSchema.declaredFieldKeys()」的**并集**，
--          所以在 param_schema 里就够填了。
--       ✅ 也不影响章节归属：deriveSection:1268 对「没有任何节声明它」的键返回 **null**，
--          而 null 是**合法的孤儿**态（:1255-1260 的 javadoc 举的先例是报告编号、
--          价值时点、机构名 —— 它们住在 Word 页眉与封面表里，不在正文任何一节）。
--       ✅ 也不触发 S99 补位节：writeFallbackSection:780 遍历的是
--          QlzgTemplateGateB.requiredFieldsFor，那一句头一个判断就是
--          `!Boolean.TRUE.equals(item.getRequired()) → continue`。
--
--    ⚠️ required=false 是**硬要求**，三条理由：
--       ① 闸 B 的 checkReverse:288 只遍历 requiredFieldsFor（= required=true），
--          标 true 会给**每一份存量报告**的模板加 8 个必填位 ——
--          已发布的平台模板字节里没有这 8 个占位符，于是闸 B 恒报
--          8 条 MISSING_REQUIRED_FIELD，报告永远发不出去；
--       ② 一个恒红的闸会被下一个人直接删掉，连同它守的那条规则一起（风险表 #35）；
--       ③ 这四个方法的适用性论证**只在比较法报告里**是四行俱全，
--          将来别的品类可能只论证两个方法，标 true 就把品类间差异写死了。
--
--    ⚠️ 刻意**不给** indexed / default_strategy / clause_ref / bound_rules / factor_group：
--       库里既有的 6 个 REPORT_FIELD 项这四列全是 NULL（只有 valid_period 有
--       default_strategy=BASE_DATE_PLUS_ONE_YEAR，因为它的值真能从价值时点算出来）。
--       这 8 项的值是评估师的**专业判断**，没有任何东西能替他算，
--       所以给 default_strategy 就等于发明一个「系统替他判断适用性」的假象。
--       🔴 clause_ref 留空也躲开一件事：脚本 35 的自检 5.8 会查 section_schema 的
--          clause_ref 指不指得到 qlzg_standard_clause 的真行，
--          而库里 33 行准则**没有**一行讲方法适用性论证 ——
--          写一个指不到的 clause_ref 就是造一条悬空引用。
--
--    🔴 追加在数组**末尾**（理由见脚本 44 的纪律 1，已按纠正 28 就地更正过：
--       不是归档指纹，是标的表单与详情页的字段顺序）。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'method_applies_market_comparison', 'label', '比较法适用性判定',
              'type', 'ENUM', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT',
              'options', JSON_ARRAY('理论与客观均适用', '理论适用但客观不适用', '理论与客观均不适用')),
  JSON_OBJECT('key', 'method_applies_market_comparison_reason', 'label', '比较法适用性理由',
              'type', 'STRING', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT'),

  JSON_OBJECT('key', 'method_applies_income_approach', 'label', '收益法适用性判定',
              'type', 'ENUM', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT',
              'options', JSON_ARRAY('理论与客观均适用', '理论适用但客观不适用', '理论与客观均不适用')),
  JSON_OBJECT('key', 'method_applies_income_approach_reason', 'label', '收益法适用性理由',
              'type', 'STRING', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT'),

  JSON_OBJECT('key', 'method_applies_cost', 'label', '成本法适用性判定',
              'type', 'ENUM', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT',
              'options', JSON_ARRAY('理论与客观均适用', '理论适用但客观不适用', '理论与客观均不适用')),
  JSON_OBJECT('key', 'method_applies_cost_reason', 'label', '成本法适用性理由',
              'type', 'STRING', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT'),

  JSON_OBJECT('key', 'method_applies_hypothetical_development', 'label', '假设开发法适用性判定',
              'type', 'ENUM', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT',
              'options', JSON_ARRAY('理论与客观均适用', '理论适用但客观不适用', '理论与客观均不适用')),
  JSON_OBJECT('key', 'method_applies_hypothetical_development_reason', 'label', '假设开发法适用性理由',
              'type', 'STRING', 'scope', 'REPORT_FIELD', 'required', false, 'field_kind', 'TEXT')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'method_applies_market_comparison', NULL, '$[*].key') IS NULL;

-- =============================================================================
-- 自检
--
-- 🔴 一律**按键查**、不按位置查（脚本 45 的纪律，理由写在它的「自检」段里：
--    位置式自检只在「本脚本是最后一个词汇表脚本」时成立）。
-- 🔴 batch 模式下**空结果集连表头都不输出**，所以「期望 0 行」的自检
--    要通过「什么都没有打出来」来读，不要以为命令失败了。
-- =============================================================================

-- 自检 1：8 项都在，形状如声明。期望 8 行。
--         🔴 这一条同时是幂等闸的证据：跑两遍仍然只有 8 行。
--            若返回 16 行，说明闸写错了 —— 而闸写错的失效方向是
--            「同一份 param_schema 里出现两个同名键」，MySQL 的 json 列**允许**
--            这种数组，parseParamSchema 的 `!keys.add(key)` 会抛
--            CATEGORY_SCHEMA_INVALID，于是**整个品类不可用**（不是只坏一张表）。
--         🔴 options 那一列必须声明成 **JSON** 而不是 VARCHAR(255)：
--            JSON_TABLE 的标量列路径遇到一个**数组**时给的是 NULL（不是报错、
--            也不是数组的文本），于是「四个判定项各带 3 个取值」这件事
--            会显示成四行 options=NULL —— 与「忘了写 options」长得一模一样，
--            而 parseParamSchema 对 ENUM 缺 options 是**抛**
--            CATEGORY_SCHEMA_INVALID 的（:358-362），也就是说那一屏 NULL
--            读作「品类已经不可用了」，方向整个反了。实测踩过一次。
SELECT jt.item_key, jt.label, jt.type, jt.scope, jt.required, jt.field_kind, jt.options
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key   VARCHAR(64) PATH '$.key',
       label      VARCHAR(64) PATH '$.label',
       type       VARCHAR(16) PATH '$.type',
       scope      VARCHAR(32) PATH '$.scope',
       required   BOOLEAN     PATH '$.required',
       field_kind VARCHAR(16) PATH '$.field_kind',
       options    JSON        PATH '$.options'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key LIKE 'method\_applies\_%'
ORDER BY jt.item_key;

-- 自检 2：🔴 这 8 个键【一个都没有】出现在 section_schema 里。期望 1 行、两列都是 NULL。
--         这一条守的是上面那段「不进 field_keys」的纪律，而它的失效方向是
--         **正文里多印 8 行「标签：{{键}}」**：模板发布成功、闸 B 全绿、
--         Word 照排、无任何异常，只有客户翻到「四、估价方法适用性分析」那一节
--         才看见同一件事被说了两遍（一遍是行、一遍是表）。
--         🔴 用 JSON_SEARCH 扫**整份** section_schema，而不是照脚本 35 那样
--            按 `$.nodes[*]` / `.children[*]` / `.children[*].children[*]` 分三层走：
--            三层写法对**第四层**是盲的（脚本 35 的自检也有这个限制，
--            而 2.0 的树最深恰好三层，所以它今天够用）。这一条要回答的是
--            「以后有人加了一层子节、顺手把这 8 个键声明进去」——
--            那时候三层写法会**静默变绿**，而 JSON_SEARCH 与深度无关。
--         ⚠️ 搜索串里的 `_` 是 JSON_SEARCH 的单字符通配符，所以它同时也会匹配
--            `methodXappliesY…` 这种形状。这里**刻意不转义**：本条的期望是 NULL，
--            匹配面放宽只会让它更容易红，不会让它假绿。
--         ⚠️ 需要脚本 35 已经跑过（section_schema 升到 2.0）；
--            35 之前跑本脚本的话这一条同样返回 NULL，也就是**恒绿而没证明任何事** ——
--            所以执行序把 35 排在最前，而 dry-run 一律带上 35。
SELECT JSON_SEARCH(section_schema, 'one', 'method_applies_%')          AS anywhere_in_section_schema,
       JSON_SEARCH(section_schema, 'all', 'method_applies_%')          AS all_matches
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 3：4 个判定项的 options 逐字相同、且各带 3 个取值。
--         期望 1 行：distinct_options = 1、items = 4、min/max_option_count 都是 3。
--         🔴 这一条不是洁癖：装配方（QlzgReportTableAssembler）把这 3 个中文取值
--            映射成两个布尔值，映射表在 QlzgMethodApplicabilityEnum 里。
--            四项各写一份 options 的话，改一项忘改另外三项的形状是
--            「收益法那一格能选一个别的三项选不到的值」，
--            而那个值认不出来时装配方按纪律渲成【缺值】—— 一张四行的表少一格，
--            R55（BLOCK）拦下定稿，报错指向「缺值」而真因在品类定义。
--         🔴 option_count 钉成 3 是钉「非法状态写不出来」这件事本身：
--            加到 4 个取值就意味着有人把「理论不适用、客观适用」放回来了，
--            而那一行在纸上读作「不适用 | 适用」，客户当排版错、评审当结论矛盾。
--            真要加，先回去改 QlzgMethodApplicabilityEnum 与它的测试。
--         ⚠️ CAST(... AS CHAR)：JSON 列不能直接进 COUNT(DISTINCT …)
--            （MySQL 报 "BLOB/JSON column used in key specification"）。
SELECT COUNT(DISTINCT CAST(jt.options AS CHAR)) AS distinct_options,
       COUNT(*)                                 AS items,
       MIN(JSON_LENGTH(jt.options))             AS min_option_count,
       MAX(JSON_LENGTH(jt.options))             AS max_option_count
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key',
       options  JSON        PATH '$.options'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN ('method_applies_market_comparison', 'method_applies_income_approach',
                      'method_applies_cost', 'method_applies_hypothetical_development');

-- 自检 4：计数。期望 total_items = 126、report_field_items = 14、subject_attr_items = 98。
--         🔴 这一条是「46 有没有把 36 / 44 / 45 的成果弄丢」的检查 ——
--            JSON_MERGE_PRESERVE 理论上只追加，但一份写错的 SET
--            （漏了 `param_schema` 那一侧）会**整列覆盖**。
--            那时自检 1 仍然绿（它只查自己那 8 项），而 53 个因素项、
--            20 个描述项、2 个法定优先受偿项一起消失 ——
--            失效形状是**整份报告的表格印满【缺值】**，而不是报错。
--         数值的来历：42（脚本 06）+ 54（脚本 36：53 因素 + 1 证载终止日期）
--                    + 20（脚本 44）+ 2（脚本 45）+ 8（本脚本）= 126。
--         REPORT_FIELD：6（脚本 06）+ 8（本脚本）= 14。
--         SUBJECT_ATTR：22 + 54 + 20 + 2 = 98（本脚本不加 SUBJECT_ATTR）。
SELECT JSON_LENGTH(param_schema) AS total_items,
       (SELECT COUNT(*) FROM JSON_TABLE(param_schema, '$[*]'
          COLUMNS (sc VARCHAR(32) PATH '$.scope')) x WHERE x.sc = 'REPORT_FIELD')  AS report_field_items,
       (SELECT COUNT(*) FROM JSON_TABLE(param_schema, '$[*]'
          COLUMNS (sc VARCHAR(32) PATH '$.scope')) y WHERE y.sc = 'SUBJECT_ATTR')  AS subject_attr_items,
       (SELECT COUNT(*) FROM JSON_TABLE(param_schema, '$[*]'
          COLUMNS (sc VARCHAR(32) PATH '$.scope', fg VARCHAR(32) PATH '$.factor_group')) z
         WHERE z.fg IS NOT NULL)                                                  AS factor_items
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 5：脚本 44 / 45 的键抽查仍在。期望 4 行。
--         ⚠️ 抽查而不是全列：44 那 20 个键名已由脚本 45 的自检 4 逐字钉过，
--            在这里再抄一遍就是**第三份**拷贝（而拷贝会过期，见纠正 28 的教训）。
--            这里只取每个脚本一个代表键，够回答「那一列还在不在」。
SELECT jt.item_key
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (item_key VARCHAR(64) PATH '$.key')) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN ('cert_end_date',                -- 脚本 36 的代表
                      'land_boundary',                 -- 脚本 44 的代表
                      'mortgage_secured_claim_amount', -- 脚本 45 的代表
                      'method_applies_cost_reason')    -- 本脚本的代表
ORDER BY jt.item_key;
