-- -------------------------------------------------------------------------------------
-- 启凌智估 · 增量脚本 37：建表 qlzg_case_adjustment（因素级修正明细）
--
-- 🔴 跑法（对本仓每一个增量脚本都适用，不只是这一个）：
--      mysql --default-character-set=utf8mb4 -uroot -p123456 ainb-professional-init < 本文件
--    本机（Windows）mysql 客户端不带这个参数时默认送的是 gbk，中文 COMMENT 会变成 mojibake，
--    且一条长 varchar 的 INSERT 可能因为 gbk→utf8mb4 转换后变长而报 ERROR 1406 Data too long。
--
-- 🔴 本脚本只能跑一次。表已存在时 CREATE TABLE 会报错，这是刻意的：
--    换成 CREATE TABLE IF NOT EXISTS 会让「表存在、但形状是旧的」这种状态静默通过
--    （与 01 / 29 的同一条纪律）。
--
-- ⚠️ COMMENT 里刻意不用 emoji：MySQL 8 的 information_schema.COLUMNS.COLUMN_COMMENT
--    本身是 utf8mb3，4 字节字符存进去一律变成 ?，且不可修（报 ERROR 3854）。
--    要标「这里有坑」就用「注意：」这类纯中文；🔴 只写在本脚本文件与 Java 注释里。
--
-- 📌 跑完之后：Java 侧的 QlzgCaseAdjustmentDO / QlzgCaseAdjustmentMapper 已经在仓里，
--    但写入方（因素明细录入接口）与种子数据分别属于阶段 4 与脚本 41，
--    本脚本只负责把表建出来 —— 建表与灌数据刻意分开，
--    因为「表形状对不对」与「数据对不对」是两类故障，混在一个脚本里排障时分不清。
-- -------------------------------------------------------------------------------------

