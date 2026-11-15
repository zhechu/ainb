package cn.enlev.ainb.module.qlzg.engine.valuation;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次测算的<b>全部</b>输入（§11.4.1）
 *
 * <h3>🔴🔴 本类<b>不含任何品类专有字段</b>，这是 §2.4 预留决策 #1 的全部代价与全部收益</h3>
 * 24 个 {@code ValuationMethod} 共用这一个入参形状。
 * 于是「房地产的建筑面积」「设备的出厂年份」「无形资产的许可费率」
 * 都<b>不</b>是这里的字段，它们住在 {@link #subjectAttrs} 这个开放字典里，
 * 由 {@code qlzg_category.param_schema} 的 {@code scope=SUBJECT_ATTR} 项声明。
 *
 * <p>🔴 加一个品类专有字段（例如 {@code private BigDecimal buildingArea;}）看着更方便，
 * 后果是：加第 5 个品类就要改本类，而本类是<b>全部</b> 24 个方法的签名 ——
 * 改它等于让 I15（上市公司比较）、I18（机器设备）、I21（无形资产）、I22（矿业权 / 森林）
 * 四个迭代的实现类全部重新编译并重新过一遍确定性测试。
 * 而开放字典的代价只是「取不到值时返回 {@code null}」，
 * 那个 {@code null} 由 {@code CALCULATION_INPUT_REQUIRED} 兜住。
 *
 * <h3>🔴 全部集合字段都是 {@code LinkedHashMap} / {@code List}，不是 {@code HashMap}</h3>
 * §11.4.2 第 2 条。遍历顺序参与 {@code input_snapshot} 的 JSON 文本，
 * 而 D5 判据①比的是<b>文本</b>的哈希。装配方（{@code QlzgCalcEngineServiceImpl}）
 * 必须用 {@code LinkedHashMap}；本类的 getter 原样返回，<b>不</b>做防御性拷贝 ——
 * 拷一次就多一次「顺序由谁决定」的问题。
 *
 * <h3>🔴 时间只有一个来源：{@link #baseDate}</h3>
 * §11.4.2 第 3 条。它的源头是 {@code qlzg_project.base_date}，
 * 而<b>不是</b> {@code LocalDate.now()} 也不是 {@code System.currentTimeMillis()}。
 * 🔴 本类<b>刻意不提供</b>「取当前时间」的任何便捷方法 ——
 * 提供了就会有人用，而用了之后单元测试在一天内跑两遍永远是绿的，
 * 只有跨年那次才会暴露。
 *
 * @author 走进新时代
 */
@Data
@Builder
public class CalcContext {

    /**
     * 测算编号。🔴 可空：装配发生在落库<b>之前</b>，此时还没有编号。
     * 它<b>不许</b>参与指纹（自增编号，理由见 {@link FrozenParam#snapshotId()}）
     */
    private Long calculationId;

    private Long subjectId;

    private String subjectName;

    private Long projectId;

    /** 品类码，{@code ValuationMethod#supports} 的判据来源 */
    private String categoryCode;

    /**
     * 🔴 评估基准日，取自 {@code qlzg_project.base_date}
     *
     * <p>可为 {@code null}：立项时基准日还没定。此时任何用到时间的方法
     * （成本法的年限法、修正链的市场状况修正）都算不出来，
     * 由 {@code PROJECT_BASE_DATE_REQUIRED} 在装配阶段拦下。
     */
    private LocalDate baseDate;

    /**
     * 标的属性，取自 {@code qlzg_subject.attrs}（已按品类 schema 归一化）
     *
     * <p>🔴 键序与 {@code param_schema} 里 {@code scope=SUBJECT_ATTR} 项的顺序一致
     * （{@code QlzgSubjectAttrsProcessor#normalize} 就是这么装配的）。
     */
    private Map<String, Object> subjectAttrs;

    /**
     * 已冻结的参数口径，键是 {@code param_key}
     *
     * <p>🔴 这里是<b>已确认并已落 {@code qlzg_param_snapshot}</b> 的那一份，
     * 不是参数库的当前值。取当前值的话，改一次参数库就会让
     * 一份已出报告的算式对不上，而快照存在的理由就是不让这件事发生。
     */
    private Map<String, FrozenParam> params;

    /**
     * 🔴 已<b>终选</b>的可比案例（含 {@code score_detail}），按 {@code sort} 升序
     *
     * <p>不需要案例的方法（收益法 / 成本法 / 假设开发法）拿到的是空列表，
     * <b>不是</b> {@code null} —— 让方法实现去做 null 判断的话，
     * 漏判的那一个会在某个品类上 NPE，而 NPE 会被引擎记成一次 FAILED 测算。
     */
    private List<ScoredCase> caseSet;

    /**
     * 开关，例如期中 / 期末折现（{@code CashFlowEngine#SWITCH_DISCOUNT_CONVENTION}）
     *
     * <p>🔴 进 {@code input_snapshot}：两种口径差半个周期的折现，
     * 而它在结果值上看不出来 —— 不写进快照的话，
     * 三年后无人能解释这个数是怎么来的（§4.4 未核实事项①）。
     */
    private Map<String, Object> switches;

    /** 🔴 引擎版本号，取自 {@link QlzgCalcNumbers#ENGINE_VERSION}，参与指纹 */
    private String engineVersion;

    /** 取一个参数的数值型冻结值，不存在或不是数值型时返回 {@code null} */
    public BigDecimal paramNum(String paramKey) {
        FrozenParam param = params == null ? null : params.get(paramKey);
        return param == null ? null : param.numValue();
    }

    /** 取一个参数的文本 / 枚举型冻结值，不存在时返回 {@code null} */
    public String paramStr(String paramKey) {
        FrozenParam param = params == null ? null : params.get(paramKey);
        if (param == null) {
            return null;
        }
        return param.strValue() != null ? param.strValue()
                : (param.numValue() == null ? null : QlzgCalcNumbers.plain(param.numValue()));
    }

    /** 取一个参数的取值依据，不存在时返回 {@code null} */
    public String paramBasis(String paramKey) {
        FrozenParam param = params == null ? null : params.get(paramKey);
        return param == null ? null : param.basis();
    }

    /**
     * 取一个参数在<b>某个案例名次</b>上的逐案系数，没有则返回 {@code null}
     *
     * <p>🔴 键是 {@code sort}（{@code qlzg_case_match.sort}，即 {@link ScoredCase#sort()}），
     * <b>不是</b> {@code caseId} —— 理由见 {@link FrozenParam} 类注释
     * 「逐案系数为什么按 {@code sort} 作键」那一段：{@code caseId} 是自增编号，
     * 进指纹会让「同一份口径重新确认一次再跑」被判成「结果变了」。
     *
     * <p>🔴 返回 {@code null} 时<b>不</b>回落到 {@link #paramNum(String)}。
     * 回落是否合法取决于这个参数的 {@code source_type}，判据在调用方：
     * {@code FACTOR_DERIVED}（因素聚合派生）取不到逐案系数是<b>数据缺失</b>，必须抛
     * {@code CALCULATION_CASE_COEFFICIENT_MISSING}；其余来源根本没有逐案系数这一维，
     * 用标量 {@code frozen_value_num} 是<b>唯一</b>合法行为（收益法 / 成本法就靠它）。
     * 把回落做进本方法的话，这两种情况在调用方看起来一模一样 ——
     * 而前者的失效形状是「三个案例共用一个系数、比准价格接近但不等、报告照出、无异常」。
     */
    public BigDecimal paramJsonNum(String paramKey, Integer sort) {
        FrozenParam param = params == null ? null : params.get(paramKey);
        return param == null ? null : param.jsonNum(sort);
    }

    /**
     * 取一个参数的<b>冻结来源类型</b>，不存在时返回 {@code null}
     *
     * <p>存在的唯一理由是给 {@link #paramJsonNum(String, Integer)} 那个
     * 「回落是否合法」的判据一个只读入口，取值见
     * {@code QlzgParamSourceTypeEnum}。
     *
     * <p>⚠️ 刻意返回<b>字符串</b>而不是那个枚举：本类在计算路径上，
     * 而 {@code QlzgParamSourceTypeEnum} 在 {@code enums} 包里 ——
     * 引它进来会让「引擎依赖业务枚举」这条方向多一处，
     * 且引擎的 24 个 {@code ValuationMethod} 里只有一个用得上它。
     * 比对用 {@code QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType().equals(...)}。
     */
    public String paramSourceType(String paramKey) {
        FrozenParam param = params == null ? null : params.get(paramKey);
        return param == null ? null : param.sourceType();
    }

    /**
     * 取一个标的属性的数值
     *
     * <p>🔴 一律经 {@code toString()} 转 {@code BigDecimal}，<b>不</b>用
     * {@code new BigDecimal(double)}：后者会把 {@code 120.5} 展开成
     * {@code 120.50000000000000000000000000000000000000000000000000000000000000}
     * 那一长串二进制近似值，两次跑虽然相同，但报告上会印出那一串。
     * Jackson 把 JSON 数字反序列化成 {@code Object} 时可能给 {@code Double}，
     * 所以这一支是真实会走到的。
     */
    public BigDecimal attrNum(String attrKey) {
        Object value = subjectAttrs == null ? null : subjectAttrs.get(attrKey);
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            // 🔴 返回 null 而不是抛：属性值不是数字（例如 area_type=BUILDING）
            //    是合法状态，调用方用 attrStr 去读它。抛出去的话
            //    「读一个字符串属性的数值」这个动作会变成一次测算失败
            return null;
        }
    }

    /** 取一个标的属性的文本 */
    public String attrStr(String attrKey) {
        Object value = subjectAttrs == null ? null : subjectAttrs.get(attrKey);
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return QlzgCalcNumbers.plain(decimal);
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    /** 取一个标的属性的整数 */
    public Integer attrInt(String attrKey) {
        BigDecimal value = attrNum(attrKey);
        return value == null ? null : value.intValue();
    }

    /**
     * 🔴 找出缺失的必需输入 —— {@code CALCULATION_INPUT_REQUIRED} 的判定来源
     *
     * <p>🔴 返回的是一个<b>合并</b>的清单（参数键与属性键混在一起），
     * 而不是分两次报。理由：评估师看到的是「成本法缺少必需输入：economic_life、built_year」，
     * 他要去做的是「把这两项补上」，而<b>补的地方不一样</b>
     * （前者在参数确认页、后者在标的属性页）—— 那句话里每一项的归属
     * 由前端按 {@code param_schema} 的 {@code scope} 渲染，不需要后端分两次报。
     * 分两次报的后果是他补完第一批、再跑一次、才看到第二批。
     *
     * @param paramKeys 必需的参数键
     * @param attrKeys  必需的标的属性键
     * @return 缺失的键，🔴 顺序确定：先参数后属性，各自按入参顺序
     */
    public List<String> missingInputs(Collection<String> paramKeys, Collection<String> attrKeys) {
        List<String> missing = new ArrayList<>();
        if (paramKeys != null) {
            for (String key : paramKeys) {
                FrozenParam param = params == null ? null : params.get(key);
                if (param == null || (param.numValue() == null && param.strValue() == null)) {
                    missing.add(key);
                }
            }
        }
        if (attrKeys != null) {
            for (String key : attrKeys) {
                Object value = subjectAttrs == null ? null : subjectAttrs.get(key);
                if (value == null || value.toString().isBlank()) {
                    missing.add(key);
                }
            }
        }
        return missing;
    }

    /**
     * 🔴 全部输入的规范文本形式，按<b>固定字段序</b>装配 —— 指纹的入参
     *
     * <p>🔴 顺序：subjectId → categoryCode → baseDate → subjectAttrs（键序）→
     * params（键序）→ caseSet（列表序）→ switches（键序）。
     * 用 {@code LinkedHashMap} 的键序，不用 {@code HashMap}（§11.4.2 第 2 条）。
     *
     * <p>⚠️ 刻意<b>不含</b> {@link #calculationId}、{@link #projectId}、
     * {@link #subjectName}、各 {@code FrozenParam#snapshotId()}、各 {@code ScoredCase#caseId()}：
     * 它们都是自增编号或展示文本，改了不影响算式，
     * 但会让指纹变 —— 于是「同一份口径重新确认一次再跑」会被判成「结果变了」。
     */
    public List<String> canonicalInputParts() {
        List<String> parts = new ArrayList<>(32);
        parts.add(String.valueOf(subjectId));
        parts.add(categoryCode == null ? "" : categoryCode);
        parts.add(baseDate == null ? "" : baseDate.toString());
        appendMap(parts, subjectAttrs);
        if (params != null) {
            for (Map.Entry<String, FrozenParam> entry : params.entrySet()) {
                parts.add(entry.getKey() + "=" + entry.getValue().canonicalValue());
            }
        }
        if (caseSet != null) {
            for (ScoredCase scoredCase : caseSet) {
                parts.add(scoredCase.canonicalValue());
            }
        }
        appendMap(parts, switches);
        return parts;
    }

    private static void appendMap(List<String> parts, Map<String, Object> source) {
        if (source == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            Object value = entry.getValue();
            String text;
            if (value == null) {
                text = "";
            } else if (value instanceof BigDecimal decimal) {
                text = QlzgCalcNumbers.plain(decimal);
            } else {
                text = value.toString();
            }
            parts.add(entry.getKey() + "=" + text);
        }
    }

    /** 造一个空的 {@code LinkedHashMap}，供装配方用（🔴 不要用 {@code HashMap}） */
    public static <K, V> Map<K, V> newOrderedMap() {
        return new LinkedHashMap<>();
    }

}
