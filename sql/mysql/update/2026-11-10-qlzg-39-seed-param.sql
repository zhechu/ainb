-- ============================================================================
-- 归属：启凌智估（qlzg）阶段 4 —— 演示种子第三份：参数库
-- 前置依赖：脚本 38（机构 / 委托人 / 项目 / 标的）必须先跑，本脚本从它种下的
--           项目行与标的 attrs 里【读】出 tenant_id / category_code / base_date /
--           region_code，不重新写一遍字面量（理由见「五、」）。
--           脚本 36 的 param_schema 必须已在（13 个键的声明来自它）。
-- 执行序：… → 47 → 48 → 38 → 【39】 → 40 → 41 → 42 → 43
-- 跑法（🔴 必须带 --default-character-set=utf8mb4，本机 mysql 客户端默认送 gbk）：
--   mysql -uroot -p****** --default-character-set=utf8mb4 \
--         -D "ainb-professional-init" < 2026-11-10-qlzg-39-seed-param.sql
-- 跑完必须重启后端（品类与参数没有跨请求缓存，但参数确认页会读到新行）。
--
-- 🔴 本脚本【不】改 qlzg_category.param_schema —— 一个字都不改。
--    所以脚本 36 / 44 / 45 / 46 / 47 / 48 那些把 param_schema 项数钉成
--    42 → 96 → 116 → 118 → 126 的自检，在本脚本之后仍然逐字成立。
-- ============================================================================
--
-- 一、这份种子要证明什么
-- ----------------------------------------------------------------------------
-- 参数确认闸（QlzgParamServiceImpl#previewConfirmation）的清单来自品类的
-- param_schema 里 scope='PARAM' 的那 14 项。存量库里只有 11 行冒烟参数，
-- 全部 region_code ∈ {330106, 000000}、effective_from = 2026-01-01，而本演示
-- 项目的标的在 510117、价值时点是 2024-10-29 —— 那 11 行【一行都命中不了】
-- （8 行落空在辖区阶梯，3 行落空在 effective_from）。
--
-- 不种子的后果不是报错，是 14 项全部标红「四级辖区回退后仍未命中」，
-- 评估师在页面上手工填 14 个数，而这 14 个数【不进参数库、不进档案】——
-- 那份要存 30 年的报告于是没有一条参数溯源。这正是交接文档 D-3 要解的阻塞。
--
-- 本脚本种 13 行，落在标的自己那一级辖区（510117），让确认页 14 项里
-- 13 项直接命中、且每项恰好命中一行（不会触发「命中多行」的标红）。
--
-- 二、🔴 为什么是 13 行，不是交接文档写的「约 20 行」，也不是 14 行
-- ----------------------------------------------------------------------------
-- ① 14 → 13：param_schema 里 scope='PARAM' 的项共 14 个，本脚本种 13 个，
--    刻意【不种】 benchmark_version（基准地价版本号）。
--    依据是实测：参照件的技术报告全文 grep「基准地价」【零命中】，
--    「估价依据」「取价依据」两节也没有引用它 —— 这份评估从头到尾不采用
--    基准地价法。给它编一个版本号，等于在参数库里凭空造一条「本次评估用了
--    基准地价」的假依据，而 R25 / R31 那族规则读的正是 basis 有没有出处。
--    ⇒ 确认页上它会显示成【一处 miss + 标红】，这是【正确】的呈现：
--      这次评估确实没有基准地价版本号可以引用。
--    🔴 且 miss 【不拦闸】：QlzgCalculationServiceImpl:214-216 的 requiredKeys
--      取的是【本次测算方法】的 requiredParamKeys()，不是 param_schema 的
--      required（那 14 项全是 required=false，照它当清单的话这一闸恒不拦）。
--      本次跑比较法 ⇒ 只有 5 个 adj_* 是必须的，其余项 miss 不阻塞。
-- ② 「约 20」里多出来的那 6~7 行没有对应的 schema 项。🔴 键必须先被声明：
--    validateParamKeyDeclared(:584-591) 只认 scope='PARAM' 的项，而它同时
--    守在【读】侧（lookupParam:138，未声明则 WARN 后返回 null）与【写】侧。
--    种一个未声明的键 ⇒ 那些行永远查不出来、也永远改不了，全程无异常。
--    ⇒ 要加就得先改 param_schema，而那是脚本 36/44/45/46 的地盘，且本脚本
--      刻意不碰它（见文件头）。
--
-- 三、🔴 A-6 的 ref_* 楼层价差表【本脚本不种】—— 四条实测理由
-- ----------------------------------------------------------------------------
-- 计划 A-6 原打算把参照件第二张 sheet（楼层价差表）存成 2 个 scope='PARAM'
-- 项（ref_floor_price_diff_city / ref_floor_price_diff_suburban）的 value_json。
-- 调研后判定【推迟到 I5】，四条理由，每条都是实测：
-- ① 🔴 QlzgParamTypeEnum 里【没有任何一个合法的 type】能装「只有 json」的参数：
--    六个值是 DECIMAL / INT / STRING / ENUM / DATE / GEO，没有 COMPOSITE。
--    而 validateValueTypeMatchesSchema(:466-490) 只对 type == null 与 GEO 早退，
--    DECIMAL / INT 强制要 value_num，其余一律强制要 value_str。
--    ⇒ 一行 ref_* 必须再编一个 value_str 才写得进去。那是绕路，不是设计。
-- ② 声明成 scope='PARAM' 就会进 previewConfirmation 的枚举 ⇒ 确认页上多出
--    两行「楼层价差表」，并被冻结进快照；而它们的 source_type 只能是
--    ORG_INTERNAL（EXPERT_GUIDE 讲不通），于是 allFromExpertGuide 变假 ⇒
--    🔴 R36 从此【不再报警】，而计划 D-3 明确要它照常 WARN。
-- ③ 🔴 QlzgCalcSheetExporter 【完全没有】ref_* 的处理（只有 SHEET_PARAMS
--    "参数依据表"、createSheet、writeSheetTitle、跨表注记、STEP_CASE_PREFIX），
--    所以原始 JSON 会【逐字印进客户的参数依据表】—— 正是 A-6 自己禁止的事。
--    A-6 的导出侧那一半今天压根没实现，种下去就是先造一个客户可见的缺陷。
-- ④ 计划「明确不做的事」表里已经把 qlzg_org_reference_table 判给 I5，
--    钩子留在 qlzg_case_adjustment.ref_table_code；而脚本 37 冻进去的
--    那一列 COMMENT 自己就写着「注意：MVP 一律留空」。
-- ⇒ 楼层价差的内容改由【脚本 41】承载：写在 factor_floor_no 那些行的
--   qlzg_case_adjustment.judgement_note 里（那一列本来就要放判定理由，
--   例如朝向那句「正南>东南>西南>正东>东北>正北/正西>西北」）。
--   可解释性一分不丢（那个 102 有出处），而上面四条障碍一条都不碰。
--
-- 四、🔴 六处刻意选择的口径（每一处都有失效形状，别「顺手改对」）
-- ----------------------------------------------------------------------------
-- ① source_type 一律 EXPERT_GUIDE，can_be_block_rule 一律 0。
--    🔴 0 是【强制】的，不是选择：QlzgParamSourceTypeEnum#canBeBlockRule()
--      是 `return this != EXPERT_GUIDE;`，而 applyDerivedColumns(:532-552) 对
--      不可作阻断规则的类型【强行】写 0（请求里写 1 会打一条 WARN）。
--      本脚本是裸 SQL、绕过那段派生，所以要自己算：IF(EXPERT_GUIDE, 0, 1)。
--    🔴 诚实性张力与它的处置：condition_rate_method 与 5 个 adj_* 更自然的
--      标签是 ORG_INTERNAL（存量那 6 行冒烟参数就是这么标的）。这里仍然一律
--      标 EXPERT_GUIDE，因为计划 D-3 要 R36（params.allKeyParamsExpertGuide，
--      WARN）【照常报警】—— 那是「不让假数据冒充权威数据」这道防线在演示语境
--      下唯一还响着的形式。代价是标签比理想粗一档，用 basis 逐行写明
--      「演示数据 / 非真实市场统计」来补。
--    🔴 绝不为了「让 R36 别报」把它们改成 GOVERNMENT / STANDARD：那两个标签
--      意味着真有政府文件或国家标准作依据，而我们没有。R36 是 WARN、不拦
--      定稿，让它响是这份种子的【目的】之一，不是缺陷。
--    🔴 并要预告 A-5 的翻转：冻结时 5 个 adj_* 的快照 source_type 会被
--      freezeOne 改写成 FACTOR_DERIVED（由 53 项因素明细聚合而来），于是
--      R36 对这 5 个键【从命中翻成不命中】。那是设计内的（派生值确实不再
--      是「专家指引」），🔴 不要靠「把参数库那 5 行标成 GOVERNMENT」去把它
--      扳回来 —— 见上一条。
-- ② region_code 一律 510117（标的自己那一级），🔴 从 qlzg_subject.attrs 的
--    district_code 【读】出来，不写字面量。
--    previewConfirmation:234 读的正是这个键（复用 QlzgCaseRecallFacts 的常量），
--    于是 regionLadder('510117') = [510117, 510100, 510000, 000000] 的第一级
--    就命中 ⇒ attentionReason 的第 1 条（命中层级 != 标的辖区，会标红）不触发。
--    种在 510100 也能查到，但确认页会标红「命中层级与标的辖区不一致」。
--    🔴 6 位数字是硬要求：QlzgParamLookup#isLegalRegionCode 要求恰好 6 位，
--      不合法时【读侧】静默退化成 ladder = [000000]（并且会抛
--      PARAM_NOT_FOUND_ANY_LEVEL，是响的）；而【写侧】必须拒绝
--      （PARAM_REGION_CODE_INVALID），否则那一行是永远查不出来的死行。
--      两侧后果相反，别把它们当同一件事。
--    🔴 顺带：region_code IS NULL 的行同样是死行（Mapper 的 in() 匹配不到
--      NULL），QlzgParamMapper 的 javadoc 明令禁止用 `OR region_code IS NULL`
--      做「兼容」。
-- ③ industry_code 一律 NULL。
--    🔴 这不是「暂时没填」：previewConfirmation:275 硬编码
--      respVO.setIndustryCode(null) 并把 null 传给 lookupParam，类注释写
--      「MVP 期没有任何一列存得下标的的行业码」。⇒ 任何 industry_code 非空
--      的行【永远匹配不上】，而它自己在参数库页面上看着完全正常。
-- ④ tenant_id = 演示租户（脚本 38 的那个），🔴 不是 NULL。
--    tenant_id IS NULL 是【平台级】参数，而 applyVisibility 的判据是
--    `tenant_id = ? OR tenant_id IS NULL`。🔴 正常的写路径【造不出】平台级
--    参数（Service 层一律填当前租户），只有脚本或 DBA 能造 —— 所以本脚本
--    刻意不造：一份演示数据不该对全部租户可见。
-- ⑤ unit 与 param_name 一律【从 param_schema 抄】，不手写。
--    🔴 param_name 抄 schema 的 label：存量 11 行里有 3 行的 param_name 与
--      label 不符（重置成本 vs 建筑物重置单价、经济寿命 vs 经济耐用年限、
--      成新率测算方法 vs 成新率确定方法）。那不是 BUG（param_name 是自由文本、
--      没有任何校验读它），但确认页与参数库页面会因此显示两个名字。
--      🔴 本脚本【不去改那 3 行】：全部 99 行 qlzg_param_snapshot 都引用
--      id 1..11（实测：id1 12 行、id2 12、id3 12、id4 11、id5 11、id6 11、
--      id7..11 各 6），改它们的名字等于动一批已归档快照所描述的那个参数。
--      本脚本的做法是【自己那 13 行写对】，并用自检 6.4 钉住。
--    🔴 unit 抄 schema 而不是抄行：确认页上显示的单位来自【schema】
--      （buildPreviewItem:305-311），因为 unit='%' 的含义是「库里存小数、
--      界面显示百分数」（storesFraction()）；行上那个 unit 是自由文本，
--      照它渲染就是「100 倍错误的入口」。两侧写成同一个值是为了让参数库
--      页面与确认页不打架。
-- ⑥ version_no = '2024 版'，13 行【全部相同】。
--    🔴 QlzgParamLookup 的第二排序键是 versionNo（Comparator.nullsLast(
--      reverseOrder())），而 version_no 是 varchar(32) ⇒ 那是【字典序】，
--      "9" > "10"。等宽的版本号是唯一的防御，'2024 版' 与存量的 '2026 版'
--      都是 4 位年，所以两者之间也不会排错。
--    13 行同版本 ⇒ 组内不靠 versionNo 分先后（靠 id DESC），无歧义。
--
-- 五、🔴 为什么用「标志闸 + INSERT」而不是交接文档 §11 写的「UPSERT / 先删后插」
-- ----------------------------------------------------------------------------
-- 交接文档那条要求的【真不变式】是「qlzg_param 除 PRIMARY 外没有唯一键，
-- 所以裸 INSERT 会造出重复 param_key」。这一点实测成立（索引只有
-- PRIMARY / idx_lookup 非唯一 / idx_effective / idx_source_type），
-- 自检 6.2 与 6.3 就是照它写的。
--
-- 但 UPSERT 与「先删后插」这两种实现都会【静默回滚评估师的修改】：
-- 脚本第一次跑完，评估师在界面上把资本化率从 4.5% 改成 5.0% 并写了依据；
-- 脚本第二次跑（部署重放、灾备重建、有人照着 README 顺序重跑一遍）
-- ⇒ ODKU 把 5.0% 打回 4.5%，DELETE+INSERT 把那一行【连 id 一起】换掉，
-- 而 qlzg_param_snapshot.param_id 指向的旧 id 从此不存在。
-- 两种都全程 200、无异常。脚本 38 的「四、」已经为同一件事否决过 ODKU。
--
-- ⇒ 形状是：per-key 的存在性闸（_s39_existing）+ 只在【没有活行占位】时插入。
--    自然键 = (tenant_id, category_code, region_code, param_key)，
--    🔴 且【不看 status】：评估师刻意停用了一个参数，重跑脚本不该
--    再插一行启用的把它盖过去（那等于用脚本推翻一个人的决定）。
--    首跑插 13 行、重跑插 0 行、半截状态（有人删了 3 行）补 3 行。
--
-- 🔴 幂等闸刻意【不】用 DELETE，所以也就不需要 reproduce deleteParam(:191-200)
--    的 PARAM_REFERENCED_BY_SNAPSHOT 守卫。但断言 1.6 仍然查一遍
--    「待插范围内有没有行被快照引用」—— 它守的是另一件事：若那条断言红了，
--    说明有人手工往 510117 灌过参数并且已经测算过，此时本脚本会跳过那几个键，
--    而评估师看到的确认页与档案里那份快照不是同一个来源。那是需要人来判的
--    状态，不该由脚本静默继续。
--
-- 六、🔴 裸 INSERT 绕过了写侧的 9 道校验，所以前置断言必须存在
-- ----------------------------------------------------------------------------
-- QlzgParamServiceImpl 的写路径上有这些校验，本脚本一条都不经过：
--   PARAM_EFFECTIVE_UNTIL_REQUIRED(:390) / PARAM_EFFECTIVE_RANGE_INVALID(:394)
--   PARAM_REGION_CODE_REQUIRED(:397)     / PARAM_REGION_CODE_INVALID(:401)
--   PARAM_VALUE_REQUIRED(:403-405 三值态) / PARAM_KEY_NOT_DECLARED(:422/:435)
--   validateValueTypeMatchesSchema(:466-490) / validateValueRange(:502-520)
--   PARAM_PLATFORM_ROW_IMMUTABLE(:560-563)
-- ⇒ 断言组 1.x 与 3.x 逐条把它们在 SQL 里重演一遍。这不是仪式：
--   本脚本一旦写错，失效形状是「参数库存进去了、确认页也显示了、
--   一测算就报不认识」或「冻进快照的值超出 range 而 range 校验已不在路径上」
--   （A-3：系数改由聚合器算出之后，param_schema.range 那道校验就不管
--   adj_* 了），两者都要等到阶段 6 端到端才炸，而报错指向别处。
-- 🔴 一处【刻意比代码更严】的：ENUM 的取值是否落在 options 内。
--   validateValueTypeMatchesSchema 的 javadoc 明说【刻意不校】这一条
--   （「谁接受哪些枚举值是【方法实现】的事」，在录入侧校会造出第二份
--   与引擎分叉的清单）。但脚本是一次性写入、没有引擎来兜，
--   而它自己描述的失效形状正是「存进去了，一测算就报不认识」⇒ 断言 3.4 校它。
--
-- 七、写法上的硬约束（照抄，别改）
-- ----------------------------------------------------------------------------
-- 🔴 ① SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci 是【必须】的：
--      本脚本把字符串字面量存进用户变量与临时表，再与 qlzg_* 的列比。
--      qlzg_* 一律 utf8mb4_unicode_ci，而 JSON_TABLE 产出的字符串是
--      utf8mb4_bin、sys_* 三张表是 utf8mb4_0900_ai_ci ⇒ 不写这句就
--      ERROR 1267 Illegal mix of collations。
--      （内联字面量不会报错，因为它们是 COERCIBLE —— 这正是这个坑
--      「有时炸有时不炸」的原因。）
-- 🔴 ② JSON_TABLE 的产出【一律先落进临时表】再参与比较：临时表的列有自己的
--      collation，插入时完成强制转换，于是下游的 JOIN 不再有 1267。
-- 🔴 ③ VARCHAR(n) PATH '$.options' 对一个 JSON 数组【返回 NULL】，
--      所以 options 用 JSON_EXTRACT 按下标取（FOR ORDINALITY 给下标），
--      不用 PATH。
-- 🔴 ④ 本脚本【不含任何 DDL】（临时表除外，CREATE/DROP TEMPORARY TABLE
--      不隐式提交），所以整份可以包进事务 dry-run。
-- 🔴 ⑤ 本脚本【不钉任何显式 id】，全部走自增 ⇒ dry-run 回滚之后
--      AUTO_INCREMENT 会被永久推高 13（InnoDB 不回滚自增计数器），
--      但不会留下任何行。这是可接受的（脚本 38 已实测过同一件事，
--      它把 system_users 的计数器从 …016 推到 …104）。
-- 🔴 ⑥ 软删一律写 b'0' / b'1'，不写 0 / 1，且绝不留 NULL
--      （deleted 是 bit(1) NOT NULL；MP 的逻辑删除过滤 `deleted = 0`
--      匹配不到 NULL，NULL 行会对一切查询不可见却占着主键）。
-- 🔴 ⑦ 【一条语句里，同一个 TEMPORARY 表最多出现一次】，否则
--      ERROR 1137 (HY000) Can't reopen table: '_s39_seed'。
--      这条与 ② 直接冲突 —— ② 要求把 JSON_TABLE 的产出落进临时表，
--      而临时表又只能被引用一次，所以「同一份数据要问两个问题」时
--      必须【一次扫描 + 条件聚合】，不能写两个标量子查询：
--        ✗ SELECT (SELECT COUNT(*) FROM t WHERE a), (SELECT COUNT(*) FROM t WHERE b)
--        ✓ SELECT SUM(a) , SUM(b) FROM t
--      多行 INSERT ... VALUES 里每行各带一个子查询也是同一种错法
--      （整条 INSERT 是一条语句）⇒ 断言一律折成【一行】，把分母写进
--      判据里（`COUNT(*) = 13 AND SUM(...) = 13`、`SUM(...) = 2`），
--      这样「一行都没命中」仍然 ≠ 分母 ⇒ 照样红，不会因为折行而变松。
--      相关子查询（LEFT JOIN 出来的层级表逐行去数）改成 LEFT JOIN + GROUP BY，
--      并且用 `COUNT(p.id)` 而不是 `COUNT(*)` —— 没有匹配的那一级会产出一行
--      全 NULL，`COUNT(*)` 会把它数成 1，「这一级一行都没有」就读不出来了。
--      🔴 这个错【是响的】（不是本仓常见的静默失效），但只在真服务器上响，
--      dry-run 拼链之前看不出来 ⇒ 已在拼 dry-run 的那个 python 脚本里加了
--      静态守卫（按语句切分、数每张临时表的出现次数），写脚本 40/41/42/43
--      时同一个守卫直接复用。
-- ============================================================================

SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

START TRANSACTION;

-- ============================================================================
-- 0. 跑前状态（跑完对着看，确认本脚本只动了它该动的那些行）
-- ============================================================================
SELECT '0. 跑前状态' AS `段`,
       (SELECT COUNT(*) FROM `qlzg_param` WHERE `deleted` = b'0')                          AS `param_rows_all`,
       (SELECT COUNT(*) FROM `qlzg_param` WHERE `deleted` = b'0' AND `tenant_id` = 1)      AS `param_rows_tenant1`,
       (SELECT COUNT(*) FROM `qlzg_param` WHERE `deleted` = b'0' AND `region_code` = '510117') AS `param_rows_510117`,
       (SELECT COUNT(*) FROM `qlzg_param_snapshot` WHERE `deleted` = b'0')                 AS `snapshot_rows`,
       (SELECT COUNT(*) FROM `qlzg_category` WHERE `deleted` = b'0')                       AS `category_rows`;

-- ============================================================================
-- 变量：🔴 四个事实从脚本 38 种下的行里【读】，不重新写字面量
-- ============================================================================
-- 理由：base_date / category_code / tenant_id / district_code 是【脚本 38 的
-- 事实】。在这里再写一遍字面量，就造出了同一个事实的第二份拷贝 —— 而两份
-- 拷贝分叉的失效形状是「参数种在了另一个时点/另一个品类上」，确认页照样
-- 全部 miss 并标红，评估师会去查参数库而不是查这两份拷贝哪一份过期了。
-- 🔴 唯一的字面量是 project_no（自然键，必须有它才能定位那一行）。
SET @project_no = 'PJ202410290001';

