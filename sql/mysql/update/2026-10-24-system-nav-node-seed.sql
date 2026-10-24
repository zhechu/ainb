-- ----------------------------
-- 数据种子：menu.json -> system_nav_node（terminal='app'）
-- 「移动端优化方案」§4.6 Phase B2。由 menu.json 机械转换而来。
--
-- 🔴 2026-10-24 按需求四裁剪过：【支付管理 / 会员中心 / 商城系统 / MP 公众号 / CRM 系统 /
--    ERP 系统 / MES 系统 / WMS 系统 / IoT 物联网 / IM 即时通讯】10 组及其全部子级共 265 行已移除，
--    规模从 menu.json 原始的 14 分组 / 59 子分组 / 274 项 变成 4 分组 / 14 子分组 / 64 项。
--    保留的 4 组：系统管理(1) / 基础设施(23) / 工作流程(62) / AI 大模型(291)。
--    线上库的同一动作是【硬删】，见 2026-10-24-nav-node-prune-undelivered.sql（裁剪理由、
--    影响面核实、以及「为什么没有相关权限资源可删」都记在那个脚本头部）；这边必须把行整段拿掉，
--    否则全新环境跑完种子又会把 10 个未交付模块复活。
--    id 因此有空洞（被裁掉的行占过号），显式 id 原样保留，方便与 menu.json / 旧库对照。
--
-- 🔴 执行前提：system_nav_node 表已建（见 2026-10-24-system-nav-node.sql）。
-- 🔴 幂等：本脚本开头会先【硬删】terminal='app' 的既有行，再按显式 id 重新插入 ——
--    可重复执行（软删会与显式 id 撞主键，故这里用硬删）。
--    ⚠️ 会覆盖后台对 app 导航树的人工编辑，故【仅在首次迁移 / 重置】时执行。
-- 🔴 menu_ref_id 全留空（§4.6：B 不需要 menu.json.key ↔ system_menu.id 对照表）。
--
-- ⚠️⚠️ 人工复核两处（迁移的已知语义差，见 §4.4.1 / §4.6 B2）⚠️⚠️
--
-- 【一】无 permission 的项一律置 visible=0（继续隐藏）——裁剪后剩 12 项。
--   原因：迁移时 menu.json 走白名单（无 permission 即隐藏，index.ts:90-96），
--   而 system_nav_node 里 permissions='' 语义【相反】（= 恒可见）。
--   置 visible=0 才能让「迁移前后用户看到的入口完全一致」。
--   若产品确认某些项本该放出（如 AI 对话 / AI 绘图），把对应行 visible 改回 b'1' 即可。
--   清单：
--     · 地区管理 (url=/pages-system/area/index, onlyPc=False)
--     · WebSocket (url=/pages-infra/web-socket/index, onlyPc=False)
--     · 表单构建 (url=(无), onlyPc=True)
--     · API 接口 (url=(无), onlyPc=True)
--     · MySQL 监控 (url=(无), onlyPc=True)
--     · Java 监控 (url=(无), onlyPc=True)
--     · 链路追踪 (url=(无), onlyPc=True)
--     · AI 对话 (url=/pages-ai/chat/index, onlyPc=False)
--     · AI 绘图 (url=/pages-ai/image/index, onlyPc=False)
--     · AI 写作 (url=/pages-ai/write/index, onlyPc=False)
--     · AI 音乐 (url=/pages-ai/music/index, onlyPc=False)
--     · 思维导图 (url=/pages-ai/mindmap/index, onlyPc=False)
--
-- 【二】onlyPc 项（only_pc=b'1'，route 置空）——共 7 项，移动端点击跳「仅 PC」提示页。
--   清单：
--     · 表单构建 (url=(无), perms=(无))
--     · API 接口 (url=(无), perms=(无))
--     · MySQL 监控 (url=(无), perms=(无))
--     · Java 监控 (url=(无), perms=(无))
--     · 链路追踪 (url=(无), perms=(无))
--     · 流程模型 (url=(无), perms=bpm:process-definition:query)
--     · 流程表单 (url=(无), perms=bpm:form:query)
-- ----------------------------

-- 幂等：先硬删 app 端既有导航行（软删会与下面的显式 id 撞主键），再重新插入
DELETE FROM `system_nav_node` WHERE `terminal` = 'app';

