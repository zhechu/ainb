-- =====================================================================================
-- 启凌智估 qlzg 增量脚本 08 / 共 9 个
--
-- 🔴 方案 §10.10 里这一份叫 `qlzg-08-seed-menu-resource.sql`（菜单 + sys_resource 授权资源）。
--    本仓交付的是 **verify 而不是 seed** —— 一个只读核验脚本。
--    改名是为了让文件名说实话：一个叫 seed 却不 seed 的脚本，比没有这个脚本更坑人。
--    grep 旧名能落到这里，所以下面把旧名原样写了一遍。
--
-- 前置依赖：无。本脚本不建表、不灌数据，任何时刻都能跑。
--           要核验的对象由 I1 及之后的迭代产生（菜单随页面一起落地）。
--
-- =====================================================================================
-- 一、为什么不 seed：方案给这一份脚本列的六项内容，逐项核实后**没有一项能用 SQL 交付**
-- =====================================================================================
--
-- ┌──────────────────────────────┬──────────────────────────────────────────────────────┐
-- │ 方案要求（出处）              │ 核实结论                                              │
-- ├──────────────────────────────┼──────────────────────────────────────────────────────┤
-- │ ① Web 端菜单 system_menu     │ 🔴 **不能用 SQL 建**。SQL INSERT 绕过 Service 层，     │
-- │   （§10.10 清单 08 行）       │    `MenuServiceImpl.java:75` 的                      │
-- │                              │    `resourceService.syncFromMenu(menu.getId())`        │
-- │                              │    不触发 ⟹ 承载行拿不到 `menu_id`。                   │
-- │                              │    而 `GrantDecisionService.java:829-831` 开头就是      │
-- │                              │    `if (r.getMenuId() == null) continue;`               │
-- │                              │    ⟹ **非超管的左侧菜单里永远没有这一项**。             │
-- │                              │    改在 Web 端「Web菜单」页建（或走 MenuService 接口）。 │
-- ├──────────────────────────────┼──────────────────────────────────────────────────────┤
-- │ ② sys_resource 授权资源      │ 🔴 **不能用 SQL 建，而且是主动有害**。                 │
-- │   （§10.10 清单 08 行）       │    `PermissionDriftDetector.java:37-43` 明写：         │
-- │                              │    手工灌的成员行会让 `identityOf` 返回原始串，         │
-- │                              │    判定侧改按原始串查、而授权早已搬到身份行上，          │
-- │                              │    结果是**每次重启后权限静默消失，不报错、不回滚**。    │
-- │                              │    资源行是**派生物**：来自菜单（syncFromMenu）          │
-- │                              │    与注解（PermissionScanRunner → syncTree），          │
-- │                              │    两个来源都不该被第二份手写数据抢。                    │
-- ├──────────────────────────────┼──────────────────────────────────────────────────────┤
-- │ ③ 24 个 @AgentTool 权限点    │ ⏸ **不在 I0**。                                       │
-- │   （§12.6 #2、§14.1 表）      │    `PermissionAnnotationScanner.java:53` 只扫          │
-- │                              │    `@PreAuthorize`，**不扫 @AgentTool** ⟹ 这批权限点    │
-- │                              │    既不会被注解扫描派生出来，也不能按②的理由手灌。      │
-- │                              │    要么给工具建菜单、要么扩扫描器，两者都是 I6 的事      │
-- │                              │    （退化形态开关与模块过滤一起改）。                    │
-- ├──────────────────────────────┼──────────────────────────────────────────────────────┤
-- │ ④ 9 条 system_role 种子      │ 🔴 **不能做成全局脚本**。                              │
-- │   （§14.1 末段）              │    实测本库 `system_role` 里 `tenant_id = 0` 的行      │
-- │                              │    是 **0 条** —— 角色是**严格按租户**的：              │
-- │                              │    `TenantServiceImpl.java:114,131-145` 在开租户时       │
-- │                              │    按套餐建 `tenant_admin`，自定义角色走                │
-- │                              │    `RoleServiceImpl.createRole`。                       │
-- │                              │    灌 tenant_id=0 ⟹ 任何租户都看不见；                  │
-- │                              │    灌 tenant_id=1 ⟹ 把某个具体租户写死进平台脚本。       │
-- │                              │    正解是把 qlzg 菜单放进 `system_tenant_package` 的     │
-- │                              │    `menu_ids`，让新租户自动带上。                        │
-- │                              │    🔴 另外 §14.1 说的「§3.5 的九个角色」与 §3.5 本身     │
-- │                              │    **对不上**：§3.5 是「目标用户与痛点（角色矩阵）」，    │
-- │                              │    里面混着国资监管对接人、法院/律师/当事人、             │
-- │                              │    上市公司/券商/交易所 —— 那些是**报告的受众**，         │
-- │                              │    不是能登录系统的主体，给它们建角色等于建一批           │
-- │                              │    永远没人能持有的空行。                               │
-- ├──────────────────────────────┼──────────────────────────────────────────────────────┤
-- │ ⑤ 给每个资源打 module 标签   │ ⏸ **不在 I0**：`sys_resource` 没有 module 列           │
-- │   （§2.6.3 理由 3）           │    （实测 19 列，见本脚本检查 0）。加列 + 回填 +         │
-- │                              │    菜单/路由过滤是 I6「退化形态开关」的交付物。          │
-- ├──────────────────────────────┼──────────────────────────────────────────────────────┤
-- │ ⑥ infra:file:delete 默认     │ ✅ **本来就是默认状态**，无需灌数据 ——                 │
-- │   不授予任何非超管角色         │    「不授予」是授权的**缺席**。本脚本只核验它没被授出去   │
-- │   （§5.5 B9、line 5053）      │    （检查 6）。                                        │
-- └──────────────────────────────┴──────────────────────────────────────────────────────┘
--
-- =====================================================================================
-- 一之二、顺带交代清单里 09 那一份的去向（`qlzg-09-seed-sample-project.sql`）
-- =====================================================================================
--
-- 🔴 **不在 I0 交付，随 I4 一起交。** 三条理由，都不是「来不及」：
--
--   1. 方案自己就是这么排的：§11.17.3 末段原文「**I4 必须连带交付一份种子样例数据**
--      （`qlzg-09-seed-sample-project.sql`），它同时是 **D15 验收的输入**」。
--      §10.10 纪律 4 也只把**建表**前置到 I0，种子一律跟着用它的迭代走
--      （`qlzg_field_def` 随 I29、`qlzg_progress_stage` 随 I32，同一口径）。
--   2. 它存在的理由是 §11.17.3 UX 硬要求 3：「**预览必须是真渲染，不是 HTML 模拟**」——
--      没有样例数据，poi-tl 渲出来是空的，评估师看不到版式对不对。
--      I0 既没有模板也没有渲染器，此刻灌进去的数据**无法验证它是否达成目的**。
--   3. 它的形状取决于 I4 才产出的两样东西：`qlzg_template.field_mapping`
--      （占位符 → field_key 的映射）与两份平台公共模板（技术报告 / 结果报告）。
--      现在照着想象灌一遍 `qlzg_report_field`，I4 落地时大概率要重塑 ——
--      那正是方案 §2.6.5 反复告诫的「为想象中的需求写代码」。
--
-- ✅ **但它的 field_key 词表已经被钉死了，不会漂**：脚本 06 的
--    `qlzg_category.param_schema`（36 个 key）与 `section_schema`（17 个节点）
--    就是唯一事实源，且脚本 06 的自检 4.5 会断言
--    `qlzg_standard_clause.bound_field_keys` 里的每个 key 都能在这两份 schema 里找到。
--    脚本 07 的 R06 / R07 / R20 / R26 等表达式引用的也正是这批 key
--    （`building_area` / `unit_price` / `total_price` / `amount_in_words` …）。
--    所以 I4 写 09 时是**照着已验证的词表填值**，不是重新设计一套字段。
--
-- =====================================================================================
-- 二、🔴 顺手修掉的一个真 BUG：方案 C2 的诊断是错的，而它指的病灶比它说的更靠后
-- =====================================================================================
--
-- 方案 §5.8.2 C2 说：跑 SQL 建菜单 ⟹ `syncFromMenu` 不触发 ⟹ `sys_resource` 不补行
-- ⟹ **「非超管角色永远授不到 qlzg:xxx，所有 @PreAuthorize 一律 403」**，
-- 并引 `ResourceServiceImpl.java:206-210` 说「全量迁移在非空库上整体跳过，事后补不回来」。
--
-- 逐条核实的结果：
--
--   • 「@PreAuthorize 一律 403」—— **不成立**。写 `sys_resource` 的路径有**三条**，
--     方案只数了两条。第三条是 `PermissionScanRunner`（@Order(3)）→
--     `PermissionDriftDetector.detect()` → `syncTree()`，它按**注解**扫出来的承载串
--     建缺失的节点（`PermissionDriftDetector.java:162-210`），**叶子 ACTION 行也建**，
--     不只建目录。实测本库 `sys_resource` 存活 422 行里有 **40 行 menu_id 为 NULL**，
--     全部是这条路径的产物。所以只要 qlzg 的控制器带 @PreAuthorize，
--     鉴权侧的行**一定有**，授权也授得上。
--
--   • 「事后补不回来」—— **结论对，引的证据错**。`migrateFromMenu` 跳过全量引导是真的
--     （`ResourceServiceImpl.java:208`），但增量入口 `syncFromMenu` 一直是通的。
--     真正让它补不回来的是 **`ResourceServiceImpl.java:426`**（修前）：
--
--         if (!menu.getId().equals(carrier.getMenuId())) { log.info(...); return; }
--
--     承载行已被注解扫描建成 `menu_id = NULL` 的孤儿 ⟹ `menu.getId().equals(null)`
--     恒为 false ⟹ **只打一行 INFO 就走人，永远不把 menu_id 补上**。
--     而「先启动、后配菜单」是新模块上线**唯一**可能的时序，所以这一支必然命中。
--
--   • 于是真实的症状不是 403，是更阴的一种：**授权照授、@PreAuthorize 照过、
--     直接敲 URL 页面照常打开，唯独左侧菜单里没有这一项，全程 200、无异常**。
--     超管看不出来（`listAllowedMenuIdsInternal` 对超管直接返回全部菜单），
--     所以它只在新角色上线那天暴露 —— 而那天正好是最没人怀疑权限子系统的一天。
--
-- ✅ **已修**：`ResourceServiceImpl#syncCarrierFromMenu` 增加「领养孤儿承载行」分支
--    （`carrier.getMenuId() == null` 时把 menu_id、name、sort、status 一并补上）。
--    领养**只**在 menu_id 为空时发生；已指向别的菜单时仍然让位，
--    否则就成了抢代表菜单 —— 那会连带改掉整页的显示名与启停状态。
--    回归测试：`ResourceServiceImplCollapseTest` 的
--    `testSyncFromMenu_塌缩_领养孤儿承载行` 与
--    `testSyncFromMenu_塌缩_领养漂移检测建出的孤儿行`（后者走真实 syncTree，
--    证明注解与菜单两条写路径能接上）；原有的 `testSyncFromMenu_塌缩_不改名身份行`
--    继续守着「代表菜单不被抢走」。12/12 绿。
--
-- 🔴 修完之后，方案 C2 的处置（「不跑 sql.sql，改在 Web 端建菜单」）**才真的成立**。
--    修之前它不成立：哪怕老老实实从 Web 端建菜单，只要后端先启动过一次，
--    承载行就已经是孤儿，菜单建出来照样进不了导航。
--
-- =====================================================================================
-- 三、替代 seed 的操作流程（I1 起，每落一个页面走一遍）
-- =====================================================================================
--
--   1. 页面菜单与按钮**一律走 Web 端「Web菜单」页**（或 `POST /admin-api/system/menu/create`），
--      绝不 INSERT `system_menu`。🔴 **同一族里先建页面菜单、后建按钮** ——
--      谁先来谁当承载行的代表菜单，而代表菜单决定授权树上显示的名字
--      （`ResourceServiceImpl#carrierDisplayName`）。按钮先来会让整页显示成动作名，
--      而承载行不是菜单、菜单管理里看不到它，资源树又是只读的，**没有界面能改回去**。
--   2. 到「角色授权」把 `qlzg:*` 授给目标角色。
--   3. 🔴 **重启后端**。`GrantDecisionService#resourceChainCache` 是 ConcurrentHashMap
--      且无 TTL（§5.2 K1），不重启则非超管的授权判定仍按旧链走；
--      `system_menu` 那层只有 Redis 短 TTL，容易误以为「等一下就好」。
--   4. 🔴 **用非超管账号**跑一遍本脚本 + 登录看菜单。超管绕过授权判定，
--      用超管验证等于没验证（§10.10 操作建议 3）。
--
-- =====================================================================================
-- 四、本脚本自身
-- =====================================================================================
--
--   • **只读**：不 INSERT / UPDATE / DELETE 任何持久数据。
--     唯一的写是会话级 `TEMPORARY TABLE`，断开连接即消失。
--   • 🔴 **必须直连 MySQL 跑，不能走 MyBatis**。走应用层的 SQL 会被租户拦截器补上
--     `tenant_id = ?`，而本脚本要跨租户看全貌（`sys_grant` / `sys_resource` 都带 tenant_id）。
--   • 🔴 **跨表比较必须显式 COLLATE**。实测本库三种排序规则并存：
--     `system_menu` / `system_role` 是 **utf8mb4_unicode_ci**，
--     `sys_resource` / `sys_grant` / `sys_subject` 是 **utf8mb4_0900_ai_ci**。
--     把两侧的 `permission` 直接比会抛 **ERROR 1267 Illegal mix of collations**。
--     统一办法是给 `sys_resource` / `sys_grant` 那一侧加
--     `COLLATE utf8mb4_unicode_ci`（与脚本 07 处置 7 同一条纪律）。
--   • 结果集**期望为空**的检查都标了 🔴；标 ℹ️ 的是清单，用来肉眼核对。
-- =====================================================================================

