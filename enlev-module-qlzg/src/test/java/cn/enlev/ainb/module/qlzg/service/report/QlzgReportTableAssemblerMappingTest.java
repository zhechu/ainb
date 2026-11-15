package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectAttrsProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 交接文档 §6.4 那份「行标签 → 取值」映射<b>唯一</b>的机器化守卫（§6.8 第 1 条）
 *
 * <h3>🔴 为什么只能在【映射的键】这一侧比，不能比产物表格的第一列</h3>
 * {@code QlzgReportTableBuilder#labelTable} 自己就是遍历
 * {@link QlzgReportTableColumns#fixedRowLabelsOf} 再去 map 里查值的 ——
 * 所以「产物表格的第一列 == 词表」这条断言是<b>恒真</b>的：
 * 词表怎么改，产物跟着怎么改，两边永远自洽（与变异 G 同一条纪律：
 * 期望值从被检的那份数据算出来的断言，对那份数据本身不可证）。
 * <p>真正会漂的是<b>装配器写出来的那些键</b>。抄错一个标签的失效形状是
 * 「纸上多一行 {@code 【缺值】}」：模板发布成功、闸 B 全绿、Word 照排、
 * R55 之前没有任何一处报错，而客户翻到那一行看见的是一个空格子。
 *
 * <h3>🔴 为什么夹具可以是【全空】的</h3>
 * 七个映射方法对 {@code Ctx} 是纯的：每一行都无条件 {@code put}，
 * 取不到值时给 {@code ""}（Builder 再把它印成 {@code 【缺值】}）。
 * 所以本测只需要「键集」，不需要任何一个真实业务值 ——
 * 一份带真值的夹具反而会把「值算错了」与「键抄错了」两件事混在一条红里。
 * <p>唯一的例外是 {@code caseMainValuesOfOne}：它在<b>案例行不存在时返回空 map</b>
 * （刻意不给 22 个空串，见它的注释），所以 {@link #ctx()} 必须在 {@code caseById}
 * 里放一个 {@code QlzgCaseDO}。那一支空 map 的形状由降级测
 * {@code QlzgReportTableAssemblerDegradationTest} 管。
 *
 * <h3>🔴 第二个例外：「值类型守卫」那一组钉的是【值】</h3>
 * 它与「产权人读哪个键」那条同源 —— 都是「这一格的<b>来源</b>对不对」，
 * 而键集断言对它是<b>聋的</b>：守卫写错时 13 个键一个不少、只是其中两格恒为 {@code ""}。
 * 所以那一组自带一份带真值的夹具（{@link #input}），
 * 与其余用例的全空夹具<b>互不干扰</b>（各自建各自的 {@code Ctx}）。
 *
 * <h3>🔴 本测【不】需要 Mockito</h3>
 * 七个方法里只有 {@code attr()} 会碰协作者（{@code attrsProcessor.renderValueText}），
 * 而 {@link QlzgSubjectAttrsProcessor} 是个没有任何 {@code @Resource} 的纯组件，
 * 直接 {@code new} 一个塞进去（照 {@code QlzgLocalBridgeContractTest:82} 的先例）。
 * 另外 7 个 {@code @Resource} 字段<b>刻意留 null</b>：哪天有一个映射方法开始读库，
 * 这里会 NPE —— 那是<b>想要的</b>信号（「这份映射不再能脱离数据库验证了」），
 * 比给它配一个 mock、然后 mock 返回 null 让测试继续绿要好。
 *
 * @author 走进新时代
 * @see QlzgReportTableColumns#fixedRowLabelsOf(String) 词表那一侧
 */
class QlzgReportTableAssemblerMappingTest {

    private static final Long TENANT_ID = 1L;
    private static final Long CASE_ID = 101L;

    /** {@code qlzg_case_source.id}。🔴 与 {@link #CASE_ID} 是两个编号空间，别复用同一个字面量 */
    private static final Long SOURCE_ID = 501L;

    /**
     * 装配器映射的 7 张标签表 —— 🔴 词表里 {@code fixedRowLabelsOf} 非空的<b>8</b> 张减去
     * {@code weighted_price_table}（那一张的三行由 compose 从冻结快照产，不经装配器）。
     * 逐字列出而不是遍历 {@code TABLE_KEYS} 现算，理由见 {@link #theSevenMappedTablesAreExactlyThose}。
     */
    private static final List<String> MAPPED_TABLES = List.of(
            QlzgTemplateModelKeys.TABLE_CASE_MAIN,
            QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
            QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL,
            QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL,
            QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER,
            QlzgTemplateModelKeys.TABLE_EQUITY,
            QlzgTemplateModelKeys.TABLE_LOCATION_DESC);

    /** 7 张表的行标签总数：22 + 13 + 23 + 7 + 12 + 9 + 11 */
    private static final int MAPPED_LABEL_COUNT = 97;

    /**
     * 值类型守卫那一组的期望值 —— 🔴 一律<b>手算</b>，不从被测代码取（风险表 #31）
     *
     * <p>三个数逐字取自参照件 {@code C:\tmp\xlsx_dump.txt} 的住宅比较法 sheet：
     * {@code 1355453.68} 元 ÷ 10000 = {@code 135.55} 万元；
     * {@code 1355453.68 − 500000.00 − 12345.67 = 843108.01} 元 = {@code 84.31} 万元。
     * 🔴 先在【元】上减完、再各自换算一次 —— 先换算再减会得 {@code 84.32}，
     * 那 100 元的差正是 {@code subjectResultValues} javadoc 里记的那笔账。
     */
    private static final String MARKET_VALUE_WAN = "135.55";
    private static final String MORTGAGE_VALUE_WAN = "84.31";
    private static final String ROW_MARKET_VALUE = "市场价值(万元)";
    private static final String ROW_MORTGAGE_VALUE = "抵押价值(万元)";

    private final QlzgReportTableAssembler assembler = new QlzgReportTableAssembler();

    QlzgReportTableAssemblerMappingTest() {
        ReflectionTestUtils.setField(assembler, "attrsProcessor", new QlzgSubjectAttrsProcessor());
    }

    // ================================================================ 七张表逐个比

    @Test
    @DisplayName("🔴 可比实例主要情况表：22 行的标签一个都没抄错")
    void caseMainMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_CASE_MAIN,
                assembler.caseMainValuesOfOne(ctx(), comparisonCase()));
    }

    @Test
    @DisplayName("🔴 估价对象基本状况及评估结果表：13 行的标签一个都没抄错")
    void subjectResultMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
                assembler.subjectResultValues(ctx(), emptyInput()));
    }

    @Test
    @DisplayName("🔴 建筑物实物状况表：23 行的标签一个都没抄错")
    void buildingPhysicalMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_BUILDING_PHYSICAL,
                assembler.buildingPhysicalValues(ctx()));
    }

    @Test
    @DisplayName("🔴 土地实物状况表：7 行的标签一个都没抄错")
    void landPhysicalMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_LAND_PHYSICAL,
                assembler.landPhysicalValues(ctx()));
    }

    @Test
    @DisplayName("🔴 房屋登记状况表：12 行的标签一个都没抄错")
    void houseRegisterMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_HOUSE_REGISTER,
                assembler.houseRegisterValues(ctx()));
    }

    @Test
    @DisplayName("🔴 权益状况表：9 行的标签一个都没抄错")
    void equityMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_EQUITY, assembler.equityValues(ctx()));
    }

    @Test
    @DisplayName("🔴 区位状况描述表：11 行的标签一个都没抄错")
    void locationDescMappingCoversEveryRowLabel() {
        assertMapping(QlzgTemplateModelKeys.TABLE_LOCATION_DESC,
                assembler.locationDescValues(ctx()));
    }

    // ================================================================ 同一个事实的两处落点

    @Test
    @DisplayName("🔴 S10 的「产权人」与房屋登记表的「权利人」读同一个键，两张表不可能分叉")
    void theOwnerCellOfBothTablesReadsTheSameAttrKey() {
        QlzgReportTableAssembler.Ctx ctx = ctxWithAttrs(Map.of("right_holder", "虚构权利人"));

        String inResultTable = assembler.subjectResultValues(ctx, emptyInput()).get("产权人");
        String inRegisterTable = assembler.houseRegisterValues(ctx).get("权利人");

        assertEquals("虚构权利人", inResultTable,
                "S10 一览表的产权人本该读 attrs.right_holder");
        assertEquals(inRegisterTable, inResultTable,
                "两张表的这一格必须是同一个事实（都读 attrs.right_holder）。"
                        + "🔴 它【不是】委托人：参照件里委托人是银行、权利人是业主，"
                        + "把委托人印在产权人那一格是一份会说谎的报告，而它照样能定稿");
    }

    // ================================================================ 值类型守卫

    /*
     * 🔴 这一组钉的是【值】，不是键集 —— 与本文件其余用例的分工不同。
     *
     * 理由：value_type 那一串码在本仓有【三份】拷贝（前端 VALUE_TYPE_OPTIONS /
     * 项目行的 @Schema(example=) / 结果确定行的 @Schema(example=)），
     * 【没有任何一处机器守卫】。写错一份的失效形状不是异常，是「每一份真报告的
     * 两个金额格恒印 【缺值】，而 value_missing_count 数的是模型键的个数、
     * 不数表格单元格 ⇒ finalize 照样成功、复核照样全绿」。本仓真栽过一次（2026-11-10 修）。
     *
     * 🔴 跨仓那一份守卫刻意【不】加在这里：它要读 ../ainb-ui-admin-vue3 的源码，
     * 只检出后端仓时会恒红，而一个恒红的守卫会被下一个人直接删掉（风险表 #35）。
     * 前端仓已有 contractSync.spec.ts 那套「只检出前端仓时 skip 并打一行说明」的先例，
     * 要加就加在那一侧。
     */

    @Test
    @DisplayName("🔴 值类型是码 MARKET_VALUE 时两个金额格印的是数，不是 【缺值】")
    void theValueTypeGuardComparesTheCodeNotTheChineseLabel() {
        Map<String, String> values = assembler.subjectResultValues(
                ctxWithPriorityClaims(), input("MARKET_VALUE", null));

        assertEquals(MARKET_VALUE_WAN, values.get(ROW_MARKET_VALUE),
                "库里 qlzg_project.value_type 的存量全是【码】。守卫若比中文「市场价值」，"
                        + "这一格恒为空 ⇒ 纸上恒印 【缺值】，而 value_missing_count 不数表格单元格、"
                        + "finalize 照样成功 —— 银行拿到的报告上它唯一要看的两个数是空的");
        assertEquals(MORTGAGE_VALUE_WAN, values.get(ROW_MORTGAGE_VALUE),
                "市场价值那一格被守卫掐掉时它跟着为空（三个数任一为空就返回 null，"
                        + "绝不把空的当 0 —— 0 读作「查过了，没有优先受偿款」）");
    }

    @Test
    @DisplayName("🔴 值类型是清算价值时，纸上印 【缺值】 而不是把清算价值当市场价值")
    void aNonMarketValueTypePrintsTheMissingMarkOnPaper() {
        String[][] paper = paperOf(input("LIQUIDATION_VALUE", null));

        assertEquals(QlzgReportRenderModel.MARK_MISSING, cellOf(paper, ROW_MARKET_VALUE),
                "行标签是写死的、值类型是评估师可改的：把清算价值印在「市场价值(万元)」那一行，"
                        + "数字对得上账、标签说的是另一件事");
        assertEquals(QlzgReportRenderModel.MARK_MISSING, cellOf(paper, ROW_MORTGAGE_VALUE),
                "抵押价值的算式以市场价值为被减项，守卫掐掉它则这一行也如实印缺值");
    }

    @Test
    @DisplayName("值类型留空时照常印数 —— 那一格是 clearable 的，留空不等于「不是市场价值」")
    void aBlankValueTypeStillPrintsTheNumber() {
        for (String blank : new String[]{null, "", "   "}) {
            Map<String, String> values = assembler.subjectResultValues(
                    ctxWithPriorityClaims(), input(blank, null));

            assertEquals(MARKET_VALUE_WAN, values.get(ROW_MARKET_VALUE),
                    "value_type = [" + blank + "] 时被守卫掐掉了。留空是合法状态"
                            + "（下拉框 clearable、存进去的是 null），掐掉它等于"
                            + "「评估师没填值类型」这一份报告的两个金额格全空");
        }
    }

    @Test
    @DisplayName("🔴 结果确定行的值类型压过项目行 —— 那个数【自己的】声明才算数")
    void theResultRowValueTypeWinsOverTheProjectRow() {
        assertEquals(QlzgReportRenderModel.MARK_MISSING,
                cellOf(paperOf(input("MARKET_VALUE", "LIQUIDATION_VALUE")), ROW_MARKET_VALUE),
                "项目上登记的是市场价值、结果确定时改成了清算价值 ⇒ finalValue 是清算价值。"
                        + "只读项目行会把它印在「市场价值(万元)」那一行");
        assertEquals(MARKET_VALUE_WAN,
                assembler.subjectResultValues(ctxWithPriorityClaims(),
                        input("LIQUIDATION_VALUE", "MARKET_VALUE")).get(ROW_MARKET_VALUE),
                "反方向同理：结果确定行才是 finalValue 自己的声明");
    }

    // ================================================================ 「信息来源」那一格

    /*
     * 🔴 这一组钉的也是【值】，而它守的是一条曾让「用了人工录入案例的报告永远定不了稿」的恒红：
     *
     * {@code QlzgCaseServiceImpl#resolveSourceId} 对 {@code source_type = MANUAL} 强制
     * {@code source_id = NULL}（挂数据源等于伪造出处），而本表的「信息来源」原先<b>只有</b>
     * 「{@code source_id} → {@code qlzg_case_source.source_name}」这一条取值路径，
     * 拿不到就给空串 ⇒ Builder 印 【缺值】 ⇒ {@code mark_missing_count} 恒 ≥ 选用案例数
     * ⇒ R55（BLOCK）恒红。§1.4 把手动录入做成一等公民、种子脚本 40 的案例全是 MANUAL，
     * 所以这条恒红命中的是<b>本产品的主路径</b>，而它全程 200、无异常、无日志。
     *
     * 🔴 期望值一律<b>字面量</b>，不从 {@code MANUAL_SOURCE_TEXT} 与
     * {@code QlzgEvidenceKindEnum#getDescription} 拼（风险表 #31：同源就不可证）。
     * 两处任一漂了，这一组红 —— 那正是想要的信号：措辞与 R47 的披露文本是同一事实的两份拷贝。
     */

    @Test
    @DisplayName("🔴 人工录入的案例（source_id 恒为 NULL）信息来源印佐证类型，纸上不是 【缺值】")
    void aManualCasePrintsItsEvidenceKindAsTheInformationSource() {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setSourceType("MANUAL");
        row.setEvidenceKind("AGENT_CERT");

        Map<String, String> values = assembler.caseMainValuesOfOne(
                ctx(Map.of(), Map.of(CASE_ID, row), Map.of()), comparisonCase());

        assertEquals("人工搜集（中介证明）", values.get("信息来源"),
                "🔴 MANUAL 的 source_id 是【必须】为 NULL 的（CASE_SOURCE_TYPE_MISMATCH），"
                        + "所以这一格只能从佐证类型来。参照件 tech.txt 这一行印的是「中介处调查」");
        // 🔴 走 Builder 再断一次：装配器给空串时纸上印的是 【缺值】，
        //    只断言装配器那一侧会漏掉「值给了、Builder 又把它当空处理」这半边。
        //    这张表不是两列竖表（labelTable 会拒），走它自己的 caseMainTable
        assertEquals("人工搜集（中介证明）",
                cellOf(QlzgReportTableBuilder.caseMainTable(List.of(values)), "信息来源"),
                "装配器给了值而纸上仍是标记 ⇒ Builder 那一侧把它当空处理了");
    }

    @Test
    @DisplayName("🔴 挂了数据源的案例照旧读数据源名 —— 兜底那一支不许抢掉它")
    void aCaseWithASourceStillPrintsTheSourceName() {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setSourceType("API");
        row.setSourceId(SOURCE_ID);
        row.setEvidenceKind("SCREENSHOT");

        assertEquals("虚构数据源名称",
                assembler.caseMainValuesOfOne(
                        ctx(Map.of(), Map.of(CASE_ID, row), Map.of(SOURCE_ID, "虚构数据源名称")),
                        comparisonCase()).get("信息来源"),
                "有数据源时那一格是数据源的署名文本（走闸 G-10，不走 R47）。"
                        + "兜底把它抢掉等于替一份报告改了署名");
    }

    @Test
    @DisplayName("佐证类型认不出来时原样回显，不抹平成一句通用的「人工搜集」")
    void anUnknownEvidenceKindIsEchoedNotSwallowed() {
        QlzgCaseDO row = new QlzgCaseDO();
        row.setSourceType("MANUAL");
        row.setEvidenceKind("SOMETHING_NEW");

        assertEquals("人工搜集（SOMETHING_NEW）",
                assembler.caseMainValuesOfOne(
                        ctx(Map.of(), Map.of(CASE_ID, row), Map.of()), comparisonCase()).get("信息来源"),
                "与 QlzgCaseDisclosureBuilder#evidenceKindText 同一条处置：回显一个陌生代码"
                        + "至少能看出「枚举与库里的数据漂了」，那是该修的信号");
    }

    @Test
    @DisplayName("佐证类型留空时只印前缀，不印一个空括号")
    void aBlankEvidenceKindPrintsThePrefixAlone() {
        for (String blank : new String[]{null, "", "   "}) {
            QlzgCaseDO row = new QlzgCaseDO();
            row.setSourceType("MANUAL");
            row.setEvidenceKind(blank);

            assertEquals("人工搜集",
                    assembler.caseMainValuesOfOne(
                            ctx(Map.of(), Map.of(CASE_ID, row), Map.of()),
                            comparisonCase()).get("信息来源"),
                    "evidence_kind = [" + blank + "] 时印「人工搜集（）」读起来像模板坏了");
        }
    }

    // ================================================================ 词表那一侧的对照

    @Test
    @DisplayName("🔴 词表里「行标签固定」的 8 张表，装配器映射其中 7 张（第 8 张是求取评估价格表）")
    void theSevenMappedTablesAreExactlyThose() {
        List<String> labelDriven = new ArrayList<>();
        for (String tableKey : QlzgTemplateModelKeys.TABLE_KEYS) {
            if (!QlzgReportTableColumns.fixedRowLabelsOf(tableKey).isEmpty()) {
                labelDriven.add(tableKey);
            }
        }
        assertEquals(8, labelDriven.size(),
                "词表里「行标签固定」的表数变了。QlzgReportTableColumnsTest 的 8/6 二分计数"
                        + "会跟着红 —— 两边都要回去看，别只改这一条断言");

        // 🔴 差集【逐字点名】而不是只比个数：词表里多出一张标签驱动的新表而装配器没跟上时，
        //    那张表在纸上【压根不出现】（compose 不给键，ClearHandler 把占位符清成空白），
        //    而个数断言只会说「8 != 7」，看不出漏的是哪一张
        Set<String> notMapped = new LinkedHashSet<>(labelDriven);
        notMapped.removeAll(MAPPED_TABLES);
        assertEquals(Set.of(QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE), notMapped,
                "求取评估价格表的 3 行由 compose 从冻结快照的 steps 产，不经装配器；"
                        + "这个差集里出现别的表键，说明词表加了标签驱动的表而装配器没有对应的映射方法");

        Set<String> unknown = new LinkedHashSet<>(MAPPED_TABLES);
        unknown.removeAll(labelDriven);
        assertTrue(unknown.isEmpty(),
                "本测点名的表键在词表里不是标签驱动的：" + unknown);
    }

    @Test
    @DisplayName("⚠️ 比对不空转：7 张表共 97 个行标签，每张都非空")
    void theVocabularySideIsNotEmpty() {
        int total = 0;
        for (String tableKey : MAPPED_TABLES) {
            List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(tableKey);
            assertFalse(labels.isEmpty(), tableKey + " 在词表里没有行标签 —— "
                    + "那样 assertMapping 会在【空 vs 空】上恒绿");
            assertEquals(labels.size(), Set.copyOf(labels).size(),
                    tableKey + " 的词表里有重复的行标签");
            total += labels.size();
        }
        assertEquals(MAPPED_LABEL_COUNT, total,
                "行标签总数变了。这个字面量是「§6.4 那份映射有多大」的规模锚："
                        + "加减一行标签都要回交接文档 §6.4 对一遍参照件，不是随手改这个数");
    }

    // ================================================================ 夹具与断言助手

    /**
     * 🔴 两侧都比，且<b>点名</b>差集
     *
     * <p>只比「⊇」的话，装配器多算一个<b>没有任何行会用到</b>的取值看不出来 ——
     * 那一格是死代码，而它的存在会让人以为纸上某一行是从它来的。
     * 只比个数更不行：改对一个、抄错另一个，个数不变。
     */
    private static void assertMapping(String tableKey, Map<String, String> valuesByLabel) {
        List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(tableKey);
        Set<String> expected = new LinkedHashSet<>(labels);
        Set<String> actual = valuesByLabel.keySet();

        Set<String> missing = new LinkedHashSet<>(expected);
        missing.removeAll(actual);
        Set<String> extra = new LinkedHashSet<>(actual);
        extra.removeAll(expected);

        assertTrue(missing.isEmpty() && extra.isEmpty(),
                tableKey + " 的映射与词表漂开了（" + labels.size() + " 行）。\n"
                        + "  词表有、映射没给（纸上会印 【缺值】）：" + missing + "\n"
                        + "  映射给了、词表没有（永远印不出来，是死代码）：" + extra);
        assertEquals(expected.size(), actual.size(), tableKey + " 的映射行数");
    }

    /**
     * 全空的 {@code Ctx}：七个映射方法对它都是纯的，键集与值无关
     *
     * <p>🔴 {@code caseById} 里那一个 {@link QlzgCaseDO} 是<b>必需的</b>：
     * {@code caseMainValuesOfOne} 在案例行不存在时返回空 map（刻意不给 22 个空串）。
     */
    private static QlzgReportTableAssembler.Ctx ctx() {
        return ctxWithAttrs(Map.of());
    }

    /**
     * 只有 {@code attrs} 不同的 {@code Ctx}
     *
     * <p>🔴 构造参数只在 {@link #ctx(Map, Map, Map)} 里写<b>一遍</b>：{@code Ctx} 加或减一个组件时，
     * 两份参数清单会各自漂一次，而其中一份漂了的表现是编译错（响的），
     * 另一份是「测试悄悄不再覆盖那个组件」
     */
    private static QlzgReportTableAssembler.Ctx ctxWithAttrs(Map<String, Object> attrs) {
        return ctx(attrs, Map.of(CASE_ID, new QlzgCaseDO()), Map.of());
    }

    /** 案例行与数据源名都可指定的 {@code Ctx} —— 「信息来源」那一组用它 */
    private static QlzgReportTableAssembler.Ctx ctx(Map<String, Object> attrs,
                                                    Map<Long, QlzgCaseDO> caseById,
                                                    Map<Long, String> sourceNames) {
        return new QlzgReportTableAssembler.Ctx(
                TENANT_ID,
                null,
                attrs,
                Map.of(),
                caseById,
                sourceNames,
                Map.of(),
                List.of(),
                Map.of());
    }

    private static QlzgReportTableAssembler.ComparisonCase comparisonCase() {
        return new QlzgReportTableAssembler.ComparisonCase(
                CASE_ID, 1, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private static QlzgReportTableAssembler.Input emptyInput() {
        return new QlzgReportTableAssembler.Input(null, null, List.of(), null, null);
    }

    /** 抵押价值算式的两个减项（脚本 45 加的两个 SUBJECT_ATTR 键，🔴 存【元】不存万元） */
    private static QlzgReportTableAssembler.Ctx ctxWithPriorityClaims() {
        return ctxWithAttrs(Map.of(
                "mortgage_secured_claim_amount", new BigDecimal("500000.00"),
                "other_priority_claim_amount", new BigDecimal("12345.67")));
    }

    /**
     * 🔴 两个值类型都是<b>字面量</b>，刻意不 import 被测的那个常量 ——
     * 否则常量写错时两边一起错、这一组恒绿（风险表 #31：期望值与被检数据同源就不可证）
     *
     * @param projectValueType {@code qlzg_project.value_type}
     * @param resultValueType  {@code qlzg_calc_result.value_type}，可为 {@code null}
     *                         （结果确定页那个下拉框是 {@code clearable} 的）
     */
    private static QlzgReportTableAssembler.Input input(String projectValueType,
                                                        String resultValueType) {
        QlzgProjectDO project = new QlzgProjectDO();
        project.setValueType(projectValueType);

        QlzgCalcResultRespVO calcResult = new QlzgCalcResultRespVO();
        calcResult.setValueType(resultValueType);
        calcResult.setFinalValue(new BigDecimal("1355453.68"));

        return new QlzgReportTableAssembler.Input(null, project, List.of(), null, calcResult);
    }

    /**
     * 走一遍 {@code labelTable}，拿到<b>纸上的</b>那一格
     *
     * <p>装配器给的是 {@code ""}，Builder 才把它换成 {@code 【缺值】}。
     * 只断言 {@code ""} 的话，这一组钉的是「装配器没给值」，
     * 而失效形状是「客户翻到那一行看见一个标记」—— 后半截也得有人看着。
     */
    private String[][] paperOf(QlzgReportTableAssembler.Input input) {
        return QlzgReportTableBuilder.labelTable(QlzgTemplateModelKeys.TABLE_SUBJECT_RESULT,
                assembler.subjectResultValues(ctxWithPriorityClaims(), input));
    }

    private static String cellOf(String[][] paper, String rowLabel) {
        for (String[] row : paper) {
            if (rowLabel.equals(row[0])) {
                return row[1];
            }
        }
        throw new AssertionError("纸上没有这一行：" + rowLabel);
    }
}
