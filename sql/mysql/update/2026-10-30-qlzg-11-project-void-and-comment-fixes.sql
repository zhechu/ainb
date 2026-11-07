-- =============================================================================
-- 启凌智估（qlzg）增量脚本 11：项目作废三列 + 脚本 03/04/05/10 的注释更正
-- =============================================================================
-- 事实源：《启凌智估-评估执业智能辅助平台实现方案-V5》
--          §10.2（qlzg_project 列清单）、§11.9（R04 唯一性查全库，含 VOIDED）
--          §1.9 第三步（计量以服务端 HEAD 为准）、§13.7.4 第 5 条（流式抽取，不落 byte[]）
--          《资产评估法》第二十六条（责任落到人）、第二十九条（档案 30 年）
--          本仓 TenantDatabaseInterceptor#computeIgnoreTable 的实际实现
--          HTTP 规范里 HEAD 响应「不得带 body」这一条
-- 前置依赖：03（qlzg_project / qlzg_client / qlzg_category / qlzg_subject /
--              qlzg_subject_index / qlzg_case_source / qlzg_field_def /
--              qlzg_progress_stage 建表）
--           04（qlzg_template 建表）、05（qlzg_review_rule / qlzg_standard /
--              qlzg_standard_clause / qlzg_phrase 建表）—— 第 5 节要改它们的列注释
--           06（品类五要素种子）—— 第 6 节的事实源，脚本本身不依赖它跑过
--           10（qlzg_material 的 sha256 / extract_status / extract_error 三列）
--              —— 第 7 节要改 sha256 的列注释
-- 迭代：I1
--
-- -----------------------------------------------------------------------------
-- 🔴 为什么是新增一个脚本，而不是回头改 03
-- -----------------------------------------------------------------------------
-- 纪律见 agents.md 与 03 脚本头部：增量脚本只能往前走。03 与 10 都已经在本地库跑过，
-- 回头改它们会制造「表存在、但形状是旧的」这个静默状态 —— 而那正是 03 的
-- CREATE TABLE 刻意不带 IF NOT EXISTS 要拦住的东西。
--
-- 🔴 这条纪律对**注释**同样适用，即使改注释不会改变形状：
--    一旦允许「只是改注释所以可以回头改」，下一次就有人顺手改一个 DEFAULT，
--    而 review 时看到的 diff 只有注释那一行是显眼的。
--    所以本脚本把 03 的三处、10 的一处错误注释一并更正，03 与 10 一个字都不动。
--
-- -----------------------------------------------------------------------------
-- 🔴 第一部分：qlzg_project 缺「作废」的落点
-- -----------------------------------------------------------------------------
-- 03 照抄 §10.2 建了 status，而 QlzgProjectStatusEnum 里有 VOIDED，
-- 错误码里有 PROJECT_VOIDED（「项目已作废，不能再改动」）与
-- CLIENT_HAS_PROJECT（计数含 VOIDED）—— 三处都当 VOIDED 是一个真实可达的状态，
-- 但 §10.2 的列清单里**没有任何一列能承载「为什么作废」**。
--
-- 后果不是「少一个字段」，是 VOIDED 这个状态在 MVP 里根本走不到：
-- 没有作废入口，PROJECT_VOIDED 与 CLIENT_HAS_PROJECT 里那句「含已作废」就都是死代码，
-- 而评估实务里项目作废是常态（委托方撤单、费用没谈拢、品类选错要重立）。
-- 用户唯一的出路是「删除项目」，而删除是逻辑删除 —— 它让项目从所有列表里消失，
-- 包括「本机构今年作废了几单」这个统计（QlzgProjectStatusEnum 的注释里点名了这个问题）。
--
-- ⚠️ 为什么不复用 update_time / updater 当作废时间与作废人：
--    在「VOIDED 之后这一行再也不会被改」这个前提下它们确实等价。
--    但那个前提是一条**没有任何机制保证**的隐式不变量 ——
--    将来任何一个批量任务（计量汇总、档案年限回填）碰了这一行，
--    「谁在什么时候作废的」就悄悄变成了「谁在什么时候最后碰的」，
--    而这三个字段是《资产评估法》第二十六条要求的责任落点、要撑 30 年档案。
--    两列可空字段的成本，换掉一条隐式不变量，值。
-- =============================================================================

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 1. qlzg_project：作废三列
-- -----------------------------------------------------------------------------
-- 🔴 void_reason 在服务层强制非空（PROJECT_VOIDED 之外单独一条校验），
--    列本身可空是因为「未作废」的行占绝大多数，给它们存一个空串是噪音。
-- 🔴 刻意不加 CHECK 约束「status='VOIDED' ⇒ void_reason IS NOT NULL」：
--    本仓所有表都不用 CHECK（与全仓一致，靠代码维护），
--    单独在这一张表上开一个先例，下一个人会以为这是本仓的写法。
ALTER TABLE `qlzg_project`
    ADD COLUMN `void_reason` varchar(500) NULL DEFAULT NULL
        COMMENT '🔴 作废理由，服务层强制非空。作废是常态（委托方撤单 / 费用没谈拢 / 品类选错要重立），而它是逻辑删除的替代品——删除会让项目从「本机构今年作废了几单」这个统计里消失，作废不会。列可空只是因为未作废的行占绝大多数'
        AFTER `status`,
    ADD COLUMN `voided_at` datetime NULL DEFAULT NULL
        COMMENT '🔴 作废时刻。刻意不复用 update_time：那依赖「VOIDED 之后这一行再也不会被改」这条没有任何机制保证的隐式不变量，将来任何一个批量任务碰了这一行，作废时刻就悄悄变成了最后修改时刻'
        AFTER `void_reason`,
    ADD COLUMN `voided_by` bigint NULL DEFAULT NULL
        COMMENT '🔴 作废人（system_users.id）。《资产评估法》第二十六条要求责任落到人，updater 的同一条理由见 voided_at'
        AFTER `voided_at`;

