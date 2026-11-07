package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import com.googlecode.aviator.AviatorEvaluator;
import com.googlecode.aviator.AviatorEvaluatorInstance;
import com.googlecode.aviator.Expression;
import com.googlecode.aviator.Feature;
import com.googlecode.aviator.Options;
import com.googlecode.aviator.exception.ExpressionRuntimeException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 复核规则 {@code expr} 的求值沙箱 —— aviator 5.3.3，<b>特性集锁成空集</b>
 *
 * <h3>🔴🔴 这一列是<b>机构可写的数据</b>，所以「锁不住」等于「远程代码执行」</h3>
 * §11.9.1 纪律 1 要求「规则是数据不是代码」—— 技术负责人在配置页上就能改 {@code expr}。
 * 而本仓唯一的 SpEL 工具 {@code SpringExpressionUtils#parseExpression} 会建一个带
 * {@code BeanFactoryResolver} 的 {@code StandardEvaluationContext}，
 * 于是 {@code @someBean.someMethod()} 与 {@code T(java.lang.Runtime).getRuntime().exec(...)}
 * 直接可用。把 SpEL 文本存进一张租户可写的表 = 把 RCE 权限发给每一个能打开配置页的人。
 * 这是脚本 07「处置 1」记录的<b>对方案的显式偏离</b>：方案三处写 SpEL，只有 §10.6 留了
 * 「或本仓既有的表达式引擎」这个口子，走的就是它。
 *
 * <h3>🔴 用<b>空集</b>（allowlist），不用脚本 07 给的那份<b>黑名单</b></h3>
 * 处置 1 要求关掉 {@code NewInstance / StaticMethods / StaticField / Import / Use / Module /
 * Lambda / Fn / Assignment / InternalVars}。实测 5.3.3 的 {@link Feature} 枚举：
 * <ul>
 * <li>{@code StaticField} 与 {@code Import} <b>不存在</b>（实际叫 {@code StaticFields}，且没有 Import）
 *     —— 照抄那份名单<b>编译不过</b>；</li>
 * <li>它还漏了 {@code ForLoop / WhileLoop / Let / Return / ExceptionHandle / StringInterpolation}
 *     六个 —— 改对名字之后这六个仍然开着。</li>
 * </ul>
 * 🔴 所以这里传 {@link Collections#emptySet()}：48 条 expr 只需要
 * 「读变量 + 算术 + 比较 + 逻辑 + {@code math.abs} / {@code include} 两个内置函数」，
 * 实测空特性集下<b>全部照常求值</b>（守卫 {@code QlzgRuleExprSandboxTest} 逐条钉住）。
 *
 * <p>🔴 「空集」而不是「补齐那份黑名单」的理由与
 * {@code QlzgReviewModeEnum#bypassesGateC()} 写成 {@code this != ENFORCE} 是同一条纪律：
 * aviator 升级新增一个特性时，它在空集下<b>默认被禁</b>；
 * 在黑名单下<b>默认放开</b> —— 而放开的通知不会来，升级说明里不会写
 * 「本版本新增了一个能拿到 ClassLoader 的语法」。
 *
 * <h3>🔴🔴 {@code ENABLE_PROPERTY_SYNTAX_SUGAR} 必须<b>保持默认开启</b>，关掉它会毁掉纪律 (a)</h3>
 * 实测（5.3.3）：把它关掉之后，<b>未声明的变量不再抛异常，而是静默求值成 {@code false}</b>：
 * <pre>
 *   sugar=true （默认）: sections.notDeclared == 0  → ExpressionRuntimeException: Could not find variable
 *   sugar=false        : sections.notDeclared == 0  → false，无异常、无日志
 * </pre>
 * 🔴 于是「键名拼错」的表现从「整次运行 FAILED、有人来看」变成
 * 「<b>这条规则永远通过</b>」，全程 200。而 R01（必填章节齐备）这类规则永远通过，
 * 意味着档案里躺着 30 年的「复核通过」。
 *
 * <p>⚠️ 直觉是<b>反的</b>：这个选项的名字听起来像「语法糖，关掉更严格」，
 * 实际它决定 aviator 走「整名查 env，查不到就抛」还是「整名查 env，查不到当 nil」。
 * 🔴 而「整名查 env」正是本引擎的 env 形状 —— <b>扁平点号键</b>，不是嵌套 Map，
 * 理由见 {@link QlzgRuleFactKeys} 的类注释。
 *
 * <h3>🔴 浮点字面量一律解析成 {@code BigDecimal}</h3>
 * R06 判的是「总价 = 单价 × 面积，容差 0.01 元」，而 §11.9.1 纪律 3 举的例子恰好就是
 * {@code 1,090,000.00 ≠ 12,206.05 × 89.30 = 1,090,000.27}。
 * 按 double 算：{@code 12206.05 * 89.30 == 1090000.2650000002}。
 * 🔴 一个 <b>0.01 元</b>的容差配一个 <b>1e-10</b> 量级的浮点误差，
 * 边界上的报告会不会命中取决于它的具体数字 —— 而 R06 是 BLOCK 级。
 * 开了 {@code ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL} 之后，
 * expr 里的 {@code 0.01} 与 loader 供的 {@code BigDecimal} 全程走十进制精确算术。
 * （与 I3 的 {@code QlzgCalcNumbers} 同一条纪律：钱不用 double。）
 *
 * <h3>🔴 用 {@code newInstance()}，不用全局 {@code AviatorEvaluator}</h3>
 * 全局那个是<b>进程级单例</b>，任何模块都能 {@code getInstance().setOption(...)} 改回来 ——
 * 而改回来<b>不报错</b>。锁在一个私有实例上，别人拿不到句柄。
 *
 * <p>🔴 「别人拿不到句柄」这半句由 {@code QlzgAviatorSandboxGuardTest} <b>静态</b>钉住
 * （扫整个后端的 main 源码，不只本模块）。跑测试是断不出来的：
 * 本类那 21 个行为用例用的都是这个私有实例，全局那个被谁改了与它们<b>无关</b>，
 * 于是「lambda 被禁」「Java 类访问被禁」全绿 ——
 * 而另一条代码路径已经从全局单例上取了一个放开特性的求值器去跑同一批 {@code expr}。
 *
 * <h3>⚠️ 残留风险：aviator <b>没有</b>求值超时</h3>
 * {@link Options} 里没有 timeout 这一项（实测枚举全清单），所以一条
 * {@code 99999999 ** 99999999} 能把线程占住。这里<b>不加</b>超时（也没有可加的），
 * 判据是「谁能写 {@code expr}」：只有持 {@code qlzg:review:config} 的技术负责人，
 * 且 I5-e 的配置页在<b>保存时</b>就先 {@link #compile} 一次（脚本 07 处置 1 末段的要求）。
 * 🔴 所以这条风险的边界是「内部有权者写了一条把自己卡死的规则」，
 * 不是「匿名用户打挂服务」—— 记下来，不修。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgRuleExprSandbox {

    /**
     * aviator 报「变量找不到」时的原文形状，用来把事实名从异常里抠出来
     *
     * <p>🔴 抠它是为了 {@code REVIEW_RULE_FACT_MISSING} 的第二个占位符：
     * 那句报错要能说出<b>是哪个事实</b>查不到。只说「规则 R01 求值失败」的话，
     * 排查的人得自己去猜 loader 少声明了哪一个键 —— 而 16 个根下有一百多个键。
     *
     * <p>⚠️ 抠不出来时退回整条异常原文，<b>不要</b>退回一个空串：
     * 空串会让那句报错变成「规则「R01」引用的事实「」查不到」，看着像文案 bug。
     */
    private static final Pattern MISSING_VAR = Pattern.compile("Could not find variable\\s+(\\S+)");

    /**
     * {@code message_template} / {@code suggestion_template} 里的占位符
     *
     * <p>🔴 与 {@code expr} 共用<b>同一份 env</b>（脚本 07 处置 6），
     * 所以这里匹配的键形状与 {@link QlzgRuleFactKeys} 完全一致。
     *
     * <p>🔴 刻意<b>不用</b>任何模板引擎（poi-tl / freemarker / hutool 的 StrUtil.format）：
     * 处置 6 的原话是「模板引擎只做替换」。一个真正的模板引擎会带来条件、循环与过滤器，
     * 而模板文本同样是机构可写的数据 —— 那等于在 {@code expr} 之外又开了一个可执行入口，
     * 且它<b>不过</b>本类的特性集。
     */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}${]+)}");

    /**
     * 词表里有、而这一份报告供不上的那一格，在命中说明里印什么
     *
     * <p>🔴 措辞是<b>用户可见</b>的，改它等于改一句要归档 30 年的法定文书上的话。
     * 刻意不写「无」「N/A」「null」「0」：前三个读起来像「查过了、这一项没有」，
     * 最后一个会被读成一个数（而 {@code 总价 = 单价 × 0} 恰好能自洽地算出 0）——
     * 与 {@code QlzgRuleFactLoader#CONDITIONAL_FACTS} 拒绝填 0 是同一条纪律，
     * 只是那一条管的是<b>判定</b>，这一条管的是<b>展示</b>。
     *
     * <p>🔴 也刻意<b>不</b>写成空串：处置 6 的原话是「替换成空串则看起来像文案写错了」，
     * 那句话在<b>这一支</b>上仍然成立 ——「总价大写「」与小写 不一致」
     * 读起来像模板少了个变量，而不像报告少填了一格。
     */
    private static final String ABSENT_FACT_TEXT = "（这一格没有值）";

    private final AviatorEvaluatorInstance aviator = buildSandbox();

    private static AviatorEvaluatorInstance buildSandbox() {
        AviatorEvaluatorInstance instance = AviatorEvaluator.newInstance();
        instance.setOption(Options.FEATURE_SET, Collections.<Feature>emptySet());
        instance.setOption(Options.NIL_WHEN_PROPERTY_NOT_FOUND, false);
        instance.setOption(Options.ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL, true);
        instance.setOption(Options.ALLOWED_CLASS_SET, Collections.emptySet());
        // 🔴 ENABLE_PROPERTY_SYNTAX_SUGAR 刻意【不】设，保持默认 true，见类注释第四条
        return instance;
    }

    /**
     * 编译一条 {@code expr}，并校验它引用的顶层名字<b>都是本引擎认识的事实根</b>
     *
     * <p>🔴 两个调用点，<b>都</b>必须走它：
     * <ul>
     * <li>I5-e 的配置页<b>保存时</b>（脚本 07 处置 1 末段）。不在保存时编译的后果是
     *     一条永远编译不过的表达式被存进库，然后在<b>复核运行时</b>才炸 ——
     *     而复核跑在状态迁移的唯一入口上（§9.4 纪律 3），炸在那里等于报告提交不了，
     *     且报错指向引擎、不指向那条规则；</li>
     * <li>每次运行前。缓存命中时这一步几乎免费。</li>
     * </ul>
     * 🔴 根校验放在这里而不是只放在配置页，是因为 {@code expr} 进库<b>不止一条路</b>：
     * 48 条种子就是脚本 07 直接 INSERT 的，压根没经过任何保存校验。
     *
     * <p>⚠️ {@code cached = true}：按 {@code expr} 原文缓存编译结果。
     * 🔴 缓存的键是<b>表达式文本</b>，不是 {@code rule_id} ——
     * 所以机构改了 R33 的 expr 之后不需要任何失效动作，新文本就是一个新键。
     * 反过来，若按 id 缓存，改完 expr 会<b>继续按旧的跑</b>，
     * 而配置页显示的是新的 —— 两边都对不上，且全程不报错
     * （与脚本 07 头部「软删旧行 + 重灌」那个坑是同一个形状）。
     * ⚠️ 根校验<b>刻意放在缓存之外</b>：命中缓存时它照跑。
     * 它是纯内存的十几次字符串比较，而放在缓存之内就等于
     * 「同一段 expr 第二次出现时不再校验」—— 那种「有时校验有时不校验」的形状
     * 会让缺陷只在第一次运行时出现，之后再也复现不了。
     *
     * @param ruleCode 只为报错信息可读，不参与编译
     * @throws cn.enlev.ainb.framework.common.exception.ServiceException 语法错
     *         （{@code REVIEW_RULE_EXPR_INVALID}）或引用了不认识的名字
     *         （{@code REVIEW_RULE_EXPR_UNKNOWN_ROOT}，理由见那个错误码的注释）
     */
    public Expression compile(String ruleCode, String expr) {
        Expression compiled;
        try {
            compiled = aviator.compile(expr, true);
        } catch (RuntimeException e) {
            // 🔴 编译失败要在【保存时】就把原因原文交出去：aviator 的语法报错带行列号，
            //    那是配置页上唯一能让人自己改对的信息
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REVIEW_RULE_EXPR_INVALID,
                    ruleCode, e.getMessage());
        }
        rejectUnknownRoots(ruleCode, compiled);
        return compiled;
    }

    /**
     * 🔴🔴 拦住「漏写了根前缀」的单段标识符 —— 它是本引擎<b>唯一一条静默失效</b>的路
     *
     * <p>纪律 (a)（expr 引用了 loader 没声明的名字必须炸）靠的是 aviator 自己抛
     * {@code Could not find variable}，而<b>它只对带点号的名字抛</b>。实测：
     * <pre>
     *   sections.notDeclared == 0  → 抛（响的）
     *   notDeclared == 0           → false，不抛
     *   notDeclared != 0           → true， 不抛
     * </pre>
     * 于是 {@code missingRequiredCount != 0} 这条 expr 编译得过、求值成功、恒返回 true ——
     * <b>这条规则从此永远通过，配置页上看着完全正常，档案里记成「查过、没问题」，存 30 年。</b>
     * 而 {@code QlzgRuleExprPaths} 结构上看不见它（那边的正则要求至少一个点号，
     * 理由写在它的类注释里）。
     *
     * <p>✅ 用的是<b>白名单</b>：{@code getVariableNames()} 对点号路径只返回<b>根</b>，
     * 而函数名（{@code include} / {@code math.abs} / {@code string.length}）与字面量
     * （{@code true} / {@code false} / {@code nil}）<b>一个都不返回</b>（实测，
     * 逐条钉在 {@code QlzgRuleExprSandboxTest}）。所以拿它去比
     * {@link QlzgReviewFactRoots#declared()} 那 16 个根就够了，
     * 🔴 不需要维护一份 aviator 函数名黑名单 —— 那份黑名单是会被漏的，
     * 而漏一个的表现是「守卫报词表里没有 {@code string.length}」，
     * 一个假红的守卫会被下一个人直接删掉。
     */
    private void rejectUnknownRoots(String ruleCode, Expression compiled) {
        for (String name : variableNamesOf(compiled)) {
            if (!QlzgReviewFactRoots.declared().contains(name)
                    && !QlzgReviewFactRoots.functionNamespaces().contains(name)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.REVIEW_RULE_EXPR_UNKNOWN_ROOT,
                        ruleCode, name, QlzgReviewFactRoots.declared());
            }
        }
    }

    /**
     * 求值一条 {@code expr}，返回它<b>通过</b>了没有
     *
     * <p>🔴🔴 「求值失败」与「未命中」是两件<b>绝不能合并</b>的事，见
     * {@code ErrorCodeConstants#REVIEW_RULE_FACT_MISSING} 上那段注释。
     * 本方法对失败<b>抛异常</b>，由调用方（{@code QlzgRuleRunner}）决定这一条记成什么；
     * 🔴 它<b>绝不</b>在这里 {@code catch} 成 {@code false} 或 {@code true} ——
     * 一条查不到事实的规则判成通过，比它判成命中危险得多：
     * 命中会被人看见，通过会被归档 30 年。
     *
     * <p>🔴 结果必须是 {@link Boolean}。不是的话抛 {@code REVIEW_RULE_EXPR_NOT_BOOLEAN}：
     * 空特性集下单段变量名（{@code foo}）解析不到会返回 {@code null} 而不抛，
     * 一条写成 {@code sections.missingRequiredCount} 的 expr（漏了 {@code == 0}）
     * 会「求值成功」并返回一个 {@code Long}。此时若按「非 false 即通过」处理，
     * 这条规则就<b>永远通过</b>，而配置页上它看着完全正常。
     *
     * <p>🔴 那一条<b>刻意不</b>复用 {@code REVIEW_RULE_FACT_MISSING}：后者的模板是
     * 「规则「{}」引用的<b>事实</b>「{}」<b>查不到</b>」，把「返回的不是布尔值」塞进第二个
     * 占位符之后读到的是一句不成话的报错，而它指向 loader（运维要修的），
     * 真相却是那条 expr 漏写了比较运算符（配置的人要修的）。
     * 两种原因的修法完全不同，报错指错方向等于让两个人都白查一遍。
     *
     * @return {@code true} = 这条规则通过（没有命中）；{@code false} = 命中
     */
    public boolean evalPassed(String ruleCode, Expression expr, Map<String, Object> env) {
        Object result;
        try {
            result = expr.execute(env);
        } catch (ExpressionRuntimeException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REVIEW_RULE_FACT_MISSING,
                    ruleCode, missingFactNameOf(e));
        }
        if (!(result instanceof Boolean passed)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REVIEW_RULE_EXPR_NOT_BOOLEAN,
                    ruleCode, result == null ? "null" : result.getClass().getSimpleName());
        }
        return passed;
    }

    /**
     * 一条已编译的 {@code expr} 里，aviator 认作<b>变量</b>的那些名字
     *
     * <p>🔴 实测（5.3.3）：对点号路径它<b>只给出根</b>——
     * {@code sections.S07A.textLen > 0} 返回 {@code [sections]}。
     * 所以它<b>不能</b>用来校验叶子（那是 {@link QlzgRuleExprPaths#pathsOf} 的活，
     * 脚本 07 处置 2 那句「{@code getVariableNames()} 会返回完整路径」是错的）。
     *
     * <p>🔴 但它恰好能看见 {@code QlzgRuleExprPaths} 结构上<b>看不见</b>的东西：
     * <b>单段</b>标识符。那边的正则要求「至少一个点号」，理由写在它的类注释里
     * （单段名在本引擎里只有函数名、字面量、局部变量三种身份，而维护一份函数名黑名单是会被漏的）。
     * 于是 {@code missingRequiredCount == 0}（漏写了 {@code sections.} 这个根）
     * 在那一路里<b>一个路径都扫不出来</b>，而 aviator 会把它解析成一个查不到的变量 →
     * nil，再 {@code nil == 0} → <b>{@code false}，不抛</b>。
     * 一条规则于是恒判「未命中」，配置页上它看着完全正常。
     *
     * <p>⚠️ 本方法是那条洞的<b>探测口</b>：拿它返回的根去比
     * {@link QlzgReviewFactRoots#declared()} ∪ {@link QlzgReviewFactRoots#functionNamespaces()}，
     * 用的是一份 16 项的<b>白名单</b>，不是一份几十项的函数名黑名单 ——
     * 于是 {@code QlzgRuleExprPaths} 那条「不要维护黑名单」的纪律不必被打破。
     *
     * @return aviator 给的原始列表；调用方<b>不要</b>假定它可变或有序
     */
    public List<String> variableNamesOf(Expression expr) {
        return expr.getVariableNames();
    }

    /**
     * 渲染 {@code message_template} / {@code suggestion_template}
     *
     * <h3>🔴 解析不到的占位符分两种，处置【不同】</h3>
     * <b>① 词表里没有这个名字</b>（{@link QlzgRuleFactKeys#of} 返回 {@code null}）
     * ⇒ <b>原样留着</b>（{@code ${x.y.z}} 一个字符都不改），这是处置 6 的原话：
     * 留着至少能看出是<b>哪个变量</b>没供上，替换成空串则看起来像文案写错了。
     * 这一支是一次<b>配置缺陷</b>（模板写错了名字，或种子脚本绕过了保存期校验
     * {@code REVIEW_RULE_TEMPLATE_PLACEHOLDER_UNKNOWN}），是必须被发现的那一类。
     *
     * <p><b>② 词表里有、而这一份报告供不上</b> ⇒ 印 {@link #ABSENT_FACT_TEXT}。
     * 这一支<b>不是</b>缺陷，是这份报告的数据状况：{@code fields.unit_price.rendered}
     * 那四个是<b>条件性</b>事实（{@code QlzgRuleFactLoader#CONDITIONAL_FACTS}），
     * 报告确实缺那一格时整个键就不放。实测（2026-11-03 第四轮走查）R07 的命中说明
     * 印出的是「总价大写「」与小写 ${fields.total_price.rendered} 不一致」——
     * 一串内部事实路径挂在一条要归档 30 年的 BLOCK 命中上，
     * 评估师读到的是「平台文案写坏了」，而真相是「这份报告没填总价」。
     * 两种真相的修法完全不同，所以不能共用一种处置。
     *
     * <p>⚠️ 判据<b>刻意是「在不在词表里」而不是「是不是条件性事实」</b>：
     * 一个非条件性事实也可能只出现在模板里、不出现在 {@code expr} 里
     * （R07 的 {@code total_price} 就是这样：判定只看 {@code parseOk}），
     * 于是它缺值时 expr 不抛、照样命中、照样要渲染那句文案。
     * 按「是不是条件性」分流会漏掉这一类，而那正是本次实测踩到的那一类。
     *
     * <p>🔴 用的是与 {@link #evalPassed} <b>完全相同</b>的那份 env。
     * 分开供的话就可能出现「判定用了 A 值、展示给评估师的是 B 值」——
     * 那会让评估师照着 B 值改，改完仍然命中 A，然后得出「这规则是坏的」的结论，
     * 进而要求关掉规则引擎（§11.9.1 纪律 3 那一栏写的后果）。
     *
     * <p>⚠️ 只做替换，<b>不</b>做任何格式化：给人看的数必须由 loader 事先格式化好
     * （{@code calc.deviationRateText} 就是这么来的 —— 模板里直接写
     * {@code ${calc.deviationRate}} 会打出 {@code 0.34000000000000002}）。
     *
     * @return 渲染后的文案；{@code template} 为空白时返回 {@code null}
     */
    public String renderTemplate(String template, Map<String, Object> env) {
        if (template == null || template.isBlank()) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1).trim();
            Object value = env.get(key);
            String replacement;
            if (value != null) {
                replacement = String.valueOf(value);
            } else if (QlzgRuleFactKeys.of(key) != null) {
                // 🔴 词表里有这个名字 ⇒ 是【这份报告缺这一格】，不是配置写坏了，
                //    见方法注释那两种处置的分流
                replacement = ABSENT_FACT_TEXT;
            } else {
                // 🔴 value == null 且词表外：与「键不存在」同一种处置，原样留着
                replacement = matcher.group(0);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * 从 aviator 的异常原文里抠出「查不到的那个事实名」
     */
    private static String missingFactNameOf(ExpressionRuntimeException e) {
        String message = e.getMessage();
        if (message == null) {
            return e.getClass().getSimpleName();
        }
        Matcher matcher = MISSING_VAR.matcher(message);
        return matcher.find() ? matcher.group(1) : message;
    }

    /**
     * 本沙箱<b>实际</b>放开的特性集 —— 只为守卫与报错信息可读
     *
     * <p>🔴 返回空集。它存在的理由是：一个「什么都没有」的配置在代码里看起来像
     * 「忘了配」，于是下一个人会顺手补一个 {@code Feature.If} 进去
     * （「规则里总得能写 if 吧」）。守卫拿它做断言，
     * 补的那一刻 CI 就红，而红的那条断言旁边写着为什么必须是空的。
     */
    public Set<Feature> allowedFeatures() {
        return Collections.emptySet();
    }

}
