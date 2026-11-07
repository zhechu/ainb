-- =============================================================================
-- 启凌智估（qlzg）增量脚本 03：核心业务表（A/B/C/D/E 组）+ M 组两张配置表
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》
--          §10.2（A/B/C 组）、§10.3（D/E 组）、§11.20.3（qlzg_field_def）、§11.21.3（qlzg_progress_stage）
--          🔴 §11.20.3 / §11.21.3 是那两张表「完整且唯一」的 DDL，本脚本逐列照抄，不重新设计。
-- 前置依赖：01（infra_file_usage_log 等计量三表；qlzg_task.token_quota 派发前查 infra_resource_quota）
-- 迭代：I0（建表全部前置到 I0；种子按迭代走 —— §10.10 纪律 4）
-- 本脚本建表 20 张：
--   A 主体与资信   4：qlzg_org / qlzg_org_appraiser / qlzg_client / qlzg_category
--   B 项目与标的   4：qlzg_project / qlzg_subject / qlzg_subject_index / qlzg_task
--   C 资料         2：qlzg_material / qlzg_material_field
--   D 案例与可比   4：qlzg_case_source / qlzg_case / qlzg_case_match / qlzg_comparable_company
--   E 参数折现预测 4：qlzg_param / qlzg_param_snapshot / qlzg_discount_rate / qlzg_forecast
--   M 可配置元数据 2：qlzg_field_def（归 core）/ qlzg_progress_stage（归 progress）
--
-- -----------------------------------------------------------------------------
-- 🔴 通用约定（§10.1），下面每张表都遵守，不再逐表重复
-- -----------------------------------------------------------------------------
-- 1. qlzg_* 全部继承 TenantBaseDO → 自带 tenant_id + creator / create_time / updater / update_time /
--    deleted（@TableLogic 逻辑删除）。DDL 里这 6 列一律显式写出（照 agent_usage_log 的顺序放末尾）。
-- 2. 🔴 例外一：qlzg_case 与 qlzg_comparable_company 的 tenant_id 可空 —— 空 = 平台共享库，
--    非空 = 机构私有库（§10.4 / §10.9）。
-- 3. 🔴 例外二：qlzg_subject_index 不继承 TenantBaseDO，也不继承 BaseDO —— 它是物理删除的投影表。
--    理由：BaseDO 的 @TableLogic 逻辑删除会与本表的 uk_subject_attr(subject_id, attr_key) 撞键
--    （软删的旧行还占着唯一键，把 deleted 加进唯一键也只能撑一个删除周期，第二轮又撞）。
--    这与 §5.2 B8 里 agent_quota 的 uk_tenant_user_deleted 是同一类缺陷。
--    🔴 代价：不继承 TenantBaseDO 意味着 TenantLineHandler 不会自动拦截它
--    （computeIgnoreTable：不在 TableInfoHelper 里 / 不是 TenantBaseDO 子类 → 放行），
--    所以本表的每一条查询都必须显式带 tenant_id，漏写就是跨租户数据泄露。
-- 4. 🔴 约定 5：方案里出现的 created_at / created_by 一律读作 BaseDO 的 create_time / creator，
--    不新增同义列 —— 一对同义列会得到两个都叫「创建时间」的字段，而代码里读哪一个取决于谁写的 mapper。
-- 5. 🔴 约定 6：只有 5 张表有 ext_json —— qlzg_project / qlzg_subject / qlzg_client / qlzg_material /
--    qlzg_report（本脚本 4 张，qlzg_report 在脚本 04）。
--    🔴 且 ext_json 必须写在 I0 的 CREATE TABLE 里，不能等 I29 用 ALTER 加（§10.10 纪律 5）：
--    事后给已上线的表加 JSON 列，要处理既有数据默认值、规则引擎的字段解析，
--    以及「历史报告要不要回填扩展字段」这个无解的问题。
-- 6. 🔴 约定 7：qlzg_field_def 与 qlzg_progress_stage 用 tenant_id = 0 表示平台预置行。
--    这类行默认读不到（TenantLineInnerInterceptor 会自动补 tenant_id = 当前租户），
--    处置见 §11.20.3：Mapper 的查询方法显式加 @InterceptorIgnore(tenantLine = "true")，
--    SQL 里写死 tenant_id IN (0, #{currentTenantId})。
--    🔴 #{currentTenantId} 取自 TenantContextHolder，不取自请求参数，所以伪造不了。
--
-- -----------------------------------------------------------------------------
-- 🔴 本脚本额外沿用约定 7 的同一套处置（方案未明写，但不这么做种子数据一律不可见）
-- -----------------------------------------------------------------------------
-- 品类（qlzg_category）、准则（qlzg_standard / qlzg_standard_clause）、复核规则（qlzg_review_rule）、
-- 数据来源（qlzg_case_source）、话术（qlzg_phrase）、模板（qlzg_template）这六类都是
-- 「专家写一次、所有机构共用」的内容：一份品类的五要素 JSON 要专家写数周，
-- 准则原文是国家法规，R01–R48 是法定规则。按租户各存一份既不可能维护、也必然各家不一致。
-- 所以这些表同样用 tenant_id = 0 表示平台预置行，读取走上面第 6 条的 @InterceptorIgnore 口径。
-- 🔴 写入侧不动：普通 CRUD 方法照常走拦截器（tenant_id 自动填充 + 自动过滤），
--    只有「列出可见行」这一类读方法带 @InterceptorIgnore —— 方法级、最小爆炸半径。
--    刻意不改成表级 enlev.tenant.ignore-tables：表级会让 INSERT 也不再自动填 tenant_id，
--    漏填就静默写成 0，而 0 对所有租户可见 —— 那是把「读不到」换成「大家都读到」，更糟。
-- 🔴 平台预置行只由种子 SQL 与超管通道（TenantUtils.executeIgnore）写入，机构侧界面开不出 tenant_id=0 的行。
-- =============================================================================

-- =============================================================================
-- A 组：主体与资信
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_org —— 评估机构执业资信（§1.1；与 system_tenant 一一对应）
-- -----------------------------------------------------------------------------
-- 🔴 V4 删掉的 4 列：name / contact_name / contact_mobile / is_default。
--    前三个从 system_tenant 读、在 VO 层组装（不建列、不冗余）；
--    is_default 被 uk_tenant 唯一键取代（1:1 关系不需要「选一个默认的」）。
-- 🔴 闸口依赖：qualification_valid_until → G-03；securities_filing_* → G-01。
CREATE TABLE `qlzg_org`
(
    `id`                         bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `legal_person`               varchar(64)  NULL DEFAULT NULL COMMENT '法定代表人',
    `unified_social_credit_code` varchar(64)  NULL DEFAULT NULL COMMENT '统一社会信用代码',
    `address`                    varchar(255) NULL DEFAULT NULL COMMENT '注册地址',
    `qualification_no`           varchar(64)  NULL DEFAULT NULL COMMENT '评估机构资质证书号',
    `qualification_level`        varchar(32)  NULL DEFAULT NULL COMMENT '资质等级（一级 / 二级 / 三级；房地产估价机构备案等级）',
    `qualification_valid_until`  date         NULL DEFAULT NULL COMMENT '🔴 资质有效期 → 闸 G-03：到期则立项阻断',
    `securities_filing_no`       varchar(64)  NULL DEFAULT NULL COMMENT '🔴 证券服务业务备案号 → 闸 G-01',
    `securities_filing_date`     date         NULL DEFAULT NULL COMMENT '备案日期（年度备案每年 5 月 31 日前）',
    `securities_filing_scope`    json         NULL COMMENT '🔴 备案办法第 3 条八类业务范围，超范围承接即阻断（G-01）',
    `logo_file_id`               bigint       NULL DEFAULT NULL COMMENT '报告封面 logo，弱引用 infra_file.id',
    `seal_file_id`               bigint       NULL DEFAULT NULL COMMENT '🔴 公章图片。必须走服务端鉴权代理下载，不得暴露 @PermitAll 的 infra_file URL —— URL 一旦泄露等于交付一枚可复制的印章（§1.9 B1 / §14.4）',
    `style_profile`              json         NULL COMMENT '机构文风偏好（编号列表 / 优先来源 / 按优先级标色），M2 成文时 few-shot 注入',
    `default_params`             json         NULL COMMENT '机构级参数默认值（含内部折现率测算原则，《评估类第 1 号》要求「一经确定不得随意变更」）',
    `creator`                    varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                    varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                    bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`                  bigint       NOT NULL DEFAULT 0 COMMENT '租户编号，🔴 与 system_tenant.id 一一对应（见 uk_tenant）',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant` (`tenant_id` ASC) USING BTREE COMMENT '🔴 1:1 关系。本表不提供删除入口（删掉机构行会让 system_tenant 侧的一切失去归属），所以唯一键刻意不含 deleted',
    INDEX `idx_qualification_valid` (`qualification_valid_until` ASC) USING BTREE COMMENT '闸 G-03 扫到期资质用',
    INDEX `idx_uscc` (`unified_social_credit_code` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估机构执业资信'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_org_appraiser —— 机构评估人员（system_users 的 1:1 业务扩展）
-- -----------------------------------------------------------------------------
-- 🔴 只存 user_id，不复制姓名 / 手机（同 qlzg_org 的理由：冗余列会各说各话）。
-- 🔴 can_sign_statutory 是冗余计算列 = (cert_type=APPRAISER AND cert_valid_until > today)，
--    存在的唯一理由是让闸 G-02 能用单条 SQL 判定。它由 cert_type / cert_valid_until 的写入路径
--    同步维护，🔴 不允许业务代码直接写。
CREATE TABLE `qlzg_org_appraiser`
(
    `id`                 bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `user_id`            bigint      NOT NULL COMMENT '🔴 关联 system_users.id，不复制姓名 / 手机',
    `org_id`             bigint      NOT NULL COMMENT '所属机构，→ qlzg_org.id',
    `cert_type`          varchar(32) NOT NULL COMMENT '🔴 执业资格类型：APPRAISER 评估师 / PROFESSIONAL 评估专业人员 / REAL_ESTATE_APPRAISER 房地产估价师。法第 28 条：法定评估须两名「评估师」，不是「评估专业人员」→ 闸 G-02',
    `cert_no`            varchar(64) NULL DEFAULT NULL COMMENT '证书编号',
    `cert_valid_until`   date        NULL DEFAULT NULL COMMENT '🔴 证书有效期，到期 → R13 BLOCK',
    `cert_file_id`       bigint      NULL DEFAULT NULL COMMENT '证书扫描件，弱引用 infra_file.id',
    `signature_file_id`  bigint      NULL DEFAULT NULL COMMENT '签名图片（图片签章用）。🔴 同 qlzg_org.seal_file_id，必须走鉴权代理',
    `specialties`        json        NULL COMMENT '专业领域（房地产 / 土地 / 资产 / 企业价值 / 矿业权 …）',
    `can_sign_statutory` tinyint     NOT NULL DEFAULT 0 COMMENT '🔴 冗余计算列 = (cert_type=APPRAISER AND cert_valid_until > 今天)，供闸 G-02 单条 SQL 判定。由 cert_type / cert_valid_until 的写入路径同步维护，业务代码不得直接写',
    `review_level`       tinyint     NOT NULL DEFAULT 1 COMMENT '在三级审核里能担任的最高级别：1 评估师 / 2 部门负责人 / 3 技术负责人',
    `creator`            varchar(64) NULL DEFAULT '' COMMENT '创建者',
    `create_time`        datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`            varchar(64) NULL DEFAULT '' COMMENT '更新者',
    `update_time`        datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`            bit(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`          bigint      NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_user` (`tenant_id` ASC, `user_id` ASC) USING BTREE COMMENT '一个用户在一个机构里只有一行执业档案（APPRAISER_USER_DUPLICATE）',
    INDEX `idx_org` (`org_id` ASC) USING BTREE,
    INDEX `idx_cert_valid` (`cert_valid_until` ASC) USING BTREE COMMENT 'R13 / G-02 扫到期证书用',
    INDEX `idx_can_sign_statutory` (`can_sign_statutory` ASC) USING BTREE COMMENT '闸 G-02「找得出两名能签法定评估的评估师」用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '机构评估人员执业档案'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_client —— 委托方
-- -----------------------------------------------------------------------------
-- 🔴 id_card_no 与 contact_mobile 是个人信息，按《个人信息保护法》要求列级加密
--    （复用本仓 @EncryptField 机制），且不进日志（infra_api_access_log 的请求体脱敏）。
-- 🔴 客户名重复由服务层判（CLIENT_NAME_DUPLICATE）+ 下面的普通索引，不建唯一键：
--    委托方是会被合并 / 作废的主数据，唯一键撞 @TableLogic 之后「删了重建同名客户」永远失败。
CREATE TABLE `qlzg_client`
(
    `id`                         bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `client_name`                varchar(255) NOT NULL COMMENT '委托方名称',
    `client_type`                varchar(32)  NOT NULL COMMENT '委托方类型：PERSON 个人 / ENTERPRISE 企业 / GOVERNMENT 政府 / COURT 法院',
    `unified_social_credit_code` varchar(64)  NULL DEFAULT NULL COMMENT '统一社会信用代码（企业类型）',
    `id_card_no`                 varchar(255) NULL DEFAULT NULL COMMENT '🔴 身份证号，列级加密存（@EncryptField），不进日志',
    `contact_name`               varchar(64)  NULL DEFAULT NULL COMMENT '联系人姓名',
    `contact_mobile`             varchar(255) NULL DEFAULT NULL COMMENT '🔴 联系电话，列级加密存（@EncryptField），不进日志',
    `address`                    varchar(255) NULL DEFAULT NULL COMMENT '联系地址',
    `is_report_user`             tinyint      NOT NULL DEFAULT 0 COMMENT '是否同为报告使用人（→ R21 委托人及使用人非空）',
    `remark`                     varchar(500) NULL DEFAULT NULL COMMENT '备注',
    `ext_json`                   json         NULL COMMENT '🔴 机构自定义属性，事实源 qlzg_field_def（entity_type=QLZG_CLIENT）。委托方主数据是机构私有资产、字段差异最大——「客户分级」「合作年限」「是否关联方」「开票信息备注」都落这里。🔴 不可索引 ⇒ 列表页不能按它筛选或排序，只能「详情页可见 + 导出到 Excel」',
    `creator`                    varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                    varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`                datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                    bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`                  bigint       NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_tenant_name` (`tenant_id` ASC, `client_name` ASC) USING BTREE,
    INDEX `idx_uscc` (`unified_social_credit_code` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '委托方'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_category —— 品类定义（§8.1 五要素的载体）
-- -----------------------------------------------------------------------------
-- 🔴 五要素 = ① 准则包 standard_codes ② 章节子树 section_schema ③ 方法集 method_codes
--            ④ 参数 schema param_schema ⑤ 案例库类型 case_kind（+ 召回层与打分权重）。
-- 🔴 category_code 是全局唯一的业务码：qlzg_project / qlzg_task / qlzg_phrase / qlzg_feedback /
--    qlzg_progress_stage 全都用裸 varchar 引用它而不是引用 id，所以码空间必须全局唯一，
--    否则 category_code='X' 在跨表 join 时是歧义的。
-- 🔴 param_schema 里标了 indexed=true 的 key 才会进 qlzg_subject_index 投影（→ 被 R01–R48 读到）；
--    ext_json 永远不进投影、永远不被规则读（§11.20.4 铁律 1，启动期硬断言）。
CREATE TABLE `qlzg_category`
(
    `id`                   bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `category_code`        varchar(64)  NOT NULL COMMENT '🔴 全局唯一品类码，如 REAL_ESTATE_MORTGAGE_RESIDENTIAL',
    `category_name`        varchar(128) NOT NULL COMMENT '品类名称',
    `parent_code`          varchar(64)  NULL DEFAULT NULL COMMENT '父品类码（房地产 → 房地产抵押 → 住宅抵押）',
    `subject_type`         varchar(32)  NOT NULL COMMENT '对应 qlzg_subject.subject_type 枚举值',
    `standard_codes`       json         NULL COMMENT '① 准则包：关联 qlzg_standard.standard_code 的列表',
    `section_schema`       json         NULL COMMENT '② 章节子树，每节点含 clause_ref + field_keys + required。🔴 qlzg_template_version.section_schema_snapshot 冻结的就是它的某一版',
    `method_codes`         json         NULL COMMENT '③ 方法集：{allowed:[], recommended:[], forbidden:[]}，取值对应 24 个 ValuationMethod',
    `param_schema`         json         NULL COMMENT '④ 参数 schema：{key, label, type, unit, range, required, default_strategy, indexed}。🔴 indexed=true 的 key 才进 qlzg_subject_index；🔴 scale 与 RoundingMode 也由这里声明（D5「同输入两次跑结果 bit 级一致」的前提）',
    `case_kind`            varchar(32)  NULL DEFAULT NULL COMMENT '⑤ 案例库类型，对应 qlzg_case.case_kind',
    `case_recall_layers`   json         NULL COMMENT '🔴 召回层定义（有序，每层 {field, op, weight}）',
    `case_score_weights`   json         NULL COMMENT '🔴 确定性打分权重表（同输入两次跑分数一致）',
    `material_checklist`   json         NULL COMMENT '🔴 必备资料清单，缺件检测的依据（→ R17）。每项含 item_code + required + 触发条件',
    `is_statutory_default` tinyint      NOT NULL DEFAULT 0 COMMENT '该品类默认是否法定评估（可被 qlzg_project.is_statutory 覆盖）',
    `retention_years`      int          NOT NULL DEFAULT 15 COMMENT '档案保存年限（15 / 30，法第 29 条；法定评估 30）',
    `status`               tinyint      NOT NULL DEFAULT 1 COMMENT '状态：0 停用 / 1 启用（CATEGORY_DISABLED）',
    `creator`              varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`              varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint       NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台预置品类（所有机构可见），种子脚本 06 灌的就是这类行；读取走本脚本头部约定 7 的 @InterceptorIgnore 口径',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_category_code` (`category_code` ASC) USING BTREE COMMENT '🔴 全局唯一，不含 tenant_id：跨表引用用的是裸 varchar 码，码空间必须全局唯一',
    INDEX `idx_parent` (`parent_code` ASC) USING BTREE,
    INDEX `idx_status` (`status` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估品类定义（五要素载体）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- B 组：项目与标的
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_project —— 评估项目
-- -----------------------------------------------------------------------------
-- 🔴 review_mode：V5 撤回了 V4 的硬锁「is_statutory=1 时本列强制 ENFORCE，写其他值抛
--    REVIEW_MODE_LOCKED_STATUTORY」。撤回理由：is_statutory 是客户自己填的 flag，
--    代码硬锁只拦住诚实的人——想绕的填 0 即可，它是剧场不是控制。
--    🔴 错误码 REVIEW_MODE_LOCKED_STATUTORY 与 DEGRADED_MODE_NOT_ALLOWED_FOR_STATUTORY 编号保留不复用。
--    真正的约束来自「不可关闭的告知 + 必须勾选 statutory_acknowledged + ack_text 逐字快照 +
--    一次一行留痕」（qlzg_review_waiver，脚本 05）。
CREATE TABLE `qlzg_project`
(
    `id`                     bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `project_no`             varchar(64)    NOT NULL COMMENT '🔴 项目编号，机构内唯一。由 qlzg 侧发号器生成（本仓 infra / system 都没有发号器，I1 自建），不接受前端传入',
    `project_name`           varchar(255)   NOT NULL COMMENT '项目名称',
    `client_id`              bigint         NOT NULL COMMENT '委托方，→ qlzg_client.id',
    `category_code`          varchar(64)    NOT NULL COMMENT '品类码，→ qlzg_category.category_code',
    `purpose`                varchar(64)    NULL DEFAULT NULL COMMENT '🔴 评估目的（字典项）。命中国资 12 号令第 6 条的经济行为会自动触发国资闸口 G-05…G-08',
    `value_type`             varchar(32)    NULL DEFAULT NULL COMMENT '价值类型：市场价值 / 抵押价值 / 清算价值 / 投资价值 / 在用价值 …（→ R24 须给理由与定义）',
    `base_date`              date           NULL DEFAULT NULL COMMENT '🔴 评估基准日（→ R12；国资项目起算 8 个月核准窗口，12 号令第 14 条 → 闸 G-06）',
    `report_date`            date           NULL DEFAULT NULL COMMENT '报告日（→ R30；也是 G-04 准则有效性校验的比对时点）',
    `is_statutory`           tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否法定评估（法第 3 条）。立项时强制声明，驱动 G-02 签字资质与档案年限（15 / 30）',
    `is_securities_business` tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否命中证券备案办法第 3 条八类 → 闸 G-01',
    `is_state_owned`         tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否涉及国有资产 → 闸 G-05…G-08',
    `contract_file_id`       bigint         NULL DEFAULT NULL COMMENT '委托合同文件（〔2017〕33 号），弱引用 infra_file.id',
    `fee_amount`             decimal(12, 2) NULL DEFAULT NULL COMMENT '评估收费。🔴 与 §1.9 的计量成本一起构成单项目毛利',
    `owner_dept_id`          bigint         NULL DEFAULT NULL COMMENT '归属部门（数据权限）',
    `owner_user_id`          bigint         NULL DEFAULT NULL COMMENT '项目负责人',
    `appraiser_user_ids`     json           NULL COMMENT '🔴 承办评估专业人员 ID 列表，长度必须 ≥ 2（法第 27 条 → R13；PROJECT_APPRAISER_TOO_FEW）',
    `status`                 varchar(32)    NOT NULL DEFAULT 'INIT' COMMENT '项目状态：INIT / MATERIAL / SURVEY / VALUING / REPORTING / REVIEWING / SIGNED / ARCHIVED / VOIDED',
    `procedure_limited`      tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 程序是否受限（〔2018〕35 号第七条）→ R26 强制披露、R48 案例不足走这里',
    `procedure_limit_reason` varchar(500)   NULL DEFAULT NULL COMMENT '受限情况、处理方式及对结论的影响（🔴 三段都要写，R26 校验非空 → PROJECT_PROCEDURE_LIMIT_REASON_REQUIRED）',
    `review_mode`            varchar(16)    NULL DEFAULT NULL COMMENT '🔴 项目级复核档位。可空 = 继承机构级配置（qlzg_org_review_config）；非空则 ENFORCE / ADVISORY / OFF 三档之一。三级配置的第 ② 级（§11.9.2.1）',
    `ext_json`               json           NULL COMMENT '🔴 机构自定义属性，事实源 qlzg_field_def（entity_type=QLZG_PROJECT）。典型：「所长批号」「招投标编号」「是否走政府采购」「内部风险等级」「回款状态」。🔴 不可索引 ⇒ 列表页不能按它筛选或排序，只能「详情页可见 + 导出到 Excel」——这一句必须进售前 FAQ 与合同附件',
    `creator`                varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`            datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`            datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`              bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_project_no` (`tenant_id` ASC, `project_no` ASC) USING BTREE COMMENT '机构内唯一（PROJECT_NO_DUPLICATE）',
    INDEX `idx_client` (`client_id` ASC) USING BTREE,
    INDEX `idx_category_status` (`category_code` ASC, `status` ASC) USING BTREE,
    INDEX `idx_owner_user` (`owner_user_id` ASC) USING BTREE,
    INDEX `idx_owner_dept` (`owner_dept_id` ASC) USING BTREE COMMENT '数据权限按部门过滤用',
    INDEX `idx_base_date` (`base_date` ASC) USING BTREE COMMENT '闸 G-06 扫 8 个月核准窗口倒计时用'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估项目'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_subject —— 评估标的（§2.4 预留决策 #2：多态）
-- -----------------------------------------------------------------------------
-- 🔴 attrs 与 ext_json 是两列，不是重复设计：
--    attrs    = 平台定义、所有机构一致的品类属性（事实源 qlzg_category.param_schema，改一个 key 要发版）
--    ext_json = 机构定义、各家不同的自定义属性（事实源 qlzg_field_def，加一个 key 不发版）
--    🔴 判据一句话：改它需不需要发版。
-- 🔴 attrs 存 JSON 的代价是无法用 SQL 索引它里面的字段，处置是 qlzg_subject_index 窄表投影。
CREATE TABLE `qlzg_subject`
(
    `id`                 bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `project_id`         bigint         NOT NULL COMMENT '所属项目，→ qlzg_project.id',
    `subject_name`       varchar(255)   NOT NULL COMMENT '标的名称',
    `subject_type`       varchar(32)    NOT NULL COMMENT '标的类型：REAL_ESTATE / EQUITY / ENTERPRISE / DEVICE / INTANGIBLE / DATA_ASSET / MINING_RIGHT / FOREST / LAND_USE_RIGHT / FINANCIAL_INSTRUMENT',
    `attrs`              json           NULL COMMENT '🔴 多态属性全放这里，不建列。房地产：{land_area, building_area, usable_area_ratio, right_type(出让·划拨), purpose, floor, orientation, structure, built_year, land_expiry_date, location{lng,lat}, community_name, district_code}；股权：{registered_capital, shareholding[], is_listed, stock_code, industry_code}；设备：{device_name, model, manufacturer, purchase_date, spec}。🔴 保存时同事务重投影到 qlzg_subject_index',
    `ownership_file_ids` json           NULL COMMENT '权属证明文件 ID 列表（→ R25 权属依据齐备）',
    `book_value`         decimal(18, 2) NULL DEFAULT NULL COMMENT '账面价值（资产基础法要用；差异较大须说明）',
    `sort`               int            NOT NULL DEFAULT 0 COMMENT '一项目多标的时的顺序',
    `ext_json`           json           NULL COMMENT '🔴 机构自定义属性，事实源 qlzg_field_def（entity_type=QLZG_SUBJECT）。🔴 与 attrs 的关键差别：attrs 里标 indexed=true 的 key 会进 qlzg_subject_index 投影从而被 R01–R48 读到；ext_json 永远不进投影、永远不被规则读（启动期硬断言，§11.20.4）',
    `creator`            varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`        datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`            varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`        datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`            bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`          bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_project` (`project_id` ASC, `sort` ASC) USING BTREE,
    INDEX `idx_type` (`subject_type` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估标的'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_subject_index —— 标的属性的可索引投影（窄表）
-- -----------------------------------------------------------------------------
-- 🔴🔴 本表是全清单里唯一既不继承 TenantBaseDO、也不继承 BaseDO 的 qlzg_ 表，物理删除。
--    理由与代价见本脚本头部「通用约定 3」：逻辑删除 + 唯一键 = 重投影时必然撞键。
-- 🔴 它是 qlzg_subject.attrs 的投影，不是事实源。写入只发生在 QlzgSubjectServiceImpl 保存 attrs
--    的同一个事务里（🔴 同事务，不是异步 / 事件——异步会让「刚改完属性立刻跑复核」读到旧投影，
--    而这类 bug 的表现是「规则判定莫名其妙」，极难定位）。
-- 🔴 哪些 key 进投影由 qlzg_category.param_schema 里的 indexed=true 决定；
--    改了 schema 需要一个重投影 job（qlzg_task.type=REINDEX）。
-- 🔴 这张表存在的唯一理由是让规则可以用 SQL 表达，从而支持批量筛查
--    （例如「找出本机构所有面积超标的在办项目」）——那是技术负责人和监管闸口的日常动作。
CREATE TABLE `qlzg_subject_index`
(
    `id`             bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `subject_id`     bigint         NOT NULL COMMENT '标的编号，→ qlzg_subject.id',
    `project_id`     bigint         NOT NULL COMMENT '🔴 冗余项目编号，避免每次 join qlzg_subject',
    `category_code`  varchar(64)    NOT NULL COMMENT '🔴 冗余品类码，同上',
    `attr_key`       varchar(64)    NOT NULL COMMENT '属性 key，取自 qlzg_category.param_schema 里 indexed=true 的项',
    `attr_value_str` varchar(255)   NULL DEFAULT NULL COMMENT '字符串值（双列存值：一个 key 只填其中一列）',
    `attr_value_num` decimal(24, 8) NULL DEFAULT NULL COMMENT '数值值。🔴 scale 8 与 param_schema 声明的 scale 对齐，全程 BigDecimal，不用 double（D5「同输入两次跑结果 bit 级一致」）',
    `attr_value_date` date          NULL DEFAULT NULL COMMENT '日期值',
    `tenant_id`      bigint         NOT NULL COMMENT '🔴🔴 租户编号。本表不被租户拦截器保护（不继承 TenantBaseDO ⇒ computeIgnoreTable 放行），所以每一条查询都必须显式带这一列，漏写就是跨租户数据泄露。这一条要写进 code review 检查清单',
    `create_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_subject_attr` (`subject_id` ASC, `attr_key` ASC) USING BTREE COMMENT '🔴 不含 deleted —— 本表物理删除，重投影时先 DELETE FROM qlzg_subject_index WHERE subject_id=? 再批量 insert',
    INDEX `idx_key_str` (`attr_key` ASC, `attr_value_str` ASC) USING BTREE,
    INDEX `idx_key_num` (`attr_key` ASC, `attr_value_num` ASC) USING BTREE,
    INDEX `idx_cat_key` (`category_code` ASC, `attr_key` ASC) USING BTREE,
    INDEX `idx_tenant` (`tenant_id` ASC) USING BTREE COMMENT '🔴 显式租户过滤用，见上面 tenant_id 的注释'
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '标的属性可索引投影（窄表；物理删除；查询必须显式带 tenant_id）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_task —— 作业任务（含批量分片）
-- -----------------------------------------------------------------------------
-- 🔴 status 与 interrupt_state 是两列不是一列：status 说任务跑到哪了，interrupt_state 说用户想让它停。
-- 🔴 reaper 的判据是 worker_id + heartbeat_at，不是 update_time（§11.18.4，测试 #26）——
--    update_time 会被任何一次无关的字段更新刷新，用它判活会把正在跑的分片误判成死的。
-- 🔴 轮询而非 SSE：无人值守批量场景下客户端会断开重连，而 SSE 重连在本仓是刻意禁用的
--    （resumeRoute.ts:43-46，onerror 必须抛异常以避免反复提交反复计费）。
CREATE TABLE `qlzg_task`
(
    `id`                     bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `task_no`                varchar(64)   NOT NULL COMMENT '任务编号',
    `project_id`             bigint        NULL DEFAULT NULL COMMENT '所属项目',
    `type`                   varchar(32)   NOT NULL COMMENT '任务类型：SINGLE_GENERATE / BATCH_GENERATE 批量父任务 / BATCH_SHARD 子任务 / IMPORT_CASE / ARCHIVE / EXPORT / FEEDBACK 精度回填待办 / REINDEX 标的投影重建',
    `parent_id`              bigint        NULL DEFAULT NULL COMMENT '🔴 批量子任务指向父任务（§1.5 的分片模型，刻意不新建 qlzg_batch_job 表）',
    `subject_id`             bigint        NULL DEFAULT NULL COMMENT '标的编号，分片键',
    `mode`                   varchar(8)    NULL DEFAULT NULL COMMENT '🔴 作业档位：M0 零 AI / M1 半自动 / M2 AI 九步管线（§9.2）',
    `status`                 varchar(32)   NOT NULL DEFAULT 'PENDING' COMMENT '任务状态：PENDING / RUNNING / SUCCESS / FAILED / INTERRUPTED（优雅停机时标记，§5.7 纪律 5）',
    `progress`               int           NOT NULL DEFAULT 0 COMMENT '进度 0–100',
    `client_type`            varchar(16)   NULL DEFAULT NULL COMMENT '🔴 发起端：web / app / desktop（§9.6）',
    `resume_token`           varchar(64)   NULL DEFAULT NULL COMMENT '🔴 无人值守续跑令牌（§1.8 ④）',
    `concurrency`            int           NOT NULL DEFAULT 3 COMMENT '批量并发度，默认 3（§1.5）',
    `token_quota`            bigint        NULL DEFAULT NULL COMMENT '🔴 本次任务的 token 预算上限，派发前查 infra_resource_quota 校验',
    `token_used`             bigint        NOT NULL DEFAULT 0 COMMENT '已用 token（从 agent_usage_log 汇总回填）',
    `error_msg`              varchar(2000) NULL DEFAULT NULL COMMENT '失败原因',
    `retry_count`            int           NOT NULL DEFAULT 0 COMMENT '🔴 已重试次数，上限默认 2，超过标 FAILED，不无限重试（§11.13.3）',
    `worker_id`              varchar(64)   NULL DEFAULT NULL COMMENT '🔴 抢占该分片的实例标识，DB CAS 用（§11.13.2 #1）',
    `idempotency_key`        varchar(64)   NULL DEFAULT NULL COMMENT '🔴 sha256(batch_id ‖ subject_id ‖ template_id ‖ param_snapshot_id)，唯一索引——重复派发直接返回已有任务（§11.13.2 #3）',
    `started_at`             datetime      NULL DEFAULT NULL COMMENT '开始时间',
    `finished_at`            datetime      NULL DEFAULT NULL COMMENT '结束时间',
    `interrupt_state`        varchar(16)   NOT NULL DEFAULT 'NONE' COMMENT '🔴 中断意图：NONE / REQUESTED / DRAINING / DONE / ABORT_NOW（§11.18.3）。🔴 与 status 是两列不是一列',
    `interrupt_requested_by` bigint        NULL DEFAULT NULL COMMENT '谁按的停止（权限点 qlzg:task:interrupt，§11.18.7）',
    `interrupt_requested_at` datetime      NULL DEFAULT NULL COMMENT '什么时候按的停止',
    `interrupt_reason`       varchar(500)  NULL DEFAULT NULL COMMENT '为什么按的停止',
    `heartbeat_at`           datetime      NULL DEFAULT NULL COMMENT '🔴 分片心跳。reaper 的判据是 worker_id + heartbeat_at，不是 update_time（§11.18.4）',
    `cleanup_pending`        tinyint       NOT NULL DEFAULT 0 COMMENT '中断后临时区还没清干净的标记，由 Quartz job 兜底扫（§11.18.5）',
    `creator`                varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`            datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`            datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`              bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_idempotency` (`idempotency_key` ASC) USING BTREE COMMENT '🔴 幂等键，同仓 agent 侧已有同名先例',
    INDEX `idx_project` (`project_id` ASC) USING BTREE,
    INDEX `idx_parent` (`parent_id` ASC) USING BTREE,
    INDEX `idx_status_heartbeat` (`status` ASC, `heartbeat_at` ASC) USING BTREE COMMENT '🔴 reaper 扫「RUNNING 但心跳超时」的分片用',
    INDEX `idx_tenant_status` (`tenant_id` ASC, `status` ASC, `create_time` ASC) USING BTREE,
    INDEX `idx_cleanup_pending` (`cleanup_pending` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '作业任务（含批量分片）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- C 组：资料
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_material —— 资料
-- -----------------------------------------------------------------------------
-- 🔴 V5 更正 ①：V4 的 is_required + missing_flag 两列撤回，换成 checklist_item_code。
--    missing_flag 在语义上就是错的：缺件是「应有清单 − 已到清单」的集合差，
--    🔴 它的主体是清单项，不是资料行——一行已经存在的资料不可能「自己是缺的」。
--    更严重的是它是一个会过期的物化副本：删掉一份资料、或改了 material_checklist，
--    missing_flag 就与集合差的结果不一致，而没有任何机制会发现这种不一致
--    （它不报错，它只是让 R17 判错）。
--    🔴 可执行形式：缺件清单 = material_checklist 里 required=true（或条件成立）的 item_code 集合
--       减去 qlzg_material.checklist_item_code 的非空集合。
--    🔴 checklist_item_code 可空 = 这份资料不对应清单里的任何一项（例如委托方多给的一份说明函）——
--       这类资料必须能存，且必须在附件清单里出现。
-- 🔴 V5 更正 ②：新增 upload_batch_no（三轮要求 2 的落点）。
--    V4 的数据模型里「后续补齐」这个动作是隐形的：没有批次列，UI 无法区分「一次交齐」和「补了三次」。
--    🔴 批次号由服务端生成（{projectId}-{yyyyMMdd}-{序号}），不接受前端传入——
--       否则「补了三次」可以被前端合并成「一次交齐」，而这一列存在的唯一理由就是不让这件事发生。
--    🔴 它与「定稿后补料披露」的判定依据是两个东西，不能互相替代：
--       upload_batch_no 是给人看的分组，create_time vs qlzg_report.finalized_at 是给规则用的时间戳。
CREATE TABLE `qlzg_material`
(
    `id`                   bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `project_id`           bigint        NOT NULL COMMENT '所属项目',
    `subject_id`           bigint        NULL DEFAULT NULL COMMENT '所属标的（可空 = 项目级资料，如委托合同）',
    `file_id`              bigint        NOT NULL COMMENT '文件编号，→ infra_file.id（MATERIAL_FILE_MISSING）',
    `file_name`            varchar(255)  NOT NULL COMMENT '文件名快照（🔴 存快照不存引用：infra_file.name 后来被改了，资料清单里显示的仍应是收进来时的那个名字）',
    `file_size`            bigint        NOT NULL DEFAULT 0 COMMENT '文件大小（字节）。🔴 由服务端 HEAD 对象存储取得，不信前端报的数（上行流量计量口径，§1.9 第三步）',
    `mime_type`            varchar(128)  NULL DEFAULT NULL COMMENT 'MIME 类型',
    `category`             varchar(32)   NULL DEFAULT NULL COMMENT '资料类别：ENTRUST 委托 / OWNERSHIP 权属 / SURVEY 查勘 / FINANCIAL 财务 / INVOICE 发票 / INTERNAL_CONTROL 内控 / OTHER。M0 下人工下拉，M1 下 AI 归类',
    `classify_confidence`  decimal(5, 4) NULL DEFAULT NULL COMMENT '归类置信度。🔴 M0 下为 NULL，M1 下低于 0.8 回落人工',
    `classify_source`      varchar(16)   NULL DEFAULT NULL COMMENT '归类来源：MANUAL / AI',
    `text_content`         mediumtext    NULL COMMENT 'Tika 抽取的正文，🔴 供全文检索与溯源定位（qlzg_provenance.locator 的段落序号就指这里）',
    `page_count`           int           NULL DEFAULT NULL COMMENT '页数（OCR 按页计费 → infra_file_usage_log.page_count）',
    `checklist_item_code`  varchar(64)   NULL DEFAULT NULL COMMENT '🔴 对应 qlzg_category.material_checklist 里的 item_code。可空 = 这份资料不属于清单里的任何一项。缺件检测 = 清单 required 项集合 减去 本列的非空集合（MATERIAL_CHECKLIST_ITEM_UNKNOWN）',
    `survey_location`      json          NULL COMMENT '查勘位置：经纬度 + 地址逆解析（§11.1.5 移动端查勘三列之一）',
    `survey_time`          datetime      NULL DEFAULT NULL COMMENT '查勘时间',
    `uploader_client_type` varchar(16)   NULL DEFAULT NULL COMMENT '🔴 上传端：web / app / desktop（§11.14 计量埋点 client_type）',
    `upload_batch_no`      varchar(32)   NULL DEFAULT NULL COMMENT '🔴 上传批次号，格式 {projectId}-{yyyyMMdd}-{序号}。🔴 由服务端生成，不接受前端传入。资料面板按它分组显示「第 2 批，2026-10-26 补传 3 份」',
    `remark`               varchar(500)  NULL DEFAULT NULL COMMENT '备注',
    `ext_json`             json          NULL COMMENT '🔴 机构自定义属性，事实源 qlzg_field_def（entity_type=QLZG_MATERIAL）：「资料提供人」「收件日期」「原件 / 复印件」「是否已归还」',
    `creator`              varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '🔴 创建时间。它 vs qlzg_report.finalized_at 是「定稿后补料」披露判定的基准（§11.1.1 / R28）',
    `updater`              varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_project` (`project_id` ASC, `subject_id` ASC) USING BTREE,
    INDEX `idx_project_checklist` (`project_id` ASC, `checklist_item_code` ASC) USING BTREE COMMENT '🔴 缺件集合差的主查询路径',
    INDEX `idx_project_batch` (`project_id` ASC, `upload_batch_no` ASC) USING BTREE COMMENT '资料面板按批次分组用',
    INDEX `idx_file` (`file_id` ASC) USING BTREE,
    INDEX `idx_category` (`category` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估资料'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_material_field —— 从资料抽取的结构化字段
-- -----------------------------------------------------------------------------
-- 🔴 confirmed 是闸 A 的前置：未确认的抽取值不得进 qlzg_report_field。
CREATE TABLE `qlzg_material_field`
(
    `id`               bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `material_id`      bigint         NOT NULL COMMENT '所属资料，→ qlzg_material.id',
    `field_key`        varchar(64)    NOT NULL COMMENT '字段 key',
    `field_value_str`  varchar(1000)  NULL DEFAULT NULL COMMENT '字符串值',
    `field_value_num`  decimal(24, 8) NULL DEFAULT NULL COMMENT '数值值',
    `field_value_date` date           NULL DEFAULT NULL COMMENT '日期值',
    `page_no`          int            NULL DEFAULT NULL COMMENT '所在页码（→ qlzg_provenance.locator）',
    `bbox`             json           NULL COMMENT '🔴 页内坐标，前端高亮定位用',
    `extract_source`   varchar(16)    NOT NULL DEFAULT 'MANUAL' COMMENT '抽取来源：MANUAL / OCR / AI',
    `confidence`       decimal(5, 4)  NULL DEFAULT NULL COMMENT '抽取置信度',
    `confirmed`        tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否已人工确认。未确认的抽取值不得进 qlzg_report_field',
    `confirmed_by`     bigint         NULL DEFAULT NULL COMMENT '确认人',
    `confirmed_at`     datetime       NULL DEFAULT NULL COMMENT '确认时间',
    `creator`          varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`          varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`      datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`        bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_material` (`material_id` ASC) USING BTREE,
    INDEX `idx_material_key` (`material_id` ASC, `field_key` ASC) USING BTREE,
    INDEX `idx_confirmed` (`confirmed` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '资料抽取的结构化字段'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- D 组：案例与可比
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_case_source —— 案例数据来源
-- -----------------------------------------------------------------------------
-- 🔴 attribution_required 不是可选项：数据授权合同里通常明确要求署名，报告附件里必须自动带出。
--    这条与 R47（手动案例来源披露）、闸 G-10（数据源授权与署名合规）同源——
--    「案例从哪来」在评估行业是合规问题，不是元数据问题。
CREATE TABLE `qlzg_case_source`
(
    `id`                  bigint       NOT NULL AUTO_INCREMENT COMMENT '编号',
    `source_code`         varchar(64)  NOT NULL COMMENT '来源码',
    `source_name`         varchar(128) NOT NULL COMMENT '来源名称',
    `source_type`         varchar(32)  NOT NULL COMMENT '来源类型：THIRD_PARTY_API / PUBLIC_DISCLOSURE 公开披露 / MANUAL 人工 / GOVERNMENT 政府发布',
    `api_interface_id`    bigint       NULL DEFAULT NULL COMMENT '数据接口编号，→ infra_data_interface.id',
    `origin_url_pattern`  varchar(500) NULL DEFAULT NULL COMMENT '原始来源直链的 URL 模板（Aiera「附原始来源直链」的迁移）',
    `attribution_required` varchar(500) NULL DEFAULT NULL COMMENT '🔴 许可方要求的强制署名文本，如 Source: DealStats, ⟨year⟩ (Portland, OR: BVR, LLC)。报告附件必须自动带出（→ 闸 G-10 / R47）',
    `license_scope`       json         NULL COMMENT '授权范围与是否禁止转授权（→ 闸 G-10）',
    `update_frequency`    varchar(32)  NULL DEFAULT NULL COMMENT '更新频率',
    `status`              tinyint      NOT NULL DEFAULT 1 COMMENT '状态：0 停用 / 1 启用',
    `creator`             varchar(64)  NULL DEFAULT '' COMMENT '创建者',
    `create_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`             varchar(64)  NULL DEFAULT '' COMMENT '更新者',
    `update_time`         datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`             bit(1)       NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`           bigint       NOT NULL DEFAULT 0 COMMENT '租户编号。🔴 0 = 平台预置数据源（平台统一签约的第三方 API），读取走本脚本头部约定 7 的口径',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_source_code` (`source_code` ASC) USING BTREE COMMENT '🔴 全局唯一，同 qlzg_category.category_code 的理由：跨表用裸 varchar 引用',
    INDEX `idx_type_status` (`source_type` ASC, `status` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '案例数据来源'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_case —— 可比案例（§1.4 手动录入的载体）
-- -----------------------------------------------------------------------------
-- 🔴 §10.1 例外一：tenant_id 可空 —— 空 = 平台共享库，非空 = 机构私有库。
--    共享 / 私有的混合查询走 §10.9 的处置 ③：Mapper XML 里显式写
--    AND (tenant_id = #{currentTenantId} OR tenant_id IS NULL)，该方法加 @TenantIgnore，
--    并配三条必做单测（A 看不到 B 的私有；两者都能看到共享；A 不能用普通 update 把私有升为共享）。
-- 🔴 CASE_DUPLICATE_FINGERPRINT：指纹唯一键只约束同一 tenant_id 下的活行，
--    平台共享行（tenant_id IS NULL）不参与——MySQL 唯一键里 NULL 不互相冲突，这正好是想要的语义。
CREATE TABLE `qlzg_case`
(
    `id`                   bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `source_id`            bigint         NULL DEFAULT NULL COMMENT '来源，→ qlzg_case_source.id。🔴 source_type=MANUAL 时为 NULL',
    `source_type`          varchar(16)    NOT NULL COMMENT '来源类型：API / DISCLOSURE 公开披露 / MANUAL 人工录入 / IMPORT 批量导入',
    `case_kind`            varchar(32)    NOT NULL COMMENT '案例库类型，对应 qlzg_category.case_kind',
    `city_code`            varchar(16)    NULL DEFAULT NULL COMMENT '城市码（召回第 1 层）',
    `district_code`        varchar(16)    NULL DEFAULT NULL COMMENT '区县码（召回第 1 层）',
    `community_name`       varchar(128)   NULL DEFAULT NULL COMMENT '🔴 小区名（同小区 +40 分；也是 R03「地名 / 小区名写错」的比对基准）',
    `address`              varchar(255)   NULL DEFAULT NULL COMMENT '坐落地址',
    `location`             json           NULL COMMENT '{lng, lat}（空间召回第 2 层）',
    `purpose`              varchar(32)    NULL DEFAULT NULL COMMENT '用途：住宅 / 商业 / 办公 / 工业（召回第 3 层）',
    `right_type`           varchar(32)    NULL DEFAULT NULL COMMENT '🔴 权利性质：出让 / 划拨 / 集体（召回第 5 层；划拨需在报告中披露限制）',
    `transaction_date`     date           NULL DEFAULT NULL COMMENT '成交日期（时点窗召回第 4 层）',
    `transaction_price`    decimal(18, 2) NULL DEFAULT NULL COMMENT '成交价（🔴 可能是做低后的合同价）',
    `building_area`        decimal(12, 2) NULL DEFAULT NULL COMMENT '建筑面积',
    `unit_price`           decimal(12, 2) NULL DEFAULT NULL COMMENT '单价',
    `real_price_restored`  decimal(18, 2) NULL DEFAULT NULL COMMENT '🔴 还原后的真实成交价（§1.4 配套 ②）',
    `restore_reason`       varchar(500)   NULL DEFAULT NULL COMMENT '🔴 还原理由与依据（做低还原必须留痕，否则是「拍脑袋改数」→ CASE_RESTORE_REASON_REQUIRED）',
    `floor_info`           varchar(64)    NULL DEFAULT NULL COMMENT '楼层信息（AdjustmentChain 的修正因子输入）',
    `orientation`          varchar(32)    NULL DEFAULT NULL COMMENT '朝向（修正因子）',
    `decoration`           varchar(32)    NULL DEFAULT NULL COMMENT '装修（修正因子）',
    `built_year`           int            NULL DEFAULT NULL COMMENT '建成年份（修正因子）',
    `structure`            varchar(32)    NULL DEFAULT NULL COMMENT '建筑结构（修正因子）',
    `origin_url`           varchar(500)   NULL DEFAULT NULL COMMENT '🔴 原始来源直链，可空（手动录入常无 URL）；非空时前端给直达链接',
    `evidence_file_id`     bigint         NULL DEFAULT NULL COMMENT '🔴 佐证材料（截图 / 合同 / 中介证明 / 拍卖成交确认书 / 历史报告）。source_type=MANUAL 时必填（CASE_EVIDENCE_REQUIRED）',
    `evidence_kind`        varchar(32)    NULL DEFAULT NULL COMMENT '佐证类型：SCREENSHOT / CONTRACT / AGENT_CERT / AUCTION_RECORD / HISTORY_REPORT',
    `entered_by`           bigint         NULL DEFAULT NULL COMMENT '🔴 录入人，MANUAL 时必填（CASE_ENTERED_BY_REQUIRED）',
    `entered_at`           datetime       NULL DEFAULT NULL COMMENT '🔴 录入时间，MANUAL 时必填',
    `confidence`           decimal(5, 4)  NULL DEFAULT NULL COMMENT '🔴 置信度，MANUAL 时为 NULL（人工录入没有算法置信度这个概念）',
    `is_verified`          tinyint        NOT NULL DEFAULT 0 COMMENT '🔴 是否已核实，默认 false。未核实的手动案例不参与 AI 排序，但可被人工选用（§1.4）',
    `fingerprint`          varchar(64)    NULL DEFAULT NULL COMMENT '🔴 案例去重指纹（坐落 + 成交日期 + 面积 + 价格的规范化哈希），CASE_DUPLICATE_FINGERPRINT',
    `attrs`                json           NULL COMMENT '品类特有属性',
    `remark`               varchar(1000)  NULL DEFAULT NULL COMMENT '备注',
    `creator`              varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`              varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint         NULL DEFAULT NULL COMMENT '🔴🔴 可空（§10.1 例外一）：NULL = 平台共享库，非 NULL = 机构私有库。混合查询见本表头部注释',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_fingerprint` (`tenant_id` ASC, `fingerprint` ASC) USING BTREE COMMENT '🔴 tenant_id 为 NULL 时 MySQL 唯一键不冲突，平台共享行天然不受此约束',
    INDEX `idx_recall` (`case_kind` ASC, `city_code` ASC, `district_code` ASC, `purpose` ASC) USING BTREE COMMENT '召回第 1、3 层的主路径',
    INDEX `idx_community` (`community_name` ASC) USING BTREE COMMENT '同小区 +40 分与 R03 比对用',
    INDEX `idx_transaction_date` (`transaction_date` ASC) USING BTREE COMMENT '召回第 4 层时点窗',
    INDEX `idx_source` (`source_id` ASC) USING BTREE,
    INDEX `idx_verified` (`is_verified` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '可比案例（tenant_id 可空：NULL = 平台共享库）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_case_match —— 案例匹配记录（一次召回的结果快照）
-- -----------------------------------------------------------------------------
-- 🔴 rejected_reason 是 HITL 第 ② 闸：终选闸要求淘汰的案例必须写理由，
--    这既是人工介入点，也是应对质询的证据。
CREATE TABLE `qlzg_case_match`
(
    `id`                bigint        NOT NULL AUTO_INCREMENT COMMENT '编号',
    `calculation_id`    bigint        NOT NULL COMMENT '所属测算，→ qlzg_calculation.id（脚本 04 建表）',
    `subject_id`        bigint        NOT NULL COMMENT '标的编号',
    `case_id`           bigint        NOT NULL COMMENT '案例编号，→ qlzg_case.id',
    `recall_layer_hits` json          NULL COMMENT '命中了哪几层召回',
    `score`             decimal(8, 4) NULL DEFAULT NULL COMMENT '🔴 确定性打分：同输入两次跑分数一致（D5 验收项）',
    `score_detail`      json          NULL COMMENT '逐项得分，前端可展开解释',
    `selected`          tinyint       NOT NULL DEFAULT 0 COMMENT '是否被评估师终选',
    `selected_by`       bigint        NULL DEFAULT NULL COMMENT '终选人',
    `selected_at`       datetime      NULL DEFAULT NULL COMMENT '终选时间',
    `rejected_reason`   varchar(255)  NULL DEFAULT NULL COMMENT '🔴 淘汰理由。终选闸要求：淘汰的案例必须写理由——HITL 第 ② 闸，也是应对质询的证据',
    `sort`              int           NOT NULL DEFAULT 0 COMMENT '排序',
    `creator`           varchar(64)   NULL DEFAULT '' COMMENT '创建者',
    `create_time`       datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`           varchar(64)   NULL DEFAULT '' COMMENT '更新者',
    `update_time`       datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           bit(1)        NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`         bigint        NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_calculation` (`calculation_id` ASC, `sort` ASC) USING BTREE,
    INDEX `idx_case` (`case_id` ASC) USING BTREE,
    INDEX `idx_subject_selected` (`subject_id` ASC, `selected` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '案例匹配记录（一次召回的结果快照）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_comparable_company —— 可比公司（I15）
-- -----------------------------------------------------------------------------
-- 🔴 §10.1 例外一：tenant_id 可空，同 qlzg_case。
-- 🔴 beta 五列刻意拆开存（样本期 / 回归频率 / R²）：qlzg_discount_rate.beta_source 要求
--    「必须写可比公司样本、样本期、回归频率、R²」，只存一个 beta 数值无法自证。
CREATE TABLE `qlzg_comparable_company`
(
    `id`                   bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `company_name`         varchar(255)   NOT NULL COMMENT '公司名称',
    `stock_code`           varchar(32)    NULL DEFAULT NULL COMMENT '股票代码',
    `exchange`             varchar(32)    NULL DEFAULT NULL COMMENT '交易所',
    `industry_code`        varchar(32)    NULL DEFAULT NULL COMMENT '行业码（国民经济行业分类）',
    `industry_name`        varchar(128)   NULL DEFAULT NULL COMMENT '行业名称',
    `market_cap_date`      date           NULL DEFAULT NULL COMMENT '市值取数日',
    `market_cap`           decimal(24, 4) NULL DEFAULT NULL COMMENT '市值',
    `shares_outstanding`   decimal(24, 4) NULL DEFAULT NULL COMMENT '总股本',
    `total_debt`           decimal(24, 4) NULL DEFAULT NULL COMMENT '总有息负债',
    `cash_and_equivalents` decimal(24, 4) NULL DEFAULT NULL COMMENT '现金及等价物',
    `minority_interest`    decimal(24, 4) NULL DEFAULT NULL COMMENT '少数股东权益',
    `beta_levered`         decimal(12, 6) NULL DEFAULT NULL COMMENT '含杠杆 beta',
    `beta_unlevered`       decimal(12, 6) NULL DEFAULT NULL COMMENT '🔴 去杠杆 beta（可比公司法要的是这一列，直接用 levered 会把他人的资本结构带进来）',
    `beta_sample_period`   varchar(32)    NULL DEFAULT NULL COMMENT '🔴 beta 样本期（如 2021-01~2025-12）',
    `beta_regression_freq` varchar(16)    NULL DEFAULT NULL COMMENT '🔴 回归频率（WEEKLY / MONTHLY）',
    `beta_r_squared`       decimal(8, 6)  NULL DEFAULT NULL COMMENT '🔴 回归 R²，太低说明这只股票的 beta 不可用',
    `pe_ttm`               decimal(12, 4) NULL DEFAULT NULL COMMENT '市盈率 TTM',
    `pb`                   decimal(12, 4) NULL DEFAULT NULL COMMENT '市净率',
    `ev_ebitda`            decimal(12, 4) NULL DEFAULT NULL COMMENT 'EV/EBITDA',
    `ps`                   decimal(12, 4) NULL DEFAULT NULL COMMENT '市销率',
    `fiscal_year_end`      date           NULL DEFAULT NULL COMMENT '财年截止日',
    `financial_source_id`  bigint         NULL DEFAULT NULL COMMENT '财务数据来源，→ qlzg_case_source.id',
    `attrs`                json           NULL COMMENT '品类特有属性',
    `is_verified`          tinyint        NOT NULL DEFAULT 0 COMMENT '是否已核实',
    `creator`              varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`              varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`          datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`              bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`            bigint         NULL DEFAULT NULL COMMENT '🔴🔴 可空（§10.1 例外一）：NULL = 平台共享库，非 NULL = 机构私有库',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_industry` (`industry_code` ASC) USING BTREE,
    INDEX `idx_stock_code` (`stock_code` ASC) USING BTREE,
    INDEX `idx_company_name` (`company_name` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '可比公司（tenant_id 可空：NULL = 平台共享库）'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- E 组：参数、折现率与预测
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_param —— 参数库（四维组织：辖区 × 行业 × 时点 × 版本，§3.4.3 Equidam 迁移）
-- -----------------------------------------------------------------------------
-- 🔴 can_be_block_rule：source_type=EXPERT_GUIDE 时代码层面强制为 0（§4.7：优先级 5 永不升级为 BLOCK）。
--    专家指引是建议性的，拿它 BLOCK 住一份报告等于把建议当法律。
-- 🔴 effective_until 必填或显式为 9999-12-31：基准地价三年一更，用错版本是常见退单原因（§4.6）。
CREATE TABLE `qlzg_param`
(
    `id`                bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `param_key`         varchar(64)    NOT NULL COMMENT '🔴 参数键，开放字典，由 qlzg_category.param_schema 声明，不写死（§2.4 决策 #3）',
    `param_name`        varchar(128)   NOT NULL COMMENT '参数名称',
    `category_code`     varchar(64)    NULL DEFAULT NULL COMMENT '品类码，可空 = 通用参数',
    `region_code`       varchar(32)    NULL DEFAULT NULL COMMENT '🔴 维度①辖区：国标行政区划码，000000 = 全国',
    `industry_code`     varchar(32)    NULL DEFAULT NULL COMMENT '🔴 维度②行业：国民经济行业分类，空 = 全行业',
    `value_num`         decimal(24, 8) NULL DEFAULT NULL COMMENT '数值',
    `value_str`         varchar(500)   NULL DEFAULT NULL COMMENT '字符串值',
    `value_json`        json           NULL COMMENT '复合参数（如基准地价修正系数表）',
    `unit`              varchar(32)    NULL DEFAULT NULL COMMENT '单位',
    `effective_from`    date           NULL DEFAULT NULL COMMENT '🔴 维度③时点：生效起',
    `effective_until`   date           NOT NULL DEFAULT '9999-12-31' COMMENT '🔴 维度③时点：生效止。必填或显式为 9999-12-31（PARAM_EFFECTIVE_UNTIL_REQUIRED）——基准地价三年一更，用错版本是常见退单原因',
    `version_no`        varchar(32)    NULL DEFAULT NULL COMMENT '🔴 维度④版本',
    `basis`             varchar(1000)  NULL DEFAULT NULL COMMENT '🔴 取值依据（哪个文件、哪一页、哪次测算）→ R25 取价依据齐备',
    `basis_file_id`     bigint         NULL DEFAULT NULL COMMENT '依据文件，弱引用 infra_file.id',
    `source_type`       varchar(16)    NOT NULL COMMENT '来源类型：STANDARD 准则规范 / GOVERNMENT 政府发布 / EXPERT_GUIDE 专家指引 / ORG_INTERNAL 机构内部 / MARKET 市场统计',
    `can_be_block_rule` tinyint        NOT NULL DEFAULT 1 COMMENT '🔴 由本参数派生的规则能否配 BLOCK。source_type=EXPERT_GUIDE 时代码层面强制为 0（§4.7：law_domain=EXPERT_GUIDE 永不升级为 BLOCK）',
    `published_by`      varchar(128)   NULL DEFAULT NULL COMMENT '发布机构',
    `status`            tinyint        NOT NULL DEFAULT 1 COMMENT '状态：0 停用 / 1 启用',
    `creator`           varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`           varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`         bigint         NULL DEFAULT NULL COMMENT '🔴 可空 = 平台级参数（政府发布的基准地价、准则给的系数），非空 = 机构内部参数（ORG_INTERNAL）',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_lookup` (`param_key` ASC, `category_code` ASC, `region_code` ASC, `industry_code` ASC) USING BTREE COMMENT '🔴 四维查参的主路径；查不到时按「辖区降级 → 行业降级 → 品类降级」逐级回落（PARAM_NOT_FOUND_ANY_LEVEL）',
    INDEX `idx_effective` (`effective_from` ASC, `effective_until` ASC) USING BTREE COMMENT '按报告基准日筛「当时有效的那一版」用',
    INDEX `idx_source_type` (`source_type` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '评估参数库（辖区 × 行业 × 时点 × 版本）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_param_snapshot —— 口径冻结快照
-- -----------------------------------------------------------------------------
-- 🔴 为什么必须有快照表：qlzg_param 会被后续更新（新一年的资本化率、新发布的基准地价）。
--    报告出稿后参数库变了，报告里的数字不能跟着变——否则 15 年后翻档案，报告结论无法复现。
--    快照表 + qlzg_calculation.engine_version 是「可复现」的唯一实现方式，
--    也是 I11–I13 精度闭环（结案回填）的前提。
CREATE TABLE `qlzg_param_snapshot`
(
    `id`                bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `report_id`         bigint         NULL DEFAULT NULL COMMENT '报告编号',
    `calculation_id`    bigint         NULL DEFAULT NULL COMMENT '测算编号',
    `param_id`          bigint         NOT NULL COMMENT '源参数编号，→ qlzg_param.id',
    `param_key`         varchar(64)    NOT NULL COMMENT '参数键快照（🔴 存快照不存引用：参数键后来改了，这份快照仍要能自解释）',
    `frozen_value_num`  decimal(24, 8) NULL DEFAULT NULL COMMENT '🔴 冻结的数值',
    `frozen_value_str`  varchar(500)   NULL DEFAULT NULL COMMENT '🔴 冻结的字符串值',
    `frozen_value_json` json           NULL COMMENT '🔴 冻结的复合值',
    `frozen_at`         datetime       NOT NULL COMMENT '冻结时间',
    `frozen_by`         bigint         NULL DEFAULT NULL COMMENT '冻结人',
    `change_reason`     varchar(500)   NULL DEFAULT NULL COMMENT '🔴 冻结后再改的理由，必填（PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED）——《评估类第 1 号》「一经确定不得随意变更」→ R35',
    `change_count`      int            NOT NULL DEFAULT 0 COMMENT '冻结后改过几次',
    `provenance_id`     bigint         NULL DEFAULT NULL COMMENT '溯源编号，→ qlzg_provenance.id（脚本 04 建表）',
    `creator`           varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`           varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`       datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`         bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_calculation` (`calculation_id` ASC) USING BTREE,
    INDEX `idx_report` (`report_id` ASC) USING BTREE,
    INDEX `idx_param` (`param_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '参数口径冻结快照'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_discount_rate —— 折现率构造记录（I16，Schema 见 §8.4.1）
-- -----------------------------------------------------------------------------
-- 🔴 specific_risk_breakdown 必须拆子项：规模 / 经营 / 财务 / 流动性风险各自取值与理由，
--    不允许只给合计数——只给合计数就是「拍脑袋加 3%」，问询函必然追问。
-- 🔴 discount_convention 做成开关（期中 / 期末折现）并在报告中自动披露：
--    这是 §4.4 的未核实事项①，两种口径差半个周期的折现，不披露就是隐藏假设。
CREATE TABLE `qlzg_discount_rate`
(
    `id`                        bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `calculation_id`            bigint         NOT NULL COMMENT '所属测算',
    `subject_id`                bigint         NOT NULL COMMENT '标的编号',
    `rate_type`                 varchar(32)    NOT NULL COMMENT '折现率类型：WACC / COST_OF_EQUITY 权益成本 / CAP_RATE 资本化率 / RISK_ADJUSTED 风险调整',
    `risk_free_rate`            decimal(12, 8) NULL DEFAULT NULL COMMENT '无风险利率',
    `market_risk_premium`       decimal(12, 8) NULL DEFAULT NULL COMMENT '市场风险溢价',
    `beta_levered`              decimal(12, 6) NULL DEFAULT NULL COMMENT '含杠杆 beta',
    `beta_unlevered`            decimal(12, 6) NULL DEFAULT NULL COMMENT '去杠杆 beta',
    `beta_source`               varchar(255)   NULL DEFAULT NULL COMMENT '🔴 beta 来源说明，必须写可比公司样本、样本期、回归频率、R²——只写「取自 Wind」无法自证',
    `comparable_set_id`         json           NULL COMMENT '🔴 可比公司 ID 列表，可回放（→ qlzg_comparable_company.id）',
    `capital_structure_d`       decimal(12, 6) NULL DEFAULT NULL COMMENT '资本结构 D（负债比重）',
    `capital_structure_e`       decimal(12, 6) NULL DEFAULT NULL COMMENT '资本结构 E（权益比重）',
    `capital_structure_reason`  varchar(500)   NULL DEFAULT NULL COMMENT '资本结构取值理由（目标结构 / 当前结构 / 行业均值）',
    `specific_risk_premium`     decimal(12, 8) NULL DEFAULT NULL COMMENT '特定风险溢价合计',
    `specific_risk_breakdown`   json           NULL COMMENT '🔴 特定风险溢价拆子项：规模 / 经营 / 财务 / 流动性风险各自取值与理由。不允许只给合计数',
    `debt_cost`                 decimal(12, 8) NULL DEFAULT NULL COMMENT '债务成本',
    `debt_cost_basis`           varchar(500)   NULL DEFAULT NULL COMMENT '债务成本取值依据',
    `result_rate`               decimal(12, 8) NULL DEFAULT NULL COMMENT '🔴 最终折现率。全程 BigDecimal 且显式指定 scale 与 RoundingMode（默认 HALF_UP），不用 double——D5「同输入两次跑结果 bit 级一致」',
    `formula_text`              varchar(500)   NULL DEFAULT NULL COMMENT '计算式，随报告披露',
    `discount_convention`       varchar(16)    NOT NULL DEFAULT 'END_PERIOD' COMMENT '🔴 折现约定：MID_PERIOD 期中 / END_PERIOD 期末。§4.4 未核实事项① → 做成开关并在报告中自动披露',
    `change_reason`             varchar(500)   NULL DEFAULT NULL COMMENT '变更理由',
    `provenance_ids`            json           NULL COMMENT '溯源编号列表',
    `creator`                   varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`               datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`                   varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`               datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`                   bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`                 bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_calculation` (`calculation_id` ASC) USING BTREE,
    INDEX `idx_subject` (`subject_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '折现率构造记录'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_forecast —— 收益预测五段（I17，Schema 见 §8.4.2）
-- -----------------------------------------------------------------------------
-- 🔴 WORKING_CAPITAL 段存的是「逐年增量」不是「余额」（§8.4.2 已标注这是最常见的错）。
--    列名就叫 value_num，但 segment_type=WORKING_CAPITAL 时其语义在 qlzg_category 的字段说明里
--    固定为增量，且 R 规则会校验「营运资金段的第一年是否有期初余额冲减」——
--    这一条是证券业务问询函的高发点。
CREATE TABLE `qlzg_forecast`
(
    `id`             bigint         NOT NULL AUTO_INCREMENT COMMENT '编号',
    `calculation_id` bigint         NOT NULL COMMENT '所属测算',
    `subject_id`     bigint         NOT NULL COMMENT '标的编号',
    `segment_type`   varchar(32)    NOT NULL COMMENT '五段之一：ASSUMPTION_AND_PERIOD 假设与预测期 / REVENUE 收入 / COST_AND_EXPENSE 成本费用 / CAPEX 资本性支出 / WORKING_CAPITAL 营运资金（🔴 存增量不存余额）',
    `period_year`    int            NULL DEFAULT NULL COMMENT '第几年；ASSUMPTION_AND_PERIOD 段为 NULL',
    `line_item`      varchar(64)    NULL DEFAULT NULL COMMENT '段内的行项目，如「主营业务收入-产品A」',
    `value_num`      decimal(24, 8) NULL DEFAULT NULL COMMENT '数值。🔴 segment_type=WORKING_CAPITAL 时语义固定为「本年增量」',
    `value_formula`  varchar(500)   NULL DEFAULT NULL COMMENT '🔴 该行是算出来的还是填的：算出来的存公式',
    `growth_rate`    decimal(12, 8) NULL DEFAULT NULL COMMENT '增长率',
    `basis`          varchar(500)   NULL DEFAULT NULL COMMENT '依据',
    `provenance_id`  bigint         NULL DEFAULT NULL COMMENT '溯源编号',
    `sort`           int            NOT NULL DEFAULT 0 COMMENT '段内顺序',
    `creator`        varchar(64)    NULL DEFAULT '' COMMENT '创建者',
    `create_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`        varchar(64)    NULL DEFAULT '' COMMENT '更新者',
    `update_time`    datetime       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        bit(1)         NOT NULL DEFAULT b'0' COMMENT '是否删除',
    `tenant_id`      bigint         NOT NULL DEFAULT 0 COMMENT '租户编号',
    PRIMARY KEY (`id`) USING BTREE,
    INDEX `idx_calc_segment` (`calculation_id` ASC, `segment_type` ASC, `sort` ASC) USING BTREE,
    INDEX `idx_subject` (`subject_id` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '收益预测五段'
  ROW_FORMAT = Dynamic;

-- =============================================================================
-- M 组：平台可配置元数据（🔴 DDL 逐列照抄 §11.20.3 / §11.21.3，本节不重新设计）
-- =============================================================================

-- -----------------------------------------------------------------------------
-- qlzg_field_def —— 机构自定义扩展字段定义（归 core 模块，不可关；建表 I0，种子 I29）
-- -----------------------------------------------------------------------------
-- 🔴 为什么归 core 而不是独立模块：ext_json 这一列已经在 5 张 core 表上了。
--    如果字段定义表可以被关掉，那 5 张表里的 ext_json 就会变成没有定义的裸 JSON：
--    读不出来（不知道每个 key 该用什么控件）、也校验不了（不知道哪些是必填）。
--    一张记录「机构配了什么」的表，不能属于那个会被关掉的模块。
-- 🔴 rule_visible 是一个「永远为 0」的列，这不是浪费：它把「不许」从注释里搬进了 schema——
--    注释会被忽略，schema 不会。而且它给未来留了一个必须显式推翻的决定：
--    哪天真要让规则读扩展字段，改这一列的人会先撞上 §11.20.4 的启动期断言、再撞上测试 #37。
-- 🔴 这是配置表，不是数据表：没有 status / progress / 百分比列 / 事件流。
CREATE TABLE `qlzg_field_def`
(
    `id`            bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`     bigint      NOT NULL DEFAULT 0 COMMENT '🔴 0 = 平台预置字段（所有机构可见、不可停用、field_key 不可改）；非 0 = 机构自建',
    `entity_type`   varchar(32) NOT NULL COMMENT '🔴 枚举 EntityTypeDef，只允许 5 个值：QLZG_PROJECT / QLZG_SUBJECT / QLZG_CLIENT / QLZG_MATERIAL / QLZG_REPORT。加第 6 个值之前，必须先给那张表加 ext_json 列（§11.20.2）',
    `field_key`     varchar(64) NOT NULL COMMENT '🔴 ext_json 里的 key。约束 ^[a-z][a-z0-9_]{1,62}$；保留前缀 `_`（平台内部用）；🔴 创建后不可改——改了等于让历史数据里的这个 key 变成孤儿',
    `field_label`   varchar(64) NOT NULL COMMENT '界面显示名，可改（🔴 改名不影响已出报告：poi-tl 的渲染结果固化在 docx 里）',
    `widget_type`   varchar(64) NOT NULL COMMENT '🔴 取值必须是 form-widget-contracts.json（contractVersion 2）里 supported=true 的 55 个之一，🔴 且不得为 group（子表走动态表单）。不新造词表',
    `required`      bit(1)      NOT NULL DEFAULT b'0' COMMENT '🔴 是否必填。前端只做 UX，权威校验在服务端（FIELD_DEF_REQUIRED_MISSING）',
    `options_json`  json        NULL COMMENT '控件的选项 / props，🔴 形状与 infra_form_design.form_fields 里的同名字段一致（同源才能复用属性面板）',
    `validate_json` json        NULL COMMENT '🔴 服务端权威校验规则，形状复用 CrossFieldRule 的 ConditionGroup，不新写一套求值器（FIELD_DEF_VALIDATE_FAILED）',
    `sort`          int         NOT NULL DEFAULT 0 COMMENT '表单与 Excel 导出的列顺序',
    `scene`         varchar(16) NOT NULL DEFAULT 'BOTH' COMMENT 'FORM / DETAIL / BOTH（🔴 复用 FormWidgets/renderScene.ts 的口径，不新造）',
    `rule_visible`  tinyint     NOT NULL DEFAULT 0 COMMENT '🔴🔴 恒为 0，且没有任何界面能把它改成 1。留着这一列只有一个用途：让 §11.20.4 的启动期断言有一个可断言的对象（EXT_FIELD_RULE_VISIBLE_FORBIDDEN）',
    `exportable`    bit(1)      NOT NULL DEFAULT b'1' COMMENT '是否进 Excel 导出（🔴 扩展字段唯一的批量出口）',
    `enabled`       bit(1)      NOT NULL DEFAULT b'1' COMMENT '🔴 停用不物删——30 年档案里的报告可能引用了这个字段。软停用后表单不再出现，但详情页仍显示历史值并标注「（已停用字段）」，导出仍然带',
    `creator`       varchar(64) NULL DEFAULT '' COMMENT '创建者',
    `create_time`   datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`       varchar(64) NULL DEFAULT '' COMMENT '更新者',
    `update_time`   datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       bit(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除（🔴 本表不提供物理删除入口，留痕只能读不能改）',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_entity_key` (`tenant_id` ASC, `entity_type` ASC, `field_key` ASC, `deleted` ASC) USING BTREE,
    INDEX `idx_entity_enabled` (`entity_type` ASC, `enabled` ASC, `sort` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '🔴 机构自定义扩展字段定义（配置表，不是数据表；§11.20）'
  ROW_FORMAT = Dynamic;

-- -----------------------------------------------------------------------------
-- qlzg_progress_stage —— 项目进度阶段清单（归 progress 模块，可关；建表 I0，种子 I32）
-- -----------------------------------------------------------------------------
-- 🔴 刻意不新增 qlzg_progress_instance（进度实例表），也刻意不新增 qlzg_progress_event（阶段事件表）：
--    前者是只写不读的表，30 年后是负债；「新增一张配置表、零张运行时表」是本节能成立的全部要点。
-- 🔴 不建「隐藏条件」列：第 7 段 MACHINE_REVIEW 除了 required_module=review，
--    还要额外看 review_mode_effective <> 'OFF'。这个条件写在 ProgressStageResolver 里，不建列——
--    为一个只有一种取值的条件建一列，等于把判定逻辑拆成一半在 SQL、一半在代码，
--    而下一次读代码的人只会看到其中一半。
-- 🔴 验收标准就一句话：如果关掉 progress 模块需要跑任何数据迁移，那这个设计就做错了。
CREATE TABLE `qlzg_progress_stage`
(
    `id`              bigint      NOT NULL AUTO_INCREMENT COMMENT '编号',
    `tenant_id`       bigint      NOT NULL DEFAULT 0 COMMENT '🔴 0 = 平台预置（所有机构可见，stage_name 与 dwell_warn_days 可改，阶段不可增删）；非 0 保留给未来，V5 不使用',
    `category_code`   varchar(64) NOT NULL DEFAULT '*' COMMENT '🔴 `*` = 通用品类；否则只对这一个品类生效（矿业权的「现场核查」就挂在这里）。🔴 取值必须是 qlzg_category 里存在的 code',
    `stage_code`      varchar(64) NOT NULL COMMENT '🔴 枚举 ProgressStageCode，10 个值见 §11.21.2。判定条件在 ProgressStageResolver 里，不在本表',
    `stage_name`      varchar(64) NOT NULL COMMENT '界面显示名（🔴 机构可改：不同机构叫「测算」还是「评定估算」确实不一样）',
    `sort`            int         NOT NULL DEFAULT 0 COMMENT '🔴 顺序即进度顺序，分段条按这个顺序点亮',
    `required_module` varchar(32) NOT NULL DEFAULT 'core' COMMENT '🔴 装配层开关（§2.6.2）：该模块未装配则本段自动从清单消失，🔴 且分母 n 同步减 1',
    `dwell_warn_days` int         NULL DEFAULT NULL COMMENT '停留超过 N 天则在列表页标黄；🔴 可空 = 不预警。🔴 只做展示与预警，不做绩效依据',
    `enabled`         bit(1)      NOT NULL DEFAULT b'1' COMMENT '是否启用',
    `creator`         varchar(64) NULL DEFAULT '' COMMENT '创建者',
    `create_time`     datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updater`         varchar(64) NULL DEFAULT '' COMMENT '更新者',
    `update_time`     datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         bit(1)      NOT NULL DEFAULT b'0' COMMENT '是否删除',
    PRIMARY KEY (`id`) USING BTREE,
    UNIQUE INDEX `uk_tenant_category_stage` (`tenant_id` ASC, `category_code` ASC, `stage_code` ASC, `deleted` ASC) USING BTREE,
    INDEX `idx_category_sort` (`category_code` ASC, `enabled` ASC, `sort` ASC) USING BTREE
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT = '🔴 项目进度阶段清单（配置表，不是运行时表；§11.21）'
  ROW_FORMAT = Dynamic;
