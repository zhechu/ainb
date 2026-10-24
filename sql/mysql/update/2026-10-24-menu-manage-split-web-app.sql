-- ----------------------------
-- 增量迁移：「菜单管理」拆成目录，下挂「Web菜单」与「App菜单」
-- 需求（2026-10-24）：1. 菜单管理下面挂 Web菜单 和 App菜单，「移动端导航」改名「App菜单」
--
-- 目标形态（system_menu）：
--   系统管理(1) ▸ 菜单管理(6, 目录)
--                   ├─ Web菜单(9000051200) → system/menu/index      ← 原「菜单管理」页本体
--                   │    └─ Web菜单查询/新增/修改/删除(35~38, system:menu:*)
--                   └─ App菜单(9000050016) → system/navNode/index   ← 原「移动端导航」，从「权限管理(9000050901)」下移过来
--                        └─ App菜单新增/修改/删除(9000050017~19, system:nav-node:*)
--
-- 🔴 前置：同目录 2026-10-24-system-nav-node*.sql 三个脚本已执行（9000050016~19 与 sys_resource
--    9000100900~904 必须已存在，本脚本只改名/挪位，不重建它们）。
-- 🔴 无 Flyway/Liquibase，需人工在目标库执行一次；幂等，可重复执行。
-- 🔴 执行后必须【重启后端】：sys_resource 的祖先链有进程级缓存且无 TTL
--    （GrantDecisionService#resourceChainCache），本脚本改了 9000100036 的 path / menu_id，
--    不重启则非超管的授权判定可能仍按旧链走。system_menu 侧只有 Redis 短 TTL 缓存，无需重启。
--
-- ⚠️ 路由地址会变（前端按 system_menu.path 逐级拼接，后端不拼）：
--    /system/menu           → 现在是目录，不再是页面
--    /system/menu/web       → Web菜单（新）
--    /system/nav-node       → 废弃；App菜单改走 /system/menu/app
--    前端仓库全局搜过 '/system/menu' 与 '/system/nav-node' 两个字面量：只出现在 API url
--    （/system/menu/create 等接口路径，与路由无关）与一处 routerHelper.spec.ts 的 fixture，
--    没有硬编码跳转，所以改 path 不会打断任何代码。旧书签会 404，属预期。
--
-- ⚠️ component_name 全局唯一是【服务层】校验（MenuServiceImpl#validateMenuComponentName），
--    DB 上没有唯一索引。SystemMenu 这个名字必须从菜单 6 挪到 Web菜单：
--    目录行留着 component_name 会让前端 keep-alive 缓存与路由 name 撞车，所以第 1 步同时清空
--    component / component_name（与「系统管理(1)」等其它目录行的形态一致：两列都是 NULL）。
-- ----------------------------

-- ---------- 1) 菜单管理(6)：页面 → 目录 ----------
UPDATE `system_menu`
SET `name` = '菜单管理', `permission` = '', `type` = 1, `sort` = 3, `parent_id` = 1,
    `path` = 'menu', `icon` = 'ep:menu', `component` = NULL, `component_name` = NULL,
    `status` = 0, `visible` = b'1', `keep_alive` = b'1', `always_show` = b'1',
    `updater` = 'xpy-menu-split', `update_time` = NOW()
WHERE `id` = 6;

-- ---------- 2) 新增 Web菜单(9000051200)：承接原「菜单管理」页 ----------
-- permission 留空，与改造前的菜单 6 逐字段一致（页面本身不设权限门槛，门槛在 35~38 四个按钮上）
DELETE FROM `system_role_menu` WHERE `menu_id` = 9000051200;
DELETE FROM `system_menu` WHERE `id` = 9000051200;

INSERT INTO `system_menu` VALUES (9000051200, 'Web菜单', '', 2, 1, 6, 'web', 'ep:menu', 'system/menu/index', 'SystemMenu', 0, b'1', b'1', b'1', 'xpy-menu-split', NOW(), 'xpy-menu-split', NOW(), b'0');

-- ---------- 3) 移动端导航(9000050016) → App菜单，挪到「菜单管理」下 ----------
UPDATE `system_menu`
SET `name` = 'App菜单', `parent_id` = 6, `path` = 'app', `sort` = 2, `icon` = 'ep:iphone',
    `updater` = 'xpy-menu-split', `update_time` = NOW()
