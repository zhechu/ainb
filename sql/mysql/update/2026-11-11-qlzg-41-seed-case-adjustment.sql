-- =============================================================================
-- 脚本 41：qlzg_case_adjustment 的 212 行因素级修正明细种子（演示项目 PJ202410290001）
--
-- 归属：计划 faint-gulf-carp 阶段 4 / A-2（因素级修正模型的数据侧）
--
-- 前置依赖（🔴 顺序硬约束，跑错序的后果写在每条后面）：
--   ① 脚本 37 —— 建 qlzg_case_adjustment 这张表本身。
--      没跑 37 的话本脚本的断言 1.1 以 ERROR 1048 中止（**不是** ERROR 1146，
--      因为 §0 刻意不去数这张表，见 §0 的注释）。
--   ② 脚本 36 —— 要读它灌进 param_schema 的 53 个因素项
--      （`factor_key` / `label` / `factor_group` / `chain_param_key` / `factor_sort`）。
--      🔴 类别归属**只能**从这里读，不在本脚本里写死，理由见「七、①」。
--      没跑 36 的话断言 1.3 以 ERROR 1048 中止。
--   ③ 脚本 38 —— 要读 qlzg_project（tenant_id / category_code / base_date）、
--      qlzg_subject（subject_id 与 attrs 里的 8 个事实）。
--   ④ 脚本 40 —— 要按自然键把那三条案例的 id 读出来（🔴 40 刻意不钉 id，
--      所以这里必须自己按 (tenant_id, community_name, transaction_date) 查）。
--      没跑 40 的话断言 1.2 以 ERROR 1048 中止。
--   ⑤ 脚本 44 / 45 / 46 / 47 / 48 与本脚本无关（它们改的是品类 JSON 与 qlzg_case 的描述列）。
--   ⑥ 脚本 39（qlzg_param 种子）与本脚本**互为交叉验证**：39 里 adj_location = 0.99380000、
--      adj_physical = 0.97770000 这两个代表值，正是本脚本这 212 行聚合出来的
--      （100/103、100/101、100/98 取平均 = 0.9938；100/104、100/104、100/99 取平均 = 0.9777）。
--      🔴 改动任一个脚本都要回头核另一个。**但本脚本绝不在 SQL 里复算这两个数**（见「八、③」）。
--
-- 执行序：35 → 36 → 37 → 44 → 45 → 46 → 47 → 48 → 38 → 39 → 40 → **41** → 42 → 43
--
-- 跑法（🔴 一律带 --default-character-set=utf8mb4）：
--   mysql -h127.0.0.1 -P3306 -uroot -p --default-character-set=utf8mb4 \
--         ainb-professional-init < sql/mysql/update/2026-11-11-qlzg-41-seed-case-adjustment.sql
--   本机 Windows 的 mysql 客户端不带这个参数时默认送的是 **gbk**：中文整个变 mojibake，
--   且一条 50 字符的 varchar INSERT 会因为 gbk→utf8mb4 转换后变长而报 ERROR 1406。
--   本脚本要写 212 行中文（取值 + 理由），中这一招的话整张因素表都是乱码，
--   而**乱码不会报错** —— 报告照出、复核全绿。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 一、这份种子要证明什么
--
--    住宅品类 53 项因素 × 3 个案例 + 53 项 × 估价对象自身 = **212 行**。
--    这张表是「可比因素比较及修正表」的**唯一**数据源，同时喂两个消费方：
--      · 聚合：`QlzgFactorAggregator` 按 `chain_param_key` 归组算五步修正链的系数，
--              冻进 `qlzg_param_snapshot.frozen_value_json`；
--      · 渲染：`QlzgReportTableAssembler` 逐行把因素名 / 对象取值 / 对象系数 /
--              三个案例各自的取值与系数印到纸上。
--    两个消费方读的是**同一批行**，所以「纸上印的 102」与「算式里用的 102」天然是同一个数。
--
--    所以本脚本要证明的**不是**「插进去了 212 行」，而是：
--      (a) 这 212 行的 `factor_key` 集合与 `param_schema` 声明的 53 个因素项**逐字相同**
--          （既没有孤儿键，也没有漏项）；
--      (b) 159 个案例格里**恰好 10 格**不是 100，且这 10 格落在正确的类别里
--          ⇒ 五个类别合计是 100/100/100/103/104（A）、100/100/100/101/104（B）、
--             100/100/100/98/99（C）；
--      (c) 估价对象那一列（`case_id = 0`）53 行的系数**全是 100**；
--      (d) 212 行的 `subject_value` 与 159 行的 `case_value` **一格都不空**
--          （空一格，纸上就是一个【缺值】，R55 会 BLOCK 掉定稿）；
--      (e) 212 行的 `judgement_note` **一格都不空**（R36「有没有依据」在因素级的落点）。
--
--    (a)–(e) 全部是**硬断言**（假则 ERROR 1048 中止、事务在断连时回滚）。
--    🔴 (b) 是本脚本最重要的一条：类别归错时**每一行系数都合法**、
--       两个合计也都在合理区间里，报告照出、复核全绿、无异常 ——
--       偏离量只是在两个合计之间搬了个家（风险表 #23 的形状）。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 二、212 格的来源：逐格抄自 C:\tmp\xlsx_dump.txt 的第 34–91 行（住宅测算表那张因素表）
--
--    xlsx 的列序是 F/G = 实例A（取值/系数）、H/I = 实例B、J/K = 实例C、L/M = 估价对象。
--    本脚本的 §3 把那张表**逐行**转成 53 条字面量，行尾注释标出 xlsx 的行号。
--
--    159 个案例格（53 × 3）里**只有 10 格不是 100**：
--
--      因素            | factor_key                  | A   | B   | C   | xlsx 行
--      ----------------+-----------------------------+-----+-----+-----+--------
--      临街状况         | factor_street_frontage      | 102 | 102 | 100 | 52
--      朝向            | factor_orientation          | 100 | 100 |  98 | 54
--      楼层            | factor_floor_no             | 101 |  99 | 100 | 55
--      室内装修标准      | factor_interior_decoration  | 102 | 102 |  99 | 80
--      窗临景观         | factor_window_view          | 102 | 102 | 100 | 90
--
--    其余 **48** 个因素在三个案例上一律 100；估价对象那一列 53 行**一律 100**。
--
--    🔴 **xlsx 的 K52 单元格是【空的】**（案例 C 的临街状况系数）。这不是缺陷：
--       Excel 的 SUM / COUNT 都跳过空格，所以 J65 = 98 两种写法逐字等价
--       （`C_k = Σc_f − (n_k − 1) × 100`，而 100 的偏离量是 0）。
--    📌 **但本脚本仍然按声明的 53 项写满 53 行**，理由不是算术，是**孤儿行**：
--       聚合器按 `param_schema` 的声明项集凑系数、缺行补 `NO_DIFFERENCE`，
--       所以「少一行」在聚合层无害；可一旦哪天品类改版把某个 `factor_key` 改名，
--       库里那行就成了孤儿，而**按「查到的行」聚合会让偏离量凭空进 C_k**
--       （实测 C_k 102 → 132、修正系数 0.9804 → 0.7576，评估值低约 23%，
--       两个值都在 `range [0.5, 2.0]` 之内，区间校验拦不住）。
--       写满 53 行 = 让「报告因素表印的行」与「聚合收的项」在数据侧就是同一个集合。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 三、🔴 五处刻意偏离参照件（阶段 6 逐节对照时**不要当 BUG 去「修」**）
--
--    ① **楼盘名与地址虚构化**（计划 F 的铁律）：参照件的真名是
--       「四季豪廷 / 郫筒镇龙腾二路27号」，本项目一律换成「锦澜雅苑 / 云溪路18号」。
--       而坐落那一行（`factor_situated_at`）的 `subject_value` **读的是 attrs.location**，
--       所以纸上印的是脚本 38 那个「…锦澜雅苑**3栋**2单元19层1901号」，
--       而 xlsx 的 L50 写的是「**1栋**」。🔴 **以脚本 38 为准，不要为了对齐 xlsx 去改 38** ——
--       38 已 dry-run 通过，改它等于作废它的证据。
--    ② **室内装修的 `subject_value` = `简装`，不是 xlsx 的 `简单装修`。**
--       `简装` 是脚本 38 往 attrs.decoration 里填的那个值，而本表的 `subject_value`
--       与它是**同一个事实的两份拷贝** —— 所以这里**读 attrs**，不重打一遍。
--       两处不一致的后果不是报错：是因素表那一行与建筑物实物状况表那一格印出两个词，
--       而没有任何闸比对它们（风险 #39 的形状）。
--       🔴 连带：`judgement_note` 里也必须写「简装」，不能照抄参照件那句「估价对象为简单装修」。
--    ③ **楼层写「N/M」，不是 xlsx 的裸层号**（xlsx F55 = 23、L55 = 19）。
--       脚本 37 的 DDL 在 `subject_value` 的 COMMENT 里就把这个写法举成了例子
--       （「attrs 里是 12，纸上要写 12/33」），而这一列的唯一用途就是印在取值栏里。
--       所以 A/B/C/对象 四格分别是 23/28、9/28、17/28、19/28。
--    ④ **参照件正文的符号口径与它自己的 xlsx 单元格不一致，本脚本一律按 DDL 的 100 制口径写。**
--       DDL 原话：「100 表示与估价对象无差异，**102 表示案例优 2%**」。
--       而 tech.txt:581 那句「实例A、B不临街…实例A、B修正系数为**-2%**」说的是**价格要往下调 2%**
--       （案例比对象好，所以它的价格要压下来），与单元格里的 102 是同一件事的两种说法。
--       同一段正文里，楼层写「实例A修正系数为**1%**」↔ 单元格 101、
--       室内装修写「实例A、B修正系数为**2%**」↔ 单元格 102 —— 用的又是另一种符号。
--       🔴 所以 `judgement_note` 里**只写「优 N%（1xx）/ 劣 N%（9x）」这一种口径**，
--          不照抄正文的正负号：纸上那一格印的是 102，注里写「-2%」会让读报告的人
--          以为我们算错了方向，而这份报告要保存 30 年。
--    ⑤ **交易日期渲染成「yyyy年MM月dd日」**（xlsx 印的是 2024/3/25 这种斜杠写法，
--       单元格里存的是 Excel 序列号 45376 / 45398 / 45360 / 45594）。
--       格式与 `QlzgReportValueFormatter.CHINESE_DATE`（`yyyy年MM月dd日`，Locale.ROOT）一致 ——
--       那一列在纸上要与正文里其它日期同一个写法。
--       🔴 序列号 → 日期的换算基准是 **1899-12-30**（含那个虚构的 1900-02-29），
--          不是 1900-01-01；四个值已换算并复核过，**别再手算一遍**。
--          而且本脚本**不从序列号算**：三个案例的日期读 `qlzg_case.transaction_date`
--          （脚本 40 落库的 DATE），估价对象那一格读 `qlzg_project.base_date`（脚本 38）。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 四、取值列的单一事实源：三档，能读的一律不重打
--
--    🔴 这是本脚本最容易写错的一段。取值（`subject_value` / `case_value`）是**展示用文本**，
--       同一个事实在库里已经有一份权威拷贝的地方，就**读那一份**；
--       重打一遍的话，脚本 38 / 40 改一个值，这里就静默失配 ——
--       而两处不一致**没有任何闸比对**，表现是「同一份报告的两张表印出两个词」。
--
--    档一：**从 `qlzg_subject.attrs` 读**（估价对象那一侧，8 个键）
--      factor_situated_at         ← attrs.location
--      factor_orientation         ← attrs.orientation      （西南）
--      factor_floor_no            ← CONCAT(attrs.floor_no, '/', attrs.total_floor)  （19/28）
--      factor_total_floor_no      ← attrs.total_floor      （28）
--      factor_built_year          ← attrs.built_year       （2010）
--      factor_house_usage         ← attrs.usage            （住宅）
--      factor_interior_decoration ← attrs.decoration       （简装，见「三、②」）
--      factor_transaction_date    ← qlzg_project.base_date （价值时点 2024-10-29；
--                                                            严格说这一格不是 attrs，
--                                                            但同样**读库不重打**）
--
--    档二：**从 `qlzg_case` 读**（三个案例那一侧，9 个键）
--      factor_situated_at         ← address
--      factor_orientation         ← orientation
--      factor_floor_no            ← floor_info             （23/28、9/28、17/28）
--      factor_total_floor_no      ← SUBSTRING_INDEX(floor_info, '/', -1)   （28）
--      factor_built_year          ← built_year
--      factor_house_usage         ← purpose                （🔴 事实键 usage ↔ 列名 purpose）
--      factor_interior_decoration ← decoration
--      factor_building_structure  ← structure              （钢混）
--      factor_transaction_date    ← DATE_FORMAT(transaction_date, '%Y年%m月%d日')
--
--    档三：**只能写字面量**（其余 44 个键，xlsx 是唯一来源）
--      权益 10 项、区位里的方位/临街状况/距重要场所距离/交通 4 项/环境 3 项/配套 2 项、
--      土地 5 项、建筑物里的层高/新旧程度/空间布局/建筑面积（**档次**，不是面积数）/
--      通风采光/上下水/电源/燃气/光纤宽带/智能网络/电梯/消防/维护保养/完损状况/窗临景观、
--      以及交易情况与价格指数。
--
--    🔴 **一处不对称：`factor_building_structure` 的对象侧是字面量（'钢混'），案例侧读列。**
--       因为 attrs 里**没有** structure 这个键 —— 标的的结构只出现在
--       `right_other_condition` 那段长文本里（「…房屋结构：钢混…」），
--       从散文里 SUBSTRING 出来比写一个字面量更脆。
--       补偿：自检 7.8 断言三个案例的 structure 与这个字面量**逐字相同** ——
--       这一行系数是 100，而 100 的**全部依据**就是「两边一样」，
--       所以这个断言不是在挑刺，它就是那格 100 的证据。
--    🔴 **`factor_building_area_grade` 刻意【不】读 attrs.building_area。**
--       attrs 里是 137.68（一个数），因素表这一行要印的是**档次**「适中」（xlsx F78）。
--       两个不同的事实，共用一个键名会诱导下一个人把它们对齐 —— 那会让这一行印出「137.68」，
--       而三个案例那一侧根本没有对应的数（案例的建筑面积各不相同，档次却都是「适中」）。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 五、🔴 为什么 case_id = 0、为什么绝不 UPSERT、为什么 frozen_at 一律留 NULL
--
--    ① **`case_id = 0`，不是 `NULL`。** `0` 是脚本 37 的 DDL 定的哨兵
--       （`case_id bigint NOT NULL DEFAULT 0`）。用 NULL 的话唯一索引
--       `uk_subject_case_factor (tenant_id, subject_id, case_id, factor_key)`
--       **挡不住重复**：MySQL 的唯一索引把每个 NULL 都当成互不相等，
--       于是「估价对象 / 楼层」这一格可以被插入任意多次，
--       而聚合器与渲染器都只能取其中一条 —— 取哪条**取决于查询顺序**。
--       连带三条：幂等闸的 `NOT EXISTS` 里写 `case_id = 0`（写成 `IS NULL` 的话闸恒假、
--       每次重跑都插 53 行）；Java 侧判「对象那一列」的常量是
--       `QlzgCaseAdjustmentDO.SUBJECT_SELF`；自检 7.3 写 `case_id <> 0`
--       （🔴 **不能写 `case_id IS NOT NULL`** —— 那一列 NOT NULL，`IS NOT NULL` 对全部
--       212 行恒真，于是自检 7.3 会把 7.4 要抓的东西吃进来，而 7.4 恒为 0 行、永远绿）。
--    ② **绝不 UPSERT、绝不 DELETE+INSERT。** 幂等闸照脚本 38/39/40 的同一形状：
--       `_s41_existing` 装自然键，`INSERT … SELECT … WHERE NOT EXISTS`。
--       UPSERT 会把「已经冻结的网格」悄悄改掉，而 `frozen_at` 非空即不可变（A-2）；
--       DELETE+INSERT 更坏 —— 它连 `id` 都换掉，审计链断在这一格里。
--       🔴 闸**刻意不带 `deleted = b'0'`**：唯一键里没有 `deleted`，
--         软删行照样占号（`qlzg_template` id=1/id=2 就是这么变成孤儿的）。
--         带上它的话，一行软删记录会让闸放行、INSERT 撞 ERROR 1062 —— 那是响的，
--         但报错说的是「重复键」，不是「你有一行软删的旧数据」，排查方向会跑偏。
--    ③ **`frozen_at` 一律 NULL、`calculation_id` 一律 NULL。**
--       这份种子要复现的是**录入阶段**的状态：作业流是
--       ④ 录因素明细 → ⑤ 参数确认（冻结）→ ⑥ 测算，
--       冻结由 `QlzgParamSnapshotServiceImpl` 在参数确认时回填这两列
--       （`rowIdsToFreeze` → `markFrozen`），并把聚合结果冻进快照。
--       种子替它冻上的话，阶段 6 就走不到「参数确认」那一步 ——
--       而解冻判据是**标的级**的（该标的名下没有任何非 DRAFT 报告），
--       一旦出了报告就永久锁死，届时想重填这 212 格只能改库。
--    ④ **`ref_table_code` 一律 NULL**：MVP 口径（DDL 原话），
--       版本化参考表 `qlzg_org_reference_table` 是 I5 的活。
--       🔴 楼层那一行是唯一在 `param_schema` 里声明了 `ref_table_code`
--          （`ref_floor_price_diff_city`）的因素项 —— **声明归声明，本表照样留空**，
--          照它填一个编码等于声称「这个 101 是照着楼层价差表定的」，而那张表还不存在。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 六、裸 INSERT 绕过了哪些服务端校验（照脚本 39/40 的形状，逐个列出并各自补一条自检）
--
--    `QlzgCaseAdjustmentServiceImpl.saveBatch` 会做的事，本脚本一件都没做：
--      · `validateCoefficient` 的区间回落 `[COEFFICIENT_MIN_FALLBACK=50, COEFFICIENT_MAX_FALLBACK=200]`
--        → 自检 7.2。🔴 **判据是 [50,200]，不是 param_schema 那个 [0.5,2.0]**：
--          那 5 个 `adj_*` 项声明的 range 守的是**连乘积**，不是单个因素系数，
--          两者差三个数量级；53 个 `factor_*` 项**一个 range 都没声明**
--          （脚本 36 上 `grep -c "'range'"` = 0），所以管住这 212 行的是服务端回落常量。
--          按 [0.5,2.0] 写自检会把 102 判成超界 —— 一条在正确数据上恒红的守卫，
--          会被下一个人直接删掉（风险 #35）。
--      · `validateCoefficient` 对 SUBJECT_SELF 的要求（**恰好 100 或 null**）→ 自检 7.4。
--      · `validateCoefficient` 的 `scale <= COEFFICIENT_MAX_SCALE=4`
--        （判据是 `stripTrailingZeros().scale()`）→ 本脚本写的都是整数，天然满足；
--        列类型 `decimal(12,4)` 也装不下第 5 位小数（会静默四舍五入，故此处只登记不设闸）。
--      · `normalizeText`（空白 → null）→ 自检 7.7 反过来要求**一格都不空**：
--        空一格，`QlzgReportTableAssembler.factorRow` 就印【缺值】，R55 BLOCK 掉定稿。
--        🔴 渲染方**刻意不**用 `NO_DIFFERENCE` 补位（聚合方补，渲染方不补）——
--          补位会让「评估师没填」与「两边无差异」在纸上长得一模一样。
--      · `factorKey` 必须是品类声明的因素项 → 自检 7.6（孤儿行 0）。
--      · 批量接口「一次提交整个网格」的语义（`coefficient = null` 表示**清空**）
--        → 本脚本**不写 null 系数**：xlsx 的 K52 空格与写 100 在算术上等价，
--          但写满 53 行是为了孤儿行（见「二、」末段），所以那一格写 100。
--      · Service 改一格已冻结明细时会 `markStale` 那次测算 → 本脚本没有测算可标脏
--        （`calculation_id` 全 NULL，见「五、③」）。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 七、写法上的硬约束（逐条都在前面的脚本上栽过）
--
--    ① 🔴 **`factor_group` / `chain_param_key` 一律【读自】`param_schema`，不在本脚本里写死。**
--       这是消除「临街状况 ↔ 窗临景观」那个盲区的**唯一**办法：
--       两者的系数形状逐字相同（102/102/100），**任何一种分法都给出同样的
--       103/101/98 与 104/104/99** ⇒ 五个类别合计对这个错误是【聋的】，
--       没有任何自检能兜。读对了就没有这个错误可言。
--       实测答案（脚本 36）：`factor_street_frontage` = LOCATION_POSITION（区位）、
--       `factor_window_view` = BUILDING（实物）。
--       🔴 **也不要为了自检去给 qlzg_case_adjustment 加一列 `factor_group`** ——
--         那会是同一个事实的第三份拷贝，而品类改版时它不会跟着变。
--    ② ⚠️ **ERROR 1137 "Can't reopen table"**：一张 TEMPORARY 表**不能在同一条语句里被引用两次**。
--       本脚本用到四张临时表（`_s41_vocab` / `_s41_grid` / `_s41_cases` / `_s41_existing`），
--       每条语句里每张至多出现一次；需要两次引用的地方（自检 7.5）先把结果落成
--       `_s41_ck` 再断言。
--    ③ 🔴 **每一项都要加括号**：MySQL 的 `+` 比 `>` / `=` 绑得紧，
--       `SUM(a > 0 + b > 0)` 会算成 `SUM(a > (0+b) > 0)`（脚本 40 §5.5 中过这个招）。
--       本脚本所有 `SUM((x = y))` 一律双括号。
--    ④ 🔴 **`JSON_TABLE` 的 `VARCHAR(n) PATH` 指向一个 JSON 对象时返回 NULL**
--       （不报错、不是字符串），所以只对标量成员用 `VARCHAR PATH`；
--       取 JSON 布尔值要用 `CHAR(8) PATH`（`BOOLEAN PATH` 给 0/1/NULL，分不清 false 与缺键）。
--       本脚本只读 `key` / `label` / `factor_group` / `chain_param_key` / `factor_sort`，
--       全是标量，用 VARCHAR / INT 即可。
--    ⑤ 🔴 **孤儿行检查不能用 `JSON_SEARCH(param_schema,'one',factor_key)`**：
--       `search_str` 里 `_` 是**通配符**（LIKE 语义），而本项目的键名**全是** `factor_xxx`
--       ⇒ `factor_floor_no` 会匹配上 `factor_total_floor_no` 之类，检查恒绿。
--       本脚本改用 `_s41_vocab`（JSON_TABLE 展出来的键集）做 JOIN / NOT IN。
--       同理，任何 `LIKE 'factor_%'` 都要写成 `LIKE 'factor\_%'`（脚本 38 的 1.6 就是这么写的）。
--    ⑥ 🔴 **COMMENT / 数据里不要放表情符号**：MySQL 8 的
--       `information_schema.COLUMNS.COLUMN_COMMENT` 本身是 utf8mb3，
--       列注释与表注释一律存不下 4 字节字符（存进去变 `?`，与客户端字符集无关、且不可修）。
--       本脚本只往**数据列**里写中文（varchar 列的数据存 4 字节字符是完好的），
--       但仍一律不用 emoji —— 这些文本要印进报告。
--    ⑦ ⚠️ **`SET @x = (SELECT …)` 与 `SELECT … INTO @x`**：前者在子查询返回 0 行时得到 NULL
--       （不报错），后者同样。所以每一个 id 都配一条 `IS NOT NULL` 断言，
--       否则 NULL 会一路传染到 INSERT，得到 212 行 `subject_id IS NULL` ——
--       而那一列 NOT NULL，会在 INSERT 上炸（响的），但报错不会说「你漏跑了 38」。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 八、🔴 三条禁令（照交接文档 §9.8）
--
--    ① **绝不能把任何 `factor_*` 键填进 `qlzg_subject.attrs`** ——
--       纠正 27 之后 `QlzgSubjectAttrsProcessor.normalize` 会抛 `SUBJECT_ATTR_INVALID`
--       （脚本 38 的断言 1.4 / 1.6 已经从两侧钉住了这件事）。因素值的家是**本表**。
--    ② **绝不 UPSERT、绝不 DELETE+INSERT**（见「五、②」）。
--    ③ **绝不在 SQL 里自己算比准价格、修正系数或总价** —— 那是引擎的活
--       （`MarketComparisonMethod` / `QlzgFactorAggregator`）。在 SQL 里复算一遍会得到
--       **第二套口径**，而两套口径差 0.13～0.36 元/㎡ 是**合法的**
--       （工作簿的 100/103 不舍入，我们按 `RATE_SCALE = 4` 存 0.9709）。
--       逐位基准（连乘积 0.93352035 / 0.95198115 / 1.03070604、
--       标的单价 9844.95698727、总价 1355453.68 = 135.55 万元）的用途是
--       **写进 Java 断言**（`QlzgValuationMethodArithmeticTest.referenceCases()`），
--       不是写进 SQL 自检。本脚本的自检 7.5 只算到 **C_k** 为止 ——
--       那一步是纯整数加减（`Σc_f − (n_k − 1) × 100`），与 xlsx 的合计行逐字可比，
--       不涉及任何 scale 口径。
-- -----------------------------------------------------------------------------

SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

START TRANSACTION;

-- =============================================================================
-- 0. 跑前状态（信息性，不做判断）
--
--    🔴 这一段**刻意不数 qlzg_case_adjustment**：脚本 37 还没跑的话那张表不存在，
--       数它会当场 ERROR 1146，而那句报错不会告诉操作者「你漏跑了 37」。
--       表存在性由断言 1.1 用 information_schema 判，跑前查重放在 §5.1。
-- =============================================================================
SELECT
    (SELECT COUNT(*) FROM `qlzg_project` WHERE `project_no` = 'PJ202410290001'
                                            AND `deleted` = b'0')              AS `演示项目_在否`,
    (SELECT COUNT(*) FROM `qlzg_case` WHERE `deleted` = b'0'
                                       AND `community_name` = '锦澜雅苑')      AS `锦澜雅苑案例数_应为3`,
    (SELECT COUNT(*) FROM `information_schema`.`TABLES`
      WHERE `TABLE_SCHEMA` = DATABASE()
        AND `TABLE_NAME` = 'qlzg_case_adjustment')                            AS `因素明细表_在否`;

-- =============================================================================
-- 0b. 变量块：全部从脚本 38 / 40 建的行里【读】出来，一个都不重打
--
--     🔴 这是本脚本第二重要的一段（第一是「七、①」）。
--        重打一遍的话，脚本 38 / 40 改任何一个值，这里就静默失配 ——
--        而失配的表现是「同一份报告的两张表印出两个词」，没有任何闸比对。
-- =============================================================================
SET @project_no = 'PJ202410290001';

