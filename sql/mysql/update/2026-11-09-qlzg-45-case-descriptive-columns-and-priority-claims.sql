-- =============================================================================
-- 启凌智估增量脚本 45：qlzg_case 的 8 个描述列 + param_schema 的 2 个法定优先受偿键
--
-- 归属：阶段 3 C-4b-4（compose 接线）的**数据侧**那一半。
--       另一半是 Java 侧的 QlzgReportTableAssembler（「行标签 → 取值来源」）。
--       两者必须同批交付：只跑脚本不接线，纸上照旧印【缺值】；
--       只接线不跑脚本，QlzgCaseDO 的 8 个字段读出来恒为 null（列不存在时
--       MyBatis 不报错，SELECT * 少几列而已）—— 两种都是静默的。
--
-- 🔴 跑法（本仓纪律，不带这个参数中文会变 mojibake，且可能报 ERROR 1406 Data too long）：
--      mysql --default-character-set=utf8mb4 -h 127.0.0.1 -P 3306 -uroot -p123456 \
--            -D ainb-professional-init < 2026-11-09-qlzg-45-case-descriptive-columns-and-priority-claims.sql
--
-- 🔴 跑完必须重启后端（本脚本改了 qlzg_case 的形状与 param_schema 的词汇表，
--    而 QlzgCategoryServiceImpl 对品类定义有缓存）。
--
-- 🔴 执行序（与编号**不一致**，这一条是本脚本新增的约束）：
--      35 → 36 → 37 → 44 → 45 → 38 → 39 → 40 → 41 → 42 → 43
--    两条硬依赖：
--    ① **必须在 36 之后**：36 的自检把 total_items 钉成 96（42 + 53 + 1）。
--       本脚本先跑会让那个数变成 98，于是 36 的自检**恒红** ——
--       而一个在正确加载上恒红的自检会被下一个人直接删掉（脚本 44 已栽过一次，
--       见它的自检 3 注释）。
--    ② **必须在 40 之前**：40 灌的 3 条演示案例要往这 8 个新列里写值。
--       反过来跑的话 40 报 ERROR 1054 Unknown column，那一次是**响的**，
--       所以这条依赖不如①危险，但顺序仍然要写下来。
--    📌 于是「脚本号 == 执行序」这个直觉到 45 这里正式作废：
--       35/36/37/44/45 是**形状与词汇表**，38/39/40/41/42/43 是**种子数据**，
--       前一组一律先跑完。44 的头部注释里那句「与 43 无先后关系」仍然成立。
--
-- 🔴 本脚本【只能跑一次】，且刻意**没有**幂等闸：
--    第 1 节的 ALTER TABLE 重跑会报 ERROR 1062 级别的 Duplicate column name。
--    这是想要的行为，与脚本 01 / 37 的「CREATE TABLE 不带 IF NOT EXISTS」同一条纪律：
--    不让「列存在、但类型或注释是旧的」这种状态静默通过。
--    第 2 节的 JSON_MERGE_PRESERVE 有闸（JSON_SEARCH），因为追加 JSON 项
--    **没有**数据库级的唯一约束能替我们响，闸必须自己写。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. qlzg_case 的 8 个描述列
--
--    🔴 这 8 列是报告「可比实例主要情况表」（case_main_table）的行，**不是修正因子**。
--       QlzgReportTableColumns.CASE_MAIN_ROWS 有 22 行，而本表此前只有 13 列喂得上；
--       剩下 9 行里「信息来源」可以由 source_id → qlzg_case_source.source_name 解析，
--       另外 8 行**一个数据源都没有** —— 纸上就是 8 个【缺值】。
--       参照件 tech.txt:520-556 那张表这 8 行是**有真值**的：
--         户型「3室2厅1厨2卫」/ 建筑类型「住宅」/ 权属情况「完全产权，权属明确」/
--         交易方式「中介处协商买卖」/ 付款方式「贷款」/ 融资条件「常规融资」/
--         交易税费负担「各自承担」/ 交易目的「无急买急卖情况」
--
--    🔴 为什么是**加列**，不是塞进本表已有的 attrs（json）：
--       QlzgCaseDO 的类注释是本仓最重的禁令之一（「一份没有事实源的 JSON 一旦被规则读，
--       就再也没有人能说清『这个键合法吗』」），而报告表格读的正是它。
--       两者的失效方向差一个数量级：键名改一个字母 → 那一格**静默**印【缺值】；
--       列名写错 → **编译不过**。
--
--    🔴 为什么不读 qlzg_case_adjustment.case_value（那里确实存着每个案例在每个
--       可比维度上的取值）：
--       ① 「交易方式 / 付款方式 / 融资条件 / 交易税费负担 / 交易目的」**五行**
--          在因素体系里只对应**一项**（factor_transaction_situation 交易情况），
--          读它等于把同一段话印五行；
--       ② 明细行是**按标的**存的（subject_id），同一条案例被两个项目选用时
--          会有两套 case_value，而「这条案例当初是怎么成交的」是案例自己的事实，
--          不该随项目变。
--
--    ⚠️ 8 列一律**可空**：真实案例库里这几项经常查不到（尤其拍卖成交的）。
--       强制必填的结果是评估师编一个「常规融资」填进去 —— 那比【缺值】更坏：
--       【缺值】会被 R55（BLOCK）拦下，编出来的值会一路印进交付给客户的报告。
--
--    ⚠️ AFTER `structure`：让 8 列紧跟既有的 5 个「修正因子」列之后、
--       origin_url 那组溯源列之前。列的物理顺序不影响任何查询
--       （MyBatis-Plus 按名字映射），但它影响 SHOW CREATE TABLE 的可读性 ——
--       下一个读表的人应该看见「描述 → 溯源 → 审计」这个分段。
-- -----------------------------------------------------------------------------
ALTER TABLE `qlzg_case`
    ADD COLUMN `house_layout`         varchar(64)  NULL DEFAULT NULL COMMENT '户型，如「3室2厅1厨2卫」。报告可比实例主要情况表的一行，不是修正因子' AFTER `structure`,
    ADD COLUMN `building_type`        varchar(32)  NULL DEFAULT NULL COMMENT '建筑类型，如「住宅」「别墅」「公寓」。注意：与 purpose（用途）不是一回事' AFTER `house_layout`,
    ADD COLUMN `ownership_condition`  varchar(255) NULL DEFAULT NULL COMMENT '权属情况，如「完全产权，权属明确」。注意：与 right_type（权利性质）不是一回事，后者是召回第 5 层的硬过滤字段' AFTER `building_type`,
    ADD COLUMN `transaction_mode`     varchar(64)  NULL DEFAULT NULL COMMENT '交易方式，如「中介处协商买卖」「拍卖」「协议转让」' AFTER `ownership_condition`,
    ADD COLUMN `payment_mode`         varchar(64)  NULL DEFAULT NULL COMMENT '付款方式，如「贷款」「一次性付款」「分期付款」。与 real_price_restored 配套：非正常付款才需要还原' AFTER `transaction_mode`,
    ADD COLUMN `financing_condition`  varchar(64)  NULL DEFAULT NULL COMMENT '融资条件，如「常规融资」「卖方贴息」「无融资」' AFTER `payment_mode`,
    ADD COLUMN `tax_burden`           varchar(64)  NULL DEFAULT NULL COMMENT '交易税费负担，如「各自承担」「买方包税」。成交价可不可直接比的判据之一' AFTER `financing_condition`,
    ADD COLUMN `transaction_purpose`  varchar(255) NULL DEFAULT NULL COMMENT '交易目的，如「无急买急卖情况」「债务人急于变现」' AFTER `tax_burden`;

