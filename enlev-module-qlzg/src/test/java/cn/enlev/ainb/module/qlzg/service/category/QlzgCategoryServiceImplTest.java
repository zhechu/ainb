package cn.enlev.ainb.module.qlzg.service.category;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.category.QlzgCategoryMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgFactorGroupEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.math.BigDecimal;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CATEGORY_SCHEMA_INVALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgCategoryServiceImpl} 里<b>召回层与打分表那两组自检</b>的单元测试
 *
 * <h3>🔴 为什么给这几个解析器写测试，而 material_checklist 没有</h3>
 * 判据还是「坏了会不会被发现」。这些自检拦下的错误<b>全部</b>是静默的，
 * 而且静默的方式恰恰是「结果看着合理」：
 * <ul>
 *   <li><b>软层缺阈值</b> —— 读到 {@code null} → 比较恒假 → 面积窗 / 时点窗 / 距离窗
 *       <b>静默失效</b>。召回照样返回一批案例、打分照样给出一个看着合理的名次，
 *       只是候选集里混进了 300 ㎡ 的 case 去比一套 89 ㎡ 的住宅。
 *       见 {@link RecallLayers#aSoftLayerWithoutItsThresholdIsRejected()}。</li>
 *   <li><b>{@code LE_*} 档阈值不严格递增</b> —— 把 365 排到 90 前面，
 *       <b>所有</b>案例都只拿 +5，<b>名次完全不变</b>，只有得分率的分子变小。
 *       见 {@link ScoreWeights#nonIncreasingLeTiersAreRejected()}。</li>
 *   <li><b>{@code ELSE} 不在末尾</b> —— 兜底档恒命中，排在它后面的判据永远轮不到，
 *       而那几档看起来「配了」。</li>
 *   <li><b>{@code determinism} 块在替引擎撒谎</b> —— 声明 {@code double} 而实现是
 *       {@code BigDecimal} 时，下一个人会<b>照着声明去改实现</b>，
 *       于是 D5「同输入两次跑结果一致」被一份配置文件废掉。</li>
 *   <li><b>因素项缺 {@code chain_param_key} 或 {@code factor_sort}</b>（脚本 36 那 53 项）
 *       —— 缺前者：聚合器归不了组，评估师填的那一格系数<b>不进任何类别合计</b>，
 *       而纸上的因素表照印这一行，只留一条读作「已跳过」的 WARN。
 *       缺后者更坏：渲染方跳过没有序号的项、聚合方照收，于是<b>纸上印 52 行、
 *       类别合计按 53 项算</b> —— 合计偏 100，修正系数偏约 1%，报告照出、无异常。
 *       见 {@link ParamSchema}。</li>
 * </ul>
 * 这几类错误没有一个能从召回结果或报告成品里看出来，只能从配置里看出来 ——
 * 所以它们必须在<b>解析的那一刻</b>炸，而本类钉的就是「确实炸了」。
 *
 * <p>{@code material_checklist} 仍然没有测试：它今天只有一个消费方（资料清单的渲染），
 * 配错了当场就在页面上看得见，不属于「静默」那一类。
 *
 * <h3>🔴 反向也钉：几条<b>刻意不校验</b>的，用例守着它们别被「顺手补上」</h3>
 * 层号重复或跳号不报错（{@link RecallLayers#duplicateOrSkippingLayerNumbersAreAllowed()}）、
 * {@code determinism} 整块缺失不报错（{@link ScoreWeights#aMissingDeterminismBlockIsAllowed()}）、
 * {@code field} 是不是已知事实键<b>不在这里</b>校验（包环，落在
 * {@code QlzgCaseRecallServiceImpl}）、非因素项上多出来的 {@code chain_param_key} /
 * {@code factor_sort} 不报错（{@link ParamSchema#strayChainKeysOnANonFactorItemAreAllowed()}）。
 * 补上任意一条都会让一个手误把整个品类变成不可用，
 * 而「品类不可用」的表现是<b>所有</b>项目的召回一起打不开。
 *
 * <h3>🔴 喂的是<b>真 JSON 字符串</b>，不是造好的对象</h3>
 * 这样一并钉住了 Jackson 那半截：{@code total_max} 靠 {@code @JsonAlias} 才读得进来
 * （别名掉了就是 {@code null}，而 {@code null} 在打分器里无害、在品类详情页上是个空洞），
 * 阈值三个键各归各位，{@code value} 的多态（数 / 数组）不把整份 JSON 弄成解析失败。
 * 用造好的对象测，这些都测不到。
 *
 * @author 走进新时代
 */
public class QlzgCategoryServiceImplTest extends BaseMockitoUnitTest {

    private static final Long TENANT_ID = 1L;
    private static final String CATEGORY_CODE = "REAL_ESTATE_MORTGAGE_RESIDENTIAL";

    /**
     * 脚本 06 灌进去的六层，逐字搬（脚本 12 只改了列注释与 {@code total_max}，没改这六层）
     *
     * <p>🔴 这一份同时是「种子不能被改坏」的正本：
     * 第 2 层的 {@code field} 是<b>事实键</b> {@code usage}，不是案例表上的列名 {@code purpose}；
     * 第 6 层是 {@code geo_location}，不是列名 {@code location}。
     * 有人「照着表结构修正」成列名的话，两侧翻译就断了 ——
     * 打分器读到 {@code null}，「用途」与「距离」两项<b>恒为 0</b>，
     * 而 {@code score_detail} 里那两行 SKIP 写的是「标的没填」，把配置错误说成了数据缺口。
     */
    private static final String SEEDED_LAYERS = """
            [{"layer":1,"field":"district_code","op":"EQ","hard":true,"note":"辖区硬过滤"},
             {"layer":2,"field":"usage","op":"EQ","hard":true,"note":"用途硬过滤：住宅/商业/办公/工业"},
             {"layer":3,"field":"right_type","op":"EQ","hard":true,"note":"权利性质硬过滤"},
             {"layer":4,"field":"building_area","op":"BETWEEN_RATIO","hard":false,"ratio":0.30,"note":"面积区间 ±30%"},
             {"layer":5,"field":"transaction_date","op":"GE_MONTHS_BEFORE_BASE","hard":false,"months":12,"note":"时点窗"},
             {"layer":6,"field":"geo_location","op":"ST_DISTANCE_SPHERE","hard":false,"meters":3000,"note":"空间召回 3 km"}]""";

    /** §11.2.4 打分表里三种形状的档：等值 + 兜底、有序数值档、清单档 */
    private static final String SEEDED_ITEMS = """
            {"code":"SAME_COMMUNITY","label":"同小区","field":"community_name",
             "tiers":[{"when":"EQ","score":40},{"when":"ELSE","score":0}]},
            {"code":"DATE_DIFF","label":"时点差","field":"transaction_date",
             "tiers":[{"when":"LE_DAYS","value":90,"score":20},
                      {"when":"LE_DAYS","value":180,"score":12},
                      {"when":"LE_DAYS","value":365,"score":5},
                      {"when":"ELSE","score":0}]},
            {"code":"SOURCE_QUALITY","label":"来源可靠","field":"source_type",
             "tiers":[{"when":"IN","value":["API","GOV"],"score":8},{"when":"ELSE","score":0}]}""";

    private static final String SEEDED_DETERMINISM =
            "{\"number_type\":\"BIG_DECIMAL\",\"iteration_order\":\"ARRAY_ORDER\",\"random\":false}";

    @Mock
    private QlzgCategoryMapper categoryMapper;

    @InjectMocks
    private QlzgCategoryServiceImpl categoryService;

    @BeforeEach
    void setUp() {
        // 🔴 getVisibleCategory 要 getRequiredTenantId，没有上下文时抛的是「租户未传递」，
        //    会把用例真正的失败原因盖掉
        TenantContextHolder.setTenantId(TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ==================== case_recall_layers ====================

    @Nested
    @DisplayName("🔴 召回层：软层缺阈值必须在解析时炸，因为运行期它只会静默不生效")
    class RecallLayers {

        @Test
        @DisplayName("脚本 06 那六层原样通过，且阈值三个键各归各位")
        void theSeededSixLayersParseAndCarryTheirThresholds() {
            givenLayers(SEEDED_LAYERS);

            List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(CATEGORY_CODE);

            assertEquals(6, layers.size());
            assertEquals(List.of(1, 2, 3, 4, 5, 6), layers.stream()
                    .map(QlzgCaseRecallLayer::getLayer).toList());
            // 🔴 三个阈值键名【按算子分名】，而 threshold() 按算子取对应那一个。
            //    取错键（例如 BETWEEN_RATIO 去读 months）的表现是「这一层的阈值恒为 null」，
            //    于是这一层恒不生效 —— 而这正是本组自检要拦的那种静默失效，
            //    所以「自检拦得住」与「自检自己没取错键」两件事都得钉。
            assertNull(layers.get(0).threshold(), "EQ 层没有阈值");
            assertNull(layers.get(1).threshold());
            assertNull(layers.get(2).threshold());
            assertEquals(0, new BigDecimal("0.30").compareTo(layers.get(3).threshold()));
            assertEquals(0, BigDecimal.valueOf(12).compareTo(layers.get(4).threshold()));
            assertEquals(0, BigDecimal.valueOf(3000).compareTo(layers.get(5).threshold()));
            assertEquals(List.of(true, true, true, false, false, false),
                    layers.stream().map(QlzgCaseRecallLayer::getHard).toList());
        }

        @Test
        @DisplayName("🔴 种子里的 field 是【事实键】：第 2 层 usage、第 6 层 geo_location，不是列名")
        void theSeededFieldsAreFactKeysNotColumnNames() {
            givenLayers(SEEDED_LAYERS);

            List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(CATEGORY_CODE);

            assertEquals("district_code", layers.get(0).getField());
            assertEquals("usage", layers.get(1).getField(),
                    "🔴 案例表上那一列叫 purpose，而事实键叫 usage，两侧各自翻译（见 QlzgCaseRecallFacts）");
            assertEquals("right_type", layers.get(2).getField());
            assertEquals("building_area", layers.get(3).getField());
            assertEquals("transaction_date", layers.get(4).getField(),
                    "时点窗比的是【案例侧】的成交日期与【项目侧】的基准日，标的侧没有这个事实");
            assertEquals("geo_location", layers.get(5).getField(),
                    "🔴 案例表上那一列叫 location，事实键叫 geo_location");
        }

        @Test
        @DisplayName("🔴 软层缺阈值 → 报错，且文案里点名那个键与「永远不生效」")
        void aSoftLayerWithoutItsThresholdIsRejected() {
            // 第 4 层漏写 ratio：这是本组自检存在的全部理由
            givenLayers("[{\"layer\":4,\"field\":\"building_area\",\"op\":\"BETWEEN_RATIO\",\"hard\":false}]");

            assertRejected(() -> categoryService.getCaseRecallLayers(CATEGORY_CODE),
                    "缺阈值 ratio", "永远不生效");
        }

        @Test
        @DisplayName("🔴 三个软层各缺自己的阈值都要拦下（键名按算子分名，不能只测一个）")
        void eachSoftOpNamesItsOwnThresholdKey() {
            for (String[] shape : List.of(
                    new String[]{"GE_MONTHS_BEFORE_BASE", "months", "transaction_date"},
                    new String[]{"ST_DISTANCE_SPHERE", "meters", "geo_location"})) {
                givenLayers("[{\"layer\":9,\"field\":\"" + shape[2] + "\",\"op\":\"" + shape[0] + "\"}]");
                assertRejected(() -> categoryService.getCaseRecallLayers(CATEGORY_CODE),
                        "缺阈值 " + shape[1]);
            }
        }

        @Test
        @DisplayName("阈值为负 → 报错：负的面积窗 / 负的月数 / 负的米数都恒不命中")
        void aNegativeThresholdIsRejected() {
            givenLayers("[{\"layer\":4,\"field\":\"building_area\",\"op\":\"BETWEEN_RATIO\",\"ratio\":-0.3}]");

            assertRejected(() -> categoryService.getCaseRecallLayers(CATEGORY_CODE), "不能为负");
        }

        @Test
        @DisplayName("🔴 认不出的算子 → 硬失败，不是「忽略掉继续跑」")
        void anUnknownOpIsRejected() {
            // 有人想加第七层「建成年份 ±5 年」，随手写了个引擎不认识的算子
            givenLayers("[{\"layer\":7,\"field\":\"built_year\",\"op\":\"BETWEEN_YEARS\",\"years\":5}]");

            assertRejected(() -> categoryService.getCaseRecallLayers(CATEGORY_CODE),
                    "BETWEEN_YEARS", "不认识");
            // 🔴 忽略掉的后果是「品类定义里写了第七层、召回结果里它从来没生效过」，
            //    而界面上看不出任何差别（召回照样返回一批案例），
            //    通常要等到一份报告被质询之后才会有人去查
        }

        @Test
        @DisplayName("缺 field → 报错：打分器不知道该读哪个事实")
        void aLayerWithoutAFieldIsRejected() {
            givenLayers("[{\"layer\":1,\"op\":\"EQ\"}]");

            assertRejected(() -> categoryService.getCaseRecallLayers(CATEGORY_CODE), "缺 field");
        }

        @Test
        @DisplayName("EQ 层不需要阈值：它读的是标的侧那一个值，没有阈值键")
        void anEqLayerNeedsNoThreshold() {
            givenLayers("[{\"layer\":1,\"field\":\"district_code\",\"op\":\"EQ\",\"hard\":true}]");

            List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(CATEGORY_CODE);

            assertEquals(1, layers.size());
            assertNull(layers.get(0).threshold(),
                    "🔴 EQ 的 thresholdKey 是 null，所以「缺阈值」这条自检压根不看它 —— "
                            + "若哪天有人给 EQ 也配了一个阈值键，前三层的等值比较会多出一个"
                            + "没人读的数，而校验会开始要求它非空");
        }

        @Test
        @DisplayName("🔴 层号重复 / 跳号【刻意不拦】：它只进 recall_layer_hits 那个给人看的数组")
        void duplicateOrSkippingLayerNumbersAreAllowed() {
            givenLayers("["
                    + "{\"layer\":1,\"field\":\"district_code\",\"op\":\"EQ\"},"
                    + "{\"layer\":1,\"field\":\"usage\",\"op\":\"EQ\"},"
                    + "{\"layer\":7,\"field\":\"geo_location\",\"op\":\"ST_DISTANCE_SPHERE\",\"meters\":3000}]");

            List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(CATEGORY_CODE);

            // 🔴 补上「层号必须 1–6 且不重复」这条校验的话，一个手误就把整个品类变成不可用，
            //    而「品类不可用」的表现是【所有】项目的召回一起打不开 ——
            //    代价远大于「recall_layer_hits 里出现两个 1」
            assertEquals(3, layers.size());
            assertEquals(List.of(1, 1, 7), layers.stream()
                    .map(QlzgCaseRecallLayer::getLayer).toList());
        }

        @Test
        @DisplayName("🔴 返回的清单按【层号】升序，不按 JSON 数组的顺序")
        void theArrayIsSortedByLayerNumberNotByArrayOrder() {
            givenLayers("["
                    + "{\"layer\":3,\"field\":\"right_type\",\"op\":\"EQ\"},"
                    + "{\"layer\":1,\"field\":\"district_code\",\"op\":\"EQ\"},"
                    + "{\"layer\":2,\"field\":\"usage\",\"op\":\"EQ\"}]");

            List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(CATEGORY_CODE);

            // 🔴 JSON 数组的顺序是「脚本作者当时怎么敲的」，而层号是 §11.2.1 定义的口径。
            //    两者不一致时以层号为准 —— 否则在数组中间插一层，
            //    后面所有层的「第 N 层」都会跟着漂，而 recall_layer_hits 里存的正是这些层号，
            //    30 年后对不上号。
            assertEquals(List.of(1, 2, 3), layers.stream()
                    .map(QlzgCaseRecallLayer::getLayer).toList());
            assertEquals("district_code", layers.get(0).getField());
        }

        @Test
        @DisplayName("层号缺失时排在最后（nullsLast），且不抛")
        void aLayerWithoutANumberSortsLast() {
            givenLayers("["
                    + "{\"field\":\"usage\",\"op\":\"EQ\"},"
                    + "{\"layer\":1,\"field\":\"district_code\",\"op\":\"EQ\"}]");

            List<QlzgCaseRecallLayer> layers = categoryService.getCaseRecallLayers(CATEGORY_CODE);

            assertEquals(2, layers.size());
            assertEquals(1, layers.get(0).getLayer());
            assertNull(layers.get(1).getLayer(),
                    "缺层号时 QlzgCaseScorer#recallLayerHits 用数组位置 + 1 兜底");
        }

        @Test
        @DisplayName("空串 / 空数组 / 非法 JSON 一律报 CATEGORY_SCHEMA_INVALID，不是抛 Jackson 的异常")
        void unusableJsonIsRejectedWithACategoryCode() {
            for (String json : List.of("", "   ", "[]", "{不是 JSON")) {
                givenLayers(json);
                assertRejected(() -> categoryService.getCaseRecallLayers(CATEGORY_CODE),
                        "case_recall_layers");
            }
        }
    }

    // ==================== case_score_weights ====================

    @Nested
    @DisplayName("🔴 打分表：档位形状错的话引擎照跑、名次照出，只是每条案例都同样少拿分")
    class ScoreWeights {

        @Test
        @DisplayName("种子那份原样通过，且三种档位形状（等值 / 有序数值 / 清单）都读得出来")
        void theSeededWeightsParse() {
            givenWeights("{\"total_max\":158,\"items\":[" + SEEDED_ITEMS + "],"
                    + "\"determinism\":" + SEEDED_DETERMINISM + "}");

            QlzgCaseScoreWeights weights = categoryService.getCaseScoreWeights(CATEGORY_CODE);

            // 🔴 total_max 靠 @JsonAlias 才读得进来。别名掉了它就是 null ——
            //    打分器不读它（declaredTotalMax 自己算），所以【不会】算错分，
            //    但品类详情页会把整个 JSON 原样回显，评估师看到的是一个空洞
            assertNotNull(weights.getTotalMax());
            assertEquals(0, new BigDecimal("158").compareTo(weights.getTotalMax()));
            assertEquals(3, weights.getItems().size());
            assertEquals(List.of("SAME_COMMUNITY", "DATE_DIFF", "SOURCE_QUALITY"),
                    weights.getItems().stream().map(QlzgCaseScoreWeights.Item::getCode).toList(),
                    "🔴 顺序必须原样保留：它同时决定累加顺序（确定性）与逐项明细的展示顺序");

            QlzgCaseScoreWeights.Item dateDiff = weights.getItems().get(1);
            assertEquals(4, dateDiff.getTiers().size());
            assertEquals(0, new BigDecimal("90").compareTo(dateDiff.getTiers().get(0).numberValue()));
            assertEquals(0, new BigDecimal("365").compareTo(dateDiff.getTiers().get(2).numberValue()));
            // 🔴 IN 那一档的 value 是数组，而字段声明成 Object：
            //    声明成 BigDecimal 的话这个数组会让【整份】JSON 解析失败，
            //    报出来的是「品类的 case_score_weights 不是合法 JSON」——
            //    一句把「一个档位的值类型不对」说成「整份配置坏了」的话，
            //    排查的人会去重跑种子脚本，而那只会把同一个错再灌一遍
            assertEquals(List.of("API", "GOV"), weights.getItems().get(2).getTiers().get(0).listValue());
            // 🔴 maxScore 取的是【全部档里的最高分】，不是第一档。
            //    档位约定「从严到宽」排，所以第一档通常就是最高分，但那是约定不是保证 ——
            //    取第一档会让 total_max 少算，而少算的分母比多算的更难发现：
            //    得分率能超过 100%，而超过 100% 的进度条在前端会被夹到 100%，看不出来
            assertEquals(0, new BigDecimal("40").compareTo(weights.getItems().get(0).maxScore()));
            assertEquals(0, new BigDecimal("20").compareTo(dateDiff.maxScore()));
            assertEquals(0, new BigDecimal("8").compareTo(weights.getItems().get(2).maxScore()));
        }

        @Test
        @DisplayName("🔴 determinism 块在替引擎撒谎时一律拦下：三个键各一条")
        void aLyingDeterminismBlockIsRejected() {
            givenWeights("{\"items\":[" + SEEDED_ITEMS + "],"
                    + "\"determinism\":{\"number_type\":\"DOUBLE\",\"iteration_order\":\"ARRAY_ORDER\","
                    + "\"random\":false}}");
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE),
                    "number_type", "BigDecimal");

            givenWeights("{\"items\":[" + SEEDED_ITEMS + "],"
                    + "\"determinism\":{\"number_type\":\"BIG_DECIMAL\",\"iteration_order\":\"MAP_ORDER\","
                    + "\"random\":false}}");
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "iteration_order");

            givenWeights("{\"items\":[" + SEEDED_ITEMS + "],"
                    + "\"determinism\":{\"number_type\":\"BIG_DECIMAL\",\"iteration_order\":\"ARRAY_ORDER\","
                    + "\"random\":true}}");
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "random");
            // 🔴 这三条校验的价值不在于拦住谁 —— 在于它让「这三条是承诺」这件事
            //    从注释里搬进了会失败的代码里。放着不管的话，
            //    下一个人会照着声明去改实现（「配置说要 double，那我把 BigDecimal 换掉」），
            //    于是 D5「同输入两次跑结果一致」被一份配置文件废掉
        }

        @Test
        @DisplayName("🔴 determinism 整块缺失【不报错】：机构自建的品类可能没写，而引擎的行为不由它决定")
        void aMissingDeterminismBlockIsAllowed() {
            givenWeights("{\"items\":[" + SEEDED_ITEMS + "]}");

            QlzgCaseScoreWeights weights = categoryService.getCaseScoreWeights(CATEGORY_CODE);

            assertNull(weights.getDeterminism());
            assertEquals(3, weights.getItems().size());
        }

        @Test
        @DisplayName("项码重复 → 报错：逐项明细按 code 认项，重复就分不清哪一行是哪一项")
        void duplicateItemCodesAreRejected() {
            givenWeights("{\"items\":["
                    + "{\"code\":\"SAME_CITY\",\"label\":\"同城\",\"field\":\"city_code\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":20}]},"
                    + "{\"code\":\"SAME_CITY\",\"label\":\"同城市\",\"field\":\"city_code\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":10}]}]}");

            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "重复");
        }

        @Test
        @DisplayName("缺 label / 缺 field / 一个档都没有 / 缺 code 四种形状都要拦下")
        void theFourShapeErrorsAreRejected() {
            givenWeights(itemOnly("{\"label\":\"同城\",\"field\":\"city_code\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":20}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "缺 code");

            givenWeights(itemOnly("{\"code\":\"SAME_CITY\",\"field\":\"city_code\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":20}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "缺 label");

            givenWeights(itemOnly("{\"code\":\"SAME_CITY\",\"label\":\"同城\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":20}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "缺 field");

            givenWeights(itemOnly("{\"code\":\"SAME_CITY\",\"label\":\"同城\",\"field\":\"city_code\"}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "一个档位都没有");
        }

        @Test
        @DisplayName("认不出的 when → 报错，因为那一档永远不命中而后一档会悄悄接住它")
        void anUnknownTierOpIsRejected() {
            givenWeights(itemOnly("{\"code\":\"DATE_DIFF\",\"label\":\"时点差\",\"field\":\"transaction_date\","
                    + "\"tiers\":[{\"when\":\"LE_DAY\",\"value\":90,\"score\":20},"
                    + "{\"when\":\"ELSE\",\"score\":0}]}"));

            // 🔴 少写一个 S 而已。不拦的话：那一档永远不命中，ELSE 接住所有案例，
            //    表现是「90 天内的案例只拿了 0 分」—— 而名次仍然可能看着合理
            //    （所有案例同样少拿 20 分），只有得分率的分子变小
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE),
                    "LE_DAY", "不认识");
        }

        @Test
        @DisplayName("🔴 分数为负或缺失 → 报错：负分不是「扣分项」，它会让 maxScore 少算一项")
        void aNegativeOrMissingScoreIsRejected() {
            givenWeights(itemOnly("{\"code\":\"SAME_CITY\",\"label\":\"同城\",\"field\":\"city_code\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":-5}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "为负");

            givenWeights(itemOnly("{\"code\":\"SAME_CITY\",\"label\":\"同城\",\"field\":\"city_code\","
                    + "\"tiers\":[{\"when\":\"EQ\"}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "缺失或为负");
            // 🔴 §11.2.4 全表没有负档，而 Item#maxScore() 是从 ZERO 起取最大 ——
            //    一个只有负档的项，maxScore 算成 0，于是 total_max 这个分母漏了一项，
            //    得分率【虚高】。虚高的得分率比虚低的更难发现：它不会触发任何一条闸
        }

        @Test
        @DisplayName("🔴 LE_* 档阈值不严格递增 → 报错：档必须从严到宽排")
        void nonIncreasingLeTiersAreRejected() {
            givenWeights(itemOnly("{\"code\":\"DATE_DIFF\",\"label\":\"时点差\",\"field\":\"transaction_date\","
                    + "\"tiers\":[{\"when\":\"LE_DAYS\",\"value\":365,\"score\":5},"
                    + "{\"when\":\"LE_DAYS\",\"value\":90,\"score\":20},"
                    + "{\"when\":\"ELSE\",\"score\":0}]}"));

            // 🔴 命中即取第一个满足的档。365 排在前面时，一个 30 天前成交的案例
            //    先撞上「≤365」拿 5 分，那句「≤90 天 +20」永远轮不到 ——
            //    所有案例都只拿 +5，【名次完全不变】，只有得分率的分子变小。
            //    这是本组里最难从结果反推的一条，所以它的报错文案必须把两档的数都印出来
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE),
                    "严格递增", "365", "90");
        }

        @Test
        @DisplayName("相等的两档也算不递增（判据是 <=，不是 <）")
        void equalTiersAreNotIncreasingEither() {
            givenWeights(itemOnly("{\"code\":\"DISTANCE\",\"label\":\"距离\",\"field\":\"geo_location\","
                    + "\"tiers\":[{\"when\":\"LE_METERS\",\"value\":1000,\"score\":15},"
                    + "{\"when\":\"LE_METERS\",\"value\":1000,\"score\":10},"
                    + "{\"when\":\"ELSE\",\"score\":0}]}"));

            // 🔴 两档阈值相同时，后一档永远轮不到，而它带着一个【更低】的分 ——
            //    配置的人以为「1 km 内 15 分、刚好 1 km 10 分」，实际只有前者生效。
            //    用 < 判的话这一条会静默通过
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "严格递增");
        }

        @Test
        @DisplayName("🔴 ELSE 不在末尾 → 报错：兜底档恒命中，后面的判据永远轮不到")
        void elseNotLastIsRejected() {
            givenWeights(itemOnly("{\"code\":\"DATE_DIFF\",\"label\":\"时点差\",\"field\":\"transaction_date\","
                    + "\"tiers\":[{\"when\":\"ELSE\",\"score\":0},"
                    + "{\"when\":\"LE_DAYS\",\"value\":90,\"score\":20}]}"));

            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE),
                    "ELSE", "恒命中");
        }

        @Test
        @DisplayName("🔴 一项里混用两族判据 → 报错：打分器只求值第一族")
        void mixedFamiliesAreRejected() {
            givenWeights(itemOnly("{\"code\":\"MIXED\",\"label\":\"混档\",\"field\":\"transaction_date\","
                    + "\"tiers\":[{\"when\":\"LE_DAYS\",\"value\":90,\"score\":20},"
                    + "{\"when\":\"LE_METERS\",\"value\":1000,\"score\":15}]}"));

            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "混用");
        }

        @Test
        @DisplayName("LE_* 档的 value 不是数 / 是负数 → 报错")
        void aBadNumericValueIsRejected() {
            givenWeights(itemOnly("{\"code\":\"DATE_DIFF\",\"label\":\"时点差\",\"field\":\"transaction_date\","
                    + "\"tiers\":[{\"when\":\"LE_DAYS\",\"value\":\"九十\",\"score\":20}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "不是数");

            givenWeights(itemOnly("{\"code\":\"DATE_DIFF\",\"label\":\"时点差\",\"field\":\"transaction_date\","
                    + "\"tiers\":[{\"when\":\"LE_DAYS\",\"value\":-90,\"score\":20}]}"));
            assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE), "永远不会命中");
        }

        @Test
        @DisplayName("🔴 field 是不是【已知事实键】不在这里校验：正本清单在 service.caseinfo，反向依赖就是包环")
        void anUnknownFieldIsNotThisParsersBusiness() {
            // build_year 不是事实键（库里那一列叫 built_year），而这里【刻意】放行
            givenWeights(itemOnly("{\"code\":\"SAME_AGE\",\"label\":\"同建成年份\",\"field\":\"build_year\","
                    + "\"tiers\":[{\"when\":\"EQ\",\"score\":5}]}"));

            QlzgCaseScoreWeights weights = categoryService.getCaseScoreWeights(CATEGORY_CODE);

            assertEquals("build_year", weights.getItems().get(0).getField());
            // 🔴 那一条校验落在 QlzgCaseRecallServiceImpl#validateFactKeys ——
            //    它两边都看得见。放在这里的话品类 Service 要反向依赖 service.caseinfo，
            //    而后者已经依赖前者（getVisibleCategory / getCaseRecallLayers），成环。
            //    由 QlzgCaseRecallServiceImplTest 的 Guards 那组钉住。
        }

        @Test
        @DisplayName("items 缺失 / 空数组 / 非法 JSON 一律报 CATEGORY_SCHEMA_INVALID")
        void unusableWeightsAreRejectedWithACategoryCode() {
            for (String json : List.of("", "{\"items\":[]}", "{\"total_max\":158}", "{不是 JSON")) {
                givenWeights(json);
                assertRejected(() -> categoryService.getCaseScoreWeights(CATEGORY_CODE),
                        "case_score_weights");
            }
        }

        private String itemOnly(String itemJson) {
            return "{\"items\":[" + itemJson + "]}";
        }
    }

    // ==================== param_schema ====================

    @Nested
    @DisplayName("🔴 param_schema 的因素项：三条自检各挡一种「纸上印了、算式没收」的分叉")
    class ParamSchema {

        /**
         * 一份合法的因素项，逐字取脚本 36 的第 18 项（朝向）
         *
         * <p>🔴 喂<b>真 JSON 字符串</b>的理由与本类其余两组相同：
         * {@code factor_group} / {@code factor_sort} / {@code chain_param_key} 三个键
         * 全靠 {@code @JsonAlias} 才读得进来，而别名掉了<b>不报错</b> ——
         * 三个字段一起变成 {@code null}，{@code factorItem()} 随之变假，
         * 于是这三条自检<b>整组空转</b>，而用例若是用 setter 造对象就永远发现不了。
         */
        private String factorItem(String group, Integer sort, String chainKey) {
            StringBuilder json = new StringBuilder("{\"key\":\"factor_orientation\",\"label\":\"朝向\","
                    + "\"type\":\"STRING\",\"scope\":\"SUBJECT_ATTR\","
                    + "\"required\":false,\"indexed\":false");
            if (group != null) {
                json.append(",\"factor_group\":\"").append(group).append('"');
            }
            if (sort != null) {
                json.append(",\"factor_sort\":").append(sort);
            }
            if (chainKey != null) {
                json.append(",\"chain_param_key\":\"").append(chainKey).append('"');
            }
            return json.append('}').toString();
        }

        private List<QlzgParamSchemaItem> parse(String... itemJsons) {
            givenParamSchema("[" + String.join(",", itemJsons) + "]");
            return categoryService.getParamSchemaItems(CATEGORY_CODE, QlzgParamScopeEnum.SUBJECT_ATTR);
        }

        @Test
        @DisplayName("合法的因素项通过，且分组码解析成中文小标题（渲染方拿到的是 label 不是 code）")
        void aWellFormedFactorItemCarriesTheTrioAndItsChineseLabel() {
            List<QlzgParamSchemaItem> items = parse(factorItem("LOCATION_POSITION", 18, "adj_location"));

            assertEquals(1, items.size());
            QlzgParamSchemaItem item = items.get(0);
            assertTrue(item.factorItem());
            assertEquals("LOCATION_POSITION", item.getFactorGroup());
            assertEquals(18, item.getFactorSort());
            assertEquals("adj_location", item.getChainParamKey());
            // 🔴 这一条是阶段 3 渲染方的数据来源：纸上要印「位置状况」，
            //    不是 LOCATION_POSITION —— 那会把一个内部标识印进要归档 30 年的法定报告，
            //    而它不报错。认不出来时也不许退化成印 code（见 factorGroupEnum 的注释）。
            assertEquals(QlzgFactorGroupEnum.LOCATION_POSITION, item.factorGroupEnum());
            assertEquals("位置状况", item.factorGroupEnum().getLabel());
        }

        @Test
        @DisplayName("🔴 分组码不认识 → 报错，文案点名那个键、那个码与正本清单在哪")
        void anUnknownFactorGroupIsRejected() {
            // LOCATION_POSITON 少一个 I：一个手误，而它的后果是「整组因素没有小标题」
            // 或「内部标识印进法定报告」，两种都不报错
            assertRejected(() -> parse(factorItem("LOCATION_POSITON", 18, "adj_location")),
                    "param_schema", "factor_orientation", "LOCATION_POSITON", "QlzgFactorGroupEnum");
        }

        @Test
        @DisplayName("🔴 缺 chain_param_key → 报错：聚合器归不了组，那一格系数不进任何类别合计")
        void aFactorItemWithoutItsChainStepIsRejected() {
            assertRejected(() -> parse(factorItem("LOCATION_POSITION", 18, null)),
                    "param_schema", "factor_orientation", "chain_param_key", "不进任何类别合计");
        }

        @Test
        @DisplayName("🔴 缺 factor_sort → 报错：渲染按它排序而聚合不看它，缺了会纸上少一行、合计多算一项")
        void aFactorItemWithoutItsDisplayOrderIsRejected() {
            assertRejected(() -> parse(factorItem("LOCATION_POSITION", null, "adj_location")),
                    "param_schema", "factor_orientation", "factor_sort", "纸上少一行");
        }

        @Test
        @DisplayName("🔴 分组为空串等同于没声明：它不是一个「有分组、没链步」的合法因素项")
        void aBlankFactorGroupIsNotAFactorItem() {
            // factorItem() 的判据是「非空且非空白」。若空串也算声明了分组，
            // 这一项会走进三条自检、被「缺 chain_param_key」拦下 ——
            // 而它本来只想当一个普通属性项，于是品类因为一个空串整个不可用
            List<QlzgParamSchemaItem> items = parse(factorItem("", null, null));

            assertEquals(1, items.size());
            assertFalse(items.get(0).factorItem());
        }

        @Test
        @DisplayName("🔴 反向钉：非因素项上多出来的 chain_param_key / factor_sort【刻意不拦】")
        void strayChainKeysOnANonFactorItemAreAllowed() {
            // 与 indexed 出现在非 SUBJECT_ATTR 项上那条同一个处置口径：
            // 这两个键对非因素项没有对应行为，见到就忽略。
            // 报错会让一个无害的冗余键把整个品类变成不可用，
            // 而「品类不可用」的表现是所有项目的召回与属性表单一起打不开。
            List<QlzgParamSchemaItem> items = parse(
                    "{\"key\":\"building_area\",\"label\":\"建筑面积\",\"type\":\"DECIMAL\","
                            + "\"scope\":\"SUBJECT_ATTR\",\"required\":true,\"indexed\":true,"
                            + "\"scale\":2,\"rounding\":\"HALF_UP\","
                            + "\"chain_param_key\":\"adj_physical\",\"factor_sort\":99}");

            assertEquals(1, items.size());
            assertFalse(items.get(0).factorItem(), "判据是 factor_group，不是 chain_param_key 非空");
            assertEquals("adj_physical", items.get(0).getChainParamKey(), "冗余键仍然读得出来，只是没人消费");
        }

        @Test
        @DisplayName("🔴 九个分组映射到五个 chain_param_key：LAND 与 BUILDING 同属 adj_physical，各出一个 label")
        void twoGroupsMayShareOneChainStepAndStillRenderTwoSubHeaders() {
            List<QlzgParamSchemaItem> items = parse(
                    factorItem("LOCATION_POSITION", 18, "adj_location")
                            .replace("factor_orientation", "factor_orientation_a"),
                    factorItem("LAND", 29, "adj_physical")
                            .replace("factor_orientation", "factor_land_usage"),
                    factorItem("BUILDING", 34, "adj_physical")
                            .replace("factor_orientation", "factor_floor_height"));

            assertEquals(3, items.size());
            assertEquals(List.of("adj_location", "adj_physical", "adj_physical"),
                    items.stream().map(QlzgParamSchemaItem::getChainParamKey).toList(),
                    "🔴 聚合按【步】归组：后两项进同一个类别合计，纸上却是两个小标题");
            assertEquals(List.of("位置状况", "土地实物状况", "建筑物实物状况"),
                    items.stream().map(i -> i.factorGroupEnum().getLabel()).toList());
        }
    }

    // ==================== 桩与断言 ====================

    private void givenLayers(String json) {
        givenCategory(json, null);
    }

    private void givenWeights(String json) {
        givenCategory(null, json);
    }

    /**
     * 🔴 两个大字段各给一个：给 {@code null} 的那一侧不会被读到
     * （{@code getCaseRecallLayers} 只读 {@code case_recall_layers}），
     * 所以这里<b>不能</b>两个都无条件塞值 —— 那会让「空 JSON 被拒」这一组用例
     * 变成在验另一列的内容
     */
    private void givenCategory(String layersJson, String weightsJson) {
        QlzgCategoryDO category = newCategoryStub();
        category.setCaseRecallLayers(layersJson);
        category.setCaseScoreWeights(weightsJson);
        stubCategory(category);
    }

    /**
     * 只给 {@code param_schema}，理由与 {@link #givenCategory} 那条相同：
     * {@code getParamSchemaItems} 只读这一列，另两列塞了值也读不到，
     * 而塞了值会让「本组用例到底在验哪一列」变得看不出来
     */
    private void givenParamSchema(String paramSchemaJson) {
        QlzgCategoryDO category = newCategoryStub();
        category.setParamSchema(paramSchemaJson);
        stubCategory(category);
    }

    private static QlzgCategoryDO newCategoryStub() {
        QlzgCategoryDO category = new QlzgCategoryDO();
        category.setCategoryCode(CATEGORY_CODE);
        category.setCaseKind("REAL_ESTATE_TRANSACTION");
        return category;
    }

    private void stubCategory(QlzgCategoryDO category) {
        when(categoryMapper.selectVisibleByCode(TENANT_ID, CATEGORY_CODE)).thenReturn(category);
    }

    private static void assertRejected(Runnable action, String... messageContains) {
        assertRejected(action, CATEGORY_SCHEMA_INVALID, messageContains);
    }

    /**
     * 🔴 断错误码 + 若干个文案片段，而<b>不是</b>整句
     *
     * <p>{@code assertServiceException} 比的是格式化后的整句，而这些文案刻意写得很长
     * （每一句都要能独立回答「为什么这不行、后果是什么」），改一个标点就让用例变红，
     * 红得毫无信息量。反过来只断错误码又太松 —— 本类里十几条用例的错误码<b>全是</b>
     * {@code CATEGORY_SCHEMA_INVALID}，光断它等于什么都没断：
     * 「缺阈值」被写成「缺 field」也照样绿。所以片段必须断，而且要断到
     * <b>能把这一条与那一条区分开</b>的那个词。
     */
    private static void assertRejected(Runnable action, ErrorCode errorCode, String... messageContains) {
        ServiceException ex = assertThrows(ServiceException.class, action::run);
        assertEquals(errorCode.getCode(), ex.getCode(),
                "错误码应是 " + errorCode.getCode() + "，实际文案：" + ex.getMessage());
        assertNotNull(ex.getMessage());
        for (String fragment : messageContains) {
            assertTrue(ex.getMessage().contains(fragment),
                    "文案里应含「" + fragment + "」，实际是：" + ex.getMessage());
        }
        assertFalse(ex.getMessage().isBlank());
    }

}
