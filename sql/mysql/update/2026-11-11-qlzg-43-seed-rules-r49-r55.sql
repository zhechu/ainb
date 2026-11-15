-- =============================================================================
-- 启凌智估（qlzg）增量脚本 43：复核规则 R49–R55（7 行 qlzg_review_rule）
--                              + qlzg_report 两列（R55 的判据落库处）
-- =============================================================================
-- 事实源：交接文档 §10（R49–R55 的完整设计）、脚本 07（种子行的列形状与五条共同纪律）、
--          脚本 21 / 23（qlzg_report 补列的先例，本脚本对其中一条明确偏离，见第 1 节）、
--          脚本 35（S17 / S18 两个章节节点与它们的 bound_rules = ["R50"]）、
--          脚本 49（R49 的数据源：param_schema 项 + attrs 键 + 投影行）、
--          QlzgRuleFactKeys / QlzgRuleFactLoader / QlzgRuleFacts / QlzgRuleExprParams
--          （这一批的 Java 侧已落地，本脚本只灌数据）
-- 前置依赖：05（qlzg_review_rule 建表）、07（R01–R48 的 48 行）、
--            35（S17 / S18；R50 的 expr 引用它们）、
--            49（remaining_years；R49 的数据源）
-- 迭代：I5（I5-b 规则引擎）
--
-- 🔴 与脚本 15 / 17 / 18 / 20 / 21 / 22 / 23 / 35 … 49 同一条纪律：
--    增量脚本只能往前走，不回头改 03 / 05 / 07。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 0 节：与脚本 23「第 2 节」那段【不要新加 R49】的正面冲突
-- -------------------------------------------------------------------------------------
-- 脚本 23（2026-11-03）在决定「印满【缺值】的报告能定稿」这个缺陷怎么修时，
-- 明确否决了「新加一条 R49」，原话是：
--     「48 条是 V5 §11.9 钉的规则集，脚本 07 的种子行数被 QlzgSeedRulePinTest 钉住；
--       凭空多一条会让『本版本实现了哪 48 条』这个可核对的事实失去意义。」
-- 而本脚本灌的正是 R49–R55 七条。这一段把冲突讲清楚，免得下一个读到脚本 23 的人
-- 以为本脚本是「顺手加了一条」。
--
-- 【脚本 23 那两条理由，今天分别是什么状态】
--   ① 「QlzgSeedRulePinTest 钉住 48」—— 仍然成立，而它【不会红】：
--      那个测试自带一个只读脚本 07 的解析器（rules() / EXPECTED_RULE_COUNT = 48），
--      它钉的是「脚本 07 一个字没动」，不是「库里只有 48 条」。
--      本脚本一个字不改 07，所以那条 pin 照旧绿 —— 而它绿着恰恰是本脚本要的证据：
--      「V5 §11.9 那 48 条」这个可核对的事实没有被稀释，它仍然逐字对得上 07。
--   ② 「48 条是 V5 §11.9 钉的规则集」—— 也仍然成立。R49–R55 【不在】§11.9 那张表里，
--      它们来自另一份事实源：三份参照件自身那十几处内部矛盾（交接文档 §10.1）。
--      所以本脚本不是「把 §11.9 的 48 条改成 55 条」，而是「在 §11.9 之外补一族」。
--      ⇒ 生效面的可核对事实从「48 = §11.9」变成「48（07）+ 7（43）= 55」，
--        而钉它的是 QlzgRuleEnablementGuardTest 的三个字面量（36 / 19 / 55）。
--
-- 【脚本 23 的另一条理由需要单独回答，因为它对 R55 直接成立】
--   它说缺值该走【闸】不走【规则】，理由是：
--     「机构可以把复核降到 ADVISORY，但没有任何一种机构内控配置应该允许
--       交付一份印着【缺值】的报告。做成规则的话，它就跟着复核档位一起松掉了。」
--   🔴 这句话是对的，而 R55 确实是一条规则 —— 但它拦的【不是】脚本 23 拦的那个面：
--     脚本 23 加的是 value_missing_count（数【模型键】）+ 定稿闸 REPORT_VALUE_MISSING
--     （与复核档位无关）；那一道闸今天还在、一个字没动。
--     R55 加的是 empty_placeholder_count 与 mark_missing_count（数【纸上印出来的】），
--     覆盖的正是那一列数不到的形状 —— putTable 只在整张表为 null / 空时才往 missing
--     加一条，于是一张 22 行、其中 9 格印着【缺值】的表对 value_missing_count 贡献 0。
--   ⚠️ 但脚本 23 那条【档位】论证对 R55 依然适用，而本次没有替它补一道出稿期闸：
--     ADVISORY / OFF 档下 R55 不拦人，一份表格单元格里印着【缺值】的报告照样能定稿。
--     ⇒ 登记在本脚本末尾「登记不修」第 1 条，不在这里悄悄做成半截。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 0b 节：R50 需要一个交接文档 §10.3 没写的【第 9 个】事实键
-- -------------------------------------------------------------------------------------
-- §10.3 给 R50 的 expr 是：
--     sections.S17.textLen >= p.minMarketLen && sections.S18.textLen >= p.minHbuLen
-- 🔴 照这一句灌下去，R50 对【每一份】结果报告与测算成果表恒红，而且永久恒红。
--    证据链（三处，都在代码里，不是推测）：
--      ① §10.4 自己写的：「市场背景与最高最佳利用只在技术报告里」，
--         参照件的结果报告目录只有 13 项；
--      ② QlzgSectionOrdinals 的类注释：「2.0 的树里 S17 市场背景、S18 最高最佳利用
--         …都不在结果报告里」；
--      ③ QlzgPlatformTemplateFactory#selectNodes 取的是
--         RESULT_SECTION_CODES ∪ ruleDemandedCodes，而 QlzgRuleDemandedSections
--         【只收启用中的 BLOCK 规则】点名的章节码 —— R50 是 WARN，永远拽不进去。
--    ⇒ 结果报告上这两节根本没有 qlzg_report_section 行，textLen 恒为 0，
--      而 0 >= 800 为假。实测沙箱 14 份报告里 3 份是 RESULT，那 3 份会次次命中。
--
-- 🔴 一份恒红的 WARN 与一份恒绿的 BLOCK 是【同一种】坏。§11.9.1 纪律 3 点名要防的
--    那个循环（反复豁免 → 豁免多了它就等于不存在）在这里换了个形状：
--    复核工作台上一片黄、评估师学会不看它，于是 R50 真想抓的那个缺陷
--    （技术报告里这两节被写成两句通用话）跟着一起废掉。
--
-- ✅ 处置：给词表加第 9 个事实键 report.reportType（qlzg_report.report_type，NOT NULL，
--    装载器手里已经有这一行，零额外查询），R50 的 expr 加一个前置析取项 ——
--    形状逐字照 R20 / R40 / R44 那三条既有的「品类护栏」：
--        category.categoryCode != 'KEY_CORE_TECH' || subject.coreTechDisclosureMissingCount == 0
--    本条写成：
--        report.reportType != 'TECHNICAL' || (sections.S17.textLen >= … && sections.S18.textLen >= …)
-- 🔴 判据写成 != 'TECHNICAL' 而不是 == 'RESULT' || == 'CALC_SHEET'：
--    QlzgReportTypeEnum 有三档，将来加一档时前一种把新档默认【排除】在 R50 之外
--    （漏判，看得见、可修），后一种把新档默认【送进】R50（恒红，而没人会想到
--    去改一条规则的 expr）。与 QlzgReportTypeEnum#rendersFromDocxTemplate 同一个理由。
-- ⚠️ 于是 §10.3 那句「新事实键共 8 个」要读成 9 个，第 9 个是 report.reportType。
--    这一条要在交接时明确报出去，不能藏在脚本里。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 1 节：两列的形状为什么是【可空】——沿用脚本 31 之后的口径，不是脚本 23 的
-- -------------------------------------------------------------------------------------
-- 这一节第一版写错过一次，把错的版本记在这儿当反面教材：
--   第一版说「脚本 23 给 value_missing_count 定的是 NOT NULL DEFAULT 0，理由是
--   『一份还不存在的 Word 上确实一处缺值都没有』；那个理由对那一列成立，
--   对本脚本这两列不成立」，并据此论证两列要写成可空。
-- 🔴 结论对，前提假。实测 SHOW CREATE TABLE qlzg_report：那三列【现在全是】
--    int NULL DEFAULT NULL —— 而它们自己的 COMMENT 就把这件事记了一遍：
--    脚本 21 / 23 当初确实加的 NOT NULL DEFAULT 0，于是那两个脚本跑下去的那一刻，
--    库里已有的行全部拿到一个「看起来像测量结果」的假 0；【脚本 31】
--    （2026-11-05-qlzg-31-compose-counts-nullable.sql）把三列一律改成可空、
--    把存量的假 0 一律清成 NULL，并加了定稿闸
--    REPORT_COMPOSE_COUNTS_UNMEASURED = 1_042_007_043 对 NULL 不放行。
--    脚本 31 自己的原话：「诚实的那一环存在，但【不可达】——列是 NOT NULL，
--    永远不会有 null 送到前端。」
-- ⇒ 所以本脚本这两列不是在跟脚本 23 唱反调，而是【直接按脚本 31 证伪之后的口径写】，
--    五列同形（断言 3.10 与自检 5 把它钉成机器可查的，不再靠注释里的说法）。
--    那段弯路已经有人走过了，不必再走一遍。
-- 🔴 而第一版敢把假前提写进来，是因为它只读了脚本 23 的【原文】、没有读库里那一列
--    【现在】的定义。教训是通用的：增量脚本写下的形状会被后面的脚本改掉，
--    凡要论证「某一列是什么形状」，一律以 information_schema / SHOW CREATE TABLE 为准，
--    不要以某个更早的脚本的原文为准。
--
-- 🔴 但 R55 那半截论证跟列的 NULL 性【无关】，它照样成立，而且它才是本脚本真正的风险：
--    装载器读这两列走的是 zeroIfNull，于是「NULL ⇒ 补成 0 ⇒ R55 的 expr（== 0）恒真」。
--    存量 14 份报告一律 NULL ⇒ 🔴 一条【恒绿的 BLOCK】。而恒绿的 BLOCK 比没有这条规则更坏：
--      规则名在复核工作台上写着「空占位符与残留标记」、档位写着 BLOCK，
--      所有人都以为它拦着，实际它一次也没判过（风险 #8 的原话形状）。
--    挡它的是定稿闸那一道 NULL 拦：存量报告必须重新成文一次才能定稿，
--    而重新成文时 QlzgReportComposeServiceImpl 在【同一次 UPDATE】里把五个数一起写全。
--    ⚠️ 于是留了一个【残余的洞】：一份还没成过文的报告，复核照样能跑、R55 照样恒绿，
--       定稿闸要到定稿那一刻才响。这个洞的正确修法不是把它并进 R55，
--       而是给出稿期再加一道与复核档位无关的闸 —— 登记在末尾「登记不修」第 1 条。
-- ⚠️ 装载器那边的 zeroIfNull 【不是】漏洞，它是为了「复核跑在成文之前」这种形状下
--    aviator 不至于抛 Could not find variable（那一抛会让整次复核 FAILED，
--    而报错指着引擎、不指着「请先成文一次」）。响的那一道放在定稿闸上，那里能给人话。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 2 节：七条规则的共同纪律（照脚本 07，逐条遵守）
-- -------------------------------------------------------------------------------------
--   1. aviator 不是 SpEL。expr 是【机构可改的数据】，用 SpEL 等于把「改一条规则」
--      变成「在服务器上执行任意 Bean 方法」（脚本 07 处置 1，教科书级 RCE 原语）。
--      ⇒ 断言 1.5 机器化扫一遍七条新 expr 里的 SpEL 记号。
--   2. expr 一律是「对预聚合事实变量的布尔判断」，聚合在 QlzgRuleFactLoader 里做完。
--      七条里没有一条出现查询、循环或复杂算式（R49 那个 math.abs 是白名单内置函数）。
--   3. 阈值走 expr_params（p.*），法条写死的数字直接进 expr。
--      判据是「这个数会不会被机构调」：toleranceYears / minMarketLen / minHbuLen /
--      scaleYuanWan / groups 会 ⇒ 进 p.*；== 0 不会 ⇒ 直接写进 expr。
--   4. 新事实键必须在 QlzgRuleFactKeys 声明 available = true 且在 loader 里真的产出。
--      这一批的 9 个键全部已落地（Java 侧先行，本脚本只灌数据）——
--      断言 1.6 用「跑一次装载自检」替代不了，所以改成核对 QlzgRuleFactLoaderTest。
--   5. 🔴 message_template / suggestion_template 里不许出现 🔴 / ⚠ / ** / <b>：
--      它们会被渲染进 hit_detail、显示在复核工作台上，而那四处标记在前端是
--      【渲染不出来的字面量】（前端有 renderedMarkdownBan 守卫拦这类事）。
--      ⇒ 断言 1.7 用 HEX() 机器化扫。
--      ⚠️ description 列【可以】含 🔴（脚本 07 的先例：48 行里 40 行的 description 带它），
--         那是给开发看的列，不进 hit_detail。
--      🔴 但实测沙箱里有 14 行【种子】suggestion_template 带着 🔴 ——
--         那是脚本 07 的既有债，本脚本不改它（增量脚本不回头改 07），
--         登记在末尾「登记不修」第 2 条。
--   6. 🔴 message_template 必须带原始数值与阈值（脚本 07 纪律 3）。
--      少了它们规则能判但说不清凭什么判，而「评估师看不到依据就不会信任规则引擎，
--      转而要求关掉它」正是那一栏写的后果。⇒ 断言 1.8 扫每一条新 message_template
--      至少含一个 ${…}。
--
-- -------------------------------------------------------------------------------------
-- 🔴 第 3 节：幂等闸的形状，以及为什么【绝不 UPSERT】
-- -------------------------------------------------------------------------------------
-- 七条各一条 INSERT … SELECT … FROM DUAL WHERE NOT EXISTS (… rule_code = 'Rxx')。
--   · 自然键是 rule_code。🔴 uk_rule_code 是【全局唯一】索引、不含 tenant_id，
--     所以「已存在」的判据用 rule_code 就够；
--   · 🔴 判据【刻意不带】deleted = 0：软删行照样占号，带上的话「软删了 R49 再跑本脚本」
--     会撞 uk_rule_code 报 ERROR 1062，而那句报错不告诉操作者「有一行软删的占着号」
--     （脚本 38 同一条理由）；
--   · 🔴 绝不写成 ON DUPLICATE KEY UPDATE：UPSERT 会把「机构在配置页上改过的 expr /
--     阈值 / 文案」在下次重跑时静默改回种子值，而规则是【机构可改的数据】——
--     改回去这件事在审计链上只留下一行 update_time 变化，看不出是谁改的、改回了什么。
-- ⇒ 重跑本脚本的正确结果是「七条一条不多、一条不变」。
--
-- =============================================================================

SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
-- 🔴 上面这一句是【承重】的，不是形式：只带 --default-character-set=utf8mb4 的话
--    连接排序规则仍是 utf8mb4_0900_ai_ci，而 qlzg_review_rule 的全部文本列是
--    utf8mb4_unicode_ci ⇒ 本脚本每一处「字面量与列比较」都会
--    ERROR 1267 (HY000): Illegal mix of collations。实测踩过。

-- =============================================================================
-- §0 DDL：qlzg_report 加两列
--
-- 🔴 必须在 START TRANSACTION 之前：DDL 隐式提交，放进事务里等于把前面所有
--    断言的保护一起提交掉（§8.6 第 3 条）。
-- 🔴 刻意写成【裸 ALTER】、不做存在性判断（照脚本 21 / 23）：
--    重跑会在第一句就 ERROR 1060 (42S21): Duplicate column name，脚本当场停下。
--    那是【要的】—— 一个静默跳过的 DDL 会让操作者以为两列建好了，
--    而后面七条规则行照灌，R55 在第一次复核时读到不存在的列 ⇒ 整次 FAILED，
--    且报错指着引擎不指着「你漏跑了 DDL」（风险 #7）。
-- ⚠️ 所以本脚本的幂等验收（§9.7 第 7 条）分两半，跑法写在末尾「跑完之后」③：
--    DDL 那半是「重跑必须停在 ERROR 1060 且两列的形状没变」，
--    DML 那半是「注掉两句 ALTER 重跑，七条一行不多、update_time 一个都没变」。
-- =============================================================================

ALTER TABLE `qlzg_report`
    ADD COLUMN `empty_placeholder_count` int NULL DEFAULT NULL COMMENT '成文产物上「冒号后面直接跟句读」的空位处数，例如「实际查勘地址为：。」。注意：value_missing_count 数不到它 —— 那一列数的是模型键，而这一处的模型值并不为空（标签印出来了、值那一格是空的），判据是纸面的不是模型的。注意：判据刻意不是「段落以冒号结尾」，「评估假设如下：」是合法的。注意：由 QlzgRenderResidueScanner 在成文时扫产物写入，与 mark_missing_count 同一趟。注意：本列可空、存量行是 NULL 而不是 0 —— 补成 0 会让 R55（BLOCK）对全部存量报告恒绿，因为装载器走 zeroIfNull，「这一份 Word 从来没被测过」与「测过了、纸上一个都没有」在 env 里就长得一样了；定稿那道 NULL 闸（REPORT_COMPOSE_COUNTS_UNMEASURED）要求存量报告先重新成文一次' AFTER `value_missing_count`;

ALTER TABLE `qlzg_report`
    ADD COLUMN `mark_missing_count` int NULL DEFAULT NULL COMMENT '成文产物上【缺值】与【未映射】两个标记出现的次数，数的是出现次数不是单元格数（同一格里出现两次算两次）。注意：这两个标记刻意不带花括号，所以闸 B 的两个占位符计数（placeholder_remaining / placeholder_scan_hits）与 R10 都数不到它们，R55 补的正是这个缝。注意：与 value_missing_count 的差别在取样面 —— 那一列数的是去重之后的模型键，而 putTable 只在整张表为 null 或空时才往 missing 加一条，于是一张 22 行、其中 9 格印着【缺值】的表对它贡献 0；14 张表里 8 张是标签驱动的。注意：扫描必须覆盖表格单元格（含嵌套表格）与页眉页脚，只扫段落的话 QlzgReportTableBuilder#labelTable 那句「键写错就印【缺值】、R55 会抓住」的承诺是空的。注意：本列可空，理由与 empty_placeholder_count 逐字相同' AFTER `empty_placeholder_count`;

START TRANSACTION;

-- =============================================================================
-- 1. 断言（fail-closed：任一不成立即 ERROR 1048，事务不提交）
-- =============================================================================

-- 1.0 变量块：全部从库里【读】出来，一个都不重打
SET @project_no    = 'PJ202410290001';
SET @category_code = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';
SET @actor         = '1';

SELECT `p`.`id`, `p`.`tenant_id`
  INTO @project_id, @tenant_id
  FROM `qlzg_project` `p`
 WHERE `p`.`project_no` = @project_no AND `p`.`deleted` = b'0'
 ORDER BY `p`.`id` LIMIT 1;

SELECT `s`.`id`
  INTO @subject_id
  FROM `qlzg_subject` `s`
 WHERE `s`.`project_id` = @project_id AND `s`.`deleted` = b'0'
 ORDER BY `s`.`sort` ASC, `s`.`id` ASC LIMIT 1;

SET @category_id = (SELECT `c`.`id` FROM `qlzg_category` `c`
                     WHERE `c`.`category_code` = @category_code AND `c`.`deleted` = b'0'
                     ORDER BY `c`.`id` LIMIT 1);

-- 🔴 section_schema / param_schema 两列都【整列读进变量】：JSON_TABLE 的第一个参数
--    【不接受标量子查询】，直接写 JSON_TABLE((SELECT … ), '$[*]' …) 会
--    ERROR 1210 (HY000): Incorrect arguments to JSON_TABLE，
--    而那句报错完全不指方向（它说「参数不对」，而那个参数确实是合法 JSON）。
--    实测踩过（脚本 49 的变量块注释里记着同一条）。
SET @section_schema = (SELECT `c`.`section_schema` FROM `qlzg_category` `c`
                        WHERE `c`.`id` = @category_id);
-- 🔴 路径是 '$.nodes[*]' 不是 '$[*]'：这一列的形状是
--    {"nodes": [...], "schema_version": ..., "clause_standard": ...}。实测踩过。
SET @param_schema = (SELECT `c`.`param_schema` FROM `qlzg_category` `c`
                      WHERE `c`.`id` = @category_id);
-- ⚠️ 这一列的形状是【裸数组】，所以它的路径是 '$[*]'（与上面那一列不同）。
SET @subject_attrs = (SELECT `s`.`attrs` FROM `qlzg_subject` `s`
                       WHERE `s`.`id` = @subject_id);

SET @rules_before  = (SELECT COUNT(*) FROM `qlzg_review_rule`);
SET @on_before     = (SELECT SUM(`enabled` <> 0) FROM `qlzg_review_rule`);
SET @off_before    = (SELECT SUM(`enabled` = 0) FROM `qlzg_review_rule`);
SET @max_sort      = (SELECT MAX(`sort`) FROM `qlzg_review_rule`);
SET @new_before    = (SELECT COUNT(*) FROM `qlzg_review_rule`
                       WHERE `rule_code` IN ('R49','R50','R51','R52','R53','R54','R55'));

-- 跑前状态（信息性）—— 🔴 这一段是「变量块真的读到东西了吗」的可见分母
SELECT
    @project_id                                   AS `演示项目`,
    @subject_id                                   AS `演示标的`,
    @tenant_id                                    AS `租户`,
    @rules_before                                 AS `规则行_跑前48`,
    @on_before                                    AS `启用_跑前29`,
    @off_before                                   AS `停用_跑前19`,
    @max_sort                                     AS `最大sort_跑前480`,
    @new_before                                   AS `R49至R55_跑前0_重跑7`,
    (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'qlzg_report'
        AND `COLUMN_NAME` = 'empty_placeholder_count')  AS `新列1_跑前0_重跑1`,
    '43_0_跑前状态'                                AS `自检`;

