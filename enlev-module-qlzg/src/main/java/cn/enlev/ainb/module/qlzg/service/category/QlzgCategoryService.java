package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;

import java.util.List;
import java.util.Map;

/**
 * 评估品类 Service —— §8.1 五要素的载体，I1 只读
 *
 * <h3>🔴 为什么 I1 没有品类的新增 / 修改接口</h3>
 * 品类是<b>平台预置数据</b>（{@code tenant_id = 0}，脚本 06 灌），
 * 它的五要素（准则包 / 章节子树 / 方法集 / 参数 schema / 案例召回与打分）
 * 是「所有机构一致、30 年不动」的执业口径，改一个 key 要发版
 * （§11.20.4 的判据：改它需不需要发版 —— 需要的属于平台）。
 * 给它开一个 Web 编辑界面等于把「改执业口径」变成「点一下保存」，
 * 而 {@code section_schema} 与 {@code param_schema} 的写法错误<b>不会立刻报错</b>：
 * 少一个 {@code field_keys} 的表现是报告里少一节，少一个 {@code indexed}
 * 的表现是规则读不到属性 —— 都要等到出稿或复核才暴露。
 *
 * <p>所以 MVP 期品类的维护路径是「改脚本 06 → 重跑 → 重启」，
 * 与准则（{@code qlzg_standard}）、复核规则（{@code qlzg_review_rule}）一致。
 * 机构<b>自定义</b>的诉求走 {@code ext_json} + {@code qlzg_field_def}（I29），
 * 那条路径不要求发版，也因此被规则引擎永久排除在外。
 *
 * @author 走进新时代
 */
public interface QlzgCategoryService {

    /**
     * 当前租户可见的品类列表 = 平台预置（{@code tenant_id = 0}）+ 本租户自建
     *
     * @param onlyEnabled 是否只要启用的。立项下拉传 {@code true}，管理页传 {@code false}
     */
    List<QlzgCategoryDO> getVisibleCategoryList(boolean onlyEnabled);

    /**
     * 把当前租户可见的品类按 {@code case_kind} 分组（跳过 {@code case_kind} 为空的品类）
     *
     * <p>🔴 这是全仓<b>唯一</b>一份「{@code case_kind} 怎么翻成人话」的派生逻辑。
     * {@code case_kind} 没有枚举也没有字典表，{@code qlzg_category.case_kind} 就是它唯一的事实来源，
     * 所以它的显示名只能是「共用这个 {@code case_kind} 的品类名连起来」。
     * 名字不好看（「住宅抵押、住宅转让」），但它是<b>真的</b>：评估师看到的就是他机构里实际配了的那几个品类。
     * 自己编一份中文名（比如把 {@code REAL_ESTATE_TRANSACTION} 显示成「不动产成交」）
     * 就是造出第二份口径 —— 而它与品类表漂了的时候不报错，
     * 表现是下拉里有一个选项，选了它导进去的案例一个品类都对不上，于是任何项目都召回不到。
     *
     * <p>两个调用方：
     * <ul>
     *   <li>{@code QlzgCaseImportServiceImpl#loadCaseKinds} —— 案例库类型下拉（还要 {@code categoryCodes}）</li>
     *   <li>{@code QlzgCaseRecallServiceImpl} —— 召回面板上「案例库类型」那一栏的显示名</li>
     * </ul>
     *
     * @param onlyEnabled 是否只要启用的品类。两个调用方都传 {@code true}：
     *                    停用的品类不该继续给案例库类型供名
     * @return {@code case_kind} → 共用它的品类，按 {@code case_kind} 的字典序
     */
    Map<String, List<QlzgCategoryDO>> groupVisibleByCaseKind(boolean onlyEnabled);

    /**
     * {@code case_kind} 的显示名 = 共用它的品类名连起来（「住宅抵押、住宅转让」）
     *
     * <p>查不到时回落成<b>码本身</b>而不是 null：分组只收可见且启用的品类，
     * 所以「品类刚被停用」会让这里查不到，而调用方此时通常已经在渲染别的东西了。
     * 显示名退化成码比显示成空白好 —— 空白会被当成「这一栏坏了」。
     *
     * @return 永不为 null
     */
    String describeCaseKind(String caseKind);

