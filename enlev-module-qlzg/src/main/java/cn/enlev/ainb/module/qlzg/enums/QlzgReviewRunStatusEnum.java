package cn.enlev.ainb.module.qlzg.enums;

import java.util.Objects;

/**
 * 一次复核运行<b>自身的结局</b> —— OK 跑完了 / FAILED 跑炸了 / SKIPPED 没跑
 *
 * <h3>🔴 本枚举存在的理由：脚本 07 要求写一个当时<b>不存在</b>的列</h3>
 * 脚本 07 处置 2 的纪律 (a) 原话是「expr 引用了 loader 没声明的事实名 →
 * {@code qlzg_review_run.status = FAILED}、{@code qlzg_review.passed} 置 NULL，
 * <b>绝不能置成通过</b>」。而脚本 05 建的 {@code qlzg_review} 与
 * {@code qlzg_review_run} 都没有 status 列。脚本 21 第 1 节补的就是它。
 *
 * <h3>🔴 为什么不复用 {@code passed} 的 NULL 来表达「跑炸了」</h3>
 * {@code passed} 是三值语义，而 NULL 那一值<b>已经被 OFF 档占用了</b>：
 * <ul>
 * <li>{@code OFF} = 机构<b>决定</b>不跑。有降级留痕（{@code qlzg_review_waiver}），
 *     是被允许的，甚至是 V5 三轮要求 3 专门争来的权利；</li>
 * <li>{@code FAILED} = 系统<b>没能</b>跑完。是缺陷，必须有人去修。</li>
 * </ul>
 * 两者在档案里都表现为「这份报告没有复核结论」，而它们的性质完全相反。
 * 让 NULL 同时承担两个含义的后果是：30 年后调档案问
 * 「这份报告为什么没有机器复核结论」，答案是「查不到，两种可能都有」——
 * 而其中一种可能是「当时复核引擎坏了，没人发现」。
 * 脚本 05 头部更正 2 已经写了「不许把 NULL 写成 0」，
 * 同一条纪律的反面就是「不许让 NULL 承担两个含义」。
 *
 * <h3>🔴 本列与 {@code passed} 正交，不许互相推导</h3>
 * {@code passed} 是<b>判定事实</b>（BLOCK 清零了没有），
 * {@code run_status} 是<b>运行结局</b>（这次跑完了没有）。四种合法组合里三种有意义：
 * <table border="1">
 * <caption>合法组合</caption>
 * <tr><th>run_status</th><th>passed</th><th>含义</th></tr>
 * <tr><td>OK</td><td>1</td><td>跑完了，全过</td></tr>
 * <tr><td>OK</td><td>0</td><td>跑完了，有 BLOCK 未清零（这是事实，与拦不拦无关）</td></tr>
 * <tr><td>FAILED</td><td>NULL</td><td>没跑完，<b>结论未知</b></td></tr>
 * <tr><td>SKIPPED</td><td>NULL</td><td>OFF 档，一条都没跑，且必须有降级留痕</td></tr>
 * </table>
 * 🔴 于是 {@code run_status = OK} 时 {@code passed} <b>不得</b>为 NULL，
 * 而 FAILED / SKIPPED 时 {@code passed} <b>必须</b>为 NULL。
 * 这两句不是注释里的愿望，是 I5-d 落库时要断言的不变量 ——
 * 写成 {@code passed = (runStatus == OK)} 这种推导是本枚举最想防的用法：
 * 它会把「跑炸了」算成「没通过」（还算诚实），
 * 或把「没跑」算成「没通过」（于是 OFF 档变成一种变相的拦截，
 * 而机构降级复核的权利就没了）。
 *
 * <h3>🔴 FAILED 时 {@code block_count} 可能是 0，而定稿入口必须单独拦 FAILED</h3>
 * 这是本枚举最容易被漏掉的一个后果。闸 C 在 ENFORCE 档下的判据是
 * 「BLOCK 未清零」（{@code QlzgReviewRunDO#blocksFinalizeNow()}），
 * 而一次运行如果在<b>第 1 条</b>规则上就炸了，后面的压根没跑，
 * {@code block_count} 自然是 0 —— 于是「复核炸了」会被闸 C 当成「复核通过」。
 * 🔴 全程 200 无异常，报告正常定稿，档案里 {@code passed} 是 NULL
 * 而 {@code total_rules} 非 0，看上去像是跑了。
 * 所以 I5-d 的定稿入口必须把 {@code run_status != OK} 当成<b>独立的一道闸</b>，
 * 排在 BLOCK 计数之前。错误码沿用 {@code REVIEW_RULE_FACT_MISSING} ——
 * 它的文案已经把这件事说明白了（「系统不会把查不到当成通过」）。
 *
 * @author 走进新时代
 */
public enum QlzgReviewRunStatusEnum {

    /**
     * 跑完了：每一条参与的规则都求值成功，{@code passed} 按真实判定写 0 或 1
     */
    OK("OK", "复核完成"),

