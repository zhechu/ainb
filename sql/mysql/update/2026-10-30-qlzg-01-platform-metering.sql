-- =============================================================================
-- 启凌智估（qlzg）增量脚本 01：平台计量三表 + infra_file 加列改列
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》
--          §1.9 第二步 —— 🔴 三张计量表「完整且唯一」的 DDL 就在这里，§10.8 只给 V4→V5 的逐列处置对照表
--          §1.9 第一步 —— B2（infra_file 加 tenant_id）/ B3（size int→bigint）
-- 前置依赖：无。本脚本是 qlzg 增量序列的第一个。
-- 迭代：I0
--
-- 🔴 五条运行纪律（§10.10）：
--   1. 按文件名里的序号逐个跑，不要用 `update/*.sql` 通配——字母序会颠倒依赖，
--      本仓已有先例（menu-manage-split-web-app 在字母序下跑在它自己声明的三个前置脚本之前）。
--   2. 跑之前先自己 mysqldump 一份当前库。本仓没有任何自动建表机制（无 Flyway / Liquibase /
--      spring.sql.init），dump 就是唯一的 schema 事实源。
--   3. 🔴 本脚本只能跑一次。表已存在时 CREATE TABLE 会报错，这是刻意的：
--      换成 CREATE TABLE IF NOT EXISTS 会让「表存在、但形状是旧的」这种状态静默通过，
--      而没有迁移框架会替你记录跑过什么。宁可响亮地失败。
--   4. 跑完必须重启后端（sys_resource 祖先链有进程级缓存且无 TTL）。本脚本不改 sys_resource，
--      但重启是这一批 9 个脚本的统一收尾动作。
--   5. 目标库是 ainb-professional-init（application-local.yaml:53），不是上游的 ruoyi-vue-pro。
--
-- 🔴 前缀说明（§1.9 第二步）：这三张表是「平台计费证据」，不是「评估业务数据」。
--    它们服务 web / app / desktop 三端与所有模块（infra_file 本来就全仓共用），
--    塞进 qlzg_ 会导致将来别的模块要计量时要么复制一份、要么反向依赖 qlzg。
--    本仓先例是 token 计量表叫 agent_usage_log（在 agent 模块，不叫 qlzg_*）。
--    qlzg 只往这三张表里写一个 biz_type 标签做归因。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. infra_file_usage_log —— 文件存储与传输计量流水
-- -----------------------------------------------------------------------------
-- 🔴 范式照抄 agent_usage_log：单价快照 + 不提供删除入口 + retention_days + tenant 复合索引。
-- 🔴 §10.1 例外：本表「没有 update_time 与 deleted」——它是计费证据，只能追加。
--    唯一允许被 UPDATE 的是 actual_bytes / meter_kind 两列，且只能由 FileUsageReconcileJob 写
--    （架构守卫 A1：grep 断言全仓除 reconcile job 外不得出现对 actual_bytes 的写操作）。
CREATE TABLE `infra_file_usage_log`
(
    `id`             bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`      bigint        NOT NULL COMMENT '租户编号。🔴 V5 收紧为 NOT NULL：V4 让它可空是为了给 @PermitAll 的匿名下载路由留位置，V5 把那条路由收窄成 QLZG_SEAL 白名单（B1），匿名入口消失，可空的唯一理由也随之消失。可空的 tenant_id 是一个长期存在的越权缺口——「统计不出来」比「统计不准」危险得多',
    `user_id`        bigint        NULL DEFAULT NULL COMMENT '操作人编号。🔴 可空：分享链接（qlzg_report_share）的外部访问者没有账号',
    `dept_id`        bigint        NULL DEFAULT NULL COMMENT '操作人所属部门的快照，私有化做部门分摊用。🔴 不做事后 join 反查——人会调部门，反查会把历史账单算到新部门头上',
    `client_type`    varchar(16)   NOT NULL COMMENT '客户端类型：web / app / desktop / open_api',
    `file_id`        bigint        NOT NULL COMMENT '文件编号，弱引用 infra_file.id（文件删除后本行不清理）',
    `biz_type`       varchar(32)   NOT NULL COMMENT '业务归因标签：QLZG_MATERIAL / QLZG_REPORT / QLZG_CASE_EVIDENCE / QLZG_SEAL / QLZG_TEMPLATE / QLZG_ARCHIVE / INFRA_COMMON ... 🔴 取值清单以枚举 FileUsageBizType 为准',
    `biz_id`         bigint        NULL DEFAULT NULL COMMENT '业务主键（project_id / report_id / report_share_id），归因用。🔴 分享链接访问填 qlzg_report_share.id 而不是 report_id，这样「哪条分享链接带来了多少流量」可直接聚合',
    `action`         varchar(16)   NOT NULL COMMENT '动作：UPLOAD / DOWNLOAD / PREVIEW / EXPORT / CONVERT / OCR。🔴 V4 的 usage_type 把动作和方向塞进同一个枚举（DOWNLOAD_OUT），会组合爆炸，V5 拆成 action + direction',
    `direction`      varchar(8)    NOT NULL DEFAULT 'NA' COMMENT '方向：IN 上行 / OUT 下行 / NA 无方向（CONVERT、OCR 这类平台内动作）',
    `bytes`          bigint        NOT NULL DEFAULT 0 COMMENT '意图字节数。presign 时取 infra_file.size；过堆时是 CountingInputStream 的实际值。🔴 与 actual_bytes 成对：意图值 / 对账值，两个数必须分开存、分开出账、分开对客解释',
    `actual_bytes`   bigint        NULL DEFAULT NULL COMMENT 'OSS 访问日志对账回填的真实字节数。NULL = 尚未对账（坑 P1：presign 记的是「意图」不是「完成」）。🔴 全表唯一的可变列之一，且只能由 FileUsageReconcileJob 写',
    `meter_kind`     varchar(12)   NOT NULL DEFAULT 'INTENT' COMMENT '计量方式：INTENT 签发意图（presign）/ RELAY 服务端中转（过堆，字节即时准确，反而不需要对账）/ RECONCILED 已由 OSS 访问日志对账回填。🔴 出账以 RECONCILED 为准，未对账的按意图值暂估并在账单上标「暂估」。🔴 全表唯一的可变列之一',
    `presign_id`     varchar(64)   NULL DEFAULT NULL COMMENT 'presign 唯一号，🔴 同时塞进签名 URL 的 query，用于与 OSS 访问日志关联（坑 P2：签名 URL 会被转发，有了它才能反查「这一次下载是谁签发的、签发给了谁」）',
    `page_count`     int           NULL DEFAULT NULL COMMENT 'OCR / 转换的页数，按页计费用',
    `model_id`       varchar(64)   NULL DEFAULT NULL COMMENT 'OCR / 多模态识别用到的模型，🔴 与 agent_usage_log 联合出账的连接点',
    `token_used`     bigint        NOT NULL DEFAULT 0 COMMENT '本次动作消耗的 token（多模态 OCR 时非零）。🔴 只是引用值——账单上这笔 token 只出现一次，不重复计费',
    `storage_kind`   tinyint       NOT NULL COMMENT '存储介质，对应 FileStorageEnum：1 DB / 10 LOCAL / 11 FTP / 12 SFTP / 20 S3',
    `price_snapshot` varchar(512)  NULL DEFAULT '' COMMENT '🔴 单价快照 JSON，与 agent_usage_log 同范式。存的是「当时的单价」不是当前单价——客户会问「你凭什么按这个价算」',
    `cost`           decimal(12, 6) NULL DEFAULT NULL COMMENT '本次计费金额',
    `duration_ms`    int           NULL DEFAULT NULL COMMENT '耗时（毫秒）',
    `status`         tinyint       NOT NULL DEFAULT 0 COMMENT '结果：0 成功 / 1 失败',
    `error_msg`      varchar(512)  NULL DEFAULT '' COMMENT '失败原因',
    `request_id`     varchar(64)   NULL DEFAULT NULL COMMENT '串联 trace_id，客户质疑时可复现',
    `retention_days` int           NOT NULL DEFAULT 1095 COMMENT '🔴 收费依据保存 3 年（1095 天），写入时快照，不随配置变',
    `creator`        varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '🔴 即事件时间。纪律 ① 要求计量与业务同一个事务，所以写入时刻就是发生时刻，不需要另设 occurred_at（V4 §10.8 设了，冗余且必然相等）',
    `updater`        varchar(64)   NULL DEFAULT '' COMMENT '更新者（🔴 只会是对账 Job，业务代码不得触碰本表）',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_tenant_time` (`tenant_id` ASC, `create_time` ASC) USING BTREE,
    INDEX `idx_tenant_biz` (`tenant_id` ASC, `biz_type` ASC, `create_time` ASC) USING BTREE,
    INDEX `idx_tenant_file` (`tenant_id` ASC, `file_id` ASC) USING BTREE,
    INDEX `idx_request` (`request_id` ASC) USING BTREE,
    INDEX `idx_presign` (`presign_id` ASC) USING BTREE,
    INDEX `idx_reconcile` (`meter_kind` ASC, `create_time` ASC) USING BTREE COMMENT '🔴 对账 Job 扫未对账行用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '文件存储与传输计量流水（收费依据，不提供删除入口；🔴 无 update_time / deleted）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- 2. infra_storage_snapshot —— 存储用量快照（GB·月）
-- -----------------------------------------------------------------------------
-- 🔴 V5 改口径：不是「月末采一次」，而是「每日采样 + 月末积分」。
--    月末单点采样可以被规避——1 号传 1 TB、30 号删掉，按月末口径这份存储一分钱不收。
-- 🔴 §10.1 例外：本表同样「没有 update_time 与 deleted」。
--    sampled_days / total_gb_month / by_* 由每日 StorageSnapshotJob 在当月行上累加，
--    🔴 跨月即冻结——这是本表唯一允许的 UPDATE，且只能由 StorageSnapshotJob 写。
CREATE TABLE `infra_storage_snapshot`
(
    `id`              bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`       bigint        NOT NULL COMMENT '租户编号',
    `snapshot_month`  char(7)       NOT NULL COMMENT '快照月份，如 2026-10',
    `sampled_days`    int           NOT NULL DEFAULT 0 COMMENT '🔴 本月已采样天数。< 当月天数说明 Job 漏跑，出账前必须补齐或按比例折算，🔴 不能当成 0 存储出账',
    `total_gb_month`  decimal(12, 4) NOT NULL DEFAULT 0.0000 COMMENT '🔴 GB·月 = SUM(每日 GB) / 当月天数。计费口径就是这一列',
    `total_bytes`     bigint        NOT NULL DEFAULT 0 COMMENT '月末最后一天的字节数，仅供展示与趋势对比，🔴 不参与计费',
    `file_count`      bigint        NOT NULL DEFAULT 0 COMMENT '月末最后一天的文件数',
    `by_biz_type`     json          NULL COMMENT '{"QLZG_MATERIAL":12.3,"QLZG_REPORT":1.5,...} 业务线分摊',
    `by_storage_kind` json          NULL COMMENT '{"S3":..,"LOCAL":..} 按介质拆分，私有化按介质核价',
    `by_dept`         json          NULL COMMENT '🔴 部门级分摊（信创客户的内部结算需求）',
    `price_snapshot`  varchar(512)  NULL DEFAULT '' COMMENT '🔴 单价快照，与 agent_usage_log 同范式',
    `cost`            decimal(12, 6) NULL DEFAULT NULL COMMENT '本月存储费用',
    `creator`         varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`     datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`         varchar(64)   NULL DEFAULT '' COMMENT '更新者（🔴 只会是 StorageSnapshotJob）',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_month` (`tenant_id` ASC, `snapshot_month` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '存储用量快照（GB·月，收费依据，不提供删除入口；🔴 无 update_time / deleted）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- 3. infra_resource_quota —— 资源配额与用量累计
-- -----------------------------------------------------------------------------
-- 🔴 不复用 agent_quota，因为它的唯一键 uk_tenant_user_deleted(tenant_id,user_id,deleted) 与
--    AGENT / WORKFLOW 的多行语义冲突，种子数据靠 deleted=b'1' 绕过——这是 §5.2 的 B8 缺陷。
-- 🔴 V5 改口径：一行 = 一个租户 × 一种资源 × 一个具体周期（period_key），
--    不是「一行长期累加、月底清零」——月底清零的表会毁掉自己的历史，而计费系统不能没有历史。
-- 🔴 本表是「配置 + 累计」，有 update_time / deleted，是普通表，不适用 §10.1 例外 ②。
--    🔴 但唯一键刻意不含 deleted：配额行按周期开、永不删（没有删除入口），
--    把 deleted 放进唯一键只会得到「软删一次就再也开不出同一周期」的 B8 同款缺陷。
CREATE TABLE `infra_resource_quota`
(
    `id`               bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`        bigint        NOT NULL COMMENT '租户编号',
    `resource_type`    varchar(32)   NOT NULL COMMENT '资源类型：STORAGE_GB / TRAFFIC_OUT_GB / TRAFFIC_IN_GB / CONVERT_COUNT / OCR_COUNT / TOKEN / FILE_COUNT',
    `period_type`      varchar(8)    NOT NULL COMMENT '周期类型：DAY / MONTH / YEAR / TOTAL',
    `period_key`       varchar(16)   NOT NULL COMMENT '🔴 具体周期：2026-10-26 / 2026-10 / 2026 / TOTAL。没有这一列就回答不了「上个月超了多少」',
    `unit`             varchar(16)   NOT NULL COMMENT '计量单位：GB / 次 / 页 / token，出账展示用',
    `quota_limit`      decimal(20, 4) NOT NULL COMMENT '配额上限',
    `quota_used`       decimal(20, 4) NOT NULL DEFAULT 0.0000 COMMENT '已用量。🔴 本表唯一允许被业务代码 UPDATE 的列',
    `warn_ratio`       decimal(5, 3) NOT NULL DEFAULT 0.800 COMMENT '告警阈值比例。🔴 V4 叫 warn_threshold decimal(5,2)，V5 改名并加精度——名字里的 threshold 会被读成绝对值',
    `notified_at`      datetime      NULL DEFAULT NULL COMMENT '本周期已告警时间，防止每次调用都发一遍通知',
    `price_per_unit`   decimal(12, 6) NULL DEFAULT NULL COMMENT '🔴 超额单价快照（开期时从模板复制），算超额费用用。改模板不影响已开期的行',
    `action_on_exceed` varchar(16)   NOT NULL DEFAULT 'WARN' COMMENT '超额动作：WARN / THROTTLE / BLOCK。🔴 SaaS 与私有化的分叉就在这一列的配置值，不是代码分支；🔴 同样是开期快照',
    `status`           tinyint       NOT NULL DEFAULT 0 COMMENT '状态：0 开启 / 1 关闭',
    `creator`          varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 本表不提供删除入口，删了就毁掉计费历史）',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_resource_period` (`tenant_id` ASC, `resource_type` ASC, `period_type` ASC, `period_key` ASC) USING BTREE COMMENT '🔴 四列，修掉 agent_quota 的唯一键缺陷（B8）',
    INDEX `idx_tenant_period` (`tenant_id` ASC, `period_type` ASC, `period_key` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '资源配额与用量累计'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- 4. infra_file —— B2 加 tenant_id、B3 size int→bigint、以及方案漏写的 biz_type
-- -----------------------------------------------------------------------------
-- 🔴 B2 的修法刻意「侵入最小」：不改 FileDO 的 @TenantIgnore（会影响全仓），
--    改为「写入时显式填 tenant_id，读取时由调用方自己加租户条件」。
-- 🔴 tenant_id 可空，兼容存量 @TenantIgnore 数据。
-- 🔴 但没有这一列，「不中转」就等于「不鉴权」——presign-get 签发前要先 SELECT 出该 file 的
--    tenant_id 与当前登录租户比对，不匹配即 403。
-- 🔴 B3：size 列是 int 而 Java 侧是 Long（FileDO.java:55），> 2 GB 溢出成负数 → 计量数据错乱。
--    int → bigint 是加宽，存量数据安全。
--
-- 🔴🔴 biz_type 是方案自己漏掉的一列，不是这里加戏。§10.3（第 3400 行）的变更清单只写了
--    「`infra_file` 加 1 列（tenant_id，可空）+ 改 1 列（size → bigint）」，但方案另有三处
--    把 infra_file.biz_type 当成既成事实在用：
--      · §14.4 措施 1：「上传时就打上 `infra_file.biz_type = 'QLZG_SEAL'`」
--      · §1.9 B1：过堆下载路由要「收窄为 biz_type 白名单」——白名单的判据列不存在，收窄就无从落地
--      · §1.9 第二步：`infra_storage_snapshot.by_biz_type` 这个 json 列（本脚本已建）由
--        StorageSnapshotJob 按 infra_file.biz_type 分组聚合 SUM(size) 而来
--    三处都指向同一列，缺一处就断链：没有它，B1 只能退回「全放行」或「全拒绝」二选一——
--    前者是 P0 越权照旧，后者会把非 S3 私有化部署的图片显示全部打死
--    （AbstractFileClient.formatFileUrl:76 决定了 DB/LOCAL/FTP/SFTP 四种存储的文件 URL
--      就是这条中转路由，两个前端都在未鉴权的 <img src> / <a href> 里直接加载它）。
-- 🔴 默认值 INFRA_COMMON 而不是 NULL：这一列是白名单判据，NULL 会让「查所有未归类的文件」
--    与「查 INFRA_COMMON」变成两件事，而漏掉前者的表现是账单上少一块、且不报错。
ALTER TABLE `infra_file`
    ADD COLUMN `tenant_id` bigint NULL DEFAULT NULL COMMENT '租户编号。🔴 可空以兼容存量 @TenantIgnore 数据；qlzg 侧写入时必须显式填，presign-get 靠它做租户校验（§1.9 B2）',
    ADD COLUMN `biz_type` varchar(32) NOT NULL DEFAULT 'INFRA_COMMON' COMMENT '业务归类，取值以枚举 FileBizTypeEnum 为准（方案 §11.14.1 写作 FileUsageBizType）。同时是 §1.9 B1 过堆下载白名单的判据列、以及 infra_storage_snapshot.by_biz_type 的分组键。🔴 只由服务端写，不接受调用方传入',
    MODIFY COLUMN `size` bigint NOT NULL COMMENT '文件大小（字节）。🔴 原为 int，> 2 GB 会溢出成负数（§1.9 B3）';

ALTER TABLE `infra_file`
    ADD INDEX `idx_tenant_id` (`tenant_id` ASC) USING BTREE,
    ADD INDEX `idx_biz_type` (`biz_type` ASC) USING BTREE;
