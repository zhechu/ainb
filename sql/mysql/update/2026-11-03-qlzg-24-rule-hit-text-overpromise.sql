-- =============================================================================
-- 启凌智估（qlzg）增量脚本 24：修 3 条规则【说给用户听的那一半】——命中说明与判定要点
-- =============================================================================
-- 事实源：V5 §11.9.1 纪律 3（命中说明必须同时给出实际值与阈值）、
--          脚本 07 的 R02 / R17 / R27 种子行、脚本 22 第 2 节（R27 的 expr 收窄）、
--          QlzgRuleFactLoader（事实究竟怎么算出来的）、QlzgRuleFactKeys（词表与口径）
-- 前置依赖：07（48 条规则种子）、22（R27 的 expr 已收窄成 sections.S09.textLen > 0）
-- 迭代：I5（I5-b 规则引擎）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 同一条纪律：增量脚本只能往前走，不回头改 07。
--
-- 🔴 跑本脚本必须带 --default-character-set=utf8mb4。
--
-- -------------------------------------------------------------------------------------
-- 为什么要专门写一个脚本改「文案」
-- -------------------------------------------------------------------------------------
-- 这三处都不是错别字，是【机器判的事】与【它说自己判了什么事】对不上，
-- 而对不上的那一半永远是往「判得更多」的方向偏。评估师读到的是后者。
--
-- 发现它们的是 QlzgRuleEnablementGuardTest（I5-b 新增）：那条守卫把 48 条规则的
-- expr 【与两个模板列】里出现的每一个事实名，逐个对到 QlzgRuleFactKeys 词表上。
-- 🔴 取样面必须包含模板列，理由是脚本 07 处置 6：${x.y.z} 与 expr 查【同一份 env】，
--    解析不到就【原样留着】。于是「模板里写了一个 env 里没有的名字」的后果不是报错，
--    是界面上出现一句带 ${...} 的命中说明 —— 用户可见的坏文案，且全程 200 无异常。
--
-- ⚠️ 本脚本【不】改任何一条 expr，所以 qlzg_review.rule_set_version 这个内容指纹不变
--    （QlzgRuleSetVersion 只把 rule_code / expr / expr_params / severity / law_domain /
--     enabled 编进去）。这是对的：文案不参与判定。
--    🔴 但 R27 的 expr 在脚本 22 里【已经】变过一次，那一次让指纹变了，
--       而 I5-d 落库之后，此前定稿的报告档案里记着旧指纹 ——
--       版本 diff 的红标（I5-g）要能把「判定面收窄了」这件事说出来。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：R27 —— 脚本 22 摘掉了半个判据，却把「我判了那半个」留在三个地方
-- -------------------------------------------------------------------------------------
-- 脚本 22 把 expr 从
--     sections.S09.textLen > 0 && sections.S09.contradictionCount == 0
-- 收窄成
--     sections.S09.textLen > 0
-- 并同步改了 description 与 suggestion_template。但它【漏了两处】，都是用户直接读到的：
--
--   ① rule_name 仍叫「评估假设非空且不矛盾」——
--      这个名字会印在复核工作台的清单上、印在配置页的规则列表里。
--      技术负责人看见「R27 未命中」，读到的是「假设之间没有矛盾」，
--      而机器一次都没判过矛盾。这正是脚本 22 自己要消灭的那种过度承诺，
--      只是它消灭在了 description 里、漏在了名字上。
--
--   ② message_template 仍是「评估假设节为空，或与测算参数存在
--      ${sections.S09.contradictionCount} 处可判定矛盾」——
--      🔴 双重坏：一是继续声称判了矛盾；二是 sections.S09.contradictionCount
--      在词表里是 available = false（脚本 22 摘掉 expr 那半之后，没有任何 loader 供它），
--      按处置 6 渲染时【原样留着】，命中说明上会出现字面的 ${sections.S09.contradictionCount}。
--
--   ③ 顺带修 description 里的条款号：脚本 22 写的是「第十四条(七)」，
--      而本行 clause_ref 是「中评协〔2018〕35号 第十四条(九)」。
--      同一行里两个不同的条款号，质询现场拿出去对的是 clause_ref 那一列。
--
-- 🔴 新的 message_template 按纪律 3 给出实际值与阈值：textLen 与「至少 1 字」。
--    原来那句连 textLen 都没有 —— 一条只判「非空」的规则，
--    命中说明里却不写当前是多少字，评估师没法判断这是「整节空着」还是「只有一个标题」。
--
-- ⚠️ WHERE 带 rule_name 原文做前置条件，所以 affected rows 必须是 1；
--    重跑本脚本时前置条件不再成立，affected rows = 0，那是幂等而不是失败。
UPDATE `qlzg_review_rule`
SET `rule_name`        = '评估假设非空（假设之间的矛盾由人工三级审核判）',
    `message_template` = '「评估假设」节（S09）正文为空（当前 ${sections.S09.textLen} 字，要求至少 1 字）。假设之间是否矛盾机器不判，由三级审核读。',
    `description`      = '判定要点：「评估假设」节（S09）正文非空。依据〔2018〕35号 第十四条(九)。'
                         '注意：本规则【不】判假设之间的矛盾。V5 举的那个例子（假设声明「按现状使用」而测算用了「最高最佳使用」参数）在本版本没有任何数据源 —— 全仓不存在「最高最佳使用 / 使用前提」这一维度的列或参数键，所以脚本 22 把 contradictionCount 那半个判据从 expr 里摘掉了，而不是让它恒为 0 假装判过。'
                         '注意：语义级矛盾检测交给三级审核的人（脚本 07 的处置批注原话）。机器判语义矛盾必然大量误报，而误报的 WARN 会让人学会忽略所有 WARN。'
                         '注意：脚本 22 只改了 expr 与 suggestion_template，把「我判了矛盾」这句话留在了 rule_name 与 message_template 里 —— 而这两处恰恰是评估师【唯一】会读到的两处（清单上的名字、命中时的说明），description 只有配置页展开才看得见。脚本 24 补齐。'