    /**
     * 按品类码取可见品类，取不到抛 {@code CATEGORY_NOT_EXISTS}
     *
     * <p>🔴 入参是 <b>code 不是 id</b>：{@code qlzg_project} / {@code qlzg_task} /
     * {@code qlzg_phrase} / {@code qlzg_feedback} / {@code qlzg_progress_stage}
     * 五张表都用裸 varchar 码引用品类，所以 code 是稳定的业务引用，
     * 而 id 在环境间不一致（种子脚本给的是固定 id，但机构自建品类的 id 各环境不同）。
     */
    QlzgCategoryDO getVisibleCategory(String categoryCode);

    /**
     * 立项前的可用性校验：存在 + 启用
     *
     * <p>🔴 与 {@link #getVisibleCategory} 分成两个方法，因为它们的错误码不同：
     * 查详情查不到是 {@code CATEGORY_NOT_EXISTS}，而用一个已停用的品类立项是
     * {@code CATEGORY_DISABLED} —— 后者要告诉用户「这个品类停用了」，
     * 说「不存在」会让他去检查自己是不是记错了品类名。
     *
     * <p>🔴 停用<b>不影响</b>已立项的项目：存量项目继续按原品类跑，
     * 停用的语义是「不再接新单」。做成「停用即锁死存量项目」的话，
     * 平台方下线一个品类会让所有机构手上正在跑的项目一起卡住，
     * 而那是别人的业务。
     */
    QlzgCategoryDO validateCategoryUsable(String categoryCode);

    /**
     * 取品类的 {@code param_schema}，已解析并按 {@code scope} 过滤
     *
     * <p>🔴 解析时会做 schema 自检，不合法直接抛 {@code CATEGORY_SCHEMA_INVALID}。
     * 刻意在读的时候就炸，而不是等到某个消费方读出一个 null 再静默走另一个分支 ——
     * 「品类定义写错了」的两种表现，前者是一条能定位的报错，后者是三个月后
     * 有人发现「修正链五步系数一直是 1.0」。
     *
     * @param scope 为 null 表示不过滤，返回全部三类
     */
    List<QlzgParamSchemaItem> getParamSchemaItems(String categoryCode, QlzgParamScopeEnum scope);

    /**
     * 取品类的 {@code section_schema}（章节子树），已解析
     *
     * <p>🔴 与 {@link #getParamSchemaItems} 同一条纪律：解析不出来<b>当场抛</b>
     * {@code CATEGORY_SCHEMA_INVALID}，<b>不返回 null</b>。返回 null 的话两个消费方
     * 会各走一条「没有章节树」的分支，而那两条分支的行为相反 ——
     * 模板设计器的闸 B 会<b>跳过</b> sort 交叉检查（静默绿），
     * 报告创建会建出一份<b>一节正文都没有</b>的报告。
     *
     * <p>🔴🔴 本方法<b>刻意不跑</b> {@code sortViolations()}：
     * 那个方法返回<b>清单</b>而不是抛异常，它自己的注释写着理由是
     * 「闸 B 要一次把全部问题报给改品类的人」。在这里抛的话那条理由就作废了 ——
     * 评估师在模板设计器里只会看见一条 {@code CATEGORY_SCHEMA_INVALID}，
     * 而 sort 交叉往往是<b>好几对</b>（一次重排章节号就会连带好几处），
     * 一次报一个等于让他改一轮、重跑一轮、再看见下一个。
     * 报告创建那一侧（{@code QlzgReportServiceImpl#parseSectionSchema}）
     * 仍然自己抛，因为那一刻<b>没有人</b>可以看清单。
     *
     * @return 永不为 null；一棵空树按「品类定义写错了」抛
     */
    QlzgSectionSchema getSectionSchema(String categoryCode);