SET NAMES utf8mb4;

-- -------------------------------------------------------------------------------------
-- 检查 0：sys_resource 的列清单（ℹ️ 一次性事实核对）
--
-- 方案 §2.6.3 理由 3 要求「给每个资源打 module 标签」。实测这张表**没有 module 列**，
-- 19 列是：id / permission / name / type / parent_id / path / depth / sort /
-- default_effect / status / menu_id / dataset_table / share_policy /
-- creator / create_time / updater / update_time / deleted / tenant_id。
-- 加列是 I6 的事；在这里核一遍，是为了让 I6 动手时不会以为这列早就有了。
-- -------------------------------------------------------------------------------------
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLLATION_NAME
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_resource'
ORDER BY ORDINAL_POSITION;

-- -------------------------------------------------------------------------------------
-- 承载串映射表（会话级临时表）
--
-- 🔴 这里在 SQL 里**逐条复刻** `PermissionStringResolver.resolve()` + R11 的判据，
--    因为核验必须与判定侧同一个口径 —— 各写一份的后果是「核验说没问题、线上 403」。
--    复刻的三档（`PermissionStringResolver.java:108-134`）：
--      · 末段在动词映射表里（档 A/B）⟹ 承载串 = 去掉末段的前缀
--      · 两段式且末段不是动词（档 D RESOURCE_IDENTITY）⟹ 承载串 = 整串
--      · 三段以上且末段不是动词（档 C BUSINESS_VERB）⟹ 承载串 = 整串
--    R11（`identityOf` 的 memberRowExists 入参，`CollapsedResourceLocator.java:118`）：
--      · 原始串自己还有**存活**资源行 ⟹ 整族被拦下，承载串 = 整串
--    动词映射表 14 个，抄自 `PermissionStringResolver.java:78-93`：
--      档 A（6）：query create update delete export import
--      档 B（8）：list get download print reference save update-status update-order
--    🔴 这张表一旦在 Java 侧改动，这里必须同步改 —— 两处不同步，
--       本脚本就会开始报假警（或更坏：漏报真警）。
-- -------------------------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS `tmp_qlzg_menu_identity`;

