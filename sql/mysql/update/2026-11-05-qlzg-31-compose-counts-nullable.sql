-- =============================================================================
-- 启凌智估（qlzg）增量脚本 31：闸 B 的三个测量列改成可空，并把存量行上的假 0 清掉
-- =============================================================================
-- 事实源：QlzgReportDO 的 placeholderRemaining / placeholderScanHits / valueMissingCount 三列注释、
--          QlzgReportServiceImpl#finalizeReport 的闸 B 那一段、
--          QlzgReportMapper#updateComposeCounts、QlzgReportComposeServiceImpl 的写库顺序、
--          脚本 21 第 2 节（placeholder_scan_hits 的补列）、脚本 23（value_missing_count 的补列）
-- 前置依赖：04（qlzg_report 建表，placeholder_remaining 在它里面）、21、23
-- 迭代：I6（I6-g 收尾）
--
-- 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 同一条纪律：增量脚本只能往前走，不回头改 04。
-- （📌 脚本 23 的头注释把建表写成 03，那是它自己的笔误 —— qlzg_report 是 04 建的，
--   03 建的是机构 / 项目 / 标的 / 资料 / 案例 / 参数那一批核心表。已跑过的脚本按纪律不回头改，在这里更正一次。）
--
-- -------------------------------------------------------------------------------------
-- 第 1 节：脚本 23 第 2.2 节留给 I6 的那一句话，就是本脚本
-- -------------------------------------------------------------------------------------
-- 脚本 23 的自检里写着：
--   「nonzero_rows = 0 这件事要记着：它意味着【存量已定稿的报告里可能有印着缺值的】，
--     而本脚本不会、也不能替它们补数（那要重新成文，而定稿后的报告按 §9.4 不可改）。
--     这一批的处置归 I6 —— 要说清楚哪些历史报告没经过这道闸，而不是假装它们都干净。」
--
-- 「说清楚」的第一个前提是：库里得能【表示】「没数过」这个状态。而它表示不了 ——
-- 脚本 21 补 placeholder_scan_hits、脚本 23 补 value_missing_count 时，
-- 两列都是 int NOT NULL DEFAULT 0。于是那两个脚本跑下去的那一刻，
-- 库里已经存在的每一行都拿到一个【看起来像测量结果】的 0，
-- 而它们的 docx 从来没被 scanner 扫过、也从来没被渲染模型数过缺值。
--
-- 那个假 0 会一路放行，全程 200 无异常：
--   ① 定稿闸 B 读的是 report.getPlaceholderScanHits() == null ? 0 : ...，0 就通过；
--   ② R10 的 expr 是 report.placeholderRemaining == 0 && report.placeholderScanHits == 0，
--      而 QlzgRuleFactLoader 装载事实时用的是 zeroIfNull(...)，同样是 0，通过；
--   ③ 缺值闸读的是 report.getValueMissingCount() == null ? 0 : ...，通过。
-- 三份读数都声称「这份产物是干净的」，而事实是「这份产物压根没被测过」。
-- 一份纸上印着 {{building-area}} 或【缺值】total_price 的报告就此定稿，
-- 到了 I31 还要被归档 15 / 30 年。
--
-- 有意思的是【前端已经写对了】：reportFlow.ts 的 valueMissingText / placeholderRemainingText
-- 对 null 一律返回破折号，reportFlow.spec.ts 里那条用例的标题就是
-- 「为空是『还没数过』，不是『0 个』」，注释里还写明
-- 「而定稿闸读的是库里那一列 —— 它同样当 0 处理，于是界面与闸都放行了一份从来没被数过的报告」。
-- 也就是说：诚实的那一环存在，但【不可达】 —— 列是 NOT NULL，永远不会有 null 送到前端。
-- 本脚本把列放开，那条分支才真的能走到。
--
-- -------------------------------------------------------------------------------------
-- 第 2 节：为什么是【放开成可空】，而不是别的三种写法
-- -------------------------------------------------------------------------------------
-- (a) 保持 NOT NULL，另加一个 value_missing_measured tinyint 标记列：
--     标记列自己也要有一个 DEFAULT，而 DEFAULT 0 意味着「存量行 = 没测过」、
--     DEFAULT 1 意味着「存量行 = 测过」—— 两个都是替存量行编了一个我们并不知道的答案。
--     用 NULL 表示「不知道」是 SQL 本来就有的那个形状，不需要再造一个列去模拟它。
--
-- (b) 把存量的假 0 改成一个哨兵值（-1）：
--     -1 在一个 NOT NULL 的计数列里是个魔法数，任何一处 SUM / MAX / 界面文案
--     都会把它当成一个真的数印出来（「还有 -1 个格子取不到值」）。
--
-- (c) 把已出稿的 docx 读回来重扫一遍，替存量行补上真值：
--     这是唯一能真正【补数】的做法，但它要让一次数据修复依赖对象存储，
--     而架构守卫 A2 恰恰禁止在 FileUsageReconcileJob 与 SealImageController 之外
--     调 FileClient#getContent（V5 §1.9 / 测试 #36）。为一批存量报告开这个口子，
--     代价是把「服务端不碰文件字节」这条纪律凿一个洞。
--     而且它修不了根本：下一个后加的测量列会重演同一件事。
--
-- 放开成可空 + 定稿闸对 NULL 不放行（REPORT_COMPOSE_COUNTS_UNMEASURED = 1_042_007_043），
-- 出路是【重新成文一次】：QlzgReportComposeServiceImpl 无条件调 updateComposeCounts，
-- 三列一次 UPDATE 写完，所以重新成文之后 NULL 必然消失，不需要任何人工判断。
--
-- -------------------------------------------------------------------------------------
-- 第 3 节：清哪些行、不清哪些行 —— 这里有一处【刻意不对称】
-- -------------------------------------------------------------------------------------
-- placeholder_remaining 【不清】：它是三列里唯一一列自建表（脚本 04）起就在的，
-- 成文那一次 UPDATE 从 I5-b 起就无条件写它（方法当时叫 updatePlaceholderCounts，
-- 脚本 23 往同一条语句里加了第三列并改名成 updateComposeCounts），
-- 所以任何 word_file_id 非空的行上它【基本】是真值 ——
-- 唯一的例外是成文于 I5-b 之前的行，那些行上它同样是 DEFAULT 0。
-- 那一批不需要单独处置：它们必然也在脚本 21 / 23 之前，
-- 所以后两列一律是 NULL，而定稿闸对三列是【任一为 NULL 即拦】，照样拦得住。
-- 反过来清它的代价是确定的：把绝大多数行上唯一一份确实知道的测量也丢掉。
--
-- placeholder_scan_hits 与 value_missing_count 【一律清成 NULL】，包括那些
-- 其实是脚本 21 / 23 之后成文、真的数出 0 的行。这是本脚本的代价，而且是刻意接受的：
-- 库里没有任何一列能区分「脚本 21 之后成文、真的数出 0」与
-- 「脚本 21 之前成文、0 是 DEFAULT」—— compose_stale 与 word_file_id 对两种行都一样，
-- qlzg_report_version 的时间戳也没有一个可比的基线（脚本什么时候在哪个库上跑过，没人记）。
-- 既然分不清，就只能在两个方向里挑一个：
--   把「没数过」显示成「0 个」 ⟹ 界面与定稿闸【一起】放行一份可能印着半成品的法定报告；
--   把「数过且干净」显示成「—」⟹ 少数几份确实干净的报告在界面上少说一句「0 个」。
-- 前者是不可逆的合规事故（《资产评估法》第 28 条的交付物），后者是一次显示上的保守。
-- 而且后者影响面很小：已经 FINALIZED 的行不再有任何闸读这三列（定稿只走 DRAFT 那一条边），
-- 还是 DRAFT 的行本来就要重新成文才能定稿，重新成文就把真值写回来了。
--
-- ⚠️ 本脚本【不改】R10 的事实装载（QlzgRuleFactLoader 那两个 zeroIfNull）。
--    改法本来是有的 —— 换成 -1 这个「看得出来的假值」，与同一个 loader 里
--    report.reportToBaseDays 缺日期时给 -1 的既有手法一致，R10 就会 BLOCK 而不是恒过。
--    不做的理由：R10 的 message_template 会把那个数原样渲进命中说明，
--    评估师读到的是「仍有 -1 个模板占位符未闭合」，而他要找的其实不是占位符、
--    是「这份产物没被扫过」。改文案就要动脚本 07 的 48 条种子，
--    而那份种子被 QlzgSeedRulePinTest 钉住。
--    留着它的后果是可控的：闸 B 对 NULL 已经 fail closed，
--    所以这类报告【定不了稿】；R10 在 preview 下仍然会显示通过，
--    而评估师一旦照报错重新成文，三列就都有真值了，那个绿勾也就名副其实了。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 第 4 节：三列改成可空，DEFAULT NULL
-- -----------------------------------------------------------------------------
-- ⚠️ MODIFY COLUMN 要把整条列定义重述一遍，所以下面三段 COMMENT 是【在原文上追加】，
--    不是重写 —— 原文里的每一条「注意：」都还成立。
--    COMMENT 里不用表情符号（MySQL 8 的 information_schema.COLUMNS.COLUMN_COMMENT
--    本身是 utf8mb3，4 字节字符存不进去，会变成一个 ?）。

