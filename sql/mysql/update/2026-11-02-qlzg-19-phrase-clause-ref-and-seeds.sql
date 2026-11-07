-- =============================================================================
-- 启凌智估（qlzg）增量脚本 19：qlzg_phrase 补 clause_ref 列 + 56 条平台话术种子
-- =============================================================================
-- 事实源：QlzgPhraseDO.clauseRef 的 javadoc、QlzgPhraseSourceEnum:36
--          （「I4 的 56 条种子全部是 MANUAL，且全部带 clause_ref」）、
--          §11.6.2 的打分公式与「14 节 × 4 = 56 条」这个总量
-- 前置依赖：05（qlzg_phrase 建表）、06（qlzg_standard / qlzg_standard_clause /
--          qlzg_category：clause_ref 要能解析到条款行，section_code 要在章节树里）、
--          16（param_schema 补到 42 项：trigger_expr 的合法键取自其中 indexed=true 的 16 个）
-- 迭代：I4（I4-c 话术库后端）
--
-- 🔴 跑本脚本一律带 --default-character-set=utf8mb4（AGENTS.md 里那条：
--    本机 mysql 客户端默认送 gbk，中文 COMMENT 看着完好而 4 字节字符静默变 ?）。
--    本脚本的 COMMENT 里【一个表情符号都没有】—— 列注释与表注释一律存不下 4 字节字符
--    （information_schema.COLUMNS.COLUMN_COMMENT 本身是 utf8mb3），写了就是 ?。
--    🔴 只写在 Java 注释与本 .sql 文件里。
--
-- -----------------------------------------------------------------------------
-- 注意：第 1.1 节的 ALTER 不是幂等的，重跑会报 Duplicate column name 'clause_ref'
-- -----------------------------------------------------------------------------
-- 与脚本 15 / 17 / 18 同一条纪律：增量脚本只能往前走，不回头改 05。
-- 改 05 恰好会制造「表存在、但形状是旧的」这种静默状态 ——
-- 01 的 CREATE TABLE 刻意不带 IF NOT EXISTS 就是为了不让它通过。
-- 重跑前先确认 clause_ref 是否已存在：
--   SELECT COUNT(*) FROM information_schema.COLUMNS
--    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'qlzg_phrase'
--      AND COLUMN_NAME = 'clause_ref';
-- 已存在就跳过第 1.1 节，跑 1.2 与第 2 节（那两节自己都是幂等的：
-- 1.2 的 MODIFY COLUMN 重跑只是把同一段注释再写一遍，第 2 节先 DELETE 再 INSERT）。
--
-- -----------------------------------------------------------------------------
-- 🔴🔴 第 2 节的 56 条一律是 review_status = 'DRAFT'，这是本脚本最重要的一句话
-- -----------------------------------------------------------------------------
-- 【为什么不直接灌 APPROVED】
--   ① §16.4 第 1 条把话术库种子列在「没有一条能由 AI 独立确定」那一类里。
--      这 56 条的正文是【起草稿】：条款号与章节归属可以查、可以核，
--      但一段要印进法定报告正文的中文措辞，必须由持证评估师逐条读过、
--      按本机构的执业习惯改过，才谈得上「通过」。
--   ② QlzgPhraseMapper#markReviewed 在结构上禁止「无审核人 / 无审核时间地写 APPROVED」。
--      灌 APPROVED 就必须同时编一个 reviewed_by 与 reviewed_at ——
--      那是伪造一条审核留痕，而 reviewed_by 是质询现场
--      「这段免责声明是谁批的」唯一的答案。
--   ③ source_type = PHRASE 在报告里【不标红】（只有 AI 与 DEFAULT 标红，R16 抓不到）。
--      一段没人审过的文字顶着 APPROVED 进正文，评估师看不到任何提示。
--
-- 【由此产生的直接后果，必须知道，不要当成 bug 去修】
--   候选列表那道 SQL 闸（QlzgPhraseMapper#selectCandidateList）只取 APPROVED，
--   所以【新机构的报告作业台右栏一开始是空的】。这是设计内的状态，不是故障。
--   平台行的审核是一次【发版动作】：由持证评估师顾问读完这 56 条、
--   把该改的措辞改定之后，另出一个增量脚本把它们翻成 APPROVED，
--   并写入真实的 reviewed_by（那位顾问的用户编号）与 reviewed_at（他读完的那天）。
--   🔴 那个脚本【不在本脚本里】，也不该由写代码的人代填 —— 填了就等于②。
--
-- 【在那之前机构怎么用得上话术】走复制：
--   QlzgPhraseService#copyToOrg（端点 POST /qlzg/phrase/copy-to-org）
--   把一条平台话术复制成机构自有的一份（DRAFT + MANUAL + usage_count=0 + org_id=本机构），
--   那份归本机构的技术负责人审，审过就进候选。
--   🔴 这条路径不是便利功能：平台行对机构【不可改也不可审】（tenant_id = 0，
--   租户拦截器就是那堵墙，§11.17.10 保留的路径是复制），
--   而 system_tenant 里【没有 id = 0 的租户】（实测：只有 1 启凌智搭 与 122 test），
--   所以「机构自己把平台行审成 APPROVED」这条路在任何租户上下文里都走不通。
--   少了 copyToOrg，①②③ 相乘的结论是候选面板对每个机构恒空、HTTP 200、日志干净，
--   而「空」与「机构没配话术」在界面上长得一模一样。
--
-- -----------------------------------------------------------------------------
-- 注意：56 条的分配不是规格写的「14 节 × 4」
-- -----------------------------------------------------------------------------
-- §11.6.2 给的是「56 条」这个总量与「每节 4 条」这个形状，
-- 而库里那棵真实的章节树是【17 个主干节点 + 6 个子节点 = 23 个可挂位置】
-- （脚本 06 灌的：主干 14 项 + S07A 变现能力分析 + S07B 风险分析 + S15 附件，
--   子节点 S07-1…S07-5 五个方法 + S08-1 实地查勘）。
-- 14 × 4 = 56 这个形状在这棵树上根本不成立，硬套的话
-- S07A / S07B 两节（《房地产估价规范》抵押估价专属、R20 判它们必须存在且正文非空）
-- 一条话术都没有 —— 而它们恰恰是抵押估价报告里最需要成稿的两节。
--
-- 本脚本的分配（合计仍是 56）：
--   S01×2  S02×3  S03×4  S04×3  S05×2  S06×3  S07×2 + S07-1…S07-5 各×1…2（合计 8）
--   S07A×5 S07B×4 S08×2 + S08-1×2（合计 4）
--   S09×4  S10×3  S11×4  S12×3  S13×1  S14×1  S15×2
-- 权重按「这一节需要多少种不同措辞」给，不按节数均分：
--   S07A / S07B 多给（各 5 / 4），因为它们的 field_keys 各有 5 / 4 个、逐项都要成文；
--   S13 / S14 只给 1 条，因为报告日与签名印章的表述在实务里几乎没有变体。
--
-- -----------------------------------------------------------------------------
-- 🔴 trigger_expr 的键只从 param_schema 里 indexed = true 的【16 个】键取
-- -----------------------------------------------------------------------------
-- 那 16 个是：building_area usable_area area_type land_area location community_name
--            city_code district_code right_type usage built_year floor_no
--            total_floor orientation decoration cert_no
-- 写路径（QlzgPhraseServiceImpl#validateTriggerExpr）会拒收这 16 个之外的键
-- （PHRASE_TRIGGER_KEY_NOT_INDEXED），而种子是直接 INSERT 进来的、绕过了写路径，
-- 所以本脚本自己守这条：56 条里 10 条带触发条件，键只用了
-- right_type / usage / decoration / area_type 四个，值全部取自各自 options 里的字面量。
--
-- 🔴 值必须与 options 逐字相同：打分器的比对是「全部键相等才命中」，
--   且【全命中才加分】（QlzgPhraseScoring 的门）。写「划拨土地」而不是「划拨」，
--   结果是这条话术恒不命中、恒不加分、恒排不到前面，而它不会报错 ——
--   管理员在管理页上看得见它配了条件，评估师在面板上看不见它。
--
-- 🔴 10 条带条件的分布是刻意的：划拨×2（S03 权利限制 + S11 特别事项，
--   同一种事实要在两节各说一次，措辞不同）、租赁×1、出让×1、
--   商业×1、工业×1、办公×1、毛坯×1、套内面积口径×1、使用面积口径×1。
--   这四个键覆盖了品类里全部【会改变报告措辞】的属性维度；
--   built_year / floor_no / orientation 这些【刻意不配】——
--   它们是数值或方位，配成等值条件的话命中率极低（要恰好同一层、同一年），
--   而它们对措辞的影响本来就体现在比较法的修正系数里，不体现在话术文字上。
--
-- -----------------------------------------------------------------------------
-- 🔴 幂等：重跑第 2 节不产生重复行
-- -----------------------------------------------------------------------------
-- 56 条都带【显式主键 1–56】，所以重跑第二遍必然撞 PRIMARY。
-- 与脚本 06 同一套做法：先硬删 tenant_id = 0 的行再重插。
--   ① 不能用软删：本表没有唯一键，但软删掉的行仍然占着 id 1–56，新行插不进去；
--   ② 不必用 ON DUPLICATE KEY UPDATE：21 列 × 56 行，写一遍更新子句比写一遍 VALUES 还长，
--      而它换来的好处（id 稳定）在这里已经有了 —— 本脚本给的就是固定 id；
--   ③ 硬删范围严格限定 tenant_id = 0（平台预置）。机构自建的话术
--      与机构从平台行【复制】出来的那些（tenant_id <> 0）一行都不动。
--
-- ⚠️ 重跑会丢掉平台行的 usage_count（markUsed 对平台行也累加，
--    而 I26「该往话术库补什么」读的就是这个计数）。
--    本脚本执行时库里 qlzg_phrase 是 0 行，所以现在无损失；
--    将来在有数据的库上重跑之前，先把平台行的 usage_count 导出来。

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 第 1.1 节：加 clause_ref 列
-- -----------------------------------------------------------------------------
-- 🔴 这一列为什么必须补：QlzgPhraseSourceEnum:36 写的是
--    「I4 的 56 条种子全部是 MANUAL，且全部带 clause_ref」，
--    而 05 建表时【没有这一列】。不补的话那句话无处落地 ——
--    56 条种子会带着「有依据」这个承诺进库，而库里没有任何一列存着那个依据。
--
-- 🔴 它是【弱引用】，不是 qlzg_standard_clause 的外键：
--    ① 本仓全部表都不建外键约束（与全仓一致，靠代码维护）；
--    ② 它是【单列多值】，与 qlzg_review_rule.clause_ref 同一个形状
--       （脚本 07 处置 4 写明了：G-04 的反查必须用 LIKE 不能用 =）；
--    ③ 真外键与「条款树 ↔ 话术」的双向索引归 I30。
--    🔴 由 ② 推出：I30 若要建关联表，正确修法是加一张 qlzg_phrase_clause，
--       【不是】把本列拆成单值 —— 拆单值会让「法 第 26 条 + 第 28 条」这种
--       双依据的话术只能留住一条，而留住哪一条取决于谁先写。
--
-- 🔴 长度取 64，与 QlzgPhraseDO.clauseRef 的 javadoc 一致。
--    比 qlzg_review_rule.clause_ref 的 128 短，是有意的：
--    规则的 clause_ref 要装「资产评估法 第 26 条；中评协〔2018〕35号 第十四条(七)」这种长串，
--    而话术的一条依据最多到「中评协〔2018〕35号 第十四条(十一)」——
--    56 条里最长的那一个是 26 个字符。留 64 是给了两倍的余量。
--    ⚠️ 本脚本 56 条里确实有 4 条是双依据（用「；」分隔），最长 30 个字符，仍在 64 之内。
ALTER TABLE `qlzg_phrase`
    ADD COLUMN `clause_ref` varchar(64) NULL DEFAULT NULL COMMENT '引用的准则条款号，如「中评协〔2018〕35号 第十四条(三)」。注意：这是弱引用、不是 qlzg_standard_clause 的外键，真外键与双向索引归 I30。注意：与 qlzg_review_rule.clause_ref 同形状——单列多值，多个依据用中文分号分隔，所以反查要用 LIKE 不能用等号' AFTER `content`;