-- -----------------------------------------------------------------------------
-- 2. 🔴🔴 更正 qlzg_subject_index.tenant_id 的注释：03 把拦截器的机制说反了
-- -----------------------------------------------------------------------------
-- 03 第 324 行（以及头部约定 3 第 28–30 行）写的是：
--     「本表不被租户拦截器保护（不继承 TenantBaseDO ⇒ computeIgnoreTable 放行），
--       所以每一条查询都必须显式带 tenant_id，漏写就是跨租户数据泄露」
--
-- 这句话的**结论**（每条查询显式带 tenant_id）是对的，但**理由**是错的，
-- 而错的理由比没有理由更危险。TenantDatabaseInterceptor#computeIgnoreTable 的实际实现是：
--
--     return TableInfoHelper.getTableInfo(tableName) == null      // ① 这个表名没有注册过 DO
--         || 实体上有 @TenantIgnore;                              // ② 显式声明忽略
--
-- 🔴 判据是「**这个表名注册过 DO 吗**」，不是「**这个 DO 继承 TenantBaseDO 吗**」。
--    QlzgSubjectIndexDO 打了 @TableName("qlzg_subject_index")、
--    QlzgSubjectIndexMapper 打了 @Mapper 并被 @MapperScan 扫到，所以它**是**注册过的；
--    它也没有 @TenantIgnore。于是 computeIgnoreTable 返回 **false** ⇒
--    拦截器**会**给它补 tenant_id 条件，本表**是**受保护的。
--    「不继承 TenantBaseDO」的真实代价只有一个：DO 上没有 tenantId 的自动填充与
--    逻辑删除，所以 tenant_id 要自己赋值、行要自己物理删 —— 与拦截器无关。
--
-- 🔴 为什么这个错必须改，而不是「反正结论对」：
--    ① 按错的理由，读者会以为显式 tenant_id 是**唯一**防线，于是「加一条查询忘了带」
--       在他的心智模型里等于「跨租户泄露」——他会去加锁、加断言、加测试，
--       而真正该做的是知道还有一层。反过来，若哪天有人为了别的目的把这张表加进
--       enlev.tenant.ignore-tables（agent_model_price 就有过这种先例），
--       按错的理由读代码的人**看不出**这一下把两层防线一起拆了。
--    ② 03 头部约定 7 与 qlzg_category.tenant_id 的注释推荐用
--       @InterceptorIgnore(tenantLine="true")，而 I1 实际落地的是
--       Mapper default 方法里包一层 TenantUtils.executeIgnore —— 见下面第 4 节。
--       两份注释指向两种写法，下一个人不知道抄哪个。
--
-- ⚠️ 显式带 tenant_id 这条纪律**保留不变**，理由换成「纵深防御」：
--    多写一个与拦截器同值的 tenant_id = ? 条件，代价是 SQL 里多一个冗余谓词，
--    换来的是「隔离不依赖一个没人会去动的配置项」。这笔交易划算。
ALTER TABLE `qlzg_subject_index`
    MODIFY COLUMN `tenant_id` bigint NOT NULL
        COMMENT '🔴🔴 租户编号。🔴 更正脚本 03：本表**是**受租户拦截器保护的——computeIgnoreTable 的判据是「表名有没有注册过 DO」，不是「DO 继不继承 TenantBaseDO」，本表两者都满足受保护的条件。查询里仍然显式带这一列，理由是纵深防御：多一个与拦截器同值的谓词，换来隔离不依赖 enlev.tenant.ignore-tables 这个配置项。🔴 本列没有 DB 默认值（不同于其他 qlzg 表的 DEFAULT 0），漏赋值会因 NOT NULL 直接报错，而不是静默写成对所有租户可见的 0';

