-- =====================================================================
-- 表单设计：发布到 App 端
--
-- 背景：发布原本只落 web 菜单（infra_form_design.menu_id ⟶ system_menu），
--       移动端工作台读的是 system_nav_node(terminal='app')，两边不通。
--       本次给表单设计加一个「App 端导航节点」的登记位：发布时前端按
--       publish 返回的 navNodeConfig 调 /system/nav-node/create，再回调
--       /infra/form-design/bind-app-nav 把节点编号写回这一列。
--       （infra 不能反向依赖 system，所以必须走前端编排的两步式，
--         与既有 menu_id / bind-menu 完全同一个范式。）
--
-- 下线（unpublish）会把这一列显式置 NULL —— 注意实现里用的是
-- LambdaUpdateWrapper#set，因为 MyBatis-Plus 的 NOT_NULL 策略下
-- setAppNavNodeId(null) + updateById 是「这一列别动」而不是「清空」。
--
-- 幂等：用 information_schema 判重，重复执行只输出 'exists'。
-- 回滚：ALTER TABLE `infra_form_design` DROP COLUMN `app_nav_node_id`;
--       并按需清理已登记的节点：
--       DELETE FROM `system_nav_node` WHERE `route` = '/pages-infra/form-design/run/index';
-- =====================================================================

SET @s = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE `infra_form_design` ADD COLUMN `app_nav_node_id` bigint NULL DEFAULT NULL COMMENT ''App端导航节点编号(system_nav_node.id)，NULL=未发布到App端'' AFTER `menu_id`',
    'SELECT ''exists''')
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'infra_form_design'
      AND COLUMN_NAME = 'app_nav_node_id');
PREPARE st FROM @s;
EXECUTE st;
DEALLOCATE PREPARE st;
