-- =============================================================================
-- 启凌智估增量脚本 49：给住宅抵押品类补一个 `remaining_years`（剩余年期）标的属性项，
--                     并把演示标的的那一格填成参照件正文写的 **51.07**
-- =============================================================================
-- 归属：阶段 5（交接文档 §10.3 / §10.4 的 R49）。
--       🔴 它是**脚本 43 的前置**，不是 43 的一部分：R49 的两半判据各读一个
--          `qlzg_subject_index` 行，其中 `cert_end_date` 那一半脚本 36 + 38 已经备齐，
--          而 `remaining_years` 那一半**今天压根没有数据源**。
--
-- 前置依赖（必须按序跑）：
--   2026-11-09-qlzg-36-category-param-schema-factor-items.sql
--        —— `cert_end_date`（`scope=SUBJECT_ATTR, type=DATE, indexed=true`）由它声明；
--           R49 的推算那一半读它，本脚本的断言 1.2 钉它在。
--   2026-11-10-qlzg-38-seed-org-project-subject.sql
--        —— 演示项目 / 标的 / `attrs` 的 42 个键 / `qlzg_subject_index` 的 17 行投影都由它种；
--           本脚本从它种下的行里【读】出 tenant_id / project_id / subject_id / base_date，
--           一个都不重打（照脚本 39 / 41 的口径）。
--   2026-11-10-qlzg-48-report-visible-internal-codes.sql
--        —— 本脚本的断言 1.3 把 `param_schema` 的总项数钉成 **126**，那是 48 跑完的形状
--           （36 的 96 + 44 的 20 + 45/46 的 10，47/48 的 delta 都是 0）。
--
-- 执行序：… → 40 → 41 → 42 → 【49】 → 43
--
-- 🔴 编号为什么是 49 而不是 42.5：增量脚本**只能往前走**，回头改已 dry-run 通过的那一份
--    会制造「表存在、但形状是旧的」这种静默状态（AGENTS.md 里那条纪律，脚本 09 就是这么来的）。
--    43–48 六个号都已经用掉了，所以这一份取 49，**但执行序上它排在 43 之前** ——
--    与 §8.2「执行顺序不等于编号顺序」是同一条纪律的又一次落地。
--
-- 跑法（🔴 必须带 --default-character-set=utf8mb4，本机 mysql 客户端默认送 gbk）：
--   mysql -uroot -p****** --default-character-set=utf8mb4 \
--         -D "ainb-professional-init" < 2026-11-11-qlzg-49-subject-remaining-years.sql
--
-- 跑完**必须重启后端**：`qlzg_category.param_schema` 有跨请求缓存
--    （与脚本 44 / 46 / 47 / 48 同一条），而品类不可用的表现是启动期抛
--    `CATEGORY_SCHEMA_INVALID`，不是「某个属性填不进去」。
--
-- 🔴 本脚本【不】改 `qlzg_review_rule`、【不】改 `section_schema`、【不】建表。
--    所以脚本 35 / 07 / 21 / 22 那些钉规则数与章节树的自检，在本脚本之后逐字成立。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 一、这一项补的是什么缝：R49 的判据需要**两个**剩余年期，今天只有一个能算出来
-- -----------------------------------------------------------------------------
-- R49（BLOCK，脚本 43 灌）判的是：
--     报告正文写的那个剩余年期，与「按证载终止日期推算出来的那一个」，差值不得超过容差。
--
-- 推算那一半平台自己就能算（`QlzgRuleFactLoader#remainingYearsFromCertDate`）：
--     (证载终止日期 − 价值时点) / 365，保留两位，四舍五入。
--     两个输入都已经在库里：`cert_end_date`（脚本 36 声明 + 脚本 38 填 "2076-11-10"）
--     与 `qlzg_project.base_date`（脚本 38 填 2024-10-29）。
--     ⇒ 19005 / 365 = **52.07**，与参照件测算表 `N36` 那一格逐字相同
--        （`N36 = ROUND((N38 − L36) / 365, 2)`，`L36 = 45594`、`N38 = 64599`）。
--
-- 🔴 而**正文写的那一半没有任何数据源**：
--     参照件的结果报告正文写的是 **51.07**（差 1 年，这是参照件自身十几处矛盾里的一处）。
--     那个数在库里既不是 `attrs` 的键、也不是 `param_schema` 的项、更不是任何一张表的列 ——
--     它只是 Word 里的一串字。而 §11.20.4 铁律 1 明写着「规则判定不得落在需要解析的字符串上」，
--     所以不能拿正则去正文里抠它。
--     ⇒ 要判 R49，就必须给它一个**结构化的**落点，那就是本脚本要补的这一项。
--
-- 🔴 不补的后果不是「R49 报错」，是**R49 恒绿**：
--     `subject.remainingYears` 在 env 里是 `null`（loader 刻意放 null 而不是不放键，
--     理由写在 `QlzgRuleFactLoader#remainingYearsFromCertDate` 的注释里），
--     aviator 求成 `nil`，而 R49 的 expr 头一段就是 `subject.remainingYears == nil ||`
--     —— 短路，判通过。全程 200、无异常、无日志，复核工作台上它的名字仍然写着
--     「剩余年期与证载终止日期推算一致」。
--     这正是 §11.9.1 纪律 3 那一栏写的结局：一条恒绿的 BLOCK 比没有这条 BLOCK 更坏，
--     因为没有人会再去逐页对照那两个数。
--
-- -----------------------------------------------------------------------------
-- 二、🔴 三件事必须一起做，单独做任何一件都是坏的（每一件都有实测过的失效形状）
-- -----------------------------------------------------------------------------
-- ① `param_schema` 里声明这一项（`scope=SUBJECT_ATTR`）。
--    🔴 不做这一件的失效形状：`QlzgSubjectAttrsProcessor#normalize` 第 2 步对
--       「入参有、schema 里没有」的键**报错**（`SUBJECT_ATTR_INVALID`），
--       于是②写进 `attrs` 的那个键会让**这个标的从此改不动** ——
--       评估师在界面上改任何一格（哪怕只改朝向）都会撞上
--       「品类 schema 里没有这个属性」。而 ③ 那行投影还在、R49 还判得动，
--       所以前几个月没人会发现，直到有人要改一次标的。
--    🔴 反过来，只做①不做②：`normalize` 对「schema 里有、入参没有」的**选填**项是
--       「整个键省略」（不是写 null），所以标的一样能改；但下一次改标的会走
--       `QlzgSubjectServiceImpl#reproject` → **先 `deleteBySubjectId` 再按 attrs 重投影**
--       ⇒ ③ 那行被删掉且不会重建 ⇒ R49 从此恒绿（见「一、」末段）。
--       🔴 这一条是本脚本最贵的失效形状：它需要「有人在界面上动过一次标的」才发作，
--          而阶段 6 的端到端走查**恰恰要动**。
-- ② `qlzg_subject.attrs` 里补上这个键。理由见①的第二段：`attrs` 是投影的**唯一**事实源。
-- ③ `qlzg_subject_index` 里插那一行投影。
--    🔴 不做这一件：R49 读的是投影（`QlzgSubjectIndexMapper#selectListBySubjectId`），
--       不读 `attrs`。②写了而③没写 ⇒ 界面上看得到「剩余年期 51.07」、规则读到 `nil`、
--       判通过。两侧一个可见一个不可见，是最难自查的一类。
--    🔴 幂等闸走 `uk_subject_attr(subject_id, attr_key)`，**不带 `deleted`**：
--       这张表物理删除（建表注释自己写的），没有 `deleted` 列。
--
-- -----------------------------------------------------------------------------
-- 三、🔴 七个刻意选择的口径（每一个都有失效形状，别「顺手改对」）
-- -----------------------------------------------------------------------------
-- ① `type = DECIMAL`，`scale = 2`，`rounding = HALF_UP`。
--    · DECIMAL 而不是 INT：51.07 带小数，INT 会在 `normalizeInt` 上抛「要的是整数」。
--    · `scale = 2` 与推算那一半**对齐**（`remainingYearsFromCertDate` 也是保留两位）。
--      🔴 不对齐的话 R49 的命中说明会印出「正文 51.07000000 年 / 推算 52.07 年」这种
--         两个不同位数的数，而那句话要跟着报告归档 30 年。
--    · `HALF_UP` 而不是 `HALF_EVEN`：参照件的 `ROUND` 是四舍五入，用银行家舍入的话
--      恰好落在 `.005` 上的那一份会与评估师在 Excel 里核出来的数差一位。
--      与 `QlzgRuleFacts#totalPriceRoundingMismatchCount` 那条同口径。
--    ⚠️ `scale = 2` ≤ `INDEX_NUM_MAX_SCALE`（8），过 `parseParamSchema` 自检第 7 条。
-- ② `required = false`。🔴 这一条有**两个**独立的理由，任一条都足够：
--    · `required = true` 会让**存量的每一个标的**在下次保存时抛 `SUBJECT_ATTR_INVALID`
--      （「必填项没有填」）—— 而这个键是本脚本今天才发明的，存量标的当然都没有。
--    · 🔴 更隐蔽的一条：`required = true` 而**没有任何一节声明它**的话，
--      `QlzgTemplateGateB#requiredFieldsFor` 的差集非空 ⇒
--      `QlzgPlatformTemplateFactory#writeFallbackSection` 触发 ⇒
--      平台模板里凭空多出一章 **S99「其他必要信息」**，内容就是一行「剩余年期」。
--      脚本 48 的「一、①」记的正是这个机制（`city_code` / `district_code` 就是这么上纸的）。
--    ⇒ R49 对「没有这一格」的处置是**判通过**（见「一、」），而不是判缺件 ——
--      缺件由必填字段规则与 R55 各自判，这是 §11.3.1「绝不静默用默认值」的同一条分工。
-- ③ `indexed = true`。🔴 这是**必须**的，不是可选：R49 读的是投影表，
--    `projectsIntoIndex()` 为假的项压根不生成投影行（`QlzgSubjectAttrsProcessor#project`）。
--    写成 `false` 的表现是②③都做了、R49 仍然恒绿，而界面上「剩余年期」照显示。
-- ④ **不给** `factor_group` / `chain_param_key` / `factor_sort`。
--    🔴 写了 `factor_group` 就变成因素项，`normalize` 会对它**报错**
--       （「这一项是可比因素的列定义」），而聚合器会把它收进 `C_k` ⇒
--       评估值偏移且全程无异常（脚本 44 自检 2 记的就是这个形状）。
--    ⇒ 本脚本的自检 2 把这三列逐个打出来钉「全为 NULL」（断言期这一项还不存在，所以只能在写入后钉）。
-- ⑤ `default_strategy = FROM_MATERIAL`，与 `cert_end_date` 同值。
--    剩余年期的出处就是那本不动产权证上的「使用期限」，不是查勘、不是参数库。
--    ⚠️ 这一列是自由文本（`parseParamSchema` 的十条自检里没有它），
--       取值沿用脚本 06 已有的五个之一，不发明第六个。
-- ⑥ **不给** `report_visible`。判据是「缺键 = 上纸」（脚本 48 的口径），
--    而剩余年期**本来就该上纸** —— 参照件正文写着它，标的属性表也该有这一行。
--    🔴 所以这里刻意**不**照脚本 48 那样标 false：48 那三个键是机器码，这一个是给人看的数。
-- ⑦ **不给** `range`。剩余年期没有一条准则写死的上下界（住宅 70 年、商业 40 年、
--    综合 50 年，而本品类是住宅抵押 ⇒ 编一个 70 的上界看着对、实际是把「用地性质」
--    这件另一码的事塞进了一个数值区间）。越界的剩余年期由 R49 自己判 ——
--    它与推算值差得远，那才是该响的地方。
--
-- -----------------------------------------------------------------------------
-- 四、🔴 值为什么是 51.07 而不是 52.07：这一格**必须**与推算值差 1 年
-- -----------------------------------------------------------------------------
-- 参照件的结果报告正文写 51.07，测算表 `N36` 算出来 52.07，**两者矛盾**。
-- 本脚本照抄正文的那一个（51.07），理由不是「正文优先」，而是**为了让 R49 可验**：
--   · `abs(52.07 − 51.07) = 1.0`，而 R49 的 `p.toleranceYears = 1.0`，`1.0 <= 1.0` ⇒ **恰好通过**。
--     所以种子数据上 R49 是绿的，而它绿得**有据**：这一格是真的比过了、差值真的在容差内。
--   · 🔴 若填 52.07（与推算值相同），R49 就变成一条**从未被真正判过**的规则 ——
--     差值恒为 0，容差是 1.0 还是 0.001 都无所谓，`p.toleranceYears` 这个参数
--     在种子数据上没有任何可观察的作用。而 §10.8 要求每条新规则做一次反向变异：
--     「把容差改到 0.5 → 确认命中 → 改回来」这个动作，只有在两个数**真的差 1 年**时才有意义。
--   · 📌 这一格同时是阶段 6 的一条**证据**：报告正文写 51.07、测算表算 52.07，
--     两者并存且都通过 —— 这正是参照件的原始形状，而 R49 是**唯一**看见它的那道闸。
-- 🔴 但「恰好通过」是有前提的：aviator 那一路必须走**十进制精确算术**。
--    实测（aviator 5.3.3 字节码）：`math.abs` 对 `BigDecimal` 返回 `AviatorDecimal`
--    （`BigDecimal.abs(MathContext)`），而 `AviatorDecimal#innerCompare` 只在
--    **对手是 Double** 时才退化成 `Double.compare`，否则走 `BigDecimal.compareTo`。
--    `p.toleranceYears` 由 `QlzgRuleExprParams#prefixed` 从 `Double 1.0` 收成 `BigDecimal("1.0")`
--    ⇒ 两侧都是 Decimal ⇒ 精确比较 ⇒ `1.00000000.compareTo(1.0) = 0` ⇒ 通过。
--    🔴 若哪天 `prefixed` 那道收束被去掉，`52.07 − 51.07` 走 double 会得到
--       `1.0000000000000036` 这类值 ⇒ 一条 BLOCK 在演示数据上**恒红**，
--       而红的理由是「差值超出容差 1.0000000000000036 年」。钉住这件事的是
--       `QlzgRuleExprSandboxTest#paramValuesDoNotRenderInScientificNotation` 一族。
--
-- -----------------------------------------------------------------------------
-- 五、写法上的硬约束（逐条都在前面的脚本上栽过）
-- -----------------------------------------------------------------------------
-- ① 🔴 `--default-character-set=utf8mb4`：不带的话本机客户端送 gbk，中文整个变 mojibake
--    （实测 2026-11-02，不是「中文完好只有 emoji 变问号」）。自检 6 把 label 打出来给眼睛看。
-- ② 🔴 断言用 `CREATE TEMPORARY TABLE … (v BIGINT NOT NULL)` + `INSERT … VALUES(IF(cond,1,NULL))`
--    ⇒ 假则 ERROR 1048 中止，未提交的事务在断连时回滚。**fail-closed**，不是「打一行警告」。
-- ③ 🔴 每条断言把**分母**折进同一个谓词、一行插入 —— 两行插入 + 两个标量子查询会撞
--    ERROR 1137（一个 TEMPORARY 表在一条语句里只能出现一次）。
-- ④ 🔴 绝不 UPSERT / 绝不 ODKU：重跑时**完全不动**已存在的行。
--    `attrs` 可能已被人在界面上改过（阶段 6 的走查就要改），
--    ODKU 会把改动打回种子值，而审计链上看不出发生过这件事（脚本 38 第四节同一条理由）。
-- ⑤ 🔴 `qlzg_subject_index.tenant_id` 没有 DB 默认值，必须显式给。
--    这张表**不被租户拦截器保护**（不继承 `TenantBaseDO`），漏写就是跨租户可见。
-- ⑥ 🔴 COMMENT / 字面量里不写 emoji：MySQL 8 的 `information_schema.COLUMNS.COLUMN_COMMENT`
--    是 utf8mb3，4 字节字符一律存成 `?`，且与客户端字符集无关、不可修。本脚本不建表，
--    但 JSON 里的 `label` 是**数据**（存得下），仍然按纪律只用纯中文。
-- ⑦ 🔴 入库前扫描（阶段 6 步骤 2 的铁律）：本脚本新写的字面量只有 `剩余年期` / `年` /
--    一个数字与一处品类码，不含任何姓名、证件号、地址 —— 自检 8 仍然跑一遍机器化兜底，
--    因为 `attrs` 是**整列读出再 JSON_SET 写回**的，上游若漏了一个真名，本脚本会把它原样带回去。
-- ⑧ 🔴 开头那句 `SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;` 是**承重**的，不是装饰。
--    实测（2026-11-11，本机 MySQL 8）：只给 `--default-character-set=utf8mb4` 而不给 COLLATE，
--    连接默认排序规则是 `utf8mb4_0900_ai_ci`，而 `qlzg_project.project_no` 等列是
--    `utf8mb4_unicode_ci` ⇒ 变量块那一句 `WHERE p.project_no = @project_no` 当场
--    **ERROR 1267 (HY000): Illegal mix of collations**。
--    🔴 好消息是它**响**（不是静默取不到行）；坏消息是那句报错指着「排序规则」，
--       而操作者会以为是数据库被谁改过 —— 实际是脚本被**截着跑**了（只复制了变量块）。
--    ⇒ 要单独验证某一段，把 `SET NAMES` 那句一起复制过去。
-- ⑨ 🔴 `JSON_TABLE` 的第一个参数**不接受标量子查询**，只接受列 / 字面量 / 用户变量。
--    实测（本机 MySQL 8，2026-11-11）：
--      `JSON_TABLE(JSON_KEYS((SELECT s.attrs FROM qlzg_subject s WHERE s.id=24)), '$[*]' COLUMNS (…))`
--      ⇒ **ERROR 1210 (HY000): Incorrect arguments to JSON_TABLE**；
--    而同形状改成先 `SET @aj = (SELECT …)`、再 `JSON_TABLE(JSON_KEYS(@aj), …)` ⇒ 正常返回 0 / 42。
--    🔴 这句报错**不指方向**：那个参数确实是合法 JSON（`JSON_KEYS(...)` 单独 SELECT 出来
--       是一串 42 个键的数组），照它去查「是不是 attrs 为 NULL」会一路查到脚本 38 上去。
--    ⇒ §0b 把 attrs 读进 `@attrs_json` / `@attrs_json_after`，两处 JSON_TABLE 都吃变量。
--    ⚠️ 顺带：MySQL 的 JSON 路径**不支持前缀通配**（`'$.factor_*'` ⇒ ERROR 3143
--       Invalid JSON path expression），要数「以 factor_ 开头的键」只能走 JSON_KEYS + LIKE。
-- -----------------------------------------------------------------------------

SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

START TRANSACTION;

-- =============================================================================
-- 0. 跑前状态（信息性，不做判断）
--
--    🔴 刻意不数 qlzg_subject_index：脚本 03 没跑的话那张表不存在，数它会当场
--       ERROR 1146，而那句报错不会告诉操作者「你漏跑了 03」。
--       表存在性由断言 1.1 用 information_schema 判。
-- =============================================================================
SELECT
    (SELECT COUNT(*) FROM `qlzg_project` WHERE `project_no` = 'PJ202410290001'
                                            AND `deleted` = b'0')              AS `演示项目_在否`,
    (SELECT COUNT(*) FROM `qlzg_category`
      WHERE `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
        AND `deleted` = b'0')                                                  AS `住宅抵押品类_在否`,
    (SELECT JSON_LENGTH(`param_schema`) FROM `qlzg_category`
      WHERE `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
        AND `deleted` = b'0')                                                  AS `param_schema_项数_跑前126_重跑127`,
    (SELECT COUNT(*) FROM `information_schema`.`TABLES`
      WHERE `TABLE_SCHEMA` = DATABASE()
        AND `TABLE_NAME` = 'qlzg_subject_index')                               AS `属性投影表_在否`;

-- =============================================================================
-- 0b. 变量块：全部从脚本 38 建的行里【读】出来，一个都不重打
--
--     🔴 重打一遍的话，脚本 38 改任何一个值，这里就静默失配 ——
--        而失配的表现是「投影行的 tenant_id / category_code 与标的不一致」，
--        那两个冗余列是给召回与规则省 join 用的，错了不会报错，只会读到别的品类的词表。
-- =============================================================================
SET @project_no    = 'PJ202410290001';
SET @category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';
SET @attr_key      = 'remaining_years';
SET @attr_label    = '剩余年期';
SET @attr_unit     = '年';

