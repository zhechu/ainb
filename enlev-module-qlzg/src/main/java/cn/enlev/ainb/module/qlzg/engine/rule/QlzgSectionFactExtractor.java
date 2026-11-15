package cn.enlev.ainb.module.qlzg.engine.rule;

import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.framework.document.QlzgSectionSchema;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code sections.*} 事实的<b>纯函数</b>提取器：一节正文 + 标的属性 → R20–R29 与 R47 要的那批布尔与计数
 *
 * <h3>🔴 本类<b>不是</b>中文关键词挖掘器，而是「声明过的格子填没填」的比对器</h3>
 * 这是本类最重要的一条设计决定，也是最容易被下一个人「优化」掉的一条。
 * 直觉的写法是「S06 正文里搜『法律法规』四个字」，而它是<b>错的</b>：
 * <ul>
 * <li>脚本 06 灌进 {@code section_schema} 的那棵树，给 S06 声明的 {@code field_keys}
 *     恰好就是 {@code basis_law / basis_standard / basis_ownership / basis_pricing} 四个 ——
 *     四类依据<b>各有一格</b>。搜关键词等于放着四格现成的结构化事实不用，
 *     去正文里猜；</li>
 * <li>猜的后果是<b>假阳性</b>：一段「本次评估未采用取价依据以外的其他资料」
 *     会让「取价依据」搜出来是 true，而那一格是空的。R25 是 BLOCK，
 *     它守的是第二十条的四类依据 —— 而四类里最常被漏的恰恰就是取价依据
 *     （{@link QlzgRuleFactKeys} 在那一条上专门写了这句）。</li>
 * </ul>
 * 🔴 所以判据是「这一节声明的那个 {@code field_key} 上有没有值」，
 * 与正文里写了什么词<b>无关</b>。S04 / S06 / S08 / S12 这四节的九个布尔全部这么算。
 *
 * <p>⚠️ 只有三处例外，它们<b>没有</b>对应的一格，必须真读正文：
 * <ol>
 * <li>{@code sections.S01.containsUnspecifiedThirdParty}：R21 要查的是正文里
 *     <b>写了什么</b>（「不特定第三方」这类表述），而不是某一格填没填 ——
 *     {@code report_users} 那一格填了正是问题所在；</li>
 * <li>{@code sections.S03.subjectMismatchCount} / {@code rightTypeMismatch}：
 *     判据是「正文里的值与 {@code qlzg_subject.attrs} 对不对得上」，
 *     天然是个比对，见 {@link #subjectMismatchCount}；</li>
 * <li>{@code sections.S11.manualCaseDisclosedCount}：要在正文里找到
 *     每一条手动案例的<b>名字</b>，见 {@link #manualCaseDisclosedCount}。</li>
 * </ol>
 *
 * <h3>🔴 正文<b>不含章节标题</b></h3>
 * {@code qlzg_report_section.section_title} 刻意不进正文：
 * R27 的 expr 是 {@code sections.S09.textLen > 0}，而 S09 的标题是「评估假设」——
 * 把标题算进 textLen 会让这一条<b>恒真</b>，无论评估师写没写一个字的假设。
 * 一条恒真的规则比没有规则更坏（{@code QlzgCalculationStatusEnum} 的类注释里
 * 对 R11 说过同一句话），而它恒真的原因藏在 loader 里，
 * 从复核清单上完全看不出来：R27 一直是绿的。
 *
 * <h3>🔴 空的那一侧一律<b>不算</b>不一致，因为有另一道更硬的闸在看它</h3>
 * 「S03 的 {@code right_type} 那格是空的」这件事<b>不</b>由本类判：
 * 空格子在成文时渲成「【缺值】right_type」，被数进
 * {@code qlzg_report.value_missing_count}，而定稿那道
 * {@code REPORT_VALUE_MISSING} 闸<b>与复核档位无关</b> ——
 * 机构把复核降到 {@code ADVISORY} 甚至 {@code OFF} 也拦得住。
 * 在这里把「一边空」判成不一致的话，同一件事就有两道闸，
 * 而其中较弱的那道（可以被豁免、可以被降档）会先被人看见，
 * 于是评估师学会的是「豁免掉 R23」，而不是「去把那一格填上」。
 *
 * <h3>⚠️ 归一化只去空白，不做繁简 / 全半角 / 同义词</h3>
 * 做同义词归一（「出让土地使用权」≡「出让」）需要一个词表，
 * 而词表是机构可改的数据 —— 那会让「R23 判不一致」这件事
 * 取决于某个人在配置页上删掉的一个词。本类只做两件确定的事：
 * 去空白、数值按 {@code BigDecimal.compareTo} 比（{@code 128.6} 与 {@code 128.60} 相等）。
 * 🔴 权利类型那一条走的是<b>另一条</b>路：先把正文里出现的
 * 「出让 / 划拨 / 租赁」这三个词抽出来，再看标的声明的那一个在不在里面 ——
 * 于是「国有出让建设用地使用权」能对上 {@code 出让}，
 * 而「划拨（原出让）」对不上 {@code 出让}（它同时提到了两个，本类判不一致）。
 * 后者是一次<b>可见的</b> BLOCK，评估师能当场看懂并改掉那句歧义表述。
 *
 * @author 走进新时代
 */
public final class QlzgSectionFactExtractor {

    // ==================== 声明过的格子 → 事实 ====================

    /** S04「价值类型」的三格，见 {@link #extract} */
    private static final String S04_VALUE_TYPE = "value_type";
    private static final String S04_VALUE_TYPE_DEFINITION = "value_type_definition";
    private static final String S04_VALUE_TYPE_REASON = "value_type_reason";

    /** S06「评估依据」的四格。🔴 顺序即第二十条列举的顺序，别重排 */
    private static final String S06_BASIS_LAW = "basis_law";
    private static final String S06_BASIS_STANDARD = "basis_standard";
    private static final String S06_BASIS_OWNERSHIP = "basis_ownership";
    private static final String S06_BASIS_PRICING = "basis_pricing";

    /** S08「评估程序实施过程和情况」的三段披露 */
    private static final String S08_LIMITATION_FACT = "limitation_fact";
    private static final String S08_LIMITATION_IMPACT = "limitation_impact";
    private static final String S08_LIMITATION_ALTERNATIVE = "limitation_alternative";

    /** S12「报告使用限制说明」的三件 */
    private static final String S12_USAGE_SCOPE = "usage_scope";
    private static final String S12_VALID_PERIOD = "valid_period";
    private static final String S12_USAGE_RESTRICTION = "usage_restriction";

    // ==================== 要真读正文的那三处 ====================

    /**
     * R21 的判据词：使用人写成「不特定第三方」这一类
     *
     * <p>🔴 这份词表是<b>代码常量</b>，不是 {@code expr_params}。理由与
     * {@link QlzgReviewFactRoots#EXPR_PARAMS_ROOT} 上那条相同：
     * 只有「机构可调的专业阈值」才进 {@code expr_params}，
     * 而「抵押报告的使用人必须是特定的」是《资产评估法》第二十一条的要求，
     * 做成可配的后果是某个机构把它删空 —— 删空之后 R21 恒通过，
     * 而复核清单上它显示成一条绿色的、核过了的规则。
     */
    private static final List<String> UNSPECIFIED_THIRD_PARTY = List.of(
            "不特定第三方", "不特定的第三方", "不特定对象", "任何第三方", "任意第三方", "社会公众");

    /** {@code qlzg_subject.attrs.right_type} 的取值域，见类注释最后一段 */
    private static final List<String> RIGHT_TYPES = List.of("出让", "划拨", "租赁");

    private static final String ATTR_RIGHT_TYPE = "right_type";

    private static final String S01 = "S01";
    private static final String S03 = "S03";
    private static final String S04 = "S04";
    private static final String S06 = "S06";
    private static final String S08 = "S08";
    private static final String S11 = "S11";
    private static final String S12 = "S12";

    private QlzgSectionFactExtractor() {
    }

    /**
     * 提取器的输入
     *
     * @param renderedByEnvCode {@code env 章节码}（{@code S07_1}，见
     *                          {@link QlzgRuleFactKeys#envCodeOf}）→ 该节
     *                          {@code field_key → 渲染值}。
     *                          🔴 值必须是 {@code QlzgReportValueFormatter.format(...)} 的产物
     *                          而不是 {@code value_str} 原文：R27 那类 {@code textLen > 0}
     *                          的判据要的是「纸上有没有东西」，而一节里只有一格
     *                          {@code survey_photo_count}（COUNT 态）时
     *                          {@code value_str} 是 {@code null}、渲染值是「4」——
     *                          按 {@code value_str} 算的话那一节恒判成空的。
     *                          取不到值的那格放 {@code null} 或干脆不放，两者等价
     * @param subjectAttrs      {@code qlzg_subject.attrs}，可空
     * @param manualCaseMarkers 每条<b>已终选</b>的手动案例一个标记串（坐落名），
     *                          供 {@link #manualCaseDisclosedCount} 数
     * @param nonComparableAttrKeys {@code subjectAttrs} 里<b>存的字面量与正文不可能相同</b>
     *                          的那些键（类型为 ENUM / DATE / GEO），由装载侧按品类的
     *                          {@code param_schema}（{@code scope=SUBJECT_ATTR}）派生。
     *                          🔴 这些键<b>不参与</b> {@link #subjectMismatchCount}，
     *                          理由逐字写在那个方法上。可空（等价于「一个都不排除」，
     *                          也就是修好之前的行为）
     */
    public record Input(Map<String, Map<String, String>> renderedByEnvCode,
                        Map<String, Object> subjectAttrs,
                        List<String> manualCaseMarkers,
                        Set<String> nonComparableAttrKeys) {
    }

    /**
     * 产出 {@code sections.*} 里<b>除</b>下面三类之外的全部事实
     *
     * <p>🔴 三类不产出的：
     * <ul>
     * <li>{@code sections.S02.containsCompoundPurpose} —— 它依赖规则自己的
     *     {@code p.compoundPhrases}，由 {@link QlzgRuleFacts#envFor} 按需算。
     *     本类要是也算一个，构造函数会直接抛（那是它的守卫，不是冗余）；</li>
     * <li>{@code sections.missingRequiredCount} / {@code missingRequiredCodes} /
     *     {@code treeMismatchCount} —— 它们比的是<b>树</b>不是正文，见 {@link #treeDiff}；</li>
     * <li>{@code sections.S09.contradictionCount} —— {@code available = false}，
     *     本版本没有数据源（缺「最高最佳使用」这个前提），见 {@link QlzgRuleFactKeys}。</li>
     * </ul>
     *
     * <p>🔴 {@code textLen} 为 {@link QlzgRuleFactKeys#SECTION_CODES} 里
     * <b>每一个</b>码都产出一条，这份报告没有那一节时是 0 ——
     * 理由逐字写在 {@code SECTION_CODES} 的注释上：expr 里的
     * {@code sections.S07A.textLen > 0} 是写死的码，而某个品类的 schema 里可能没有 S07A。
     */
    public static Map<String, Object> extract(Input input) {
        Map<String, Map<String, String>> rendered =
                input.renderedByEnvCode() == null ? Map.of() : input.renderedByEnvCode();
        Map<String, Object> attrs =
                input.subjectAttrs() == null ? Map.of() : input.subjectAttrs();
        Set<String> skipKeys =
                input.nonComparableAttrKeys() == null ? Set.of() : input.nonComparableAttrKeys();
        Map<String, Object> facts = new LinkedHashMap<>();

        Map<String, String> textByEnvCode = new LinkedHashMap<>();
        for (String code : QlzgRuleFactKeys.SECTION_CODES) {
            String envCode = QlzgRuleFactKeys.envCodeOf(code);
            String text = joinText(rendered.get(envCode));
            textByEnvCode.put(envCode, text);
            facts.put(QlzgReviewFactRoots.SECTIONS_ROOT + "." + envCode + ".textLen", text.length());
        }

        facts.put(key(S01, "containsUnspecifiedThirdParty"),
                containsAny(textByEnvCode.get(S01), UNSPECIFIED_THIRD_PARTY));

        Map<String, String> s03 = rendered.getOrDefault(S03, Map.of());
        facts.put(key(S03, "subjectMismatchCount"), subjectMismatchCount(s03, attrs, skipKeys));
        facts.put(key(S03, "rightTypeMismatch"), rightTypeMismatch(s03, attrs));

        Map<String, String> s04 = rendered.getOrDefault(S04, Map.of());
        facts.put(key(S04, "hasValueTypeName"), filled(s04, S04_VALUE_TYPE));
        facts.put(key(S04, "hasDefinition"), filled(s04, S04_VALUE_TYPE_DEFINITION));
        facts.put(key(S04, "hasReason"), filled(s04, S04_VALUE_TYPE_REASON));

        Map<String, String> s06 = rendered.getOrDefault(S06, Map.of());
        facts.put(key(S06, "lawBasisPresent"), filled(s06, S06_BASIS_LAW));
        facts.put(key(S06, "standardBasisPresent"), filled(s06, S06_BASIS_STANDARD));
        facts.put(key(S06, "ownershipBasisPresent"), filled(s06, S06_BASIS_OWNERSHIP));
        facts.put(key(S06, "pricingBasisPresent"), filled(s06, S06_BASIS_PRICING));

        Map<String, String> s08 = rendered.getOrDefault(S08, Map.of());
        facts.put(key(S08, "restrictionFactDisclosed"), filled(s08, S08_LIMITATION_FACT));
        facts.put(key(S08, "impactDisclosed"), filled(s08, S08_LIMITATION_IMPACT));
        facts.put(key(S08, "alternativeProcedureDisclosed"), filled(s08, S08_LIMITATION_ALTERNATIVE));

        facts.put(key(S11, "manualCaseDisclosedCount"),
                manualCaseDisclosedCount(textByEnvCode.get(S11), input.manualCaseMarkers()));

        Map<String, String> s12 = rendered.getOrDefault(S12, Map.of());
        facts.put(key(S12, "hasScope"), filled(s12, S12_USAGE_SCOPE));
        facts.put(key(S12, "hasValidityPeriod"), filled(s12, S12_VALID_PERIOD));
        facts.put(key(S12, "hasNoOtherUseClause"), filled(s12, S12_USAGE_RESTRICTION));

        return facts;
    }

    /**
     * 某一节的<b>布尔事实</b>各自是从哪一格算出来的
     *
     * <p>🔴 只有 S04 / S06 / S08 / S12 这四节有这种「一格一个布尔」的事实
     * （见 {@link #extract} 里那四段 {@code filled(...)}），其余各节的事实是
     * <b>整节正文</b>算出来的（{@code textLen}、{@code containsUnspecifiedThirdParty}、
     * {@code subjectMismatchCount}），它们没有对应的一格，本方法返回<b>空清单</b>。
     *
     * <p>🔴 消费方是闸 B 的反向检查（{@code QlzgTemplateGateB}），它要回答的是
     * 「模板必须给哪几格留位置」。两种节的答<b>不一样</b>，而这个差别只能从这里看出来：
     * <ul>
     * <li>本方法返回<b>非空</b>的节：那几格<b>每一格</b>都要有位置。
     *     R25 的 expr 是四个 {@code sections.S06.*Present} 的<b>合取</b>，
     *     少一格的位置就是少一个恒为 {@code false} 的布尔，
     *     于是那条 BLOCK 对<b>每一份</b>报告恒命中，而评估师改不动它 ——
     *     模板里根本没有那一格的位置；</li>
     * <li>返回<b>空</b>的节：只要求「至少一格有位置」。
     *     R20 的判据是 {@code sections.S07A.textLen > 0}，
     *     而 {@code textLen} 是整节各格渲染值拼起来的（{@link #joinText}），
     *     五格里放哪一格都能让它大于 0 —— 要求五格全有位置的话，
     *     机构那份「只写一段变现能力分析」的模板会被闸 B 拦下，
     *     而它出的报告其实是能过 R20 的。</li>
     * </ul>
     *
     * <p>🔴 顺序就是 {@link #extract} 里 {@code facts.put} 的顺序，也就是法条列举的顺序
     * （第二十条的四类依据、三段披露的三段）。别重排：这份清单会被拼进闸 B 的报错文本，
     * 而报错里的顺序与规则命中说明里的顺序对不上的话，读的人会以为是两批不同的东西。
     *
     * @param sectionCode 章节<b>真码</b>（{@code S07-1} 那个形状，不是 env 键）
     * @return 不可变。空清单的含义见上，它<b>不是</b>「这一节不存在」
     */
    public static List<String> factBackedKeys(String sectionCode) {
        if (sectionCode == null) {
            return List.of();
        }
        return switch (sectionCode) {
            case S04 -> List.of(S04_VALUE_TYPE, S04_VALUE_TYPE_DEFINITION, S04_VALUE_TYPE_REASON);
            case S06 -> List.of(S06_BASIS_LAW, S06_BASIS_STANDARD,
                    S06_BASIS_OWNERSHIP, S06_BASIS_PRICING);
            case S08 -> List.of(S08_LIMITATION_FACT, S08_LIMITATION_IMPACT,
                    S08_LIMITATION_ALTERNATIVE);
            case S12 -> List.of(S12_USAGE_SCOPE, S12_VALID_PERIOD, S12_USAGE_RESTRICTION);
            default -> List.of();
        };
    }

    /**
     * 章节树的差集与形状比对 —— R01 与 R05 的判据
     *
     * @param schema 报告<b>绑定的那一版</b>模板冻下来的 {@code section_schema_snapshot}
     *               （不是品类当前的那一列，理由与 {@code QlzgSectionSchema} 类注释里
     *               「两个消费者、三个读取时刻」那一段相同）
     * @param rows   {@code qlzg_report_section} 的当前行
     */
    public static TreeDiff treeDiff(QlzgSectionSchema schema, List<QlzgReportSectionDO> rows) {
        List<QlzgSectionSchema.Node> declared = schema == null ? List.of() : schema.flatten();
        Map<String, QlzgReportSectionDO> byCode = new LinkedHashMap<>();
        for (QlzgReportSectionDO row : rows == null ? List.<QlzgReportSectionDO>of() : rows) {
            // 🔴 同码多行时留第一行：那是一次数据损坏（报告创建时按 schema 逐节点插入，
            //    不可能插出两行同码），而这里要的是「这一节在不在、形状对不对」，
            //    把它数成两次会让 R01 报「缺 0 项」而 R05 报「1 处不一致」——
            //    后一句才是如实的
            byCode.putIfAbsent(row.getSectionCode(), row);
        }

        List<String> missingCodes = new ArrayList<>();
        int treeMismatch = 0;
        for (QlzgSectionSchema.Node node : declared) {
            QlzgReportSectionDO row = byCode.get(node.code());
            if (row == null) {
                if (node.required()) {
                    missingCodes.add(node.code());
                }
                // 🔴 不在的节不再比形状：比出来的「层级不对」是同一件事的第二种说法，
                //    数两次会让 R05 的命中数与 R01 的缺项数互相解释不清
                continue;
            }
            if (row.getLevel() == null || row.getLevel() != node.level()) {
                treeMismatch++;
            } else if (row.getSort() == null || row.getSort() != node.sort()) {
                treeMismatch++;
            }
        }
        // 🔴 多出来的节也算不一致：库里有一节而 schema 没声明，
        //    说明这份报告是按<b>另一版</b> schema 建的（或有人手工插了一行），
        //    而它会照常渲进正文。只比「声明的都在不在」的话这种情况一次都不报
        for (String code : byCode.keySet()) {
            if (declared.stream().noneMatch(node -> node.code().equals(code))) {
                treeMismatch++;
            }
        }
        return new TreeDiff(missingCodes.size(), String.join("、", missingCodes), treeMismatch);
    }

    /**
     * @param missingRequiredCount schema 声明 {@code required = true} 而库里没有的节数（R01）
     * @param missingRequiredCodes 同上那批的码，顿号串，展示用
     * @param treeMismatchCount    层级 / 顺序 / 多余节的不一致处数（R05）
     */
    public record TreeDiff(int missingRequiredCount, String missingRequiredCodes, int treeMismatchCount) {
    }

    // ==================== 内部 ====================

    private static String key(String sectionCode, String factName) {
        return QlzgReviewFactRoots.SECTIONS_ROOT + "." + sectionCode + "." + factName;
    }

    /**
     * 一节的正文 = 该节各格渲染值按<b>插入顺序</b>（即 {@code qlzg_report_field.sort}）拼接
     *
     * <p>🔴 用 {@code \n} 分隔而不是直接相连：直接相连会让两格里的词
     * 在拼接处<b>合成一个新词</b>（「…住宅」+「出让…」→「住宅出让」），
     * 于是 {@link #containsAny} 会命中一个正文里从没出现过的表述。
     * 那是本类唯一一种能自己造出假阳性的方式，而它一次都不报错。
     *
     * <p>🔴 <b>public</b> 而不是 private：loader 要用同一把尺子量另外三处正文 ——
     * {@code calc.determinationReasonBanOnly} 依赖的 S02 原文（交给
     * {@link QlzgRuleFacts}，由它按每条规则自己的 {@code p.compoundPhrases} 判），
     * 以及 R17 的披露位置 S09 + S12。
     * 自己另拼一份的后果是「S02 在这两个事实里不是同一段文字」，
     * 而 R22 判的正是那一段 —— 两份拼接只在<b>某一格为空</b>时给出不同结果，
     * 那种报告恰好是最需要被判对的那一种。
     */
    public static String joinText(Map<String, String> rendered) {
        if (rendered == null || rendered.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String value : rendered.values()) {
            if (value == null || value.isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(value.trim());
        }
        return sb.toString();
    }

    /** 那一格有没有值（渲染值非空白即算有） */
    private static boolean filled(Map<String, String> rendered, String fieldKey) {
        String value = rendered.get(fieldKey);
        return value != null && !value.isBlank();
    }

    private static boolean containsAny(String text, List<String> phrases) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = stripBlanks(text);
        for (String phrase : phrases) {
            if (normalized.contains(stripBlanks(phrase))) {
                return true;
            }
        }
        return false;
    }

    /**
     * S03 与 {@code attrs} 的比对：只比<b>两侧都有值</b>的那些键
     *
     * <p>🔴 「哪些键该比」不写死在本类，而是取
     * 「S03 声明过的 {@code field_key}」∩「{@code attrs} 里非空白的键」——
     * 换品类时 S03 的 {@code field_keys} 会变（设备品类没有 {@code community_name}），
     * 写死一份键清单的话，新品类上这个计数恒为 0，
     * 而 R23 是一条 BLOCK，恒为 0 意味着它对新品类<b>恒通过</b>。
     *
     * <p>⚠️ 数值按 {@code compareTo} 比而不是按字串：{@code attrs.building_area} 存
     * {@code 128.6}，S03 那一格按 {@code param_schema.scale = 2} 渲成「128.60」，
     * 字串比会把每一份报告都判成不一致 —— 而一直红的 BLOCK 会被反复豁免，
     * 豁免多了它就等于不存在（§11.9.1 纪律 3 点名要防的正是这个循环）。
     *
     * <p>🔴 <b>{@code nonComparableAttrKeys} 里的键一律跳过</b>（由装载侧按品类
     * {@code param_schema} 声明的 {@code type} 派生，含 ENUM / DATE / GEO 三类），
     * 因为那两侧存的根本不是同一种字面量：
     * <ul>
     * <li><b>ENUM</b>：{@code attrs} 里是 {@code options} 里的一个值
     *     （{@code area_type = "BUILDING"}，{@code QlzgSubjectAttrsProcessor#normalizeEnum}
     *     校验过它必须落在 {@code options} 里），而正文里必须是<b>人话</b>（「建筑面积」）——
     *     把机器码印进一份法定报告是错的。于是比对成了范畴错误：
     *     <b>填对的那一份反而被判不一致</b>，而想让它变绿只有「把 BUILDING 印进 Word」这一条路。
     *     ⚠️ 有些 ENUM 的 {@code options} 本身就是中文词（{@code right_type} 的三个是
     *     「出让/划拨/租赁」），那些其实比得通 —— 但 schema 里没有任何一项能告诉本方法
     *     「这个 ENUM 的可选值是码还是词」，所以只能整类排除。</li>
     * <li><b>DATE</b>：{@code attrs} 里存的是 ISO 串 {@code "2026-11-05"}
     *     （{@code normalizeDate} 刻意存字符串，理由写在它自己那里），
     *     而报告字段是 DATE 态时走 {@code QlzgReportValueFormatter#formatDate}，
     *     渲染成「2026年11月05日」。两个渲染器今天都在仓里，所以这不是假设：
     *     品类哪天在 S03 声明一个 DATE 属性，比对就恒不一致。</li>
     * <li><b>GEO</b>：{@code attrs} 里存的是 {@code {lng, lat}} 这个<b>对象</b>，
     *     {@code String.valueOf} 出来是 {@code "{lng=120.15, lat=30.27}"}（等号、不是冒号），
     *     正文里没有人会这么写。</li>
     * </ul>
     * <p>⚠️ 这一条<b>不是</b>类注释里点名不做的「同义词归一」：那需要一个机构可改的词表，
     * 而这里是按 schema <b>声明的类型</b>排除，与本方法「哪些键该比由 schema 派生、
     * 不写死在本类」的既有立场同源。后端也没有码→标签的词表可用
     * （{@code param_schema} 的 {@code options} 只有值、没有逐项的显示名；
     * {@code renderValueText} 对 ENUM 就是 {@code String.valueOf}），
     * 所以「先把码翻成标签再比」这条路在本模块里不存在。
     * <p>⚠️ {@code right_type} 是 ENUM，一并从计数里排除 —— 覆盖没丢，
     * 它有专属事实 {@link #rightTypeMismatch}（按 {@link #RIGHT_TYPES} 做包含判定，
     * 正是为「国有出让建设用地使用权」这类写法设计的），而 R23 的 expr 两个都要看。
     * <p>🔴 剩下的 STRING / DECIMAL / INT 三类<b>照旧比</b>，它们才是这条规则的价值所在
     * （坐落写错、小区名写错、建筑面积与权证不符）。S03 今天声明的 8 个 {@code field_key} 里，
     * 落在 {@code SUBJECT_ATTR} 命名空间的是 6 个：{@code location} / {@code community_name} /
     * {@code cert_no}（STRING，照比）、{@code building_area}（DECIMAL，照比）、
     * {@code area_type} / {@code right_type}（ENUM，排除）——
     * 实测那一处误判就是 {@code area_type}，排除之后这条 BLOCK 才判得动真错。
     */
    private static int subjectMismatchCount(Map<String, String> s03, Map<String, Object> attrs,
                                           Set<String> nonComparableAttrKeys) {
        int mismatch = 0;
        for (Map.Entry<String, String> entry : s03.entrySet()) {
            if (nonComparableAttrKeys.contains(entry.getKey())) {
                continue;
            }
            Object attrValue = attrs.get(entry.getKey());
            if (attrValue == null || isBlank(attrValue)) {
                continue;
            }
            String rendered = entry.getValue();
            if (rendered == null || rendered.isBlank()) {
                // 🔴 一侧空不算不一致，见类注释「空的那一侧」那一段
                continue;
            }
            if (!sameValue(rendered, String.valueOf(attrValue))) {
                mismatch++;
            }
        }
        return mismatch;
    }

    /**
     * 权利类型一致性，判据见类注释最后一段
     *
     * <p>🔴 {@code attrs.right_type} 为空时返回 {@code false}：
     * 标的没声明权利类型是<b>立项</b>那一关的问题（{@code attrs} 的必填项由
     * {@code QlzgSubjectServiceImpl} 按品类 {@code param_schema} 里
     * {@code scope=SUBJECT_ATTR} 的那一批项校验），不是报告正文的问题。
     * 在这里判 true 会让 R23 命中，
     * 而它的文案说的是「S03 与标的不一致」—— 评估师去改 S03 怎么改都不对。
     */
    private static boolean rightTypeMismatch(Map<String, String> s03, Map<String, Object> attrs) {
        Object raw = attrs.get(ATTR_RIGHT_TYPE);
        if (raw == null || isBlank(raw)) {
            return false;
        }
        String declared = stripBlanks(String.valueOf(raw));
        String rendered = s03.get(ATTR_RIGHT_TYPE);
        if (rendered == null || rendered.isBlank()) {
            return false;
        }
        String text = stripBlanks(rendered);
        List<String> mentioned = new ArrayList<>(RIGHT_TYPES.size());
        for (String rightType : RIGHT_TYPES) {
            if (text.contains(rightType)) {
                mentioned.add(rightType);
            }
        }
        if (mentioned.isEmpty()) {
            // 🔴 正文里一个权利类型的词都没提到：那是「没写」，由【缺值】闸与
            //    R23 的前半（subjectMismatchCount）之外的路径负责，不在这里判。
            //    判 true 的话，一份把权利类型写在 S03 之外的报告会被 R23 拦住，
            //    而它的修法（把那一格填上）与文案（「与标的不一致」）对不上
            return declared.length() > 0 && !text.contains(declared);
        }
        return !mentioned.contains(declared) && !declared.contains(mentioned.get(0));
    }

    /**
     * S11 里披露了几条手动案例
     *
     * <p>⚠️ 判据是「正文里出现了那条案例的<b>坐落名</b>」，而<b>不是</b>
     * 「正文里逐字含平台生成的那段披露」。后者更严，但它恒红：
     * 那段文本里有<b>录入人昵称</b>与<b>录入时间</b>，
     * 而昵称可以在复核之前被改掉（{@code system_users.nickname} 是可改列）、
     * 时间格式随 {@code QlzgCaseDisclosureBuilder} 的模板改一次就全不匹配。
     * 一条恒红的 BLOCK 会被每一份报告豁免一次，
     * 而「豁免」这个动作被用滥之后，R47 真正想说的那件事
     * （手动案例必须在特别事项里告诉读者它没有独立来源）就没人看了。
     *
     * <p>🔴 所以本方法数的是「点名了没有」。它<b>不</b>检查那段话写得全不全 ——
     * 那一份由 {@code QlzgCaseDisclosureBuilder} 在录入时就生成好、
     * 由评估师确认后落进 {@code manual_case_disclosure} 那一格，
     * 是<b>写入口</b>的职责，不是复核期的职责。
     * 两道各管一半，比一道管全部更可靠：写入口保证措辞，复核保证它还在纸上。
     *
     * <p>⚠️ 标记为空的条目<b>跳过</b>而不是当成未披露：
     * 坐落名与地址都空的那条案例在录入路径上被 {@code QlzgCaseFingerprint} 挡住了，
     * 走到这里为空只能是 IMPORT 路径的行 —— 而 IMPORT 不走 R47
     * （{@code QlzgCaseDisclosureBuilder#build} 对非 MANUAL 返回 {@code null}）。
     * 把它数成「未披露」会让 R47 命中，而修法是「去补一个坐落名」，
     * 与 R47 的文案（「必须在特别事项说明里披露」）对不上。
     */
    private static int manualCaseDisclosedCount(String s11Text, List<String> markers) {
        if (markers == null || markers.isEmpty()) {
            return 0;
        }
        if (s11Text == null || s11Text.isBlank()) {
            return 0;
        }
        String text = stripBlanks(s11Text);
        int disclosed = 0;
        for (String marker : markers) {
            if (marker == null || marker.isBlank()) {
                continue;
            }
            if (text.contains(stripBlanks(marker))) {
                disclosed++;
            }
        }
        return disclosed;
    }

    /**
     * 两个值是不是一回事：都能解析成数就按 {@code compareTo} 比，否则去空白后按字串比
     *
     * <p>🔴 <b>public</b> 而不是 private，理由与 {@link #joinText} 逐字相同：
     * 装载器要用<b>同一把尺子</b>量另外两处比对 —— R51 的「案例建成年代 vs {@code attrs.built_year}」
     * 与 R52 的「因素表上对象侧的结构 vs 案例侧的结构」。
     * <p>🔴 自己另写一份的坏法是<b>可算出来的</b>，不是抽象的洁癖：
     * {@code attrs} 里声明为 {@code INT} 的项从 JSON 列读回来可能是 {@code Double 2010.0}
     * （取决于前端写入时给的是 {@code 2010} 还是 {@code 2010.0}，
     * {@code QlzgCaseRecallFacts#integerOf} 的注释记着同一件事），
     * 而 {@code qlzg_case.built_year} 是 {@code Integer 2010}。
     * 按 {@code String.valueOf} 直接比的话这两个是<b>不同的字符串</b> ⇒
     * R51 对<b>每一份</b>建成年代其实一致的报告都命中，而它是一条 BLOCK。
     * 恒红的 BLOCK 会被每份报告豁免一次，豁免用滥之后它就等于不存在
     * （§11.9.1 纪律 3），连带把它真正要抓的那一处（年代差没被因素系数解释）一起废掉。
     */
    public static boolean sameValue(String left, String right) {
        BigDecimal leftNumber = asNumber(left);
        BigDecimal rightNumber = asNumber(right);
        if (leftNumber != null && rightNumber != null) {
            return leftNumber.compareTo(rightNumber) == 0;
        }
        return stripBlanks(left).equals(stripBlanks(right));
    }

    /**
     * 🔴 只认<b>整串</b>是一个数的形状，不从串里抠数字
     *
     * <p>抠的话「128.60 ㎡」会被读成 128.60，而「建筑面积约 128.60 ㎡，另有地下室 30 ㎡」
     * 也会被读成 128.60 —— 后一句里有两个数，抠第一个是把一次猜测当成一次比对。
     * 解析不出来就落到字串比，而字串比对上面那句会如实判不一致：
     * 那是一次<b>可见的</b> BLOCK，评估师把 S03 那一格改成纯数字就好了。
     */
    private static BigDecimal asNumber(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = stripBlanks(text);
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(trimmed);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean isBlank(Object value) {
        return String.valueOf(value).isBlank();
    }

    /**
     * 去掉全部空白（半角空格、全角空格、制表、换行）
     *
     * <p>🔴 不是 {@code trim()}：正文里的「出让 土地使用权」与 {@code attrs} 里的
     * 「出让土地使用权」是同一个事实，而 {@code trim()} 只动两端。
     * 中文里空白<b>不承载</b>词边界，去掉它不会把两个词合成一个 ——
     * 这一点与英文相反，所以本类敢这么做。
     */
    private static String stripBlanks(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u3000' && c != '\u00A0') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 一份不可变的空输入，供「这份报告压根没有章节行」这种退化情形用
     *
     * <p>🔴 存在它是为了让 loader 不必写 {@code if}：退化情形下照样走
     * {@link #extract}，于是 23 条 {@code textLen = 0}、15 个 {@code false}
     * 与 2 个 {@code 0} 计数（{@code S03.subjectMismatchCount}、
     * {@code S11.manualCaseDisclosedCount}）都会被如实产出 ——
     * 而「如实产出全 0」与「跳过不算」在复核清单上是两个答案：
     * 前者让 R20/R21/R27/R28 一起命中（这份报告确实什么都没有），
     * 后者让它们的键缺失、按纪律 (a) 把整次运行判成 FAILED。
     * 一份空报告该报的是「缺 8 节」，不是「复核失败」。
     *
     * <p>⚠️ 上面那三个数字由 {@code QlzgSectionFactExtractorEmptyInputTest} 钉住
     * （比对基准是 {@link QlzgRuleFactKeys#neutralOf}，不是手抄的键名）。
     * 加了新事实之后那条测试会自己把新键纳入比对，但**不会**替你改这段文字 ——
     * 数字漂了的代价是「下一个人照着它数，数不上就怀疑实现坏了」。
     *
     * <p>📌 本方法在 {@code main} 里<b>没有调用方</b>（loader 直接 {@code new Input(...)}），
     * 而它<b>不是</b>该删的死代码：它守的这条性质不在任何调用方身上，
     * 理由写在那条测试的类注释里。
     */
    public static Input emptyInput() {
        return new Input(Collections.emptyMap(), Collections.emptyMap(), List.of(), Set.of());
    }

}