WHERE `rule_code` = 'R27'
  AND `rule_name` = '评估假设非空且不矛盾';

-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：R02 —— 命中说明写的计数口径，与 loader 真的在数的东西不是一回事
-- -------------------------------------------------------------------------------------
-- 原文：「有效测算方法只有 N 种（已排除 STALE），法定要求至少 2 种」
-- 原 description：「计数口径为 qlzg_calculation 中 status <> STALE 的行。」
--
-- 🔴 两处都错，而错法不同：
--   ①「已排除 STALE」只说对了一半。calc.activeMethodCount 数的是
--      status = SUCCESS 的行 —— 于是 FAILED 与 RUNNING 也一并被排除了，
--      而那一半才是真正要紧的：一份「比较法跑通、收益法崩了」的报告，
--      按「排除 STALE」的口径会数出 2 种方法从而通过 R02，
--      而按真实口径只有 1 种、R02 判红。评估师拿着命中说明去核，
--      核对的是一个【比系统宽松的】口径，于是他得出的结论是「系统数错了」。
--   ② 没说去重。R02 判的是「采用两种以上方法」，同一种方法跑两遍仍是一种。
--   ③ 没说范围。范围是【本报告背书的那批测算】
--      （qlzg_calc_result.calculation_ids ∩ qlzg_calculation），
--      不是「这个标的跑过的全部测算」。差别的后果是具体的：
--      定稿之后评估师又跑了一次测算，按标的取的话新那一行会把已出稿报告的
--      R11（staleCount）追溯性地判红 —— 而那份报告引用的测算并没有变脏。
--      「一份报告对不对」只能按它自己引用的东西判。
--
-- ⚠️ 这一条是 R02 = BLOCK，法定评估少一种方法是能吊销资质的事，
--    所以它的命中说明必须让评估师能用【同一把尺子】复核出同一个数。
UPDATE `qlzg_review_rule`
SET `message_template` = '有效测算方法只有 ${calc.activeMethodCount} 种（口径：本报告背书的那批测算里跑成功的方法，按方法去重），法定要求至少 2 种',
    `description`      = '《资产评估法》第 26 条：除准则只允许一种方法外，应当选择两种以上评估方法并综合分析。'
                         '计数口径为【本报告背书的那批测算】（qlzg_calc_result.calculation_ids 交 qlzg_calculation）里 status = SUCCESS 的行、按 method_code 去重后的个数。'
                         '注意：不是「status 不等于 STALE 的行数」—— FAILED 与 RUNNING 也不是「已采用的方法」，把它们算进去的话，一份只有一种方法跑通、另一种崩了的报告会通过本条；'
                         '去重是因为本条说的是「采用两种以上方法」，同一种方法跑两遍仍是一种；'
                         '按背书集合取而不是按标的取，是因为定稿之后又跑一次测算不该把已出稿报告的 R11 追溯性判红 —— 那份报告引用的测算并没有变脏，变的是它没引用的那批。'
                         '注意：「准则只允许一种方法」的例外不走 expr，走 §11.9.1 纪律 4 的豁免（waived 加 waived_by 加 waive_reason 三列同时非空，且只有技术负责人能豁免），且豁免理由必须同时写进「特别事项说明」由 R28 兜住。'
