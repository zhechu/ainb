package cn.enlev.ainb.module.qlzg.controller.admin.fielddef.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 启凌智估导出的限制 Response VO
 *
 * <h3>为什么要有这个接口</h3>
 * 与 {@code UserImportExportConfigRespVO} 是同一条理由：导出弹窗要在用户点「导出」
 * <b>之前</b>就把上限说清楚，而上限是服务端常量（{@code QlzgExtColumnExporter.MAX_EXPORT_ROWS}）。
 * 前端硬编码一个 2 万，后端哪天调了之后界面上那个数就成了假的 ——
 * 而「提示的数字是假的」比根本不提示更糟，用户会照着它规划自己的分批。
 *
 * <h3>🔴 为什么只有导出、没有导入</h3>
 * 四个宿主的台账<b>都没有导入</b>，这是刻意的，不是还没做：项目 / 标的 / 委托方之间是
 * 强关联的（标的必须挂在项目下、项目必须挂委托方与品类），而导入是一张扁平表 ——
 * 用 Excel 表达「这三行标的是第 7 个项目的」只有两条路，都不可接受：
 * 让用户在表里填编号（他填错一个字母，行会静默挂到别的项目下，或者整批被拒），
 * 或者让用户分三个文件按顺序导（第二次导入时第一次的行号已经变了）。
 * 批量录入的正路是 I2 的案例库与手动录入，不是往台账里灌 Excel。
 *
 * <p>⚠️ 所以这个 VO 刻意<b>不预留</b> {@code maxImportRows}：留着一个永远为 0 的字段，
 * 下一个人会以为导入只是没接线。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 启凌智估导出限制 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QlzgExportConfigRespVO {

    @Schema(description = "一次最多导出多少条", requiredMode = Schema.RequiredMode.REQUIRED, example = "20000")
    private Integer maxExportRows;

}
