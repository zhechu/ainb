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
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 成文路径的<b>源码纪律</b> —— D2「M0 = ¥0/份<b>可证明</b>」与「渲染基准是冻结版本」这两条
 *
 * <h3>为什么这两条要扫源码，而不是靠跑测试</h3>
 * 两者的共同点是<b>今天不改变任何输出</b>：
 * <ul>
 *   <li>注入一个 {@code AiModelService} 而<b>不调用</b>它，M0 报告的字节完全一样、
 *       {@code token_cost} 仍是 0、测试全绿 —— 而从那一刻起
 *       「M0 不花钱」这件事就从<b>结构上成立</b>退化成<b>取决于有没有人调用</b>。
 *       D2 的判据是一句 SQL（{@code mode='M0' AND token_cost=0}），
 *       而 SQL 查不出「代码里有一条能花钱的路径，只是这次没走」；</li>
 *   <li>渲染基准从 {@code report.template_version_id} 换成
 *       {@code template.current_version_id}，在「模板从没发过第二版」的测试数据上
 *       结果<b>逐字节相同</b> —— 而在生产上，模板一发新版，
 *       一份<b>在制</b>报告的版式就被静默重排了：不报错、仍然是一份合法的 Word，
 *       只有把它与上一版并排看才发现段落换了页。</li>
 * </ul>
 *
 * <h3>🔴 扫描域是<b>成文路径</b>那十个文件，不是整个模块</h3>
 * 刻意<b>不含</b> {@code QlzgReportServiceImpl}：它的 {@code createReport}
 * <b>就是要</b>读一次 {@code template.getCurrentVersionId()} ——
 * 那是「把当前版本<b>钉</b>到报告行上」的动作，是本条禁令的<b>正面</b>而不是违反。
 * 把它扫进来，守卫会红在唯一正确的那一处上，
 * 而红得没道理的守卫会被下一个人连同规则一起删掉。
 *
 * <p>🔴 但<b>含</b> {@code QlzgReportTableAssembler}：它是这条路径上<b>唯一读库</b>的文件
 * （标的 / 委托人 / 报告字段 / 因素明细 / 案例 / 案例来源 / 执业档案 / 用户），
 * 三条禁令在它上面比在任何一处都更要紧 —— 一个「顺手在这里调一次 AI 把空格子补上」
 * 的改动，正好会落在 M0 的判据查不到的地方，而 12 张表里 8 张是标签驱动的，
 * 少一张表既不报错也不留痕迹。
 *
 * <h3>🔴 只扫{@code import} 行与<b>代码</b>行，注释整行跳过</h3>
 * {@code QlzgReportComposeService} 的类注释里正写着
 * 「取 {@code qlzg_template.current_version_id} 的话，模板一发新版……」——
 * 那是在<b>解释这条禁令</b>。不跳注释的话守卫会红在解释规则的那段文字上。
 *
 * @author 走进新时代
 */
class QlzgComposePathDisciplineGuardTest {

    /** 成文路径。🔴 相对仓库根；逐文件列出而不是走目录，理由见类注释「扫描域」那一段 */
    private static final List<String> COMPOSE_PATH = List.of(
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportComposeService.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportComposeServiceImpl.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportComposeResult.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportRenderModel.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportValueFormatter.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportTableBuilder.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/report/"
                    + "QlzgReportTableAssembler.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/framework/document/"
                    + "QlzgDocxRenderer.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/framework/document/"
                    + "QlzgReportTableColumns.java",
            // 🔴 脚本 43 的 R55 把这个文件放到了成文路径上（compose 末尾扫一遍渲染产物、
            //    把两个计数写回 qlzg_report）。它【必须】进这份清单：本守卫的自检
            //    （scanDomainStillCoversTheComposePath）说的就是「少一个 = 那个文件从此无人看守，
            //    而三条禁令在它上面自动全绿」。而它恰好是三条禁令里最容易踩第二条的一个 ——
            //    它要按【机构可写】的标记文本（【缺值】/【未映射】）去匹配纸上内容，
            //    「按数据匹配」与「按数据求值」只差一步，而那一步就是从正则换成表达式引擎。
            //    🔴 也正是为了这一步，它【刻意】把标记当参数收（List<String> marks）而不是
            //    自己去 import service.report.QlzgReportRenderModel 读那两个常量：
            //    那会是 framework/document → service 的【第一个】反向依赖，
            //    而一个反向依赖会让「成文路径」这个扫描域从此说不清边界在哪
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/framework/document/"
                    + "QlzgRenderResidueScanner.java",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/framework/document/"
                    + "QlzgTemplateModelKeys.java");

    /**
     * D2 的判据①：M0 报告<b>一个 token 也不许花</b>，而这条要保证的是
     * 「花钱的能力在这条路径上<b>不存在</b>」，不是「这次没花」
     */
    private static final Pattern AI_OR_AGENT_IMPORT = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?cn\\.enlev\\.ainb\\.module\\.(?:ai|agent)\\.");

