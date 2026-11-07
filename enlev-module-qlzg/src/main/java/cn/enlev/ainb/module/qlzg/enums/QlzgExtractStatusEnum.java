package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 正文抽取状态：{@code qlzg_material.extract_status}
 *
 * <h3>🔴 这一列不在方案 §10.2 的列清单里，但 §13.7.4 点名要它</h3>
 * §10.2 那张 {@code qlzg_material} 的列清单是 V4 抄过来的，漏了这一列；
 * 而 §13.7.4 的第 1 条（「上传完成 → 立刻返回 {@code material_id}，
 * {@code extract_status = PENDING}」）与第 6 条（「单文件 > 50 MB …
 * 标 {@code extract_status = SKIPPED_TOO_LARGE}」）直接写着列名。
 * 增量脚本 10 把它补上了。
 *
 * <h3>🔴 与 {@code qlzg_task.status} 是两件事，别互相替代</h3>
 * task 说的是「这一次执行跑到哪了」，会被 reaper 清理、会因重试产生多行；
 * 本列说的是「这份资料现在有没有正文可用」，是资料面板要直接显示的当前事实。
 *
 * <p>尤其是 {@link #SKIPPED_TOO_LARGE}：它<b>不是失败</b>，是「按规则跳过」。
 * 与 {@link #FAILED} 混在一起的后果是 reaper 会把它们当失败任务无限重试 ——
 * 一份 200 MB 的扫描件合集被反复塞进抽取队列，正是 §13.7.4 第 6 条要防的那件事。
 *
 * <h3>🔴 「抽取成功但正文为空」是正常终态，不是失败</h3>
 * §11.1.2：扫描件抽不出文本。这类资料 M0 下由人工归类、M1 下走多模态识别
 * （图片直接给视觉模型，不做 OCR 中转 —— OCR 会丢失版式信息，
 * 而产权证的关键字段恰恰依赖版式位置）。所以它落 {@link #SUCCESS} + {@code text_content} 为空，
 * 前端显示「无可检索正文」，<b>不是</b>红色错误。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgExtractStatusEnum {

    /** 待抽取。上传确认那一刻的初值 —— 用户看到的是「传完了」，不是「传完了但请等待」 */
    PENDING("PENDING", "待抽取"),

    /** 抽取中。前端资料面板显示「解析中…」（§13.7.5 第 4 条） */
    RUNNING("RUNNING", "抽取中"),

    /**
     * 已抽取。
     *
     * <p>⚠️ 含「抽了但正文为空」（扫描件）。见类注释第三条。
     */
    SUCCESS("SUCCESS", "已抽取"),

    /** 抽取失败。🔴 文件本身仍可正常使用，只是无法全文检索与溯源定位（{@code MATERIAL_EXTRACT_FAILED}） */
    FAILED("FAILED", "抽取失败"),

    /** 🔴 超过 50 MB 按规则跳过（§13.7.4 第 6 条）。终态，reaper 不得重试 */
    SKIPPED_TOO_LARGE("SKIPPED_TOO_LARGE", "文件过大已跳过"),
    ;

    private final String status;
    private final String description;

    /**
     * 是否「已经跑完了」—— 即前端不该再显示「解析中…」
     *
     * <p>🔴 判据是「不是 PENDING 也不是 RUNNING」，而不是「等于 SUCCESS」：
     * 失败与跳过同样是终态，转圈转个没完比显示错误更让人以为系统挂了。
     */
    public boolean isTerminal() {
        return this != PENDING && this != RUNNING;
    }

    /**
     * 按<b>状态码字符串</b>判终态 —— 发给前端的那一列一律走这里
     *
     * <p>🔴 存在这个方法是为了让「哪些状态算跑完了」只有一处定义：
     * 资料列表（{@code QlzgMaterialRespVO#extractTerminal}）与上传确认
     * （{@code QlzgMaterialConfirmRespVO#extractTerminal}）是同一份资料在界面上的两个时刻，
     * 两处各判一次就会漂 —— 表现是「刚传完时在转圈、翻一页就不转了」，
     * 而两个值单看都对。
     *
     * <p>🔴 认不出的状态码（{@code of} 返回 null）按<b>非终态</b>处理，即继续转圈：
     * 宁可多转一会儿，也不要让一个没人跑过的状态显示成「已经跑完了」。
     * 反过来写（未知当终态）的表现是一份资料静静躺在列表里、状态是一串英文码、
     * 没有任何按钮可点，而日志里一切正常。
     */
    public static boolean isTerminalStatus(String status) {
        QlzgExtractStatusEnum item = of(status);
        return item != null && item.isTerminal();
    }

    public static QlzgExtractStatusEnum of(String status) {
        for (QlzgExtractStatusEnum item : values()) {
            if (item.status.equals(status)) {
                return item;
            }
        }
        return null;
    }

}
