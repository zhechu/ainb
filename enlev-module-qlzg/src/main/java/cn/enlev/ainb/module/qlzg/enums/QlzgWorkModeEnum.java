package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 作业档位：{@code qlzg_report.mode} 与 {@code qlzg_task.mode} 共用这一套取值
 *
 * <h3>🔴 本枚举是这三档的<b>唯一</b>权威</h3>
 * 两个宿主的 {@code mode} 都是普通 {@code String} 列，刻意<b>没有</b>
 * {@code MODE_M0} 这类字符串常量：常量只是把字面量挪了个地方，
 * 而挪了地方就没人再回来看这一份。全部写点一律走
 * {@code QlzgWorkModeEnum.M0.getMode()}（报告创建、资料抽取作业、案例导入作业三处），
 * {@code src/main} 里除本枚举外<b>没有第二个 {@code "M0"} 字面量</b> ——
 * {@code QlzgWorkModeM0Test} 钉着这两件事。
 * 两份字面量的后果是「任务记的档位」与「报告记的档位」拼写不同，
 * 而两列都是 {@code varchar}，数据库不会拦，
 * 表现是 D2 验收那条 {@code mode = M0 AND token_cost = 0} 的 SQL 查不出行。
 *
 * <h3>🔴 三档共用同一套字段模型，差别只在「段落文字从哪来」</h3>
 * §9.2 / §11.6 / §11.7 的口径：
 * <ul>
 * <li>{@link #M0} —— 段落全部来自话术库，{@code token_cost} 恒为 0；</li>
 * <li>{@link #M1} —— 资料抽取（Tika + 结构化）半自动，仍不调大模型；</li>
 * <li>{@link #M2} —— 九步管线调 LLM，AI 写的<b>文字</b>段落全部标红进 R16 队列，
 *     而<b>数字</b>一律不许由 AI 产出（闸 A，{@code GATE_A_NUMERIC_LEAK}）。</li>
 * </ul>
 * 🔴 所以 {@code qlzg_report_field.source_type} 是三档共用的<b>一列</b>，
 * 不是三张表：R16「标红字段全部已确认」在 M0 与 M2 下是同一条规则、同一套代码，
 * 只是命中的字段集合不同（§11.6.3）。
 *
 * <h3>🔴 MVP 只交付 M0</h3>
 * M1 随 I8、M2 随 I9。但 {@code mode} 列从 I4 就在，
 * 且报告创建时必须<b>显式</b>写 {@code M0}，不要靠列默认值 ——
 * 靠默认值的话，I9 加 M2 那天所有历史报告的档位都变成「没记」，
 * 而 D2 的验收 SQL 正是按这一列筛的。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgWorkModeEnum {

    /**
     * M0 零 AI。🔴 是<b>产品主线</b>，不是降级方案（§11.6 的标题原话）。
     *
     * <p>「¥0」要能被审计证明，三重证据见 §11.6.5：
     * {@code token_cost = 0} 落库、{@code agent_usage_log} 里该 reportId 的记录数为 0、
     * 🔴 以及最强的一条 —— qlzg 模块<b>编译期</b>不依赖 {@code enlev-module-ai} /
     * {@code enlev-module-agent}，所以不是「我们承诺没调」，是「调不到」。
     */
    M0("M0", "零 AI 成稿"),

    /**
     * M1 半自动（I8）。资料自动归类 + 字段抽取，置信度 &lt; 0.8 仍回落人工
     */
    M1("M1", "半自动"),

    /**
     * M2 AI 九步管线（I9）。🔴 正在烧 token，所以中断要停在<b>步与步之间</b>，
     * 且已烧的 token 必须如实结算（§11.18.0）
     */
    M2("M2", "AI 成文"),
    ;

    private final String mode;
    private final String description;

    public static QlzgWorkModeEnum of(String mode) {
        for (QlzgWorkModeEnum item : values()) {
            if (item.mode.equals(mode)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 是不是「不调大模型」的那两档
     *
     * <p>🔴 判据写成「不是 M2」而不是「是 M0 或 M1」：加第四档时
     * 前一种写法会把它默认当成要烧 token 的（保守方向，多结算不会少结算），
     * 后一种写法会把它默认当成免费的（危险方向，{@code ai_token_cap} 形同不存在）。
     */
    public boolean aiFree() {
        return this != M2;
    }

}
