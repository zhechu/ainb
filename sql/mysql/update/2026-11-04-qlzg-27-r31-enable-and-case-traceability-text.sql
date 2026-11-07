-- =============================================================================
-- 启凌智估（qlzg）增量脚本 27：翻回 R31（每条选用案例可追溯）
--                              + 把它的三段文案改成与【实现出来的判据】一致
-- =============================================================================
-- 事实源：方案 §11.8.1 八类溯源表 CASE 那一行、§11.9.2 R31、验收 D8 判据①③、
--          脚本 21 第 4 节 R31 那一条（「I6 就在 MVP 里、且紧随 I5，所以这一条是【暂时】关：
--            I6 的脚本必须把它翻回 1」）与它末尾「解封的纪律」那三条、
--          QlzgProvenanceMapper#selectTraceableCaseIds、QlzgRuleFactKeys cases.selectedUntraceableCount、
--          QlzgRuleFactLoader#untraceableSelectedCount、QlzgCalculationServiceImpl#writeCaseMatches
-- 前置依赖：07（R31 的种子行）、21（把它翻成 enabled = 0）；
--          🔴 代码侧的解封必须【先】落地再跑本脚本，顺序见下面第 1 节
-- 迭代：I6（I6-a 八类溯源后端）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 / 24 / 25 / 26 同一条纪律：
--    增量脚本只能往前走，不回头改 07，也不回头改 21。
--    21 里「I6 的脚本必须把它翻回 1」那一句是**写给本脚本的**，不是写给人手工去库里点的。

-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：解封的三件事，缺一件就是一次静默失效或一次红灯
-- -------------------------------------------------------------------------------------
-- 脚本 21 末尾「解封的纪律」写的是「先摘事实、再翻 enabled」，本脚本是那条纪律的兑现，
-- 而 I6 这一条比签章那几条多一件事：**判据的实现口径**也要一起对，否则规则开了、
-- 数出来的却不是它名字说的那个数。三件事：
--
--   ① 事实供上（代码侧，已随 I6-a 落地）
--      QlzgRuleFactKeys 里 cases.selectedUntraceableCount 的 available 从 false 翻成 true，
--      并由 QlzgRuleFactLoader#untraceableSelectedCount 真的算出来。
--      🔴 这一步必须在跑本脚本【之前】完成：顺序反了的话，
--        QlzgRuleEnablementGuardTest 会红一次（「启用的规则引用了算不出来的事实」）。
--        红灯是好的那一种结局 —— 反过来的顺序（先翻 enabled、事实还没供上）
--        在 CI 里同样红，而在**库上**跑的后果是每一次复核 run_status = FAILED、
--        定稿被 REVIEW_RUN_INCOMPLETE 恒拦，且复核工作台上 29 行全是灰色问号。
--
--   ② 写入方供上（代码侧，已随 I6-a 落地）
--      QlzgCalculationServiceImpl#writeCaseMatches 在案例终选那一刻为每一条写一行
--      source_type = 'CASE' 的溯源，把 qlzg_case.evidence_file_id 抄进 snapshot_file_id、
--      把 qlzg_case.origin_url 抄进 origin_url。
--      🔴 没有这一步，R31 就是一条**恒红**的 BLOCK：表里一行 CASE 都没有，
--        计数恒等于终选条数，于是上线当天每一份用比较法的报告都定不了稿 ——
--        而脚本 21 当初关掉 R31 的理由是「恒绿」，恒红是同一个错误的镜像，
--        两者都比停用更坏（停用至少在档案里如实写着「这一版不参与判定」）。
--
--   ③ 文案对齐（本脚本第 2 节）
--      07 里那三段是按「查 qlzg_case 的 origin_url / evidence_file_id」写的，
--      而实现出来的判据是「查 qlzg_provenance 有没有一行 CASE 类溯源、且那一行里有指针」。
--      🔴 这个差别**不是**措辞问题，它会指错修复方向：
--        一条 MANUAL 案例的佐证材料是【必填】的（CASE_EVIDENCE_REQUIRED），
--        所以「案例缺证据」这个原因在手动录入那一批上压根不成立；
--        真正会命中的原因是「这条案例是在 I6 之前终选的，那次终选没有写溯源」。
--        修法是把那一次测算**重跑一遍**（重跑会补写溯源行），
--        而不是去给案例补一个它早就有了的附件。
--        按旧文案排查的人会打开案例详情、看见附件在、认定平台在胡说，
--        进而要求把 R31 再关一次 —— 而关掉的是一条**正确**的规则。
--
-- 🔴 为什么判据刻意【不】直接 join qlzg_case：
--    手动录入案例必填佐证材料，直接读活表会让 R31 恒为真 —— 恒绿的 BLOCK 比没有规则更坏，
--    它让技术负责人以为「案例可追溯」这件事有人看着，而档案里那一条写着「R31 未命中」。
--    判别力全在「溯源行在不在」上，所以第一个条件是 source_type = 'CASE' 的行**存在**，
--    第二个条件才是那一行里有没有指针。详见 QlzgProvenanceMapper#selectTraceableCaseIds 的注释。
--
-- 🔴 翻成 1 之后，qlzg_review.total_rules 会从 28 变成 29。
--    前端复核工作台如实显示「本次参与判定 29 条」（那个数读的就是 total_rules，不是写死的）。
--    同步要改的**副本**（它们都是散文，不参与判定，而写错了会误导下一个解封的人）：
--      QlzgRuleEnablementGuardTest（EXPECTED_ENABLED 28 → 29、OFF_FACT_UNAVAILABLE 摘掉 R31）
--      QlzgRuleFactKeys 类注释、QlzgReviewRuleDO#getEnabled 的注释、
--      QlzgSeedRuleScript / QlzgSeedRulePinTest 的类注释
--    🔴 另外有一批散文写的是**具体条数**而不是「28」这个数，它们同样会随解封漂，
--      本次一并改成不写数字（QlzgReviewEngine 类注释与 LOAD_FAILED_PREFIX 的注释、
--      QlzgRuleFactLoader 的两处、QlzgRuleSetVersion#of 的 @param、
--      QlzgReviewGateService#runReview 的注释），
--      前端三处「四道闸」也改成「那几道闸」（ReportWorkbench.vue 的那段**用户可见**提示、
--      reportFlow.ts、api/qlzg/report/index.ts）。
--      理由：写死条数的每一处都是下一次解封时要清一遍的过期口径，
--      而「生效条数」这个事实已经由 QlzgRuleEnablementGuardTest 钉着了，不需要第二份拷贝。

