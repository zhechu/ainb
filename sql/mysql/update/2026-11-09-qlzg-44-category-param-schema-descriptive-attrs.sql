-- =============================================================================
-- 脚本 44：住宅抵押品类的 param_schema 补 20 个描述性标的属性项
--
-- 归属：启凌智估「可交付报告」这一轮的阶段 3（C-4b-4 成文接线）的**词汇表**那一半。
--       另一半是 QlzgReportComposeServiceImpl 里「行标签 → 取值来源」那张映射表 ——
--       两者是同一份契约的两面，所以本脚本先落地，把键名钉死。
--       参照件：C:\code\xpy\技术报告.doc 的 tech.txt:59-78（土地实物）、
--               :87-115（建筑物实物）、:127-144（房屋登记）、:165-203（区位状况）。
--
-- 🔴 跑法：mysql --default-character-set=utf8mb4 < 本文件
--          本机客户端不带这个参数时默认送 gbk，中文 label 会变成 mojibake 而不报错。
-- 🔴 跑完必须重启后端：QlzgCategoryService 的 schema 解析结果缓在进程内。
-- 🔴 执行顺序：**必须在脚本 36 之后**。本脚本一律追加在数组末尾（纪律 1），
--          而 36 也是追加；谁先跑谁就在前面。自检 4 会把顺序验出来。
--
-- -----------------------------------------------------------------------------
-- 一、这个脚本在补什么
-- -----------------------------------------------------------------------------
-- C-4 给报告模板加了 14 张表，其中**四张描述表**是「一行一个属性」的两列竖表：
--
--   land_physical_table      7 行  （QlzgReportTableColumns.LAND_PHYSICAL_ROWS）
--   building_physical_table 23 行  （BUILDING_PHYSICAL_ROWS）
--   house_register_table    12 行  （HOUSE_REGISTER_ROWS）
--   location_desc_table     11 行  （LOCATION_DESC_ROWS）
--
-- 逐格拿这四份行标签去比库里已有的 param_schema（脚本 06 的 42 项 + 脚本 16 +
-- 脚本 36 的 54 项 = 96 项），**真缺 20 个**。其余 33 行都由已有键覆盖，分两种：
--
--   · 落在 attrs 里的既有 SUBJECT_ATTR 项：坐落 / 建成年份 / 所在楼层 / 总层数 /
--     不动产权证号 / 权利性质 / 土地面积 / 建筑面积 / 观察法成新率 / 证载终止日期
--   · 落在 qlzg_case_adjustment 里的因素项（脚本 36）：建筑结构 / 空间布局 / 层高 /
--     维护保养 / 物业管理水平 / 临街状况 / 共有情况 / 土地形状 / 开发程度 / 地形地势 /
--     土壤地质 / 规划条件 / 土地使用权管制 / 室内装修标准 / 方位 / 距重要场所距离 /
--     道路状况 / 出入交通工具 / 交通管制 / 停车方便程度 / 基础设施状况 /
--     公共服务设施 / 自然环境 / 人文环境 / 景观 / 土地用途 / 房屋用途，
--     以及「设施设备」那一行要拼的 上、下水 / 电源 / 燃气 / 智能网络 / 光纤、宽带 / 电梯
--
-- 🔴 **数「缺几个」时最容易犯的错，是拿 indexed=true 的那 16 个键当基准去比。**
--    那样会把脚本 36 已经补上的 53 个描述性因素项再数一遍缺失 —— 第一版就是这么
--    数出 42 个的。基准必须是**库里全部 96 项**，而不是「能进投影的那一批」。
--
-- 20 个新键按它们要填的那张表分四组：
--
--   土地实物状况表（2）：land_boundary 四至、apportioned_land_area 分摊土地使用权面积
--   建筑物实物状况表（11）：occupancy_status 利用现状、building_type 建筑类型、
--       building_plan_shape 楼房平面形状、unit_count 总单元数、
--       household_per_unit 单元户数、exterior_wall 外墙、community_grade 小区定位、
--       floor_plan 平面布置、facility_other 其他设施设备、
--       decoration_public_area 公共通道装修、decoration_condition_rate 装修成新率
--   房屋登记状况表（5）：right_holder 权利人、real_estate_unit_no 不动产单元号、
--       right_category 权利类型、right_other_condition 权利其他状况、cert_remark 附记
--   区位状况描述表（2）：commercial_prosperity 商业繁华度、
--       surrounding_communities 周边同类住宅小区
--
-- 🔴 **刻意没为这几样各开一个键**（参照件里它们不是独立属性）：
--   · 「开间进深 / 内墙 / 顶棚 / 门窗 / 楼地面」—— tech.txt:107-114 把它们全写在
--     **一个**「室内装修」格子里当散文，所以由 factor_interior_decoration 覆盖。
--   · 「分摊建筑面积 24.36」—— 它只出现在「权利其他状况」那一格散文里
--     （tech.txt:138-143 把分摊土地面积 / 房屋结构 / 专有面积 / 分摊面积 / 总层数 /
--     所在层数 / 共有人及其证书号全塞在一格），所以由 right_other_condition 覆盖。
--   · 「户型结构」—— 参照件给的是「平层」，与因素项 factor_spatial_layout（空间布局）
--     是同一件事，不另开键。
--
-- -----------------------------------------------------------------------------
-- 二、五条写法纪律（每一条都对应一个「全程 200、无异常」的失效形状）
-- -----------------------------------------------------------------------------
-- 纪律 1：**只能追加在数组末尾，不能插在中间。**
--   用 JSON_MERGE_PRESERVE（与脚本 16 / 36 同一个手法），不用 JSON_ARRAY_APPEND ——
--   后者要写死下标，而下标会随每次追加漂移。
--   🔴 这一条管的是**界面上的字段顺序**，不是归档指纹。原来这里写的是「插在中间会让
--   存量档案的 input_snapshot 指纹全漂移」，那句话**是错的**，而且错在两处，
--   两处都是实测出来的（2026-11-09）：
--   ① 键序**根本活不过一次存库**。MySQL 的 json 列会重排对象键（按键长再按字节），
--      normalize 按 schema 序装配的那个 LinkedHashMap 写进 attrs 列、再读出来时
--      就已经不是那个序了（QlzgCalcEngineServiceImpl 类注释 L50-56 记着这件事）。
--   ② 就算活过来了，**指纹也不读它**。装配上下文时三个 Map 一律
--      ordered(...) 按 key 重排（同文件 :234 / :238 / :635-649），
--      为的正是「指纹只由内容决定，与它被序列化过几次无关」。
--   ⇒ 所以 param_schema 的数组序**碰不到指纹**，插在中间不会让任何一份存量档案失效。
--   🔴 它真正的下游是**两处界面**，而两处都按数组序渲染：
--      · 标的编辑表单：前端 subjectAttrSchemaOf 保序，SubjectForm.vue 照着它 1:1 长格子；
--      · 标的详情页：QlzgSubjectController#buildAttrViews:347 第一趟遍历的就是 schema。
--   插在中间 = 这个品类的**每一个**标的，表单与详情页的属性顺序都重排一次。
--   评估师昨天在第七格填的东西今天跑到第二十三格去了 —— 全程 200、无异常，
--   而它是「同一份数据在两个页面上顺序不同」这一类问题的源头。
--   追加在末尾则只多出 20 行在最后一屏，既有格子的位置一个不动。
--
-- 纪律 2：**20 项一律 required=false。**
--   normalize 对「必填项没填」抛 SUBJECT_ATTR_INVALID。存量标的一个都没有这 20 项，
--   所以任何一条 required=true 都会让**每一次保存存量标的**失败 ——
--   而失败点离这个脚本有十万八千里，报错里也只有键名没有来历。
--   🔴 这一条与「描述表在纸上是必填的」不矛盾：纸上那一格缺值会渲成【缺值】，
--   被数进 qlzg_report.value_missing_count，定稿那道 REPORT_VALUE_MISSING 闸拦得住，
--   而且**与复核档位无关**。拦在成文那一关比拦在录标的那一关准：
--   一份不做抵押的报告本来就不需要「附记」。
--
-- 纪律 3：**20 项一律 indexed=false。**
--   两条理由，第二条是本脚本挖出来的：
--   ① 它们不参与案例召回与评分（召回的六层里没有一层读它们），进投影只是白占
--      qlzg_subject_index 的行；
--   ② 🔴 **normalizeString 的长度闸只在 projectsIntoIndex() 为真时才拦**
--      （QlzgSubjectAttrsProcessor:367，上限 ATTR_VALUE_STR_MAX_LENGTH = 255）。
--      而这 20 项里有 **9 项的值是多句散文**（四至 / 平面布置 / 公共通道装修 /
--      权利其他状况 / 商业繁华度 / 周边同类住宅小区 …），参照件那一格最长的一条
--      有 200 多个字。标了 indexed=true 的话，这些值会在保存标的时炸出
--      「长度 N 超过投影列 …」—— 而正确的修法不是缩短客户要的那段话，
--      是把 indexed 改回 false。
--
-- 纪律 4：**一律不写 factor_group / factor_sort / chain_param_key。**
--   这 20 项是**表格单元格的数据**，不是修正因素。写了 factor_group 会让
--   QlzgCategoryServiceImpl#validateFactorItem 的三条自检对它们生效
--   （于是必须再补 chain_param_key 与 factor_sort，否则整个品类 CATEGORY_SCHEMA_INVALID），
--   而更要紧的是**聚合器会把它们收进 C_k** —— 那是凭空多出来的修正项：
--   合计 Σc_f − (n_k − 1)×100 里多一项就少扣一个 100，评估值偏约 1%，
--   连乘积仍在 R34 的 [0.6, 1.6] 之内，报告照出、全程无异常。
--   🔴 反过来也不要给它们写 ref_table_code：那一列只对因素项有意义
--      （「这个 102 是照哪张表定的」），描述属性没有系数。
--
-- 纪律 5：🔴 **一律不进 section_schema 的 field_keys。**
--   S03-1 / S03-2 / S03-3 三个子节各自只声明**一个** *_desc 散文键（脚本 35 已定）。
--   两条理由，第二条也是本脚本挖出来的：
--   ① 进了 field_keys，QlzgPlatformTemplateFactory#writeSection 就会在正文里多印
--      20 行「标签：{{键}}」—— 那正是决策 1（正文只印中文序号 + 值）要消灭的形状，
--      而模板里也因此会出现 {{land_boundary}} 这种占位符，与「这四张表整体渲染」
--      的设计对打：同一个值在纸上出现两次（一次在表里、一次在正文的标签行里）。
--   ② 🔴 **R23 只比「一节声明的 field_key 的渲染值」与 attrs**，
--      它遍历的是那一节的 map、不是 attrs（QlzgSectionFactExtractor#subjectMismatchCount:445
--      的 for 走的是 s03.entrySet()）。所以**不进 field_keys 就等于不参与 R23**。
--      这一条在这里是**好事**：这 20 项里有 5 项的值是权证原文（含证书号、业务号、
--      共有人及其证书号），而 sameValue 只去空白、不做同义归一 ——
--      把它们塞进 S03 的 field_keys，等于让一处注定比不上的字面比对变成一条 BLOCK，
--      而报错文案指向 S03 正文，评估师怎么改都不对（纠正 17 那个陷阱的同一形状）。
--   ✅ 已核实这 20 项有真的录入通路，不是只加了一份词汇表：
--      ainb-ui-admin-vue3/src/views/qlzg/subject/SubjectForm.vue:456 的属性区由
--      subjectAttrSchemaOf(category) → attrSchema.ts 驱动，取值 / 回填 / 提交全走它
--      （那是后端 QlzgSubjectAttrsProcessor 的前端镜像）。脚本一灌，表单就长出这 20 格。
--
-- -----------------------------------------------------------------------------
-- 三、🔴 一处留给 C-4b-4 定死的取舍：同一件事在两个地方各存一份
-- -----------------------------------------------------------------------------
-- 四张描述表里有 **8 件事**同时有两个来源 —— 一个是 attrs 里的 SUBJECT_ATTR 项，
-- 一个是脚本 36 的因素项（对象自身那一列存在 qlzg_case_adjustment 里 case_id = 0 的行）：
--
--   纸上那一行        attrs 侧                    因素侧（case_adjustment）
--   ----------------  --------------------------  ------------------------------
--   建成年代          built_year                  factor_built_year
--   朝向              orientation(ENUM 东/南/…)   factor_orientation
--   所在楼层/总楼层   floor_no / total_floor      factor_floor_no / factor_total_floor_no
--   建筑面积          building_area               factor_building_area_grade
--   坐落              location                    factor_situated_at
--   用途              usage(ENUM 住宅/商业/…)     factor_house_usage / factor_land_usage
--   室内装修          decoration(ENUM 毛坯/…)     factor_interior_decoration
--   建筑成新率        observed_condition_rate     factor_condition_grade
--
-- 两个来源是**两个录入界面**（标的表单 vs 因素明细页），所以它们**可以不一致**，
-- 而不一致时纸上是看得见的：建筑物实物状况表印「建成年代 2010年」，
-- 同一份报告的因素比较表印「建成时间 | 2014 | …」。全程 200、无异常、无日志。
-- ⇒ C-4b-4 必须写死一条：**描述表一律读 attrs，因素比较表一律读 case_adjustment。**
--    判据是「这张表在说什么」—— 描述表陈述标的的登记与查勘事实，attrs 是它的
--    权威记录（R23 比的也是它）；因素表的对象列存在的理由是**给系数当依据**，
--    它是比较记录。让两张表各读一侧，不一致就变成一个**可见**的矛盾，
--    而不是被某一侧静默掩盖。
-- 🔴 但「可见」不等于「有人抓」：要不要为这 8 件事加一条一致性规则（R56），
--    留到阶段 5 判 —— 判据是端到端跑通后这 8 对值在演示数据里是否真的会分叉。
--
-- -----------------------------------------------------------------------------
-- 四、刻意**不**写的键
-- -----------------------------------------------------------------------------
-- · options：一律不用 ENUM。用 ENUM 就得给非空 options（parseParamSchema 第 7 条自检），
--   而这 20 项里有 9 项是自由散文，另外那些短值（「高层住宅楼」「中档」「2梯4户」
--   「外墙砖」）的合法取值是**机构的判断口径**，不是这个脚本能定的清单 ——
--   写死一份 options 等于让「小区定位」只能是这四个词，而下一个项目就填不进去。
--   📌 对照：库里已有的 usage / orientation / decoration 是 ENUM，那是脚本 06 定的，
--      且它们**要进投影参与召回**（indexed=true），需要一个受控词表才能比。
--      这 20 项一个都不参与召回。
-- · range：一律不写。apportioned_land_area 与它的同族 land_area 保持一致
--   （land_area 也没有 range）；面积区间的依据是辖区的宗地实测分布，本仓没有那份数据，
--   编一个 min/max 等于让一条校验建立在假依据上（与「不造种子参数」同一条纪律）。
-- · scale / rounding：只给 apportioned_land_area 写了 scale=2 / HALF_UP，
--   照抄 building_area 与 land_area。其余 19 项不是数值。
--   🔴 不写 scale 的话 QlzgReportValueFormatter 会按 field_kind 兜一个默认小数位，
--      而这一格不是报告字段（没有 field_kind），兜底走的是哪一支取决于调用方传的 kind ——
--      同一个值在两张表里可以给出 11.4 与 11.36 两种写法。声明了就只有一种。
-- · clause_ref / bound_rules：MVP 没有对应到条款与规则码的描述属性，留空。
-- · field_kind：那是 REPORT_FIELD scope 的键，SUBJECT_ATTR 项写了也没有消费方。
--
-- -----------------------------------------------------------------------------
-- 五、幂等
-- -----------------------------------------------------------------------------
-- 每条 UPDATE 都带 JSON_SEARCH(param_schema,'one','<本组第一个 key>',NULL,'$[*].key') IS NULL。
-- 🔴 JSON_SEARCH 的第 4 个参数是 escape_char（用不上但必须占位），第 5 个才是路径。
-- 重跑是**空操作**，不是插第二份 —— 插重复键会被 parseParamSchema 的第 2 条自检
-- （key 唯一）拦成 CATEGORY_SCHEMA_INVALID，而那是**整个品类不可用**，
-- 不是一条报错信息。
-- ⚠️ 因此这四条 UPDATE 是**四个独立的闸**：只跑成功一半（例如中途断连）时重跑，
--    已追加的那几组会被各自的闸挡住，没追加的照常补上，不会插重。
--
-- 注：文件名日期（11-09）与脚本 35 / 36 / 42 同一天，编号 44 排在 43（复核规则）之后，
--     但**执行序不跟编号走**：本脚本必须在 36 之后、与 43 无先后关系。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. 土地实物状况表缺的 2 项
--    🔴 apportioned_land_area 与既有的 land_area **不是一回事**，两个数差四个数量级：
--       参照件 tech.txt:135 写「共用宗地面积42554.50平方米」（= land_area），
--       :138 又写「分摊土地使用权面积：11.36平方米」（= 本项）。
--       QlzgReportTableColumns.LAND_PHYSICAL_ROWS 那一行的标签刻意取技术报告的
--       「使用权面积(㎡)」而不是结果报告的「面积」，就是为了不让读者去猜是哪一个。
--       🔴 所以这一项同时喂两张表的两个不同形状：land_physical_table 那一格印这个数
--       （**不印参照件那句混着权利性质与用途的散文** —— 那正是列名要消灭的歧义），
--       subject_result_table 的「分摊土地使用权面积(㎡)」那一格也印它。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'land_boundary', 'label', '四至', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_MATERIAL'),
  JSON_OBJECT('key', 'apportioned_land_area', 'label', '分摊土地使用权面积', 'type', 'DECIMAL',
              'unit', '㎡', 'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'scale', 2, 'rounding', 'HALF_UP',
              'default_strategy', 'FROM_MATERIAL')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'land_boundary', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 2. 建筑物实物状况表缺的 11 项（参照件 tech.txt:87-115 那 23 行里的 11 行）
