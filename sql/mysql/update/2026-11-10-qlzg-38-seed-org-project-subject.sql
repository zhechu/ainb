-- =============================================================================
-- 启凌智估增量脚本 38：演示机构 / 用户 / 委托人 / 项目 / 标的种子（八张表 + 一处租户名）
-- =============================================================================
-- 归属：阶段 4（交接文档 §11 脚本 38 义务清单；计划 F 节、阻塞点 D-2）。
--       🔴 这是 qlzg 的【第一份业务数据】：此前 qlzg_org / qlzg_org_appraiser 一行都没有，
--       闸 G-01 / G-02 / G-03 从来没有被真数据触发过，而 R04 读的 report_no_pattern
--       也从来没有一个非空的机构行可读。
-- 前置依赖：**必须在 36 → 44 → 45 → 46 → 47 → 48 之后**跑。
--       attrs 要填的 22 个键里，**20** 个由脚本 44 声明、**2** 个由脚本 45 声明；
--       脚本 36 那 53 个 factor_* 项决定的是「哪些键【绝不能】填」。
--       🔴 与脚本 42 的顺序是**硬的**：42 的 §1 有两条 temp-table 断言，
--       读本脚本建的 qlzg_org 行（取 tenant_id 当演示租户）与用户名 qlzgtech01
--       （取 id 当话术副本的 reviewed_by）。两者必须**同时**存在 —— 只有一半时
--       42 抛 ERROR 1048 整段中止，而**两个都没有**时 42 会静默跳过 §3。
-- =============================================================================
--
-- 一、这份种子要证明什么
-- -----------------------------------------------------------------------------
-- 端到端（阶段 6）要跑通「建机构 → 建项目 → 建标的 → 录案例 → 录因素系数 → 参数冻结
-- → 测算 → 建报告 → 填格 → 成文 → 复核 → 定稿 → 下载」，而这条链的第一步今天就是空的。
-- 本脚本种的是**一个完整的、可以直接点开的住宅抵押评估项目**：
--   1 个演示机构（qlzg_org）+ 2 名注册估价师（qlzg_org_appraiser）
--   3 个用户（1 技术负责人 + 2 估价师）
--   1 个委托人（qlzg_client）+ 1 个项目（qlzg_project）+ 1 个标的（qlzg_subject）
--   + 17 行属性投影（qlzg_subject_index）
--   + 1 处租户名 UPDATE（机构全称上封面/页眉的**唯一**落点）
--
-- 🔴 **为什么是「八张表 + 一处 UPDATE」而不是九张表**：见下面第六节（qlzg_material 刻意不种）。
--
-- 🔴 **机构名为什么是 UPDATE system_tenant 而不是往 qlzg_org 加一列**：
--   封面与页眉上的机构全称只有一个家 —— QlzgReportComposeServiceImpl:368 走
--   tenantApi.getTenantName(...)，落到模板标量 QlzgTemplateModelKeys.REPORT_ORG_NAME
--   （"org_name"）。qlzg_org **刻意没有 name 列**（脚本 03 的 DDL 就是这样），
--   因为「机构叫什么」在 SaaS 里是租户的属性，不是业务表的属性。
--   ⇒ 加一列会得到机构名的**第二份拷贝**，而两份拷贝没有任何闸比对它们
--   （风险表 #39 的标准形状）。改租户名是唯一正确的落点。
--
-- 二、🔴 个人信息一律虚构（交接文档决策 3）
-- -----------------------------------------------------------------------------
-- 参照件（技术报告.doc / 结果报告.doc / 住宅测算表.xlsx）里的**每一个**真实标识都已替换：
--   机构全称、法定代表人、估价师姓名与注册号（2 人）、委托人姓名（3 人）、身份证号、
--   不动产权证书号（3 个）、不动产单元号（2 个）、统一社会信用代码、楼盘名、周边小区名、
--   道路名、物业名、业务号。
-- 🔴 **真实身份证号绝不能进 git 历史。** 本脚本里 id_card_no 与 contact_mobile
--   一律写 NULL（见第七节硬约束③），所以连虚构号码都不落库。
-- 🔴 阶段 6 步骤 2 有一道入库前扫描：对全部脚本跑 \d{17}[\dXx] 与 \d{18}，
--   并把参照件里的真实值 grep 出来再拿它们去 grep 脚本目录，**命中即停**。
--   本脚本唯一一处 18 位串是统一社会信用代码（自检 4 逐位验算过校验位），
--   它**不是**身份证号，但它会命中 \d{18} 吗？—— 不会：末位是字母 Y。
--   🔴 不动产单元号 510117100009GB00027F00031001 是 28 位、含字母，同样不命中。
--
-- 三、🔴 九处刻意选择的口径（每条都带失效形状，不要「顺手改成看起来更对的值」）
-- -----------------------------------------------------------------------------
-- ① cert_type = 'REAL_ESTATE_APPRAISER' 且 can_sign_statutory = **0**
--    公式在两处冻结、且**互相一致**：脚本 03:119 的 DDL COMMENT 与
--    QlzgOrgAppraiserDO:104 的 javadoc 都写
--        can_sign_statutory = (cert_type = 'APPRAISER' AND cert_valid_until > 今天)
--    ⇒ 一个 REAL_ESTATE_APPRAISER 的行，这一列**只能是 0**。写 1 就亲手造出
--    风险表 #39 的形状（冗余列与源列分叉，两道闸各读一半、都过）。
--    🔴 而这一列**全仓零读方也零写方**（can_sign_statutory 只有 3 处注释命中、
--    cert_type / cert_valid_until 零 getter、四列零 setter），所以本脚本是它的
--    **第一个写入方**，必须自己按公式算 —— 没有 Service 会替我算。
--    为什么选 REAL_ESTATE_APPRAISER 而不是 APPRAISER：
--      - 领域正确：S14 那张表在参照件里叫「注册房地产估价师」（result.txt:611）；
--      - 脚本 07:524 明确写「非法定项目放宽到 PROFESSIONAL / REAL_ESTATE_APPRAISER」，
--        而本项目 is_statutory = 0，所以这个证书类型**允许**署名；
--      - cert_type **从不上纸**：QlzgReportTableBuilder.appraiserSignTable:508-521
--        只印 name / registrationNo(=cert_no) / 空签名格 / signDate；
--      - R13 / R14 今天都是 enabled = 0（三个 signs.* 事实的 available 仍是 false，
--        等 I30），所以这个选择对端到端**没有影响**；
--      - 🔴 万一将来有人把 is_statutory 翻成 1，R14
--        （!project.isStatutory || signs.nonAppraiserSignerCount == 0）会**正确 BLOCK**，
--        而「正确地响」正是我们要的方向。
--    ⚠️ 闸 G-02（两名持证评估师）在本仓**没有任何实现** —— 没有规则行、没有代码，
--    它只活在脚本 03 的 DDL COMMENT 与 javadoc 里。所以不要指望它替这一列把关。
--
-- ② is_statutory = **0**
--    参照件是银行委托的抵押价值评估，属**非法定**评估业务（法定评估是国有资产转让、
--    征收补偿那一类）。写 1 会连带打开 AUDIT_REPORT（专项审计报告）这一项必备资料，
--    并把 R14 从短路状态唤醒。category 行的 is_statutory_default 也是 0，与之一致。
--    ⚠️ 但它**会**让 LAND_GRANT_CONTRACT 变成必备（right_type = 出让），见第六节。
--
-- ③ status = 'INIT'、review_mode = 'ENFORCE'
--    QlzgProjectServiceImpl:136 建项目时写的就是 INIT，种子要与代码同形，
--    否则「用脚本建的项目」与「用界面建的项目」在生命周期上不同起点。
--    review_mode 写 ENFORCE 且**不建 qlzg_org_review_config 行**：
--    degradedStatutoryAckNeeded 在复核模式解析器 Bean 存在时恒返回 false，
--    所以 ENFORCE 不会带来任何额外的确认障碍；而 D-8 明令
--    「不许为了让端到端跑通而降档」。
--
-- ④ report_no_pattern = **NULL**
--    QlzgRuleFactLoader.matchesReportNoPattern:431-448 对空白 pattern **返回 true**，
--    这是刻意的（它的 javadoc：「空 = 本机构没有编号制度」）。
--    🔴 反过来写一个正则会更糟：返回 false 会让 R04（BLOCK）恒红，
--    而一条恒红的 BLOCK 会被每份报告豁免一次，豁免多了它就等于不存在。
--    ⇒ 留 NULL 是**既安全又诚实**的：它如实说「这个演示机构还没有编号制度」。
--    ⚠️ 顺带记住那条匹配口径是**整串**（Pattern.matches 不是 find），
--    且正则编译不过会**抛** IllegalStateException 而不是回落成 true。
--
-- ⑤ owner_user_id = 1（超管）、owner_dept_id = 103（超管自己的部门）
--    QlzgProjectServiceImpl:137-144 的注释写得很清楚：负责人 / 归属部门留空的项目
--    会**掉出所有人的可见范围**（除了超管），表现是「刚建的项目找不到了」。
--    阶段 6 用 admin 登录跑全链，所以这两列取 admin 自己的值 = 最大化可见性。
--    📌 owner 与 dept **都不上纸**（只有列表页的 ownerUserName 读它），
--    所以「项目负责人是超级管理员」不会印进交付给客户的报告。
--
-- ⑥ 两个法定优先受偿款都是 **0.00**（不是 NULL、不是省略）
--    抵押价值 = 市场价值 − 已抵押担保债权价值 − 其他法定优先受偿款
--    （QlzgReportTableAssembler:913-937 的 marketValueOf / mortgageValueOf）。
--    🔴 那两行的注释是「三个数**任一**为空就返回 null，绝不把空的当 0」，
--    所以省略 = subject_result_table 的抵押价值那一行印【缺值】，被 R55 拦下定稿。
--    而参照件是**显式写 0** 的：result.txt:55-80
--    「设定已抵押担保债权价值000000元 … 法定优先受偿款为000000元」。
--    ⚠️ 这与脚本 45 的纪律「绝不给 default_value 0」不矛盾 —— 那条禁的是
--    **品类词汇表里的默认值**（0 会被读作「查过了，没有」而冒充真实调查结论）；
--    这里是**一个具体项目的事实**，而参照件正是这么写的。
--
-- ⑦ 三个可选键**省略**，不是写 null：annual_potential_income / developed_value / restoration_cost
--    它们分别属收益法、假设开发法、修复成本法，而本项目只用市场比较法。
--    🔴 写 null 与省略**不等价**：normalize 的规则③会把 null 当「用户显式清空」收下，
--    于是 attrs 里多出三个值为 null 的键；而 QlzgCalcEngineServiceImpl 装配上下文时
--    appendMap(parts, subjectAttrs) 收的是**整份** attrs ⇒ 那三个 null 会进归档指纹。
--
-- ⑧ attrs 里**绝不能**出现任何 factor_* 键（纠正 27）
--    QlzgSubjectAttrsProcessor.normalize 现在对非空的因素值抛 SUBJECT_ATTR_INVALID
--    （点名那一个键），因为因素取值归 qlzg_case_adjustment（脚本 41 的 212 行）。
--    🔴 但**本脚本是裸 INSERT，绕过 normalize**，所以那道拒绝帮不上忙 ——
--    这也是第五节那两条前置断言存在的理由。
--
-- ⑨ 演示数据一律留在 tenant 1，且不建任何角色 / 授权行
--    qlzg_org 的 uk_tenant(tenant_id) 意味着**每租户最多一行**，所以「演示机构」
--    与「租户」是 1:1 的。刻意**不**建 system_role_menu / sys_grant 行：
--    阶段 6 用超管跑全链（超管绕过授权），而三个新用户不需要登录。
--    🔴 也不要顺手给 qlzg_org 加一个启动期自动建行 —— QlzgOrgDO 的类注释写了：
--    G-01 / G-03 会把全 NULL 行判成「查不到资质」，恒红的闸会被下一个人连规则一起删掉。
--
-- 四、🔴 幂等：预计算标志变量 + FROM DUAL WHERE @flag = 0，**绝不用 ON DUPLICATE KEY UPDATE**
-- -----------------------------------------------------------------------------
-- 每张表一个独立标志，所以「跑了一半」的状态能被续上，而不是整段跳过。
-- 🔴 **ODKU 在这里是错的，而且错得很难看**：qlzg_subject_index 的
--   uk_subject_attr(subject_id, attr_key) 会让 ODKU 在重跑时把**用户后来在界面上改过的值**
--   打回种子值 —— 那是一次静默的数据回滚，而脚本自己报告「1 行受影响」。
--   qlzg_subject.attrs 同理：重跑必须**完全不动**已存在的标的。
-- 🔴 幂等闸刻意**不带** deleted = 0：这几张表的唯一键
--   （uk_tenant / uk_tenant_user / uk_tenant_project_no / uk_subject_attr / PRIMARY）
--   **都不含 deleted**，所以软删行照样占号。带 deleted = 0 判「不存在」然后 INSERT，
--   会撞 Duplicate entry —— 而报错指向唯一键，不指向「闸写窄了」。
--   唯一的例外是 qlzg_client 与 qlzg_subject（除 PRIMARY 外**没有**唯一键），
--   它们的闸是业务判据（同租户同姓名 / 同项目），带不带 deleted 都可能重复插，
--   所以那两处**加了** deleted = b'0'，取「只认活行」这个更贴合业务的口径。
-- 📌 重跑的正确表现是**每一段都 Rows matched: 0 / 0 rows affected**，自检 5 会照出来。
--
-- 五、🔴 attrs 直接落库绕过了 normalize，所以前置断言必须存在
-- -----------------------------------------------------------------------------
-- 走 Service 的话 QlzgSubjectAttrsProcessor.normalize 会：① 丢掉 schema 里没声明的键；
-- ② 对 required = true 的缺失键抛错；③ 拒收因素键；④ 按 type 归一化取值。
-- 裸 INSERT **一条都不做**。后果不是「库里多一个脏键」这么轻：
--   🔴 一个 schema 里不存在的键留在 attrs 里，会让这个标的**从此在界面上不可编辑**
--   —— normalize 规则③在保存时对未知键抛 SUBJECT_ATTR_INVALID，
--   而评估师看到的是一个与他刚才那一格无关的报错。
-- ⇒ 断言 2a（每个键都被声明为「非因素的标的属性」）与断言 2b（每个 required 键都在场）
--   在 INSERT 之前跑，fail closed。
-- 🔴 断言 2a 同时是「脚本 44 / 45 有没有跑」的检查：那 22 个键没声明时它会响，
--   而不是等到界面上打不开标的才发现。
--
-- 六、🔴 为什么刻意【不】种第九张表 qlzg_material（这是阶段 6 的一笔明确欠账）
-- -----------------------------------------------------------------------------
-- qlzg_material.file_id 是 **bigint NOT NULL** ⇒ 一行资料必须指向一个真的上传文件。
-- 裸 SQL 造不出这个文件（要过 infra_file 与对象存储），所以这张表**不可种**。
-- 而本项目的必备资料清单（qlzg_category.material_checklist，7 项）在
-- is_statutory = 0 且 right_type = 出让 之下**有 6 项必备**：
--   ENTRUST_CONTRACT 评估委托合同 / OWNERSHIP_CERT 不动产权证 / PROMISE_LETTER 委托方承诺函
--   / SURVEY_RECORD 实地查勘记录 / SURVEY_PHOTO 查勘照片（🔴 min_count = **4**）
--   / LAND_GRANT_CONTRACT 土地出让合同（required = "IF_RIGHT_TYPE_EQ_出让"）
--   （AUDIT_REPORT 是 IF_STATUTORY，本项目不必备）
-- ⇒ 一行资料都没有时，R17（BLOCK，enabled = 1）会数出 **6** 项「缺件且未披露」并拦下定稿。
-- 🔴 **阶段 6 必须二选一**（自检 6 会把这笔欠账打出来）：
--   (a) 走 API 上传 **9** 个文件（5 项各 1 份 + 查勘照片 4 份）；
--   (b) 让 S09（评估假设）或 S12（报告使用限制）的正文**逐字**出现这 6 项的
--       item_code 或 name —— QlzgRuleFactLoader.disclosed:1099-1107 判的是**字面包含**，
--       DISCLOSURE_SECTION_CODES = List.of("S09","S12")。
--   ⚠️ (b) 便宜但**不诚实**：一份交付给客户的报告不该写「委托方未提供不动产权证」。
--   所以默认走 (a)，(b) 只是让端到端先跑起来的退路。
-- 🔴 **不要为了让 R17 过而把它 enabled 翻成 0** —— 那是在削弱一条真的 BLOCK 规则。
--
-- 七、🔴 写法上的硬约束
-- -----------------------------------------------------------------------------
-- ① **fail-closed 变量闸**：所有 SET @var = (SELECT ...) 之后立刻断言 IS NOT NULL。
--    一个 NULL 变量传进 INSERT 会得到「插进去一行、外键列是 NULL」，
--    而这些列**都没有外键约束**，所以不会响；下游读它时才发现项目找不到委托人。
-- ② **密码只写 BCrypt 哈希，绝不写明文**。哈希复用仓里已有的那一个
--    （ainb-professional-init.sql 里 user id 1 用的 $2a$04$.vd8nPe...，明文 admin123），
--    于是三个演示用户与 admin 同口令 —— 这是本地演示库，不是生产。
--    🔴 不要在这里生成新哈希：那需要把明文口令写进脚本，而脚本是入库的。
-- ③ 🔴 **id_card_no 与 contact_mobile 一律 NULL**。这两列挂 EncryptTypeHandler
--    （AES，密钥来自 mybatis-plus.encryptor.password），而**EncryptTypeHandler 没有子类**
--    ⇒ 裸 SQL **造不出密文**。写明文的话：库里是明文（违反列的约定）、
--    Java 读出来时解密失败或解出乱码、而导出路径的 DesensitizeUtils 会把它当明文脱敏 ——
--    三处各错一半，没有一处响。写 NULL 是唯一正确的选择，也与决策 3 一致
--    （真实身份证号绝不能进 git 历史）。
-- ④ **刻意不动 qlzg_subject_index 的审计列**：这张表**只有** 10 列，
--    没有 deleted / creator / updater / update_time（脚本 03 的 DDL 就是这样，
--    因为它是投影表、不是业务实体）。写 INSERT 时列清单要照实给 9 个
--    （id 自增），多写一个就是 ERROR 1054。
--    🔴 它的 tenant_id 是 **bigint NOT NULL 且没有默认值**，必须显式给。
-- ⑤ **JSON 字面量的类型要对**：geo_location 的 lng / lat 是**数值**不是字符串
--    （QlzgCaseSaveReqVO:121-127 的形状契约；QlzgCaseDO:163-167 的 SQL 读
--    JSON_EXTRACT(location, '$.lng')）；cert_end_date 是**字符串** "2076-11-10"
--    （DATE 类型的属性在 attrs 里存字符串，投影时 CAST 成 DATE）。
--
-- 🔴 跑法（务必带 --default-character-set=utf8mb4；本机 mysql 客户端默认送 gbk，
--          会把中文变成 mojibake 并可能报 ERROR 1406 Data too long）：
--   mysql --default-character-set=utf8mb4 -h 127.0.0.1 -P 3306 -uroot -p123456 \
--         -D ainb-professional-init \
--         < sql/mysql/update/2026-11-10-qlzg-38-seed-org-project-subject.sql
--
-- 🔴 跑完**建议**重启后端：业务数据本身不需要（qlzg_org / qlzg_project 每次现读），
--   但租户名（system_tenant.name）与用户信息在框架层可能有缓存，
--   而机构名要上封面 —— 重启是最便宜的保险。
--
-- 🔴 执行序（**不是编号序**）：
--   35 → 36 → 37 → 44 → 45 → 46 → 47 → 48 → **38** → 39 → 40 → 41 → 42 → 43
--
-- ⚠️ 本脚本不含 DDL（没有 CREATE / ALTER / DROP TABLE），所以可以整份包进事务 dry-run：
--   把末尾的 COMMIT; 换成 ROLLBACK; 即可。🔴 但 DDL 脚本（45）**不能**这么 dry-run ——
--   ALTER TABLE 隐式提交，塞进事务跑会得到「dry-run 通过了，而库已经被改了」的假证据。
--   CREATE / DROP TEMPORARY TABLE **不**隐式提交，所以本脚本的断言写法是 dry-run 安全的。
-- 🔴 但「dry-run 安全」只对**数据**成立，对**自增计数器**不成立：InnoDB 的 AUTO_INCREMENT
--   **不随事务回滚**。本脚本给三个用户指定了显式 id（9000050101..03），而 InnoDB 在插入
--   「大于当前计数器的显式 id」时会把计数器推到 id+1，于是跑一次 dry-run 就把它**永久**推上去。
--   实测（2026-11-10，跑完 ROLLBACK 之后查）：`system_users` 的 MAX(id) 仍是 **9000050015**
--   （那三行确实没了），而 information_schema.TABLES.AUTO_INCREMENT 已从 9000050016 变成
--   **9000050104**。
--   ⇒ 三点处置：① dry-run 的 after_rollback 那一行只证明「数据未被改动」，**不要**把它读成
--      「库完全没变」；② 这个方向的漂移是**无害**的 —— 计数器已经越过了那三个 id，所以将来
--      走正常路径新建的用户不可能被分配到它们上面（**跑 dry-run 之前**才有这个风险：那时计数器
--      是 9000050016，再建 86 个用户就会撞上 9000050101）；③ 真正要防的是**反方向**——
--      谁要是把这段间隔用完了（例如批量导入几万条用户），本脚本的显式 id 就会与存量行撞主键，
--      而那次是**响的**（ERROR 1062），所以不必为它加闸，但换 id 段时要连 `@tech_id` 一起改，
--      因为脚本 42 的 §1 断言与 §3 的 `reviewed_by` 都读这三个 id。
-- =============================================================================

