package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 「预览」Response VO —— §11.17.3 第 ③ 条：<b>必须真渲染，不是 HTML 模拟</b>
 *
 * <h3>🔴 {@code rendered = false} 是一个<b>合法</b>的返回，不是错误</h3>
 * 闸 B ③ 失败（渲染抛异常、或产物里残留着占位符）时，
 * {@code fileId} / {@code fileName} / {@code url} 三个都是 {@code null}，
 * 而 {@code closure} 里带着失败的原因。刻意<b>不</b>抛异常：
 * 「预览失败」是设计器要<b>显示</b>给他看的东西，不是一个要弹红条的错误 ——
 * 弹红条的话他只知道失败了，不知道是哪一处占位符残留了。
 *
 * <p>🔴 渲染失败时<b>不写回</b>模板行的 {@code placeholder_closure_status}，
 * 理由见 {@code QlzgTemplateDesignService#previewRender} 的注释
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 模板预览 Response VO")
@Data
public class QlzgTemplatePreviewRespVO {

    @Schema(description = "模板编号", example = "1024")
    private Long templateId;

    @Schema(description = "🔴 渲染是否成功。false 时下面三个地址字段都是空的，"
            + "原因在 closure.findings 里", example = "true")
    private Boolean rendered;

    @Schema(description = "渲染产物的文件编号，渲染失败时为空", example = "8195")
    private Long fileId;

    @Schema(description = "渲染产物的文件名，渲染失败时为空", example = "住宅抵押技术报告-预览.docx")
    private String fileName;

    @Schema(description = "下载地址，渲染失败时为空")
    private String url;

    @Schema(description = "🔴 false = 非 S3 存储，url 是中转路由而不是直链。"
            + "前端要按它决定「能不能直接 window.open」", example = "true")
    private Boolean presigned;

    @Schema(description = "地址有效期（秒），presigned 为 false 时无意义", example = "3600")
    private Integer expireSeconds;

    @Schema(description = "闸 B ③（渲染预演）的结论")
    private QlzgTemplateClosureVO closure;

    public static QlzgTemplatePreviewRespVO of(QlzgTemplateDesignResult.Preview result) {
        if (result == null) {
            return null;
        }
        QlzgTemplatePreviewRespVO vo = new QlzgTemplatePreviewRespVO();
        vo.setTemplateId(result.templateId());
        vo.setRendered(result.fileId() != null);
        vo.setFileId(result.fileId());
        vo.setFileName(result.fileName());
        vo.setUrl(result.url());
        vo.setPresigned(result.presigned());
        vo.setExpireSeconds(result.expireSeconds());
        vo.setClosure(QlzgTemplateClosureVO.of(result.closure()));
        return vo;
    }

}
