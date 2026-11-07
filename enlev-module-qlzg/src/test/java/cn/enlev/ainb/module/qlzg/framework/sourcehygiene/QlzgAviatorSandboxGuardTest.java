package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 沙箱守卫 —— {@code QlzgRuleExprSandbox} 类注释里那句「<b>别人拿不到句柄</b>」的静态证明
 *
 * <h3>🔴 为什么这一条只能扫源码，跑测试永远看不出来</h3>
 * 复核规则的 {@code expr} 是<b>机构可写的数据</b>，而 aviator 的全局门面
 * {@code AviatorEvaluator} 是<b>进程级单例</b>：任何一个模块写一句
 * {@code AviatorEvaluator.getInstance().setOption(Options.FEATURE_SET, Feature.getFullFeatures())}
 * 就能把特性集整个放开，<b>而它不报错、不抛异常、不打日志</b>。
 *
 * <p>更麻烦的是它<b>连测试都骗得过</b>：{@code QlzgRuleExprSandboxTest} 那 21 个用例
 * 用的是 {@code newInstance()} 造出来的私有实例，全局那个被谁改了与它们<b>无关</b>，
 * 于是「lambda 被禁」「Java 类访问被禁」全绿 —— 而线上另一条代码路径
 * 从全局单例上取了一个放开特性的求值器去跑同一批 {@code expr}。
 * 这与 {@code QlzgCalcPathDisciplineGuardTest} 类注释里那句「跑一次看不出来」是同一类缺陷，
 * 判据只能是静态的。
 *
 * <h3>🔴 扫描域是<b>整个后端</b>，不是 qlzg 一个模块</h3>
 * 被看守的那件事是「<b>进程级</b>单例只有一个持有者」，域划小了命题就不成立：
 * 只扫 {@code enlev-module-qlzg} 的话，{@code enlev-module-agent} 里新写的一行
 * {@code AviatorEvaluator.getInstance()} 照样能把沙箱放开，而守卫全绿。
 * 实测域内 2580 个 main 源文件（2026-11-03），其中命中 aviator 的<b>只有两个</b>。
 *
 * <h3>⚠️ {@code Expression} 刻意<b>不</b>禁，这是本守卫划的那条线</h3>
 * {@code QlzgRuleRunner} 合法地持有一个编译好的 {@code Expression}
 * （{@code sandbox.compile(ruleCode, expr)} 的返回值）并缓存它。
 * 编译产物是<b>惰性</b>的：它自己不求值、也改不了任何 Option，
 * 求值时用的是哪个实例由<b>调用它的那个人</b>决定 —— 而那个人只有沙箱。
 * 禁掉 {@code Expression} 会让规则引擎没法缓存编译结果（48 条规则每次运行重编译一遍），
 * 而它拦不住任何一件本守卫要拦的事。
 * {@link #theAviatorPackageStaysInsideTheRuleEngine()} 用「文件集合恰好等于那两个」的形状
 * 把这条线钉住：{@code QlzgRuleRunner} 在域内、确实 import 了 aviator、却<b>不</b>被判违规。
 *
 * <h3>🔴 本守卫<b>管不到</b>的地方（诚实记下，不假装全面）</h3>
 * <ul>
 * <li>反射：{@code Class.forName("com.googlecode.aviator.AviatorEvaluator")} 里没有那个标识符。
 *     但反射拿到全局单例是一个<b>刻意</b>的动作，代码评审拦得住，静态守卫拦不住；</li>
 * <li>把句柄以 {@code Object} 为返回类型泄出去（{@code public Object getHandle()}）。
 *     {@link #theHandleIsAPrivateFinalFieldBuiltByAPrivateFactory()} 只断言
 *     <b>没有任何成员的声明类型是那个实例类型</b>，绕开声明类型同样属于刻意破坏；</li>
 * <li>{@code pom.xml}：谁都能声明 aviator 依赖。真出现第三个使用者时，
 *     它必须先 import 那个包，于是{@link #theAviatorPackageStaysInsideTheRuleEngine()}先红。</li>
 * </ul>
 *
 * @author 走进新时代
 */
class QlzgAviatorSandboxGuardTest {

    /**
     * 唯一被允许持有 aviator <b>句柄</b>的文件
     *
     * <p>🔴 写全路径而不是文件名：本守卫的命题里「哪一个包」本身就是判据的一部分
     * （规则引擎之外的包连 import 都不许），只写文件名的话
     * {@code controller} 包里新造一个同名文件就能顶替它 —— 而顶替的方向是<b>假绿</b>
     */
    private static final String SANDBOX =
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/engine/rule/QlzgRuleExprSandbox.java";

    /** 唯一被允许 import aviator 的那个包（相对仓库根） */
    private static final String RULE_ENGINE_PACKAGE =
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/engine/rule/";

    /** {@code QlzgRuleRunner} 只持有惰性的编译产物，见类注释「Expression 刻意不禁」那一段 */
    private static final String RUNNER =
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/engine/rule/QlzgRuleRunner.java";

    /**
     * 探测器①：aviator 这个库本身
     *
     * <p>🔴 认<b>包名</b>而不是认类名：认类名的话，一个全限定写法
     * {@code com.googlecode.aviator.AviatorEvaluator.getInstance()} 只会被
     * {@link #GLOBAL_FACADE} 报出「用了门面」，而一个
     * {@code com.googlecode.aviator.runtime.function.AbstractFunction} 的自定义函数注册
     * 压根不会被报 —— 那是在往求值器里<b>加</b>能力，比改 Option 更彻底
     */
    private static final Pattern AVIATOR_PACKAGE = Pattern.compile("\\bcom\\.googlecode\\.aviator\\b");

    /**
     * 探测器②：全局门面
     *
     * <p>🔴 {@code \b} 在末尾是<b>必需的</b>：没有它，{@code AviatorEvaluatorInstance}
     * 会连带命中，于是「持有句柄类型」与「用了全局门面」两件事分不开，
     * 而它们的处置完全不同（前者只在沙箱内合法，后者在沙箱内也只有 {@code newInstance} 合法）
     */
    private static final Pattern GLOBAL_FACADE = Pattern.compile("\\bAviatorEvaluator\\b");

    /** 探测器③：门面上的<b>静态调用</b>，捕获方法名 —— 唯一放行的是 {@code newInstance} */
    private static final Pattern FACADE_STATIC_CALL =
            Pattern.compile("\\bAviatorEvaluator\\s*\\.\\s*(\\w+)");

    /** 探测器④：句柄类型 */
    private static final Pattern HANDLE_TYPE = Pattern.compile("\\bAviatorEvaluatorInstance\\b");

    /** 探测器④的反面：一个<b>公开</b>成员，其声明类型就是句柄 */
    private static final Pattern PUBLIC_HANDLE_MEMBER =
            Pattern.compile("\\bpublic\\b[^;{}\\n]*\\bAviatorEvaluatorInstance\\b");

    /** 探测器④的正面：那个私有 final 字段，与它唯一的来源 */
    private static final Pattern PRIVATE_FINAL_HANDLE = Pattern.compile(
            "\\bprivate\\s+final\\s+AviatorEvaluatorInstance\\s+\\w+\\s*=\\s*buildSandbox\\s*\\(\\s*\\)");

    /** 探测器④的正面：造它的那个私有静态工厂 */
    private static final Pattern PRIVATE_FACTORY = Pattern.compile(
            "\\bprivate\\s+static\\s+AviatorEvaluatorInstance\\s+buildSandbox\\s*\\(\\s*\\)");

    // ==================== 规则 A：包只许出现在规则引擎里 ====================

    @Test
    @DisplayName("🔴 沙箱守卫 A：com.googlecode.aviator 只出现在 engine/rule 的两个文件里")
    void theAviatorPackageStaysInsideTheRuleEngine() {
        Set<String> files = filesMatching(AVIATOR_PACKAGE);
        assertEquals(Set.of(SANDBOX, RUNNER), files,
                "🔴 aviator 的使用面漂了。\n"
                        + "    本仓只用 aviator 做一件事：求值机构可写的复核规则 expr，"
                        + "而那件事必须全部经过 QlzgRuleExprSandbox（特性集锁死、类白名单为空）。\n"
                        + "    改法：新写的那一处改成注入 QlzgRuleExprSandbox 并调它的公开方法；"
                        + "如果它要的是【另一套】求值语义，那正好说明它不该用 aviator ——\n"
                        + "    一个不受沙箱约束的求值入口，等于把「改一条规则」变成「在服务器上执行任意代码」。\n"
                        + "    ⚠️ 确实要在 engine/rule 里加一个文件的话，把它加进本用例的期望集合，"
                        + "并在类注释里写清它为什么需要直接碰这个库");
    }

    // ==================== 规则 B：全局门面只有一个持有者 ====================

    @Test
    @DisplayName("🔴 沙箱守卫 B：全局门面 AviatorEvaluator 只出现在沙箱那一个文件里")
    void theGlobalFacadeHasExactlyOneHolder() {
        Set<String> files = filesMatching(GLOBAL_FACADE);
        assertEquals(Set.of(SANDBOX), files,
                "🔴 有第二个文件够到了 aviator 的【进程级单例】。\n"
                        + "    那个单例上的每一个静态方法（getInstance / execute / setOption / addFunction）"
                        + "改的都是全进程共享的状态，而改它【不报错】。\n"
                        + "    改法：注入 QlzgRuleExprSandbox。它内部的实例是 newInstance() 造的，"
                        + "与全局那个互不相干 —— 这正是它敢把特性集锁死的原因");
    }

    // ==================== 规则 C：沙箱内部也只许 newInstance ====================

    @Test
    @DisplayName("🔴 沙箱守卫 C：沙箱里对门面的静态调用只有 newInstance 一个")
    void theOnlyFacadeCallInsideTheSandboxIsNewInstance() {
        Set<String> calls = new LinkedHashSet<>();
        Matcher matcher = FACADE_STATIC_CALL.matcher(sandbox().code());
        while (matcher.find()) {
            calls.add(matcher.group(1));
        }
        assertEquals(Set.of("newInstance"), calls,
                "🔴 沙箱自己够回了全局单例。类注释第四条的原话是"
                        + "「全局那个是进程级单例，任何模块都能 getInstance().setOption(...) 改回来 —— "
                        + "而改回来不报错。锁在一个私有实例上，别人拿不到句柄」。\n"
                        + "    一旦这里出现 getInstance()，那条注释就成了假话，"
                        + "而 21 个行为用例【照样全绿】：它们断的是特性集被锁死，"
                        + "断不出「锁死的是不是全局那一个」");
    }

    // ==================== 规则 D：句柄不外泄 ====================

    @Test
    @DisplayName("🔴 沙箱守卫 D：句柄类型只出现在沙箱里，且那里没有任何公开成员是它")
    void theHandleNeverLeavesTheSandbox() {
        assertEquals(Set.of(SANDBOX), filesMatching(HANDLE_TYPE),
                "🔴 有第二个文件写得出那个实例类型，于是它有办法接住一个句柄。\n"
                        + "    拿到句柄就等于拿到 setOption：特性集、类白名单、"
                        + "属性语法糖全都能就地改回去，而不报错");

        List<Finding> leaks = match(sandbox(), PUBLIC_HANDLE_MEMBER, "公开的句柄成员");
        assertTrue(leaks.isEmpty(), () -> report(
                "🔴 沙箱把自己的求值器实例公开了出去",
                leaks,
                "要加能力就往 QlzgRuleExprSandbox 上加一个【做具体事】的方法"
                        + "（compile / evalPassed / renderTemplate 那三个的形状），"
                        + "不要把实例交出去 —— 交出去之后调用方能做的不止你需要的那一件事"));
    }

    @Test
    @DisplayName("🔴 沙箱守卫 D 的另一半：那个句柄是私有 final 字段，由一个私有静态工厂造出来")
    void theHandleIsAPrivateFinalFieldBuiltByAPrivateFactory() {
        Scanned sandbox = sandbox();
        assertEquals(1, countMatches(sandbox.code(), PRIVATE_FINAL_HANDLE),
                "🔴 那个字段不再是【private final】或不再由 buildSandbox() 初始化。\n"
                        + "    去掉 final 的后果是它可被就地替换：换成一个特性集放开的实例，"
                        + "而 21 个行为用例是在【替换之前】还是【之后】跑，决定它们红不红 —— "
                        + "一个结果取决于测试顺序的守卫等于没有守卫。\n"
                        + "    改成 public 的后果见 theHandleNeverLeavesTheSandbox");
        assertEquals(1, countMatches(sandbox.code(), PRIVATE_FACTORY),
                "🔴 buildSandbox() 不再是 private static，或出现了第二个。\n"
                        + "    四个 Option 全部在这一个方法里设（特性集为空、类白名单为空、"
                        + "属性找不到抛异常、浮点字面量走 BigDecimal），"
                        + "它一公开就等于把「造一个不受约束的求值器」这个能力交了出去");
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域是整个后端的 main 源码，不是空集，而且真的读到了内容")
    void scanDomainIsNotVacuous() {
        List<Scanned> files = mainSources();
        assertTrue(files.size() >= 2000,
                "只扫到 " + files.size() + " 个文件（实测 2580）—— 域一空，上面四条规则自动全绿，"
                        + "而全绿的守卫看起来与「一切正常」一模一样");

        Set<String> names = new LinkedHashSet<>();
        for (Scanned file : files) {
            names.add(file.fileName());
        }
        // 🔴 光有数量不够：数量对得上也可能是「只扫到了一个模块」。
        //    下面几个分属四个不同的构件，任一个缺席都说明域没铺满
        assertTrue(names.containsAll(List.of(
                        "QlzgRuleExprSandbox.java", "QlzgRuleRunner.java",   // qlzg 的规则引擎
                        "JsonUtils.java",                                    // enlev-common
                        "TenantContextHolder.java",                          // 租户 starter
                        "GlobalExceptionHandler.java",                       // web starter
                        "EnlevServerApplication.java")),                     // 启动模块
                "扫描域里少了关键文件，说明域没铺满整个后端");

        // 🔴 还要证明【读得到内容】：读成空串的话文件数与文件名都对，而四条规则全绿
        String all = String.join("\n", files.stream().map(Scanned::code).toList());
        assertTrue(countOccurrences(all, "@Service") > 100,
                "扫到的文本里只有 " + countOccurrences(all, "@Service") + " 处 @Service —— "
                        + "要么是剔注释剔多了，要么是读盘读成了空");
        assertTrue(all.contains("AviatorEvaluator.newInstance()"),
                "沙箱里那句 newInstance() 没被扫到，四条规则断的都是空文本");
    }

    @Test
    @DisplayName("自检 —— 四个探测器喂进反面教材都报得出来，而注释与字符串里的同样文本不报")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        String snippet = """
                package cn.enlev.ainb.module.agent.service;

                import com.googlecode.aviator.Options;

                /**
                 * 类注释里的反面教材：AviatorEvaluator、AviatorEvaluatorInstance、
                 * AviatorEvaluator.getInstance()、com.googlecode.aviator.Feature。
                 * 这一整段都【不该】被报出来。
                 */
                public class Broken {

                    private final AviatorEvaluatorInstance leaked = AviatorEvaluator.getInstance();

                    public AviatorEvaluatorInstance getHandle() {
                        return leaked;
                    }

                    void go() {
                        String note = "别用 AviatorEvaluator.execute() 跑机构写进来的表达式";
                        AviatorEvaluator.addFunction(null);
                        AviatorEvaluator.setOption(Options.FEATURE_SET, null);
                        AviatorEvaluatorInstance other = AviatorEvaluator.newInstance();
                    }
                }
                """;
        Scanned scanned = scan("snippet/Broken.java", snippet);

        // ① 注释（5–9 行）与字符串（19 行）里的同形文本一律不报 ——
        //    报了的话守卫会红在【解释规则的那段文字】上，然后被人删掉。
        //    本模块的注释里正写着大量反面教材，QlzgRuleExprSandbox 自己的类注释就有
        //    一句「任何模块都能 getInstance().setOption(...) 改回来」
        assertNothingInRange(match(scanned, AVIATOR_PACKAGE, "包名"), 5, 9, "注释里的包名");
        assertNothingInRange(match(scanned, GLOBAL_FACADE, "全局门面"), 5, 9, "注释里的门面名");
        assertNothingInRange(match(scanned, GLOBAL_FACADE, "全局门面"), 19, 19, "字符串里的门面名");
        assertNothingInRange(match(scanned, HANDLE_TYPE, "句柄类型"), 5, 9, "注释里的句柄类型");

        // ② 而代码里的每一处都报得出来。🔴 数【行】不数【次】：一行里同时有
        //    AviatorEvaluatorInstance 与 AviatorEvaluator 是两个探测器各报一次，
        //    次数会随正则怎么拆分而变，行数不会。
        //    🔴 第 14 行（那个公开 getter 的签名）刻意【不在】门面探测器的期望里：
        //    它写的是 AviatorEvaluatorInstance，而末尾那个 \b 正是要让它不命中 ——
        //    「持有句柄类型」与「用了全局门面」是两件事，处置完全不同
        assertEquals(List.of(3), lines(match(scanned, AVIATOR_PACKAGE, "包名")),
                "包名探测器漏了 import 行");
        assertEquals(List.of(12, 20, 21, 22), lines(match(scanned, GLOBAL_FACADE, "全局门面")),
                "全局门面探测器漏了 getInstance / addFunction / setOption / newInstance 之一，"
                        + "或者它把 AviatorEvaluatorInstance 也一起命中了（末尾少了 \\b）");
        assertEquals(List.of(12, 14, 22), lines(match(scanned, HANDLE_TYPE, "句柄类型")),
                "句柄类型探测器漏了字段声明 / 公开 getter / 局部变量之一");
        assertEquals(List.of(14), lines(match(scanned, PUBLIC_HANDLE_MEMBER, "公开的句柄成员")),
                "公开成员探测器要么漏了那个 getter，要么把 private 的字段与 public class 那一行也报了");
        assertEquals(List.of("getInstance", "addFunction", "setOption", "newInstance"),
                staticCalls(scanned),
                "静态调用探测器抓到的方法名集合不对 —— 规则 C 靠的就是这个集合恰好等于 {newInstance}");
    }

    @Test
    @DisplayName("自检 —— 三条豁免都还对着一行真代码（死条目 = 假绿）")
    void everyExemptionIsStillInTheCode() {
        Path root = repoRoot();
        // 🔴 形状与 QlzgCalcPathDisciplineGuardTest#everyReviewedExceptionIsStillInTheCode 同：
        //    一条对不上任何代码的豁免是死条目，而死条目会让下一个人以为「这里本来就松」。
        //    SANDBOX 那条更要紧：文件被挪走之后，规则 B/C/D 会去断一个不存在的文件，
        //    而 sandbox() 的 fail 虽然会响，规则 A 却会因为期望集合里少一个真文件而报出
        //    一句指向错误方向的错
        for (String relative : List.of(SANDBOX, RUNNER)) {
            assertTrue(Files.isRegularFile(root.resolve(relative)),
                    "豁免指向的文件不存在了：" + relative
                            + "\n    挪了包就把本类里那三个常量一起改掉 —— 留着它，"
                            + "新写在旧位置的真违规会被它放过");
        }
        // 🔴 RUNNER 还必须【真的】import 了 aviator：它不 import 的话，
        //    「Expression 刻意不禁」那一段就成了对着一个空位写的说辞，
        //    而下一位读者会以为规则引擎里还有一个持有编译产物的文件没被扫到
        assertTrue(readText(root.resolve(RUNNER)).contains("com.googlecode.aviator.Expression"),
                RUNNER + " 已经不持有 aviator 的 Expression 了 —— "
                        + "把它从期望集合里去掉，并在类注释里改掉「Expression 刻意不禁」那一段");
    }

    // ==================== 探测器 ====================

    /** 一处命中。{@code line} 是 1 基，与编辑器里看到的一致 */
    private record Finding(String where, int line, String text, String kind) {
        @Override
        public String toString() {
            return where + ":" + line + "  [" + kind + "]  " + text;
        }
    }

    /**
     * 一个文件扫之前的两份文本
     *
     * @param code     剔掉注释<b>与</b>字符串字面量之后的文本，长度与原文相同（行号列号都对得上）
     * @param rawLines 原文逐行，报错时给人看的是这一份
     */
    private record Scanned(String where, String fileName, String code, List<String> rawLines) {
    }

    /** 全库里命中一个探测器的文件集合（相对仓库根、正斜杠） */
    private static Set<String> filesMatching(Pattern pattern) {
        Set<String> files = new LinkedHashSet<>();
        for (Scanned file : mainSources()) {
            if (pattern.matcher(file.code()).find()) {
                files.add(file.where());
            }
        }
        return files;
    }

    private static Scanned sandbox() {
        for (Scanned file : mainSources()) {
            if (file.where().equals(SANDBOX)) {
                return file;
            }
        }
        return fail("扫描域里没有 " + SANDBOX + " —— 域没铺满整个后端，四条规则断的都是空文本");
    }

    /** 门面上的静态调用名，按出现顺序去重 */
    private static List<String> staticCalls(Scanned file) {
        List<String> calls = new ArrayList<>();
        Matcher matcher = FACADE_STATIC_CALL.matcher(file.code());
        while (matcher.find()) {
            if (!calls.contains(matcher.group(1))) {
                calls.add(matcher.group(1));
            }
        }
        return calls;
    }

    /**
     * 在剔过注释与字面量的文本上跑一个探测器
     *
     * <p>🔴 与 {@code QlzgCalcPathDisciplineGuardTest#match} 有一处<b>刻意</b>的不同：
     * 那里 {@code import} 行一律不报（一行 {@code import java.util.HashSet;} 不产生任何遍历序），
     * 这里<b>照报</b>。理由是两条规则看守的东西不一样：
     * 那边看守的是运行期的行为，import 不产生行为；
     * 这边看守的是「谁够得到这个库」，而 import 恰恰就是<b>够到</b>的那一下 ——
     * 它是整条链上最早、也是最便宜的一处症状。等它变成 {@code getInstance()} 再报就晚了
     */
    private static List<Finding> match(Scanned file, Pattern pattern, String kind) {
        List<Finding> found = new ArrayList<>();
        Matcher matcher = pattern.matcher(file.code());
        while (matcher.find()) {
            int line = lineOf(file.code(), matcher.start());
            found.add(new Finding(file.where(), line, file.rawLines().get(line - 1).trim(), kind));
        }
        return found;
    }

    private static int countMatches(String code, Pattern pattern) {
        int count = 0;
        Matcher matcher = pattern.matcher(code);
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static List<Integer> lines(List<Finding> findings) {
        return findings.stream().map(Finding::line).distinct().sorted().toList();
    }

    private static void assertNothingInRange(List<Finding> findings, int from, int to, String what) {
        for (Finding finding : findings) {
            assertTrue(finding.line() < from || finding.line() > to,
                    what + "被报了出来（第 " + finding.line() + " 行）：" + finding);
        }
    }

    private static String report(String rule, List<Finding> findings, String howToFix) {
        Map<String, List<Finding>> byKind = new LinkedHashMap<>();
        for (Finding finding : findings) {
            byKind.computeIfAbsent(finding.kind(), key -> new ArrayList<>()).add(finding);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(rule).append("\n    共 ").append(findings.size()).append(" 处：\n");
        byKind.forEach((kind, list) -> {
            sb.append("    [").append(kind).append("]\n");
            for (Finding finding : list) {
                sb.append("        ").append(finding).append('\n');
            }
        });
        return sb.append("    改法：").append(howToFix).toString();
    }

    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        for (int i = text.indexOf(token); i >= 0; i = text.indexOf(token, i + token.length())) {
            count++;
        }
        return count;
    }

    // ==================== 文件与文本 ====================

    /**
     * 整个后端的 main 源码
     *
     * <p>🔴 用 {@code walkFileTree} 而不是 {@code Files.walk}：域是<b>仓库根</b>，
     * 底下有 {@code .git}（几万个 object 文件）与每个模块的 {@code target}。
     * {@code Files.walk} 不支持剪枝，会把这些全走一遍再靠 filter 丢掉 ——
     * 而这条守卫每次跑全量测试都要跑一次，慢到几秒的守卫会被下一个人 {@code @Disabled} 掉
     *
     * <p>🔴 结果<b>缓存</b>在静态字段里：域是 2580 个文件，而七个用例里有六个都要走一遍
     * （{@link #theHandleNeverLeavesTheSandbox()} 一个用例就要走两遍 ——
     * 一次找违规文件、一次取沙箱自己）。不缓存的话本类会比它看守的那件事还慢
     */
    private static List<Scanned> cachedMainSources;

    private static List<Scanned> mainSources() {
        if (cachedMainSources == null) {
            cachedMainSources = collectMainSources();
        }
        return cachedMainSources;
    }

    private static List<Scanned> collectMainSources() {
        Path root = repoRoot();
        List<Scanned> files = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String name = dir.getFileName().toString();
                    if (name.equals(".git") || name.equals("target") || name.equals("node_modules")) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String where = root.relativize(file.toAbsolutePath()).toString().replace('\\', '/');
                    if (where.endsWith(".java") && where.contains("/src/main/java/")) {
                        files.add(scan(where, readText(file)));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return fail("扫不动 " + file.toAbsolutePath() + "：" + exc
                            + "。扫失败必须大声报错，不能静默跳过 —— 跳过就等于那个文件从此无人看守");
                }
            });
        } catch (IOException e) {
            fail("走不动仓库根 " + root.toAbsolutePath() + "：" + e);
        }
        // 🔴 三个常量之间的一致性要在这一趟里就断掉：规则 A 的判据是「命中包名的文件
        //    恰好等于这两个」，而它默认那两个都在 RULE_ENGINE_PACKAGE 底下。
        //    常量之间对不上的话，规则 A 会红出一句指向错误方向的错
        for (String relative : List.of(SANDBOX, RUNNER)) {
            assertTrue(relative.startsWith(RULE_ENGINE_PACKAGE),
                    "常量之间对不上：" + relative + " 不在 " + RULE_ENGINE_PACKAGE + " 底下");
        }
        assertTrue(files.stream().anyMatch(file -> file.where().equals(SANDBOX)),
                "扫了 " + files.size() + " 个文件却没扫到沙箱那一个 —— 域的形状不对");
        return files;
    }

    private static Scanned scan(String where, String raw) {
        String code = blankLiterals(stripComments(raw));
        String fileName = where.substring(where.lastIndexOf('/') + 1);
        return new Scanned(where, fileName, code, List.of(raw.split("\n", -1)));
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不出 " + file.toAbsolutePath() + "：" + e
                    + "。读失败必须大声报错，不能静默跳过 —— 跳过就等于那个文件从此无人看守");
        }
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 这一份是从 {@code QlzgResourceFieldNameGuardTest} 抄来的第 <b>五</b> 份拷贝
     * （另四份在 {@code QlzgUserFacingTextGuardTest}、{@code QlzgSeedRulePinTest}、
     * {@code QlzgCalcPathDisciplineGuardTest} 与 infra 的 {@code MeteringAppendOnlyGuardTest} 里）。
     * 抄而不是抽公共类，理由与本仓已有的四份一致：它只被测试用，
     * 而放进 {@code enlev-spring-boot-starter-test} 的 main 源码会进生产 jar，
     * 为一个测试专用的路径探测付这个代价不划算
     */
    private static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (!Files.isRegularFile(dir.resolve("pom.xml"))) {
                continue;
            }
            try (Stream<Path> children = Files.list(dir)) {
                long modules = children.filter(Files::isDirectory)
                        .filter(p -> p.getFileName().toString().startsWith("enlev-module-"))
                        .count();
                if (modules >= 5) {
                    return dir;
                }
            } catch (IOException ignored) {
                // 这一层读不动就继续向上，最终由下面的 fail 兜住
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到仓库根"
                + "（认法：有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）");
    }

    /**
     * 把注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>🔴 替成等长空白而不是删掉，是为了<b>行号与列号都仍然对得上</b>：
     * 报错信息里的 {@code 文件:行号} 要能直接点过去。换行原样保留，其余一律替成空格。
     *
     * <p>与 {@code QlzgCalcPathDisciplineGuardTest} 里那一份逐字一致
     * （拷贝的理由见 {@link #repoRoot()}）
     */
    private static String stripComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            boolean slash = c == '/' && i + 1 < text.length();
            if (slash && text.charAt(i + 1) == '/') {
                while (i < text.length() && text.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (slash && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? text.length() : end + 2;
                for (; i < end; i++) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            } else if (c == '"' || c == '\'') {
                i = copyLiteral(out, text, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** 原样抄一个字符串 / 字符字面量（含两端引号），返回抄完之后的位置 */
    private static int copyLiteral(StringBuilder out, String text, int from) {
        char quote = text.charAt(from);
        if (quote == '"' && text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            end = end < 0 ? text.length() : end + 3;
            out.append(text, from, end);
            return end;
        }
        out.append(quote);
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            out.append(c);
            i++;
            if (c == '\\') {
                if (i < text.length()) {
                    out.append(text.charAt(i));
                    i++;
                }
            } else if (c == quote || c == '\n') {
                break;
            }
        }
        return i;
    }

    /**
     * 把字符串与字符字面量的<b>内容</b>替成等长空白，两端的引号留下
     *
     * <p>🔴 这一步对本守卫尤其要紧：{@code QlzgRuleExprSandbox} 自己的类注释与
     * 报错文案里都写着 {@code AviatorEvaluator} 这几个字母，
     * 不剔的话规则 B 会红在<b>解释规则的那段文字</b>上 ——
     * 而红得没道理的守卫，下一个人会把触发它的那段注释删掉，
     * 于是规则和它的理由一起消失
     */
    private static String blankLiterals(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                i = blankOneLiteral(out, text, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * 空白掉一个字面量，返回它之后的位置
     *
     * <p>🔴 <b>消费掉多少字符就往 out 里写多少字符</b>，一条不差：
     * {@link #lineOf} 靠的是「{@code code} 与原文等长」这个前提，
     * 少写一个字符，那之后每一处命中的行号都会往上偏一行 ——
     * 而偏一行的报错会把人指到<b>正确</b>的那一行上
     */
    private static int blankOneLiteral(StringBuilder out, String text, int from) {
        char quote = text.charAt(from);
        if (quote == '"' && text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            end = end < 0 ? text.length() : end + 3;
            for (int i = from; i < end; i++) {
                out.append(text.charAt(i) == '\n' ? '\n' : ' ');
            }
            return end;
        }
        out.append(' ');
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            out.append(c == '\n' ? '\n' : ' ');
            i++;
            if (c == '\\') {
                if (i < text.length()) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
            } else if (c == quote || c == '\n') {
                break;
            }
        }
        return i;
    }

}