CREATE TEMPORARY TABLE `tmp_qlzg_menu_identity` AS
SELECT m.`id`                                    AS menu_id,
       m.`name`                                  AS menu_name,
       m.`type`                                  AS menu_type,
       m.`parent_id`                             AS menu_parent_id,
       m.`status`                                AS menu_status,
       m.`permission`                            AS perm,
       SUBSTRING_INDEX(m.`permission`, ':', -1)  AS verb,
       CASE
           WHEN SUBSTRING_INDEX(m.`permission`, ':', -1) IN
                ('query', 'create', 'update', 'delete', 'export', 'import',
                 'list', 'get', 'download', 'print', 'reference', 'save',
                 'update-status', 'update-order')
                AND NOT EXISTS (
                        SELECT 1 FROM `sys_resource` r
                        WHERE r.`deleted` = b'0'
                          AND r.`permission` COLLATE utf8mb4_unicode_ci = m.`permission`)
           THEN LEFT(m.`permission`,
                     CHAR_LENGTH(m.`permission`)
                     - CHAR_LENGTH(SUBSTRING_INDEX(m.`permission`, ':', -1)) - 1)
           ELSE m.`permission`
       END                                       AS identity_perm
FROM `system_menu` m
WHERE m.`deleted` = b'0'
  AND m.`permission` LIKE 'qlzg:%';