-- 🔴 这一格是本脚本唯一的业务字面量，出处见「四、」：参照件**正文**写的那一个（51.07），
--    不是测算表算出来的那一个（52.07）。
-- ⚠️ 刻意写成**裸十进制字面量**而不是 `CAST(… AS DECIMAL(24,8))`：
--    MySQL 会把它推断成 DECIMAL(4,2)，于是
--    · `JSON_SET` 收到的是 DECIMAL ⇒ 落进 attrs 是 JSON **数字** `51.07`
--      （若是 VARCHAR 会落成 JSON **字符串** `"51.07"`，而 `normalizeDecimal` 对字符串
--       走的是另一条解析路径，两条路径的坏法不同）；
--    · 插进 `attr_value_num`（decimal(24,8)）⇒ 存成 `51.07000000`，
--      与 `reproject` 走 `normalizeDecimal(value, scale=2, HALF_UP)` 之后的形状数值相等。
SET @remaining_years = 51.07;

SELECT `p`.`tenant_id`, `p`.`category_code`, `p`.`base_date`, `p`.`id`
  INTO @tenant_id, @proj_category_code, @base_date, @project_id
  FROM `qlzg_project` `p`
 WHERE `p`.`project_no` = @project_no
   AND `p`.`deleted` = b'0'
 ORDER BY `p`.`id` LIMIT 1;

SELECT `s`.`id`,
       CAST(JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.cert_end_date')) AS DATE),
       CAST(JSON_EXTRACT(`s`.`attrs`, '$.built_year') AS SIGNED),
       JSON_LENGTH(`s`.`attrs`)
  INTO @subject_id, @cert_end_date, @subj_built_year, @attrs_key_count_before
  FROM `qlzg_subject` `s`
 WHERE `s`.`project_id` = @project_id
   AND `s`.`deleted` = b'0'
 ORDER BY `s`.`sort` ASC, `s`.`id` ASC LIMIT 1;

SET @category_id = (SELECT `c`.`id` FROM `qlzg_category` `c`
                     WHERE `c`.`category_code` = @category_code AND `c`.`deleted` = b'0'
                     ORDER BY `c`.`id` LIMIT 1);

-- 🔴 `attrs` **整列**读进一个变量，后面两处 JSON_TABLE 都用它。
--    实测（本机 MySQL 8，2026-11-11）：`JSON_TABLE(JSON_KEYS((SELECT … )), '$[*]' …)`
--    直接 **ERROR 1210 (HY000): Incorrect arguments to JSON_TABLE** ——
--    JSON_TABLE 的第一个参数**不接受标量子查询**，而换成同形状的用户变量就正常返回。
--    🔴 这句报错完全不指方向：它说的是「参数不对」，而那个参数确实是合法 JSON。
--       照它去查「JSON_KEYS 是不是返回了 NULL」会一路查到 `attrs` 为空上去。
SET @attrs_json = (SELECT `s`.`attrs` FROM `qlzg_subject` `s` WHERE `s`.`id` = @subject_id);
SET @factor_keys_in_attrs = (SELECT COUNT(*)
                              FROM JSON_TABLE(JSON_KEYS(@attrs_json), '$[*]'
                                    COLUMNS (`k` VARCHAR(64) PATH '$')) `x`
                              WHERE `x`.`k` LIKE 'factor\_%');

SET @items_before = (SELECT JSON_LENGTH(`c`.`param_schema`) FROM `qlzg_category` `c`
                      WHERE `c`.`id` = @category_id);
SET @indexed_before = (SELECT COUNT(*) FROM `qlzg_category` `c`
                        CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
                            `ix` BOOLEAN PATH '$.indexed')) `jt`
                        WHERE `c`.`id` = @category_id AND `jt`.`ix`);