SELECT `p`.`tenant_id`, `p`.`category_code`, `p`.`base_date`, `p`.`id`
  INTO @tenant_id, @category_code, @base_date, @project_id
  FROM `qlzg_project` `p`
 WHERE `p`.`project_no` = @project_no AND `p`.`deleted` = b'0'
 ORDER BY `p`.`id` LIMIT 1;

SET @category_id = (SELECT `id` FROM `qlzg_category`
    WHERE `category_code` = @category_code AND `deleted` = b'0'
    ORDER BY `id` LIMIT 1);

-- 🔴 辖区码从标的 attrs 的 district_code 读 —— 与 previewConfirmation:234
--    读的是同一个键（那边复用 QlzgCaseRecallFacts.DISTRICT_CODE 常量）。
SET @region_code = (SELECT JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.district_code'))
    FROM `qlzg_subject` `s`
   WHERE `s`.`project_id` = @project_id AND `s`.`deleted` = b'0'
   ORDER BY `s`.`id` LIMIT 1);

-- 发布人 = 脚本 38 建的那位技术负责人的昵称（参数由机构技术负责人发布）
SET @published_by = '章亦然';

SET @source_type     = 'EXPERT_GUIDE';        -- 见「四、①」
SET @version_no      = '2024 版';             -- 见「四、⑥」，等宽年号
SET @effective_from  = DATE('2024-01-01');    -- 必须 <= @base_date
SET @effective_until = DATE('9999-12-31');    -- = QlzgParamDO.EFFECTIVE_UNTIL_FOREVER
SET @basis_marker    = '演示数据';            -- 每一行 basis 都必须含它（R25 + 自检 6.5）
SET @actor           = '1';                   -- 与脚本 38 同口径（超管 id 的字符串形式）

SELECT '0b. 读出来的四个事实' AS `段`,
       @tenant_id AS `tenant_id`, @category_code AS `category_code`,
       @base_date AS `base_date`, @region_code AS `region_code`,
       @category_id AS `category_id`, @project_id AS `project_id`;

-- ============================================================================
-- 1. 前置断言（🔴 失败即 ERROR 1048，batch 客户端中止，未提交的事务随断开回滚）
-- ============================================================================

