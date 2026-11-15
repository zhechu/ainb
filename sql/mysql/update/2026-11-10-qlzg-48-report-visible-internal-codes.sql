-- =============================================================================
-- 启凌智估增量脚本 48：给三个机器码标 report_visible = false（内部码不上纸）
-- =============================================================================
-- 归属：阶段 3 收尾的未决债（交接文档 §7.2 / 计划 C 节）。与脚本 47 同一类：
--       **给 param_schema 的既有项补一个成员**，不追加项、不删除项。
-- 前置依赖：**无**（它只改 param_schema 里三个既有项，与 36 / 44 / 45 / 46 追加的项
--           互不相干）。🔴 但它与脚本 35 是**同一个修复的两半**，见下面「二、」。
--
-- -----------------------------------------------------------------------------
-- 一、🔴 错在哪：三个键是**机器读的内部码**，而它们照旧要上纸
-- -----------------------------------------------------------------------------
-- `city_code`（城市）/ `district_code`（区县）/ `area_type`（面积口径）三项都是
-- `scope=SUBJECT_ATTR` + `required=true` + `indexed=true`，而它们的**值**分别是
-- 六位行政区划码（`510100` / `510104`）与内部枚举码（`BUILDING` / `USABLE` / `NET`）。
-- 三项必填是对的 —— 消费方全是机器：
--   · 案例召回第 1 层的 SQL 硬过滤读 `attrs.city_code`
--     （`QlzgCaseMapper.selectRecallCandidates`，索引 `idx_recall_hard`）；
--   · 参数查表的辖区阶梯读 `attrs.district_code`
--     （`QlzgParamServiceImpl:235` → `QlzgParamLookup.regionLadder`；🔴 判据要求
--      **恰好 6 位**，写成「锦江区」不报错，只是静默退化成「只查全国」）；
--   · 比较法算式的面积口径读 `attrs.area_type`
--     （`MarketComparisonMethod.REQUIRED_SUBJECT_ATTRS` 含它）。
-- 而**没有任何一份参照件**在纸上印过「城市：510100」或「面积口径：BUILDING」这一行。
--
-- 🔴 **今天就已经在印了**，不是 2.0 才会有的问题，而且是两条不同的路：
--    ① `city_code` / `district_code` 在 1.0 的章节树里是**孤儿键**（实测 1.0 全树
--       48 个 field_key 里没有这两个），而它们 `required=true` ⇒ 工厂的补位节
--       **S99「其他必要信息」**被强制触发（`QlzgPlatformTemplateFactory:881`
--       `writeFallbackSection`；`:120-123` 的注释写明补位节是「品类漏声明了几个必填
--       字段」这件事的**可见痕迹**）。也就是说**当前已发布的 1.0 平台模板里就有那一章**，
--       内容正是两行只有机器读得懂的编号。
--    ② `area_type` 更直接：1.0 的 **S03 就声明了它**（自检 3 今天返回 1 行），
--       所以「面积口径：BUILDING」是 S03 正文里的一行。
--
-- 🔴 **不跑这个脚本不会报错**，这是它最坏的地方：Java 侧的
--    `QlzgParamSchemaItem#hiddenFromReport()`、闸 B `requiredFieldsFor` 里的守卫、
--    前端 TS 镜像的 `reportVisible?` 都已就位，而库里 42 项**一个都没声明这个键**
--    （实测 `items_declaring_report_visible = 0`）。判据是「**缺键 = 上纸**」，
--    于是漏跑的表现是**产物照出、闸 B 全绿、复核全绿、无任何日志**，
--    只有委托方翻到那一页才看见。
--
-- -----------------------------------------------------------------------------
-- 二、🔴 本脚本只是修复的一半，另一半在脚本 35 里
-- -----------------------------------------------------------------------------
-- `report_visible=false` 的语义是「**不产生必填位**」，**不是**「禁止出现」。
-- 它只掐断两条**自动**路径，而两条共用 `QlzgTemplateGateB.requiredFieldsFor` 一个判据：
--   ① 闸 B 的反向检查 —— 少了这道守卫，「品类必填字段「城市」（city_code）在模板里
--      没有位置」恒红，平台模板永远发不出去；
--   ② 工厂的补位节 S99 —— 少了它，内部码被捞回去，纸上多出一章「其他必要信息」。
-- 而**某节的 `field_keys` 显式声明了这一项时，`writeSection` 照印** —— 那是模板设计者的
-- 明确意图，不该被一个品类级的标志推翻。于是：
--   · 只跑 48、不跑改过的 35 ⇒ `area_type` 仍在 S03 的 field_keys 里 ⇒ 纸上照旧印它；
--   · 只跑 35、不跑 48 ⇒ 三个键成了「必填却没有节声明」的孤儿键 ⇒ S99 把它们**全部**
--     捞回去 ⇒ **比今天更糟**（今天只捞两个）。
-- 🔴 所以两半都要跑。两侧改的是**不同的列**（48 改 `param_schema`、35 改
--    `section_schema`），互不覆盖，**先后无关**；编号排在 48 只是因为编号要往前走。
--
-- -----------------------------------------------------------------------------
-- 三、🔴 为什么是「加一个标志」而不是「把 required 改成 false」
-- -----------------------------------------------------------------------------
-- 把 `required` 翻成 false 看着也能让 S99 不捞它们（`requiredFieldsFor` 第一件事就是
-- 跳过非必填项），但那会**连带松掉标的属性校验**：`QlzgSubjectAttrsProcessor#normalize`
-- 的必填判据读的正是 `mustBePresent()`。松掉之后的表现是「没填辖区码也能存下标的」，
-- 然后**案例召回静默返回 0 条、参数确认页查不到参数**，全程 200、无异常、无日志 ——
-- 排查方向会整个跑到「这个城市没有案例」上去。脚本 35 的纪律 5 当初明确禁止翻
-- `required`，就是这条理由。
-- 🔴 `indexed=true` 同理不能动：参数查表的辖区阶梯读的是 `qlzg_subject_index` 的投影，
--    而 `area_type` 还要进比较法的面积口径。
-- ⇒ 需要一个**只影响报告、不影响校验与投影**的第三个标志，这就是 `report_visible`。
--    自检 1 因此把 `required` 与 `indexed` 一起查出来：期望三个 1，**不是** 0。
--
-- -----------------------------------------------------------------------------
-- 四、🔴 三条被否决的替代方案（写下来是为了不让下一个人重新提一遍）
-- -----------------------------------------------------------------------------
-- ① **把三个键从 S03 摘掉就够了**（= 只做另一半）：见「二、」，S99 会把它们捞回去，
--    而且比今天多捞一个。
-- ② **让 S99 自己跳过机器码**（在工厂里按 key 名字硬编码一份排除清单）：那会是
--    「哪些字段不上纸」这件事的**第三份**拷贝（另两份是 `param_schema` 与
--    `section_schema`），而品类是可配的数据 —— 机构自建品类加一个 `region_code`，
--    工厂不知道要排除它。声明挂在品类上，加品类的人自己就能标。
-- ③ **给这三个键配中文可读的显示值**（把 `510100` 显示成「成都市」）：方向是对的，
--    但那是**码表翻译**（`qlzg_region` 那一类），要改渲染层与前端两处，且 `area_type`
--    的译文还要与报告里已有的「建筑面积」措辞对齐 —— 归 I5 的配置页。
--    🔴 顺带记一条事实：R23 的 `sameValue` **不做同义归一**（只去空白），所以哪天真的把
--    S03 正文渲染成「成都市」而 `attrs` 里仍是 `510100`，**R23（BLOCK）会立刻恒命中**
--    —— 码表翻译必须**两侧同时**做，否则是把一个呈现问题换成一个定不了稿的问题。
--
-- -----------------------------------------------------------------------------
-- 五、⚠️ 一处要说清的副作用：这个标志只管报告，**别拿它去过滤表单**
-- -----------------------------------------------------------------------------
-- 前端 `subjectAttrSchemaOf`（`src/views/qlzg/subject/attrSchema.ts`）的判据是
-- `scope === 'SUBJECT_ATTR' && (factorGroup ?? '').trim() === ''`，**刻意不读**
-- `reportVisible`。把这三个格子从标的表单里藏起来的后果就是「三、」里那一条：
-- 标的存下来了、召回 0 条、参数查不到，全程无报错。TS 镜像的 `reportVisible?`
-- 上已把这条禁令写明。
--
-- -----------------------------------------------------------------------------
-- 六、🔴 写法上的三条硬约束
-- -----------------------------------------------------------------------------
-- ① **`JSON_SET(doc, NULL, val)` 返回 NULL** —— 键名拼错不会报错，而是把**整列**
--    `param_schema` 变成 NULL（42 项一起没了，而这一列没有任何约束会响）。
--    三条 UPDATE 的 `WHERE` 里那句 `@slot_xxx IS NOT NULL` 就是为此存在的，
--    **不要当冗余删掉**；自检 4 再照一次（`param_schema_null_rows` 期望 0）。
--    📌 同一个理由让「挑几条单独跑」也是安全的：变量没赋值时它是 NULL ⇒ 闸门关上 ⇒
--    **空更新**（fail closed），不是改坏。
-- ② **值必须写 `CAST('false' AS JSON)`，不是 SQL 的 `FALSE`**：后者是整数 0，
--    `JSON_TYPE` 得 `INTEGER`（实测 `JSON_TYPE(CAST('false' AS JSON))` = `BOOLEAN`、
--    `JSON_TYPE(CAST(0 AS JSON))` = `INTEGER`）。
--    ⚠️ 这一条**不是**「存 0 就会坏」：Java 侧读的是 `Boolean reportVisible`，
--    Jackson 默认允许标量强转，`0` 会变成 `false`，出参也是 `false`，前端拿到的是
--    布尔值 —— 全链路能跑。真正的两条理由是：
--      · 同一份文档里 `required` / `indexed` 存的都是 JSON 布尔（`true`），
--        存 `0` 会让它成为这份 schema 里**唯一**一个整数形状的标志位；
--      · 🔴 **幂等闸与自检都是照文本 `false` 写的**：存 `0` 之后
--        `JSON_UNQUOTE(JSON_EXTRACT(...))` 得 `'0'`，`<> 'false'` 恒真 ⇒
--        **重跑不再是空更新**，而是每次都「改」一遍（`Rows matched: 1  Changed: 1`）。
--        「重跑是空更新」是脚本 47 立的判据，而它的价值在于**受影响行数本身就是证据**。
-- ③ **刻意不动 `update_time` / `updater`**（照脚本 14 / 47 的先例）：这是对品类
--    **词汇表**的补充声明，不是一次业务修改。写上 updater 等于在审计列里谎称
--    「某个用户在某时改过品类配置」。
--
-- 🔴 跑法（本仓纪律，不带这个参数中文会变 mojibake，且可能报 ERROR 1406 Data too long）：
--      mysql --default-character-set=utf8mb4 -h 127.0.0.1 -P 3306 -uroot -p123456 \
--            -D ainb-professional-init < 2026-11-10-qlzg-48-report-visible-internal-codes.sql
--
-- 🔴 跑完必须重启后端（改了 param_schema 的词汇表，QlzgCategoryServiceImpl 对品类定义有缓存）。
-- 🔴 跑完还必须让平台模板**重新发一版**：补位节 S99 的内容变了，而版本行不可变，
--    所以是发新版、不是改旧版。📌 这一步本来由 `QlzgPlatformTemplatePresetRunner`
--    在下次启动时自己做，而它重发的判据之一是「品类章节树升了版本」（C-5）——
--    **本脚本不改 `schema_version`，所以单跑 48 不会触发重发**。
--    与脚本 35 一起跑就会（35 把版本升到 `RE_MORTGAGE_RES-2.0`）；
--    真要单独跑 48，得在「模板设计」页手工发一版。
--
-- 🔴 执行序：35 → 36 → 37 → 44 → 45 → 46 → 47 → **48** → 38 → 39 → 40 → 41 → 42 → 43
--    ⚠️ 本脚本**与顺序无关**（只改三个既有项的一个成员，不追加也不删除任何项 ——
--    自检 5 钉的就是「跑前跑后项数不变、三个下标不变」）。
--
-- 🔴 为什么用 JSON_SEARCH 动态定位下标（照脚本 47 的先例）：实测本地下标是
--    `$[2]`(area_type) / `$[7]`(city_code) / `$[8]`(district_code)，而 36 / 44 / 45 / 46
--    一律**往数组末尾追加**（42 → 126 项），追加不移动既有下标，所以写死也对。
--    但「对」依赖的是「没人重排过 items」这个假设，而重排的后果在写死下标的写法下是
--    **改到别的项**（脚本 14 靠 WHERE 闸把它变成空更新，再由自检查值照出来）。
--    动态定位连这个假设都不需要。
-- 🔴 `JSON_SET` **保数组序**（数组序是标的表单与详情页的字段顺序，纠正 28），
--    只重排**对象内**的成员序（MySQL 的 json 列本来就按键长再按字节存，无副作用）。
--    自检 5 把三个下标前后各取一次，钉的就是这件事。
--
-- ⚠️ 本脚本**不含 DDL**，全是 UPDATE，所以可以整份包进
--    `START TRANSACTION … ROLLBACK` 做 dry-run（脚本 45 因为带 ALTER TABLE
--    必须拆两段，见它的头部注释）。
-- =============================================================================

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 0. 跑前状态（自检 4 / 5 要拿它与跑后比，必须在任何 UPDATE 之前取）
-- -----------------------------------------------------------------------------
SET @items_before = (SELECT JSON_LENGTH(param_schema)
                     FROM qlzg_category
                     WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
                     LIMIT 1);

