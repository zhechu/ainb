package cn.enlev.ainb.module.qlzg.dal.dataobject.calculation;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 一次测算 DO —— {@code qlzg_calculation}
 *
 * <h3>🔴🔴 这张表<b>不为任何评估方法建列</b>，24 个方法共用同一张表</h3>
 * §8.5 列了 24 个 {@code ValuationMethod}，MVP 实现其中 4 个
 * （比较法 / 收益法 / 成本法 / 假设开发法）。给每个方法建自己的列
 * （比较法的 {@code case_ids}、收益法的 {@code discount_rate}、成本法的
 * {@code replacement_cost}……）看着更规整，后果是：
 * 加第 5 个方法就要 ALTER 这张表，而 ALTER 一张存了 30 年历史测算的表
 * 是要停机的；更要紧的是<b>「按标的列出它跑过哪几次测算」</b>这个查询
 * （I3 的「结果确定」页就是它）会变成「哪几列不全空」的猜测。
 * 所以方法特有的输入输出全部进 {@link #inputSnapshot} / {@link #outputSnapshot}，
 * 只有<b>所有方法都有</b>的那几个（方法码、结果值、区间、状态）才建列。
 *
 * <h3>🔴 {@link #inputSnapshot} 与 {@link #outputSnapshot} 是 {@code NOT NULL}</h3>
 * 两列都是 {@code json NOT NULL}（脚本 04:155-156），这是<b>刻意</b>的：
 * 一行没有输入快照的测算等于一个无法复现的数 ——
 * 而 §11.3.2 要求「15/30 年后翻档案仍能解释报告里的每一个数字」。
 * 🔴 所以<b>测算失败也要写行</b>（{@code status=FAILED}，两列写当时的输入与错误输出），
 * 不能「失败就不入库」：失败的测算同样是审计对象
 * （「你算过三次，为什么只给我看成功那一次」），
 * 而它不入库的表现是评估师重新点一次测算，什么提示都没有。
 *
 * <h3>🔴 {@link #reportId} 可空，回填义务在 {@code bindReport(...)}</h3>
 * 与 {@code qlzg_calc_result} / {@code qlzg_provenance} 同一件事：
 * 测算发生在 M0 作业流的第 ⑤ 步，报告行要到 I4 成文才有。
 * 🔴 I4 建报告时<b>必须</b>调 {@code QlzgCalculationService#bindReport(...)}
 * 把这批行的 {@code report_id} 补上，否则 {@code idx_report} 查出来是空的，
 * 表现是报告的测算依据表整张空白，HTTP 200、无异常。
 * 脚本 15 把这条义务写成了方法名，不是注释。
 *
 * <h3>🔴 一个标的下可以有多行，且<b>没有唯一键</b>，这是刻意的</h3>
 * 脚本 04 建的三个索引（{@code idx_report} / {@code idx_subject_method}
 * / {@code idx_status}）里没有一个是 UNIQUE。理由：
 * 同一个标的、同一个方法<b>可以</b>跑两次 ——
 * 参数改了重算一次、案例终选变了重算一次。
 * 加 {@code uk (subject_id, method_code)} 的后果是重算变成覆盖，
 * 而覆盖会毁掉 {@code engine_version} 留痕（见
 * {@link QlzgCalcResultDO} 与 {@code QlzgParamSnapshotDO} 的类注释）。
 * 🔴 于是「取这个标的最新一次比较法测算」必须在 Java 侧显式
 * {@code ORDER BY id DESC LIMIT 1}，而不是指望库里只有一行。
 *
 * <h3>🔴 D5「同输入两次跑结果 bit 级一致」的四条实现约束</h3>
 * 脚本 04:142-149 写得很清楚，这里只记与 DO 相关的两条：
 * <ol>
 * <li><b>全程 {@code BigDecimal}</b>，显式指定 scale 与 {@code RoundingMode}
 *     （默认 HALF_UP，scale 由 {@code qlzg_category.param_schema} 声明）。
 *     {@link #resultValue} 三列是 {@code decimal(24,2)}，
 *     🔴 但<b>中间步骤不许先 {@code setScale(2)}</b> ——
 *     在链路中间就舍入，两次跑因为中间顺序不同会得到不同的末位，
 *     而「顺序不同」是重构时最容易发生的。</li>
 * <li><b>装配 JSON 用 {@code LinkedHashMap}</b>，不用 {@code HashMap}。
 *     后者遍历顺序不稳定，同样的输入两次写出的 {@code output_snapshot}
 *     文本不同 —— 解析后相等，但「diff 两次结果」这个排障动作会一直报差异，
 *     而 D5 的验收恰恰要靠这个 diff。</li>
 * </ol>
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_calculation", autoResultMap = true)
@KeySequence("qlzg_calculation_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCalculationDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属报告，弱引用 {@code qlzg_report.id}
     *
     * <p>🔴 可空，见类注释里「回填义务在 bindReport」那一段。
     */
    private Long reportId;

    /**
     * 标的编号，弱引用 {@code qlzg_subject.id}，{@code NOT NULL}
     *
     * <p>🔴 一次测算必然属于一个标的：没有标的就没有面积、区位、权利性质，
     * 也就没有任何一个方法能算。所以这一列<b>不</b>跟着 {@link #reportId}
     * 一起放开 —— 放开它等于允许「不知道在给谁估」的测算行存在。
     */
    private Long subjectId;

    /**
     * 评估方法码，取值为 {@code QlzgValuationMethodEnum} 的 24 个 code 之一
     *
     * <p>🔴 落库前<b>三件事都要查</b>，三句错误码不能共用一句
     * （完整理由写在 {@code QlzgValuationMethodEnum} 的类注释里）：
     * <ol>
     * <li>码是不是 24 个之一 → 不是则 {@code CALCULATION_METHOD_UNKNOWN}；</li>
     * <li>品类的 {@code method_codes.allowed} 允不允许 → 不允许则
     *     {@code CALCULATION_METHOD_NOT_ALLOWED}；</li>
     * <li>MVP 实现了没有 → 没实现则 {@code CALCULATION_METHOD_NOT_IMPLEMENTED}。</li>
     * </ol>
     * 🔴 第 3 条的权威来源是 {@code ValuationMethod} 的 Bean 注册表，
     * <b>不是</b>枚举上的某个 flag —— 两份清单会朝两个方向各自漂移。
     */
    private String methodCode;

    /**
     * 🔴 全部输入：参数快照 ID 列表 + 案例集 ID 列表 + 标的属性 + 开关
     *
     * <p>「开关」指的是 {@code qlzg_discount_rate.discount_convention}
     * 这类会影响结果的口径选择（期中 / 期末折现）。
     * 🔴 两种口径差半个周期的折现，而它在结果值上看不出来 ——
     * 不写进快照的话，三年后无人能解释这个数是怎么来的（§4.4 未核实事项①）。
     *
     * <p>🔴 {@code NOT NULL}，见类注释。缺参数时落 {@code CALCULATION_INPUT_REQUIRED}，
     * <b>不许</b>用默认值补上空缺：补上的默认值会一路算进结果，
     * 而 {@code output_snapshot} 里看不出它是补的。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> inputSnapshot;

    /**
     * 🔴 全部输出，<b>含中间步骤</b>
     *
     * <p>「含中间步骤」是这一列与 {@link #resultValue} 的全部差别：
     * 比较法的修正链（{@code AdjustmentChain} 五步：交易情况 → 市场状况 →
     * 区位 → 实物 → 权益）每一步之后的值都要存，
     * 这样「你重算一遍给我看」才能逐步对得上（脚本 04:140-141）。
     * 只存一个终值的话，质询现场评估师手上只有一个数，
     * 而问询函问的是「你这 1.08 的市场状况修正系数是怎么来的」。
     *
     * <p>⚠️ 🔴 修正链<b>没有</b>独立的表（全仓没有 {@code qlzg_adjustment}
     * / {@code qlzg_calc_step}），它就是本列里的一个数组。
     * 🔴 所以那个数组<b>必须是数组，不能是对象</b>：MySQL 的 {@code json} 列
     * 会按键长升序重排对象的键（本仓在 {@code ext_json} 与 {@code score_detail}
     * 上已经栽过两次），而修正链的<b>顺序就是它的语义</b> ——
     * 五步连乘，换了顺序结果不同，而 R34
     * （{@code calc.adjustmentChainProduct} 落在 [0.6, 1.6]）判的就是那个连乘积。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> outputSnapshot;

    /**
     * 🔴 测算引擎版本号，代码里维护，改了算法就升版本
     *
     * <p>{@code varchar(32) NOT NULL}。它与 {@code qlzg_param_snapshot} 合起来
     * 才构成「可复现」：快照冻住<b>输入</b>，本列冻住<b>算法</b>。
     *
     * <p>🔴 「改了算法就升版本」是<b>人</b>的纪律，没有任何机制会提醒。
     * 忘记升的后果是静默的：同样 {@code input_snapshot} 的两行测算
     * 带着<b>相同</b>的 {@code engine_version} 却有<b>不同</b>的 {@code result_value}，
     * 而「同版本同输入必须同输出」正是 D5 的验收断言 ——
     * 于是那次改动会被判定为「引擎不确定」，排查方向整个跑到并发与随机数上去，
     * 实际原因是一处 {@code setScale} 的舍入模式被改了而版本号没动。
     */
    private String engineVersion;

    /**
     * 该方法得出的评估值
     *
     * <p>🔴 可空：{@code status=FAILED} 的行没有结果值。
     * 不要把它改成 {@code NOT NULL DEFAULT 0} ——
     * 「算失败」与「算出来是 0」在报告上是两件完全不同的事，
     * 而 0 会被后面的综合环节当成一个有效值参与平均。
     */
    private BigDecimal resultValue;

    /**
     * 区间上界（如有）
     *
     * <p>🔴 只有 {@code value_type} 为区间型、或方法本身产出区间时才有值。
     * 与 {@link #resultValueLower} <b>必须同时有或同时无</b>：
     * 只有一个界的话，报告上会渲染出「XX 万元 ~ 」这样的半截句子，
     * 而模板层不会报错。
     */
    private BigDecimal resultValueUpper;

    /**
     * 区间下界（如有），见 {@link #resultValueUpper}
     */
    private BigDecimal resultValueLower;

    /**
     * 耗时（毫秒）
     *
     * <p>🔴 记的是<b>引擎计算</b>的耗时，不含写库与序列化。
     * §15.4 的性能验收（1 万条量级 ≤ 800 ms）量的是接口整体，
     * 而这一列是用来回答「慢在算还是慢在存」的 ——
     * 混在一起记的话，一次批量落库变慢会被读成「引擎变慢了」。
     */
    private Integer durationMs;

    /**
     * 状态，取值为 {@code QlzgCalculationStatusEnum}：SUCCESS / FAILED / STALE
     *
     * <p>🔴 STALE 是<b>自动标记</b>（输入变了但没重算），I3 就要做。
     * 脚本 07 的 R11（{@code calc.staleCount == 0}，BLOCK）在种子里
     * {@code enabled = 0}，它的 description 原话是
     * 「实现顺序是<b>先做自动标记（I3）</b>，再开这条规则；标记不做，这条规则永远为空真」。
     * 🔴 一条永远为空真的 BLOCK 规则比没有规则更坏：复核清单上它一直绿着。
     *
     * <p>🔴 刻意<b>不</b>提供「手工把 STALE 改回 SUCCESS」的接口 ——
     * 那个接口的唯一用途是让复核清单变绿，而它不重算任何东西。
     * 改回 SUCCESS 的正确方式是重算一次（写一行新的）。
     */
    private String status;

    /**
     * 溯源编号列表，弱引用 {@code qlzg_provenance.id}
     *
     * <p>🔴 用 {@code List<Long>}（JSON 数组）而不是关联表：
     * 这是一份<b>有序</b>的清单，顺序对应报告里数字出现的先后，
     * 而关联表要么另建一列存序、要么按 id 排（那是入库顺序，不是阅读顺序）。
     *
     * <p>🔴 与 {@code qlzg_param_snapshot.provenance_id} 的方向相反：
     * 那一列是「这个参数快照对应哪条溯源」，本列是「这次测算产生了哪些溯源」。
     *
     * <p>🔴 回填 {@code qlzg_provenance.report_id} 时<b>两列都要走</b>
     * （{@code QlzgReportServiceImpl#bindEvidence} 把它们并成一个集合）：
     * 本列装的是 CASE（每条终选案例一行）与 CALC（每一步算式一行），
     * 而它们全都是<b>这次测算</b>产出的证据 —— 用了这次测算的报告，
     * 报告正文上那些案例与算式就是它的依据，没有「不该属于报告」这回事。
     *
     * <p>⚠️ 本列此前写着「回填不走本列，因为混着几类」，那句话在 I6 之前是对的
     * （那时本列<b>恒为空</b>，走不走都一样），在 I6 之后是<b>错的</b>：
     * 照它做的话，报告正文上一个单价点开源溯弹层，
     * 拿不到任何一条案例、也拿不到任何一步算式 —— 而 D8 的判据①③④
     * 恰好就是这三样。改这一列的语义要连 {@code bindEvidence} 一起改，
     * 两边是同一个事实的两份拷贝。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> provenanceIds;

}