ALTER TABLE `qlzg_report`
    MODIFY COLUMN `placeholder_remaining` int NULL DEFAULT NULL COMMENT '剩余未闭合占位符数，> 0 则闸 B 阻断出稿（REPORT_PLACEHOLDER_REMAINING）。注意：NULL 表示这一份成文产物还没有被数过（新建的报告还没成文），0 表示数过了且一个都不剩，两者不是一回事；定稿闸对 NULL 不放行（REPORT_COMPOSE_COUNTS_UNMEASURED）。注意：本列是三列里唯一一列自建表起就在的，成文那一次 UPDATE 一直无条件写它，所以 word_file_id 非空的行上它基本都是真值，脚本 31 刻意不清它（成文于 I5-b 之前的行是例外，而那一批必然也被后两列的 NULL 拦下）';

ALTER TABLE `qlzg_report`
    MODIFY COLUMN `placeholder_scan_hits` int NULL DEFAULT NULL COMMENT '成文时用 QlzgPlaceholderScanner（字面量 {{ }} 配对扫描）对【渲染产物】扫出的占位符出现次数。与 placeholder_remaining（poi-tl 语法扫描）是两套互不相同的识别逻辑，R10 要求两者同时为 0。注意：poi-tl 扫不到 {{building-area}} 这类名字语法不合规的占位符，它们会原样印在法定报告上且不报错，所以 placeholder_remaining 为 0 不能单独证明纸上没有占位符。注意：NULL 表示这份产物从来没被 scanner 扫过，0 表示扫过了且一处都没有；本列由脚本 21 后加，当时是 NOT NULL DEFAULT 0，于是那一刻库里已有的行全部拿到一个看起来像测量结果的假 0，脚本 31 把它们一律清成 NULL（分不清哪些是真的 0，两个方向里只有这个是安全的）。定稿闸对 NULL 不放行，出路是重新成文一次';

