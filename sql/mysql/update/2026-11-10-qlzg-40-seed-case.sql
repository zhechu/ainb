-- =============================================================================
-- 脚本 40：qlzg_case 三条可比实例种子（启凌智估演示项目 PJ202410290001）
--
-- 归属：计划 faint-gulf-carp 阶段 4 / D-4（`CALCULATION_CASE_UNUSABLE` 与 R48）
--
-- 前置依赖（🔴 顺序硬约束，跑错序的后果写在每条后面）：
--   ① 脚本 38 —— 要读它建的 qlzg_project（取 tenant_id / base_date）、
--      qlzg_subject（取 attrs 里的六个硬过滤与打分事实）、
--      system_users 的 qlzgapp01（取 entered_by）。
--      没跑 38 的话本脚本的断言 1.1 会以 ERROR 1048 中止，整段回滚。
--   ② 脚本 45 —— 要往它加的 8 个描述列里写值。
--      没跑 45 的话 INSERT 报 ERROR 1054 Unknown column（这一条是**响的**，
--      所以不如①危险，但同样跑不下去）。
--   ③ 脚本 46 / 47 / 48 与本脚本无关（它们只改 qlzg_category 的两份 JSON）。
--
-- 执行序：35 → 36 → 37 → 44 → 45 → 46 → 47 → 48 → 38 → 39 → **40** → 41 → 42 → 43
--
-- 跑法（🔴 一律带 --default-character-set=utf8mb4）：
--   mysql -h127.0.0.1 -P3306 -uroot -p --default-character-set=utf8mb4 \
--         ainb-professional-init < sql/mysql/update/2026-11-10-qlzg-40-seed-case.sql
--   本机 Windows 的 mysql 客户端不带这个参数时默认送的是 **gbk**：中文整个变 mojibake，
--   且一条 50 字符的 varchar INSERT 会因为 gbk→utf8mb4 转换后变长而报 ERROR 1406。
--
-- 🔴 本脚本【不】建 qlzg_case_source 行（计划 F 表那一格写的是「qlzg_case_source + qlzg_case×3」，
--    已被下面「五、」推翻）。理由四条，逐条都读到过代码：
--    ① 参照件 tech.txt:556「信息来源」那一行三格都是**中介处调查** —— 那是评估师自己去
--       中介门店问来的，不是从某个数据接口拉来的。`QlzgCaseSourceTypeEnum` 里对应的是 MANUAL。
--    ② `QlzgCaseServiceImpl#resolveSourceId` 的 javadoc 明说：给一条 MANUAL 案例挂一个来源
--       等于「伪造了一个来源」。
--    ③ DDL 里 qlzg_case.source_id 可空，`confidence` 的注释写明 MANUAL 时为 NULL。
--    ④ 存量那 3 行 SMOKE_SRC_01..03 是 status=0 停用的冒烟残留，而 uk_source_code 是
--       **全局唯一、不含 tenant_id** —— 复用它会被唯一键拦下（这一条是响的）。
--
-- 🔴 本脚本【不】改 qlzg_category 的任何一列（case_recall_layers / case_score_weights
--    都原样读、不写）。三、与 六、 里那几处「JSON 与 SQL 不一致」「打分项恒成立」
--    都是**登记不修**，见各自小节。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 一、这份种子要证明什么
--
--    D-4 那一格写的是「qlzg_case 存量 10 行」—— 而那 10 行对本项目**一条都用不上**：
--    它们全是 city_code=330100（杭州）、community_name='文三路走查小区'、
--    transaction_date 在 2026 年，而演示标的是成都郫都区、基准日 2024-10-29。
--    召回的第一层硬过滤（city_code）就把它们全挡在外面，面板恒显示「召回 0 条」，
--    处置落到 NONE（`QlzgRecallDispositionEnum.ofCount(0)`）⇒ 比较法不可用 ⇒
--    R48（BLOCK）命中 ⇒ 报告定不了稿。
--
--    所以本脚本要证明的**不是**「插进去了三行」，而是：
--      (a) 这三行**能通过全部三层 SQL 硬过滤**（case_kind / city_code / purpose / right_type）；
--      (b) 这三行**能命中全部六层召回**（后三层是 Java 侧的软降权，不命中只是掉分）；
--      (c) 这三行**互不相同、且与存量 10 行的 fingerprint 都不撞**
--          （uk_tenant_fingerprint 会拦，那是响的；但 dedupByFingerprint 会静默合并）；
--      (d) 这三行的**得分足以排进前三**，且分差不至于让评估师怀疑系统坏了；
--      (e) 这三行**不会自己触发任何一条 BLOCK 规则** —— 而 R31 会照实 BLOCK，
--          那是要的（见「四、」）。
--
--    (a)–(c) 是**硬断言**（假则 ERROR 1048 中止、事务回滚）。
--    (d) 是**信息性**查询（见自检 6.10 与它的告警注释）。
--    (e) 里 R31 那一条是**信息性告知**（自检 6.11），因为它的解除在阶段 6。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 二、为什么是这三行、每个值从哪来
--
--    数值全部逐字来自参照件 C:\tmp\tech.txt:505-556 那张「比较实例主要情况表」，
--    楼盘名与地址按计划 F 的铁律**虚构化**（参照件的真名是「四季豪廷 / 龙腾二路27号」，
--    与脚本 38 的标的同小区，这里换成标的所在的「锦澜雅苑 / 云溪路18号」）。
--
--    🔴 三条实例与标的**同一个小区**，这不是偷懒，是参照件的形状：
--    tech.txt 那张表的「地址」三格逐字相同。于是 SAME_COMMUNITY(+40) 三条全拿，
--    DISTANCE(+15) 三条全拿（同一小区内 40–60 米）。
--
--      实例 | 成交日期   | 建筑面积 | 成交总价（元） | 成交单价 | 楼层 | 朝向 | 装修
--      -----+-----------+---------+---------------+---------+------+------+------
--       A   | 2024-03-25 | 137.68  | 1500023.60    | 10895   | 23/28| 西南 | 精装修
--       B   | 2024-04-16 | 123.18  | 1180064.40    |  9580   |  9/28| 西南 | 精装修
--       C   | 2024-03-09 | 122.75  | 1220012.25    |  9939   | 17/28| 东北 | 清水
--
--    🔴 成交总价是**照单价反推**的，不是照参照件的显示值抄的。参照件那张表印的是
--    取整后的 1500024 / 1180064 / 1220012（元），而 xlsx_dump.txt 里存的是带小数的
--    1500023.60 / 1180064.40 / 1220012.25。取后者，因为：
--      ① `resolveUnitPrice` 用 `transactionPrice.divide(buildingArea, 2, HALF_UP)` 算单价，
--         取 xlsx 的值三个单价**恰好整除**（137.68×10895 = 1500023.60，逐位可笔算复核），
--         于是库里那一列与参照件印的那个数**逐字相同**；取表上的取整值则每个都差几毛，
--         评估师对着参照件核会以为我们算错了。
--      ② CASE_UNIT_PRICE_INCONSISTENT 的容差是 5%，两个值都过，所以这一条不是决定性的，
--         决定性的是①。
--
--    ⚠️ 楼层那一列参照件**只给了所在层**（23 / 9 / 17），没有给总层数。
--    这里补的 /28 取自标的（脚本 38 的 attrs.total_floor = 28）—— 同一栋楼。
--    这是一处**必要的偏离**：`QlzgCaseRecallFacts.parseFloorBand` 的正则是
--    `^\s*(\d{1,3})\s*/\s*(\d{1,3})\s*$`，只认「层/总层」这一种写法，
--    写 "23" 会得到 null ⇒ SAME_FLOOR_BAND 恒不命中。
--    计划 F 表那一格写的「floor_info 形如 12/33」正是这个形状。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 三、六层召回与 12 项打分：逐层核过，并登记三处「声明与实现不一致」
--
--    🔴 前三层（硬）在 SQL 里做：`QlzgCaseMapper.selectRecallCandidates:219-223` 的 WHERE 是
--         case_kind = ? AND city_code = ? AND purpose = ? AND right_type = ?
--       四个值来自 `QlzgCaseRecallServiceImpl.recallPreview:150-155`，取的是
--       **标的 attrs** 的 city_code / usage / right_type（🔴 事实键 usage ↔ 列名 purpose）。
--       所以本脚本把这三个值**从标的行读出来**再写进案例，不重打一遍 ——
--       重打一遍的话，脚本 38 改一个值，这里就静默失配、召回 0 条、全程 200 无异常。
--
--    🔴 **登记不修之一：case_recall_layers 的 JSON 与 SQL 不一致。**
--       库里那 6 行声明第 1 层是 `district_code` EQ，而 `selectRecallCandidates` 过滤的是
--       `city_code`。`QlzgCaseMapper` 的 javadoc :69-78 已经写明这是**刻意的**
--       （「若区县也硬过滤，则『辖区相同 +20』对所有候选恒成立，一个恒成立的打分项等于没有这一项」），
--       但 JSON 那一侧没跟着改。⇒ **两个都得填对**：city_code 决定能不能被召回，
--       district_code 决定 SAME_DISTRICT 那 20 分。本脚本两个都填。
--
--    🔴 **登记不修之二：`layerHit` 的 EQ 分支不比值，于是「第 1 层命中」是一个恒真项。**
--       `QlzgCaseScorer.layerHit:465` 是
--         case EQ -> StringUtils.hasText(field) && subject.text(field) != null;
--       注释写「前三层的过滤已经在 SQL 里做过了，所以『标的填了这一项』就等于命中」——
--       那句话对第 2、3 层成立（usage / right_type 确实被 SQL 过滤了），
--       🔴 **对第 1 层不成立**：district_code 恰恰**没有**被 SQL 过滤（见上一条）。
--       于是一条**别的区县**的案例在召回面板上照样显示「命中层 1」，
--       而它的 SAME_DISTRICT 打分**正确地**是 0 —— 面板上的层命中清单与分数互相矛盾。
--       失效方向是**界面说谎**，不是数字算错，且不影响本脚本（三条都填 510117，真的同区）。
--       ⚠️ 修它要动 `layerHit` 的契约（EQ 得开始比 caseFacts 与 subject），
--       那会同时改掉第 2、3 层的行为，属于阶段 4 之外的改动 —— 登记在这里，不在本脚本里修。
--
--    🔴 **登记不修之三：SAME_RIGHT_TYPE(+10) 结构上恒成立。**
--       `right_type` **是** SQL 硬过滤字段之一，所以凡是能被召回的候选，
--       它的 right_type 必然等于标的的 —— 这 10 分对每一条候选都恒拿。
--       这与 district_code 那条论证（QlzgCaseSaveReqVO:104-109）**形状完全相同**，
--       但代码里没有任何一处记下它。⇒ total_max=158 里有 10 分是**没有区分度**的，
--       真正能拉开差距的是 148 分。本脚本不据此调权重（那是品类配置，不是种子数据）。
--
--    后三层（软，Java 侧 `layerHit`）逐层核过，三条都命中：
--      层 4 building_area BETWEEN_RATIO 0.30 → |案例 − 标的| ≤ 137.68 × 0.30 = 41.304
--         A 0.00 ✓ / B 14.50 ✓ / C 14.93 ✓
--         🔴 分母是**标的**的面积（`scoreRatio:322` 的 `base = subject.decimal(field)`），
--            且代码明写「不做除法」（diff ≤ base × limit 与 diff/base ≤ limit 在 base>0 时等价）。
--      层 5 transaction_date GE_MONTHS_BEFORE_BASE 12 → ≥ 2023-10-29
--         A 2024-03-25 ✓ / B 2024-04-16 ✓ / C 2024-03-09 ✓
--      层 6 geo_location ST_DISTANCE_SPHERE 3000 米
--         A ≈ 44 米 ✓ / B ≈ 58 米 ✓ / C ≈ 48 米 ✓（同小区）
--
--    12 项打分（total_max 158）逐项算过，详见自检 6.10 的信息性重算：
--      SAME_COMMUNITY +40 ×3（同小区）
--      SAME_DISTRICT  +20 ×3（510117 逐字相等）
--      DATE_DIFF       +5 ×3（218 / 196 / 234 天，都落在 (180, 365] 档）
--      AREA_DIFF      A +15（差 0）/ B +8 / C +8
--      DISTANCE       +15 ×3（≤1000 米档）
--      SAME_ORIENTATION A +5 / B +5（西南）/ C 0（东北）
--      SAME_DECORATION   0 ×3（标的是「简装」，三条是精装修/精装修/清水）
--      SAME_FLOOR_BAND   A +5（23/28 与 19/28 都是 HIGH）/ B 0（LOW）/ C 0（MID）
--      SAME_RIGHT_TYPE  +10 ×3（🔴 恒成立，见上面第三条）
--      PRICE_RESTORED    0 ×3（real_price_restored 刻意留 NULL，见「七、」）
--      IS_VERIFIED       0 ×3（🔴 is_verified=0，四条引证见下面「四、」）
--      SOURCE_QUALITY    0 ×3（MANUAL 不在 [API, DISCLOSURE] 里）
--      ⇒ **A = 115，B = 103，C = 98**
--
--    🔴 分母不是 158。`QlzgCaseScorer.declaredTotalMax` 的 javadoc 写得明白：
--       「一条人工录入的案例**永远**拿不到 IS_VERIFIED(+10) 与 SOURCE_QUALITY(+8)，
--        所以它的得分率分母不是 total_max」。⇒ MANUAL 案例的结构性上限是 **140**，
--       三条的得分率是 82.1% / 73.6% / 70.0%。
--
--    🔴 楼层段与参照件的口径**不一致，登记不修**：参照件把 23/9/17 层读作
--       「高层/低层/中层」三档时用的是它自己的直觉，而 `floorBand` 的判据是
--       3×所在层 与 总层数、2×总层数 比。9/28 落到 LOW（27 ≤ 28）、17/28 落到 MID（51 ≤ 56）。
--       不修的理由：floor_band 只是一个 **+5** 的排序项，**不进修正系数**
--       （系数在 qlzg_case_adjustment，由脚本 41 种），而三条案例的权数都是 1/3，
--       所以最终那个数与排序无关。为它去改 `floorBand` 的判据，代价是动一个已有测试钉着的算式。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 四、🔴 is_verified = 0（不是计划 F 表写的 1），四条独立的代码引证
--
--    计划 D-4/F 那一格写的是「is_verified=1 + confidence 非空（否则 cases.selectedUntraceableCount
--    命中 R31）」。**两个半句都错**，而且错在不同方向上：
--
--    ① `QlzgCaseServiceImpl.fillEnteredMeta:245-259` —— **两条写路径都硬写 VERIFIED_NO**，
--       且 `is_verified` 在 `stepImmutable` 清单里（updateCase:261-273 会 stripImmutable），
--       也就是**没有任何接口能把它改成已核实**。种一行 is_verified=1 的案例，
--       得到的是一条**界面上永远改不回来**的行。
--    ② `QlzgCaseSaveReqVO` 类注释 :49-54 —— 这一列被明确排除在 VO 之外，理由是
--       「打分表里 is_verified=true 值 10 分，一个能自己勾的 10 分等于给每条手动案例白送 10 分」。
--       用 SQL 直接写 1 就是**绕过那条设计**去白送 30 分。
--    ③ `QlzgCaseDisclosureBuilder` 类注释 :33-38 —— 披露文本末句「未经独立核实」是
--       🔴**刻意写死的，不跟着 is_verified 变**。于是 is_verified=1 的案例，
--       纸上印「未经独立核实」而打分表给它 +10 分「已核实」—— 一份自相矛盾的报告。
--    ④ `QlzgCaseScorer.declaredTotalMax` 的 javadoc —— 「一条人工录入的案例**永远**拿不到
--       IS_VERIFIED(+10) 与 SOURCE_QUALITY(+8)」。写 1 会让这三条案例**超出结构性上限**，
--       而前端正是靠那个上限把「这 18 分是结构性拿不到的」这句话说出来的。
--
--    🔴 而「否则命中 R31」这半句也不成立：`QlzgProvenanceMapper:117-160` 明写
--       R31 **只读 qlzg_provenance，绝不 join qlzg_case** ——
--       「拿 qlzg_case.evidence_file_id 当判据的话，手动录入案例必填佐证材料，
--        于是 R31 恒为真。而一条恒绿的 BLOCK 规则比没有规则更坏」。
--       ⇒ is_verified 与 R31 **毫无关系**。R31 要的是 qlzg_provenance 里一条
--       source_type='CASE'、绑在**这份报告**上、且 origin_url 或 snapshot_file_id
--       至少一个非空的行 —— 那由阶段 6 走真实接口产生，不由种子伪造。
--
--    ⇒ confidence 同理留 NULL（DDL 注释：MANUAL 时为 NULL）。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 五、evidence_file_id / evidence_kind 都留 NULL，并附两条运维后果
--
--    🔴 **不指向那个 560 字节的冒烟 PDF。** 本地存储配置 29 的 basePath 是
--    C:/Users/ling-/AppData/Local/Temp/qlzg-files，里面确实躺着走查用的小文件 ——
--    而指过去正是 R31 存在要防的那种**悬空指针**：Temp 目录会被清，清了之后
--    evidence_file_id 指向一行 infra_file 而字节已经没了；更坏的是它会让 R31
--    **静默变绿**（snapshot_file_id 非空 ⇒ 「追得下去」），于是「佐证材料其实不存在」
--    这件事再也没有一处能报。
--    ⚠️ 裸 SQL 也**造不出**一个真文件（脚本 38 的 qlzg_material 是同一个先例：
--       种子只建行、不建字节，字节留给阶段 6 走上传接口）。
--
--    🔴 evidence_kind 也跟着留 NULL。种一个 'AGENT_CERT' 而不给文件，
--    `QlzgCaseDisclosureBuilder.evidenceKindText` 会把它原样印进**交付给客户**的披露段落 ——
--    那是一句**比「未登记」更自信**的假话。「未登记」如实说了「我们没登记」，
--    「估价机构核查证明」则声称有一份并不存在的文件。
--
--    ⚠️ **运维后果之一（响的）**：R31（BLOCK）会命中，报告定不了稿，直到阶段 6
--       上传真佐证并由接口把 evidence_file_id 写进 qlzg_provenance.snapshot_file_id。
--       这是**要的行为**，自检 6.11 会把它打出来，不要把它当种子数据的缺陷去「修」。
--
--    🔴 **运维后果之二（不响，必须写在这里）**：这三行在补上佐证之前**根本无法通过 API 编辑**。
--       `updateCase` → `buildRow` → `resolveEvidenceFileId(reqVO, provenanceRequired)`，
--       而 MANUAL 的 `needsProvenance` 为真 ⇒ evidenceFileId 为 null 就抛
--       CASE_EVIDENCE_REQUIRED。也就是说：**想改这三行的任何一个字段，
--       必须在同一次请求里同时给出 evidenceFileId 与 evidenceKind**。
--       界面报的是「佐证材料必填」，而排查者会以为种子数据坏了。
--       ⇒ 阶段 6 的义务 (a) 不只是「让 R31 过」，它同时是**解锁这三行可编辑**的那一步。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 六、四处刻意偏离参照件（阶段 6 逐节对照时**不要当 BUG 去「修」**）
--
--    ① right_type = '出让'，而参照件 tech.txt:544「土地性质」那一行写的是
--       **国有出让住宅用地**。必须写 '出让'：它是 SQL 硬过滤字段，
--       而标的 attrs.right_type 就是 '出让'（脚本 38），逐字不等则**召回 0 条**。
--       ⚠️ 参照件那一行是「土地性质」，我们这一列是「权利性质」—— 两个不同的登记口径，
--       参照件自己也在别处写「出让」。
--    ② floor_info 带总层数（23/28），参照件只给所在层（23）。理由见「二、」末尾。
--    ③ 楼盘名与地址虚构化（锦澜雅苑 / 云溪路18号 ← 四季豪廷 / 龙腾二路27号）。F 的铁律。
--    ④ entered_at 回溯到 **2024-11-05 10:20:00**，而 create_time / update_time 用 NOW()。
--       🔴 这个不对称是刻意的：`QlzgCaseDisclosureBuilder` 的 MANUAL_TEMPLATE 会把
--       entered_at 按 `yyyy-MM-dd HH:mm` **逐字印在交付给客户的纸上**。
--       报告的出具日期是 2025-01-03（脚本 38 的 @report_date），
--       一份 2025 年 1 月出具的报告里印「录入时间 2026-11-10」是自相矛盾的，
--       而那份纸要归档 30 年。
--       ⚠️ 反过来**不要**把 create_time 也回溯：审计列的语义是「这行什么时候进库的」，
--       而它确实是今天进的。两列语义不同，值不同是正确的。
--       📌 取 2024-11-05 的理由：晚于基准日 2024-10-29（查勘之后录案例是正常的）、
--          早于出具日 2025-01-03。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 七、为什么 real_price_restored / attrs / origin_url 一律留 NULL
--
--    real_price_restored：计划 F 表写「留空（留了会走还原分支，多一个变量）」。
--      🔴 而且留了会**掉 5 分还是加 5 分**这件事本身是个陷阱：PRICE_RESTORED(NOT_NULL) +5，
--      而 `effectiveUnitPrice` 一旦见到它就**改用还原价算单价**（javadoc 明写
--      「刻意不读 row.getUnitPrice()」）。参照件 tech.txt:552「付款方式」三格都是**贷款**、
--      「融资条件」都是**常规融资**、:554「交易税费负担」都是**各自承担** ——
--      也就是这三条**都不需要还原**。填一个还原价等于凭空造一个「非正常交易」，
--      而脚本 41 的交易情况修正系数是 100（不修正），两处会互相矛盾。
--    restore_reason：`resolveRestoreReason` 的口径是「有还原价才需要理由」，跟着留 NULL。
--    attrs：🔴 `QlzgCaseDO:376` 的类注释是本仓最重的禁令之一
--      （「一份没有事实源的 JSON 一旦被规则读，就再也没有人能说清『这个键合法吗』」）。
--      逐案系数在 qlzg_case_adjustment（脚本 41），不在这里。
--    origin_url：MANUAL 案例没有来源 URL。填一个假 URL 会让 R31 **静默变绿**
--      （`origin_url 或 snapshot_file_id 至少一个非空`就是它的全部判据）——
--      与「四、」里拒绝伪造 is_verified 是同一条纪律。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 八、为什么用「标志闸 + INSERT … SELECT … WHERE NOT EXISTS」，不是 UPSERT、不是先删后插
--
--    与脚本 38 / 39 同一条纪律，而在这里比在那两处**更要紧**：
--    🔴 **UPSERT（ON DUPLICATE KEY UPDATE）会静默抹掉评估师后来的修改。**
--       uk_tenant_fingerprint 撞上时，重跑本脚本会把 unit_price / decoration / 那 8 个描述列
--       全部打回种子值 —— 而评估师可能在阶段 6 之后改过它们。
--       表现是「重跑一次演示脚本， somebody 的工作没了」，且**没有任何一处报错**。
--    🔴 **先删后插更坏**：qlzg_case_adjustment.case_id（脚本 41）、
--       qlzg_case_match.case_id、qlzg_provenance 里指向案例的行**都会变成孤儿**，
--       而新行拿到的是**新的自增 id**。
--    ⇒ 判据用 fingerprint（就是那张唯一键的自然键）：已存在就跳过，缺几行补几行。
--       第一次跑插 3 行，重跑插 0 行，半截状态（比如上次只插进去 2 行）补齐到 3 行。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 九、裸 INSERT 绕过了哪些校验（照脚本 39「六、」的形状，逐个列出并各自补一条自检）
--
--    `QlzgCaseServiceImpl` 的写路径上有 9 道校验，本脚本一道都不走：
--      ① fillEnteredMeta 的 CASE_ENTER_CONTEXT_MISSING（没有登录用户）
--         → 自检 6.9 钉 entered_by 非空
--      ② fillEnteredMeta 硬写 is_verified = VERIFIED_NO → 本脚本**照它的值写**，自检 6.9 钉
--      ③ resolveEvidenceFileId 的 CASE_EVIDENCE_REQUIRED → **刻意不满足**，见「五、」
--      ④ normalizeLocation 的 CASE_LOCATION_INVALID（{lng,lat} 形状与 ±180/±90 界限）
--         → 自检 6.13 用 JSON_EXTRACT 钉形状与界限
--      ⑤ resolveUnitPrice 的 CASE_UNIT_PRICE_INCONSISTENT（5% 容差）
--         → 自检 6.4 钉「库里那列 == ROUND(总价/面积, 2)」
--      ⑥ countByFingerprint 的查重（CASE_DUPLICATE）→ 自检 6.3 钉与存量不撞
--      ⑦ stripImmutable（updateCase 才有，insert 不涉及）
--      ⑧ 品类 case_kind 的存在性 → 断言 1.2
--      ⑨ stepImmutable 那一整套（同⑦）
--
--    🔴 结论：本脚本的每一条自检都是**在补一道被绕过的校验**，不是装饰。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 十、写法上的硬约束（照脚本 39「七、」，逐条都在前面几个脚本上栽过）
--
--    ① `SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci` 必须写。
--       qlzg_* 全是 utf8mb4_unicode_ci，而 system_users / system_role 是 utf8mb4_0900_ai_ci，
--       跨表比对不写 COLLATE 就报 ERROR 1267。本脚本要 join system_users（取 entered_by）。
--    ② **一条语句里，同一个 TEMPORARY 表最多出现一次**（ERROR 1137 Can't reopen table）。
--       所以：断言一律**折成一行**（分母写进谓词里，如 `COUNT(*) = 3 AND SUM(...) = 3`），
--       条件聚合用 `SUM(CASE ...)` 而不是两个标量子查询，
--       计数用 `LEFT JOIN ... GROUP BY` + `COUNT(x.id)` 而不是 `COUNT(*)`。
--    ③ 不含任何 DDL（CREATE TABLE 的是 TEMPORARY 表，不隐式提交），
--       所以整份文件可以被包进一个 `START TRANSACTION ... ROLLBACK` 做 dry-run。
--       ⚠️ 嵌套的 START TRANSACTION 会**隐式提交**，拼装 dry-run 链时要把本脚本的
--          事务括号剥掉（脚本 39 的拼装器就是这么做的）。
--    ④ 不写显式主键 id。qlzg_case 的自增计数器已经被存量 10 行推到 11，
--       钉 id 会与将来的真实录入撞。
--       ⚠️ InnoDB 的 AUTO_INCREMENT **回滚时不会退回去** —— dry-run 跑完之后
--          qlzg_case 的计数器会永久前移 3。这是无害的，但**别把「id 没变」读成「什么都没发生」**。
--    ⑤ 软删一律写 b'0'，绝不写 0、绝不留 NULL。
--       （风险表 #20：qlzg_template id=1/2 的 deleted 就是 NULL，
--        MP 的 `deleted = 0` 匹配不到 NULL，那两行对一切查询不可见却占着主键。）
--    ⑥ 🔴 COMMENT 里不要用 emoji。information_schema.COLUMNS.COLUMN_COMMENT 是 utf8mb3，
--       4 字节字符**存不进去**（ERROR 3854），与客户端字符集无关且不可修。
--       本脚本不建表，所以这条只约束「别往 remark 里塞 emoji」——
--       remark 是**数据**列（varchar 是 utf8mb4），塞得进去，但它会上纸，所以也不塞。
--    ⑦ 每一条「期望 0 行」的检查都配一条**信息性**查询报出分母。
--       「扫不到东西」与「扫到了但都合规」都表现为 0 行，
--       而一个**看不出自己有没有在工作**的守卫，会被下一个人直接删掉（风险表 #35）。
-- -----------------------------------------------------------------------------

SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;

START TRANSACTION;

-- =============================================================================
-- 0. 跑前状态（信息性，不做判断）
-- =============================================================================
SELECT
    (SELECT COUNT(*) FROM `qlzg_case` WHERE `deleted` = b'0')                            AS `案例_存量`,
    (SELECT COUNT(*) FROM `qlzg_case` WHERE `deleted` = b'0' AND `tenant_id` = 1)        AS `案例_租户1`,
    (SELECT COUNT(*) FROM `qlzg_case_source` WHERE `deleted` = b'0')                     AS `案例来源_存量`,
    (SELECT COUNT(*) FROM `qlzg_project` WHERE `project_no` = 'PJ202410290001'
                                            AND `deleted` = b'0')                        AS `演示项目_在否`;

-- =============================================================================
-- 0b. 变量块：全部从脚本 38 建的行里【读】出来，一个都不重打
--
--     🔴 这是本脚本最重要的一段。重打一遍的话，脚本 38 改任何一个值，
--        这里就静默失配 —— 召回 0 条、面板显示「没有可比案例」、
--        而报错指向 R48 与处置档位，**没有一处指向「种子数据与标的不一致」**。
-- =============================================================================
SET @project_no = 'PJ202410290001';

SELECT `p`.`tenant_id`, `p`.`category_code`, `p`.`base_date`, `p`.`id`
  INTO @tenant_id, @category_code, @base_date, @project_id
  FROM `qlzg_project` `p`
 WHERE `p`.`project_no` = @project_no
   AND `p`.`deleted` = b'0'
 ORDER BY `p`.`id` LIMIT 1;