-- -----------------------------------------------------------------------------
-- 第 2 节：R31 —— 三段文案 + enabled 一次 UPDATE 写完
-- -----------------------------------------------------------------------------
-- 🔴 四个列写在【同一条】语句里，不是四条：
--    它们是同一次解封的四个面，分成四条会留下一个窗口 ——
--    文案改了而 enabled 还是 0（规则仍不参与，没人看得出错），
--    或者 enabled 翻了而文案还是旧的（规则参与判定，而它给出的修复方向是错的）。
--    后一种窗口更难发现：它不报错、不红灯，只在评估师照着建议做而无从下手时暴露。
-- 🔴 WHERE 带 enabled = 0 这个前置条件，与脚本 21 第 4 节同一条理由：
--    让 affected rows 可核对（本脚本期望 **1**），
--    也让「本脚本重复跑了两次」这件事在第二次的 0 行上响一声而不是静默通过。
-- 🔴 三列的**长度上限**是 description varchar(500) / message_template varchar(1000) /
--    suggestion_template varchar(1000)，而库里已有的最长 description 是 **486** 字 ——
--    这一列早就贴着上限跑了。超长的表现是 `ERROR 1406 Data too long for column 'description'`，
--    而它**响**（不是静默截断，本库 sql_mode 带 STRICT_TRANS_TABLES），所以只是要重写一遍。
--    🔴 于是本脚本的 description 刻意只写**判据**，把「为什么不 join 活表」「为什么与 R47/R48
--    必须同时启用」这些长篇理由留在本脚本的注释与 QlzgProvenanceMapper#selectTraceableCaseIds
--    的 javadoc 里 —— 那两处没有长度上限，而 description 是**规则配置页表格里的一列**，
--    塞 500 字的论文进去，页面上显示的也只是被截断的前两行。
-- ⚠️ message_template 里不写 🔴：库里 48 条规则的 message_template **一条都没有**那个红圈
--    （suggestion_template 有 14 条、description 有 40 条，是既有的口径），
--    而它是命中清单上那一行**一眼要读完**的话，脚本 24 专门清理过这一半。本脚本跟着这个口径。
UPDATE `qlzg_review_rule`
SET `description` =
    '被 qlzg_case_match.selected = 1 的案例（🔴 按【案例】去重，不是按匹配行：'
    '同一条案例被两次测算终选只需要一行溯源），在 qlzg_provenance 里至少要有一行 '
    'source_type = ''CASE''、report_id = 本报告，且那一行的 origin_url 或 snapshot_file_id '
    '至少有一个非空。🔴 判据刻意【不】join qlzg_case 去读它的 origin_url / evidence_file_id：'
    '手动录入案例的佐证材料是必填的，读活表会让本条恒为真 —— '
    '而一条恒绿的 BLOCK 比没有规则更坏。判别力全在【溯源行在不在】上，'
    '写入方是 QlzgCalculationServiceImpl#writeCaseMatches（I6-a）。'
    '🔴 必须与 R47 / R48 同时启用（见脚本 07 处置 5）。'
    '📌 脚本 21 第 4 节停用，脚本 27 随 I6-a 翻回。',
    `message_template` =
    '有 ${cases.selectedUntraceableCount} 条被选用的案例，在本报告上追不到出处：'
    '要么那次终选没有写下溯源行（I6 之前跑的测算），要么写下了而那一行既无来源链接也无来源快照',
    `suggestion_template` =
    '🔴 先看这批案例是哪一次测算终选的：如果那次测算在 I6 之前跑过，'
    '把【那一次测算重跑一遍】就会补写溯源行 —— 重跑是确定性引擎，同一批输入给出同一个结果，'
    '不会改变评估值，而它会为每条终选案例落一行 CASE 类溯源。'
    '如果重跑之后仍然命中，说明这些案例本身既无 origin_url 也无佐证材料'
    '（API / DISCLOSURE 两类都不强制这两项），那就去案例详情里补一个：'
    '外部链接给 origin_url，书面材料给佐证文件。'
    '🔴 存快照而不是只存链接：外部链接一定会失效（中介下架页面、政府网站改版），'
    '而报告要能自证【当时】依据的是什么 —— 档案存 15 年、法定评估存 30 年（§9.6）。'
    '🔴 别为了过关去填一个首页链接：它假装可核验，而空着是诚实的「这条追不下去」。',
    `enabled` = 1
