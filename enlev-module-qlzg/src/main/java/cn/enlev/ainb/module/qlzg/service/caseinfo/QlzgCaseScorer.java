package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgRecallLayerOpEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgScoreTierOpEnum;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseRecallLayer;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseScoreWeights;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 确定性打分器（§11.2.4）—— 纯函数，不读库、不读 Spring 上下文
 *
 * <h3>🔴 它必须是一个纯函数，这不是洁癖，是 D5 验收项的唯一可行解</h3>
 * 「同输入两次跑结果一致」要能被<b>证明</b>，而证明的办法是
 * 「把同样的四个入参喂两遍，断言两份 {@code score_detail} 逐字节相同」。
 * 若打分器读了库（例如去查数据源还在不在）或读了时钟（例如拿「今天」当基准日），
 * 这条断言就只能在<b>同一毫秒内</b>成立，于是它变成一条永远绿但什么都没证的测试。
 * 所以基准日是<b>入参</b>，不是 {@code LocalDate.now()}。
 *
 * <h3>🔴 三条确定性纪律，与 {@code case_score_weights.determinism} 里声明的完全一致</h3>
 * <ol>
 *   <li><b>不用 double 累加</b>：分数一律 {@code BigDecimal}。权重表里全是可以带小数的
 *       （+2.5 这类），double 累加会得到 {@code 78.49999999999999}，
 *       两次跑的<b>字符串形式</b>不一致 —— 而 {@code score_detail} 逐项相加
 *       必须与总分对得上，前端要把它显示出来。</li>
 *   <li><b>按数组顺序遍历</b>：{@code items} 是 JSON 数组，逐项累加。
 *       🔴 逐项明细用 {@code LinkedHashMap}，不用 {@code HashMap} ——
 *       后者遍历顺序不稳定，两次跑出的 JSON 文本不同，
 *       虽然解析后相等，但「diff 两次结果」这个排障动作会一直报差异。</li>
 *   <li><b>不引入随机数</b>。同分时的名次由调用方按「成交日期降序 + 案例编号升序」
 *       这两个确定的键决定，见 {@code QlzgCaseRecallServiceImpl} 的排序器。</li>
 * </ol>
 *
 * <p>⚠️ 唯一一处 double 是球面距离（{@code GeoPoint#distanceMeters}），
 * 而它算完立刻收敛成整数米，不进累加。理由写在那里。
 *
 * <h3>🔴 {@code field} 是<b>事实键</b>，两侧各自翻译，见 {@link QlzgCaseRecallFacts}</h3>
 * 打分器<b>完全不认识</b> {@code qlzg_case} 的列名。它只按 {@code field} 从两份事实袋里取值，
 * 取不到就记 SKIP 与原因。所以往 {@code items} 里加一项新打分，
 * 需要的是「两侧各多翻译一个事实」，而不是「在这里多写一个 case 分支」。
 *
 * <h3>🔴 「不可比」与「命中兜底档」是两件不同的事，{@code score_detail} 里必须分得开</h3>
 * 两者的分数都是 0，而它们的 {@code reason} 完全不同：
 * 「标的没填建筑面积，这一项没法比」与「面积差 42.3%，超出最高档 30%」。
 * 前者要评估师去补标的属性，后者要他去看那条案例是不是真的可比。
 * 合成一句「0 分」的话，{@code score_detail} 就只剩下一个总分的作用，
 * 而 §11.2.4 明写它<b>不是</b>体验加分项，是应对质询的必需品。
 *
 * @author 走进新时代
 */
@Slf4j
public final class QlzgCaseScorer {

    /** {@code score_detail} 的键名。🔴 与 {@code QlzgCaseMatchDO#scoreDetail} 的注释对齐 */
    public static final String DETAIL_ITEMS = "items";
    public static final String DETAIL_TOTAL_MAX = "total_max";
    public static final String DETAIL_ITEM = "item";
    public static final String DETAIL_LABEL = "label";
    public static final String DETAIL_TIER = "tier";
    public static final String DETAIL_SCORE = "score";
    public static final String DETAIL_NOTE = "note";
    public static final String DETAIL_REASON = "reason";

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private QlzgCaseScorer() {
    }

    /**
     * 一条案例的打分结果
     *
     * @param score            总分
     * @param scoreDetail      逐项明细，{@code {items: [...], total_max: N}}，
     *                         每一项是 {@code {item, label, tier, score, note, reason}}
     * @param dealDateDiffDays 🔴 成交日与基准日相差的天数（绝对值），算不出来时 {@code null}。
     *                         由 {@code score} 顺手带出、<b>不是</b>让调用方自己再算一遍：
     *                         R32 的预选警示与 {@code DATE_DIFF} 打分项必须说同一个数，
     *                         而只有这里能保证两者读的是<b>同一个</b> {@code caseFacts}
     *                         （调用方若直接读 {@code caseRow.getTransactionDate()}，
     *                         哪天 {@code QlzgCaseRecallFacts.ofCase} 那一侧加了归一化，
     *                         两处就会对同一条案例给出不同的天数，而且两边都看着是对的）
     */
    public record Scored(BigDecimal score, Map<String, Object> scoreDetail, Long dealDateDiffDays) {
    }

    /**
     * 给一条案例打分
     *
     * @param subjectFacts 标的侧事实袋，由 {@link QlzgCaseRecallFacts#ofSubject} 造
     * @param baseDate     🔴 评估基准日，取自 {@code qlzg_project.base_date}，<b>不是</b>今天
     * @param caseRow      案例行
     * @param weights      权重表，取自 {@code qlzg_category.case_score_weights}
     */
    public static Scored score(QlzgCaseRecallFacts subjectFacts, LocalDate baseDate,
                               QlzgCaseDO caseRow, QlzgCaseScoreWeights weights) {
        QlzgCaseRecallFacts caseFacts = QlzgCaseRecallFacts.ofCase(caseRow);
        List<QlzgCaseScoreWeights.Item> items = weights != null && weights.getItems() != null
                ? weights.getItems() : List.of();

        List<Map<String, Object>> details = new ArrayList<>(items.size());
        BigDecimal total = ZERO;
        BigDecimal totalMax = ZERO;
        for (QlzgCaseScoreWeights.Item item : items) {
            Outcome outcome = scoreItem(item, subjectFacts, caseFacts, baseDate);
            total = total.add(outcome.score());
            totalMax = totalMax.add(item.maxScore());
            details.add(detailOf(item, outcome));
        }

        // 🔴 LinkedHashMap：键序固定，两次跑出的 JSON 文本相同
        Map<String, Object> scoreDetail = new LinkedHashMap<>(4);
        scoreDetail.put(DETAIL_ITEMS, details);
        scoreDetail.put(DETAIL_TOTAL_MAX, totalMax);
        // 🔴 走 caseFacts 而不是 caseRow：与上面 DATE_DIFF 那一项读的是同一个事实袋，
        //    见 Scored#dealDateDiffDays 的注释
        return new Scored(total, scoreDetail,
                dealDateDiffDays(baseDate, caseFacts.date(QlzgCaseRecallFacts.TRANSACTION_DATE)));
    }

    /**
     * 声明上限（逐项取最高档再相加），与 {@code score_detail.total_max} 是同一个算法
     *
     * <p>🔴 存在的理由是<b>让前端能把「结构性拿不到」这句话说出来</b>：
     * 一条人工录入的案例永远拿不到 {@code IS_VERIFIED}(+10) 与 {@code SOURCE_QUALITY}(+8)，
     * 所以它的得分率分母不是 {@code total_max}。
     * 界面上只写「120/158」的话，评估师会以为自己的案例质量差 ——
     * 而它差的这 18 分是<b>结构性</b>拿不到的，不是他录错了什么。
     *
     * <p>⚠️ 这个方法与 {@code score(...)} 算的是同一个数，之所以还要单独暴露，
     * 是因为「一批案例一个都没召回到」的时候 {@code score(...)} 压根不会被调用，
     * 而召回面板仍然要显示这个分母。
     *
     * @param weights 权重表
     * @return 声明上限
     */
    public static BigDecimal declaredTotalMax(QlzgCaseScoreWeights weights) {
        if (weights == null || weights.getItems() == null) {
            return ZERO;
        }
        BigDecimal total = ZERO;
        for (QlzgCaseScoreWeights.Item item : weights.getItems()) {
            total = total.add(item.maxScore());
        }
        return total;
    }

    /**
     * 成交日与评估基准日相差的天数（<b>取绝对值</b>），任一为 {@code null} 时返回 {@code null}
     *
     * <p>🔴 抽出来公开，是因为这个数有<b>两个</b>消费者，而它们必须说同一个数：
     * <ol>
     *   <li>{@code scoreDays}（{@code DATE_DIFF} 打分项）—— 决定这条案例得 20 / 12 / 5 / 0 分；</li>
     *   <li>{@code QlzgCaseRecallServiceImpl} 的 R32 预选警示 —— 决定要不要提示
     *       「选用这条案例，复核会打 WARN」。</li>
     * </ol>
     * 两处各写一遍 {@code ChronoUnit.DAYS.between} 的话，漂的方向是<b>其中一处丢了绝对值</b> ——
     * 而那一处不会报错，只会开始把「晚于基准日」的案例算成负数天，
     * 于是打分与警示对同一条案例给出互相矛盾的说法。
     *
     * <p>🔴 取绝对值的理由（与原 {@code scoreDays} 里的注释是同一条）：
     * 基准日在过去、而案例是上个月成交的，这种「晚于基准日」的案例在实务里同样要修正
     * （方向相反而已）。不取绝对值的话天数是负数，于是<b>所有</b>晚于基准日的案例
     * 都命中最严的那一档（+20），而它们恰恰是修正幅度最大的一批。
     *
     * <p>⚠️ 返回 {@code Long} 而不是 {@code long}：null 是一个<b>有意义的第三态</b>，
     * 表示「算不出来」（项目没有基准日，或这条案例没有成交日期）。
     * 用 {@code -1} 之类的哨兵值代替的话，调用方要么忘了判、要么把哨兵当成天数拼进文案，
     * 而这两种都比 null 难发现。R32 那时也确实判不了，所以调用方对 null 的正确反应是<b>不挂警示</b>。
     *
     * @param baseDate 评估基准日（来自 {@code qlzg_project.base_date}），可空
     * @param caseDate 案例成交日期（来自 {@code qlzg_case.transaction_date}），可空
     * @return 相差天数的绝对值；任一入参为空时 {@code null}
     */
    public static Long dealDateDiffDays(LocalDate baseDate, LocalDate caseDate) {
        if (baseDate == null || caseDate == null) {
            return null;
        }
        return Math.abs(ChronoUnit.DAYS.between(baseDate, caseDate));
    }

    // ==================== 单项 ====================

    /**
     * 一项的结果
     *
     * @param tier   命中的档位描述，{@code null} 表示没命中任何档（含不可比）
     * @param reason 🔴 恒非空，见类注释里「不可比与兜底档必须分得开」那一段
     */
    private record Outcome(BigDecimal score, String tier, String reason) {
    }

    private static Outcome scoreItem(QlzgCaseScoreWeights.Item item, QlzgCaseRecallFacts subject,
                                     QlzgCaseRecallFacts caseFacts, LocalDate baseDate) {
        String field = item.getField();
        String label = StringUtils.hasText(item.getLabel()) ? item.getLabel() : field;
        if (!StringUtils.hasText(field)) {
            return new Outcome(ZERO, null, "这一项没写 field，打分器不知道读哪个事实");
        }
        List<QlzgCaseScoreWeights.Tier> tiers = item.getTiers();
        if (tiers == null || tiers.isEmpty()) {
            return new Outcome(ZERO, null, "这一项一个档位都没有，没参与打分");
        }
        QlzgScoreTierOpEnum op = primaryOp(tiers);
        if (op == null) {
            // 🔴 一项里只有兜底档（{@code [{when: ELSE, score: N}]}）时，
            //    兜底档<b>就是</b>它的判据 —— 恒命中，得 N 分。
            //    这里若返回 0 分，{@code total_max} 却按 {@code maxScore()} 把 N 算进去，
            //    于是每一条案例都少拿 N 分而分母没变，得分率整体偏低；
            //    名次不受影响（每条案例少拿的分一样），所以这个偏差<b>只能从分母看出来</b>
            return hit(tiers.get(0), "这一项只有兜底档，恒命中");
        }
        return switch (op) {
            case EQ -> scoreEq(tiers, subject, caseFacts, field, label);
            case IN -> scoreIn(tiers, caseFacts, field, label);
            case LE_DAYS -> scoreDays(tiers, caseFacts, field, label, baseDate);
            case LE_RATIO -> scoreRatio(tiers, subject, caseFacts, field, label);
            case LE_METERS -> scoreMeters(tiers, subject, caseFacts, field, label);
            case NOT_NULL, TRUE -> scoreFlag(tiers, caseFacts, field, label);
            // ⚠️ 不可达：{@code primaryOp} 永不返回 ELSE
            case ELSE -> hit(tiers.get(0), "这一项只有兜底档，恒命中");
        };
    }

    /**
     * 取判据算子：<b>第一个不是兜底档</b>的那一档
     *
     * <p>🔴 不看第一项而看第一个非 {@code ELSE}：兜底档恒命中，
     * 而它没有判据，用它决定「这一项要读什么类型的事实」会得到一个 {@code null}。
     *
     * <p>⚠️ 一项里混用两族算子（例如既有 {@code LE_DAYS} 又有 {@code EQ}）时，
     * 只有第一族会被求值，另一族的档位永远轮不到。
     * 这种配置由 {@code QlzgCategoryServiceImpl} 在解析时拦下。
     */
    private static QlzgScoreTierOpEnum primaryOp(List<QlzgCaseScoreWeights.Tier> tiers) {
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum op = tier.whenEnum();
            if (op != null && op != QlzgScoreTierOpEnum.ELSE) {
                return op;
            }
        }
        return null;
    }

    private static Outcome scoreEq(List<QlzgCaseScoreWeights.Tier> tiers,
                                   QlzgCaseRecallFacts subject, QlzgCaseRecallFacts caseFacts,
                                   String field, String label) {
        String subjectText = subject.text(field);
        String caseText = caseFacts.text(field);
        // 🔴 两侧缺失的原因要分得开：前者要评估师去补标的属性，
        //    后者说明这条案例本身录得不全，而它<b>仍然可以是可比的</b>
        //    （一条没填朝向的案例，除了朝向那 5 分之外其余各项照常打分）
        if (subjectText == null) {
            return new Outcome(ZERO, null, "标的没填" + label + "，这一项没法比");
        }
        if (caseText == null) {
            return new Outcome(ZERO, null, "这条案例没填" + label + "，这一项没法比");
        }
        boolean same = subjectText.equals(caseText);
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum when = tier.whenEnum();
            if (when == QlzgScoreTierOpEnum.ELSE || (when == QlzgScoreTierOpEnum.EQ && same)) {
                return hit(tier, same
                        ? label + "相同（「" + caseText + "」）"
                        : label + "不同（标的「" + subjectText + "」/ 案例「" + caseText + "」）");
            }
        }
        return missed(label + (same ? "相同" : "不同") + "，但没有一个档位接住它");
    }

    private static Outcome scoreIn(List<QlzgCaseScoreWeights.Tier> tiers,
                                   QlzgCaseRecallFacts caseFacts, String field, String label) {
        String caseText = caseFacts.text(field);
        if (caseText == null) {
            return new Outcome(ZERO, null, "这条案例没有" + label + "，这一项没法比");
        }
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum when = tier.whenEnum();
            if (when == QlzgScoreTierOpEnum.ELSE
                    || (when == QlzgScoreTierOpEnum.IN && tier.listValue().contains(caseText))) {
                return hit(tier, label + "为「" + caseText + "」");
            }
        }
        return missed(label + "为「" + caseText + "」，不在任何一档的清单里");
    }

    private static Outcome scoreDays(List<QlzgCaseScoreWeights.Tier> tiers, QlzgCaseRecallFacts caseFacts,
                                     String field, String label, LocalDate baseDate) {
        LocalDate caseDate = caseFacts.date(field);
        if (baseDate == null) {
            return new Outcome(ZERO, null, "项目没有评估基准日，" + label + "没法算");
        }
        if (caseDate == null) {
            return new Outcome(ZERO, null, "这条案例没有成交日期，" + label + "没法算");
        }
        // 🔴 两个 null 分支刻意<b>不</b>合并成「dealDateDiffDays 返回 null 就统一说一句」：
        //    「项目没有基准日」是评估师要去项目上补的，「这条案例没有成交日期」是要去案例上补的，
        //    合并成一句话就等于让他猜。算术收进 dealDateDiffDays，理由收进它的 javadoc，
        //    但这两句文案留在原地。
        // ⚠️ 此处拆箱安全：上面两个分支已经把 null 挡掉了
        long days = dealDateDiffDays(baseDate, caseDate);
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum when = tier.whenEnum();
            BigDecimal limit = tier.numberValue();
            if (when == QlzgScoreTierOpEnum.ELSE
                    || (when == QlzgScoreTierOpEnum.LE_DAYS && limit != null
                    && BigDecimal.valueOf(days).compareTo(limit) <= 0)) {
                return hit(tier, "相差 " + days + " 天（基准日 " + baseDate + " / 成交 " + caseDate + "）");
            }
        }
        return missed("相差 " + days + " 天，超出最高档");
    }

    private static Outcome scoreRatio(List<QlzgCaseScoreWeights.Tier> tiers, QlzgCaseRecallFacts subject,
                                      QlzgCaseRecallFacts caseFacts, String field, String label) {
        BigDecimal base = subject.decimal(field);
        BigDecimal actual = caseFacts.decimal(field);
        if (base == null) {
            return new Outcome(ZERO, null, "标的没填" + label + "，这一项没法比");
        }
        if (actual == null) {
            return new Outcome(ZERO, null, "这条案例没填" + label + "，这一项没法比");
        }
        BigDecimal diff = actual.subtract(base).abs();
        String compare = "相差 " + diff.stripTrailingZeros().toPlainString()
                + "（标的 " + base.stripTrailingZeros().toPlainString()
                + " / 案例 " + actual.stripTrailingZeros().toPlainString() + "）";
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum when = tier.whenEnum();
            BigDecimal limit = tier.numberValue();
            // 🔴 不做除法：diff ≤ base × limit 与 diff / base ≤ limit 等价（base > 0），
            //    而前者不涉及小数位与舍入模式，见 QlzgRecallLayerOpEnum#BETWEEN_RATIO
            if (when == QlzgScoreTierOpEnum.ELSE
                    || (when == QlzgScoreTierOpEnum.LE_RATIO && limit != null
                    && diff.compareTo(base.multiply(limit)) <= 0)) {
                return hit(tier, compare);
            }
        }
        return missed(compare + "，超出最高档");
    }

    private static Outcome scoreMeters(List<QlzgCaseScoreWeights.Tier> tiers, QlzgCaseRecallFacts subject,
                                       QlzgCaseRecallFacts caseFacts, String field, String label) {
        QlzgCaseRecallFacts.GeoPoint from = subject.geo(field);
        QlzgCaseRecallFacts.GeoPoint to = caseFacts.geo(field);
        if (from == null || to == null) {
            // 🔴 两侧合成一句：这一项要的是一个<b>距离</b>，
            //    只缺一侧时评估师要做的动作是同一个（把经纬度补上），
            //    而分开写会让前端在召回卡片上显示两条不同的提示，
            //    评估师看不出该补哪一边 —— 实际上两边都要看
            return new Outcome(ZERO, null,
                    (from == null ? "标的" : "这条案例") + "没有可用的经纬度，" + label + "没法算");
        }
        long meters = from.distanceMeters(to);
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum when = tier.whenEnum();
            BigDecimal limit = tier.numberValue();
            if (when == QlzgScoreTierOpEnum.ELSE
                    || (when == QlzgScoreTierOpEnum.LE_METERS && limit != null
                    && BigDecimal.valueOf(meters).compareTo(limit) <= 0)) {
                return hit(tier, "相距 " + meters + " 米");
            }
        }
        return missed("相距 " + meters + " 米，超出最高档");
    }

    private static Outcome scoreFlag(List<QlzgCaseScoreWeights.Tier> tiers, QlzgCaseRecallFacts caseFacts,
                                     String field, String label) {
        Boolean flag = caseFacts.bool(field);
        for (QlzgCaseScoreWeights.Tier tier : tiers) {
            QlzgScoreTierOpEnum when = tier.whenEnum();
            if (when == QlzgScoreTierOpEnum.ELSE
                    || ((when == QlzgScoreTierOpEnum.NOT_NULL || when == QlzgScoreTierOpEnum.TRUE)
                    && Boolean.TRUE.equals(flag))) {
                return hit(tier, label + (Boolean.TRUE.equals(flag) ? "成立" : "不成立"));
            }
        }
        return missed(label + "不成立，而这一项没有兜底档");
    }

    // ==================== 结果装配 ====================

    private static Outcome hit(QlzgCaseScoreWeights.Tier tier, String reason) {
        BigDecimal score = tier.getScore() != null ? tier.getScore() : ZERO;
        return new Outcome(score, tier.describe(), reason);
    }

    /**
     * 走完了全部档位都没命中（配置里缺兜底档，或事实值落在所有档之外）
     *
     * <p>⚠️ 分数是 0，{@code tier} 是 {@code null} —— 与「不可比」的
     * {@code Outcome(0, null, reason)} 形状相同，但 {@code reason} 说的是
     * 「超出最高档」而不是「没法比」。前者是<b>配置缺兜底档</b>（正常，
     * §11.2.4 的时点窗就是「更久 0」），后者是<b>事实缺席</b>（要评估师去补）。
     */
    private static Outcome missed(String reason) {
        return new Outcome(ZERO, null, reason);
    }

    private static Map<String, Object> detailOf(QlzgCaseScoreWeights.Item item, Outcome outcome) {
        // 🔴 LinkedHashMap 且键序固定：这份东西要落进 qlzg_case_match.score_detail，
        //    30 年后被人直接读，也要能被两次跑的结果 diff
        Map<String, Object> detail = new LinkedHashMap<>(8);
        detail.put(DETAIL_ITEM, item.getCode());
        detail.put(DETAIL_LABEL, item.getLabel());
        detail.put(DETAIL_TIER, outcome.tier());
        detail.put(DETAIL_SCORE, outcome.score());
        detail.put(DETAIL_NOTE, item.getNote());
        detail.put(DETAIL_REASON, outcome.reason());
        return detail;
    }

    /**
     * 命中了哪几层召回（进 {@code qlzg_case_match.recall_layer_hits}）
     *
     * <p>🔴 前三层的「命中」等于「标的填了这一项，所以这一层的硬过滤真的生效了」。
     * 标的没填用途时，第 2 层被<b>跳过</b>（见
     * {@code QlzgCaseMapper#selectRecallCandidates} 的注释：拼 {@code = NULL} 会召回 0 条
     * 并触发闸 B），所以它不算命中 —— 而这一层没生效这件事本身要能被看见，
     * 否则评估师会以为召回结果是「同用途」的。
     *
     * <p>🔴 后三层是<b>软</b>过滤，所以「没命中第 6 层」<b>不代表</b>这条案例不该出现，
     * 它只是没拿到距离分。前端不能把这个数组渲染成「通过 / 未通过」的勾选框 ——
     * 那会让评估师以为缺了一层就是不合格，从而手动排除掉一条本可用的远案例，
     * 而市场不活跃的区域恰恰只有远案例（§11.2.1）。
     *
     * @return 升序的层号清单；层号缺失的层用它在数组里的位置 + 1 兜底
     */
    public static List<Integer> recallLayerHits(QlzgCaseRecallFacts subject, LocalDate baseDate,
                                                QlzgCaseDO caseRow,
                                                List<QlzgCaseRecallLayer> layers) {
        if (layers == null || layers.isEmpty()) {
            return Collections.emptyList();
        }
        QlzgCaseRecallFacts caseFacts = QlzgCaseRecallFacts.ofCase(caseRow);
        List<Integer> hits = new ArrayList<>(layers.size());
        for (int index = 0; index < layers.size(); index++) {
            QlzgCaseRecallLayer layer = layers.get(index);
            Integer number = layer.getLayer() != null ? layer.getLayer() : index + 1;
            if (layerHit(layer, subject, caseFacts, baseDate)) {
                hits.add(number);
            }
        }
        Collections.sort(hits);
        return hits;
    }

    private static boolean layerHit(QlzgCaseRecallLayer layer, QlzgCaseRecallFacts subject,
                                    QlzgCaseRecallFacts caseFacts, LocalDate baseDate) {
        QlzgRecallLayerOpEnum op = layer.opEnum();
        if (op == null) {
            return false;
        }
        String field = layer.getField();
        return switch (op) {
            // 🔴 前三层的过滤已经在 SQL 里做过了，所以「标的填了这一项」就等于命中
            case EQ -> StringUtils.hasText(field) && subject.text(field) != null;
            case BETWEEN_RATIO -> {
                BigDecimal base = subject.decimal(field);
                BigDecimal actual = caseFacts.decimal(field);
                BigDecimal ratio = layer.getRatio();
                yield base != null && actual != null && ratio != null
                        && actual.subtract(base).abs().compareTo(base.multiply(ratio)) <= 0;
            }
            case GE_MONTHS_BEFORE_BASE -> {
                LocalDate caseDate = caseFacts.date(field);
                Integer months = layer.getMonths();
                yield baseDate != null && caseDate != null && months != null
                        && !caseDate.isBefore(baseDate.minusMonths(months));
            }
            case ST_DISTANCE_SPHERE -> {
                QlzgCaseRecallFacts.GeoPoint from = subject.geo(field);
                QlzgCaseRecallFacts.GeoPoint to = caseFacts.geo(field);
                Integer meters = layer.getMeters();
                yield from != null && to != null && meters != null
                        && from.distanceMeters(to) <= meters;
            }
        };
    }

}
