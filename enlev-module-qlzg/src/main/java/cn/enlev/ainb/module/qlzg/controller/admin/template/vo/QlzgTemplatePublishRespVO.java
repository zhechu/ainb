package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateDesignResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 「发布」与「回滚」共用的 Response VO
 *
 * <h3>🔴 {@code reserved} 非空时界面上<b>必须</b>说一句「公章位已预留，签章功能在 I30」</h3>
 * 这是 D15 第 ⑥ 条的原文要求。发布<b>不</b>因此报错 ——
 * <b>模板比功能活得久</b>，模板不能因为某个可选模块没装就作废。
 * 但不说的话，评估师导出报告看见公章那一块是空的，
 * 会认为平台把他的公章位<b>弄丢了</b>，然后回去改模板 ——
 * 而改是改不好的，因为渲染时<b>刻意不给数据</b>。
 *
 * <p>🔴 后端除了返回这个字段，还往冻结的 {@code placeholder_closure_detail} 里
 * 写了一条 {@code SEAL_RESERVED} 明细：日志与响应都<b>活不过这次发布</b>，
 * 而明细随版本行冻结、随归档活 30 年（§11.17.8）。
 * 2056 年翻档案的人看见一份没有公章的报告，要能回答「当年就知道这里会有一个章吗」
 *
 * <h3>🔴 {@code closure} 在<b>回滚</b>时是 {@code PENDING}</h3>
 * 回滚<b>不重跑</b>闸 B（它复制的是那一版当年冻结的结论，
 * 而「当年凭什么放行」只能由当年那份明细回答），所以这里没有一个「本次校验」可以回执。
 * 要看那一版的结论，走 {@code /version/get} 读版本行
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 模板发布 / 回滚 Response VO")
@Data
public class QlzgTemplatePublishRespVO {

    @Schema(description = "模板编号", example = "1024")
    private Long templateId;

    @Schema(description = "🔴 新版本的编号 —— 它就是 qlzg_report.template_version_id "
            + "将来要记的那个数，前端拿到它可以立刻显示「第 N 版已发布」", example = "4097")
    private Long versionId;

    @Schema(description = "新版本号，单调递增。🔴 回滚也走递增", example = "4")
    private Integer versionNo;

    @Schema(description = "闸 B 的结论。发布成功时它一定 passed；🔴 回滚时是 PENDING，见类注释")
    private QlzgTemplateClosureVO closure;

    @Schema(description = "🔴 预留到 I30 的签章位名字。发布不因此报错，"
            + "但界面上要说一句「公章位已预留，签章功能在 I30」，理由见类注释",
            example = "[\"seal_image\"]")
    private List<String> reserved;

    public static QlzgTemplatePublishRespVO of(QlzgTemplateDesignResult.Published result) {
        if (result == null) {
            return null;
        }
        QlzgTemplatePublishRespVO vo = new QlzgTemplatePublishRespVO();
        vo.setTemplateId(result.templateId());
        vo.setVersionId(result.versionId());
        vo.setVersionNo(result.versionNo());
        vo.setClosure(QlzgTemplateClosureVO.of(result.closure()));
        vo.setReserved(result.reserved());
        return vo;
    }

}