-- -----------------------------------------------------------------------------
-- 1.1 🔴 脚本 49 已经跑过：remaining_years 与 cert_end_date 都已声明【且】已投影
--
--     这一条是脚本 49 末尾「跑完之后 ③」点名要本脚本钉的那一条，别简化掉。
--     🔴 判据是【声明 + 投影】两半的合取，不是任一半：
--        只声明不投影 ⇒ R49 读到 nil ⇒ expr 那半 == nil 成立 ⇒ 【恒绿】，
--        而恒绿的 BLOCK 是本脚本第 1 节点名要防的那个形状；
--        只投影不声明 ⇒ 下次在界面上改这个标的，QlzgSubjectServiceImpl#reproject
--        会 deleteBySubjectId 再 insertBatch(project(attrs))，而 project() 只投
--        param_schema 里声明过的键 ⇒ 那一行【静默消失】，R49 从此恒绿。
--     ⚠️ cert_end_date 是脚本 36 声明的（「+53 因素项 +1 证载终止日期项」），
--        这里一并核对：它是 R49 第二个年期的唯一来源，缺了它 R49 同样恒绿。
-- -----------------------------------------------------------------------------
CREATE TEMPORARY TABLE `_assert_43_script49_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_script49_ran`
SELECT IF(
    -- ① remaining_years 已在 param_schema 里声明（恰好一项）
    (SELECT COUNT(*) FROM JSON_TABLE(@param_schema, '$[*]'
          COLUMNS (`k` VARCHAR(64) PATH '$.key')) `jt`
      WHERE `jt`.`k` = 'remaining_years') = 1
    -- ② cert_end_date 同样已声明（脚本 36 那一项）
    AND (SELECT COUNT(*) FROM JSON_TABLE(@param_schema, '$[*]'
          COLUMNS (`k` VARCHAR(64) PATH '$.key')) `jt`
      WHERE `jt`.`k` = 'cert_end_date') = 1
    -- ③ 演示标的的 attrs 里有这个键
    AND JSON_CONTAINS_PATH(@subject_attrs, 'one', '$.remaining_years') = 1
    -- ④ 而且已经投影成一行（attr_value_num 非空）
    AND (SELECT COUNT(*) FROM `qlzg_subject_index`
          WHERE `subject_id` = @subject_id AND `attr_key` = 'remaining_years'
            AND `attr_value_num` IS NOT NULL) = 1
    -- ⑤ 证载终止日期也投影了，且 attr_value_date 非空（R49 第二个年期的输入）
    AND (SELECT COUNT(*) FROM `qlzg_subject_index`
          WHERE `subject_id` = @subject_id AND `attr_key` = 'cert_end_date'
            AND `attr_value_date` IS NOT NULL) = 1,
    1, NULL);
DROP TEMPORARY TABLE `_assert_43_script49_ran`;

-- -----------------------------------------------------------------------------
-- 1.2 🔴 脚本 35 已经跑过：S17 与 S18 两个节点都在 section_schema 里
--
--     R50 的 expr 引用 sections.S17.textLen / sections.S18.textLen。
--     🔴 少了这两个节点码的后果【不是】报错：QlzgRuleFactKeys 的 SECTION_CODES
--        是 Java 里的静态清单（已含 S16–S19），所以 textLen 照产出、恒为 0，
--        R50 于是对【每一份】报告恒红 —— 包括技术报告。
--        那正是第 0b 节要防的形状，只是换了个成因。
--     ⚠️ 顺带核对 bound_rules：脚本 35 在这两个节点上写了 ["R50"]，
--        即它【预期】本脚本会建出一条 rule_code 恰好叫 R50 的规则。
--        编号改了的话那个绑定就成了指向空气的指针（QlzgRuleFactLoader:176 明写
--        它【刻意不】从 bound_rules 反推必需章节，所以绑定是纯信息性的，
--        但界面上会显示出来，指错就是误导）。
-- -----------------------------------------------------------------------------
CREATE TEMPORARY TABLE `_assert_43_script35_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_script35_ran`
SELECT IF(
    (SELECT COUNT(*) FROM JSON_TABLE(@section_schema, '$.nodes[*]'
          COLUMNS (`code` VARCHAR(16) PATH '$.code')) `jt`
      WHERE `jt`.`code` IN ('S17','S18')) = 2
    AND (SELECT COUNT(*) FROM JSON_TABLE(@section_schema, '$.nodes[*]'
          COLUMNS (`code` VARCHAR(16) PATH '$.code',
                   `bound` JSON        PATH '$.bound_rules')) `jt`
          WHERE `jt`.`code` IN ('S17','S18')
            AND JSON_CONTAINS(`jt`.`bound`, JSON_QUOTE('R50'))) = 2,
    1, NULL);
DROP TEMPORARY TABLE `_assert_43_script35_ran`;

-- -----------------------------------------------------------------------------
-- 1.3 🔴 脚本 07 的 48 行一行没少（R01–R48 连续、无空洞）
--
--     这一条钉的是第 0 节那个承诺：「V5 §11.9 那 48 条」这个可核对的事实
--     没有被本脚本稀释。判据用 rule_code 的【字典序区间】而不是枚举 48 个码：
--     R01–R48 在 varchar 字典序下正好是连续区间（都是 R + 两位数字）。
-- -----------------------------------------------------------------------------
CREATE TEMPORARY TABLE `_assert_43_seed_untouched` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_seed_untouched`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `rule_code` >= 'R01' AND `rule_code` <= 'R48') = 48,
          1, NULL);
DROP TEMPORARY TABLE `_assert_43_seed_untouched`;

-- -----------------------------------------------------------------------------
-- 1.4 sort 490–550 这一段跑前是空的
--
--     🔴 判据刻意【不是】「max(sort) = 480」：那会把「机构自建规则用了 500」
--        这种合法形状也拦下来，而机构自建规则确实可以挑任何 sort。
--        真正要防的是「七条新规则与已有行 sort 撞车导致排序不稳定」——
--        而 QlzgSeedRuleScript#loadEffective 的排序是 sort 再 rule_code，
--        撞车不会出错、只会让顺序由 rule_code 决定。所以这一条只是信息性核对，
--        仍然写成断言是因为「跑前这一段非空」意味着有人已经手工插过 R49–R55 的
--        同 sort 行，那要看清楚再往下走。
-- -----------------------------------------------------------------------------
CREATE TEMPORARY TABLE `_assert_43_sort_free` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_sort_free`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `sort` BETWEEN 490 AND 550) = @new_before, 1, NULL);
DROP TEMPORARY TABLE `_assert_43_sort_free`;

-- =============================================================================
-- 2. 七条规则行
--
--    🔴 列清单与顺序【逐字】照脚本 07 的 INSERT（19 列），一个字不改：
--       QlzgSeedRuleScript 的解析器按这份清单对位取值，而 QlzgSeedRulePinTest
--       钉着「07 的清单没被动过」。本脚本用同一份清单，是为了让同一个解析器
--       能读这两处（见 QlzgRuleEnablementGuardTest 那条注释）。
--    🔴 expr_params 写成【字符串字面量】交给 MySQL 自己转 JSON，
--       不写 JSON_OBJECT(...)：那样解析器读到的是一个函数调用（OPAQUE），
--       everyDeclaredParamIsReferenced 就没法核对 p.* 有没有被 expr 或文案引用。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- R49：剩余年期与证载终止日期推算一致（BLOCK / STANDARD / REPORT）
--
-- 🔴 expr 与交接文档 §10.3 那一句有【三处】偏离，三处都是被迫的：
--    ① `== null` 改成 `== nil`：aviator 的空值字面量是 nil，写 null 会被当成
--       一个【叫 null 的变量】，而它不在 env 里 ⇒ 抛 Could not find variable ⇒
--       整次复核 FAILED，报错指着引擎（风险 #7）。
--    ② `abs(...)` 改成 `math.abs(...)`：沙箱的 FEATURE_SET 是 emptySet、
--       ALLOWED_CLASS_SET 也是 emptySet，裸 abs 不在白名单里。
--       实测 aviator 5.3.3 的 MathAbsFunction 对 BigDecimal 走的是
--       bd.abs(MathContext.UNLIMITED)，【精确】，不会先降成 double。
--    ③ 补了【第二个】nil 护栏（subject.remainingYears == nil）：
--       §10.3 只给了 remainingYearsFromCertDate 那一个，而 remainingYears
--       同样是「键照放、值可为 null」（标的属性里那一格没填时），
--       少了这半个护栏的话 nil 参与减法 ⇒ 抛 ⇒ 整次 FAILED。
-- 🔴 target_kind 是 REPORT 不是 FIELD：QlzgRuleTargetKindEnum 只有
--    FIELD / SECTION / CALC / REPORT 四档，【没有】SUBJECT 档，
--    而 FIELD 会去要一个 field_key 锚点 —— 拿不到时 QlzgRuleRunner 仍然落行，
--    但会往 hit_detail 里写 DETAIL_ANCHOR_MISSING，而那个标记的语义是
--    【数据有缺陷】，不是「这条规则不需要锚点」。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R49',
    '剩余年期与证载终止日期推算一致',
    '判据：标的属性里写的剩余年期，与按（证载终止日期 − 价值时点）/ 365 保留两位推算出来的那个，差不超过 p.toleranceYears。🔴 参照件自身就带着这一处矛盾：结果报告正文写 51.07 年，测算表 N36 那格是 =ROUND((N38-L36)/365,2) = 52.07 年，差恰好 1.0，落在容差边界上通过（所以种子数据上本条是绿的，反向变异要把 p.toleranceYears 调成 0.5）。🔴 两个年期任一侧缺值时本条放过（expr 里那两半 == nil）：那一格是不是必填由 R01 那一族管，不该由一条比较规则代管；而缺值时放 null 而不是不放键是刻意的，不放键会让 aviator 抛 Could not find variable、整次复核 FAILED，报错指着引擎不指着「这一格没填」。⚠️ 数据源是脚本 49（param_schema 项 + attrs 键 + 投影行三处一起），断言 1.1 钉着它。',
    'STANDARD',
    '中评协〔2018〕35号 第二十条',
    'BLOCK',
    'subject.remainingYears == nil || subject.remainingYearsFromCertDate == nil || math.abs(subject.remainingYears - subject.remainingYearsFromCertDate) <= p.toleranceYears',
    '{"toleranceYears": 1.0}',
    'REPORT',
    '标的属性里的剩余年期 ${subject.remainingYears} 年，与按证载终止日期推算的 ${subject.remainingYearsFromCertDate} 年相差超过容差 ${p.toleranceYears} 年',
    '剩余年期的口径是（证载终止日期 − 价值时点）÷ 365，保留两位。核对标的属性里的剩余年期与证载终止日期两格：哪一格录错了改哪一格，两格都改完之后重新成文，让正文与测算表印出同一个数',
    1, 490, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R49');
SET @s43_ins_r49 = ROW_COUNT();

