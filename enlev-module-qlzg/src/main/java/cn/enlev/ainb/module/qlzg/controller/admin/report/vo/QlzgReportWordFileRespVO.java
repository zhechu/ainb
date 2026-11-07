package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import cn.enlev.ainb.module.qlzg.service.report.QlzgReportComposeResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 管理后台 - 报告成稿读取地址 Response VO
 *
 * <h3>🔴 {@code finalized=false} 时界面必须说清楚这是<b>草稿</b></h3>
 * 草稿与定稿在纸面上长得一模一样 —— 同一个模板、同一批字段、同样的页眉页脚，
 * 而「把草稿当定稿交出去」是执业事故。库里靠 {@code status} 区分，
 * 纸面上没有任何一处区分，所以这一句话只能由界面来说
 *
 * <h3>⚠️ 计量口径：本端点每调一次就记一条下行计量行</h3>
 * {@code DOWNLOAD} / {@code OUT} / {@code QLZG_REPORT} / {@code meterKind=INTENT}。
 * 🔴 与成文<b>分开</b>是一个端点一件事：合成一个的话前端「再下载一次」就会重渲染一遍，
 * 而重渲染会换掉 {@code word_file_id}，让上一次下载的那份与库里那份不是同一个文件
 *
 * <p>🔴 诚实的缺口：签名 URL 里塞 {@code presign_id}（用于与对象存储访问日志对账回填
 * {@code actual_bytes}）与 {@code FileUsageReconcileJob} 都是 I6 的活，
 * 所以在此之前这一行的 {@code actual_bytes} 恒为 NULL、账单上恒列在「暂估」一栏
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告成稿读取地址 Response VO")
@Data
public class QlzgReportWordFileRespVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "报告号", requiredMode = Schema.RequiredMode.REQUIRED, example = "PG-2026-住宅-000123")
    private String reportNo;

    @Schema(description = "成稿 docx 在 infra_file 里的编号", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "16384")
    private Long wordFileId;

    @Schema(description = "文件名", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "PG-2026-住宅-000123-技术报告-v1-t3.docx")
    private String fileName;

    @Schema(description = "文件大小（字节）", example = "184320")
    private Long fileSize;

    @Schema(description = "读取地址", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "https://oss.example.com/qlzg/report/xxx.docx?Expires=...")
    private String url;

    @Schema(description = "🔴 true = S3 预签名直链；false = 服务端中转路由（私有化部署的常态）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean presigned;

    @Schema(description = "直链的有效秒数；中转路由时为空（它不过期）", example = "3600")
    private Integer expireSeconds;

    @Schema(description = "🔴 这份报告是否已定稿。false = 下载到的是一份草稿",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean finalized;

    @Schema(description = "🔴 成文时数出来的残留占位符个数。草稿期可能 > 0", example = "2")
    private Integer placeholderRemaining;

    public static QlzgReportWordFileRespVO of(QlzgReportComposeResult.WordFile result) {
        if (result == null) {
            return null;
        }
        QlzgReportWordFileRespVO vo = new QlzgReportWordFileRespVO();
        vo.setReportId(result.reportId());
        vo.setReportNo(result.reportNo());
        vo.setWordFileId(result.wordFileId());
        vo.setFileName(result.fileName());
        vo.setFileSize(result.fileSize());
        vo.setUrl(result.url());
        vo.setPresigned(result.presigned());
        vo.setExpireSeconds(result.expireSeconds());
        vo.setFinalized(result.finalized());
        vo.setPlaceholderRemaining(result.placeholderRemaining());
        return vo;
    }

}