-- -----------------------------------------------------------------------------
-- 2. param_schema 的 2 个法定优先受偿键
--
--    QlzgReportTableColumns.SUBJECT_RESULT_ROWS 有 13 行，其中三行是抵押价值的算式：
--      市场价值(万元)
--      已抵押担保债权价值(万元)     ← 本节补的
--      其他法定优先受偿款(万元)     ← 本节补的
--      抵押价值(万元) = 市场价值 − 已抵押担保债权价值 − 其他法定优先受偿款
--    算式来自参照件 result.txt:67-68（《房地产抵押估价指导意见》的口径）。
--    今天这两个减项**没有任何数据源**，于是纸上那一行只能印【缺值】，
--    而「抵押价值」是这份报告存在的**唯一理由** —— 银行拿它定放贷额度。
--
--    🔴 存**元**不存万元，虽然行标签写的是(万元)。三条理由：
--    ① 本系统所有货币值一律是元（transaction_price / transactionPrice /
--       calc_result.final_value / total_price），attrs 里混进一个万元值，
--       失效形状是**10000 倍**的数印在纸上 —— 而它「看起来仍然像个金额」，
--       抵押价值那一行还会跟着错，全程无异常；
--    ② 同一张表的「市场价值(万元)」那一格由 final_value（元）在 Java 侧
--       divide(10000) 得来，两个减项走**同一条**换算路径，四行万元同源；
--       若减项存万元，这一张表就有了两套单位制，
--       而「抵押价值 = 市场价值 − 减项」要在其中一边单独换算 ——
--       那正是造出 10000 倍错误的形状；
--    ③ 精度：万元 + scale 2 = 精确到百元，而一份债权额可能是 1234567.89 元。
--
--    🔴 与「市场价值」那一格不同，这两项**不能**由引擎算出来（引擎不知道
--       这套房子身上挂着几笔抵押、有没有建设工程价款优先权、有没有欠税），
--       所以它们是 SUBJECT_ATTR、default_strategy=FROM_MATERIAL：
--       从委托方给的借款合同 / 他项权证 / 欠税证明里读，读不到就是【缺值】。
--       🔴 **绝不要给它们加 default_value 0**：0 读作「查过了，没有优先受偿款」，
--       而【缺值】读作「没查到」。前者会让抵押价值 = 市场价值，
--       银行照着放款 —— 这是本脚本里唯一一处「填错比不填更危险」的地方。
--
--    ⚠️ required=false：与脚本 44 那 20 项同一条硬要求。
--       标 true 会让**每一份存量报告**在闸 B 上多两个必填位，恒红。
--    ⚠️ indexed=false：这两项不参与召回、不进 qlzg_subject_index 投影。
--    ⚠️ 刻意**不给** factor_group：它们不是可比维度（案例自己的抵押状况
--       与本标的的抵押状况之间没有「修正」这回事），给了就会按纠正 27
--       从标的表单里被藏起来，于是**永远填不进去**。
--    ⚠️ 刻意**不进** section_schema 的 field_keys（与脚本 44 的纪律 5 同源）：
--       它们是表格单元格的数据，只通过 subject_result_table 整体渲染。
--       进了 field_keys 的后果是正文里多印两行「标签：{{键}}」，
--       而那正是决策 1 要消灭的形状。
--
--    🔴 追加在数组**末尾**（JSON_MERGE_PRESERVE 对数组的语义就是拼接）。
--       理由见脚本 44 的纪律 1（**已就地更正过**：不是归档指纹，是两处界面的字段顺序）。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'mortgage_secured_claim_amount', 'label', '已抵押担保债权价值', 'type', 'DECIMAL',
              'unit', '元', 'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'scale', 2, 'rounding', 'HALF_UP',
              'default_strategy', 'FROM_MATERIAL'),
  JSON_OBJECT('key', 'other_priority_claim_amount', 'label', '其他法定优先受偿款', 'type', 'DECIMAL',
              'unit', '元', 'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'scale', 2, 'rounding', 'HALF_UP',
              'default_strategy', 'FROM_MATERIAL')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'mortgage_secured_claim_amount', NULL, '$[*].key') IS NULL;

