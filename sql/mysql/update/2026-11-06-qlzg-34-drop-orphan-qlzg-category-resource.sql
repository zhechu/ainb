-- =============================================================================
-- 启凌智估（qlzg）增量脚本 34：清掉 qlzg:category 那行孤儿资源，以及它唯一的授权
-- =============================================================================
-- 事实源：QlzgCategoryController 类注释里「这里曾经有第四个端点 GET /list」那一节、
--          GrantDecisionService#listAllowedMenuIdsInternal 开头那句
--            if (r.getMenuId() == null) continue;、
--          PermissionDriftDetector（只算 stale 并写进 DriftReport，从不删）、
--          ResourceServiceImpl 的三条写路径（AGENTS.md 里逐条记着）
-- 前置依赖：🔴 代码侧 QlzgCategoryController 的 GET /list 端点必须【先】删掉再跑本脚本，
--            顺序见下面第 1 节末尾
-- 迭代：I6 的收尾（M-2 走查挖出来的第 9 项）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 / 24 / 25 / 26 / 27 / 33 同一条纪律：
--    增量脚本只能往前走，不回头改 08。
-- 🔴 本脚本【不改表结构】，只软删两行数据，所以跑完不必重启（缓存 TTL 见第 5 节）。

-- -------------------------------------------------------------------------------------
-- 第 1 节：这行资源是怎么来的，以及为什么只能靠 SQL 清掉
-- -------------------------------------------------------------------------------------
-- 库里现状（2026-11-06 实测，ainb-professional-init）：
--     id         = 9000100918
--     name       = 'category'          ← 裸英文，授权树上就显示这个
--     permission = 'qlzg:category'
--     type       = 'ACTION'
--     parent_id  = 9000100914          （/root/qlzg/）
--     path       = '/root/qlzg/qlzg:category/'
--     menu_id    = NULL                ← 全部问题的根
--     default_effect = 'DENY'
--     creator    = NULL, create_time = 2026-10-30 21:34:18
--
-- 它是 PermissionScanRunner(@Order(3)) 建的，不是谁手插的：那一趟按 @PreAuthorize 扫出来的
-- 权限串建 MENU 前缀行与叶子 ACTION 行，而它【手里只有权限串、拿不到菜单 id】，
-- 所以它建的行一律 menu_id = NULL。正常情况下这些 NULL 行随后会被
-- ResourceServiceImpl#syncCarrierFromMenu 领养（carrier.getMenuId() == null → ADOPT），
-- 而领养要有人来认 —— 来的那个人是 MenuServiceImpl 增删改菜单时触发的 syncFromMenu。
-- 'qlzg:category:query' 从来没有对应的菜单按钮，于是没有任何一趟 syncFromMenu 来认它，
-- 它就永久停在 menu_id = NULL。
--
-- 后果（与 AGENTS.md 里 :export 那个坑同构，只是这一处连页面都没有）：
--   ① GrantDecisionService#listAllowedMenuIdsInternal 开头一句 if (r.getMenuId() == null) continue;
--      → 它进不了非超管的导航集合；
--   ② default_effect = DENY 且授权明细里只有一行测试角色的通配授权
--      → 它对谁都不生效；
--   ③ name 是裸英文 'category' → 授权树上多一个谁也不知道是什么的勾。
-- 三点合起来是：一个【恒不可达、且会显示在授权界面上】的节点。
--
-- 而它的 HTTP 端点 GET /qlzg/category/list 已经删了（QlzgCategoryController 的类注释里
-- 记着完整的四条理由：零调用方、无品类管理页、V5 全文 0 命中、品类本来就不该有能改它的页面）。
-- 端点删掉之后，PermissionScanRunner 再扫也扫不到 'qlzg:category:query' 了，
-- 于是这行资源变成 stale。
--
-- 🔴 但 stale 不会自动消失，这是本脚本存在的唯一理由：
--    PermissionDriftDetector#detect 把 stale 算出来之后只塞进 DriftReport，
--    PermissionScanRunner 拿它打一行 unexplainedStale 日志，
--    framework/permission/core/scan/ 底下【没有任何一处】调 deleteById。
--    这是刻意的：一个「按注解扫描的结果去删库里的授权数据」的 Runner，
--    在一次错误的扫描（比如某个模块的 jar 没进 fat jar、@PreAuthorize 一个也扫不到）里
--    就能把整棵资源树清空，而资源树是授权的载体 —— 那个代价远大于留几行孤儿。
--    所以清孤儿这件事【设计上就归人工】，而人工的唯一入口是 SQL。
--
-- ⚠️ Web 界面上删不掉：资源树是只读的（AGENTS.md 原话「建错了没有界面能改回去」）。
--    「Web菜单」页管的是 system_menu，管不到 sys_resource。
--
-- 🔴 顺序：先删端点、后跑本脚本。反过来的表现是【本脚本白跑】——
--    端点还在 → 下次重启 PermissionScanRunner 又扫到 'qlzg:category:query'
--    → syncTree 把这行原样重建一遍（id 可能是新的），
--    而库里看不出任何差别，只有 create_time 变了。

