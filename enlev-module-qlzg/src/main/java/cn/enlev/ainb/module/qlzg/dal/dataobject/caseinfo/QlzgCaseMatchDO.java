package cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 案例匹配记录 DO —— {@code qlzg_case_match}（一次召回的结果快照）
 *
 * <h3>🔴 I2 只建 DO 与 Mapper，<b>不建 Service 写路径</b></h3>
 * {@link #calculationId} 是 {@code NOT NULL} 且引用 {@code qlzg_calculation.id}，
 * 而那张表由<b>脚本 04 建、I3 才用</b>。I2 若开出写路径，就只有两种做法：
 * 给 {@code calculationId} 填一个假值（那会在 I3 上线时变成一批无法归属的孤儿行，
 * 而它们<b>看起来是正常数据</b>），或者把列改成可空（那会破坏
 * 「一条匹配记录必然属于某次测算」这个不变量，而 R48 正是靠数它来判定的）。
 *
 * <p>所以 I2 的召回与打分以<b>预览</b>形态交付：接口返回打分后的候选案例，
 * <b>不落库</b>。I3 建出 {@code qlzg_calculation} 之后再把同一份结果存成本表的快照。
 * 🔴 「预览」与「落库」必须调<b>同一个</b>召回器与<b>同一个</b>打分器 ——
 * 这与 §11.9.1 对规则引擎的要求是同一条纪律（{@code preview} 与 {@code commit}
 * 必须用同一份规则、同一套表达式求值器）。分成两套实现的后果是
 * 「预览时看到 5 条、存下来只有 3 条」，而评估师会以为是数据被别人改了。
 *
 * <h3>🔴 {@link #score} 与 {@link #scoreDetail} 必须一起写，不能只写分数</h3>
 * §11.2.4 要求 {@code score_detail} 逐项存「为什么这条案例排第一」。
 * 只存一个总分的后果在质询现场才出现：评估师被问
 * 「你为什么选了这条 3 公里外、两年前的案例，而不是那条同小区的」，
 * 他手上只有一个 78.5 和一个 82.0，答不出构成。
 * 而这份报告要保存 30 年。
 *
 * <h3>🔴 {@link #rejectedReason} 是 HITL 第 ② 闸，不是可选备注</h3>
 * 终选闸要求<b>淘汰的案例必须写理由</b>。这一条既是人工介入点，也是应对质询的证据：
 * 「系统给了 8 条候选、评估师选了 3 条」这个事实本身没有价值，
 * 有价值的是「另外 5 条为什么被否」。
 * 所以 {@link #selected} 为 0 时 {@code rejectedReason} 应当非空 ——
 * 但<b>不做数据库约束</b>：召回预览阶段会先写入全部候选（此时都还没被看过），
 * 约束会让预览落库直接失败。校验点在终选动作那一步（I3）。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_case_match", autoResultMap = true)
@KeySequence("qlzg_case_match_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCaseMatchDO extends TenantBaseDO {

    /**
     * {@link #selected} 的取值：已被评估师终选
     */
    public static final Integer SELECTED_YES = 1;

    /**
     * {@link #selected} 的取值：未终选（默认）
     */
    public static final Integer SELECTED_NO = 0;

    private Long id;

    /**
     * 所属测算，弱引用 {@code qlzg_calculation.id}（脚本 04 建表，I3 使用）
     *
     * <p>🔴 {@code NOT NULL}，见类注释里「I2 只建 DO 与 Mapper」那一段。
     */
    private Long calculationId;

    /**
     * 标的编号，弱引用 {@code qlzg_subject.id}
     *
     * <p>🔴 一次测算可能有多个标的（一项目多标的），每个标的各自召回一批案例。
     * 少了这一列，{@code idx_subject_selected} 就没法按标的数「选中了几条」，
     * 而 R48 的判定（{@code count(selected=1) < 3}）是<b>按标的</b>做的 ——
     * 三个标的各选 1 条不等于选够了 3 条。
     */
    private Long subjectId;

    /**
     * 案例编号，弱引用 {@code qlzg_case.id}
     */
    private Long caseId;

    /**
     * 命中了哪几层召回，JSON 数组（如 {@code [1, 2, 3, 5]}）
     *
     * <p>🔴 用 {@code List<Integer>} 而不是 {@code Map}：这是一份<b>有序</b>的层号清单，
     * 层号本身就是全部信息。存成对象的话，键名会成为第二份需要维护的口径
     * （{@code layer1} 还是 {@code L1} 还是 {@code city}），而前端展开解释时要按层号排序。
     *
     * <p>🔴 后三层（面积 / 时点 / 距离）是<b>软</b>过滤，所以「没命中第 6 层」
     * <b>不代表这条案例不该出现</b> —— 它只是没有加距离分。
     * 前端不能把这个数组渲染成「通过 / 未通过」的勾选框，那会让评估师以为
     * 缺了一层就是不合格，从而手动排除掉一条本可用的远案例
     * （而市场不活跃区域恰恰只有远案例）。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Integer> recallLayerHits;

    /**
     * 🔴 确定性打分的总分（D5 验收项：<b>同输入两次跑分数一致</b>）
     *
     * <p>🔴 用 {@code BigDecimal} 而不是 {@code double}：权重表里全是小数
     * （+2.5 这类），double 累加会得到 {@code 78.49999999999999}，
     * 两次跑的<b>字符串形式</b>不一致 —— 而 D5 的验收是「bit 级一致」，
     * 前端展示与 {@code score_detail} 逐项相加都要对得上总分。
     */
    private BigDecimal score;

    /**
     * 逐项得分，前端可展开解释
     *
     * <p>🔴 顶层是 {@code {items: [...], total_max: N}} 两个键，
     * {@code items} 的每一项是<b>六个</b>键：
     * {@code {item, label, tier, score, note, reason}}。
     * <ul>
     *   <li>{@code note} 是<b>配置里</b>那句说明（{@code case_score_weights.items[].note}），
     *       稳定、不随这一次召回变化；</li>
     *   <li>{@code reason} 是<b>算出来</b>的解释，恒非空。</li>
     * </ul>
     * 🔴 六个键而不是五个，多出来的 {@code reason} 是这份东西<b>存在的理由</b>：
     * 「不可比」与「命中兜底档」的分数都是 0，只有 {@code reason} 能分开它们 ——
     * 「标的没填建筑面积，这一项没法比」要评估师去补标的属性，
     * 「面积差 42.3%，超出最高档」要他去看那条案例是不是真的可比。
     * 合成一句「0 分」的话，{@code score_detail} 就只剩下一个总分的作用，
     * 而 §11.2.4 明写它<b>不是</b>体验加分项，是应对质询的必需品。
     *
     * <p>🔴 {@code items} <b>有序</b>，顺序取自
     * {@code qlzg_category.case_score_weights.items} 的数组顺序；
     * 打分器用 {@code LinkedHashMap} 装配，不用 {@code HashMap} ——
     * 后者遍历顺序不稳定，两次跑出的 JSON 文本不同，
     * 虽然解析后相等，但「diff 两次结果」这个排障动作会一直报差异。
     *
     * <p>⚠️ 🔴 但<b>落库之后键序会被 MySQL 重排</b>：{@code json} 列按
     * 「键长升序、同长按字节序」存对象（本仓在 {@code ext_json} 上已经栽过一次，
     * 那次是承诺「按 {@code sort} 保序」而实际不保）。
     * 所以库里那一份的每个明细项读出来是
     * {@code {item, note, tier, label, score, reason}}，与内存里的顺序<b>不同</b>。
     * 这不影响 D5：MySQL 的重排是<b>确定性</b>的，两次跑写进去的字节仍然一样。
     * 它影响的是<b>排障</b> —— 拿内存里的 JSON 文本去和库里的 {@code SELECT} 结果
     * 逐字符比对会一直报差异，而两边都没错。要比就比<b>解析之后</b>的结构
     * （与 {@code contractSync.spec.ts} 比契约副本时同一条口径：不比字节）。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> scoreDetail;

    /**
     * 是否被评估师终选：{@link #SELECTED_YES} / {@link #SELECTED_NO}
     *
     * <p>🔴 R47 与 R48 都只数 {@code selected = 1} 的行，<b>不数候选行</b>。
     * 召回出 8 条不代表有 8 个可比案例 —— 那是候选，不是选择。
     */
    private Integer selected;

    /**
     * 终选人
     */
    private Long selectedBy;

    /**
     * 终选时间
     */
    private LocalDateTime selectedAt;

    /**
     * 🔴 淘汰理由（HITL 第 ② 闸，见类注释）
     */
    private String rejectedReason;

    /**
     * 排序（按 {@link #score} 降序写入，{@code idx_calculation(calculation_id, sort)}）
     *
     * <p>🔴 存<b>写死时的名次</b>而不是每次查询时 {@code ORDER BY score DESC}：
     * 权重表（{@code qlzg_category.case_score_weights}）是<b>可以被改的</b>，
     * 改了之后重新排序会让一份已经出过的报告里的「案例一 / 案例二 / 案例三」
     * 悄悄换人 —— 而报告正文是按名次引用的。
     * 快照必须冻住当时的顺序。
     */
    private Integer sort;

}
