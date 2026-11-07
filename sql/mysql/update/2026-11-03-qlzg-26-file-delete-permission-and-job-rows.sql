-- =============================================================================
-- 启凌智估（qlzg）增量脚本 26：B9 第 ③ 步（撤掉 infra:file:delete 的存量授权）
--                              + 两条 infra_job 注册行（延迟物删 / 存储每日采样）
-- =============================================================================
-- 事实源：方案 §11.12 G-09 与 line 5053「I5 的修法（三步）」、§5.2 B9、
--          脚本 08 检查 6（🔴 那一条实测就是 FAIL，6 行，且脚本自己把修法与「不在本脚本里做」都写清楚了）、
--          FileServiceImpl#deleteFile / #deleteFileList、FilePhysicalDeleteJob、
--          JobSchedulerSyncRunner、StorageSnapshotJob
-- 前置依赖：01（infra_storage_snapshot 建表）、08（核验，不改数据）；
--          与 qlzg_* 表无关，本脚本一行都不碰启凌智估的表
-- 迭代：I5（I5-h，B9 第二半）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 / 24 / 25 同一条纪律：增量脚本只能往前走，不回头改 08。
--    08 里「⑥ infra:file:delete 默认 ✅ 本来就是默认状态，无需灌数据」那一句是**错的**，
--    而它错得很有代表性：把「不授予」理解成「授权的缺席」，于是只去核验、不去修。
--    核验的结果就写在同一个脚本的检查 6 里 —— FAIL，6 行。本脚本把那 6 行撤掉。
--
-- 🔴 跑之前先读第 3 节：撤存量授权会动到既有租户的行为，
--    而「动到」的方向是【收权】，收错了的表现是「租户管理员点不到文件删除按钮」。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：为什么必须有这两条 infra_job 行 —— 而「插一行」本身还不够
-- -------------------------------------------------------------------------------------
-- Quartz 的 JobDetail 与 Trigger **只**由 JobServiceImpl 经 SchedulerManager 创建，
-- 启动时没有任何一处会把 infra_job 的行灌进调度器。所以「往 infra_job 里插一行」这件事，
-- 在库里看着是一条配好的任务、在「基础设施 → 定时任务」页面上也照常显示，而它**永远不会触发**。
--
-- 实测（2026-11-03，本地 ainb-professional-init 库）：
--   SELECT handler_name FROM infra_job WHERE deleted = 0;
--     → accessLogCleanJob / errorLogCleanJob / jobLogCleanJob，**三条**，status 全是 2（暂停）。
--   SELECT trigger_name, trigger_state FROM qrtz_triggers;
--     → 11 条，**全部 PAUSED**，其中 8 条属于已经整体删掉的支付 / 商城模块（孤儿触发器）。
--   storageSnapshotJob **既不在 infra_job 里，也不在 qrtz_triggers 里** ——
--   类写好了、@Component 也注册了、StorageSnapshotJobTest 12 个用例全绿，而它从来没跑过一次。
--   后果：GB·月 计量没有任何一天的采样，infra_storage_snapshot 全表为空，而出账要靠它。
--   全程 200、无异常、无日志。
--
-- 🔴 同一个洞会立刻砸到本次新加的 filePhysicalDeleteJob 上，而且砸得更狠：
--    那个 Job 是「先逻辑删记录、延迟窗口后物删字节」的**后半截**。它不跑的表现是
--    删掉的文件的字节**永远**留在桶里 —— 存储账单一直涨，而库里那一行早已 deleted = 1，
--    连 FileMapper#selectOrphanCount 那条 WARN 都数不到它们（它只数 deleted = 0）。
--    也就是说：不注册这条任务，B9 第 ② 步就从「误删可救」变成了「误删可救 + 永久漏一笔存储」。
--
-- ⚠️ 所以本节是**两件事一起做**，缺一不可：
--    ① 这里插两行 infra_job；
--    ② 代码侧新增 JobSchedulerSyncRunner（ApplicationRunner, @Order(30)），
--       启动时把「库里有行、Quartz 里没有触发器」的行补建出来。
--    只做 ①，这两行照样永不触发；只做 ②，库里没有行可补。
--
-- 🔴 JobSchedulerSyncRunner 的三条纪律（改它之前先读它的类注释）：
--    只补不覆盖（Quartz 里已有触发器的行一个字都不动 —— 运维在页面上改过的 cron 只在 Quartz 侧）；
--    补完按库里的 status 决定是否 pauseJob（addJob 建出来的是待触发状态，
--      而 status = 2 是「暂停」，不跟着暂停一下，一个被明确停掉的任务会在下次重启后自己跑起来）；
--    处理器 Bean 不存在的行跳过并 WARN（本仓删过支付 / 商城 / CRM 等一整批模块，
--      残留的任务行给它建触发器，等于每次触发都在 infra_job_log 里记一条「找不到 Bean」的失败）。
--
-- -------------------------------------------------------------------------------------
-- status 的取值：JobStatusEnum —— 0 INIT / **1 NORMAL（开启）** / **2 STOP（暂停）**
-- 🔴 别照着库里那三行的 2 抄：那是「注册了但暂停」，本脚本要的是真的会跑。
-- handler_param 的取值见各自的 Job 类注释：
--   filePhysicalDeleteJob —— 延迟窗口天数，留空 = 默认 7（方案 §11.12 第 ② 步的原话），
--                            0 = 不留窗口（「删了就真没了」的部署形态），上限 365。
--                            🔴 它刻意配在这里而不是某个 yaml：这是「误删能救几天」与
--                            「已删文件的直连 URL 还能被取到几天」之间的那个取舍，
--                            运维必须在页面上看得见、改得动。
--   storageSnapshotJob    —— 留空 = 采昨天；补采填 2026-10-05 或 2026-10-01~2026-10-05。
--                            🔴 必须每天跑，不是月底跑一次（月末单点采样可以被规避：
--                            1 号传 1 TB、30 号删掉，按月末口径这份存储一分钱不收）。
--                            cron 取凌晨 02:30，避开 jobLogCleanJob 那三条 00:00 的。
-- -------------------------------------------------------------------------------------

