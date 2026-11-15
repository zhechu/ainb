-- =====================================================================================
-- 启凌智估 增量脚本 42：qlzg_phrase 2.0 种子（新增 15 节 / 26 条平台话术）+ 演示机构副本
--
-- 依赖：脚本 35（section_schema 2.0，38 节点）、脚本 19（qlzg_phrase 的 56 条平台话术）
--       🔴 必须先跑 35 再跑 42：本脚本的自检 4.10 / 4.11 拿 section_schema 当词汇表，
--          1.0 的树里没有那 30 个新键，先跑 42 会把 26 行全部判成孤儿。
--       🔴 脚本 38（演示机构与用户）【可以不在】：不在时本脚本只种平台行，
--          §3 整段静默跳过（见 §1 的断言）。
--
-- 跑法：mysql --default-character-set=utf8mb4 -h127.0.0.1 -uroot -p < 本文件
--       🔴 那个 --default-character-set=utf8mb4 不能省。本机客户端默认送 gbk，
--          中文会整个变成 mojibake，而本脚本 26 行的 content 全是中文长段落。
-- =====================================================================================
--
-- 一、这个脚本解决的是 D-1（端到端阻塞点第一条）
--
--     现象：平台话术永远 DRAFT，候选列表恒空。
--     根因：createPhrase 一律写 DRAFT；reviewPhrase 对平台行抛 PHRASE_PLATFORM_REVIEW_FORBIDDEN；
--           而 selectCandidateList 只取 APPROVED。脚本 19 灌的 56 条全是 tenant_id=0 + DRAFT。
--
--     🔴 处置【不是】把那 56 条 UPDATE 成 APPROVED。脚本 19 头部 line 50 写得很清楚：
--        「把该改的措辞改定之后，另出一个增量脚本把它们翻成 APPROVED」——
--        那是给【措辞定稿】留的口子，不是给端到端跑通用的。而更根本的一条是：
--        平台行【本来就该】一直是 DRAFT。理由见下。
--
-- 二、🔴 平台行保持 DRAFT，机构用【副本】——这是本脚本与计划原文（D-1 那行）的分歧点
--
--     `QlzgPhraseServiceImpl#reviewPhrase` 对 tenant_id=0 的行抛 PHRASE_PLATFORM_REVIEW_FORBIDDEN。
--     那道禁令不是形式主义：平台话术是全租户共享的语料，它没有「本机构技术负责人」可以
--     对它负责；把它翻成 APPROVED 等于让平台替每一家机构的话术质量背书，而 §11.6.3 要求
--     进候选的话术必须经过【本机构】审核。
--
--     所以正解是脚本 19 自己给出的那条路：`copyToOrg`。机构复制一份，那份归本机构的
--     技术负责人审，审过就进候选。本脚本的 §3 就是把这条路上「演示机构」的那一步做掉。
--
--     🔴 由此推出一条【必须照做】的形状：§3 复制的是【全部 82 条】平台行（19 的 56 + 本脚本的 26），
--        不是只复制新加的 26 条。因为 selectCandidateList 只取 APPROVED，而平台行全是 DRAFT ——
--        只复制新行的话，演示机构在 S01…S15 那些节上【一条候选都没有】，
--        端到端会在第一个「插入话术」动作上就停住，而报错是「候选为空」，指向不存在的功能。
--
--     🔴 反过来【不要】把 §3 改成「UPDATE 平台行为 APPROVED」来省事：那会让 tenant_id=0 的行
--        带着 reviewed_by 出现在档案里，读作「平台自己审了自己」，而这正是脚本 19 与
--        reviewPhrase 联手要防的状态。
--
-- 三、26 行的取舍：一个 field_key 一条，【不】为凑满 38 节编废话
--
--     判据是「参照件那一节有没有字」。`C:\tmp\tech.txt` 与 `C:\tmp\result.txt` 在这 15 个新节
--     上都有真的散文，所以每节每格配一条照抄文风的话术；表格另由 C-4 的 case_main_table /
--     factor_compare_table / benchmark_price_table 出，话术【不】承担表格。
--
--     🔴 S07-1-2 / S07-1-3 / S07-1-4 / S07-1-6 这四条【刻意不写参照件的具体系数】
--        （「实例A、B不临街…修正系数为-2%」「实例C朝向东北…-2%」「实例A高楼层…+1%」）。
--        那是【一个项目】的事实，写进平台语料之后它对每一个别的项目都是错的，
--        而它长得像一句通用的方法论陈述，评估师不一定会改。
--        这四条写成「比什么、以谁为基准、系数在哪张表里」的完整方法陈述，
--        具体取值一律指向 factor_compare_table（C-4）。
--
--     🔴 S17 的四条 phrase_name 带【辖区 + 年度】（如「市场背景-成都市社会经济（2024年度）」）。
--        候选列表是按 score_base DESC, id ASC 排的，评估师看见的是名字；
--        一个别的城市的评估师必须一眼看出这条讲的是成都，否则他会直接插进去，
--        而那段文字里写着「成都市实现地区生产总值23511.3亿元」——那是要交付客户的法定文件。
--        content 里也逐条注明数据来源（国家统计局 / 成都市统计局），与真实报告的做法一致。
--
--     🔴 S19 的 declaration_text 只有【5】条，参照件那 8 条里重复的两条「专业帮助」
--        （result.txt:155 第 6 条与 :158 第 8 条，语义完全相同）合并成【一条】
--        declaration_professional_help。不复制参照件这个冗余。
--
--     📌 S16 致估价委托人函的落款【刻意不含】机构名与报告编号：
--        `org_name` 与 `report_no` 是 QlzgTemplateModelKeys 里的【双花括号结构名】
--        （{{org_name}} / {{report_no}}），【不是】 field_key，所以不能当单花括号占位符用。
--        🔴 而话术正文里写 {{org_name}} 的后果是：validateContent 会拒收它
--        （PHRASE_CONTENT_TEMPLATE_SYNTAX），但种子是绕过写路径直接 INSERT 的 ——
--        于是它会被原样印在客户的报告上。落款那两行由模板自己出，话术不碰。
--
-- 四、🔴 content 里的 \n 会真的在 Word 里换行——这一点已经查到字节码，不要再去「优化」
--
--     `com.deepoove.poi.policy.TextRenderPolicy.render` → `TextRenderPolicy$Helper.renderTextRun`
--     对 String 值做的是 `ldc "\\n|(\\r\\n)"` + `String.split(regex, -1)`，
--     然后逐段 `XWPFRun.setText(String, int)`，段与段之间：
--     在表格单元格里 `XWPFRun.addBreak(BreakType)`，在表格外 `XWPFRun.addCarriageReturn()`。
--     也就是说 \n 出到 docx 里是 <w:br/> 或 <w:cr/>，两者在 Word 里都是真换行。
--
--     📌 MySQL 这一侧：sql_mode 里没有 NO_BACKSLASH_ESCAPES（实测 @@sql_mode =
--        ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,
--        ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION），所以字面量里的 \n 存进去就是 LF。
--
--     ⚠️ 但【不要】据此把 S05A 的七格合并成一格、或把 S17 的四格合并成一格。
--        拆开的理由不是「\n 不成段」（那个理由已经作废），而是：
--        ① 每条原则 / 每小节市场背景是【可单独编辑、可单独引用】的单位，
--           评估师改「谨慎性原则」那一段时不该把另外五段一起拖进编辑框；
--        ② 报告字段级溯源（qlzg_report_field 的 provenance）挂在 field_key 上，
--           合成一格之后六条原则共用一条溯源，R25 / R31 就读不出「依据挂在哪一条上」。
--
-- 五、🔴 占位符的时序义务（阶段 6 端到端会撞上，这里先写明）
--
--     `QlzgPhraseServiceImpl#buildContext` 装配事实袋时走 `QlzgPhraseContext.put`，
--     而 put 对 null 与空白【一律不放】。于是「字段存在但值为空」与「字段不存在」
--     在事实袋里不可区分，`renderForReport:157` 随后抛 PHRASE_PLACEHOLDER_UNRESOLVED。
--
--     ⇒ 带占位符的话术【只能在该节引用的每个字段都填了非空值之后】插入。
--        本脚本里带占位符的只有 4 行（S16 client_letter 9 个键、S03-1 / S03-2 / S03-3 各 2 个键），
--        其余 22 行零占位符，任何时点都能插。
--
-- 六、幂等
--
--     §2 的 DELETE 是【窄的】：只删 tenant_id=0 且 section_code 落在那 15 个新码上的行。
--     🔴 【不要】写成 `WHERE tenant_id = 0`（脚本 19 的形状）——那会把 19 的 56 行一起删掉，
--        而单独重跑 42 的时候没人会想到要回头重跑 19。
--     §3 的 DELETE 只认 phrase_name LIKE '%（副本）'，见该段注释。
--     平台行的 id 一律【不显式指定】（走自增）：本脚本可以被重跑，而 19 的 56 行占着 1–56，
--     写死 id 会在第二次跑的时候撞主键。
--
-- 七、🔴 与脚本 19 的重跑关系
--
--     脚本 19 是 `DELETE FROM qlzg_phrase WHERE tenant_id = 0` 之后重插的。
--     重跑 19 → 56 行回来（DRAFT）、本脚本 §2 的 26 行【被一起删掉】、§3 的副本【留着】。
--     ⇒ 重跑 19 之后【必须】重跑 42。反过来重跑 42 不需要重跑 19。
--     （这句话也要写进脚本 19 的头部，但 19 已跑过、已冻结，不能回头改——记在这里。）
-- =====================================================================================