-- 🔴 case_kind 从品类读，不写死 'REAL_ESTATE_TRANSACTION'：
--    它是 selectRecallCandidates 的**第一个**硬过滤条件，写错了召回恒 0 条。
SET @case_kind = (SELECT `case_kind` FROM `qlzg_category`
                   WHERE `category_code` = @category_code AND `deleted` = b'0'
                   ORDER BY `id` LIMIT 1);

-- 🔴 标的 attrs 里的六个事实：四个决定「能不能被召回 / 拿不拿 20 分」，
--    两个（面积、经纬度）决定后三层软降权与 AREA_DIFF / DISTANCE 两项打分。
SELECT
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.community_name')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.city_code')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.district_code')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.usage')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.right_type')),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.building_area') AS DECIMAL(12,2)),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.orientation')),
    JSON_UNQUOTE(JSON_EXTRACT(`s`.`attrs`, '$.decoration')),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.floor_no') AS SIGNED),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.total_floor') AS SIGNED),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.geo_location.lng') AS DECIMAL(10,6)),
    CAST(JSON_EXTRACT(`s`.`attrs`, '$.geo_location.lat') AS DECIMAL(10,6))
  INTO @community_name, @city_code, @district_code, @purpose, @right_type,
       @subject_area, @subject_orientation, @subject_decoration,
       @subject_floor_no, @subject_total_floor, @subject_lng, @subject_lat
  FROM `qlzg_subject` `s`
 WHERE `s`.`project_id` = @project_id
   AND `s`.`deleted` = b'0'
 ORDER BY `s`.`id` LIMIT 1;

