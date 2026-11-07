-- =============================================================================
-- 启凌智估 增量脚本 30：退化形态的部署初始化
--
-- 日期：2026-11-05
-- 归属：I6-f（退化形态开关 enlev.qlzg.modules，方案 §2.6.5 交付物表第 ② 行）
--
-- 🔴 跑法（与本目录其余脚本一致）：
--     mysql -uroot -p123456 --default-character-set=utf8mb4 -D "ainb-professional-init" \
--         < sql/mysql/update/2026-11-05-qlzg-30-degraded-form-init.sql
--    不带 --default-character-set 的话本机客户端默认送 gbk，reason 里的中文会变 mojibake。
-- 🔴 必须【直连 MySQL】、不能过 MyBatis：租户拦截器会给每一条 SQL 加上 tenant_id = ?，
--    而本脚本要写的恰恰是【跨租户】的一批行（每个租户一行）。
--
-- -----------------------------------------------------------------------------
-- 这个脚本做什么、不做什么
-- -----------------------------------------------------------------------------
--
-- §2.6.5 把「退化形态的部署初始化脚本」拆成三件事：
-- 「写 qlzg_review_waiver 那一行、关菜单、只留 4 个页面」。本脚本只做第一件，
-- 另两件【不在 SQL 里】，理由逐条：
--
--   ① 写 qlzg_review_waiver 那一行 —— ✅ 本脚本
--      V5 line 1475：「REPORT_ONLY 在部署初始化时写一行 ORG 级记录」。
--      这一行是 D17 ② 的载体：法第 26 条的程序责任不因关闭功能而消失，
--      三年后要能回答「谁在什么时候决定不跑机器复核」。
--      没有它，QlzgReviewWaiverService#resolveDegradedReviewMode 会抛
--      DEGRADED_REVIEW_WAIVER_MISSING，退化形态下【一份报告都建不出来】。
--
--   ② 关菜单 —— ❌ 不在 SQL 里，在运行时的菜单可见性 SPI 里
--      🔴 刻意【不】用 DELETE / UPDATE system_menu 来关菜单：
--      那是一次不可逆的写操作，而形态是【配置】（enlev.qlzg.modules）。
--      把配置写进数据的话，客户从 REPORT_ONLY 升到 STANDARD 时要靠人记住
--      当初删了哪些行 —— 而 system_menu 有 97 行种子、qlzg 自己又建了一批，
--      记错一行就是一个「升级之后菜单还是少一块」的现场，且没有报错。
--      运行时过滤是可逆的：改配置 + 重启，菜单自己回来。
--
--   ③ 只留 4 个页面 —— ❌ 不在 SQL 里，前端按 GET /qlzg/module/current 的返回渲染
--      同 ②：那是配置的形状，不是数据的形状。
--
--   ④ 🔴 精简 schema（D17 ③「关掉的模块不在数据库里留半张表」）也不在本脚本里。
--      表清单的【唯一权威】是 QlzgModuleEnum#tablesOf(Set)（45 张表的归组，
--      由测试 #31 ModuleAssemblyDisciplineTest 第 ① 条钉住）。
--      本脚本【刻意不复制】那份清单：复制就有第二份会漂开的事实，
--      而漂开的表现是「部署文档说要 DROP 21 张、代码认为该 DROP 19 张」，
--      多出来的两张表在库里静静地躺着，谁也看不出它们不该在。
--      要生成精简 schema，从运行中的实例读 QlzgModuleProperties#tables()。
--
-- -----------------------------------------------------------------------------
-- 🔴🔴 在 STANDARD 形态的库上跑本脚本会发生什么
-- -----------------------------------------------------------------------------
-- 什么都不会发生 —— 这是设计，不是运气。
-- 下面第 ② 步的 WHERE 里带着 @review_installed = 0 这个条件：
-- 只要库里存在机器复核模块的三张表中的任意一张，INSERT 就选出 0 行。
--
-- 为什么非要这道闸：一行 ORG 级 to_mode = 'OFF' 的留痕在 STANDARD 形态下
-- 【会被 QlzgReviewModeResolver 读到】，于是该机构之后新建的每一份报告
-- 的 review_mode_effective 都冻结成 OFF —— 机器复核静默地全机构关掉了，
-- 而界面上没有任何一处报错，只有报告页顶部那条灰条（多数人不看）。
-- 一次误跑脚本换来一个全机构的复核失效，这个不对称决定了闸必须在脚本里，
-- 不能只写在文档里。
--
-- =============================================================================

