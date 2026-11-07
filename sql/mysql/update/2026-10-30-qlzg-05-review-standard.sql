-- =============================================================================
-- 启凌智估（qlzg）增量脚本 05：复核与反馈（H 组）+ 准则与监管（I 组）+ 话术（J 组）+ 档案（K 组）
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》
--          §10.6（H/I 组）、§10.7（J/K 组）、§11.9.2.1–11.9.2.4（闸 C 三档）、§11.12（十道监管闸口）
-- 前置依赖：03（qlzg_project / qlzg_subject / qlzg_category）、04（qlzg_report / qlzg_report_version）
-- 迭代：I0（建表前置到 I0；复核规则引擎与闸 C 随 I5，准则与监管闸口随 I19/I20，归档随 I31）
-- 本脚本建表 11 张：
--   H 复核与反馈 6：qlzg_review / qlzg_review_run / qlzg_review_rule /
--                   qlzg_org_review_config / qlzg_review_waiver / qlzg_feedback
--   I 准则与监管 3：qlzg_standard / qlzg_standard_clause / qlzg_regulatory_gate
--   J 零 AI 作业 1：qlzg_phrase
--   K 档案       1：qlzg_archive
--
-- -----------------------------------------------------------------------------
-- 🔴 V5 对 §10.6 的三处更正（§11.9.2.4 与 §11.9.2.2 是更晚、更具体的事实源，以它们为准）
-- -----------------------------------------------------------------------------
-- 1. qlzg_review.gate_c_enforced (tinyint) → 🔴 gate_c_mode varchar(16)。
--    两档可以用布尔，三档不行。改完之后 passed=0 且 gate_c_mode='ADVISORY'
--    与 passed IS NULL 且 gate_c_mode='OFF' 都成为可查询的组合。
-- 2. qlzg_review.passed 🔴 必须可空，三值语义：
--      1    = 跑了且全过
--      0    = 跑了但有 BLOCK 未清零（🔴 事实，与拦不拦无关）
--      NULL = 🔴 根本没跑（OFF 档）
--    🔴🔴 本节最容易犯的错：为了让状态机能过，顺手在 ADVISORY / OFF 分支里把 passed 写成 1。
--       一旦这么写，30 年后档案里全是「复核通过」，而实际上有 12 条 BLOCK 未处理、或者根本没跑过。
--       把 NULL 写成 0 会污染统计——「本机构复核通过率」的分母里会混进根本没跑的报告，
--       而这个数字是要拿去给客户做续约谈判的。写成 1 是造假。
--       🔴 事实和许可必须分开存：passed 记机器怎么判的，qlzg_report.gate_c_bypassed 记人怎么放的。
--    守卫：测试 #29 第 ② 条断言 ADVISORY 下 passed=0；测试 #34 第 ② 条断言 OFF 下 passed IS NULL。
-- 3. qlzg_review_waiver.statutory_override → 🔴 statutory_acknowledged + 🔴 新增 ack_text text。
--    ack_text 是「撤掉代码硬锁」能够成立的唯一前提——没有它，「我们告知过」就只是一句空话。
--    界面文案会改，30 年后要能还原「他当时看到的究竟是什么」。
--    这与 price_snapshot 是同一条纪律：🔴 凡是将来要拿来自证的东西，都必须在当时就固化。
--
-- -----------------------------------------------------------------------------
-- 🔴 一处归属冲突的处置（§10.6 与 §11.9.2.1 说法不一致）
-- -----------------------------------------------------------------------------
-- §10.6 在 qlzg_org_review_config 下注「归 review 模块：REPORT_ONLY 形态下这张表不建」；
-- §11.9.2.1 的三级配置模型表里写的是「归 core 模块，🔴 I0 建表」。
-- 🔴 按 §11.9.2.1（更晚、更具体，且与 §10.10 纪律 4「48 张表一次建齐」一致）执行：归 core，I0 建表。
--    理由与 §11.9.2.2 把 qlzg_review_waiver 从 review 挪到 core 是同一条纪律：
--    一张记录「机构怎么配的」的表，不能属于那个会被关掉的模块——
--    否则 REPORT_ONLY 形态下 reopen review 模块时，历史配置全丢。
--    REPORT_ONLY 形态下这张表建了但永不写入、永不读取。
-- =============================================================================

