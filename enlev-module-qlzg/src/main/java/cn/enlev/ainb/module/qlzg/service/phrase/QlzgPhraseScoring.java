package cn.enlev.ainb.module.qlzg.service.phrase;

import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseSourceEnum;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 话术打分器 —— §11.6.2 的公式，<b>只在这一处</b>
 *
 * <h3>🔴 六项，而 §11.6.2 的代码块只写了五项</h3>
 * <pre>
 * score = score_base                        // 🔴 规格代码块漏了这一项，见下
 *       + 命中键数 × 10                       // 越具体的条件排越前；🔴 要求【全部】条件命中，见「全命中才加分」
 *       + ln(usage_count + 1) × 3            // 机构内被用得多的排前面（设计原则 #12）
 *       + (org_id = 当前机构 ? 5 : 0)         // 机构自有优先于平台公共
 *       + (source = FROM_AI_EDITED ? 2 : 0)  // M2 沉淀下来、被评估师改好的段落
 *       - (review_status ≠ APPROVED ? 1000 : 0) // 🔴 沉底，不是过滤掉
 * </pre>
 * 🔴 {@code score_base} 那一项<b>必须加</b>，理由是 {@link QlzgPhraseDO#getScoreBase()}
 * 自己的注释：它是「打分公式里<b>唯一</b>由人给的一项」，也是 {@code idx_candidate} 的第四列。
 * 不加的话，那个列与它上面那个索引一起变成<b>死配置</b> —— 库里能填、DB 能按它粗排，
 * 而 Java 重算之后把它整个丢掉，于是「机构想把某条话术钉在这一节的第一位」这件事做不到，
 * 且不报错。规格代码块没写它，是那份代码块只列了「动态项」。
 *
 * <h3>🔴「命中键数 × 10」按<b>全命中</b>给分，部分命中给 0</h3>
 * {@code trigger_expr} 的语义是「全部相等才命中」（{@link QlzgPhraseDO#getTriggerExpr()}），
 * 而规格那一行写的是「命中<b>键数</b>」—— 逐字照做会得到部分记分，那是错的：
 * 一条 {@code {"right_type":"划拨","usage":"住宅"}} 的话术，
 * 在一份<b>出让</b>土地的住宅抵押报告里 {@code usage} 命中了、拿到 10 分，
 * 于是<b>排在一条无条件的通用话术前面</b> —— 而它整段讲的是划拨。
 * 评估师点它是因为它排第一，插进正文的是一段与标的事实相反的话，
 * 全程 200 无异常，而 {@code source_type=PHRASE} <b>不</b>标红（R16 抓不到）。
 *
 * <p>🔴 加这道闸<b>不损失</b>规格想要的「越具体的条件排越前」：
 * 全命中时分数仍然是 {@code 10 × 条件数}，两条条件的（20）照样排在一条条件的（10）前面，
 * 无条件的（0）排最后。闸只砍掉「半命中」那一档，而那一档本来就不该有分。
 *
 * <p>🔴 连带地，{@link #order()} 的命中键数决胜键<b>只在全命中时生效</b>
 * （见 {@link Scored#specificity()}）。不然一条半命中的（{@code hitKeys=1}、0 分）
 * 会靠决胜键压在一条全命中的<b>无条件</b>话术（{@code hitKeys=0}、0 分）上面 ——
 * 两者分数相等，而前者讲的条件一个都没被满足。
 *
 * <h3>🔴 三条确定性纪律，与 {@code QlzgCaseScorer} 逐字相同</h3>
 * <ol>
 * <li><b>不用 double 累加</b>：分数一律 {@code BigDecimal}。五项里有四项是整数，
 *     唯一的小数项是 {@code ln}，而它是<b>先</b>定标到 6 位再乘 3 ——
 *     先乘后定标会得到不同的末位（{@code 3 × 0.0000005} 的进位方向不一样）；</li>
 * <li>🔴 <b>{@code ln} 走 {@link StrictMath}，不走 {@link Math}</b>。
 *     {@code Math.log} 的 JLS 契约只要求「精度在 1 ulp 内」，<b>不</b>要求跨平台位级一致；
 *     {@code StrictMath.log} 要求。差 1 ulp 在这里的后果不是「分数差一点点」，
 *     而是两条 {@code usage_count} 相近的话术在<b>不同机器上</b>换了位置 ——
 *     评估师在自己机器上记住「第三条是我要的」，在同事机器上点到了另一条，
 *     两段不同的文字都进了法定报告，而两处都没有任何异常；</li>
 * <li><b>逐项明细用 {@code LinkedHashMap}</b>，同分名次由 {@link #order()} 决定，
 *     不引入随机数、不依赖 {@code HashMap} 的遍历顺序。</li>
 * </ol>
 *
 * <h3>🔴 排序结果<b>必须可解释</b>，这是 §11.6.2 的实现纪律②，不是体验加分项</h3>
 * 右栏每条话术下面要显示「因为：权利类型=划拨 · 目的=抵押 · 本机构用过 37 次」。
 * 所以 {@link Scored#reasons()} 是<b>给人读的句子</b>，{@link Scored#detail()} 是
 * <b>给机器复算的明细</b>，两份都返回。只给分不给理由的排序评估师不会信，
 * 而他不信的结果是自己搜 —— 那本表就白建了。
 *
 * <p>🔴 命中条件的<b>显示顺序</b>来自品类 {@code param_schema} 的键声明顺序
 * （{@link Vocabulary#keyOrder()}），<b>不是</b> {@code trigger_expr} 的键序：
 * 那一列是 MySQL {@code json}，会按键长升序重排，于是同一组条件在不同话术上
 * 会显示成不同的顺序，而评估师会以为它们是两种不同的条件。
 *
 * <p>🔴 {@code reasons} 与 {@code detail.items[].reason} 里<b>一律不写表情符号、
 * 不写 markdown 记号</b>（🔴 / ⚠ / {@code **}）：这两份是<b>界面文案</b>，
 * 前端按纯文本渲染，写进去就是用户看得见的一串乱码方块。
 * 前端仓有一条全仓守卫（{@code renderedMarkdownBan.spec.ts}）钉着这件事，
 * 但它扫的是 vue3 源码里的字面量 —— <b>扫不到后端返回的字符串</b>，
 * 所以这道纪律只能在写这些句子的地方自己守。注释里的 🔴 不受此限（注释不渲染）。
 *
 * <h3>🔴 未命中也要说出来</h3>
 * {@link Scored#detail()} 里的 {@code missed} 一段记的是「这条要求
 * {@code right_type=划拨}，而当前标的是出让」。没有它的话，
 * 「划拨土地使用权限制」这条话术排在第 9 位，评估师看到的是一串数字，
 * 而他真正要知道的是<b>为什么它没排上来</b> —— 那往往意味着标的属性漏填了，
 * 而漏填的属性还会让 R01–R30 里的另一条规则误判。
 *
 * @author 走进新时代
 */
public final class QlzgPhraseScoring {

    /** 命中一个触发键加多少分 */
    public static final BigDecimal WEIGHT_HIT_KEY = BigDecimal.valueOf(10);

    /** {@code ln(usage_count + 1)} 的乘数 */
    public static final BigDecimal WEIGHT_USAGE_LOG = BigDecimal.valueOf(3);

    /** 本机构自有话术的加分 */
    public static final BigDecimal BONUS_OWN_ORG = BigDecimal.valueOf(5);

    /** M2 改写沉淀话术的加分 */
    public static final BigDecimal BONUS_FROM_AI_EDITED = BigDecimal.valueOf(2);

    /**
     * 🔴 未审核话术的<b>沉底</b>分
     *
     * <p>规格原话是「直接沉底，<b>不是</b>过滤掉 —— 让管理员看得见积压」。
     * 🔴 但它管的是<b>话术库管理页</b>：候选列表那一侧另有一道 SQL 闸
     * （{@code QlzgPhraseMapper#selectCandidateList} 只取 {@code APPROVED}），
     * 两道<b>都要在</b>。理由是节内话术通常只有 4 条，{@code -1000} 只把未审核那条
     * 排到第 4 —— 它照样在面板第一屏上、照样能点，而 {@code source_type=PHRASE}
     * <b>不</b>标红（R16 抓不到），一段没人审过的文字就这样进了法定报告正文。
     * SQL 那道是<b>闸</b>，这里的 {@code -1000} 是<b>网</b>。
     */
    public static final BigDecimal PENALTY_NOT_APPROVED = BigDecimal.valueOf(-1000);

    /** 总分的定标位数 */
    public static final int SCORE_SCALE = 4;

    /** {@code ln} 的定标位数：先定标再乘，理由见类注释的确定性纪律① */
    private static final int LOG_SCALE = 6;

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCORE_SCALE, RoundingMode.HALF_UP);

    private QlzgPhraseScoring() {
    }

    /**
     * 打分结果的<b>词表</b>：解释文本要用中文名，键序要用声明顺序
     *
     * @param keyOrder 品类 {@code param_schema} 里键的<b>声明顺序</b>，
     *                 决定「因为：…」那一句里条件的先后
     * @param labels   {@code field_key} → 中文名；查不到时退回用键本身
     */
    public record Vocabulary(List<String> keyOrder, Map<String, String> labels) {

        public Vocabulary {
            keyOrder = keyOrder == null ? List.of() : List.copyOf(keyOrder);
            labels = labels == null ? Map.of() : Map.copyOf(labels);
        }

        public static Vocabulary empty() {
            return new Vocabulary(List.of(), Map.of());
        }

        public String labelOf(String fieldKey) {
            String label = labels.get(fieldKey);
            return label == null || label.isBlank() ? fieldKey : label;
        }

        /**
         * 🔴 把一组键排成「品类 schema 的声明顺序，schema 里没有的排在最后并按字典序」
         *
         * <p>后半句不是多余的：{@code trigger_expr} 的键<b>应当</b>都在 schema 里
         * （写路径有校验），但一条老话术可能在品类改过 schema 之后留下一个孤儿键。
         * 那种键仍然要出现在解释里 —— 它恒不命中，而「恒不命中」这件事本身
         * 就是评估师最需要看见的信息。字典序是为了让顺序<b>确定</b>。
         */
        public List<String> ordered(Set<String> keys) {
            List<String> ordered = new ArrayList<>(keys.size());
            List<String> rest = new ArrayList<>();
            for (String key : keyOrder) {
                if (keys.contains(key)) {
                    ordered.add(key);
                }
            }
            for (String key : keys) {
                if (!ordered.contains(key)) {
                    rest.add(key);
                }
            }
            Collections.sort(rest);
            ordered.addAll(rest);
            return ordered;
        }
    }

    /**
     * 一条话术的打分结果
     *
     * @param phraseId   话术编号
     * @param phraseName 话术名称，候选列表里唯一能被扫读的东西
     * @param score      总分，{@value #SCORE_SCALE} 位定标
     * @param hitKeys    命中的触发键个数（<b>原始</b>命中数，半命中时也如实记着）
     * @param triggered  🔴 条件是否<b>全部</b>命中；无条件的话术恒为 {@code true}
     * @param reasons    🔴 给人读的句子，见类注释
     * @param detail     🔴 给机器复算的明细，逐项 {@code {item,label,score,reason}}
     */
    public record Scored(Long phraseId, String phraseName, BigDecimal score, int hitKeys,
                         boolean triggered, List<String> reasons, Map<String, Object> detail) {

        public Scored {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
            detail = detail == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(detail));
        }

        /**
         * 🔴 排序用的「具体度」决胜键：全命中时是命中键数，<b>没</b>全命中时恒为 {@code -1}
         *
         * <p>为什么不直接用 {@link #hitKeys()}：半命中的话术拿了 0 分，
         * 而它的 {@code hitKeys} 仍然大于一条全命中的<b>无条件</b>话术（{@code hitKeys=0}）。
         * 两者分数相等时按 {@code hitKeys} 决胜，半命中那条排前面 ——
         * 它讲的条件一个都没被满足，却压在一条讲得通的话术头上。
         * 塌成同一个 {@code -1} 之后，所有没触发的话术在这一级并列，
         * 顺序落到后面的名字与编号上，<b>确定</b>且不误导。
         */
        public int specificity() {
            return triggered ? hitKeys : -1;
        }

        /** 「因为：权利类型=划拨 · 目的=抵押 · 本机构用过 37 次」 */
        public String because() {
            return reasons.isEmpty() ? "无特别理由" : "因为：" + String.join(" · ", reasons);
        }
    }

    /**
     * 🔴 排序：分数降序 → 具体度降序 → 话术名字典序 → 编号升序
     *
     * <p>具体度用 {@link Scored#specificity()} 而<b>不是</b> {@code hitKeys}，理由写在那个方法上。
     *
     * <p>后两级<b>必须存在</b>：两条 {@code score_base} 都是 0、都没配触发条件、
     * {@code usage_count} 也都是 0 的话术（新机构刚开通时那 56 条种子里到处都是这种），
     * 分数完全相等。没有决胜键的话顺序由 {@code selectList} 的返回顺序决定，
     * 而那顺序在有 {@code ORDER BY} 时也只保证到 SQL 那一级 ——
     * Java 侧 {@code sort} 是稳定排序，所以实际会沿用 SQL 的顺序，
     * 但 SQL 那一级的 {@code id ASC} 是<b>粗排</b>用的，与最终分数无关。
     * 结果就是「今天第一条是 A、明天第一条是 B」，而两处都不报错。
     */
    public static Comparator<Scored> order() {
        return Comparator.comparing(Scored::score).reversed()
                .thenComparing(Comparator.comparingInt(Scored::specificity).reversed())
                .thenComparing(Scored::phraseName,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Scored::phraseId,
                        Comparator.nullsLast(Comparator.naturalOrder()));
    }

    /** 逐条打分并按 {@link #order()} 排好 */
    public static List<Scored> rank(List<QlzgPhraseDO> phrases, QlzgPhraseContext context,
                                    Vocabulary vocabulary) {
        if (phrases == null || phrases.isEmpty()) {
            return List.of();
        }
        List<Scored> scored = new ArrayList<>(phrases.size());
        for (QlzgPhraseDO phrase : phrases) {
            if (phrase != null) {
                scored.add(score(phrase, context, vocabulary));
            }
        }
        scored.sort(order());
        return scored;
    }

    /**
     * 给一条话术打分
     *
     * <p>🔴 纯函数：不读库、不读 Spring 上下文、不读时钟。
     * 所以「同一份报告打开两次，候选顺序一致」这句话是<b>能被证明</b>的，
     * 而不是「测过几次都一样」。
     */
    public static Scored score(QlzgPhraseDO phrase, QlzgPhraseContext context,
                               Vocabulary vocabulary) {
        QlzgPhraseContext effective = context == null
                ? QlzgPhraseContext.empty(null, null) : context;
        Vocabulary words = vocabulary == null ? Vocabulary.empty() : vocabulary;

        List<String> matchedKeys = new ArrayList<>();
        List<String> missedKeys = new ArrayList<>();
        match(phrase.getTriggerExpr(), effective, words, matchedKeys, missedKeys);
        int hitKeys = matchedKeys.size();
        int conditionCount = phrase.getTriggerExpr() == null ? 0 : phrase.getTriggerExpr().size();
        // 🔴 全命中才算「触发」，理由见类注释「全命中才加分」那一节
        boolean triggered = hitKeys >= conditionCount;

        int usageCount = phrase.getUsageCount() == null ? 0 : Math.max(0, phrase.getUsageCount());
        BigDecimal usageBonus = BigDecimal.valueOf(StrictMath.log(usageCount + 1.0))
                .setScale(LOG_SCALE, RoundingMode.HALF_UP)
                .multiply(WEIGHT_USAGE_LOG);
        boolean ownOrg = phrase.getOrgId() != null && phrase.getOrgId().equals(effective.tenantId());
        boolean fromAiEdited = QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource()
                .equals(phrase.getSource());
        boolean approved = QlzgPhraseReviewStatusEnum.APPROVED.getStatus()
                .equals(phrase.getReviewStatus());

        BigDecimal base = scaled(phrase.getScoreBase());
        BigDecimal hitBonus = triggered
                ? WEIGHT_HIT_KEY.multiply(BigDecimal.valueOf(hitKeys)) : ZERO;
        BigDecimal orgBonus = ownOrg ? BONUS_OWN_ORG : ZERO;
        BigDecimal sourceBonus = fromAiEdited ? BONUS_FROM_AI_EDITED : ZERO;
        BigDecimal reviewPenalty = approved ? ZERO : PENALTY_NOT_APPROVED;
        BigDecimal total = base.add(hitBonus).add(usageBonus).add(orgBonus)
                .add(sourceBonus).add(reviewPenalty)
                .setScale(SCORE_SCALE, RoundingMode.HALF_UP);

        List<String> reasons = new ArrayList<>();
        List<Map<String, Object>> items = new ArrayList<>(6);
        items.add(item("score_base", "基础分", base,
                base.signum() == 0 ? "没有配基础分" : "人工给的基础排序分"));
        // 🔴 半命中时【不】把命中的那几个键写进「因为：…」：那句话是评估师决定点不点的依据，
        //    写「因为：目的=抵押」而这条话术讲的是划拨，等于给他一个错的点击理由。
        //    命中的键仍然在 detail 的 matched 里如实记着，供复算与排障
        if (triggered) {
            for (String key : matchedKeys) {
                reasons.add(words.labelOf(key) + "=" + effective.fact(key));
            }
        } else {
            reasons.add("触发条件未全部满足（命中 " + hitKeys + "/" + conditionCount + "）");
        }
        items.add(item("trigger_hit", "触发条件命中", hitBonus,
                conditionCount == 0
                        ? "这条话术没有配触发条件，任何标的都一样"
                        : (triggered
                                ? "全部 " + hitKeys + " 个条件都命中，每个 +"
                                        + WEIGHT_HIT_KEY.stripTrailingZeros().toPlainString()
                                        + " 分：越具体的条件排越前"
                                : "配了 " + conditionCount + " 个条件、只命中 " + hitKeys
                                        + " 个，所以一分不加——trigger_expr 的语义是「全部相等才命中」，"
                                        + "半命中就加分会让一条讲划拨的话术排在出让土地的抵押报告最前面")));
        items.add(item("usage", "本机构用过", usageBonus,
                usageCount == 0 ? "还没被用过" : "本机构用过 " + usageCount + " 次"));
        if (usageCount > 0) {
            reasons.add("本机构用过 " + usageCount + " 次");
        }
        items.add(item("own_org", "机构自有", orgBonus, ownOrg
                ? "本机构自建的话术，优先于平台公共话术"
                : "平台公共话术"));
        if (ownOrg) {
            reasons.add("本机构自有话术");
        }
        items.add(item("source", "来源", sourceBonus, fromAiEdited
                ? "AI 生成、被评估师改写之后沉淀下来的段落"
                : "人工撰写"));
        if (fromAiEdited) {
            reasons.add("评估师改写后沉淀");
        }
        items.add(item("review", "审核状态", reviewPenalty, approved
                ? "已通过审核"
                : "未通过审核，沉底 1000 分——它不会进候选列表，这一项只在话术库管理页看得见"));
        if (!approved) {
            reasons.add("未通过审核（沉底）");
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("items", items);
        detail.put("triggered", triggered);
        detail.put("hit_keys", hitKeys);
        detail.put("condition_count", conditionCount);
        detail.put("matched", matchedKeys);
        detail.put("missed", missed(missedKeys, phrase.getTriggerExpr(), effective, words));
        detail.put("total", total);
        return new Scored(phrase.getId(), phrase.getPhraseName(), total, hitKeys, triggered,
                reasons, detail);
    }

    // ==================== 触发条件比对 ====================

    /**
     * 🔴 语义是「<b>全部</b>键相等才命中」；本方法只把键分成命中 / 未命中两堆
     *
     * <p>不支持运算符、区间、或关系 —— 那是复核规则 {@code expr} 的活儿（aviator）。
     * 给话术加表达式能力的后果是：一个机构能在话术库里写出一段
     * <b>不经复核规则审查</b>就进入法定报告正文的条件逻辑。
     *
     * <p>🔴「加多少分」<b>不在</b>这里决定，在 {@link #score} 里，而且是<b>全命中才加</b>
     * （见类注释「全命中才加分」）。本方法仍然如实记下半命中的那几个键：
     * {@code detail.matched} 要能复算，排障时也要看得出「到底哪一个条件没满足」。
     */
    private static void match(Map<String, Object> triggerExpr, QlzgPhraseContext context,
                              Vocabulary words, List<String> matchedSink,
                              List<String> missedSink) {
        if (triggerExpr == null || triggerExpr.isEmpty()) {
            return;
        }
        for (String key : words.ordered(new LinkedHashSet<>(triggerExpr.keySet()))) {
            Object expected = triggerExpr.get(key);
            String actual = context.fact(key);
            if (valueEquals(expected, actual)) {
                matchedSink.add(key);
            } else {
                missedSink.add(key);
            }
        }
    }

    /**
     * 🔴 数值要<b>按值</b>比，不按字符串比
     *
     * <p>{@code trigger_expr} 是 MySQL {@code json}，Jackson 把 {@code 1998} 读成
     * {@code Integer}、把 {@code 1998.0} 读成 {@code Double}；而标的属性那边
     * 可能是字符串 {@code "1998"}。三种表示法指的是同一个事实，
     * 按字符串比会得到「恒不命中且不报错」—— 本列最危险的失败模式。
     *
     * <p>🔴 但<b>不</b>做「数字与字符串互转后比」之外的任何宽松化：
     * {@code "划拨 "}（带尾空格）与 {@code "划拨"} 视为相等（{@link QlzgPhraseContext#normalize}
     * 会 trim），而 {@code "划拨土地"} 与 {@code "划拨"} <b>不</b>相等。
     * 后者要是也放过，「权利性质=划拨」这条话术会出现在一份
     * 权利性质填着别的什么的报告里，而那是一段进法定报告正文的文字。
     */
    static boolean valueEquals(Object expected, String actual) {
        if (expected == null) {
            // 🔴 条件里写了一个 null 值：等价于「这个键必须存在且值为空」。
            //    这种写法在库里出现只可能是有人手工改的，按「不命中」处理并如实解释
            return false;
        }
        if (actual == null) {
            return false;
        }
        String expectedText = QlzgPhraseContext.normalize(expected);
        if (expectedText == null) {
            return false;
        }
        if (expectedText.equals(actual)) {
            return true;
        }
        BigDecimal expectedNumber = asNumber(expectedText);
        BigDecimal actualNumber = asNumber(actual);
        return expectedNumber != null && actualNumber != null
                && expectedNumber.compareTo(actualNumber) == 0;
    }

    private static BigDecimal asNumber(String text) {
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 未命中的那一批，每条说清「要求什么、实际是什么」 */
    private static List<Map<String, Object>> missed(List<String> missedKeys,
                                                    Map<String, Object> triggerExpr,
                                                    QlzgPhraseContext context, Vocabulary words) {
        if (missedKeys.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>(missedKeys.size());
        for (String key : missedKeys) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", key);
            row.put("label", words.labelOf(key));
            row.put("expected", QlzgPhraseContext.normalize(triggerExpr.get(key)));
            String actual = context.fact(key);
            row.put("actual", actual);
            row.put("reason", actual == null
                    ? "当前标的没填「" + words.labelOf(key) + "」，所以这条话术没排上来"
                    : "当前标的的「" + words.labelOf(key) + "」是「" + actual
                            + "」，而这条话术要求「"
                            + QlzgPhraseContext.normalize(triggerExpr.get(key)) + "」");
            rows.add(row);
        }
        return rows;
    }

    // ==================== 工具 ====================

    private static BigDecimal scaled(Integer value) {
        return value == null ? ZERO : BigDecimal.valueOf(value).setScale(SCORE_SCALE, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> item(String item, String label, BigDecimal score,
                                            String reason) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("item", item);
        row.put("label", label);
        row.put("score", score);
        row.put("reason", reason);
        return row;
    }

}