-- -----------------------------------------------------------------------------
-- R50：市场背景与最高最佳利用两节非空（WARN / SPEC / SECTION）
--
-- 🔴 expr 的头一半是第 0b 节那个新增护栏，交接文档 §10.3 里没有它。
-- 🔴 定 WARN 不是 BLOCK：QlzgRuleDemandedSections 只收【启用中的 BLOCK】规则点名的
--    章节码，定 BLOCK 会把 S17 / S18 强塞进结果报告模板（§10.4）。
--    ⚠️ 副作用要认下来：R50 是 WARN ⇒ S17 / S18 永远不会被拽进结果报告 ⇒
--       这两节在结果报告上恒缺席 ⇒ 护栏那半恒真。这是【对的】，不是漏判。
-- 🔴 target_kind = SECTION ⇒ 锚点由 QlzgRuleRunner#sectionAnchorOf 取
--    expr 里【第一个】能对上章节码的 sections.* 路径，即 S17。
--    所以命中说明必须【同时点名两节与两个字数】—— 评估师从 S17 跳进来，
--    而真正短的那一节可能是 S18。
-- 🔴 clause_ref 用 GB/T 50291 估价技术报告：它正是脚本 35 写在 S17 / S18
--    自己 clause_ref 上的那一个串，且能对上 qlzg_standard_clause id 309
--    （「估价技术报告应当包含…市场背景描述与分析、最高最佳利用分析…」）。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R50',
    '技术报告的市场背景与最高最佳利用两节非空',
    '判据：技术报告的 S17 市场背景描述与分析不少于 p.minMarketLen 字、S18 最高最佳利用分析不少于 p.minHbuLen 字。🔴 定 WARN 不是 BLOCK，档位是被结构逼出来的：QlzgRuleDemandedSections 只收启用中的 BLOCK 规则点名的章节码，而定 BLOCK 会把 S17/S18 强塞进结果报告模板，而这两节只在技术报告里（参照件的结果报告目录只有 13 项）。🔴 expr 的头一半 report.reportType 不等于 TECHNICAL 是交接文档 §10.3 之外新加的护栏：没有它，结果报告与测算成果表上这两节的 textLen 恒为 0，本条对它们恒红，而一条恒红的 WARN 会被评估师学会不看，它真想抓的那个缺陷（技术报告里这两节被写成两句通用话）就跟着一起废掉（§11.9.1 纪律 3 那个循环）。report.reportType 因此是这一批的第 9 个事实键。⚠️ 锚点落在 S17，所以命中说明同时点名两节与两个字数。',
    'SPEC',
    'GB/T 50291 估价技术报告',
    'WARN',
    'report.reportType != ''TECHNICAL'' || (sections.S17.textLen >= p.minMarketLen && sections.S18.textLen >= p.minHbuLen)',
    '{"minMarketLen": 800, "minHbuLen": 400}',
    'SECTION',
    '技术报告的市场背景描述与分析（S17）当前 ${sections.S17.textLen} 字、最高最佳利用分析（S18）当前 ${sections.S18.textLen} 字，少于要求的 ${p.minMarketLen} 字与 ${p.minHbuLen} 字',
    '市场背景写本区域的供求状况、同类物业的价格与租金走势、近期政策变化对本项目的影响；最高最佳利用按合法性、技术可能性、财务可行性、价值最大化四步逐一论证并给出结论。两节都必须落在本项目与本区域上，通用段落不算字数达标',
    1, 500, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R50');
SET @s43_ins_r50 = ROW_COUNT();

-- -----------------------------------------------------------------------------
-- R51：案例建成年代差异已作年限修正（BLOCK / SPEC / REPORT）
--
-- 🔴 名称【不叫】交接文档 §10.3 那个「建成年代在标的、S03 正文、案例三处一致」：
--    那一句把 R23 的正文那一半与本条的案例那一半混成了一条，而正文那一半
--    R23 已经在判（纠正 32 之后它的比较面只剩 built_year 一个键）。
--    两个名字都写着「建成年代一致」的话，评估师命中时会以为是同一件事报了两次。
-- 🔴 系数 100 与系数为空是同一个意思（未作修正），判据在装载器的 uncorrected(...)。
-- 🔴 种子数据上本条【不命中】：三个案例与标的的建成年代全是 2010
--    （§9.4 已量过 F122 = 0 ⇒ F124 = 100）。⇒ 反向变异必须自己造数据（§10.8）。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R51',
    '案例建成年代差异已作年限修正',
    '判据：终选案例里建成年代与本标的不同、而因素表上建成时间那一项的系数是 100 或空的条数等于 0。🔴 这是 R23 的另一半，两者不重复：R23 比的是 S03 正文与标的属性（纠正 32 之后只剩 built_year 一个键），本条比的是标的属性与每一个终选案例，且差异有没有被因素系数解释。🔴 系数 100 与系数为空是同一个意思（未作修正），判据写在装载器的 uncorrected 里；只比 100 的话「那一项压根没填」这种更常见的情形会漏掉。🔴 名称刻意不叫交接文档 §10.3 那个「建成年代在标的、S03 正文、案例三处一致」—— 那一句把 R23 的正文一半与本条的案例一半混成了一条，两个名字都写着「建成年代一致」的话评估师会以为是同一件事报了两次。🔴 种子数据上本条不命中：三个案例与标的的建成年代全是 2010，所以反向变异必须自己 UPDATE qlzg_case 造一个不同年代的案例。',
    'SPEC',
    'GB/T 50291 比较法修正',
    'BLOCK',
    'subject.builtYearConsistencyMismatchCount == 0',
    NULL,
    'REPORT',
    '终选案例里有 ${subject.builtYearConsistencyMismatchCount} 个可比实例的建成年代与本标的不同，而因素表上建成时间那一项的系数是 100 或未填',
    '建成年代不同必须作年限修正：在案例修正表里给建成时间一项填一个不等于 100 的系数，并在测算说明里写明依据（耐用年限、已使用年限、成新率）。若两者年代其实相同，那是案例的建成年代录错了，去案例库改',
    1, 510, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R51');
SET @s43_ins_r51 = ROW_COUNT();

-- -----------------------------------------------------------------------------
-- R52：案例建筑结构差异已作结构修正（WARN / SPEC / REPORT）
--
-- 🔴 与 R51 的差别是【两侧都读冻结的因素表】（subject_value / case_value），
--    不读 qlzg_subject.attrs —— attrs 里【没有】building_structure 这个键，
--    读它会得到 nil，而 nil 与任何值比较都判「相同」⇒ 本条【恒绿】且不报错。
--    这是交接文档 §10.4「R52 同形」那句话掩盖掉的一个不对称，必须记下来。
-- 🔴 定 WARN：结构差异不必然要修正（同结构不同年代很常见，
--    而结构不同但成新率已经解释了差异的也很常见），R51 的年限差异则是必须修正的。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R52',
    '案例建筑结构差异已作结构修正',
    '判据：因素表上建筑结构那一项，对象取值与案例取值不同、而系数是 100 或空的条数等于 0。🔴 与 R51 的差别是两侧都读冻结的因素表（subject_value / case_value），不读 qlzg_subject.attrs —— attrs 里没有 building_structure 这个键，读它会得到 nil，而 nil 与任何值比较都判相同，本条会恒绿且不报错。这是交接文档 §10.4「R52 同形」那句话掩盖掉的一个不对称。定 WARN 因为结构差异不必然要修正（结构不同而成新率已经解释了差异的很常见），而 R51 的年限差异是必须修正的。⚠️ 名称不叫交接文档 §10.3 那个「结构描述与案例结构一致性」—— 那一句读起来像是还比正文，而本条两侧都不碰正文。',
    'SPEC',
    'GB/T 50291 比较法修正',
    'WARN',
    'subject.structureMismatchUncorrectedCount == 0',
    NULL,
    'REPORT',
    '因素表上有 ${subject.structureMismatchUncorrectedCount} 项建筑结构的对象取值与案例取值不同，而系数是 100 或未填',
    '结构不同（例如钢混对砖混）通常要作结构修正：给建筑结构一项填一个不等于 100 的系数并写明依据。若本项目的结构差异不足以影响价值（或已被成新率一项吸收），在测算说明里写明不单独修正的理由',
    1, 520, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R52');
SET @s43_ins_r52 = ROW_COUNT();

-- -----------------------------------------------------------------------------
-- R53：总价取整口径一致（BLOCK / SPEC / CALC）
--
-- 🔴 三个来源，刻意【不是】四个：
--    ① fields.total_price 的渲染值（人手打）
--    ② qlzg_calc_result.final_value（引擎算）
--    ③ fields.amount_in_words 反解析回来的数（人手打）
--    交接文档 §10.4 说脚本 47 送来「第四个独立比对源」final_value_in_words ——
--    🔴 它【不算】独立源：它是引擎从 final_value 生成的，与 ② 同源。
--    把它算进来的坏法是可算的：引擎那一支算错时，② 与 ④ 会【一起】错，
--    于是「四个源里有三个一致」这种形状反而更容易被判成通过。
-- ⚠️ §10.4 写的列名 result_value 是错的，qlzg_calc_result 上那一列叫 final_value。
-- 🔴 p.scaleYuanWan 缺省【不回落】：回落成 0 的话参照件那两个互相矛盾的总价
--    （技术报告 135.61 万、测算表 135.55 万）换算之后都是 136 ⇒ 本条从此恒绿，
--    而规则名仍写着「总价取整口径一致」（QlzgRuleExprParams#integer 的注释）。
-- 🔴 message_template 必须印 ${p.scaleYuanWan}：QlzgRuleEnablementGuardTest 的
--    everyDeclaredParamIsReferenced 把 p.* 的引用面算成「expr ∪ 两个模板」，
--    而 scaleYuanWan 只在模板里被引用（它不进 JAVA_READ_PARAMS，
--    因为它的值是【一个数】、印出来是人话，与 groups 那个 List<List> 不同）。
--    少了这个占位符，那条守卫会红。
-- 🔴 target_kind = CALC（跳测算页），与 R09 / R31 / R34 同一档。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R53',
    '总价取整口径一致',
    '判据：总价换算到万元、保留 p.scaleYuanWan 位之后，三个来源必须相等 —— 正文手打的总价、测算引擎算出的 final_value、正文大写金额反解析回来的数。🔴 参照件里真实存在这一处矛盾：技术报告写 135.61 万（用取整单价 9850），测算表写 135.55 万（用未取整的 9845.15）。🔴 final_value_in_words 刻意不算第四个来源：它是引擎从 final_value 生成的，与第二个同源，加进来只会让「引擎自己算错」这一种事故更容易被抵消（四个源里三个一致反而更像通过）。⚠️ 交接文档 §10.4 写的列名 result_value 是错的，本条读的是 final_value。🔴 p.scaleYuanWan 缺省不回落：回落成 0 的话那两个互相矛盾的总价换算之后都是 136，本条从此恒绿，而规则名仍写着总价取整口径一致。',
    'SPEC',
    'GB/T 50291 报告用字规范',
    'BLOCK',
    'calc.totalPriceRoundingMismatchCount == 0',
    '{"scaleYuanWan": 2}',
    'CALC',
    '总价按万元保留 ${p.scaleYuanWan} 位换算之后有 ${calc.totalPriceRoundingMismatchCount} 处口径不一致：正文手打的总价、测算引擎算出的总价、正文大写金额（${fields.amount_in_words.rendered}）这三个来源必须相等',
    '先定一个口径（本项目是万元保留两位），再把三处都改成同一个数：正文的总价数字、测算引擎的结果、正文的大写金额。若差异来自单价取整（用取整单价乘面积，还是用未取整单价乘完再取整），在测算说明里写明用的是哪一种，并让三处都按它算',
    1, 530, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R53');
SET @s43_ins_r53 = ROW_COUNT();