-- =============================================================================
-- H 组：复核与反馈
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_review —— 一次复核运行
-- -----------------------------------------------------------------------------
-- 🔴 l1_* / l2_* / l3_* 是 BPM 三级审批结论的冗余回写（由任务完成监听器写入）。
--    冗余的理由是 R30 这类规则要能用单表 SQL 判定，🔴 规则引擎永不 join act_*。
--    🔴 MVP 不交付三级人审（随 review 模块移到 I30），这三组列建了但恒为 NULL。
-- 🔴 chain_hash / chain_detail 同理随 I30 交付，MVP 期恒为 NULL（§11.10）。
CREATE TABLE `qlzg_review`
(
    `id`                      bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`               bigint       NOT NULL COMMENT '报告编号，→ qlzg_report.id',
    `report_version_id`       bigint       NULL DEFAULT NULL COMMENT '🔴 复核的是哪一版，→ qlzg_report_version.id',
    `run_no`                  varchar(64)  NULL DEFAULT NULL COMMENT '本次运行序号',
    `rule_set_version`        varchar(32)  NULL DEFAULT NULL COMMENT '🔴 R01–R48 的规则集版本。规则改了要能回答「这份报告当时是按哪一版规则判的」',
    `total_rules`             int          NOT NULL DEFAULT 0 COMMENT '本次参与判定的规则条数。🔴 OFF 档下 recordSkipped 写 0',
    `block_count`             int          NOT NULL DEFAULT 0 COMMENT 'BLOCK 命中数',
    `warn_count`              int          NOT NULL DEFAULT 0 COMMENT 'WARN 命中数',
    `info_count`              int          NOT NULL DEFAULT 0 COMMENT 'INFO 命中数',
    `passed`                  tinyint      NULL DEFAULT NULL COMMENT '🔴🔴 闸 C 的判定列，三值语义：1 = 跑了且全过；0 = 跑了但有 BLOCK 未清零（事实，与拦不拦无关）；NULL = 根本没跑（OFF 档）。🔴 不许在 ADVISORY / OFF 分支里顺手写成 1，也不许把 NULL 写成 0。见本脚本头部更正 2',
    `gate_c_mode`             varchar(16)  NOT NULL COMMENT '🔴 本次运行时的复核档位：ENFORCE / ADVISORY / OFF。取代 V4 的 gate_c_enforced tinyint——两档可以用布尔，三档不行',
    `duration_ms`             int          NULL DEFAULT NULL COMMENT '耗时（毫秒）',
    `triggered_by`            bigint       NULL DEFAULT NULL COMMENT '触发人',
    `triggered_at`            datetime     NULL DEFAULT NULL COMMENT '触发时间',
    `l1_result`               varchar(16)  NULL DEFAULT NULL COMMENT '🔴 一级审核（评估师）结论，BPM 任务完成监听器回写。MVP 恒为 NULL',
    `l1_by`                   bigint       NULL DEFAULT NULL COMMENT '一级审核人',
    `l1_at`                   datetime     NULL DEFAULT NULL COMMENT '一级审核时间',
    `l1_comment`              varchar(500) NULL DEFAULT NULL COMMENT '一级审核意见',
    `l2_result`               varchar(16)  NULL DEFAULT NULL COMMENT '🔴 二级审核（部门负责人）结论。MVP 恒为 NULL',
    `l2_by`                   bigint       NULL DEFAULT NULL COMMENT '二级审核人',
    `l2_at`                   datetime     NULL DEFAULT NULL COMMENT '二级审核时间',
    `l2_comment`              varchar(500) NULL DEFAULT NULL COMMENT '二级审核意见',
    `l3_result`               varchar(16)  NULL DEFAULT NULL COMMENT '🔴 三级审核（技术负责人）结论。MVP 恒为 NULL',
    `l3_by`                   bigint       NULL DEFAULT NULL COMMENT '三级审核人',
    `l3_at`                   datetime     NULL DEFAULT NULL COMMENT '三级审核时间',
    `l3_comment`              varchar(500) NULL DEFAULT NULL COMMENT '三级审核意见',
    `chain_seq`               int          NULL DEFAULT NULL COMMENT '🔴 审批链当前环号。随 I30 交付，MVP 恒为 NULL',
    `chain_hash`              varchar(64)  NULL DEFAULT NULL COMMENT '🔴 审批链哈希终值（§1.7 ②）。随 I30 交付，MVP 恒为 NULL',
    `chain_detail`            json         NULL COMMENT '🔴 审批链明细，只追加，存每一环的 record_n 原文供重算校验（§11.10.3）。随 I30 交付',
    `bpm_process_instance_id` bigint       NULL DEFAULT NULL COMMENT '🔴 BPM 流程实例 ID，只存 ID（不冗余流程数据）。随 I30 交付，MVP 恒为 NULL',
    `creator`                 varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`             datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                 varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`             datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                 bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`               bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report` (`report_id` ASC, `create_time` ASC) USING BTREE,
    INDEX `idx_report_version` (`report_version_id` ASC) USING BTREE,
    INDEX `idx_passed_mode` (`passed` ASC, `gate_c_mode` ASC) USING BTREE COMMENT '🔴 「复核通过率」统计用；三值语义让这个组合可查询',
    INDEX `idx_bpm_instance` (`bpm_process_instance_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '一次复核运行（🔴 passed 三值语义，见脚本头部更正 2）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_review_run —— 单条规则的执行明细
-- -----------------------------------------------------------------------------
-- 🔴 hit_detail 必须含判定用到的原始数值与阈值——D6 验收项「每条 BLOCK 都能点开看到判定依据」。
--    只写「不合规」而不写「实际 0.35、阈值 0.20」，评估师无法自查，技术负责人无法复核。
-- 🔴 waived / waived_by / waive_reason 三列必须同时非空才算豁免（测试 #10）。
CREATE TABLE `qlzg_review_run`
(
    `id`            bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `review_id`     bigint        NOT NULL COMMENT '所属复核运行，→ qlzg_review.id',
    `rule_code`     varchar(16)   NOT NULL COMMENT '🔴 规则码 R01…R48',
    `severity`      varchar(8)    NOT NULL COMMENT '严重度快照：BLOCK / WARN / INFO（🔴 存快照不存引用：规则后来改了严重度，这次运行的明细仍要能自解释）',
    `hit`           tinyint       NOT NULL DEFAULT 0 COMMENT '是否命中',
    `hit_detail`    json          NULL COMMENT '🔴 判定明细，必须含判定用到的原始数值与阈值——D6 验收项「每条 BLOCK 都能点开看到判定依据」',
    `section_code`  varchar(64)   NULL DEFAULT NULL COMMENT '命中的章节码',
    `field_key`     varchar(64)   NULL DEFAULT NULL COMMENT '命中的字段键',
    `message`       varchar(1000) NULL DEFAULT NULL COMMENT '命中信息',
    `suggestion`    varchar(1000) NULL DEFAULT NULL COMMENT '修改建议',
    `waived`        tinyint       NOT NULL DEFAULT 0 COMMENT '🔴 是否被技术负责人豁免。waived / waived_by / waive_reason 三列必须同时非空才算豁免',
    `waived_by`     bigint        NULL DEFAULT NULL COMMENT '豁免人',
    `waive_reason`  varchar(500)  NULL DEFAULT NULL COMMENT '🔴 豁免 BLOCK 必须写理由且留痕',
    `creator`       varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`     bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_review_severity` (`review_id` ASC, `severity` ASC, `hit` ASC) USING BTREE COMMENT '🔴 blockCountUnwaived 的主查询路径',
    INDEX `idx_review_rule` (`review_id` ASC, `rule_code` ASC) USING BTREE,
    INDEX `idx_rule_hit` (`rule_code` ASC, `hit` ASC) USING BTREE COMMENT '规则命中率统计（哪条规则最常被豁免，说明它该改了）'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '单条规则的执行明细'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_review_rule —— 规则定义（R01–R48，种子在脚本 07）
-- -----------------------------------------------------------------------------
-- 🔴 expr 必须是可执行的判定表达式（本仓已管理 aviator 5.3.3），不能只存自然语言描述——
--    只存描述就意味着规则改一次要发一次版。expr_params 存阈值，改阈值不发版。
-- 🔴 law_domain=EXPERT_GUIDE 时代码层面禁止配 BLOCK（配置期校验，REVIEW_RULE_SEVERITY_NOT_ALLOWED）：
--    专家指引是建议性的，拿它 BLOCK 住一份报告等于把建议当法律。
-- 🔴 clause_ref 找不到依据的规则应该删掉（§4 章首）。
CREATE TABLE `qlzg_review_rule`
(
    `id`                  bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `rule_code`           varchar(16)   NOT NULL COMMENT '🔴 规则码 R01…R48，全局唯一',
    `rule_name`           varchar(128)  NOT NULL COMMENT '规则名称',
    `description`         varchar(500)  NULL DEFAULT NULL COMMENT '规则说明',
    `law_domain`          varchar(24)   NOT NULL COMMENT '🔴 法域，6 个枚举（§4.7）：LAW 资产评估法 / REGULATION 国资·证券强制法 / STANDARD 中评协执业准则 / SPEC 专业规范（GB/T 等）/ EXPERT_GUIDE 专家指引·建议性 / ORG_INTERNAL 机构内部制度',
    `clause_ref`          varchar(128)  NULL DEFAULT NULL COMMENT '🔴 准则条款依据，→ qlzg_standard_clause。找不到依据的规则应该删掉（§4 章首）',
    `severity`            varchar(8)    NOT NULL COMMENT '🔴 严重度：BLOCK / WARN / INFO。law_domain=EXPERT_GUIDE 时代码层面禁止配 BLOCK（配置期校验）',
    `expr`                text          NULL COMMENT '🔴 可执行的判定表达式（aviator，本仓已管理 5.3.3）。不能只存自然语言描述——只存描述就意味着规则改一次要发一次版。🔴 不得引用 ext. / ext_json 路径（§11.20.4 铁律 1，启动期硬断言 → REVIEW_RULE_REFERENCES_EXT_JSON）',
    `expr_params`         json          NULL COMMENT '阈值参数（如 R33 的「案例距离上限 20%」→ {"maxDistanceRatio": 0.2}），🔴 改阈值不发版',
    `target_kind`         varchar(16)   NOT NULL DEFAULT 'REPORT' COMMENT '判定目标：FIELD / SECTION / REPORT / CALC',
    `message_template`    varchar(1000) NULL DEFAULT NULL COMMENT '命中信息模板',
    `suggestion_template` varchar(1000) NULL DEFAULT NULL COMMENT '修改建议模板',
    `enabled`             tinyint       NOT NULL DEFAULT 1 COMMENT '是否启用',
    `sort`                int           NOT NULL DEFAULT 0 COMMENT '执行顺序',
    `creator`             varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`         datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`           bigint        NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台预置规则（R01–R48，种子脚本 07 灌的就是这类行）；非 0 = 机构内部制度规则（law_domain=ORG_INTERNAL）。读取走脚本 03 头部约定 7 的 @InterceptorIgnore 口径',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_rule_code` (`rule_code` ASC) USING BTREE COMMENT '🔴 全局唯一：qlzg_review_run.rule_code 用裸 varchar 引用它',
    INDEX `idx_domain_severity` (`law_domain` ASC, `severity` ASC) USING BTREE,
    INDEX `idx_enabled_sort` (`enabled` ASC, `sort` ASC) USING BTREE COMMENT '规则引擎按序取启用规则用',
    INDEX `idx_clause_ref` (`clause_ref` ASC) USING BTREE COMMENT 'G-04 反查「这条准则条款由哪些规则在守」用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '复核规则定义（R01–R48）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_org_review_config —— 机构级复核配置（三级配置的第 ① 级）
-- -----------------------------------------------------------------------------
-- 🔴 归属见本脚本头部「一处归属冲突的处置」：按 §11.9.2.1 归 core，I0 建表。
-- 🔴 V5 把平台默认从 ENFORCE 改成 ADVISORY：出厂默认不该是最严的那一档。
--    默认 ENFORCE 意味着每一个新客户的第一份报告都可能被一条他自己从没配过的规则拦住，
--    而他的第一反应不会是「这工具真严谨」，而是「这工具挡我的路」——
--    🔴 首份报告被拦，是试用期流失最常见的原因之一。
--    售前提案里推荐 ENFORCE，但那是建议，不是默认。
CREATE TABLE `qlzg_org_review_config`
(
    `id`                        bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `org_id`                    bigint       NOT NULL COMMENT '机构编号，→ qlzg_org.id。🔴 每租户一行（见 uk_org）',
    `review_mode`               varchar(16)  NOT NULL DEFAULT 'ADVISORY' COMMENT '🔴 机构级复核档位：ENFORCE / ADVISORY / OFF。V5 平台默认 ADVISORY（不是 ENFORCE），理由见本表头部。改动权限点是 qlzg:review:config，🔴 且只有技术负责人能改，不是租户管理员',
    `statutory_lock_notice_at`  datetime     NULL DEFAULT NULL COMMENT '🔴 首次配置时弹「法定评估的程序义务人是评估机构，关闭机器复核不影响该义务」告知的时间。V5 撤掉了代码硬锁，改为告知 + 勾选 + 留痕（§11.9.2.1）',
    `updated_by`                bigint       NULL DEFAULT NULL COMMENT '最后修改人',
    `remark`                    varchar(500) NULL DEFAULT NULL COMMENT '备注',
    `creator`                   varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`               datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                   varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`               datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                   bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`                 bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_org` (`org_id` ASC) USING BTREE COMMENT '🔴 每机构一行',
    INDEX `idx_tenant` (`tenant_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '机构级复核配置（三级配置的第 ① 级；归 core 模块）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_review_waiver —— 复核降级与关闭留痕（🔴 归 core 模块，不归 review）
-- -----------------------------------------------------------------------------
-- 🔴🔴 反直觉归组的理由：这张表记的是「为什么没跑复核」，
--    它必须在复核模块不存在时也活着——否则 REPORT_ONLY 形态下 D17 ② 直接失败。
--    守卫见测试 #31 第 ③ 条。
-- 🔴 一次降级一行，不是存当前状态：机构级配一次可能影响 500 个项目、3000 份报告，
--    只存当前值就无法回答「2026-03-14 这份报告的复核是开还是关」——
--    靠配置变更日志反推在 30 年尺度上一定会失败（系统迁移过、日志轮转过）。
--    🔴 每次动作独立成行，答案就是查一行。
-- 🔴 OFF 的行还有一个用途：它是我方唯一的抗辩基础。
--    三年后客户投诉「你们的系统没查出这份报告的问题」，我们要能回答：
--    「本机构于 2026-03-14 由张三（技术负责人）决定关闭机器复核，理由是〈原文〉，
--      当时看到的告知是〈原文〉。」
--    🔴 注意这句话的性质：它不是免责金牌（合同才是），
--       它是把讨论从「产品有没有缺陷」拉回到「谁做了什么决定」。没有这一行，连讨论的起点都没有。
CREATE TABLE `qlzg_review_waiver`
(
    `id`                     bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `waive_scope`            varchar(16)  NOT NULL COMMENT '🔴 三级里改的是哪一级：ORG / PROJECT / REPORT',
    `scope_ref_id`           bigint       NOT NULL COMMENT 'ORG→tenant_id；PROJECT→project_id；REPORT→report_id',
    `report_id`              bigint       NULL DEFAULT NULL COMMENT '🔴 waive_scope=REPORT 时非空，其余为 NULL',
    `project_id`             bigint       NULL DEFAULT NULL COMMENT 'waive_scope ∈ {PROJECT, REPORT} 时非空',
    `from_mode`              varchar(16)  NOT NULL COMMENT '变更前档位：ENFORCE / ADVISORY / OFF',
    `to_mode`                varchar(16)  NOT NULL COMMENT '🔴 变更后档位。三档之间任意方向的变更都记（含恢复：OFF → ENFORCE）',
    `reason`                 varchar(500) NOT NULL COMMENT '🔴 必填、非空白（REVIEW_WAIVER_REASON_REQUIRED）。规格与 §11.9.1 纪律 4 的 waive_reason 一致',
    `waived_by`              bigint       NOT NULL COMMENT '🔴 必填，操作人的 user_id',
    `waived_by_role`         varchar(64)  NULL DEFAULT NULL COMMENT '操作时的角色快照（TECH_LEAD 等）——🔴 存快照不存关联，因为角色 30 年后可能已改名',
    `statutory_acknowledged` tinyint      NOT NULL DEFAULT 0 COMMENT '🔴 取代 V4 的 statutory_override。法定项目降级 / 关闭时必须为 1，否则抛 REVIEW_WAIVER_ACK_REQUIRED',
    `ack_text`               text         NULL COMMENT '🔴 告知文案的逐字快照。V5 新增列，也是「撤掉代码硬锁」能够成立的唯一前提——没有它，「我们告知过」就只是一句空话',
    `rejected`               tinyint      NOT NULL DEFAULT 0 COMMENT '🔴 语义收窄：只有「没填 reason」「没勾 ack」这类程序性拒绝才写 1。🔴 不再有「因为是法定项目所以拒绝」这种实体性拒绝——拒绝也要留痕',
    `effective_from`         datetime     NULL DEFAULT NULL COMMENT '生效起点',
    `effective_to`           datetime     NULL DEFAULT NULL COMMENT '可空 = 长期有效；恢复时回填',
    `revoked_by`             bigint       NULL DEFAULT NULL COMMENT '谁改回来的',
    `revoked_at`             datetime     NULL DEFAULT NULL COMMENT '什么时候改回来的',
    `creator`                varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`            datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（🔴 即这次配置动作的发生时刻）',
    `updater`                varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`            datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 本表不提供新增以外的编辑与删除入口，留痕只能读不能改，同 qlzg_field_def 的纪律）',
    `tenant_id`              bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_scope_ref` (`waive_scope` ASC, `scope_ref_id` ASC) USING BTREE,
    INDEX `idx_report` (`report_id` ASC, `to_mode` ASC) USING BTREE COMMENT '🔴 requireTraced() 的断言路径：查这份报告有没有 to_mode=OFF 的留痕行，没有就抛 REVIEW_OFF_UNTRACED',
    INDEX `idx_project` (`project_id` ASC) USING BTREE,
    INDEX `idx_tenant_time` (`tenant_id` ASC, `create_time` ASC) USING BTREE COMMENT '回答「某机构在某段时间内做过哪些降级决定」'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '复核降级与关闭留痕（🔴 归 core 模块；一次动作一行，不是存当前状态）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_feedback —— 结案回填与精度（I11–I13）
-- -----------------------------------------------------------------------------
-- 🔴 这张表是 §3.3 #11「不承诺固定误差率，改为提供可度量的误差率」的实现载体，
--    也是设计原则 #12「私有数据优先于通用规则」的核心资产——
--    机构用一年，这张表就是它自己的精度基线，别的平台拿不走。
CREATE TABLE `qlzg_feedback`
(
    `id`                  bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`           bigint         NOT NULL COMMENT '报告编号',
    `project_id`          bigint         NOT NULL COMMENT '项目编号',
    `category_code`       varchar(64)    NULL DEFAULT NULL COMMENT '品类码（精度按品类分组统计）',
    `city_code`           varchar(16)    NULL DEFAULT NULL COMMENT '城市码（精度按辖区分组统计）',
    `final_value`         decimal(24, 2) NULL DEFAULT NULL COMMENT '报告结论值快照',
    `actual_value`        decimal(24, 2) NULL DEFAULT NULL COMMENT '🔴 实际成交价 / 处置价 / 司法裁定价，结案后回填',
    `deviation_rate`      decimal(8, 4)  NULL DEFAULT NULL COMMENT '偏差率',
    `deviation_direction` varchar(8)     NULL DEFAULT NULL COMMENT '偏差方向：OVER 高估 / UNDER 低估',
    `feedback_source`     varchar(16)    NULL DEFAULT NULL COMMENT '回填来源：CLIENT 委托方 / COURT 法院 / TRANSACTION 成交 / MANUAL 人工',
    `feedback_file_id`    bigint         NULL DEFAULT NULL COMMENT '佐证文件（成交合同 / 裁定书）',
    `feedback_at`         datetime       NULL DEFAULT NULL COMMENT '回填时间',
    `feedback_by`         bigint         NULL DEFAULT NULL COMMENT '回填人',
    `remark`              varchar(500)   NULL DEFAULT NULL COMMENT '备注',
    `creator`             varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`         datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`         datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`           bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report` (`report_id` ASC) USING BTREE,
    INDEX `idx_category_city` (`category_code` ASC, `city_code` ASC) USING BTREE COMMENT '🔴 精度基线的主分组路径',
    INDEX `idx_project` (`project_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '结案回填与精度（机构自己的精度基线）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- I 组：准则与监管
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_standard —— 准则
-- -----------------------------------------------------------------------------
-- 🔴 effective_until = 9999-12-31 表示现行；有值 = 已废止或即将失效。
--    G-04 的实现：报告里出现的每一个 clause_ref，都来本表查
--    effective_from ≤ report_date ≤ effective_until。不满足则：
--    ① 已废止 → BLOCK（引用废止准则是硬伤）；② 即将在报告使用期内失效 → WARN + 提示新文号。
--    🔴 这是 §4.5 那个 2027-01-01 换版窗口（〔2026〕5/6/7 号同时生效）的产品化。
CREATE TABLE `qlzg_standard`
(
    `id`                  bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `standard_code`       varchar(64)  NOT NULL COMMENT '🔴 文号，如「中评协〔2018〕35号」。全局唯一：qlzg_category.standard_codes 与 qlzg_report_section.clause_ref 都用裸 varchar 引用它',
    `standard_name`       varchar(255) NOT NULL COMMENT '准则名称',
    `standard_type`       varchar(32)  NOT NULL COMMENT '类型：LAW 法律 / ADMIN_REGULATION 行政法规 / DEPT_RULE 部门规章 / ASSOC_STANDARD 协会准则 / ASSOC_GUIDE 协会指引 / EXPERT_GUIDE 专家指引 / NATIONAL_STANDARD 国家标准 / SELF_REGULATION 自律规范',
    `issuing_body`        varchar(128) NULL DEFAULT NULL COMMENT '发布机构',
    `issued_at`           date         NULL DEFAULT NULL COMMENT '发布日期',
    `effective_from`      date         NULL DEFAULT NULL COMMENT '🔴 生效起',
    `effective_until`     date         NOT NULL DEFAULT '9999-12-31' COMMENT '🔴 生效止。9999-12-31 = 现行；有值 = 已废止或即将失效。G-04 拿它与 report_date 比对',
    `superseded_by`       varchar(64)  NULL DEFAULT NULL COMMENT '被哪个文号取代（G-04 的 WARN 要提示新文号，取这一列）',
    `supersedes`          varchar(64)  NULL DEFAULT NULL COMMENT '取代了哪个文号',
    `law_domain_priority` tinyint      NOT NULL DEFAULT 3 COMMENT '法域优先级 1–6（§4.7）：1 法律 / 2 强制法 / 3 执业准则 / 4 专业规范 / 5 专家指引 / 6 机构内部。🔴 优先级 5 永不升级为 BLOCK',
    `full_text_file_id`   bigint       NULL DEFAULT NULL COMMENT '准则全文文件，弱引用 infra_file.id',
    `status`              tinyint      NOT NULL DEFAULT 1 COMMENT '状态：0 停用 / 1 启用',
    `creator`             varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 准则被废止不等于被删除：废止的准则仍要能被历史报告引用并查出「当时是有效的」）',
    `tenant_id`           bigint       NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台预置（准则是国家法规，所有机构共用一份），读取走脚本 03 头部约定 7 的口径',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_standard_code` (`standard_code` ASC) USING BTREE COMMENT '🔴 全局唯一，同 qlzg_category.category_code 的理由',
    INDEX `idx_effective` (`effective_from` ASC, `effective_until` ASC) USING BTREE COMMENT '🔴 G-04 准则有效性校验的主路径',
    INDEX `idx_type_status` (`standard_type` ASC, `status` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估准则'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_standard_clause —— 准则条款（🔴 §8.2 的 Schema 事实源）
-- -----------------------------------------------------------------------------
-- 🔴 is_mandatory 直接决定由它派生的规则能不能配 BLOCK：
--    「应当」= 1，「可以」/「宜」= 0。拿一条「宜」去 BLOCK 住报告，是把建议当义务。
CREATE TABLE `qlzg_standard_clause`
(
    `id`               bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `standard_id`      bigint       NOT NULL COMMENT '所属准则，→ qlzg_standard.id',
    `clause_no`        varchar(32)  NOT NULL COMMENT '🔴 条款号，如「第十四条」',
    `clause_item`      varchar(32)  NULL DEFAULT NULL COMMENT '项号，如「(六)」',
    `clause_title`     varchar(255) NULL DEFAULT NULL COMMENT '条款标题',
    `clause_text`      mediumtext   NULL COMMENT '🔴 条款原文。存原文而不是存链接：30 年后外部链接一定失效，而报告要能自证「当时依据的是这句话」',
    `parent_clause_id` bigint       NULL DEFAULT NULL COMMENT '父条款（条款树）',
    `level`            int          NOT NULL DEFAULT 1 COMMENT '层级',
    `sort`             int          NOT NULL DEFAULT 0 COMMENT '顺序',
    `is_mandatory`     tinyint      NOT NULL DEFAULT 0 COMMENT '🔴 「应当」= 1，「可以」/「宜」= 0。这一列直接决定由它派生的规则能不能配 BLOCK',
    `bound_rule_codes` json         NULL COMMENT '反查哪些 R 规则在守它',
    `bound_field_keys` json         NULL COMMENT '反查哪些字段由它约束',
    `creator`          varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`        bigint       NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台预置，同 qlzg_standard',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_standard_clause` (`standard_id` ASC, `clause_no` ASC, `sort` ASC) USING BTREE,
    INDEX `idx_parent` (`parent_clause_id` ASC) USING BTREE,
    INDEX `idx_mandatory` (`is_mandatory` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '准则条款（§8.2 的 Schema 事实源）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_regulatory_gate —— 监管闸口（G-01…G-10，🔴 权威定义与完整判定逻辑见 §11.12）
-- -----------------------------------------------------------------------------
-- 🔴 委托方资料真实性承诺函（法第 30 条）刻意不单独占一个闸口——它由两处覆盖：
--    R21（委托人及使用人非空）+ R25（四类依据齐备）在出稿前查，
--    G-09 的归档清单把「委托合同 + 承诺函」列为必备件。
--    🔴 单独立闸会与 R21/R25 重复判定，且同一件事两处判定必然有一天不一致。
-- 🔴 MVP 只交付 G-04 相关的表结构与 I5 的闸 C；十道闸口的完整判定随 I19/I20。
--    🔴 G-04 是本清单里唯一有硬 deadline 的一项：2026-12-31 前必须上线
--       （〔2026〕5/6/7 号三份准则 2027-01-01 同时生效）。
CREATE TABLE `qlzg_regulatory_gate`
(
    `id`            bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `project_id`    bigint        NOT NULL COMMENT '项目编号',
    `report_id`     bigint        NULL DEFAULT NULL COMMENT '报告编号（成文期 / 出稿期 / 结案期的闸口才有）',
    `gate_code`     varchar(8)    NOT NULL COMMENT '🔴 闸口码 G-01…G-10',
    `gate_name`     varchar(128)  NOT NULL COMMENT '闸口名称',
    `law_basis`     varchar(255)  NULL DEFAULT NULL COMMENT '法律依据，如「国资委令第12号 第22条」',
    `check_expr`    text          NULL COMMENT '可执行的判定表达式',
    `check_params`  json          NULL COMMENT '判定参数',
    `result`        varchar(16)   NOT NULL DEFAULT 'PENDING' COMMENT '🔴 判定结果：PASS / BLOCK / WARN / PENDING',
    `checked_at`    datetime      NULL DEFAULT NULL COMMENT '判定时间',
    `deadline`      datetime      NULL DEFAULT NULL COMMENT '🔴 倒计时类闸口的到期时刻，如基准日 + 8 个月（G-06）',
    `remind_days`   json          NULL DEFAULT NULL COMMENT '三级提醒天数，如 [30,7,1]',
    `reminded_at`   json          NULL DEFAULT NULL COMMENT '已提醒的时刻列表（与 remind_days 一一对应，防重复提醒）',
    `evidence_json` json          NULL COMMENT '判定用到的原始值（🔴 与 qlzg_review_run.hit_detail 同一条纪律：结论必须能点开看到依据）',
    `handled_by`    bigint        NULL DEFAULT NULL COMMENT '处理人',
    `handle_note`   varchar(500)  NULL DEFAULT NULL COMMENT '处理说明',
    `creator`       varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`     bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_project_gate` (`project_id` ASC, `gate_code` ASC) USING BTREE,
    INDEX `idx_report_gate` (`report_id` ASC, `gate_code` ASC) USING BTREE,
    INDEX `idx_result_deadline` (`result` ASC, `deadline` ASC) USING BTREE COMMENT '🔴 倒计时类闸口（G-06 核准 8 个月窗口、G-07 结果 1 年有效期）的扫描路径',
    INDEX `idx_gate_result` (`gate_code` ASC, `result` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '监管闸口 G-01…G-10（🔴 本表是摘要，权威定义见 §11.12，两处必须一致）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- J 组：零 AI 作业
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_phrase —— 话术库（🔴 M0 还能「快」的关键机制）
-- -----------------------------------------------------------------------------
-- 🔴 三个设计要点：
--    ① trigger_expr 让话术按标的属性自动排序——划拨地块的报告一进来，
--       「划拨土地使用权限制」话术就排第一，评估师不用搜；
--    ② review_status 是质量闸，未审核的话术不会污染报告（只有 APPROVED 进候选）；
--    ③ usage_count + source=FROM_AI_EDITED 是设计原则 #12（私有数据优先）的落地——
--       M2 生成的段落被评估师改好之后，一键沉淀为机构话术，下次 M0 就能直接用。
--       🔴 这是 M2 反哺 M0 的唯一通道，也是「越用越便宜」的机制。
CREATE TABLE `qlzg_phrase`
(
    `id`            bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `phrase_name`   varchar(255) NOT NULL COMMENT '话术名称',
    `category_code` varchar(64)  NULL DEFAULT NULL COMMENT '挂在哪个品类，可空 = 通用',
    `section_code`  varchar(64)  NULL DEFAULT NULL COMMENT '挂在哪个章节位置',
    `content`       text         NOT NULL COMMENT '🔴 话术正文，支持 {field_key} 占位符（插入时自动绑定当前标的的字段值）',
    `placeholders`  json         NULL COMMENT '从 content 里解析出的占位符清单（🔴 发布时解析，运行时不重算）',
    `trigger_expr`  json         NULL COMMENT '🔴 触发条件，如 {"right_type":"划拨","purpose":"抵押"}。满足条件的话术在候选列表里排到最前（PHRASE_TRIGGER_EXPR_INVALID）',
    `score_base`    int          NOT NULL DEFAULT 0 COMMENT '基础排序分',
    `review_status` varchar(16)  NOT NULL DEFAULT 'DRAFT' COMMENT '🔴 质量闸：DRAFT / APPROVED / REJECTED。只有 APPROVED 进候选（PHRASE_NOT_APPROVED）',
    `reviewed_by`   bigint       NULL DEFAULT NULL COMMENT '审核人（技术负责人，I26 加审核流）',
    `reviewed_at`   datetime     NULL DEFAULT NULL COMMENT '审核时间',
    `org_id`        bigint       NULL DEFAULT NULL COMMENT '🔴 可空 = 平台公共话术；非空 = 机构自有话术',
    `usage_count`   int          NOT NULL DEFAULT 0 COMMENT '🔴 命中次数（次级排序）。与 qlzg_account_mapping.usage_count 是同一个「越用越准」机制',
    `source`        varchar(16)   NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL 人工编写 / 🔴 FROM_AI_EDITED 从 AI 生成结果改写沉淀而来——形成「机构越用越准」的正反馈',
    `creator`       varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`     bigint       NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台公共话术（与 org_id 可空是同一件事的两个记法），读取走脚本 03 头部约定 7 的口径',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_candidate` (`category_code` ASC, `section_code` ASC, `review_status` ASC, `score_base` ASC) USING BTREE COMMENT '🔴 候选列表的主查询路径：按品类 + 章节筛，只要 APPROVED，按基础分排',
    INDEX `idx_org` (`org_id` ASC) USING BTREE,
    INDEX `idx_usage` (`usage_count` ASC) USING BTREE COMMENT '次级排序用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '话术库（🔴 M0 还能「快」的关键机制）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- K 组：档案
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_archive —— 归档
-- -----------------------------------------------------------------------------
-- 🔴 retention_years 15 或 30（法第 29 条；法定评估 30）。retain_until = 归档日 + retention_years，
--    由 job 定期扫描。🔴 保留期锁随 I5 交付，闸 G-09 完整随 I20。
-- 🔴 is_immutable 恒为 1：归档后只有下载与验签两个动作。
-- 🔴 integrity_checked_at：年度 Job 重算 sha256 与 file_manifest 比对，防存储介质静默损坏——
--    30 年尺度上这是必然事件，不是意外。
-- 🔴 migration_history append-only：30 年期需要跨存储迁移，
--    记录每次迁移的时间·源·目标·sha256 核对结果（§11.16.2）。
CREATE TABLE `qlzg_archive`
(
    `id`                  bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`           bigint       NOT NULL COMMENT '报告编号',
    `report_version_id`   bigint       NOT NULL COMMENT '🔴 归档的是哪一版',
    `project_id`          bigint       NOT NULL COMMENT '项目编号',
    `retention_years`     int          NOT NULL DEFAULT 15 COMMENT '🔴 保存年限：15 或 30（法第 29 条；法定评估 30）。写入时从 qlzg_category.retention_years 快照，不随品类配置变',
    `retain_until`        date         NOT NULL COMMENT '🔴 保留到期日 = 归档日 + retention_years，由 job 定期扫描。🔴 到期前删除文件一律阻断（B9：文件删除无保留期检查且物理不可逆 → 30 年法定档案的合规风险）',
    `archive_no`          varchar(64)  NULL DEFAULT NULL COMMENT '档案号',
    `chain_hash_final`    varchar(64)  NULL DEFAULT NULL COMMENT '🔴 审批链哈希终值另存一份（§1.7 ②）。随 I30 交付，MVP 恒为 NULL',
    `file_manifest`       json         NULL COMMENT '🔴 归档件清单：报告 Word / 计算成果表 Excel / 签章页扫描 / 全部溯源快照 / 审批记录 / 委托合同 / 承诺函，逐项带 file_id + sha256。G-09 与 D11 ④ 的完整性判定就读这一列',
    `is_immutable`        tinyint      NOT NULL DEFAULT 1 COMMENT '🔴 恒为 1：归档后只有下载与验签两个动作',
    `archived_by`         bigint       NULL DEFAULT NULL COMMENT '归档人',
    `archived_at`         datetime     NULL DEFAULT NULL COMMENT '归档时间（🔴 retain_until 的起算点）',
    `storage_location`    varchar(255) NULL DEFAULT NULL COMMENT '🔴 当前物理存储位置。30 年期需要跨存储迁移，这一列记录现在在哪',
    `integrity_checked_at` date        NULL DEFAULT NULL COMMENT '🔴 年度 Job 重算 sha256 与 file_manifest 比对的最近一次日期，防存储介质静默损坏',
    `migration_history`   json         NULL COMMENT '🔴 append-only，记录每次跨存储迁移的时间·源·目标·sha256 核对结果（§11.16.2）',
    `creator`             varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 归档记录不提供删除入口）',
    `tenant_id`           bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report` (`report_id` ASC) USING BTREE,
    INDEX `idx_project` (`project_id` ASC) USING BTREE,
    INDEX `idx_retain_until` (`retain_until` ASC) USING BTREE COMMENT '🔴 保留期扫描 job 用',
    INDEX `idx_integrity` (`integrity_checked_at` ASC) USING BTREE COMMENT '🔴 年度完整性校验 job 用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '档案归档（🔴 保存期 15 / 30 年，归档后不可变）'
  ROW_FORMAT = Dynamic;
