-- =============================================================================
-- 启凌智估（qlzg）增量脚本 12：召回层号更正 + total_max 更正 + 硬过滤索引
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》
--          §11.2.1（六层召回，唯一给出 hard 标记的那份）
--          §11.2.4（打分表十二项、各档分值、确定性纪律）
--          §15.4（性能验收：1 万条量级 ≤ 800 ms）
--          脚本 06 第 604–616 行（六层的实际种子，layer 1…6 逐字）
--          QlzgCaseMapper#selectRecallCandidates（硬过滤的真实 WHERE 与真实排序）
--          QlzgCaseScorer（total_max 由 Item#maxScore() 现算，从不读库里那个数）
-- 前置依赖：03（qlzg_case / qlzg_category 建表）、06（品类五要素种子）
-- 迭代：I2（I2-c 六层召回前 3 层 + 确定性打分引擎）
--
-- -----------------------------------------------------------------------------
-- 🔴 为什么是新增一个脚本，而不是回头改 03 / 06
-- -----------------------------------------------------------------------------
-- 纪律见 agents.md 与脚本 11 头部：增量脚本只能往前走。03 与 06 都已在本地库跑过，
-- 回头改它们会制造「表存在、但形状是旧的」这个静默状态 ——
-- 而那正是 03 的 CREATE TABLE 刻意不带 IF NOT EXISTS 要拦住的东西。
-- 这条纪律对**注释**与**种子数据**同样适用（脚本 11 已经开过这个先例）。
--
-- -----------------------------------------------------------------------------
-- 🔴 本脚本改的三类东西，失败模式各不相同，别混为一谈
-- -----------------------------------------------------------------------------
-- 第 1 节（层号注释）：**纯文档**。改错了不会有任何运行期表现，
--   但不改的代价是下一个人照列注释去 SQL 里加过滤条件。
-- 第 2 节（total_max）：**数据**。🔴 打分器从来不读它（QlzgCaseScorer 用
--   Item#maxScore() 现算），所以库里那个 165 现在不影响任何一次召回。
--   要改的理由是它会被**人**读：品类详情页、I3 的得分率展示、
--   以及将来任何一个「照库里的 total_max 算得分率」的新消费方。
-- 第 3 节（索引）：**形状**。这是本脚本唯一有运行期后果的一节，
--   也是唯一一节「不改就一直慢」的。
-- =============================================================================

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 1. 🔴 更正 qlzg_case 六列 + 两个索引的「召回第 N 层」标注
-- -----------------------------------------------------------------------------
-- 脚本 03 建表时照的是 §11.2.1 那张表的**行序**，但把层号写错了一半：
--
--     列                03 写的        §11.2.1 / 脚本 06 实际
--     city_code         第 1 层        第 1 层   ✅
--     district_code     第 1 层        第 1 层，但**实现里是打分项不是过滤** ⚠️
--     location          空间召回第 2 层 第 6 层   ❌
--     purpose           第 3 层        第 2 层   ❌
--     right_type        第 5 层        第 3 层   ❌
--     transaction_date  时点窗第 4 层   第 5 层   ❌
--     idx_recall        第 1、3 层      ——       ❌
--     idx_transaction_date 第 4 层      ——       ❌
--
-- 🔴 取 §11.2.1 / 脚本 06 为准，理由是它俩是唯一给出 `hard` 标记的那份，
--    而 hard / soft 直接决定「市场不活跃区域会不会召回 0 条」——
--    那是闸 B 与 R48 的分界线，不是排版问题。
--
-- 🔴🔴 district_code 那一行不是「层号写错」，是**语义被实现改掉了**，
--    而这条更正比其余五条加起来都重要。
--    §11.2.1 把 city_code 与 district_code 都列在第 1 层且都标 hard=true，
--    而 §11.2.4 的打分表里同时有一项「辖区相同 +20」。这两处不可能同时成立：
--    若区县是硬过滤，则召回结果里每一条的区县都相同，「辖区相同 +20」
--    对所有候选**恒成立** —— 一个恒成立的打分项等于没有这一项，
--    而它在权重表里占着 20 分，会把 total_max 撑大、让其余各项的相对权重全部失真
--    （同小区的 +40 从「最高一档」变成「不到一半」）。
--    实现取的是「**城市硬过滤 + 区县打分**」（QlzgCaseMapper#selectRecallCandidates
--    的 WHERE 里只有 city_code，没有 district_code），完整理由写在那个方法的注释里。
--    ⚠️ 所以照 03 的列注释去「补上漏掉的 district_code 硬过滤」，
--       会同时废掉一个打分项并扭曲整张权重表，而它**不报错、名次也看着正常**
--       （每一条都同样少拿 20 分）。这正是本仓一直在警告的那类静默故障。
--
-- 🔴 顺带把**三个命名空间**写进列注释。这是 I2-c 落地时最容易踩的一个坑：
--    打分表里的 `field` 是**事实键**，既不是标的侧 attrs 的键、也不是案例侧的列名，
--    而三者在四处对不上：
--        事实键           标的侧 attrs        案例侧列
--        usage            usage               purpose        ← 名字不同
--        geo_location     geo_location        location       ← 名字不同
--        floor_band       由 floor_no+total_floor 推   由 floor_info 原文解析  ← 两侧都是派生
--        price_restored   （不存在）           real_price_restored IS NOT NULL
--    照列名直接读事实键的话，`usage` 与 `geo_location` 读到 null，
--    于是「用途 +?」与「空间距离 +15」**两项永远 0 分**，
--    而 score_detail 里它们记的是 SKIP，看起来像「标的没填」——
--    排查会一路走到前端表单，而真正错的是取值那一行。
--
-- 🔴 MODIFY COLUMN 会把没写的属性一起重置（脚本 11 已记过这条），
--    所以这里逐列重写完整定义，只动 COMMENT。形状取自 03，已与线上库核对一致。
ALTER TABLE `qlzg_case`
    MODIFY COLUMN `city_code` varchar(16) NULL DEFAULT NULL
        COMMENT '城市码。🔴 召回第 1 层的**唯一**硬过滤列（QlzgCaseMapper#selectRecallCandidates 的 WHERE 里第 1 层只有它）。事实键就叫 city_code，三个命名空间在这一列上同名',
    MODIFY COLUMN `district_code` varchar(16) NULL DEFAULT NULL
        COMMENT '区县码。🔴🔴 更正脚本 03：它在 §11.2.1 的第 1 层里标 hard=true，但**实现里不是硬过滤，而是打分项**「辖区相同 +20」——两处不可能同时成立：若区县硬过滤，则候选里每条区县都相同，+20 恒成立，等于没有这一项，而它占着 20 分会把 total_max 撑大、让其余各项相对权重失真（同小区 +40 从最高一档变成不到一半）。⚠️ 所以别照 03 的旧注释「补上漏掉的 district_code 硬过滤」：那会同时废掉一个打分项并扭曲整张权重表，且不报错、名次看着也正常',
    MODIFY COLUMN `location` json NULL
        COMMENT '{lng, lat}。🔴 更正脚本 03：空间召回是第 **6** 层（软过滤，≤3 km 降权而非排除），不是第 2 层。🔴 事实键叫 geo_location，与列名**不同**——照列名读事实键会让「空间距离 +15」永远 0 分，而 score_detail 记的是 SKIP，看着像标的没填经纬度',
    MODIFY COLUMN `purpose` varchar(32) NULL DEFAULT NULL
        COMMENT '用途：住宅 / 商业 / 办公 / 工业。🔴 更正脚本 03：召回第 **2** 层（硬过滤），不是第 3 层。🔴 事实键叫 usage，与列名**不同**——照列名读事实键会让这一项永远 0 分',
    MODIFY COLUMN `right_type` varchar(32) NULL DEFAULT NULL
        COMMENT '🔴 权利性质：出让 / 划拨 / 集体。🔴 更正脚本 03：召回第 **3** 层（硬过滤），不是第 5 层；划拨需在报告中披露限制。⚠️ 这一层是**严格**过滤，NULL 行一律排除（SQL 里 NULL = 划拨 为假）：划拨地与出让地的价格口径差 30%–50%，宁可召回少一条触发 R48 走受限披露，也不要一条口径不明的案例混进比较法',
    MODIFY COLUMN `transaction_date` date NULL DEFAULT NULL
        COMMENT '成交日期。🔴 更正脚本 03：时点窗是召回第 **5** 层（软过滤），不是第 4 层；且它**不在 SQL 里过滤**，降权在 Java 侧打分器里做（「超范围降权」而不是「排除」，见 selectRecallCandidates 的注释）。🔴 本列同时是召回候选集与台账分页的排序首键（transaction_date DESC, id DESC）——两处必须同一条口径，否则「列表页第 1 行」与「召回第 1 名」在评估师眼里对不上，而 R48 判的是召回条数、评估师数的是列表页',
    MODIFY COLUMN `floor_info` varchar(64) NULL DEFAULT NULL
        COMMENT '楼层信息（AdjustmentChain 的修正因子输入）。🔴 补充脚本 03：它还有第二个消费方——事实键 floor_band（打分项「楼层段相同 +5」）由本列的原文解析得出，解析式刻意收窄成 ^\\s*(\\d{1,3})\\s*/\\s*(\\d{1,3})\\s*$，「中楼层」这类**不带数字**的写法一律不解析。理由是同一个「中楼层」在 6 层楼与 33 层楼里指的不是同一件事，宽解析会给一条不可比的案例白送 5 分，而窄解析的代价只是少拿 5 分';

