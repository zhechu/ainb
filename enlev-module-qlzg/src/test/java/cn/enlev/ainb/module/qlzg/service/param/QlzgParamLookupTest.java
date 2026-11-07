package cn.enlev.ainb.module.qlzg.service.param;

import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamDO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgParamLookup} 的单元测试 —— §11.3.1 四维回退查参
 *
 * <h3>🔴 本测试文件里最要紧的一条是「降级顺序」那一组</h3>
 * 见 {@link DegradationOrder}。排错优先级的表现是
 * 「明明录了西湖区的资本化率，测算却用了杭州市的」——
 * 两个数都是合法的、报告上都会渲染、R36 还会判它「有依据」，
 * <b>没有任何一处会报错</b>。这类 bug 只能靠脱离数据库的用例抓，
 * 这也是 {@link QlzgParamLookup} 被抽成一个纯类的全部理由。
 *
 * <h3>🔴 {@link VersionTiebreak#varcharVersionIsLexicographic()} 钉的是一个<b>已知的坑</b></h3>
 * {@code version_no} 是 {@code varchar(32)}，所以「取最新版」是字典序，
 * {@code "9" > "10"}。这条用例<b>不是</b>在说这个行为对 ——
 * 它是在说：谁哪天把它「修」成数字比较，这条用例就会红，
 * 而他会在红之前先读到 {@code QlzgParamDO#versionNo} 那段注释，
 * 知道政府文件号的写法不归我们定。
 * 🔴 钉住一个已知的坑比假装它不存在有用：不钉的话，
 * 「修」它的人会得到一次全绿的构建和一个在真实数据上翻转的选择。
 *
 * <h3>🔴 确定性是被<b>证明</b>的，不是被声称的</h3>
 * 见 {@link Determinism}。D5 的验收是「同输入两次跑结果 bit 级一致」，
 * 而查参是测算的<b>第一步</b> —— 这一步不确定，后面再确定也没用。
 * 所以这里比的是两次结果的<b>字符串形式</b>（{@code fallbackPath} 逐字符相等），
 * 不只是「两次命中的 id 相同」：路径文本要原样写进
 * {@code qlzg_provenance.locator}，而那份文本三年内会被读很多次。
 *
 * @author 走进新时代
 */
class QlzgParamLookupTest {

    private static final String KEY = "capitalization_rate";
    private static final String CATEGORY = "RESIDENTIAL_MORTGAGE";
    private static final String INDUSTRY = "I71";
    private static final LocalDate BASE_DATE = LocalDate.of(2026, 1, 1);

    // =========================================================================
    // 辖区回退阶梯
    // =========================================================================

    @Nested
    @DisplayName("辖区回退阶梯：区县 → 市 → 省 → 全国")
    class RegionLadder {

        @Test
        @DisplayName("区县级码展开成四级")
        void districtCodeExpandsToFourLevels() {
            assertEquals(List.of("330106", "330100", "330000", "000000"),
                    QlzgParamLookup.regionLadder("330106"));
        }

        @Test
        @DisplayName("市级码去重成三级——不去重的话路径文本会渲染出「330100 → 330100」")
        void cityCodeDeduplicates() {
            assertEquals(List.of("330100", "330000", "000000"),
                    QlzgParamLookup.regionLadder("330100"));
        }

        @Test
        @DisplayName("省级码去重成两级")
        void provinceCodeDeduplicates() {
            assertEquals(List.of("330000", "000000"),
                    QlzgParamLookup.regionLadder("330000"));
        }

        @Test
        @DisplayName("全国码只有一级")
        void nationalCodeIsSingleLevel() {
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder("000000"));
        }

        @Test
        @DisplayName("空码只剩全国那一级")
        void blankCodeFallsBackToNationalOnly() {
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder(null));
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder(""));
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder("   "));
        }

        @Test
        @DisplayName("🔴 非法码不参与回退——截前两级会得到两个不存在的行政级别")
        void malformedCodeIsExcluded() {
            // 5 位
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder("33010"));
            // 7 位
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder("3301060"));
            // 含字母
            assertEquals(List.of("000000"), QlzgParamLookup.regionLadder("33010A"));
        }

        @Test
        @DisplayName("阶梯恒非空且末项恒为全国——调用方靠这个前提决定要不要发 SQL")
        void ladderIsNeverEmpty() {
            for (String input : new String[]{null, "", "330106", "330100", "330000", "000000", "x"}) {
                List<String> ladder = QlzgParamLookup.regionLadder(input);
                assertFalse(ladder.isEmpty(), "阶梯不得为空，输入=" + input);
                assertEquals("000000", ladder.get(ladder.size() - 1), "末项恒为全国，输入=" + input);
            }
        }

    }

    // =========================================================================
    // 降级顺序（🔴 本文件最要紧的一组）
    // =========================================================================

    @Nested
    @DisplayName("🔴 降级顺序：品类 > 行业 > 辖区（取自脚本 03:703 的列注释）")
    class DegradationOrder {

        @Test
        @DisplayName("辖区精确 > 辖区市级：最具体的一级赢")
        void moreSpecificRegionWins() {
            QlzgParamDO district = row(1L, CATEGORY, "330106", INDUSTRY);
            QlzgParamDO city = row(2L, CATEGORY, "330100", INDUSTRY);
            QlzgParamLookup.Result result = rank(List.of(city, district), List.of("330106", "330100", "000000"));
            assertSame(district, result.param());
        }

        @Test
        @DisplayName("🔴 行业精确 + 辖区全国 > 行业全行业 + 辖区精确——辖区是最先被降级的那一维")
        void industryBeatsRegion() {
            // 这一条是「先降辖区」的直接后果：宁可要「全国 + 本行业」，
            // 也不要「西湖区 + 全行业」。它在实务上有争议，但口径是脚本 03 定的
            QlzgParamDO nationalWithIndustry = row(1L, CATEGORY, "000000", INDUSTRY);
            QlzgParamDO districtAllIndustry = row(2L, CATEGORY, "330106", null);
            QlzgParamLookup.Result result =
                    rank(List.of(districtAllIndustry, nationalWithIndustry),
                            List.of("330106", "330100", "330000", "000000"));
            assertSame(nationalWithIndustry, result.param(),
                    "行业具体度（10 分）必须压过辖区具体度（最多 3 分）");
        }

        @Test
        @DisplayName("🔴 品类精确 + 全国全行业 > 品类通用 + 本行业本辖区——品类是最后被降级的那一维")
        void categoryBeatsEverythingElse() {
            QlzgParamDO exactCategoryOnly = row(1L, CATEGORY, "000000", null);
            QlzgParamDO genericCategoryButSpecificRest = row(2L, null, "330106", INDUSTRY);
            QlzgParamLookup.Result result =
                    rank(List.of(genericCategoryButSpecificRest, exactCategoryOnly),
                            List.of("330106", "330100", "330000", "000000"));
            assertSame(exactCategoryOnly, result.param(),
                    "品类具体度（100 分）必须压过行业 + 辖区之和（最多 13 分）");
        }

        @Test
        @DisplayName("🔴 三档权重互不重叠：紧凑取值会让优先级退化成「谁先入库谁赢」")
        void weightsDoNotOverlap() {
            // 「品类通用 + 行业精确 + 辖区精确」= 0 + 10 + 3 = 13
            // 「品类精确 + 行业通用 + 辖区全国」= 100 + 0 + 0 = 100
            // 若权重写成 3/2/1，两者会是 0+2+1=3 与 3+0+0=3 —— 相等，于是由 id 决定
            QlzgParamDO lowCategoryHighRest = row(9L, null, "330106", INDUSTRY);
            QlzgParamDO highCategoryLowRest = row(1L, CATEGORY, "000000", null);
            // 🔴 故意让 id 大的那一条是「应当输」的那一条：
            //    同分时 id DESC 会让它赢，所以这条用例只有在权重不重叠时才绿
            QlzgParamLookup.Result result =
                    rank(List.of(lowCategoryHighRest, highCategoryLowRest),
                            List.of("330106", "330100", "330000", "000000"));
            assertSame(highCategoryLowRest, result.param());
        }

        @Test
        @DisplayName("请求没给行业时，行业精确的行不得加分（否则「不限行业」的查询会偏向某个行业）")
        void industryPointsRequireRequestedIndustry() {
            // 🔴 id 的分配是这条用例的关键：带着行业的那一条 id 更小。
            //    两行同具体度时 tiebreak 是 id DESC，所以赢家必然是 id 大的 withoutIndustry。
            //    若「行业精确」错误地加了分，赢家会翻转成 withIndustry —— 这条用例就红了
            QlzgParamDO withIndustry = row(1L, CATEGORY, "330106", INDUSTRY);
            QlzgParamDO withoutIndustry = row(2L, CATEGORY, "330106", null);
            QlzgParamLookup.Result result = QlzgParamLookup.rank(
                    List.of(withIndustry, withoutIndustry), CATEGORY, null,
                    List.of("330106", "000000"), BASE_DATE);
            assertSame(withoutIndustry, result.param(),
                    "请求没给行业码时，行上填没填行业不构成具体度差异");
            assertEquals(2, result.matchedCount(), "两行同具体度，必须报出歧义");
        }

    }

    // =========================================================================
    // 版本 / 时点 tiebreak
    // =========================================================================

    @Nested
    @DisplayName("同具体度之内：版本最新 → 生效日最晚 → id 最大")
    class VersionTiebreak {

        @Test
        @DisplayName("版本号字典序大者赢")
        void laterVersionWins() {
            QlzgParamDO v2023 = row(1L, CATEGORY, "330106", INDUSTRY);
            v2023.setVersionNo("2023版");
            QlzgParamDO v2024 = row(2L, CATEGORY, "330106", INDUSTRY);
            v2024.setVersionNo("2024版");
            assertSame(v2024, rank(List.of(v2023, v2024), ladder()).param());
            // 🔴 换序再跑一次：排序不得依赖入参顺序
            assertSame(v2024, rank(List.of(v2024, v2023), ladder()).param());
        }

        @Test
        @DisplayName("🔴🔴 版本号是 varchar，「9」大于「10」——这条钉的是已知的坑，不是正确行为")
        void varcharVersionIsLexicographic() {
            QlzgParamDO v9 = row(1L, CATEGORY, "330106", INDUSTRY);
            v9.setVersionNo("9");
            QlzgParamDO v10 = row(2L, CATEGORY, "330106", INDUSTRY);
            v10.setVersionNo("10");
            QlzgParamLookup.Result result = rank(List.of(v9, v10), ladder());
            assertSame(v9, result.param(),
                    "字典序下 \"9\" > \"10\"。要改这个行为，先读 QlzgParamDO#versionNo 的注释："
                            + "政府文件号的写法不归我们定，录入侧的纪律是版本号等宽");
        }

        @Test
        @DisplayName("🔴 未填版本号的行排在最后——nullsFirst 编译得过、语义反了，只有这条能抓")
        void nullVersionSortsLast() {
            QlzgParamDO noVersion = row(9L, CATEGORY, "330106", INDUSTRY);
            noVersion.setVersionNo(null);
            QlzgParamDO withVersion = row(1L, CATEGORY, "330106", INDUSTRY);
            withVersion.setVersionNo("2020版");
            // 🔴 id 大的那一条恰好是没填版本号的，所以「nullsFirst + id DESC」会选错
            assertSame(withVersion, rank(List.of(noVersion, withVersion), ladder()).param());
        }

        @Test
        @DisplayName("同版本时生效日晚者赢")
        void laterEffectiveFromWins() {
            QlzgParamDO earlier = row(1L, CATEGORY, "330106", INDUSTRY);
            earlier.setVersionNo("2024版");
            earlier.setEffectiveFrom(LocalDate.of(2024, 1, 1));
            QlzgParamDO later = row(2L, CATEGORY, "330106", INDUSTRY);
            later.setVersionNo("2024版");
            later.setEffectiveFrom(LocalDate.of(2024, 7, 1));
            assertSame(later, rank(List.of(earlier, later), ladder()).param());
        }

        @Test
        @DisplayName("同版本同生效日时 id 大者赢，且 matchedCount 报出歧义")
        void idIsTheLastTiebreakAndAmbiguityIsReported() {
            QlzgParamDO first = row(1L, CATEGORY, "330106", INDUSTRY);
            first.setVersionNo("2024版");
            first.setEffectiveFrom(LocalDate.of(2024, 1, 1));
            QlzgParamDO second = row(2L, CATEGORY, "330106", INDUSTRY);
            second.setVersionNo("2024版");
            second.setEffectiveFrom(LocalDate.of(2024, 1, 1));
            QlzgParamLookup.Result result = rank(List.of(first, second), ladder());
            assertSame(second, result.param());
            assertEquals(2, result.matchedCount(),
                    "两行完全同具体度 —— 参数确认闸（§11.3.3）必须把这件事说出来");
        }

        @Test
        @DisplayName("🔴 只有命中级别上的行计入 matchedCount，落选级别上的行不计")
        void matchedCountCountsOnlyWinningLevel() {
            QlzgParamDO winnerA = row(1L, CATEGORY, "330106", INDUSTRY);
            QlzgParamDO winnerB = row(2L, CATEGORY, "330106", INDUSTRY);
            QlzgParamDO loserCity = row(3L, CATEGORY, "330100", INDUSTRY);
            QlzgParamDO loserNational = row(4L, CATEGORY, "000000", INDUSTRY);
            QlzgParamLookup.Result result =
                    rank(List.of(loserNational, loserCity, winnerA, winnerB), ladder());
            assertEquals(2, result.matchedCount());
            assertEquals("330106", result.param().getRegionCode());
        }

    }

    // =========================================================================
    // 命中 / 未命中
    // =========================================================================

    @Nested
    @DisplayName("命中与未命中")
    class HitAndMiss {

        @Test
        @DisplayName("空候选集 → 未命中，matchedCount 为 0，isHit 为假")
        void emptyCandidatesMiss() {
            QlzgParamLookup.Result result =
                    QlzgParamLookup.rank(Collections.emptyList(), CATEGORY, INDUSTRY, ladder(), BASE_DATE);
            assertFalse(result.isHit());
            assertNull(result.param());
            assertEquals(0, result.matchedCount());
            assertTrue(result.baseDateApplied());
        }

        @Test
        @DisplayName("🔴 null 候选集与空集同义——Mapper 在入参不合法时返回 null 也不该炸")
        void nullCandidatesMiss() {
            QlzgParamLookup.Result result =
                    QlzgParamLookup.rank(null, CATEGORY, INDUSTRY, ladder(), BASE_DATE);
            assertFalse(result.isHit());
            assertEquals(0, result.matchedCount());
        }

        @Test
        @DisplayName("🔴 未命中的路径文本要列全四级——「查过什么」必须真实")
        void missPathListsEveryLevel() {
            QlzgParamLookup.Result result =
                    QlzgParamLookup.rank(Collections.emptyList(), CATEGORY, INDUSTRY, ladder(), BASE_DATE);
            String path = result.fallbackPath();
            assertTrue(path.contains("330106 → 330100 → 330000 → 000000"), path);
            assertTrue(path.contains("均未命中"), path);
            assertTrue(path.contains(CATEGORY), "要说清品类试过哪两级，否则分不清「没录」与「辖区码填错了」");
            assertTrue(path.contains(INDUSTRY), path);
            assertTrue(path.contains("2026-01-01"), path);
        }

        @Test
        @DisplayName("🔴 命中的路径文本在命中级别处截断——列全四级会让人以为后面两级也查过")
        void hitPathStopsAtHitLevel() {
            QlzgParamDO city = row(1L, CATEGORY, "330100", INDUSTRY);
            QlzgParamLookup.Result result = rank(List.of(city), ladder());
            String path = result.fallbackPath();
            assertTrue(path.contains("330106 → 330100"), path);
            assertFalse(path.contains("330000"), "命中于市级之后，省级与全国级没有查过，不得出现在路径里：" + path);
            assertTrue(path.contains("命中于 330100"), path);
            assertTrue(path.contains("品类精确匹配"), path);
            assertTrue(path.contains("行业精确匹配"), path);
        }

        @Test
        @DisplayName("回退到通用档时路径要说「取通用」/「取全行业」")
        void genericHitIsLabeled() {
            QlzgParamDO generic = row(1L, null, "000000", null);
            QlzgParamLookup.Result result = rank(List.of(generic), ladder());
            String path = result.fallbackPath();
            assertTrue(path.contains("品类取通用"), path);
            assertTrue(path.contains("行业取全行业"), path);
        }

        @Test
        @DisplayName("歧义时路径末尾要写明「同级 N 行按版本最新取」——那是整句话里唯一说明歧义的半句")
        void ambiguityIsWrittenIntoPath() {
            QlzgParamDO a = row(1L, CATEGORY, "330106", INDUSTRY);
            a.setVersionNo("2023版");
            QlzgParamDO b = row(2L, CATEGORY, "330106", INDUSTRY);
            b.setVersionNo("2024版");
            QlzgParamLookup.Result result = rank(List.of(a, b), ladder());
            assertEquals(2, result.matchedCount());
            assertTrue(result.fallbackPath().contains("同级 2 行"), result.fallbackPath());
            assertTrue(result.fallbackPath().contains("2024版"), result.fallbackPath());
        }

        @Test
        @DisplayName("🔴 baseDate 为 null 时 baseDateApplied 为假，且路径里说清「时点维度未参与」")
        void nullBaseDateDisablesTimeDimension() {
            QlzgParamDO hit = row(1L, CATEGORY, "330106", INDUSTRY);
            QlzgParamLookup.Result result =
                    QlzgParamLookup.rank(List.of(hit), CATEGORY, INDUSTRY, ladder(), null);
            assertTrue(result.isHit());
            assertFalse(result.baseDateApplied(),
                    "「时点维度没参与」与「查不到」在界面上必须分开说，合成一句的话评估师会去检查参数库有没有录");
            assertTrue(result.fallbackPath().contains("未定评估基准日"), result.fallbackPath());
        }

        @Test
        @DisplayName("🔴 未命中时也不给默认值——param 恒为 null，不存在「兜底一行」")
        void missNeverFabricatesARow() {
            QlzgParamLookup.Result result =
                    QlzgParamLookup.rank(Collections.emptyList(), CATEGORY, INDUSTRY, ladder(), BASE_DATE);
            assertNull(result.param(),
                    "调用方落 PARAM_NOT_FOUND_ANY_LEVEL，绝不取 0 / 1.0 / 上一个项目的值");
        }

        @Test
        @DisplayName("🔴 路径文本必须落在 locator 的 varchar(255) 之内——超了会被截掉末尾那句歧义说明")
        void pathFitsIntoLocatorColumn() {
            QlzgParamDO a = row(1L, CATEGORY, "330106", INDUSTRY);
            a.setVersionNo("杭政函〔2024〕15号");
            QlzgParamDO b = row(2L, CATEGORY, "330106", INDUSTRY);
            b.setVersionNo("杭政函〔2024〕16号");
            String longestHit = QlzgParamLookup.rank(List.of(a, b), CATEGORY, INDUSTRY, ladder(), null)
                    .fallbackPath();
            String longestMiss = QlzgParamLookup
                    .rank(Collections.emptyList(), CATEGORY, INDUSTRY, ladder(), null).fallbackPath();
            assertTrue(longestHit.length() <= 255, "命中路径 " + longestHit.length() + " 字：" + longestHit);
            assertTrue(longestMiss.length() <= 255, "未命中路径 " + longestMiss.length() + " 字：" + longestMiss);
        }

        @Test
        @DisplayName("🔴 辖区未填的行不炸、得 0 分，且路径文本里不出现「null」")
        void aRowWithoutRegionCodeScoresZeroAndNeverLeaksNullIntoThePath() {
            // 🔴 id 给到 9：若「辖区未填」被错算成有分，末档的 id DESC 会让它赢，
            //    于是本用例红。反过来给（未填 id=1、区县 id=2）的话，
            //    「区县赢」这条断言在两种实现下都成立 —— 那是恒真的断言
            QlzgParamDO noRegion = row(9L, CATEGORY, null, INDUSTRY);
            QlzgParamDO district = row(1L, CATEGORY, "330106", INDUSTRY);

            // 🔴 这一句本身就是主要断言：rank 内部用 List.copyOf 传阶梯，
            //    而 ImmutableCollections 的 indexOf(null) 抛 NPE（ArrayList 的返回 -1）——
            //    同一份代码的行为取决于调用方递进来的是哪种 List 实现。
            //    ⚠️ 这条路径在 QlzgParamMapper 上走不到（IN 对 NULL 恒为假，
            //    辖区未填的行是死行），但 rank 是 public static，
            //    I5 的事实装载器与参数确认闸都可能从别处把行递进来
            QlzgParamLookup.Result alone =
                    QlzgParamLookup.rank(List.of(noRegion), CATEGORY, INDUSTRY, ladder(), BASE_DATE);
            assertTrue(alone.isHit());
            assertFalse(alone.fallbackPath().contains("null"), alone.fallbackPath());
            assertTrue(alone.fallbackPath().contains("辖区未填"), alone.fallbackPath());
            assertTrue(alone.fallbackPath().length() <= 255, alone.fallbackPath());
            assertEquals(QlzgParamLookup.specificity(row(2L, CATEGORY, "000000", INDUSTRY),
                            CATEGORY, INDUSTRY, ladder()),
                    QlzgParamLookup.specificity(noRegion, CATEGORY, INDUSTRY, ladder()),
                    "辖区未填 = 与「全国」同级，都是 0 分：连自己在哪都不知道的行不该有具体度加分");

            assertSame(district,
                    QlzgParamLookup.rank(List.of(noRegion, district), CATEGORY, INDUSTRY, ladder(), BASE_DATE)
                            .param(),
                    "辖区未填的行绝不能压过区县级");
        }

    }

    // =========================================================================
    // 确定性（D5 的前提）
    // =========================================================================

    @Nested
    @DisplayName("🔴 D5：同输入两次跑，赢家与路径文本逐字符一致")
    class Determinism {

        @Test
        @DisplayName("入参顺序打乱不影响结果——排序是全序，末档 id 唯一")
        void inputOrderDoesNotMatter() {
            List<QlzgParamDO> rows = List.of(
                    versioned(1L, "330106", "2022版"),
                    versioned(2L, "330106", "2024版"),
                    versioned(3L, "330100", "2024版"),
                    versioned(4L, "000000", "2025版"),
                    versioned(5L, "330106", null));
            QlzgParamLookup.Result forward = rank(rows, ladder());
            List<QlzgParamDO> shuffled = new ArrayList<>(rows);
            Collections.reverse(shuffled);
            QlzgParamLookup.Result backward = rank(shuffled, ladder());
            assertSame(forward.param(), backward.param());
            assertEquals(forward.fallbackPath(), backward.fallbackPath(),
                    "路径文本要原样写进 qlzg_provenance.locator，两次跑必须逐字符相同");
            assertEquals(forward.matchedCount(), backward.matchedCount());
        }

        @Test
        @DisplayName("🔴 赢家是「辖区最具体的那一档里版本最新的」，不是「全局版本最新的」")
        void specificityBeatsVersion() {
            // 全国级有一行 2025版，区县级只有 2024版 —— 必须取区县级的 2024版。
            // 反过来选的话，每一次基准地价更新都会让全国版盖掉区县版，
            // 而区县版恰恰是评估师专门录进去的那个更准的数
            QlzgParamDO nationalNew = versioned(1L, "000000", "2025版");
            QlzgParamDO districtOld = versioned(2L, "330106", "2024版");
            QlzgParamLookup.Result result = rank(List.of(nationalNew, districtOld), ladder());
            assertSame(districtOld, result.param());
            assertEquals(1, result.matchedCount());
        }

        @Test
        @DisplayName("🔴 rank 不得改动入参列表——Mapper 返回的列表可能是不可变的")
        void rankDoesNotMutateInput() {
            List<QlzgParamDO> immutable = List.of(
                    versioned(1L, "330106", "2024版"), versioned(2L, "330100", "2024版"));
            QlzgParamLookup.rank(immutable, CATEGORY, INDUSTRY, ladder(), BASE_DATE);
            assertEquals("330106", immutable.get(0).getRegionCode(), "入参顺序不得被排序改动");
        }

    }

    // =========================================================================
    // 夹具
    // =========================================================================

    private static List<String> ladder() {
        return List.of("330106", "330100", "330000", "000000");
    }

    private static QlzgParamLookup.Result rank(List<QlzgParamDO> candidates, List<String> ladder) {
        return QlzgParamLookup.rank(candidates, CATEGORY, INDUSTRY, ladder, BASE_DATE);
    }

    /**
     * 造一行候选。🔴 三个值列只填 {@code valueNum}：
     * 本测试查的是<b>选哪一行</b>，与选中那行的值长什么样无关。
     * 值列互斥而没有数据库约束这件事由 I3-b 的录入校验负责，不在这里测。
     */
    private static QlzgParamDO row(Long id, String categoryCode, String regionCode, String industryCode) {
        QlzgParamDO row = new QlzgParamDO();
        row.setId(id);
        row.setParamKey(KEY);
        row.setParamName("资本化率");
        row.setCategoryCode(categoryCode);
        row.setRegionCode(regionCode);
        row.setIndustryCode(industryCode);
        row.setValueNum(new BigDecimal("0.0550"));
        row.setSourceType("GOVERNMENT");
        row.setStatus(QlzgParamDO.STATUS_ENABLED);
        return row;
    }

    private static QlzgParamDO versioned(Long id, String regionCode, String versionNo) {
        QlzgParamDO row = row(id, CATEGORY, regionCode, INDUSTRY);
        row.setVersionNo(versionNo);
        return row;
    }

    /**
     * 🔴 非空转自检：夹具本身必须能造出可用的行
     *
     * <p>本仓守卫的规矩是「解析到 0 行时必须红，不能绿」。
     * 这里对应的风险是 {@code row(...)} 少设一个字段导致所有候选同具体度、
     * 于是每一条排序用例都退化成「按 id 选」—— 而那<b>恰好</b>会让
     * {@link DegradationOrder#weightsDoNotOverlap()} 之外的用例全部继续绿。
     */
    @Test
    @DisplayName("🔴 非空转自检：夹具造出的行确实带着不同的具体度")
    void fixtureIsNotVacuous() {
        QlzgParamDO exact = row(1L, CATEGORY, "330106", INDUSTRY);
        QlzgParamDO generic = row(2L, null, "000000", null);
        assertNotNull(exact.getCategoryCode());
        assertNotNull(exact.getIndustryCode());
        assertNull(generic.getCategoryCode());
        assertNull(generic.getIndustryCode());
        QlzgParamLookup.Result result = rank(List.of(generic, exact), ladder());
        assertSame(exact, result.param(), "夹具若造不出具体度差异，这一条会绿得毫无意义");
        assertEquals(1, result.matchedCount());
    }

}
