package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 管理后台 - 报告字段 Response VO
 *
 * <h3>🔴 {@code rendered} 由服务端给，前端<b>不要</b>自己格式化</h3>
 * 那一格里压着三条不显然的口径（{@code QlzgReportValueFormatter}）：
 * 小数位取品类 {@code param_schema} 的 {@code scale}、
 * 单位取 {@code unit}、而 {@code storesFraction=true} 的项要 <b>×100 再补 {@code %}</b>
 * （模板标签上刻意不带 {@code %}）。前端另写一份的话，
 * 报告正文与作业台上显示的数会在第三位小数上分岔 ——
 * 而 R07 比的是「大写与小写是不是同一个数」，比不到这一处
 *
 * <h3>🔴 四态值原样返回，同时给 {@code rendered}</h3>
 * 编辑框要绑原值（{@code valueNum} 而不是格式化后的字符串），
 * 否则评估师看到的 {@code 1,200,000.00} 会被原样提交回来 ——
 * 而千分位分隔符正是「四态设计好不容易消掉的那个歧义」的重新引入
 * （见 {@link QlzgReportFieldSaveReqVO} 的 ⚠️）
 *
 * <h3>🔴 {@code isMarked} / {@code isConfirmed} 两个都要给，缺一个前端就画不对</h3>
 * 红标（{@code isMarked}）说的是「这一格的值需要人看一眼」，
 * 确认（{@code isConfirmed}）说的是「有人看过了」。
 * R16 拦的是 {@code isMarked=1 AND isConfirmed=0}，
 * 而<b>改值会把已确认的红标打回未确认</b>（{@code QlzgReportFieldServiceImpl} 类注释第二段）——
 * 所以这两个标记必须各自独立显示，合成一个「已通过」的话，
 * 评估师改完一个值仍会看到绿灯
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告字段 Response VO")
@Data
public class QlzgReportFieldRespVO {

    @Schema(description = "字段编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "9216")
    private Long id;

    @Schema(description = "所属报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "所属章节编号，可空 —— 页眉与首页表格里那几格不属于任何一节", example = "5120")
    private Long sectionId;

    @Schema(description = "字段键", requiredMode = Schema.RequiredMode.REQUIRED, example = "building_area")
    private String fieldKey;

    @Schema(description = "字段键的中文名（取自品类 param_schema 的标签），取不到时回落成字段键",
            example = "建筑面积")
    private String label;

    @Schema(description = "字段种类：TEXT / AMOUNT / RATE / AREA / COUNT / DATE。"
            + "🔴 它是闸 A 的判据（AI 不许产数字）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "AREA")
    private String fieldKind;

    @Schema(description = "🔴 服务端格式化后的显示值，含单位。前端只读它、不要自己拼",
            example = "128.60㎡")
    private String rendered;

    @Schema(description = "单位（取自品类 param_schema），可空", example = "㎡")
    private String unit;

    @Schema(description = "值态一：文本", example = "钢筋混凝土结构")
    private String valueStr;

    @Schema(description = "值态二：数值。🔴 原值，无千分位", example = "128.60")
    private BigDecimal valueNum;

    @Schema(description = "值态三：日期", example = "2026-10-01")
    private LocalDate valueDate;

    @Schema(description = "值态四：结构化")
    private Map<String, Object> valueJson;

    @Schema(description = "值的来源：MANUAL / PHRASE / CALC / PARAM / EXTRACT / AI / DEFAULT。"
            + "🔴 八类溯源（§11.5）卖的就是这个答案",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "MANUAL")
    private String sourceType;

    @Schema(description = "来源指向的那一行（话术编号 / 测算编号 / 资料编号…），按 sourceType 解释",
            example = "768")
    private Long sourceRefId;

    @Schema(description = "溯源行编号，弱引用 qlzg_provenance.id", example = "1536")
    private Long provenanceId;

    @Schema(description = "🔴 是否标红（需要人看一眼）。由服务端按 source_type 落定，不接受提交",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean isMarked;

    @Schema(description = "🔴 红标是否已被确认。改值会把它打回 false",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean isConfirmed;

    @Schema(description = "确认人", example = "1")
    private Long confirmedBy;

    @Schema(description = "确认时刻", example = "2026-11-03 10:20:30")
    private LocalDateTime confirmedAt;

    @Schema(description = "占位符名（不含花括号）。为空时渲染按字段键回落",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "building_area")
    private String placeholder;

    @Schema(description = "节内顺序", requiredMode = Schema.RequiredMode.REQUIRED, example = "10")
    private Integer sort;

    public static QlzgReportFieldRespVO of(QlzgReportFieldDO field) {
        if (field == null) {
            return null;
        }
        QlzgReportFieldRespVO vo = new QlzgReportFieldRespVO();
        vo.setId(field.getId());
        vo.setReportId(field.getReportId());
        vo.setSectionId(field.getSectionId());
        vo.setFieldKey(field.getFieldKey());
        vo.setFieldKind(field.getFieldKind());
        vo.setValueStr(field.getValueStr());
        vo.setValueNum(field.getValueNum());
        vo.setValueDate(field.getValueDate());
        vo.setValueJson(field.getValueJson());
        vo.setSourceType(field.getSourceType());
        vo.setSourceRefId(field.getSourceRefId());
        vo.setProvenanceId(field.getProvenanceId());
        vo.setIsMarked(field.getIsMarked());
        vo.setIsConfirmed(field.getIsConfirmed());
        vo.setConfirmedBy(field.getConfirmedBy());
        vo.setConfirmedAt(field.getConfirmedAt());
        vo.setPlaceholder(field.getPlaceholder());
        vo.setSort(field.getSort());
        return vo;
    }

}