ALTER TABLE `qlzg_report`
    MODIFY COLUMN `value_missing_count` int NULL DEFAULT NULL COMMENT '成文时取不到值的模型键个数（渲染产物上它们显示为【缺值】key 或【未映射】名字）。注意：闸 B 的两个占位符计数都数不到它 —— 那两个认的是花括号，而这两个标记刻意不带花括号（理由见 QlzgReportRenderModel 的类注释：带了就会与「渲染器没认出来的占位符」混成同一个数，而两者的修法完全不同）。注意：数的是去重之后的模型键，不是纸面出现次数，界面文案不要说成「纸上有 N 处」。注意：定稿按本列 > 0 阻断（REPORT_VALUE_MISSING），且这一道闸与复核档位无关 —— ADVISORY / OFF 档下规则不拦人，但没有任何一种机构内控配置应该允许交付一份印着【缺值】的报告。注意：NULL 表示这份产物从来没被数过缺值，0 表示数过了且一格都不缺；本列由脚本 23 后加，当时同样是 NOT NULL DEFAULT 0，脚本 31 把存量行一律清成 NULL，定稿闸对 NULL 不放行（REPORT_COMPOSE_COUNTS_UNMEASURED），出路是重新成文一次';

-- -----------------------------------------------------------------------------
-- 第 5 节：清掉存量行上的假 0
-- -----------------------------------------------------------------------------
-- 只清后两列，理由见头部第 3 节。
-- 逻辑删的行一起清：qlzg_report 的 deleted 由 MyBatis-Plus 管，
-- 而这三列是【测量记录】，不是业务数据 —— 一份被逻辑删的报告如果哪天被翻出来看，
-- 它上面那个假 0 同样是假话。

