package cn.enlev.ainb.module.qlzg.framework.sourcehygiene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 测试 #42 的<b>源码纪律</b>那一半 —— §11.4.2 四条硬约束里那三条「不许」
 *
 * <h3>为什么这三条要扫源码，而不是靠跑测试</h3>
 * V5 测试 #42 判据②的原话是「断<b>实现</b>，不只断结果」。理由是这三种缺陷
 * <b>都不改变今天的输出</b>：
 * <ul>
 *   <li>{@code double} 在 {@code 120.00} 这种两位小数上与 {@code BigDecimal} 结果相同，
 *       它只在某个金额恰好落在二进制表示的边界上时才差一分 —— 而那一天不会在测试里出现，
 *       会在某一份真报告上出现；</li>
 *   <li>{@code HashMap} 的遍历序取决于键的哈希与<b>那台机器的 JVM</b>，
 *       同一份代码在开发机上五次一致、在 CI 上不一致是完全可能的；</li>
 *   <li>{@code LocalDate.now()} 在「当天跑两次」的测试里给出同一个日期。</li>
 * </ul>
 * 三者的共同点是<b>跑一次看不出来</b>。所以判据②③④只能是静态的。
 *
 * <h3>🔴 与 {@code QlzgCalcDeterminismTest} 是同一个验收项的两半</h3>
 * 判据①（跑 5 次哈希相同）与判据⑤（{@code engine_version} 参与指纹）是<b>行为</b>，在那里。
 * 分成两个文件是因为失败处置完全不同：这里红了要去查是谁新写了一行 {@code double}，
 * 那里红了要去查算法。
 *
 * <h3>🔴 扫描域是<b>算法路径</b>，不是整个模块</h3>
 * 只有 {@code engine/**} 与 {@code service/calculation/**}。
 * 扩到整个模块会立刻假红一片：Controller 层要把 {@code BigDecimal} 转成
 * {@code double} 喂给 Excel（{@code QlzgCalcSheetExporter}），
 * Service 层要 {@code LocalDateTime.now()} 填审计列。
 * 那些都不是「算出评估值」这条路径上的事，而 D5 判据①比的只是那一条路径的输出。
 * 🔴 反过来说，这也划出了这条守卫<b>管不到</b>的地方：
 * 有人把一段算式挪进 {@code controller} 或 {@code convert} 包，它就自由了。
 * 这件事由 {@code QlzgCalcDeterminismTest} 兜一半 —— 挪出去的算式一旦不再被
 * {@code ValuationMethod} 调用，那四个方法的期望值就会漂。
 *
 * <h3>🔴 注释与字符串字面量一律剔掉，否则守卫天天红、然后被人删掉</h3>
 * 本模块的注释里正写着大量反面教材：{@code CalcContext} 的类注释里有那句
 * 「而不是 {@code LocalDate.now()} 也不是 {@code System.currentTimeMillis()}」，
 * {@code QlzgCalcNumbers} 里有「而不是各算子自己 {@code setScale(2)}」，
 * {@code RealEstateAdjustmentChain} 里有「可能用的是 {@code HashMap} 的遍历顺序」。
 * 不剔的话这三条会各自红在<b>解释规则的那段文字</b>上 ——
 * 而红得没道理的守卫，下一个人会把触发它的那段注释删掉，
 * 于是规则和它的理由一起消失。
 *
 * <p>字符串字面量同样要剔，但理由不同：{@code new BigDecimal("0.20")} 与
 * {@code ENGINE_VERSION = "1.0.0"} 里的数字<b>不是</b>浮点字面量，
 * 它们是喂给 {@code BigDecimal} 的十进制文本 —— 那恰恰是<b>正确</b>的写法。
 *
 * <h3>🔴 每条扫源码的断言都要自带「不空转」与「仍抓得住」两个证明</h3>
 * 扫描类断言有两种失败：<b>红了</b>与<b>假绿</b>（扫描域悄悄变空、正则被简化、豁免被放宽）。
 * 后者更危险，它长得跟「一切正常」一模一样。见
 * {@link #scanDomainIsNotVacuous()}、{@link #detectorsStillCatchWhatTheyWereWrittenFor()}、
 * {@link #everyReviewedExceptionIsStillInTheCode()} 与 {@link #exemptionIsNarrowToOneLine()}。
 *
 * @author 走进新时代
 */
class QlzgCalcPathDisciplineGuardTest {

    /** 扫描域。🔴 相对仓库根，理由见类注释「扫描域是算法路径」那一段 */
    private static final List<String> CALC_PATH = List.of(
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/engine",
            "enlev-module-qlzg/src/main/java/cn/enlev/ainb/module/qlzg/service/calculation");

    /** 判据②：浮点类型。🔴 {@code \b} 让它匹配不到 {@code doubleChecked} 这类标识符的一部分 */
    private static final Pattern FLOATING_TYPE = Pattern.compile("\\b(?:double|float|Double|Float)\\b");
    /** 判据②：把 {@code BigDecimal} 拆回浮点的那两个方法 */
    private static final Pattern FLOATING_ACCESSOR = Pattern.compile("\\.(?:doubleValue|floatValue)\\s*\\(");
    /**
     * 判据②：浮点<b>字面量</b> —— {@code 1.5} / {@code 1.5d} / {@code 1.f} / {@code 1e10} / {@code .5} / {@code 3d}
     *
     * <p>🔴 只在<b>剔掉字符串字面量之后</b>的文本上跑，否则 {@code new BigDecimal("0.20")}
     * 会被当成一个浮点字面量报出来 —— 而它是本仓要求的正确写法。
     *
     * <p>🔴 最后那一支 {@code \d+[dDfF]} 单列出来是因为 {@code 3d} 里<b>没有小数点</b>，
     * 前面几支都要求点或指数，漏了它的话 {@code double x = 3d;} 只会被
     * {@link #FLOATING_TYPE} 报出类型、报不出那个字面量 —— 而字面量才是要改的那一处
     */
    private static final Pattern FLOATING_LITERAL = Pattern.compile(
            "\\b\\d+\\.\\d*(?:[eE][+-]?\\d+)?[dDfF]?\\b"
                    + "|\\b\\d+\\.?[eE][+-]?\\d+[dDfF]?\\b"
                    + "|(?<![\\w.])\\.\\d+(?:[eE][+-]?\\d+)?[dDfF]?\\b"
                    + "|\\b\\d+[dDfF]\\b");
    /**
     * 判据②的后半：「显式 {@code scale} + {@code RoundingMode}」
     *
     * <p>🔴 抓的是<b>精度写死在算子旁边</b>这一种漂：{@code setScale(2)} 里的 2
     * 不会跟着 {@code QlzgCalcNumbers} 的常数一起改，而它<b>不报错</b>，
     * 只是让结果在第 3 位上悄悄不同。那正是 {@code QlzgCalcNumbers} 类注释里
     * 点名的事故形状（「修正链用 8 位、比率算子用 6 位」）
     */
    private static final Pattern LITERAL_SCALE = Pattern.compile("\\.setScale\\(\\s*-?\\d");

    /** 判据③：无序集合。🔴 {@code \b} 让它匹配不到 {@code LinkedHashMap} / {@code LinkedHashSet} */
    private static final Pattern UNORDERED_COLLECTION =
            Pattern.compile("\\b(?:HashMap|HashSet|Hashtable)\\b");

    /**
     * 判据④：时钟与随机源
     *
     * <p>🔴 比方案里列的三个（{@code currentTimeMillis} / {@code Math.random} /
     * {@code UUID.randomUUID}）宽：{@code *.now()} 全家也一并禁掉。
     * 理由是判据④自己给的那句「基准日必须来自 {@code input_snapshot}」——
     * {@code LocalDate.now()} 正是这条禁令要防的写法，而它不在那三个里。
     * {@code CalcContext} 的类注释也是这么写的（「而不是 {@code LocalDate.now()}」）。
     *
     * <p>⚠️ {@code System.nanoTime()} 也在禁列里，虽然方案没点名：
     * 它是单调钟、给不出日期，但它<b>不确定</b>，
     * 而「不确定」正是这一条要看守的性质。它当前有两处合法用法，见 {@link #REVIEWED}
     */
    private static final Pattern CLOCK_OR_RANDOM = Pattern.compile(
            "System\\.currentTimeMillis|System\\.nanoTime|Math\\.random|UUID\\.randomUUID"
                    + "|ThreadLocalRandom|SecureRandom|\\bRandom\\b"
                    + "|LocalDate\\.now|LocalDateTime\\.now|LocalTime\\.now|Instant\\.now"
                    + "|ZonedDateTime\\.now|OffsetDateTime\\.now|Calendar\\.getInstance"
                    + "|new\\s+Date\\s*\\(|new\\s+GregorianCalendar\\s*\\(");

    /**
     * 复核过、允许留在算法路径上的例外。🔴 判据是<b>整行源码</b>，不是文件名、也不是行号
     *
     * <p>用整行而不是行号：行号一改就失效，而失效的方向是<b>假绿</b>
     * （豁免了一个不再存在的位置，于是新出现在那个位置的真违规被放过）。
     * 用整行的代价是「重构那一行就必须重新复核一次」——
     * 那正是想要的：这几处的合法性来自它们<b>具体</b>喂给了什么，
     * 换了写法就得重新问一遍。
     *
     * <p>🔴 {@link #everyReviewedExceptionIsStillInTheCode()} 要求每一条都<b>仍然被用到</b>：
     * 一条对不上任何代码的豁免是死条目，而死条目会让下一个人以为「这里本来就松」。
     *
     * <h3>🔴 三条禁令<b>都</b>认这份清单，判据②不例外</h3>
     * 原先只有③④走 {@link #unreviewed}，②直接收 {@link #floatingPointFindings} 的原始结果 ——
     * 于是②<b>没有出口</b>：探测器一旦认不出一行代码的正确性，就只能改那行代码去迁就正则。
     * 实测（2026-11-06，提交 {@code cf84faa685} 引入、当次验证漏跑了本守卫）恒红两处，
     * 而两处都是<b>正确</b>写法：{@code value instanceof Double d ? BigDecimal.valueOf(d) : value}
     * 是把浮点<b>收走</b>而不是引进来（收不了你不肯命名的类型），
     * {@code stripped.setScale(0)} 里的 0 不是精度策略而是「scale 不得为负」这条表示层不变量。
     * 迁就正则的改法只有拆行与换等价 API 两种，两者都是<b>躲</b>：
     * 探测器照样看不见，而下一个人读到的是被拆散、被绕远的代码。
     *
     * <p>⚠️ 认豁免的代价对②与对③④是同一形状、不同分量：③④放过的是一处<b>真的</b>时钟/随机源，
     * ②放过的是「这一行上的 {@code Double} 字面量与写死的 scale 不再被看守」。
     * 后者更小（豁免按整行文本认，那一行同时被 {@code everyReviewedExceptionIsStillInTheCode}
     * 钉住「恰好一行」），但它不是零 —— 所以每条②的豁免都要在 {@code why} 里写清
     * <b>探测器为什么在这里认错了</b>，而不只是「这行是对的」。
     */
    private static final List<Reviewed> REVIEWED = List.of(
            new Reviewed("QlzgCalcEngineServiceImpl.java",
                    "long start = System.nanoTime();",
                    "run() 的第一行，只喂 durationMs（qlzg_calculation.duration_ms）。"
                            + "durationMs 既不进 input_snapshot、也不进 output_snapshot、更不进指纹，"
                            + "而判据①比的正是那三份的哈希 —— QlzgCalcDeterminismTest#"
                            + "durationIsTheOnlyFieldAllowedToDiffer 钉着这件事"),
            new Reviewed("QlzgCalcEngineServiceImpl.java",
                    "return (int) Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);",
                    "elapsedMs 的实现，同上：它的输出去 duration_ms 那一列，不去结果"),
            new Reviewed("QlzgCalculationServiceImpl.java",
                    "LocalDateTime now = LocalDateTime.now();",
                    "writeCaseMatches 里给 qlzg_case_match.selected_at 用的。"
                            + "「评估师什么时候点的终选」本来就该是墙上时间，冻住它反而是造假；"
                            + "它不落 qlzg_calculation 的任何一列，也不进指纹。"
                            + "同一个变量还喂给 CASE 类溯源的 snapshot_at —— 那不是第二处时钟，"
                            + "而是「证据就是在终选那一刻固定的」这层意思本身。"
                            + "🔴 所以本文件里【只能有这一行】now()：CALC 逐步溯源那一段"
                            + "（writeCalcStepProvenance）刻意不传 snapshotAt，"
                            + "让 QlzgProvenanceServiceImpl 自己取 —— 见 "
                            + "everyReviewedExceptionIsStillInTheCode 那条「恰好一行」的断言"),
            new Reviewed("RealEstateAdjustmentChain.java",
                    "Set<Integer> seen = new HashSet<>(steps.size() * 2);",
                    "orderAndValidate 用它判步序重复，只调 add / contains，从不遍历 —— "
                            + "无序集合只有在【被遍历】时才会让输出随 JVM 变。"
                            + "顺序在它之后由 List#sort 显式给出，与这个 Set 无关"),
            new Reviewed("QlzgReviewEngine.java",
                    "long startNanos = System.nanoTime();",
                    "evaluate() 的第一行，只喂 elapsedMillis(...) → qlzg_review_run.duration_ms。"
                            + "🔴 那一列【不进】rule_set_version 的指纹"
                            + "（QlzgRuleSetVersion 只按规则行的六个字段算），"
                            + "也不进 hit_detail / error_msg，"
                            + "所以它的不确定性碰不到「同报告 + 同规则集 → 同结论」"),
            new Reviewed("QlzgReviewEngine.java",
                    "return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);",
                    "elapsedMillis 的实现，同上。⚠️ 复核引擎刻意【留在】扫描域里："
                            + "它的产物是要归档 30 年的判定结论，确定性要求与测算引擎同级。"
                            + "把 engine/rule 排除出扫描域，等于放开"
                            + "「有人往 hit_detail 里拼一句 LocalDate.now()」——"
                            + "那种改动今天不出错，30 年后调档时没人能解释"
                            + "为什么同一份报告跑两次复核留下两份不同的档案"),
            new Reviewed("QlzgRuleExprParams.java",
                    "value instanceof Double d ? BigDecimal.valueOf(d) : value));",
                    "【探测器认错】FLOATING_TYPE 报的是那个 Double 类型词，而这一行做的恰恰是"
                            + "把浮点【收走】：expr_params 那一列是 JSON，{\"tolerance\": 0.01} 经 Jackson "
                            + "解析出来就是 Double，而 ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL "
                            + "只管写在 expr 文本里的字面量、管不到从 env 读出来的值 —— 不收的话 "
                            + "QlzgRuleExprSandbox 类注释里那句「全程走十进制精确算术」对 p.* 是一句假话。"
                            + "🔴 收不了你不肯命名的类型：instanceof 的模式变量必须写 Double，"
                            + "这一处【没有】不写浮点类型词的写法。唯一能替掉它的是把三元表达式拆成 "
                            + "if 两行、或换成 !((Number) value instanceof BigDecimal) 这类迂回判定 —— "
                            + "两种都是躲，探测器照样看不见，而代码更难读。"
                            + "⚠️ 走 BigDecimal.valueOf（= Double.toString）而不是 new BigDecimal(double)："
                            + "后者收的是精确二进制值，印出来是「容差 0.01000000000000000020816681711721685… 元」，"
                            + "而那句话要跟着报告归档 30 年。钉住这件事的是 QlzgRuleExprParamsTest 与 "
                            + "QlzgRuleExprSandboxTest#paramValuesDoNotRenderInScientificNotation"
                            + "（后者做过变异验证：换成 new BigDecimal(double) 即红）。"
                            + "🔴 这一行【只出不进】：它之后 env 里再无 Double 参与 expr 求值，"
                            + "所以判据②要防的「浮点参与算式」在这条路径上仍然是零"),
            new Reviewed("QlzgRuleFactLoader.java",
                    "return stripped.scale() < 0 ? stripped.setScale(0) : stripped;",
                    "【探测器认错】LITERAL_SCALE 抓的是「精度策略写死在算子旁边」—— setScale(2) 里那个 2 "
                            + "是某处业务口径的一份拷贝，它该跟着 QlzgCalcNumbers 的常数一起改，"
                            + "而它不报错，只让结果在第 3 位上悄悄不同。这一行的 0 【不是】精度策略："
                            + "它是「scale 不得为负」这条表示层不变量本身 —— stripTrailingZeros 会把 600 变成 "
                            + "6E+2，而 renderTemplate 只做 String.valueOf，命中说明里就会印出「舍入余量 6E+2 元」。"
                            + "🔴 值一分不差：负 scale 往 0 走是【加宽】，永不舍入、永不抛，"
                            + "所以这里连 RoundingMode 都不需要给（给了反而是暗示它会舍入）。"
                            + "🔴 也不能改成 QlzgCalcNumbers 的常数：RESULT_SCALE = 2 会把余量 600 变成 600.00，"
                            + "而 stripTrailingZeros 的全部意义就是别印那一串 0。"
                            + "⚠️ 它压根不在测算链路上：noNegativeScale 只被 calc.unitPriceRoundingSlack "
                            + "那一个派生事实用，而那个事实只进 R06 的容差与命中说明，"
                            + "不进 output_snapshot、不进指纹 —— 判据①比的那三份里没有它"));

    // ==================== 判据②：不许浮点 ====================

    @Test
    @DisplayName("#42 判据②：算法路径上没有 double / float、没有浮点字面量、精度不写死在算子旁边，例外逐条复核过")
    void noFloatingPointOnTheCalcPath() {
        List<Finding> findings = new ArrayList<>();
        for (Scanned file : calcPathSources()) {
            findings.addAll(dropReviewed(file, floatingPointFindings(file)));
        }
        assertTrue(findings.isEmpty(), () -> report(
                "§11.4.2 第 1 条要求全程 BigDecimal、显式 scale + RoundingMode",
                findings,
                "金额改用 new BigDecimal(\"…\") 从字符串构造，精度改用 QlzgCalcNumbers 的 "
                        + "INTERMEDIATE_SCALE / RESULT_SCALE / RATE_SCALE 三个常数之一。"
                        + "🔴 不要在链路中间就地 setScale(2)：中间舍入会让两次跑因为顺序不同而末位不同。"
                        + "⚠️ 只有两种形状配往 REVIEWED 里加一条：这一行是把浮点【收走】而不是引进来"
                        + "（instanceof Double 那类，收不了你不肯命名的类型），"
                        + "或那个数字不是精度策略而是一条表示层不变量（noNegativeScale 里那个 0）。"
                        + "🔴 别为了过守卫把一行拆成两行、或换一个等价 API 绕开正则 —— 那是躲，"
                        + "探测器照样看不见，代码却更难读；写清理由走豁免才是出口"));
    }

    // ==================== 判据③：不许无序集合 ====================

    @Test
    @DisplayName("#42 判据③：算法路径上的 Map / Set 一律有序，例外逐条复核过")
    void noUnorderedCollectionOnTheCalcPath() {
        List<Finding> findings = unreviewed(UNORDERED_COLLECTION, "无序集合");
        assertTrue(findings.isEmpty(), () -> report(
                "§11.4.2 第 2 条：HashMap 的遍历序随 JVM 与键哈希变，"
                        + "于是「同输入同结果」会在某台机器上莫名其妙地不成立",
                findings,
                "改成 LinkedHashMap（保插入序）或 TreeMap（保键序）。"
                        + "🔴 只 add / contains、从不遍历的 Set 是安全的，"
                        + "那种情况往 REVIEWED 里加一条并写清为什么安全"));
    }

    // ==================== 判据④：不许读时钟与随机源 ====================

    @Test
    @DisplayName("#42 判据④：算法路径不读时钟、不取随机数，基准日只能来自 input_snapshot")
    void noClockOrRandomOnTheCalcPath() {
        List<Finding> findings = unreviewed(CLOCK_OR_RANDOM, "时钟 / 随机源");
        assertTrue(findings.isEmpty(), () -> report(
                "基准日必须来自 input_snapshot（CalcContext#baseDate），"
                        + "算式里出现任何一个 *.now() 一律是缺陷",
                findings,
                "日期从 ctx.getBaseDate() 取；耗时统计用 REVIEWED 里那两处的形状"
                        + "（只喂 duration_ms，不进快照也不进指纹）并往 REVIEWED 加一条"));
    }

    // ==================== 自检 ====================

    @Test
    @DisplayName("自检 —— 扫描域不是空集，而且真的读到了内容")
    void scanDomainIsNotVacuous() {
        List<Scanned> files = calcPathSources();
        assertTrue(files.size() >= 20,
                "只扫到 " + files.size() + " 个文件 —— 扫描域一空，上面三条禁令自动全绿。"
                        + "认法：CALC_PATH 那两个目录下的全部 .java");

        List<String> names = files.stream().map(Scanned::fileName).toList();
        // 🔴 光有数量不够：目录认对了但少认一个子包，数量照样过得去。
        //    这几个是四条禁令各自最关键的那一个宿主
        assertTrue(names.containsAll(List.of("QlzgCalcNumbers.java", "CalcContext.java",
                        "MarketComparisonMethod.java", "RealEstateAdjustmentChain.java",
                        "QlzgCalcEngineServiceImpl.java", "QlzgCalculationServiceImpl.java",
                        "QlzgCalcResultServiceImpl.java")),
                "扫描域里少了关键文件，实际扫到的是：" + names);

        // 🔴 还要证明【读得到内容】：读成空串的话文件数与文件名都对，而三条禁令全绿
        String all = String.join("\n", files.stream().map(Scanned::code).toList());
        assertTrue(countOccurrences(all, "BigDecimal") > 150,
                "扫到的文本里只有 " + countOccurrences(all, "BigDecimal") + " 处 BigDecimal —— "
                        + "要么是剔注释剔多了，要么是读盘读成了空");
        assertTrue(countOccurrences(all, "LinkedHashMap") > 10,
                "扫到的文本里几乎没有 LinkedHashMap，同上");
        assertTrue(all.contains("INTERMEDIATE_SCALE"), "QlzgCalcNumbers 的常数没被扫到");
    }

    @Test
    @DisplayName("自检 —— 四个探测器喂进反面教材都报得出来，而注释与字符串里的同样文本不报")
    void detectorsStillCatchWhatTheyWereWrittenFor() {
        String snippet = """
                package cn.enlev.ainb.module.qlzg.engine.valuation;

                import java.util.HashMap;
                import java.util.HashSet;

                /**
                 * 类注释里的反面教材：double、HashMap、System.currentTimeMillis()、
                 * LocalDate.now()、UUID.randomUUID()、setScale(2)、new HashSet<>()、1.5d。
                 * 这一整段都【不该】被报出来。
                 */
                public class Broken {

                    private double rate = 1.5d;
                    private float weight = 2.0f;
                    private Double boxed = 3d;
                    private Map<String, Object> map = new HashMap<>();
                    private Set<Integer> set = new HashSet<>(4);

                    void go(BigDecimal amount) {
                        BigDecimal a = new BigDecimal(120.5);
                        double v = a.doubleValue();
                        long t = System.currentTimeMillis();
                        LocalDate d = LocalDate.now();
                        LocalDateTime dt = LocalDateTime.now();
                        String id = UUID.randomUUID().toString();
                        BigDecimal b = a.setScale(2);
                        BigDecimal c = a.divide(b, 8, RoundingMode.HALF_UP);
                        String text = "1.5 倍，double 与 HashMap 与 System.currentTimeMillis() 都在这句里";
                    }
                }
                """;
        Scanned scanned = scan("snippet/Broken.java", snippet);

        // ① 注释（6–10 行）与字符串（29 行）里的同形文本一律不报 ——
        //    报了的话守卫会红在【解释规则的那段文字】上，然后被人删掉
        assertNothingInRange(floatingPointFindings(scanned), 1, 12, "注释里的浮点文本");
        assertNothingInRange(floatingPointFindings(scanned), 28, 30, "字符串里的浮点文本");
        assertNothingInRange(findings(scanned, UNORDERED_COLLECTION), 5, 12, "注释里的 HashMap");
        assertNothingInRange(findings(scanned, UNORDERED_COLLECTION), 28, 30, "字符串里的 HashMap");
        assertNothingInRange(findings(scanned, CLOCK_OR_RANDOM), 5, 12, "注释里的时钟调用");
        assertNothingInRange(findings(scanned, CLOCK_OR_RANDOM), 28, 30, "字符串里的时钟调用");

        // ② 而代码里的每一处都报得出来。🔴 数【行】不数【次】：
        //    一行里同时有 double 与 1.5d 是两个探测器各报一次，
        //    次数会随正则怎么拆分而变，行数不会
        assertEquals(List.of(13, 14, 15, 20, 21, 26),
                lines(floatingPointFindings(scanned)),
                "浮点探测器的覆盖面不对：13/14/15 是三个浮点类型与它们的字面量，"
                        + "20 是 new BigDecimal(120.5)，21 是 doubleValue()，26 是 setScale(2)");
        // 🔴 这里没有 3、4 行：那两行是 import，按 match 的 javadoc 一律不报
        assertEquals(List.of(16, 17), lines(findings(scanned, UNORDERED_COLLECTION)),
                "无序集合探测器漏了两个字段声明行之一（16 是 HashMap，17 是 HashSet）");
        assertEquals(List.of(22, 23, 24, 25), lines(findings(scanned, CLOCK_OR_RANDOM)),
                "时钟探测器漏了 currentTimeMillis / LocalDate.now / LocalDateTime.now / randomUUID 之一");
    }

    @Test
    @DisplayName("自检 —— REVIEWED 里每一条豁免都对着【恰好一行】真代码（死条目与重条目都是假绿）")
    void everyReviewedExceptionIsStillInTheCode() {
        List<Scanned> files = calcPathSources();
        for (Reviewed reviewed : REVIEWED) {
            List<Integer> hits = new ArrayList<>();
            for (Scanned file : files) {
                if (!file.fileName().equals(reviewed.fileName())) {
                    continue;
                }
                List<String> rawLines = file.rawLines();
                for (int i = 0; i < rawLines.size(); i++) {
                    if (rawLines.get(i).trim().equals(reviewed.line())) {
                        hits.add(i + 1);
                    }
                }
            }
            assertFalse(hits.isEmpty(),
                    "REVIEWED 里这条豁免已经对不上任何代码了：" + reviewed.fileName()
                            + " :: " + reviewed.line()
                            + "\n    代码改了就把豁免一起改掉 —— 留着它，下一个人会以为这里本来就松，"
                            + "而新写在同一个位置的真违规会被它放过"
                            + "\n    当初复核的理由是：" + reviewed.why());
            // 🔴 【恰好一行】不是「至少一行」：豁免是按「文件名 + 整行文本」认的，
            //    于是同一个文件里第二处一模一样的写法会被【同一条】豁免一起放过 ——
            //    而那条豁免的 why 写的是第一处的理由，第二处压根没被复核过。
            //    实测（2026-11-04）：给溯源写 snapshot_at 的那个 now() 就这么免了检，
            //    它被 QlzgCalculationServiceImpl 里 selected_at 那一条顺带豁免掉；
            //    真把这件事报出来的是【另一个文件】里的同一行（那一份没有豁免）。
            //    ⚠️ 所以当时的修法不是往 REVIEWED 里再加一条，而是让那两处代码不再需要时钟
            assertEquals(1, hits.size(),
                    "REVIEWED 里这条豁免对上了 " + hits.size() + " 行（" + reviewed.fileName()
                            + " 的第 " + hits + " 行），而它的复核记录只讲了一处的理由："
                            + "\n    " + reviewed.why()
                            + "\n    🔴 多出来的那几行【没有被复核过】，它们现在是被顺带放过的。"
                            + "先读它们各自喂给了什么，再决定是分别写清理由（拆成几条、"
                            + "让整行文本互不相同），还是改掉代码让它不需要豁免 —— "
                            + "后者更好：豁免清单每长一条，算法路径上就多一处不受看守的时钟/随机源/浮点写法"
                            + "\n    该行文本：" + reviewed.line());
        }
    }

    @Test
    @DisplayName("自检 —— 豁免只放过它写下的那一行：同一个文件里相邻的真违规照样报")
    void exemptionIsNarrowToOneLine() {
        // 🔴 这条守的是【豁免机制自己】。前面几条守的是「探测器看得见」与「豁免条目没死」，
        //    没有一条守「豁免没有放宽」—— 而放宽正是这里唯一会静默假绿的改法：
        //    把 isReviewed 改成恒真（或改成只比文件名、不比整行），三条禁令一起转绿，
        //    而扫描域不空、探测器仍抓得住、每条豁免仍恰好一行，四个自检一个都不会红。
        //    ②在本次之前压根不认豁免，所以这个洞是「让②也认豁免」那次改动开出来的，得自己堵上。
        Reviewed floating = REVIEWED.stream()
                .filter(one -> !floatingPointFindings(scan(one.fileName(), one.line())).isEmpty())
                .findFirst()
                .orElse(null);
        assertNotNull(floating,
                "REVIEWED 里没有任何一条是判据②的豁免 —— 那这条自检就证不到②的豁免是窄的。"
                        + "认法：往 REVIEWED 里加②的条目时，整行文本必须与源码逐字相同（含行尾的括号）");

        String source = String.join("\n",
                "package cn.enlev.ainb.module.qlzg.engine;",
                "",
                floating.line(),
                "double leaked = 1.5d;",
                "Map<String, Object> m = new HashMap<>();",
                "long t = System.currentTimeMillis();");
        Scanned scanned = scan("engine/" + floating.fileName(), source);

        // ② 探测器两行都看得见（第 3 行是豁免行、第 4 行是真违规）；剔完只剩第 4 行。
        // 🔴 数【行】不数【次】：第 4 行里 double 与 1.5d 是两个探测器各报一次
        assertEquals(List.of(3, 4), lines(floatingPointFindings(scanned)),
                "探测器应当同时看见豁免行与它下面那一行真违规，实际漏了一处");
        assertEquals(List.of(4), lines(dropReviewed(scanned, floatingPointFindings(scanned))),
                "豁免放过的不止它写下的那一行。认法：isReviewed 必须同时比文件名与整行文本 —— "
                        + "只比文件名的话，" + floating.fileName() + " 里任何一处新写的浮点都会被顺带放过，"
                        + "而那个文件正是复核引擎的参数表，机构改一个阈值就在里面写一行");

        // ③④走的是同一条判据，所以同一份源码上相邻的真违规也照报
        assertEquals(List.of(5), lines(unreviewedIn(scanned, UNORDERED_COLLECTION, "无序集合")),
                "第 5 行的 HashMap 应当照报（REVIEWED 里没有它）");
        assertEquals(List.of(6), lines(unreviewedIn(scanned, CLOCK_OR_RANDOM, "时钟 / 随机源")),
                "第 6 行的 currentTimeMillis 应当照报（REVIEWED 里没有它）");
    }

    /** {@link #exemptionIsNarrowToOneLine()} 用：在<b>一个</b>给定文件上跑探测器并剔豁免 */
    private static List<Finding> unreviewedIn(Scanned file, Pattern pattern, String kind) {
        return dropReviewed(file, match(file, pattern, kind));
    }

    /**
     * 把已经跑出来的结果按 {@link #REVIEWED} 剔一遍 —— 三条禁令<b>共用</b>这一个出口
     *
     * <p>🔴 共用是这条守卫不假绿的前提之一：判据只有一份，
     * {@link #everyReviewedExceptionIsStillInTheCode()} 核的就是它认的那一份。
     * 分成两份的话，一份认整行文本、一份认文件名，同一条豁免就会在②下生效、在③下失效，
     * 而那条自检只按其中一份去核，另一份悄悄假绿。
     */
    private static List<Finding> dropReviewed(Scanned file, List<Finding> findings) {
        return findings.stream().filter(one -> !isReviewed(file, one)).toList();
    }

    // ==================== 探测器 ====================

    /** 一处违规。{@code line} 是 1 基，与编辑器里看到的一致 */
    private record Finding(String where, int line, String text, String kind) {
        @Override
        public String toString() {
            return where + ":" + line + "  [" + kind + "]  " + text;
        }
    }

    /**
     * 一条复核过的例外
     *
     * @param fileName 文件名（不含路径）。🔴 不写全路径：包名重构会让全部豁免失效，
     *                 而失效的方向是<b>假绿</b>
     * @param line     整行源码，去首尾空白
     * @param why      为什么它安全 —— 这段文字是复核记录本身，不是装饰。
     *                 🔴 判据②的那几条要写的是<b>探测器为什么在这里认错了</b>，
     *                 而不只是「这行是对的」：后者说服不了下一个人，
     *                 他会以为这里本来就松，于是照着写第二处
     */
    private record Reviewed(String fileName, String line, String why) {
    }

    /**
     * 一个文件扫之前的三份文本
     *
     * @param code     剔掉注释<b>与</b>字符串字面量之后的文本，长度与原文相同（行号列号都对得上）
     * @param rawLines 原文逐行，报错时给人看的是这一份
     */
    private record Scanned(String where, String fileName, String code, List<String> rawLines) {
    }

    /**
     * 判据②那四个探测器的<b>原始</b>结果，<b>不</b>过 {@link #REVIEWED}
     *
     * <p>🔴 刻意不在这里剔豁免：{@link #detectorsStillCatchWhatTheyWereWrittenFor()}
     * 要证的是「探测器本身仍抓得住反面教材」，剔过一遍之后它就证不到这件事了 ——
     * 一次误剔（比如豁免的整行文本恰好等于喂进去的那一行）会让自检<b>假绿</b>。
     * 剔的动作放在 {@link #noFloatingPointOnTheCalcPath()} 里，与③④的
     * {@link #unreviewed} 分工一致：探测器负责「看得见」，豁免负责「不该报」。
     */
    private static List<Finding> floatingPointFindings(Scanned file) {
        List<Finding> found = new ArrayList<>();
        found.addAll(match(file, FLOATING_TYPE, "浮点类型"));
        found.addAll(match(file, FLOATING_LITERAL, "浮点字面量"));
        found.addAll(match(file, FLOATING_ACCESSOR, "浮点取值"));
        found.addAll(match(file, LITERAL_SCALE, "写死的精度"));
        return found;
    }

    /** 自检用的简写：它只断言行号，{@code kind} 在这里没有读者 */
    private static List<Finding> findings(Scanned file, Pattern pattern) {
        return match(file, pattern, "自检");
    }

    /** 跑一遍探测器，并把 {@link #REVIEWED} 里那几条剔掉 */
    private static List<Finding> unreviewed(Pattern pattern, String kind) {
        List<Finding> found = new ArrayList<>();
        for (Scanned file : calcPathSources()) {
            found.addAll(dropReviewed(file, match(file, pattern, kind)));
        }
        return found;
    }

    /**
     * 这一处是不是 {@link #REVIEWED} 里复核过的那一行
     *
     * <p>🔴 「文件名 + 整行文本」<b>两个都比</b>。少比文件名，
     * 另一个文件里同一行写法就被顺带放过（实测过：给溯源写 snapshot_at 的那个 now()
     * 就是这么被 {@code QlzgCalculationServiceImpl} 里 selected_at 那一条免了检）；
     * 少比整行文本，那个文件里<b>任何</b>一处新写的违规都被放过。
     *
     * <p>两条自检各钉一半：{@link #everyReviewedExceptionIsStillInTheCode()} 钉
     * 「每条豁免都对着恰好一行真代码」（死条目与重条目都是假绿），
     * {@link #exemptionIsNarrowToOneLine()} 钉「它没有放过相邻那一行」。
     */
    private static boolean isReviewed(Scanned file, Finding finding) {
        return REVIEWED.stream().anyMatch(one ->
                one.fileName().equals(file.fileName())
                        && one.line().equals(file.rawLines().get(finding.line() - 1).trim()));
    }

    /**
     * 在剔过注释与字面量的文本上跑一个探测器
     *
     * <p>🔴 <b>{@code import} 行一律不报</b>：它是声明不是使用，一行 {@code import java.util.HashSet;}
     * 不产生任何遍历序。真正的判据在使用点，而使用点<b>一定</b>会被扫到 ——
     * 即便有人删掉 import 改用全限定名 {@code java.util.HashMap}，
     * {@code \bHashMap\b} 照样命中（它不看前面有没有点）。
     *
     * <p>之所以不在 {@link #REVIEWED} 里豁免它：豁免是按「文件名 + 整行文本」认的，
     * 于是<b>每一处</b>合法使用都要写两条（import 一条、使用点一条），
     * 而两条讲的是同一个事实。实测 {@code RealEstateAdjustmentChain} 的那个 {@code HashSet}
     * 就是这样把守卫跑红的。豁免条目翻倍是让人删掉守卫的最快办法。
     */
    private static List<Finding> match(Scanned file, Pattern pattern, String kind) {
        List<Finding> found = new ArrayList<>();
        Matcher matcher = pattern.matcher(file.code());
        while (matcher.find()) {
            int line = lineOf(file.code(), matcher.start());
            String text = file.rawLines().get(line - 1).trim();
            if (text.startsWith("import ")) {
                continue;
            }
            found.add(new Finding(file.where(), line, text, kind));
        }
        return found;
    }

    private static List<Integer> lines(List<Finding> findings) {
        return findings.stream().map(Finding::line).distinct().sorted().toList();
    }

    private static void assertNothingInRange(List<Finding> findings, int from, int to, String what) {
        for (Finding finding : findings) {
            assertTrue(finding.line() < from || finding.line() > to,
                    what + "被报了出来（第 " + finding.line() + " 行）：" + finding);
        }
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

    private static int countOccurrences(String text, String token) {
        int count = 0;
        for (int i = text.indexOf(token); i >= 0; i = text.indexOf(token, i + token.length())) {
            count++;
        }
        return count;
    }

    private static String report(String rule, List<Finding> findings, String howToFix) {
        Map<String, List<Finding>> byKind = new LinkedHashMap<>();
        for (Finding finding : findings) {
            byKind.computeIfAbsent(finding.kind(), key -> new ArrayList<>()).add(finding);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("🔴 ").append(rule).append("\n    共 ")
                .append(findings.size()).append(" 处：\n");
        byKind.forEach((kind, list) -> {
            sb.append("    [").append(kind).append("]\n");
            for (Finding finding : list) {
                sb.append("        ").append(finding).append('\n');
            }
        });
        return sb.append("    改法：").append(howToFix).toString();
    }

    // ==================== 文件与文本 ====================

    private static List<Scanned> calcPathSources() {
        Path root = repoRoot();
        List<Scanned> files = new ArrayList<>();
        for (String relative : CALC_PATH) {
            Path dir = root.resolve(relative);
            assertTrue(Files.isDirectory(dir), "扫描域里的目录不存在：" + dir.toAbsolutePath()
                    + "。目录被改名或挪走时必须大声报错 —— 静默返回空列表会让三条禁令全部假绿");
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".java"))
                        .filter(path -> !hasSegment(path, "target"))
                        .sorted()
                        .forEach(path -> files.add(scan(
                                root.relativize(path.toAbsolutePath()).toString().replace('\\', '/'),
                                readText(path))));
            } catch (IOException e) {
                fail("扫不动 " + dir.toAbsolutePath() + "：" + e
                        + "。扫失败必须大声报错，不能静默跳过");
            }
        }
        return files;
    }

    private static Scanned scan(String where, String raw) {
        String code = blankLiterals(stripComments(raw));
        String fileName = where.substring(where.lastIndexOf('/') + 1);
        return new Scanned(where, fileName, code, List.of(raw.split("\n", -1)));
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

    /**
     * 从 surefire 的工作目录（模块 basedir）向上找仓库根
     *
     * <p>🔴 这一份是从 {@code QlzgResourceFieldNameGuardTest} 抄来的第 <b>四</b> 份拷贝
     * （另三份在 {@code QlzgUserFacingTextGuardTest}、{@code QlzgSeedRulePinTest}
     * 与 infra 的 {@code MeteringAppendOnlyGuardTest} 里）。
     * 抄而不是抽公共类，理由与本仓已有的三份一致：它只被测试用，
     * 而放进 {@code enlev-spring-boot-starter-test} 的 main 源码会进生产 jar，
     * 为一个测试专用的路径探测付这个代价不划算。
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
     * 把注释替换成<b>等长</b>的空白，字符串与字符字面量原样留下
     *
     * <p>🔴 替成等长空白而不是删掉，是为了<b>行号与列号都仍然对得上</b>：
     * 报错信息里的 {@code 文件:行号} 要能直接点过去。换行原样保留，其余一律替成空格。
     *
     * <p>与 {@code QlzgResourceFieldNameGuardTest} 里那一份逐字一致（拷贝的理由见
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
     * 把字符串与字符字面量的<b>内容</b>替成等长空白，两端的引号留下
     *
     * <p>🔴 这一步与 {@link #stripComments} 是两件事，缺一不可：
     * {@code new BigDecimal("0.20")} 里那个 {@code 0.20} 是<b>十进制文本</b>，
     * 是本仓要求的正确写法，而 {@code ENGINE_VERSION = "1.0.0"} 更不是数字。
     * 不剔的话判据②会红在正确的代码上，而红得没道理的守卫会被删掉。
     *
     * <p>⚠️ 剔完之后，「一句用户可见文案里写了 {@code HashMap}」也不再被报 ——
     * 这是<b>对的</b>：判据③看守的是遍历序，一句话里的几个字母改变不了任何遍历序。
     */
    private static String blankLiterals(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                i = blankOneLiteral(out, text, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * 空白掉一个字面量，返回它之后的位置
     *
     * <p>🔴 <b>消费掉多少字符就往 out 里写多少字符</b>，一条不差：
     * {@link #lineOf} 靠的是「{@code code} 与原文等长」这个前提，
     * 少写一个字符，那之后每一处违规的行号都会往上偏一行 ——
     * 而偏一行的报错会把人指到<b>正确</b>的那一行上
     */
    private static int blankOneLiteral(StringBuilder out, String text, int from) {
        char quote = text.charAt(from);
        if (quote == '"' && text.startsWith("\"\"\"", from)) {
            int end = text.indexOf("\"\"\"", from + 3);
            end = end < 0 ? text.length() : end + 3;
            for (int i = from; i < end; i++) {
                out.append(text.charAt(i) == '\n' ? '\n' : ' ');
            }
            return end;
        }
        out.append(quote);
        int i = from + 1;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                out.append(' ').append(' ');
                i += 2;
                continue;
            }
            if (c == quote) {
                out.append(quote);
                return i + 1;
            }
            if (c == '\n') {
                // 没闭合就停在换行前，别把换行吃掉：吃了的话行号从此全偏
                return i;
            }
            out.append(' ');
            i++;
        }
        return i;
    }

}
