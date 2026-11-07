package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 「上传并解析」与「保存映射」两个动作<b>共用</b>的 Response VO
 *
 * <p>🔴 共用一个形状是刻意的，理由写在 {@link QlzgTemplateDesignResult.Parse} 上：
 * §11.17.3 第 ② 条要的是「未映射 &gt; 0 时<b>当场</b>告诉他」，
 * 而评估师改一次绑定就是一次「当场」—— 保存映射之后返回的东西必须与刚上传完时
 * <b>一样完整</b>，否则他改完一条只看见「保存成功」，不知道还剩几条没绑，
 * 于是要再点一次「重新解析」，而重新解析会重跑自动映射
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 模板解析 / 保存映射 Response VO")
@Data
public class QlzgTemplateParseRespVO {

    @Schema(description = "模板编号", example = "1024")
    private Long templateId;

    @Schema(description = "本次解析的那一份 docx 的文件编号", example = "8192")
    private Long fileId;

    @Schema(description = "它的文件名（给人看，也供下载）", example = "住宅抵押技术报告.docx")
    private String fileName;

    @Schema(description = "下载地址。🔴 评估师要「下载下来在 Word 里改」，这是设计器的主路径")
    private String fileUrl;

    @Schema(description = "🔴 false = 非 S3 存储，fileUrl 是中转路由而不是直链。"
            + "直链会过期，而设计器面板是评估师一开就是一整天的页面 —— "
            + "前端要按它决定「直接打开」还是「先重新取一次地址」", example = "true")
    private Boolean presigned;

    @Schema(description = "地址有效期（秒），presigned 为 false 时无意义", example = "3600")
    private Integer expireSeconds;

    @Schema(description = "映射面板的行，按文档顺序")
    private List<QlzgTemplateSuggestionVO> suggestions;

    @Schema(description = "闸 B ①② 的结论。🔴 不含 ③（渲染预演），③ 在预览与发布时才跑")
    private QlzgTemplateClosureVO closure;

    @Schema(description = "🔴 自动映射率（百分比整数），§11.17.3 第 ① 条要的那个数。"
            + "分子是「平台不需要人再做决定就绑对的行数」，所以 AUTO_SIMILAR 那一档不算 —— "
            + "算进去这个数字会虚高，而 D15 第 ⑤ 条验收时评估师数的是「我到底还要点几下」",
            example = "93")
    private Integer autoMappedRatePercent;

    public static QlzgTemplateParseRespVO of(QlzgTemplateDesignResult.Parse result) {
        if (result == null) {
            return null;
        }
        QlzgTemplateParseRespVO vo = new QlzgTemplateParseRespVO();
        vo.setTemplateId(result.templateId());
        vo.setFileId(result.fileId());
        vo.setFileName(result.fileName());
        vo.setFileUrl(result.fileUrl());
        vo.setPresigned(result.presigned());
        vo.setExpireSeconds(result.expireSeconds());
        vo.setSuggestions(QlzgTemplateSuggestionVO.ofList(result.suggestions()));
        vo.setClosure(QlzgTemplateClosureVO.of(result.closure()));
        vo.setAutoMappedRatePercent(result.autoMappedRatePercent());
        return vo;
    }

}