-- -------------------------------------------------------------------------------------
-- 第 2 节：连带要清的那一行授权，以及它的来历
-- -------------------------------------------------------------------------------------
-- 库里现状（实测）：
--     sys_grant id = 9000130025
--       subject_type   = 'ROLE'
--       subject_ref_id = 9000000591   → system_role.code = 'qlzg_e2e_test'
--                                       name = '启凌智估端到端测试角色', tenant_id = 1
--       resource_id    = 9000100918
--       context_resource_id = NULL
--       action         = '*'
--       effect         = 'ALLOW'
--       rule_id        = NULL, field_mode = NULL, expire_time = NULL
--       creator = '1', create_time = 2026-10-31 02:05:43, deleted = b'0'
--
-- 🔴 它不是运维在授权界面上勾出来的：subject 是 M-2 端到端验收专用的测试角色，
--    action 是通配 '*'，时间是给那个角色批量授 qlzg 全族的那一刻。
--    也就是说这一行的存在【只因为当时按族批量授权，而族里恰好有这么一个孤儿】。
--
-- 🔴 为什么资源行软删了、授权行不能留着：
--    留着不会让权限复活（判定按 resource 走，资源行 deleted=1 就查不到），
--    所以它不是安全问题，而是【数据卫生 + 界面可读性】问题：
--    「角色管理 → 授权明细」会把这一行原样列出来，而它指向的资源已经不存在了，
--    运维看到的是一行 resource_id 查不出名字的记录，无从判断该不该动它。
--    脚本 26 撤 infra:file:delete 时同时软删 system_role_menu 与 sys_grant 也是这个理由。
--
-- 🔴 顺序：先撤授权、后删资源。反过来不会出错（下面第一条 UPDATE 的 JOIN 带了
--    sr.deleted = 0，资源行先没了的话它就一行也匹配不到、静默跑完），
--    但那正是「静默跑完」—— 授权行留在库里，而脚本末尾的核验会说 PASS，
--    因为核验查的是「资源还活着且授权还活着」的行数。所以这里的顺序是有意义的。

-- -------------------------------------------------------------------------------------
-- 第 3 节：执行（🔴 两条 UPDATE，顺序不能反，理由见第 2 节末尾）
-- -------------------------------------------------------------------------------------
-- ⚠️ 这里【刻意不写】COLLATE utf8mb4_unicode_ci：
--    ERROR 1267 只在【两列相比】且两列排序规则不同时才炸（脚本 08 的检查段、脚本 26 的
--    JOIN 段属于那一类）。本脚本比的是「sys_resource.permission 这一列 vs 一个字面量」，
--    字面量的可强制级别低于列，直接取列的排序规则，不存在冲突。
--    而给列套 COLLATE 是有代价的：那一列上的索引会失效。
-- 🔴 deleted 是 bit(1)，写 b'1'，不要写 1。

UPDATE `sys_grant` g
JOIN `sys_resource` sr ON sr.`id` = g.`resource_id` AND sr.`deleted` = 0
                      AND sr.`permission` = 'qlzg:category'
SET g.`deleted` = b'1', g.`updater` = 'qlzg-34', g.`update_time` = NOW()
WHERE g.`deleted` = 0;

UPDATE `sys_resource`
SET `deleted` = b'1', `updater` = 'qlzg-34', `update_time` = NOW()
WHERE `deleted` = 0 AND `permission` = 'qlzg:category';

-- -------------------------------------------------------------------------------------
-- 第 4 节：核验
-- -------------------------------------------------------------------------------------
-- 🔴 第 3 条是【刻意不为 0】的对照项。它证明前两条 UPDATE 的判据没有写宽 ——
--    'qlzg:category' 是一个前缀，判据要是写成了 LIKE 'qlzg:category%'，
--    这一条会跟着变 0，而「全为 0」看起来跟「修好了」一模一样。
--    （实测：库里 qlzg:category% 家族只有这一行，但判据不该依赖这个巧合。）

SELECT '孤儿资源行 qlzg:category 已软删（必须为 0）' AS item,
       (SELECT COUNT(*) FROM `sys_resource`
         WHERE `deleted` = 0 AND `permission` = 'qlzg:category') AS actual,
       0 AS expected,
       IF((SELECT COUNT(*) FROM `sys_resource`
            WHERE `deleted` = 0 AND `permission` = 'qlzg:category') = 0,
          'PASS', 'FAIL') AS verdict
