-- =====================================================================================
-- 启凌智估（qlzg）I0 增量脚本 07／09：复核规则种子（R01–R48，48 行 qlzg_review_rule）
--
-- 🔴 前置依赖（必须按序跑，见 §10.10 纪律 1）
--   2026-10-30-qlzg-05-review-standard.sql    （qlzg_review_rule 建表）
--   2026-10-30-qlzg-06-seed-category.sql      （qlzg_standard_clause：clause_ref 要能解析到它；
--                                              qlzg_category：R20/R39/R40/R44 的 categoryCode、
--                                              section_schema 的 S01…S15 节点码）
-- 🔴 跑完必须重启后端（§10.10 纪律 2）。
--
-- -------------------------------------------------------------------------------------
-- 本脚本灌什么
--
-- §11.9 那张 R01–R48 全表，48 行，一行不多一行不少（表头自己核过：A12+B18+C7+D7+E2+F2=48）。
-- 全部 tenant_id = 0，即「平台预置规则」；机构自定义规则（law_domain=ORG_INTERNAL）
-- 由租户自己插，rule_code 不与 R01–R48 冲突（uk_rule_code 是全局唯一索引，
-- 🔴 所以机构自建规则必须走另一套编码前缀，建议 ORG-<租户>-<序号>，这件事归 I5 的配置页管）。
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 1：表达式引擎用 aviator，不用 SpEL（对方案的显式偏离，必须记录）
--
-- 方案里有三处提到 expr 的语法，口径不一致：
--   §11.9 表头读法      —— 「『判定要点』列是 expr 的语义描述，实际存 SpEL」
--   §11.9.1 纪律 1      —— 「expr 存 SpEL 文本 + expr_params 存阈值」
--   §13.2 生成器补写清单 —— 「expr 的 SpEL 语法校验（保存时就 parse 一次）」
--   §10.6 建表说明      —— 🔴 「SpEL 或本仓既有的表达式引擎」
-- 只有最后一处留了口子，而这一处恰好是唯一讨论「怎么建表」的，也是离落地最近的一处。
--
-- 【为什么必须走这个口子】
--   本仓唯一的 SpEL 工具类是 SpringExpressionUtils#parseExpression(String, Map)
--   （enlev-framework/enlev-common/.../util/spring/SpringExpressionUtils.java:112-121）：
--       StandardEvaluationContext context = new StandardEvaluationContext();
--       context.setBeanResolver(new BeanFactoryResolver(SpringUtil.getApplicationContext()));
--       return expression.getValue(context);
--   StandardEvaluationContext + BeanFactoryResolver = 表达式里可以写 @someBean.someMethod()
--   拿到**任意 Spring Bean**，进而 T(java.lang.Runtime).getRuntime().exec(...)。
--   这是教科书级的 SpEL RCE 原语。
--
--   而 §11.9.1 纪律 1 恰恰要求「规则是数据不是代码」——规则要能被**技术负责人在配置页上改**。
--   两件事凑在一起的结论是：把 SpEL 文本存进一张租户可写的表，
--   等于把远程代码执行权限发给每一个能打开复核规则配置页的人。
--   这不是理论风险，是这套设计的直接后果。
--
-- 【为什么 aviator 可以】
--   aviator（本仓 enlev-dependencies/pom.xml 已管理 5.3.3，enlev-module-qlzg 已引入）
--   可以按特性关闭沙箱外的能力。🔴 I5 的求值器必须显式关掉：
--       Options.FEATURE_SET 去掉 NewInstance / StaticMethods / StaticField /
--                              Import / Use / Module / Lambda / Fn / Assignment / InternalVars
--   关完之后表达式只能做「读变量 + 算术 + 比较 + 逻辑 + 白名单内置函数」，没有反射入口。
--
-- 【附带的好处，也是选它的第二个理由】
--   §11.20.4 铁律 1 要求启动期断言「expr 不得引用 ext. / ext_json 路径」，
--   方案给的实现是 ExprPaths.of(expr) 取出全部路径。
--   aviator 的 Expression#getVariableNames() 对 a.b.c 这种属性访问**直接返回 "a.b.c"**，
--   ExprPaths.of 就是一行；SpEL 要拿同样的东西得自己走 AST（PropertyOrFieldReference 递归），
--   而那正是 §13.2 里「生成之后必须手写补」的那类活。
--
-- 🔴 因此 §13.2 生成器补写清单里的「expr 的 SpEL 语法校验」要改成 aviator 的：
--    保存时 AviatorEvaluator.getInstance().compile(expr, true) 一次，编译不过就不让存。
--    这条不改的后果是配置页存进一条永远编译不过的表达式，
--    然后在**复核运行时**才炸——而复核跑在状态迁移的唯一入口上（§9.4 纪律 3），
--    炸在那里等于报告提交不了，且报错信息指向引擎而不是指向那条规则。
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 2：expr 的变量契约 v1（方案未定义，本脚本定义 —— I5 必须照此实现）
--
-- §11.9 的「判定要点」列写的是伪代码，例如 R02 写
-- `count(qlzg_calculation WHERE report_id=? AND status<>'STALE') >= 2`。
-- 这不是任何一种表达式引擎能直接执行的东西——aviator 不是查询语言，
-- 把 SQL 塞进字符串表达式只会得到一条永远为假的规则（而且不报错）。
--
-- 所以 expr 一律写成「对**预聚合事实变量**的布尔判断」，聚合本身由 I5 的
-- RuleFactLoader 用 MyBatis 做完再喂进 env。这样分工的好处是三件事同时成立：
--   ① 规则仍然是数据（改阈值、改判定方向不发版）——满足 §11.9.1 纪律 1；
--   ② SQL 留在 Mapper 里，能被 explain、能被单测——而不是藏在字符串里；
--   ③ expr 短到能被人一眼读懂，评审规则配置页时看得懂自己在放行什么。
--
-- 【命名空间】env 是一个 Map<String,Object>，键用点号分层（aviator 会把它当属性访问）：
--
--   p.*                 ← expr_params 的键原样平铺。{"maxDays":180} → p.maxDays
--   report.*            ← qlzg_report 当前行派生
--   project.*           ← qlzg_project
--   org.*               ← qlzg_org
--   category.*          ← qlzg_category（报告绑定的那一版）
--   subject.*           ← qlzg_subject.attrs 派生
--   sections.<CODE>.*   ← qlzg_report_section，CODE 取 section_schema 的 code
--                          （S01…S15、S07A、S07B、S07-1…S07-5、S08-1，见脚本 06）
--   fields.<KEY>.*      ← qlzg_report_field，KEY 取 param_schema 的 key
--                          或 section_schema 声明的 field_key
--   calc.*              ← qlzg_calculation / qlzg_calc_result 聚合
--   cases.*             ← qlzg_case / qlzg_case_match 聚合
--   materials.*         ← qlzg_material 聚合
--   signs.*             ← qlzg_sign / qlzg_org_appraiser 聚合
--   params.*            ← qlzg_param_snapshot / qlzg_discount_rate 聚合
--   forecast.*          ← qlzg_forecast 聚合（R37，I17）
--   archive.*           ← qlzg_archive 聚合（R45，I20）
--   regulatory.*        ← qlzg_regulatory_gate 聚合（R46，I20）
--
-- 【本脚本用到的全部事实变量】（I5 的 RuleFactLoader 就照这份清单实现，一个不多一个不少）
--
-- 🔴 清单分两段：**判定用**（进 expr）与**展示用**（只进 message_template）。
--    展示用的那一段不是可选的——§11.9.1 纪律 3 要求 hit_detail 含原始数值与阈值，
--    少了它们规则能判但说不清凭什么判，而「评估师看不到依据就不会信任规则引擎，
--    转而要求关掉它」正是纪律 3 那一栏写的后果。
--
-- ── 判定用 ─────────────────────────────────────────────────────────────────────
--   report      : locationVariantCount / reportNoMatchesPattern / reportNoDuplicateCount
--                 placeholderRemaining / placeholderScanHits / baseDateNotAfterReportDate
--                 reportToBaseDays / hasReportDate / reportDateBeforeLastApproval
--                 procedureRestricted / restrictionDisclosed
--   project     : isStatutory / hasClientId / purposeCount / isStateOwned
--   category    : categoryCode / valueTypeAllowed / containsLand
--   subject     : rightScopeContainsOwnership / dataRightKindsDeclaredCount
--                 coreTechDisclosureMissingCount / mineScale / remainingServiceYears
--                 forestMethodIllegalCount
--   sections.<CODE>.textLen  ← 🔴 S01…S15、S07A、S07B **全部**节点都要供，缺节点填 0
--                 missingRequiredCount / treeMismatchCount
--                 S01.containsUnspecifiedThirdParty
--                 S02.containsCompoundPurpose
--                 S03.subjectMismatchCount / S03.rightTypeMismatch
--                 S04.hasValueTypeName / S04.hasDefinition / S04.hasReason
--                 S06.lawBasisPresent / S06.standardBasisPresent
--                 S06.ownershipBasisPresent / S06.pricingBasisPresent
--                 S08.restrictionFactDisclosed / S08.impactDisclosed
--                 S08.alternativeProcedureDisclosed
--                 S09.contradictionCount
--                 S11.manualCaseDisclosedCount
--                 S12.hasScope / S12.hasValidityPeriod / S12.hasNoOtherUseClause
--   fields.*    : total_price.rendered / unit_price.rendered / building_area.rendered
--                 amount_in_words.parseOk / amount_in_words.matchesNumeric
--                 numericAiSourceCount / unconfirmedNeedConfirmCount
--                 areaTypeConflictCount / unitPriceAreaTypeMismatchCount
--   calc        : activeMethodCount / staleCount / determinationReasonLen
--                 determinationReasonBanOnly / deviationRate
--                 adjustmentStepIncompleteCount / adjustmentChainProduct
--                 usesMarketComparison / methodCodes / newnessMethodUnstatedCount
--   cases       : selectedUntraceableCount / maxDealDateDiffDays / maxDistanceRatio
--                 districtMismatchCount / manualSelectedCount / selectedCount
--   materials   : missingUndisclosedCount
--   signs       : signerCount / certExpiredAtReportDateCount / nonAppraiserSignerCount
--   params      : discountRateChangedWithoutReasonCount / chainHashUnexplainedCount
--                 noSourceTypeCount / allKeyParamsExpertGuide / benchmarkVersionPresent
--   forecast    : segmentMissingCount / nwcBalanceInsteadOfDeltaCount
--   archive     : checklistMissingCount / chainHashMismatchCount
--   regulatory  : approvalStatusPresent / withinFilingWindow / withinResultValidity / priceRatio
--
-- ── 展示用（只出现在 message_template 里，🔴 也必须供，缺一个就有一段文案变成裸 ${x}）──
--   report      : reportNo / baseDate / reportDate / lastApprovalDate
--   category    : schemaVersion
--   subject     : forestAgeClass
--   sections    : missingRequiredCodes
--   fields      : numericAiSourceKeys / areaTypeConflictDetail
--   materials   : missingUndisclosedCodes
--   calc        : recomputedTotalPrice / deviationRateText（deviationRate × 100 保留两位 + %）
--   fields      : amount_in_words.rendered（R07 的文案要把大写原文打出来给人对）
--
-- 🔴 deviationRateText 单独列出来是因为它不能由模板拼：aviator 侧的 deviationRate 是
--    double，模板里直接 ${calc.deviationRate} 会打出 0.34000000000000002 这类东西，
--    而 §11.9.1 纪律 3 举的例子是「相差 34%」——给人看的数必须格式化过。
--    格式化在 loader 里做，不在模板引擎里做（模板引擎只做替换，见处置 6）。
--
-- 🔴【两条硬性纪律，I5 实现时必须照做】
--
--   (a) **变量解析不到必须让整个复核运行失败，不能默认成 false/0。**
--       aviator 对未定义变量返回 nil，而 nil 参与比较会抛异常——这是好事，别把它 catch 掉当「未命中」。
--       实现上要关掉 Options.NIL_WHEN_PROPERTY_NOT_FOUND，
--       并且规则求值抛异常时把 qlzg_review_run.status 置为 FAILED、passed 置 NULL（三值语义见脚本 05 头部），
--       🔴 绝不能置成「通过」。一条查不到事实的规则判成通过，
--       比它判成命中危险得多：命中会被人看见，通过会被归档 30 年。
--
--   (b) **loader 对「本次报告确实没有这类数据」的事实要显式填中性值**
--       （计数填 0、布尔填 false、字符串填 ''），并在填的时候写清是「查过了没有」而不是「没查」。
--       例：非抵押品类的报告，sections.S07A.textLen 填 0 是对的，
--       因为 R20 的 expr 前半段 categoryCode != 'REAL_ESTATE_MORTGAGE_RESIDENTIAL' 已经短路了。
--       🔴 但 (a) 与 (b) 不冲突：(b) 说的是 loader **声明过**的事实要填全，
--          (a) 说的是 expr 引用了 loader **没声明**的名字要炸。
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 3：expr_params 只放「机构可调的专业阈值」，法条写死的数字直接进 expr
--
-- §11.9.1 纪律 1 说「阈值全部走 expr_params，改阈值不发版」。照字面执行会犯一个错：
-- 把 R13 的「签名人数 ≥ 2」也做成 {"minSigners": 2}。
-- 那个 2 不是阈值，是《资产评估法》第 27 条写死的法定人数——
-- 做成可配参数的后果是某个机构的技术负责人把它改成 1，
-- 于是平台生产出一批**违法的报告**，而系统全程 200、没有任何告警。
--
-- 口径：
--   进 expr_params 的 = 专业判断量，行业里有争议、机构之间确实不同
--                     （容差 0.01 元、离散度 0.20、取舍理由 50 字、案例时点差 365 天、
--                       距离比 0.2、连乘区间 0.6–1.6、召回条数 3、停用词表、复合目的词表）
--   直接进 expr 的   = 法条/准则写死的常量（签名 ≥ 2、四类依据 = 4、受限披露 = 3 段）
--                     以及**法条给的红线**（R46 的 0.90 是国资委令 12 号第 22 条，
--                     🔴 但它进 expr_params 而不是进 expr——因为它是**监管红线**不是**执业门槛**，
--                     将来若监管调整，改数据比发版快；且 R46 是 REGULATION 域，
--                     配置页对它要单独加「低于法定值不允许保存」的校验，这件事归 I20）
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 4：clause_ref 归一（承接脚本 06 处置 2，另有四处新增）
--
-- 脚本 06 已经归一了三处（R21 → 第十四条(一)、R29 → 第十四条(十二)、R12 → 第十四条(五)(十三)）。
-- 逐条比对 §4.2.3 的 14 项对应表之后，§11.9 里还有**四处**引用了错的项号或错的法条：
--
--   R02 方法数 ≥ 2      §11.9 写「第十四条(九)」→ 🔴 (九) 是「评估假设」。
--                       §4.2.3 第 7 项「评估方法」的校验规则栏明写「法第 26 条：方法数 ≥ 2 → R02」
--                       → 归一为 第十四条(七)。
--   R08 取舍理由非空    §11.9 写「第十四条(九)」→ 同理归一为 第十四条(七)。
--   R09 结果离散度      §11.9 写「第十四条(九)」→ 离散度是方法结果之间的关系、
--                       最终落进结论 → 归一为 第十四条(七)(十)。
--   R13 签名 ≥ 2        §11.9 写「法第 28 条」→ 🔴 第 28 条讲的是**法定评估须两名「评估师」**，
--                       「至少两名承办评估专业人员签名 + 机构印章」是**第 27 条**（§4.2.1 的硬法条表
--                       与 §4.2.3 第 14 项「法第 27/28 条 → R13」都这么说）
--                       → 归一为 法第 27 条 + 第 28 条。R14 才是单独的第 28 条。
--   R30 报告日          §11.9 写「第十四条(十二)」→ (十二) 是「报告使用限制说明」（R29 的）。
--                       §4.2.3 第 13 项「资产评估报告日 → R30」→ 归一为 第十四条(十三)。
--
-- 🔴 这五处不归一的后果与脚本 06 处置 2 完全一样：clause_ref 解析不到 qlzg_standard_clause，
--    而 G-04 与 I19 的准则条款树都靠这个字符串反查——查不到不报错，只是静默少一条校验。
--    更糟的是 R13/R14 这一对：如果两条都写「第 28 条」，
--    那么 I19 反查「第 27 条由谁在守」会得到空集，
--    而第 27 条恰恰是**所有**评估报告（不只法定评估）的签名要件。
--
-- ⚠️【clause_ref 是单列多值，G-04 的反查必须用 LIKE 不能用 =】
--   方案自己就把 clause_ref 写成「法 第 3 条 + 第 28 条」这种多值串（§11.9 R14），
--   而 DDL 的 idx_clause_ref 注释写的是「G-04 反查『这条准则条款由哪些规则在守』用」。
--   一个 varchar 列存多值 + 一个 B-Tree 索引 = 反查只能 LIKE '%…%'，索引失效。
--   本脚本保持方案的多值写法（评审时人要读得懂），
--   🔴 但把这件事记在这里：如果 I19 落地后 G-04 的反查成为热点，
--      正确修法是加一张 qlzg_review_rule_clause 关联表，**不是**把 clause_ref 拆成单值
--      ——拆成单值会丢掉「R14 同时依据第 3 条和第 28 条」这个事实，
--      而这个事实正是 R14 与 R13 的区别所在。
--
-- 🔴【ORG_INTERNAL 域的规则没有外部条款依据，G-04 必须跳过它们】
--   R04 的 clause_ref 是「机构编号制度（§4.7 优先级 6）」，这是一个**方案内部指针**，
--   在 qlzg_standard_clause 里永远查不到。这是对的：law_domain=ORG_INTERNAL 的定义就是
--   「机构自己的制度」，它没有外部法源。
--   所以 G-04「找不到依据的规则应该删掉」（§4 章首）这条纪律，
--   🔴 必须排除 law_domain='ORG_INTERNAL' 的行，否则 R04 会在 I19 上线当天被判为「应该删掉」。
--   同理 R10 的依据是「§7.2 闸 B」——那是产品自己的闸口定义，也不是法源，
--   但它的 law_domain 是 SPEC（专业规范），所以 G-04 会查它。
--   🔴 处置：R10 的 clause_ref 保留方案原文，但 I19 的 G-04 实现必须允许
--      「clause_ref 指向方案章节」这一类（判据：字符串里含「§」），
--      或者在 qlzg_standard_clause 里为闸 A/B/C/D 各建一行 tenant_id=0 的**产品内部规范**条款。
--      两条路都行，但必须选一条——不选的结果是 R10 在 I19 上线当天静默失效。
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 5：enabled 口径 —— 38 开 / 10 关（方案里「MVP 32 条」的算术是错的）
--
-- §11.9 表头写「MVP 落地 32 条 = R01–R30 + R47/R48」。
-- 但同一节的 C 组标题写的是「R31/R34/R35/R36 属 MVP，R32/R33 属 MVP，R37 在 I17」
-- ——即 R31–R36 六条**全部**属 MVP。两处对不上，差 6 条。
--
-- 按「迭代」列裁：R31/R32/R33/R47/R48 标 I2，R34/R35/R36 标 I3，
-- 而 §15.1 的 MVP 就是 I0→I1→I29→I2→I3→I4→I5→I6，I2 与 I3 都在里面。
-- 🔴 所以「32」是 V4 遗留的算术（V4 到 R46 为止，MVP 是 R01–R30 共 30 条，
--    V4 新增 R47/R48 后变成 32），它**漏加了 C 组**，而 C 组标题是 V5 自己写的、更具体。
--
-- 采 C 组标题与迭代列（两处一致），得 MVP = R01–R36 + R47/R48 = **38 条**。
--
-- 【为什么这件事值得较真】
--   R31（案例可追溯）与 R47（手动案例披露）、R48（召回不足）是一组的：
--   §11.9 F 组自己说 R47/R48 是「§1.4 手动录入能力的必要配套」。
--   而 R31 判的是「被选用的案例有没有 origin_url 或 snapshot_file_id」——
--   🔴 手动录入的案例恰恰最容易两者都没有。
--   如果按「32 条」把 R31 关掉、只留 R47/R48，
--   结果是：手动录两条案例 → R48 命中（召回 < 3）→ 走受限披露 → 出稿，
--   而那两条案例**没有任何可追溯来源**，30 年后档案里查不到它们从哪来。
--   这正是 §1.9 反复强调的「溯源必须存原文快照，不存指针」要防的事。
--   所以 R31 必须与 R47/R48 同时启用，「32 条」不能照抄。
--
-- 【enabled 的口径】
--   enabled = 1：R01–R36、R47、R48（38 条）。
--     🔴 I0 就把它们全开是安全的：MVP 的迭代顺序里 I2（案例）、I3（测算）、I4（成稿）
--        都排在 I5（规则引擎）之前，所以引擎第一次真正跑起来的时候，
--        这 38 条依赖的事实全都已经存在了。
--   enabled = 0：R37–R46（10 条）。它们的迭代是 I17/I18/I20/I21/I22，全在 MVP 之外。
--     🔴 非 MVP 的规则**也要在 I0 灌进来**、只是 enabled=0，理由是 rule_code 的稳定性：
--        qlzg_review_run.rule_code 是裸 varchar 引用（见脚本 05 的 uk_rule_code 注释），
--        档案要能回答「这份报告当时是按哪一版规则集判的」。
--        如果等到 I17 再 INSERT，那 R37 在 2026 年的档案里是「不存在」，
--        在 2028 年的档案里是「未命中」——同一条规则码跨了两个语义。
--        先灌后开，rule_code 的含义从第一天起就是唯一的。
--     ⚠️ 各迭代上线时**只翻 enabled，不要重新 INSERT**（INSERT 会撞 uk_rule_code）。
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 6：message_template 的占位符语法 = ${事实变量名}，与 expr 同一份 env
--
-- §11.9.1 纪律 3 要求 hit_detail「必须含判定用到的原始数值与阈值」，
-- 举的例子是「总价 1,090,000.00 ≠ 单价 12,206.05 × 面积 89.30 = 1,090,000.27，容差 0.01」。
-- 要产出这句话，模板必须能取到 expr 用到的**同一批**变量。
--
-- 所以约定：message_template / suggestion_template 里的 ${x.y.z} 与 ${p.k}
-- 由引擎拿**求值 expr 时用的那个 env**去解析，解析不到就原样留着 ${x.y.z}
-- 🔴 而不是替换成空串——留着至少能看出是哪个变量没供上，替换成空串则看起来像文案写错了。
-- 这条纪律的意义在于：expr 与 hit_detail 共用一份 env，
-- 就不可能出现「判定用了 A 值、展示给评估师的是 B 值」——
-- 那会让评估师照着 B 值改，改完仍然命中 A，然后得出「这规则是坏的」的结论。
--
-- -------------------------------------------------------------------------------------
-- 🔴 处置 7：JSON_TABLE 的列是 utf8mb4_0900_ai_ci，与 qlzg 表比对必须显式 COLLATE
--
-- 本脚本的自检 1.6 第一版直接写 `jt.rule_code NOT IN (SELECT rule_code FROM qlzg_review_rule)`，
-- 跑出来是：
--   ERROR 1267 (HY000): Illegal mix of collations
--     (utf8mb4_0900_ai_ci,IMPLICIT) and (utf8mb4_unicode_ci,IMPLICIT) for operation '='
--
-- 原因是 MySQL 8 的 JSON_TABLE 输出列**不继承库的默认排序规则**，
-- 它一律用服务器默认的 utf8mb4_0900_ai_ci；而 ainb-professional-init 的库默认是
-- utf8mb4_unicode_ci，qlzg 的 48 张表也都显式声明了 unicode_ci（与库默认一致）。
-- 两个 IMPLICIT 排序规则相遇，MySQL 不挑一个，直接报错。
--
-- 🔴【为什么这件事要写进种子脚本的头部，而不是就地改掉算完】
--   因为 qlzg 有**六列 JSON** 是产品的事实源，早晚都要被 JSON_TABLE 拆开用：
--     qlzg_category.section_schema / param_schema / case_recall_layers / case_score_weights
--     qlzg_standard_clause.bound_rule_codes / bound_field_keys
--   拆它们的迭代正好是 I4（模板设计器按 section_schema 铺章节）、
--   I5（规则引擎按 param_schema 判 field_kind）、I19（条款树按 bound_rule_codes 反查）。
--   而在 Java 侧，MyBatis 拼出来的 SQL 一样会撞 1267——
--   🔴 且它撞的位置是**运行时的某一次查询**，不是启动期，
--   表现为「某个报告打开就 500」，日志里是一句 1267，
--   排查的人第一反应会是「数据脏了」而不是「排序规则不一致」。
--
-- 【口径】凡 JSON_TABLE 的列要与 qlzg 表的 varchar 列比较，一律写成
--         `jt.xxx COLLATE utf8mb4_unicode_ci <op> ...`
--         （COLLATE 是后缀运算符，优先级高于 NOT IN / = / LIKE，不用加括号）
--         🔴 不要用 `CONVERT(x USING utf8mb4)` 绕过：它会把列变成 utf8mb4 的**默认**排序规则，
--            而「默认」取决于连接参数 collation_connection，
--            等于把一个确定的错误换成一个随连接串漂移的错误。
--
-- ⚠️【顺带查出来的既有事实，本脚本不动它】
--   ainb-professional-init 的 212 张表用了**三种**排序规则：
--     utf8mb4_unicode_ci  127 张（含 system_menu、infra_file、ai_knowledge_segment、全部 qlzg_*）
--     utf8mb4_0900_ai_ci   44 张（🔴 含 sys_resource / sys_grant / sys_rule / sys_subject /
--                                    sys_subject_member / sys_slot_mapping，其余 38 张是 test_* 代码生成样例）
--     utf8mb3_bin          41 张（全部 act_* / flw_*，Flowable 自建）
--   这不是本次改造引入的，也不打算在这里修：把权限子系统那 6 张表转排序规则要重建
--   permission 列上的索引，而那个子系统刚刚做完塌缩迁移（见 PermissionDriftDetector 的类注释），
--   在种子脚本里顺手 ALTER 它的 blast radius 远大于收益。
--   🔴 但它给 qlzg 留下两条必须遵守的边界：
--     ① §11.9.1 纪律 5「规则引擎永不 join act_*」因此多了一条硬理由——
--        act_* 是 utf8mb3_bin，与 qlzg 的 utf8mb4 列做字符串比较**必然** 1267，
--        不只是「Flowable 升级会炸」那么抽象。R30 读 qlzg_review.l1_*/l2_*/l3_* 冗余列，合规。
--     ② qlzg 侧任何要拿 permission 串与 sys_resource 比对的 SQL（目前没有，
--        权限判定全在 Java 层）都必须显式 COLLATE。
-- =====================================================================================

