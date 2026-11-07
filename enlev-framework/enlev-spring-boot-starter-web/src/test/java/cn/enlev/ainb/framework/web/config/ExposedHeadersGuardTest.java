package cn.enlev.ainb.framework.web.config;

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
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 守卫：后端设过的每一个<b>自定义响应头</b>，都必须出现在
 * {@link EnlevWebAutoConfiguration#EXPOSED_HEADERS} 里（全仓口径）
 *
 * <h3>为什么要守这一条</h3>
 * Web 端与后端<b>不同源</b>（前端直连 {@code VITE_BASE_URL}，vite 的 proxy 整段是注释掉的），
 * 所以每一次请求都过 CORS。而 CORS 只把 Fetch 标准里那 7 个「安全」响应头交给 JS，
 * 其余一律<b>隐藏</b> —— 不是报错，是 {@code response.headers.get('X-…')} 恒为 {@code null}，
 * 后端日志里一切正常、{@code curl -i} 也看得见那个头。
 *
 * <p>本仓已经栽过一次：三处导出设的 {@code X-Export-Truncated} / {@code X-Export-Max-Rows} /
 * {@code X-Export-Total} 一个也读不到，前端 {@code truncated} 恒为 {@code false}，
 * 「只导出了前 20000 条」那句警告<b>从来没有在浏览器里出现过</b>，
 * 用户拿到少半截的台账，而界面说「导出成功」。
 *
 * <h3>🔴 为什么这是一条<b>扫描</b>守卫，而不是「加头的人自己记得改名单」</h3>
 * 这个失效<b>没有任何症状</b>：不抛异常、不打日志、HTTP 200、{@code curl} 看得见。
 * 唯一能发现它的人是「在浏览器里发现某个值恒为 undefined」的前端同学，
 * 而那时他会先怀疑自己拼错了头名 —— 名单在后端一个自动配置类里，跨仓、跨模块，
 * 从前端的位置怎么搜都搜不到。「记得改另一处」这种纪律在这里等于没有纪律，
 * 所以把它变成一条会撞红的断言。
 *
 * <h3>🔴 判据里<b>刻意不建</b>「已知可以不放行」的白名单</h3>
 * 唯一的放行口径是 Fetch 标准自己那 7 个安全响应头名（{@link #CORS_SAFELISTED}）
 * 与 {@code Access-Control-*} 这一族 CORS 控制头。白名单正是新违规藏身之处
 * （与 {@code CommentLineRefBanTest} 同一取舍）：一旦允许「这个头没人读所以不用列」，
 * 下一个人就会照抄这个理由，而「没人读」在<b>加读它的前端代码之前</b>永远是成立的。
 * 代价是 {@code Accept-Ranges} 这类今天没有前端读的头也要列进去 ——
 * 而列进去本身没有代价（多一个暴露头不影响任何行为），比维护例外清单便宜得多。
 *
 * <h3>⚠️ 已知的两处扫描盲区（都不是漏洞，但下一个人要知道）</h3>
 * <ul>
 *   <li><b>头名来自常量/配置而非字面量</b>：{@code ApiEncryptResponseWrapper} 设的
 *       {@code X-Api-Encrypt} 来自 {@code ApiEncryptProperties#getHeader()}。
 *       它<b>不需要</b>进本名单 —— 那个 wrapper 自己 {@code addHeader} 了一行
 *       {@code Access-Control-Expose-Headers}，而 CORS Filter 的 order 是
 *       {@code Integer.MIN_VALUE}（最外层）、在链<b>之前</b>就把名单写好了，
 *       两行同名头浏览器按逗号合并、两个都生效。反过来（wrapper 用 {@code set}）才会互相覆盖。</li>
 *   <li><b>不走 {@code HttpServletResponse} 的写法</b>：{@code ServletServerHttpResponse} /
 *       {@code ResponseEntity.header(...)} 这类本扫描不认。今天 src/main 里没有这种写法，
 *       哪天有人用了，这条守卫会漏 —— 用之前先想清楚它是不是自定义头。</li>
 * </ul>
 *
 * <h3>🔴 域自检 + 变异探针</h3>
 * 文本扫描的共通失效方式是「扫不到东西，禁令就更绿」：仓库根认错、目录挪走、
 * 正则收窄过头，都会让下面那条 {@code assertTrue(missing.isEmpty())} <b>永远通过</b>。
 * 所以除了正向断言，还配了「仓库根必须是 reactor 聚合器」（{@link #repoRootIsTheReactorAggregator}）、
 * 文件数下限、「今天真实存在的三个 X-Export 头必须扫得出」（{@link #scannerFindsTheKnownExportHeaders}）
 * 与正则的正反向自检（{@link #scannerRecognisesHeaderWrites} / {@link #scannerIgnoresNonHeaderWrites}）。
 *
 * @author 走进新时代
 */
@DisplayName("🔴 自定义响应头必须进 EXPOSED_HEADERS —— 否则它在浏览器里恒为 undefined 且不报错")
class ExposedHeadersGuardTest {

    /**
     * 写响应头的四个 {@code HttpServletResponse} 方法，且头名是字符串字面量。
     *
     * <p>{@code setIntHeader} / {@code setDateHeader} 今天全仓 0 处命中，仍然收进来：
     * 少认一个方法的后果是<b>静默放行</b>，而多认一个的代价是 0。
     */
    private static final Pattern HEADER_WRITE = Pattern.compile(
            "\\.(?:setHeader|addHeader|setIntHeader|setDateHeader)\\s*\\(\\s*\"([^\"]+)\"");

    /**
     * CORS 安全响应头名（Fetch 标准）—— 浏览器无条件交给 JS，不需要也不该再列一遍。
     *
     * <p>⚠️ {@code Content-Length} 在名单里是<b>标准后来补的</b>，不是笔误。
     * 全部按小写比对：HTTP 头名大小写不敏感，而 {@code EXPOSED_HEADERS} 里写的是规范形。
     */
    private static final Set<String> CORS_SAFELISTED = Set.of(
            "cache-control", "content-language", "content-length",
            "content-type", "expires", "last-modified", "pragma");

    @Test
    @DisplayName("全域 src/main：设过的每一个非安全响应头都必须在 EXPOSED_HEADERS 里")
    void everyCustomHeaderSetInMainIsExposed() throws IOException {
        Path root = repoRoot();
        List<Path> files = mainJavaFiles(root);
        // 🔴 域自检：仓库根认错时 walkFileTree 扫不到东西，禁令会变成永远通过的空测试。
        //    下限 2000 取自今天实测的 2292（与 CommentLineRefBanTest 同一个数、同一套口径）。
        //    别把这条下限删掉了事 —— 删了就等于关掉整条守卫
        assertTrue(files.size() >= 2000,
                "只扫到 " + files.size() + " 个 src/main/java 下的 .java（今天实测 2292），少于 2000 "
                        + "⟹ 扫描口径大概率坏了。仓库根认成了 " + root);

        // 头名 → 设它的位置清单（同一个头会被多处设，报告里要能一眼看出漏的是谁）
        Map<String, List<String>> found = new LinkedHashMap<>();
        for (Path file : files) {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            String relative = root.relativize(file).toString().replace('\\', '/');
            Matcher m = HEADER_WRITE.matcher(raw);
            while (m.find()) {
                found.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(relative);
            }
        }

        Set<String> exposed = lowerCased(EnlevWebAutoConfiguration.EXPOSED_HEADERS);
        List<String> missing = new ArrayList<>();
        found.forEach((header, where) -> {
            String lower = header.toLowerCase(Locale.ROOT);
            if (CORS_SAFELISTED.contains(lower) || lower.startsWith("access-control-")) {
                return;
            }
            if (!exposed.contains(lower)) {
                missing.add("  " + header + "  ← " + String.join(", ", where));
            }
        });

        assertTrue(missing.isEmpty(),
                """
                这些响应头在后端被设出去了，却没有列进 EnlevWebAutoConfiguration.EXPOSED_HEADERS。

                🔴 后果不是报错，是【前端恒读到 null】：Web 端与后端不同源，CORS 只把 Fetch 标准
                   那 7 个安全头交给 JS，其余一律隐藏 —— 后端日志正常、HTTP 200、curl -i 看得见，
                   只有浏览器里的 response.headers.get('…') 拿不到。
                   本仓已经栽过一次：三个 X-Export-* 头全读不到，「只导出了前 20000 条」那句警告
                   从来没有在浏览器里出现过，用户拿到少半截的台账而界面说「导出成功」。

                改法：把头名逐个加进 EXPOSED_HEADERS（🔴 不能写成 "*" —— 本 Filter 开了
                     allowCredentials(true)，带凭据时通配符不生效，会被当成一个字面叫 * 的头名）。

                漏掉的头（← 后面是设它的位置）：
                """ + String.join("\n", missing));
    }

    @Test
    @DisplayName("🔴 EXPOSED_HEADERS 自己不得是通配符，也不得有重复项")
    void exposedHeadersListIsSane() {
        List<String> headers = EnlevWebAutoConfiguration.EXPOSED_HEADERS;
        assertFalse(headers.isEmpty(), "名单空了 ⟹ 所有自定义头一起失效，这正是本守卫要防的那次事故");
        assertFalse(headers.contains("*"),
                "🔴 不能写成 \"*\"：corsFilterBean 开了 allowCredentials(true)，"
                        + "带凭据时通配符【不生效】—— 浏览器会把它当成一个字面名叫 * 的头名，"
                        + "于是这一改等于把名单清空，而且看起来像是「全都放开了」");
        Set<String> unique = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<String> duplicates = new ArrayList<>();
        for (String header : headers) {
            if (!unique.add(header)) {
                duplicates.add(header);
            }
        }
        assertEquals(List.of(), duplicates, "名单里有重复项（头名大小写不敏感）：" + duplicates);
    }

    // ==================== 仓库根与扫描口径的自检 ====================

    @Test
    @DisplayName("🔴 自检：仓库根必须认得出，且认出来的是 reactor 聚合器而不是本 starter")
    void repoRootIsTheReactorAggregator() throws IOException {
        Path root = repoRoot();
        // 本 starter 往上两层（enlev-framework）也有 pom.xml，认到它就等于口径没扩出去
        assertTrue(Files.isDirectory(root.resolve("enlev-dependencies")),
                "认出来的根 " + root + " 没有 enlev-dependencies 子目录 ⟹ 不是 reactor 聚合器");
        for (String module : List.of("enlev-module-infra", "enlev-module-qlzg", "enlev-module-system",
                "enlev-framework", "enlev-server")) {
            assertTrue(Files.isDirectory(root.resolve(module)),
                    "仓库根 " + root + " 下缺 " + module + " ⟹ 根认错了，或模块被挪走了");
        }
        // 🔴 设 X-Export-* 的三处分散在 infra / system / qlzg 三个业务模块，
        //    「嵌套的 starter 也扫得到」与「兄弟模块也扫得到」是两件事，都要钉
        long acrossModules = mainJavaFiles(root).stream()
                .filter(p -> {
                    String path = root.relativize(p).toString().replace('\\', '/');
                    return path.startsWith("enlev-module-infra/")
                            || path.startsWith("enlev-module-system/")
                            || path.startsWith("enlev-module-qlzg/");
                })
                .count();
        assertTrue(acrossModules >= 500,
                "三个业务模块下只扫到 " + acrossModules + " 个 .java ⟹ 兄弟模块被漏掉了，"
                        + "而设 X-Export-* 的三处全在那里");
    }

    // ==================== 变异探针：证明扫描器既不太窄也不太宽 ====================

    @Test
    @DisplayName("🔴 正向自检：今天真实存在的六个头必须扫得出——扫不出来说明正则是假绿")
    void scannerFindsTheKnownExportHeaders() throws IOException {
        Set<String> found = scanAllHeaders(repoRoot());
        // 三个 X-Export-* 就是当初那次事故的主角；Content-Disposition 与 Accept-Ranges
        // 来自 ExcelUtils / ServletUtils / FileTypeUtils，代表「非 X- 前缀的头也要认」
        // 🔴 x-export-file-id 单列出来是为了钉住它的【写法】：QlzgCalcSheetExporter#write 刻意
        //    把头名写成字面量而不是常量，正因为本守卫只认字面量。哪天有人把它「收拾」成
        //    一个 public static final，这一条就红 —— 而那恰好是本类注释里那处扫描盲区被踩中的时刻
        for (String header : List.of("x-export-truncated", "x-export-max-rows", "x-export-total",
                "x-export-file-id", "content-disposition", "accept-ranges")) {
            assertTrue(found.contains(header),
                    "没扫到 " + header + " ⟹ 正收窄过头了，或那个设头的地方被挪走了。"
                            + "本次扫到的全部头名：" + found);
        }
        // 顺带钉住「CORS 控制头也在扫描范围内、只是被显式放行」：
        // 哪天放行口径被人删掉，这一条会让它变成一条【违规】而不是静默消失
        assertTrue(found.contains("access-control-expose-headers"),
                "没扫到 Access-Control-Expose-Headers ⟹ ApiEncryptResponseWrapper 那处写法变了，"
                        + "本类的放行口径要重新核对");
    }

    @Test
    @DisplayName("🔴 正向自检：四种 setter、行内换行、单双空格都必须认得")
    void scannerRecognisesHeaderWrites() {
        assertEquals(List.of("X-A"), headerNamesIn("response.setHeader(\"X-A\", \"1\");"));
        assertEquals(List.of("X-B"), headerNamesIn("response.addHeader(\"X-B\", v);"));
        assertEquals(List.of("X-C"), headerNamesIn("response.setIntHeader(\"X-C\", 1);"));
        assertEquals(List.of("X-D"), headerNamesIn("response.setDateHeader(\"X-D\", t);"));
        assertEquals(List.of("X-E"), headerNamesIn("this.addHeader(\"X-E\", p.getHeader());"),
                "wrapper 里 this.addHeader 的形状没认出来");
        assertEquals(List.of("X-F"), headerNamesIn("resp.setHeader(  \"X-F\" , \"1\");"),
                "括号后有空格的形状没认出来");
        assertEquals(List.of("X-G"), headerNamesIn("resp.setHeader(\n        \"X-G\", v);"),
                "头名换到下一行的形状没认出来（本仓 setHeader 有多处是这么写的）");
        assertEquals(List.of("X-H", "X-I"),
                headerNamesIn("r.setHeader(\"X-H\", \"1\"); r.addHeader(\"X-I\", \"2\");"),
                "同一行里的两处没被全部扫出");
    }

    @Test
    @DisplayName("🔴 反向自检：注释里的举例、读头、别的同名方法都不得误报")
    void scannerIgnoresNonHeaderWrites() {
        // ⚠️ 本守卫扫的是【原始文本】而不是注释视图，所以注释里的举例【会】被算进去。
        //    这是刻意的取舍：注释里写「我们设了 X-Foo」而代码里没设，是文档漂移，
        //    撞一次红让人回来核对，比静默放过便宜。本类自己的举例因此全部写在字符串字面量里
        assertEquals(List.of(), headerNamesIn("// 见 request.getHeader(\"X-Real-IP\")"),
                "读头（getHeader）被当成写头 ⟹ 正则收得太宽");
        assertEquals(List.of(), headerNamesIn("String h = map.get(\"setHeader\");"),
                "不是方法调用的形状被误报");
        assertEquals(List.of(), headerNamesIn("response.setHeader(name, value);"),
                "头名来自变量时不该报 —— 它压根不在这条守卫的口径里（见类注释「扫描盲区」）");
        assertEquals(List.of(), headerNamesIn("response.flushBuffer(); response.setHeader();"),
                "没有实参的调用被误报");
    }

    // ==================== 扫描内核 ====================

    /**
     * 找到仓库根：从 surefire 的工作目录（= 本 starter 根）逐级向上，
     * 直到某个目录<b>同时</b>含有 {@code pom.xml} 与子目录 {@code enlev-dependencies}。
     *
     * <p>🔴 为什么不写死「往上两层」：这种数法一旦 starter 被挪进子目录就静默指错地方 ——
     * 指错的表现是扫到 0 个 {@code .java}，禁令变成永远通过的空测试。
     * 故拿「reactor 聚合器独有的子目录」当锚，找不到就抛，绝不静默。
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

    /** 扫全仓，返回出现过的头名（小写归一后） */
    private static Set<String> scanAllHeaders(Path root) throws IOException {
        Set<String> out = new LinkedHashSet<>();
        for (Path file : mainJavaFiles(root)) {
            Matcher m = HEADER_WRITE.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (m.find()) {
                out.add(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    /** 对一段源码跑一遍正则，返回头名清单（供正反向自检用，保留原大小写与顺序） */
    private static List<String> headerNamesIn(String snippet) {
        List<String> out = new ArrayList<>();
        Matcher m = HEADER_WRITE.matcher(snippet);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static Set<String> lowerCased(List<String> headers) {
        Set<String> out = new LinkedHashSet<>();
        for (String header : headers) {
            out.add(header.toLowerCase(Locale.ROOT));
        }
        return out;
    }

}