-- -----------------------------------------------------------------------------
-- R54：互斥选项必须择一（BLOCK / SPEC / REPORT）
--
-- 🔴 expr_params.groups 是【数组的数组】。QlzgRuleExprParams#groups 对
--    缺键 / 不是数组的数组 / 空数组 / 组内不足两项 —— 四种都【抛】，绝不回落。
--    回落的坏法是可算的：空组表会让这项检查恒判「没有矛盾」，
--    而机构在配置页上多打一个逗号，R54 就开始对每一份报告判红，
--    而红的那一条是 BLOCK、拦的是定稿。
-- 🔴 命中说明用 ${report.mutuallyExclusiveOffendingGroups} 点名是哪几组，
--    【刻意不】印 ${p.groups}：那是 List<List<String>>，渲染器只做 String.valueOf，
--    纸上会印出 [[已设立抵押, 未设立抵押], [记载建成年份, 未记载建成年份]] ——
--    一串 Java 的 ArrayList.toString()，而这句话要跟着报告归档 30 年。
-- 🔴 判据的面是【全部章节正文】，不是某一节：参照件里那两处并存
--    （result.txt 的 187/189 与 211/213）分别在两个不同的小节，
--    而「模板占位符没择一」这件事与它落在哪一节无关。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R54',
    '互斥选项必须择一',
    '判据：p.groups 里每一组互斥选项，在全部章节正文里恰好出现一个。两个计数分别抓两种事故 —— 一个都没出现是漏填，两个及以上同时出现是没择一。🔴 证据在参照件里：result.txt 的 187/189 与 211/213 各有两段互斥文本并存，那是模板占位符没择一的真实事故，不是假想形状；两处分属不同小节，所以判据的面是全部正文而不是某一节。两组种子值逐字照参照件。⚠️ 命中说明用 mutuallyExclusiveOffendingGroups 点名是哪几组，刻意不印 p.groups —— 那是数组的数组，渲染器只做 String.valueOf，纸上会印出一串 Java 的 ArrayList.toString()，而这句话要跟着报告归档 30 年。🔴 机构可以在配置页上加自己的互斥组；多加一个逗号会让本条对每一份报告判红，而它是一条 BLOCK。',
    'SPEC',
    'GB/T 50291 报告四性',
    'BLOCK',
    'report.mutuallyExclusiveUnchosenCount == 0 && report.mutuallyExclusiveBothChosenCount == 0',
    '{"groups": [["已设立抵押", "未设立抵押"], ["记载建成年份", "未记载建成年份"]]}',
    'REPORT',
    '正文里有 ${report.mutuallyExclusiveBothChosenCount} 组互斥选项同时出现、${report.mutuallyExclusiveUnchosenCount} 组一个都没出现：${report.mutuallyExclusiveOffendingGroups}',
    '互斥选项只能留一个：删掉不成立的那一段，并把模板里对应的占位符绑定到实际取值上，重新成文。一个都没出现的那一组说明这一处根本没填，去报告编辑器里补上；补完之后搜一遍全文，确认这两组里每组都只剩一处',
    1, 540, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R54');
SET @s43_ins_r54 = ROW_COUNT();

-- -----------------------------------------------------------------------------
-- R55：空占位符与残留标记（BLOCK / SPEC / REPORT）
--
-- 🔴 与既有那道定稿闸 REPORT_VALUE_MISSING【不重复】，两者的取样面不同：
--    那一列数【模型键】（rendered.missing() 去重之后的名字个数），
--    而 putTable 只在整张表为 null / 空时才往 missing 加一条
--    ⇒ 一张 22 行、其中 9 格印着【缺值】的表，对它的贡献是 0；
--    14 张表里 8 张是标签驱动的。本条数的是【纸上印出来的】。
-- 🔴 一个字段【可以有值】，而值本身就是【缺值】（那是话术插错了）——
--    那种形状 REPORT_VALUE_MISSING 永远抓不到，本条能。
-- ⚠️ 档位论证见第 0 节末：ADVISORY / OFF 档下本条不拦人，
--    而 value_missing_count 那道闸与档位无关。差额登记在末尾「登记不修」第 1 条。
-- 🔴 clause_ref 用 §7.2 闸 B（产品内部闸口定义），与 R10 逐字相同 ——
--    那是个【产品内部指针】，在 qlzg_standard_clause 里查不到，
--    而 law_domain = SPEC 的 requiresExternalClause() 是 true，
--    ⇒ I19 的 G-04 上线那天 R10 与 R55 都会被判成孤儿。
--    这是 R10 的既有债、不是本脚本新造的，登记在末尾「登记不修」第 3 条。
-- -----------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT
    'R55',
    '成文产物上没有空占位符与残留标记',
    '判据：成文产物上「冒号后紧跟句读」的空位处数等于 0，且【缺值】与【未映射】两个标记的出现次数等于 0（覆盖表格单元格、嵌套表格与页眉页脚）。🔴 这两个标记刻意不是花括号形状，所以闸 B 的两个探测器与 R10 都抓不到它们，本条补的正是这个缝。🔴 与 value_missing_count 那道定稿闸不重复：那一列数的是模型键，而 putTable 只在整张表为 null 或空时才往 missing 加一条 —— 一张 22 行、其中 9 格印着【缺值】的表对它贡献 0；14 张表里 8 张是标签驱动的。🔴 一个字段可以有值、而值本身就是【缺值】（话术插错了），那种形状那道闸永远抓不到。🔴 本条的两个计数在存量报告上是 NULL，装载器补成 0，所以定稿那道 NULL 闸从三列扩成五列：存量报告必须重新成文一次才能定稿。',
    'SPEC',
    '§7.2 闸 B（产品内部闸口定义）',
    'BLOCK',
    'report.emptyPlaceholderCount == 0 && report.markMissingCount == 0',
    NULL,
    'REPORT',
    '成文后的产物上有 ${report.emptyPlaceholderCount} 处冒号后面直接跟句读的空位、${report.markMissingCount} 处【缺值】或【未映射】标记（含表格单元格与页眉页脚）',
    '这两类都不带花括号，所以在报告编辑器里搜「{{」是搜不到的：搜「：。」找到空位，搜「【缺值】」和「【未映射】」找到残留标记。空位去补那一格的值；【缺值】说明字段值为空，去填值；【未映射】说明占位符没绑字段，去映射面板绑定。改完必须重新成文，这两个数只在成文时重算',
    1, 550, @actor, NOW(), @actor, NOW(), b'0', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `qlzg_review_rule` WHERE `rule_code` = 'R55');
SET @s43_ins_r55 = ROW_COUNT();

-- =============================================================================
-- 3. 灌完之后的断言（fail-closed）
-- =============================================================================

-- 3.1 七条都在库里，且 sort 逐条对上
CREATE TEMPORARY TABLE `_assert_43_seven_landed` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_seven_landed`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `rule_code` IN ('R49','R50','R51','R52','R53','R54','R55')
              AND `tenant_id` = 0 AND `enabled` = 1) = 7
          AND (SELECT COUNT(*) FROM `qlzg_review_rule`
                WHERE (`rule_code` = 'R49' AND `sort` = 490)
                   OR (`rule_code` = 'R50' AND `sort` = 500)
                   OR (`rule_code` = 'R51' AND `sort` = 510)
                   OR (`rule_code` = 'R52' AND `sort` = 520)
                   OR (`rule_code` = 'R53' AND `sort` = 530)
                   OR (`rule_code` = 'R54' AND `sort` = 540)
                   OR (`rule_code` = 'R55' AND `sort` = 550)) = 7,
          1, NULL);
DROP TEMPORARY TABLE `_assert_43_seven_landed`;

-- 3.2 🔴 七条的 severity / law_domain / target_kind 三列都在枚举认得出的取值里
--
--     🔴 这一条不是形式：那三个枚举的 of(...) 一律【静默回落】——
--        severity 认不出来给 BLOCK、law_domain 给 LAW、target_kind 给 REPORT。
--        所以一个笔误不会报错，它会把一条 WARN 悄悄变成 BLOCK（拦住定稿），
--        或把一条 SPEC 悄悄变成 LAW（在 30 年档案里宣称自己有法律授权）。
CREATE TEMPORARY TABLE `_assert_43_enums_known` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_enums_known`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `rule_code` BETWEEN 'R49' AND 'R55'
              AND (`severity`    NOT IN ('BLOCK','WARN','INFO')
                OR `law_domain`  NOT IN ('LAW','REGULATION','STANDARD','SPEC',
                                         'EXPERT_GUIDE','ORG_INTERNAL')
                OR `target_kind` NOT IN ('FIELD','SECTION','CALC','REPORT'))) = 0,
          1, NULL);
DROP TEMPORARY TABLE `_assert_43_enums_known`;

-- 3.3 🔴 EXPERT_GUIDE + BLOCK 仍然为 0（脚本 07 §1.2 那条边界，本脚本不能打破它）
CREATE TEMPORARY TABLE `_assert_43_guide_ceiling` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_guide_ceiling`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `law_domain` = 'EXPERT_GUIDE' AND `severity` = 'BLOCK') = 0, 1, NULL);
DROP TEMPORARY TABLE `_assert_43_guide_ceiling`;

-- 3.4 🔴 七条新 expr 里没有任何 SpEL 记号（第 2 节纪律 1）
--
--     扫的是 #{ 、T( 、@ 、new 、getClass 五个记号。
--     ⚠️ 这五个记号在【aviator】里也都是非法或无意义的，所以扫到就是笔误，
--        不存在「合法用法被误报」的情形。
CREATE TEMPORARY TABLE `_assert_43_no_spel` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_no_spel`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `rule_code` BETWEEN 'R49' AND 'R55'
              AND (`expr` LIKE '%#{%' OR `expr` LIKE '%T(%' OR `expr` LIKE '%@%'
                OR `expr` LIKE '%new %' OR `expr` LIKE '%getClass%')) = 0,
          1, NULL);
DROP TEMPORARY TABLE `_assert_43_no_spel`;

-- 3.5 🔴 七条的两个模板列里没有 🔴 / ⚠ / ** / <b>（第 2 节纪律 5）
--
--     🔴 用 HEX() 比对，不用 CHAR(n USING utf8mb4)：
--        实测 CHAR(128308 USING utf8mb4) 返回 NULL —— CHAR() 把参数当【字节】
--        而不是码点（HEX(CHAR(128308)) = 01F534，三个字节，不是合法 utf8mb4 序列），
--        于是那一句 LIKE 恒不匹配、断言恒通过，而它会【看起来】是在检查。
--        一个恒通过的检查比没有检查更坏。
--     🔴 HEX 的十六进制串比对不存在跨字符边界的假匹配：utf8mb4 是自同步编码，
--        0xF0 只可能作四字节序列的首字节、0xE2 只可能作三字节序列的首字节，
--        而 0x2A（*）与 0x3C（<）只可能是 ASCII。
--     ⚠️ 这一条只扫【本脚本新灌的七行】。种子里那 14 行带 🔴 的 suggestion_template
--        是脚本 07 的既有债，登记不修（末尾第 2 条）。
CREATE TEMPORARY TABLE `_assert_43_templates_clean` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_templates_clean`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `rule_code` BETWEEN 'R49' AND 'R55'
              AND (   HEX(`message_template`)    LIKE '%F09F94B4%'
                   OR HEX(`suggestion_template`) LIKE '%F09F94B4%'
                   OR HEX(`message_template`)    LIKE '%E29A%A0%'
                   OR HEX(`suggestion_template`) LIKE '%E29A%A0%'
                   OR `message_template`         LIKE '%**%'
                   OR `suggestion_template`      LIKE '%**%'
                   OR `message_template`         LIKE '%<b>%'
                   OR `suggestion_template`      LIKE '%<b>%')) = 0,
          1, NULL);
DROP TEMPORARY TABLE `_assert_43_templates_clean`;

-- 3.6 🔴 七条的 message_template 都带原始数值或阈值（第 2 节纪律 6）
--
--     判据是「至少含一个 ${…}」。⚠️ 这一条【刻意松】：它抓不到「印了占位符、
--     但印的不是判据用到的那个数」，那一种要靠 QlzgRuleEnablementGuardTest 的
--     everyDeclaredParamIsReferenced（它按 expr ∪ 两个模板算 p.* 的引用面）。
CREATE TEMPORARY TABLE `_assert_43_msg_has_values` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_msg_has_values`
SELECT IF((SELECT COUNT(*) FROM `qlzg_review_rule`
            WHERE `rule_code` BETWEEN 'R49' AND 'R55'
              AND `message_template` LIKE '%${%') = 7, 1, NULL);
