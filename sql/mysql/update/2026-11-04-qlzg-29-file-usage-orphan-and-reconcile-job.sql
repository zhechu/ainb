-- -------------------------------------------------------------------------------------
-- 启凌智估 增量脚本 29 —— 孤儿访问日志表 + 下行流量对账 Job 注册行
--
-- 归属：I6-c（直传直下的第三块：T+1 对账），方案 §1.9 第三步之二 ①～⑤ / §11.14.1 判据 2 与判据 5
--
-- 🔴 跑法（与 01～28 一致）：
--      mysql -uroot -p --default-character-set=utf8mb4 -D "ainb-professional-init" < 本文件
--    不带 --default-character-set 时本机（Windows）客户端默认送 gbk，
--    中文 COMMENT 会整个变成 mojibake，而且不报错。
--
-- 🔴 本脚本只能跑一次。表已存在时 CREATE TABLE 会报错，这是刻意的：
--    换成 CREATE TABLE IF NOT EXISTS 会让「表存在、但形状是旧的」这种状态静默通过
--    （与 01 的同一条纪律）。infra_job 那一行是按 handler_name 判重的，重复跑不会插出第二条。
--
-- ⚠️ COMMENT 里刻意不用 emoji：MySQL 8 的 information_schema.COLUMNS.COLUMN_COMMENT
--    本身是 utf8mb3，4 字节字符存进去一律变成 ?，且不可修。
--    要标「这里有坑」就用「注意：」这类纯中文；🔴 只写在本脚本文件与 Java 注释里。
-- -------------------------------------------------------------------------------------

