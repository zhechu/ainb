package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 测试 <b>#31</b> {@code ModuleAssemblyDisciplineTest} —— §19.3 清单第 31 条
 *
 * <p>🔴 这是<b>架构测试</b>，不是业务测试：它一条业务行为都不跑，
 * 断的全是「代码与 DDL 的形状」。理由是 §2.6 那三条缺陷<b>都不改变今天的输出</b>：
 * <ul>
 *   <li>一张表漏归组 → 标准形态下一切正常，客户按退化形态精简 schema 时少建一张 →
 *       <b>部署当场</b>报「表不存在」（V5 判据①的原话）；</li>
 *   <li>{@code service} 里多一处读配置字符串 → 功能照跑，只是「关掉模块」从
 *       一个装配层的事实变成散落各处的 {@code if}，而 {@code if} 会漏；</li>
 *   <li>{@code qlzg_review_waiver} 从 {@code core} 挪到 {@code review} →
 *       编译、启动、标准形态下的全部测试都是绿的，而退化形态下
 *       <b>一张报告都建不出来</b>（{@code resolveDegradedReviewMode} 找不到那张表）。</li>
 * </ul>
 * 三者的共同点是<b>在开发机上永远看不出来</b>，所以只能是静态的。
 *
 * <h3>🔴 每条扫源码的断言都要自带「不空转」与「仍抓得住」两个证明</h3>
 * 扫描类断言有两种失败：<b>红了</b>与<b>假绿</b>（扫描域悄悄变空、正则被简化）。
 * 后者更危险，它长得跟「一切正常」一模一样。见 {@link #scanDomainIsNotVacuous()}
 * 与 {@link #detectorsStillCatchWhatTheyWereWrittenFor()}
 *
 * <h3>⚠️ 判据①比 V5 的字面多断了一个方向</h3>
 * 清单原文只说「不许有孤儿表、不许两个模块抢同一张表」。
 * 「两个模块抢同一张表」其实<b>已经</b>由 {@link QlzgModuleEnum} 的静态块在类初始化时抛
 * （{@code TABLE_OWNER} 那段），所以这里补的是<b>第三个</b>方向：
 * <b>被认领了却哪儿都没有的表</b>（{@link #everyClaimedTableActuallyExistsSomewhere()}）。
 * 它的后果与孤儿表一样是「部署当场报表不存在」，只是发生在另一侧：
 * {@code tablesOf(...)} 是部署脚本「该建哪些表」的唯一答案，
 * 里面混进一个不存在的表名，脚本就会去建一张<b>没有 DDL</b> 的表 ——
 * 而那件事在 MySQL 里是静默跳过的（脚本按表名过滤，不匹配就不建）
 *
 * @author 走进新时代
 */
class ModuleAssemblyDisciplineTest {

    /** 判据②的扫描域。🔴 相对仓库根，与 {@code QlzgCalcPathDisciplineGuardTest} 同一套认法 */
    private static final String SERVICE_PACKAGE =
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service";

    /** 全模块扫描域。判据②的加强版与判据④都用它 */
    private static final String MODULE_MAIN =
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg";

    /** 判据①的第二个来源：增量 DDL 脚本 */
    private static final String SQL_UPDATE_DIR = "sql/mysql/update";

    /** 开关唯一允许出现的那个包（§2.6.3 第 2 条：装配层） */
    private static final String ASSEMBLY_PACKAGE = "framework/modules/";

    /**
     * 判据②：读配置字符串的那一种写法
     *
     * <p>🔴 只认 {@code modules.contains} 这一个字面量，与 V5 判据②的原话逐字一致
     * （{@code grep -rn "modules.contains"}）。刻意<b>不</b>放宽成
     * 「任何读 {@code QlzgModuleProperties} 的地方」：
     * {@code isEnabled(...)} 是那个类的公开方法，放宽会把
     * {@code QlzgMenuVisibilityCustomizer}（§2.6.3 第 3 条点名的菜单过滤器，
     * 它<b>只能</b>问配置，因为菜单是 {@code system_menu} 里的一行数据、没有 Bean 可问）
     * 一起报出来 —— 而红得没道理的守卫会被下一个人删掉，连同它守的规则一起
     */
    private static final Pattern MODULES_CONTAINS = Pattern.compile("modules\\.contains");

    /** 判据①：DO 上的表名 */
    private static final Pattern TABLE_NAME_ANNOTATION = Pattern.compile(
            "@TableName\\s*\\(\\s*(?:value\\s*=\\s*)?\"(qlzg_[A-Za-z0-9_]+)\"");

    /**
     * 判据①：DDL 里的表名
     *
     * <p>🔴 反引号<b>可选</b>而不是必须：脚本里一律写 {@code CREATE TABLE `qlzg_x`}，
     * 但把反引号写成必须的话，将来有人写一条不带反引号的 {@code CREATE TABLE}
     * 就会<b>静默地</b>不被扫到 —— 那张表于是同时从两个来源里消失，
     * 判据①的「孤儿表」检查也跟着失效（它检查的是「扫到的表有没有人认领」，
     * 扫不到就无从检查）
     */
    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?`?(qlzg_[A-Za-z0-9_]+)`?",
            Pattern.CASE_INSENSITIVE);

    /** 判据④：Spring 的 stereotype 注解（写在行首，与 {@code @QlzgModuleGate} 同一层） */
    private static final Pattern STEREOTYPE = Pattern.compile(
            "^@(?:Service|Component|RestController|Repository|Configuration)\\b", Pattern.MULTILINE);

    /** 判据④：门控注解，连它认领的模块一起抓出来 */
    private static final Pattern MODULE_GATE =
            Pattern.compile("@QlzgModuleGate\\s*\\(\\s*QlzgModuleEnum\\.(\\w+)\\s*\\)");

    /**
     * 判据⑤的扫描域：四种形态的部署脚本（§2.6.5 交付物表第 ② 行）
     *
     * <p>🔴 这份脚本里有一批<b>机器可读</b>的常量（四个预设名、每个预设的模块清单、
     * 全部模块码、以及「MVP 期一个门控 Bean 都没有」的那几个模块）。
     * 它们是 {@link QlzgModulePresets} 与 {@link QlzgModuleEnum} 的<b>第二份拷贝</b>，
     * 而第二份拷贝只有两种下场：<b>被看守</b>或者<b>漂开</b>。
     * 漂开的表现很具体 —— 脚本按那份清单判「是不是退化形态」，判错的方向是
     * 「该提醒交付现场去跑脚本 30 的时候没提醒」，而没跑脚本 30 的退化形态
     * 一份报告都建不出来（{@code DEGRADED_REVIEW_WAIVER_MISSING}）。
     *
     * <p>⚠️ 于是这里<b>不</b>要求「消除重复」：脚本要能 {@code --list}、要能算退化形态、
     * 要能拦拼写错误，就得知道这些名字。要求的是「重复必须被看守」
     */
    private static final String FORM_SCRIPT = "script/shell/qlzg-form.sh";

    /** 判据⑤：脚本里的四个预设名（bash 数组） */
    private static final Pattern FORM_NAMES_ARRAY =
            Pattern.compile("^FORM_NAMES=\\(([^)]*)\\)", Pattern.MULTILINE);

    /** 判据⑤：脚本里每个预设展开成的模块清单 */
    private static final Pattern FORM_MODULES =
            Pattern.compile("^FORM_(\\w+)_MODULES=\"([^\"]*)\"", Pattern.MULTILINE);

    /** 判据⑤：脚本认的全部模块码（只用于拦自定义组合里的拼写错误） */
    private static final Pattern ALL_MODULE_CODES =
            Pattern.compile("^ALL_MODULE_CODES=\\(([^)]*)\\)", Pattern.MULTILINE);

    /** 判据⑤：脚本声称「MVP 期一个门控 Bean 都没有」的那些模块 */
    private static final Pattern SHELL_MODULES =
            Pattern.compile("^SHELL_MODULES=\\(([^)]*)\\)", Pattern.MULTILINE);

    /**
     * 判据④要扫的包 —— 全是「装了才存在」的模块的宿主包
     *
     * <p>🔴 {@code engine/operator} 是<b>混</b>的：{@code RealEstateComparableSelector}
     * 归 CASE，另三个归 CALC（它选的是可比案例，是案例库在测算路径上的投影）。
     * 所以判据④只断「这个包里的 stereotype 都挂了门控」，
     * <b>不</b>断「这个包里的 stereotype 挂的是同一个模块」—— 后者是假的
     */
    private static final List<String> GATED_PACKAGES = List.of(
            "service/calculation", "service/caseinfo", "service/review", "service/reviewrule",
            "engine/operator", "engine/rule", "engine/valuation", "framework/excel",
            "controller/admin/calculation", "controller/admin/caseinfo",
            "controller/admin/review", "controller/admin/reviewrule");

    /**
     * 判据④的豁免：在门控包里、却是 <b>CORE</b> 的 stereotype
     *
     * <p>🔴 判据是<b>文件名</b>，不是路径也不是行号：路径重构会让豁免失效，
     * 而失效的方向是<b>假绿</b>（豁免了一个不再存在的位置，于是新出现在那里的真违规被放过）。
     * {@link #everyReviewedUngatedClassStillExists()} 要求每一条都<b>仍然对得上一个文件</b>
     */
    private static final List<Reviewed> REVIEWED_UNGATED = List.of(
            new Reviewed("QlzgReviewWaiverServiceImpl.java", QlzgModuleEnum.CORE,
                    "§2.6.2 的反直觉归组，也就是判据③钉的那件事：这张表记的是「为什么没跑复核」，"
                            + "它必须在复核模块不存在时也活着。REPORT_ONLY 在部署初始化时写一行 ORG 级记录"
                            + "（脚本 qlzg-30），而 resolveDegradedReviewMode 要靠它回答"
                            + "「这个机构的报告为什么一份复核记录都没有」。"
                            + "挂上 @QlzgModuleGate(REVIEW) 的话，退化形态下这张表还在、写它的 Bean 没了，"
                            + "于是 D17 ② 直接失败"),
            new Reviewed("QlzgExtColumnExporter.java", QlzgModuleEnum.CORE,
                    "扩展字段的动态列导出，服务的是 project / subject / client / material 四个宿主，"
                            + "四个全是 CORE（qlzg_field_def 也在 CORE 的表清单里）。"
                            + "它物理上落在 framework/excel 只是与另三个导出器做邻居，"
                            + "而另三个（QlzgCalcSheetExporter / QlzgCaseImportParser / "
                            + "QlzgCaseImportTemplateWriter）各自属 CALC / CASE"));

    // ==================== 判据①：每张表被恰好一个模块认领 ====================

    @Test
    @DisplayName("#31 ①：扫到的每一张 qlzg_* 表都有人认领，没有孤儿表")
    void everyScannedTableIsClaimed() {
        Set<String> scanned = scannedTables();
        Set<String> orphans = new TreeSet<>(scanned);
        orphans.removeAll(QlzgModuleEnum.allTables());
        assertTrue(orphans.isEmpty(), () -> """
                🔴 这些表存在于代码或 DDL 里，却没有任何模块认领它们：%s

                后果（V5 判据①的原话）：客户按退化形态精简 schema 时少建这一张表，
                部署当场报「表不存在」。而 QlzgModuleEnum#tablesOf(Set) 是部署脚本
                「该建哪些表」的【唯一】答案 —— 它答不出来的表，就没有人建。

                改法：去 QlzgModuleEnum 里给对应模块的表清单加上它。
                ⚠️ 归组的判据不只是语义，还有「写它的 Bean 属哪个模块」：
                qlzg_param_snapshot 就是因此归 CORE 而不归 CALC 的
                （写它的 QlzgParamSnapshotServiceImpl 在 core 的包里、不挂门控，
                表若跟着 calc 走就会出现「Bean 在、表不在」，那是半张表状态里最难认的一种，
                因为它只在第一次写快照时才炸）。
                🔴 一张表只能归一个模块：两个模块抢同一张表会在 QlzgModuleEnum 的静态块里抛。""".formatted(orphans));
    }

    @Test
    @DisplayName("#31 ①（补的反方向）：被认领的每一张表都真的存在于代码或 DDL 里")
    void everyClaimedTableActuallyExistsSomewhere() {
        Set<String> scanned = scannedTables();
        Set<String> phantoms = new TreeSet<>(QlzgModuleEnum.allTables());
        phantoms.removeAll(scanned);
        assertTrue(phantoms.isEmpty(), () -> """
                🔴 这些表被 QlzgModuleEnum 认领了，却在 DO 与 DDL 脚本里都找不到：%s

                后果与孤儿表同形，只是发生在另一侧：tablesOf(...) 会把这个名字交给部署脚本，
                而脚本按表名过滤 CREATE TABLE，不匹配就【静默跳过】—— 于是「该建的表」清单里
                有一张压根没有 DDL 的表，谁都不会报错，直到某个功能第一次去查它。

                改法：要么补上 DDL（新加一个编号的增量脚本，🔴 不许回头改已经跑过的那一份），
                要么把它从 QlzgModuleEnum 的表清单里摘掉（如果它本来就是写错了的名字）。""".formatted(phantoms));
    }

    // ==================== 判据②：service 下 modules.contains 零命中 ====================

    @Test
    @DisplayName("#31 ②：service 包下 modules.contains 字面量零命中（开关只许在装配层）")
    void servicePackageNeverReadsTheModulesConfigString() {
        List<Finding> findings = new ArrayList<>();
        for (Scanned file : sourcesUnder(SERVICE_PACKAGE)) {
            findings.addAll(match(file, MODULES_CONTAINS));
        }
        assertTrue(findings.isEmpty(), () -> report("""
                🔴 §2.6.3 第 2 条：开关必须落在【装配层】，不是业务层。
                业务代码问「这个模块在不在」，问的必须是 ObjectProvider<XxxService> 能不能取到 Bean，
                而不是 enlev.qlzg.modules 这个配置字符串。

                为什么这条这么要紧：@Autowired(required = false) 与「读配置字符串」都会【掩盖】装配错误 ——
                模块该装而没装上时，前者的表现是功能静默降级、后者的表现是 if 分支走偏，
                两者都不报错。而问 Bean 存在性时，装配写错会在启动期炸，炸在正确的那一层。""",
                findings,
                """
                把 if (properties.isEnabled(REVIEW)) 换成 ObjectProvider<QlzgReviewModeResolver>，
                用 provider.getIfAvailable() 判存在性。
                🔴 局部变量沿用被删掉的字段名（X x = xProvider.getIfAvailable();），
                方法体其余部分一个字都不用改。
                ⚠️ 注释里提到 modules.contains 是【允许】的（本守卫剔掉注释再扫），
                所以不必为了通过它去改写解释规则的那段文字"""));
    }

    @Test
    @DisplayName("#31 ②（加强）：整个模块里，只有 framework/modules 这一个包能读配置字符串")
    void onlyTheAssemblyPackageReadsTheModulesConfigString() {
        List<Finding> findings = new ArrayList<>();
        for (Scanned file : sourcesUnder(MODULE_MAIN)) {
            if (file.where().contains(ASSEMBLY_PACKAGE)) {
                continue;
            }
            findings.addAll(match(file, MODULES_CONTAINS));
        }
        assertTrue(findings.isEmpty(), () -> report(
                "🔴 §2.6.3：开关只许出现在 framework/ 的 @Conditional* 与菜单过滤器里。"
                        + "菜单过滤器（QlzgMenuVisibilityCustomizer）也在 framework/modules 下，"
                        + "所以这条的例外集合就是那一个包",
                findings,
                "同上：改问 Bean 存在性。如果这是一处【新的】合法例外"
                        + "（例如又出现了一个只能问配置的场景），把它挪进 framework/modules，"
                        + "并在 QlzgModuleProperties 的类注释里把「运行期需要它的三处」改成四处"));
    }

    // ==================== 判据③：qlzg_review_waiver 归 core ====================

    @Test
    @DisplayName("#31 ③：qlzg_review_waiver 与 qlzg_review 归 core，不归 review")
    void reviewWaiverBelongsToCoreNotReview() {
        // 🔴 两张表一起断，而不只断清单点名的那一张：qlzg_review（复核结论）同样要在
        //    复核模块不存在时活着 —— 退化形态下报告定稿仍然要往它写一行
        //    「passed = NULL、gate_c_mode = OFF、total_rules = 0」（测试 #34 判据②），
        //    而写它的是 core 的 QlzgReportServiceImpl
        assertEquals(QlzgModuleEnum.CORE, QlzgModuleEnum.ownerOf("qlzg_review_waiver"), """
                🔴 §2.6.2 的反直觉归组被改掉了。这张表记的是「为什么没跑复核」，
                它必须在复核模块【不存在】时也活着：REPORT_ONLY 在部署初始化时
                写一行 ORG 级记录（脚本 qlzg-30），D17 ② 要的就是那一行。
                归到 review 的话，退化形态下这张表不会被建，
                而 resolveDegradedReviewMode 会抛 DEGRADED_REVIEW_WAIVER_MISSING ——
                一份报告都建不出来""");
        assertEquals(QlzgModuleEnum.CORE, QlzgModuleEnum.ownerOf("qlzg_review"), """
                🔴 qlzg_review 与 qlzg_review_waiver 是同一类东西：
                退化形态下报告定稿仍然要往它写一行「没跑过复核」的结论
                （passed = NULL、gate_c_mode = OFF、total_rules = 0，测试 #34 判据②），
                而写它的是 core 的 QlzgReportServiceImpl。
                🔴 归 review 的那三张是 qlzg_review_run / qlzg_review_rule / qlzg_org_review_config ——
                「跑一次复核」的过程与配置，没有复核模块它们确实不该存在""");
        // 🔴 反向也要钉：REVIEW 认领的表里不许混进这两张
        assertFalse(QlzgModuleEnum.REVIEW.getTables().contains("qlzg_review_waiver"),
                "qlzg_review_waiver 同时出现在 REVIEW 的表清单里 —— 两个模块抢同一张表，"
                        + "QlzgModuleEnum 的静态块本该在类初始化时就抛");
        assertFalse(QlzgModuleEnum.REVIEW.getTables().contains("qlzg_review"),
                "qlzg_review 同时出现在 REVIEW 的表清单里，同上");
    }

    // ==================== 判据④：门控覆盖 ====================

    @Test
    @DisplayName("#31 ④：门控包里的每一个 stereotype 都挂了 @QlzgModuleGate，豁免逐条复核过")
    void everyStereotypeInAGatedPackageCarriesTheGate() {
        List<Finding> findings = new ArrayList<>();
        int gated = 0;
        for (String relative : GATED_PACKAGES) {
            for (Scanned file : sourcesUnder(MODULE_MAIN + "/" + relative)) {
                Matcher gate = MODULE_GATE.matcher(file.code());
                if (gate.find()) {
                    gated++;
                    continue;
                }
                if (!STEREOTYPE.matcher(file.code()).find()) {
                    continue; // 不是 Bean（接口、枚举、常量类、工具类），门控对它没有意义
                }
                if (REVIEWED_UNGATED.stream().anyMatch(one -> one.fileName().equals(file.fileName()))) {
                    continue;
                }
                findings.add(new Finding(file.where(), 0, file.fileName(), "缺 @QlzgModuleGate"));
            }
        }
        assertTrue(gated >= 35, "只扫到 " + gated + " 个挂了门控的类（应当是 35 个：CALC 13 / CASE 9 / REVIEW 13）"
                + " —— 扫描域一空，本条断言自动全绿。认法：GATED_PACKAGES 那十二个目录");
        assertTrue(findings.isEmpty(), () -> report("""
                🔴 这些类是 Spring Bean、住在「装了才存在」的模块的包里，却没有挂 @QlzgModuleGate。

                后果是【静默】的：退化形态下这个 Bean 照样装配。它要么在启动期因为缺依赖而炸
                （那还算好，炸在正确的一层），要么根本不依赖任何被门控的 Bean ——
                于是它活着，而它服务的那张表【不存在】（D17 ③：关掉的模块不留半张表）。
                后者的表现是「一个功能在界面上还在，点下去报 Unknown table」，
                而菜单过滤器藏不掉它，因为菜单过滤器判的是菜单行、不是 Bean。""",
                findings,
                """
                给它挂 @QlzgModuleGate(QlzgModuleEnum.XXX)。
                ⚠️ 挂之前先问一句：它真的属那个模块吗？判据是「写它的那张表归谁」
                （见 QlzgModuleEnum 里 qlzg_param_snapshot 那段注释）。
                🔴 如果它其实属 CORE（表在 CORE、退化形态下照样要用），
                那就不挂门控，并往 REVIEWED_UNGATED 里加一条、写清为什么"""));
    }

    @Test
    @DisplayName("#31 ④：门控只许挂【可关】的模块 —— 挂在 core / template 上是一个永真的条件")
    void everyGateNamesAnOptionalModule() {
        List<Finding> findings = new ArrayList<>();
        for (Scanned file : sourcesUnder(MODULE_MAIN)) {
            Matcher gate = MODULE_GATE.matcher(file.code());
            while (gate.find()) {
                QlzgModuleEnum module = QlzgModuleEnum.of(gate.group(1));
                assertNotNull(module, "认不出的模块名：" + gate.group(1) + "（" + file.where() + "）");
                if (!module.isOptional()) {
                    findings.add(new Finding(file.where(), lineOf(file.code(), gate.start()),
                            gate.group(), "门控挂在了不可关的模块上"));
                }
            }
        }
        assertTrue(findings.isEmpty(), () -> report("""
                🔴 core 与 template 是【不可关】的（QlzgModuleEnum#required()，缺了直接抛启动失败）。
                给一个永真的条件挂门控，代价不是「多写了一行」，而是它会让下一个人以为
                这个类是会被关掉的 —— 于是他给它加一个 ObjectProvider 的退化分支，
                而那个分支永远走不到，也就永远没人测过。""",
                findings, "把门控摘掉。这个类在所有形态下都装配"));
    }

    @Test
    @DisplayName("#31 ④ 自检 —— REVIEWED_UNGATED 里每一条豁免都仍然对得上一个文件（死条目是假绿）")
    void everyReviewedUngatedClassStillExists() {
        Set<String> names = new LinkedHashSet<>();
        for (Scanned file : sourcesUnder(MODULE_MAIN)) {
            names.add(file.fileName());
        }
        for (Reviewed reviewed : REVIEWED_UNGATED) {
            assertTrue(names.contains(reviewed.fileName()),
                    "REVIEWED_UNGATED 里这条豁免已经对不上任何文件了：" + reviewed.fileName()
                            + "\n    类被改名或挪走就把豁免一起改掉 —— 留着它，下一个人会以为这里本来就松"
                            + "\n    当初复核的理由是：" + reviewed.why());
        }
        assertEquals(2, REVIEWED_UNGATED.size(),
                "豁免清单的长度变了。加一条之前先读判据④的报错文本："
                        + "每长一条，就多一个在退化形态下照样装配、却没人看守的 Bean");
    }

    // ==================== 判据⑤：四形态部署脚本与代码不漂开 ====================

    @Test
    @DisplayName("#31 ⑤：qlzg-form.sh 里的四份预设清单与 QlzgModulePresets 逐个相等")
    void theFormScriptAgreesWithThePresets() {
        String script = readScript();

        Matcher names = FORM_NAMES_ARRAY.matcher(script);
        assertTrue(names.find(), "脚本里找不到 FORM_NAMES=(...) 那一行 —— 认法变了就把正则一起改掉");
        Set<String> inScript = tokens(names.group(1));
        assertEquals(new TreeSet<>(QlzgModulePresets.names()), new TreeSet<>(inScript), """
                🔴 部署脚本认的形态名与 QlzgModulePresets 不一致。

                后果是【静默】的：脚本把形态名原样交给 QLZG_MODULES，
                于是一个在 Java 里新加的预设（例如 I30 落地 REPORT_SIGN 时改的那份）
                在 --list 里根本不出现，交付现场的人只能去翻 8500 行的方案文档。
                反过来，脚本里多出来的那个名字会在启动期抛一段横幅 ——
                那还算好的，坏的是它【看着像一个我们支持过的形态】。

                改法：两边一起改。预设的唯一权威是 QlzgModulePresets 的静态块。""");

        Matcher modules = FORM_MODULES.matcher(script);
        Map<String, Set<String>> declared = new LinkedHashMap<>();
        while (modules.find()) {
            declared.put(modules.group(1), tokens(modules.group(2).replace(',', ' ')));
        }
        assertEquals(inScript, declared.keySet(),
                "FORM_NAMES 里列了 " + inScript + "，而 FORM_*_MODULES 只声明了 " + declared.keySet()
                        + " —— 少一个的话 modules_of 会展开成一个空变量，脚本以 unbound variable 退出");
        for (String name : declared.keySet()) {
            Set<String> expected = tokens(QlzgModulePresets.modulesOf(name).replace(',', ' '));
            assertEquals(new TreeSet<>(expected), new TreeSet<>(declared.get(name)),
                    "形态 " + name + " 的模块清单在脚本里与在 QlzgModulePresets 里不一样。"
                            + "🔴 这一份不是文档：脚本按它判「是不是退化形态」，"
                            + "判错的方向是【该提醒跑脚本 30 的时候没提醒】——"
                            + "而没跑脚本 30 的退化形态一份报告都建不出来（DEGRADED_REVIEW_WAIVER_MISSING）");
        }
    }

    @Test
    @DisplayName("#31 ⑤：脚本认的模块码就是 QlzgModuleEnum 的那十个，且 metering 不在其中")
    void theFormScriptKnowsExactlyTheModuleCodes() {
        String script = readScript();
        Matcher codes = ALL_MODULE_CODES.matcher(script);
        assertTrue(codes.find(), "脚本里找不到 ALL_MODULE_CODES=(...) 那一行");
        assertEquals(new TreeSet<>(QlzgModuleEnum.allModules()), new TreeSet<>(tokens(codes.group(1))), """
                🔴 部署脚本认的模块码与 QlzgModuleEnum 不一致。

                这一份清单只用于校验自定义组合里的拼写，所以两个方向的后果不同：
                脚本少一个 → 一个合法的组合被脚本自己拦下，报「认不出的名字」，
                而那份报错还列着一份【不全】的合法名字，运维会以为自己配错了；
                脚本多一个 → 拼错的模块名被放过，交给启动期去抛。
                后者不算坏（Java 那边照样拦），前者会让人怀疑自己买的东西不存在。

                🔴 metering 必须【不在】其中：§2.6.6「它不出现在 enlev.qlzg.modules 的可选值里
                —— 它没有开关」。把它做成一个可配的值，下一个人就会给它加上「可关」，
                而计量是按量卖钱的收入前提（D17 ④）。
                ⚠️ 这一条已经由上面那个相等断言覆盖了（QlzgModuleEnum 里没有 metering），
                所以这里【不】再去全文搜「metering」这个词 —— 脚本的注释与报错文本里
                正当出现着它（「注意 metering 不是可选模块」），
                一个搜词的断言会红在那句解释上，而红得没道理的守卫会被下一个人删掉""");
    }

    @Test
    @DisplayName("#31 ⑤：脚本声称「MVP 期一个门控 Bean 都没有」的模块，源码里真的一个都没有")
    void theShellModulesReallyHaveNoGatedBean() {
        String script = readScript();
        Matcher matcher = SHELL_MODULES.matcher(script);
        assertTrue(matcher.find(), "脚本里找不到 SHELL_MODULES=(...) 那一行");
        Set<String> claimed = tokens(matcher.group(1));

        Set<String> gated = new TreeSet<>();
        for (Scanned file : sourcesUnder(MODULE_MAIN)) {
            Matcher gate = MODULE_GATE.matcher(file.code());
            while (gate.find()) {
                QlzgModuleEnum module = QlzgModuleEnum.of(gate.group(1));
                assertNotNull(module, "认不出的模块名：" + gate.group(1) + "（" + file.where() + "）");
                gated.add(module.getModule());
            }
        }

        // 🔴 「空壳」= 【可关】且没有任何门控 Bean，所以不可关的 core / template 不在其中。
        //    它俩确实一个门控 Bean 都没有（给不可关的模块挂门控是一个永真条件，
        //    由 everyGateNamesAnOptionalModule 拦着），但它们照样装配、照样干活 ——
        //    而 SHELL_MODULES 那句话的承诺是「配了它也不改变任何可观察行为」，
        //    对 core / template 说这句话是假的：不配它启动期就抛，配了它才有报告。
        //    「配了没用」这个警告只对【能配】的模块成立。
        Set<String> expected = new TreeSet<>();
        for (QlzgModuleEnum module : QlzgModuleEnum.values()) {
            if (module.isOptional() && !gated.contains(module.getModule())) {
                expected.add(module.getModule());
            }
        }
        assertEquals(expected, new TreeSet<>(claimed), () -> """
                🔴 脚本里 SHELL_MODULES 那一份清单与源码不再一致。

                这份清单说的是「配了这个模块也不改变任何可观察行为」，脚本据此告诉交付现场的人
                「REPORT_SIGN 现在实际跑的是 REPORT_ONLY，别把它当作已含三级人审与签章卖出去」。

                两个方向的后果：
                · 清单里多了一个已经有 Bean 的模块 —— 脚本会警告一个【真实装配了】的模块是空壳，
                  交付的人据此少收一份钱，或者反过来不敢卖一个已经做完的功能；
                · 清单里少了一个还没有 Bean 的模块 —— 那句警告不出现，
                  于是一个 I30 才交付的形态被当成现在就能卖的东西写进合同。

                改法：I9 / I30 / I31 / I32 落地时，把那个模块从脚本的 SHELL_MODULES 里摘掉。
                🔴 这条测试就是那个「记得回来改」的机制 —— 它比注释可靠，因为它会红。

                源码里挂了 @QlzgModuleGate 的模块：%s""".formatted(gated));
    }

    @Test
    @DisplayName("#31 ⑤：部署脚本一个表名都不写 —— 表清单的唯一权威是 QlzgModuleEnum")
    void theFormScriptDoesNotTouchTheSchema() {
        String script = readScript();
        String upper = script.toUpperCase();
        assertFalse(upper.contains("CREATE TABLE"), """
                部署脚本里出现了 CREATE TABLE。表清单的【唯一权威】是 QlzgModuleEnum#tablesOf(Set)，
                由判据①的两个方向钉住（不许有孤儿表、不许有幽灵表）。
                脚本里再写一份就是第二份会漂开的事实，而漂开的表现是
                「脚本建了 24 张、代码认为该建 26 张」，少的那两张在客户现场报「表不存在」。
                增量脚本同理：sql/mysql/update/2026-11-05-qlzg-30-*.sql 的注释里
                逐字写了它为什么刻意不复制那份清单""");
        assertFalse(upper.contains("DROP TABLE"), """
                部署脚本里出现了 DROP TABLE。精简 schema 不是靠删表实现的：
                删表是一次不可逆的写操作，而形态是【配置】——
                客户从 REPORT_ONLY 升到 STANDARD 时，删掉的表要靠人记住当初删了哪些。
                要生成精简 schema，从运行中的实例读 QlzgModuleProperties#tables()""");
        assertTrue(script.contains("QlzgModuleEnum#tablesOf"),
                "脚本里没有指向表清单唯一权威的那句话了 —— 「不在这里建表」这件事在代码里不可见，"
                        + "没这句注释就会被下一个人重做一遍");
    }

    /** 读那份部署脚本。🔴 读【原文】，不剔注释：bash 的注释是 {@code #}，不是 Java 的那两种 */
    private static String readScript() {
        Path script = repoRoot().resolve(FORM_SCRIPT);
        assertTrue(Files.isRegularFile(script),
                "找不到四形态部署脚本：" + script.toAbsolutePath()
                        + "。它是 §2.6.5 交付物表第 ② 行的交付物，被改名或挪走时判据⑤必须大声报错");
        String text = readText(script);
        assertTrue(text.length() >= 4000,
                "脚本只有 " + text.length() + " 个字符 —— 读成了空文件或者被截断了。"
                        + "扫描域一空，判据⑤的四条断言里有三条会自动全绿");
        return text;
    }

    /** 把一个空格 / 逗号分隔的清单拆成集合 */
    private static Set<String> tokens(String raw) {
        Set<String> tokens = new LinkedHashSet<>();
        for (String token : raw.trim().split("[\\s,]+")) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 三个扫描域都不是空集，而且真的读到了内容")
    void scanDomainIsNotVacuous() {
        // ① 表：两个来源都要有货，只有一侧的话另一侧的探测器就是空转
        Set<String> fromDo = tablesFromDataObjects();
        Set<String> fromSql = tablesFromDdlScripts();
        assertTrue(fromDo.size() >= 25,
                "只从 DO 上扫到 " + fromDo.size() + " 张表（应当 ≥25）—— 正则一旦被简化，"
                        + "「孤儿表」这条检查就会跟着失效：扫不到的表无从检查");
        assertTrue(fromSql.size() >= 40,
                "只从 DDL 脚本里扫到 " + fromSql.size() + " 张表（应当 ≥40，I0-b 落了 45 张）");
        // 🔴 光有数量不够：DDL 里有、而 DO 里刻意没有的那几张，正是判据①两个方向的接缝
        assertTrue(fromSql.containsAll(List.of("qlzg_sign", "qlzg_archive", "qlzg_feedback",
                        "qlzg_regulatory_gate", "qlzg_report_share")),
                "DDL 脚本里少了 I30 / I31 / I32 那几张「先建表、后写代码」的表，实际扫到的是：" + fromSql);

        // ② service 包：得真的扫到了文件，且里面确实有代码（不是被剔注释剔空了）
        List<Scanned> services = sourcesUnder(SERVICE_PACKAGE);
        assertTrue(services.size() >= 60,
                "service 包下只扫到 " + services.size() + " 个文件（应当 ≥60）");
        String all = String.join("\n", services.stream().map(Scanned::code).toList());
        assertTrue(all.contains("ObjectProvider"),
                "service 包扫到的文本里没有 ObjectProvider —— 要么是剔注释剔多了，"
                        + "要么是读盘读成了空。判据②要放的正是「问 Bean 存在性」这种写法，"
                        + "扫不到它就等于没在看守");

        // ③ 门控包：十二个目录一个都不能少
        for (String relative : GATED_PACKAGES) {
            Path dir = repoRoot().resolve(MODULE_MAIN + "/" + relative);
            assertTrue(Files.isDirectory(dir),
                    "门控包不存在：" + dir.toAbsolutePath()
                            + "。目录被改名或挪走时必须大声报错 —— 静默少扫一个包，"
                            + "判据④对那个包就永久失效");
        }
    }

    @Test
    @DisplayName("自检 —— 三个探测器喂进反面教材都报得出来，而注释里的同样文本不报")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        // ① modules.contains：注释里的那一份【不许】报（本模块的注释正写着大量反面教材，
        //    例如 QlzgProjectServiceImpl 里那句「service 包下 modules.contains 必须零命中」）
        Scanned commented = scan("snippet/Commented.java", """
                package cn.enlev.ainb.module.qlzg.service.demo;

                /**
                 * 类注释里的反面教材：modules.contains("review")。这一段【不该】被报出来。
                 */
                public class Commented {
                    // 行注释里的 modules.contains 也不该被报出来
                    void ok() {
                        boolean on = provider.getIfAvailable() != null;
                    }
                }
                """);
        assertTrue(match(commented, MODULES_CONTAINS).isEmpty(),
                "注释里的 modules.contains 被报了出来 —— 守卫会红在【解释规则的那段文字】上，"
                        + "然后被人删掉");

        Scanned broken = scan("snippet/Broken.java", """
                package cn.enlev.ainb.module.qlzg.service.demo;

                public class Broken {
                    void bad() {
                        if (modules.contains("review")) {
                            return;
                        }
                    }
                }
                """);
        assertEquals(List.of(5), match(broken, MODULES_CONTAINS).stream().map(Finding::line).toList(),
                "modules.contains 探测器漏了代码里的那一处");

        // ② @TableName：三种写法都要抓得到
        Scanned dos = scan("snippet/DemoDO.java", """
                @TableName("qlzg_alpha")
                public class A {}

                @TableName(value = "qlzg_beta", autoResultMap = true)
                public class B {}

                @TableName( value="qlzg_gamma" )
                public class C {}

                @TableName("infra_delta")
                public class D {}
                """);
        Matcher tableName = TABLE_NAME_ANNOTATION.matcher(dos.code());
        List<String> found = new ArrayList<>();
        while (tableName.find()) {
            found.add(tableName.group(1));
        }
        assertEquals(List.of("qlzg_alpha", "qlzg_beta", "qlzg_gamma"), found,
                "@TableName 探测器漏了一种写法（value= 与空格），或者把非 qlzg_ 的表也收了进来");

        // ③ CREATE TABLE：带反引号、不带反引号、IF NOT EXISTS 三种都要抓得到，
        //    而注释里那句「CREATE TABLE 刻意不带 IF NOT EXISTS」【不该】被抓成一张表
        String ddl = """
                -- 注释：CREATE TABLE 刻意不带 IF NOT EXISTS，这是刻意的。
                CREATE TABLE `qlzg_alpha` (id BIGINT);
                CREATE TABLE qlzg_beta (id BIGINT);
                CREATE TABLE IF NOT EXISTS `qlzg_gamma` (id BIGINT);
                CREATE TABLE `infra_delta` (id BIGINT);
                """;
        assertEquals(List.of("qlzg_alpha", "qlzg_beta", "qlzg_gamma"),
                tablesIn(stripSqlComments(ddl)),
                "CREATE TABLE 探测器漏了一种写法，或者把注释里的文字当成了一张表");
    }

    // ==================== 探测器 ====================

    /** 一处违规。{@code line} 是 1 基；{@code 0} = 整文件级的问题（没有具体行） */
    private record Finding(String where, int line, String text, String kind) {
        @Override
        public String toString() {
            return where + (line == 0 ? "" : ":" + line) + "  [" + kind + "]  " + text;
        }
    }

    /**
     * 一条复核过的例外
     *
     * @param module 它属哪个模块 —— 写下来是为了让豁免<b>可反驳</b>：
     *               下一个人读到 CORE 就能去 {@link QlzgModuleEnum} 对一遍那张表的归属
     */
    private record Reviewed(String fileName, QlzgModuleEnum module, String why) {
    }

    /**
     * 一个文件扫之前的两份文本
     *
     * @param code 剔掉注释之后的文本，长度与原文相同（行号对得上）。
     *             🔴 与 {@code QlzgCalcPathDisciplineGuardTest} 不同，这里<b>不剔字符串字面量</b>：
     *             判据①要抓的 {@code @TableName("qlzg_x")} 与判据④要抓的门控注解
     *             都<b>离不开</b>字面量，剔了就全瞎了
     */
    private record Scanned(String where, String fileName, String code) {
    }

    private static List<Finding> match(Scanned file, Pattern pattern) {
        List<Finding> found = new ArrayList<>();
        Matcher matcher = pattern.matcher(file.code());
        while (matcher.find()) {
            int line = lineOf(file.code(), matcher.start());
            String text = file.code().split("\n", -1)[line - 1].trim();
            found.add(new Finding(file.where(), line, text, pattern.pattern()));
        }
        return found;
    }

    /** 判据①的两个来源取并集 */
    private static Set<String> scannedTables() {
        Set<String> tables = tablesFromDataObjects();
        tables.addAll(tablesFromDdlScripts());
        return tables;
    }

    private static Set<String> tablesFromDataObjects() {
        Set<String> tables = new TreeSet<>();
        for (Scanned file : sourcesUnder(MODULE_MAIN)) {
            Matcher matcher = TABLE_NAME_ANNOTATION.matcher(file.code());
            while (matcher.find()) {
                tables.add(matcher.group(1));
            }
        }
        return tables;
    }

    /**
     * 🔴 扫<b>全部</b>增量脚本，不只扫某几个：D17 ③ 要求「关掉的模块不在数据库里留半张表」，
     * 而表清单的事实来源是这些脚本。少扫一个脚本的表现是那张表<b>同时</b>从两个来源里消失，
     * 于是「孤儿表」与「幽灵表」两条检查都放过它 —— 双向失效，且不报错
     */
    private static Set<String> tablesFromDdlScripts() {
        Path dir = repoRoot().resolve(SQL_UPDATE_DIR);
        assertTrue(Files.isDirectory(dir), "增量脚本目录不存在：" + dir.toAbsolutePath()
                + "。⚠️ 这个目录【只在 qlzg 分支上存在】，切到 master / public 上本测试会红在这里，"
                + "那是对的：那两个分支上没有启凌智估");
        Set<String> tables = new TreeSet<>();
        try (Stream<Path> walk = Files.list(dir)) {
            List<Path> scripts = walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".sql"))
                    .sorted()
                    .toList();
            assertTrue(scripts.size() >= 30,
                    "只扫到 " + scripts.size() + " 个增量脚本（应当 ≥30）—— 目录认错了");
            for (Path script : scripts) {
                tables.addAll(tablesIn(stripSqlComments(readText(script))));
            }
        } catch (IOException e) {
            fail("扫不动 " + dir.toAbsolutePath() + "：" + e + "。扫失败必须大声报错，不能静默跳过");
        }
        return tables;
    }

    private static List<String> tablesIn(String ddl) {
        List<String> tables = new ArrayList<>();
        Matcher matcher = CREATE_TABLE.matcher(ddl);
        while (matcher.find()) {
            tables.add(matcher.group(1));
        }
        return tables;
    }

    private static String report(String rule, List<Finding> findings, String howToFix) {
        Map<String, List<Finding>> byKind = new LinkedHashMap<>();
        for (Finding finding : findings) {
            byKind.computeIfAbsent(finding.kind(), key -> new ArrayList<>()).add(finding);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(rule).append("\n    共 ").append(findings.size()).append(" 处：\n");
        byKind.forEach((kind, list) -> {
            sb.append("    [").append(kind).append("]\n");
            for (Finding finding : list) {
                sb.append("        ").append(finding).append('\n');
            }
        });
        return sb.append("    改法：").append(howToFix).toString();
    }

    // ==================== 文件与文本 ====================

    private static List<Scanned> sourcesUnder(String relative) {
        Path dir = repoRoot().resolve(relative);
        assertTrue(Files.isDirectory(dir), "扫描域里的目录不存在：" + dir.toAbsolutePath()
                + "。目录被改名或挪走时必须大声报错 —— 静默返回空列表会让全部断言假绿");
        List<Scanned> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".java"))
                    .filter(path -> !hasSegment(path, "target"))
                    .sorted()
                    .forEach(path -> {
                        String where = repoRoot().relativize(path.toAbsolutePath())
                                .toString().replace('\\', '/');
                        files.add(scan(where, readText(path)));
                    });
        } catch (IOException e) {
            fail("扫不动 " + dir.toAbsolutePath() + "：" + e + "。扫失败必须大声报错，不能静默跳过");
        }
        return files;
    }

    private static Scanned scan(String where, String raw) {
        return new Scanned(where, where.substring(where.lastIndexOf('/') + 1), stripComments(raw));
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

    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset && i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 这一份是从 {@code QlzgCalcPathDisciplineGuardTest} 抄来的第 <b>五</b> 份拷贝。
     * 抄而不是抽公共类，理由与已有的四份一致：它只被测试用，
     * 而放进 {@code enlev-spring-boot-starter-test} 的 main 源码会进生产 jar，
     * 为一个测试专用的路径探测付这个代价不划算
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
     * 把 Java 注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>🔴 替成等长空白而不是删掉，是为了<b>行号仍然对得上</b>。
     * 与 {@code QlzgCalcPathDisciplineGuardTest} 里那一份逐字一致（拷贝的理由见
     * {@link #repoRoot()}）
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

    /**
     * 剔掉 SQL 的两种注释
     *
     * <p>🔴 必须剔：增量脚本的注释里正写着大量 {@code CREATE TABLE} 的字样
     * （例如「{@code CREATE TABLE} 刻意不带 {@code IF NOT EXISTS} 就是为了不让它静默通过」）。
     * 那些句子后面跟的不是表名，所以当前的正则<b>碰巧</b>抓不到 ——
     * 而「碰巧」不是一个可以依赖的性质：哪天有人把 {@code CREATE_TABLE} 的反引号
     * 改成可选、再宽一点，注释里的中文就会被当成表名的一部分抓进来
     */
    private static String stripSqlComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-') {
                while (i < text.length() && text.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? text.length() : end + 2;
                for (; i < end; i++) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            } else if (c == '\'') {
                // 字符串字面量原样留下：种子数据里可能有中文，但不可能有 CREATE TABLE
                out.append(c);
                i++;
                while (i < text.length()) {
                    char q = text.charAt(i);
                    out.append(q);
                    i++;
                    if (q == '\'') {
                        if (i < text.length() && text.charAt(i) == '\'') { // '' 是转义的单引号
                            out.append('\'');
                            i++;
                            continue;
                        }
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