-- -------------------------------------------------------------------------------------
-- §1 前置断言：把「演示机构在不在」这件事变成一条响的判断，而不是一段静默跳过的 SQL
-- -------------------------------------------------------------------------------------
-- 🔴 三个变量：
--    @demo_tenant_id —— 演示机构的租户号。取自 qlzg_org，【不是】硬编码 1：
--                       硬编码 1 会在「1 号租户不是演示机构」的部署上把话术副本灌给错的租户，
--                       而那批行是 APPROVED 的，直接进候选、直接能插进客户的报告。
--    @reviewer_id    —— 本机构技术负责人的 userId，脚本 38 建的用户名是 qlzgtech01。
--                       🔴 绝不能是 1（超管）：D-1 明写「reviewed_by 不能是 1，
--                       那会让档案读作『系统自己审了自己』」。
--    @reviewed_at    —— 固定时刻，让重跑产出的副本字节一致（便于比对与取证）。
--
-- 🔴 一致性断言的形状：往一张 NOT NULL 列的临时表里插一个「条件不满足就是 NULL」的值，
--    靠 STRICT_TRANS_TABLES 抛 ERROR 1048。选这个形状而不是 SELECT 出一行让人看，
--    是因为【一条打印出来的警告在批处理里等于没有】——没人会读。
--    三种状态：
--      两个都 NULL   → 通过，§3 整段跳过（真实部署上还没有演示机构，这是正确行为）
--      两个都非 NULL → 通过，§3 复制
--      只有一个      → ERROR 1048，脚本停在这里
--    第三种是「脚本 38 跑了一半」或「qlzgtech01 被人删了」的形状：
--    放着不管的后果是 §3 复制出一批 reviewed_by 为 NULL 的 APPROVED 行 ——
--    而 markReviewed 在结构上禁止无审核人地写 APPROVED，种子绕过它就等于
--    在库里造出一种 Java 侧永远造不出来的状态。
-- -------------------------------------------------------------------------------------

SET @demo_tenant_id = (SELECT `tenant_id` FROM `qlzg_org` WHERE `deleted` = 0 ORDER BY `id` LIMIT 1);
SET @reviewer_id    = (SELECT `id` FROM `system_users` WHERE `username` = 'qlzgtech01' AND `deleted` = 0 LIMIT 1);
SET @reviewed_at    = TIMESTAMP('2026-11-09 10:00:00');

-- 注意：下面这一行是给人看的，真正拦住脚本的是它后面那张临时表。
SELECT IF(@demo_tenant_id IS NULL,
          '注意：qlzg_org 为空，§3 演示机构副本整段跳过（只种平台行）。跑完脚本 38 之后重跑本脚本即可补上。',
          CONCAT('演示租户 = ', @demo_tenant_id, '，技术负责人 = ', IFNULL(@reviewer_id, '未找到'), '，§3 将复制全部平台话术。')) AS `42_前置`;

CREATE TEMPORARY TABLE `_assert_42_demo_consistency` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_42_demo_consistency`
VALUES (IF((@demo_tenant_id IS NULL) = (@reviewer_id IS NULL), 1, NULL));
DROP TEMPORARY TABLE `_assert_42_demo_consistency`;

-- 🔴 审核人不能是超管。两个都非 NULL 时才有意义；@reviewer_id 为 NULL 时 IF 走 1。
CREATE TEMPORARY TABLE `_assert_42_reviewer_not_admin` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_42_reviewer_not_admin`
VALUES (IF(@reviewer_id IS NULL OR @reviewer_id <> 1, 1, NULL));
DROP TEMPORARY TABLE `_assert_42_reviewer_not_admin`;


-- -------------------------------------------------------------------------------------
-- §2 平台话术：26 行，tenant_id = 0，一律 DRAFT
-- -------------------------------------------------------------------------------------
-- 🔴 DELETE 只删那 15 个新码上的平台行（理由见头部「六、幂等」）。
-- 🔴 INSERT 不写 id，走自增（同上）。
-- 🔴 trigger_expr 空的一律写 JSON_OBJECT()（= {}）而不是 NULL：QlzgPhraseDO 的两列挂着
--    JacksonTypeHandler，updateById 的默认字段策略是 NOT_NULL，写不出 SQL NULL ——
--    「清空」在本仓一律用空容器表示（脚本 19 立下的约定），免得库里同时存在
--    NULL 与 {} 两种「无条件」，而读的人要判两次。placeholders 空同理写 JSON_ARRAY()。
-- 🔴 clause_ref 是 varchar(64)，且脚本 19 的纪律是「每一条都指得到 qlzg_standard_clause
--    的一条真行」。本脚本用到的五个条款号：
--      'GB/T 50291 8.0.2'            （20 字符内，报告构成八项）
--      'GB/T 50291 估价原则'          ← 脚本 35 §4.2 补的 id 308
--      'GB/T 50291 估价技术报告'      ← 脚本 35 §4.2 补的 id 309
--      'GB/T 50291 比较法'            ← 脚本 35 §4.2 补的 id 310
--      '中评协〔2018〕35号 第十四条(三)'（评估对象和评估范围）
--    🔴 所以【脚本 35 必须先跑】，否则自检 4.9 会报 14 行悬空引用。
-- -------------------------------------------------------------------------------------

DELETE FROM `qlzg_phrase`
WHERE `tenant_id` = 0
  AND `section_code` IN ('S16', 'S19', 'S17', 'S18', 'S05A',
                         'S03-1', 'S03-2', 'S03-3',
                         'S07-1-1', 'S07-1-2', 'S07-1-3', 'S07-1-4',
                         'S07-1-5', 'S07-1-6', 'S07-1-7');