SET @subject_attr_before = (SELECT COUNT(*) FROM `qlzg_category` `c`
                             CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
                                 `sc` VARCHAR(32) PATH '$.scope')) `jt`
                             WHERE `c`.`id` = @category_id AND `jt`.`sc` = 'SUBJECT_ATTR');
SET @index_rows_before = (SELECT COUNT(*) FROM `qlzg_subject_index`
                           WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id);
SET @already_declared = (SELECT COUNT(*) FROM `qlzg_category` `c`
                          CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
                              `k` VARCHAR(64) PATH '$.key')) `jt`
                          WHERE `c`.`id` = @category_id AND `jt`.`k` = @attr_key);
SET @already_in_attrs = IF(JSON_CONTAINS_PATH(
        (SELECT `s`.`attrs` FROM `qlzg_subject` `s` WHERE `s`.`id` = @subject_id),
        'one', CONCAT('$.', @attr_key)), 1, 0);
SET @already_projected = (SELECT COUNT(*) FROM `qlzg_subject_index`
                           WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id
                             AND `attr_key` = @attr_key);

-- =============================================================================
-- 0c. 读出来的事实（信息性）—— 🔴 这一段是「变量块真的读到东西了吗」的可见分母
-- =============================================================================
SELECT
    @tenant_id                AS `租户`,
    @project_id               AS `项目`,
    @subject_id               AS `标的`,
    @category_id              AS `品类行`,
    @proj_category_code       AS `项目上的品类码`,
    @base_date                AS `价值时点_应2024_10_29`,
    @cert_end_date            AS `证载终止日期_应2076_11_10`,
    DATEDIFF(@cert_end_date, @base_date)                        AS `相差天数_应19005`,
    ROUND(DATEDIFF(@cert_end_date, @base_date) / 365, 2)        AS `推算剩余年期_应52_07`,
    @remaining_years                                            AS `本脚本要填的_应51_07`,
    ROUND(ABS(@remaining_years
              - ROUND(DATEDIFF(@cert_end_date, @base_date) / 365, 2)), 2)
                                                                AS `差值_应1_00`,
    @items_before           AS `param_schema_项数_跑前`,
    @indexed_before         AS `indexed_true_跑前`,
    @subject_attr_before    AS `SUBJECT_ATTR项_跑前`,
    @attrs_key_count_before AS `attrs_键数_跑前`,
    @index_rows_before      AS `投影行_跑前`,
    @already_declared       AS `已声明_将跳过`,
    @already_in_attrs       AS `attrs已有_将跳过`,
    @already_projected      AS `投影已有_将跳过`,
    '49_0c_读出来的事实'     AS `自检`;
-- 期望：租户 1；项目 / 标的 / 品类行都非 NULL；项目上的品类码 = REAL_ESTATE_MORTGAGE_RESIDENTIAL；
--       相差天数 **19005**；推算剩余年期 **52.07**；差值 **1.00**（= R49 的容差，恰好通过）；
--       param_schema_项数_跑前 **126**；indexed_true_跑前 **17**；SUBJECT_ATTR项_跑前 **98**；
--       attrs_键数_跑前 **42**；投影行_跑前 **17**；三个「将跳过」都是 **0**
-- 🔴 `推算剩余年期` 与 `差值` 两列是**本脚本与 R49 之间唯一的一条交叉验证**：
--    它们用 SQL 把 Java 侧 `remainingYearsFromCertDate` 那个算式重算了一遍
--    （`ChronoUnit.DAYS.between` ≡ `DATEDIFF`，`divide(365, 2, HALF_UP)` ≡ `ROUND(x/365, 2)`）。
--    对不上就是两侧之一被改过 —— 而 R49 是一条 BLOCK，它的绿必须能被人复算出来。
-- 🔴 三个「将跳过」非 0 说明本脚本已经跑过（或有人手工加过）。**那不是错误**，
--    §7 的三道闸会各自跳过，重跑插 0 行 —— 这正是 §9.7 第 7 条要的幂等验收。

-- =============================================================================
-- 1. 前置断言（假则 ERROR 1048 中止，未提交的事务在断连时回滚）
-- =============================================================================

-- 1.1 脚本 03 / 38 跑过：投影表的十列形状对、演示项目与标的都读到了
--     🔴 单查表名不够：`tenant_id` 若被谁改成可空，⑤ 那条「必须显式给」就失去意义，
--        而漏填的表现是**插进去一行 tenant_id = 0 的投影**，全租户可见，且不报错。
CREATE TEMPORARY TABLE `_assert_49_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_49_shape`
SELECT IF((SELECT COUNT(*) FROM `information_schema`.`TABLES`
            WHERE `TABLE_SCHEMA` = DATABASE()
              AND `TABLE_NAME` = 'qlzg_subject_index') = 1
          AND (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                WHERE `TABLE_SCHEMA` = DATABASE()
                  AND `TABLE_NAME` = 'qlzg_subject_index'
                  AND `COLUMN_NAME` IN ('subject_id','project_id','category_code','attr_key',
                                        'attr_value_str','attr_value_num','attr_value_date',
                                        'tenant_id','create_time')) = 9
          AND (SELECT `IS_NULLABLE` FROM `information_schema`.`COLUMNS`
                WHERE `TABLE_SCHEMA` = DATABASE()
                  AND `TABLE_NAME` = 'qlzg_subject_index'
                  AND `COLUMN_NAME` = 'tenant_id') = 'NO'
          AND (SELECT COUNT(*) FROM `information_schema`.`STATISTICS`
                WHERE `TABLE_SCHEMA` = DATABASE()
                  AND `INDEX_NAME` = 'uk_subject_attr'
                  AND `TABLE_NAME` = 'qlzg_subject_index') = 2
          AND @project_id IS NOT NULL AND @subject_id IS NOT NULL
          AND @tenant_id IS NOT NULL AND @category_id IS NOT NULL,
          1, NULL);
DROP TEMPORARY TABLE `_assert_49_shape`;

