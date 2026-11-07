-- =============================================================================
-- 启凌智估（qlzg）增量脚本 21：复核运行的失败态两列 + 报告占位符第二探测器 + 规则启用面收窄
-- =============================================================================
-- 事实源：脚本 07「处置 2」纪律 (a)、V5 §11.9 R10 / R13 / R14 / R30 / R35 的判定要点、
--          QlzgReviewFactRoots 对 SIGNS_ROOT 留的那个坑
-- 前置依赖：04（qlzg_report 建表）、05（qlzg_review / qlzg_review_run 建表）、07（48 条规则种子）
-- 迭代：I5（I5-b 规则引擎）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 同一条纪律：增量脚本只能往前走，不回头改 05 与 07。
--    07 是【已跑过】的种子脚本，改它恰好会制造「行存在、但形状是旧的」这种静默状态。
--    所以第 4 节用 UPDATE 翻 enabled，而不是回去改 07 的 VALUES ——
--    这也正是 07 处置 5 自己写的口径：「各迭代上线时只翻 enabled，不要重新 INSERT」。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节要解决的问题：脚本 07 要求写一个【不存在的列】
-- -------------------------------------------------------------------------------------
-- 07 处置 2 的纪律 (a) 原话：expr 引用了 loader 没声明的事实名 →
--   「qlzg_review_run.status = FAILED、qlzg_review.passed 置 NULL，绝不能置成通过」。
-- 而 05 建的 qlzg_review 与 qlzg_review_run 【都没有 status 列】。
--
-- 只按 07 的后半句做（passed 置 NULL）是不够的，理由在 05 自己的列注释里：
--   passed 是三值语义 —— 1 = 跑了且全过；0 = 跑了但有 BLOCK 未清零；NULL = 根本没跑（OFF 档）。
--   NULL 已经被 OFF 档占用了。再把「跑炸了」也塞进 NULL，
--   两种完全不同的事实在档案里长得一模一样：
--     OFF 档 = 机构【决定】不跑，有降级留痕，是被允许的；
--     FAILED = 系统【没能】跑完，是缺陷，必须有人去修。
--   30 年后调档案的人问「这份报告为什么没有复核结论」，
--   答案不能是「查不到，两种可能都有」。
--   05 头部更正 2 明写「不许把 NULL 写成 0」，同一条纪律的反面就是「不许让 NULL 承担两个含义」。
--
-- 🔴 所以补一列 run_status 把三值拆开：
--     OK     = 跑完了，passed 按真实判定写 0 或 1
--     FAILED = 至少一条规则求值失败（事实缺失 / 表达式运行期异常），passed 强制 NULL
--     SKIPPED = OFF 档，一条规则都没跑，passed 强制 NULL，且必须有 qlzg_review_waiver 留痕
--   passed 仍是【事实】，run_status 是【这次运行本身的结局】，两列正交、不互相推导。
--
-- ⚠️ FAILED 不等于「不拦」。闸 C 在 ENFORCE 档下的判据是「BLOCK 未清零」，
--    而 FAILED 时 block_count 可能是 0（炸在第 1 条，后面 47 条没跑）。
--    🔴 定稿入口必须把 run_status='FAILED' 单独当一道闸拦下来，
--       否则「复核炸了」会因为没有 BLOCK 而被当成「复核通过」。
--    这条落在 I5-d，错误码沿用 REVIEW_RULE_FACT_MISSING（它已经把话说明白了）。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节要解决的问题：R10 的第二个判据在复核期【无法重新测量】
-- -------------------------------------------------------------------------------------
-- V5 §11.9 R10 的判定要点是两半：
--   ① qlzg_report.placeholder_remaining == 0
--   ② 且全文扫 \{\{?[\w.]+\}?\} 无残留
-- 07 里 R10 的 expr 忠实地写成了两个事实：
--   report.placeholderRemaining == 0 && report.placeholderScanHits == 0
--
-- ① 有列（04 建的 placeholder_remaining，I4-d 成文时写）。② 【没有列】。
-- 而 ② 要在复核期重新测量，就得把已出稿的 docx 从对象存储读回来、再开一次 XWPFDocument 扫一遍 ——
-- 让规则引擎依赖文件存储是错的：复核是纯库内计算，一旦要下载文件，
-- 「预览」这个动作的耗时与失败面就与存储可用性命绑在一起了。
--
-- 🔴 处置：成文时就把 ② 的结果也持久化。I4-d 已经算过它、只是丢掉了 ——
--    QlzgReportComposeServiceImpl 先调 QlzgDocxRenderer.residuals() 得 ①，
--    而 QlzgPlaceholderScanner（B 遍字面量扫描，与渲染器是【两套独立代码】）
--    在成文流程里只被用来扫【模板】，从没扫过【产物】。
--    补一列 placeholder_scan_hits，成文时对产物跑一次 scanner，把 totalOccurrences() 存进去。
--
-- 【为什么两个探测器都要留，不能只留一个】
--   residuals() 认的是 poi-tl 的语法（名字正则 ((#)?[\w\u4e00-\u9fa5]+(\.[\w\u4e00-\u9fa5]+)*)?），
--   scanner 的 B 遍认的是人眼看得见的 {{ / }} 配对。
--   QlzgPlaceholderScanner 的类注释里已经实测出前者的盲区：
--     {{building-area}}（连字符）、{{ right_type }}（空格）、{{building_area}（少一个右括号）
--     三者 poi-tl 【都扫不到】，渲染后原样印在法定报告上，且不抛异常、不打日志。
--   🔴 也就是说 ① 单独为 0 【不能】证明纸上没有占位符。R10 写成两个事实的与，
--      正是为了让这两套互不相同的识别逻辑互为兜底 —— 这是本脚本唯一一处
--      「同一件事测两遍」的冗余，而它是刻意的。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：rule_set_version 的取值口径（不加列，只定规矩）
-- -------------------------------------------------------------------------------------
-- qlzg_review.rule_set_version 是 05 建的列，注释要求它回答
-- 「这份报告当时是按哪一版规则判的」，但 V5 与 07 都没说这一版号从哪来。
--
-- 🔴 口径：不手写常量，而是对【本次参与判定的规则行】算一个内容指纹 ——
--    把每条规则的 rule_code / expr / expr_params / severity / law_domain / enabled
--    按 rule_code 排序后拼串，取 SHA-256 的前 32 个十六进制字符（128 位，列宽 varchar(32) 刚好）。
--    实现在 QlzgRuleSetVersion。
--
-- 【为什么不用手写的 v1 / v2】
--   手写版本号要求「每次改规则的人记得回来 +1」。而改规则的入口有两个：
--   增量 SQL（本脚本这种）与 I5-e 的规则配置页。后者是【运行期】改的，
--   机构技术负责人调一个阈值就走了，他不可能同时去改一个 Java 常量并发版 ——
--   于是版本号停在 v1，而两家的规则集已经不一样了。
--   内容指纹不需要任何人记得任何事：规则行一变，指纹就变。
--   代价是它不可读（看不出「第几版」），但档案要回答的是
--   「这两份报告是不是按同一套规则判的」，指纹恰好只回答这一个问题，且答得可靠。
--
-- 🔴 指纹必须包含 enabled：本脚本第 4 节翻掉 10 条 enabled，
--    翻之前与翻之后出的报告，判定依据【确实不同】，版本号必须不同。
--    漏掉 enabled 的话，「R13 当时跑没跑」这个 30 年后的问题又回到查不出来。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 4 节：把 10 条规则翻成 enabled=0 —— 「查不到事实的规则不许假装通过」
-- -------------------------------------------------------------------------------------
-- 07 处置 5 定的口径是 38 开 / 10 关（R37–R46 关，它们的迭代在 MVP 之外）。
-- I5-b 把 48 条 expr 引用的每一个事实名逐个对到库里的列与已有的 Java 代码上，
-- 结论是：38 条里有 10 条引用了【本版本没有任何数据源】的事实。
--
-- 🔴 这 10 条不能照 07 处置 2 的纪律 (b) 填中性值了事，因为 (b) 的前提是
--    「loader 声明过、而这份报告确实没有这类数据」。这 10 条不是「这份报告没有」，
--    是【所有报告都不可能有】—— 写它们的那张表 / 那一列压根还没建。
--    填中性值的结果是一条恒绿或恒红的检查：
--      恒绿：R14 的 nonAppraiserSignerCount 填 0 → 永远通过 → 法定评估的签名人资格
--            从来没被检查过，而档案里写着「R14 未命中」。
--            🔴 这是最坏的一种：一段恒绿的检查比没有检查更坏，
--               因为它把「没查」记成了「查过、没问题」，并且要存 30 年。
--      恒红：R13 的 signerCount 填 0 → 永远命中 BLOCK → I5 上线当天每份报告都定不了稿，
--            报错说「签名人数不足 2」，而签章模块要到 I30 才存在。
--            排查的人会先去查签名数据，查不到，然后得出「规则引擎是坏的」的结论。
--    QlzgReviewFactRoots 的 SIGNS_ROOT 注释已经把这个坑点名留给 I5，
--    并且明写「别默认成 0 就完事」。本节就是那个坑的处置。
--
-- 🔴 判据只有一条，且刻意从严：【一条规则只有在它 expr 引用的每一个事实都能真算出来时才启用】。
--    「一半事实能算、另一半不能」也算不启用 ——
--    半条检查比没有检查更危险，因为它在清单上显示成一条完整的、绿色的规则，
--    技术负责人看见 R35 通过，会认为折现率变更与审批链哈希【两件事】都核过了。
--
-- 【翻掉的 10 条与各自的解封条件】
--   R03  report.locationVariantCount        需先定「全文」的取样面（渲染产物还是节文本）与地址归一口径，
--                                           V5 只给了归一化的三个例子（全半角 / 空格 / 号楼 vs #），
--                                           凭三个例子写出来的归一化会漏判，而漏判的表现是恒绿。
--   R13  signs.signerCount 等                I30 签章模块（qlzg_sign / qlzg_org_appraiser 两张表还没建）
--   R14  signs.nonAppraiserSignerCount       同上。🔴 R14 是这 10 条里最危险的：
--                                           它的中性值方向是【恒绿】，而它守的是法第 3 条 + 第 28 条
--                                           「法定评估须两名评估师」。解封时它必须与 R13 同时开。
--   R18  fields.areaTypeConflictCount        需给 qlzg_report_field 加一个「本值用的是哪种面积口径」的标记列。
--                                           现在全文没有任何 area_type 相关代码，
--                                           而 GB/T 50291 的建筑面积 / 套内 / 使用面积混用是真实高频缺陷。
--   R19  fields.unitPriceAreaTypeMismatchCount 同 R18，且还要 qlzg_case.area_type 参与（V5 R19 点名）。
--   R24  category.valueTypeAllowed           🔴 V5 R24 的判定要点写的是「查 qlzg_category.value_type_matrix」，
--                                           而 03 建的 qlzg_category 【没有这一列】。
--                                           这是方案与 DDL 之间的一处真实缺口，不是实现漏了。
--                                           补它要同时补品类种子的价值类型矩阵（脚本 06），
--                                           而矩阵内容属于专业判断，不能由本脚本编。
--   R30  report.lastApprovalDate /           审批链在 I30。qlzg_review 的 l1_at / l2_at / l3_at 三列
--        reportDateBeforeLastApproval        在 MVP 恒为 NULL（05 的列注释自己写的），
--                                           于是「报告日不早于最后审批日」这半个判据无从测量。
--                                           🔴 R30 防的是倒签，是监管检查的重点项，
--                                              解封优先级应与 I30 绑定、不要单独提前。
--   R31  cases.selectedUntraceableCount      写入方是 I6（qlzg_provenance 的 origin_url / snapshot_file_id）。
--                                           🔴 I6 就在 MVP 里、且紧随 I5，所以这一条是【暂时】关：
--                                              I6 的脚本必须把它翻回 1。
--                                              在 I6 之前开着它的话，provenance 表恒空 → 计数恒 0 → 恒绿，
--                                              而 R31 守的正是「手动录入的案例有没有来源」，
--                                              与 R47 / R48 是一组的（07 处置 5 已论证过这组不能拆）。
--   R33  cases.maxDistanceRatio              需要「标的所在商圈半径」，QlzgCaseRecallResult 的注释
--                                           已明写全仓没有这一列。R33 是 WARN 不是 BLOCK，
--                                           但恒绿的 WARN 同样会被当成「距离核过了」。
--   R35  params.chainHashUnexplainedCount    chain_hash 在 I30（qlzg_report_version.chain_hash_at_version
--                                           MVP 恒为 NULL）。另一半 discountRateChangedWithoutReasonCount
--                                           【有】数据源（qlzg_param_snapshot.change_reason），
--                                           🔴 但按上面那条从严判据，半条也不开。
--
-- 【为什么用翻 enabled 而不是在引擎里跳过】
--   另一条路是让 loader 报「signs 根不可用」、runner 跳过引用它的规则。
--   不走它的理由：那会给「这条规则跑没跑」造出【第三个】答案
--   （跑过 / 没跑 / 跑了但跳过），而这个答案要写进 30 年的档案里去解释。
--   enabled=0 是 07 处置 5 已有的机制，语义只有一个：这一版规则集里它不参与判定。
--   规则行仍然在库里（rule_code 稳定性不破），档案仍然能回答
--   「2026 年这一版规则集里 R13 是不参与的」，而 2028 年那一版里它参与。
--   🔴 这也正是第 3 节要求指纹包含 enabled 的原因：两版的指纹不同，
--      于是「同一份 rule_code 跨了两个语义」这件事在版本号上是可见的。
--
-- 🔴 翻成 0 之后，qlzg_review.total_rules 会从 38 变成 28。
--    前端复核工作台必须如实显示「本次参与判定 28 条」，
--    不要显示成「48 条全部通过」—— 后者是把没跑的说成跑过了。
--
-- 【解封的纪律】
--   🔴 一律用 UPDATE 翻 enabled，【绝不】重新 INSERT（会撞 uk_rule_code）。
--   🔴 每翻一条都要在 QlzgRuleFactLoader 的 UNAVAILABLE 集合里把对应事实摘掉，
--      否则 QlzgRuleEnablementGuardTest 会红 —— 那道守卫钉的正是
--      「enabled=1 的规则不得引用 UNAVAILABLE 事实」这个双向契约。
--      先摘事实、再翻 enabled，顺序反了会有一次红灯，但不会有一次静默失效。

-- -----------------------------------------------------------------------------
-- 第 1 节：qlzg_review 加 run_status，qlzg_review_run 加 error_msg
-- -----------------------------------------------------------------------------

-- 🔴 NOT NULL 且【刻意不给 DEFAULT】，理由与脚本 18 的 report_type 同一条：
--    给了 DEFAULT 'OK' 的话，任何漏写这一列的 INSERT 都会静默声称「这次运行是好的」，
--    而 FAILED 恰恰是最需要被看见的那一种结局。
--    不给默认值，漏写就在 INSERT 那一刻炸，错误在写代码的人手上。
-- ⚠️ 存量行：本脚本执行时库里 qlzg_review 是 0 行（I5-d 才开始写），无对象可回填。
--    真有存量行时 MySQL 会给 ADD COLUMN 填隐式默认值 ''（不受严格模式约束），
--    '' 既不是 OK 也不是 FAILED，于是那一行【任何结局都不匹配】—— 这是诚实的，
--    它逼着人去补，而不是悄悄选一个。第 5 节的自检 5.1 会把它查出来。
ALTER TABLE `qlzg_review`
    ADD COLUMN `run_status` varchar(16) NOT NULL COMMENT '本次复核运行自身的结局，取值见 QlzgReviewRunStatusEnum：OK 跑完了（passed 按真实判定写 0 或 1）/ FAILED 至少一条规则求值失败（passed 强制 NULL）/ SKIPPED 即 OFF 档、一条都没跑（passed 强制 NULL 且必须有降级留痕）。注意：NOT NULL 且刻意无默认值 —— 给了 DEFAULT OK 的话漏写这一列的 INSERT 会静默声称本次运行是好的。注意：本列与 passed 正交，passed 是判定事实、本列是运行结局，不许互相推导。注意：FAILED 时 block_count 可能是 0，定稿入口必须把 FAILED 单独当一道闸，否则复核炸了会被当成复核通过' AFTER `passed`;

-- 🔴 可空，NULL = 这一条规则正常求值完了。非空 = 这一条炸了，
--    内容是失败原因（缺哪个事实名 / 表达式运行期异常原文）。
-- 【为什么错误信息落在明细行、而不是只落在运行头的 run_status】
--   run_status='FAILED' 只说「这次运行不完整」，不说【哪一条】不完整。
--   一次运行 28 行明细，让人在 28 行里找那一行炸的，等于没给信息。
--   前端据此把这一条显示成灰色的 UNKNOWN 问号 —— 🔴 绝不是绿色对勾
--   （QlzgReviewRunDO 与 ErrorCodeConstants 的 REVIEW_RULE_FACT_MISSING 注释都点了这一条）。
-- ⚠️ 不加索引：查法是「按 review_id 取全部明细，在内存里挑 error_msg 非空的」，
--    走的是已有的 idx_review_severity / idx_review_rule，
--    为一次运行最多 48 行的表加一个选择性极低的索引没有收益。
ALTER TABLE `qlzg_review_run`
    ADD COLUMN `error_msg` varchar(1000) NULL DEFAULT NULL COMMENT '本条规则求值失败的原因（缺失的事实名或表达式运行期异常原文）。NULL 表示正常求值完成。注意：非空时前端必须显示成灰色的 UNKNOWN，绝不能显示成绿色对勾 —— 一条查不到事实的规则被判成通过，比它被判成命中危险得多：命中会被人看见，通过会被归档 30 年' AFTER `suggestion`;

-- -----------------------------------------------------------------------------
-- 第 2 节：qlzg_report 加 placeholder_scan_hits（R10 的第二个探测器）
-- -----------------------------------------------------------------------------

-- 🔴 NOT NULL DEFAULT 0 是【对的】，与上面两列相反，理由：
--    本列的事实源是「成文时对渲染产物跑一次 QlzgPlaceholderScanner」。
--    报告创建时还没成文，此时 0 是【真值】而不是「不知道」——
--    一份还不存在的 Word 上确实一个占位符都没有。
--    而闸 C 读它之前必然先过定稿入口的 REPORT_WORD_FILE_MISSING 那道闸
--    （QlzgReportServiceImpl.finalizeReport 的第一条），
--    所以「未成文却被当成扫过了 0 个」这条路径走不到定稿。
-- ⚠️ 与 placeholder_remaining 是【两套独立识别逻辑】的结果，刻意都留，理由见头部第 2 节。
ALTER TABLE `qlzg_report`
    ADD COLUMN `placeholder_scan_hits` int NOT NULL DEFAULT 0 COMMENT '成文时用 QlzgPlaceholderScanner（字面量 {{ }} 配对扫描）对【渲染产物】扫出的占位符出现次数。与 placeholder_remaining（poi-tl 语法扫描）是两套互不相同的识别逻辑，R10 要求两者同时为 0。注意：poi-tl 扫不到 {{building-area}} 这类名字语法不合规的占位符，它们会原样印在法定报告上且不报错，所以 placeholder_remaining 为 0 不能单独证明纸上没有占位符' AFTER `placeholder_remaining`;

-- -----------------------------------------------------------------------------
-- 第 4 节：翻 enabled（10 条）
-- -----------------------------------------------------------------------------
-- 🔴 WHERE 里【必须】带 enabled = 1 这个前置条件，不是为了少改几行，
--    是为了让第 5 节的自检 5.4 能区分「本脚本翻的」与「本来就是 0 的」。
--    R37–R46 在 07 里就是 0，如果本脚本的 UPDATE 也把它们圈进来，
--    那么 affected rows 会是 20 而不是 10，而 20 这个数字看上去也像是对的
--    （48 条里关掉 20 条）—— 一个数字对不上的自检等于没有自检。
UPDATE `qlzg_review_rule`
SET `enabled` = 0
WHERE `enabled` = 1
  AND `rule_code` IN ('R03', 'R13', 'R14', 'R18', 'R19', 'R24', 'R30', 'R31', 'R33', 'R35');

-- -----------------------------------------------------------------------------
-- 第 5 节：自检（跑完肉眼核对）
-- -----------------------------------------------------------------------------

-- 5.1 三列必须已存在，且 qlzg_review.run_status 的 COLUMN_DEFAULT 为 NULL。
--     期望：3 行；run_status 那一行 IS_NULLABLE = NO、COLUMN_DEFAULT = NULL、has_no_default = 1
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT,
       (COLUMN_DEFAULT IS NULL) AS has_no_default
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND ((TABLE_NAME = 'qlzg_review' AND COLUMN_NAME = 'run_status')
    OR (TABLE_NAME = 'qlzg_review_run' AND COLUMN_NAME = 'error_msg')
    OR (TABLE_NAME = 'qlzg_report' AND COLUMN_NAME = 'placeholder_scan_hits'))
ORDER BY TABLE_NAME, COLUMN_NAME;

-- 5.2 存量行里不允许有 ''（既不是 OK 也不是 FAILED 的那一种）。期望：0 行
SELECT id, report_id, run_status
FROM `qlzg_review`
WHERE run_status = ''
   OR run_status NOT IN ('OK', 'FAILED', 'SKIPPED');

-- 5.3 enabled 的总数：期望 enabled_1 = 28、enabled_0 = 20、total = 48。
--     🔴 28 = 07 处置 5 的 38 减去本脚本翻掉的 10；20 = 07 原本关掉的 10（R37–R46）加本脚本的 10。
--     这两个数字必须与 QlzgSeedRulePinTest 里的 EXPECTED_ENABLED_COUNT（脚本 07 的 38）
--     减去本脚本的 TRIMMED 集合大小一致 —— 那个测试从磁盘解析两个脚本算出同一个 28，
--     两边独立，对不上就是有一边漂了。
SELECT SUM(enabled = 1) AS enabled_1, SUM(enabled = 0) AS enabled_0, COUNT(*) AS total
FROM `qlzg_review_rule`;

-- 5.4 本脚本翻掉的那 10 条必须全部为 0。期望：10 行、off_now 全为 1
SELECT rule_code, rule_name, severity, law_domain, enabled, (enabled = 0) AS off_now
FROM `qlzg_review_rule`
WHERE rule_code IN ('R03', 'R13', 'R14', 'R18', 'R19', 'R24', 'R30', 'R31', 'R33', 'R35')
ORDER BY rule_code;

-- 5.5 🔴 反向自检：仍然启用的规则里，不允许有 R37–R46（它们的迭代在 MVP 之外）。期望：0 行
SELECT rule_code, rule_name, enabled
FROM `qlzg_review_rule`
WHERE enabled = 1
  AND rule_code IN ('R37', 'R38', 'R39', 'R40', 'R41', 'R42', 'R43', 'R44', 'R45', 'R46');

-- 5.6 🔴 法域与严重度的配置期约束在库里也要成立：EXPERT_GUIDE 不得配 BLOCK
--     （V5 §11.9.1 纪律 2、错误码 REVIEW_RULE_SEVERITY_NOT_ALLOWED）。
--     期望：0 行。本脚本没动 severity，所以这一条查的是 07 的种子有没有写错 ——
--     放在这里是因为它是【启用面】的一部分：一条违法域约束的规则被启用，
--     后果是全机构所有项目都出不了稿，那是运维事故。
SELECT rule_code, rule_name, law_domain, severity, enabled
FROM `qlzg_review_rule`
WHERE law_domain = 'EXPERT_GUIDE'
  AND severity = 'BLOCK';

-- 🔴 本脚本的 COMMENT 一律不用表情符号：MySQL 8 的 information_schema.COLUMNS.COLUMN_COMMENT
--    本身是 utf8mb3，4 字节字符存不下、会静默变成 ?，且不可修（详见 AGENTS.md 与脚本 09 / 15 / 17 / 18）。
--    要标「这里有坑」就用「注意：」。🔴 只写在本脚本文件与 Java 注释里，那两处存得住。
-- 🔴 跑本脚本一律带 --default-character-set=utf8mb4，否则中文 COMMENT 也会一起坏。
