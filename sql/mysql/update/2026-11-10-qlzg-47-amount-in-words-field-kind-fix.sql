-- =============================================================================
-- 启凌智估增量脚本 47：amount_in_words 的 field_kind 从 AMOUNT 更正为 TEXT
-- =============================================================================
-- 归属：阶段 3 收尾的未决债（交接文档 §7.2）。与脚本 12 / 14 同一类：**种子笔误更正**。
-- 前置依赖：06（品类五要素种子，第 582-585 行写错了 field_kind）
--
-- -----------------------------------------------------------------------------
-- 🔴 错在哪：field_kind 说的是「存哪一态 + 纸上怎么格式化 + 前端给什么控件」，
--            而这一格的值是**中文大写散文**
-- -----------------------------------------------------------------------------
-- 脚本 06 给 amount_in_words 声明的是 `type='STRING'` + `field_kind='AMOUNT'`。
-- `type` 那一半是诚实的（值是「壹佰叁拾伍万伍仟肆佰元整」这种字串），
-- `field_kind` 那一半把它送进了**数值**通道，于是四个消费方逐个错位：
--
--   ① **前端控件**（QlzgReportFieldServiceImpl:638 → ReportWorkbench.vue:416）
--      view VO 的 kind 取自 **schema**，前端按 `isNumericKind(kind)` 选控件 ⇒
--      这一格渲成 `el-input-number`。而种类下拉框只在 `scope.row.isNew` 时出现，
--      **已存在的行改不了种类** ⇒ 评估师在这一格里**打不进中文**，只能打数字。
--   ② **存哪一态**（expectedStateOf(AMOUNT) → value_num）
--      照 ① 打进去的数字落在 `value_num`，`value_str` 是 NULL。
--   ③ **纸上印什么**（QlzgReportValueFormatter.format:88 按**行上存的** kind 分派）
--      AMOUNT ⇒ `formatNumber(value_num, …)` ⇒ 纸上「总价大写」那一行印的是
--      `1,355,453.68`，不是一串大写汉字。
--   ④ **R07 恒命中**（QlzgRuleFactLoader:616-632）
--      `rendered(...)` 拿到的是 ③ 那个数字串，`QlzgMoneyWords.parseWords` 解析不出来 ⇒
--      `parseOk=false` ⇒ R07（**BLOCK**）永远命中，而 V5 R07 刻意把「解析失败」也算命中
--      （解析不出来的金额没法机审，而它是整份报告里法律效力最强的那个数）。
--
-- 🔴 **合起来是一条死路，不是一条警告**：amount_in_words 在 param_schema 里是
--    `required=true`，R07 是 BLOCK。评估师照着界面填（只能填数字）⇒ R07 恒红 ⇒
--    报告**永远定不了稿**；而界面上没有任何一处能把它改回文本 ⇒ 从 UI 无法自救。
--    全程 HTTP 200、无异常、无日志，报错文案指向 R07 的「大写与小写不一致」，
--    排查方向会跑到「评估师填错了值」上去，而真因是**这一格压根填不进正确的值**。
--
-- 🔴 **库里那 8 行存量数据是对的，错的只有 schema 声明**（实测 2026-11-10）：
--      SELECT field_kind, COUNT(*), SUM(value_str IS NOT NULL), SUM(value_num IS NOT NULL)
--      FROM qlzg_report_field WHERE field_key='amount_in_words' GROUP BY field_kind;
--      → TEXT | 8 | 7 | 0
--    也就是说 `saveFieldValue:213` 的 kind 取自**请求体**（不是 schema）这件事，
--    在过去恰好让这批行绕开了 ①～④ —— 而那不是防线，是运气：
--    任何一次从界面新建/重存这一格都会得到 AMOUNT。§2 因此仍然要跑，
--    为的是**别的环境**（dev / prod 上有人真的从界面存过）。
--
-- -----------------------------------------------------------------------------
-- 🔴 三条被否决的替代方案（写下来是为了不让下一个人重新提一遍）
-- -----------------------------------------------------------------------------
-- ① **改 type='DECIMAL' 让两半自洽** —— 那就等于承认「总价大写」这一格存的是数字，
--    而这一格存在的**唯一理由**就是存那串汉字（数字已经在 total_price 里了）。
--    改了之后 R07 变成「拿数字串去解析成大写」，恒命中，死路照旧。
-- ② **由 total_price 自动生成大写、这一格不用填** —— 方向是对的，但那是**预填机制**，
--    本仓今天没有（实测 QlzgReportServiceImpl 全文只有三处 insert：报告行、版本行、
--    章节树，**没有任何一处 insert 字段行**），归 I4 / I5。
--    🔴 顺带记一条对阶段 5 有用的事实：`QlzgCalcResultServiceImpl:423` 在结果确定时
--    已经用 `QlzgMoneyWords.toWords(finalValue)` 算出了 `final_value_in_words`，
--    所以 R53 能拿到**第四个**独立口径去交叉验证大写金额
--    （amount_in_words / total_price / calc_result.result_value / final_value_in_words）。
--    今天 R07 只比前两个，而**两个都是同一个人手填的**，一起填错就一起过。
-- ③ **回头改脚本 06** —— 🔴 增量脚本只能往前走，这条纪律对种子数据同样适用
--    （脚本 12 头部已开过先例并写明理由），而 06 **已经跑过**。
--
-- -----------------------------------------------------------------------------
-- 🔴 一处要说清的副作用：改成 TEXT 之后，闸 A 不再拦这一格的 AI 源
-- -----------------------------------------------------------------------------
-- 闸 A 的判据是 `!sourceType.mayCarryNumber() && kind.isNumeric()`
-- （QlzgReportFieldServiceImpl:231），而 `isNumeric()` 是 `this != TEXT`。
-- 所以 AMOUNT → TEXT 意味着 `source_type=AI` 写这一格不再被 throw。
-- 🔴 **实测这道防线的削弱是空的**：`QlzgReportFieldSourceTypeEnum.AI` 在
--    src/main/java 里**只有一个读者、零个写者**（读者是 QlzgRuleFactLoader:642
--    给 R15 数「纸上由 AI 生成的数有几处」）。全仓没有任何一条路径会写出
--    `source_type=AI` 的报告字段行，所以今天不存在「AI 编一个大写金额」这件事。
-- ⚠️ 哪天真接上了 AI 填格，这一格要**单独**想一遍：大写金额是散文形状的数字，
--    闸 A 按 kind 分派对它天然失效，得靠 R53 的交叉验证兜（见上面 ② 的第四个口径）。
--
-- 🔴 跑法（本仓纪律，不带这个参数中文会变 mojibake，且可能报 ERROR 1406 Data too long）：
--      mysql --default-character-set=utf8mb4 -h 127.0.0.1 -P 3306 -uroot -p123456 \
--            -D ainb-professional-init < 2026-11-10-qlzg-47-amount-in-words-field-kind-fix.sql
--
-- 🔴 跑完必须重启后端（改了 param_schema 的词汇表，QlzgCategoryServiceImpl 对品类定义有缓存）。
--
-- 🔴 执行序：35 → 36 → 37 → 44 → 45 → 46 → **47** → 38 → 39 → 40 → 41 → 42 → 43
--    ⚠️ 但本脚本**与顺序无关**，可以单独跑：它不追加也不删除 param_schema 的项
--    （自检 4 钉的就是「跑前跑后项数不变」），而 amount_in_words 自脚本 06 起就在。
--    放在 47 只是因为编号要往前走。
--
-- 🔴 为什么用 JSON_SEARCH 动态定位下标、而不是照脚本 14 写死 `$[32]`：
--    实测本地下标确实是 `$[32]`（JSON_LENGTH = 42，即 36/44/45/46 都还没跑），
--    而那三个脚本一律**往数组末尾追加**，跑完是 126 项 —— 追加不移动既有下标，
--    所以 `$[32]` 在两种状态下都对。但「对」依赖的是「没人重排过 items」这个假设，
--    而重排的后果在写死下标的写法下是**改到别的项**（脚本 14 靠 WHERE 闸把它变成空更新，
--    再由自检查值照出来）。动态定位则连这个假设都不需要，代价只是两行 REPLACE。
--
-- ⚠️ 本脚本**不含 DDL**，全是 UPDATE，所以可以整份包进
--    `START TRANSACTION … ROLLBACK` 做 dry-run（脚本 45 因为带 ALTER TABLE
--    必须拆两段，见它的头部注释）。
-- =============================================================================