-- 🔴 必须带 COLLATE：只写 `SET NAMES utf8mb4` 时 collation_connection 落到 MySQL 8 的
--   utf8mb4 默认值 utf8mb4_0900_ai_ci，于是 `SET @client_name = '韩立诚、周敏'` 这种
--   【由字面量得来】的变量也是 0900_ai_ci，而全部 qlzg_* 表是 utf8mb4_unicode_ci。
--   两者都是 IMPLICIT 级，比较时 MySQL 无从取舍 → ERROR 1267 Illegal mix of collations。
--   ⚠️ 直接写 `WHERE client_name = '韩立诚、周敏'` 不会报错（字面量是 COERCIBLE 级，
--      会自己去适配列），所以这个坑只在「先存进变量、再拿去比列」时出现 ——
--      而本脚本的幂等闸与读回全部是那个形状。实测：dry-run 在第 0 节的
--      `client_name = @client_name` 上炸掉。
--   📌 由列读出来的变量（@category_code / @tenant_name_before）自带那一列的 collation，
--      不受这条影响；JSON_TABLE 的列之间互相比较也不受影响。
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

-- -----------------------------------------------------------------------------
-- 变量：一律显式，不靠 LAST_INSERT_ID()（它只对「刚刚那一条 INSERT」有效，
--       而幂等闸会让 INSERT 被跳过，那时 LAST_INSERT_ID() 是上一次的、甚至是别的表的）
-- -----------------------------------------------------------------------------
SET @tenant_id  = 1;
SET @dept_id    = 103;