UNION ALL
SELECT '指向它的授权行已软删（必须为 0）',
       (SELECT COUNT(*) FROM `sys_grant` g
         JOIN `sys_resource` sr ON sr.`id` = g.`resource_id`
         WHERE g.`deleted` = 0 AND sr.`permission` = 'qlzg:category'),
       0,
       IF((SELECT COUNT(*) FROM `sys_grant` g
            JOIN `sys_resource` sr ON sr.`id` = g.`resource_id`
            WHERE g.`deleted` = 0 AND sr.`permission` = 'qlzg:category') = 0,
          'PASS', 'FAIL')
UNION ALL
SELECT '对照：其余 15 行 /root/qlzg/ 下的资源一行没动（判据没写宽的证据）',
       (SELECT COUNT(*) FROM `sys_resource`
         WHERE `deleted` = 0 AND `parent_id` = 9000100914),
       15,
       IF((SELECT COUNT(*) FROM `sys_resource`
            WHERE `deleted` = 0 AND `parent_id` = 9000100914) = 15,
          'PASS', 'FAIL：判据写宽了，把同族的承载行一起删了')
UNION ALL
SELECT '对照：qlzg 的 20 行 ACTION 承载资源仍然都领着菜单（menu_id 非空）',
       (SELECT COUNT(*) FROM `sys_resource`
         WHERE `deleted` = 0 AND `type` = 'ACTION' AND `menu_id` IS NOT NULL
           AND `permission` LIKE 'qlzg:%'),
       20,
       IF((SELECT COUNT(*) FROM `sys_resource`
            WHERE `deleted` = 0 AND `type` = 'ACTION' AND `menu_id` IS NOT NULL
              AND `permission` LIKE 'qlzg:%') = 20,
          'PASS', 'FAIL：承载行的领养被本脚本破坏了')
UNION ALL
SELECT '🔴 全库仍然 menu_id 为空的 qlzg 资源行数（期望 1，见下面的说明）',
       (SELECT COUNT(*) FROM `sys_resource`
         WHERE `deleted` = 0 AND `menu_id` IS NULL AND `permission` LIKE 'qlzg:%'),
       1,
       IF((SELECT COUNT(*) FROM `sys_resource`
            WHERE `deleted` = 0 AND `menu_id` IS NULL AND `permission` LIKE 'qlzg:%') = 1,
          'PASS', 'FAIL');

-- 🔴 最后一条期望值【刻意不是 0】，说明留着的那一行是什么：
--    sys_resource 里还有一行 permission = 'qlzg:review'、type = 'MENU'、menu_id = NULL。
--    它是 qlzg:review:config 与 qlzg:review:waive 两个动作的【族前缀行】，
--    而这两个动作分别挂在「机构内控配置」页与「报告台账」页的按钮上 ——
--    两个不同的页面菜单，所以这一族没有单一的承载菜单可领养，前缀行就停在 NULL。
--    🔴 这一行【不是孤儿、也不能删】：塌缩之后判定是按族身份做的，
--    删掉它等于让这两个动作失去归属。它与本脚本清掉的那一行的区别是：
--    'qlzg:category' 底下【一个动作都不剩】（唯一的动作随端点一起删了），
--    'qlzg:review' 底下【有两个活着的动作】。
--    ⚠️ 它在非超管的导航集合里同样进不去（menu_id = NULL），
--    但那不影响任何页面 —— 导航集合是从承载行（menu_id 指向按钮，
--    再沿 system_menu 的 parent 链向上补全）算出来的，前缀行本来就不参与。

-- -------------------------------------------------------------------------------------
-- 第 5 节：跑完之后
-- -------------------------------------------------------------------------------------
-- ⚠️ 跑完不必重启，但**最多要等 5 分钟**：GrantDecisionService#resourceChainCache 带 5 分钟 TTL，
--    而绕过 Service 直接改库不会触发 ResourceChainEvictMessage 的广播驱逐。
--    与脚本 26 同一条注意事项。
--
-- 🔴 本脚本与 QlzgMenuSeedRunner(@Order(8)) 是【两件独立的事】，别把它们当成一条修复：
--    Runner 负责「新装环境把 66 行菜单建出来，并让 20 行 ACTION 承载资源被领养」，
--    本脚本负责「清掉一个已经死了的权限族留下的孤儿」。
--    Runner 建不出 qlzg:category（它的种子里没有这一族），
--    所以本脚本跑完之后，重启多少次都不会再长出这一行。