    /**
     * 🔴 成文路径上<b>不解析任何表达式</b>
     *
     * <p>复核规则的 {@code expr} 是机构可配的数据，本仓为它选的是 aviator 而不是 SpEL
     * （理由写在 AGENTS.md 与 {@code ErrorCodeConstants} 的类注释里）。
     * 而<b>成文</b>连表达式都不该有：M0 的正文来自且仅来自三处 ——
     * {@code qlzg_report_field} 的行、品类 {@code param_schema} 的标签与单位、
     * 模板版本<b>冻结</b>的 {@code field_mapping} 与 docx。
     * 第四处（「按一段表达式现算」）就是第二套取值实现，
     * 而两套实现的差别不会报错，只会让纸上与库里在某一格上不是同一个数
     */
    private static final Pattern EXPRESSION_ENGINE = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?(?:org\\.springframework\\.expression"
                    + "|com\\.googlecode\\.aviator)");

    /**
     * 🔴 渲染基准必须是 {@code report.template_version_id}
     *
     * <p>抓的是<b>读模板当前版本</b>与<b>读模板行本身</b>这两个动作。
     * 后者也在禁列里：成文路径上拿到 {@code templateId} 只有一件事可做 ——
     * 去解析它的当前版本，而那正是本条禁令要防的写法。它出现在成文路径上只有一种解释：
     * 有人觉得「反正报告指的就是当前版本」—— 而那恰好在模板只有一版时成立，
     * 于是测试全绿、代码合进去、半年后模板发了第二版，
     * 所有<b>在制</b>报告的下一次出稿都换了一套版式
     */
    private static final Pattern CURRENT_VERSION_LOOKUP = Pattern.compile(
            "getCurrentVersionId\\s*\\(|getTemplateId\\s*\\(");

    // ==================== 禁令 ====================

    @Test
    @DisplayName("D2：成文路径上不存在任何 AI / Agent 依赖 —— 「M0 不花钱」必须是结构性的，不能取决于有没有人调用")
    void noAiOrAgentDependencyOnTheComposePath() {
        List<Finding> findings = findings(AI_OR_AGENT_IMPORT);
        assertTrue(findings.isEmpty(), () -> report(
                "M0 的判据是一句 SQL（mode='M0' AND token_cost=0），"
                        + "而 SQL 查不出「代码里有一条能花钱的路径，只是这次没走」",
                findings,
                "把那段能力挪到 I8/I9 的 M1/M2 路径上去。"
                        + "🔴 三档不是三个产品：同一批表、同一套 section_schema、"
                        + "同一个 R01–R48 引擎、同一个渲染器，只有 qlzg_report_field.source_type 不同 —— "
                        + "所以「让 AI 填一格」的正确落点是那个字段的写入口，不是成文引擎"));
    }

    @Test
    @DisplayName("成文路径上不解析任何表达式（SpEL 与 aviator 都不许）—— 第四处取值来源就是第二套实现")
    void noExpressionEngineOnTheComposePath() {
        List<Finding> findings = findings(EXPRESSION_ENGINE);
        assertTrue(findings.isEmpty(), () -> report(
                "M0 的正文来自且仅来自三处：qlzg_report_field 的行、"
                        + "param_schema 的标签与单位、模板版本【冻结】的 field_mapping 与 docx",
                findings,
                "要按条件选一段正文，那是话术库的活（qlzg_phrase.trigger_expr，"
                        + "由 QlzgPhraseService 在【插入】那一刻解析），不是成文的活。"
                        + "成文只读已经落到 qlzg_report_field 行上的结果"));
    }

    @Test
    @DisplayName("🔴 渲染基准是 report.template_version_id：成文路径上不许读模板的当前版本")
    void renderBaseIsThePinnedVersion() {
        List<Finding> findings = findings(CURRENT_VERSION_LOOKUP);
        assertTrue(findings.isEmpty(), () -> report(
                "模板一发新版，一份【在制】报告的版式就会被静默重排 —— "
                        + "不报错、仍然是一份合法的 Word，只有并排看才发现段落换了页",
                findings,
                "版本从 report.getTemplateVersionId() 取。"
                        + "🔴 「把当前版本钉到报告行上」那个动作在 QlzgReportServiceImpl#createReport 里，"
                        + "它【不在】本守卫的扫描域内，也不要把它挪进来"));
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且真的读到了内容")
    void scanDomainIsNotVacuous() {
        List<Scanned> files = composePathSources();
        assertEquals(COMPOSE_PATH.size(), files.size(),
                "扫到的文件数与清单不符 —— 少一个就等于那个文件从此无人看守，"
                        + "而三条禁令在它上面自动全绿");

        List<String> names = files.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains("QlzgReportComposeServiceImpl.java"),
                "扫描域里最关键的那一个宿主不在");
        assertTrue(names.contains("QlzgReportTableAssembler.java"),
                "扫描域里唯一读库的那个文件不在 —— 它一挪走，三条禁令就在真正的取值层上假绿");
        assertTrue(files.stream().anyMatch(f -> f.code().contains("getTemplateVersionId()")),
                "QlzgReportComposeServiceImpl 应当正在用 report.getTemplateVersionId() —— "
                        + "读不到它说明扫描域认错了文件，那三条禁令是假绿。"
                        + "🔴 大小写敏感：写成 templateVersionId 会一条都对不上，"
                        + "而那条自检会从此假红 —— 一个恒红的自检会让下一个人把整个守卫删掉");
    }

