-- =============================================================================
-- 启凌智估（qlzg）增量脚本 04：财务数据（F 组）+ 测算与报告（G 组）
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》§10.4（F 组）、§10.5（G 组）
-- 前置依赖：03（qlzg_project / qlzg_subject / qlzg_case / qlzg_param_snapshot / qlzg_category 已建）
-- 迭代：I0（建表前置到 I0；F 组的业务逻辑随 I14、G 组随 I3/I4/I5，不在 MVP 内）
-- 本脚本建表 14 张：
--   F 财务数据   3：qlzg_financial_statement / qlzg_financial_item / qlzg_account_mapping
--   G 测算与报告 11：qlzg_calculation / qlzg_calc_result / qlzg_template / qlzg_template_version /
--                    qlzg_report / qlzg_report_section / qlzg_report_field / qlzg_report_version /
--                    qlzg_provenance / qlzg_sign / qlzg_report_share
--
-- 🔴 通用约定同脚本 03 头部（TenantBaseDO 的 6 列显式写出、ext_json 只有 5 张表、
--    created_at / created_by 一律读作 create_time / creator）。
-- 🔴 本仓不使用外键约束（照既有 dump 的风格），跨表引用一律是弱引用 + 服务层校验。
--    30 年档案尺度上加外键只会让归档迁移变脆，而引用完整性由闸 C 的 R 规则守。
-- =============================================================================