-- -----------------------------------------------------------------------------
-- 1. 定位三个项，把 `.key` 换成 `.report_visible` 得到要写的那一格
-- -----------------------------------------------------------------------------
-- 🔴 找不到时 JSON_SEARCH 返回 NULL ⇒ REPLACE(NULL, …) 也是 NULL ⇒ 下面三条 UPDATE
--    的闸门关上 ⇒ 空更新。这是**故意的** fail closed（见「六、①」）。
SET @path_city = (SELECT JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'city_code', NULL, '$[*].key'))
                  FROM qlzg_category
                  WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' LIMIT 1);
SET @path_district = (SELECT JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'district_code', NULL, '$[*].key'))
                      FROM qlzg_category
                      WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' LIMIT 1);
SET @path_area = (SELECT JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'area_type', NULL, '$[*].key'))
                  FROM qlzg_category
                  WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' LIMIT 1);

SET @slot_city     = REPLACE(@path_city,     '.key', '.report_visible');
SET @slot_district = REPLACE(@path_district, '.key', '.report_visible');
SET @slot_area     = REPLACE(@path_area,     '.key', '.report_visible');

-- 自检 5 要的「跑前下标」
SET @idx_city_before     = @path_city;
SET @idx_district_before = @path_district;
SET @idx_area_before     = @path_area;