-- =============================================================================
-- 自检
--
-- 🔴 一律**按键查**、不按位置查。脚本 44 的自检 4 用的是
--    `ord > JSON_LENGTH(param_schema) - 20`（「最后 20 项」），并断言那 20 个键名
--    逐字等于它声明的那一串 —— 那个写法只在「44 是最后一个词汇表脚本」时成立，
--    本脚本一加就把它推翻了。
--    🔴 **准确的失效形状**（已核对 44 的四条自检，不是凭印象）：
--      · 44 的自检 2 是**键式**的（`jt.item_key IN (…20 个…)`），本脚本之后仍然对；
--      · 44 的自检 1 / 3 数的是**总数与重复**（total_items / factor_items /
--        required_true / indexed_true / duplicate_label），本脚本之后 total_items
--        会从 116 变 118、subject_attr 类计数跟着变 —— 那三条会红；
--      · 44 的自检 4 会把 45 的 2 项当成「最后 20 项」里的两项，
--        于是 last_20_keys 变成「44 的第 3..20 项 + 45 的 2 项」，
--        与它写死的那一串不等 —— 会红。
--    ⇒ 也就是说**在 45 之后重跑 44，44 的三条自检会红**。这是可接受的，
--      因为增量脚本**只能往前走**（本仓纪律），44 在它自己的执行序位上跑时
--      那三条都是对的。🔴 但**不要**为了「让 44 能重跑」去改 44 ——
--      它已经写完并 dry-run 通过，而改一份还没跑的脚本的自检，
--      代价是那份 dry-run 证据作废。
--    ⇒ 本脚本的自检 4 **补的是 44 补不到的那一件事**：显式列出 44 那 20 个键名，
--      断言它们在 45 跑完之后**还在**。44 自己的自检回答「44 落地了吗」，
--      这一条回答「45 有没有把 44 的成果弄丢」—— JSON_MERGE_PRESERVE 理论上只追加，
--      但一份写错的 SET（漏了 `param_schema` 那一侧）会**整列覆盖**，
--      那时 44 的 20 项会一起消失，而本脚本的自检 3 仍然绿（它只查自己那 2 项）。
-- =============================================================================

