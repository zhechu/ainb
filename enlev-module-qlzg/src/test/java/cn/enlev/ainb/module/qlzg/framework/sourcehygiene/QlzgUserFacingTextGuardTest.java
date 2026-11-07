package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 启凌智估的一条文案纪律：<b>到达用户的字符串里，不许出现源码标记</b>（{@code 🔴} / {@code <b>}）
 *
 * <h3>🔴 为什么这两个记号出现在用户文案里是一个缺陷，而不是风格问题</h3>
 * 它们是写给<b>下一个改这段代码的人</b>的：{@code 🔴} 标「这里有坑」，
 * {@code <b>} 在 javadoc 与 Swagger 描述里加粗。而 {@code ErrorCode} 的 {@code msg}、
 * {@code invalidParamException(...)} 的那句话、导入列的 {@code note}、
 * 写进 {@code qlzg_task.error_msg} 的失败原因 —— 这些字符串的读者是<b>评估师</b>。
 *
 * <p>它们最终落在三种渲染器上，<b>三种都不会解释这两个记号</b>：
 * <ol>
 *   <li>前端的通知：{@code service.ts} 里业务错误码走
 *       {@code ElNotification.error({ title: msg })}，<b>没有</b> {@code dangerouslyUseHTMLString}，
 *       所以 {@code <b>} 原样显示成尖括号；</li>
 *   <li>Excel 单元格批注与「填写说明」页：那是纯文本，
 *       {@code <b>} 会跟着模板一起发到用户手上；</li>
 *   <li>导入预检的行级明细（{@code issues[].message}）：前端把它渲染成
 *       错误报告，同样是纯文本。</li>
 * </ol>
 *
 * <h3>🔴 更强的理由：这两个记号一旦进了用户文案，就等于把「文案是 HTML」写进契约</h3>
 * 而 {@code ErrorCode} 的 {@code {}} 占位符填的是<b>用户输入</b>
 * （{@code CASE_IMPORT_CASE_KIND_UNKNOWN} 填的就是用户自己敲的那个案例库类型）。
 * 契约若是 HTML，前端就得改用 {@code v-html} / {@code dangerouslyUseHTMLString} 渲染 ——
 * 那么一个把自己案例库类型填成 {@code <img src=x onerror=...>} 的用户，
 * 就能在<b>自己的</b>浏览器里执行脚本；更糟的是这类文案会被写进
 * {@code qlzg_task.error_msg} 落库，再由<b>另一个人</b>（复核者、管理员）轮询出来渲染，
 * 于是它从自伤变成存储型 XSS。
 * 所以契约必须是<b>纯文本</b>，而纯文本里 {@code <b>} 没有意义。
 *
 * <h3>🔴 2026-10-31 实测：这条纪律此前是破的，破了 35 处</h3>
 * 集中在 I2-b（{@code QlzgCaseServiceImpl} 的 5 处内联异常文案、
 * {@code ErrorCodeConstants} 的 2 处）与 I2-d（导入相关的 28 处：错误码 12、列 note 12、
 * 解析器行级明细 3、第一屏告知 1）。两处都<b>没有任何迹象</b>：
 * 后端 200、前端正常弹通知，只是通知里印着 {@code <b>无法逐条附证据</b>}。
 *
 * <h3>🔴 为什么扫源码而不是反射读 {@code ErrorCode}</h3>
 * 反射只能读到 {@code ErrorCodeConstants} 里那些常量，
 * 而用户文案还有三条通道它够不着：{@code invalidParamException("字面量", args)}、
 * {@code CellError.warning(...)} 的行级明细、以及 {@code IMPORT_NOTICE} 这类私有常量。
 * 四条通道分两处守就是漂移的开始。
 *
 * <p>⚠️ 反过来，扫源码必须<b>精确排除</b>三类合法使用 {@code <b>} 的地方，
 * 否则守卫会红得没道理，而下一个人会「修」成把它删掉（见
 * {@link QlzgResourceFieldNameGuardTest} 类注释里同一条警告）：
 * <ul>
 *   <li><b>注释</b>（javadoc / 行注释）—— {@code 🔴} 与 {@code <b>} 的正当归宿；</li>
 *   <li><b>注解参数</b>（{@code @Schema(description = "...<b>...")}、{@code @Operation}）——
 *       Swagger UI 按 markdown 渲染描述，那里的 {@code <b>} 是<b>有效</b>的，
 *       而且读者是开发者不是评估师；</li>
 *   <li><b>日志</b>（{@code log.error("...")}）—— 读者是排障的人。</li>
 * </ul>
 * 前两类靠 {@link #stripComments} 与注解参数括号配平剔除，第三类靠 {@code log.} 调用识别。
 *
 * <p>⚠️ 还有第四类，但它按<b>文件</b>排除而不是按形状排除，见
 * {@link #OPERATOR_FACING_SOURCES}：启动期断言的消息是抛给<b>部署它的人</b>的，
 * 断言一失败应用就不启动，所以那段文字永远到不了评估师眼前。
 *
 * <h3>🔴 扫源码的守卫必须自带「不空转」与「抓得到」两条自检</h3>
 * 见 {@link #scanIsNotVacuous()} 与 {@link #detectorStillDistinguishesTheFourChannels()}。
 * 少了它们，一个写错的排除规则会让扫描域悄悄变成空集，而空集是<b>全绿</b>的。
 *
 * @author 走进新时代
 */
public class QlzgUserFacingTextGuardTest {

    /** 源码标记。🔴 与 {@link #MARKER_NAMES} 一一对应，加一个要同时加两处 */
    private static final List<String> MARKERS = List.of("🔴", "<b>", "</b>");

    private static final List<String> MARKER_NAMES = List.of("🔴（红圈）", "<b>", "</b>");

    /**
     * 消息读者<b>不是</b>评估师的源文件，按文件名排除
     *
     * <p>🔴 {@code QlzgStartupAssertion} 的那段失败消息是<b>启动期</b>抛出来的：
     * 断言一失败应用就不启动，读它的人正在看一个起不来的进程的输出，
     * 与「通知」/「Excel 批注」/「导入明细」这三种渲染器一个都不沾。
     * 终端里那个红圈照常渲染，那里也没有 {@code <b>}，所以它不是本守卫要治的缺陷。
     *
     * <p>⚠️ 刻意按<b>整个文件</b>排除，而不是去认「抛在启动期的异常」这个形状：
     * 认形状要判断调用栈，扫源码做不到；而这份清单每加一项都是一次
     * <b>看得见的</b>决定（diff 里就一行），比一个巧妙的形状认法更容易被审查。
     * 加进来的前提是「这个类里的所有字符串都不会到达评估师」，
     * 而不是「这个类里有一处不该报」。
     */
    private static final List<String> OPERATOR_FACING_SOURCES = List.of(
            "QlzgStartupAssertion.java");

    @Test
    @DisplayName("🔴 qlzg 的用户文案里没有源码标记（🔴 / <b>）——它们会原样印在通知与 Excel 批注上")
    void userFacingLiteralsCarryNoSourceCodeMarkers() {
        List<String> offenders = new ArrayList<>();
        for (Path file : mainSources(qlzgModule())) {
            if (OPERATOR_FACING_SOURCES.contains(file.getFileName().toString())) {
                continue;
            }
            offenders.addAll(scan(relativize(file), readText(file)));
        }
        assertTrue(offenders.isEmpty(),
                "这些字符串会【原样】显示给评估师，而三种渲染器（ElNotification 的 title、"
                        + "Excel 单元格批注、导入明细）都不解释 HTML，也不认识那个红圈：\n    "
                        + String.join("\n    ", offenders)
                        + "\n    改法：把记号从字符串里删掉。要强调就用「」（本仓用户文案一律这么强调）。"
                        + "\n    记号本身该留在【注释】与 @Schema 描述里——那两处的读者是开发者，"
                        + "而且 Swagger 会把它渲染成粗体。"
                        + "\n    ⚠️ 不要改成让前端 v-html 渲染：ErrorCode 的 {} 填的是用户输入，"
                        + "那会把它变成 XSS（完整的推理见本测试的类注释）");
    }

    /**
     * 自检一：扫描域<b>不是</b>空集
     *
     * <p>🔴 没有这一条，上面那个 {@code offenders.isEmpty()} 在「一个文件都没扫到」时同样通过。
     * 而 {@link #mainSources} 认根目录的方式（向上找带 {@code enlev-module-*} 的 pom）
     * 一旦被改坏，结果就是静默全绿。
     */
    @Test
    @DisplayName("自检 —— 扫描域不是空集（认得出 qlzg 的源文件与其中的字符串字面量）")
    void scanIsNotVacuous() {
        List<Path> files = mainSources(qlzgModule());
        assertTrue(files.size() > 100,
                "只扫到 " + files.size() + " 个源文件，qlzg 模块根认错了");

        int[] literals = new int[1];
        for (Path file : files) {
            eachUserFacingLiteral(readText(file), (offset, literal, line) -> literals[0]++);
        }
        // 🔴 下限取 500 而不是「大于 0」：ErrorCodeConstants 一个文件就有几百条 msg，
        //    掉到几十说明排除规则写宽了（把用户文案也当注解参数剔掉了）——
        //    那种失效方向是【假绿】，比红更难发现
        assertTrue(literals[0] > 500,
                "只认出 " + literals[0] + " 处用户文案字面量，认法失效了 —— "
                        + "数量太少说明排除规则把该看的也排掉了，守卫会假绿");
    }

    /**
     * 自检二：四条通道<b>分别</b>判对
     *
     * <p>🔴 这条是把「排除规则没写反」变成一个可执行的事实。
     * 最容易写反的方向是<b>把注解参数也算成违规</b>：那会让守卫在本仓现有的
     * 几百条 {@code @Schema(description = "...<b>...")} 上天天红，
     * 于是下一个人直接把整个测试删掉 —— 规则和它的理由一起消失。
     * 反过来（把用户文案当注解放过）则由 {@link #scanIsNotVacuous()} 的数量下限兜住。
     */
    @Test
    @DisplayName("自检 —— 用户文案要报、注释 / @Schema / 日志三处不许报")
    void detectorStillDistinguishesTheFourChannels() {
        String snippet = """
                package cn.enlev.ainb.module.qlzg.service.demo;

                /**
                 * 🔴 注释里的红圈是<b>正当</b>用法，守卫不许报它。
                 */
                @Schema(description = "🔴 Swagger 描述里的 <b>粗体</b> 也是正当的，"
                        + "它跨行拼接，所以排除必须按【括号配平】而不是按行")
                public class DemoServiceImpl {

                    // 🔴 行注释里的也不许报
                    private static final String NOTICE = "这一段会印在第一屏：🔴 不许出现";

                    void demo(String userInput) {
                        log.error("[demo][🔴 日志里的红圈是给排障的人看的，不许报] {}", userInput);
                        throw invalidParamException("这一句会给用户看：<b>不许出现</b>");
                    }
                }
                """;
        List<String> found = scan("snippet", snippet);

        assertEquals(2, found.size(),
                "应当只报【私有常量】与【异常文案】两处，实际报出：\n    " + String.join("\n    ", found)
                        + "\n    多报 = 排除规则失效（守卫会天天红，然后被人删掉）；"
                        + "少报 = 认法失效（守卫假绿）");
        assertTrue(found.get(0).contains("NOTICE") || found.get(0).contains("这一段会印在第一屏"),
                "第一处应当是那个私有常量：" + found.get(0));
        assertTrue(found.get(1).contains("这一句会给用户看"),
                "第二处应当是那句异常文案：" + found.get(1));
    }

    // ==================== 扫描 ====================

    /**
     * 扫一份源码，返回违规处的 {@code 文件:行号 + 那一行} 描述
     *
     * <p>🔴 认法是<b>逐字符走一遍</b>，不是按行正则：
     * 按行正则分不清 {@code @Schema(description = "...")} 的<b>续行</b>
     * （{@code + "...<b>..."}）与一条普通语句的续行 —— 两者长得一模一样，
     * 差别只在几十行之外那个 {@code @Schema(} 有没有闭合。
     * 本模块现有的 {@code @Schema} 描述几乎全是多行拼接的，所以按行认必然误报。
     */
    private static List<String> scan(String where, String rawText) {
        List<String> offenders = new ArrayList<>();
        eachUserFacingLiteral(rawText, (offset, literal, line) -> {
            String marker = firstMarker(literal);
            if (marker != null) {
                offenders.add(where + ":" + line + "  含 " + marker + "\n        " + truncate(literal));
            }
        });
        return offenders;
    }

    /**
     * 走访一份源码里<b>会到达用户</b>的每一个字符串字面量
     *
     * <p>🔴 {@link #scan} 与 {@link #scanIsNotVacuous()} 共用这一个走访器 ——
     * 各写一份的话，两份的排除规则一定会漂，而漂的方向是「计数那份比判定那份宽」，
     * 于是数量下限照样过、判定却已经不再看守同一批字面量：守卫假绿，且自检看不出来。
     */
    private static void eachUserFacingLiteral(String rawText, LiteralVisitor visitor) {
        String text = stripComments(rawText);
        int i = 0;
        // 注解参数与日志调用的括号深度。> 0 表示当前正处在其中，字面量一律放过
        int annotationDepth = 0;
        int logDepth = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '(') {
                if (annotationDepth > 0) {
                    annotationDepth++;
                } else if (logDepth > 0) {
                    logDepth++;
                }
                i++;
            } else if (c == ')') {
                if (annotationDepth > 0) {
                    annotationDepth--;
                } else if (logDepth > 0) {
                    logDepth--;
                }
                i++;
            } else if (c == '@' && isIdentifierStart(charAt(text, i + 1))) {
                // 注解名之后的第一个 '(' 才是参数表；@Override 这种没参数的，
                // 跳到方法签名那个 '(' 时会把它当成普通括号（两个深度都是 0）—— 正确
                int afterName = skipIdentifier(text, i + 1);
                int paren = skipSpaces(text, afterName);
                if (charAt(text, paren) == '(' && annotationDepth == 0 && logDepth == 0) {
                    annotationDepth = 1;
                    i = paren + 1;
                } else {
                    i = afterName;
                }
            } else if (isLogCallStart(text, i)) {
                int paren = skipToParen(text, i);
                if (paren > 0 && annotationDepth == 0 && logDepth == 0) {
                    logDepth = 1;
                    i = paren + 1;
                } else {
                    i++;
                }
            } else if (c == '"') {
                int end = endOfLiteral(text, i);
                if (annotationDepth == 0 && logDepth == 0) {
                    visitor.visit(i, text.substring(i, Math.min(end, text.length())), lineOf(text, i));
                }
                i = end;
            } else {
                i++;
            }
        }
    }

    private interface LiteralVisitor {
        void visit(int offset, String literal, int line);
    }

    private static String firstMarker(String literal) {
        for (int k = 0; k < MARKERS.size(); k++) {
            if (literal.contains(MARKERS.get(k))) {
                return MARKER_NAMES.get(k);
            }
        }
        return null;
    }

    /**
     * 这个位置是不是 {@code log.xxx(} / {@code LOGGER.xxx(} 的开头
     *
     * <p>⚠️ 前一个字符必须<b>不是</b>标识符字符：否则 {@code catalog.info(} 这种
     * （本仓没有，但哪天会有）会被认成日志调用，于是它参数里的用户文案被放过。
     */
    private static boolean isLogCallStart(String text, int i) {
        if (i > 0 && isIdentifierPart(charAt(text, i - 1))) {
            return false;
        }
        if (!matchesWord(text, i, "log") && !matchesWord(text, i, "LOGGER")) {
            return false;
        }
        int dot = skipSpaces(text, i + (matchesWord(text, i, "LOGGER") ? "LOGGER".length() : 3));
        if (charAt(text, dot) != '.') {
            return false;
        }
        int method = skipSpaces(text, dot + 1);
        if (!isIdentifierStart(charAt(text, method))) {
            return false;
        }
        return charAt(text, skipSpaces(text, skipIdentifier(text, method))) == '(';
    }

    private static boolean matchesWord(String text, int i, String word) {
        if (!text.startsWith(word, i)) {
            return false;
        }
        return !isIdentifierPart(charAt(text, i + word.length()));
    }

    private static int skipToParen(String text, int from) {
        int i = from;
        while (i < text.length() && text.charAt(i) != '(') {
            // 🔴 只在「标识符 + 空白 + 点」这个形状里往前走。撞到别的字符就说明
            //    这不是一个方法调用，返回 -1 让调用方按普通字符处理
            char c = text.charAt(i);
            if (!isIdentifierPart(c) && !Character.isWhitespace(c) && c != '.') {
                return -1;
            }
            i++;
        }
        return i < text.length() ? i : -1;
    }

    private static char charAt(String text, int i) {
        return i >= 0 && i < text.length() ? text.charAt(i) : '\0';
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '$';
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static int skipIdentifier(String text, int from) {
        int i = from;
        while (i < text.length() && isIdentifierPart(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int skipSpaces(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    /**
     * 一个字面量的结束位置（不含结束引号之后的内容），从 {@code from} 处的引号算起
     *
     * <p>🔴 认得文本块（{@code """}）与转义（{@code \"}）。
     * 不认转义的话 {@code "他说：\"不行\""} 会在第一个 {@code \"} 处提前结束，
     * 于是后半截被当成<b>代码</b>扫 —— 而代码里的 {@code <b>} 是不存在的，
     * 所以失效方向是<b>漏报</b>，静默。
     */
    private static int endOfLiteral(String text, int from) {
        if (text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            return end < 0 ? text.length() : end + 3;
        }
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '"' || c == '\n') {
                return i + 1;
            }
            i++;
        }
        return text.length();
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

    private static String truncate(String literal) {
        String oneLine = literal.replace("\n", " ").replace("\r", " ");
        return oneLine.length() <= 120 ? oneLine : oneLine.substring(0, 120) + "…";
    }

    // ==================== 文件与文本 ====================

    /** 给定目录下所有 {@code src/main/java} 里的 .java，排除 target */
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

    private static Path qlzgModule() {
        return repoRoot().resolve("enlev-module-qlzg");
    }

    private static String relativize(Path file) {
        return repoRoot().relativize(file.toAbsolutePath()).toString().replace('\\', '/');
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>与 {@code QlzgResourceFieldNameGuardTest} 里那一份逐字一致
     * （两份拷贝是刻意的：为一个工具方法建公共测试构件不值得）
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
     * <p>与 {@code QlzgResourceFieldNameGuardTest} 里那一份逐字一致。
     * 🔴 替成等长空白而不是删掉，是为了<b>行号仍然对得上</b>：
     * 报错信息里的 {@code 文件:行号} 要能直接点过去。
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

    /**
     * 原样抄一个字符串 / 字符字面量（含两端引号），返回抄完之后的位置
     *
     * <p>🔴 必须整段跳过：{@code "http://x"} 里的 {@code //} 不是行注释的开始。
     * 不跳的话，一个 URL 就能把它后面半份文件全当成注释剔掉 ——
     * 而剔掉之后守卫只会<b>变绿</b>，没人会发现。
     */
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

}
