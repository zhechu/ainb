package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldBatchSaveRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldMaterialAttachReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldPendingRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFieldSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportPhraseInsertReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 报告字段 Service —— {@code qlzg_report_field} 的<b>唯一</b>写入口
 *
 * <h3>🔴 为什么必须有这一个入口，而不是让成文引擎、话术插入、作业台各写各的</h3>
 * 那一行同时是四件事的交汇点（渲染输入 / 闸 A 的判定对象 / R16 的判定对象 / 溯源锚点），
 * 见 {@link QlzgReportFieldDO} 的类注释。四件事里<b>三件</b>是校验，
 * 而校验只有在<b>唯一</b>的写入口上才成立 ——
 * 第二个写入点就是一个绕过闸 A 的口子，而它不报错：
 * 一条 {@code source_type=AI} 且 {@code field_kind=AMOUNT} 的行进了库，
 * 渲染照渲、Word 照排，直到质询现场有人问「这个金额是哪来的」。
 *
 * <h3>🔴 本接口<b>不提供</b>「确认红标」之外的状态写</h3>
 * {@code isConfirmed} 只能由 {@link #confirmField} 翻，而它走
 * {@code QlzgReportFieldMapper#markConfirmed}（wrapper）——
 * 走 {@code updateById} 会把四态值<b>全部清成 NULL</b>，
 * 理由与后果见 {@link QlzgReportFieldDO} 类注释那段 ALWAYS。
 *
 * <h3>⚠️ {@code PARAM} 一律标红，比枚举注释里那句「跨辖区回退才标」<b>更粗</b></h3>
 * 那条收窄需要一个库里<b>没有</b>的事实：「这次查参请求的是哪个辖区」。
 * 实测三处都没有它 —— {@code qlzg_param_snapshot} 没有辖区列，
 * {@code qlzg_calculation.input_snapshot} 的九个键里没有它，
 * 而 {@code qlzg_provenance.locator} 里那一段回退路径是<b>客户端回传的自由文本</b>
 * （「按辖区回退：330106 → 330100 命中」），按它判就是按 prose 判，
 * 改一个字这条判据就静默失效。
 * 🔴 于是这里选择<b>过标</b>而不是<b>漏标</b>：多一个红标的代价是评估师多点一次确认，
 * 漏一个红标的代价是一个<b>没有本辖区依据</b>的数进了法定报告，
 * 而 R16 正是唯一拦它的那道闸。
 * 🔴 正解是给 {@code qlzg_param_snapshot} 补一列 {@code requested_region_code}
 * （增量脚本的活），补上之后这里改成按它判 —— 在那之前不要「顺手收窄」。
 *
 * @author 走进新时代
 */
public interface QlzgReportFieldService {

    /**
     * 写一格的值。{@code id} 为空是新建，非空是改已有的那一格
     *
     * <p>🔴 校验顺序：报告可写 → 章节归属 → 字段键合法 → 枚举认得 →
     * <b>闸 A</b> → 值形状 → 写库。
     * 闸 A 排在值形状<b>之前</b>是刻意的：
     * 一条 AI 产的金额，值形状检查会先报「{@code field_kind=AMOUNT} 却没有 {@code value_num}」
     * 或「四态填了两态」，而评估师照着改<b>值</b>，改完再提交，这一次闸 A 才拦 ——
     * 他会认为平台在挤牙膏。先报「AI 不许产数字」，他一次就知道这一格根本不该由 AI 填。
     *
     * <p>🔴 实现里这条链被切成<b>只读的一半</b>与<b>写的一半</b>两个私有方法
     * （{@code prepare} / {@code write}），本方法就是「prepare 再 write」。
     * 切分是为了 {@link #saveFieldValueBatch}：判据全在只读那一半里，
     * 于是「有格子被拒」与「已经写了几格」不可能同时成立 ——
     * 那个性质是<b>结构性</b>的，不靠回滚。🔴 所以改动这条链时不要把任何一个判据
     * 挪进写的那一半：挪一个，批量就多一种「写了一半才发现不合格」的形状
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         报告不存在 / 已定稿 / 章节不属于这份报告 / 字段键不在品类的合法集合里 /
     *         枚举值不认得 / <b>闸 A</b>（{@code GATE_A_NUMERIC_LEAK}）/ 值形状不对
     */
    Long saveFieldValue(QlzgReportFieldSaveReqVO reqVO);

    /**
     * 🔴 一次写下一整批格子 —— 而它<b>不是</b>「把 N 次校验合成一次」
     *
     * <p>每一条都走<b>完整</b>的 {@link #saveFieldValue} 那条校验链，
     * 闸 A（AI 不许产数字）一格都不跳。这一句是 D-6 登记的义务，
     * 也是风险表第 12 条：为性能把闸 A 挪到批量之外，
     * 等于给约 90 个格子开一个数值泄漏后门，而本仓没有任何一条复核规则
     * 能抓住 AI 编出来的数字。
     *
     * <p>🔴 <b>要么全写、要么一格不写</b>，于是 {@code succeeded} 只有
     * {@code total} 与 {@code 0} 两个取值。三条实测依据（部分提交为什么不可恢复：
     * {@code idx_report_key} 不是唯一索引 + 一个键只渲一行 + 字段行先 insert
     * 而溯源后解析）写在实现类的 {@code saveFieldValueBatch} 注释里。
     *
     * <p>🔴 <b>本方法不抛「格子填得不对」这一族的错</b>，它们进
     * {@code failures} 清单一次性返回，HTTP 200、body 的 {@code code} 也是 0 ——
     * 抛第一个错就退化成逐个试，而一次批量要等半分钟。
     * ⚠️ 于是取证脚本<b>不能</b>用 {@code %{http_code}} 判成败（本应用对所有错误都返回 200），
     * 也不能只看 {@code code == 0}，要读 {@code failures} 的长度。
     * <p>⚠️ 写入阶段（建溯源行那几处）仍然会抛，那时是<b>整体回滚</b> +
     * 一个 {@code code != 0} 的响应体 —— 响着失败，不是半截成功
     *
     * @param reqVO 一批格子。🔴 外层的 {@code reportId} 会<b>覆盖</b>每条 item 里的同名列，
     *              于是「一条批量请求跨两份报告」在结构上写不出来
     * @return {@code total} / {@code succeeded} / {@code failures}
     */
    QlzgReportFieldBatchSaveRespVO saveFieldValueBatch(QlzgReportFieldBatchSaveReqVO reqVO);

    /**
     * 把一条话术插进报告：渲染 → 写行（{@code source_type=PHRASE}）→ 命中 +1
     *
     * <p>🔴 三步在<b>同一个事务</b>里，而 {@code markUsed} 排在最后：
     * 「渲染成功但没插进去」不该计数（{@code usage_count} 的语义是「被插入过一份报告」），
     * 而 {@code QlzgPhraseService} 的类注释把「{@code renderForReport} 之后必须
     * {@code markUsed}」这一对写成了 I4-d 的义务 —— 本方法就是那一对的落点。
     *
     * <p>🔴 顺带把这一节的 {@code content_mode} 从 {@code STATIC} 推到 {@code PHRASE} /
     * {@code MIXED}：I26 靠它决定「该往话术库补什么」，
     * 而它<b>只能往前推</b>（{@code QlzgReportSectionMapper#updateContentMode} 的注释）。
     *
     * @return 新建（或被改）的那一行的编号
     */
    Long insertPhrase(QlzgReportPhraseInsertReqVO reqVO);

    /**
     * 🔴 给一格字段挂上「资料原文」依据 —— {@code MATERIAL} 类溯源的<b>唯一</b>生产者（I6-b）
     *
     * <p>验收 D8 的判据③要的是「{@code MATERIAL} 类能定位到某一段，点开看到<b>原文快照</b>
     * （不是链接）」。在本方法之前，八类溯源里 {@code MATERIAL} 这一类
     * <b>一处写入方都没有</b> —— 全仓 {@code grep} 那个枚举常量是 0 命中，
     * 于是判据③不是「实现得对不对」的问题，是<b>根本不存在这一类行</b>：
     * 弹层永远弹不出 MATERIAL，而 D8 签不了字。
     *
     * <h4>🔴 它是<b>追加一行</b>，不改这一格的 {@code provenance_id}</h4>
     * 一格可以有多行溯源，那是 §11.8.2 写下来的模型
     * （比较法的一个单价同时来自测算与三条案例；写错了要更正时也是<b>再加一行</b>）。
     * 而 {@code provenance_id} 是<b>「这一格的主出处」</b>，由值那一条写路径
     * （{@link #saveFieldValue}）落定：MANUAL 写一行 MANUAL、PHRASE 写一行 TEMPLATE、
     * 其余五档引用别的阶段写好的行。
     * 本方法只往这一格的溯源<b>清单</b>里加一行资料依据 ——
     * 弹层读的是 {@code getProvenanceListByField}（按 {@code field_id} 取全部行），
     * 所以加进去就显示得出来，不需要动那一列。
     * <p>🔴 反过来说，<b>不要</b>在这里顺手把 {@code provenance_id} 指过来：
     * 定稿那道覆盖率闸（{@code REPORT_NUMERIC_FIELD_UNTRACED}）读的就是它，
     * 而「一格还没填值、但先挂了出处」是作业台上的正常顺序 ——
     * 把主出处指过去等于让一个<b>空值</b>的格子通过覆盖率闸
     *
     * <h4>🔴 幂等：同一段资料重复挂不新写一行</h4>
     * 「打开选择器、又选了同一段」是真实会发生的操作，
     * 而溯源表<b>只追加</b>（{@code QlzgProvenanceService} 压根不声明 update），
     * 所以不去重的话弹层会显示「这一格有两个出处」而两个说的是同一段话 ——
     * 与 {@code manualProvenanceId} 里「值没动就沿用」是同一条纪律
     *
     * @return 新写（或已有的那一行）的溯源编号
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         字段不存在 / 报告已定稿或已作废 / 资料不存在 /
     *         资料不属于本项目（{@code MATERIAL_NOT_IN_PROJECT}）/
     *         段落序号越界（{@code MATERIAL_PARAGRAPH_OUT_OF_RANGE}）
     */
    Long attachMaterialProvenance(QlzgReportFieldMaterialAttachReqVO reqVO);

    /**
     * 确认一个红标（R16 的解除动作）
     *
     * <p>🔴 走 {@code markConfirmed}，理由见类注释。
     * 🔴 确认人与确认时间由服务端从登录上下文取，<b>不收参数</b> ——
     * 收了就等于允许「把三年前张三的确认记到这一格上」，
     * 而 {@code confirmed_by} 是质询现场「这段是谁放行的」唯一的答案。
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         字段不存在（{@code REPORT_FIELD_NOT_EXISTS}）/ 报告已定稿
     */
    void confirmField(Long fieldId);

    /**
     * 一份报告的<b>全部</b>字段，按 {@code sort} 升序 —— 成文引擎的取值路径
     */
    List<QlzgReportFieldDO> getFieldsByReport(Long reportId);

    /**
     * 一节里的字段，按 {@code sort} 升序 —— 作业台按节展开时的主查询
     */
    List<QlzgReportFieldDO> getFieldsBySection(Long sectionId);

    QlzgReportFieldDO getField(Long id);

    /**
     * 作业台的主查询：一份报告的全部字段，<b>带服务端算好的显示值</b>
     *
     * <p>🔴 与 {@link #getFieldsByReport} 刻意分开：那个给成文引擎，返回 DO；
     * 这个给界面，返回 VO 并且填好 {@code label} / {@code unit} / {@code rendered}。
     * 合并成一个「返回 DO、由调用方自己格式化」的方法的话，
     * 前端就要再实现一遍 {@link QlzgReportValueFormatter} 里那三条口径
     * （{@code scale}、{@code unit}、{@code storesFraction} 的 ×100 + {@code %}），
     * 而那一层的分岔<b>没有任何一条复核规则读得到</b>
     *
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 报告不存在 / 项目不存在
     */
    List<QlzgReportFieldRespVO> getFieldList(Long reportId);

    /**
     * 作业台的「按模板补齐待填格」：这份报告<b>还差哪几格</b>，格子该落在<b>哪一节</b>
     *
     * <h3>🔴 为什么必须有这一个方法，而不是让前端拿 {@code section_schema} 自己派生</h3>
     * 「这一格属于哪一节」这个答案在<b>写字段</b>的那一刻已经算过一次了
     * （{@code sectionId} 留空时走 {@link QlzgSectionSchema#sectionCodesDeclaring} 反查）。
     * 那个方法的 javadoc 逐字写着「这一份派生逻辑<b>只能有一份实现</b>：
     * 写字段与作业台的『按模板补齐待填格』要的是同一个答案」——
     * 本方法就是那第二半，它<b>调同一个方法</b>，不另写一份遍历。
     * 各写一份的后果不是「多几行代码」：两处对「这一格属于哪一节」的理解会漂开，
     * 而漂开的表现恰好是最难查的那一种 ——
     * 界面上补齐了、值也存进去了、Word 上印出来了，<b>而复核清单上那一节恒为 0 字</b>
     * （{@code QlzgRuleFactLoader} 按 {@code section_id} 分组，渲染那份索引不分组）。
     *
     * <h3>🔴 它<b>不建行</b>，只报清单</h3>
     * {@code qlzg_report_field.source_type} 是 {@code NOT NULL} 且无默认值，
     * 那一列刻意把「字段行的诞生点钉在值被确定下来的那一刻」。
     * 为待填格预先建空行的话，一份从没填过任何值的报告会有 70 行
     * {@code source_type} 无从落定的行，而 R16 / 闸 A / 溯源覆盖率三道判据
     * 读的都是这一列 —— 空行会被算成「有格子、没证据」。
     * 所以待填格是<b>读侧派生</b>的视图，填下去的那一刻才由
     * {@link #saveFieldValue} 建行（前端把本方法给的 {@code sectionId} 原样带上，
     * 于是走的还是同一条派生）。
     *
     * <p>⚠️ 因此本方法的返回值<b>随填写进度变化</b>：某个键在这份报告里已经有行了
     * （不论绑在哪一节、不论有没有值），它就不再出现在清单里。
     * 判据是「键有没有行」而不是「那一行有没有值」——
     * {@code QlzgReportRenderModel#indexByFieldKey} 一个键只渲<b>一行</b>（取 {@code sort}
     * 最小的那一行），再建第二行会<b>静默不渲</b>，而界面上看着像填成功了。
     *
     * @param reportId 报告编号
     * @return 空清单是<b>合法</b>结果，三种来由：这份报告还没绑模板版本、
     *         冻结的章节树一个键都没声明、或者模板声明的格子全都有行了
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException
     *         报告不存在 / 项目不存在 / 模板版本不存在 / 章节快照解析不出来
     */
    List<QlzgReportFieldPendingRespVO> getPendingFieldList(Long reportId);

    /**
     * 🔴 四态<b>只填一态</b>的判据。{@link QlzgReportFieldDO} 的类注释指名本方法，
     * 而它此前<b>并不存在</b> —— 那是一句写在注释里的承诺，本方法兑现它
     *
     * <p>判据是「{@code fieldKind} 指定的那一态非空，其余三态<b>必须</b>为空」，
     * 两个方向都查：
     * <ul>
     * <li><b>少了</b>（该填的那一态是空）→ 渲染出来是 {@code 【缺值】}，
     *     那至少是可见的；</li>
     * <li>🔴 <b>多了</b>（同时填了两态）→ 这一种<b>更坏</b>：库里合法、渲染不报错，
     *     取哪一态取决于代码里的判断顺序，而两处判断都不报错。
     *     「TEXT 改成 AMOUNT」这类跨态诉求本来就是「换一个字段」，不是「改一个字段」。</li>
     * </ul>
     *
     * <p>🔴 与 {@code QlzgParamSnapshotService#changeFrozenValue} 是同一条纪律、同一句话
     */
    void validateValueShape(String fieldKind, String valueStr, BigDecimal valueNum,
                            LocalDate valueDate, Map<String, Object> valueJson);

}
