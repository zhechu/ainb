package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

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
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * {@code qlzg_provenance} 的<b>写路径</b>纪律 —— §11.8.2「写入后不可改」
 *
 * <h3>🔴 守的是「那张表<b>没有</b>改口」这件事的物理前提</h3>
 * 溯源行是<b>证据</b>，不是业务数据。它的读者是三年后调档的人，
 * 而 {@code qlzg_provenance} 上<b>既没有版本列、也没有历史表</b> ——
 * 所以一行被改过与一行一次写对，在库里<b>长得一模一样</b>。
 * 这不是「审计不方便」，是「不可发现」：
 * {@code QlzgProvenanceService} 压根不声明 update，
 * 于是任何一处能改到那几列的代码都是<b>绕过接口新开的第二条路</b>。
 *
 * <h3>🔴 绕过 {@code create} 会一起绕过的七道校验，每一道的后果都是「档案里少一样东西」</h3>
 * 保留类型（{@code FINANCIAL_STATEMENT} 那四个 I14–I17 才交付的）不许提前写、
 * {@code snapshot_text} 必填（指针会腐烂，快照不会 —— 法第 29 条）、
 * {@code locator} 必填、CALC 类必带 {@code formula_text}（D8 判据④）、
 * TEMPLATE 类必带 {@code clause_ref}（§11.8.1）、
 * AI 类的 {@code confidence} 必在 [0,1]、非 AI 类<b>不许</b>带 {@code confidence}。
 * 七道都是<b>写的那一刻</b>才问得出来的问题：
 * 直接 {@code insert} 一个 DO 的话它们一道也不会跑，而库照样收下那一行、接口照样返回 200。
 *
 * <h3>🔴 本守卫不是假想的：I6-a 接线时真实存在过一条第二写路径</h3>
 * {@code QlzgReportServiceImpl#bindEvidence} 原先直接调 {@code provenanceMapper.bindReport(...)}，
 * 与走 Service <b>逐字等价</b>（那一层就是一句透传），所以它当时没有任何可见后果 ——
 * 而「等价」正是它危险的地方：它让守卫必须开一个例外，
 * 而<b>一个带例外的守卫，下一个人加第二个例外时看不出区别</b>。
 * 现已改走 {@code provenanceService.bindReport(...)}，于是本类<b>零例外</b>。
 *
 * <h3>🔴 五条禁令合起来才闭合，少一条就有一个能编译的绕法</h3>
 * <ol>
 *   <li>{@link #physicalWritesStayInsideTheService()}：写入方法只在 Service 实现里被调；</li>
 *   <li>{@link #theRowIsConstructedInExactlyOnePlace()}：{@code new QlzgProvenanceDO()} 只有一处
 *       —— 它拦的是「换个变量名调 {@code insert}」，因为你没有 DO 可传；</li>
 *   <li>{@link #theMapperIsAlwaysNamedProvenanceMapper()}：注入那张 Mapper 的字段<b>必须叫
 *       {@code provenanceMapper}</b> —— 它让第 1 条的探测器<b>完备</b>：
 *       名字钉死之后，「叫 {@code provMapper} 然后 {@code .insert(...)}」这个形状压根写不出来。
 *       这一条与 {@code QlzgResourceFieldNameGuardTest} 同源，
 *       而本仓真栽过一次「{@code @Resource} 字段名撞 Bean 名导致应用起不来」；</li>
 *   <li>{@link #theServiceInterfaceDeclaresExactlyTheSixKnownMethods()}：接口<b>正好</b>这六个方法
 *       —— 钉整份清单而不是只禁 {@code update*}，因为「加一个 {@code correctSnapshotText}」
 *       听起来不像 update，而它做的正是 update；</li>
 *   <li>{@link #noRequestVoCarriesEvidenceContent()}：六个证据列名不得出现在任何 ReqVO 上
 *       —— 让前端提交 {@code snapshotText} 等于让<b>被举证的人自己写证据</b>。</li>
 * </ol>
 *
 * <h3>🔴 读侧刻意<b>不管</b></h3>
 * {@code QlzgCalcSheetExporter}（Excel 单元格批注）与 {@code QlzgFileRetentionChecker}
 * （物删前复检有没有档案指着这些字节）都合法地注入这张 Mapper 做 {@code selectList}。
 * 把它们逼去走 Service 只会让 Service 长出两个「给特定调用方用的读方法」，
 * 而那正是口径分叉的开始。所以第 3 条的清单里<b>有三个文件</b>，不是两个。
 *
 * @author 走进新时代
 */
class QlzgProvenanceWritePathGuardTest {

    private static final String MODULE = "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/";

    /** ReqVO 的递归扫描根：凡是能被前端提交的形状都在这里 */
    private static final String ADMIN_DIR = MODULE + "controller/admin/";

    /** {@code qlzg_provenance} 的<b>唯一</b>合法写入者 */
    private static final String PROVENANCE_SERVICE_IMPL = "QlzgProvenanceServiceImpl.java";

    /** 写入口所在的接口，第 4 条禁令扫的就是它一个文件 */
    private static final String PROVENANCE_SERVICE = "QlzgProvenanceService.java";

    /**
     * 合法注入那张 Mapper 的三个文件
     *
     * <p>🔴 只有第一个能写，另两个是<b>读侧</b>（见类注释最后一段）。
     * 这份清单<b>不</b>是「谁可以写」的白名单 —— 谁可以写由第 1 条按<b>方法名</b>判，
     * 这里只用来核对第 3 条扫到的声明数对得上
     */
    private static final List<String> MAPPER_INJECTORS = List.of(
            PROVENANCE_SERVICE_IMPL, "QlzgCalcSheetExporter.java", "QlzgFileRetentionChecker.java");

    /**
     * {@code QlzgProvenanceMapper} 上的<b>全部</b>物理写入方法名
     *
     * <p>🔴 前六个是 MyBatis-Plus 从 {@code BaseMapperX} 继承来的，
     * 本仓一张表也没给它们开过口子，但它们在<b>编译期就是可用的</b> ——
     * 所以禁令要按名字列全，而不是只列本模块自己声明的那一个（{@code bindReport}）。
     *
     * <p>⚠️ {@code selectXxx} 一律不在列：读侧合法，见类注释
     */
    private static final Pattern PHYSICAL_WRITE = Pattern.compile(
            "\\bprovenanceMapper\\s*\\.\\s*"
                    + "(insert|insertBatch|insertOrUpdate|update|updateById|delete|deleteById|bindReport)"
                    + "\\s*\\(");

    /** 造一行 DO。🔴 写一行必先造一行，所以这一处就是「写入点」的另一个可靠信号 */
    private static final Pattern ROW_CONSTRUCTION = Pattern.compile("\\bnew\\s+QlzgProvenanceDO\\s*\\(");

    /**
     * 注入那张 Mapper 的字段声明，捕获组 1 是字段名
     *
     * <p>🔴 字段名<b>必须</b>是 {@code provenanceMapper}，理由写在类注释第 3 条：
     * 它让 {@link #PHYSICAL_WRITE} 那个按名字匹配的探测器<b>完备</b>
     */
    private static final Pattern MAPPER_FIELD = Pattern.compile(
            "^\\s*(?:private|protected|public)\\s+QlzgProvenanceMapper\\s+(\\w+)\\s*;");

    /** 接口一层的方法声明（正好 4 个空格缩进；嵌套的 {@code CreateCommand} 成员在 8 个空格上） */
    private static final Pattern INTERFACE_METHOD = Pattern.compile(
            "^ {4}(?!class |interface |enum |record |@)[\\w.<>,\\[\\]?\\s]+?\\s+(\\w+)\\s*\\(");

    /**
     * 🔴 六个<b>只属于</b> {@code qlzg_provenance} 的证据列名，任何一个出现在 ReqVO 上都是缺陷
     *
     * <p>它们是「证据的内容」：原文快照、定位符、算式文本、署名、快照文件、快照时间。
     * 让前端提交其中任何一个，等于让<b>被举证的人自己写证据</b> ——
     * 而 §11.8.3 要求弹层里的内容 100% 来自这张表、一个字都不是 LLM 生成的，
     * 那份保证的前提是这张表里的字<b>只有服务端写得出</b>。
     *
     * <p>⚠️ 刻意<b>不含</b> {@code sourceType} / {@code originUrl} / {@code confidence}，
     * 而这三个名字看着一样可疑，所以理由要写在这里，否则下一个人会「补全」成九个、
     * 守卫随之恒红、然后被连同规则一起删掉（见 {@code QlzgResourceFieldNameGuardTest} 类注释里同一条警告）：
     * <ul>
     *   <li>{@code sourceType}：{@code qlzg_case} / {@code qlzg_param} / {@code qlzg_report_field}
     *       三张表都有<b>同名列</b>，且那三列<b>确实</b>由前端提交（案例来源类型、参数来源类型、
     *       报告字段的值来源）—— 它们与 {@code qlzg_provenance.source_type} 是四件不同的事；</li>
     *   <li>{@code originUrl}：{@code qlzg_case.origin_url} 是<b>案例自己的</b>直达链接，
     *       由录入的人填，与溯源行上那一个同名列不是同一列；</li>
     *   <li>{@code confidence}：{@code qlzg_case} 与 {@code qlzg_material_field} 也有这一列。</li>
     * </ul>
     * 🔴 所以本条禁令的判据是「<b>列名在 qlzg_provenance 上是独占的</b>」，
     * 而不是「听起来像证据」。加新列进来之前先去 {@code dal/dataobject/} 下
     * 全仓搜一遍这个名字有没有第二张表在用
     */
    private static final Pattern EVIDENCE_FIELD = Pattern.compile(
            "^\\s*(?:private|protected|public)\\s+[\\w.<>,\\[\\]\\s]+\\s+"
                    + "(snapshotText|locator|formulaText|attribution|snapshotFileId|snapshotAt)\\s*[;=]");

    /**
     * 接口上<b>正好</b>该有的六个方法
     *
     * <p>🔴 两个写入口（{@code create} / {@code bindReport}）+ 四个读/校验。
     * 钉整份清单而不是「禁 {@code update*}」，理由写在类注释第 4 条
     */
    private static final Set<String> EXPECTED_METHODS = new LinkedHashSet<>(List.of(
            "create", "bindReport",
            "getProvenanceListByReport", "getProvenanceListByField",
            "getTraceableCaseIds", "validateProvenanceExists"));

    // ==================== 禁令 ====================

    @Test
    @DisplayName("§11.8.2：qlzg_provenance 的物理写入只在 QlzgProvenanceServiceImpl 里 —— 第二处绕过的是七道校验，不只是一层封装")
    void physicalWritesStayInsideTheService() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            hits.addAll(findings(PHYSICAL_WRITE, file));
        }
        assertFalse(hits.isEmpty(),
                "一处写入调用都没扫到：说明扫描域认错了目录，本条禁令是假绿");
        List<Finding> outsiders = hits.stream()
                .filter(f -> !PROVENANCE_SERVICE_IMPL.equals(f.fileName()))
                .toList();
        assertTrue(outsiders.isEmpty(), () -> report(
                "create 里那七道校验（保留类型、snapshot_text 必填、locator 必填、"
                        + "CALC 必带 formula_text、TEMPLATE 必带 clause_ref、"
                        + "AI 的 confidence 必在 [0,1]、非 AI 不许带 confidence）"
                        + "只在写的那一刻问得出来。从别处直接调 Mapper 的话它们一道也不跑，"
                        + "而库照样收下那一行、接口照样返回 200 —— "
                        + "三年后调档才发现那一行答不出出处",
                outsiders,
                "改写 QlzgProvenanceService#create（要挂到报告上就用 bindReport）。"
                        + "🔴 别在本守卫上开例外：I6-a 接线时 QlzgReportServiceImpl 就是"
                        + "「功能上逐字等价」的一条第二写路径，而等价正是它危险的地方 —— "
                        + "一个带例外的守卫，下一个人加第二个例外时看不出区别"));
        assertEquals(2, hits.size(),
                "应当正好两处（create 里的 insert、bindReport 里的透传）。"
                        + "多一处 = 有一条边绕开了那七道校验；"
                        + "少一处 = 那两个写入口之一已经没了，而接口上还声明着它");
    }

    @Test
    @DisplayName("§11.8.2：new QlzgProvenanceDO() 全模块只有一处 —— 写一行必先造一行，所以这就是写入点的另一个信号")
    void theRowIsConstructedInExactlyOnePlace() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            hits.addAll(findings(ROW_CONSTRUCTION, file));
        }
        assertEquals(1, hits.size(), () -> report(
                "第二处构造点意味着有人在自己手里攒一行 DO，"
                        + "而攒出来之后能做的事只有 insert 与 updateById —— "
                        + "两条都绕开了 create 的七道校验",
                hits,
                "要写就调 QlzgProvenanceService#create，它收的是 CreateCommand（Builder 形状），"
                        + "调用方压根不需要见到 DO。"
                        + "🔴 读侧不需要这一条：selectList 回来的是库里的行，不用 new"));
        assertEquals(PROVENANCE_SERVICE_IMPL, hits.get(0).fileName(),
                "唯一那一处应当是 Service 实现。出现在别处说明有人在自己装配证据行");
    }

    @Test
    @DisplayName("🔴 注入 QlzgProvenanceMapper 的字段必须叫 provenanceMapper —— 它让上一条按名字匹配的探测器完备")
    void theMapperIsAlwaysNamedProvenanceMapper() {
        List<Finding> hits = new ArrayList<>();
        List<String> wrongNames = new ArrayList<>();
        for (Scanned file : filesEndingWith(MODULE, ".java")) {
            int no = 0;
            for (String line : file.lines()) {
                no++;
                if (isComment(line)) {
                    continue;
                }
                Matcher matcher = MAPPER_FIELD.matcher(line);
                if (!matcher.find()) {
                    continue;
                }
                hits.add(new Finding(file.where(), file.fileName(), no, line.trim()));
                if (!"provenanceMapper".equals(matcher.group(1))) {
                    wrongNames.add(file.where() + ':' + no + "  叫 " + matcher.group(1));
                }
            }
        }
        assertTrue(wrongNames.isEmpty(),
                "这些字段注入的是同一张 Mapper，而名字不是 provenanceMapper：\n    "
                        + String.join("\n    ", wrongNames)
                        + "\n怎么改：改回 provenanceMapper。"
                        + "🔴 这条不是命名洁癖：本类第 1 条禁令按【provenanceMapper.xxx(】这个形状匹配，"
                        + "换个名字它就在编译期合法、在守卫上隐形 —— 一个探不到的绕法比一个被禁的绕法坏得多");
        assertEquals(MAPPER_INJECTORS.size(), hits.size(),
                "应当正好三处注入（Service 实现 + Excel 批注导出 + 物删前复检），"
                        + "而合法的只有第一个能写。多一处 = 有人新开了一个读写点，"
                        + "先去类注释最后一段确认它是读侧还是写侧");
        Set<String> names = new LinkedHashSet<>();
        hits.forEach(f -> names.add(f.fileName()));
        assertEquals(new LinkedHashSet<>(MAPPER_INJECTORS), names,
                "注入点与本类钉的三个文件对不上");
    }

    @Test
    @DisplayName("§11.8.2：QlzgProvenanceService 正好声明这六个方法 —— 多出来的那一个大概率是改口")
    void theServiceInterfaceDeclaresExactlyTheSixKnownMethods() {
        Scanned iface = singleFile(MODULE + "service/provenance/" + PROVENANCE_SERVICE);
        Set<String> declared = new LinkedHashSet<>();
        int no = 0;
        for (String line : iface.lines()) {
            no++;
            if (isComment(line)) {
                continue;
            }
            Matcher matcher = INTERFACE_METHOD.matcher(line);
            if (matcher.find()) {
                declared.add(matcher.group(1));
            }
        }
        assertEquals(EXPECTED_METHODS, declared, () -> report(
                "这张表【没有版本列、也没有历史表】，所以一行被改过与一行一次写对"
                        + "在库里长得一模一样 —— 不是「审计不方便」，是「不可发现」。"
                        + "写入口只有 create 与 bindReport（后者只改 report_id 一列、"
                        + "且只改 report_id IS NULL 的行，见 Mapper 上那段注释）",
                findings(INTERFACE_METHOD, iface),
                "要更正一条写错的溯源，正确做法是【再加一行】、在 locator 里写明这是对前一行的更正 —— "
                        + "那句话就写在 QlzgProvenanceMapper#bindReport 的注释里。"
                        + "🔴 加任何新方法都要同时改本类的 EXPECTED_METHODS，"
                        + "那是一次看得见的决定，比一个悄悄长出来的 correctSnapshotText 好"));
    }

    @Test
    @DisplayName("§11.8.3：六个证据列名一个都不许出现在 ReqVO 上 —— 让前端提交 snapshot_text 等于让被举证的人自己写证据")
    void noRequestVoCarriesEvidenceContent() {
        List<Finding> hits = new ArrayList<>();
        for (Scanned file : filesEndingWith(ADMIN_DIR, "ReqVO.java")) {
            hits.addAll(findings(EVIDENCE_FIELD, file));
        }
        assertTrue(hits.isEmpty(), () -> report(
                "§11.8.3 要求溯源弹层里的内容 100% 来自 qlzg_provenance、一个字都不是 LLM 生成的，"
                        + "而那份保证的前提是这张表里的字【只有服务端写得出】。"
                        + "收上来一个 snapshotText，界面上看不出区别，档案里那一行就成了自证",
                hits,
                "把它从那个 ReqVO 上摘掉。证据内容一律由服务端在写入那一刻从事实源装配"
                        + "（buildSnapshotText / buildCaseSnapshotText / buildCombineSnapshotText 那三个）。"
                        + "🔴 别顺手把 sourceType / originUrl / confidence 也加进 EVIDENCE_FIELD："
                        + "那三个名字在别的表上是【另一列】且确实由前端提交，"
                        + "加进来守卫会红在合法处，然后被下一个人删掉 —— 判据见它的注释"));
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且是递归通配（新加一个宿主目录会自动进来）")
    void scanDomainIsNotVacuous() {
        List<Scanned> all = filesEndingWith(MODULE, ".java");
        assertTrue(all.size() >= 300,
                "qlzg 主源全树下应当至少有 300 个 .java —— 扫到 " + all.size()
                        + " 个说明递归没生效，五条禁令全是假绿");
        List<String> names = all.stream().map(Scanned::fileName).toList();
        assertTrue(names.contains(PROVENANCE_SERVICE_IMPL),
                "唯一合法的写入者不在扫描域里，于是「正好两处」会红在 0 上");
        assertTrue(names.contains("QlzgReportServiceImpl.java"),
                "I6-a 真实漏过的那一个（QlzgReportServiceImpl 直接调 Mapper）不在扫描域里");
        assertTrue(names.contains("QlzgCalcSheetExporter.java"),
                "递归没走到 framework/ 那一层：读侧的两个注入点之一不在域里");

        List<Scanned> reqVos = filesEndingWith(ADMIN_DIR, "ReqVO.java");
        assertTrue(reqVos.size() >= 30,
                "controller/admin 全树下应当至少有 30 个 ReqVO —— 扫到 " + reqVos.size()
                        + " 个说明递归没生效，最后一条禁令是假绿");
        List<String> voNames = reqVos.stream().map(Scanned::fileName).toList();
        assertTrue(voNames.contains("QlzgReportFieldSaveReqVO.java"),
                "递归只走到了第一层：report/vo/ 下的 ReqVO 没进来");
        assertFalse(voNames.contains("QlzgProvenanceRespVO.java"),
                "RespVO 不该进扫描域：它【就要】带这些列（弹层显示的就是它们）");
    }

    @Test
    @DisplayName("自检 —— 五个探测器各自仍抓得住它们要抓的东西，且不误伤合法的形状（假绿比红更危险）")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        Scanned illegal = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        provenanceMapper.insert(row);",
                "        return provenanceMapper.bindReport(reportId, ids);",
                "        provenanceMapper.updateById(row);",
                "        QlzgProvenanceDO row = new QlzgProvenanceDO();",
                "    private QlzgProvenanceMapper provMapper;",
                "    Long create(CreateCommand command);",
                "    int correctSnapshotText(Long id, String text);",
                "    private String snapshotText;",
                "    private Long snapshotFileId;",
                ""));
        assertEquals(3, count(PHYSICAL_WRITE, illegal),
                "insert / bindReport / updateById 三个形状都要抓到");
        assertEquals(1, count(ROW_CONSTRUCTION, illegal));
        assertEquals(1, count(MAPPER_FIELD, illegal),
                "换了名字的注入也要抓到 —— 它正是第 3 条禁令存在的理由");
        assertEquals(2, count(INTERFACE_METHOD, illegal),
                "create 与那个偷偷长出来的 correctSnapshotText 都要抓到");
        assertEquals(2, count(EVIDENCE_FIELD, illegal));

        Scanned legal = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                "        List<QlzgProvenanceDO> rows = provenanceMapper.selectListByReportId(id);",
                "        provenanceMapper.selectTraceableCaseIds(caseIds, reportId);",
                "        QlzgProvenanceDO row = provenanceMapper.selectById(id);",
                "        var wrapper = new LambdaQueryWrapperX<QlzgProvenanceDO>();",
                "    private QlzgProvenanceMapper provenanceMapper;",
                "    private String sourceType;",
                "    private String originUrl;",
                "    private BigDecimal confidence;",
                "    private Long provenanceId;",
                ""));
        assertEquals(0, count(PHYSICAL_WRITE, legal),
                "读侧的 selectXxx 一个都不许报：报了两处合法的注入点就会逼着有人来开例外");
        assertEquals(0, count(ROW_CONSTRUCTION, legal),
                "LambdaQueryWrapperX<QlzgProvenanceDO> 不是造一行 DO，不许报");
        assertEquals(1, count(MAPPER_FIELD, legal), "名字对的那一处要被数到（它是三处之一）");
        assertEquals(0, count(EVIDENCE_FIELD, legal),
                "🔴 sourceType / originUrl / confidence 三个都不许报 —— "
                        + "它们在 qlzg_case / qlzg_param / qlzg_report_field 上是【另一列】"
                        + "且确实由前端提交，报了守卫就恒红，而恒红的守卫会被下一个人删掉；"
                        + "provenanceId 同样合法（QlzgReportFieldSaveReqVO 就收它，"
                        + "而它由 validateCitedProvenance 校验过）");
    }

    @Test
    @DisplayName("自检 —— 注释行一律跳过：解释禁令的那段文字不该触发禁令")
    void commentsAreSkipped() {
        Scanned synthetic = new Scanned("Synthetic.java", "Synthetic.java", List.of(
                " * 🔴 写入口只有两个：{@code create} 与 {@code bindReport}。",
                " *   绕过它的形状是 {@code provenanceMapper.insert(row)} 与 {@code new QlzgProvenanceDO()}。",
                " *   而 {@code private QlzgProvenanceMapper provMapper;} 会让探测器失效。",
                " *   接口上不该长出 {@code int correctSnapshotText(Long id, String text);}。",
                "   // qlzgProvenanceMapper.bindReport(reportId, ids);",
                "    private String reportNo;"));
        assertEquals(0, count(PHYSICAL_WRITE, synthetic));
        assertEquals(0, count(ROW_CONSTRUCTION, synthetic));
        assertEquals(0, count(MAPPER_FIELD, synthetic));
        assertEquals(0, count(INTERFACE_METHOD, synthetic));
        assertEquals(0, count(EVIDENCE_FIELD, synthetic),
                "🔴 这一条对本类尤其要紧：QlzgProvenanceService 的接口注释、"
                        + "QlzgProvenanceMapper#bindReport 的注释与本类的类注释"
                        + "都指名道姓地解释过这条纪律，不跳注释的话守卫会红在解释规则的那几段文字上");
        assertFalse(isComment("    private String reportNo;"),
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
     * 那种形状里出现一次 {@code provenanceMapper.insert} 同样是违规
     */
    private static boolean isComment(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("*") || trimmed.startsWith("//") || trimmed.startsWith("/*");
    }

    /** 取扫描域里<b>正好一个</b>文件，取不到或多于一个都大声报错 */
    private static Scanned singleFile(String relative) {
        List<Scanned> matched = filesEndingWith(MODULE, ".java").stream()
                .filter(f -> f.where().endsWith(relative))
                .toList();
        assertEquals(1, matched.size(), "扫描域里 " + relative + " 应当正好一个，实际 " + matched.size());
        return matched.get(0);
    }

    /**
     * 递归列出 {@code dir} 下所有文件名以 {@code suffix} 结尾的 {@code .java}
     *
     * <p>🔴 目录不存在就<b>大声报错</b>：静默返回空集等于那一棵树从此无人看守，
     *    而五条禁令在它上面自动全绿 —— 那比红更难发现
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
     * <p>🔴 这一份是从 {@code QlzgReviewModeWritePathGuardTest} 抄来的第 <b>八</b> 份拷贝。
     * 抄而不是抽公共类，理由与前七份一致：它只被测试用，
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