INSERT INTO `system_nav_node`
  (`id`, `terminal`, `parent_id`, `node_type`, `name`, `route`, `permissions`, `menu_ref_id`,
   `icon`, `icon_color`, `is_tabbar`, `only_pc`, `query`, `sort`, `visible`, `status`,
   `creator`, `create_time`, `updater`, `update_time`, `deleted`)
VALUES
(1, 'app', 0, 1, '系统管理', '', '', NULL, '', '', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(2, 'app', 1, 2, '权限管理', '', '', NULL, '', '', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(3, 'app', 2, 3, '用户管理', '/pages-system/user/index', 'system:user:list', NULL, 'user', '#1890ff', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(4, 'app', 2, 3, '角色管理', '/pages-system/role/index', 'system:role:query', NULL, 'safe', '#2f54eb', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(5, 'app', 2, 3, '菜单管理', '/pages-system/menu/index', 'system:menu:query', NULL, 'menu-fold', '#597ef7', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(6, 'app', 2, 3, '部门管理', '/pages-system/dept/index', 'system:dept:query', NULL, 'organization', '#13c2c2', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(7, 'app', 2, 3, '岗位管理', '/pages-system/post/index', 'system:post:query', NULL, 'idcard', '#36cfc9', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(8, 'app', 1, 2, '租户与认证', '', '', NULL, '', '', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(9, 'app', 8, 3, '租户列表', '/pages-system/tenant/index', 'system:tenant:query', NULL, 'store', '#eb2f96', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(10, 'app', 8, 3, '三方用户', '/pages-system/social/index', 'system:social-client:query', NULL, 'share-alt', '#f759ab', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(11, 'app', 8, 3, 'OAuth2.0', '/pages-system/oauth2/index', 'system:oauth2-client:query', NULL, 'lock', '#ff85c0', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(12, 'app', 1, 2, '消息中心', '', '', NULL, '', '', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(13, 'app', 12, 3, '通知公告', '/pages-system/notice/index', 'system:notice:query', NULL, 'notification', '#fa8c16', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(14, 'app', 12, 3, '短信渠道', '/pages-system/sms/index', 'system:sms-channel:query', NULL, 'message', '#faad14', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(15, 'app', 12, 3, '邮箱账号', '/pages-system/mail/index', 'system:mail-account:query', NULL, 'email', '#ffc53d', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(16, 'app', 12, 3, '站内信管理', '/pages-system/notify/index', 'system:notify-template:query', NULL, 'message', '#ff7a45', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(17, 'app', 1, 2, '字典与地区', '', '', NULL, '', '', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(18, 'app', 17, 3, '字典管理', '/pages-system/dict/index', 'system:dict:query', NULL, 'book', '#c41d7f', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(19, 'app', 17, 3, '地区管理', '/pages-system/area/index', '', NULL, 'location', '#f5222d', b'0', b'0', '', 1, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(20, 'app', 1, 2, '审计日志', '', '', NULL, '', '', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(21, 'app', 20, 3, '操作日志', '/pages-system/operate-log/index', 'system:operate-log:query', NULL, 'history', '#722ed1', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(22, 'app', 20, 3, '登录日志', '/pages-system/login-log/index', 'system:login-log:query', NULL, 'import', '#9254de', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(23, 'app', 0, 1, '基础设施', '', '', NULL, '', '', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(24, 'app', 23, 2, 'API 日志', '', '', NULL, '', '', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(25, 'app', 24, 3, '访问日志', '/pages-infra/api-access-log/index', 'infra:api-access-log:query', NULL, 'list', '#1890ff', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(26, 'app', 24, 3, '错误日志', '/pages-infra/api-error-log/index', 'infra:api-error-log:query', NULL, 'exclamation-circle', '#f5222d', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(27, 'app', 23, 2, '配置与工具', '', '', NULL, '', '', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(28, 'app', 27, 3, '配置管理', '/pages-infra/config/index', 'infra:config:query', NULL, 'settings', '#722ed1', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(29, 'app', 27, 3, '数据源配置', '/pages-infra/data-source-config/index', 'infra:data-source-config:query', NULL, 'storage', '#9254de', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(30, 'app', 27, 3, '文件管理', '/pages-infra/file/index', 'infra:file:query', NULL, 'folder', '#2f54eb', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(31, 'app', 27, 3, 'WebSocket', '/pages-infra/web-socket/index', '', NULL, 'wifi', '#13c2c2', b'0', b'0', '', 3, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(32, 'app', 27, 3, '定时任务', '/pages-infra/job/index', 'infra:job:query', NULL, 'clock-circle', '#fa8c16', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(33, 'app', 23, 2, '开发工具', '', '', NULL, '', '', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(34, 'app', 33, 3, '代码生成', '/pages-infra/codegen/index', 'infra:codegen:query', NULL, 'code', '#52c41a', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(35, 'app', 33, 3, '表单构建', '', '', NULL, 'edit', '#73d13d', b'0', b'1', '', 1, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(36, 'app', 33, 3, 'API 接口', '', '', NULL, 'link', '#95de64', b'0', b'1', '', 2, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(37, 'app', 23, 2, '监控中心', '', '', NULL, '', '', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(38, 'app', 37, 3, 'MySQL 监控', '', '', NULL, 'desktop', '#1890ff', b'0', b'1', '', 0, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(39, 'app', 37, 3, 'Redis 监控', '/pages-statistics/infra/redis/index', 'infra:redis:get-monitor-info', NULL, 'folder', '#cf1322', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(40, 'app', 37, 3, 'Java 监控', '', '', NULL, 'settings', '#52c41a', b'0', b'1', '', 2, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(41, 'app', 37, 3, '链路追踪', '', '', NULL, 'apps', '#722ed1', b'0', b'1', '', 3, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(42, 'app', 23, 2, '代码生成案例', '', '', NULL, '', '', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(43, 'app', 42, 3, '单表', '/pages-infra/demo/demo01/index', 'infra:demo01-contact:query', NULL, 'list', '#1890ff', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(44, 'app', 42, 3, '树表', '/pages-infra/demo/demo02/index', 'infra:demo02-category:query', NULL, 'folder', '#13c2c2', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(45, 'app', 42, 3, '主子表（标准）', '/pages-infra/demo/demo03-normal/index', 'infra:demo03-student:query', NULL, 'apps', '#52c41a', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(46, 'app', 42, 3, '主子表（ERP）', '/pages-infra/demo/demo03-erp/index', 'infra:demo03-student:query', NULL, 'desktop', '#722ed1', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(47, 'app', 42, 3, '主子表（内嵌）', '/pages-infra/demo/demo03-inner/index', 'infra:demo03-student:query', NULL, 'menu-fold', '#fa8c16', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(62, 'app', 0, 1, '工作流程', '', '', NULL, '', '', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(63, 'app', 62, 2, '审批中心', '', '', NULL, '', '', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(64, 'app', 63, 3, '我的流程', '/pages/bpm/index', 'bpm:process-instance:query', NULL, 'user', '#1890ff', b'1', b'0', 'tab=my', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(65, 'app', 63, 3, '待办任务', '/pages/bpm/index', 'bpm:task:query', NULL, 'clock-circle', '#fa8c16', b'1', b'0', 'tab=todo', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(66, 'app', 63, 3, '已办任务', '/pages/bpm/index', 'bpm:task:query', NULL, 'check-circle', '#52c41a', b'1', b'0', 'tab=done', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(67, 'app', 63, 3, '抄送我的', '/pages/bpm/index', 'bpm:process-instance-cc:query', NULL, 'email', '#13c2c2', b'1', b'0', 'tab=copy', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(68, 'app', 63, 3, '请假查询', '/pages-bpm/oa/leave/index', 'bpm:oa-leave:query', NULL, 'calendar-line', '#52c41a', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(69, 'app', 62, 2, '流程管理', '', '', NULL, '', '', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(70, 'app', 69, 3, '流程模型', '', 'bpm:process-definition:query', NULL, 'apps', '#722ed1', b'0', b'1', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(71, 'app', 69, 3, '流程表单', '', 'bpm:form:query', NULL, 'edit', '#9254de', b'0', b'1', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(72, 'app', 69, 3, '流程分类', '/pages-bpm/category/index', 'bpm:category:query', NULL, 'folder', '#faad14', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(73, 'app', 69, 3, '用户分组', '/pages-bpm/user-group/index', 'bpm:user-group:query', NULL, 'user-group', '#ffc53d', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(74, 'app', 69, 3, '流程监听器', '/pages-bpm/process-listener/index', 'bpm:process-listener:query', NULL, 'sound', '#eb2f96', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(75, 'app', 69, 3, '流程表达式', '/pages-bpm/process-expression/index', 'bpm:process-expression:query', NULL, 'code', '#f759ab', b'0', b'0', '', 5, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(76, 'app', 69, 3, '流程实例', '/pages-bpm/processInstance/manager/index', 'bpm:process-instance:manager-query', NULL, 'list', '#36cfc9', b'0', b'0', '', 6, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(77, 'app', 69, 3, '流程任务', '/pages-bpm/task/manager/index', 'bpm:task:manager-query', NULL, 'unordered-list', '#5cdbd3', b'0', b'0', '', 7, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(291, 'app', 0, 1, 'AI 大模型', '', '', NULL, '', '', b'0', b'0', '', 11, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(292, 'app', 291, 2, 'AI 工具', '', '', NULL, '', '', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(293, 'app', 292, 3, 'AI 对话', '/pages-ai/chat/index', '', NULL, 'message', '#13c2c2', b'0', b'0', '', 0, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(294, 'app', 292, 3, 'AI 绘图', '/pages-ai/image/index', '', NULL, 'image', '#722ed1', b'0', b'0', '', 1, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(295, 'app', 292, 3, 'AI 写作', '/pages-ai/write/index', '', NULL, 'edit', '#fa8c16', b'0', b'0', '', 2, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(296, 'app', 292, 3, 'AI 音乐', '/pages-ai/music/index', '', NULL, 'sound', '#f5222d', b'0', b'0', '', 3, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(297, 'app', 292, 3, 'AI 知识库', '/pages-ai/knowledge/index', 'ai:knowledge:query', NULL, 'folder', '#2f54eb', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(298, 'app', 292, 3, 'AI 工作流', '/pages-ai/workflow/index', 'ai:workflow:query', NULL, 'tool', '#36cfc9', b'0', b'0', '', 5, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(299, 'app', 292, 3, '思维导图', '/pages-ai/mindmap/index', '', NULL, 'share-alt', '#52c41a', b'0', b'0', '', 6, b'0', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(300, 'app', 291, 2, '控制台', '', '', NULL, '', '', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(301, 'app', 300, 3, 'API 密钥', '/pages-ai/model/apiKey/index', 'ai:api-key:query', NULL, 'lock', '#1677ff', b'0', b'0', '', 0, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(302, 'app', 300, 3, '模型配置', '/pages-ai/model/model/index', 'ai:model:query', NULL, 'settings', '#13c2c2', b'0', b'0', '', 1, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(303, 'app', 300, 3, '聊天角色', '/pages-ai/model/chatRole/index', 'ai:chat-role:query', NULL, 'user', '#722ed1', b'0', b'0', '', 2, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(304, 'app', 300, 3, '工具管理', '/pages-ai/model/tool/index', 'ai:tool:query', NULL, 'tool', '#fa8c16', b'0', b'0', '', 3, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(305, 'app', 300, 3, '聊天管理', '/pages-ai/chat/manager/index', 'ai:chat-conversation:query', NULL, 'message', '#2f54eb', b'0', b'0', '', 4, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(306, 'app', 300, 3, '绘图管理', '/pages-ai/image/manager/index', 'ai:image:query', NULL, 'image', '#eb2f96', b'0', b'0', '', 5, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(307, 'app', 300, 3, '音乐管理', '/pages-ai/music/manager/index', 'ai:music:query', NULL, 'sound', '#f5222d', b'0', b'0', '', 6, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(308, 'app', 300, 3, '写作管理', '/pages-ai/write/manager/index', 'ai:write:query', NULL, 'edit', '#faad14', b'0', b'0', '', 7, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0'),
(309, 'app', 300, 3, '导图管理', '/pages-ai/mindmap/manager/index', 'ai:mind-map:query', NULL, 'share-alt', '#52c41a', b'0', b'0', '', 8, b'1', 0, '1', '2026-10-24 00:00:00', '1', '2026-10-24 00:00:00', b'0');

-- 抬升自增起点，避免后续后台新增节点与种子 id 撞号
ALTER TABLE `system_nav_node` AUTO_INCREMENT = 348;