ALTER TABLE `tmp_qlzg_menu_identity` ADD INDEX `idx_identity` (`identity_perm`);

-- -------------------------------------------------------------------------------------
-- 检查 1（ℹ️）：qlzg 菜单与承载行的对照全表
--
-- 一行一个「菜单权限点」。看四件事：
--   identity_perm     这个权限点该由哪一行资源承载（塌缩后 query/create 会同族同名）
--   carrier_id        NULL ⟹ 检查 4 会报（@PreAuthorize 永远 false）
--   carrier_menu_id   NULL ⟹ 检查 3 会报（非超管导航里看不见）
--   allow_grants      0    ⟹ 这个权限点还没授给任何人（超管除外，超管不看授权）
-- -------------------------------------------------------------------------------------
SELECT t.`identity_perm`,
       t.`perm`,
       t.`menu_id`,
       t.`menu_name`,
       CASE t.`menu_type` WHEN 1 THEN 'DIR' WHEN 2 THEN 'MENU' WHEN 3 THEN 'BUTTON'
            ELSE CONCAT('?', t.`menu_type`) END          AS menu_kind,
       r.`id`                                            AS carrier_id,
       r.`type`                                          AS carrier_type,
       r.`menu_id`                                       AS carrier_menu_id,
       r.`status`                                        AS carrier_status,
       r.`path`                                          AS carrier_path,
       (SELECT COUNT(*) FROM `sys_grant` g
         WHERE g.`deleted` = b'0'
           AND g.`effect`  = 'ALLOW'
           AND g.`resource_id` = r.`id`
           AND (g.`expire_time` IS NULL OR g.`expire_time` > NOW()))  AS allow_grants