-- -----------------------------------------------------------------------------
-- 第 1.2 节：改正 trigger_expr 的列注释（它举的例子是一个【会恒不命中】的键）
-- -----------------------------------------------------------------------------
-- 🔴 脚本 05 给这一列写的注释是「触发条件，如 {"right_type":"划拨","purpose":"抵押"}」。
--    实测住宅抵押品类（qlzg_category id=1）的 param_schema 共 42 项、
--    其中 indexed=true 的 16 项，【两处都没有 purpose 这个键】——
--    purpose 只出现在 section_schema 的 field_keys 里（S02 评估目的那一节），
--    而 trigger_expr 的合法键集合是 param_schema 的 indexed 键，不是 field_keys。
--
-- 🔴 所以这条注释教的正是一个会被 PHRASE_TRIGGER_KEY_NOT_INDEXED 拒收的键，
--    而它是【列注释】——写在库上、跟着表走、每一个看表结构的人都会读到，
--    比 Java javadoc 更容易被当成事实源。放着不管的话，
--    下一个人照着它配一条话术，会先撞一次报错，然后去怀疑校验写错了。
--    （QlzgPhraseDO 与 QlzgPhraseScoring 的 javadoc 里同一个例子已一并改掉。）
--
-- ⚠️ 只改 COMMENT，类型与可空性照抄现状（json / NULL / 无默认值）：
--    MODIFY COLUMN 必须给出完整定义，漏写 NULL 会把这一列改成 NOT NULL，
--    而那 46 条无条件话术的 trigger_expr 是空对象不是 NULL——本次不会炸，
--    但下一次「清空触发条件」就会。
-- 🔴 COMMENT 里【一个表情符号都没有】：列注释存不下 4 字节字符，写了就是 ?。
ALTER TABLE `qlzg_phrase`
    MODIFY COLUMN `trigger_expr` json NULL COMMENT '触发条件，如 {"right_type":"划拨","usage":"住宅"}，语义是全部相等才命中，不支持运算符与区间。注意：键只能取 qlzg_category.param_schema 里 indexed=true 的那些（住宅抵押品类共 16 个），键写错不会报错、只会永远不命中，所以校验落在写路径上（PHRASE_TRIGGER_KEY_NOT_INDEXED）。注意：脚本 05 原来举的例子用了 purpose，那个键不在 param_schema 里，已改正。本列是 json 对象、会按键长升序重排，命中判定逐键比对不看键序，无害';

