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
                "clauseRef", "boundRules"), actual,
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
