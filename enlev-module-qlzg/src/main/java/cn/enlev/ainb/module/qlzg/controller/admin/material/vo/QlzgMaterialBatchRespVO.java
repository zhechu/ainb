package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理后台 - 上传批次 Response VO（资料面板的时间线）
 *
 * <h3>🔴 由资料行按 {@code upload_batch_no} 分组算出来，没有「批次表」</h3>
 * V4 的数据模型里「后续补齐」这个动作是<b>隐形的</b>：没有批次列，
 * UI 无法区分「一次交齐」和「补了三次」（§0.1-2）。
 * 但补一列不等于要补一张表 —— 批次的全部属性都能从资料行聚合出来，
 * 而另建一张 {@code qlzg_upload_batch} 就多出一个「批次的份数与资料行数不一致」的状态，
 * 那个状态没有任何机制会发现，它只是让面板上的数字对不上。
 *
 * <h3>⚠️ 因此这里看不到「白烧掉的批次号」</h3>
 * prepare 发了号、用户一份都没 confirm 就关页面，号即作废（跳号）。
 * 这是刻意的取舍（见 {@code QlzgNoGenerator}）：回滚归还在并发下会让两个请求拿到同一个号，
 * 而重号的代价远大于跳号。跳号在时间线上<b>不可见</b> ——
 * 时间线是从资料行长出来的，没有资料行的号根本不会出现。
 *
 * <h3>🔴 没有 {@code postFinalize} 字段</h3>
 * 「这批是定稿之后补的」要有 {@code qlzg_report.finalized_at} 才判得出来，
 * 而报告表要到 I4 才有实现。I1 只交付服务层的
 * {@code getPostFinalizeMaterials(projectId, finalizedAt)} 与披露文本构造器，
 * I4 接上。🔴 刻意<b>不</b>先放一个恒为 null 的字段占位：
 * 前端拿到一个永远为 null 的字段，会当成「这个项目没有定稿后补料」来渲染，
 * 而这恰好是错的。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 上传批次 Response VO")
@Data
public class QlzgMaterialBatchRespVO {

    @Schema(description = "上传批次号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024-20261030-3")
    private String uploadBatchNo;

    @Schema(description = "本批资料份数", requiredMode = Schema.RequiredMode.REQUIRED, example = "20")
    private Integer fileCount;

    @Schema(description = "本批字节数合计", requiredMode = Schema.RequiredMode.REQUIRED, example = "20971520")
    private Long totalSize;

    @Schema(description = "🔴 本批中尚未归类（category 为空）的份数。大于 0 时面板上应高亮",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "5")
    private Integer unclassifiedCount;

    @Schema(description = "上传端：web / app / desktop", example = "web")
    private String uploaderClientType;

    @Schema(description = "本批第一份资料的收进时间", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime firstCreateTime;

    @Schema(description = "本批最后一份资料的收进时间", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime lastCreateTime;

}