-- -----------------------------------------------------------------------------
-- 3. 🔴 更正 qlzg_client 两列的注释：@EncryptField 这个注解在本仓不存在
-- -----------------------------------------------------------------------------
-- 03 第 141 / 150 / 152 行都写「列级加密存（@EncryptField）」。
-- 本仓没有 @EncryptField 这个注解，grep 全仓 0 命中。
-- 真实机制是 @TableField(typeHandler = EncryptTypeHandler.class)
-- （enlev-spring-boot-starter-mybatis，hutool SecureUtil.aes，
--   密钥取配置项 mybatis-plus.encryptor.password）。
--
-- 🔴 指向一个不存在的注解，比不提注解更坏：
--    照着它 grep 的人得到 0 命中，最可能的结论是「加密还没实现，注释是设计意图」，
--    于是他会去「补上加密」—— 而实际补法只有一种是对的（挂 typeHandler），
--    另一种（在 Service 里手动 encrypt/decrypt）会让 DO 上已有的 typeHandler
--    把密文再加密一遍，写进去的是**双重密文**，读出来是一段乱码，
--    而它只在「改过这条路径之后」才出现，看着像新引入的回归。
ALTER TABLE `qlzg_client`
    MODIFY COLUMN `id_card_no` varchar(255) NULL DEFAULT NULL
        COMMENT '🔴 身份证号，列级加密存，不进日志。🔴 更正脚本 03：机制是 @TableField(typeHandler = EncryptTypeHandler.class)，不是「@EncryptField」（本仓没有这个注解）。⚠️ 由此推出两条：① 密文是确定性 AES，所以等值判重可用，但必须先把查询值也加密一遍——wrapper 的 like/eq 参数不走 typeHandler；② 不能做模糊查询，AES 之后密文之间没有前缀关系',
    MODIFY COLUMN `contact_mobile` varchar(255) NULL DEFAULT NULL
        COMMENT '🔴 联系电话，列级加密存，不进日志。🔴 更正脚本 03：机制同 id_card_no，是 @TableField(typeHandler = EncryptTypeHandler.class)，不是「@EncryptField」。响应体上另挂 @MobileDesensitize 脱敏——加密挡的是「库被单独拿走」，脱敏挡的是「接口返回被看见」，两者不是同一件事，不能互相替代';