-- -------------------------------------------------------------------------------------
-- 🔴 这张表是什么：一个案例 × 一个因素项 = 一行
--
-- 住宅品类 53 项因素 × 3 个案例 + 53 项 × 估价对象自身 = 212 行（脚本 41 灌）。
-- 它是报告里「可比因素比较及修正表」的唯一数据源，同时喂两个消费方：
--   ① 聚合：QlzgFactorAggregator 按 param_schema.chain_param_key 归组，
--      算出五步修正链每一步对该案例的系数
--      （C_k = Σc_f − (n_k − 1) × 100，再 100 ÷ C_k），
--      结果冻进 qlzg_param_snapshot.frozen_value_json；
--   ② 渲染：因素表逐行印出因素名 / 对象取值与系数 / 三个案例各自的取值与系数，
--      外加 6 个分组小标题行与 5 个类别合计行。
-- 两个消费方读同一批行，所以「纸上印的 102」与「算式里用的 102」天然是同一个数 ——
-- 这正是把明细落成表、而不是塞进 qlzg_case.attrs 那个 JSON 列的全部理由。
--
-- 🔴 为什么不存进 qlzg_case.attrs：QlzgCaseDO 的类注释是本仓最重的禁令之一
--    （「一份没有事实源的 JSON 一旦被规则读，就再也没有人能说清『这个键合法吗』」）。
--    更根本的是语义：attrs 描述案例【自身】的客观属性（它有几层、什么朝向），
--    本表描述案例与【某个估价对象之间】的比较结论（朝向差多少、该修正多少）——
--    同一条案例对不同标的的修正系数不一样，所以它在结构上就不属于 qlzg_case。
-- -------------------------------------------------------------------------------------
CREATE TABLE `qlzg_case_adjustment`
(
    `id`              bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `subject_id`      bigint         NOT NULL COMMENT '标的编号，弱引用 qlzg_subject.id。注意：键在标的上而不在测算上——作业流是「录因素明细 → 参数确认（冻结）→ 测算」，明细必须先于测算存在；若键在 calculation_id 上，录明细这个动作就得先有一次测算，而那次测算没有系数可用，死锁',
    `calculation_id`  bigint         NULL DEFAULT NULL COMMENT '冻结本行的那次测算，弱引用 qlzg_calculation.id。注意：可空，冻结时回填（照 qlzg_param_snapshot.report_id 的先例）。它的用途有两个，都不是解锁判据：一是审计——这一行是为哪次测算冻的，翻档案时按它去对 qlzg_param_snapshot 上同一 calculation_id 的那批系数；二是标脏——改一格已冻结的明细时，Service 用它把那次测算标成 STALE，否则界面上那条测算结果仍显示着旧系数算出来的数',
    `case_id`         bigint         NOT NULL DEFAULT 0 COMMENT '案例编号，弱引用 qlzg_case.id；0 表示这一行描述的是估价对象自身（不是任何案例），其 coefficient 恒为 100。注意：用 0 作哨兵而不用 NULL——MySQL 的唯一索引把每个 NULL 都当成互不相等，NULL 会让 uk_subject_case_factor 挡不住重复，于是「估价对象 / 楼层」这一格可以被插入任意多次，而聚合器与渲染器都只能取其中一条、取哪条取决于查询顺序',
    `factor_key`      varchar(64)    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '因素键，取自 qlzg_category.param_schema 里某个 factorItem() 为真的项的 key（如 floor、orientation）。注意：弱引用、没有外键约束，所以它可以变成孤儿（品类改版把「楼层」改名成「所在楼层」，本表的行没跟着迁）。孤儿行是一条完全合法的数据，任何一处都不报错，而它会凭空改掉类别合计——实测 C_k 从 102 变 132、修正系数从 0.9804 变 0.7576，评估值低约 23%，且两个值都在 param_schema.range 声明的 [0.5, 2.0] 之内，区间校验拦不住。所以聚合方必须按 param_schema 的声明项集来收，不能把查到的行全传进去',
    `coefficient`     decimal(12, 4) NULL DEFAULT NULL COMMENT '修正系数，100 制：100 表示与估价对象无差异，102 表示案例优 2%。注意：可空——评估师建了行但还没填数，缺值时聚合方按 100 补，含义是「这一项两边没差别」而不是「这一项不存在」。注意：存 100 制而不是小数制（1.02），与参照件逐字一致（住宅测算表的 G50:G64 就是 102 / 100 / 98 这样的整数），也与报告纸上印的 100/103 这个文本口径一致',
    `subject_value`   varchar(255)   CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL COMMENT '估价对象在这一项上的取值，展示用文本。注意：用 varchar 不用 decimal——因素项既有数值型（建筑面积 120.50）也有文本型（朝向「南」、楼层「12/33」、装修「精装」），而这一列的唯一用途是印在因素表的取值栏里、不参与算式。注意：刻意不与 qlzg_subject.attrs 的同名键做一致性校验——attrs 存归一化后的值，本列存评估师愿意让读者看到的那个写法（attrs 里是 12，纸上要写 12/33），强行一致会让后一种写法存不进去',
    `case_value`      varchar(255)   CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL COMMENT '案例在这一项上的取值，展示用文本。口径同 subject_value',
    `judgement_note`  varchar(500)   CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL COMMENT '取值理由 / 判断说明。这一列是 R36（有没有依据）在因素级的落点：参照件里朝向那一行写的是「正南>东南>西南>正东>东北>正北/正西>西北」，一句排序口径就是全部依据。没有它的话评估师填的每一个 102 都只有一个数字，质询现场被问「凭什么这个案例的朝向比标的差 2%」时答不出来，而这份报告要保存 30 年。注意：可空但不该为空——MVP 不做非空校验（参考表落地之前，「照表取值」的那些行本来就没有话要说），种子数据一律带上',
    `ref_table_code`  varchar(64)    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL COMMENT '取值参照的版本化参考表编码，如 ref_floor_price_diff_city（楼层价差表）。注意：MVP 一律留空——参考表本身存 qlzg_param.value_json（scope=PARAM、source_type=ORG_INTERNAL），而 qlzg_org_reference_table 那张版本化的配置表是 I5 的活。留着这一列是为了让因素明细行能说出「这个 102 是照着哪张表定的」',
    `frozen_at`       datetime       NULL DEFAULT NULL COMMENT '冻结时刻，非空即不可变。这是「用不可变代替复制」：参数快照是每次测算各存一行的，而本表若也照抄，3 个案例 × 53 项 = 159 行会在每次重算时复制一遍。注意：由此带来的代价是明细一旦冻结就不能再改、重算只会聚合出同样的系数；解锁判据在 Service 层而不在这一列上，且是标的级的——这个标的名下没有任何非 DRAFT 报告时允许解冻重填，报告一旦成文（status != DRAFT，含 VOIDED）就永久锁死，判据与 QlzgFileRetentionChecker 同源：纸上的因素表必须永远等于当时聚合用的那批行。注意：写入方带 AND frozen_at IS NULL，所以本列记的是第一次冻结的时刻，重算不覆盖——覆盖会让审计锚从真正印上报告的那次测算移动到最新一次',
    `creator`         varchar(64)    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '创建者',
    `create_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`         varchar(64)    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT '' COMMENT '更新者',
    `update_time`     datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除。注意：软删一律写 b''1'' 不写 1，且绝不留 NULL——MP 的逻辑删除过滤 deleted = 0 匹配不到 NULL，NULL 行对一切查询不可见却占着唯一键（qlzg_template id=1/id=2 就是这么变成孤儿的）',
    `tenant_id`       bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    -- 🔴 这条唯一键是「同一格只能有一行」的唯一护栏。
    --    没有它的话，因素录入表单双击提交会产生两行 (subject, case, factor) 相同的记录，
    --    而聚合器与渲染器都只取其中一条 —— 取哪条取决于查询顺序，不报错。
    --    失效形状是「界面填了 101、算式用了 102」，与 qlzg_param 除主键外没有唯一键
    --    那条（风险表第 19 条）同源。
    -- 🔴 tenant_id 必须在键里：与本仓其余 qlzg_* 表的口径一致，
    --    两个租户的同一个 subject_id 不该互相冲突。
    UNIQUE INDEX `uk_subject_case_factor` (`tenant_id` ASC, `subject_id` ASC, `case_id` ASC,
                                          `factor_key` ASC) USING BTREE,
    -- 聚合与渲染都走「一次取回一个标的的全部 212 行再在内存里分组」，
    -- 🔴 刻意不提供按 (subject, case) 查的方法：3 个案例 × 5 步修正链就是 15 次往返，
    --    而 212 行一次取回更便宜，也不会出现「查到一半数据被别人改了」的半一致状态。
    --    少一条查询路径的另一层好处是「聚合收的是哪些行」只有一个答案。
    INDEX `idx_subject` (`subject_id` ASC) USING BTREE,
    INDEX `idx_calculation` (`calculation_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci
  COMMENT = '因素级修正明细（一个案例 × 一个因素项 = 一行；case_id = 0 表示估价对象自身）'
  ROW_FORMAT = DYNAMIC;

-- -------------------------------------------------------------------------------------
-- 🔴 自检：建完之后把形状读回来核一遍
--
-- 这三条断言是给人看的（跑完脚本后手动执行，或让 CI 执行），
-- 它们钉的是「表建成了、且形状是本脚本声明的那个」：
--   ① 唯一键真的在（漏了它不会报错，只是重复行静默产生）；
--   ② case_id 真的是 NOT NULL DEFAULT 0（改成可空的话唯一键对估价对象那一列失效）；
--   ③ coefficient 的精度真的是 (12,4)（精度小了会静默四舍五入，
--      而 100 制的系数带 4 位小数是为了容纳 102.5 这类手填值）。
-- -------------------------------------------------------------------------------------
-- SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols, NON_UNIQUE
--   FROM information_schema.STATISTICS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case_adjustment'
--  GROUP BY INDEX_NAME, NON_UNIQUE;
-- 期望：uk_subject_case_factor | tenant_id,subject_id,case_id,factor_key | 0
--       idx_subject            | subject_id                              | 1
--       idx_calculation        | calculation_id                          | 1
--       PRIMARY                | id                                      | 0
--
-- SELECT COLUMN_NAME, IS_NULLABLE, COLUMN_DEFAULT, COLUMN_TYPE
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case_adjustment'
--    AND COLUMN_NAME IN ('case_id', 'coefficient', 'frozen_at');
-- 期望：case_id     | NO  | 0    | bigint
--       coefficient | YES | NULL | decimal(12,4)
--       frozen_at   | YES | NULL | datetime
--
-- 🔴 顺带核一遍 COMMENT 里的中文有没有变 mojibake（忘带 --default-character-set 的话这里能看出来）：
-- SELECT COLUMN_NAME, LEFT(COLUMN_COMMENT, 20) FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_case_adjustment'
--    AND COLUMN_NAME = 'factor_key';
-- 期望开头是「因素键，取自 qlzg_categ」这样的可读中文，而不是「鍥犵礌閿?…」
