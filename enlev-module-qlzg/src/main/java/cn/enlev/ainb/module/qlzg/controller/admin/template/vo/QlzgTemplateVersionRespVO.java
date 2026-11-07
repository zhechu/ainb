package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPlaceholderClosureStatusEnum;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 模板版本 Response VO —— §11.17.5「发布即冻结」在界面上的样子
 *
 * <h3>🔴 刻意<b>不含</b>两份快照（{@code fieldMappingSnapshot} / {@code sectionSchemaSnapshot}）</h3>
 * {@code getVersionList} <b>不分页、不截断</b>（30 年档案，见
 * {@code QlzgTemplateVersionMapper} 的类注释），而一份住宅抵押品类的
 * {@code section_schema} 就有 5 KB、{@code field_mapping} 几十条也是几 KB。
 * 把它们放进列表的话，一个用了十年的模板（几十版）会让这一个端点返回<b>几 MB</b>，
 * 而版本列表页要显示的只有「第几版、谁发的、什么时候、改了什么、是不是当前版」。
 * 🔴 需要看某一版冻结的映射时走 {@code /version/get}（单版详情），那里给全字段。
 *
 * <h3>🔴 这一份 VO 上<b>没有任何</b>可写字段</h3>
 * 版本行只增、不改、不删。前端拿到它只能看，
 * 界面上不该出现「编辑这一版」这个按钮 —— 出现了也没端点可调，
 * 而 {@code QlzgTemplateDesignService} 里<b>没有</b> {@code updateVersion} 这个方法名，
 * 是比在实现里加一句校验更强的保证（后者会被当成一个可以绕过的分支）
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告模板版本 Response VO")
@Data
public class QlzgTemplateVersionRespVO {

    @Schema(description = "版本行编号。🔴 它就是 qlzg_report.template_version_id 记的那个数",
            example = "4096")
    private Long id;

    @Schema(description = "所属模板编号", example = "1024")
    private Long templateId;

    @Schema(description = "版本号，单调递增。🔴 回滚也走递增：把号设回去会让"
            + "「谁在什么时候把这个模板退回了哪一版」这件事不留痕迹", example = "3")
    private Integer versionNo;

    @Schema(description = "这一版冻结的 docx 原件文件编号。🔴 与草稿行的 file_id 是【两个独立文件】，"
            + "不共享：共用一个的话，「这一版的原件是哪个字节」就取决于谁先删", example = "8193")
    private Long fileId;

    @Schema(description = "发布时品类 section_schema 的版本号", example = "RE_MORTGAGE_RES-1.0")
    private String sectionSchemaVersion;

    @Schema(description = "这一版的样例渲染产物文件编号。🔴 回滚产生的版本这里【是空的】："
            + "复制历史版的文件编号会违反「独立文件」那条纪律，"
            + "而重新渲染一次等于重跑闸 B ③，回滚刻意不重跑", example = "8194")
    private Long sampleRenderFileId;

    @Schema(description = "这一版发布时闸 B 三道的结论：PASSED / FAILED", example = "PASSED")
    private String placeholderClosureStatus;

    @Schema(description = "三态的中文说法（拼装字段）", example = "通过")
    private String placeholderClosureStatusDescription;

    @Schema(description = "🔴 这一版发布时冻结的全部明细，含非阻断项（例如 SEAL_RESERVED"
            + "「签章位已预留，签章功能在 I30」）。它是 2056 年翻档案的人回答"
            + "「当年凭什么放行」的唯一依据")
    private List<Map<String, Object>> placeholderClosureDetail;

    @Schema(description = "签章位的相对坐标（0 到 1 的比例，不是绝对毫米）。"
            + "🔴 存毫米的话机构一改页边距、一换纸张，所有签章位全废")
    private Map<String, Object> sealPosition;

    @Schema(description = "发布人编号", example = "1")
    private Long publishedBy;

    @Schema(description = "发布时间")
    private LocalDateTime publishedAt;

    @Schema(description = "是不是当前版。🔴 它与模板行的 current_version_id 互为校验，"
            + "不一致说明有一次发布只写了一半就中断了（TEMPLATE_CURRENT_VERSION_INCONSISTENT）",
            example = "true")
    private Boolean isCurrent;

    @Schema(description = "本版改了什么。🔴 version_no > 1 时必填；回滚时也必填，"
            + "且应当写明「回滚自第 N 版」", example = "改了免责声明第二段")
    private String changeNote;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    /**
     * 列表用的<b>轻</b>形状，不含明细。🔴 不给它一个 {@code boolean full} 参数：
     * 调用点上 {@code of(version, true)} 里的 {@code true} 是什么，要翻到定义才知道，
     * 而「这一版列表要不要带几 KB 的明细」正是这个类唯一需要读懂的决定
     */
    public static QlzgTemplateVersionRespVO of(QlzgTemplateVersionDO version) {
        return build(version, false);
    }

    /**
     * 单版详情用的<b>全</b>形状，含冻结明细
     */
    public static QlzgTemplateVersionRespVO ofFull(QlzgTemplateVersionDO version) {
        return build(version, true);
    }

    private static QlzgTemplateVersionRespVO build(QlzgTemplateVersionDO version, boolean full) {
        if (version == null) {
            return null;
        }
        QlzgTemplateVersionRespVO vo = new QlzgTemplateVersionRespVO();
        vo.setId(version.getId());
        vo.setTemplateId(version.getTemplateId());
        vo.setVersionNo(version.getVersionNo());
        vo.setFileId(version.getFileId());
        vo.setSectionSchemaVersion(version.getSectionSchemaVersion());
        vo.setSampleRenderFileId(version.getSampleRenderFileId());
        vo.setPlaceholderClosureStatus(version.getPlaceholderClosureStatus());
        QlzgPlaceholderClosureStatusEnum status =
                QlzgPlaceholderClosureStatusEnum.of(version.getPlaceholderClosureStatus());
        vo.setPlaceholderClosureStatusDescription(status == null ? null : status.getDescription());
        if (full) {
            vo.setPlaceholderClosureDetail(version.getPlaceholderClosureDetail());
        }
        vo.setSealPosition(version.getSealPosition());
        vo.setPublishedBy(version.getPublishedBy());
        vo.setPublishedAt(version.getPublishedAt());
        vo.setIsCurrent(version.getIsCurrent());
        vo.setChangeNote(version.getChangeNote());
        vo.setCreateTime(version.getCreateTime());
        return vo;
    }

}