FROM `tmp_qlzg_menu_identity` t
LEFT JOIN `sys_resource` r
       ON r.`deleted` = b'0'
      AND r.`permission` COLLATE utf8mb4_unicode_ci = t.`identity_perm`
ORDER BY t.`identity_perm`, t.`menu_type`, t.`perm`;

-- -------------------------------------------------------------------------------------
-- 检查 2（ℹ️）：qlzg 菜单树的结构
--
-- 目录（type=1）刻意**不该有**资源行 —— `ResourceServiceImpl#shouldHaveResource`
-- 的判据就是「是不是目录」，目录是纯容器，可见性由 `completeMenuAncestors`
-- 沿 system_menu 父链补出来。给目录建资源行只会让授权树里多一堆「勾了也没用」的节点。
-- -------------------------------------------------------------------------------------
SELECT m.`id`, m.`name`,
       CASE m.`type` WHEN 1 THEN 'DIR' WHEN 2 THEN 'MENU' WHEN 3 THEN 'BUTTON'
            ELSE CONCAT('?', m.`type`) END   AS kind,
       m.`parent_id`, m.`sort`, m.`status`, m.`visible`, m.`path`,
       m.`component`, m.`component_name`
FROM `system_menu` m
WHERE m.`deleted` = b'0'
  AND (m.`permission` LIKE 'qlzg:%'
       OR m.`id` IN (SELECT DISTINCT `menu_parent_id` FROM `tmp_qlzg_menu_identity`)
       OR m.`path` LIKE '/qlzg%')
ORDER BY m.`parent_id`, m.`sort`, m.`id`;

-- -------------------------------------------------------------------------------------
-- 检查 3（🔴 期望为空）：承载行没有 menu_id ⟹ 非超管的导航里看不见这一页
--
-- 这就是第二节说的那个真 BUG 的**检测器**。
-- `GrantDecisionService.java:829-831`：
--     if (r.getMenuId() == null) { continue; }   // 表单/流程这类资源没有对应菜单
-- 那句 continue 的本意是放过数据集/流程这类天生没有菜单的资源，
-- 但注解扫描建出来的孤儿行也会落进去 —— 而它们**是**菜单的承载行。
--
-- 非空即为 BUG 现场：授权照授、接口照通、URL 直达照开，只有左侧菜单没有。
-- 修法见第二节（`syncCarrierFromMenu` 领养分支）；修好后到这里
-- **在 Web 端把对应菜单编辑一次并保存**即可触发领养，不必重启。
-- -------------------------------------------------------------------------------------
SELECT DISTINCT
       r.`id`            AS carrier_id,
       r.`permission`    AS carrier_permission,
       r.`type`          AS carrier_type,
       r.`menu_id`       AS carrier_menu_id,
       r.`status`        AS carrier_status,
       GROUP_CONCAT(DISTINCT t.`perm` ORDER BY t.`perm` SEPARATOR ', ') AS family_perms,
       GROUP_CONCAT(DISTINCT t.`menu_id` ORDER BY t.`menu_id`)          AS family_menu_ids
FROM `tmp_qlzg_menu_identity` t
JOIN `sys_resource` r
  ON r.`deleted` = b'0'
 AND r.`permission` COLLATE utf8mb4_unicode_ci = t.`identity_perm`
WHERE r.`menu_id` IS NULL
GROUP BY r.`id`, r.`permission`, r.`type`, r.`menu_id`, r.`status`
ORDER BY r.`permission`;