--    🔴 decoration_condition_rate 是 **STRING 不是 DECIMAL**：参照件那一格的值是「无」
--       （tech.txt:115「装修成新率：无」）。「没有装修所以没有成新率」是一个合法答案，
--       而 DECIMAL 存不下它 —— 存 null 的话纸上那一格会渲成【缺值】，
--       读作「评估师忘了填」，与「如实说明这一项不适用」是两件事。
--    🔴 unit_count 是这 20 项里**唯一**的 INT：参照件给的是「3」，
--       而同组的 household_per_unit 是「2梯4户」（文本），两者不要统一类型。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'occupancy_status', 'label', '利用现状', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'building_type', 'label', '建筑类型', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'building_plan_shape', 'label', '楼房平面形状', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'unit_count', 'label', '总单元数', 'type', 'INT', 'unit', '个',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'household_per_unit', 'label', '单元户数', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'exterior_wall', 'label', '外墙', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'community_grade', 'label', '小区定位', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'floor_plan', 'label', '平面布置', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'facility_other', 'label', '其他设施设备', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'decoration_public_area', 'label', '公共通道装修', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY'),
  JSON_OBJECT('key', 'decoration_condition_rate', 'label', '装修成新率', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_SURVEY')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'occupancy_status', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 3. 房屋登记状况表缺的 5 项（参照件 tech.txt:127-144 那 12 行里的 5 行）
--    🔴 这一组逐字照《不动产权证书》的记载事项，而那张表的作用是**让读者拿权证逐项核对**，
--       所以键名与标签都跟着权证走，不跟着本仓已有的近似键走：
--       · right_category 权利类型（「国有建设用地使用权/房屋（构筑物）所有权」）
--         与既有 right_type 权利性质（「出让/商品房」）是权证上**两个不同的栏**，
--         两个键都要有，标签也不能合并 —— 合并了读者就拿不到权证上那一栏的原文。
--       · real_estate_unit_no 不动产单元号（28 位）与既有 cert_no 不动产权证号同理。
--       · right_other_condition 是**一格散文**（权证把分摊土地面积 / 房屋结构 /
--         专有建筑面积 / 分摊建筑面积 / 总层数 / 所在层数 / 共有人及其证书号全塞在这一栏），
--         所以它必须是 STRING 且 indexed=false（纪律 3 的第②条）。
--    ⚠️ 这一组的值是权证原文，含证号与共有人姓名 —— 种子数据（脚本 38）必须虚构化，
--       真实姓名与真实证号绝不入库。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'right_holder', 'label', '权利人', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_MATERIAL'),
  JSON_OBJECT('key', 'real_estate_unit_no', 'label', '不动产单元号', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_MATERIAL'),
  JSON_OBJECT('key', 'right_category', 'label', '权利类型', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_MATERIAL'),
  JSON_OBJECT('key', 'right_other_condition', 'label', '权利其他状况', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_MATERIAL'),
  JSON_OBJECT('key', 'cert_remark', 'label', '附记', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'FROM_MATERIAL')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'right_holder', NULL, '$[*].key') IS NULL;

-- -----------------------------------------------------------------------------
-- 4. 区位状况描述表缺的 2 项（参照件 tech.txt:165-203 那 11 行里的 2 行）
--    其余 9 行全部落在脚本 36 的区位因素项上（坐落及方位 / 与相关场所的距离 /
--    道路等级及路网条件 / 公共交通及对内交通状况 / 交通管制情况 / 停车方便程度 /
--    城市基础设施状况 / 公共服务设施 / 周围环境和景观）。
--    🔴 这两项 default_strategy 用 PROMPT_USER 而不是 FROM_SURVEY：
--       参照件那两格写的是「周边有永辉超市、邻你生活超市…」与
--       「周边有龙湖弗莱明戈、青铜时代…」—— 那是**周边**的清单，
--       不是站在标的里查勘能看到的东西，评估师得自己去查。
--       而「查勘所见」与「案头调研」在溯源上是两种依据，
--       R25/R31 判的正是「这一格有没有出处」，标错了会让一条 WARN 恒不命中。
-- -----------------------------------------------------------------------------
UPDATE qlzg_category
SET param_schema = JSON_MERGE_PRESERVE(param_schema, JSON_ARRAY(
  JSON_OBJECT('key', 'commercial_prosperity', 'label', '商业繁华度', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER'),
  JSON_OBJECT('key', 'surrounding_communities', 'label', '周边同类住宅小区', 'type', 'STRING',
              'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
              'default_strategy', 'PROMPT_USER')
))
WHERE category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND JSON_SEARCH(param_schema, 'one', 'commercial_prosperity', NULL, '$[*].key') IS NULL;

-- =============================================================================
-- 5. 自检（六条都要肉眼看结果；本脚本只能证明**文件**是对的，证明不了**库**是对的）
--    🔴 用 JSON_TABLE 而不是下标枚举（与脚本 36 自检同一个手法）。
-- =============================================================================

-- 自检 1：项数 96 → 116，而**因素项数、required 计数、indexed 计数三个都不变**。
--         期望 116 / 53 / 16 / 17
--         🔴 后三个数不变才是这条自检的重点：它们证明纪律 2（一律 required=false）、
--            纪律 3（一律 indexed=false）、纪律 4（一律不是因素项）真的落地了。
--            而这三条**在 Java 侧一条都不响** —— parseParamSchema 只校「写了 factor_group
--            就必须有 chain_param_key 与 factor_sort」，压根不写 factor_group 的项
--            它一条都不校；required 与 indexed 更是合法取值。
--            所以「多标了一个 required=true」的表现是几个月后某人保存标的时报
--            SUBJECT_ATTR_INVALID，而那时没人会想起这个脚本。
SELECT JSON_LENGTH(c.param_schema)                                                    AS total_items,
       (SELECT COUNT(*) FROM JSON_TABLE(c.param_schema, '$[*]'
              COLUMNS (fg VARCHAR(32) PATH '$.factor_group')) t WHERE t.fg IS NOT NULL) AS factor_items,
       (SELECT COUNT(*) FROM JSON_TABLE(c.param_schema, '$[*]'
              COLUMNS (rq BOOLEAN PATH '$.required')) t WHERE t.rq)                    AS required_true,
       (SELECT COUNT(*) FROM JSON_TABLE(c.param_schema, '$[*]'
              COLUMNS (ix BOOLEAN PATH '$.indexed')) t WHERE t.ix)                     AS indexed_true
FROM qlzg_category c
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 2：20 项全部到位，且类型 / scope / 三个「一律」都对。期望 20 行。
--         🔴 factor_group / chain_param_key / factor_sort 三列**必须全是 NULL**（纪律 4）。
--            这一条是本脚本最贵的失效形状：写了 factor_group 而没写 chain_param_key，
--            启动时抛 CATEGORY_SCHEMA_INVALID（整个品类不可用，还算响的）；
--            三个都写全了，聚合器就把它收进 C_k —— **评估值偏约 1% 且全程无异常**，
--            而那是要归档 30 年的数。
SELECT jt.item_key, jt.label, jt.type, jt.scope, jt.required, jt.indexed,
       jt.factor_group, jt.chain_param_key, jt.factor_sort, jt.default_strategy
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key        VARCHAR(64) PATH '$.key',
       label           VARCHAR(64) PATH '$.label',
       type            VARCHAR(16) PATH '$.type',
       scope           VARCHAR(32) PATH '$.scope',
       required        BOOLEAN     PATH '$.required',
       indexed         BOOLEAN     PATH '$.indexed',
       factor_group    VARCHAR(32) PATH '$.factor_group',
       chain_param_key VARCHAR(32) PATH '$.chain_param_key',
       factor_sort     INT         PATH '$.factor_sort',
       default_strategy VARCHAR(32) PATH '$.default_strategy'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.item_key IN (
    'land_boundary', 'apportioned_land_area',
    'occupancy_status', 'building_type', 'building_plan_shape', 'unit_count',
    'household_per_unit', 'exterior_wall', 'community_grade', 'floor_plan',
    'facility_other', 'decoration_public_area', 'decoration_condition_rate',
    'right_holder', 'real_estate_unit_no', 'right_category', 'right_other_condition',
    'cert_remark', 'commercial_prosperity', 'surrounding_communities')
ORDER BY FIELD(jt.item_key,
    'land_boundary', 'apportioned_land_area',
    'occupancy_status', 'building_type', 'building_plan_shape', 'unit_count',
    'household_per_unit', 'exterior_wall', 'community_grade', 'floor_plan',
    'facility_other', 'decoration_public_area', 'decoration_condition_rate',
    'right_holder', 'real_estate_unit_no', 'right_category', 'right_other_condition',
    'cert_remark', 'commercial_prosperity', 'surrounding_communities');

-- 自检 3：重复键与重复 label。
--         🔴 重复键：期望 **0 行**。它会被 parseParamSchema 第 2 条自检拦成
--            CATEGORY_SCHEMA_INVALID（整个品类不可用），所以它是响的，这条只是提前看一眼。
--         🔴 重复 label：期望 **4 行，且每一行 involves_a_new_key = 0**。
--            这 4 行不是本脚本引入的，是脚本 36 的既成事实，也就是本脚本「三、」那节
--            记的 8 组重复事实里的 4 组：坐落 / 建筑面积 / 总层数 / 朝向 各有一对
--            「标的属性键 + factor_* 孪生键」。同一个事实有两个录入口是**设计**，
--            不是缺陷 —— 判据是 involves_a_new_key：只要有一行 > 0，
--            就说明本脚本的 20 个 label 撞上了库里已有的名字，那才是红的。
--            ⚠️ 别把这 4 行「修掉」：删 factor_* 那一侧会拆掉因素表，
--               删标的属性那一侧会让 8 组重复事实少掉一半的对照面。
--            📌 这一条原先写的是「期望 0 行」，是**错的**（dry-run 实测就是 4 行）。
--               而它当初担心的那个失效形状 ——「两个属性在标的表单上显示成同一个名字，
--               评估师填了上面那格、下面那格空着」—— 已经在同一天从根上关掉了：
--               因素项**不再进标的表单**（前端 subjectAttrSchemaOf 按 factorGroup 过滤），
--               且后端 QlzgSubjectAttrsProcessor#normalize 对非空的因素值一律报
--               SUBJECT_ATTR_INVALID（存进 attrs 会进归档指纹，却不被聚合器读到）。
--               所以这 4 组重复 label 今天落在**两个不同的界面**上，不会同屏出现。
SELECT jt.label AS duplicate_label, COUNT(*) AS n,
       GROUP_CONCAT(jt.item_key ORDER BY jt.item_key) AS keys_sharing_it,
       SUM(jt.item_key IN (
         'land_boundary', 'apportioned_land_area',
         'occupancy_status', 'building_type', 'building_plan_shape', 'unit_count',
         'household_per_unit', 'exterior_wall', 'community_grade', 'floor_plan',
         'facility_other', 'decoration_public_area', 'decoration_condition_rate',
         'right_holder', 'real_estate_unit_no', 'right_category', 'right_other_condition',
         'cert_remark', 'commercial_prosperity', 'surrounding_communities'
       )) AS involves_a_new_key
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key',
       label    VARCHAR(64) PATH '$.label'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
GROUP BY jt.label
HAVING COUNT(*) > 1;

SELECT jt.item_key AS duplicate_key, COUNT(*) AS n
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key VARCHAR(64) PATH '$.key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
GROUP BY jt.item_key
HAVING COUNT(*) > 1;

-- 自检 3 附：上面那几组重复 label 各自是什么（信息性，不判红）。
--            🔴 刻意**不写死**那 4 个 label，而是从上一条的结果现推：
--               写死的话脚本 36 改了因素项、这条就变成一份过期的清单，
--               而它读起来仍然像「已经核对过了」。
--            期望形状：每个 label 两行，一行 factor_group 为 NULL（标的属性）、
--            一行非 NULL（因素项）—— 也就是「同一个事实的两个录入口」。
WITH dup_labels AS (
  SELECT jt.label
  FROM qlzg_category c,
       JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
         label VARCHAR(64) PATH '$.label'
       )) jt
  WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  GROUP BY jt.label
  HAVING COUNT(*) > 1
)
SELECT jt.label, jt.item_key, jt.scope, jt.factor_group, jt.chain_param_key
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       item_key        VARCHAR(64) PATH '$.key',
       label           VARCHAR(64) PATH '$.label',
       scope           VARCHAR(32) PATH '$.scope',
       factor_group    VARCHAR(32) PATH '$.factor_group',
       chain_param_key VARCHAR(32) PATH '$.chain_param_key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.label IN (SELECT label FROM dup_labels)
ORDER BY jt.label, jt.item_key;

-- 自检 4：🔴 **20 项确实追加在数组末尾，且顺序与本脚本声明的一致**（纪律 1）。
--         期望 last_20_keys 逐字等于下面这一串（359 个字符，GROUP_CONCAT 的默认
--         上限 group_concat_max_len = 1024，装得下）：
--   land_boundary,apportioned_land_area,occupancy_status,building_type,building_plan_shape,unit_count,household_per_unit,exterior_wall,community_grade,floor_plan,facility_other,decoration_public_area,decoration_condition_rate,right_holder,real_estate_unit_no,right_category,right_other_condition,cert_remark,commercial_prosperity,surrounding_communities
--         🔴 这一条不是「顺便看一眼」，它是纪律 1 唯一的机器化防线。
--            ⚠️ 它守的**不是**归档指纹 —— 纪律 1 原来那段理由（「插在中间会让存量档案
--            的 input_snapshot 指纹全漂移」）已被实测推翻，见纪律 1 就地更正的 ①②：
--            MySQL 的 json 列会重排对象键，且装配上下文时 ordered(...) 还按 key 排一次，
--            所以 param_schema 的数组序**碰不到**指纹。别照着旧理由去查引擎确定性。
--            它真正守的是**界面上的字段顺序**：标的编辑表单与标的详情页都按数组序渲染
--            （前端 subjectAttrSchemaOf 保序；QlzgSubjectController#buildAttrViews:347
--            第一趟遍历的就是 schema）。插在中间不会报错、不会影响本次渲染，
--            只会让这个品类的每一个标的的属性顺序重排一次 ——
--            评估师昨天在第七格填的东西今天跑到第二十三格，全程 200、无异常。
--         ⚠️ 用 JSON_LENGTH(...) - 20 而不是写死 ord > 96：写死 96 的话，
--            将来这个品类的项数一变，这条自检就会去数错的 20 项、然后**恒绿**。
SELECT GROUP_CONCAT(jt.item_key ORDER BY jt.ord SEPARATOR ',') AS last_20_keys
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       ord      FOR ORDINALITY,
       item_key VARCHAR(64) PATH '$.key'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.ord > JSON_LENGTH(c.param_schema) - 20;

-- 自检 5：🔴 20 项**一个都没有**出现在 section_schema 里（纪律 5）。
--         期望 20 行，found_in_section_schema 全为 NULL。
--         🔴 这一条查的是「同一份契约的另一侧有没有被人顺手补上」：
--            纪律 5 的两条理由里，第①条（正文多印 20 行「标签：{{键}}」）是看得见的，
--            第②条（把权证原文推进 R23 的字面比对，得到一条改不动的 BLOCK）是看不见的 ——
--            而 R23 是 BLOCK 级，命中就定不了稿，报错文案却指向 S03 正文。
--         ⚠️ JSON_SEARCH 不写路径就是搜整份文档，所以它同时盖住了 field_keys、
--            节标题与 clause_ref —— 这三处都不该出现这 20 个键名。
--            命中时它返回的是一个 JSON 路径串（如 "$.nodes[3].field_keys[1]"），
--            照着那个路径去改 section_schema，**不要**改成把键从本脚本删掉。
SELECT jt.new_key,
       JSON_SEARCH(c.section_schema, 'one', jt.new_key) AS found_in_section_schema
FROM qlzg_category c,
     JSON_TABLE(JSON_ARRAY(
       'land_boundary', 'apportioned_land_area',
       'occupancy_status', 'building_type', 'building_plan_shape', 'unit_count',
       'household_per_unit', 'exterior_wall', 'community_grade', 'floor_plan',
       'facility_other', 'decoration_public_area', 'decoration_condition_rate',
       'right_holder', 'real_estate_unit_no', 'right_category', 'right_other_condition',
       'cert_remark', 'commercial_prosperity', 'surrounding_communities'),
       '$[*]' COLUMNS (new_key VARCHAR(64) PATH '$')) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 自检 6：中文没有变 mojibake（不带 --default-character-set=utf8mb4 跑就中这一条）。
--         期望 20 行，label 肉眼可读。
--         🔴 探测法（真中文 encode('gbk') 之后按 utf-8 解码会失败，mojibake 一定能还原）
--            要写存储过程，这里退一步只把 label 打出来给眼睛看，因为 20 行不多。
--         ⚠️ 这一条与自检 2 看着重复，实际不重复：自检 2 关心的是**形状**
--            （类型 / scope / 三个一律），行序按 FIELD() 排；这一条关心的是**字节**，
--            而且它连 unit 一起打出来 —— apportioned_land_area 的「㎡」是
--            3 字节 UTF-8，gbk 客户端下它会变成两个 mojibake 字符，
--            而 unit 那一列在自检 2 里压根没查。
SELECT jt.item_key, jt.label, jt.unit, jt.scale, jt.rounding
FROM qlzg_category c,
     JSON_TABLE(c.param_schema, '$[*]' COLUMNS (
       ord      FOR ORDINALITY,
       item_key VARCHAR(64) PATH '$.key',
       label    VARCHAR(64) PATH '$.label',
       unit     VARCHAR(16) PATH '$.unit',
       scale    INT         PATH '$.scale',
       rounding VARCHAR(16) PATH '$.rounding'
     )) jt
WHERE c.category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.ord > JSON_LENGTH(c.param_schema) - 20
ORDER BY jt.ord;
