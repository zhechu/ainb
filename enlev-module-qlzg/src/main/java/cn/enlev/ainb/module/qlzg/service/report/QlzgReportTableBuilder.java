package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.enums.QlzgReportFieldKindEnum;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code QlzgTemplateModelKeys.TABLE_KEYS} 那 <b>14</b> 张结构件表格的<b>纯</b>构造器：
 * 一行数据 → 一格字串
 *
 * <h3>🔴 本类不读库，是刻意的</h3>
 * 「读哪些表、按什么口径读」与「怎么把读到的东西排成一张表」是两件事，
 * 而前者每加一个来源就要改一次。把它们分开之后：
 * ① 本类可以纯单测（不需要 H2、不需要 Mockito），
 * ② 取值口径漂移时坏的是 {@code QlzgReportComposeServiceImpl} 那一段，
 * 而列集 / 格式化 / 对齐这三件事<b>不会</b>跟着一起可疑。
 * 🔴 反过来的写法（构造器自己去查 {@code qlzg_case_match}）在本仓已经栽过一次：
 * {@code QlzgCalcSheetExporter} 的第一版把「取冻结口径」写在写单元格的方法里，
 * 于是「案例被改过一次之后这张表上单价 = 价 / 面积 不再成立」这个缺陷
 * 要在<b>两个</b>方法里各查一遍才看得见。
 *
 * <h3>🔴 表头与行标签一律来自 {@link QlzgReportTableColumns}，本类不再写一份</h3>
 * 那份常量同时被 {@code QlzgSampleRenderModel}（预览与闸 B ③）读，
 * 两边共用一份才能兑现「预览看到的列数就是导出的列数」。
 * 🔴 于是本类<b>每一个</b>构造器的第一句都是 {@code columnsOf(tableKey, caseCount)}，
 * 列集在这里只出现一次分派点 —— 手写 {@code List.of("项目","内容")} 的话，
 * 词表改了列名而这里没改，预览与成品就会分岔，而两边都渲染成功、闸 B 全绿。
 *
 * <h3>🔴 数字的格式化：分两种，判据是「这一格有没有 {@code param_schema} 项」</h3>
 * <ul>
 * <li><b>案例与测算的数字</b>（面积、单价、总价）由<b>本类</b>格式化 ——
 *     它们是 DO 上的 {@code BigDecimal} 列，没有对应的 schema 项，
 *     于是走 {@link QlzgReportValueFormatter#formatNumber} 的 kind 默认值
 *     （AREA 两位、AMOUNT 两位），与正文里「建筑面积（㎡）」同一个默认，两边不分岔。</li>
 * <li><b>标的描述表的值</b>（{@code land_physical_table} 那六张）由 <b>compose service</b>
 *     格式化之后以字符串交进来 —— 它们来自 {@code qlzg_subject.attrs}，
 *     而 attrs 的每一项在 {@code param_schema} 里都有 {@code type} 与 {@code scale}，
 *     只有 compose 那一侧拿得到那个 item。本类<b>不格式化第二遍</b>：
 *     两遍格式化的差别会出现在<b>第 3 位小数</b>上，
 *     而 R07（大写小写一致性）比的是取整之后的大写，抓不到它。</li>
 * </ul>
 *
 * <h3>🔴 空格子印什么：分两种，判据是「这一格本来就该有值吗」</h3>
 * 该有值而没有 → {@code 【缺值】}（{@link QlzgReportRenderModel#MARK_MISSING}），
 * 因为空单元格在纸面上<b>看不出</b>是「这一项没有值」还是「这一项的值就是空」，
 * 而一张印着 {@code 【缺值】} 的表是一份会被退回来改的报告，
 * 一张留白的表是一份会被签掉的报告。
 * <p>本来就<b>不该</b>有值 → 空串。本类里有三处：
 * ① 分组小标题行除第 0 格以外全部留空；
 * ② 类别合计行的「取值」列留空（一个类别的取值没有意义）；
 * ③ 签名表的「签名」列留空（手签，签章功能在 I30）。
 * 🔴 这三处<b>绝不能</b>印 {@code 【缺值】}：R55 数的是渲染后正文里出现标记的处数，
 * 而这三处每一份报告都会命中，等于给每份报告钉一条谁都修不好的 BLOCK。
 *
 * @author 走进新时代
 */
public final class QlzgReportTableBuilder {

    /**
     * 空格子里印什么。🔴 复用标量那一个记号，理由见 {@link QlzgReportRenderModel#MARK_MISSING}：
     * 空单元格在纸面上<b>看不出</b>是「这一项没有值」还是「这一项的值就是空」，
     * 而一张印着 {@code 【缺值】} 的表是一份会被退回来改的报告，
     * 一张留白的表是一份会被签掉的报告
     */
    private static final String CELL_MISSING = QlzgReportRenderModel.MARK_MISSING;

    private QlzgReportTableBuilder() {
    }

    /**
     * 案例对比表的一行
     *
     * @param caseId            案例编号，即 {@code qlzg_case.id}
     * @param address           坐落
     * @param transactionDate   成交日期
     * @param buildingArea      建筑面积，<b>冻结口径</b>里那一个
     * @param unitPrice         成交单价，<b>冻结口径</b>里那一个
     * @param adjustedUnitPrice 修正后单价，取自引擎 {@code output_snapshot.steps[]}
     *                          里 {@code code = "case_<案例编号>"} 那一步的 {@code output}
     */
    public record CaseRow(Long caseId, String address, LocalDate transactionDate,
                          BigDecimal buildingArea, BigDecimal unitPrice,
                          BigDecimal adjustedUnitPrice) {
    }

    /**
     * 测算过程表的一行 = 引擎的一步
     *
     * @param methodName  测算方法名（{@code QlzgValuationMethodEnum} 的中文描述）
     * @param label       这一步的标签，取 {@code steps[].label}
     * @param output      这一步的输出，取 {@code steps[].output}
     * @param formulaText 这一步的算式，取 {@code steps[].formula_text}
     */
    public record CalcRow(String methodName, String label, String output, String formulaText) {
    }

    /**
     * 案例对比表。返回 {@code String[][]}，第 0 行是表头
     *
     * <p>🔴 {@code rows} 为空时返回<b>只有表头</b>的一张表，而不是 {@code null}：
     * 「这一份报告没有终选案例」是一个<b>业务事实</b>，它该被印出来
     * （评估师看到一张空表会去做终选）；
     * 而「成文引擎没能组装出这张表」是另一件事，由
     * {@link QlzgReportRenderModel} 记进 {@code missing} 并<b>不给这个键</b>。
     * 两条路径分开，才不会出现「一张空表被当成引擎坏了」或反过来。
     */
    public static String[][] caseTable(List<CaseRow> rows) {
        List<String> columns = QlzgReportTableColumns.CASE_COLUMNS;
        String[][] grid = newGrid(columns, rows == null ? 0 : rows.size());
        if (rows == null) {
            return grid;
        }
        for (int i = 0; i < rows.size(); i++) {
            CaseRow row = rows.get(i);
            String[] cells = grid[i + 1];
            cells[0] = row.caseId() == null ? CELL_MISSING : String.valueOf(row.caseId());
            cells[1] = text(row.address());
            cells[2] = date(row.transactionDate());
            cells[3] = number(row.buildingArea(), QlzgReportFieldKindEnum.AREA);
            cells[4] = number(row.unitPrice(), QlzgReportFieldKindEnum.AMOUNT);
            cells[5] = number(row.adjustedUnitPrice(), QlzgReportFieldKindEnum.AMOUNT);
        }
        return grid;
    }

    /**
     * 测算过程表。返回 {@code String[][]}，第 0 行是表头
     *
     * <p>🔴 {@code methodName} 在每一行上重复印，<b>不</b>做「同方法只在第一行印」的合并：
     * Word 的表格跨页时会把行拆开，合并过的单元格在第二页上是一个空的方法名，
     * 而读到那一页的人（评审会上一页一页翻）看不出这几行属于哪个方法。
     */
    public static String[][] calcTable(List<CalcRow> rows) {
        List<String> columns = QlzgReportTableColumns.CALC_COLUMNS;
        String[][] grid = newGrid(columns, rows == null ? 0 : rows.size());
        if (rows == null) {
            return grid;
        }
        for (int i = 0; i < rows.size(); i++) {
            CalcRow row = rows.get(i);
            String[] cells = grid[i + 1];
            cells[0] = text(row.methodName());
            cells[1] = text(row.label());
            cells[2] = text(row.output());
            cells[3] = text(row.formulaText());
        }
        return grid;
    }

    // ================================================================ 两列竖表（6 张）

    /**
     * 六张<b>两列竖表</b>的通用构造器：{@code 项目 | <某某状况>}，一行一个属性
     *
     * <p>覆盖 {@code subject_result_table} / {@code building_physical_table} /
     * {@code land_physical_table} / {@code house_register_table} /
     * {@code equity_table} / {@code location_desc_table}。六张表的<b>形状完全相同</b>、
     * 只有行标签集不同，所以只写这一份 —— 行标签由 {@code tableKey} 从
     * {@link QlzgReportTableColumns#fixedRowLabelsOf} 取，
     * 于是「哪张表印哪几行」仍然只有词表那<b>一个</b>来源。
     *
     * <p>🔴 {@code valuesByLabel} 的<b>键是行标签本身</b>（中文），不是 {@code attrs} 的键名。
     * 「哪个 attrs 键喂哪一行」由 compose service 决定，本类不知道 ——
     * 本类是纯的，不读库、也不认 {@code param_schema}。
     * <p>🔴 键写错的失效形状是<b>响的</b>，这是选它作契约的理由：那一格印 {@code 【缺值】}，
     * 纸上看得见，而 R55（{@code report.markMissingCount == 0}，BLOCK）会在复核时拦下。
     * 换成「按位置传一个 22 元素的列表」的话，词表调一次行序就会让<b>整张表错位</b>，
     * 而每一格都填着看起来合理的值，没有任何一处报错。
     * <p>⚠️ 所以<b>不需要</b>再为「compose 读的每一个 attrs 键都在脚本 44 里声明过」
     * 另加一条 Java 守卫（那是设计方案里悬着的一个未决项）：键漏声明的表现就是这一格
     * {@code 【缺值】}，R55 已经管着。🔴 但前提是 <b>R55 的扫描必须覆盖表格单元格文本</b>，
     * 不只是段落 —— 阶段 5 实现 R55 时这一条是硬要求。
     *
     * @param tableKey      {@code QlzgTemplateModelKeys.TABLE_*} 之一，且必须是<b>两列</b>的
     * @param valuesByLabel 行标签 → <b>已格式化</b>的值（理由见类注释）；缺键或空值印 {@code 【缺值】}
     * @throws IllegalArgumentException {@code tableKey} 不是两列竖表。这是<b>编码错误</b>
     *                                  而不是数据问题：六张两列表之外的那些要么列数随案例数变、
     *                                  要么行由数据决定，走的是各自的构造器
     */
    public static String[][] labelTable(String tableKey, Map<String, String> valuesByLabel) {
        List<String> columns = QlzgReportTableColumns.columnsOf(tableKey, 0);
        if (columns == null || columns.size() != 2) {
            throw new IllegalArgumentException("不是两列竖表：" + tableKey);
        }
        List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(tableKey);
        String[][] grid = newGrid(columns, labels.size());
        for (int i = 0; i < labels.size(); i++) {
            String label = labels.get(i);
            grid[i + 1][0] = label;
            grid[i + 1][1] = lookup(valuesByLabel, label);
        }
        return grid;
    }

    // ================================================================ 案例对比（转置）

    /**
     * 可比实例主要情况表：{@code 项目 | 实例A | 实例B | 实例C}，22 行
     *
     * <p>🔴 与 {@link #caseTable} 方向<b>相反</b>：那张是一案例一行，这张是一属性一行 ——
     * 参照件要的是「三个实例的每一项属性<b>并排比</b>」，评估师据此判断实例可不可比
     * （{@code tech.txt:524-552}）。两张表<b>都要</b>，不是二选一。
     *
     * <p>🔴 参照件那张是 <b>24</b> 行、本仓 <b>22</b> 行：少的两行是「可比实例位置图」与
     * 「可比实例外观」，它们在参照件里装的是<b>照片</b>，而本类的契约是 {@code String[][]}
     * （纯文本），塞不进去。留着它们的后果是纸上永久多两行空格子，
     * 而客户读到空格子的第一反应是「这份报告没做完」。
     *
     * @param perCaseValues 一个案例一个 map，键是行标签；🔴 <b>列表顺序就是案例顺序</b>
     *                      （{@code qlzg_case_match.sort} 升序），列名 实例A/B/C 由它派生。
     *                      空列表给出「项目」一列、22 行全空的表，不是 {@code null}
     */
    public static String[][] caseMainTable(List<Map<String, String>> perCaseValues) {
        int caseCount = perCaseValues == null ? 0 : perCaseValues.size();
        List<String> columns = QlzgReportTableColumns.columnsOf(
                QlzgTemplateModelKeys.TABLE_CASE_MAIN, caseCount);
        List<String> labels = QlzgReportTableColumns.CASE_MAIN_ROWS;
        String[][] grid = newGrid(columns, labels.size());
        for (int i = 0; i < labels.size(); i++) {
            String label = labels.get(i);
            grid[i + 1][0] = label;
            for (int c = 0; c < caseCount; c++) {
                grid[i + 1][c + 1] = lookup(perCaseValues.get(c), label);
            }
        }
        return grid;
    }

    // ================================================================ 因素级修正（A 的主要交付物）

    /**
     * 一个因素在<b>一个案例</b>（或估价对象自身）上的两格：取值与系数
     *
     * @param value       这一格的可比值，例如「临主干道」「正南」「2010」—— <b>已格式化</b>的字符串
     * @param coefficient 100 制的系数，例如 {@code "102"}。🔴 存的是 102 不是 1.02：
     *                    参照件与测算表都是 100 制（{@code xlsx_dump.txt} 的 G50:G64），
     *                    而类别合计 {@code C_k = Σc_f − (n_k − 1) × 100} 也是 100 制的算式
     */
    public record FactorCell(String value, String coefficient) {
    }

    /**
     * 因素比较表的一行 = 一个因素项
     *
     * @param label       因素名，例如「临街状况」
     * @param caseCells   逐案的两格，<b>顺序即案例顺序</b>
     * @param subjectCell 估价对象自身那一列的两格
     */
    public record FactorRow(String label, List<FactorCell> caseCells, FactorCell subjectCell) {
    }

    /**
     * 一个<b>分组</b>（{@code QlzgFactorGroupEnum} 的 9 个之一）及其下的因素行
     *
     * @param label 分组名，例如「位置状况」。🔴 只有当同一个类别下有<b>多于一个</b>分组时
     *              它才会被印成一行小标题，见 {@link #factorCompareTable}
     */
    public record FactorGroup(String label, List<FactorRow> rows) {
    }

    /**
     * 一个<b>类别</b>（= 一步 {@code adj_*} 修正）及其下的分组与合计
     *
     * @param label        类别名。🔴 取 {@code MarketComparisonMethod.chainLabelOf(adjKey)}，
     *                     <b>不要另写一份</b>：合计行印的是 {@code label + "合计"}，
     *                     而真表的行名要与测算过程表、比准价格表共用同一个来源
     * @param caseTotals   每个案例的类别合计（100 制，例如 {@code "103"}），顺序即案例顺序
     * @param subjectTotal 估价对象自身的类别合计
     */
    public record FactorCategory(String label, List<FactorGroup> groups,
                                 List<String> caseTotals, String subjectTotal) {
    }

    /**
     * 可比因素比较及修正表：{@code 因素 | (取值,系数)×n案例 | 对象取值 | 对象系数}，
     * 3 个案例时 <b>9</b> 列
     *
     * <p>🔴 这一张是<b>因素级修正模型在纸上的主要交付物</b>。参照件把它拆成 <b>5 张小表</b>
     * （交易情况修正 / 市场状况调整 / 权益状况调整 / 区位状况调整 / 实物状况调整），
     * 本仓刻意合成<b>一张</b>：5 张意味着 5 个模型键、5 组列定义、
     * 5 次「预览列数 == 导出列数」的不变式维护，而内容是同一份
     * {@code qlzg_case_adjustment} 按 {@code factor_group} 分组。
     * <b>这是一处刻意偏离，阶段 6 对照参照件时不要当 BUG 去「修」。</b>
     *
     * <p>🔴 行的三级结构由本方法负责排：<b>分组小标题行</b>（第 0 格是分组名、其余全空）、
     * <b>因素行</b>、<b>类别合计行</b>（第 0 格是「区位修正合计」，取值列全空、系数列填合计）。
     * 真表典型行数是 <b>64</b> = 53 个因素 + 6 个分组标题 + 5 个类别合计。
     *
     * <p>🔴 「一个类别下只有一个分组时<b>不出</b>小标题行」这条规则由本方法执行，
     * 不交给调用方：交易情况 / 市场状况 / 权益状况三个类别各只有 1 个分组，
     * 出了小标题的话纸上会连着印三行几乎一样的字（类别名、分组名、因素名），
     * 读者分不清哪一行是哪一级。规则出自 {@code QlzgFactorGroupEnum} 的类注释。
     *
     * <p>⚠️ {@code QlzgSampleRenderModel} 给这张表的样例只有 <b>13</b> 行，
     * 所以预览能回答「9 列放不放得下」、<b>不能</b>回答「64 行跨页跨得好不好」。
     * 那是刻意的：行数计划应当由 {@code param_schema} 算出来，而真表也要用同一份计划，
     * 算两遍就是两份实现，漂开了没有任何一处报错。
     */
    public static String[][] factorCompareTable(List<FactorCategory> categories) {
        int caseCount = factorCaseCount(categories);
        List<String> columns = QlzgReportTableColumns.columnsOf(
                QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE, caseCount);
        List<String[]> body = new ArrayList<>();
        for (FactorCategory category : nullSafe(categories)) {
            List<FactorGroup> groups = nullSafe(category.groups());
            for (FactorGroup group : groups) {
                if (groups.size() > 1) {
                    body.add(titleRow(group.label(), columns.size()));
                }
                for (FactorRow row : nullSafe(group.rows())) {
                    body.add(factorRow(row, caseCount, columns.size()));
                }
            }
            body.add(categoryTotalRow(category, caseCount, columns.size()));
        }
        String[][] grid = newGrid(columns, body.size());
        for (int i = 0; i < body.size(); i++) {
            grid[i + 1] = body.get(i);
        }
        return grid;
    }

    // ================================================================ 求取比准价格

    /**
     * 求取比准价格表里一个案例的两格
     *
     * @param comparablePrice 实例可比价格（修正<b>前</b>），元/㎡
     * @param benchmarkPrice  比准价格（五步修正<b>后</b>），元/㎡
     */
    public record BenchmarkCaseRow(BigDecimal comparablePrice, BigDecimal benchmarkPrice) {
    }

    /**
     * 求取比准价格表中间的一行 = 一步修正
     *
     * @param label       这一步的名字，🔴 取<b>冻结快照</b>的 {@code steps[].label}
     *                    （也就是 {@code MarketComparisonMethod.chainLabelOf}），
     *                    与 {@code calc_table} 印的是同一批标签
     * @param caseResults 逐案的结果。🔴 是<b>文本</b> {@code "100/103"} 而不是数值
     *                    {@code 0.9709} —— 与参照件一致（{@code tech.txt:592}），
     *                    也顺带化解「快照里存的是 0.9709、纸上要写 103」这个双数字问题
     */
    public record BenchmarkStepRow(String label, List<String> caseResults) {
    }

    /**
     * 求取比准价格表：{@code 项目 | 实例A | 实例B | 实例C}，典型 <b>7</b> 行
     * （实例可比价格 + 5 步修正 + 比准价格）
     *
     * <p>🔴 首尾两行的标签取自 {@link QlzgReportTableColumns#BENCHMARK_FIRST_ROW} 与
     * {@link QlzgReportTableColumns#BENCHMARK_LAST_ROW}，中间那些行的标签由 {@code steps} 带来 ——
     * 所以这张表<b>不在</b> {@code fixedRowLabelsOf} 的清单里（它返回空），
     * 而 {@code QlzgSampleRenderModel} 的样例也从 CHAIN 派生同一批标签，两边同源。
     *
     * <p>🔴 它与 {@link #weightedPriceTable} <b>不是同一张表</b>：
     * 这张算的是<b>每个实例</b>修正后的单价，那张算的是三个实例<b>加权后</b>的标的单价。
     */
    public static String[][] benchmarkPriceTable(List<BenchmarkCaseRow> cases,
                                                 List<BenchmarkStepRow> steps) {
        List<BenchmarkCaseRow> caseRows = nullSafe(cases);
        List<BenchmarkStepRow> stepRows = nullSafe(steps);
        int caseCount = caseRows.size();
        List<String> columns = QlzgReportTableColumns.columnsOf(
                QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE, caseCount);
        String[][] grid = newGrid(columns, stepRows.size() + 2);
        // 🔴 +2 不是 +1：数据行是「首行 + 每个修正步一行 + 末行」，
        //    而 newGrid 的第 0 行是表头。写成 +1 的表现是【末行标签盖掉最后一个修正步】、
        //    而真正的最后一行整行空白 —— 一张 7 行的表读作 6 行有字 + 1 行空的
        int last = stepRows.size() + 2;
        grid[1][0] = QlzgReportTableColumns.BENCHMARK_FIRST_ROW;
        grid[last][0] = QlzgReportTableColumns.BENCHMARK_LAST_ROW;
        for (int c = 0; c < caseCount; c++) {
            BenchmarkCaseRow row = caseRows.get(c);
            grid[1][c + 1] = number(row.comparablePrice(), QlzgReportFieldKindEnum.AMOUNT);
            grid[last][c + 1] = number(row.benchmarkPrice(), QlzgReportFieldKindEnum.AMOUNT);
        }
        for (int s = 0; s < stepRows.size(); s++) {
            BenchmarkStepRow step = stepRows.get(s);
            String[] cells = grid[s + 2];
            cells[0] = text(step.label());
            List<String> results = nullSafe(step.caseResults());
            for (int c = 0; c < caseCount; c++) {
                cells[c + 1] = c < results.size() ? text(results.get(c)) : CELL_MISSING;
            }
        }
        return grid;
    }

    // ================================================================ 求取评估价格

    /**
     * 求取评估价格表里一个案例的两格
     *
     * @param benchmarkPrice 这个实例的比准价格，元/㎡
     * @param weight         权数，🔴 是<b>文本</b>（参照件写 {@code 1/3}）而不是小数 ——
     *                       印 {@code 0.333333} 的话读者要自己反推它是不是三分之一，
     *                       而权数取多少是要写进「权数取值说明」那一节交代理由的
     */
    public record WeightedCaseRow(BigDecimal benchmarkPrice, String weight) {
    }

    /**
     * 求取评估价格表：{@code 项目 | 实例A | 实例B | 实例C}，<b>3</b> 行
     *
     * <p>🔴 末行（估价对象评估单价）的值只写在<b>第一个</b>案例列、其余留空 ——
     * 参照件那一行是一个横跨三列的合并格（{@code tech.txt:630}），本仓不做合并，
     * 理由见 {@link QlzgReportTableColumns#WEIGHTED_PRICE_ROWS}。
     * {@code QlzgSampleRenderModel} 给的是同一个形状，所以预览与成品一致。
     *
     * @param subjectUnitPrice 加权后的标的单价（参照件是 9845 元/㎡）
     */
    public static String[][] weightedPriceTable(List<WeightedCaseRow> cases,
                                                BigDecimal subjectUnitPrice) {
        List<WeightedCaseRow> caseRows = nullSafe(cases);
        int caseCount = caseRows.size();
        List<String> columns = QlzgReportTableColumns.columnsOf(
                QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE, caseCount);
        List<String> labels = QlzgReportTableColumns.WEIGHTED_PRICE_ROWS;
        String[][] grid = newGrid(columns, labels.size());
        for (int i = 0; i < labels.size(); i++) {
            grid[i + 1][0] = labels.get(i);
        }
        for (int c = 0; c < caseCount; c++) {
            WeightedCaseRow row = caseRows.get(c);
            grid[1][c + 1] = number(row.benchmarkPrice(), QlzgReportFieldKindEnum.AMOUNT);
            grid[2][c + 1] = text(row.weight());
        }
        // 🔴 没有案例时这一格【放不下】：列只有「项目」一列。此时也确实没有加权结果可印
        //    （权数是对案例取的），所以留空比硬塞进第 0 格更如实
        if (caseCount > 0) {
            grid[3][1] = number(subjectUnitPrice, QlzgReportFieldKindEnum.AMOUNT);
        }
        return grid;
    }

    // ================================================================ 方法适用性

    /**
     * 估价方法适用性分析表的一行
     *
     * @param theoreticallyApplicable 理论上是否适用
     * @param objectivelyApplicable   客观上是否适用
     * @param reason                  选取 / 不选取的理由。🔴 <b>不适用的方法也要写理由</b>：
     *                                参照件里成本法与假设开发法两行的理由各写了 4-5 行字，
     *                                而《房地产估价规范》要求说明<b>选用与不选用</b>的理由 ——
     *                                只印选中的那一种，读者看不出「为什么不用收益法」
     * @param theoreticallyApplicable 🔴 是 {@code Boolean} 不是 {@code boolean}，因为
     *                                「库里那一格填了一个认不出来的字」是<b>真实形状</b>
     *                                （{@code method_applies_*} 是机构可填的报告字段，
     *                                {@code QlzgMethodApplicabilityEnum.of} 认不出来返回 {@code null}）。
     *                                用基本类型的话 {@code null} 会被拆箱成一次 NPE，
     *                                或者被调用方兜成 {@code false} ——
     *                                后者更坏：纸上印「不适用」，读作「评估师判过了、判的是不适用」，
     *                                而真相是<b>没人判过</b>。传 {@code null} 进来印 {@code 【缺值】}
     * @param objectivelyApplicable   同上
     */
    public record MethodApplicabilityRow(String methodName, Boolean theoreticallyApplicable,
                                         Boolean objectivelyApplicable, String reason) {
    }

    /**
     * 估价方法适用性分析表：{@code 估价方法 | 理论上是否适用 | 客观上是否适用 | 选取/不选取的理由}
     *
     * <p>🔴 四种方法<b>一律出一行</b>，包括「不适用」的那几种 —— 所以调用方
     * <b>不要</b>只把选中的方法传进来。
     */
    public static String[][] methodApplicabilityTable(List<MethodApplicabilityRow> rows) {
        List<String> columns = QlzgReportTableColumns.METHOD_APPLICABILITY_COLUMNS;
        List<MethodApplicabilityRow> methodRows = nullSafe(rows);
        String[][] grid = newGrid(columns, methodRows.size());
        for (int i = 0; i < methodRows.size(); i++) {
            MethodApplicabilityRow row = methodRows.get(i);
            String[] cells = grid[i + 1];
            cells[0] = text(row.methodName());
            cells[1] = applicable(row.theoreticallyApplicable());
            cells[2] = applicable(row.objectivelyApplicable());
            cells[3] = text(row.reason());
        }
        return grid;
    }

    // ================================================================ 签名

    /**
     * 估价师签名表的一行（数据来自 {@code qlzg_org_appraiser}）
     *
     * @param signDate 签名日期
     */
    public record AppraiserRow(String name, String registrationNo, LocalDate signDate) {
    }

    /**
     * 估价师签名表：{@code 姓名 | 注册号 | 签名 | 签名日期}
     *
     * <p>🔴 只出<b>表格与文字</b>。「签名」那一列一律留空：参照件里它就是空白的（手签），
     * 签名图走 {@code {{@sign_image}}}、公章走 {@code {{@seal_image}}}，签章功能在 I30，
     * 在此之前那些图片位被 {@code ClearHandler} 清空、预览与终稿一致。
     * <p>🔴 这一列<b>绝不能</b>印 {@code 【缺值】}：它是一份要拿笔签的表，
     * 印标记会让客户以为报告少了一样东西，而 R55 还会因此拦下每一份报告的定稿。
     */
    public static String[][] appraiserSignTable(List<AppraiserRow> rows) {
        List<String> columns = QlzgReportTableColumns.APPRAISER_SIGN_COLUMNS;
        List<AppraiserRow> signRows = nullSafe(rows);
        String[][] grid = newGrid(columns, signRows.size());
        for (int i = 0; i < signRows.size(); i++) {
            AppraiserRow row = signRows.get(i);
            String[] cells = grid[i + 1];
            cells[0] = text(row.name());
            cells[1] = text(row.registrationNo());
            cells[2] = "";
            cells[3] = date(row.signDate());
        }
        return grid;
    }

    // ================================================================ 私有助手

    /**
     * 案例数取<b>所有行里最多的那一个</b>，不是第一行的
     *
     * <p>🔴 取第一行的话，一个「某个案例少填了几项系数」的数据缺陷会让<b>整张表变窄</b>：
     * 列数按第一行算出来，后面那些多出来的案例值被 {@code newGrid} 截掉，
     * 而缺的那些格子印 {@code 【缺值】} —— 读者看到的是一张少了一列的表，
     * 排查方向会整个跑到「案例是不是只召回了两个」上去。
     * 取最大值则表宽稳定，缺陷如实显示成某一格的 {@code 【缺值】}。
     */
    private static int factorCaseCount(List<FactorCategory> categories) {
        int count = 0;
        for (FactorCategory category : nullSafe(categories)) {
            count = Math.max(count, nullSafe(category.caseTotals()).size());
            for (FactorGroup group : nullSafe(category.groups())) {
                for (FactorRow row : nullSafe(group.rows())) {
                    count = Math.max(count, nullSafe(row.caseCells()).size());
                }
            }
        }
        return count;
    }

    /** 分组小标题行：第 0 格是分组名，其余<b>留空</b>（不是 {@code 【缺值】}，见类注释） */
    private static String[] titleRow(String label, int width) {
        String[] cells = blankRow(width);
        cells[0] = text(label);
        return cells;
    }

    private static String[] factorRow(FactorRow row, int caseCount, int width) {
        String[] cells = blankRow(width);
        cells[0] = text(row.label());
        List<FactorCell> caseCells = nullSafe(row.caseCells());
        for (int c = 0; c < caseCount; c++) {
            FactorCell cell = c < caseCells.size() ? caseCells.get(c) : null;
            cells[1 + 2 * c] = cell == null ? CELL_MISSING : text(cell.value());
            cells[2 + 2 * c] = cell == null ? CELL_MISSING : text(cell.coefficient());
        }
        FactorCell subject = row.subjectCell();
        cells[1 + 2 * caseCount] = subject == null ? CELL_MISSING : text(subject.value());
        cells[2 + 2 * caseCount] = subject == null ? CELL_MISSING : text(subject.coefficient());
        return cells;
    }

    /**
     * 类别合计行：第 0 格是「区位修正合计」，每个案例的<b>系数</b>列填合计、
     * <b>取值</b>列留空
     *
     * <p>🔴 取值列留空是刻意的：一个类别的「取值」没有意义 ——
     * 它是一组因素系数的合计，不是一个可比属性。印任何字都会让读者去找那个值的出处，
     * 而它没有出处
     */
    private static String[] categoryTotalRow(FactorCategory category, int caseCount, int width) {
        String[] cells = blankRow(width);
        String label = category.label() == null || category.label().isBlank()
                ? CELL_MISSING : category.label() + "合计";
        cells[0] = label;
        List<String> totals = nullSafe(category.caseTotals());
        for (int c = 0; c < caseCount; c++) {
            cells[2 + 2 * c] = c < totals.size() ? text(totals.get(c)) : CELL_MISSING;
        }
        cells[2 + 2 * caseCount] = text(category.subjectTotal());
        return cells;
    }

    private static String[] blankRow(int width) {
        String[] cells = new String[Math.max(width, 0)];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = "";
        }
        return cells;
    }

    private static String lookup(Map<String, String> valuesByLabel, String label) {
        return valuesByLabel == null ? CELL_MISSING : text(valuesByLabel.get(label));
    }

    /** 🔴 「适用 / 不适用」的用词只在这里出现一次，别在调用方拼 */
    private static String applicable(Boolean value) {
        // 🔴 null 不是 false：库里那一格没填、或填了一个认不出来的字，
        //    印「不适用」等于替评估师下了一个他没下过的判断（见 MethodApplicabilityRow 的 @param）
        if (value == null) {
            return CELL_MISSING;
        }
        return value ? "适用" : "不适用";
    }

    private static <T> List<T> nullSafe(List<T> values) {
        return values == null ? List.of() : values;
    }

    /** 建一张「表头 + n 行空格子」的网格，格子一律预置成空串（不是 {@code null}） */
    private static String[][] newGrid(List<String> columns, int rowCount) {
        String[][] grid = new String[rowCount + 1][columns.size()];
        grid[0] = columns.toArray(new String[0]);
        for (int i = 1; i <= rowCount; i++) {
            for (int c = 0; c < columns.size(); c++) {
                grid[i][c] = "";
            }
        }
        return grid;
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? CELL_MISSING : value;
    }

    private static String date(LocalDate value) {
        String rendered = QlzgReportValueFormatter.formatDate(value);
        return rendered == null ? CELL_MISSING : rendered;
    }

    private static String number(BigDecimal value, QlzgReportFieldKindEnum kind) {
        // 🔴 item 传 null：表格里这几列没有对应的 param_schema 项
        //    （案例的面积与单价是【案例的】，不是标的的），
        //    于是小数位走 kind 的默认值 —— AREA 两位、AMOUNT 两位。
        //    这与正文里「建筑面积（㎡）」用的是同一个默认，两边不会分岔
        String rendered = QlzgReportValueFormatter.formatNumber(value, kind, null);
        return rendered == null ? CELL_MISSING : rendered;
    }

}