-- 🔴 两个索引的注释同样漂了层号。改索引注释没有「只改注释」的语法，
--    必须 DROP + ADD，而 DROP + ADD 就必须把列清单与排序方向逐字重写 ——
--    漏一列不会报错，只会让索引静默变窄。列清单取自 03，已与线上库核对一致。
--
-- ⚠️ idx_recall **保留原样**（含 district_code），只改注释：
--    它服务的是台账分页里「按区县筛」那一条路径（selectVisiblePage 的
--    eqIfPresent(district_code)），而那条路径上 district_code 是有值的。
--    召回走的是下面第 3 节新建的 idx_recall_hard。两个索引各有其主，不合并。
ALTER TABLE `qlzg_case`
    DROP INDEX `idx_recall`,
    ADD INDEX `idx_recall` (`case_kind` ASC, `city_code` ASC, `district_code` ASC, `purpose` ASC) USING BTREE
        COMMENT '🔴 更正脚本 03：本索引服务的是【台账分页按区县筛】，不是召回。召回的四个等值谓词是 case_kind/city_code/purpose/right_type，district_code 夹在中间会让 purpose 用不上索引前缀（实测 EXPLAIN 只绑到 const,const 两个），召回走 idx_recall_hard';

ALTER TABLE `qlzg_case`
    DROP INDEX `idx_transaction_date`,
    ADD INDEX `idx_transaction_date` (`transaction_date` ASC) USING BTREE
        COMMENT '🔴 更正脚本 03：第 5 层（不是第 4 层），且该层**不在 SQL 里过滤**，所以本索引不是给过滤用的，是给 ORDER BY transaction_date DESC 用的';

