-- =============================================================================
-- 启凌智估（qlzg）增量脚本 25：把 qlzg_review_run.severity 从 NOT NULL 改成可空
-- =============================================================================
-- 事实源：QlzgRuleOutcome#error 的两个调用点（QlzgReviewEngine:201 / :230、QlzgRuleRunner:92 / :107）、
--          QlzgRuleSeverityEnum#of 的 javadoc、QlzgReviewRunDO#severity() 与 #blocksFinalizeNow()、
--          脚本 05 第 118 行（本列的原始 DDL）
-- 前置依赖：05（qlzg_review_run 建表）、21（error_msg 补列）
-- 迭代：I5（I5-d 闸 C 落库）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 / 24 同一条纪律：增量脚本只能往前走，不回头改 05。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：一个「第一次落库就撞列约束」的缺陷，而它在 I5-b 一直是潜伏的
-- -------------------------------------------------------------------------------------
-- 脚本 05 把本列建成 varchar(8) NOT NULL。但 I5-b 的引擎【按设计】会产出 severity = null 的结局行，
-- 有两条路径，都不是笔误：
--
--   ① QlzgReviewEngine#emptyRuleSetVerdict（:230）——规则集为空时造的那一行
--      rule_code = 'NO_RULES'。这一行【不属于任何规则】，于是没有 severity 可快照。
--      给它编一个档位，等于为一条不存在的规则写下一句「它的严重度是 BLOCK」——
--      而本列存在的唯一理由就是「存快照不存引用」（脚本 05 第 118 行的原话），
--      一个凭空的快照恰好把这句话变成假的。
--
--   ② QlzgRuleRunner（:107）——规则行的 severity 列为空时。
--      那里有一段注释【明确拒绝】回落一个档位：
--        「回落 BLOCK 会凭空多拦一道闸，回落 INFO 会让一条本该拦人的规则静默变成提示
--          —— 两者都是替一行坏数据做了一个它自己没说的决定。」
--      QlzgRuleSeverityEnum#of 的 javadoc 把同一条纪律又钉了一次：
--        「null / 空白【不】回落……调用方自己判空。」
--
-- 🔴 也就是说：null severity 是【契约认可】的状态，而 DDL 禁止它。
--    两边必须有一边改。改引擎（让它编一个档位）要违反上面两处已经写下来的纪律；
--    改 DDL 只需承认一件本来就成立的事实——「这一行没有严重度可记」。
--
-- 🔴 实测后果（如果不改，I5-d 落库当天）：
--    一个机构把 48 条规则全停用（或脚本 07 没跑）→ 规则集为空 →
--    emptyRuleSetVerdict 造出 severity = null 的那一行 → INSERT 报
--    「Column 'severity' cannot be null」→ 整个定稿事务回滚。
--    用户看到的是一句 SQL 列约束异常，而真相是「这个机构没有可跑的规则」——
--    排查方向会整个跑到数据库连接与 SQL 上去。
--    而 I5-b 从来没落过库（引擎刻意不写库，见 QlzgReviewVerdict 类注释），
--    所以这条一直是潜伏的，直到 I5-d 第一次 INSERT。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：为什么 NULL 在下游是【安全】的（三处已经按可空写好了）
-- -------------------------------------------------------------------------------------
-- 本脚本不需要配套改任何 Java 代码，因为读侧早就为可空做好了准备：
--
--   ① QlzgReviewRunDO#severity()：`severity == null || severity.isBlank() ? null : of(severity)`
--      ——它【已经】把 null 当成一种合法读数，不是当成坏数据抛出来。
--   ② QlzgReviewRunDO#blocksFinalizeNow()：`wasHit() && level != null && level.blocksFinalize()
--      && !waivedProperly()` ——那个 `level != null` 就是为这一列可空准备的守卫。
--      少了它，一个 null severity 会 NPE；有了它，这样的行【不】计入闸 C 的 BLOCK 数。
--   ③ QlzgReviewVerdict#of：`if (severity == BLOCK) … else if (WARN) … else if (INFO)`
--      ——三档都不匹配就【什么都不加】，注释里写着「severity 为 null 的命中行不计数」。
--
-- 🔴 「不计入 BLOCK 数」不是漏洞，因为拦住这类行的是【另一道闸】：
--    run_status != OK 在定稿入口上排在 BLOCK 计数【之前】
--    （QlzgRuleOutcome 类注释「hit = 0 在 error 上不是漏洞」那一段的原话）。
--    两道闸各管一件事：BLOCK 计数管「有没有问题」，run_status 管「这次判定完不完整」。
--    severity 为 null 的行【必然】是 error 行（hit = 0），于是必然带着 run_status = FAILED，
--    于是必然被前一道闸拦下。
--
-- ⚠️ 索引 idx_review_severity(review_id, severity, hit) 不受影响：
--    MySQL 的 BTREE 照样索引 NULL，而闸 C 那句 WHERE severity = 'BLOCK' 永远匹配不到 NULL ——
--    这正是我们要的（NULL 不是 BLOCK）。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：为什么【不】改成一个哨兵字符串（例如 'UNKNOWN'）
-- -------------------------------------------------------------------------------------
-- 那样能保住 NOT NULL，但代价更大：
--   ① QlzgRuleSeverityEnum#of 对认不出来的非空值【回落 BLOCK】（那是它写下来的纪律：
--      回落方向必须是最坏的那一个）。于是读回一行 'UNKNOWN' 得到的是一个 BLOCK，
--      任何按 severity 分组的统计（idx_rule_hit 那条注释说的「哪条规则最常被豁免」）
--      里都会多出一个并不存在的档位；
--   ② 要给一个三值枚举加第四个值，而 BLOCK / WARN / INFO 这三档是 V5 §11.9 钉的口径，
--      同时出现在 DDL 注释、枚举与前端的上色逻辑里；
--   ③ 对 NO_RULES 那一行来说，'UNKNOWN' 仍然是【一句关于严重度的话】，
--      而那一行根本没有规则可谈。NULL 说的是「这一格没有值」，两者不一样。
--
-- 🔴 一句话：NOT NULL 在这里表达的是「每一行都有严重度」，而这句话【是假的】。
--    改约束比编一个值去迁就一句假话更诚实。
--
-- -------------------------------------------------------------------------------------
-- ⚠️ 第 4 节：qlzg_review_rule.severity 保持 NOT NULL，本脚本【不动】它
-- -------------------------------------------------------------------------------------
-- 两张表上的同名列语义不同：
--   qlzg_review_rule.severity 是【配置】——一条启用的规则必须有档位，否则它判不出分量，
--     留 NOT NULL 是对的（I5-e 的保存校验也按它要求非空）；
--   qlzg_review_run.severity 是【快照】——快照的对象可能压根不存在（NO_RULES），
--     也可能已经被写坏（规则行的档位列为空），两种情况下「没有值」都是如实的记录。
-- 🔴 所以路径 ② 那个「规则行的 severity 列为空」只可能是有人直接改库改出来的
--    （NOT NULL 拦得住 NULL，拦不住空串），运行时如实记成一行 error 是对的。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 第 1 节：qlzg_review_run.severity 改成可空
-- -----------------------------------------------------------------------------

ALTER TABLE `qlzg_review_run`
    MODIFY COLUMN `severity` varchar(8) NULL DEFAULT NULL COMMENT '严重度快照：BLOCK / WARN / INFO（存快照不存引用：规则后来改了严重度，这次运行的明细仍要能自解释）。注意：本列可空，NULL 表示这一行没有严重度可记，只有两种来源——① rule_code = NO_RULES 那一行（规则集为空时造的，它不属于任何规则，编一个档位等于为一条不存在的规则写下一句假快照）；② 规则行自己的 severity 列是空串（数据被写坏了，QlzgRuleRunner 明确拒绝替它回落一个档位）。注意：NULL 的行必然是 error 行（hit = 0），所以必然带着 run_status = FAILED，由排在 BLOCK 计数之前的那道独立闸拦下，不进 blockCountUnwaived';

-- -----------------------------------------------------------------------------
-- 第 2 节：自检
-- -----------------------------------------------------------------------------

-- 2.1 列已经可空，类型与长度没变，位置没动
-- 期望：1 行，COLUMN_TYPE = varchar(8)，IS_NULLABLE = YES，COLUMN_DEFAULT = NULL
SELECT ORDINAL_POSITION, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_review_run'
  AND COLUMN_NAME = 'severity';

-- 2.2 🔴 同名列在【规则表】上必须仍然是 NOT NULL（本脚本刻意不动它，理由见头部第 4 节）
-- 期望：1 行，IS_NULLABLE = NO
-- 🔴 这一条查的是「有没有人手滑把两张表一起改了」：把配置列也放开成可空，
--    I5-e 的保存校验就成了唯一的防线，而直接改库能绕过它 ——
--    于是一条 enabled = 1 而档位为空的规则会静默地「判不出分量」
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_review_rule'
  AND COLUMN_NAME = 'severity';

-- 2.3 🔴 三个索引都还在（MODIFY COLUMN 会重建列，索引不该受影响，但这一列上挂着闸 C 的主查询路径）
-- 期望：3 行，idx_review_severity / idx_review_rule / idx_rule_hit
SELECT DISTINCT INDEX_NAME
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_review_run'
  AND INDEX_NAME <> 'PRIMARY'
ORDER BY INDEX_NAME;

-- 2.4 存量明细行里没有任何一行 severity 为空（本列此前是 NOT NULL，写不进 NULL）
-- 期望：null_rows = 0
-- ⚠️ total 可以是 0：I5-b 从来没落过库，而 I5-d 是本脚本之后才第一次 INSERT
SELECT SUM(`severity` IS NULL) AS null_rows,
       COUNT(*)                AS total
FROM `qlzg_review_run`;

-- 2.5 🔴 48 条规则的种子集没有被本脚本碰过（启用面仍是 28 / 20 / 48）
-- 期望：enabled_1 = 28，enabled_0 = 20，total = 48，null_severity = 0
-- 🔴 与脚本 21 / 22 / 23 同一条断言。最后那一列是本脚本新加的：
--    规则表上的档位一个都不该为空（它是 NOT NULL，但空串写得进去）
SELECT SUM(`enabled` <> 0)               AS enabled_1,
       SUM(`enabled` = 0)                AS enabled_0,
       COUNT(*)                          AS total,
       SUM(`severity` IS NULL OR `severity` = '') AS null_severity
FROM `qlzg_review_rule`;