WHERE `rule_code` = 'R02'
  AND `message_template` = '有效测算方法只有 ${calc.activeMethodCount} 种（已排除 STALE），法定要求至少 2 种';

-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：R17 —— description 说「查哪几节由 loader 按 section_schema 解析」，而 loader 刻意不这么做
-- -------------------------------------------------------------------------------------
-- 原文最后一句：「🔴 具体查哪几节由 loader 按品类的 section_schema 解析，
--                 expr 只看聚合计数，这样换品类不用改规则。」
--
-- 🔴 前半句是错的，后半句是对的，而它们被写成了同一件事：
--   R17 的披露位置是【平台常量 S09 评估假设 + S12 报告使用限制说明】，
--   QlzgRuleFactLoader 里那两个码是写死的（SECTION_S09 / SECTION_S12），
--   并且【刻意不】从 section_schema 的 bound_rules 反推。
--
--   理由是那一列记的是「这条规则【关心】哪几节」，不是「披露文本【写到】哪一节」。
--   实测脚本 06 灌的那棵树里，绑了 R17 的是 S08-1 实地查勘与 S15 附件 ——
--   那正是缺件【发生】的地方（查勘照片没拍、权证没扫），
--   而缺件的【披露】要写进 S09 / S12。两者不是一回事，
--   按 bound_rules 反推会让 R17 去查「查勘节里有没有写披露」，
--   而那句话本来就该写在假设节里 —— 于是一条永远命中的 WARN。
--
-- ⚠️ 只改 description（非判定列），且用 LIKE 做前置条件：
--    改完之后那句话就不在了，重跑本脚本 affected rows = 0，幂等。
--    🔴 QlzgSeedRuleScript 认不出 LIKE，会把这一句记进「跳过清单」——
--       那是设计内的：description 不参与任何断言的取样面，
--       而 QlzgRuleEnablementGuardTest 会钉住「被跳过的语句一律没碰参与判定的列」。
UPDATE `qlzg_review_rule`
SET `description` = '🔴 是「强制披露」而不是「阻断出稿」——现实中委托方经常拖资料，报告要先出（§11.1 的推导）。'
                    '披露位置的口径：§11.9 写的是房地产术语「假设和限制条件」（GB/T 50291 第 8.0.2 条第 ⑤ 项），在统一 Schema 上映射为 S09 评估假设 + S12 报告使用限制说明（见 §4.2.3「最重要的建模决定」）。'
                    '🔴 这两节是【平台常量】，loader 刻意【不】从 section_schema 的 bound_rules 反推：那一列记的是「这条规则关心哪几节」，不是「披露文本写到哪一节」，而实测绑了 R17 的是 S08-1 实地查勘与 S15 附件 —— 那正是缺件【发生】的地方（查勘照片没拍、权证没扫），缺件的【披露】要写进 S09 / S12。按 bound_rules 反推会去查勘节里找披露文本，于是一条永远命中的 WARN。'
                    'expr 只看聚合计数（materials.missingUndisclosedCount），所以「换品类不用改规则」这半句仍然成立 —— 成立的原因是计数与品类无关，不是因为查哪几节是动态解析的。'
