-- =============================================================================
-- 脚本 35：住宅抵押品类的 section_schema 升到 2.0（23 节 → 38 节）
--
-- 归属：启凌智估「可交付报告」这一轮的阶段 2（章节树加法扩展）。
--       与脚本 42（话术翻 APPROVED + 补长段落）、脚本 43（R49–R55）是一组。
--       🔴 另与脚本 48 是【同一个修复的两半】（纪律 5）：本脚本改 section_schema、
--          48 改 param_schema，两列不同所以顺序无关，但【两半都不可省】。
--          少任何一半的表现都是「内部码照旧印在交付给客户的纸上」，全程 200、无异常。
--       参照件：C:\code\xpy\技术报告.doc（C:\tmp\tech.txt）与
--               C:\code\xpy\结果报告.doc（C:\tmp\result.txt）。
--
-- 🔴 跑法：mysql --default-character-set=utf8mb4 < 本文件
--          本机客户端不带这个参数时默认送 gbk，中文标题与 clause_ref 会变成
--          mojibake 而不报错（实测见 AGENTS.md 那一节）。
-- 🔴 跑完必须重启后端：品类 schema 的解析结果缓在进程内。
-- 🔴 跑完【不必】手工重发平台模板，但只在与脚本 48 一起跑时成立：
--    QlzgPlatformTemplatePresetRunner 的重发判据是「品类章节树升了版本」（C-5），
--    本脚本把 schema_version 从 RE_MORTGAGE_RES-1.0 升到 -2.0，所以下次启动自动重发一版；
--    🔴 而【单跑脚本 48 不会】触发重发 —— 它不改 schema_version，
--       于是那一半修复要生效得去「模板设计」页手工重发。两个脚本一起跑就都覆盖了。
-- 🔴 本脚本【不建表、不改列】：UPDATE qlzg_category 的一列 JSON（4.1），
--    外加 INSERT qlzg_standard_clause 的三条准则行（4.2，理由见那一节）。
--    所以可重复执行；但重跑会覆盖机构对这棵树的任何手工修改（品类管理页 I19 能改它）。
--
-- -----------------------------------------------------------------------------
-- 一、这个脚本在补什么
-- -----------------------------------------------------------------------------
-- 1.0 的树缺整章。参照件里以下五样都是法定组成部分（GB/T 50291-2015 8.0.2
-- 那八项构成里的两项 + 估价技术报告的两章 + 结果报告正文第 7 项），而 1.0 的
-- 23 节里一个都没有：
--
--   S16  致估价委托人函   （result.txt:21，封面之后、目录之前）
--   S19  估价师声明       （result.txt:136；目录第 1 项）
--   S17  市场背景描述与分析（tech.txt:210「二、」，含全国宏观 / 城市经济 / 房地产市场 / 总结四小节）
--   S18  最高最佳利用分析  （tech.txt:392「三、」）
--   S05A 估价原则         （result.txt:416「七、」，独立客观公正 / 合法 / 价值时点 /
--                          替代 / 最高最佳使用 / 谨慎性 六条 + 一段贯彻情况说明）
--
--   🔴 S05A 是**后补的**（2026-11-09 写脚本 42 时才发现），根因是两份标准的清单
--      不重合：本树是按**中评协〔2018〕35号 第十四条**的记载事项建的（14 项），
--      而参照件的结果报告正文是按 **GB/T 50291** 的清单排的（13 项），两份只有
--      12 项重合 —— GB/T 50291 有「估价原则」而中评协没有。实测
--      qlzg_standard_clause 里**没有任何一条**讲估价原则，脚本 19 那 56 条话术里
--      **没有一条** content 含「原则」二字，所以这一章在 1.0 与 2.0 初稿里都是
--      彻底空的：不是「写得简略」，是「一个字都没有」。一份没有估价原则章的
--      房地产估价结果报告过不了评审，所以必须补。
--   📌 码位取 S05A 而不是 S20：① 沿用既有先例（S07A 变现能力分析 / S07B 风险分析
--      都是「插在编号序列之外、按位置挂靠」的字母后缀码）；② S20 这个码在方案
--      里被「纠正 11」明确否决过（那一版想用它装「没有专业帮助说明」，后来查明
--      那不是章节），复用同一个码会让那段记录读不通。
--   📌 sort = 550，落在 S05 评估基准日(500) 与 S06 评估依据(600) 之间 ——
--      与参照件正文的「5、价值时点 → 6、价值类型 → 7、估价原则 → 8、估价依据」
--      同序（本树的 S04/S05 顺序与参照件相反，那是 B-5 已登记的刻意偏离）。
--   🔴 它**不进** TECHNICAL_EXCLUDED_SECTION_CODES：参照件的技术报告确实没有
--      这一章，但「技术报告里多一章估价原则」不是缺陷（中评协的正文清单对两份
--      产物同样适用），而排除清单的判据是「客户前置件」（纠正 14），不是
--      「参照件里有没有」。往那份清单里加项的方向是**静默少一章**，别加。
--
-- 另外两处是把已有章节拆细：
--
--   S03 的三个子节  实物状况 / 权益状况 / 区位状况（tech.txt:57/125/162）
--   S07-1 的七个子节 可比实例的选取 / 交易情况修正 / 市场状况调整 / 资产状况调整 /
--                    求取比准价格 / 权数取值的说明 / 求取估价对象评估价格
--                    （tech.txt「五、估价测算过程」下的 1、…7、，逐字对齐）
--
-- 于是 2.0 = 22 主干 + 9 二级 + 7 三级 = 38 节，与 Java 侧
-- QlzgRuleFactKeys.SECTION_CODES 的 38 项一一对应（那边已改好并由
-- QlzgRuleFactKeysTest#sectionCodesAreTheTreeFromScript35 钉住）。
--
-- 🔴 加的是【节点】，不是【新码位】：S01–S15 的顶层码一个字不改，
--    所以 13 条读 sections.S0x.* 的规则 expr 与 QlzgSeedRulePinTest 逐字节不动。
--
-- -----------------------------------------------------------------------------
-- 二、七条写法纪律（每一条都对应一个「全程 200、无异常」的失效形状）
-- -----------------------------------------------------------------------------
--
-- 【纪律 1】改树必须升 schema_version：1.0 → 2.0
--
--   qlzg_template_version.section_schema_snapshot 冻的是【特定版本】的那棵树。
--   就地改 1.0 的内容而不升版本号，会让「已发布模板的快照」与「品类当前定义」
--   静默分叉：两者都自称 RE_MORTGAGE_RES-1.0，而节点数一个是 23 一个是 38。
--   分叉不报错，表现是 treeDiff 的 treeMismatchCount 变成一个谁也解释不了的数。
--
--   🔴 升版本的连带后果，必须知道：QlzgReportServiceImpl#parseSectionSchema
--      只读 version 的快照、【不回落】到品类的 section_schema。所以本脚本跑完之后，
--      【存量报告与存量模板版本一个都不受影响】—— 2.0 的树要等
--      QlzgPlatformTemplatePresetRunner 重新发布一版平台模板才生效。
--      而那个 runner 今天的幂等判据不含 schema_version（见计划 C-5 / 纠正 3），
--      🔴 所以「跑完 35 却没有 2.0 模板」在阶段 3 修好 runner 之前是【预期状态】，
--      不是本脚本灌失败了。别据此回头改这里。
--
-- 【纪律 2】sort 空间全局 ×10 重编，声明顺序 = sort 升序
--
--   QlzgReportSectionMapper#selectListByReportId 是 ORDER BY sort ASC，那个扁平排序
--   【就是】文档顺序；而 QlzgSectionSchema.Node#sort 是不可空 int（parseNode 缺省兜 0）。
--   1.0 里 S07-1=71 与 S07-2=72 之间没有整数，第三层的 7 个子节无处可插。
--   ×10 之后 S07-1=710，711..717 落在它与 S07-2=720 之间。
--
--   🔴 声明顺序必须与 sort 升序一致，因为两个消费方读的是【两个不同的东西】：
--      模板工厂走 flatten()（= JSON 声明序，深度优先、父在子前），
--      报告章节行走 ORDER BY sort。两者不一致的表现是
--      「纸上的章节顺序」与「工作台上的章节顺序」不是同一个顺序，而两边都不报错。
--      自检 5.2 就是在钉这件事。
--
--   ✅ 这份逐字的 sort 空间已经由
--      QlzgSectionSchemaSortViolationsTest#theSecondVersionSortSpaceIsLegal
--      在 Java 侧过了一遍（断言 sortViolations() 为空且 flatten().size() == 38）。
--      🔴 那条测试是本脚本的【前置】：改这里的任何一个 sort，先回去改那条测试并确认它红，
--         否则 sortViolations() 会在报告创建时抛 REPORT_SECTION_SCHEMA_INVALID，
--         而报错指向 schema、不指向那条 sort。
--
-- 【纪律 3】新增的 15 个节点里 14 个 required = false，唯一例外是 S05A
--
--   required 的【唯一】功能消费者是 QlzgSectionFactExtractor#treeDiff
--   （= sections.missingRequiredCount，喂给 R01 那条 BLOCK）：
--   「schema 声明了 required 而 qlzg_report_section 里没有这一行」就计一处缺。
--
--   🔴 S16 与 S19 必须是 false：它们被 TECHNICAL 排除
--      （QlzgPlatformTemplateFactory.TECHNICAL_EXCLUDED_SECTION_CODES，纠正 14），
--      标 true 等于给每一份技术报告钉一条恒红的 R01。
--   🔴 其余 12 个（S17 / S18 / S03-1…3 / S07-1-1…7）也一律 false，理由不是「业务上不必要」，
--      而是【先别把 BLOCK 拉进来】：
--      一条 required=true 而正文还没有话术的节，会让报告在定稿那一刻被 R01 拦下，
--      而报错指向 R01、真因在「脚本 42 还没灌那一节的话术」。
--      等阶段 6 端到端跑通、每一节都确有正文之后，再按业务逐个翻成 true（另出脚本）。
--
--   ✅ S05A 估价原则是**唯一**的 required = true 新节点，三条理由：
--      ① 它是**主干节**，且同时进 RESULT_SECTION_CODES（19 项）与技术报告，
--         所以不存在 S16/S19 那种「一份产物压根没有这一行」的形状；
--         而 instantiateSections 是按**整份**快照建树的、不按交付物类型过滤，
--         于是这一行**永远存在** → treeDiff 恒不计缺，标 true 造不出恒红的 R01；
--      ② RESULT_SECTION_CODES 里其余 18 项全是 required = true，
--         让它当那个唯一的 false 会让「结果报告少一章」这件事永远没人报；
--      ③ 脚本 42 给它配了 7 条话术（六条原则 + 一段贯彻情况），
--         不是「先建节、正文以后再说」的那种空壳。
--
--   🔴 反过来【不要】用「把新子节标成 required=true」去验证纠正 13 的递归修好了没有：
--      那会得到一条谁都修不好的 BLOCK。递归本身由
--      QlzgReportServiceImpl#insertSectionTree 与其测试守着。
--
-- 【纪律 4】26 个新 field_key 一律【不进】param_schema
--
--   QlzgPlatformTemplateFactory#writeSection 的写法判据是「param_schema 里有没有它」：
--     有 → 「中文名（单位）：{{key}}」（值是一个数或一个短语，必须有标签）
--     没有 → 裸 {{key}}（章节散文，值本身就是一整段话，章节标题就是它的标签）
--   实测 1.0 声明的 70 个 field_key 里有 55 个是后一种（自检 5.3 会把这个数打出来）。
--
--   本次新增的 26 个全是【散文】：致估价委托人函全文、估价师声明、估价原则七段、
--   市场背景四小节、最高最佳利用、实物/权益/区位三段描述、测算过程七步的说明文字。
--   给它们编一个 label 与 type 塞进 param_schema，得到的是
--   「市场宏观经济形势：」后面跟一整页纸 —— 那是把散文当标量渲染。
--
--   🔴 稠密数据（53 项因素表、案例主表、比准价格表）【不】走 field_key，
--      走阶段 3 的 11 个表模型键（{{#factor_compare_table}} 那一类，计划 C-4）。
--      所以这里不给 S07-1-1…S07-1-7 声明任何数据键，每节只有一句说明文字。
--
-- 【纪律 5】4 个孤儿键分两路处置：2 个收进 S03、2 个连同 area_type 一起改标 report_visible=false
--
--   🔴 本条纪律【已被脚本 48 改成两半】。原写法是「4 个孤儿键一律收进 S03」，
--      那个处置只对其中 2 个成立，对另外 3 个是错的 —— 错在它把「内部编号不上纸」
--      这件事理解成了「给它找一个章节去待着」。下面按【改后】的形状记，
--      原设计的失效形状写在末尾的「四、」里。
--
--   起因：built_year / city_code / district_code / usage 是 required=true 的 SUBJECT_ATTR，
--   而 1.0 里【没有任何章节声明它们】。后果写在
--   QlzgPlatformTemplateFactory#writeFallbackSection 的类注释里：
--   平台自己出的预置模板因此多出一章 S99「其他必要信息」，
--   纸上印「城市：510100」「区县：510104」这类只有机器读得懂的行。
--
--   ⇒ 分两路：
--   ① 【built_year / usage】是【真的会上纸的事实】（建成年代、规划用途，
--      参照件的结果报告里两者都是正文行）。它们收进 S03 的 field_keys。
--   ② 【city_code / district_code / area_type】是【机器读的内部码】：
--      行政区码是召回第 1 层的 hard EQ 键与 QlzgParamController 查辖区参数的键，
--      面积口径是枚举码（BUILDING / USABLE / NET）。三个都必须仍然必填、仍然校验、
--      仍然进 qlzg_subject_index 投影，但【一律不上纸】。
--      🔴 处置是脚本 48 给它们标 report_visible=false，语义是「不产生必填位」——
--         两个自动路径（闸 B 的 checkReverse 与这里的 S99 补位）共用
--         QlzgTemplateGateB#requiredFieldsFor 这一个判据，于是一个标志同时关掉两条路，
--         结构上不会漂。
--      🔴 而 area_type 与另两个不同：它【1.0 就已经被 S03 显式声明】
--         （$.nodes[2].field_keys[5]），所以「面积口径：BUILDING」今天是 S03 正文里的一行，
--         不走补位节。本脚本把它【从 S03 摘掉】——
--         🔴 摘掉这一步是必须的、不是可选的：显式声明【压过】标志
--         （writeSection 照 field_keys 印，不看 report_visible），
--         只跑 48 不跑 35 的话 area_type 照旧上纸。
--      ⚠️ 于是 S03 的 field_keys 是 8 → 9，不是 8 → 12：+2（built_year / usage）−1（area_type）。
--
--   ✅ 两半都跑完之后 S99 不再命中，但 FALLBACK_SECTION_CODE 与 writeFallbackSection
--      【保留不删】：它仍是「又有键漏声明」的可见落点 + 一条 WARN，
--      而 QlzgRuleFactKeysTest 钉着 S99 不在 SECTION_CODES 里。
--
--   🔴 两半的顺序【无关】（48 改 param_schema、35 改 section_schema，不同列），
--      但【两半都不可省】，且少任何一半都比今天更坏或同样坏：
--        只跑 48 → area_type 照旧在 S03 上纸（显式声明压过标志）；
--        只跑 35 → city_code / district_code / area_type 三个都成了「required 而无章节声明」
--                   的孤儿，S99 捞回【三个】而不是今天的两个。
--
--   🔴 这会改变 R23（sections.S03.subjectMismatchCount，BLOCK）。判据是
--      「S03 每一格的渲染值 vs qlzg_subject.attrs 同名键」，而排除面按 param_schema 的
--      type 算：NON_COMPARABLE_ATTR_TYPES = {ENUM, DATE, GEO}。所以收进 S03 的 2 个键里
--        usage（ENUM）    → 被排除，R23 看不见它；
--        built_year（INT）→ 🔴 【唯一一个】新参与比对的键。
--      🔴 纠正 17 说的「3 个新参与」按本条纪律收窄成【1 个】：city_code / district_code
--         压根不再进 S03 的 field_keys，R23 遍历的是节的 field_keys，所以它们进不去。
--      而 built_year 在 attrs 里存的是年份数字，S03 那一格填的也得是同一个数字，
--      否则 R23 命中、报告定不了稿，而报错文案指向 S03、评估师怎么改都不对
--      （QlzgSectionFactExtractor:465-473 记了这个陷阱）。
--
--   🔴 这一条是【阶段 4 的数据义务】，不是本脚本能解决的：脚本 38 灌 qlzg_subject.attrs 时
--      built_year 的值，与阶段 6 填 S03 那一格时填进去的值，必须逐字相同
--      （sameValue 只去首尾空白，不做同义归一）。
--      ⚠️ city_code / district_code / area_type 虽然不上纸了，attrs 里的值【仍然】必须是
--         合法的 6 位行政区码与 BUILDING/USABLE/NET 之一 ——
--         🔴 QlzgParamLookup#regionLadder 的 isLegalRegionCode 要求【恰好 6 位数字】，
--            不合法时静默退化成 ladder = [NATIONAL]；召回第 1 层的硬过滤读的也是 city_code。
--         两者的失效形状都是「查得到库、查不出东西」：召回返回 0 条案例、参数页一片空白，
--         全程 200、无异常、无日志。
--
--   🔴 【被否决的替代方案，别照做】：
--      ① 「把 city_code / district_code 的 required 改成 false」—— 也会让 S99 闭嘴，
--         但会一并松掉 QlzgSubjectAttrsProcessor#normalize 的 mustBePresent() 校验，
--         表现是「标的没填辖区码也能存下」，然后召回静默返回 0 条、参数页查不到参数。
--      ② 「改它们的 type 成 GEO」—— 会被 QlzgCategoryServiceImpl 拦（GEO 不得 indexed=true，
--         而这两个键正是要进投影的）。
--      ③ 「把码值翻译成中文再上纸」（510100 → 成都市）—— 方向是对的，但归 I5，
--         且 🔴 R23 的 sameValue 不做同义归一：只翻译一侧（正文翻、attrs 不翻）
--         会把一个呈现问题变成一条【永远过不了】的 BLOCK 规则。
--
-- 【纪律 5-补】原设计「4 个孤儿键一律收进 S03」错在哪（保留是为了让下一个人看懂 5.5a / 5.5b 的期望值）
--
--   那个写法把两类键当成同一件事处理，而它们的判据完全不同：
--   「这个键有没有章节声明它」问的是【必填位落在哪一节】，
--   「这个键该不该出现在交付给客户的纸上」问的是【它是不是人读的事实】。
--   city_code 在第一个问题上的答案是「S03」，在第二个问题上的答案是「不」。
--   只回答第一个问题，得到的是把一行内部编号从补位节搬进结果报告正文 ——
--   而 S03 在结果报告的子集里（RESULT_SECTION_CODES 含 S03），
--   委托方拿到的纸上就是这样一行「城市：510100」。参照件里没有这样的独立行。
--   🔴 更要紧的是它【静默】：模板发布成功、闸 B 三查全绿、复核全绿、Word 照排，
--      只有客户翻到那一页才看见。
--
-- 【纪律 6】bound_rules 只在新节上写 R50，且是【前向引用】
--
--   bound_rules 是纯展示字段：Java 侧【没有任何一处】读它来推导事实
--   （QlzgRuleFactLoader:170-175 明确写了「刻意不从 bound_rules 反推披露节」，
--   纠正 12 那一条就是因此作废的）。所以写一个还不存在的规则码不会让任何判定出错。
--
--   🔴 但 S17 / S18 的 bound_rules 里写的 R50 要到【脚本 43】才建。
--      前向引用的理由：43 若要回填这两个 bound_rules，就得对这一整列 JSON 做路径手术
--      （JSON_REPLACE 到一个下标），那比在这里写一个码危险得多。
--      🔴 所以耦合关系记在这里：改脚本 43 里 R50 的 rule_code，就要回来改这两处。
--      其余 12 个新节的 bound_rules 一律空数组 —— 今天没有任何规则读它们的判定事实，
--      而「一节被哪条规则守着」这件事编不出来（编一个 R94 上去，
--      QlzgRuleDemandedSectionsTest 那条「词表之外的名字不收」的夹具就会失真）。
--
-- 【纪律 7】S08-1 的 required = true 照抄 1.0，不跟着新节一起改成 false
--
--   它是 1.0 就有的节，R17（缺件披露，BLOCK）读它。把它翻成 false 会让
--   「实地查勘那一节整节没实例化」从一条 BLOCK 变成一个没人看的数 ——
--   那是一次静默放宽，与本脚本无关，不要顺手做。
--
-- -----------------------------------------------------------------------------
-- 三、两处刻意保留的偏离（阶段 6 对照参照件时【不要】当 BUG 去修）
-- -----------------------------------------------------------------------------
-- 偏离 1：章节顺序与参照件不完全一致。
--   参照件的技术报告是「一、估价对象 → 二、市场背景 → 三、最高最佳利用 → 四、方法适用性
--   → 五、测算过程 → 六、结果确定 → 七、估价机构」，评估依据（S06）出现在更靠后的位置。
--   本树把 S17 / S18 插在 S06(600) 与 S07(700) 之间（620 / 640），
--   于是纸上读作「评估依据 → 市场背景 → 最高最佳利用 → 评估方法」。
--   🔴 不去动 S06 的 sort 来对齐参照件：那会改顶层码的语义（违反决策 1），
--      牵连 13 条规则 expr 与 QlzgRuleFactKeys.SECTION_CODES 的稳定性。
--      稳定性 > 与一份参照件逐字对齐章节顺序。
--
-- 偏离 2：没有 S20「没有专业帮助说明」这一节（纠正 11）。
--   参照件里这句话出现在【两个】地方，都不是章节：result.txt:155 估价师声明第 6 条、
--   :158 第 8 条，以及 :641 附件第 1 项。所以它是 S19 的一个 field_key
--   （declaration_professional_help），附件条目进 S15 的 attachment_list。
--   ⚠️ 顺带记下参照件自身的一处缺陷：第 6 条与第 8 条语义重复（同一件事说了两遍）。
--      脚本 42 的话术【只写一条】，不复制这个冗余。
--
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 四、写库（4.1 UPDATE section_schema；4.2 INSERT 三条准则行）
--
-- 4.1 section_schema 整列替换
-- -----------------------------------------------------------------------------
UPDATE `qlzg_category`
SET `section_schema` = JSON_OBJECT(
        'schema_version', 'RE_MORTGAGE_RES-2.0',
        'clause_standard', '中评协〔2018〕35号',
        'nodes', JSON_ARRAY(

            -- ========== 客户前置件（TECHNICAL 排除，纪律 3）==========

            -- S16 致估价委托人函：result.txt:21，封面之后、目录之前
            JSON_OBJECT('code', 'S16', 'title', '致估价委托人函', 'level', 1, 'sort', 50,
                        'required', false, 'clause_ref', 'GB/T 50291 8.0.2',
                        'field_keys', JSON_ARRAY('client_letter'),
                        'bound_rules', JSON_ARRAY()),

            -- S19 估价师声明：sort 60 而不是 1420（纠正 15）——
            --     参照件里它是目录第 1 项、紧跟致估价委托人函；1420 会把它排到
            --     S14「签名与印章」之后，读作「先签字、再声明」
            JSON_OBJECT('code', 'S19', 'title', '估价师声明', 'level', 1, 'sort', 60,
                        'required', false, 'clause_ref', 'GB/T 50291 8.0.2',
                        'field_keys', JSON_ARRAY('declaration_text', 'declaration_professional_help'),
                        'bound_rules', JSON_ARRAY()),

            -- ========== 正文 ==========

            JSON_OBJECT('code', 'S01', 'title', '委托人及其他报告使用人', 'level', 1, 'sort', 100,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(一)',
                        'field_keys', JSON_ARRAY('client_name', 'report_users'),
                        'bound_rules', JSON_ARRAY('R21')),

            JSON_OBJECT('code', 'S02', 'title', '评估目的', 'level', 1, 'sort', 200,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(二)',
                        'field_keys', JSON_ARRAY('purpose'),
                        'bound_rules', JSON_ARRAY('R22')),

            -- S03：field_keys 从 8 个变成 9 个（纪律 5：+built_year / +usage，
            --      🔴 −area_type —— 它是机器读的内部码，由脚本 48 标 report_visible=false；
            --      摘掉这一步必须做，显式声明【压过】那个标志），
            --      并拆出实物 / 权益 / 区位三个子节
            JSON_OBJECT('code', 'S03', 'title', '评估对象和评估范围', 'level', 1, 'sort', 300,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(三)',
                        'field_keys', JSON_ARRAY(
                            'subject_desc', 'valuation_scope', 'location', 'community_name',
                            'building_area', 'right_type', 'cert_no',
                            'usage', 'built_year'),
                        'bound_rules', JSON_ARRAY('R23', 'R03'),
                        'children', JSON_ARRAY(
                            JSON_OBJECT('code', 'S03-1', 'title', '估价对象实物状况',
                                        'level', 2, 'sort', 310,
                                        'required', false,
                                        'clause_ref', '中评协〔2018〕35号 第十四条(三)',
                                        'field_keys', JSON_ARRAY('physical_condition_desc'),
                                        'bound_rules', JSON_ARRAY()),
                            JSON_OBJECT('code', 'S03-2', 'title', '估价对象权益状况',
                                        'level', 2, 'sort', 320,
                                        'required', false,
                                        'clause_ref', '中评协〔2018〕35号 第十四条(三)',
                                        'field_keys', JSON_ARRAY('equity_condition_desc'),
                                        'bound_rules', JSON_ARRAY()),
                            JSON_OBJECT('code', 'S03-3', 'title', '估价对象区位状况',
                                        'level', 2, 'sort', 330,
                                        'required', false,
                                        'clause_ref', '中评协〔2018〕35号 第十四条(三)',
                                        'field_keys', JSON_ARRAY('location_condition_desc'),
                                        'bound_rules', JSON_ARRAY()))),

            JSON_OBJECT('code', 'S04', 'title', '价值类型', 'level', 1, 'sort', 400,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(四)',
                        'field_keys', JSON_ARRAY('value_type', 'value_type_definition', 'value_type_reason'),
                        'bound_rules', JSON_ARRAY('R24')),

            JSON_OBJECT('code', 'S05', 'title', '评估基准日', 'level', 1, 'sort', 500,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(五)',
                        'field_keys', JSON_ARRAY('base_date'),
                        'bound_rules', JSON_ARRAY('R12')),

            -- S05A 估价原则：GB/T 50291 结果报告正文的第 7 项，中评协那 14 项里没有它，
            --      所以按中评协清单建的 1.0 树整个漏掉了这一章（见本脚本头部「一、」）。
            --      🔴 七段而不是一段，理由【不是】「\n 不保证成段」—— 那条理由已被字节码
            --      实测推翻：poi-tl 的 TextRenderPolicy$Helper.renderTextRun 用
            --      "\n|(\r\n)" split(-1) 之后逐片 XWPFRun.setText，片间按
            --      TableTools.isInsideTable(run) 补 <w:br/> 或 <w:cr/>，即真换行。
            --      真正保留七格的两条理由是：① 六条原则各自可改（评估师通常只改「谨慎性」
            --      那一条的措辞，塞进一格就得整块重打）；② 逐格可溯源，而 R25/R31 判的是
            --      「这一格的值有没有出处」，一格七段等于七个值共用一条溯源。
            --      拆成七格，每格一段，与参照件 result.txt:416-451 的形状一致。
            --      🔴 刻意【不拆子节】：理由与 S17 同（renderedByEnvCode 按 section_id
            --      分组，拆了子节会让 S05A 自己的 textLen 恒为 0）。
            JSON_OBJECT('code', 'S05A', 'title', '估价原则', 'level', 1, 'sort', 550,
                        'required', true, 'clause_ref', 'GB/T 50291 估价原则',
                        'field_keys', JSON_ARRAY('principle_independence', 'principle_legality',
                                                'principle_value_date', 'principle_substitution',
                                                'principle_hbu', 'principle_prudence',
                                                'principle_summary'),
                        'bound_rules', JSON_ARRAY()),

            JSON_OBJECT('code', 'S06', 'title', '评估依据', 'level', 1, 'sort', 600,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(六)',
                        'field_keys', JSON_ARRAY('basis_law', 'basis_standard',
                                                'basis_ownership', 'basis_pricing'),
                        'bound_rules', JSON_ARRAY('R25', 'R31')),

            -- S17 市场背景：参照件「二、」下的四小节各一格（纪律 4，都是散文）。
            --      🔴 刻意【不拆子节】：renderedByEnvCode 按 section_id 分组，
            --      拆了子节会让 S17 自己的 textLen 恒为 0，而 R50 读的正是它
            --      📌 clause_ref 'GB/T 50291 估价技术报告' 与 S05A 的 'GB/T 50291 估价原则'
            --      都是【标签式】条款号（与库里既有的 抵押估价 / 面积口径 / 用字规范 /
            --      方法选用 同族，GB/T 50291 那一支刻意不用章条号 —— 编不准的号写进
            --      一张以法律可追溯性为唯一目的的表里，比不写更坏）。这两行条款由
            --      🔴 本脚本的 4.2 补进 qlzg_standard_clause：
            --      脚本 19 立下的纪律是「每个 clause_ref 都指得到一条真条款行」，
            --      而 I19 的 G-04（准则有效性校验）落地之后，指不到的会被判孤儿。
            JSON_OBJECT('code', 'S17', 'title', '市场背景描述与分析', 'level', 1, 'sort', 620,
                        'required', false, 'clause_ref', 'GB/T 50291 估价技术报告',
                        'field_keys', JSON_ARRAY('market_macro', 'market_city_economy',
                                                'market_realestate', 'market_summary'),
                        'bound_rules', JSON_ARRAY('R50')),

            -- S18 最高最佳利用：六条标准 + 六条前提，同样是两格散文（同上不拆子节）
            --      📌 前提【是六条不是五条】：参照件 tech.txt 的第六条是
            --      「上述前提的某种组合或其他特殊利用前提」，容易漏数。
            --      脚本 42 的那条话术按六条写（1 维持现状 / 2 更新改造 / 3 改变用途 /
            --      4 扩大规模 / 5 重新开发 / 6 组合或其他特殊前提 + 结论段）。
            JSON_OBJECT('code', 'S18', 'title', '最高最佳利用分析', 'level', 1, 'sort', 640,
                        'required', false, 'clause_ref', 'GB/T 50291 估价技术报告',
                        'field_keys', JSON_ARRAY('hbu_analysis', 'hbu_premise'),
                        'bound_rules', JSON_ARRAY('R50')),

            JSON_OBJECT('code', 'S07', 'title', '评估方法', 'level', 1, 'sort', 700,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(七)',
                        'field_keys', JSON_ARRAY('method_codes', 'determination_reason'),
                        'bound_rules', JSON_ARRAY('R02', 'R08', 'R09', 'R11', 'R34'),
                        'children', JSON_ARRAY(
                            -- S07-1 市场比较法：七个子节逐字对齐 tech.txt
                            --   「五、估价测算过程 →（一）采用比较法测算估价对象的单价」下的 1、…7、
                            JSON_OBJECT('code', 'S07-1', 'title', '市场比较法', 'level', 2, 'sort', 710,
                                        'required', false, 'clause_ref', '资产评估法 第二十六条',
                                        'method_code', 'MARKET_COMPARISON',
                                        'field_keys', JSON_ARRAY('comparable_cases',
                                                                 'adjustment_chain',
                                                                 'comparison_result'),
                                        'bound_rules', JSON_ARRAY('R31', 'R32', 'R33',
                                                                  'R34', 'R47', 'R48'),
                                        'children', JSON_ARRAY(
                                            JSON_OBJECT('code', 'S07-1-1', 'title', '可比实例的选取',
                                                        'level', 3, 'sort', 711, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('case_selection_desc'),
                                                        'bound_rules', JSON_ARRAY()),
                                            JSON_OBJECT('code', 'S07-1-2', 'title', '交易情况修正',
                                                        'level', 3, 'sort', 712, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('transaction_adjustment_desc'),
                                                        'bound_rules', JSON_ARRAY()),
                                            JSON_OBJECT('code', 'S07-1-3', 'title', '市场状况调整',
                                                        'level', 3, 'sort', 713, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('market_adjustment_desc'),
                                                        'bound_rules', JSON_ARRAY()),
                                            JSON_OBJECT('code', 'S07-1-4', 'title', '资产状况调整',
                                                        'level', 3, 'sort', 714, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('asset_adjustment_desc'),
                                                        'bound_rules', JSON_ARRAY()),
                                            JSON_OBJECT('code', 'S07-1-5', 'title', '求取比准价格',
                                                        'level', 3, 'sort', 715, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('benchmark_price_desc'),
                                                        'bound_rules', JSON_ARRAY()),
                                            JSON_OBJECT('code', 'S07-1-6', 'title', '权数取值的说明',
                                                        'level', 3, 'sort', 716, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('weight_desc'),
                                                        'bound_rules', JSON_ARRAY()),
                                            JSON_OBJECT('code', 'S07-1-7', 'title', '求取估价对象评估价格',
                                                        'level', 3, 'sort', 717, 'required', false,
                                                        'clause_ref', 'GB/T 50291 比较法',
                                                        'field_keys', JSON_ARRAY('subject_price_desc'),
                                                        'bound_rules', JSON_ARRAY()))),
                            JSON_OBJECT('code', 'S07-2', 'title', '收益法', 'level', 2, 'sort', 720,
                                        'required', false, 'clause_ref', '资产评估法 第二十六条',
                                        'method_code', 'INCOME_APPROACH',
                                        'field_keys', JSON_ARRAY('net_operating_income',
                                                                 'capitalization_rate',
                                                                 'income_result'),
                                        'bound_rules', JSON_ARRAY('R35', 'R36')),
                            JSON_OBJECT('code', 'S07-3', 'title', '成本法', 'level', 2, 'sort', 730,
                                        'required', false, 'clause_ref', '资产评估法 第二十六条',
                                        'method_code', 'COST',
                                        'field_keys', JSON_ARRAY('replacement_cost',
                                                                 'condition_rate', 'cost_result'),
                                        'bound_rules', JSON_ARRAY('R36')),
                            JSON_OBJECT('code', 'S07-4', 'title', '假设开发法', 'level', 2, 'sort', 740,
                                        'required', false, 'clause_ref', '资产评估法 第二十六条',
                                        'method_code', 'HYPOTHETICAL_DEVELOPMENT',
                                        'field_keys', JSON_ARRAY('development_value',
                                                                 'development_cost', 'hypo_result'),
                                        'bound_rules', JSON_ARRAY('R36')),
                            JSON_OBJECT('code', 'S07-5', 'title', '基准地价修正法', 'level', 2, 'sort', 750,
                                        'required', false, 'clause_ref', '资产评估法 第二十六条',
                                        'method_code', 'BENCHMARK_LAND_ADJUSTMENT',
                                        'field_keys', JSON_ARRAY('benchmark_version',
                                                                 'benchmark_price', 'land_result'),
                                        'bound_rules', JSON_ARRAY('R43')))),

            JSON_OBJECT('code', 'S07A', 'title', '变现能力分析', 'level', 1, 'sort', 760,
                        'required', true, 'clause_ref', 'GB/T 50291 抵押估价',
                        'field_keys', JSON_ARRAY('liquidity_analysis', 'liquidity_generality',
                                                'liquidity_independence', 'liquidity_divisibility',
                                                'liquidity_expense'),
                        'bound_rules', JSON_ARRAY('R20')),

            JSON_OBJECT('code', 'S07B', 'title', '风险分析', 'level', 1, 'sort', 770,
                        'required', true, 'clause_ref', 'GB/T 50291 抵押估价',
                        'field_keys', JSON_ARRAY('risk_analysis', 'risk_market',
                                                'risk_credit', 'risk_liquidity'),
                        'bound_rules', JSON_ARRAY('R20')),

            -- S08-1 的 required = true 照抄 1.0（纪律 7）
            JSON_OBJECT('code', 'S08', 'title', '评估程序实施过程和情况', 'level', 1, 'sort', 800,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(八)',
                        'field_keys', JSON_ARRAY('procedure_limitation', 'limitation_fact',
                                                'limitation_impact', 'limitation_alternative'),
                        'bound_rules', JSON_ARRAY('R26', 'R48'),
                        'children', JSON_ARRAY(
                            JSON_OBJECT('code', 'S08-1', 'title', '实地查勘', 'level', 2, 'sort', 810,
                                        'required', true, 'clause_ref', 'GB/T 50291 8.0.2',
                                        'field_keys', JSON_ARRAY('survey_time', 'surveyor',
                                                                 'survey_location',
                                                                 'survey_photo_count',
                                                                 'survey_record'),
                                        'bound_rules', JSON_ARRAY('R17')))),

            JSON_OBJECT('code', 'S09', 'title', '评估假设', 'level', 1, 'sort', 900,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(九)',
                        'field_keys', JSON_ARRAY('assumption', 'assumption_usage_status'),
                        'bound_rules', JSON_ARRAY('R27')),

            JSON_OBJECT('code', 'S10', 'title', '评估结论', 'level', 1, 'sort', 1000,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十)',
                        'field_keys', JSON_ARRAY('total_price', 'unit_price',
                                                'amount_in_words', 'currency'),
                        'bound_rules', JSON_ARRAY('R06', 'R07')),

            JSON_OBJECT('code', 'S11', 'title', '特别事项说明', 'level', 1, 'sort', 1100,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十一)',
                        'field_keys', JSON_ARRAY('special_matters', 'manual_case_disclosure'),
                        'bound_rules', JSON_ARRAY('R28', 'R47')),

            JSON_OBJECT('code', 'S12', 'title', '报告使用限制说明', 'level', 1, 'sort', 1200,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十二)',
                        'field_keys', JSON_ARRAY('usage_restriction', 'valid_period', 'usage_scope'),
                        'bound_rules', JSON_ARRAY('R29')),

            JSON_OBJECT('code', 'S13', 'title', '资产评估报告日', 'level', 1, 'sort', 1300,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十三)',
                        'field_keys', JSON_ARRAY('report_date'),
                        'bound_rules', JSON_ARRAY('R30')),

            JSON_OBJECT('code', 'S14', 'title', '评估专业人员签名与机构印章', 'level', 1, 'sort', 1400,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十四条(十四)',
                        'field_keys', JSON_ARRAY('sign_count', 'signatories', 'seal'),
                        'bound_rules', JSON_ARRAY('R13', 'R14')),

            JSON_OBJECT('code', 'S15', 'title', '附件', 'level', 1, 'sort', 1500,
                        'required', true, 'clause_ref', '中评协〔2018〕35号 第十一条',
                        'field_keys', JSON_ARRAY('attachment_list'),
                        'bound_rules', JSON_ARRAY('R17')))),

    `updater`     = '1',
    `update_time` = NOW()