SET NAMES utf8mb4;

-- 自检 4 要的「跑前项数」，必须在任何 UPDATE 之前取
SET @items_before = (SELECT JSON_LENGTH(param_schema)
                     FROM qlzg_category
                     WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
                     LIMIT 1);

-- -----------------------------------------------------------------------------
-- 1. param_schema：amount_in_words 的 field_kind 改成 TEXT
-- -----------------------------------------------------------------------------
-- 🔴 WHERE 里那两道闸（找得到这个键 + 它现在确实是 AMOUNT）合起来保证幂等：
--    重跑是一次**空更新**，不是报错，也不是把已经对的值再写一遍。
-- 🔴 刻意不动 update_time / updater（照脚本 14 的先例）：这是对**种子笔误**的更正，
--    不是一次业务修改。写上 updater 等于在审计列里谎称「某个用户在某时改过品类配置」。
UPDATE qlzg_category
SET param_schema = JSON_SET(
        param_schema,
        REPLACE(JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'amount_in_words', NULL, '$[*].key')),
                '.key', '.field_kind'),
        'TEXT')
WHERE JSON_SEARCH(param_schema, 'one', 'amount_in_words', NULL, '$[*].key') IS NOT NULL
  AND JSON_UNQUOTE(JSON_EXTRACT(
        param_schema,
        REPLACE(JSON_UNQUOTE(JSON_SEARCH(param_schema, 'one', 'amount_in_words', NULL, '$[*].key')),
                '.key', '.field_kind'))) = 'AMOUNT';

