package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseServiceImpl;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseSourceServiceImpl;
import cn.enlev.ainb.module.qlzg.service.client.QlzgClientServiceImpl;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectServiceImpl;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 启凌智估的一条批量查询纪律：<b>{@code getXxxMap(ids)} 在空输入时返回的 Map，必须容忍 {@code get(null)}</b>
 *
 * <h3>🔴 这条纪律为什么存在，而不是「调用方自己判一下 null」</h3>
 * {@code Map.of()} 那一家（{@code java.util.ImmutableCollections.MapN}）的 {@code get}
 * 头一句就是 {@code Objects.requireNonNull(key)} —— 拿 {@code null} 去查它<b>抛 NPE</b>，
 * 而 {@code HashMap.get(null)} 答 {@code null}。同一个方法的两条分支返回<b>可变性不同</b>的
 * Map，就是在给调用方埋一颗只看数据形状才会炸的雷：
 * <pre>{@code
 * Map<Long, QlzgSubjectDO> subjectMap = subjectService.getSubjectMap(
 *         CollectionUtils.convertSet(list, QlzgMaterialDO::getSubjectId));
 * QlzgSubjectDO subject = subjectMap.get(material.getSubjectId());   // ← 这里炸
 * }</pre>
 * {@code convertSet} 会 {@code filter(Objects::nonNull)}，而 {@code qlzg_material.subject_id}
 * <b>可空</b>（一份委托合同属于项目、不属于任何一个标的）。于是「一页资料里恰好没有一份
 * 挂标的」时传进来是空集 → 拿到不可变空 Map → {@code get(null)} → 500「系统异常」。
 *
 * <p>⚠️ 它是<b>数据相关</b>的：只要那页里有<b>一份</b>资料挂着标的，ids 就非空、
 * 走 {@code CollectionUtils.convertMap}（返回 {@code HashMap}）、{@code get(null)} 安静地答 null。
 * 所以这个 500 在开发库上一直复现不出来（实测 2026-11-05 才第一次撞上：
 * 栈是 {@code ImmutableCollections$MapN.get} ← {@code QlzgMaterialController.toRespVOList}
 * ← {@code getMaterial}，日志里只有一行 {@code NullPointerException}，
 * 而 {@code /page} 列表页同时是好的 —— 因为那一页里恰好有别的资料挂着标的）。
 *
 * <h3>🔴 为什么修在<b>被调用方</b>，而不是在每个调用点加判空</h3>
 * 框架自己的 {@code CollectionUtils.convertMap} 对空输入返回的就是 {@code new HashMap<>()}。
 * 这五个方法是它的<b>同族</b>（都是「按 id 批量取回一个 Map」），却各自在空分支上返回
 * {@code Map.of()} —— 差异不在语义，只在可变性，而可变性差异是不写进签名的。
 * 逐个调用点判空是把同一个坑抄 N 遍；改被调用方是一次改完，
 * 而且以后新加的调用点<b>不需要知道这件事</b>。
 *
 * <h3>这条守卫的两半</h3>
 * <ol>
 *   <li>{@link #emptyBatchLookupsTolerateANullKey}：<b>行为</b>断言。空集合与 {@code null}
 *       两种输入都试一遍，且刻意<b>不</b>断言返回的具体实现类 ——
 *       断言 {@code instanceof HashMap} 会把「换成 {@code LinkedHashMap}」这种无害改动判红。</li>
 *   <li>{@link #everyBatchMapLookupIsCoveredHere}：<b>覆盖面</b>断言。扫源码找出全部
 *       {@code public Map<…> getXxxMap(Collection|Set|List<…>)} 声明，要求每一个都在上面
 *       那条行为断言里出现过。🔴 少了这一半，下一个新加的 {@code getFooMap}
 *       可以照抄 {@code return Map.of();} 而全绿 —— 而 IDE 恰恰<b>会主动建议</b>这么改
 *       （「这个新建的 HashMap 从来没被修改过」）。</li>
 * </ol>
 *
 * <p>⚠️ 扫描刻意只认 {@code get*Map} 这个命名，<b>不</b>认「任何返回 Map 且带集合参数的方法」：
 * 后者会把 {@code QlzgSubjectController#resolveOwnershipFiles}、
 * {@code QlzgCaseController#loadSourceMap} 这一类<b>私有装配辅助</b>一起报红，
 * 而它们的调用点已经显式挡了 null（{@code fileId != null ? fileMap.get(fileId) : null}）。
 * 一个在健康代码上恒红的守卫会被下一个人直接删掉，连同它守的那条规则一起。
 * {@code get*Map} 是<b>Service 接口上的公开契约</b>，跨模块被任意调用，才是这条纪律的适用面。
 *
 * @author 走进新时代
 */
class QlzgNullableKeyMapGuardTest {

    /**
     * 扫描认法：{@code public Map<…> get…Map(Collection|Set|List<…> 参数)}
     *
     * <p>{@code Map<…>} 里可能嵌一层泛型（{@code Map<Long, QlzgSubjectDO>}），
     * 所以用非贪婪的 {@code .*?} 配到第一个 {@code >} 之后的方法名为止，
     * 而不是数尖括号 —— 数括号的那一份代码比这条纪律本身还长，不值得。
     */
    private static final Pattern BATCH_MAP_LOOKUP = Pattern.compile(
            "public\\s+Map<[^;{]*?>\\s+(get\\w*Map)\\s*\\(\\s*(?:Collection|Set|List)<");

    @Test
    @DisplayName("🔴 五个宿主的 getXxxMap：空集合与 null 都返回一个能被 get(null) 查的 Map")
    void emptyBatchLookupsTolerateANullKey() {
        // 空分支【不碰任何 Mapper】，所以这里直接 new，不起 Spring、也不用 Mockito：
        // 一旦有人把空分支改成要查库，这个测试会以 NPE 的形式失败，那正是想看到的
        assertToleratesNullKey("QlzgSubjectServiceImpl#getSubjectMap",
                new QlzgSubjectServiceImpl().getSubjectMap(Set.of()),
                new QlzgSubjectServiceImpl().getSubjectMap(null));
        assertToleratesNullKey("QlzgProjectServiceImpl#getProjectMap",
                new QlzgProjectServiceImpl().getProjectMap(Set.of()),
                new QlzgProjectServiceImpl().getProjectMap(null));
        assertToleratesNullKey("QlzgClientServiceImpl#getClientMap",
                new QlzgClientServiceImpl().getClientMap(Set.of()),
                new QlzgClientServiceImpl().getClientMap(null));
        assertToleratesNullKey("QlzgCaseServiceImpl#getCaseMap",
                new QlzgCaseServiceImpl().getCaseMap(Set.of()),
                new QlzgCaseServiceImpl().getCaseMap(null));
        assertToleratesNullKey("QlzgCaseSourceServiceImpl#getCaseSourceMap",
                new QlzgCaseSourceServiceImpl().getCaseSourceMap(Set.of()),
                new QlzgCaseSourceServiceImpl().getCaseSourceMap(null));
    }

    @Test
    @DisplayName("🔴 覆盖面：源码里每一个 get*Map(集合) 都在上面那条断言里，新加的一个都不许漏")
    void everyBatchMapLookupIsCoveredHere() {
        Set<String> declared = new LinkedHashSet<>();
        for (Path file : javaFiles(qlzgModuleRoot())) {
            String text = stripComments(readText(file));
            Matcher matcher = BATCH_MAP_LOOKUP.matcher(text);
            while (matcher.find()) {
                declared.add(matcher.group(1));
            }
        }

        // 🔴 与上面那条行为断言里出现的方法名一一对应
        Set<String> covered = Set.of("getSubjectMap", "getProjectMap", "getClientMap",
                "getCaseMap", "getCaseSourceMap");

        Set<String> uncovered = new LinkedHashSet<>(declared);
        uncovered.removeAll(covered);
        assertTrue(uncovered.isEmpty(),
                "这几个 getXxxMap(集合) 没有被 emptyBatchLookupsTolerateANullKey 覆盖："
                        + uncovered + "。请把它们加进那条断言 —— 它们同样必须容忍 get(null)，"
                        + "否则调用方拿一个可空外键去查就会 500（机理见本类注释）");

        Set<String> stale = new LinkedHashSet<>(covered);
        stale.removeAll(declared);
        assertTrue(stale.isEmpty(),
                "这几个方法名已经不在源码里了（改名或删掉了？）：" + stale
                        + "。同步更新 emptyBatchLookupsTolerateANullKey 与本清单，"
                        + "否则覆盖面断言会因为「清单里写着不存在的方法」而假绿");
    }

    private static void assertToleratesNullKey(String where, Map<Long, ?> fromEmpty,
                                               Map<Long, ?> fromNull) {
        assertEmptyMap(where + "（空集合）", fromEmpty);
        assertEmptyMap(where + "（null）", fromNull);
    }

    private static void assertEmptyMap(String where, Map<Long, ?> map) {
        assertNotNull(map, where + "：该返回空 Map，不是 null —— 调用方不会先判 null");
        assertTrue(map.isEmpty(), where + "：空输入该返回空 Map");
        assertEquals(0, map.size(), where);
        assertDoesNotThrow(() -> map.get(null), where
                + "：调用方拿的是【可空外键】（qlzg_material.subject_id 之类），"
                + "Map.of() 那一家会在这里抛 NullPointerException 而不是答 null");
    }

    // =========================================================================
    // 源码扫描：根目录认法与 QlzgResourceFieldNameGuardTest 逐条一致
    // =========================================================================

    private static List<Path> javaFiles(Path moduleRoot) {
        List<Path> files = new ArrayList<>();
        Path main = moduleRoot.resolve("src/main/java");
        assertTrue(Files.isDirectory(main), "找不到 " + main.toAbsolutePath() + "，模块根认错了");
        try (Stream<Path> walk = Files.walk(main)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .forEach(files::add);
        } catch (IOException e) {
            fail("扫不动 " + main.toAbsolutePath() + "：" + e
                    + "。扫失败必须大声报错 —— 静默返回空列表会让覆盖面断言假绿");
        }
        assertTrue(files.size() > 50,
                "只扫到 " + files.size() + " 个源文件，根目录认错了：" + moduleRoot);
        return files;
    }

    /** 从当前工作目录向上找 {@code enlev-module-qlzg}（surefire 的 cwd 就是模块目录，但别赌） */
    private static Path qlzgModuleRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++, dir = dir.getParent()) {
            if (dir.getFileName() != null
                    && dir.getFileName().toString().equals("enlev-module-qlzg")
                    && Files.isRegularFile(dir.resolve("pom.xml"))) {
                return dir;
            }
        }
        return fail("从 " + Paths.get("").toAbsolutePath() + " 向上 8 层都没找到 enlev-module-qlzg");
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不动 " + file.toAbsolutePath() + "：" + e);
        }
    }

    /**
     * 把注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>🔴 必须去注释：这五个方法身上的注释正写着「调用方
     * {@code QlzgMaterialController#toRespVOList} 拿 {@code convertSet(list, …)} 的结果来查」
     * 这类说明，其中会出现形如方法签名的文字。不去注释的话，扫描认法一旦放宽一点
     * 就会把<b>解释这条纪律的注释</b>当成<b>违反这条纪律的声明</b>报出来。
     * 等长替换是为了报错里的行号仍然对得上（与 {@code QlzgResourceFieldNameGuardTest}
     * 里那一份同一条道理，两份拷贝是刻意的：为一个工具方法建公共测试构件不值得）。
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
                while (i < text.length() && !(text.charAt(i) == '*'
                        && i + 1 < text.length() && text.charAt(i + 1) == '/')) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
                if (i < text.length()) {
                    out.append("  ");
                    i += 2;
                }
            } else if (c == '"' || c == '\'') {
                char quote = c;
                out.append(c);
                i++;
                while (i < text.length()) {
                    char d = text.charAt(i);
                    out.append(d);
                    i++;
                    if (d == '\\' && i < text.length()) {
                        out.append(text.charAt(i));
                        i++;
                    } else if (d == quote) {
                        break;
                    }
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