-- -----------------------------------------------------------------------------
-- ⓪ 部署实施人先把下面两个变量改掉，再跑本脚本
-- -----------------------------------------------------------------------------
-- 🔴 waived_by 是 NOT NULL 列，它回答的是法第 26 条的「责任落到人」。
--    忘了改的话 INSERT 会以「Column 'waived_by' cannot be null」失败 ——
--    这是【想要的】失败：一行没有主人的留痕等于没有留痕，
--    而它不会报错，只会在三年后的质询现场变成一句「查不到是谁决定的」。
-- 🔴 这里填的是【实施人】的 user_id，不是超管 1：
--    决定买一个没有复核模块的形态的是机构与实施方，不是平台的内置账号。
SET @implementer_user_id = NULL;

-- 实施人当时的角色名（varchar(64)，可空）。存【名字】不存 id 也不存 code，
-- 理由见 QlzgReviewWaiverServiceImpl#snapshotRoles 的注释：这一列要在 30 年后被念出来。
SET @implementer_role    = NULL;

-- -----------------------------------------------------------------------------
-- ① 探明本库装没装机器复核模块的表
-- -----------------------------------------------------------------------------
-- 🔴 用【表存在性】判形态，而不是去读某个配置表里的形态名：
--    配置在 yaml 与环境变量里，SQL 够不着；而 D17 ③ 保证了
--    「模块没装 ⟺ 它的表不在」，于是表存在性就是形态在数据库里唯一的投影。
--    三张表都列上是为了容忍「半张表」这种不该出现但可能出现的状态 ——
--    只要有一张在，就按「装了」处理，宁可不写也不能误写。
SET @review_installed = (SELECT COUNT(*)
                         FROM information_schema.TABLES
                         WHERE TABLE_SCHEMA = DATABASE()
                           AND TABLE_NAME IN ('qlzg_org_review_config',
                                              'qlzg_review',
                                              'qlzg_review_run'));

-- -----------------------------------------------------------------------------
-- ② 给每个还没有【生效中】ORG 级 OFF 行的租户补一行
-- -----------------------------------------------------------------------------
-- 🔴 from_mode 与 to_mode 【同为 OFF】，这不是笔误：
--    退化形态下没有任何人「把档位从 ADVISORY 改成 OFF」——
--    qlzg_org_review_config 这张表压根不存在，也就没有「改之前」这个状态。
--    写 ADVISORY → OFF 会在档案里造出一个从来没发生过的动作，
--    而 30 年后念这一行的人会据此认定「有人在配置页上点过一次」。
--    QlzgReviewWaiverService#recordDegradedStatutoryAck 的 PROJECT 级行同理。
--
-- 🔴 ack_text 留 NULL：这一行不是一次【法定评估业务的知情降级】，
--    它是一次部署交付记录。法定项目的告知确认另有一行 PROJECT 级的，
--    由立项那一刻写（D17 ⑦），ack_text 取
--    QlzgReviewNoticeText.DEGRADED_STATUTORY_ACK_TEXT 的逐字快照。
--    ⚠️ 于是「ack_text 非空 ⟺ 法定评估业务的知情确认」这个等价关系
--    （QlzgReviewWaiverRecord#requiresAck 的注释）在退化形态下【仍然成立】。
--
-- 🔴 effective_to 留 NULL = 长期有效。这一行的终点是「换成带复核模块的形态」，
--    而那一次是【重新部署】，不是在本脚本里回填。
--
-- 🔴 reason 里必须含「退化形态」四个字：测试 #32 第 ③ 条逐字要求这个词。
SET @degraded_reason = '本机构采购的部署形态为退化形态（未安装机器复核模块），'
    '平台复核规则一条都不会运行。该决定由部署实施方与本机构在交付时共同确认，'
    '法第 26 条要求的内部审核由本机构自行组织、自行留痕、自行承担。';