WHERE `deleted` = b'0'
  AND `tenant_id` = 0
  AND `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- -------------------------------------------------------------------------------------
-- 4.2 INSERT 三条准则行（S05A / S17 / S18 / S07-1-1…7 的 clause_ref 要指得到东西）
--
-- 🔴 脚本 19 立下的纪律是「话术与章节的每一个 clause_ref 都指得到 qlzg_standard_clause
--    里的一条真行」。本脚本用到了三个**标签式**条款号，库里都没有对应行：
--      'GB/T 50291 估价原则'     ← S05A
--      'GB/T 50291 估价技术报告' ← S17、S18
--      'GB/T 50291 比较法'       ← S07-1-1…S07-1-7（七节共用）
--    所以在这里补上。指不到的后果今天不响（G-04 准则有效性校验属 I19，未实现），
--    但 I19 落地之后它会把这几节判成「找不到依据」，而那一节的正文照出、无异常。
--    🔴 第三条是**自检 5.8 挖出来的**，不是写 JSON 时想到的：那七个节点的 clause_ref
--       是照着 tech.txt 的章名顺手写的，写完谁也没回头核对库里有没有这一行。
--       一条能自己查出悬空引用的自检，比一遍人工复核可靠。
--
-- 📌 用**标签**而不是章条号（4.0.1…4.0.6 / 8.0.4）：库里 GB/T 50291 那一支已经有
--    抵押估价 / 面积口径 / 用字规范 / 方法选用 四条同族标签行，而且——
--    🔴 编不准的条款号写进一张以法律可追溯性为唯一目的的表里，比不写更坏：
--    它会被下游当**已核实的事实**引用（QlzgReportFieldServiceImpl 把 clause_ref
--    直接当 provenance 的 formulaText 存，也就是「这个数字的法律依据」那一格）。
--
-- 🔴 幂等：先 DELETE 再 INSERT，与脚本 19 同一个形状。id 用 308 / 309 / 310
--    （紧接 GB/T 50291 现有的 301–307），sort 接在 7 之后（8 / 9 / 10）。
--    这两行是叶子（没有任何行的 parent_clause_id 指向它们），删了重插不影响别处。
-- -------------------------------------------------------------------------------------

DELETE FROM `qlzg_standard_clause`
WHERE `standard_id` = 8
  AND `clause_no` IN ('估价原则', '估价技术报告', '比较法');

INSERT INTO `qlzg_standard_clause`
(`id`, `standard_id`, `clause_no`, `clause_item`, `clause_title`, `clause_text`,
 `parent_clause_id`, `level`, `sort`, `is_mandatory`, `bound_rule_codes`, `bound_field_keys`,
 `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES
(308, 8, '估价原则', NULL,
 '估价应当遵循独立客观公正、合法、价值时点、替代、最高最佳利用、谨慎等原则，并在报告中逐条说明',
 NULL, NULL, 1, 8, 1, NULL,
 JSON_ARRAY('principle_independence', 'principle_legality', 'principle_value_date',
            'principle_substitution', 'principle_hbu', 'principle_prudence',
            'principle_summary'),
 '1', NOW(), '1', NOW(), b'0', 0),
(309, 8, '估价技术报告', NULL,
 '估价技术报告应当包含估价对象描述与分析、市场背景描述与分析、最高最佳利用分析、估价方法适用性分析、估价测算过程、估价结果确定等',
 NULL, NULL, 1, 9, 1, NULL,
 JSON_ARRAY('market_macro', 'market_city_economy', 'market_realestate', 'market_summary',
            'hbu_analysis', 'hbu_premise'),
 '1', NOW(), '1', NOW(), b'0', 0),
(310, 8, '比较法', NULL,
 '比较法的测算过程应当依次载明可比实例的选取、交易情况修正、市场状况调整、资产状况调整、求取比准价格、权数取值的说明、求取估价对象评估价格',
 NULL, NULL, 1, 10, 1, NULL,
 JSON_ARRAY('comparable_cases', 'case_selection_desc', 'transaction_adjustment_desc',
            'market_adjustment_desc', 'asset_adjustment_desc', 'benchmark_price_desc',
            'weight_desc', 'subject_price_desc'),
 '1', NOW(), '1', NOW(), b'0', 0);

