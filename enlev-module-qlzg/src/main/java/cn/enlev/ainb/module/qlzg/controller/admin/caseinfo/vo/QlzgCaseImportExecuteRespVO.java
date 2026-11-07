package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 案例导入<b>执行</b>的响应（§11.2.3）—— 同步给结果，异步给一张票
 *
 * <h3>🔴 一个响应体两种形状，靠 {@link #async} 分流，不用两个端点</h3>
 * ≤ 50 行时 {@link #result} 直接就是最终结果、{@link #taskId} 为 {@code null}；
 * &gt; 50 行时反过来。
 *
 * <p>为什么不分两个端点：分不分<b>取决于文件的行数</b>，而那是服务端解析完才知道的。
 * 让前端先问「这批要不要异步」再决定调哪个端点，等于把同一次解析做两遍，
 * 且两遍之间用户可以换一份文件 —— 于是「问的是 A、执行的是 B」。
 *
 * <p>⚠️ 代价是前端必须判 {@link #async}。它<b>已经在判了</b>：
 * 预览响应里的 {@code willBeAsync} 是同一个条件，界面在那一步就要改文案。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例导入执行 Response VO")
@Data
public class QlzgCaseImportExecuteRespVO {

    @Schema(description = "🔴 是不是转成了后台任务。true 时看 taskId、false 时看 result",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean async;

    @Schema(description = "任务编号，异步时非空。轮询 import-progress 用它", example = "4096")
    private Long taskId;

    @Schema(description = "任务号（发号器生成，给用户看的那个）", example = "QLZG-T-2026-000123")
    private String taskNo;

    @Schema(description = "🔴 同步路径的最终结果。异步时为 null —— "
            + "明细要等任务跑完，从 import-progress 里取")
    private QlzgCaseImportResultVO result;

}