-- 🔴 录入人 = 注册估价师沈知远（脚本 38 建的 qlzgapp01），按用户名读、不写死 id。
--    R47 会**逐字引用** entered_by 与 entered_at（`QlzgCaseDisclosureBuilder` 的
--    MANUAL_TEMPLATE），所以这两列不是审计噪声，它们会上纸。
SET @entered_by = (SELECT `id` FROM `system_users`
                    WHERE `username` = 'qlzgapp01' AND `deleted` = b'0'
                    ORDER BY `id` LIMIT 1);

-- 🔴 回溯到 2024，理由见「六、④」。
SET @entered_at = '2024-11-05 10:20:00';

-- 三条案例共用的常量（参照件 tech.txt 那张表里三格逐字相同的行）
SET @address            = '云溪路18号';
SET @house_layout       = '3室2厅1厨2卫';
SET @building_type      = '住宅';
SET @ownership_cond     = '完全产权，权属明确';
SET @transaction_mode   = '中介处协商买卖';
SET @payment_mode       = '贷款';
SET @financing_cond     = '常规融资';
SET @tax_burden         = '各自承担';
SET @transaction_purpose = '无急买急卖情况';
SET @built_year         = 2010;
SET @structure          = '钢混';
SET @source_type        = 'MANUAL';
-- 🔴 「信息来源：中介处调查」在 qlzg_case 里**没有专门的列**（source_type 是枚举，
--    装不下这句中文）。放 remark：它是自由文本、且会出现在案例详情里，
--    是本仓唯一一个不撒谎的落点。
SET @remark             = '信息来源：中介处调查';
SET @actor              = '1';

-- =============================================================================
-- 0c. 读出来的事实（信息性）—— 🔴 这一段是「变量块真的读到东西了吗」的可见分母
-- =============================================================================
SELECT
    @tenant_id          AS `租户`,
    @category_code      AS `品类`,
    @case_kind          AS `案例种类`,
    @base_date          AS `基准日`,
    @community_name     AS `标的_小区`,
    @city_code          AS `标的_市码`,
    @district_code      AS `标的_区码`,
    @purpose            AS `标的_用途`,
    @right_type         AS `标的_权利性质`,
    @subject_area       AS `标的_建筑面积`,
    @subject_orientation AS `标的_朝向`,
    @subject_decoration AS `标的_装修`,
    CONCAT(@subject_floor_no, '/', @subject_total_floor) AS `标的_楼层`,
    CONCAT(@subject_lng, ',', @subject_lat)              AS `标的_经纬度`,
    @entered_by         AS `录入人id`;

-- =============================================================================
-- 1. 前置断言（假则 ERROR 1048 中止，未提交的事务在断连时回滚）
--
--    🔴 每条断言都把**分母**放进谓词里、折成一行插入 ——
--       两行插入 + 两个标量子查询会撞 ERROR 1137。
-- =============================================================================

-- 1.1 脚本 38 跑过（项目 / 品类 / 标的 / 用户四样都读到了）
CREATE TEMPORARY TABLE `_assert_40_script38_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_script38_ran`
VALUES (IF(@project_id IS NOT NULL AND @tenant_id IS NOT NULL AND @base_date IS NOT NULL
           AND @category_code IS NOT NULL AND @entered_by IS NOT NULL
           AND @community_name IS NOT NULL AND @city_code IS NOT NULL
           AND @district_code IS NOT NULL AND @purpose IS NOT NULL
           AND @right_type IS NOT NULL AND @subject_area IS NOT NULL
           AND @subject_orientation IS NOT NULL AND @subject_decoration IS NOT NULL
           AND @subject_floor_no IS NOT NULL AND @subject_total_floor IS NOT NULL
           AND @subject_lng IS NOT NULL AND @subject_lat IS NOT NULL, 1, NULL));
DROP TEMPORARY TABLE `_assert_40_script38_ran`;

-- 1.2 品类声明了 case_kind（selectRecallCandidates 的第一个硬过滤条件；
--     QlzgCaseRecallServiceImpl:143 缺它抛 CASE_RECALL_KIND_REQUIRED）
CREATE TEMPORARY TABLE `_assert_40_case_kind` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_case_kind`
VALUES (IF(@case_kind IS NOT NULL AND CHAR_LENGTH(TRIM(@case_kind)) > 0, 1, NULL));
DROP TEMPORARY TABLE `_assert_40_case_kind`;

-- 1.3 脚本 45 的 8 个描述列都在（缺一个 INSERT 就报 ERROR 1054，
--     但那条报错不会说「你漏跑了 45」，所以这里先说）
CREATE TEMPORARY TABLE `_assert_40_script45_ran` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_script45_ran`
SELECT IF(COUNT(*) = 8, 1, NULL)
  FROM `information_schema`.`COLUMNS`
 WHERE `TABLE_SCHEMA` = DATABASE()
   AND `TABLE_NAME` = 'qlzg_case'
   AND `COLUMN_NAME` IN ('house_layout','building_type','ownership_condition',
                         'transaction_mode','payment_mode','financing_condition',
                         'tax_burden','transaction_purpose');
DROP TEMPORARY TABLE `_assert_40_script45_ran`;