-- -----------------------------------------------------------------------------
-- 2. 三条 UPDATE（一项一条，各自幂等）
-- -----------------------------------------------------------------------------
-- 🔴 WHERE 里两道闸合起来保证幂等：第一道防 `JSON_SET(doc, NULL, …)` 把整列写成 NULL，
--    第二道让「已经是 false」的重跑变成**空更新**（`Rows matched: 0`）。
UPDATE qlzg_category
SET param_schema = JSON_SET(param_schema, @slot_city, CAST('false' AS JSON))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND @slot_city IS NOT NULL
  AND (JSON_EXTRACT(param_schema, @slot_city) IS NULL
       OR JSON_UNQUOTE(JSON_EXTRACT(param_schema, @slot_city)) <> 'false');

UPDATE qlzg_category
SET param_schema = JSON_SET(param_schema, @slot_district, CAST('false' AS JSON))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND @slot_district IS NOT NULL
  AND (JSON_EXTRACT(param_schema, @slot_district) IS NULL
       OR JSON_UNQUOTE(JSON_EXTRACT(param_schema, @slot_district)) <> 'false');

UPDATE qlzg_category
SET param_schema = JSON_SET(param_schema, @slot_area, CAST('false' AS JSON))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND @slot_area IS NOT NULL
  AND (JSON_EXTRACT(param_schema, @slot_area) IS NULL
       OR JSON_UNQUOTE(JSON_EXTRACT(param_schema, @slot_area)) <> 'false');

