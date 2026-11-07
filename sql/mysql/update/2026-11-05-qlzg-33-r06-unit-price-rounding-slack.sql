-- =============================================================================
-- 启凌智估（qlzg）增量脚本 33：修 R06 恒红 —— 容差里放行单价的舍入余量
-- =============================================================================
-- 事实源：方案 §11.9.2 R06 那一行（line 4558，逐字：「按 param_schema 声明的口径重算，
--            误差 > {"tolerance": 0.01} 元 → BLOCK；🔴 比对的是 qlzg_report_field 里的
--            **渲染值**，不是 calc_result 的原始值（防止「算得对、抄错了」）」）、
--          §11.9.1 纪律 3（line 4635，hit_detail 必须含判定用到的原始数值与阈值）、
--          §11.9.1 纪律 2 与 line 4839（❌ 不做规则条目级开关）、
--          QlzgCalcNumbers.RESULT_SCALE / QlzgCalcResultServiceImpl#resolveUnitPrice、
--          QlzgRuleFactLoader#putTotalPriceCrossCheck、QlzgRuleExprParams#prefixed
-- 前置依赖：07（R06 的种子行）；
--          🔴 代码侧的两处改动必须【先】落地再跑本脚本，顺序见下面第 1 节
-- 迭代：I5 的收尾（M-2 走查第四轮实测出来的恒红 BLOCK）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 / 24 / 25 / 26 / 27 同一条纪律：
--    增量脚本只能往前走，不回头改 07。

-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：这条 BLOCK 为什么恒红，以及为什么改的是判定式而不是容差
-- -------------------------------------------------------------------------------------
-- M-2 走查第四轮（reportId = 15）的实测读数：
--     总价 3525161.16、单价 29376.34、建筑面积 120.00
--     单价 × 面积 = 3525160.8000，差额 0.36 元 > 容差 0.01 元 → BLOCK
-- 而这一对数【都是平台自己算出来的】：QlzgCalcResultServiceImpl#resolveUnitPrice
-- 用 QlzgCalcNumbers.scale(ratio, RESULT_SCALE = 2) 把单价舍入到 2 位小数再落库，
-- 走查脚本把 finalValue 与 finalUnitPrice 原样抄进 S10 —— 于是 R06 判红了平台自产的一对数。
--
-- 舍入余量的上界是固定的：0.5 × 10^(-单价的小数位) × 建筑面积 = 0.005 × 120 = 0.6 元，
-- 是容差 0.01 元的 60 倍。反解出「面积 > 2 平方米就必然有余量超过容差」，
-- 而住宅抵押报告的建筑面积不可能小于 2 平方米 —— 所以这条 BLOCK 对每一份报告都恒红。
--
-- 🔴 恒红的 BLOCK 比没有这条规则更坏，理由与脚本 21 关掉那 10 条时写的是同一条：
--    上线当天每一份报告都定不了稿，评估师的唯一出路是逐份豁免它，
--    而「豁免一条 BLOCK」正是 §11.9.1 纪律 3 点名要防的循环；
--    纪律 2 又禁 EXPERT_GUIDE + BLOCK 的降级写法，line 4839 明确 ❌ 不做规则条目级开关，
--    所以「先关掉再说」这条路是被方案自己堵死的。
--
-- 🔴 也不改 p.tolerance：0.01 是 line 4558 逐字钉着的值，它覆盖的是【总价自己那一位】的舍入，
--    把它调大到 0.6 会连带放过总价上的真实抄错（多打一个 6 变成 6.6 元这种），
--    而且它是个写死的数 —— 面积换成 1000 平方米时又不够了。
--    余量与面积成正比，只有把它算出来才能让判定式对任何面积都成立。
--
-- 于是修判定式：容差 = p.tolerance + 单价的舍入余量。
--
-- 🔴 跑本脚本之前，代码侧这两处必须已经落地（顺序反了会红，红灯是好的那一种结局）：
--   ① QlzgRuleFactLoader#putTotalPriceCrossCheck 供上 calc.unitPriceRoundingSlack，
--      并把它加进 CONDITIONAL_FACTS（与 calc.recomputedTotalPrice 同生共死：
--      单价或面积缺任一格时两个键都不放）。
--      没供上就跑本脚本 → expr 引用了一个 env 里没有的名字 → 每一次复核
--      run_status = FAILED、定稿被 REVIEW_RUN_INCOMPLETE 恒拦，复核工作台 29 行全是灰色问号。
--      反过来（先供上事实、expr 还是旧的）在 CI 里会红一次
--      QlzgRuleEnablementGuardTest 的「词表里 available = true 但没人读」，而库上无害。
--   ② QlzgRuleExprParams#prefixed 把 Double 收成 BigDecimal。
--      🔴 这一条不做的话本脚本【白跑】：expr_params 经 Jackson 解析出来的 0.01 是 Double，
--      而 aviator 5.3.3 的 Double + BigDecimal 会先把 BigDecimal 降级成 Double
--      （实测见 QlzgRuleExprSandboxTest），加法那一步就丢了十进制精度，
--      于是「差额正好等于容差上界」的报告判过还是判红取决于二进制舍入方向。
--      ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL 只作用于写在 expr 文本里的字面量，
--      管不到从 env 读出来的值 —— 沙箱类注释那句「全程走十进制精确算术」此前对 p.tolerance
--      一直不成立，本脚本是它第一次真的成立。
--      顺带修好的还有 R09 / R33 / R34 / R46 四条「Double 阈值比 BigDecimal 事实」。

