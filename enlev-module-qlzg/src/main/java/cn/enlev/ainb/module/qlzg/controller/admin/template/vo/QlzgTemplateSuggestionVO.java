package cn.enlev.ainb.module.qlzg.controller.admin.template.vo;

import cn.enlev.ainb.module.qlzg.enums.QlzgMappingBoundByEnum;
import cn.enlev.ainb.module.qlzg.service.template.QlzgTemplateAutoMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 映射面板的<b>一行</b> —— §11.17.3 第 ①② 条的界面数据源
 *
 * <h3>🔴 {@code candidates} 对<b>未映射</b>的行也要给</h3>
 * 那不是锦上添花，它是 D15 第 ⑤ 条那个「2 小时预算」能不能守住的差别：
 * 给了候选，评估师的动作是「看一眼点对不对」；不给，他的动作是
 * 「从 42 个字段里挑一个」，而他要先把这 42 个的中文名读一遍。
 * 一份四十页的模板有几十个占位符，两种动作的总耗时差一个数量级。
 *
 * <h3>🔴 {@code needsConfirmation} 由后端给，<b>不让前端自己判</b></h3>
 * 判据是 {@link QlzgMappingBoundByEnum#needsConfirmation()}，而它当前只对
 * {@code AUTO_SIMILAR} 为真。前端自己写 {@code boundBy === 'AUTO_SIMILAR'} 的话，
 * 哪天多一档需要人工确认的绑定方式（例如按语义相似自动绑），
 * 前端<b>不报错</b>，表现是那一档的推测绑定被当成已确认放行 ——
 * 而「绑错到一个<b>存在</b>的字段」是闸 B ① 唯一抓不到的那一类
 * （字段存在 → ① 过；有值 → ③ 过；格式合法 → R13–R30 过），
 * 它会一路走到委托方手里。
 *
 * <h3>🔴 {@code rendererVisible = false} 的行<b>不给</b> {@code fieldKey}</h3>
 * 见 {@link QlzgTemplateAutoMapper} 里那段注释：认不出来的占位符在渲染器眼里
 * 根本不存在，给它绑上字段会让面板显示「已绑定」，而纸上照旧印着原文 ——
 * 那是比「未绑定」更坏的状态，因为它<b>看起来是好的</b>。
 * 这类行要给的是 {@code diagnostics} 与 {@code suggestion}。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 模板占位符映射面板行 VO")
@Data
public class QlzgTemplateSuggestionVO {

    @Schema(description = "占位符原文，含花括号与语法符号。🔴 它就是保存映射时要传回来的那个键，"
            + "传名字（case_table）会一条都对不上", example = "{{#case_table}}")
    private String placeholder;

    @Schema(description = "语法符号：空 = 标量、? = 区块、# = 表格、@ = 图片、/ = 区块收尾",
            example = "#")
    private String sign;

    @Schema(description = "占位符名（不含花括号与符号）", example = "case_table")
    private String name;

    @Schema(description = "首次出现的位置", example = "正文第 12 段")
    private String location;

    @Schema(description = "出现次数。🔴 四十页里出现 3 次的字段，改一次绑定要生效 3 处，"
            + "面板上不显示这个数的话评估师会以为只改了一处", example = "3")
    private Integer occurrences;

    @Schema(description = "绑到的字段键，未映射时为空", example = "building_area")
    private String fieldKey;

    @Schema(description = "怎么绑上的：MANUAL / STRUCTURAL / AUTO_KEY / AUTO_LABEL / AUTO_SIMILAR，"
            + "未映射时为空", example = "AUTO_LABEL")
    private String boundBy;

    @Schema(description = "绑定方式的中文说法（拼装字段）", example = "中文名同名")
    private String boundByDescription;

    @Schema(description = "是否已确认。🔴 仅 AUTO_SIMILAR 那一档会是 false", example = "true")
    private Boolean confirmed;

    @Schema(description = "这一行【需要】人工点一次确认才算数。由后端按枚举判，前端不要自己比 boundBy",
            example = "false")
    private Boolean needsConfirmation;

    @Schema(description = "备选字段键，按相似度升序、最多 3 个。🔴 未映射的行也给，理由见类注释")
    private List<String> candidates;

    @Schema(description = "未映射的原因。🔴 §11.17.3 第 ② 条：未映射不禁止发布，但必须写一句为什么",
            example = "本模板不含此节")
    private String unmappedReason;

    @Schema(description = "poi-tl 认不认得这个占位符。🔴 false 就是它会原样印在报告上",
            example = "true")
    private Boolean rendererVisible;

    @Schema(description = "认不出来时的原因清单", example = "[\"名字里有连字符\"]")
    private List<String> diagnostics;

    @Schema(description = "建议改成的写法（含花括号），改不了时为空。🔴 平台【不代改】docx，"
            + "这一句只是给评估师照着改的提示", example = "{{building_area}}")
    private String suggestion;

    public static QlzgTemplateSuggestionVO of(QlzgTemplateAutoMapper.Suggestion item) {
        if (item == null) {
            return null;
        }
        QlzgTemplateSuggestionVO vo = new QlzgTemplateSuggestionVO();
        vo.setPlaceholder(item.placeholder());
        vo.setSign(item.sign());
        vo.setName(item.name());
        vo.setLocation(item.location());
        vo.setOccurrences(item.occurrences());
        vo.setFieldKey(item.fieldKey());
        QlzgMappingBoundByEnum boundBy = item.boundBy();
        vo.setBoundBy(boundBy == null ? null : boundBy.getBoundBy());
        vo.setBoundByDescription(boundBy == null ? null : boundBy.getDescription());
        vo.setConfirmed(item.confirmed());
        vo.setNeedsConfirmation(boundBy != null && boundBy.needsConfirmation());
        vo.setCandidates(item.candidates());
        vo.setUnmappedReason(item.unmappedReason());
        vo.setRendererVisible(item.rendererVisible());
        vo.setDiagnostics(item.diagnostics());
        vo.setSuggestion(item.suggestion());
        return vo;
    }

    public static List<QlzgTemplateSuggestionVO> ofList(List<QlzgTemplateAutoMapper.Suggestion> items) {
        if (items == null) {
            return List.of();
        }
        List<QlzgTemplateSuggestionVO> list = new ArrayList<>(items.size());
        for (QlzgTemplateAutoMapper.Suggestion item : items) {
            list.add(of(item));
        }
        return list;
    }

}