-- -----------------------------------------------------------------------------
-- 3. 自检（五条都要肉眼看结果）
-- -----------------------------------------------------------------------------
-- 自检 1：三个项现在的形状。期望 3 行，且
--         report_visible = 0、required = 1、indexed = 1（🔴 后两个是 1 不是 0 ——
--         本脚本**只**让这三项不上纸，一点没松校验与投影，见「三、」）。
--         type / label / scope 逐字不动：STRING / STRING / ENUM、城市 / 区县 / 面积口径。
SELECT jt.item_key, jt.label, jt.type, jt.scope, jt.required, jt.indexed, jt.report_visible
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         item_key       VARCHAR(64) PATH '$.key',
         label          VARCHAR(64) PATH '$.label',
         type           VARCHAR(16) PATH '$.type',
         scope          VARCHAR(32) PATH '$.scope',
         -- 🔴 BOOLEAN 而不是 TINYINT（照脚本 46 / 47 的口径）：JSON 里这一项是
         --    `true` / `false`，标量列路径按声明类型转换
         required       BOOLEAN     PATH '$.required',
         indexed        BOOLEAN     PATH '$.indexed',
         report_visible BOOLEAN     PATH '$.report_visible'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN ('city_code', 'district_code', 'area_type')
ORDER BY jt.item_key;

