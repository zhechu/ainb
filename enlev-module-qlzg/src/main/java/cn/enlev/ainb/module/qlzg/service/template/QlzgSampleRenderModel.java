package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxRenderer;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import com.deepoove.poi.data.Tables;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 闸 B 第 ③ 道（真渲染预演）与设计器第 ④ 步（预览）用的<b>样例渲染模型</b>
 *
 * <h3>🔴 为什么必须「按符号」构造，而不是给每个占位符塞一个字符串</h3>
 * poi-tl 的渲染策略是按符号选的：{@code {{#x}}} 走表格策略、{@code {{@x}}} 走图片策略。
 * 给 {@code {{#case_table}}} 塞一个 {@code String}，抛的是 {@code RenderException}
 * （裹着 {@code ClassCastException}），<b>整份渲染失败</b>；而这条异常
 * <b>不经过</b> {@code ValidErrorHandler}，换 handler 也拦不住
 * （实测见 {@code QlzgDocxRendererTest#表格符号喂错类型整份失败()}）。
 * 所以「一份 {@code Map<String,String>}」在真实模板上必然炸 ——
 * 而炸的时刻是评估师点「预览」，他会认为是平台坏了。
 *
 * <h3>🔴 全部取值都是<b>常量</b>，没有 {@code now()}、没有随机数</h3>
 * 预演产物会作为 {@code sample_render_file_id} 存进归档（§11.17.8），
 * 而测试 #30 要拿重渲染的产物与归档件的 {@code sha256} 比对。
 * 样例里出现一个当前日期的话，同一份模板今天渲与明天渲字节不同，
 * 那条测试会变成「偶尔红」，而下一个人会去查渲染器。
 *
 * <h3>🔴 预览是看<b>版式</b>的，不是看数据的</h3>
 * 样例值的长短要接近真实值（数字按 {@code param_schema} 的 {@code scale} 与
 * {@code range} 取中值、枚举取第一个合法选项、文本带上中文名），
 * 为的是让「一行能不能放下」「表格会不会挤出页边距」这类问题在预览里就暴露。
 * 但它<b>不是</b>真实数据，也不该被当成真实数据 ——
 * 所以未映射的占位符渲成 {@code 【未映射】名字}，让人一眼看出哪几处还没接上。
 *
 * <h3>🔴 图片一律<b>不给</b>，包括区位图与查勘照片</h3>
 * 不给数据 → {@code ClearHandler} 清空 → 预览里留白，<b>与正式导出一致</b>。
 * 塞一张假图会让预览比成品好看，而评估师是按预览判断「这份模板能用」的。
 * 详见 {@link QlzgTemplateModelKeys}。
 *
 * @author 走进新时代
 */
public final class QlzgSampleRenderModel {

    /** 日期型字段的样例值。🔴 写死，理由见类注释的确定性那一段 */
    private static final String SAMPLE_DATE = "2026年01月01日";

    private static final String SAMPLE_GEO = "120.123456,30.654321";

    /** 没有任何 {@code range} 可依据时的兜底小数 */
    private static final BigDecimal SAMPLE_DECIMAL = new BigDecimal("128.60");

    private static final int SAMPLE_INT = 6;

    /**
     * 章节声明、但 {@code param_schema} 里没有的那些字段（实测 70 个里有 55 个）的样例值
     *
     * <p>🔴 长度刻意接近真实正文：这些字段大多是「评估目的」「变现能力分析」这类
     * 成段散文，给一个两三个字的样例的话，预览里每一节都只有一行，
     * 评估师看不出「这一节跨不跨页」「段距够不够」—— 而那正是预览要回答的问题
     */
    private static final String SAMPLE_PROSE =
            "这里是样例正文，用于检查段落缩进、行距与分页是否符合版式要求。";

    private QlzgSampleRenderModel() {
    }

    /**
     * 按扫描结果造一份样例模型
     *
     * <p>🔴🔴 模型的<b>键是占位符名，不是 {@code field_key}</b> ——
     * poi-tl 拿 {@code {{建筑面积}}} 去模型里找的键就是 {@code 建筑面积}。
     * 而 {@code param_schema} 是按 {@code field_key}（{@code building_area}）索引的，
     * 所以中间<b>必须</b>过一道 {@code field_mapping} 的翻译。
     * 🔴 少了这一道翻译的话，评估师在自己 Word 里写的中文占位符<b>一个也查不到类型</b>，
     * 于是预览里满纸都是 {@code 【未映射】建筑面积} —— 而它们其实<b>全都映射好了</b>。
     * 评估师看见的是「平台没认出我的模板」，然后就不信这个工具了（§11.17.3 第 ③ 条要防的正是这个）。
     *
     * @param scan          模板的占位符扫描结果
     * @param mapping       🔴 占位符 → {@code field_key} 的映射，可空（还没跑过解析时）
     * @param paramSchema   品类的 {@code param_schema}（可空：拿不到就全部按「未映射」渲）
     * @param sectionSchema 品类的 {@code section_schema}（可空：只影响 {@code {{?sections}}} 的样例）
     * @return 可以直接喂给 {@link QlzgDocxRenderer#render} 的模型
     */
    public static Map<String, Object> build(QlzgPlaceholderScanner.ScanResult scan,
                                            QlzgFieldMapping mapping,
                                            List<QlzgParamSchemaItem> paramSchema,
                                            QlzgSectionSchema sectionSchema) {
        Map<String, QlzgParamSchemaItem> byKey = new HashMap<>();
        if (paramSchema != null) {
            for (QlzgParamSchemaItem item : paramSchema) {
                if (item.getKey() != null) {
                    byKey.putIfAbsent(item.getKey(), item);
                }
            }
        }
        Set<String> declared = sectionSchema == null
                ? Set.of() : new HashSet<>(sectionSchema.declaredFieldKeys());
        Map<String, Object> model = new LinkedHashMap<>();
        for (QlzgPlaceholder placeholder : scan.distinct()) {
            String name = placeholder.name();
            if (name == null || name.isBlank()) {
                continue;
            }
            // 🔴 区块收尾（{{/x}}）不是一个模型键，poi-tl 靠它与起始标记配对，塞进模型里没用
            if ("/".equals(placeholder.sign())) {
                continue;
            }
            if (placeholder.isImage()) {
                continue;
            }
            if (placeholder.isBlock()) {
                model.put(name, sampleBlock(name, sectionSchema));
            } else if (placeholder.isTable()) {
                model.put(name, sampleTable(name));
            } else {
                String bound = mapping == null ? null : mapping.fieldKeyOf(placeholder.source());
                boolean hasBinding = bound != null && !bound.isBlank();
                // 🔴 映射里没有这一条时退回用占位符名自己试一次：解析刚跑完、
                //    评估师还没点「保存映射」的那一刻映射表可能是空的，
                //    而同名占位符（{{building_area}}）本来就该按 building_area 取类型
                String fieldKey = hasBinding ? bound : name;
                model.put(name, sampleText(name, fieldKey, hasBinding,
                        byKey.get(fieldKey), declared));
            }
        }
        return model;
    }

    /**
     * 🔴 取值优先级：{@code param_schema} 的类型化样例 → 结构件 → 未映射 →
     * {@code section_schema} 声明的字段 → 未知字段
     *
     * <p>🔴🔴 第四条<b>不是</b>边角情况，它是<b>多数</b>情况：实测住宅抵押品类的
     * {@code section_schema} 声明了 70 个 {@code field_key}，其中 <b>55 个不在
     * {@code param_schema} 的 42 项里</b>（{@code purpose}、{@code client_name}、
     * {@code subject_desc}、五个方法的推导链……）。§10.4 的原话是
     * 「{@code qlzg_report_field.field_key} 由 {@code param_schema} /
     * {@code section_schema} 声明」—— 两本字典的<b>并集</b>才是报告字段的词表。
     * 只查 {@code param_schema} 的话，平台自己生成的公共模板在预览里会满纸
     * 「【未知字段】purpose」，而它明明是一个合法字段。
     *
     * <p>这些字段没有 {@code type} / {@code scale} / {@code range} 可依据，
     * 所以只能给一段通用正文 —— 而预览要回答的是「这一段会不会溢出页边距、
     * 分页落在哪里」，一段接近真实长度的正文正好够回答它。
     */
    private static Object sampleText(String name, String fieldKey, boolean hasBinding,
                                     QlzgParamSchemaItem item, Set<String> declared) {
        if (item != null) {
            String label = item.getLabel() == null || item.getLabel().isBlank()
                    ? name : item.getLabel();
            QlzgParamTypeEnum type = item.typeEnum();
            if (type == null) {
                return "样例" + label;
            }
            return switch (type) {
                case DECIMAL -> sampleDecimal(item);
                case INT -> sampleInt(item);
                case ENUM -> sampleEnum(item, label);
                case DATE -> SAMPLE_DATE;
                case GEO -> SAMPLE_GEO;
                case STRING -> "样例" + label;
            };
        }
        // 🔴 结构件的项键（section_title 这类）也要有样例，否则区块体里全是空白
        if (QlzgTemplateModelKeys.isStructural(name)) {
            return "样例" + name;
        }
        // 🔴 「没映射」与「映射到了一个不存在的键」在预览里必须是两句话：
        //    前者的修法是去映射面板绑一个字段，后者的修法是改绑定或去品类里加字段。
        //    合成一句「未映射」的话，评估师会对着一个已经绑好了的占位符反复重绑
        if (!hasBinding) {
            return "【未映射】" + name;
        }
        if (declared.contains(fieldKey)) {
            return SAMPLE_PROSE;
        }
        return "【未知字段】" + fieldKey;
    }

    /**
     * 🔴 有 {@code range} 就取中值并按 {@code scale} 收尾，没有就用一个固定小数
     *
     * <p>取中值而不是取 {@code min}：{@code building_area} 的 range 是 1–100000，
     * 取 min 渲出来是「1.00」，评估师看不出这个字段在真实报告里占几个字宽，
     * 而那正是预览要回答的问题之一。
     */
    private static String sampleDecimal(QlzgParamSchemaItem item) {
        int scale = item.getScale() == null ? 2 : item.getScale();
        BigDecimal value = SAMPLE_DECIMAL;
        QlzgParamSchemaItem.Range range = item.getRange();
        if (range != null && range.getMin() != null && range.getMax() != null) {
            value = range.getMin().add(range.getMax())
                    .divide(BigDecimal.valueOf(2), scale, RoundingMode.HALF_UP);
        }
        return value.setScale(scale, RoundingMode.HALF_UP).toPlainString();
    }

    private static String sampleInt(QlzgParamSchemaItem item) {
        QlzgParamSchemaItem.Range range = item.getRange();
        if (range != null && range.getMin() != null && range.getMax() != null) {
            return range.getMin().add(range.getMax()).divide(BigDecimal.valueOf(2),
                    0, RoundingMode.HALF_UP).toPlainString();
        }
        return String.valueOf(SAMPLE_INT);
    }

    private static String sampleEnum(QlzgParamSchemaItem item, String label) {
        List<String> options = item.getOptions();
        return (options == null || options.isEmpty()) ? "样例" + label : options.get(0);
    }

    /**
     * 区块对的样例：两条循环项
     *
     * <p>🔴 给<b>两条</b>而不是一条：一条看不出「循环体重复时分页与段距对不对」，
     * 而那正是区块对最容易出版式问题的地方。
     */
    private static List<Map<String, Object>> sampleBlock(String name, QlzgSectionSchema sectionSchema) {
        List<Map<String, Object>> items = new ArrayList<>(2);
        if (QlzgTemplateModelKeys.BLOCK_SECTIONS.equals(name)) {
            List<QlzgSectionSchema.Node> nodes = firstTwoNodes(sectionSchema);
            for (int i = 0; i < 2; i++) {
                QlzgSectionSchema.Node node = i < nodes.size() ? nodes.get(i) : null;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("section_code", node == null ? "S0" + (i + 1) : node.code());
                item.put("section_title", node == null || node.title() == null
                        ? "样例章节标题" + (i + 1) : node.title());
                item.put("section_body", SAMPLE_PROSE);
                item.put("clause_ref", node == null || node.clauseRef() == null ? "" : node.clauseRef());
                items.add(item);
            }
            return items;
        }
        if (QlzgTemplateModelKeys.BLOCK_SPECIAL_ITEMS.equals(name)) {
            for (int i = 0; i < 2; i++) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("item_title", "特别事项" + (i + 1));
                item.put("item_body", "这里是样例特别事项说明，用于检查多条披露时的编号与段距。");
                items.add(item);
            }
            return items;
        }
        // 🔴 未知的区块名：给一条空项，让区块体渲一次。里面的占位符会被清空，
        //    而「模板用了一个平台不认识的区块名」这件事由闸 B 第 ② 道去报，不在这里编数据
        items.add(new LinkedHashMap<>());
        return items;
    }

    private static List<QlzgSectionSchema.Node> firstTwoNodes(QlzgSectionSchema sectionSchema) {
        if (sectionSchema == null) {
            return List.of();
        }
        return sectionSchema.nodes().size() <= 2
                ? sectionSchema.nodes() : sectionSchema.nodes().subList(0, 2);
    }

    /**
     * 表格的样例
     *
     * <p>为什么要接近真表：预览要回答的是「这张表会不会挤出页边距、跨页时表头重不重复」，
     * 而这两个答案取决于<b>列数</b>。样例给 2 列、真表 8 列的话，
     * 评估师在预览里看到的是一张宽松的表，导出时它却溢出了 —— 那比不给预览更坏。
     *
     * <p>🔴 表头<b>直接读</b> {@link QlzgReportTableColumns}，与正式渲染共用同一份常量。
     * 这里原本写的是一句「I4-d 改列集时样例要跟着改」的约定，
     * 而那句约定的失效是静默的（预览放得下、导出溢出，三处检查都不报错）——
     * 共用常量之后它不需要任何人记得。样例<b>数据行</b>仍是本类自己的常量，
     * 因为它们只影响行高、不影响列数，而 {@code sample_render_file_id} 要进归档、
     * 测试 #30 要拿它比 {@code sha256}，所以它们必须是常量（见类注释）。
     */
    private static Object sampleTable(String name) {
        if (QlzgTemplateModelKeys.TABLE_CASE.equals(name)) {
            return table(QlzgReportTableColumns.CASE_COLUMNS,
                    new String[][]{
                            {"样例A", "样例小区 1 幢 101 室", SAMPLE_DATE, "128.60", "12000", "11800"},
                            {"样例B", "样例小区 2 幢 1502 室", SAMPLE_DATE, "96.30", "12600", "11900"}
                    });
        }
        if (QlzgTemplateModelKeys.TABLE_CALC.equals(name)) {
            return table(QlzgReportTableColumns.CALC_COLUMNS,
                    new String[][]{
                            {"市场比较法", "比准单价", "11850", "样例"},
                            {"收益法", "资本化率", "5.5%", "样例"},
                            {"成本法", "重置成本", "8600", "样例"},
                            {"最终结论", "评估单价", "11200", "样例"}
                    });
        }
        return table(List.of("项目", "内容", "备注"),
                new String[][]{
                        {"样例行 1", "样例内容", "样例"},
                        {"样例行 2", "样例内容", "样例"}
                });
    }

    /**
     * 表头 + 数据行拼成 poi-tl 要的 {@code String[][]}
     *
     * <p>🔴 数据行的<b>列数与表头不一致时按表头截断 / 补空</b>，而不是原样交出去：
     * {@code Tables.of} 对参差不齐的二维数组不报错，产出的 docx 里那一行会少几格，
     * 而「少几格」在 Word 里表现为表格右边缺一块 —— 看起来像模板坏了，
     * 实际是这里的样例行数写少了。对齐之后不一致变成<b>肉眼可见的空格</b>，
     * 一眼就知道是样例的问题。
     */
    private static Object table(List<String> columns, String[][] rows) {
        String[][] grid = new String[rows.length + 1][columns.size()];
        grid[0] = columns.toArray(new String[0]);
        for (int i = 0; i < rows.length; i++) {
            for (int c = 0; c < columns.size(); c++) {
                grid[i + 1][c] = c < rows[i].length ? rows[i][c] : "";
            }
        }
        return Tables.of(grid).create();
    }

}