-- 1.2 脚本 36 跑过：cert_end_date 已声明，且形状正是 R49 推算那一半要的那个
--     🔴 这一条断的是**四件事同时成立**，少一件 R49 就只剩一半判据：
--        `scope=SUBJECT_ATTR`（否则不进标的属性）、`type=DATE`（否则落不进 attr_value_date）、
--        `indexed=true`（否则不生成投影行）、且**投影行真的在**（否则 loader 读到 null）。
--     🔴 最后那一件是本条的重点：脚本 36 只声明、脚本 38 才投影，
--        而 38 的投影闸是 **subject 级**（`COUNT(*) = 0` 才插）——
--        所以「36 跑了、38 在 36 之前跑过」这个顺序错误会让声明在而投影不在，
--        表现是 R49 恒绿（`remainingYearsFromCertDate` 为 null ⇒ 短路）。
CREATE TEMPORARY TABLE `_assert_49_cert_end_date` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_49_cert_end_date`
SELECT IF((SELECT COUNT(*) FROM `qlzg_category` `c`
            CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
                `k`  VARCHAR(64) PATH '$.key',
                `sc` VARCHAR(32) PATH '$.scope',
                `ty` VARCHAR(16) PATH '$.type',
                `ix` CHAR(8)     PATH '$.indexed')) `jt`
            WHERE `c`.`id` = @category_id AND `jt`.`k` = 'cert_end_date'
              AND `jt`.`sc` = 'SUBJECT_ATTR' AND `jt`.`ty` = 'DATE'
              AND `jt`.`ix` = 'true') = 1
          AND @cert_end_date IS NOT NULL AND @base_date IS NOT NULL
          AND @cert_end_date > @base_date
          AND (SELECT COUNT(*) FROM `qlzg_subject_index`
                WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id
                  AND `attr_key` = 'cert_end_date'
                  AND `attr_value_date` = @cert_end_date) = 1,
          1, NULL);
DROP TEMPORARY TABLE `_assert_49_cert_end_date`;

-- 1.3 库处在**跑前**或**跑后**这两个状态之一，且五个计数**同进退**
--     🔴 这一条钉的是整条脚本链：跑前 126 = 36 的 96 + 44 的 20 + 45/46 的 10，
--        47 / 48 的 delta 都是 0（它们各自的自检 4 钉的就是这件事）。
--        少跑任何一个，这里就响 —— 而少跑 46 的表现本来是「测算方法适用性那几个字段填不进去」，
--        与本脚本毫无关系，没人会往那条链上去想。
--     🔴 **同进退**才是本条的重点，它顺手把「二、」那三件事的**半拉子状态**变成了响的失败：
--        126 项 + 18 行投影 = 有人手工插了投影行而没声明 schema
--        （⇒ 下一次界面改标的会被 `normalize` 拒）；
--        127 项 + 42 个 attrs 键 = 声明了而 attrs 没补
--        （⇒ 下一次 `reproject` 会把投影行删掉不重建 ⇒ R49 从此恒绿）。
--        两种都不报错、都要几个月后才发作，而它们在这里当场 ERROR 1048。
--     ⚠️ 写成 `IN (跑前, 跑后)` 而不是只认跑前，是为了让**重跑**能过（§9.7 第 7 条的幂等验收）。
CREATE TEMPORARY TABLE `_assert_49_chain` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_49_chain`
SELECT IF(
          -- 跑前状态：五个计数都是脚本 48 之后、本脚本之前的形状
             (@items_before = 126 AND @indexed_before = 17 AND @subject_attr_before = 98
              AND @attrs_key_count_before = 42 AND @index_rows_before = 17
              AND @already_declared = 0 AND @already_in_attrs = 0 AND @already_projected = 0)
          -- 跑后状态：五个计数各 +1，且三个「已有」标志一起翻成 1
          OR (@items_before = 127 AND @indexed_before = 18 AND @subject_attr_before = 99
              AND @attrs_key_count_before = 43 AND @index_rows_before = 18
              AND @already_declared = 1 AND @already_in_attrs = 1 AND @already_projected = 1),
          1, NULL);
DROP TEMPORARY TABLE `_assert_49_chain`;

-- 1.4 本脚本要写的这一项**不与既有项撞键**，且不是因素项
--     🔴 key 长度 ≤ 64：`qlzg_subject_index.attr_key` 就是 varchar(64)，
--        超长在 MySQL 严格模式下是 ERROR 1406 而不是截断 —— 但那是**投影插入**那一刻才响，
--        而 schema 那一步（JSON 里）压根不受列宽约束。提前判，让报错落在本脚本的第一条断言上。
--     🔴 顺带断言 attrs 里那 42 个键**没有一个 factor_***（脚本 38 第三节⑧的承诺）：
--        本脚本要整列读出 attrs 再 JSON_SET 写回，若上游已经混进了因素值，
--        写回会把它们**原样保留**，而它们会进归档指纹（`CalcContext#canonicalInputParts`）。
--     ⚠️ 这一条**不含** `@already_declared = 0`（那半句在 1.3 里，且要同进退地判）：
--        放在这里的话重跑必响，而重跑是 §9.7 第 7 条要求的验收动作。
CREATE TEMPORARY TABLE `_assert_49_no_key_clash` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_49_no_key_clash`
SELECT IF(CHAR_LENGTH(@attr_key) <= 64 AND @factor_keys_in_attrs = 0, 1, NULL);
DROP TEMPORARY TABLE `_assert_49_no_key_clash`;

-- 1.5 🔴 脚本 43 **不能跑在本脚本前面**：判据是「R49 已在库里、而数据源还不在」这个**组合**
--     反过来跑（43 先、49 后）的后果是：43 灌进去的 R49 在**第一次复核**时读到
--     `subject.remainingYears == nil` 而判通过，而那一次复核的结果会被写进
--     `qlzg_review_run` 并归档 —— 一份「R49 通过」的记录，实际上是「R49 没有判过」。
--     补跑 49 之后新的一次复核才会真判，但那条已经归档的通过记录**不会被追溯**。
--     ⚠️ 所以判据刻意**不是**「R49 不该存在」：两条都跑完之后顺序已经无从分辨、也无需分辨
--        （数据在，R49 就判得动），而写成「R49 不该存在」会让本脚本在 43 之后重跑必响，
--        与 §9.7 第 7 条打架。
--     ⚠️ 数规则行用 `rule_code`，**不带 `deleted = 0`**：`uk_rule_code` 是全局唯一索引，
--        软删行照样占号（脚本 38 / §10.6 同一条理由）。
CREATE TEMPORARY TABLE `_assert_49_not_after_43` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_49_not_after_43`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule` WHERE `rule_code` = 'R49') = 0
          OR @already_declared = 1,
          1, NULL);
DROP TEMPORARY TABLE `_assert_49_not_after_43`;

-- =============================================================================
-- 2. ① param_schema：在**数组末尾**追加一项
-- =============================================================================
-- 🔴 用 JSON_MERGE_PRESERVE + JSON_ARRAY，与脚本 36 / 44 / 45 / 46 逐字同一个手法。
-- 🔴 追加在末尾是**安全**的：`param_schema` 的数组序碰不到归档指纹
--    （§6.6：`CalcContext#canonicalInputParts` 收的是 `subjectAttrs`，不是 schema），
--    而消费方一律按 `key` 查（`indexParamByKey` / `getParamSchemaItems`），不按数组序。
--    ⇒ 插在中间也不会坏，但插在末尾能让「最后 N 项」那类自检继续成立
--       （脚本 44 自检 3 用的正是 `ord > JSON_LENGTH(param_schema) - 20`）。
-- 🔴 幂等闸：`JSON_SEARCH(param_schema,'one','remaining_years',NULL,'$[*].key') IS NULL`。
--    与脚本 36 那条 cert_end_date 的闸逐字同形。
UPDATE `qlzg_category`
   SET `param_schema` = JSON_MERGE_PRESERVE(`param_schema`, JSON_ARRAY(
         JSON_OBJECT('key', @attr_key, 'label', @attr_label, 'type', 'DECIMAL',
                     'unit', @attr_unit, 'scope', 'SUBJECT_ATTR',
                     'required', false, 'indexed', true,
                     'scale', 2, 'rounding', 'HALF_UP',
                     'default_strategy', 'FROM_MATERIAL',
                     'clause_ref', '《资产评估执业准则——不动产》第十四条')
       )),
       `updater` = '1', `update_time` = NOW()
 WHERE `id` = @category_id
   AND JSON_SEARCH(`param_schema`, 'one', @attr_key, NULL, '$[*].key') IS NULL;