DROP TEMPORARY TABLE `_assert_43_msg_has_values`;

-- 3.7 🔴 expr_params 的形状：三条给了参数、四条是 NULL，且给了的那三条键名对得上
--
--     🔴 R53 的键必须是 scaleYuanWan、R54 的必须是 groups、R49 的必须是 toleranceYears、
--        R50 的必须是 minMarketLen 与 minHbuLen —— 键名写错的后果【不是】报错：
--        QlzgRuleExprParams 缺键时抛 IllegalArgumentException，
--        QlzgRuleRunner 把它落成一行 error、整次运行 FAILED，
--        而报错里带的是键名，看不出「种子里那个键名打错了」。
--     ⚠️ 用 JSON_KEYS 而不是 JSON_SEARCH：JSON_SEARCH 找的是【字符串】，
--        而这里要找的是键名，且 JSON_SEARCH(col,'one',false,…) 对 JSON 布尔值
--        【找不到】（脚本 48 的排查里实测过这个坑）。
--     🔴 判据用 JSON_LENGTH + JSON_CONTAINS_PATH 的合取，【不】用
--        JSON_KEYS(...) = CAST('["a","b"]' AS JSON)：后者依赖 MySQL 归一化对象时
--        给键排的那个序，而那个序（先按字节长度、再按字节值）是【实现细节】，
--        写死它等于把一条断言押在一个没人承诺过的行为上 ——
--        它今天过、某次小版本升级之后开始恒红，而红的那一句看不出是排序变了。
--        长度 + 逐键存在性两个条件的合取与「键集恰好是这几个」等价，且不依赖任何序。
CREATE TEMPORARY TABLE `_assert_43_params_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_params_shape`
SELECT IF(
    (SELECT COUNT(*) FROM `qlzg_review_rule`
      WHERE `rule_code` IN ('R51','R52','R55') AND `expr_params` IS NULL) = 3
    AND (SELECT JSON_LENGTH(`expr_params`) = 1
          AND JSON_CONTAINS_PATH(`expr_params`, 'one', '$.toleranceYears')
          FROM `qlzg_review_rule` WHERE `rule_code` = 'R49') = 1
    AND (SELECT JSON_LENGTH(`expr_params`) = 2
          AND JSON_CONTAINS_PATH(`expr_params`, 'all', '$.minMarketLen', '$.minHbuLen')
          FROM `qlzg_review_rule` WHERE `rule_code` = 'R50') = 1
    AND (SELECT JSON_LENGTH(`expr_params`) = 1
          AND JSON_CONTAINS_PATH(`expr_params`, 'one', '$.scaleYuanWan')
          FROM `qlzg_review_rule` WHERE `rule_code` = 'R53') = 1
    AND (SELECT JSON_LENGTH(`expr_params`) = 1
          AND JSON_CONTAINS_PATH(`expr_params`, 'one', '$.groups')
          FROM `qlzg_review_rule` WHERE `rule_code` = 'R54') = 1
    -- R54 的组表：两组，且每组不少于两项（少于两项时 QlzgRuleExprParams#groups 会抛，
    -- 而那一抛会让这个机构的每一份报告都定不了稿）
    AND (SELECT JSON_LENGTH(`expr_params`, '$.groups') FROM `qlzg_review_rule`
          WHERE `rule_code` = 'R54') = 2
    AND (SELECT MIN(JSON_LENGTH(`g`.`grp`)) FROM `qlzg_review_rule` `r`
          CROSS JOIN JSON_TABLE(`r`.`expr_params`, '$.groups[*]'
               COLUMNS (`grp` JSON PATH '$')) `g`
          WHERE `r`.`rule_code` = 'R54') >= 2,
    1, NULL);
DROP TEMPORARY TABLE `_assert_43_params_shape`;

-- 3.8 🔴 R53 的 message_template 里必须有 ${p.scaleYuanWan}，
--      而 R54 的两个模板里【不得】有 ${p.groups}
--
--     前半：scaleYuanWan 不在 QlzgRuleFacts.JAVA_READ_PARAMS 里，
--           它唯一的引用面就是模板 ⇒ 少了它 everyDeclaredParamIsReferenced 会红。
--     后半：${p.groups} 渲染出来是一串 Java 的 ArrayList.toString()（见 R54 的注释）
--           ⇒ 它必须【不出现】，而这件事没有任何 Java 守卫会拦，只能在这里钉。
CREATE TEMPORARY TABLE `_assert_43_param_placeholders` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_param_placeholders`
SELECT IF(
    (SELECT `message_template` LIKE '%${p.scaleYuanWan}%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R53') = 1
    AND (SELECT COUNT(*) FROM `qlzg_review_rule`
          WHERE `rule_code` = 'R54'
            AND (`message_template` LIKE '%${p.groups}%'
              OR `suggestion_template` LIKE '%${p.groups}%')) = 0
    AND (SELECT `message_template` LIKE '%${report.mutuallyExclusiveOffendingGroups}%'
          FROM `qlzg_review_rule` WHERE `rule_code` = 'R54') = 1,
    1, NULL);
DROP TEMPORARY TABLE `_assert_43_param_placeholders`;

-- 3.9 🔴 七条 expr 里出现的每一个点号路径都在词表里
--
--     这一条是 SQL 侧能做到的最接近「expr 引用的事实键存在吗」的检查。
--     🔴 它【做不到】真检查：MySQL 没有正则捕获组，只能把七个已知路径逐个 LIKE。
--        真正的检查在 Java 侧 —— QlzgRuleRunner 的 firstUnavailable(paths)
--        在编译之前就把「词表里没有 / available = false」的路径挑出来落成 error 行。
--        ⇒ 这一条的价值是「灌完立刻看得见」，不等第一次复核。
--     ⚠️ 判据写成「七个已知路径都在对应那条 expr 或模板里出现」，
--        而不是「expr 里没有别的路径」—— 后者要正则捕获，MySQL 给不了。
CREATE TEMPORARY TABLE `_assert_43_fact_paths` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_fact_paths`
SELECT IF(
    (SELECT `expr` LIKE '%subject.remainingYearsFromCertDate%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R49') = 1
    AND (SELECT `expr` LIKE '%report.reportType%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R50') = 1
    AND (SELECT `expr` LIKE '%sections.S17.textLen%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R50') = 1
    AND (SELECT `expr` LIKE '%sections.S18.textLen%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R50') = 1
    AND (SELECT `expr` LIKE '%subject.builtYearConsistencyMismatchCount%'
      FROM `qlzg_review_rule` WHERE `rule_code` = 'R51') = 1
    AND (SELECT `expr` LIKE '%subject.structureMismatchUncorrectedCount%'
      FROM `qlzg_review_rule` WHERE `rule_code` = 'R52') = 1
    AND (SELECT `expr` LIKE '%calc.totalPriceRoundingMismatchCount%'
      FROM `qlzg_review_rule` WHERE `rule_code` = 'R53') = 1
    AND (SELECT `expr` LIKE '%report.mutuallyExclusiveUnchosenCount%'
      FROM `qlzg_review_rule` WHERE `rule_code` = 'R54') = 1
    AND (SELECT `expr` LIKE '%report.mutuallyExclusiveBothChosenCount%'
      FROM `qlzg_review_rule` WHERE `rule_code` = 'R54') = 1
    AND (SELECT `expr` LIKE '%report.emptyPlaceholderCount%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R55') = 1
    AND (SELECT `expr` LIKE '%report.markMissingCount%' FROM `qlzg_review_rule`
      WHERE `rule_code` = 'R55') = 1,
    1, NULL);
DROP TEMPORARY TABLE `_assert_43_fact_paths`;

-- 3.10 🔴 两列的位置：33 / 34，且 compose_stale 被推到 35；🔴 并把「五列同形」钉死
--
--      这样五个成文计数在列序上连续（30 placeholder_remaining / 31 placeholder_scan_hits /
--      32 value_missing_count / 33 empty_placeholder_count / 34 mark_missing_count），
--      而 QlzgReportServiceImpl#finalizeReport 那道 NULL 闸读的正是这五列。
--      ⚠️ 列序本身【不是】判据（Java 按列名读），钉它是为了让人在
--         SHOW CREATE TABLE 里一眼看出「这五个是一族」。
-- 🔴 后半截（五列一律 int / YES / NULL）是这一版【新加】的，理由见第 1 节：
--    第一版的注释断言「前三列是 NOT NULL DEFAULT 0」而那是假的（脚本 31 已经改掉了），
--    一个只写在注释里的形状主张就是这么悄悄烂掉的。改成断言之后，
--    哪天有人再把某一列改回 NOT NULL DEFAULT 0（那会重新造出脚本 31 清掉的那种假 0），
--    本脚本重跑就会红在这一行，而不是要等下一个人去读 SHOW CREATE TABLE。
CREATE TEMPORARY TABLE `_assert_43_columns` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_columns`
SELECT IF(
    (SELECT `ORDINAL_POSITION` FROM `information_schema`.`COLUMNS`
      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'qlzg_report'
        AND `COLUMN_NAME` = 'empty_placeholder_count') = 33
    AND (SELECT `ORDINAL_POSITION` FROM `information_schema`.`COLUMNS`
      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'qlzg_report'
        AND `COLUMN_NAME` = 'mark_missing_count') = 34
    AND (SELECT `ORDINAL_POSITION` FROM `information_schema`.`COLUMNS`
      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'qlzg_report'
        AND `COLUMN_NAME` = 'compose_stale') = 35
    AND (SELECT COUNT(*) FROM `information_schema`.`COLUMNS`
      WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'qlzg_report'
        AND `COLUMN_NAME` IN ('placeholder_remaining','placeholder_scan_hits',
                              'value_missing_count','empty_placeholder_count',
                              'mark_missing_count')
        AND `IS_NULLABLE` = 'YES' AND `COLUMN_DEFAULT` IS NULL
        AND `COLUMN_TYPE` = 'int') = 5,
    1, NULL);
DROP TEMPORARY TABLE `_assert_43_columns`;

-- 3.11 🔴 存量报告的两列一律是 NULL，没有一个是 0
--
--      第 1 节那条理由的验收点：填 0 会让 R55 对全部存量报告恒绿。
CREATE TEMPORARY TABLE `_assert_43_legacy_null` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_43_legacy_null`
SELECT IF((SELECT COUNT(*) FROM `qlzg_report`
            WHERE `empty_placeholder_count` IS NOT NULL
               OR `mark_missing_count` IS NOT NULL) = 0, 1, NULL);