    /**
     * 取品类 {@code material_checklist}，已解析
     *
     * <p>🔴 返回的是<b>原始清单</b>（含 {@code required} 的多态条件），
     * 不是「当前项目必备的项码集合」。求值条件需要项目与标的事实，
     * 那是 {@code QlzgMaterialService} 的缺件检测（§11.1.4）的职责 ——
     * 把求值放在这里会让品类 Service 依赖项目与标的，
     * 而品类是被依赖方，反过来依赖就成了环。
     */
    List<QlzgMaterialChecklistItem> getMaterialChecklist(String categoryCode);

    /**
     * 取品类 {@code method_codes}，已解析
     */
    QlzgMethodCodes getMethodCodes(String categoryCode);

    /**
     * 取品类 {@code standard_codes}，已解析
     *
     * <p>🔴 返回的是<b>准则码</b>，不是准则行。I19 的 G-04（准则有效性校验）
     * 拿这些码去 join {@code qlzg_standard}；查不到不会报错，只会静默少一条校验
     * （脚本 06 头部约定 2 记着这件事），所以 I19 落地时要补一次闭包自检。
     */
    List<String> getStandardCodes(String categoryCode);

    /**
     * 取品类 {@code case_recall_layers}（§11.2.1 六层召回），已解析并<b>按 {@code layer} 升序</b>
     *
     * <p>🔴 返回的 {@code field} 是<b>事实键</b>（{@code usage} / {@code geo_location} / …），
     * <b>不是</b> {@code qlzg_case} 的列名（那一侧叫 {@code purpose} / {@code location}）。
     * 两侧各自翻译，翻译发生在 {@code QlzgCaseRecallFacts}，见它的类注释。
     *
     * <p>🔴 解析时同样做自检（{@code op} 认不出、软层缺阈值都抛 {@code CATEGORY_SCHEMA_INVALID}），
     * 理由是这两类错误<b>都不会在别处报错</b>：
     * {@code op} 认不出时那一层被跳过（面积窗失效 → 89㎡ 的标的召回进 300㎡ 的案例，
     * 而打分表照样给出一个看着合理的名次）；
     * 软层缺阈值时读到 null，比较恒假，那一层永远不生效，表现完全一样。
     *
     * <p>⚠️ 只<b>读</b>不<b>用</b>：前三层的硬过滤是 {@code QlzgCaseMapper} 里写死的 SQL
     * （只有写死的 WHERE 才用得上索引），所以改这里的 {@code hard} 不会改变过滤行为。
     * 这个限制记在 {@code QlzgRecallLayerOpEnum.EQ} 的注释里。
     */
    List<QlzgCaseRecallLayer> getCaseRecallLayers(String categoryCode);

    /**
     * 取品类 {@code case_score_weights}（§11.2.4 打分表），已解析
     *
     * <p>🔴 {@code items} <b>保持数组顺序</b>，不排序：打分器逐项累加，
     * 而逐项明细要落进 {@code qlzg_case_match.score_detail} 供 30 年后查阅，
     * 顺序即口径（先小区名、后辖区、再时点、再面积……与 §11.2.4 表格的行序一致）。
     *
     * <p>🔴 解析时自检四条：{@code when} 认不出、{@code LE_*} 档的阈值不单调递增、
     * {@code ELSE} 不在末尾、一项里混用两族算子 —— 全部抛 {@code CATEGORY_SCHEMA_INVALID}。
     * 四条对应的静默故障分别是：那一档永远不命中、
     * 把 365 天的档排到 90 天前面会让<b>所有</b>案例只拿 +5 而名次不变（最难发现）、
     * 兜底档吃掉后面所有判据、只有第一族算子被求值。
     *
     * <p>⚠️ {@code total_max} 会被解析出来但<b>不被打分器读取</b>：打分器自己算。
     * 库里那一份写的是 165，而十二项最高档实际相加是 158，两个数都对不上任何一处报错 ——
     * 唯一的症状是界面上的得分率分母偏大。见 {@code QlzgCaseScoreWeights} 的类注释。
     */
    QlzgCaseScoreWeights getCaseScoreWeights(String categoryCode);

}
