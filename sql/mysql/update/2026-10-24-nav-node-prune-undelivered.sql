-- ----------------------------
-- 增量迁移：裁掉 App菜单（system_nav_node, terminal='app'）下 10 个未交付模块的整棵子树
-- 需求（2026-10-24）：4. 把【支付管理】【会员中心】【商城系统】【MP公众号】【CRM系统】【ERP系统】
--                      【MES系统】【WMS系统】【IoT物联网】【IM即时通讯】及其子级菜单删掉，
--                      并把相关权限资源删掉
--
-- 为什么删：这 10 组是 2026-10-24-system-nav-node-seed.sql 从旧 menu.json 机械迁移过来的，
-- 对应的后端模块（enlev-module-pay / member / trade / mp / crm / erp / mes / wms / iot / im）
-- 在本仓库要么没进 reactor（im 在根 pom.xml:19 被注释掉），要么整模块不存在，
-- 页面在移动端也根本没有对应路由 —— 留着只是让 App菜单 编辑器里 347 行有 265 行是死数据。
--
-- 影响面（执行前已核实，2026-10-24）：
--   · 共 265 行：10 个分组 + 45 个子分组 + 210 个导航项，全部 deleted=0（无历史软删行）。
--   · 移动端工作台【看不到变化】：/system/nav-node/tree 会把「没有可见子节点的分组」整组剪掉，
--     这 10 组的叶子要么 visible=0（迁移时按旧白名单口径压掉的 36 项），要么权限串无人持有，
--     所以改造前它们就已经不出现在工作台上了。这次是把编辑器里的死数据一并清掉。
--   · 保留的 4 组：系统管理(1) / 基础设施(23) / 工作流程(62) / AI 大模型(291)。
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
-- 🔴 用【软删】而不是硬删：与 NavNodeServiceImpl 的删除口径一致（MyBatis-Plus 逻辑删除），
--    也留了后悔药 —— 回滚就是
--      UPDATE system_nav_node SET deleted=b'0' WHERE updater='xpy-nav-prune';
-- 🔴 幂等：条件里带 deleted=0，重复执行只会在第一次生效。
-- 🔴 后端 NavNodeServiceImpl#deleteNavNode 遇到有子节点会直接报错（NAV_NODE_EXISTS_CHILDREN），
--    deleteNavNodeList 也只允许「同一批里包含子节点」，两者都不做级联 —— 265 行想走接口得自底向上
--    调 265 次，所以这里直接落库。
-- ----------------------------

UPDATE `system_nav_node`
SET `deleted` = b'1', `updater` = 'xpy-nav-prune', `update_time` = NOW()
WHERE `deleted` = 0
  AND `id` IN (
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

-- 抬升自增起点没有必要：显式 id 仍被软删行占着，后台新增走自增（当前 356 起），不会撞号。