-- -------------------------------------------------------------------------------------
-- 检查 4（🔴 期望为空）：权限点在 sys_resource 里没有承载行 ⟹ @PreAuthorize 永远 false
--
-- 这是 `PermissionDriftDetector` 那条 WARN 说的「漂移」，SQL 侧的同一件事。
-- 正常情况下**不该出现**：只要控制器上的 @PreAuthorize 写了这个串，
-- 启动时 `syncTree` 就会把承载行建出来。出现了只可能是两种原因：
--   ① 菜单里的权限串与代码里的 @PreAuthorize **对不上**（拼错、多一段、动词不在映射表里）
--   ② 后端在加了这个菜单之后**没有重启过**
-- 两种都要修，且第①种修完必须重启。
-- -------------------------------------------------------------------------------------
SELECT DISTINCT t.`perm`          AS menu_permission,
                t.`identity_perm` AS expected_carrier,
                t.`menu_id`, t.`menu_name`, t.`menu_type`
FROM `tmp_qlzg_menu_identity` t
WHERE NOT EXISTS (
        SELECT 1 FROM `sys_resource` r
        WHERE r.`deleted` = b'0'
          AND r.`permission` COLLATE utf8mb4_unicode_ci = t.`identity_perm`)
ORDER BY t.`perm`;

-- -------------------------------------------------------------------------------------
-- 检查 5（🔴 期望为空）：qlzg 的「成员行」还活着 ⟹ 有人手工灌过 sys_resource
--
-- 塌缩的正题是「一个身份行承载同一页的多个按钮」，所以 `qlzg:case:create` 这种
-- **末段是标准动词**的串在新模块里根本不该有自己的资源行 ——
-- 它该由 `qlzg:case` 承载。
--
-- 这种行一旦存在，R11 就会把**整族**拦下（`memberRowExists = true` ⟹
-- `identityOf` 返回原始串），判定侧改按原始串查，而授权挂在身份行上
-- ⟹ **静默判成无权，每次重启都这样，不报错、不回滚**
-- （`PermissionDriftDetector.java:37-43` 原文）。
--
-- ⚠️ 注意这一条**不会**误伤 `qlzg:review:waive` / `qlzg:report:raise-cap` /
--    `qlzg:task:interrupt` / `qlzg:param:confirm` / `qlzg:review:config` ——
--    它们的末段不在 14 个动词里（档 C BUSINESS_VERB），本来就该有自己的行。
--    这正是 §14.1 要求的「豁免权必须是独立权限点，不能复用 qlzg:review:update」。
-- -------------------------------------------------------------------------------------
SELECT r.`id`, r.`permission`, r.`type`, r.`menu_id`, r.`parent_id`, r.`path`,
       r.`creator`, r.`create_time`
FROM `sys_resource` r
WHERE r.`deleted` = b'0'
  AND r.`permission` COLLATE utf8mb4_unicode_ci LIKE 'qlzg:%'
  AND SUBSTRING_INDEX(r.`permission`, ':', -1) IN
      ('query', 'create', 'update', 'delete', 'export', 'import',
       'list', 'get', 'download', 'print', 'reference', 'save',
       'update-status', 'update-order')
ORDER BY r.`permission`;

-- -------------------------------------------------------------------------------------
-- 检查 6（🔴 期望为空）：infra:file:delete 被授给了谁
--
-- §5.5 B9 / 方案 line 5053：「`infra:file:delete` 权限点默认不授予任何非超管角色」。
-- `delete` 是档 A 标准动词 ⟹ 承载行是 `infra:file`，动作码是 DELETE。
-- 所以要查的是「挂在 infra:file 这一行上、action=DELETE、effect=ALLOW 的活授权」。
--
-- 🔴 这一条不是走形式：B9 的后果是**档案在保留期内被物理删除**，
--    而 §11.x 的 30 年档案义务正是这个产品敢卖给评估机构的理由。
--    删掉的文件不在事务里、补不回来（与 doc-sync 那次 115 篇文档同一个道理）。
--
-- ⚠️ 结果里若出现「超级管理员」，那是预期的（超管本来就不看授权，
--    这行多半是历史遗留的 system_role_menu 迁移产物）；
--    出现**任何其他角色**都必须当场撤掉。
--
-- 🔴 **实测（2026-10-30，本地 ainb-professional-init 库）：这一项 FAIL，6 行。**
--    除 role 1 超级管理员外，`infra:file` 的 DELETE 还 ALLOW 给了：
--    role 2 普通角色、role 109/111/164 三个租户的「租户管理员」、
--    role 9000000589「文档-租户管理员」—— **全是非超管**。
--    根因不在授权数据，在**套餐**：`TenantServiceImpl.java:143-144` 开租户时
--    `assignRoleMenuGrants(roleId, tenantPackage.getMenuIds())`，
--    而 `system_tenant_package.menu_ids` 里含文件删除的菜单 ⟹
--    **每开一个租户，它的管理员就自动拿到物理删文件的权力**，
--    而 B9 的后果正是「档案在保留期内被删掉、且对象存储那一步不在事务里、补不回来」。
--    修法（属 §5.5 B9，排在 I0-c）：把文件删除菜单从套餐里摘掉 + 撤掉存量授权。
--    🔴 **撤存量授权会动到既有租户的行为，动手前要先确认**，不在本脚本里做。
-- -------------------------------------------------------------------------------------
SELECT g.`id`            AS grant_id,
       g.`subject_type`,
       g.`subject_ref_id`,
       ro.`name`         AS role_name,
       ro.`code`         AS role_code,
       ro.`tenant_id`,
       g.`action`,
       g.`effect`,
       g.`expire_time`,
       g.`creator`,
       g.`create_time`