WHERE `rule_code` = 'R17'
  AND `description` LIKE '%由 loader 按品类的 section_schema 解析%';

-- -----------------------------------------------------------------------------
-- 第 4 节：自检
-- -----------------------------------------------------------------------------

-- 4.1 🔴 全库不再有任何一条规则的【模板列】引用 contradictionCount
-- 期望：0 行。有行说明还有别处留着「我判了矛盾」这句话
SELECT `rule_code`, `enabled`, `message_template`, `suggestion_template`
FROM `qlzg_review_rule`
WHERE (`message_template` LIKE '%contradictionCount%'
    OR `suggestion_template` LIKE '%contradictionCount%');

-- 4.2 🔴 R27 的名字与命中说明都不再声称判矛盾，且阈值可见（纪律 3）
-- 期望：1 行
SELECT `rule_code`, `rule_name`, `severity`, `message_template`
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R27'
  AND `rule_name` NOT LIKE '%不矛盾%'
  AND `message_template` LIKE '%${sections.S09.textLen}%'
  AND `message_template` NOT LIKE '%contradictionCount%';

-- 4.3 🔴 R27 的 description 与 clause_ref 指的是同一个条款号
-- 期望：1 行。0 行说明两处又对不上了，而质询现场拿出去对的是 clause_ref 那一列
SELECT `rule_code`, `clause_ref`
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R27'
  AND `clause_ref` = '中评协〔2018〕35号 第十四条(九)'
  AND `description` LIKE '%第十四条(九)%';

-- 4.4 🔴 R02 的命中说明写的是真实口径：SUCCESS + 去重 + 背书集合
-- 期望：1 行
SELECT `rule_code`, `severity`, `message_template`
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R02'
  AND `message_template` LIKE '%跑成功的方法，按方法去重%'
  AND `message_template` NOT LIKE '%已排除 STALE%';

-- 4.5 🔴 R17 的 description 不再声称「按 section_schema 解析」，且写明了平台常量
-- 期望：1 行
SELECT `rule_code`
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R17'
  AND `description` LIKE '%平台常量%'
  AND `description` NOT LIKE '%由 loader 按品类的 section_schema 解析%';

-- 4.6 🔴 R06 的命中说明【保留】${calc.recomputedTotalPrice}
-- 期望：1 行
-- 这一条与上面几条方向相反，所以单独写出来：R06 也曾被 QlzgRuleEnablementGuardTest 报出来，
-- 但它的处置不是删占位符，而是把事实真的供上 ——
-- 词表原先把 calc.recomputedTotalPrice 标成 available = false，理由写的是
-- 「重算要走 QlzgCalcEngineService 整条管线，复核期重跑测算会让预览的耗时与引擎命绑在一起」。
-- 🔴 那句话把两件事当成了一件：R06 判的是「纸上写的总价」与「单价 × 建筑面积」的差，
--    后者是 env 里两个已有的 BigDecimal 相乘（QlzgRuleFactLoader#putRecomputedTotalPrice），
--    跟测算引擎一点关系都没有；跑一遍方法才是管线。
--    于是真正的修法是翻成 available = true 并在 loader 里乘出来，
--    而不是把 R06 命中说明里【唯一一个实际值】删掉 ——
--    R06 是 BLOCK，纪律 3 要求命中说明给出实际值与阈值，
--    少了「单价 × 面积 = 多少」这一项，评估师得自己按计算器。
-- ⚠️ 它是【条件性】事实（CONDITIONAL_FACTS 的第四个）：缺单价或缺面积时这个键不放，
--    而那一次运行本来就 FAILED，模板压根不渲染。
SELECT `rule_code`, `severity`, `message_template`
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R06'
  AND `message_template` LIKE '%${calc.recomputedTotalPrice}%';

-- 4.7 🔴 启用面仍然是 28 / 20 / 48（本脚本一条 expr 都没碰，所以这个数不该变）
-- 期望：enabled_1 = 28，enabled_0 = 20，total = 48
SELECT SUM(`enabled` <> 0) AS enabled_1,
       SUM(`enabled` = 0)  AS enabled_0,
       COUNT(*)            AS total
FROM `qlzg_review_rule`;