-- 自检 1：8 个新列都在，类型、可空性、默认值都对。期望 8 行。
--         🔴 用 information_schema 而不是 SHOW CREATE TABLE：后者在 batch 模式下
--            输出一整段建表语句，眼睛要在 40 多列里找 8 列。
--         ⚠️ COLUMN_COMMENT 是 utf8mb3，所以注释里的中文能被查出来、
--            但任何 4 字节字符（🔴）都存不进去 —— 这也是本脚本的列注释
--            **一律不带 emoji** 的原因（与脚本 09 的做法一致）。
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_case'
  AND COLUMN_NAME IN ('house_layout', 'building_type', 'ownership_condition',
                      'transaction_mode', 'payment_mode', 'financing_condition',
                      'tax_burden', 'transaction_purpose')
ORDER BY ORDINAL_POSITION;

-- 自检 2：8 个新列的物理位置紧跟 structure。期望 8 行，ordinal_gap 连续。
--         🔴 这一条查的是**可读性**而不是正确性，所以它失败**不要**回头改列 ——
--            改列的代价是 DROP + ADD，会丢数据。它失败只说明「有人已经在
--            structure 之后加过别的列」，那时把这一条的期望值改掉即可。
SELECT c.COLUMN_NAME, c.ORDINAL_POSITION,
       c.ORDINAL_POSITION - s.ORDINAL_POSITION AS ordinal_gap
FROM information_schema.COLUMNS c
JOIN information_schema.COLUMNS s
  ON s.TABLE_SCHEMA = c.TABLE_SCHEMA AND s.TABLE_NAME = c.TABLE_NAME
 AND s.COLUMN_NAME = 'structure'
WHERE c.TABLE_SCHEMA = DATABASE()
  AND c.TABLE_NAME = 'qlzg_case'
  AND c.COLUMN_NAME IN ('house_layout', 'building_type', 'ownership_condition',
                        'transaction_mode', 'payment_mode', 'financing_condition',
                        'tax_burden', 'transaction_purpose')
ORDER BY c.ORDINAL_POSITION;

-- 自检 3：2 个新 param_schema 项的**形状**。期望 2 行，且六列全如声明。
--         🔴 这一条同时是「幂等闸有没有起作用」的证据：
--            跑两遍之后仍然只有 2 行（JSON_SEARCH 挡住了第二次追加）。
--            若它返回 4 行，说明闸写错了 —— 而闸写错的失效方向是
--            「同一份 attrs 里出现两个同名键」，MySQL 的 json 列**允许**这种数组，
--            解析成 List<QlzgParamSchemaItem> 之后是两项，
--            标的表单会长出两个一模一样的格子，评估师填哪个都是猜。
SELECT jt.item_key, jt.label, jt.type, jt.unit, jt.scope,
       jt.required, jt.indexed, jt.scale, jt.rounding,
       jt.default_strategy, jt.factor_group
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key        VARCHAR(64) PATH '$.key',
       label           VARCHAR(64) PATH '$.label',
       type            VARCHAR(16) PATH '$.type',
       unit            VARCHAR(16) PATH '$.unit',
       scope           VARCHAR(32) PATH '$.scope',
       required        BOOLEAN     PATH '$.required',
       indexed         BOOLEAN     PATH '$.indexed',
       scale           INT         PATH '$.scale',
       rounding        VARCHAR(16) PATH '$.rounding',
       default_strategy VARCHAR(32) PATH '$.default_strategy',
       factor_group    VARCHAR(32) PATH '$.factor_group'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN ('mortgage_secured_claim_amount', 'other_priority_claim_amount');

