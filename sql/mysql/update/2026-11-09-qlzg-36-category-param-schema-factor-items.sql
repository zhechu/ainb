-- =============================================================================
-- 脚本 36：住宅抵押品类的 param_schema 补 53 个因素项 + 1 个证载终止日期项
--
-- 归属：启凌智估「可交付报告」这一轮的阶段 1（因素级修正模型）的数据层，
--       与脚本 37（建表 qlzg_case_adjustment）、脚本 41（灌 212 行因素明细）是一组。
--       参照件：C:\code\xpy\住宅测算表.xlsx 的「住宅比较法」sheet 第 30..91 行。
--
-- 🔴 跑法：mysql --default-character-set=utf8mb4 < 本文件
--          本机客户端不带这个参数时默认送 gbk，中文 label 会变成 mojibake 而不报错。
-- 🔴 跑完必须重启后端：QlzgCategoryService 的 schema 解析结果缓在进程内。
--
-- -----------------------------------------------------------------------------
-- 一、这个脚本在补什么
-- -----------------------------------------------------------------------------
-- 参照件的因素表是**三级**结构，而改之前的 param_schema 只有两级能表达的东西：
--
--   类别（5，= chain_param_key = MarketComparisonMethod.CHAIN 的五步）
--     └ 分组（9，= factor_group，纸上的一行小标题）
--         └ 因素项（53，每项一行「对象取值 | 案例取值 | 系数」）
--
-- 53 项在参照件上的分布是 1 / 2 / 10 / 15 / 25（实物那 25 项再分 土地 5 + 建筑物 20）。
-- 区位那 15 项在纸上分四个小标题（位置 6 / 交通 4 / 环境 3 / 配套 2），
-- 实物那 25 项分两个（土地 5 / 建筑物 20），另三个类别**不分**小标题 ——
-- 于是分组有 9 个而修正链只有 5 步，这个不对称是照参照件抄的，不是配错了。
--
-- -----------------------------------------------------------------------------
-- 二、四条写法纪律（每一条都对应一个「全程 200、无异常」的失效形状）
-- -----------------------------------------------------------------------------
-- 纪律 1：**只能追加在数组末尾，不能插在中间。**
--   用 JSON_MERGE_PRESERVE（与脚本 16 同一个手法），不用 JSON_ARRAY_APPEND ——
--   后者要写死下标，而下标会随每次追加漂移。
--   🔴 追加位置不是无关紧要的：CalcContext.subjectAttrs 的**键序**跟着 schema 序走
--   （QlzgSubjectAttrsProcessor#normalize 按 schema 序装配 LinkedHashMap），
--   而那个 map 进 canonicalInputParts() → 进归档指纹。插在中间 = 存量档案指纹全漂移。
--
-- 纪律 2：**53 项一律 required=false。**
--   normalize 对「必填项没填」抛 SUBJECT_ATTR_INVALID。这 53 项的值不落
--   qlzg_subject.attrs（见纪律 3），于是任何一条 required=true 都会让
--   **每一次保存标的**失败 —— 而失败点离这个脚本有十万八千里。
--   🔴 这一条与「参照件的因素表是必填的」不矛盾：因素明细的必填校验在
--   qlzg_case_adjustment 那一侧（QlzgCaseAdjustmentServiceImpl），不在属性那一侧。
--
-- 纪律 3：**值不落 qlzg_subject.attrs，落 qlzg_case_adjustment（脚本 37）。**
--   scope=SUBJECT_ATTR 说的是「这一项描述的是估价对象」，不是「这一项的值存在 attrs 里」。
--   对象自身那一列（参照件的 L/M 两列）存成 case_id = 0 的行。
--   🔴 落进 attrs 会让 R23（S03 正文 vs subject.attrs）多比 53 个键，
--   而 sameValue 只去空白、不做同义归一 —— 种子正文与 attrs 差一个字就 BLOCK，
--   报错文案指向 S03，评估师怎么改都不对。
--   ✅ 反过来，不落 attrs 也保证了 normalize 会**整项跳过**它们
--   （可选键缺值时 continue，不往 map 里放 null），于是 attrs 一个键都不多、
--   指纹逐字节不变 —— 这是纪律 1 的另一半保险。
--
-- 纪律 4：**factor_sort 是全表序（1..53），不是分组内序，也不是类别内序。**
--   🔴 因为参照件里**显示顺序与修正链顺序不是同一个顺序**：
--     纸上从上往下：交易情况 → 市场状况 → 权益状况 → 区位状况 → 实物状况
--     五步修正链　：交易情况 → 市场状况 → 区位　 → 实物　 → 权益
--   若把 factor_sort 定义成「组内从 1 起」，渲染方还需要一个「组的顺序」才能排出全表，
--   而那个顺序没有字段能表达，只能回落到 JSON 数组序 ——
--   正好掉回纪律 1 那条禁令（数组序不是可依赖的表达）。
--   全表序一个数就定完：按 factor_sort 升序走，factor_group 变了出一行小标题，
--   chain_param_key 变了出一行类别合计。
--
-- -----------------------------------------------------------------------------
-- 三、刻意**不**写的键
-- -----------------------------------------------------------------------------
-- · scale / rounding：这 53 项的取值是自由文本（「八成新」「钢混」「2部」），
--   存进 qlzg_case_adjustment.subject_value / case_value 两个 varchar 列，
--   不进 qlzg_subject_index.attr_value_num（indexed=false），没有需要定标的小数。
--   唯一的数值是**系数**，而它的小数位由那一列的 decimal(12,4) 定死、
--   区间由五个 adj_* **PARAM** 项的 range 定死（聚合器从那儿读阈值，不硬编码）。
-- · range / options：一律不用 ENUM。用 ENUM 就得给非空 options
--   （parseParamSchema 第 7 条自检），而参照件只给了**一个**实例的取值，
--   编一份选项清单等于让「临街状况」的合法取值由这个脚本说了算 ——
--   而它其实是机构的判断口径。
-- · clause_ref / bound_rules：MVP 没有对应到条款与规则码的因素，留空。
-- · ref_table_code：只给「楼层」一项写了 ref_floor_price_diff_city。
--   参照件第二张 sheet（成都市区 6 条 + 三圈层 6 条楼层价差）就是它的依据，
--   那张表本身由 A-6 存进 qlzg_param.value_json（scope=PARAM）。
--   🔴 这一列今天没有消费方（QlzgCaseAdjustmentServiceImpl 的 ref_table_code 取自请求 VO，
--   不读 schema），写它是为了「因素明细行能说出这个 102 是照哪张表定的」——
--   否则评估师填的每一个系数都只有 judgement_note 一句话作依据，而 R36 判的正是「有没有依据」。
--
-- -----------------------------------------------------------------------------
-- 四、幂等
-- -----------------------------------------------------------------------------
-- 每条 UPDATE 都带 JSON_SEARCH(param_schema,'one','<本批第一个 key>',NULL,'$[*].key') IS NULL。
-- 🔴 JSON_SEARCH 的第 4 个参数是 escape_char（用不上但必须占位），第 5 个才是路径。
-- 重跑是**空操作**，不是插第二份 —— 插重复键会被 parseParamSchema 的第 2 条自检
-- （key 唯一）拦成 CATEGORY_SCHEMA_INVALID，而那是**整个品类不可用**，
-- 不是一条报错信息。
--
-- 注：文件名日期（11-09）晚于脚本 37（11-08），因为 37 的表形状先定稿。
--     **执行顺序按编号 36 → 37 → 41**，两者互不依赖。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. 交易情况修正（adj_transaction，1 项）
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'factor_transaction_situation', 'label', '交易情况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'TRANSACTION', 'factor_sort', 1, 'chain_param_key', 'adj_transaction')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'factor_transaction_situation', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 2. 市场状况调整（adj_market_time，2 项）
--    🔴 交易日期是 DATE：QlzgRuleFactLoader#nonComparableAttrKeysOf 把 DATE 排除出
--       R23 的可比集合，一个日期字符串本来也不该参与「正文 vs attrs」的字面比对。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'factor_transaction_date', 'label', '交易日期', 'type', 'DATE',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'MARKET_TIME', 'factor_sort', 2, 'chain_param_key', 'adj_market_time'),
  JSON_OBJECT('key', 'factor_price_index', 'label', '价格指数', 'type', 'DECIMAL',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'MARKET_TIME', 'factor_sort', 3, 'chain_param_key', 'adj_market_time')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'factor_transaction_date', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 3. 权益状况调整（adj_equity，10 项）
