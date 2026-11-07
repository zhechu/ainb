package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import cn.enlev.ainb.module.qlzg.service.report.QlzgReportComposeResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 管理后台 - 报告成文 Response VO
 *
 * <h3>🔴 {@code placeholderRemaining > 0} 时本端点<b>仍然是成功的</b></h3>
 * 这不是漏了拦，是刻意的位置：未填的格子在渲染产物里是一个看得见的
 * {@code 【缺值】field_key}，而它<b>只有成文之后才存在</b>。
 * 成文时就抛的话，评估师永远看不到那份 Word，
 * 于是「缺哪几格、缺在正文的哪个位置」只能靠字段清单去猜。
 * 拦下出稿的是<b>定稿</b>那一步（{@code REPORT_PLACEHOLDER_REMAINING}）。
 * <p>🔴 所以前端在成文成功的那一条提示里就要把这个数说出来，
 * 不能只在定稿被拦时才提
 *
 * <h3>🔴 {@code reserved} 非空时界面要说一句「公章位已预留，签章功能在 I30」</h3>
 * 那是 D15⑥ 的原话。模板声明了公章位而成文刻意不给数据（签章在 I30），
 * 产物上那两处是留白 —— 不吭声的话，评估师下载下来发现公章没了，
 * 会认为是平台把他的模板弄坏了
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告成文 Response VO")
@Data
public class QlzgReportComposeRespVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "报告号", requiredMode = Schema.RequiredMode.REQUIRED, example = "PG-2026-住宅-000123")
    private String reportNo;

    @Schema(description = "成稿 docx 在 infra_file 里的编号", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "16384")
    private Long wordFileId;

    @Schema(description = "下载时的文件名", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "PG-2026-住宅-000123-技术报告-v1-t3.docx")
    private String fileName;

    @Schema(description = "读取地址", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "https://oss.example.com/qlzg/report/xxx.docx?Expires=...")
    private String url;

    @Schema(description = "🔴 true = S3 预签名直链；false = 服务端中转路由（私有化部署的常态）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean presigned;

    @Schema(description = "直链的有效秒数；中转路由时为空（它不过期）", example = "3600")
    private Integer expireSeconds;

    @Schema(description = "🔴 出稿期闸 B 数出来的残留占位符个数。> 0 时定稿会被拦，"
            + "但本次成文照常产出",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Integer placeholderRemaining;

    @Schema(description = "取不到值的模型键清单。渲染产物上它们显示为【缺值】或【未映射】",
            example = "[\"built_year\", \"usage\"]")
    private List<String> missing;

    @Schema(description = "模板声明了、而 I30 之前刻意不给数据的键（三个签章位）",
            example = "[\"seal_image\", \"sign_image\"]")
    private List<String> reserved;

    @Schema(description = "⚠️ 被本次成文替换掉的那一份 docx 的编号。它不会被删（FileApi 没有删除方法），"
            + "字节照占、照进存储快照的 QLZG_REPORT 一栏 —— 归 I6 的回收任务",
            example = "16300")
    private Long replacedFileId;

    public static QlzgReportComposeRespVO of(QlzgReportComposeResult.Composed result) {
        if (result == null) {
            return null;
        }
        QlzgReportComposeRespVO vo = new QlzgReportComposeRespVO();
        vo.setReportId(result.reportId());
        vo.setReportNo(result.reportNo());
        vo.setWordFileId(result.wordFileId());
        vo.setFileName(result.fileName());
        vo.setUrl(result.url());
        vo.setPresigned(result.presigned());
        vo.setExpireSeconds(result.expireSeconds());
        vo.setPlaceholderRemaining(result.placeholderRemaining());
        vo.setMissing(result.missing());
        vo.setReserved(result.reserved());
        vo.setReplacedFileId(result.replacedFileId());
        return vo;
    }

}
