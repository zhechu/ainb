package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgReviewFactRoots;
import cn.enlev.ainb.module.qlzg.enums.QlzgRecallDispositionEnum;
import cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalcResultServiceImpl;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 把<b>种子脚本 07</b> 与 <b>Java 侧的副本</b>钉在一起 —— 它们必须说同一个数，而漂移<b>不报错</b>
 *
 * <h3>🔴 为什么需要这一份：脚本是权威，Java 是副本，而副本在跑</h3>
 * 脚本 07「处置 3」把一批<b>专业阈值</b>归为机构可调，放进各条规则的 {@code expr_params}。
 * 但今天<b>没有任何表存得下机构改过的值</b>
 * （{@code qlzg_review_rule.uk_rule_code} 全局唯一，租户不可能有自己的 R48 行；
 * {@code qlzg_org_review_config} 只有 {@code review_mode} 一档开关、没有阈值列），
 * 所以跑着的代码用的是 Java 常量：
 * <ul>
 *   <li>{@link QlzgRecallDispositionEnum#OK_MIN_COUNT} ← R48 的 {@code minCases}</li>
 *   <li>{@link QlzgCaseRecallServiceImpl#R32_MAX_DAYS_DEFAULT} ← R32 的 {@code maxDays}</li>
 *   <li>{@link QlzgCalcResultServiceImpl#R08_DETERMINATION_REASON_MIN_LEN} ← R08 的 {@code minLen}（I3-d）</li>
 *   <li>{@link QlzgCalcResultServiceImpl#R08_DETERMINATION_REASON_BAN_PHRASES} ← R08 的 {@code banPhrases}（I3-d）</li>
 *   <li>{@link QlzgCalcResultServiceImpl#R09_DEVIATION_THRESHOLD_DEFAULT} ← R09 的 {@code threshold}（I3-d）</li>
 * </ul>
 * 两边现在都对得上，错的是「没有任何东西保证它对」：
 * I5 接通 {@code p.*} 解析之后，改种子的人不会想到还有一个 Java 常量，
 * 而漂移的表现是「召回面板说 3 条充足、R48 说不足」—— 两边都返回 200。
 *
 * <p>🔴 后三条与前两条<b>不完全是同一类</b>：前两条是「界面文案里写了一个数」，
 * 后三条是「<b>写时校验</b>用了与<b>复核时校验</b>不同的数」。
 * 后者的后果更重一层 —— R08 是 BLOCK 级，写时放行的话评估师要等报告渲染完、
 * 走到定稿那一步才被拦下，而那时改一句话要走一整套修订流程。
 * 这也是 I3-d 把 R08/R09 的判据<b>前置到写入</b>的全部理由。
 *
 * <h3>🔴 纪律是「钉住」而不是「读取」</h3>
 * 另一条路是让 I2 现在就去读那个 {@code tenant_id = 0} 的平台行。那样做会开出<b>第二条</b>
 * 参数解析路径（I5 会按处置 1 建正式的那条，含机构覆盖），两条路径的回退顺序一旦不一致，
 * 就恰好复现了本测试要防的那个 bug。所以这里选择钉住：
 * 一个常量 + 一条 CI 断言，I5 接通解析之后<b>常量与钉一起删掉</b>。
 *
 * <h3>⚠️ 本守卫查的是【脚本】，不是【库】</h3>
 * 如果有人用不带 {@code --default-character-set=utf8mb4} 的客户端灌过、或者直接改过库，
 * 这里照样绿。库里那份由脚本 07 自己的六条自检兜（脚本末尾「跑完肉眼看这六条的结果」那一段），
 * 而那六条目前<b>只能肉眼看</b>。本类把其中三条搬进了 CI：
 * 1.1（48 行无缺号）、1.2（无 EXPERT_GUIDE + BLOCK）、1.4（无空 expr）、1.5（enabled 38/10）。
 * 1.3（expr 不得引用 ext 路径）已经由 {@link QlzgStartupAssertion} 在启动期硬断言，这里不重复。
 *
 * <h3>🔴 而且它查的是【脚本 07 的原文】，不是【生效的那一份】</h3>
 * 本类只解析 {@code 2026-10-30-qlzg-07-seed-rules.sql}，<b>不叠</b>后续脚本的 UPDATE。
 * 于是它报出来的 {@code 38 开 / 10 关} 是种子当天的数，而库里跑的是
 * {@code 29 开 / 19 关}（脚本 21 第 4 节又翻了 10 条，脚本 22 收窄了 R27 的 expr，
 * 脚本 24 改了三条规则说给用户听的那一半，脚本 27 随 I6-a 把 R31 翻回并改了它的三段文案）。
 *
 * <p>⚠️ 这不是本类的缺陷，是它的<b>分工</b>：它守「种子脚本没被回头改过」
 * （增量脚本只能往前走，回头改 07 会造出「表存在、但形状是旧的」那种最难受的状态）。
 * 生效的那一份由 {@link QlzgSeedRuleScript#effective()} 把 07 与后续每一个
 * {@code UPDATE qlzg_review_rule} 叠出来，由 {@code QlzgRuleEnablementGuardTest} 钉。
 * 🔴 两份都要留，而读这一份的断言时要记得它说的是<b>原文</b> ——
 * 尤其是 {@code enabledDistributionMatchesDispositionFive} 那一条，
 * 它绿着<b>不代表</b>系统今天启用 38 条规则。
 *
 * <h3>🔴 不起 Spring、不连库</h3>
 * 与 {@link QlzgStartupAssertionTest} 同一条纪律。它要验的是<b>两份文本对不对得上</b>，
 * 拉一套上下文只会让边界用例变少、并且把「脚本没灌进 H2」这种噪音引进来。
 *
 * @author 走进新时代
 */
public class QlzgSeedRulePinTest {

    /** 相对仓库根的路径。🔴 增量脚本只能往前走、不许回头改，所以这个文件名是稳定的 */
    private static final String SEED_SCRIPT = "sql/mysql/update/2026-10-30-qlzg-07-seed-rules.sql";

    private static final int EXPECTED_RULE_COUNT = 48;
    private static final int EXPECTED_ENABLED_COUNT = 38;
    private static final int EXPECTED_DISABLED_COUNT = 10;

    /**
     * 规则行的锚点：行首 {@code ('R01', }
     *
     * <p>🔴 锚在<b>行首</b>而不是全文搜 {@code 'R01'}：处置说明的注释里到处在提规则码
     * （「R31 必须与 R47/R48 同时启用」这类），全文搜会多解析出一堆假行，
     * 而多出来的行会让「48 行」这条断言红得很莫名。
     */
    private static final Pattern RULE_ROW_ANCHOR = Pattern.compile("^\\('(R\\d\\d)', ");

    /** {@code law_domain} / {@code clause_ref} / {@code severity} 三个值挤在同一行 */
    private static final Pattern DOMAIN_LINE =
            Pattern.compile("^ '([A-Z_]+)', '(?:[^']|'')*', '([A-Z]+)',\\s*$");

    /** 单独占一行的带引号值（{@code expr} 与 {@code expr_params} 都是这个形状） */
    private static final Pattern QUOTED_LINE = Pattern.compile("^ '((?:[^']|'')*)',\\s*$");

    private static final Pattern TARGET_KIND_LINE = Pattern.compile("^ '([A-Z]+)',\\s*$");

    /** 行尾那条 {@code  1, 310, '1', NOW(), '1', NOW(), b'0', 0),} */
    private static final Pattern ENABLED_LINE = Pattern.compile("^ (\\d+), (\\d+), '1', NOW\\(\\)");

    /**
     * 「标识符后面跟一个点号」—— 事实根的形状
     *
     * <p>🔴 左侧那个否定预查（{@code (?<![.\w])}）是必须的：
     * {@code fields.total_price.rendered} 里有<b>两个</b>点号，
     * 不加的话 {@code total_price} 也会被当成一个根，于是词表里凭空多出十几个字段名。
     */
    private static final Pattern ROOT_REF = Pattern.compile("(?<![.\\w])([A-Za-z_][A-Za-z_0-9]*)\\.");

    /**
     * 一条解析出来的种子规则
     *
     * @param exprParams {@code NULL} 时为 {@code null}，否则是<b>已去掉外层引号、已反转义</b>的 JSON 文本
     */
    private record SeedRule(String ruleCode, String lawDomain, String severity, String expr,
                            String exprParams, String targetKind, int enabled, int anchorLine) {

        Map<String, Object> params() {
            return exprParams == null ? Map.of() : JsonUtils.parseObject(exprParams, Map.class);
        }

        /** 取一个整数参数。🔴 取不到就 fail，不返回默认值 —— 见 {@link #integerParam} */
        Integer integerParam(String key) {
            Map<String, Object> params = params();
            assertTrue(params.containsKey(key),
                    ruleCode + " 的 expr_params 里没有「" + key + "」这个键，实际是 " + exprParams
                            + "。🔴 若这个键被改名了，Java 侧那个常量就与种子彻底脱钩了，"
                            + "而脱钩的表现是两边都返回 200");
            Object value = params.get(key);
            assertTrue(value instanceof Number,
                    ruleCode + " 的 expr_params." + key + " 不是数字：" + value);
            return ((Number) value).intValue();
        }

        /**
         * 取一个小数参数，返回 {@link BigDecimal}
         *
         * <p>🔴 <b>不能</b>复用 {@link #integerParam}：R09 的 {@code threshold} 是 {@code 0.20}，
         * {@code intValue()} 会把它截成 {@code 0} —— 于是「钉住」变成钉在 0 上，
         * 而 {@code deviationRate <= 0} 恒不成立，R09 永远触发。
         * 一条永远触发的 WARN 与一条永远不触发的 WARN 同样没用，
         * 但前者更坏：它会让人开始忽略全部警告。
         *
         * <p>⚠️ 🔴 返回值的 <b>scale 不保证</b>与脚本里写的一致：{@code JsonUtils} 没开
         * {@code USE_BIG_DECIMAL_FOR_FLOATS}，所以 {@code 0.20} 会先被 Jackson 解成
         * {@code Double 0.2}，再经 {@code toString()} 变回 {@code new BigDecimal("0.2")} —— scale 1。
         * 而 Java 侧那个常量是 {@code new BigDecimal("0.20")} —— scale 2。
         * 🔴 所以比它<b>必须</b>用 {@link #assertPinnedDecimal}（{@code compareTo}），
         * 不能用 {@link #assertPinned}（{@code assertEquals} → {@code BigDecimal#equals}，
         * 那个连 scale 一起比，两边明明都是「百分之二十」也会红）。
         *
         * <p>🔴 经 {@code toString()} 而不是 {@code doubleValue()} 构造：
         * {@code new BigDecimal(0.2d)} 是 {@code 0.200000000000000011102230246251565…}，
         * 那一串会被 {@code compareTo} 判成不等于 {@code 0.20}。
         */
        BigDecimal decimalParam(String key) {
            Map<String, Object> params = params();
            assertTrue(params.containsKey(key),
                    ruleCode + " 的 expr_params 里没有「" + key + "」这个键，实际是 " + exprParams);
            Object value = params.get(key);
            assertTrue(value instanceof Number,
                    ruleCode + " 的 expr_params." + key + " 不是数字：" + value);
            return value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString());
        }

        /**
         * 取一个字符串数组参数
         *
         * <p>🔴 <b>保序</b>返回 {@code List} 而不是 {@code Set}：
         * R08 的 {@code banPhrases} 会被拼进 {@code message_template} 与错误码 047 的提示语
         * （「取舍理由去掉套话（{}）之后就没有内容了」），
         * 而提示语里的词序变了，评估师读到的就是另一句话。
         * 用 {@code Set} 比的话「顺序被打乱」这件事查不出来 ——
         * 它不致命，但它是本守卫唯一能顺手钉住的东西。
         */
        List<String> stringListParam(String key) {
            Map<String, Object> params = params();
            assertTrue(params.containsKey(key),
                    ruleCode + " 的 expr_params 里没有「" + key + "」这个键，实际是 " + exprParams);
            Object value = params.get(key);
            assertTrue(value instanceof List,
                    ruleCode + " 的 expr_params." + key + " 不是数组：" + value);
            List<String> items = new ArrayList<>();
            for (Object item : (List<?>) value) {
                assertTrue(item instanceof String,
                        ruleCode + " 的 expr_params." + key + " 里有非字符串元素：" + item);
                items.add((String) item);
            }
            return List.copyOf(items);
        }
    }

    // ==================== ① 解析器自己不能空转 ====================

    @Test
    @DisplayName("解析到 48 行、rule_code 无重复、R01–R48 无缺号（脚本 07 自检 1.1 的 CI 版）")
    void parserReadsAllFortyEightRules() {
        List<SeedRule> rules = rules();

        assertEquals(EXPECTED_RULE_COUNT, rules.size(),
                "解析到的规则行数不是 " + EXPECTED_RULE_COUNT + "。"
                        + "🔴 若这里是 0 或明显偏少，说明锚点正则没匹配上（脚本被重排过？），"
                        + "而本类后面每一条断言都会因为「找不到 R48」而红 —— "
                        + "先看这一条，别去改后面那些");

        Set<String> codes = new LinkedHashSet<>();
        for (SeedRule rule : rules) {
            assertTrue(codes.add(rule.ruleCode()),
                    "rule_code 重复：" + rule.ruleCode() + "（uk_rule_code 是全局唯一的，库里灌不进去）");
        }
        List<String> missing = new ArrayList<>();
        for (int i = 1; i <= EXPECTED_RULE_COUNT; i++) {
            String expected = "R" + (i < 10 ? "0" + i : String.valueOf(i));
            if (!codes.contains(expected)) {
                missing.add(expected);
            }
        }
        assertTrue(missing.isEmpty(), "缺号：" + missing
                + "。🔴 rule_code 的稳定性要求 48 条一次性灌全（脚本 07 处置 5）："
                + "qlzg_review_run 里引用了某个 rule_code 的历史行，"
                + "在那条规则消失之后就再也解释不了自己判的是什么了");
    }

    @Test
    @DisplayName("解析器认得出已知的几种形状（含 R20 那条带单引号字面量的 expr）")
    void parserFlagsKnownShapes() {
        Map<String, SeedRule> byCode = byCode();

        // 最普通的一条：expr 是点号路径 + 比较，expr_params 为 NULL
        SeedRule r31 = byCode.get("R31");
        assertEquals("cases.selectedUntraceableCount == 0", r31.expr());
        assertEquals("STANDARD", r31.lawDomain());
        assertEquals("BLOCK", r31.severity());
        assertEquals("CALC", r31.targetKind());
        assertEquals(1, r31.enabled());
        assertNull(r31.exprParams(), "R31 的 expr_params 应当是 NULL，实际是：" + r31.exprParams());

        // 🔴 带单引号字面量的那一条：MySQL 用 '' 转义，解析时必须还原成 '，
        //    否则剥字面量的时候会把 != 后面那半条 expr 一起吃掉
        SeedRule r20 = byCode.get("R20");
        assertTrue(r20.expr().contains("'REAL_ESTATE_MORTGAGE_RESIDENTIAL'"),
                "R20 的 expr 里那个品类码字面量没被正确反转义，实际是：" + r20.expr());
        assertTrue(r20.expr().startsWith("category.categoryCode != "),
                "R20 的 expr 开头不对：" + r20.expr());

        // 带函数调用的那一条：math 不是事实根，见 factRoots 那条用例
        assertTrue(byCode.get("R06").expr().contains("math.abs("),
                "R06 的 expr 应当含 math.abs(...)，实际是：" + byCode.get("R06").expr());

        // 🔴 停用的那一条：R37 属 I17，enabled=0
        assertEquals(0, byCode.get("R37").enabled(), "R37（企业价值收益法，I17）应当是停用的");

        // expr_params 的 JSON 要能被解析出来
        assertEquals(365, byCode.get("R32").integerParam("maxDays"));
        assertEquals(3, byCode.get("R48").integerParam("minCases"));
    }

    @Test
    @DisplayName("锚点与固定偏移的假设仍然成立——脚本被重排时这条先红，而不是让后面每条都红得莫名")
    void parserRejectsUnexpectedRowShape() {
        // 🔴 这一条钉的是【解析器的假设】：law_domain 在锚点 +2、expr 在 +3、
        //    expr_params 在 +4、target_kind 在 +5。实测 48/48 行都命中这个偏移
        //    （43 行间距 10 行、5 行间距 14 行，多出来的行都在 +5 之后）。
        //    假设一旦不成立，parserRules() 会直接 fail —— 这里只是把那句 fail 变成一条独立用例，
        //    好让「解析器坏了」与「种子真的漂了」在报告里分得开。
        assertEquals(EXPECTED_RULE_COUNT, rules().size());
        for (SeedRule rule : rules()) {
            assertNotNull(rule.lawDomain(), rule.ruleCode() + " 的 law_domain 没解析出来");
            assertNotNull(rule.expr(), rule.ruleCode() + " 的 expr 没解析出来");
            assertNotNull(rule.targetKind(), rule.ruleCode() + " 的 target_kind 没解析出来");
            assertTrue(Set.of("FIELD", "SECTION", "REPORT", "CALC").contains(rule.targetKind()),
                    rule.ruleCode() + " 的 target_kind 不在四种目标里：" + rule.targetKind());
            assertTrue(Set.of("LAW", "REGULATION", "STANDARD", "SPEC", "EXPERT_GUIDE", "ORG_INTERNAL")
                            .contains(rule.lawDomain()),
                    rule.ruleCode() + " 的 law_domain 不在 §4.7 的六值法域里：" + rule.lawDomain());
        }
    }

    // ==================== ②③④ 阈值与 severity 的钉 ====================

    @Test
    @DisplayName("R48 的 expr_params.minCases 与 QlzgRecallDispositionEnum.OK_MIN_COUNT 相等")
    void r48MinCasesIsPinnedToTheDispositionBand() {
        Integer seed = byCode().get("R48").integerParam("minCases");
        assertPinned("R48 的 expr_params.minCases", seed,
                "QlzgRecallDispositionEnum.OK_MIN_COUNT", QlzgRecallDispositionEnum.OK_MIN_COUNT,
                "召回面板会把这一档判成 OK（文案是「召回 N 条可比案例」，不提披露），"
                        + "而成稿复核时 R48 会说「不足」并要求走三段受限披露 —— 两边都返回 200。"
                        + "🔴 改法：两边一起改。若这次改动是要让机构可调，"
                        + "那就不是改常量，而是按 I5 的 p.* 解析把常量整个删掉（连带这条钉）");
    }

    @Test
    @DisplayName("R48 的 severity 是 BLOCK——applyDisposition 的文案里写死了「（BLOCK 级）」三个字")
    void r48SeverityIsPinnedToTheDispositionText() {
        String seed = byCode().get("R48").severity();
        assertPinned("R48 的 severity", seed,
                "QlzgCaseRecallServiceImpl 那句「（BLOCK 级）」", "BLOCK",
                "dispositionText 会告诉评估师「R48（BLOCK 级）会要求披露」，"
                        + "而 BLOCK 与 WARN 的差别是能不能定稿（闸 C 只拦 BLOCK）。"
                        + "说错严重级的后果是评估师按 WARN 对待一条 BLOCK，然后在定稿时被拦下");
    }

    @Test
    @DisplayName("R32 的 expr_params.maxDays 与 QlzgCaseRecallServiceImpl.R32_MAX_DAYS_DEFAULT 相等")
    void r32MaxDaysIsPinnedToTheRecallWarning() {
        Integer seed = byCode().get("R32").integerParam("maxDays");
        assertPinned("R32 的 expr_params.maxDays", seed,
                "QlzgCaseRecallServiceImpl.R32_MAX_DAYS_DEFAULT",
                QlzgCaseRecallServiceImpl.R32_MAX_DAYS_DEFAULT,
                "召回面板会对超阈值的候选说「选用这条案例复核会打 WARN」，"
                        + "阈值不一致的话这句话就是假的：要么该警告的没警告（评估师勾了才发现），"
                        + "要么不该警告的警告了（他会开始忽略所有警示，那比没有更坏）");
    }

    @Test
    @DisplayName("钉的比较本身不是空转——两边不等时必须红")
    void assertPinnedIsNotVacuous() {
        // 🔴 一条恒绿的断言与「什么都对」长得一模一样。
        //    这里刻意喂一组不等的值，确认它真的会抛：
        //    最常见的空转形状是类型不匹配（JSON 解析出的 Integer 与 String 比），
        //    那种情况下 assertEquals 会红，但如果哪天有人把它改成 String.valueOf 两边再比，
        //    「3」与 3 就会静默相等 —— 所以这条自检要连着类型一起钉
        assertThrows(AssertionError.class,
                () -> assertPinned("自检用的假种子值", 4, "自检用的假 Java 值", 3, "自检"));
        assertThrows(AssertionError.class,
                () -> assertPinned("自检用的假种子值", "3", "自检用的假 Java 值", 3, "自检"));
        // 🔴 BigDecimal 那一支要单独自检：它走的是 assertPinnedDecimal（compareTo），
        //    与上面两条的 assertEquals 不是一回事。
        //    喂一个数值不等的必须红；喂一个 scale 不同的必须【绿】——
        //    后者是刻意的：JsonUtils 没开 USE_BIG_DECIMAL_FOR_FLOATS，
        //    脚本里的 0.20 解析出来是 scale 1 的 0.2，而 Java 常量是 scale 2 的 0.20，
        //    两者都是「百分之二十」。拿 equals 比会把这件事报成漂移，
        //    而一条恒红的钉会被下一个人直接删掉 —— 连同它守的那个阈值一起
        assertThrows(AssertionError.class,
                () -> assertPinnedDecimal("自检用的假种子值", new BigDecimal("0.30"),
                        "自检用的假 Java 值", new BigDecimal("0.20"), "自检"));
        assertPinnedDecimal("自检：scale 不同不该红", new BigDecimal("0.2"),
                "自检用的假 Java 值", new BigDecimal("0.20"), "自检");
        // 🔴 最危险的一种漂移要单独钉住：把「比率」写成「百分数」。
        //    0.20 与 20 用 compareTo 比是 100 倍差距，必须红 ——
        //    而它的表现是 R09 恒触发（deviationRate 永远 <= 20），
        //    复核清单上一直黄着，一直黄的警告等于没有警告
        assertThrows(AssertionError.class,
                () -> assertPinnedDecimal("自检用的假种子值", new BigDecimal("20"),
                        "自检用的假 Java 值", new BigDecimal("0.20"), "自检"));
        // 列表那一支：顺序不同也必须红（stringListParam 保序的理由）
        assertThrows(AssertionError.class,
                () -> assertPinned("自检用的假种子值", List.of("甲", "乙"),
                        "自检用的假 Java 值", List.of("乙", "甲"), "自检"));
    }

    // ==================== ⑨⑩⑪ 结果确定那三个阈值（I3-d）====================

    @Test
    @DisplayName("R08 的 expr_params.minLen 与 QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_MIN_LEN 相等")
    void r08MinLenIsPinnedToTheWriteTimeGate() {
        Integer seed = byCode().get("R08").integerParam("minLen");
        assertPinned("R08 的 expr_params.minLen", seed,
                "QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_MIN_LEN",
                QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_MIN_LEN,
                "结果确定页会按 Java 那个数拦下「取舍理由太短」，而成稿复核按种子那个数判 R08。"
                        + "Java 的数更小的话，写时放行、复核时 BLOCK —— 评估师已经填完一页表单、"
                        + "报告也渲染出来了，改一次要走一整套修订流程；"
                        + "Java 的数更大的话，写时拦下一些复核本来会放过的理由，"
                        + "而提示语里那个「要求 ≥ N 字」的 N 与复核清单上的 N 不是同一个数");
    }

    @Test
    @DisplayName("R08 的 expr_params.banPhrases 与 QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_BAN_PHRASES 相等（含顺序）")
    void r08BanPhrasesIsPinnedToTheWriteTimeGate() {
        List<String> seed = byCode().get("R08").stringListParam("banPhrases");
        assertPinned("R08 的 expr_params.banPhrases", seed,
                "QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_BAN_PHRASES",
                QlzgCalcResultServiceImpl.R08_DETERMINATION_REASON_BAN_PHRASES,
                "这份词表会被拼进错误码 047 的提示语（「取舍理由去掉套话（{}）之后就没有内容了」）。"
                        + "两边不一致的话，评估师按提示删掉了那几个词、复核时 R08 仍然判命中 —— "
                        + "因为他删的不是复核在查的那些词。🔴 机构可以往种子里加自己的口头禅"
                        + "（脚本 07 R08 的 rule_desc 明写），而 Java 那份加不了，"
                        + "所以这条钉<b>迟早会红</b>：红的时候不是去改 Java 常量跟上，"
                        + "而是按 I5 的 p.* 解析把常量整个删掉（连带这条钉）");
    }

    @Test
    @DisplayName("R09 的 expr_params.threshold 与 QlzgCalcResultServiceImpl.R09_DEVIATION_THRESHOLD_DEFAULT 相等")
    void r09ThresholdIsPinnedToTheDeviationWarning() {
        BigDecimal seed = byCode().get("R09").decimalParam("threshold");
        assertPinnedDecimal("R09 的 expr_params.threshold", seed,
                "QlzgCalcResultServiceImpl.R09_DEVIATION_THRESHOLD_DEFAULT",
                QlzgCalcResultServiceImpl.R09_DEVIATION_THRESHOLD_DEFAULT,
                "结果确定页会按 Java 那个数决定「要不要给一句离散度警示」，复核按种子那个数判 R09。"
                        + "🔴 这一条与 R48/R32 那两条的<b>后果不同</b>：R09 是 WARN 不是 BLOCK，"
                        + "所以漂移不会拦住定稿 —— 它只会让「预警」这句话变成假的。"
                        + "Java 的阈值更高：评估师在页面上没看到任何警示，复核清单上却黄了一条，"
                        + "而那条 WARN 说的是一个他事先无从判断的数；"
                        + "Java 的阈值更低：页面上一直黄着，而复核从不提 —— "
                        + "于是要么没人理那句警示，要么没人理复核清单");
    }

    @Test
    @DisplayName("R09 是 WARN 不是 BLOCK——离散度大是专业判断问题，机器无权否决一份报告")
    void r09SeverityIsWarn() {
        // 🔴 这一条钉的不是 Java 常量，是<b>种子里的一句设计决定</b>：
        //    脚本 07 R09 的 rule_desc 原话是「只 WARN 不 BLOCK —— 离散度大是专业判断问题，
        //    机器无权否决一份报告。这是 §4.7 优先级 3 与『机器不签字』两条原则的共同落点」。
        //    QlzgCalcResultServiceImpl#deviationWarning 的文案照着它写死了「复核会打 WARN（不拦定稿）」。
        //    哪天有人把它提成 BLOCK（「离散度这么大还想过？」），那句文案就成了假的，
        //    而更严重的是「机器不签字」这条原则被悄悄推翻了一次
        assertPinned("R09 的 severity", byCode().get("R09").severity(),
                "QlzgCalcResultServiceImpl#deviationWarning 那句「复核会打 WARN（不拦定稿）」", "WARN",
                "警示文案会告诉评估师「不拦定稿」，而闸 C 在 ENFORCE 档下会拦下全部未清零的 BLOCK。"
                        + "说反的后果是评估师按 WARN 对待一条 BLOCK，在定稿那一刻才被拦下 —— "
                        + "而此时报告已经渲染完、只差最后一次点击");
    }

    // ==================== ⑤ 事实根词表 ====================

    @Test
    @DisplayName("48 条 expr 用到的事实根与 QlzgReviewFactRoots 双向相等")
    void factRootsMatchTheVocabularyBothWays() {
        Set<String> used = new TreeSet<>();
        for (SeedRule rule : rules()) {
            used.addAll(factRootsOf(rule.expr()));
        }

        // 正向：expr 用到的每一个根都必须在词表里。
        // 🔴 这一路是【会导致事故】的那一路：I5 的 loader 照词表声明事实，
        //    漏一个就按 REVIEW_RULE_FACT_MISSING 把整次复核运行判成 FAILED ——
        //    不是报错，是每一份报告都复核失败
        Set<String> declared = new TreeSet<>(QlzgReviewFactRoots.declared());
        Set<String> undeclared = new TreeSet<>(used);
        undeclared.removeAll(declared);
        assertTrue(undeclared.isEmpty(),
                "这些事实根被 expr 用到了、但 QlzgReviewFactRoots 没有声明：" + undeclared
                        + "。🔴 I5 的 loader 照那份词表实现，漏声明的后果是整次复核运行 FAILED");

        // 反向：词表里的每一个根都该被至少一条 expr 用到，白名单里的除外。
        // ⚠️ 这一路不会导致事故（多声明一个根只是白算一次），
        //    钉它是为了让「往词表里加一个凭空捏造的根」这件事过不去
        Set<String> unused = new TreeSet<>(declared);
        unused.removeAll(used);
        unused.removeAll(QlzgReviewFactRoots.unusedByAnyExpr());
        assertTrue(unused.isEmpty(),
                "QlzgReviewFactRoots 声明了这些根、但 48 条 expr 一条都没用到：" + unused
                        + "。若它确实是契约的一部分（像 org 那样），加进 unusedByAnyExpr() 白名单并写明理由；"
                        + "否则从词表里删掉 —— 留着会让 I5 的 loader 去查一批没人读的事实");
    }

    @Test
    @DisplayName("math 这类函数命名空间不会被误认成事实根")
    void functionNamespacesAreNotFactRoots() {
        // 🔴 取 R06 当样本，因为它是唯一一条以 math.abs(...) 开头的 expr，
        //    而「标识符后跟点号」这个形状会把 math 认成根。
        //    认错的后果不是红，是【词表里多出一个 math】——
        //    于是 I5 的 loader 会去声明一个叫 math 的事实，把 aviator 自带的函数库盖掉，
        //    而 R06 会在运行期抛「函数找不到」
        // ⚠️ 读到的是【脚本 07 的原文】，所以这里是两个根：fields 与 p。
        //    库里跑的那一条由脚本 33 改过，容差里多了 calc.unitPriceRoundingSlack，
        //    是三个根 —— 那一份由 QlzgRuleEnablementGuardTest
        //    #r06ToleranceCarriesTheUnitPriceRoundingSlack 钉，不在本类
        //    （本类只解析种子脚本，分工见类注释「查的是脚本 07 的原文」那一段）
        Set<String> roots = factRootsOf(byCode().get("R06").expr());
        for (String namespace : QlzgReviewFactRoots.functionNamespaces()) {
            assertFalse(roots.contains(namespace),
                    "函数命名空间 " + namespace + " 被当成了事实根，实际解析出：" + roots);
        }
        assertTrue(roots.contains(QlzgReviewFactRoots.FIELDS_ROOT),
                "R06 应当用到 fields 这个根，实际解析出：" + roots);
        assertTrue(roots.contains(QlzgReviewFactRoots.EXPR_PARAMS_ROOT),
                "R06 应当用到 p 这个根，实际解析出：" + roots);
    }

    // ==================== ⑥⑦⑧ 三条种子自检的 CI 版 ====================

    @Test
    @DisplayName("没有一条规则是 EXPERT_GUIDE + BLOCK（§11.9.1 纪律 2 / 脚本 07 自检 1.2）")
    void noExpertGuideRuleIsBlock() {
        List<String> violations = new ArrayList<>();
        for (SeedRule rule : rules()) {
            if ("EXPERT_GUIDE".equals(rule.lawDomain()) && "BLOCK".equals(rule.severity())) {
                violations.add(rule.ruleCode());
            }
        }
        assertTrue(violations.isEmpty(),
                "这些规则的法域是「专家指引」却配了 BLOCK：" + violations
                        + "。🔴 建议性文件不能产生强制性拦截（§4.7 优先级 5 永不升级）："
                        + "1 年、0.2 这些是行业惯例不是法律规定，"
                        + "拿它拦下报告等于让一份推荐性文件否决一位评估师的执业判断。"
                        + "🔴 别去 QlzgReviewRuleServiceImpl 里找保存期的那道检查 —— 它【刻意不在那儿】："
                        + "该 Service 写得进去的行法域只可能是 ORG_INTERNAL（其余五个一律被"
                        + " REVIEW_RULE_LAW_DOMAIN_FORCED 拒掉），而 ORG_INTERNAL 的天花板就是 BLOCK，"
                        + "于是 REVIEW_RULE_SEVERITY_NOT_ALLOWED 在那条路径上恒不触发。"
                        + "不变量由三处共同守着：QlzgLawDomainEnum#maxSeverity()（判据本体）、"
                        + "本用例（扫库里那 48 行种子）、QlzgReviewRuleRespVO#severityCeiling"
                        + "（交给界面灰掉非法档位，而不是等人点保存再报错）");
    }

    @Test
    @DisplayName("没有一条规则的 expr 是空的（§11.9.1 纪律 1 / 脚本 07 自检 1.4）")
    void noExprIsEmpty() {
        List<String> violations = new ArrayList<>();
        for (SeedRule rule : rules()) {
            if (rule.expr() == null || rule.expr().isBlank()) {
                violations.add(rule.ruleCode());
            }
        }
        assertTrue(violations.isEmpty(), "这些规则没有 expr：" + violations
                + "。空 expr 意味着这条规则只能在代码里硬编码，也就违背了纪律 1"
                + "（规则是数据不是代码，改阈值不发版）");
    }

    @Test
    @DisplayName("脚本 07 的原文是 38 开 / 10 关（处置 5 / 自检 1.5）——不是生效状态，生效是 28 / 20")
    void enabledDistributionMatchesDispositionFive() {
        List<String> on = new ArrayList<>();
        List<String> off = new ArrayList<>();
        for (SeedRule rule : rules()) {
            assertTrue(rule.enabled() == 0 || rule.enabled() == 1,
                    rule.ruleCode() + " 的 enabled 既不是 0 也不是 1：" + rule.enabled());
            (rule.enabled() == 1 ? on : off).add(rule.ruleCode());
        }
        assertEquals(EXPECTED_ENABLED_COUNT, on.size(),
                "脚本 07 的原文里启用的规则不是 " + EXPECTED_ENABLED_COUNT + " 条，实际：" + on);
        assertEquals(EXPECTED_DISABLED_COUNT, off.size(),
                "脚本 07 的原文里停用的规则不是 " + EXPECTED_DISABLED_COUNT + " 条，实际：" + off);
        // 🔴 停用的这 10 条必须是 R37–R46：它们分属 I17 / I20 等 MVP 之外的迭代，
        //    先灌进来只为了 rule_code 的稳定（处置 5）。
        //    钉住具体是哪 10 条，而不只是数量 —— 数量对但停错了 10 条同样致命：
        //    把 R37 打开、把 R01 关掉，数量还是 38/10，而报告缺章节不再被拦
        assertEquals(List.of("R37", "R38", "R39", "R40", "R41", "R42", "R43", "R44", "R45", "R46"),
                off, "脚本 07 的原文里停用的应当正好是 R37–R46");
        // 🔴 本条断言的是【脚本 07 的原文】，而库里跑的早就不是这个数了：
        //    脚本 21 第 4 节把另外 10 条翻成了 enabled = 0（R03 / R13 / R14 / R18 / R19 /
        //    R24 / R30 / R31 / R33 / R35，都是引用了本版本没有数据源的事实），
        //    其中 R31 又由脚本 27 随 I6-a 翻回（溯源写入方到位了），
        //    生效面是 29 开 / 19 关。那一份由 QlzgSeedRuleScript#effective() 叠出来、
        //    由 QlzgRuleEnablementGuardTest#effectiveEnablementMatchesTheTwoBatches 钉。
        //    ⚠️ 两边【都】要留：这一条守的是「种子脚本没被人回头改过」
        //    （增量脚本只能往前走，见 AGENTS.md 那条纪律），
        //    那一条守的是「叠完之后跑的是什么」。
        //    少了这一条，有人回头把脚本 07 的 38 改成 29 就看不出痕迹了 ——
        //    而那恰好会造出「表存在、但形状是旧的」这种最难受的状态。
    }

    // ==================== 解析 ====================

    private static List<SeedRule> cached;

    private static List<SeedRule> rules() {
        if (cached == null) {
            cached = parseRules();
        }
        return cached;
    }

    private static Map<String, SeedRule> byCode() {
        Map<String, SeedRule> map = new LinkedHashMap<>();
        for (SeedRule rule : rules()) {
            SeedRule previous = map.put(rule.ruleCode(), rule);
            if (previous != null) {
                fail("rule_code 重复：" + rule.ruleCode());
            }
        }
        return map;
    }

    private static List<SeedRule> parseRules() {
        Path script = repoRoot().resolve(SEED_SCRIPT);
        if (!Files.isRegularFile(script)) {
            return fail("找不到种子脚本 " + script.toAbsolutePath()
                    + "。🔴 它必须在库里：本测试是 Java 常量与种子之间唯一的绑定，"
                    + "跳过它等于让 OK_MIN_COUNT 与 R48 的 minCases 各自漂");
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(script, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不动种子脚本 " + script.toAbsolutePath() + "：" + e);
        }

        List<Integer> anchors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (RULE_ROW_ANCHOR.matcher(lines.get(i)).find()) {
                anchors.add(i);
            }
        }
        List<SeedRule> rules = new ArrayList<>(anchors.size());
        for (int index = 0; index < anchors.size(); index++) {
            int anchor = anchors.get(index);
            // 行的结束是下一个锚点；最后一条到 ON DUPLICATE KEY 那行为止
            int end = index + 1 < anchors.size() ? anchors.get(index + 1) : lines.size();
            rules.add(parseRule(lines, anchor, end));
        }
        return List.copyOf(rules);
    }

    /**
     * 解析一行规则
     *
     * <p>🔴 靠<b>固定偏移</b>而不是靠字段个数切分：
     * {@code rule_desc} 有 5 条是跨行的（行间距 14 而不是 10），
     * 而 {@code law_domain} 恒在锚点 +2、{@code expr} 恒在 +3、{@code expr_params} 恒在 +4、
     * {@code target_kind} 恒在 +5 —— 多出来的行都在 +5 之后（{@code message_template} 与
     * {@code fix_hint} 里）。实测 48/48 行命中，0 例外。
     *
     * <p>⚠️ 偏移一旦不成立就<b>直接 fail</b>，不猜、不跳过：
     * 猜出来的解析结果会让后面每一条断言都红得莫名其妙，
     * 而「脚本被重排过」这件事本身就该被人看见（AGENTS.md：增量脚本只能往前走）。
     */
    private static SeedRule parseRule(List<String> lines, int anchor, int end) {
        String code = RULE_ROW_ANCHOR.matcher(lines.get(anchor)).results()
                .findFirst().orElseThrow().group(1);
        String where = code + "（脚本锚点在 " + SEED_SCRIPT + " 里以 ('" + code + "', 开头的那一行）";

        Matcher domain = DOMAIN_LINE.matcher(lineAt(lines, anchor + 2, where, "law_domain"));
        if (!domain.matches()) {
            fail(where + " 的 law_domain / severity 那一条不符合预期形状（锚点 +2）："
                    + lineAt(lines, anchor + 2, where, "law_domain"));
        }
        String expr = quoted(lineAt(lines, anchor + 3, where, "expr"), where, "expr");
        String paramsLine = lineAt(lines, anchor + 4, where, "expr_params");
        String exprParams = paramsLine.trim().equals("NULL,") ? null
                : quoted(paramsLine, where, "expr_params");
        Matcher targetKind = TARGET_KIND_LINE.matcher(lineAt(lines, anchor + 5, where, "target_kind"));
        if (!targetKind.matches()) {
            fail(where + " 的 target_kind 那一条不符合预期形状（锚点 +5）："
                    + lineAt(lines, anchor + 5, where, "target_kind"));
        }

        Integer enabled = null;
        for (int i = anchor + 6; i < end; i++) {
            Matcher matcher = ENABLED_LINE.matcher(lines.get(i));
            if (matcher.find()) {
                enabled = Integer.parseInt(matcher.group(1));
                break;
            }
        }
        if (enabled == null) {
            fail(where + " 找不到行尾那条 enabled / sort / creator …，解析不出 enabled");
        }
        return new SeedRule(code, domain.group(1), domain.group(2), expr, exprParams,
                targetKind.group(1), enabled, anchor);
    }

    private static String lineAt(List<String> lines, int index, String where, String what) {
        if (index >= lines.size()) {
            fail(where + " 的 " + what + " 越界了：脚本只有 " + lines.size() + " 行");
        }
        return lines.get(index);
    }

    /** 剥掉外层引号并把 MySQL 的 {@code ''} 转义还原成 {@code '} */
    private static String quoted(String line, String where, String what) {
        Matcher matcher = QUOTED_LINE.matcher(line);
        if (!matcher.matches()) {
            fail(where + " 的 " + what + " 不是「单独一行的带引号值」这个形状：" + line);
        }
        return matcher.group(1).replace("''", "'");
    }

    /**
     * 从一条 expr 里取出全部事实根
     *
     * <p>🔴 先剥掉单引号字面量再扫：R20 的 expr 里有
     * {@code != 'REAL_ESTATE_MORTGAGE_RESIDENTIAL'}，字面量里的内容不是代码。
     * 这与 {@link QlzgStartupAssertion} 的 {@code stripLiterals} 是同一个道理，
     * 但那边是 private、跨类拿不到，所以这里自己写一份（等长替换，偏移量原样保留）。
     *
     * <p>🔴 剥完还要剔掉 {@link QlzgReviewFactRoots#functionNamespaces()}：
     * {@code math.abs(...)} 里的 {@code math} 是 aviator 的函数库，不是事实根。
     */
    private static Set<String> factRootsOf(String expr) {
        Set<String> roots = new LinkedHashSet<>();
        Matcher matcher = ROOT_REF.matcher(stripLiterals(expr));
        while (matcher.find()) {
            String root = matcher.group(1);
            if (!QlzgReviewFactRoots.functionNamespaces().contains(root)) {
                roots.add(root);
            }
        }
        return roots;
    }

    private static String stripLiterals(String expr) {
        StringBuilder builder = new StringBuilder(expr.length());
        boolean inLiteral = false;
        for (int i = 0; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '\'') {
                // 🔴 '' 是 MySQL 的转义，不是「字面量结束 + 另一个字面量开始」
                if (inLiteral && i + 1 < expr.length() && expr.charAt(i + 1) == '\'') {
                    i++;
                    builder.append("  ");
                    continue;
                }
                inLiteral = !inLiteral;
                builder.append(' ');
                continue;
            }
            builder.append(inLiteral ? ' ' : c);
        }
        return builder.toString();
    }

    // ==================== 断言与路径 ====================

    /**
     * 钉住一份种子值与一个 Java 常量
     *
     * @param consequence 漂移之后<b>用户会看见什么</b>。🔴 必填：
     *                    一句「两边不等」对改的人来说不可操作，
     *                    他要知道的是自己正在制造哪一种静默故障
     */
    private static void assertPinned(String seedWhat, Object seedValue,
                                     String javaWhat, Object javaValue, String consequence) {
        assertEquals(javaValue, seedValue,
                seedWhat + " = " + seedValue + "，而 " + javaWhat + " = " + javaValue + "。"
                        + "🔴 漂移的后果：" + consequence);
    }

    /**
     * 钉住一份种子<b>小数</b>与一个 {@link BigDecimal} 常量
     *
     * <p>🔴 与 {@link #assertPinned} 分开、用 {@code compareTo} 而不是 {@code equals}：
     * {@code JsonUtils} 没开 {@code USE_BIG_DECIMAL_FOR_FLOATS}，脚本里的 {@code 0.20}
     * 解析出来是 scale 1 的 {@code 0.2}，而 Java 常量写成 {@code new BigDecimal("0.20")} 是 scale 2。
     * 两者都是「百分之二十」，而 {@code BigDecimal#equals} 会说它们不等。
     * 用 {@code equals} 的话这条钉<b>恒红</b>，而恒红的钉会被下一个人直接删掉 ——
     * 连同它守的那个阈值与这段理由一起。
     *
     * <p>🔴 {@code compareTo} 并不会放松什么：它照样能抓住「把比率写成百分数」
     * （{@code 20} 与 {@code 0.20}）这个最危险的漂移，
     * 而那个漂移的表现是 R09 恒触发（{@code deviationRate <= 20} 永远成立）。
     * 自检见 {@link #assertPinnedIsNotVacuous}。
     */
    private static void assertPinnedDecimal(String seedWhat, BigDecimal seedValue,
                                            String javaWhat, BigDecimal javaValue,
                                            String consequence) {
        assertEquals(0, javaValue.compareTo(seedValue),
                seedWhat + " = " + seedValue + "，而 " + javaWhat + " = " + javaValue + "。"
                        + "🔴 漂移的后果：" + consequence);
    }

    /**
     * 仓库根 —— 委托给 {@link QlzgSeedRuleScript#repoRoot()}
     *
     * <p>🔴 这里原先是一份<b>逐字相同的副本</b>。两份拷贝的坏处不是重复本身，
     * 而是它让「改一处口径」看起来像「两处都改了」：
     * 认法（有 pom.xml 且直接子目录里 ≥5 个 enlev-module-*）与向上探测的层数（8）
     * 都是会被调的，而调了一份、漏了另一份的表现是<b>两个测试报同一个错</b>，
     * 读的人会以为是仓库布局变了，而不是守卫自己不一致。
     *
     * <p>⚠️ 与 {@code enlev-module-infra} 的 {@code MeteringAppendOnlyGuardTest#repoRoot()}
     * 仍然是副本关系：跨模块拿不到（那是 infra 测试的 private 方法），
     * 而为一个测试专用的路径探测把它塞进 {@code enlev-spring-boot-starter-test} 的 main 源码
     * 会让它进生产 jar，不划算。改了那边记得改 {@code QlzgSeedRuleScript}。
     */
    private static Path repoRoot() {
        return QlzgSeedRuleScript.repoRoot();
    }

}
