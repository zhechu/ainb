package cn.enlev.ainb.module.qlzg.dal.dataobject.provenance;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 溯源 DO —— {@code qlzg_provenance}
 *
 * <h3>🔴🔴 本表存<b>原文快照</b>，不存指针</h3>
 * 法第 29 条要求报告档案保存 15 / 30 年且期间可读。
 * 指针会失效：资料文件被删了、案例来源网站下线了、参数库改版了，
 * 而报告里的每一个数字仍要能自证出处。
 * 🔴 所以 {@link #snapshotText} 存的是<b>当时那段原文</b>，
 * {@link #sourceId} 只是一个「方便点过去看看」的弱引用 ——
 * 它悬空是<b>预期内</b>的，任何读路径都不许因为
 * {@code sourceId} 指向的行没了就抛错或渲染空白。
 *
 * <h3>🔴 本表<b>不提供修改与删除入口</b>（{@code PROVENANCE_IMMUTABLE}）</h3>
 * 脚本 04 的 {@code deleted} 列注释就是这么写的。理由不是「审计要求」这种口号，
 * 而是一个很具体的场景：报告出稿后被质询，评估师回去改了那条溯源的
 * {@code snapshot_text}，让它「对得上」结论 ——
 * 而这条改动<b>不会</b>出现在报告上（报告早就导出了），
 * 只会让三年后的档案与当初出具的报告不一致。
 * 🔴 写错了怎么办：<b>再加一行</b>，指向同一个 {@code field_id}，
 * 在 {@link #locator} 里写明这是对前一行的更正。
 * 两行都在，才是诚实的档案。
 *
 * <p>⚠️ 所以 Mapper 里<b>刻意不写</b> {@code updateById} / {@code deleteById}
 * 的业务封装。MP 的 {@code BaseMapperX} 继承了这两个方法，拦不住，
 * 但拦得住的是 Service 层：{@code QlzgProvenanceService} 只暴露
 * {@code create} 与 {@code bindReport}（回填 {@link #reportId}）。
 * 🔴 {@code bindReport} 是本表<b>唯一</b>的 UPDATE，且只改 {@code report_id} 一列 ——
 * 它是脚本 15 把 {@code report_id} 放开为可空时记下的<b>对价</b>。
 *
 * <h3>🔴 {@link #reportId} 由脚本 15 放开为可空</h3>
 * §11.3.1 要求 I3 就把<b>参数回退路径</b>写进本表的 {@link #locator}，
 * 而报告行要到 I4 才有。同一份脚本里 {@code qlzg_calculation.report_id}
 * 与 {@code qlzg_param_snapshot.report_id} <b>本来就是</b>可空的，
 * 本表跟着放开才是一致的。
 *
 * <h3>🔴 {@link #sourceType} 十二类，其中四类 MVP <b>不写</b></h3>
 * 可写八类：MATERIAL / CASE / PARAM / CALC / AI / DEFAULT / MANUAL / TEMPLATE
 * （TEMPLATE 是二轮加的，V3 是七类）。
 * 预留四类：FINANCIAL_STATEMENT / FORECAST / COMPARABLE_COMPANY / DISCOUNT_RATE_PARAM
 * （§2.4 决策 #6，枚举位先占住，MVP 不落这些值）。
 * 🔴 判据在 {@code QlzgProvenanceSourceTypeEnum#isReserved()}，
 * <b>不要</b>在 Service 里另写一份 {@code Set.of(...)} —— 两份清单会各自漂移。
 *
 * <p>🔴 {@code AI} 这一类<b>永远不会</b>出现在一个数值字段上：
 * 闸 A 对 AI 生成的内容<b>永不降级</b>（AI 写的段落可以是「已核实」，
 * AI 算出来的数不行）。所以看到一条 {@code source_type=AI} 指着
 * {@code qlzg_report_field} 的数值字段，那是 bug，不是配置。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_provenance")
@KeySequence("qlzg_provenance_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgProvenanceDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属报告，弱引用 {@code qlzg_report.id}
     *
     * <p>🔴 可空，见类注释。I4 建报告时调 {@code bindReport(...)} 回填，
     * 而回填<b>走 {@code qlzg_param_snapshot.provenance_id}</b>（PARAM 类）
     * 与 {@code idx_source (source_type, source_id)}（CALC 类）——
     * 🔴 刻意<b>不</b>为本列加新索引：
     * 曾经想过加一个 {@code (id, source_type)}，那是个废索引 ——
     * {@code id} 已经是主键，任何以 {@code id} 打头的二级索引都用不上，
     * 只会白占写入成本。这条也写在脚本 15 里，别再加。
     */
    private Long reportId;

    /**
     * 所属报告字段，弱引用 {@code qlzg_report_field.id}
     *
     * <p>🔴 可空：I3 阶段 {@code qlzg_report_field} 还没有行（那是 I4 成文时建的），
     * 而 PARAM / CALC 两类的溯源在 I3 就要写。
     * 这一列由 I4 与 {@link #reportId} 一起回填。
     */
    private Long fieldId;

    /**
     * 🔴 来源类型，取值为 {@code QlzgProvenanceSourceTypeEnum}，见类注释
     *
     * <p>{@code varchar(24) NOT NULL}。R31（{@code cases.selectedUntraceableCount == 0}，
     * BLOCK）判的就是「被终选的案例有没有一条 {@code source_type=CASE} 的溯源行」——
     * 选了一条案例却说不清它从哪来，是复核必拦的。
     */
    private String sourceType;

    /**
     * 来源记录 ID（弱引用）
     *
     * <p>🔴 指向哪张表<b>由 {@link #sourceType} 决定</b>（I6-a 逐个对过写入方，以代码为准）：
     * <table border="1">
     * <tr><th>source_type</th><th>本列指向</th><th>写入方</th></tr>
     * <tr><td>{@code MATERIAL}</td><td>{@code qlzg_material.id}</td>
     *     <td>{@code QlzgReportFieldServiceImpl#attachMaterialProvenance}（I6-b）；
     *         🔴 locator 是 {@code {文件名} s{段号}}，段号<b>由人在选择器上指认</b> ——
     *         靠关键字猜段落的失败是<b>静默</b>的，猜错的那一段照样是一段合法文字，
     *         弹层照样显示快照，而它不是报告上那个数的出处。
     *         ⚠️ V5 给的定位符是 {@code p{页码}#s{段落序号}}，而 MVP 的抽取产物是
     *         Tika 出的<b>扁平文本</b>、页边界没有被保留（{@code page_count} 只是一个总数），
     *         所以 {@code p{页码}} 在 MVP <b>推不出来</b> —— 补页边界是 I8 的活</td></tr>
     * <tr><td>{@code CASE}</td><td>{@code qlzg_case.id}</td>
     *     <td>{@code QlzgCalculationServiceImpl#writeCaseMatches}；
     *         🔴 locator 记的是<b>匹配行</b>（{@code 终选记录 qlzg_case_match #{id}}），
     *         与本列<b>刻意不同表</b> —— R31 按案例去重，而弹层要能指到那一次终选</td></tr>
     * <tr><td>{@code PARAM}</td><td>{@code qlzg_param.id}</td>
     *     <td>{@code QlzgParamSnapshotServiceImpl#freezeOne}；
     *         🔴 不是 {@code qlzg_param_snapshot.id}：那一刻快照行还不存在，
     *         而反方向的引用走 {@code qlzg_param_snapshot.provenance_id}</td></tr>
     * <tr><td>{@code CALC}</td><td>逐步 → {@code qlzg_calculation.id}；
     *     综合 → {@code qlzg_calc_result.id}</td>
     *     <td>{@code QlzgCalculationServiceImpl#writeCalcStepProvenance} 与
     *         {@code QlzgCalcResultServiceImpl#writeCombineProvenance}；
     *         🔴 <b>同一个 source_type 指两张表</b>，靠 locator 区分
     *         （{@code {method_code} 第 {step_order} 步（{step.code}）} vs
     *         {@code 结果确定：{combine_type}}）—— 这是本列唯一一处「同类型不同表」，
     *         所以按 (类型, 编号) 反查 CALC 的代码<b>必须</b>先看 locator</td></tr>
     * <tr><td>{@code TEMPLATE}</td><td>{@code qlzg_template_version.id}</td>
     *     <td>{@code QlzgReportFieldServiceImpl#phraseProvenanceId}；
     *         🔴 是<b>版本行</b>不是 {@code qlzg_template.id}：模板会被改，
     *         而这一行要答的是「当时印的是哪一版的哪一节」，
     *         模板 id 写在 locator 的前半段（{@code {template_id}#v{version_no}§{章节码}}）</td></tr>
     * <tr><td>{@code MANUAL}</td><td>{@code qlzg_report_field.id}，即<b>本格自己</b></td>
     *     <td>{@code QlzgReportFieldServiceImpl#manualProvenanceId}；
     *         🔴 这个<b>自指</b>是照 §11.8.1 的表写的，不是偷懒：
     *         档案导出（I31 的 {@code file_manifest} 要「全部溯源快照」）按报告整表拉，
     *         那时手上没有字段行，本列是唯一能答出「这条属于哪一格」的列。
     *         谁在什么时候填的写在 locator 里（{@code 录入人 {userId} @ {时间}}）</td></tr>
     * <tr><td>{@code AI}</td><td>{@code qlzg_report_section.id}</td>
     *     <td>🔴 <b>MVP 没有写入方</b>（I9 才接）。在那之前这一类一行也不会出现 ——
     *         {@code QlzgReportFieldServiceImpl#resolveProvenanceId} 刻意<b>不</b>为它编一行：
     *         一行没有真实出处的溯源比没有溯源更坏，
     *         因为它让弹层显示得像是有依据的</td></tr>
     * <tr><td>{@code DEFAULT}</td><td>NULL —— <b>唯一</b>真的没有来源记录的一类</td>
     *     <td>🔴 <b>MVP 没有写入方</b>（§11.3.1「绝不静默用默认值」）。
     *         它的事实源是 {@code qlzg_category.param_schema} 那个 JSON 列，没有行可指，
     *         所以 locator 写 {@code 默认值来源：品类 Schema}</td></tr>
     * </table>
     * 🔴 这是一个<b>多态外键</b>，库里没有任何约束能保证它指对了表 ——
     * 所以 {@code idx_source (source_type, source_id)} 的两列必须一起用，
     * 只按 {@code source_id} 查会把不同表里同号的行混在一起。
     *
     * <p>🔴 来源被删了本行仍在，靠 {@link #snapshotText} 自证。
     * <p>⚠️ 本列<b>可空</b>，但只有 {@code DEFAULT} 一类是真的没有来源记录（见上表）。
     * 此前这里与另外三处（清单 VO 的 Schema、{@code CreateCommand} 的字段注释与那张表）
     * 都写着「AI / DEFAULT / MANUAL 三类没有来源记录」，与 §11.8.1 和实现<b>都对不上</b>：
     * MANUAL 是<b>自指</b>本格、AI 指章节行。四处已一并更正 ——
     * 而在旧的分支或 tag 上读到那一句时，<b>以 §11.8.1 的表为准</b>。
     */
    private Long sourceId;

    /**
     * 🔴 定位符：页码 / 段落序号 / 单元格地址 / 条款号
     *
     * <p>🔴 §11.3.1 要求 PARAM 类的 {@code locator} 写明<b>四维回退的路径</b>，
     * 例如「按辖区回退：330106 → 330100 命中」。
     * 「你为什么用杭州市的资本化率而不是西湖区的」是一个真实会被问到的问题，
     * 而答案<b>只</b>存在于这一列里 ——
     * {@code qlzg_param_snapshot} 只记了命中的那一行，
     * 没记「先查过哪几级、都没查到」。
     *
     * <p>🔴 所以回退路径必须是<b>可序列化的字符串</b>，
     * 由查参服务生成、原样写进本列，不要在写溯源时重新拼一遍 ——
     * 重新拼的那一份会与真实查过的那几级不一致（比如少拼一级），
     * 而这一列的全部价值就在于它是<b>真实的</b>。
     */
    private String locator;

    /**
     * 🔴 原文快照文本，{@code mediumtext}
     *
     * <p>{@code mediumtext} 是 16 MB 上限，够存一整页 PDF 的文字层。
     * 🔴 存文字<b>不存图片</b>：图片走 {@link #snapshotFileId}。
     * 两者都存的时候，文字是给全文检索与 AI 语料用的，图片是给人看的原件。
     *
     * <p>⚠️ 这一列是本表<b>体积</b>的主要来源，而本表只增不改不删。
     * 一份报告几百条溯源、每条几百字，十年下来是可观的量 ——
     * 这是<b>预期</b>的（法第 29 条要求的代价），不是要优化的问题。
     * 🔴 所以查询本表时一律 {@code select} 具体列，
     * 不要 {@code selectList} 整行：列一条溯源清单只需要
     * {@code source_type} / {@code locator} / {@code attribution} 三列。
     */
    private String snapshotText;

    /**
     * 原文快照文件（图片 / PDF 页截图），弱引用 {@code infra_file.id}
     *
     * <p>🔴 R31 判「选定的案例可追溯」时看的是<b>本列或 {@link #originUrl}</b>，
     * 而<b>不是</b> {@code qlzg_case.evidence_file_id} ——
     * 后者是案例自己的证据文件，前者是「报告出具那一刻存下来的那一页」。
     * 拿 {@code evidence_file_id} 冒充本列的话，R31 会恒为真，
     * 而一条恒绿的 BLOCK 规则比没有规则更坏。
     */
    private Long snapshotFileId;

    /**
     * 快照时间
     *
     * <p>🔴 与 {@code create_time} <b>刻意分开</b>：
     * {@code create_time} 是这行入库的时间，本列是<b>原文被取下来</b>的时间。
     * 批量补写溯源时两者可以差几天，
     * 而「这份证据是什么时候固定的」在质询时是要答的。
     */
    private LocalDateTime snapshotAt;

    /**
     * 案例直达链接（Aiera「附原始来源直链」的迁移）
     *
     * <p>🔴 这一列<b>会失效</b>，而它失效不影响本行的证据力 ——
     * 证据力在 {@link #snapshotText} / {@link #snapshotFileId} 上。
     * 所以前端渲染时它只是一个「去看看原网页」的便利链接，
     * 打不开时应当提示「链接可能已失效，快照仍在」，<b>不是</b>报错。
     */
    private String originUrl;

    /**
     * 🔴 数据源要求的署名文本，来自 {@code qlzg_case_source.attribution_required}
     *
     * <p>→ 闸 G-10 / R47。这是<b>合同义务</b>不是客套话：
     * 数据源合同里写着「引用本数据须注明出处为 XXX」，
     * 不署名的后果是违约，而违约发生在报告已经出具之后 ——
     * 那时候改不了了。
     *
     * <p>🔴 所以本列是<b>写溯源那一刻</b>从数据源抄过来的，
     * 不是渲染报告时再去 join {@code qlzg_case_source}：
     * 数据源的署名要求后来改了（换了合同），已出报告的署名<b>不能</b>跟着改。
     */
    private String attribution;

    /**
     * 计算式，{@code source_type=CALC} 时<b>必填</b>
     *
     * <p>🔴 存的是<b>可读的算式文本</b>（「1,200,000 × 1.08 × 0.95 = 1,231,200」），
     * 不是表达式也不是代码。理由：这一列的读者是三年后的质询现场，
     * 那里没有运行环境。
     *
     * <p>⚠️ {@code varchar(500)} 是<b>短</b>的：一条五步修正链的完整算式
     * 很容易超过。超了就拆成多行（每步一行，{@link #locator} 写「第 3 步」），
     * <b>不要</b>把这一列改成 {@code text} ——
     * 改成 {@code text} 之后，「一行 = 一个可独立引用的依据」这个口径就没了，
     * 而报告里引用溯源是按行的。
     */
    private String formulaText;

    /**
     * 置信度，{@code decimal(5,4)}（0.0000 – 1.0000）
     *
     * <p>🔴 只有 {@code source_type=AI} 的行才写它。
     * 其余八类的置信度是<b>确定的</b>（资料就是资料、参数就是参数），
     * 给它们填一个 0.95 会渲染成「本依据置信度 95%」——
     * 那是对一份政府发布文件的侮辱，也会让评估师以为所有依据都是估的。
     */
    private BigDecimal confidence;

}
