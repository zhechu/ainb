package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportTypeEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 报告模板 Response VO —— 列表页与详情页共用
 *
 * <h3>🔴 {@code platform} 是<b>算</b>出来的，不是列</h3>
 * {@code qlzg_template} 用 {@code org_id} 与 {@code tenant_id} 一起表达归属，
 * 而「这是不是一份平台公共模板」这件事在库里的记法是
 * {@code tenant_id = 0}（{@link QlzgTemplateDO#TENANT_ID_PLATFORM}）。
 * 前端自己判 {@code orgId == null} 也能得到同一个答案，
 * 但那是把「平台行怎么记」这条口径抄到前端去 ——
 * 而这条口径<b>已经在后端被三处依赖</b>（可见性查询、{@code validateEditable}、
 * 预置模板生成时的租户上下文），第四份拷贝漂开的表现是
 * 「机构模板的编辑按钮消失了」或反过来「公共模板能被改掉」。
 *
 * <h3>🔴 列表里<b>含</b> {@code placeholderClosureDetail}</h3>
 * 它可能几十条。刻意不裁：模板列表页要按「有没有阻断项」筛出该修的模板，
 * 而 {@code placeholderClosureStatus} 只有三态、说不出<b>是哪几处</b>；
 * 前端要多一次点击才能看见明细的话，§11.17.3 第 ② 条那个「当场告诉他」
 * 在列表页这一层就断了。真正的明细面板走 {@code /parse} 或 {@code /save-mapping}
 * 拿带候选与诊断的完整行。
 *
 * <p>🔴 刻意<b>不含</b> {@code fieldMapping}：那是几十条绑定的原始 Map，
 * 列表页一个也用不上，而它会把响应体撑大一个数量级。
 * 要看绑定走映射面板那两个端点。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告模板 Response VO")
@Data
public class QlzgTemplateRespVO {

    @Schema(description = "模板编号", example = "1024")
    private Long id;

    @Schema(description = "模板名称", example = "住宅抵押技术报告（本机构版）")
    private String templateName;

    @Schema(description = "适用品类码。🔴 建好之后改不了，改品类等于换一份模板",
            example = "REAL_ESTATE_MORTGAGE_RESIDENTIAL")
    private String categoryCode;

    @Schema(description = "交付物类型：TECHNICAL 技术报告 / RESULT 结果报告", example = "TECHNICAL")
    private String reportType;

    @Schema(description = "交付物类型的中文说法（拼装字段）", example = "技术报告")
    private String reportTypeDescription;

    @Schema(description = "🔴 是不是平台公共模板。判据是 tenant_id = 0，理由见类注释", example = "false")
    private Boolean platform;

    @Schema(description = "所属机构编号。平台公共模板为空", example = "1")
    private Long orgId;

    @Schema(description = "当前草稿的 docx 文件编号。🔴 刚建出来的模板这里是空的，"
            + "此时解析 / 保存映射 / 预览都会报 TEMPLATE_NO_DOCX", example = "8192")
    private Long fileId;

    @Schema(description = "给人看的版本号文本，与 qlzg_template_version.version_no（int，单调递增）不是一回事",
            example = "2026 修订版")
    private String versionNo;

    @Schema(description = "最近一次解析时品类 section_schema 的版本号。🔴 品类改过之后这个值会与"
            + "品类当前的版本不一致，那就是「模板要重新解析一次」的信号", example = "RE_MORTGAGE_RES-1.0")
    private String sectionSchemaVersion;

    @Schema(description = "支持的作业档位（M0/M1/M2）", example = "[\"M0\"]")
    private List<String> supportsMode;

    @Schema(description = "闸 B 三态：PENDING / PASSED / FAILED", example = "PASSED")
    private String placeholderClosureStatus;

    @Schema(description = "三态的中文说法（拼装字段）", example = "通过")
    private String placeholderClosureStatusDescription;

    @Schema(description = "最近一次闸 B 的全部明细（含非阻断项）。🔴 解析写 ①②、发布写 ①②③，"
            + "预览一次都不写，见 QlzgTemplateDesignService#previewRender 的注释")
    private List<Map<String, Object>> placeholderClosureDetail;

    @Schema(description = "是否已发布过（有至少一个版本行）", example = "true")
    private Boolean isPublished;

    @Schema(description = "最近一次发布的用户编号", example = "1")
    private Long publishedBy;

    @Schema(description = "最近一次发布的时间")
    private LocalDateTime publishedAt;

    @Schema(description = "被多少份报告用过。🔴 它是「这个模板能不能删」的另一个视角，"
            + "而真正的判据是有没有版本行（TEMPLATE_DELETE_HAS_PUBLISHED_VERSION）", example = "17")
    private Integer usageCount;

    @Schema(description = "当前版的版本行编号。🔴 qlzg_report 记的是这个数，不是模板编号",
            example = "4096")
    private Long currentVersionId;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    public static QlzgTemplateRespVO of(QlzgTemplateDO template) {
        if (template == null) {
            return null;
        }
        QlzgTemplateRespVO vo = new QlzgTemplateRespVO();
        vo.setId(template.getId());
        vo.setTemplateName(template.getTemplateName());
        vo.setCategoryCode(template.getCategoryCode());
        vo.setReportType(template.getReportType());
        QlzgReportTypeEnum reportType = QlzgReportTypeEnum.of(template.getReportType());
        vo.setReportTypeDescription(reportType == null ? null : reportType.getDescription());
        vo.setPlatform(QlzgTemplateDO.TENANT_ID_PLATFORM.equals(template.getTenantId()));
        vo.setOrgId(template.getOrgId());
        vo.setFileId(template.getFileId());
        vo.setVersionNo(template.getVersionNo());
        vo.setSectionSchemaVersion(template.getSectionSchemaVersion());
        vo.setSupportsMode(template.getSupportsMode());
        vo.setPlaceholderClosureStatus(template.getPlaceholderClosureStatus());
        QlzgPlaceholderClosureStatusEnum status =
                QlzgPlaceholderClosureStatusEnum.of(template.getPlaceholderClosureStatus());
        vo.setPlaceholderClosureStatusDescription(status == null ? null : status.getDescription());
        vo.setPlaceholderClosureDetail(template.getPlaceholderClosureDetail());
        vo.setIsPublished(template.getIsPublished());
        vo.setPublishedBy(template.getPublishedBy());
        vo.setPublishedAt(template.getPublishedAt());
        vo.setUsageCount(template.getUsageCount());
        vo.setCurrentVersionId(template.getCurrentVersionId());
        vo.setCreateTime(template.getCreateTime());
        return vo;
    }

}
