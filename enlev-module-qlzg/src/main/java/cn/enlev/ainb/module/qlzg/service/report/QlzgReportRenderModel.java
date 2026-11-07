package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgPlaceholder;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgTemplateModelKeys;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import cn.enlev.ainb.module.qlzg.service.template.QlzgFieldMapping;
import com.deepoove.poi.data.Tables;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 出稿期的<b>渲染模型</b>构造器：{@code qlzg_report_field} 的行 → poi-tl 要的那个 {@code Map}
 *
 * <h3>🔴🔴 模型的键是<b>占位符名</b>，值要过一道 {@code field_mapping} 的翻译</h3>
 * poi-tl 拿 {@code {{建筑面积}}} 去模型里找的键就是 {@code 建筑面积}；
 * 而 {@code qlzg_report_field} 是按 {@code field_key}（{@code building_area}）存的。
 * 中间那一层翻译就是 {@link QlzgFieldMapping}：{@code 占位符原文 → field_key}。
 * 🔴 少了这一道，评估师在自己 Word 里写的中文占位符<b>一个也取不到值</b>，
 * 渲出来满纸留白，而留白<b>不是</b>残留——出稿期闸 B 的 {@code residuals} 扫不到它，
 * 于是「闸 B 通过、报告是空的」这两件事同时成立。
 *
 * <p>🔴 与 {@code QlzgSampleRenderModel} 是同一条纪律的两个落点（那边是预览、这边是成品），
 * 所以两边都必须过翻译。改一边不改另一边的表现是「预览有值、导出没值」。
 *
 * <h3>🔴 按<b>符号</b>建，绝不按名字猜</h3>
 * poi-tl 的渲染策略是按符号选的：{@code {{#x}}} 走表格策略、{@code {{@x}}} 走图片策略、
 * {@code {{?x}}} 走区块对。给 {@code {{#case_table}}} 塞一个 {@code String}，
 * 抛的是 {@code RenderException}（裹着 {@code ClassCastException}），
 * <b>整份渲染失败</b>；而这条异常<b>不经过</b> {@code ValidErrorHandler}，
 * 换 handler 既抓不到也压不住（实测见 {@code QlzgDocxRendererTest}）。
 * 🔴 所以本类的一条不变量是：<b>模型里永远不会出现一个类型与符号不匹配的值</b> ——
 * 拿不到该符号要的数据时，记一条{@linkplain Result#missing() 缺值}，
 * 而<b>不是</b>退回去塞一个字符串把渲染整份炸掉。
 *
 * <h3>🔴 图片类一律<b>不给数据</b>，与预览一致</h3>
 * 签章（签名图 / 公章图 / 骑缝章）排在 I30。不给数据 → poi-tl 的 {@code ClearHandler} 清空
 * → 纸上留白，<b>预览与成品一模一样</b>，这正是 D15⑥ 要的形状。
 * 塞一张假公章图会让评估师以为签章已经做了，而定稿导出时它又消失了。
 * 见 {@link QlzgTemplateModelKeys}。
 *
 * <h3>🔴 缺值渲成看得见的 {@code 【缺值】key}，不留白</h3>
 * 留白与「这一处本来就该是空的」在纸上<b>长得一样</b>，而评估师要在四十页里找出哪几处没填。
 * 一个看得见的标记让他一眼看到，也让 {@link Result#missing()} 与纸上的东西一一对应。
 * 🔴 它<b>刻意不用</b> {@code {{}}} 形状：闸 B 的判据是「产物里还有没有花括号对」，
 * 用花括号的话「缺值」与「渲染器没认出来的占位符」会混成同一个数，
 * 而两者的修法完全不同（前者去填值，后者去改模板）。
 * 🔴 与「未映射」也是两句话，理由与 {@code QlzgSampleRenderModel} 那条相同：
 * 未映射的修法是去映射面板绑一个字段，缺值的修法是去填那个字段。
 *
 * @author 走进新时代
 */
public final class QlzgReportRenderModel {

    /** 已映射、但这份报告里取不到值 */
    public static final String MARK_MISSING = "【缺值】";

    /** 模板里那个占位符<b>压根没有</b>映射条目 */
    public static final String MARK_UNMAPPED = "【未映射】";

    private QlzgReportRenderModel() {
    }

    /**
     * 构造结果
     *
     * @param model   可以直接喂给 {@code QlzgDocxRenderer#render} 的模型
     * @param missing 取不到值的名字清单，按<b>文档顺序</b>去重。
     *                🔴 它含两类：已映射但没值的（{@code field_key}）、
     *                以及根本没映射的（占位符名）—— 两者的修法不同，
     *                所以调用方要按 {@link #model} 里那个标记区分，
     *                本清单只负责「有几处、分别叫什么」
     */
    public record Result(Map<String, Object> model, List<String> missing) {
    }

    /**
     * @param placeholders  模板 docx 的占位符扫描结果（用 {@code distinct()}，
     *                       因为 poi-tl 会把同一个键的所有出现一起替换）
     * @param mapping       🔴 占位符原文 → {@code field_key}。来自
     *                       {@code qlzg_template_version.field_mapping_snapshot}（<b>冻结</b>的那一份），
     *                       不是 {@code qlzg_template.field_mapping}（那是可改的草稿）
     * @param fieldsByKey   {@code field_key} → 报告字段行
     * @param paramByKey    {@code field_key} → 品类 {@code param_schema} 项，供格式化取 {@code scale} 与单位
     * @param reportScalars 报告级标量（{@code org_name} / {@code report_no} / {@code report_title}）
     * @param blocks        区块对的数据：名字 → 循环项清单
     * @param tables        表格的数据：名字 → 二维字串数组（<b>含表头行</b>）
     */
    public static Result build(List<QlzgPlaceholder> placeholders,
                               QlzgFieldMapping mapping,
                               Map<String, QlzgReportFieldDO> fieldsByKey,
                               Map<String, QlzgParamSchemaItem> paramByKey,
                               Map<String, String> reportScalars,
                               Map<String, List<Map<String, Object>>> blocks,
                               Map<String, String[][]> tables) {
        Map<String, Object> model = new LinkedHashMap<>();
        Set<String> missing = new LinkedHashSet<>();
        Map<String, QlzgReportFieldDO> fields = fieldsByKey == null ? Map.of() : fieldsByKey;
        Map<String, QlzgParamSchemaItem> params = paramByKey == null ? Map.of() : paramByKey;
        Map<String, String> scalars = reportScalars == null ? Map.of() : reportScalars;
        Map<String, List<Map<String, Object>>> blockData = blocks == null ? Map.of() : blocks;
        Map<String, String[][]> tableData = tables == null ? Map.of() : tables;

        for (QlzgPlaceholder placeholder : placeholders) {
            String name = placeholder.name();
            if (name == null || name.isBlank()) {
                continue;
            }
            // 🔴 区块收尾（{{/x}}）不是模型键：poi-tl 靠它与起始标记配对，塞进模型里没用
            if ("/".equals(placeholder.sign())) {
                continue;
            }
            // 🔴 图片不给数据，理由见类注释。跳过而不是塞 null：
            //    塞 null 与不塞在 ClearHandler 下结果相同，但塞了就会在模型里留一个
            //    「平台给了这个键、值是 null」的痕迹，读模型的人会以为那是 BUG
            if (placeholder.isImage()) {
                continue;
            }
            if (placeholder.isBlock()) {
                putBlock(model, missing, name, blockData);
            } else if (placeholder.isTable()) {
                putTable(model, missing, name, tableData);
            } else {
                putText(model, missing, name, placeholder.source(), mapping, fields, params, scalars);
            }
        }
        return new Result(model, List.copyOf(missing));
    }

    /**
     * 区块对：拿不到数据时<b>不塞</b>，让 poi-tl 把整个区块体清掉
     *
     * <p>🔴 这里<b>刻意不</b>塞一个空 {@code List}：空清单与「没有数据」在纸上都是区块体不出现，
     * 但空清单会让 {@code missing} 少一条 —— 而「模板声明了章节循环、
     * 而成文引擎没能组装出章节」是必须被看见的缺陷。
     */
    private static void putBlock(Map<String, Object> model, Set<String> missing,
                                 String name, Map<String, List<Map<String, Object>>> blockData) {
        List<Map<String, Object>> items = blockData.get(name);
        if (items == null || items.isEmpty()) {
            missing.add(name);
            return;
        }
        model.put(name, items);
    }

    /**
     * 表格：拿不到数据时<b>不塞</b>
     *
     * <p>🔴 不塞一张只含表头的空表：一张空表在纸上是一个<b>看起来正常</b>的表格框，
     * 评估师会认为「这份报告没有可比案例」，而真相可能是「案例终选还没做」。
     * 前者是一个业务事实，后者是一个待办事项，两者在纸上是同一个东西。
     */
    private static void putTable(Map<String, Object> model, Set<String> missing,
                                 String name, Map<String, String[][]> tableData) {
        String[][] rows = tableData.get(name);
        if (rows == null || rows.length == 0) {
            missing.add(name);
            return;
        }
        model.put(name, Tables.of(rows).create());
    }

    /**
     * 标量文本：占位符名 → {@code field_mapping} → {@code field_key} → 字段行 → 格式化
     *
     * <p>🔴 报告级标量（机构名 / 报告编号 / 报告标题）<b>先</b>查，且<b>不</b>过映射：
     * §11.17.1 的边界表把「页眉页脚内容来源」划给平台，
     * 所以这三个键由平台供值，不在 {@code field_mapping} 里、也不在 {@code qlzg_report_field} 里
     * （实测 {@code param_schema} 的 42 项与 {@code section_schema} 的 70 项里一个都没有）。
     * 让它们过映射的话，平台自己生成的公共模板会渲成满纸「【未映射】org_name」。
     */
    private static void putText(Map<String, Object> model, Set<String> missing,
                                String name, String source, QlzgFieldMapping mapping,
                                Map<String, QlzgReportFieldDO> fields,
                                Map<String, QlzgParamSchemaItem> params,
                                Map<String, String> scalars) {
        if (scalars.containsKey(name)) {
            model.put(name, scalars.get(name) == null ? "" : scalars.get(name));
            return;
        }
        // 🔴 结构件的<b>项键</b>（section_title 这类）也不在这里取值：
        //    它们只在区块体内部有意义，值由区块项自己带。
        //    写在区块外面的话本类会渲成「样例section_title」那种东西——
        //    但那是 QlzgTemplateModelKeys 类注释里记着的那处已知放宽，不在这里补
        String fieldKey = mapping == null ? null : mapping.fieldKeyOf(source);
        boolean hasBinding = fieldKey != null && !fieldKey.isBlank();
        if (!hasBinding) {
            // 🔴 退回用占位符名自己试一次：同名占位符（{{building_area}}）本来就该按
            //    building_area 取值，而一份老模板可能从没跑过解析、映射表是空的
            QlzgReportFieldDO sameName = fields.get(name);
            if (sameName != null) {
                putValue(model, missing, name, name, sameName, params);
                return;
            }
            missing.add(name);
            model.put(name, MARK_UNMAPPED + name);
            return;
        }
        QlzgReportFieldDO field = fields.get(fieldKey);
        if (field == null) {
            missing.add(fieldKey);
            model.put(name, MARK_MISSING + fieldKey);
            return;
        }
        putValue(model, missing, name, fieldKey, field, params);
    }

    /**
     * 🔴 值为 {@code null} 时<b>照样往模型里塞</b>那个标记，而不是把键整个省掉
     *
     * <p>省掉键的话 poi-tl 的 {@code ClearHandler} 会把它清空，纸上留白 ——
     * 而「留白不是残留」，出稿期闸 B 扫不到，于是这份报告能导出。
     * 塞一个看得见的标记，纸上有东西、{@code missing} 里也有一条，两边对得上。
     */
    private static void putValue(Map<String, Object> model, Set<String> missing, String name,
                                 String fieldKey, QlzgReportFieldDO field,
                                 Map<String, QlzgParamSchemaItem> params) {
        String rendered = QlzgReportValueFormatter.format(field, params.get(fieldKey));
        if (rendered == null || rendered.isBlank()) {
            missing.add(fieldKey);
            model.put(name, MARK_MISSING + fieldKey);
            return;
        }
        model.put(name, rendered);
    }

    /**
     * 把一批字段行按 {@code field_key} 建索引，同键取 {@code sort} 最小的那一行
     *
     * <p>🔴 同键多行<b>是合法状态</b>：一个字段可以在两节里各出现一次
     * （{@code qlzg_report_field} 的唯一约束是 {@code (report_id, section_id, field_key)} 那一类，
     * 而不是 {@code (report_id, field_key)}）。而 poi-tl 的一个键只能有一个值，
     * 所以必须选一行 —— 选 {@code sort} 最小的是「文档里靠前的那一处」，
     * 与 {@code QlzgReportFieldDO#sort} 的事实源（模板 docx 里占位符出现的先后）一致。
     *
     * <p>🔴 <b>不</b>用「后写的赢」：那会让取值取决于查询的返回顺序，
     * 而返回顺序在没有 {@code ORDER BY} 时是不保证的 —— 同一段代码两次渲染给出两个值，
     * 而两次都不报错。
     */
    public static Map<String, QlzgReportFieldDO> indexByFieldKey(List<QlzgReportFieldDO> fields) {
        Map<String, QlzgReportFieldDO> byKey = new LinkedHashMap<>();
        if (fields == null) {
            return byKey;
        }
        List<QlzgReportFieldDO> ordered = new ArrayList<>(fields);
        ordered.sort((a, b) -> Integer.compare(sortOf(a), sortOf(b)));
        for (QlzgReportFieldDO field : ordered) {
            if (field.getFieldKey() != null && !field.getFieldKey().isBlank()) {
                byKey.putIfAbsent(field.getFieldKey(), field);
            }
        }
        return byKey;
    }

    private static int sortOf(QlzgReportFieldDO field) {
        return field.getSort() == null ? Integer.MAX_VALUE : field.getSort();
    }

    /**
     * 把品类 {@code param_schema} 按 {@code key} 建索引，同键取第一项
     */
    public static Map<String, QlzgParamSchemaItem> indexParamByKey(List<QlzgParamSchemaItem> items) {
        Map<String, QlzgParamSchemaItem> byKey = new LinkedHashMap<>();
        if (items == null) {
            return byKey;
        }
        for (QlzgParamSchemaItem item : items) {
            if (item.getKey() != null && !item.getKey().isBlank()) {
                byKey.putIfAbsent(item.getKey(), item);
            }
        }
        return byKey;
    }

}