-- -------------------------------------------------------------------------------------
-- 第 2 节：余量按【渲染值的实际小数位】算，不按品类字典声明的 scale 算
-- -------------------------------------------------------------------------------------
-- calc.unitPriceRoundingSlack = 0.5 × 10^(-fields.unit_price.rendered 的实际 scale) × |建筑面积|。
-- 🔴 取渲染值的 scale 而不是 param_schema 声明的 scale，是为了让规则跟着纸面走：
--    机构哪天把单价改成按整数元渲染，余量自动变成 0.5 × 面积，expr 一个字不用改；
--    反过来按声明的 scale 算，会算出一个偏小的余量、R06 又开始恒红，
--    而没有人会想到去改品类字典 —— 那两处隔着三个页面。
-- 面积取绝对值：余量是一个区间的半宽，必须非负，
--    负的容差会让 <= 恒假，那就是又一条恒红的 BLOCK。

-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：这一改的代价，如实记在这里
-- -------------------------------------------------------------------------------------
-- §11.9.1 纪律 3 举的那个例子（总价 1,090,000.00 ≠ 单价 12,206.05 × 面积 89.30
-- = 1,090,000.27，差额 0.265 元）在新判定式下【不再命中】：
-- 单价印到分，它的真值落在 [12206.045, 12206.055]，乘 89.30 之后落在
-- [1089999.82, 1090000.71]，而 1,090,000.00 在这个区间里 —— 也就是说
-- 报告正文印着的三个数【彼此自洽】，那 0.265 元的差额在纸面上不可检测。
-- 纪律 3 那一句要钉的是「hit_detail 必须含原始数值与阈值」这个形状（本脚本的
-- message_template 因此把余量也一起印出来），不是「这一组数必须命中」。
-- 要在这一组数上仍然命中，唯一的办法是让单价印到 2 位小数以下 ——
-- 那是模板与品类字典的事，不是判定式的事。

