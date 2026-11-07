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
 * 复核档位那几列的<b>写路径</b>纪律 —— §11.9.2.6
 *
 * <h3>🔴 守的是「一次档位变更必须留下一行 {@code qlzg_review_waiver}」这件事的<b>物理前提</b></h3>
 * 留痕不是 {@code QlzgReviewModeServiceImpl} 自愿写的，是它<b>唯一</b>能写那几列所以必然写的：
 * {@code assertProcedurallyCompleteAndTrace}（理由 ≥10 字、法定业务必须勾告知）排在
 * {@code casReviewMode} / {@code updateReviewModeSnapshot} 之前，
 * 而 {@code assertNotAppraiser}（承办评估师本人不得变更自己那份）也在那条链上。
 * 一旦出现第二条写路径，被绕过的不只是「少一行记录」——
 * 那三道断言<b>一起</b>消失，而界面上没有任何一处会报错。
 *
 * <h3>🔴 本守卫不是假想的：它守着的那个洞在 I1 到 I5 之间真实存在过</h3>
 * {@code QlzgProjectSaveReqVO} 曾经收 {@code reviewMode}（当时注明「I1 只存不用」），
 * 而 {@code createProject} / {@code updateProject} 都是
 * {@code BeanUtils.toBean(reqVO, QlzgProjectDO.class)} + {@code updateById} ——
 * 加上 MP 的 NOT_NULL 字段策略，一个非空的 {@code reviewMode} 会<b>直接落库</b>。
 * 后果是一条没有出口的巷子：项目被钉成 OFF 之后，其下每一份报告在<b>创建那一刻</b>就把
 * {@code review_mode_effective} 冻结成 OFF，定稿时 {@code requireTraced()} 抛
 * {@code REVIEW_OFF_UNTRACED}（「无法回答谁在什么时候决定不跑」）——
 * 报错指着报告，出路却在项目上，而那份授权压根不存在、补不回来。
 * {@code QlzgReviewModeServiceImpl#changeReportMode} 里那段 WARN 的文字
 * 逐字点名了这条路径（「有人绕过本 Service 直接改了 qlzg_project.review_mode」），
 * 而当时<b>真的有人能这么改</b>，用的还是本平台自己的项目表单。
 *
 * <h3>⚠️ 「以前一直收着、也没出过事」不是它可以留下的理由</h3>
 * I1 时那一列 inert，收进来只是一个存着不用的字段；I5 让它生效之后它才变成绕过闸的写路径。
 * 一类字段是不是危险，取决于<b>有没有人在读它</b>，而这件事会随迭代悄悄翻转 ——
 * 所以这里用守卫而不是用「记得别加回来」来守。
 *
 * <h3>🔴 扫描域是<b>递归目录通配</b>，不是逐文件列出</h3>
 * 与 {@code QlzgReportLifecycleDisciplineGuardTest} 同一条理由，而且这里更硬一层：
 * 那一份只扫 {@code report/vo/} 一个目录，而本守卫扫 {@code controller/admin/} <b>全树</b>——
 * 下一个宿主（标的、委托方、模板）加 ReqVO 时会自动进扫描域。
 * 逐文件列出的话，守卫会在<b>唯一新增的那一处风险</b>上自动全绿。
 *
 * @author 走进新时代
 */
class QlzgReviewModeWritePathGuardTest {

    private static final String MODULE = "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/";

    /** 全部 {@code *ReqVO.java} 的递归扫描根：凡是能被前端提交的形状都在这里 */
    private static final String ADMIN_DIR = MODULE + "controller/admin/";

    /** 两个写入方法调用点的扫描根：Service 与 Controller 两层，Mapper 声明本身不在内 */
    private static final List<String> CALLER_DIRS = List.of(MODULE + "service/", MODULE + "controller/");

    /** 档位那几列的<b>唯一</b>合法写入者 */
    private static final String MODE_SERVICE = "QlzgReviewModeServiceImpl.java";

    /** 全模块<b>唯一</b>可以声明 {@code reviewMode} 的 ReqVO（三级共用的那个基类） */
    private static final String LEGAL_VO = "QlzgReviewModeSaveReqVO.java";

    /**
     * 🔴 一个 ReqVO 里出现这个名字，就等于开了一条绕过留痕的写路径
     *
     * <p>两列都禁，理由不同：
     * <ul>
     *   <li>{@code reviewMode}：三级配置里<b>本级</b>那一列（机构 / 项目 / 报告各一份）。
     *       收它的后果见类注释「真实存在过」那一段；</li>
     *   <li>{@code reviewModeEffective}：报告创建那一刻由三级配置<b>解析</b>出来的冻结值，
     *       之后永不随配置变。收它就变成了「每次请求都可以重新选档位」，
     *       而闸 C 读的正是这一列 —— 于是「闸 C 拦不拦得住」取决于前端愿不愿意发那一格。
     *       （{@code QlzgReportLifecycleDisciplineGuardTest} 也禁它，但只扫 {@code report/vo/}
     *       一个目录；这里扫全树，两份守卫的扫描域刻意不同，不是重复。）</li>
     * </ul>
     *
     * <p>⚠️ {@code reviewWaiverId} <b>不在</b>禁列里，因为它压根不该出现在任何 ReqVO 上，
     *    而它一旦出现，上面两列必然也一起出现（那一列的值来自本次刚插的那一行留痕）
     */
    private static final Pattern MODE_FIELD = Pattern.compile(
            "^\\s*(?:private|protected|public)\\s+[\\w.<>,\\[\\]\\s]+\\s+"
                    + "(reviewMode|reviewModeEffective)\\s*[;=]");

    /**
     * 档位那几列的<b>全部</b>物理写入方法
     *
     * <p>三个端点各一个，都在 {@code QlzgReviewModeServiceImpl} 的事务里、
     * 都排在 {@code record(cmd)}（写留痕）之后：
     * <ul>
     *   <li>{@code QlzgOrgReviewConfigMapper#casReviewMode}：机构级；</li>
     *   <li>{@code QlzgProjectMapper#casReviewMode}：项目级；</li>
     *   <li>{@code QlzgReportMapper#updateReviewModeSnapshot}：报告级四列快照
     *       （{@code review_mode} / {@code review_mode_effective} /
     *       {@code gate_c_bypassed} / {@code review_waiver_id}）。</li>
     * </ul>
     *
     * <p>🔴 三个都是 CAS / 带条件更新，<b>不是</b>普通的 {@code updateById}：
     *    「读到的是 A、写的时候库里已经是 B」必须失败而不是覆盖，
     *    否则两个人同时改档位会各自留下一行都说自己生效的留痕。
     *    本守卫数的是<b>调用点</b>，方法本身是不是 CAS 由 Mapper 那侧的测试守
     */
    private static final Pattern MODE_COLUMN_WRITER = Pattern.compile(
            "\\b(?:casReviewMode|updateReviewModeSnapshot)\\s*\\(");

    // ==================== 禁令 ====================

    @Test
    @DisplayName("§11.9.2.6：全模块只有一个 ReqVO 能声明 reviewMode —— 第二个声明点就是一条绕过留痕的写路径")
    void reviewModeIsDeclaredByExactlyOneRequestVo() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(ADMIN_DIR, "ReqVO.java")) {
            hits.addAll(findings(MODE_FIELD, file));
        }
        assertEquals(1, hits.size(), () -> report(
                "档位变更的唯一入口是 PUT /qlzg/review/config/{org,project,report}，"
                        + "它要求 ≥10 字的理由、法定评估业务的告知勾选、且承办评估师本人不得变更自己那份。"
                        + "任何别的 ReqVO 收这一列，等于让「改档位」变成「改一个普通字段」——"
                        + "不留痕、不要理由、不勾告知，而其下报告定稿时抛 REVIEW_OFF_UNTRACED，"
                        + "报错指着报告、出路却在那一列上，且那份授权压根不存在",
                hits,
                "把它从那个 ReqVO 上摘掉，改档位一律走 QlzgReviewModeService 的三个方法。"
                        + "🔴 需要显示当前档位的话，那是 RespVO 的事（QlzgProjectRespVO#reviewMode 就该有），"
                        + "RespVO 不在扫描域里。判据逐条写在本类的 MODE_FIELD 注释里"));

        assertEquals(LEGAL_VO, hits.get(0).fileName(),
                "唯一那一处应当是三级共用的基类 " + LEGAL_VO
                        + "（项目级 / 报告级两个子类继承它、不重复声明）。"
                        + "出现在别处说明有人另开了一条改档位的路径");
    }

    @Test
    @DisplayName("§11.9.2.6：档位那几列的写入方法只被 QlzgReviewModeServiceImpl 调用 —— 第二个调用点绕过的是三道断言，不只是一行记录")
    void modeColumnWritersAreCalledOnlyFromTheModeService() {
        List<Finding> hits = new ArrayList<>();
        for (String dir : CALLER_DIRS) {
            for (Scanned file : filesEndingWith(dir, ".java")) {
                hits.addAll(findings(MODE_COLUMN_WRITER, file));
            }
        }
        assertFalse(hits.isEmpty(),
                "一个调用点都没扫到：说明扫描域认错了目录，上面那条禁令是假绿");
        List<Finding> outsiders = hits.stream()
                .filter(f -> !MODE_SERVICE.equals(f.fileName()))
                .toList();
        assertTrue(outsiders.isEmpty(), () -> report(
                "写这几列的方法排在 record(cmd)（写留痕）之后、同一个事务里。"
                        + "从别处调它 = 改了档位而没有那一行留痕，"
                        + "而 requireTraced() 会在每一份 OFF 的报告定稿时抛 REVIEW_OFF_UNTRACED",
                outsiders,
                "要改档位就调 QlzgReviewModeService 的三个方法之一（它们各自负责留痕、CAS 与并发报错）。"
                        + "🔴 别在这里直接调 Mapper：本守卫数的就是调用点，"
                        + "而「读侧」压根不需要这几个方法（解析器只 select）"));
        assertEquals(3, hits.size(),
                "应当正好三处（机构级 casReviewMode、项目级 casReviewMode、"
                        + "报告级 updateReviewModeSnapshot 各一处）。"
                        + "多一处 = 有一条边绕开了留痕；少一处 = 那一级压根没实现（而接口上有它）");
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且是递归通配（新加一个宿主目录下的 ReqVO 会自动进来）")
    void scanDomainIsNotVacuous() {
        List<Scanned> reqVos = filesEndingWith(ADMIN_DIR, "ReqVO.java");
        assertTrue(reqVos.size() >= 30,
                "controller/admin 全树下应当至少有 30 个 ReqVO —— 扫到 " + reqVos.size()
                        + " 个说明递归没生效，那条禁令是假绿");
        List<String> names = reqVos.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains("QlzgProjectSaveReqVO.java"),
                "I1 到 I5 之间真实漏过的那一个（QlzgProjectSaveReqVO）不在扫描域里");
        assertTrue(names.contains(LEGAL_VO),
                "唯一合法的那一个不在扫描域里，于是「正好一处」这个断言会红在 0 上");
        assertTrue(names.contains("QlzgReportCreateReqVO.java"),
                "递归只走到了第一层：report/vo/ 下的 ReqVO 没进来");
        assertFalse(names.contains("QlzgProjectRespVO.java"),
                "RespVO 不该进扫描域：它【就要】声明 reviewMode（那是给前端看的当前档位），"
                        + "扫进来守卫会红在唯一正确的那一处上");

        List<Scanned> callers = new ArrayList<>();
        for (String dir : CALLER_DIRS) {
            callers.addAll(filesEndingWith(dir, ".java"));
        }
        assertTrue(callers.stream().anyMatch(f -> MODE_SERVICE.equals(f.fileName())),
                "service/ 全树下扫不到 " + MODE_SERVICE + " —— 扫描域认错了目录");
    }

    @Test
    @DisplayName("自检 —— 两个探测器各自仍抓得住它们要抓的东西（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "    private String reviewMode;",
                "    private String reviewModeEffective;",
                "    private Long reviewWaiverId;",
                "            int affected = qlzgProjectMapper.casReviewMode(id, expected, next);",
                "            qlzgReportMapper.updateReviewModeSnapshot(id, null, mode, false, waiverId);",
                ""));
        assertEquals(2, count(MODE_FIELD, synthetic),
                "两列都要抓到；reviewWaiverId 刻意不在禁列里（见 MODE_FIELD 的注释）");
        assertEquals(2, count(MODE_COLUMN_WRITER, synthetic),
                "两个写入方法名都要抓到，且声明与调用两种形状都算");
    }

    @Test
    @DisplayName("自检 —— 注释行一律跳过：解释禁令的那段文字不该触发禁令")
    void commentsAreSkipped() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * 🔴 {@code reviewMode}：唯一合法写入点是 {@code QlzgReviewModeService#changeProjectMode}",
                " *   private String reviewMode;   ← javadoc 里举的反例",
                "   // qlzgProjectMapper.casReviewMode(project.getId(), old, next);",
                " * （{@code QlzgReportMapper#updateReviewModeSnapshot}）。",
                "    private String projectName;"));
        assertEquals(0, count(MODE_FIELD, synthetic));
        assertEquals(0, count(MODE_COLUMN_WRITER, synthetic),
                "🔴 这一条对写入方法尤其要紧：QlzgReportReviewModeSaveReqVO 与 ErrorCodeConstants "
                        + "的注释里都用 {@code #updateReviewModeSnapshot} 指名道姓地解释过这条纪律，"
                        + "不跳注释的话守卫会红在解释规则的那两段文字上，"
                        + "而一个恒红的守卫会被下一个人连同规则一起删掉");
        assertFalse(isComment("    private String reviewMode;"),
                "真的字段声明不能被当成注释跳掉，否则守卫整个空转");
    }

    // ==================== 机械 ====================

    private record Finding(String where, String fileName, int line, String text) {
    }

    private record Scanned(String where, String fileName, List<String> lines) {
    }

    private static List<Finding> findings(Pattern pattern, Scanned file) {
        List<Finding> all = new ArrayList<>();
        int no = 0;
        for (String line : file.lines()) {
            no++;
            if (isComment(line)) {
                continue;
            }
            if (pattern.matcher(line).find()) {
                all.add(new Finding(file.where(), file.fileName(), no, line.trim()));
            }
        }
        return all;
    }

    private static int count(Pattern pattern, Scanned file) {
        return findings(pattern, file).size();
    }

    /**
     * 🔴 只认<b>整行</b>是注释的那三种形状（{@code *} / {@code //} / {@code /*}），
     * 不解析块注释的起止
     *
     * <p>够用而且不会假绿：本仓的 javadoc 一律每行以 {@code *} 开头，
     * 而字段声明与方法调用永远不在 {@code *} 开头的那一行上。
     * 行尾注释（{@code foo(); // bar}）不在跳过之列 ——
     * 那种形状里出现一次 {@code casReviewMode} 同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    /**
     * 递归列出 {@code dir} 下所有文件名以 {@code suffix} 结尾的 {@code .java}
     *
     * <p>🔴 目录不存在就<b>大声报错</b>：静默返回空集等于那一棵树从此无人看守，
     *    而两条禁令在它上面自动全绿 —— 那比红更难发现
     */
    private static List<Scanned> filesEndingWith(String dir, String suffix) {
        Path root = repoRoot().resolve(dir);
        assertTrue(Files.isDirectory(root), "扫描域目录不存在：" + root.toAbsolutePath());
        List<Path> matched = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(suffix))
                    .sorted()
                    .forEach(matched::add);
        } catch (IOException e) {
            return fail("走不动 " + root.toAbsolutePath() + "：" + e);
        }
        List<Scanned> files = new ArrayList<>(matched.size());
        for (Path file : matched) {
            String relative = repoRoot().relativize(file).toString().replace('\\', '/');
            files.add(new Scanned(relative, file.getFileName().toString(),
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
     * <p>🔴 这一份是从 {@code QlzgReportLifecycleDisciplineGuardTest} 抄来的第 <b>七</b> 份拷贝。
     * 抄而不是抽公共类，理由与前六份一致：它只被测试用，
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
