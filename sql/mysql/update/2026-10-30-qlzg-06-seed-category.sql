-- =====================================================================================
-- 启凌智估（qlzg）I0 增量脚本 06／09：品类种子数据（住宅抵押 + 五要素 JSON）
--
-- 🔴 前置依赖（必须按序跑，见 §10.10 纪律 1）
--   2026-10-30-qlzg-03-core-tables.sql        （qlzg_category）
--   2026-10-30-qlzg-05-review-standard.sql    （qlzg_standard / qlzg_standard_clause）
-- 🔴 跑完必须重启后端（§10.10 纪律 2）。
--
-- -------------------------------------------------------------------------------------
-- 本脚本灌什么
--
-- §8.1 的「品类五要素」里，要素 ① 准则包的事实源是 qlzg_standard + qlzg_standard_clause，
-- 由 qlzg_category.standard_codes 关联。所以「灌品类」必然连带「灌准则」——
-- 少了后者，standard_codes 就是一串指向空气的字符串，而 §8.2 那棵
-- 「qlzg_report_section ← qlzg_category.section_schema ← qlzg_standard_clause」的树
-- 从第三层起就断了。R01 / R05 / R21–R30 的 clause_ref 也全部无处解析。
--
-- 因此本脚本 = qlzg_standard（8 行）+ qlzg_standard_clause（约 40 行）+ qlzg_category（1 行）。
--
-- -------------------------------------------------------------------------------------
-- 🔴 三处刻意的处置，改动本脚本前必须先读完
--
-- 【处置 1】clause_text 一律留 NULL，不灌条款原文
--
--   §4.2.2 末尾有一条明令：「灌准则库前必须查原文核对，不能照抄二手汇编」；
--   §4.2.3 的附件清单也标了「⚠️ 未取到准则原文条款号，实施前需核对」。
--   实现方案里的条款内容都是**二手汇编转述**，把它当原文写进 clause_text，
--   等于让一份要保存 30 年、要在司法质询时自证的档案里存一段**谁也核对不出处的「法条」**。
--   这比留空恶劣得多：留空是「还没录」，写错是「录了假的」，而后者在档案里看起来和真的一模一样。
--
--   所以：clause_no / clause_item / clause_title / is_mandatory / bound_rule_codes 照灌
--   （这些是结构与归属，方案里逐条给全了，且不涉及原文措辞），
--   clause_text 留空，由执业专家从官方文本录入。
--
--   🔴 留空的直接后果，必须知道：G-04 的「引用已废止准则」判定**不受影响**
--   （它只比 effective_from / effective_until / superseded_by），
--   但 §11.9.2.1 法定评估降级弹层里那段「逐条列出法定评估的程序要求原文」
--   与 R26 的三段受限披露文本**在 clause_text 补齐之前是空的**。
--   这两处都必须在 clause_text 录入后才允许上线——它们是直接呈现给用户当法律依据的文字。
--
-- 【处置 2】第十四条的项号以 §4.2.3 为准，§11.9 里对不上的三处已归一
--
--   §4.2.3 被方案自己标为「产品的 Schema 事实源」，它给出的是 (一)–(十四) 共 14 项，逐项对应。
--   而 §11.9 的规则表里有三处引用了这个区间之外的项号：
--     R21 写「第十四条(一)(十五)」、R29 写「第十四条(十五)」、R12 写「第十四条(六)(十二)」。
--   同一个事实在两处长度不同——这正是 §13.2 末尾批评的那类矛盾：
--   「它让『以哪一处为准』变成一件需要猜的事」。
--
--   归一口径（按 §4.2.3 的逐项对应关系）：
--     R21「委托人及报告使用人非空」    → 第十四条(一)        （(十五) 不存在，删）
--     R29「使用限制说明齐备」          → 第十四条(十二)      （报告使用限制说明 = 第 12 项）
--     R12「基准日 ≤ 报告日」           → 第十四条(五)(十三)  （评估基准日 = 第 5 项，报告日 = 第 13 项）
--   🔴 归一的结果同步写进脚本 07 的 clause_ref 列，两处必须一致。
--   不归一的后果：clause_ref 解析不到 qlzg_standard_clause 的任何一行，
--   而 G-04 与准则条款树（I19）都靠这个字符串做 join——查不到不会报错，只会静默少一条校验。
--
-- 【处置 3】material_checklist 的项码列名统一用 item_code
--
--   §11.1.4 的 JSON 示例用的是 "code"，而 §10.2 的可执行形式写的是「item_code 集合」，
--   qlzg_material 那一侧的列名也是 checklist_item_code。三处两个名字。
--   统一取 item_code：它与 qlzg_material.checklist_item_code 同名，
--   缺件检测那个集合差（§11.1.4）两侧字段名对得上，读代码的人不用在脑子里做一次映射。
--
-- -------------------------------------------------------------------------------------
-- 🔴 关于 param_schema 里那个 scope 键（方案未定义，本脚本新增）
--
-- §8.1 说 param_schema 声明「该品类有哪些 param_key」，§10.2 又说
-- 「哪些 key 进 qlzg_subject_index 投影由 param_schema 里的 indexed=true 决定」，
-- 而 §10.4 说 qlzg_report_field.field_key「由 param_schema / section_schema 声明」。
-- 三句话合起来意味着 param_schema 是**一本共用字典**，里面同时住着三类东西：
--   标的属性（进 qlzg_subject.attrs，indexed=true 的再投影进 qlzg_subject_index）
--   测算参数（进 qlzg_param，按 param_key + 四维查）
--   报告字段（进 qlzg_report_field，闸 A 与 R06/R07/R18/R19 判定的就是它的渲染值）
-- 但「一个 key 属于哪一类」方案没说，而 indexed 这个标记只对第一类有意义——
-- 给一个测算参数标 indexed=true 是没有对应行为的（它根本不在 subject.attrs 里）。
-- 所以本脚本给每一项加一个 scope 键把这件事说清楚：SUBJECT_ATTR / PARAM / REPORT_FIELD。
-- 🔴 消费方（I1 的投影逻辑、I3 的参数查表、I4 的字段渲染）必须按 scope 分派，
--    不要靠 key 名前缀去猜。
-- =====================================================================================

SET NAMES utf8mb4;

-- -------------------------------------------------------------------------------------
-- 零、幂等：重跑本脚本不产生重复行
--
-- 🔴 这三张表的种子行都带**显式主键**（qlzg_standard 1–8、qlzg_standard_clause 101–307、
--    qlzg_category 1），所以重跑第二遍必然撞 PRIMARY。
--
-- 【为什么用硬删而不是软删或 ON DUPLICATE KEY UPDATE】
--   ① 不能用软删：这三张表的唯一键都不含 deleted（qlzg_category 的 uk_category_code、
--      qlzg_standard 的 uk_standard_code），软删掉的行仍占着键，新行插不进去。
--      脚本 07 的头部把这条踩过的坑写全了，同一件事不在这里重复。
--   ② 不必用 ON DUPLICATE KEY UPDATE：qlzg_standard_clause 有 18 列 × 约 33 行，
--      写一遍更新子句比写一遍 VALUES 还长，而它换来的好处（id 稳定）在这里不需要——
--      🔴 本脚本给的就是**固定 id**，删掉重插之后 id 一模一样，
--      qlzg_standard_clause.standard_id 与 qlzg_project.category_id 这些引用自动还对得上。
--   ③ 硬删的范围严格限定 tenant_id = 0（平台预置）。
--      机构自己灌的内部制度准则、自建品类（tenant_id <> 0）一行都不动。
--
-- ⚠️ 顺序：先删 clause 再删 standard（clause.standard_id 指向 standard），
--    虽然本仓这几张表**没有建外键约束**（与全仓一致，靠代码维护），
--    但按依赖反序删是习惯问题——将来若真加了外键，这段不用改。
-- -------------------------------------------------------------------------------------
DELETE FROM `qlzg_standard_clause` WHERE `tenant_id` = 0;
DELETE FROM `qlzg_standard` WHERE `tenant_id` = 0;
DELETE FROM `qlzg_category` WHERE `tenant_id` = 0;