-- -----------------------------------------------------------------------------
-- 4. 🔴 更正 qlzg_category.tenant_id 的注释：平台行可见性的实际实现口径
-- -----------------------------------------------------------------------------
-- 03 第 204 行与头部约定 7 都写「读取走 @InterceptorIgnore(tenantLine="true") 口径」。
-- I1 实际落地的是另一种：QlzgCategoryMapper 的两个 default 方法
-- （selectVisibleList / selectVisibleByCode）里包一层 TenantUtils.executeIgnore。
--
-- 🔴 两种写法的效果相同（都是让这一条 SQL 不被补 tenant_id 条件），
--    但放的位置不同，而这个差别是本项目的全部理由：
--    @InterceptorIgnore 挂在 Mapper 方法上，是**方法级**的；
--    executeIgnore 包在 default 方法体内，是**调用级**的。
--    后者的关键好处是「忘了关」这件事在结构上不可能发生 ——
--    第二个消费方（I3 的参数查表）、第三个（I5 的规则求值）
--    调的是同一个 default 方法，拿不到未包裹的版本。
--    若用 @InterceptorIgnore，每个新增的读方法都要记得挂，
--    而漏挂的表现是「品类列表空了」——200、无异常、与正确代码长得一模一样。
ALTER TABLE `qlzg_category`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台预置品类（所有机构可见），种子脚本 06 灌的就是这类行。🔴 更正脚本 03：读取口径不是 @InterceptorIgnore，而是 QlzgCategoryMapper 的 default 方法里包 TenantUtils.executeIgnore + SQL 写死 tenant_id IN (0, 当前租户)——放在方法体内而不是注解上，是为了让「忘了关拦截器」在结构上不可能发生。#{currentTenantId} 取自 TenantContextHolder，不取自请求参数。🔴 写入侧照常走拦截器，且本表刻意不进 enlev.tenant.ignore-tables：表级忽略会让 INSERT 也不再自动填 tenant_id，机构自建品类会静默写成 0（对所有租户可见）';

-- -----------------------------------------------------------------------------
-- 5. 🔴 更正另外 8 张表 tenant_id 的注释：它们都继承了约定 7 那句 @InterceptorIgnore
-- -----------------------------------------------------------------------------
-- 约定 7 是 03 头部的一段总纲，被 8 张平台预置表的列注释逐字引用：
--     qlzg_case_source（03:513）、qlzg_field_def（03:846）、qlzg_progress_stage（03:885）、
--     qlzg_template（04:245）、qlzg_review_rule（05:172）、qlzg_standard（05:334）、
--     qlzg_standard_clause（05:368）、qlzg_phrase（05:457）
--
-- 🔴 只改 qlzg_category 一张是不够的。第 4 节说清了「@InterceptorIgnore 是被取代的写法」，
--    而这 8 条注释仍在推荐它 —— 一份更正加八份旧口径，比八份旧口径更糟：
--    读者会以为「品类特殊，其他表照旧」，而事实恰恰相反（品类是**第一个**落地的，
--    它是其余八个的样板）。
--
-- ⚠️ 这 8 张表在 MVP 里还没有 Java 代码（分别在 I29 / I4 / I5 / I2 落地），
--    所以改的是**给未来实现者看的那一份说明书**。它现在改的成本是 8 条 ALTER，
--    等 I5 照 @InterceptorIgnore 写完再改的成本是「重写一个已经测过的 Mapper」。
--
-- 🔴 8 列的形状完全一致（bigint NOT NULL DEFAULT 0），MODIFY 只动 COMMENT。
--    刻意逐表写出完整列定义而不是省略 —— MySQL 没有「只改注释」的语法，
--    MODIFY COLUMN 会把没写的属性一起重置，漏掉 DEFAULT 0 就是一次静默的列变更。
ALTER TABLE `qlzg_case_source`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台预置数据源（平台统一签约的第三方 API）。🔴 更正脚本 03：读取口径不是 @InterceptorIgnore，而是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore + SQL 写死 tenant_id IN (0, 当前租户)，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_field_def`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '🔴 0 = 平台预置字段（所有机构可见、不可停用、field_key 不可改）；非 0 = 机构自建。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_progress_stage`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '🔴 0 = 平台预置（所有机构可见，stage_name 与 dwell_warn_days 可改，阶段不可增删）；非 0 保留给未来，V5 不使用。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_template`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台公共模板（与 org_id 可空是同一件事的两个记法：org_id 记归属机构，tenant_id 记可见域）。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_review_rule`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台预置规则（R01–R48，种子脚本 07 灌的就是这类行）；非 0 = 机构内部制度规则（law_domain=ORG_INTERNAL）。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_standard`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台预置（准则是国家法规，所有机构共用一份）。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_standard_clause`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台预置，同 qlzg_standard。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';
ALTER TABLE `qlzg_phrase`
    MODIFY COLUMN `tenant_id` bigint NOT NULL DEFAULT 0
        COMMENT '租户编号。🔴 0 = 平台公共话术（与 org_id 可空是同一件事的两个记法）。🔴 更正脚本 03：读取口径是在 Mapper 的 default 方法里包 TenantUtils.executeIgnore，不是 @InterceptorIgnore，样板见 QlzgCategoryMapper';