SET @schema_updated = ROW_COUNT();

-- =============================================================================
-- 3. ② attrs：给演示标的补上这一格
-- =============================================================================
-- 🔴 JSON_SET 而不是整列重写：整列重写会把**别人改过的**那 41 格打回种子值，
--    而 attrs 是标的的唯一事实源，投影、召回硬过滤、参数辖区阶梯、归档指纹全读它。
-- 🔴 幂等闸用 JSON_CONTAINS_PATH：**已有这个键就一个字都不动**。
--    这一条与 §9.7 第 7 条的「真·空更新」是同一件事 —— 若已有值（比如阶段 6 的走查里
--    评估师在界面上填了 51.5），本脚本不该把它改回 51.07。
-- ⚠️ MySQL 的 json 列会把数字存成 double，读回来是 `Double 51.07`；
--    `normalizeDecimal` 用 `BigDecimal.valueOf(double)`（走 `Double.toString`，最短十进制表示）
--    再 `setScale(2, HALF_UP)` ⇒ 落回 `51.07`，与③那行的 `51.07000000` 数值相等。
--    🔴 这也是③**必须**单独写一次的理由：投影列是 `decimal(24,8)`，不经过 double。
UPDATE `qlzg_subject`
   SET `attrs` = JSON_SET(`attrs`, CONCAT('$.', @attr_key), @remaining_years),
       `updater` = '1', `update_time` = NOW()
 WHERE `id` = @subject_id
   AND `deleted` = b'0'
   AND @already_in_attrs = 0;

SET @attrs_updated = ROW_COUNT();

-- 🔴 重读一次 attrs：自检 3 要看的是**写入后**的键数，而 @attrs_json 是 §0b 读的**写入前**那一份。
--    复用旧变量的话自检 3 会打出 42 而不是 43，看起来像「JSON_SET 没生效」，
--    而实际上生效了 —— 一条恒红的自检会被下一个人直接删掉，连同它守的那条规则一起。
SET @attrs_json_after = (SELECT `s`.`attrs` FROM `qlzg_subject` `s` WHERE `s`.`id` = @subject_id);

-- =============================================================================
-- 4. ③ qlzg_subject_index：插那一行投影
-- =============================================================================
-- 🔴 三个冗余列（project_id / category_code / tenant_id）**从读出来的变量取**，
--    不从 `qlzg_subject` 重新 join：`reproject` 就是这么写的
--    （`QlzgSubjectServiceImpl:264-271`），本脚本要与它产出**逐字相同**的行，
--    否则「界面上改一次标的」之后这一行的形状会变，而 R49 读的是它。
-- 🔴 `attr_value_num` 是唯一有值的一列，另两列留 NULL —— `fillValue` 对 DECIMAL
--    只 set 这一列。写成三列都有值的话，`QlzgSubjectServiceImpl` 下次重投影会产出
--    只有一列的行，两次形状不同（而自检 3 钉的是「三个值全空的行数 = 0」，
--    多值它压根不查）。
-- 🔴 幂等闸走自然键 `uk_subject_attr(subject_id, attr_key)`，**不带 deleted**（本表物理删除）。
INSERT INTO `qlzg_subject_index`
    (`subject_id`, `project_id`, `category_code`, `attr_key`,
     `attr_value_str`, `attr_value_num`, `attr_value_date`, `tenant_id`, `create_time`)
SELECT @subject_id, @project_id, @proj_category_code, @attr_key,
       NULL, @remaining_years, NULL, @tenant_id, NOW()
  FROM DUAL
 WHERE @already_projected = 0
   AND NOT EXISTS (SELECT 1 FROM `qlzg_subject_index` `i`
                    WHERE `i`.`subject_id` = @subject_id
                      AND `i`.`attr_key`  = @attr_key);

SET @index_inserted = ROW_COUNT();

-- 🔴 三道闸各自的行数（幂等验收要看的就是这三个数）
SELECT @schema_updated  AS `schema_更新行数_首次1_重跑0`,
       @attrs_updated   AS `attrs_更新行数_首次1_重跑0`,
       @index_inserted  AS `投影_插入行数_首次1_重跑0`,
       '49_4_写入行数'   AS `自检`;

-- =============================================================================
-- 5. 自检（八条都要肉眼看结果；本脚本只能证明**文件**是对的，证明不了**库**是对的）
-- =============================================================================

-- 自检 1：项数 126 → 127，indexed 17 → 18，SUBJECT_ATTR 98 → 99，
--         而**因素项数、required 计数两个都不变**。
--         🔴 后两个不变才是重点：它们证明「三、②」与「三、④」真的落地了，
--            而这两条在 Java 侧一条都不响（`required=false` 与「不是因素项」都是合法取值）。
--            多标一个 `required=true` 的表现是几个月后某人保存标的时报 `SUBJECT_ATTR_INVALID`，
--            多标一个 `factor_group` 的表现是**评估值偏移且全程无异常**（脚本 44 自检 2 同一条）。
SELECT JSON_LENGTH(`c`.`param_schema`)                                                    AS total_items,
       (SELECT COUNT(*) FROM JSON_TABLE(`c`.`param_schema`, '$[*]'
              COLUMNS (fg VARCHAR(32) PATH '$.factor_group')) t WHERE t.fg IS NOT NULL)   AS factor_items,
       (SELECT COUNT(*) FROM JSON_TABLE(`c`.`param_schema`, '$[*]'
              COLUMNS (rq BOOLEAN PATH '$.required')) t WHERE t.rq)                        AS required_true,
       (SELECT COUNT(*) FROM JSON_TABLE(`c`.`param_schema`, '$[*]'
              COLUMNS (ix BOOLEAN PATH '$.indexed')) t WHERE t.ix)                         AS indexed_true,
       (SELECT COUNT(*) FROM JSON_TABLE(`c`.`param_schema`, '$[*]'
              COLUMNS (sc VARCHAR(32) PATH '$.scope')) t WHERE t.sc = 'SUBJECT_ATTR')      AS subject_attr_items
FROM `qlzg_category` `c`
WHERE `c`.`id` = @category_id;
-- 期望：total_items **127**；factor_items **53**（不变）；required_true **不变**（跑前是多少还是多少）；
--       indexed_true **18**；subject_attr_items **99**

-- 自检 2：新项的十个成员逐个打出来，与「三、」那七条口径一一对应
--         🔴 factor_group / chain_param_key / factor_sort 三列**必须全是 NULL**（「三、④」）。
--         🔴 report_visible 必须**缺键**（「三、⑥」）：判据是「缺键 = 上纸」，
--            而剩余年期本来就该上纸；写成 true 也是上纸，但那是**多了一个没人读的成员**，
--            而脚本 48 的教训正是「库里 42 项一个都没声明这个键」这种状态要能被查出来。
SELECT `jt`.`item_key`, `jt`.`label`, `jt`.`type`, `jt`.`unit`, `jt`.`scope`,
       `jt`.`required`, `jt`.`indexed`, `jt`.`scale`, `jt`.`rounding`,
       `jt`.`default_strategy`, `jt`.`clause_ref`,
       `jt`.`factor_group`, `jt`.`chain_param_key`, `jt`.`factor_sort`,
       `jt`.`range_min`, `jt`.`range_max`, `jt`.`report_visible`, `jt`.`ord`