UPDATE `qlzg_report`
SET `placeholder_scan_hits` = NULL,
    `value_missing_count`   = NULL;

-- -----------------------------------------------------------------------------
-- 第 6 节：自检
-- -----------------------------------------------------------------------------

-- 6.1 三列都是可空、DEFAULT NULL
-- 期望：3 行，IS_NULLABLE 全是 YES，COLUMN_DEFAULT 全是 NULL
SELECT ORDINAL_POSITION, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_report'
  AND COLUMN_NAME IN ('placeholder_remaining', 'placeholder_scan_hits', 'value_missing_count')
ORDER BY ORDINAL_POSITION;

-- 6.2 后两列一个非 NULL 都不剩，placeholder_remaining 一个 NULL 都不新增
-- 期望：scan_hits_nonnull = 0，value_missing_nonnull = 0，
--       remaining_null = 0（本库里的行都是成过文的，那一列一直是真值）
SELECT SUM(`placeholder_scan_hits` IS NOT NULL) AS scan_hits_nonnull,
       SUM(`value_missing_count` IS NOT NULL)   AS value_missing_nonnull,
       SUM(`placeholder_remaining` IS NULL)     AS remaining_null,
       COUNT(*)                                 AS total
FROM `qlzg_report`;

-- 6.3 🔴 现在【定不了稿】的那些行 —— 这一份清单就是脚本 23 要的「说清楚哪些历史报告没经过这道闸」
-- 判据：还是 DRAFT（定稿只走 DRAFT 这一条边，FINALIZED / VOIDED 的行不再有任何闸读这三列）、
--       成过文（word_file_id 非空，所以它不是「还没成文」那种 NULL）、
--       且三列里有 NULL（定稿会被 REPORT_COMPOSE_COUNTS_UNMEASURED 拦下）。
-- 出路一律是【在报告作业台上重新成文一次】，成文无条件写这三列。
-- 期望：能一眼看完的几行；行数很大说明这个库跨脚本 21 / 23 升级过，
--       交付前要把这一批全部重新成文，否则它们的定稿按钮一律按不动
SELECT `id`, `report_no`, `status`, `word_file_id`,
       `placeholder_remaining`, `placeholder_scan_hits`, `value_missing_count`
FROM `qlzg_report`
WHERE `deleted` = 0
  AND `status` = 'DRAFT'
  AND `word_file_id` IS NOT NULL
  AND (`placeholder_remaining` IS NULL
       OR `placeholder_scan_hits` IS NULL
       OR `value_missing_count` IS NULL)
ORDER BY `id`;

-- 6.4 已经定稿 / 作废的行里有多少也被清成了 NULL —— 它们只是界面上显示「—」，不影响任何闸
-- 期望：一个数，记进交付说明；不要试图替它们补数（补数要读 docx，见头部第 2 节 (c)）
SELECT `status`, COUNT(*) AS rows_with_null_counts
FROM `qlzg_report`
WHERE `deleted` = 0
  AND `status` <> 'DRAFT'
  AND (`placeholder_scan_hits` IS NULL OR `value_missing_count` IS NULL)
GROUP BY `status`;

-- 6.5 48 条规则的种子集没有被本脚本碰过（启用面仍是脚本 27 之后那一档）
-- 期望：total = 48。本脚本一行规则都不改 —— 缺值与占位符走【闸】不走【规则】，
--       这条边界在脚本 23 第 2 节已经定死，R10 的 expr 与文案都不动
SELECT SUM(`enabled` <> 0) AS enabled_1,
       SUM(`enabled` = 0)  AS enabled_0,
       COUNT(*)            AS total
FROM `qlzg_review_rule`;
