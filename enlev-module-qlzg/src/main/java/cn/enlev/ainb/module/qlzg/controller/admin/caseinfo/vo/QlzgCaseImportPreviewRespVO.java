package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 案例导入的<b>预览</b>结果（§11.2.3）—— 解析与校验都跑完，一行都不写
 *
 * <h3>🔴 预览与执行必须跑<b>同一份</b>解析与校验，这个 VO 是那道纪律的可见证据</h3>
 * §11.9.1 写的是「{@code preview} 与 {@code commit} 必须用同一份规则」。
 * 落到导入上：{@code import-preview} 与 {@code import-execute} 调的是
 * <b>同一个</b> {@code QlzgCaseImportParser} 和<b>同一个</b> {@code buildImportRow}，
 * 差别只在于后者写库。
 *
 * <p>🔴 于是本 VO 的计数与 {@code QlzgCaseImportResultVO} 的计数是<b>同一组口径</b>：
 * 预览说「197 条能进、3 条不行」，执行完就必须是「成功 197、失败 3」。
 * 对不上的话只有一种解释 —— 两条路径不是同一份代码，
 * 而那种漂移<b>不会报错</b>：用户按预览做了决定，执行给他另一个结果。
 *
 * <h3>🔴 {@link #rows} 有上限，且截断了必须说</h3>
 * 预览是在浏览器里给人看的，返回 20000 行会把前端卡死（一个 20000 行的 el-table
 * 在滚动时掉帧到不可用）。所以上限是 500，并且<b>必须</b>置 {@link #rowsTruncated}。
 * 这与 {@code QlzgExtColumnExporter.MAX_EXPORT_ROWS} 配 {@code X-Export-Truncated}
 * 是同一条纪律：设了上限就要说清楚截断了，
 * 静默截断的表现是「用户以为这就是全部问题，改完再导又冒出新的」。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例导入预览 Response VO")
@Data
public class QlzgCaseImportPreviewRespVO {

    @Schema(description = "🔴 文件里的数据行数（不含表头、不含空行、不含被跳过的模板示例行）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "200")
    private Integer total;

    @Schema(description = "能入库的行数。🔴 total = validCount + invalidCount，"
            + "三个数对不上就是解析器漏了一条分支，而这个不变量由服务端断言、不由前端拼",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "197")
    private Integer validCount;

    @Schema(description = "进不去的行数（有至少一条 ERROR 级问题）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "3")
    private Integer invalidCount;

    @Schema(description = "WARNING 级问题的<b>条数</b>，不是行数：一行可以有多条警告",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "12")
    private Integer warningCount;

    @Schema(description = "🔴 跳过了几行模板示例行。为 0 是常态。"
            + "不为 0 时必须告诉用户：悄悄跳过的话，他拿一份没删示例行的模板去导，"
            + "结果是「成功 199 条」而他数了数文件里是 200 条，然后开始怀疑自己数不清",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer skippedExampleCount;

    @Schema(description = "认出来的列数。🔴 报给用户看：「认出来 0 列」与「认出来 18 列、缺 3 列」"
            + "是两种完全不同的处境，前者是他传错了文件",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "21")
    private Integer headerCount;

    @Schema(description = "表头层面的警告（认不出的列、被忽略的只读列、重复的列名）。"
            + "🔴 与行级问题分开：这些是【整份文件】的事实，按行报就是把一件事说 200 遍",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<QlzgCaseImportIssueVO> fileIssues;

    @Schema(description = "🔴 这批执行时会不会转成后台任务。在用户点【执行】之前就说清楚，"
            + "而不是点完之后界面突然变成一个进度条 —— 那是两种不同的等待预期",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean willBeAsync;

    @Schema(description = "转后台任务的行数阈值", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "50")
    private Integer asyncThreshold;

    @Schema(description = "🔴 rows 被截断了吗（上限见 rowLimit）。静默截断的表现是"
            + "「用户以为这就是全部问题，改完再导又冒出新的」",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean rowsTruncated;

    @Schema(description = "rows 的上限", requiredMode = Schema.RequiredMode.REQUIRED, example = "500")
    private Integer rowLimit;

    @Schema(description = "逐行明细，按 Excel 行号升序，最多 rowLimit 条",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<PreviewRow> rows;

    /**
     * 预览里的一行
     *
     * <p>🔴 只回显<b>五个</b>业务字段（小区名 / 坐落 / 成交日期 / 成交价 / 建筑面积），
     * 不回显整行 21 列：用户在这一屏要做的判断是「这一行是不是我说的那一条」，
     * 五个字段足够认出来，而回显全部会让 500 行的响应体膨胀到几 MB。
     * 要看全值就去看原始 Excel —— 它就在用户手上。
     */
    @Schema(description = "预览里的一行")
    @Data
    public static class PreviewRow {

        @Schema(description = "Excel 行号，从 1 开始且含表头",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "7")
        private Integer rowNo;

        @Schema(description = "这一行能不能入库（= 没有 ERROR 级问题）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean valid;

        @Schema(description = "小区名，回显用", example = "万科城市花园")
        private String communityName;

        @Schema(description = "坐落，回显用", example = "杭州市西湖区文一西路 100 号")
        private String address;

        @Schema(description = "成交日期，回显用。🔴 解析不出来时为 null，"
                + "而原因在 issues 里——不要把这一格填成用户原文，"
                + "那样界面上看着像是解析成功了", example = "2026-03-15")
        private LocalDate transactionDate;

        @Schema(description = "成交价（元），回显用", example = "3805123")
        private BigDecimal transactionPrice;

        @Schema(description = "建筑面积（㎡），回显用", example = "89.50")
        private BigDecimal buildingArea;

        @Schema(description = "这一行的全部问题（ERROR 与 WARNING 混在一起，按 level 区分）",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private List<QlzgCaseImportIssueVO> issues;

    }

}