-- -----------------------------------------------------------------------------
-- 6. 🔴 更正 qlzg_subject.attrs 的注释：location 与 geo_location 是两个键，不是一个
-- -----------------------------------------------------------------------------
-- 03 第 286 行的房地产属性举例里写的是 `location{lng,lat}`，
-- 读起来是「location 这个键的值是一个 {lng,lat} 对象」。
-- 事实源是脚本 06：
--     06:484  JSON_OBJECT('key', 'location',     'label', '坐落',   'type', 'STRING', ...)
--     06:519  JSON_OBJECT('key', 'geo_location', 'label', '经纬度', 'type', 'GEO',    ...)
-- 也就是 `location` 是一段中文地址（STRING，indexed=true），
-- `geo_location` 才是经纬度（GEO，indexed=false，因为投影表存不下一个点）。
--
-- 🔴 这条注释错误的后果是**静默**的，而且两个方向都错：
--    ① 按注释实现归一化的人会把 `location` 当 GEO 解析，于是用户填的
--       「XX市XX区XX路1号」报「要的是 {lng, lat}」—— 看着像前端传错了格式，
--       排查会一路走到前端表单库，而真正要改的是那条注释。
--    ② 反过来把经纬度存进 `location`，R33 与召回第 6 层
--       （06:614 `ST_DISTANCE_SPHERE`，字段写的正是 `geo_location`）读到一段中文地址，
--       空间距离**整层失效** —— 而它失效的表现是「案例排序不太对」，不是一条错误。
--       召回排序错了不会拦住出稿，只会让评估师拿到一批不可比的案例。
--
-- ⚠️ 顺带把「校验规则落在哪里」写进注释：实现者是照着列注释找代码的，
--    而 attrs 的校验规则比列注释长得多，散在 QlzgSubjectAttrsProcessor 里。
ALTER TABLE `qlzg_subject`
    MODIFY COLUMN `attrs` json NULL
        COMMENT '🔴 多态属性全放这里，不建列。房地产：{land_area, building_area, usable_area_ratio, right_type(出让·划拨), purpose, floor, orientation, structure, built_year, land_expiry_date, location(坐落，STRING), geo_location{lng,lat}(经纬度，GEO), community_name, district_code}；股权：{registered_capital, shareholding[], is_listed, stock_code, industry_code}；设备：{device_name, model, manufacturer, purchase_date, spec}。🔴 更正脚本 03：location 与 geo_location 是两个键，前者是中文坐落、要进投影，后者才是经纬度、indexed=false（投影表存不下一个点），事实源见脚本 06 第 484/519 行。🔴 键的合法集合、类型与精度由 qlzg_category.param_schema 决定，归一化与投影的实现在 QlzgSubjectAttrsProcessor。🔴 保存时同事务重投影到 qlzg_subject_index';