-- 三个用户：id 显式指定（存量 MAX(id) = 9000050015，这一批从 9000050101 起，留足间隔）
-- ⚠️ 那个 9000050015 是**存量冒烟账号 `qlzge2e`**（昵称「启凌智估端到端账号」，tenant 1，
--    deleted=0，不是本脚本建的）。所以任何按 `username LIKE 'qlzg%'` 数用户的地方都会把它数进去：
--    跑完本脚本是 **4** 行、回滚之后是 **1** 行，都**不是 0**。第 0 节与自检 11.1 因此一律按
--    **显式用户名清单**数，不用 LIKE —— 一条在正确加载上恒红的自检会被下一个人直接删掉。
SET @tech_id       = 9000050101;
SET @appraiser1_id = 9000050102;
SET @appraiser2_id = 9000050103;
-- 🔴 复用 admin 的哈希（明文 admin123），理由见第七节硬约束②
SET @password_hash = '$2a$04$.vd8nPeLwxt6hnSzmAoAyul8BOLX7Cib6QhcxRe30rfvrIPQHH1OG';

-- 品类：从库里读，不写死 id
SET @category_id = (SELECT `id` FROM `qlzg_category`
    WHERE `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND `deleted` = b'0'
    ORDER BY `id` LIMIT 1);
SET @category_code = (SELECT `category_code` FROM `qlzg_category` WHERE `id` = @category_id);

-- 🔴 机构名（system_tenant.name，varchar(30) NOT NULL）：13 个字，放得下
SET @org_full_name = '四川启凌房地产估价有限公司';
SET @tenant_name_before = (SELECT `name` FROM `system_tenant` WHERE `id` = @tenant_id);

-- 统一社会信用代码：18 位，虚构，但**校验位按 GB 32100-2015 真算过**（自检 4 会在库里再算一遍）
--   字符集 0123456789ABCDEFGHJKLMNPQRTUWXY（31 个，刻意不含 I O S V Z）
--   权值 Wi = 3^(i-1) mod 31 → 1,3,9,27,19,26,16,17,20,29,25,13,8,24,10,30,28
--   C18 = 31 − (Σ mod 31)，结果为 31 时取 0
--   本号：Σ = 2729，2729 mod 31 = 1，31 − 1 = 30 → 字符集第 30 位 = 'Y' ✓
--   前 8 位 91510105 = 登记管理部门 9（工商）/ 机构类别 1（企业）/ 行政区划 510105（成都市青羊区）
SET @uscc_charset = '0123456789ABCDEFGHJKLMNPQRTUWXY';
SET @uscc_weights = '[1,3,9,27,19,26,16,17,20,29,25,13,8,24,10,30,28]';
SET @uscc         = '91510105MA7KL2QX3Y';

-- 项目 / 委托人 / 标的的业务标识
SET @client_name   = '韩立诚、周敏';
SET @project_no    = 'PJ202410290001';   -- 与 QlzgNoGenerator 的 "PJ" + yyyyMMdd + 4 位流水同形
SET @project_name  = '成都市郫都区菁蓉镇云溪路18号锦澜雅苑3栋2单元19层1901号住宅房地产抵押价值评估';
SET @subject_addr  = '成都市郫都区菁蓉镇云溪路18号锦澜雅苑3栋2单元19层1901号';
SET @subject_name  = '成都市郫都区菁蓉镇云溪路18号锦澜雅苑3栋2单元19层1901号住宅房地产';
SET @base_date     = DATE('2024-10-29');  -- 价值时点
SET @report_date   = DATE('2025-01-03');  -- 报告日；与价值时点相差 66 天（R12 的 maxDays = 180）

-- 🔴 attrs：42 个键 = param_schema 里 45 个「非因素 SUBJECT_ATTR」减去 3 个本项目用不到的可选键
--   （annual_potential_income / developed_value / restoration_cost，见第三节⑦：**省略不是 null**）
--   🔴 一个 factor_* 键都没有（第三节⑧）
SET @attrs = CAST('{
  "area_type": "BUILDING",
  "building_area": 137.68,
  "usable_area": 113.32,
  "usable_area_ratio": 0.8231,
  "land_area": 42554.50,
  "apportioned_land_area": 11.36,
  "location": "成都市郫都区菁蓉镇云溪路18号锦澜雅苑3栋2单元19层1901号",
  "community_name": "锦澜雅苑",
  "city_code": "510100",
  "district_code": "510117",
  "geo_location": {"lng": 103.887124, "lat": 30.810256},
  "right_type": "出让",
  "usage": "住宅",
  "built_year": 2010,
  "floor_no": 19,
  "total_floor": 28,
  "orientation": "西南",
  "decoration": "简装",
  "observed_condition_rate": 0.8000,
  "cert_no": "川（2024）郫都区不动产权第0088311、0088312号",
  "cert_end_date": "2076-11-10",
  "land_boundary": "据委托人提供《不动产权证书》，估价对象占用土地系分摊土地。估价对象所在项目南临云溪路，东临望川东路，北临围墙，西临望川一路。",
  "occupancy_status": "空置",
  "building_type": "高层住宅楼",
  "building_plan_shape": "呈矩形",
  "unit_count": 3,
  "household_per_unit": "2梯4户",
  "exterior_wall": "外墙砖",
  "community_grade": "中档",
  "floor_plan": "3室2厅1厨2卫，客厅及部分卧室带阳台，带入户门厅",
  "facility_other": "单元门禁",
  "decoration_public_area": "楼梯间地面梯步及平台为水泥砂浆、墙面刷涂料、钢管扶手；电梯间地面釉面砖、墙面为玻化砖、花岗石门套。",
  "decoration_condition_rate": "无",
  "right_holder": "韩立诚、周敏",
  "real_estate_unit_no": "510117100009GB00027F00031001",
  "right_category": "国有建设用地使用权/房屋（构筑物）所有权",
  "right_other_condition": "土地用途：城镇住宅用地；房屋性质：商品房；分摊土地使用权面积：11.36平方米；房屋结构：钢混；专有建筑面积：113.32平方米，分摊建筑面积：24.36平方米；房屋总层数：28层；所在层数：19层；共同共有人：韩立诚，证书号：川（2024）郫都区不动产权第0088311号；周敏，证书号：川（2024）郫都区不动产权第0088312号",
  "cert_remark": "业务号：2024091507F30881",
  "commercial_prosperity": "周边有永辉超市、邻你生活超市、舞东风超市等商业服务设施。",
  "surrounding_communities": "周边有云栖雅苑、澜山印象、锦上华庭、悦城名邸等住宅小区。",
  "mortgage_secured_claim_amount": 0.00,
  "other_priority_claim_amount": 0.00
}' AS JSON);

START TRANSACTION;

-- -----------------------------------------------------------------------------
-- 0. 跑前状态（一眼看出「这是第一次跑」还是「跑了一半」）
-- -----------------------------------------------------------------------------
SELECT
    @tenant_id                                                        AS `租户`,
    @tenant_name_before                                               AS `租户名_跑前`,
    (SELECT COUNT(*) FROM `qlzg_org`            WHERE `tenant_id` = @tenant_id) AS `机构行`,
    (SELECT COUNT(*) FROM `qlzg_org_appraiser`  WHERE `tenant_id` = @tenant_id) AS `执业档案行`,
    (SELECT COUNT(*) FROM `system_users` WHERE `username` IN ('qlzgtech01','qlzgapp01','qlzgapp02')) AS `演示用户`,
    (SELECT COUNT(*) FROM `qlzg_client`  WHERE `tenant_id` = @tenant_id AND `client_name` = @client_name AND `deleted` = b'0') AS `委托人行`,
    (SELECT COUNT(*) FROM `qlzg_project` WHERE `tenant_id` = @tenant_id AND `project_no` = @project_no) AS `项目行`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`)                        AS `属性投影行_全库`,
    JSON_LENGTH((SELECT `param_schema` FROM `qlzg_category` WHERE `id` = @category_id)) AS `品类词汇项数`,
    IF(@tenant_name_before = '启凌智搭', '待改', '已改过或不是原值')   AS `租户名处置`,
    '38_跑前状态'                                                     AS `自检`;

