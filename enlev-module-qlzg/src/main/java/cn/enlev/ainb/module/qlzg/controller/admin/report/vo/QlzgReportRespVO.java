package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 管理后台 - 报告 Response VO
 *
 * <h3>🔴 {@code statusDescription} 与 {@code reportTypeDescription} 由服务端给，不让前端翻枚举</h3>
 * 前端另存一份「码 → 中文」的字典就是第二份口径，
 * 而 I30 会把状态从三个扩到八个 —— 那份字典漏掉新取值的表现是
 * 界面上直接印出 {@code PENDING_REVIEW} 这种裸枚举码
 * （I3-g-5 已经栽过一次：品类名与案例库类型名显示成了裸码）
 *
 * <h3>🔴 {@code editable} 也是服务端给的</h3>
 * 判据是 {@link QlzgReportStatusEnum#editable()}，与字段写入、成文两处共用同一个。
 * 前端自己按 {@code status === 'DRAFT'} 判的话，I30 加状态时它会继续放行
 * 一个本不该再改的状态，而按钮是灰是亮<b>不报错</b>
 *
 * <h3>🔴 {@code voidedByName} 由 Controller 填，{@link #of} 里<b>刻意不填</b></h3>
 * 它要的是一次 {@code AdminUserApi} 批量查询，而 {@code of} 是逐行调用的纯函数 ——
 * 在里面查用户就是 N+1（一个项目下十几份报告就是十几次往返）。
 * 与 {@code QlzgProjectRespVO#voidedByName} 同一条处置：DO → VO 的装配不碰跨模块查询，
 * 需要名字的地方在 Controller 里一次 {@code getUserMap} 补齐。
 * ⚠️ 于是「只调 {@code of} 就返回」的调用点会给出一个 {@code null} 的作废人姓名，
 * 那不是漏装配，是那条路径<b>没有</b>装配它 —— 加新的返回点时要一起补
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告 Response VO")
@Data
public class QlzgReportRespVO {

    @Schema(description = "报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long id;

    @Schema(description = "报告号（印在纸上的那一个，机构内唯一、永不复用）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "PG-2026-住宅-000123")
    private String reportNo;

    @Schema(description = "所属项目编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1024")
    private Long projectId;

    @Schema(description = "标的编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "2048")
    private Long subjectId;

    @Schema(description = "模板编号。🔴 仅供列表页显示「用的是哪个模板」", example = "1024")
    private Long templateId;

    @Schema(description = "🔴 模板版本编号 —— 渲染与复现一律看这一列，不看 templateId",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "4096")
    private Long templateVersionId;

    @Schema(description = "交付物类型", requiredMode = Schema.RequiredMode.REQUIRED, example = "TECHNICAL")
    private String reportType;

    @Schema(description = "交付物类型的中文名", example = "技术报告")
    private String reportTypeDescription;

    @Schema(description = "报告标题", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "XX 花园 3 幢 101 室抵押评估报告")
    private String title;

    @Schema(description = "报告状态", requiredMode = Schema.RequiredMode.REQUIRED, example = "DRAFT")
    private String status;

    @Schema(description = "报告状态的中文名", example = "草稿")
    private String statusDescription;

    @Schema(description = "🔴 当前状态下还能不能改（字段写入与成文共用这一个判据）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
    private Boolean editable;

    @Schema(description = "作废理由，仅 status = VOIDED 时非空。"
            + "🔴 报告号永不复用（R04 的唯一性判据含作废行），"
            + "所以「这个号为什么被作废了」只能从这一格回答", example = "标的资料有误，重新立项")
    private String voidReason;

    @Schema(description = "作废时刻")
    private LocalDateTime voidedAt;

    @Schema(description = "作废人编号")
    private Long voidedBy;

    @Schema(description = "作废人姓名，服务端解析。"
            + "🔴 用户被删或不在本机构可见范围时为 null，前端要显示成「已离岗（2048）」"
            + "而不是空白——《资产评估法》第二十六条问的是「谁」，空着等于没有答案", example = "李四")
    private String voidedByName;

    @Schema(description = "本报告的第几版，从 1 开始。🔴 与模板版本号是两套号",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer versionNo;

    @Schema(description = "当前定稿版本行编号，草稿期为空", example = "8192")
    private Long currentVersionId;

    @Schema(description = "🔴 作业档位。MVP 恒为 M0（零 AI，¥0/份可证明）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "M0")
    private String mode;

    @Schema(description = "成稿 Word 文件编号，还没成过文时为空", example = "16384")
    private Long wordFileId;

    @Schema(description = "Excel 测算成果表文件编号", example = "16385")
    private Long excelFileId;

    @Schema(description = "🔴 剩余未闭合占位符数，> 0 时定稿会被闸 B 拦下。"
            + "🔴 null 不是 0：它表示这一份成文产物还没被数过（新建的报告还没成文，"
            + "或者成文于 I5-b 那次 UPDATE 之前），定稿会被 REPORT_COMPOSE_COUNTS_UNMEASURED 拦下，"
            + "出路是重新成文一次。界面对 null 一律显示破折号，不要显示成「0 个」。"
            + "📌 另两个测量列（placeholderScanHits / valueMissingCount）由脚本 31 把存量行清成了 null，"
            + "本列刻意没清 —— 它是三列里唯一自建表起就在、成文那次 UPDATE 一直无条件写的那一列",
            example = "0")
    private Integer placeholderRemaining;

    @Schema(description = "🔴 成文时取不到值的格子数，> 0 时定稿会被 REPORT_VALUE_MISSING 拦下。"
            + "它与 placeholderRemaining 刻意分成两个数：那两个认花括号、这一个认【缺值】/【未映射】，"
            + "修法一个是改模板、一个是填值。界面文案不要说成「纸上有 N 处」——"
            + "数的是去重后的模型键，一个占位符出现十次只算 1；要说是哪几格，"
            + "去成文响应里的 missing 清单（那才是名字）。"
            + "🔴 null 同样不是 0，语义与 placeholderRemaining 那一格逐字相同",
            example = "0")
    private Integer valueMissingCount;

    @Schema(description = "🔴 成文之后字段值又改过：true 时那份 Word 已经不是库里的值，"
            + "定稿会被 REPORT_COMPOSE_STALE 拦下，界面上要说「请重新成文」"
            + "而不是让评估师对着一个下载按钮猜哪里不对",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean composeStale;

    @Schema(description = "🔴 本报告消耗的 token 成本。M0 恒为 0，是 D2 验收的判定列",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private BigDecimal tokenCost;

    @Schema(description = "🔴 实际生效的复核档位（创建时解析三级配置的结果，之后永不随配置变）",
            example = "ENFORCE")
    private String reviewModeEffective;

    @Schema(description = "首次定稿的时刻，只写一次、永不更新", example = "2026-11-03 10:20:30")
    private LocalDateTime finalizedAt;

    @Schema(description = "创建时间", example = "2026-11-03 09:00:00")
    private LocalDateTime createTime;

    public static QlzgReportRespVO of(QlzgReportDO report) {
        if (report == null) {
            return null;
        }
        QlzgReportRespVO vo = new QlzgReportRespVO();
        vo.setId(report.getId());
        vo.setReportNo(report.getReportNo());
        vo.setProjectId(report.getProjectId());
        vo.setSubjectId(report.getSubjectId());
        vo.setTemplateId(report.getTemplateId());
        vo.setTemplateVersionId(report.getTemplateVersionId());
        vo.setReportType(report.getReportType());
        QlzgReportTypeEnum type = QlzgReportTypeEnum.of(report.getReportType());
        vo.setReportTypeDescription(type == null ? null : type.getDescription());
        vo.setTitle(report.getTitle());
        vo.setStatus(report.getStatus());
        QlzgReportStatusEnum status = QlzgReportStatusEnum.of(report.getStatus());
        vo.setStatusDescription(status == null ? null : status.getDescription());
        vo.setEditable(status != null && status.editable());
        vo.setVoidReason(report.getVoidReason());
        vo.setVoidedAt(report.getVoidedAt());
        vo.setVoidedBy(report.getVoidedBy());
        vo.setVersionNo(report.getVersionNo());
        vo.setCurrentVersionId(report.getCurrentVersionId());
        vo.setMode(report.getMode());
        vo.setWordFileId(report.getWordFileId());
        vo.setExcelFileId(report.getExcelFileId());
        vo.setPlaceholderRemaining(report.getPlaceholderRemaining());
        vo.setValueMissingCount(report.getValueMissingCount());
        // 🔴 库里是 NOT NULL DEFAULT 0，所以正常路径拿不到 null；
        //    兜成 false 是为了「脚本 20 之前建的行 / 直接改过库的行」不至于
        //    让前端一个三态判断（true / false / undefined）少写一支
        vo.setComposeStale(Boolean.TRUE.equals(report.getComposeStale()));
        vo.setTokenCost(report.getTokenCost());
        vo.setReviewModeEffective(report.getReviewModeEffective());
        vo.setFinalizedAt(report.getFinalizedAt());
        vo.setCreateTime(report.getCreateTime());
        return vo;
    }

}