DROP TEMPORARY TABLE `_assert_43_legacy_null`;

-- =============================================================================
-- 4. 自检（跑完肉眼核对，不做判断）
-- =============================================================================

-- 自检 1：生效面 36 开 / 19 关 / 55 总
-- 期望：启用 = 36，停用 = 19，总 = 55
-- 🔴 这三个数被 QlzgRuleEnablementGuardTest 的三个字面量钉着（EXPECTED_ENABLED = 36、
--    OFF_ITERATION_NOT_BUILT 10 条、OFF_FACT_UNAVAILABLE 9 条）。
--    对不上的话【启动即红】，而那三个数是「规则集有没有被悄悄改动」的唯一防线。
-- ⚠️ 交接文档 §10.7 / §8.3 写的是 34 / 19 / 53 —— 那是把「R49–R55 里
--    R37–R46 那 10 条本来就已经停用」算漏了的口径，实测真值是 36 / 19 / 55。
SELECT
    SUM(`enabled` <> 0)                        AS `启用_应36`,
    SUM(`enabled` = 0)                         AS `停用_应19`,
    COUNT(*)                                   AS `总_应55`,
    @s43_ins_r49 + @s43_ins_r50 + @s43_ins_r51 + @s43_ins_r52
      + @s43_ins_r53 + @s43_ins_r54 + @s43_ins_r55  AS `本次插入_首跑7_重跑0`,
    '43_自检1_生效面'                           AS `自检`
FROM `qlzg_review_rule`;

-- 自检 2：七条新行长什么样
SELECT `rule_code`, `rule_name`, `law_domain`, `severity`, `target_kind`,
       `enabled`, `sort`, `clause_ref`,
       CHAR_LENGTH(`expr`)               AS `expr_字数`,
       CHAR_LENGTH(`description`)        AS `desc_字数_上限500`,
       CHAR_LENGTH(`message_template`)   AS `msg_字数_上限1000`,
       CHAR_LENGTH(`suggestion_template`) AS `sug_字数_上限1000`,
       `expr_params`
FROM `qlzg_review_rule`
WHERE `rule_code` BETWEEN 'R49' AND 'R55'
ORDER BY `sort`;
-- 期望：7 行；四个字数列都【小于】各自上限（desc < 500、msg < 1000、sug < 1000）；
--       R51 / R52 / R55 的 expr_params 是 NULL，其余四条有值。
-- 🔴 字数列顶到上限的话 MySQL 会【截断而不报错】（非严格模式）或 ERROR 1406（严格模式），
--    而截断一条 expr 会得到一条语法错的规则 ⇒ 第一次复核就 FAILED。

-- 自检 3：按 severity / law_domain / target_kind 看七条的分布
SELECT `severity`, `law_domain`, `target_kind`, COUNT(*) AS `n`,
       GROUP_CONCAT(`rule_code` ORDER BY `rule_code`) AS `codes`
FROM `qlzg_review_rule`
WHERE `rule_code` BETWEEN 'R49' AND 'R55'
GROUP BY `severity`, `law_domain`, `target_kind`
ORDER BY `severity`, `law_domain`, `target_kind`;
-- 期望：BLOCK 5 条（R49 STANDARD/REPORT、R51 SPEC/REPORT、R53 SPEC/CALC、
--       R54 SPEC/REPORT、R55 SPEC/REPORT），WARN 2 条（R50 SPEC/SECTION、R52 SPEC/REPORT）。
-- 🔴 EXPERT_GUIDE 0 条 —— 断言 3.3 钉着它不能被打破。

-- 自检 4：clause_ref 在 qlzg_standard / qlzg_standard_clause 里能不能对上（信息性，不是断言）
-- 🔴 这一条第一版也是错的：它拿 clause_ref 去比 qlzg_standard_clause.clause_title，
--    七条全打 0，而 R50 那条其实对得上。原因是比错了列、也比错了方向 ——
--    clause_title 装的是【长句】（id 309 的是「估价技术报告应当包含估价对象描述与分析、
--    市场背景描述与分析、最高最佳利用分析…」），clause_ref 装的是【短标签】，
--    两边无论谁 LIKE 谁都不可能相等。
-- ✅ 实测出来的口径是 `<qlzg_standard.standard_code> + 一个空格 + <clause_no>`，逐字相等：
--    standard_code 就是「GB/T 50291」「中评协〔2018〕35号」这些文号
--    （🔴 它们【不在】standard_name 里 —— std_id 8 的 standard_name 是「房地产估价规范」，
--     第一版正是因此断言「GB/T 50291 这个前缀在库里根本不存在」，那也是错的），
--    clause_no 则不总是编号，GB/T 50291 那一批用的是「估价技术报告」「用字规范」这类短名。
-- 期望（本脚本第 4 次实测，2026-11-11）：
--   exact_hit     R49 = 1、R50 = 1，R51/R52/R53/R54/R55 = 0
--   std_half_hit  R49–R54 = 1（文号那一半都对得上），R55 = 0
-- 🔴 全库口径下的分子分母（同一次实测）：55 条规则里【只有 8 条】能逐字对上，
--    其中脚本 07 那 48 条占 6 条（12.5%），本脚本这 7 条占 2 条（28.6%）。
--    ⇒ 所以「对不上」是【既有债的大头】，不是本脚本新造的；本脚本这七条的命中率
--      还比种子那一批高一点。
-- 🔴 这一列【刻意不做成断言】：口径是本脚本实测【推断】出来的，从来没有任何一处
--    代码或文档正式定义过它；而 I19 的 G-04（法条可解析性）才是定这件事的地方。
--    做成断言的话，本脚本会红在一件不是它造成、也不是它能修的事情上，
--    并且等于替 I19 先把口径钉死。⇒ 登记在末尾「登记不修」第 3 条（含 R51–R54
--    那四条为什么没改成逐字对得上的取舍）。
SELECT `r`.`rule_code`, `r`.`clause_ref`,
       EXISTS(SELECT 1 FROM `qlzg_standard` `s`
                JOIN `qlzg_standard_clause` `sc`
                  ON `sc`.`standard_id` = `s`.`id` AND `sc`.`deleted` = b'0'
              WHERE `s`.`deleted` = b'0'
                AND CONCAT(`s`.`standard_code`, ' ', `sc`.`clause_no`) = `r`.`clause_ref`) AS `exact_hit`,
       EXISTS(SELECT 1 FROM `qlzg_standard` `s`
              WHERE `s`.`deleted` = b'0'
                AND `r`.`clause_ref` LIKE CONCAT(`s`.`standard_code`, ' %'))               AS `std_half_hit`
FROM `qlzg_review_rule` `r`
WHERE `r`.`rule_code` BETWEEN 'R49' AND 'R55'
ORDER BY `r`.`sort`;

-- 自检 5：qlzg_report 的五个成文计数在列序上连续，且【五列同形】
SELECT `ORDINAL_POSITION`, `COLUMN_NAME`, `COLUMN_TYPE`, `IS_NULLABLE`, `COLUMN_DEFAULT`
FROM `information_schema`.`COLUMNS`
WHERE `TABLE_SCHEMA` = DATABASE() AND `TABLE_NAME` = 'qlzg_report'
  AND `ORDINAL_POSITION` BETWEEN 30 AND 35
ORDER BY `ORDINAL_POSITION`;
-- 期望：30 placeholder_remaining / 31 placeholder_scan_hits / 32 value_missing_count /
--       33 empty_placeholder_count / 34 mark_missing_count
--       —— 🔴 五列一律 int、IS_NULLABLE = YES、COLUMN_DEFAULT = NULL；
--       35 compose_stale 是 tinyint、NO、0。
-- 🔴 这一条第一版的期望写的是「前三个 int NOT NULL DEFAULT 0、后两个可空」，是假的：
--    脚本 21 / 23 当初确实加的 NOT NULL DEFAULT 0，存量行因此拿到假 0，
--    而脚本 31 把三列一律改成可空并清掉了那些假 0。完整来龙去脉见第 1 节。
--    断言 3.10 已经把「五列同形」变成机器可查的，这里只是给人看列序。
-- ⚠️ compose_stale 不在这五列一族里：它是个布尔【标记】不是计数，
--    没有「还没测过」这一档（建行的那一刻就知道成文有没有过期），所以 NOT NULL DEFAULT 0 是对的。

-- 自检 6：入库前扫描（阶段 6 步骤 2 的铁律）
--         🔴 本脚本新写的字面量里有地址词（「云溪路」这类）吗？没有 ——
--            七条规则的文案讲的都是判据与修法，不含任何项目名、地址、姓名、证件号。
--            但仍然机器化兜一次底，因为这一批文案是【要跟着报告归档 30 年】的东西。
--         🔴 模式串收进一个变量：阶段 6 步骤 2 那道 grep -rn 是「命中即停」的，
--            而多处 REGEXP 各写一遍会让本脚本自己变成多个命中点
--            （脚本 40 accepted 的命中数是 2、脚本 41 是 2、脚本 49 是 1，全是注释）。
SET @s43_real_name_pat = '四季豪廷|龙腾二路|郫筒镇';

SELECT
    (SELECT COUNT(*) FROM `qlzg_review_rule`
      WHERE `rule_code` BETWEEN 'R49' AND 'R55'
        AND (   CONCAT_WS('|', `rule_name`, `description`, `clause_ref`,
                            `message_template`, `suggestion_template`)
                REGEXP '[0-9]{17}[0-9Xx]'
             OR CONCAT_WS('|', `rule_name`, `description`, `clause_ref`,
                            `message_template`, `suggestion_template`)
                REGEXP @s43_real_name_pat))                          AS `新七行_疑似身份证或真名_期望0`,
    (SELECT COUNT(*) FROM `qlzg_review_rule`
      WHERE `rule_code` BETWEEN 'R49' AND 'R55'
        AND HEX(CONCAT_WS('|', `message_template`, `suggestion_template`))
            LIKE '%F09F94B4%')                                      AS `新七行模板_带红点_期望0`,
    '43_自检6_入库前扫描'                                            AS `自检`;
-- 期望：0 / 0
-- 🔴 命中即停：真实身份证号进 git 历史是不可逆的（§8.1 铁律）。
-- ⚠️ 这一条只扫本脚本新灌的七行，不是全库扫描 —— 全库那一道归阶段 6 步骤 2。

-- =============================================================================
-- 5. 收尾
-- =============================================================================
SELECT
    @rules_before                                              AS `规则行_跑前`,
    (SELECT COUNT(*) FROM `qlzg_review_rule`)                  AS `规则行_跑后_应55`,
    @on_before                                                 AS `启用_跑前`,
    (SELECT SUM(`enabled` <> 0) FROM `qlzg_review_rule`)       AS `启用_跑后_应36`,
    (SELECT COUNT(*) FROM `qlzg_review_rule`
      WHERE `rule_code` LIKE 'R4%' OR `rule_code` LIKE 'R5%')  AS `R4x与R5x_应16`,
    (SELECT COUNT(*) FROM `qlzg_report`
      WHERE `empty_placeholder_count` IS NULL)                 AS `存量报告_两列为NULL_应14`,
    '43_5_收尾'                                                AS `自检`;