FROM `qlzg_category` `c`,
     JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
       `item_key`        VARCHAR(64)  PATH '$.key',
       `label`           VARCHAR(64)  PATH '$.label',
       `type`            VARCHAR(16)  PATH '$.type',
       `unit`            VARCHAR(32)  PATH '$.unit',
       `scope`           VARCHAR(32)  PATH '$.scope',
       `required`        BOOLEAN      PATH '$.required',
       `indexed`         BOOLEAN      PATH '$.indexed',
       `scale`           INT          PATH '$.scale',
       `rounding`        VARCHAR(16)  PATH '$.rounding',
       `default_strategy` VARCHAR(64) PATH '$.default_strategy',
       `clause_ref`      VARCHAR(255) PATH '$.clause_ref',
       `factor_group`    VARCHAR(32)  PATH '$.factor_group',
       `chain_param_key` VARCHAR(32)  PATH '$.chain_param_key',
       `factor_sort`     INT          PATH '$.factor_sort',
       `range_min`       DECIMAL(24,8) PATH '$.range.min',
       `range_max`       DECIMAL(24,8) PATH '$.range.max',
       `report_visible`  BOOLEAN      PATH '$.report_visible',
       `ord`             FOR ORDINALITY
     )) `jt`
WHERE `c`.`id` = @category_id AND `jt`.`item_key` = @attr_key;
-- 期望：**1 行**，且 ord = 127（追加在末尾，「二、」那段说过为什么末尾是安全的）；
--       type DECIMAL / unit 年 / scope SUBJECT_ATTR / required 0 / indexed 1 /
--       scale 2 / rounding HALF_UP / default_strategy FROM_MATERIAL；
--       factor_group、chain_param_key、factor_sort、range_min、range_max、report_visible **全为 NULL**

-- 自检 3：attrs 与投影**两侧对得上**，且这一格是 51.07
--         🔴「期望 0 行」单独是**不可证**的（扫不到东西时也是 0 行），所以每一条都带分母。
--         🔴 三列一起查是因为「二、」那三件事**必须一起成立**：
--            schema 声明了（自检 2 已证）、attrs 有了、投影有了 —— 少任何一件，
--            这里的某一行就会是 0，而 R49 恒绿。
SELECT
    JSON_LENGTH(@attrs_json_after)                                                  AS `attrs_键数_应43`,
    CAST(JSON_EXTRACT(@attrs_json_after, CONCAT('$.', @attr_key))
         AS DECIMAL(24,8))                                                          AS `attrs里的值_应51_07`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`
      WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id)                AS `投影行_应18`,
    (SELECT `i`.`attr_value_num` FROM `qlzg_subject_index` `i`
      WHERE `i`.`subject_id` = @subject_id AND `i`.`tenant_id` = @tenant_id
        AND `i`.`attr_key` = @attr_key)                                             AS `投影里的值_应51_07`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`
      WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id
        AND `attr_value_str` IS NULL AND `attr_value_num` IS NULL
        AND `attr_value_date` IS NULL)                                              AS `三个值全空的投影行_应0`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`
      WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id
        AND ((`attr_value_str` IS NOT NULL) + (`attr_value_num` IS NOT NULL)
             + (`attr_value_date` IS NOT NULL)) <> 1)                               AS `多值或无值的投影行_应0`,
    '49_自检3_两侧对得上'                                                            AS `自检`;
-- 期望：43 / 51.07000000 / 18 / 51.07000000 / 0 / 0
-- 🔴 最后两列是「双列存值：一个 key 只填其中一列」那条建表承诺的机器化兜底
--    （`qlzg_subject_index` 的列注释自己写的），本脚本是**第二个**往这张表裸插行的人
--    （第一个是脚本 38），所以两道都要。

-- 自检 4：投影按目标列分组（10 / 7 / 1）—— 与脚本 38 自检 11.3 同一条，分母从 6 变 7
SELECT
    CASE WHEN `attr_value_str`  IS NOT NULL THEN 'attr_value_str'
         WHEN `attr_value_num`  IS NOT NULL THEN 'attr_value_num'
         WHEN `attr_value_date` IS NOT NULL THEN 'attr_value_date'
         ELSE '全空' END                AS `目标列`,
    COUNT(*)                            AS `行数`,
    GROUP_CONCAT(`attr_key` ORDER BY `attr_key` SEPARATOR ', ') AS `键`
FROM `qlzg_subject_index`
WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id
GROUP BY 1 ORDER BY 1;
-- 期望：attr_value_date **1** 行（cert_end_date）；attr_value_num **7** 行（原 6 + remaining_years）；
--       attr_value_str **10** 行；**没有「全空」**
-- 🔴 这一条与脚本 38 的自检 11.3 期望**不同**（那边是 10 / 6 / 1），因为 38 跑在前。
--    重跑 38 的话它的投影闸（subject 级 `COUNT(*) = 0`）会跳过，18 行原样保留，
--    而它的自检会打出 10 / 7 / 1 —— **那不是 38 坏了**，是本脚本在它之后加了一行。

-- 自检 5：🔴 R49 的两个输入**在库这一侧**就能复算出来，且差值恰好等于容差
--         这一条是本脚本与脚本 43 之间**唯一**的一条交叉验证（与「0c」那两列同源，
--         但那边读的是变量、这边读的是**落库后的行**）。
SELECT
    `i_num`.`attr_value_num`                                          AS `正文剩余年期_应51_07`,
    `i_date`.`attr_value_date`                                        AS `证载终止日期_应2076_11_10`,
    `p`.`base_date`                                                   AS `价值时点_应2024_10_29`,
    DATEDIFF(`i_date`.`attr_value_date`, `p`.`base_date`)             AS `相差天数_应19005`,
    ROUND(DATEDIFF(`i_date`.`attr_value_date`, `p`.`base_date`) / 365, 2)
                                                                      AS `推算剩余年期_应52_07`,
    ROUND(ABS(`i_num`.`attr_value_num`
              - ROUND(DATEDIFF(`i_date`.`attr_value_date`, `p`.`base_date`) / 365, 2)), 2)
                                                                      AS `差值_应1_00`,
    IF(ROUND(ABS(`i_num`.`attr_value_num`
              - ROUND(DATEDIFF(`i_date`.`attr_value_date`, `p`.`base_date`) / 365, 2)), 2) <= 1.0,
       '通过（差值 <= 容差 1.0）', '命中（差值 > 容差 1.0）')           AS `R49_判定_应通过`,
    '49_自检5_R49可复算'                                               AS `自检`
FROM `qlzg_project` `p`
JOIN `qlzg_subject_index` `i_num`
     ON `i_num`.`subject_id` = @subject_id AND `i_num`.`tenant_id` = @tenant_id
    AND `i_num`.`attr_key` = @attr_key
JOIN `qlzg_subject_index` `i_date`
     ON `i_date`.`subject_id` = @subject_id AND `i_date`.`tenant_id` = @tenant_id
    AND `i_date`.`attr_key` = 'cert_end_date'
WHERE `p`.`id` = @project_id AND `p`.`deleted` = b'0';
-- 期望：51.07000000 / 2076-11-10 / 2024-10-29 / 19005 / 52.07 / 1.00 / **通过**
-- 🔴 这一条**必须返回 1 行**。返回 0 行说明两个 JOIN 有一个落空（`i_num` 那一支是本脚本插的、
--    `i_date` 那一支是脚本 38 插的），而 0 行与「差值恰好等于容差」在 SELECT 的输出里
--    长得完全不同 —— 空结果集不会被人误读成通过。
-- 📌 R49 的**反向变异**（§10.8）从这里出发：把 `p.toleranceYears` 改成 0.5 ⇒
--    这一条会打出「命中」，而复核会真的拦住定稿。改容差比改数据便宜（一次 UPDATE 就能改回来）。

-- 自检 6：中文没有变 mojibake（不带 --default-character-set=utf8mb4 跑就中这一条）
--         🔴 探测法与脚本 36 自检 7 同一条：真中文 encode('gbk') 之后按 utf-8 解码会失败，
--            mojibake 一定能还原 —— 但那条要写存储过程，这里退一步把 label 打出来给眼睛看。
SELECT `jt`.`item_key`, `jt`.`label`, `jt`.`unit`, `jt`.`clause_ref`
FROM `qlzg_category` `c`,
     JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
       `item_key`   VARCHAR(64)  PATH '$.key',
       `label`      VARCHAR(64)  PATH '$.label',
       `unit`       VARCHAR(32)  PATH '$.unit',
       `clause_ref` VARCHAR(255) PATH '$.clause_ref'
     )) `jt`
WHERE `c`.`id` = @category_id
  AND `jt`.`item_key` IN (@attr_key, 'cert_end_date');
-- 期望：**2 行**，label 分别是「剩余年期」与「证载终止日期」，肉眼可读、没有「鍓╀綑」这类形状

-- 自检 7：🔴 这一项**不会**被误当成召回过滤字段
--         `qlzg_subject_index` 是召回硬过滤的读取面之一，而脚本 38 那条
--         「绝不投影 53 个 factor_*」的纪律说的正是这件事。本脚本新加了一个 indexed 项，
--         所以要证明它**没有**落进 `case_recall_layers` 声明的那几个 field 里。
SELECT
    (SELECT COUNT(*) FROM JSON_TABLE(`c`.`case_recall_layers`, '$[*]' COLUMNS (
            `f` VARCHAR(64) PATH '$.field')) `jt`
      WHERE `jt`.`f` = @attr_key)                                       AS `召回层引用本键_应0`,
    (SELECT GROUP_CONCAT(`jt`.`f` ORDER BY `jt`.`layer` SEPARATOR ', ')
       FROM JSON_TABLE(`c`.`case_recall_layers`, '$[*]' COLUMNS (
            `layer` INT         PATH '$.layer',
            `f`     VARCHAR(64) PATH '$.field')) `jt`)                  AS `召回层字段_分母`,
    '49_自检7_不进召回'                                                  AS `自检`
FROM `qlzg_category` `c`
WHERE `c`.`id` = @category_id;
-- 期望：召回层引用本键 **0**；召回层字段_分母 = 六个字段（district_code / usage / right_type / …）
-- 🔴 若这一列不是 0，说明有人把剩余年期加进了召回层 —— 那会让**每一个**剩余年期不同的标的
--    都召回不到案例（第 1-3 层是硬过滤），表现是「案例终选空了」，而没人会往品类定义上去想。

-- 自检 8：入库前扫描（阶段 6 步骤 2 的铁律）
--         🔴 本脚本新写的字面量只有「剩余年期」「年」与一个数字，**不含**任何姓名 / 证件号 / 地址。
--            但 attrs 是整列读出再 JSON_SET 写回的，所以要机器化兜一次底。
--         🔴 模式串收进一个变量：阶段 6 步骤 2 那道 `grep -rn` 是「命中即停」的，
--            而这三处 REGEXP 各写一遍会让本脚本自己变成 3 个命中点
--            （脚本 40 accepted 的命中数是 2、脚本 41 是 2，两处都是注释）。
SET @s49_real_name_pat = '四季豪廷|龙腾二路|郫筒镇';

SELECT
    (SELECT COUNT(*) FROM `qlzg_subject` `s`
      WHERE `s`.`id` = @subject_id
        AND (   CAST(`s`.`attrs` AS CHAR) REGEXP '[0-9]{17}[0-9Xx]'
             OR `s`.`subject_name`        REGEXP @s49_real_name_pat))   AS `标的_疑似身份证或真名_期望0`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`
      WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id
        AND (   `attr_value_str`  REGEXP '[0-9]{17}[0-9Xx]'
             OR `attr_value_str`  REGEXP @s49_real_name_pat))           AS `投影_疑似身份证或真名_期望0`,
    '49_自检8_入库前扫描'                                                AS `自检`;
