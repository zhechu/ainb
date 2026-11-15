package cn.enlev.ainb.module.qlzg.framework.document;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgReportTableColumns} 的形状钉
 *
 * <h3>🔴 这里守的是一条<b>静默</b>失效：列集缺了，预览与导出会给出<b>不同的形状</b></h3>
 * {@code QlzgSampleRenderModel#sampleTable} 对<b>不认识</b>的表名回落成一张 3 列的
 * {@code 项目|内容|备注} 通用表。那条退路本来是留给机构自己写的 {@code {{#我的表}}} 的
 * （闸 B 会报 {@code UNKNOWN_FIELD}，但预览发生在闸 B 之前，不能抛异常）。
 * 问题是<b>词表里的键也会落进同一条退路</b> —— 只要这里少给它一份列集。
 * 于是：预览里那张表 3 列、放得下，评估师据此发布模板；
 * 导出时真表 9 列，右侧挤出页边距被 Word 截掉，
 * 而渲染、闸 B、出稿<b>三处都不报错</b>。
 * <p>{@link Totality} 那一条循环断言是全仓唯一能抓住这件事的地方。
 *
 * <h3>🔴 为什么把行数与列数<b>逐字钉成字面量</b>，而不是「非空就行」</h3>
 * 这些数字是照参照件<b>逐格数出来的</b>（{@code tech.txt} / {@code result.txt}），
 * 而它们的失效方向都是<b>静默</b>的：
 * 少一行 → 纸上少一项，读者不知道少了；
 * 多一行 → 纸上永久多一行空格子，客户读到空格子的第一反应是「这份报告没做完」；
 * 少一列 → 表变窄，反而「放得下」，于是没人报。
 * 钉成字面量之后，任何人改这份清单都会在这里得到一句「数变了」，
 * 而不是让报告在三年后被评审问起。
 *
 * @author 走进新时代
 */
class QlzgReportTableColumnsTest {

    /** 预览用的案例数。参照件与 GB/T 50291 都是 3 个 */
    private static final int SAMPLE_CASES = 3;

    /**
     * 5 张「行由数据决定」的表：{@link QlzgReportTableColumns#fixedRowLabelsOf} 对它们
     * 必须返回<b>空</b>清单
     *
     * <p>🔴 这份清单是<b>反面</b>钉：给它们配上固定行标签不会报错，
     * 而样例模型会照着那份标签渲染，于是预览里印的是一套<b>假行</b>
     * （例如 {@code calc_table} 预览成 5 行、真表按引擎步数出 12 行）。
     * 预览与导出的<b>行数</b>就此分岔，而列数守卫抓不到它
     *
     * <p>🔴 原先这里还装着 {@code method_applicability_table}（合起来 6 张，注释写的是
     * 「行由数据决定」），那是<b>二分</b>措辞的残留。它<b>不是</b>数据驱动的 ——
     * 它的行集同样是词表，归错类的后果也不同，见 {@link #NEITHER_ROWS}
     */
    private static final Set<String> DATA_DRIVEN_ROWS = Set.of(
            QlzgTemplateModelKeys.TABLE_CASE,
            QlzgTemplateModelKeys.TABLE_CALC,
            QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE,
            QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE,
            QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN);

    /**
     * 第 14 张表 {@code method_applicability_table}：<b>两头都不是</b>
     *
     * <p>它的<b>行集是词表</b>（{@code METHOD_APPLICABILITY_ORDER}，四种方法一律出一行、
     * 与数据无关），但<b>格子不是</b>「一个标签对一个值」—— 一行要合四处来源
     * （方法名来自枚举、两个「是否适用」来自一个 {@code ENUM} 报告字段、
     * 理由来自另一个 {@code STRING} 报告字段），所以它走
     * {@code QlzgReportTableBuilder#methodApplicabilityTable} 而不是 {@code labelTable}，
     * {@code fixedRowLabelsOf} 对它<b>同样</b>返回空清单。
     *
     * <p>🔴 单独钉它的理由是<b>两种归错法的后果不一样</b>：
     * 归进「形状固定」会让 {@code labelTable} 拿到一份<b>两列</b>清单，而这张表是<b>四列</b>
     * —— {@code IllegalArgumentException("不是两列竖表")}，是<b>响的</b>；
     * 归进「行由数据决定」会让下一个人以为<b>没跑过的方法不用出行</b> ——
     * 而 GB/T 50291 要求不选用的方法也要说明理由，参照件的成本法与假设开发法各写了 4～5 行，
     * 那是<b>静默的</b>（预览与导出一起少两行，两张表各自看都完全正常）。
     * 一份清单里混着「错了会响」与「错了不响」两种表，下一个人只会记住响的那一种。
     */
    private static final Set<String> NEITHER_ROWS = Set.of(
            QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY);

    @Nested
    @DisplayName("🔴 全覆盖：TABLE_KEYS 的每一项都必须在这里有形状")
    class Totality {

        @Test
        @DisplayName("14 个表键每一个都有一份非空列集")
        void everyTableKeyHasAShape() {
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                List<String> columns = QlzgReportTableColumns.columnsOf(key, SAMPLE_CASES);
                assertNotNull(columns, key + " 没有列集：QlzgSampleRenderModel#sampleTable 会回落成"
                        + "一张 3 列的通用样例表，而真表可能是 9 列 —— 预览放得下、导出溢出，"
                        + "渲染/闸 B/出稿三处都不报错");
                assertFalse(columns.isEmpty(), key + " 的列集是空的");
            }
        }

        /**
         * 🔴 三分类不是措辞洁癖，两次变异证明「不交」与「不漏」是<b>两条互补</b>的断言：
         * <ul>
         * <li><b>M</b>：把 {@code method_applicability_table} 塞回 {@link #DATA_DRIVEN_ROWS}
         *     （= 退回二分）⇒ <b>只红本条</b>，报「同一张表被同时判成「行由数据决定」
         *     与「两头都不是」」。「不漏」那一条对它是<b>聋的</b> —— 表还在某一类里；</li>
         * <li><b>M2</b>：把 {@link #NEITHER_ROWS} 清空（= 把那一类整个忘掉）⇒
         *     <b>只红本条</b>，报「有表键三类都不在」。三条「不交」对它是<b>聋的</b> ——
         *     空集与谁都不交。</li>
         * </ul>
         * 🔴 两次的失效方向相反：M 是<b>同一张表两套后果</b>（见 {@link #NEITHER_ROWS} 的注释，
         * 一种会响、一种不响），M2 是<b>没人记下这张表的行从哪来</b>。
         * 删掉任何一组断言，另一种错法就静默通过。
         */
        @Test
        @DisplayName("14 个表键正好三分成「形状固定 8 / 行由数据决定 5 / 两头都不是 1」")
        void everyTableKeyFallsIntoExactlyOneOfTheThreeClasses() {
            List<String> labelDriven = new ArrayList<>();
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                if (!QlzgReportTableColumns.fixedRowLabelsOf(key).isEmpty()) {
                    labelDriven.add(key);
                }
            }
            assertEquals(8, labelDriven.size(),
                    "🔴 形状固定的表应该是 8 张：" + labelDriven);
            // 🔴 三份清单必须【两两不交、合起来正好是 TABLE_KEYS】，不留缝隙也不重叠
            disjoint(labelDriven, DATA_DRIVEN_ROWS, "形状固定", "行由数据决定");
            disjoint(labelDriven, NEITHER_ROWS, "形状固定", "两头都不是");
            disjoint(DATA_DRIVEN_ROWS, NEITHER_ROWS, "行由数据决定", "两头都不是");
            Set<String> all = new HashSet<>(QlzgTemplateModelKeys.TABLE_KEYS);
            all.removeAll(labelDriven);
            all.removeAll(DATA_DRIVEN_ROWS);
            all.removeAll(NEITHER_ROWS);
            assertTrue(all.isEmpty(), "有表键三类都不在：" + all
                    + " —— 它既拿不到固定行标签、也没有人记下它的行从哪来，"
                    + "样例模型于是照 3 列通用表渲染它");
        }

        private void disjoint(Collection<String> a, Collection<String> b, String nameA, String nameB) {
            Set<String> both = new HashSet<>(a);
            both.retainAll(b);
            assertTrue(both.isEmpty(),
                    "同一张表被同时判成「" + nameA + "」与「" + nameB + "」：" + both);
        }

        @Test
        @DisplayName("没有固定行标签的 6 张表一律返回空清单（5 张数据驱动 + 1 张两头都不是）")
        void tablesWithoutFixedRowLabelsReturnAnEmptyList() {
            for (String key : DATA_DRIVEN_ROWS) {
                assertEquals(List.of(), QlzgReportTableColumns.fixedRowLabelsOf(key),
                        key + " 的行由数据决定，给它配固定标签会让预览印出一套假行");
            }
            for (String key : NEITHER_ROWS) {
                assertEquals(List.of(), QlzgReportTableColumns.fixedRowLabelsOf(key),
                        key + " 的行集虽是词表、格子却不是一对一的（一行合四处来源），"
                                + "所以它走 methodApplicabilityTable 而不是 labelTable —— "
                                + "给它配固定标签会在 labelTable 那里抛「不是两列竖表」");
            }
        }

        @Test
        @DisplayName("词表外的名字返回 null（预览必须照常出图，不能抛异常）")
        void anUnknownTableNameHasNoShape() {
            assertNull(QlzgReportTableColumns.columnsOf("我的表", SAMPLE_CASES));
            assertNull(QlzgReportTableColumns.columnsOf("total_price", SAMPLE_CASES));
            assertNull(QlzgReportTableColumns.columnsOf(null, SAMPLE_CASES));
            assertEquals(List.of(), QlzgReportTableColumns.fixedRowLabelsOf("我的表"));
            assertEquals(List.of(), QlzgReportTableColumns.fixedRowLabelsOf(null));
            // 🔴 这里钉的是【不抛】这件事本身：机构可以在自己的 Word 里写一个平台不认识的
            //    {{#foo}}。那种模板过不了闸 B（第 ② 道报 UNKNOWN_FIELD、blocking），
            //    但预览发生在闸 B 之前 —— 抛异常的话评估师点「预览」看到的是一句栈，
            //    而不是「渲染出来长这样 + 一条待修清单」
        }
    }

    @Nested
    @DisplayName("🔴 列数逐字钉住 —— 少一列反而「放得下」，所以没人会报")
    class ColumnCounts {

        @Test
        @DisplayName("固定列的四张表")
        void fixedColumnTables() {
            assertEquals(List.of("案例编号", "坐落", "成交日期", "建筑面积(㎡)",
                            "成交单价(元/㎡)", "修正后单价(元/㎡)"),
                    QlzgReportTableColumns.columnsOf(QlzgTemplateModelKeys.TABLE_CASE, SAMPLE_CASES));
            assertEquals(List.of("测算方法", "参数", "取值", "说明"),
                    QlzgReportTableColumns.columnsOf(QlzgTemplateModelKeys.TABLE_CALC, SAMPLE_CASES));
            assertEquals(4, QlzgReportTableColumns.columnsOf(
                            QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY, SAMPLE_CASES).size());
            assertEquals(4, QlzgReportTableColumns.columnsOf(
                            QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN, SAMPLE_CASES).size());
        }

        @Test
        @DisplayName("六张两列竖表（摊平纵向合并的结果）")
        void twoColumnVerticalTables() {
            for (String key : List.of(
                    QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
                    QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL,
                    QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL,
                    QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER,
                    QlzgTemplateModelKeys.TABLE_EQUITY,
                    QlzgTemplateModelKeys.TABLE_LOCATION_DESC)) {
                assertEquals(2, QlzgReportTableColumns.columnsOf(key, SAMPLE_CASES).size(),
                        key + " 应该是两列竖表：参照件里的纵向合并被摊平了，"
                                + "而摊平成横向会溢出 A4 —— 溢出是本类存在要防的那件事");
                assertEquals("项目", QlzgReportTableColumns.columnsOf(key, SAMPLE_CASES).get(0),
                        key + " 的第一列必须是「项目」，与参照件一致");
            }
        }

        @Test
        @DisplayName("🔴 案例对比表的列数随案例数变：3 案例 = 4 列，因素比较表 = 9 列")
        void caseCompareTablesScaleWithTheCaseCount() {
            assertEquals(List.of("项目", "实例A", "实例B", "实例C"),
                    QlzgReportTableColumns.columnsOf(
                            QlzgTemplateModelKeys.TABLE_CASE_MAIN, SAMPLE_CASES));
            assertEquals(List.of("项目", "实例A", "实例B", "实例C"),
                    QlzgReportTableColumns.columnsOf(
                            QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE, SAMPLE_CASES));
            assertEquals(List.of("项目", "实例A", "实例B", "实例C"),
                    QlzgReportTableColumns.columnsOf(
                            QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE, SAMPLE_CASES));
            // 🔴 因素比较表是一案例【两】列（取值 + 系数），末尾再加估价对象自己两列：
            //    2×3 + 3 = 9。这个 9 是照 xlsx 的住宅比较法 sheet 定的，
            //    不是照参照件那 5 张残缺的小表定的
            assertEquals(9, QlzgReportTableColumns.factorCompareColumns(SAMPLE_CASES).size());
            assertEquals(List.of("因素",
                            "实例A取值", "实例A系数",
                            "实例B取值", "实例B系数",
                            "实例C取值", "实例C系数",
                            "估价对象取值", "估价对象系数"),
                    QlzgReportTableColumns.columnsOf(
                            QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE, SAMPLE_CASES));
            // 🔴 取值与系数【必须并排】：这张表是给评审看「凭什么这一项修正 2%」的，
            //    判据是两个实例的取值差与由此得出的系数，两者隔了 53 行就没人能对着看
        }

        @Test
        @DisplayName("🔴 0 个案例时列数是 1，不兜成 3")
        void zeroCasesGivesASingleColumnNotAFakeThree() {
            assertEquals(List.of("项目"),
                    QlzgReportTableColumns.caseCompareColumns(0));
            assertEquals(List.of("因素", "估价对象取值", "估价对象系数"),
                    QlzgReportTableColumns.factorCompareColumns(0));
            // 🔴 兜成 3 列的话，一张空表在预览里看起来是好的，
            //    而评估师不会去做终选 —— 与 QlzgReportTableBuilder
            //    「空数据给只有表头的表、不给 null」是同一条纪律
        }

        @Test
        @DisplayName("负数案例数不炸，与 0 同形")
        void aNegativeCaseCountBehavesLikeZero() {
            assertEquals(List.of("项目"), QlzgReportTableColumns.caseCompareColumns(-5));
            assertEquals(3, QlzgReportTableColumns.factorCompareColumns(-5).size());
        }
    }

    @Nested
    @DisplayName("🔴 行标签的数目是逐格数出来的，改一个就响")
    class RowLabelCounts {

        @Test
        @DisplayName("8 张形状固定的表，行数逐字钉住")
        void everyLabelDrivenTableHasItsExactRowCount() {
            assertRowCount(QlzgTemplateModelKeys.TABLE_CASE_MAIN, 22,
                    "参照件是 24 行，减去「可比实例位置图」与「可比实例外观」两行照片");
            assertRowCount(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL, 7, "tech.txt:59-78");
            assertRowCount(QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL, 23, "tech.txt:87-115");
            assertRowCount(QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER, 12, "逐字照《不动产权证书》");
            assertRowCount(QlzgTemplateModelKeys.TABLE_EQUITY, 9, "result.txt:323-336");
            assertRowCount(QlzgTemplateModelKeys.TABLE_LOCATION_DESC, 11, "tech.txt:165-203");
            assertRowCount(QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT, 13, "本仓设计，逐项有出处");
            assertRowCount(QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE, 3, "tech.txt:628-630");
        }

        private void assertRowCount(String key, int expected, String why) {
            assertEquals(expected, QlzgReportTableColumns.fixedRowLabelsOf(key).size(),
                    key + " 的行数变了（" + why + "）：少一行纸上就少一项、读者不知道少了；"
                            + "多一行纸上就永久多一个空格子，客户读到空格子会以为报告没做完");
        }

        @Test
        @DisplayName("🔴 任何一张表里都不许有重复的行标签")
        void noTableHasADuplicateRowLabel() {
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(key);
                Set<String> distinct = new HashSet<>(labels);
                assertEquals(labels.size(), distinct.size(),
                        key + " 有重复的行标签：" + labels
                                + " —— 重复会印出两行一模一样的格子，而两行的值可能还不一样");
            }
        }

        @Test
        @DisplayName("🔴 参照件那个「互斥选项并存」的缺陷没有被抄进来")
        void theReferenceDefectWasNotCopied() {
            // result.txt:327 与 :335-336 把「单独所有、共同共有、按份共有」三个【互斥】
            // 选项一起印了出来（模板占位符没择一），那正是新规则 R54 要抓的形状。
            // 我们的行标签里不许出现任何一组互斥选项的并集
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                for (String label : QlzgReportTableColumns.fixedRowLabelsOf(key)) {
                    assertFalse(label.contains("单独所有") && label.contains("共同共有"),
                            key + " 的行标签「" + label + "」把互斥选项并排印了：一格只印一个选项，"
                                    + "择一由字段值决定（R54 抓的就是参照件这个缺陷）");
                }
            }
        }

        @Test
        @DisplayName("行标签里没有空白项")
        void noBlankRowLabel() {
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                for (String label : QlzgReportTableColumns.fixedRowLabelsOf(key)) {
                    assertFalse(label == null || label.isBlank(), key + " 有空的行标签");
                }
            }
        }
    }

    @Nested
    @DisplayName("🔴 单位写在列名里 —— 与标量字段的契约【相反】，不要顺手「统一」")
    class UnitsRideOnColumnNames {

        @Test
        @DisplayName("面积与单价列自带单位，而表格没有标签层可放它")
        void unitsAreHardCodedInColumnNames() {
            assertTrue(QlzgReportTableColumns.CASE_COLUMNS.get(3).contains("㎡"),
                    "建筑面积那一列必须带 ㎡：QlzgReportValueFormatter 的「除 % 外单位由模板携带」"
                            + "说的是【标量】字段（标签由 labelOf 拼），表格没有标签这一层，"
                            + "列名是它唯一的单位载体");
            assertTrue(QlzgReportTableColumns.CASE_COLUMNS.get(4).contains("元/㎡"));
            assertTrue(QlzgReportTableColumns.CASE_MAIN_ROWS.contains("建筑面积(㎡)"));
            assertTrue(QlzgReportTableColumns.CASE_MAIN_ROWS.contains("成交单价(元/㎡)"));
            assertTrue(QlzgReportTableColumns.WEIGHTED_PRICE_ROWS.contains("比准价格(元/㎡)"));
            assertTrue(QlzgReportTableColumns.LAND_PHYSICAL_ROWS.contains("使用权面积(㎡)"));
            assertTrue(QlzgReportTableColumns.SUBJECT_RESULT_ROWS.contains("评估单价(元/㎡)"));
        }

        @Test
        @DisplayName("🔴 括号一律半角：同一份报告里只许有一种")
        void parenthesesAreHalfWidthEverywhere() {
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                for (String text : union(QlzgReportTableColumns.columnsOf(key, SAMPLE_CASES),
                        QlzgReportTableColumns.fixedRowLabelsOf(key))) {
                    assertFalse(text.contains("（") || text.contains("）"),
                            key + " 里出现了全角括号：「" + text + "」—— "
                                    + "参照件用全角，而既有列集已经定了半角，混用会在纸上看得出来");
                }
            }
        }

        private List<String> union(List<String> a, List<String> b) {
            List<String> all = new ArrayList<>(a);
            all.addAll(b);
            return all;
        }
    }

    @Nested
    @DisplayName("🔴 案例名与参照件、与脚本 42 的话术同一套称呼")
    class CaseLabels {

        @Test
        @DisplayName("实例A/B/C 而不是案例一/二/三")
        void labelsMatchTheReference() {
            assertEquals("实例A", QlzgReportTableColumns.caseLabel(0));
            assertEquals("实例B", QlzgReportTableColumns.caseLabel(1));
            assertEquals("实例C", QlzgReportTableColumns.caseLabel(2));
            // 🔴 tech.txt:556 那句「实例A、B、C均为正常交易，故不必修正。」用的就是这套称呼，
            //    脚本 42 的话术也照抄了它。表格与正文用两套称呼的后果是
            //    读者要在脑子里做映射，而那个映射不写在任何地方
        }

        @Test
        @DisplayName("26 个以内走字母，超出走数字，负数回落成「项目」")
        void beyondTwentySixItFallsBackToANumber() {
            assertEquals("实例Z", QlzgReportTableColumns.caseLabel(25));
            assertEquals("实例27", QlzgReportTableColumns.caseLabel(26));
            assertEquals("项目", QlzgReportTableColumns.caseLabel(-1));
            // 🔴 回落必须【可读】：抛异常或印出「实例[」都会让一张合法的宽表变成一次失败
        }
    }

}