-- 幂等：按 handler_name 判重，重复跑不会插出第二条
-- 🔴 FROM DUAL 不是 FROM infra_job：后者在表为空时一行都产不出来，于是「一条都没有」
--    这个最需要插入的状态恰好插不进去 —— 而新库（只导了 ainb-init.sql）就是空的
INSERT INTO `infra_job`
    (`name`, `status`, `handler_name`, `handler_param`, `cron_expression`,
     `retry_count`, `retry_interval`, `monitor_timeout`, `creator`, `updater`)
SELECT '文件延迟物理删除 Job', 1, 'filePhysicalDeleteJob', '7', '0 0/10 * * * ?',
       3, 60000, 1800000, '1', '1'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `infra_job` j
                  WHERE j.`handler_name` = 'filePhysicalDeleteJob' AND j.`deleted` = 0);

INSERT INTO `infra_job`
    (`name`, `status`, `handler_name`, `handler_param`, `cron_expression`,
     `retry_count`, `retry_interval`, `monitor_timeout`, `creator`, `updater`)
SELECT '存储用量每日采样 Job', 1, 'storageSnapshotJob', '', '0 30 2 * * ?',
       3, 60000, 1800000, '1', '1'
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `infra_job` j
                  WHERE j.`handler_name` = 'storageSnapshotJob' AND j.`deleted` = 0);

-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：把「文件删除」从租户套餐里摘掉 —— 这才是根因
-- -------------------------------------------------------------------------------------
-- 脚本 08 检查 6 的注释已经把根因指到了 TenantServiceImpl：开租户时
--   permissionService.assignRoleMenu(roleId, tenantPackage.getMenuIds());
--   permissionService.assignRoleMenuGrants(roleId, tenantPackage.getMenuIds());
-- 而 system_tenant_package.menu_ids 里含「文件删除」那个菜单
-- ⟹ **每开一个租户，它的管理员就自动拿到物理删文件的权力**。
--
-- 🔴 所以只撤存量授权是没用的：撤完第二天新开一个租户，它又回来了。
--    套餐必须先摘，存量授权才撤得干净。
--
-- 实测（2026-11-03）：套餐 111「普通套餐」的 menu_ids 有 151 项，其中含 97（文件删除）；
--    套餐 113「空套餐」是空数组，不含。
--
-- ⚠️ 只重写**确实含这一项**的那些套餐行：JSON_ARRAYAGG 不保序，
--    把所有套餐都重写一遍会平白改掉没受影响那些行的 menu_ids 顺序，
--    而顺序变化在 diff 里看起来就像「有人动过套餐」。
-- -------------------------------------------------------------------------------------

