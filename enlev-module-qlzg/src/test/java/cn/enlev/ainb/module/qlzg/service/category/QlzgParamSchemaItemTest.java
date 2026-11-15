package cn.enlev.ainb.module.qlzg.service.category;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link QlzgParamSchemaItem} 的 JSON 契约测试
 *
 * <h3>🔴 这个测试存在的理由：一次「静默丢字段」的真实故障</h3>
 * 本类<b>同时</b>是 {@code qlzg_category.param_schema} 的解析目标和
 * REST 响应体的一部分。便利方法 {@code isRequired()} / {@code isIndexed()}
 * 与 Lombok 为 {@code Boolean required} / {@code Boolean indexed} 生成的
 * {@code getRequired()} / {@code getIndexed()} 撞在同一个属性名上，
 * 于是给便利方法挂了 {@code @JsonIgnore} —— 启动不报错了，但 Jackson 的规则是：
 * <b>一个属性只要有任何一个访问器被 {@code @JsonIgnore} 标记、且没有任何访问器被
 * {@code @JsonProperty} 显式包含，整个属性就被摘掉</b>
 * （{@code POJOPropertiesCollector#_removeUnwantedProperties} 里
 * 「有 ignorals 且非 explicitly included → 整条 remove」那一支）。
 *
 * <p>摘掉的是<b>双向</b>：出参里再也没有 {@code required} / {@code indexed}，
 * 读库时这两个键也不认。后者的后果比前者严重得多 ——
 * {@code QlzgSubjectAttrsProcessor#normalize} 的必填校验与投影判定全都建在
 * {@code mustBePresent()} / {@code projectsIntoIndex()} 上，而它们读的是<b>反序列化之后</b>的字段。
 * 于是「建筑面积必填」变成「建筑面积选填」、「属性进索引投影」变成「一个都不进」，
 * 而这一切<b>没有任何一行日志</b>：库里明明写着 {@code "required": true}
 * （住宅抵押品类 36 项里 16 项 required、16 项 indexed）。
 *
 * <p>⚠️ 这类 bug 单测最容易漏，因为构造测试数据时用的是 setter
 * （{@code item.setRequired(true)}）而不是 JSON —— setter 绕过了整个属性发现机制。
 * 隔壁 {@code QlzgSubjectAttrsProcessorTest} 就是这么建的，所以它全绿而线上是坏的。
 * 下面每一条用例都<b>必须</b>从 JSON 字符串进来。
 *
 * <h3>为什么用裸 {@link ObjectMapper} 而不是 {@code JsonUtils}</h3>
 * {@code JsonUtils} 的 mapper 由 {@code EnlevJacksonAutoConfiguration#jsonUtils}
 * 在容器启动时注入，纯单元测试里它是 null。而本仓对 Jackson 的定制只有
 * Long / LocalDate / LocalDateTime 三类序列化器，<b>没有</b> {@code PropertyNamingStrategy}
 * 也没有可见性覆盖 —— 属性发现这一步与裸 mapper 完全一致，所以裸 mapper 就是 faithful 的。
 *
 * @author 走进新时代
 */
class QlzgParamSchemaItemTest {

    private static final TypeReference<List<QlzgParamSchemaItem>> ITEM_LIST =
            new TypeReference<>() {
            };

    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * 库里 {@code param_schema} 的真实形状（取自脚本 06 的住宅抵押品类）：
     * snake_case 的键与 camelCase 的键混在一起，{@code required} / {@code indexed} 都有
     */
    private static final String DB_JSON = """
            [
              {"key":"building_area","label":"建筑面积","type":"DECIMAL","unit":"㎡",
               "scope":"SUBJECT_ATTR","required":true,"indexed":true,
               "scale":2,"rounding":"HALF_UP","range":{"min":1,"max":100000}},
              {"key":"usable_area_ratio","label":"得房率","type":"DECIMAL","unit":"%",
               "scope":"SUBJECT_ATTR","required":false,
               "scale":4,"rounding":"HALF_UP","range":{"min":0.3,"max":1.0}},
              {"key":"valuation_purpose","label":"评估目的","type":"ENUM","scope":"PARAM",
               "default_strategy":"PROMPT_USER","options":["抵押","转让"],
               "field_kind":"TEXT","clause_ref":"中评协〔2018〕35号","bound_rules":["R29"]}
            ]
            """;

    private List<QlzgParamSchemaItem> parse() throws Exception {
        return mapper.readValue(DB_JSON, ITEM_LIST);
    }

    // ==================== 读库方向 ====================

    @Test
    @DisplayName("读库：required / indexed 必须真的落进字段——它们撑着必填校验与索引投影")
    void requiredAndIndexedSurviveDeserialization() throws Exception {
        List<QlzgParamSchemaItem> items = parse();

        QlzgParamSchemaItem buildingArea = items.get(0);
        assertTrue(buildingArea.mustBePresent(),
                "库里写的是 \"required\": true，解析完却是 false —— 必填校验会静默失效");
        assertTrue(buildingArea.projectsIntoIndex(),
                "库里写的是 \"indexed\": true，解析完却是 false —— qlzg_subject_index 会一行都不写");
        assertEquals(Boolean.TRUE, buildingArea.getRequired());
        assertEquals(Boolean.TRUE, buildingArea.getIndexed());

        // 🔴 显式 false 也要认，否则「区分缺键与 false」这条设计（字段用 Boolean 的理由）就没了
        assertFalse(items.get(1).mustBePresent());
        assertEquals(Boolean.FALSE, items.get(1).getRequired());
        // 缺键必须是 null，不能被顺手归一成 false
        assertNull(items.get(2).getRequired(),
                "缺键应当留 null：Boolean 而不是 boolean 的全部理由就是这个区分");
    }

    // ==================== 出参方向 ====================

    @Test
    @DisplayName("出参：required / indexed 必须出现在响应体里，否则前端无法标必填、无法限长")
    void requiredAndIndexedSurviveSerialization() throws Exception {
        String json = mapper.writeValueAsString(parse().get(0));

        assertTrue(json.contains("\"required\":true"),
                "响应体里没有 required —— 前端的必填星号与提交前校验会整块失效，实际响应=" + json);
        assertTrue(json.contains("\"indexed\":true"),
                "响应体里没有 indexed —— 前端拿不到「进投影」这个信号，255 字上限与 8 位小数兜底都不会生效，实际响应=" + json);
    }

    @Test
    @DisplayName("🔴 出参：响应体的键集合必须逐字等于字段集合——多一个少一个都是 bug")
    void serializedKeysAreExactlyTheDeclaredFields() throws Exception {
        QlzgParamSchemaItem item = parse().get(1);
        assertTrue(item.storesFraction(), "前置条件：这一项的单位就是 %");

        Set<String> actual = new LinkedHashSet<>();
        mapper.readTree(mapper.writeValueAsString(item)).fieldNames().forEachRemaining(actual::add);

        // 🔴 这条断言是双向的：
        //    少键 = 便利方法上的 @JsonIgnore 把整条属性摘了（本次故障），前端拿不到 required；
        //    多键 = 某个 isXxx() 泄漏成虚拟属性，前端会看到一个库里根本没有、
        //           下一版随时可能消失的字段。
        //    只断言「包含 required」发现不了后者。
        assertEquals(Set.of("key", "label", "type", "unit", "scope", "required", "indexed",
                "scale", "rounding", "range", "options", "defaultStrategy", "fieldKind",
                "clauseRef", "boundRules",
                // 因素级修正模型的 4 个可空属性（A-1）。
                // 🔴 factorItem() 刻意【不在】这个清单里——它是便利方法而不是属性，
                //    它出现在这里就说明它被 Jackson 当成了 getter，
                //    而本类已经因为 isXxx()/getXxx() 撞名栽过一次（整条属性被双向摘掉）
                "factorGroup", "factorSort", "chainParamKey", "refTableCode",
                // 🔴 hiddenFromReport() 同理：便利方法，不是属性
                "reportVisible"), actual,
                "响应体的键集合与 QlzgParamSchemaItem 的字段不一致");
    }

    // ==================== 命名口径 ====================

    @Test
    @DisplayName("snake_case 只在读库时认，出参一律 camelCase——@JsonAlias 而不是 @JsonProperty 的全部理由")
    void snakeCaseIsReadButNeverWritten() throws Exception {
        QlzgParamSchemaItem param = parse().get(2);

        // 读：snake_case 认得
        assertEquals("PROMPT_USER", param.getDefaultStrategy());
        assertEquals("TEXT", param.getFieldKind());
        assertEquals("中评协〔2018〕35号", param.getClauseRef());
        assertEquals(List.of("R29"), param.getBoundRules());

        // 写：camelCase，与本仓其余接口口径一致
        String json = mapper.writeValueAsString(param);
        assertTrue(json.contains("\"defaultStrategy\":\"PROMPT_USER\""), "实际响应=" + json);
        assertTrue(json.contains("\"fieldKind\":\"TEXT\""), "实际响应=" + json);
        assertTrue(json.contains("\"clauseRef\":"), "实际响应=" + json);
        assertTrue(json.contains("\"boundRules\":[\"R29\"]"), "实际响应=" + json);
        assertFalse(json.contains("default_strategy"), "出参不该出现 snake_case，实际响应=" + json);
    }

    @Test
    @DisplayName("range 用 BigDecimal：0.3 这个下限在 double 下不精确，闭区间会判成小于下限")
    void rangeKeepsExactDecimalBoundaries() throws Exception {
        QlzgParamSchemaItem.Range range = parse().get(1).getRange();

        assertEquals(new BigDecimal("0.3"), range.getMin());
        assertEquals(new BigDecimal("1.0"), range.getMax());
    }

    // ==================== 因素级修正模型（A-1）====================

    /**
     * 🔴 库里 {@code param_schema} 的 4 个因素键必须真的读进来
     *
     * <p>这条用例的存在理由与 {@code readRequiredAndIndexedFromSnakeCaseKeys} 一模一样：
     * 它们撑着聚合器的分组（{@code factor_group}）、报告因素表的渲染次序
     * （{@code factor_sort}）、闸 B 的必填跳过（{@code factorItem()}），
     * 而「{@code @JsonAlias} 写错一个键名」的表现是<b>解析出 null、全程无日志</b> ——
     * 于是 53 个因素项一个都不是因素项，闸 B 报「模板缺 53 个字段」、
     * 平台模板永远发布不出去，而报错指向模板不指向品类配置。
     */
    @Test
    @DisplayName("🔴 读库：factor_group / factor_sort / chain_param_key / ref_table_code 四个 snake_case 键")
    void readsFactorKeysFromSnakeCase() throws Exception {
        List<QlzgParamSchemaItem> items = mapper.readValue("""
                [
                  {"key":"floor","label":"楼层","type":"DECIMAL","scope":"SUBJECT_ATTR",
                   "required":false,"indexed":false,"scale":4,
                   "factor_group":"LOCATION","factor_sort":3,"chain_param_key":"adj_location",
                   "ref_table_code":"ref_floor_price_diff_city"}
                ]""", ITEM_LIST);
        QlzgParamSchemaItem floor = items.get(0);

        assertEquals("LOCATION", floor.getFactorGroup());
        assertEquals(3, floor.getFactorSort());
        assertEquals("adj_location", floor.getChainParamKey());
        assertEquals("ref_floor_price_diff_city", floor.getRefTableCode());
        assertTrue(floor.factorItem(), "声明了 factor_group 就是可填的因素项");
    }

    /**
     * 🔴 分组有<b>九个</b>、修正链只有<b>五步</b>，{@code LAND} 与 {@code BUILDING}
     * <b>都</b>归到 {@code adj_physical}
     *
     * <p>这条断言钉的是「两个不同的 {@code factorGroup} 可以共用一个 {@code chainParamKey}」，
     * 而不是钉某个具体品类的配置 —— 后者是脚本 36 的事。
     *
     * <p>它防的错配在 {@link QlzgParamSchemaItem#getChainParamKey()} 的注释里写了全过程：
     * 若把两个字段都写成五个取值，「土地 5 项 + 建筑物 20 项」会各自算出一个类别合计，
     * 于是实物修正被<b>施加两次</b>（两个 {@code ChainStep} 各带一个系数），
     * 而连乘积仍在 R34 的 {@code [0.6, 1.6]} 之内 —— <b>不报错</b>，只是评估值偏低约 4%。
     * 那是一个要归档 30 年的数。
     */
    @Test
    @DisplayName("🔴 九个分组映射到五步修正链：LAND 与 BUILDING 共用 adj_physical，不能各算一个合计")
    void twoFactorGroupsMayShareOneChainStep() throws Exception {
        List<QlzgParamSchemaItem> items = mapper.readValue("""
                [
                  {"key":"land_shape","label":"土地形状","scope":"SUBJECT_ATTR",
                   "factor_group":"LAND","factor_sort":1,"chain_param_key":"adj_physical"},
                  {"key":"building_structure","label":"建筑结构","scope":"SUBJECT_ATTR",
                   "factor_group":"BUILDING","factor_sort":1,"chain_param_key":"adj_physical"}
                ]""", ITEM_LIST);
        QlzgParamSchemaItem land = items.get(0);
        QlzgParamSchemaItem building = items.get(1);

        assertTrue(land.factorItem() && building.factorItem());
        assertNotEquals(land.getFactorGroup(), building.getFactorGroup(),
                "前置条件：这是两个不同的显示分组（报告的因素表要各出一行小标题）");
        assertEquals(land.getChainParamKey(), building.getChainParamKey(),
                "但它们必须归到同一步修正链上，否则实物修正会被施加两次");
    }

    /**
     * 非因素项的 {@code factorItem()} 必须为假
     *
     * <p>🔴 两个消费方各自的失效方向都是静默的（见 {@code factorItem()} 的注释）：
     * 闸 B 少跳一个 → 必填占位符多一个 → 平台模板发不出去；
     * 聚合器多收一个 → {@code n_k} 加一 → {@code (n_k − 1) × 100} 跟着变 →
     * 类别合计偏 100、修正系数偏约 1%，报告照出、无异常。
     *
     * <p>⚠️ 三种「不是因素项」的形状都要覆盖：没有这个键、键为 null、键是空白串。
     * 后两种在库里是真实存在的（MySQL 的 {@code json} 列会把显式 null 保留下来），
     * 而 {@code factorGroup != null && !factorGroup.isBlank()} 这个判据
     * 漏掉 {@code isBlank()} 的话，一个 {@code "factor_group": "  "} 的项
     * 就成了因素项 —— 它没有分组可归，聚合器会在类别合计那一步炸，
     * 报错文案是「这个类别下没有声明任何因素项」。
     */
    @Test
    @DisplayName("factorItem()：无键 / null / 空白串三种形状都不是因素项")
    void nonFactorItemsAreRecognised() throws Exception {
        List<QlzgParamSchemaItem> items = mapper.readValue("""
                [
                  {"key":"building_area","label":"建筑面积","scope":"SUBJECT_ATTR","required":true},
                  {"key":"capitalization_rate","label":"资本化率","scope":"PARAM",
                   "factor_group":null,"chain_param_key":null},
                  {"key":"typo_item","label":"配错了的项","scope":"SUBJECT_ATTR",
                   "factor_group":"   "}
                ]""", ITEM_LIST);

        assertFalse(items.get(0).factorItem(), "没有 factor_group 键");
        assertNull(items.get(0).getFactorSort(), "非因素项没有组内次序这个概念");
        assertFalse(items.get(1).factorItem(), "显式 null");
        assertFalse(items.get(2).factorItem(), "空白串——判据里 isBlank() 那一半防的就是它");
    }

    @Test
    @DisplayName("🔴 出参：4 个因素键以 camelCase 出现，snake_case 一个都不许泄漏")
    void factorKeysAreWrittenAsCamelCase() throws Exception {
        String json = mapper.writeValueAsString(parse().get(1));

        // parse().get(1) 是得房率那一项，不是因素项：4 个键都该以 null 出参，
        // 🔴 而「以 null 出参」正是断言的目的——键必须在响应体里【存在】，
        //    前端按 key 存在与否渲染列，少了键与「值为空」在 JS 里是两个分支
        assertTrue(json.contains("\"factorGroup\":null"), "实际响应=" + json);
        assertTrue(json.contains("\"factorSort\":null"), "实际响应=" + json);
        assertTrue(json.contains("\"chainParamKey\":null"), "实际响应=" + json);
        assertTrue(json.contains("\"refTableCode\":null"), "实际响应=" + json);
        for (String snake : List.of("factor_group", "factor_sort", "chain_param_key", "ref_table_code")) {
            assertFalse(json.contains(snake), "出参不该出现 snake_case，实际响应=" + json);
        }
    }

    // ==================== 上纸与否（report_visible）====================

    /**
     * 🔴 三态都要认，而缺键落在<b>上纸</b>那一侧
     *
     * <p>方向是刻意选的：忘了标的后果是<b>纸上多印一行</b>「城市：510100」（读者一眼看得见），
     * 而不是<b>正文静默少一段</b>（那才是本仓的形状）。也因此库里存量 42 项一个都不用回填。
     *
     * <p>它撑着的两个消费方是 {@code QlzgTemplateGateB#requiredFieldsFor} 的
     * 反向检查与 {@code QlzgPlatformTemplateFactory} 的补位节 S99 ——
     * 而「{@code @JsonAlias} 写错一个键名」的表现照旧是<b>解析出 null、全程无日志</b>：
     * 三个内部码会被 S99 捞回去，纸上多出一章「其他必要信息」，
     * 内容还是那三行编号，正是脚本 35 纪律 5 当初要消灭的形状原样回来。
     *
     * <p>🔴 <b>变异验证</b>（本条用例的非冗余证明）：把 {@code hiddenFromReport()} 的判据从
     * {@code Boolean.FALSE.equals(reportVisible)} 改成 {@code !Boolean.TRUE.equals(reportVisible)}
     * （= 缺键也算不上纸）⇒ 三个类<b>共红 8 条</b>，本条是 {@code QlzgParamSchemaItemTest}
     * 里唯一红的那一条。波及面之所以比「删掉闸 B 那句守卫」（只红 4 条）大，
     * 是因为夹具里<b>绝大多数</b>项都没声明这个键，方向一反它们全部变成「不上纸」⇒
     * 必填集空掉、补位节空掉、版式跟着变。也就是说：<b>方向</b>比<b>守卫</b>更承重，
     * 而方向只有本条用例在钉（闸 B 那两条钉的是消费方）。
     * 两次变异的完整清单见 {@code QlzgTemplateGateBTest#内部码不产生必填位} 的 javadoc。
     */
    @Test
    @DisplayName("🔴 读库：report_visible 的三态——显式 false 才算不上纸，缺键与 true 都是上纸")
    void readsReportVisibleFromSnakeCase() throws Exception {
        List<QlzgParamSchemaItem> items = mapper.readValue("""
                [
                  {"key":"city_code","label":"城市","type":"STRING","scope":"SUBJECT_ATTR",
                   "required":true,"indexed":true,"report_visible":false},
                  {"key":"district_code","label":"区县","type":"STRING","scope":"SUBJECT_ATTR",
                   "required":true,"indexed":true,"report_visible":true},
                  {"key":"built_year","label":"建成年份","type":"INT","scope":"SUBJECT_ATTR",
                   "required":true,"indexed":true}
                ]""", ITEM_LIST);

        QlzgParamSchemaItem hidden = items.get(0);
        assertEquals(Boolean.FALSE, hidden.getReportVisible());
        assertTrue(hidden.hiddenFromReport(), "库里写的是 \"report_visible\": false");
        // 🔴 这一句是本字段存在的全部理由：它【不是】required 的替身
        assertTrue(hidden.mustBePresent(),
                "标了不上纸也照旧必填 —— 拿「改成选填」解决呈现问题会连带松掉标的属性校验，"
                        + "表现是「没填辖区码也能存」，然后召回静默返回 0 条、参数确认页查不到参数");
        assertTrue(hidden.projectsIntoIndex(), "照旧进投影：参数查表的辖区阶梯读的就是它");

        assertFalse(items.get(1).hiddenFromReport(), "显式 true 是上纸");
        assertEquals(Boolean.TRUE, items.get(1).getReportVisible());
        assertNull(items.get(2).getReportVisible(), "缺键留 null，不归一成 false");
        assertFalse(items.get(2).hiddenFromReport(),
                "缺键落在【上纸】那一侧：忘了标的后果是纸上多一行，不是正文静默少一段");
    }

    @Test
    @DisplayName("出参：report_visible 以 camelCase 出现，snake_case 不许泄漏")
    void reportVisibleIsWrittenInCamelCase() throws Exception {
        String json = mapper.writeValueAsString(mapper.readValue("""
                [{"key":"city_code","label":"城市","scope":"SUBJECT_ATTR","report_visible":false}]
                """, ITEM_LIST).get(0));

        assertTrue(json.contains("\"reportVisible\":false"), "实际响应=" + json);
        assertFalse(json.contains("report_visible"), "出参不该出现 snake_case，实际响应=" + json);
    }

    // ==================== 回归护栏 ====================

    @Test
    @DisplayName("🔴 护栏：每个属性只准有一个零参访问器——两个就会触发 Jackson 的整条摘除")
    void everyPropertyHasExactlyOneZeroArgAccessor() {
        // 这条用例不是测行为，是测<b>形状</b>：上面那些断言之所以曾经全部失败，
        // 是因为 required / indexed 各自有两个访问器（Lombok 的 getRequired()
        // 加手写的 isRequired()），其中一个挂了 @JsonIgnore。
        //
        // 🔴 光靠「JSON 里有 required」那两条断言不够：它们能发现这次的坏，
        //    但发现不了「又加了一个便利方法」这个<b>因</b>，而因出现时编译、启动、
        //    其余全部单测都是绿的。把因钉住，下一个人加 isXxx() 时会先撞上这条。
        Map<String, List<String>> accessorsByProperty = new LinkedHashMap<>();
        for (Method m : QlzgParamSchemaItem.class.getDeclaredMethods()) {
            if (m.getParameterCount() != 0 || m.isSynthetic()) {
                continue;
            }
            String property = propertyNameOf(m.getName());
            if (property != null) {
                accessorsByProperty
                        .computeIfAbsent(property, k -> new ArrayList<>())
                        .add(m.getName());
            }
        }

        assertFalse(accessorsByProperty.isEmpty(), "前置条件：Lombok 应当生成了 getter");
        accessorsByProperty.forEach((property, names) -> assertEquals(1, names.size(),
                "属性 " + property + " 有 " + names.size() + " 个访问器 " + names
                        + "。多于一个时，只要其中任何一个挂了 @JsonIgnore 且没有任何访问器被"
                        + " @JsonProperty 显式包含，Jackson 就会把整条属性摘掉（读写双向）。"
                        + "便利方法请改名成非访问器形状（见 mustBePresent / projectsIntoIndex"
                        + " / storesFraction / scopeEnum / typeEnum），不要靠注解压冲突"));

        // 没有对应字段的访问器会凭空多出一个响应键（库里没有、前端会看到）
        accessorsByProperty.forEach((property, names) -> {
            if (hasField(property)) {
                return;
            }
            for (String name : names) {
                assertTrue(isJsonIgnored(name),
                        name + " 没有同名字段，它会把「" + property + "」当成虚拟属性写进响应体；"
                                + "要么删掉，要么挂 @JsonIgnore");
            }
        });
    }

    /**
     * {@code getRequired()} / {@code isRequired()} → {@code required}；其余形状一律 null
     *
     * <p>🔴 只认 {@code get} / {@code is} 两个前缀，这正是 Jackson 认访问器的口径。
     * {@code mustBePresent()} / {@code scopeEnum()} 返回 null —— 它们对 Jackson 不存在，
     * 这也就是本类把便利方法全改成这个形状的全部理由。
     */
    private static String propertyNameOf(String methodName) {
        for (String prefix : new String[]{"get", "is"}) {
            if (methodName.length() > prefix.length()
                    && methodName.startsWith(prefix)
                    && Character.isUpperCase(methodName.charAt(prefix.length()))) {
                String tail = methodName.substring(prefix.length());
                return Character.toLowerCase(tail.charAt(0)) + tail.substring(1);
            }
        }
        return null;
    }

    private static boolean hasField(String name) {
        try {
            QlzgParamSchemaItem.class.getDeclaredField(name);
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    private static boolean isJsonIgnored(String methodName) {
        for (Method m : QlzgParamSchemaItem.class.getDeclaredMethods()) {
            if (m.getName().equals(methodName) && m.getParameterCount() == 0) {
                return m.isAnnotationPresent(JsonIgnore.class);
            }
        }
        return false;
    }

}
