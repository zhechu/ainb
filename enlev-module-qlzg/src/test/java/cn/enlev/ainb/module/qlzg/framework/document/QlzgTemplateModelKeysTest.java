package cn.enlev.ainb.module.qlzg.framework.document;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgTemplateModelKeys} 的行为钉
 *
 * <h3>🔴 这个类此前<b>零测试覆盖</b>，而它有三个生产消费方</h3>
 * {@code QlzgPlatformTemplateFactory#placeholder}（生成模板字节时取符号）、
 * {@code QlzgTemplateGateB#checkStructuralSign} 与 {@code #describeStructural}（判 WRONG_SIGN）、
 * {@code QlzgTemplateDesignServiceImpl:1194}（给评估师拼「建议改成的写法」）。
 * 三处都读 {@link QlzgTemplateModelKeys#requiredSignOf}，而它此前没有任何断言看着。
 *
 * <h3>🔴 符号写错的失效形状：闸 B 全绿、渲染炸</h3>
 * 生成模板的那一侧与检查模板的那一侧读的是<b>同一张表</b>，
 * 所以「表键的符号不是 {@code #}」这个状态在两边<b>一起错</b> ——
 * {@code WRONG_SIGN} 只在「模板里的符号与 {@code requiredSignOf} 不一致」时才报，
 * 两边一致就放行。放行之后 poi-tl 拿到的是「一张表格的数据配一个文本占位符」，
 * 抛的是 {@code RenderException}（裹着 {@code ClassCastException}），
 * <b>不经过</b> {@code ValidErrorHandler} —— 换 handler 既抓不到也压不住，
 * 而报错指向渲染器、不指向键名。
 * 于是 {@link TableSigns} 那一条循环断言不是形式检查，它是全仓唯一能抓住这件事的地方。
 *
 * @author 走进新时代
 */
class QlzgTemplateModelKeysTest {

    @Nested
    @DisplayName("🔴 表格键的符号必须是 # —— 两边一起错时闸 B 抓不到")
    class TableSigns {

        @Test
        @DisplayName("每一个表键都要求 #，而 # 让扫描器把它认成表格")
        void everyTableKeyRequiresTheHashSign() {
            for (String key : QlzgTemplateModelKeys.TABLE_KEYS) {
                assertEquals("#", QlzgTemplateModelKeys.requiredSignOf(key),
                        key + " 的符号不对：闸 B 的 WRONG_SIGN 与模板生成侧读的是同一张表，"
                                + "两边一起错就全绿，而 poi-tl 会在渲染时抛 RenderException");
                // 🔴 符号不是给人看的，是给 QlzgPlaceholder#isTable 判的：
                //    QlzgSampleRenderModel:126 靠它决定「渲一张表」还是「渲一句样例文本」，
                //    所以符号错了连【预览】都不会出表 —— 评估师看到的是一句「样例xxx」
                assertTrue(new QlzgPlaceholder("{{#" + key + "}}", "#", key,
                        "正文第 1 段", true, List.of(), null).isTable(),
                        key + " 必须被认成表格");
            }
        }

        @Test
        @DisplayName("词表外的名字返回 null 而不是 # —— 否则每个普通字段都会被判 WRONG_SIGN")
        void anUnknownNameHasNoRequiredSign() {
            assertNull(QlzgTemplateModelKeys.requiredSignOf("total_price"));
            assertNull(QlzgTemplateModelKeys.requiredSignOf("inner_area"));
            assertNull(QlzgTemplateModelKeys.requiredSignOf(null));
            // 🔴 checkStructuralSign 的第一句就是「required == null 则早退」，
            //    所以这一条钉的是「普通字段占位符压根不参与符号检查」这个边界。
            //    返回 null 的名字同时也【不在】structuralNames() 里，
            //    于是闸 B ② 会按 UNKNOWN_FIELD 去查它 —— 两件事由同一个 Map 决定
        }
    }

    @Nested
    @DisplayName("🔴 键名是冻住的：已发布的模板字节里逐字写着它们")
    class NamesAreFrozen {

        @Test
        @DisplayName("14 个表键的名字逐字钉住")
        void theTableKeyNamesAreFrozen() {
            assertEquals(Set.of(
                            // 两个来自 V5 §11.17.2
                            "case_table", "calc_table",
                            // 12 个来自参照件里实际存在的表
                            "case_main_table", "factor_compare_table",
                            "benchmark_price_table", "weighted_price_table",
                            "method_applicability_table", "subject_result_table",
                            "appraiser_sign_table", "building_physical_table",
                            "land_physical_table", "house_register_table",
                            "equity_table", "location_desc_table"),
                    // 🔴 Set.copyOf 顺带钉住「没有重名」：TABLE_KEYS 里写两遍同一个键
                    //    会在这里抛 IllegalArgumentException，而不是静默生成一份重复的表
                    Set.copyOf(QlzgTemplateModelKeys.TABLE_KEYS),
                    "🔴 改名不是重构，是一次数据迁移：qlzg_template_version 的字节里"
                            + "逐字写着 {{#旧名字}}，而版本行【不可变】——"
                            + "改完之后那些已发布的版本既不会重新过闸、也不会重新渲染，"
                            + "纸上就原样印出 {{#旧名字}}。要改名必须同时发一版新模板");
        }
    }

    /**
     * <h3>🔴 报告级标量：一个名字只能有<b>一个</b>来源</h3>
     * 失效形状（纠正 31 实测出来的，不是推出来的）：{@code QlzgReportRenderModel#putText}
     * <b>先</b>查标量、查到就返回，而 {@code build} 收的是 {@code scan.distinct()}
     * （poi-tl 把同名占位符的<b>所有</b>出现一起替换）——
     * 于是给一个<b>已经声明为 {@code field_key}</b> 的名字再开一个标量，
     * 后果不是「封面多一处取值」，而是那个字段的<b>输入框静默失效</b>：
     * 评估师照旧填得进去、字段行照旧存下来、复核照旧全绿，
     * 而纸上（封面与正文两处）印的都是平台自己取的那一个值。
     * {@link ReportScalars} 那三条钉的就是「这条线不许被跨过」。
     */
    @Nested
    @DisplayName("🔴 报告级标量：撞上字段名就毁掉那个输入框")
    class ReportScalars {

        @Test
        @DisplayName("四个标量的名字与顺序逐字钉住 —— 顺序就是封面从上到下的行序")
        void theScalarNamesAndTheirOrderAreFrozen() {
            assertEquals(List.of("org_name", "report_no", "report_title", "appraiser_names"),
                    QlzgTemplateModelKeys.REPORT_SCALARS,
                    "🔴 用 List 比、不用 Set 比：这张清单的顺序<b>就是</b>封面的排版，"
                            + "改它等于改封面（org_name 在页眉、不在封面，所以它排第一只是词表序）");
        }

        @Test
        @DisplayName("标量是结构件、符号是空串 —— 所以闸 B 不为它要求字段绑定")
        void aScalarIsStructuralAndCarriesTheTextSign() {
            for (String key : QlzgTemplateModelKeys.REPORT_SCALARS) {
                assertTrue(QlzgTemplateModelKeys.isStructural(key), key + " 必须在结构件词表里");
                assertEquals(QlzgPlaceholder.SIGN_TEXT, QlzgTemplateModelKeys.requiredSignOf(key),
                        key + " 是标量，符号必须是空串（{{" + key + "}}）");
            }
            // 🔴 isStructural 那一半是承重的：QlzgTemplateGateB#checkForward:174 见到结构件
            //    就只查符号、【不查映射】，所以标量压根不需要出现在 field_mapping 里 ——
            //    值由成文引擎从 qlzg_report / 机构行 / 项目行 / 估价师行上直接取
        }

        @Test
        @DisplayName("🔴 封面那两行【复用字段名】的，刻意不在标量清单里")
        void theTwoCoverRowsThatReuseAFieldNameAreNotScalars() {
            // 纠正 31：委托人用 S01 声明的 client_name、出具日期用 S13 声明的 report_date。
            // 收益是「结构上不可能分叉」：一个名字一个值，封面与正文由同一次替换产出；
            // 代价是评估师要自己填那两格（本仓没有「报告字段从项目行预填」这个机制）
            for (String fieldName : List.of("client_name", "report_date")) {
                assertFalse(QlzgTemplateModelKeys.REPORT_SCALARS.contains(fieldName),
                        fieldName + " 一旦进标量清单，它那个字段的输入框就静默失效了");
                assertFalse(QlzgTemplateModelKeys.isStructural(fieldName),
                        fieldName + " 必须留在「普通字段」那一侧：isStructural 为真时闸 B "
                                + "只查符号不查映射，于是「绑了字段却不渲染」这件事连闸都过不去");
            }
        }
    }

}
