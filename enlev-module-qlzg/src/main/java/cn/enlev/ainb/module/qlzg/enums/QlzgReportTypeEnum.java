package cn.enlev.ainb.module.qlzg.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 交付物类型：{@code qlzg_report.report_type}
 *
 * <h3>🔴 一次评估出<b>两份</b> Word，不是一份</h3>
 * 《房地产估价规范》要求技术报告与结果报告分开：结果报告是给委托方看的两页纸
 * （估价结果、假设与限制条件、签章页），技术报告是给评审会看的四十页
 * （含全部测算过程与案例对比）。
 * 🔴 所以一个项目下会有两行 {@code qlzg_report}，各绑一个
 * {@code qlzg_template_version} —— 这也是 §11.17.4 说
 * 「MVP 交付 2 份平台公共模板：住宅抵押估价<b>技术报告</b>、<b>结果报告</b>」的原因。
 *
 * <h3>🔴 {@link #CALC_SHEET} 走的是另一条渲染路径，<b>不用 docx 模板</b></h3>
 * 计算成果表是 Excel（fastexcel + Java 注解模型，§11.11.1），
 * 因为它<b>必须是可编辑的真公式</b>（{@code =案例表!C5}）——
 * 评估师要改一个假设然后看整张表重算，模板化做不到这件事。
 * 🔴 所以「Excel 模板设计器」在 §11.17.10 的负面清单里，不是漏做。
 * I3-e 已经交付了 {@code QlzgCalcSheetExporter}，本档只是把它挂到报告行上，
 * 让 {@code qlzg_report.excel_file_id} 有一个归属。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum QlzgReportTypeEnum {

    /**
     * 技术报告。四十页，含全部测算过程、案例对比、附件
     */
    TECHNICAL("TECHNICAL", "技术报告"),

    /**
     * 结果报告。两页纸，给委托方
     */
    RESULT("RESULT", "结果报告"),

    /**
     * 测算成果表（Excel）。🔴 见类注释，不走 docx 模板
     */
    CALC_SHEET("CALC_SHEET", "测算成果表"),
    ;

    private final String type;
    private final String description;

    public static QlzgReportTypeEnum of(String type) {
        for (QlzgReportTypeEnum item : values()) {
            if (item.type.equals(type)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 是不是走 poi-tl + docx 模板的那两档
     *
     * <p>🔴 判据写成「不是 CALC_SHEET」而不是「是 TECHNICAL 或 RESULT」：
     * 将来加一档（比如「英文版报告」）时，前一种写法会把它默认送进
     * Word 渲染路径（它大概率是对的，新交付物多半也是 Word），
     * 后一种写法会让它<b>两条路径都不走</b> —— 报告建出来了、
     * 状态也能定稿，而 {@code word_file_id} 与 {@code excel_file_id} 双双为 NULL，
     * 导出按钮点下去什么都不发生。
     */
    public boolean rendersFromDocxTemplate() {
        return this != CALC_SHEET;
    }

}