-- -----------------------------------------------------------------------------
-- 2. qlzg_report_field：已经按 AMOUNT 存下来的行，把种类改回 TEXT
-- -----------------------------------------------------------------------------
-- 🔴 为什么不能只改 schema：**两侧是同一个事实的两份拷贝**，只改一侧就得到
--    「schema 说 TEXT、行上说 AMOUNT」的新分叉，而 format() 读的是**行上**那个 ⇒
--    纸上照旧印数字、R07 照旧恒红，看起来「脚本跑了没用」。
-- 🔴 只改 field_kind，**不动四态的值**：真有这样一行，它的值在 value_num 里，
--    改成 TEXT 之后 format() 读 value_str = NULL ⇒ 纸上印 `【缺值】` ⇒
--    R55（BLOCK，阶段 5）拦下定稿，评估师重打一次即可。
--    这是**响的、可恢复的**；留在 AMOUNT 是**恒红且从 UI 无法自救的**。
--    🔴 反过来绝不要试图在 SQL 里把数字转成中文大写 —— 那是 QlzgMoneyWords 的活，
--    在 SQL 里重写一遍等于造出第二份「大写金额」口径，而两者一旦分岔，
--    R07 比的就不再是同一件事。
UPDATE qlzg_report_field
SET field_kind = 'TEXT'
WHERE field_key = 'amount_in_words'
  AND field_kind <> 'TEXT';

-- -----------------------------------------------------------------------------
-- 3. 自检（四条都要肉眼看结果）
-- -----------------------------------------------------------------------------
-- 自检 1：这一项现在的形状。期望 1 行，field_kind = TEXT、type = STRING（type 刻意不动）、
--         required = 1（R07 是 BLOCK，这一格仍然必填）
SELECT jt.item_key, jt.label, jt.type, jt.scope, jt.required, jt.field_kind, jt.unit
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         item_key   VARCHAR(64) PATH '$.key',
         label      VARCHAR(64) PATH '$.label',
         type       VARCHAR(16) PATH '$.type',
         scope      VARCHAR(32) PATH '$.scope',
         -- 🔴 BOOLEAN 而不是 TINYINT：JSON 里这一项是 `true` / `false`，
         --    标量列路径拿到一个布尔值时按声明类型转换，TINYINT 那一档
         --    在本仓的另一份脚本里已经踩过（照脚本 46 自检 1 的口径写）
         required   BOOLEAN     PATH '$.required',
         field_kind VARCHAR(16) PATH '$.field_kind',
         unit       VARCHAR(32) PATH '$.unit'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key = 'amount_in_words';