SET @fdm = (SELECT `id` FROM `system_menu`
            WHERE `permission` = 'infra:file:delete' AND `deleted` = 0 LIMIT 1);

DROP TEMPORARY TABLE IF EXISTS `tmp_qlzg26_pkg_hit`;
CREATE TEMPORARY TABLE `tmp_qlzg26_pkg_hit` (`pkg_id` BIGINT NOT NULL PRIMARY KEY);

-- 含「文件删除」的那些套餐
INSERT INTO `tmp_qlzg26_pkg_hit` (`pkg_id`)
SELECT DISTINCT p.`id`
FROM `system_tenant_package` p
JOIN JSON_TABLE(p.`menu_ids`, '$[*]' COLUMNS (`v` BIGINT PATH '$')) AS jt
WHERE p.`deleted` = 0 AND jt.`v` = @fdm;

-- 摘掉之后的那份清单
DROP TEMPORARY TABLE IF EXISTS `tmp_qlzg26_pkg_menu`;
CREATE TEMPORARY TABLE `tmp_qlzg26_pkg_menu` (
    `pkg_id`  BIGINT NOT NULL,
    `menu_id` BIGINT NOT NULL,
    KEY `idx_pkg` (`pkg_id`)
);

INSERT INTO `tmp_qlzg26_pkg_menu` (`pkg_id`, `menu_id`)
SELECT p.`id`, jt.`v`
FROM `system_tenant_package` p
JOIN JSON_TABLE(p.`menu_ids`, '$[*]' COLUMNS (`v` BIGINT PATH '$')) AS jt
WHERE p.`deleted` = 0
  AND p.`id` IN (SELECT `pkg_id` FROM `tmp_qlzg26_pkg_hit`)
  AND jt.`v` <> @fdm;

UPDATE `system_tenant_package` p
SET p.`menu_ids` = (SELECT JSON_ARRAYAGG(t.`menu_id`) FROM `tmp_qlzg26_pkg_menu` t
                    WHERE t.`pkg_id` = p.`id`),
    p.`updater`  = 'qlzg-26',
    p.`update_time` = NOW()
WHERE p.`id` IN (SELECT `pkg_id` FROM `tmp_qlzg26_pkg_hit`);

DROP TEMPORARY TABLE IF EXISTS `tmp_qlzg26_pkg_menu`;
DROP TEMPORARY TABLE IF EXISTS `tmp_qlzg26_pkg_hit`;

-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：撤掉存量授权 —— 两张表都要撤
-- -------------------------------------------------------------------------------------
-- 🔴 **两张表**这件事不是啰嗦：system_role_menu 是 grant-enabled = false 时的回退数据源，
--    sys_grant 才是当前真正参与鉴权与菜单渲染的那张（TenantServiceImpl 那段注释的原话）。
--    只撤一边，另一边会在某个开关翻转之后把这个权力原样放回去。
--
-- 🔴 撤的是【非超管】。超管（system_role.code = 'super_admin'）本来就不看授权，
--    留着它那一行是历史遗留，撤与不撤都不改变行为 —— 但**不要**顺手撤掉：
--    一旦哪天有人把「超管绕过鉴权」这条改掉，超管自己也会失去清理文件的能力，
--    而那时没人会想到是这里撤的。
--
-- ⚠️ 收权的表现要说清楚：租户管理员在「基础设施 → 文件管理」页面上
--    **看不到删除按钮了**（前端 src/views/infra/file/index.vue 的 v-hasPermi），
--    直接调接口会拿到 403。这是**预期**，不是坏了。
--    真要删文件的运维走超管账号 —— B9 要的就是「删文件不是租户管理员的日常权力」。
--
-- ⚠️ 用逻辑删（deleted = 1）而不是 DELETE：撤错了还能改回来，
--    而硬删之后「这个角色曾经有过这个权限」这条审计线索就没了。
--    🔴 写成 b'1' 而不是 1：这两张表的 deleted 都是 bit(1)。
--    数字 1 靠隐式转换也能存进去（MySQL 会截断），但一旦哪一列改成 bit(8)，
--    `SET deleted = 1` 的行为与 `SET deleted = b'1'` 就不再是同一件事 ——
--    而这里读的是 deleted，写错了的表现在鉴权层，不在 SQL 层。
--
-- 🔴 COLLATE：sys_resource / sys_grant 是 utf8mb4_0900_ai_ci，
--    system_menu / system_role 是 utf8mb4_unicode_ci。跨这三张表比**字符串**必须显式写 COLLATE，
--    否则报 ERROR 1267（脚本 08 的检查 6 就是这么写的，照抄）。
--    比 bigint（role_id / menu_id / resource_id）不需要。
--
-- ⚠️ 跑完不必重启，但**最多要等 5 分钟**：GrantDecisionService#resourceChainCache 带 5 分钟 TTL，
--    而绕过 Service 直接改库不会触发 ResourceChainEvictMessage 的广播驱逐。
--    在这 5 分钟里，已登录的租户管理员仍然删得掉文件 —— 别把这段时间当成「脚本没生效」。
-- -------------------------------------------------------------------------------------