WHERE `rule_code` = 'R31'
  AND `enabled` = 0;

-- -----------------------------------------------------------------------------
-- 第 3 节：自检（跑完肉眼核对）
-- -----------------------------------------------------------------------------

-- 3.1 R31 必须已翻成 enabled = 1，且三段文案都是新的。
--     期望：1 行，enabled = 1，has_new_message = 1，has_new_suggestion = 1，
--           expr 仍是 'cases.selectedUntraceableCount == 0'（本脚本刻意【不】改判定式）
SELECT `rule_code`, `severity`, `law_domain`, `target_kind`, `enabled`, `expr`,
       (`message_template` LIKE '%在本报告上追不到出处%')    AS has_new_message,
       (`suggestion_template` LIKE '%重跑一遍%')             AS has_new_suggestion,
       (`description` LIKE '%writeCaseMatches%'
        AND `description` LIKE '%刻意【不】join%')               AS has_new_description
FROM `qlzg_review_rule`
WHERE `rule_code` = 'R31'
  AND `deleted` = 0;

-- 3.2 生效分布必须是 29 开 / 19 关（脚本 07 灌 38/10 → 脚本 21 翻掉 10 条 → 本脚本翻回 1 条）。
--     期望：total = 48，enabled_count = 29，disabled_count = 19
SELECT COUNT(*)                                        AS total,
       SUM(`enabled` = 1)                              AS enabled_count,
       SUM(`enabled` = 0)                              AS disabled_count
FROM `qlzg_review_rule`
WHERE `deleted` = 0
  AND `tenant_id` = 0;

-- 3.3 停用的那 19 条必须是这两批，一条不多一条不少。
--     期望：19 行，且 R31 【不在】结果里。
--     🔴 少一条（比如 R13）意味着有人顺手开了一条事实还供不上的规则 ——
--        那会在下一次复核时炸成 run_status = FAILED；
--        多一条意味着有人顺手关了一条一直红的 BLOCK（§11.9.1 纪律 3 点名要防的循环）。
SELECT `rule_code`, `severity`, `expr`
FROM `qlzg_review_rule`
WHERE `deleted` = 0
  AND `tenant_id` = 0
  AND `enabled` = 0
ORDER BY `rule_code`;

-- 3.4 🔴 R31 引用的那个事实现在真的有人算 —— 这一条查的是【数据】，不是配置。
--     期望：跑过一次比较法测算的库里，case_rows > 0。
--     如果 selected_cases > 0 而 case_rows = 0，说明写入方没跑（第 1 节 ②），
--     此时 R31 会恒红：先别怪规则，去查 QlzgCalculationServiceImpl#writeCaseMatches。
SELECT (SELECT COUNT(*)
        FROM `qlzg_case_match`
        WHERE `deleted` = 0 AND `selected` = 1)                        AS selected_cases,
       (SELECT COUNT(DISTINCT `source_id`)
        FROM `qlzg_provenance`
        WHERE `deleted` = 0 AND `source_type` = 'CASE')                AS case_rows,
       (SELECT COUNT(*)
        FROM `qlzg_provenance`
        WHERE `deleted` = 0 AND `source_type` = 'CASE'
          AND (`origin_url` IS NOT NULL OR `snapshot_file_id` IS NOT NULL)) AS case_rows_with_pointer;

-- 3.5 存量影响面：有多少【已终选】的案例现在会被 R31 判成追不下去。
--     期望：一个数，读它的人要能据此决定「先重跑那几次测算，还是先定稿」。
--     🔴 本脚本【不】去回填存量：回填等于替那一次终选编一行它当时没有留下的证据，
--        而那正是 §11.8.2「写入后不可改」要防的事 —— 档案的价值在于它是当时留下的。
--        出路只有一条：重跑测算（确定性引擎，同一批输入给出同一个结果）。
SELECT COUNT(DISTINCT m.`case_id`) AS untraceable_selected_cases
FROM `qlzg_case_match` m
WHERE m.`deleted` = 0
  AND m.`selected` = 1
  AND NOT EXISTS (SELECT 1
                  FROM `qlzg_provenance` p
                  WHERE p.`deleted` = 0
                    AND p.`source_type` = 'CASE'
                    AND p.`source_id` = m.`case_id`
                    AND (p.`origin_url` IS NOT NULL OR p.`snapshot_file_id` IS NOT NULL));