-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：infra_file_usage_orphan —— 关联不回计量流水的对象存储访问日志行
-- -------------------------------------------------------------------------------------
-- 方案 §1.9 第三步之二 ④ 的原话：
--   「关联不上的日志行（presign_id 为空或对不上）单独落 infra_file_usage_orphan，
--     这是一条安全告警：说明有人在用不是我们签发的 URL 访问桶」
--
-- 它同时是 §11.14.1「对账的完整不等式」的第三项：
--   OSS 账单的下行 GB ≈ SUM(actual_bytes WHERE direction='OUT' AND meter_kind='RECONCILED')
--                     + SUM(bytes        WHERE direction='OUT' AND meter_kind='INTENT')
--                     ±  孤儿日志（本表）
-- 少了这一项，前两项与客户的 OSS 账单永远对不上，而对不上的时候
-- 「先怀疑我们自己、不要先怀疑客户」这句纪律就没有落点。
--
-- 🔴 三处与另两张计量表（infra_file_usage_log / infra_storage_snapshot）刻意不同：
--   ① tenant_id 可空 —— 那两张是 NOT NULL（「统计不出来比统计不准危险得多」）。
--      本表反过来：一行【归不到任何租户】的可疑访问，恰恰是最不能因为「没有 tenant_id」
--      就插不进去的东西。NOT NULL 会让它整条插入失败，于是这条安全告警静默消失。
--      能按 object_key 反查到 infra_file.path 的就填上（best-effort），查不到留空。
--   ② DO 上标了 @TenantIgnore —— 日志里压根没有租户维度，按租户隔离的结果是
--      这张表对每一个租户都近乎空表，而它存在的全部价值就是让平台方看见那条告警。
--      ⚠️ 所以租户视角的查询必须显式按 tenant_id 过滤（含 IS NULL 那一支）。
--   ③ 没有 retention_days —— 它不是收费依据，是告警。收费依据那三年的保存期
--      是给客户对账用的，本表不是。
--
-- 🔴 同样「无 update_time / 无 deleted」（§10.1 例外 ②），理由与那两张不同：
--    计量流水不许删是因为删了就【无法与「本来就没这笔」区分】；
--    孤儿行不许删是因为【入侵痕迹不能由被入侵的那一方自己抹掉】。
--    处置一条告警的正确动作是「查清楚 + 在对账页上标记已处置」，不是把行删掉。
CREATE TABLE `infra_file_usage_orphan`
(
    `id`          bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`   bigint        NULL DEFAULT NULL COMMENT '租户编号，best-effort 归属。注意：刻意可空——归不到任何租户的可疑访问正是最不能因为「没有 tenant_id」就插不进去的那一类，NOT NULL 会让它整条插入失败、于是这条安全告警静默消失。按 object_key 反查 infra_file.path 得到；查不到（含文件已软删）就留空',
    `log_day`     date          NOT NULL COMMENT '对账日，即日志所属的自然日。注意：不是「本行什么时候插进来的」——补跑对账时两者会差好几天，而那条不等式是按天核的。列名刻意不叫 day：DAY 在 H2 2.x 里是保留字（与 HOUR / MONTH / YEAR / KEY / VALUE 同一批），MyBatis-Plus 生成的 SQL 不带引号，单元测试用的 H2 会直接语法报错——而这张表恰恰最需要 DB 级测试（只追加、不可逆）',
    `presign_id`  varchar(64)   NULL DEFAULT NULL COMMENT '日志里带的 presign 号。reason = NO_PRESIGN_ID 时为 NULL',
    `object_key`  varchar(512)  NOT NULL COMMENT '对象键，对应 infra_file.path',
    `bytes`       bigint        NOT NULL DEFAULT 0 COMMENT '日志里发出的字节数。注意：存的是日志原值、不按 2xx 过滤——不等式的第三项要与客户的 OSS 账单对齐，而那份账单里 403 的请求也算一次请求。「该不该计费」是出账口径的事，不是这一列的事',
    `http_status` int           NULL DEFAULT NULL COMMENT '日志里的 HTTP 状态码，可空（有的厂商导出来就没这一列）',
    `log_time`    datetime      NULL DEFAULT NULL COMMENT '日志里的请求时间，可空',
    `reason`      varchar(32)   NOT NULL COMMENT '原因：NO_PRESIGN_ID 日志行里压根没有号 / UNKNOWN_PRESIGN_ID 有号但全表查不到。注意：只有这两类。日志里的号若属于【别的日子】或【已经对过账】，那是正常的跨天下载与补跑，不落本表——三种都塞进来会让后两种把第一种淹掉，而一张全是噪音的告警表下一个人会直接不看',
    `source_file` varchar(512)  NULL DEFAULT '' COMMENT '来自哪个日志文件，排查用',
    `raw_line`    varchar(2000) NULL DEFAULT NULL COMMENT '原始日志行。注意：30 年后要还能回答「当时日志上到底写了什么」——与 qlzg_provenance 存原文、infra_file_usage_log.price_snapshot 存当时单价是同一条纪律：凡是将来要拿来自证的东西，都必须在当时就固化，不能事后重建。超长会被截断并在末尾加省略号，不留「看着完整其实被切过」的状态',
    `creator`     varchar(64)   NULL DEFAULT '' COMMENT '创建者。对账 Job 写入时恒为 reconcile-job（没有登录态）',
    `create_time` datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时刻。注意：与 log_day 不同，补跑时两者会差好几天',
    `updater`     varchar(64)   NULL DEFAULT '' COMMENT '更新者。本表只追加、不更新，所以恒等于 creator',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_log_day` (`log_day` ASC) USING BTREE COMMENT '对账 Job 去重与设上界时按天扫',
    INDEX `idx_tenant_day` (`tenant_id` ASC, `log_day` ASC) USING BTREE COMMENT '对账页按租户列告警',
    INDEX `idx_reason` (`reason` ASC, `log_day` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '关联不回计量流水的对象存储访问日志行（安全告警：有人在用不是我们签发的 URL 访问桶；注意：无 update_time / deleted）'
  ROW_FORMAT = Dynamic;

-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：注册 fileUsageReconcileJob
-- -------------------------------------------------------------------------------------
-- handler_param 的取值见 FileUsageReconcileJob 的类注释：
--   留空          = 对【昨天】（§1.9 第三步之二 ① 的原话是「前一天」）
--   2026-11-02    = 补对某一天，必须是今天之前
--   2026-10-28~2026-11-02 = 补对一个闭区间，跨度上限 31 天
--
-- 🔴 为什么上限是 31 天而不是 StorageSnapshotJob 的 62 天：
--    各家对象存储的访问日志默认只保留 30 天。再往前的日子拉不到日志，
--    而「拉不到」在本 Job 里是安全的（available=false → 一行都不动、意图行继续标「暂估」）。
--    把上界设成 62 只会让运维填出一个「跑了 60 天、其中 30 天什么都没做」的区间，
--    摘要里 30 条 unavailable 会把真正对上的那几天埋掉。
--
-- 🔴 cron 取凌晨 03:00：§1.9 ① 写的是「凌晨 3 点」。
--    它与 storageSnapshotJob 的 02:30、jobLogCleanJob 的 00:00 都错开——
--    三个任务都在凌晨扫大表，撞在一起会把主库拖住。
--
-- 🔴 为什么必须显式插这一行：往 infra_job 里插一行【不会】让它跑起来，
--    Quartz 的 JobDetail / Trigger 只由 JobServiceImpl 经 SchedulerManager 创建。
--    JobSchedulerSyncRunner 会在启动时把库里有、Quartz 里没有的行补进调度器，
--    所以这一行是「让它真的跑」的必要条件。少了它的表现是
--    actual_bytes 永远 NULL、账单永远「暂估」，而【全程 200、无异常、无日志】。
INSERT INTO `infra_job`
    (`name`, `status`, `handler_name`, `handler_param`, `cron_expression`,
     `retry_count`, `retry_interval`, `monitor_timeout`, `creator`, `updater`)
SELECT '下行流量对账 Job', 1, 'fileUsageReconcileJob', '', '0 0 3 * * ?',
       3, 60000, 1800000, '1', '1'
FROM DUAL
WHERE NOT EXISTS (SELECT 1
                  FROM `infra_job` j
                  WHERE j.`handler_name` = 'fileUsageReconcileJob'
                    AND j.`deleted` = 0);

-- -------------------------------------------------------------------------------------
-- 自检：两条都必须在
-- -------------------------------------------------------------------------------------
-- 🔴 FROM DUAL 不是 FROM infra_job：后者在表为空时一行都产不出来，
--    于是「一条都没有」这个最需要插入的状态恰好插不进去
--    （新库只导了 ainb-init.sql 时 infra_job 就是空的）。
SELECT '表 infra_file_usage_orphan' AS what, COUNT(*) AS ok
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'infra_file_usage_orphan'
UNION ALL
SELECT '任务 fileUsageReconcileJob', COUNT(*)
FROM `infra_job`
WHERE `handler_name` = 'fileUsageReconcileJob'
  AND `deleted` = 0
  AND `status` = 1;

-- 期望：两行 ok 都是 1。
-- 若第一行是 0 —— 本脚本没跑，或者跑在了别的库上（DATABASE() 是它判的）。
-- 若第二行是 0 而第一行是 1 —— INSERT 那段没生效：先看是不是已经有一条
--   status <> 1 的同名行（自检把 status = 1 也算进去了，被运维停掉的任务同样不该重复注册）。
