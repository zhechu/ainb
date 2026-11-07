package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import cn.enlev.ainb.module.qlzg.enums.QlzgWorkModeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * D2「M0 = ¥0/份<b>可证明</b>」的结构性守卫 —— §19.3 清单第 <b>1</b> 条 {@code WorkModeM0IT}
 *
 * <h3>🔴 类名为什么不是清单上那个 {@code WorkModeM0IT}</h3>
 * surefire 的默认 includes 是四个形状：{@code *Test.java}、{@code Test*.java}、
 * {@code *Tests.java}、{@code *TestCase.java}（每个都带一层任意深度的目录前缀），
 * 而本仓<b>没有配 failsafe</b>。
 * 🔴 顺带一句：这四个形状<b>不能</b>原样抄进 javadoc ——
 * 目录前缀加上后面的星号会拼出一个注释结束符，整段类注释会在第一行就地终止，
 * 编译器随后报一串「非法字符」，而报错的行号全在注释之后，看不出真正的起因
 * 一个叫 {@code *IT} 的类<b>永远不会被执行</b>：不报错、不跳过、
 * 只是从不出现在任何一份报告里。那比没有这条验收更坏 ——
 * 清单看上去是齐的，而它是空的。所以清单上的 IT 名一律落成 {@code Qlzg*Test}，
 * 原名写进这句 javadoc 的第一行
 *
 * <h3>🔴 为什么它是源码 / pom 守卫，而不是集成测试</h3>
 * 清单原文给的判据是 {@code verifyNoInteractions(aiModelApi)}。那一句在本仓<b>写不出来</b>：
 * {@code enlev-module-qlzg} 的 pom 只依赖 {@code enlev-module-system} 与
 * {@code enlev-module-infra}，{@code src/main} 里 ai / agent 的 import 数是 <b>0</b> ——
 * 没有那个类型，就没有那个 mock。
 * <p>而「连看都看不见」比「看得见但这次没调用」<b>严格得多</b>：
 * 后者是一次运行时的偶然，换一条分支、加一个默认参数就可能翻掉，
 * 且翻掉时<b>不报错</b>（一份 M0 报告的字节完全一样、{@code token_cost} 仍是 0、
 * 测试全绿）；前者是编译期的事实，要违反它必须先把依赖写进 pom，
 * 而那一刻本守卫就红了。D2 的两条判据于是都从「跑一遍看结果」变成「结构上成立」：
 * <ul>
 * <li>判据①（{@code token_cost = 0} 且 {@code mode = M0}）——
 *     {@code token_cost} 全模块只有<b>一个</b>写点，写的是 {@code BigDecimal.ZERO}；</li>
 * <li>判据②（{@code agent_usage_log} 里 {@code biz_id = 该 reportId} 的记录数为 0）——
 *     本模块<b>没有任何一行代码</b>提到那张表、那个 DO 或任何一个模型入口。
 *     写不进去，就不需要去数</li>
 * </ul>
 *
 * <h3>🔴 本守卫<b>有到期日</b>，而到期那天要做的是收窄、不是删除</h3>
 * I9 交付 M2（AI 九步管线）那天，「整个模块看不见 AI」这条<b>必然</b>作废。
 * 作废的方式是把扫描域<b>收窄</b>到 M0 路径（像
 * {@code QlzgComposePathDisciplineGuardTest} 那样逐文件列出），
 * 而不是把守卫删掉：D2 判的从来是「M0 报告不花钱」，不是「这个模块永远不碰 AI」。
 * 把这句话写在这里，是为了让那天改它的人知道自己是在收窄而不是在放水 ——
 * 一个到期就整条删掉的守卫，等于把 M0 那一档从此交给运气
 *
 * <h3>🔴 注释行整行跳过，而这一条在这里是<b>载荷性</b>的，不是习惯</h3>
 * {@code agent_usage_log} 在 qlzg 的出现<b>全部</b>在 javadoc 里
 * （{@code QlzgReportDO} 三处，{@code QlzgTaskDO}、{@code QlzgWorkModeEnum}、
 * {@code QlzgReportComposeService} 各一处），而那几处正是在<b>解释 D2 的判据</b>。
 * 不跳注释的话守卫会红在解释规则的那段文字上 ——
 * 而一个红得没道理的守卫会被下一个人连同规则一起删掉。
 * {@link #everyAgentUsageLogMentionIsInsideAComment()} 钉着「跳过」这个动作本身没有把探测器一起跳空
 *
 * <h3>⚠️ 为什么不做 DB 断言</h3>
 * {@code qlzg_report} 不在 H2 测试库的 {@code create_tables.sql} 里（那份只有 10 张表），
 * 而一次真的 {@code createReport} 还要发号器、项目、标的、模板版本与 section_schema 实例化。
 * 为「这一列的值是 0」搭这套脚手架，得到的是<b>运行时</b>的证据；
 * 本守卫要的是<b>编译期</b>的证据 —— 两者的差别正是上面第二段讲的那件事
 *
 * @author 走进新时代
 */
class QlzgWorkModeM0Test {

    /** 🔴 相对仓库根，正斜杠。走目录而不是逐文件列出，理由见类注释「到期日」那一段 */
    private static final String MODULE_MAIN_JAVA = "enlev-module-qlzg/src/main/java";

    private static final String MODULE_POM = "enlev-module-qlzg/pom.xml";

    /**
     * D2 判据的结构性形式：<b>看得见才可能调用</b>
     *
     * <p>🔴 两条一起判，少一条都会漏：只判 {@code enlev-module-ai} / {@code -agent}
     * 会漏掉直接声明 {@code spring-ai-*} 的写法（那条路能把
     * {@code org.springframework.ai.chat.model.ChatModel} 放进编译期而不经过任何模块依赖），
     * 而只判 {@code spring-ai} 会漏掉走本仓自己模块的那一条
     */
    private static final Pattern AI_OR_AGENT_ARTIFACT = Pattern.compile(
            "<artifactId>\\s*enlev-module-(?:ai|agent)\\s*</artifactId>");

    private static final Pattern MODEL_ARTIFACT = Pattern.compile(
            "<artifactId>[^<]*(?:spring-ai|alibaba-graph)[^<]*</artifactId>");

    private static final Pattern AI_OR_AGENT_IMPORT = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?cn\\.enlev\\.ainb\\.module\\.(?:ai|agent)\\.");

    /**
     * {@code "M0"} 字面量的第二份拷贝
     *
     * <p>🔴 抓的是<b>带字面量的 {@code setMode}</b>，不是 {@code "M0"} 本身：
     * Swagger 的 {@code example = "M0"} 是文档、不进库，把它算进来只会让守卫红在一处无害的地方。
     * 而「任务记的档位」与「报告记的档位」拼写不同这件事，只会由一个<b>写</b>动作造成
     */
    private static final Pattern SET_MODE_LITERAL = Pattern.compile("\\.setMode\\s*\\(\\s*\"");

    private static final Pattern SET_TOKEN_COST = Pattern.compile("setTokenCost\\s*\\(");

    /**
     * D2 判据②：{@code agent_usage_log} 里 {@code biz_id = 该 reportId} 的记录数为 0
     *
     * <p>🔴 四个词一起抓，因为「往那张表写一行」有四条路：直接引 DO、手写表名的 SQL、
     * 走 agent 模块的门面 API、或者自己拿一个 {@code ChatModel} 绕开整套记账。
     * 只抓 {@code AgentUsageLog} 的话后三条全都过得去
     *
     * <p>🔴 而且必须<b>不分大小写</b>：最常见的形状不是类型名而是<b>字段名</b> ——
     * {@code agentUsageLogMapper.insert(...)} 开头是小写，大小写敏感的探测器会整个放过它，
     * 而「探针放过了最可能出现的那一种写法」恰好是自检最难发现的那类假绿
     */
    private static final Pattern AGENT_USAGE_LOG = Pattern.compile(
            "AgentUsageLog|agent_usage_log|AiModelApi|ChatModel", Pattern.CASE_INSENSITIVE);

    /** 全部 {@code src/main} 下的 java 文件。🔴 类初始化期就读完：读不动就让整个类炸，不静默降级成空集 */
    private static final List<Scanned> MAIN_SOURCES = walkMainSources();

    private static final Scanned POM = source(MODULE_POM);

    // ==================== 判据①：token_cost = 0 且 mode = M0 ====================

    @Test
    @DisplayName("D2①：token_cost 全模块只有一个写点，写的是 BigDecimal.ZERO，且在 createReport 里")
    void tokenCostHasExactlyOneWriteSiteAndItIsZero() {
        List<Finding> findings = findings(SET_TOKEN_COST);
        assertEquals(2, findings.size(), () -> report(
                "D2 的判据①是「token_cost = 0 且 mode = M0」，"
                        + "而它要成立的前提是【没有人能在别处把它改成非零】。"
                        + "期望的两处：createReport 里那一次写（BigDecimal.ZERO），"
                        + "以及 QlzgReportRespVO 里那一次【读侧】拷贝（vo.setTokenCost(report.getTokenCost())）",
                findings,
                "M0 报告不花钱这件事必须是【结构上不可能花钱】，不是【这次没记上账】。"
                        + "I9 加 M2 那天要写真实 token 数的话，那个写点必须与 mode 绑在一起："
                        + "写非零值的同时必须把 mode 改成非 M0，"
                        + "否则库会出现「mode=M0 且 token_cost>0」的行 —— "
                        + "而那种行对客户的对账 SQL 来说不是错误，是【M0 也花钱】的证据"));

        Finding write = findings.stream()
                .filter(f -> f.fileName().equals("QlzgReportServiceImpl.java"))
                .findFirst()
                .orElseGet(() -> fail("token_cost 的那个【写】点不在 QlzgReportServiceImpl 里：" + findings));
        assertEquals("createReport", write.method(),
                "写点挪出 createReport 就等于「档位与花费」这两件事不再在同一刻落定 —— "
                        + "而 D2 的判据是按【一份报告】查的，不是按【一次调用】查的");
        assertTrue(write.text().contains("BigDecimal.ZERO"),
                "唯一的写点写的不是 0：" + write.text());

        Finding copy = findings.stream()
                .filter(f -> f.fileName().equals("QlzgReportRespVO.java"))
                .findFirst()
                .orElseGet(() -> fail("token_cost 的读侧拷贝不在 QlzgReportRespVO 里：" + findings));
        assertTrue(copy.text().contains("getTokenCost()"),
                "读侧那一处应当只是把库里的值抄进 VO，不该是第二次计算：" + copy.text());
    }

    @Test
    @DisplayName("D2①：mode 不许写第二份字面量 —— 两列都是 varchar，拼写分岔时数据库不会拦")
    void thereIsNoSecondCopyOfTheModeLiterals() {
        List<Finding> findings = findings(SET_MODE_LITERAL);
        assertTrue(findings.isEmpty(), () -> report(
                "「任务记的档位」与「报告记的档位」拼写不同时，两列都是 varchar、数据库不拦，"
                        + "表现是 D2 验收那条 mode = 'M0' AND token_cost = 0 的 SQL 查不出行 —— "
                        + "而查不出行会被读成「这个机构没有 M0 报告」，不是「档位串写错了」",
                findings,
                "一律写 QlzgWorkModeEnum.M0.getMode()。"
                        + "🔴 也不要为此在 QlzgTaskDO 上补 MODE_M0 常量：常量只是把字面量挪了个地方，"
                        + "而挪了地方就没人再回来看这一份"));
    }

    @Test
    @DisplayName("D2①：客户拿去做对账 SQL 的那个串，字面上就是 \"M0\"")
    void theModeStringTheCustomerAuditsWithIsLiterallyM0() {
        assertEquals("M0", QlzgWorkModeEnum.M0.getMode(),
                "改掉这个串的后果不在代码里：客户的 IT 按 §9.2 的判据跑 "
                        + "mode = 'M0' AND token_cost = 0，一行也查不出来，"
                        + "于是他得出的结论是「这个平台没有零成本档位」—— "
                        + "而系统全程 200 无异常，没有任何一处会告诉他串换了");
    }

    // ==================== 判据②：agent_usage_log 记录数为 0 ====================

    @Test
    @DisplayName("D2②：本模块没有任何一行代码能往 agent_usage_log 写东西")
    void nothingInTheModuleCanWriteTheAgentUsageLog() {
        List<Finding> findings = findings(AGENT_USAGE_LOG);
        assertTrue(findings.isEmpty(), () -> report(
                "D2 的判据②是「agent_usage_log 中 biz_id = 该 reportId 的记录数 = 0」。"
                        + "清单给的兑现方式是一次运行时的 verifyNoInteractions，"
                        + "而【压根没有能写那张表的代码】比它严格：前者是一次偶然，后者是编译期事实",
                findings,
                "M0 路径上不许出现模型调用。要按条件选一段正文，那是话术库的活"
                        + "（qlzg_phrase.trigger_expr，由 QlzgPhraseService 在【插入】那一刻用 aviator 解析），"
                        + "成文只读已经落到 qlzg_report_field 行上的结果"));
    }

    // ==================== 「看不见」：pom 与 import ====================

    @Test
    @DisplayName("🔴 pom 里没有 enlev-module-ai / -agent，也没有任何 spring-ai 构件 —— 看不见就不可能调用")
    void theModuleCannotEvenSeeTheAiOrAgentModules() {
        List<Finding> modules = findings(AI_OR_AGENT_ARTIFACT, POM);
        List<Finding> models = findings(MODEL_ARTIFACT, POM);
        assertTrue(modules.isEmpty() && models.isEmpty(), () -> report(
                "清单第 1 条给的判据是 verifyNoInteractions(aiModelApi)，"
                        + "而那句在本仓【写不出来】—— 没有那个类型就没有那个 mock。"
                        + "本守卫用它的结构性等价物替代：编译期看不见",
                Stream.concat(modules.stream(), models.stream()).toList(),
                "I8/I9 要引入 AI 时，把它加进 pom 的同时必须【收窄本守卫的扫描域】"
                        + "（逐文件列出 M0 路径），而不是把整条断言删掉 —— 见类注释「到期日」那一段"));
    }

    @Test
    @DisplayName("🔴 整个 src/main 没有一个文件 import ai 或 agent —— 扫描域是全模块，不是成文那九个文件")
    void noSourceFileInTheWholeModuleImportsAiOrAgent() {
        List<Finding> findings = findings(AI_OR_AGENT_IMPORT);
        assertTrue(findings.isEmpty(), () -> report(
                "QlzgComposePathDisciplineGuardTest 钉的是【成文路径】那九个文件，本条钉的是【整个模块】。"
                        + "两条都要：D2 的判据是按一份报告查的，"
                        + "所以任何一个 job、controller 或未来的 service 里烧掉的 token 都同样毁掉它",
                findings,
                "M0 是本仓 MVP 的唯一档位。要加 AI 能力，先收窄本守卫的扫描域（见类注释「到期日」），"
                        + "再动 pom"));
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集：pom 真的读到了两个模块依赖，源码树真的扫到了三百多个文件")
    void scanDomainIsNotVacuous() {
        assertTrue(MAIN_SOURCES.size() >= 300,
                "只扫到 " + MAIN_SOURCES.size() + " 个文件 —— 目录被挪走或改名时，"
                        + "四条禁令会在剩下的那几个文件上自动全绿，而那比红更难发现");

        List<String> names = MAIN_SOURCES.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains("QlzgReportServiceImpl.java"),
                "token_cost 唯一那个写点的宿主不在扫描域里，那条断言是假绿");
        assertTrue(names.contains("QlzgReportComposeServiceImpl.java"),
                "成文引擎不在扫描域里");

        assertTrue(findings(Pattern.compile("<artifactId>\\s*enlev-module-system\\s*</artifactId>"),
                POM).size() == 1,
                "pom 里连 enlev-module-system 都没读到 —— 说明读的不是那份 pom，"
                        + "于是「没有 ai / agent 依赖」这条断言毫无意义");
        assertTrue(findings(Pattern.compile("<artifactId>\\s*enlev-module-infra\\s*</artifactId>"),
                POM).size() == 1, "同上：enlev-module-infra 也没读到");
    }

    @Test
    @DisplayName("自检 —— 四个探测器各自仍抓得住它们要抓的东西（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "import cn.enlev.ainb.module.ai.service.model.AiModelService;",
                "import static cn.enlev.ainb.module.agent.framework.tool.ToolRegistry.tool;",
                "        row.setMode(\"M0\");",
                "        row.setMode(QlzgWorkModeEnum.M0.getMode());",
                "        row.setTokenCost(BigDecimal.ZERO);",
                "        agentUsageLogMapper.insert(new AgentUsageLogDO());",
                "        ChatModel chatModel = aiModelApi.getChatModel(id);",
                ""));
        assertEquals(2, count(AI_OR_AGENT_IMPORT, synthetic),
                "普通 import 与 static import 两种形状都要抓到");
        assertEquals(1, count(SET_MODE_LITERAL, synthetic),
                "带字面量的那次要抓到，走枚举 getMode() 的那次不能误报");
        assertEquals(1, count(SET_TOKEN_COST, synthetic));
        assertEquals(2, count(AGENT_USAGE_LOG, synthetic),
                "直接引 DO 与自己拿 ChatModel 两条路都要抓到");

        Scanned pom = new Scanned("pom.xml", "pom.xml", List.of(
                "            <artifactId>enlev-module-ai</artifactId>",
                "            <artifactId> enlev-module-agent </artifactId>",
                "            <artifactId>spring-ai-alibaba-graph-core</artifactId>",
                "            <artifactId>enlev-module-system</artifactId>"));
        assertEquals(2, count(AI_OR_AGENT_ARTIFACT, pom), "标签内侧带空格的写法也要抓到");
        assertEquals(1, count(MODEL_ARTIFACT, pom));
    }

    @Test
    @DisplayName("自检 —— 跳过注释没有把探测器一起跳空：agent_usage_log 的每一处出现都在注释里，而且真的有")
    void everyAgentUsageLogMentionIsInsideAComment() {
        List<String> raw = rawMatches(AGENT_USAGE_LOG);
        assertFalse(raw.isEmpty(),
                "全模块一处都没提到 agent_usage_log —— 那说明探测器根本没在跑"
                        + "（D2 的判据②在 QlzgReportDO 与 QlzgWorkModeEnum 的类注释里都写着，"
                        + "扫不到它们就等于扫错了树）");
        List<String> code = raw.stream().filter(line -> !isComment(line)).toList();
        assertTrue(code.isEmpty(),
                "以下几处不在注释里，与 nothingInTheModuleCanWriteTheAgentUsageLog 的结论矛盾："
                        + code);

        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * {@code agent_usage_log} 里这个 reportId 的记录数为 0。",
                "   // AgentUsageLogDO log = new AgentUsageLogDO();",
                "        aiModelApi.call(prompt); // agent_usage_log 由这一层自己记",
                "        agentUsageLogMapper.insert(log);"));
        assertEquals(2, count(AGENT_USAGE_LOG, synthetic),
                "两行代码都要抓到（其中一行是【行尾注释】的形状 —— 那种形状不在跳过之列，"
                        + "因为违规的正是它前面那半句），两行整行注释不算");
        assertFalse(isComment("        agentUsageLogMapper.insert(log);"),
                "真的代码行不能被当成注释跳掉，否则守卫整个空转");
    }

    // ==================== 机械 ====================

    private record Finding(String where, String fileName, int line, String text, String method) {
    }

    private record Scanned(String where, String fileName, List<String> lines) {
    }

    /** 四空格缩进、以 {@code {} 结尾、带括号 —— 本仓的方法签名一律是这个形状 */
    private static final Pattern METHOD_SIGNATURE = Pattern.compile(
            "^ {4}(?:public|protected|private)\\b.*\\(.*\\{\\s*$");

    private static final Pattern METHOD_NAME = Pattern.compile(
            "^ {4}(?:public|protected|private)\\s+(?:static\\s+|final\\s+|synchronized\\s+)*"
                    + "[\\w.<>,\\[\\]\\s]+?\\s+(\\w+)\\s*\\(");

    private static List<Finding> findings(Pattern pattern) {
        List<Finding> all = new ArrayList<>();
        for (Scanned file : MAIN_SOURCES) {
            all.addAll(findings(pattern, file));
        }
        return all;
    }

    private static List<Finding> findings(Pattern pattern, Scanned file) {
        List<Finding> all = new ArrayList<>();
        String method = "<类体>";
        int no = 0;
        for (String line : file.lines()) {
            no++;
            if (isComment(line)) {
                continue;
            }
            if (METHOD_SIGNATURE.matcher(line).find()) {
                Matcher m = METHOD_NAME.matcher(line);
                method = m.find() ? m.group(1) : line.trim();
            }
            if (pattern.matcher(line).find()) {
                all.add(new Finding(file.where(), file.fileName(), no, line.trim(), method));
            }
        }
        return all;
    }

    private static int count(Pattern pattern, Scanned file) {
        return findings(pattern, file).size();
    }

    /** 与 {@link #findings(Pattern)} 同一套扫描，但<b>不</b>跳注释 —— 只给自检用 */
    private static List<String> rawMatches(Pattern pattern) {
        List<String> all = new ArrayList<>();
        for (Scanned file : MAIN_SOURCES) {
            for (String line : file.lines()) {
                if (pattern.matcher(line).find()) {
                    all.add(line.trim());
                }
            }
        }
        return all;
    }

    /**
     * 🔴 只认<b>整行</b>是注释的那三种形状（{@code *} / {@code //} / {@code /*}），
     * 不解析块注释的起止
     *
     * <p>够用而且不会假绿：本仓的 javadoc 一律每行以 {@code *} 开头，
     * 而 {@code import}、字段声明与方法调用都不在那种行上。
     * 行尾注释（{@code foo(); // bar}）不在跳过之列 —— 那种形状里出现一次同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    private static List<Scanned> walkMainSources() {
        Path root = repoRoot().resolve(MODULE_MAIN_JAVA);
        assertTrue(Files.isDirectory(root),
                "扫不动 " + root.toAbsolutePath() + " —— 目录不在，四条禁令会自动全绿");
        List<Path> paths = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .forEach(paths::add);
        } catch (IOException e) {
            return fail("扫不动 " + root.toAbsolutePath() + "：" + e
                    + "。扫失败必须大声报错 —— 静默返回空列表会让禁令假绿");
        }
        Path repoRoot = repoRoot();
        List<Scanned> files = new ArrayList<>(paths.size());
        for (Path path : paths) {
            String relative = repoRoot.relativize(path).toString().replace('\\', '/');
            files.add(new Scanned(relative, path.getFileName().toString(),
                    List.of(readText(path).split("\n", -1))));
        }
        return files;
    }

    private static Scanned source(String relative) {
        Path file = repoRoot().resolve(relative);
        // 🔴 读不到就大声报错：静默跳过等于那份 pom 从此无人看守，而禁令在它上面自动全绿
        assertTrue(Files.isRegularFile(file),
                "扫描域里的文件不存在：" + file.toAbsolutePath());
        return new Scanned(relative, relative.substring(relative.lastIndexOf('/') + 1),
                List.of(readText(file).split("\n", -1)));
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
     * <p>🔴 这一份是从 {@code QlzgComposePathDisciplineGuardTest} 抄来的第 <b>六</b> 份拷贝。
     * 抄而不是抽公共类，理由与前五份一致：它只被测试用，
     * 而放进 {@code enlev-spring-boot-starter-test} 的 main 源码会进生产 jar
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

    private static String report(String why, List<Finding> findings, String howToFix) {
        StringBuilder sb = new StringBuilder();
        sb.append(why).append('\n');
        for (Finding finding : findings) {
            sb.append("  ").append(finding.where()).append(':').append(finding.line())
                    .append("  ").append(finding.text()).append('\n');
        }
        sb.append("怎么改：").append(howToFix);
        return sb.toString();
    }

}
