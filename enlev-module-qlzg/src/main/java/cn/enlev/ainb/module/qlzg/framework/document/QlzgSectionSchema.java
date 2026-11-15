package cn.enlev.ainb.module.qlzg.framework.document;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * {@code qlzg_category.section_schema} 的解析结果 —— 章节子树的<b>只读</b>视图
 *
 * <h3>🔴 为什么要有这么一个类，而不是各处自己 {@code map.get("nodes")}</h3>
 * 同一棵树有<b>两个</b>消费者、<b>三个</b>读取时刻：
 * <ul>
 * <li><b>模板发布</b>（I4-b 的闸 B）：把品类的 {@code section_schema} 冻进
 *     {@code qlzg_template_version.section_schema_snapshot}；</li>
 * <li><b>报告创建</b>（{@code QlzgReportServiceImpl}）：按快照实例化
 *     {@code qlzg_report_section}。</li>
 * </ul>
 * 🔴 两处对「这棵树长什么样」的理解<b>必须逐字节一致</b>：
 * 发布时认为合法的树，实例化时也必须能走出来。各自 {@code get} 的话，
 * 一处漏读 {@code children} 的表现是「模板发布成功、报告只有 14 节、
 * 五个方法子节全不见了」—— 而 {@code qlzg_report_section} 少几行<b>不报错</b>，
 * 渲染出来的 Word 也<b>不报错</b>（占位符都在，只是少了几段正文）。
 *
 * <h3>🔴 本类<b>只解析、不校验业务规则</b>，唯一的例外是 {@link #sortViolations()}</h3>
 * 后者之所以放这里，是因为它是<b>树形状</b>的性质（子节的 sort 有没有越过下一个主干节），
 * 与「谁在读这棵树」无关；而「这个品类停用了没有」那类校验留在 Service。
 *
 * <p>🔴 {@link #sortViolations()} 返回<b>清单</b>而不是抛异常：
 * 闸 B 要一次把全部问题报给改品类的人（改一条、发布、再报下一条要循环十几次），
 * 而抛异常只能报第一条。调用方按「非空即不合法」处理。
 *
 * @author 走进新时代
 */
public record QlzgSectionSchema(String schemaVersion, String clauseStandard, List<Node> nodes) {

    /**
     * 一个章节节点
     *
     * @param code        章节码（{@code S07} / {@code S07-1}），全局唯一，
     *                    与 {@code qlzg_report_section.section_code} 同一个码空间
     * @param title       章节标题
     * @param level       层级，主干为 1、{@code children} 为 2，2.0 起有第三层（S07-1-1…S07-1-7）
     * @param sort        同级顺序。🔴 种子里主干用 100 的倍数、子节落在
     *                    「父节 sort」与「父节的下一个兄弟 sort」之间，于是
     *                    <b>扁平按 sort 升序就是文档顺序</b>（{@link #sortViolations()} 校这件事）
     * @param required    是否必需。🔴 唯一的功能消费者是
     *                    {@code QlzgSectionFactExtractor#treeDiff} 的 R01
     *                    {@code missingRequiredCount}；闸 B 的必填位来自
     *                    {@code param_schema.required}，<b>不是这里</b>
     * @param clauseRef   准则条款号，整串存（G-04 校验有效性）
     * @param fieldKeys   本节声明的 {@code field_key}，<b>可空清单</b>（S03 就没有）
     * @param boundRules  本节绑定的规则码（R20 挂在 S07A/S07B 上）
     * @param methodCode  仅方法子节有（{@code MARKET_COMPARISON} 这类）
     * @param children    子节，<b>任意深度</b>（{@code parseNode} 是递归的）。
     *                    ⚠️ 脚本 06 的自检只查
     *                    {@code $.nodes[*]} 与 {@code $.nodes[*].children[*]} 两层，
     *                    所以第三层的形状<b>没有任何 SQL 侧的断言在看</b> ——
     *                    靠 {@code QlzgSectionSchemaTest} 补
     */
    public record Node(String code, String title, int level, int sort, boolean required,
                       String clauseRef, List<String> fieldKeys, List<String> boundRules,
                       String methodCode, List<Node> children) {

        public boolean hasChildren() {
            return !children.isEmpty();
        }
    }

    /**
     * 从 {@code qlzg_template_version.section_schema_snapshot}（已反序列化的 Map）解析
     *
     * @throws IllegalArgumentException 快照为空、不是对象、或缺 {@code nodes} 数组。
     *                                  🔴 抛的是 {@code IllegalArgumentException} 而不是
     *                                  {@code ServiceException}：本类是纯函数、不认错误码，
     *                                  由调用方翻译成 {@code CATEGORY_SCHEMA_INVALID}
     */
    public static QlzgSectionSchema parse(Map<String, Object> snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            throw new IllegalArgumentException("section_schema 快照为空");
        }
        Object rawNodes = snapshot.get("nodes");
        if (!(rawNodes instanceof List<?> nodeList)) {
            throw new IllegalArgumentException("section_schema 缺少 nodes 数组");
        }
        List<Node> nodes = new ArrayList<>(nodeList.size());
        for (Object rawNode : nodeList) {
            nodes.add(parseNode(rawNode, 1));
        }
        return new QlzgSectionSchema(
                asString(snapshot.get("schema_version")),
                asString(snapshot.get("clause_standard")),
                Collections.unmodifiableList(nodes));
    }

    /**
     * 从 {@code qlzg_category.section_schema}（原始 JSON 串）解析
     *
     * <p>🔴 品类那一列是 {@code String}，模板版本那一列是 {@code Map} ——
     * 同一个事实的两种存法（品类存原文、版本存反序列化结果，因为版本要被
     * {@code JacksonTypeHandler} 整体冻结）。两个重载保证「先转成 Map 再解析」
     * 这一步只有一份实现。
     */
    public static QlzgSectionSchema parseJson(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("section_schema 为空串");
        }
        Map<String, Object> snapshot = JsonUtils.parseObject(json, Map.class);
        return parse(snapshot);
    }

    /**
     * 🔴 sort 交叉检查：<b>每一层</b>的子节 sort 都必须落在「父节 sort」与「父节的下一个兄弟 sort」之间
     *
     * <p>🔴🔴 这一条不是洁癖。<b>扁平按 sort 升序就是文档顺序</b>这个前提，
     * 全靠种子里「主干用 10 的倍数、子节用 71…75」这套交错编号撑着。
     * 而 {@code section_schema} 是<b>机构可以改</b>的（品类管理页）——
     * 有人给 S07 加一个子节、顺手写了 {@code sort = 85}，
     * 于是「市场比较法」排到了 S08「实地查勘」<b>之后</b>。
     *
     * <p>🔴 后果链条上<b>没有一处会报错</b>：品类自检只数节点个数（脚本 06:730），
     * 闸 B 只查占位符闭合，渲染照出、Word 照排。评估师拿到的是一份
     * 「方法推导写在查勘记录后面」的法定报告，而那正是形式瑕疵。
     *
     * <p>🔴 所以本方法在<b>两个</b>时刻都要跑：模板发布时（改品类的人当场看到）
     * 与报告创建时（防止「品类改坏了、但模板是改之前发布的」这种时间差）。
     *
     * <h3>🔴 递归到<b>任意深度</b>，不是只校前两层</h3>
     * 2.0 的树加了第三层（S07-1 的七个测算子节 S07-1-1…S07-1-7）。
     * 原先这里写的是「外层 {@code nodes} + 内层 {@code parent.children()}」的两层循环，
     * 于是<b>第三层的 sort 写错了任何地方都不报</b> ——
     * 而第三层恰好是最容易写错的一层：它要塞进 710 与 720 之间那 9 个整数里。
     *
     * <p>🔴 递归时上界的传递有一处<b>不能想当然</b>：<b>最后一个</b>子节没有「下一个兄弟」，
     * 它的子树上界必须<b>继承本层的上界</b>。S08-1（sort=810）是 S08 的独子，
     * 它自己的子节上界不是「无穷大」，而是 S08 的下一个兄弟 S09（sort=900）——
     * 写成无穷大的话，一个 {@code sort = 950} 的孙节点会被判合法，
     * 而它在扁平序里排到了 S09「评估假设」<b>之后</b>。
     *
     * @return 违规描述清单，<b>空 = 合法</b>
     */
    public List<String> sortViolations() {
        List<String> violations = new ArrayList<>();
        checkSiblings(nodes, "主干节", null, null, violations);
        return violations;
    }

    /**
     * 一层兄弟节点的 sort 检查，并对每个有子节的节点递归下去
     *
     * @param siblings  同一层的节点，<b>按声明顺序</b>
     * @param levelLabel 报错里怎么称呼这一层，只为可读
     * @param lower     下界：这一层的第一个节点要大于它（= 父节）；顶层传 {@code null}
     * @param upper     上界：这一层的<b>每一个</b>节点都要小于它（= 父节的下一个兄弟）；
     *                  {@code null} = 无穷大（最后一个主干节）
     */
    private static void checkSiblings(List<Node> siblings, String levelLabel,
                                      Bound lower, Bound upper, List<String> violations) {
        Bound previous = lower;
        for (int i = 0; i < siblings.size(); i++) {
            Node node = siblings.get(i);
            if (previous != null && node.sort() <= previous.sort()) {
                violations.add(levelLabel + " " + node.code() + " 的 sort(" + node.sort()
                        + ") 没有大于它前一个节点 " + previous.code()
                        + " 的 sort(" + previous.sort() + ")");
            }
            if (upper != null && node.sort() >= upper.sort()) {
                violations.add(levelLabel + " " + node.code() + " 的 sort(" + node.sort()
                        + ") 越过或等于了 " + upper.code() + " 的 sort(" + upper.sort()
                        + ")，文档顺序会错位");
            }
            previous = new Bound(node.code(), node.sort());
            if (!node.hasChildren()) {
                continue;
            }
            // 🔴 最后一个子节没有下一个兄弟，它的子树上界【继承】本层的上界，
            //    不是无穷大 —— 见 sortViolations() 注释里 S08-1 那个例子
            Node next = (i + 1 < siblings.size()) ? siblings.get(i + 1) : null;
            Bound childUpper = next != null ? new Bound(next.code(), next.sort()) : upper;
            checkSiblings(node.children(), "子节", previous, childUpper, violations);
        }
    }

    /** 一个 sort 边界，带上码只为报错能说出「越过了谁」 */
    private record Bound(String code, int sort) {
    }

    /**
     * 把章节树<b>拍平</b>成一份清单，深度优先、父节点在子节点之前
     *
     * <p>🔴 顺序就是<b>声明顺序</b>，与 {@link #declaredFieldKeys()} 同源同序：
     * 那份顺序是 §11 定的章节编排，闸 B ③ 的 {@code SECTION_SORT_VIOLATION} 判的也是它。
     * 消费方（前端的两处下拉）**不要**再按 {@code sort} 重排 ——
     * 重排之后「下拉里的顺序」与「报告目录的顺序」就成了两件事，而它们本来是一件事。
     *
     * <p>⚠️ 这个方法的存在是为了<b>消灭重复的递归</b>：话术服务里已经有一份
     * {@code collectSectionCodes}（收码），品类 Controller 要收的是<b>整节</b>。
     * 两份长得几乎一样的递归迟早会漂开，而漂开的表现是「某一层的章节在下拉里选不到」——
     * 那一层的用户看不出是遍历漏了，只会以为章节码写错了。
     */
    public List<Node> flatten() {
        List<Node> out = new ArrayList<>();
        for (Node node : nodes) {
            collectNodes(node, out);
        }
        return out;
    }

    private static void collectNodes(Node node, List<Node> sink) {
        sink.add(node);
        for (Node child : node.children()) {
            collectNodes(child, sink);
        }
    }

    /**
     * 全部节点的 {@code field_keys} 并集（含子节），按首次出现顺序去重
     *
     * <p>🔴 这就是脚本 06 自检 ③（{@code JSON_TABLE} 那两条，773/780 行）在 Java 里的等价物：
     * 「允许的 {@code field_key} = {@code param_schema} 的键 ∪ {@code section_schema}
     * 声明的键」。闸 B 的正向检查（模板里每个 {@code {{x}}} 都要在品类字段清单里）
     * 用的正是这个并集。
     */
    public List<String> declaredFieldKeys() {
        List<String> keys = new ArrayList<>();
        for (Node node : nodes) {
            collectFieldKeys(node, keys);
        }
        return keys;
    }

    private static void collectFieldKeys(Node node, List<String> sink) {
        for (String key : node.fieldKeys()) {
            if (!sink.contains(key)) {
                sink.add(key);
            }
        }
        for (Node child : node.children()) {
            collectFieldKeys(child, sink);
        }
    }

    /**
     * 声明了 {@code fieldKey} 的章节码清单，顺序与 {@link #flatten()} 一致（父在子前）
     *
     * <p>🔴 返回<b>清单</b>而不是「排在前面的那一节」：{@code field_keys} 在一棵树里
     * <b>可以</b>重复声明（S07-1…S07-5 五个方法子节各自声明
     * {@code method_name} / {@code method_params}，而父节 S07 也把它们声明了一遍），
     * 服务端替调用方挑一节，等于替评估师决定了「这一格属于哪一节」。
     * 决定错了的表现是<b>复核看不见这一格</b>：
     * {@code QlzgRuleFactLoader} 按 {@code section_id} 分组装载 {@code sections.*} 事实，
     * 而渲染走的是<b>另一份不分组</b>的索引，于是值照样渲进 Word、
     * 那一节在复核清单上恒为 0 字，<b>全程 200 无异常</b>。
     * 所以「不止一节声明」必须由调用方报错让人指定，本方法只如实报数。
     *
     * <p>🔴 这一份派生逻辑<b>只能有一份实现</b>：写字段（{@code QlzgReportFieldServiceImpl}
     * 在 {@code sectionId} 留空时反查）与作业台的「按模板补齐待填格」要的是同一个答案。
     * 各写一份的话，两处对「这一格属于哪一节」的理解会漂开，而漂开的表现恰好是上面那一种
     * —— 界面上补齐了、复核仍然看不见。
     *
     * @return 空清单 = 没有任何一节声明它。这<b>是</b>合法状态：
     *         报告编号、评估基准日、机构名那几格在 Word 的页眉或首页表格里，
     *         而 {@code S99}（{@code QlzgPlatformTemplateFactory} 的兜底节）
     *         刻意<b>不在</b> {@code section_schema} 里
     */
    public List<String> sectionCodesDeclaring(String fieldKey) {
        if (fieldKey == null || fieldKey.isBlank()) {
            return Collections.emptyList();
        }
        List<String> codes = new ArrayList<>();
        for (Node node : flatten()) {
            if (node.fieldKeys().contains(fieldKey)) {
                codes.add(node.code());
            }
        }
        return Collections.unmodifiableList(codes);
    }

    private static Node parseNode(Object raw, int expectedLevel) {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("section_schema 的第 " + expectedLevel
                    + " 层有一个节点不是对象");
        }
        String code = asString(map.get("code"));
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("section_schema 有一个节点缺 code");
        }
        List<Node> children = new ArrayList<>();
        if (map.get("children") instanceof List<?> childList) {
            // 🔴 这里是【递归】的（parseNode(rawChild, expectedLevel + 1)），
            //    所以任意深度的树都解析得出，而脚本 06 的自检只数节点个数、不看深度。
            //    第三层（S07-1-1…S07-1-7）在 2.0 的树里就存在。
            //    ⚠️ 曾有一条注释写「sortViolations() 只校验前两层」，那是当时的真话，
            //    也是本类第二个非递归点 —— 已一并递归化。改这一层的解析时
            //    记得去看 sortViolations() 是否还跟得上。
            for (Object rawChild : childList) {
                children.add(parseNode(rawChild, expectedLevel + 1));
            }
        }
        return new Node(
                code,
                asString(map.get("title")),
                asInt(map.get("level"), expectedLevel),
                asInt(map.get("sort"), 0),
                asBoolean(map.get("required")),
                asString(map.get("clause_ref")),
                asStringList(map.get("field_keys")),
                asStringList(map.get("bound_rules")),
                asString(map.get("method_code")),
                Collections.unmodifiableList(children));
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * 🔴 {@code level} 缺失时用<b>所在层数</b>兜底，不用 0：
     * {@code qlzg_report_section.level} 是 {@code NOT NULL DEFAULT 1}，
     * 兜 0 会写进一个「比主干还高一级」的章节，而前端缩进按 level 算 ——
     * 那一节会顶格显示在整份报告最前面。
     */
    private static int asInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static boolean asBoolean(Object value) {
        if (value instanceof Boolean flag) {
            return flag;
        }
        return value instanceof String text && Boolean.parseBoolean(text.trim());
    }

    private static List<String> asStringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item != null) {
                result.add(String.valueOf(item));
            }
        }
        return Collections.unmodifiableList(result);
    }

}
