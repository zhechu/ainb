package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 「下载 docx」Response VO —— 草稿与版本冻结件<b>共用这一个形状</b>
 *
 * <h3>🔴 为什么设计器需要单独一个下载动作</h3>
 * 平台<b>不代改</b> docx：占位符写法错了只给建议、不自动改文件，
 * 因为代改会让评估师手里那份 Word 与库里那份不一致，
 * 而他下一次上传自己改过的版本会把平台的修改整个覆盖掉、且不知道覆盖掉了什么。
 * 于是「下载 → 在 Word 里改 → 重新上传」是唯一的路，
 * 而闸 B 那三类阻断项（{@code INVISIBLE_PLACEHOLDER} / {@code WRONG_SIGN} /
 * {@code MISSING_REQUIRED_FIELD}）的处置动作全都是这一条。
 * 解析返回里的 {@code fileUrl} 只活在「刚解析完那一刻」，
 * 而设计器是评估师一开就是一整天的页面 —— 没有这个动作，
 * 那三条处置建议就是<b>做不到的建议</b>。
 *
 * <h3>🔴 {@code frozen = true} 时界面上要说清楚「改它没有用」</h3>
 * 版本行是不可变的（§11.17.8），下载冻结件是为了<b>看</b>当年那一份长什么样，
 * 改完再上传只会改到草稿行、不会改到那一版。
 * 不说清楚的话评估师会以为自己在修订一个已发布的版本
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 模板 docx 下载 Response VO")
@Data
public class QlzgTemplateDownloadRespVO {

    @Schema(description = "模板编号", example = "1024")
    private Long templateId;

    @Schema(description = "要下载的那一份文件的编号（草稿行或版本行的 file_id）", example = "8195")
    private Long fileId;

    @Schema(description = "文件名", example = "住宅抵押技术报告模板.docx")
    private String fileName;

    @Schema(description = "下载地址")
    private String url;

    @Schema(description = "🔴 false = 非 S3 存储，url 是中转路由而不是直链。"
            + "中转路由是 permitAll 的，window.open 直接能开", example = "true")
    private Boolean presigned;

    @Schema(description = "地址有效期（秒），presigned 为 false 时无意义", example = "3600")
    private Integer expireSeconds;

    @Schema(description = "🔴 true = 这一份是版本行上【冻结】的原件，不是草稿。"
            + "改它不会生效，界面上要说清楚", example = "false")
    private Boolean frozen;

    public static QlzgTemplateDownloadRespVO of(QlzgTemplateDesignResult.Download result) {
        if (result == null) {
            return null;
        }
        QlzgTemplateDownloadRespVO vo = new QlzgTemplateDownloadRespVO();
        vo.setTemplateId(result.templateId());
        vo.setFileId(result.fileId());
        vo.setFileName(result.fileName());
        vo.setUrl(result.url());
        vo.setPresigned(result.presigned());
        vo.setExpireSeconds(result.expireSeconds());
        vo.setFrozen(result.frozen());
        return vo;
    }

}