-- 自检 2a：🔴 把「这三项」generalize 成一条可复跑的不变式 ——
--          **标了 report_visible=false 的项，必须是「必填的、进投影的、非因素的标的属性」**，
--          三种配错的形状一个都不许有。期望 0 行。
--          🔴 三条判据各自防的是**误用**，不是数据损坏，但三种都会让人误解这个标志：
--            · `scope <> 'SUBJECT_ATTR'`：REPORT_FIELD 项的**唯一用途**就是上纸，
--              给它标「不上纸」等于把报告里的一行**静默删掉** —— 正是「缺键 = 上纸」
--              这个默认方向当初要躲开的那一侧（少一段比多一行难发现得多）；
--            · `factor_group` 非空：因素项本来就**不产生必填位**
--              （`requiredFieldsFor` 先跳过它），标了是**空操作**，只会误导读者；
--            · `required` 缺键或为 false：同上，非必填项也不产生必填位，标了是空操作。
--              🔴 而误标它的人以为「这样它就不上纸了」—— **不会**，
--              `writeSection` 照 `field_keys` 印，与这个标志无关。
--          🔴 刻意**没有**把「必须 indexed=true」写进判据：一个被规则直接从 `attrs`
--            读的机器码（不进投影）同样有资格标这个标志，写进去会得到一条将来恒红的自检
--            —— 而恒红的自检会被下一个人直接删掉，连同它守的那条规则一起（风险表 #35）。
SELECT jt.item_key, jt.scope, jt.required, jt.indexed, jt.factor_group, jt.report_visible
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         item_key       VARCHAR(64) PATH '$.key',
         scope          VARCHAR(32) PATH '$.scope',
         required       BOOLEAN     PATH '$.required',
         indexed        BOOLEAN     PATH '$.indexed',
         factor_group   VARCHAR(32) PATH '$.factor_group',
         report_visible BOOLEAN     PATH '$.report_visible'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.report_visible = FALSE
  AND (jt.scope <> 'SUBJECT_ATTR'
       OR jt.factor_group IS NOT NULL
       OR jt.required IS NULL
       OR jt.required = FALSE);

