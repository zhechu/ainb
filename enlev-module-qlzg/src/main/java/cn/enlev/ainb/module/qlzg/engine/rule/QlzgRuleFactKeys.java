package cn.enlev.ainb.module.qlzg.engine.rule;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 复核规则事实变量的<b>全量词表</b> —— 脚本 07「处置 2」那份清单的 Java 编码
 *
 * <p>{@link QlzgReviewFactRoots} 钉的是<b>根</b>（16 个），本类钉的是<b>叶子</b>
 * （根下面的每一个具体事实名）。两者都是手写的、都不是从脚本生成的，
 * 理由与 {@code QlzgReviewFactRoots} 类注释里那一条完全相同：
 * 生成出来再拿去和脚本比是同义反复，恒绿。
 *
 * <h3>🔴 本类最重要的产出不是「有哪些事实」，是「哪些事实<b>算不出来</b>」</h3>
 * I5-b 把 48 条 expr 引用的每一个事实名逐个对到库里的列与已有的 Java 代码上，
 * 结论是<b>20 条</b>规则引用了本版本没有任何数据源的事实，已分两批翻成 {@code enabled = 0}：
 * <ul>
 * <li>脚本 21 第 4 节：R37–R46（迭代还没到，功能压根没建）；</li>
 * <li>脚本 21 第 4 节同批的 R03 / R13 / R14 / R18 / R19 / R24 / R30 / R31 / R33 / R35
 *     （事实无数据源），逐条理由写在脚本头部。</li>
 * </ul>
 * 🔴 其中 R31 已由脚本 27 随 I6-a 翻回：{@code qlzg_provenance} 的写入方到位了
 * （{@code QlzgCalculationServiceImpl#writeCaseMatches} 在案例终选那一刻落一行 CASE 类溯源），
 * 于是 {@code cases.selectedUntraceableCount} 的 {@code available} 也从 {@code false} 翻成了
 * {@code true}。🔴 这两处<b>必须一起动</b>，且顺序是「先翻 available、再跑脚本 27」——
 * 反过来会有一次 {@code QlzgRuleEnablementGuardTest} 红灯（那是好的那一种结局），
 * 而在库上先翻 {@code enabled} 的后果是每一次复核 {@code run_status = FAILED}、
 * 定稿被 {@code REVIEW_RUN_INCOMPLETE} 恒拦。
 * <p>🔴 于是生效状态是 <b>29 开 / 19 关 / 48 条</b>，而<b>脚本 07 的原文是 38 开 / 10 关</b>。
 * 两个数都要记得：{@code QlzgSeedRulePinTest} 钉的是原文（种子脚本不许被回头改），
 * {@code QlzgRuleEnablementGuardTest#effectiveEnablementMatchesTheTwoBatches} 钉的是叠完之后的生效值。
 * 只留一个的话，另一个方向上就会静默漂 —— 而「38」这个数恰好等于脚本 07 的原文，
 * 所以写死它<b>看起来</b>是对的，这正是它危险的地方。
 *
 * <p>🔴 脚本 43 又加了 <b>7</b> 条（R49–R55，全部 {@code enabled = 1}），
 * 于是生效状态变成 <b>36 开 / 19 关 / 55 条</b>。
 * ⚠️ 交接文档 §10.7 与 §8.3 写的是 <b>34 / 19 / 53</b>，那两个数是<b>算错了的</b>
 * （29 + 7 = 36、48 + 7 = 55），照它改守卫会在第一天就红。
 * 🔴 而「照文档的字面数字改」在这里恰恰是最坏的做法：那三个数<b>是字面量、不是算出来的</b>，
 * 它们唯一的价值就是「与数据 independently 对得上」。
 * 拿一个抄错的数字去当基准，等于把守卫的比对基准与它要比对的事实写成同一个来源 ——
 * 恒绿，而规则集此后可以随便动。所以以守卫<b>实际报出来的数</b>为准，文档那两个数作废。
 * 📌 {@code QlzgSeedRulePinTest} 的 {@code EXPECTED_RULE_COUNT = 48} <b>一个字不改</b>：
 * 它钉的是脚本 07 那一份种子，脚本 43 是另一份。
 *
 * <p>🔴 判据只有一条，且<b>刻意从严</b>：一条规则只有在它 expr 引用的
 * <b>每一个</b>事实都能真算出来时才启用。「一半能算、另一半不能」也算不启用 ——
 * 半条检查比没有检查更危险，因为它在清单上显示成一条完整的、绿色的规则：
 * 技术负责人看见 R35 通过，会认为「折现率变更有理由」与「审批链哈希能解释」
 * <b>两件事</b>都核过了，而后者压根没测。
 *
 * <p>🔴 这个从严判据由 {@code QlzgRuleEnablementGuardTest} 双向钉住：
 * <ul>
 * <li>正向：{@link #unavailable()} 里的每一个事实，引用它的规则必须 {@code enabled = 0}；</li>
 * <li>反向：全部 expr（脚本 43 之后是 55 条）与两个模板列里出现的每一个事实名，
 *     必须在 {@link #keys()} 里。</li>
 * </ul>
 * 反向那一路才是本类真正的价值：新增一条规则而忘了给 loader 加事实，
 * 后果<b>不是报错</b>，是每一份报告都复核失败（脚本 07 纪律 (a)），
 * 而最容易漏的恰恰是用得最少的那几个。
 *
 * <h3>🔴 {@link #neutralOf} 是纪律 (b) 的实现，而它<b>只在规则停用时才用得上</b></h3>
 * 脚本 07 处置 2 的纪律 (b) 说：loader 声明过、而这份报告确实没有这类数据的事实，
 * 要<b>显式填中性值</b>（计数 0、布尔 false、字符串 ''），
 * 并写清是「查过了没有」而不是「没查」。
 *
 * <p>⚠️ 但对本类标成 {@code available = false} 的那批，中性值<b>不是</b>纪律 (b) 说的那种情况：
 * (b) 的前提是「这份报告没有」，而这批是「<b>所有</b>报告都不可能有」——
 * 写它们的那张表、那一列压根还没建。给它们填中性值的结果是一条恒绿或恒红的检查：
 * <ul>
 * <li>恒绿：R14 的 {@code signs.nonAppraiserSignerCount} 填 0 → 永远通过 →
 *     法定评估的签名人资格从来没被检查过，而档案里写着「R14 未命中」。
 *     🔴 这是最坏的一种，它把「没查」记成「查过、没问题」，并且要存 30 年；</li>
 * <li>恒红：R13 的 {@code signs.signerCount} 填 0 → 永远命中 BLOCK →
 *     I5 上线当天每份报告都定不了稿，报错说「签名人数不足 2」，
 *     而签章模块要到 I30 才存在。排查的人会先去查签名数据。</li>
 * </ul>
 * 🔴 所以处置是「停用规则」而不是「填中性值」，而本类仍然给这批事实填中性值，
 * 是为了让「有人绕过守卫把它启用了」这件事有一个确定的、响的结局：
 * {@link QlzgRuleRunner} 求值前会查本类，发现引用了不可用事实就把那一条判成
 * {@code FAILED}（{@code error_msg} 写明原因），整次运行 {@code run_status = FAILED}、
 * 定稿被拦。🔴 那是一次运维事故，但它是<b>被看见的</b>事故。
 *
 * <h3>⚠️ env 的形状是<b>扁平点号键</b>，不是嵌套 Map</h3>
 * {@code env.put("sections.S07A.textLen", 0)}，不是
 * {@code env.put("sections", Map.of("S07A", Map.of("textLen", 0)))}。
 * 实测理由写在 {@link QlzgRuleExprSandbox} 的类注释里，一句话版本：
 * 嵌套 Map 下「声明了根、没声明叶子」会静默求值成 {@code false}，
 * 而扁平键下每一个没声明的名字都必然抛异常 —— 后者才是纪律 (a) 要的形状。
 *
 * @author 走进新时代
 */
public final class QlzgRuleFactKeys {

    private QlzgRuleFactKeys() {
    }

    /**
     * 事实的<b>值类型</b>，唯一用途是决定 {@link #neutralOf} 返回什么
     *
     * <p>🔴 刻意不用「按名字后缀猜」（{@code *Count} → 0、其余 → false）：
     * 脚本 07 的命名并不齐整，{@code parseOk} / {@code hasScope} / {@code withinFilingWindow}
     * 是布尔而不带 {@code Count}，{@code textLen} / {@code reportToBaseDays} /
     * {@code maxDealDateDiffDays} 是数而不叫 {@code Count}。
     * 猜错一个的后果是 env 里出现 {@code "false"} 与 {@code 0} 的比较，
     * 而 aviator 在锁死的特性集下会抛异常 —— 那还算好的，
     * 坏的是 {@code LIST} 猜成 {@code TEXT}：{@code include('', 'X')} 恒为 false，
     * 于是 R38/R41/R43 那三条永远不命中，且一次都不报错。
     */
    public enum Kind {

        /** 计数，中性值 {@code 0}（{@code Integer}） */
        COUNT,

        /** 布尔，中性值 {@code false} */
        BOOL,

        /** 文本，中性值 {@code ""} */
        TEXT,

        /**
         * 参与算术的数，中性值 {@link BigDecimal#ZERO}
         *
         * <p>🔴 一律 {@code BigDecimal} 而不是 {@code double}：
         * {@code ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL} 已开，
         * expr 里的字面量是 BigDecimal，env 里放 double 会让 R06 那种
         * 「容差 0.01 元」的比较退化成浮点比较（见 {@link QlzgRuleExprSandbox}）
         */
        NUMBER,

        /**
         * 日期，中性值 {@code ""}
         *
         * <p>⚠️ 48 条 expr <b>没有一条</b>直接比较日期：日期算术全部由 loader
         * 预先算成 {@code BOOL}（{@code baseDateNotAfterReportDate}）或
         * {@code COUNT}/{@code NUMBER}（{@code reportToBaseDays}）。
         * 本档只服务展示用事实（{@code ${report.baseDate}}），
         * 所以中性值是空串而不是一个假日期 ——
         * 🔴 填一个假日期的话它会渲染进报告正文，而空串至少看得见是缺的
         */
        DATE,

        /**
         * 集合，中性值 {@link Collections#emptyList()}
         *
         * <p>🔴🔴 <b>绝不能是 {@code null}</b>，而理由<b>不是</b>「nil 会炸」——
         * 这里原先写着「aviator 的 {@code include} 收到 nil 会抛异常，
         * 那三条规则（R38/R41/R43）会全部判成 FAILED 而不是未命中」，<b>那句是错的</b>。
         * 实测（5.3.3，空特性集）：{@code include(nil, 'X')} 不抛，
         * 且给出与 {@code include(emptyList, 'X')} <b>完全相同</b>的判定。
         *
         * <p>⚠️ 真相更坏：nil 在<b>判定</b>这一层与空列表<b>不可区分</b>，
         * 所以给 {@code calc.methodCodes} 填 {@code null} 不会有任何东西变红 ——
         * 那三条规则照跑、照给结论、照写档案。而按原先那句错的理由推下去，
         * 得出的结论是「最坏不过是一次看得见的 FAILED，可以接受」，
         * 于是一个「反正会响」的假设就替代了「必须填对」的纪律。
         *
         * <p>🔴 唯一能看出 {@code null} 的地方是<b>渲染</b>：一条命中说明里会印出
         * 「（这一格没有值）」，与空列表渲染出的 {@code []} 看得出来不一样。
         * 但那仍然不是安全的失败 —— 判定早已先给出了结论，
         * 而那一句只出现在<b>已经命中</b>的那些规则上，恒不命中的规则一个字都不印。
         * （{@code QlzgRuleFactKeysTest#listNeutralIsNeverNullBecauseNilIsSilent} 逐条钉住）
         *
         * <p>⚠️ 这里原先写的是「印出 {@code ${calc.methodCodes}} 这串原文，
         * 评估师读到的是『文案写坏了』」。2026-11-03 改了：词表里有这个名字而值为空，
         * 说明的是<b>这份报告缺这一格</b>，不是配置坏了，所以说人话；
         * <b>词表外</b>的名字才原样留着（那才是给开发看的响信号）。
         * 分流写在 {@code QlzgRuleExprSandbox#renderTemplate} 的方法注释上。
         * 🔴 结论没变：两种渲染都不是安全的失败，中性值仍然必须填对。
         */
        LIST
    }

    /**
     * 一个事实名
     *
     * @param key       扁平点号键，如 {@code sections.S07A.textLen}
     * @param kind      值类型，决定中性值
     * @param available 本版本<b>算不算得出来</b>。{@code false} 时引用它的规则必须停用
     * @param note      {@code available = false} 时写「谁在哪个迭代供上它」；
     *                  {@code true} 时写数据源（哪张表哪一列 / 哪个已有方法）
     *                  <p>🔴 这一句是<b>用户文案</b>，不是注释：
     *                  {@link QlzgRuleRunner} 把它拼进「事实「…」在本版本没有数据源」那一句，
     *                  于是它会落到 {@code qlzg_review_run.error_msg}、由复核工作台原样显示，
     *                  也会被 I5-e 的保存期校验（{@code REVIEW_RULE_FACT_UNAVAILABLE}）交回配置页。
     *                  所以它<b>不许</b>带 {@code 🔴} / {@code <b>} 这类源码标记 ——
     *                  要强调就用「」或【】（本仓用户文案一律这么强调）。
     *                  由 {@code QlzgUserFacingTextGuardTest} 扫源码钉住。
     *                  ⚠️ 标记该留在<b>本文件其余部分的注释</b>里，那里的读者是改这段代码的人
     */
    public record Fact(String key, Kind kind, boolean available, String note) {
    }

    // ==================== 章节码 ====================

    /**
     * 全部 38 个章节码，来源是脚本 06 灌进 {@code qlzg_category.section_schema} 的那一棵树
     * （2.0 的形状由脚本 35 给出，{@code schema_version = RE_MORTGAGE_RES-2.0}）
     *
     * <p>🔴 {@code sections.<CODE>.textLen} 要为<b>每一个</b>码供值，缺的填 0
     * （脚本 07 处置 2 原话）。理由：expr 里的 {@code sections.S07A.textLen > 0}
     * 是<b>写死</b>的码，而某个品类的 schema 里可能没有 S07A ——
     * 此时「这一节不存在」与「这一节存在但正文为空」对 R20 来说是同一个答案（0），
     * 但只有前者能让 loader 不声明它，而纪律 (a) 会让整次运行 FAILED。
     *
     * <p>⚠️ 刻意<b>不</b>从 {@code section_schema} 动态解析：
     * 动态解析出来的键集会随品类漂移，于是「词表」不再是一份可以拿去和脚本比的常量，
     * 而守卫的反向那一路（「脚本里出现过的名字必须在词表里」）也就无从断言。
     * 换一个品类新增一个章节码时，本表要<b>手工</b>加一行 ——
     * 而那次手工加行正是让人停下来想一想「新章节该由哪条规则守」的机会。
     *
     * <p>🔴 这 38 个是<b>库里的真码</b>（{@code qlzg_report_section.section_code} 存的就是它们），
     * 而<b>不是</b> env 键的第二段。两者差一个字符，见 {@link #envCodeOf}。
     *
     * <p>🔴 顺序按<b>码</b>排、子码紧跟父码，与 {@code sort} 的文档顺序<b>刻意不同</b>：
     * {@code sort} 说的是「谁在前谁在后」（S16 致估价委托人函 = 50，排在最前），
     * 而本表要的是「按码找得到」。两种顺序混成一份清单的话，调一次 sort 就得动词表，
     * 而词表一动 {@code QlzgRuleFactKeysTest} 与脚本 35 的比对就一起漂。
     */
    public static final List<String> SECTION_CODES = List.of(
            "S01", "S02",
            "S03", "S03-1", "S03-2", "S03-3",
            "S04", "S05", "S05A", "S06",
            "S07", "S07-1",
            "S07-1-1", "S07-1-2", "S07-1-3", "S07-1-4",
            "S07-1-5", "S07-1-6", "S07-1-7",
            "S07-2", "S07-3", "S07-4", "S07-5", "S07A", "S07B",
            "S08", "S08-1", "S09", "S10", "S11", "S12", "S13", "S14", "S15",
            "S16", "S17", "S18", "S19");

    /**
     * 章节真码 → env 键的第二段：{@code -} 换成 {@code _}
     *
     * <p>🔴🔴 <b>aviator 解析不了带连字符的变量名</b>，实测 5.3.3：
     * {@code sections.S07-1.textLen} 抛
     * {@code ExpressionSyntaxErrorException: unexpect token '1.'}，
     * 因为它把 {@code -} 当减号，读成 {@code sections.S07 - 1.textLen}。
     * 而 38 个真码里有 <b>16 个</b>带连字符（{@code S03-1…S03-3}、{@code S07-1…S07-5}、
     * {@code S07-1-1…S07-1-7}、{@code S08-1}），
     * 它们全部来自灌进 {@code section_schema} 的那棵树 —— 不是本类能改的。
     *
     * <p>🔴 于是 env 里存的是 {@code sections.S07_1.textLen}，loader 从库里读出
     * {@code S07-1} 之后<b>必须</b>过一遍本方法。漏过的表现是「那一节永远 textLen = 0」：
     * 键写成了 {@code sections.S07-1.textLen}，没人读它，而 expr 里写的是下划线那条 ——
     * 后者在 env 里不存在，按纪律 (a) 抛异常，整次运行 FAILED。
     * ⚠️ 那还算<b>响的</b>结局；真正危险的是反过来：expr 里也写成连字符，
     * 于是它在<b>编译期</b>就炸，而报错指着「表达式语法错误」，
     * 排查的人会去改 expr，怎么改都改不对。
     *
     * <p>🔴 三层码归一出<b>双下划线</b>（{@code S07-1-1} → {@code sections.S07_1_1.textLen}），
     * 而 aviator <b>认</b>它 —— 这一点此前从来没被验证过（既有的连字符码只归一出<b>一个</b>下划线），
     * 所以 2.0 的树种下去之前先钉住了：{@code QlzgRuleExprSandboxTest
     * #aThirdLevelSectionCodeCompilesOnlyAfterTheHyphenIsNormalized}。
     * 那条测试同时证明「带连字符的真码<b>编译不过</b>」，
     * 也就是<b>本方法不是装饰</b> —— 删掉它编译期不报错（只是字符串替换），
     * 运行期才在每一条读章节事实的规则上炸。
     *
     * <p>🔴 这个映射是<b>双射</b>，由下面的静态初始化块守着：
     * 只要有一个真码本身就含 {@code _}，两个不同的码就会映到同一个 env 键，
     * 后写的赢 —— 那正是「判定用了 A 节的正文、展示给人看的是 B 节的」的形状，
     * 而它一次都不报错。当前 38 个码没有一个含下划线，所以直接抛出来是安全的。
     */
    public static String envCodeOf(String sectionCode) {
        return sectionCode == null ? null : sectionCode.replace('-', '_');
    }

    /**
     * env 键的第二段 → 章节<b>真码</b>：{@link #envCodeOf} 的反函数
     *
     * <p>🔴 {@link QlzgRuleRunner} 推锚点时必须过一遍本方法：
     * {@code qlzg_review_run.section_code} 存的是<b>真码</b>，
     * 因为它要拿去和 {@code qlzg_report_section.section_code} 相等比较、
     * 并作为工作台「跳到这一节」的定位参数。
     * 存成 {@code S07_1} 的话那两个用途<b>都</b>静默失效：
     * 查不到节（相等比较不中）、前端跳不过去（路由参数对不上 schema 里的码），
     * 而命中记录本身看起来是好的 —— 一条带着锚点的 BLOCK，点「定位」没反应。
     *
     * @return 对应的真码；不在 {@link #SECTION_CODES} 里时返回入参本身
     *         （🔴 刻意不返回 {@code null}：机构自建规则的 expr 可以引用一个
     *         本词表还没有的章节码，那时锚点应当<b>如实</b>记下 expr 里写的那个名字，
     *         让人看得出「这是一个没进词表的码」，而不是让锚点整个消失 ——
     *         消失的锚点与「这条规则本来就不需要锚点」在库长得一模一样）
     */
    public static String sectionCodeOf(String envCode) {
        return ENV_CODE_TO_REAL.getOrDefault(envCode, envCode);
    }

    // ==================== 词表 ====================

    private static final List<Fact> FACTS = build();

    private static List<Fact> build() {
        List<Fact> facts = new ArrayList<>();

        // ---------- report.* ----------
        // 🔴 locationVariantCount 的数据源不是「没有列」，是「口径没定」：
        //    V5 R03 只给了归一化的三个例子（全半角 / 空格 / 号楼 vs #），
        //    凭三个例子写出来的归一化必然漏判，而漏判的表现是恒绿
        facts.add(new Fact("report.locationVariantCount", Kind.COUNT, false,
                "需先定「全文」的取样面（渲染产物还是节文本）与地址归一口径，V5 只给了三个例子"));
        facts.add(new Fact("report.reportNoMatchesPattern", Kind.BOOL, true,
                "QlzgNoGenerator 的发号格式（RP{品类码}-{yyyyMMdd}-{4位流水}）+ qlzg_org.report_no_pattern"));
        facts.add(new Fact("report.reportNoDuplicateCount", Kind.COUNT, true,
                "QlzgReportMapper.selectByReportNo，不过滤 status（R04 要求含 VOIDED，作废号不得复用）"));
        facts.add(new Fact("report.placeholderRemaining", Kind.COUNT, true,
                "qlzg_report.placeholder_remaining，成文时由 QlzgDocxRenderer.residuals 写"));
        facts.add(new Fact("report.placeholderScanHits", Kind.COUNT, true,
                "qlzg_report.placeholder_scan_hits（脚本 21 补），成文时由 QlzgPlaceholderScanner 扫产物写"));
        facts.add(new Fact("report.baseDateNotAfterReportDate", Kind.BOOL, true,
                "qlzg_project.base_date 与 report_date 比较，loader 自算"));
        facts.add(new Fact("report.reportToBaseDays", Kind.COUNT, true,
                "同上两列的日期差，loader 自算"));
        facts.add(new Fact("report.hasReportDate", Kind.BOOL, true, "qlzg_project.report_date 非空"));
        facts.add(new Fact("report.reportDateBeforeLastApproval", Kind.BOOL, false,
                "I30 审批链。qlzg_review.l1_at/l2_at/l3_at 在 MVP 恒为 NULL（脚本 05 列注释自己写的）"));
        facts.add(new Fact("report.procedureRestricted", Kind.BOOL, true,
                "qlzg_project.procedure_limited + procedure_limit_reason"));
        facts.add(new Fact("report.restrictionDisclosed", Kind.BOOL, true,
                "S08 节文本的三段披露判定，与 sections.S08.* 同源"));
        // 🔴 R54 的三个事实（脚本 43）。前两个是判定，第三个是展示 —— 与
        //    sections.missingRequiredCount / missingRequiredCodes 那一对是同一个形状：
        //    命中说明要能【点名】是哪几组没择一，只给个数的话评估师得自己在 40 页里找
        facts.add(new Fact("report.mutuallyExclusiveUnchosenCount", Kind.COUNT, true,
                "p.groups 里【一个选项都没在正文出现】的组数（R54：漏填那一半）"));
        facts.add(new Fact("report.mutuallyExclusiveBothChosenCount", Kind.COUNT, true,
                "p.groups 里【两个及以上选项同时出现】的组数（R54：没择一那一半）"));
        facts.add(new Fact("report.mutuallyExclusiveOffendingGroups", Kind.TEXT, true,
                "上面两批组的选项原文（顿号连接），展示用"));
        // 🔴 R55 的两个事实（脚本 43）。它们与相邻那三个计数【采样面各不相同】，
        //    三个理由分别写在 QlzgReportDO 那三列的注释里，一句话版本：
        //    placeholderRemaining / placeholderScanHits 认花括号，
        //    value_missing_count 数的是【模型键】（整张表为 null 才加一条），
        //    而这两个数的是【纸上】印出来的东西（含表格单元格与页眉页脚）
        facts.add(new Fact("report.emptyPlaceholderCount", Kind.COUNT, true,
                "qlzg_report.empty_placeholder_count（脚本 43 补），成文时由 QlzgRenderResidueScanner 扫产物写；"
                        + "数的是「实际查勘地址为：。」这类冒号后直接跟句读的空位"));
        facts.add(new Fact("report.markMissingCount", Kind.COUNT, true,
                "qlzg_report.mark_missing_count（脚本 43 补），同上那个扫描器写；"
                        + "数的是纸上【缺值】/【未映射】出现的次数，覆盖表格单元格"));
        // 🔴 R50 的护栏（脚本 43，交接文档 §10.3 之外新加的一个事实键）。
        //    市场背景（S17）与最高最佳利用（S18）只在技术报告里，
        //    而 QlzgRuleDemandedSections 只把【启用中的 BLOCK】规则点名的章节码
        //    拽进结果报告模板 —— R50 是 WARN，拽不进去，
        //    于是没有这一个事实的话 R50 对每一份结果报告与测算成果表恒红。
        //    三档取值见 QlzgReportTypeEnum；理由与判据形状的取舍写在装载器 putReportAndProject
        facts.add(new Fact("report.reportType", Kind.TEXT, true,
                "qlzg_report.report_type（TECHNICAL / RESULT / CALC_SHEET），R50 用它把判定面收窄到技术报告"));
        // 展示用
        facts.add(new Fact("report.reportNo", Kind.TEXT, true, "qlzg_report.report_no"));
        facts.add(new Fact("report.baseDate", Kind.DATE, true, "qlzg_project.base_date"));
        facts.add(new Fact("report.reportDate", Kind.DATE, true, "qlzg_project.report_date"));
        facts.add(new Fact("report.lastApprovalDate", Kind.DATE, false,
                "I30 审批链，与 reportDateBeforeLastApproval 同一个缺口"));

        // ---------- project.* ----------
        facts.add(new Fact("project.isStatutory", Kind.BOOL, true, "qlzg_project.is_statutory"));
        facts.add(new Fact("project.hasClientId", Kind.BOOL, true, "qlzg_project.client_id 非空"));
        facts.add(new Fact("project.purposeCount", Kind.COUNT, true,
                "qlzg_project.purpose 是单值 varchar，非空白记 1、空白记 0（R22 要求目的唯一）"));
        facts.add(new Fact("project.isStateOwned", Kind.BOOL, true, "qlzg_project.is_state_owned"));

        // ---------- category.* ----------
        facts.add(new Fact("category.categoryCode", Kind.TEXT, true, "qlzg_category.category_code"));
        facts.add(new Fact("category.valueTypeAllowed", Kind.BOOL, false,
                "V5 R24 点名要查 qlzg_category.value_type_matrix，而脚本 03 建的表【没有这一列】；"
                        + "补它要同时补品类种子的价值类型矩阵，而矩阵内容属于专业判断"));
        facts.add(new Fact("category.containsLand", Kind.BOOL, false,
                "品类表没有「是否含土地」这一维度；R43 在 I22 且本就 enabled=0"));
        facts.add(new Fact("category.schemaVersion", Kind.TEXT, true,
                "QlzgSectionSchema.parseJson(...).version()"));

        // ---------- subject.* ----------
        // 🔴 分成两批，两批的 available 恰好相反，别把它们看成同一批：
        //    前 4 条是脚本 43 的 R49 / R51 / R52 新加的，【真的产出】；
        //    后 7 条是 R38–R42（全部 enabled=0，迭代 I21/I22）引用的，【仍然没有数据源】
        facts.add(new Fact("subject.remainingYears", Kind.NUMBER, true,
                "qlzg_subject_index 里 attr_key = remaining_years 那一行的 attr_value_num"
                        + "（脚本 49 补的 param_schema 项与投影行），即报告正文写的那个剩余年期"));
        facts.add(new Fact("subject.remainingYearsFromCertDate", Kind.NUMBER, true,
                "按 (证载终止日期 − 价值时点) / 365 保留两位算出来的剩余年期，"
                        + "证载终止日期取 qlzg_subject_index 里 attr_key = cert_end_date 那一行的 attr_value_date，"
                        + "价值时点取 qlzg_project.base_date；任一侧缺日期时值是 null（键照放，"
                        + "R49 的 expr 靠 == nil 那两半放过它，理由见装载器那个同名方法的注释）"));
        facts.add(new Fact("subject.builtYearConsistencyMismatchCount", Kind.COUNT, true,
                "终选案例里【建成年代与标的不同、而因素表上 factor_built_year 那一项的系数是 100 或空】的条数（R51）"));
        facts.add(new Fact("subject.structureMismatchUncorrectedCount", Kind.COUNT, true,
                "因素表上 factor_building_structure 那一项【对象取值与案例取值不同、而系数是 100 或空】的条数（R52）"));
        facts.add(new Fact("subject.rightScopeContainsOwnership", Kind.BOOL, false,
                "I21。要从 qlzg_subject.attrs 派生，而 attrs 的键名口径由品类的 param_schema 定"));
        facts.add(new Fact("subject.dataRightKindsDeclaredCount", Kind.COUNT, false, "I21，同上"));
        facts.add(new Fact("subject.coreTechDisclosureMissingCount", Kind.COUNT, false, "I21，同上"));
        facts.add(new Fact("subject.mineScale", Kind.TEXT, false, "I22，同上"));
        // 🔴 这一个【刻意没有】随 R49 一起打开，而交接文档 §10.3 那句「顺带打开
        //    subject.remainingServiceYears」是把它与 remainingYears 当成了同一个东西 —— 不是：
        //    remainingServiceYears 是 R41 的【矿山】剩余服务年限（可采储量 ÷ 年开采量），
        //    R49 要的是【不动产】剩余年期（证载终止日期 − 价值时点）。
        //    两者数据源、口径、适用品类全都不同，共用一个键的话
        //    R41 解封那天它会读到不动产的年期，而那条 expr 判的是
        //    「 minescale 非小型时剩余服务年限 ≥ 5」—— 一个恒真的判定，且不报错。
        //    所以这里新增 remainingYears，本键留在 available = false。
        facts.add(new Fact("subject.remainingServiceYears", Kind.NUMBER, false,
                "I22，同上。注意：它与 subject.remainingYears 不是一回事"
                        + "（那一个是矿山剩余服务年限，这一个是 R49 的不动产剩余年期），不要合并"));
        facts.add(new Fact("subject.forestMethodIllegalCount", Kind.COUNT, false, "I22，同上"));
        facts.add(new Fact("subject.forestAgeClass", Kind.TEXT, false, "I22，展示用，同上"));

        // ---------- sections.* ----------
        // 🔴 textLen 要为【全部】码供值，缺的填 0，理由见 SECTION_CODES 的注释
        // 🔴 键的第二段一律走 envCodeOf：库里是 S07-1，env 里只能是 S07_1（aviator 解析不了连字符）
        for (String code : SECTION_CODES) {
            facts.add(new Fact("sections." + envCodeOf(code) + ".textLen", Kind.COUNT, true,
                    "该节各格【渲染值】按 qlzg_report_field.sort 拼接后的字符数；该节不存在时是 0。"
                            + "注意：不是 value_str 求和：数值 / 金额 / 日期三态的 value_str 恒为 NULL，"
                            + "而纸上印的是 value_num 按 param_schema.scale 格式化后的那一串，"
                            + "按 value_str 求和会让「建筑面积 128.60」这一格算出长度 0，"
                            + "于是 R01 之外所有靠 textLen 判空的规则会把填好了的节报成空节"));
        }
        facts.add(new Fact("sections.missingRequiredCount", Kind.COUNT, true,
                "QlzgSectionSchema.flatten() 里 required=true 的节点 与 qlzg_report_section 的树做差集"));
        facts.add(new Fact("sections.missingRequiredCodes", Kind.TEXT, true,
                "同上那批差集的 code 顿号串，展示用"));
        facts.add(new Fact("sections.treeMismatchCount", Kind.COUNT, true,
                "同上，数的是顺序 / 层级 / 编号不一致的节点（R05）"));
        facts.add(new Fact("sections.S01.containsUnspecifiedThirdParty", Kind.BOOL, true,
                "S01 正文含「不特定第三方」这类表述（R21：抵押报告的使用人是委托人与抵押权人）"));
        facts.add(new Fact("sections.S02.containsCompoundPurpose", Kind.BOOL, true,
                "S02 正文含 p.compoundPhrases 里任一条（R22：第十六条要求目的唯一）"));
        facts.add(new Fact("sections.S03.subjectMismatchCount", Kind.COUNT, true,
                "S03 正文的面积 / 权证号 与 qlzg_subject.attrs 比对"));
        facts.add(new Fact("sections.S03.rightTypeMismatch", Kind.BOOL, true,
                "S03 的权利类型（出让 / 划拨 / 租赁）与 subject.attrs.right_type 不一致"));
        facts.add(new Fact("sections.S04.hasValueTypeName", Kind.BOOL, true, "S04 正文含价值类型名称"));
        facts.add(new Fact("sections.S04.hasDefinition", Kind.BOOL, true, "S04 正文含定义段"));
        facts.add(new Fact("sections.S04.hasReason", Kind.BOOL, true,
                "S04 正文含【选择理由】—— 第十八条要求说明理由，实务里最常被漏"));
        facts.add(new Fact("sections.S06.lawBasisPresent", Kind.BOOL, true, "S06 四类依据之一：法律法规"));
        facts.add(new Fact("sections.S06.standardBasisPresent", Kind.BOOL, true, "S06 四类依据之二：准则规范"));
        facts.add(new Fact("sections.S06.ownershipBasisPresent", Kind.BOOL, true, "S06 四类依据之三：权属资料"));
        facts.add(new Fact("sections.S06.pricingBasisPresent", Kind.BOOL, true,
                "S06 四类依据之四：取价依据 —— 最常被漏，且与 R31 联动"));
        facts.add(new Fact("sections.S08.restrictionFactDisclosed", Kind.BOOL, true, "三段披露之一：受限事实"));
        facts.add(new Fact("sections.S08.impactDisclosed", Kind.BOOL, true, "三段披露之二：对结论的影响"));
        facts.add(new Fact("sections.S08.alternativeProcedureDisclosed", Kind.BOOL, true,
                "三段披露之三：采取的替代程序"));
        // 🔴 这里原先有一条 sections.S09.contradictionCount（available = false），已删除。
        //    删的理由不是「算得出来了」，恰恰相反 —— 是【再也没有人引用它了】：
        //    脚本 22 第 2 节把 R27 的 expr 从
        //        sections.S09.textLen > 0 && sections.S09.contradictionCount == 0
        //    收窄成 sections.S09.textLen > 0，脚本 24 第 1 节又把 message_template 里
        //    那句「或与测算参数存在 ${sections.S09.contradictionCount} 处可判定矛盾」一起去掉
        //    （那半句是双重坏：既继续声称判了矛盾，又按处置 6 把 ${...} 原样印给用户）。
        //    收窄的原因写在脚本 22 里：判「假设与测算矛盾」要有【最高最佳使用】这个前提的数据源，
        //    而全仓没有 —— 既没有 use_premise 这一列，也没有哪一节声明它。
        //
        //    ⚠️ 留着一个 available = false 的键看起来更「有记录」，实际更坏：
        //       词表的每一个键都是 loader 的一份义务（selfCheck 按它查缺），
        //       而一个没人引用的键会一直躺在这里等一个不会来的解封时机，
        //       并且让 QlzgRuleEnablementGuardTest 那条孤儿断言失去意义 ——
        //       它要抓的正是「expr 被改过、把某个事实甩掉了，而词表里没人注意到」。
        //       那条断言现在指着这一处报过红，所以这里的痕迹是【这段注释】，不是那个键。
        //    🔴 哪天真要判矛盾，就把它加回来、同时给数据源；不要只加键。
        //
        //    📌 交接文档 §10.5 提过一次「S18（最高最佳利用分析）在脚本 35 落地之后，
        //       就应该把这个事实键加回来」—— 2026-11-11 按它逐条核过，【仍然不加】，
        //       理由是 S18 补上的是【一节正文】，不是【一个前提的数据源】：
        //       它没有 use_premise 这一列，也没有任何一处把「最高最佳使用是 X」存成可比的值，
        //       于是「S09 的假设与测算矛盾」这个判定今天能写出来的实现只有两种，
        //       而两种都比不加更坏：
        //       ① 在 S09 / S18 的正文里挖禁语 —— 那是把 R27 刚被脚本 22/24 收窄掉的判定面
        //          换个键名放回来，而 R27 是 BLOCK，收窄的理由（判据没有数据源）一个字没变；
        //       ② 让机构自己配一张矛盾词表 —— 要新的配置管线，且同样要放宽 R27。
        //       而「只加键」这条路是【走不通的，不是不划算】：
        //       available = true 而 loader 不产出 ⇒ selfCheck 抛 ⇒ 每一份报告整次复核 FAILED（风险 #7）；
        //       available = false 而没有任何【停用】规则引用它 ⇒
        //       QlzgRuleEnablementGuardTest#everyUnavailableFactIsOnlyReferencedByDisabledRules
        //       的孤儿断言直接红（R27 是 enabled = 1，引它则撞第一条断言）。
        //       ⇒ 真要加，动作是「先给 use_premise 一个结构化落点（新列或 param_schema 项），
        //          再声明 + loader 产出 + 放宽 R27」四件事一起做，属后续迭代。
        //    ⚠️ R27 命中说明里那个「当前多少字」用的是 sections.S09.textLen
        //       （SECTION_CODES 里【每个】码都自动有一条），不需要为 R27 单独加事实。
        facts.add(new Fact("sections.S11.manualCaseDisclosedCount", Kind.COUNT, true,
                "S11「特别事项说明」里手动录入案例的披露条数（R47）"));
        facts.add(new Fact("sections.S12.hasScope", Kind.BOOL, true, "使用限制三段之一：报告使用范围"));
        facts.add(new Fact("sections.S12.hasValidityPeriod", Kind.BOOL, true,
                "使用限制三段之二：有效期（自基准日起 1 年，与 R12 联动）"));
        facts.add(new Fact("sections.S12.hasNoOtherUseClause", Kind.BOOL, true,
                "使用限制三段之三：未经同意不得用于其他用途 / 不得摘抄引用"));

        // ---------- fields.* ----------
        facts.add(new Fact("fields.total_price.rendered", Kind.NUMBER, true,
                "QlzgReportValueFormatter.format(...) 的渲染值再解析回 BigDecimal（R06 比的是渲染值不是原始值）"));
        facts.add(new Fact("fields.unit_price.rendered", Kind.NUMBER, true, "同上"));
        facts.add(new Fact("fields.building_area.rendered", Kind.NUMBER, true, "同上"));
        facts.add(new Fact("fields.amount_in_words.parseOk", Kind.BOOL, true,
                "QlzgMoneyWords.parseWords(...) 能解析回数值（解析失败也算命中，V5 R07）"));
        facts.add(new Fact("fields.amount_in_words.matchesNumeric", Kind.BOOL, true,
                "解析回来的数与 fields.total_price.rendered 相等"));
        facts.add(new Fact("fields.amount_in_words.rendered", Kind.TEXT, true, "展示用，大写金额原文"));
        facts.add(new Fact("fields.numericAiSourceCount", Kind.COUNT, true,
                "qlzg_report_field 里 source_type='AI' 且 field_kind 非 TEXT 的行数（R15 = 闸 A 的镜像）"));
        facts.add(new Fact("fields.numericAiSourceKeys", Kind.TEXT, true, "同上那批的 field_key 顿号串，展示用"));
        facts.add(new Fact("fields.unconfirmedNeedConfirmCount", Kind.COUNT, true,
                "QlzgReportFieldMapper.countMarkedUnconfirmed，即 is_marked=1 AND is_confirmed=0（R16）"));
        facts.add(new Fact("fields.areaTypeConflictCount", Kind.COUNT, false,
                "需给 qlzg_report_field 加一个「本值用的是哪种面积口径」的标记列，全仓没有 area_type 相关代码"));
        facts.add(new Fact("fields.areaTypeConflictDetail", Kind.TEXT, false, "同上，展示用"));
        facts.add(new Fact("fields.unitPriceAreaTypeMismatchCount", Kind.COUNT, false,
                "同上，且还要 qlzg_case.area_type 参与（V5 R19 点名）"));

        // ---------- calc.* ----------
        // 🔴🔴 下面这三个的【范围】是「结果确定当前背书的那批测算」
        //    （qlzg_calc_result.calculation_ids ∩ qlzg_calculation），
        //    不是「这个标的跑过的全部测算」（selectListBySubjectId 的原始结果）。
        //    差别的后果是具体的：定稿之后评估师又跑了一次测算，
        //    按标的取的话新那一行会把已出稿报告的 R11（staleCount）追溯性地判红 ——
        //    而那份报告引用的测算并没有变脏，变的是它没引用的那批。
        //    「一份报告对不对」只能按它自己引用的东西判。
        facts.add(new Fact("calc.activeMethodCount", Kind.COUNT, true,
                "背书集合里 status='SUCCESS' 的【去重】method_code 数（R02 ≥ 2）。"
                        + "去重是因为 R02 说的是「采用两种以上方法」：同一种方法跑两遍仍是一种；"
                        + "只数 SUCCESS 是因为 FAILED / RUNNING 那几行不是「已采用的方法」，"
                        + "把它们算进去的话，一份只有一种方法跑通、另一种崩了的报告会通过 R02"));
        facts.add(new Fact("calc.staleCount", Kind.COUNT, true,
                "背书集合里 status='STALE' 的条数（R11），范围见上面那段"));
        facts.add(new Fact("calc.methodCodes", Kind.LIST, true,
                "背书集合里 SUCCESS 那批的 method_code 去重集合，供 include(calc.methodCodes, 'X') 用"));
        facts.add(new Fact("calc.usesMarketComparison", Kind.BOOL, true,
                "methodCodes 含比较法（QlzgMethodCodes 的比较法码）"));
        facts.add(new Fact("calc.determinationReasonLen", Kind.COUNT, true,
                "qlzg_calc_result.determination_reason 的字符数（R08 ≥ p.minLen）"));
        facts.add(new Fact("calc.determinationReasonBanOnly", Kind.BOOL, true,
                "去掉 p.banPhrases 里的空话之后没有实质内容（R08 的后半判据）"));
        facts.add(new Fact("calc.deviationRate", Kind.NUMBER, true, "qlzg_calc_result.deviation_rate"));
        facts.add(new Fact("calc.deviationRateText", Kind.TEXT, true,
                "展示用，且【必须】在 loader 里格式化：deviationRate × 100、两位小数、带 %。"
                        + "写成 ${calc.deviationRate} 会印出 0.34000000000000002"));
        facts.add(new Fact("calc.adjustmentStepIncompleteCount", Kind.COUNT, true,
                "比较法那一步的【input_snapshot.params】里，缺系数值或缺依据的步数（R34 的前半判据）。"
                        + "注意：不是 output_snapshot 的 steps 数组：那个数组每项只有"
                        + " {step_order, code, label, formula_text, output}，"
                        + "既没有 coefficient 也没有 basis —— 按它数，这个计数恒为 0，"
                        + "而 R34 是一条 BLOCK，恒为 0 等于它对每一份报告都通过，"
                        + "且不报错、不留痕"));
        facts.add(new Fact("calc.adjustmentChainProduct", Kind.NUMBER, true,
                "五步系数连乘的积，R34 要求 ∈ [p.min, p.max]（判的是【修正幅度】，不是终值）。"
                        + "这个值是 loader 拿 input_snapshot.params 经"
                        + " AdjustmentChain.apply 重算出来的，不是引擎当时用的那一个 —— "
                        + "output_snapshot 里既没有 product、也没有每步的 coefficient/basis。"
                        + "两者一致的前提是系数键清单只有一份，而它现在确实只有一份："
                        + "引擎与 loader 都读 MarketComparisonMethod.chainParamKeys()。"
                        + "把这个前提打破（比如在引擎里另写一份键清单）不会有任何测试变红，"
                        + "R34 会开始判一个没人算过的数"));
        facts.add(new Fact("calc.newnessMethodUnstatedCount", Kind.COUNT, false,
                "I18 设备品类。R44 本就 enabled=0；「成新率三法用了哪一种」需要正文声明的解析口径"));
        facts.add(new Fact("calc.recomputedTotalPrice", Kind.NUMBER, true,
                "展示用，R06 命中说明里「单价 × 面积 = 多少」那一项。"
                        + "就是 fields.unit_price.rendered × fields.building_area.rendered，"
                        + "两个 env 里已有的 BigDecimal 相乘 —— 不走 QlzgCalcEngineService。"
                        + "（这里原先写着「重算要走测算引擎整条管线，复核期重跑会让预览的耗时与引擎命绑在一起」，"
                        + "并据此标成 available=false，于是 R06 的 message_template 里那个占位符"
                        + "按处置 6 原样印在命中说明上：一条 BLOCK 规则的说明文字里带着 ${...}。"
                        + "那句话把「R06 判的那道乘法」与「测算引擎跑一遍方法」当成同一件事了，"
                        + "而前者是两格相乘、后者才是管线。改口径的同时把 available 翻回 true）"
                        + "⚠️ 它是【条件性】的：单价或面积缺任何一格时这个键也不放，"
                        + "见 QlzgRuleFactLoader.CONDITIONAL_FACTS"));
        facts.add(new Fact("calc.unitPriceRoundingSlack", Kind.NUMBER, true,
                "R06 容差里必须放行的那一段：单价在纸上只印到某一位小数，"
                        + "那一位以下的信息已经不在报告上了，所以「总价 = 单价 × 面积」"
                        + "永远不可能精确成立。这个值 = 单价最小刻度的一半 × 建筑面积，"
                        + "例如单价印到分（0.005 元/㎡ 的半个刻度）、面积 120.00 ㎡ 时是 0.6 元。"
                        + "R06 的判定是「差额 <= p.tolerance + 这个余量」。"
                        + "注意：刻度取的是【单价渲染值的实际小数位】，不是品类字典里声明的 scale —— "
                        + "机构把单价改成按整数元渲染时，余量自动变成 0.5 × 面积，规则不用跟着改。"
                        + "它是【条件性】的：单价或面积缺任何一格时这个键也不放，"
                        + "见 QlzgRuleFactLoader.CONDITIONAL_FACTS"));
        // 🔴 R53 这一个【依赖 p.scaleYuanWan】，所以它不在 loader 里算，
        //    而在 QlzgRuleFacts.envFor 里按需算（PARAM_DEPENDENT_KEYS 之一）。
        //    理由与 calc.determinationReasonBanOnly 完全同形：机构在配置页把 2 改成 3，
        //    复核结果必须跟着变。用平台默认口径算一次的话，
        //    配置页显示 3、判定用的还是 2，全程 200 无异常。
        // 🔴 「两个及以上来源都拿得到」才可能不为 0：缺的那一个不猜、也不填 0，
        //    缺值本身由必填字段规则与 R55 判。少一个来源就少一次比对，
        //    这是如实的（要判「不一致」至少得有两个值），不是放宽。
        // 📌 qlzg_calc_result.final_value_in_words 刻意【不算】第四个来源（交接文档 §10.4 提过它）：
        //    它是引擎由 final_value 渲染出来的，带着与②完全相同的数，
        //    比它只能查出引擎自己的大写转换有没有 bug，查不出报告的取整口径。
        //    §10.4 那句「R07 的两个源都是同一个人手打的」在③与①之间成立，而②已经是独立的那一支。
        facts.add(new Fact("calc.totalPriceRoundingMismatchCount", Kind.COUNT, true,
                "总价的三个来源换算到 p.scaleYuanWan 指定的口径之后【互不相等】的处数（R53）。"
                        + "三个来源：① fields.total_price 的渲染值（评估师手打）；"
                        + "② qlzg_calc_result.final_value（测算引擎算出来的）；"
                        + "③ fields.amount_in_words 的中文大写金额解析回来的数（评估师手打）。"
                        + "口径是「换算到万元、保留 p.scaleYuanWan 位」，参照件是 2 位"));

        // ---------- cases.* ----------
        facts.add(new Fact("cases.selectedCount", Kind.COUNT, true,
                "QlzgCaseMatchMapper.countSelected(calculationId, subjectId)（R48 ≥ p.minCases）"));
        facts.add(new Fact("cases.manualSelectedCount", Kind.COUNT, true,
                "同上那批里 qlzg_case.source_type='MANUAL' 的条数（R47）"));
        facts.add(new Fact("cases.maxDealDateDiffDays", Kind.COUNT, true,
                "已终选那几条的 |base_date - deal_date| 最大值。"
                        + "不要拿 QlzgCaseRecallServiceImpl.buildReviewWarnings 去顶它 —— "
                        + "那个判的是【候选】、逐条判、结果给人看，见 QlzgReviewFactRoots#CASES_ROOT"));
        facts.add(new Fact("cases.districtMismatchCount", Kind.COUNT, true,
                "已终选案例的 district_code 与标的不一致的条数；召回第 1 层是辖区硬过滤，所以正常是 0"));
        // 🔴 这一条原先标着 available=false，理由是「溯源写入方还没到、表恒空」。
        //    I6-a 把写入方（QlzgCalculationServiceImpl#writeCaseMatches）接上了，
        //    同时把 R31 翻回 enabled=1 —— 脚本 27。两处必须一起动，
        //    顺序与后果写在 QlzgRuleFactKeys 的类注释里。
        // ⚠️ 下面那个 description 是**用户文案**（规则配置页的「可用事实选择器」原样显示它），
        //    所以刻意不带 🔴 / <b> —— QlzgUserFacingTextGuardTest 会拦，
        //    而它拦得对：那两种渲染器都不解释这两个记号。要强调就用「」。
        facts.add(new Fact("cases.selectedUntraceableCount", Kind.COUNT, true,
                "已终选那几条里，在【这份报告】上追不下去的条数（R31 == 0）。"
                        + "判据是 qlzg_provenance 里有没有一行 source_type='CASE'、"
                        + "source_id=该案例、report_id=该报告 —— 走 "
                        + "QlzgProvenanceService#getTraceableCaseIds。"
                        + "刻意【不】join qlzg_case 去看它的 evidence_file_id / origin_url："
                        + "手动录入案例的佐证材料是【必填】的，读活表会让 R31 恒为真，"
                        + "而一条恒绿的 BLOCK 规则比没有规则更坏"));
        facts.add(new Fact("cases.maxDistanceRatio", Kind.NUMBER, false,
                "需要「标的所在商圈半径」，QlzgCaseRecallResult 的注释已明写全仓没有这一列"));

        // ---------- materials.* ----------
        facts.add(new Fact("materials.missingUndisclosedCount", Kind.COUNT, true,
                "QlzgChecklistEvaluator.evaluate(...).missingItems 里，"
                        + "其披露文本没有出现在「假设和限制条件」节正文中的条数（R17）"));
        facts.add(new Fact("materials.missingUndisclosedCodes", Kind.TEXT, true,
                "同上那批的 item_code 顿号串，展示用"));

        // ---------- signs.*（I30 签章模块，两张表都还没建） ----------
        facts.add(new Fact("signs.signerCount", Kind.COUNT, false,
                "I30。中性值 0 会让 R13（signerCount >= 2）恒命中，"
                        + "于是 I5 上线当天每份报告都被 BLOCK —— QlzgReviewFactRoots#SIGNS_ROOT 点名的那个坑"));
        facts.add(new Fact("signs.certExpiredAtReportDateCount", Kind.COUNT, false,
                "I30。判据是【报告日】而不是当前日：出稿时证书有效、复核时已过期是真实场景"));
        facts.add(new Fact("signs.nonAppraiserSignerCount", Kind.COUNT, false,
                "I30。这三个里最危险的一个：中性值 0 让 R14 恒【通过】，"
                        + "而 R14 守的是法第 3 条 + 第 28 条「法定评估须两名评估师」。"
                        + "解封时它必须与 R13 同时开"));

        // ---------- params.* ----------
        facts.add(new Fact("params.noSourceTypeCount", Kind.COUNT, true,
                "QlzgParamSnapshotMapper.selectListByCalculationId 里 source_type 为空的条数（R36）"));
        facts.add(new Fact("params.allKeyParamsExpertGuide", Kind.BOOL, true,
                "同上那批全部是 EXPERT_GUIDE（R36 的后半，§4.7 优先级的运行时体现）"));
        facts.add(new Fact("params.discountRateChangedWithoutReasonCount", Kind.COUNT, true,
                "qlzg_param_snapshot.change_reason 为空而值被改过的条数（R35 的前半判据）"));
        facts.add(new Fact("params.chainHashUnexplainedCount", Kind.COUNT, false,
                "I30。qlzg_report_version.chain_hash_at_version 在 MVP 恒为 NULL"));
        facts.add(new Fact("params.benchmarkVersionPresent", Kind.BOOL, false,
                "I22。R43 本就 enabled=0；benchmark_version 只是 qlzg_param 的一个 param_key，"
                        + "而「哪几个 key 算基准地价版本号」的口径没定"));

        // ---------- forecast.* / archive.* / regulatory.*（表已建、写入方没到） ----------
        facts.add(new Fact("forecast.segmentMissingCount", Kind.COUNT, false, "I17，R37 本就 enabled=0"));
        facts.add(new Fact("forecast.nwcBalanceInsteadOfDeltaCount", Kind.COUNT, false,
                "I17，R37 本就 enabled=0。营运资金段存【余额】而不是【增量】"
                        + "会让企业价值虚高一个数量级，是 DCF 里最隐蔽的错误"));
        facts.add(new Fact("archive.checklistMissingCount", Kind.COUNT, false, "I20，R45 本就 enabled=0"));
        facts.add(new Fact("archive.chainHashMismatchCount", Kind.COUNT, false, "I20，R45 本就 enabled=0"));
        facts.add(new Fact("regulatory.approvalStatusPresent", Kind.BOOL, false, "I20，R46 本就 enabled=0"));
        facts.add(new Fact("regulatory.withinFilingWindow", Kind.BOOL, false,
                "I20，R46 本就 enabled=0（国资委 12 号令第 14 条：基准日起 8 个月内）"));
        facts.add(new Fact("regulatory.withinResultValidity", Kind.BOOL, false,
                "I20，R46 本就 enabled=0（第 21 条：结果有效期内）"));
        facts.add(new Fact("regulatory.priceRatio", Kind.NUMBER, false,
                "I20，R46 本就 enabled=0（第 22 条：交易价/评估值 ≥ 0.90）"));

        return Collections.unmodifiableList(facts);
    }

    // ==================== 查询 ====================

    /**
     * 全部事实，<b>顺序即本类的书写顺序</b>（按根分组）
     *
     * <p>🔴 返回不可变列表。它既是 loader 的输入，也是守卫的比对基准 ——
     * 可变得话，一次 {@code add} 就能让守卫静默放宽
     */
    public static List<Fact> all() {
        return FACTS;
    }

    /**
     * 全部事实名（扁平点号键）
     */
    public static Set<String> keys() {
        return KEYS;
    }

    /**
     * 🔴 本版本<b>算不出来</b>的那批事实名
     *
     * <p>引用了其中任何一个的规则必须 {@code enabled = 0}，
     * 由 {@code QlzgRuleEnablementGuardTest} 钉住。
     */
    public static Set<String> unavailable() {
        return UNAVAILABLE;
    }

    /**
     * 按事实名取定义，取不到返回 {@code null}
     *
     * <p>🔴 返回 {@code null} 而<b>不是</b>抛异常：本方法的消费者是守卫与
     * {@link QlzgRuleRunner} 的配置期校验，它们要的就是「查得到 / 查不到」这个答案。
     * 运行期「expr 引用了词表外的名字」由 aviator 自己抛
     * （{@code Could not find variable ...}），走的是脚本 07 纪律 (a) 那条路，
     * 与本方法无关 —— 🔴 别在这里抛异常把它变成第二条路径，
     * 两条路径给出的错误信息不同，排查的人会以为是两个不同的问题
     *
     * <p>⚠️ 上面那句只覆盖<b>带点号</b>的名字。单段名字（把
     * {@code sections.missingRequiredCount} 写成 {@code missingRequiredCount}）
     * 在 aviator 里解析成 nil、不抛，由
     * {@link QlzgRuleExprSandbox#compile} 的根白名单在<b>编译期</b>拦掉
     * （{@code REVIEW_RULE_EXPR_UNKNOWN_ROOT}）—— 那条路也不经过本方法
     */
    public static Fact of(String key) {
        return BY_KEY.get(key);
    }

    /**
     * 一个事实名的<b>中性值</b>（脚本 07 处置 2 纪律 (b)）
     *
     * <p>🔴 词表外的名字返回 {@code null}，交给 aviator 去抛 ——
     * 在这里兜一个默认值恰好会毁掉纪律 (a)：
     * 「expr 引用了 loader 没声明的名字必须炸」是本引擎最贵的一条纪律，
     * 而一条查不到事实的规则判成通过，比它判成命中危险得多。
     */
    public static Object neutralOf(String key) {
        Fact fact = BY_KEY.get(key);
        if (fact == null) {
            return null;
        }
        return switch (fact.kind()) {
            case COUNT -> 0;
            case BOOL -> Boolean.FALSE;
            case TEXT, DATE -> "";
            case NUMBER -> BigDecimal.ZERO;
            case LIST -> List.of();
        };
    }

    /**
     * 一个事实名属于哪个<b>根</b>（{@link QlzgReviewFactRoots} 里那 15 个之一）
     *
     * <p>⚠️ {@code p.*} 不在本词表里 —— 它不是事实，是规则行自己那一列
     * （{@code expr_params}）原样平铺的结果，见 {@link QlzgReviewFactRoots#EXPR_PARAMS_ROOT}
     */
    public static String rootOf(String key) {
        int dot = key.indexOf('.');
        return dot < 0 ? key : key.substring(0, dot);
    }

    private static final Set<String> KEYS;
    private static final Set<String> UNAVAILABLE;
    private static final Map<String, Fact> BY_KEY;
    private static final Map<String, String> ENV_CODE_TO_REAL;

    static {
        // 🔴 守 envCodeOf 是双射，理由见那个方法的注释：一旦有个真码自带下划线，
        //    两个码就会映到同一个 env 键，后写的赢，而它一次都不报错
        Map<String, String> envToReal = new LinkedHashMap<>();
        for (String code : SECTION_CODES) {
            if (code.indexOf('_') >= 0) {
                throw new IllegalStateException("章节码自带下划线，与 envCodeOf 的连字符归一冲突：" + code);
            }
            String previous = envToReal.put(envCodeOf(code), code);
            if (previous != null) {
                throw new IllegalStateException("两个章节码归一后撞成同一个 env 键：" + previous + " 与 " + code);
            }
        }
        ENV_CODE_TO_REAL = Collections.unmodifiableMap(envToReal);
        Set<String> keys = new LinkedHashSet<>();
        Set<String> unavailable = new LinkedHashSet<>();
        Map<String, Fact> byKey = new LinkedHashMap<>();
        for (Fact fact : FACTS) {
            // 🔴 重复键在这里炸，而不是在 loader 里静默覆盖：
            //    同一个事实名写两遍意味着两次「我以为我声明了它」，
            //    而后一次的值会赢 —— 那正是「判定用了 A 值、展示给人看的是 B 值」的形状
            if (!keys.add(fact.key())) {
                throw new IllegalStateException("事实名重复声明：" + fact.key());
            }
            byKey.put(fact.key(), fact);
            if (!fact.available()) {
                unavailable.add(fact.key());
            }
        }
        KEYS = Collections.unmodifiableSet(keys);
        UNAVAILABLE = Collections.unmodifiableSet(unavailable);
        BY_KEY = Collections.unmodifiableMap(byKey);
    }

}
