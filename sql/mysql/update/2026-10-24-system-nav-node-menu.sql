-- ----------------------------
-- 增量迁移：注册「移动端导航」Web 编辑器页（system_nav_node 的后台维护入口）
-- 「移动端优化方案」§4.6 Phase B1。供【已部署环境】执行。
--
-- 🔴 头部原写「全新环境跑 ainb-init.sql 即可」，那句话只在导 ainb-init.sql 时成立
--    （本脚本的 9 行 —— system_menu 9000050016~19 与 sys_resource 9000100900~904 ——
--     确已并入它的 system_menu / sys_resource 段，且那份 dump 还含 system_nav_node 建表）。
--    但 ainb-init.sql 只有 95 张表、缺 64 张代码里 @TableName 声明的表，单导它起不来完整服务；
--    真正能起服务的 ainb-professional-init.sql（211 张表）里这 9 行【一行都没有】，
--    连 system_nav_node 表都没有。导它之后【仍须跑本脚本】。
--    两份 dump 在 nav-node 这件事上正好是反的：一份「有新特性、缺平台表」，
--    一份「平台表齐、停在 nav-node 之前」。
--
-- 🔴 前置：先执行同目录 2026-10-24-system-nav-node.sql（建表）与 -seed.sql（灌 app 树）。
--    本脚本只负责让「编辑器页」出现在 Web 后台并可被授权，不写 system_nav_node 数据。
-- 🔴 无 Flyway/Liquibase，本脚本需人工在目标库执行一次。
-- 🔴 幂等：开头按【语义键】(permission LIKE 'system:nav-node%') 清除本特性既有行，不碰无关数据，
--    再按显式 id 重新插入。可重复执行。
--    ⚠️ 重跑会清掉指向旧 sys_resource 行的授权（sys_grant）—— 仅在首次注册 / 重置时执行。
--    ⚠️ 若目标库 sys_resource 自增已越过 9000100900（在本快照之后由 UI 建过资源），
--       显式 id 会与既有行撞主键并【报错中止】（不会静默覆盖）；此时把下面 5 行的 id
--       换成一段空闲区间，或删掉 id 列让其自增（menu_id 关联仍指向 system_menu 即可）。
--
-- ⚠️⚠️ 生效口径（务必知悉）⚠️⚠️
-- 【超管】：只需 system_menu 那 4 行 —— 执行后页面立即出现在「系统管理 / 组织权限 / 权限管理」下，
--          增删改查按钮全放行（超管绕过授权引擎）。sys_resource 那 5 行对超管无作用。
-- 【非超管】：还须在「资源授权」UI 里对 system:nav-node 这个身份授予相应动作（VIEW/CREATE/UPDATE/DELETE），
--          否则 default_effect=DENY → 页面不进导航、接口 403。
-- 【在线实例】：sys_resource 祖先链有【进程级缓存、无 TTL】。已跑起来的后端执行本脚本后，
--          非超管的授权判定不会立即生效，须【重启后端】或触发一次资源写操作来驱逐缓存
--          （见 GrantDecisionService#evictResourceChainCache）。system_menu 侧无此问题。
--
-- 🔴 塌缩态说明：本仓库 collapse-enabled=true。塌缩后每个身份只保留【一行 MENU 载体】，
--    逐动词的 ACTION 行一律软删（deleted=b'1'、updater='collapse-2d'）—— 判定与前端按钮显隐
--    都把 system:nav-node:<verb> 收敛到载体 system:nav-node + 动作维度。
--    下面 4 行 ACTION 就是【出生即塌缩】的形态，与 system:rule / system:resource 等同级自定义页
--    逐字段对齐；保留它们是为了 (a) 与兄弟页形状一致、(b) 若日后关闭 collapse 需整体反删时有行可反删。
-- ----------------------------

-- ---------- 1) 菜单：页面（type=2）+ 三个动作按钮（type=3），挂在 9000050901「权限管理」下 ----------
DELETE FROM `system_menu` WHERE `permission` LIKE 'system:nav-node%';