INSERT INTO `qlzg_review_waiver` (`waive_scope`, `scope_ref_id`, `report_id`, `project_id`,
                                  `from_mode`, `to_mode`, `reason`,
                                  `waived_by`, `waived_by_role`,
                                  `statutory_acknowledged`, `ack_text`, `rejected`,
                                  `effective_from`, `effective_to`,
                                  `creator`, `updater`, `tenant_id`)
SELECT 'ORG', t.`id`, NULL, NULL,
       'OFF', 'OFF', @degraded_reason,
       @implementer_user_id, @implementer_role,
       0, NULL, 0,
       NOW(), NULL,
       'qlzg-30', 'qlzg-30', t.`id`
FROM `system_tenant` t
WHERE @review_installed = 0
  AND t.`deleted` = 0
  -- 🔴 幂等：同一租户只允许一行【生效中】的 ORG 级 OFF 记录。
  --    这是 QlzgReviewWaiverServiceImpl#revokeInEffect 维护的不变量，
  --    而 resolveDegradedReviewMode 取的是「第一个命中的」——
  --    有两行的话它取到哪一行取决于 id 顺序，档案里就会有两行都说自己授权了这件事
  AND NOT EXISTS (SELECT 1
                  FROM `qlzg_review_waiver` w
                  WHERE w.`waive_scope` = 'ORG'
                    AND w.`scope_ref_id` = t.`id`
                    AND w.`deleted` = 0
                    AND w.`rejected` = 0
                    AND w.`to_mode` = 'OFF'
                    AND w.`effective_to` IS NULL
                    AND w.`effective_from` <= NOW());

-- -----------------------------------------------------------------------------
-- ③ 交付自检：跑完之后这一段必须能回答三个问题
-- -----------------------------------------------------------------------------
-- 🔴 这一条 SELECT 是脚本的一部分，不是可选的收尾。
--    「跑了脚本」与「脚本起作用了」是两件事，而本脚本在 STANDARD 库上
--    会【静默地什么都不做】—— 那是设计，但对一个正在交付 REPORT_ONLY 的人来说，
--    它同样意味着「他以为自己写进去了、其实一行都没有」。
--    区分这两种情况的唯一办法是把结果打出来看。
SELECT @review_installed                                    AS `review模块的表数（0=退化形态，本脚本才生效）`,
       (SELECT COUNT(*)
        FROM `qlzg_review_waiver`
        WHERE `waive_scope` = 'ORG'
          AND `to_mode` = 'OFF'
          AND `effective_to` IS NULL
          AND `rejected` = 0
          AND `deleted` = 0
          AND `creator` = 'qlzg-30')                          AS `本脚本写下的行数`,
       (SELECT GROUP_CONCAT(CONCAT(`scope_ref_id`, ':', IFNULL(`waived_by`, '空')) ORDER BY `id`)
        FROM `qlzg_review_waiver`
        WHERE `waive_scope` = 'ORG'
          AND `to_mode` = 'OFF'
          AND `effective_to` IS NULL
          AND `rejected` = 0
          AND `deleted` = 0)                                  AS `生效中的机构级OFF行（租户:决定人）`;

-- 🔴 上面第三列里出现「:空」的话，说明有一行 waived_by 是空的 ——
--    那是本脚本跑之前的存量行（waived_by 是 NOT NULL，本脚本写不出空值），
--    要去查它是怎么来的。

-- =============================================================================
-- 完
-- =============================================================================
