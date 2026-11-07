package cn.enlev.ainb.module.qlzg.service.phrase;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.phrase.QlzgPhraseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseReviewStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgPhraseSourceEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgPhraseScoring} 与 {@link QlzgPhraseContext} 的单元测试 —— §11.6.2 的排序
 *
 * <h3>🔴 本文件里最要紧的是 {@link AllOrNothingTriggerGate}</h3>
 * 规格那一行写的是「命中<b>键数</b> × 10」，逐字照做会得到<b>部分记分</b>，那是错的：
 * 一条 {@code {"right_type":"划拨","usage":"住宅"}} 的话术，在一份<b>出让</b>土地的
 * 住宅抵押报告里 {@code usage} 命中了、拿到 10 分，于是<b>排在一条无条件的通用话术前面</b>
 * —— 而它整段讲的是划拨。评估师点它是因为它排第一，插进正文的是一段与标的事实相反的话，
 * 全程 200 无异常，而 {@code source_type=PHRASE} <b>不</b>标红（R16 抓不到）。
 *
 * <h3>🔴 {@link SpecificityTieBreak} 钉的是那道闸的<b>连带后果</b></h3>
 * 只把分数砍成 0 还不够：半命中那条的 {@code hitKeys} 仍然是 1，
 * 而一条全命中的<b>无条件</b>话术 {@code hitKeys} 是 0。两者分数相等，
 * 按 {@code hitKeys} 决胜的话，讲的条件一个都没被满足的那条反而排前面。
 * 所以决胜键是 {@link QlzgPhraseScoring.Scored#specificity()}（没触发就塌成 {@code -1}）。
 *
 * <h3>🔴 {@link LogScaleOrder} 钉的是「先定标再乘」</h3>
 * 那一条用了 {@code usage_count = 176}：本机在 0..200000 里搜出来的第一个分歧点，
 * 先定标到 6 位再乘 3 得 <b>15.5285</b>，先乘 3 再定标到 4 位得 <b>15.5284</b>。
 * 差的是最后一位 —— 而最后一位在这里的意义不是精度，是<b>确定性</b>：
 * 两条 {@code usage_count} 相近的话术会因为这一位换位置，
 * 评估师在自己机器上记住「第三条是我要的」，在同事机器上点到了另一条，
 * 两段不同的文字都进了法定报告，而两处都没有任何异常。
 *
 * <h3>⚠️ 刻意不测的东西</h3>
 * 不测「{@code trigger_expr} 的键不在品类 schema 里」—— 那是<b>写路径</b>的校验
 * （{@code PHRASE_TRIGGER_KEY_NOT_INDEXED}）的职责，打分器只对已经存进库的行负责，
 * 而它对孤儿键的处置（{@link VocabularyKeyOrder#orphanKeysGoLast}）是「如实显示出来」。
 * 也不测 SQL 那道 {@code review_status = 'APPROVED'} 的闸：那是
 * {@code QlzgPhraseMapper#selectCandidateList} 的事，
 * 这里的 {@code -1000} 是<b>网</b>不是闸，两道都要在（见 {@link NotApprovedSink}）。
 *
 * @author 走进新时代
 */
public class QlzgPhraseScoringTest {

    private static final Long TENANT = 122L;

    /** 品类 param_schema 的键声明顺序，只列本测试用得上的那几个 */
    private static final QlzgPhraseScoring.Vocabulary VOCAB = new QlzgPhraseScoring.Vocabulary(
            List.of("right_type", "area_type", "usage", "decoration", "built_year"),
            Map.of("right_type", "权利性质", "area_type", "面积口径", "usage", "规划用途",
                    "decoration", "装修状况", "built_year", "建成年份"));

    private static QlzgPhraseContext context(String... kv) {
        Map<String, String> facts = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            facts.put(kv[i], kv[i + 1]);
        }
        return QlzgPhraseContext.of("REAL_ESTATE_MORTGAGE_RESIDENTIAL", TENANT, facts);
    }

    /** 一条<b>已通过审核</b>的平台话术：56 条种子里 46 条无条件的那种形状 */
    private static QlzgPhraseDO phrase(Long id, String name) {
        QlzgPhraseDO phrase = new QlzgPhraseDO();
        phrase.setId(id);
        phrase.setPhraseName(name);
        phrase.setCategoryCode("REAL_ESTATE_MORTGAGE_RESIDENTIAL");
        phrase.setSectionCode("S03");
        phrase.setContent("正文");
        phrase.setScoreBase(0);
        phrase.setReviewStatus(QlzgPhraseReviewStatusEnum.APPROVED.getStatus());
        phrase.setSource(QlzgPhraseSourceEnum.MANUAL.getSource());
        phrase.setUsageCount(0);
        return phrase;
    }

    private static QlzgPhraseDO withTrigger(QlzgPhraseDO phrase, Object... kv) {
        Map<String, Object> trigger = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            trigger.put((String) kv[i], kv[i + 1]);
        }
        phrase.setTriggerExpr(trigger);
        return phrase;
    }

    private static BigDecimal scoreOf(QlzgPhraseDO phrase, QlzgPhraseContext context) {
        return QlzgPhraseScoring.score(phrase, context, VOCAB).score();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> itemsOf(QlzgPhraseScoring.Scored scored) {
        return (List<Map<String, Object>>) scored.detail().get("items");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> missedOf(QlzgPhraseScoring.Scored scored) {
        return (List<Map<String, Object>>) scored.detail().get("missed");
    }

    // ==================== 🔴 全命中才加分 ====================

    @Nested
    @DisplayName("🔴 触发条件按【全命中】给分，半命中给 0")
    class AllOrNothingTriggerGate {

        @Test
        @DisplayName("半命中一分不加：这是本文件最要紧的一条")
        void halfHitScoresNothing() {
            QlzgPhraseDO phrase = withTrigger(phrase(8L, "划拨土地使用权限制"),
                    "right_type", "划拨", "usage", "住宅");
            // 出让土地的住宅报告：usage 命中、right_type 不命中
            QlzgPhraseScoring.Scored scored =
                    QlzgPhraseScoring.score(phrase, context("right_type", "出让", "usage", "住宅"),
                            VOCAB);

            assertEquals(1, scored.hitKeys(), "原始命中数要如实记着，供 detail.matched 复算");
            assertFalse(scored.triggered());
            assertEquals(bd("0.0000"), scored.score(),
                    "半命中拿到 10 分的话，这条讲划拨的话术会排在一条无条件的通用话术前面");
        }

        @Test
        @DisplayName("全命中：每个条件 +10，两个条件就是 +20")
        void fullHitScoresTenPerCondition() {
            QlzgPhraseDO one = withTrigger(phrase(8L, "划拨"), "right_type", "划拨");
            QlzgPhraseDO two = withTrigger(phrase(9L, "划拨住宅"),
                    "right_type", "划拨", "usage", "住宅");
            QlzgPhraseContext context = context("right_type", "划拨", "usage", "住宅");

            assertEquals(bd("10.0000"), scoreOf(one, context));
            assertEquals(bd("20.0000"), scoreOf(two, context),
                    "越具体的条件排越前——这一层是规格要的，闸不能把它一起砍掉");
        }

        @Test
        @DisplayName("无条件的话术恒为 triggered，拿 0 分而不是负分")
        void unconditionalIsAlwaysTriggered() {
            QlzgPhraseScoring.Scored scored =
                    QlzgPhraseScoring.score(phrase(1L, "委托人及报告使用人-标准"),
                            context("right_type", "划拨"), VOCAB);

            assertTrue(scored.triggered(), "hitKeys(0) >= conditionCount(0)");
            assertEquals(0, scored.hitKeys());
            assertEquals(bd("0.0000"), scored.score());
            assertTrue(scored.reasons().isEmpty(),
                    "无条件的话术没有「因为」可说，because() 会退回「无特别理由」");
            assertEquals("无特别理由", scored.because());
        }

        @Test
        @DisplayName("trigger_expr 为 null 与为空对象是同一件事")
        void nullAndEmptyTriggerAreEquivalent() {
            QlzgPhraseDO nullTrigger = phrase(1L, "a");
            QlzgPhraseDO emptyTrigger = phrase(2L, "b");
            emptyTrigger.setTriggerExpr(Map.of());
            QlzgPhraseContext context = context("right_type", "划拨");

            assertEquals(scoreOf(nullTrigger, context), scoreOf(emptyTrigger, context));
            assertEquals(QlzgPhraseScoring.score(nullTrigger, context, VOCAB).triggered(),
                    QlzgPhraseScoring.score(emptyTrigger, context, VOCAB).triggered());
        }

        @Test
        @DisplayName("🔴 半命中时【不】把命中的那几个键写进「因为：…」")
        void halfHitDoesNotAdvertiseTheKeysItDidMatch() {
            QlzgPhraseDO phrase = withTrigger(phrase(8L, "划拨土地使用权限制"),
                    "right_type", "划拨", "usage", "住宅");
            QlzgPhraseScoring.Scored scored =
                    QlzgPhraseScoring.score(phrase, context("right_type", "出让", "usage", "住宅"),
                            VOCAB);

            // 🔴 那句话是评估师决定点不点的【唯一】依据。写「因为：规划用途=住宅」
            //    而这条话术讲的是划拨，等于给他一个错的点击理由
            assertEquals(List.of("触发条件未全部满足（命中 1/2）"), scored.reasons());
            assertFalse(scored.because().contains("规划用途"), scored.because());
            // 但命中的键仍然要在 detail 里如实记着，供复算与排障
            assertEquals(List.of("usage"), scored.detail().get("matched"));
            assertEquals("因为：触发条件未全部满足（命中 1/2）", scored.because());
        }

        @Test
        @DisplayName("全命中时「因为：…」按品类 schema 的键序说，不按 trigger_expr 的键序")
        void fullHitReasonsFollowSchemaKeyOrder() {
            // 🔴 trigger_expr 是 MySQL json，会按键长升序重排（usage 排在 right_type 前面），
            //    于是同一组条件在不同话术上会显示成不同的顺序，
            //    而评估师会以为它们是两种不同的条件
            QlzgPhraseDO phrase = withTrigger(phrase(8L, "划拨住宅"),
                    "usage", "住宅", "right_type", "划拨");
            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(phrase,
                    context("right_type", "划拨", "usage", "住宅"), VOCAB);

            assertEquals(List.of("权利性质=划拨", "规划用途=住宅"), scored.reasons());
            assertEquals("因为：权利性质=划拨 · 规划用途=住宅", scored.because());
        }
    }

    // ==================== 🔴 决胜键 ====================

    @Nested
    @DisplayName("🔴 具体度决胜键只在全命中时生效")
    class SpecificityTieBreak {

        @Test
        @DisplayName("半命中塌成 -1，压不过一条全命中的无条件话术")
        void halfHitCannotOutrankUnconditionalAtEqualScore() {
            QlzgPhraseDO halfHit = withTrigger(phrase(8L, "划拨住宅"),
                    "right_type", "划拨", "usage", "住宅");
            QlzgPhraseDO unconditional = phrase(1L, "评估对象基本状况-住宅");
            QlzgPhraseContext context = context("right_type", "出让", "usage", "住宅");

            QlzgPhraseScoring.Scored half =
                    QlzgPhraseScoring.score(halfHit, context, VOCAB);
            QlzgPhraseScoring.Scored plain =
                    QlzgPhraseScoring.score(unconditional, context, VOCAB);

            assertEquals(half.score(), plain.score(), "两者都是 0.0000，所以要比决胜键");
            assertEquals(1, half.hitKeys());
            assertEquals(-1, half.specificity(), "没全命中就塌成 -1，不暴露原始命中数");
            assertEquals(0, plain.specificity());

            List<QlzgPhraseScoring.Scored> ranked =
                    new ArrayList<>(List.of(half, plain));
            ranked.sort(QlzgPhraseScoring.order());
            assertEquals(1L, ranked.get(0).phraseId(),
                    "无条件那条必须排前面：半命中那条讲的条件一个都没被满足");
        }

        @Test
        @DisplayName("两条都没触发时并列，顺序落到名字与编号上")
        void bothUntriggeredFallsThroughToNameAndId() {
            // 🔴 名字刻意用 ASCII 开头：中文的 compareTo 比的是 UTF-16 码元，
            //    「甲」(U+7532) > 「乙」(U+4E59)，用它当决胜键的测试等于把断言
            //    绑在一个没人会去核对的编码事实上
            QlzgPhraseDO a = withTrigger(phrase(9L, "A-划拨"), "right_type", "划拨");
            QlzgPhraseDO b = withTrigger(phrase(8L, "B-商业"), "usage", "商业");
            QlzgPhraseContext context = context("right_type", "出让", "usage", "住宅");

            List<QlzgPhraseScoring.Scored> ranked =
                    QlzgPhraseScoring.rank(List.of(a, b), context, VOCAB);
            assertEquals(List.of(9L, 8L), ranked.stream()
                    .map(QlzgPhraseScoring.Scored::phraseId).toList(),
                    "specificity 并列(-1) → 名字典序 A < B，编号这一级用不上"
                            + "（编号会要求 8 在前，与结果相反，所以这一条确实在比名字）");
        }

        @Test
        @DisplayName("名字也一样时按编号升序，顺序是确定的")
        void sameNameFallsThroughToId() {
            QlzgPhraseDO a = phrase(9L, "同名");
            QlzgPhraseDO b = phrase(8L, "同名");

            List<QlzgPhraseScoring.Scored> ranked = QlzgPhraseScoring.rank(
                    List.of(a, b), context(), VOCAB);
            assertEquals(List.of(8L, 9L), ranked.stream()
                    .map(QlzgPhraseScoring.Scored::phraseId).toList());
        }

        @Test
        @DisplayName("全命中且条件多的排前面：20 分压在 10 分上")
        void moreConditionsRankFirst() {
            QlzgPhraseDO one = withTrigger(phrase(1L, "一条"), "right_type", "划拨");
            QlzgPhraseDO two = withTrigger(phrase(2L, "两条"),
                    "right_type", "划拨", "usage", "住宅");
            QlzgPhraseContext context = context("right_type", "划拨", "usage", "住宅");

            assertEquals(List.of(2L, 1L), QlzgPhraseScoring
                    .rank(List.of(one, two), context, VOCAB).stream()
                    .map(QlzgPhraseScoring.Scored::phraseId).toList());
        }

        @Test
        @DisplayName("rank 跳过 null 元素，空清单返回空 List 而不是 null")
        void rankToleratesNullsAndEmpties() {
            assertEquals(List.of(), QlzgPhraseScoring.rank(null, context(), VOCAB));
            assertEquals(List.of(), QlzgPhraseScoring.rank(List.of(), context(), VOCAB));
            assertEquals(1, QlzgPhraseScoring.rank(Arrays.asList(null, phrase(1L, "a"), null),
                    context(), VOCAB).size());
        }
    }

    // ==================== 🔴 ln 先定标再乘 ====================

    @Nested
    @DisplayName("🔴 ln(usage_count+1)×3：先定标到 6 位再乘，不是先乘再定标")
    class LogScaleOrder {

        @Test
        @DisplayName("usage_count=176 是两种次序的分歧点")
        void scaleBeforeMultiply() {
            QlzgPhraseDO phrase = phrase(1L, "用了很多次");
            phrase.setUsageCount(176);

            BigDecimal scored = scoreOf(phrase, context());
            // 先定标：round(ln(177), 6) = 5.176150 → ×3 = 15.528450 → round 4 位 = 15.5285
            assertEquals(bd("15.5285"), scored);

            // 🔴 先乘再定标会得到 15.5284（ln(177)×3 = 15.528449197721487，第 5 位是 4）
            BigDecimal multiplyFirst = BigDecimal
                    .valueOf(StrictMath.log(177.0))
                    .multiply(QlzgPhraseScoring.WEIGHT_USAGE_LOG)
                    .setScale(QlzgPhraseScoring.SCORE_SCALE, RoundingMode.HALF_UP);
            assertNotEquals(multiplyFirst, scored,
                    "这一条只有在两种次序真的分歧时才有意义；换个 usage_count 它就测不出东西了");
        }

        @Test
        @DisplayName("usage_count=37 时两种次序同值，所以那一条不能用 37 来测")
        void thirtySevenDoesNotDiscriminate() {
            QlzgPhraseDO phrase = phrase(1L, "用了 37 次");
            phrase.setUsageCount(37);

            assertEquals(bd("10.9128"), scoreOf(phrase, context()));
            assertEquals(bd("10.9128"), BigDecimal.valueOf(StrictMath.log(38.0))
                    .multiply(QlzgPhraseScoring.WEIGHT_USAGE_LOG)
                    .setScale(QlzgPhraseScoring.SCORE_SCALE, RoundingMode.HALF_UP),
                    "类注释里举的例子是 37 次，而 37 恰好分歧不出来——别把测试写成那个数");
        }

        @Test
        @DisplayName("usage_count=0 时 ln(1)=0，一分不加")
        void zeroUsageAddsNothing() {
            assertEquals(bd("0.0000"), scoreOf(phrase(1L, "新的"), context()));
        }

        @Test
        @DisplayName("🔴 负的 usage_count 按 0 处理，不让 ln 出 NaN")
        void negativeUsageIsClampedToZero() {
            QlzgPhraseDO phrase = phrase(1L, "脏数据");
            phrase.setUsageCount(-5);

            BigDecimal scored = scoreOf(phrase, context());
            assertEquals(bd("0.0000"), scored);
            assertFalse(scored.toString().contains("NaN"));
        }

        @Test
        @DisplayName("usage_count 为 null 按 0 处理")
        void nullUsageIsZero() {
            QlzgPhraseDO phrase = phrase(1L, "脏数据");
            phrase.setUsageCount(null);
            assertEquals(bd("0.0000"), scoreOf(phrase, context()));
        }

        @Test
        @DisplayName("🔴 走的是 StrictMath 不是 Math：两者的差会换掉两条话术的位置")
        void usesStrictMathNotMath() {
            // 断言不了「用了哪个类」（那是源码扫描的活），
            // 但可以钉住 StrictMath 的结果就是被采用的那一个：
            // 对每一个 usage_count，分数都等于 StrictMath 那条算式的结果
            for (int usage : new int[] {0, 1, 5, 37, 176, 456, 1000, 482}) {
                QlzgPhraseDO phrase = phrase(1L, "u" + usage);
                phrase.setUsageCount(usage);
                BigDecimal expected = BigDecimal.valueOf(StrictMath.log(usage + 1.0))
                        .setScale(6, RoundingMode.HALF_UP)
                        .multiply(QlzgPhraseScoring.WEIGHT_USAGE_LOG)
                        .setScale(QlzgPhraseScoring.SCORE_SCALE, RoundingMode.HALF_UP);
                assertEquals(expected, scoreOf(phrase, context()), "usage_count=" + usage);
            }
        }
    }

    // ==================== 六项逐个 ====================

    @Nested
    @DisplayName("六项逐个：score_base 是规格代码块漏掉的那一项")
    class SixTerms {

        @Test
        @DisplayName("🔴 score_base 必须被加进去，否则那一列与 idx_candidate 一起变成死配置")
        void scoreBaseIsAdded() {
            QlzgPhraseDO phrase = phrase(1L, "钉在第一位的");
            phrase.setScoreBase(500);

            assertEquals(bd("500.0000"), scoreOf(phrase, context()),
                    "规格 §11.6.2 的代码块只列了动态项，漏了这一项；漏掉的后果是"
                            + "「机构想把某条话术钉在这一节的第一位」这件事做不到，且不报错");
        }

        @Test
        @DisplayName("score_base 为 null 按 0 处理")
        void nullScoreBaseIsZero() {
            QlzgPhraseDO phrase = phrase(1L, "脏数据");
            phrase.setScoreBase(null);
            assertEquals(bd("0.0000"), scoreOf(phrase, context()));
        }

        @Test
        @DisplayName("本机构自有 +5，别的机构的不加")
        void ownOrgBonus() {
            QlzgPhraseDO own = phrase(1L, "本机构自建");
            own.setOrgId(TENANT);
            QlzgPhraseDO other = phrase(2L, "别的机构自建");
            other.setOrgId(999L);
            QlzgPhraseDO platform = phrase(3L, "平台公共");

            assertEquals(bd("5.0000"), scoreOf(own, context()));
            assertEquals(bd("0.0000"), scoreOf(other, context()),
                    "org_id 非空但不等于当前租户：跨租户读得到已经是 Mapper 的锅了，"
                            + "这里至少不能给它加分");
            assertEquals(bd("0.0000"), scoreOf(platform, context()));
        }

        @Test
        @DisplayName("FROM_AI_EDITED +2，MANUAL 不加")
        void fromAiEditedBonus() {
            QlzgPhraseDO edited = phrase(1L, "改写沉淀");
            edited.setSource(QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource());

            assertEquals(bd("2.0000"), scoreOf(edited, context()));
            assertEquals(bd("0.0000"), scoreOf(phrase(2L, "人工"), context()));
        }

        @Test
        @DisplayName("六项同时到位时逐项相加")
        void allSixTermsTogether() {
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "全都占"),
                    "right_type", "划拨", "usage", "住宅");
            phrase.setScoreBase(100);
            phrase.setOrgId(TENANT);
            phrase.setSource(QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource());
            phrase.setUsageCount(37);

            // 100 + 20（两个条件全命中）+ 10.9128（ln38）+ 5（本机构）+ 2（改写沉淀）+ 0（已审核）
            assertEquals(bd("137.9128"), scoreOf(phrase,
                    context("right_type", "划拨", "usage", "住宅")));
        }

        @Test
        @DisplayName("detail.items 恒为六项，且顺序固定")
        void detailAlwaysHasSixItemsInFixedOrder() {
            QlzgPhraseScoring.Scored scored =
                    QlzgPhraseScoring.score(phrase(1L, "a"), context(), VOCAB);
            List<Map<String, Object>> items = itemsOf(scored);

            assertEquals(6, items.size());
            assertEquals(List.of("score_base", "trigger_hit", "usage", "own_org", "source",
                    "review"), items.stream().map(i -> i.get("item")).toList());
            for (Map<String, Object> item : items) {
                assertEquals(4, item.size(), "每一项都是 {item,label,score,reason}");
                assertTrue(item.get("score") instanceof BigDecimal);
                assertFalse(((String) item.get("reason")).isBlank());
            }
            // 🔴 detail 是 LinkedHashMap 包一层 unmodifiableMap，键序就是插入序
            assertEquals(List.of("items", "triggered", "hit_keys", "condition_count",
                    "matched", "missed", "total"), new ArrayList<>(scored.detail().keySet()));
        }

        @Test
        @DisplayName("六项分数之和等于总分——detail 要能被机器复算")
        void itemScoresSumToTotal() {
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "全都占"),
                    "right_type", "划拨");
            phrase.setScoreBase(30);
            phrase.setOrgId(TENANT);
            phrase.setSource(QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource());
            phrase.setUsageCount(4);

            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(phrase,
                    context("right_type", "划拨"), VOCAB);
            BigDecimal sum = itemsOf(scored).stream()
                    .map(i -> (BigDecimal) i.get("score"))
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(QlzgPhraseScoring.SCORE_SCALE, RoundingMode.HALF_UP);

            assertEquals(scored.score(), sum);
            assertEquals(scored.score(), scored.detail().get("total"));
        }
    }

    // ==================== 🔴 -1000 是网不是闸 ====================

    @Nested
    @DisplayName("🔴 未审核 −1000 沉底")
    class NotApprovedSink {

        @Test
        @DisplayName("DRAFT 与 REJECTED 都沉底")
        void draftAndRejectedBothSink() {
            QlzgPhraseDO draft = phrase(1L, "草稿");
            draft.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
            QlzgPhraseDO rejected = phrase(2L, "驳回");
            rejected.setReviewStatus(QlzgPhraseReviewStatusEnum.REJECTED.getStatus());

            assertEquals(bd("-1000.0000"), scoreOf(draft, context()));
            assertEquals(bd("-1000.0000"), scoreOf(rejected, context()));
        }

        @Test
        @DisplayName("review_status 为 null 也沉底")
        void nullReviewStatusSinks() {
            QlzgPhraseDO phrase = phrase(1L, "脏数据");
            phrase.setReviewStatus(null);
            assertEquals(bd("-1000.0000"), scoreOf(phrase, context()));
        }

        @Test
        @DisplayName("沉底的那条排在最后，但它【仍然在返回的清单里】")
        void sunkPhraseIsLastButStillPresent() {
            QlzgPhraseDO approved = phrase(1L, "已过审");
            QlzgPhraseDO draft = phrase(2L, "没过审");
            draft.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());

            List<QlzgPhraseScoring.Scored> ranked = QlzgPhraseScoring.rank(
                    List.of(draft, approved), context(), VOCAB);

            // 🔴 −1000 是【网】不是【闸】：闸在 SQL（selectCandidateList 只取 APPROVED）。
            //    规格原话「沉底、不是过滤掉，让管理员看得见积压」管的是话术库管理页 ——
            //    所以这里断言的是「还在清单里、但排最后」，不是「不在清单里」
            assertEquals(2, ranked.size());
            assertEquals(1L, ranked.get(0).phraseId());
            assertEquals(2L, ranked.get(1).phraseId());
            assertEquals(List.of("未通过审核（沉底）"), ranked.get(1).reasons());
        }

        @Test
        @DisplayName("🔴 一个够大的 score_base 能把 −1000 顶回去——这正是「网」不能当「闸」用的原因")
        void scoreBaseCanOutweighTheSink() {
            QlzgPhraseDO approved = phrase(1L, "已过审");
            QlzgPhraseDO draft = phrase(2L, "没过审");
            draft.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
            // 🔴 score_base 是「打分公式里唯一由人给的一项」，机构管理员在话术库页面上就能改，
            //    而它【没有上限】（列是裸 int、SaveReqVO 上也没有 @Max）
            draft.setScoreBase(9999);

            List<QlzgPhraseScoring.Scored> ranked = QlzgPhraseScoring.rank(
                    List.of(approved, draft), context(), VOCAB);

            assertEquals(2L, ranked.get(0).phraseId());
            assertEquals(bd("8999.0000"), ranked.get(0).score(),
                    "9999 − 1000 = 8999，压在 0 上面 —— 所以 −1000 只保证「排最后」"
                            + "在没人动 score_base 时成立，连这一条都不是绝对的");
            // 🔴 由此推出「两道都要在」：把 SQL 的 review_status='APPROVED' 撤掉只留 −1000，
            //    得到的是「可见且排最后」，不是「不可见」。
            //    ⚠️ 但这一条【不是】一个能插进去的洞：QlzgPhraseServiceImpl#renderForReport
            //    在插入那一刻又复核了一次 APPROVED（PHRASE_NOT_APPROVED），
            //    所以未审核的话术排到管理页第一位也进不了报告正文。
            //    打分器这一层的责任只是「别把未审核的排到已过审的前面」，它做不到绝对
        }

        @Test
        @DisplayName("沉底那条的 detail 里写清了「它不会进候选列表」")
        void sinkReasonSaysItWillNotReachTheCandidateList() {
            QlzgPhraseDO draft = phrase(1L, "草稿");
            draft.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(draft, context(), VOCAB);

            String reason = (String) itemsOf(scored).get(5).get("reason");
            assertTrue(reason.contains("不会进候选列表"), reason);
            assertTrue(reason.contains("话术库管理页"), reason);
        }
    }

    // ==================== 值比对 ====================

    @Nested
    @DisplayName("🔴 触发条件的值按【值】比，不按字符串比")
    class ValueEquals {

        @Test
        @DisplayName("Integer / Double / String 三种表示法指的是同一个事实")
        void numericValuesCompareByValue() {
            QlzgPhraseContext context = context("built_year", "1998");

            assertTrue(matches(withTrigger(phrase(1L, "a"), "built_year", 1998), context),
                    "Jackson 把 json 里的 1998 读成 Integer");
            assertTrue(matches(withTrigger(phrase(2L, "b"), "built_year", 1998.0), context),
                    "读成 Double 也要命中");
            assertTrue(matches(withTrigger(phrase(3L, "c"), "built_year", "1998"), context));
            // 🔴 按字符串比的话前两条恒不命中且不报错——本列最危险的失败模式
            assertFalse(matches(withTrigger(phrase(4L, "d"), "built_year", 1999), context));
        }

        @Test
        @DisplayName("尾空格算相等（normalize 会 trim），而多一个字不算")
        void trailingSpaceEqualsButExtraTextDoesNot() {
            QlzgPhraseContext context = context("right_type", "划拨");

            assertTrue(matches(withTrigger(phrase(1L, "a"), "right_type", "划拨 "), context));
            assertFalse(matches(withTrigger(phrase(2L, "b"), "right_type", "划拨土地"), context),
                    "放过这一条的话，「权利性质=划拨」这条话术会出现在一份"
                            + "权利性质填着别的什么的报告里，而那是一段进法定报告正文的文字");
        }

        @Test
        @DisplayName("条件里写了 null 值：按不命中处理，并如实报出来")
        void nullExpectedValueNeverMatches() {
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "手工改过的"), "right_type", null);
            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(phrase,
                    context("right_type", "划拨"), VOCAB);

            assertFalse(scored.triggered());
            assertEquals(bd("0.0000"), scored.score());
            assertEquals(1, missedOf(scored).size());
        }

        @Test
        @DisplayName("标的没填这个键时不命中，且 missed 里说的是「没填」不是「是 null」")
        void missingFactIsReportedAsNotFilled() {
            QlzgPhraseDO phrase = withTrigger(phrase(8L, "划拨土地使用权限制"),
                    "right_type", "划拨");
            QlzgPhraseScoring.Scored scored =
                    QlzgPhraseScoring.score(phrase, context(), VOCAB);

            List<Map<String, Object>> missed = missedOf(scored);
            assertEquals(1, missed.size());
            assertEquals("right_type", missed.get(0).get("key"));
            assertEquals("权利性质", missed.get(0).get("label"));
            assertEquals("划拨", missed.get(0).get("expected"));
            assertEquals(null, missed.get(0).get("actual"));
            assertEquals("当前标的没填「权利性质」，所以这条话术没排上来",
                    missed.get(0).get("reason"));
        }

        @Test
        @DisplayName("填了但不一样时 missed 里把两个值都印出来")
        void differingFactPrintsBothValues() {
            QlzgPhraseDO phrase = withTrigger(phrase(8L, "划拨"), "right_type", "划拨");
            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(phrase,
                    context("right_type", "出让"), VOCAB);

            assertEquals("当前标的的「权利性质」是「出让」，而这条话术要求「划拨」",
                    missedOf(scored).get(0).get("reason"));
        }

        @Test
        @DisplayName("ENUM 型键比的是码不是显示名：area_type 要写 USABLE 不能写「套内建筑面积」")
        void enumKeysCompareByCodeNotLabel() {
            QlzgPhraseContext context = context("area_type", "USABLE");

            assertTrue(matches(withTrigger(phrase(1L, "a"), "area_type", "USABLE"), context));
            assertFalse(matches(withTrigger(phrase(2L, "b"), "area_type", "套内建筑面积"), context),
                    "写错的表现是恒不命中且不报错，所以 missed 那一句必须把两个值都印出来");
        }

        private boolean matches(QlzgPhraseDO phrase, QlzgPhraseContext context) {
            return QlzgPhraseScoring.score(phrase, context, VOCAB).triggered();
        }
    }

    // ==================== 词表与键序 ====================

    @Nested
    @DisplayName("词表：中文名与键序都来自品类 schema，不来自 trigger_expr")
    class VocabularyKeyOrder {

        @Test
        @DisplayName("查不到中文名的键退回用键本身，不显示成空白")
        void unknownKeyFallsBackToItself() {
            assertEquals("some_key", VOCAB.labelOf("some_key"));
            assertEquals("some_key", new QlzgPhraseScoring.Vocabulary(List.of(),
                    Map.of("some_key", "  ")).labelOf("some_key"),
                    "空白名字等同于没有名字");
            assertEquals(QlzgPhraseScoring.Vocabulary.empty().labelOf("k"), "k");
        }

        @Test
        @DisplayName("🔴 schema 里没有的孤儿键排在最后并按字典序，仍然出现在解释里")
        void orphanKeysGoLast() {
            // 一条老话术可能在品类改过 schema 之后留下一个孤儿键。
            // 那种键仍然要出现在解释里 —— 它恒不命中，
            // 而「恒不命中」这件事本身就是评估师最需要看见的信息
            List<String> ordered = VOCAB.ordered(new LinkedHashSet<>(
                    List.of("zz_orphan", "usage", "aa_orphan", "right_type")));

            assertEquals(List.of("right_type", "usage", "aa_orphan", "zz_orphan"), ordered);
        }

        @Test
        @DisplayName("孤儿键确实恒不命中，且被如实说出来")
        void orphanKeyNeverMatchesAndIsReported() {
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "schema 改过之后留下的"),
                    "old_key", "旧值");
            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(phrase,
                    context("old_key", "旧值"), VOCAB);

            // 🔴 事实袋里【有】这个键、值也相等，所以它是命中的 ——
            //    孤儿键「恒不命中」说的是写路径拦不住它、而标的属性投影里通常没有它，
            //    不是打分器会硬判它不命中。这一条钉的是打分器不自己造第二套判据
            assertTrue(scored.triggered());
            assertEquals("old_key=旧值", scored.reasons().get(0),
                    "词表里没有 old_key 的中文名，就原样用键名，不显示成空白");
        }

        @Test
        @DisplayName("Vocabulary 传 null 与传空词表都不炸")
        void nullVocabularyIsTolerated() {
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "a"), "right_type", "划拨");
            QlzgPhraseContext context = context("right_type", "划拨");

            assertEquals(bd("10.0000"),
                    QlzgPhraseScoring.score(phrase, context, null).score());
            assertEquals("right_type=划拨",
                    QlzgPhraseScoring.score(phrase, context, null).reasons().get(0));
        }

        @Test
        @DisplayName("context 传 null 视作空事实袋")
        void nullContextIsTolerated() {
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "a"), "right_type", "划拨");
            QlzgPhraseScoring.Scored scored = QlzgPhraseScoring.score(phrase, null, VOCAB);

            assertFalse(scored.triggered());
            assertEquals(bd("0.0000"), scored.score());
        }
    }

    // ==================== 🔴 确定性 ====================

    @Nested
    @DisplayName("🔴 D5「同输入两次跑结果一致」是被证明的，不是被声称的")
    class Determinism {

        @Test
        @DisplayName("同一份入参喂两遍，detail 的序列化文本逐字节相同")
        void sameInputTwiceYieldsIdenticalDetail() {
            QlzgPhraseDO phrase = withTrigger(phrase(8L, "划拨土地使用权限制"),
                    "right_type", "划拨", "usage", "住宅");
            phrase.setScoreBase(30);
            phrase.setOrgId(TENANT);
            phrase.setUsageCount(37);
            phrase.setSource(QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource());
            QlzgPhraseContext context = context("right_type", "划拨", "usage", "商业");

            String first = JsonUtils.toJsonString(
                    QlzgPhraseScoring.score(phrase, context, VOCAB).detail());
            String second = JsonUtils.toJsonString(
                    QlzgPhraseScoring.score(phrase, context, VOCAB).detail());

            assertEquals(first, second);
            assertTrue(first.contains("missed"), first);
        }

        @Test
        @DisplayName("🔴 打分器是纯函数：把入参的 Map 在两次 score 之间改掉，第一次的结果不跟着变")
        void scoreDoesNotAliasItsInputs() {
            Map<String, String> facts = new LinkedHashMap<>();
            facts.put("right_type", "划拨");
            QlzgPhraseContext context = QlzgPhraseContext.of(
                    "REAL_ESTATE_MORTGAGE_RESIDENTIAL", TENANT, facts);
            QlzgPhraseDO phrase = withTrigger(phrase(1L, "a"), "right_type", "划拨");

            BigDecimal before = scoreOf(phrase, context);
            // 🔴 QlzgPhraseContext 的紧凑构造器复制了一份成不可变视图。
            //    不复制的话，打分器读到的事实取决于「调用方什么时候把袋子递过来」，
            //    而这是最难查的一类缺陷（复现要卡住时序）
            facts.put("right_type", "出让");
            BigDecimal after = scoreOf(phrase, context);

            assertEquals(bd("10.0000"), before);
            assertEquals(bd("10.0000"), after);
        }

        @Test
        @DisplayName("清单的输入顺序不影响排序结果")
        void inputOrderDoesNotAffectRanking() {
            QlzgPhraseDO a = withTrigger(phrase(1L, "甲"), "right_type", "划拨");
            QlzgPhraseDO b = phrase(2L, "乙");
            b.setScoreBase(100);
            QlzgPhraseContext context = context("right_type", "划拨");

            List<Long> forward = QlzgPhraseScoring.rank(List.of(a, b), context, VOCAB)
                    .stream().map(QlzgPhraseScoring.Scored::phraseId).toList();
            List<Long> backward = QlzgPhraseScoring.rank(List.of(b, a), context, VOCAB)
                    .stream().map(QlzgPhraseScoring.Scored::phraseId).toList();

            assertEquals(List.of(2L, 1L), forward);
            assertEquals(forward, backward);
        }

        @Test
        @DisplayName("🔴 分数是 BigDecimal，不是 double")
        void scoreIsBigDecimal() {
            QlzgPhraseDO phrase = phrase(1L, "a");
            phrase.setUsageCount(176);
            Object score = QlzgPhraseScoring.score(phrase, context(), VOCAB).score();

            assertTrue(score instanceof BigDecimal);
            assertEquals(QlzgPhraseScoring.SCORE_SCALE, ((BigDecimal) score).scale(),
                    "定标到 4 位之后前端【不得】再做浮点运算或 toFixed");
        }
    }

    // ==================== 🔴 界面文案纪律 ====================

    @Nested
    @DisplayName("🔴 reasons 与 detail 里的每一句话都是界面文案")
    class ReasonTextDiscipline {

        @Test
        @DisplayName("🔴 任何一句解释里都不出现表情符号与 markdown 记号")
        void noEmojiOrMarkdownAnywhere() {
            List<QlzgPhraseDO> phrases = new ArrayList<>();
            QlzgPhraseDO plain = phrase(1L, "无条件已过审");
            phrases.add(plain);
            QlzgPhraseDO full = withTrigger(phrase(2L, "全命中"),
                    "right_type", "划拨", "usage", "住宅");
            full.setOrgId(TENANT);
            full.setUsageCount(37);
            full.setSource(QlzgPhraseSourceEnum.FROM_AI_EDITED.getSource());
            phrases.add(full);
            QlzgPhraseDO half = withTrigger(phrase(3L, "半命中"), "right_type", "划拨",
                    "area_type", "NET");
            phrases.add(half);
            QlzgPhraseDO draft = phrase(4L, "没过审");
            draft.setReviewStatus(QlzgPhraseReviewStatusEnum.DRAFT.getStatus());
            phrases.add(draft);
            QlzgPhraseDO orphan = withTrigger(phrase(5L, "孤儿键"), "no_such_key", "值");
            phrases.add(orphan);

            for (QlzgPhraseContext context : List.of(
                    context("right_type", "划拨", "usage", "住宅", "area_type", "USABLE"),
                    context(),
                    context("right_type", "出让"))) {
                for (QlzgPhraseScoring.Scored scored
                        : QlzgPhraseScoring.rank(phrases, context, VOCAB)) {
                    assertPlain(scored.because());
                    for (String reason : scored.reasons()) {
                        assertPlain(reason);
                    }
                    for (Map<String, Object> item : itemsOf(scored)) {
                        assertPlain((String) item.get("label"));
                        assertPlain((String) item.get("reason"));
                    }
                    for (Map<String, Object> row : missedOf(scored)) {
                        assertPlain((String) row.get("label"));
                        assertPlain((String) row.get("reason"));
                    }
                }
            }
        }

        /**
         * 🔴 与前端仓 {@code renderedMarkdownBan.spec.ts} 的 {@code BANNED} 同一个判据
         *
         * <p>那条守卫扫的是 vue3 源码里的字面量，<b>扫不到后端返回的字符串</b>。
         * 而这两份是要显示在报告作业台右栏每一条候选下面的（§11.6.2 实现纪律②），
         * 前端按纯文本渲染 —— 写进去就是用户看得见的一串乱码方块与两个星号。
         * 注释里的 🔴 不受此限（注释不渲染）。
         */
        private void assertPlain(String text) {
            assertFalse(text == null || text.isBlank(), "解释文本不能是空的");
            assertFalse(text.contains("🔴"), text);
            assertFalse(text.contains("⚠"), text);
            assertFalse(text.contains("**"), text);
        }
    }

    // ==================== QlzgPhraseContext 的归一口径 ====================

    @Nested
    @DisplayName("事实袋：归一口径只在一处定")
    class ContextNormalize {

        @Test
        @DisplayName("LocalDate 归一成 yyyy-MM-dd，不补 T00:00")
        void localDateNormalizesToIsoDate() {
            assertEquals("2026-03-16", QlzgPhraseContext.normalize(
                    java.time.LocalDate.of(2026, 3, 16)));
            assertEquals("2026-03-16", QlzgPhraseContext.normalize(
                    java.time.LocalDateTime.of(2026, 3, 16, 9, 30)),
                    "补成 2026-03-16T00:00 的话就没有人会那么写触发条件了");
        }

        @Test
        @DisplayName("🔴 结构化值归一成 null，不 toString 成 {a=1}")
        void structuredValueNormalizesToNull() {
            assertNullNormalize(Map.of("a", 1));
            assertNullNormalize(List.of("a"));
            assertNullNormalize(new Object());
        }

        @Test
        @DisplayName("空白字符串归一成 null")
        void blankStringNormalizesToNull() {
            assertNullNormalize("   ");
            assertEquals("划拨", QlzgPhraseContext.normalize("  划拨 "));
        }

        @Test
        @DisplayName("🔴 put 跳过 null 与空白：袋子里不出现「键存在但没有值」")
        void putSkipsBlankValues() {
            Map<String, String> sink = new LinkedHashMap<>();
            QlzgPhraseContext.put(sink, "a", "1");
            QlzgPhraseContext.put(sink, "b", null);
            QlzgPhraseContext.put(sink, "c", "  ");
            QlzgPhraseContext.put(sink, null, "x");
            QlzgPhraseContext.put(sink, "  ", "x");
            QlzgPhraseContext.put(null, "a", "1");

            assertEquals(Map.of("a", "1"), sink,
                    "facts 会被前端回显，出现一个 key→null 会让评估师以为平台读到了标的属性");
        }

        @Test
        @DisplayName("🔴 put 是 putIfAbsent：先灌进来的赢，后来的不覆盖")
        void putDoesNotOverwrite() {
            Map<String, String> sink = new LinkedHashMap<>();
            QlzgPhraseContext.put(sink, "building_area", "1200");
            QlzgPhraseContext.put(sink, "building_area", "9999");

            assertEquals("1200", sink.get("building_area"),
                    "五个来源（标的属性 / 项目属性 / 测算结果 / 缺件 / 参数快照）会灌同一个键，"
                            + "覆盖的话取值就取决于装配顺序");
        }

        @Test
        @DisplayName("fact 对 null 键返回 null，不抛 NPE")
        void factToleratesNullKey() {
            assertEquals(null, context("a", "1").fact(null));
            assertEquals(null, context("a", "1").fact("b"));
            assertEquals("1", context("a", "1").fact("a"));
        }

        @Test
        @DisplayName("facts 传 null 得到空 Map 而不是 null")
        void nullFactsBecomesEmptyMap() {
            QlzgPhraseContext context = QlzgPhraseContext.of("C", 1L, null);
            assertEquals(Map.of(), context.facts());
            assertEquals(Map.of(), QlzgPhraseContext.empty("C", 1L).facts());
        }

        private void assertNullNormalize(Object value) {
            assertEquals(null, QlzgPhraseContext.normalize(value),
                    "一个结构化值不可能与一个字面量相等，toString 成 {a=1} 只是"
                            + "制造一个永远不命中、却看起来配好了的条件");
        }
    }

    private static BigDecimal bd(String text) {
        return new BigDecimal(text);
    }

}
