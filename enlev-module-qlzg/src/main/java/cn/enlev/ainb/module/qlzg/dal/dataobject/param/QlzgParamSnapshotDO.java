package cn.enlev.ainb.module.qlzg.dal.dataobject.param;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 参数口径冻结快照 DO —— {@code qlzg_param_snapshot}
 *
 * <h3>🔴 这张表是「15/30 年后可复现」的<b>唯一</b>实现方式</h3>
 * §11.3.2 与脚本 03:714-717 的表头注释说的是同一件事：
 * {@code qlzg_param} 会被后续更新（新一年的资本化率、新发布的基准地价），
 * 报告出稿后参数库变了，报告里的数字<b>不能</b>跟着变 ——
 * 否则三年后翻档案，报告结论无法解释。
 *
 * <p>🔴 本表 + {@code qlzg_calculation.engine_version} 合起来才构成「可复现」：
 * 快照冻住<b>输入</b>，engine_version 冻住<b>算法</b>。
 * 少任何一个都不行 —— 只有快照的话，引擎改了算法，同样的输入会算出不同的数，
 * 而报告里那个数是旧算法算的，看不出来。
 * 🔴 这也是 D5 验收项④ / 测试 #42 断言⑤「engine_version 进指纹」的意思：
 * 同 {@code input_snapshot} + 不同 {@code engine_version} <b>允许</b>结果不同，
 * 但必须留痕 —— 而留痕就是 {@code engine_version} 这一列本身
 * （两次测算各存一行、各带自己的版本号），<b>不需要</b>再加一个哈希列。
 * 加哈希列的话，「结果变没变」这个问题的答案会取决于谁先写谁后写，
 * 而现在的形状是「两行都在，各说各的版本」，这恰好是质询时要看的。
 *
 * <h3>🔴 冻结时机是 {@code qlzg_calculation} <b>创建时</b>，不是报告出稿时</h3>
 * §11.3.2 明写。差别的后果很具体：出稿时才冻的话，
 * 从测算到出稿之间（M0 的作业流里是 ⑤ 测算 → ⑥ 成文 → ⑦ 复核 → ⑧ 导出，
 * 中间可能被复核打回来重做）参数库若被改过，
 * 冻下来的就<b>不是</b>算出那个数时用的值，而报告看不出来。
 *
 * <h3>🔴 {@code source_type} 与 {@code basis} 是增量脚本 15 补的</h3>
 * 脚本 03 建表时只冻了「值」（{@link #frozenValueNum} / {@link #frozenValueStr}
 * / {@link #frozenValueJson}），没冻「依据」，而 §11.3.2 的原话是
 * 「把它用到的每一个参数<b>连值带依据</b>写一份快照」。
 * R36（{@code params.noSourceTypeCount == 0 && !params.allKeyParamsExpertGuide}）
 * 的 description 更是<b>直接点名了 {@code qlzg_param_snapshot.source_type} 这一列</b>。
 * 不冻它的两种做法都不成立，理由写在脚本 15 第 2 节。
 *
 * <h3>🔴 {@link #reportId} 可空，是脚本 15 放开的；回填义务在 {@code bindReport(...)}</h3>
 * 快照在测算创建那一刻就写，而报告行要到 I4 成文才有。
 * 🔴 这不是「先脏着以后再说」：I4 建报告时<b>必须</b>调回填方法把这批行的
 * {@code report_id} 补上，否则「按报告查它冻了哪些参数」查出来是空的，
 * 表现是报告的参数依据表整张空白，HTTP 200、无异常。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_param_snapshot", autoResultMap = true)
@KeySequence("qlzg_param_snapshot_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgParamSnapshotDO extends TenantBaseDO {

    private Long id;

    /**
     * 报告编号。🔴 可空，见类注释；I4 建报告时由 {@code bindReport(...)} 回填
     */
    private Long reportId;

    /**
     * 测算编号，弱引用 {@code qlzg_calculation.id}
     *
     * <p>🔴 与 {@link #reportId} 不同，本列在 I3 就<b>一定</b>有值：
     * 冻结时机就是测算创建那一刻（§11.3.2）。
     * 它可空只是因为「一份报告也可能直接引用某个参数而不经过测算」
     * （例如报告正文里写了一句「本次评估采用的资本化率为 6.5%」，
     * 那个数不来自任何一次测算，但仍要冻下来才能自解释）。
     */
    private Long calculationId;

    /**
     * 源参数编号，→ {@code qlzg_param.id}
     *
     * <p>🔴 弱引用，且<b>源参数被删了本行仍要能自解释</b>：
     * 这就是为什么下面那些 {@code frozen_*} 列存的是值而不是「去查 param 表」。
     * {@code param_id} 留着是为了 STALE 判定（哪个参数变了 → 哪些快照受影响）。
     */
    private Long paramId;

    /**
     * 参数键快照
     *
     * <p>🔴 存快照不存引用：参数键后来改了，这份快照仍要能自解释
     * （脚本 03:725 的列注释原话）。
     */
    private String paramKey;

    /**
     * 🔴 冻结的数值
     */
    private BigDecimal frozenValueNum;

    /**
     * 🔴 冻结的字符串值
     */
    private String frozenValueStr;

    /**
     * 🔴 冻结的复合值。⚠️ 落库后键序会被 MySQL 重排，
     * 顺序有意义的复合值要存数组，见 {@link QlzgParamDO#getValueJson()}
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> frozenValueJson;

    /**
     * 🔴 来源类型快照（增量脚本 15 补的列），见类注释
     *
     * <p>取值同 {@link cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum}
     */
    private String sourceType;

    /**
     * 🔴 取值依据快照（增量脚本 15 补的列），见类注释
     */
    private String basis;

    /**
     * 冻结时间
     *
     * <p>🔴 它<b>不是</b> {@code create_time} 的别名，虽然两者通常相同：
     * 「冻结后再改」（{@link #changeReason} 非空）时 {@code update_time} 会动，
     * 而 {@code frozen_at} 必须<b>不动</b> —— 它记的是「这个口径是哪一刻定下来的」，
     * 那是《评估类第 1 号》「一经确定不得随意变更」里那个「确定」的时间点。
     * 拿 {@code update_time} 去当它的话，改一次理由就把「确定的时间」也改了。
     */
    private LocalDateTime frozenAt;

    /**
     * 冻结人
     */
    private Long frozenBy;

    /**
     * 🔴 冻结后再改的理由，<b>必填</b>（{@code PARAM_SNAPSHOT_CHANGE_REASON_REQUIRED}）
     *
     * <p>§11.3.2：「冻结后再改：允许，但 {@code change_reason} 必填，
     * {@code change_count} +1，且触发 R35（BLOCK）复核 ——
     * 《评估类第 1 号》要求折现率测算原则『一经确定不得随意变更』，
     * <b>变更本身不是违规，不留痕的变更才是</b>。」
     *
     * <p>🔴 所以本列为空而值被改过 = R35 BLOCK
     * （{@code params.discountRateChangedWithoutReasonCount}）。
     * 「允许改」与「必须留痕」是同一句话的两半，
     * 只实现前半（开个编辑入口）就是给评估师挖坑。
     */
    private String changeReason;

    /**
     * 冻结后改过几次
     */
    private Integer changeCount;

    /**
     * 溯源编号，→ {@code qlzg_provenance.id}
     *
     * <p>🔴 指向那条 {@code source_type=PARAM} 的溯源行，而
     * §11.3.1 要求它的 {@code locator} 写明四维回退的路径
     * （「按辖区回退：330106 → 330100 命中」）。
     * 「你为什么用杭州市的资本化率而不是西湖区的」是一个真实会被问到的问题，
     * 而答案<b>只</b>存在于那条 locator 里 ——
     * 快照本身只记了命中的那一行，没记「先查过哪几级、都没查到」。
     *
     * <p>🔴 I4 回填 {@code report_id} 时<b>走本列</b>而不是按
     * {@code (source_type='PARAM', source_id=param_id)} 反查：
     * 一个参数会被很多次测算用到，按 source_id 查会捞出别的测算的溯源行。
     */
    private Long provenanceId;

}