-- =============================================================================
-- F 组：财务数据（I14）
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_financial_statement —— 财务报表主表
-- -----------------------------------------------------------------------------
-- 🔴 is_base_period：《评估类第 2 号》要求基期确认。基期选错，后面五段预测全错。
-- 🔴 reconciliation_status / reconciliation_detail：三表勾稽校验
--    （资产 = 负债 + 权益、净利润勾稽、现金流量表间接法调节）。
--    财报是 AI 抽取最容易出错的地方，勾稽不过的报表拿去测算等于把错误放大到结论里。
CREATE TABLE `qlzg_financial_statement`
(
    `id`                    bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `subject_id`            bigint         NOT NULL COMMENT '标的编号，→ qlzg_subject.id',
    `company_name`          varchar(255)   NULL DEFAULT NULL COMMENT '报表主体名称快照',
    `statement_type`        varchar(16)    NOT NULL COMMENT '报表类型：BALANCE 资产负债 / INCOME 利润 / CASH_FLOW 现金流量',
    `period_type`           varchar(16)    NOT NULL COMMENT '期间类型：ANNUAL 年度 / INTERIM 中期',
    `period_end_date`       date           NOT NULL COMMENT '期末日期',
    `is_audited`            tinyint        NOT NULL DEFAULT 0 COMMENT '是否经审计',
    `auditor_name`          varchar(255)   NULL DEFAULT NULL COMMENT '审计机构名称',
    `audit_opinion`         varchar(16)    NULL DEFAULT NULL COMMENT '审计意见：UNQUALIFIED 无保留 / QUALIFIED 保留 / ADVERSE 否定 / DISCLAIMER 无法表示 / NONE 未审计',
    `audit_file_id`         bigint         NULL DEFAULT NULL COMMENT '🔴 专项审计报告文件（附件清单要求项），弱引用 infra_file.id',
    `currency`              varchar(8)     NOT NULL DEFAULT 'CNY' COMMENT '币种',
    `source_file_id`        bigint         NULL DEFAULT NULL COMMENT '上传的财报原件文件',
    `source_type`           varchar(16)    NOT NULL DEFAULT 'UPLOAD' COMMENT '来源：UPLOAD 上传 / DISCLOSURE 公开披露 / API 接口',
    `is_base_period`        tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否作为预测基期——《评估类第 2 号》要求基期确认。基期选错，后面五段预测全错',
    `reconciliation_status` varchar(16)    NOT NULL DEFAULT 'PENDING' COMMENT '🔴 三表勾稽校验结果：PENDING / PASSED / FAILED',
    `reconciliation_detail` json           NULL COMMENT '🔴 逐项勾稽差异：资产 = 负债 + 权益、净利润勾稽、现金流量表间接法调节',
    `creator`               varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`           datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`               varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`           datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`               bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`             bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_subject_period` (`subject_id` ASC, `period_end_date` ASC) USING BTREE,
    INDEX `idx_type_period` (`statement_type` ASC, `period_type` ASC) USING BTREE,
    INDEX `idx_base_period` (`subject_id` ASC, `is_base_period` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '财务报表主表'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_financial_item —— 报表科目明细
-- -----------------------------------------------------------------------------
-- 🔴 adjusted_amount 是「剔除非经常性损益后的口径」。收益法预测要用经常性口径，
--    直接拿 amount 去外推会把一次性的政府补助当成常态收入。
CREATE TABLE `qlzg_financial_item`
(
    `id`                   bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `statement_id`         bigint         NOT NULL COMMENT '所属报表，→ qlzg_financial_statement.id',
    `item_code`            varchar(64)    NOT NULL COMMENT '标准科目码',
    `item_name`            varchar(128)   NOT NULL COMMENT '标准科目名',
    `parent_item_code`     varchar(64)    NULL DEFAULT NULL COMMENT '父科目码',
    `level`                int            NOT NULL DEFAULT 1 COMMENT '科目层级',
    `amount`               decimal(24, 4) NULL DEFAULT NULL COMMENT '报表原值',
    `is_recurring`         tinyint        NOT NULL DEFAULT 1 COMMENT '🔴 是否经常性损益',
    `non_recurring_reason` varchar(500)   NULL DEFAULT NULL COMMENT '非经常性损益的认定理由',
    `adjusted_amount`      decimal(24, 4) NULL DEFAULT NULL COMMENT '🔴 剔除非经常性损益后的口径。收益法预测要用这一列——直接拿 amount 外推会把一次性的政府补助当成常态收入',
    `adjust_reason`        varchar(500)   NULL DEFAULT NULL COMMENT '调整理由',
    `period_end_date`      date           NULL DEFAULT NULL COMMENT '🔴 冗余期末日期，便于跨期横向比对时不用回 join 主表',
    `remark`               varchar(500)   NULL DEFAULT NULL COMMENT '备注',
    `creator`              varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`              varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_statement_item` (`statement_id` ASC, `item_code` ASC) USING BTREE,
    INDEX `idx_item_code` (`item_code` ASC) USING BTREE,
    INDEX `idx_parent` (`parent_item_code` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报表科目明细'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_account_mapping —— 科目映射（客户科目 → 标准科目）
-- -----------------------------------------------------------------------------
-- 🔴 这张表是「越用越准」的正反馈载体：同一客户的报表格式高度稳定，
--    第一次人工映射之后，第二次应该自动命中（mapping_source=HISTORY）。
--    这与 qlzg_phrase.usage_count 是同一个机制。
-- 🔴 is_tenant_default：把高频映射固化为租户级默认，避免每次上传都问一遍。
CREATE TABLE `qlzg_account_mapping`
(
    `id`                   bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `client_account_name`  varchar(128)  NOT NULL COMMENT '客户报表上的原始科目名',
    `client_account_code`  varchar(64)   NULL DEFAULT NULL COMMENT '客户科目码',
    `standard_item_code`   varchar(64)   NOT NULL COMMENT '映射到的标准科目码，→ qlzg_financial_item.item_code',
    `standard_item_name`   varchar(128)  NULL DEFAULT NULL COMMENT '标准科目名快照',
    `mapping_source`       varchar(16)   NOT NULL COMMENT '映射来源：MANUAL 人工 / AI 自动 / HISTORY 历史命中',
    `confidence`           decimal(5, 4) NULL DEFAULT NULL COMMENT 'AI 映射的置信度；MANUAL 时为 NULL',
    `usage_count`          int           NOT NULL DEFAULT 0 COMMENT '🔴 命中次数，用于把高频映射固化为租户级默认',
    `is_tenant_default`    tinyint       NOT NULL DEFAULT 0 COMMENT '是否已固化为租户级默认映射',
    `creator`              varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`              varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_tenant_client_name` (`tenant_id` ASC, `client_account_name` ASC) USING BTREE COMMENT '🔴 上传财报时按客户科目名查历史映射的主路径',
    INDEX `idx_standard` (`standard_item_code` ASC) USING BTREE,
    INDEX `idx_default` (`tenant_id` ASC, `is_tenant_default` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '科目映射（客户科目 → 标准科目，越用越准）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- G 组：测算与报告
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_calculation —— 一次测算（🔴 §2.4 预留决策 #4：不为任何方法建列）
-- -----------------------------------------------------------------------------
-- 🔴 全部输入 / 全部输出都进 JSON 快照，一个方法一列都不建。
--    24 个 ValuationMethod 各有自己的参数形状，建列意味着每加一个方法改一次表；
--    而 output_snapshot 连中间步骤都存（如 AdjustmentChain 每步之后的值），
--    这样「你重算一遍给我看」才能逐步对得上。
-- 🔴 「同输入两次跑结果 bit 级一致」是 D5 验收项，实现方式四条：
--    ① 不用 double，全程 BigDecimal 且显式指定 scale 与 RoundingMode
--       （默认 HALF_UP，scale 由 qlzg_category.param_schema 声明）；
--    ② 不用 HashMap 的遍历顺序（改 LinkedHashMap）；
--    ③ 不引入随机数；
--    ④ engine_version 参与结果指纹。
--    🔴 这条约束比看起来重要——评估报告被质询时「你重算一遍给我看」是标准动作，
--       重算结果不一致等于自证不可靠。
CREATE TABLE `qlzg_calculation`
(
    `id`               bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`        bigint         NULL DEFAULT NULL COMMENT '报告编号，→ qlzg_report.id',
    `subject_id`       bigint         NOT NULL COMMENT '标的编号，→ qlzg_subject.id',
    `method_code`      varchar(64)    NOT NULL COMMENT '评估方法码，对应 24 个 ValuationMethod 之一（CALCULATION_METHOD_NOT_ALLOWED：不在品类 method_codes.allowed 里则拒绝）',
    `input_snapshot`   json           NOT NULL COMMENT '🔴 全部输入：参数快照 ID 列表 + 案例集 ID 列表 + 标的属性 + 开关（如期中 / 期末折现）。CALCULATION_INPUT_REQUIRED',
    `output_snapshot`  json           NOT NULL COMMENT '🔴 全部输出，含中间步骤（如 AdjustmentChain 每步之后的值）',
    `engine_version`   varchar(32)    NOT NULL COMMENT '🔴 测算引擎版本号，代码里维护，改了算法就升版本。参与结果指纹，是「可复现」的一半（另一半是 qlzg_param_snapshot）',
    `result_value`     decimal(24, 2) NULL DEFAULT NULL COMMENT '该方法得出的评估值',
    `result_value_upper` decimal(24, 2) NULL DEFAULT NULL COMMENT '区间上界（如有）',
    `result_value_lower` decimal(24, 2) NULL DEFAULT NULL COMMENT '区间下界（如有）',
    `duration_ms`      int            NULL DEFAULT NULL COMMENT '耗时（毫秒）',
    `status`           varchar(16)    NOT NULL DEFAULT 'SUCCESS' COMMENT '状态：SUCCESS / FAILED / 🔴 STALE（输入变了但没重算 → 复核时 R11 会拦，CALCULATION_STALE）',
    `provenance_ids`   json           NULL COMMENT '溯源编号列表',
    `creator`          varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`        bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report` (`report_id` ASC) USING BTREE,
    INDEX `idx_subject_method` (`subject_id` ASC, `method_code` ASC) USING BTREE,
    INDEX `idx_status` (`status` ASC) USING BTREE COMMENT 'R11 扫 STALE 用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '一次测算（输入输出全量 JSON 快照，不为任何方法建列）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_calc_result —— 测算结果确定（多方法综合）
-- -----------------------------------------------------------------------------
-- 🔴 determination_reason：法第 26 条要求「综合分析」，多方法结果差异大时必须说明取舍理由（→ R08）。
-- 🔴 final_value_in_words 是中文大写金额，→ R07 一致性校验（大小写金额不一致是报告最常见的硬伤）。
CREATE TABLE `qlzg_calc_result`
(
    `id`                   bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`            bigint         NOT NULL COMMENT '报告编号',
    `subject_id`           bigint         NOT NULL COMMENT '标的编号',
    `calculation_ids`      json           NULL COMMENT '参与综合的各次测算 ID 列表',
    `combine_type`         varchar(32)    NOT NULL COMMENT '🔴 综合方式：SINGLE 单一方法 / ARITHMETIC_MEAN 算术平均 / WEIGHTED 加权 / RANGE 区间 / PROFESSIONAL_JUDGMENT 专业判断。WEIGHTED 对齐 §3.4.3 Equidam 的「5 种方法加权」',
    `weights`              json           NULL COMMENT '加权时的权重表（combine_type=WEIGHTED 时必填）',
    `final_value`          decimal(24, 2) NULL DEFAULT NULL COMMENT '最终评估值',
    `final_unit_price`     decimal(24, 2) NULL DEFAULT NULL COMMENT '最终单价',
    `final_value_in_words` varchar(255)   NULL DEFAULT NULL COMMENT '🔴 中文大写金额 → R07 一致性校验',
    `value_type`           varchar(32)    NULL DEFAULT NULL COMMENT '价值类型',
    `determination_reason` varchar(2000)  NULL DEFAULT NULL COMMENT '🔴 为什么取这个值。法第 26 条要求「综合分析」，多方法结果差异大时必须说明取舍理由 → R08',
    `deviation_rate`       decimal(8, 4)  NULL DEFAULT NULL COMMENT '各方法结果的离散度，🔴 超阈值触发 R09 WARN',
    `provenance_ids`       json           NULL COMMENT '溯源编号列表',
    `creator`              varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`              varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report_subject` (`report_id` ASC, `subject_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '测算结果确定（多方法综合）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_template —— 报告模板
-- -----------------------------------------------------------------------------
-- 🔴 placeholder_closure_status 是「闸 B 左移」的静态校验结果：
--    模板发布时就扫一遍占位符能不能被 field_key 全部闭合，FAILED 则不允许发布。
--    等到出稿时才发现占位符闭合不上，评估师已经白等了一次渲染。
-- 🔴 current_version_id 指向 qlzg_template_version 的当前版；
--    🔴 历史版永不删除，也不做滚动窗口（§11.17.5）。
CREATE TABLE `qlzg_template`
(
    `id`                         bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `template_name`              varchar(255) NOT NULL COMMENT '模板名称',
    `category_code`              varchar(64)  NOT NULL COMMENT '适用品类码，→ qlzg_category.category_code',
    `org_id`                     bigint       NULL DEFAULT NULL COMMENT '🔴 可空 = 平台公共模板；非空 = 机构自有模板',
    `file_id`                    bigint       NULL DEFAULT NULL COMMENT '当前版的 .docx 文件，弱引用 infra_file.id（🔴 权威版本在 qlzg_template_version.file_id，本列只是给列表页快速取用）',
    `version_no`                 varchar(32)  NULL DEFAULT NULL COMMENT '当前版本号文本',
    `field_mapping`              json         NULL COMMENT '🔴 Word 占位符 ↔ field_key 双向映射',
    `section_schema_version`     varchar(32)  NULL DEFAULT NULL COMMENT '🔴 绑定它实例化自哪一版 qlzg_category.section_schema',
    `clause_bound_sections`      json         NULL COMMENT '章节 ↔ clause_ref 映射',
    `supports_mode`              json         NULL COMMENT '支持 M0 / M1 / M2 哪几档',
    `placeholder_closure_status` varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT '🔴 闸 B 左移的静态校验结果：PENDING / PASSED / FAILED。FAILED 则不允许发布（TEMPLATE_PLACEHOLDER_NOT_CLOSED）',
    `placeholder_closure_detail` json         NULL COMMENT '逐个未闭合占位符的明细',
    `is_published`               tinyint      NOT NULL DEFAULT 0 COMMENT '是否已发布（TEMPLATE_NOT_PUBLISHED：未发布的模板不能用来出报告）',
    `published_by`               bigint       NULL DEFAULT NULL COMMENT '发布人',
    `published_at`               datetime     NULL DEFAULT NULL COMMENT '发布时间',
    `usage_count`                int          NOT NULL DEFAULT 0 COMMENT '被使用次数',
    `current_version_id`         bigint       NULL DEFAULT NULL COMMENT '🔴 指向 qlzg_template_version 的当前版。🔴 历史版永不删除，也不做滚动窗口（§11.17.5）',
    `creator`                    varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                    varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                    bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`                  bigint       NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台公共模板（与 org_id 可空是同一件事的两个记法：org_id 记归属机构，tenant_id 记可见域），读取走脚本 03 头部约定 7 的口径',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_category_published` (`category_code` ASC, `is_published` ASC) USING BTREE,
    INDEX `idx_org` (`org_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报告模板'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_template_version —— 模板的不可变版本（§11.17.5）
-- -----------------------------------------------------------------------------
-- 🔴🔴 本表最重要的一条纪律：qlzg_report 记的是 template_version_id，不是 template_id。
--    这是「整个模板子系统最重要的一行代码」。
-- 🔴 且本表刻意不抄 infra_form_design_version 的 100 版滚动窗口——
--    报告模板要撑 30 年档案，滚掉第 1 版就等于让 2026 年的报告在 2056 年渲染不出来。守卫见测试 #30。
-- 🔴 seal_position 存相对比例（页宽 / 页高的百分比），不存绝对 mm：
--    换纸张、换打印机、换 LibreOffice 版本，绝对坐标全废，相对比例还活着。
CREATE TABLE `qlzg_template_version`
(
    `id`                         bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `template_id`                bigint       NOT NULL COMMENT '所属模板，→ qlzg_template.id',
    `version_no`                 int          NOT NULL COMMENT '🔴 版本号，单调递增，永不回收',
    `file_id`                    bigint       NOT NULL COMMENT '🔴 该版的 .docx 原件，归档时一并快照。弱引用 infra_file.id',
    `field_mapping_snapshot`     json         NULL COMMENT '🔴 冻结这一版的占位符 ↔ 字段映射（TEMPLATE_VERSION_IMMUTABLE：发布后不可改）',
    `section_schema_snapshot`    json         NULL COMMENT '🔴 冻结这一版的章节树，含 clause_ref',
    `seal_position`              json         NULL COMMENT '🔴 公章位与签名位。存相对比例（页宽 / 页高的百分比），不存绝对 mm——换纸张、换打印机、换渲染器版本，绝对坐标全废',
    `placeholder_closure_status` varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / PASSED / FAILED',
    `placeholder_closure_detail` json         NULL COMMENT '逐个未闭合占位符的明细',
    `published_by`               bigint       NULL DEFAULT NULL COMMENT '发布人',
    `published_at`               datetime     NULL DEFAULT NULL COMMENT '发布时间',
    `is_current`                 tinyint      NOT NULL DEFAULT 0 COMMENT '是否为当前版（与 qlzg_template.current_version_id 互为校验）',
    `change_note`                varchar(500) NULL DEFAULT NULL COMMENT '本版变更说明',
    `creator`                    varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                    varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                    bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 本表不提供删除入口：滚掉历史版等于让旧报告渲染不出来，守卫见测试 #30）',
    `tenant_id`                  bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_template_version` (`template_id` ASC, `version_no` ASC) USING BTREE,
    INDEX `idx_template_current` (`template_id` ASC, `is_current` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报告模板的不可变版本（🔴 历史版永不删除、不做滚动窗口）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_report —— 报告
-- -----------------------------------------------------------------------------
-- 🔴🔴 template_version_id 不是 template_id。见 qlzg_template_version 头部。
-- 🔴 finalized_at：首次进入 FINALIZED 的时刻，只写一次、永不更新
--    （UPDATE ... SET finalized_at=? WHERE finalized_at IS NULL）。
--    🔴 用「首次」而不是「最近一次」：「报告已经交出去了、资料还在动」这个执业风险
--       从第一次定稿就开始了；用最近一次会把「第一版交出后、第二版前补的资料」漏掉，
--       而那恰恰是最需要披露的一批。修订产生的新版本时间戳在 qlzg_report_version.create_time 里。
-- 🔴 review_mode_effective：报告创建时解析三级配置的结果，之后永不随配置变更而变。
--    🔴 OFF 时 review_waiver_id 必非空——那是 reviewWaiverService.requireTraced() 的断言依据，
--       缺了就抛 REVIEW_OFF_UNTRACED。
-- 🔴 ai_token_cap：单份报告的 token 上限，报告创建时按档位快照（M1 / M2 房地产 / M2 股权 =
--    标准单次成本 × 2.5，E 档 OPEN_API = × 2.0，调用方行为不可观测所以收紧一档），之后不随配置变。
--    检查点在 M2 九步管线的步与步之间，超限则落一行 METERING_CAP_EXCEEDED 审计并抛同名错误码
--    （🔴 不是 QUOTA_EXCEEDED，两个错误码不能混）。
--    🔴 这几个倍数与《商业模式设计 V5》§3 的熔断倍数是同一个事实的两份拷贝，必须同改。
--    🔴 它在渲染之前触发，所以不会产生半个文件。
CREATE TABLE `qlzg_report`
(
    `id`                     bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_no`              varchar(64)    NOT NULL COMMENT '🔴 报告编号，发号器生成，机构内唯一，含品类与年份段。不接受前端传入',
    `project_id`             bigint         NOT NULL COMMENT '所属项目，→ qlzg_project.id',
    `subject_id`             bigint         NOT NULL COMMENT '标的编号，→ qlzg_subject.id',
    `template_id`            bigint         NULL DEFAULT NULL COMMENT '模板编号，→ qlzg_template.id。🔴 仅供列表页展示「用的是哪个模板」，渲染与复现一律看 template_version_id',
    `template_version_id`    bigint         NOT NULL COMMENT '🔴🔴 模板版本编号，→ qlzg_template_version.id。不是 template_id —— 「整个模板子系统最重要的一行代码」（§11.17.5）',
    `report_type`            varchar(16)    NOT NULL COMMENT '交付物类型：TECHNICAL 技术报告 / RESULT 结果报告 / CALC_SHEET 测算成果表',
    `title`                  varchar(255)   NOT NULL COMMENT '报告标题',
    `status`                 varchar(32)    NOT NULL DEFAULT 'DRAFT' COMMENT '🔴 报告状态机（§9.4）。MVP 只交付主线 DRAFT → 闸 C → FINALIZED；PENDING_REVIEW / REVIEW_L1|L2|L3_PASSED / SIGNED / ARCHIVED 是三条可选尾巴（架构守卫 A3：这些状态字面量只允许出现在 workflow / sign / archive 包路径下）',
    `version_no`             int            NOT NULL DEFAULT 1 COMMENT '当前版本号',
    `current_version_id`     bigint         NULL DEFAULT NULL COMMENT '当前版本，→ qlzg_report_version.id',
    `mode`                   varchar(8)     NOT NULL DEFAULT 'M0' COMMENT '🔴 作业档位：M0 零 AI / M1 半自动 / M2 AI 九步管线（§9.2）',
    `word_file_id`           bigint         NULL DEFAULT NULL COMMENT 'Word 交付物文件',
    `excel_file_id`          bigint         NULL DEFAULT NULL COMMENT 'Excel 测算成果表文件',
    `pdf_file_id`            bigint         NULL DEFAULT NULL COMMENT '🔴 PDF 交付物文件，MVP 恒为 NULL（§7.6：Word→PDF 依赖 LibreOffice / Gotenberg，不在 MVP 内）',
    `token_cost`             decimal(12, 6) NOT NULL DEFAULT 0.000000 COMMENT '🔴 本报告消耗的 token 成本。M0 恒为 0，且可由 agent_usage_log 反查证明（D 组验收：verifyNoInteractions(aiModelApi)）',
    `ai_token_cap`           int            NOT NULL COMMENT '🔴 单份报告的 token 上限，报告创建时按档位快照（M1 / M2 = 标准单次成本 × 2.5，E 档 OPEN_API = × 2.0），之后不随配置变。超限抛 METERING_CAP_EXCEEDED，🔴 不是 QUOTA_EXCEEDED。检查点在 M2 九步管线的步与步之间，🔴 在渲染之前触发，所以不会产生半个文件',
    `finalized_at`           datetime       NULL DEFAULT NULL COMMENT '🔴 首次进入 FINALIZED 的时刻，只写一次、永不更新：UPDATE ... SET finalized_at=? WHERE finalized_at IS NULL。它是「定稿后补料」披露判定（§11.1.1 / R28 子条件）的基准',
    `review_id`              bigint         NULL DEFAULT NULL COMMENT '最近一次复核运行，→ qlzg_review.id（脚本 05 建表）',
    `review_mode`            varchar(16)    NULL DEFAULT NULL COMMENT '🔴 报告级复核档位，可空 = 继承项目级。三级配置的第 ③ 级',
    `review_mode_effective`  varchar(16)    NULL DEFAULT NULL COMMENT '🔴 报告创建时解析三级配置的结果：ENFORCE / ADVISORY / OFF 三档之一，之后永不随配置变更而变（§11.9.2.3）。🔴 OFF 时 review_waiver_id 必非空，缺了抛 REVIEW_OFF_UNTRACED',
    `review_waiver_id`       bigint         NULL DEFAULT NULL COMMENT '复核降级留痕，→ qlzg_review_waiver.id（脚本 05 建表）',
    `gate_c_bypassed`        tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否走了非 ENFORCE 通道。ADVISORY 与 OFF 都是 1',
    `gate_c_bypassed_run_id` bigint         NULL DEFAULT NULL COMMENT '放行时那一次 qlzg_review 的 id',
    `sign_id`                bigint         NULL DEFAULT NULL COMMENT '签章记录，→ qlzg_sign.id',
    `archive_id`             bigint         NULL DEFAULT NULL COMMENT '归档记录，→ qlzg_archive.id（脚本 05 建表）',
    `placeholder_remaining`  int            NOT NULL DEFAULT 0 COMMENT '🔴 剩余未闭合占位符数，> 0 则闸 B 阻断出稿（REPORT_PLACEHOLDER_REMAINING）',
    `ext_json`               json           NULL COMMENT '🔴 机构自定义属性，事实源 qlzg_field_def（entity_type=QLZG_REPORT）：「报告使用限制备注」「内部归档号」「是否需要英文版」',
    `creator`                varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`            datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`            datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`              bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_report_no` (`tenant_id` ASC, `report_no` ASC) USING BTREE COMMENT '机构内唯一（REPORT_NO_DUPLICATE）',
    INDEX `idx_project` (`project_id` ASC) USING BTREE,
    INDEX `idx_subject` (`subject_id` ASC) USING BTREE,
    INDEX `idx_status` (`status` ASC) USING BTREE,
    INDEX `idx_template_version` (`template_version_id` ASC) USING BTREE COMMENT '🔴 反查「这一版模板被哪些报告用了」——模板要删要改之前必须先跑这条',
    INDEX `idx_finalized_at` (`finalized_at` ASC) USING BTREE COMMENT 'R28 定稿后补料披露扫描用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估报告'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_report_section —— 报告章节实例
-- -----------------------------------------------------------------------------
-- 🔴 clause_ref 是准则条款号（如「〔2018〕35号 第十四条(六)」），G-04 会逐个校验它的有效性：
--    引用已废止准则 → BLOCK；即将在使用期内失效 → WARN + 提示新文号。
-- 🔴 word_bookmark 供溯源跳转与局部改写定位：M2 只重写一个章节时，靠它定位到 Word 里的位置。
CREATE TABLE `qlzg_report_section`
(
    `id`            bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`     bigint       NOT NULL COMMENT '所属报告',
    `parent_id`     bigint       NULL DEFAULT NULL COMMENT '父章节（树形结构）',
    `section_code`  varchar(64)  NOT NULL COMMENT '章节码',
    `section_title` varchar(255) NOT NULL COMMENT '章节标题',
    `clause_ref`    varchar(128) NULL DEFAULT NULL COMMENT '🔴 准则条款号，如「〔2018〕35号 第十四条(六)」。G-04 逐个校验有效性：引用废止准则 → BLOCK；即将失效 → WARN + 提示新文号',
    `schema_path`   varchar(255) NULL DEFAULT NULL COMMENT '在 qlzg_category.section_schema 里的路径',
    `level`         int          NOT NULL DEFAULT 1 COMMENT '章节层级',
    `sort`          int          NOT NULL DEFAULT 0 COMMENT '同级顺序',
    `content_mode`  varchar(16)  NOT NULL DEFAULT 'STATIC' COMMENT '内容来源：STATIC 静态文本 / PHRASE 话术 / AI 生成 / MIXED 混合',
    `render_status` varchar(16)  NULL DEFAULT NULL COMMENT '渲染状态',
    `word_bookmark` varchar(128) NULL DEFAULT NULL COMMENT '🔴 Word 里的书签名，供溯源跳转与局部改写定位',
    `creator`       varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`     bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report_sort` (`report_id` ASC, `sort` ASC) USING BTREE,
    INDEX `idx_parent` (`parent_id` ASC) USING BTREE,
    INDEX `idx_clause_ref` (`clause_ref` ASC) USING BTREE COMMENT 'G-04 准则有效性校验反查用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报告章节实例'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_report_field —— 报告字段（🔴 全系统最核心的一张表）
-- -----------------------------------------------------------------------------
-- 🔴 field_kind 是闸 A 的判定依据：source_type=AI 且 field_kind ≠ TEXT → 拒绝写入
--    （GATE_A_NUMERIC_LEAK）。AI 不许产出数字，数字只能来自测算 / 抽取 / 人工。
-- 🔴 is_marked：source_type ∈ {AI, DEFAULT} 时强制为 1 → 前端标红（设计原则 #5）。
-- 🔴 is_confirmed：is_marked=1 且 is_confirmed=0 → R16 BLOCK，不允许出稿。
--    「标红但没确认」是 AI 内容进入法定报告的唯一通道，必须堵死。
CREATE TABLE `qlzg_report_field`
(
    `id`            bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`     bigint         NOT NULL COMMENT '所属报告',
    `section_id`    bigint         NULL DEFAULT NULL COMMENT '所属章节，→ qlzg_report_section.id',
    `field_key`     varchar(64)    NOT NULL COMMENT '字段键，由 qlzg_category.param_schema / section_schema 声明',
    `field_kind`    varchar(16)    NOT NULL DEFAULT 'TEXT' COMMENT '🔴 字段种类：TEXT / AMOUNT 金额 / RATE 比率 / AREA 面积 / COUNT 数量 / DATE。闸 A 靠这一列判定：source_type=AI 且 field_kind ≠ TEXT → 拒绝写入',
    `value_str`     varchar(2000)  NULL DEFAULT NULL COMMENT '字符串值',
    `value_num`     decimal(24, 8) NULL DEFAULT NULL COMMENT '数值值',
    `value_date`    date           NULL DEFAULT NULL COMMENT '日期值',
    `value_json`    json           NULL COMMENT '复合值（四态存值）',
    `source_type`   varchar(16)    NOT NULL COMMENT '🔴 值的来源：MANUAL 人工 / PHRASE 话术 / CALC 测算 / EXTRACT 资料抽取 / AI 生成 / DEFAULT 默认值。三档（M0/M1/M2）共用这一列',
    `source_ref_id` bigint         NULL DEFAULT NULL COMMENT '来源记录 ID（话术 ID / 测算 ID / 资料字段 ID）',
    `provenance_id` bigint         NULL DEFAULT NULL COMMENT '溯源编号，→ qlzg_provenance.id',
    `is_marked`     tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否需要人工确认标红。source_type ∈ {AI, DEFAULT} 时强制为 1 → 前端标红（设计原则 #5）',
    `is_confirmed`  tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否已人工确认。is_marked=1 且 is_confirmed=0 → R16 BLOCK，不允许出稿',
    `confirmed_by`  bigint         NULL DEFAULT NULL COMMENT '确认人',
    `confirmed_at`  datetime       NULL DEFAULT NULL COMMENT '确认时间',
    `placeholder`   varchar(128)   NULL DEFAULT NULL COMMENT 'Word 占位符名（闸 B 扫描用；qlzg_report.placeholder_remaining 就是数这一列里没被闭合的）',
    `sort`          int            NOT NULL DEFAULT 0 COMMENT '顺序',
    `creator`       varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`     bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report_key` (`report_id` ASC, `field_key` ASC) USING BTREE,
    INDEX `idx_section` (`section_id` ASC, `sort` ASC) USING BTREE,
    INDEX `idx_mark_unconfirmed` (`is_marked` ASC, `is_confirmed` ASC) USING BTREE COMMENT '🔴 R16 扫「标红但未确认」用',
    INDEX `idx_source_type` (`source_type` ASC) USING BTREE COMMENT '闸 A 与「AI 含量」统计用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报告字段（🔴 全系统最核心的一张表）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_report_version —— 报告版本
-- -----------------------------------------------------------------------------
-- 🔴 snapshot_json 是整份报告的字段全量快照，用于 15 / 30 年后复现。
-- 🔴 chain_hash_at_version：V5 随 I30 交付，MVP 期恒为 NULL——
--    链式哈希固化的是审批链，三级人审移出 MVP 之后就没有链可固。
CREATE TABLE `qlzg_report_version`
(
    `id`                   bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`            bigint       NOT NULL COMMENT '所属报告',
    `version_no`           int          NOT NULL COMMENT '版本号',
    `snapshot_json`        longtext     NULL COMMENT '🔴 整份报告的字段全量快照，用于 15 / 30 年后复现',
    `word_file_id`         bigint       NULL DEFAULT NULL COMMENT '该版 Word 文件',
    `excel_file_id`        bigint       NULL DEFAULT NULL COMMENT '该版 Excel 文件',
    `pdf_file_id`          bigint       NULL DEFAULT NULL COMMENT '该版 PDF 文件（MVP 恒为 NULL）',
    `diff_from_prev`       json         NULL COMMENT '🔴 单元格级 diff：{field_key, old_value, new_value, old_source, new_source}，前端红标显示',
    `change_summary`       varchar(500) NULL DEFAULT NULL COMMENT '本版变更摘要',
    `chain_hash_at_version` varchar(64) NULL DEFAULT NULL COMMENT '该版本的审批链哈希终值。🔴 V5：随 I30 交付，MVP 期恒为 NULL——链式哈希固化的是审批链，三级人审移出 MVP 之后就没有链可固',
    `creator`              varchar(64)  NULL DEFAULT '' COMMENT '创建者（🔴 V5 删掉了 V4 在这里另写的一对 created_by / created_at，见 §10.1 约定 5）',
    `create_time`          datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间（🔴 即本版定稿时间）',
    `updater`              varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_report_version` (`report_id` ASC, `version_no` ASC) USING BTREE,
    INDEX `idx_report_create_time` (`report_id` ASC, `create_time` ASC) USING BTREE COMMENT '🔴 「定稿后补料」判定用它与 qlzg_report.finalized_at 比对'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报告版本'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_provenance —— 溯源（🔴 存原文快照，不存指针）
-- -----------------------------------------------------------------------------
-- 🔴 法第 29 条要求 15 / 30 年可读 → 指针会失效，快照不会。
--    资料文件被删了、案例来源下线了、参数库改版了，报告里的每一个数字仍要能自证出处。
-- 🔴 source_type 八类（V3 是七类，二轮 +TEMPLATE）：MATERIAL / CASE / PARAM / CALC / AI /
--    DEFAULT / MANUAL / TEMPLATE。🔴 另预留四类枚举位（§2.4 决策 #6），MVP 不写这些值：
--    FINANCIAL_STATEMENT / FORECAST / COMPARABLE_COMPANY / DISCOUNT_RATE_PARAM。
-- 🔴 attribution 来自 qlzg_case_source.attribution_required，是数据源合同要求的署名文本（→ 闸 G-10）。
CREATE TABLE `qlzg_provenance`
(
    `id`               bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`        bigint        NOT NULL COMMENT '所属报告',
    `field_id`         bigint        NULL DEFAULT NULL COMMENT '所属报告字段，→ qlzg_report_field.id',
    `source_type`      varchar(24)   NOT NULL COMMENT '🔴 八类：MATERIAL 资料 / CASE 案例 / PARAM 参数 / CALC 测算 / AI 生成 / DEFAULT 默认 / MANUAL 人工 / TEMPLATE 模板。🔴 预留四类枚举位（MVP 不写）：FINANCIAL_STATEMENT / FORECAST / COMPARABLE_COMPANY / DISCOUNT_RATE_PARAM',
    `source_id`        bigint        NULL DEFAULT NULL COMMENT '来源记录 ID（弱引用；来源被删了本行仍在，靠下面的快照自证）',
    `locator`          varchar(255)  NULL DEFAULT NULL COMMENT '🔴 定位符：页码 / 段落序号 / 单元格地址 / 条款号',
    `snapshot_text`    mediumtext    NULL COMMENT '🔴 原文快照文本。法第 29 条要求 15 / 30 年可读 → 指针会失效，快照不会',
    `snapshot_file_id` bigint        NULL DEFAULT NULL COMMENT '原文快照文件（图片 / PDF 页截图）',
    `snapshot_at`      datetime      NULL DEFAULT NULL COMMENT '快照时间',
    `origin_url`       varchar(500)  NULL DEFAULT NULL COMMENT '案例直达链接（Aiera「附原始来源直链」的迁移）',
    `attribution`      varchar(500)  NULL DEFAULT NULL COMMENT '🔴 数据源要求的署名文本，来自 qlzg_case_source.attribution_required（→ 闸 G-10 / R47）',
    `formula_text`     varchar(500)  NULL DEFAULT NULL COMMENT '计算式（source_type=CALC 时必填）',
    `confidence`       decimal(5, 4) NULL DEFAULT NULL COMMENT '置信度',
    `creator`          varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`      datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 本表不提供修改与删除入口，PROVENANCE_IMMUTABLE）',
    `tenant_id`        bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report` (`report_id` ASC) USING BTREE,
    INDEX `idx_field` (`field_id` ASC) USING BTREE,
    INDEX `idx_source` (`source_type` ASC, `source_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '溯源（🔴 存原文快照，不存指针）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_sign —— 签章（🔴 §1.8 预留决策 ②；业务逻辑随 I30，建表在 I0）
-- -----------------------------------------------------------------------------
-- 🔴 sign_type 的列从 v1 就在，MVP 只有 IMAGE：加 UKey / CA 云签章是加实现类，不是改表。
-- 🔴 signer_name / signer_cert_no 冗余存签名时的姓名与证书号（快照语义）：
--    证书后来换了，签名记录不能跟着变——那等于篡改一份已经交出去的报告。
-- 🔴 signer_user_id 必须是有登录态的真实用户，闸 D 断言（§6.5）。
CREATE TABLE `qlzg_sign`
(
    `id`                bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`         bigint       NOT NULL COMMENT '所属报告',
    `report_version_id` bigint       NOT NULL COMMENT '🔴 绑到版本，不是绑到报告：签的是那一版',
    `sign_type`         varchar(16)  NOT NULL DEFAULT 'IMAGE' COMMENT '🔴 签章方式：IMAGE 图片 / UKEY / CA_CLOUD。MVP 只有 IMAGE，但列从 v1 就在——加 provider 是加实现类，不是改表',
    `signer_type`       varchar(16)  NOT NULL COMMENT '签章主体类型：APPRAISER 评估师签名 / ORG_SEAL 机构印章',
    `signer_user_id`    bigint       NULL DEFAULT NULL COMMENT '🔴 签章人，必须是有登录态的真实用户，闸 D 断言（§6.5）。ORG_SEAL 时可为空',
    `signer_name`       varchar(64)  NULL DEFAULT NULL COMMENT '🔴 签名时的姓名快照（证书后来换了，签名记录不能跟着变）',
    `signer_cert_no`    varchar(64)  NULL DEFAULT NULL COMMENT '🔴 签名时的证书号快照',
    `sign_file_id`      bigint       NULL DEFAULT NULL COMMENT '🔴 签名图片文件，可空——UKEY / CA_CLOUD 没有图片，只有签名值',
    `sign_hash`         varchar(256) NULL DEFAULT NULL COMMENT '🔴 对 reportHash（报告版本快照的 SHA-256）的签名值',
    `sign_algorithm`    varchar(32)  NULL DEFAULT NULL COMMENT '签名算法：SM2 / RSA2048 / RSA3072（🔴 信创客户会要求 SM2 国密）',
    `signed_at`         datetime     NULL DEFAULT NULL COMMENT '签名时间',
    `client_type`       varchar(16)  NULL DEFAULT NULL COMMENT '发起端：web / app / desktop（🔴 UKey 签章只可能来自 desktop）',
    `position_json`     json         NULL COMMENT '签章在文档中的位置（页码 + 坐标 + 是否骑缝）。🔴 坐标存相对比例，理由同 qlzg_template_version.seal_position',
    `creator`           varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`           varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 签章记录不提供删除入口）',
    `tenant_id`         bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_report` (`report_id` ASC) USING BTREE,
    INDEX `idx_report_version` (`report_version_id` ASC) USING BTREE,
    INDEX `idx_signer_user` (`signer_user_id` ASC) USING BTREE COMMENT '闸 D 断言「签章人是有登录态的真实用户」用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '签章'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_report_share —— 对外分享的短时效签名链接（§14.4 措施 3）
-- -----------------------------------------------------------------------------
-- 🔴🔴 这张表是 §14.3 P0 项（FileController 的 @PermitAll 下载）的替代路径。
--    修掉通用端点之后，「让委托方看报告」这个真实需求必须有出口，
--    否则业务会逼着大家把 @PermitAll 改回来。🔴 先给替代方案，再收紧旧路径，这个顺序不能反。
-- 🔴 share_token 用 SecureRandom 生成 ≥ 32 字节熵，不用自增 ID 也不用 UUID v1（可枚举 / 可预测）。
-- 🔴 allow_download 默认 0：下载一份就失控一份，只允许在线预览。
-- 🔴 watermark_text 让泄密可追到人。
-- 🔴 V5 删掉了 V4 这张表里的 created_by / created_at：BaseDO 已经带了 creator / create_time。
CREATE TABLE `qlzg_report_share`
(
    `id`                bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`         bigint       NOT NULL COMMENT '所属报告',
    `report_version_id` bigint       NOT NULL COMMENT '🔴 绑到版本，不是绑到报告——分享出去的是那一版，后续改版不能让旧链接看到新内容',
    `share_token`       varchar(64)  NOT NULL COMMENT '🔴 分享令牌，唯一索引。SecureRandom 生成 ≥ 32 字节熵，不用自增 ID 也不用 UUID v1（可枚举 / 可预测）',
    `purpose`           varchar(32)  NOT NULL COMMENT '分享目的：CLIENT_VIEW 委托方查看 / BANK_VIEW 抵押权人 / COURT_SUBMIT 司法提交 / INTERNAL 内部',
    `recipient_name`    varchar(255) NULL DEFAULT NULL COMMENT '🔴 收件人姓名，个人信息加密存（§14.6 个保法）',
    `recipient_org`     varchar(255) NULL DEFAULT NULL COMMENT '🔴 收件人机构，个人信息加密存',
    `expires_at`        datetime     NOT NULL COMMENT '🔴 失效时间，默认 72 小时；COURT_SUBMIT 可放宽到 30 天',
    `max_views`         int          NOT NULL DEFAULT 20 COMMENT '访问次数上限，超限即失效',
    `view_count`        int          NOT NULL DEFAULT 0 COMMENT '已访问次数',
    `allow_download`    tinyint      NOT NULL DEFAULT 0 COMMENT '🔴 是否允许下载，默认 0（只允许在线预览）——下载一份就失控一份',
    `watermark_text`    varchar(128) NULL DEFAULT NULL COMMENT '🔴 预览时叠加的水印（默认 = 收件人名称 + 时间），泄密可追到人',
    `revoked`           tinyint      NOT NULL DEFAULT 0 COMMENT '🔴 是否已主动吊销：委托方纠纷、链接外泄时立刻切断',
    `revoked_by`        bigint       NULL DEFAULT NULL COMMENT '吊销人',
    `revoked_at`        datetime     NULL DEFAULT NULL COMMENT '吊销时间',
    `revoke_reason`     varchar(500) NULL DEFAULT NULL COMMENT '吊销理由',
    `creator`           varchar(64)  NULL DEFAULT '' COMMENT '创建者（🔴 V5 删掉了 V4 在这里另写的一对 created_by / created_at，见 §10.1 约定 5）',
    `create_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`           varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`         bigint       NOT NULL DEFAULT 0 COMMENT '🔴 租户编号，NOT NULL。由 share → report → project 推出：分享链接的访问者虽然是外部人员（user_id 为空），但流量必须归到某个租户头上',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_share_token` (`share_token` ASC) USING BTREE,
    INDEX `idx_report_version` (`report_version_id` ASC) USING BTREE,
    INDEX `idx_expires` (`expires_at` ASC) USING BTREE COMMENT '清理过期链接的 job 用',
    INDEX `idx_tenant_revoked` (`tenant_id` ASC, `revoked` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '报告对外分享的短时效签名链接（🔴 @PermitAll 下载端点的替代路径）'
  ROW_FORMAT = Dynamic;
