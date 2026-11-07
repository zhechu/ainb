package cn.enlev.ainb.module.qlzg.controller.admin.report.vo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 管理后台 - 报告章节 Response VO
 *
 * <h3>🔴 返回的是<b>平铺清单</b>，不是一棵树</h3>
 * 树由前端按 {@code parentId} 自己拼。服务端拼一棵树再返回的话，
 * 「章节顺序」就有两处口径（{@code sort} 列与树的孩子清单顺序），
 * 而 §11.18 的中断要「停在章节边界」—— 那个边界就是 {@code sort} 的顺序。
 * <p>🔴 平铺清单的顺序<b>已经是文档顺序</b>
 * （{@code QlzgReportSectionMapper#selectListByReportId} 按 {@code sort, id} 升序），
 * 前端不要再排一次：按 {@code level} 排会把「三、评估方法」的子节提到它前面去
 *
 * <h3>🔴 本 VO <b>没有</b>正文字段</h3>
 * {@code qlzg_report_section} 表里就没有正文列 —— 一节的散文住在
 * {@code qlzg_report_field} 里 {@code section_id} 指过来的那些行上。
 * 在这里加一个 {@code body} 就是凭空造出第二个存放点，
 * 而两份正文迟早不一致，且渲染只读其中一份
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 报告章节 Response VO")
@Data
public class QlzgReportSectionRespVO {

    @Schema(description = "章节编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "5120")
    private Long id;

    @Schema(description = "所属报告编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "3072")
    private Long reportId;

    @Schema(description = "父章节编号，顶层为 0", requiredMode = Schema.RequiredMode.REQUIRED, example = "0")
    private Long parentId;

    @Schema(description = "章节码，来自品类 section_schema", example = "S03")
    private String sectionCode;

    @Schema(description = "章节标题", requiredMode = Schema.RequiredMode.REQUIRED, example = "三、评估对象概况")
    private String sectionTitle;

    @Schema(description = "对应的准则条款号", example = "《资产评估执业准则——不动产》第十一条")
    private String clauseRef;

    @Schema(description = "在品类章节树里的路径", example = "S03")
    private String schemaPath;

    @Schema(description = "层级，从 1 开始", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Integer level;

    @Schema(description = "🔴 文档顺序。§11.18 的中断「停在章节边界」说的就是这一列的边界",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "30")
    private Integer sort;

    @Schema(description = "本节内容的来源：STATIC / PHRASE / MIXED。"
            + "🔴 只往前推，不退回 STATIC —— I26 靠 MIXED 的数量决定往话术库补什么",
            example = "STATIC")
    private String contentMode;

    @Schema(description = "渲染状态。🔴 MVP 恒为空 —— 这一列没有写入方（M0 是整份 docx 一次渲染，"
            + "「这一节渲染到哪儿了」在那条路径上不是一个有意义的状态）。"
            + "🔴 界面上【不要】把空值印成「未渲染」：一份已定稿、已交付的报告，"
            + "它的每一节在这一列上同样是空，那样印等于对着一份存在的 Word 文件说「还没渲染」",
            example = "null")
    private String renderStatus;

    @Schema(description = "Word 里的书签名。🔴 MVP 恒为空 —— 没有写入方，"
            + "I9（M2 局部改写）才需要它来定位到 Word 里的位置，欠账记在那一轮",
            example = "null")
    private String wordBookmark;

    @Schema(description = "本节下的字段行数。🔴 前端靠它决定要不要显示「本节还没填」，"
            + "而不必把整份报告的字段行都拉下来数一遍", example = "4")
    private Integer fieldCount;

    public static QlzgReportSectionRespVO of(QlzgReportSectionDO section) {
        if (section == null) {
            return null;
        }
        QlzgReportSectionRespVO vo = new QlzgReportSectionRespVO();
        vo.setId(section.getId());
        vo.setReportId(section.getReportId());
        vo.setParentId(section.getParentId());
        vo.setSectionCode(section.getSectionCode());
        vo.setSectionTitle(section.getSectionTitle());
        vo.setClauseRef(section.getClauseRef());
        vo.setSchemaPath(section.getSchemaPath());
        vo.setLevel(section.getLevel());
        vo.setSort(section.getSort());
        vo.setContentMode(section.getContentMode());
        vo.setRenderStatus(section.getRenderStatus());
        vo.setWordBookmark(section.getWordBookmark());
        return vo;
    }

    /**
     * 批量转换并回填 {@code fieldCount}
     *
     * @param countsBySectionId {@code sectionId → 字段行数}，由 Service 一次查出来
     */
    public static List<QlzgReportSectionRespVO> ofList(List<QlzgReportSectionDO> sections,
                                                      Map<Long, Integer> countsBySectionId) {
        List<QlzgReportSectionRespVO> list = new ArrayList<>(sections == null ? 0 : sections.size());
        if (sections == null) {
            return list;
        }
        for (QlzgReportSectionDO section : sections) {
            QlzgReportSectionRespVO vo = of(section);
            vo.setFieldCount(countsBySectionId == null ? 0
                    : countsBySectionId.getOrDefault(section.getId(), 0));
            list.add(vo);
        }
        return list;
    }

}
