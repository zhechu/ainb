package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.fielddef.QlzgFieldDefMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgReviewRuleMapper;
import cn.enlev.ainb.module.qlzg.engine.rule.QlzgRuleExprPaths;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 启凌智估的启动期断言 —— 守住「扩展字段与复核规则之间的隔离」（§11.20.4 三条铁律里的第 3 条）
 *
 * <h3>🔴 为什么必须有这个类，而不是把铁律写在注释里</h3>
 * 铁律 1 说的是「凡是 R01–R48 要判定的字段，绝不落在 {@code ext_json} 里」。
 * 它是一条<b>人不该违反</b>的约定，而 🔴 <b>只有约定没有断言的规则，在第 3 个季度一定会被违反</b> ——
 * 那时字段已经在 {@code ext_json} 里、规则已经在读它、机构已经依赖它，
 * 改回来的成本是重新设计。
 *
 * <p>违反之后的坏状态为什么修不了：{@code ext_json} 里的字段机构可以随时改名、停用、换控件类型，
 * 而一份报告要在 30 年后被调出来举证。让复核结论依赖这样一个字段，
 * 等到发现的时候字段早被改名过了，历史命中记录<b>无法解释</b> ——
 * 那不是一个能事后修的状态，所以只能在它进来的那一刻就不让它进来。
 *
 * <h3>🔴 为什么是启动期，而不只是「保存规则时校验」</h3>
 * 两个都要，但启动期这一个不能省：保存时校验只拦得住「通过界面加规则」，
 * 拦不住<b>规则种子 SQL</b> —— R01–R48 是随增量脚本入库的，不走界面。
 * 而本仓<b>没有任何自动建表 / 迁移机制</b>（无 Flyway / Liquibase / {@code spring.sql.init}），
 * SQL 是人手写、手工跑的，所以种子脚本是本项目最容易绕过应用层校验的一条路。
 *
 * <h3>🔴 为什么是 {@code throw} 而不是 {@code log.warn}</h3>
 * 一条 warn 在 3000 行启动日志里的存活时间是<b>一次重启</b>。
 * 形状照抄本仓唯一的另一处「拒绝启动」—— {@code RequiredConfigEnvironmentPostProcessor}：
 * 一个 {@code IllegalStateException}，消息是多行文本块，把「为什么」与「怎么修」一起说清楚。
 *
 * <p>⚠️ 所以这里<b>刻意不注册 ErrorCode</b>。脚本 05 的 DDL 注释里写了
 * 「启动期硬断言 → {@code REVIEW_RULE_REFERENCES_EXT_JSON}」，那个码属于 §11.20.4 说的
 * <b>另一条</b>防线：I5 在界面上保存规则时的校验 —— 那是一次 API 调用，有请求、有响应体、
 * 有全局异常处理器来翻译错误码。启动期没有这些，一个数字错误码对读启动日志的运维没有任何用处，
 * 他要的是规则编号与那条 expr 的原文。
 *
 * <p>✅ I5-e 已落保存校验（{@code QlzgReviewRuleServiceImpl}，抛
 * {@code REVIEW_RULE_REFERENCES_EXT_JSON}）。🔴 两边的<b>判据是同一份</b> ——
 * {@link QlzgRuleExprPaths#extPathsOf}，本类不再自己扫文本。
 * 两份拷贝的坏法很具体：一边放宽一点，就出现「配置页存得下、重启后应用起不来」，
 * 而那是私有化现场最难排的一类故障（改规则的人不在场，起不来的是整个后端）。
 *
 * <h3>🔴 为什么是 {@code ApplicationRunner} 而不是 {@code @PostConstruct}</h3>
 * 测试 #37⑤ 专门断言这一条。{@code @PostConstruct} 跑在 Bean 初始化期，
 * 那时它依赖的 Mapper 可能还没被 MyBatis 装配完，而<b>更早</b>的问题是：
 * 本仓的规则种子由<b>手工跑 SQL</b> 入库，不是由某个 Runner 灌的，
 * 所以「跑在种子之后」这件事在应用内没有对手 —— 真正的对手是「跑得太早以至于什么都没读到」。
 * 一个什么都没读到的断言不报错，它<b>静默地什么都不检查</b>，长得跟「一切正常」一模一样。
 * {@code ApplicationRunner} 跑在上下文 refresh 完成之后，是本仓所有 Runner 的统一位置
 * （{@code ResourceMigrateRunner} / {@code GrantMigrateRunner} / {@code PermissionScanRunner}）。
 *
 * <p>⚠️ 刻意<b>不加 {@code @Order}</b>：不加就是 {@code Ordered.LOWEST_PRECEDENCE}，
 * 即「排在所有 Runner 的最后」。这正是想要的 —— 将来若真加了灌 qlzg 种子的 Runner，
 * 本断言自动排在它后面，不需要有人记得回来调这个数字。
 *
 * <h3>🔴 扫描面是<b>三列</b>：{@code expr} + {@code message_template} + {@code suggestion_template}</h3>
 * 两个模板列用的是与 {@code expr} <b>同一个</b>变量命名空间
 * （种子里的实际形状是 {@code 报告缺少 ${sections.missingRequiredCount} 个必填章节}），
 * 所以一个 {@code ${subject.ext.内部风险等级}} 同样会让规则引擎去读扩展字段，同样坏铁律 1。
 * 而 {@code QlzgRuleFactLoader} 压根<b>不装载</b>扩展字段，那个占位符渲染不出来、
 * {@code renderTemplate} 又对查不到的占位符<b>原样留着</b>，
 * 于是评估师在命中提示上读到一句带着 {@code ${subject.ext.内部风险等级}} 的文案 ——
 * 判定早就给出结论了，一次都不报错，只有那句话是坏的。
 *
 * <p>🔴 但模板那两列<b>只</b>扫 {@code ${...}} 内部（{@link QlzgRuleExprPaths#templateExtPathsOf}）：
 * 模板其余部分是给人读的中文散文，「详见 ext_json 说明」这类句子是完全合法的写法，
 * 而 {@code extPathsOf} 的字界断言认的是「前后不是 {@code [A-Za-z0-9_$]}」——
 * 全角括号<b>正是</b>这样的字符，于是那句散文会命中。整段扫的后果是
 * 一家机构写了一句好心的建议文案，下一次重启<b>整个后端起不来</b>，
 * 而 🔴 一条红得没道理的断言会被下一个人直接删掉，连同它守的那条铁律一起。
 *
 * <p>⚠️ 两件事的严重度也不同，所以「先扫 expr、后补模板」曾经是合理的次序：
 * {@code expr} 里引用 ext 会<b>静默改变复核结论</b>（求值取不到 → 命中或不命中都无从解释）；
 * 模板里引用 ext 会在报告上<b>渲染出一个看得见的空值</b>，是显性缺陷。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class QlzgStartupAssertion implements ApplicationRunner {

    @Resource
    private QlzgReviewRuleMapper reviewRuleMapper;

    @Resource
    private QlzgFieldDefMapper fieldDefMapper;

    @Override
    public void run(ApplicationArguments args) {
        Check exprCheck = checkNoRuleReferencesExt();
        Check visibleCheck = checkRuleVisibleNeverSet();

        List<String> violations = new ArrayList<>(exprCheck.violations());
        violations.addAll(visibleCheck.violations());
        if (!violations.isEmpty()) {
            // 🔴 收集全部违规再一次性报出来，不是撞到第一条就抛：
            //    「改一条、重启、撞下一条、再重启」在私有化现场是按小时计的往返，
            //    而 RequiredConfigEnvironmentPostProcessor 已经是这个口径（列全所有缺失项）
            throw new IllegalStateException(buildFailureMessage(violations));
        }
        // 🔴 两条都真跑过才说「通过」：有一条被跳过时那句 WARN 已经说清楚了，
        //    这里再补一句「通过」会把它盖掉，而「通过」与「没检查」在日志里必须长得不同
        if (exprCheck.ran() && visibleCheck.ran()) {
            log.info("[QlzgStartupAssertion][扩展字段与复核规则的隔离断言通过 —— {}；{}]",
                    exprCheck.summary(), visibleCheck.summary());
        }
    }

    /**
     * 断言 ①：没有任何规则的三列文本（{@code expr} 与两个模板列）引用扩展字段路径
     */
    private Check checkNoRuleReferencesExt() {
        List<QlzgReviewRuleDO> rules;
        try {
            rules = reviewRuleMapper.selectAllAcrossTenants();
        } catch (BadSqlGrammarException ex) {
            return skipped("qlzg_review_rule", ex);
        }

        List<String> violations = new ArrayList<>();
        int columns = 0;
        for (QlzgReviewRuleDO rule : rules) {
            columns += scanRuleForExtPaths(rule, violations);
        }
        return new Check(true,
                StrUtil.format("{} 条规则、共 {} 个非空文本列（expr / message_template / "
                                + "suggestion_template）逐列扫过，无一处引用扩展字段路径",
                        rules.size(), columns),
                violations);
    }

    /**
     * 扫一条规则的三列文本，把违规追加进 {@code sink}，返回<b>真扫了几列</b>
     *
     * <p>⚠️ 空列跳过而不是报错：拦一条空 {@code expr} 只会逼人填一句假表达式绕过去，
     * 而「规则必须有 expr」是 I5-e 保存校验的事（{@code REVIEW_RULE_EXPR_REQUIRED}），
     * 不是扩展字段隔离的事。两个模板列本来就可空 ——
     * 不写模板的规则命中时显示的是 {@code rule_name}，那是合法的形状。
     *
     * <p>🔴 三列<b>全扫完再返回</b>，不是撞到第一处就停：一条规则可能三列都坏了，
     * 而「改一处、重启、撞下一处」在私有化现场是按小时计的往返
     * （与 {@link #run} 里「收集全部违规再一次性报出来」是同一条口径）
     */
    private static int scanRuleForExtPaths(QlzgReviewRuleDO rule, List<String> sink) {
        int scanned = 0;
        if (StrUtil.isNotBlank(rule.getExpr())) {
            scanned++;
            Set<String> paths = QlzgRuleExprPaths.extPathsOf(rule.getExpr());
            if (!paths.isEmpty()) {
                sink.add(describeRule(rule, "expr", rule.getExpr(), paths));
            }
        }
        if (StrUtil.isNotBlank(rule.getMessageTemplate())) {
            scanned++;
            Set<String> paths = QlzgRuleExprPaths.templateExtPathsOf(rule.getMessageTemplate());
            if (!paths.isEmpty()) {
                sink.add(describeRule(rule, "message_template", rule.getMessageTemplate(), paths));
            }
        }
        if (StrUtil.isNotBlank(rule.getSuggestionTemplate())) {
            scanned++;
            Set<String> paths = QlzgRuleExprPaths.templateExtPathsOf(rule.getSuggestionTemplate());
            if (!paths.isEmpty()) {
                sink.add(describeRule(rule, "suggestion_template", rule.getSuggestionTemplate(), paths));
            }
        }
        return scanned;
    }

    /**
     * 断言 ②：{@code qlzg_field_def.rule_visible} 全库恒为 0
     */
    private Check checkRuleVisibleNeverSet() {
        List<QlzgFieldDefDO> rows;
        try {
            rows = fieldDefMapper.selectByRuleVisibleAcrossTenants(QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN);
        } catch (BadSqlGrammarException ex) {
            return skipped("qlzg_field_def", ex);
        }
        if (rows.isEmpty()) {
            return new Check(true, "qlzg_field_def 全库无 rule_visible=1 的行", List.of());
        }

        List<String> offenders = new ArrayList<>();
        for (QlzgFieldDefDO row : rows) {
            offenders.add(StrUtil.format("id={}「{}」（field_key={}，宿主 {}，{}）",
                    row.getId(), row.getFieldLabel(), row.getFieldKey(), row.getEntityType(),
                    row.platformPreset() ? "tenant_id=0，平台预置" : "tenant_id=" + row.getTenantId() + "，机构自建"));
        }
        return new Check(true, "qlzg_field_def 全库无 rule_visible=1 的行", List.of(
                StrUtil.format("qlzg_field_def 出现了 {} 行 rule_visible={}（该列恒为 0，没有任何界面能改它）：\n{}",
                        rows.size(), QlzgFieldDefDO.RULE_VISIBLE_FORBIDDEN, String.join("\n", offenders))));
    }

    /**
     * 一条断言的三件事：跑了没有、跑了的话摘要是什么、以及违规清单
     *
     * <p>🔴 {@code ran} 这个字段是<b>必须</b>的，不能靠 {@code violations.isEmpty()} 代替：
     * 「跑了、干净」与「没跑成」都返回空清单，而两者在日志里必须长得不同 ——
     * 后者是「本次启动没有任何东西在守这条铁律」，前者才是「通过」。
     * 测试 #37⑤ 要防的正是把这两者混成一个。
     */
    private record Check(boolean ran, String summary, List<String> violations) {
    }

    /**
     * 读不出表时的处置：<b>大声说「这一条没检查」，但不拦启动</b>
     *
     * <h3>🔴 为什么不直接让它抛</h3>
     * 本仓有两份 dump：{@code ainb-professional-init.sql}（212 张表 + qlzg 增量脚本 → 260 张）
     * 与 {@code ainb-init.sql}（123 张表，<b>没有任何 qlzg 表</b>）。
     * 后者那份的既定性质是「导完<b>后端能起</b>，只是 qlzg / AI / Agent 那几块报表不存在」。
     * 让本断言在表缺失时抛异常，会把「启凌智估没装」升级成「整个应用起不来」，
     * 连带把另外五个模块一起打死 —— 那是一次真实的部署回归。
     *
     * <h3>🔴 但「吞掉 SQL 错误」本身就是一个静默失效的口子，所以这里收窄到只吞一种</h3>
     * 只 catch {@link BadSqlGrammarException}（MySQL 1146 表不存在 / 1054 列不存在，
     * H2 42102 / 42122 同样翻译成它），并且 WARN 里带上原始 SQL 错误全文 +
     * 一句「这不代表检查通过」。库连不上、权限不够、SQL 超时那些一律<b>照抛</b> ——
     * 那些是环境问题，环境坏了就该起不来。
     *
     * <p>⚠️ 代价是：若哪天有人把 {@code rule_visible} 这一列改名，本断言会退化成一条 WARN
     * 而不再守任何东西。这是<b>刻意</b>选的取舍 —— 它换来的是「每次开发机启动都会看到那条 WARN」，
     * 而测试 #37① 断言的是「正常启动时两条都真跑了」，那条用例会先红。
     */
    private Check skipped(String table, BadSqlGrammarException ex) {
        log.warn("[QlzgStartupAssertion][🔴 读不出 {}，本次启动【没有】执行这一条隔离断言 —— "
                        + "这不表示检查通过，只表示没人检查。若这台机器本该跑启凌智估，"
                        + "先确认增量脚本 01–11 都跑过了。SQL 错误原文：{}]",
                table, ex.getMessage());
        return new Check(false, table + " 读不出来，本条断言未执行（详见上面的 WARN）", List.of());
    }

    // ==================== 报错文本 ====================

    /**
     * @param column 出事的<b>列名</b>，🔴 必须报：三列的修法不一样 ——
     *               {@code expr} 里引用 ext 要换判定字段，
     *               两个模板列里引用 ext 只是文案写错了占位符（把它删掉或换成词表里的事实即可，
     *               判定逻辑一行都不用动）。不报列名的话运维会去改 expr
     */
    private static String describeRule(QlzgReviewRuleDO rule, String column, String text,
                                       Set<String> paths) {
        return StrUtil.format("规则 {}「{}」（{}，{}）的 {} 引用了扩展字段路径：{}\n{} 原文：{}",
                rule.getRuleCode(), rule.getRuleName(), tenantOf(rule), enabledOf(rule),
                column, String.join("、", paths), column, StrUtil.maxLength(text, 200));
    }

    /**
     * 这一行是谁的 —— 🔴 必须报，因为「怎么修」取决于它
     *
     * <p>平台预置行（{@code tenant_id = 0}）出问题意味着<b>种子脚本</b>写错了，
     * 修法是新起一个编号的增量脚本（已跑过的 {@code 07} 不许回头改）；
     * 机构自建行出问题意味着某家机构在 {@code law_domain = ORG_INTERNAL} 的规则里引用了自己的字段，
     * 修法是去通知那家机构。两者都不是一句「改一下 expr」能说完的。
     */
    private static String tenantOf(QlzgReviewRuleDO rule) {
        return rule.platformPreset()
                ? "tenant_id=0，平台预置"
                : "tenant_id=" + rule.getTenantId() + "，机构自建";
    }

    /**
     * 🔴 停用的规则<b>照样报</b>，并且把「停用不是豁免」写进消息里
     *
     * <p>放过停用行等于给「先停用 → 改 expr → 再启用」这条路留一个没有任何一处会被拦的口子，
     * 而重新启用只是一个勾选框的距离。
     */
    private static String enabledOf(QlzgReviewRuleDO rule) {
        Integer enabled = rule.getEnabled();
        return enabled != null && enabled == 1
                ? "启用中"
                : "已停用 —— 🔴 停用不是豁免，重新启用只是一个勾选框的距离";
    }

    private static String buildFailureMessage(List<String> violations) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n🔴 启凌智估启动期断言失败：扩展字段与复核规则之间的隔离被破坏（§11.20.4 铁律 1）。\n\n");
        for (String violation : violations) {
            sb.append("    ").append(violation.replace("\n", "\n    ")).append('\n');
        }
        sb.append("""

                🔴 为什么这件事拒绝启动，而不是打一条 warn：
                   一条 warn 在 3000 行启动日志里的存活时间是一次重启。而它放过去的后果是
                   「一份 30 年后要举证的报告，它的复核结论依赖一个机构随时能改名 / 停用 /
                   换控件类型的字段」。这不是能事后修的状态 —— 等到发现的时候字段早被改名过了，
                   历史命中记录无法解释。

                怎么修：
                   · expr 引用了 ext 路径的 —— 把那个判定字段改成宿主表上的静态列。
                     判据是「改它需不需要发版」：需要发版的才配进规则（§11.20.2）。
                     平台预置行要另起一个编号的增量脚本改（已跑过的那份不许回头改）；
                     机构自建行去通知那家机构。
                   · message_template / suggestion_template 里 ${...} 引用了 ext 路径的 ——
                     只是文案写错了占位符：把那个 ${...} 删掉，或换成词表里算得出来的事实。
                     判定逻辑一行都不用动（QlzgRuleFactLoader 压根不装载扩展字段，
                     那个占位符渲染不出来，会原样印在命中提示上）。
                     🔴 别为了「让它能渲染」去给 loader 加扩展字段装载 —— 那正是铁律 1 要拦的方向。
                   · rule_visible = 1 的行 —— 改回 0。这一列恒为 0 且没有任何界面能改它，
                     出现 1 说明有人手工 UPDATE 过库，顺带查一下是谁、为什么。

                ⚠️ 别把这条断言删掉或改成 warn 来「让应用先起来」：
                   那正是 §11.20.4 说的「只有约定没有断言的规则，在第 3 个季度一定会被违反」。
                """);
        return sb.toString();
    }

}