-- -------------------------------------------------------------------------------------
-- 一、准则（qlzg_standard）
--
-- law_domain_priority 取 §4.7 的 1–6：1 法律 / 2 国资·证券强制法 / 3 中评协执业准则
--                                    / 4 专业规范 / 5 专家指引 / 6 机构内部制度
-- 🔴 优先级 5 的规则在代码层面禁止配 BLOCK（§11.9.1 纪律 2，配置期校验）。
--    本脚本不灌任何优先级 5 的准则——专家指引只作参数取值参考（§4.2.2 末行），
--    而住宅抵押品类 MVP 用不到它们做校验依据。
--
-- 🔴 effective_until 默认 9999-12-31 = 现行。G-04 拿 report_date 与这一列比对。
--    〔2026〕5/6/7 号那三份 2027-01-01 生效的新版**不在本脚本里**：
--    它们随 G-04（I19）一起灌，因为那时才需要 superseded_by 链与「即将失效」的 WARN 分支。
--    提前灌会让 MVP 期的 R21–R30 在 clause_ref 解析时多出一批没有条款行的准则。
-- -------------------------------------------------------------------------------------

INSERT INTO `qlzg_standard`
(`id`, `standard_code`, `standard_name`, `standard_type`, `issuing_body`, `issued_at`,
 `effective_from`, `effective_until`, `superseded_by`, `supersedes`, `law_domain_priority`,
 `full_text_file_id`, `status`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
-- 优先级 1：法律。R13/R14 的资质与签名人数判定、R45 的档案年限都由它来
(1, '资产评估法', '中华人民共和国资产评估法', 'LAW', '全国人民代表大会常务委员会', '2016-07-02',
 '2016-12-01', '9999-12-31', NULL, NULL, 1,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 3：中评协执业准则。〔2018〕35号 是报告章节 Schema 的事实源（§4.2.3）
(2, '中评协〔2018〕35号', '资产评估执业准则——资产评估报告', 'ASSOC_STANDARD', '中国资产评估协会', '2018-10-09',
 '2019-01-01', '9999-12-31', NULL, NULL, 3,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 3：基本准则，价值类型定义与基本程序的出处（R24 的「定义」那一半）
(3, '财资〔2017〕43号', '资产评估基本准则', 'ASSOC_STANDARD', '财政部', '2017-08-22',
 '2017-10-01', '9999-12-31', NULL, NULL, 3,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 3：程序准则。R26 三段受限披露的「替代程序」一段与它相关。
-- 🔴 2027-01-01 起被〔2026〕5号取代——那一行随 I19 灌，届时本行的 superseded_by 要回填
(4, '中评协〔2018〕36号', '资产评估执业准则——资产评估程序', 'ASSOC_STANDARD', '中国资产评估协会', '2018-10-09',
 '2019-01-01', '9999-12-31', NULL, NULL, 3,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 3：不动产准则，与 GB/T 50291 交叉
(5, '中评协〔2017〕38号', '资产评估执业准则——不动产', 'ASSOC_STANDARD', '中国资产评估协会', '2017-09-05',
 '2017-10-01', '9999-12-31', NULL, NULL, 3,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 3：委托合同准则。material_checklist 里 ENTRUST_CONTRACT 那一项的 law_basis
(6, '中评协〔2017〕33号', '资产评估执业准则——委托合同', 'ASSOC_STANDARD', '中国资产评估协会', '2017-09-05',
 '2017-10-01', '9999-12-31', NULL, NULL, 3,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 3：档案准则。qlzg_archive.retention_years 的 15/30 年分档由法第 29 条定，
-- 具体归档清单由本准则定（R45 的判定对象）
(7, '中评协〔2018〕37号', '资产评估执业准则——资产评估档案', 'ASSOC_STANDARD', '中国资产评估协会', '2018-10-09',
 '2019-01-01', '9999-12-31', NULL, NULL, 3,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0),

-- 优先级 4：专业规范。R03/R06/R07/R18/R19/R20 的判定依据
-- 🔴 GB/T 50291 的版本号方案里没有核实到（§4.1 只写了标准号），issued_at 留 NULL 而不是猜一个日期
(8, 'GB/T 50291', '房地产估价规范', 'NATIONAL_STANDARD', '住房和城乡建设部', NULL,
 NULL, '9999-12-31', NULL, NULL, 4,
 NULL, 1, '1', NOW(), '1', NOW(), b'0', 0);

-- -------------------------------------------------------------------------------------
-- 二、准则条款（qlzg_standard_clause）
--
-- 🔴 level=1 是「条」，level=2 是「项」。parent_clause_id 指回同表的「条」行。
-- 🔴 is_mandatory：「应当」/「须」= 1，「可以」/「宜」= 0。
--    这一列直接决定由它派生的规则能不能配 BLOCK（§10.6）——
--    is_mandatory=0 的条款派生出 BLOCK 级规则，在配置期就该被拒。
-- 🔴 bound_rule_codes 是反向索引：从条款查「哪些规则在守它」。
--    它与 qlzg_review_rule.clause_ref 是同一个事实的两份拷贝，
--    改一边必须改另一边（脚本 07 是那一边）。
-- -------------------------------------------------------------------------------------

-- ---------- 《资产评估法》----------
INSERT INTO `qlzg_standard_clause`
(`id`, `standard_id`, `clause_no`, `clause_item`, `clause_title`, `clause_text`,
 `parent_clause_id`, `level`, `sort`, `is_mandatory`, `bound_rule_codes`, `bound_field_keys`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(101, 1, '第三条', NULL, '法定评估业务的范围', NULL, NULL, 1, 3, 1,
 JSON_ARRAY('R14'), NULL, '1', NOW(), '1', NOW(), b'0', 0),
(102, 1, '第二十六条', NULL, '应当选择两种以上评估方法并综合分析', NULL, NULL, 1, 26, 1,
 JSON_ARRAY('R02', 'R08', 'R11', 'R15', 'R48'), JSON_ARRAY('method_codes'), '1', NOW(), '1', NOW(), b'0', 0),
(103, 1, '第二十七条', NULL, '报告须至少两名承办评估专业人员签名并加盖机构印章', NULL, NULL, 1, 27, 1,
 JSON_ARRAY('R13'), JSON_ARRAY('sign_count'), '1', NOW(), '1', NOW(), b'0', 0),
(104, 1, '第二十八条', NULL, '法定评估须至少两名评估师承办', NULL, NULL, 1, 28, 1,
 JSON_ARRAY('R13', 'R14'), JSON_ARRAY('sign_count'), '1', NOW(), '1', NOW(), b'0', 0),
(105, 1, '第二十九条', NULL, '评估档案保存期限（不少于十五年，法定评估不少于三十年）', NULL, NULL, 1, 29, 1,
 JSON_ARRAY('R45'), NULL, '1', NOW(), '1', NOW(), b'0', 0),
(106, 1, '第三十条', NULL, '委托人应当提供必要资料并对真实性负责', NULL, NULL, 1, 30, 1,
 JSON_ARRAY('R17'), NULL, '1', NOW(), '1', NOW(), b'0', 0);

-- ---------- 中评协〔2018〕35号《资产评估报告》----------
-- 第七条：程序受限须披露。R17 / R26 / R48 三条 BLOCK 的共同依据
INSERT INTO `qlzg_standard_clause`
(`id`, `standard_id`, `clause_no`, `clause_item`, `clause_title`, `clause_text`,
 `parent_clause_id`, `level`, `sort`, `is_mandatory`, `bound_rule_codes`, `bound_field_keys`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(201, 2, '第七条', NULL, '评估程序受限时应当披露受限情况、处理方式及对结论的影响', NULL,
 NULL, 1, 7, 1, JSON_ARRAY('R17', 'R26', 'R48'), NULL, '1', NOW(), '1', NOW(), b'0', 0),
(202, 2, '第十一条', NULL, '资产评估报告的构成（标题、编号、目录、声明、摘要、正文、附件）', NULL,
 NULL, 1, 11, 1, JSON_ARRAY('R01', 'R05'), NULL, '1', NOW(), '1', NOW(), b'0', 0),
-- 第十四条：报告正文 14 项。先建「条」这一行当父节点
(203, 2, '第十四条', NULL, '资产评估报告正文应当包括下列内容', NULL,
 NULL, 1, 14, 1, JSON_ARRAY('R01', 'R05'), NULL, '1', NOW(), '1', NOW(), b'0', 0);

-- 第十四条 (一)–(十四)：§4.2.3 那张表逐行搬过来，项号与序数一一对应
INSERT INTO `qlzg_standard_clause`
(`id`, `standard_id`, `clause_no`, `clause_item`, `clause_title`, `clause_text`,
 `parent_clause_id`, `level`, `sort`, `is_mandatory`, `bound_rule_codes`, `bound_field_keys`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(211, 2, '第十四条', '(一)', '委托人及其他报告使用人', NULL, 203, 2, 1, 1,
 JSON_ARRAY('R21'), JSON_ARRAY('client_name', 'report_users'), '1', NOW(), '1', NOW(), b'0', 0),
(212, 2, '第十四条', '(二)', '评估目的', NULL, 203, 2, 2, 1,
 JSON_ARRAY('R22'), JSON_ARRAY('purpose'), '1', NOW(), '1', NOW(), b'0', 0),
(213, 2, '第十四条', '(三)', '评估对象和评估范围', NULL, 203, 2, 3, 1,
 JSON_ARRAY('R23'), JSON_ARRAY('subject_desc', 'valuation_scope', 'building_area', 'right_type'), '1', NOW(), '1', NOW(), b'0', 0),
(214, 2, '第十四条', '(四)', '价值类型', NULL, 203, 2, 4, 1,
 JSON_ARRAY('R24'), JSON_ARRAY('value_type'), '1', NOW(), '1', NOW(), b'0', 0),
(215, 2, '第十四条', '(五)', '评估基准日', NULL, 203, 2, 5, 1,
 JSON_ARRAY('R12'), JSON_ARRAY('base_date'), '1', NOW(), '1', NOW(), b'0', 0),
(216, 2, '第十四条', '(六)', '评估依据', NULL, 203, 2, 6, 1,
 JSON_ARRAY('R25'), JSON_ARRAY('basis_law', 'basis_standard', 'basis_ownership', 'basis_pricing'), '1', NOW(), '1', NOW(), b'0', 0),
(217, 2, '第十四条', '(七)', '评估方法', NULL, 203, 2, 7, 1,
 JSON_ARRAY('R02', 'R08', 'R09'), JSON_ARRAY('method_codes', 'determination_reason'), '1', NOW(), '1', NOW(), b'0', 0),
(218, 2, '第十四条', '(八)', '评估程序实施过程和情况', NULL, 203, 2, 8, 1,
 JSON_ARRAY('R26', 'R48'), JSON_ARRAY('survey_time', 'surveyor', 'procedure_limitation'), '1', NOW(), '1', NOW(), b'0', 0),
(219, 2, '第十四条', '(九)', '评估假设', NULL, 203, 2, 9, 1,
 JSON_ARRAY('R27'), JSON_ARRAY('assumption'), '1', NOW(), '1', NOW(), b'0', 0),
(220, 2, '第十四条', '(十)', '评估结论', NULL, 203, 2, 10, 1,
 JSON_ARRAY('R06', 'R07', 'R35'), JSON_ARRAY('total_price', 'unit_price', 'amount_in_words'), '1', NOW(), '1', NOW(), b'0', 0),
(221, 2, '第十四条', '(十一)', '特别事项说明', NULL, 203, 2, 11, 1,
 JSON_ARRAY('R28', 'R47'), JSON_ARRAY('special_matters'), '1', NOW(), '1', NOW(), b'0', 0),
(222, 2, '第十四条', '(十二)', '报告使用限制说明', NULL, 203, 2, 12, 1,
 JSON_ARRAY('R29'), JSON_ARRAY('usage_restriction', 'valid_period'), '1', NOW(), '1', NOW(), b'0', 0),
(223, 2, '第十四条', '(十三)', '资产评估报告日', NULL, 203, 2, 13, 1,
 JSON_ARRAY('R30'), JSON_ARRAY('report_date'), '1', NOW(), '1', NOW(), b'0', 0),
(224, 2, '第十四条', '(十四)', '评估专业人员签名与机构印章', NULL, 203, 2, 14, 1,
 JSON_ARRAY('R13', 'R14'), JSON_ARRAY('sign_count', 'seal'), '1', NOW(), '1', NOW(), b'0', 0);

-- 第十六条 / 第十八条 / 第二十条：三条「实体要求」，各自派生一条 BLOCK
INSERT INTO `qlzg_standard_clause`
(`id`, `standard_id`, `clause_no`, `clause_item`, `clause_title`, `clause_text`,
 `parent_clause_id`, `level`, `sort`, `is_mandatory`, `bound_rule_codes`, `bound_field_keys`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(231, 2, '第十六条', NULL, '评估目的应当唯一', NULL, NULL, 1, 16, 1,
 JSON_ARRAY('R22'), JSON_ARRAY('purpose'), '1', NOW(), '1', NOW(), b'0', 0),
(232, 2, '第十八条', NULL, '应当说明选择价值类型的理由并给出价值类型的定义', NULL, NULL, 1, 18, 1,
 JSON_ARRAY('R24'), JSON_ARRAY('value_type', 'value_type_definition', 'value_type_reason'), '1', NOW(), '1', NOW(), b'0', 0),
(233, 2, '第二十条', NULL, '评估依据应当说明法律法规依据、准则依据、权属依据、取价依据四类', NULL, NULL, 1, 20, 1,
 JSON_ARRAY('R25', 'R31', 'R36', 'R47'),
 JSON_ARRAY('basis_law', 'basis_standard', 'basis_ownership', 'basis_pricing'), '1', NOW(), '1', NOW(), b'0', 0);

-- ---------- GB/T 50291《房地产估价规范》----------
-- 🔴 条款号一律留 NULL：§4.1 引的是「8.0.1」「8.0.2」「8.0.3」这类节号，
--    而 §4.2.3 的附件清单明写「⚠️ 未取到准则原文条款号，实施前需核对」。
--    clause_no 是 NOT NULL 列，所以这里填节号原文（8.0.1 等）而不是编一个「第X条」。
--    填错条款号的后果与处置 1 同理：档案里出现一个查无实据的法条定位。
INSERT INTO `qlzg_standard_clause`
(`id`, `standard_id`, `clause_no`, `clause_item`, `clause_title`, `clause_text`,
 `parent_clause_id`, `level`, `sort`, `is_mandatory`, `bound_rule_codes`, `bound_field_keys`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(301, 8, '8.0.1', NULL, '报告四性（全面性、公正性、准确性、概括性）', NULL, NULL, 1, 1, 1,
 JSON_ARRAY('R17'), NULL, '1', NOW(), '1', NOW(), b'0', 0),
(302, 8, '8.0.2', NULL, '估价报告的八项构成', NULL, NULL, 1, 2, 1,
 JSON_ARRAY('R01', 'R05'), NULL, '1', NOW(), '1', NOW(), b'0', 0),
(303, 8, '8.0.3', NULL, '成片多宗且单宗价值较低时结果报告可用表格形式', NULL, NULL, 1, 3, 0,
 NULL, NULL, '1', NOW(), '1', NOW(), b'0', 0),
-- 抵押估价专属两节。R20 判定「两节必须存在且正文非空」
(304, 8, '抵押估价', NULL, '抵押估价报告应当增加变现能力分析与风险分析', NULL, NULL, 1, 4, 1,
 JSON_ARRAY('R20'), JSON_ARRAY('liquidity_analysis', 'risk_analysis'), '1', NOW(), '1', NOW(), b'0', 0),
-- 面积口径与单价口径。R18 / R19 的判定依据
(305, 8, '面积口径', NULL, '建筑面积、套内建筑面积、使用面积的口径应当一致并予声明', NULL, NULL, 1, 5, 1,
 JSON_ARRAY('R18', 'R19'), JSON_ARRAY('building_area', 'area_type', 'unit_price'), '1', NOW(), '1', NOW(), b'0', 0),
-- 报告用字规范。R03（地名/小区名/坐落全文一致）与 R07（大小写金额一致）的判定依据
(306, 8, '用字规范', NULL, '报告用字应当规范、前后一致，金额应当大小写并列', NULL, NULL, 1, 6, 1,
 JSON_ARRAY('R03', 'R07'), JSON_ARRAY('location', 'community_name', 'amount_in_words'), '1', NOW(), '1', NOW(), b'0', 0),
-- 方法选用。法第 26 条在房地产规范里的对应表述（「宜选用两种以上」）
-- 🔴 is_mandatory=0：GB/T 50291 这里是「宜」，而法第 26 条是「应当」。
--    R02 的 BLOCK 资格来自法第 26 条（优先级 1），不来自本条（优先级 4）。
--    把这个区别标出来，是因为 §4.7 的优先级覆盖关系只有在条款级别可见时才不会被误用
(307, 8, '方法选用', NULL, '同一估价对象宜选用两种以上估价方法', NULL, NULL, 1, 7, 0,
 JSON_ARRAY('R02'), JSON_ARRAY('method_codes'), '1', NOW(), '1', NOW(), b'0', 0);

-- -------------------------------------------------------------------------------------
-- 三、品类（qlzg_category）—— 住宅抵押，MVP 唯一品类
--
-- 🔴 五要素逐个落位：
--   ① 准则包        standard_codes      → 上面 8 行 qlzg_standard 的 standard_code
--   ② 章节子树      section_schema      → §8.2 的 14 项主干 + 房地产分支 + 抵押专属两节
--   ③ 方法集        method_codes        → §8.5 的 #1–#4（MVP 四个方法全在房地产）
--   ④ 参数 schema   param_schema        → 见下方逐键说明
--   ⑤ 案例库类型    case_kind + case_recall_layers + case_score_weights
--                                       → §11.2.1 的六层 + §11.2.4 的打分表，逐字搬
--
-- 🔴 category_code 用方案 §10.2 给的那个串：REAL_ESTATE_MORTGAGE_RESIDENTIAL。
--    §11.9 的 R20 判定要点里写的是「品类 = RE_MORTGAGE」——那是缩写，不是码。
--    统一取全称：qlzg_project / qlzg_task / qlzg_phrase / qlzg_feedback / qlzg_progress_stage
--    五张表都用裸 varchar 引它，码一旦有两个写法，这五处的等值判断就各猜一个。
--    🔴 R20 的 expr 里也比全称（脚本 07 已按此写）。
-- -------------------------------------------------------------------------------------

INSERT INTO `qlzg_category`
(`id`, `category_code`, `category_name`, `parent_code`, `subject_type`,
 `standard_codes`, `section_schema`, `method_codes`, `param_schema`,
 `case_kind`, `case_recall_layers`, `case_score_weights`, `material_checklist`,
 `is_statutory_default`, `retention_years`, `status`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(1, 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', '房地产抵押估价（住宅）', NULL, 'REAL_ESTATE',
 -- ① 准则包
 JSON_ARRAY('资产评估法', '中评协〔2018〕35号', '财资〔2017〕43号', '中评协〔2018〕36号',
            '中评协〔2017〕38号', '中评协〔2017〕33号', '中评协〔2018〕37号', 'GB/T 50291'),

 -- ② 章节子树。🔴 schema_version 是 qlzg_template.section_schema_version 绑定的那一串，
 --    改这棵树必须升版本号：qlzg_template_version.section_schema_snapshot 冻结的是某一版，
 --    原地改会让已发布模板的快照与品类当前定义悄悄分叉（§11.17.5）
 JSON_OBJECT(
   'schema_version', 'RE_MORTGAGE_RES-1.0',
   'clause_standard', '中评协〔2018〕35号',
   'nodes', JSON_ARRAY(
     -- ---- 主干 14 项（§4.2.3 逐行）。sort 用 10 的倍数，给品类子节留插入位 ----
     JSON_OBJECT('code', 'S01', 'title', '委托人及其他报告使用人', 'level', 1, 'sort', 10,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(一)',
                 'field_keys', JSON_ARRAY('client_name', 'report_users'),
                 'bound_rules', JSON_ARRAY('R21')),
     JSON_OBJECT('code', 'S02', 'title', '评估目的', 'level', 1, 'sort', 20,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(二)',
                 'field_keys', JSON_ARRAY('purpose'),
                 'bound_rules', JSON_ARRAY('R22')),
     JSON_OBJECT('code', 'S03', 'title', '评估对象和评估范围', 'level', 1, 'sort', 30,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(三)',
                 'field_keys', JSON_ARRAY('subject_desc', 'valuation_scope', 'location',
                                          'community_name', 'building_area', 'area_type', 'right_type', 'cert_no'),
                 'bound_rules', JSON_ARRAY('R23', 'R03')),
     JSON_OBJECT('code', 'S04', 'title', '价值类型', 'level', 1, 'sort', 40,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(四)',
                 'field_keys', JSON_ARRAY('value_type', 'value_type_definition', 'value_type_reason'),
                 'bound_rules', JSON_ARRAY('R24')),
     JSON_OBJECT('code', 'S05', 'title', '评估基准日', 'level', 1, 'sort', 50,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(五)',
                 'field_keys', JSON_ARRAY('base_date'),
                 'bound_rules', JSON_ARRAY('R12')),
     JSON_OBJECT('code', 'S06', 'title', '评估依据', 'level', 1, 'sort', 60,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(六)',
                 'field_keys', JSON_ARRAY('basis_law', 'basis_standard', 'basis_ownership', 'basis_pricing'),
                 'bound_rules', JSON_ARRAY('R25', 'R31')),
     -- 节点 7：评估方法。§8.2 的房地产分支在这里展开成五个子节
     JSON_OBJECT('code', 'S07', 'title', '评估方法', 'level', 1, 'sort', 70,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(七)',
                 'field_keys', JSON_ARRAY('method_codes', 'determination_reason'),
                 'bound_rules', JSON_ARRAY('R02', 'R08', 'R09', 'R11', 'R34'),
                 'children', JSON_ARRAY(
                   JSON_OBJECT('code', 'S07-1', 'title', '市场比较法', 'level', 2, 'sort', 71,
                               'required', false, 'clause_ref', '资产评估法 第二十六条',
                               'method_code', 'MARKET_COMPARISON',
                               'field_keys', JSON_ARRAY('comparable_cases', 'adjustment_chain', 'comparison_result'),
                               'bound_rules', JSON_ARRAY('R31', 'R32', 'R33', 'R34', 'R47', 'R48')),
                   JSON_OBJECT('code', 'S07-2', 'title', '收益法', 'level', 2, 'sort', 72,
                               'required', false, 'clause_ref', '资产评估法 第二十六条',
                               'method_code', 'INCOME_APPROACH',
                               'field_keys', JSON_ARRAY('net_operating_income', 'capitalization_rate', 'income_result'),
                               'bound_rules', JSON_ARRAY('R35', 'R36')),
                   JSON_OBJECT('code', 'S07-3', 'title', '成本法', 'level', 2, 'sort', 73,
                               'required', false, 'clause_ref', '资产评估法 第二十六条',
                               'method_code', 'COST',
                               'field_keys', JSON_ARRAY('replacement_cost', 'condition_rate', 'cost_result'),
                               'bound_rules', JSON_ARRAY('R36')),
                   JSON_OBJECT('code', 'S07-4', 'title', '假设开发法', 'level', 2, 'sort', 74,
                               'required', false, 'clause_ref', '资产评估法 第二十六条',
                               'method_code', 'HYPOTHETICAL_DEVELOPMENT',
                               'field_keys', JSON_ARRAY('development_value', 'development_cost', 'hypo_result'),
                               'bound_rules', JSON_ARRAY('R36')),
                   JSON_OBJECT('code', 'S07-5', 'title', '基准地价修正法', 'level', 2, 'sort', 75,
                               'required', false, 'clause_ref', '资产评估法 第二十六条',
                               'method_code', 'BENCHMARK_LAND_ADJUSTMENT',
                               'field_keys', JSON_ARRAY('benchmark_version', 'benchmark_price', 'land_result'),
                               'bound_rules', JSON_ARRAY('R43')))),
     -- 🔴 抵押专属两节：§8.2 line 3006「节点 7 之后插入的两个品类子节」。
     --    做成 level=1 而不是 S07 的 children：R20 判的是「这两节存在且正文非空」，
     --    而它们是 GB/T 50291 给抵押报告加的**独立部分**，不是某个方法的推导步骤。
     --    sort 76/77 落在 S07(70) 与 S08(80) 之间，就是「节点 7 之后」的字面实现
     JSON_OBJECT('code', 'S07A', 'title', '变现能力分析', 'level', 1, 'sort', 76,
                 'required', true, 'clause_ref', 'GB/T 50291 抵押估价',
                 'field_keys', JSON_ARRAY('liquidity_analysis', 'liquidity_generality', 'liquidity_independence',
                                          'liquidity_divisibility', 'liquidity_expense'),
                 'bound_rules', JSON_ARRAY('R20')),
     JSON_OBJECT('code', 'S07B', 'title', '风险分析', 'level', 1, 'sort', 77,
                 'required', true, 'clause_ref', 'GB/T 50291 抵押估价',
                 'field_keys', JSON_ARRAY('risk_analysis', 'risk_market', 'risk_credit', 'risk_liquidity'),
                 'bound_rules', JSON_ARRAY('R20')),
     -- 节点 8：程序实施过程。房地产分支 = 实地查勘（§8.2 line 2986）
     JSON_OBJECT('code', 'S08', 'title', '评估程序实施过程和情况', 'level', 1, 'sort', 80,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(八)',
                 'field_keys', JSON_ARRAY('procedure_limitation', 'limitation_fact',
                                          'limitation_impact', 'limitation_alternative'),
                 'bound_rules', JSON_ARRAY('R26', 'R48'),
                 'children', JSON_ARRAY(
                   JSON_OBJECT('code', 'S08-1', 'title', '实地查勘', 'level', 2, 'sort', 81,
                               'required', true, 'clause_ref', 'GB/T 50291 8.0.2',
                               'field_keys', JSON_ARRAY('survey_time', 'surveyor', 'survey_location',
                                                        'survey_photo_count', 'survey_record'),
                               'bound_rules', JSON_ARRAY('R17')))),
     JSON_OBJECT('code', 'S09', 'title', '评估假设', 'level', 1, 'sort', 90,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(九)',
                 'field_keys', JSON_ARRAY('assumption', 'assumption_usage_status'),
                 'bound_rules', JSON_ARRAY('R27')),
     JSON_OBJECT('code', 'S10', 'title', '评估结论', 'level', 1, 'sort', 100,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十)',
                 'field_keys', JSON_ARRAY('total_price', 'unit_price', 'amount_in_words', 'currency'),
                 'bound_rules', JSON_ARRAY('R06', 'R07')),
     JSON_OBJECT('code', 'S11', 'title', '特别事项说明', 'level', 1, 'sort', 110,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十一)',
                 'field_keys', JSON_ARRAY('special_matters', 'manual_case_disclosure'),
                 'bound_rules', JSON_ARRAY('R28', 'R47')),
     JSON_OBJECT('code', 'S12', 'title', '报告使用限制说明', 'level', 1, 'sort', 120,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十二)',
                 'field_keys', JSON_ARRAY('usage_restriction', 'valid_period', 'usage_scope'),
                 'bound_rules', JSON_ARRAY('R29')),
     JSON_OBJECT('code', 'S13', 'title', '资产评估报告日', 'level', 1, 'sort', 130,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十三)',
                 'field_keys', JSON_ARRAY('report_date'),
                 'bound_rules', JSON_ARRAY('R30')),
     JSON_OBJECT('code', 'S14', 'title', '评估专业人员签名与机构印章', 'level', 1, 'sort', 140,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十四)',
                 'field_keys', JSON_ARRAY('sign_count', 'signatories', 'seal'),
                 'bound_rules', JSON_ARRAY('R13', 'R14')),
     -- 🔴 附件（§8.2 line 3005）：由 qlzg_material 自动汇编，不是评估师写的正文。
     --    单独一个节点，content_mode 在实例化时落 AUTO_ASSEMBLE；
     --    required=true 是因为缺件要在这里体现，而 R17 判的披露文本进 S09/S12（假设和限制条件）
     JSON_OBJECT('code', 'S15', 'title', '附件', 'level', 1, 'sort', 150,
                 'required', true, 'clause_ref', '中评协〔2018〕35号 第十一条',
                 'field_keys', JSON_ARRAY('attachment_list'),
                 'bound_rules', JSON_ARRAY('R17'))
   )
 ),

 -- ③ 方法集。§8.5 的 #1–#4 全部属房地产且全部在 I3（MVP）
 -- 🔴 forbidden 里放 DISCOUNTED_CASH_FLOW：§8.3 明写 DiscountRateBuilder 与 CashFlowEngine
 --    MVP 不实现（I16/I17）。把它们列进 forbidden 而不是 simply 不列进 allowed，
 --    是为了让方法选择器能给出「本平台当前不支持，将于后续版本提供」的明确提示，
 --    而不是让评估师在 allowed 里找不到、以为是自己的品类配错了
 JSON_OBJECT(
   'allowed', JSON_ARRAY('MARKET_COMPARISON', 'INCOME_APPROACH', 'COST', 'HYPOTHETICAL_DEVELOPMENT'),
   'recommended', JSON_ARRAY('MARKET_COMPARISON', 'INCOME_APPROACH'),
   'forbidden', JSON_ARRAY('DCF_FCFF', 'DCF_FCFE', 'LISTED_COMPANY_COMPARISON', 'TRANSACTION_CASE_COMPARISON')
 ),

 -- ④ 参数 schema。🔴 scope 键的由来见本脚本头部「关于 param_schema 里那个 scope 键」
 -- indexed=true 只对 scope=SUBJECT_ATTR 有意义：它决定这个 key 是否投影进 qlzg_subject_index，
 -- 而 R01–R48 只查那张窄表、不查 JSON（§10.2）。
 -- 🔴 scale + rounding 逐键声明，是 D5「同输入两次跑结果 bit 级一致」的前提（§10.5 纪律 1）：
 --    全程 BigDecimal、显式 scale 与 RoundingMode，禁止 double/float 出现在测算路径上
 JSON_ARRAY(
   -- ---- 标的属性（scope=SUBJECT_ATTR）：进 qlzg_subject.attrs，indexed 的再投影 ----
   JSON_OBJECT('key', 'building_area', 'label', '建筑面积', 'type', 'DECIMAL', 'unit', '㎡',
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true, 'scale', 2, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 1, 'max', 100000)),
   JSON_OBJECT('key', 'usable_area', 'label', '套内建筑面积', 'type', 'DECIMAL', 'unit', '㎡',
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true, 'scale', 2, 'rounding', 'HALF_UP'),
   JSON_OBJECT('key', 'area_type', 'label', '面积口径', 'type', 'ENUM', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               'options', JSON_ARRAY('BUILDING', 'USABLE', 'NET'),
               -- 🔴 R18/R19 判「口径一致」，靠的就是这一列有值且与单价口径相同
               'default_strategy', 'PROMPT_USER'),
   JSON_OBJECT('key', 'land_area', 'label', '土地面积', 'type', 'DECIMAL', 'unit', '㎡',
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true, 'scale', 2, 'rounding', 'HALF_UP'),
   JSON_OBJECT('key', 'usable_area_ratio', 'label', '得房率', 'type', 'DECIMAL', 'unit', '%',
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.3, 'max', 1.0)),
   JSON_OBJECT('key', 'location', 'label', '坐落', 'type', 'STRING', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               -- 🔴 R03 的比对基准之一。indexed 是为了让同坐落的案例能被 SQL 召回
               'default_strategy', 'FROM_MATERIAL'),
   JSON_OBJECT('key', 'community_name', 'label', '小区名', 'type', 'STRING', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               'default_strategy', 'FROM_MATERIAL'),
   JSON_OBJECT('key', 'city_code', 'label', '城市', 'type', 'STRING', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true),
   JSON_OBJECT('key', 'district_code', 'label', '区县', 'type', 'STRING', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true),
   JSON_OBJECT('key', 'right_type', 'label', '权利性质', 'type', 'ENUM', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               'options', JSON_ARRAY('出让', '划拨', '租赁'),
               -- 🔴 R23 判「范围里的权利类型必须与 subject.attrs.right_type 一致」
               'default_strategy', 'PROMPT_USER'),
   JSON_OBJECT('key', 'usage', 'label', '规划用途', 'type', 'ENUM', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               'options', JSON_ARRAY('住宅', '商业', '办公', '工业')),
   JSON_OBJECT('key', 'built_year', 'label', '建成年份', 'type', 'INT', 'unit', '年',
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               'range', JSON_OBJECT('min', 1900, 'max', 2100)),
   JSON_OBJECT('key', 'floor_no', 'label', '所在楼层', 'type', 'INT', 'unit', '层',
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true),
   JSON_OBJECT('key', 'total_floor', 'label', '总层数', 'type', 'INT', 'unit', '层',
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true),
   JSON_OBJECT('key', 'orientation', 'label', '朝向', 'type', 'ENUM', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true,
               'options', JSON_ARRAY('东', '南', '西', '北', '东南', '东北', '西南', '西北', '南北')),
   JSON_OBJECT('key', 'decoration', 'label', '装修状况', 'type', 'ENUM', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', true,
               'options', JSON_ARRAY('毛坯', '简装', '精装', '豪装')),
   JSON_OBJECT('key', 'cert_no', 'label', '不动产权证号', 'type', 'STRING', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', true, 'indexed', true,
               'default_strategy', 'FROM_MATERIAL'),
   JSON_OBJECT('key', 'geo_location', 'label', '经纬度', 'type', 'GEO', 'unit', NULL,
               'scope', 'SUBJECT_ATTR', 'required', false, 'indexed', false,
               -- 🔴 不进投影：R33 的空间距离走 MySQL 8 的 ST_Distance_Sphere，
               --    而 qlzg_subject_index 只有 attr_value_str / attr_value_num 两个标量列，
               --    存不下一个点。硬塞进去等于让 R33 去解析字符串，那正是 §1.6 铁律 1 要防的事
               'default_strategy', 'FROM_SURVEY'),

   -- ---- 测算参数（scope=PARAM）：进 qlzg_param，按 param_key + 四维查（§10.3）----
   JSON_OBJECT('key', 'capitalization_rate', 'label', '资本化率', 'type', 'DECIMAL', 'unit', '%',
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.01, 'max', 0.30),
               'default_strategy', 'FROM_PARAM_LIB'),
   JSON_OBJECT('key', 'vacancy_rate', 'label', '空置率', 'type', 'DECIMAL', 'unit', '%',
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0, 'max', 1),
               'default_strategy', 'FROM_PARAM_LIB'),
   JSON_OBJECT('key', 'operating_expense_ratio', 'label', '运营费用率', 'type', 'DECIMAL', 'unit', '%',
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0, 'max', 1),
               'default_strategy', 'FROM_PARAM_LIB'),
   JSON_OBJECT('key', 'replacement_cost', 'label', '建筑物重置单价', 'type', 'DECIMAL', 'unit', '元/㎡',
               'scope', 'PARAM', 'required', false, 'scale', 2, 'rounding', 'HALF_UP',
               'default_strategy', 'FROM_PARAM_LIB'),
   JSON_OBJECT('key', 'economic_life', 'label', '经济耐用年限', 'type', 'INT', 'unit', '年',
               'scope', 'PARAM', 'required', false,
               'range', JSON_OBJECT('min', 20, 'max', 100),
               'default_strategy', 'FROM_PARAM_LIB'),
   JSON_OBJECT('key', 'condition_rate_method', 'label', '成新率确定方法', 'type', 'ENUM', 'unit', NULL,
               'scope', 'PARAM', 'required', false,
               'options', JSON_ARRAY('YEAR', 'OBSERVE', 'RESTORATION_COST'),
               -- 🔴 R44 判「成新率方法必须写明」，机器设备品类是 BLOCK；
               --    住宅品类下这一项走成本法时才需要，所以 required=false
               'default_strategy', 'PROMPT_USER'),
   JSON_OBJECT('key', 'benchmark_version', 'label', '基准地价版本号', 'type', 'STRING', 'unit', NULL,
               'scope', 'PARAM', 'required', false,
               -- 🔴 R43：基准地价 3–5 年更新一次，不写版本号等于结论无法复核
               'default_strategy', 'PROMPT_USER'),
   -- 比较法修正链的五步系数（§8.3 AdjustmentChain 的 MVP 实例，顺序敏感）
   JSON_OBJECT('key', 'adj_transaction', 'label', '交易情况修正系数', 'type', 'DECIMAL', 'unit', NULL,
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.5, 'max', 2.0), 'chain_step', 1),
   JSON_OBJECT('key', 'adj_market_time', 'label', '市场状况（时点）修正系数', 'type', 'DECIMAL', 'unit', NULL,
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.5, 'max', 2.0), 'chain_step', 2),
   JSON_OBJECT('key', 'adj_location', 'label', '区位因素修正系数', 'type', 'DECIMAL', 'unit', NULL,
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.5, 'max', 2.0), 'chain_step', 3),
   JSON_OBJECT('key', 'adj_physical', 'label', '实物因素修正系数', 'type', 'DECIMAL', 'unit', NULL,
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.5, 'max', 2.0), 'chain_step', 4),
   JSON_OBJECT('key', 'adj_equity', 'label', '权益因素修正系数', 'type', 'DECIMAL', 'unit', NULL,
               'scope', 'PARAM', 'required', false, 'scale', 4, 'rounding', 'HALF_UP',
               'range', JSON_OBJECT('min', 0.5, 'max', 2.0), 'chain_step', 5),

   -- ---- 报告字段（scope=REPORT_FIELD）：进 qlzg_report_field，闸 A 与 R06/R07 判定其渲染值 ----
   -- 🔴 这三项是 R06「金额自洽」的判定对象，而 R06 比的是**渲染值**不是 calc_result 原始值
   --    （§11.9 R06：防止「算得对、抄错了」）。所以它们必须独立成键，不能复用测算参数的 key
   JSON_OBJECT('key', 'total_price', 'label', '评估总价', 'type', 'DECIMAL', 'unit', '元',
               'scope', 'REPORT_FIELD', 'required', true, 'scale', 2, 'rounding', 'HALF_UP',
               'field_kind', 'AMOUNT'),
   JSON_OBJECT('key', 'unit_price', 'label', '评估单价', 'type', 'DECIMAL', 'unit', '元/㎡',
               'scope', 'REPORT_FIELD', 'required', true, 'scale', 2, 'rounding', 'HALF_UP',
               'field_kind', 'AMOUNT'),
   JSON_OBJECT('key', 'amount_in_words', 'label', '总价大写', 'type', 'STRING', 'unit', NULL,
               'scope', 'REPORT_FIELD', 'required', true,
               -- 🔴 R07：中文大写金额解析回数值与小写比对，解析失败也算命中
               'field_kind', 'AMOUNT'),
   JSON_OBJECT('key', 'report_date', 'label', '报告日', 'type', 'DATE', 'unit', NULL,
               'scope', 'REPORT_FIELD', 'required', true, 'field_kind', 'DATE'),
   JSON_OBJECT('key', 'base_date', 'label', '评估基准日', 'type', 'DATE', 'unit', NULL,
               'scope', 'REPORT_FIELD', 'required', true, 'field_kind', 'DATE'),
   JSON_OBJECT('key', 'valid_period', 'label', '报告使用有效期', 'type', 'STRING', 'unit', NULL,
               'scope', 'REPORT_FIELD', 'required', true,
               -- 🔴 R29 要它与 R12 联动（自基准日起 1 年）
               'default_strategy', 'BASE_DATE_PLUS_ONE_YEAR')
 ),

 -- ⑤ 案例库类型 + 六层召回 + 打分权重
 'REAL_ESTATE_TRANSACTION',

 -- 🔴 §11.2.1 的六层，逐字搬。hard=true 只有前三层
 -- 「只有前 3 层是硬过滤。后 3 层做成『超范围降权』而不是『排除』」——
 -- 严格过滤在市场不活跃区域会直接召回 0 条，触发 R48 走受限披露，
 -- 而放宽一点找到 3 条远案例 + 大幅修正，实务上比「无案例可用」更有价值（但必须标红，R33 WARN）
 JSON_ARRAY(
   JSON_OBJECT('layer', 1, 'field', 'district_code', 'op', 'EQ', 'hard', true,
               'note', '辖区硬过滤：跨区案例没有可比性。city_code 由 district_code 蕴含，不单列一层'),
   JSON_OBJECT('layer', 2, 'field', 'usage', 'op', 'EQ', 'hard', true,
               'note', '用途硬过滤：住宅/商业/办公/工业'),
   JSON_OBJECT('layer', 3, 'field', 'right_type', 'op', 'EQ', 'hard', true,
               'note', '权利性质硬过滤：划拨地的价格口径完全不同'),
   JSON_OBJECT('layer', 4, 'field', 'building_area', 'op', 'BETWEEN_RATIO', 'hard', false,
               'ratio', 0.30, 'note', '面积区间 ±30%，可配；超出的降权而非排除'),
   JSON_OBJECT('layer', 5, 'field', 'transaction_date', 'op', 'GE_MONTHS_BEFORE_BASE', 'hard', false,
               'months', 12, 'note', '时点窗：基准日往前 12 个月，可配'),
   JSON_OBJECT('layer', 6, 'field', 'geo_location', 'op', 'ST_DISTANCE_SPHERE', 'hard', false,
               'meters', 3000, 'note', '空间召回 3 km，可配；MySQL 8 的 ST_Distance_Sphere')
 ),

 -- 🔴 §11.2.4 的打分表，逐字搬。「权重整张表存 case_score_weights，不硬编码」——
 --    一线城市同小区权重应该更高，三四线城市辖区权重更高
 -- 🔴 tiers 是有序数组，命中即取第一个满足的档；全部不满足取 0。
 --    用数组而不是并列的 if，是为了让 score_detail 能逐项存「为什么这条案例排第一」（§11.2.4）
 JSON_OBJECT(
   'total_max', 165,
   'items', JSON_ARRAY(
     JSON_OBJECT('code', 'SAME_COMMUNITY', 'label', '同小区', 'field', 'community_name',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'EQ', 'score', 40)),
                 'note', '同小区是最强可比性信号；也是 R03「小区名写错」的比对基准'),
     JSON_OBJECT('code', 'SAME_DISTRICT', 'label', '辖区相同', 'field', 'district_code',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'EQ', 'score', 20)),
                 'note', '硬过滤已保证，此处为区分同区不同片'),
     JSON_OBJECT('code', 'DATE_DIFF', 'label', '时点差', 'field', 'transaction_date',
                 'tiers', JSON_ARRAY(
                   JSON_OBJECT('when', 'LE_DAYS', 'value', 90, 'score', 20),
                   JSON_OBJECT('when', 'LE_DAYS', 'value', 180, 'score', 12),
                   JSON_OBJECT('when', 'LE_DAYS', 'value', 365, 'score', 5),
                   JSON_OBJECT('when', 'ELSE', 'score', 0))),
     JSON_OBJECT('code', 'AREA_DIFF', 'label', '面积差', 'field', 'building_area',
                 'tiers', JSON_ARRAY(
                   JSON_OBJECT('when', 'LE_RATIO', 'value', 0.10, 'score', 15),
                   JSON_OBJECT('when', 'LE_RATIO', 'value', 0.20, 'score', 8),
                   JSON_OBJECT('when', 'LE_RATIO', 'value', 0.30, 'score', 3),
                   JSON_OBJECT('when', 'ELSE', 'score', 0))),
     JSON_OBJECT('code', 'DISTANCE', 'label', '空间距离', 'field', 'geo_location',
                 'tiers', JSON_ARRAY(
                   JSON_OBJECT('when', 'LE_METERS', 'value', 1000, 'score', 15),
                   JSON_OBJECT('when', 'LE_METERS', 'value', 2000, 'score', 10),
                   JSON_OBJECT('when', 'LE_METERS', 'value', 3000, 'score', 5),
                   JSON_OBJECT('when', 'ELSE', 'score', 0))),
     JSON_OBJECT('code', 'SAME_ORIENTATION', 'label', '朝向相同', 'field', 'orientation',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'EQ', 'score', 5))),
     JSON_OBJECT('code', 'SAME_DECORATION', 'label', '装修相同', 'field', 'decoration',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'EQ', 'score', 5))),
     JSON_OBJECT('code', 'SAME_FLOOR_BAND', 'label', '楼层段相同', 'field', 'floor_band',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'EQ', 'score', 5)),
                 'note', '楼层段 = 低/中/高，由 floor_no 与 total_floor 推'),
     JSON_OBJECT('code', 'SAME_RIGHT_TYPE', 'label', '权利性质相同', 'field', 'right_type',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'EQ', 'score', 10)),
                 'note', '硬过滤已保证'),
     JSON_OBJECT('code', 'PRICE_RESTORED', 'label', '做低已还原', 'field', 'real_price_restored',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'NOT_NULL', 'score', 5)),
                 'note', '🔴 §11.2.2 三个强制配套之二：直接用做低的合同价算单价会系统性低估'),
     JSON_OBJECT('code', 'IS_VERIFIED', 'label', '已核实', 'field', 'is_verified',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'TRUE', 'score', 10))),
     JSON_OBJECT('code', 'SOURCE_QUALITY', 'label', '来源可靠', 'field', 'source_type',
                 'tiers', JSON_ARRAY(JSON_OBJECT('when', 'IN', 'value', JSON_ARRAY('API', 'DISCLOSURE'), 'score', 8)),
                 'note', '🔴 MANUAL 不在这一档：手动录入的案例走 R47 强制披露，不给来源加分')
   ),
   -- 🔴 确定性纪律（§11.2.4）：不用 double、不用 HashMap 遍历顺序、不引入随机数。
   --    items 是 JSON 数组（有序），遍历时逐项累加，两次跑分数必须一致
   'determinism', JSON_OBJECT('number_type', 'BIG_DECIMAL', 'iteration_order', 'ARRAY_ORDER', 'random', false)
 ),

 -- 🔴 必备资料清单（→ R17）。§11.1.4 的 JSON 逐字搬，只把项码键名统一成 item_code（处置 3）
 JSON_ARRAY(
   JSON_OBJECT('item_code', 'ENTRUST_CONTRACT', 'name', '评估委托合同', 'required', true,
               'law_basis', '中评协〔2017〕33号'),
   JSON_OBJECT('item_code', 'OWNERSHIP_CERT', 'name', '不动产权证', 'required', true,
               'law_basis', '中评协〔2018〕35号 第二十条 权属依据'),
   JSON_OBJECT('item_code', 'PROMISE_LETTER', 'name', '委托方承诺函', 'required', true,
               'law_basis', '资产评估法 第三十条'),
   JSON_OBJECT('item_code', 'SURVEY_RECORD', 'name', '实地查勘记录', 'required', true,
               'law_basis', 'GB/T 50291'),
   JSON_OBJECT('item_code', 'SURVEY_PHOTO', 'name', '查勘照片', 'required', true, 'min_count', 4,
               'law_basis', 'GB/T 50291'),
   -- 🔴 条件必备：required 是字符串形式的条件，不是布尔。
   --    缺件检测那个集合差（§11.1.4）必须先求值条件再取集合，
   --    所以消费方要认这三种形态：true / "IF_STATUTORY" / "IF_<FIELD>_EQ_<VALUE>"
   JSON_OBJECT('item_code', 'AUDIT_REPORT', 'name', '专项审计报告', 'required', 'IF_STATUTORY',
               'law_basis', 'GB/T 50291 附件'),
   JSON_OBJECT('item_code', 'LAND_GRANT_CONTRACT', 'name', '土地出让合同', 'required', 'IF_RIGHT_TYPE_EQ_出让',
               'law_basis', 'GB/T 50291 附件')
 ),

 -- 🔴 住宅抵押默认非法定评估：银行抵押贷是商业行为，不涉及国有资产或公共利益（法第 3 条）。
 --    但项目可以覆盖——涉国资的房产抵押就走 is_statutory=1，R14 随即要求两名评估师
 0,
 -- 非法定 15 年（法第 29 条）。法定项目在 qlzg_archive 那一行按 30 年算，品类这里给的是默认档
 15,
 1,
 '1', NOW(), '1', NOW(), b'0', 0);

