-- ----------------------------
-- 增量迁移：分端导航树 system_nav_node（「移动端优化方案」§4.4.2）
-- 供【已部署环境】执行；全新环境跑 ainb-init.sql 即可，不需要本脚本。
--
-- 🔴 与全量脚本不同：这里【不 DROP】—— 已部署环境重跑本脚本不能清空既有导航数据。
--    故用 CREATE TABLE IF NOT EXISTS，可安全重复执行。
-- 🔴 无 Flyway/Liquibase，本脚本需人工在目标库执行一次。
-- 🔴 Web 侧零回填：system_menu 一字不动，本脚本只新增移动端那一棵树。
--
-- 数据种子（把 menu.json 267 项灌进 terminal='app'）属于【迁移】而非 DDL，
-- 见同目录 *-nav-node-seed.sql，人工核对后单独执行。
-- ----------------------------
CREATE TABLE IF NOT EXISTS `system_nav_node`  (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '节点ID',
  `terminal` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '端标识：现阶段仅 app',
  `parent_id` bigint NOT NULL DEFAULT 0 COMMENT '父节点ID，0=根；每端一棵自引用树',
  `node_type` tinyint NOT NULL COMMENT '节点类型：1=分组 2=子分组 3=导航项',
  `name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '展示名称',
  `route` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '叶子节点页面路径（须命中 pages.json）',
  `permissions` varchar(512) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '权限串列表，逗号分隔，任一命中即可见；空=不设权限门槛',
  `menu_ref_id` bigint NULL DEFAULT NULL COMMENT '可选：指回 system_menu.id，标记与某 Web 菜单同一能力',
  `icon` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '图标（wot-ui 图标名或图片路径）',
  `icon_color` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '图标颜色（移动端专属展示）',
  `is_tabbar` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否 tabbar 页：决定 switchTab vs navigateTo',
  `only_pc` bit(1) NOT NULL DEFAULT b'0' COMMENT '仅 PC：移动端点击跳「仅 PC」提示页',
  `query` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '页面参数（如在线表单 code=xxx）',
  `sort` int NOT NULL DEFAULT 0 COMMENT '同级排序',
  `visible` bit(1) NOT NULL DEFAULT b'1' COMMENT '该端是否显示（= 移动端开启标记）',
  `status` tinyint NOT NULL DEFAULT 0 COMMENT '状态：0 正常 / 1 停用（停用则整枝不展示）',
  `creator` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`) USING BTREE,
  INDEX `idx_terminal_parent`(`terminal` ASC, `parent_id` ASC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '分端导航树（每端一棵，独立于 system_menu）' ROW_FORMAT = Dynamic;
