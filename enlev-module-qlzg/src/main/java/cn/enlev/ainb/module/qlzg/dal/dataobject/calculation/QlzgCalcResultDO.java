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
 * 测算结果确定 DO —— {@code qlzg_calc_result}（多方法综合）
 *
 * <h3>🔴 这一行是报告上那个数的<b>直接</b>来源，不是某一次测算</h3>
 * {@code qlzg_calculation} 一行是「用某个方法算了一次」，
 * 本表一行是「综合了几次测算之后，最终取这个值」。
 * 报告正文里的评估结论、中文大写金额、单价，全部取自本表，
 * <b>不</b>取自 {@code qlzg_calculation.result_value}。
 * 🔴 搞反的后果是报告上的数与评估师在「结果确定」页选的数不是同一个，
 * 而两处都不会报错。
 *
 * <h3>🔴 {@link #determinationReason} 是 R08 的判定对象，而 R08 是 BLOCK</h3>
 * 法第 26 条要求「综合分析」，多方法结果差异大时必须说明取舍理由。
 * R08 的 expr 是
 * {@code calc.determinationReasonLen >= p.minLen && !calc.determinationReasonBanOnly}，
 * 参数 {@code {"minLen":50,"banPhrases":["经综合分析","综合确定"]}}。
 * 🔴 两半都要看：
 * <ul>
 * <li><b>长度 ≥ 50</b>。这一半是弱的 —— 凑够 50 字很容易；</li>
 * <li><b>不能只由禁语构成</b>。这一半才是真正的约束：
 *     「经综合分析，综合确定为 XXX 万元」这句话有 15 个字，
 *     把禁语剔掉之后剩下的长度为 0 → {@code banOnly = true} → BLOCK。
 *     🔴 判据是「剔掉禁语之后还剩多少」，<b>不是</b>「含不含禁语」——
 *     含禁语但另有实质内容（「经综合分析，因标的所在商圈近两年
 *     可比成交集中于 2024 年下半年，故对市场状况修正取较高权重，确定为 XXX 万元」）
 *     是<b>合格</b>的，禁语在这里是行文习惯，不是敷衍。</li>
 * </ul>
 * 🔴 这也解释了 {@code QlzgCombineTypeEnum#PROFESSIONAL_JUDGMENT} 为什么
 * 不是一个「其他」兜底档：它是唯一一档<b>没有算式可查</b>的，
 * {@link #determinationReason} 是它的全部证据，所以 R08 对它最有意义。
 *
 * <h3>🔴 {@link #deviationRate} 的离散度是<b>算出来的</b>，不是填进来的</h3>
 * R09（{@code calc.deviationRate <= p.threshold}，{@code {"threshold":0.20}}，WARN）
 * 判的就是它。各方法结果差异超过 20% 意味着「这几个方法里至少有一个不适用」——
 * 比较法与收益法差一倍，通常不是市场的事，是其中一边的参数错了。
 * 🔴 所以本列<b>不许</b>由前端提交：让评估师自己填离散度，
 * 等于让他自己决定 R09 触发不触发。它由 Service 从
 * {@link #calculationIds} 指向的那几行的 {@code result_value} 算出。
 *
 * <h3>🔴 {@link #finalValueInWords} 是 R07 的判定对象</h3>
 * 中文大写金额与小写金额不一致，是评估报告最常见的硬伤
 * （「壹佰贰拾万元整」配 1,200,000.00 是对的，配 120,000.00 就是事故）。
 * 🔴 本列<b>由 {@link #finalValue} 生成</b>，不接受前端直接写 ——
 * 前端写的话，改了小写忘了改大写，而 R07 只在复核时才跑。
 *
 * <h3>🔴 {@link #reportId} 由脚本 15 放开为可空</h3>
 * 「结果确定」页（I3）按标的查、不按报告查，而报告行要到 I4 才有。
 * 脚本 15 同时补了 {@code idx_subject (subject_id)}：
 * {@code idx_report_subject} 以 {@code report_id} 打头，
 * {@code report_id} 为 NULL 时按标的查用不上它（前缀断了）。
 * 🔴 I4 建报告时<b>必须</b>调 {@code bindReport(...)} 回填，
 * 否则 {@code idx_report_subject} 查出来是空的，报告上的评估结论整段缺失，
 * HTTP 200、无异常。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_calc_result", autoResultMap = true)
@KeySequence("qlzg_calc_result_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCalcResultDO extends TenantBaseDO {

    private Long id;

    /**
     * 所属报告，弱引用 {@code qlzg_report.id}
     *
     * <p>🔴 可空，见类注释。脚本 15 放开的，回填义务在 {@code bindReport(...)}。
     */
    private Long reportId;

    /**
     * 标的编号，弱引用 {@code qlzg_subject.id}，{@code NOT NULL}
     *
     * <p>🔴 一个标的可以有<b>多行</b>（库里没有唯一键）：
     * 评估师先按算术平均综合了一版，复核打回来改成加权，
     * 又存一版。两行都留着是对的 —— 改判本身是审计对象。
     * 🔴 所以「取这个标的当前的结果」必须显式 {@code ORDER BY id DESC LIMIT 1}，
     * 不要指望只有一行。
     */
    private Long subjectId;

    /**
     * 参与综合的各次测算 ID 列表，弱引用 {@code qlzg_calculation.id}
     *
     * <p>🔴 {@code combine_type=SINGLE} 时也必须填，且只有一项 ——
     * 「单一方法」是<b>综合方式</b>的一种，不是「没有综合」。
     * 留空的话 {@link #deviationRate} 算不出来（分母为空），
     * 而 R09 对一个 NULL 的离散度不会触发，看起来像「离散度合格」。
     *
     * <p>🔴 用 {@code List<Long>}（JSON 数组）而不是关联表，
     * 理由与 {@code qlzg_calculation.provenance_ids} 相同：顺序有语义
     * （报告正文按「方法一 / 方法二」引用），而关联表要么另建一列存序、
     * 要么按 id 排（入库顺序 ≠ 阅读顺序）。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> calculationIds;

    /**
     * 综合方式，取值为 {@code QlzgCombineTypeEnum} 的五档之一
     *
     * <p>🔴 {@code NOT NULL}，且 {@code WEIGHTED} 时 {@link #weights} 必填
     * （{@code QlzgCombineTypeEnum#requiresWeights()} 就是这件事的判据）。
     *
     * <p>🔴 平台<b>不</b>给推荐权重（§11.4.3）：推荐权重的后果是
     * 每一个机构都用同一套权重，而报告上写的是「本机构根据标的实际情况确定」——
     * 那句话会变成假的。
     */
    private String combineType;

    /**
     * 加权时的权重表，{@code combine_type=WEIGHTED} 时必填
     *
     * <p>🔴 键是 {@code qlzg_calculation.id}（字符串形式，JSON 对象的键只能是字符串），
     * 值<b>不是裸数值</b>而是 {@code {"weight": 0.6, "reason": "…"}}。
     * §11.4.3 的原话是「{@code weights}：加权时的权重<b>及理由</b>」——
     * 一个只有数值的权重回答不了质询现场那句「凭什么它占 60%」。
     *
     * <p>🔴 权重之和必须<b>正好</b>为 1（{@code compareTo}，不是 {@code abs(x-1)<eps}），
     * 且<b>每一项都要能对上 {@link #calculationIds} 里的一次测算</b>：
     * 多出一个键 = 给一次没参与综合的测算分了权重，
     * 少一个键 = 那次测算被静默忽略（它的结果值照样显示在页面上）。
     * 两个方向都由 {@code QlzgCalcResultServiceImpl#validateWeights} 拦
     * （{@code CALC_RESULT_WEIGHTS_MISMATCH}）。
     *
     * <p>⚠️ 🔴 本列是 JSON <b>对象</b>，而 MySQL 的 {@code json} 列会按键长升序重排。
     * 这里恰好<b>无害</b>：权重表按测算 id 取值，不按键序读。
     * 但要拿它渲染「方法一 60% / 方法二 40%」这种有序文本的话，
     * 顺序得从 {@link #calculationIds} 来，<b>不能</b>从本列的键序来。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> weights;

    /**
     * 最终评估值
     *
     * <p>🔴 报告结论上的那个数。可空是因为草稿阶段允许「先建结果确定行、
     * 值待定」，而 I4 出稿时闸 A 会拦掉空值。
     */
    private BigDecimal finalValue;

    /**
     * 最终单价
     *
     * <p>🔴 <b>不</b>由 {@link #finalValue} 除以面积自动算：
     * 单价的口径（建筑面积 / 套内面积 / 占地面积）随品类变，
     * 而分母取错的表现是「单价差 20%」，在报告上看不出任何异常。
     * 由 Service 按 {@code qlzg_category} 声明的口径算，算式进
     * {@code qlzg_provenance.formula_text}。
     */
    private BigDecimal finalUnitPrice;

    /**
     * 🔴 中文大写金额 → R07 一致性校验，见类注释
     *
     * <p>🔴 {@code varchar(255)}，由 {@link #finalValue} 生成，不接受前端写。
     */
    private String finalValueInWords;

    /**
     * 价值类型（市场价值 / 抵押价值 / 清算价值……）
     *
     * <p>🔴 与 {@code qlzg_calculation} 上的区间上下界相关：
     * 清算价值通常是「市场价值 × 折扣」，那个折扣是一个<b>参数</b>
     * （{@code param_schema} 里 scope=PARAM 的一项），
     * 不是写死在引擎里的常数。
     */
    private String valueType;

    /**
     * 🔴 为什么取这个值 → R08（BLOCK），见类注释
     *
     * <p>🔴 {@code varchar(2000)}。R08 的判据是「剔掉禁语之后还剩多少字」，
     * 而 {@code minLen = 50} 是对<b>剔完之后</b>的长度要求还是对全文的要求，
     * 由 I5 的 loader 决定（expr 里两个事实
     * {@code determinationReasonLen} 与 {@code determinationReasonBanOnly} 是分开的，
     * 所以两半各判各的：长度判全文，禁语判「剔完是否为空」）。
     */
    private String determinationReason;

    /**
     * 各方法结果的离散度，🔴 超 0.20 触发 R09 WARN
     *
     * <p>🔴 {@code decimal(8,4)}，是个<b>比率</b>不是百分数（0.20 不是 20）。
     * 存成 20 的话 R09 恒触发，而它是 WARN，复核清单上会一直黄着 ——
     * 一直黄的警告等于没有警告。
     *
     * <p>🔴 由 Service 算，不接受前端提交，见类注释。
     */
    private BigDecimal deviationRate;

    /**
     * 溯源编号列表，弱引用 {@code qlzg_provenance.id}
     *
     * <p>🔴 本列存的是<b>综合环节自己产生</b>的溯源（比如「权重取自机构内部规定第 X 条」），
     * 而各次测算自己的溯源在 {@code qlzg_calculation.provenance_ids} 上。
     * 两列<b>不要合并</b>：合并之后「这个数字的依据」与「这个权重的依据」
     * 在报告上会渲染成同一段，而质询问的是前者。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> provenanceIds;

}
