package cn.enlev.ainb.module.qlzg.enums;

import java.util.Objects;

/**
 * 复核规则的严重度 —— BLOCK 拦截 / WARN 提示 / INFO 告知
 *
 * <h3>🔴 只有 {@link #BLOCK} 会让报告定不了稿</h3>
 * {@code WARN} 与 {@code INFO} 都照样落 {@code qlzg_review_run}、照样在复核工作台上显示，
 * 但它们<b>不进</b> {@code blockCountUnwaived}。§11.9 里 R09（方法结果离散度）与
 * R27（评估假设矛盾）刻意配 WARN 的理由是同一句：<b>离散度大是专业问题，机器无权否决</b>。
 * 把它们做成 BLOCK 的后果是机器替评估师做了执业判断，而那个判断错了没有人能追责到机器。
 *
 * <h3>🔴 {@code severity} 在 {@code qlzg_review_run} 里存的是<b>快照</b></h3>
 * 不是引用规则行。规则后来改了严重度，那次运行的明细仍要能自解释 ——
 * 30 年后调出档案问「这条当时为什么没拦住」，答案必须是当时的严重度，不是今天的。
 *
 * <h3>🔴 上限由 {@code law_domain} 决定，配置期校验，不是运行期判断</h3>
 * 见 {@link QlzgLawDomainEnum#maxSeverity()}。放在运行期判的话，
 * 一条 {@code EXPERT_GUIDE} + {@code BLOCK} 的规则会先被存进库、
 * 再在<b>某一份报告定稿时</b>炸出来，而报错指着那份报告 —— 排查方向整个跑偏。
 *
 * @author 走进新时代
 */
public enum QlzgRuleSeverityEnum {

    /**
     * 拦截：ENFORCE 档下未清零则 {@code GATE_C_BLOCKED}，报告不能定稿
     */
    BLOCK("BLOCK", "拦截", 3),

    /**
     * 提示：照跑照存照显示，但不拦。评估师看着清单自己决定
     */
    WARN("WARN", "提示", 2),

    /**
     * 告知：连清单都不进主视图，只在明细里可见
     */
    INFO("INFO", "告知", 1);

    private final String severity;
    private final String description;

    /**
     * 严重度序，越大越严
     *
     * <p>🔴 存在的唯一理由是让 {@link QlzgLawDomainEnum#maxSeverity()} 那条上限
     * 写成一次比较，而不是每个法域各写一串 {@code if}。
     * 一串 {@code if} 的问题不是长，是<b>加第四档时要改的地方数不过来</b> ——
     * 而漏改一处的表现是「某个法域悄悄失去了上限」。
     */
    private final int rank;

    QlzgRuleSeverityEnum(String severity, String description, int rank) {
        this.severity = severity;
        this.description = description;
        this.rank = rank;
    }

    public String getSeverity() {
        return severity;
    }

    public String getDescription() {
        return description;
    }

    public int getRank() {
        return rank;
    }

    /**
     * 是否会让报告定不了稿
     *
     * <p>🔴 写成 {@code this == BLOCK} 而不是 {@code rank >= 3}：
     * 后者在加了第四档（比 BLOCK 更严）时会把新档默认归到「拦人」那一侧，
     * 而那是一扇不该由一个序数悄悄打开的门。
     */
    public boolean blocksFinalize() {
        return this == BLOCK;
    }

    /**
     * 是否<b>超出</b>给定上限
     *
     * @param max 该法域允许的最严一档
     */
    public boolean exceeds(QlzgRuleSeverityEnum max) {
        return rank > max.rank;
    }

    /**
     * 按取值取枚举
     *
     * <p>🔴 认不出来时回落 {@link #BLOCK}，与 {@link QlzgReviewModeEnum#of} 的
     * 「配置坏了回落最严一档」是同一条纪律：回落 INFO 等于
     * 「库里有个错字 → 这条规则从此不拦人」，全程 200 无异常；
     * 回落 BLOCK 顶多是多拦一次，而那一次会被看见。
     *
     * <p>⚠️ 但 {@code null} / 空白<b>不</b>回落 —— 那是「这一列还没填」，
     * 而 {@code severity} 是 {@code NOT NULL} 列，读到空只可能是数据被写坏了，
     * 此时应当响亮地失败而不是替它猜一个档位。调用方自己判空。
     *
     * <p>🔴 <b>「数据被写坏了」的另一种形状（非空但是个错字）本方法照回落 BLOCK</b>，
     * 而那一种更不该猜 —— 见 {@link #ofStrict}。要判「这一行还能不能读」用那个
     */
    public static QlzgRuleSeverityEnum of(String severity) {
        for (QlzgRuleSeverityEnum value : values()) {
            if (Objects.equals(value.severity, severity)) {
                return value;
            }
        }
        return BLOCK;
    }

    /**
     * 按取值取枚举，<b>认不出来一律返回 {@code null}</b>（含 {@code null} 与空白）
     *
     * <p>🔴 与 {@link #of} 的差别只在「非空但认不出」这一种情况上，而那一种恰恰是
     * <b>最不该回落</b>的：{@code of} 回落 BLOCK 的理由是「回落 INFO 等于这条规则从此不拦人」，
     * 可它没算另一笔账 —— 回落 BLOCK 是<b>凭空多出一道拦人的闸</b>，
     * 而这个机构的每一份报告都定不了稿，报错指着复核规则、不指着「severity 那一列写坏了」。
     * 两笔账里前者会被看见（一条本该拦的规则没拦，质询时才发现），后者<b>当场就把人拦住</b>，
     * 所以「往严的一侧倒」在这里不是更安全的方向，是更吵、也更难归因的方向。
     *
     * <p>🔴 用它的是两个 DO 的 {@code severity()}：{@code QlzgReviewRuleDO} 与
     * {@code QlzgReviewRunDO}。两处都已经把「读不出档位」接成了一条<b>响的</b>失败
     * （{@code QlzgRuleRunner} 判成 error 行 + 运行头 FAILED，
     * {@code QlzgReviewRuleServiceImpl#toRespVO} 把那一格留空让界面看得出这行坏了），
     * 所以返回 {@code null} 不是把问题推给调用方，是<b>交给已经写好的那条路</b>。
     *
     * <p>⚠️ 保留 {@link #of} 是给「认不出就原样交回去」的<b>展示名解析</b>用的
     * （{@code QlzgReviewQueryServiceImpl#severityNameOf}，它自己会再比一次、
     * 比不上就返回原串），不要为了「统一」把那边也换成这个方法
     */
    public static QlzgRuleSeverityEnum ofStrict(String severity) {
        for (QlzgRuleSeverityEnum value : values()) {
            if (Objects.equals(value.severity, severity)) {
                return value;
            }
        }
        return null;
    }

}