-- -------------------------------------------------------------------------------------
-- 第 4 节：改 R06（一条 UPDATE 写完四列，分多条会留下一个自相矛盾的窗口）
-- -------------------------------------------------------------------------------------
-- 🔴 WHERE 带 CAS 前置条件：expr 必须还是脚本 07 灌进来的那一句原文，
--    否则 affected rows = 0，本脚本被人重复跑过或规则被机构改过都能立刻看出来。
UPDATE `qlzg_review_rule`
SET `expr`                = 'math.abs(fields.total_price.rendered - fields.unit_price.rendered'
                            ' * fields.building_area.rendered)'
                            ' <= p.tolerance + calc.unitPriceRoundingSlack',
    `message_template`    = '总价 ${fields.total_price.rendered} ≠ 单价 ${fields.unit_price.rendered}'
                            ' × 面积 ${fields.building_area.rendered} = ${calc.recomputedTotalPrice}，'
                            '差额超出容差 ${p.tolerance} 元 + 单价舍入余量'
                            ' ${calc.unitPriceRoundingSlack} 元',
    `suggestion_template` = '容差里已经放行了单价的舍入余量（单价最小刻度的一半 × 建筑面积），'
                            '所以这一次命中不是四舍五入造成的：请逐位核对报告正文里的总价、单价、'
                            '建筑面积与测算结果页的原始值，多数情况是抄串了一位或漏了小数点。',
    `description`         = '🔴 比对的是 qlzg_report_field 里的**渲染值**，不是 calc_result 的原始值'
                            '——防的正是「算得对、抄错了」。三个字段键（total_price / unit_price 为'
                            ' scope=REPORT_FIELD，building_area 为 scope=SUBJECT_ATTR 但由 S03 的'
                            ' field_keys 声明进正文）在脚本 06 的 param_schema 里都是 required=true，'
                            '与测算参数是两套键，刻意不共用。🔴 三个 rendered 值由 loader 保证存在：'
                            '任一缺失即按处置 2 纪律 (a) 让整个复核运行 FAILED，不默认成 0'
                            '——默认成 0 会让「总价 = 单价 × 0」在总价也是 0 时判成通过。'
                            '🔴 容差 = p.tolerance + calc.unitPriceRoundingSlack：单价只印到 2 位小数，'
                            '半个刻度 × 建筑面积（面积 120 时 0.6 元）远超 0.01'
                            '——不放行它，面积 > 2 平方米的报告全恒红，'
                            '而「豁免 BLOCK」正是纪律 3 要防的。余量按渲染值的实际小数位算。'
WHERE `rule_code` = 'R06'
  AND `expr` = 'math.abs(fields.total_price.rendered - fields.unit_price.rendered * fields.building_area.rendered) <= p.tolerance';

-- -------------------------------------------------------------------------------------
-- 第 5 节：自检（跑完肉眼核对）
-- -------------------------------------------------------------------------------------
-- 期望：1 行，e_len = 143，且 expr 里含 calc.unitPriceRoundingSlack
SELECT `rule_code`,
       CHAR_LENGTH(`expr`)             AS e_len,
       CHAR_LENGTH(`message_template`) AS m_len,
       CHAR_LENGTH(`description`)      AS d_len,
       `expr` LIKE '%calc.unitPriceRoundingSlack%' AS expr_has_slack,
       `message_template` LIKE '%${calc.unitPriceRoundingSlack}%' AS msg_has_slack
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R06';

-- 期望：d_len <= 500（description 是 varchar(500)，超了上面那条 UPDATE 会直接报 1406，
--       响而不是静默截断；这一条是把它变成可读的读数）
SELECT MAX(CHAR_LENGTH(`description`))      AS max_desc,
       MAX(CHAR_LENGTH(`message_template`)) AS max_msg,
       MAX(CHAR_LENGTH(`suggestion_template`)) AS max_sug
FROM `qlzg_review_rule`;

-- 期望：message_template 里一条 🔴 都没有（脚本 24 立的既有口径：
--       命中说明是印在报告与复核工作台上的用户可见文案，不带标记符号）
SELECT COUNT(*) AS msg_with_emoji
FROM `qlzg_review_rule`
WHERE `message_template` LIKE '%🔴%' OR `message_template` LIKE '%⚠%';

-- 期望：total = 48，on_cnt = 29，off_cnt = 19（本脚本不动 enabled）
SELECT COUNT(*) AS total,
       SUM(`enabled` = 1) AS on_cnt,
       SUM(`enabled` = 0) AS off_cnt
FROM `qlzg_review_rule`;

-- 期望：0 行 —— 48 条 expr 里除了 R06 没有第二条引用这个新事实；
--       若这里多出规则码，说明有人在别处也写了它，而它只在单价与面积都在时才有值
SELECT `rule_code`
FROM `qlzg_review_rule`
WHERE `expr` LIKE '%unitPriceRoundingSlack%'
  AND `rule_code` <> 'R06';