-- 1.4 基准日非空。🔴 `recallPreview:132` 缺它抛 CASE_RECALL_BASE_DATE_REQUIRED，
--     **不回落 now()** —— 所以没有基准日的话这三行永远召不回来。
CREATE TEMPORARY TABLE `_assert_40_base_date` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_base_date`
VALUES (IF(@base_date IS NOT NULL AND @subject_area > 0
           AND @subject_total_floor > 0 AND @subject_floor_no > 0
           AND @subject_floor_no <= @subject_total_floor, 1, NULL));
DROP TEMPORARY TABLE `_assert_40_base_date`;

-- =============================================================================
-- 2. _s40_seed：三条案例的**逐案**部分
--
--    🔴 只放三条**各不相同**的列；三格逐字相同的（户型 / 建筑类型 / 权属情况 /
--       交易方式 / 付款方式 / 融资条件 / 税费负担 / 交易目的 / 建成年代 / 结构 / 地址）
--       一律在第 5 段的 INSERT … SELECT 里当常量写一次。
--       理由：那张表里同一件事写三遍，改的时候只会改到看见的那一处
--       （与 `QlzgRecallDispositionEnum` 的 OK_MIN_COUNT 注释同一条纪律）。
-- =============================================================================
CREATE TEMPORARY TABLE `_s40_seed` (
    `seq`                char(1)        NOT NULL COMMENT '实例A/B/C，只作本脚本内的自然键',
    `transaction_date`   date           NOT NULL,
    `transaction_price`  decimal(18,2)  NOT NULL,
    `building_area`      decimal(12,2)  NOT NULL,
    `floor_info`         varchar(64)    NOT NULL,
    `orientation`        varchar(32)    NOT NULL,
    `decoration`         varchar(32)    NOT NULL,
    `lng`                decimal(10,6)  NOT NULL,
    `lat`                decimal(10,6)  NOT NULL,
    `unit_price`         decimal(12,2)  NULL,
    `fingerprint`        varchar(64)    NULL,
    PRIMARY KEY (`seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s40_seed`
    (`seq`, `transaction_date`, `transaction_price`, `building_area`,
     `floor_info`, `orientation`, `decoration`, `lng`, `lat`)
VALUES
    -- 实例A：tech.txt:505-556 的第一列
    ('A', DATE('2024-03-25'), 1500023.60, 137.68, '23/28', '西南', '精装修',
     103.887524, 30.810456),
    -- 实例B：第二列
    ('B', DATE('2024-04-16'), 1180064.40, 123.18,  '9/28', '西南', '精装修',
     103.886624, 30.809956),
    -- 实例C：第三列
    ('C', DATE('2024-03-09'), 1220012.25, 122.75, '17/28', '东北', '清水',
     103.887324, 30.809856);

-- 2.1 派生 unit_price：与 `resolveUnitPrice` 同一个算式（scale 2 + HALF_UP）
--     🔴 不抄参照件印的那个数（10895/9580/9939），而是**算**出来 ——
--        算出来恰好逐字等于参照件（三个总价都整除），自检 6.4 会证明这件事。
UPDATE `_s40_seed`
   SET `unit_price` = ROUND(`transaction_price` / `building_area`, 2);

-- 2.2 派生 fingerprint：与 `QlzgCaseFingerprint.of` 同一个算式
--
--     Java 侧：SHA-256( 小区名 \u0001 地址 \u0001 yyyy-MM-dd \u0001 价格 )，小写十六进制。
--     其中小区名与地址过 normalizeText（剔除**全部**空白 + 全角转半角 + toUpperCase(ROOT)），
--     价格过 stripTrailingZeros().toPlainString()。
--
--     🔴 分隔符是 U+0001，**不是** | 或 #（地址里可能出现「A座#1801」）。
--     🔴 日期用 ISO_LOCAL_DATE 格式化，**不是** LocalDate.toString()（两者对这四个值等价，
--        但年份 < 1000 时 toString 会补零到 4 位、format 也一样，所以这里等价）。
--     🔴 参与的是 **transaction_price**，不是 real_price_restored、**也不是建筑面积** ——
--        DDL 里 fingerprint 那句 COMMENT 写的「坐落 + 成交日期 + 面积 + 价格」**是过期的**，
--        没有面积。已在 agents.md 之外单独登记，🔴 **不要照着那句 COMMENT 去改这里的算式**。
--     ⚠️ 全角转半角这一段**只覆盖现存数据里真出现过的那两个字符**（（ 与 ））：
--        Java 的 toHalfWidth 处理整个 \uFF01–\uFF5E 区间，这里只 REPLACE 两个。
--        本脚本的三个值（锦澜雅苑 / 云溪路18号）**不含**空白、不含全角字符、不含 ASCII 字母，
--        所以 normalizeText 对它们是**恒等**，UPPER() 与两个 REPLACE 都不改变任何东西 ——
--        写出来是为了让这段 SQL 与 Java 的算式**形状对得上**，便于下一个人核。
--     ✅ 这个表达式此前已拿库里 9 条 Java 算出的 fingerprint 逐条比对过，全部相符。
UPDATE `_s40_seed`
   SET `fingerprint` = LOWER(SHA2(CONCAT(
        UPPER(REPLACE(REPLACE(IFNULL(@community_name, ''), ' ', ''), '　', '')),
        0x01,
        UPPER(REPLACE(REPLACE(REPLACE(REPLACE(IFNULL(@address, ''), ' ', ''), '　', ''), '（', '('), '）', ')')),
        0x01,
        DATE_FORMAT(`transaction_date`, '%Y-%m-%d'),
        0x01,
        IF(`transaction_price` = ROUND(`transaction_price`, 0),
           CAST(ROUND(`transaction_price`, 0) AS CHAR),
           TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM CAST(`transaction_price` AS CHAR))))
    ), 256));

-- 2.3 种子表的形状自检（信息性 + 一条硬断言）
--     🔴 硬断言只钉**无歧义**的不变式：三行、单价算出来了、指纹算出来了、
--        三个指纹互不相同、三个日期都不晚于基准日。
--        「得分对不对」刻意**不**做成硬断言，见自检 6.10 的告警。
SELECT `seq`, `transaction_date`, `building_area`, `transaction_price`, `unit_price`,
       `floor_info`, `orientation`, `decoration`,
       CONCAT(`lng`, ',', `lat`) AS `经纬度`,
       `fingerprint`
  FROM `_s40_seed` ORDER BY `seq`;

CREATE TEMPORARY TABLE `_assert_40_seed_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_seed_shape`
SELECT IF(COUNT(*) = 3
          AND SUM(`unit_price` IS NOT NULL) = 3
          AND SUM(CHAR_LENGTH(`fingerprint`) = 64) = 3
          AND COUNT(DISTINCT `fingerprint`) = 3
          AND SUM(`transaction_date` <= @base_date) = 3
          AND SUM(`transaction_date` >= DATE_SUB(@base_date, INTERVAL 12 MONTH)) = 3
          AND SUM(ABS(`building_area` - @subject_area) <= @subject_area * 0.30) = 3,
          1, NULL)
  FROM `_s40_seed`;
DROP TEMPORARY TABLE `_assert_40_seed_shape`;

-- =============================================================================
-- 3. _s40_existing：标志闸（已存在的 fingerprint）
--
--     🔴 查重范围与 uk_tenant_fingerprint 一致 = **同一个 tenant_id 内**。
--        `QlzgCaseMapper.countByFingerprint:237-253` 的 javadoc 记着这里栽过一次：
--        曾经写成 applyVisibility（私有 + 共享 tenant_id IS NULL），
--        「那是一个真 bug，而它的表现是『一段死代码』」。
--        所以这里**不**用 applyVisibility 的形状，只用 tenant_id = @tenant_id。
--     ⚠️ 但「已存在的行」要连**共享库**（tenant_id IS NULL）一起看：
--        applyVisibility 决定的是「哪些行能被召回」，一行 tenant_id IS NULL 的共享案例
--        与我们的行 fingerprint 相同的话，召回面板上会出现**两条一样的**（去重只在
--        dedupByFingerprint 里按 fingerprint 合并，所以其实会合成一条）。
--        ⇒ 闸的判据用 tenant_id = @tenant_id（与唯一键一致），
--          另配一条**信息性**查询报出共享库里的同指纹行数，让人看得见。
-- =============================================================================
CREATE TEMPORARY TABLE `_s40_existing` (
    `fingerprint` varchar(64) NOT NULL,
    PRIMARY KEY (`fingerprint`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO `_s40_existing` (`fingerprint`)
SELECT `c`.`fingerprint`
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0'
   AND `c`.`fingerprint` IS NOT NULL
   AND (`c`.`tenant_id` = @tenant_id OR `c`.`tenant_id` IS NULL);

-- 3.1 跑前查重（信息性）：本脚本要插的三行里有几行已经在库里
--     🔴 每条 COUNT 各占一个 SET：`_s40_existing` 与 `_s40_seed` 都是 TEMPORARY，
--        MySQL 的 ERROR 1137「Can't reopen table」禁止在**同一条语句**里引用两次
--        同一张临时表 —— 写成一行五个标量子查询会当场炸，而那个报错看起来像语法错、
--        不像「临时表的限制」，很容易去改别的地方。
SET @s40_fp_total   = (SELECT COUNT(*) FROM `_s40_existing`);
SET @s40_shared     = (SELECT COUNT(*) FROM `qlzg_case`
                        WHERE `deleted` = b'0' AND `tenant_id` IS NULL);
SET @s40_already    = (SELECT COUNT(*) FROM `_s40_seed` `s`
                        WHERE EXISTS (SELECT 1 FROM `_s40_existing` `e`
                                       WHERE `e`.`fingerprint` = `s`.`fingerprint`));
SELECT
    @s40_fp_total          AS `库内指纹总数_含共享`,
    @s40_shared            AS `共享库案例数`,
    3                      AS `本次要插`,
    @s40_already           AS `已存在_将跳过`,
    3 - @s40_already       AS `将新插`;

-- 3.2 🔴 撞上的那一行**必须是本脚本自己插的**（硬断言，重跑仍然绿）。
--     撞了会怎样：uk_tenant_fingerprint 会拦（响），但**只在同租户内**；
--     而 dedupByFingerprint 在召回时按 fingerprint 合并 ⇒ 两条不同的案例
--     会被静默当成一条，面板上少一条候选、R48 可能因此命中，全程 200 无异常。
--     🔴 判据**不是**「一条都不许撞」：那样重跑就红（三行都在，三个指纹全撞自己），
--        而「重跑红」这个形状会被下一个人当成「脚本坏了」直接删掉断言（风险表 #35）。
--        指纹是 SHA-256(小区 0x01 地址 0x01 日期 0x01 价格)，所以同指纹 ⇒ 这四个值
--        逐字相同 ⇒ 撞上的行**只可能**是本脚本自己那三行；这里断言的正是这件事，
--        它抓的是「库里另有一条同小区同地址同日期同价、却不是我们插的」这种形状。
CREATE TEMPORARY TABLE `_assert_40_no_collision` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_no_collision`
SELECT IF(COUNT(*) = 3
          AND SUM(`e`.`id` IS NULL
                  OR (`e`.`community_name` = @community_name AND `e`.`address` = @address)) = 3,
          1, NULL)
  FROM `_s40_seed` `s`
  LEFT JOIN `qlzg_case` `e`
         ON `e`.`deleted` = b'0'
        AND `e`.`tenant_id` = @tenant_id
        AND `e`.`fingerprint` = `s`.`fingerprint`;
DROP TEMPORARY TABLE `_assert_40_no_collision`;

-- =============================================================================
-- 4. 插入
-- =============================================================================
INSERT INTO `qlzg_case` (
    `source_type`, `case_kind`, `city_code`, `district_code`,
    `community_name`, `address`, `location`, `purpose`, `right_type`,
    `transaction_date`, `transaction_price`, `building_area`, `unit_price`,
    `real_price_restored`, `restore_reason`,
    `floor_info`, `orientation`, `decoration`, `built_year`, `structure`,
    `house_layout`, `building_type`, `ownership_condition`,
    `transaction_mode`, `payment_mode`, `financing_condition`,
    `tax_burden`, `transaction_purpose`,
    `origin_url`, `evidence_file_id`, `evidence_kind`,
    `entered_by`, `entered_at`, `confidence`, `is_verified`,
    `fingerprint`, `attrs`, `remark`,
    `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`
)
SELECT
    @source_type, @case_kind, @city_code, @district_code,
    @community_name, @address,
    JSON_OBJECT('lng', `s`.`lng`, 'lat', `s`.`lat`),
    @purpose, @right_type,
    `s`.`transaction_date`, `s`.`transaction_price`, `s`.`building_area`, `s`.`unit_price`,
    NULL, NULL,
    `s`.`floor_info`, `s`.`orientation`, `s`.`decoration`, @built_year, @structure,
    @house_layout, @building_type, @ownership_cond,
    @transaction_mode, @payment_mode, @financing_cond,
    @tax_burden, @transaction_purpose,
    NULL, NULL, NULL,
    @entered_by, @entered_at, NULL, 0,
    `s`.`fingerprint`, NULL, @remark,
    @actor, NOW(), @actor, NOW(), b'0', @tenant_id