-- -----------------------------------------------------------------------------
-- 2. 🔴 更正 qlzg_category.case_score_weights.total_max：165 → 158
-- -----------------------------------------------------------------------------
-- 脚本 06 第 623 行灌的是 165，而十二项各自的**最高档**加起来是 158：
--
--     SAME_COMMUNITY    EQ 40                → 40
--     SAME_DISTRICT     EQ 20                → 20
--     DATE_DIFF         20 / 12 / 5 / 0      → 20
--     AREA_DIFF         15 / 8 / 3 / 0       → 15
--     DISTANCE          15 / 10 / 5 / 0      → 15
--     SAME_ORIENTATION  EQ 5                 →  5
--     SAME_DECORATION   EQ 5                 →  5
--     SAME_FLOOR_BAND   EQ 5                 →  5
--     SAME_RIGHT_TYPE   EQ 10                → 10
--     PRICE_RESTORED    NOT_NULL 5           →  5
--     IS_VERIFIED       TRUE 10              → 10
--     SOURCE_QUALITY    IN 8                 →  8
--                                            ----
--                                            158
--
-- 🔴 165 与 158 差 7，而 7 不是任何一项的分值，也不是一档与下一档的差 ——
--    它就是灌种子时手算错了。没有任何机制会发现：JSON 是合法的、
--    十二项都在、每一项的档位都单调，解析校验一律通过。
--
-- 🔴🔴 为什么现在必须改，即使打分器**从来不读**这个数：
--    QlzgCaseScorer 用 Item#maxScore() 逐项现算 total_max（见 declaredTotalMax），
--    所以召回面板上那个分母现在是对的。要改的理由是它会被**人**和**未来的代码**读：
--    ① 品类详情页把整个 case_score_weights 原样回显，评估师看到的是 165；
--    ② I3 要展示「本次测算用了 N 条案例、平均得分率 X%」，那个分母若取自库里就是 165；
--    ③ 一个「得分率 ≥ 80% 才算可比」这类将来的规则，会照着库里的数算。
--    两条口径并存（代码算 158、库里写 165）就是本仓一直在警告的那种漂移，
--    而它漂移时**不报错**，表现是两个页面上的百分比对不上，
--    排查的人只会怀疑其中一个。
--
-- 🔴 只改 tenant_id = 0 的平台预置行。机构自建品类（tenant_id <> 0）的
--    total_max 是它自己那份权重表的属性，MVP 里品类只读（QlzgCategoryController
--    只有 GET），所以此刻全库只有这一行；WHERE 里仍然写上条件，
--    是为了让本脚本在「已经有机构自建品类」的库上重跑时不去动别人的数。
--
-- ⚠️ JSON_REPLACE 而不是重新灌整个 JSON：整个 case_score_weights 有 50 行，
--    重写一遍就会把「只改一个数」变成「有机会顺手改掉别的」，
--    而 review 时看不出改了哪一处。JSON_REPLACE 的路径写错会静默无操作
--    （路径不存在时 REPLACE 不报错），所以第 4 节的自检是**必须**跑的。
UPDATE `qlzg_category`
SET `case_score_weights` = JSON_REPLACE(`case_score_weights`, '$.total_max', 158)
WHERE `deleted` = b'0'
  AND `tenant_id` = 0
  AND JSON_EXTRACT(`case_score_weights`, '$.total_max') = 165;

