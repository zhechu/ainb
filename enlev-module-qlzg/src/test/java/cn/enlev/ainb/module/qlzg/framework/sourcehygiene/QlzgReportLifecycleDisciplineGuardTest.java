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
 * 报告<b>生命周期</b>的源码纪律 —— §9.4 状态机的三条，加 §11.18.2 的一条
 *
 * <h3>为什么这四条要扫源码，而不是靠跑测试</h3>
 * 四条的共同点是<b>违反它们的时候，现有的测试全绿</b>：
 * <ul>
 *   <li>{@code mode} 多一个 setter 调用点：M0 报告的 {@code token_cost} 仍是 0，
 *       D2 那句 SQL 仍然查得出来 —— 直到有人把一份报告从 M0 改成 M2，
 *       而那次改动<b>不经过任何闸</b>（{@code mode} 决定的是「这份报告花了多少钱」，
 *       事后改它等于改账）；</li>
 *   <li>状态枚举里多一个 {@code CANCELLED}：没有任何一条路径会走到它，
 *       测试全绿 —— 而 §11.18.2 说的「{@code INTERRUPTED}（可续跑）与
 *       {@code CANCELLED}（不再跑）绝不能合并」这条纪律，
 *       在报告层最便宜的兑现方式就是<b>两个都不要有</b>；一旦有了，
 *       下一个人会把「中止」写成 {@code CANCELLED}，于是重启后自动续跑
 *       会重跑一个被<b>显式取消</b>过的任务 —— 那是最恶劣的一类事故；</li>
 *   <li>某个 ReqVO 里多一个 {@code status} 字段：所有现有请求都不带它，
 *       Jackson 忽略未知属性，测试全绿 —— 而从那一刻起
 *       「闸 C 拦不拦得住」取决于<b>前端愿不愿意发那一格</b>；</li>
 *   <li>Controller 里注入一个 Mapper 直接改 {@code status}：编译过、跑得过，
 *       而 §9.4 纪律 3 那句「状态迁移的唯一入口是 Service 层的一个方法」
 *       给出的理由正是「闸 C / 闸 D 就挂在这个方法里」——
 *       绕开它就绕开了闸。</li>
 * </ul>
 *
 * <h3>🔴 ReqVO 那一份扫描域是<b>目录通配</b>，不是逐文件列出</h3>
 * 与 {@code QlzgComposePathDisciplineGuardTest} 相反：那边扫的是「成文路径」这一条
 * <b>固定</b>的调用链，多一个文件就要人判断它在不在链上；
 * 这边扫的是「凡是可以被前端提交的形状」，而<b>新增一个 ReqVO 恰恰是最需要被看守的时刻</b>。
 * 逐文件列出的话，下一个人加了 {@code QlzgReportBatchFinalizeReqVO} 而忘了改清单，
 * 守卫就在<b>唯一新增的那一处风险</b>上自动全绿。
 *
 * <h3>🔴 只扫{@code import} 行与<b>代码</b>行，注释整行跳过</h3>
 * {@code QlzgReportCreateReqVO} 的类注释里正逐条写着
 * 「{@code reportNo} / {@code status} / {@code mode} / {@code reviewModeEffective} 四项<b>不收</b>」——
 * 那是在<b>解释这条禁令</b>。不跳注释的话守卫会红在解释规则的那段文字上，
 * 而一个恒红的守卫会被下一个人连同规则一起删掉。
 *
 * @author 走进新时代
 */
class QlzgReportLifecycleDisciplineGuardTest {

    private static final String MODULE = "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/";

    /** 状态机的实现与它的 HTTP 面 */
    private static final String SERVICE_IMPL = MODULE + "service/report/QlzgReportServiceImpl.java";
    private static final String CONTROLLER = MODULE + "controller/admin/report/QlzgReportController.java";
    private static final String STATUS_ENUM = MODULE + "enums/QlzgReportStatusEnum.java";
    private static final String REPORT_DO = MODULE + "dal/dataobject/report/QlzgReportDO.java";

    /** {@code controller/admin/report/vo/} 下全部 {@code *ReqVO.java}，见类注释「目录通配」那一段 */
    private static final String REQ_VO_DIR = MODULE + "controller/admin/report/vo/";