-- -----------------------------------------------------------------------------
-- 7. 🔴🔴 更正 qlzg_material.sha256 的注释：10 写了一个物理上做不到的实现
-- -----------------------------------------------------------------------------
-- 10 第 60 行写的是：
--     「🔴 由服务端在 confirm 时用 HEAD 拿到的字节流算，不信前端报的数
--       （与 file_size 同一条纪律，§1.9 第三步）」
--
-- 🔴 这句话在物理上不成立：HEAD 响应**没有 body**。
--    对象存储的 HEAD 只回 Content-Length / ETag / Content-Type 这些头，
--    一个字节的内容都不回。要在服务端算 SHA256，就必须把整个对象**读回来**，
--    而那正是 §1.9 / 三轮要求 5 要避免的「过堆」：300 份扫描件同时压进 JVM 堆。
--    本仓反面教材就在 AiKnowledgeDocumentServiceImpl.java:197 的 ByteArrayResource。
--
-- 🔴 这条注释错误的后果不是「实现不出来」，是**照着它实现会做一件更坏的事**：
--    实现者读到「与 file_size 同一条纪律」，会去 FileClient 上找一个
--    「不读全部内容就能拿摘要」的接口，找不到，于是最自然的补法是
--    getContent() 读成 byte[] 再 DigestUtils.sha256Hex() ——
--    代码能跑、测试能过、账单也对，只有 heap dump 里那 300 份扫描件是真的。
--    表现是「资料一多，抽取任务全部超时」，而对象存储本身完全健康。
--
-- ⚠️ 顺带说清 sha256 与 file_size 的可信级别**不同**，别互相类推：
--    字节数能用一次 HEAD 廉价核实，且它是**上行计量的计费依据**
--    （前端报的数能被改成 0 来逃计量，而这个逃避是静默的），所以那一列走服务端事实；
--    摘要核实不了，所以只能存「客户端的声明」+ 事后由抽取任务覆盖。
--
-- 🔴 由此也要说清「sha256 是去重优化，不是防伪控制」：
--    伪造摘要能做到的事被 idx_tenant_sha256 的 tenant_id 前缀限制在同租户之内，
--    它最多让一份资料行指向**本机构**的另一个文件 —— 而同一个员工要达成同样的效果，
--    直接上传一份改过的 PDF 更省事。真正的防伪控制在溯源快照（I6）、
--    链式哈希（I30）与归档（I31）。
--
-- 🔴 MODIFY COLUMN 会把没写的属性一起重置，所以这里逐字重写完整列定义
--    （varchar(64) NULL DEFAULT NULL，与 10 第 60 行一致），只动 COMMENT。
ALTER TABLE `qlzg_material`
    MODIFY COLUMN `sha256` varchar(64) NULL DEFAULT NULL
        COMMENT '🔴 文件内容的 SHA256（小写十六进制 64 位）。秒传去重的判据（§13.7.2 ③ / POST /qlzg/material/check-digest）：命中本租户下已存在的摘要即复用 infra_file，一个字节都不传，🔴 但仍要落一条 bytes=0 的计量流水——「没花钱」和「没记录」在客户眼里是两件事。🔴 更正脚本 10：confirm 时存的是【客户端的声明】，不是服务端算出来的事实——HEAD 响应没有 body，要在服务端算就得把整个对象读回来，而那正是 §1.9/三轮要求 5 要避免的过堆（反面教材 AiKnowledgeDocumentServiceImpl.java:197 的 ByteArrayResource）。真实口径是：抽取任务在同一条 Tika 流上用 DigestInputStream 重算一次并覆盖（零额外 I/O），不一致时记 WARN 并写进 extract_error。🔴 超过 50 MB 的文件永不抽取，所以它们的声明永不被校验——已知的、有日期的缺口。🔴 sha256 是去重优化，不是防伪控制：伪造摘要被 idx_tenant_sha256 的租户前缀限制在同租户之内，真正的防伪在溯源快照（I6）、链式哈希（I30）与归档（I31）。⚠️ 别与 file_size 类推：字节数能用一次 HEAD 廉价核实、且是上行计量的计费依据，所以那一列走服务端事实、不信前端';