FROM `sys_grant` g
JOIN `sys_resource` r
  ON r.`id` = g.`resource_id` AND r.`deleted` = b'0'
LEFT JOIN `system_role` ro
  ON g.`subject_type` = 'ROLE' AND ro.`id` = g.`subject_ref_id` AND ro.`deleted` = b'0'
WHERE g.`deleted` = b'0'
  AND g.`effect`  = 'ALLOW'
  AND g.`action`  = 'DELETE'
  AND (g.`expire_time` IS NULL OR g.`expire_time` > NOW())
  AND r.`permission` COLLATE utf8mb4_unicode_ci = 'infra:file'
ORDER BY g.`subject_type`, g.`subject_ref_id`;

-- -------------------------------------------------------------------------------------
-- 检查 7（🔴 期望为空）：菜单行的形状不符合 Service 层的强制约定
--                       —— 这一批是「有人跑过菜单 SQL」的**指纹**
--
-- D18 验收项③ 要求证明「全程没跑过 sql.sql」。正面证明很难（怎么证明没做过某件事），
-- 但反面指纹很清楚：`MenuServiceImpl#initMenuProperty`（:333-341）对 BUTTON 行
-- **强制清空** component / component_name / icon / path 四列。
-- 走 Service 层建出来的按钮这四列必然是空的；手工 INSERT 的按钮十有八九填了值
-- （因为 codegen 的 sql.vm 就是照着菜单行的样子生成 INSERT 的）。
--
-- 第二条指纹是 component_name 全局唯一 —— 这是 `validateMenuComponentName` 的约定，
-- 也是前端 keep-alive 的依据；SQL 批量插入时复制粘贴最容易撞。
-- -------------------------------------------------------------------------------------
SELECT '按钮行带了本该被清空的列' AS problem,
       m.`id`, m.`name`, m.`permission`,
       m.`path`, m.`icon`, m.`component`, m.`component_name`
FROM `system_menu` m
WHERE m.`deleted` = b'0'
  AND m.`type` = 3
  AND m.`permission` LIKE 'qlzg:%'
  AND (m.`path` <> '' OR m.`icon` <> '' OR m.`component` <> '' OR m.`component_name` <> '')

UNION ALL

SELECT 'component_name 撞车', m.`id`, m.`name`, m.`permission`,
       m.`path`, m.`icon`, m.`component`, m.`component_name`
FROM `system_menu` m
WHERE m.`deleted` = b'0'
  AND m.`component_name` <> ''
  AND m.`component_name` IN (
        SELECT c FROM (
            SELECT `component_name` AS c FROM `system_menu`
            WHERE `deleted` = b'0' AND `component_name` <> ''
            GROUP BY `component_name` HAVING COUNT(*) > 1
        ) dup)
ORDER BY problem, id;

-- -------------------------------------------------------------------------------------
-- 检查 8（ℹ️）：非超管授权的证据 —— D18 验收项③ 要的那一张表
--
-- 「非超管角色能授到 qlzg:case:create（sys_resource 有对应行）」
-- 拆成可核对的三列：承载行存在、授权行存在、授权挂在一个**真实角色**上。
-- 结果为空说明还没配授权（I1 之前是正常状态）；
-- 结果非空但 role_name 全是 NULL，说明授权挂在了角色之外的主体上（用户组/岗位/部门），
-- 那要另外确认是不是本意。
-- -------------------------------------------------------------------------------------
SELECT r.`permission`   AS carrier_permission,
       g.`action`,
       g.`effect`,
       g.`subject_type`,
       g.`subject_ref_id`,
       ro.`name`        AS role_name,
       ro.`code`        AS role_code,
       ro.`tenant_id`,
       g.`expire_time`
FROM `sys_grant` g
JOIN `sys_resource` r
  ON r.`id` = g.`resource_id` AND r.`deleted` = b'0'
LEFT JOIN `system_role` ro
  ON g.`subject_type` = 'ROLE' AND ro.`id` = g.`subject_ref_id` AND ro.`deleted` = b'0'
