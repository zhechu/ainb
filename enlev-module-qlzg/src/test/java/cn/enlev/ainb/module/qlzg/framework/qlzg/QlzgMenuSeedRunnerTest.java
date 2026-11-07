package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.system.api.menu.MenuApi;
import cn.enlev.ainb.module.system.api.menu.dto.MenuCreateReqDTO;
import cn.enlev.ainb.module.system.api.menu.dto.MenuSimpleRespDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgMenuSeedRunner} 的守卫
 *
 * <h3>🔴 这里最重要的一条断言与菜单<b>无关</b>：它比的是两份清单</h3>
 *
 * 一份是代码里 {@code @PreAuthorize} 扫出来的权限串，一份是种子 Runner 声明的按钮。
 * 两者不一致的<b>两个</b>方向都是静默故障，而这一条断言是它们唯一会被发现的地方：
 * <ul>
 *   <li><b>代码里有、菜单里没有</b>：注解扫描器（{@code PermissionScanRunner}）照样
 *       给它在 {@code sys_resource} 里建一行，但那一行 {@code menu_id = NULL}、
 *       {@code default_effect = DENY}，于是它在授权树上是一行没人知道是什么的孤儿，
 *       而 {@code GrantDecisionService#listAllowedMenuIdsInternal} 一句
 *       {@code if (r.getMenuId() == null) continue;} 把它挡在导航集合外。
 *       实测中的一例是 {@code GET /qlzg/category/list}（{@code qlzg:category:query}）：
 *       全仓 52 个 qlzg 权限串里唯一没有承载菜单的那一个，而它对应的「品类管理页」
 *       压根不存在 —— 那个端点已删，这条断言就是为了让下一个不再悄悄长出来</li>
 *   <li><b>菜单里有、代码里没有</b>：授权树上多一个勾，勾上它<b>什么也不会发生</b>。
 *       管理员会以为自己在放权</li>
 * </ul>
 *
 * @author 走进新时代
 */
public class QlzgMenuSeedRunnerTest extends BaseMockitoUnitTest {

    /** qlzg 自己的源码根。surefire 的工作目录就是模块 basedir，所以这是相对路径 */
    private static final String SOURCE_ROOT = "src/main/java/cn/enlev/ainb/module/qlzg";

    /** 注解里取权限串：先抓 {@code @ss.hasPermission(…)} / {@code @ss.hasAnyPermissions(…)} 的实参表 */
    private static final Pattern ANNOTATION = Pattern.compile("@ss\\.has(?:Any)?Permissions?\\(([^)]*)\\)");

    /** 再从实参表里挑出单引号串。跨行的 {@code " + "} 拼接会留下引号外的垃圾，但成对的引号仍然对得上 */
    private static final Pattern QUOTED = Pattern.compile("'([^']+)'");

    @InjectMocks
    private QlzgMenuSeedRunner runner;

    /**
     * 🔴 字段名必须与被测类里的 {@code @Resource} 字段名一致，否则 {@code @InjectMocks} 注不进去
     */
    @Mock
    private MenuApi menuApi;

    // ==================== 两份清单必须逐字相同 ====================

    @Test
    @DisplayName("🔴 种子按钮 == 代码里的 @PreAuthorize 权限串（两个方向的差集都是静默故障）")
    void declaredButtonsAreExactlyThePermissionStringsInTheCode() {
        Set<String> inCode = permissionsInCode();
        Set<String> inSeed = new LinkedHashSet<>(QlzgMenuSeedRunner.declaredPermissions());

        Set<String> codeOnly = new LinkedHashSet<>(inCode);
        codeOnly.removeAll(inSeed);
        Set<String> seedOnly = new LinkedHashSet<>(inSeed);
        seedOnly.removeAll(inCode);

        assertTrue(codeOnly.isEmpty() && seedOnly.isEmpty(), () -> """
                菜单种子与代码里的权限串对不上。
                  只在代码里（授权树上是 menu_id=NULL / DENY 的孤儿行，非超管永远拿不到）：%s
                  只在种子里（授权树上多一个勾，勾上它什么也不会发生）：%s
                改法：
                  · 新加了 @PreAuthorize → 在 QlzgMenuSeedRunner.PAGES 对应那一页里补一个 button(...)
                  · 删了端点 → 把种子里那个 button(...) 一起删掉；库里已经长出来的孤儿行
                    不会自己消失（PermissionDriftDetector 只报不删），要写增量脚本软删
                  · 这个串刻意不挂菜单（比如只要登录即可的下拉端点）→ 别给它写 @PreAuthorize
                """.formatted(codeOnly, seedOnly));
        assertEquals(inCode.size(), inSeed.size());
    }

    @Test
    @DisplayName("种子自身不重复：同一个权限串不许被两个按钮声明")
    void nothingIsDeclaredTwice() {
        List<String> permissions = QlzgMenuSeedRunner.declaredPermissions();
        assertEquals(permissions.size(), new HashSet<>(permissions).size(),
                "塌缩之后同一个权限串的两个按钮由同一行资源承载，"
                        + "第二个的动作码永远授不出去，而它不报错");
    }

    // ==================== 幂等 ====================

    @Test
    @DisplayName("🔴 已经有 qlzg 的页面 → 一个字节不碰（管理员删掉的按钮不许被复活）")
    void seedsNothingWhenAQlzgPageAlreadyExists() {
        MenuSimpleRespDTO root = new MenuSimpleRespDTO();
        root.setId(9000051292L);
        root.setPath("/qlzg");
        root.setParentId(0L);
        MenuSimpleRespDTO page = new MenuSimpleRespDTO();
        page.setId(9000051293L);
        page.setComponent("qlzg/project/index");
        page.setParentId(9000051292L);
        when(menuApi.getMenuList()).thenReturn(List.of(root, page));

        runner.run(null);

        verify(menuApi, never()).createMenu(any());
    }

    @Test
    @DisplayName("空库 → 建出 1 个根目录 + 14 个页面 + 51 个按钮，共 66 次")
    void seedsTheWholeTreeOnAFreshInstall() {
        when(menuApi.getMenuList()).thenReturn(List.of());
        stubSequentialIds();

        runner.run(null);

        List<MenuCreateReqDTO> created = captureCreated();
        assertEquals(66, created.size(), "1 个根目录 + 14 个页面 + 51 个按钮");
        assertEquals(1, created.get(0).getType(), "第一个必须是目录");
        assertEquals("/qlzg", created.get(0).getPath());
        assertEquals(0L, created.get(0).getParentId().longValue());
        assertEquals(14, created.stream().filter(dto -> dto.getType() == 2).count());
        assertEquals(51, created.stream().filter(dto -> dto.getType() == 3).count());
    }

    @Test
    @DisplayName("🔴 父节点一定先于子节点建，且按钮的父节点是页面菜单——"
            + "反过来建的话承载行的名字会变成按钮名，而承载行没有界面能改回去")
    void everyNodeIsCreatedAfterItsParent() {
        when(menuApi.getMenuList()).thenReturn(List.of());
        stubSequentialIds();

        runner.run(null);

        List<MenuCreateReqDTO> created = captureCreated();
        Map<Long, MenuCreateReqDTO> byId = new HashMap<>();
        for (int i = 0; i < created.size(); i++) {
            MenuCreateReqDTO dto = created.get(i);
            Long id = 1000L + i;
            Long parentId = dto.getParentId();
            if (parentId == 0L) {
                byId.put(id, dto);
                continue;
            }
            MenuCreateReqDTO parent = byId.get(parentId);
            assertNotNull(parent, "第 " + i + " 个（" + dto.getName() + "）的父节点 " + parentId
                    + " 还没建出来。「谁先来谁当代表」依赖的就是这个顺序");
            if (dto.getType() == 3) {
                assertEquals(2, parent.getType(),
                        "按钮（" + dto.getName() + "）必须挂在页面菜单下：carrierDisplayName 只在"
                                + "父级是 MENU 时才用父级的名字，挂在目录下就会显示成按钮名");
            }
            byId.put(id, dto);
        }
    }

    @Test
    @DisplayName("同一个父节点下的 sort 不重号（重号不报错，只是顺序变得没人能解释）")
    void sortsAreUniqueAmongSiblings() {
        when(menuApi.getMenuList()).thenReturn(List.of());
        stubSequentialIds();

        runner.run(null);

        List<MenuCreateReqDTO> created = captureCreated();
        Map<Long, Set<Integer>> seen = new HashMap<>();
        for (int i = 0; i < created.size(); i++) {
            MenuCreateReqDTO dto = created.get(i);
            Set<Integer> siblings = seen.computeIfAbsent(dto.getParentId(), key -> new HashSet<>());
            assertTrue(siblings.add(dto.getSort()),
                    "父节点 " + dto.getParentId() + " 下 sort=" + dto.getSort() + " 出现了两次"
                            + "（第二次是 " + dto.getName() + "）");
        }
    }

    @Test
    @DisplayName("页面菜单被删光、根目录还留着 → 复用那个根，不建出第二个「启凌智估」")
    void reusesAnOrphanedRootDirectory() {
        MenuSimpleRespDTO root = new MenuSimpleRespDTO();
        root.setId(777L);
        root.setPath("/qlzg");
        root.setParentId(0L);
        MenuSimpleRespDTO other = new MenuSimpleRespDTO();
        other.setId(888L);
        other.setPath("/system");
        other.setParentId(0L);
        when(menuApi.getMenuList()).thenReturn(List.of(other, root));
        stubSequentialIds();

        runner.run(null);

        List<MenuCreateReqDTO> created = captureCreated(65);
        assertTrue(created.stream().noneMatch(dto -> dto.getType() == 1),
                "不该再建一个目录");
        assertEquals(777L, created.get(0).getParentId().longValue(),
                "第一个页面必须挂在既有根目录下");
    }

    @Test
    @DisplayName("页面菜单的 permission 是空串，目录也是——"
            + "给了串它就成了一个塌缩身份的承载菜单，而这一页的按钮各有各的动作码")
    void onlyButtonsCarryAPermissionString() {
        when(menuApi.getMenuList()).thenReturn(List.of());
        stubSequentialIds();

        runner.run(null);

        for (MenuCreateReqDTO dto : captureCreated()) {
            if (dto.getType() == 3) {
                assertFalse(dto.getPermission().isBlank(),
                        "按钮 " + dto.getName() + " 没有权限串：那它就是一个纯装饰的勾");
            } else {
                assertEquals("", dto.getPermission(),
                        dto.getName() + " 不该带权限串");
            }
        }
    }

    // ==================== 辅助 ====================

    /** 每次 createMenu 返回一个递增的 id，模拟自增主键 */
    private void stubSequentialIds() {
        AtomicLong next = new AtomicLong(1000L);
        when(menuApi.createMenu(any(MenuCreateReqDTO.class)))
                .thenAnswer(invocation -> next.getAndIncrement());
    }

    private List<MenuCreateReqDTO> captureCreated() {
        return captureCreated(66);
    }

    private List<MenuCreateReqDTO> captureCreated(int expected) {
        ArgumentCaptor<MenuCreateReqDTO> captor = ArgumentCaptor.forClass(MenuCreateReqDTO.class);
        verify(menuApi, times(expected)).createMenu(captor.capture());
        return captor.getAllValues();
    }

    /**
     * 扫 qlzg 全部 main 源码里的 {@code @PreAuthorize} 权限串
     *
     * <p>🔴 必须<b>先剔注释</b>再匹配：本仓的 javadoc 里正写着大量
     * {@code @ss.hasPermission('…')} 的字样（用来说明「为什么这里刻意不挂」），
     * 那些句子会被当成代码里的权限串，于是断言假绿
     */
    private static Set<String> permissionsInCode() {
        Path dir = Paths.get(SOURCE_ROOT).toAbsolutePath();
        assertTrue(Files.isDirectory(dir), "扫描域不存在：" + dir
                + "。目录被改名或挪走时必须大声报错 —— 静默返回空集合会让上面那条断言假绿");
        Set<String> found = new LinkedHashSet<>();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .forEach(files::add);
        } catch (IOException e) {
            return fail("扫不动 " + dir + "：" + e);
        }
        assertFalse(files.isEmpty(), "一个 java 文件都没扫到，扫描域写错了");
        for (Path file : files) {
            String text = stripComments(readText(file));
            Matcher annotation = ANNOTATION.matcher(text);
            while (annotation.find()) {
                Matcher quoted = QUOTED.matcher(annotation.group(1));
                while (quoted.find()) {
                    found.add(quoted.group(1));
                }
            }
        }
        assertFalse(found.isEmpty(), "一个权限串都没扫到，正则写错了");
        return found;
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
     * 把 Java 注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>🔴 这一份是从 {@code ModuleAssemblyDisciplineTest} 抄来的第 <b>六</b> 份拷贝。
     * 抄而不是抽公共类，理由与已有的五份一致：它只被测试用，
     * 而放进 {@code enlev-spring-boot-starter-test} 的 main 源码会进生产 jar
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

}
