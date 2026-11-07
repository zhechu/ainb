package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleTargetKindEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import com.googlecode.aviator.Expression;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单条规则的求值器 —— 把一行 {@code qlzg_review_rule} 变成一个 {@link QlzgRuleOutcome}
 *
 * <h3>🔴 本类<b>不</b>抛异常，一条规则的失败只影响它自己那一行</h3>
 * {@link QlzgRuleExprSandbox} 对「编译不过」与「查不到事实」都是<b>抛</b>的，
 * 那是它的正确形状（它不该替调用方决定一次失败算什么）。
 * 本类接住它们，写成 {@link QlzgRuleOutcome#error}：
 * <ul>
 * <li>放行到调用方的话，第 1 条规则炸了后面的就都不跑了，
 *     而 {@code qlzg_review_run} 里只有 1 行 —— 档案上看是「本次只判了 1 条」，
 *     真相是「判了 1 条、炸了、剩下的没机会」，两者在库里没有区别；</li>
 * <li>接住之后每条都落行，运行头由 {@code QlzgReviewServiceImpl}（I5-d）按
 *     「有没有任何一行 errored」置 {@code run_status = FAILED}。</li>
 * </ul>
 * 🔴 但「接住」<b>不等于</b>「降级成通过」：{@code error} 是第三等结局，
 * 见 {@link QlzgRuleOutcome} 的类注释。
 *
 * <p>⚠️ {@link #run} 外层还有一道<b>兜底</b> catch：本类自己的代码也可能抛
 * （{@code expr_params} 的 JSON 写坏了、{@code envFor} 发现缺 {@code banPhrases}），
 * 而那句「本类不抛异常」要成立就必须连这些一起接住。
 * 兜底那一支按 {@code ERROR} 级别打<b>整个异常</b>（不是只打 message）。
 *
 * <p>🔴 兜底接住的东西分<b>两类</b>，档案里那行 {@code error_msg} 必须说清是哪一类，
 * 因为「该谁去修」完全相反：
 * <ul>
 * <li>{@link IllegalArgumentException} —— <b>配置问题</b>。
 *     {@link QlzgRuleExprParams} 与 {@link QlzgRuleFacts#envFor} 抛的都是它，
 *     且消息本身就是写给人看的（缺哪个键、实际是什么类型），所以原样交出去；</li>
 * <li>其余 —— <b>求值器自己的 bug</b>，写成「求值器自身出错（不是规则配置问题）」。
 *     🔴 那半句括号是必要的：没有它，运维会去改规则配置，怎么改都改不好。</li>
 * </ul>
 * ⚠️ 原先两类<b>都</b>写「不是规则配置问题」，而 {@code expr_params} 写坏恰恰就是配置问题 ——
 * 那句话会把技术负责人支去查一个不存在的引擎缺陷。
 *
 * <h3>🔴 env 由 {@link QlzgRuleFacts} 按<b>每条规则</b>现造，{@code p.*} 绝不跨规则残留</h3>
 * {@code expr_params} 是<b>规则行自己的</b>一列，R12 的 {@code p.maxDays = 180}
 * 与 R32 的 {@code p.maxDays = 365} 是两个不同的数、共用同一个名字。
 * 若在同一份可变 env 上逐条 {@code put}，那么「R32 忘了配 maxDays」
 * 会静默用上 R12 留下的 180 —— 而 180 是个<b>看起来完全合理</b>的成交日间隔阈值，
 * 命中清单上写的是「案例成交日间隔超过 180 天」，没人会想到那是别的规则的阈值。
 * 「每规则一份新 Map」这条纪律实现在 {@link QlzgRuleFacts#envFor}，本类只负责
 * 把<b>本条规则引用到的事实名</b>交给它 —— 那批名字里包含两个模板列的
 * {@code ${...}}，因为渲染与判定必须用<b>同一份</b> env（脚本 07 处置 6）。
 *
 * <h3>⚠️ env 里值的类型契约（由 loader 保证，本类<b>不</b>再兜）</h3>
 * 只允许 {@code String} / {@code Boolean} / {@code Integer} / {@code BigDecimal} /
 * {@code List<String>}，日期一律由 loader 事先格式化成 {@code yyyy-MM-dd} 的串。
 * 🔴 不允许 {@code double}：{@code ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL} 已开，
 * expr 里的字面量是 {@code BigDecimal}，env 里放 {@code double} 会让 R06 那种
 * 「容差 0.01 元」的比较退化成浮点比较 —— 而它退化之后<b>大多数时候结果还是对的</b>，
 * 只在某几个金额上差一分，那正是最难复现的一类缺陷。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgRuleRunner {

    /** {@code hit_detail} 里「锚点缺失」那句话的键，前端据此把定位按钮显示成不可点 */
    public static final String DETAIL_ANCHOR_MISSING = "anchorMissing";

    @Resource
    private QlzgRuleExprSandbox sandbox;

    /**
     * 跑一条规则
     *
     * <p>🔴 本方法<b>不抛异常</b>，见类注释第一段与那道兜底 catch
     *
     * @param rule  规则行（<b>已经</b>按 {@code runsNow()} 过滤过 —— 停用的规则不该进来，
     *              而本类刻意<b>不</b>再判一次：判了就会静默返回一个「未命中」，
     *              于是「谁把停用的规则喂进来了」这个缺陷再也查不出来）
     * @param facts loader 为这份报告供上的事实集合，对本方法是只读的
     */
    public QlzgRuleOutcome run(QlzgReviewRuleDO rule, QlzgRuleFacts facts) {
        try {
            return doRun(rule, facts);
        } catch (IllegalArgumentException e) {
            // 🔴 配置问题：expr_params 的 JSON 写坏了、词表键缺失或是空数组。
            //    消息是 QlzgRuleExprParams 写给人看的那一句，原样交出去，不加前缀 ——
            //    加了「求值器出错」这类前缀会把人支去查引擎（见类注释）
            log.error("[run][规则({}) 的 expr_params 配置有问题]", rule.getRuleCode(), e);
            return QlzgRuleOutcome.error(rule.getRuleCode(), rule.severity(),
                    truncate(e.getMessage() != null ? e.getMessage() : e.toString()),
                    detailJson(rule, Map.of(), Map.of(), "ERROR"));
        } catch (RuntimeException e) {
            // 🔴 打整个异常而不是只打 message：走到这里说明是【求值器自己】的代码出了问题，
            //    栈是唯一能定位它的信息
            log.error("[run][规则({}) 求值器自身出错]", rule.getRuleCode(), e);
            return QlzgRuleOutcome.error(rule.getRuleCode(), rule.severity(),
                    "求值器自身出错（不是规则配置问题）：" + truncate(e.toString()),
                    detailJson(rule, Map.of(), Map.of(), "ERROR"));
        }
    }

    private QlzgRuleOutcome doRun(QlzgReviewRuleDO rule, QlzgRuleFacts facts) {
        String ruleCode = rule.getRuleCode();
        Map<String, Object> params = paramsOf(rule);
        QlzgRuleSeverityEnum severity = rule.severity();
        if (severity == null) {
            // 🔴 severity 是 NOT NULL 列，读到空只能是数据被写坏了。
            //    此时【不能】回落一个档位：回落 BLOCK 会凭空多拦一道闸，
            //    回落 INFO 会让一条本该拦人的规则静默变成提示 ——
            //    两者都是替一行坏数据做了一个它自己没说的决定
            return QlzgRuleOutcome.error(ruleCode, null,
                    "规则的 severity 列为空，无法判定它属于哪一档（数据被写坏了，不是规则配置问题）",
                    detailJson(rule, facts.envFor(params, Set.of()), params, "ERROR"));
        }

        String expr = rule.getExpr();
        if (expr == null || expr.isBlank()) {
            // 🔴 一条 enabled=1 而没有 expr 的规则【不能】当成通过：
            //    那就是「一条谁也没写判据的规则在档案里记成核过了」。
            //    I5-e 的保存校验会拦住这种行，但直接改库能绕过它，所以运行期也要拦
            return QlzgRuleOutcome.error(ruleCode, severity,
                    "规则启用了但没有配判定表达式（expr 为空）",
                    detailJson(rule, facts.envFor(params, Set.of()), params, "ERROR"));
        }

        // ① 引用了本版本算不出来的事实 → 直接判失败，不去求值
        // 🔴 这一步排在编译之前：一条 expr 可能【既】语法有错【又】引用了不可用事实，
        //    先报语法错的话，修完语法再跑一次才看见真正的原因，
        //    而「不可用事实」才是需要人去翻脚本 21 第 4 节的那一条
        List<String> paths = QlzgRuleExprPaths.pathsOf(expr);
        String unavailable = firstUnavailable(paths);
        if (unavailable != null) {
            QlzgRuleFactKeys.Fact fact = QlzgRuleFactKeys.of(unavailable);
            return QlzgRuleOutcome.error(ruleCode, severity,
                    "事实「" + unavailable + "」在本版本没有数据源，规则必须停用（enabled=0）。原因："
                            + (fact == null ? "词表外" : fact.note()),
                    detailJson(rule, facts.envFor(params, Set.of()), params, "ERROR"));
        }

        // ② 本条规则引用到的事实名 = expr 的点号路径 ∪ 两个模板列的 ${...}
        // 🔴 判据在 QlzgRuleExprPaths#neededFactsOf 里，与 I5-e 的保存期校验是【同一份】：
        //    两边算出不同集合的坏法是「配置页说校验通过、跑起来渲染出原样的占位符」
        Set<String> neededFacts = QlzgRuleExprPaths.neededFactsOf(
                expr, rule.getMessageTemplate(), rule.getSuggestionTemplate());

        // ③ 建 env + 编译 + 求值
        // ⚠️ env 先按「不含按需事实」建一份：envFor 自己也可能抛
        //    （expr_params 缺 banPhrases），而那一刻手里得还有一份能拼明细的 env
        Map<String, Object> env = facts.envFor(params, Set.of());
        boolean passed;
        try {
            env = facts.envFor(params, neededFacts);
            Expression compiled = sandbox.compile(ruleCode, expr);
            passed = sandbox.evalPassed(ruleCode, compiled, env);
        } catch (RuntimeException e) {
            // 🔴 接住全部 RuntimeException 而不是只接 ServiceException：
            //    aviator 在锁死的特性集下还会抛 CompareNotSupportedException 这类，
            //    而它们同样是「这一条判不出来」，同样必须落成 error 行而不是中断整次运行
            log.warn("[run][规则({}) 求值失败：{}]", ruleCode, e.getMessage());
            return QlzgRuleOutcome.error(ruleCode, severity, truncate(e.getMessage()),
                    detailJson(rule, env, params, "ERROR"));
        }

        String detail = detailJson(rule, env, params, passed ? "PASS" : "HIT");
        if (passed) {
            return QlzgRuleOutcome.pass(ruleCode, severity, detail);
        }

        // ④ 命中：渲染两句文案（用的是【同一份】env，脚本 07 处置 6）
        String message = sandbox.renderTemplate(rule.getMessageTemplate(), env);
        String suggestion = sandbox.renderTemplate(rule.getSuggestionTemplate(), env);

        // ⑤ 锚点
        QlzgRuleTargetKindEnum targetKind = rule.targetKind();
        String sectionCode = null;
        String fieldKey = null;
        if (targetKind.anchor() == QlzgRuleTargetKindEnum.Anchor.SECTION_CODE) {
            sectionCode = sectionAnchorOf(paths);
        } else if (targetKind.anchor() == QlzgRuleTargetKindEnum.Anchor.FIELD_KEY) {
            fieldKey = fieldAnchorOf(paths);
        }
        if (targetKind.requiresAnchor()
                && (targetKind.anchor() == QlzgRuleTargetKindEnum.Anchor.SECTION_CODE ? sectionCode : fieldKey) == null) {
            // 🔴 照常落库，只在 hit_detail 里记一句：拦下这一行等于少报一个 BLOCK，
            //    而「锚点推不出来」是 loader/expr 的形状问题，不是「这条命中不成立」
            log.warn("[run][规则({}) 命中但推不出 {} 锚点，命中记录照落、定位按钮将不可点]",
                    ruleCode, targetKind.getKind());
            return QlzgRuleOutcome.hit(ruleCode, severity, withAnchorMissing(detail),
                    sectionCode, fieldKey, message, suggestion);
        }
        return QlzgRuleOutcome.hit(ruleCode, severity, detail, sectionCode, fieldKey, message, suggestion);
    }

    /**
     * 一批路径里第一个<b>本版本算不出来</b>的事实名，全都算得出来时返回 {@code null}
     */
    private static String firstUnavailable(List<String> paths) {
        for (String path : paths) {
            if (QlzgRuleFactKeys.unavailable().contains(path)) {
                return path;
            }
        }
        return null;
    }

    /**
     * {@code expr_params} 的键<b>原样</b>取出（不铺 {@code p.} 前缀，前缀由调用方加）
     *
     * <p>🔴 解析失败一律当成「这条规则判不了」而不是「没有参数」：
     * 后者的结果是 {@code p.maxDays} 查不到 → aviator 抛 → error 行，看着像事实缺失；
     * 而真相是那一列的 JSON 写坏了。两种原因的修法完全不同，
     * 所以这里<b>不</b>吞异常，让它按原样冒到 ③ 的 catch 里，
     * 错误信息里带的是 JSON 解析器的原文。
     */
    private static Map<String, Object> paramsOf(QlzgReviewRuleDO rule) {
        // 🔴 判据在 QlzgRuleExprParams 里，与 I5-e 的保存期校验是【同一份】：
        //    两边不一致的坏法是「配置页存得下、复核跑起来炸」，
        //    而复核跑在状态迁移的唯一入口上，炸在那里没人会往配置页那边想
        return QlzgRuleExprParams.parse(rule.getExprParams());
    }

    /**
     * 章节锚点：第一条<b>第二段是已知章节 env 码</b>的 {@code sections.*} 路径
     *
     * <p>🔴 必须过「是已知章节码」这一道：{@code sections.missingRequiredCount} 的
     * 第二段是聚合名而不是章节码，R01 就是这一条 ——
     * 不做这个区分的话 R01 命中会把 {@code section_code} 写成 {@code missingRequiredCount}，
     * 前端拿它去查 {@code qlzg_report_section} 查不到，「定位」点了没反应。
     *
     * <p>🔴 返回的是<b>真码</b>（{@code S07-1}）而不是 env 码（{@code S07_1}），
     * 理由见 {@link QlzgRuleFactKeys#sectionCodeOf}。
     */
    private static String sectionAnchorOf(List<String> paths) {
        for (String path : paths) {
            List<String> segments = segmentsOf(path);
            if (segments.size() >= 3 && QlzgReviewFactRoots.SECTIONS_ROOT.equals(segments.get(0))) {
                String envCode = segments.get(1);
                if (QlzgRuleFactKeys.sectionCodeOf(envCode) != envCode
                        || QlzgRuleFactKeys.SECTION_CODES.contains(envCode)) {
                    return QlzgRuleFactKeys.sectionCodeOf(envCode);
                }
            }
        }
        return null;
    }

    /**
     * 字段锚点：第一条<b>三段以上</b>的 {@code fields.*} 路径的第二段
     *
     * <p>⚠️ 「三段以上」就是那个区分：{@code fields.total_price.rendered} 是字段，
     * {@code fields.numericAiSourceCount} 是聚合（R15 用的就是它，
     * 而 R15 的 {@code target_kind} 是 FIELD —— 它命中时锚点推不出来，
     * 于是走 {@link #DETAIL_ANCHOR_MISSING} 那条路，定位按钮不可点。
     * 🔴 那是<b>诚实的</b>：R15 判的是「一批字段」，本来就没有单一落点，
     * 硬挑第一个反而会把评估师带到一格没问题的字段上去）。
     */
    private static String fieldAnchorOf(List<String> paths) {
        for (String path : paths) {
            List<String> segments = segmentsOf(path);
            if (segments.size() >= 3 && QlzgReviewFactRoots.FIELDS_ROOT.equals(segments.get(0))) {
                return segments.get(1);
            }
        }
        return null;
    }

    private static List<String> segmentsOf(String path) {
        List<String> out = new ArrayList<>(4);
        int from = 0;
        while (true) {
            int dot = path.indexOf('.', from);
            if (dot < 0) {
                out.add(path.substring(from));
                return out;
            }
            out.add(path.substring(from, dot));
            from = dot + 1;
        }
    }

    /**
     * 拼 {@code hit_detail} 的 JSON
     *
     * <p>🔴 内容是<b>本次判定实际用到的每一个数</b>：expr 引用的每一个事实值 +
     * 每一个 {@code p.*} 阈值。§11.9.1 纪律 3 的要求是「实际 0.35、阈值 0.20」
     * 两个都要看得见 —— 只给结论的话，评估师无法判断这条命中是不是该改，
     * 而「不该改的命中被反复豁免」正是纪律 3 点名要防的那个循环。
     *
     * <p>⚠️ 传进来的 {@code env} 在前三条 ERROR 分支上是<b>不含按需事实</b>的那一份
     * （{@code severity} 为空、{@code expr} 为空、不可用事实），
     * 那时那两个键会按 {@code <未供上>} 落进明细 —— 而它<b>是</b>如实的：
     * 这一条规则压根没走到求值，那两个事实确实没算。
     */
    private static String detailJson(QlzgReviewRuleDO rule, Map<String, Object> env,
                                     Map<String, Object> params, String verdict) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("verdict", verdict);
        detail.put("ruleName", rule.getRuleName());
        detail.put("targetKind", rule.targetKind().getKind());

        Map<String, Object> facts = new LinkedHashMap<>();
        for (String path : QlzgRuleExprPaths.pathsOf(rule.getExpr())) {
            if (env.containsKey(path)) {
                facts.put(path, describe(env.get(path)));
            } else {
                // 🔴 键不存在时写一个【看得见】的标记而不是跳过：
                //    跳过之后明细里少一个键，与「这条 expr 压根没引用它」长得一模一样，
                //    而真相是 loader 没供上 —— 那正是必须被发现的那一类缺陷
                facts.put(path, "<未供上>");
            }
        }
        detail.put("facts", facts);

        Map<String, Object> thresholds = new LinkedHashMap<>();
        params.forEach((key, value) -> thresholds.put(key, describe(value)));
        detail.put("params", thresholds);
        return JsonUtils.toJsonString(detail);
    }

    /**
     * 一个值进 JSON 之前的形状
     *
     * <p>🔴 {@code BigDecimal} 一律 {@code toPlainString()}：
     * Jackson 默认按 {@code toString()} 写，而 {@code BigDecimal.toString()}
     * 在标度为负时会给出 {@code 1E+3} 这种科学计数法 ——
     * 档案里出现 {@code 1E+3} 元，读的人要停下来想它到底是多少。
     */
    private static Object describe(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        return value;
    }

    /**
     * 在已经拼好的明细 JSON 上补一句「锚点缺失」
     *
     * <p>⚠️ 用字符串替换而不是重新解析再序列化：这一列存的是原文 {@code String}
     * （{@code QlzgReviewRunDO#hitDetail} 的口径），重新走一遍 Jackson
     * 会让键序按 map 的实现漂一次，而两份 {@code hit_detail} 的逐字节比对
     * 是 I5-g「版本 diff 红标」要用的能力
     */
    private static String withAnchorMissing(String detailJson) {
        return "{\"" + DETAIL_ANCHOR_MISSING + "\":true," + detailJson.substring(1);
    }

    /**
     * {@code error_msg} 是 {@code varchar(1000)}，超了要截
     *
     * <p>🔴 截断处补一个明确的标记：aviator 的语法报错可以很长（它会把整条 expr
     * 连同指示箭头一起打出来），而<b>截断到一半</b>的报错读起来像是完整的一句话 ——
     * 那会让人以为原因就到此为止。
     */
    private static String truncate(String message) {
        if (message == null) {
            return "未知原因（异常没有携带 message）";
        }
        int max = 960;
        return message.length() <= max ? message : message.substring(0, max) + "…（已截断，原文 "
                + message.length() + " 字符）";
    }

}