FROM `_s40_seed` `s`
WHERE NOT EXISTS (
    SELECT 1 FROM `qlzg_case` `c`
     WHERE `c`.`deleted` = b'0'
       AND `c`.`tenant_id` = @tenant_id
       AND `c`.`fingerprint` = `s`.`fingerprint`
);

SET @inserted = ROW_COUNT();

SELECT @inserted AS `本次插入行数`, 3 - @inserted AS `跳过行数_已存在`;

-- =============================================================================
-- 5. 自检
-- =============================================================================

-- 5.1 三行都在，且**能被召回**（把 selectRecallCandidates 的四个硬过滤条件
--     与 applyVisibility 逐字抄一遍 —— 🔴 这是本脚本最重要的一条自检：
--     它证明的不是「插进去了」，而是「插进去的东西真的会被查出来」）
CREATE TEMPORARY TABLE `_assert_40_recallable` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_recallable`
SELECT IF(COUNT(*) = 3, 1, NULL)
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0'
   AND (`c`.`tenant_id` = @tenant_id OR `c`.`tenant_id` IS NULL)
   AND `c`.`case_kind` = @case_kind
   AND `c`.`city_code` = @city_code
   AND `c`.`purpose` = @purpose
   AND `c`.`right_type` = @right_type
   AND `c`.`community_name` = @community_name
   AND `c`.`address` = @address
   AND `c`.`entered_at` = @entered_at;
DROP TEMPORARY TABLE `_assert_40_recallable`;

-- 5.1b 可见分母：这条 SQL 在**整个案例库**上扫到了几行（存量 10 行都是 330100，
--      所以应该恰好是 3）。🔴 没有这一条的话，5.1 在「一行都扫不到」时也是 0 行 = 通过。
--      ✅ 实测（2026-11-10，直接查真表）：存量 **10** 行全部 `deleted = b'0'`（活的），
--         其中 **1** 行的 `city_code`/`purpose`/`right_type`/`community_name` 四个都是 NULL，
--         另外 **9** 行是 `city_code = '330100'`（杭州「文三路走查小区」）—— 与标的的
--         `510100`（成都）不同，所以按硬过滤命中数是 **0**。⇒ 本脚本插完之后恰好 3 行。
--      🔴 顺带记下 dry-run 的一个保真度缺口（这次是**量出来的**，不是推出来的）：
--         含 DDL 的脚本 45 逼着 dry-run 把本脚本重定向到
--         `CREATE TABLE zz_dryrun_qlzg_case LIKE qlzg_case` 的一次性副本上跑，
--         于是副本里**看不见**那 10 行存量。若哪天有一行存量的
--         `case_kind`/`city_code`/`purpose`/`right_type` 与标的逐字相同，
--         这一条在 dry-run 里报 3、在真库里报 4 —— 而多出来的那一行会一起进召回、
--         一起被打分，终选可能挑中它。所以**真跑之后要重看这一条的数字**。
SELECT COUNT(*) AS `硬过滤命中行数_全库`
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0'
   AND (`c`.`tenant_id` = @tenant_id OR `c`.`tenant_id` IS NULL)
   AND `c`.`case_kind` = @case_kind
   AND `c`.`city_code` = @city_code
   AND `c`.`purpose` = @purpose
   AND `c`.`right_type` = @right_type;

-- 5.2 六层召回逐层核（信息性，🔴 用 Java 侧的判据**重算**一遍）
--     层 1/2/3 的 EQ 判据是「标的填了这一项」，不比值（见「三、登记不修之二」），
--     所以这三列恒为 1；层 4/5/6 真比值。
SELECT
    `c`.`id`,
    LEFT(`c`.`community_name`, 12)                          AS `小区`,
    `c`.`transaction_date`                                  AS `成交日期`,
    `c`.`building_area`                                     AS `建筑面积`,
    ABS(`c`.`building_area` - @subject_area)                AS `面积差`,
    ROUND(ABS(`c`.`building_area` - @subject_area) / @subject_area, 4) AS `面积差比`,
    IF(ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.30, 1, 0) AS `层4_命中`,
    DATEDIFF(@base_date, `c`.`transaction_date`)            AS `距基准日天数`,
    IF(`c`.`transaction_date` >= DATE_SUB(@base_date, INTERVAL 12 MONTH), 1, 0) AS `层5_命中`,
    ROUND(6371000 * 2 * ASIN(SQRT(
        POWER(SIN(RADIANS(JSON_EXTRACT(`c`.`location`, '$.lat') - @subject_lat) / 2), 2)
        + COS(RADIANS(@subject_lat))
        * COS(RADIANS(JSON_EXTRACT(`c`.`location`, '$.lat')))
        * POWER(SIN(RADIANS(JSON_EXTRACT(`c`.`location`, '$.lng') - @subject_lng) / 2), 2)
    )), 1)                                                  AS `层6_球面距离米`,
    IF(ROUND(6371000 * 2 * ASIN(SQRT(
        POWER(SIN(RADIANS(JSON_EXTRACT(`c`.`location`, '$.lat') - @subject_lat) / 2), 2)
        + COS(RADIANS(@subject_lat))
        * COS(RADIANS(JSON_EXTRACT(`c`.`location`, '$.lat')))
        * POWER(SIN(RADIANS(JSON_EXTRACT(`c`.`location`, '$.lng') - @subject_lng) / 2), 2)
    )), 1) <= 3000, 1, 0)                                   AS `层6_命中`
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
   AND `c`.`community_name` = @community_name AND `c`.`address` = @address
   AND `c`.`entered_at` = @entered_at
 ORDER BY `c`.`transaction_date` DESC, `c`.`id`;

-- 5.3 楼层段：`floorBand` 的判据是 3×所在层 vs 总层数、2×总层数
--     🔴 floor_info 的形状必须匹配 `^\s*(\d{1,3})\s*/\s*(\d{1,3})\s*$`，
--        否则 parseFloorBand 返回 null ⇒ SAME_FLOOR_BAND 恒不命中（静默掉 5 分）。
SELECT
    `c`.`floor_info`,
    CAST(SUBSTRING_INDEX(`c`.`floor_info`, '/', 1) AS UNSIGNED)  AS `所在层`,
    CAST(SUBSTRING_INDEX(`c`.`floor_info`, '/', -1) AS UNSIGNED) AS `总层数`,
    CASE
        WHEN 3 * CAST(SUBSTRING_INDEX(`c`.`floor_info`, '/', 1) AS UNSIGNED)
             <= CAST(SUBSTRING_INDEX(`c`.`floor_info`, '/', -1) AS UNSIGNED) THEN 'LOW'
        WHEN 3 * CAST(SUBSTRING_INDEX(`c`.`floor_info`, '/', 1) AS UNSIGNED)
             <= 2 * CAST(SUBSTRING_INDEX(`c`.`floor_info`, '/', -1) AS UNSIGNED) THEN 'MID'
        ELSE 'HIGH'
    END                                                          AS `案例楼层段`,
    CASE
        WHEN 3 * @subject_floor_no <= @subject_total_floor THEN 'LOW'
        WHEN 3 * @subject_floor_no <= 2 * @subject_total_floor THEN 'MID'
        ELSE 'HIGH'
    END                                                          AS `标的楼层段`
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
   AND `c`.`entered_at` = @entered_at AND `c`.`community_name` = @community_name
 ORDER BY `c`.`id`;

CREATE TEMPORARY TABLE `_assert_40_floor_shape` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_floor_shape`
SELECT IF(COUNT(*) = 3
          AND SUM(`floor_info` REGEXP '^[0-9]{1,3}/[0-9]{1,3}$') = 3
          AND SUM(CAST(SUBSTRING_INDEX(`floor_info`, '/', 1) AS UNSIGNED)
                  <= CAST(SUBSTRING_INDEX(`floor_info`, '/', -1) AS UNSIGNED)) = 3
          AND SUM(CAST(SUBSTRING_INDEX(`floor_info`, '/', -1) AS UNSIGNED) > 0) = 3,
          1, NULL)
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name;
DROP TEMPORARY TABLE `_assert_40_floor_shape`;

-- 5.4 单价自洽：库里那一列 == ROUND(总价 / 面积, 2)
--     🔴 这一条补的是被绕过的 CASE_UNIT_PRICE_INCONSISTENT（5% 容差）。
--        刻意钉**相等**而不是钉 5%：三个总价都整除，算出来的单价与参照件印的
--        10895 / 9580 / 9939 **逐字相同**，所以相等是可证的、也是该证的。
CREATE TEMPORARY TABLE `_assert_40_unit_price` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_unit_price`
SELECT IF(COUNT(*) = 3
          AND SUM(`unit_price` = ROUND(`transaction_price` / `building_area`, 2)) = 3
          AND SUM(`unit_price` IN (10895.00, 9580.00, 9939.00)) = 3,
          1, NULL)
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name;
DROP TEMPORARY TABLE `_assert_40_unit_price`;

-- 5.5 8 个描述列全部非空白（补的是「加列必须在 buildRow 里加一行」那道纪律：
--     漏一行的表现是编译通过、入库成功、那一列恒 NULL、纸上印【缺值】）
--     🔴 **每一项都要用括号包起来**，这不是排版而是语义：MySQL 里 `+` 的优先级
--        **高于** `>`，所以 `A > 0 + B > 0` 解析成 `A > (0+B) > 0`，
--        而 `>` 左结合 ⇒ 整条链变成一个**比较链**，恒等于 0 或 1，`SUM(...)` 永远到不了 24。
--        🔴 实测（2026-11-10，dry-run 第一次跑）：这一条断言**炸了**（ERROR 1048），
--           而 §0b 那 8 个 `SET @house_layout …` 与 §4 里 INSERT 的那 8 个列
--           全都是对的 —— 报错指向数据、真因在断言自己。
--           排查时先看 §5.5b 那张**逐列打印**的信息表：它显示 8 列都有值，
--           才能断定是断言写错了而不是数据缺了。
--        ✅ 修完之后**四个方向都验过**（一次性临时表上单独跑，`_logs/probe-55.sql`，
--           比起重跑整条 dry-run 链便宜两个数量级）：
--             ① 带括号、8 列全非空 ⇒ **24**（绿）
--             ② **不带**括号、8 列全非空 ⇒ **0**（逐字复现了上面那个故障）
--             ③ 带括号、其中一列是三个空格 ⇒ **21**（红，抓得住「填了空白」）
--             ④ 带括号、其中一列是 NULL ⇒ **21**（红，抓得住「压根没写这一列」）
--           ⇒ ③④ 是这条断言的**非空洞证明**：它对两种真实的漏法都响，
--             不是一个「怎么写都绿」的摆设（风险表 #35）。
--        ⚠️ 同一个陷阱在 `SUM(a > 0 + b > 0)` 这种「多项计数」形状里最容易出现，
--           因为读起来像「把若干个布尔值加起来」，而那正是它**不是**的东西。
CREATE TEMPORARY TABLE `_assert_40_desc_columns` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_desc_columns`
SELECT IF(COUNT(*) = 3 AND SUM(
             (CHAR_LENGTH(TRIM(IFNULL(`house_layout`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`building_type`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`ownership_condition`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`transaction_mode`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`payment_mode`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`financing_condition`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`tax_burden`, ''))) > 0)
           + (CHAR_LENGTH(TRIM(IFNULL(`transaction_purpose`, ''))) > 0)
         ) = 24, 1, NULL)
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name;
DROP TEMPORARY TABLE `_assert_40_desc_columns`;