-- 🔴 更正 qlzg_category.case_recall_layers 的列注释：03 写了一个不存在的形状
-- 03 第 193 行写的是「每层 {field, op, weight}」。
-- 脚本 06 灌的真实形状是 {layer, field, op, hard, ratio|months|meters, note}：
--   ① 没有 `weight` 这个键 —— 六层召回**不加权**，前三层是硬过滤（进 WHERE）、
--      后三层是「超范围降权」，而降权发生在打分表那十二项里，不在层定义里。
--      两份权重（层上的、打分项上的）会漂，而 §11.2.4 明写权重只在
--      case_score_weights 一张表里。
--   ② 阈值键是**按算子分名**的（BETWEEN_RATIO 用 ratio、
--      GE_MONTHS_BEFORE_BASE 用 months、ST_DISTANCE_SPHERE 用 meters），
--      不是一个统一的 threshold。读取方见 QlzgCaseRecallLayer#threshold()，
--      它按算子去取对应那一个键。
-- 🔴 照 03 的旧注释实现读取，得到的是一个恒为 null 的 weight，
--    而「层没有权重」与「层权重是 0」在降权语义下**不可区分** ——
--    于是后三层要么整层失效（召回变宽、没有提示）、要么被当成权重 0 参与一个
--    谁也没定义过的加权求和。两种都不报错。
ALTER TABLE `qlzg_category`
    MODIFY COLUMN `case_recall_layers` json NULL
        COMMENT '🔴 召回层定义（有序数组，每层 {layer, field, op, hard, ratio|months|meters, note}）。🔴 更正脚本 03：形状不是 {field, op, weight}——本表**没有** weight 键，六层不加权（前三层进 WHERE 硬过滤，后三层是「超范围降权」，而降权落在 case_score_weights 那十二项里，不在层定义里；两份权重必漂，§11.2.4 明写权重只在 case_score_weights 一张表）。🔴 阈值键按算子分名：BETWEEN_RATIO→ratio、GE_MONTHS_BEFORE_BASE→months、ST_DISTANCE_SPHERE→meters，读取方 QlzgCaseRecallLayer#threshold() 按算子取对应那一个。🔴 field 是**事实键**不是列名（usage→purpose、geo_location→location、floor_band 两侧都是派生），对照表见 qlzg_case 各列注释';