-- -----------------------------------------------------------------------------
-- 第 2 节：56 条平台话术种子
-- -----------------------------------------------------------------------------
-- 🔴 逐条读一遍正文再跑。这 56 段文字会经由「复制 → 机构审核 → 插入」进入法定报告，
--    跑进去之后再改，改的是【库里那份】，而机构已经复制走的那些副本不会跟着变。
--
-- 列序与 05 的建表一致，另加 clause_ref（第 1 节刚补的）。
-- 🔴 placeholders 一律手写 JSON_ARRAY，与 content 里的单花括号键【逐一对应、按首次出现顺序】：
--    那一列的约定是「发布时解析、运行时不重算」，写错了没有任何地方会替它纠偏。
--    本脚本的 56 条是用与 QlzgPhrasePlaceholders.scan 相同的花括号连跑规则生成并校验过的：
--    单括号才算键、双括号原样保留、结构不对的原样保留，且每个键都在
--    「param_schema 42 项 ∪ section_schema 声明的 70 个 field_key = 97 个」这个并集里。
-- 🔴 trigger_expr 空的写 JSON_OBJECT()（= {}）而不是 NULL：
--    QlzgPhraseDO 的两列挂着 JacksonTypeHandler，而 updateById 的默认字段策略是 NOT_NULL，
--    写不出 SQL NULL —— 所以「清空」在本仓一律用空容器表示，种子跟着同一个约定，
--    免得库里同时存在 NULL 与 {} 两种「无条件」，而读的人要判两次。

DELETE FROM `qlzg_phrase` WHERE `tenant_id` = 0;

