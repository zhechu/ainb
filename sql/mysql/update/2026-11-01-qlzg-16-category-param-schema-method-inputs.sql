-- =============================================================================
-- 启凌智估（qlzg）增量脚本 16：品类 param_schema 补上四个方法的独有输入键
-- =============================================================================
-- 事实源：engine/valuation 下四个 ValuationMethod 的 REQUIRED_PARAM_KEYS /
--          REQUIRED_SUBJECT_ATTRS 常量 —— 它们是「本方法必须有值」的唯一权威；
--          QlzgConditionRateMethodEnum#requiredInputKey()（成本法三档各自的独有输入）；
--          QlzgSubjectAttrsProcessor#normalize（schema 外的键 → SUBJECT_ATTR_INVALID）；
--          QlzgParamSnapshotService#freeze（requiredKeys 缺一个 → 参数确认闸不放行）
-- 前置依赖：03（qlzg_category 建表）、06（品类五要素种子，param_schema 36 项）
-- 迭代：I3（I3-c 测算引擎）
--
-- -----------------------------------------------------------------------------
-- 🔴 补什么，以及为什么这件事在 I3 才暴露
-- -----------------------------------------------------------------------------
-- 脚本 06 灌的 36 项 param_schema 是按「住宅抵押这个品类有哪些属性/参数/字段」写的，
-- 而 I3 的四个 ValuationMethod 是按「§8.3 那六个算子各自要什么输入」写的。
-- 两份清单的交集不完整 —— 差 6 个键：
--
--   scope=SUBJECT_ATTR（4 个）
--     annual_potential_income    收益法的分子                （IncomeApproachMethod）
--     developed_value            假设开发法的起点            （HypotheticalDevelopmentMethod）
--     observed_condition_rate    成本法·观察法的成新率        （QlzgConditionRateMethodEnum#OBSERVE）
--     restoration_cost           成本法·修复费用法的修复费用   （QlzgConditionRateMethodEnum#RESTORATION_COST）
--   scope=PARAM（2 个）
--     development_tax_fee_rate   假设开发法的税费率          （HypotheticalDevelopmentMethod）
--     development_profit_rate    假设开发法的利润率          （HypotheticalDevelopmentMethod）
--
-- 🔴 缺声明的后果**不是**「测算时少一个数」，而是这四个方法**一步都走不动**，
--    且每一步的报错都指向别处：
--
--   ① SUBJECT_ATTR 那 4 个：评估师在标的属性表单里根本没有这几个输入框
--      （表单由 QlzgSubjectController 的 param_schema(SUBJECT_ATTR) 驱动）；
--      就算他绕过界面直接 POST 一个 attrs，QlzgSubjectAttrsProcessor 第 2 步
--      「入参有、schema 里没有 + 值非空 → 报错」会拦下来（SUBJECT_ATTR_INVALID，
--      文案是「品类 schema 里没有这个属性」）。
--      于是收益法与假设开发法**永远拿不到输入**，而成本法的三档里只有 YEAR 能跑 ——
--      这正是 QlzgConditionRateMethodEnum 此前那段注释描述的状态。
--   ② PARAM 那 2 个：QlzgParamSnapshotService#freeze 的 requiredKeys 来自
--      HypotheticalDevelopmentMethod#requiredParamKeys()，缺声明不影响冻结本身
--      （冻结看的是 qlzg_param 里有没有值），但**参数确认页不知道该渲染哪几行**，
--      而参数库那一侧也没有「这个 key 合不合法」的判据 —— 于是评估师能存下
--      development_tax_fee_rate，却在确认页上看不到它。
--
-- 🔴 为什么 I0 没一并灌：脚本 06 的 param_schema 是从 §8.1「品类五要素」那份
--    属性清单逐键搬的，而那六个算子的输入清单要到 §8.3 才给。两份清单在方案里
--    隔着两节，谁也不引用谁 —— 这类「两处各说一半」正是 §13.2 批评的形状。
--    I3-c 把四个方法写完，交集才第一次可查。
--
-- 🔴 为什么新增 16 而不是回头改 06：增量脚本只能往前走（脚本 12 / 14 头部已开过先例）。
--    回头改 06 还会撞上一件更麻烦的事：06 的品类行带**显式主键** id=1，
--    重跑靠的是「硬删三张表再 INSERT」，而库里这时已经可能有真实项目引用这个品类。
--
-- -----------------------------------------------------------------------------
-- 🔴 三处刻意的处置
-- -----------------------------------------------------------------------------
-- 【处置 1】六项一律 required=false
--
--   required 是**品类级**的（「住宅抵押这个品类的每个标的都必须有建筑面积」），
--   而这六个键是**方法级**的（「走收益法才必须有年潜在收益」）。
--   标成 true 的话，一个只走比较法的住宅项目也存不下标的 —— 界面会要求他填
--   「开发完成后的价值」，而那个数要用比较法或收益法另行估算，他这时还没有。
--   方法级的必填由 CalcContext#missingInputs 在测算那一刻判（CALCULATION_INPUT_REQUIRED），
--   那才是「知道用户选了哪个方法」的唯一时刻。
--   与脚本 06 里 condition_rate_method 那一项同口径（「住宅品类下这一项走成本法时才需要」）。
--
-- 【处置 2】六项一律 indexed=false
--
--   indexed=true 的语义是「投影进 qlzg_subject_index，被 R01–R48 读到」（§10.2）。
--   实测脚本 07 那 48 条 expr 引用的事实根里没有这六个键，
--   六层召回与打分权重（脚本 06 的 case_recall_layers / case_score_weights）也不读它们。
--   标 true 的后果是每个标的多 4 行投影、而没有任何规则读它 ——
--   与 QlzgSubjectAttrsProcessor 第 2 步报错拦的那个形状是同一件事：
--   「一份看起来参与判定、实际不参与的数据」。
--   🔴 测算引擎读的是 qlzg_subject.attrs（整个 JSON），**不是**投影表，
--      所以 indexed=false 完全不影响测算 —— 这两条路径别混。
--
-- 【处置 3】不动 update_time / updater
--
--   这是把品类的声明补齐到与代码一致，不是一次业务修改。
--   写上 updater 等于在审计列里谎称「某个用户在某时改过品类配置」（同脚本 14 的处置）。
-- =============================================================================

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 1. 补四个 scope=SUBJECT_ATTR 键
-- -----------------------------------------------------------------------------
-- 🔴 用 JSON_MERGE_PRESERVE 而不是 JSON_ARRAY_APPEND：
--    后者要写下标，而下标会随「本脚本跑了几次」「06 有没有被人重排过」漂移；
--    前者的语义就是「两个数组首尾相接」，与位置无关。
--    追加在数组末尾**不影响消费方**：三个 scope 各自按数组顺序渲染自己那一组，
--    新项在各自组的末尾，而「方法独有输入排在通用品类属性之后」正是想要的显示顺序。
-- 🔴 WHERE 里的 JSON_SEARCH 是幂等闸：该键已存在时本条变成一次**空更新**，
--    重跑不会灌出重复项（重复项会被 QlzgCategoryServiceImpl 的
--    「key 重复 → CATEGORY_SCHEMA_INVALID」照出来，那是整个品类不可用，不是一行警告）。
--    JSON_SEARCH 的第 4 个参数是 escape_char，用不上但要占位，第 5 个才是路径。