INSERT INTO `system_menu` VALUES (9000050016, '移动端导航', 'system:nav-node:query', 2, 4, 9000050901, 'nav-node', 'ep:iphone', 'system/navNode/index', 'SystemNavNode', 0, b'1', b'1', b'1', 'xpy-nav-node', '2026-10-24 00:00:00', 'xpy-nav-node', '2026-10-24 00:00:00', b'0');
INSERT INTO `system_menu` VALUES (9000050017, '移动端导航新增', 'system:nav-node:create', 3, 1, 9000050016, '', '', '', NULL, 0, b'1', b'1', b'1', 'xpy-nav-node', '2026-10-24 00:00:00', 'xpy-nav-node', '2026-10-24 00:00:00', b'0');
INSERT INTO `system_menu` VALUES (9000050018, '移动端导航修改', 'system:nav-node:update', 3, 2, 9000050016, '', '', '', NULL, 0, b'1', b'1', b'1', 'xpy-nav-node', '2026-10-24 00:00:00', 'xpy-nav-node', '2026-10-24 00:00:00', b'0');
INSERT INTO `system_menu` VALUES (9000050019, '移动端导航删除', 'system:nav-node:delete', 3, 3, 9000050016, '', '', '', NULL, 0, b'1', b'1', b'1', 'xpy-nav-node', '2026-10-24 00:00:00', 'xpy-nav-node', '2026-10-24 00:00:00', b'0');

-- ---------- 2) 权限资源：1 行 MENU 载体（活）+ 4 行 ACTION（出生即塌缩、软删） ----------
-- 载体 menu_id 指向【页面】9000050016 —— 与 system:resource(→9000050002)、permission-diag(→9000050014) 同口径；
-- completeMenuAncestors 会沿 system_menu 父链把「权限管理 / 组织权限 / 系统管理」补进导航集合。
DELETE FROM `sys_resource` WHERE `permission` LIKE 'system:nav-node%' AND `tenant_id` = 0;

INSERT INTO `sys_resource` VALUES (9000100900, 'system:nav-node', '移动端导航', 'MENU', 2050, '/root/system/system:nav-node/', 2, 0, 'DENY', 0, 9000050016, NULL, NULL, 'xpy-nav-node', '2026-10-24 00:00:00', 'xpy-nav-node', '2026-10-24 00:00:00', b'0', 0);
INSERT INTO `sys_resource` VALUES (9000100901, 'system:nav-node:query', '移动端导航查询', 'ACTION', 9000100900, '/root/system/system:nav-node/system:nav-node:query/', 3, 1, 'DENY', 0, 9000050016, NULL, NULL, 'xpy-nav-node', '2026-10-24 00:00:00', 'collapse-2d', '2026-10-24 00:00:00', b'1', 0);
INSERT INTO `sys_resource` VALUES (9000100902, 'system:nav-node:create', '移动端导航新增', 'ACTION', 9000100900, '/root/system/system:nav-node/system:nav-node:create/', 3, 2, 'DENY', 0, 9000050017, NULL, NULL, 'xpy-nav-node', '2026-10-24 00:00:00', 'collapse-2d', '2026-10-24 00:00:00', b'1', 0);
INSERT INTO `sys_resource` VALUES (9000100903, 'system:nav-node:update', '移动端导航修改', 'ACTION', 9000100900, '/root/system/system:nav-node/system:nav-node:update/', 3, 3, 'DENY', 0, 9000050018, NULL, NULL, 'xpy-nav-node', '2026-10-24 00:00:00', 'collapse-2d', '2026-10-24 00:00:00', b'1', 0);
INSERT INTO `sys_resource` VALUES (9000100904, 'system:nav-node:delete', '移动端导航删除', 'ACTION', 9000100900, '/root/system/system:nav-node/system:nav-node:delete/', 3, 4, 'DENY', 0, 9000050019, NULL, NULL, 'xpy-nav-node', '2026-10-24 00:00:00', 'collapse-2d', '2026-10-24 00:00:00', b'1', 0);
