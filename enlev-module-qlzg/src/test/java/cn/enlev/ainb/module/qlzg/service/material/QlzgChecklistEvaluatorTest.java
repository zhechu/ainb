package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMaterialChecklistItem;
import cn.enlev.ainb.module.qlzg.service.material.QlzgChecklistEvaluator.Evaluation;
import cn.enlev.ainb.module.qlzg.service.material.QlzgChecklistEvaluator.MissingItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link QlzgChecklistEvaluator} 的单元测试
 *
 * <h3>🔴 不起 Spring、不连库</h3>
 * 与 {@code QlzgSubjectAttrsProcessorTest} 是同一条纪律，理由也写在被测类的注释里：
 * 缺件检测的每一处错都<b>不报错</b>，只是让 R17 判错 ——
 * 而 R17 的处置是「强制披露到假设和限制条件段」，
 * 判错的后果是评估师在一份<b>看起来齐备</b>的资料上出稿，
 * 少的那一份材料要等客户或复核人发现。
 * 要测这些边界就得拉一套 {@code BaseDbUnitTest} 的话，实际结果一定是「只测 happy path」。
 *
 * <h3>🔴 清单一律用 JSON 字符串构造，走 {@code JsonUtils.parseArray}</h3>
 * 不用 setter 拼对象。生产路径上清单是 {@code qlzg_category.material_checklist}
 * 这个 JSON 列反序列化出来的，而 {@code item_code} / {@code min_count} / {@code law_basis}
 * 三个键靠 {@code @JsonAlias} 映射（脚本 06 灌的是 snake_case，POJO 是 camelCase）。
 * 用 setter 拼的话，「别名写错一个字母」这类错在测试里<b>永远绿</b>、在线上表现为
 * 「整个清单一个项码都读不到，于是所有资料都归不进任何一项、缺件面板永远缺全部」。
 *
 * @author 走进新时代
 */
class QlzgChecklistEvaluatorTest {

    private final QlzgChecklistEvaluator evaluator = new QlzgChecklistEvaluator();

    // ==================== required 的三种形态 ====================

    @Test
    @DisplayName("required=false 的项不计入「应有几项」——它对本项目压根不成立")
    void neverRequiredItemIsNotCounted() {
        Evaluation evaluation = evaluate("""
                [{"item_code":"ENTRUST_CONTRACT","name":"评估委托合同","required":true},
                 {"item_code":"OPTIONAL_NOTE","name":"可选说明","required":false}]
                """, true, Map.of(), List.of());

        assertEquals(1, evaluation.getRequiredItemCount());
        assertEquals(0, evaluation.getArrivedItemCount());
        assertEquals(List.of("ENTRUST_CONTRACT"), missingCodes(evaluation));
    }

    @Test
    @DisplayName("IF_STATUTORY：法定项目必备、非法定项目不计入——少求值这一步会让非法定项目永远缺一份传不进去的档案")
    void ifStatutoryDependsOnProjectFact() {
        String checklist = """
                [{"item_code":"AUDIT_REPORT","name":"专项审计报告","required":"IF_STATUTORY"}]
                """;

        Evaluation statutory = evaluate(checklist, true, Map.of(), List.of());
        assertEquals(1, statutory.getRequiredItemCount());
        assertEquals(List.of("AUDIT_REPORT"), missingCodes(statutory));

        Evaluation nonStatutory = evaluate(checklist, false, Map.of(), List.of());
        // 🔴 关键不是「不缺」，是<b>不计入应有项数</b>：
        //    计入的话非法定项目的缺件面板会显示「应有 1、已到 0、缺 1」，
        //    而界面上没有任何地方能上传它 —— 评估师会以为是系统坏了
        assertEquals(0, nonStatutory.getRequiredItemCount());
        assertTrue(nonStatutory.getMissingItems().isEmpty());
    }