    /**
     * 跑炸了：至少一条规则求值失败（事实缺失 / 表达式运行期异常），{@code passed} 强制 NULL
     *
     * <p>🔴 失败的是<b>哪一条</b>由 {@code qlzg_review_run.error_msg} 回答
     * （脚本 21 第 1 节补的另一列）。运行头只说「这次不完整」，
     * 不说「哪一条不完整」—— 一次运行最多 48 行明细，
     * 让人在里面找那一行炸的等于没给信息。
     */
    FAILED("FAILED", "复核未完成"),

    /**
     * 没跑：OFF 档，{@code total_rules} 写 0、一行明细都不落，{@code passed} 强制 NULL
     *
     * <p>🔴 与 {@link #FAILED} 的区别是「谁决定的」：SKIPPED 是机构决定的、有留痕、被允许；
     * FAILED 是系统没能跑完、是缺陷。两者在 {@code passed} 上同为 NULL，
     * 所以<b>只能</b>靠本列区分 —— 这正是本枚举存在的理由。
     *
     * <p>🔴 SKIPPED 必须有 {@code qlzg_review_waiver} 留痕，
     * 缺了就抛 {@code REVIEW_OFF_UNTRACED}（《资产评估法》第二十六条要求责任落到人）。
     */
    SKIPPED("SKIPPED", "未运行（档位关闭）");

    private final String status;

    /**
     * 中文名。🔴 {@link #FAILED} 刻意叫「复核<b>未完成</b>」而不是「复核失败」
     *
     * <p>「失败」在报告页上读出来的是「这份报告没通过复核」——一个<b>红叉</b>的语义，
     * 而真相是「我们<b>不知道</b>它通没通过」（炸在第 1 条时后面的压根没跑）。
     * 本枚举的类注释与 {@code QlzgReviewRunDO#errorMsg} 都点名要求前端把这一档显示成
     * <b>灰色问号</b>，于是中文名也不能先把它说成一件已经定了的事 ——
     * 一个写着「失败」的标签配一个灰色的问号，用户会去查「为什么失败了还让我定稿」。
     *
     * <p>⚠️ 同理 {@link #SKIPPED} 的名字里带上「档位关闭」：它与 FAILED 在
     * {@code passed} 上同为 NULL，只有名字能一眼分开「机构决定不跑」与「系统没能跑完」，
     * 而前者有留痕、后者是缺陷
     */
    private final String description;

    QlzgReviewRunStatusEnum(String status, String description) {
        this.status = status;
        this.description = description;
    }

    public String getStatus() {
        return status;
    }

    public String getDescription() {
        return description;
    }

    /**
     * 这次运行<b>产出了一个可用的判定结论</b>吗
     *
     * <p>🔴 判据是「跑完了」而不是「通过了」：{@link #OK} 时 {@code passed} 可能是 0
     * （有 BLOCK 未清零），那仍然是一个<b>可用的</b>结论 —— 闸 C 据此拦人。
     * FAILED / SKIPPED 才是「没有结论」。
     *
     * <p>⚠️ 消费者是定稿入口与复核工作台。工作台据此决定那一行显示什么：
     * {@link #OK} 显示绿对勾或红叉，{@link #FAILED} 显示<b>灰色问号</b>，
     * {@link #SKIPPED} 显示「本次未运行（档位 OFF）」并给降级留痕的链接。
     * 🔴 三种都不许显示成绿色 —— 灰色的意义就是「我们不知道」。
     */
    public boolean hasVerdict() {
        return this == OK;
    }

    /**
     * {@code qlzg_review.passed} 在这一档下<b>必须</b>是 NULL 吗
     *
     * <p>🔴 这是上表那个不变量的代码形状，I5-d 落库前后各断言一次。
     * 写成方法而不是散在两处 {@code if}，是因为「passed 该写什么」
     * 一旦散落就会有一天两处不一致，而不一致的那一处恰好是
     * 「OFF 档被写成 passed = 1」这种最坏的形态（脚本 05 更正 2 点名禁止的那一种）。
     */
    public boolean requiresNullPassed() {
        return this != OK;
    }

    /**
     * 按取值取枚举
     *
     * <p>🔴🔴 认不出来一律回落 {@link #FAILED}，<b>包括</b> {@code null} 与空白。
     * 这与 {@link QlzgReviewModeEnum#of} 的「没有配置 → 回落平台默认 ADVISORY」
     * <b>刻意不同</b>，因为两列的语义不同：
     * 档位那列「没配」是一种合法状态（平台有默认值），
     * 而本列是 {@code NOT NULL} 且<b>刻意不给 DEFAULT</b>（脚本 21 第 1 节），
     * 所以「没值」只可能是①漏写这一列的 INSERT 或②存量行被 MySQL 填了隐式默认值 {@code ''}，
     * 两种都是缺陷。
     *
     * <p>🔴 回落 FAILED 而不是 OK：回落 OK 等于「这一列坏了 → 声称这次复核是好的」，
     * 全程 200 无异常，报告照常定稿。回落 FAILED 顶多是把一份报告拦住，
     * 而那一次会被看见 —— 与 {@link QlzgReviewModeEnum#of} 对「配置坏了」
     * 回落最严档是同一条纪律。
     */
    public static QlzgReviewRunStatusEnum of(String status) {
        for (QlzgReviewRunStatusEnum value : values()) {
            if (Objects.equals(value.status, status)) {
                return value;
            }
        }
        return FAILED;
    }

}
