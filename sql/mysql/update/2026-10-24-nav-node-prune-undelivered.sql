-- ----------------------------
-- 增量迁移：硬删 App菜单（system_nav_node, terminal='app'）下 10 个未交付模块的整棵子树
-- 需求（2026-10-24）：4. 把【支付管理】【会员中心】【商城系统】【MP公众号】【CRM系统】
--                      【ERP系统】【MES系统】【WMS系统】【IoT物联网】【IM即时通讯】
--                      及其子级菜单删掉，并把相关权限资源删掉
-- 需求补充（2026-10-24 晚）：删除口径为【硬删】，不留软删行。
--
-- 为什么删：这 10 组是 2026-10-24-system-nav-node-seed.sql 从旧 menu.json 机械迁移过来的，
-- 对应的后端模块（enlev-module-pay / member / trade / mp / crm / erp / mes / wms / iot / im）
-- 在本仓库要么没进 reactor（im 在根 pom.xml:19 被注释掉），要么整模块不存在，
-- 页面在移动端也根本没有对应路由 —— 留着只是让 App菜单 编辑器里 347 行有 265 行是死数据。
--
-- 为什么硬删而不是软删：
--   · 这 265 行的 permissions 串在 sys_resource / system_menu 里 0 行命中（核实见下），
--     是悬空引用，软删行没有任何业务价值，只会让每次全表扫描多背 265 行尸体，
--     并占着 48~347 的显式 id。
--   · 种子脚本里这 265 行已整段移除，全新环境不会再种回来；想恢复只能从 git 历史取
--     裁剪前的 seed 重跑 —— 软删留的「后悔药」并不比 git 历史更可靠。
--
-- 影响面（执行前已核实，2026-10-24）：
--   · 共 265 行：10 个分组 + 45 个子分组 + 210 个导航项。
--   · 移动端工作台【看不到变化】：/system/nav-node/tree 会把「没有可见子节点的分组」整组剪掉，
--     这 10 组的叶子要么 visible=0（迁移时按旧白名单口径压掉的 36 项），要么权限串无人持有，
--     所以改造前它们就已经不出现在工作台上了。
--   · 保留的 4 组：系统管理(1) / 基础设施(23) / 工作流程(62) / AI 大模型(291)，共 82 行；
--     没有任何存活行的 parent_id 指向被删行（已核实 0 行），硬删不会制造孤儿。
--   · 库里另有 8 行历史软删的「ZZ测试…」行（id 348~355），不在 10 棵子树内，本脚本不碰。
--
-- 🔴 关于「相关权限资源」：本库【没有】可删的权限资源，已逐条核实过 ——
--     SELECT SUBSTRING_INDEX(permission,':',1), COUNT(*) FROM sys_resource GROUP BY 1
--     只有 infra / system / bpm / agent / ai / cb / demo / e2e / ux 九个前缀，
--     pay / member / point / promotion / product / trade / mp / crm / erp / mes / wms / iot
--     这 12 个前缀（即被删子树 permissions 字段里出现的全部前缀）在 sys_resource 里 0 行，
--     system_menu 里也 0 行（REGEXP 匹配 permission / component / path 三种写法）。
--     换句话说这 265 行的 permissions 串本来就是【悬空引用】，sys_grant 自然也没有对应授权；
--     删掉节点即删掉了这些悬空引用，无需再动 sys_resource / sys_grant。
--     ⚠️ 换到别的环境执行前，请用上面那条 GROUP BY 复查一次：若那边确实存在这些模块的资源，
--        需要连同 sys_resource（及其 sys_grant 授权）一起清理，否则资源目录里会留下没有页面的身份。
--
-- 🔴 幂等：递归 CTE 从 10 个根 id 出发收整棵子树，【不带 deleted 条件】——既删存活行，
--    也删「先跑过软删版本脚本」留下的 deleted=b'1' 行；第二次执行是 0 行。
-- 🔴 回滚：从 git 历史取裁剪前的 2026-10-24-system-nav-node-seed.sql 重跑（该脚本开头会先
--    硬删 terminal='app' 再按显式 id 重插），或从备份恢复。
-- 🔴 后端 NavNodeServiceImpl#deleteNavNode 遇到有子节点会直接报错（NAV_NODE_EXISTS_CHILDREN），
--    deleteNavNodeList 也只允许「同一批里包含子节点」，两者都不做级联 —— 265 行想走接口得自底向上
--    调 265 次，所以这里直接落库。
-- ----------------------------

DELETE FROM `system_nav_node`
WHERE `id` IN (
  SELECT `id` FROM (
    WITH RECURSIVE `t` AS (
      SELECT `id` FROM `system_nav_node`
      WHERE `parent_id` = 0
        AND `id` IN (48, 78, 89, 132, 148, 175, 204, 274, 310, 327)
      UNION ALL
      SELECT `n`.`id` FROM `system_nav_node` `n` JOIN `t` ON `n`.`parent_id` = `t`.`id`
    )
    SELECT `id` FROM `t`
  ) `x`
);

-- 抬升自增起点没有必要：后台新增走自增（当前 356 起），不会与被删的显式 id 撞号。