-- -------------------------------------------------------------------------------------
-- 四、自检（跑完肉眼看这五条的结果，别跳过）
--
-- 🔴 这五条不是装饰：本脚本灌的是「所有机构共用、30 年不动」的平台预置行，
--    而 §10.10 纪律 2 要求跑完重启。重启之前用这五条确认灌对了，
--    比重启之后发现 section_schema 少一个节点、再回头改 JSON 便宜得多。
-- -------------------------------------------------------------------------------------

-- 4.1 准则 8 行，且 effective_until 全是 9999-12-31（MVP 期没有已废止准则）
SELECT COUNT(*) AS standard_count,
       SUM(effective_until = '9999-12-31') AS current_count
FROM `qlzg_standard`
WHERE `deleted` = b'0' AND `tenant_id` = 0;

-- 4.2 第十四条应当有 14 个 level=2 的项，项号 (一)–(十四) 无重复无缺号
SELECT COUNT(*) AS item_count, COUNT(DISTINCT `clause_item`) AS distinct_item_count
FROM `qlzg_standard_clause`
WHERE `deleted` = b'0' AND `standard_id` = 2 AND `clause_no` = '第十四条' AND `level` = 2;

-- 4.3 🔴 clause_text 全空是**预期状态**（处置 1），不是灌漏了。这条查的是「有没有人偷偷填了」
SELECT COUNT(*) AS clause_total,
       SUM(`clause_text` IS NOT NULL) AS clause_with_text