UPDATE `system_role_menu` rm
JOIN `system_menu` m ON m.`id` = rm.`menu_id`
                    AND m.`permission` = 'infra:file:delete' AND m.`deleted` = 0
JOIN `system_role` r ON r.`id` = rm.`role_id`
                    AND r.`deleted` = 0 AND r.`code` <> 'super_admin'
SET rm.`deleted` = b'1', rm.`updater` = 'qlzg-26', rm.`update_time` = NOW()
WHERE rm.`deleted` = 0;

UPDATE `sys_grant` g
JOIN `sys_resource` sr ON sr.`id` = g.`resource_id` AND sr.`deleted` = 0
                      AND sr.`permission` COLLATE utf8mb4_unicode_ci
                          IN ('infra:file', 'infra:file:delete')
JOIN `system_role` r ON r.`id` = g.`subject_ref_id`
                    AND r.`deleted` = 0 AND r.`code` <> 'super_admin'
SET g.`deleted` = b'1', g.`updater` = 'qlzg-26', g.`update_time` = NOW()
WHERE g.`deleted` = 0
  AND g.`subject_type` = 'ROLE'
  AND g.`action` = 'DELETE'
  AND g.`effect` = 'ALLOW';

-- -------------------------------------------------------------------------------------
-- 第 4 节：核验（🔴 期望两条任务都在、且非超管的文件删除授权为 0）
-- -------------------------------------------------------------------------------------

SELECT '两条 infra_job 行' AS item,
       (SELECT COUNT(*) FROM `infra_job`
         WHERE `deleted` = 0 AND `handler_name` IN ('filePhysicalDeleteJob', 'storageSnapshotJob')) AS actual,
       2 AS expected,
       IF((SELECT COUNT(*) FROM `infra_job`
            WHERE `deleted` = 0 AND `handler_name` IN ('filePhysicalDeleteJob', 'storageSnapshotJob')) = 2,
          'PASS', 'FAIL') AS verdict
UNION ALL
SELECT '两条任务的 status 是 1（开启），不是 2（暂停）',
       (SELECT COUNT(*) FROM `infra_job`
         WHERE `deleted` = 0 AND `status` = 1
           AND `handler_name` IN ('filePhysicalDeleteJob', 'storageSnapshotJob')),
       2,
       IF((SELECT COUNT(*) FROM `infra_job`
            WHERE `deleted` = 0 AND `status` = 1
              AND `handler_name` IN ('filePhysicalDeleteJob', 'storageSnapshotJob')) = 2,
          'PASS', 'FAIL')
UNION ALL
SELECT '🔴 套餐里还含「文件删除」的行数（B9 的根因，必须为 0）',
       (SELECT COUNT(*) FROM `system_tenant_package` p
         WHERE p.`deleted` = 0 AND JSON_CONTAINS(p.`menu_ids`, CAST(@fdm AS JSON))),
       0,
       IF((SELECT COUNT(*) FROM `system_tenant_package` p
            WHERE p.`deleted` = 0 AND JSON_CONTAINS(p.`menu_ids`, CAST(@fdm AS JSON))) = 0,
          'PASS', 'FAIL')
