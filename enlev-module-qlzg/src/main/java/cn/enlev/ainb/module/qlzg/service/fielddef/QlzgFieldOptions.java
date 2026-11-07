package cn.enlev.ainb.module.qlzg.service.fielddef;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * {@code qlzg_field_def.options_json} 的<b>唯一</b>一处解析
 *
 * <h3>🔴 为什么要有这个类：两个消费方问的是同一份数据的两个问题</h3>
 * <ul>
 *   <li><b>写入侧</b>（{@code QlzgExtFieldValidator#validateAgainstOptions}）问
 *       「提交的这个码<b>在不在</b>可选值里」——它要的是 {@code value} 的集合。</li>
 *   <li><b>导出侧</b>（{@code QlzgExtColumnExporter#renderCell}）问
 *       「这个码<b>显示成什么</b>」——它要的是 {@code value → label} 的映射。</li>
 * </ul>
 *
 * <p>两侧各写一个递归 walker 的话，漂的方向很具体：一边认 {@code children}（级联/树的二级选项）、
 * 另一边不认，于是<b>写入时二级选项被判成「不在可选值里」</b>（保存失败，报错还说清了可选值，
 * 而用户看到的那个可选值列表里明明有它）；或者反过来，导出时二级码原样落进 Excel，
 * 而详情页显示的是标签 —— 同一份数据两个出口不一致，正是 {@code attrSchema.ts} 那份文件头
 * 反复在防的事。
 *
 * <h3>🔴 递归，因为 {@code cascader} / {@code tree} 的选项是带 {@code children} 的树</h3>
 * 只收顶层的话，任何二级选项都读不到。
 *
 * <h3>🔴 从解析出来的根一路递归，<b>不认死容器路径</b></h3>
 * {@code options_json} 的正规形状是<b>与控件无关</b>的 {@code {options: [{label, value, children?}], props: {…}}}
 * （见前端 {@code api/qlzg/fieldDef/index.ts} 里 {@code QlzgFieldOptions} 的注释）。
 * 「这一份选项该塞进 rule 的哪个键」是<b>渲染</b>的事，由前端
 * {@code FormCreate/src/utils/optionTargets.ts} 那张表决定，而不是存进库里：
 * {@code select} 塞根上的 {@code options}、{@code cascader} 塞 {@code props.options}、
 * {@code elTreeSelect} / {@code tree} 塞 {@code props.data}（后者的 {@code valueKey} 还是
 * {@code id} 不是 {@code value}）。存「容器原样」会逼着字段管理页的选项编辑器
 * <b>也</b>认这张表，于是同一份判据住在两个地方。
 *
 * <p>那为什么这里仍然从根递归、而不是只读 {@code parsed.get("options")}？
 * 因为读不出选项的失效方式是<b>静默</b>的：写入侧退回「不查可选值」
 * （表现为「级联字段填什么都不拦」）、导出侧退回「原样写码」，两处都不报错，
 * 且都离病因很远。正规形状由前端保证、库里却<b>没有</b>任何约束能拦住一行手工写歪的数据，
 * 所以这里宁可多走一层：对正规形状结果完全相同，对写歪的那一行还能读出码来。
 *
 * <h3>🔴 读不出 JSON 时<b>降级</b>成空表，不抛异常</h3>
 * 写入侧：退回「不查可选值」。定义那一侧（{@code QlzgFieldDefServiceImpl}）已经保证落库的是
 * 合法 JSON，所以走到这里说明有人手工改坏了库 —— 一行坏配置不该让所有宿主都改不动。
 * 导出侧：退回「原样写码」。
 * 两侧都要在降级时留痕，否则「这个字段没有可选值」会有两种无法区分的事实。
 *
 * @author 走进新时代
 */
@Slf4j
public final class QlzgFieldOptions {

    private QlzgFieldOptions() {
    }

    /** 一份空的选项表：既没有可选值，也没有码到标签的映射 */
    public static final OptionTable EMPTY = new OptionTable(Set.of(), Map.of());

    /**
     * 一个字段的选项表
     *
     * @param values 全部 {@code value}（含 {@code children} 里的），<b>保持定义里的顺序</b>——
     *               写入侧报错时会把这个集合印给用户看，顺序乱了那句话就没法与界面对照
     * @param labels {@code value → label}。🔴 <b>只收同时有 value 与 label 的节点</b>：
     *               一个没有 label 的选项在界面上渲染成空白，导出时也就只能原样写码 ——
     *               凭空补一个标签等于替机构编了一个它没声明过的名字
     */
    public record OptionTable(Set<String> values, Map<String, String> labels) {
    }

    /**
     * 解析一个字段定义的 {@code options_json}
     *
     * <p>⚠️ 一次导出会调「列数」次（<b>不是</b>「行数 × 列数」次）——
     * 调用方必须把结果<b>提到行循环之外</b>，否则 20000 行 × 5 列就是 10 万次 JSON 解析。
     *
     * @param def 字段定义，可为 null（按空表处理）
     * @return 永不为 null；没有选项、JSON 为空或读不出来时返回 {@link #EMPTY}
     */
    public static OptionTable tableOf(QlzgFieldDefDO def) {
        if (def == null || StrUtil.isBlank(def.getOptionsJson())) {
            return EMPTY;
        }
        Map<String, Object> parsed = JsonUtils.parseMap(def.getOptionsJson());
        if (parsed == null) {
            log.warn("[tableOf][字段定义({}) 的 options_json 不是合法 JSON，本次按「没有可选值」处理。原文({})]",
                    def.getFieldKey(), StrUtil.maxLength(def.getOptionsJson(), 200));
            return EMPTY;
        }
        Set<String> values = new LinkedHashSet<>();
        Map<String, String> labels = new LinkedHashMap<>();
        // 🔴 从根开始，不从 parsed.get("options") 开始。理由见类注释「不认死容器路径」那一段
        collect(parsed, values, labels);
        return values.isEmpty() && labels.isEmpty() ? EMPTY : new OptionTable(values, labels);
    }

    /**
     * 递归收集 {@code value} 与 {@code value → label}
     *
     * <p>🔴 遍历 map 的<b>全部</b>值而不是只看 {@code children} 这一个键名：
     * 树形选项的子节点键名在不同控件上并不统一（{@code children} / {@code options}），
     * 按契约声明去认键名就要在契约里再加一个字段，而全量递归对这两种形状都对。
     *
     * <p>⚠️ 代价是「{@code props} 里恰好有个键叫 {@code value}」也会被当成一个选项收进来。
     * 契约里目前只有条码/二维码控件（{@code Barcode}）有 {@code props.value}（码的内容，
     * 支持 {@code {字段}} 插值），而它 {@code storage = none}、根本进不了扩展字段
     * （{@code QlzgExtFieldValidator#unsupportedReason} 那一步就拦下了），所以撞不上。
     * 真撞上了也无害：写入侧多认一个可选值、导出侧多一条永远命不中的映射，
     * 都不会让一条<b>合法</b>数据被拒。反过来，为了躲这个假想冲突去认死容器路径，
     * 代价是级联与树形字段<b>当下就</b>丢掉校验和标签。
     */
    private static void collect(Object node, Set<String> values, Map<String, String> labels) {
        if (node instanceof Map<?, ?> map) {
            Object value = map.get("value");
            if (value != null) {
                String key = String.valueOf(value);
                values.add(key);
                Object label = map.get("label");
                if (label != null) {
                    labels.putIfAbsent(key, String.valueOf(label));
                }
            }
            for (Object child : map.values()) {
                collect(child, values, labels);
            }
        } else if (node instanceof Iterable<?> iterable) {
            for (Object child : iterable) {
                collect(child, values, labels);
            }
        }
    }

}
