package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 * 启凌智估的一条注入纪律：<b>{@code exception(CODE, args…)} 的实参个数，
 * 必须等于 {@code CODE} 那句模板里 &#123;&#125; 的个数</b>。
 *
 * <h3>为什么要有这条守卫</h3>
 * 格式化用的是 {@code StrUtil.format}，它的规则是「按顺序往 &#123;&#125; 里填，
 * <b>多出来的实参直接丢弃，少给的实参原样留着 &#123;&#125; 不填</b>」。
 * 两个方向都<b>不抛异常、不写日志</b>。于是这类缺陷在运行期是彻底静默的：
 * 接口照样返回 200，错误码照样对，只有那句给人看的话是错的。
 *
 * <p>🔴 这不是假设，2026-11-01 就中招过一次，而它是被一条<b>算术测试</b>顺手抓出来的
 * （{@code QlzgValuationMethodArithmeticTest#allCasesUnusableIsItsOwnErrorCode}）：
 * {@code CALCULATION_CASE_UNUSABLE} 的模板只有两个 &#123;&#125;，
 * 而 {@code MarketComparisonMethod:193} 给了三个实参，得到的是
 * 「终选的 <b>市场比较法</b> 条可比案例全部无法用于比较法测算：<b>2</b>。」——
 * 方法名进了条数的槽、条数进了原因的槽，
 * 而第三个实参（每条案例各自算不出单价的原因）<b>整个消失</b>。
 * 那半句恰恰是评估师唯一能拿去核对的东西：
 * 「#13 分母缺失（建筑面积没填）」是去补面积，「#14 分子缺失（总价没填）」是去补总价，
 * 丢掉之后他只能把两条案例全换掉，而真正的问题可能是导入漏了一列。
 *
 * <h3>🔴 为什么用扫源码，而不是写一条运行期断言</h3>
 * 这件事<b>没有</b>运行期形态：{@code exception(...)} 是可变参数，
 * 传几个都编译得过，而「模板有几个槽」是另一个文件里的一串字面量。
 * 要让它们在运行期相遇，得等那一条错误真的被触发 ——
 * 而错误分支恰恰是测试覆盖率最低的地方（本仓 210 处调用里，
 * 被测试真跑到的远少于一半）。扫源码一次就把 210 处全看了。
 *
 * <h3>🔴 扫源码的守卫必须自带「不空转」的证明</h3>
 * 一条扫源码的断言有两种失败方式：<b>红了</b>（有人违规）与<b>假绿</b>（认法失效，
 * 扫描域悄悄变成空集）。后者更危险，因为它长得跟「一切正常」一模一样：
 * 只要 {@link #CALL} 那个正则少认一种写法，或者 {@link #parseTemplates} 认不出多行拼接，
 * 这条守卫就从今往后恒绿。所以配了两条自检：
 * {@link #scanIsNotVacuous()}（数量下限 + 五个已知模板的槽数，
 * 其中 {@code CASE_LOCATION_INVALID} 专治「数 &#123; 而不是数 &#123;&#125;」这类认法漂移）
 * 与 {@link #detectorStillCatchesTheOriginalBug()}（把当年那段原样喂回去，必须报出来）。
 *
 * <p>⚠️ 同理，<b>红得没道理的守卫比没有守卫更糟</b>：它会被下一个人「修」成
 * 把触发它的那段代码删掉，于是规则和它的理由一起消失。
 * {@link #stripComments} 存在的全部理由就是不让这件事发生 ——
 * {@code ErrorCodeConstants} 的注释里正写着若干 &#123;&#125; 与 {@code exception(...)}
 * 作为讲解材料，不剔注释的话守卫会天天红在 javadoc 上。
 *
 * <h3>🔴 本守卫的边界</h3>
 * 它只看<b>静态可判定</b>的那一类：第一个实参是一个写出来的常量名，
 * 其余实参是逐个写出来的表达式。两类越界各有归宿 ——
 * <ul>
 * <li><b>第一个实参是变量</b>（{@code throw exception(violation)}）：认不出它是哪一个码，
 *     于是落进 {@link #DYNAMIC_CALL_SITES}。那不是放行：清单列出那个变量能取到的
 *     <b>每一个</b>码，每一个都照样与实参个数比一遍；</li>
 * <li><b>把数组整个展开传进去</b>（{@code exception(CODE, someObjectArray)}）：
 *     会被报成「实参 1 个、槽 N 个」。那不是违规，但也<b>不该让守卫去猜</b> ——
 *     把那一处改成逐个传。本仓目前 210 处调用<b>没有一处</b>是数组展开，
 *     所以不为它做机制。</li>
 * </ul>
 *
 * <p>它也不查<b>顺序</b>（第 2 个实参填进了第 2 个槽，但语义上该填第 3 个）——
 * 那要读懂中文句子，静态扫描做不到。顺序错位靠算术测试与人工读文案兜。
 *
 * @author 走进新时代
 */
public class QlzgErrorCodeArityGuardTest {

    /**
     * {@code ErrorCode XXX = new ErrorCode(} 的声明头
     *
     * <p>🔴 认<b>声明</b>而不是认 {@code ErrorCodeConstants.java} 这个文件名：
     * 号段是 1-042 一整片，将来完全可能拆出第二个常量接口（例如把引擎那一组单拎出来），
     * 而按文件名扫的话，拆出去的那一天这批码就<b>静默退出看守</b> ——
     * 扫描域缩小不会让守卫变红，只会让它变绿。
     */
    private static final Pattern DECLARATION = Pattern.compile(
            "ErrorCode\\s+([A-Z0-9_]+)\\s*=\\s*new\\s+ErrorCode\\s*\\(");

    /**
     * {@code exception(} 的调用点
     *
     * <p>🔴 前置否定<b>只排除标识符字符、不排除点号</b>：
     * 本仓 25 个文件都是 {@code import static …ServiceExceptionUtil.exception;} 之后裸调，
     * 但哪天有人写成 {@code ServiceExceptionUtil.exception(...)}（IDE 自动补全就会这么给），
     * 把 {@code .} 也排除掉的话那一处就<b>静默漏检</b>。
     * 而 {@code assertServiceException(} 这类同后缀的名字被 {@code \w} 挡住了，不受影响。
     */
    private static final Pattern CALL = Pattern.compile("(?<!\\w)exception\\s*\\(");

    /** 一段 Java 源码里的字符串字面量内容（不含两端引号）。模板一律是 {@code "…" + "…"} 拼接，没有文本块 */
    private static final Pattern STRING_LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");

    /**
     * 「第一个实参是<b>变量</b>」的调用点例外清单：键是 {@code 相对路径:实参原文}，
     * 值是那个变量<b>可能取到的每一个</b>错误码名
     *
     * <h3>🔴 为什么要有这个机制，以及为什么它不是「顺手跳过」</h3>
     * 本守卫的边界写在上面那段注释里：它只看<b>静态可判定</b>的调用。
     * 而 {@code QlzgReviewWaiverServiceImpl#assertProcedurallyCompleteAndTrace} 那一处是
     * {@code throw exception(violation)} —— {@code violation} 由
     * {@code QlzgReviewWaiverRecord#proceduralViolation()} 返回，取两个码之一。
     * 扫描认不出它是哪一个，于是「查不到这个码」，而按
     * {@link #everyCallPassesExactlyAsManyArgsAsTheTemplateHasSlots()} 里那条断言，
     * 查不到就<b>必须</b>报出来（「查不到」与「没问题」在结果上都是不报违规，
     * 而前者是守卫瞎了）。
     *
     * <p>把那一处改成两个 {@code if} 各抛一个字面量码当然也能让守卫认出来，
     * 但那是<b>更坏</b>的修法：于是「哪两个码算程序性拒绝」在
     * {@code proceduralViolation()} 与调用点各写了一遍，
     * 而两份漂开的表现是「理由太短却报『请勾选告知』」—— 一句把用户指到
     * 完全另一个控件上的报错，且两处都返回 200。
     *
     * <p>🔴 所以这里改成「让守卫知道那个变量能取到哪些码」，
     * 并且<b>照样把每一个码的槽数与实参个数比一遍</b> ——
     * 那一处传 0 个实参，两个码都是 0 个槽，于是这一处仍然<b>在看守之下</b>：
     * 哪天有人给 {@code REVIEW_WAIVER_REASON_REQUIRED} 的文案补上一个 &#123;&#125;，
     * 这条守卫会红在那一处，正是它该做的。
     *
     * <p>⚠️ 键里带上<b>实参原文</b>（不只是文件名）是为了收窄：
     * 同一个文件里另一处写了别的变量名，仍然按「查不到」报出来。
     * 变量改了名 → 键对不上 → 红，那是<b>要的</b>失败方式
     * （改名的那个人必须回到这里，重新确认那个变量能取到哪些码）。
     *
     * <p>🔴 清单里的每一个键都必须<b>真的被扫到</b>（见
     * {@link #everyCallPassesExactlyAsManyArgsAsTheTemplateHasSlots()} 末尾那条断言）：
     * 调用点被删掉而清单留着的话，清单就在替一处<b>不存在</b>的代码作保 ——
     * 而下一个人会照着它的形状再写一处
     */
    private static final Map<String, List<String>> DYNAMIC_CALL_SITES = Map.of(
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/review/"
                    + "QlzgReviewWaiverServiceImpl.java:violation",
            List.of("REVIEW_WAIVER_REASON_REQUIRED", "REVIEW_WAIVER_ACK_REQUIRED"));

    @Test
    @DisplayName("🔴 每一处 exception(CODE, args…) 的实参个数 == CODE 模板里 {} 的个数")
    void everyCallPassesExactlyAsManyArgsAsTheTemplateHasSlots() {
        List<Path> sources = mainSources(repoRoot().resolve("enlev-module-qlzg"));

        // 🔴 必须【两趟】：模板一律声明在 enums/ErrorCodeConstants.java，
        //    而调用点散在 controller/ engine/ service/ 各处。
        //    Files.walk 的顺序由目录项决定、不保证 enums 先来，
        //    一趟扫下来的话「调用点先于声明被看到」会全数落进 unresolved，
        //    于是同一次运行既报「查不到码」又漏报真正的错位
        Map<String, Integer> slots = new LinkedHashMap<>();
        for (Path file : sources) {
            parseTemplates(relativize(file), stripComments(readText(file)), slots);
        }

        List<String> offenders = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        Set<String> dynamicHits = new HashSet<>();
        int calls = 0;
        for (Path file : sources) {
            String text = stripComments(readText(file));
            calls += countCalls(text);
            offenders.addAll(findArityOffenders(slots, relativize(file), text, unresolved, dynamicHits));
        }

        // 🔴 这两条下限是「不空转」的证明，必须与 offenders 一起断言：
        //    只断言 offenders 为空的话，扫描域变成空集时它照样绿
        assertTrue(slots.size() >= 150,
                "只认出 " + slots.size() + " 个错误码模板（实测应为 168），认法或扫描域失效了 —— "
                        + "模板表一空，每一处调用都会因为「查不到这个码」而被跳过，禁令自动全绿");
        assertTrue(calls >= 200,
                "只认出 " + calls + " 处 exception(...) 调用（实测应为 210），CALL 那个正则少认了写法");
        assertTrue(unresolved.isEmpty(),
                "这些调用点引用的错误码不在本模块的模板表里，守卫无从判定它们的实参个数：\n    "
                        + String.join("\n    ", unresolved)
                        + "\n    改法：若它来自别的模块的常量接口，把那个文件也纳进 parseTemplates；"
                        + "若第一个实参是个变量，把它可能取到的每一个码列进 DYNAMIC_CALL_SITES"
                        + "（那里的注释记着为什么这不是「顺手跳过」）；"
                        + "不要直接放过 —— 放过一处就是那一处从此无人看守");

        // 🔴 例外清单不许有「替一处不存在的代码作保」的键
        assertEquals(DYNAMIC_CALL_SITES.keySet(), dynamicHits,
                "DYNAMIC_CALL_SITES 的键与本次真的扫到的动态调用点对不上。"
                        + "少的那个键意味着调用点被删了或变量被改了名，而清单还留着 —— "
                        + "它在替一处不存在的代码作保，而下一个人会照着它的形状再写一处。"
                        + "多的那个键意味着有一处动态调用没被清单收录，它会出现在上面那条 unresolved 里");

        assertTrue(offenders.isEmpty(),
                "🔴 StrUtil.format 是「按顺序填 {}，多出来的实参直接丢弃、少给的原样留着」，"
                        + "两个方向都不抛异常不写日志，所以这些错误分支的文案是坏的而运行期看不出任何异常：\n    "
                        + String.join("\n    ", offenders)
                        + "\n    改法：模板里补上缺的 {}（并把那半句该说的话写进去），"
                        + "或者去掉多传的实参 —— 取决于那句话本来该不该说。"
                        + " 参见 ErrorCodeConstants 里 CALCULATION_CASE_UNUSABLE 的注释");
    }

    /**
     * 自检：扫描域<b>确实</b>认得出正确的形状
     *
     * <p>🔴 没有这一条，上面那两个数量下限只能证明「表不是空的」，
     * 证明不了「表里的数是对的」—— 比如 {@link #STRING_LITERAL} 哪天被人简化成
     * {@code "([^"]*)"}，含转义引号的模板会被截断，槽数跟着算错，
     * 而数量下限照样过得去。所以这里钉五个<b>已知的</b>模板，
     * 每一个各自看守认法的一个不同侧面：
     * <ul>
     *   <li>{@code CALCULATION_CASE_UNUSABLE} = 3 —— 本次修复的结果，钉住它不许退回去；</li>
     *   <li>{@code CALCULATION_CASE_REQUIRED} = 1 —— 同族的兄弟，两个数必须一起读才对；</li>
     *   <li>{@code PARAM_EFFECTIVE_RANGE_INVALID} = 3 —— 模板跨三行拼接，认不出多行就会少算；</li>
     *   <li>{@code CASE_LOCATION_INVALID} = 1 —— 🔴 它的文案里有 {@code {lng, lat}}，
     *       <b>那不是一个槽</b>。数 {@code &#123;} 而不是数 {@code &#123;&#125;} 的认法会在这里算成 2；</li>
     *   <li>{@code CALCULATION_NOT_EXISTS} = 0 —— 无槽的那 57 条也要在表里，
     *       否则「传了实参但模板没有槽」这一类违规就查不到。</li>
     * </ul>
     */
    @Test
    @DisplayName("自检 —— 模板表认得出五个已知模板的槽数（含 {lng, lat} 那个陷阱）")
    void scanIsNotVacuous() {
        Map<String, Integer> slots = new LinkedHashMap<>();
        for (Path file : mainSources(repoRoot().resolve("enlev-module-qlzg"))) {
            parseTemplates(relativize(file), stripComments(readText(file)), slots);
        }

        assertEquals(Integer.valueOf(3), slots.get("CALCULATION_CASE_UNUSABLE"),
                "本次修复把这条从 2 个槽补成了 3 个槽（方法名 / 条数 / 每条案例的原因）。"
                        + "数出来不是 3，说明认法漂了或者有人把它改回去了 —— "
                        + "改回去的话 MarketComparisonMethod:193 那三个实参会重新错位");
        assertEquals(Integer.valueOf(1), slots.get("CALCULATION_CASE_REQUIRED"),
                "同族的兄弟码，只有「方法名」一个槽");
        assertEquals(Integer.valueOf(3), slots.get("PARAM_EFFECTIVE_RANGE_INVALID"),
                "这条模板跨三行拼接，认不出多行拼接就会少算");
        assertEquals(Integer.valueOf(1), slots.get("CASE_LOCATION_INVALID"),
                "🔴 这条的文案里有「需要 {lng, lat} 两个数值」—— 那【不是】一个槽。"
                        + "数出来是 2 说明认法在数 { 而不是数 {}，"
                        + "而 hutool 只把成对的 {} 当占位符");
        assertEquals(Integer.valueOf(0), slots.get("CALCULATION_NOT_EXISTS"),
                "无槽的码也要在表里（实测 57 条），否则「传了实参但模板没有槽」查不到");
    }

    /**
     * 自检：把当年出事的那段原样喂回去，探测器<b>必须</b>报出来
     *
     * <p>🔴 这条是把「守卫抓得到真 bug」变成一个<b>可执行</b>的事实，
     * 而不是写在注释里的自信。{@link #findArityOffenders} 只要哪天被人「顺手简化」
     * 成不认跨行调用、或不认第一个实参后面还有换行，这条就会红 ——
     * 而它是拿真出过事的那段代码当输入的。
     *
     * <p>同一段代码还要在<b>补了第三个槽之后</b>变成 0 处违规：
     * 只断言「抓得到」而不断言「修好了就不抓」，探测器可能根本是恒红的
     * （例如把每一处调用都报成违规），那样上面那条禁令早就被人删掉了。
     */
    @Test
    @DisplayName("自检 —— 探测器仍然抓得住当初那个 CALCULATION_CASE_UNUSABLE")
    void detectorStillCatchesTheOriginalBug() {
        String before = """
                package p;

                interface Codes {
                    ErrorCode CALCULATION_CASE_UNUSABLE = new ErrorCode(1_042_006_022,
                            "终选的 {} 条可比案例全部无法用于比较法测算：{}。"
                                    + "请回到召回面板换掉这些案例，或改用其他评估方法");
                }

                class Caller {
                    /**
                     * javadoc 里写着 exception(CALCULATION_CASE_UNUSABLE, a, b, c) ——
                     * 这一行在注释里，守卫【不许】把它算成违规。
                     */
                    void go(String methodName, List<String> unusable) {
                        throw exception(CALCULATION_CASE_UNUSABLE, methodName,
                                2, String.join("；", unusable));
                    }
                }
                """;

        // 🔴 夹具也要过一遍 stripComments，走的是与真扫描【同一条】路径：
        //    夹具里那句 javadoc 正是「注释里的调用点不算违规」这条纪律的输入。
        //    不剔注释的话它会和真调用一起被报成两处违规 —— 而这一条自检
        //    当初就是这么写漏的（报出 2 处、期望 1 处）
        Map<String, Integer> slots = new LinkedHashMap<>();
        parseTemplates("snippet", stripComments(before), slots);
        assertEquals(Integer.valueOf(2), slots.get("CALCULATION_CASE_UNUSABLE"),
                "夹具里的模板应当被认成 2 个槽 —— 认不出来的话下面那条断言只是在验证一个空表");

        List<String> unresolved = new ArrayList<>();
        List<String> offenders = findArityOffenders(slots, "snippet", stripComments(before),
                unresolved, new HashSet<>());
        assertTrue(unresolved.isEmpty(), "夹具里的码就在同一份文本里，不该有解析不出来的调用点");
        assertEquals(1, offenders.size(),
                "应当正好报出 1 处违规（javadoc 里那一处不算），实际：" + offenders);
        assertTrue(offenders.get(0).contains("CALCULATION_CASE_UNUSABLE"), offenders.get(0));
        assertTrue(offenders.get(0).contains("实参 3 个") && offenders.get(0).contains("模板 2 个槽"),
                "报错要说出两边的数，否则读的人不知道该往哪边改：" + offenders.get(0));

        String after = before.replace("\"终选的 {} 条可比案例全部无法用于比较法测算：{}。\"",
                "\"方法「{}」终选的 {} 条可比案例全部无法用于测算：{}。\"");
        Map<String, Integer> fixedSlots = new LinkedHashMap<>();
        parseTemplates("snippet", stripComments(after), fixedSlots);
        assertEquals(Integer.valueOf(3), fixedSlots.get("CALCULATION_CASE_UNUSABLE"),
                "上面那个 replace 没生效（模板文本被人改过了），这半条自检就失去了意义");
        assertTrue(findArityOffenders(fixedSlots, "snippet", stripComments(after),
                new ArrayList<>(), new HashSet<>()).isEmpty(),
                "补上第三个槽之后同一处调用就不该再被报 —— 报了就说明探测器恒红");
    }

    // ==================== 模板 ====================

    /**
     * 把一份源码里所有 {@code ErrorCode X = new ErrorCode(code, msg)} 的槽数收进 {@code into}
     *
     * <p>🔴 槽数取的是<b>第二个实参里全部字符串字面量拼起来之后</b> &#123;&#125; 的出现次数，
     * 不是「数 &#123;」—— 见 {@link #scanIsNotVacuous()} 里 {@code CASE_LOCATION_INVALID} 那条。
     *
     * <p>🔴 同名常量在两个文件里各声明一次的话这里会<b>互相覆盖</b>，
     * 而实测本模块 168 个声明的名字两两不同。真出现了重复声明，
     * 那是比槽数错位更严重的问题（Java 会编译失败，或者两个接口各自有一份），
     * 不值得在这里替它兜。
     */
    private static void parseTemplates(String where, String text, Map<String, Integer> into) {
        Matcher m = DECLARATION.matcher(text);
        while (m.find()) {
            int open = text.indexOf('(', m.end() - 1);
            int close = matchingParen(text, open);
            if (close < 0) {
                fail(where + ":" + lineOf(text, m.start()) + " 的 new ErrorCode( 找不到配对的右括号。"
                        + "解析失败必须大声报错 —— 静默跳过会让这个码从此退出看守");
            }
            List<String> args = splitTopLevel(text.substring(open + 1, close - 1));
            if (args.size() < 2) {
                fail(where + ":" + lineOf(text, m.start()) + " 的 new ErrorCode(...) 只有一个实参，"
                        + "认不出模板。本仓的 ErrorCode 一律是 (code, msg) 两参构造");
            }
            StringBuilder msg = new StringBuilder();
            Matcher literal = STRING_LITERAL.matcher(args.get(1));
            while (literal.find()) {
                msg.append(literal.group(1));
            }
            into.put(m.group(1), countSlots(msg.toString()));
        }
    }

    /** 数 &#123;&#125; 的出现次数 —— 数的是<b>成对</b>的那两个字符，不是 {@code &#123;} */
    private static int countSlots(String template) {
        int count = 0;
        int at = template.indexOf("{}");
        while (at >= 0) {
            count++;
            at = template.indexOf("{}", at + 2);
        }
        return count;
    }

    // ==================== 调用点 ====================

    private static int countCalls(String text) {
        int count = 0;
        Matcher m = CALL.matcher(text);
        while (m.find()) {
            count++;
        }
        return count;
    }

    /**
     * 找出实参个数与模板槽数不符的调用点
     *
     * @param slots       模板表（本方法<b>只读</b>它）
     * @param unresolved  出参：引用了表里没有的码、且<b>不在</b> {@link #DYNAMIC_CALL_SITES} 里的调用点。
     *                    🔴 单独收一份而不是直接跳过，是为了让调用方能把它们<b>报出来</b>：
     *                    「查不到这个码」与「这一处没问题」在结果上都是「不报违规」，
     *                    而前者是守卫瞎了
     * @param dynamicHits 出参：本次真的命中了 {@link #DYNAMIC_CALL_SITES} 的键。
     *                    🔴 收它是为了断言「清单里的每一个键都被扫到过」——
     *                    调用点被删掉而清单留着的话，清单就在替一处不存在的代码作保
     */
    private static List<String> findArityOffenders(Map<String, Integer> slots, String where,
                                                   String text, List<String> unresolved,
                                                   Set<String> dynamicHits) {
        List<String> offenders = new ArrayList<>();
        Matcher m = CALL.matcher(text);
        while (m.find()) {
            int open = text.indexOf('(', m.end() - 1);
            int close = matchingParen(text, open);
            if (close < 0) {
                fail(where + ":" + lineOf(text, m.start()) + " 的 exception( 找不到配对的右括号");
            }
            List<String> args = splitTopLevel(text.substring(open + 1, close - 1));
            if (args.isEmpty()) {
                continue; // exception() 不是本仓的写法，也不是 ServiceExceptionUtil 那个方法
            }
            String reference = args.get(0).trim();
            String name = reference.substring(reference.lastIndexOf('.') + 1);
            int actual = args.size() - 1;
            Integer expected = slots.get(name);
            if (expected == null) {
                String key = where + ":" + reference;
                List<String> candidates = DYNAMIC_CALL_SITES.get(key);
                if (candidates == null) {
                    unresolved.add(where + ":" + lineOf(text, m.start()) + "  " + reference);
                    continue;
                }
                // 🔴 例外清单【不是】放行：清单列出了那个变量能取到的每一个码，
                //    每一个都要与实参个数相符。少查一个，那一处就退出看守了
                dynamicHits.add(key);
                int line = lineOf(text, m.start());
                for (String candidate : candidates) {
                    Integer candidateSlots = slots.get(candidate);
                    if (candidateSlots == null) {
                        offenders.add(where + ":" + line + "  例外清单里的 " + candidate
                                + " 不在模板表里 —— 清单已过期，或者那个码被改名 / 删掉了。"
                                + "两处都要改：清单留着就是在替一个不存在的码作保");
                    } else if (candidateSlots != actual) {
                        offenders.add(where + ":" + line + "  " + candidate
                                + "  实参 " + actual + " 个、模板 " + candidateSlots + " 个槽"
                                + "（这一处的错误码是个变量，例外清单列出了它可能取到的每一个码，"
                                + "每一个都必须与实参个数相符）");
                    }
                }
                continue;
            }
            if (actual != expected) {
                offenders.add(where + ":" + lineOf(text, m.start()) + "  " + name
                        + "  实参 " + actual + " 个、模板 " + expected + " 个槽"
                        + (actual > expected
                        ? "  → 多出来的 " + (actual - expected) + " 个实参被 StrUtil.format 直接丢弃"
                        : "  → 文案里会剩下 " + (expected - actual) + " 个字面量 {} 没被填"));
            }
        }
        return offenders;
    }

    // ==================== 词法 ====================

    /**
     * 从 {@code open}（一个 {@code (} 的下标）扫到配对的 {@code )} <b>之后</b>一位，找不到返回 {@code -1}
     *
     * <p>🔴 必须整段跳过字符串字面量：{@code String.join("；", unusable)} 里那个
     * {@code )} 之前还有一个 {@code (}，不跳字面量的话深度会算错 ——
     * 而算错的后果是「少扫了后面几处调用」，也就是<b>变绿</b>。
     */
    private static int matchingParen(String text, int open) {
        int depth = 0;
        int i = open;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                i = endOfLiteral(text, i);
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
            }
            i++;
        }
        return -1;
    }

    /**
     * 一个字面量的<b>排他</b>结束下标（= 结束引号之后的那一位），可直接当 {@code substring} 的 end 用
     *
     * <p>🔴 认得三种形状：普通字符串（含转义）、字符字面量（含 {@code '\''}）、文本块。
     * 少认转义的话，{@code "a\"b"} 会在中间那个引号上提前结束，
     * 于是它后面半份源码被当成代码继续扫 —— 而扫错的方向是<b>多报</b>还是<b>漏报</b>取决于后面有什么，
     * 两者都可能。
     */
    private static int endOfLiteral(String text, int from) {
        char quote = text.charAt(from);
        if (quote == '"' && text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            return end < 0 ? text.length() : end + 3;
        }
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            i++;
            if (c == '\\') {
                i++;
            } else if (c == quote || c == '\n') {
                break;
            }
        }
        return i;
    }

    /**
     * 按<b>顶层</b>逗号切实参表；字符串字面量与嵌套括号里的逗号不切
     *
     * <p>🔴 返回的每一项都 {@code trim()} 过，且<b>空项被丢掉</b>：
     * 跨行调用（{@code exception(CODE, a,\n        b)}）切出来会带一堆换行与缩进，
     * 而尾随逗号会让最后一项是空串 —— 不丢的话实参个数会多数一个，
     * 于是每一处合法的三参调用都被报成违规，守卫立刻被人删掉。
     */
    private static List<String> splitTopLevel(String argsText) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        int i = 0;
        while (i < argsText.length()) {
            char c = argsText.charAt(i);
            if (c == '"' || c == '\'') {
                int end = endOfLiteral(argsText, i);
                current.append(argsText, i, end);
                i = end;
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
            }
            if (c == ',' && depth == 0) {
                addIfNotBlank(parts, current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
            i++;
        }
        addIfNotBlank(parts, current.toString());
        return parts;
    }

    private static void addIfNotBlank(List<String> parts, String part) {
        if (!part.isBlank()) {
            parts.add(part.trim());
        }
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

    // ==================== 文件与文本 ====================

    /** 给定目录（模块或仓库根）下所有 {@code src/main/java} 里的 .java，排除 target */
    private static List<Path> mainSources(Path root) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .filter(p -> !hasSegment(p, "target"))
                    .filter(p -> hasSegment(p, "main"))
                    .filter(p -> hasSegment(p, "java"))
                    .forEach(files::add);
        } catch (IOException e) {
            fail("扫不动 " + root.toAbsolutePath() + "：" + e
                    + "。扫失败必须大声报错 —— 静默返回空列表会让禁令假绿");
        }
        assertTrue(files.size() > 50, "只扫到 " + files.size() + " 个源文件，根目录认错了：" + root);
        return files;
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不出 " + file.toAbsolutePath() + "：" + e
                    + "。读失败必须大声报错，不能静默跳过 —— 跳过就等于那个文件从此无人看守");
        }
    }

    private static boolean hasSegment(Path path, String segment) {
        for (Path part : path) {
            if (part.toString().equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static String relativize(Path file) {
        return repoRoot().relativize(file.toAbsolutePath()).toString().replace('\\', '/');
    }

    /** 从 surefire 的工作目录（模块 basedir）向上找仓库根 */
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
     * <p>与同包 {@code QlzgResourceFieldNameGuardTest} / {@code QlzgUserFacingTextGuardTest}
     * 里那两份逐行一致（三份拷贝是刻意的：守卫之间不该有共享工具类，
     * 否则改一个工具方法会同时让三条禁令的认法漂移，而漂的方向没人验过）。
     *
     * <p>🔴 替成等长空白而不是删掉，是为了<b>行号与列号都仍然对得上</b>：
     * 报错信息里的 {@code 文件:行号} 要能直接点过去。换行原样保留，其余一律替成空格。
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
                int end = endOfLiteral(text, i);
                out.append(text, i, end);
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * 自检：实参切分本身是对的
     *
     * <p>🔴 这一条看守的是「实参个数」这个数的<b>来源</b>。
     * {@link #splitTopLevel} 少切一刀（例如把 {@code String.join("；", unusable)}
     * 里那个字面量内的逗号当成分隔符）就会多数出实参，
     * 于是每一处合法的三参调用都被报成违规 —— 而红得没道理的守卫会被下一个人直接删掉。
     */
    @Test
    @DisplayName("自检 —— 跨行的三参调用切成 3 项、无参调用切成 0 项")
    void fixtureArgumentCountingIsExact() {
        List<String> three = splitTopLevel(
                " methodName,\n            ctx.getCaseSet().size(), String.join(\"；\", unusable)");
        assertEquals(3, three.size(), "跨行的三参调用应当被切成 3 项，实际：" + three);
        assertEquals("methodName", three.get(0), "换行与缩进要被 trim 掉");
        assertEquals("ctx.getCaseSet().size()", three.get(1), "嵌套括号不该影响切分");
        assertEquals("String.join(\"；\", unusable)", three.get(2),
                "🔴 字面量里的逗号【不许】被当成实参分隔符 —— 认错了这一处，"
                        + "本仓一半以上的调用点都会被多数出一个实参");

        assertTrue(splitTopLevel("").isEmpty(),
                "无参调用不该切出一个空项 —— 多出来的那一项会被算成实参");
        assertTrue(splitTopLevel("  \n  ").isEmpty(), "只有空白的实参表同上");
    }

}