-- 收益法的分子。🔴 是**潜在**（满租）收益，空置率与运营费用率在 PARAM 那两项里扣。
-- 别在这里先扣一遍 —— 扣两次是这类算式最常见的错，而它算出来的是一个看着合理的偏小的数
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'annual_potential_income', 'label', '年潜在收益', 'type', 'DECIMAL', 'unit', '元/年',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false, 'scale', 2, 'rounding', 'HALF_UP',
              'range', JSON_OBJECT('min', 0),
              'default_strategy', 'FROM_MATERIAL')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'annual_potential_income', NULL, '$[*].key') IS NULL;

-- 假设开发法的起点。🔴 是**总额**不是单价（算式里要与重置成本总额相减）。
-- default_strategy 只能是 PROMPT_USER：这个数本身要用比较法或收益法另行估算，
-- 没有任何一份委托方能交来的资料里写着它，写成 FROM_MATERIAL 等于承诺一个取不到的来源
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'developed_value', 'label', '开发完成后的价值', 'type', 'DECIMAL', 'unit', '元',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false, 'scale', 2, 'rounding', 'HALF_UP',
              'range', JSON_OBJECT('min', 0),
              'default_strategy', 'PROMPT_USER')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'developed_value', NULL, '$[*].key') IS NULL;

-- 成本法·观察法档的输入。🔴 unit='%' 意味着**库里存小数**（0.85 = 85%），
-- 与脚本 06 既有的四个 % 项（usable_area_ratio / capitalization_rate / vacancy_rate /
-- operating_expense_ratio）同一约定，range 描述的也是存进去的那个数。
-- 展示侧要 ×100 再拼 %，见 QlzgParamSchemaItem#storesFraction 的注释。
-- 🔴 这一档**没有算式可查**，它的全部证据是那句现场观察记录 —— R44 判「方法与依据不匹配」
-- 判的就是它，而佐证落在 material_checklist 的 SURVEY_RECORD 上，不是本键的一个附件列
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'observed_condition_rate', 'label', '观察法成新率', 'type', 'DECIMAL', 'unit', '%',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false, 'scale', 4, 'rounding', 'HALF_UP',
              'range', JSON_OBJECT('min', 0, 'max', 1),
              'default_strategy', 'FROM_SURVEY')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'observed_condition_rate', NULL, '$[*].key') IS NULL;