-- 自检 4：🔴 替脚本 44 把它那条位置式自检补回来（理由见上面「自检」段的说明）。
--         期望 20 行，即 44 那 20 个键**都还在**、且一个都没有被本脚本挤掉。
--         ⚠️ 这一条不是「44 跑过了吗」的检查（那由 44 自己的自检负责），
--            而是「45 跑完之后 44 的成果还在吗」—— JSON_MERGE_PRESERVE
--            理论上只追加，但一份写错的 SET（漏了 param_schema 那一侧）
--            会**整列覆盖**，那时 44 的 20 项会一起消失，而本脚本的自检 3
--            仍然绿（它只查自己那 2 项）。
SELECT jt.item_key
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN (
    'land_boundary', 'apportioned_land_area',
    'occupancy_status', 'building_type', 'building_plan_shape', 'unit_count',
    'household_per_unit', 'exterior_wall', 'community_grade', 'floor_plan',
    'facility_other', 'decoration_public_area', 'decoration_condition_rate',
    'right_holder', 'real_estate_unit_no', 'right_category', 'right_other_condition',
    'cert_remark', 'commercial_prosperity', 'surrounding_communities')
ORDER BY jt.item_key;

-- 自检 5：🔴 2 个新键**一个都没有**出现在 section_schema 里（纪律见第 2 节）。
--         期望 2 行，found_in_section_schema 全为 NULL。
--         ⚠️ 与 44 的自检 5 同一条查询形状：JSON_SEARCH 不写路径就是搜整份文档，
--            所以它同时盖住 field_keys、节标题与 clause_ref。
--            命中时它返回一个 JSON 路径串（如 "$.nodes[3].field_keys[1]"），
--            照着那个路径去改 section_schema，**不要**改成把键从本脚本删掉。
--            🔴 但这一条在 35 之前跑没有意义（35 才把 section_schema 升到 2.0），
--            所以它的绿**只在 35 已跑**的前提下才算数。
SELECT jt.new_key,
       JSON_SEARCH(c.section_schema, 'one', jt.new_key) AS found_in_section_schema
FROM qlzg_category c,
     JSON_TABLE(JSON_ARRAY('mortgage_secured_claim_amount', 'other_priority_claim_amount'),
                '$[*]' COLUMNS (new_key VARCHAR(64) PATH '$')) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 6：param_schema 的总项数。
--         🔴 **不写死期望值**，因为本脚本对 35/36/44 的跑没跑是**不可知**的
--            （增量脚本只能往前走，谁先跑谁先落地，而这一列是三个脚本共写的）。
--            写死一个数就会在某一种合法组合下恒红。
--         ⚠️ 参照：都不跑 = 42；只跑 36 = 96；36 + 44 = 116；36 + 44 + 45 = 118。
SELECT JSON_LENGTH(param_schema) AS total_items,
       SUM(JSON_UNQUOTE(jt.scope) = 'SUBJECT_ATTR') AS subject_attr_items,
       SUM(JSON_UNQUOTE(jt.item_key) LIKE 'factor\_%') AS factor_items
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key',
       scope    VARCHAR(32) PATH '$.scope'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 7：中文没有变 mojibake（不带 --default-character-set=utf8mb4 跑就中这一条）。
--         期望 2 行，label 肉眼可读；再期望 8 行，COMMENT 肉眼可读。
--         🔴 与 44 的自检 6 同一条退让：真探测法（真中文 encode('gbk') 之后
--            按 utf-8 解码会失败，mojibake 一定能还原）要写存储过程，
--            这里只把文本打出来给眼睛看，因为行数不多。
SELECT jt.item_key, jt.label, jt.unit
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key',
       label    VARCHAR(64) PATH '$.label',
       unit     VARCHAR(16) PATH '$.unit'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN ('mortgage_secured_claim_amount', 'other_priority_claim_amount');

SELECT COLUMN_NAME, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_case'
  AND COLUMN_NAME IN ('house_layout', 'building_type', 'ownership_condition',
                      'transaction_mode', 'payment_mode', 'financing_condition',
                      'tax_burden', 'transaction_purpose')
ORDER BY ORDINAL_POSITION;