FROM `qlzg_standard_clause`
WHERE `deleted` = b'0';

-- 4.4 品类一行，且五要素一个都不为空
SELECT `category_code`,
       JSON_LENGTH(`standard_codes`)                                     AS std_count,
       JSON_LENGTH(JSON_EXTRACT(`section_schema`, '$.nodes'))            AS section_node_count,
       JSON_LENGTH(JSON_EXTRACT(`method_codes`, '$.allowed'))            AS method_allowed_count,
       JSON_LENGTH(`param_schema`)                                       AS param_key_count,
       JSON_LENGTH(`case_recall_layers`)                                 AS recall_layer_count,
       JSON_LENGTH(JSON_EXTRACT(`case_score_weights`, '$.items'))        AS score_item_count,
       JSON_LENGTH(`material_checklist`)                                 AS checklist_count
FROM `qlzg_category`
WHERE `deleted` = b'0' AND `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 4.5 🔴 字段键闭包自检：期望 unresolved = 0 行
--
-- 【为什么必须有这一条】
--   本脚本里同一个「字段键」概念被写在三个地方：param_schema 的 key、
--   section_schema 每个节点的 field_keys、qlzg_standard_clause 的 bound_field_keys。
--   三处都是裸字符串，没有外键、没有枚举、写错不报错。
--
--   第一版就写错了两类，而且都属于「静默少一条校验」而不是「炸掉」：
--     ① 名字对不上同一个东西：S03 与条款 305 写的是 area，而 param_schema 声明的是
--        building_area。后果不是报错，是 R06「总价 = 单价 × 面积」重算时读到的是
--        building_area、而报告正文渲染的是 area —— 两个值各走各的，
--        🔴 这正是 R06 存在的理由（「算得对、抄错了」）却偏偏被 R06 自己检不出来。
--     ② 把表列名当字段键：is_statutory / cert_type / material_checklist / retention_years
--        分别是 qlzg_project、qlzg_org_appraiser、qlzg_category、qlzg_archive 的列，
--        压根不会出现在 qlzg_report_field 里。挂在 bound_field_keys 上的后果是
--        I19 准则条款树反查「这条条款约束哪些字段」时永远查不到东西，
--        而页面上看不出是「没有字段」还是「键名写错了」。
--
-- 【口径】允许的键 = param_schema 的 key ∪ section_schema（含 children）声明的 field_keys。
--   后者是 §10.4「field_key 由 param_schema / section_schema 声明」里 section_schema 那一半：
--   subject_desc、value_type_reason 这类**只在某一节正文里出现**的键由节自己声明，
--   不进 param_schema（它们不是标的属性、不是测算参数、也不是结论字段）。
--
-- ⚠️ 用的是 JSON_TABLE（MySQL 8.0+），与 §10.10 假定的 MySQL 版本一致。
WITH allowed_keys AS (
    -- ① param_schema 声明的键
    SELECT jt.k AS field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`param_schema`, '$[*]' COLUMNS (k VARCHAR(64) PATH '$.key')) jt
    WHERE c.`deleted` = b'0'
    UNION
    -- ② section_schema 一级节点声明的键
    SELECT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]' COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0'
    UNION
    -- ③ section_schema 二级节点（S07-1…S07-5 / S08-1）声明的键
    SELECT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]' COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0')
SELECT c.`id` AS clause_id, c.`clause_no`, jt.field_key AS unresolved_field_key
FROM `qlzg_standard_clause` c,
     JSON_TABLE(c.`bound_field_keys`, '$[*]' COLUMNS (field_key VARCHAR(64) PATH '$')) jt
WHERE c.`deleted` = b'0'
  AND c.`bound_field_keys` IS NOT NULL
  AND jt.field_key NOT IN (SELECT field_key FROM allowed_keys)
ORDER BY c.`clause_no`, jt.field_key;