-- -------------------------------------------------------------------------------------
-- 五、自检（跑完肉眼看这十条的结果，别跳过）
--
-- 🔴 与脚本 06 的第四节同一条理由：本脚本改的是「所有机构共用、30 年不动」的平台预置行，
--    而纪律 2 要求跑完重启。重启之前用这十条确认改对了，
--    比重启之后发现少了 7 个三级节点、再回头改 JSON 便宜得多。
--    🔴 尤其是 5.1 与 5.2：它们的失效形状都是【渲染照出、Word 照排、无异常】。
-- -------------------------------------------------------------------------------------

-- 5.1 节点数：22 主干 / 9 二级 / 7 三级 = 38
--     🔴 与 QlzgRuleFactKeys.SECTION_CODES 的 38 项对齐（那边由
--        QlzgRuleFactKeysTest#sectionCodesAreTheTreeFromScript35 钉住）。
--        SQL 这一侧【无法】断言码集相等 —— 两边靠人核对，所以这条查的是规模，
--        规模对了而码名写错的表现是「sections.S17.textLen 恒为 0」（键写成了别的名字，
--        没人读它），按纪律 (a) 它不会报错、只会让读它的规则永远不命中
SELECT JSON_LENGTH(JSON_EXTRACT(`section_schema`, '$.nodes')) AS trunk_count
FROM `qlzg_category`
WHERE `deleted` = b'0' AND `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

SELECT COUNT(*) AS level2_count
FROM `qlzg_category` c,
     JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
         COLUMNS (`code` VARCHAR(32) PATH '$.code')) jt
WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

SELECT COUNT(*) AS level3_count
FROM `qlzg_category` c,
     JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*]'
         COLUMNS (`code` VARCHAR(32) PATH '$.code')) jt
WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 5.2 🔴 声明顺序 = sort 升序，且 sort 全树无重复（纪律 2）
--     bad_order_rows 期望 0。非 0 的表现是「纸上的章节顺序」与
--     「工作台上的章节顺序」不是同一个，而两边都不报错
SELECT COUNT(*) AS bad_order_rows
FROM (SELECT jt.`ord`,
             jt.`sort`,
             LAG(jt.`sort`) OVER (ORDER BY jt.`ord`) AS prev_sort
      FROM `qlzg_category` c,
           JSON_TABLE(c.`section_schema`, '$.nodes[*]'
               COLUMNS (`ord` FOR ORDINALITY,
                        `code` VARCHAR(32) PATH '$.code',
                        `sort` INT PATH '$.sort')) jt
      WHERE c.`deleted` = b'0'
        AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL') t
WHERE t.prev_sort IS NOT NULL
  AND t.`sort` <= t.prev_sort;

-- 5.2b sort 全树（三层合起来）无重复：期望 0 行
SELECT sort_value, COUNT(*) AS node_count
FROM (SELECT jt.`sort` AS sort_value
      FROM `qlzg_category` c,
           JSON_TABLE(c.`section_schema`, '$.nodes[*]'
               COLUMNS (`sort` INT PATH '$.sort')) jt
      WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
      UNION ALL
      SELECT jt.`sort`
      FROM `qlzg_category` c,
           JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
               COLUMNS (`sort` INT PATH '$.sort')) jt
      WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
      UNION ALL
      SELECT jt.`sort`
      FROM `qlzg_category` c,
           JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*]'
               COLUMNS (`sort` INT PATH '$.sort')) jt
      WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL') t
GROUP BY sort_value
HAVING COUNT(*) > 1;

-- 5.3 🔴 field_key 闭包与「散文键」的规模（纪律 4、纪律 5）
--     期望：declared_total = 97（1.0 的 70 − area_type + 26 个新散文键 + 2 个收进来的孤儿键）
--           in_param_schema = 16（1.0 的 15 − area_type + 收进来的 2 个）
--           prose_only      = 81（1.0 的 55 + 26 个新的）
--     🔴 这三个数【已经按纪律 5 的两半改过一遍】。原写法是 100 / 19 / 81，
--        差别就是那三个内部码（city_code / district_code / area_type）——
--        它们由脚本 48 标 report_visible=false、由本脚本从 field_keys 里摘掉。
--        ⚠️ prose_only 不受影响：三个键本来就在 param_schema 里，
--           摘掉之后它们从 in_param_schema 那一侧消失，不会跑到 prose_only 去。
--     🔴 这三条 SQL 这一侧【查不出】「prose_only 里混进了一个本该是标量的键」——
--        那要读纸。所以规模对不上时先回来数一遍，别急着改 JSON
WITH declared AS (
    SELECT DISTINCT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
    UNION
    SELECT DISTINCT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
    UNION
    -- 🔴 第三层：脚本 06 的自检 4.5 只走两层，2.0 加了 S07-1-1…7 之后必须补这一层，
    --    否则那七节声明的键在闭包自检里【整个不存在】
    SELECT DISTINCT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'),
 param_keys AS (
    SELECT jt.k AS field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`param_schema`, '$[*]' COLUMNS (k VARCHAR(64) PATH '$.key')) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL')
SELECT COUNT(*)                                                            AS declared_total,
       SUM(d.field_key IN (SELECT field_key FROM param_keys))               AS in_param_schema,
       SUM(d.field_key NOT IN (SELECT field_key FROM param_keys))           AS prose_only
FROM declared d;

-- 5.4 schema_version 已升到 2.0（纪律 1）。期望 1 行、且版本串逐字相等
SELECT `category_code`,
       JSON_UNQUOTE(JSON_EXTRACT(`section_schema`, '$.schema_version')) AS schema_version,
       JSON_UNQUOTE(JSON_EXTRACT(`section_schema`, '$.clause_standard')) AS clause_standard
FROM `qlzg_category`
WHERE `deleted` = b'0' AND `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 5.5a 2 个孤儿键已由 S03 声明（纪律 5 的①路）。期望 2 行：built_year、usage
--     🔴 少一行的后果不是报错，是 QlzgPlatformTemplateFactory#writeFallbackSection
--        重新命中、纸上又多出一章 S99「其他必要信息」
--     🔴 这条【曾经】期望 4 行（built_year / city_code / district_code / usage）。
--        改成 2 行的同时，另 3 个键挪到 5.5b 去查它们的反面 ——
--        「S03 声明了它们」从期望变成禁止
SELECT jt.`code`, jt.field_key
FROM `qlzg_category` c,
     JSON_TABLE(c.`section_schema`, '$.nodes[*]'
         COLUMNS (`code` VARCHAR(32) PATH '$.code',
                  NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
WHERE c.`deleted` = b'0'
  AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.`code` = 'S03'
  AND jt.field_key IN ('built_year', 'usage')
ORDER BY jt.field_key;

-- 5.5b 🔴 3 个内部码在【整棵树】里一处都不出现（纪律 5 的②路，与脚本 48 互为另一半）。
--      期望：3 个 path 全是 NULL。
--      🔴 非 NULL 的后果【不报错】：显式声明【压过】report_visible=false
--         （writeSection 照 field_keys 印，不看那个标志），于是纸上照旧出现
--         「面积口径：BUILDING」这样的行，而 48 的自检 3 会把同一个非 NULL 路径报出来 ——
--         两边查到的是同一件事，留两份是因为跑脚本的人不一定两份都跑。
--      🔴 用 JSON_SEARCH('all') 而不是三层 JSON_TABLE：2.0 的树有三层，
--         写死两层会漏掉孙节点，而漏掉的表现是「自检绿、纸上还有」。
--         JSON_SEARCH 搜整份文档，与深度无关。
--      ⚠️ JSON_SEARCH 的 search_str 里 `_` 是【通配符】（与 LIKE 同义），
--         所以 'city_code' 也能匹配 'cityXcode'。这里是「期望 NULL」的断言，
--         匹配面偏宽只会更严，不会漏 —— 但反过来要拿它的返回值当【定位】用
--         （脚本 48 §1 的 JSON_SEARCH 就是），就得先确认没有别的键能撞上这个模式。
SELECT JSON_SEARCH(`section_schema`, 'all', 'city_code')     AS city_code_path,
       JSON_SEARCH(`section_schema`, 'all', 'district_code') AS district_code_path,
       JSON_SEARCH(`section_schema`, 'all', 'area_type')     AS area_type_path
FROM `qlzg_category`
WHERE `deleted` = b'0' AND `category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL';

-- 5.6 字段键闭包自检（脚本 06 自检 4.5 的三层版）：期望 0 行
--     口径不变：允许的键 = param_schema 的 key ∪ section_schema 三层声明的 field_keys；
--     查的是 qlzg_standard_clause.bound_field_keys 有没有指向一个谁都没声明的键。
--     🔴 这一条在 35 之前是 0 行、之后也必须是 0 行 —— 但【理由不再是「本脚本只增加允许的键」】：
--        纪律 5 改过之后本脚本对允许键集既有增也有减（+26 个新散文键 +built_year +usage，
--        −area_type 从 S03 摘掉）。它仍然是 0 行，靠的是允许键集是【并集】：
--        area_type 虽然不再被任何节声明，它【仍然是 param_schema 的 key】，所以没离开并集。
--        🔴 推论：变成非 0 只可能是有人删掉了一个【只在 field_keys 里、不在 param_schema 里】的键
--           —— 也就是那 81 个散文键之一。删掉一个 param_schema 里也有的键，这一条【抓不到】。
--           而那一次删除会让 I19 准则条款树反查「这条条款约束哪些字段」时永远查不到东西，页面上看不出是
--        「没有字段」还是「键名写错了」
WITH allowed_keys AS (
    SELECT jt.k AS field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`param_schema`, '$[*]' COLUMNS (k VARCHAR(64) PATH '$.key')) jt
    WHERE c.`deleted` = b'0'
    UNION
    SELECT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0'
    UNION
    SELECT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0'
    UNION
    SELECT jt.field_key
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*]'
             COLUMNS (NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
    WHERE c.`deleted` = b'0')
SELECT c.`id` AS clause_id, c.`clause_no`, jt.field_key AS unresolved_field_key
FROM `qlzg_standard_clause` c,
     JSON_TABLE(c.`bound_field_keys`, '$[*]'
         COLUMNS (field_key VARCHAR(64) PATH '$')) jt
WHERE c.`deleted` = b'0'
  AND c.`bound_field_keys` IS NOT NULL
  AND jt.field_key NOT IN (SELECT field_key FROM allowed_keys)
ORDER BY c.`clause_no`, jt.field_key;

-- 5.7 S05A 估价原则的形状：期望 7 行（六条原则 + 一段贯彻情况），sort = 550，
--     required = 1。🔴 少一行的后果不是报错，是纸上那一章少一段 —— 而 writeSection
--     是「一个 field_key 一个占位符」，占位符少了闸 B 也不响（它只查【出现过的】占位符
--     有没有被认出来，不查【该出现的】有没有出现）
SELECT jt.`code`, jt.title, jt.`level`, jt.`sort`, jt.`required`, jt.clause_ref, jt.field_key
FROM `qlzg_category` c,
     JSON_TABLE(c.`section_schema`, '$.nodes[*]'
         COLUMNS (`code` VARCHAR(32) PATH '$.code',
                  `title` VARCHAR(128) PATH '$.title',
                  `level` INT PATH '$.level',
                  `sort` INT PATH '$.sort',
                  `required` TINYINT PATH '$.required',
                  clause_ref VARCHAR(255) PATH '$.clause_ref',
                  NESTED PATH '$.field_keys[*]'
                      COLUMNS (field_key VARCHAR(64) PATH '$'))) jt
WHERE c.`deleted` = b'0'
  AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
  AND jt.`code` = 'S05A'
ORDER BY jt.`sort`, jt.field_key;

-- 5.8 🔴 clause_ref 闭包：树里每一个 clause_ref 都指得到 qlzg_standard_clause 的一条真行。
--     期望 0 行。这一条是脚本 19 那条纪律的机器化版本，也是 4.2 那三条 INSERT 存在的理由：
--     指不到的后果**今天不响**（G-04 准则有效性校验属 I19，未实现），而 I19 落地之后
--     它会把那一节判成「找不到依据」，正文照出、无异常。
--     📌 clause_ref 允许是 '甲；乙' 的复合形式（脚本 19 的话术里就有），所以这里先把
--        '；' 拆开再逐段比；比对同时接受「标准码 + 条款号」全串与裸条款号两种形状
--        （库里 'GB/T 50291 抵押估价；面积口径' 的第二段就是裸的 '面积口径'）。
WITH refs AS (
    SELECT jt.`code`, jt.clause_ref
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*]'
             COLUMNS (`code` VARCHAR(32) PATH '$.code',
                      clause_ref VARCHAR(255) PATH '$.clause_ref')) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
    UNION ALL
    SELECT jt.`code`, jt.clause_ref
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*]'
             COLUMNS (`code` VARCHAR(32) PATH '$.code',
                      clause_ref VARCHAR(255) PATH '$.clause_ref')) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'
    UNION ALL
    SELECT jt.`code`, jt.clause_ref
    FROM `qlzg_category` c,
         JSON_TABLE(c.`section_schema`, '$.nodes[*].children[*].children[*]'
             COLUMNS (`code` VARCHAR(32) PATH '$.code',
                      clause_ref VARCHAR(255) PATH '$.clause_ref')) jt
    WHERE c.`deleted` = b'0' AND c.`category_code` = 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'),
 parts AS (
    -- 🔴 那个 COLLATE 不是装饰：JSON_TABLE 产出的字符串取的是**连接/服务器默认**排序规则
    --    （本机是 utf8mb4_0900_ai_ci），而全部 qlzg_* 表的列是 utf8mb4_unicode_ci，
    --    两边直接比会报 ERROR 1267 Illegal mix of collations（实测 2026-11-09，
    --    第一次跑这条自检就是这么红的）。AGENTS.md 里记的 sys_resource 那一族是同一个坑。
    --    统一收敛在这一处投影上，下面 NOT EXISTS 里的两个比较就都不用再写。
    SELECT r.`code`, TRIM(p.part) COLLATE utf8mb4_unicode_ci AS clause_ref
    FROM refs r,
         JSON_TABLE(CONCAT('["', REPLACE(r.clause_ref, '；', '","'), '"]'), '$[*]'
             COLUMNS (part VARCHAR(255) PATH '$')) p
    WHERE r.clause_ref IS NOT NULL AND r.clause_ref <> '')
SELECT DISTINCT pt.`code`, pt.clause_ref AS unresolved_clause_ref
FROM parts pt
WHERE NOT EXISTS (SELECT 1
                  FROM `qlzg_standard_clause` sc
                           JOIN `qlzg_standard` s ON s.`id` = sc.`standard_id`
                  WHERE sc.`deleted` = b'0'
                    AND s.`deleted` = b'0'
                    -- 🔴 必须带上 clause_item：库里「第十四条(一)」是**两列**
                    --    （clause_no='第十四条' + clause_item='(一)'），而 clause_ref 是
                    --    拼好的**一串**。漏掉 clause_item 的表现是这一条自检把 14 个
                    --    本来指得到的条款全报成悬空（实测 2026-11-09 第一版就是这样），
                    --    而下一个人会据此以为「库里的条款号写法与 clause_ref 不是一套」，
                    --    进而把整条自检删掉 —— 那正是它要防的事。
                    AND (CONCAT(s.`standard_code`, ' ', sc.`clause_no`,
                                IFNULL(sc.`clause_item`, '')) = pt.clause_ref
                        OR sc.`clause_no` = pt.clause_ref))
ORDER BY pt.`code`;