    @Test
    @DisplayName("自检 —— 三个探测器各自仍抓得住它们要抓的东西（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "import cn.enlev.ainb.module.ai.service.model.AiModelService;",
                "import static cn.enlev.ainb.module.agent.framework.tool.ToolRegistry.tool;",
                "import org.springframework.expression.spel.standard.SpelExpressionParser;",
                "import com.googlecode.aviator.AviatorEvaluator;",
                "        Long v = template.getCurrentVersionId();",
                ""));
        assertEquals(2, count(AI_OR_AGENT_IMPORT, synthetic),
                "普通 import 与 static import 两种形状都要抓到");
        assertEquals(2, count(EXPRESSION_ENGINE, synthetic), "SpEL 与 aviator 都要抓到");
        assertEquals(1, count(CURRENT_VERSION_LOOKUP, synthetic));
    }

    @Test
    @DisplayName("自检 —— 注释行一律跳过：解释禁令的那段文字不该触发禁令")
    void commentsAreSkipped() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * 取 {@code qlzg_template.current_version_id} 的话，模板一发新版就会静默重排",
                " * 🔴 渲染基准是 template.getCurrentVersionId() —— 这句是反面教材",
                "   // import cn.enlev.ainb.module.ai.service.model.AiModelService;",
                "import cn.enlev.ainb.module.qlzg.service.report.QlzgReportRenderModel;"));
        assertEquals(0, count(AI_OR_AGENT_IMPORT, synthetic));
        assertEquals(0, count(CURRENT_VERSION_LOOKUP, synthetic));
        assertFalse(isComment("import cn.enlev.ainb.module.qlzg.service.report.X;"),
                "真的 import 行不能被当成注释跳掉，否则守卫整个空转");
    }

    // ==================== 机械 ====================

    private record Finding(String where, int line, String text) {
    }

    private record Scanned(String where, String fileName, List<String> lines) {
        String code() {
            return String.join("\n", lines);
        }
    }

    private static List<Finding> findings(Pattern pattern) {
        List<Finding> all = new ArrayList<>();
        for (Scanned file : composePathSources()) {
            int no = 0;
            for (String line : file.lines()) {
                no++;
                if (!isComment(line) && pattern.matcher(line).find()) {
                    all.add(new Finding(file.where(), no, line.trim()));
                }
            }
        }
        return all;
    }

    private static int count(Pattern pattern, Scanned file) {
        int n = 0;
        for (String line : file.lines()) {
            if (!isComment(line) && pattern.matcher(line).find()) {
                n++;
            }
        }
        return n;
    }

    /**
     * 🔴 只认<b>整行</b>是注释的那三种形状（{@code *} / {@code //} / {@code /*}），
     * 不解析块注释的起止
     *
     * <p>够用而且不会假绿：本仓的 javadoc 一律每行以 {@code *} 开头，
     * 而 {@code import} 永远在第 0 列。行尾注释（{@code foo(); // bar}）不在跳过之列 ——
     * 那种形状里出现一个 AI 依赖同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    private static List<Scanned> composePathSources() {
        Path root = repoRoot();
        List<Scanned> files = new ArrayList<>(COMPOSE_PATH.size());
        for (String relative : COMPOSE_PATH) {
            Path file = root.resolve(relative);
            // 🔴 读不到就大声报错：静默跳过等于那个文件从此无人看守，
            //    而三条禁令在它上面自动全绿 —— 那比红更难发现
            assertTrue(Files.isRegularFile(file),
                    "成文路径上的文件不存在：" + file.toAbsolutePath()
                            + "。改名或挪走时必须同步改 COMPOSE_PATH");
            files.add(new Scanned(relative, relative.substring(relative.lastIndexOf('/') + 1),
                    List.of(readText(file).split("\n", -1))));
        }
        return files;
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不出 " + file.toAbsolutePath() + "：" + e);
        }
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 这一份是从 {@code QlzgCalcPathDisciplineGuardTest} 抄来的第 <b>五</b> 份拷贝。
     * 抄而不是抽公共类，理由与前四份一致：它只被测试用，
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
        sb.append(why).append("\n");
        for (Finding finding : findings) {
            sb.append("  ").append(finding.where()).append(':').append(finding.line())
                    .append("  ").append(finding.text()).append('\n');
        }
        sb.append("怎么改：").append(howToFix);
        return sb.toString();
    }

}
