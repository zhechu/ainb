-- =============================================================================
-- 启凌智估（qlzg）增量脚本 23：给 qlzg_report 补 value_missing_count（缺值处数）
-- =============================================================================
-- 事实源：QlzgReportRenderModel 的 MARK_MISSING / MARK_UNMAPPED 与它的 Result#missing()、
--          QlzgReportComposeServiceImpl 出稿期闸 B 那一段、QlzgReportServiceImpl#finalizeReport、
--          脚本 21 第 2 节（placeholder_scan_hits 的补列，与本列是同一条纪律的两个落点）
-- 前置依赖：03（qlzg_report 建表）、21（placeholder_scan_hits / run_status）
-- 迭代：I5（I5-b 规则引擎）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 同一条纪律：增量脚本只能往前走，不回头改 03 与 07。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：一个「印满【缺值】的报告能定稿」的静默绿灯
-- -------------------------------------------------------------------------------------
-- QlzgReportRenderModel 的类注释里写着这条设计：
--   「缺值渲成看得见的【缺值】key，不留白……它【刻意不用】{{}} 形状：
--     闸 B 的判据是『产物里还有没有花括号对』，用花括号的话『缺值』与
--     『渲染器没认出来的占位符』会混成同一个数，而两者的修法完全不同
--     （前者去填值，后者去改模板）。」
--
-- 这个「刻意不用花括号」是对的。但它的【代价】从来没有被付掉：
-- 出稿期闸 B 数的是两个探测器 ——
--   placeholder_remaining  = QlzgDocxRenderer#residuals()，认 poi-tl 的语法；
--   placeholder_scan_hits  = QlzgPlaceholderScanner 的 B 遍，认 {{ / }} 的字面量配对。
-- 两者认的都是【花括号】。而【缺值】total_price 里没有花括号，
-- 于是 rendered.missing() 在 QlzgReportComposeServiceImpl 里【只被 log.warn，从不落库】。
--
-- 🔴 实测后果（2026-11-03 走查代码链路，全程无异常）：
--    一份 total_price / unit_price / building_area 三格全空的报告，成文之后
--      placeholder_remaining = 0、placeholder_scan_hits = 0
--    → 定稿四道闸里「闸 B」那一道通过（QlzgReportServiceImpl:397 只比这两个数）
--    → R10 的 expr 是 report.placeholderRemaining == 0 && report.placeholderScanHits == 0，通过
--    → R06 的 expr 要三个 fields.*.rendered，loader 按纪律 (a) 会让整次复核 FAILED，
--      但 FAILED 只在【闸 C】那一道被看见，而 ADVISORY / OFF 档下闸 C 不拦人
--    → 一份纸上印着「【缺值】total_price」的法定报告被定稿、被归档 30 年。
--
-- 🔴 而且仓里【已经有一句注释在承诺这道闸存在】：
--    QlzgReportFieldServiceImpl:307「🔴 空值不拦：它渲成【缺值】、被出稿期闸 B 数进」。
--    这句话是【假的】。它让下一个读代码的人以为空值有闸看着，
--    于是不去补 —— 一句假注释比没有注释更坏，因为它挡住的正是修它的那个人。
--    （本次一并改正，见第 4 节的说明。）
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：为什么是【闸】而不是【规则】
-- -------------------------------------------------------------------------------------
-- 最直觉的做法是把这一维并进 R10 的 expr，或者新加一条 R49。两者都【不】做：
--
--   并进 R10：R10 的 rule_name 是「占位符全闭合（闸 B 出稿期）」，
--            message_template 是「仍有 N 个模板占位符未闭合」，
--            suggestion_template 是「在报告编辑器里搜『{{』逐个补齐」。
--            把缺值数塞进这个 N，界面上就会出现一句
--            「仍有 3 个模板占位符未闭合，请搜『{{』」——
--            而评估师搜遍全文一个花括号都没有。那正是 QlzgReportRenderModel
--            当初把两个标记分开写的理由，在 UI 上又把它们合回去了。
--
--   新加 R49：48 条是 V5 §11.9 钉的规则集，脚本 07 的种子行数被
--            QlzgSeedRulePinTest 钉住；凭空多一条会让「本版本实现了哪 48 条」
--            这个可核对的事实失去意义。
--
-- 🔴 走【闸】这条路有现成的先例，而且先例的理由与本列逐字相同 ——
--    QlzgReportServiceImpl:401 的注释原话：
--      「这一道闸与复核档位【无关】：ADVISORY / OFF 档下 R10 不拦人，
--        而出稿期的闸 B 是产品自己的闸，不该跟着机构的复核配置一起松掉。」
--    缺值同理，而且更硬：机构可以把复核降到 ADVISORY，
--    但【没有任何一种机构内控配置】应该允许交付一份印着「【缺值】」的报告。
--    做成规则的话，它就跟着复核档位一起松掉了。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：列的形状
-- -------------------------------------------------------------------------------------
-- NOT NULL DEFAULT 0，与相邻两列一致；默认值 0 在这里同样是【真值】而不是「不知道」，
-- 理由与 placeholder_scan_hits 那条完全相同（QlzgReportDO#getPlaceholderScanHits 的注释）：
-- 报告创建时还没成文，一份还不存在的 Word 上确实一处缺值都没有；
-- 而读它之前必然先过 REPORT_WORD_FILE_MISSING 那道闸，所以「未成文」走不到这里。
--
-- 🔴 数的是【模型键】（rendered.missing() 去重之后的名字个数），不是纸面出现次数：
--    一个 {{建筑面积}} 在 40 页里出现 10 次只算 1。作为闸的判据这没有影响（>0 即拦），
--    但界面文案不要说成「纸上有 N 处」—— 名字清单本身（QlzgReportComposeRespVO#missing）
--    才是给评估师看的东西，那个数只是「有几件事要做」。
--
-- ⚠️ 它含【两类】，与 QlzgReportRenderModel.Result#missing 的注释一致：
--    已映射但取不到值的（记的是 field_key）与根本没映射的（记的是占位符名）。
--    两类的修法不同（前者去填值，后者去映射面板绑字段），
--    但在「这份报告能不能交出去」这个问题上是同一个答案：不能。所以合成一个计数。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 第 1 节：qlzg_report 加 value_missing_count
-- -----------------------------------------------------------------------------

ALTER TABLE `qlzg_report`
    ADD COLUMN `value_missing_count` int NOT NULL DEFAULT 0 COMMENT '成文时取不到值的模型键个数（渲染产物上它们显示为【缺值】key 或【未映射】名字）。注意：闸 B 的两个占位符计数都数不到它 —— 那两个认的是花括号，而这两个标记刻意不带花括号（理由见 QlzgReportRenderModel 的类注释：带了就会与「渲染器没认出来的占位符」混成同一个数，而两者的修法完全不同）。注意：数的是去重之后的模型键，不是纸面出现次数，界面文案不要说成「纸上有 N 处」。注意：定稿按本列 > 0 阻断（REPORT_VALUE_MISSING），且这一道闸与复核档位无关 —— ADVISORY / OFF 档下规则不拦人，但没有任何一种机构内控配置应该允许交付一份印着【缺值】的报告' AFTER `placeholder_scan_hits`;

-- -----------------------------------------------------------------------------
-- 第 2 节：自检
-- -----------------------------------------------------------------------------

-- 2.1 列建出来了，NOT NULL DEFAULT 0，且紧跟在 placeholder_scan_hits 之后
-- 期望：3 行，顺序为 placeholder_scan_hits(31) / value_missing_count(32) / compose_stale(33)
SELECT ORDINAL_POSITION, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_report'
  AND COLUMN_NAME IN ('placeholder_scan_hits', 'value_missing_count', 'compose_stale')
ORDER BY ORDINAL_POSITION;

-- 2.2 🔴 存量行一律是 0，没有 NULL
-- 期望：null_rows = 0，nonzero_rows = 0（本列是新加的，存量报告从没被测过缺值）
-- 🔴 nonzero_rows = 0 这件事要记着：它意味着【存量已定稿的报告里可能有印着缺值的】，
--    而本脚本不会、也不能替它们补数（那要重新成文，而定稿后的报告按 §9.4 不可改）。
--    这一批的处置归 I6 的「退化形态开关」—— 要说清楚哪些历史报告没经过这道闸，
--    而不是假装它们都干净
SELECT SUM(`value_missing_count` IS NULL)     AS null_rows,
       SUM(`value_missing_count` <> 0)        AS nonzero_rows,
       COUNT(*)                               AS total
FROM `qlzg_report`;

-- 2.3 🔴 48 条规则的种子集没有被本脚本碰过（启用面仍是 28 / 20 / 48）
-- 期望：enabled_1 = 28，enabled_0 = 20，total = 48
-- 🔴 与脚本 22 第 3.4 节同一条断言：缺值走【闸】不走【规则】（见头部第 2 节），
--    所以这一批数字不该因为本脚本而变。变了说明有人顺手加了一条 R49
SELECT SUM(`enabled` <> 0) AS enabled_1,
       SUM(`enabled` = 0)  AS enabled_0,
       COUNT(*)            AS total
FROM `qlzg_review_rule`;