-- -----------------------------------------------------------------------------
-- 3. 🔴 补召回硬过滤真正能用的索引
-- -----------------------------------------------------------------------------
-- QlzgCaseMapper#selectRecallCandidates 的 WHERE 是四个等值谓词：
--     case_kind = ? AND city_code = ? AND purpose = ? AND right_type = ?
--     AND (tenant_id = ? OR tenant_id IS NULL) AND deleted = 0
--
-- 而 03 建的 idx_recall 是 (case_kind, city_code, district_code, purpose)。
-- 🔴 district_code 夹在中间，而召回**刻意不按区县过滤**（见第 1 节），
--    于是索引前缀在 city_code 之后就断了：purpose 只能靠 index condition
--    pushdown 在索引里过滤，right_type 根本不在索引里、只能回表用 WHERE 筛。
--
-- 🔴 实测（本地库，灌 5 万行合成数据后 ANALYZE TABLE，EXPLAIN ANALYZE 各跑三轮取稳定值；
--    查询就是 selectRecallCandidates 发出的那一条，含 ORDER BY 与 LIMIT 200）：
--
--     索引              ref 绑定    索引查找      整条 SQL
--     idx_recall        2 个 const  19.5–20.6 ms  22.5–24.0 ms
--     idx_recall_hard   4 个 const   7.3– 7.9 ms  10.4–10.6 ms
--
--    即**快约 2.3 倍**，而且优化器不用 FORCE 就自己挑了 idx_recall_hard。
--    旧索引那一路的形状是：扫 (case_kind, city_code) 整个区间 16667 条索引项、
--    靠 index condition pushdown 在里面筛出 purpose='住宅' 的 4166 条并回表，
--    再用 WHERE 逐行筛掉 right_type <> '出让' 的那 1667 条。
--    新索引那一路直接定位到 2499 条、回表 2499 次，一步到位。
--
-- ⚠️ 🔴 两个反直觉的读数，记下来免得下一个人以为自己量错了：
--    ① **优化器的 cost 估算是反的**：idx_recall_hard 的 cost=534 > idx_recall 的
--       cost=421，而实测后者慢一倍多。MySQL 按索引宽度罚了它（key_len 459 vs 197），
--       没算进 ICP 要扫 16667 条索引项这件事。**别照 cost 判断这条改动有没有用。**
--       （好在 cost 估反了不影响选择：优化器最终仍选了 idx_recall_hard。）
--    ② **第一次量出来是新的更慢**（92 ms vs 47 ms）：新建的索引是冷的，
--       不在 buffer pool 里。必须预热之后再比，否则会得到相反的结论 ——
--       而那个结论看上去完全可信（「新索引更宽所以更慢」是个讲得通的故事）。
--
-- 🔴 为什么这必须修，而不是「反正能跑」：
--    §15.4 的性能验收是「1 万条量级 ≤ 800 ms」，而召回是本项目**最热**的一条路径
--    ——三屏 30 秒通道的屏 2、I3 的每一次测算、R48 的每一次复核都会打它。
--    5 万行时两路都在预算内（24 ms 与 10 ms），但旧索引的代价是**随城市案例量线性
--    增长**的：它扫的是 (case_kind, city_code) 的整个区间，
--    与 purpose / right_type 的选择性无关。一个案例量十倍于本次合成的城市，
--    旧索引就是 240 ms 起、且其中绝大部分花在筛掉最终不要的行上。
--    表现是「案例一多，点开召回面板要等好几秒」，而不是一条错误。
--
-- ⚠️ 新索引刻意**不含** transaction_date / id 来消掉那个 filesort：
--    ORDER BY 要能走索引，前面必须全是等值谓词，而 city_code / purpose /
--    right_type 三个都是**可空可跳过**的（标的没填就跳过该层，见
--    selectRecallCandidates 的注释）。只要有一个被跳过，索引前缀就断在
--    它前面，排序仍然要 filesort —— 于是「为了消 filesort 加的四列」
--    在最常见的路径上白占索引宽度。硬过滤之后的候选集本就小（≤200 条被 LIMIT 住），
--    在小集合上 filesort 的代价可以忽略。
--
-- 🔴 保留 idx_recall 不动（第 1 节只改了它的注释）：两个索引前缀同为
--    (case_kind, city_code)，MySQL 会按选择度自己挑。多一个索引的代价落在写入侧，
--    而 qlzg_case 的写入是人工录入与批量导入，不是高频路径。
ALTER TABLE `qlzg_case`
    ADD INDEX `idx_recall_hard` (`case_kind` ASC, `city_code` ASC, `purpose` ASC, `right_type` ASC) USING BTREE
        COMMENT '🔴 召回硬过滤的主路径，四个等值谓词按 selectRecallCandidates 的 WHERE 顺序排。与 idx_recall 的区别就是不含 district_code——区县在实现里是打分项不是过滤条件，夹在中间会让 purpose 用不上索引前缀（实测 EXPLAIN 只绑到 const,const）。刻意不含 transaction_date/id：那三个谓词都可跳过，跳过时索引前缀就断，排序照样 filesort';

