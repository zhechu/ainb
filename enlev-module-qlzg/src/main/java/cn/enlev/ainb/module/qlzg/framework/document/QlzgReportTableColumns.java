package cn.enlev.ainb.module.qlzg.framework.document;

import java.util.List;

/**
 * 两张结构件表格的<b>列集</b> —— 样例渲染与正式渲染<b>共用的唯一来源</b>
 *
 * <h3>🔴 为什么要有这个类：它兑现的是一句写在别处的承诺</h3>
 * {@code QlzgSampleRenderModel#sampleTable} 的注释原本写着
 * 「I4-d 改列集时，这里的样例要跟着改，两边列数差太多就是缺陷」——
 * 那是一句<b>靠人记得</b>的约定，而它的失效方式是静默的：
 * 预览里那张表 6 列、放得下，评估师据此判断「这版式能用」并发布；
 * 导出时真表 9 列，右侧三列挤出页边距被 Word 截掉，
 * 而渲染、闸 B、出稿<b>三处都不报错</b>（poi-tl 只管把数据塞进表格，
 * 表格放不放得下是 Word 的排版结果，不在任何一道检查里）。
 * 把列集提到这里，两边读同一份常量，那句约定就不需要任何人记得了。
 *
 * <h3>🔴 列名里的单位是<b>写死</b>的，与 {@code QlzgReportValueFormatter} 的口径相反</h3>
 * 取值格式化那一条契约说「除 {@code %} 外单位由模板携带」，指的是
 * {@code param_schema} 驱动的<b>标量</b>字段：标签由 {@code QlzgPlatformTemplateFactory#labelOf}
 * 拼，单位就在那儿。表格<b>没有</b>标签这一层，列名就是它唯一的单位载体，
 * 所以这里连单位一起写死（{@code 建筑面积(㎡)}、{@code 成交单价(元/㎡)}）。
 * 🔴 两边不矛盾，判据是「这一格有没有配套的标签」：
 * 有标签的，单位归标签；没标签的，单位归列名。
 *
 * <h3>🔴 用 {@code List} 而不是 {@code String[]} 暴露</h3>
 * {@code public static final String[]} 是<b>可写的</b>（数组内容不受 final 保护），
 * 一个测试或一段初始化代码改掉 {@code CASE_COLUMNS[0]}，
 * 之后<b>全部</b>渲染与预览都跟着变，而没有任何一处报错。
 * {@code List.of} 是不可变的。调用方要数组时自己 {@code toArray}。
 *
 * @author 走进新时代
 */
public final class QlzgReportTableColumns {

    /**
     * 案例对比表 {@code {{#case_table}}} 的列
     *
     * <p>🔴 「修正后单价」取自<b>引擎冻结的</b> {@code output_snapshot.steps[]}
     * 里 {@code code = "case_<案例编号>"} 那一步的 {@code output}，
     * <b>不是</b>在这里重算一遍修正链 —— 重算就是市场比较法的第二份实现，
     * 而两份实现漂开的表现是「报告正文里的修正后单价与计算成果表 Excel 里的那一格
     * 差一位小数」，两边都好好的、谁也看不出矛盾（与
     * {@code QlzgCalcSheetExporter} 里「数值一律取冻结口径」是同一条纪律）。
     *
     * <p>🔴 案例编号就是 {@code qlzg_case.id}，与 {@code QlzgCaseMatchDO#caseId}
     * 的注释、{@code QlzgCalcSheetExporter} 的案例 sheet 同一个口径。
     * {@code qlzg_case} <b>没有</b>一个给人看的业务编号列，
     * 所以纸面上印的是主键 —— 那不好看，但它是唯一能让人回到案例行的东西。
     */
    public static final List<String> CASE_COLUMNS = List.of(
            "案例编号", "坐落", "成交日期", "建筑面积(㎡)", "成交单价(元/㎡)", "修正后单价(元/㎡)");

    /**
     * 测算过程表 {@code {{#calc_table}}} 的列
     *
     * <p>🔴 一行 = 引擎的一步（{@code output_snapshot.steps[]} 的一个元素）：
     * 「参数」取 {@code label}、「取值」取 {@code output}、「说明」取 {@code formula_text}。
     * 三个键都在冻结快照里，所以这张表<b>可以</b>在 30 年后重渲染出来 ——
     * 这正是 §11.17.8 要求 {@code section_schema_snapshot} 与 {@code file_id}
     * 一起归档的同一个理由。
     */
    public static final List<String> CALC_COLUMNS = List.of(
            "测算方法", "参数", "取值", "说明");

    private QlzgReportTableColumns() {
    }

}
