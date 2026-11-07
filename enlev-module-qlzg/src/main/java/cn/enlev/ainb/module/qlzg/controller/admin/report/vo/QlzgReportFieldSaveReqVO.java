package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * 管理后台 - 报告字段值 保存 Request VO
 *
 * <h3>🔴 四个字段<b>刻意不收</b>，全部由服务端派生</h3>
 * <table border="1">
 *   <tr><th>字段</th><th>为什么不收</th></tr>
 *   <tr><td>{@code isMarked}</td>
 *       <td>它是 R16 的<b>触发条件</b>。让调用方自己决定标不标红，
 *           等于让他自己决定 R16 触发不触发 ——
 *           而 R16 是「标红但没确认 → BLOCK，不许出稿」，
 *           是 AI 内容进入法定报告的<b>唯一</b>那道闸。
 *           服务端按 {@code QlzgReportFieldSourceTypeEnum#isMarked()} 落定，
 *           与 {@code qlzg_calc_result.deviation_rate} 不许前端提交是同一条理由。</td></tr>
 *   <tr><td>{@code isConfirmed} / {@code confirmedBy} / {@code confirmedAt}</td>
 *       <td>确认走独立的 {@code /confirm-field} 端点。
 *           让「保存值」顺带把红标确认掉，就是「我改完自己确认了」，
 *           而三列会记下这一刻，链条<b>看起来</b>是完整的 ——
 *           质询现场问「这段是谁放行的」，答案是一个刚打完字的人。</td></tr>
 * </table>
 *
 * <h3>🔴 四态值<b>只填一态</b>，由 {@code fieldKind} 决定是哪一态</h3>
 * 判据在 {@code QlzgReportFieldServiceImpl#validateValueShape}。
 * 🔴 多填一态<b>不是</b>「顺手也存一份」：库里同时留着
 * {@code value_str='120万'} 与 {@code value_num=1200000} 时，
 * 渲染取哪一态取决于代码里的判断顺序，而<b>两处都不报错</b>。
 *
 * <h3>⚠️ {@code valueNum} 一律<b>原样</b>提交，不要带千分位</h3>
 * 它是 {@code decimal(24,8)}，前端把「1,200,000.00」当字符串塞进来会被 Jackson 拒掉；
 * 而<b>渲染出来</b>的报告里也不该有千分位 —— 理由见
 * {@code QlzgReportValueFormatter} 的类注释（R07 的大写小写一致性）。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告字段值保存 Request VO")
@Data
public class QlzgReportFieldSaveReqVO {

    @Schema(description = "编号。不传 = 新建这一格；传了 = 改已有的那一格", example = "4096")
    private Long id;

    @Schema(description = "所属报告编号", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "1024")
    @NotNull(message = "报告编号不能为空")
    private Long reportId;

    @Schema(description = "所属章节编号。页眉页脚里的字段（报告编号、机构名）留空",
            example = "2048")
    private Long sectionId;

    @Schema(description = "字段键。合法集合 = 品类 param_schema 的键 ∪ 章节 schema 声明的 field_keys",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "building_area")
    @NotBlank(message = "字段键不能为空")
    @Size(max = 100, message = "字段键不能超过 100 个字符")
    private String fieldKey;

    @Schema(description = "字段种类：TEXT / AMOUNT / RATE / AREA / COUNT / DATE",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "AREA")
    @NotBlank(message = "字段种类不能为空")
    private String fieldKind;

    @Schema(description = "Word 里的占位符名。通常与字段键相同，"
            + "而模板作者写中文占位符时两者不同", example = "建筑面积")
    @Size(max = 100, message = "占位符名不能超过 100 个字符")
    private String placeholder;

    @Schema(description = "顺序。事实源是模板 docx 里占位符出现的先后", example = "30")
    private Integer sort;

    @Schema(description = "字符串值。fieldKind = TEXT 时填这一态")
    @Size(max = 2000, message = "字符串值不能超过 2000 个字符")
    private String valueStr;

    @Schema(description = "数值值。fieldKind = AMOUNT / RATE / AREA / COUNT 时填这一态",
            example = "128.60")
    private BigDecimal valueNum;

    @Schema(description = "日期值。fieldKind = DATE 时填这一态", example = "2026-01-01")
    private LocalDate valueDate;

    @Schema(description = "复合值。表格与区块要的一组行")
    private Map<String, Object> valueJson;

    @Schema(description = "值的来源：MANUAL / PHRASE / CALC / PARAM / EXTRACT / AI / DEFAULT",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "MANUAL")
    @NotBlank(message = "值的来源不能为空")
    private String sourceType;

    @Schema(description = "来源记录编号。指向哪张表由 sourceType 决定，两列必须一起读；"
            + "MANUAL 时留空", example = "8192")
    private Long sourceRefId;

    @Schema(description = "溯源编号。它是「这个值的<b>证据</b>在哪」，"
            + "与 sourceRefId（「这个值从哪一行数据来」）不是同一件事", example = "16384")
    private Long provenanceId;

}
