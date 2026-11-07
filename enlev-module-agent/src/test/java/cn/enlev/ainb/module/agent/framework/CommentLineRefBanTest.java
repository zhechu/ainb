package cn.enlev.ainb.module.agent.framework;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 守卫：注释里不得写死「标识符:行号」这种源码位置引用（E4 的强制点）
 *
 * <h3>为什么要改</h3>
 * 注释里钉的行号会随代码增删而漂移，漂了之后比没写还坏 —— 它把读者精准地导向一个
 * <b>已经不是当初那处</b>的位置，还带着「有出处」的可信度。E4 把 {@code enlev-module-agent}
 * 一个模块 src/main 里的 100 处换成了不随增删漂移的锚点（类#成员 / 类注释「节名」那一节），
 * 本类就是把「注释里没有裸行号引用」变成<b>持续成立</b>的强制点，挡住下一个人再写一个。
 *
 * <h3>🔴 为什么口径从「一个模块」扩到「全仓」</h3>
 * 第一版的扫描根是 {@code Paths.get("src","main","java")} —— surefire 的工作目录就是模块根，
 * 于是它<b>只</b>扫了 {@code enlev-module-agent}。剩下 5 个业务模块、{@code enlev-framework}
 * 的全部 starter、{@code enlev-server} 一处都没守（agent 的 src/main 至今 0 命中，
 * 恰好反证了「守住的模块真的干净、没守的模块真的脏」）。
 * 全仓扫描实测还剩 <b>34</b> 处候选：<b>11 处是真违规、23 处是与违规同形状的领域字面量</b>。
 * 那 11 处不是「理论上会漂」，是<b>已经漂了、甚至本来就指错</b>：
 * <ul>
 *   <li>{@code MenuApi} 声称「走 {@code MenuService.createMenu} 才能触发 {@code @CacheEvict}」，
 *       出处却写着 {@code FormDesignServiceImpl.java} 的某段行号 —— 那个位置如今是
 *       {@code tombstoneCode}，而带 {@code @CacheEvict} 的<b>压根是另一个类</b>
 *       （{@code MenuServiceImpl#createMenu}）。读者照出处去核对，会得到「这条纪律查无实据」的错误结论。</li>
 *   <li>{@code NavNodeServiceImpl} 声称「沿用移动端 {@code MenuItem.permissions} 的任一命中语义」。
 *       实读移动端：那个字段自己标着「保留字段，服务端已过滤，前端不再使用」，<b>没有判定逻辑</b>；
 *       真正的任一命中在 {@code useAccess.ts} 的 {@code hasAccessByCodes}。
 *       锚点漂不漂反倒是次要的 —— 它指的是一个不存在的机制。</li>
 *   <li>写着 190 行的 {@code spring.ai.model.rerank} 实为 219 行；写着 126 行的
 *       {@code ResourceMapper} 那个查询实为 122 行；引作 {@code TableMetaReader} 行号区间的那个方法
 *       <b>连名字都不对</b>（真名 {@code getTableList}）。</li>
 *   <li>{@code QlzgTaskDO} 与 {@code QlzgTaskTypeEnum} 写「SSE 重连在<b>本仓</b>是刻意禁用的」，
 *       出处 {@code resumeRoute.ts} —— 那个文件在 <b>Web 仓</b>，不在后端仓。
 *       跨仓引用不写清是哪个仓，等于给了一个在本仓怎么搜都搜不到的符号。</li>
 * </ul>
 *
 * <h3>怎么改（正确写法）</h3>
 * 指向某成员 → 写「类#成员」（{@code AiChatMessageServiceImpl#buildPrompt}）；
 * 指向类级 javadoc 的一段话 → 写「类注释『节名』那一节」；指向配置 → 写「配在 enlev-server 的
 * application.yaml 里 xxx」；指向<b>另一个仓</b>的目标 → 点名是哪个仓
 * （「Web 端 {@code resumeRoute.ts} 的 xxx」「移动端 {@code useAccess.ts} 的 xxx」）。
 * 锚点机械可核对、且不随行数漂移。
 *
 * <h3>🔴 为什么必须用真正的注释状态机，而不是隔壁的行前缀粗判</h3>
 * {@code AgentArchitectureTest#isCommentLine} 用的是「整行以 {@code //}、{@code *}、{@code /*}
 * 开头就跳过」——那是为了<b>忽略</b>注释、只扫代码。本类要的恰恰相反：<b>只扫注释正文</b>。
 * 行前缀粗判会两头错：行尾注释（{@code int x = 1; // Foo:123}）不以注释符开头 → 漏掉；
 * 而字符串里的 {@code "Foo:123"} 又会被误当违规。故这里跑一遍<b>等长</b>字符状态机
 * （{@link #commentView}），产出「只含注释正文、代码/字符串/字符/文本块全抹平、换行原样保留」的视图，
 * 于是行号在两个视图里完全一致，报告里的行号可信（由 {@link #commentViewPreservesLineCount} 钉住）。
 *
 * <h3>🔴 为什么必须收窄形状，而不能「宽正则 + 白名单」（口径扩到全仓后新增的一刀）</h3>
 * 只扫 agent 一个模块时，宽正则 {@code [A-Za-z_][A-Za-z0-9_.#]*:\d+} 够用 —— 那个模块的注释里
 * 恰好没有与违规同形状的领域字面量。全仓就不成立了：{@code SubjectKey} 的
 * {@code USER:1024} / {@code ROLE:5}、{@code TableBinding} 的 {@code N:1}、
 * {@code LocalDateTimeUtils} 的 {@code T00:00}、{@code FormDesignMenuPreviewRespDTO} 的
 * {@code type:2}、{@code RequiredConfigEnvironmentPostProcessor} 的 {@code MYSQL_PASSWORD:123456}
 * —— 23 处长得和违规一模一样，但它们是<b>运行期数据的形状</b>，不是源码位置。
 * 做法是<b>收窄语法</b>（{@link #shapeIsUnambiguous}）而不是建白名单：
 * 只有「带 {@code #} 的成员路径 / 带 {@code .} 或 {@code /} 的路径 / {@code V} 加数字的规则名 /
 * PascalCase 类名 / camelCase 方法名」才判违规，
 * <b>全小写单个词</b>与<b>全大写（含数字下划线）</b>一律放行。
 * 收窄之后全仓 2292 个文件里 <b>11 处命中、0 处误报</b>（逐一人工核对过）。
 * 白名单正是新违规藏身之处，所以这里一个标识符白名单都不建。
 *
 * <p>⚠️ {@code V\d+} 那条<b>必须排在全大写那条之前</b>：{@code V14} 同时匹配
 * {@code ^[A-Z0-9_]+$}，顺序写反就会把工作流校验规则名的引用（本仓真实存在的形状，
 * {@code WorkflowDslValidator} 的规则就叫 V1…V14）静默放行 —— 而「静默放行」正是本守卫要防的失效。
 * {@link #scannerFlagsVersionRuleName} 专门钉这个顺序。
 *
 * <h3>⚠️ 刻意不覆盖 src/test（照 {@code NodeIoContractRuntimeReadScanTest}「不含 src/test」同一取舍）</h3>
 * src/test 的注释里同样有会漂的行号引用：用上面这套收窄规则实测 <b>502</b> 个文件里 <b>39</b> 处命中，
 * 其中 <b>32 处是真违规</b>（绝大多数在 {@code enlev-module-agent} 的测试里，如引
 * {@code WorkflowDslValidator} 的那几处）、<b>6 处是本类自己</b>的举例、
 * <b>1 处</b>是收窄规则挡不住的领域字面量 {@code theId:6}（模拟事件 payload，
 * camelCase 形状与「方法名:行号」在语法上无法区分）。
 * 要把 src/test 也纳进来，得先处置那 1 处（改写成 {@code theId=6} 之类）<b>并且</b>把本类 javadoc
 * 里的举例全挪进字符串字面量 —— 前端那条同源守卫 {@code commentLineRefBan.spec.ts} 就是这么做的
 * （它在 {@code src} 下、也扫 {@code src}，所以被迫自律）。那是独立的一刀，混进本次只会拖长改动；
 * 而混进「宽正则 + 白名单」更坏 —— <b>白名单正是新违规藏身之处</b>。
 *
 * <h3>🔴 域自检 + 变异探针（方案 §4.2）</h3>
 * 文本扫描的共通失效方式是「把要守的东西删掉，禁令就更绿」（判定没了违规自然没了；目录挪走了
 * {@code walkFileTree} 什么都不返回）。所以除了「零违规」这条正向断言，还配了
 * <b>仓库根必须认得出、且认出来的是聚合器而不是本模块</b>（{@link #repoRootIsTheReactorAggregator}）、
 * 文件数下限、{@link #scannerFlagsKnownShapes}（已知形状必须扫得出）与
 * {@link #scannerIgnoresNonRefs}（领域字面量/字符串/文本块/URL 端口/纯数字比值不得误报），
 * 让「静默失效」变成「撞红」。
 *
 * @author 走进新时代
 */
@DisplayName("🔴 注释里禁止写死「标识符:行号」—— 漂了比没写还坏（E4，全仓口径）")
class CommentLineRefBanTest {

    /**
     * 被禁的候选形状：一个标识符样的 token（可含 {@code .} / {@code #} 成员分隔）紧跟 {@code :} 加数字。
     * 首字符必须是字母或下划线，故 {@code 16:9}、{@code 12:30} 这类纯数字比值天然不匹配。
     *
     * <p>⚠️ 命中候选<b>还不等于</b>违规，要再过 {@link #shapeIsUnambiguous} 收窄。
     */
    private static final Pattern LINE_REF = Pattern.compile("([A-Za-z_][A-Za-z0-9_.#]*):(\\d+)");

    /** 带 {@code .} 或 {@code /} 的 token 是路径/文件名，不可能是枚举值或基数比 */
    private static final Pattern PATH_LIKE = Pattern.compile("[./]");

    /** 工作流校验规则名（{@code WorkflowDslValidator} 的 V1…V14）。🔴 必须排在全大写那条之前求值 */
    private static final Pattern VERSION_RULE = Pattern.compile("V\\d+");

    /** 全大写（可含数字与下划线）= 领域编码/基数比，不是源码位置。放行 */
    private static final Pattern ALL_CAPS = Pattern.compile("[A-Z0-9_]+");

    /** PascalCase 类名 */
    private static final Pattern PASCAL_CASE = Pattern.compile("[A-Z][A-Za-z0-9]*");

    /** camelCase 方法名 / 变量名 */
    private static final Pattern CAMEL_CASE = Pattern.compile("[a-z]+[A-Z][A-Za-z0-9]*");

    /**
     * URL 的 authority（{@code scheme://host:port}）不是行号引用；扫之前先从注释视图里抹掉，
     * 免得 {@code http://localhost:8080} 里的 {@code localhost:8080} 变成假警报
     * （假警报的代价是真警报没人看）。
     */
    private static final Pattern URL = Pattern.compile("[A-Za-z][A-Za-z0-9+.\\-]*://\\S*");

    @Test
    @DisplayName("全域 src/main：注释里不得出现「标识符:行号」")
    void noLineRefInComments() throws IOException {
        Path root = repoRoot();
        List<Path> files = mainJavaFiles(root);
        // 🔴 域自检：仓库根认错/模块挪走时 walkFileTree 扫不到东西，禁令会变成永远通过的空测试。
        //    下限 2000 取自今天实测的 2292（6 个业务模块 + framework 全部 starter + server
        //    + sql/dm/flowable-patch 那份达梦补丁源）。别把这条下限删掉了事（删了就等于关掉整条守卫）。
        assertTrue(files.size() >= 2000,
                "只扫到 " + files.size() + " 个 src/main/java 下的 .java（今天实测 2292），少于 2000 "
                        + "⟹ 扫描口径大概率坏了。仓库根认成了 " + root);

        List<String> violations = new ArrayList<>();
        for (Path file : files) {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            String comments = stripUrls(commentView(raw));
            String[] lines = comments.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                Matcher m = LINE_REF.matcher(lines[i]);
                while (m.find()) {
                    if (!shapeIsUnambiguous(m.group(1))) {
                        continue;
                    }
                    violations.add(root.relativize(file).toString().replace('\\', '/')
                            + ":" + (i + 1) + "  「" + m.group(1) + ":" + m.group(2) + "」  "
                            + lines[i].trim());
                }
            }
        }
        assertTrue(violations.isEmpty(),
                """
                注释里不得写死「标识符:行号」这种源码位置引用 —— 行号会随代码增删漂移，
                漂了之后比没写还坏：它把读者精准导向一个已经不是当初那处的位置，还带着「有出处」的可信度。
                （本次全仓扫描实测到的真实后果：MenuApi 那句 @CacheEvict 的出处指的是另一个类；
                NavNodeServiceImpl 那句「任一命中」指的是移动端一个明确标着「不再使用」的字段；
                spring.ai.model.rerank 写着 190 实为 219；ResourceMapper 写着 126 实为 122。）

                正确写法（换成不漂移的锚点）：
                  · 指向某成员      → 类#成员，如 AiChatMessageServiceImpl#buildPrompt
                  · 指向类级 javadoc → 类注释「节名」那一节
                  · 指向配置项      → 配在 enlev-server 的 application.yaml 里 xxx
                  · 指向另一个仓    → 点名是哪个仓，如「Web 端 resumeRoute.ts 的 executionResumeHint」
                  · 描述枚举/编码值  → 用等号，如 type=11（冒号会被本守卫当成行号引用）

                已放行：URL 的 host 加端口、纯数字比值、全小写单个词（leave:1 / column:3 / output_tokens:1）、
                        全大写的领域编码（USER:1024 / N:1 / T00:00 / MYSQL_PASSWORD:123456）。
                仍被拦下说明形状确实是「类名/方法名/文件路径 + 冒号 + 行号」，请按上面改写。

                违规位置：
                """ + String.join("\n", violations));
    }

    // ==================== 仓库根与扫描口径的自检 ====================

    @Test
    @DisplayName("🔴 自检：仓库根必须认得出，且认出来的是 reactor 聚合器而不是本模块")
    void repoRootIsTheReactorAggregator() throws IOException {
        Path root = repoRoot();
        // 本模块根也有 pom.xml，认到它就等于口径没扩出去（正是第一版的失效形态）
        assertTrue(Files.isDirectory(root.resolve("enlev-dependencies")),
                "认出来的根 " + root + " 没有 enlev-dependencies 子目录 ⟹ 不是 reactor 聚合器");
        for (String module : List.of("enlev-module-agent", "enlev-module-ai", "enlev-module-bpm",
                "enlev-module-infra", "enlev-module-qlzg", "enlev-module-system",
                "enlev-framework", "enlev-server")) {
            assertTrue(Files.isDirectory(root.resolve(module)),
                    "仓库根 " + root + " 下缺 " + module + " ⟹ 根认错了，或模块被挪走了");
        }
        // framework 的 starter 是**嵌套**在子目录里的，这一条钉住「嵌套也扫得到」。
        // 第一版按「模块根 + src/main/java」拼路径，恰好把这一整块 363 个文件全漏了。
        long frameworkFiles = mainJavaFiles(root).stream()
                .filter(p -> root.relativize(p).toString().replace('\\', '/').startsWith("enlev-framework/"))
                .count();
        assertTrue(frameworkFiles >= 300,
                "enlev-framework 下只扫到 " + frameworkFiles + " 个 .java（今天实测 363）"
                        + " ⟹ 嵌套子模块被漏掉了");
    }

    // ==================== 变异探针：证明扫描器既不太窄也不太宽 ====================

    @Test
    @DisplayName("🔴 正向自检：行注释 / 块注释 / javadoc / 行尾注释里的「标识符:行号」都必须扫得出")
    void scannerFlagsKnownShapes() {
        assertEquals(List.of("Foo:123"), refsIn("// Foo:123"),
                "行注释里的裸行号引用扫不出来 ⟹ 守卫是假绿");
        assertEquals(List.of("Bar:45"), refsIn("/* 见 Bar:45-67 */"),
                "块注释里的引用扫不出来（区间只认头一段是对的，仍能定位）");
        assertEquals(List.of("Baz.java:12"), refsIn("/** {@code Baz.java:12} 那一处 */"),
                "javadoc 里的引用扫不出来");
        assertEquals(List.of("Qux:10"), refsIn("int x = 1; // Qux:10"),
                "行尾注释里的引用扫不出来 ⟹ 这正是隔壁行前缀粗判会漏的形状");
        assertEquals(List.of("Abc:1", "Bcd:2"), refsIn("// Abc:1 与 Bcd:2"),
                "同一行里多处引用没被全部扫出");
        // 下面 5 条是本次全仓扫描里**真实命中过**的形状，逐条钉住收窄规则没把它们放走
        assertEquals(List.of("MenuApi:18"), refsIn("// 见 MenuApi:18"),
                "PascalCase 类名 + 行号没被扫出 ⟹ 收窄规则收得太狠");
        assertEquals(List.of("application.yaml:190"), refsIn("// 当前配在 application.yaml:190"),
                "带点的配置文件名 + 行号没被扫出");
        assertEquals(List.of("resumeRoute.ts:43"), refsIn("// 见 resumeRoute.ts:43-46"),
                "跨仓文件名 + 行号没被扫出");
        assertEquals(List.of("AiChatMapper#selectFirstByStatus:42"),
                refsIn("// 见 AiChatMapper#selectFirstByStatus:42"),
                "类#成员 + 行号没被扫出（这是「锚点写对了、却还多钉一个行号」的形状，最容易漏）");
        assertEquals(List.of("buildPrompt:343"), refsIn("// 上游 buildPrompt:343 的 TODO"),
                "camelCase 方法名 + 行号没被扫出");
    }

    @Test
    @DisplayName("🔴 正向自检：V14 这类规则名必须排在「全大写放行」之前判，否则会被静默放走")
    void scannerFlagsVersionRuleName() {
        assertEquals(List.of("V14:1425"), refsIn("// V13（:1364）与 V14:1425 都有它"),
                "V 加数字的规则名被「全大写 = 领域编码」那条放走了 ⟹ 两条规则的求值顺序写反了。"
                        + "本仓 WorkflowDslValidator 的规则就叫 V1…V14，这个洞正对着它");
    }

    @Test
    @DisplayName("🔴 反向自检：领域字面量 / 字符串 / 文本块 / URL 端口 / 纯数字比值 / 代码位都不得误报")
    void scannerIgnoresNonRefs() {
        // 下面每一条都是从本仓 src/main 里**真实存在**的注释抄来的，不是假想形状
        assertEquals(List.of(), refsIn("// 形如 USER:1024、ROLE:5、DEPT:12、POST:3、GROUP:88"),
                "SubjectKey 的主体键被当成行号引用 ⟹ 全大写那条排除没生效");
        assertEquals(List.of(), refsIn("// 关系是 N:1，时间戳形如 T00:00 与 T14:30"),
                "基数比 / 时间字面量被误报 ⟹ 全大写（含数字）那条排除没盖住");
        assertEquals(List.of(), refsIn("// 例：type:2 是目录、type:3 是菜单；min:1、max:100000"),
                "枚举值与约束值被误报 ⟹ 全小写单个词必须放行");
        assertEquals(List.of(), refsIn("// output_tokens:1、leave:3、column:3 都是数据形状"),
                "带下划线的全小写 token 被误报");
        assertEquals(List.of(), refsIn("// 例如 MYSQL_PASSWORD:123456 这种 export 写法"),
                "全大写下划线的环境变量名被误报");
        assertEquals(List.of(), refsIn("class C { String s = \"Foo:123\"; }"),
                "普通字符串正文里的 Foo:123 被当成注释引用 ⟹ 太宽（会误伤运行期字面量）");
        assertEquals(List.of(), refsIn("class C { String s = \"\"\"\n        Foo:123\n        \"\"\"; }"),
                "文本块里的内容没被整块识别成字符串 ⟹ 提示词里的示例会变成假违规");
        assertEquals(List.of(), refsIn("// 见 http://localhost:8080/admin 与 https://x.io:443/y"),
                "URL 的 host:port 被当成行号引用 ⟹ 假警报，代价是真警报没人看");
        assertEquals(List.of(), refsIn("// 比例 16:9，时间 12:30，坐标 3:4:5"),
                "纯数字比值被匹配 ⟹ 首字符必须是字母/下划线才守得住这条");
        assertEquals(List.of(), refsIn("int a = flag ? 1 : 2; map.put(\"k:9\", v);"),
                "代码位（三元 / 字符串键）被扫进来 ⟹ 本守卫只认注释视图");
        assertEquals(List.of(), refsIn("// 枚举值 type=11、candidateStrategy=37 用等号写就不触发"),
                "用等号描述的枚举值被误报 ⟹ 这正是当初把冒号写法改成等号写法的原因");
    }

    @Test
    @DisplayName("🔴 自检：注释视图必须与原文件等长且逐行对齐（否则报告里的行号不可信）")
    void commentViewPreservesLineCount() {
        String raw = """
                package p;
                // 行注释 Foo:1
                class C {
                    /* 块注释
                       跨行 Bar:2 */
                    String s = "字符串里的 Baz:3 不算";
                    String t = \"\"\"
                            文本块 Qux:4 也不算
                            \"\"\";
                    int x = 1; // 行尾 Quux:5
                }
                """;
        String view = commentView(raw);
        assertEquals(countNewlines(raw), countNewlines(view),
                "注释视图与原文件换行数不等 ⟹ 报告里的行号会错位，等于给读者又一个假出处");
        assertEquals(raw.length(), view.length(), "视图必须等长（等长才能保证偏移/行号一致）");
        // 顺带确认：该扫出的都扫出了、不该扫出的都没扫出
        assertEquals(List.of("Foo:1", "Bar:2", "Quux:5"), refsIn(raw),
                "合成样例里的注释引用没被完整、且仅被注释位地扫出");
    }

    // ==================== 扫描内核 ====================

    /**
     * 找到仓库根：从 surefire 的工作目录（= 本模块根）逐级向上，
     * 直到某个目录<b>同时</b>含有 {@code pom.xml} 与子目录 {@code enlev-dependencies}。
     *
     * <p>🔴 为什么不写死「往上一层」：本模块根也有 {@code pom.xml}，而「往上几层」这种数法
     * 一旦模块被挪进子目录就静默指错地方 —— 指错的表现是扫到 0 个 {@code .java}，
     * 禁令变成永远通过的空测试。故拿「reactor 聚合器独有的子目录」当锚，找不到就抛，绝不静默。
     */
    private static Path repoRoot() {
        Path start = Paths.get(".").toAbsolutePath().normalize();
        Path dir = start;
        for (int i = 0; i < 8; i++) {
            if (Files.isRegularFile(dir.resolve("pom.xml"))
                    && Files.isDirectory(dir.resolve("enlev-dependencies"))) {
                return dir;
            }
            Path parent = dir.getParent();
            if (parent == null) {
                break;
            }
            dir = parent;
        }
        throw new IllegalStateException("从 " + start + " 往上 8 层没找到「同时含 pom.xml 与 "
                + "enlev-dependencies」的目录 ⟹ 仓库根认不出来，本守卫会变成假绿");
    }

    /**
     * 收集全仓 {@code src/main/java} 下的 {@code .java}。
     *
     * <p>🔴 用 {@code walkFileTree} + {@code SKIP_SUBTREE}，而不是「先列模块再拼 src/main/java」：
     * 后者按固定层数拼路径，会把<b>嵌套</b>的模块漏掉（{@code enlev-framework} 的 15 个 starter、
     * 以及藏在 {@code sql/dm/flowable-patch} 下的达梦补丁源都是这么漏的），
     * 而且每加一个模块都要回来改这个测试。改成按「路径里含 {@code /src/main/java/}」判定，
     * 嵌套多深都扫得到，新增模块自动纳入。
     */
    private static List<Path> mainJavaFiles(Path root) throws IOException {
        List<Path> out = new ArrayList<>();
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), Integer.MAX_VALUE,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                        // target 里有生成源、.git 里有对象、node_modules 与本守卫无关
                        if (name.startsWith(".") || name.equals("target") || name.equals("node_modules")) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        String path = file.toString().replace('\\', '/');
                        if (path.endsWith(".java") && path.contains("/src/main/java/")) {
                            out.add(file);
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        return FileVisitResult.CONTINUE;
                    }
                });
        out.sort(Path::compareTo);
        return out;
    }

    /**
     * 收窄：只有这些形状才判违规 —— 它们不可能是枚举值、基数比、时间字面量或环境变量名。
     *
     * <p>🔴 顺序敏感：{@link #VERSION_RULE} 必须在 {@link #ALL_CAPS} 之前，
     * 因为 {@code V14} 同时匹配两者（由 {@link #scannerFlagsVersionRuleName} 钉住）。
     */
    private static boolean shapeIsUnambiguous(String ident) {
        if (ident.indexOf('#') >= 0) {
            return true;                                    // 类#成员
        }
        if (PATH_LIKE.matcher(ident).find()) {
            return true;                                    // 带点/斜杠的路径或文件名
        }
        if (VERSION_RULE.matcher(ident).matches()) {
            return true;                                    // V14 这类校验规则名
        }
        if (ALL_CAPS.matcher(ident).matches()) {
            return false;                                   // 全大写 = 领域编码/基数比，放行
        }
        if (PASCAL_CASE.matcher(ident).matches()) {
            return true;                                    // PascalCase 类名
        }
        return CAMEL_CASE.matcher(ident).matches();         // camelCase 方法名/变量名
    }

    /** 对一段源码跑「注释视图 → 抹 URL → 匹配 → 收窄」，返回命中的引用文本（供自检用） */
    private static List<String> refsIn(String snippet) {
        List<String> out = new ArrayList<>();
        Matcher m = LINE_REF.matcher(stripUrls(commentView(snippet)));
        while (m.find()) {
            if (shapeIsUnambiguous(m.group(1))) {
                out.add(m.group(1) + ":" + m.group(2));
            }
        }
        return out;
    }

    /** 把注释视图里的 URL 整段抹成等长空格，避免 host:port 变成假警报 */
    private static String stripUrls(String view) {
        Matcher m = URL.matcher(view);
        StringBuilder sb = new StringBuilder(view.length());
        int last = 0;
        while (m.find()) {
            sb.append(view, last, m.start());
            sb.append(" ".repeat(m.end() - m.start()));
            last = m.end();
        }
        sb.append(view, last, view.length());
        return sb.toString();
    }

    /**
     * 产出「只含注释正文」的<b>等长</b>视图：代码、字符串、字符字面量、文本块全抹成空格，
     * 行/块注释正文原样保留，所有换行原样保留 ⟹ 偏移与行号在两个视图里完全一致。
     *
     * <p>状态：0=代码 1=行注释 2=块注释 3=字符串 5=字符字面量（4 留给文本块，它在状态 0 里整块跳过）。
     * 与 {@code NodeIoContractRuntimeReadScanTest#parse} 同一套走法，只是那边保留代码、这边保留注释。
     */
    private static String commentView(String raw) {
        int n = raw.length();
        char[] v = new char[n];
        Arrays.fill(v, ' ');
        int st = 0;
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            char nx = i + 1 < n ? raw.charAt(i + 1) : '\0';
            char nx2 = i + 2 < n ? raw.charAt(i + 2) : '\0';
            switch (st) {
                case 0 -> {
                    if (c == '/' && nx == '/') {
                        st = 1;
                        i += 2;
                    } else if (c == '/' && nx == '*') {
                        st = 2;
                        i += 2;
                    } else if (c == '"' && nx == '"' && nx2 == '"') {
                        int[] sp = textBlockSpan(raw, i);
                        for (int j = sp[0]; j < sp[1]; j++) {
                            if (raw.charAt(j) == '\n') {
                                v[j] = '\n';
                            }
                        }
                        i = sp[1];
                    } else if (c == '"') {
                        st = 3;
                        i++;
                    } else if (c == '\'') {
                        st = 5;
                        i++;
                    } else {
                        if (c == '\n') {
                            v[i] = '\n';
                        }
                        i++;
                    }
                }
                case 1 -> {
                    if (c == '\n') {
                        v[i] = '\n';
                        st = 0;
                    } else {
                        v[i] = c;
                    }
                    i++;
                }
                case 2 -> {
                    if (c == '*' && nx == '/') {
                        st = 0;
                        i += 2;
                    } else {
                        v[i] = c == '\n' ? '\n' : c;
                        i++;
                    }
                }
                case 3 -> {
                    if (c == '\\') {
                        if (i + 1 < n && raw.charAt(i + 1) == '\n') {
                            v[i + 1] = '\n';
                        }
                        i += 2;
                    } else {
                        if (c == '"') {
                            st = 0;
                        }
                        if (c == '\n') {
                            v[i] = '\n';
                        }
                        i++;
                    }
                }
                default -> {              // 5 = 字符字面量
                    if (c == '\\') {
                        i += 2;
                    } else {
                        if (c == '\'') {
                            st = 0;
                        }
                        i++;
                    }
                }
            }
        }
        return new String(v);
    }

    /** 文本块 {@code """ … """} 的 [start,end)；未闭合就吃到文件尾（宁可整块当字符串，也不要漏出假引用） */
    private static int[] textBlockSpan(String raw, int from) {
        int j = from + 3;
        while (j < raw.length()) {
            if (raw.charAt(j) == '\\' && j + 1 < raw.length()) {
                j += 2;
                continue;
            }
            if (raw.charAt(j) == '"' && j + 2 < raw.length()
                    && raw.charAt(j + 1) == '"' && raw.charAt(j + 2) == '"') {
                return new int[]{from, j + 3};
            }
            j++;
        }
        return new int[]{from, raw.length()};
    }

    private static int countNewlines(String s) {
        int c = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                c++;
            }
        }
        return c;
    }

}
