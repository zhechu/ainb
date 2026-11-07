package cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 案例导入任务的<b>轮询</b>响应（§11.2.3 的「前端轮询进度，🔴 不用 SSE」）
 *
 * <h3>🔴 {@link #result} 在执行途中<b>也有值</b>，只是不含明细</h3>
 * 途中它装的是计数（{@code total} / {@code processedCount} / {@code insertedCount} …），
 * {@code issues} 为空；到终态才是完整的那一份。
 *
 * <p>为什么途中就要写计数：进度条只有 {@code progress}（0–100）的话，
 * 用户看到的是「43%」，而他想知道的是「8600 / 20000」。
 * 更要紧的是<b>实例中途挂掉</b>那种情况 —— 那 8600 条<b>已经在库里了</b>，
 * 而 {@code qlzg_task} 停在 {@code RUNNING}。轮询时按心跳超时把它判死之后，
 * 那句 {@link #errorMsg} 必须能说清「已入库的留下来了、重导同一份文件会被标成跳过」，
 * 而说清这句话需要的正是途中的计数。没有它，用户只知道失败了，
 * 不知道自己的库现在是满的还是空的 —— 于是他重导一次，得到 8600 条「跳过」，
 * 然后以为系统坏了。
 *
 * <h3>🔴 轮询是<b>幂等读</b>，但本接口会顺带做一次「懒回收」</h3>
 * 判据是 {@code heartbeat_at} 超时（见 {@code QlzgTaskService}），
 * 命中就把状态改成 {@code FAILED} 并落库 —— 所以它<b>不是</b>纯读。
 * 这是刻意的：MVP 期不建 Quartz reaper（那是 I6），
 * 而一个永远停在 {@code RUNNING} 的任务会让前端<b>永远</b>轮询下去，
 * 界面上是一个转不完的圈。懒回收的代价是「没人来看一眼的任务不会被回收」，
 * 而那种任务本来也没有人在等。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 案例导入进度 Response VO")
@Data
public class QlzgCaseImportProgressRespVO {

    @Schema(description = "任务编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    private Long taskId;

    @Schema(description = "任务号", example = "QLZG-T-2026-000123")
    private String taskNo;

    @Schema(description = "状态：PENDING / RUNNING / SUCCESS / FAILED / INTERRUPTED。"
            + "🔴 前端按【是不是终态】决定要不要继续轮询，不要按具体值列举",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "RUNNING")
    private String status;

    @Schema(description = "状态的中文名", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "执行中")
    private String statusName;

    @Schema(description = "🔴 是不是终态。服务端算好再给，不让前端自己列一份终态清单："
            + "列错了的表现是【永远轮询】，而那是一个不会报错的电池与请求量泄漏",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean terminal;

    @Schema(description = "进度 0–100", requiredMode = Schema.RequiredMode.REQUIRED, example = "43")
    private Integer progress;

    @Schema(description = "结果明细。🔴 途中只有计数、终态才有 issues，见类注释",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private QlzgCaseImportResultVO result;

    @Schema(description = "整件任务为什么没跑完（一句话）。🔴 与 result 里的逐行明细是两件事："
            + "这里说的是「进程挂了 / 线程池拒了」，那里说的是「第 7 行 F 列必须是数字」",
            example = "实例重启或线程池丢弃了这次导入；已入库的 8600 条留在库里，"
                    + "重新导入同一份文件时它们会被标为「跳过」")
    private String errorMsg;

    @Schema(description = "开始时间")
    private LocalDateTime startedAt;

    @Schema(description = "结束时间，未到终态时为 null")
    private LocalDateTime finishedAt;

    @Schema(description = "已重试次数。🔴 导入<b>不自动重试</b>（恒 0）："
            + "重试一次就是把已经入库的那些行再插一遍，而指纹查重会把它们标成「跳过」，"
            + "于是重试的结果是「成功 0 条、跳过 8600 条」—— 那比失败更难解释",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Integer retryCount;

}
