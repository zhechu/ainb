package cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 因素级修正明细 DO —— {@code qlzg_case_adjustment}（一个案例 × 一个因素项 = 一行）
 *
 * <h3>这张表是「可比因素比较及修正表」的唯一数据源</h3>
 * 住宅品类 53 项因素 × 3 个案例 + 53 项 × 估价对象自身 = <b>212 行</b>。
 * 它同时喂两个消费方：
 * <ol>
 *   <li><b>聚合</b>：{@code QlzgFactorAggregator} 按 {@code chain_param_key} 归组，
 *       算出五步修正链每一步对该案例的系数（{@code C_k = Σc_f − (n_k − 1) × 100}，
 *       再 {@code 100 ÷ C_k}），结果冻进 {@code qlzg_param_snapshot.frozen_value_json}；</li>
 *   <li><b>渲染</b>：报告的「可比因素比较及修正表」逐行印出
 *       因素名 / 对象取值 / 对象系数 / 三个案例各自的取值与系数，
 *       外加 6 个分组小标题行与 5 个类别合计行。</li>
 * </ol>
 * 两个消费方读的是<b>同一批行</b>，所以「纸上印的 102」与「算式里用的 102」
 * 天然是同一个数 —— 这正是把明细落成表而不是塞进 JSON 列的全部理由。
 *
 * <h3>🔴 为什么<b>不</b>存进 {@code qlzg_case.attrs}</h3>
 * {@link QlzgCaseDO} 的类注释是本仓最重的禁令之一：
 * 「一份没有事实源的 JSON 一旦被规则读，就再也没有人能说清『这个键合法吗』」。
 * 而 {@code attrs} 描述的是<b>案例自身</b>的客观属性（它有几层、什么朝向），
 * 本表描述的是<b>案例与某个估价对象之间</b>的比较结论（朝向差多少、该修正多少）——
 * 同一条案例对不同标的的修正系数<b>不一样</b>，所以它在结构上就不属于 {@code qlzg_case}。
 *
 * <h3>🔴 键在 {@code subject_id}，不在 {@code calculation_id}</h3>
 * 明细必须在<b>参数确认之前</b>可编辑：作业流是
 * ④ 录因素明细 → ⑤ 参数确认（冻结）→ ⑥ 测算，
 * 而冻结要把明细聚合成系数，所以明细先于测算存在。
 * 若键在 {@code calculation_id} 上，「录明细」这个动作就得先有一次测算，
 * 而那次测算没有系数可用 —— 死锁。
 * {@link #calculationId} 因此是<b>冻结时回填</b>的（照 {@code QlzgParamSnapshotDO#reportId} 的先例）。
 *
 * <h3>🔴 {@link #caseId} 用 {@code 0} 作哨兵，不用 {@code NULL}</h3>
 * 参照件的因素表最左边两列是「估价对象」自己（取值 + 系数恒为 100），
 * 它不是一条案例，所以需要一个「不是案例」的取值。
 *
 * <p>用 {@code NULL} 的话唯一索引 {@code uk_subject_case_factor}
 * <b>挡不住重复</b>：MySQL 的唯一索引把每个 {@code NULL} 都当成互不相等，
 * 于是「估价对象 / 楼层」这一格可以被插入任意多次，
 * 而聚合器与渲染器都只能取其中一条 —— 取哪条<b>取决于查询顺序</b>。
 * 这正是风险表第 19 条记的那个形状（{@code qlzg_param} 除主键外没有唯一键），
 * 失效方向是「界面填了 101、算式用了 102、全程无异常」。
 *
 * <p>{@code 0} 作哨兵是本仓既有口径（{@code tenant_id = 0} 表示平台级行）。
 * 🔴 消费方判「这一行是不是估价对象自身」一律用 {@link #SUBJECT_SELF}，
 * 不要写裸 {@code 0L}，也不要用 {@code caseId == null}。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_case_adjustment", autoResultMap = true)
@KeySequence("qlzg_case_adjustment_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCaseAdjustmentDO extends TenantBaseDO {

    /**
     * {@link #caseId} 的哨兵值：这一行描述的是<b>估价对象自身</b>，不是任何案例
     *
     * <p>🔴 它的 {@link #coefficient} 恒为 {@code 100}（自己与自己无差异），
     * 存在的意义是给报告的因素表提供左边那两列（对象取值 / 对象系数）。
     */
    public static final Long SUBJECT_SELF = 0L;

    private Long id;

    /**
     * 标的编号，弱引用 {@code qlzg_subject.id}
     *
     * <p>🔴 见类注释「键在 {@code subject_id}」那一段。
     */
    private Long subjectId;

    /**
     * 冻结本行的那次测算，弱引用 {@code qlzg_calculation.id}
     *
     * <p>🔴 <b>可空</b>，冻结时回填。录明细阶段还没有测算。
     *
     * <p>它的用途有两个，<b>都不是</b>解锁判据（理由见 {@link #frozenAt}）：
     * ① <b>审计</b> —— 「这一行是为哪次测算冻的」，三年后翻档案时
     * 能把它与 {@code qlzg_param_snapshot} 上同一 {@code calculation_id} 的那批系数对上；
     * ② <b>标脏</b> —— 改一格已冻结的明细时，Service 用它把那次测算标成 STALE
     * （{@code QlzgCalculationMapper#markStale}），否则界面上那条测算结果
     * 仍然显示着旧系数算出来的数，而库里已经不是那个数了。
     */
    private Long calculationId;

    /**
     * 案例编号，弱引用 {@code qlzg_case.id}；{@link #SUBJECT_SELF} 表示估价对象自身
     *
     * <p>🔴 {@code NOT NULL}，理由见类注释「用 {@code 0} 作哨兵」那一段。
     */
    private Long caseId;

    /**
     * 因素键，取自 {@code qlzg_category.param_schema} 里某个
     * {@code factorItem() == true} 项的 {@code key}（如 {@code floor}、{@code orientation}）
     *
     * <p>🔴 <b>弱引用，没有外键约束</b>，所以它可以变成孤儿
     * （品类改版把「楼层」改名成「所在楼层」，本表的行没跟着迁）。
     * 孤儿行是一条<b>完全合法</b>的数据，任何一处都不会报错，
     * 而它会凭空改掉类别合计 —— 实测 {@code C_k} 从 102 变 132、
     * 修正系数从 0.9804 变 0.7576，<b>评估值低约 23%</b>，
     * 且两个值都在 {@code param_schema.range [0.5, 2.0]} 之内，区间校验拦不住。
     *
     * <p>🔴 所以聚合方<b>必须按 {@code param_schema} 的声明项集</b>来收，
     * 不能「把查到的行全传进去」。护栏见
     * {@code QlzgFactorAggregatorTest.orphanRowWouldSilentlyShiftTheTotal}。
     */
    private String factorKey;

    /**
     * 修正系数，<b>100 制</b>（{@code 100} = 与估价对象无差异，{@code 102} = 案例优 2%）
     *
     * <p>🔴 <b>可空</b>：评估师建了行但还没填数。缺值时聚合方按
     * {@code QlzgFactorAggregator.NO_DIFFERENCE} 补，含义是「这一项两边没差别」，
     * 而<b>不是</b>「这一项不存在」—— 两者在算术上恰好等价
     * （{@code C_k = 100 + Σ(c_f − 100)}，而 100 的偏离量是 0），
     * 但在<b>报告的因素表</b>上不等价：前者那一行照样要印出来。
     *
     * <p>🔴 存 100 制而不是小数制（{@code 1.02}）：与参照件逐字一致
     * （xlsx 的 {@code G50:G64} 就是 102 / 100 / 98 这样的整数），
     * 也与报告纸上印的 {@code 100/103} 这个<b>文本</b>口径一致。
     * 存小数制的话纸上要 {@code × 100} 再印，而 {@code storesFraction()}
     * 那条纪律（{@code unit = "%"} 表示库里存小数）针对的是 {@code param_schema}，
     * 本列<b>不是</b> {@code %} 单位项，别把两条口径混起来。
     */
    private BigDecimal coefficient;

    /**
     * 估价对象在这一项上的取值，<b>展示用文本</b>
     *
     * <p>🔴 用 {@code varchar} 不用 {@code decimal}：因素项既有数值型
     * （建筑面积 120.50）也有文本型（朝向「南」、楼层「12/33」、装修「精装」），
     * 而这一列的唯一用途是<b>印在因素表的「取值」栏里</b>，不参与算式
     * （算式只用 {@link #coefficient}）。
     * 分成两列（一个 decimal 一个 varchar）会让渲染方去猜该读哪一列，
     * 猜错的表现是因素表的取值栏整列空白，HTTP 200、无异常。
     *
     * <p>⚠️ 它<b>刻意不</b>与 {@code qlzg_subject.attrs} 里的同名键做一致性校验：
     *  attrs 存的是归一化后的值（可能是 {@code BigDecimal}），本列存的是评估师
     *  在因素表上<b>愿意让读者看到</b>的那个写法（例如 attrs 里是 {@code 12}，
     *  纸上要写「12/33」）。两者语义不同，强行一致会让「12/33」这种写法存不进去。
     */
    private String subjectValue;

    /**
     * 案例在这一项上的取值，展示用文本。口径同 {@link #subjectValue}
     */
    private String caseValue;

    /**
     * 取值理由 / 判断说明
     *
     * <p>🔴 这一列是 R36（「有没有依据」）在因素级的落点。
     * 参照件里朝向那一行写的是「正南&gt;东南&gt;西南&gt;正东&gt;东北&gt;正北/正西&gt;西北」——
     * 一句排序口径，就是全部依据。没有它的话，评估师填的每一个 102 都只有一个数字，
     * 质询现场被问「凭什么这个案例的朝向比标的差 2%」时答不出来，
     * 而这份报告要保存 30 年。
     *
     * <p>⚠️ <b>可空但不该为空</b>：MVP 不做非空校验（{@code ref_table_code} 落地之前，
     * 「照表取值」的那些行本来就没有话要说）。脚本 41 的种子数据一律带上。
     */
    private String judgementNote;

    /**
     * 取值参照的版本化参考表编码，如 {@code ref_floor_price_diff_city}（楼层价差表）
     *
     * <p>🔴 MVP <b>一律留空</b>。参考表本身存 {@code qlzg_param.value_json}
     * （{@code scope = PARAM}、{@code source_type = ORG_INTERNAL}），
     * 而 {@code qlzg_org_reference_table} 那张版本化的配置表是 I5 的活。
     *
     * <p>留着这一列的理由与 {@code QlzgParamSchemaItem#refTableCode} 完全一样：
     * 因素明细行要能说出「这个 102 是照着哪张表定的」。
     */
    private String refTableCode;

    /**
     * 冻结时刻。<b>非空即不可变</b>
     *
     * <p>🔴 「用不可变代替复制」：参数快照是<b>每次测算各存一行</b>的
     * （{@code QlzgParamSnapshotDO} 类注释：「两次测算各存一行、各带自己的版本号」），
     * 而本表若也照抄，3 个案例 × 53 项 = 159 行会在每次重算时复制一遍，
     * 一年下来一个标的能攒几千行完全相同的数据。
     * 所以这里改成：行只有一份，冻结时盖上时间戳，之后不许改。
     *
     * <p>⚠️ 这带来的代价必须写明，否则会被当成 BUG 报上来：
     * <b>明细一旦冻结就不能再改，重算只会聚合出同样的系数。</b>
     * 解锁的判据在 Service 层而不是这一列上，而它是<b>标的级</b>的：
     * 「这个标的名下<b>没有任何</b>非 DRAFT 报告」时允许解冻重填
     * （评估师跑完测算才发现填错、此时还没出报告，是真实且常见的顺序）。
     * 报告一旦成文（{@code status != DRAFT}，含 {@code VOIDED}）就永久锁死 ——
     * 判据与 {@code QlzgFileRetentionChecker} 那一条同源：
     * 纸上的因素表必须永远等于当时聚合用的那批行。
     *
     * <p>🔴 为什么不是更细的<b>测算级</b>判据（「{@link #calculationId} 那次测算没被非 DRAFT
     * 报告引用」）—— 那一版曾经写在注释里，从未被实现，而它也<b>不够</b>：
     * <ul>
     *   <li>报告与测算的关联是<b>反向</b>的（{@code qlzg_calculation.report_id}，
     *       由 {@code bindReport} 回填），而 {@code qlzg_report} 上没有 {@code calculation_id}。
     *       于是「这次测算出过报告吗」要两跳才答得出来，而 {@code report_id} 可空、
     *       回填是<b>义务</b>不是约束 —— 漏回填的测算在测算级判据下会被判成「没出过报告」，
     *       一行本该永久锁死的明细被放开，全程 200 无异常；</li>
     *   <li>标的级判据只多锁住一种情形：同一标的上已有成文报告、
     *       而这一行是<b>之后</b>才被冻的。那种行要么属于后来换的一批可比案例、
     *       要么属于品类改版后新增的因素项 —— 两种都不该在一份已交付报告的
     *       因素表还锁着的时候被改。多锁的方向是安全的，少锁的方向不是。</li>
     * </ul>
     * ⚠️ 所以 {@link #calculationId} 在 MVP 里的用途是<b>审计</b>（「这一行是为哪次测算冻的」）
     * 与「改一格就把那次测算标 STALE」，<b>不是</b>解锁判据。别照着旧注释去实现测算级判据。
     */
    private LocalDateTime frozenAt;

}
