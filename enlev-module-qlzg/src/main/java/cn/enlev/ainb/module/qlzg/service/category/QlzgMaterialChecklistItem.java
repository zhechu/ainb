package cn.enlev.ainb.module.qlzg.service.category;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/**
 * {@code qlzg_category.material_checklist} 数组里的一项 —— 缺件检测（§11.1.4 → R17）的依据
 *
 * <h3>🔴 {@link #required} 是多态的：布尔或者条件字符串</h3>
 * 脚本 06 灌进去的三种形态，逐字来自 §11.1.4：
 * <pre>
 * {"item_code":"ENTRUST_CONTRACT",       "required":true}                    恒为必备
 * {"item_code":"AUDIT_REPORT",           "required":"IF_STATUTORY"}          法定评估才必备
 * {"item_code":"LAND_GRANT_CONTRACT",    "required":"IF_RIGHT_TYPE_EQ_出让"}  划拨地不需要，出让地才需要
 * </pre>
 * 所以缺件检测<b>不能</b>直接对清单取集合 —— 必须先按项目 / 标的的事实求值条件，
 * 再取「求值后为必备的项码集合」与「已上传资料的 {@code checklist_item_code} 集合」做差。
 * 少了求值这一步的表现是：一个非法定项目永远缺一份「专项审计报告」，
 * 而评估师在界面上找不到任何地方能上传它 —— 他会以为是系统坏了。
 *
 * <h3>🔴 {@code required} 用 {@code JsonNode} 而不是 {@code Object}</h3>
 * Jackson 能把布尔和字符串都塞进 {@code Object}，但那样消费方要写
 * {@code instanceof Boolean} / {@code instanceof String} 的分派，
 * 而「第四种形态」（比如有人灌了个 {@code 1}）会掉进 else 分支被当成「不必备」——
 * 静默放过一份法定必备的档案。{@code JsonNode} 让 {@link #parseRequired()}
 * 能对未知形态显式报错。
 *
 * @author 走进新时代
 */
@Data
public class QlzgMaterialChecklistItem {

    /**
     * 清单项码，如 {@code ENTRUST_CONTRACT}
     *
     * <p>🔴 键名统一取 {@code item_code}（脚本 06 处置 3）：§11.1.4 的 JSON 示例写的是
     * {@code "code"}，而 §10.2 的可执行形式写的是「{@code item_code} 集合」，
     * {@code qlzg_material} 那一侧的列名也是 {@code checklist_item_code}。
     * 取 {@code item_code} 是为了让集合差两侧的字段名对得上。
     */
    @JsonAlias("item_code")
    private String itemCode;

    /** 显示名，如「评估委托合同」 */
    private String name;

    /** 🔴 多态，见类注释 */
    private JsonNode required;

    /**
     * 最少份数。可空 = 1
     *
     * <p>🔴 它的存在说明「缺件」不是纯粹的集合差：{@code SURVEY_PHOTO} 传了 2 张也算缺。
     * 集合差只回答「有没有」，回答不了「够不够」，而查勘照片少于 4 张
     * 在 GB/T 50291 下就是程序不到位。
     */
    @JsonAlias("min_count")
    private Integer minCount;

    /** 法规依据，如「资产评估法 第三十条」。缺件提示要带上它，否则评估师不知道该不该补 */
    @JsonAlias("law_basis")
    private String lawBasis;

    public int effectiveMinCount() {
        return minCount != null && minCount > 0 ? minCount : 1;
    }

    /**
     * 解析 {@link #required}
     *
     * @throws IllegalStateException 形态未知（既不是布尔也不是文本）。🔴 刻意抛而不是当成「不必备」：
     *                                 一份法定必备的档案被静默放过，比一次 500 贵得多
     */
    public RequiredCondition parseRequired() {
        if (required == null || required.isNull()) {
            return RequiredCondition.never();
        }
        if (required.isBoolean()) {
            return required.booleanValue() ? RequiredCondition.always() : RequiredCondition.never();
        }
        if (!required.isTextual()) {
            throw new IllegalStateException("material_checklist[" + itemCode + "].required 形态未知：" + required);
        }
        String text = required.asText();
        if ("IF_STATUTORY".equals(text)) {
            return RequiredCondition.ifStatutory();
        }
        // IF_<FIELD>_EQ_<VALUE>：按第一个 "_EQ_" 切。字段名来自 param_schema 的 snake_case 键，
        // 实践中不含 "_EQ_"；而值可能含下划线（如 IF_USAGE_EQ_商业_办公），所以只能取第一个分隔符
        int sep = text.indexOf("_EQ_");
        if (text.startsWith("IF_") && sep > 3) {
            String field = text.substring(3, sep).toLowerCase();
            String value = text.substring(sep + 4);
            return RequiredCondition.fieldEquals(field, value);
        }
        throw new IllegalStateException("material_checklist[" + itemCode + "].required 条件无法识别：" + text);
    }

    /**
     * 求值后的必备条件
     *
     * <p>🔴 三种，不是一个布尔：{@code IF_STATUTORY} 的事实源是
     * {@code qlzg_project.is_statutory}（项目级），而 {@code FIELD_EQ} 的事实源是
     * {@code qlzg_subject.attrs}（标的级）。多标的项目里后者要按「任一标的命中即必备」求值 ——
     * 一个项目同时有出让地和划拨地时，土地出让合同是必备的。
     */
    @Data
    public static class RequiredCondition {

        public enum Kind {
            /** 恒为不必备 */
            NEVER,
            /** 恒为必备 */
            ALWAYS,
            /** {@code qlzg_project.is_statutory = 1} 时必备 */
            IF_STATUTORY,
            /** 任一标的的 {@code attrs.<field>} 等于 {@code <value>} 时必备 */
            FIELD_EQ
        }

        private Kind kind;

        /** 🔴 已转成小写的 {@code attrs} 键名，仅 {@link Kind#FIELD_EQ} 有值 */
        private String field;

        /** 比对值，仅 {@link Kind#FIELD_EQ} 有值 */
        private String value;

        public static RequiredCondition never() {
            return of(Kind.NEVER, null, null);
        }

        public static RequiredCondition always() {
            return of(Kind.ALWAYS, null, null);
        }

        public static RequiredCondition ifStatutory() {
            return of(Kind.IF_STATUTORY, null, null);
        }

        public static RequiredCondition fieldEquals(String field, String value) {
            return of(Kind.FIELD_EQ, field, value);
        }

        private static RequiredCondition of(Kind kind, String field, String value) {
            RequiredCondition condition = new RequiredCondition();
            condition.setKind(kind);
            condition.setField(field);
            condition.setValue(value);
            return condition;
        }

    }

}