SELECT `p`.`tenant_id`, `p`.`category_code`, `p`.`base_date`, `p`.`id`
  INTO @tenant_id, @category_code, @base_date, @project_id
  FROM `qlzg_project` `p`
 WHERE `p`.`project_no` = @project_no
   AND `p`.`deleted` = b'0'
 ORDER BY `p`.`id` LIMIT 1;

-- 价值时点那一格（xlsx L36 = 45594 = 2024-10-29）：读 project.base_date，不重打日期。
-- 🔴 格式与 QlzgReportValueFormatter.CHINESE_DATE 一致（见「三、⑤」）。
SET @base_date_text = DATE_FORMAT(@base_date, '%Y年%m月%d日');

-- 标的：subject_id + attrs 里的 7 个事实（档一，见「四、」）
SELECT
    `s`.`id`,
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.location')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.orientation')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.decoration')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.usage')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.community_name')),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.floor_no')    AS SIGNED),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.total_floor') AS SIGNED),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.built_year')  AS SIGNED)
  INTO @subject_id, @subj_location, @subj_orientation, @subj_decoration, @subj_usage,
       @community_name, @subj_floor_no, @subj_total_floor, @subj_built_year
  FROM `qlzg_subject` `s`
 WHERE `s`.`project_id` = @project_id
   AND `s`.`deleted` = b'0'
 ORDER BY `s`.`id` LIMIT 1;

-- 展示用文本（「四、档一」的三处拼接；🔴 楼层是 N/M 写法，见「三、③」）
SET @subj_floor_text       = CONCAT(@subj_floor_no, '/', @subj_total_floor);
SET @subj_total_floor_text = CAST(@subj_total_floor AS CHAR);
SET @subj_built_year_text  = CAST(@subj_built_year  AS CHAR);

-- 🔴 建筑结构：attrs 里**没有**这个键（只在 right_other_condition 那段散文里），
--    所以对象侧只能写字面量，并配自检 7.8 断言三个案例与它逐字相同（见「四、」末段）。
SET @subj_structure = '钢混';

-- 三条案例的 id：按 (tenant_id, community_name, transaction_date) 查，🔴 不写死自增 id。
-- 日期 ↔ A/B/C 的对应关系来自脚本 40 的 _s40_seed（seq A = 2024-03-25、B = 2024-04-16、
-- C = 2024-03-09），而 40 的收尾②明写了「41 必须自己把三个 id 读出来」。
SET @date_a = DATE('2024-03-25');
SET @date_b = DATE('2024-04-16');
SET @date_c = DATE('2024-03-09');

SET @case_id_a = (SELECT `c`.`id` FROM `qlzg_case` `c`
                   WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
                     AND `c`.`community_name` = @community_name
                     AND `c`.`transaction_date` = @date_a
                   ORDER BY `c`.`id` LIMIT 1);
SET @case_id_b = (SELECT `c`.`id` FROM `qlzg_case` `c`
                   WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
                     AND `c`.`community_name` = @community_name
                     AND `c`.`transaction_date` = @date_b
                   ORDER BY `c`.`id` LIMIT 1);
SET @case_id_c = (SELECT `c`.`id` FROM `qlzg_case` `c`
                   WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
                     AND `c`.`community_name` = @community_name
                     AND `c`.`transaction_date` = @date_c
                   ORDER BY `c`.`id` LIMIT 1);

SET @actor = '1';

-- =============================================================================
-- 0c. 读出来的事实（信息性）—— 🔴 这一段是「变量块真的读到东西了吗」的可见分母
-- =============================================================================
SELECT
    @tenant_id            AS `租户`,
    @category_code        AS `品类`,
    @project_id           AS `项目id`,
    @subject_id           AS `标的id`,
    @base_date            AS `价值时点`,
    @base_date_text       AS `价值时点_纸上写法`,
    @community_name       AS `标的_小区`,
    @subj_location        AS `标的_坐落`,
    @subj_orientation     AS `标的_朝向`,
    @subj_decoration      AS `标的_装修`,
    @subj_usage           AS `标的_用途`,
    @subj_floor_text      AS `标的_楼层`,
    @subj_built_year_text AS `标的_建成年代`,
    @subj_structure       AS `标的_结构_字面量`,
    @case_id_a            AS `案例A_id`,
    @case_id_b            AS `案例B_id`,
    @case_id_c            AS `案例C_id`;

-- =============================================================================
-- 1. 前置断言（假则 ERROR 1048 中止，未提交的事务在断连时回滚）
--
--    🔴 每条断言都把**分母**放进谓词里、折成一行插入 ——
--       两行插入 + 两个标量子查询会撞 ERROR 1137。
-- =============================================================================

-- 1.1 脚本 37 跑过：表在，且四列的形状是 37 声明的那个
--     🔴 单查表名不够：`case_id` 若被谁改成可空，唯一索引对估价对象那一列就失效了
--        （见「五、①」），而那种改法不会让本脚本报错 —— 它会让 212 行变成 265 行都不撞键。
CREATE TEMPORARY TABLE `_assert_41_script37_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_script37_ran`
SELECT IF((SELECT COUNT(*) FROM `information_schema`.`TABLES`
            WHERE `TABLE_SCHEMA` = DATABASE()
              AND `TABLE_NAME` = 'qlzg_case_adjustment') = 1
          AND (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
                WHERE `TABLE_SCHEMA` = DATABASE()
                  AND `TABLE_NAME` = 'qlzg_case_adjustment'
                  AND `COLUMN_NAME` IN ('subject_id','case_id','factor_key','coefficient',
                                        'subject_value','case_value','judgement_note',
                                        'ref_table_code','frozen_at','calculation_id')) = 10
          AND (SELECT `IS_NULLABLE` FROM `information_schema`.`COLUMNS`
                WHERE `TABLE_SCHEMA` = DATABASE()
                  AND `TABLE_NAME` = 'qlzg_case_adjustment'
                  AND `COLUMN_NAME` = 'case_id') = 'NO'
          AND (SELECT COUNT(*) FROM `information_schema`.`STATISTICS`
                WHERE `TABLE_SCHEMA` = DATABASE()
                  AND `TABLE_NAME` = 'qlzg_case_adjustment'
                  AND `INDEX_NAME` = 'uk_subject_case_factor') = 4,
          1, NULL);
DROP TEMPORARY TABLE `_assert_41_script37_ran`;

-- 1.2 脚本 38 / 40 跑过：项目、标的、attrs 的 7 个键、三条案例都读到了
CREATE TEMPORARY TABLE `_assert_41_upstream_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_upstream_ran`
VALUES (IF(@project_id IS NOT NULL AND @tenant_id IS NOT NULL
           AND @category_code IS NOT NULL AND @base_date IS NOT NULL
           AND @subject_id IS NOT NULL
           AND @subj_location IS NOT NULL AND @subj_orientation IS NOT NULL
           AND @subj_decoration IS NOT NULL AND @subj_usage IS NOT NULL
           AND @community_name IS NOT NULL
           AND @subj_floor_no > 0 AND @subj_total_floor > 0
           AND @subj_floor_no <= @subj_total_floor AND @subj_built_year > 0
           AND @case_id_a IS NOT NULL AND @case_id_b IS NOT NULL AND @case_id_c IS NOT NULL
           AND @case_id_a <> @case_id_b AND @case_id_a <> @case_id_c
           AND @case_id_b <> @case_id_c, 1, NULL));
DROP TEMPORARY TABLE `_assert_41_upstream_ran`;

-- 1.2b 三个日期在库里**各只命中一行**（🔴 这一条抓的是「40 改了日期」与「库里另有一条
--      同小区同日期的案例」两种形状：前者让 @case_id_x 变 NULL（1.2 会拦），
--      后者让 ORDER BY id LIMIT 1 **静默挑一行** —— 挑错的表现是
--      「A 案例的系数挂到了 B 案例上」，报告照出、数字接近但不等。）
CREATE TEMPORARY TABLE `_assert_41_case_unique` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_case_unique`
SELECT IF(COUNT(*) = 3 AND SUM((`n` = 1)) = 3, 1, NULL)
  FROM (SELECT `c`.`transaction_date` AS `d`, COUNT(*) AS `n`
          FROM `qlzg_case` `c`
         WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
           AND `c`.`community_name` = @community_name
           AND `c`.`transaction_date` IN (@date_a, @date_b, @date_c)
         GROUP BY `c`.`transaction_date`) `t`;
DROP TEMPORARY TABLE `_assert_41_case_unique`;

-- 1.3 脚本 36 跑过：param_schema 里恰好 53 个因素项，且每个都带 chain_param_key
CREATE TEMPORARY TABLE `_assert_41_script36_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_script36_ran`
SELECT IF((SELECT COUNT(*) FROM `qlzg_category` `c`
            WHERE `c`.`category_code` = @category_code AND `c`.`deleted` = b'0') = 1
          AND (SELECT COUNT(*)
                 FROM `qlzg_category` `c`
                 CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
                     `item_key`        VARCHAR(64) PATH '$.key',
                     `factor_group`    VARCHAR(32) PATH '$.factor_group',
                     `chain_param_key` VARCHAR(32) PATH '$.chain_param_key')) `jt`
                WHERE `c`.`category_code` = @category_code AND `c`.`deleted` = b'0'
                  AND `jt`.`factor_group` IS NOT NULL
                  AND `jt`.`chain_param_key` IN ('adj_transaction','adj_market_time',
                                                 'adj_equity','adj_location','adj_physical')
              ) = 53,
          1, NULL);
DROP TEMPORARY TABLE `_assert_41_script36_ran`;

-- =============================================================================
-- 2. _s41_vocab：因素词汇表，🔴 从 param_schema 用 JSON_TABLE 展出来（「七、①」）
--
--     这张表承担三件事：
--       ① 给 §3 的 53 行字面量当**键集校验**（grid 的键集必须与它逐字相同）；
--       ② 给自检 7.5 带出 chain_param_key（类别合计）与 7.5b 带出 factor_group；
--       ③ 给自检 7.6 判孤儿行（**不用 JSON_SEARCH**，理由见「七、⑤」）。
--     🔴 主键设在 factor_key 上：param_schema 里若有重复键，这里当场 ERROR 1062
--        （响的，比静默取一条好）。
-- =============================================================================
CREATE TEMPORARY TABLE `_s41_vocab` (
    `factor_key`      varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
    `label`           varchar(64) COLLATE utf8mb4_unicode_ci NULL,
    `factor_group`    varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL,
    `chain_param_key` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL,
    `factor_sort`     int NOT NULL,
    PRIMARY KEY (`factor_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s41_vocab` (`factor_key`, `label`, `factor_group`, `chain_param_key`, `factor_sort`)
SELECT `jt`.`item_key`, `jt`.`label`, `jt`.`factor_group`, `jt`.`chain_param_key`, `jt`.`factor_sort`
  FROM `qlzg_category` `c`
  CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
      `item_key`        VARCHAR(64) PATH '$.key',
      `label`           VARCHAR(64) PATH '$.label',
      `factor_group`    VARCHAR(32) PATH '$.factor_group',
      `chain_param_key` VARCHAR(32) PATH '$.chain_param_key',
      `factor_sort`     INT         PATH '$.factor_sort')) `jt`
 WHERE `c`.`category_code` = @category_code
   AND `c`.`deleted` = b'0'
   AND `jt`.`factor_group` IS NOT NULL
   AND `jt`.`item_key` LIKE 'factor\_%';

-- 2.1 词汇表的形状（信息性 + 一条硬断言）
--     🔴 期望 53 项、sort 1..53 连续且唯一、恰好 9 个分组 / 5 个修正链步。
--        分组与链步的对应是 9 → 5（LOCATION_* 四组合并成 adj_location、
--        LAND + BUILDING 两组合并成 adj_physical）；
--        若这里出现 5 个分组，说明「分组数被写成与修正链步数相等」了 ——
--        那个形状会让实物修正施加两次，连乘积仍在 R34 的 [0.6,1.6] 之内，不报错。
SELECT COUNT(*)                    AS `因素项数_应53`,
       MIN(`factor_sort`)          AS `最小sort_应1`,
       MAX(`factor_sort`)          AS `最大sort_应53`,
       COUNT(DISTINCT `factor_sort`) AS `不同sort数_应53`,
       COUNT(DISTINCT `factor_group`) AS `分组数_应9`,
       COUNT(DISTINCT `chain_param_key`) AS `修正链步数_应5`
  FROM `_s41_vocab`;

CREATE TEMPORARY TABLE `_assert_41_vocab_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_vocab_shape`
SELECT IF(COUNT(*) = 53
          AND MIN(`factor_sort`) = 1 AND MAX(`factor_sort`) = 53
          AND COUNT(DISTINCT `factor_sort`) = 53
          AND COUNT(DISTINCT `factor_group`) = 9
          AND COUNT(DISTINCT `chain_param_key`) = 5
          AND SUM((`label` IS NOT NULL AND CHAR_LENGTH(TRIM(`label`)) > 0)) = 53,
          1, NULL)
  FROM `_s41_vocab`;
DROP TEMPORARY TABLE `_assert_41_vocab_shape`;

-- 2.2 五个修正链步的项数分布（信息性）
--     🔴 期望：adj_transaction 1 / adj_market_time 2 / adj_equity 10 /
--             adj_location 15 / adj_physical 25，合计 53。
--        这五个 n_k 就是自检 7.5 里 `C_k = Σc_f − (n_k − 1) × 100` 的分母来源，
--        写错了合计就错，而**合计错了每一行系数仍然合法**（风险 #23）。
SELECT `chain_param_key` AS `修正链步`, COUNT(*) AS `项数n_k`,
       GROUP_CONCAT(DISTINCT `factor_group` ORDER BY `factor_group` SEPARATOR ' + ') AS `包含的分组`
  FROM `_s41_vocab`
 GROUP BY `chain_param_key`
 ORDER BY FIELD(`chain_param_key`, 'adj_transaction','adj_market_time','adj_equity',
                                   'adj_location','adj_physical');

CREATE TEMPORARY TABLE `_assert_41_chain_sizes` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_chain_sizes`
SELECT IF(COUNT(*) = 5
          AND SUM((`chain_param_key` = 'adj_transaction'  AND `n` = 1))  = 1
          AND SUM((`chain_param_key` = 'adj_market_time'  AND `n` = 2))  = 1
          AND SUM((`chain_param_key` = 'adj_equity'       AND `n` = 10)) = 1
          AND SUM((`chain_param_key` = 'adj_location'     AND `n` = 15)) = 1
          AND SUM((`chain_param_key` = 'adj_physical'     AND `n` = 25)) = 1,
          1, NULL)
  FROM (SELECT `chain_param_key`, COUNT(*) AS `n`
          FROM `_s41_vocab` GROUP BY `chain_param_key`) `t`;
