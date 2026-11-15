package cn.enlev.ainb.module.qlzg.service.template;

import cn.enlev.ainb.module.qlzg.framework.document.QlzgDocxRenderer;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholderScanner;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgReportTableColumns;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.engine.valuation.MarketComparisonMethod;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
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

    /**
     * 预览用的<b>案例数</b>
     *
     * <p>🔴 14 张表里有 5 张的列数是 {@code 1 + 案例数}（因素比较表是 {@code 2×案例数 + 3}），
     * 所以预览必须假定一个案例数才能给出列数。取 <b>3</b>：GB/T 50291 要求可比实例
     * <b>不少于 3 个</b>，参照件与 {@code 住宅测算表.xlsx} 都是 3 个。
     * <p>🔴 于是「预览列数 == 导出列数」的准确表述是「预览列数 == <b>3 个案例时</b>的导出列数」，
     * 偏离只有一个方向是安全的：终选 2 个 → 导出更窄 ✅；终选 4 个以上 → 导出更宽 ⚠️。
     * 详见 {@link QlzgReportTableColumns} 的类注释
     */
    private static final int SAMPLE_CASE_COUNT = 3;

    /** 窄表（≥3 列）的单元格占位文本。🔴 刻意短：真实值是「正南」「102」这类 */
    private static final String SAMPLE_CELL = "样例";

    /**
     * 宽表（2 列）的单元格占位文本
     *
     * <p>🔴 刻意长：两列竖表的真实值是「临街状况良好，周边配套设施齐全」这类散文，
     * 而预览要回答的是「这一格换行之后行高够不够」。选长度的判据见 {@link #labelRows}
     */
    private static final String SAMPLE_DESC_CELL = "样例内容，用于检查这一格换行之后的行高与列宽";

    /**
     * 两个<b>样例注册估价师</b>：{@code {姓名, 注册号}}
     *
     * <p>🔴 封面那一行（{@code {{appraiser_names}}}）与 S14 那张签名表
     * （{@code {{#appraiser_sign_table}}}）读的是<b>同一份</b>样例，
     * 因为它们在真实报告里是<b>同一个事实的两处呈现</b>（参照件的技术报告只把它印在封面上、
     * 结果报告只把它印在签名表里，而本系统的两份模板都留了位置）。
     * 两处各写一份的话，预演产物里会出现「封面印甲乙、签名表印丙丁」——
     * 而这类不一致正是评估师判断「模板对不对」时最容易被带偏的形状
     *
     * <p>🔴 注册号是<b>虚构</b>的 12 位（参照件里那两位是真实的 8 位，一个都不能进代码与 git）
     */
    private static final String[][] SAMPLE_APPRAISERS = {
            {"样例估价师甲", "110020100001"},
            {"样例估价师乙", "110020100002"}
    };

    /**
     * 估价方法适用性分析表的样例行：<b>方法 → 三格</b>（理论 / 客观 / 理由）
     *
     * <p>🔴 按<b>方法</b>作键、<b>刻意不</b>按位置作键：行序来自
     * {@link QlzgReportTableColumns#METHOD_APPLICABILITY_ORDER}，而理由文本必须<b>跟着方法走</b>。
     * 若按位置配对（{@code order.get(i)} ↔ {@code cells[i]}），那么有人把那份清单里的
     * 成本法与假设开发法<b>对调</b>之后，「不具备开发前提」这句就会印到成本法那一行上 ——
     * 表格形状完全正常、四行四列、每行都有理由，只有读懂那句话的人才发现它说的不是这个方法。
     * <p>样例文本逐字抄参照件 {@code tech.txt:470}，为的是让预览里的理由列
     * 与真实报告<b>一样长</b>（参照件那一列每行 4～5 行文字，是这张表最宽的一列，
     * 而「这一列换行之后行高够不够」正是预览要回答的）。
     */
    private static final Map<QlzgValuationMethodEnum, String[]> METHOD_APPLICABILITY_SAMPLE = Map.of(
            QlzgValuationMethodEnum.MARKET_COMPARISON, new String[]{
                    "适用", "适用", "同区位近期成交实例充足，可选取三个以上可比实例"},
            QlzgValuationMethodEnum.INCOME_APPROACH, new String[]{
                    "适用", "不适用", "估价对象为自住住宅，所在区域同类住宅租赁案例不足，"
                            + "难以客观确定租金水平"},
            QlzgValuationMethodEnum.HYPOTHETICAL_DEVELOPMENT, new String[]{
                    "不适用", "不适用", "估价对象为已建成住宅，非待开发或在建工程，"
                            + "不具备开发前提"},
            QlzgValuationMethodEnum.COST, new String[]{
                    "适用", "不适用", "所在区域为成熟建成区，土地取得成本与开发成本"
                            + "难以客观分离"});

    /**
     * 词表外的表名回落到的通用样例表
     *
     * <p>🔴 它<b>只</b>给机构自己写的 {@code {{#我的表}}} 用。
     * {@link QlzgTemplateModelKeys#TABLE_KEYS} 里的 14 个键<b>一个都不许</b>落到这里 ——
     * 落下来的后果是预览给它一张 3 列表、真表可能是 9 列，
     * 预览放得下、导出溢出，而渲染/闸 B/出稿三处都不报错。
     * 那条全覆盖不变式由 {@code QlzgReportTableColumnsTest#everyTableKeyHasAShape} 钉住
     */
    private static final List<String> GENERIC_COLUMNS = List.of("项目", "内容", "备注");

    private static final String[][] GENERIC_ROWS = {
            {"样例行 1", "样例内容", "样例"},
            {"样例行 2", "样例内容", "样例"}
    };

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
     * 🔴 取值优先级：{@code param_schema} 的类型化样例 → 封面的多行估价师 → 结构件 →
     * 未映射 → {@code section_schema} 声明的字段 → 未知字段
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
        // 🔴 封面的「注册估价师」是【多行】文本，所以它的样例必须排在通用的
        //    结构件那一支【之前】（否则拿到的是「样例appraiser_names」这一行字）
        if (QlzgTemplateModelKeys.REPORT_APPRAISER_NAMES.equals(name)) {
            return sampleAppraiserLines();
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
     * 封面「注册估价师」那一行的样例：{@code 姓名（注册号：…）}，一人一行
     *
     * <p>🔴 格式与 {@code QlzgReportTableAssembler#coverScalars} <b>逐字同源</b>：
     * 那里拼真实值、这里拼样例值，两者必须长成一样，否则「预演产物 == 终稿的版式」
     * 这条唯一的版式判据就不成立（预演那份字节正是
     * {@code qlzg_template_version.sample_render_file_id} 存的东西）
     *
     * <p>🔴 换行符也必须是 {@code \n}：poi-tl 在<b>表外</b>把它渲成 {@code <w:cr/>}，
     * 而 {@code <w:cr/>} 的续行<b>吃段落的左缩进</b> —— 这正是封面第二行
     * 与第一行对齐的原因。给一行样例的话这个机制在预览里<b>完全不被验证</b>：
     * 产物照出、预览好看，而真实报告上第二个估价师那一行会顶到左边距上
     */
    private static String sampleAppraiserLines() {
        StringBuilder lines = new StringBuilder();
        for (String[] appraiser : SAMPLE_APPRAISERS) {
            if (!lines.isEmpty()) {
                lines.append('\n');
            }
            lines.append(appraiser[0]).append("（注册号：").append(appraiser[1]).append('）');
        }
        return lines.toString();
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
     * <p>🔴 表头<b>一律</b>取自 {@link QlzgReportTableColumns#columnsOf}，14 张表共用同一份常量。
     * 这里原本写的是一句「I4-d 改列集时样例要跟着改」的约定，
     * 而那句约定的失效是静默的（预览放得下、导出溢出，三处检查都不报错）——
     * 共用常量之后它不需要任何人记得。
     *
     * <p>🔴 行标签分两类，与 {@code QlzgReportTableColumns#fixedRowLabelsOf} 的返回值一致：
     * <b>形状固定的 8 张</b>直接印<b>真行标签</b>（第一列），于是评估师在预览里就能判断
     * 「标签列够不够宽」—— 而那是竖表最容易出的版式问题
     * （「地形、地势、水文、土壤及工程地质」13 个字，窄列会把它折成三行）；
     * <b>行由数据决定的 6 张</b>用本类自己的常量行。
     *
     * <p>⚠️ 🔴 样例的<b>行数</b>刻意<b>不是</b>真表的行数（{@code factor_compare_table}
     * 真表是 53 个因素 + 6 行分组小标题 + 5 行类别合计 = <b>64</b> 行，这里给 13 行）。
     * 所以预览能回答「<b>列</b>放不放得下」，<b>不能</b>回答「这张表跨页跨得好不好」——
     * 后者要看真渲染。🔴 不要为了「让预览更像」而在这里生成 64 行：
     * 那份行计划（哪些是分组小标题、哪些是因素、哪些是合计）必须由 {@code param_schema} 算，
     * 而<b>正式渲染也要算同一份</b>；两边各算一次就是两份实现，
     * 而它们漂开的表现是「预览里这张表 64 行、导出 61 行」，没有任何一处报错。
     * 归一的做法是让正式渲染那侧算出行计划、样例只填占位文本 —— 那属于 C-4b 之后的事。
     *
     * <p>🔴 全部取值仍是<b>常量</b>：{@code sample_render_file_id} 要进归档、
     * 测试 #30 要拿它比 {@code sha256}（见类注释）。
     */
    private static Object sampleTable(String name) {
        List<String> columns = QlzgReportTableColumns.columnsOf(name, SAMPLE_CASE_COUNT);
        if (columns == null) {
            // 🔴 只有【词表外】的表名走这条退路（机构在自己 Word 里写的 {{#我的表}}）。
            //    闸 B 会按 UNKNOWN_FIELD 报它，但预览发生在闸 B 之前 ——
            //    这里抛异常的话评估师点「预览」看到的是一句栈，
            //    而不是「渲染出来长这样 + 一条待修清单」
            return table(GENERIC_COLUMNS, GENERIC_ROWS);
        }
        List<String> labels = QlzgReportTableColumns.fixedRowLabelsOf(name);
        if (!labels.isEmpty()) {
            if (QlzgTemplateModelKeys.TABLE_WEIGHTED_PRICE.equals(name)) {
                // 🔴 末行的值只写在第一个案例列、其余两列留空 —— 参照件那一行是横向合并格，
                //    本仓不做合并（理由见 QlzgReportTableColumns#WEIGHTED_PRICE_ROWS）。
                //    样例必须【如实】给出这个形状，否则评估师在预览里看到三个填满的格子、
                //    导出时却只有一个，而他会认为是导出坏了
                return table(columns, new String[][]{
                        {labels.get(0), "10171", "9120", "10244"},
                        {labels.get(1), "1/3", "1/3", "1/3"},
                        {labels.get(2), "9845", "", ""}
                });
            }
            return table(columns, labelRows(labels, columns.size()));
        }
        return table(columns, dataRows(name, columns.size()));
    }

    /**
     * 形状固定的表：第一列印<b>真行标签</b>，其余列印占位文本
     *
     * <p>🔴 占位文本的长度按<b>列数</b>选：两列表用长的（真实值是
     * 「临街状况良好，周边配套设施齐全」这类散文，且两列在 A4 上宽度充裕，
     * 长一点只会让行高更接近成品），三列以上用短的
     * （真实值是「正南」「102」「2010」这类短值，而三列以上<b>宽度紧张</b>，
     * 给长文本会让预览溢出一张<b>实际不会溢出</b>的表 ——
     * 一张恒溢出的预览与一张恒不溢出的预览一样没用，评估师会不再看它）。
     */
    private static String[][] labelRows(List<String> labels, int width) {
        String cell = width <= 2 ? SAMPLE_DESC_CELL : SAMPLE_CELL;
        String[][] rows = new String[labels.size()][width];
        for (int i = 0; i < labels.size(); i++) {
            rows[i][0] = labels.get(i);
            for (int c = 1; c < width; c++) {
                rows[i][c] = cell;
            }
        }
        return rows;
    }

    /**
     * 没有固定行标签的 6 张表的样例行（5 张行由数据决定 + {@code method_applicability_table}）
     *
     * <p>🔴 每张表给的行数<b>就是真表的典型行数</b>（除了 {@code factor_compare_table}，
     * 见 {@link #sampleTable} 的注释）：{@code method_applicability_table} 4 行
     * 是四种测算方法<b>一律出一行</b>、{@code appraiser_sign_table} 2 行是
     * {@code APPRAISER_MIN_COUNT}（法第 27 条）、{@code benchmark_price_table} 7 行是
     * 「实例可比价格 + 5 步修正 + 比准价格」。这几张的行数是<b>法定或算式定的</b>，
     * 不是数据多少决定的，所以样例可以照给。
     *
     * <p>🔴 方法名与上面那句「6 张」都<b>不</b>意味着这 6 张是同一类：
     * {@code method_applicability_table} 的行集其实是<b>词表</b>，它落在这里只因为
     * {@code fixedRowLabelsOf} 对它返回空（它的格子不是一对一的）。
     * 三分（8 / 5 / 1）与两种归错法各自的后果写在
     * {@code QlzgReportTableColumnsTest} 的两份清单注释里
     */
    private static String[][] dataRows(String name, int width) {
        if (QlzgTemplateModelKeys.TABLE_CASE.equals(name)) {
            return new String[][]{
                    {"样例A", "样例小区 1 幢 101 室", SAMPLE_DATE, "128.60", "12000", "11800"},
                    {"样例B", "样例小区 2 幢 1502 室", SAMPLE_DATE, "96.30", "12600", "11900"}
            };
        }
        if (QlzgTemplateModelKeys.TABLE_CALC.equals(name)) {
            return new String[][]{
                    {"市场比较法", "比准单价", "11850", "样例"},
                    {"收益法", "资本化率", "5.5%", "样例"},
                    {"成本法", "重置成本", "8600", "样例"},
                    {"最终结论", "评估单价", "11200", "样例"}
            };
        }
        if (QlzgTemplateModelKeys.TABLE_FACTOR_COMPARE.equals(name)) {
            // 🔴 13 行覆盖【三种】行形状：分组小标题（只有第一列有字）、因素行（取值 + 系数
            //    成对）、类别合计行（取值列留空、系数列是那个类别的合计）。
            //    少给任何一种，评估师就看不出真表会长成什么样
            return new String[][]{
                    {"位置状况", "", "", "", "", "", "", "", ""},
                    {"临街状况", "临主干道", "102", "临次干道", "102", "临支路", "100",
                            "临主干道", "100"},
                    {"朝向", "正南", "100", "正南", "100", "西南", "98", "正南", "100"},
                    {"交通状况", "", "", "", "", "", "", "", ""},
                    {"公共交通及对内交通状况", "3 条公交", "100", "2 条公交", "100", "1 条公交",
                            "99", "3 条公交", "100"},
                    {"区位修正合计", "", "103", "", "101", "", "98", "", "100"},
                    {"土地实物状况", "", "", "", "", "", "", "", ""},
                    {"土地形状", "规则矩形", "100", "规则矩形", "100", "较规则", "99",
                            "规则矩形", "100"},
                    {"建筑物实物状况", "", "", "", "", "", "", "", ""},
                    {"建筑结构", "砖混", "100", "砖混", "100", "砖混", "100", "砖混", "100"},
                    {"室内装修", "中等装修", "102", "中等装修", "102", "简单装修", "99",
                            "中等装修", "100"},
                    {"实物修正合计", "", "104", "", "104", "", "99", "", "100"}
            };
        }
        if (QlzgTemplateModelKeys.TABLE_BENCHMARK_PRICE.equals(name)) {
            // 🔴 中间 5 行的标签【取自 MarketComparisonMethod 的 CHAIN】而不是写死在这里：
            //    真表取的是冻结快照里 steps[].label，而那批 label 就是 CHAIN 写进去的。
            //    样例另抄一份的话，CHAIN 改了用词或顺序之后【预览与导出分岔】，
            //    而分岔是静默的 —— 两边都渲染成功、闸 B 三查全绿，只有对着看才发现行序不同。
            //    这正是本类存在的理由（预览的形状 == 导出的形状）要防的那一类
            List<String[]> rows = new ArrayList<>();
            rows.add(new String[]{QlzgReportTableColumns.BENCHMARK_FIRST_ROW, "10500", "9600", "9940"});
            List<String> chainKeys = MarketComparisonMethod.chainParamKeys();
            for (int i = 0; i < chainKeys.size(); i++) {
                String[] row = new String[Math.max(width, 1)];
                row[0] = MarketComparisonMethod.chainLabelOf(chainKeys.get(i));
                for (int c = 1; c < row.length; c++) {
                    // 🔴 第一步给出【非 100】的样例值，好让评估师看见 "100/103" 这个
                    //    「分数式文本」的形状 —— 参照件就是这么写的（tech.txt:592），
                    //    它同时化解了「快照里存 0.9709、纸上要写 103」的双数字问题。
                    //    其余步一律 100/100，因为真实报告里大多数因素确实不修正
                    row[c] = i == 0 ? "100/" + (100 + c) : "100/100";
                }
                rows.add(row);
            }
            rows.add(new String[]{QlzgReportTableColumns.BENCHMARK_LAST_ROW, "10171", "9120", "10244"});
            return rows.toArray(new String[0][]);
        }
        if (QlzgTemplateModelKeys.TABLE_METHOD_APPLICABILITY.equals(name)) {
            // 🔴 行序【遍历 QlzgReportTableColumns.METHOD_APPLICABILITY_ORDER】而不是在这里另抄一份：
            //    正式成文的装配器遍历的也是那一份。样例自己写一个顺序的话，预览与终稿的行序
            //    会静默分岔 —— 两张表各自看都完全正常（四行、四列、每行都有理由），
            //    只有把预览与终稿并排摊开才发现成本法与假设开发法换了位置，
            //    而评估师据预览判断的正是「这一版式能不能用」
            List<String[]> rows = new ArrayList<>();
            for (QlzgValuationMethodEnum method : QlzgReportTableColumns.METHOD_APPLICABILITY_ORDER) {
                String[] cells = METHOD_APPLICABILITY_SAMPLE.get(method);
                if (cells == null) {
                    // 🔴 行序清单加了方法、样例没跟上：退回通用样例文本而不是抛异常，
                    //    与本类「预览照常出图」的一贯处置相同（词表外的表名也是退回通用表）。
                    //    预览里那一行的理由是「样例内容…」，评估师看得出这一格还没接上
                    cells = new String[]{SAMPLE_CELL, SAMPLE_CELL, SAMPLE_DESC_CELL};
                }
                rows.add(new String[]{method.getDescription(), cells[0], cells[1], cells[2]});
            }
            return rows.toArray(new String[0][]);
        }
        if (QlzgTemplateModelKeys.TABLE_APPRAISER_SIGN.equals(name)) {
            // 🔴 「签名」那一列【刻意留空】：参照件也是空的（手签），
            //    签名图走 {{@sign_image}}、签章功能在 I30。
            //    留空不是缺值，所以这里【不能】填 【缺值】 —— 填了的话评估师会去查
            //    「为什么签名取不到」，而那件事根本不由字段承载
            return sampleAppraiserRows();
        }
        // 🔴 到不了这里：能走到 dataRows 说明 columnsOf 认得这个键、
        //    而 fixedRowLabelsOf 对它返回空清单 —— 那 6 张在上面【各有一条自己的分支】，
        //    三分（8 / 5 / 1）由 QlzgReportTableColumnsTest
        //    #everyTableKeyFallsIntoExactlyOneOfTheThreeClasses 钉住。
        //    真走到了（新加了第 15 个表键却忘了给它样例行），返回空数组 = 只有表头的表，
        //    与 QlzgReportTableBuilder「空数据不给 null」是同一条纪律
        return new String[0][Math.max(width, 0)];
    }

    /**
     * S14 签名表的样例行：{@code 姓名 | 注册号 | 签名（留空） | 签名日期}
     *
     * <p>🔴 姓名与注册号取自 {@link #SAMPLE_APPRAISERS}，与封面那一行<b>同一份</b>
     */
    private static String[][] sampleAppraiserRows() {
        String[][] rows = new String[SAMPLE_APPRAISERS.length][];
        for (int i = 0; i < SAMPLE_APPRAISERS.length; i++) {
            rows[i] = new String[]{SAMPLE_APPRAISERS[i][0], SAMPLE_APPRAISERS[i][1],
                    "", SAMPLE_DATE};
        }
        return rows;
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