-- 期望：0 / 0
-- 🔴 命中即停：真实身份证号进 git 历史是不可逆的（§8.1 铁律）。
--    ⚠️ 这一条**只扫本脚本碰过的两张表的那几行**，不是全库扫描 ——
--       全库那一道归阶段 6 步骤 2，用的正是上面那个模式串的 grep 版本。

-- =============================================================================
-- 6. 收尾
-- =============================================================================
SELECT
    @schema_updated                                                    AS `schema_本次更新`,
    @attrs_updated                                                     AS `attrs_本次更新`,
    @index_inserted                                                    AS `投影_本次插入`,
    (SELECT JSON_LENGTH(`param_schema`) FROM `qlzg_category`
      WHERE `id` = @category_id)                                       AS `param_schema_总量_应127`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`
      WHERE `subject_id` = @subject_id AND `tenant_id` = @tenant_id)    AS `本标的投影行_应18`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`)                        AS `投影行_全库`,
    (SELECT COUNT(*) FROM `qlzg_review_rule`
      WHERE `rule_code` LIKE 'R4%' OR `rule_code` LIKE 'R5%')          AS `规则行R4x与R5x_应9`,
    '49_6_收尾'                                                        AS `自检`;
-- 🔴 `规则行R4x与R5x` 这一列证明本脚本**没有**碰 qlzg_review_rule（那是脚本 43 的地盘）。
--    脚本 07 灌的 48 条是 R01–R48 ⇒ `LIKE 'R4%'` 命中 R40–R48 共 **9** 条，
--    `LIKE 'R5%'` 命中 **0** 条（48 条到 R48 为止，没有任何 R5x）。
--    ⇒ 期望 **9**。跑完脚本 43 之后这一列会变成 **16**（R49–R55 七条全落在这个区间）。
--    ⚠️ 这一列**只**在 43 之前与之后取这两个值；取到别的数说明有第三条脚本动过规则行。

COMMIT;

-- -----------------------------------------------------------------------------
-- 七、跑完之后
--
--    ① 🔴 **必须重启后端**：`param_schema` 有跨请求缓存。不重启的表现是
--       标的详情页上「剩余年期」这一格**不显示**（前端照缓存里的 42 项渲染表单），
--       而库里的 43 个键与 18 行投影都是对的 —— 两侧不一致且不报错。
--    ② 🔴 **幂等验收（§9.7 第 7 条）不能在脚本里做**：脚本没法重跑自己。
--       跑法：紧接着**在同一个会话外**再执行一遍本文件，
--       期望 §4 打出 `0 / 0 / 0`（三道闸都已关上）、§0c 的三个「将跳过」都变成 **1**、
--       自检 1 仍然是 127 / 18 / 99、自检 3 仍然是 43 / 18（不是 44 / 19）。
--       🔴 判据是「真·空更新」：`attrs` 那一列若被重写过，`update_time` 会变，
--         而审计链上看不出「谁把它改回了 51.07」。
--       🔴 断言 1.3 刻意接受**跑前 / 跑后**两个状态，就是为了让这一步能过；
--         它拒的是第三个状态（半拉子，见 1.3 的注释）。
--    ③ 下一个脚本是 **43**（R49–R55 七条复核规则 + 8 个事实键）。
--       🔴 43 的断言里有一条钉「`remaining_years` 已声明且已投影」——
--         那一条就是本脚本存在的理由，别在 43 里把它「简化」掉。
--    ④ 阶段 6 的相关义务：
--       (a) 报告正文那一句「剩余年期 51.07 年」应当从 `attrs` / 投影取，
--           而不是从话术里硬编 —— 若发现是硬编的，R49 判的就不是正文写的那个数。
--       (b) 🔴 R49 的反向变异（§10.8）：把 `qlzg_review_rule` 里 R49 的
--           `expr_params` 从 `{"toleranceYears":1.0}` 改成 `{"toleranceYears":0.5}`
--           ⇒ 复核应命中、定稿应被拦；验完**改回来**。
--           改 `expr_params` 比改数据便宜（一次 UPDATE），且不动演示标的的那一格。
--       (c) 若在界面上改过这一格，`reproject` 会把投影重建成 18 行（含新的值），
--           形状与本脚本产出的逐字相同 —— 这是「二、②」那条承诺的验收点。
-- -----------------------------------------------------------------------------