UNION ALL
SELECT '🔴 非超管仍持有 system_role_menu 的文件删除（必须为 0）',
       (SELECT COUNT(*) FROM `system_role_menu` rm
         JOIN `system_menu` m ON m.`id` = rm.`menu_id` AND m.`permission` = 'infra:file:delete'
         JOIN `system_role` r ON r.`id` = rm.`role_id` AND r.`code` <> 'super_admin'
         WHERE rm.`deleted` = 0 AND m.`deleted` = 0 AND r.`deleted` = 0),
       0,
       IF((SELECT COUNT(*) FROM `system_role_menu` rm
            JOIN `system_menu` m ON m.`id` = rm.`menu_id` AND m.`permission` = 'infra:file:delete'
            JOIN `system_role` r ON r.`id` = rm.`role_id` AND r.`code` <> 'super_admin'
            WHERE rm.`deleted` = 0 AND m.`deleted` = 0 AND r.`deleted` = 0) = 0,
          'PASS', 'FAIL')
UNION ALL
SELECT '🔴 非超管仍持有 sys_grant 的 infra:file DELETE（脚本 08 检查 6，必须为 0）',
       (SELECT COUNT(*) FROM `sys_grant` g
         JOIN `sys_resource` sr ON sr.`id` = g.`resource_id` AND sr.`deleted` = 0
              AND sr.`permission` COLLATE utf8mb4_unicode_ci IN ('infra:file', 'infra:file:delete')
         JOIN `system_role` r ON r.`id` = g.`subject_ref_id` AND r.`code` <> 'super_admin'
         WHERE g.`deleted` = 0 AND g.`subject_type` = 'ROLE'
           AND g.`action` = 'DELETE' AND g.`effect` = 'ALLOW' AND r.`deleted` = 0),
       0,
       IF((SELECT COUNT(*) FROM `sys_grant` g
            JOIN `sys_resource` sr ON sr.`id` = g.`resource_id` AND sr.`deleted` = 0
                 AND sr.`permission` COLLATE utf8mb4_unicode_ci IN ('infra:file', 'infra:file:delete')
            JOIN `system_role` r ON r.`id` = g.`subject_ref_id` AND r.`code` <> 'super_admin'
            WHERE g.`deleted` = 0 AND g.`subject_type` = 'ROLE'
              AND g.`action` = 'DELETE' AND g.`effect` = 'ALLOW' AND r.`deleted` = 0) = 0,
          'PASS', 'FAIL')
UNION ALL
-- ⚠️ 这一条是【刻意不为 0】的对照项：超管那一行要留着。
--    它同时证明上面两条 UPDATE 的 code <> 'super_admin' 判据没有写反 ——
--    写反了的话这三条会一起变 0，而「全为 0」看起来跟「修好了」一模一样
SELECT '对照：超管仍持有 sys_grant 的 infra:file DELETE（刻意保留，>0 才对）',
       (SELECT COUNT(*) FROM `sys_grant` g
         JOIN `sys_resource` sr ON sr.`id` = g.`resource_id` AND sr.`deleted` = 0
              AND sr.`permission` COLLATE utf8mb4_unicode_ci = 'infra:file'
         JOIN `system_role` r ON r.`id` = g.`subject_ref_id` AND r.`code` = 'super_admin'
         WHERE g.`deleted` = 0 AND g.`subject_type` = 'ROLE'
           AND g.`action` = 'DELETE' AND g.`effect` = 'ALLOW' AND r.`deleted` = 0),
       1,
       IF((SELECT COUNT(*) FROM `sys_grant` g
            JOIN `sys_resource` sr ON sr.`id` = g.`resource_id` AND sr.`deleted` = 0
                 AND sr.`permission` COLLATE utf8mb4_unicode_ci = 'infra:file'
            JOIN `system_role` r ON r.`id` = g.`subject_ref_id` AND r.`code` = 'super_admin'
            WHERE g.`deleted` = 0 AND g.`subject_type` = 'ROLE'
              AND g.`action` = 'DELETE' AND g.`effect` = 'ALLOW' AND r.`deleted` = 0) > 0,
          'PASS', 'FAIL：判据写反了，把超管的也撤了');

-- 🔴 最后一条不是 SQL 能核验的，必须去看启动日志：
--    JobSchedulerSyncRunner 应该打出「补建了 2 个 Quartz 触发器：
--      [filePhysicalDeleteJob（status=1, cron=0 0/10 * * * ?）,
--       storageSnapshotJob（status=1, cron=0 30 2 * * ?）]」。
--    没有这一行 = 这两条任务仍然不会跑，而 infra_job 页面上看着一切正常。
