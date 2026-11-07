package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 一次机器复核的<b>完整结论</b> —— {@link QlzgReviewEngine} 的唯一产物
 *
 * <h3>🔴 本类是「预览」与「落库」共用同一个判定的<b>载体</b>，而共用的方式是它<b>不能落库</b></h3>
 * 本类是一个纯值对象：没有 id、没有 {@code reviewId}、不持有任何 Mapper，
 * 也不认识 {@code qlzg_review} / {@code qlzg_review_run} 这两张表的写路径。
 * 于是「点一下预览」与「定稿时跑一遍」调用的是<b>同一个</b>
 * {@link QlzgReviewEngine#evaluate}，拿到的是<b>同一种</b>东西，
 * 差别只在调用方拿到之后写不写库。
 *
 * <p>🔴 为什么不用「一个 {@code boolean persist} 参数」来实现双模式：
 * 那个参数会沿着调用链一路传下去，而它经过的每一个分支都变成
 * 「预览走这一支、落库走那一支」的候选。真出问题的形态是<b>判定本身</b>分叉 ——
 * 比如落库那一支多过滤了一类规则、或者预览那一支把 {@code error} 折成 {@code pass}
 * 好让界面好看。结果是评估师在预览里看见全绿，点定稿被 BLOCK 拦住，
 * 而两次调用之间<b>报告一个字都没改</b>。那种缺陷没法复现给运维看，
 * 因为「再点一次预览」还是全绿。
 * 把写能力从本类里拿掉之后，分叉在<b>编译期</b>就不可能：预览那条路上没有能写库的东西。
 *
 * <h3>🔴 {@link #passed} 与 {@link #runStatus} 的正交不变量在构造函数里断言</h3>
 * 见 {@link QlzgReviewRunStatusEnum} 类注释那张表：
 * {@code OK} 时 {@code passed} 不得为 NULL，{@code FAILED} / {@code SKIPPED} 时必须为 NULL。
 * 这两句是 I5-d 落库前后各断言一次的不变量，但<b>第一次</b>断言必须在这里 ——
 * 落库那一侧断言的是「有没有写坏」，而这里断言的是「引擎有没有算错」。
 * 只放在落库那一侧的话，预览接口会把一个自相矛盾的结论原样返回给前端，
 * 而前端拿到 {@code runStatus = FAILED} 且 {@code passed = 0} 会显示成
 * 「复核未通过」（红色），真相是「我们不知道」。
 *
 * @param ruleSetVersion 本次判定所用规则集的指纹（{@link QlzgRuleSetVersion}，32 位十六进制）。
 *                       🔴 <b>装载失败时也要给</b>：I5-g 的「版本 diff 红标」要回答的是
 *                       「这份报告是按哪一版规则判的」，而一次 FAILED 的运行同样占着档案里的一行 ——
 *                       给 {@code null} 会让那一行在工作台上显示成「规则集未知」，
 *                       读的人会以为是脚本没跑，而不是这次运行炸了
 * @param outcomes       逐条结局，<b>顺序与规则集的顺序一致</b>（{@code (sort, id)} 升序），
 *                       不可变。🔴 装载失败时这里是<b>每条规则一行</b> {@code error}，不是空列表，
 *                       理由见 {@link QlzgReviewEngine} 类注释「装载失败」那一段
 * @param totalRules     本次参与判定的规则条数 = {@link #outcomes} 的大小
 * @param blockCount     BLOCK <b>命中</b>数（{@code error} 行不计入，它的 {@code hit} 恒为 false）
 * @param warnCount      WARN 命中数
 * @param infoCount      INFO 命中数
 * @param erroredCount   求值失败的条数。🔴 {@code > 0} 就必然 {@link #runStatus} = FAILED
 * @param runStatus      本次运行自身的结局，只可能是 OK / FAILED
 *                       —— {@code SKIPPED} 属于 OFF 档，而 OFF 档压根不调引擎
 * @param passed         闸 C 的判定值，三值语义，见 {@link QlzgReviewDO#getPassed()}
 * @param durationMs     耗时（毫秒）
 * @author 走进新时代
 */
public record QlzgReviewVerdict(String ruleSetVersion,
                                List<QlzgRuleOutcome> outcomes,
                                int totalRules,
                                int blockCount,
                                int warnCount,
                                int infoCount,
                                int erroredCount,
                                QlzgReviewRunStatusEnum runStatus,
                                Integer passed,
                                long durationMs) {

    public QlzgReviewVerdict {
        List<QlzgRuleOutcome> copy = List.copyOf(outcomes);
        // 🔴 用 canonical constructor 的重新赋值：record 的紧凑构造函数里
        //    对形参赋值就是对该组件赋值，不需要（也不允许）再写 this.outcomes = ...
        outcomes = copy;
        // 🔴 下面三句 IllegalArgumentException 的消息里【不许】出现 🔴 / <b>：
        //    它们是编程错误的消息，读者是排查的人，但 GlobalExceptionHandler 会把它写进
        //    infra_api_error_log，而运维是在【界面】上读那张表的 ——
        //    于是它落进「到达用户的字符串」这一类（QlzgUserFacingTextGuardTest）。
        //    标记留在这些注释里，那里才是给下一个改这段代码的人看的
        if (totalRules != copy.size()) {
            throw new IllegalArgumentException("totalRules = " + totalRules
                    + " 与逐条结局的行数 " + copy.size() + " 不一致。这两个数在工作台上是"
                    + "并排显示的（「本次参与判定 N 条」+ 一张 N 行的清单），"
                    + "对不上的表现是用户以为前端漏渲染了几行");
        }
        if ((runStatus == QlzgReviewRunStatusEnum.OK) != (passed != null)) {
            throw new IllegalArgumentException("runStatus = " + runStatus + " 而 passed = " + passed
                    + "。违反 QlzgReviewRunStatusEnum 类注释那张表："
                    + "OK 时 passed 必须是 1 或 0，FAILED / SKIPPED 时必须是 null。"
                    + "写反的后果见那张表下面「不许互相推导」那一段");
        }
        if (runStatus == QlzgReviewRunStatusEnum.OK && erroredCount > 0) {
            throw new IllegalArgumentException("runStatus = OK 而有 " + erroredCount
                    + " 条求值失败。一次运行「跑完了」的判据就是没有任何一条 errored ——"
                    + "放过它的后果是 FAILED 那道独立闸（QlzgReviewRunStatusEnum 类注释最后一段）"
                    + "再也拦不住「复核炸了被当成复核通过」");
        }
    }

    /**
     * 从一批结局汇总出一个结论
     *
     * <p>🔴 {@code passed} 由本方法<b>唯一</b>决定，调用方不许自己算：
     * 它要同时满足「有 BLOCK 命中就是 0」与「FAILED 时必须是 null」两条，
     * 而这两条的先后顺序是容易被写反的 ——
     * 先判 {@code blockCount == 0} 再判 runStatus 的写法会在 FAILED 且 blockCount = 0 时
     * 给出 {@code passed = 1}，那正是脚本 07 纪律 (a) 原话里「绝不能置成通过」的那一种。
     *
     * @param ruleSetVersion 规则集指纹
     * @param outcomes       逐条结局，顺序即落库顺序
     * @param durationMs     耗时（毫秒）
     */
    public static QlzgReviewVerdict of(String ruleSetVersion,
                                       List<QlzgRuleOutcome> outcomes,
                                       long durationMs) {
        int block = 0;
        int warn = 0;
        int info = 0;
        int errored = 0;
        for (QlzgRuleOutcome outcome : outcomes) {
            if (outcome.errored()) {
                errored++;
            }
            if (!outcome.hit()) {
                continue;
            }
            QlzgRuleSeverityEnum severity = outcome.severity();
            if (severity == QlzgRuleSeverityEnum.BLOCK) {
                block++;
            } else if (severity == QlzgRuleSeverityEnum.WARN) {
                warn++;
            } else if (severity == QlzgRuleSeverityEnum.INFO) {
                info++;
            }
            // 🔴 severity 为 null 的命中行不计数：那种行只可能来自
            //    QlzgRuleRunner 里「severity 列为空」那一条，而它走的是 error 分支
            //    （hit = false），压根到不了这里。真到了这里说明有人新加了一条
            //    不经过 runner 的结局构造路径 —— 静默少计一个 BLOCK 比抛出来更坏
        }
        QlzgReviewRunStatusEnum runStatus = errored > 0
                ? QlzgReviewRunStatusEnum.FAILED : QlzgReviewRunStatusEnum.OK;
        Integer passed = runStatus.hasVerdict()
                ? (block == 0 ? QlzgReviewDO.PASSED_YES : QlzgReviewDO.PASSED_NO)
                : null;
        return new QlzgReviewVerdict(ruleSetVersion, List.copyOf(outcomes), outcomes.size(),
                block, warn, info, errored, runStatus, passed, durationMs);
    }

    /** 本次运行有没有产出可用的判定结论（{@code runStatus == OK}） */
    public boolean hasVerdict() {
        return runStatus.hasVerdict();
    }

    /**
     * BLOCK 命中的那几行，<b>按规则集顺序</b>
     *
     * <p>⚠️ 预览接口用它拼「必须处理的那几项」，落库那一侧<b>不</b>用它算闸 C ——
     * 闸 C 要的是「未清零」数，含豁免，由 {@code qlzg_review_run} 现算
     * （{@link QlzgReviewDO#getBlockCount()} 上那条纪律的原话）。
     * 本方法给出的永远是<b>刚跑完、还没有任何豁免</b>的那一批。
     */
    public List<QlzgRuleOutcome> blockOutcomes() {
        return outcomesOf(QlzgRuleSeverityEnum.BLOCK);
    }

    /**
     * 求值失败的那几行，<b>按规则集顺序</b>
     *
     * <p>🔴 工作台的灰色问号就是它。{@link QlzgReviewRunStatusEnum#hasVerdict()} 那段
     * 点名要求：FAILED 不许显示成绿色，「灰色的意义就是我们不知道」。
     */
    public List<QlzgRuleOutcome> erroredOutcomes() {
        List<QlzgRuleOutcome> out = new ArrayList<>(4);
        for (QlzgRuleOutcome outcome : outcomes) {
            if (outcome.errored()) {
                out.add(outcome);
            }
        }
        return Collections.unmodifiableList(out);
    }

    private List<QlzgRuleOutcome> outcomesOf(QlzgRuleSeverityEnum severity) {
        List<QlzgRuleOutcome> out = new ArrayList<>(4);
        for (QlzgRuleOutcome outcome : outcomes) {
            if (outcome.hit() && outcome.severity() == severity) {
                out.add(outcome);
            }
        }
        return Collections.unmodifiableList(out);
    }

}