WHERE g.`deleted` = b'0'
  AND r.`permission` COLLATE utf8mb4_unicode_ci LIKE 'qlzg:%'
ORDER BY r.`permission`, g.`action`, g.`subject_type`, g.`subject_ref_id`;

-- -------------------------------------------------------------------------------------
-- 检查 9（🔴 汇总）：一眼看完的通过/不通过
--
-- 每一行的 expected 就是「配置到位后应该看到的数字」。
-- FAIL 的项按它给的检查编号回去看明细。
--
-- 🔴 这里刻意先算进**会话变量**、最后一条 UNION 只读变量，而不是把子查询直接写进
--    UNION 的每一支：MySQL **不允许在一条语句里两次打开同一张 TEMPORARY TABLE**
--    （`ERROR 1137 (HY000): Can't reopen table`），而汇总天然要把上面几项各读一遍。
--    换成普通表能绕开，但那就不是只读脚本了。
-- -------------------------------------------------------------------------------------
SELECT COUNT(DISTINCT CASE WHEN r.`id` IS NOT NULL AND r.`menu_id` IS NULL
                           THEN r.`id` END)                       AS nav_invisible,
       COUNT(DISTINCT CASE WHEN r.`id` IS NULL THEN t.`perm` END) AS no_carrier,
       COUNT(*)                                                   AS perm_points
  INTO @c3, @c4, @c1
FROM `tmp_qlzg_menu_identity` t
LEFT JOIN `sys_resource` r
       ON r.`deleted` = b'0'
      AND r.`permission` COLLATE utf8mb4_unicode_ci = t.`identity_perm`;

SELECT COUNT(*) INTO @c5
FROM `sys_resource` r
WHERE r.`deleted` = b'0'
  AND r.`permission` COLLATE utf8mb4_unicode_ci LIKE 'qlzg:%'
  AND SUBSTRING_INDEX(r.`permission`, ':', -1) IN
      ('query', 'create', 'update', 'delete', 'export', 'import',
       'list', 'get', 'download', 'print', 'reference', 'save',
       'update-status', 'update-order');

SELECT COUNT(*) INTO @c6
FROM `sys_grant` g
JOIN `sys_resource` r ON r.`id` = g.`resource_id` AND r.`deleted` = b'0'
WHERE g.`deleted` = b'0' AND g.`effect` = 'ALLOW' AND g.`action` = 'DELETE'
  AND (g.`expire_time` IS NULL OR g.`expire_time` > NOW())
  AND r.`permission` COLLATE utf8mb4_unicode_ci = 'infra:file';

SELECT COUNT(*) INTO @c7
FROM `system_menu` m
WHERE m.`deleted` = b'0' AND m.`type` = 3 AND m.`permission` LIKE 'qlzg:%'
  AND (m.`path` <> '' OR m.`icon` <> '' OR m.`component` <> '' OR m.`component_name` <> '');

SELECT COUNT(*) INTO @c8
FROM `system_menu` m
WHERE m.`deleted` = b'0' AND m.`component_name` <> ''
  AND m.`component_name` IN (
        SELECT c FROM (
            SELECT `component_name` AS c FROM `system_menu`
            WHERE `deleted` = b'0' AND `component_name` <> ''
            GROUP BY `component_name` HAVING COUNT(*) > 1
        ) dup);

SELECT '1 qlzg 菜单权限点总数'                                        AS check_item,
       @c1                                                            AS actual,
       NULL                                                           AS expected,
       'INFO（I1 之前为 0 属正常，这一行只作基线）'                    AS verdict
UNION ALL
SELECT '3 承载行缺 menu_id（非超管导航不可见）', @c3, 0, IF(@c3 = 0, 'PASS', 'FAIL')
UNION ALL
SELECT '4 权限点无承载行（@PreAuthorize 永远 false）', @c4, 0, IF(@c4 = 0, 'PASS', 'FAIL')
UNION ALL
SELECT '5 qlzg 成员行复活（有人手工灌过 sys_resource）', @c5, 0, IF(@c5 = 0, 'PASS', 'FAIL')
UNION ALL
SELECT '6 infra:file:delete 被授出（B9 档案保留期风险）', @c6, 0, IF(@c6 = 0, 'PASS', 'FAIL')
UNION ALL
SELECT '7 按钮行带了 Service 层会清空的列（跑过菜单 SQL 的指纹）',
       @c7, 0, IF(@c7 = 0, 'PASS', 'FAIL')
UNION ALL
SELECT '7 component_name 撞车（keep-alive 会串页）', @c8, 0, IF(@c8 = 0, 'PASS', 'FAIL');

DROP TEMPORARY TABLE IF EXISTS `tmp_qlzg_menu_identity`;