--    参照件第 39..48 行，四个案例列**取值与系数全同**（一律 100），
--    于是这一类的合计恒为 100 —— 它存在的意义是「逐项声明已核查」，
--    而不是产生修正量。这也是 R36 与估价依据那一节要它的原因。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'factor_planning_condition', 'label', '规划条件', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 4, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_ownership_form', 'label', '共有情况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 5, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_usufruct_right', 'label', '用益物权', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 6, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_land_ownership', 'label', '土地所有权', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 7, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_land_use_control', 'label', '土地使用权管制', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 8, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_security_interest', 'label', '担保物权', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 9, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_tax_arrears', 'label', '拖欠税费情况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 10, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_seizure_restriction', 'label', '查封等限制情况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 11, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_property_management', 'label', '物业管理水平', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 12, 'chain_param_key', 'adj_equity'),
  JSON_OBJECT('key', 'factor_title_clarity', 'label', '权属清晰情况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'EQUITY', 'factor_sort', 13, 'chain_param_key', 'adj_equity')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'factor_planning_condition', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 4. 区位状况调整（adj_location，15 项，纸上分四个小标题）
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  -- 4.1 位置状况（6 项）
  JSON_OBJECT('key', 'factor_situated_at', 'label', '坐落', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_POSITION', 'factor_sort', 14, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_area_position', 'label', '方位', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_POSITION', 'factor_sort', 15, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_street_frontage', 'label', '临街状况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_POSITION', 'factor_sort', 16, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_distance_to_key_place', 'label', '距重要场所距离', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_POSITION', 'factor_sort', 17, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_orientation', 'label', '朝向', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_POSITION', 'factor_sort', 18, 'chain_param_key', 'adj_location'),
  -- 🔴 全表唯一一项挂了参考表的：楼层价差表（参照件第二张 sheet）。
  --    与既有 SUBJECT_ATTR 项 floor_no 的区别：floor_no 是「这套房在第几层」这个**事实**
  --    （进投影、被规则读），本项是「楼层这个因素在本案例上值多少」这个**判断**
  --    （不进投影、只进因素表）。两个键并存不是冗余。
  JSON_OBJECT('key', 'factor_floor_no', 'label', '楼层', 'type', 'INT', 'unit', '层',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER', 'ref_table_code', 'ref_floor_price_diff_city',
              'factor_group', 'LOCATION_POSITION', 'factor_sort', 19, 'chain_param_key', 'adj_location'),
  -- 4.2 交通状况（4 项）
  JSON_OBJECT('key', 'factor_road_condition', 'label', '道路状况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_TRAFFIC', 'factor_sort', 20, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_transit_mode', 'label', '出入交通工具', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_TRAFFIC', 'factor_sort', 21, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_traffic_control', 'label', '交通管制', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_TRAFFIC', 'factor_sort', 22, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_parking_convenience', 'label', '停车方便程度', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_TRAFFIC', 'factor_sort', 23, 'chain_param_key', 'adj_location'),
  -- 4.3 环境状况（3 项）
  JSON_OBJECT('key', 'factor_natural_environment', 'label', '自然环境', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_ENVIRONMENT', 'factor_sort', 24, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_human_environment', 'label', '人文环境', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_ENVIRONMENT', 'factor_sort', 25, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_landscape', 'label', '景观', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_ENVIRONMENT', 'factor_sort', 26, 'chain_param_key', 'adj_location'),
  -- 4.4 外部配套设施（2 项）
  JSON_OBJECT('key', 'factor_infrastructure', 'label', '基础设施状况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_FACILITY', 'factor_sort', 27, 'chain_param_key', 'adj_location'),
  JSON_OBJECT('key', 'factor_public_service_facility', 'label', '公共服务设施', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LOCATION_FACILITY', 'factor_sort', 28, 'chain_param_key', 'adj_location')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'factor_situated_at', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 5. 实物状况调整（adj_physical，25 项，纸上分两个小标题）
--    🔴 土地 5 项与建筑物 20 项**共用同一步修正链**（adj_physical），
--       所以它们各自出一个分组小标题、但只出**一个**类别合计。
--       若给它们各配一个 chain_param_key，实物修正会被施加两次
--       （两个 ChainStep 各带一个系数），而连乘积仍在 R34 的 [0.6, 1.6] 之内 ——
--       不报错，只是评估值偏低约 4%。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  -- 5.1 土地实物状况（5 项）
  --     🔴 label 刻意比参照件多两个字（参照件写「用途」「形状」，靠分组小标题消歧）：
  --        本表的 label 会单独出现在因素明细录入页的一行里，那儿没有小标题上下文，
  --        而「用途」与既有 SUBJECT_ATTR 项 usage（规划用途）、「形状」与 land_area
  --        摆在一起会读成同一件事。
  JSON_OBJECT('key', 'factor_land_usage', 'label', '土地用途', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LAND', 'factor_sort', 29, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_land_shape', 'label', '土地形状', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LAND', 'factor_sort', 30, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_land_topography', 'label', '地形地势', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LAND', 'factor_sort', 31, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_land_development_degree', 'label', '开发程度', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LAND', 'factor_sort', 32, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_soil_geology', 'label', '土壤地质', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'LAND', 'factor_sort', 33, 'chain_param_key', 'adj_physical'),
  -- 5.2 建筑物实物状况（20 项）
  JSON_OBJECT('key', 'factor_floor_height', 'label', '层高', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 34, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_condition_grade', 'label', '新旧程度', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 35, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_total_floor_no', 'label', '总层数', 'type', 'INT', 'unit', '层',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 36, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_building_structure', 'label', '建筑结构', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 37, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_spatial_layout', 'label', '空间布局', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 38, 'chain_param_key', 'adj_physical'),
  -- 🔴 这一项的系数在参照件里**不是判断出来的，是算出来的**：
  --    G76 = F124，而 F124 = 100 + F123*100、F123 = F122*F120、F122 = 案例建成年 − 对象建成年、
  --    F120 = 1/60（经济耐用年限 60 年）。脚本 41 灌这一行时要把这条算式的结果写进去，
  --    并在 judgement_note 里写明「按年限修正，经济耐用年限 60 年」——
  --    否则它是 53 项里唯一一个「系数有来源而纸上说不出来源」的项，而 R36 判的就是这个。
  JSON_OBJECT('key', 'factor_built_year', 'label', '建成时间', 'type', 'INT', 'unit', '年',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 39, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_house_usage', 'label', '房屋用途', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 40, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_building_area_grade', 'label', '建筑面积', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 41, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_ventilation_lighting', 'label', '通风采光', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 42, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_interior_decoration', 'label', '室内装修标准', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 43, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_water_supply_drainage', 'label', '上、下水', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 44, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_electricity', 'label', '电源', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 45, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_gas', 'label', '燃气', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 46, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_fiber_broadband', 'label', '光纤、宽带', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 47, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_smart_network', 'label', '智能网络', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 48, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_elevator', 'label', '电梯', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 49, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_fire_protection', 'label', '消防设施', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 50, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_maintenance', 'label', '维护保养', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 51, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_damage_condition', 'label', '完损状况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 52, 'chain_param_key', 'adj_physical'),
  JSON_OBJECT('key', 'factor_window_view', 'label', '窗临景观', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER',
              'factor_group', 'BUILDING', 'factor_sort', 53, 'chain_param_key', 'adj_physical')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'factor_land_usage', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 6. 证载终止日期（不是因素项，是 R49 的数据源）
--    🔴 这一项是**唯一 indexed=true 的新增项**：R49「剩余年期与证载终止日期推算一致」
--       的装载器要从 qlzg_subject_index.attr_value_date 读它，
--       而规则引擎只读投影、不读 attrs。
--       参照件的算式是 N36 = ROUND((N38 - L36)/365, 2) = 52.07
--       （N38 = 64599 是 Excel 序列日，L36 = 45594 是价值时点）。
--    🔴 DATE 类型是 parseParamSchema 第 12 条自检（GEO 不许进投影）之外的合法组合，
--       attr_value_date 那一列就是为它准备的。
--    ⚠️ 与既有 SUBJECT_ATTR 项 cert_no（不动产权证号）配对：号是「哪一本证」，
--       这一项是「那本证上写的使用期限到哪天」。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'cert_end_date', 'label', '证载终止日期', 'type', 'DATE',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true,
              'default_strategy', 'FROM_MATERIAL',
              'clause_ref', '《资产评估执业准则——不动产》第十四条')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'cert_end_date', NULL, '$[*].key') IS NULL;

-- =============================================================================
-- 7. 自检（七条都要肉眼看结果；本脚本只能证明**文件**是对的，证明不了**库**是对的）
--    🔴 用 JSON_TABLE 而不是脚本 16 那个 0..41 的下标枚举：项数已到 96，
--       枚举要写到 95，而 JSON_TABLE 一条就够，且与脚本 16 自检 2 同一个手法。
-- =============================================================================

-- 自检 1：项数 42 → 96，因素项 53，required 计数**不变**（16），indexed 16 → 17。
--         期望 96 / 53 / 16 / 17
SELECT JSON_LENGTH(c.param_schema)                                                    AS total_items,
       (SELECT COUNT(*) FROM JSON_TABLE(c.param_schema, '$[*]'
              COLUMNS (fg VARCHAR(32) PATH '$.factor_group')) t WHERE t.fg IS NOT NULL) AS factor_items,
       (SELECT COUNT(*) FROM JSON_TABLE(c.param_schema, '$[*]'
              COLUMNS (rq BOOLEAN PATH '$.required')) t WHERE t.rq)                    AS required_true,
       (SELECT COUNT(*) FROM JSON_TABLE(c.param_schema, '$[*]'
              COLUMNS (ix BOOLEAN PATH '$.indexed')) t WHERE t.ix)                     AS indexed_true
FROM qlzg_category c
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 2：九个分组的项数分布。期望恰好九行，
--         TRANSACTION 1 / MARKET_TIME 2 / EQUITY 10 / LOCATION_POSITION 6 /
--         LOCATION_TRAFFIC 4 / LOCATION_ENVIRONMENT 3 / LOCATION_FACILITY 2 /
--         LAND 5 / BUILDING 20，合计 53。
--         🔴 多出一行或某行项数不对，说明分组码写错了 ——
--            而分组码写错**在 Java 侧是响的**（parseParamSchema 第 10 条自检抛
--            CATEGORY_SCHEMA_INVALID），在库里是静的，所以这条必须在灌完就看。
SELECT jt.factor_group, COUNT(*) AS items
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       factor_group VARCHAR(32) PATH '$.factor_group',
       factor_sort  INT         PATH '$.factor_sort'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.factor_group IS NOT NULL
GROUP BY jt.factor_group
ORDER BY MIN(jt.factor_sort);

-- 自检 3：九个分组必须映射到**五个** chain_param_key。
--         期望 5 行：adj_transaction 1 / adj_market_time 2 / adj_equity 10 /
--         adj_location 15（四个分组合计）/ adj_physical 25（两个分组合计）。
--         🔴 adj_location 若不是 15、或 adj_physical 若不是 25，
--            就是「分组数与修正链步数被写成相等」了 —— 那个形状会让实物修正施加两次，
--            连乘积仍在 R34 的 [0.6, 1.6] 之内，不报错，评估值偏低约 4%。
--         ⚠️ 别名刻意叫 distinct_groups 不叫 groups：GROUPS 是 MySQL 8 的保留字
--            （窗口函数），用它当列别名报 ERROR 1064。
SELECT jt.chain_param_key, COUNT(*) AS items, COUNT(DISTINCT jt.factor_group) AS distinct_groups
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       factor_group    VARCHAR(32) PATH '$.factor_group',
       chain_param_key VARCHAR(32) PATH '$.chain_param_key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.factor_group IS NOT NULL
GROUP BY jt.chain_param_key
ORDER BY jt.chain_param_key;

-- 自检 4：factor_sort 是 1..53 连续且唯一。期望 53 / 1 / 53 / 53
--         🔴 这一条对应纪律 4：factor_sort 是全表序。
--            重号不会报错（渲染方的排序是稳定的，两项并列时按数组序），
--            于是「纸上两行的先后由 MySQL 的 json 列怎么存决定」——
--            而那张表要归档 30 年。
SELECT COUNT(*)                 AS factor_items,
       MIN(jt.factor_sort)      AS min_sort,
       MAX(jt.factor_sort)      AS max_sort,
       COUNT(DISTINCT jt.factor_sort) AS distinct_sorts
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       factor_group VARCHAR(32) PATH '$.factor_group',
       factor_sort  INT         PATH '$.factor_sort'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.factor_group IS NOT NULL;

-- 自检 5：因素项必须同时有 chain_param_key（聚合器按它归组）。期望 0 行。
--         🔴 Java 侧的 parseParamSchema 第 10 条自检也会拦，但那是**启动时**才拦，
--            而它拦下来的表现是「整个品类不可用」；这条在灌完当场就能看出是哪一项。
SELECT jt.item_key, jt.factor_group
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key        VARCHAR(64) PATH '$.key',
       factor_group    VARCHAR(32) PATH '$.factor_group',
       chain_param_key VARCHAR(32) PATH '$.chain_param_key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.factor_group IS NOT NULL
  AND (jt.chain_param_key IS NULL OR jt.chain_param_key NOT IN
       ('adj_transaction', 'adj_market_time', 'adj_location', 'adj_physical', 'adj_equity'));

-- 自检 6：没有重复键（幂等闸失效时最先坏的就是这里）。期望 0 行。
--         🔴 重复键会让 parseParamSchema 抛 CATEGORY_SCHEMA_INVALID = 整个品类不可用。
SELECT jt.item_key AS duplicate_key, COUNT(*) AS n
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
GROUP BY jt.item_key
HAVING COUNT(*) > 1;

-- 自检 7：中文没有变 mojibake（不带 --default-character-set=utf8mb4 跑就中这一条）。
--         期望 54 行（53 因素项 + cert_end_date），且 label 肉眼可读。
--         🔴 探测法：真中文 encode('gbk') 之后按 utf-8 解码会失败，
--            mojibake 一定能还原 —— 但那条要写存储过程，
--            这里退一步只把 label 打出来给眼睛看，因为 54 行不多。
SELECT jt.item_key, jt.label, jt.type, jt.factor_sort
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key     VARCHAR(64) PATH '$.key',
       label        VARCHAR(64) PATH '$.label',
       type         VARCHAR(16) PATH '$.type',
       factor_sort  INT         PATH '$.factor_sort'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND (jt.item_key LIKE 'factor\_%' OR jt.item_key = 'cert_end_date')
ORDER BY jt.item_key;