-- 5.5b 可见分母 + 逐列打出来（🔴 24 = 3 行 × 8 列，这个数字就是分母）
SELECT `id`, `house_layout` AS `户型`, `building_type` AS `建筑类型`,
       `ownership_condition` AS `权属情况`, `transaction_mode` AS `交易方式`,
       `payment_mode` AS `付款方式`, `financing_condition` AS `融资条件`,
       `tax_burden` AS `税费负担`, `transaction_purpose` AS `交易目的`
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name
 ORDER BY `id`;

-- 5.6 location 的 JSON 形状与界限（补的是被绕过的 normalizeLocation）
--     🔴 `geoOf` 只认 lng / lat 两个键，认不出就**整个键省略**（绝不回落 (0,0)，
--        因为 (0,0) 在几内亚湾，距离档会写成「距离 12,345,678 米」）。
--     🔴 JSON 里的值必须是**数**不是字符串：前端地图组件传上来过 {lng:"120.1"}，
--        而 ST_Distance_Sphere 拿到字符串**静默返回 NULL**。
CREATE TEMPORARY TABLE `_assert_40_location` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_location`
SELECT IF(COUNT(*) = 3
          AND SUM(JSON_TYPE(`location`) = 'OBJECT') = 3
          AND SUM(JSON_TYPE(JSON_EXTRACT(`location`, '$.lng')) = 'DECIMAL'
               OR JSON_TYPE(JSON_EXTRACT(`location`, '$.lng')) = 'DOUBLE'
               OR JSON_TYPE(JSON_EXTRACT(`location`, '$.lng')) = 'INTEGER') = 3
          AND SUM(JSON_TYPE(JSON_EXTRACT(`location`, '$.lat')) = 'DECIMAL'
               OR JSON_TYPE(JSON_EXTRACT(`location`, '$.lat')) = 'DOUBLE'
               OR JSON_TYPE(JSON_EXTRACT(`location`, '$.lat')) = 'INTEGER') = 3
          AND SUM(ABS(JSON_EXTRACT(`location`, '$.lng')) <= 180) = 3
          AND SUM(ABS(JSON_EXTRACT(`location`, '$.lat')) <= 90) = 3,
          1, NULL)
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name;
DROP TEMPORARY TABLE `_assert_40_location`;

-- 5.7 刻意留 NULL 的那几列，与刻意写 0 的那一列（补的是「四、」「五、」「七、」三节）
CREATE TEMPORARY TABLE `_assert_40_nulls` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_nulls`
SELECT IF(COUNT(*) = 3
          AND SUM(`source_type` = 'MANUAL') = 3
          AND SUM(`source_id` IS NULL) = 3
          AND SUM(`confidence` IS NULL) = 3
          AND SUM(`is_verified` = 0) = 3
          AND SUM(`evidence_file_id` IS NULL) = 3
          AND SUM(`evidence_kind` IS NULL) = 3
          AND SUM(`real_price_restored` IS NULL) = 3
          AND SUM(`restore_reason` IS NULL) = 3
          AND SUM(`origin_url` IS NULL) = 3
          AND SUM(`attrs` IS NULL) = 3
          AND SUM(`deleted` = b'0') = 3
          AND SUM(`tenant_id` = @tenant_id) = 3
          AND SUM(`entered_by` = @entered_by) = 3,
          1, NULL)
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name;
DROP TEMPORARY TABLE `_assert_40_nulls`;

-- 5.8 与标的的**逐字相等**（三个硬过滤字段 + 两个 +20/+40 的打分字段）
--     🔴 `QlzgCaseScorer` 的 EQ 档走的是 `String.equals`（经 facts.text 的 trim），
--        **不做同义归一**：「出让」与「国有出让」不等、「住宅」与「商住两用」不等。
CREATE TEMPORARY TABLE `_assert_40_verbatim` (`v` BIGINT NOT NULL);
INSERT INTO `_assert_40_verbatim`
SELECT IF(COUNT(*) = 3
          AND SUM(`city_code` = @city_code) = 3
          AND SUM(`district_code` = @district_code) = 3
          AND SUM(`purpose` = @purpose) = 3
          AND SUM(`right_type` = @right_type) = 3
          AND SUM(`community_name` = @community_name) = 3
          AND SUM(`case_kind` = @case_kind) = 3,
          1, NULL)
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name;
DROP TEMPORARY TABLE `_assert_40_verbatim`;

-- =============================================================================
-- 6. 信息性自检（🔴 全部**不**做成硬断言，理由写在每一段前面）
-- =============================================================================

-- 6.10 🔴 12 项打分重算 —— **这是打分阈值的第二份拷贝，不是权威**
--
--      权威是 `QlzgCaseScorer` + 库里 qlzg_category.case_score_weights 那 12 行。
--      这里重算一遍，是为了让人在**灌种子的那一刻**就看见三条案例各得多少分、
--      差在哪一项，而不是等到阶段 6 打开召回面板才发现「C 只有 98 分」。
--
--      ⚠️ 刻意**不**做成硬断言（不把 115/103/98 钉死）：
--         钉死的话，谁改了 case_score_weights（那是品类配置，机构可调）这条自检就红，
--         而红的地方指向种子脚本 —— 一个在正确加载上恒红的自检会被下一个人直接删掉
--         （风险表 #35）。**权威的验证在阶段 6 调召回接口**，那里读的是库里的真权重。
SELECT
    `c`.`id`,
    `c`.`transaction_date`                                            AS `成交日期`,
    40                                                                AS `同小区_40`,
    IF(`c`.`district_code` = @district_code, 20, 0)                    AS `同辖区_20`,
    CASE WHEN DATEDIFF(@base_date, `c`.`transaction_date`) <= 90  THEN 20
         WHEN DATEDIFF(@base_date, `c`.`transaction_date`) <= 180 THEN 12
         WHEN DATEDIFF(@base_date, `c`.`transaction_date`) <= 365 THEN 5
         ELSE 0 END                                                   AS `日期差`,
    CASE WHEN ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.10 THEN 15
         WHEN ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.20 THEN 8
         WHEN ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.30 THEN 3
         ELSE 0 END                                                   AS `面积差`,
    15                                                                AS `距离_同小区`,
    IF(`c`.`orientation` = @subject_orientation, 5, 0)                 AS `同朝向_5`,
    IF(`c`.`decoration`  = @subject_decoration,  5, 0)                 AS `同装修_5`,
    IF(CASE WHEN 3 * CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',1) AS UNSIGNED)
                 <= CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',-1) AS UNSIGNED) THEN 'LOW'
            WHEN 3 * CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',1) AS UNSIGNED)
                 <= 2 * CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',-1) AS UNSIGNED) THEN 'MID'
            ELSE 'HIGH' END
       = CASE WHEN 3 * @subject_floor_no <= @subject_total_floor THEN 'LOW'
              WHEN 3 * @subject_floor_no <= 2 * @subject_total_floor THEN 'MID'
              ELSE 'HIGH' END, 5, 0)                                  AS `同楼层段_5`,
    10                                                                AS `同权利性质_10_恒成立`,
    0                                                                 AS `已还原价_5`,
    0                                                                 AS `已核实_10_结构性拿不到`,
    0                                                                 AS `来源质量_8_结构性拿不到`,
    40 + IF(`c`.`district_code` = @district_code, 20, 0)
       + CASE WHEN DATEDIFF(@base_date, `c`.`transaction_date`) <= 90  THEN 20
              WHEN DATEDIFF(@base_date, `c`.`transaction_date`) <= 180 THEN 12
              WHEN DATEDIFF(@base_date, `c`.`transaction_date`) <= 365 THEN 5
              ELSE 0 END
       + CASE WHEN ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.10 THEN 15
              WHEN ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.20 THEN 8
              WHEN ABS(`c`.`building_area` - @subject_area) <= @subject_area * 0.30 THEN 3
              ELSE 0 END
       + 15
       + IF(`c`.`orientation` = @subject_orientation, 5, 0)
       + IF(`c`.`decoration`  = @subject_decoration,  5, 0)
       + IF(CASE WHEN 3 * CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',1) AS UNSIGNED)
                      <= CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',-1) AS UNSIGNED) THEN 'LOW'
                 WHEN 3 * CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',1) AS UNSIGNED)
                      <= 2 * CAST(SUBSTRING_INDEX(`c`.`floor_info`,'/',-1) AS UNSIGNED) THEN 'MID'
                 ELSE 'HIGH' END
            = CASE WHEN 3 * @subject_floor_no <= @subject_total_floor THEN 'LOW'
                   WHEN 3 * @subject_floor_no <= 2 * @subject_total_floor THEN 'MID'
                   ELSE 'HIGH' END, 5, 0)
       + 10                                                           AS `合计_满分158_手录上限140`
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
   AND `c`.`entered_at` = @entered_at AND `c`.`community_name` = @community_name
