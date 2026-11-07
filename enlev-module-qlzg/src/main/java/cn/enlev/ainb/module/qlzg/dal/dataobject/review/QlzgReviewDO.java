package cn.enlev.ainb.module.qlzg.dal.dataobject.review;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 一次机器复核的运行头 —— {@code qlzg_review}
 *
 * <h3>🔴 本包（{@code review}）与 {@code reviewrule} 包的分工</h3>
 * {@code reviewrule} 装的是<b>配置</b>（规则定义 {@code qlzg_review_rule}、
 * 机构档位 {@code qlzg_org_review_config}），本包装的是<b>运行结果</b>
 * （{@code qlzg_review} 运行头、{@code qlzg_review_run} 逐条明细、
 * {@code qlzg_review_waiver} 降级留痕）。
 * 分开的理由不是整齐：配置行是<b>可改</b>的，运行结果是<b>只追加</b>的，
 * 两者的写路径纪律完全不同，混在一个包里会让「这张表能不能改」变成要查注释才知道的事。
 *
 * <h3>🔴🔴 {@code passed} 是 {@code Integer} 不是 {@code Boolean}，这是本类最贵的一处映射</h3>
 * 三值语义（§11.9.2.4）：
 * <ul>
 * <li>{@code 1} = 跑了且全过；</li>
 * <li>{@code 0} = 跑了但有 BLOCK 未清零 —— 🔴 这是<b>事实</b>，与拦不拦无关，
 *     ADVISORY 档下照样写 0；</li>
 * <li>{@code NULL} = <b>根本没跑</b>（OFF 档）。</li>
 * </ul>
 * {@code Boolean} 表面上也能表达三态（{@code null} / {@code FALSE} / {@code TRUE}），
 * 但它让「没跑」和「跑了没过」在代码里长得几乎一样 ——
 * {@code Boolean.FALSE.equals(passed)} 与 {@code !Boolean.TRUE.equals(passed)}
 * 这两种写法在 OFF 分支上会给出<b>相反</b>的答案，而两种写法都很常见。
 * 用 {@code Integer} 逼每一次比较都写出数字，
 * 于是「把 NULL 当 0」这件事在代码里是看得见的。
 *
 * <p>🔴 两条不许：
 * <ul>
 * <li><b>不许</b>在 ADVISORY / OFF 分支里顺手把 {@code passed} 写成 1
 *     —— 一旦这么写，30 年后档案里全是「复核通过」，而实际上有 12 条 BLOCK 未处理，
 *     或者根本没跑过。那是<b>造假</b>；</li>
 * <li><b>不许</b>把 {@code NULL} 写成 {@code 0} —— 那会污染统计：
 *     「本机构复核通过率」的分母里会混进根本没跑的报告，
 *     而这个数字是要拿去给客户做续约谈判的（§11.14.2）。</li>
 * </ul>
 * 🔴 事实和许可必须分开存：{@code passed} 记机器怎么判的，
 * {@code qlzg_report.gate_c_bypassed} 记人怎么放的。
 * 守卫见测试 #29③（ADVISORY 下 {@code passed = 0}）与 #34②（OFF 下 {@code passed IS NULL}）。
 *
 * <h3>🔴 {@code l1_*} / {@code l2_*} / {@code l3_*} / {@code chain_*} / {@code bpm_*} 在 MVP 恒为 NULL</h3>
 * 三级人审（BPM）随 {@code workflow} 模块移到 <b>I30</b>，审批链哈希固化同批。
 * 这些列<b>照样映射</b>，理由与 {@link #passed} 那条相反：
 * 不映射的话，一次 {@code updateById(整个 DO)} 会把它们从 SET 清单里漏掉 ——
 * 那在 MVP 期无害，但 I30 上线那天会变成一个「回写了结论、库里没变」的静默失效，
 * 而排查现场没有任何线索指回一个五年前的 DO。
 * 🔴 但 MVP 的任何写路径都<b>不许</b>给它们赋值。
 *
 * <p>⚠️ 冗余回写这三组列的理由是 R30 这类规则要能用<b>单表 SQL</b> 判定 ——
 * 🔴 规则引擎<b>永不 join {@code act_*}</b>（§11.9.1 纪律 5）。
 *
 * <h3>🔴 {@code gate_c_mode} 是本次运行时的档位<b>快照</b></h3>
 * 取代 V4 的 {@code gate_c_enforced} tinyint：两档可以用布尔，三档不行。
 * 存快照而不是读 {@code qlzg_report.review_mode_effective}，
 * 是为了让 {@code passed = 0 且 gate_c_mode = 'ADVISORY'}（跑了、没过、没拦）
 * 与 {@code passed IS NULL 且 gate_c_mode = 'OFF'}（没跑）都成为<b>可查询</b>的组合。
 *
 * @author 走进新时代
 */
@TableName("qlzg_review")
@KeySequence("qlzg_review_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReviewDO extends TenantBaseDO {

    /**
     * {@code passed} 的「跑了且全过」
     */
    public static final int PASSED_YES = 1;

    /**
     * {@code passed} 的「跑了但有 BLOCK 未清零」—— 🔴 是事实，不是「不放行」
     */
    public static final int PASSED_NO = 0;

    private Long id;

    /**
     * 报告编号，→ {@code qlzg_report.id}，{@code NOT NULL}
     */
    private Long reportId;

    /**
     * 复核的是哪一版，→ {@code qlzg_report_version.id}（可空）
     *
     * <p>⚠️ 定稿那一次复核发生在<b>版本快照写入之前</b>
     * （见 {@code QlzgReportServiceImpl#finalizeReport} 的顺序），
     * 所以闸 C 触发的那一行这里可能是 NULL；
     * 定稿之后再跑一次复核（例如归档前抽查）才会带上版本号。
     * 🔴 别为了让它非空而把复核挪到快照之后 —— 那样闸 C 拦下来的东西
     * 已经写进了版本行，「拦」就变成了「先放行再记录」。
     */
    private Long reportVersionId;

    /**
     * 本次运行序号（可空）
     */
    private String runNo;

    /**
     * R01–R48 的规则集版本（可空）
     *
     * <p>🔴 存在的唯一理由是要能回答「这份报告当时是按哪一版规则判的」。
     * 规则是数据、可以随时改，所以「当时判过」这件事必须钉住当时的规则集，
     * 否则 30 年后调出档案，同一条 {@code passed = 1} 无法解释。
     */
    private String ruleSetVersion;

    /**
     * 本次参与判定的规则条数，{@code NOT NULL DEFAULT 0}
     *
     * <p>🔴 OFF 档下 {@code recordSkipped} 路径写 <b>0</b>。
     * 「{@code total_rules = 0} 且 {@code passed IS NULL} 且 {@code gate_c_mode = 'OFF'}」
     * 是测试 #34② 断言的三件套 —— 它证明的是「真的没跑」，
     * 而不是「跑了但没拦」。
     */
    private Integer totalRules;

    /**
     * BLOCK 命中数（含已豁免的）
     *
     * <p>🔴 它是<b>命中数</b>不是<b>未清零数</b>。闸 C 用的是后者，
     * 由 {@code qlzg_review_run} 按 {@code idx_review_severity(review_id, severity, hit)}
     * 现算（{@code severity='BLOCK' AND hit=1 AND 豁免三列不同时非空}）。
     * 把这一列当成闸 C 的判据会让「豁免了一条 BLOCK」失效 ——
     * 而豁免恰恰是 §11.9.1 纪律 4 设计好的放行路径。
     */
    private Integer blockCount;

    /**
     * WARN 命中数
     */
    private Integer warnCount;

    /**
     * INFO 命中数
     */
    private Integer infoCount;

    /**
     * 🔴🔴 闸 C 的判定列，三值语义，见类注释第二条。
     * {@code Integer} 而不是 {@code Boolean}，取值用 {@link #PASSED_YES} / {@link #PASSED_NO} / {@code null}
     */
    private Integer passed;

    /**
     * 🔴 本次运行<b>自身的结局</b> OK / FAILED / SKIPPED，{@code NOT NULL} 且<b>刻意无默认值</b>。
     * 取值走 {@link #runStatus()}
     *
     * <p>🔴 它与 {@link #passed} <b>正交</b>，不许互相推导：{@code passed} 是判定事实
     * （BLOCK 清零了没有），本列是运行结局（这次跑完了没有）。
     * 补它的理由、四种合法组合、以及「FAILED 时 {@code block_count} 可能是 0
     * 于是定稿入口必须单独拦 FAILED」那一条，全在
     * {@link QlzgReviewRunStatusEnum} 的类注释里。
     *
     * <p>⚠️ 脚本 21 第 1 节补的列，此前脚本 07 处置 2 纪律 (a) 要求的
     * {@code qlzg_review_run.status} <b>压根不存在</b>，
     * 而 {@code passed} 的 NULL 那一值已经被 OFF 档占用了。
     */
    private String runStatus;

    /**
     * 本次运行时的复核档位快照 ENFORCE / ADVISORY / OFF，{@code NOT NULL}。
     * 取值走 {@link #gateCMode()}
     */
    private String gateCMode;

    /**
     * 耗时（毫秒，可空）
     *
     * <p>⚠️ OFF 档下也要写：「没跑」的耗时接近 0，
     * 它是运维区分「引擎慢」与「引擎压根没被调用」的唯一便宜手段。
     */
    private Integer durationMs;

    /**
     * 触发人（可空）
     */
    private Long triggeredBy;

    /**
     * 触发时间（可空）
     */
    private LocalDateTime triggeredAt;

    /**
     * 一级审核（评估师）结论，BPM 任务完成监听器回写。🔴 MVP 恒为 NULL（I30）
     */
    private String l1Result;

    private Long l1By;

    private LocalDateTime l1At;

    private String l1Comment;

    /**
     * 二级审核（部门负责人）结论。🔴 MVP 恒为 NULL（I30）
     */
    private String l2Result;

    private Long l2By;

    private LocalDateTime l2At;

    private String l2Comment;

    /**
     * 三级审核（技术负责人）结论。🔴 MVP 恒为 NULL（I30）
     */
    private String l3Result;

    private Long l3By;

    private LocalDateTime l3At;

    private String l3Comment;

    /**
     * 审批链当前环号。🔴 随 I30 交付，MVP 恒为 NULL
     */
    private Integer chainSeq;

    /**
     * 审批链哈希终值（§1.7 ②）。🔴 随 I30 交付，MVP 恒为 NULL
     */
    private String chainHash;

    /**
     * 审批链明细，{@code json}，只追加，存每一环的 record_n 原文供重算校验（§11.10.3）。
     * 🔴 存原文 {@code String}，随 I30 交付，MVP 恒为 NULL
     */
    private String chainDetail;

    /**
     * BPM 流程实例 ID，🔴 只存 ID 不冗余流程数据。随 I30 交付，MVP 恒为 NULL
     */
    private Long bpmProcessInstanceId;

    /**
     * 类型化取本次运行的档位
     *
     * <p>⚠️ 这一列是 {@code NOT NULL}，所以 {@link QlzgReviewModeEnum#of}
     * 的「空白回落 ADVISORY」在这里<b>不会</b>被触发；真读到空是数据被写坏了
     */
    public QlzgReviewModeEnum gateCMode() {
        return QlzgReviewModeEnum.of(gateCMode);
    }

    /**
     * 类型化取本次运行自身的结局
     *
     * <p>⚠️ 这一列是 {@code NOT NULL} 且<b>刻意无默认值</b>（脚本 21 第 1 节），
     * 所以真读到空白只有两种可能：漏写这一列的 INSERT，或存量行被 MySQL
     * 填了隐式默认值 {@code ''}。两种都是缺陷，
     * 而 {@link QlzgReviewRunStatusEnum#of} 把它们一律读成 {@code FAILED} ——
     * 那是会被看见的方向。
     */
    public QlzgReviewRunStatusEnum runStatus() {
        return QlzgReviewRunStatusEnum.of(runStatus);
    }

    /**
     * 这一行是不是「跑了且全过」
     *
     * <p>🔴 刻意用 {@code Integer.valueOf(PASSED_YES).equals(passed)} 而不是
     * {@code passed != null && passed != 0}：后者会把 {@code 2} 这类脏值也算成通过
     */
    public boolean passedYes() {
        return Integer.valueOf(PASSED_YES).equals(passed);
    }

    /**
     * 这一行是不是「跑了但有 BLOCK 未清零」
     *
     * <p>🔴 与 {@link #neverRan()} 和 {@link #failed()} <b>三者互斥</b>，
     * 不可合并成 {@code !passedYes()} —— 那个写法把「没跑」与「跑炸了」都算进「没过」，
     * 于是 OFF 档的报告在统计里变成「复核不通过」，
     * 而它其实是<b>没被复核过</b>。这是 §11.9.2.4 那段警告要防的具体一种错
     */
    public boolean passedNo() {
        return Integer.valueOf(PASSED_NO).equals(passed);
    }

    /**
     * 这一行是不是「跑炸了」—— 至少一条规则求值失败，<b>结论未知</b>
     *
     * <p>🔴 它既不是「通过」也不是「不通过」，所以<b>不许</b>参与
     * {@code passedYes()} / {@code passedNo()} 那种二选一的判断。
     * 🔴 定稿入口要把它当成<b>独立的一道闸</b>排在 BLOCK 计数之前：
     * FAILED 时 {@code block_count} 可能是 0（炸在第 1 条，后面的没跑），
     * 只看 BLOCK 计数的话「复核炸了」会被当成「复核通过」，全程 200 无异常。
     *
     * <p>⚠️ 前端把这一档显示成<b>灰色问号</b>，不是绿勾也不是红叉。
     */
    public boolean failed() {
        return runStatus() == QlzgReviewRunStatusEnum.FAILED;
    }

    /**
     * 这一行是不是「根本没跑」（OFF 档）
     *
     * <p>🔴 判据是 {@code run_status = SKIPPED}，<b>不是</b> {@code passed == null}。
     * 原先写的是后者，而在脚本 21 补出 {@code run_status} 之前那是唯一的判据 ——
     * 但它<b>同时</b>把 FAILED 也算成「没跑」，于是「机构决定不跑」与
     * 「系统没能跑完」这两种性质相反的事实在档案里长得一模一样。
     * 这正是本列存在的理由，见 {@link QlzgReviewRunStatusEnum} 类注释第二条。
     *
     * <p>🔴 前端据此显示灰条而不是绿勾，并给出降级留痕（{@code qlzg_review_waiver}）的链接
     */
    public boolean neverRan() {
        return runStatus() == QlzgReviewRunStatusEnum.SKIPPED;
    }

}