DROP TEMPORARY TABLE `_assert_41_chain_sizes`;

-- =============================================================================
-- 3. _s41_grid：53 行字面量（逐行抄自 xlsx 第 34–91 行，行尾标出 xlsx 行号）
--
--     🔴 **同一件事只写一次**（照脚本 40 §2 的纪律）：
--        · `case_value` 是三实例**共用**的取值；只有案例 C 与它不同的那 4 行
--          才填 `case_value_c`（临街状况 / 朝向 / 室内装修标准 / 窗临景观）。
--          A 与 B 在这 53 行里**从未**互相不同 —— 若哪天不同了，
--          加 `case_value_a` / `case_value_b` 两列，**不要把共用列改掉**。
--        · 档一 / 档二那 9 个键的取值**留 NULL**，由 §3.1 与 §6 的 CASE 从库里读。
--        · 系数与理由**都不在这里写**：系数由 §3.2 一条 UPDATE 分派
--          （只列 10 个非 100 的格子，其余一律 100），理由由 §3.3 分派
--          （只列 10 句有话要说的，其余一律默认句）。
-- =============================================================================
CREATE TEMPORARY TABLE `_s41_grid` (
    `factor_key`    varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
    `subject_value` varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `case_value`    varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `case_value_c`  varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `coef_a`        decimal(12,4) NULL,
    `coef_b`        decimal(12,4) NULL,
    `coef_c`        decimal(12,4) NULL,
    `judgement_note` varchar(500) COLLATE utf8mb4_unicode_ci NULL,
    PRIMARY KEY (`factor_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s41_grid` (`factor_key`, `subject_value`, `case_value`, `case_value_c`) VALUES
-- ── 交易情况（1 项，adj_transaction）──────────────────────────────────────────
('factor_transaction_situation',     '正常',       '正常',       NULL),   -- xlsx 34
-- ── 市场状况（2 项，adj_market_time）──────────────────────────────────────────
('factor_transaction_date',          NULL,         NULL,         NULL),   -- xlsx 36：两侧都读库（档一/档二）
('factor_price_index',               '100',        '100',        NULL),   -- xlsx 37
-- ── 权益状况（10 项，adj_equity）──────────────────────────────────────────────
('factor_planning_condition',        '设计为住宅',   '设计为住宅',   NULL),   -- xlsx 39
('factor_ownership_form',            '共同共有',     '共同共有',     NULL),   -- xlsx 40
('factor_usufruct_right',            '未设立',       '未设立',       NULL),   -- xlsx 41
('factor_land_ownership',            '国家所有',     '国家所有',     NULL),   -- xlsx 42
('factor_land_use_control',          '无限制',       '无限制',       NULL),   -- xlsx 43
('factor_security_interest',         '无他项权利',   '无他项权利',   NULL),   -- xlsx 44
('factor_tax_arrears',               '未拖欠税费',   '未拖欠税费',   NULL),   -- xlsx 45
('factor_seizure_restriction',       '无查封限制',   '无查封限制',   NULL),   -- xlsx 46
('factor_property_management',       '较好',         '较好',         NULL),   -- xlsx 47
('factor_title_clarity',             '清晰明确完整', '清晰明确完整', NULL),   -- xlsx 48
-- ── 区位状况 · 位置（6 项，adj_location / LOCATION_POSITION）──────────────────
('factor_situated_at',               NULL,          NULL,          NULL),   -- xlsx 50：档一 attrs.location / 档二 address
('factor_area_position',             '郫都区',       '郫都区',       NULL),   -- xlsx 51
('factor_street_frontage',           '临小街',       '不临街',       '临小街'), -- xlsx 52：🔴 K52 空格 ⇒ C = 100
('factor_distance_to_key_place',     '小于1000米',   '小于1000米',   NULL),   -- xlsx 53
('factor_orientation',               NULL,          '西南',         '东北'),  -- xlsx 54：对象侧读 attrs.orientation
('factor_floor_no',                  NULL,          NULL,          NULL),   -- xlsx 55：对象侧 19/28，案例侧读 floor_info
-- ── 区位状况 · 交通（4 项，LOCATION_TRAFFIC）──────────────────────────────────
('factor_road_condition',            '多条道路构成对外交通网',   '多条道路构成对外交通网',   NULL), -- xlsx 56
('factor_transit_mode',              '公交/非机动车/机动车/地铁等', '公交/非机动车/机动车/地铁等', NULL), -- xlsx 57
('factor_traffic_control',           '无管制',       '无管制',       NULL),   -- xlsx 58
('factor_parking_convenience',       '地下车位，较方便', '地下车位，较方便', NULL), -- xlsx 59
-- ── 区位状况 · 环境（3 项，LOCATION_ENVIRONMENT）──────────────────────────────
('factor_natural_environment',       '街道整洁，绿化较好', '街道整洁，绿化较好', NULL), -- xlsx 60
('factor_human_environment',         '人口素质较高，治安好', '人口素质较高，治安好', NULL), -- xlsx 61
('factor_landscape',                 '普通城市街道景观', '普通城市街道景观', NULL), -- xlsx 62
-- ── 区位状况 · 外部配套（2 项，LOCATION_FACILITY）─────────────────────────────
('factor_infrastructure',            '“六通”，完善', '“六通”，完善', NULL),   -- xlsx 63：全角引号逐字照抄
('factor_public_service_facility',   '设施完善，生活方便', '设施完善，生活方便', NULL), -- xlsx 64
-- ── 实物状况 · 土地（5 项，adj_physical / LAND）───────────────────────────────
('factor_land_usage',                '住宅用地',     '住宅用地',     NULL),   -- xlsx 66（E66 印「用途」）
('factor_land_shape',                '近似矩形',     '近似矩形',     NULL),   -- xlsx 67（E67 印「形状」）
('factor_land_topography',           '平坦',         '平坦',         NULL),   -- xlsx 68
('factor_land_development_degree',   '“六通”',       '“六通”',       NULL),   -- xlsx 69
('factor_soil_geology',              '良好',         '良好',         NULL),   -- xlsx 70
-- ── 实物状况 · 建筑物（20 项，BUILDING）───────────────────────────────────────
('factor_floor_height',              '3米',          '3米',          NULL),   -- xlsx 71
('factor_condition_grade',           '八成新',       '八成新',       NULL),   -- xlsx 72
('factor_total_floor_no',            NULL,          NULL,          NULL),   -- xlsx 73：对象侧 attrs.total_floor，案例侧 floor_info 的尾段
('factor_building_structure',        '钢混',         NULL,          NULL),   -- xlsx 74：🔴 对象侧字面量（attrs 无此键），案例侧读 structure
('factor_spatial_layout',            '平层',         '平层',         NULL),   -- xlsx 75
('factor_built_year',                NULL,          NULL,          NULL),   -- xlsx 76：两侧都读库（2010）
('factor_house_usage',               NULL,          NULL,          NULL),   -- xlsx 77：对象侧 attrs.usage，案例侧 purpose
('factor_building_area_grade',       '适中',         '适中',         NULL),   -- xlsx 78：🔴 档次，**不是** attrs.building_area
('factor_ventilation_lighting',      '较好',         '较好',         NULL),   -- xlsx 79
('factor_interior_decoration',       NULL,          '精装修',       '清水'),  -- xlsx 80：对象侧 attrs.decoration = 简装（「三、②」）
('factor_water_supply_drainage',     '通',           '通',           NULL),   -- xlsx 81
('factor_electricity',               '通',           '通',           NULL),   -- xlsx 82
('factor_gas',                       '通',           '通',           NULL),   -- xlsx 83
('factor_fiber_broadband',           '通',           '通',           NULL),   -- xlsx 84
('factor_smart_network',             '有',           '有',           NULL),   -- xlsx 85
('factor_elevator',                  '2部',          '2部',          NULL),   -- xlsx 86
('factor_fire_protection',           '完备',         '完备',         NULL),   -- xlsx 87
('factor_maintenance',               '较好',         '较好',         NULL),   -- xlsx 88
('factor_damage_condition',          '完好',         '完好',         NULL),   -- xlsx 89
('factor_window_view',               '边缘街景',     '中庭绿化',     '边缘街景'); -- xlsx 90

-- 3.1 档一：估价对象那一侧的 8 个键从库里读（「四、」）
--     🔴 一条 UPDATE 搞定，`_s41_grid` 只被引用一次（ERROR 1137）。
--        WHERE 把范围收窄到这 8 个键，其余 45 行的 subject_value 原样保留。
UPDATE `_s41_grid`
   SET `subject_value` = CASE `factor_key`
        WHEN 'factor_transaction_date'    THEN @base_date_text
        WHEN 'factor_situated_at'         THEN @subj_location
        WHEN 'factor_orientation'         THEN @subj_orientation
        WHEN 'factor_floor_no'            THEN @subj_floor_text
        WHEN 'factor_total_floor_no'      THEN @subj_total_floor_text
        WHEN 'factor_built_year'          THEN @subj_built_year_text
        WHEN 'factor_house_usage'         THEN @subj_usage
        WHEN 'factor_interior_decoration' THEN @subj_decoration
        ELSE `subject_value` END
 WHERE `factor_key` IN ('factor_transaction_date','factor_situated_at','factor_orientation',
                        'factor_floor_no','factor_total_floor_no','factor_built_year',
                        'factor_house_usage','factor_interior_decoration');

-- 3.2 系数：🔴 **只列 10 个非 100 的格子**，其余一律 100（「二、」那张表）
--     100 制的口径来自脚本 37 的 DDL：100 = 与估价对象无差异，102 = 案例优 2%。
--     ⚠️ 参照件正文的正负号与它自己的单元格不一致，一律以单元格为准（「三、④」）。
UPDATE `_s41_grid`
   SET `coef_a` = CASE `factor_key`
        WHEN 'factor_street_frontage'     THEN 102
        WHEN 'factor_floor_no'            THEN 101
        WHEN 'factor_interior_decoration' THEN 102
        WHEN 'factor_window_view'         THEN 102
        ELSE 100 END,
       `coef_b` = CASE `factor_key`
        WHEN 'factor_street_frontage'     THEN 102
        WHEN 'factor_floor_no'            THEN 99
        WHEN 'factor_interior_decoration' THEN 102
        WHEN 'factor_window_view'         THEN 102
        ELSE 100 END,
       `coef_c` = CASE `factor_key`
        WHEN 'factor_orientation'         THEN 98
        WHEN 'factor_interior_decoration' THEN 99
        ELSE 100 END;

-- 3.3 取值理由 judgement_note：10 句有话要说的 + 一句默认
--     🔴 这一列是 R36（「有没有依据」）在因素级的落点。参照件里朝向那一行写的
--        就是一句排序口径（xlsx N54），那是全部依据。没有它的话，评估师填的每一个 102
--        都只有一个数字，质询现场被问「凭什么这个案例的朝向比标的差 2%」时答不出来，
--        而这份报告要保存 30 年。DDL 原话：「种子数据一律带上」。
--     🔴 措辞纪律（见「三、④」）：只写「优 N%（1xx）/ 劣 N%（9x）」，
--        不照抄参照件正文的「-2%」—— 纸上那一格印的是 102。
--     🔴 装修那句必须写「简装」，不能照抄参照件的「简单装修」（「三、②」）。
UPDATE `_s41_grid`
   SET `judgement_note` = CASE `factor_key`
        WHEN 'factor_transaction_situation' THEN
             '实例A、B、C均为正常交易，与估价对象的交易情况相同，故不必修正（系数100）。'
        WHEN 'factor_transaction_date' THEN
             '实例A、B、C的交易日期与价值时点相隔不到一年，这段时间内当地同类房地产指数无重大变化，故不作修正（系数100）。'
        WHEN 'factor_price_index' THEN
             '交易日期与价值时点之间，当地同类房地产价格指数无重大变化，取100，不作修正。'
        WHEN 'factor_situated_at' THEN
             '三实例与估价对象同在一个小区，坐落无差异，不作修正（系数100）。'
        WHEN 'factor_street_frontage' THEN
             '实例A、B不临街，实例C及估价对象临小街、有一定的噪音；以估价对象为基准，实例A、B优2%（102），实例C无差异（100）。'
        WHEN 'factor_orientation' THEN
             '正南>东南>西南>正东>东北>正北/正西>西北；实例A、B及估价对象朝向为西南、采光及通风较好，实例C朝向为东北、采光及通风一般，以估价对象为基准实例C劣2%（98）。'
        WHEN 'factor_floor_no' THEN
             '实例A为高楼层、视野较好，实例B为低楼层、视野较差，实例C及估价对象为中楼层、视野一般；以估价对象为基准，实例A优1%（101），实例B劣1%（99），实例C无差异（100）。'
        WHEN 'factor_built_year' THEN
             '三实例与估价对象建成年代相同，年限修正为0，故不作修正（系数100）。'
        WHEN 'factor_interior_decoration' THEN
             '实例A、B为精装修，实例C为清水房，估价对象为简装；以估价对象为基准，实例A、B优2%（102），实例C劣1%（99）。'
        WHEN 'factor_window_view' THEN
             '实例A、B正对中庭、景观较好，估价对象及实例C在小区边缘、临窗景观一般；以估价对象为基准，实例A、B优2%（102），实例C无差异（100）。'
        ELSE '三实例与估价对象在这一项上取值相同，无差异，不作修正（系数100）。' END;

-- 3.4 grid 的形状自检
--     🔴 53 行、键集与 param_schema **逐字相同**（既无孤儿键也无漏项）、
--        取值与理由一格不空、10 个非 100 的格子恰好落在那 5 个键上、系数在 [50,200] 内。
--        「键集相同」这一条是自检 7.6（孤儿行）在**写入前**的前置：
--        写错一个键名，7.6 也能抓到，但那时 212 行已经落库（同一事务内会回滚，
--        可断言越早越省事、报错也越好认）。
SELECT COUNT(*) AS `grid行数_应53`,
       SUM((`subject_value` IS NOT NULL AND CHAR_LENGTH(TRIM(`subject_value`)) > 0)) AS `对象取值非空_应53`,
       SUM((`judgement_note` IS NOT NULL AND CHAR_LENGTH(TRIM(`judgement_note`)) > 0)) AS `理由非空_应53`,
       SUM((`coef_a` <> 100)) + SUM((`coef_b` <> 100)) + SUM((`coef_c` <> 100))       AS `非100格子_应10`,
       MIN(LEAST(`coef_a`, `coef_b`, `coef_c`))  AS `最小系数_应98`,
       MAX(GREATEST(`coef_a`, `coef_b`, `coef_c`)) AS `最大系数_应102`
  FROM `_s41_grid`;

-- 🔴 下面七条判据各自单独一个 SET：MySQL 的 TEMPORARY 表在**同一条语句里只能出现一次**
--    （第二次出现报 ERROR 1137 Can't reopen table），所以「把七个子查询塞进一个 IF」
--    写不出来。§5.1 的三条重复计数同理。
SET @s41_g_rows          = (SELECT COUNT(*) FROM `_s41_grid`);
SET @s41_g_orphan        = (SELECT COUNT(*) FROM `_s41_grid` `g`
                             WHERE NOT EXISTS (SELECT 1 FROM `_s41_vocab` `v`
                                                WHERE `v`.`factor_key` = `g`.`factor_key`));
SET @s41_v_missing       = (SELECT COUNT(*) FROM `_s41_vocab` `v`
                             WHERE NOT EXISTS (SELECT 1 FROM `_s41_grid` `g`
                                                WHERE `g`.`factor_key` = `v`.`factor_key`));
SET @s41_g_blank         = (SELECT COUNT(*) FROM `_s41_grid`
                             WHERE `subject_value` IS NULL OR CHAR_LENGTH(TRIM(`subject_value`)) = 0
                                OR `judgement_note` IS NULL OR CHAR_LENGTH(TRIM(`judgement_note`)) = 0);
SET @s41_g_coef_bad      = (SELECT COUNT(*) FROM `_s41_grid`
                             WHERE `coef_a` IS NULL OR `coef_b` IS NULL OR `coef_c` IS NULL
                                OR `coef_a` NOT BETWEEN 50 AND 200
                                OR `coef_b` NOT BETWEEN 50 AND 200
                                OR `coef_c` NOT BETWEEN 50 AND 200);
SET @s41_g_keys_non100   = (SELECT COUNT(*) FROM `_s41_grid`
                             WHERE (`coef_a` <> 100) OR (`coef_b` <> 100) OR (`coef_c` <> 100));
SET @s41_g_keys_expected = (SELECT COUNT(*) FROM `_s41_grid`
                             WHERE `factor_key` IN ('factor_street_frontage','factor_orientation',
                                                    'factor_floor_no','factor_interior_decoration',
                                                    'factor_window_view')
                               AND ((`coef_a` <> 100) OR (`coef_b` <> 100) OR (`coef_c` <> 100)));

-- 🔴 可见分母：这七个数就是上面那条断言的全部输入，先打出来再断言，
--    红了才知道是【哪一条】红（「期望 0 行」单独不可证 —— §19.3）。
SELECT @s41_g_rows          AS `grid行数_应53`,
       @s41_g_orphan        AS `孤儿键_应0`,
       @s41_v_missing       AS `漏项_应0`,
       @s41_g_blank         AS `空取值或空理由_应0`,
       @s41_g_coef_bad      AS `系数越界或为空_应0`,
       @s41_g_keys_non100   AS `带非100的键数_应5`,
       @s41_g_keys_expected AS `其中正是那五个键_应5`;

CREATE TEMPORARY TABLE `_assert_41_grid_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_grid_shape`
VALUES (IF(@s41_g_rows = 53
           -- 键集逐字相同：grid 里每一个键都在 param_schema 里（无孤儿），
           -- 且 param_schema 里每一个因素项都在 grid 里（无漏项）
           AND @s41_g_orphan = 0 AND @s41_v_missing = 0
           AND @s41_g_blank = 0 AND @s41_g_coef_bad = 0
           AND @s41_g_keys_non100 = 5 AND @s41_g_keys_expected = 5,
           1, NULL));
DROP TEMPORARY TABLE `_assert_41_grid_shape`;

-- 3.5 10 个非 100 的格子逐格打出来（信息性，🔴 与「二、」那张表对眼）
--     期望恰好 10 行：临街状况 A/B = 102、朝向 C = 98、楼层 A = 101 / B = 99、
--                     室内装修 A/B = 102 / C = 99、窗临景观 A/B = 102。
--     🔴 三条 INSERT 而不是一条 UNION ALL：`_s41_grid` 是 TEMPORARY 表，
--        在同一条语句里出现第二次就报 **ERROR 1137 Can't reopen table**
--        （与 §3.4 那七个 SET、§5.1 那三个 SET 是同一条 MySQL 限制）。
--     ⚠️ 这一张表的「案例取值」栏在**楼层**那两行会是 NULL —— 那不是缺值：
--        楼层属于档二（9 个从 `qlzg_case` 读的键），它的案例取值要到 §6 才从
--        `_s41_cases.f_floor_no` 拼进来。落库后的真值看 §7.3b（会打出 `23/28` / `9/28`）。
DROP TEMPORARY TABLE IF EXISTS `_s41_non100`;
CREATE TEMPORARY TABLE `_s41_non100` (
    `factor_key`    varchar(64)    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
    `slot`          char(1)        CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
    `coef`          decimal(12, 4) NOT NULL,
    `subject_value` varchar(255)   CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL,
    `case_value`    varchar(255)   CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL,
    PRIMARY KEY (`factor_key`, `slot`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
INSERT INTO `_s41_non100`
SELECT `factor_key`, 'A', `coef_a`, `subject_value`, `case_value`
  FROM `_s41_grid` WHERE `coef_a` <> 100;
INSERT INTO `_s41_non100`
SELECT `factor_key`, 'B', `coef_b`, `subject_value`, `case_value`
  FROM `_s41_grid` WHERE `coef_b` <> 100;
INSERT INTO `_s41_non100`
SELECT `factor_key`, 'C', `coef_c`, `subject_value`, COALESCE(`case_value_c`, `case_value`)
  FROM `_s41_grid` WHERE `coef_c` <> 100;

SELECT `v`.`factor_sort` AS `sort`, `v`.`label` AS `因素`, `v`.`chain_param_key` AS `修正链步`,
       `t`.`slot` AS `实例`, `t`.`coef` AS `系数`,
       `t`.`subject_value` AS `对象取值`, `t`.`case_value` AS `案例取值`
  FROM `_s41_non100` `t`
  JOIN `_s41_vocab` `v` ON `v`.`factor_key` = `t`.`factor_key`
 ORDER BY `v`.`factor_sort`, `t`.`slot`;

-- =============================================================================
-- 4. _s41_cases：四列（slot 0 = 估价对象自身，1/2/3 = 实例 A/B/C）与档二的 9 个事实
--
--     🔴 slot 0 的 case_id 是 **0**，不是 NULL（「五、①」）。
--     🔴 档二那 9 列**只在 slot 1..3 上有值**；slot 0 的那几格由 §3.1 写进 grid 的
--        subject_value，所以这里一律 NULL —— 一处事实只在一个地方落地。
-- =============================================================================
CREATE TEMPORARY TABLE `_s41_cases` (
    `slot`          tinyint NOT NULL,
    `case_id`       bigint  NOT NULL,
    `f_situated_at`         varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_orientation`         varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_floor_no`            varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_total_floor_no`      varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_built_year`          varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_house_usage`         varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_interior_decoration` varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_building_structure`  varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    `f_transaction_date`    varchar(255) COLLATE utf8mb4_unicode_ci NULL,
    PRIMARY KEY (`slot`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s41_cases` (`slot`, `case_id`) VALUES (0, 0);

INSERT INTO `_s41_cases` (`slot`, `case_id`, `f_situated_at`, `f_orientation`, `f_floor_no`,
                          `f_total_floor_no`, `f_built_year`, `f_house_usage`,
                          `f_interior_decoration`, `f_building_structure`, `f_transaction_date`)
SELECT 1, `c`.`id`, `c`.`address`, `c`.`orientation`, `c`.`floor_info`,
       SUBSTRING_INDEX(`c`.`floor_info`, '/', -1), CAST(`c`.`built_year` AS CHAR),
       `c`.`purpose`, `c`.`decoration`, `c`.`structure`,
       DATE_FORMAT(`c`.`transaction_date`, '%Y年%m月%d日')
  FROM `qlzg_case` `c` WHERE `c`.`id` = @case_id_a;

INSERT INTO `_s41_cases` (`slot`, `case_id`, `f_situated_at`, `f_orientation`, `f_floor_no`,
                          `f_total_floor_no`, `f_built_year`, `f_house_usage`,
                          `f_interior_decoration`, `f_building_structure`, `f_transaction_date`)
SELECT 2, `c`.`id`, `c`.`address`, `c`.`orientation`, `c`.`floor_info`,
       SUBSTRING_INDEX(`c`.`floor_info`, '/', -1), CAST(`c`.`built_year` AS CHAR),
       `c`.`purpose`, `c`.`decoration`, `c`.`structure`,
       DATE_FORMAT(`c`.`transaction_date`, '%Y年%m月%d日')
  FROM `qlzg_case` `c` WHERE `c`.`id` = @case_id_b;

INSERT INTO `_s41_cases` (`slot`, `case_id`, `f_situated_at`, `f_orientation`, `f_floor_no`,
                          `f_total_floor_no`, `f_built_year`, `f_house_usage`,
                          `f_interior_decoration`, `f_building_structure`, `f_transaction_date`)
SELECT 3, `c`.`id`, `c`.`address`, `c`.`orientation`, `c`.`floor_info`,
       SUBSTRING_INDEX(`c`.`floor_info`, '/', -1), CAST(`c`.`built_year` AS CHAR),
       `c`.`purpose`, `c`.`decoration`, `c`.`structure`,
       DATE_FORMAT(`c`.`transaction_date`, '%Y年%m月%d日')
  FROM `qlzg_case` `c` WHERE `c`.`id` = @case_id_c;

-- 4.1 四列的形状（信息性 + 硬断言）
--     🔴 slot 1..3 的 9 个事实**一格都不能空**：空一格，§6 的 CASE 就会往
--        case_value 里写 NULL，纸上那一格是【缺值】，R55 BLOCK 掉定稿 ——
--        而这一格在**录入界面**上是看不出来的（界面上显示的是案例详情，不是因素表）。
--     🔴 slot 0 的 case_id 必须是 0（不是 NULL）：`case_id` 那一列 NOT NULL，
--        写 NULL 会在 INSERT 上炸（响的），但报错不会说「哨兵写错了」。
SELECT `slot`, `case_id`, `f_situated_at` AS `坐落`, `f_orientation` AS `朝向`,
       `f_floor_no` AS `楼层`, `f_total_floor_no` AS `总层数`, `f_built_year` AS `建成年代`,
       `f_house_usage` AS `用途`, `f_interior_decoration` AS `装修`,
       `f_building_structure` AS `结构`, `f_transaction_date` AS `交易日期`
  FROM `_s41_cases` ORDER BY `slot`;

CREATE TEMPORARY TABLE `_assert_41_cases_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_cases_shape`
SELECT IF(COUNT(*) = 4
          AND SUM((`slot` = 0 AND `case_id` = 0)) = 1
          AND SUM((`slot` > 0 AND `case_id` > 0)) = 3
          AND SUM((`slot` = 0
                   OR (`f_situated_at`         IS NOT NULL AND CHAR_LENGTH(TRIM(`f_situated_at`))         > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_orientation`         IS NOT NULL AND CHAR_LENGTH(TRIM(`f_orientation`))         > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_floor_no`            IS NOT NULL AND CHAR_LENGTH(TRIM(`f_floor_no`))            > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_total_floor_no`      IS NOT NULL AND CHAR_LENGTH(TRIM(`f_total_floor_no`))      > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_built_year`          IS NOT NULL AND CHAR_LENGTH(TRIM(`f_built_year`))          > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_house_usage`         IS NOT NULL AND CHAR_LENGTH(TRIM(`f_house_usage`))         > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_interior_decoration` IS NOT NULL AND CHAR_LENGTH(TRIM(`f_interior_decoration`)) > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_building_structure`  IS NOT NULL AND CHAR_LENGTH(TRIM(`f_building_structure`))  > 0))) = 4
          AND SUM((`slot` = 0
                   OR (`f_transaction_date`    IS NOT NULL AND CHAR_LENGTH(TRIM(`f_transaction_date`))    > 0))) = 4,
          1, NULL)
  FROM `_s41_cases`;
DROP TEMPORARY TABLE `_assert_41_cases_shape`;

-- 4.2 🔴 楼层必须是「N/M」写法，且 M 与标的的总层数逐字相同
--     这一条是自检 7.8 之外**唯一**一处跨脚本的一致性闸：
--     `factor_total_floor_no` 那一行系数是 100，而 100 的全部依据就是「两边总层数一样」。
--     脚本 40 的 floor_info 是它自己按「同一栋楼」补的 /28（40 §二 末段写明那是
--     **必要的偏离**，因为 `parseFloorBand` 的正则只认「层/总层」），
--     所以这里断言的其实是「40 那个偏离仍然成立」。
CREATE TEMPORARY TABLE `_assert_41_floor_consistent` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_floor_consistent`
SELECT IF(COUNT(*) = 3
          AND SUM((`f_floor_no` REGEXP '^[0-9]{1,3}/[0-9]{1,3}$')) = 3
          AND SUM((`f_total_floor_no` = @subj_total_floor_text)) = 3
          AND SUM((CAST(SUBSTRING_INDEX(`f_floor_no`, '/', 1) AS SIGNED) <= @subj_total_floor)) = 3,
          1, NULL)
  FROM `_s41_cases` WHERE `slot` > 0;
DROP TEMPORARY TABLE `_assert_41_floor_consistent`;

-- =============================================================================
-- 5. _s41_existing：幂等闸（自然键 subject_id + case_id + factor_key）
--
--     🔴 查重范围与 uk_subject_case_factor 一致 = 同一个 tenant_id 内、同一个标的。
--     🔴 **不带 `deleted = b'0'`**，理由见「五、②」。
-- =============================================================================
CREATE TEMPORARY TABLE `_s41_existing` (
    `subject_id` bigint NOT NULL,
    `case_id`    bigint NOT NULL,
    `factor_key` varchar(64) COLLATE utf8mb4_unicode_ci NOT NULL,
    PRIMARY KEY (`subject_id`, `case_id`, `factor_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s41_existing` (`subject_id`, `case_id`, `factor_key`)
SELECT `a`.`subject_id`, `a`.`case_id`, `a`.`factor_key`
  FROM `qlzg_case_adjustment` `a`
 WHERE `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id;

-- 5.1 跑前查重（信息性）：本脚本要插的 212 格里有几格已经在库里
--     🔴 每条 COUNT 各占一个 SET：临时表不能在同一条语句里被引用两次（ERROR 1137）。
SET @s41_existing_total = (SELECT COUNT(*) FROM `_s41_existing`);
SET @s41_frozen_total   = (SELECT COUNT(*) FROM `qlzg_case_adjustment`
                            WHERE `tenant_id` = @tenant_id AND `subject_id` = @subject_id
                              AND `frozen_at` IS NOT NULL);
SET @s41_planned        = (SELECT COUNT(*) FROM `_s41_grid`);
SET @s41_already        = (SELECT COUNT(*) FROM `_s41_grid` `g`
                            CROSS JOIN `_s41_cases` `k`
                            WHERE EXISTS (SELECT 1 FROM `_s41_existing` `e`
                                           WHERE `e`.`subject_id` = @subject_id
                                             AND `e`.`case_id`    = `k`.`case_id`
                                             AND `e`.`factor_key` = `g`.`factor_key`));
SELECT
    @s41_existing_total                    AS `库内本标的行数_含软删`,
    @s41_frozen_total                      AS `其中已冻结_应为0`,
    @s41_planned * 4                       AS `本次要插_应212`,
    @s41_already                           AS `已存在_将跳过`,
    @s41_planned * 4 - @s41_already        AS `将新插`;

-- 5.2 🔴 本标的名下【一格都不许】已冻结（硬断言，重跑仍然绿）
--     `frozen_at` 非空即不可变（A-2）。闸会跳过已存在的格，所以重跑本身不改任何东西；
--     但「库里已有一批冻结的格、而本脚本的字面量与它们不同」是一种必须当场停下来的状态 ——
--     那意味着有人已经在界面上录过并且确认过参数了，此时灌种子等于制造两套口径。
--     🔴 判据落在【本标的的全部行】上，而不是「撞上的那些格」：撞上的行是已存在行的子集，
--        按子集判会放过「已有冻结格、但不在本次 212 格里」这种同样必须停下来的形状
--        （比如上一版脚本用了不同的 factor_key 集合）。
--     🔴 判据**不是**「一格都不许撞」：那样重跑就红（212 格全撞自己），
--        而「重跑红」这个形状会被下一个人当成「脚本坏了」直接删掉断言（风险 #35）。
CREATE TEMPORARY TABLE `_assert_41_no_frozen_conflict` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_no_frozen_conflict`
VALUES (IF(@s41_frozen_total = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_41_no_frozen_conflict`;

-- =============================================================================
-- 6. 插入：grid(53) × cases(4) = 212 行，闸守在 NOT EXISTS 上
--
--     🔴 档二那 9 个键的 case_value 从 `_s41_cases` 读；其余 44 个键走 ELSE 分支：
--        slot 3（实例C）用 grid 的专属覆盖列 `case_value_c`，slot 1/2 直接用共用列
--        `case_value`。**对象侧的 subject_value 一律取 grid** ——
--        它已经在 §3.1 里从库里读过了，这里不再分派第二次（一处事实只在一个地方落地）。
-- =============================================================================
INSERT INTO `qlzg_case_adjustment` (
    `subject_id`, `calculation_id`, `case_id`, `factor_key`, `coefficient`,
    `subject_value`, `case_value`, `judgement_note`, `ref_table_code`, `frozen_at`,
    `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`
)
SELECT
    @subject_id,
    NULL,
    `k`.`case_id`,
    `g`.`factor_key`,
    CASE `k`.`slot` WHEN 0 THEN 100
                    WHEN 1 THEN `g`.`coef_a`
                    WHEN 2 THEN `g`.`coef_b`
                    ELSE        `g`.`coef_c` END,
    `g`.`subject_value`,
    CASE `k`.`slot` WHEN 0 THEN NULL ELSE
        CASE `g`.`factor_key`
            WHEN 'factor_transaction_date'    THEN `k`.`f_transaction_date`
            WHEN 'factor_situated_at'         THEN `k`.`f_situated_at`
            WHEN 'factor_orientation'         THEN `k`.`f_orientation`
            WHEN 'factor_floor_no'            THEN `k`.`f_floor_no`
            WHEN 'factor_total_floor_no'      THEN `k`.`f_total_floor_no`
            WHEN 'factor_built_year'          THEN `k`.`f_built_year`
            WHEN 'factor_house_usage'         THEN `k`.`f_house_usage`
            WHEN 'factor_interior_decoration' THEN `k`.`f_interior_decoration`
            WHEN 'factor_building_structure'  THEN `k`.`f_building_structure`
            -- 🔴 只有案例 C 有专属取值列（53 行里 A 与 B **从未**互相不同）。
            --    若哪天 A 或 B 也要不同，给 _s41_grid 加 case_value_a / case_value_b
            --    两列、并在这个 COALESCE 里各加一个 WHEN 分支 —— **不要把共用列改掉**，
            --    共用列一改就是 49 行同时变，而 diff 里只看得到一行。
            ELSE COALESCE(CASE `k`.`slot` WHEN 3 THEN `g`.`case_value_c` END,
                          `g`.`case_value`)
        END
    END,
    `g`.`judgement_note`,
    NULL,
    NULL,
    @actor, NOW(), @actor, NOW(), b'0', @tenant_id
FROM `_s41_grid` `g`
CROSS JOIN `_s41_cases` `k`
WHERE NOT EXISTS (
    SELECT 1 FROM `_s41_existing` `e`
     WHERE `e`.`subject_id` = @subject_id
       AND `e`.`case_id`    = `k`.`case_id`
       AND `e`.`factor_key` = `g`.`factor_key`
);

SET @inserted = ROW_COUNT();

SELECT @inserted AS `本次插入行数_首次应212`, 212 - @inserted AS `跳过行数_已存在`;

-- =============================================================================
-- 7. 自检（🔴 交接文档 §9.7 的 8 条，逐条落在这里；每条都带**可见分母**）
-- =============================================================================

-- 7.1 行数 = 212（分母：53 项 × 4 列）
--     🔴 不是 159：估价对象自身那 53 行也要落库，它们是报告因素表左边那两列
--        （对象取值 / 对象系数）的唯一来源，`QlzgReportTableAssembler.fac()` 读的就是
--        case_id = 0 那一行的 subject_value。少这 53 行的表现是
--        「因素表的对象取值整列空白」，HTTP 200、无异常。
CREATE TEMPORARY TABLE `_assert_41_rowcount` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_rowcount`
SELECT IF((SELECT COUNT(*) FROM `qlzg_case_adjustment`
            WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
              AND `subject_id` = @subject_id) = 53 * 4, 1, NULL);
DROP TEMPORARY TABLE `_assert_41_rowcount`;

SELECT COUNT(*)                                   AS `本标的总行数_应212`,
       SUM((`case_id` = 0))                       AS `对象列_应53`,
       SUM((`case_id` = @case_id_a))              AS `案例A_应53`,
       SUM((`case_id` = @case_id_b))              AS `案例B_应53`,
       SUM((`case_id` = @case_id_c))              AS `案例C_应53`,
       SUM((`calculation_id` IS NULL))            AS `未绑定测算_应212`,
       SUM((`frozen_at` IS NULL))                 AS `未冻结_应212`,
       SUM((`ref_table_code` IS NULL))            AS `参考表编码留空_应212`
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id;

-- 7.2 系数区间：落在 [50, 200] 之外的行 = 0
--     🔴 判据来自**服务端回落常量**（COEFFICIENT_MIN_FALLBACK = 50 /
--        COEFFICIENT_MAX_FALLBACK = 200），**不是** param_schema 的 range：
--        53 个 factor_* 项一个 range 都没声明，而那 5 个 adj_* 项声明的 [0.5, 2.0]
--        守的是**连乘积**（差三个数量级）。按 [0.5,2.0] 写会把 102 判成超界。
CREATE TEMPORARY TABLE `_assert_41_coef_range` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_coef_range`
SELECT IF(COUNT(*) = 212
          AND SUM((`coefficient` IS NOT NULL
                   AND `coefficient` BETWEEN 50 AND 200)) = 212, 1, NULL)
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id;
DROP TEMPORARY TABLE `_assert_41_coef_range`;

SELECT COUNT(*) AS `系数非空行数_应212`,
       SUM((`coefficient` < 50 OR `coefficient` > 200)) AS `区间外行数_应0`,
       MIN(`coefficient`) AS `最小系数_应98`,
       MAX(`coefficient`) AS `最大系数_应102`,
       -- 🔴 服务端 validateCoefficient 还要求 stripTrailingZeros().scale() <= 4；
       --    本脚本写的都是整数，所以这一列应等于 212（scale 天然 <= 0）。
       --    列类型 decimal(12,4) 也装不下第 5 位小数（会静默四舍五入）。
       SUM((`coefficient` = ROUND(`coefficient`, 0))) AS `整数系数行数_应212`
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id;

-- 7.3 非 100 的格子恰好 10 个
--     🔴 **`case_id <> 0`，不能写成 `case_id IS NOT NULL`**：那一列 NOT NULL DEFAULT 0，
--        `IS NOT NULL` 对全部 212 行恒真 ⇒ 这条自检会把 7.4 要抓的东西一起吃进来，
--        而 7.4 恒为 0 行、永远绿 —— **两条自检同时失效**。
CREATE TEMPORARY TABLE `_assert_41_non100` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_non100`
SELECT IF((SELECT COUNT(*) FROM `qlzg_case_adjustment`
            WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
              AND `subject_id` = @subject_id
              AND `case_id` <> 0 AND `coefficient` <> 100) = 10, 1, NULL);
DROP TEMPORARY TABLE `_assert_41_non100`;

-- 7.3b 期望 0 行的检查必须配一条信息性查询（风险 #35）：把这 10 行列出来
SELECT `v`.`factor_sort` AS `sort`, `v`.`label` AS `因素`, `v`.`factor_group` AS `分组`,
       `v`.`chain_param_key` AS `修正链步`,
       CASE `a`.`case_id` WHEN @case_id_a THEN 'A'
                          WHEN @case_id_b THEN 'B'
                          WHEN @case_id_c THEN 'C' ELSE '?' END AS `实例`,
       `a`.`coefficient` AS `系数`, `a`.`case_value` AS `案例取值`,
       `a`.`subject_value` AS `对象取值`, `a`.`judgement_note` AS `理由`
  FROM `qlzg_case_adjustment` `a`
  JOIN `_s41_vocab` `v` ON `v`.`factor_key` = `a`.`factor_key`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id
   AND `a`.`case_id` <> 0 AND `a`.`coefficient` <> 100
 ORDER BY `v`.`factor_sort`, `a`.`case_id`;

-- 7.4 对象那一列（case_id = 0）53 行全是 100
--     🔴 服务端 `validateCoefficient` 对 SUBJECT_SELF 的要求是**恰好 100 或 null**，
--        裸 INSERT 绕过了它，所以这里补一条。写成 101 的话，
--        `subjectCategoryTotal` 会把对象列的合计也算成 101，
--        纸上就出现「估价对象 / 区位状况 100/101」这种自相矛盾的格子。
CREATE TEMPORARY TABLE `_assert_41_self_column` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_self_column`
SELECT IF((SELECT COUNT(*) FROM `qlzg_case_adjustment`
            WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
              AND `subject_id` = @subject_id AND `case_id` = 0) = 53
          AND (SELECT COUNT(*) FROM `qlzg_case_adjustment`
                WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
                  AND `subject_id` = @subject_id AND `case_id` = 0
                  AND `coefficient` <> 100) = 0, 1, NULL);
DROP TEMPORARY TABLE `_assert_41_self_column`;

SELECT COUNT(*) AS `对象列行数_应53`,
       SUM((`coefficient` = 100)) AS `其中系数为100_应53`,
       SUM((`case_value` IS NULL)) AS `其中case_value为空_应53`
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `subject_id` = @subject_id AND `case_id` = 0;

-- 7.5 🔴 **本脚本最重要的一条自检**：五个类别合计 C_k
--     `C_k = Σc_f − (n_k − 1) × 100` ≡ `100 + Σ(c_f − 100)`，与 xlsx 的合计行
--     （F35/F38/F49/F65/F91）同一个算式。
--     期望（§9.3 那张表逐字）：
--       类别        n_k |  A   |  B   |  C
--       交易情况      1  | 100  | 100  | 100
--       市场状况      2  | 100  | 100  | 100
--       权益状况     10  | 100  | 100  | 100
--       区位状况     15  | 103  | 101  |  98
--       实物状况     25  | 104  | 104  |  99
--     🔴 它照出的是「朝向 / 楼层 / 室内装修标准 归错了类别」这类错误 ——
--        那类错误在系数层面每一行都合法，报告照出、复核全绿、无异常。
--     ⚠️ 但它对「临街状况 ↔ 窗临景观 互换类别」是【聋的】：两者系数形状逐字相同
--        （102/102/100），互换后五个合计一个都不变。所以那两个键的 factor_group
--        **只能在 §2 读对**（读自 param_schema，「七、①」），没有任何自检能兜。
--     🔴 分组用 `chain_param_key`（5 组）而不是 `factor_group`（9 组）：
--        聚合器 `QlzgFactorAggregator.categoryTotal` 归的组是 chain_param_key，
--        xlsx 的合计行也是 5 个。按 factor_group 分只会得到 9 行、
--        其中 LOCATION_* 四行各自都是 100 —— 看着全绿，实则什么都没验。
--        9 组的分布在 7.5c 里另外打出来给人看。
--     🔴 每一项都加了括号（「七、③」）。
CREATE TEMPORARY TABLE `_s41_ck` (
    `slot`            tinyint NOT NULL,
    `chain_param_key` varchar(32) COLLATE utf8mb4_unicode_ci NOT NULL,
    `n_k`             int NOT NULL,
    `c_k`             decimal(12,4) NOT NULL,
    PRIMARY KEY (`slot`, `chain_param_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s41_ck` (`slot`, `chain_param_key`, `n_k`, `c_k`)
SELECT `k`.`slot`, `v`.`chain_param_key`, COUNT(*),
       SUM(`a`.`coefficient`) - (COUNT(*) - 1) * 100
  FROM `qlzg_case_adjustment` `a`
  JOIN `_s41_vocab` `v` ON `v`.`factor_key` = `a`.`factor_key`
  JOIN `_s41_cases` `k` ON `k`.`case_id`    = `a`.`case_id`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id
   AND `k`.`slot` > 0
 GROUP BY `k`.`slot`, `v`.`chain_param_key`;

-- 7.5b 五个类别 × 三个案例的合计（信息性，与上面那张期望表对眼）
SELECT `c`.`chain_param_key` AS `修正链步`,
       MAX((CASE WHEN `c`.`slot` = 1 THEN `c`.`n_k` END)) AS `项数`,
       MAX((CASE WHEN `c`.`slot` = 1 THEN `c`.`c_k` END)) AS `C_A_应`,
       MAX((CASE WHEN `c`.`slot` = 2 THEN `c`.`c_k` END)) AS `C_B_应`,
       MAX((CASE WHEN `c`.`slot` = 3 THEN `c`.`c_k` END)) AS `C_C_应`,
       CASE `c`.`chain_param_key`
            WHEN 'adj_transaction' THEN '100/100/100'
            WHEN 'adj_market_time' THEN '100/100/100'
            WHEN 'adj_equity'      THEN '100/100/100'
            WHEN 'adj_location'    THEN '103/101/98'
            WHEN 'adj_physical'    THEN '104/104/99'
       END AS `期望A_B_C`
  FROM `_s41_ck` `c`
 GROUP BY `c`.`chain_param_key`
 ORDER BY FIELD(`c`.`chain_param_key`, 'adj_transaction','adj_market_time','adj_equity',
                                        'adj_location','adj_physical');

CREATE TEMPORARY TABLE `_assert_41_ck` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_ck`
SELECT IF(COUNT(*) = 15
          AND SUM((`c`.`c_k` = CASE CONCAT(`c`.`chain_param_key`, ':', `c`.`slot`)
                    WHEN 'adj_transaction:1' THEN 100
                    WHEN 'adj_transaction:2' THEN 100
                    WHEN 'adj_transaction:3' THEN 100
                    WHEN 'adj_market_time:1' THEN 100
                    WHEN 'adj_market_time:2' THEN 100
                    WHEN 'adj_market_time:3' THEN 100
                    WHEN 'adj_equity:1'      THEN 100
                    WHEN 'adj_equity:2'      THEN 100
                    WHEN 'adj_equity:3'      THEN 100
                    WHEN 'adj_location:1'    THEN 103
                    WHEN 'adj_location:2'    THEN 101
                    WHEN 'adj_location:3'    THEN 98
                    WHEN 'adj_physical:1'    THEN 104
                    WHEN 'adj_physical:2'    THEN 104
                    WHEN 'adj_physical:3'    THEN 99
                    ELSE NULL END)) = 15
          AND SUM((`c`.`n_k` = CASE `c`.`chain_param_key`
                    WHEN 'adj_transaction' THEN 1
                    WHEN 'adj_market_time' THEN 2
                    WHEN 'adj_equity'      THEN 10
                    WHEN 'adj_location'    THEN 15
                    WHEN 'adj_physical'    THEN 25
                    ELSE -1 END)) = 15,
          1, NULL)
  FROM `_s41_ck` `c`;
DROP TEMPORARY TABLE `_assert_41_ck`;

-- 7.5c 九个分组的分布（信息性）—— 🔴 这一条是「临街状况 ↔ 窗临景观」唯一的可见处
--      期望：TRANSACTION 1 / MARKET_TIME 2 / EQUITY 10 / LOCATION_POSITION 6 /
--            LOCATION_TRAFFIC 4 / LOCATION_ENVIRONMENT 3 / LOCATION_FACILITY 2 /
--            LAND 5 / BUILDING 20，合计 53；
--            非 100 的格子 5 个落在 LOCATION_POSITION、5 个落在 BUILDING。
SELECT `v`.`factor_group` AS `分组`, `v`.`chain_param_key` AS `修正链步`,
       COUNT(*) AS `项数`,
       SUM((`a`.`case_id` <> 0 AND `a`.`coefficient` <> 100)) AS `非100格子数`
  FROM `qlzg_case_adjustment` `a`
  JOIN `_s41_vocab` `v` ON `v`.`factor_key` = `a`.`factor_key`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id
 GROUP BY `v`.`factor_group`, `v`.`chain_param_key`
 ORDER BY MIN(`v`.`factor_sort`);

-- 7.6 孤儿行 = 0：每一个 factor_key 都能在 param_schema 的因素项集里找到
--     🔴 **不用 JSON_SEARCH**（`_` 是 LIKE 通配符，本项目的键名全是 factor_xxx，
--        于是 `factor_floor_no` 会匹配上 `factor_total_floor_no`，检查恒绿 —— 「七、⑤」）。
--     🔴 孤儿行是一条**完全合法**的数据，任何一处都不会报错，而它会凭空改掉类别合计
--        （实测 C_k 102 → 132、修正系数 0.9804 → 0.7576，评估值低约 23%，
--        两个值都在 range [0.5,2.0] 之内）。所以聚合方必须按声明项集来收，
--        而这一条自检证明**数据侧**没有喂给它任何多余的东西。
CREATE TEMPORARY TABLE `_assert_41_no_orphan` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_no_orphan`
SELECT IF((SELECT COUNT(*) FROM `qlzg_case_adjustment` `a`
            WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
              AND `a`.`subject_id` = @subject_id
              AND NOT EXISTS (SELECT 1 FROM `_s41_vocab` `v`
                               WHERE `v`.`factor_key` = `a`.`factor_key`)) = 0
          AND (SELECT COUNT(DISTINCT `a`.`factor_key`) FROM `qlzg_case_adjustment` `a`
                WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
                  AND `a`.`subject_id` = @subject_id) = 53, 1, NULL);
DROP TEMPORARY TABLE `_assert_41_no_orphan`;

SELECT COUNT(DISTINCT `a`.`factor_key`) AS `本标的用到的键数_应53`,
       (SELECT COUNT(*) FROM `_s41_vocab`) AS `param_schema声明的因素项_应53`
  FROM `qlzg_case_adjustment` `a`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id AND `a`.`subject_id` = @subject_id;

-- 7.7 🔴 取值与理由一格不空（这一条决定阶段 6 会不会停在最后一步）
--     212 个 subject_value + 159 个 case_value（对象列的 case_value **刻意**为 NULL）
--     + 212 个 judgement_note。
--     空一格取值的后果：`QlzgReportTableAssembler.factorRow` 印【缺值】，
--     R55（BLOCK）命中 ⇒ 报告定不了稿；而渲染方**刻意不**用 NO_DIFFERENCE 补位
--     （聚合方补、渲染方不补 —— 补位会让「评估师没填」与「两边无差异」在纸上长得一样）。
--     空一格理由的后果：R36「有没有依据」在因素级失去落点，而这一列是
--     质询现场唯一能回答「凭什么这个案例的朝向比标的差 2%」的东西。
CREATE TEMPORARY TABLE `_assert_41_values_present` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_values_present`
SELECT IF(COUNT(*) = 212
          AND SUM((`subject_value` IS NOT NULL
                   AND CHAR_LENGTH(TRIM(`subject_value`)) > 0)) = 212
          AND SUM((`judgement_note` IS NOT NULL
                   AND CHAR_LENGTH(TRIM(`judgement_note`)) > 0)) = 212
          AND SUM(((`case_id` = 0 AND `case_value` IS NULL)
                   OR (`case_id` <> 0 AND `case_value` IS NOT NULL
                       AND CHAR_LENGTH(TRIM(`case_value`)) > 0))) = 212, 1, NULL)
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id;
DROP TEMPORARY TABLE `_assert_41_values_present`;

SELECT COUNT(*) AS `总行数_应212`,
       SUM((`subject_value` IS NOT NULL AND CHAR_LENGTH(TRIM(`subject_value`)) > 0)) AS `对象取值非空_应212`,
       SUM((`case_id` <> 0 AND `case_value` IS NOT NULL
            AND CHAR_LENGTH(TRIM(`case_value`)) > 0))                                AS `案例取值非空_应159`,
       SUM((`case_id` = 0 AND `case_value` IS NULL))                                 AS `对象列取值留空_应53`,
       SUM((`judgement_note` IS NOT NULL AND CHAR_LENGTH(TRIM(`judgement_note`)) > 0)) AS `理由非空_应212`,
       MAX(CHAR_LENGTH(`subject_value`)) AS `最长对象取值`,
       MAX(CHAR_LENGTH(`case_value`))    AS `最长案例取值`,
       MAX(CHAR_LENGTH(`judgement_note`)) AS `最长理由_上限500`
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id;

-- 7.8 🔴 系数为 100 的**依据**：那几行两边取值确实逐字相同
--     这一条是「四、」末段承诺的补偿闸。三件事：
--       ① 建筑结构：对象侧是字面量 '钢混'（attrs 里没有这个键），三个案例读 structure。
--          若哪天脚本 40 把它改成 '框架'，这一行的 100 就**没有依据**了 ——
--          而纸上照样印「钢混 / 钢混 / 钢混 / 钢混，系数 100」，看不出来。
--       ② 建成年代：三个案例与对象都是 2010 ⇒ xlsx 的 F122 = 0 ⇒ F124 = 100。
--          🔴 推论（阶段 5 的硬义务）：**R51（建成年代三处一致，BLOCK）在种子数据上
--          【不会命中】** —— 它的判据是「case.builtYear != subject.builtYear 而该案例的
--          『建成时间』系数 == 100」，左边那个不等式在这批数据上恒假。
--          所以 R51 的反向变异必须自己造一个建成年不同的案例，确认命中，再改回来。
--          **只做「不命中」等于没验证**（风险 #8）。
--       ③ 总层数：三个案例 floor_info 的尾段与对象的 total_floor 逐字相同（4.2 已断言），
--          这里再从**落库后的行**上核一次，因为 4.2 核的是临时表。
CREATE TEMPORARY TABLE `_assert_41_same_value_backs_100` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_same_value_backs_100`
SELECT IF(COUNT(*) = 3
          AND SUM((`a`.`factor_key` = 'factor_building_structure'
                   AND `a`.`coefficient` = 100
                   AND `a`.`case_value` = @subj_structure
                   AND `a`.`subject_value` = @subj_structure)) = 1
          AND SUM((`a`.`factor_key` = 'factor_built_year'
                   AND `a`.`coefficient` = 100
                   AND `a`.`case_value` = @subj_built_year_text
                   AND `a`.`subject_value` = @subj_built_year_text)) = 1
          AND SUM((`a`.`factor_key` = 'factor_total_floor_no'
                   AND `a`.`coefficient` = 100
                   AND `a`.`case_value` = @subj_total_floor_text
                   AND `a`.`subject_value` = @subj_total_floor_text)) = 1,
          1, NULL)
  FROM `qlzg_case_adjustment` `a`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id
   AND `a`.`case_id` = @case_id_a
   AND `a`.`factor_key` IN ('factor_building_structure','factor_built_year',
                            'factor_total_floor_no');
DROP TEMPORARY TABLE `_assert_41_same_value_backs_100`;

SELECT `a`.`factor_key` AS `因素键`, `v`.`label` AS `因素`,
       `a`.`subject_value` AS `对象取值`, `a`.`case_value` AS `案例取值`,
       `a`.`coefficient` AS `系数`
  FROM `qlzg_case_adjustment` `a`
  JOIN `_s41_vocab` `v` ON `v`.`factor_key` = `a`.`factor_key`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id
   AND `a`.`factor_key` IN ('factor_building_structure','factor_built_year',
                            'factor_total_floor_no','factor_floor_no',
                            'factor_interior_decoration','factor_situated_at',
                            'factor_transaction_date','factor_house_usage',
                            'factor_orientation')
 ORDER BY `v`.`factor_sort`, `a`.`case_id`;

-- 7.9 朝向那一行的理由里必须有参照件那句排序口径（逐字）
--     🔴 这一条钉的是「三、④」那个措辞纪律**没有把依据也一起改掉**：
--        xlsx N54 那句「正南>东南>西南>正东>东北>正北/正西>西北」是这一行 98 的全部依据，
--        而 `QlzgCaseAdjustmentServiceImplTest` 也钉着同一句字符串。
--        本脚本在它后面**追加**了案例判断（不替换），所以判据用 LOCATE 而不是 =。
CREATE TEMPORARY TABLE `_assert_41_orientation_note` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_41_orientation_note`
SELECT IF(COUNT(*) = 4
          AND SUM((LOCATE('正南>东南>西南>正东>东北>正北/正西>西北', `judgement_note`) > 0)) = 4,
          1, NULL)
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id
   AND `factor_key` = 'factor_orientation';
DROP TEMPORARY TABLE `_assert_41_orientation_note`;

-- 7.10 入库前扫描（计划 F 的铁律）：这 212 行里不得出现 18 位身份证号形状，
--      也不得残留参照件的真楼盘名 / 真地址
--      🔴 参照件里有真身份证号与真楼盘名，本脚本逐格虚构化过；这一条是机器化的兜底。
--         命中即停 —— 真实身份证号进 git 历史是不可逆的。
--      🔴 真名扫描比脚本 40 的 6.14 多一条：41 的 case_value 有 9 个键是从
--         `qlzg_case` / `qlzg_subject` 的行里**读**出来的，不是本脚本的字面量 ——
--         上游若漏了一个真名，本脚本会把它复制进 212 行里的 159 行。
--      🔴 模式串收进一个变量：阶段 6 步骤 2 那道 `grep -rn '四季豪廷\|龙腾二路'`
--         是「命中即停」的，而这三处 REGEXP 各写一遍会让本脚本自己变成 3 个命中点
--         （脚本 40 accepted 的命中数是 2，两处都是注释）。映射表将来加词条只改这一行。
SELECT COUNT(*) AS `疑似身份证号命中数_期望0`
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id
   AND (   `subject_value`  REGEXP '[0-9]{17}[0-9Xx]'
        OR `case_value`     REGEXP '[0-9]{17}[0-9Xx]'
        OR `judgement_note` REGEXP '[0-9]{17}[0-9Xx]');

SET @s41_real_name_pat = '四季豪廷|龙腾二路|郫筒镇';

SELECT COUNT(*) AS `参照件真名残留_期望0`
  FROM `qlzg_case_adjustment`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id AND `subject_id` = @subject_id
   AND (   `subject_value`  REGEXP @s41_real_name_pat
        OR `case_value`     REGEXP @s41_real_name_pat
        OR `judgement_note` REGEXP @s41_real_name_pat);

-- 7.11 最终形状：整张因素表按纸上的样子打出来（53 行，人眼过一遍）
--      🔴 这一条**就是**报告「可比因素比较及修正表」的数据侧预览：
--         因素名与顺序来自 param_schema（label / factor_sort），
--         对象取值来自 case_id = 0 那一行，三个案例各两列。
--         与渲染方的唯一差别是渲染方还会插 6 个分组小标题行与 5 个类别合计行。
SELECT `v`.`factor_sort` AS `sort`, `v`.`label` AS `因素`, `v`.`factor_group` AS `分组`,
       MAX((CASE WHEN `a`.`case_id` = 0          THEN `a`.`subject_value` END)) AS `对象取值`,
       MAX((CASE WHEN `a`.`case_id` = 0          THEN `a`.`coefficient`   END)) AS `对象系数`,
       MAX((CASE WHEN `a`.`case_id` = @case_id_a THEN `a`.`case_value`    END)) AS `A取值`,
       MAX((CASE WHEN `a`.`case_id` = @case_id_a THEN `a`.`coefficient`   END)) AS `A系数`,
       MAX((CASE WHEN `a`.`case_id` = @case_id_b THEN `a`.`case_value`    END)) AS `B取值`,
       MAX((CASE WHEN `a`.`case_id` = @case_id_b THEN `a`.`coefficient`   END)) AS `B系数`,
       MAX((CASE WHEN `a`.`case_id` = @case_id_c THEN `a`.`case_value`    END)) AS `C取值`,
       MAX((CASE WHEN `a`.`case_id` = @case_id_c THEN `a`.`coefficient`   END)) AS `C系数`
  FROM `qlzg_case_adjustment` `a`
  JOIN `_s41_vocab` `v` ON `v`.`factor_key` = `a`.`factor_key`
 WHERE `a`.`deleted` = b'0' AND `a`.`tenant_id` = @tenant_id
   AND `a`.`subject_id` = @subject_id
 GROUP BY `v`.`factor_sort`, `v`.`label`, `v`.`factor_group`
 ORDER BY `v`.`factor_sort`;

-- =============================================================================
-- 8. 收尾
-- =============================================================================
SELECT
    @inserted                                                        AS `本次插入`,
    (SELECT COUNT(*) FROM `qlzg_case_adjustment` WHERE `deleted` = b'0') AS `因素明细_总量`,
    (SELECT COUNT(*) FROM `qlzg_case_adjustment` WHERE `deleted` = b'0'
                                       AND `tenant_id` = @tenant_id) AS `因素明细_本租户`,
    (SELECT COUNT(*) FROM `qlzg_case_adjustment` WHERE `deleted` = b'0'
                                       AND `frozen_at` IS NOT NULL)  AS `已冻结_应为0`,
    (SELECT COUNT(*) FROM `qlzg_case` WHERE `deleted` = b'0')        AS `案例_总量_应仍为13`;

-- 🔴 显式清掉六张工作表：不清的话，**同一个会话里**重跑本脚本会在 §2 的
--    CREATE TEMPORARY TABLE 上死掉（Table already exists），而操作者想验的恰恰是
--    「重跑插 0 行」那道幂等闸 —— 它于是永远验不到，只会看到一句看起来像环境问题的报错。
--    跨会话（重新连一次 mysql）不受影响，TEMPORARY 表本来就随连接消失。
DROP TEMPORARY TABLE IF EXISTS `_s41_vocab`;
DROP TEMPORARY TABLE IF EXISTS `_s41_grid`;
DROP TEMPORARY TABLE IF EXISTS `_s41_non100`;
DROP TEMPORARY TABLE IF EXISTS `_s41_cases`;
DROP TEMPORARY TABLE IF EXISTS `_s41_existing`;
DROP TEMPORARY TABLE IF EXISTS `_s41_ck`;

COMMIT;

-- -----------------------------------------------------------------------------
-- 九、跑完之后
--
--    ① 🔴 **不需要重启后端**：qlzg_case_adjustment 没有缓存
--       （品类定义才有 —— 脚本 44/46/47/48 要重启，本脚本不动品类）。
--    ② 🔴 **幂等验收（§9.7 第 7 条）不能在脚本里做**：脚本没法重跑自己。
--       跑法：紧接着**在同一个会话外**再执行一遍本文件，
--       期望 §6 打出 `本次插入行数 = 0`、§5.1 打出 `已存在_将跳过 = 212`，
--       且 §7.1 仍然是 212 行（不是 424 行）。
--       🔴 判据是「真·空更新」，不是「插了 212 行又删了」——
--         后一种会换掉全部 212 行的 `id` 与 `create_time`，审计链断在这一格里。
--    ③ 下一个脚本是 **42**（话术种子 2.0，已写好），再下一个是 **43**
--       （R49–R55 七条复核规则 + 8 个事实键，阶段 5，**尚未写**）。
--    ④ 阶段 6 的相关义务：
--       (a) 参数确认页那 5 个预填值应是 adj_location = 0.99380000、
--           adj_physical = 0.97770000，其余三步 = 1.00000000
--           （`representative()` 是三个案例系数的算术平均）——
--           🔴 这两个数与**脚本 39 的 dry-run 回读逐字相同**，是 39 与 41 之间
--           唯一的一条交叉验证；对不上就是这两个脚本之一被改过。
--       (b) 报告的因素表应印 53 行 + 6 个分组小标题 + 5 个类别合计，
--           对象列合计一律 100/100，三个案例的合计是 100/100/100/103/104（A）、
--           100/100/100/101/104（B）、100/100/100/98/99（C）。
--       (c) 🔴 一旦在界面上改过任何一格，`QlzgCaseAdjustmentServiceImpl` 会把
--           相关测算标成 STALE；而 `frozen_at` 一旦非空就**不可变** ——
--           解锁判据是标的级的（该标的名下没有任何非 DRAFT 报告）。
--           所以阶段 6 的顺序必须是：录/核因素明细 → 参数确认（冻结）→ 测算 → 出报告，
--           出完报告再想改这 212 格就只能改库了。
-- -----------------------------------------------------------------------------