-- 🔴 `R4x与R5x` 这一列是脚本 49 收尾那一列（期望 9）的后继：
--    脚本 07 灌的 48 条里 LIKE 'R4%' 命中 R40–R48 共 9 条、LIKE 'R5%' 命中 0 条；
--    本脚本加 R49–R55 七条之后是 9 + 7 = 16。
--    ⚠️ 取到别的数说明有第三条脚本动过规则行。

COMMIT;

-- =============================================================================
-- 六、跑完之后
--
--    ① 🔴 **必须重启后端**：`QlzgRuleEnablementGuardTest` 是【启动期】跑的
--       （它读 sql/mysql/update/*.sql 而不是读库），而装载器的 selfCheck 在
--       第一次复核时才跑。不重启的话，本脚本灌的七条要到下一次复核才被看见，
--       而那一次复核若发生在 Java 侧还没部署新词表的实例上，
--       九条新事实键一条都不在 env 里 ⇒ 七条规则全部 error ⇒ 整次 FAILED。
--       ⇒ 🔴 **Java 侧与本脚本必须同批部署**，先后顺序是「先部署 jar、再跑脚本」。
--    ② 🔴 幂等验收（§9.7 第 7 条）分两半，不能在脚本里做（脚本没法重跑自己）：
--       · DDL 那半：原样再执行一遍本文件，期望在第一句 ALTER 上
--         **ERROR 1060 (42S21): Duplicate column name 'empty_placeholder_count'**，
--         脚本当场停下、后面一句都不跑。这是【要的】结果，不是失败。
--       · DML 那半：把两句 ALTER 注掉再执行一遍，期望
--         自检 1 的「本次插入」= **0**、四个总数一个都没变（55 / 36 / 19 / 16）、
--         且七行的 `update_time` 与首跑【逐字相同】。
--         🔴 判据是「真·空插入」：update_time 变了说明有人把它写成了 UPSERT。
--         🔴 **「注掉两句 ALTER」是把那两条【整条语句】注掉，不是注掉以 ALTER TABLE
--            开头的那一行**：它们各跨两行（`ALTER TABLE ...` 换行 `ADD COLUMN ... ;`），
--            只注首行会把 `ADD COLUMN` 那半截留成一句没有主语的话，
--            报 **ERROR 1064 ... near 'ADD COLUMN `empty_placeholder_count` int NULL ...'**。
--            写这一条的人自己先踩了一次（2026-11-11 实测），所以把错误原文留在这儿。
--         ✅ 这半已经跑过并通过（2026-11-11，沙箱 ainb_dryrun_41）：EXIT = 0、零 ERROR，
--            本次插入 = 0，总数 55 / 36 / 19 / 16 一个没动，
--            七行的 create_time 与 update_time 全部仍是首跑那一刻的
--            `2026-11-11 06:25:38`（逐字比对过）⇒ 是真·空插入，没有谁把它写成 UPSERT。
--            同一次跑还确认了自检 4（R49 / R50 exact_hit = 1，R51–R54 只有 std_half_hit，
--            R55 两个都 0）与自检 5（五列一律 int / YES / NULL，compose_stale tinyint / NO / 0），
--            以及断言 3.10 新加的那半截「五列同形」= 5。
--    ③ 下一个脚本没有了 —— 本脚本是 §11.1 那条执行序的最后一步：
--       35 → 36 → 37 → 44 → 45 → 46 → 47 → 48 → 38 → 39 → 40 → 41 → 42 → 49 → 43。
--       接下来是阶段 6 的端到端与取证。
--    ④ 🔴 阶段 6 的相关义务（§10.8）：七条各做一次【反向变异】，
--       只做「不命中」等于没验证（一个写错的 env 路径、一个恒真的表达式，
--       都会让规则永远不命中且永不报错 —— 风险 #8）。
--       · R49：改 expr_params 的 toleranceYears 1.0 → 0.5（比改数据便宜，一次 UPDATE）。
--         种子数据上 |52.07 − 51.07| = 1.0 恰好落在边界通过，调成 0.5 就命中。
--       · R50：把演示项目里一份 TECHNICAL 报告的 S17 正文截短到 800 字以下。
--         ⚠️ 顺手验一次护栏：对一份 RESULT 报告跑复核，本条【不该】命中。
--       · R51：UPDATE qlzg_case SET built_year = 2014（三个案例与标的今天全是 2010）。
--         🔴 改之前先把原值 SELECT 出来记进 _logs/：那三行是脚本 40 种的，
--            重跑 40 补不回来（幂等闸 WHERE NOT EXISTS 会跳过）。
--       · R52：UPDATE qlzg_case_adjustment 的 case_value（建筑结构那一项）。
--       · R53：把 fields.total_price 的渲染值改成与 final_value 差一分钱以上的数。
--       · R54：往任一节正文里塞一段「已设立抵押」+「未设立抵押」并存的话。
--       · R55：往一张表的单元格里塞一个【缺值】，重新成文。
--         🔴 这一条是 §10.4 那个「最硬前置义务」的验收点：
--            只扫段落的话表格里的标记数不到，而 14 张表里 8 张是标签驱动的。
--       ⚠️ **不要在反向变异期间把复核模式降到 ADVISORY / OFF**（§7 的 D-8）：
--          降档之后规则照跑但不拦定稿，于是「命中」这件事在界面上看不出来，
--          你会以为变异没生效。
--
-- =============================================================================
-- 七、登记不修（本脚本看见了、但不在这里修的事）
--
--    1. 🔴 **R55 缺一道与复核档位无关的出稿期闸。**
--       脚本 23 第 2 节那条论证对本条直接成立：ADVISORY / OFF 档下 R55 不拦人，
--       一份表格单元格里印着【缺值】的报告照样能定稿；而 value_missing_count
--       那道闸（REPORT_VALUE_MISSING）与档位无关。
--       ⇒ 正确修法是把这两列也接进 QlzgReportServiceImpl#finalizeReport 的
--          那一道产品自己的闸（与 REPORT_VALUE_MISSING 并列，不是并进 R55）。
--       ⚠️ 本次不做，因为它是【行为变更】：会把「ADVISORY 档下能定稿」的存量机构
--          一次性拦住，而那需要单独走一遍影响面与告知。R55 先把这个面【变得可见】
--          （复核工作台上看得见命中），可见之后再收紧档位无关性。
--    2. ⚠️ **脚本 07 种子里有 14 行 suggestion_template 带着 🔴**（实测 HEX 扫出来的），
--       而 🔴 在前端是渲染不出来的字面量（前端有 renderedMarkdownBan 守卫拦这类事，
--       但那条守卫只扫 src/views/qlzg/**，扫不到库里的数据）。
--       ⇒ 那是 07 的既有债，本脚本按「增量脚本不回头改 07」的纪律不动它。
--       修法是一个单独的 UPDATE 脚本（把 🔴 换成「注意：」），归 I6 的界面清理。
--    3. 🔴 **clause_ref 的解析口径【能实测出来，但从没被正式定义过】，I19 的 G-04 上线前必须先定。**
--       `QlzgLawDomainEnum#requiresExternalClause()` 对非 ORG_INTERNAL 一律返回 true，
--       而 G-04 的规则是「找不到依据的规则应该删掉」⇒ 它会按 clause_ref 去反查。
--       ✅ 本脚本第 4 次实测算出了那个口径：**逐字等于
--          `qlzg_standard.standard_code + 一个空格 + qlzg_standard_clause.clause_no`**
--          （standard_code 装的是「GB/T 50291」「中评协〔2018〕35号」这类【文号】，
--           不是 standard_name —— std_id 8 的 standard_name 是「房地产估价规范」；
--           clause_no 在 GB/T 50291 那一批也不是编号，而是「估价技术报告」「用字规范」这类短名）。
--       🔴 按这个口径实测：55 条规则里【只有 8 条】能逐字对上。
--          拆开看 —— 脚本 07 那 48 条只对上 6 条（12.5%），本脚本这 7 条对上 2 条
--          （R49 中评协〔2018〕35号 第二十条 → 条款 id 233；R50 GB/T 50291 估价技术报告 → id 309）。
--          ⇒ 「对不上」是【既有债的大头】，不是本脚本新造的。
--       🔴 本脚本另外 4 条（R51 / R52 / R53 / R54）**文号那一半都对得上**，
--          栽的只是条款那一半：写的是可读的改写而不是 clause_no 的原文 ——
--          R51 / R52 写「比较法修正」而 clause_no 是「比较法」；
--          R53 写「报告用字规范」而 clause_no 是「用字规范」；
--          R54 写「报告四性」而 clause_no 是「8.0.1」。
--          ⚠️ **刻意没改成逐字对得上的形式**：clause_ref 是复核工作台上给人看的【依据】文案，
--          而 R54 改成「GB/T 50291 8.0.1」对人类读者等于什么都没说，
--          R53 改成「GB/T 50291 用字规范」也丢了「报告」这个限定。
--          更重要的是：这个口径是本脚本【推断】出来的，没有任何代码或文档正式定义过它，
--          现在按它改数据等于替 I19 把口径钉死，而 G-04 真上线时口径可能不是这个形状
--          （例如它可能要求一个显式的 standard_id + clause_id 外键对，而不是字符串拼接）。
--       🔴 R10 与 R55 用的 §7.2 闸 B 是个【产品内部指针】，它在条款表里永远查不到 ——
--          与 R04 的「机构编号制度」同一种形状，而 R04 是靠 law_domain = ORG_INTERNAL
--          被 G-04 跳过的。R10 / R55 是 SPEC，跳不过去。
--       ⇒ 要么给这两条改法域（那是撒谎：闸 B 确实不是机构内部制度，是产品自己的），
--          要么给 G-04 加一条「产品内部指针」的白名单。
--       ⇒ I19 拿这段实测数字当起点，别再从头推一遍口径。**归 I19，不在这里定。**
--    4. ⚠️ **七条都没有写进 qlzg_standard_clause.bound_rule_codes。**
--       脚本 35 已经在 S17 / S18 两个节点的 bound_rules 上写了 ["R50"]，
--       而条款表那一侧（id 309 估价技术报告 / id 310 比较法）的 bound_rule_codes 仍是 NULL。
--       🔴 本次不写：Java 侧【没有任何一处】读 bound_rule_codes
--          （QlzgRuleFactLoader:176 明写它刻意不从 bound_rules 反推必需章节），
--          而灌一份没人读的数据等于制造第二份需要与规则表保持同步的拷贝。
--       ⇒ 归 I19（G-04 与条款 ↔ 规则的双向导航）一起做。
--    5. ⚠️ **R53 的命中说明印不出三个总价的实际数值。**
--       三个源里 fields.total_price.rendered 与 calc.recomputedTotalPrice 都在
--       CONDITIONAL_FACTS 里（刻意「缺就不放键」），把它们放进模板会让
--       neededFacts 把它们拽进 env、从而改变那五个键的既有语义。
--       ⇒ 本次只印「有几处不一致」+ 口径位数 + 大写金额原文。
--          要印三个数的话得先给 R53 单加三个展示用事实键，归 I19 的界面完善。
-- =============================================================================
