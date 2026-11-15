package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseAdjustmentDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.org.QlzgOrgAppraiserDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseAdjustmentMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo.QlzgCaseSourceMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.org.QlzgOrgAppraiserMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgFactorAggregator;
import cn.enlev.ainb.module.qlzg.enums.QlzgEvidenceKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgFactorGroupEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgMethodApplicabilityEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationServiceImpl;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectAttrsProcessor;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 报告表格与<b>封面标量</b>的装配器：读库 + 取值 + 格式化，把 record 喂给
 * {@link QlzgReportTableBuilder}
 *
 * <h3>🔴 为什么封面的署名标量也在这里产出（而不是在 compose 里另读一次）</h3>
 * 封面第 4 行的「注册房地产估价师」与 {@code appraiser_sign_table}
 * <b>是同一批人、同一条顺序规则</b>（顺序 = {@code qlzg_project.appraiser_user_ids}
 * 的列表序）。分开读的话就成了两次查询、两份格式化实现，
 * 而它们不一致时的形状是<b>合法产物</b>：报告照出、闸 B 全绿、复核全绿，
 * 只有对着封面和 S14 那张表数人头时才看见。
 * 于是 {@link #assemble} 一次装好 {@link Ctx}、<b>只读一次</b>署名行，
 * 表与标量共用同一份结果（{@link Assembled}）。
 *
 * <p>📌 封面另外五行<b>不在</b>这里产出：{@code report_title} / {@code org_name} /
 * {@code report_no} 由 compose 的 {@code reportScalars} 直接从报告行与机构行取，
 * 而「估价委托人」与「估价报告出具日期」<b>刻意用已有的字段名</b>
 * （{@code client_name} / {@code report_date}），值走 {@code qlzg_report_field}
 * 那条既有通路 —— 理由写在 {@code QlzgTemplateModelKeys#REPORT_SCALARS} 的注释里
 * （给它们另开标量会让 S01 / S13 那两个输入框静默失效）。
 *
 * <h3>三层分工（🔴 三条不变式，改任何一层之前先读这里）</h3>
 * <table border="1">
 *   <tr><th>类</th><th>职责</th></tr>
 *   <tr><td>{@link QlzgReportTableColumns}</td>
 *       <td>列集与行标签词表。与 {@code QlzgSampleRenderModel} 共享，
 *           维持「预览列数 == 导出列数」</td></tr>
 *   <tr><td>{@link QlzgReportTableBuilder}</td>
 *       <td>纯静态、<b>从不读库</b>、<b>从不二次格式化</b>。收 record 出 {@code String[][]}</td></tr>
 *   <tr><td>本类</td>
 *       <td><b>唯一</b>读库的那一层，也是标的描述表那些值的<b>唯一</b>格式化点</td></tr>
 * </table>
 *
 * <p>数值格式化的分工判据是「这一格有没有 {@code param_schema} 项」：
 * 案例表 / 测算表的数字（{@code case_table}、{@code calc_table}）由 Builder 自己格式化，
 * 因为那两格是<b>案例的</b>数、没有对应的 schema 项；
 * 而<b>标的描述表的值一律由本类格式化好、以 String 传进去</b>，
 * 走 {@link QlzgSubjectAttrsProcessor#renderValueText}（它认 schema 项）。
 * Builder 不格式化第二次。
 *
 * <h3>🔴 三种取值源，混用会抛异常</h3>
 * <table border="1">
 *   <tr><th>记法</th><th>取自</th><th>写法</th></tr>
 *   <tr><td>{@code attr(k)}</td><td>{@code qlzg_subject.attrs}</td>
 *       <td>{@link #attr}</td></tr>
 *   <tr><td>{@code fac(k)}</td>
 *       <td>{@code qlzg_case_adjustment} 里 {@code caseId == }{@link QlzgCaseAdjustmentDO#SUBJECT_SELF}
 *           且 {@code factorKey == k} 那一行的 {@code subjectValue}</td>
 *       <td>{@link #fac}</td></tr>
 *   <tr><td>{@code field(k)}</td><td>{@code qlzg_report_field}</td>
 *       <td>{@link #field}</td></tr>
 * </table>
 *
 * <p>🔴 {@code fac(k)} <b>绝不能</b>从 {@code attrs} 读：{@code QlzgSubjectAttrsProcessor#normalize}
 * 会对任何 {@code factor_*} 键抛 {@code SUBJECT_ATTR_INVALID}（因素项是可比因素的<b>列定义</b>，
 * 取值在因素明细里录）。所以库里 {@code attrs} 中<b>不可能</b>有 {@code factor_*} 键，
 * 从那儿读的话这一格永远是空的 —— 而空的表现是纸上印 {@code 【缺值】}，不报错。
 *
 * <p>🔴 同一个事实有两个源时（脚本 36 造了 8 组「标的属性键 + {@code factor_*} 孪生键」），
 * <b>attr 孪生键优先</b>：attrs 有真的录入通路（{@code SubjectForm.vue} 的属性区是 schema 驱动的），
 * 而因素明细录入页前端<b>根本不存在</b>，那一批明细行由种子脚本直接落库。
 * 所以「建成年代」读 {@code attr(built_year)} 而不是 {@code fac(factor_built_year)}。
 *
 * <h3>🔴 空格子的两种含义，别混</h3>
 * <ul>
 *   <li><b>该有值而没有</b> → 传 {@code ""} 或 {@code null}，Builder 印 {@code 【缺值】}，
 *       R55（BLOCK）会拦下定稿。这是<b>响的</b>。</li>
 *   <li><b>本来就空</b> → 只有三处合法：分组小标题行、类别合计行的取值列、
 *       签名表的签名列。前两处由 Builder 自己产出，
 *       第三处由 {@link QlzgReportTableBuilder#appraiserSignTable} 写死 {@code ""}
 *       （🔴 那一列印 {@code 【缺值】} 会让 R55 拦下<b>每一份</b>报告的定稿，
 *       而它是一份要拿笔签的表）。</li>
 * </ul>
 *
 * <h3>🔴 降级分支一律返回「只有表头的表」，绝不返回 {@code null}</h3>
 * 无标的 / 无案例 / 无因素明细 / 无评估师档案都是<b>合法</b>状态（报告可以先建、数据后填），
 * 而 {@code null} 会让 {@code QlzgReportRenderModel#putTable} 记一条缺值、
 * poi-tl 那边则由 {@code ClearHandler} 把整个表位清成空白 ——
 * 纸上「这一节什么都没有」与「这一节的表是空的」是两种不同的观感，
 * 前者读作模板坏了。
 *
 * @author 走进新时代
 * @see QlzgReportTableBuilder 纯构造的那一层
 * @see QlzgReportTableColumns 列集与行标签词表
 */
@Component
public class QlzgReportTableAssembler {

    /**
     * 🔴 用 {@code QlzgReportRenderModel} 那个 {@code public} 常量，不要用 Builder 里的
     * {@code CELL_MISSING} —— 后者是 {@code private}，而两个值必须是同一个字面量：
     * R55 扫的是 {@code QlzgReportRenderModel.MARK_MISSING}
     */
    private static final String MARK_MISSING = QlzgReportRenderModel.MARK_MISSING;

    /**
     * 「信息来源」那一格在<b>没挂数据源</b>时的前缀，后面接佐证类型。
     * 为什么必须有这个兜底、为什么不是一个写死的整句，见 {@link #sourceTextOf}
     */
    private static final String MANUAL_SOURCE_TEXT = "人工搜集";

    /** {@code (万元)} 那四行的换算基数。🔴 用字符串构造，不要 {@code valueOf(double)} */
    private static final BigDecimal TEN_THOUSAND = new BigDecimal("10000");

    /**
     * 「市场价值(万元)」那一行的守卫字面量 —— 🔴 是<b>码</b>，不是中文
     *
     * <p>🔴 本仓<b>没有</b> {@code QlzgValueTypeEnum}。六个码的<b>唯一</b>事实源是前端
     * {@code ainb-ui-admin-vue3/src/views/qlzg/constants.ts} 的 {@code VALUE_TYPE_OPTIONS}
     * （{@code MARKET_VALUE} / {@code INVESTMENT_VALUE} / {@code VALUE_IN_USE} /
     * {@code LIQUIDATION_VALUE} / {@code RESIDUAL_VALUE} / {@code MARKET_RENT}），
     * 而 {@code qlzg_project.value_type} 与 {@code qlzg_calc_result.value_type}
     * 两列存的都是它。🔴 这是一条<b>跨仓契约，两边都没有机器守卫</b>：
     * 改前端那张表要连着改这里。
     *
     * <p>🔴 写成中文的失效形状（本仓真栽过一次，2026-11-10 修）：库里
     * {@code qlzg_project.value_type} 的存量<b>全是码</b>，于是守卫对<b>每一份</b>真报告
     * 恒判「不是市场价值」⇒「市场价值(万元)」与「抵押价值(万元)」两行恒印 {@code 【缺值】}；
     * 而 {@code value_missing_count} 数的是<b>模型键的个数</b>、不数表格单元格
     * （交接文档纠正 30）⇒ {@code finalize} 照样成功、复核照样全绿。
     * 银行拿到的那份报告上，它唯一要看的那两个数是空的，而系统说「定稿成功」。
     *
     * <p>为什么要有这道守卫：行标签是<b>写死的</b>，而值类型是评估师可改的。
     * 一份 {@code LIQUIDATION_VALUE} 的报告若把清算价值印在「市场价值(万元)」那一行，
     * 数字对得上账、标签说的是另一件事，而银行是照着那一行定放贷额度的。
     */
    private static final String MARKET_VALUE_TYPE = "MARKET_VALUE";

    /** 一行需要多个因素时的拼接符（参照件在一格里用分号并列多项） */
    private static final String FACTOR_SEPARATOR = "；";

    /** {@code method_applies_<code>} / {@code method_applies_<code>_reason}，脚本 46 声明 */
    private static final String METHOD_APPLIES_PREFIX = "method_applies_";
    private static final String REASON_SUFFIX = "_reason";

    /**
     * 比较法的一个<b>案例</b>在冻结快照里的那两格
     *
     * @param caseId              案例编号，用于取它的因素明细行
     * @param sort                召回名次。🔴 <b>列表顺序就是纸上顺序</b>，这个字段只作审计
     * @param comparableUnitPrice 实例可比价格（修正<b>前</b>），元/㎡，来自冻结的 {@code case_set}
     * @param benchmarkUnitPrice  比准价格（五步修正<b>后</b>），元/㎡，来自冻结的 {@code case_<id>} 步
     */
    public record ComparisonCase(Long caseId, Integer sort,
                                 BigDecimal comparableUnitPrice,
                                 BigDecimal benchmarkUnitPrice) {
    }

    /**
     * 比较法的一个<b>修正步</b>（五步之一）
     *
     * @param chainParamKey 🔴 匹配用的<b>结构键</b>（{@code adj_transaction} 等）。
     *                      不能用 {@code label} 匹配：链的 label 是「交易情况修正 / 区位修正 / …」，
     *                      参照件写的是「…调整」且把权益放在区位<b>之前</b> ——
     *                      按文本匹配会<b>静默错位</b>（数字都在、只是串了行，
     *                      而串行的比准价格看起来仍然像个价格）
     * @param label         纸上印的那一行标签，🔴 必须来自<b>冻结快照</b>的 {@code steps[].label}
     * @param caseCategoryTotals 每个案例在这一步的类别合计 {@code C_k}，
     *                      <b>已反演成文本</b>（{@code "103"}，不是 {@code 0.9709}）。
     *                      🔴 反演只在 compose 里做<b>一次</b>：
     *                      因素比较表与比准价格表读的是<b>同一份字符串</b>，
     *                      两张表各自算一遍就是两份实现，漂开了没有任何一处报错
     */
    public record ComparisonStep(String chainParamKey, String label,
                                 List<String> caseCategoryTotals) {
    }

    /**
     * 比较法的全部冻结事实，由 compose 从 {@code qlzg_calculation} 的快照里装配
     *
     * @param weightText       权数文本（{@code "1/3"}）。🔴 由 compose 从 {@code average_kind}
     *                         这个 disclosure 解析：只在 {@code ARITHMETIC_MEAN} 时输出
     *                         {@code "1/" + 案例数}，否则 {@code null} ⇒ 纸上 {@code 【缺值】}。
     *                         别的平均口径（加权、中位数）下写 {@code "1/3"} 是<b>说谎</b>
     * @param subjectUnitPrice 估价对象评估单价，🔴 取冻结的 {@code unit_price_average} 步，
     *                         <b>不是</b> {@code calcResult.getFinalUnitPrice()}
     *                         —— 后者可能是跨方法组合值，而这张表算的是比较法自己那条链
     */
    public record ComparisonFacts(List<ComparisonCase> cases,
                                  List<ComparisonStep> steps,
                                  String weightText,
                                  BigDecimal subjectUnitPrice) {

        /** 没有比较法参与时的形状：三张表都只有表头 */
        public static ComparisonFacts empty() {
            return new ComparisonFacts(List.of(), List.of(), null, null);
        }
    }

    /**
     * 装配一份报告的全部表格所需的东西
     *
     * @param report      报告行，用它的 {@code subjectId} 与 {@code id}
     * @param project     项目行，用它的 {@code valueType} / {@code baseDate} /
     *                    {@code reportDate} / {@code appraiserUserIds}
     * @param paramSchema 品类<b>当前</b>的口径声明，<b>不是</b>冻结值 —— 这是本仓既有的口径
     *                    （正文的块与标量也读它）。装配器只用它判
     *                    「这一格有没有对应的 {@code param_schema} 项」，
     *                    而那份词汇表在 2.0 之后只增不改
     * @param comparison  比较法的冻结事实
     * @param calcResult  结果确定行，可为 {@code null}（还没做结果确定）
     */
    public record Input(QlzgReportDO report, QlzgProjectDO project,
                        List<QlzgParamSchemaItem> paramSchema,
                        ComparisonFacts comparison,
                        QlzgCalcResultRespVO calcResult) {
    }

    /**
     * 一次装配的两份产出：12 张表 + 封面的署名标量
     *
     * <p>🔴 打包成一个 record 的理由是<b>它们必须来自同一次读库</b>，见类注释第一段。
     * 拆成两个方法（{@code assemble} + {@code coverScalars}）的话，
     * 两次调用会各装一份 {@link Ctx}：估价师档案与用户名各读两遍，
     * 而「两遍读到的值不一样」在纸面上是一个<b>合法</b>的报告。
     *
     * @param tables       表键 → {@code String[][]}，恒含 12 个键（降级时是只有表头的表）
     * @param coverScalars 封面的报告级标量，只有一个：
     *                     {@link QlzgTemplateModelKeys#REPORT_APPRAISER_NAMES}。
     *                     🔴 <b>一个评估师都没有时这个键不出现在这份 Map 里</b>，而不是给空串 ——
     *                     {@code QlzgReportRenderModel} 会把它记进 {@code missing}
     *                     并渲成 {@code 【缺值】appraiser_names}（响的），
     *                     而封面上的一块空白与「没有估价师」在纸面上分不出来。
     *                     ⚠️ 反过来，<b>有一个评估师而缺名字或注册号</b>时那一行印
     *                     {@code 【缺值】}，不是把整个键摘掉 —— 那两个人是法定记载事项，
     *                     摘掉整行等于把「查不到」伪装成「没有这一行」
     */
    public record Assembled(Map<String, String[][]> tables, Map<String, String> coverScalars) {
    }

    @Resource
    private QlzgSubjectService subjectService;
    @Resource
    private QlzgReportFieldMapper reportFieldMapper;
    @Resource
    private QlzgCaseAdjustmentMapper caseAdjustmentMapper;
    @Resource
    private QlzgCaseMapper caseMapper;
    @Resource
    private QlzgCaseSourceMapper caseSourceMapper;
    @Resource
    private QlzgOrgAppraiserMapper orgAppraiserMapper;
    @Resource
    private AdminUserApi adminUserApi;
    @Resource
    private QlzgSubjectAttrsProcessor attrsProcessor;

    /**
     * 装配 {@link QlzgTemplateModelKeys#TABLE_KEYS} 里<b>除两张结构表以外</b>的 12 张表，
     * 以及封面那<b>一个</b>报告级标量（{@link QlzgTemplateModelKeys#REPORT_APPRAISER_NAMES}）
     *
     * <p>{@code case_table} 与 {@code calc_table} 仍由 {@code QlzgReportComposeServiceImpl}
     * 自己产出（它们的数据来自测算步骤，装配器拿不到），compose 把两批按
     * {@code TABLE_KEYS} 的顺序合并成一个 {@code LinkedHashMap}。
     *
     * <p>🔴 另外三个报告级标量<b>不在这里产出</b>：机构名 / 报告编号 / 标题由 compose
     * 直接从报告行与机构行取；而封面上的「估价委托人」与「估价报告出具日期」
     * <b>刻意用已有的字段名</b>（{@code client_name} / {@code report_date}），
     * 值走 {@code qlzg_report_field} 那条既有通路 —— 理由见
     * {@link QlzgTemplateModelKeys#REPORT_SCALARS} 的类注释
     * （给一个已声明的 {@code field_key} 再开一个同名标量，会让那个字段的输入框<b>静默失效</b>）。
     *
     * <p>🔴 12 张<b>无条件全产</b>，不按 {@code reportType} 过滤：
     * 「哪种交付物要哪张表」是 {@code QlzgPlatformTemplateFactory} 的 {@code Delivery} 那一列管的
     * （模板里压根不出现那个占位符），渲染模型也只取模板声明过的键。
     * 在这里再过滤一次就是第二个事实源，两边漂开的表现是「模板要了、模型没给」，
     * 而 {@code ClearHandler} 会把它清成空白 —— 纸上少一张表，不报错。
     *
     * @return 两份产出见 {@link Assembled}；表的任何降级都给出「只有表头的表」，不给 {@code null}
     */
    public Assembled assemble(Input input) {
        Ctx ctx = loadCtx(input);
        ComparisonFacts comparison = input.comparison() == null
                ? ComparisonFacts.empty() : input.comparison();
        // 🔴 署名行只读【一次】：签名表与封面第 4 行是同一批人、同一条顺序规则，
        //    各读一次的话顺序可以不一样（selectListByTenantIdAndUserIds 与
        //    AdminUserApi#getUserMap 都【不保证】返回顺序，靠 appraiserUserIds 重排）
        List<QlzgReportTableBuilder.AppraiserRow> appraisers = appraiserRows(ctx, input.project());
        Map<String, String[][]> tables = new LinkedHashMap<>();
        tables.put(QlzgTemplateModelKeys.TABLE_CASE_MAIN,
                QlzgReportTableBuilder.caseMainTable(caseMainValues(ctx, comparison)));
        tables.put(QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE,
                QlzgReportTableBuilder.factorCompareTable(factorCategories(ctx, comparison)));
        tables.put(QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE,
                QlzgReportTableBuilder.benchmarkPriceTable(
                        benchmarkCases(comparison), benchmarkSteps(comparison)));
        tables.put(QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE,
                QlzgReportTableBuilder.weightedPriceTable(
                        weightedCases(comparison), comparison.subjectUnitPrice()));
        tables.put(QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY,
                QlzgReportTableBuilder.methodApplicabilityTable(methodApplicabilityRows(ctx)));
        tables.put(QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
                QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
                        subjectResultValues(ctx, input)));
        tables.put(QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN,
                QlzgReportTableBuilder.appraiserSignTable(appraisers));
        tables.put(QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL,
                QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL,
                        buildingPhysicalValues(ctx)));
        tables.put(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL,
                QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL,
                        landPhysicalValues(ctx)));
        tables.put(QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER,
                QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER,
                        houseRegisterValues(ctx)));
        tables.put(QlzgTemplateModelKeys.TABLE_EQUITY,
                QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_EQUITY,
                        equityValues(ctx)));
        tables.put(QlzgTemplateModelKeys.TABLE_LOCATION_DESC,
                QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_LOCATION_DESC,
                        locationDescValues(ctx)));
        return new Assembled(tables, coverScalars(appraisers));
    }

    /**
     * 封面的署名标量。🔴 一个评估师都没有时<b>整个键不放进去</b>，理由见
     * {@link Assembled#coverScalars()}
     *
     * <p>🔴 每人一行、行间 {@code \n}：poi-tl 把 {@code \n} 渲成真正的 {@code <w:cr/>}（表外），
     * 与参照件封面「两个估价师各占一行」一致，不需要为每人另起一个占位符。
     * 行的顺序 = {@code qlzg_project.appraiser_user_ids} 的列表顺序，
     * 与签名表<b>同一条</b>规则、<b>同一份</b> {@code appraiserRows} 结果
     */
    private Map<String, String> coverScalars(List<QlzgReportTableBuilder.AppraiserRow> appraisers) {
        Map<String, String> scalars = new LinkedHashMap<>();
        StringBuilder lines = new StringBuilder();
        for (QlzgReportTableBuilder.AppraiserRow row : appraisers) {
            if (!lines.isEmpty()) {
                lines.append('\n');
            }
            lines.append(markIfBlank(row.name()))
                    .append("（注册号：").append(markIfBlank(row.registrationNo())).append('）');
        }
        putIfPresent(scalars, QlzgTemplateModelKeys.REPORT_APPRAISER_NAMES, lines.toString());
        return scalars;
    }

    private static void putIfPresent(Map<String, String> scalars, String key, String value) {
        if (value != null && !value.isBlank()) {
            scalars.put(key, value);
        }
    }

    /** 与 Builder 的 {@code text()} 同一条口径：该有值而没有 → {@code 【缺值】} */
    private static String markIfBlank(String value) {
        return value == null || value.isBlank() ? MARK_MISSING : value;
    }

    // ================================================================ 上下文（一次装好）

    /**
     * 一次装配、多处复用的读库结果
     *
     * <p>🔴 必须由 {@link #assemble} <b>一次性</b>装好：12 张表里有 6 张读同一批 attrs、
     * 5 张读同一批因素明细。逐张表各读一次的话，① 一次成文变成几十次查询；
     * ② 更要紧的是<b>两次查询之间库可以变</b>，于是同一份报告里
     * 「建筑物实物状况表」与「房屋登记状况表」印的建成年代可以不一样 ——
     * 而这两个值同源，不一致是 R51（BLOCK）要抓的形状，却被成文自己造了出来。
     *
     * <p>🔴 本 record 与下面 7 个「行标签 → 取值」的映射方法都是<b>包内可见</b>而不是
     * {@code private}，唯一的消费者是 {@code QlzgReportTableAssemblerMappingTest}：
     * 那份映射（交接文档 §6.4，48 行标签逐字抄自参照件）<b>只能</b>在这一层验。
     * {@code QlzgReportTableBuilder#labelTable} 自己就是遍历
     * {@link QlzgReportTableColumns#fixedRowLabelsOf} 再去 map 里查的 ——
     * 所以断言「产物表格的第一列 == 词表」是<b>恒真</b>的（假绿）：
     * 抄错一个标签时，产物那一列印的是<b>词表里的正确标签</b>，而值查不到、印 【缺值】。
     * 真正会漂的是<b>映射的键</b>，只能在映射这一侧比。
     */
    record Ctx(Long tenantId,
                       QlzgSubjectDO subject,
                       Map<String, Object> attrs,
                       Map<String, QlzgParamSchemaItem> schemaByKey,
                       Map<Long, QlzgCaseDO> caseById,
                       Map<Long, String> sourceNameByCaseId,
                       Map<Long, Map<String, QlzgCaseAdjustmentDO>> adjustmentsByCaseId,
                       List<QlzgParamSchemaItem> factorItems,
                       Map<String, QlzgReportFieldDO> fieldsByKey) {
    }

    private Ctx loadCtx(Input input) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgReportDO report = input.report();
        Long subjectId = report == null ? null : report.getSubjectId();

        QlzgSubjectDO subject = subjectId == null ? null : subjectService.getSubject(subjectId);
        Map<String, Object> attrs = subject == null || subject.getAttrs() == null
                ? Map.of() : subject.getAttrs();

        List<ComparisonCase> cases = input.comparison() == null
                ? List.of() : nullSafe(input.comparison().cases());
        Map<Long, QlzgCaseDO> caseById = loadCases(tenantId, cases);
        Map<Long, String> sourceNames = loadSourceNames(tenantId, caseById.values());

        // 🔴 只能用 selectListBySubjectId：markFrozen 末尾有 .isNull(getFrozenAt)，
        //    所以「按当前 calculation_id 过滤调整行」那条路是【死的】（第 2 次运行更新 0 行）
        Map<Long, Map<String, QlzgCaseAdjustmentDO>> adjustments = subjectId == null
                ? Map.of() : loadAdjustments(subjectId);

        List<QlzgParamSchemaItem> paramSchema = nullSafe(input.paramSchema());
        Map<String, QlzgReportFieldDO> fieldsByKey = report == null || report.getId() == null
                ? Map.of()
                : QlzgReportRenderModel.indexByFieldKey(
                        reportFieldMapper.selectListByReportId(report.getId()));

        return new Ctx(tenantId, subject, attrs, indexSchemaByKey(paramSchema),
                caseById, sourceNames, adjustments, factorItemsOf(paramSchema), fieldsByKey);
    }

    private static Map<String, QlzgParamSchemaItem> indexSchemaByKey(List<QlzgParamSchemaItem> items) {
        Map<String, QlzgParamSchemaItem> index = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : items) {
            if (item != null && item.getKey() != null) {
                // 🔴 putIfAbsent：品类 schema 里重复的 key 是配置错误，
                //    取第一个与 QlzgReportRenderModel#indexByFieldKey 的口径一致
                index.putIfAbsent(item.getKey(), item);
            }
        }
        return index;
    }

    /** 只收 {@code factorItem()} 为真的项 —— 53 个因素项，顺序即 {@code param_schema} 的声明顺序 */
    private static List<QlzgParamSchemaItem> factorItemsOf(List<QlzgParamSchemaItem> items) {
        List<QlzgParamSchemaItem> factors = new ArrayList<>();
        for (QlzgParamSchemaItem item : items) {
            if (item != null && item.factorItem()) {
                factors.add(item);
            }
        }
        return factors;
    }

    private Map<Long, QlzgCaseDO> loadCases(Long tenantId, List<ComparisonCase> cases) {
        Set<Long> ids = new LinkedHashSet<>();
        for (ComparisonCase item : cases) {
            if (item != null && item.caseId() != null) {
                ids.add(item.caseId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        // 🔴 selectVisibleByIds 会【静默少给】：被删掉或对当前租户不可见的案例不在结果里。
        //    所以后面一律按 comparison.cases() 的顺序遍历、按 id 查这个 map ——
        //    少一个案例得到的是「那一列全是 【缺值】」，不是「表悄悄变窄一列」
        Map<Long, QlzgCaseDO> byId = new LinkedHashMap<>();
        for (QlzgCaseDO item : caseMapper.selectVisibleByIds(tenantId, ids)) {
            if (item != null && item.getId() != null) {
                byId.put(item.getId(), item);
            }
        }
        return byId;
    }

    private Map<Long, String> loadSourceNames(Long tenantId, Iterable<QlzgCaseDO> cases) {
        Set<Long> sourceIds = new LinkedHashSet<>();
        for (QlzgCaseDO item : cases) {
            if (item.getSourceId() != null) {
                sourceIds.add(item.getSourceId());
            }
        }
        Map<Long, String> names = new LinkedHashMap<>();
        for (Long sourceId : sourceIds) {
            QlzgCaseSourceDO source = caseSourceMapper.selectVisibleById(tenantId, sourceId);
            names.put(sourceId, source == null ? null : source.getSourceName());
        }
        return names;
    }

    /**
     * 按 {@code caseId → factorKey} 两级索引全部因素明细行（含
     * {@link QlzgCaseAdjustmentDO#SUBJECT_SELF} 那一组）
     *
     * <p>🔴 {@code selectListBySubjectId} 是 {@code ORDER BY caseId, factorKey, id} ASC，
     * <b>不是</b>显示序。显示序由 {@code factorSort} 决定，见 {@link #factorCategories}。
     */
    private Map<Long, Map<String, QlzgCaseAdjustmentDO>> loadAdjustments(Long subjectId) {
        Map<Long, Map<String, QlzgCaseAdjustmentDO>> index = new LinkedHashMap<>();
        for (QlzgCaseAdjustmentDO row : caseAdjustmentMapper.selectListBySubjectId(subjectId)) {
            if (row == null || row.getCaseId() == null || row.getFactorKey() == null) {
                continue;
            }
            index.computeIfAbsent(row.getCaseId(), key -> new LinkedHashMap<>())
                    .putIfAbsent(row.getFactorKey(), row);
        }
        return index;
    }

    // ================================================================ 三种取值源

    /**
     * {@code qlzg_subject.attrs} 里那一项的<b>展示文本</b>
     *
     * <p>🔴 末尾那段补 {@code %} 是必需的，判据与 {@code renderNumber} 的那一支<b>逐字同源</b>
     * （{@code DECIMAL}/{@code INT} 且 {@code storesFraction()}）：
     * {@code renderValueText} 对 {@code unit='%'} 的项<b>刻意</b>只出数字不带百分号，
     * 因为单位在标的详情页由 {@code QlzgSubjectRespVO.AttrView#unit} <b>单独</b>渲染。
     * 报告表格没有那一列，于是「建筑成新率」会印成「80」而参照件印的是「80%」
     * （{@code tech.txt:88}）—— 数字对、单位丢，而这类错<b>不报错</b>。
     *
     * <p>🔴 {@code STRING} 项<b>不补</b>：装修成新率是 STRING（参照件那一格的值是「无」），
     * 单位由评估师自己写在文本里，补一个就成了「无%」。
     *
     * @return 取不到时 {@code ""} ⇒ Builder 印 {@code 【缺值】}
     */
    private String attr(Ctx ctx, String key) {
        QlzgParamSchemaItem item = ctx.schemaByKey().get(key);
        String text = attrsProcessor.renderValueText(item, ctx.attrs().get(key));
        if (text == null || text.isBlank() || item == null || !item.storesFraction()) {
            return text == null ? "" : text;
        }
        QlzgParamTypeEnum type = item.typeEnum();
        return type == QlzgParamTypeEnum.DECIMAL || type == QlzgParamTypeEnum.INT
                ? text + "%" : text;
    }

    /** {@code attrs} 里那一项的<b>数值</b>（用于万元换算与算式） */
    private static BigDecimal attrNumber(Ctx ctx, String key) {
        // 🔴 asBigDecimal 对 Number 走 new BigDecimal(number.toString())，
        //    绝不 new BigDecimal(double) —— attrs 从 JSON 读回来 DECIMAL 是 Double
        return QlzgCalculationServiceImpl.asBigDecimal(ctx.attrs().get(key));
    }

    /**
     * 估价对象自身在某个可比因素上的取值（因素表的<b>最后两列</b>、以及描述表里若干行）
     *
     * @return 没有那一行时 {@code ""} ⇒ Builder 印 {@code 【缺值】}
     */
    private static String fac(Ctx ctx, String factorKey) {
        QlzgCaseAdjustmentDO row = subjectRow(ctx, factorKey);
        return row == null ? "" : nullSafe(row.getSubjectValue());
    }

    private static QlzgCaseAdjustmentDO subjectRow(Ctx ctx, String factorKey) {
        return ctx.adjustmentsByCaseId()
                .getOrDefault(QlzgCaseAdjustmentDO.SUBJECT_SELF, Map.of())
                .get(factorKey);
    }

    /** {@code qlzg_report_field} 里那一格的文本值 */
    private static String field(Ctx ctx, String fieldKey) {
        QlzgReportFieldDO row = ctx.fieldsByKey().get(fieldKey);
        return row == null ? "" : nullSafe(row.getValueStr());
    }

    // ================================================================ 可比实例主要情况表

    /**
     * 🔴 遍历的是 {@code comparison.cases()}（冻结快照里的顺序），不是 {@code caseById.values()}：
     * 列数与列序只有<b>一个</b>来源，而 {@code selectVisibleByIds} 会静默少给
     */
    private List<Map<String, String>> caseMainValues(Ctx ctx, ComparisonFacts comparison) {
        List<Map<String, String>> perCase = new ArrayList<>();
        for (ComparisonCase item : nullSafe(comparison.cases())) {
            perCase.add(caseMainValuesOfOne(ctx, item));
        }
        return perCase;
    }

    /**
     * 一个案例的 22 行。行标签逐字取自 {@link QlzgReportTableColumns#CASE_MAIN_ROWS}，
     * 由 {@code QlzgReportTableAssemblerMappingTest} 钉住「一个都没抄错」
     */
    Map<String, String> caseMainValuesOfOne(Ctx ctx, ComparisonCase item) {
        Map<String, String> values = new LinkedHashMap<>();
        QlzgCaseDO row = item == null || item.caseId() == null
                ? null : ctx.caseById().get(item.caseId());
        if (row == null) {
            // 🔴 不给 22 个空串：与给 null 逐字等价（lookup 对拿不到的键一律印 【缺值】），
            //    而显式列出 22 行会让「加一行标签忘了加一行取值」这件事看不见
            return values;
        }
        values.put("楼盘名称", nullSafe(row.getCommunityName()));
        values.put("地址", nullSafe(row.getAddress()));
        values.put("用途", nullSafe(row.getPurpose()));
        values.put("楼层", nullSafe(row.getFloorInfo()));
        values.put("建筑面积(㎡)", number(row.getBuildingArea(), QlzgReportFieldKindEnum.AREA));
        values.put("户型", nullSafe(row.getHouseLayout()));
        values.put("建筑类型", nullSafe(row.getBuildingType()));
        values.put("结构", nullSafe(row.getStructure()));
        values.put("朝向", nullSafe(row.getOrientation()));
        values.put("室内装修", nullSafe(row.getDecoration()));
        values.put("建成年代", row.getBuiltYear() == null ? "" : String.valueOf(row.getBuiltYear()));
        values.put("土地性质", nullSafe(row.getRightType()));
        values.put("权属情况", nullSafe(row.getOwnershipCondition()));
        values.put("成交总价(元)", number(row.getTransactionPrice(), QlzgReportFieldKindEnum.AMOUNT));
        values.put("成交单价(元/㎡)", number(row.getUnitPrice(), QlzgReportFieldKindEnum.AMOUNT));
        values.put("成交日期", date(row.getTransactionDate()));
        values.put("交易方式", nullSafe(row.getTransactionMode()));
        values.put("付款方式", nullSafe(row.getPaymentMode()));
        values.put("融资条件", nullSafe(row.getFinancingCondition()));
        values.put("交易税费负担", nullSafe(row.getTaxBurden()));
        values.put("交易目的", nullSafe(row.getTransactionPurpose()));
        // 🔴 sourceId 可以是 null（{@link #loadSourceNames} 也刻意跳过它），
        //    而 Map.of() 那类不可变 map 的 get(null) 抛 NPE、不像 HashMap 返回 null。
        //    Ctx 是包内可见的，装配它的地方不止 loadCtx 一处，别把「哪一格印 【缺值】」
        //    挂在传进来的是哪个 Map 实现上
        values.put("信息来源", sourceTextOf(row, ctx));
        return values;
    }

    /**
     * 「信息来源」那一格：挂着数据源就读数据源的名字，没挂就按佐证类型兜底
     *
     * <h3>🔴 兜底这一支不是装饰，它是人工录入案例【唯一】的取值来源</h3>
     * {@code QlzgCaseServiceImpl#resolveSourceId} 对 {@code source_type = MANUAL} <b>强制</b>
     * {@code source_id = NULL}（{@code CASE_SOURCE_TYPE_MISMATCH}，理由在它自己的 javadoc 里：
     * 给人工录入挂一个数据源等于伪造一个出处，而那个出处会带着署名文本进报告）。
     * 于是本方法诞生之前那一句「{@code sourceId == null} → 空串」对<b>每一条</b>人工录入的案例
     * 都印 {@code 【缺值】}（{@code QlzgReportTableBuilder#text} 把空串与 null 一律当缺值），
     * 而 §1.4 把手动录入做成一等公民、种子脚本 40 的案例<b>全部</b>是 MANUAL
     * ⇒ {@code mark_missing_count} 恒 ≥ 选用案例数 ⇒ R55（BLOCK）恒红
     * ⇒ 任何用了人工录入案例的报告<b>永远定不了稿</b>，而全程 200、无异常、无日志。
     * 🔴 这一格<b>不属于</b> {@code QlzgReportTableBuilder} 类注释里那三处「本来就不该有值」——
     * 参照件 {@code tech.txt} 的可比实例主要情况表这一行印的是「中介处调查」，它该有值。
     *
     * <h3>🔴 兜底文本取自 {@code evidence_kind}，不是一句写死的常量</h3>
     * 佐证类型是评估师当时登记的事实，{@code AGENT_CERT} 印「人工搜集（中介证明）」
     * 与参照件的「中介处调查」是同一件事的两种说法，而 {@code AUCTION_RECORD}
     * 印出来是「人工搜集（拍卖成交确认书）」—— 两者在纸面上读起来完全不同，
     * 这正是 {@link QlzgEvidenceKindEnum} 类注释里说的「分级」落点。
     * 写死一句「人工搜集录入」会让五条司法拍卖的案例在纸上与五条中介口头报价的案例长得一样，
     * 而那一格<b>正是</b>质询时第一个被问的地方（〔2018〕35 号第二十条要求写明取价依据）。
     *
     * <p>🔴 措辞与 {@code QlzgCaseDisclosureBuilder#MANUAL_TEMPLATE}
     * （「…人工搜集录入，佐证类型为「%s」…」）是同一事实的两份拷贝，改一处要改另一处。
     * 而 R47 判的是「S11 里<b>含</b>那段披露文本」—— 判「含」不判「等」，
     * 所以两处措辞漂移不会被任何规则发现，只会在纸面上同时出现两种说法。
     *
     * <p>🔴 认不出来的 {@code evidence_kind} <b>原样回显</b>，与
     * {@code QlzgCaseDisclosureBuilder#evidenceKindText} 同一条处置：
     * 回显一个陌生代码至少能看出「这里有个值、但它不在词表里」，那是枚举与库里的数据漂了的信号，
     * 不该被抹平成一句通用的「人工搜集」。
     */
    private static String sourceTextOf(QlzgCaseDO row, Ctx ctx) {
        if (row.getSourceId() != null) {
            // 🔴 判 sourceId 而不是判 sourceType：非 MANUAL 的行在历史数据里也可能没挂数据源，
            //    那种情况一样走下面那支兜底 —— 空串在纸上是 【缺值】，兜底文本至少是个事实
            return nullSafe(ctx.sourceNameByCaseId().get(row.getSourceId()));
        }
        String kind = row.getEvidenceKind();
        if (kind == null || kind.isBlank()) {
            return MANUAL_SOURCE_TEXT;
        }
        QlzgEvidenceKindEnum evidence = QlzgEvidenceKindEnum.of(kind);
        return MANUAL_SOURCE_TEXT + "（" + (evidence == null ? kind : evidence.getDescription()) + "）";
    }

    // ================================================================ 因素比较表

    /**
     * 五个类别 → 分组 → 因素行，纸上约 <b>64</b> 行
     * （53 因素 + 6 分组小标题 + 5 类别合计）
     *
     * <p>🔴 三层顺序各只有一个来源：
     * <ol>
     *   <li>类别顺序 = {@link MarketComparisonMethod#chainParamKeys()}，
     *       即算式<b>实际施加</b>的顺序。参照件的显示顺序不同
     *       （它把权益放在区位之前，且用「…调整」而不是「…修正」）——
     *       那是一处<b>已登记的刻意偏离</b>，见 {@code QlzgReportTableColumns#fixedRowLabelsOf}
     *       的 javadoc：这张表要描述的是实际施加的算式，不是参照件的排版。</li>
     *   <li>类别内分组顺序 = {@link QlzgFactorGroupEnum#values()} 的<b>声明顺序</b>。</li>
     *   <li>分组内条目顺序 = {@code factorSort}。🔴 它是<b>整表</b>的序号（1..53），
     *       不是组内序号，也不是类别内序号。</li>
     * </ol>
     *
     * <p>🔴 「单分组类别不出小标题行」这条规则由 <b>Builder</b> 执行
     * （{@code factorCompareTable} 里的 {@code groups.size() > 1}），本类不要自己判断：
     * 判断两次就是两份实现，而「交易情况 / 市场状况 / 权益状况三个类别各只有 1 个分组」
     * 这个事实只该有一处知道。
     */
    private List<QlzgReportTableBuilder.FactorCategory> factorCategories(Ctx ctx,
                                                                         ComparisonFacts comparison) {
        Map<String, ComparisonStep> stepByChainKey = new LinkedHashMap<>();
        for (ComparisonStep step : nullSafe(comparison.steps())) {
            if (step != null && step.chainParamKey() != null) {
                stepByChainKey.putIfAbsent(step.chainParamKey(), step);
            }
        }
        List<ComparisonCase> cases = nullSafe(comparison.cases());
        Map<String, QlzgCaseAdjustmentDO> subjectRows =
                ctx.adjustmentsByCaseId().getOrDefault(QlzgCaseAdjustmentDO.SUBJECT_SELF, Map.of());

        List<QlzgReportTableBuilder.FactorCategory> categories = new ArrayList<>();
        for (String chainParamKey : MarketComparisonMethod.chainParamKeys()) {
            String label = MarketComparisonMethod.chainLabelOf(chainParamKey);
            List<QlzgParamSchemaItem> declared = itemsOfChain(ctx, chainParamKey);
            List<QlzgReportTableBuilder.FactorGroup> groups = new ArrayList<>();
            for (QlzgFactorGroupEnum group : QlzgFactorGroupEnum.values()) {
                List<QlzgReportTableBuilder.FactorRow> rows = new ArrayList<>();
                for (QlzgParamSchemaItem item : declared) {
                    if (item.factorGroupEnum() == group) {
                        rows.add(factorRow(item, cases, ctx.adjustmentsByCaseId(), subjectRows));
                    }
                }
                if (!rows.isEmpty()) {
                    groups.add(new QlzgReportTableBuilder.FactorGroup(group.getLabel(), rows));
                }
            }
            ComparisonStep step = stepByChainKey.get(chainParamKey);
            categories.add(new QlzgReportTableBuilder.FactorCategory(label, groups,
                    step == null ? List.of() : nullSafe(step.caseCategoryTotals()),
                    subjectCategoryTotal(declared, subjectRows, label)));
        }
        return categories;
    }

    /**
     * 某个链环下声明的因素项，按 {@code factorSort} 升序
     *
     * <p>🔴 {@code factorSort} 为 {@code null} 时排到<b>最后</b>，绝不折成 0：
     * 折成 0 会让一个漏配序号的项排到整表最前面，看起来像「第一项」，
     * 而它其实是「没编号」。
     *
     * <p>🔴 {@code factorGroupEnum()} 认不出来的项在这里被丢掉是<b>安全的</b>：
     * {@code QlzgCategoryServiceImpl} 在解析品类时就对不认识的 {@code factor_group}
     * 抛 {@code CATEGORY_SCHEMA_INVALID}，所以那一支在运行期不可达。
     */
    private static List<QlzgParamSchemaItem> itemsOfChain(Ctx ctx, String chainParamKey) {
        List<QlzgParamSchemaItem> items = new ArrayList<>();
        for (QlzgParamSchemaItem item : ctx.factorItems()) {
            if (chainParamKey.equals(item.getChainParamKey()) && item.factorGroupEnum() != null) {
                items.add(item);
            }
        }
        items.sort(Comparator.comparing(QlzgParamSchemaItem::getFactorSort,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return items;
    }

    private static QlzgReportTableBuilder.FactorRow factorRow(
            QlzgParamSchemaItem item, List<ComparisonCase> cases,
            Map<Long, Map<String, QlzgCaseAdjustmentDO>> adjustments,
            Map<String, QlzgCaseAdjustmentDO> subjectRows) {
        List<QlzgReportTableBuilder.FactorCell> cells = new ArrayList<>(cases.size());
        for (ComparisonCase item2 : cases) {
            QlzgCaseAdjustmentDO row = item2 == null || item2.caseId() == null ? null
                    : adjustments.getOrDefault(item2.caseId(), Map.of()).get(item.getKey());
            // 🔴 缺行时【不】补 100：补了的话纸面与算术都对得上，
            //    而「这一项没人判过」这件事就再也看不见了。
            //    印 【缺值】 让 R55（BLOCK）拦下定稿 —— 那才是响的
            cells.add(row == null
                    ? new QlzgReportTableBuilder.FactorCell(null, null)
                    : new QlzgReportTableBuilder.FactorCell(row.getCaseValue(),
                            plain(row.getCoefficient())));
        }
        QlzgCaseAdjustmentDO self = subjectRows.get(item.getKey());
        return new QlzgReportTableBuilder.FactorRow(item.getLabel(), cells,
                self == null
                        ? new QlzgReportTableBuilder.FactorCell(null, null)
                        : new QlzgReportTableBuilder.FactorCell(self.getSubjectValue(),
                                plain(self.getCoefficient())));
    }

    /**
     * 估价对象自身那一列的类别合计
     *
     * <p>正常数据下它恒为 {@code 100}（自己与自己无差异，
     * {@link QlzgCaseAdjustmentDO#SUBJECT_SELF} 的 javadoc 就是这么写的）。
     * 🔴 仍然<b>算</b>一遍而不写死 {@code "100"}：写死的话，
     * 一处「对象自身系数被填成 102」的数据缺陷会被纸面掩盖成正常，
     * 而它会同时改掉 {@code C_k} 与归档快照。
     *
     * @return 这个链环下<b>一个因素项都没声明</b>时返回 {@code null} ⇒ 纸上 {@code 【缺值】}。
     *         🔴 此时<b>压根不能调</b> {@link QlzgFactorAggregator#categoryTotal}
     *         —— 它对空列表抛 {@code CASE_ADJUSTMENT_AGGREGATE_INVALID}，
     *         而「品类改版把某一类因素全删了」是合法状态，不该变成一次 500
     */
    private static String subjectCategoryTotal(List<QlzgParamSchemaItem> declared,
                                               Map<String, QlzgCaseAdjustmentDO> subjectRows,
                                               String chainLabel) {
        if (declared.isEmpty()) {
            return null;
        }
        List<BigDecimal> coefficients = new ArrayList<>(declared.size());
        for (QlzgParamSchemaItem item : declared) {
            QlzgCaseAdjustmentDO row = subjectRows.get(item.getKey());
            BigDecimal coefficient = row == null ? null : row.getCoefficient();
            // 🔴 这里【要】补齐：合计是算术，缺行按「无差异 = 100」补与不补逐字等价
            //    （C_k = 100 + Σ(c_f − 100)），而 categoryTotal 对 null 元素抛异常
            coefficients.add(coefficient == null
                    ? QlzgFactorAggregator.NO_DIFFERENCE : coefficient);
        }
        return plain(QlzgFactorAggregator.categoryTotal(coefficients, chainLabel));
    }

    // ================================================================ 求取比准价格

    private static List<QlzgReportTableBuilder.BenchmarkCaseRow> benchmarkCases(
            ComparisonFacts comparison) {
        List<QlzgReportTableBuilder.BenchmarkCaseRow> rows = new ArrayList<>();
        for (ComparisonCase item : nullSafe(comparison.cases())) {
            rows.add(new QlzgReportTableBuilder.BenchmarkCaseRow(
                    item == null ? null : item.comparableUnitPrice(),
                    item == null ? null : item.benchmarkUnitPrice()));
        }
        return rows;
    }

    private static List<QlzgReportTableBuilder.BenchmarkStepRow> benchmarkSteps(
            ComparisonFacts comparison) {
        List<QlzgReportTableBuilder.BenchmarkStepRow> rows = new ArrayList<>();
        for (ComparisonStep step : nullSafe(comparison.steps())) {
            if (step == null) {
                continue;
            }
            List<String> results = new ArrayList<>();
            for (String total : nullSafe(step.caseCategoryTotals())) {
                results.add(ratioText(total));
            }
            rows.add(new QlzgReportTableBuilder.BenchmarkStepRow(step.label(), results));
        }
        return rows;
    }

    /**
     * 把一个已反演的类别合计拼成参照件那个形状：{@code "100/103"}
     *
     * <p>🔴 反演（{@code 0.9709 → "103"}）<b>不在这里做</b>，只在 compose 里做一次 ——
     * 只有 compose 能读到冻结的 {@code frozen_value_json}。
     * 两张表读同一份字符串，见 {@link ComparisonStep#caseCategoryTotals()}。
     */
    private static String ratioText(String categoryTotal) {
        return categoryTotal == null || categoryTotal.isBlank()
                ? MARK_MISSING : "100/" + categoryTotal;
    }

    // ================================================================ 求取评估价格

    private static List<QlzgReportTableBuilder.WeightedCaseRow> weightedCases(
            ComparisonFacts comparison) {
        List<QlzgReportTableBuilder.WeightedCaseRow> rows = new ArrayList<>();
        for (ComparisonCase item : nullSafe(comparison.cases())) {
            rows.add(new QlzgReportTableBuilder.WeightedCaseRow(
                    item == null ? null : item.benchmarkUnitPrice(),
                    comparison.weightText()));
        }
        return rows;
    }

    // ================================================================ 方法适用性

    /**
     * 四个方法<b>永远各占一行</b>，顺序 = {@link QlzgReportTableColumns#METHOD_APPLICABILITY_ORDER}
     *
     * <p>🔴 那份清单<b>不是</b>枚举声明顺序（那里 COST 在 HYPOTHETICAL_DEVELOPMENT 之前），
     * 它照参照件（{@code tech.txt:470} / {@code result.txt:521}）排。
     * 顺序只有<b>一个</b>来源：{@code QlzgSampleRenderModel} 的样例也遍历它。
     *
     * <p>🔴 {@code QlzgMethodApplicabilityEnum.of} 认不出来时传 {@code null} 给 Builder，
     * <b>绝不猜</b>：兜成 {@code false} 的话纸上印「不适用」，
     * 读作「评估师判过了、判的是不适用」，而真相是<b>没人判过</b>。
     * 这张表要归档 30 年。
     */
    private List<QlzgReportTableBuilder.MethodApplicabilityRow> methodApplicabilityRows(Ctx ctx) {
        List<QlzgReportTableBuilder.MethodApplicabilityRow> rows = new ArrayList<>();
        for (QlzgValuationMethodEnum method : QlzgReportTableColumns.METHOD_APPLICABILITY_ORDER) {
            String key = METHOD_APPLIES_PREFIX + method.getCode().toLowerCase(Locale.ROOT);
            QlzgMethodApplicabilityEnum verdict = QlzgMethodApplicabilityEnum.of(field(ctx, key));
            rows.add(new QlzgReportTableBuilder.MethodApplicabilityRow(
                    method.getDescription(),
                    verdict == null ? null : verdict.isTheoreticallyApplicable(),
                    verdict == null ? null : verdict.isObjectivelyApplicable(),
                    field(ctx, key + REASON_SUFFIX)));
        }
        return rows;
    }

    // ================================================================ 估价对象基本状况及评估结果

    /**
     * 13 行。🔴 四个 {@code (万元)} 行的纪律：<b>先在【元】上减完，再各自换算一次</b>
     *
     * <p>分两次换算（每个减项各自先换成万元、再相减）会在第 2 位小数上漂：
     * {@code 1355453.68 − 500000 − 12345.67} 一次换算是 {@code 84.31} 万元，
     * 而先各自换成 {@code 135.55} / {@code 50.00} / {@code 1.23} 再减是 {@code 84.32}。
     * 差的那 100 元在一份抵押报告上不是四舍五入，是账对不上。
     */
    Map<String, String> subjectResultValues(Ctx ctx, Input input) {
        QlzgProjectDO project = input.project();
        QlzgCalcResultRespVO result = input.calcResult();
        BigDecimal marketValueYuan = marketValueOf(project, result);
        BigDecimal mortgageYuan = attrNumber(ctx, "mortgage_secured_claim_amount");
        BigDecimal otherYuan = attrNumber(ctx, "other_priority_claim_amount");

        Map<String, String> values = new LinkedHashMap<>();
        values.put("房屋坐落", attr(ctx, "location"));
        // 🔴 取 attrs 的 right_holder（《不动产权证书》记载的权利人），【不】取委托人行的
        //    client_name。两者在参照件里就是不同的人：委托人是银行、权利人是业主，
        //    把委托人印在「产权人」那一格是一份会说谎的报告，而它照样能定稿。
        //    与房屋登记状况表的「权利人」是【同一个键】（houseRegisterValues 读 right_holder），
        //    所以两张表在这一格上不可能分叉
        values.put("产权人", attr(ctx, "right_holder"));
        values.put("不动产权证书号", attr(ctx, "cert_no"));
        values.put("建筑面积(㎡)", attr(ctx, "building_area"));
        values.put("分摊土地使用权面积(㎡)", attr(ctx, "apportioned_land_area"));
        values.put("价值时点", project == null ? "" : date(project.getBaseDate()));
        // 🔴 读 field 而不是写死「人民币」：S10 的 field_keys 里已经有 currency 这个键、
        //    正文已经在印同一个事实。写死字面量就是第二个事实源，会静默分叉
        values.put("币种", field(ctx, "currency"));
        values.put("市场价值(万元)", wan(marketValueYuan));
        values.put("已抵押担保债权价值(万元)", wan(mortgageYuan));
        values.put("其他法定优先受偿款(万元)", wan(otherYuan));
        values.put("抵押价值(万元)", wan(mortgageValueOf(marketValueYuan, mortgageYuan, otherYuan)));
        values.put("评估单价(元/㎡)", result == null
                ? "" : number(result.getFinalUnitPrice(), QlzgReportFieldKindEnum.AMOUNT));
        values.put("评估总价大写", result == null ? "" : nullSafe(result.getFinalValueInWords()));
        return values;
    }

    /**
     * 市场价值（元），带值类型守卫
     *
     * <p>🔴 值类型<b>先读结果确定行、回落项目行</b>：{@code finalValue} 这个数<b>自己的</b>声明是
     * {@code qlzg_calc_result.value_type} —— 结果确定页那个下拉框「默认取项目上登记的那一个，
     * 可以改」，于是两列<b>可以不一致</b>。只读项目行的话，一份在项目上登记为市场价值、
     * 在结果确定时改成清算价值的测算，仍然会把清算价值印在「市场价值(万元)」那一行。
     * 回落是因为那一格可以留空（下拉框是 {@code clearable} 的，存进去的是 {@code null}）。
     *
     * @return 值类型非空且不是 {@link #MARKET_VALUE_TYPE} 时 {@code null} ⇒ 纸上 {@code 【缺值】}
     */
    private static BigDecimal marketValueOf(QlzgProjectDO project, QlzgCalcResultRespVO result) {
        if (result == null || result.getFinalValue() == null) {
            return null;
        }
        String valueType = result.getValueType();
        if (valueType == null || valueType.isBlank()) {
            valueType = project == null ? null : project.getValueType();
        }
        if (valueType != null && !valueType.isBlank() && !MARKET_VALUE_TYPE.equals(valueType.trim())) {
            return null;
        }
        return result.getFinalValue();
    }

    /**
     * 抵押价值 = 市场价值 − 已抵押担保债权 − 其他法定优先受偿款
     *
     * <p>🔴 三个数<b>任一</b>为空就返回 {@code null}，绝不把空的当 0：
     * 0 读作「查过了，没有优先受偿款」，于是抵押价值 == 市场价值，
     * 而银行是照着这一行定放贷额度的。{@code 【缺值】} 读作「没查到」，
     * 那才是事实。与脚本 45「绝不给 {@code default_value} 0」是同一条理由。
     */
    private static BigDecimal mortgageValueOf(BigDecimal marketValue, BigDecimal mortgage,
                                              BigDecimal other) {
        if (marketValue == null || mortgage == null || other == null) {
            return null;
        }
        return marketValue.subtract(mortgage).subtract(other);
    }

    /** 元 → 万元。🔴 中间精度 6 位，展示的那一次舍入交给 {@code formatNumber}（scale 2） */
    private static String wan(BigDecimal yuan) {
        if (yuan == null) {
            return "";
        }
        return number(yuan.divide(TEN_THOUSAND, 6, RoundingMode.HALF_UP),
                QlzgReportFieldKindEnum.AMOUNT);
    }

    // ================================================================ 估价师签名

    /**
     * 🔴 行序 = {@code project.appraiserUserIds} 的<b>列表顺序</b>
     *
     * <p>那个字段的 javadoc 写的就是「用 {@code List} 不用 {@code Set}：
     * 列表顺序就是报告署名的顺序」，而 {@code QlzgOrgAppraiserMapper} 与
     * {@code AdminUserApi#getUserMap} <b>都不保证</b>返回序 ——
     * 所以一律按那份列表遍历、用 map 查，两个 map 只作查找。
     * 顺序错了的表现是「第一署名人与第二署名人互换」，
     * 而那是要报备的法定记载事项，全程 200、无异常。
     */
    private List<QlzgReportTableBuilder.AppraiserRow> appraiserRows(Ctx ctx, QlzgProjectDO project) {
        List<Long> userIds = project == null ? null : project.getAppraiserUserIds();
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        Map<Long, AdminUserRespDTO> users = adminUserApi.getUserMap(userIds);
        Map<Long, String> certNoByUserId = new LinkedHashMap<>();
        for (QlzgOrgAppraiserDO appraiser
                : orgAppraiserMapper.selectListByTenantIdAndUserIds(ctx.tenantId(), userIds)) {
            if (appraiser != null && appraiser.getUserId() != null) {
                certNoByUserId.putIfAbsent(appraiser.getUserId(), appraiser.getCertNo());
            }
        }
        LocalDate signDate = project.getReportDate();
        List<QlzgReportTableBuilder.AppraiserRow> rows = new ArrayList<>(userIds.size());
        for (Long userId : userIds) {
            if (userId == null) {
                continue;
            }
            AdminUserRespDTO user = users.get(userId);
            rows.add(new QlzgReportTableBuilder.AppraiserRow(
                    user == null ? "" : nullSafe(user.getNickname()),
                    nullSafe(certNoByUserId.get(userId)),
                    signDate));
        }
        return rows;
    }

    // ================================================================ 四张描述表

    /** 土地实物状况表（7 行，参照件 {@code tech.txt:59} 起） */
    Map<String, String> landPhysicalValues(Ctx ctx) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("估价对象", ctx.subject() == null ? "" : nullSafe(ctx.subject().getSubjectName()));
        values.put("四至", attr(ctx, "land_boundary"));
        values.put("使用权面积(㎡)", attr(ctx, "apportioned_land_area"));
        values.put("形状", fac(ctx, "factor_land_shape"));
        values.put("规划及限制条件", join(
                fac(ctx, "factor_planning_condition"),
                fac(ctx, "factor_land_use_control"),
                attr(ctx, "cert_end_date")));
        values.put("地形、地势、水文、土壤及工程地质", join(
                fac(ctx, "factor_land_topography"),
                fac(ctx, "factor_soil_geology")));
        values.put("开发程度", fac(ctx, "factor_land_development_degree"));
        return values;
    }

    /** 建筑物实物状况表（23 行，参照件 {@code tech.txt:87-115}） */
    Map<String, String> buildingPhysicalValues(Ctx ctx) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("建筑结构", fac(ctx, "factor_building_structure"));
        values.put("建成年代", attr(ctx, "built_year"));
        values.put("利用现状", attr(ctx, "occupancy_status"));
        values.put("建筑成新率", attr(ctx, "observed_condition_rate"));
        values.put("建筑类型", attr(ctx, "building_type"));
        values.put("所在楼层/总楼层", floorText(attr(ctx, "floor_no"), attr(ctx, "total_floor")));
        values.put("楼房平面形状", attr(ctx, "building_plan_shape"));
        values.put("总单元数", attr(ctx, "unit_count"));
        values.put("单元户数", attr(ctx, "household_per_unit"));
        values.put("户型结构", fac(ctx, "factor_spatial_layout"));
        values.put("外墙", attr(ctx, "exterior_wall"));
        values.put("朝向", attr(ctx, "orientation"));
        values.put("临街状况", fac(ctx, "factor_street_frontage"));
        values.put("小区定位", attr(ctx, "community_grade"));
        values.put("平面布置", attr(ctx, "floor_plan"));
        values.put("层高", fac(ctx, "factor_floor_height"));
        values.put("维护保养", fac(ctx, "factor_maintenance"));
        values.put("设施设备", join(
                fac(ctx, "factor_water_supply_drainage"),
                fac(ctx, "factor_electricity"),
                fac(ctx, "factor_gas"),
                fac(ctx, "factor_fiber_broadband"),
                fac(ctx, "factor_smart_network"),
                fac(ctx, "factor_elevator")));
        values.put("其他设施设备", attr(ctx, "facility_other"));
        values.put("公共通道装修", attr(ctx, "decoration_public_area"));
        values.put("室内装修", attr(ctx, "decoration"));
        values.put("物业管理", fac(ctx, "factor_property_management"));
        values.put("装修成新率", attr(ctx, "decoration_condition_rate"));
        return values;
    }

    /** 房屋登记状况表（12 行，参照件 {@code tech.txt:127} 起） */
    Map<String, String> houseRegisterValues(Ctx ctx) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("不动产权证书号", attr(ctx, "cert_no"));
        values.put("权利人", attr(ctx, "right_holder"));
        values.put("共有情况", fac(ctx, "factor_ownership_form"));
        values.put("座落", attr(ctx, "location"));
        values.put("不动产单元号", attr(ctx, "real_estate_unit_no"));
        values.put("权利类型", attr(ctx, "right_category"));
        values.put("权利性质", attr(ctx, "right_type"));
        values.put("用途", attr(ctx, "usage"));
        values.put("面积", areaText(attr(ctx, "land_area"), attr(ctx, "building_area")));
        values.put("使用期限", attr(ctx, "cert_end_date"));
        values.put("权利其他状况", attr(ctx, "right_other_condition"));
        values.put("附记", attr(ctx, "cert_remark"));
        return values;
    }

    /**
     * 权益状况表（9 行，参照件 {@code result.txt:323-336}）
     *
     * <p>🔴 这一张<b>只在结果报告里</b>；技术报告把同样的内容写成散文
     * （{@code tech.txt:145-160}）。归属由工厂的 {@code Delivery.RESULT} 管，本类不过滤。
     */
    Map<String, String> equityValues(Ctx ctx) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("用途", attr(ctx, "usage"));
        values.put("土地使用权", attr(ctx, "right_type"));
        values.put("共有情况", fac(ctx, "factor_ownership_form"));
        values.put("用益物权", fac(ctx, "factor_usufruct_right"));
        values.put("担保物权", fac(ctx, "factor_security_interest"));
        values.put("租赁或占用情况", attr(ctx, "occupancy_status"));
        values.put("拖欠税费情况", fac(ctx, "factor_tax_arrears"));
        values.put("查封等形式限制权利情况", fac(ctx, "factor_seizure_restriction"));
        values.put("权属清晰情况", fac(ctx, "factor_title_clarity"));
        return values;
    }

    /**
     * 区位状况描述表（11 行，参照件 {@code tech.txt:165-203}）
     *
     * <p>🔴 结果报告的区位状况<b>不用这张表</b>（{@code result.txt:346-365} 写的是六段散文），
     * 归属是 {@code Delivery.TECHNICAL}。
     */
    Map<String, String> locationDescValues(Ctx ctx) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("坐落及方位", join(attr(ctx, "location"), fac(ctx, "factor_area_position")));
        values.put("与相关场所的距离", fac(ctx, "factor_distance_to_key_place"));
        values.put("商业繁华度", attr(ctx, "commercial_prosperity"));
        values.put("住宅小区", attr(ctx, "surrounding_communities"));
        values.put("道路等级及路网条件", fac(ctx, "factor_road_condition"));
        values.put("公共交通及对内交通状况", fac(ctx, "factor_transit_mode"));
        values.put("交通管制情况", fac(ctx, "factor_traffic_control"));
        values.put("停车方便程度", fac(ctx, "factor_parking_convenience"));
        values.put("城市基础设施状况", fac(ctx, "factor_infrastructure"));
        values.put("公共服务设施", fac(ctx, "factor_public_service_facility"));
        values.put("周围环境和景观", join(
                fac(ctx, "factor_natural_environment"),
                fac(ctx, "factor_human_environment"),
                fac(ctx, "factor_landscape")));
        return values;
    }

    // ================================================================ 私有助手

    /**
     * 把一格里该有的多项并列起来（跳过空白项）
     *
     * <p>🔴 全空 ⇒ 返回 {@code ""} ⇒ Builder 印 {@code 【缺值】}。
     * 部分空 ⇒ 只并列有值的那几项：参照件的一格里本来就是散文式的并列，
     * 印一个孤零零的分号比少印一项更难读
     */
    private static String join(String... parts) {
        StringBuilder text = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                continue;
            }
            if (text.length() > 0) {
                text.append(FACTOR_SEPARATOR);
            }
            text.append(part);
        }
        return text.toString();
    }

    /**
     * 房屋登记状况表「面积」那一行：{@code 共用宗地面积X平方米/房屋建筑面积Y平方米}
     *
     * <p>🔴 参照件 {@code tech.txt:135} 逐字就是这个形状（一行里两个面积）。
     * 两个都空 ⇒ {@code ""} ⇒ {@code 【缺值】}；只空一个 ⇒ 只印有的那一个
     */
    private static String areaText(String landArea, String buildingArea) {
        boolean hasLand = landArea != null && !landArea.isBlank();
        boolean hasBuilding = buildingArea != null && !buildingArea.isBlank();
        if (!hasLand && !hasBuilding) {
            return "";
        }
        if (hasLand && hasBuilding) {
            return "共用宗地面积" + landArea + "平方米/房屋建筑面积" + buildingArea + "平方米";
        }
        return hasLand ? "共用宗地面积" + landArea + "平方米" : "房屋建筑面积" + buildingArea + "平方米";
    }

    /** {@code 所在楼层/总楼层} 那一行，形如 {@code 12/33}（与案例的 {@code floor_info} 同形） */
    private static String floorText(String floorNo, String totalFloor) {
        boolean hasFloor = floorNo != null && !floorNo.isBlank();
        boolean hasTotal = totalFloor != null && !totalFloor.isBlank();
        if (hasFloor && hasTotal) {
            return floorNo + "/" + totalFloor;
        }
        return hasFloor ? floorNo : (hasTotal ? totalFloor : "");
    }

    /**
     * 系数与金额的展示文本：{@code 102.0000 → "102"}、{@code 0 → "0"}
     *
     * <p>🔴 {@code toPlainString} 而不是 {@code toString}：
     * {@code new BigDecimal("100").stripTrailingZeros().toString()} 是 {@code "1E+2"}，
     * 那会原样印进客户手里的报告
     */
    private static String plain(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private static String number(BigDecimal value, QlzgReportFieldKindEnum kind) {
        // 🔴 item 传 null：这几格是【案例的】或【结果行的】数，没有对应的 param_schema 项，
        //    于是小数位走 kind 的默认值 —— 与 Builder 里 number(...) 的口径逐字相同
        String rendered = QlzgReportValueFormatter.formatNumber(value, kind, null);
        return rendered == null ? "" : rendered;
    }

    private static String date(LocalDate value) {
        String rendered = QlzgReportValueFormatter.formatDate(value);
        return rendered == null ? "" : rendered;
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static <T> List<T> nullSafe(List<T> values) {
        return values == null ? List.of() : values;
    }

}
