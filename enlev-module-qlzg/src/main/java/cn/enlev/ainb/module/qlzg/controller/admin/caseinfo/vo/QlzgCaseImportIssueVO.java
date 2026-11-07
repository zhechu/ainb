package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 案例导入：一行 / 一个单元格上的一条问题（§11.2.3）
 *
 * <h3>🔴 三处出口共用这一个类型，不是三个长得像的类型</h3>
 * ① 预览（{@code import-preview}）的行内问题、② 执行结果（{@code import-execute}）的明细、
 * ③ 异步任务 {@code qlzg_task.result_json} 里存下来再轮询回来的明细 ——
 * 三处是<b>同一批</b>问题在不同时刻的三种包装。分成三个类型的话，
 * 加一个字段要改三处，而漏掉的那一处不会报错：
 * 表现是「预览里看得见列名、导完的错误报告里那一格是空的」。
 *
 * <p>🔴 它同时是 {@code result_json} 的元素类型，所以<b>字段名就是 json 的键名</b>。
 * 改名等于让库里已经存下的那些任务行读不回来（Jackson 认不出旧键，那一位恒为 {@code null}），
 * 而读不回来的表现是「导完了、进度条到 100%、明细一片空白」。要改就同时挂
 * {@code @JsonAlias} 收旧名。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例导入的一条行级问题")
@Data
public class QlzgCaseImportIssueVO {

    /** 级别：这一行进不去 */
    public static final String LEVEL_ERROR = "ERROR";

    /**
     * 级别：这一行照样入库，但有一件用户<b>猜不到</b>的后果
     *
     * <p>🔴 警告不是「不那么严重的错误」，是「合法但有代价」。
     * 典型的一条：城市码留空是合法的（§1.4 允许一条确实不知道城市的案例被人工选用），
     * 代价是它<b>永远召回不到</b>，而这件事没有任何一处会报错。
     * 报成错误等于替评估师做了一个他有权做的判断；不报则等于让他自己发现，
     * 而发现的时间点是「为什么召回不到案例」。
     */
    public static final String LEVEL_WARNING = "WARNING";

    /**
     * 级别：这一行没入库，但<b>不是错</b> —— 库里已经有一条同指纹的了
     *
     * <p>🔴 与 {@link #LEVEL_ERROR} 分开是 §11.2.3 的原文要求
     * （「命中已存在的行标为『跳过』而不是『重复插入』」）。
     * 混成 ERROR 的话，「一份文件导两次」第二次会显示 200 条错误 ——
     * 用户会以为第一次没导进去，然后再导一次。
     */
    public static final String LEVEL_SKIPPED = "SKIPPED";

    /**
     * 阶段：解析（本层，单元格 → 值）
     *
     * <p>🔴 {@code phase} 这一列存在的理由是<b>处置动作不同</b>，不是为了好看：
     * {@link #PHASE_PARSE} / {@link #PHASE_BEAN_VALIDATE} / {@link #PHASE_BUSINESS}
     * 三种都是「改文件再导一次」，
     * 而 {@link #PHASE_INSERT} 是「这一行看着没问题、数据库却拒了」——
     * 那是<b>要报修</b>的，不是要改文件的。
     * 不区分的话用户会对着一个唯一键冲突反复改自己的 Excel。
     */
    public static final String PHASE_PARSE = "PARSE";

    /** 阶段：注解校验（长度 / 必填 / 大于 0，跑在装配好的 VO 上） */
    public static final String PHASE_BEAN_VALIDATE = "BEAN_VALIDATE";

    /** 阶段：业务校验（单价一致性、还原理由同生同灭、经纬度范围 —— 与手动录入同一份） */
    public static final String PHASE_BUSINESS = "BUSINESS";

    /** 阶段：入库失败 */
    public static final String PHASE_INSERT = "INSERT";

    /** 阶段：查重跳过（不是失败） */
    public static final String PHASE_DEDUPE = "DEDUPE";

    @Schema(description = "Excel 里的行号，🔴 从 1 开始且含表头。用户是拿这个号去找那一行的，"
            + "报数组下标他得自己换算，而换算错了就会改错行",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "7")
    private Integer rowNo;

    @Schema(description = "列字母（A / F / AA）。整行级的问题为 null", example = "F")
    private String columnLetter;

    @Schema(description = "字段名，与 QlzgCaseImportColumn.field 同一份口径。"
            + "🔴 前端按它把问题标到正确的单元格上；整行级的问题为 null", example = "transactionPrice")
    private String field;

    @Schema(description = "列头文字。报给用户看的是这个，不是 field", example = "成交价（元）")
    private String fieldLabel;

    @Schema(description = "原因。🔴 写的是【后果】与【怎么改】，不是「格式不正确」",
            requiredMode = Schema.RequiredMode.REQUIRED,
            example = "成交价必须大于 0：填 0 的行算不出单价，而它在召回里照样占一个名额")
    private String message;

    @Schema(description = "单元格里原来的文本，便于用户对照；没有则 null", example = "0")
    private String rawValue;

    @Schema(description = "级别：ERROR / WARNING / SKIPPED",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "ERROR")
    private String level;

    @Schema(description = "阶段：PARSE / BEAN_VALIDATE / BUSINESS / INSERT / DEDUPE，见类注释",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "PARSE")
    private String phase;

}