-- -----------------------------------------------------------------------------
-- 1. 前置断言（fail closed：任一不成立 → ERROR 1048 中止，事务回滚，库一点没动）
-- -----------------------------------------------------------------------------

-- 1.1 品类必须存在（@category_code 要用来填 qlzg_subject_index.category_code，那一列 NOT NULL）
CREATE TEMPORARY TABLE `_assert_38_category` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_category`
VALUES (IF(@category_id IS NOT NULL AND @category_code IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_category`;

-- 1.2 租户与部门必须存在（owner_dept_id 是数据权限的过滤列，指向不存在的部门 = 项目看不见）
CREATE TEMPORARY TABLE `_assert_38_tenant_dept` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_tenant_dept`
VALUES
    (IF((SELECT COUNT(*) FROM `system_tenant` WHERE `id` = @tenant_id AND `deleted` = b'0') = 1, 1, NULL)),
    (IF((SELECT COUNT(*) FROM `system_dept`   WHERE `id` = @dept_id AND `tenant_id` = @tenant_id AND `deleted` = b'0') = 1, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_tenant_dept`;

-- 1.3 attrs 必须是一个合法的 JSON 对象
--     🔴 这一条要在 1.4 / 1.5 之前：@attrs 为 NULL 时那两条的 COUNT(*) 都是 0，
--        而「0 个不合法的键」会被读成通过 —— fail open。
CREATE TEMPORARY TABLE `_assert_38_attrs_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_attrs_shape`
VALUES (IF(@attrs IS NOT NULL AND JSON_TYPE(@attrs) = 'OBJECT' AND JSON_LENGTH(@attrs) > 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_attrs_shape`;

-- 1.4 🔴 attrs 里每一个键都必须在 param_schema 里被声明成「非因素的标的属性」
--     失效形状（第五节）：一个未声明的键留在 attrs 里 → 这个标的从此在界面上不可编辑，
--     而报错指向 normalize、不指向本脚本。
--     🔴 它同时是「脚本 44 / 45 跑没跑」的检查。
CREATE TEMPORARY TABLE `_assert_38_attrs_keys_declared` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_attrs_keys_declared`
SELECT IF(COUNT(*) = 0, 1, NULL)
FROM JSON_TABLE(JSON_KEYS(@attrs), '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) `ak`
WHERE NOT EXISTS (
    SELECT 1
    FROM `qlzg_category` `c`
    CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
        `item_key`     VARCHAR(64) PATH '$.key',
        `item_scope`   VARCHAR(32) PATH '$.scope',
        `factor_group` VARCHAR(64) PATH '$.factor_group')) `jt`
    WHERE `c`.`id` = @category_id
      AND `jt`.`item_key`   = `ak`.`k`
      AND `jt`.`item_scope` = 'SUBJECT_ATTR'
      AND (`jt`.`factor_group` IS NULL OR `jt`.`factor_group` = ''));
DROP TEMPORARY TABLE `_assert_38_attrs_keys_declared`;

-- 1.5 🔴 param_schema 里每一个「required = true 的非因素标的属性」都必须在 attrs 里在场
--     用 CHAR(8) 读 $.required 而不是 BOOLEAN：BOOLEAN 分不清 false 与「缺键」，
--     而缺键在这一列的语义是 true（QlzgParamSchemaItem.mustBePresent()）。
--     🔴 这一条是 fail-closed 的另一半：漏填一个必填键，走 Service 会当场抛错，
--        裸 INSERT 则静默落库，等到界面上打开这个标的才炸。
CREATE TEMPORARY TABLE `_assert_38_required_attrs_present` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_required_attrs_present`
SELECT IF(COUNT(*) = 0, 1, NULL)
FROM `qlzg_category` `c`
CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
    `item_key`     VARCHAR(64) PATH '$.key',
    `item_scope`   VARCHAR(32) PATH '$.scope',
    `req`          CHAR(8)     PATH '$.required',
    `factor_group` VARCHAR(64) PATH '$.factor_group')) `jt`
WHERE `c`.`id` = @category_id
  AND `jt`.`item_scope` = 'SUBJECT_ATTR'
  AND (`jt`.`req` = 'true' OR `jt`.`req` IS NULL)
  AND (`jt`.`factor_group` IS NULL OR `jt`.`factor_group` = '')
  AND NOT JSON_CONTAINS_PATH(@attrs, 'one', CONCAT('$."', `jt`.`item_key`, '"'));
DROP TEMPORARY TABLE `_assert_38_required_attrs_present`;

-- 1.6 🔴 attrs 里不许有任何 factor_* 键（断言 1.4 靠 factor_group 判，这一条靠键名判；
--     两条互补 —— 1.4 对「schema 里 factor_group 被写漏」是聋的）
CREATE TEMPORARY TABLE `_assert_38_no_factor_keys` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_no_factor_keys`
SELECT IF(COUNT(*) = 0, 1, NULL)
FROM JSON_TABLE(JSON_KEYS(@attrs), '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) `ak`
WHERE `ak`.`k` LIKE 'factor\_%';
DROP TEMPORARY TABLE `_assert_38_no_factor_keys`;

-- 1.7 统一社会信用代码：字符集全合法 + 校验位算对（自检 4 会把过程打出来）
SET @uscc_wsum = (
    SELECT SUM(`jt`.`w` * (LOCATE(SUBSTRING(@uscc, `jt`.`n`, 1), @uscc_charset) - 1))
    FROM JSON_TABLE(@uscc_weights, '$[*]' COLUMNS (
        `n` FOR ORDINALITY,
        `w` INT PATH '$')) `jt`);
SET @uscc_check_char = SUBSTRING(@uscc_charset, MOD(31 - MOD(@uscc_wsum, 31), 31) + 1, 1);

CREATE TEMPORARY TABLE `_assert_38_uscc` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_uscc`
VALUES (IF(@uscc REGEXP '^[0-9ABCDEFGHJKLMNPQRTUWXY]{18}$'
           AND @uscc_wsum IS NOT NULL
           AND SUBSTRING(@uscc, 18, 1) = @uscc_check_char, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_uscc`;

-- 1.8 机构名放得下 system_tenant.name（varchar(30) NOT NULL）
--     🔴 超长的表现是 ERROR 1406，而它会在事务**中段**才炸 —— 提前断言更好排查
CREATE TEMPORARY TABLE `_assert_38_org_name_fits` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_org_name_fits`
VALUES (IF(CHAR_LENGTH(@org_full_name) <= 30, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_org_name_fits`;

-- -----------------------------------------------------------------------------
-- 2. 幂等闸：逐表预计算，跑一半的状态能被续上
-- -----------------------------------------------------------------------------
SET @u_tech_existed = (SELECT COUNT(*) FROM `system_users`
    WHERE `id` = @tech_id OR `username` = 'qlzgtech01');
SET @u_app1_existed = (SELECT COUNT(*) FROM `system_users`
    WHERE `id` = @appraiser1_id OR `username` = 'qlzgapp01');
SET @u_app2_existed = (SELECT COUNT(*) FROM `system_users`
    WHERE `id` = @appraiser2_id OR `username` = 'qlzgapp02');
-- 🔴 system_users.idx_username 是【非唯一】索引，所以闸必须同时看 id 与 username
SET @org_existed        = (SELECT COUNT(*) FROM `qlzg_org` WHERE `tenant_id` = @tenant_id);
SET @appraiser_existed  = (SELECT COUNT(*) FROM `qlzg_org_appraiser` WHERE `tenant_id` = @tenant_id);

-- -----------------------------------------------------------------------------
-- 3. system_tenant：机构全称上封面 / 页眉的唯一落点（第一节）
-- -----------------------------------------------------------------------------
-- 🔴 WHERE 里带 name = '启凌智搭' 是幂等闸：第二次跑 Rows matched: 0。
--    它也保证「这一句只改那一个原值」—— 若有人已经把租户名改成了别的，
--    本句不会覆盖它（那种情况下要人工判，脚本不该替他判）。
-- 📌 原值记录在这里，便于手工还原：UPDATE system_tenant SET name = '启凌智搭' WHERE id = 1;
-- 🔴 **不要去改 sql/mysql/ainb-professional-init.sql**：那是全量 dump，改它等于
--    让下一个导库的人拿到一个与已跑增量脚本不一致的基线。
UPDATE `system_tenant`
SET `name` = @org_full_name, `updater` = '1'
WHERE `id` = @tenant_id AND `name` = '启凌智搭' AND `deleted` = b'0';

-- -----------------------------------------------------------------------------
-- 4. system_users ×3：1 名技术负责人（脚本 42 的 reviewed_by）+ 2 名注册估价师
-- -----------------------------------------------------------------------------
-- 🔴 技术负责人的 username 必须【逐字】是 qlzgtech01：脚本 42 的 §1 用
--    SELECT id FROM system_users WHERE username = 'qlzgtech01' 取 reviewed_by，
--    并断言它 **不是 1**（D-1：reviewed_by = 1 会让档案读作「系统自己审了自己」）。
-- 🔴 刻意**不**建任何角色 / 授权行：阶段 6 用超管跑全链，这三个用户不需要登录。
--    真要登录，去「系统管理 → 用户」页给他们挂角色 —— 那条路会同时写
--    system_user_role 与审计列，而手写 INSERT 只写一半。

INSERT INTO `system_users`
    (`id`, `username`, `password`, `nickname`, `remark`, `dept_id`, `post_ids`,
     `email`, `mobile`, `sex`, `avatar`, `status`, `login_ip`, `login_date`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @tech_id, 'qlzgtech01', @password_hash, '章亦然',
       '演示数据（脚本 38）：技术负责人，审定平台话术副本', @dept_id, NULL,
       NULL, NULL, 1, NULL, 0, NULL, NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE @u_tech_existed = 0;

INSERT INTO `system_users`
    (`id`, `username`, `password`, `nickname`, `remark`, `dept_id`, `post_ids`,
     `email`, `mobile`, `sex`, `avatar`, `status`, `login_ip`, `login_date`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @appraiser1_id, 'qlzgapp01', @password_hash, '沈知远',
       '演示数据（脚本 38）：注册房地产估价师，本项目第一署名人', @dept_id, NULL,
       NULL, NULL, 1, NULL, 0, NULL, NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE @u_app1_existed = 0;

INSERT INTO `system_users`
    (`id`, `username`, `password`, `nickname`, `remark`, `dept_id`, `post_ids`,
     `email`, `mobile`, `sex`, `avatar`, `status`, `login_ip`, `login_date`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @appraiser2_id, 'qlzgapp02', @password_hash, '苏婉宁',
       '演示数据（脚本 38）：注册房地产估价师，本项目第二署名人', @dept_id, NULL,
       NULL, NULL, 2, NULL, 0, NULL, NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE @u_app2_existed = 0;

-- 🔴 读回真实 id（不靠 LAST_INSERT_ID()，理由见变量段）
SET @tech_id       = (SELECT `id` FROM `system_users` WHERE `username` = 'qlzgtech01' ORDER BY `id` LIMIT 1);
SET @appraiser1_id = (SELECT `id` FROM `system_users` WHERE `username` = 'qlzgapp01'  ORDER BY `id` LIMIT 1);
SET @appraiser2_id = (SELECT `id` FROM `system_users` WHERE `username` = 'qlzgapp02'  ORDER BY `id` LIMIT 1);

CREATE TEMPORARY TABLE `_assert_38_users_exist` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_users_exist`
VALUES
    (IF(@tech_id       IS NOT NULL AND @tech_id       <> 1, 1, NULL)),
    (IF(@appraiser1_id IS NOT NULL AND @appraiser1_id <> 1, 1, NULL)),
    (IF(@appraiser2_id IS NOT NULL AND @appraiser2_id <> 1, 1, NULL)),
    (IF(@appraiser1_id <> @appraiser2_id, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_users_exist`;

-- -----------------------------------------------------------------------------
-- 5. qlzg_org：演示机构（uk_tenant(tenant_id)，每租户最多一行）
-- -----------------------------------------------------------------------------
-- 🔴 刻意 NULL 的列：securities_filing_*（is_securities_business = 0）、
--    logo_file_id / seal_file_id（签章归 I30）、style_profile / default_params（归 I5 配置页）、
--    report_no_pattern（第三节④）。
-- 🔴 G-01 / G-03 读的是 qualification_no / qualification_level / qualification_valid_until，
--    所以这三列**必须有值** —— 全 NULL 行会被判成「查不到资质」，那是恒红的闸。
INSERT INTO `qlzg_org`
    (`legal_person`, `unified_social_credit_code`, `address`,
     `qualification_no`, `qualification_level`, `qualification_valid_until`,
     `securities_filing_no`, `securities_filing_date`, `securities_filing_scope`,
     `logo_file_id`, `seal_file_id`, `style_profile`, `default_params`, `report_no_pattern`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT '顾承宇', @uscc, '四川省成都市青羊区金沙遗址路18号3栋2单元5层501号',
       '川建房估备字〔2023〕0188号', '一级', DATE('2027-03-31'),
       NULL, NULL, NULL,
       NULL, NULL, NULL, NULL, NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE @org_existed = 0;

SET @org_id = (SELECT `id` FROM `qlzg_org` WHERE `tenant_id` = @tenant_id ORDER BY `id` LIMIT 1);

CREATE TEMPORARY TABLE `_assert_38_org_exists` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_org_exists`
VALUES (IF(@org_id IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_org_exists`;

-- -----------------------------------------------------------------------------
-- 6. qlzg_org_appraiser ×2：两名注册估价师（uk_tenant_user(tenant_id, user_id)）
-- -----------------------------------------------------------------------------
-- 🔴 can_sign_statutory = 0，理由见第三节①（公式在两处冻结，本脚本是第一个写入方）。
-- 🔴 cert_no 是**虚构**注册号；参照件里那两个真实注册号绝不能出现在这里。
-- 🔴 cert_valid_until 都晚于 report_date（2025-01-03），所以 I30 解封 R13 之后它会通过。
-- ⚠️ review_level 全仓**零读方**（只有 QlzgWaiveScopeEnum:118 与 QlzgReviewModeService:36
--    两处注释提到它），填 1 只是为了给列一个合法值，不代表任何行为。
-- 📌 技术负责人（qlzgtech01）**刻意没有**执业档案行：他只审定话术、不在报告上署名，
--    而署名集合来自 qlzg_project.appraiser_user_ids（那个字段的 javadoc：
--    「用 List 不用 Set：列表顺序就是报告署名的顺序」），不是这张表。

INSERT INTO `qlzg_org_appraiser`
    (`user_id`, `org_id`, `cert_type`, `cert_no`, `cert_valid_until`,
     `cert_file_id`, `signature_file_id`, `specialties`,
     `can_sign_statutory`, `review_level`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @appraiser1_id, @org_id, 'REAL_ESTATE_APPRAISER', '5120150088', DATE('2029-06-30'),
       NULL, NULL, CAST('["房地产"]' AS JSON),
       0, 1,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE @appraiser_existed = 0
  AND NOT EXISTS (SELECT 1 FROM `qlzg_org_appraiser`
                  WHERE `tenant_id` = @tenant_id AND `user_id` = @appraiser1_id);

INSERT INTO `qlzg_org_appraiser`
    (`user_id`, `org_id`, `cert_type`, `cert_no`, `cert_valid_until`,
     `cert_file_id`, `signature_file_id`, `specialties`,
     `can_sign_statutory`, `review_level`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @appraiser2_id, @org_id, 'REAL_ESTATE_APPRAISER', '5120180216', DATE('2030-09-30'),
       NULL, NULL, CAST('["房地产","土地"]' AS JSON),
       0, 1,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE @appraiser_existed = 0
  AND NOT EXISTS (SELECT 1 FROM `qlzg_org_appraiser`
                  WHERE `tenant_id` = @tenant_id AND `user_id` = @appraiser2_id);

CREATE TEMPORARY TABLE `_assert_38_appraisers_exist` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_appraisers_exist`
VALUES (IF((SELECT COUNT(*) FROM `qlzg_org_appraiser`
            WHERE `tenant_id` = @tenant_id AND `deleted` = b'0'
              AND `user_id` IN (@appraiser1_id, @appraiser2_id)) = 2, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_appraisers_exist`;

-- -----------------------------------------------------------------------------
-- 7. qlzg_client：委托人（除 PRIMARY 外**没有**唯一键，闸走业务判据）
-- -----------------------------------------------------------------------------
-- 🔴 id_card_no / contact_mobile 一律 NULL，理由见第七节硬约束③（EncryptTypeHandler
--    没有子类，裸 SQL 造不出密文）。
-- 🔴 参照件里**委托人 == 权利人**（同一对夫妻），所以 client_name 与 attrs.right_holder
--    是同一个串。这不是巧合也不是复制粘贴：QlzgReportTableAssembler:867-872 的
--    「产权人」取 attrs.right_holder 而**不**取 client.getClientName()，
--    两者同源时那一格与 S01 的委托人读起来一致，正好复现参照件。
--    ⚠️ 但**不要**因此把装配器改成读 client_name —— 那会在「委托人是银行、
--    权利人是业主」的项目上印出一份会说谎的报告，而它照样能定稿。
-- 📌 is_report_user = 1：委托人是报告使用人（抵押评估里委托方即产权人，成立）。
INSERT INTO `qlzg_client`
    (`client_name`, `client_type`, `unified_social_credit_code`,
     `id_card_no`, `contact_name`, `contact_mobile`, `address`,
     `is_report_user`, `remark`, `ext_json`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @client_name, 'PERSON', NULL,
       NULL, '韩立诚', NULL, @subject_addr,
       1, '演示数据（脚本 38）：委托人与权利人为同一对夫妻，均虚构', NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE (SELECT COUNT(*) FROM `qlzg_client`
                 WHERE `tenant_id` = @tenant_id AND `client_name` = @client_name AND `deleted` = b'0') = 0;

SET @client_id = (SELECT `id` FROM `qlzg_client`
    WHERE `tenant_id` = @tenant_id AND `client_name` = @client_name AND `deleted` = b'0'
    ORDER BY `id` LIMIT 1);

CREATE TEMPORARY TABLE `_assert_38_client_exists` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_client_exists`
VALUES (IF(@client_id IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_client_exists`;

-- -----------------------------------------------------------------------------
-- 8. qlzg_project：项目（uk_tenant_project_no(tenant_id, project_no)）
-- -----------------------------------------------------------------------------
-- 🔴 value_type 写**码** 'MARKET_VALUE' 不是中文（纠正 33）：那 6 个码的权威清单
--    只在前端 ainb-ui-admin-vue3/src/views/qlzg/constants.ts 的 VALUE_TYPE_OPTIONS 里
--    （MARKET_VALUE / INVESTMENT_VALUE / VALUE_IN_USE / LIQUIDATION_VALUE /
--    RESIDUAL_VALUE / MARKET_RENT），后端**没有** QlzgValueTypeEnum。
--    ⚠️ 全仓**没有** MORTGAGE_VALUE 这个码 —— 抵押价值是**算出来的**
--    （市场价值 − 已抵押担保债权 − 其他法定优先受偿款），不是选出来的。
-- 🔴 purpose = 'MORTGAGE' 是**评估目的**（PURPOSE_OPTIONS）。
--    ⚠️ 别与 qlzg_case.purpose 搞混：那一列存的是**中文房屋用途**（住宅），
--    两个字段同名不同义（constants.ts:528-533），这是脚本 40 的一个坑。
-- 🔴 appraiser_user_ids 的顺序**就是**署名顺序，两名（D-2：APPRAISER_MIN_COUNT = 2，
--    法第 27 条的法定常量，刻意不进 expr_params）。
--    validateAndDedupAppraisers:427-439 是「先剔 null 再判长度」，
--    所以两个 id 都必须是真存在的用户 —— 断言 4 已经验过。
-- 📌 fee_amount 留 NULL：它只出现在项目台账的导出列（QlzgProjectController:134
--    「评估收费」），**不上报告**，所以缺它不会让任何一张表印【缺值】。
INSERT INTO `qlzg_project`
    (`project_no`, `project_name`, `client_id`, `category_code`,
     `purpose`, `value_type`, `base_date`, `report_date`,
     `is_statutory`, `is_securities_business`, `is_state_owned`,
     `contract_file_id`, `fee_amount`, `owner_dept_id`, `owner_user_id`,
     `appraiser_user_ids`, `status`,
     `void_reason`, `voided_at`, `voided_by`,
     `procedure_limited`, `procedure_limit_reason`, `review_mode`, `ext_json`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @project_no, @project_name, @client_id, @category_code,
       'MORTGAGE', 'MARKET_VALUE', @base_date, @report_date,
       0, 0, 0,
       NULL, NULL, @dept_id, 1,
       CAST(CONCAT('[', @appraiser1_id, ',', @appraiser2_id, ']') AS JSON), 'INIT',
       NULL, NULL, NULL,
       0, NULL, 'ENFORCE', NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE (SELECT COUNT(*) FROM `qlzg_project`
                 WHERE `tenant_id` = @tenant_id AND `project_no` = @project_no) = 0;

SET @project_id = (SELECT `id` FROM `qlzg_project`
    WHERE `tenant_id` = @tenant_id AND `project_no` = @project_no
    ORDER BY `id` LIMIT 1);

CREATE TEMPORARY TABLE `_assert_38_project_exists` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_project_exists`
VALUES
    (IF(@project_id IS NOT NULL, 1, NULL)),
    (IF(@project_id IS NULL OR (SELECT `client_id` FROM `qlzg_project` WHERE `id` = @project_id) = @client_id, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_project_exists`;

-- -----------------------------------------------------------------------------
-- 9. qlzg_subject：标的（除 PRIMARY 外**没有**唯一键，闸走 project_id）
-- -----------------------------------------------------------------------------
-- 🔴 attrs 是第五节那两条断言验过的那一份；**一个 factor_* 键都没有**。
-- 📌 book_value / ownership_file_ids 留 NULL：账面价值在参照件里没有，
--    而权属文件走 qlzg_material（第六节，不可种）。
INSERT INTO `qlzg_subject`
    (`project_id`, `subject_name`, `subject_type`, `attrs`,
     `ownership_file_ids`, `book_value`, `sort`, `ext_json`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT @project_id, @subject_name, 'REAL_ESTATE', @attrs,
       NULL, NULL, 0, NULL,
       '1', NOW(), '1', NOW(), b'0', @tenant_id
FROM DUAL WHERE (SELECT COUNT(*) FROM `qlzg_subject`
                 WHERE `project_id` = @project_id AND `deleted` = b'0') = 0;

SET @subject_id = (SELECT `id` FROM `qlzg_subject`
    WHERE `project_id` = @project_id AND `deleted` = b'0' ORDER BY `sort` ASC, `id` ASC LIMIT 1);

CREATE TEMPORARY TABLE `_assert_38_subject_exists` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_38_subject_exists`
VALUES (IF(@subject_id IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_38_subject_exists`;

-- -----------------------------------------------------------------------------
-- 10. qlzg_subject_index：17 行属性投影（uk_subject_attr(subject_id, attr_key)）
-- -----------------------------------------------------------------------------
-- 🔴 投影哪些键**由品类词汇表决定，不在这里写死**：
--    JSON_TABLE 扫 param_schema，取 scope = SUBJECT_ATTR、indexed = true、
--    且**没有** factor_group 的项 —— 实测正好 **17** 项：
--      attr_value_str（STRING / ENUM）10 项：area_type, location, community_name,
--        city_code, district_code, right_type, usage, orientation, decoration, cert_no
--      attr_value_num（DECIMAL / INT） 6 项：building_area, usable_area, land_area,
--        built_year, floor_no, total_floor
--      attr_value_date（DATE）         1 项：cert_end_date
-- 🔴 **绝不**投影 53 个 factor_*：它们 indexed = false，而真投影了会让
--    召回第 1-3 层的硬过滤读到因素值（那三层的 field 是 district_code / usage / right_type）。
-- 🔴 这张表只有 **10** 列，没有 deleted / creator / updater / update_time；
--    tenant_id 是 NOT NULL 且**没有默认值**，必须显式给（第七节硬约束④）。
-- 🔴 幂等闸是 subject_id 级：重跑时**完全不动**已存在的行。
--    这里的语义是「投影跟 attrs 走」，而 attrs 可能已被人在界面上改过 ——
--    用 ODKU 会把改动打回种子值（第四节）。
-- ⚠️ JSON_CONTAINS_PATH 那一句是第二道闸：attrs 里没有这个键时**不插行**
--    （插一行三个值全 NULL 会让辖区阶梯读到「有这个属性但值是 NULL」，
--     与「没有这个属性」在 QlzgParamLookup 里是两种不同处置）。
INSERT INTO `qlzg_subject_index`
    (`subject_id`, `project_id`, `category_code`, `attr_key`,
     `attr_value_str`, `attr_value_num`, `attr_value_date`, `tenant_id`, `create_time`)
SELECT @subject_id, @project_id, `c`.`category_code`, `jt`.`item_key`,
       CASE WHEN `jt`.`item_type` IN ('STRING','ENUM')
            THEN JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, CONCAT('$."', `jt`.`item_key`, '"'))) END,
       CASE WHEN `jt`.`item_type` IN ('DECIMAL','INT')
            THEN CAST(JSON_EXTRACT(`s`.`attrs`, CONCAT('$."', `jt`.`item_key`, '"')) AS DECIMAL(24,8)) END,
       CASE WHEN `jt`.`item_type` = 'DATE'
            THEN CAST(JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, CONCAT('$."', `jt`.`item_key`, '"'))) AS DATE) END,
       @tenant_id, NOW()
FROM `qlzg_category` `c`
JOIN `qlzg_subject` `s` ON `s`.`id` = @subject_id
CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
    `item_key`     VARCHAR(64) PATH '$.key',
    `item_scope`   VARCHAR(32) PATH '$.scope',
    `item_type`    VARCHAR(16) PATH '$.type',
    `idx`          CHAR(8)     PATH '$.indexed',
    `factor_group` VARCHAR(64) PATH '$.factor_group')) `jt`
WHERE `c`.`id` = @category_id
  AND `jt`.`item_scope` = 'SUBJECT_ATTR'
  AND `jt`.`idx` = 'true'
  AND (`jt`.`factor_group` IS NULL OR `jt`.`factor_group` = '')
  AND JSON_CONTAINS_PATH(`s`.`attrs`, 'one', CONCAT('$."', `jt`.`item_key`, '"'))
  AND (SELECT COUNT(*) FROM `qlzg_subject_index` WHERE `subject_id` = @subject_id) = 0;

-- =============================================================================
-- 11. 自检
-- =============================================================================

-- 11.1 八张表 / 一处 UPDATE 的实际形状
SELECT
    (SELECT `name` FROM `system_tenant` WHERE `id` = @tenant_id)      AS `租户名_跑后`,
    (SELECT COUNT(*) FROM `system_users` WHERE `id` IN (@tech_id, @appraiser1_id, @appraiser2_id)) AS `用户行`,
    (SELECT COUNT(*) FROM `qlzg_org` WHERE `tenant_id` = @tenant_id AND `deleted` = b'0')           AS `机构行`,
    (SELECT COUNT(*) FROM `qlzg_org_appraiser` WHERE `tenant_id` = @tenant_id AND `deleted` = b'0') AS `执业档案行`,
    (SELECT COUNT(*) FROM `qlzg_client`
      WHERE `tenant_id` = @tenant_id AND `client_name` = @client_name AND `deleted` = b'0')          AS `委托人行`,
    (SELECT COUNT(*) FROM `qlzg_project`
      WHERE `tenant_id` = @tenant_id AND `project_no` = @project_no AND `deleted` = b'0')            AS `项目行`,
    (SELECT COUNT(*) FROM `qlzg_subject` WHERE `project_id` = @project_id AND `deleted` = b'0')     AS `标的行`,
    (SELECT COUNT(*) FROM `qlzg_subject_index` WHERE `subject_id` = @subject_id)                    AS `投影行`,
    '38_自检1_形状'                                                                                 AS `自检`;
-- 期望：租户名_跑后 = 四川启凌房地产估价有限公司；用户行 3；机构行 1；执业档案行 2；
--       委托人行 1；项目行 1；标的行 1；投影行 **17**
-- 🔴 投影行不是 17 的话，先查 param_schema 有没有跑过脚本 36 / 44 / 45 / 46 / 48
--    （断言 1.4 / 1.5 会先响，但那只验 attrs 侧、不验投影侧）。
-- 🔴 **委托人行 / 项目行两列【必须】按自然键收窄，不要「简化」成只按 tenant_id 数。**
--    本机这两张表里已经有存量冒烟数据（实测 2026-11-10：tenant 1 下 deleted=0 的
--    qlzg_client **7** 行、qlzg_project **12** 行，全部集中在 tenant 1），
--    所以按租户数的话这条自检在**正确加载**上就是 8 / 13 —— 恒红。
--    而一个恒红的自检会被下一个人直接删掉，连同它守的那八张表一起（风险表 #35）。
--    收窄之后它答的正是该答的问题：「本脚本要种的那一行落地了吗」，与第 0 节
--    跑前的 0 / 0 一一对应。🔴 这一条是 dry-run 跑出来才发现的，不是设计时想到的。
--    📌 其余六列不用收窄，因为它们本来就已经是自然键或唯一键口径：
--       机构行受 uk_tenant 约束（每租户至多 1 行）、执业档案行只有本脚本会写、
--       标的行按 project_id、投影行按 subject_id、用户行按三个显式 id、租户名按 id。

-- 11.2 attrs 与投影：可见分母 + 三个计数
--     🔴「期望 0 行」单独是**不可证**的（扫不到东西时也是 0 行，风险表 #35），
--     所以每一条都带上分母。
SELECT
    (SELECT COUNT(*) FROM JSON_TABLE(JSON_KEYS(@attrs), '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) `x`) AS `attrs_键数_分母`,
    (SELECT COUNT(*) FROM `qlzg_category` `c`
     CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
         `item_scope` VARCHAR(32) PATH '$.scope', `factor_group` VARCHAR(64) PATH '$.factor_group')) `jt`
     WHERE `c`.`id` = @category_id AND `jt`.`item_scope` = 'SUBJECT_ATTR'
       AND (`jt`.`factor_group` IS NULL OR `jt`.`factor_group` = ''))                                    AS `非因素属性项_分母`,
    (SELECT COUNT(*) FROM `qlzg_category` `c`
     CROSS JOIN JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
         `item_scope` VARCHAR(32) PATH '$.scope', `idx` CHAR(8) PATH '$.indexed',
         `factor_group` VARCHAR(64) PATH '$.factor_group')) `jt`
     WHERE `c`.`id` = @category_id AND `jt`.`item_scope` = 'SUBJECT_ATTR' AND `jt`.`idx` = 'true'
       AND (`jt`.`factor_group` IS NULL OR `jt`.`factor_group` = ''))                                    AS `应投影项_分母`,
    (SELECT COUNT(*) FROM `qlzg_subject_index`
     WHERE `subject_id` = @subject_id
       AND `attr_value_str` IS NULL AND `attr_value_num` IS NULL AND `attr_value_date` IS NULL)          AS `三个值全空的投影行`,
    '38_自检2_词汇表'                                                                                    AS `自检`;
-- 期望：attrs_键数_分母 = **42**；非因素属性项_分母 = **45**（差 3 个本项目用不到的可选键，第三节⑦）；
--       应投影项_分母 = **17**；三个值全空的投影行 = **0**
-- 🔴 最后一列为 0 才说明 17 个类型都落在三个 CASE 之一里；
--    若品类将来加了一个 indexed = true 而 type 是 GEO 的属性，那一行会三个值全 NULL，
--    这里就会响 —— 那是想要的（投影表里一行全 NULL 等于「有这个属性但没值」，
--    与「没有这个属性」在辖区阶梯里处置不同）。

-- 11.3 投影按目标列分组（10 / 6 / 1）
SELECT
    CASE WHEN `attr_value_str`  IS NOT NULL THEN 'attr_value_str'
         WHEN `attr_value_num`  IS NOT NULL THEN 'attr_value_num'
         WHEN `attr_value_date` IS NOT NULL THEN 'attr_value_date'
         ELSE '全空' END                AS `目标列`,
    COUNT(*)                            AS `行数`,
    GROUP_CONCAT(`attr_key` ORDER BY `attr_key` SEPARATOR ', ') AS `键`
FROM `qlzg_subject_index`
WHERE `subject_id` = @subject_id
GROUP BY 1 ORDER BY 1;
-- 期望：attr_value_date 1 行（cert_end_date）；attr_value_num 6 行；attr_value_str 10 行；**没有「全空」**

-- 11.4 统一社会信用代码校验位（把过程打出来，不要只信「断言过了」）
SELECT
    @uscc                                            AS `代码`,
    CHAR_LENGTH(@uscc)                               AS `长度`,
    @uscc_wsum                                       AS `加权和`,
    MOD(@uscc_wsum, 31)                              AS `余数`,
    MOD(31 - MOD(@uscc_wsum, 31), 31)                AS `校验位序号`,
    @uscc_check_char                                 AS `算出的第18位`,
    SUBSTRING(@uscc, 18, 1)                          AS `实际第18位`,
    IF(SUBSTRING(@uscc, 18, 1) = @uscc_check_char, '一致', '不一致') AS `判定`,
    '38_自检4_USCC'                                  AS `自检`;
-- 期望：长度 18；加权和 2729；余数 1；校验位序号 30；算出的与实际的都是 'Y'；判定「一致」

-- 11.5 幂等：各闸的值 + 一处「重跑应当全 0」的说明
SELECT
    @u_tech_existed AS `技术负责人_跑前`, @u_app1_existed AS `估价师1_跑前`,
    @u_app2_existed AS `估价师2_跑前`,   @org_existed AS `机构_跑前`,
    @appraiser_existed AS `执业档案_跑前`,
    '重跑本脚本时这些闸都应为 1（非 0），于是每一段 INSERT 都是 0 rows affected' AS `说明`,
    '38_自检5_幂等'                                                                        AS `自检`;
-- 🔴 重跑的正确表现：§3 的 UPDATE `Rows matched: 0`；八段 INSERT 全是 `0 rows affected`；
--    自检 1 的八个数字**逐字不变**。若任何一个数字变了，说明幂等闸写窄了 ——
--    去第四节重读「闸刻意不带 deleted = 0」那一段。

-- 11.6 🔴 冗余列自证：can_sign_statutory 必须与公式一致（本脚本是它的第一个写入方）
SELECT
    `oa`.`user_id`                                     AS `用户id`,
    (SELECT `nickname` FROM `system_users` WHERE `id` = `oa`.`user_id`) AS `姓名`,
    `oa`.`cert_type`                                   AS `证书类型`,
    `oa`.`cert_no`                                     AS `注册号`,
    `oa`.`cert_valid_until`                            AS `有效期至`,
    `oa`.`can_sign_statutory`                          AS `可署法定_库里的值`,
    IF(`oa`.`cert_type` = 'APPRAISER' AND `oa`.`cert_valid_until` > CURDATE(), 1, 0) AS `按公式应为`,
    IF(`oa`.`cert_valid_until` > @report_date, '报告日时有效', '报告日时已过期')     AS `对报告日`,
    `oa`.`review_level`                                AS `审核级别_零读方`
FROM `qlzg_org_appraiser` `oa`
WHERE `oa`.`tenant_id` = @tenant_id AND `oa`.`deleted` = b'0'
ORDER BY `oa`.`user_id`;
-- 期望：2 行；「可署法定_库里的值」与「按公式应为」**都是 0**；「对报告日」都是「报告日时有效」
-- 🔴 两列不一致 = 风险表 #39（冗余列与源列分叉，G-02 与 R13 各读一半、都过）。
--    本脚本按公式算，所以永远一致；这一条自检是给**将来改这段的人**留的绊线。

-- 11.7 🔴 决策 3 自证：身份证与手机号必须是 NULL（不是脱敏串、不是明文）
SELECT
    `cl`.`client_name`                                  AS `委托人`,
    `cl`.`client_type`                                  AS `类型`,
    `cl`.`id_card_no`                                   AS `身份证_应为NULL`,
    `cl`.`contact_mobile`                               AS `手机号_应为NULL`,
    IF(`cl`.`id_card_no` IS NULL AND `cl`.`contact_mobile` IS NULL, '合规', '违规') AS `判定`,
    (SELECT COUNT(*) FROM `qlzg_client` WHERE `id_card_no` IS NOT NULL OR `contact_mobile` IS NOT NULL) AS `全库有值的行`
FROM `qlzg_client` `cl`
WHERE `cl`.`id` = @client_id;
-- 期望：判定「合规」
-- ⚠️ 最后一列**可能非 0**：qlzg_client 存量 10 行是此前的冒烟数据，本脚本不管它们。
--    它列出来是为了让「本脚本没往里塞明文」这件事有个可见的分母。

-- 11.8 🔴 阶段 6 的欠账：R17 会数出几项缺件（第六节）
SELECT
    `jt`.`item_code`                                    AS `资料项码`,
    `jt`.`item_name`                                    AS `名称`,
    `jt`.`req`                                          AS `required_原值`,
    `jt`.`min_count`                                    AS `最少份数`,
    CASE `jt`.`req`
        WHEN 'true'                  THEN '必备'
        WHEN 'false'                 THEN '不必备'
        WHEN 'IF_STATUTORY'          THEN IF((SELECT `is_statutory` FROM `qlzg_project` WHERE `id` = @project_id) = 1, '必备', '不必备')
        WHEN 'IF_RIGHT_TYPE_EQ_出让' THEN IF(JSON_UNQUOTE(JSON_EXTRACT((SELECT `attrs` FROM `qlzg_subject` WHERE `id` = @subject_id), '$.right_type')) = '出让', '必备', '不必备')
        ELSE CONCAT('未识别的条件：', `jt`.`req`)
    END                                                 AS `本项目`,
    (SELECT COUNT(*) FROM `qlzg_material` WHERE `project_id` = @project_id AND `deleted` = b'0') AS `已上传资料行`
FROM `qlzg_category` `c`
CROSS JOIN JSON_TABLE(`c`.`material_checklist`, '$[*]' COLUMNS (
    `item_code` VARCHAR(64)  PATH '$.item_code',
    `item_name` VARCHAR(128) PATH '$.name',
    `req`       VARCHAR(64)  PATH '$.required',
    `min_count` INT          PATH '$.min_count')) `jt`
WHERE `c`.`id` = @category_id
ORDER BY `jt`.`item_code`;
-- 期望：**6 项「必备」**（ENTRUST_CONTRACT / OWNERSHIP_CERT / PROMISE_LETTER / SURVEY_RECORD
--       / SURVEY_PHOTO（min_count = 4）/ LAND_GRANT_CONTRACT），AUDIT_REPORT「不必备」，
--       已上传资料行 = 0
-- 🔴 这就是 R17（BLOCK，enabled = 1）在阶段 6 会拦下定稿的原因：
--    缺件 6 项、每项都未在 S09 / S12 披露 ⇒ 要么上传 **9** 个文件
--    （5 项各 1 份 + 查勘照片 4 份），要么让 S09 / S12 的正文逐字出现这 6 个码或名称。
--    ⚠️ 上面那个 CASE 是**本自检的简化复刻**，真判据在 QlzgChecklistEvaluator:117-126
--    （FIELD_EQ 按「任一标的命中即必备」）。品类若加了新的条件种类，这里会印
--    「未识别的条件：…」—— 那是提示要回来补这个 CASE，不是数据错了。

-- 11.9 🔴 脚本 42 的两个前置（与 42 的 §1 断言同形，提前照出来）
SET @s42_tech_id = (SELECT `id` FROM `system_users` WHERE `username` = 'qlzgtech01' AND `deleted` = b'0' LIMIT 1);
SELECT
    (SELECT `tenant_id` FROM `qlzg_org` WHERE `deleted` = b'0' ORDER BY `id` LIMIT 1) AS `42_演示租户`,
    @s42_tech_id                                                                       AS `42_技术负责人`,
    CASE
        WHEN @s42_tech_id IS NULL THEN '查不到该用户，42 的 §3 会整段跳过'
        WHEN @s42_tech_id = 1     THEN '是超管 1，42 会中止'
        ELSE '不是超管，合规'
    END                                                                                AS `42_reviewed_by_判定`,
    '38_自检9_脚本42前置'                                                               AS `自检`;
-- 期望：42_演示租户 = 1；42_技术负责人 = 9000050101；判定「不是超管，合规」
-- 🔴 两个都非 NULL 时 42 的 §3 会复制**全部**平台话术（82 行）给演示机构；
--    只有一个非 NULL 时 42 抛 ERROR 1048（它管这种状态叫「脚本 38 跑了一半」）。

COMMIT;
