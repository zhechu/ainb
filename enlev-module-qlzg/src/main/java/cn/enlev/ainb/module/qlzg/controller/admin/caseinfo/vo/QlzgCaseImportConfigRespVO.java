package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 案例导入向导的<b>第一屏</b>配置（§11.2.3）
 *
 * <h3>🔴 {@link #notice} 由服务端下发，前端<b>不许自己写一份</b></h3>
 * §11.2.3 那一行写的是「🔴 这一条必须写进导入向导的第一屏」，指的是：
 * 批量导入<b>无法逐条附证据文件</b>，处置是整批共用一份「来源说明文件」，
 * 且导入的案例一律 {@code is_verified = false}。
 *
 * <p>为什么不让前端写：这段文字是<b>合规告知</b>，它的读者是评估师、
 * 它要回答的追问来自监管。写在前端就有两份 —— 而两份漂的方向非常具体：
 * 前端为了界面好看把「一律未核实」缩成「未核实」，评估师读成「有些是核实过的」。
 * 服务端下发的话，改一次全端一致，且移动端与 Web 端不会各说一套。
 *
 * <h3>🔴 {@link #columns} 与模板下载、导入解析共用 {@code QlzgCaseImportColumn} 一份清单</h3>
 * 前端渲染「这个模板有哪些列、哪些必填、每列的批注是什么」用的就是这一份。
 * 它存在的价值是<b>让第一屏能讲清楚将要发生什么</b> ——
 * 一个只给「下载模板」按钮的向导，用户要点开 xlsx 才知道要填什么，
 * 而那 21 列里有 6 列是<b>填了也没用</b>的只读列。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例导入配置 Response VO")
@Data
public class QlzgCaseImportConfigRespVO {

    @Schema(description = "🔴 第一屏必须展示的合规告知，服务端下发、前端原样渲染，见类注释",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String notice;

    @Schema(description = "可选的案例库类型。🔴 取自本机构可见的【启用品类】，"
            + "不是一份写死的清单——写死的话新增一个品类要改代码",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<CaseKindOption> caseKinds;

    @Schema(description = "可选的数据源（整批共用一个）。🔴 批量导入的 source_type 恒为 IMPORT，"
            + "而 IMPORT 行【必须】挂一个数据源，所以这份清单为空时导入功能应当被禁用而不是让用户猜",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<SourceOption> sources;

    @Schema(description = "可选的佐证材料类型（整批共用一份来源说明文件，它是什么类型）",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Option> evidenceKinds;

    @Schema(description = "模板的列清单，按模板里的列顺序",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private List<Column> columns;

    @Schema(description = "单次导入的数据行上限", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "20000")
    private Integer maxImportRows;

    @Schema(description = "预览里最多返回多少行明细。🔴 与 maxImportRows 不是一个数："
            + "预览是给人在浏览器里看的，返回 20000 行会让前端卡死",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "500")
    private Integer maxPreviewRows;

    @Schema(description = "上传文件大小上限（MB），与 spring.servlet.multipart.max-file-size 同源",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "10")
    private Integer maxFileSizeMb;

    @Schema(description = "🔴 超过这个行数就转成后台任务（§11.2.3 的「> 50 行走 qlzg_task」）。"
            + "预览响应里会按它算出 willBeAsync，好在用户点【执行】之前就说清楚",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "50")
    private Integer asyncThreshold;

    @Schema(description = "一个可选项")
    @Data
    public static class Option {

        @Schema(description = "取值", requiredMode = Schema.RequiredMode.REQUIRED, example = "SCREENSHOT")
        private String code;

        @Schema(description = "中文名", requiredMode = Schema.RequiredMode.REQUIRED, example = "截图")
        private String name;

    }

    /**
     * 一个案例库类型
     *
     * <p>🔴 {@link #name} 是<b>由品类名拼出来的</b>，不是一份独立的中文名清单。
     * 理由：{@code case_kind} 在 DDL 里就是一个 {@code varchar(32)}，
     * 全仓<b>没有</b>它的字典、也没有它的枚举，唯一一处取值来自
     * {@code qlzg_category.case_kind} 的种子数据。凭空给它编一个中文名，
     * 就等于造出第二份口径 —— 而「品类改名了、案例库类型的中文名没跟着改」
     * 这件事不会报错，只会让下拉框里出现一个库里已经不存在的说法。
     * 拼品类名的代价是名字略长，换来的是它永远与库里的数据一致。
     */
    @Schema(description = "一个案例库类型")
    @Data
    public static class CaseKindOption {

        @Schema(description = "案例库类型码，写进 qlzg_case.case_kind",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "REAL_ESTATE_TRANSACTION")
        private String code;

        @Schema(description = "展示名，由共用这个案例库的品类名拼成",
                requiredMode = Schema.RequiredMode.REQUIRED,
                example = "住宅抵押评估、住宅转让评估")
        private String name;

        @Schema(description = "共用这个案例库的品类码。🔴 case_kind → 品类【不是一个函数】"
                + "（住宅抵押与住宅转让是两个品类、共用一个案例库类型），"
                + "所以这里是一个列表，且导入模板刻意不按品类分列",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private List<String> categoryCodes;

    }

    @Schema(description = "一个可选的数据源")
    @Data
    public static class SourceOption {

        @Schema(description = "数据源编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
        private Long id;

        @Schema(description = "数据源编码", example = "LIANJIA_HZ")
        private String sourceCode;

        @Schema(description = "数据源名称", requiredMode = Schema.RequiredMode.REQUIRED,
                example = "链家杭州成交数据")
        private String sourceName;

        @Schema(description = "🔴 数据源的机构性质（QlzgCaseProviderTypeEnum），"
                + "与 qlzg_case.source_type【是两个不同的枚举】：前者说「这个数据源是什么机构」，"
                + "后者说「这一行案例是怎么进来的」。批量导入的后者恒为 IMPORT",
                example = "THIRD_PARTY_API")
        private String providerType;

        @Schema(description = "机构性质的中文名", example = "第三方数据接口")
        private String providerTypeName;

        @Schema(description = "🔴 许可方要求的强制署名【文本】（不是布尔）：非空即意味着"
                + "选用这个数据源的案例，报告附件里必须自动带出这一句（→ 闸 G-10 / R47）。"
                + "整批 200 条共用一个数据源，所以选它等于给这 200 条都挂上署名义务 —— "
                + "这句话要在用户选之前就让他看见，而不是等成稿时闸 G-10 报 BLOCK",
                example = "Source: DealStats, 2026 (Portland, OR: BVR, LLC)")
        private String attributionText;

    }

    @Schema(description = "模板的一列")
    @Data
    public static class Column {

        @Schema(description = "字段名，与 QlzgCaseSaveReqVO 上的属性名同口径（经纬度两列除外）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "transactionPrice")
        private String field;

        @Schema(description = "🔴 表头文字。它同时是模板里写的、解析时匹配的、导出时用的那一个串："
                + "三处各写一份的话，用官方模板填的文件会一列都识别不出来",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "成交价（元）")
        private String header;

        @Schema(description = "数据类型：STRING / DECIMAL / INTEGER / DATE",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "DECIMAL")
        private String dataType;

        @Schema(description = "数据类型的中文名", example = "数字")
        private String dataTypeName;

        @Schema(description = "🔴 是不是【必需列】：表头里缺了它就整份文件拒收。"
                + "与「必填值」是两件事——必需列的某一格留空只是那一行的错",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean requiredColumn;

        @Schema(description = "🔴 是不是可写列。false 的列只出现在台账导出里，"
                + "导入时认识但忽略（并给一条说明为什么忽略的警告）—— "
                + "「导出 → 改两行 → 导回来」是最常见的用法，不认识的话用户拿到的是一份"
                + "【本系统自己生成的】文件，上面写着六条「无法识别的列」",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean writable;

        @Schema(description = "这一列的批注。🔴 写的是【后果】不是【格式】："
                + "格式看示例值就知道，后果猜不到，而猜不到的后果才是数据出错的那些",
                requiredMode = Schema.RequiredMode.REQUIRED)
        private String note;

        @Schema(description = "🔴 下拉候选，【建议】不是【校验】。导入解析不读它："
                + "用途的取值集合由各地不动产登记口径决定，写死成清单的后果是"
                + "一条合法的 B 市案例被拒，而评估师分不清是「系统没收录」还是「我填错了」",
                example = "[\"住宅\",\"商业\",\"办公\",\"工业\"]")
        private List<String> options;

        @Schema(description = "示例值，写进模板的第一行数据（导入时会被识别并跳过）", example = "3805123")
        private String example;

    }

}