-- =============================================================================
-- 自检：跑完应当看到 3 个新列、14 列注释带「更正脚本」标记，且全库不再有
--       「不被租户拦截器保护」或「用 HEAD 拿到的字节流算」这两句被更正掉的说法
-- =============================================================================
-- 🔴 一律带 --default-character-set=utf8mb4 跑本脚本（agents.md 的纪律）：
--    本脚本改的**全是中文 COMMENT**，用 latin1 连接送进去会二次编码成乱码，
--    而 DDL 照样成功、不报错 —— 只有注释是坏的。
--    注释正是「更正一处错误认知」这件事唯一的载体，坏了等于没改。
--
-- SELECT COLUMN_NAME, IS_NULLABLE, COLUMN_TYPE, COLUMN_DEFAULT
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_project'
--    AND COLUMN_NAME IN ('void_reason', 'voided_at', 'voided_by');
--   -- 期望 3 行，全部 NULLABLE = YES
--
-- 🔴 这一条是全局的，不限定表名。
--    ⚠️ 刻意**只**查这两句，不查 '@EncryptField' 与 '@InterceptorIgnore'：
--       更正后的文本是「机制**不是** @EncryptField，而是 @TableField(typeHandler=…)」
--       这种句式 —— 被否定的那个名字<b>必须</b>原样留在注释里，读者才知道这条更正
--       针对的是哪一句旧话。拿它们做反向断言的话本自检<b>永远</b>返回 11 行，
--       而一个永远失败的自检只会训练下一个人跳过自检 ——
--       那恰好是本脚本这一整套注释纪律要防的事。这两处改用下面的正向断言。
-- SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE 'qlzg\_%'
--    AND (COLUMN_COMMENT LIKE '%不被租户拦截器保护%'
--      OR COLUMN_COMMENT LIKE '%用 HEAD 拿到的字节流算%');
--   -- 🔴 期望 0 行
--
-- 🔴 正向断言：本脚本更正的 14 列，注释里都必须留下「更正脚本」这个标记。
--    第 2 节 1 列（qlzg_subject_index.tenant_id）、第 3 节 2 列（qlzg_client 的
--    id_card_no / contact_mobile）、第 4 节 1 列（qlzg_category.tenant_id）、
--    第 5 节 8 列（八张平台预置表的 tenant_id）、第 6 节 1 列（qlzg_subject.attrs）、
--    第 7 节 1 列（qlzg_material.sha256）= 14。
--    少了就是有一节没跑到（或者连接字符集不对，中文没进去）。
-- SELECT COUNT(*) AS 已更正列数
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE 'qlzg\_%'
--    AND COLUMN_COMMENT LIKE '%更正脚本%';
--   -- 🔴 期望 14
--
-- 🔴 第 7 节的自检。正向查一次：sha256 的注释必须已经换成「客户端的声明」这一套口径，
--    且列的形状必须仍然是 varchar(64) NULL DEFAULT NULL ——
--    MODIFY COLUMN 漏写 DEFAULT 不会报错，只会让「秒传命中前先探一次」从
--    「查到 NULL」变成「插入失败」。
-- SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT,
--        COLUMN_COMMENT LIKE '%客户端的声明%' AS 口径已更正
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_material'
--    AND COLUMN_NAME = 'sha256';
--   -- 期望 1 行：varchar(64) / YES / NULL / 口径已更正 = 1
--
-- 🔴 反向自检：8 张平台预置表 + qlzg_category 的 tenant_id 必须仍然是
--    bigint NOT NULL DEFAULT 0。MODIFY COLUMN 漏写 DEFAULT 不会报错，
--    只会让「新机构插入品类时不显式给 tenant_id」从「写成 0」变成「插入失败」。
-- SELECT TABLE_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND COLUMN_NAME = 'tenant_id'
--    AND TABLE_NAME IN ('qlzg_category', 'qlzg_case_source', 'qlzg_field_def',
--                       'qlzg_progress_stage', 'qlzg_template', 'qlzg_review_rule',
--                       'qlzg_standard', 'qlzg_standard_clause', 'qlzg_phrase');
--   -- 期望 9 行，全部 bigint / NO / 0
--
-- 🔴 第 6 节的自检。查的是「 location{lng,lat}」——**前面带一个空格**：
--    更正后的注释里有 `geo_location{lng,lat}`，它<b>包含</b> `location{lng,lat}` 这个子串，
--    不带空格的话这条自检会永远命中自己、于是永远「没改完」。
--    而错误的那一份前面是「land_expiry_date, location{lng,lat}」，空格在那里。
-- SELECT TABLE_NAME, COLUMN_NAME
--   FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME LIKE 'qlzg\_%'
--    AND COLUMN_COMMENT LIKE '% location{lng,lat}%';
--   -- 🔴 期望 0 行
--
-- SELECT COLUMN_COMMENT FROM information_schema.COLUMNS
--  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_subject' AND COLUMN_NAME = 'attrs';
--   -- 期望注释里同时出现「location(坐落，STRING)」与「geo_location{lng,lat}」
-- =============================================================================