SET NAMES utf8mb4;

-- -------------------------------------------------------------------------------------
-- 幂等：重跑本脚本不产生重复行，也不丢已有行。用 INSERT … ON DUPLICATE KEY UPDATE，
-- 撞的是 uk_rule_code（脚本 05，rule_code 全局唯一）。
--
-- 🔴【第一版写的是「先软删 tenant_id=0 的旧行，再整批 INSERT」，跑第二次就炸】
--   ERROR 1062 Duplicate entry 'R01' for key 'qlzg_review_rule.uk_rule_code'
--   原因：uk_rule_code 是 rule_code 单列唯一索引，**不含 deleted**。
--   软删只是把 deleted 置 1，那一行仍然占着 'R01' 这个键，新行插不进去。
--   而唯一索引不含 deleted 是**对的**、不该改：
--   qlzg_review_run.rule_code 用裸 varchar 引用规则码，
--   一旦允许「同一个码有一行活的 + 一行死的」，
--   任何按 rule_code 反查规则定义的代码都要先想清楚该拿哪一行——
--   而它想不清楚的时候会拿 get(0)，也就是 id 小的那行，也就是**已软删的旧行**。
--   那意味着复核判定按旧 expr 跑、而配置页显示新 expr，两边都对不上，且全程不报错。
--
-- 🔴【连带纠正第一版注释里的一个错说法】
--   第一版写「deleted=1 的旧行要留着，以便回答『这条规则在某个时间点上的 expr 是什么』」。
--   这句话在上面那个索引下**根本做不到**：同一个 rule_code 只能有一行 deleted=1，
--   改两次就撞键，历史只留得下最后一次。
--   而「规则集的历史版本」本来也不是这张表的职责——qlzg_review.rule_set_version
--   存的就是「这份报告当时按哪一版规则判的」（脚本 05 该列注释），
--   版本内容的事实源是**入 git 的这些增量脚本**，不是表里的死行。
--   所以本脚本不留死行：ON DUPLICATE KEY UPDATE 就地更新，id 保持稳定。
--
-- 🔴 ON DUPLICATE KEY UPDATE 只更新可变列，**不动 id / creator / create_time / tenant_id**：
--   id 稳定意味着配置页的书签、以及任何按 id 引用规则的地方在重灌之后仍然有效；
--   create_time 不刷意味着「这条规则是什么时候第一次进平台的」这个事实不被重灌抹掉。
--   ⚠️ 用的是 MySQL 8.0.19+ 的行别名语法（AS src），不是已废弃的 VALUES(col)——
--      本机 8.0.46，VALUES(col) 仍能跑但每次刷一条 deprecation warning，
--      而 48 行 × 12 列 = 576 条 warning 会把真正的错误淹掉。
-- -------------------------------------------------------------------------------------
INSERT INTO `qlzg_review_rule`
(`rule_code`, `rule_name`, `description`, `law_domain`, `clause_ref`, `severity`,
 `expr`, `expr_params`, `target_kind`, `message_template`, `suggestion_template`,
 `enabled`, `sort`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
VALUES

-- =====================================================================================
-- A 组 R01–R12：报告结构与结论自洽（12 条，全部启用）
-- =====================================================================================

('R01', '报告 14 项内容齐备',
 '章节树逐节点比对品类绑定的 section_schema，缺任一必填节点即命中。hit_detail 须列出缺失的节点码与标题。',
 'STANDARD', '中评协〔2018〕35号 第十四条', 'BLOCK',
 'sections.missingRequiredCount == 0',
 NULL,
 'REPORT',
 '报告缺少 ${sections.missingRequiredCount} 个必填章节：${sections.missingRequiredCodes}',
 '按「资产评估报告」第十四条补齐缺失章节。🔴 不允许用空节占位——R28 会把空节单独判出来。',
 1, 10, '1', NOW(), '1', NOW(), b'0', 0),

('R02', '评估方法数 ≥ 2',
 '《资产评估法》第 26 条：除准则只允许一种方法外，应当选择两种以上评估方法并综合分析。计数口径为 qlzg_calculation 中 status <> STALE 的行。🔴 「准则只允许一种方法」的例外不走 expr，走 §11.9.1 纪律 4 的豁免（waived + waived_by + waive_reason 三列同时非空，且只有技术负责人能豁免），且豁免理由必须同时写进「特别事项说明」由 R28 兜住。',
 'STANDARD', '资产评估法 第 26 条；中评协〔2018〕35号 第十四条(七)', 'BLOCK',
 'calc.activeMethodCount >= 2',
 NULL,
 'CALC',
 '有效测算方法只有 ${calc.activeMethodCount} 种（已排除 STALE），法定要求至少 2 种',
 '补一种方法（收益法或成本法），或在「特别事项说明」写明只用一种方法的准则依据后由技术负责人豁免。',
 1, 20, '1', NOW(), '1', NOW(), b'0', 0),

('R03', '地名/小区名/坐落全文一致',
 '抽 subject.attrs 的坐落串，对全文做归一化（全半角、空格、「号楼」vs「#」）后比对，统计归一化之后仍然不同的变体数。命中时 hit_detail 须列出每个变体及其出现位置。',
 'SPEC', 'GB/T 50291 报告用字规范', 'BLOCK',
 'report.locationVariantCount <= 1',
 NULL,
 'REPORT',
 '坐落/小区名在全文出现 ${report.locationVariantCount} 种不同写法',
 '统一为权证上的坐落表述。🔴 归一化之后仍不一致才算命中，所以「XX路1号」与「ＸＸ路１号」不会误报。',
 1, 30, '1', NOW(), '1', NOW(), b'0', 0),

('R04', '报告编号唯一且合规',
 '正则来自 qlzg_org.report_no_pattern（机构内部制度，§4.7 优先级 6）。🔴 唯一性查全库且含 VOIDED 报告——作废号不得复用，否则两份不同报告在档案里同号。reportNoDuplicateCount <= 1 是因为报告自己那一行也会被数进去。',
 'ORG_INTERNAL', '机构编号制度（§4.7 优先级 6）', 'BLOCK',
 'report.reportNoMatchesPattern && report.reportNoDuplicateCount <= 1',
 NULL,
 'REPORT',
 '报告编号 ${report.reportNo} 不符合机构编号规则，或已被 ${report.reportNoDuplicateCount} 份报告占用（含已作废）',
 '按机构编号制度重新取号。作废报告的编号永久保留，不得复用。',
 1, 40, '1', NOW(), '1', NOW(), b'0', 0),

('R05', '章节树与 section_schema 一致',
 'qlzg_report_section 的树结构与报告绑定版本的 section_schema 逐节点比对顺序、层级、编号。与 R01 的区别：R01 查「缺不缺」，R05 查「对不对位」——节点都在但顺序错了、层级挂错了，R01 过而 R05 不过。',
 'STANDARD', '中评协〔2018〕35号 第十四条', 'BLOCK',
 'sections.treeMismatchCount == 0',
 NULL,
 'REPORT',
 '章节树与绑定的 section_schema（${category.schemaVersion}）有 ${sections.treeMismatchCount} 处不一致',
 '用「按模板重排章节」功能归位，或手工调整层级与顺序。',
 1, 50, '1', NOW(), '1', NOW(), b'0', 0),

('R06', '金额自洽（总价 = 单价 × 面积）',
 '🔴 比对的是 qlzg_report_field 里的**渲染值**，不是 calc_result 的原始值——防的正是「算得对、抄错了」。三个字段键（total_price / unit_price 为 scope=REPORT_FIELD，building_area 为 scope=SUBJECT_ATTR 但由 S03 的 field_keys 声明进正文）在脚本 06 的 param_schema 里都是 required=true，与测算参数是两套键，刻意不共用。🔴 三个 rendered 值由 loader 保证存在：任一缺失即按处置 2 纪律 (a) 让整个复核运行 FAILED，不默认成 0——默认成 0 会让「总价 = 单价 × 0」在总价也是 0 时判成通过。',
 'SPEC', 'GB/T 50291；中评协〔2018〕35号 第十四条(十)', 'BLOCK',
 'math.abs(fields.total_price.rendered - fields.unit_price.rendered * fields.building_area.rendered) <= p.tolerance',
 '{"tolerance": 0.01}',
 'FIELD',
 '总价 ${fields.total_price.rendered} ≠ 单价 ${fields.unit_price.rendered} × 面积 ${fields.building_area.rendered} = ${calc.recomputedTotalPrice}，容差 ${p.tolerance}',
 '核对报告正文里的三个数：多数情况是单价按四舍五入后的值抄进了正文，而总价用的是未舍入的乘积。',
 1, 60, '1', NOW(), '1', NOW(), b'0', 0),

('R07', '大小写金额一致',
 '中文大写金额解析回数值与小写比对。🔴 解析失败也算命中（如「壹佰贰拾叁万」缺「元整」）——解析不出来意味着这个金额无法被机器复核，而它偏偏是报告里法律效力最强的那个数。',
 'SPEC', 'GB/T 50291 报告用字规范', 'BLOCK',
 'fields.amount_in_words.parseOk && fields.amount_in_words.matchesNumeric',
 NULL,
 'FIELD',
 '总价大写「${fields.amount_in_words.rendered}」与小写 ${fields.total_price.rendered} 不一致，或大写格式无法解析',
 '用「重新生成大写金额」按小写值回填。大写金额必须完整（含「元整」/「元」结尾）。',
 1, 70, '1', NOW(), '1', NOW(), b'0', 0),

('R08', '多方法取舍理由非空',
 '🔴 不允许「经综合分析确定」这类空话：停用词表命中且无其他实质内容即视为空。banPhrases 走 expr_params，机构可以加自己的口头禅。',
 'STANDARD', '资产评估法 第 26 条；中评协〔2018〕35号 第十四条(七)', 'BLOCK',
 'calc.determinationReasonLen >= p.minLen && !calc.determinationReasonBanOnly',
 '{"minLen": 50, "banPhrases": ["经综合分析", "综合确定"]}',
 'CALC',
 '多方法取舍理由为空或只有套话（当前 ${calc.determinationReasonLen} 字，要求 ≥ ${p.minLen} 字）',
 '写明为什么采信某一法、为什么不采信另一法：通常是某一法的假设在本标的上不成立（如收益法缺可靠租金证据）。',
 1, 80, '1', NOW(), '1', NOW(), b'0', 0),

('R09', '方法结果离散度超阈值',
 '🔴 只 WARN 不 BLOCK——离散度大是专业判断问题，机器无权否决一份报告。这是 §4.7 优先级 3 与「机器不签字」两条原则的共同落点。',
 'STANDARD', '中评协〔2018〕35号 第十四条(七)(十)', 'WARN',
 'calc.deviationRate <= p.threshold',
 '{"threshold": 0.20}',
 'CALC',
 '两法结果相差 ${calc.deviationRateText}（阈值 ${p.threshold}）',
 '请说明是否有一法的假设不成立。差异本身不是错误，但不解释差异是。',
 1, 90, '1', NOW(), '1', NOW(), b'0', 0),

('R10', '占位符全闭合（闸 B 出稿期）',
 '两条判据同时成立：qlzg_report.placeholder_remaining == 0，且全文正则扫 {{xxx}} / {xxx} 无残留。🔴 clause_ref 指向的是产品自己的闸口定义（§7.2 闸 B）而非法源，G-04 的处理见本脚本头部处置 4 末段。',
 'SPEC', '§7.2 闸 B（产品内部闸口定义）', 'BLOCK',
 'report.placeholderRemaining == 0 && report.placeholderScanHits == 0',
 NULL,
 'REPORT',
 '仍有 ${report.placeholderRemaining} 个模板占位符未闭合（全文扫描另发现 ${report.placeholderScanHits} 处残留）',
 '在报告编辑器里搜「{{」逐个补齐。占位符残留是出稿后被退回最常见的原因。',
 1, 100, '1', NOW(), '1', NOW(), b'0', 0),

('R11', '测算结果非 STALE',
 '🔴 这条规则的价值全在「自动标记」上，规则本身只是一行判断：参数快照或案例集一变，引擎自动把相关测算标 STALE。所以实现顺序是先做自动标记（I3），再开这条规则；标记不做，这条规则永远为空真。',
 'SPEC', '资产评估法 第 26 条', 'BLOCK',
 'calc.staleCount == 0',
 NULL,
 'CALC',
 '有 ${calc.staleCount} 项测算已失效（其依赖的参数快照或案例集在测算之后被修改过）',
 '重新运行受影响的测算。🔴 不要手工把 STALE 改回去——那条测算的输入已经不是报告里现在的输入了。',
 1, 110, '1', NOW(), '1', NOW(), b'0', 0),

('R12', '基准日 ≤ 报告日，且间隔在阈值内',
 'clause_ref 已按脚本 06 处置 2 归一为 (五)(十三)：评估基准日 = 第 5 项，资产评估报告日 = 第 13 项。超期提示「评估更新」，对应国资委令 12 号第 21 条的实务惯例。',
 'STANDARD', '中评协〔2018〕35号 第十四条(五)(十三)', 'BLOCK',
 'report.baseDateNotAfterReportDate && report.reportToBaseDays <= p.maxDays',
 '{"maxDays": 180}',
 'REPORT',
 '评估基准日 ${report.baseDate} 与报告日 ${report.reportDate} 的关系不成立，或间隔 ${report.reportToBaseDays} 天超过 ${p.maxDays} 天',
 '基准日晚于报告日是逻辑错误，必须改；间隔超期则需要做评估更新或重新确定基准日。',
 1, 120, '1', NOW(), '1', NOW(), b'0', 0),

-- =====================================================================================
-- B 组 R13–R30：法定要件、数值口径与人工确认（18 条，全部启用）
-- =====================================================================================

('R13', '签名人数 ≥ 2 且证书在报告日有效',
 '🔴 clause_ref 已按本脚本处置 4 归一：「至少两名承办评估专业人员签名 + 机构印章」是**第 27 条**，第 28 条讲的是法定评估的资质类型（那是 R14）。🔴 证书有效期用**报告日**判定而不是当前日：出稿时有效、复核时已过期是真实会发生的场景，用当前日会把一批合法报告判成非法。签名人数 2 是法定常量，🔴 不进 expr_params（见处置 3）。',
 'LAW', '资产评估法 第 27 条 + 第 28 条', 'BLOCK',
 'signs.signerCount >= 2 && signs.certExpiredAtReportDateCount == 0',
 NULL,
 'REPORT',
 '签名人数 ${signs.signerCount}（法定 ≥ 2），其中 ${signs.certExpiredAtReportDateCount} 人的证书在报告日 ${report.reportDate} 已过期',
 '补足签名人，或换证书在报告日有效的评估专业人员。🔴 不得把报告日往前挪到证书有效期内——那是 R30 要判的倒签。',
 1, 130, '1', NOW(), '1', NOW(), b'0', 0),

('R14', '法定评估签名人均为「评估师」',
 '🔴「评估师」与「评估专业人员」是两个不同的资质概念（法第 28 条 vs 第 27 条）。判定用冗余列 can_sign_statutory（= cert_type=APPRAISER AND cert_valid_until > today），单表可判。非法定项目放宽到 PROFESSIONAL / REAL_ESTATE_APPRAISER。',
 'LAW', '资产评估法 第 3 条 + 第 28 条', 'BLOCK',
 '!project.isStatutory || signs.nonAppraiserSignerCount == 0',
 NULL,
 'REPORT',
 '本项目为法定评估，但有 ${signs.nonAppraiserSignerCount} 名签名人不具备「评估师」资质',
 '法定评估必须由至少两名**评估师**签名（不是「评估专业人员」）。换签名人，或经委托方确认后把项目改为非法定评估——后者会改变档案保存年限（30 年 → 15 年）。',
 1, 140, '1', NOW(), '1', NOW(), b'0', 0),

('R15', '数值型字段 source_type ≠ AI（闸 A 的规则镜像）',
 '🔴 闸 A 在写入路径 throw，R15 在复核期再查一遍——双保险，因为闸 A 可能被后来的代码路径绕过（新增的批量导入、脚本回填）。field_kind 取 AMOUNT/RATE/AREA/COUNT/DATE 五类。',
 'LAW', '资产评估法 第 26 条', 'BLOCK',
 'fields.numericAiSourceCount == 0',
 NULL,
 'FIELD',
 '有 ${fields.numericAiSourceCount} 个数值型字段的来源仍标为 AI：${fields.numericAiSourceKeys}',
 '逐个核对并改判来源。🔴 数值必须由评估师负责，AI 只能提供文本草稿——这条是「AI 不签字」在字段层的落点。',
 1, 150, '1', NOW(), '1', NOW(), b'0', 0),

('R16', '标红字段全部已确认',
 '🔴 不提供批量采纳（§11.7.2）：批量采纳等于把「人工确认」这个动作变成一次点击，而它的法律意义恰恰在于逐个看过。所以这条规则命中的数量会随着字段数线性增长，这是设计意图不是缺陷。',
 'LAW', '资产评估法 第 26 条', 'BLOCK',
 'fields.unconfirmedNeedConfirmCount == 0',
 NULL,
 'FIELD',
 '还有 ${fields.unconfirmedNeedConfirmCount} 个标红字段未确认',
 '在报告编辑器里逐个确认标红字段。不提供「全部采纳」。',
 1, 160, '1', NOW(), '1', NOW(), b'0', 0),

('R17', '缺件已写入「假设和限制条件」',
 '🔴 是「强制披露」而不是「阻断出稿」——现实中委托方经常拖资料，报告要先出（§11.1 的推导）。披露位置的口径：§11.9 写的是房地产术语「假设和限制条件」（GB/T 50291 第 8.0.2 条第 ⑤ 项），在统一 Schema 上映射为 S09 评估假设 + S12 报告使用限制说明（见 §4.2.3「最重要的建模决定」）；🔴 具体查哪几节由 loader 按品类的 section_schema 解析，expr 只看聚合计数，这样换品类不用改规则。',
 'STANDARD', '中评协〔2018〕35号 第七条；GB/T 50291 报告四性', 'BLOCK',
 'materials.missingUndisclosedCount == 0',
 NULL,
 'SECTION',
 '有 ${materials.missingUndisclosedCount} 项缺失资料未在「假设和限制条件」中披露：${materials.missingUndisclosedCodes}',
 '把每一条缺件写进假设与限制条件。披露文本从话术库取（phrase_type=DISCLOSURE），不要自己组织语言。',
 1, 170, '1', NOW(), '1', NOW(), b'0', 0),

('R18', '面积口径一致',
 '全文出现的面积值必须都能对应到声明的口径（建筑面积/套内建筑面积/使用面积）。混用（正文写建筑面积、成果表写套内）→ 列出冲突位置。',
 'SPEC', 'GB/T 50291 面积口径', 'BLOCK',
 'fields.areaTypeConflictCount == 0',
 NULL,
 'FIELD',
 '面积口径有 ${fields.areaTypeConflictCount} 处冲突：${fields.areaTypeConflictDetail}',
 '在报告开头声明本报告统一使用的面积口径，并把所有面积值换算到该口径。',
 1, 180, '1', NOW(), '1', NOW(), b'0', 0),

('R19', '单价与面积口径匹配',
 '单价 = 总价 / 面积，且面积口径与单价口径一致。🔴 案例单价的口径也要一并校验（qlzg_case.area_type）——口径不同的案例必须先换算才能进比较法，否则修正系数会替口径差异背锅，而那个差异可能有 20% 以上。',
 'SPEC', 'GB/T 50291 面积口径', 'BLOCK',
 'fields.unitPriceAreaTypeMismatchCount == 0',
 NULL,
 'FIELD',
 '单价与面积口径不匹配 ${fields.unitPriceAreaTypeMismatchCount} 处（含可比案例的口径差异）',
 '把案例单价换算到标的的面积口径后再进比较法，并在修正说明里写明换算过程。',
 1, 190, '1', NOW(), '1', NOW(), b'0', 0),

('R20', '抵押报告含「变现能力分析」+「风险分析」两节',
 '🔴 这是 MVP 选抵押估价的结构化红利（§4.1）：两节内容高度模板化，话术库命中率最高。🔴 品类码用全称 REAL_ESTATE_MORTGAGE_RESIDENTIAL（§10.2），不用 §11.9 表里的简写 RE_MORTGAGE——五张表都以裸 varchar 引用它，两种拼法会让每一次相等判断都变成一次猜测。两节在 section_schema 里是 S07A / S07B（脚本 06，sort 76/77）。',
 'SPEC', 'GB/T 50291 抵押估价专属章节', 'BLOCK',
 'category.categoryCode != ''REAL_ESTATE_MORTGAGE_RESIDENTIAL'' || (sections.S07A.textLen > 0 && sections.S07B.textLen > 0)',
 NULL,
 'SECTION',
 '抵押估价报告必须包含「变现能力分析」与「风险分析」两节且正文非空（当前 S07A=${sections.S07A.textLen} 字，S07B=${sections.S07B.textLen} 字）',
 '变现能力分析写通用性/独立使用性/可分割性/开发价值/变现费用与税金；风险分析写市场风险/信用风险/流动性风险。两节都可从话术库取模板。',
 1, 200, '1', NOW(), '1', NOW(), b'0', 0),

('R21', '委托人及报告使用人非空',
 '🔴 clause_ref 已按脚本 06 处置 2 归一为 (一)：§4.2.3 只有 14 项，不存在 (十五)。使用人不得写「不特定第三方」——抵押报告的使用人是委托人与抵押权人，是特定的。',
 'STANDARD', '中评协〔2018〕35号 第十四条(一)', 'BLOCK',
 'project.hasClientId && sections.S01.textLen > 0 && !sections.S01.containsUnspecifiedThirdParty',
 NULL,
 'SECTION',
 '委托人或报告使用人缺失，或使用人写成了「不特定第三方」',
 '写明委托人与其他报告使用人。抵押估价的使用人至少包括委托人与抵押权人。',
 1, 210, '1', NOW(), '1', NOW(), b'0', 0),

('R22', '评估目的唯一',
 '命中「抵押及转让」「抵押或处置」这类复合表述 → BLOCK。复合目的会导致价值类型选择错误（抵押要谨慎价值、转让要市场价值），而 R24 查的正是目的与价值类型的合法组合。compoundPhrases 走 expr_params，机构可以加自己见过的写法。',
 'STANDARD', '中评协〔2018〕35号 第十六条 + 第十四条(二)', 'BLOCK',
 'project.purposeCount == 1 && !sections.S02.containsCompoundPurpose',
 '{"compoundPhrases": ["抵押及转让", "抵押或处置", "抵押及处置", "转让或抵押"]}',
 'SECTION',
 '评估目的不唯一（识别到 ${project.purposeCount} 个目的，或正文出现复合表述）',
 '一份报告只能有一个评估目的。若确实存在两个经济行为，出两份报告。',
 1, 220, '1', NOW(), '1', NOW(), b'0', 0),

('R23', '评估对象及范围非空且与标的一致',
 '「评估对象和范围」节的面积/权证号与 subject.attrs 一致；🔴 范围里的权利类型（出让/划拨/租赁）必须与 subject.attrs.right_type 一致——权利类型直接决定用不用成本法、要不要扣土地出让金。',
 'STANDARD', '中评协〔2018〕35号 第十四条(三)', 'BLOCK',
 'sections.S03.subjectMismatchCount == 0 && !sections.S03.rightTypeMismatch',
 NULL,
 'SECTION',
 '评估对象/范围与标的不一致 ${sections.S03.subjectMismatchCount} 处（权利类型不一致：${sections.S03.rightTypeMismatch}）',
 '核对面积、权证号、权利类型三项与权证原件一致。权利类型不一致时必须以权证为准并说明。',
 1, 230, '1', NOW(), '1', NOW(), b'0', 0),

('R24', '价值类型有定义有理由',
 '三件事缺一不可：①价值类型名称 ②定义 ③🔴**选择理由**（第十八条要求说明理由，实务里最常被漏）。另外 value_type 与 purpose 的合法组合查 qlzg_category.value_type_matrix。',
 'STANDARD', '中评协〔2018〕35号 第十八条 + 第十四条(四)', 'BLOCK',
 'sections.S04.hasValueTypeName && sections.S04.hasDefinition && sections.S04.hasReason && category.valueTypeAllowed',
 NULL,
 'SECTION',
 '价值类型节缺少：名称=${sections.S04.hasValueTypeName} 定义=${sections.S04.hasDefinition} 理由=${sections.S04.hasReason}；与评估目的的合法组合=${category.valueTypeAllowed}',
 '写明价值类型名称、其定义、以及为什么本目的适用该价值类型。抵押估价通常选市场价值或谨慎价值。',
 1, 240, '1', NOW(), '1', NOW(), b'0', 0),

('R25', '四类依据齐备',
 '第二十条要求四类：法律法规依据 / 准则依据 / 权属依据 / 🔴 取价依据。第四类最常被漏，且与 R31（案例可追溯）联动——没有取价依据，案例从哪来就无从交代。四类是准则写死的，🔴 不进 expr_params（见处置 3）。',
 'STANDARD', '中评协〔2018〕35号 第二十条 + 第十四条(六)', 'BLOCK',
 'sections.S06.lawBasisPresent && sections.S06.standardBasisPresent && sections.S06.ownershipBasisPresent && sections.S06.pricingBasisPresent',
 NULL,
 'SECTION',
 '评估依据缺项：法律法规=${sections.S06.lawBasisPresent} 准则规范=${sections.S06.standardBasisPresent} 权属资料=${sections.S06.ownershipBasisPresent} 取价依据=${sections.S06.pricingBasisPresent}',
 '补齐缺失的依据类别。🔴 取价依据最常被漏：它要写清参数与案例从哪来，与 R31/R36 是同一件事的两个面。',
 1, 250, '1', NOW(), '1', NOW(), b'0', 0),

('R26', '程序受限三段披露',
 '触发受限（缺件 / 未实地查勘 / 案例不足 R48）→ 必须同时披露三段：①受限事实 ②对结论的影响 ③采取的替代程序。三段是准则写死的，🔴 不进 expr_params。🔴 三段模板从 qlzg_phrase（phrase_type=DISCLOSURE）取，不让评估师自己组织语言——这是合规风险最高的一段文字。⚠️ 模板文本依赖 qlzg_standard_clause.clause_text，而脚本 06 处置 1 把它留空了：🔴 clause_text 补齐前这条规则能判但不能给出可用的披露文本，不得上线。',
 'STANDARD', '中评协〔2018〕35号 第七条 + 第十四条(八)', 'BLOCK',
 '!report.procedureRestricted || (sections.S08.restrictionFactDisclosed && sections.S08.impactDisclosed && sections.S08.alternativeProcedureDisclosed)',
 NULL,
 'SECTION',
 '本次评估存在程序受限，但三段披露不全：受限事实=${sections.S08.restrictionFactDisclosed} 对结论的影响=${sections.S08.impactDisclosed} 替代程序=${sections.S08.alternativeProcedureDisclosed}',
 '从话术库（phrase_type=DISCLOSURE）取三段模板逐段填写。🔴 三段缺任一则本条命中，不能只写「受限于资料不全」。',
 1, 260, '1', NOW(), '1', NOW(), b'0', 0),

('R27', '评估假设非空且不矛盾',
 '🔴 只 WARN：矛盾检测只做**可判定的那部分**（假设里声明「按现状使用」但测算用了「最高最佳使用」参数）。语义级矛盾检测交给三级审核的人——机器判语义矛盾必然大量误报，而误报的 WARN 会让人学会忽略所有 WARN。',
 'STANDARD', '中评协〔2018〕35号 第十四条(九)', 'WARN',
 'sections.S09.textLen > 0 && sections.S09.contradictionCount == 0',
 NULL,
 'SECTION',
 '评估假设节为空，或与测算参数存在 ${sections.S09.contradictionCount} 处可判定矛盾',
 '补齐评估假设，并核对假设与测算参数是否一致（例如假设按现状使用，测算就不该用最高最佳使用参数）。',
 1, 270, '1', NOW(), '1', NOW(), b'0', 0),

('R28', '特别事项说明非空（无则显式写「无」）',
 '🔴 空节不允许——必须显式写「无特别事项说明」，因为「空白」和「确认过没有」在质询时是完全不同的两件事。这也是 R02 单方法例外的兜底位置。',
 'STANDARD', '中评协〔2018〕35号 第十四条(十一)', 'BLOCK',
 'sections.S11.textLen > 0',
 NULL,
 'SECTION',
 '「特别事项说明」为空（当前 ${sections.S11.textLen} 字）',
 '没有特别事项也要显式写「无特别事项说明」。空白在质询时无法与「漏写」区分。',
 1, 280, '1', NOW(), '1', NOW(), b'0', 0),

('R29', '使用限制说明齐备',
 '🔴 clause_ref 已按脚本 06 处置 2 归一为 (十二)（报告使用限制说明 = 第 12 项；§11.9 写的 (十五) 不存在）。三件：①报告使用范围 ②有效期（自基准日起 1 年，与 R12 联动）③🔴 未经同意不得用于其他用途/不得摘抄引用。',
 'STANDARD', '中评协〔2018〕35号 第十四条(十二)', 'BLOCK',
 'sections.S12.hasScope && sections.S12.hasValidityPeriod && sections.S12.hasNoOtherUseClause',
 NULL,
 'SECTION',
 '报告使用限制说明缺项：使用范围=${sections.S12.hasScope} 有效期=${sections.S12.hasValidityPeriod} 不得他用=${sections.S12.hasNoOtherUseClause}',
 '三项都要写。有效期自评估基准日起 1 年（与 R12 的 180 天间隔限制联动）。',
 1, 290, '1', NOW(), '1', NOW(), b'0', 0),

('R30', '报告日非空且不早于最后审批日',
 '🔴 clause_ref 已按本脚本处置 4 归一为 (十三)（资产评估报告日 = 第 13 项；§11.9 写的 (十二) 是 R29 的「报告使用限制说明」）。这条防的是「先出报告日期、后补审批」的倒签——实务里非常常见，也是监管检查的重点项。🔴 审批结论由 BPM 监听器冗余回写 qlzg_review.l1_*/l2_*/l3_*，本规则读冗余列，永不 join act_*（§11.9.1 纪律 5）。MVP 不交付三级人审，这些列恒为 NULL，故本条在 MVP 期实际上只判 report_date 非空。',
 'STANDARD', '中评协〔2018〕35号 第十四条(十三)', 'BLOCK',
 'report.hasReportDate && !report.reportDateBeforeLastApproval',
 NULL,
 'REPORT',
 '报告日为空，或报告日 ${report.reportDate} 早于最后一次审批完成日 ${report.lastApprovalDate}',
 '报告日不得早于审批完成日。🔴 需要改的是报告日，不是审批日——把审批日往前挪是倒签。',
 1, 300, '1', NOW(), '1', NOW(), b'0', 0),

-- =====================================================================================
-- C 组 R31–R37：案例、可比与参数依据（R31–R36 启用，R37 在 I17）
-- =====================================================================================

('R31', '每条选用案例可追溯',
 '被 qlzg_case_match.selected=1 的案例，其 qlzg_provenance 至少有 origin_url 或 snapshot_file_id 之一。🔴 批量导入的案例（is_verified=false）共用一个来源文件也算通过，但会在 R47 里被要求披露。🔴 本条必须与 R47/R48 同时启用：手动录入的案例最容易两者都没有，只开 R47/R48 的结果是「走一次受限披露就能出稿，而案例来源永久无从查起」（见本脚本处置 5）。',
 'STANDARD', '中评协〔2018〕35号 第二十条', 'BLOCK',
 'cases.selectedUntraceableCount == 0',
 NULL,
 'CALC',
 '有 ${cases.selectedUntraceableCount} 条被选用的案例既无来源链接也无来源快照文件',
 '为每条案例补 origin_url 或上传来源快照。🔴 存快照而不是只存链接：外部链接一定会失效，而报告要能自证当时依据的是什么。',
 1, 310, '1', NOW(), '1', NOW(), b'0', 0),

('R32', '成交日与基准日之差 ≤ 阈值',
 '🔴 EXPERT_GUIDE → 代码层禁 BLOCK（§4.7 优先级 5，§11.9.1 纪律 2）：1 年是行业惯例不是法律规定，超期案例做时点修正后仍可用。所以本条只能配 WARN，配置页保存 EXPERT_GUIDE + BLOCK 必须直接抛异常。',
 'EXPERT_GUIDE', 'GB/T 50291 案例时点修正；中评协〔2018〕35号 第二十条', 'WARN',
 'cases.maxDealDateDiffDays <= p.maxDays',
 '{"maxDays": 365}',
 'CALC',
 '所选案例中成交日与评估基准日最大相差 ${cases.maxDealDateDiffDays} 天（阈值 ${p.maxDays} 天）',
 '优先换更近的案例；确需保留则做时点修正并在修正说明里写明修正依据与幅度。',
 1, 320, '1', NOW(), '1', NOW(), b'0', 0),

('R33', '空间距离 ≤ 阈值',
 '有坐标 → Haversine 距离 / 标的所在商圈半径 ≤ maxDistanceRatio；无坐标 → 比 district_code。🔴 本条是 48 条里唯一一条命中后有**副作用**的规则：除 WARN 外还要在 qlzg_case_match 里写 score_penalty 自动降权，让它排到候选列表后面但不删除。🔴 副作用在引擎里实现，不在 expr 里——expr 只负责判定，写副作用会让「同一条表达式在 preview 与 commit 下行为不同」，而 §11.9.1 末尾明确要求两者用同一份规则、同一套求值器。降权幅度取自脚本 06 的 case_score_weights。',
 'EXPERT_GUIDE', 'GB/T 50291 同一供需圈', 'WARN',
 'cases.maxDistanceRatio <= p.maxDistanceRatio && cases.districtMismatchCount == 0',
 '{"maxDistanceRatio": 0.2}',
 'CALC',
 '所选案例中最大距离比 ${cases.maxDistanceRatio}（阈值 ${p.maxDistanceRatio}），跨辖区案例 ${cases.districtMismatchCount} 条',
 '优先换同供需圈的案例。命中的案例会被自动降权（score_penalty）排到候选列表后面，但不会删除——是否仍选用由你决定，并需在修正说明里写明区域因素修正幅度。',
 1, 330, '1', NOW(), '1', NOW(), b'0', 0),

('R34', '修正链每步系数齐备且连乘在合理区间',
 'qlzg_calculation.adjustment_chain 的每个 step_order 都有系数值与依据。🔴 连乘积超出 [0.6, 1.6] 说明某一步系数错了——实务中最常见的是「交易情况修正」取 1.5 又把「区域因素」取 1.4，连乘 2.1 明显不合理。区间走 expr_params。',
 'SPEC', 'GB/T 50291 比较法修正', 'BLOCK',
 'calc.adjustmentStepIncompleteCount == 0 && calc.adjustmentChainProduct >= p.min && calc.adjustmentChainProduct <= p.max',
 '{"min": 0.6, "max": 1.6}',
 'CALC',
 '修正链有 ${calc.adjustmentStepIncompleteCount} 步缺系数或缺依据；连乘积 ${calc.adjustmentChainProduct} 超出 [${p.min}, ${p.max}]',
 '逐步核对修正系数与其依据。连乘积越界通常意味着某一步把「修正」当成了「加价」。',
 1, 340, '1', NOW(), '1', NOW(), b'0', 0),

('R35', '折现率/资本化率冻结后变更须有理由',
 'qlzg_param_snapshot 冻结后，若 qlzg_discount_rate.change_reason 为空而值变了 → BLOCK。🔴 同时比对 qlzg_report_version.chain_hash：变更前后的版本必须都能解释。⚠️ chain_hash 随 I30 交付，MVP 期恒为 NULL（见脚本 05 头部），故 chainHashUnexplainedCount 在 MVP 期恒为 0——🔴 loader 必须把「chain_hash 全为 NULL」判为 0 而不是判为「无法解释」，否则本条在 MVP 期会把所有变更过折现率的报告全拦下。',
 'STANDARD', '中评协〔2018〕35号 第十四条(十)；资产评估法 第 26 条', 'BLOCK',
 'params.discountRateChangedWithoutReasonCount == 0 && params.chainHashUnexplainedCount == 0',
 NULL,
 'CALC',
 '折现率/资本化率在冻结后变更 ${params.discountRateChangedWithoutReasonCount} 次而未写理由；版本链有 ${params.chainHashUnexplainedCount} 处无法解释',
 '为每次变更写明理由（市场利率变化、风险判断调整等）。🔴 变更理由要写「为什么原来那个不对」，不是「调整为 X%」。',
 1, 350, '1', NOW(), '1', NOW(), b'0', 0),

('R36', '参数取值有依据',
 '每个进入测算的 qlzg_param_snapshot.source_type 不得为空；若全部关键参数的 source_type 都是 EXPERT_GUIDE → WARN。🔴 本条是 §4.7 优先级的**运行时**体现，与 R32/R33 的**配置期**禁 BLOCK 互补：前者管「用了什么依据」，后者管「依据能不能当门禁」。',
 'STANDARD', '中评协〔2018〕35号 第二十条', 'WARN',
 'params.noSourceTypeCount == 0 && !params.allKeyParamsExpertGuide',
 NULL,
 'CALC',
 '有 ${params.noSourceTypeCount} 个进入测算的参数未标注来源类型；关键参数全部来自专家指引=${params.allKeyParamsExpertGuide}',
 '为每个参数标注 source_type（STANDARD / GOVERNMENT / EXPERT_GUIDE / ORG_INTERNAL / MARKET）。关键参数均来自专家指引时，建议补充政府发布或市场统计数据源。',
 1, 360, '1', NOW(), '1', NOW(), b'0', 0),

('R37', '预测五段齐备且营运资金段存增量非余额',
 '🔴 I17（企业价值收益法）交付，MVP 之外，故 enabled=0。先灌进来的理由是 rule_code 的稳定性（见处置 5）。判定：qlzg_forecast 五段齐备；🔴 营运资金段 item_kind=NWC 的行必须是**增量**（本期 − 上期）——存余额是 DCF 里最隐蔽也最致命的错误，它让企业价值虚高一个数量级。',
 'STANDARD', '评估类第 2 号（五段）；评估类第 1 号（六参数）', 'BLOCK',
 'forecast.segmentMissingCount == 0 && forecast.nwcBalanceInsteadOfDeltaCount == 0',
 NULL,
 'CALC',
 '预测缺 ${forecast.segmentMissingCount} 段；营运资金段有 ${forecast.nwcBalanceInsteadOfDeltaCount} 行存的是余额而不是增量',
 '补齐明确预测期/后续期/永续期等五段。🔴 营运资金必须存增量（本期 − 上期），存余额会让企业价值虚高一个数量级。',
 0, 370, '1', NOW(), '1', NOW(), b'0', 0),

-- =====================================================================================
-- D 组 R38–R44：品类专属方法学（7 条，全部非 MVP，enabled=0）
-- =====================================================================================

('R38', '许可费节省法不适用于所有权转让',
 '🔴 I21（无形资产）交付，enabled=0。method_code=RELIEF_FROM_ROYALTY 且 subject.attrs.right_scope 含「所有权」→ WARN。该法测的是**使用权**价值，用在所有权转让上会系统性低估。',
 'EXPERT_GUIDE', '无形资产评估指导意见', 'WARN',
 '!(include(calc.methodCodes, ''RELIEF_FROM_ROYALTY'') && subject.rightScopeContainsOwnership)',
 NULL,
 'CALC',
 '许可费节省法测的是使用权价值，本标的的权利范围含「所有权」，用该法会低估',
 '所有权转让应改用增量收益法或 MPEEM；若确需保留许可费节省法，须在方法选用节写明理由。',
 0, 380, '1', NOW(), '1', NOW(), b'0', 0),

('R39', '数据资产须识别三类产权',
 '🔴 I21 交付，enabled=0。依据中评协〔2023〕17 号《数据资产评估指导意见》：要求识别**数据资源持有权、加工使用权、产品经营权**三类产权中的哪几类。缺则 BLOCK。',
 'REGULATION', '财会〔2023〕11号；中评协〔2023〕17号 数据资产评估指导意见', 'BLOCK',
 'category.categoryCode != ''DATA_ASSET'' || subject.dataRightKindsDeclaredCount > 0',
 NULL,
 'REPORT',
 '数据资产评估必须声明三类产权（资源持有权/加工使用权/产品经营权）中的哪几类，当前声明 ${subject.dataRightKindsDeclaredCount} 类',
 '在标的属性里勾选本项数据资产涉及的产权类型。三类产权的价值口径不同，不声明就无法选对方法。',
 0, 390, '1', NOW(), '1', NOW(), b'0', 0),

('R40', '关键核心技术须披露参数来源·分析·比较·测算过程',
 '🔴 I21 交付，enabled=0。依据中评协〔2025〕9 号《关键核心技术资产评估指导意见》（2026-03-01 施行，7 章 34 条）：四段齐备性逐段校验，不能只有一段「经测算，价值为 X」。🔴 这是 V5 的窗口期卡位——市面无成熟工具。',
 'REGULATION', '中评协〔2025〕9号 关键核心技术资产评估指导意见', 'BLOCK',
 'category.categoryCode != ''KEY_CORE_TECH'' || subject.coreTechDisclosureMissingCount == 0',
 NULL,
 'SECTION',
 '关键核心技术评估须披露四段（参数来源/分析/比较/测算过程），当前缺 ${subject.coreTechDisclosureMissingCount} 段',
 '逐段补齐。🔴「参数来源」一段要能追到 qlzg_param_snapshot，与 R36 是同一件事。',
 0, 400, '1', NOW(), '1', NOW(), b'0', 0),

('R41', '矿业权收入权益法仅限小型矿山或剩余服务年限 < 5 年',
 '🔴 I22（矿业权）交付，enabled=0。三个条件同时成立才 WARN：用了 MINING_INCOME_EQUITY、矿山规模不是 SMALL、剩余服务年限 ≥ 5。',
 'EXPERT_GUIDE', '矿业权评估指导意见', 'WARN',
 '!(include(calc.methodCodes, ''MINING_INCOME_EQUITY'') && subject.mineScale != ''SMALL'' && subject.remainingServiceYears >= 5)',
 NULL,
 'CALC',
 '收入权益法适用于小型矿山或剩余服务年限 < 5 年；本标的规模=${subject.mineScale}，剩余服务年限=${subject.remainingServiceYears} 年',
 '大中型矿山且剩余年限较长时应改用矿业权 DCF。',
 0, 410, '1', NOW(), '1', NOW(), b'0', 0),

('R42', '森林林龄决定方法',
 '🔴 I22（森林资源）交付，enabled=0。按 subject.attrs.forest_age_class（幼龄林/中龄林/近熟林/成熟林）查合法方法集：成熟林→倒算/市场法；经济林→收益净现值；幼龄林→成本法。用了集合外的方法 → WARN。🔴 合法方法集不进 expr——它是品类知识，应由 loader 从 qlzg_category.method_codes 解析后给出 forestMethodIllegalCount。',
 'EXPERT_GUIDE', '森林资源资产评估指导意见；中评协〔2017〕41号', 'WARN',
 'subject.forestMethodIllegalCount == 0',
 NULL,
 'CALC',
 '林龄为 ${subject.forestAgeClass}，所选方法中有 ${subject.forestMethodIllegalCount} 种不在该林龄的合法方法集内',
 '按林龄换方法：成熟林用市场价倒算法或现行市价法，经济林用收益净现值法，幼龄林用重置成本法。',
 0, 420, '1', NOW(), '1', NOW(), b'0', 0),

('R43', '土地·基准地价版本号必填',
 '🔴 I22 交付，enabled=0。品类含 LAND 且用了基准地价系数修正法 → param_snapshot 里必须有 benchmark_version（如「杭政〔2024〕X 号」）。🔴 基准地价 3–5 年更新一次，不写版本号等于结论无法复核——三年后没人知道当时用的是哪一版地价。',
 'SPEC', '中评协〔2023〕17号 城镇土地估价规程', 'BLOCK',
 '!(category.containsLand && include(calc.methodCodes, ''BENCHMARK_LAND_ADJUSTMENT'')) || params.benchmarkVersionPresent',
 NULL,
 'CALC',
 '使用基准地价系数修正法但未声明基准地价版本号',
 '在参数里填 benchmark_version（发布机关 + 文号 + 年份，如「杭政〔2024〕X 号」）。',
 0, 430, '1', NOW(), '1', NOW(), b'0', 0),

('R44', '设备成新率方法必须写明',
 '🔴 I18（机器设备）交付，enabled=0。品类 = MACHINERY → method_code ∈ {年限法/观察法/修复费用法} 且正文明写了用哪一种。🔴 只写「成新率 65%」不写怎么来的，是设备评估报告最普遍的问题。',
 'SPEC', '机械计〔1995〕1041号；中评协〔2017〕39号', 'BLOCK',
 'category.categoryCode != ''MACHINERY'' || calc.newnessMethodUnstatedCount == 0',
 NULL,
 'SECTION',
 '有 ${calc.newnessMethodUnstatedCount} 处成新率未写明计算方法（年限法/观察法/修复费用法）',
 '写明用的是哪一种成新率方法及其参数（如年限法的已使用年限与经济寿命）。',
 0, 440, '1', NOW(), '1', NOW(), b'0', 0),

-- =====================================================================================
-- E 组 R45–R46：档案与监管衔接（2 条，非 MVP，enabled=0）
-- =====================================================================================

('R45', '归档清单齐备且 chain_hash 校验通过',
 '🔴 I20（档案）交付，enabled=0。qlzg_archive 的清单逐项存在（报告正本/工作底稿/权属资料/测算过程/审批记录）；🔴 重算 chain_hash_at_version 的链式 SHA-256 并与存量比对，任一环节不符 → BLOCK。这是**防篡改**的唯一技术手段，也是法第 29 条「档案保存 ≥ 15 年、法定 ≥ 30 年」能够被自证的前提。',
 'LAW', '资产评估法 第 29 条', 'BLOCK',
 'archive.checklistMissingCount == 0 && archive.chainHashMismatchCount == 0',
 NULL,
 'REPORT',
 '归档清单缺 ${archive.checklistMissingCount} 项；链式哈希有 ${archive.chainHashMismatchCount} 处与存量不符',
 '补齐归档清单项。🔴 哈希不符不是「重新算一遍就好」——它意味着归档内容在归档之后被改动过，必须先查清是谁在什么时候改的。',
 0, 450, '1', NOW(), '1', NOW(), b'0', 0),

('R46', '国资项目核准/备案状态与交易价偏离度已校验',
 '🔴 I20（监管衔接）交付，enabled=0。project.is_state_owned=1 → 核准/备案状态非空 + 基准日起 8 个月内（第 14 条）+ 结果有效期内（第 21 条）+ 🔴 交易价/评估值 ≥ 0.90（第 22 条，< 90% 须暂停交易并生成提示函）。🔴 0.90 是**监管红线**不是执业门槛，所以它进 expr_params（见处置 3 末段），但配置页对 REGULATION 域必须加「低于法定值不允许保存」的校验。',
 'REGULATION', '国资委令第 12 号 第 4/14/21/22 条', 'BLOCK',
 '!project.isStateOwned || (regulatory.approvalStatusPresent && regulatory.withinFilingWindow && regulatory.withinResultValidity && regulatory.priceRatio >= p.minPriceRatio)',
 '{"minPriceRatio": 0.90, "filingMonthsFromBaseDate": 8}',
 'REPORT',
 '国资项目校验未通过：核准/备案状态=${regulatory.approvalStatusPresent}，备案时效内=${regulatory.withinFilingWindow}，结果有效期内=${regulatory.withinResultValidity}，交易价/评估值=${regulatory.priceRatio}（红线 ${p.minPriceRatio}）',
 '🔴 交易价低于评估值 90% 时必须暂停交易并生成提示函（国资委令 12 号第 22 条），不是「提示一下继续走」。',
 0, 460, '1', NOW(), '1', NOW(), b'0', 0),

-- =====================================================================================
-- F 组 R47–R48：V4 新增（2 条，均启用，均在 I2）
-- =====================================================================================

('R47', '手动录入案例须在「特别事项说明」披露来源与取得方式',
 'case_match.selected=1 且 case.source_type=MANUAL → 「特别事项说明」节必须含披露文本（取自 qlzg_phrase，含证据类型、录入人、录入时间）。🔴 披露文本由平台生成、评估师确认，不让他自己写——自己写的披露往往把关键信息（来源是中介口头报价）藏掉。🔴 与 R31 是同一件事的两面：R31 查「有没有来源」，R47 查「有没有告诉读者来源是什么」。',
 'STANDARD', '中评协〔2018〕35号 第二十条 + 第七条 + 第十四条(十一)', 'BLOCK',
 'cases.manualSelectedCount == 0 || sections.S11.manualCaseDisclosedCount >= cases.manualSelectedCount',
 NULL,
 'SECTION',
 '选用了 ${cases.manualSelectedCount} 条手动录入案例，但「特别事项说明」中只有 ${sections.S11.manualCaseDisclosedCount} 条披露',
 '用「生成披露文本」按平台模板逐条披露（含证据类型、录入人、录入时间），确认后再出稿。',
 1, 470, '1', NOW(), '1', NOW(), b'0', 0),

('R48', '可比案例召回 < 3 条须走受限披露或改方法',
 '选了比较法但 count(case_match WHERE selected=1) < minCases → 二选一才放行：① 触发 R26 的三段受限披露；② 改用收益法/成本法（并让 R02 重新判定）。🔴 绝不允许「凑两条就出稿」——这是 §1.4 手动录入能力的**必要配套**：没有 R48，「可以手动录」就变成了「可以随便录两条就出报告」。minCases 走 expr_params（3 是行业惯例不是法条，与 R13 的 2 不同）。',
 'STANDARD', '中评协〔2018〕35号 第七条 + 第十四条(八)；资产评估法 第 26 条', 'BLOCK',
 '!calc.usesMarketComparison || cases.selectedCount >= p.minCases || report.restrictionDisclosed',
 '{"minCases": 3}',
 'CALC',
 '使用市场比较法但只选用了 ${cases.selectedCount} 条案例（要求 ≥ ${p.minCases} 条），且未做程序受限披露',
 '二选一：① 补案例到 ${p.minCases} 条以上；② 走 R26 的三段受限披露；③ 改用收益法或成本法（改完 R02 会重新判定方法数）。',
 1, 480, '1', NOW(), '1', NOW(), b'0', 0)
AS src
ON DUPLICATE KEY UPDATE
    `rule_name`           = src.`rule_name`,
    `description`         = src.`description`,
    `law_domain`          = src.`law_domain`,
    `clause_ref`          = src.`clause_ref`,
    `severity`            = src.`severity`,
    `expr`                = src.`expr`,
    `expr_params`         = src.`expr_params`,
    `target_kind`         = src.`target_kind`,
    `message_template`    = src.`message_template`,
    `suggestion_template` = src.`suggestion_template`,
    `enabled`             = src.`enabled`,
    `sort`                = src.`sort`,
    `updater`             = src.`updater`,
    `update_time`         = NOW(),
    -- 🔴 deleted 也要复位：如果某条规则在库里被人工软删过（配置页删的），
    --    重灌本脚本应当把它救回来——平台预置规则被删掉之后，
    --    qlzg_review_run 里引用该 rule_code 的历史行就再也解释不了自己判的是什么了
    `deleted`             = b'0';

-- -------------------------------------------------------------------------------------
-- 自检（跑完肉眼看这六条的结果，别跳过）
-- -------------------------------------------------------------------------------------

-- 1.1 48 行，rule_code 无重复、R01–R48 无缺号
SELECT COUNT(*)                 AS rule_count,
       COUNT(DISTINCT `rule_code`) AS distinct_code_count,
       SUM(`tenant_id` = 0)      AS platform_preset_count
FROM `qlzg_review_rule`
WHERE `deleted` = b'0';

-- 1.2 🔴 纪律 2 的种子侧自检：EXPERT_GUIDE + BLOCK 必须为 0 行。
--     配置期校验在代码里（REVIEW_RULE_SEVERITY_NOT_ALLOWED），但种子先自己查一遍——
--     如果这一条查出非 0，说明本脚本自己就违反了 §4.7 优先级 5，
--     那么代码里的校验上线当天就会把平台预置规则判成非法。
SELECT `rule_code`, `law_domain`, `severity`
FROM `qlzg_review_rule`
WHERE `deleted` = b'0' AND `law_domain` = 'EXPERT_GUIDE' AND `severity` = 'BLOCK';

-- 1.3 🔴 §11.20.4 铁律 1：expr 不得引用 ext. / ext_json 路径。
--     启动期硬断言（QlzgStartupAssertion）查的是同一件事，但它跑在应用启动时、
--     失败方式是「应用拒绝启动」。这条查在灌数据的时候，失败方式是「一行结果」——
--     便宜得多。期望 0 行。
SELECT `rule_code`, `expr`
FROM `qlzg_review_rule`
WHERE `deleted` = b'0'
  AND (`expr` LIKE '%ext.%' OR `expr` LIKE '%ext_json%');

-- 1.4 没有一条规则是空表达式（§11.9.1 纪律 1：规则是数据不是代码，
--     空 expr 意味着这条规则只能在代码里硬编码，也就违背了纪律 1）
SELECT COUNT(*) AS total, SUM(`expr` IS NULL OR `expr` = '') AS empty_expr
FROM `qlzg_review_rule`
WHERE `deleted` = b'0';

-- 1.5 enabled 分布：期望 38 开 / 10 关（处置 5）
SELECT `enabled`, COUNT(*) AS cnt, GROUP_CONCAT(`rule_code` ORDER BY `rule_code`) AS codes
FROM `qlzg_review_rule`
WHERE `deleted` = b'0'
GROUP BY `enabled`;

-- 1.6 🔴 双向一致性：qlzg_standard_clause.bound_rule_codes 里出现的每一个 R 码，
--     都必须在 qlzg_review_rule 里存在。
--     这条查的是**脚本 06 与脚本 07 之间**的接缝——两个脚本各自都对、合起来对不上，
--     是这批种子最容易出的一类错（例如 06 写了 R49，或把 R13 写成 R14）。
--     后果与 clause_ref 解析不到一样：I19 的准则条款树反查「这条条款由谁在守」得到空集，
--     不报错，只是静默少一条。期望 0 行。
--
-- 🔴 那个 COLLATE 不是装饰，去掉就报
--    ERROR 1267 Illegal mix of collations (utf8mb4_0900_ai_ci,IMPLICIT) and (utf8mb4_unicode_ci,IMPLICIT)
--    ——本脚本第一版就炸在这里，详见头部「处置 7」。
SELECT c.`clause_no`, c.`clause_item`, jt.rule_code AS unknown_rule_code
FROM `qlzg_standard_clause` c,
     JSON_TABLE(c.`bound_rule_codes`, '$[*]' COLUMNS (rule_code VARCHAR(16) PATH '$')) jt
WHERE c.`deleted` = b'0'
  AND c.`bound_rule_codes` IS NOT NULL
  AND jt.rule_code COLLATE utf8mb4_unicode_ci NOT IN
      (SELECT `rule_code` FROM `qlzg_review_rule` WHERE `deleted` = b'0')
ORDER BY c.`clause_no`, jt.rule_code;