-- 成本法·修复费用法档的输入。🔴 分母是重置成本**总额**（replacement_cost × building_area），
-- 不是 replacement_cost 那个单价 —— 用单价会得到一个远小于 0 的成新率，
-- 而它是负数不是 null，会一路乘进建筑物价值里，报告上写着「-1,234,567.00 元」
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'restoration_cost', 'label', '修复费用', 'type', 'DECIMAL', 'unit', '元',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false, 'scale', 2, 'rounding', 'HALF_UP',
              'range', JSON_OBJECT('min', 0),
              'default_strategy', 'FROM_MATERIAL')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'restoration_cost', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 2. 补两个 scope=PARAM 键
-- -----------------------------------------------------------------------------
-- 🔴 PARAM 项刻意**不写** indexed：那个标记只对 SUBJECT_ATTR 有意义，
--    写在 PARAM 项上是一个没有对应行为的冗余键（脚本 06 头部「关于 scope 键」那段）。
-- 🔴 default_strategy 一律 FROM_PARAM_LIB：这两项是辖区级的行业口径
--    （税费率随税制、利润率随当地开发行业平均），正是要进 qlzg_param 按四维回退查的东西。
--    ⚠️ 而 qlzg_param 目前**没有种子行**（那是「还没做」不是「刻意不做」），
--    所以第一份走假设开发法的报告必然落到「无参数 → 要求人工填写」那一档，
--    这是 §11.3.1「绝不静默用 0 或默认值」要的行为，不要为了让页面好看而编两个数灌进去

UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'development_tax_fee_rate', 'label', '开发税费率', 'type', 'DECIMAL', 'unit', '%',
              'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
              'range', JSON_OBJECT('min', 0, 'max', 0.5),
              'default_strategy', 'FROM_PARAM_LIB')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'development_tax_fee_rate', NULL, '$[*].key') IS NULL;

UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'development_profit_rate', 'label', '开发利润率', 'type', 'DECIMAL', 'unit', '%',
              'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
              'range', JSON_OBJECT('min', 0, 'max', 1),
              'default_strategy', 'FROM_PARAM_LIB')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'development_profit_rate', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 3. 自检（三条都要肉眼看结果）
-- -----------------------------------------------------------------------------
-- 🔴 本脚本只能证明**文件**是对的，证明不了**库**是对的：
--    不带 --default-character-set=utf8mb4 跑，中文 label 会变成乱码而不报错。
--    跑完必须重启后端（QlzgCategoryService 的 schema 解析结果在进程内）。

-- 自检 1：六个键必须都在。期望 6
SELECT COUNT(*) AS added_keys
FROM qlzg_category c,
     (SELECT 'annual_potential_income' AS k UNION ALL
      SELECT 'developed_value' UNION ALL
      SELECT 'observed_condition_rate' UNION ALL
      SELECT 'restoration_cost' UNION ALL
      SELECT 'development_tax_fee_rate' UNION ALL
      SELECT 'development_profit_rate') need
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(c.param_schema, 'one', need.k, NULL, '$[*].key') IS NOT NULL;

-- 自检 2：项数从 36 变 42，且 required / indexed 的计数**不变**（仍是 16 / 16）——
--         处置 1 与处置 2 说的就是这件事。期望 42, 16, 16
SELECT JSON_LENGTH(param_schema) AS total_items,
       (SELECT COUNT(*) FROM JSON_TABLE(param_schema, '$[*]'
             COLUMNS (required BOOLEAN PATH '$.required')) t WHERE t.required) AS required_true,
       (SELECT COUNT(*) FROM JSON_TABLE(param_schema, '$[*]'
             COLUMNS (indexed BOOLEAN PATH '$.indexed')) t WHERE t.indexed) AS indexed_true
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 3：没有重复键（幂等闸失效时最先坏的就是这里）。期望 0
SELECT COUNT(*) AS duplicate_keys
FROM (SELECT JSON_UNQUOTE(JSON_EXTRACT(c.param_schema, CONCAT('$[', i.n, '].key'))) AS k
      FROM qlzg_category c,
           (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
            UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
            UNION ALL SELECT 10 UNION ALL SELECT 11 UNION ALL SELECT 12 UNION ALL SELECT 13 UNION ALL SELECT 14
            UNION ALL SELECT 15 UNION ALL SELECT 16 UNION ALL SELECT 17 UNION ALL SELECT 18 UNION ALL SELECT 19
            UNION ALL SELECT 20 UNION ALL SELECT 21 UNION ALL SELECT 22 UNION ALL SELECT 23 UNION ALL SELECT 24
            UNION ALL SELECT 25 UNION ALL SELECT 26 UNION ALL SELECT 27 UNION ALL SELECT 28 UNION ALL SELECT 29
            UNION ALL SELECT 30 UNION ALL SELECT 31 UNION ALL SELECT 32 UNION ALL SELECT 33 UNION ALL SELECT 34
            UNION ALL SELECT 35 UNION ALL SELECT 36 UNION ALL SELECT 37 UNION ALL SELECT 38 UNION ALL SELECT 39
            UNION ALL SELECT 40 UNION ALL SELECT 41) i
      WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
        AND i.n < JSON_LENGTH(c.param_schema)) keys_
GROUP BY keys_.k
HAVING COUNT(*) > 1;
