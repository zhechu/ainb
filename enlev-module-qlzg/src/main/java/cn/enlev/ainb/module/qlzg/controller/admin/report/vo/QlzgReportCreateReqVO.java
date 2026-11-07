package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 管理后台 - 报告创建 Request VO
 *
 * <h3>🔴 四个入参里<b>没有</b>报告编号、状态、档位、复核档位</h3>
 * <ul>
 *   <li>{@code reportNo} 由发号器生成。凡是「用来证明某件事发生过几次」的编号
 *       都不能由客户端指定 —— 客户端能指定就能伪造，而 R04 判的正是这一列；</li>
 *   <li>{@code status} 恒为 {@code DRAFT}，状态迁移的唯一入口是 Service 的一个方法；</li>
 *   <li>{@code mode} 恒为 {@code M0}，而它是 D2 验收（¥0/份可证明）的判定列之一，
 *       由客户端指定的话「这一份报告烧没烧 token」就成了调用方说了算；</li>
 *   <li>{@code reviewModeEffective} 是三级配置（机构 → 项目 → 报告）解析出来的<b>结果</b>，
 *       解析一次、之后永不再算。让调用方直接提交生效值，
 *       等于让他自己决定闸 C 拦不拦。</li>
 * </ul>
 *
 * <p>⚠️ {@code reviewMode}（报告级<b>声明</b>，可空 = 继承项目级）本次刻意也不收：
 * MVP 只交付主线 {@code DRAFT → 闸C → FINALIZED}，而报告级覆盖的界面与
 * 降级留痕（{@code qlzg_review_waiver}）都在 I5。先收进来的话，
 * 一份声明了 {@code OFF} 的报告会在没有留痕的情况下走到定稿，
 * 而 {@code REVIEW_OFF_UNTRACED} 那道断言也是 I5 才落地的
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告创建 Request VO")
@Data
public class QlzgReportCreateReqVO {

    @Schema(description = "标的编号。🔴 报告是按【标的】出的，不是按项目 —— "
            + "一个项目可以有多个标的（一揽子抵押）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    @NotNull(message = "标的编号不能为空")
    private Long subjectId;

    @Schema(description = "模板编号。🔴 服务端会把它解析成【当前已发布版】并钉在报告上，"
            + "之后模板再发新版也不影响这一份",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    @NotNull(message = "模板编号不能为空")
    private Long templateId;

    @Schema(description = "交付物类型：TECHNICAL 技术报告 / RESULT 结果报告。"
            + "🔴 CALC_SHEET 不走这条路（它是 Excel，由计算成果表导出端点产出）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "TECHNICAL")
    @NotBlank(message = "交付物类型不能为空")
    private String reportType;

    @Schema(description = "报告标题，可空 —— 空则由「项目名·标的名」派生", example = "XX 花园 3 幢 101 室抵押评估报告")
    @Size(max = 255, message = "报告标题最长 255 字")
    private String title;

}