-- 自检 2b：🔴 2a 期望 0 行，而**0 行也可能是「UPDATE 压根没写进去」**
--          （JSON_SEARCH 没找到 ⇒ 闸门关上 ⇒ 空更新，全程无报错）。
--          所以把「声明了这个键的项」**逐行列出来**，给 2a 一个看得见的分母。
--          期望：**恰好 3 行**，全是 `area_type` / `city_code` / `district_code`，
--          且 `declared_as` 一列是 `false`（不是 `0`、不是 NULL）。
--          🔴 用 CHAR 列判「声明了没有」：JSON `false` 经 CHAR 路径得字符串 `'false'`
--             （非 NULL），缺键才是 NULL —— BOOLEAN 列分不开「false」与「缺键」
--             （两者都是 0 / NULL 里的 0），实测确认过这一点。
SELECT jt.item_key, jt.label, jt.scope, jt.required, jt.indexed, jt.declared_as,
       COUNT(*) OVER () AS items_declaring_the_flag
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         item_key    VARCHAR(64) PATH '$.key',
         label       VARCHAR(64) PATH '$.label',
         scope       VARCHAR(32) PATH '$.scope',
         required    BOOLEAN     PATH '$.required',
         indexed     BOOLEAN     PATH '$.indexed',
         declared_as CHAR(8)     PATH '$.report_visible'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.declared_as IS NOT NULL
ORDER BY jt.item_key;

-- 自检 3：🔴 另一半修复（脚本 35）到底跑了没有 —— 有没有哪一节仍然**显式声明**这三个键。
--         期望：`schema_version = RE_MORTGAGE_RES-2.0` 且三个 path 全是 NULL。
--         🔴 今天（1.0 的树）跑它，`area_type_path` 会返回一个非 NULL 的路径
--            （S03 的 field_keys 里有它），那**不是**本脚本的缺陷，是 35 还没跑。
--         ⚠️ 非空结果**本身是合法的**（显式声明胜过这个标志，见「二、」），
--            但对**平台模板**而言它意味着纸上照旧印那一行 —— 所以看到非空就要去跑 35。
--         🔴 用 JSON_SEARCH('all') 而不是遍历 nodes：2.0 的树有**三层**，
--            写死两层 JSON_TABLE 会漏掉孙节点，而漏掉的表现是「自检绿、纸上还有」。
--            JSON_SEARCH 搜整份文档，与深度无关。
SELECT JSON_UNQUOTE(JSON_EXTRACT(section_schema, '$.schema_version'))       AS schema_version,
       JSON_SEARCH(section_schema, 'all', 'city_code')                      AS city_code_path,
       JSON_SEARCH(section_schema, 'all', 'district_code')                  AS district_code_path,
       JSON_SEARCH(section_schema, 'all', 'area_type')                      AS area_type_path
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 4：项数不变 + 整列没被写成 NULL。期望 items_delta = 0、null_rows = 0
--         🔴 `null_rows` 那一条才是本脚本最要命的检查：`JSON_SET(doc, NULL, val)`
--            返回 NULL，所以路径变量为 NULL 而闸门又不在时，42 项会**一次全没**，
--            而 `param_schema` 这一列没有任何约束会响。
--         🔴 刻意**不**钉字面量总数：36 / 44 / 45 / 46 会把它从 42 一路改到 126，
--            钉死一个数就等于给本脚本加一条「必须在某个特定顺序下跑」的隐性依赖，
--            而它本来是与顺序无关的（头部已声明）。
SELECT JSON_LENGTH(param_schema) - @items_before AS items_delta,
       (param_schema IS NULL)                    AS null_rows
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 5：三个项的**下标**没动（数组序 = 标的表单与详情页的字段顺序，纠正 28）。
--         期望三列都是 1。
--         🔴 用 `<=>`（NULL 安全等号）：任一侧为 NULL 时普通 `=` 会得 NULL，
--            看起来与 0 一样是「不相等」，但 NULL 在 `WHERE` / 肉眼里都容易被当成
--            「没查出来」而不是「不一致」。
SELECT (@idx_city_before     <=> JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'city_code',     NULL, '$[*].key'))) AS city_index_unchanged,
       (@idx_district_before <=> JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'district_code', NULL, '$[*].key'))) AS district_index_unchanged,
       (@idx_area_before     <=> JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'area_type',     NULL, '$[*].key'))) AS area_index_unchanged,
       JSON_UNQUOTE(JSON_EXTRACT(param_schema, '$[0].key'))                                                        AS first_key_still_building_area
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';
