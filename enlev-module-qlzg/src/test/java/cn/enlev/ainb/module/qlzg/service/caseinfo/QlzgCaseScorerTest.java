package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseRecallLayer;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCaseScoreWeights;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgCaseScorer} 与 {@link QlzgCaseRecallFacts} 的单元测试 —— §11.2.4 确定性打分
 *
 * <h3>🔴 本测试文件里最要紧的一条是「纬度差 1 度 = 111,195 米」</h3>
 * 见 {@link Haversine#oneDegreeOfLatitudeIs111195Meters()}。
 * 球面距离的圆心角是 {@code 2·asin(√a)}，写成 {@code 2·asin(a)} 少了一个开方 ——
 * 而它<b>不报错、不返回 NaN、名次也完全正常</b>：所有距离同时缩小约 114 倍，
 * 于是每一条案例都落进「≤ 1 km +15」，每条同样多拿 15 分，排序一模一样。
 * 唯一的线索是召回卡片上那句「相距 970 米」，而两个跨区的小区本来就不止 970 米 ——
 * 但没人会去核对那个数。这个 bug 在本仓真实存在过一版，是靠重读代码发现的，
 * 不是靠测试。所以现在用一条硬事实把它钉住。
 *
 * <h3>🔴 档位边界一律用「刚好压线」的值，不用「明显在档内」的值</h3>
 * 「面积差刚好 30%」与「面积差 29%」在测试里长得差不多，
 * 而前者能抓住 {@code numberValue()} 走 {@code doubleValue()} 的回归
 * （{@code 0.30} 的 double 形式是 {@code 0.29999999999999998889776975374843…}，
 * 一个刚好差 30% 的案例会因此掉到下一档、少拿 3 分），后者抓不住。
 * 同理「相差刚好 90 天」「刚好 180 天」「刚好 365 天」。
 *
 * <h3>🔴 D5「同输入两次跑结果一致」是被<b>证明</b>的，不是被声称的</h3>
 * {@link Determinism} 里那几条把同一份入参喂两遍，断言两份 {@code score_detail}
 * 的<b>序列化文本逐字节相同</b>。这只有在打分器是纯函数时才可能成立 ——
 * 它不读库、不读时钟（基准日是入参）、不用 {@code HashMap}、不用 {@code double} 累加。
 * 任何人往打分器里加一次 {@code LocalDate.now()} 或一个 {@code HashMap}，
 * 这几条会红，而红的原因是<b>可解释</b>的。
 *
 * <h3>🔴 时点差的天数只算一次，打分档与 R32 预选警示共用它</h3>
 * {@link DealDateDiffDays} 钉的是 {@code dealDateDiffDays} 这<b>一份</b>算术同时喂两个消费者：
 * 打分表的 DATE_DIFF 项，与召回面板挂在每条候选上的 R32 警示
 * （{@code QlzgCaseRecallServiceImpl}）。两者分家的表现不是报错，是同一个界面上一边说
 * 「相差 400 天、超过阈值 365」、一边在得分明细里印出另一个天数 —— 而评估师只会相信其中一个。
 *
 * <h3>⚠️ 刻意不测的东西</h3>
 * 不测「配置不合法时打分器怎么办」的每一种形状：那是
 * {@code QlzgCategoryServiceImpl} 的解析校验的职责（{@code CATEGORY_SCHEMA_INVALID}），
 * 打分器只对「已经通过校验的配置」负责。这里只测两条<b>兜底</b>
 * （缺 {@code field} / 缺 {@code tiers}），因为它们的失败模式是抛异常而不是记 SKIP，
 * 而一次抛异常会让整个召回面板打不开 —— 一条历史脏配置不该有这个权力。
 *
 * @author 走进新时代
 */
public class QlzgCaseScorerTest {

    /** 评估基准日。🔴 固定的，不取今天：D5 的「同输入」必须包含时间 */
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 6, 30);

    // ==================== 球面距离 ====================

    @Nested
    @DisplayName("🔴 球面距离：公式里那个 sqrt 不能省")
    class Haversine {

        @Test
        @DisplayName("🔴🔴 纬度差 1 度 = 111,195 米（这条钉住 2·asin(√a)，不是 2·asin(a)）")
        void oneDegreeOfLatitudeIs111195Meters() {
            QlzgCaseRecallFacts.GeoPoint from = point("120.0", "30.0");
            QlzgCaseRecallFacts.GeoPoint to = point("120.0", "31.0");

            long meters = from.distanceMeters(to);

            // 🔴 手算：圆心角 = 1° = π/180 = 0.017453292519943295 rad，
            //    × 6_371_000 m = 111194.93 m → 四舍五入 111195。
            //    少写那个 sqrt 会得到 970 m（差约 114 倍），
            //    于是任何一条案例都落进「≤ 1 km +15」这一档。
            assertEquals(111_195L, meters,
                    "纬度差 1 度必须是 111195 米。若得到 ~970，说明 2·asin(√a) 被写成了 2·asin(a)");
        }

        @Test
        @DisplayName("纬度差 1 度在任何纬度上都是同一个距离（haversine 的 Δφ 项与纬度无关）")
        void oneDegreeOfLatitudeIsTheSameEverywhere() {
            assertEquals(111_195L, point("120.0", "30.0").distanceMeters(point("120.0", "31.0")));
            assertEquals(111_195L, point("120.0", "-30.0").distanceMeters(point("120.0", "-29.0")));
            assertEquals(111_195L, point("0.0", "0.0").distanceMeters(point("0.0", "1.0")));
        }

        @Test
        @DisplayName("赤道上经度差 1 度也是 111,195 米；到纬度 60° 收缩成约一半（cos 60° = 0.5）")
        void longitudeDegreesShrinkWithLatitude() {
            assertEquals(111_195L, point("0.0", "0.0").distanceMeters(point("1.0", "0.0")),
                    "赤道上的 1 度经度与 1 度纬度等长");

            long atSixty = point("0.0", "60.0").distanceMeters(point("1.0", "60.0"));
            // 🔴 手算 55597.6，落在 [55590, 55605] 就够 —— 刻意不给精确值：
            //    它离 .5 的四舍五入刀锋只有 0.4 米，写死会让「地球半径改一位」这种
            //    无害改动把测试打红，而真正的回归（少个 sqrt → 485 米）照样抓得住
            assertTrue(atSixty >= 55_590L && atSixty <= 55_605L,
                    "纬度 60° 上 1 度经度应约 55598 米，实际 " + atSixty);
        }

        @Test
        @DisplayName("同一个点到自己的距离是 0，不是 NaN 也不是负数")
        void distanceToItselfIsZero() {
            assertEquals(0L, point("120.09", "30.25").distanceMeters(point("120.09", "30.25")));
        }

        @Test
        @DisplayName("距离是对称的：A→B 与 B→A 必须一模一样（否则名次取决于案例的排列顺序）")
        void distanceIsSymmetric() {
            QlzgCaseRecallFacts.GeoPoint a = point("120.09", "30.25");
            QlzgCaseRecallFacts.GeoPoint b = point("121.47", "31.23");
            assertEquals(a.distanceMeters(b), b.distanceMeters(a));
        }

        @Test
        @DisplayName("🔴 对跖点不产生 NaN：haversine 被夹到 [0,1]，否则 asin 返回 NaN、所有比较为假、这一档恒不命中")
        void antipodalPointsDoNotProduceNaN() {
            long meters = point("0.0", "0.0").distanceMeters(point("180.0", "0.0"));

            // 🔴 半周长 = π × 6_371_000 = 20015086.79 → 20015087
            assertEquals(20_015_087L, meters);
            assertTrue(meters > 0, "NaN 与任何数比较都为假，所以「大于 0」这条断言本身就是在验 NaN");
        }

        @Test
        @DisplayName("🔴 另一侧为空时返回 Long.MAX_VALUE，不是 -1：-1 会命中「≤1000 米 +15」，把「算不出」变成「离得最近」")
        void nullOtherIsFailSafeNotFailOpen() {
            long meters = point("120.0", "30.0").distanceMeters(null);

            assertEquals(Long.MAX_VALUE, meters);
            // 🔴 这一条是那个 fail-safe 的**判据**：它必须落不进任何一档
            assertFalse(BigDecimal.valueOf(meters).compareTo(BigDecimal.valueOf(1000)) <= 0);
            assertFalse(BigDecimal.valueOf(meters).compareTo(BigDecimal.valueOf(3000)) <= 0);
            assertTrue(BigDecimal.valueOf(-1).compareTo(BigDecimal.valueOf(1000)) <= 0,
                    "对照：-1 确实会命中 ≤1000 那一档，所以不能返回 -1");
        }

        @Test
        @DisplayName("超出合法范围的经纬度整个键缺席，绝不回落成 (0,0)——那在几内亚湾，会让距离档恒 0 并打出一句荒唐的米数")
        void outOfRangeCoordinatesAreDroppedNotClamped() {
            assertNull(QlzgCaseRecallFacts.geoOf(Map.of("lng", 181, "lat", 30)), "经度超 180");
            assertNull(QlzgCaseRecallFacts.geoOf(Map.of("lng", 120, "lat", 91)), "纬度超 90");
            assertNull(QlzgCaseRecallFacts.geoOf(Map.of("lng", 120)), "缺 lat");
            assertNull(QlzgCaseRecallFacts.geoOf(Map.of("lat", 30)), "缺 lng");
            assertNull(QlzgCaseRecallFacts.geoOf(Map.of("longitude", 120, "latitude", 30)),
                    "🔴 只认 lng / lat 两个键名，别的写法一律不认");
            assertNull(QlzgCaseRecallFacts.geoOf("120.0,30.0"), "不是 Map 就不认");
            assertNull(QlzgCaseRecallFacts.geoOf(null));
            assertNotNull(QlzgCaseRecallFacts.geoOf(Map.of("lng", 120, "lat", 30, "extra", "丢掉")));
        }

        private QlzgCaseRecallFacts.GeoPoint point(String lng, String lat) {
            return new QlzgCaseRecallFacts.GeoPoint(new BigDecimal(lng), new BigDecimal(lat));
        }
    }

    // ==================== 楼层段 ====================

    @Nested
    @DisplayName("🔴 楼层段：纯整数运算，不做除法")
    class FloorBand {

        @Test
        @DisplayName("三分法的两个刀锋都压在整数上：3×所在层 ≤ 总层数 为低，≤ 2×总层数 为中，其余为高")
        void theTwoCutsAreExactIntegerComparisons() {
            // 18 层：低 = 1–6（3×6=18 ≤ 18）、中 = 7–12（3×12=36 ≤ 36）、高 = 13–18
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW, QlzgCaseRecallFacts.floorBand(1, 18));
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW, QlzgCaseRecallFacts.floorBand(6, 18), "刀锋：3×6 = 18 = 总层数");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_MID, QlzgCaseRecallFacts.floorBand(7, 18));
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_MID, QlzgCaseRecallFacts.floorBand(12, 18), "刀锋：3×12 = 36 = 2×18");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_HIGH, QlzgCaseRecallFacts.floorBand(13, 18));
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_HIGH, QlzgCaseRecallFacts.floorBand(18, 18));

            // 6 层：低 = 1–2、中 = 3–4、高 = 5–6
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW, QlzgCaseRecallFacts.floorBand(2, 6), "刀锋：3×2 = 6 = 总层数");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_MID, QlzgCaseRecallFacts.floorBand(3, 6));
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_MID, QlzgCaseRecallFacts.floorBand(4, 6), "刀锋：3×4 = 12 = 2×6");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_HIGH, QlzgCaseRecallFacts.floorBand(5, 6));
        }

        @Test
        @DisplayName("🔴 同一个「第 3 层」在 6 层楼里是中、在 18 层楼里是低——所以段是相对量，不能按绝对层数判")
        void theSameFloorNumberLandsInDifferentBands() {
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_MID, QlzgCaseRecallFacts.floorBand(3, 6));
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW, QlzgCaseRecallFacts.floorBand(3, 18));
            assertNotEquals(QlzgCaseRecallFacts.floorBand(3, 6), QlzgCaseRecallFacts.floorBand(3, 18));
        }

        @Test
        @DisplayName("推不出就返回 null：任一为空、总层数非正、所在层非正、所在层超过总层数")
        void unresolvableInputsReturnNull() {
            assertNull(QlzgCaseRecallFacts.floorBand(null, 18));
            assertNull(QlzgCaseRecallFacts.floorBand(6, null));
            assertNull(QlzgCaseRecallFacts.floorBand(6, 0), "总层数 0 会让除法炸，整数运算这里显式拦");
            assertNull(QlzgCaseRecallFacts.floorBand(6, -18));
            assertNull(QlzgCaseRecallFacts.floorBand(0, 18), "没有第 0 层");
            assertNull(QlzgCaseRecallFacts.floorBand(-6, 18), "地下室不是楼层段这件事能表达的");
            assertNull(QlzgCaseRecallFacts.floorBand(19, 18), "所在层超过总层数是脏数据，不是「高层」");
        }

        @Test
        @DisplayName("🔴 floor_info 只认「层/总层」：「中楼层」一律不解析——那个词在 6 层楼与 33 层楼里指的不是同一件事")
        void onlyTheSlashFormIsParsed() {
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW, QlzgCaseRecallFacts.parseFloorBand("6/18"));
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW, QlzgCaseRecallFacts.parseFloorBand("  6 / 18  "),
                    "允许两侧与斜杠周围有空白");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_HIGH, QlzgCaseRecallFacts.parseFloorBand("15/18"));

            // 🔴 以下一律 null。窄解析的代价是这一项常常 SKIP（少拿 5 分），
            //    宽解析的代价是给一条**不可比**的案例白送 5 分 —— 后者更坏
            assertNull(QlzgCaseRecallFacts.parseFloorBand("中楼层"));
            assertNull(QlzgCaseRecallFacts.parseFloorBand("中楼层/共18层"));
            assertNull(QlzgCaseRecallFacts.parseFloorBand("6层（总18层）"));
            assertNull(QlzgCaseRecallFacts.parseFloorBand("跃层"));
            assertNull(QlzgCaseRecallFacts.parseFloorBand("18/6"), "所在层超过总层数");
            assertNull(QlzgCaseRecallFacts.parseFloorBand("6/18/24"));
            assertNull(QlzgCaseRecallFacts.parseFloorBand("1234/18"), "所在层最多三位数");
            assertNull(QlzgCaseRecallFacts.parseFloorBand(""));
            assertNull(QlzgCaseRecallFacts.parseFloorBand("   "));
            assertNull(QlzgCaseRecallFacts.parseFloorBand(null));
        }

        @Test
        @DisplayName("标的侧从 attrs 的 floor_no + total_floor 推，案例侧从 floor_info 原文推——同一个事实键，两种来源")
        void theTwoSidesDeriveTheSameFactKeyFromDifferentShapes() {
            Map<String, Object> attrs = new HashMap<>();
            attrs.put("floor_no", 6);
            attrs.put("total_floor", 18);
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW,
                    QlzgCaseRecallFacts.ofSubject(attrs).text(QlzgCaseRecallFacts.FLOOR_BAND));

            QlzgCaseDO row = new QlzgCaseDO();
            row.setFloorInfo("6/18");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW,
                    QlzgCaseRecallFacts.ofCase(row).text(QlzgCaseRecallFacts.FLOOR_BAND));
        }

        @Test
        @DisplayName("🔴 floor_no 从 JSON 列读回来是 6.0 这种 Double 也要认：只认 Integer 会静默 SKIP，现象是「明明填了楼层却不打分」")
        void floorNoArrivingAsADoubleStillResolves() {
            Map<String, Object> attrs = new HashMap<>();
            attrs.put("floor_no", 6.0D);
            attrs.put("total_floor", 18.0D);
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW,
                    QlzgCaseRecallFacts.ofSubject(attrs).text(QlzgCaseRecallFacts.FLOOR_BAND));

            Map<String, Object> asStrings = new HashMap<>();
            asStrings.put("floor_no", "6");
            asStrings.put("total_floor", "18");
            assertEquals(QlzgCaseRecallFacts.FLOOR_BAND_LOW,
                    QlzgCaseRecallFacts.ofSubject(asStrings).text(QlzgCaseRecallFacts.FLOOR_BAND));

            Map<String, Object> garbage = new HashMap<>();
            garbage.put("floor_no", "六");
            garbage.put("total_floor", "十八");
            assertNull(QlzgCaseRecallFacts.ofSubject(garbage).text(QlzgCaseRecallFacts.FLOOR_BAND));
        }

        @Test
        @DisplayName("🔴 推不出段时【整个键缺席】，不是放一个 null 进去——两种状态在 score_detail 里指向不同的修复动作")
        void anUnresolvableBandOmitsTheKeyEntirely() {
            Map<String, Object> attrs = new HashMap<>();
            attrs.put("floor_no", 19);
            attrs.put("total_floor", 18);

            QlzgCaseRecallFacts facts = QlzgCaseRecallFacts.ofSubject(attrs);

            assertFalse(facts.has(QlzgCaseRecallFacts.FLOOR_BAND), "键不该存在");
            assertNull(facts.text(QlzgCaseRecallFacts.FLOOR_BAND));
        }
    }

    // ==================== 打分表：§11.2.4 十二项 ====================

    @Nested
    @DisplayName("§11.2.4 打分表：十二项与每一档的边界")
    class ScoreTable {

        @Test
        @DisplayName("🔴 声明上限是 158，不是种子脚本 06 里写的 165（脚本 12 已把库里那个数改对）")
        void declaredTotalMaxIs158NotTheSeeded165() {
            BigDecimal totalMax = QlzgCaseScorer.declaredTotalMax(seedWeights());

            // 🔴 40 + 20 + 20 + 15 + 15 + 5 + 5 + 5 + 10 + 5 + 10 + 8 = 158
            assertEquals(0, new BigDecimal("158").compareTo(totalMax),
                    "十二项各取最高档相加必须是 158。这条红的时候，说明有人改了某一档的分值 —— "
                            + "那么库里的 total_max 与脚本 12 的那条更正也要跟着改");
        }

        @Test
        @DisplayName("score_detail 里的 total_max 与 declaredTotalMax 是同一个数（两条路径必须同源）")
        void theDetailCarriesTheSameTotalMax() {
            QlzgCaseScoreWeights weights = seedWeights();

            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, fullCase(), weights);

            assertEquals(weights.getItems().size(), items(scored).size());
            assertEquals(0, QlzgCaseScorer.declaredTotalMax(weights)
                    .compareTo((BigDecimal) scored.scoreDetail().get(QlzgCaseScorer.DETAIL_TOTAL_MAX)));
        }

        @Test
        @DisplayName("declaredTotalMax 对 null 与空表都返回 0，不抛")
        void declaredTotalMaxIsZeroForEmptyInput() {
            assertEquals(0, BigDecimal.ZERO.compareTo(QlzgCaseScorer.declaredTotalMax(null)));

            QlzgCaseScoreWeights empty = new QlzgCaseScoreWeights();
            assertEquals(0, BigDecimal.ZERO.compareTo(QlzgCaseScorer.declaredTotalMax(empty)));
            empty.setItems(List.of());
            assertEquals(0, BigDecimal.ZERO.compareTo(QlzgCaseScorer.declaredTotalMax(empty)));
        }

        @Test
        @DisplayName("同小区 +40；不同小区时这一项没有兜底档，记「没有一个档位接住它」而不是「没法比」")
        void sameCommunityAwardsForty() {
            QlzgCaseScoreWeights weights = weightsOf(item("SAME_COMMUNITY", "同小区", "community_name", null,
                    tier("EQ", null, "40")));

            assertScore("40", score(weights, attrsOf("community_name", "万科城市花园"),
                    caseOf(c -> c.setCommunityName("万科城市花园"))).score());
            assertEquals("40", detail(score(weights, attrsOf("community_name", "万科城市花园"),
                    caseOf(c -> c.setCommunityName("万科城市花园"))), "SAME_COMMUNITY")
                    .get(QlzgCaseScorer.DETAIL_SCORE).toString());

            QlzgCaseScorer.Scored different = score(weights, attrsOf("community_name", "万科城市花园"),
                    caseOf(c -> c.setCommunityName("城市花园(万科)")));
            assertScore("0", different.score());
            Map<String, Object> detail = detail(different, "SAME_COMMUNITY");
            assertNull(detail.get(QlzgCaseScorer.DETAIL_TIER), "没命中任何档，tier 必须是 null");
            assertTrue(detail.get(QlzgCaseScorer.DETAIL_REASON).toString().contains("没有一个档位接住它"),
                    "🔴 这句要和「没法比」分得开：两种写法的小区名是一个**判断**问题，不是一个数据缺口");
        }

        @Test
        @DisplayName("🔴 小区名两侧 trim 但刻意不做任何进一步归一化：判不相等只丢 40 分，判相等会让 R03 放过一个真写错的地名")
        void communityNamesAreTrimmedButNeverNormalised() {
            QlzgCaseScoreWeights weights = weightsOf(item("SAME_COMMUNITY", "同小区", "community_name", null,
                    tier("EQ", null, "40")));

            assertScore("40", score(weights, attrsOf("community_name", "  万科城市花园  "),
                    caseOf(c -> c.setCommunityName("万科城市花园"))).score(), "两侧 trim 之后相等");
            assertScore("0", score(weights, attrsOf("community_name", "万科城市花园"),
                    caseOf(c -> c.setCommunityName("城市花园(万科)"))).score(), "换了写法就是不同");
            assertScore("0", score(weights, attrsOf("community_name", "VANKE CITY GARDEN"),
                    caseOf(c -> c.setCommunityName("vanke city garden"))).score(), "刻意不转小写");
        }

        @Test
        @DisplayName("🔴 时点差的每一档都压在刀锋上：90/180/365 天各自命中自己那一档，多一天就掉档")
        void dateDiffTierBoundaries() {
            QlzgCaseScoreWeights weights = weightsOf(dateDiffItem());

            // 🔴 手算：2026-06-30 往前 90 天 = 2026-04-01；180 天 = 2026-01-01；365 天 = 2025-06-30
            assertScore("20", scoreOn(weights, LocalDate.of(2026, 6, 30)), "同一天，0 天");
            assertScore("20", scoreOn(weights, LocalDate.of(2026, 4, 1)), "刚好 90 天");
            assertScore("12", scoreOn(weights, LocalDate.of(2026, 3, 31)), "91 天，掉到第二档");
            assertScore("12", scoreOn(weights, LocalDate.of(2026, 1, 1)), "刚好 180 天");
            assertScore("5", scoreOn(weights, LocalDate.of(2025, 12, 31)), "181 天，掉到第三档");
            assertScore("5", scoreOn(weights, LocalDate.of(2025, 6, 30)), "刚好 365 天");
            assertScore("0", scoreOn(weights, LocalDate.of(2025, 6, 29)), "366 天，命中兜底档");
        }

        @Test
        @DisplayName("兜底档与「不可比」在 score_detail 里分得开：前者 tier=ELSE，后者 tier=null 且原因写「没法算」")
        void dateDiffDistinguishesElseFromIncomparable() {
            QlzgCaseScoreWeights weights = weightsOf(dateDiffItem());

            Map<String, Object> elseHit = detail(scoreOn(weights, LocalDate.of(2020, 1, 1)), "DATE_DIFF");
            assertEquals("ELSE", elseHit.get(QlzgCaseScorer.DETAIL_TIER));
            assertEquals("0", elseHit.get(QlzgCaseScorer.DETAIL_SCORE).toString());
            assertTrue(elseHit.get(QlzgCaseScorer.DETAIL_REASON).toString().contains("相差"));

            Map<String, Object> noDate = detail(scoreOn(weights, null), "DATE_DIFF");
            assertNull(noDate.get(QlzgCaseScorer.DETAIL_TIER));
            assertTrue(noDate.get(QlzgCaseScorer.DETAIL_REASON).toString().contains("没有成交日期"),
                    "案例侧缺成交日期");

            Map<String, Object> noBaseDate = detail(
                    QlzgCaseScorer.score(QlzgCaseRecallFacts.ofSubject(new HashMap<>()), null,
                            caseOf(c -> c.setTransactionDate(LocalDate.of(2026, 4, 1))), weights),
                    "DATE_DIFF");
            assertNull(noBaseDate.get(QlzgCaseScorer.DETAIL_TIER));
            assertTrue(noBaseDate.get(QlzgCaseScorer.DETAIL_REASON).toString().contains("评估基准日"),
                    "🔴 基准日缺席的原因必须点名基准日，不能和「案例没填成交日期」混成一句——"
                            + "前者要评估师去改项目，后者要他去补案例");
        }

        @Test
        @DisplayName("🔴 时点差取【绝对值】：晚于基准日的案例不是「负天数」，否则会命中最严那一档，而它恰恰是修正幅度最大的一批")
        void dateDiffUsesAbsoluteDays() {
            QlzgCaseScoreWeights weights = weightsOf(dateDiffItem());

            // 2027-06-30 比基准日晚整整 365 天。不取绝对值的话天数是 -365，
            // 而 -365 ≤ 90 成立 → 命中 +20 那一档（最严的一档）
            QlzgCaseScorer.Scored scored = scoreOn(weights, LocalDate.of(2027, 6, 30));

            assertScore("5", scored.score());
            assertTrue(detail(scored, "DATE_DIFF").get(QlzgCaseScorer.DETAIL_REASON).toString().contains("相差 365 天"),
                    "文案里的天数也必须是正数，否则评估师读到「相差 -365 天」");
        }

        @Test
        @DisplayName("🔴 面积差每一档都压在刀锋上，且【刚好 30%】必须命中 +3——这一条钉住 numberValue() 不走 doubleValue()")
        void areaDiffTierBoundaries() {
            QlzgCaseScoreWeights weights = weightsOf(areaDiffItem(0.10D, 0.20D, 0.30D));
            Map<String, Object> subject = attrsOf("building_area", new BigDecimal("100.00"));

            assertScore("15", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("100.00")))), "差 0%");
            assertScore("15", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("110.00")))), "刚好 10%");
            assertScore("15", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("90.00")))), "反向刚好 10%");
            assertScore("8", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("110.01")))), "10.01%");
            assertScore("8", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("120.00")))), "刚好 20%");
            assertScore("3", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("130.00")))),
                    "🔴 刚好 30%。0.30 的 double 形式是 0.29999999999999998889…，"
                            + "100×它 = 29.99999999999999889 < 30.00，于是掉到兜底档、少拿 3 分");
            assertScore("3", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("70.00")))), "反向刚好 30%");
            assertScore("0", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("130.01")))), "30.01%，兜底档");
        }

        @Test
        @DisplayName("面积档的阈值写成 BigDecimal 与写成 Double 必须得到同一个结果（Jackson 把 JSON 的 0.30 读成 Double）")
        void areaDiffAcceptsBothThresholdShapes() {
            Map<String, Object> subject = attrsOf("building_area", new BigDecimal("100.00"));
            QlzgCaseDO row = caseOf(c -> c.setBuildingArea(bd("130.00")));

            assertScore("3", score(weightsOf(areaDiffItem(0.10D, 0.20D, 0.30D)), subject, row));
            assertScore("3", score(weightsOf(areaDiffItem(bd("0.10"), bd("0.20"), bd("0.30"))), subject, row));
            assertScore("3", score(weightsOf(areaDiffItem("0.10", "0.20", "0.30")), subject, row),
                    "手改 JSON 时最容易写出的形状是字符串");
        }

        @Test
        @DisplayName("🔴 面积档不做除法：判据是 diff ≤ base × limit，于是不需要定 scale 与 RoundingMode")
        void areaDiffNeverDivides() {
            // 1/3 这种除不尽的比例最能暴露 scale 问题：diff = 1，base = 3，limit = 0.3333
            QlzgCaseScoreWeights weights = weightsOf(areaDiffItem(0.3333D));
            Map<String, Object> subject = attrsOf("building_area", new BigDecimal("3"));

            // 🔴 断言的是 0 而不是 15，理由就在下面这两句算术里：
            //    乘法：3 × 0.3333 = 0.9999，而 diff = 1 > 0.9999 —— 不命中，掉兜底档，0 分。
            //    除法：1 ÷ 3 在 scale 4 / HALF_UP 下正好是 0.3333，而 0.3333 ≤ 0.3333 —— 命中，15 分。
            // 两条口径差整整一档，而差多少取决于当初定的 scale（定成 5 就又是另一个答案）。
            // 乘法那条不需要定任何 scale，所以本断言同时钉住了「引擎里没有那个 divide」。
            assertScore("0", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("4")))),
                    "diff 1 ≤ 3 × 0.3333 = 0.9999 不成立，应掉兜底档");
            assertScore("15", score(weights, subject, caseOf(c -> c.setBuildingArea(bd("3.9999")))),
                    "diff 0.9999 ≤ 0.9999 成立（压线取等号）");
        }

        @Test
        @DisplayName("🔴 空间距离四档：档位判据落在【整数米】上，而整数米由 haversine 算出")
        void distanceTierBoundaries() {
            QlzgCaseScoreWeights weights = weightsOf(item("DISTANCE", "空间距离", "geo_location", null,
                    tier("LE_METERS", 1000, "15"),
                    tier("LE_METERS", 2000, "10"),
                    tier("LE_METERS", 3000, "5"),
                    tier("ELSE", null, "0")));
            // 🔴 纬度差 0.005° = 556 m、0.012° = 1334 m、0.020° = 2224 m、0.040° = 4448 m
            Map<String, Object> subject = new HashMap<>();
            subject.put("geo_location", Map.of("lng", 120.0D, "lat", 30.0D));

            assertScore("15", score(weights, subject, geoCase(30.005D)), "556 米");
            assertScore("10", score(weights, subject, geoCase(30.012D)), "1334 米");
            assertScore("5", score(weights, subject, geoCase(30.020D)), "2224 米");
            assertScore("0", score(weights, subject, geoCase(30.040D)), "4448 米，兜底档");
        }

        @Test
        @DisplayName("🔴 少写那个 sqrt 的话，四条不同距离的案例会【全部】命中 ≤1 km +15 ——名次毫无变化，这就是它难以发现的原因")
        void aMissingSqrtWouldBeInvisibleInTheRanking() {
            QlzgCaseScoreWeights weights = weightsOf(item("DISTANCE", "空间距离", "geo_location", null,
                    tier("LE_METERS", 1000, "15"),
                    tier("LE_METERS", 2000, "10"),
                    tier("LE_METERS", 3000, "5"),
                    tier("ELSE", null, "0")));
            Map<String, Object> subject = new HashMap<>();
            subject.put("geo_location", Map.of("lng", 120.0D, "lat", 30.0D));

            BigDecimal near = score(weights, subject, geoCase(30.005D)).score();
            BigDecimal far = score(weights, subject, geoCase(30.040D)).score();

            assertNotEquals(0, near.compareTo(far),
                    "556 米与 4448 米必须拿到不同的分。若两者都是 15，说明距离被算小了两个数量级");
            assertNotEquals("15", far.toString());
        }

        @Test
        @DisplayName("经纬度只缺一侧时，原因里点名缺的那一侧；两侧都缺时也是同一句「没有可用的经纬度」")
        void distanceReportsWhichSideIsMissing() {
            QlzgCaseScoreWeights weights = weightsOf(item("DISTANCE", "空间距离", "geo_location", null,
                    tier("LE_METERS", 1000, "15"), tier("ELSE", null, "0")));
            Map<String, Object> withGeo = new HashMap<>();
            withGeo.put("geo_location", Map.of("lng", 120.0D, "lat", 30.0D));

            String subjectMissing = detail(score(weights, new HashMap<>(), geoCase(30.005D)), "DISTANCE")
                    .get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(subjectMissing.startsWith("标的"), "标的那一侧缺，实际是「" + subjectMissing + "」");

            String caseMissing = detail(score(weights, withGeo, new QlzgCaseDO()), "DISTANCE")
                    .get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(caseMissing.startsWith("这条案例"), "案例那一侧缺，实际是「" + caseMissing + "」");

            assertTrue(subjectMissing.contains("没法算") && caseMissing.contains("没法算"));
        }

        @Test
        @DisplayName("朝向 / 装修 / 权利性质 / 辖区四项都是 EQ，各自的分值是 5 / 5 / 10 / 20")
        void theRemainingEqItems() {
            assertScore("5", score(weightsOf(item("SAME_ORIENTATION", "朝向相同", "orientation", null,
                            tier("EQ", null, "5"))), attrsOf("orientation", "南"),
                    caseOf(c -> c.setOrientation("南"))));
            assertScore("5", score(weightsOf(item("SAME_DECORATION", "装修相同", "decoration", null,
                            tier("EQ", null, "5"))), attrsOf("decoration", "精装"),
                    caseOf(c -> c.setDecoration("精装"))));
            assertScore("10", score(weightsOf(item("SAME_RIGHT_TYPE", "权利性质相同", "right_type", null,
                            tier("EQ", null, "10"))), attrsOf("right_type", "出让"),
                    caseOf(c -> c.setRightType("出让"))));
            assertScore("20", score(weightsOf(item("SAME_DISTRICT", "辖区相同", "district_code", null,
                            tier("EQ", null, "20"))), attrsOf("district_code", "330106"),
                    caseOf(c -> c.setDistrictCode("330106"))));
        }

        @Test
        @DisplayName("🔴 楼层段相同 +5：标的侧由 floor_no/total_floor 推、案例侧由 floor_info 原文推，推得出且相同才给分")
        void floorBandItemScoresFive() {
            QlzgCaseScoreWeights weights = weightsOf(item("SAME_FLOOR_BAND", "楼层段相同", "floor_band", null,
                    tier("EQ", null, "5")));
            Map<String, Object> subject = new HashMap<>();
            subject.put("floor_no", 6);
            subject.put("total_floor", 18);

            assertScore("5", score(weights, subject, caseOf(c -> c.setFloorInfo("5/18"))), "两侧都是 LOW");
            assertScore("0", score(weights, subject, caseOf(c -> c.setFloorInfo("12/18"))), "LOW vs MID");
            assertScore("0", score(weights, subject, caseOf(c -> c.setFloorInfo("中楼层"))),
                    "案例侧解析不出 → 不可比，而不是「不同」");
            assertTrue(detail(score(weights, subject, caseOf(c -> c.setFloorInfo("中楼层"))), "SAME_FLOOR_BAND")
                    .get(QlzgCaseScorer.DETAIL_REASON).toString().contains("没法比"));
        }

        @Test
        @DisplayName("🔴 做低已还原 +5：判的是 real_price_restored 【非空】，与还原成多少无关")
        void priceRestoredIsANotNullTest() {
            QlzgCaseScoreWeights weights = weightsOf(item("PRICE_RESTORED", "做低已还原", "price_restored", null,
                    tier("NOT_NULL", null, "5")));

            assertScore("5", score(weights, new HashMap<>(),
                    caseOf(c -> c.setRealPriceRestored(bd("3800000")))));
            assertScore("5", score(weights, new HashMap<>(),
                    caseOf(c -> c.setRealPriceRestored(bd("0.01")))), "还原成一个很小的数也算还原过");
            assertScore("0", score(weights, new HashMap<>(), new QlzgCaseDO()));
        }

        @Test
        @DisplayName("🔴 已核实 +10：判的是 is_verified 为真；tinyint 0 与 null 都是不成立")
        void isVerifiedIsATrueTest() {
            QlzgCaseScoreWeights weights = weightsOf(item("IS_VERIFIED", "已核实", "is_verified", null,
                    tier("TRUE", null, "10")));

            assertScore("10", score(weights, new HashMap<>(), caseOf(c -> c.setIsVerified(1))));
            assertScore("0", score(weights, new HashMap<>(), caseOf(c -> c.setIsVerified(0))));
            assertScore("0", score(weights, new HashMap<>(), new QlzgCaseDO()), "null 也是不成立");
            assertScore("0", score(weights, new HashMap<>(), caseOf(c -> c.setIsVerified(2))),
                    "不是 VERIFIED_YES 那个值就不成立");
        }

        @Test
        @DisplayName("🔴 来源可靠 +8 只认 API 与 DISCLOSURE：MANUAL 刻意不在清单里，否则「有披露文本」与「来源可靠」就成了同一件事的两次奖励")
        void sourceQualityExcludesManualOnPurpose() {
            QlzgCaseScoreWeights weights = weightsOf(item("SOURCE_QUALITY", "来源可靠", "source_type", null,
                    tier("IN", List.of("API", "DISCLOSURE"), "8")));

            assertScore("8", score(weights, new HashMap<>(), caseOf(c -> c.setSourceType("API"))));
            assertScore("8", score(weights, new HashMap<>(), caseOf(c -> c.setSourceType("DISCLOSURE"))));
            assertScore("0", score(weights, new HashMap<>(), caseOf(c -> c.setSourceType("MANUAL"))),
                    "手动录入走 R47 强制披露，不给来源加分");
            assertScore("0", score(weights, new HashMap<>(), caseOf(c -> c.setSourceType("IMPORT"))));
            assertScore("0", score(weights, new HashMap<>(), new QlzgCaseDO()));
        }

        @Test
        @DisplayName("IN 档的清单也接受一个裸字符串（手改 JSON 时最可能写出的形状）")
        void theInTierAcceptsABareString() {
            QlzgCaseScoreWeights weights = weightsOf(item("SOURCE_QUALITY", "来源可靠", "source_type", null,
                    tier("IN", "API", "8")));

            assertScore("8", score(weights, new HashMap<>(), caseOf(c -> c.setSourceType("API"))));
            assertScore("0", score(weights, new HashMap<>(), caseOf(c -> c.setSourceType("MANUAL"))));
        }

        @Test
        @DisplayName("🔴 一条【字段齐全且全部相同】的案例拿满分 140，而不是 158——差的 18 分是人工录入结构性拿不到的")
        void aManualCaseStructurallyCannotReachTheDeclaredMaximum() {
            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, manualCase(), seedWeights());

            // 🔴 158 − 10（IS_VERIFIED 恒不成立）− 8（MANUAL 不在 SOURCE_QUALITY 的清单里）= 140
            assertScore("140", scored.score());
            assertScore("0", detail(scored, "IS_VERIFIED").get(QlzgCaseScorer.DETAIL_SCORE));
            assertScore("0", detail(scored, "SOURCE_QUALITY").get(QlzgCaseScorer.DETAIL_SCORE));

            // 🔴 这一条是给 I3 / I5 的硬约定：**不要拿 score / totalMax 建任何闸**。
            //    140 / 158 = 88.6%，而一条同小区、同朝向、同装修、已核实的 API 案例能拿 158/158。
            //    若某处写「得分率 ≥ 90% 才允许选用」，则**每一条**人工录入的案例都被挡掉，
            //    而 §11.2.2 三屏通道存在的意义就是让评估师能录案例。
            assertTrue(new BigDecimal("140").divide(new BigDecimal("158"), 4, java.math.RoundingMode.HALF_UP)
                    .compareTo(new BigDecimal("0.90")) < 0,
                    "人工录入的满分案例得分率 88.6% < 90%，所以 90% 这种闸会把它挡掉");
        }

        @Test
        @DisplayName("同一条案例换成 API 来源 + 已核实，就拿满 158——证明那 18 分是【结构性】的，不是打分器算漏了")
        void aVerifiedApiCaseReachesTheDeclaredMaximum() {
            QlzgCaseDO row = manualCase();
            row.setSourceType("API");
            row.setIsVerified(1);

            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, row, seedWeights());

            assertScore("158", scored.score());
            assertEquals(0, scored.score().compareTo(QlzgCaseScorer.declaredTotalMax(seedWeights())));
        }
    }

    // ==================== 时点差天数：打分档与 R32 预选警示共用的那一份算术 ====================

    @Nested
    @DisplayName("🔴 dealDateDiffDays：打分档与召回面板的 R32 预选警示必须读同一份算术")
    class DealDateDiffDays {

        @Test
        @DisplayName("同一天是 0，不是 null——0 天与「算不出」在警示那边是两件完全不同的事")
        void theSameDateIsZeroNotNull() {
            assertEquals(0L, QlzgCaseScorer.dealDateDiffDays(BASE_DATE, BASE_DATE));
        }

        @Test
        @DisplayName("🔴 任一侧为 null 就返回 null：回落成 0 会被读成「同一天成交」，而那是打分表里最值钱的一档")
        void eitherSideMissingIsNull() {
            assertNull(QlzgCaseScorer.dealDateDiffDays(null, LocalDate.of(2026, 4, 1)),
                    "项目没有评估基准日");
            assertNull(QlzgCaseScorer.dealDateDiffDays(BASE_DATE, null), "案例没有成交日期");
            assertNull(QlzgCaseScorer.dealDateDiffDays(null, null));
        }

        @Test
        @DisplayName("🔴 取绝对值：晚于基准日 365 天与早于 365 天是同一个数")
        void itIsAbsoluteInBothDirections() {
            assertEquals(365L, QlzgCaseScorer.dealDateDiffDays(BASE_DATE, LocalDate.of(2025, 6, 30)),
                    "早于基准日一年");
            assertEquals(365L, QlzgCaseScorer.dealDateDiffDays(BASE_DATE, LocalDate.of(2027, 6, 30)),
                    "晚于基准日一年。🔴 不取绝对值的话这里是 -365，而 -365 <= 365 成立，"
                            + "于是修正幅度最大的那一批案例在 R32 那边【一律不告警】—— "
                            + "与 dateDiffUsesAbsoluteDays 那条同一个坑，只是后果从「打分掉档」"
                            + "变成「警示静默」");
        }

        @Test
        @DisplayName("🔴 Scored 上的天数与 DATE_DIFF 那一项用的是同一个数——两者分家的话，警示会与得分互相打脸")
        void theScoredCarriesTheSameNumberTheTierUsed() {
            QlzgCaseScoreWeights weights = weightsOf(dateDiffItem());

            // 🔴 五个日期刻意覆盖四档 + 晚于基准日：0 天（+20）、90 天（+20 的刀锋）、
            //    365 天（+5 的刀锋，同时也是 R32 的默认阈值）、晚一年（绝对值那一路）、
            //    2020 年（兜底档）。兜底档也要在列，因为它是唯一一条「分数为 0 但天数算得出」的形状，
            //    也是最容易在重构里被漏掉的一支
            for (LocalDate date : List.of(LocalDate.of(2026, 6, 30), LocalDate.of(2026, 4, 1),
                    LocalDate.of(2025, 6, 30), LocalDate.of(2027, 6, 30), LocalDate.of(2020, 1, 1))) {
                QlzgCaseScorer.Scored scored = scoreOn(weights, date);
                Long diff = scored.dealDateDiffDays();
                assertEquals(QlzgCaseScorer.dealDateDiffDays(BASE_DATE, date), diff,
                        date + " 这一条：Scored 上的天数与静态方法算出的不一致");
                Object reason = detail(scored, "DATE_DIFF").get(QlzgCaseScorer.DETAIL_REASON);
                assertTrue(reason.toString().contains("相差 " + diff + " 天"),
                        date + " 这一条：DATE_DIFF 的原因文案里那个天数与 Scored 上的不是同一个数 —— "
                                + "召回面板会一边说「相差 " + diff + " 天，超过阈值」、"
                                + "一边在得分明细里印出另一个天数。实际原因文案：" + reason);
            }
        }

        @Test
        @DisplayName("🔴 算不出时 Scored 上也是 null——召回面板据此【不挂】警示，而不是挂一条「相差 null 天」")
        void theScoredCarriesNullWhenItCannotBeComputed() {
            QlzgCaseScoreWeights weights = weightsOf(dateDiffItem());

            assertNull(scoreOn(weights, null).dealDateDiffDays(), "案例没有成交日期");
            assertNull(QlzgCaseScorer.score(QlzgCaseRecallFacts.ofSubject(new HashMap<>()), null,
                            caseOf(c -> c.setTransactionDate(LocalDate.of(2026, 4, 1))), weights)
                    .dealDateDiffDays(), "项目没有评估基准日");
        }
    }

    // ==================== 三种 0 分必须分得开 ====================

    @Nested
    @DisplayName("🔴 三种 0 分在 score_detail 里必须是三句不同的话")
    class ThreeKindsOfZero {

        @Test
        @DisplayName("不可比 / 命中兜底档 / 走完没命中——三者的 reason 两两不同，而分数都是 0")
        void theThreeZeroStatesAreDistinguishable() {
            QlzgCaseScoreWeights weights = seedWeights();
            // 标的：不填建筑面积（→ 面积档不可比）、小区名与案例不同（→ 同小区档走完没命中）
            Map<String, Object> subject = fullSubjectAttrs();
            subject.remove("building_area");
            subject.put("community_name", "万科城市花园");
            // 案例：成交日期离基准日 5 年（→ 时点档命中兜底）
            QlzgCaseDO row = fullCase();
            row.setCommunityName("绿城桂花城");
            row.setTransactionDate(LocalDate.of(2021, 6, 30));

            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row, weights);

            Map<String, Object> incomparable = detail(scored, "AREA_DIFF");
            assertNull(incomparable.get(QlzgCaseScorer.DETAIL_TIER), "不可比：tier 为 null");
            String incomparableReason = incomparable.get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(incomparableReason.contains("没法比"), "不可比的原因写「没法比」，实际「" + incomparableReason + "」");
            assertTrue(incomparableReason.contains("标的没填"),
                    "🔴 还要点名是【标的】没填：修复动作是去补标的属性，不是去看案例");

            Map<String, Object> elseHit = detail(scored, "DATE_DIFF");
            assertEquals("ELSE", elseHit.get(QlzgCaseScorer.DETAIL_TIER), "命中兜底档：tier 是 ELSE");
            assertFalse(elseHit.get(QlzgCaseScorer.DETAIL_REASON).toString().contains("没法比"),
                    "命中兜底档说明【比得了】，只是超出最高档——这句话要是写成「没法比」，"
                            + "评估师会去补一个已经填好了的成交日期");

            Map<String, Object> missed = detail(scored, "SAME_COMMUNITY");
            assertNull(missed.get(QlzgCaseScorer.DETAIL_TIER), "走完没命中：tier 也是 null");
            String missedReason = missed.get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(missedReason.contains("没有一个档位接住它"), "实际「" + missedReason + "」");

            // 🔴 三句必须两两不同。合成一句的话 score_detail 就只剩一个总分的作用，
            //    而 §11.2.4 明写它不是体验加分项，是应对质询的必需品
            assertNotEquals(incomparableReason, elseHit.get(QlzgCaseScorer.DETAIL_REASON).toString());
            assertNotEquals(incomparableReason, missedReason);
            assertNotEquals(elseHit.get(QlzgCaseScorer.DETAIL_REASON).toString(), missedReason);

            assertScore("0", incomparable.get(QlzgCaseScorer.DETAIL_SCORE));
            assertScore("0", elseHit.get(QlzgCaseScorer.DETAIL_SCORE));
            assertScore("0", missed.get(QlzgCaseScorer.DETAIL_SCORE));
        }

        @Test
        @DisplayName("🔴 EQ 档的两侧缺失要分得开：「标的没填朝向」要评估师去补属性，「案例没填朝向」只是这条案例少 5 分、它仍然可比")
        void eqReportsWhichSideIsMissing() {
            QlzgCaseScoreWeights weights = weightsOf(item("SAME_ORIENTATION", "朝向相同", "orientation", null,
                    tier("EQ", null, "5")));

            String subjectMissing = detail(score(weights, new HashMap<>(),
                    caseOf(c -> c.setOrientation("南"))), "SAME_ORIENTATION")
                    .get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(subjectMissing.startsWith("标的没填"), "实际「" + subjectMissing + "」");

            String caseMissing = detail(score(weights, attrsOf("orientation", "南"),
                    new QlzgCaseDO()), "SAME_ORIENTATION")
                    .get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(caseMissing.startsWith("这条案例没填"), "实际「" + caseMissing + "」");
            assertNotEquals(subjectMissing, caseMissing);
        }

        @Test
        @DisplayName("🔴 空白字符串等于缺席：否则「标的没填朝向」与「案例的朝向是空串」会判成相等并白送 5 分")
        void blankIsAbsentNotAValue() {
            QlzgCaseScoreWeights weights = weightsOf(item("SAME_ORIENTATION", "朝向相同", "orientation", null,
                    tier("EQ", null, "5")));

            assertScore("0", score(weights, attrsOf("orientation", "   "),
                    caseOf(c -> c.setOrientation(""))).score());
            assertTrue(detail(score(weights, attrsOf("orientation", "   "),
                            caseOf(c -> c.setOrientation(""))), "SAME_ORIENTATION")
                    .get(QlzgCaseScorer.DETAIL_REASON).toString().contains("没法比"));
            assertNull(QlzgCaseRecallFacts.ofSubject(attrsOf("orientation", "  "))
                    .text(QlzgCaseRecallFacts.ORIENTATION), "空白 trim 之后返回 null，不是空串");
        }

        @Test
        @DisplayName("🔴 只有一个兜底档的项【要给它那一份分】，不是 0：maxScore() 把兜底档算进分母，返回 0 会让每一条案例的得分率同样偏低")
        void anElseOnlyItemAwardsItsScore() {
            QlzgCaseScoreWeights weights = weightsOf(item("ALWAYS", "恒成立", "community_name", null,
                    tier("ELSE", null, "7")));

            QlzgCaseScorer.Scored scored = score(weights, new HashMap<>(), new QlzgCaseDO());

            assertScore("7", scored.score(), "兜底档恒命中，就得它那份分");
            assertEquals(0, new BigDecimal("7").compareTo(QlzgCaseScorer.declaredTotalMax(weights)),
                    "分母也是 7，所以得分率是 100%——若分子给 0 而分母给 7，得分率就成了 0%");
            assertEquals("ELSE", detail(scored, "ALWAYS").get(QlzgCaseScorer.DETAIL_TIER));
            assertTrue(detail(scored, "ALWAYS").get(QlzgCaseScorer.DETAIL_REASON).toString().contains("恒命中"));
        }
    }

    // ==================== D5 确定性 ====================

    @Nested
    @DisplayName("🔴 D5「同输入两次跑结果一致」是被证明的")
    class Determinism {

        @Test
        @DisplayName("🔴🔴 同一份入参喂两遍，两份 score_detail 的序列化文本【逐字节相同】")
        void twoRunsProduceByteIdenticalDetail() {
            QlzgCaseScoreWeights weights = seedWeights();
            Map<String, Object> subject = fullSubjectAttrs();
            QlzgCaseDO row = fullCase();

            QlzgCaseScorer.Scored first = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row, weights);
            QlzgCaseScorer.Scored second = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row, weights);

            String firstJson = JsonUtils.toJsonString(first.scoreDetail());
            String secondJson = JsonUtils.toJsonString(second.scoreDetail());
            assertEquals(firstJson, secondJson,
                    "🔴 比的是**文本**不是解析后的结构：解析后相等只说明键值一样，"
                            + "说明不了键**序**一样，而键序漂了的话「diff 两次结果」这个排障动作会一直报差异");
            assertEquals(first.score().toString(), second.score().toString(),
                    "🔴 toString 而不是 compareTo：BigDecimal 的 78.5 与 78.50 compareTo 相等而文本不同，"
                            + "而这段文本要落进 qlzg_case_match.score 并在 30 年后被人读");
        }

        @Test
        @DisplayName("🔴 总分不用 double 累加：带小数的分值加完不出现 78.49999999999999 这种尾巴")
        void fractionalScoresAccumulateExactly() {
            QlzgCaseScoreWeights weights = weightsOf(
                    item("A", "甲", "orientation", null, tier("EQ", null, "2.5")),
                    item("B", "乙", "decoration", null, tier("EQ", null, "0.1")),
                    item("C", "丙", "right_type", null, tier("EQ", null, "0.2")),
                    item("D", "丁", "district_code", null, tier("EQ", null, "0.3")));
            Map<String, Object> subject = new HashMap<>();
            subject.put("orientation", "南");
            subject.put("decoration", "精装");
            subject.put("right_type", "出让");
            subject.put("district_code", "330106");
            QlzgCaseDO row = caseOf(c -> {
                c.setOrientation("南");
                c.setDecoration("精装");
                c.setRightType("出让");
                c.setDistrictCode("330106");
            });

            BigDecimal total = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row, weights).score();

            // 🔴 2.5 + 0.1 + 0.2 + 0.3：double 累加得到 3.0999999999999996
            assertEquals("3.1", total.toString(),
                    "文本必须正好是 3.1。前端要把逐项明细加起来对总分，对不上就是「系统算错了」");
        }

        @Test
        @DisplayName("🔴 逐项明细的键序固定为 item/label/tier/score/note/reason，且明细顺序就是 items 的数组顺序")
        void detailKeyOrderAndItemOrderAreFixed() {
            QlzgCaseScoreWeights weights = seedWeights();

            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, fullCase(), weights);

            List<String> expectedCodes = weights.getItems().stream()
                    .map(QlzgCaseScoreWeights.Item::getCode).toList();
            List<String> actualCodes = items(scored).stream()
                    .map(detail -> String.valueOf(detail.get(QlzgCaseScorer.DETAIL_ITEM))).toList();
            assertEquals(expectedCodes, actualCodes,
                    "🔴 顺序就是**口径**：它同时决定累加顺序与前端展开时的显示顺序，"
                            + "所以它必须来自 items 的数组顺序，不能来自任何一次排序或哈希");

            for (Map<String, Object> detail : items(scored)) {
                assertEquals(List.of("item", "label", "tier", "score", "note", "reason"),
                        new ArrayList<>(detail.keySet()),
                        "六个键、这个顺序。🔴 直接查 keySet 而不是查序列化文本："
                                + "JsonUtils 的 ObjectMapper 配了 NON_NULL，tier 与 note 为空时"
                                + "整个键会被丢掉，从文本里看不出键序");
            }
        }

        @Test
        @DisplayName("🔴 总分恒等于逐项明细之和——前端要把它显示出来，对不上就是「系统算错了」")
        void theTotalIsTheSumOfTheItems() {
            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, manualCase(), seedWeights());

            BigDecimal sum = BigDecimal.ZERO;
            for (Map<String, Object> detail : items(scored)) {
                sum = sum.add((BigDecimal) detail.get(QlzgCaseScorer.DETAIL_SCORE));
            }
            assertEquals(0, sum.compareTo(scored.score()));
        }

        @Test
        @DisplayName("🔴 打分器不读时钟：换一个基准日之外的时间点跑，结果不变（基准日是入参，不是 LocalDate.now()）")
        void theScorerNeverReadsTheClock() {
            QlzgCaseScoreWeights weights = seedWeights();
            Map<String, Object> subject = fullSubjectAttrs();
            QlzgCaseDO row = fullCase();

            String before = JsonUtils.toJsonString(QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row, weights).scoreDetail());
            // 🔴 刻意在这里做一件耗时事：若打分器偷偷读了 now()，
            //    跨越一个日界就会让时点差那一档掉档，下面这条断言会红
            for (int i = 0; i < 2_000_000; i++) {
                if (i == Integer.MIN_VALUE) {
                    assertNotNull(row);
                }
            }
            String after = JsonUtils.toJsonString(QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row, weights).scoreDetail());

            assertEquals(before, after);
        }

        @Test
        @DisplayName("召回层命中清单也是确定的：同样的入参两次跑，两份清单相等且升序")
        void layerHitsAreDeterministicAndSorted() {
            List<QlzgCaseRecallLayer> layers = seedLayers();
            QlzgCaseDO row = fullCase();

            List<Integer> first = QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, row, layers);
            List<Integer> second = QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, row, layers);

            assertEquals(first, second);
            List<Integer> sorted = new ArrayList<>(first);
            java.util.Collections.sort(sorted);
            assertEquals(sorted, first, "升序");
        }
    }

    // ==================== 召回层命中 ====================

    @Nested
    @DisplayName("召回层命中：前三层看【标的填了没有】，后三层看【案例够不够近】")
    class LayerHits {

        @Test
        @DisplayName("🔴 前三层是 EQ，「命中」的含义是【标的供给了这个事实、所以硬过滤真的生效了】，与案例填了什么无关")
        void eqLayersHitWhenTheSubjectSuppliedTheFact() {
            List<QlzgCaseRecallLayer> layers = seedLayers();

            List<Integer> hits = QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, fullCase(), layers);

            assertTrue(hits.containsAll(List.of(1, 2, 3)), "辖区 / 用途 / 权利性质三层都生效了，实际 " + hits);
        }

        @Test
        @DisplayName("🔴 标的没填用途时第 2 层【不】命中——这一层被跳过了，而这件事必须能被看见，否则评估师会以为召回结果是「同用途」的")
        void anEqLayerIsNotHitWhenTheSubjectIsMissingTheFact() {
            Map<String, Object> subject = fullSubjectAttrs();
            subject.remove("usage");

            List<Integer> hits = QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, fullCase(), seedLayers());

            assertFalse(hits.contains(2), "第 2 层被跳过，实际 " + hits);
            assertTrue(hits.contains(1) && hits.contains(3), "其余两层照常生效");
        }

        @Test
        @DisplayName("🔴 第 4 层（面积 ±30%）按案例逐条判：够近的命中、超出的不命中，而两者【都】出现在召回结果里")
        void theRatioLayerIsEvaluatedPerCase() {
            List<QlzgCaseRecallLayer> layers = List.of(layer(4, "building_area", "BETWEEN_RATIO", 0.30D, null, null));
            Map<String, Object> subject = attrsOf("building_area", new BigDecimal("100.00"));

            assertEquals(List.of(4), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE,
                    caseOf(c -> c.setBuildingArea(bd("120.00"))), layers), "差 20%，在 ±30% 内");
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE,
                    caseOf(c -> c.setBuildingArea(bd("140.00"))), layers), "差 40%，超出");
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, new QlzgCaseDO(), layers),
                    "🔴 案例没填面积时是「不命中」而不是「命中」——软过滤不生效不等于这条案例被排除，"
                            + "它仍然在结果里，只是没拿到面积分");
        }

        @Test
        @DisplayName("第 5 层（基准日往前 12 个月）按成交日期判，含端点")
        void theMonthWindowLayerIncludesItsEndpoint() {
            List<QlzgCaseRecallLayer> layers = List.of(layer(5, "transaction_date", "GE_MONTHS_BEFORE_BASE", null, 12, null));

            // BASE_DATE = 2026-06-30，往前 12 个月 = 2025-06-30
            assertEquals(List.of(5), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>()), BASE_DATE,
                    caseOf(c -> c.setTransactionDate(LocalDate.of(2025, 6, 30))), layers), "端点当天算命中");
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>()), BASE_DATE,
                    caseOf(c -> c.setTransactionDate(LocalDate.of(2025, 6, 29))), layers), "早一天就不命中");
            assertEquals(List.of(5), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>()), BASE_DATE,
                    caseOf(c -> c.setTransactionDate(LocalDate.of(2026, 12, 31))), layers),
                    "晚于基准日也算命中：判据是「不早于窗口左端」，不是「落在窗口内」");
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>()), null,
                    caseOf(c -> c.setTransactionDate(LocalDate.of(2026, 1, 1))), layers),
                    "基准日缺席时这一层不命中——它算不出来");
        }

        @Test
        @DisplayName("第 6 层（3 km）按球面距离判，含端点")
        void theDistanceLayerIncludesItsEndpoint() {
            List<QlzgCaseRecallLayer> layers = List.of(layer(6, "geo_location", "ST_DISTANCE_SPHERE", null, null, 3000));
            Map<String, Object> subject = new HashMap<>();
            subject.put("geo_location", Map.of("lng", 120.0D, "lat", 30.0D));

            assertEquals(List.of(6), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, geoCase(30.020D), layers), "2224 米");
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, geoCase(30.040D), layers), "4448 米");
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, new QlzgCaseDO(), layers), "案例没有经纬度");
        }

        @Test
        @DisplayName("🔴 层号缺失时用数组位置 + 1 兜底，而不是把这一层丢掉——丢掉会让「命中 3 层」这句话变成「命中 2 层」")
        void aMissingLayerNumberFallsBackToItsPosition() {
            QlzgCaseRecallLayer noNumber = layer(null, "orientation", "EQ", null, null, null);
            QlzgCaseRecallLayer numbered = layer(9, "decoration", "EQ", null, null, null);

            List<Integer> hits = QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>(Map.of("orientation", "南", "decoration", "精装"))),
                    BASE_DATE,
                    caseOf(c -> {
                        c.setOrientation("南");
                        c.setDecoration("精装");
                    }),
                    List.of(noNumber, numbered));

            assertEquals(List.of(1, 9), hits, "第一层没有 layer 键 → 用位置 1；第二层写了 9 → 用 9，然后整体升序");
        }

        @Test
        @DisplayName("空清单与 null 都返回空列表；算子不认识的层永远不命中（不抛）")
        void emptyAndUnknownInputsAreSafe() {
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>()), BASE_DATE, fullCase(), null));
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(new HashMap<>()), BASE_DATE, fullCase(), List.of()));

            QlzgCaseRecallLayer bogus = layer(1, "orientation", "NOT_AN_OP", null, null, null);
            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                    QlzgCaseRecallFacts.ofSubject(attrsOf("orientation", "南")), BASE_DATE,
                    caseOf(c -> c.setOrientation("南")), List.of(bogus)),
                    "认不出的算子返回不命中。🔴 这里刻意不抛：一条脏层配置不该让整个召回面板打不开，"
                            + "而「配置写错了」这件事由 QlzgCategoryServiceImpl 的解析校验负责报错");
        }

        @Test
        @DisplayName("🔴 阈值缺失的软层永远不命中，而不是「无阈值 = 不设限 = 全命中」")
        void aSoftLayerWithoutItsThresholdNeverHits() {
            Map<String, Object> subject = attrsOf("building_area", new BigDecimal("100.00"));
            QlzgCaseDO row = caseOf(c -> c.setBuildingArea(bd("100.00")));

            assertEquals(List.of(), QlzgCaseScorer.recallLayerHits(
                            QlzgCaseRecallFacts.ofSubject(subject), BASE_DATE, row,
                            List.of(layer(4, "building_area", "BETWEEN_RATIO", null, null, null))),
                    "面积一样、但没有 ratio 阈值 → 不命中。「全命中」会让评估师以为这一层生效了");
        }
    }

    // ==================== 兜底与容错 ====================

    @Nested
    @DisplayName("🔴 脏配置与脏数据不能让召回面板打不开")
    class Tolerance {

        @Test
        @DisplayName("一项没写 field：记 SKIP 与原因，不抛")
        void anItemWithoutFieldIsSkipped() {
            QlzgCaseScoreWeights weights = weightsOf(item(null, "没有 field 的项", null, null,
                    tier("EQ", null, "40")));

            QlzgCaseScorer.Scored scored = score(weights, new HashMap<>(), new QlzgCaseDO());

            assertScore("0", scored.score());
            assertTrue(detail(scored, null).get(QlzgCaseScorer.DETAIL_REASON).toString().contains("没写 field"));
        }

        @Test
        @DisplayName("一项一个档位都没有：记 SKIP 与原因，不抛")
        void anItemWithoutTiersIsSkipped() {
            QlzgCaseScoreWeights.Item noTiers = item("NO_TIERS", "没有档位", "orientation", null);
            noTiers.setTiers(null);
            QlzgCaseScoreWeights.Item emptyTiers = item("EMPTY_TIERS", "空档位", "orientation", null);
            emptyTiers.setTiers(List.of());

            QlzgCaseScorer.Scored scored = score(weightsOf(noTiers, emptyTiers), new HashMap<>(), new QlzgCaseDO());

            assertScore("0", scored.score());
            assertTrue(detail(scored, "NO_TIERS").get(QlzgCaseScorer.DETAIL_REASON).toString().contains("一个档位都没有"));
            assertTrue(detail(scored, "EMPTY_TIERS").get(QlzgCaseScorer.DETAIL_REASON).toString().contains("一个档位都没有"));
        }

        @Test
        @DisplayName("🔴 一个引擎不认识的事实键（build_year 而不是 built_year）落成一行 SKIP，而那句 SKIP 是【错的】——这正是 knownFactKeys() 校验存在的理由")
        void anUnknownFactKeyProducesAMisleadingSkip() {
            QlzgCaseScoreWeights weights = weightsOf(item("SAME_BUILT_YEAR", "建成年份相同", "build_year", null,
                    tier("EQ", null, "5")));

            QlzgCaseScorer.Scored scored = score(weights, attrsOf("build_year", "2015"),
                    caseOf(c -> c.setBuiltYear(2015)));

            assertScore("0", scored.score());
            String reason = detail(scored, "SAME_BUILT_YEAR").get(QlzgCaseScorer.DETAIL_REASON).toString();
            assertTrue(reason.contains("没法比"), "实际「" + reason + "」");
            // 🔴 这一条不是在验一个正确的行为，是在**记录**一个错误的行为：
            //    明明两侧都填了 2015，reason 却说「没法比」——因为引擎压根不认识 build_year 这个键，
            //    两侧都不会翻译它。评估师照着这句去补标的属性，永远补不好。
            //    所以 QlzgCaseRecallServiceImpl#validateFactKeys 要在召回之前把它拦成一条报错。
            assertTrue(reason.contains("标的"), "而它把锅甩给了标的");
        }

        @Test
        @DisplayName("knownFactKeys() 与 subjectFactKeys() 的差集恰好是那四个只在案例侧存在的键")
        void theTwoKeyListsDifferByExactlyTheCaseSideOnlyKeys() {
            List<String> known = QlzgCaseRecallFacts.knownFactKeys();
            List<String> subjectSide = QlzgCaseRecallFacts.subjectFactKeys();

            assertEquals(14, known.size());
            assertEquals(10, subjectSide.size());
            assertTrue(known.containsAll(subjectSide), "标的侧的键必须都是已知键");

            List<String> caseSideOnly = new ArrayList<>(known);
            caseSideOnly.removeAll(subjectSide);
            assertEquals(List.of(QlzgCaseRecallFacts.TRANSACTION_DATE, QlzgCaseRecallFacts.PRICE_RESTORED,
                    QlzgCaseRecallFacts.IS_VERIFIED, QlzgCaseRecallFacts.SOURCE_TYPE), caseSideOnly);
        }

        @Test
        @DisplayName("🔴 labelOf 覆盖全部 14 个事实键，且认不出的键回落成键名本身（不是 null、不是空串）")
        void everyFactKeyHasALabel() {
            for (String key : QlzgCaseRecallFacts.knownFactKeys()) {
                String label = QlzgCaseRecallFacts.labelOf(key);
                assertNotNull(label, key);
                assertFalse(label.isBlank(), key);
                assertNotEquals(key, label, "键「" + key + "」还没有中文名，召回面板上会直接显示 snake_case");
            }
            assertEquals("built_year", QlzgCaseRecallFacts.labelOf("built_year"), "认不出的键原样返回");
            assertNull(QlzgCaseRecallFacts.labelOf(null));
        }

        @Test
        @DisplayName("权重表为 null 时返回一份空明细与 0 分，不抛")
        void nullWeightsProduceAnEmptyDetail() {
            QlzgCaseScorer.Scored scored = QlzgCaseScorer.score(
                    QlzgCaseRecallFacts.ofSubject(fullSubjectAttrs()), BASE_DATE, fullCase(), null);

            assertScore("0", scored.score());
            assertEquals(List.of(), items(scored));
            assertScore("0", scored.scoreDetail().get(QlzgCaseScorer.DETAIL_TOTAL_MAX));
        }

        @Test
        @DisplayName("🔴 numberValue() 走 number.toString()：JSON 里的 0.30 被 Jackson 读成 Double，doubleValue() 会让刚好 30% 的案例掉档")
        void numberValueNeverGoesThroughDoubleValue() {
            QlzgCaseScoreWeights.Tier tier = tier("LE_RATIO", 0.30D, "3");

            assertEquals("0.3", tier.numberValue().toString(),
                    "new BigDecimal(0.30) 会得到 0.29999999999999998889776975374843…");
            assertTrue(new BigDecimal("100.00").multiply(tier.numberValue()).compareTo(bd("30.00")) >= 0,
                    "100 × 阈值必须 ≥ 30，否则一个刚好差 30% 的案例会掉到下一档");

            // 🔴 三种写法在 compareTo 下是同一个数，而 toString 各不相同：
            //    Double 那一支走 Double.toString(0.30) = "0.3"（scale 1），
            //    String 与 BigDecimal 那两支都留着字面上的 scale 2 → "0.30"。
            //    所以【判据】只能用 compareTo，toString 只出现在 describe() 里（那里先 stripTrailingZeros）。
            assertEquals("0.30", tier("LE_RATIO", "0.30", "3").numberValue().toString(),
                    "new BigDecimal(text) 保留字面 scale，尾随的 0 不会掉");
            assertEquals("0.30", tier("LE_RATIO", bd("0.30"), "3").numberValue().toString(),
                    "BigDecimal 那一支是【原样返回】");
            for (Object shape : List.of(0.30D, "0.30", bd("0.30"), " 0.30 ", 0.3F)) {
                BigDecimal value = tier("LE_RATIO", shape, "3").numberValue();
                assertNotNull(value, shape + " 应被认成数");
                assertTrue(value.compareTo(bd("0.3")) == 0, shape + " 与 0.3 在 compareTo 下相等");
                assertTrue(new BigDecimal("100.00").multiply(value).compareTo(bd("30.00")) >= 0,
                        shape + "：100 × 阈值必须 ≥ 30，否则一个刚好差 30% 的案例会掉到下一档");
            }
            assertNull(tier("LE_RATIO", List.of("API"), "3").numberValue(),
                    "🔴 IN 那一档的清单当数读会得到 null，而不是抛——调用方拿到 null 就记 SKIP");
            assertNull(tier("LE_RATIO", "不是数", "3").numberValue());
            assertNull(tier("LE_RATIO", null, "3").numberValue());
        }

        @Test
        @DisplayName("describe() 把「命中了哪一档」压成一句话——score_detail 要在 30 年后被人直接读")
        void describeRendersOneReadableString() {
            assertEquals("EQ", tier("EQ", null, "40").describe());
            assertEquals("ELSE", tier("ELSE", null, "0").describe());
            assertEquals("LE_DAYS≤90", tier("LE_DAYS", 90, "20").describe());
            assertEquals("LE_RATIO≤0.1", tier("LE_RATIO", 0.10D, "15").describe(), "尾随的 0 要去掉");
            assertEquals("LE_METERS≤1000", tier("LE_METERS", 1000, "15").describe());
            assertEquals("IN API|DISCLOSURE", tier("IN", List.of("API", "DISCLOSURE"), "8").describe());
            assertEquals("", tier(null, null, "8").describe(), "when 缺失时给空串，不给 null");
        }

        @Test
        @DisplayName("🔴 有效单价【永远不读 unit_price 那一列】：还原价非空时由还原价算，否则由成交价算")
        void effectiveUnitPriceNeverReadsTheStoredUnitPrice() {
            QlzgCaseDO row = new QlzgCaseDO();
            row.setTransactionPrice(bd("3000000"));
            row.setBuildingArea(bd("100"));
            row.setUnitPrice(bd("30000"));          // 🔴 库里存着，但它是【合同价】的单价
            row.setRealPriceRestored(bd("3800000")); // 还原后的真实成交价

            assertEquals(0, bd("38000.00").compareTo(QlzgCaseRecallFacts.effectiveUnitPrice(row)),
                    "🔴 必须是 38000 而不是库里那个 30000。读 unit_price 的话整套 §1.4 配套 ② 就白做了："
                            + "库里明明登记了真实价，算出来的还是做低后的那个，而结果是**系统性低估**");
            assertEquals(0, bd("3800000").compareTo(QlzgCaseRecallFacts.effectiveTransactionPrice(row)),
                    "总价与单价必须同源，否则卡片上「38000 元/㎡ × 100 ㎡」与「300 万」会同时对着评估师");
        }

        @Test
        @DisplayName("没有还原价时，有效单价回落到成交价；两者都由建筑面积算")
        void effectiveUnitPriceFallsBackToTheContractPrice() {
            QlzgCaseDO row = new QlzgCaseDO();
            row.setTransactionPrice(bd("3000000"));
            row.setBuildingArea(bd("100"));
            row.setUnitPrice(bd("99999")); // 就算它是个荒唐的数也不该被读到

            assertEquals(0, bd("30000.00").compareTo(QlzgCaseRecallFacts.effectiveUnitPrice(row)));
            assertEquals(0, bd("3000000").compareTo(QlzgCaseRecallFacts.effectiveTransactionPrice(row)));
        }

        @Test
        @DisplayName("🔴 建筑面积缺失或非正时有效单价返回 null，不是 0：0 元/㎡ 会被当成一个真实的单价")
        void effectiveUnitPriceIsNullWhenItCannotBeComputed() {
            QlzgCaseDO noArea = new QlzgCaseDO();
            noArea.setTransactionPrice(bd("3000000"));
            assertNull(QlzgCaseRecallFacts.effectiveUnitPrice(noArea));

            QlzgCaseDO zeroArea = new QlzgCaseDO();
            zeroArea.setTransactionPrice(bd("3000000"));
            zeroArea.setBuildingArea(BigDecimal.ZERO);
            assertNull(QlzgCaseRecallFacts.effectiveUnitPrice(zeroArea));

            QlzgCaseDO negativeArea = new QlzgCaseDO();
            negativeArea.setTransactionPrice(bd("3000000"));
            negativeArea.setBuildingArea(bd("-100"));
            assertNull(QlzgCaseRecallFacts.effectiveUnitPrice(negativeArea));

            QlzgCaseDO noPrice = new QlzgCaseDO();
            noPrice.setBuildingArea(bd("100"));
            assertNull(QlzgCaseRecallFacts.effectiveUnitPrice(noPrice));

            assertNull(QlzgCaseRecallFacts.effectiveUnitPrice(null));
            assertNull(QlzgCaseRecallFacts.effectiveTransactionPrice(null));
        }

        @Test
        @DisplayName("🔴 非正数的面积/经纬度整个键缺席：面积 0 会让比例档的分母为 0，而 compareTo 不抛、只会得到一个错档")
        void nonPositiveMeasurementsAreDropped() {
            QlzgCaseRecallFacts facts = QlzgCaseRecallFacts.ofSubject(new HashMap<>(Map.of(
                    "building_area", BigDecimal.ZERO)));
            assertNull(facts.decimal(QlzgCaseRecallFacts.BUILDING_AREA));

            QlzgCaseRecallFacts negative = QlzgCaseRecallFacts.ofSubject(new HashMap<>(Map.of(
                    "building_area", bd("-88.5"))));
            assertNull(negative.decimal(QlzgCaseRecallFacts.BUILDING_AREA));
        }

        @Test
        @DisplayName("🔴 标的属性里的面积是 Double 89.5 时，走 number.toString() 得到精确的 89.5，不是 89.50000000000000710542735760100185871124267578125")
        void aDoubleAreaFromTheJsonColumnStaysExact() {
            QlzgCaseRecallFacts facts = QlzgCaseRecallFacts.ofSubject(new HashMap<>(Map.of(
                    "building_area", 89.5D)));

            assertEquals("89.5", facts.decimal(QlzgCaseRecallFacts.BUILDING_AREA).toString());
        }

        @Test
        @DisplayName("🔴 三个命名空间：案例侧的列叫 purpose / location，事实键叫 usage / geo_location——读列名会让这两项永远 0 分")
        void theCaseSideColumnsAreTranslatedIntoFactKeys() {
            QlzgCaseDO row = new QlzgCaseDO();
            row.setPurpose("住宅");
            row.setLocation(Map.of("lng", 120.0D, "lat", 30.0D));

            QlzgCaseRecallFacts facts = QlzgCaseRecallFacts.ofCase(row);

            assertEquals("住宅", facts.text(QlzgCaseRecallFacts.USAGE), "列 purpose → 事实键 usage");
            assertNotNull(facts.geo(QlzgCaseRecallFacts.GEO_LOCATION), "列 location → 事实键 geo_location");
            assertNull(facts.text("purpose"), "🔴 打分器不认识列名，所以这个键必须【不存在】");
            assertNull(facts.geo("location"));

            // 🔴 后果就是这两项恒 0：把 field 写成列名的话
            QlzgCaseScoreWeights byColumnName = weightsOf(
                    item("USAGE_BY_COLUMN", "用途", "purpose", null, tier("EQ", null, "5")));
            assertScore("0", score(byColumnName, attrsOf("usage", "住宅"), row),
                    "field 写成列名 purpose 时，案例侧读不到 → 这一项恒 0 分、不报错");
            QlzgCaseScoreWeights byFactKey = weightsOf(
                    item("USAGE_BY_FACT_KEY", "用途", "usage", null, tier("EQ", null, "5")));
            assertScore("5", score(byFactKey, attrsOf("usage", "住宅"), row), "写成事实键 usage 才对");
        }

        @Test
        @DisplayName("标的属性为 null / 空、案例行为 null 都能安全造出一份空事实袋")
        void emptyInputsProduceEmptyFactBags() {
            assertNull(QlzgCaseRecallFacts.ofSubject(null).text(QlzgCaseRecallFacts.COMMUNITY_NAME));
            assertFalse(QlzgCaseRecallFacts.ofSubject(null).has(QlzgCaseRecallFacts.COMMUNITY_NAME),
                    "空袋连键都不该有，不是有键值为 null");
            assertNull(QlzgCaseRecallFacts.ofSubject(new HashMap<>()).text(QlzgCaseRecallFacts.COMMUNITY_NAME));
            assertNull(QlzgCaseRecallFacts.ofCase(null).text(QlzgCaseRecallFacts.SOURCE_TYPE));
            // 🔴 null 行走的是「整袋都空」：ofCase 的第一句就是 if (row == null) return facts;
            assertNull(QlzgCaseRecallFacts.ofCase(null).bool(QlzgCaseRecallFacts.IS_VERIFIED),
                    "null 行的事实袋是空的，is_verified 这个键压根不存在");
            // 🔴 但一行「存在却什么都没填」的案例不一样：IS_VERIFIED 是【无条件】放进袋的
            //    （值是 VERIFIED_YES.equals(is_verified)，null 就是 false），
            //    所以空行在这一项记的是「不成立、0 分」而不是「没法比、SKIP」。
            //    这两种零分在 score_detail 里要分得开，见 ThreeKindsOfZero 那组。
            QlzgCaseRecallFacts blankRow = QlzgCaseRecallFacts.ofCase(new QlzgCaseDO());
            assertTrue(blankRow.has(QlzgCaseRecallFacts.IS_VERIFIED), "空行也有这个键");
            assertFalse(blankRow.bool(QlzgCaseRecallFacts.IS_VERIFIED));
            assertFalse(blankRow.bool(QlzgCaseRecallFacts.PRICE_RESTORED), "还原价为 null 同理");
            assertNull(blankRow.text(QlzgCaseRecallFacts.USAGE), "文本类事实缺席就该是 null");
            assertNull(blankRow.decimal(QlzgCaseRecallFacts.BUILDING_AREA));
            assertNull(blankRow.geo(QlzgCaseRecallFacts.GEO_LOCATION), "认不出经纬度时绝不回落成 (0,0)");
        }
    }

    // ==================== 夹具 ====================

    /**
     * §11.2.4 的十二项，逐字对着脚本 06 第 622–671 行搬
     *
     * <p>🔴 阈值刻意写成 {@code Double}：JSON 里的 {@code 0.30} 被 Jackson 读成
     * {@code Double}（{@code value} 声明为 {@code Object}，没开
     * {@code USE_BIG_DECIMAL_FOR_FLOATS}），所以 {@code Double} 才是<b>真实</b>的形状。
     * 写成 {@code BigDecimal} 会让 {@code numberValue()} 那条 {@code toString()} 路径
     * 永远不被执行 —— 而那条路径正是「刚好 30% 不掉档」的保障。
     */
    private static QlzgCaseScoreWeights seedWeights() {
        return weightsOf(
                item("SAME_COMMUNITY", "同小区", "community_name", "同小区是最强可比性信号",
                        tier("EQ", null, "40")),
                item("SAME_DISTRICT", "辖区相同", "district_code", "硬过滤已保证，此处为区分同区不同片",
                        tier("EQ", null, "20")),
                dateDiffItem(),
                areaDiffItem(0.10D, 0.20D, 0.30D),
                item("DISTANCE", "空间距离", "geo_location", null,
                        tier("LE_METERS", 1000, "15"),
                        tier("LE_METERS", 2000, "10"),
                        tier("LE_METERS", 3000, "5"),
                        tier("ELSE", null, "0")),
                item("SAME_ORIENTATION", "朝向相同", "orientation", null, tier("EQ", null, "5")),
                item("SAME_DECORATION", "装修相同", "decoration", null, tier("EQ", null, "5")),
                item("SAME_FLOOR_BAND", "楼层段相同", "floor_band", "楼层段 = 低/中/高", tier("EQ", null, "5")),
                item("SAME_RIGHT_TYPE", "权利性质相同", "right_type", "硬过滤已保证", tier("EQ", null, "10")),
                item("PRICE_RESTORED", "做低已还原", "price_restored", "§1.4 配套 ②", tier("NOT_NULL", null, "5")),
                item("IS_VERIFIED", "已核实", "is_verified", null, tier("TRUE", null, "10")),
                item("SOURCE_QUALITY", "来源可靠", "source_type", "MANUAL 不在这一档",
                        tier("IN", List.of("API", "DISCLOSURE"), "8")));
    }

    private static QlzgCaseScoreWeights.Item dateDiffItem() {
        return item("DATE_DIFF", "时点差", "transaction_date", null,
                tier("LE_DAYS", 90, "20"),
                tier("LE_DAYS", 180, "12"),
                tier("LE_DAYS", 365, "5"),
                tier("ELSE", null, "0"));
    }

    private static QlzgCaseScoreWeights.Item areaDiffItem(Object... limits) {
        List<QlzgCaseScoreWeights.Tier> tiers = new ArrayList<>();
        String[] scores = {"15", "8", "3"};
        for (int index = 0; index < limits.length; index++) {
            tiers.add(tier("LE_RATIO", limits[index], scores[index]));
        }
        tiers.add(tier("ELSE", null, "0"));
        return item("AREA_DIFF", "面积差", "building_area", null, tiers.toArray(new QlzgCaseScoreWeights.Tier[0]));
    }

    /** §11.2.1 的六层，逐字对着脚本 06 第 603–616 行搬 */
    private static List<QlzgCaseRecallLayer> seedLayers() {
        return List.of(
                layer(1, "district_code", "EQ", null, null, null),
                layer(2, "usage", "EQ", null, null, null),
                layer(3, "right_type", "EQ", null, null, null),
                layer(4, "building_area", "BETWEEN_RATIO", 0.30D, null, null),
                layer(5, "transaction_date", "GE_MONTHS_BEFORE_BASE", null, 12, null),
                layer(6, "geo_location", "ST_DISTANCE_SPHERE", null, null, 3000));
    }

    private static QlzgCaseRecallLayer layer(Integer number, String field, String op,
                                             Double ratio, Integer months, Integer meters) {
        QlzgCaseRecallLayer layer = new QlzgCaseRecallLayer();
        layer.setLayer(number);
        layer.setField(field);
        layer.setOp(op);
        layer.setHard(number != null && number <= 3);
        if (ratio != null) {
            layer.setRatio(BigDecimal.valueOf(ratio));
        }
        layer.setMonths(months);
        layer.setMeters(meters);
        return layer;
    }

    private static QlzgCaseScoreWeights weightsOf(QlzgCaseScoreWeights.Item... items) {
        QlzgCaseScoreWeights weights = new QlzgCaseScoreWeights();
        weights.setItems(new ArrayList<>(List.of(items)));
        weights.setTotalMax(QlzgCaseScorer.declaredTotalMax(weights));
        return weights;
    }

    private static QlzgCaseScoreWeights.Item item(String code, String label, String field, String note,
                                                  QlzgCaseScoreWeights.Tier... tiers) {
        QlzgCaseScoreWeights.Item item = new QlzgCaseScoreWeights.Item();
        item.setCode(code);
        item.setLabel(label);
        item.setField(field);
        item.setNote(note);
        item.setTiers(new ArrayList<>(List.of(tiers)));
        return item;
    }

    private static QlzgCaseScoreWeights.Tier tier(String when, Object value, String score) {
        QlzgCaseScoreWeights.Tier tier = new QlzgCaseScoreWeights.Tier();
        tier.setWhen(when);
        tier.setValue(value);
        tier.setScore(score != null ? new BigDecimal(score) : null);
        return tier;
    }

    /** 标的属性齐全的一份：小区、辖区、用途、权利性质、面积、经纬度、朝向、装修、楼层 */
    private static Map<String, Object> fullSubjectAttrs() {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("community_name", "万科城市花园");
        attrs.put("city_code", "330100");
        attrs.put("district_code", "330106");
        attrs.put("usage", "住宅");
        attrs.put("right_type", "出让");
        attrs.put("building_area", new BigDecimal("100.00"));
        attrs.put("geo_location", Map.of("lng", 120.0D, "lat", 30.0D));
        attrs.put("orientation", "南");
        attrs.put("decoration", "精装");
        attrs.put("floor_no", 6);
        attrs.put("total_floor", 18);
        return attrs;
    }

    /** 与 {@link #fullSubjectAttrs()} 处处相同的案例，成交日刚好 90 天、距离 556 米 */
    private static QlzgCaseDO fullCase() {
        return caseOf(c -> {
            c.setId(1024L);
            c.setCommunityName("万科城市花园");
            c.setCityCode("330100");
            c.setDistrictCode("330106");
            c.setPurpose("住宅");
            c.setRightType("出让");
            c.setBuildingArea(bd("100.00"));
            c.setLocation(Map.of("lng", 120.0D, "lat", 30.005D));
            c.setOrientation("南");
            c.setDecoration("精装");
            c.setFloorInfo("5/18");
            c.setTransactionDate(LocalDate.of(2026, 4, 1));
            c.setTransactionPrice(bd("3800000"));
            c.setRealPriceRestored(bd("3800000"));
            c.setRestoreReason("合同价做低，按中介成交价还原");
            c.setIsVerified(1);
            c.setSourceType("API");
        });
    }

    /**
     * 与 {@link #fullCase()} <b>同一份事实</b>，但它是人工录入的：未核实、来源 MANUAL
     *
     * <p>🔴 刻意<b>保留</b>还原价（{@code realPriceRestored}）：
     * 「人工录入的案例拿不满 158」这句话要成立的，只有 {@code IS_VERIFIED}(+10) 与
     * {@code SOURCE_QUALITY}(+8) 两项 —— 它们是<b>结构性</b>拿不到的
     * （MVP 期没有任何接口能把 {@code is_verified} 改成 1，{@code MANUAL} 也刻意不在那一档里）。
     * 而 {@code PRICE_RESTORED}(+5) <b>不是</b>结构性的：评估师录一条「合同价做低、
     * 按中介成交价还原」的案例，正是 §1.4 配套 ② 要鼓励的动作。
     * 把它也抹掉，那 140 就变成 135，而 135 是一个<b>没有任何一处文档写过</b>的数 ——
     * 于是「得分率 140/158 = 88.6% < 90%」这条给 I3 / I5 的硬约定会被悄悄改成 85.4%，
     * 结论虽然还是「90% 的闸会挡掉每一条手动案例」，但依据变了、而且没人会发现。
     * 还原价为 null 时这一项记 0 分，另有 {@code priceRestoredIsANotNullTest} 单独钉。
     */
    private static QlzgCaseDO manualCase() {
        QlzgCaseDO row = fullCase();
        row.setSourceType("MANUAL");
        row.setIsVerified(0);
        return row;
    }

    private static QlzgCaseDO caseOf(java.util.function.Consumer<QlzgCaseDO> customiser) {
        QlzgCaseDO row = new QlzgCaseDO();
        customiser.accept(row);
        return row;
    }

    private static QlzgCaseDO geoCase(double lat) {
        return caseOf(c -> c.setLocation(Map.of("lng", 120.0D, "lat", lat)));
    }

    private static Map<String, Object> attrsOf(String key, Object value) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put(key, value);
        return attrs;
    }

    private static QlzgCaseScorer.Scored score(QlzgCaseScoreWeights weights, Map<String, Object> subjectAttrs,
                                               QlzgCaseDO row) {
        return QlzgCaseScorer.score(QlzgCaseRecallFacts.ofSubject(subjectAttrs), BASE_DATE, row, weights);
    }

    private static QlzgCaseScorer.Scored scoreOn(QlzgCaseScoreWeights weights, LocalDate transactionDate) {
        return score(weights, new HashMap<>(), caseOf(c -> c.setTransactionDate(transactionDate)));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(QlzgCaseScorer.Scored scored) {
        return (List<Map<String, Object>>) scored.scoreDetail().get(QlzgCaseScorer.DETAIL_ITEMS);
    }

    private static Map<String, Object> detail(QlzgCaseScorer.Scored scored, String code) {
        for (Map<String, Object> detail : items(scored)) {
            Object item = detail.get(QlzgCaseScorer.DETAIL_ITEM);
            if (item == null ? code == null : item.equals(code)) {
                return detail;
            }
        }
        throw new AssertionError("score_detail 里没有项码「" + code + "」，实际有 "
                + items(scored).stream().map(d -> d.get(QlzgCaseScorer.DETAIL_ITEM)).toList());
    }

    /**
     * 🔴 收 {@code Scored} 的重载必须单独写一份，不能只靠 {@code Object} 那个兜住
     *
     * <p>{@code Object} 那一支对认不出的类型走 {@code new BigDecimal(actual.toString())}，
     * 而一个 {@code Scored} record 的 {@code toString()} 是
     * {@code Scored[score=40, scoreDetail={…}]} —— 它<b>会抛</b>
     * {@code NumberFormatException: Character array is missing "e" notation exponential mark.}，
     * 而不是断言失败。本文件第一版就是这么写崩的：一次跑出 11 个 ERROR、
     * 报错信息指向 {@code BigDecimal} 的解析器，看着像打分器算出了什么怪东西，
     * 实际是测试自己的重载缺了一个。
     */
    private static void assertScore(String expected, QlzgCaseScorer.Scored scored) {
        assertScore(expected, scored, null);
    }

    private static void assertScore(String expected, QlzgCaseScorer.Scored scored, String message) {
        assertNotNull(scored, (message != null ? message + "：" : "") + "打分结果不该是 null");
        assertScore(expected, scored.score(), message);
    }

    private static void assertScore(String expected, Object actual) {
        assertScore(expected, actual, null);
    }

    /**
     * 🔴 分数一律用 {@code compareTo} 比而不是 {@code equals}：
     * {@code BigDecimal#equals} 连 scale 一起比，于是 {@code new BigDecimal("15")}
     * 与 {@code new BigDecimal("15.00")}（十二项里 {@code SAME_COMMUNITY} 的
     * {@code +40} 与 {@code FLOOR_BAND} 的 {@code +5} 累加出来的那个 scale）不相等。
     * 用 {@code equals} 的话，本文件里大半的断言会因为一个<b>无意义的</b> scale 差异变红，
     * 而排查的人会去改打分器 —— 那才是真危险：他会顺手 {@code setScale(0)}，
     * 于是「面积差 +3.5」这种小数分被抹掉。
     */
    private static void assertScore(String expected, Object actual, String message) {
        assertNotNull(actual, (message != null ? message + "：" : "") + "分数不该是 null");
        BigDecimal value = actual instanceof BigDecimal decimal ? decimal : new BigDecimal(actual.toString());
        assertEquals(0, new BigDecimal(expected).compareTo(value),
                (message != null ? message + "：" : "") + "期望 " + expected + " 分，实际 " + value.toPlainString());
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

}
