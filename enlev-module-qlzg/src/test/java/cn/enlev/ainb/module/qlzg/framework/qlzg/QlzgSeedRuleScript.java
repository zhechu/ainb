package cn.enlev.ainb.module.qlzg.framework.qlzg;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 把种子脚本 07 与它之后<b>每一个</b>改过 {@code qlzg_review_rule} 的增量脚本
 * 叠成<b>当前生效的那一份</b>规则集
 *
 * <h3>🔴 为什么必须有这一份：只读脚本 07 的守卫已经在骗人了</h3>
 * 脚本 07 灌的是 38 开 / 10 关，而<b>库里现在跑的是 29 开 / 19 关</b> ——
 * 差的 10 条由脚本 21 第 4 节翻掉（它们引用了本版本算不出来的事实），
 * 其中 R31 又由脚本 27 随 I6-a 翻回（{@code qlzg_provenance} 的写入方到位了），
 * R27 的 expr 也被脚本 22 收窄过（摘掉了没有数据源的那半个判据）。
 * 一个只读脚本 07 的守卫会对这三件事<b>全部放行</b>，而且它绿得很像样：
 * 它报的数字（38/10）与脚本 07 完全一致，读报告的人不会想到那已经过期了三个脚本。
 *
 * <p>🔴 反过来的做法（把 28/20 与那 20 个规则码<b>硬编码</b>进测试）同样错：
 * 那是把一个事实抄成两份，而本类存在的理由正是「种子是权威、Java 是副本，副本在跑」。
 * 所以这里选择<b>解析</b>后续脚本，而不是记录它们的结果。
 *
 * <h3>🔴 解析不出来就 fail，不猜、不跳过</h3>
 * 一个静默跳过了某条 UPDATE 的解析器，与「只读脚本 07」是同一个故障，
 * 只是更难发现（它看起来是新的）。所以本类的口径是：
 * <ul>
 *   <li>SET 的值认得三种形状：带引号字面量（含 MySQL 的<b>相邻字面量拼接</b>，
 *       即 {@code 'a'\n'b'} 合成 {@code ab}）、整数、{@code NULL}。
 *       认不出的（{@code CONCAT(...)} 这类函数调用）算<b>不可解析</b>；</li>
 *   <li>WHERE 认得 {@code col = 值} 与 {@code col IN (...)}。认不出的
 *       （{@code NOT LIKE}）算<b>不可判定</b>；</li>
 *   <li>一条语句只要<b>碰到</b>了 {@link #SCANNED_COLUMNS} 里的列，
 *       它的值与谓词就必须全部认得 —— 认不出直接 fail，并写明是哪个脚本的哪一句。</li>
 * </ul>
 * 只碰<b>散文列</b>（{@code description} / {@code rule_name} / {@code clause_ref} / {@code sort}）
 * 的语句可以整体跳过：那些列不参与任何断言（它们给人读，不给机器判），
 * 而为了跟上一个 {@code CONCAT} 去写一个 SQL 表达式求值器，
 * 换来的只是「测试里多一份会与 MySQL 语义漂移的实现」。
 * 🔴 跳过是<b>记录在案</b>的：{@link #skippedStatements()} 把它们列出来，
 * 守卫用例会断言「被跳过的语句一条也没碰过受扫列」，于是「悄悄放宽」这条路是堵着的。
 *
 * <h3>⚠️ 不起 Spring、不连库</h3>
 * 与 {@link QlzgSeedRulePinTest} 同一条纪律。它读的是<b>脚本文本</b>，
 * 所以「有人直接改了库」这件事它查不出来 —— 那一侧由脚本自己的自检兜（只能肉眼看）。
 *
 * @author 走进新时代
 */
public final class QlzgSeedRuleScript {

    private QlzgSeedRuleScript() {
    }

    /** 相对仓库根。🔴 增量脚本只能往前走、不许回头改，所以这些文件名是稳定的 */
    private static final String UPDATE_DIR = "sql/mysql/update";
    private static final String SEED_SCRIPT = "2026-10-30-qlzg-07-seed-rules.sql";

    private static final String TABLE = "qlzg_review_rule";

    /**
     * 参与断言的列。🔴 一条 UPDATE 只要碰了这里面任何一列，本类就必须完整看懂它
     *
     * <p>判据是「这一列会不会改变<b>判定结果</b>或<b>判定范围</b>」：
     * {@code expr} / {@code expr_params} 改判定，{@code enabled} / {@code severity} /
     * {@code law_domain} 改它拦不拦人、拦多重，{@code target_kind} 改锚点落在哪一类目标上，
     * 两个模板列改的是<b>渲染时要不要那个事实</b>（处置 6：模板与 expr 共用同一个 env，
     * 所以模板里引用一个算不出来的事实，与 expr 里引用它<b>同样</b>会让整次运行 FAILED）。
     * 而 {@code description} 只是给人看的一段话，写错了不会让任何一条规则改变判定。
     */
    private static final List<String> SCANNED_COLUMNS = List.of(
            "rule_code", "law_domain", "severity", "expr", "expr_params",
            "target_kind", "message_template", "suggestion_template", "enabled");

    /** 认得出的列名 → {@link Rule} 的构造参数序，写死一份是为了在解析处就报错而不是在断言处 */
    private static final List<String> SEED_COLUMNS = List.of(
            "rule_code", "rule_name", "description", "law_domain", "clause_ref", "severity",
            "expr", "expr_params", "target_kind", "message_template", "suggestion_template",
            "enabled", "sort", "creator", "create_time", "updater", "update_time",
            "deleted", "tenant_id");

    /** 值不是字面量 / 整数 / NULL 的那一类（{@code CONCAT(...)}、{@code NOW()} …） */
    private static final String OPAQUE = "\u0000opaque";

    private static final Pattern UPDATE_ANCHOR =
            Pattern.compile("(?i)UPDATE\\s+`?" + TABLE + "`?\\b");

    /**
     * 一条<b>生效中</b>的平台预置规则
     *
     * @param enabled 🔴 是 {@code int} 而不是 {@code Integer}：脚本 07 每一行都显式给了值，
     *                而「{@code null} 按不跑处理」是<b>运行时</b>的口径
     *                （{@code QlzgReviewRuleDO#isEnabled}），种子文本里不该出现第三种状态
     */
    public record Rule(String ruleCode, String ruleName, String description, String lawDomain,
                       String clauseRef, String severity, String expr, String exprParams,
                       String targetKind, String messageTemplate, String suggestionTemplate,
                       int enabled, int sort) {

        Rule with(String column, String value, int enabled) {
            return switch (column) {
                case "law_domain" -> new Rule(ruleCode, ruleName, description, value, clauseRef,
                        severity, expr, exprParams, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "severity" -> new Rule(ruleCode, ruleName, description, lawDomain, clauseRef,
                        value, expr, exprParams, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "expr" -> new Rule(ruleCode, ruleName, description, lawDomain, clauseRef,
                        severity, value, exprParams, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "expr_params" -> new Rule(ruleCode, ruleName, description, lawDomain,
                        clauseRef, severity, expr, value, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "target_kind" -> new Rule(ruleCode, ruleName, description, lawDomain,
                        clauseRef, severity, expr, exprParams, value, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "message_template" -> new Rule(ruleCode, ruleName, description, lawDomain,
                        clauseRef, severity, expr, exprParams, targetKind, value,
                        suggestionTemplate, enabled, sort);
                case "suggestion_template" -> new Rule(ruleCode, ruleName, description, lawDomain,
                        clauseRef, severity, expr, exprParams, targetKind, messageTemplate,
                        value, enabled, sort);
                case "rule_name" -> new Rule(ruleCode, value, description, lawDomain, clauseRef,
                        severity, expr, exprParams, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "description" -> new Rule(ruleCode, ruleName, value, lawDomain, clauseRef,
                        severity, expr, exprParams, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                case "clause_ref" -> new Rule(ruleCode, ruleName, description, lawDomain, value,
                        severity, expr, exprParams, targetKind, messageTemplate,
                        suggestionTemplate, enabled, sort);
                default -> throw new IllegalArgumentException("本类不认这一列：" + column);
            };
        }

        Rule withEnabled(int value) {
            return new Rule(ruleCode, ruleName, description, lawDomain, clauseRef, severity,
                    expr, exprParams, targetKind, messageTemplate, suggestionTemplate,
                    value, sort);
        }

        Rule withSort(int value) {
            return new Rule(ruleCode, ruleName, description, lawDomain, clauseRef, severity,
                    expr, exprParams, targetKind, messageTemplate, suggestionTemplate,
                    enabled, value);
        }

        boolean isEnabled() {
            return enabled == 1;
        }
    }

    /** 一条被本类<b>整体跳过</b>的 UPDATE（只碰散文列的那种），带出处，供守卫断言用 */
    public record Skipped(String script, String columns, String reason) {
    }

    private static List<Rule> seedCache;
    private static List<Rule> effectiveCache;
    private static List<Skipped> skippedCache;

    /**
     * 脚本 07 的<b>原样</b>，不叠加任何后续脚本
     *
     * <p>🔴 这一份仍然要用：「脚本 07 没被回头改过」是一条独立的断言
     * （AGENTS.md：增量脚本只能往前走），而它只有在<b>未经叠加</b>的文本上才成立。
     */
    public static List<Rule> seed() {
        if (seedCache == null) {
            seedCache = parseSeed();
        }
        return seedCache;
    }

    /**
     * <b>当前生效</b>的那一份：脚本 07 按文件名顺序叠加后续每一个 {@code UPDATE qlzg_review_rule}
     *
     * <p>🔴 文件名顺序<b>就是</b>执行顺序（前缀是日期，同日再按编号），
     * 而这个顺序是有语义的：脚本 22 那句 UPDATE 的 WHERE 带着 expr 原文做前置条件，
     * 叠反了它就不命中 —— 与在库上跑反了是同一个结果。
     */
    public static List<Rule> effective() {
        loadEffective();
        return effectiveCache;
    }

    /** {@link #effective()} 按 {@code rule_code} 索引，重复即 fail */
    public static Map<String, Rule> effectiveByCode() {
        Map<String, Rule> map = new LinkedHashMap<>();
        for (Rule rule : effective()) {
            Rule previous = map.put(rule.ruleCode(), rule);
            if (previous != null) {
                fail("rule_code 重复：" + rule.ruleCode() + "（uk_rule_code 全局唯一，库里灌不进去）");
            }
        }
        return Collections.unmodifiableMap(map);
    }

    /** 被整体跳过的语句。🔴 守卫要断言它们一条也没碰过 {@link #SCANNED_COLUMNS} */
    public static List<Skipped> skippedStatements() {
        loadEffective();
        return skippedCache;
    }

    // ==================== 解析脚本 07 ====================

    private static List<Rule> parseSeed() {
        String sql = read(Paths.get(UPDATE_DIR, SEED_SCRIPT));
        List<String> columns = seedColumns(sql);
        if (!columns.equals(SEED_COLUMNS)) {
            fail(SEED_SCRIPT + " 的 INSERT 列清单与本类写死的那一份不一致。\n  脚本：" + columns
                    + "\n  本类：" + SEED_COLUMNS
                    + "\n🔴 别去改 SEED_COLUMNS 让它对上：脚本 07 是已跑过的增量脚本、不许回头改，"
                    + "所以列清单变了只可能是有人新写了一份种子 —— 那要连本类一起重写");
        }

        int insert = indexOfKeyword(sql, "INSERT INTO `" + TABLE + "`", 0, SEED_SCRIPT);
        int values = indexOfKeyword(sql, "VALUES", insert, SEED_SCRIPT);
        List<List<String>> tuples = new ArrayList<>();
        int i = values + "VALUES".length();
        while (true) {
            i = skipBlanks(sql, i, SEED_SCRIPT);
            if (i >= sql.length() || sql.charAt(i) != '(') {
                fail(SEED_SCRIPT + " 的 VALUES 之后第 " + (tuples.size() + 1)
                        + " 行不以 '(' 开头，实际读到：" + around(sql, i));
            }
            Tuple tuple = readTuple(sql, i, SEED_SCRIPT);
            if (tuple.fields().size() != columns.size()) {
                fail(SEED_SCRIPT + " 里 " + tuple.fields().get(0) + " 那一行有 "
                        + tuple.fields().size() + " 个值，而列清单是 " + columns.size() + " 个");
            }
            tuples.add(tuple.fields());
            i = skipBlanks(sql, tuple.next(), SEED_SCRIPT);
            if (i < sql.length() && sql.charAt(i) == ',') {
                i++;
                continue;
            }
            // 🔴 MySQL 8 的行别名：脚本 07 写的是 `) AS src ON DUPLICATE KEY UPDATE … src.`col``，
            //    最后一个元组与 ON DUPLICATE 之间夹着一段 `AS src`。
            //    不认它的话本类会在第 48 行之后 fail —— 而那已经是<b>解析成功</b>的时刻，
            //    报出来的却像是「种子行数不对」，排查的人会去数行
            int tail = skipRowAlias(sql, i, SEED_SCRIPT);
            if (sql.regionMatches(true, tail, "ON DUPLICATE", 0, "ON DUPLICATE".length())) {
                break;
            }
            fail(SEED_SCRIPT + " 的 VALUES 列表在第 " + tuples.size() + " 行之后既不是 ',' 也不是 "
                    + "ON DUPLICATE，实际读到：" + around(sql, i));
        }

        List<Rule> rules = new ArrayList<>(tuples.size());
        for (List<String> fields : tuples) {
            rules.add(toRule(fields, SEED_SCRIPT));
        }
        return List.copyOf(rules);
    }

    private static List<String> seedColumns(String sql) {
        int insert = indexOfKeyword(sql, "INSERT INTO `" + TABLE + "`", 0, SEED_SCRIPT);
        int open = sql.indexOf('(', insert);
        int close = sql.indexOf(')', open);
        if (open < 0 || close < 0) {
            fail(SEED_SCRIPT + " 的 INSERT 语句后面没有列清单");
        }
        List<String> columns = new ArrayList<>();
        for (String part : sql.substring(open + 1, close).split(",")) {
            columns.add(part.trim().replace("`", ""));
        }
        return columns;
    }

    private static Rule toRule(List<String> fields, String where) {
        Map<String, String> byColumn = new LinkedHashMap<>();
        for (int i = 0; i < SEED_COLUMNS.size(); i++) {
            byColumn.put(SEED_COLUMNS.get(i), fields.get(i));
        }
        String code = literal(byColumn.get("rule_code"), where, "rule_code");
        if (!code.matches("R\\d\\d")) {
            fail(where + " 里读到一个不像规则码的 rule_code：" + code);
        }
        return new Rule(code,
                literal(byColumn.get("rule_name"), where, code + ".rule_name"),
                literal(byColumn.get("description"), where, code + ".description"),
                literal(byColumn.get("law_domain"), where, code + ".law_domain"),
                literal(byColumn.get("clause_ref"), where, code + ".clause_ref"),
                literal(byColumn.get("severity"), where, code + ".severity"),
                literal(byColumn.get("expr"), where, code + ".expr"),
                nullable(byColumn.get("expr_params"), where, code + ".expr_params"),
                literal(byColumn.get("target_kind"), where, code + ".target_kind"),
                literal(byColumn.get("message_template"), where, code + ".message_template"),
                literal(byColumn.get("suggestion_template"), where, code + ".suggestion_template"),
                integer(byColumn.get("enabled"), where, code + ".enabled"),
                integer(byColumn.get("sort"), where, code + ".sort"));
    }

    // ==================== 叠加后续脚本 ====================

    private static synchronized void loadEffective() {
        if (effectiveCache != null) {
            return;
        }
        Map<String, Rule> byCode = new LinkedHashMap<>();
        for (Rule rule : seed()) {
            byCode.put(rule.ruleCode(), rule);
        }
        List<Skipped> skipped = new ArrayList<>();

        Path dir = repoRoot().resolve(UPDATE_DIR);
        List<Path> scripts;
        try (Stream<Path> children = Files.list(dir)) {
            scripts = children.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .filter(p -> !p.getFileName().toString().equals(SEED_SCRIPT))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            fail("读不动 " + dir.toAbsolutePath() + "：" + e);
            return;
        }
        for (Path script : scripts) {
            String name = script.getFileName().toString();
            String sql = read(Paths.get(UPDATE_DIR).resolve(name));
            applyUpdates(sql, name, byCode, skipped);
        }

        List<Rule> ordered = new ArrayList<>(byCode.values());
        ordered.sort((a, b) -> a.sort() != b.sort()
                ? Integer.compare(a.sort(), b.sort())
                : a.ruleCode().compareTo(b.ruleCode()));
        effectiveCache = List.copyOf(ordered);
        skippedCache = List.copyOf(skipped);
    }

    private static void applyUpdates(String sql, String script,
                                     Map<String, Rule> byCode, List<Skipped> skipped) {
        Matcher matcher = UPDATE_ANCHOR.matcher(sql);
        while (matcher.find()) {
            int semi = statementEnd(sql, matcher.end());
            String statement = sql.substring(matcher.end(), semi);
            applyOne(statement, script, byCode, skipped);
        }
    }

    private static void applyOne(String statement, String script,
                                 Map<String, Rule> byCode, List<Skipped> skipped) {
        int setAt = indexOfKeyword(statement, "SET", 0, script);
        int whereAt = indexOfKeyword(statement, "WHERE", setAt, script);
        String setText = statement.substring(setAt + 3, whereAt);
        String whereText = statement.substring(whereAt + 5);

        List<Assignment> assignments = parseAssignments(setText, script);
        boolean touchesScanned = assignments.stream()
                .anyMatch(a -> SCANNED_COLUMNS.contains(a.column()));
        Predicate parsedWhere = parseWhere(whereText, script);

        if (!parsedWhere.evaluable() || assignments.stream().anyMatch(a -> OPAQUE.equals(a.value()))) {
            if (touchesScanned) {
                fail(script + " 里有一句 UPDATE " + TABLE + " 碰到了受扫列，而本类看不懂它：\n"
                        + statement.trim()
                        + "\n🔴 别把那一列从 SCANNED_COLUMNS 里摘掉来让它过去 —— "
                        + "那等于宣布「这一列改了也不用管」。正确做法是扩本类的解析器，"
                        + "或者把那句 UPDATE 改写成认得的形状（字面量 / 整数 / NULL）");
            }
            List<String> columns = assignments.stream().map(Assignment::column).toList();
            skipped.add(new Skipped(script, String.join("、", columns),
                    parsedWhere.evaluable() ? "SET 的值是函数调用" : "WHERE 里有认不出的谓词"));
            return;
        }

        List<String> hit = new ArrayList<>();
        for (Rule rule : byCode.values()) {
            if (parsedWhere.test(rule)) {
                hit.add(rule.ruleCode());
            }
        }
        if (hit.isEmpty()) {
            fail(script + " 里有一句 UPDATE " + TABLE + " 一行也没命中：\n" + statement.trim()
                    + "\n🔴 WHERE 通常带着「改之前的原文」做前置条件（好让 affected rows 可核对），"
                    + "所以命中 0 行意味着本类叠出来的状态与库里不一致 —— "
                    + "要么是本类漏看了前面某一句 UPDATE，要么是那句前置条件已经被别的脚本改掉了");
        }
        for (String code : hit) {
            Rule rule = byCode.get(code);
            for (Assignment assignment : assignments) {
                rule = applyAssignment(rule, assignment, script);
            }
            byCode.put(code, rule);
        }
    }

    private static Rule applyAssignment(Rule rule, Assignment assignment, String script) {
        String column = assignment.column();
        String value = assignment.value();
        if (OPAQUE.equals(value)) {
            fail(script + " 给受扫列 " + column + " 赋了一个本类认不出的值");
        }
        if ("enabled".equals(column)) {
            return rule.withEnabled(Integer.parseInt(value));
        }
        if ("sort".equals(column)) {
            return rule.withSort(Integer.parseInt(value));
        }
        if ("rule_code".equals(column)) {
            fail(script + " 改了 rule_code —— 那会让 qlzg_review_run 里的历史命中记录"
                    + "再也解释不了自己判的是什么（脚本 07 处置 5 钉的就是这一件事）");
        }
        return rule.with(column, value, rule.enabled());
    }

    /** 一个 {@code col = value} 赋值。{@code value} 为 {@link #OPAQUE} 时表示认不出 */
    private record Assignment(String column, String value) {
    }

    private static List<Assignment> parseAssignments(String text, String script) {
        List<Assignment> out = new ArrayList<>();
        for (String part : splitTopLevel(text, ',')) {
            int eq = indexOfKeyword(part, "=", 0, script);
            if (eq < 0) {
                fail(script + " 的 SET 里有一段不是「列 = 值」：" + part.trim());
            }
            String column = part.substring(0, eq).trim().replace("`", "");
            out.add(new Assignment(column, parseValue(part.substring(eq + 1).trim(), script)));
        }
        if (out.isEmpty()) {
            fail(script + " 的 UPDATE 一句赋值都没有");
        }
        return out;
    }

    /**
     * 认一个 SET 右侧的值
     *
     * <p>🔴 认<b>相邻字面量拼接</b>：MySQL 把 {@code 'a'\n'b'} 读成 {@code ab}，
     * 而脚本 22 给 R27 写的那段 description 正是这个形状（一行写不下）。
     * 不认它的话那一段会被解析成 {@code a}，剩下的 {@code 'b'} 变成一个认不出的尾巴 ——
     * 于是本类要么 fail（还好），要么在别处静默丢掉半句话。
     */
    private static String parseValue(String text, String script) {
        String trimmed = text.trim();
        if (trimmed.startsWith("'")) {
            StringBuilder sb = new StringBuilder();
            int i = 0;
            while (true) {
                i = skipBlanks(trimmed, i, script);
                if (i >= trimmed.length() || trimmed.charAt(i) != '\'') {
                    if (sb.length() == 0) {
                        return OPAQUE;
                    }
                    fail(script + " 的字面量后面跟着认不出的东西：" + around(trimmed, i));
                }
                int[] end = new int[1];
                sb.append(readLiteral(trimmed, i, script, end));
                i = end[0];
                if (i >= trimmed.length()) {
                    return sb.toString();
                }
                int next = skipBlanks(trimmed, i, script);
                if (next < trimmed.length() && trimmed.charAt(next) == '\'') {
                    i = next;
                    continue;
                }
                fail(script + " 的字面量后面跟着认不出的东西：" + around(trimmed, i));
            }
        }
        if (trimmed.equalsIgnoreCase("NULL")) {
            return null;
        }
        if (trimmed.matches("-?\\d+")) {
            return trimmed;
        }
        return OPAQUE;
    }

    /**
     * WHERE 的判定。{@code evaluable = false} 表示有认不出的谓词，
     * 此时 {@link #test} 一律返回 {@code false}（宁可一行不改，也不要改错行）
     *
     * <p>🔴 等值谓词是<b>一张表</b>，不是一个字段：脚本 22 给 R27 那句写的是
     * {@code WHERE rule_code = 'R27' AND expr = '<改之前的原文>'} —— <b>两个</b>等值。
     * 只留一个槽位的写法会在第二个等值上返回 {@link #UNEVALUABLE}，
     * 于是「碰了受扫列（{@code expr} / {@code suggestion_template}）却看不懂」→ fail，
     * 而报错指向的是一句<b>完全合法</b>的 SQL。
     *
     * <p>⚠️ 这类缺陷的坏处在它<b>挑脚本</b>：脚本 21 那几句 WHERE 只写了一个等值，
     * 一路绿灯，直到 22 才响 —— 而那时读报错的人第一反应是去怀疑刚写的脚本 22。
     * 带原文做前置条件是这批脚本的<b>惯例</b>（为了让 affected rows 可核对），
     * 所以两个等值不是例外，是常态。
     *
     * @param equals 列名 → 期望值，<b>按 WHERE 里出现的顺序</b>；{@code enabled} 不在这里，
     *               走 {@link #enabledEquals}（它是整数，值域与语义都不同于文本列）
     */
    private record Predicate(boolean evaluable, List<String> codes, Map<String, String> equals,
                             Integer enabledEquals) {

        boolean test(Rule rule) {
            if (!evaluable) {
                return false;
            }
            if (codes != null && !codes.contains(rule.ruleCode())) {
                return false;
            }
            for (Map.Entry<String, String> entry : equals.entrySet()) {
                if (!Objects.equals(entry.getValue(), valueOf(rule, entry.getKey()))) {
                    return false;
                }
            }
            return enabledEquals == null || rule.enabled() == enabledEquals;
        }

        /**
         * 读一列的当前值
         *
         * <p>🔴 认不出的列名<b>抛</b>而不是返回 {@code null}：返回 null 的表现是
         * 「这条谓词一行也不命中」→ {@link #applyOne} 报「一行也没命中」→
         * 读的人去查「是不是前面某句 UPDATE 漏叠了」，而真实原因是本类压根不认识那一列。
         * 一句指错方向的报错比一次抛出来更贵。
         */
        private static String valueOf(Rule rule, String column) {
            return switch (column) {
                case "rule_code" -> rule.ruleCode();
                case "law_domain" -> rule.lawDomain();
                case "severity" -> rule.severity();
                case "expr" -> rule.expr();
                case "expr_params" -> rule.exprParams();
                case "target_kind" -> rule.targetKind();
                case "message_template" -> rule.messageTemplate();
                case "suggestion_template" -> rule.suggestionTemplate();
                case "rule_name" -> rule.ruleName();
                case "description" -> rule.description();
                case "clause_ref" -> rule.clauseRef();
                default -> fail("WHERE 里比了本类不认识的一列：" + column
                        + "\n🔴 别把它加进 valueOf 就完事 —— 先确认 Rule 记录里有这一列的值，"
                        + "没有的话要连 SEED_COLUMNS / Assignment 一起补，"
                        + "否则它会永远比成「null == 某个字面量」，即恒不命中");
            };
        }
    }

    private static Predicate parseWhere(String text, String script) {
        List<String> codes = null;
        Map<String, String> equals = new LinkedHashMap<>();
        Integer enabledEquals = null;
        for (String part : splitOnAnd(text)) {
            String predicate = part.trim();
            if (predicate.isEmpty()) {
                continue;
            }
            Matcher in = Pattern.compile("(?is)^`?(\\w+)`?\\s+IN\\s*\\((.*)\\)$").matcher(predicate);
            if (in.matches()) {
                String col = in.group(1);
                if (!"rule_code".equals(col)) {
                    return UNEVALUABLE;
                }
                List<String> list = new ArrayList<>();
                for (String item : splitTopLevel(in.group(2), ',')) {
                    String value = parseValue(item.trim(), script);
                    if (OPAQUE.equals(value) || value == null) {
                        return UNEVALUABLE;
                    }
                    list.add(value);
                }
                codes = list;
                continue;
            }
            int eq = predicate.indexOf('=');
            if (eq > 0) {
                String col = predicate.substring(0, eq).trim().replace("`", "");
                String value = parseValue(predicate.substring(eq + 1).trim(), script);
                if (OPAQUE.equals(value)) {
                    return UNEVALUABLE;
                }
                if ("enabled".equals(col)) {
                    enabledEquals = value == null ? null : Integer.valueOf(value);
                    if (enabledEquals == null) {
                        return UNEVALUABLE;
                    }
                } else {
                    // 🔴 同一列比两次（col = 'a' AND col = 'b'）在 SQL 里恒假，
                    //    在本类里会变成「后一次覆盖前一次」= 恒真的一半。两者都比
                    //    「看不懂」更坏，所以直接判不可求值。
                    if (value == null || equals.putIfAbsent(col, value) != null) {
                        return UNEVALUABLE;
                    }
                }
                continue;
            }
            return UNEVALUABLE;
        }
        if (codes == null && equals.isEmpty() && enabledEquals == null) {
            return UNEVALUABLE;
        }
        return new Predicate(true, codes, Map.copyOf(equals), enabledEquals);
    }

    /**
     * 🔴 认不出的谓词<b>不在这里 fail</b>：调用方还要看 SET 的值认不认得，
     * 两处一起判才说得清是「哪一半坏了」。所以这里只返回一个恒不命中的判定，
     * 由 {@link #applyOne} 决定是跳过（只碰散文列）还是 fail（碰了受扫列）。
     */
    private static final Predicate UNEVALUABLE = new Predicate(false, null, Map.of(), null);

    private static List<String> splitOnAnd(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inLiteral = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'') {
                if (inLiteral && i + 1 < text.length() && text.charAt(i + 1) == '\'') {
                    current.append("''");
                    i++;
                    continue;
                }
                inLiteral = !inLiteral;
                current.append(c);
                continue;
            }
            if (!inLiteral && (c == ' ' || c == '\n' || c == '\r' || c == '\t')
                    && text.regionMatches(true, i + 1, "AND", 0, 3)
                    && isDelimiter(text, i + 4)) {
                out.add(current.toString());
                current.setLength(0);
                i += 3;
                continue;
            }
            current.append(c);
        }
        out.add(current.toString());
        return out;
    }

    private static boolean isDelimiter(String text, int index) {
        if (index >= text.length()) {
            return true;
        }
        char c = text.charAt(index);
        return c == ' ' || c == '\n' || c == '\r' || c == '\t';
    }

    // ==================== 词法 ====================

    private record Tuple(List<String> fields, int next) {
    }

    /**
     * 读一个 {@code ( … )} 元组，返回<b>原文</b>（带引号的仍带着引号）
     *
     * <p>🔴 括号深度要数：{@code NOW()} 里有一对括号，
     * 而它在每一行的 {@code create_time} 上。不数的话第一个 {@code )} 就把行截断了。
     */
    private static Tuple readTuple(String sql, int open, String script) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inLiteral = false;
        int depth = 0;
        int i = open;
        for (; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (inLiteral) {
                current.append(c);
                if (c == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        current.append('\'');
                        i++;
                        continue;
                    }
                    inLiteral = false;
                }
                continue;
            }
            if (c == '\'') {
                inLiteral = true;
                current.append(c);
                continue;
            }
            if (c == '(') {
                depth++;
                if (depth == 1) {
                    continue;
                }
                current.append(c);
                continue;
            }
            if (c == ')') {
                depth--;
                if (depth == 0) {
                    fields.add(current.toString().trim());
                    return new Tuple(fields, i + 1);
                }
                current.append(c);
                continue;
            }
            if (c == ',' && depth == 1) {
                fields.add(current.toString().trim());
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        return fail(script + " 的元组从第 " + open + " 个字符开始，到文件末尾都没闭合");
    }

    /** 读一个字面量（{@code i} 指向开引号），把内容写进返回值、把结束位置写进 {@code end[0]} */
    private static String readLiteral(String sql, int i, String script, int[] end) {
        StringBuilder sb = new StringBuilder();
        for (int p = i + 1; p < sql.length(); p++) {
            char c = sql.charAt(p);
            if (c != '\'') {
                sb.append(c);
                continue;
            }
            if (p + 1 < sql.length() && sql.charAt(p + 1) == '\'') {
                sb.append('\'');
                p++;
                continue;
            }
            end[0] = p + 1;
            return sb.toString();
        }
        return fail(script + " 的字面量从第 " + i + " 个字符开始，到末尾都没闭合");
    }

    /** 按顶层分隔符切分，忽略字面量与括号内部的分隔符 */
    private static List<String> splitTopLevel(String text, char delimiter) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inLiteral = false;
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inLiteral) {
                current.append(c);
                if (c == '\'') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\'') {
                        current.append('\'');
                        i++;
                        continue;
                    }
                    inLiteral = false;
                }
                continue;
            }
            if (c == '\'') {
                inLiteral = true;
                current.append(c);
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == delimiter && depth == 0) {
                out.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.append(c);
        }
        out.add(current.toString());
        return out;
    }

    /** 找一条语句的结尾分号（跳过字面量里的分号与 {@code --} 注释） */
    private static int statementEnd(String sql, int from) {
        boolean inLiteral = false;
        for (int i = from; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (inLiteral) {
                if (c == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inLiteral = false;
                }
                continue;
            }
            if (c == '\'') {
                inLiteral = true;
                continue;
            }
            if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                int newline = sql.indexOf('\n', i);
                i = newline < 0 ? sql.length() : newline;
                continue;
            }
            if (c == ';') {
                return i;
            }
        }
        return sql.length();
    }

    /**
     * 跳过 VALUES 列表末尾那段行别名（{@code AS src}），返回它之后的位置
     *
     * <p>⚠️ 只认<b>带 {@code AS}</b> 的那一种。MySQL 也允许 {@code ) src ON DUPLICATE …}，
     * 但裸标识符与「下一条语句的第一个词」在文本上分不开 ——
     * 认它的话，一个<b>没有</b> ON DUPLICATE 的 INSERT 会被本类吃掉一个词再往下走，
     * 而那种脚本本类现在压根不支持，该 fail 就得 fail。
     */
    private static int skipRowAlias(String sql, int from, String script) {
        int i = skipBlanks(sql, from, script);
        if (!sql.regionMatches(true, i, "AS", 0, 2) || !isDelimiter(sql, i + 2)) {
            return i;
        }
        int start = skipBlanks(sql, i + 2, script);
        int end = start;
        while (end < sql.length()) {
            char c = sql.charAt(end);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '`') {
                break;
            }
            end++;
        }
        if (end == start) {
            fail(script + " 的 VALUES 列表末尾有一个 AS，而它后面没有行别名：" + around(sql, start));
        }
        return skipBlanks(sql, end, script);
    }

    /** 跳过空白与 {@code --} / {@code /* *}{@code /} 注释 */
    private static int skipBlanks(String sql, int from, String script) {
        int i = from;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                int newline = sql.indexOf('\n', i);
                i = newline < 0 ? sql.length() : newline + 1;
                continue;
            }
            if (c == '/' && i + 1 < sql.length() && sql.charAt(i + 1) == '*') {
                int close = sql.indexOf("*/", i + 2);
                if (close < 0) {
                    fail(script + " 的块注释从第 " + i + " 个字符开始，到末尾都没闭合");
                }
                i = close + 2;
                continue;
            }
            return i;
        }
        return i;
    }

    /**
     * 找一个<b>不在字面量与注释里</b>的关键字
     *
     * <p>🔴 不能用 {@code sql.indexOf(...)}：脚本 07 的处置说明里到处在提
     * {@code VALUES} / {@code SET} 这类词，而那些是给人读的注释。
     */
    private static int indexOfKeyword(String sql, String keyword, int from, String script) {
        boolean inLiteral = false;
        for (int i = Math.max(0, from); i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (inLiteral) {
                if (c == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inLiteral = false;
                }
                continue;
            }
            if (c == '\'') {
                inLiteral = true;
                continue;
            }
            if (c == '-' && i + 1 < sql.length() && sql.charAt(i + 1) == '-') {
                int newline = sql.indexOf('\n', i);
                i = newline < 0 ? sql.length() : newline;
                continue;
            }
            if (sql.regionMatches(true, i, keyword, 0, keyword.length())) {
                return i;
            }
        }
        return fail(script + " 里找不到关键字 " + keyword);
    }

    private static String literal(String raw, String script, String what) {
        String value = nullable(raw, script, what);
        if (value == null) {
            fail(script + " 的 " + what + " 是 NULL，而这一列 NOT NULL");
        }
        return value;
    }

    private static String nullable(String raw, String script, String what) {
        if (raw == null) {
            fail(script + " 的 " + what + " 缺失");
        }
        String trimmed = raw.trim();
        if (trimmed.equalsIgnoreCase("NULL")) {
            return null;
        }
        if (!trimmed.startsWith("'")) {
            fail(script + " 的 " + what + " 不是带引号的字面量：" + around(trimmed, 0));
        }
        int[] end = new int[1];
        String value = readLiteral(trimmed, 0, script, end);
        if (end[0] != trimmed.length()) {
            fail(script + " 的 " + what + " 在字面量之后还有内容：" + around(trimmed, end[0]));
        }
        return value;
    }

    /**
     * 读一个<b>裸</b>整数（{@code enabled} / {@code sort}）
     *
     * <p>🔴 不走 {@link #literal}：那一个要求带引号，而 {@code 1, 10, '1', NOW(), …} 里
     * 头两个是数字、第三个才是字面量（{@code creator}）。
     * 把两者混用的表现是「R01.enabled 不是带引号的字面量：…1…」——
     * 一句指着一个<b>正确</b>的值的报错，读的人会去改脚本。
     */
    private static int integer(String raw, String script, String what) {
        if (raw == null) {
            fail(script + " 的 " + what + " 缺失");
        }
        String value = raw.trim();
        if (!value.matches("-?\\d+")) {
            fail(script + " 的 " + what + " 不是裸整数：" + around(value, 0));
        }
        return Integer.parseInt(value);
    }

    private static String around(String sql, int index) {
        int from = Math.max(0, index - 20);
        int to = Math.min(sql.length(), index + 40);
        return "…" + sql.substring(from, to).replace('\n', ' ') + "…";
    }

    // ==================== 路径 ====================

    private static String read(Path relative) {
        Path path = repoRoot().resolve(relative);
        if (!Files.isRegularFile(path)) {
            return fail("找不到 " + path.toAbsolutePath()
                    + "。🔴 它必须在库里：本类是「种子文本」与「跑着的规则」之间唯一的绑定");
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return fail("读不动 " + path.toAbsolutePath() + "：" + e);
        }
    }

    /**
     * 仓库根 —— 本包内<b>唯一</b>的一份实现，{@code QlzgSeedRulePinTest} 委托到这里
     *
     * <p>🔴 与 {@code enlev-module-infra} 的 {@code MeteringAppendOnlyGuardTest#repoRoot()}
     * 仍然是<b>副本</b>关系（认法与向上探测的层数都相同）。跨模块拿不到——那是 infra 测试的
     * private 方法；而为一个测试专用的路径探测把它塞进 {@code enlev-spring-boot-starter-test}
     * 的 main 源码会让它进生产 jar，不划算。改了那边记得改这边。
     *
     * <p>⚠️ <b>包内</b>可见而不是 private：{@code QlzgSeedRulePinTest} 要用。
     * 那里原先是一份逐字相同的副本，已经改成委托了——两份拷贝的坏处不是重复本身，
     * 而是「改一处口径」看起来像「两处都改了」，而调了一份漏了另一份的表现是
     * <b>两个测试报同一个错</b>，读的人会以为仓库布局变了，而不是守卫自己不一致。
     */
    static Path repoRoot() {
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

}