--     🔴 这一列的序号是 **15**（不是 18）：本 SELECT 恰好投影 15 列，`合计` 是最后一列。
--        写成 `ORDER BY 18` 报 ERROR 1054 Unknown column '18' in 'order clause'，
--        而那句报错**不会**告诉你「你的序号写错了」，只会让人以为列没取出来。
--        加列的话这个序号要跟着改 —— 它是本脚本里唯一一处按位置排序的地方。
 ORDER BY 15 DESC, `c`.`id`;

-- 6.11 🔴 R31（BLOCK）此刻**必然命中**，这是要的，不是缺陷
--
--      `QlzgProvenanceMapper:117-160`：R31 只读 qlzg_provenance，判据是
--      「绑在**这份报告**上、source_type='CASE' 的行里，origin_url 或 snapshot_file_id
--        至少一个非空」。
--      种子数据**造不出**这样的行：它需要一份真的佐证文件（infra_file 的一行 + 桶里的字节），
--      而裸 SQL 造不出字节（脚本 38 的 qlzg_material 是同一个先例）。
--      ⇒ 解除在**阶段 6 义务 (a)**：上传真佐证 → 走 update 接口同时给
--        evidenceFileId 与 evidenceKind → 写入方会把 evidence_file_id 拷进
--        qlzg_provenance.snapshot_file_id。
--      🔴 **不要为了让 R31 过而往 origin_url 里塞一个假 URL** ——
--        那会让一条 BLOCK 规则**静默变绿**，而它守的正是「客户报告里的每个数都追得到出处」。
SELECT
    '这三条案例是 MANUAL 且 evidence_file_id 为 NULL' AS `现状`,
    'R31(BLOCK) 会命中，报告定不了稿'                  AS `后果`,
    '阶段 6 义务(a)：上传真佐证并经 update 接口挂上'     AS `解除方式`;

-- 6.12 🔴 这三行在补上佐证之前**无法通过 API 编辑**（不响，所以写在这里）
--      `updateCase` → `buildRow` → `resolveEvidenceFileId(reqVO, provenanceRequired=true)`
--      ⇒ evidenceFileId 为 null 就抛 CASE_EVIDENCE_REQUIRED。
--      界面报「佐证材料必填」，排查者会以为种子数据坏了。
SELECT
    '想改这三行的任何字段'                                   AS `场景`,
    '必须在同一次请求里同时给 evidenceFileId 与 evidenceKind' AS `前提`,
    'CASE_EVIDENCE_REQUIRED'                                 AS `否则报错`;

-- 6.13 处置档位：3 条候选 ⇒ `ofCount(3)` = OK（不是 FEW），R48 不命中、
--      procedure_limited 不必置 1。🔴 这一条是 D-4 那一格「R48」的正面回答。
SELECT
    COUNT(*)                                                        AS `可召回候选数`,
    CASE WHEN COUNT(*) < 1 THEN 'NONE（比较法不可用）'
         WHEN COUNT(*) < 3 THEN 'FEW（可用但强制披露 + 限制程序，R48 命中）'
         ELSE 'OK（充足，R48 不命中）' END                          AS `处置档位`,
    MAX(DATEDIFF(@base_date, `c`.`transaction_date`))               AS `最大日期差天数`,
    IF(MAX(DATEDIFF(@base_date, `c`.`transaction_date`)) > 365,
       '会触发 R32 预警（阈值 R32_MAX_DAYS_DEFAULT = 365）',
       '不触发 R32 预警')                                            AS `R32`
  FROM `qlzg_case` `c`
 WHERE `c`.`deleted` = b'0'
   AND (`c`.`tenant_id` = @tenant_id OR `c`.`tenant_id` IS NULL)
   AND `c`.`case_kind` = @case_kind
   AND `c`.`city_code` = @city_code
   AND `c`.`purpose` = @purpose
   AND `c`.`right_type` = @right_type;

-- 6.14 入库前扫描（F 的铁律）：这三行里不得出现 18 位身份证号形状
--      🔴 参照件里有真身份证号，本脚本逐格虚构化过；这一条是机器化的兜底。
--      扫的是**本脚本刚插进去的那三行**的全部 varchar 列 + remark。
SELECT COUNT(*) AS `疑似身份证号命中数_期望0`
  FROM `qlzg_case`
 WHERE `deleted` = b'0' AND `tenant_id` = @tenant_id
   AND `entered_at` = @entered_at AND `community_name` = @community_name
   AND (   `address`            REGEXP '[0-9]{17}[0-9Xx]'
        OR `community_name`     REGEXP '[0-9]{17}[0-9Xx]'
        OR `ownership_condition` REGEXP '[0-9]{17}[0-9Xx]'
        OR `transaction_purpose` REGEXP '[0-9]{17}[0-9Xx]'
        OR `remark`             REGEXP '[0-9]{17}[0-9Xx]'
        OR `floor_info`         REGEXP '[0-9]{17}[0-9Xx]');

-- 6.15 最终形状（信息性，人眼过一遍）
--      🔴 `实例` 那一列 JOIN 回 `_s40_seed` 取，**不在这里重打一遍三个日期**：
--        重打的话这个脚本里就有了「日期 → A/B/C」的**第二份拷贝**，改了 §2 的 VALUES
--        而忘了改这里，得到的是标签**静默错位**（A 的名字挂在 C 的行上），
--        而三行的面积、单价都仍然合理 —— 正是本仓最难认的那类失效。
--        JOIN 键是 fingerprint（§2.2 由日期与价格算出），单一事实源。
--      🔴 这里 `_s40_seed` 只被引用**一次**（ERROR 1137 的约束）。
SELECT `c`.`id`, `s`.`seq` AS `实例`, `c`.`transaction_date` AS `成交日期`,
       `c`.`building_area` AS `面积`, `c`.`transaction_price` AS `总价`, `c`.`unit_price` AS `单价`,
       `c`.`floor_info` AS `楼层`, `c`.`orientation` AS `朝向`, `c`.`decoration` AS `装修`,
       `c`.`built_year` AS `建成年代`, `c`.`structure` AS `结构`,
       `c`.`source_type` AS `来源`, `c`.`is_verified` AS `已核实`,
       LEFT(`c`.`fingerprint`, 16) AS `指纹前16位`, `c`.`remark` AS `备注`
  FROM `qlzg_case` `c`
  JOIN `_s40_seed` `s` ON `s`.`fingerprint` = `c`.`fingerprint`
 WHERE `c`.`deleted` = b'0' AND `c`.`tenant_id` = @tenant_id
   AND `c`.`entered_at` = @entered_at
   AND `c`.`community_name` = @community_name
 ORDER BY `s`.`seq`;

-- =============================================================================
-- 7. 收尾
-- =============================================================================
SELECT
    @inserted                                     AS `本次插入`,
    (SELECT COUNT(*) FROM `qlzg_case` WHERE `deleted` = b'0') AS `案例_总量`,
    (SELECT COUNT(*) FROM `qlzg_case` WHERE `deleted` = b'0'
                                       AND `tenant_id` = @tenant_id) AS `案例_本租户`,
    (SELECT COUNT(*) FROM `qlzg_case_source` WHERE `deleted` = b'0') AS `案例来源_总量_应仍为3`;

-- 🔴 显式清掉两张工作表：不清的话，**同一个会话里**重跑本脚本会在 §2 的
--    CREATE TEMPORARY TABLE 上死掉（Table already exists），而操作者想验的恰恰是
--    「重跑插 0 行」那道幂等闸 —— 它于是永远验不到，只会看到一句看起来像环境问题的报错。
--    跨会话（重新连一次 mysql）不受影响，TEMPORARY 表本来就随连接消失。
DROP TEMPORARY TABLE IF EXISTS `_s40_seed`;
DROP TEMPORARY TABLE IF EXISTS `_s40_existing`;

COMMIT;

-- -----------------------------------------------------------------------------
-- 十一、跑完之后
--
--    ① 🔴 **不需要重启后端**：qlzg_case 没有缓存（品类定义才有，脚本 44/46/47/48 要重启）。
--    ② 下一个脚本是 **41**（qlzg_case_adjustment 的 212 行因素明细）。
--       🔴 41 要按 `case_id` 关联本脚本插的三行，而**本脚本刻意不钉 id** ——
--       所以 41 必须自己按 (tenant_id, community_name, transaction_date) 把三个 id 读出来，
--       或者按 fingerprint 关联。写死 id 的话，重跑顺序一变就错位，
--       而错位的表现是「A 案例的系数挂到了 B 案例上」—— 报告照出、数字接近但不等。
--    ③ 阶段 6 的三条义务（本脚本直接产生其中两条）：
--       (a) 上传真佐证 → 经 update 接口同时挂 evidenceFileId 与 evidenceKind
--           ⇒ 解 R31，**并**解锁这三行的可编辑性（见 6.12）；
--       (b) 填 S11 的 manual_case_disclosure 字段，文本里必须出现「锦澜雅苑」
--           ⇒ 解 R47。🔴 已核过机制：`manualCaseDisclosedCount` 遍历标记时
--              **保留重复**，而 `locationOf` 优先取 community_name；三条案例同小区，
--              所以 S11 那段文本里出现**一次**「锦澜雅苑」就使计数 = 3 ≥ manualSelectedCount = 3。
--       (c) 平台生成的披露段里那句「佐证材料已随本项目档案归档」在 (a) 做完之前是**假的**。
-- -----------------------------------------------------------------------------
