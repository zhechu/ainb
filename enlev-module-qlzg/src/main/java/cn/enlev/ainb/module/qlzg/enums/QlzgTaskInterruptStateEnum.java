package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 中断意图：{@code qlzg_task.interrupt_state}
 *
 * <h3>🔴 它与 {@code status} 是<b>两列不是一列</b>，这是本枚举存在的全部理由</h3>
 * {@code status} 说「任务跑到哪了」（{@link QlzgTaskStatusEnum}），
 * 本列说「<b>用户想让它停</b>」。合成一列的写法是
 * 「按了停止就把 status 改成 CANCELLED」，而它有两个都不可接受的后果：
 * <ul>
 * <li>正在跑的分片还在写库，status 却说它已经不跑了 —— 进度条与事实分叉；</li>
 * <li>🔴 执行者<b>没有地方</b>去查「我该不该停」，只能靠抛异常回传，
 *     而异常穿过事务边界之后，「已烧的 token 如实结算」这句话就无从落地。</li>
 * </ul>
 *
 * <h3>🔴 {@link #REQUESTED} 与 {@link #ABORT_NOW} 的区别是「有没有半成品」</h3>
 * §11.18.5：poi-tl 渲染到第 20 页时立刻 kill，产物是一份<b>半成品 docx</b> ——
 * 比没有文件更糟，因为它看起来是完整的。
 * 所以 {@link #REQUESTED} 的语义是「停在安全边界」（单份报告 = 一个章节写完 /
 * 一次渲染完成；批量 = 两个分片之间），而 {@link #ABORT_NOW} 停在下一个安全边界
 * <b>且不产出 docx</b>。
 * 🔴 UI 必须在用户点击之前就写明「将在当前报告完成后停止」（D16 的断言）——
 * 不是措辞讲究，是不要让用户以为按了就立刻停、然后走开去干别的事。
 *
 * <h3>🔴 {@link #DONE} 之后 {@code status} 是 {@code INTERRUPTED}，不是 {@code CANCELLED}</h3>
 * 两者不能合并：{@code INTERRUPTED} = 「被打断，<b>可续跑</b>」（§11.13.3 的续跑逻辑扫它），
 * {@code CANCELLED} = 「被取消，<b>不再跑</b>」。
 * 合并会让「重启后自动续跑」把用户<b>明确取消</b>的任务又跑起来 —— 最恶劣的一类事故。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgTaskInterruptStateEnum {

    /**
     * 没有中断意图。执行者见到它就正常抢占下一个分片
     */
    NONE("NONE", "无"),

    /**
     * 已请求，执行者还没看见
     *
     * <p>🔴 批量的处置：停止抢占，<b>一条 SQL</b> 把剩余 PENDING 子行全部
     * UPDATE 成 CANCELLED（不是 300 条），父行转 {@link #DRAINING}
     */
    REQUESTED("REQUESTED", "已请求停止"),

    /**
     * 执行者已看见，正在收尾。🔴 正在 RUNNING 的分片<b>让它跑完</b>：
     * 它已经烧了 token，杀掉是纯浪费，而且会留半成品 docx
     */
    DRAINING("DRAINING", "收尾中"),

    /**
     * 已停干净。父行同时 {@code status = INTERRUPTED}
     */
    DONE("DONE", "已停止"),

    /**
     * 🔴 立即中止，不等收尾。它存在的<b>唯一</b>理由是「当前这个分片卡死了」，
     * 不是「我改主意了」—— 所以默认不在 UI 上，藏在「高级」里且二次确认
     */
    ABORT_NOW("ABORT_NOW", "立即中止"),
    ;

    private final String state;
    private final String description;

    public static QlzgTaskInterruptStateEnum of(String state) {
        for (QlzgTaskInterruptStateEnum item : values()) {
            if (item.state.equals(state)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 执行者是不是该在下一个安全边界停下来
     *
     * <p>🔴 {@link #DRAINING} 也算「该停」：它的含义是「不再抢占<b>新</b>分片」，
     * 而正在跑的那一个照跑。把它排除在外的话，父行会在 DRAINING 期间
     * 继续抢新分片，「等正在 RUNNING 的分片自然结束」永远等不到。
     */
    public boolean shouldStop() {
        return this == REQUESTED || this == DRAINING || this == ABORT_NOW;
    }

    /**
     * 是不是「不许产出交付物」的那一档
     *
     * <p>🔴 只有 {@link #ABORT_NOW}。{@link #REQUESTED} / {@link #DRAINING}
     * 停在边界上，边界之前已经完成的那一次渲染是<b>完整的</b>，该留
     */
    public boolean suppressArtifact() {
        return this == ABORT_NOW;
    }

}