WHERE `id` = 9000050016;

UPDATE `system_menu` SET `name` = 'App菜单新增', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000050017;
UPDATE `system_menu` SET `name` = 'App菜单修改', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000050018;
UPDATE `system_menu` SET `name` = 'App菜单删除', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000050019;

-- ---------- 4) 原「菜单管理」的四个按钮权限归到 Web菜单 下 ----------
-- 不改 permission（system:menu:* 是接口 @PreAuthorize 的判据，动了等于全站失权），只改父级与展示名。
-- 🔴 这一步还决定了非超管的导航可见性：塌缩态下页面能不能进导航，是靠
--    GrantDecisionService#completeMenuAncestors 沿 system_menu 父链把祖先补回来 ——
--    载体 system:menu(sys_resource 2059) 的 menu_id 指向按钮 35，35 的父级必须是【页面】
--    Web菜单，祖先链才补得出 Web菜单 → 菜单管理 → 系统管理。按钮若仍挂在目录 6 下，
--    补回来的就只有目录、页面本身不进导航（有权限却看不见菜单）。
UPDATE `system_menu` SET `name` = 'Web菜单查询', `parent_id` = 9000051200, `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 35;
UPDATE `system_menu` SET `name` = 'Web菜单新增', `parent_id` = 9000051200, `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 36;
UPDATE `system_menu` SET `name` = 'Web菜单修改', `parent_id` = 9000051200, `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 37;
UPDATE `system_menu` SET `name` = 'Web菜单删除', `parent_id` = 9000051200, `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 38;

-- ---------- 5) 权限资源：跟着改名，并把「菜单派生行」重指向 Web菜单 ----------
-- 5.1 菜单 6 原本是 type=2 且 permission 为空，因此有一条菜单派生资源 9000100036
--     （type=MENU、permission=''、path=/root/menu:6/、parent_id=0）。改成目录后，按服务层口径
--     （ResourceServiceImpl#shouldHaveResource 排除 DIR）这条行本该消失；但 sys_grant 里有
--     8 条授权挂在它身上（角色 1 / 111 / 9000000589，VIEW~IMPORT），直接软删等于悄悄收回
--     这些角色看页面的权限。所以选择【重指向】：让它继续代表那个页面，只是页面现在叫 Web菜单。
--     重指向后 path 与 menu_id 仍自洽，日后在 UI 里保存 Web菜单，同步逻辑按 menu_id 找得到它。
UPDATE `sys_resource`
SET `name` = 'Web菜单', `menu_id` = 9000051200, `path` = '/root/menu:9000051200/',
    `updater` = 'xpy-menu-split', `update_time` = NOW()
WHERE `id` = 9000100036 AND `tenant_id` = 0;

-- 5.2 system:menu 载体与它的四个动作行改名（permission 一律不动，授权判据只认 permission）
UPDATE `sys_resource` SET `name` = 'Web菜单',     `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 2059 AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'Web菜单查询', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 13   AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'Web菜单新增', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 14   AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'Web菜单修改', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 15   AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'Web菜单删除', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 16   AND `tenant_id` = 0;

-- 5.3 system:nav-node 载体与动作行改名（9000100901~904 在塌缩态是软删行，改名只为反塌缩时不留旧名）
UPDATE `sys_resource` SET `name` = 'App菜单',     `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000100900 AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'App菜单查询', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000100901 AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'App菜单新增', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000100902 AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'App菜单修改', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000100903 AND `tenant_id` = 0;
UPDATE `sys_resource` SET `name` = 'App菜单删除', `updater` = 'xpy-menu-split', `update_time` = NOW() WHERE `id` = 9000100904 AND `tenant_id` = 0;

-- ---------- 6) 角色-菜单关联：原来能看「菜单管理」页的角色，同样能看「Web菜单」页 ----------
-- grant-enabled=true 时授权判定走 sys_resource / sys_grant，这张表不参与判定；但它是
-- 「资源授权」UI 之外的另一条历史通道，一旦哪天关掉 grant-enabled，缺行就会让 6 个角色
-- 丢掉这个页面。目录 6 的关联行原样保留（目录本身要可见）。
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT `role_id`, 9000051200, 'xpy-menu-split', NOW(), 'xpy-menu-split', NOW(), b'0', `tenant_id`
FROM `system_role_menu` WHERE `menu_id` = 6 AND `deleted` = 0;