-- 自检 2a：🔴 把「唯一一处不一致」generalize 成一条可复跑的不变式 ——
--          **全部 REPORT_FIELD 项里，type 是文本/枚举类而 field_kind 是数值档的，一个都不许有**。
--          期望 0 行。
--          判据写成「type ∈ {STRING, ENUM} 且 field_kind ∈ {AMOUNT, RATE, AREA, COUNT}」，
--          🔴 而不是「type <> DECIMAL」：DATE 那一档配 type='DATE' 是自洽的（都走 value_date），
--          把它一起报出来会得到一条**在正确加载上恒红**的自检，
--          而恒红的自检会被下一个人直接删掉，连同它守的那条规则一起。
--          🔴 缺 field_kind 的项（实测 valid_period 就没声明）在这里是 NULL，
--          `NULL IN (…)` 求值成 NULL 而不是 TRUE ⇒ **不算命中**，这是对的：
--          库里那一列是 `NOT NULL DEFAULT 'TEXT'`，不声明就是 TEXT。
SELECT jt.item_key, jt.type, jt.field_kind
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         item_key   VARCHAR(64) PATH '$.key',
         scope      VARCHAR(32) PATH '$.scope',
         type       VARCHAR(16) PATH '$.type',
         field_kind VARCHAR(16) PATH '$.field_kind'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.scope = 'REPORT_FIELD'
  AND jt.type IN ('STRING', 'ENUM')
  AND jt.field_kind IN ('AMOUNT', 'RATE', 'AREA', 'COUNT');

-- 自检 2b：🔴 2a 期望 0 行，而**0 行也可能是「这条查询压根没扫到东西」**
--          （scope 写错、品类码写错、JSON_TABLE 的路径全给 NULL —— 最后这一种
--          是脚本 46 自检 1 那条注释记的坑：标量列路径遇到数组/对象时给 NULL 而不是报错）。
--          所以把 2a 扫过的那批**逐行列出来**，让「0 行」有一个看得见的分母。
--          期望：行数 == 该品类 REPORT_FIELD 项的总数（脚本 46 之前是 **6** 项、之后是 **14** 项，
--          🔴 刻意不钉成一个字面量 —— 本脚本与 46 之间没有依赖关系，两种状态下都要能跑），
--          且 amount_in_words 那一行是 `STRING | TEXT`。
SELECT jt.item_key, jt.label, jt.type, jt.field_kind,
       COUNT(*) OVER () AS report_field_items
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         item_key   VARCHAR(64) PATH '$.key',
         label      VARCHAR(64) PATH '$.label',
         scope      VARCHAR(32) PATH '$.scope',
         type       VARCHAR(16) PATH '$.type',
         field_kind VARCHAR(16) PATH '$.field_kind'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.scope = 'REPORT_FIELD'
ORDER BY jt.item_key;

-- 自检 3：存量行的种类分布与「值落在哪一态」。
--         期望：只有 TEXT 一行，str_filled 与行数一致、num_filled = 0
SELECT field_kind,
       COUNT(*)                     AS rows_total,
       SUM(value_str IS NOT NULL)   AS str_filled,
       SUM(value_num IS NOT NULL)   AS num_filled,
       SUM(value_date IS NOT NULL)  AS date_filled
FROM qlzg_report_field
WHERE field_key = 'amount_in_words'
GROUP BY field_kind;

-- 自检 4：项数不变（本脚本不追加、不删除任何 param_schema 项）。期望 0
--         🔴 刻意**不**钉字面量总数：36 / 44 / 45 / 46 会把它从 42 一路改到 126，
--         钉死一个数就等于给本脚本加一条「必须在某个特定顺序下跑」的隐性依赖，
--         而它本来是与顺序无关的（头部注释已声明）。
SELECT JSON_LENGTH(param_schema) - @items_before AS items_delta
FROM qlzg_category
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
LIMIT 1;