    @Test
    @DisplayName("required 形态未知（数字 1）时抛错，不静默当成「不必备」")
    void unknownRequiredShapeThrowsInsteadOfBeingTreatedAsOptional() {
        // 🔴 当成「不必备」的代价是一份法定必备的档案被静默放过，那比一次 500 贵得多。
        //    生产路径上 QlzgCategoryServiceImpl#parseMaterialChecklist 会先把这一形态
        //    转成 CATEGORY_SCHEMA_INVALID，所以这条走不到 —— 但求值器是 public 的纯函数，
        //    将来任何绕过品类 Service 的调用方（比如 I5 读草稿 schema）都靠它自己炸
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> evaluate("""
                        [{"item_code":"X","required":1}]
                        """, true, Map.of(), List.of()));
        assertTrue(ex.getMessage().contains("形态未知"), ex.getMessage());
    }

    // ==================== FIELD_EQ：任一标的命中即必备 ====================

    @Test
    @DisplayName("FIELD_EQ：一个项目同时有出让地和划拨地时，土地出让合同是必备的")
    void fieldEqIsRequiredWhenAnySubjectMatches() {
        String checklist = """
                [{"item_code":"LAND_GRANT_CONTRACT","name":"土地出让合同",
                  "required":"IF_RIGHT_TYPE_EQ_出让"}]
                """;

        Evaluation evaluation = evaluate(checklist, false, Map.of(), List.of(
                Map.of("right_type", "划拨"),
                Map.of("right_type", "出让")));

        assertEquals(List.of("LAND_GRANT_CONTRACT"), missingCodes(evaluation));
    }

    @Test
    @DisplayName("FIELD_EQ：全部标的都不命中时不必备")
    void fieldEqIsNotRequiredWhenNoSubjectMatches() {
        String checklist = """
                [{"item_code":"LAND_GRANT_CONTRACT","name":"土地出让合同",
                  "required":"IF_RIGHT_TYPE_EQ_出让"}]
                """;

        Evaluation evaluation = evaluate(checklist, false, Map.of(), List.of(
                Map.of("right_type", "划拨"),
                Map.of("right_type", "划拨")));

        assertEquals(0, evaluation.getRequiredItemCount());
        assertTrue(evaluation.getMissingItems().isEmpty());
    }

    @Test
    @DisplayName("FIELD_EQ：摊成值集合而不是「最后一个标的的值」，所以结果与标的排序无关")
    void fieldEqDoesNotDependOnSubjectOrder() {
        String checklist = """
                [{"item_code":"LAND_GRANT_CONTRACT","required":"IF_RIGHT_TYPE_EQ_出让"}]
                """;
        List<Map<String, Object>> forward = List.of(
                Map.of("right_type", "划拨"), Map.of("right_type", "出让"));
        List<Map<String, Object>> reversed = List.of(
                Map.of("right_type", "出让"), Map.of("right_type", "划拨"));

        // 🔴 取「最后一个标的的值」的实现下，这两个结果会相反。
        //    而 sort 是用户能改的 —— 改一下标的顺序就改变了缺件清单，这种事没有任何报错
        assertEquals(missingCodes(evaluate(checklist, false, Map.of(), forward)),
                missingCodes(evaluate(checklist, false, Map.of(), reversed)));
        assertEquals(List.of("LAND_GRANT_CONTRACT"),
                missingCodes(evaluate(checklist, false, Map.of(), reversed)));
    }

    @Test
    @DisplayName("FIELD_EQ：没有标的（subjectAttrs 为 null）时不必备，也不 NPE")
    void fieldEqWithoutSubjectsIsNotRequired() {
        Evaluation evaluation = evaluator.evaluate(
                checklist("""
                        [{"item_code":"LAND_GRANT_CONTRACT","required":"IF_RIGHT_TYPE_EQ_出让"}]
                        """),
                false, null, null);

        assertEquals(0, evaluation.getRequiredItemCount());
        assertTrue(evaluation.getMissingItems().isEmpty());
    }

    // ==================== 值的比对口径 ====================

    @Test
    @DisplayName("多选属性：存的是数组，条件按其中任一个元素命中")
    void multiSelectAttrMatchesAnyElement() {
        String checklist = """
                [{"item_code":"COMMERCIAL_SURVEY","required":"IF_USAGE_EQ_商业"}]
                """;

        // 🔴 只比对整个数组的话，「选了商业+办公」判不中而「只选商业」判中 ——
        //    这种「有时对有时不对」最难查
        Evaluation evaluation = evaluate(checklist, false, Map.of(),
                List.of(Map.of("usage", List.of("商业", "办公"))));

        assertEquals(List.of("COMMERCIAL_SURVEY"), missingCodes(evaluation));
    }

    @Test
    @DisplayName("数字：Double 3.0 与 BigDecimal 3.00 都等于清单里写的 \"3\"")
    void numericAttrIsComparedWithoutTrailingZeros() {
        String checklist = """
                [{"item_code":"X","required":"IF_FLOORS_EQ_3"}]
                """;

        // 🔴 attrs 里的数在归一化后是 BigDecimal，从 JSON 反序列化回来也可能是 Double。
        //    直接 String.valueOf(3.0) 得到 "3.0"，与清单里的 "3" 不相等 ——
        //    表现是「明明填了 3 层，这一项却永远不必备」
        assertEquals(1, evaluate(checklist, false, Map.of(),
                List.of(Map.of("floors", 3.0d))).getRequiredItemCount());
        assertEquals(1, evaluate(checklist, false, Map.of(),
                List.of(Map.of("floors", new BigDecimal("3.00")))).getRequiredItemCount());
        assertEquals(0, evaluate(checklist, false, Map.of(),
                List.of(Map.of("floors", 4))).getRequiredItemCount());
    }

    @Test
    @DisplayName("属性键名大小写不一致也能命中（两边都归到小写）")
    void attrKeyCaseMismatchStillMatches() {
        String checklist = """
                [{"item_code":"X","required":"IF_RIGHT_TYPE_EQ_出让"}]
                """;

        Evaluation evaluation = evaluate(checklist, false, Map.of(),
                List.of(Map.of("RIGHT_TYPE", "出让")));

        assertEquals(List.of("X"), missingCodes(evaluation));
    }

    // ==================== min_count：缺件不是纯粹的集合差 ====================

    @Test
    @DisplayName("min_count=4 而只到了 2 份时仍然是缺件，差额是 2 而不是 1")
    void minCountMakesArrivedButInsufficientStillMissing() {
        String checklist = """
                [{"item_code":"SURVEY_PHOTO","name":"查勘照片","required":true,"min_count":4}]
                """;

        Evaluation evaluation = evaluate(checklist, false, Map.of("SURVEY_PHOTO", 2L), List.of());

        assertEquals(1, evaluation.getRequiredItemCount());
        assertEquals(0, evaluation.getArrivedItemCount());
        MissingItem missing = evaluation.getMissingItems().get(0);
        assertEquals(4, missing.getRequiredCount());
        assertEquals(2L, missing.getPresentCount());
        // 🔴 集合差只回答「有没有」，回答不了「够不够」。
        //    按集合差实现的话这一项会被判成已到，而查勘照片少于 4 张
        //    在 GB/T 50291 下就是程序不到位
        assertEquals(2L, missing.getMissingCount());
    }

    @Test
    @DisplayName("min_count 缺省为 1，且超额到达不算缺")
    void minCountDefaultsToOneAndExtraCopiesAreNotMissing() {
        Evaluation defaulted = evaluate("""
                [{"item_code":"ENTRUST_CONTRACT","required":true}]
                """, false, Map.of(), List.of());
        assertEquals(1, defaulted.getMissingItems().get(0).getRequiredCount());

        Evaluation over = evaluate("""
                [{"item_code":"SURVEY_PHOTO","required":true,"min_count":4}]
                """, false, Map.of("SURVEY_PHOTO", 7L), List.of());
        assertTrue(over.getMissingItems().isEmpty());
        assertEquals(1, over.getArrivedItemCount());
    }

    @Test
    @DisplayName("min_count 写成 0 或负数时按 1 算——否则那一项永远「已到」，等于被静默移出清单")
    void nonPositiveMinCountFallsBackToOne() {
        Evaluation evaluation = evaluate("""
                [{"item_code":"A","required":true,"min_count":0},
                 {"item_code":"B","required":true,"min_count":-3}]
                """, false, Map.of(), List.of());

        assertEquals(List.of("A", "B"), missingCodes(evaluation));
    }

    // ==================== 三个计数 ====================

    @Test
    @DisplayName("requiredItemCount = arrivedItemCount + missingItems.size() 恒成立，包括「既到了又不够」的那一项")
    void theThreeCountsAlwaysAddUp() {
        String checklist = """
                [{"item_code":"ENTRUST_CONTRACT","required":true},
                 {"item_code":"OWNERSHIP_CERT","required":true},
                 {"item_code":"SURVEY_PHOTO","required":true,"min_count":4},
                 {"item_code":"AUDIT_REPORT","required":"IF_STATUTORY"},
                 {"item_code":"OPTIONAL_NOTE","required":false}]
                """;
        Map<String, Long> present = Map.of(
                "ENTRUST_CONTRACT", 1L,
                "SURVEY_PHOTO", 2L,
                "AUDIT_REPORT", 1L);

        Evaluation evaluation = evaluate(checklist, true, present, List.of());

        // 应有 4 项（ENTRUST / OWNERSHIP / SURVEY_PHOTO / AUDIT，OPTIONAL 不成立）
        assertEquals(4, evaluation.getRequiredItemCount());
        // 完全满足的只有 ENTRUST 与 AUDIT：SURVEY_PHOTO 到了 2 份但要求 4 份，按定义不算「已到」
        assertEquals(2, evaluation.getArrivedItemCount());
        assertEquals(List.of("OWNERSHIP_CERT", "SURVEY_PHOTO"), missingCodes(evaluation));
        // 🔴 这一条才是本用例的重点：arrivedItemCount 是<b>减</b>出来的，
        //    所以三个数不可能对不上。若改成独立计数（「presentCount > 0 即已到」），
        //    SURVEY_PHOTO 会同时算已到又算缺件，面板标题上就是「应有 4、已到 3、缺 2」
        assertEquals(evaluation.getRequiredItemCount(),
                evaluation.getArrivedItemCount() + evaluation.getMissingItems().size());
    }

    @Test
    @DisplayName("已到份数里出现清单之外的项码时不影响任何计数")
    void presentCountsOutsideTheChecklistAreIgnored() {
        Evaluation evaluation = evaluate("""
                [{"item_code":"ENTRUST_CONTRACT","required":true}]
                """, false, Map.of("ENTRUST_CONTRACT", 1L, "SOMETHING_ELSE", 9L), List.of());

        assertEquals(1, evaluation.getRequiredItemCount());
        assertEquals(1, evaluation.getArrivedItemCount());
        assertTrue(evaluation.getMissingItems().isEmpty());
    }

    // ==================== 输出形状 ====================

    @Test
    @DisplayName("缺件顺序跟着清单走，便于前端直接渲染")
    void missingItemsKeepChecklistOrder() {
        Evaluation evaluation = evaluate("""
                [{"item_code":"C","required":true},
                 {"item_code":"A","required":true},
                 {"item_code":"B","required":true}]
                """, false, Map.of("A", 1L), List.of());

        assertEquals(List.of("C", "B"), missingCodes(evaluation));
    }

    @Test
    @DisplayName("清单里没写 name 时回落成项码，不留空；law_basis 原样透传")
    void nameFallsBackToItemCodeAndLawBasisIsCarriedThrough() {
        Evaluation evaluation = evaluate("""
                [{"item_code":"SURVEY_PHOTO","required":true,"law_basis":"GB/T 50291"}]
                """, false, Map.of(), List.of());

        MissingItem missing = evaluation.getMissingItems().get(0);
        assertEquals("SURVEY_PHOTO", missing.getName());
        // 🔴 缺件提示必须带上法规依据：R17 的处置不是阻断出稿而是强制披露，
        //    评估师要判断「这一项该补、还是披露一下就能出」，依据就是这一列
        assertEquals("GB/T 50291", missing.getLawBasis());
    }

    @Test
    @DisplayName("重复的项码不合并，结果里出现两行同码——静默合并等于替灌数据的错打掩护")
    void duplicateItemCodesAreNotMerged() {
        Evaluation evaluation = evaluate("""
                [{"item_code":"X","required":true,"min_count":4},
                 {"item_code":"X","required":true,"min_count":5}]
                """, false, Map.of("X", 3L), List.of());

        // 🔴 两行的 min_count 不同（4 与 5），合并的话「哪个数生效」就变成读代码的人才知道的事，
        //    而它不报错，只是让缺件面板上少一行、或者差额算错一份。
        //    ⚠️ 生产路径上 QlzgCategoryServiceImpl#parseMaterialChecklist 会先拒掉重复项码，
        //    所以这条测的是求值器作为纯函数自己的口径，不是一条能在线上走到的分支
        assertEquals(List.of("X", "X"), missingCodes(evaluation));
        assertEquals(2, evaluation.getRequiredItemCount());
        assertEquals(0, evaluation.getArrivedItemCount());
        assertEquals(1L, evaluation.getMissingItems().get(0).getMissingCount());
        assertEquals(2L, evaluation.getMissingItems().get(1).getMissingCount());
    }

    @Test
    @DisplayName("清单为空或 null 时返回空结果，不是 null")
    void emptyChecklistYieldsEmptyEvaluation() {
        Evaluation fromNull = evaluator.evaluate(null, true, List.of(), Map.of());
        assertEquals(0, fromNull.getRequiredItemCount());
        assertEquals(0, fromNull.getArrivedItemCount());
        assertNotNull(fromNull.getMissingItems());
        assertTrue(fromNull.getMissingItems().isEmpty());

        Evaluation fromEmpty = evaluator.evaluate(List.of(), true, List.of(), Map.of());
        assertEquals(0, fromEmpty.getRequiredItemCount());
        assertTrue(fromEmpty.getMissingItems().isEmpty());
    }

    // ==================== 脚手架 ====================

    /**
     * 🔴 走 {@code JsonUtils.parseArray}，与 {@code QlzgCategoryServiceImpl} 是同一条反序列化路径
     *
     * <p>⚠️ 用 {@code JsonUtils} 而不是自己 new 一个 {@code ObjectMapper}：
     * 它静态初始化过（不依赖 Spring），并且关掉了 {@code FAIL_ON_UNKNOWN_PROPERTIES} ——
     * 品类清单是平台预置数据，将来加一个键不该让老版本的后端整个炸掉。
     * 自己 new 一个默认配置的 mapper，测的就不是生产口径了。
     */
    private List<QlzgMaterialChecklistItem> checklist(String json) {
        return JsonUtils.parseArray(json, QlzgMaterialChecklistItem.class);
    }

    private Evaluation evaluate(String checklistJson, boolean statutory,
                                Map<String, Long> presentCounts,
                                List<Map<String, Object>> subjectAttrs) {
        return evaluator.evaluate(checklist(checklistJson), statutory, subjectAttrs, presentCounts);
    }

    private List<String> missingCodes(Evaluation evaluation) {
        return evaluation.getMissingItems().stream().map(MissingItem::getItemCode).toList();
    }

}