    /**
     * 🔴 {@code mode} 的<b>唯一</b>合法写入点是 {@code createReport}
     *
     * <p>{@code QlzgReportDO} 的类注释承诺了这条强制，承诺的兑现点就是本守卫。
     * 用守卫而不是用「不写更新入口」来守，是因为「没有入口」是一条
     * <b>会被下一个需求打破</b>的现状（「加个改档位的下拉框」听起来无害），
     * 而守卫会在它被打破的那一刻变红
     */
    private static final Pattern SET_MODE = Pattern.compile("\\.setMode\\s*\\(");

    /**
     * §11.18.2：{@code INTERRUPTED}（可续跑）与 {@code CANCELLED}（不再跑）
     * <b>绝不能合并</b>。报告层的兑现方式是两个都不要有 ——
     * 没有的地方就没有可合并的东西
     */
    private static final Pattern FORBIDDEN_REPORT_STATE = Pattern.compile(
            "\\b(?:CANCELLED|INTERRUPTED|CANCELED)\\b");

    /**
     * 🔴 服务端算出来或服务端写出来的列，一个都不许出现在任何 ReqVO 里
     *
     * <p>逐个的理由：
     * <ul>
     *   <li>{@code status}：§9.4 纪律 3。收它等于让前端决定「这份报告算不算已定稿」，
     *       而闸 C 挂在那条边上；</li>
     *   <li>{@code mode} / {@code tokenCost}：D2 的判据是一句 SQL
     *       （{@code mode='M0' AND token_cost=0}）。收它等于让被审计的一方
     *       自己填审计结论；</li>
     *   <li>{@code reviewModeEffective} / {@code gateCBypassed}：§11.9.2 说这一格
     *       在<b>创建那一刻</b>由三级配置解析而来、之后永不随配置变 ——
     *       收它就变成了「每次请求都可以重新选档位」；</li>
     *   <li>{@code composeStale}：客户端能把这一列写回 0，就能拿一份陈旧的 docx
     *       过定稿那道闸，而那道闸的存在理由正是「交付物必须与事实源一致」；</li>
     *   <li>{@code placeholderRemaining}：它是成文时<b>扫渲染产物</b>数出来的，
     *       收它等于让前端替闸 B 打分；</li>
     *   <li>{@code reportNo}：R04 的唯一性判据含作废行，号是发号器给的、永不复用。
     *       收它就等于允许「把一份报告顶到另一个号上」；</li>
     *   <li>{@code versionNo} / {@code currentVersionId}：{@code version_no} 在
     *       {@code markDraft} 里自增（理由见那个方法的注释：版本行要用它满足
     *       {@code uk_report_version}），收它就会让两次退回修订撞在同一个版本号上；</li>
     *   <li>{@code finalizedAt} / {@code voidedAt} / {@code voidedBy}：三个都是
     *       责任锚点。《资产评估法》第二十六条问的是「谁、什么时候」，
     *       收它等于允许「把三年前张三的定稿记到这一份上」。</li>
     * </ul>
     *
     * <p>⚠️ {@code voidReason} <b>不在</b>禁列里：它是作废时<b>必须</b>由人写的那一格
     * （{@code QlzgReportVoidReqVO}），与 {@code changeSummary} 同类 ——
     * 服务端算不出「为什么作废」
     */
    private static final Pattern SERVER_OWNED_FIELD = Pattern.compile(
            "^\\s*(?:private|protected|public)\\s+[\\w.<>,\\[\\]\\s]+\\s+"
                    + "(status|mode|tokenCost|reviewModeEffective|gateCBypassed|composeStale"
                    + "|placeholderRemaining|reportNo|versionNo|currentVersionId"
                    + "|finalizedAt|voidedAt|voidedBy)\\s*[;=]");

    /**
     * §9.4 纪律 3 的<b>物理</b>兜底：Controller 手里连 Mapper 都没有
     *
     * <p>比「不许调 {@code setStatus}」更强的一条：没有 Mapper 就没有第二条写路径，
     * 而 {@code setStatus} 那种写法本来也拦不住
     * {@code reportMapper.update(new LambdaUpdateWrapper<>()…)}
     */
    private static final Pattern MAPPER_IN_CONTROLLER = Pattern.compile(
            "^\\s*import\\s+cn\\.enlev\\.ainb\\.module\\.qlzg\\.dal\\.mysql\\.|\\bMapper\\b");