-- 1.1 脚本 38 必须先跑过：项目行、品类行、标的 attrs 都读得到
CREATE TEMPORARY TABLE `_assert_39_script38_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_script38_ran` VALUES (IF(@project_id IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_script38_ran`;

CREATE TEMPORARY TABLE `_assert_39_facts_readable` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_facts_readable` VALUES
    (IF(@tenant_id     IS NOT NULL, 1, NULL)),
    (IF(@category_code IS NOT NULL AND @category_code <> '', 1, NULL)),
    (IF(@base_date     IS NOT NULL, 1, NULL)),
    (IF(@category_id   IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_facts_readable`;

-- 1.2 🔴 region_code 恰好 6 位数字（QlzgParamLookup#isLegalRegionCode）
--     不合法 ⇒ 写侧本该拒绝（PARAM_REGION_CODE_INVALID）；本脚本绕过写侧，
--     所以这里必须自己拦，否则种下去的是永远查不出来的死行。
CREATE TEMPORARY TABLE `_assert_39_region_code_legal` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_region_code_legal`
VALUES (IF(@region_code REGEXP '^[0-9]{6}$', 1, NULL));
DROP TEMPORARY TABLE `_assert_39_region_code_legal`;

-- 1.3 演示机构存在（参数是机构自有的；机构不存在 ⇒ 这一批参数没有归属主体）
CREATE TEMPORARY TABLE `_assert_39_org_exists` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_org_exists`
VALUES (IF((SELECT COUNT(*) FROM `qlzg_org`
             WHERE `tenant_id` = @tenant_id AND `deleted` = b'0') > 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_org_exists`;

-- 1.4 品类的 param_schema 非空 —— 🔴 这一条是 1.5 的【可见分母】。
--     JSON_KEYS(NULL) 经 JSON_TABLE 产出 0 行，所以「13 个键都声明了」
--     在 param_schema 为 NULL 时也会【绿】（fail-open）。
CREATE TEMPORARY TABLE `_assert_39_schema_not_empty` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_schema_not_empty`
VALUES (IF((SELECT COUNT(*) FROM `qlzg_category`
             WHERE `id` = @category_id AND `param_schema` IS NOT NULL
               AND JSON_LENGTH(`param_schema`) > 0) = 1, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_schema_not_empty`;

-- ============================================================================
-- 2. 从 param_schema 里把 scope='PARAM' 的项落成临时表
--    🔴 落临时表是为了吸收 JSON_TABLE 产出的 utf8mb4_bin（见「七、②」）
-- ============================================================================
DROP TEMPORARY TABLE IF EXISTS `_s39_schema`;
CREATE TEMPORARY TABLE `_s39_schema` (
    `param_key` VARCHAR(64)   NOT NULL,
    `label`     VARCHAR(128)  NOT NULL,
    `unit`      VARCHAR(32)       NULL,
    `type`      VARCHAR(16)       NULL,
    `range_min` DECIMAL(24,8)     NULL,
    `range_max` DECIMAL(24,8)     NULL,
    PRIMARY KEY (`param_key`)
) DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO `_s39_schema` (`param_key`, `label`, `unit`, `type`, `range_min`, `range_max`)
SELECT `jt`.`k`, `jt`.`label`, `jt`.`unit`, `jt`.`type`, `jt`.`rmin`, `jt`.`rmax`
  FROM `qlzg_category` `c`,
       JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
           `k`     VARCHAR(64)   PATH '$.key',
           `label` VARCHAR(128)  PATH '$.label',
           `unit`  VARCHAR(32)   PATH '$.unit',
           `type`  VARCHAR(16)   PATH '$.type',
           `scope` VARCHAR(16)   PATH '$.scope',
           `rmin`  DECIMAL(24,8) PATH '$.range.min',
           `rmax`  DECIMAL(24,8) PATH '$.range.max'
       )) AS `jt`
 WHERE `c`.`id` = @category_id AND `jt`.`scope` = 'PARAM';

-- ENUM 项的 options（🔴 用 FOR ORDINALITY 取下标再 JSON_EXTRACT，
--    因为 VARCHAR(n) PATH '$.options' 对 JSON 数组返回 NULL，见「七、③」）
DROP TEMPORARY TABLE IF EXISTS `_s39_options`;
CREATE TEMPORARY TABLE `_s39_options` (
    `param_key` VARCHAR(64) NOT NULL,
    `allowed`   JSON            NULL,
    PRIMARY KEY (`param_key`)
) DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO `_s39_options` (`param_key`, `allowed`)
SELECT `jt`.`k`, JSON_EXTRACT(`c`.`param_schema`, CONCAT('$[', `jt`.`idx` - 1, '].options'))
  FROM `qlzg_category` `c`,
       JSON_TABLE(`c`.`param_schema`, '$[*]' COLUMNS (
           `k`    VARCHAR(64) PATH '$.key',
           `type` VARCHAR(16) PATH '$.type',
           `idx`  FOR ORDINALITY
       )) AS `jt`
 WHERE `c`.`id` = @category_id AND `jt`.`type` = 'ENUM';

SELECT '2. schema 里 scope=PARAM 的项' AS `段`,
       (SELECT COUNT(*) FROM `_s39_schema`)  AS `param_scope_items`,
       (SELECT COUNT(*) FROM `_s39_options`) AS `enum_items_in_whole_schema`;

-- ============================================================================
-- 3. 13 行种子（🔴 值与 basis 的来历见「九、」的逐项推导）
--    只带 4 列：param_name / unit 由 §5 从 _s39_schema 抄，不手写。
-- ============================================================================
DROP TEMPORARY TABLE IF EXISTS `_s39_seed`;
CREATE TEMPORARY TABLE `_s39_seed` (
    `param_key` VARCHAR(64)   NOT NULL,
    `value_num` DECIMAL(24,8)     NULL,
    `value_str` VARCHAR(500)      NULL,
    `basis`     VARCHAR(1000) NOT NULL,
    PRIMARY KEY (`param_key`)
) DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO `_s39_seed` (`param_key`, `value_num`, `value_str`, `basis`) VALUES
-- ── 比较法的 5 个修正系数（本次测算方法必需的那 5 个键）──────────────────
('adj_transaction', 1.00000000, NULL,
 '演示数据：三个可比实例均为正常交易情形（无关联交易、无急卖急买、无非正常税费负担），交易情况修正系数取 1.0000。依据为机构可比因素修正体系「交易情况」组（1 项，取值 100），非真实市场统计。'),
('adj_market_time', 1.00000000, NULL,
 '演示数据：三个可比实例的成交日期距价值时点均在 12 个月以内，期间同类住宅价格波动未超过机构设定的阈值，市场状况（时点）修正系数取 1.0000。依据为机构可比因素修正体系「市场状况」组（2 项，取值均 100），非真实市场统计。'),
('adj_equity', 1.00000000, NULL,
 '演示数据：估价对象与三个可比实例的权利性质一致（出让国有建设用地使用权上的完整产权住宅，均无他项权利限制），权益因素修正系数取 1.0000。依据为机构可比因素修正体系「权益状况」组（10 项，取值均 100），非真实市场统计。'),
('adj_location', 0.99380000, NULL,
 '演示数据：区位因素修正系数取三个可比实例逐项修正后代表值（算术平均，保留 4 位）：实例一 100/103=0.9709、实例二 100/101=0.9901、实例三 100/98=1.0204，平均 0.9938。依据为机构可比因素修正体系「区位状况」组（15 项，其中临街状况、朝向、楼层三项有偏离），非真实市场统计。'),
('adj_physical', 0.97770000, NULL,
 '演示数据：实物因素修正系数取三个可比实例逐项修正后代表值（算术平均，保留 4 位）：实例一 100/104=0.9615、实例二 100/104=0.9615、实例三 100/99=1.0101，平均 0.9777。依据为机构可比因素修正体系「实物状况」组（25 项，其中窗临景观、室内装修两项有偏离），非真实市场统计。'),
-- ── 收益法 3 项（本次经适用性分析【不采用】收益法，仅机构参数库留档）──────
('capitalization_rate', 0.04500000, NULL,
 '演示数据：资本化率取 4.50%，为演示项目虚构的机构经验取值，不是任何真实市场统计、政府文件或标准的结果。本次评估经适用性分析不采用收益法（详见估价方法适用性表），该参数仅作机构参数库留档。'),
('vacancy_rate', 0.05000000, NULL,
 '演示数据：空置率取 5.00%，为演示项目虚构的机构经验取值，不是任何真实市场统计、政府文件或标准的结果。本次评估不采用收益法，该参数仅作机构参数库留档。'),
('operating_expense_ratio', 0.25000000, NULL,
 '演示数据：运营费用率取 25.00%（占潜在毛收入，含维修费、管理费、保险费与相关税费），为演示项目虚构的机构经验取值，不是任何真实市场统计、政府文件或标准的结果。本次评估不采用收益法，该参数仅作机构参数库留档。'),
-- ── 成本法 / 假设开发法共用与专有项（本次两者均【不采用】）────────────────
('replacement_cost', 3400.00000000, NULL,
 '演示数据：建筑物重置单价取 3400 元/㎡，为演示项目按同类高层住宅（剪力墙结构、简装交付）虚构的重置成本构成，不是政府发布的造价指标。本次评估经适用性分析不采用成本法与假设开发法，该参数仅作机构参数库留档。'),
('economic_life', 60, NULL,
 '演示数据：经济耐用年限取 60 年，为机构对钢混结构高层住宅的虚构取值。🔴 它有参照件依据：测算表的年限修正辅助块按 1/60 计（F120=1/60），所以这个数字与本次比较法的建成时间修正口径一致，不是随手编的。非国家标准的直接引用。'),
('condition_rate_method', NULL, 'YEAR',
 '演示数据：成新率确定方法取「年限法」（YEAR），理由是该小区缺少可比的观测打分样本、且重置成本资料不足以支撑修复成本法。为机构内部口径的演示取值，非真实市场统计。'),
('development_tax_fee_rate', 0.06500000, NULL,
 '演示数据：开发税费率取 6.50%，为演示项目虚构的机构经验取值，不是任何真实市场统计、政府文件或标准的结果。本次评估不采用假设开发法，该参数仅作机构参数库留档。'),
('development_profit_rate', 0.18000000, NULL,
 '演示数据：开发利润率取 18.00%，为演示项目虚构的机构经验取值，不是任何真实市场统计、政府文件或标准的结果。本次评估不采用假设开发法，该参数仅作机构参数库留档。');

SELECT '3. 种子行' AS `段`,
       COUNT(*)                          AS `seed_rows`,
       SUM(`value_num` IS NOT NULL)      AS `with_num`,
       SUM(`value_str` IS NOT NULL)      AS `with_str`
  FROM `_s39_seed`;

-- 3.1 🔴 13 个键【全部】在 param_schema 里被声明为 scope='PARAM'
--     （validateParamKeyDeclared:584-591 的判据）。分母 = 13。
--     🔴 这条断言必须存在：§5 的 INSERT 是 JOIN _s39_schema 的，未声明的键
--        会【静默少插一行】（JOIN 落空），确认页上表现为一处 miss + 标红，
--        而排查方向会跑到「参数是不是种错了辖区」。
CREATE TEMPORARY TABLE `_assert_39_keys_declared` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_keys_declared`
VALUES (IF((SELECT COUNT(*) FROM `_s39_seed` `s`
              WHERE NOT EXISTS (SELECT 1 FROM `_s39_schema` `sc`
                                 WHERE `sc`.`param_key` = `s`.`param_key`)) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_keys_declared`;

-- 3.2 种子行数恰好 13（🔴 不是「> 0」：多一行说明有人往这份清单里加了
--     未推导过的键，少一行说明上面某一行写漏了逗号被并进了前一行）
CREATE TEMPORARY TABLE `_assert_39_seed_count` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_seed_count`
VALUES (IF((SELECT COUNT(*) FROM `_s39_seed`) = 13, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_seed_count`;

-- 3.3 🔴 三值态至少一个非空（PARAM_VALUE_REQUIRED:403-405）
CREATE TEMPORARY TABLE `_assert_39_value_present` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_value_present`
VALUES (IF((SELECT COUNT(*) FROM `_s39_seed`
             WHERE `value_num` IS NULL AND `value_str` IS NULL) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_value_present`;

-- 3.4 🔴 值类型与 schema 的 type 相符（validateValueTypeMatchesSchema:466-490
--     的 SQL 重演）。🔴 注意 INT 那一支还要判小数位：economic_life 写成
--     60.5 会通过「value_num 非空」，而 Service 会拒。
CREATE TEMPORARY TABLE `_assert_39_value_type` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_value_type`
VALUES (IF((SELECT COUNT(*)
              FROM `_s39_seed` `s`
              JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `s`.`param_key`
             WHERE CASE
                     WHEN `sc`.`type` = 'DECIMAL' THEN `s`.`value_num` IS NULL
                     WHEN `sc`.`type` = 'INT'     THEN (`s`.`value_num` IS NULL
                                                    OR `s`.`value_num` <> ROUND(`s`.`value_num`, 0))
                     WHEN `sc`.`type` IN ('STRING', 'ENUM', 'DATE')
                                                  THEN `s`.`value_str` IS NULL OR `s`.`value_str` = ''
                     ELSE FALSE
                   END) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_value_type`;

-- 3.5 🔴 数值落在 schema 的 range 内（validateValueRange:502-520）。
--     SQL 的 < / > 对 DECIMAL 是 scale 无关的，与代码里的 compareTo 同口径
--     （🔴 代码用 compareTo 不是 equals，正是为了躲 0.30 != 0.3 那个坑）。
CREATE TEMPORARY TABLE `_assert_39_value_range` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_value_range`
VALUES (IF((SELECT COUNT(*)
              FROM `_s39_seed` `s`
              JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `s`.`param_key`
             WHERE (`sc`.`range_min` IS NOT NULL AND `s`.`value_num` IS NOT NULL
                    AND `s`.`value_num` < `sc`.`range_min`)
                OR (`sc`.`range_max` IS NOT NULL AND `s`.`value_num` IS NOT NULL
                    AND `s`.`value_num` > `sc`.`range_max`)) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_value_range`;

-- 3.6 🔴 ENUM 的取值落在 options 内。
--     🔴 这一条【比代码更严】，是刻意的：validateValueTypeMatchesSchema 的
--     javadoc 明说它刻意不校 options（「谁接受哪些枚举值是方法实现的事」），
--     而它自己描述的失效形状正是「存进去了，一测算就报不认识」。
--     脚本是一次性写入、后面没有引擎来兜，所以这里校。
--     🔴 判据里带 `allowed IS NULL` 那一支：JSON_CONTAINS(NULL, …) 返回 NULL，
--        `= 0` 也是 NULL ⇒ 不计入，那是 fail-open。
-- 3.6a 🔴 先钉【可见分母】：3.6 是一个 JOIN，而 JOIN 落空时它【恒绿】。
--      落空是真实形状 —— _s39_options 由 JSON_EXTRACT 按下标取 options，
--      下标算错（或 FOR ORDINALITY 的语义与预期不符）就一行都填不进来，
--      于是「YEAR 在不在 options 里」这个问题根本没人回答，而 3.6 报 0 违规。
--      期望：种子里恰好 1 个 ENUM 键（condition_rate_method），且它在
--      _s39_options 里恰好有 1 行、allowed 非空、恰好 3 个取值。
--      🔴 三件事合在【一行】里判，不是三行：MySQL 不允许一条语句里两次引用
--         同一个 TEMPORARY 表（ERROR 1137 Can't reopen table），而这三件事
--         的前两件都要读 `_s39_seed`。改成对 `_s39_seed` 做一次 JOIN、
--         再用 SUM(条件) 分别数，每张临时表在语句里各出现一次。
CREATE TEMPORARY TABLE `_assert_39_enum_denominator` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_enum_denominator`
SELECT IF(SUM(`sc`.`type` = 'ENUM') = 1
           AND SUM(`sc`.`type` = 'ENUM' AND `o`.`allowed` IS NOT NULL
                   AND JSON_LENGTH(`o`.`allowed`) = 3) = 1, 1, NULL)
  FROM `_s39_seed` `s`
  JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `s`.`param_key`
  LEFT JOIN `_s39_options` `o` ON `o`.`param_key` = `s`.`param_key`;
DROP TEMPORARY TABLE `_assert_39_enum_denominator`;

CREATE TEMPORARY TABLE `_assert_39_enum_in_options` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_enum_in_options`
VALUES (IF((SELECT COUNT(*)
              FROM `_s39_seed` `s`
              JOIN `_s39_options` `o` ON `o`.`param_key` = `s`.`param_key`
             WHERE `o`.`allowed` IS NULL
                OR `s`.`value_str` IS NULL
                OR JSON_CONTAINS(`o`.`allowed`, JSON_QUOTE(`s`.`value_str`)) = 0) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_enum_in_options`;

-- 3.7 🔴 unit='%' 的项一律存【小数】（storesFraction()：库里 0.045、界面显示 4.5%）。
--     写反的失效形状是界面显示「4.5 %」而库里存 4.5 ⇒ 差 100 倍，
--     而 range 校验【会】拦（range 也是小数口径）—— 所以这一条是 3.5 的
--     可读版：报错时能一眼看出是单位口径写反了，而不是「超出范围」。
CREATE TEMPORARY TABLE `_assert_39_percent_stores_fraction` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_percent_stores_fraction`
VALUES (IF((SELECT COUNT(*)
              FROM `_s39_seed` `s`
              JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `s`.`param_key`
             WHERE `sc`.`unit` = '%'
               AND (`s`.`value_num` IS NULL OR `s`.`value_num` > 1)) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_percent_stores_fraction`;

-- 3.8 每一行 basis 都含标记词，且都不为空（R25 读 basis 有没有出处；
--     attentionReason 的第 5 条就是「basis 为空」）
CREATE TEMPORARY TABLE `_assert_39_basis_marked` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_basis_marked`
VALUES (IF((SELECT COUNT(*) FROM `_s39_seed`
             WHERE `basis` IS NULL OR `basis` = ''
                OR `basis` NOT LIKE CONCAT('%', @basis_marker, '%')) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_basis_marked`;

-- 3.9 🔴 effective_from <= base_date <= effective_until（PARAM_EFFECTIVE_RANGE_INVALID:394）
CREATE TEMPORARY TABLE `_assert_39_effective_range` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_effective_range` VALUES
    (IF(@effective_from <= @base_date, 1, NULL)),
    (IF(@base_date <= @effective_until, 1, NULL)),
    (IF(@effective_until IS NOT NULL, 1, NULL));   -- PARAM_EFFECTIVE_UNTIL_REQUIRED:390
DROP TEMPORARY TABLE `_assert_39_effective_range`;

-- 3.10 🔴 source_type 是六个取值之一，且是【可配】的那五个
--      （QlzgParamServiceImpl:384 的 canBeConfigured() 拦住 FACTOR_DERIVED ——
--       那是快照专属的派生值，配进参数库会让每次测算都抛
--       CALCULATION_CASE_COEFFICIENT_MISSING，而报错指向「缺系数」）
CREATE TEMPORARY TABLE `_assert_39_source_type_configurable` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_source_type_configurable`
VALUES (IF(@source_type IN ('STANDARD', 'GOVERNMENT', 'EXPERT_GUIDE',
                            'ORG_INTERNAL', 'MARKET'), 1, NULL));
DROP TEMPORARY TABLE `_assert_39_source_type_configurable`;

-- 3.11 🔴 待插范围内没有任何一行被 qlzg_param_snapshot 引用（见「五、」末段）
CREATE TEMPORARY TABLE `_assert_39_scope_not_snapshotted` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_scope_not_snapshotted`
VALUES (IF((SELECT COUNT(*)
              FROM `qlzg_param` `p`
              JOIN `qlzg_param_snapshot` `sn` ON `sn`.`param_id` = `p`.`id`
             WHERE `p`.`deleted` = b'0'
               AND `p`.`tenant_id` = @tenant_id
               AND `p`.`category_code` = @category_code
               AND `p`.`region_code` = @region_code
               AND `p`.`param_key` IN (SELECT `param_key` FROM `_s39_seed`)) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_scope_not_snapshotted`;

-- ============================================================================
-- 4. 幂等闸：本范围内【已有活行】的那些键，本次跳过（见「五、」）
-- ============================================================================
DROP TEMPORARY TABLE IF EXISTS `_s39_existing`;
CREATE TEMPORARY TABLE `_s39_existing` (
    `param_key` VARCHAR(64) NOT NULL,
    PRIMARY KEY (`param_key`)
) DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

INSERT INTO `_s39_existing` (`param_key`)
SELECT DISTINCT `p`.`param_key`
  FROM `qlzg_param` `p`
 WHERE `p`.`deleted` = b'0'
   AND `p`.`tenant_id` = @tenant_id
   AND `p`.`category_code` = @category_code
   AND `p`.`region_code` = @region_code
   AND `p`.`param_key` IN (SELECT `param_key` FROM `_s39_seed`);

-- 🔴 一次扫描出两列，不是两个标量子查询：后者会让 `_s39_existing` 在同一条
--    语句里出现两次，而 MySQL 不允许（ERROR 1137 Can't reopen table）。
SELECT '4. 幂等闸' AS `段`,
       COUNT(*)      AS `already_present`,
       13 - COUNT(*) AS `to_insert`
  FROM `_s39_existing`;

-- ============================================================================
-- 5. INSERT（🔴 param_name 与 unit 从 _s39_schema 抄，不手写，见「四、⑤」）
-- ============================================================================
INSERT INTO `qlzg_param`
    (`param_key`, `param_name`, `category_code`, `region_code`, `industry_code`,
     `value_num`, `value_str`, `value_json`, `unit`,
     `effective_from`, `effective_until`, `version_no`, `basis`, `basis_file_id`,
     `source_type`, `can_be_block_rule`, `published_by`, `status`,
     `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT `s`.`param_key`,
       `sc`.`label`,                                   -- param_name = schema 的 label
       @category_code,
       @region_code,
       NULL,                                           -- 🔴 industry_code 必须 NULL（四、③）
       `s`.`value_num`,
       `s`.`value_str`,
       NULL,                                           -- 🔴 value_json 一律不用（三、①）
       `sc`.`unit`,                                    -- unit = schema 的 unit（四、⑤）
       @effective_from,
       @effective_until,
       @version_no,
       `s`.`basis`,
       NULL,                                           -- basis_file_id：没有附件
       @source_type,
       IF(@source_type = 'EXPERT_GUIDE', 0, 1),        -- 🔴 canBeBlockRule() 的 SQL 重演（四、①）
       @published_by,
       1,                                              -- 🔴 STATUS_ENABLED = 1（列是 tinyint，
                                                       --    不是交接文档写的字面量 'ENABLED'）
       @actor, NOW(), @actor, NOW(),
       b'0',
       @tenant_id
  FROM `_s39_seed` `s`
  JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `s`.`param_key`
 WHERE NOT EXISTS (SELECT 1 FROM `_s39_existing` `e`
                    WHERE `e`.`param_key` = `s`.`param_key`);

SET @inserted = ROW_COUNT();

SELECT '5. 本次插入' AS `段`, @inserted AS `rows_inserted`;

-- ============================================================================
-- 6. 落库后自检（🔴 每条都带可见分母 —— 一个「期望 0 行」的查询在扫不到
--    任何东西时也是 0 行，那种自检恒绿，比没有自检更坏）
-- ============================================================================

-- 6.1 范围内活行恰好 13（分母 13）；并列出本次插了几行
--     🔴 判据是【总数】不是 @inserted：重跑时 @inserted = 0 而总数仍是 13。
SELECT '6.1 范围内行数' AS `段`,
       (SELECT COUNT(*) FROM `qlzg_param`
         WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
           AND `category_code` = @category_code
           AND `region_code` = @region_code)                       AS `rows_in_scope`,
       13                                                          AS `expected`,
       @inserted                                                   AS `rows_inserted_this_run`;

CREATE TEMPORARY TABLE `_assert_39_rows_in_scope` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_rows_in_scope`
VALUES (IF((SELECT COUNT(*) FROM `qlzg_param`
             WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
               AND `category_code` = @category_code
               AND `region_code` = @region_code) = 13, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_rows_in_scope`;

-- 6.2 🔴 交接文档 §11 的字面要求：SELECT param_key, COUNT(*) … HAVING COUNT(*) > 1
--     🔴 但【必须限定在自然键范围内】，不能按整个租户 group by：
--        存量 11 行冒烟参数里有 11 个键与本脚本的 13 个键重合，而它们在
--        region 330106 / 000000，本脚本在 510117 ⇒ 全租户口径下会有 11 个
--        param_key 的 COUNT = 2，【在一个完全正确的加载上恒红】。
--        一个恒红的自检会被下一个人直接删掉，连同它守的那条规则一起。
--     ⇒ 按 (tenant_id, category_code, region_code, param_key) 这个自然键分组，
--        并配一条全租户口径的【信息行】说明那 11 个重名键为什么是合法的。
SELECT '6.2 自然键重复' AS `段`, `param_key`, COUNT(*) AS `cnt`
  FROM `qlzg_param`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `category_code` = @category_code AND `region_code` = @region_code
 GROUP BY `param_key` HAVING COUNT(*) > 1;

SELECT '6.2b 全租户口径的重名键（信息行，不是断言）' AS `段`,
       COUNT(*) AS `keys_appearing_twice_tenant_wide`,
       SUM(`at_other_region`) AS `all_of_them_at_another_region`
  FROM (SELECT `param_key`,
               SUM(`region_code` <> @region_code) AS `at_other_region`
          FROM `qlzg_param`
         WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
         GROUP BY `param_key` HAVING COUNT(*) > 1) `t`;

CREATE TEMPORARY TABLE `_assert_39_no_natural_key_dup` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_no_natural_key_dup`
VALUES (IF((SELECT COUNT(*) FROM (
              SELECT `param_key` FROM `qlzg_param`
               WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
                 AND `category_code` = @category_code AND `region_code` = @region_code
               GROUP BY `param_key` HAVING COUNT(*) > 1) `d`) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_no_natural_key_dup`;

-- 6.3 🔴【最关键的一条】候选唯一性：用 QlzgParamMapper.selectLookupCandidates
--     的【逐字】谓词数一遍，期望 13 个键每个恰好命中 1 行。
--     这条直接证明 matchedCount == 1 ⇒ attentionReason 的第 2 条
--     （「同一键命中多行」，会标红）不会触发；也证明了存量 11 行冒烟参数
--     确实一行都没落进候选（8 行落空在辖区阶梯、3 行落空在 effective_from）。
--     🔴 谓词逐字对齐（deleted = 0 由 MP 的逻辑删除补，这里手写）：
--        eq(param_key) / eq(status, 1) / in(region_code, ladder) /
--        and(eq(category_code) OR isNull(category_code)) /
--        and(eq(industry_code) OR isNull(industry_code)) /
--        and(isNull(effective_from) OR le(effective_from, base_date)) /
--        ge(effective_until, base_date) / applyVisibility(tenant_id = ? OR IS NULL)
SELECT '6.3 候选唯一性（分母 13）' AS `段`,
       COUNT(*)                        AS `keys_checked`,
       SUM(`candidates` = 1)           AS `keys_with_exactly_one`,
       SUM(`candidates` = 0)           AS `keys_with_zero`,
       SUM(`candidates` > 1)           AS `keys_with_more_than_one`
  FROM (SELECT `k`.`param_key`,
               (SELECT COUNT(*)
                  FROM `qlzg_param` `p`
                 WHERE `p`.`deleted` = b'0'
                   AND `p`.`param_key` = `k`.`param_key`
                   AND `p`.`status` = 1
                   AND `p`.`region_code` IN (@region_code,
                                             CONCAT(LEFT(@region_code, 4), '00'),
                                             CONCAT(LEFT(@region_code, 2), '0000'),
                                             '000000')
                   AND (`p`.`category_code` = @category_code OR `p`.`category_code` IS NULL)
                   AND (`p`.`industry_code` IS NULL)
                   AND (`p`.`effective_from` IS NULL OR `p`.`effective_from` <= @base_date)
                   AND `p`.`effective_until` >= @base_date
                   AND (`p`.`tenant_id` = @tenant_id OR `p`.`tenant_id` IS NULL)) AS `candidates`
          FROM `_s39_seed` `k`) `t`;

CREATE TEMPORARY TABLE `_assert_39_candidate_unique` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_candidate_unique`
VALUES (IF((SELECT SUM(`candidates` <> 1) FROM (
              SELECT (SELECT COUNT(*)
                        FROM `qlzg_param` `p`
                       WHERE `p`.`deleted` = b'0'
                         AND `p`.`param_key` = `k`.`param_key`
                         AND `p`.`status` = 1
                         AND `p`.`region_code` IN (@region_code,
                                                   CONCAT(LEFT(@region_code, 4), '00'),
                                                   CONCAT(LEFT(@region_code, 2), '0000'),
                                                   '000000')
                         AND (`p`.`category_code` = @category_code OR `p`.`category_code` IS NULL)
                         AND (`p`.`industry_code` IS NULL)
                         AND (`p`.`effective_from` IS NULL OR `p`.`effective_from` <= @base_date)
                         AND `p`.`effective_until` >= @base_date
                         AND (`p`.`tenant_id` = @tenant_id OR `p`.`tenant_id` IS NULL)) AS `candidates`
                FROM `_s39_seed` `k`) `t`) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_candidate_unique`;

-- 6.4 🔴 param_name == schema 的 label 且 unit == schema 的 unit（分母 13）
SELECT '6.4 名字与单位对齐 schema' AS `段`,
       COUNT(*)                                             AS `rows_checked`,
       SUM(`p`.`param_name` = `sc`.`label`)                 AS `name_matches_label`,
       SUM(`p`.`unit` <=> `sc`.`unit`)                      AS `unit_matches_schema`
  FROM `qlzg_param` `p`
  JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `p`.`param_key`
 WHERE `p`.`deleted` = b'0' AND `p`.`tenant_id` = @tenant_id
   AND `p`.`category_code` = @category_code AND `p`.`region_code` = @region_code;

CREATE TEMPORARY TABLE `_assert_39_name_unit_match` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_name_unit_match`
VALUES (IF((SELECT COUNT(*)
              FROM `qlzg_param` `p`
              JOIN `_s39_schema` `sc` ON `sc`.`param_key` = `p`.`param_key`
             WHERE `p`.`deleted` = b'0' AND `p`.`tenant_id` = @tenant_id
               AND `p`.`category_code` = @category_code AND `p`.`region_code` = @region_code
               AND (`p`.`param_name` <> `sc`.`label` OR NOT (`p`.`unit` <=> `sc`.`unit`))) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_name_unit_match`;

-- 6.5 basis 全部含标记词（分母 13）
SELECT '6.5 basis 标记' AS `段`,
       COUNT(*) AS `rows_checked`,
       SUM(`basis` LIKE CONCAT('%', @basis_marker, '%')) AS `marked`,
       SUM(`basis` IS NULL OR `basis` = '')              AS `blank_basis`
  FROM `qlzg_param`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `category_code` = @category_code AND `region_code` = @region_code;

CREATE TEMPORARY TABLE `_assert_39_basis_all_marked` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_basis_all_marked`
VALUES (IF((SELECT COUNT(*) FROM `qlzg_param`
             WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
               AND `category_code` = @category_code AND `region_code` = @region_code
               AND (`basis` IS NULL OR `basis` = ''
                    OR `basis` NOT LIKE CONCAT('%', @basis_marker, '%'))) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_basis_all_marked`;

-- 6.6 🔴 source_type 全 EXPERT_GUIDE 且 can_be_block_rule 全 0（分母 13）
--     这两列必须一起看：canBeBlockRule() 就是 `this != EXPERT_GUIDE`，
--     两者分叉的话，一个 EXPERT_GUIDE 参数会被当成可作阻断规则的依据，
--     而 R36 那一族规则读的正是 source_type。
SELECT '6.6 来源与阻断能力' AS `段`,
       COUNT(*)                                  AS `rows_checked`,
       SUM(`source_type` = @source_type)         AS `expert_guide`,
       SUM(`can_be_block_rule` = 0)              AS `cannot_be_block_rule`,
       SUM(`status` = 1)                         AS `enabled`,
       SUM(`industry_code` IS NULL)              AS `industry_null`,
       SUM(`region_code` REGEXP '^[0-9]{6}$')    AS `region_code_6_digits`
  FROM `qlzg_param`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `category_code` = @category_code AND `region_code` = @region_code;

CREATE TEMPORARY TABLE `_assert_39_derived_columns` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_derived_columns`
VALUES (IF((SELECT COUNT(*) FROM `qlzg_param`
             WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
               AND `category_code` = @category_code AND `region_code` = @region_code
               AND (`source_type` <> @source_type
                    OR `can_be_block_rule` <> IF(@source_type = 'EXPERT_GUIDE', 0, 1)
                    OR `status` <> 1
                    OR `industry_code` IS NOT NULL
                    OR NOT `region_code` REGEXP '^[0-9]{6}$'
                    OR `published_by` <> @published_by
                    OR `version_no` <> @version_no
                    OR `effective_from` <> @effective_from
                    OR `effective_until` <> @effective_until)) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_derived_columns`;

-- 6.7 🔴 R36 的判据重演：命中行里 EXPERT_GUIDE 的行数 == 命中行数
--     allFromExpertGuide = items.size() - missCount > 0
--                          && expertGuideCount == items.size() - missCount
--     🔴 分母是【命中数】不是 14：benchmark_version 是 miss（见「二、①」），
--        所以命中数是 13。13 == 13 ⇒ R36（WARN）会响，这正是计划 D-3 要的。
SELECT '6.7 R36 判据' AS `段`,
       14                                                          AS `param_scope_items_declared`,
       COUNT(*)                                                    AS `hits`,
       14 - COUNT(*)                                               AS `misses`,
       SUM(`p`.`source_type` = 'EXPERT_GUIDE')                     AS `hits_from_expert_guide`,
       IF(SUM(`p`.`source_type` = 'EXPERT_GUIDE') = COUNT(*), 'WARN 会响', '不响') AS `r36`
  FROM `_s39_schema` `sc`
  LEFT JOIN `qlzg_param` `p`
         ON `p`.`param_key` = `sc`.`param_key`
        AND `p`.`deleted` = b'0' AND `p`.`status` = 1
        AND `p`.`tenant_id` = @tenant_id
        AND `p`.`category_code` = @category_code
        AND `p`.`region_code` = @region_code
        AND (`p`.`effective_from` IS NULL OR `p`.`effective_from` <= @base_date)
        AND `p`.`effective_until` >= @base_date
 WHERE `p`.`id` IS NOT NULL;

-- 🔴 两条一起钉，缺一不可：只钉「没有非 EXPERT_GUIDE 的命中行」的话，
--    「一行都没命中」也满足它（0 == 0）—— 而那正是本脚本要修的那个原始缺陷。
--    只钉「命中 13 行」的话，把 5 个 adj_* 标成 GOVERNMENT 也能过，而 R36
--    从此不再响（计划 D-3 要它响）。
-- 🔴 两条写在【一行】里（COUNT 与 SUM 并排），不是两行 INSERT ... VALUES：
--    两行都要读 `_s39_schema`，而 MySQL 不允许一条语句里两次引用同一个
--    TEMPORARY 表（ERROR 1137 Can't reopen table）。分母 `COUNT(*) = 13`
--    仍在，「一行都没命中」时它是 0 ≠ 13 ⇒ 照样红。
CREATE TEMPORARY TABLE `_assert_39_r36_fires` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_r36_fires`
SELECT IF(COUNT(*) = 13 AND SUM(`p`.`source_type` = 'EXPERT_GUIDE') = 13, 1, NULL)
  FROM `_s39_schema` `sc`
  JOIN `qlzg_param` `p` ON `p`.`param_key` = `sc`.`param_key`
 WHERE `p`.`deleted` = b'0' AND `p`.`status` = 1
   AND `p`.`tenant_id` = @tenant_id
   AND `p`.`category_code` = @category_code AND `p`.`region_code` = @region_code
   AND (`p`.`effective_from` IS NULL OR `p`.`effective_from` <= @base_date)
   AND `p`.`effective_until` >= @base_date;
DROP TEMPORARY TABLE `_assert_39_r36_fires`;

-- 6.8 🔴 辖区阶梯逐级重推（QlzgParamLookup#regionLadder）
--     ladder('510117') = [510117, 510100, 510000, 000000]
--     期望：只有第 1 级有行，后三级对本脚本那 13 个键【一行都没有】。
--     🔴 000000 那一级今天确实有 3 行存量冒烟参数（operating_expense_ratio /
--        economic_life / condition_rate_method），它们全靠 effective_from =
--        2026-01-01 > 2024-10-29 落空。所以这一张表把【带日期谓词】与
--        【不带日期谓词】两列都列出来 —— 若哪天有人把那 3 行的 effective_from
--        改早，`alive_after_date_filter` 会变成 3，6.3 立刻红，而这张表
--        能一眼指出是哪一级、哪几行。
--     🔴 写成 LEFT JOIN + 条件聚合，不是两个相关子查询：两个子查询各带一次
--        `IN (SELECT param_key FROM _s39_seed)`，而 MySQL 不允许一条语句里两次
--        引用同一个 TEMPORARY 表（ERROR 1137 Can't reopen table）。
--     🔴 于是 `rows_any_date` 必须写 `COUNT(p.id)` 而不是 `COUNT(*)` —— LEFT JOIN
--        对没有匹配的那一级会产出一行全 NULL，`COUNT(*)` 会把它数成 1，
--        「这一级一行都没有」这件事就读不出来了（而它正是本表要证明的）。
SELECT '6.8 辖区阶梯' AS `段`, `lvl`.`n` AS `级别`, `lvl`.`code` AS `region_code`,
       COUNT(`p`.`id`) AS `rows_any_date`,
       COALESCE(SUM(`p`.`id` IS NOT NULL
                    AND (`p`.`effective_from` IS NULL OR `p`.`effective_from` <= @base_date)
                    AND `p`.`effective_until` >= @base_date), 0) AS `alive_after_date_filter`
  FROM (SELECT 1 AS `n`, @region_code AS `code`
        UNION ALL SELECT 2, CONCAT(LEFT(@region_code, 4), '00')
        UNION ALL SELECT 3, CONCAT(LEFT(@region_code, 2), '0000')
        UNION ALL SELECT 4, '000000') `lvl`
  LEFT JOIN `qlzg_param` `p`
         ON `p`.`region_code` = `lvl`.`code`
        AND `p`.`deleted` = b'0' AND `p`.`status` = 1
        AND `p`.`tenant_id` = @tenant_id
        AND (`p`.`category_code` = @category_code OR `p`.`category_code` IS NULL)
        AND `p`.`param_key` IN (SELECT `param_key` FROM `_s39_seed`)
 GROUP BY `lvl`.`n`, `lvl`.`code`
 ORDER BY `lvl`.`n`;

-- 6.9 🔴 存量 11 行冒烟参数【逐行】给出它落空的那一支谓词。
--     这张表是「为什么不动它们」的证据：全部 99 行 qlzg_param_snapshot 都引用
--     id 1..11，删掉它们等于让一批已归档快照指向不存在的参数。
SELECT '6.9 存量冒烟参数为什么不会干扰' AS `段`,
       `p`.`id`, `p`.`param_key`, `p`.`region_code`, `p`.`effective_from`,
       IF(`p`.`region_code` NOT IN (@region_code,
                                    CONCAT(LEFT(@region_code, 4), '00'),
                                    CONCAT(LEFT(@region_code, 2), '0000'),
                                    '000000'), '辖区不在阶梯内',
          IF(`p`.`effective_from` > @base_date, 'effective_from 晚于价值时点',
             IF(`p`.`effective_until` < @base_date, 'effective_until 早于价值时点',
                '🔴 会命中 —— 6.3 应该已经红了'))) AS `落空在哪一支`,
       (SELECT COUNT(*) FROM `qlzg_param_snapshot` `sn`
         WHERE `sn`.`param_id` = `p`.`id` AND `sn`.`deleted` = b'0') AS `被快照引用次数`
  FROM `qlzg_param` `p`
 WHERE `p`.`deleted` = b'0'
   AND `p`.`id` NOT IN (SELECT `id` FROM `qlzg_param`
                         WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
                           AND `category_code` = @category_code
                           AND `region_code` = @region_code)
 ORDER BY `p`.`id`;

-- 6.10 🔴 adj_location / adj_physical 的算术复核（纯算术，不依赖脚本 41）
--      这两个值是三个案例逐项修正后系数的【算术平均，scale 4 HALF_UP】，
--      与 A-5 里聚合器冻结时算出的 frozen_value_num 是同一个口径 ⇒
--      确认页上评估师看到的数与冻结后快照里的数【逐位相同】，
--      那个「代表值」不是一句空话。
--      🔴 脚本 41 落地之后，这一条才有【跨脚本】的可验证形式（拿真的 53 行
--         因素明细重算一遍）；这里只钉住本脚本自己写下的那两个数的来历。
--      🔴 「实为」两列用 SUM(CASE …) 从一次扫描里取，不是两个标量子查询：
--         子查询写法会让 `_s39_seed` 在这条语句里出现两次，而 MySQL 不允许
--         （ERROR 1137 Can't reopen table）。
SELECT '6.10 代表值算术' AS `段`,
       CAST(ROUND((CAST(ROUND(100/103, 4) AS DECIMAL(24,8))
                 + CAST(ROUND(100/101, 4) AS DECIMAL(24,8))
                 + CAST(ROUND(100/98,  4) AS DECIMAL(24,8))) / 3, 4) AS DECIMAL(24,8)) AS `adj_location_应为`,
       SUM(CASE WHEN `param_key` = 'adj_location' THEN `value_num` END)                 AS `adj_location_实为`,
       CAST(ROUND((CAST(ROUND(100/104, 4) AS DECIMAL(24,8))
                 + CAST(ROUND(100/104, 4) AS DECIMAL(24,8))
                 + CAST(ROUND(100/99,  4) AS DECIMAL(24,8))) / 3, 4) AS DECIMAL(24,8)) AS `adj_physical_应为`,
       SUM(CASE WHEN `param_key` = 'adj_physical' THEN `value_num` END)                 AS `adj_physical_实为`
  FROM `_s39_seed`;

-- 🔴 两个值合在【一行】里判（SUM(...) = 2），不是两行 INSERT ... VALUES：
--    两行都要读 `_s39_seed`（ERROR 1137）。分母 `2` 是可见的 —— 只对一个键
--    时 SUM 是 1、一个都不对时是 0，两种都 ≠ 2 ⇒ 红。
CREATE TEMPORARY TABLE `_assert_39_representative_values` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_representative_values`
SELECT IF(SUM(CASE WHEN `param_key` = 'adj_location'
                    AND `value_num` = ROUND((ROUND(100/103, 4) + ROUND(100/101, 4)
                                            + ROUND(100/98, 4)) / 3, 4) THEN 1
                   WHEN `param_key` = 'adj_physical'
                    AND `value_num` = ROUND((ROUND(100/104, 4) + ROUND(100/104, 4)
                                            + ROUND(100/99, 4)) / 3, 4) THEN 1
                   ELSE 0 END) = 2, 1, NULL)
  FROM `_s39_seed`;
DROP TEMPORARY TABLE `_assert_39_representative_values`;

-- 6.11 🔴 另外三个 adj_* 必须是 1.00000000（对应组的每一项都是 100 ⇒ C=100 ⇒ 100/100=1）
SELECT '6.11 恒等系数' AS `段`,
       COUNT(*)                    AS `rows_checked`,
       SUM(`value_num` = 1)        AS `equal_one`,
       3                           AS `expected`
  FROM `_s39_seed`
 WHERE `param_key` IN ('adj_transaction', 'adj_market_time', 'adj_equity');

CREATE TEMPORARY TABLE `_assert_39_identity_coefficients` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_39_identity_coefficients`
VALUES (IF((SELECT COUNT(*) FROM `_s39_seed`
             WHERE `param_key` IN ('adj_transaction', 'adj_market_time', 'adj_equity')
               AND `value_num` <> 1) = 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_39_identity_coefficients`;

-- 6.12 本脚本【没有】改 param_schema（项数与 schema_version 都要与跑前一致）
SELECT '6.12 没碰品类' AS `段`,
       JSON_LENGTH(`param_schema`)                                        AS `param_items`,
       JSON_UNQUOTE(JSON_EXTRACT(`section_schema`, '$.schema_version'))    AS `schema_version`
  FROM `qlzg_category` WHERE `id` = @category_id;

COMMIT;

-- ============================================================================
-- 九、13 个值的逐项推导（🔴 每一个都能拿笔复核，不是「看着差不多」）
-- ----------------------------------------------------------------------------
-- 【5 个 adj_*】来自参照件 C:\tmp\xlsx_dump.txt 的住宅比较法 sheet 与
-- C:\tmp\tech.txt 的五张因素调整表。类别合计 C_k 与系数 100/C_k：
--   交易情况：1 项，三案例均 100 ⇒ C = 100 ⇒ 1.0000
--   市场状况：2 项，三案例均 100 ⇒ C = 100 ⇒ 1.0000
--   权益状况：10 项，三案例均 100 ⇒ C = 100 ⇒ 1.0000
--   区位状况：15 项，其中临街状况 / 朝向 / 楼层三项有偏离
--             实例一 +2 / 0 / +1 = +3 ⇒ C = 103 ⇒ 100/103 = 0.9709
--             实例二 +2 / 0 / −1 = +1 ⇒ C = 101 ⇒ 100/101 = 0.9901
--             实例三  0 / −2 / 0 = −2 ⇒ C =  98 ⇒ 100/98  = 1.0204
--             代表值 = (0.9709 + 0.9901 + 1.0204) / 3 = 2.9814 / 3 = 0.99380000
--   实物状况：25 项，其中窗临景观 / 室内装修两项有偏离
--             实例一 +2 / +2 = +4 ⇒ C = 104 ⇒ 100/104 = 0.9615
--             实例二 +2 / +2 = +4 ⇒ C = 104 ⇒ 100/104 = 0.9615
--             实例三  0 / −1 = −1 ⇒ C =  99 ⇒ 100/99  = 1.0101
--             代表值 = (0.9615 + 0.9615 + 1.0101) / 3 = 2.9331 / 3 = 0.97770000
-- 🔴 与计划钉住的连乘积交叉验证（三个案例各自的总修正系数）：
--   0.9709 × 0.9615 = 0.93352035（实例一）
--   0.9901 × 0.9615 = 0.95198115（实例二）
--   1.0204 × 1.0101 = 1.03070604（实例三）
--   ⇒ 与 QlzgValuationMethodArithmeticTest 里那三个逐位基准【逐字相同】，
--     所以本脚本种的代表值与阶段 1 已验证过的算式是同一套数字，不是另一套。
-- 🔴 两个平均都在 4 位上【精确】（2.9814/3 = 0.99380、2.9331/3 = 0.97770），
--   没有舍入歧义；且「先各自舍入到 4 位再平均」与「先平均再舍入」给出
--   同一个结果（未舍入的均值分别是 0.993793653 与 0.977725978）⇒ 聚合器
--   内部用哪一种顺序都不影响这两个数，这一点在阶段 6 对照时不会再翻出来。
-- 🔴 A-5 的翻转（预告，不是本脚本的事）：冻结时 freezeOne 会把这 5 个键的
--   快照 source_type 改写成 FACTOR_DERIVED、frozen_value_json 按【sort】作键
--   存三个逐案系数、frozen_value_num 存上面那两个代表值 ⇒ 快照里的
--   num 与本脚本种的 num 逐位相同，而 source_type 不同。
--
-- 【economic_life = 60】🔴 有参照件依据，不是随手编的：测算表的年限修正
--   辅助块里 F120 = 1/60，即经济耐用年限取 60 年（F119 = F117/F118、
--   F122 = 案例建成年 − 对象建成年、F124 = 100 + F123*100）。
--   ⇒ 这个数字与本次比较法「建成时间」那一项的修正口径一致；
--     脚本 41 写那 3 行系数时用的就是同一个 60。
--   存量冒烟行 id5 写的是 50（region 000000、effective_from 2026-01-01），
--   与本行不冲突（6.3 已证两者不同时命中）。
--
-- 【condition_rate_method = 'YEAR'】🔴 参照件用【年限法】算成新率
--   （F119 = F117/F118 那一支），所以取 YEAR 而不是 OBSERVE / RESTORATION_COST。
--   schema 的 options 是 ["YEAR","OBSERVE","RESTORATION_COST"]，
--   default_strategy 是 PROMPT_USER ⇒ 不种这一项的话确认页会要求评估师选，
--   而本演示项目的资料里没有观测打分样本。断言 3.6 钉住 YEAR ∈ options。
--   🔴 存量冒烟行 id6 的 value_str 也是 'YEAR'，但 source_type 是
--     ORG_INTERNAL；本行标 EXPERT_GUIDE（见「四、①」的张力与处置）。
--
-- 【replacement_cost = 3400 元/㎡】本次评估【不采用】成本法与假设开发法
--   （tech.txt:473-491 的适用性表：成本法「不适用/不适用」、假设开发法两列
--   都「不适用」），所以这个值不会进本次测算结果；种它只是为了让确认页
--   14 项里不多一处 miss。🔴 刻意【不】照抄存量冒烟行 id4 的 4500 ——
--   4500 对应的是另一个辖区（330106）与另一个时点（2026），而本演示标的
--   是 2010 年建成的郫都区高层住宅。存量行 id4 的 param_name 写的是
--   「重置成本」而 schema 的 label 是「建筑物重置单价」，本脚本按 label 抄。
--
-- 【capitalization_rate 0.045 / vacancy_rate 0.05 / operating_expense_ratio 0.25】
--   同上，本次不采用收益法（适用性表：收益法「适用/【不适用】」）。
--   🔴 三个都是 unit='%' ⇒ 一律存小数（0.045 表示 4.5%），断言 3.7 钉住。
--   🔴 range 也照 schema 核过：capitalization_rate [0.01, 0.30]、
--     vacancy_rate [0, 1]、operating_expense_ratio [0, 1]，三个值都在内。
--   operating_expense_ratio 与存量冒烟行 id3 同值（0.25），但 id3 在
--   region 000000、effective_from 2026-01-01，不与本行同时命中。
--
-- 【development_tax_fee_rate 0.065 / development_profit_rate 0.18】
--   同上，本次不采用假设开发法。range 分别是 [0, 0.5] 与 [0, 1]，都在内。
--
-- 【benchmark_version —— 刻意不种】见「二、①」：参照件全文没有「基准地价」，
--   编一个版本号等于凭空造一条「本次评估用了基准地价」的假依据。
--   确认页上它会显示成 miss + 标红，那是正确的呈现，且 miss 不拦闸。
-- ============================================================================