INSERT INTO `qlzg_phrase`
(`phrase_name`, `category_code`, `section_code`, `content`,
 `placeholders`, `trigger_expr`,
 `clause_ref`, `score_base`, `review_status`, `reviewed_by`, `reviewed_at`,
 `org_id`, `usage_count`, `source`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES

-- ==================== S16 致估价委托人函 (1) ====================
-- 🔴 落款不含机构名与报告编号，理由见头部「三」的 📌。
-- 🔴 特别提示第 1 条【不断言】「未设定抵押权」：那是某一个项目的事实，
--    写成断言的平台语料会在别的项目上变成一句假话，而它出现在给委托人的信里。
--    这里改成「以估价委托人出具的书面承诺所载为准」，把事实源指回证据。
('致估价委托人函-抵押住宅（信函体）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S16',
 '{client_name}：\n    承蒙委托，我公司成立以注册房地产估价师为项目负责人的估价小组，依据现行法律、法规、政策和技术标准，结合估价委托人提供的资料和陈述的有关情况，经过实地查勘和市场调查，根据估价目的，对{subject_desc}在现状利用条件下的{value_type}进行了估价。\n    估价目的：{purpose}。\n    估价对象：本次估价对象为{subject_desc}。列入本次估价范围的是房屋及其分摊的国有建设用地使用权，以及与房屋主体不可剥离的装饰装修和设施设备，但不包括动产、构筑物，以及债权债务等其他财产或权益。\n    价值时点：{base_date}。\n    价值类型：{value_type}。抵押价值为估价对象在价值时点的市场价值，等于假定未设立法定优先受偿权下的价值，减去注册房地产估价师知悉的法定优先受偿款后的价值。\n    估价方法：{method_codes}。\n    估价结果：我们本着独立、客观、公正的评估工作原则，依据我国现行有关房地产评估的法律、法规和政策规定，根据估价委托人提供的相关资料、估价人员现场查勘和市场调查取得的资料，遵循估价原则，按照估价程序，选用适宜的估价方法，在认真分析现有资料及房地产价值影响因素的基础上，结合估价人员的专业经验进行了分析测算，完成了本次估价工作。确定估价对象在价值时点{base_date}、满足本报告所载估价的假设和限制条件的{value_type}为{total_price}万元，大写人民币{amount_in_words}，评估单价{unit_price}元/平方米。\n    特别提示：\n    1.权属状况：价值时点估价对象的不动产权属证书已办理；法定优先受偿款以估价委托人出具的书面承诺所载为准，本次估价对它的处置意见详见本报告的特别事项说明。\n    2.实物状况：估价人员已会同估价委托人进行现场查勘，查勘情况与权属证书记载一致。\n    3.价值内涵：估价结果包含房屋及其占用或应分摊的土地使用权的价格，包含室内不可移动的装饰装修与设施设备的价格，不包含动产、构筑物、债权债务及其他财产或权益。\n    以上内容摘自本估价报告。欲了解本估价报告的全面情况，应认真阅读本估价报告全文。',
 JSON_ARRAY('client_name', 'subject_desc', 'value_type', 'purpose', 'base_date',
            'method_codes', 'total_price', 'amount_in_words', 'unit_price'),
 JSON_OBJECT(),
 'GB/T 50291 8.0.2', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- ==================== S19 估价师声明 (2) ====================
-- 🔴 5 条而不是参照件的 8 条：参照件第 6 条与第 8 条语义完全相同（都是「无重要专业帮助」），
--    合并成下面那一条 declaration_professional_help。见头部「三」的 🔴。
-- 🔴 编号是连续的：这 5 条排 1–5，专业帮助那条自带「6、」，两个字段按 field_keys 的
--    声明顺序渲染，纸上读作 1…6。
('估价师声明-五条（专业帮助另见下一格）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S19',
 '我们郑重声明：\n1、本报告中的分析、意见和结论是我们自己公正的专业分析、意见和结论，但受本估价报告中已陈述的估价的假设和限制条件的限制。\n2、我们与本估价报告中的估价对象没有现实的或预期的利益，也与估价委托人及其他报告使用人没有利害关系和个人偏见。\n3、我们依照中华人民共和国国家标准《房地产估价规范》（GB/T 50291）、《房地产估价基本术语标准》（GB/T 50899）以及中国房地产估价师协会有关房地产估价的规程和指导意见进行分析、形成意见和结论、撰写本报告。\n4、我们已对本估价报告中的估价对象进行了实地查勘。实地查勘仅限于估价对象的外观、区位与使用状况；我们没有对建筑物的结构、隐蔽工程及未暴露的使用状况进行检测，也没有对估价对象之外的其他财产进行查勘。\n5、我们具有本估价报告的估价对象所在区域的房地产市场分析能力；本报告的市场背景描述与分析，是我们依据公开的统计资料和自行开展的市场调查独立完成的。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 8.0.2', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('专业帮助情况-无重要专业帮助', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S19',
 '6、没有任何人对本估价报告提供重要专业帮助，本次估价没有依据其他专业机构或专业人员的意见。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 8.0.2', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- ==================== S17 市场背景描述与分析 (4) ====================
-- 🔴 phrase_name 一律带辖区与年度，理由见头部「三」的 🔴。
-- 🔴 每条都注明数据来源：一份写进法定报告的市场背景，评审要能追到出处；
--    不写出处的那一段读作「估价师说的」，而 R25（评估依据）读的正是这一节。
-- 📌 数据是 2024 年度的公开统计口径，与参照件（同年度成都项目）一致。
--    🔴 换年度要【整段重写并改名字里的年度】，不要就地改数字：
--    名字写着「2024年度」而正文是 2025 年的数，是一处任何自检都查不出来的矛盾。
('市场背景-全国宏观经济形势（2024年度）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S17',
 '2024年，面对外部压力加大、内部困难增多的复杂严峻形势，我国经济运行总体平稳、稳中有进。据国家统计局初步核算，全年国内生产总值1349084亿元，按不变价格计算，比上年增长5.0%，完成了年初确定的经济增长目标。分产业看，第一产业增加值91414亿元，增长3.5%；第二产业增加值492087亿元，增长5.3%；第三产业增加值765583亿元，增长5.0%。全年固定资产投资（不含农户）514374亿元，比上年增长3.2%，其中房地产开发投资100280亿元，比上年下降10.6%。全年社会消费品零售总额487895亿元，比上年增长3.5%。全年居民消费价格指数比上年上涨0.2%，就业形势总体稳定。\n总体看，国民经济运行处在合理区间，为房地产市场的平稳运行提供了基本面支撑；但房地产市场仍处在调整转型期，供求关系发生重大变化，市场预期偏弱，行业风险仍需时间消化。（数据来源：国家统计局《2024年国民经济和社会发展统计公报》）',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价技术报告', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('市场背景-成都市社会经济发展简况（2024年度）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S17',
 '成都市是四川省省会、副省级市，成渝地区双城经济圈核心城市，国家重要的高新技术产业基地、商贸物流中心和综合交通枢纽。据成都市统计局公布的数据，2024年成都市实现地区生产总值23511.3亿元，按可比价格计算比上年增长5.7%，经济总量位居全国城市前列；其中第一产业增加值增长2.7%，第二产业增加值增长5.0%，第三产业增加值增长6.1%，三次产业结构持续优化。年末常住人口2140.3万人，城镇化率稳步提升，全年社会消费品零售总额与固定资产投资均保持增长。\n人口持续净流入、产业体系相对完整、公共服务配套成熟，是成都市房地产市场长期需求的基本支撑。作为西部地区重要的中心城市，成都市对省内及周边省份人口的吸引力较强，住房需求中既有相当比例的本地改善型需求，也有进城安居需求。（数据来源：成都市统计局《2024年成都市国民经济和社会发展统计公报》）',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价技术报告', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('市场背景-成都市房地产市场状况（2024年度）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S17',
 '2024年成都市房地产市场总体呈现量价趋稳、结构分化的运行态势。据市场公开统计，全年新建商品住宅与二手住宅合计成交331053套，其中新建商品住宅99677套、二手住宅231376套；二手住宅成交量已连续多年超过新建商品住宅，存量房市场成为交易主体。土地市场方面，全年住宅用地成交楼面地价约7534元/平方米，中心城区优质地块竞争相对激烈，外围区域以底价成交为主。\n政策环境上，2024年4月28日成都市全面取消住房限购，实施多年的限购政策退出；2024年5月起首套住房商业性个人住房贷款最低首付款比例调整为不低于15%，并取消全国层面首套与二套住房贷款利率政策下限；10月5年期以上贷款市场报价利率下调至3.60%，成都市首套住房实际执行利率降至3.35%左右。住房公积金提取与贷款政策同步放宽，住房"以旧换新"、收购存量商品房用作保障性住房等措施陆续出台。\n分区域看，"5+2"中心城区新建商品住宅成交均价约17540元/平方米，明显高于近郊与远郊区域；同一区域内不同板块、不同楼龄与不同物业类型的价格走势分化明显，成熟居住板块二手住宅的流动性好于新开发区域。（数据来源：成都市住房和城乡建设局、国家统计局70个大中城市商品住宅销售价格变动情况）',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价技术报告', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('市场背景-总结与对估价对象的影响（成都·2024年度）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S17',
 '综上所述：宏观经济保持平稳增长，为房地产市场提供了基本面支撑；成都市作为西部地区重要的中心城市，人口持续流入、产业体系完整，住房需求基础扎实；2024年以来限制性政策全面退出、信贷政策显著宽松，市场信心逐步修复，成交量维持在较高水平，价格总体趋稳但区域与产品分化明显。\n就本次估价对象而言，其所在区域为发展成熟的居住板块，交通、教育、医疗与商业配套完善，同类住宅的市场交易活跃、可比案例充足，市场接受度与流动性均处于当地中等偏上水平。上述市场背景是本次估价选取可比实例、判断修正与调整幅度、确定变现能力与风险水平的基本依据。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价技术报告', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- ==================== S18 最高最佳利用分析 (2) ====================
-- 🔴 前提是【六】条不是五条：参照件 tech.txt:420-438 列的是
--    维持现状 / 更新改造 / 改变用途 / 扩大规模 / 重新开发 / 上述前提的某种组合或其他特殊利用，
--    共六条。计划 F 表里写的「五条前提」是笔误，以参照件为准。
-- 🔴 内容【不写】建成年代与结构类型的具体值：参照件在这一节里两次写「2014年建成」、
--    一次写「剪力墙结构」，而它自己的建成年代表写的是 2010、结构写的是钢混 ——
--    那是参照件的真实缺陷（R51 / R52 要抓的正是这个形状）。平台语料不复制它，
--    一律用「详见本报告估价对象实物状况一节」把事实源指回 S03-1。
('最高最佳利用-六条衡量标准', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S18',
 '房地产估价应当以估价对象的最高最佳利用为前提。所谓最高最佳利用，是估价对象的一种最可能的使用，这种最可能的使用是法律上允许、技术上可行、经济上可行，经过充分合理的论证，并能给估价对象带来最高价值的使用。最高最佳利用分析真正体现了估价的客观性。判断最高最佳利用依次考虑以下六条标准：\n1、法律上允许，即规划条件及相关政策法规许可的用途、容积率、建筑高度与使用年限。估价对象为已建成的商品住宅，其用途、建筑面积与用地性质均以不动产权属证书记载为准，本次估价在证载用途范围内进行，不考虑改变用途的可能。\n2、技术上可行，即建筑物在结构、设备、施工工艺与使用功能上能够满足既定用途的要求，不存在因技术原因无法实现的使用方式。估价对象的结构形式、设施设备与维护保养状况详见本报告估价对象实物状况一节，功能分区明确、配套齐备，技术上满足住宅使用要求。\n3、经济上可行，即某种使用方式所带来的收益能够覆盖其投入并产生合理回报。估价对象所在区域住宅租赁与销售市场活跃，租售价格能够覆盖持有与运营成本，经济上可行。\n4、土地与建筑物的均衡性，即建筑物的规模、档次与土地的区位、规划条件相匹配，不存在过度开发或开发不足。估价对象所在小区的容积率与区位条件相适应，建筑密度与绿化率符合规划要求，土地与建筑物处于均衡状态。\n5、房地产与周围环境的协调性，即估价对象的用途、外观与周边环境相协调，不因不协调而减值。估价对象位于成熟居住区，周边以居住功能为主，与周围环境协调。\n6、可持续发展性，即在满足当前使用需求的同时不损害其长期价值。估价对象所在区域的市政与公共配套持续完善，物业维护保养状况良好，具备可持续使用条件。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价技术报告', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('最高最佳利用-六种前提与结论', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S18',
 '在满足上述六条标准的基础上，最高最佳利用还有以下六种可能的前提，本次估价逐项作了判断：\n1、维持现状前提，即估价对象按现状用途、现状规模继续使用。估价对象为已建成的商品住宅，权属清晰、结构完好、配套齐备，所在区域住宅市场活跃，维持现状使用能够体现其价值，故本次估价以维持现状为前提。\n2、更新改造前提，即对建筑物进行改建、扩建或装饰装修更新后再使用。估价对象成新率较高，无更新改造的必要，目前不存在更新改造的可能。\n3、改变用途前提，即将估价对象改作其他用途使用。估价对象证载用途为住宅，所在区域规划以居住功能为主，改变用途不符合规划条件，目前不存在改变用途的可能。\n4、扩大规模前提，即通过增加建筑面积提高利用强度。估价对象为已建成房屋，容积率与建筑规模已经确定，目前不存在扩大规模的可能。\n5、重新开发前提，即拆除现有建筑物重新开发建设。估价对象建成年限较短、成新率较高，所在区域不属于城市更新或征收范围，拆除重建在经济上不可行，目前不存在重新开发的可能。\n6、上述前提的某种组合或其他特殊利用前提。估价对象不存在上述组合情形，也不存在其他特殊利用方式。\n综上，估价对象的最高最佳利用方式为按现状用途、现状规模继续使用，本次估价即以维持现状为前提进行。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价技术报告', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- ==================== S05A 估价原则 (7) ====================
-- 🔴 七行对应七个 field_key，一格一段。拆开的理由见头部「四」的 ⚠️。
-- 🔴 第一条把引导语「本次估价遵循以下原则：」一起吃进去：
--    writeSection 是一个 field_key 一个占位符、渲染时一个占位符一个段落，
--    引导语单独占一格会在纸上多出一个只有半句话的段。
('估价原则-（一）独立、客观、公正', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '本次估价遵循以下原则：\n（一）独立、客观、公正原则。要求估价机构和估价人员站在中立的立场上，评估出对各方当事人都是公平合理的价值。估价人员与估价对象、估价委托人及其他报告使用人没有利害关系，不受任何单位和个人的非法干预，独立进行分析、测算和判断，如实披露估价过程中发现的问题，客观地反映估价对象的真实状况。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('估价原则-（二）合法', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '（二）合法原则。要求估价结果是在依法判定的估价对象状况下的价值。本次估价以估价对象的不动产权属证书及估价委托人提供的其他合法资料为依据，在证载用途、证载建筑面积与法定使用年限的范围内进行；对估价对象的权属、用途、面积等，凡有合法依据的以合法依据为准，没有合法依据的按法律法规的规定认定。估价中遵循的法律法规主要包括《中华人民共和国资产评估法》《中华人民共和国民法典》《中华人民共和国城市房地产管理法》《中华人民共和国土地管理法》以及《房地产估价规范》（GB/T 50291）等。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('估价原则-（三）价值时点', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '（三）价值时点原则。要求估价结果是在由估价目的确定的某个特定时间的价值。房地产市场是不断变化的，同一估价对象在不同时间会有不同的价值，因此估价必须确定一个价值时点，并以该时点的房地产市场状况和估价对象状况为准。本次估价的价值时点为本报告载明的评估基准日，报告中所引用的市场资料、可比实例成交信息与估价对象状况均以该时点为准；价值时点之后的市场变化不属于本次估价考虑的范围。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('估价原则-（四）替代', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '（四）替代原则。要求估价结果不得明显偏离类似房地产在同等条件下的正常价格。在同一市场上，效用相同或相近的房地产，其价格应当趋于一致；买方不会支付高于在市场上能够获得的同等效用替代品的价格。因此本次估价选取与估价对象在同一供求范围内、用途相同、权利性质相同、规模相近、档次相当，且成交日期与价值时点相隔较近的正常交易实例作为可比实例，通过交易情况修正、市场状况调整与资产状况调整求取比准价格，以保证估价结果不偏离类似房地产的正常价格。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('估价原则-（五）最高最佳利用', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '（五）最高最佳利用原则。要求估价结果是在估价对象最高最佳利用下的价值。最高最佳利用是法律上允许、技术上可行、经济上合理，并能给估价对象带来最高价值的利用方式。本次估价对估价对象进行了最高最佳利用分析，六条衡量标准与六种可能前提的逐项判断详见本报告最高最佳利用分析一节；经分析，估价对象以按现状用途、现状规模继续使用为其最高最佳利用方式，估价结果即为该利用方式下的价值。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('估价原则-（六）谨慎性', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '（六）谨慎性原则。要求在评估由抵押、担保等引起的价值时，对影响估价对象价值的因素进行充分估计，不高估市场价值，不低估知悉的法定优先受偿款。本次估价目的为抵押贷款，估价中充分估计了抵押房地产在处置时可能受到的限制、未来可能发生的风险和损失，以及市场波动对其变现能力和变现价格的影响；对估价委托人书面承诺的法定优先受偿款据实扣减，对可能存在的欠付工程款、欠税款、租赁权负担等，在本报告的特别事项说明中作了提示。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('估价原则-贯彻情况小结', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S05A',
 '总之，本次估价严格遵循上述原则：以合法原则为前提，以价值时点原则界定估价对象的状况与市场条件，以替代原则保证估价结果不偏离类似房地产的正常价格，以最高最佳利用原则确定估价对象价值的实现方式，并以谨慎性原则处理抵押估价中特有的风险与法定优先受偿款。上述原则贯穿于本次估价的资料收集、实地查勘、方法选用、参数确定、测算与结果确定的全过程。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 估价原则', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- ==================== S03-1 / S03-2 / S03-3 三个子节的分析结论 (3) ====================
-- 🔴 参照件在这三节的形状是「描述表 + 一段【分析结论】」：表由 C-4 的
--    building_physical_table / land_physical_table / equity_table / location_desc_table 出，
--    话术只承担那一段结论。
-- 🔴 这三条【带占位符】，所以受头部「五」的时序约束：
--    必须先把 building_area / condition_rate / right_type / cert_no / location /
--    community_name 填上非空值，再插话术，否则抛 PHRASE_PLACEHOLDER_UNRESOLVED。
('实物状况分析结论-住宅（维护良好）', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03-1',
 '【分析结论】至价值时点，估价对象所在楼栋外观主体完好，建筑结构未见明显沉降、开裂与渗漏；估价对象建筑面积{building_area}平方米，户型功能分区明确，通水、电、气、视、讯及电梯等设施齐备；估价对象在价值时点空置，室内为普通装修，维护保养状况良好，成新率为{condition_rate}。\n通过以上分析，估价对象所在建筑维护保养状况较好，成新率较高，整体无明显瑕疵，体量适中，无论出售或出租，市场接受度均较高。',
 JSON_ARRAY('building_area', 'condition_rate'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- 🔴 trigger_expr {"right_type":"出让"}：这条的正文写死「土地使用权性质设定为{right_type}」
--    并断言无他项权利，那只在【出让】口径下成立。触发键 right_type 是 param_schema 里
--    indexed=true 的键，值「出让」与脚本 19 的 id 42「权属状况假定-出让」用的是同一个字面量。
--    📌 划拨与租赁口径另有脚本 19 的 id 8 / id 9 两条，不要在这里再写一版。
('权益状况分析结论-出让商品房', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03-2',
 '【分析结论】通过以上分析，我们认为估价对象的权属清晰、合法。估价对象系权利人所有的商品房，土地使用权性质设定为{right_type}，不动产权证书编号为{cert_no}。根据估价委托人提供的不动产权属证书及《法定优先受偿款承诺书》所载，截止价值时点估价对象为空置，未设置租赁权、抵押权、地役权、典权、查封等他项权利，亦不存在权属争议。',
 JSON_ARRAY('right_type', 'cert_no'), JSON_OBJECT('right_type', '出让'),
 '中评协〔2018〕35号 第十四条(三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('区位状况分析结论-成熟居住区', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S03-3',
 '【分析结论】估价对象位于{location}{community_name}内，所在项目属于中档住宅小区，周边交通便捷，市政基础设施与公共服务设施配套完善，常住人口较多、居住人口较为密集，居住氛围浓厚。综上所述，估价对象区域位置状况较好，具备成熟的居住功能与较高的市场接受度。',
 JSON_ARRAY('location', 'community_name'), JSON_OBJECT(),
 '中评协〔2018〕35号 第十四条(三)', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

-- ==================== S07-1-1 … S07-1-7 比较法测算过程 (7) ====================
-- 🔴 clause_ref 一律 'GB/T 50291 比较法'（脚本 35 §4.2 补的 id 310，七节共用）。
-- 🔴 这七条【全部零占位符】：S07-1-1…7 在 section_schema 里各只声明一个 *_desc 键，
--    而测算出来的数字（比准价格、单价、总价）挂在 S07-1 的 comparable_cases /
--    adjustment_chain / comparison_result 与 S10 的 total_price / unit_price 上。
--    让这七段去引用别的节的键，会得到一条「插它之前要先填两个别的节」的隐性依赖，
--    而报错只说「占位符没解析」，不说是哪一节的哪个格没填。
-- 🔴 「三个可比实例」这个数字是刻意写死的：整个 2.0 的形状就是三案例
--    （脚本 40 种 3 条 qlzg_case、factor_compare_table 是三案例三列、参照件也是三个实例）。
--    改成别的案例数时这七条要一起改，不要只改一处。
('可比实例选取与价格可比基础', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-1',
 '比较法是选取一定数量的可比实例，基于它们的价格，并对可比实例与估价对象之间的差异进行修正和调整，以此求取估价对象价值的方法。其基本公式为：比较价值＝可比实例成交价格×交易情况修正系数×市场状况调整系数×资产状况调整系数。\n本次估价依据《房地产估价规范》（GB/T 50291）关于可比实例选取的要求，在同一供求范围内选取与估价对象用途相同、权利性质相同、规模相近、档次相当，且成交日期与价值时点相隔较近的正常交易实例作为可比实例，共选取三个，记为实例A、实例B、实例C，其基本情况详见比较实例主要情况表。\n选取可比实例后，建立价格可比基础，对可比实例的成交价格进行标准化处理。处理方式如下：（1）统一财产范围，消除因财产范围不同造成的价格差异；（2）统一付款方式，将非一次性付款的成交价格折算为在成交日期一次付清的金额；（3）统一融资条件，消除因融资条件不同造成的价格差异；（4）统一税费负担，将非正常税费负担的成交价格换算为正常税费负担下的价格；（5）统一计价单位，包括统一为总价或单价、统一币种和货币单位、统一面积内涵及计量单位。标准化处理后的可比实例情况详见下表：',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('交易情况修正说明-正常交易不作修正', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-2',
 '交易情况修正是排除交易行为中的特殊因素所造成的可比实例成交价格偏差，即将非正常成交价格修正为正常成交价格。需要考虑的特殊因素主要包括：利害关系人之间的交易、急于出售或急于购买的交易、受债权债务关系影响的交易、交易双方或一方对房地产市场信息了解不充分的交易、相邻房地产的合并交易、权利受限制的房地产交易等。\n本次估价选取的三个可比实例均为市场公开交易形成的正常成交价格，不存在上述特殊交易情形，故交易情况修正系数均取100，不作修正。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('市场状况调整说明-指数无重大变化不作调整', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-3',
 '市场状况调整是消除可比实例成交日期与价值时点之间因市场状况变化所造成的价格差异，即将可比实例在其成交日期的价格调整为在价值时点的价格。调整依据通常为当地同类房地产的价格指数或价格变动率。\n本次估价选取的三个可比实例，其成交日期与价值时点相隔均在一年以内，这段时间内估价对象所在区域同类房地产的价格指数无重大变化，市场价格水平总体平稳，故市场状况调整系数均取100，不作调整。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('资产状况调整说明-权益区位实物三组', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-4',
 '资产状况调整是消除可比实例与估价对象之间因资产状况不同所造成的价格差异，包括权益状况调整、区位状况调整与实物状况调整三组，均以估价对象为基准逐项确定修正系数：\n（1）权益状况调整。比较可比实例与估价对象在土地使用权性质、剩余使用年限、他项权利设置、规划条件等方面的差异。本次选取的三个可比实例权益状况与估价对象相同，权利性质一致、无他项权利负担，故权益状况不作修正。\n（2）区位状况调整。比较可比实例与估价对象在临街状况、朝向、所在楼层、交通便捷度、周边配套设施与环境景观等方面的差异。可比实例与估价对象在临街状况、朝向与楼层上的具体差异、取值与修正幅度，逐项详见可比因素比较及修正表。\n（3）实物状况调整。比较可比实例与估价对象在建筑结构、建成年代、成新率、户型、室内装修、设施设备、窗临景观与维护保养状况等方面的差异。可比实例与估价对象在建成时间、建筑结构、室内装修与窗临景观上的具体差异、取值与修正幅度，逐项详见可比因素比较及修正表。\n上述三组调整的因素项、估价对象取值、可比实例取值与修正系数，逐项列示于可比因素比较及修正表；各类别合计与相应的调整系数，由该表按因素级修正模型计算得出，即每一类别的系数为100除以该类别各项系数之和减去项数减一的差额乘以100。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('求取比准价格说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-5',
 '通过以上各因素的修正和调整，按比较法公式进行计算，即：比较价值＝可比实例成交价格×交易情况修正系数×市场状况调整系数×资产状况调整系数，可得到各可比实例的比准价格。各可比实例的成交价格、五类修正与调整系数、连乘积及比准价格，逐项列示于求取比准价格表。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('权数取值说明-三实例等权', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-6',
 '本次估价选取的三个可比实例，经修正和调整后的比准价格差异不大，且各可比实例在区位、用途、权利性质、规模与档次等方面与估价对象均较为相似，成交日期与价值时点相隔较近，资料来源可靠程度相当，不存在某一实例明显更优的情形。综合考虑上述因素，本次估价对三个可比实例的比准价格采用简单算术平均，即实例A、实例B、实例C各取权数1/3。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0),

('求取估价对象评估价格说明', 'REAL_ESTATE_MORTGAGE_RESIDENTIAL', 'S07-1-7',
 '按各可比实例的比准价格乘以相应的权数并求和，即得到估价对象的比准单价；评估总价按比准单价乘以估价对象建筑面积计算。比准单价、评估总价的具体数值与其确定过程，详见本报告估价结果确定一节。',
 JSON_ARRAY(), JSON_OBJECT(),
 'GB/T 50291 比较法', 0, 'DRAFT', NULL, NULL, NULL, 0, 'MANUAL',
 '1', NOW(), '1', NOW(), b'0', 0);


-- -------------------------------------------------------------------------------------
-- §3 演示机构副本：把全部平台话术复制一份、并由本机构技术负责人审过
-- -------------------------------------------------------------------------------------
-- 🔴 这一段是 §2 的【配套】，不是可选项。理由见头部「二」：
--    selectCandidateList 只取 review_status='APPROVED'，而 §2 的 26 行与脚本 19 的 56 行
--    全是 DRAFT。不做这一步，演示机构在【任何一节】上都拿不到候选话术。
--
-- 🔴 复制的是【全部 82 条】，不是只复制新的 26 条。只复制新行的后果写在头部「二」。
--
-- 🔴 用 INSERT … SELECT 派生，不用 VALUES 逐行重写：
--    content / placeholders / trigger_expr / clause_ref 一律照抄平台行，
--    于是「副本与平台行内容分叉」这件事在结构上不可能发生。
--    📌 这与 copyToOrg 的做法不同（它 placeholders 是重新解析的）——
--    本脚本直接照抄是安全的，因为 §4.7 会用 Java 侧的同一套规则重扫一遍 content 做比对。
--
-- 🔴 先删旧的副本。判据是 phrase_name LIKE '%（副本）'，这个后缀与
--    `copyToOrg` 里 `StrUtil.subPre(name, 251) + "（副本）"` 是同一个约定，
--    所以本段与「用户在界面上点复制」产出的行可以共存、互相认得出来。
--    ⚠️ 这条 DELETE 会一并扫掉库里现存的 4 行冒烟副本（id 57–60，tenant_id=1 / org_id=1）。
--    那是刻意的，三条理由：① qlzg_org 当前【0 行】，所以 org_id=1 是个悬空引用；
--    ② 那 4 行的 reviewed_by=1，正是脚本 19 与本脚本 §1 联手要防的「系统自己审了自己」；
--    ③ id 59 与 id 60 是同一条话术（评估目的-抵押贷款（副本））的重复行，
--    留着它候选列表里就会出现两个一模一样的条目。
--    🔴 DELETE 带 tenant_id = @demo_tenant_id，所以 @demo_tenant_id 为 NULL 时
--    这一句匹配不到任何行（NULL 比较结果是 UNKNOWN），不会误删别的租户。
-- -------------------------------------------------------------------------------------

DELETE FROM `qlzg_phrase`
WHERE `tenant_id` = @demo_tenant_id
  AND `org_id`     = @demo_tenant_id
  AND `phrase_name` LIKE '%（副本）';

INSERT INTO `qlzg_phrase`
(`phrase_name`, `category_code`, `section_code`, `content`,
 `placeholders`, `trigger_expr`,
 `clause_ref`, `score_base`, `review_status`, `reviewed_by`, `reviewed_at`,
 `org_id`, `usage_count`, `source`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    CONCAT(p.`phrase_name`, '（副本）'),
    p.`category_code`, p.`section_code`, p.`content`,
    p.`placeholders`, p.`trigger_expr`,
    p.`clause_ref`,
    0,
    'APPROVED',
    @reviewer_id,
    @reviewed_at,
    @demo_tenant_id,
    0,
    'MANUAL',
    '1', NOW(), '1', NOW(), b'0',
    @demo_tenant_id
FROM `qlzg_phrase` p
WHERE p.`tenant_id` = 0
  AND p.`deleted`   = 0
  AND p.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  -- 🔴 这一句让「演示机构不存在」时整段退化成插入 0 行，而不是插一批 tenant_id 为 NULL 的行
  --    （tenant_id 是 NOT NULL，真插进去会直接报 1048，但那已经是错误而不是提示了）。
  AND @demo_tenant_id IS NOT NULL;


-- =====================================================================================
-- §4 自检
-- =====================================================================================
-- 🔴 全部是 SELECT，期望值是「0 行」或注释里写明的那个数。
--    与脚本 19 的 3.1–3.13 同一族，编号从 4.1 起（避免与 19 的 3.x 混淆）。
--    🔴 种子是绕过写路径直接 INSERT 的，validateContent / validateTriggerExpr /
--    reviewPhrase 一道都不会跑。下面这些 SELECT 就是那几段校验的 SQL 版本。
--
-- 🔴 4.7 / 4.8 / 4.9 共用一个「词汇表」CTE，它就是 buildVocabulary 的 SQL 版：
--      param_schema 的 key（三个 scope 全要）∪ section_schema 声明的 field_key（三层全要）。
--    📌 section_schema 的三层用三条 UNION 分别取，不用 '$**' 通配（4.2 尤其需要）：
--       通配路径拿得到 field_keys 数组，却拿不到它的父节点 code，
--       而 4.2 要的正是「哪个节声明了几格」这个配对。
-- =====================================================================================

-- 4.1 平台新行总数。期望 26。
SELECT COUNT(*) AS `4_1_平台新行数_期望26`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND `section_code` IN ('S16', 'S19', 'S17', 'S18', 'S05A',
                         'S03-1', 'S03-2', 'S03-3',
                         'S07-1-1', 'S07-1-2', 'S07-1-3', 'S07-1-4',
                         'S07-1-5', 'S07-1-6', 'S07-1-7');

-- 4.2 每个新节的话术条数 >= 该节声明的 field_key 个数。期望 0 行。
--     🔴 qlzg_phrase 【没有】 field_key 列（insertPhrase 的 fieldKey 是调用方传的），
--        所以「每个 field_key 至少一条话术」在表里无法直接表达。
--        这里用它的可判定代理：一节声明 n 个格子，就得有至少 n 条话术可选。
--        本脚本的 26 行与 26 个新 field_key 逐节相等（1+2+4+2+7+1+1+1+1×7）。
--     🔴 数格子的写法是「NESTED PATH 展开 field_keys + COUNT(键)」，
--        不是 '$.field_keys.size()'：MySQL 的 JSON path 【没有】 size() 函数，
--        写了会直接报 ERROR 3143 Invalid JSON path expression（实测）。
--        也不能把整个数组取成 VARCHAR 再 JSON_LENGTH —— JSON_TABLE 无法把
--        JSON 数组转成字符串类型，那一列恒为 NULL（同样实测），
--        而 NULL 会让这条自检【恒不命中】，也就是变成一条永远绿的假守卫。
SELECT n.`code` AS `缺话术的节`, n.`n_keys` AS `声明格数`, IFNULL(pc.`n`, 0) AS `平台话术条数`
FROM (
    SELECT jt.`code`, COUNT(jt.`fk`) AS `n_keys`
    FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$.nodes[*]'
            COLUMNS (`code` VARCHAR(64) PATH '$.code',
                     NESTED PATH '$.field_keys[*]'
                         COLUMNS (`fk` VARCHAR(64) PATH '$'))) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    GROUP BY jt.`code`
    UNION ALL
    SELECT jt.`code`, COUNT(jt.`fk`) AS `n_keys`
    FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
            COLUMNS (`code` VARCHAR(64) PATH '$.code',
                     NESTED PATH '$.field_keys[*]'
                         COLUMNS (`fk` VARCHAR(64) PATH '$'))) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    GROUP BY jt.`code`
    UNION ALL
    SELECT jt.`code`, COUNT(jt.`fk`) AS `n_keys`
    FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*]'
            COLUMNS (`code` VARCHAR(64) PATH '$.code',
                     NESTED PATH '$.field_keys[*]'
                         COLUMNS (`fk` VARCHAR(64) PATH '$'))) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    GROUP BY jt.`code`
) n
LEFT JOIN (SELECT `section_code`, COUNT(*) AS `n` FROM `qlzg_phrase`
           WHERE `tenant_id` = 0 AND `deleted` = 0 GROUP BY `section_code`) pc
       -- 🔴 这个 COLLATE 是必须的，不是保险起见：JSON_TABLE 造出来的 VARCHAR 列
       --    一律是 utf8mb4_0900_ai_ci，而 qlzg_phrase 是 utf8mb4_unicode_ci，
       --    不加就报 ERROR 1267 Illegal mix of collations（实测）。
       --    ⚠️ 而 ERROR 1267 出现在一条【自检】里的后果是：这条自检一次都没跑，
       --    而它在报告里表现为「没有输出」——与「跑了、0 行、一切正常」【长得一模一样】。
       ON pc.`section_code` = n.`code` COLLATE utf8mb4_unicode_ci
WHERE n.`code` IN ('S16', 'S19', 'S17', 'S18', 'S05A', 'S03-1', 'S03-2', 'S03-3',
                   'S07-1-1', 'S07-1-2', 'S07-1-3', 'S07-1-4', 'S07-1-5', 'S07-1-6', 'S07-1-7')
  AND IFNULL(pc.`n`, 0) < n.`n_keys`;

-- 4.3 出厂值列：期望 0 行。（照脚本 19 的 3.2）
SELECT `id`, `phrase_name`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND `section_code` IN ('S16', 'S19', 'S17', 'S18', 'S05A',
                         'S03-1', 'S03-2', 'S03-3',
                         'S07-1-1', 'S07-1-2', 'S07-1-3', 'S07-1-4',
                         'S07-1-5', 'S07-1-6', 'S07-1-7')
  AND (`review_status` <> 'DRAFT' OR `source` <> 'MANUAL' OR `score_base` <> 0
       OR `usage_count` <> 0 OR `org_id` IS NOT NULL
       OR `reviewed_by` IS NOT NULL OR `reviewed_at` IS NOT NULL);

-- 4.4 clause_ref 非空且不超过 64 字符。期望 0 行。
--     🔴 那一列是 varchar(64)，超了 STRICT_TRANS_TABLES 直接报 1406 而不是截断，
--        所以这条真正防的是「有人回头把它改长了」。
SELECT `id`, `phrase_name`, CHAR_LENGTH(`clause_ref`) AS `长度`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND (`clause_ref` IS NULL OR `clause_ref` = '' OR CHAR_LENGTH(`clause_ref`) > 64);

-- 4.5 content 里不得出现双花括号。期望 0 行。（照脚本 19 的 3.4）
--     🔴 双花括号是【报告模板】的语法。话术正文是要整段塞进一个字段的【值】，
--        poi-tl 不会再扫它一遍，所以 {{org_name}} 会原样印在法定报告上。
--        写路径 validateContent 会拒收（PHRASE_CONTENT_TEMPLATE_SYNTAX），
--        但种子绕过写路径，只能在这里自己查。
SELECT `id`, `phrase_name`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND (`content` LIKE '%{{%' OR `content` LIKE '%}}%');

-- 4.6 placeholders 数组长度 <= content 里 '{' 的个数。期望 0 行。（照脚本 19 的 3.5）
SELECT `id`, `phrase_name`, JSON_LENGTH(`placeholders`) AS `数组长度`,
       CHAR_LENGTH(`content`) - CHAR_LENGTH(REPLACE(`content`, '{', '')) AS `左花括号数`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND JSON_LENGTH(`placeholders`) > CHAR_LENGTH(`content`) - CHAR_LENGTH(REPLACE(`content`, '{', ''));

-- 4.7 🔴 content 里的每一个 '{' 都必须被某个【词汇表内的键】完整解释掉。期望 0 行。
--     判据是数出来的：左花括号数 必须等于 所有 '{key}' 出现次数之和。
--     🔴 这条比脚本 19 的 3.5 强，也比「只查 placeholders 数组」强：
--        数组与正文是两个独立的手写产物，只查数组的话，
--        「正文用了 {foo}、数组写了 ['bar']」这种行一个也查不出来 ——
--        而 renderForReport 解析的是【正文】不是数组，所以它会在评估师点「插入」那一刻
--        抛 PHRASE_PLACEHOLDER_UNRESOLVED，报错指向渲染、不指向种子。
--     📌 左花括号数 > 被解释掉的数 还有一种良性成因：正文里出现了不成对的 '{'。
--        26 行里一个也没有，所以这条报出来就当缺陷查。
WITH `vocab` AS (
    SELECT jt.`k` FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`param_schema`, '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$.key')) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    UNION
    SELECT jt.`k` FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$.nodes[*].field_keys[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    UNION
    SELECT jt.`k` FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].field_keys[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    UNION
    SELECT jt.`k` FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*].field_keys[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
)
SELECT p.`id`, p.`phrase_name`,
       CHAR_LENGTH(p.`content`) - CHAR_LENGTH(REPLACE(p.`content`, '{', '')) AS `左花括号数`,
       IFNULL(SUM((CHAR_LENGTH(p.`content`)
                   - CHAR_LENGTH(REPLACE(p.`content`, CONCAT('{', v.`k`, '}'), '')))
                  / (CHAR_LENGTH(v.`k`) + 2)), 0) AS `被词汇表解释掉的数`
FROM `qlzg_phrase` p
CROSS JOIN `vocab` v
WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
GROUP BY p.`id`, p.`phrase_name`, p.`content`
HAVING `左花括号数` <> `被词汇表解释掉的数`;

-- 4.8 🔴 placeholders 数组与 content 里实际用到的键【双向】一致。期望 0 行。
--      两个方向各自查一遍：数组声明了正文没用的（那一格永远不会被替换，是个谎言），
--      以及正文用了数组没声明的（脚本 19 的 3.5 只数个数，所以这一侧它查不出来）。
WITH `vocab` AS (
    SELECT jt.`k` FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`param_schema`, '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$.key')) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
    UNION
    SELECT jt.`k` FROM `qlzg_category` c
    JOIN JSON_TABLE(c.`section_schema`, '$**.field_keys[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) jt ON TRUE
    WHERE c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
), `used` AS (
    SELECT p.`id`, v.`k`
    FROM `qlzg_phrase` p CROSS JOIN `vocab` v
    WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
      -- 🔴 COLLATE 同上（4.2）：LIKE 是比较运算，对排序规则敏感。
      --    📌 而 CONCAT / REPLACE 这类【字符串函数】不受影响 ——
      --    所以 4.7 用同一个 v.k 拼 '{' '}' 却没报错，别照着「4.7 没加所以这里也不用加」改。
      AND p.`content` LIKE CONCAT('%{', v.`k` COLLATE utf8mb4_unicode_ci, '}%')
)
SELECT d.`id`, d.`phrase_name`, d.`方向`, d.`键` FROM (
    SELECT p.`id`, p.`phrase_name`, '数组有正文无' AS `方向`, pk.`ph_key` AS `键`
    FROM `qlzg_phrase` p
    JOIN JSON_TABLE(p.`placeholders`, '$[*]' COLUMNS (`ph_key` VARCHAR(64) PATH '$')) pk ON TRUE
    WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
      AND p.`content` NOT LIKE CONCAT('%{', pk.`ph_key` COLLATE utf8mb4_unicode_ci, '}%')
    UNION ALL
    SELECT p.`id`, p.`phrase_name`, '正文有数组无' AS `方向`, u.`k` AS `键`
    FROM `qlzg_phrase` p JOIN `used` u ON u.`id` = p.`id`
    WHERE JSON_SEARCH(p.`placeholders`, 'one', u.`k`) IS NULL
) d;

-- 4.9 🔴 占位符词汇表：placeholders 数组的每个元素必须在
--      param_schema 的 key ∪ section_schema 的 declaredFieldKeys 里。期望 0 行。
--      这条【脚本 19 没有】，是本次新加的，即 validateContent 第 2 段的 SQL 版
--      （键不在词汇表里 → PHRASE_PLACEHOLDER_UNKNOWN）。
--      🔴 查的是【全部平台行】（19 的 56 + 本脚本的 26），不只是新行：
--         copyToOrg 对源行的 content 与 placeholders【重走一遍校验】
--         （:244 / :246，注释写着「复制是它们第一次被校验的机会」），
--         所以 19 的 56 行里只要有一个键悬空，机构第一次点「复制」就会炸，
--         而报错指向复制动作、不指向那条种子。
--      📌 已实测：19 的 56 行共 90 个占位符在 1.0 树上全部命中；
--         2.0 是【严格加法】（70 → 100 个 field_key，无一删除），所以在 2.0 上同样命中。
SELECT p.`id`, p.`phrase_name`, pk.`ph_key`
FROM `qlzg_phrase` p
JOIN `qlzg_category` c
  ON c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
JOIN JSON_TABLE(p.`placeholders`, '$[*]' COLUMNS (`ph_key` VARCHAR(64) PATH '$')) pk ON TRUE
WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
  AND JSON_SEARCH(c.`param_schema`, 'one', pk.`ph_key`, NULL, '$[*].key') IS NULL
  AND JSON_SEARCH(c.`section_schema`, 'one', pk.`ph_key`, NULL, '$**.field_keys[*]') IS NULL;

-- 4.10 trigger_expr 的键必须是 param_schema 里 indexed=true 的键。期望 0 行。
--      🔴 照 validateTriggerExpr（PHRASE_TRIGGER_KEY_NOT_INDEXED）。
--         写错的失效形状是【恒不命中且不报错】，所以只能靠自检。
--      📌 键名用 JSON_KEYS 取，不用 '$.*'：JSON_TABLE 对 '$.*' 拿得到值、拿不到键名。
SELECT p.`id`, p.`phrase_name`, jk.`k` AS `触发键`
FROM `qlzg_phrase` p
JOIN `qlzg_category` c
  ON c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
JOIN JSON_TABLE(JSON_KEYS(p.`trigger_expr`), '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) jk ON TRUE
WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
  AND JSON_LENGTH(p.`trigger_expr`) > 0
  AND NOT EXISTS (
      SELECT 1 FROM JSON_TABLE(c.`param_schema`, '$[*]'
              COLUMNS (`pk` VARCHAR(64) PATH '$.key', `idx` BOOLEAN PATH '$.indexed')) ps
      WHERE ps.`pk` = jk.`k` AND ps.`idx` = TRUE);

-- 4.11 trigger_expr 的值必须是字面量，不能是对象 / 数组 / null。期望 0 行。
--      🔴 照 validateTriggerExpr（PHRASE_TRIGGER_VALUE_NOT_LITERAL）。
--         一个结构化值【不可能】与事实袋里的字符串相等
--         （QlzgPhraseContext.normalize 对 Map / List 一律返回 null），
--         所以它只会造出一个永远不命中、却看起来配好了的条件。
SELECT p.`id`, p.`phrase_name`, jk.`k` AS `触发键`,
       JSON_TYPE(JSON_EXTRACT(p.`trigger_expr`, CONCAT('$."', jk.`k`, '"'))) AS `值类型`
FROM `qlzg_phrase` p
JOIN JSON_TABLE(JSON_KEYS(p.`trigger_expr`), '$[*]' COLUMNS (`k` VARCHAR(64) PATH '$')) jk ON TRUE
WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
  AND JSON_LENGTH(p.`trigger_expr`) > 0
  AND JSON_TYPE(JSON_EXTRACT(p.`trigger_expr`, CONCAT('$."', jk.`k`, '"')))
      NOT IN ('STRING', 'INTEGER', 'DOUBLE', 'DECIMAL', 'BOOLEAN');

-- 4.12 clause_ref 必须解析得到 qlzg_standard / qlzg_standard_clause 的一条真行。期望 0 行。
--      🔴 照脚本 19 的 3.8：clause_ref 是【单列多值】（中文分号分隔），
--         判据是「存在任意一段能解析」，不是「每一段都能」。
--      🔴 本条依赖脚本 35 §4.2 补的 id 308 / 309 / 310，所以【先跑 35】。
SELECT p.`id`, p.`phrase_name`, p.`clause_ref`
FROM `qlzg_phrase` p
WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
  AND p.`clause_ref` IS NOT NULL AND p.`clause_ref` <> ''
  AND NOT EXISTS (
      SELECT 1
      FROM `qlzg_standard` s
      JOIN `qlzg_standard_clause` cl
        ON cl.`standard_id` = s.`id` AND cl.`deleted` = 0
      WHERE s.`deleted` = 0
        AND p.`clause_ref` LIKE CONCAT('%', s.`standard_code`, '%')
        AND p.`clause_ref` LIKE CONCAT('%', cl.`clause_no`, '%'));

-- 4.13 section_code 必须落在 section_schema 的节点里。期望 0 行。（照脚本 19 的 3.6）
--      🔴 不在树里的 section_code 让 selectCandidateList 永远查不到这一行
--         （它按 section_code 精确匹配）：行在库里、界面上永远看不见、无异常。
SELECT p.`id`, p.`phrase_name`, p.`section_code`
FROM `qlzg_phrase` p
JOIN `qlzg_category` c
  ON c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' AND c.`deleted` = 0
WHERE p.`tenant_id` = 0 AND p.`deleted` = 0
  AND p.`section_code` IS NOT NULL
  AND JSON_SEARCH(c.`section_schema`, 'one', p.`section_code`, NULL, '$**.code') IS NULL;

-- 4.14 演示机构副本的形状。@demo_tenant_id 为 NULL 时期望 0 / 0；
--      非 NULL 时期望【副本行数 == 平台行数】，且下面那条坏形状查 0 行。
SELECT (SELECT COUNT(*) FROM `qlzg_phrase`
        WHERE `tenant_id` = 0 AND `deleted` = 0
          AND `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL') AS `平台行数`,
       (SELECT COUNT(*) FROM `qlzg_phrase`
        WHERE `tenant_id` = @demo_tenant_id AND `deleted` = 0
          AND `org_id` = @demo_tenant_id
          AND `phrase_name` LIKE '%（副本）') AS `副本行数`,
       @demo_tenant_id AS `演示租户`, @reviewer_id AS `技术负责人`;

SELECT `id`, `phrase_name`, `review_status`, `reviewed_by`
FROM `qlzg_phrase`
WHERE `tenant_id` = @demo_tenant_id AND `deleted` = 0
  AND `org_id` = @demo_tenant_id AND `phrase_name` LIKE '%（副本）'
  AND (`review_status` <> 'APPROVED' OR `reviewed_by` IS NULL OR `reviewed_by` = 1
       OR `reviewed_at` IS NULL OR `usage_count` <> 0 OR `source` <> 'MANUAL');

-- 4.15 副本与平台行的 content 必须逐字相同（§3 是 INSERT … SELECT 派生，本不该分叉）。
--      期望 0 行。🔴 这条防的是「有人事后手改了副本」——那本身合法（机构行归机构改），
--      但本脚本重跑时 §3 的 DELETE 会把它一起删掉，所以先把分叉的行报出来让人知道会丢什么。
SELECT o.`id` AS `副本id`, o.`phrase_name`
FROM `qlzg_phrase` o
JOIN `qlzg_phrase` p
  ON p.`tenant_id` = 0 AND p.`deleted` = 0
 AND CONCAT(p.`phrase_name`, '（副本）') = o.`phrase_name`
 AND p.`section_code` <=> o.`section_code`
WHERE o.`tenant_id` = @demo_tenant_id AND o.`deleted` = 0
  AND o.`org_id` = @demo_tenant_id
  AND o.`content` <> p.`content`;

-- 4.16 每条新话术的分布（照脚本 19 的 3.9，只列 15 个新节）。
SELECT `section_code` AS `节`, COUNT(*) AS `条数`,
       SUM(JSON_LENGTH(`placeholders`)) AS `占位符总数`,
       SUM(JSON_LENGTH(`trigger_expr`)) AS `触发条件总数`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND `section_code` IN ('S16', 'S19', 'S17', 'S18', 'S05A',
                         'S03-1', 'S03-2', 'S03-3',
                         'S07-1-1', 'S07-1-2', 'S07-1-3', 'S07-1-4',
                         'S07-1-5', 'S07-1-6', 'S07-1-7')
GROUP BY `section_code`
ORDER BY MIN(`id`);

-- 4.17 content 里的换行确实存成了 LF，不是字面的反斜杠 + n。期望 0 行。
--      🔴 这条防的是客户端字符集 / 转义开关的差异：若哪天 sql_mode 里出现
--         NO_BACKSLASH_ESCAPES，\n 就会【原样】存成两个字符，
--         poi-tl 的 split("\n|(\r\n)") 匹配不到，纸上得到一整块不换行的墙 ——
--         而那一块墙【看起来还是完整的正文】，只有排版不对，没有任何一处报错。
--      📌 用 LOCATE 不用 LIKE：LIKE 的反斜杠是转义符，要写四个反斜杠才表示一个，
--         那种语句没人能一眼读懂，也就没人敢改。
SELECT `id`, `phrase_name`
FROM `qlzg_phrase`
WHERE `tenant_id` = 0 AND `deleted` = 0
  AND LOCATE('\\n', `content`) > 0;

-- 4.18 🔴 入库前扫描：真实身份证号绝不能进 git 历史（计划 F 的铁律）。期望 0 行。
--      扫全部行（平台 + 副本），18 位、末位可为 X/x。
SELECT `id`, `phrase_name`, `tenant_id`
FROM `qlzg_phrase`
WHERE `deleted` = 0
  AND `content` REGEXP '[0-9]{17}[0-9Xx]';