INSERT INTO `qlzg_phrase`
(`id`, `phrase_name`, `category_code`, `section_code`, `content`,
 `placeholders`, `trigger_expr`,
 `clause_ref`, `score_base`, `review_status`, `reviewed_by`, `reviewed_at`,
 `org_id`, `usage_count`, `source`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
-- ---- S01 委托人及其他报告使用人 (2) ----
(1, '委托人及报告使用人-标准', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S01',
 '本报告委托人为{client_name}。本报告的其他报告使用人为{report_users}。除委托人及前述报告使用人外，其他任何机构和个人不能成为本报告的报告使用人，也不得使用本报告。',
 JSON_ARRAY('client_name', 'report_users'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(一)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(2, '报告使用人限定-抵押目的', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S01',
 '本报告仅供{client_name}为确定房地产抵押贷款额度提供参考而使用，不得用于其他目的。报告使用人违反本报告载明的使用目的和使用范围所造成的后果，与评估机构及签名评估专业人员无关。',
 JSON_ARRAY('client_name'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(一)；GB/T 50291 8.0.1', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S02 评估目的 (3) ----
(3, '评估目的-抵押贷款', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S02',
 '本次评估目的为：为{client_name}以{subject_desc}设定房地产抵押贷款提供价值参考依据。本次评估目的唯一，不涉及其他经济行为。',
 JSON_ARRAY('client_name', 'subject_desc'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(二)；第十六条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(4, '评估目的唯一性声明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S02',
 '本报告所载评估目的为{purpose}。评估目的唯一，本报告不得同时服务于两个以上的经济行为；若委托方需将本报告用于其他目的，应当另行委托评估。',
 JSON_ARRAY('purpose'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十六条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(5, '评估目的与价值类型对应', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S02',
 '本次评估目的为{purpose}，与之对应的价值类型为{value_type}。评估目的决定价值类型，二者不得分别表述。',
 JSON_ARRAY('purpose', 'value_type'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(二)(四)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S03 评估对象和评估范围 (4) ----
(6, '评估对象基本状况-住宅', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03',
 '本次评估对象为{subject_desc}，坐落于{location}，属{community_name}，不动产权证号为{cert_no}。建筑面积{building_area}平方米，规划用途为{usage}，权利性质为{right_type}。',
 JSON_ARRAY('subject_desc', 'location', 'community_name', 'cert_no', 'building_area', 'usage', 'right_type'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(7, '评估范围界定', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03',
 '本次评估范围为{valuation_scope}。评估范围包含评估对象的房屋所有权及其占用范围内的土地使用权，不包含室内可移动的家具、家电及其他动产，也不包含他项权利以外的债权债务。',
 JSON_ARRAY('valuation_scope'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(8, '划拨土地使用权限制', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03',
 '本次评估对象的土地权利性质为划拨。划拨土地使用权在转让、出租、抵押时应当依法报批并补缴土地使用权出让金，本报告所载价值已考虑该限制；处置该房地产时，应当从处置所得中优先缴纳相当于土地使用权出让金的款项。',
 JSON_ARRAY(), JSON_OBJECT('right_type', '划拨'),
 '中评协〔2018〕35号 第十四条(三)(十一)；GB/T 50291 面积口径', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(9, '租赁权负担披露', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03',
 '本次评估对象的土地权利性质为租赁。租赁权存续期间，抵押权的实现受租赁合同约束；本报告所载价值以租赁合同约定的剩余租期为限，租期届满后的权利状态不在本次评估范围之内。',
 JSON_ARRAY(), JSON_OBJECT('right_type', '租赁'),
 '中评协〔2018〕35号 第十四条(三)(十一)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S04 价值类型 (3) ----
(10, '价值类型定义', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S04',
 '本次评估采用的价值类型为{value_type}。其定义为：{value_type_definition}。',
 JSON_ARRAY('value_type', 'value_type_definition'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十八条；财资〔2017〕43号', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(11, '价值类型选择理由', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S04',
 '选择{value_type}作为本次评估价值类型的理由为：{value_type_reason}。价值类型与评估目的、评估对象的权利状态及市场条件相匹配。',
 JSON_ARRAY('value_type', 'value_type_reason'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十八条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(12, '抵押价值与变现能力关系', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S04',
 '本次评估的价值类型为{value_type}。抵押估价应当充分考虑变现能力对价值的影响，本报告所载价值为在评估基准日的市场价值，不包含处置费用、税费及强制变现可能形成的价值减损，相关分析见变现能力分析与风险分析两节。',
 JSON_ARRAY('value_type'), JSON_OBJECT(),
 'GB/T 50291 抵押估价；中评协〔2018〕35号 第十八条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S05 评估基准日 (2) ----
(13, '评估基准日声明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05',
 '本次评估基准日为{base_date}。评估结论是评估对象在评估基准日的价值，评估基准日之后发生的市场变化、政策调整及标的状况变化，均不在本报告考虑范围之内。',
 JSON_ARRAY('base_date'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(五)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(14, '基准日与报告日关系', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05',
 '本次评估基准日为{base_date}，资产评估报告日为{report_date}。评估基准日早于报告日，二者之间评估对象未发生影响价值结论的重大变化。',
 JSON_ARRAY('base_date', 'report_date'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(五)(十三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S06 评估依据 (3) ----
(15, '法律法规依据', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S06',
 '本次评估的法律法规依据为：{basis_law}。',
 JSON_ARRAY('basis_law'), JSON_OBJECT(),
 '中评协〔2018〕35号 第二十条；第十四条(六)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(16, '四类依据齐备声明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S06',
 '本次评估依据包括四类：法律法规依据{basis_law}；准则依据{basis_standard}；权属依据{basis_ownership}；取价依据{basis_pricing}。四类依据均已取得并核对原件。',
 JSON_ARRAY('basis_law', 'basis_standard', 'basis_ownership', 'basis_pricing'), JSON_OBJECT(),
 '中评协〔2018〕35号 第二十条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(17, '权属依据核对说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S06',
 '本次评估的权属依据为{basis_ownership}。委托方提供的权属资料与评估对象实际情况一致；如权属依据在报告日后发生变更，应当重新评估。',
 JSON_ARRAY('basis_ownership'), JSON_OBJECT(),
 '中评协〔2018〕35号 第二十条；第七条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07 评估方法 (2) ----
(18, '方法选用说明-两种以上', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07',
 '本次评估选用的方法为{method_codes}。依据《中华人民共和国资产评估法》第二十六条，评估应当选择两种以上方法进行评估并综合分析；本次选用方法的适用性已逐一论证，不适用的方法及其理由见下。',
 JSON_ARRAY('method_codes'), JSON_OBJECT(),
 '资产评估法 第二十六条；中评协〔2018〕35号 第十四条(七)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(19, '方法取舍理由', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07',
 '本次评估各方法的取舍理由为：{determination_reason}。取舍以评估目的、评估对象特点、可获取资料的充分性及方法适用条件为依据，不以计算便利为依据。',
 JSON_ARRAY('determination_reason'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(七)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07-1 市场比较法 (2) ----
(20, '比较法选取案例说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1',
 '本次市场比较法选用的可比实例为：{comparable_cases}。所选实例与评估对象处于同一供求圈，用途、权利性质、规模及成交时间与评估对象相近，且为正常交易或可修正为正常交易的实例。',
 JSON_ARRAY('comparable_cases'), JSON_OBJECT(),
 '资产评估法 第二十六条；GB/T 50291 方法选用', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(21, '比较法修正链条-毛坯口径', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1',
 '本次比较法的修正链条为：{adjustment_chain}。评估对象装修状况为毛坯，可比实例的装修状况均已按实物状况修正系数统一调整至毛坯口径，修正幅度逐项列示于计算成果表。比较法结果为{comparison_result}。',
 JSON_ARRAY('adjustment_chain', 'comparison_result'), JSON_OBJECT('decoration', '毛坯'),
 'GB/T 50291 方法选用；中评协〔2018〕35号 第十四条(七)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07-2 收益法 (1) ----
(22, '收益法参数说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-2',
 '本次收益法的年净收益为{net_operating_income}，资本化率为{capitalization_rate}，收益法测算结果为{income_result}。资本化率取值依据为同区位同类房地产的市场租金与售价比，并已考虑空置与运营费用。',
 JSON_ARRAY('net_operating_income', 'capitalization_rate', 'income_result'), JSON_OBJECT(),
 '资产评估法 第二十六条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07-3 成本法 (1) ----
(23, '成本法参数说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-3',
 '本次成本法的重置成本为{replacement_cost}，成新率为{condition_rate}，成本法测算结果为{cost_result}。成新率按年限法与观察法综合确定，观察法所依据的实物状况见实地查勘记录。',
 JSON_ARRAY('replacement_cost', 'condition_rate', 'cost_result'), JSON_OBJECT(),
 '资产评估法 第二十六条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07-4 假设开发法 (1) ----
(24, '假设开发法适用性说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-4',
 '本次假设开发法的开发完成后价值为{development_value}，开发成本及税费利润为{development_cost}，假设开发法测算结果为{hypo_result}。本方法适用于具有开发或再开发潜力的评估对象，开发方案以规划条件为依据。',
 JSON_ARRAY('development_value', 'development_cost', 'hypo_result'), JSON_OBJECT(),
 '资产评估法 第二十六条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07-5 基准地价修正法 (1) ----
(25, '基准地价修正法说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-5',
 '本次基准地价修正法采用的基准地价版本为{benchmark_version}，对应基准地价为{benchmark_price}，修正后土地测算结果为{land_result}。修正体系包括期日修正、区域因素修正与个别因素修正。',
 JSON_ARRAY('benchmark_version', 'benchmark_price', 'land_result'), JSON_OBJECT(),
 '资产评估法 第二十六条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07A 变现能力分析 (5) ----
(26, '变现能力综合分析', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07A',
 '本次评估对象的变现能力分析为：{liquidity_analysis}。分析从通用性、独立性、可分割性及处置费用四个方面展开，结论为在评估基准日的市场条件下该房地产的变现能力等级。',
 JSON_ARRAY('liquidity_analysis'), JSON_OBJECT(),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(27, '变现能力-通用性分析', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07A',
 '评估对象的通用性分析为：{liquidity_generality}。通用性指该类房地产在市场上的接受程度与可替代性，用途越普遍、需求面越宽，通用性越强。',
 JSON_ARRAY('liquidity_generality'), JSON_OBJECT(),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(28, '变现能力-独立性分析-商业用房', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07A',
 '评估对象的独立性分析为：{liquidity_independence}。本次评估对象规划用途为商业，商业用房对经营业态、承租人与周边人流的依赖程度高于住宅，独立处置时的价值折损应当单独考量。',
 JSON_ARRAY('liquidity_independence'), JSON_OBJECT('usage', '商业'),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(29, '变现能力-可分割性分析-套内口径', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07A',
 '评估对象的可分割性分析为：{liquidity_divisibility}。本次面积口径为套内建筑面积，可分割处置时应当按同一口径计算分割后各部分的面积与价值，不得混用建筑面积与套内建筑面积。',
 JSON_ARRAY('liquidity_divisibility'), JSON_OBJECT('area_type', 'USABLE'),
 'GB/T 50291 抵押估价；面积口径', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(30, '变现能力-处置费用分析', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07A',
 '评估对象处置时需发生的费用分析为：{liquidity_expense}。处置费用包括交易税费、司法处置费用、欠缴的物业管理费与水电气费用，以及可能存在的承租人安置费用，上述费用在抵押权人实现抵押权时优先于抵押权受偿。',
 JSON_ARRAY('liquidity_expense'), JSON_OBJECT(),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S07B 风险分析 (4) ----
(31, '风险分析综合', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07B',
 '本次评估对象的风险分析为：{risk_analysis}。分析涵盖市场风险、信用风险与流动性风险三个方面。',
 JSON_ARRAY('risk_analysis'), JSON_OBJECT(),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(32, '风险-市场风险', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07B',
 '市场风险分析为：{risk_market}。市场风险指评估基准日后房地产市场价格波动对抵押物变现价值的影响，本报告所载价值不构成对未来价格走势的预测。',
 JSON_ARRAY('risk_market'), JSON_OBJECT(),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(33, '风险-信用风险', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07B',
 '信用风险分析为：{risk_credit}。信用风险指借款人未能按约履行还款义务时，抵押物处置所得不足以覆盖贷款本息的可能。',
 JSON_ARRAY('risk_credit'), JSON_OBJECT(),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(34, '风险-流动性风险-工业用房', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07B',
 '流动性风险分析为：{risk_liquidity}。本次评估对象规划用途为工业，工业用房的目标买受人范围窄、交易周期长，在需要快速变现时可能形成明显低于市场价值的成交价。',
 JSON_ARRAY('risk_liquidity'), JSON_OBJECT('usage', '工业'),
 'GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S08 评估程序实施过程和情况 (2) ----
(35, '程序实施过程概述', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S08',
 '本次评估程序实施过程为：接受委托、明确评估基本事项、编制评估计划、现场调查与资料收集、评定估算、编制并出具评估报告。各环节的实施情况与受限情况见{procedure_limitation}。',
 JSON_ARRAY('procedure_limitation'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(八)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(36, '程序受限披露', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S08',
 '本次评估程序受限情况为：{procedure_limitation}。受限事实为{limitation_fact}；该受限对评估结论的影响为{limitation_impact}；已采取的替代程序为{limitation_alternative}。',
 JSON_ARRAY('procedure_limitation', 'limitation_fact', 'limitation_impact', 'limitation_alternative'), JSON_OBJECT(),
 '中评协〔2018〕35号 第七条；第十四条(八)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S08-1 实地查勘 (2) ----
(37, '实地查勘记录', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S08-1',
 '本次实地查勘时间为{survey_time}，查勘人为{surveyor}，查勘地点为{survey_location}，现场照片{survey_photo_count}张。查勘记录见{survey_record}。',
 JSON_ARRAY('survey_time', 'surveyor', 'survey_location', 'survey_photo_count', 'survey_record'), JSON_OBJECT(),
 'GB/T 50291 8.0.2；中评协〔2018〕35号 第十四条(八)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(38, '查勘受限说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S08-1',
 '实地查勘情况为{survey_record}。查勘时因{limitation_fact}未能对评估对象的全部部位进行查看，已按{limitation_alternative}实施替代程序，并假定未能查看部位的实物状况与可查看部位无重大差异。',
 JSON_ARRAY('survey_record', 'limitation_fact', 'limitation_alternative'), JSON_OBJECT(),
 '中评协〔2018〕35号 第七条；GB/T 50291 8.0.2', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S09 评估假设 (4) ----
(39, '一般假设', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S09',
 '本次评估的一般假设为：{assumption}。一般假设包括交易假设、公开市场假设与持续使用假设，三项假设是评估结论成立的前提。',
 JSON_ARRAY('assumption'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(九)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(40, '假定条件与限制条件', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S09',
 '本次评估假定{assumption_usage_status}。若前述假定与实际情况不符，评估结论不成立，报告使用人应当重新委托评估。',
 JSON_ARRAY('assumption_usage_status'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(九)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(41, '资料真实性假定', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S09',
 '委托人应当提供评估所需的必要资料并对资料的真实性、完整性和合法性负责。本次评估假定委托方提供的权属证明、面积数据与租赁合同等资料真实有效；评估专业人员已对资料进行核对，但未对其作独立鉴证。',
 JSON_ARRAY(), JSON_OBJECT(),
 '资产评估法 第三十条；中评协〔2018〕35号 第十四条(九)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(42, '权属状况假定-出让', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S09',
 '本次评估对象的土地权利性质为出让。评估假定出让金已缴清、土地使用年期在评估基准日后仍有剩余，且不存在未披露的查封、抵押及其他权利限制；若存在前述情形，评估结论应当相应调整。',
 JSON_ARRAY(), JSON_OBJECT('right_type', '出让'),
 '中评协〔2018〕35号 第十四条(九)(十一)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S10 评估结论 (3) ----
(43, '评估结论-总价与单价', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S10',
 '经评估，评估对象于评估基准日的{value_type}为：总价{total_price}{currency}，单价{unit_price}，大写{amount_in_words}。',
 JSON_ARRAY('value_type', 'total_price', 'currency', 'unit_price', 'amount_in_words'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(44, '面积口径与单价口径声明-使用面积', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S10',
 '本报告所载单价的计算口径为使用面积，面积口径与单价口径一致。建筑面积{building_area}平方米、套内建筑面积{usable_area}平方米，全文面积表述均以{area_type}为准，不存在混用。',
 JSON_ARRAY('building_area', 'usable_area', 'area_type'), JSON_OBJECT('area_type', 'NET'),
 'GB/T 50291 面积口径；用字规范', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(45, '结论使用声明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S10',
 '本评估结论为评估对象于评估基准日的价值反映，不保证其能够实现的价格。评估结论是评估专业人员基于评估基准日的市场条件与所获资料作出的专业判断，不构成对评估对象可变现价格的承诺。',
 JSON_ARRAY(), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十)；GB/T 50291 8.0.1', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S11 特别事项说明 (4) ----
(46, '特别事项说明-总述', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S11',
 '本次评估的特别事项说明为：{special_matters}。特别事项是指在评估过程中已发现、可能影响评估结论但非评估专业人员执业水平和能力所能评定估算的事项，报告使用人应当充分关注。',
 JSON_ARRAY('special_matters'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十一)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(47, '案例披露不足说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S11',
 '本次评估所采用可比实例的披露情况为：{manual_case_disclosure}。因交易信息可获取性所限，部分修正系数系依据市场经验确定，未能逐项取得原始成交凭证，该情况已在计算成果表中逐格标注。',
 JSON_ARRAY('manual_case_disclosure'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十一)；第七条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(48, '划拨土地处置特别事项', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S11',
 '特别事项：评估对象土地权利性质为划拨，抵押权实现时应当从处置所得中优先缴纳相当于土地使用权出让金的款项，抵押权人实际可受偿金额将低于本报告所载价值。该事项已提请报告使用人特别注意。',
 JSON_ARRAY(), JSON_OBJECT('right_type', '划拨'),
 '中评协〔2018〕35号 第十四条(十一)；GB/T 50291 抵押估价', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(49, '用途差异特别事项-办公', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S11',
 '特别事项：评估对象规划用途登记为办公，与所在楼宇主要用途存在差异。本报告按登记用途评估；若实际用途与登记用途不符，可能影响其变现能力与抵押率，报告使用人应当自行核实。',
 JSON_ARRAY(), JSON_OBJECT('usage', '办公'),
 '中评协〔2018〕35号 第十四条(十一)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S12 报告使用限制说明 (3) ----
(50, '使用限制说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S12',
 '本报告的使用限制为：{usage_restriction}。本报告的全部或部分使用、以及任何形式的引用，均需评估机构书面同意；未按本报告载明的目的与范围使用的，评估机构不承担相应责任。',
 JSON_ARRAY('usage_restriction'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十二)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(51, '有效期说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S12',
 '本报告使用有效期自评估基准日起计算，为{valid_period}。超过有效期使用本报告的，应当重新评估。有效期内评估对象状况或市场条件发生重大变化的，本报告不再适用。',
 JSON_ARRAY('valid_period'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十二)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(52, '使用范围说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S12',
 '本报告的使用范围为{usage_scope}。本报告不构成对评估对象权利状况的法律意见，也不作为司法处置、税务征收、财务入账的直接依据；用于前述用途的，应当另行取得相应专业机构的意见。',
 JSON_ARRAY('usage_scope'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十二)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S13 资产评估报告日 (1) ----
(53, '报告日声明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S13',
 '本资产评估报告日为{report_date}。报告日是评估结论成立的日期，也是评估专业人员完成评估程序、可以出具报告的日期。本报告自报告日起生效。',
 JSON_ARRAY('report_date'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(十三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S14 评估专业人员签名与机构印章 (1) ----
(54, '签名与印章说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S14',
 '本报告由{sign_count}名承办评估专业人员签名并加盖评估机构印章，签名人为{signatories}。依据《中华人民共和国资产评估法》第二十七条，评估报告应当由至少两名承办该项业务的评估专业人员签名并加盖评估机构印章。印章位置已在报告模板中预留。',
 JSON_ARRAY('sign_count', 'signatories'), JSON_OBJECT(),
 '资产评估法 第二十七条；中评协〔2018〕35号 第十四条(十四)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
-- ---- S15 附件 (2) ----
(55, '附件清单', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S15',
 '本报告附件包括：{attachment_list}。附件为本报告不可分割的组成部分，与正文具有同等效力；附件与正文不一致时，以正文为准。',
 JSON_ARRAY('attachment_list'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十一条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0),
(56, '附件与权属资料对应', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S15',
 '本报告附件清单为{attachment_list}。其中权属证明对应评估依据中的权属依据{basis_ownership}，位置示意图与实地查勘照片对应评估程序实施过程一节。',
 JSON_ARRAY('attachment_list', 'basis_ownership'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十一条；第二十条', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL', '1', NOW(), '1', NOW(), b'0', 0);

-- =============================================================================
-- 第 3 节：自检（🔴 全部是 SELECT，不改数据；每一条都在注释里写明期望值）
-- =============================================================================
-- 🔴 这些查询【必须直连 MySQL、不能过 MyBatis】：租户拦截器会给每一条加上
--    tenant_id = ?，而本脚本要看的是 tenant_id = 0 那一批平台行，
--    过拦截器就一条也查不出来 —— 查不出来的结果与「自检通过」长得一模一样。
--
-- ⚠️ 跨表比对时注意排序规则：qlzg_* 与 system_menu 是 utf8mb4_unicode_ci，
--    而 sys_resource / sys_grant / sys_subject 是 utf8mb4_0900_ai_ci，
--    act_* / flw_* 又是 utf8mb3_bin。本节的 join 只落在 qlzg_* 之间，
--    所以不需要显式 COLLATE；哪天要 join 到 sys_* 那三张表，
--    不写 COLLATE utf8mb4_unicode_ci 就报 ERROR 1267。

-- 3.1 总数应当是 56
SELECT COUNT(*) AS `3.1 平台种子总数（期望 56）` FROM `qlzg_phrase` WHERE `tenant_id` = 0;

-- 3.2 六列的出厂值一律不能有例外，期望 0
--     🔴 这六列合起来就是「平台起草、没人审过、没人用过、归平台」这一个状态；
--        任何一列出错都会让这批行看起来像是「已经审过、可以进候选」
SELECT COUNT(*) AS `3.2 出厂值有例外的行数（期望 0）`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0
  AND (`review_status` <> 'DRAFT' OR `source` <> 'MANUAL' OR `score_base` <> 0
       OR `usage_count` <> 0 OR `org_id` IS NOT NULL
       OR `reviewed_by` IS NOT NULL OR `reviewed_at` IS NOT NULL);

-- 3.3 clause_ref 一条都不能空，期望 0
--     QlzgPhraseSourceEnum:36 那句「56 条种子全部带 clause_ref」就靠这一条钉住
SELECT COUNT(*) AS `3.3 clause_ref 为空的行数（期望 0）`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND (`clause_ref` IS NULL OR `clause_ref` = '');

-- 3.4 正文里不能出现双花括号，期望 0
--     🔴 双花括号是报告模板的语法。话术正文是要整段塞进一个字段的【值】，
--        poi-tl 不会再扫它一遍，所以 {{x}} 会原样印在法定报告上 ——
--        而写路径（QlzgPhraseServiceImpl#validateContent）会拒收它，
--        种子绕过写路径，只能在这里自己查
SELECT COUNT(*) AS `3.4 正文含双花括号的行数（期望 0）`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND (`content` LIKE '%{{%' OR `content` LIKE '%}}%');

-- 3.5 placeholders 不能多于正文里的左花括号个数，期望 0
--     这一条只能查出「多写了」，查不出「漏写了」与「顺序不对」——
--     后两者要用 QlzgPhrasePlaceholders.parse 逐条比对（生成时已比对过）
SELECT COUNT(*) AS `3.5 placeholders 多于左括号数的行数（期望 0）`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0
  AND JSON_LENGTH(`placeholders`) > (LENGTH(`content`) - LENGTH(REPLACE(`content`, '{', '')));

-- 3.6 section_code 必须在品类章节树里，期望 0 行
--     🔴 挂一个不存在的章节码，这条话术在任何一节的候选列表里都不出现，
--        而管理页照常显示它 —— 写路径用 PHRASE_SECTION_UNKNOWN 拦，种子绕过写路径
SELECT p.`id`, p.`phrase_name`, p.`section_code`
FROM `qlzg_phrase` p
         JOIN `qlzg_category` c ON c.`category_code` = p.`category_code` AND c.`deleted` = 0
WHERE p.`tenant_id` = 0
  AND JSON_SEARCH(c.`section_schema`, 'one', p.`section_code`) IS NULL;

-- 3.7 trigger_expr 的键必须都是 indexed = true 的品类属性，期望 0 行
--     🔴 写错的键不会报错、只会永远不命中，那条话术就再也排不到前面
SELECT p.`id`, p.`phrase_name`, jt.`k` AS `不在 indexed 里的键`
FROM `qlzg_phrase` p
         JOIN `qlzg_category` c ON c.`category_code` = p.`category_code` AND c.`deleted` = 0
         JOIN JSON_TABLE(JSON_KEYS(p.`trigger_expr`), '$[*]'
     COLUMNS (`k` VARCHAR(64) PATH '$')) jt
WHERE p.`tenant_id` = 0
  AND NOT EXISTS(SELECT 1
                 FROM JSON_TABLE(c.`param_schema`, '$[*]'
                     COLUMNS (`pk` VARCHAR(64) PATH '$.key',
                              `idx` BOOLEAN PATH '$.indexed')) pt
                 WHERE pt.`pk` = jt.`k`
                   AND pt.`idx` = TRUE);

-- 3.8 clause_ref 至少要有一段能解析到 qlzg_standard_clause，期望 0 行
--     🔴 clause_ref 是【单列多值】（用中文分号分隔），所以判据是「存在任意一段能解析」，
--        不是「整串相等」。反查同理要用 LIKE 不能用 =（脚本 07 处置 4 写明了这一条）。
--     ⚠️ 会有【裸准则号、不带条款号】的引用（如第 10 条末尾那个「财资〔2017〕43号」）：
--        脚本 06 只给 8 份准则里的 3 份灌了条款行（资产评估法 / 中评协〔2018〕35号 /
--        GB/T 50291，共 33 行），另外 5 份一条条款行都没有。
--        所以「引用了某份准则但引不到具体条款」是【预期状态】，不算失败 ——
--        与脚本 07 给 R04 / R10 留的处置同一条：I19 的 G-04 必须容忍它。
SELECT p.`id`, p.`phrase_name`, p.`clause_ref`
FROM `qlzg_phrase` p
WHERE p.`tenant_id` = 0
  AND NOT EXISTS(SELECT 1
                 FROM `qlzg_standard` s
                          JOIN `qlzg_standard_clause` c ON c.`standard_id` = s.`id` AND c.`deleted` = 0
                 WHERE s.`deleted` = 0
                   AND p.`clause_ref` LIKE CONCAT('%', s.`standard_code`, '%')
                   AND p.`clause_ref` LIKE CONCAT('%', c.`clause_no`, '%'));

-- 3.9 每节几条：核对分布，合计应当是 56
--     期望：S01=2 S02=3 S03=4 S04=3 S05=2 S06=3 S07=2 S07-1=2 S07-2=1 S07-3=1
--           S07-4=1 S07-5=1 S07A=5 S07B=4 S08=2 S08-1=2 S09=4 S10=3 S11=4
--           S12=3 S13=1 S14=1 S15=2
SELECT `section_code`, COUNT(*) AS `条数`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0
GROUP BY `section_code`
ORDER BY `section_code`;

-- 3.10 带触发条件的应当是 10 条，且每条的条件数不超过 1
--      🔴 本批种子里没有一条配了两个条件：两个条件同时命中的概率太低，
--         而「全命中才加分」那道门会让它恒不加分。
--         真要多条件，等机构自己在管理页上配 —— 那时它看得见「因为：…」那句解释
SELECT COUNT(*) AS `3.10 带触发条件的条数（期望 10）`,
       SUM(CASE WHEN JSON_LENGTH(`trigger_expr`) > 1 THEN 1 ELSE 0 END) AS `多条件的条数（期望 0）`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0
  AND JSON_LENGTH(`trigger_expr`) > 0;

-- 3.11 用了哪些触发键与触发值，逐条列出来人工核对
--      期望的键只有 right_type / usage / decoration / area_type 四个，
--      期望的值只有 划拨 / 租赁 / 出让 / 商业 / 工业 / 办公 / 毛坯 / USABLE / NET
SELECT p.`id`,
       p.`phrase_name`,
       p.`section_code`,
       jt.`k`                                                            AS `键`,
       JSON_UNQUOTE(JSON_EXTRACT(p.`trigger_expr`, CONCAT('$."', jt.`k`, '"'))) AS `值`
FROM `qlzg_phrase` p
         JOIN JSON_TABLE(JSON_KEYS(p.`trigger_expr`), '$[*]'
     COLUMNS (`k` VARCHAR(64) PATH '$')) jt
WHERE p.`tenant_id` = 0
  AND JSON_LENGTH(p.`trigger_expr`) > 0
ORDER BY p.`id`;

-- 3.12 第 1.2 节那段列注释确实落库了，期望 0
--      🔴 判据是「注释里还残留着 purpose 当例子」，不是「注释里有没有 purpose 这个词」——
--         改正后的注释里 purpose 仍然出现一次，是在说「原来那个例子错了」。
--         所以这里比的是旧例子那个整串。
SELECT COUNT(*) AS `3.12 trigger_expr 注释仍是旧例子的行数（期望 0）`
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_phrase'
  AND COLUMN_NAME = 'trigger_expr'
  AND COLUMN_COMMENT LIKE '%"purpose":"抵押"%';

-- 3.13 clause_ref 列的注释里没有变问号，期望 0
--      🔴 这一条查的是【本机 mysql 客户端的默认字符集】那个坑有没有再次发生：
--         不带 --default-character-set=utf8mb4 跑，中文会静默变成 ?，
--         而 ? 恰好是「这里原来有个表情符号」丢失后的样子，两者肉眼不可分。
--         本脚本的 COMMENT 刻意一个表情符号都没有，所以出现 ? 就只可能是字符集错了。
SELECT COUNT(*) AS `3.13 本脚本两列注释里出现问号的行数（期望 0）`
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'qlzg_phrase'
  AND COLUMN_NAME IN ('clause_ref', 'trigger_expr')
  AND COLUMN_COMMENT LIKE '%?%';