    /** 状态迁移的三条边，各自只有一个物理写入口 */
    private static final Pattern TRANSITION_WRITES = Pattern.compile(
            "reportMapper\\.(?:markFinalized|markDraft|markVoided)\\s*\\(");

    // ==================== 禁令 ====================

    @Test
    @DisplayName("§9.4：mode 只能被写一次，就在 createReport 里 —— 事后改档位等于改账，而 D2 的判据是一句 SQL")
    void modeIsWrittenExactlyOnceInCreateReport() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : List.of(source(SERVICE_IMPL), source(CONTROLLER), source(REPORT_DO))) {
            hits.addAll(findings(SET_MODE, file));
        }
        assertEquals(1, hits.size(), () -> report(
                "mode 决定的是「这份报告花了多少钱」，事后改它不经过任何闸",
                hits,
                "档位是【创建那一刻】由机构配置解析出来的，之后不变（与 reviewModeEffective 同一条纪律）。"
                        + "要换档位就新建一份报告 —— 那一份的 token_cost 从 0 开始记"));

        Finding only = hits.get(0);
        assertEquals("QlzgReportServiceImpl.java", only.fileName(),
                "唯一那一处应当在 Service 实现里，而不是 Controller / DO");
        assertEquals("createReport", only.method(),
                "唯一那一处应当在 createReport 里。挪到别的方法（尤其是任何一个 update 方法）"
                        + "就等于开了一条「事后改档位」的路径");
    }

    @Test
    @DisplayName("§11.18.2：报告状态枚举里没有 CANCELLED 也没有 INTERRUPTED —— 「两个状态绝不能合并」最便宜的兑现方式是两个都不要有")
    void reportStatusEnumHasNeitherCancelledNorInterrupted() {
        Scanned file = source(STATUS_ENUM);
        List<Finding> hits = findings(FORBIDDEN_REPORT_STATE, file);
        assertTrue(hits.isEmpty(), () -> report(
                "INTERRUPTED 是「可续跑」、CANCELLED 是「不再跑」，合并它们的表现是"
                        + "重启后自动续跑重跑了一个被【显式取消】过的任务 —— 最恶劣的一类事故",
                hits,
                "报告层两个都不要有：§11.18.2 说的「退回 DRAFT，不是 CANCELLED」在这里是"
                        + "【结构性】成立的，因为压根没有那个取值可退。"
                        + "🔴 任务层那两个状态属于 QlzgTaskStatusEnum，随 I11 的批量中断一起用，"
                        + "而 I11 要【新加】CANCELLED（现在也没有），不许复用 INTERRUPTED"));

        String code = file.code();
        assertTrue(code.contains("DRAFT(") && code.contains("FINALIZED(") && code.contains("VOIDED("),
                "MVP 主干的三个取值应当都在（DRAFT / FINALIZED / VOIDED）—— "
                        + "读不到它们说明扫描域认错了文件，上面那条禁令是假绿");
    }

    @Test
    @DisplayName("§9.4 纪律 3：服务端算出来的列一个都不许出现在任何 ReqVO 里 —— 否则「闸 C 拦不拦」取决于前端愿不愿意发那一格")
    void noServerOwnedColumnInAnyRequestVo() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : requestVos()) {
            hits.addAll(findings(SERVER_OWNED_FIELD, file));
        }
        assertTrue(hits.isEmpty(), () -> report(
                "这些列要么是服务端算出来的（reportNo / placeholderRemaining / versionNo），"
                        + "要么是责任锚点（finalizedAt / voidedBy），"
                        + "要么是审计判据本身（mode / tokenCost / reviewModeEffective / composeStale）",
                hits,
                "把它从 ReqVO 上摘掉。判据写在 SERVICE_OWNED_FIELD 的注释里，逐列一条。"
                        + "🔴 需要人写的那两格（voidReason / changeSummary）不在禁列里，"
                        + "别把它们一起摘了"));
    }

    @Test
    @DisplayName("§9.4 纪律 3：Controller 手里连 Mapper 都没有 —— 状态迁移的三条边只有 Service 那三个方法能走")
    void controllerHoldsNoMapperAndWritesNoStatus() {
        Scanned file = source(CONTROLLER);
        List<Finding> hits = findings(MAPPER_IN_CONTROLLER, file);
        assertTrue(hits.isEmpty(), () -> report(
                "纪律 3 的理由是「闸 C / 闸 D 就挂在这个方法里」—— 绕开 Service 就绕开了闸",
                hits,
                "Controller 只调 QlzgReportService 的三个方法（finalizeReport / reopenForRevision / "
                        + "voidReport）。要读数据就加一个 Service 方法，不要在 Controller 里注入 Mapper"));

        assertTrue(findings(TRANSITION_WRITES, source(SERVICE_IMPL)).size() == 3,
                "Service 实现里应当正好有三处迁移写入（markFinalized / markDraft / markVoided 各一处）—— "
                        + "多一处就是有一条边绕开了枚举的 canTransitionTo，"
                        + "少一处就是那条边根本没实现（而接口上有它）");
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且 ReqVO 那一份是目录通配（新增一个 ReqVO 会自动进扫描域）")
    void scanDomainIsNotVacuous() {
        List<Scanned> reqVos = requestVos();
        assertTrue(reqVos.size() >= 4,
                "report/vo 下应当至少有 4 个 ReqVO（create / field-save / phrase-insert / finalize / void）—— "
                        + "扫到 " + reqVos.size() + " 个说明通配没生效，那条禁令是假绿");
        List<String> names = reqVos.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains("QlzgReportFinalizeReqVO.java")
                        && names.contains("QlzgReportVoidReqVO.java"),
                "I4-e 新加的两个 ReqVO 不在扫描域里");
        assertFalse(names.contains("QlzgReportRespVO.java"),
                "RespVO 不该进扫描域：它【就要】声明 status（那是给前端看的），"
                        + "扫进来守卫会红在唯一正确的那一处上");

        assertTrue(source(SERVICE_IMPL).code().contains("finalizeReport"),
                "Service 实现里读不到 finalizeReport —— 扫描域认错了文件");
    }

    @Test
    @DisplayName("自检 —— 四个探测器各自仍抓得住它们要抓的东西（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        report.setMode(\"M2\");",
                "    CANCELLED(\"CANCELLED\", \"已取消\"),",
                "    private String status;",
                "    private BigDecimal tokenCost = BigDecimal.ZERO;",
                "    private Long voidedBy;",
                "import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;",
                "        reportMapper.markFinalized(id, now);",
                ""));
        assertEquals(1, count(SET_MODE, synthetic));
        assertEquals(1, count(FORBIDDEN_REPORT_STATE, synthetic));
        assertEquals(3, count(SERVER_OWNED_FIELD, synthetic),
                "status / tokenCost / voidedBy 三种类型形状都要抓到");
        assertEquals(1, count(MAPPER_IN_CONTROLLER, synthetic),
                "🔴 只数 import 那一行：字段声明行里的 Mapper 也算，"
                        + "但本合成样本刻意只放一处，免得把「探测器数得对不对」和「样本写了几处」混在一起");
        assertEquals(1, count(TRANSITION_WRITES, synthetic));
    }

    @Test
    @DisplayName("自检 —— 注释行一律跳过：解释禁令的那段文字不该触发禁令")
    void commentsAreSkipped() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * 🔴 {@code reportNo} / {@code status} / {@code mode} / {@code reviewModeEffective} 四项【不收】",
                " * INTERRUPTED 与 CANCELLED 绝不能合并 —— 这句是纪律本身，不是违反",
                "   // report.setMode(\"M2\");",
                "    private String title;"));
        assertEquals(0, count(SERVER_OWNED_FIELD, synthetic));
        assertEquals(0, count(FORBIDDEN_REPORT_STATE, synthetic));
        assertEquals(0, count(SET_MODE, synthetic));
        assertFalse(isComment("    private String status;"),
                "真的字段声明不能被当成注释跳掉，否则守卫整个空转");
    }

    @Test
    @DisplayName("自检 —— 归属方法认得出来：setMode 那一行往上找到的第一个四空格缩进的 { 行就是它的宿主")
    void enclosingMethodIsResolved() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "    @Override",
                "    public Long createReport(Long subjectId, Long templateId) {",
                "        QlzgReportDO report = new QlzgReportDO();",
                "        report.setMode(QlzgWorkModeEnum.M0.getMode());",
                "        return report.getId();",
                "    }",
                "",
                "    private void updateSomething(QlzgReportDO report) {",
                "        report.setMode(\"M2\");",
                "    }"));
        List<Finding> hits = findings(SET_MODE, synthetic);
        assertEquals(2, hits.size());
        assertEquals("createReport", hits.get(0).method());
        assertEquals("updateSomething", hits.get(1).method(),
                "认不出宿主方法的话，「mode 只能写在 createReport 里」这条就退化成了"
                        + "「mode 只能被写一次」—— 后者会放过「挪到另一个方法里写一次」");
    }

    // ==================== 机械 ====================

    private record Finding(String where, String fileName, int line, String text, String method) {
    }

    private record Scanned(String where, String fileName, List<String> lines) {
        String code() {
            return String.join("\n", lines);
        }
    }

    /** 四空格缩进、以 {@code {} 结尾、带括号 —— 本仓的方法签名一律是这个形状 */
    private static final Pattern METHOD_SIGNATURE = Pattern.compile(
            "^ {4}(?:public|protected|private)\\b.*\\(.*\\{\\s*$");

    private static final Pattern METHOD_NAME = Pattern.compile(
            "^ {4}(?:public|protected|private)\\s+(?:static\\s+|final\\s+|synchronized\\s+)*"
                    + "[\\w.<>,\\[\\]\\s]+?\\s+(\\w+)\\s*\\(");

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
                java.util.regex.Matcher m = METHOD_NAME.matcher(line);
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

    /**
     * 🔴 只认<b>整行</b>是注释的那三种形状（{@code *} / {@code //} / {@code /*}），
     * 不解析块注释的起止
     *
     * <p>够用而且不会假绿：本仓的 javadoc 一律每行以 {@code *} 开头，
     * 而字段声明与 {@code import} 永远不在 {@code *} 开头的那一行上。
     * 行尾注释（{@code foo(); // bar}）不在跳过之列 ——
     * 那种形状里出现一次 {@code setMode} 同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    private static Scanned source(String relative) {
        Path file = repoRoot().resolve(relative);
        // 🔴 读不到就大声报错：静默跳过等于那个文件从此无人看守，
        //    而四条禁令在它上面自动全绿 —— 那比红更难发现
        assertTrue(Files.isRegularFile(file),
                "扫描域里的文件不存在：" + file.toAbsolutePath()
                        + "。改名或挪走时必须同步改本守卫顶部的常量");
        return new Scanned(relative, relative.substring(relative.lastIndexOf('/') + 1),
                List.of(readText(file).split("\n", -1)));
    }

    /** {@code report/vo/} 下全部 {@code *ReqVO.java}，见类注释「目录通配」那一段 */
    private static List<Scanned> requestVos() {
        Path dir = repoRoot().resolve(REQ_VO_DIR);
        assertTrue(Files.isDirectory(dir), "ReqVO 目录不存在：" + dir.toAbsolutePath());
        List<String> relatives = new ArrayList<>();
        try (Stream<Path> children = Files.list(dir)) {
            children.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith("ReqVO.java"))
                    .sorted()
                    .forEach(name -> relatives.add(REQ_VO_DIR + name));
        } catch (IOException e) {
            return fail("列不出 " + dir.toAbsolutePath() + "：" + e);
        }
        List<Scanned> files = new ArrayList<>(relatives.size());
        for (String relative : relatives) {
            files.add(source(relative));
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
     * <p>🔴 这一份是从 {@code QlzgCalcPathDisciplineGuardTest} 抄来的第 <b>六</b> 份拷贝。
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
        sb.append(why).append("\n");
        for (Finding finding : findings) {
            sb.append("  ").append(finding.where()).append(':').append(finding.line())
                    .append("  [").append(finding.method()).append("]  ")
                    .append(finding.text()).append('\n');
        }
        sb.append("怎么改：").append(howToFix);
        return sb.toString();
    }

}
