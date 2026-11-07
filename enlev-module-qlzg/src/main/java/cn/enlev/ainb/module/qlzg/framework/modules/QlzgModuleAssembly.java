package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code enlev.qlzg.modules} 的<b>唯一</b>解析点 —— 配置字符串 → 模块集合
 *
 * <h3>🔴 为什么不让 {@code @ConfigurationProperties} 自己解析</h3>
 * 装配开关要在<b>扫描期</b>就被读到（{@code QlzgModuleCondition} 是一个
 * {@code Condition}，跑在 Bean 定义注册之前），而那时 {@code QlzgModuleProperties}
 * 这个 Bean 还不存在。所以解析必须能只靠 {@link Environment} 完成，
 * 属性类反过来复用这里 —— <b>一份口径，两个调用时机</b>。
 *
 * <p>⚠️ 两份口径的坏法很具体，而且是静默的：<b>条件装配认为 {@code review} 关着、
 * 属性 Bean 认为它开着</b>。于是菜单过滤器照「{@code review} 在」的样子放出菜单，
 * 点进去是一个不存在的 Bean 抛出的 404，而两端各自看自己的配置都「没问题」。
 *
 * <h3>🔴 解析失败一律 {@code throw}，绝不静默降级</h3>
 * 三种失败：<b>未知模块码</b>、<b>缺不可关模块</b>、<b>模块组合缺依赖</b>
 * （{@code calc} 要 {@code case}、{@code review} 要 {@code calc}，
 * 按传递闭包算，声明与理由见 {@link QlzgModuleEnum#dependencies()}）。
 *
 * <p>未知模块码这一条尤其不能放过，因为它的静默版本太像正常工作了 ——
 * {@code enlev.qlzg.modules=core,ai,template,calc,case,reveiw}（把 {@code review} 拼错）
 * 在「不认识就当成关着」的实现下会得到一个<b>启动成功、机器复核整块消失</b>的平台。
 * 界面上没有复核菜单（菜单过滤器按同一个集合工作，所以它也不显示），
 * 报告照样能定稿（闸 C 随 {@code review} 一起没装配），日志里一行 WARN 都没有。
 * 三年后客户在质询现场问「这份报告过没过机器复核」，我们手里什么都没有 ——
 * 而那次拼写错误发生在<b>部署当天</b>。
 *
 * <p>形状照抄本仓另外两处「拒绝启动」——{@code RequiredConfigEnvironmentPostProcessor}
 * 与 {@code QlzgStartupAssertion}：<b>刻意不注册 ErrorCode</b>，
 * 一个多行文本块的 {@code IllegalStateException}，把「为什么」与「怎么改」一起说清楚。
 * 启动期没有请求、没有响应体、没有全局异常处理器，
 * 一个数字错误码对读启动日志的运维没有用处
 *
 * @author 走进新时代
 */
public final class QlzgModuleAssembly {

    /**
     * 配置键。🔴 与 {@code QlzgModuleProperties} 的 {@code prefix + "modules"}
     * 是同一个事实的两份写法，改一处必须改另一处（{@code QlzgModulePropertiesTest} 钉着）
     */
    public static final String PROPERTY = "enlev.qlzg.modules";

    private QlzgModuleAssembly() {
    }

    /**
     * 从 {@link Environment} 解析当前形态
     *
     * @throws IllegalStateException 未知模块码，或缺不可关的模块，或模块组合缺依赖
     */
    public static Set<QlzgModuleEnum> resolve(Environment environment) {
        return parse(rawTokens(environment), environment.getProperty(PROPERTY));
    }

    /** 某个模块在不在当前形态里；🔴 解析失败同样抛，不退化成 {@code false} */
    public static boolean enabled(Environment environment, QlzgModuleEnum module) {
        return resolve(environment).contains(module);
    }

    /**
     * 配置里的原始 token（可能混着预设名与模块码）
     *
     * <p>🔴 用 {@link Binder} 而不是 {@code getProperty(...).split(",")}，
     * 因为下面三种写法是<b>同一件事</b>的三种合法形式，只认一种的后果是
     * 「yaml 里能写、{@code start.sh} 里 export 不能写」这类说不清的差别
     * <ol>
     *   <li>逗号串 {@code enlev.qlzg.modules=core,ai,template}；</li>
     *   <li>YAML 列表 {@code modules: [core, ai, template]}；</li>
     *   <li>索引式 {@code modules[0]: core}。</li>
     * </ol>
     * ⚠️ 三种都经 {@link ConfigurationPropertySources} 的宽松绑定，
     * 所以 {@code QLZG_MODULES} 之类的环境变量名也能读到。
     * {@code Binder.get(Environment)} 在环境上还没挂
     * {@code configurationProperties} 这个源时会<b>自己适配一份</b>，
     * 所以在 {@code Condition} 里（扫描期，早于任何 Bean）也能用
     */
    private static List<String> rawTokens(Environment environment) {
        return Binder.get(environment)
                .bind(PROPERTY, Bindable.listOf(String.class))
                .orElseGet(Collections::emptyList);
    }

    /**
     * token → 模块集合。预设名就地展开，所以 {@code STANDARD,archive} 这种混写也认
     *
     * @param tokens 配置里的原始 token
     * @param raw    配置的原始字符串，只用于报错时回显「你到底写了什么」。
     *               🔴 可为 {@code null}：YAML 列表与索引式两种写法下
     *               {@code getProperty} 拿不到一个单一字符串
     * @throws IllegalStateException 未知模块码，或缺不可关的模块，或模块组合缺依赖
     */
    public static Set<QlzgModuleEnum> parse(Collection<String> tokens, String raw) {
        Set<QlzgModuleEnum> modules = EnumSet.noneOf(QlzgModuleEnum.class);
        List<String> unknown = new ArrayList<>();

        for (String token : tokens) {
            if (!StringUtils.hasText(token)) {
                continue;
            }
            String trimmed = token.trim();
            Set<QlzgModuleEnum> preset = QlzgModulePresets.of(trimmed);
            if (preset != null) {
                modules.addAll(preset);
                continue;
            }
            QlzgModuleEnum module = QlzgModuleEnum.of(trimmed);
            if (module == null) {
                unknown.add(trimmed);
                continue;
            }
            modules.add(module);
        }

        if (!unknown.isEmpty()) {
            throw new IllegalStateException(unknownModuleMessage(unknown, raw));
        }
        List<String> missingRequired = QlzgModuleEnum.required().stream()
                .filter(item -> !modules.contains(item))
                .map(QlzgModuleEnum::getModule)
                .toList();
        if (!missingRequired.isEmpty()) {
            throw new IllegalStateException(missingRequiredMessage(missingRequired, modules, raw));
        }
        Set<String> dependencyGaps = violatedDependencies(modules);
        if (!dependencyGaps.isEmpty()) {
            throw new IllegalStateException(dependencyMessage(dependencyGaps, modules, raw));
        }
        return Collections.unmodifiableSet(modules);
    }

    /**
     * 「装了 A 却没装 A 要求的 B」的那些缺口，按<b>传递闭包</b>算
     *
     * <p>🔴 必须闭包：{@code REVIEW → CALC → CASE}，只查直接边的话
     * {@code core,ai,template,review} 会只报「缺 calc」，
     * 运维照着补上 {@code calc} 之后再启动一次才发现还缺 {@code case} ——
     * 私有化现场每一次「改配置 → 重启 → 看日志」都是十几分钟，
     * 一次说全比说对更重要
     *
     * <p>⚠️ 于是同一个缺口可能报两遍（{@code review 需要 case} 与 {@code calc 需要 case}），
     * 这是想要的：两句话各自指向一个能修的起点，运维照哪一句补都行
     */
    private static Set<String> violatedDependencies(Set<QlzgModuleEnum> modules) {
        Map<QlzgModuleEnum, Set<QlzgModuleEnum>> declared = QlzgModuleEnum.dependencies();
        Set<String> gaps = new LinkedHashSet<>();
        for (QlzgModuleEnum from : modules) {
            Deque<QlzgModuleEnum> pending = new ArrayDeque<>(
                    declared.getOrDefault(from, Set.of()));
            Set<QlzgModuleEnum> visited = EnumSet.noneOf(QlzgModuleEnum.class);
            while (!pending.isEmpty()) {
                QlzgModuleEnum need = pending.poll();
                if (!visited.add(need)) {
                    continue;
                }
                if (!modules.contains(need)) {
                    gaps.add("%s 需要 %s".formatted(from.getModule(), need.getModule()));
                }
                pending.addAll(declared.getOrDefault(need, Set.of()));
            }
        }
        return gaps;
    }

    private static String unknownModuleMessage(List<String> unknown, String raw) {
        String first = unknown.get(0);
        String guess = nearestGuess(first);
        return """

                ========== 启凌智估的模块配置里有认不出来的名字 ==========
                %s = %s
                认不出来的：%s

                合法的模块码（%d 个，§2.6.2）：%s
                合法的形态预设（4 个，§2.6.1，写了就展开成对应的模块集合）：%s
                %s
                注意：为什么不让它当成「关着」静默通过 —— 把 review 拼错的话，
                机器复核会整块消失：菜单不显示、闸 C 不装配、报告照样能定稿，
                全程 200 无异常、日志里一行提示都没有。
                等到客户在质询现场问「这份报告过没过机器复核」，
                我们手里什么都没有，而那次拼写错误发生在部署当天。

                改法（三选一，都要重启 —— §2.6.7 第 3 条刻意不做运行时切换）
                  export QLZG_MODULES=STANDARD     # 预设名
                  java -jar ... --enlev.qlzg.modules=core,ai,template,calc,case,review
                  application.yaml: enlev.qlzg.modules: STANDARD
                ==========================================================
                """.formatted(PROPERTY, display(raw), unknown,
                QlzgModuleEnum.values().length, QlzgModuleEnum.allModules(),
                QlzgModulePresets.names(),
                guess == null ? "" : "「%s」像是想写「%s」。".formatted(first, guess));
    }

    private static String missingRequiredMessage(List<String> missingRequired,
                                                 Set<QlzgModuleEnum> modules, String raw) {
        return """

                ========== 启凌智估缺了不可关的模块 ==========
                %s = %s
                解析出的形态：%s
                缺的：%s

                core     不可关（§2.6.4 底线 1）：立项·资料·参数·溯源·留痕。
                         「溯源不可关」—— 关掉溯源的 AI 报告生成器
                         就是一台不可举证的编造机器，这个功能我们不做。
                template 不可关（§2.6.2）：「没有模板就没有报告」。

                注意：这一项没配时【刻意不】退化成「全都装上」。
                方案 §2.6.3 给的形状是 @ConditionalOnProperty(matchIfMissing = false)，
                它的语义就是「没配 = 不装配」；把缺失兜成全量，
                等于把「配置漏了」变成「配置生效了」——
                那是私有化现场最难排的一类故障。

                改法
                  export QLZG_MODULES=STANDARD      # MVP 的交付形态（M-2）
                  export QLZG_MODULES=REPORT_ONLY   # AI 报告生成器
                ==========================================
                """.formatted(PROPERTY, display(raw),
                QlzgModulePresets.describe(modules), missingRequired);
    }

    private static String display(String raw) {
        return raw == null ? "(不是单一字符串：用了 YAML 列表或索引式写法)" : raw;
    }

    private static String dependencyMessage(Set<String> gaps, Set<QlzgModuleEnum> modules,
                                            String raw) {
        return """

                ========== 启凌智估的模块组合缺一块依赖 ==========
                %s = %s
                解析出的形态：%s
                缺的：%s

                calc   需要 case   QlzgCalculationServiceImpl 硬注入 QlzgCaseRecallService
                                   （市场比较法的案例召回），并注入 qlzg_case_match /
                                   qlzg_case / qlzg_case_source 三张跟着 case 走的表。
                                   少一个 Bean 就是启动失败 —— 这不是装配层没写好，
                                   算子链本身就跨这两个模块。
                review 需要 calc   QlzgRuleFactLoader 硬注入 AdjustmentChain（房地产调整链，
                                   按名字注入 calc 门控的那个实现），并注入 qlzg_calc_result /
                                   qlzg_calculation 两张跟着 calc 走的表。

                注意：为什么不让事实装载器「容忍缺表」—— 那样引用 calc.* 的规则
                只能在「求值失败」与「事实恒为空 → 规则静默通过」之间二选一，
                而「一条静默通过的复核规则」比「复核整个不装配」更坏：
                后者在界面上看得见（没有复核菜单），前者在报告上盖的是「已过机器复核」。

                注意：四个预设都不违反这两条（STANDARD / FULL 三者都有，
                REPORT_ONLY / REPORT_SIGN 三者都没有），§2.6.1 举的例子
                core,ai,template,case 也合法。这里拦的是「要复核但不要测算」这类组合。

                改法
                  export QLZG_MODULES=STANDARD      # MVP 的交付形态（M-2），三者都有
                  export QLZG_MODULES=REPORT_ONLY   # AI 报告生成器，三者都不装
                  # 或者把缺的那几个补上（依赖关系见 QlzgModuleEnum#dependencies）
                ==========================================
                """.formatted(PROPERTY, display(raw),
                QlzgModulePresets.describe(modules), gaps);
    }

    /**
     * 给拼错的名字找一个最像的合法模块码，<b>只</b>用于报错信息
     *
     * <p>🔴 判据是「首字母相同且长度差 ≤ 2」这种粗筛，不是编辑距离 ——
     * 报错里的猜测只要<b>偶尔</b>有用就值回成本，
     * 而为「启动失败时多打一行提示」引入一个编辑距离实现，
     * 正是三轮要求 3（需求大于架构，不要为了技术而技术）点名的那类过度设计
     */
    private static String nearestGuess(String unknown) {
        char first = Character.toLowerCase(unknown.charAt(0));
        for (QlzgModuleEnum item : QlzgModuleEnum.values()) {
            String code = item.getModule();
            if (code.charAt(0) == first && Math.abs(code.length() - unknown.length()) <= 2) {
                return code;
            }
        }
        for (String preset : QlzgModulePresets.names()) {
            if (Character.toLowerCase(preset.charAt(0)) == first) {
                return preset;
            }
        }
        return null;
    }

}