-- =============================================================================
-- 4. 自检（🔴 必须跑，本脚本三节里有两节的失败模式是静默的）
-- =============================================================================
-- 🔴 一律带 --default-character-set=utf8mb4 跑本脚本（agents.md 的纪律）。
--    本机 mysql 客户端不带这个参数时默认送的是 **gbk**，而 gbk 覆盖中文 ——
--    所以后果比 latin1 更隐蔽：中文 COMMENT 完好、4 字节字符（🔴 这类）
--    静默变成 ?（HEX 3F）。扫一眼注释看着是对的，
--    只有那些标记「这里有坑」的 🔴 全没了，而它们恰恰是下一个人唯一的线索。
--    本脚本改的**全是**中文 COMMENT 与一处 JSON 数值，两样都怕这个。
--
-- 4.1 🔴 第 2 节的自检。JSON_REPLACE 的路径写错会**静默无操作**，
--     所以必须正向查一次，不能只看 UPDATE 没报错。
-- SELECT `category_code`,
--        JSON_EXTRACT(`case_score_weights`, '$.total_max') AS total_max,
--        JSON_LENGTH(JSON_EXTRACT(`case_score_weights`, '$.items')) AS item_count
--   FROM `qlzg_category`
--  WHERE `deleted` = b'0' AND `tenant_id` = 0;
--   -- 🔴 期望 1 行：total_max = 158、item_count = 12
--
-- 4.2 🔴 第 2 节的反向自检：全库不该再有 total_max = 165 的行。
-- SELECT COUNT(*) AS 仍是旧值的行数
--   FROM `qlzg_category`
--  WHERE `deleted` = b'0' AND JSON_EXTRACT(`case_score_weights`, '$.total_max') = 165;
--   -- 🔴 期望 0
--
-- 4.3 🔴 第 1 节的自检：六列的层号必须已经换成 §11.2.1 的口径。
--     查的是**旧的错层号**，命中即说明没改到（或连接字符集不对、中文没进去）。
-- SELECT TABLE_NAME, COLUMN_NAME
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case'
--    AND (COLUMN_COMMENT LIKE '%空间召回第 2 层%'
--      OR COLUMN_COMMENT LIKE '%召回第 3 层）%'
--      OR COLUMN_COMMENT LIKE '%召回第 5 层；划拨%'
--      OR COLUMN_COMMENT LIKE '%时点窗召回第 4 层%');
--   -- 🔴 期望 0 行
--
-- 4.4 🔴 第 1 节里最要紧的那条更正：district_code 必须已经写明「是打分项不是硬过滤」。
-- SELECT COLUMN_NAME,
--        COLUMN_COMMENT LIKE '%打分项%' AS 已更正
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case'
--    AND COLUMN_NAME = 'district_code';
--   -- 🔴 期望 1 行：已更正 = 1
--
-- 4.5 🔴 形状没被 MODIFY 改坏（漏写 NULL / DEFAULT 不会报错，只会让列静默变严）。
-- SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case'
--    AND COLUMN_NAME IN ('city_code', 'district_code', 'location', 'purpose',
--                        'right_type', 'transaction_date', 'floor_info');
--   -- 期望 7 行，全部 NULLABLE = YES、COLUMN_DEFAULT = NULL，
--   -- 且类型仍是 varchar(16)/varchar(16)/json/varchar(32)/varchar(32)/date/varchar(64)
--
-- 4.6 🔴 第 3 节的自检：新索引在，且四个列的顺序对。
-- SELECT INDEX_NAME, SEQ_IN_INDEX, COLUMN_NAME, INDEX_COMMENT
--   FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case'
--    AND INDEX_NAME IN ('idx_recall', 'idx_recall_hard', 'idx_transaction_date')
--  ORDER BY INDEX_NAME, SEQ_IN_INDEX;
--   -- 期望 7 行：idx_recall 4 行（case_kind, city_code, district_code, purpose）、
--   --           idx_recall_hard 4 行（case_kind, city_code, purpose, right_type）、
--   --           idx_transaction_date 1 行
--
-- 4.7 🔴🔴 第 3 节唯一能证明「真的修好了」的一条：EXPLAIN 的 key 必须是 idx_recall_hard，
--     且 ref 必须绑到 **4 个** const（改之前是 idx_recall + 2 个 const + key_len 197）。
--     🔴 但这一条在**空表上不成立**：表里 0 行时优化器没有统计信息可依据，
--        两个索引的估算代价相同，它会挑 idx_recall（possible_keys 里的前者），
--        EXPLAIN 出来仍是 ref: const,const —— 看着像本脚本没生效。
--        实测过，别在这个状态上下结论。要验就先灌数据再 ANALYZE TABLE。
-- EXPLAIN SELECT * FROM `qlzg_case`
--  WHERE `case_kind` = 'REAL_ESTATE_TRANSACTION' AND `city_code` = '330100'
--    AND `purpose` = '住宅' AND `right_type` = '出让'
--    AND (`tenant_id` = 121 OR `tenant_id` IS NULL) AND `deleted` = b'0'
--  ORDER BY `transaction_date` DESC, `id` DESC LIMIT 200;
--   -- 🔴 期望 key = idx_recall_hard、key_len = 459、ref 里 4 个 const
--   --    ⚠️ Extra 里**仍然会有** Using filesort，那是预期的（见第 3 节「刻意不含
--   --       transaction_date / id」那段），别为了消掉它去给索引加列。
--   --    ⚠️ 别拿 cost 数字判断优劣：新索引的 cost 估算**更高**（534 vs 421）
--   --       而实测快 2.3 倍，理由见第 3 节。
--
-- 4.8 🔴 第 1 节末尾那条：case_recall_layers 的注释必须已经换成「阈值键按算子分名」这套口径。
--     🔴🔴 这一条必须是**正向**断言，不能写成
--        COLUMN_COMMENT NOT LIKE '%{field, op, weight}%'：
--        更正后的文本是「形状**不是** {field, op, weight}」这种句式 ——
--        被否定的那个旧形状<b>必须</b>原样留在注释里，读者才知道这条更正针对的是哪一句旧话。
--        拿它做反向断言的话本自检<b>永远</b>返回「仍是旧形状 = 1」，
--        而一个永远失败的自检只会训练下一个人跳过自检。
--        （脚本 11 的 4.2 节为同一件事写过同一段话，本脚本又踩了一次 ——
--          所以这条纪律要连着理由一起抄，光抄结论抄不住。）
-- SELECT COLUMN_NAME,
--        COLUMN_COMMENT LIKE '%阈值键按算子分名%' AS 口径已更正,
--        COLUMN_COMMENT LIKE '%没有%weight 键%' AS 已否定旧形状
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_category'
--    AND COLUMN_NAME = 'case_recall_layers';
--   -- 🔴 期望 1 行：两列都是 1
--
-- 4.9 🔴 第 1 节那条「三个命名空间」的更正必须落在列注释里（这是本脚本最容易被
--     当成排版而跳过去的一节，而它防的是一次两项永远 0 分的静默故障）。
-- SELECT COLUMN_NAME,
--        COLUMN_COMMENT LIKE '%事实键叫 geo_location%' AS location_已标注,
--        COLUMN_COMMENT LIKE '%事实键叫 usage%'         AS purpose_已标注
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case'
--    AND COLUMN_NAME IN ('location', 'purpose');
--   -- 🔴 期望 2 行，location 那行第一列为 1、purpose 那行第二列为 1
-- =============================================================================
