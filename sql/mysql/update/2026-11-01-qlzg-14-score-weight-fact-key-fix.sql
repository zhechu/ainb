-- =============================================================================
-- 启凌智估（qlzg）增量脚本 14：打分项 PRICE_RESTORED 的事实键名更正
-- =============================================================================
-- 事实源：QlzgCaseRecallFacts#PRICE_RESTORED（"price_restored"）—— 事实键的唯一权威
--          QlzgCaseRecallFacts 类注释里那张「事实键 ← 列」对照表：
--            事实键 price_restored ← 列 real_price_restored IS NOT NULL
--          QlzgCategoryServiceImpl 对 case_score_weights 的运行期校验
--            （field 不在已知事实键集合里 → 整个品类的召回直接报 1_042_002_004）
-- 前置依赖：03（qlzg_category 建表）、06（品类五要素种子，第 659 行写错了键名）
-- 迭代：I2（I2-g 的浏览器冒烟发现：标的台账点「召回」，整个品类不可用）
--
-- -----------------------------------------------------------------------------
-- 🔴 错在哪：事实键不是列名
-- -----------------------------------------------------------------------------
-- 脚本 06 第 659 行把 PRICE_RESTORED 这一项的 field 写成了**列名** real_price_restored。
-- 而打分器读的是「事实袋」里的键，那一袋的键由 QlzgCaseRecallFacts 的 14 个常量定义，
-- 其中这一项刻意叫 price_restored —— 案例侧的事实是「做过还原」这个**布尔**
-- （real_price_restored IS NOT NULL），不是那个金额本身。
-- 键名写错的后果不是「这一项记 0 分」那么轻：品类服务在解析权重时会直接拒掉
-- 整份文档（错误码 1_042_002_004，文案里逐字列出 14 个合法键），
-- 于是该品类的召回**一条候选都出不来**，而召回面板把这句错误原样摊在界面上。
--
-- 🔴 为什么几百个后端测试没拦住：它们全在 H2 上自己造权重、键名是对的；
--    种子 SQL 只活在真库里，而 I2-c 交付时没有任何一条路径对真库点过一次召回。
--    运行期校验本身就是这道闸（报错精确到键名与合法键全集），
--    缺的只是「上线前对真库点一次」这个动作 —— 本次已补进 I2-g 的验证清单。
--
-- 🔴 为什么新增 14 而不是回头改 06：增量脚本只能往前走，
--    这条纪律对种子数据同样适用（脚本 12 头部已开过先例并写明理由）。
-- =============================================================================

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 1. 更正事实键名
-- -----------------------------------------------------------------------------
-- 🔴 WHERE 里带 `$.items[9].code = 'PRICE_RESTORED'` 这道闸：
--    下标 9 是脚本 06 写入时的位置，若哪天有人重排过 items，
--    这道闸让本脚本变成一次**空更新**，而不是把别的打分项的 field 改掉 ——
--    而空更新会被下面的自检 1 立刻照出来（它查的是值，不是行数）
UPDATE qlzg_category
SET case_score_weights = JSON_SET(case_score_weights, '$.items[9].field', 'price_restored')
WHERE JSON_UNQUOTE(JSON_EXTRACT(case_score_weights, '$.items[9].code')) = 'PRICE_RESTORED'
  AND JSON_UNQUOTE(JSON_EXTRACT(case_score_weights, '$.items[9].field')) = 'real_price_restored';
-- 🔴 刻意不动 update_time / updater：这是对**种子笔误**的更正，不是一次业务修改。
--    写上 updater 等于在审计列里谎称「某个用户在某时改过品类配置」

-- -----------------------------------------------------------------------------
-- 2. 自检（两条都要肉眼看结果）
-- -----------------------------------------------------------------------------
-- 自检 1：不该再有任何品类的权重里拿列名当事实键。期望 0
SELECT COUNT(*) AS still_using_column_name
FROM qlzg_category
WHERE JSON_SEARCH(case_score_weights, 'one', 'real_price_restored') IS NOT NULL;

-- 自检 2：12 个打分项的 field 必须全部落在 QlzgCaseRecallFacts 的 14 个事实键里。
--         期望 12 行，price_restored 在其中、real_price_restored 不在
SELECT JSON_UNQUOTE(JSON_EXTRACT(case_score_weights, CONCAT('$.items[', i.n, '].field'))) AS fact_key
FROM qlzg_category,
     (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3
      UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7
      UNION ALL SELECT 8 UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11) i
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';
