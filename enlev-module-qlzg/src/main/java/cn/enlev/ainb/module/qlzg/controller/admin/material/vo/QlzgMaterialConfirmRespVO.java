package cn.enlev.ainb.module.qlzg.controller.admin.material.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 资料上传确认 Response VO
 *
 * <h3>🔴 确认成功<b>不等于</b>正文可用</h3>
 * {@link #extractStatus} 返回的是确认那一刻的抽取状态，通常是 {@code PENDING}
 * （抽取任务异步跑），大文件则是 {@code SKIPPED_TOO_LARGE}。
 * 前端「解析中…」的转圈判据是 {@link #extractTerminal} 的<b>反面</b>，
 * 🔴 不是 {@code qlzg_task.status} ——
 * 任务行会被 reaper 清理、会因重试产生多行，而资料面板要的是<b>当前事实</b>。
 *
 * <h3>⚠️ {@link #confirmedCount} 可能<b>大于</b>库里真实的资料行数</h3>
 * 它是 Redis {@code INCR} 的读数，而 confirm 的 MySQL 事务回滚时<b>不会</b>把 Redis 减回去
 * （两者不在一个事务里，也不该硬凑成一个）。所以「确认失败一次」会永久占掉一个容量名额。
 * 这是刻意的：回退计数在并发下会让两个请求以为自己拿到了同一个名额，
 * 而容量上限一失效，「声明 20 份的批次实际收进来 25 份」就没有任何机制能发现。
 * 名额被虚占的代价是用户<b>提前</b>被要求重开一批 —— 偏保守的一侧。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 资料上传确认 Response VO")
@Data
public class QlzgMaterialConfirmRespVO {

    @Schema(description = "资料编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    private Long materialId;

    @Schema(description = "文件名", requiredMode = Schema.RequiredMode.REQUIRED, example = "不动产权证.pdf")
    private String fileName;

    @Schema(description = "上传批次号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024-20261030-3")
    private String uploadBatchNo;

    @Schema(description = "是否秒传命中（没有真的传字节）", requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean dedup;

    @Schema(description = "🔴 服务端 HEAD 到的实际字节数（秒传命中时为 0，但仍记一条计量行）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1048576")
    private Long fileSize;

    @Schema(description = "抽取状态，见 QlzgExtractStatusEnum", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "PENDING")
    private String extractStatus;

    /**
     * 抽取是否已到终态 —— 与 {@code QlzgMaterialRespVO#extractTerminal} 同一个事实
     *
     * <p>🔴 两个 VO 都发这一列，是为了让前端<b>一次都不用</b>按状态码字符串自己判：
     * 上传完插进列表的那一行来自本 VO，翻页之后来自那个 VO，
     * 判据必须同形，否则同一份资料会「刚传完时在转圈、翻一页就不转了」。
     */
    @Schema(description = "🔴 抽取是否已到终态。转圈判据是它的反面，不要自己按状态码抄一份",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean extractTerminal;

    @Schema(description = "🔴 本批已确认份数（含本次），用于前端进度条；不要拿它当权威计数",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "7")
    private Long confirmedCount;

    @Schema(description = "本批容量上限 = prepare 时声明的份数", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "20")
    private Integer capacity;

}
