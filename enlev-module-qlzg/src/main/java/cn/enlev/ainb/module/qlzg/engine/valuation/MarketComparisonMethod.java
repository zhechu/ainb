package cn.enlev.ainb.module.qlzg.engine.valuation;

import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import cn.enlev.ainb.module.qlzg.engine.operator.AdjustmentChain;
import cn.enlev.ainb.module.qlzg.engine.operator.RatioCalculator;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgSubjectTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_CASE_COEFFICIENT_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_CASE_UNUSABLE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_INPUT_REQUIRED;

/**
 * 市场比较法（§8.5 的 MVP 四法之一）
 *
 * <h3>算式</h3>
 * <ol>
 *   <li>每条<b>已终选</b>案例的单价 = 总价 / 建筑面积（{@link RatioCalculator}，含口径归一：
 *       有还原价用还原价）；</li>
 *   <li>对每条单价施加五步修正链（{@link AdjustmentChain}）：
 *       交易情况 → 市场状况/时点 → 区位 → 实物 → 权益。
 *       🔴 <b>每条案例有自己的一套系数</b>，见下面那一段；</li>
 *   <li>标的单价 = 各条修正后单价的<b>算术平均</b>；</li>
 *   <li>评估值 = 标的单价 × 建筑面积。</li>
 * </ol>
 *
 * <h3>🔴 第 2 步的系数是<b>逐案</b>的，全局标量只是回退</h3>
 * 真实执业里每条可比案例与估价对象的差异各不相同：案例一朝向正南、案例三朝向西南，
 * 两者的「朝向」系数就不是同一个数。参照件（{@code 住宅测算表.xlsx}）里
 * 三个案例的类别合计分别是 103 / 101 / 98（区位）与 104 / 104 / 99（实物），
 * 而早先的实现只在循环外建<b>一套</b> {@code ChainStep} 再套给每个案例 ——
 * 纸面上写着「逐案修正」，算式里三个案例其实共用一套系数。
 *
 * <p>取值顺序是 {@link CalcContext#paramJsonNum(String, Integer)}（逐案）
 * 优先、{@link CalcContext#paramNum(String)}（标量）回退，
 * 而 🔴 <b>回退是有条件的</b>：只有 {@code source_type != FACTOR_DERIVED} 时才允许。
 * 判据挂在<b>声明的意图</b>上而不是数据形状上（「json 是否为空」）——
 * 用数据形状的话，「本该有明细却没录」与「这个方法本来就没有逐案系数」
 * 两种情况长得一模一样，前者会被静默回落到平均值：
 * 三个案例共用一个系数、比准价格接近但不等、报告照出、全程 200 无异常。
 * 缺口由 {@link #requirePerCaseCoefficients} 在跑算式<b>之前</b>一次报全。
 *
 * <p>⚠️ 逐案系数<b>不在本类聚合</b>：聚合（{@code C_k = Σc_f − (n_k−1)×100}、
 * {@code 100 ÷ C_k}）发生在口径冻结那一刻，由 {@link QlzgFactorAggregator} 做完、
 * 落进 {@code qlzg_param_snapshot.frozen_value_json}。本类只读冻结结果 ——
 * 这样「改一次因素明细」不会让一份已出报告的算式对不上，
 * 也正是快照存在的理由。
 *
 * <h3>🔴 第 3 步用算术平均，且<b>刻意不给</b>「按得分加权」这个选项</h3>
 * 按得分加权看着更精细，后果是<b>打分权重表</b>（{@code qlzg_category.case_score_weights}，
 * 机构可改）直接决定了评估值 —— 而那张表的用途是「帮评估师排序候选」，
 * 不是「决定每条案例在结论里占多少」。把它接到算式里的话，
 * 调一个 {@code +2.5} 的权重就会改一份报告的结论，而报告上写的是
 * 「经比较分析确定」，不会提到权重表。
 * 🔴 要加权，请走 I3-d 的 {@code combine_type=WEIGHTED} ——
 * 那一档强制留痕「权重是多少、理由是什么」（§11.4.3）。
 *
 * <h3>🔴 五步的顺序硬编码在本类，<b>不</b>读 {@code param_schema} 的 {@code chain_step}</h3>
 * 这两个地方是同一个顺序的两份拷贝，而这是<b>刻意</b>的：
 * {@code chain_step} 是给<b>人</b>看的声明（前端按它排表单、I3-e 的计算成果表按它排 sheet 的行），
 * 本类的常量是给<b>机器</b>用的算式顺序。
 * 让算式去读 {@code chain_step} 的话，机构改一次品类配置就能改一次算式，
 * 而 {@code engine_version} <b>不会</b>跟着升 —— 于是 §11.4.2 第 4 条
 * 「算法一改就升版本」被一条数据改动绕过了。
 * 🔴 顺序属于<b>方法</b>（{@code RealEstateAdjustmentChain} 是房地产的实现，
 * 设备与无形资产各有自己的链），不属于品类配置。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class MarketComparisonMethod implements ValuationMethod {

    /** 单价口径：建筑面积 */
    private static final String AREA_TYPE_BUILDING = "BUILDING";

    private static final String ATTR_BUILDING_AREA = "building_area";
    private static final String ATTR_AREA_TYPE = "area_type";

    /**
     * 五步修正链，<b>有序</b>，见类注释
     *
     * <p>🔴 顺序取自《房地产估价规范》的修正次序，与脚本 06 里
     * 五个 {@code adj_*} 项的 {@code chain_step} 1..5 一致
     */
    private static final List<String[]> CHAIN = List.of(
            new String[]{"adj_transaction", "交易情况修正"},
            new String[]{"adj_market_time", "市场状况修正"},
            new String[]{"adj_location", "区位修正"},
            new String[]{"adj_physical", "实物修正"},
            new String[]{"adj_equity", "权益修正"});

    private static final List<String> REQUIRED_OPERATORS = List.of(
            QlzgOperatorEnum.COMPARABLE_SELECTOR.getCode(),
            QlzgOperatorEnum.RATIO_CALCULATOR.getCode(),
            QlzgOperatorEnum.ADJUSTMENT_CHAIN.getCode());

    private static final List<String> REQUIRED_PARAM_KEYS =
            CHAIN.stream().map(item -> item[0]).toList();

    /**
     * 五步修正链的<b>参数键，按施加顺序</b>
     *
     * <p>🔴 它存在的唯一理由是<b>不让第二个人再抄一遍这五个键</b>：
     * I5 的复核 loader 要算 R34 的两个事实（{@code calc.adjustmentStepIncompleteCount} /
     * {@code calc.adjustmentChainProduct}），而它读的是 {@code input_snapshot.params} ——
     * 要读就得知道「哪几个键是修正链的步、顺序是什么」。
     * 抄一份在 loader 里的后果是：本类改了链（加第六步、换顺序），
     * R34 <b>继续按旧的五步判</b>，而它给出的结论是「修正链连乘积 = 1.02，在 [0.6, 1.6] 内」——
     * 一句<b>看起来完全可信</b>的假话，且要归档 30 年。
     *
     * <p>⚠️ 与类注释里「顺序硬编码、不读 {@code param_schema.chain_step}」那条<b>不冲突</b>：
     * 那里禁的是<b>算式去读机构可改的配置</b>，这里给的是<b>算式自己那份顺序</b>的只读视图。
     * 🔴 所以 loader 拿它去读 {@code input_snapshot}（已冻结的快照）是对的，
     * 拿它去读 {@code qlzg_param}（参数库当前值）就绕过了口径冻结 ——
     * 改一次参数库会让一份已出报告的 R34 结论跟着变。
     *
     * @return 不可变列表，五个 {@code adj_*} 键，顺序即施加顺序
     */
    public static List<String> chainParamKeys() {
        return REQUIRED_PARAM_KEYS;
    }

    /**
     * 一步修正的中文名，供复核明细与计算成果表用（{@code key → label}）
     *
     * <p>⚠️ 与 {@link #chainParamKeys()} 同源，所以两者不会漂。
     * 刻意<b>不</b>返回 {@link #CHAIN} 那个 {@code String[]}：
     * 数组是可变的，把一个内部数组交出去等于把常量本身交出去
     */
    public static String chainLabelOf(String paramKey) {
        for (String[] entry : CHAIN) {
            if (entry[0].equals(paramKey)) {
                return entry[1];
            }
        }
        return null;
    }

    private static final Set<String> REQUIRED_SUBJECT_ATTRS =
            new LinkedHashSet<>(List.of(ATTR_BUILDING_AREA, ATTR_AREA_TYPE));

    @Resource
    private QlzgCategoryService categoryService;

    // 🔴 下面这几个字段名是【实现类的 Bean 名】，那是限定符不是冗余：
    //    第二个实现落地的那天，按类型注入会挑不出来。理由见 QlzgOperator 的类注释
    @Resource
    private RatioCalculator unitPriceRatioCalculator;

    @Resource
    private AdjustmentChain realEstateAdjustmentChain;

    @Override
    public String methodCode() {
        return QlzgValuationMethodEnum.MARKET_COMPARISON.getCode();
    }

    @Override
    public List<String> requiredOperators() {
        return REQUIRED_OPERATORS;
    }

    @Override
    public boolean supports(String categoryCode) {
        if (categoryCode == null) {
            return false;
        }
        QlzgCategoryDO category = categoryService.getVisibleCategory(categoryCode);
        return QlzgSubjectTypeEnum.REAL_ESTATE.getType().equals(category.getSubjectType());
    }

    @Override
    public List<String> requiredParamKeys() {
        return REQUIRED_PARAM_KEYS;
    }

    @Override
    public Set<String> requiredSubjectAttrs() {
        return REQUIRED_SUBJECT_ATTRS;
    }

    @Override
    public boolean requiresCaseSet() {
        return true;
    }

    @Override
    public CalcResult calculate(CalcContext ctx) {
        String methodName = QlzgValuationMethodEnum.MARKET_COMPARISON.getDescription();
        List<String> missing = ctx.missingInputs(REQUIRED_PARAM_KEYS, REQUIRED_SUBJECT_ATTRS);
        if (!missing.isEmpty()) {
            throw exception(CALCULATION_INPUT_REQUIRED, methodName, String.join("、", missing));
        }

        BigDecimal buildingArea = ctx.attrNum(ATTR_BUILDING_AREA);
        if (buildingArea == null || buildingArea.signum() <= 0) {
            // 🔴 与上面 missingInputs 那一支分开报：面积「填了但是 0 或负数」
            //    不是缺件，是数据错误，而缺件的提示会把用户送去标的属性页填一个已经有了的框
            throw exception(CALCULATION_INPUT_REQUIRED, methodName,
                    ATTR_BUILDING_AREA + "（已填 " + QlzgCalcNumbers.plain(buildingArea)
                            + "，但建筑面积必须大于 0）");
        }

        requirePerCaseCoefficients(ctx, methodName);

        List<CalcResult.Step> steps = new ArrayList<>();
        Map<String, Object> disclosures = new LinkedHashMap<>(4);
        List<String> unusable = new ArrayList<>();
        List<BigDecimal> adjustedPrices = new ArrayList<>();
        int stepOrder = 1;

        for (ScoredCase scoredCase : ctx.getCaseSet()) {
            QlzgCaseDO row = scoredCase.caseRow();
            // 🔴 口径归一：有还原价用还原价。还原价是把「非正常交易情况」
            //    （亲属间转让、急售、含家具家电）拉回正常市场价之后的数，
            //    见 qlzg_case.real_price_restored 与 restore_reason 两列
            BigDecimal price = row == null ? null : row.getRealPriceRestored();
            boolean restored = price != null;
            if (!restored) {
                price = row == null ? null : row.getTransactionPrice();
            }
            String basisLabel = "单价 = " + (restored ? "还原价" : "成交价") + " / 建筑面积";
            RatioCalculator.RatioResult ratio =
                    unitPriceRatioCalculator.ratio(price, row == null ? null : row.getBuildingArea(), basisLabel);
            if (!ratio.applicable()) {
                unusable.add("案例 #" + scoredCase.caseId() + "：" + ratio.reason());
                continue;
            }

            // 🔴 链在循环【内】装配：每条案例一套系数。
            //    没有逐案系数时五次装配的结果逐字相同，与循环外装配一次等价
            List<AdjustmentChain.ChainStep> chainSteps = buildChainSteps(ctx, scoredCase.sort());
            AdjustmentChain.ChainResult chain =
                    realEstateAdjustmentChain.apply(ratio.value(), chainSteps);
            adjustedPrices.add(chain.finalValue());
            steps.add(new CalcResult.Step(stepOrder++, "case_" + scoredCase.caseId(),
                    "案例 #" + scoredCase.caseId() + " 修正后单价",
                    ratio.basisLabel() + " = " + QlzgCalcNumbers.plain(ratio.value())
                            + " 元/㎡；修正链连乘积 = " + QlzgCalcNumbers.plain(chain.product())
                            + "；修正后单价 = " + QlzgCalcNumbers.plain(chain.finalValue()) + " 元/㎡",
                    chain.finalValue()));
        }

        if (adjustedPrices.isEmpty()) {
            // 🔴 终选了案例但没有一条能算出单价 —— 与「一条都没终选」
            //    （CALCULATION_CASE_REQUIRED，装配期拦）是两种情况：
            //    前者是数据问题（案例没填面积），后者是流程问题（评估师没走完终选）
            throw exception(CALCULATION_CASE_UNUSABLE, methodName,
                    ctx.getCaseSet().size(), String.join("；", unusable));
        }

        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal price : adjustedPrices) {
            sum = sum.add(price);
        }
        BigDecimal subjectUnitPrice = QlzgCalcNumbers.scale(
                sum.divide(BigDecimal.valueOf(adjustedPrices.size()),
                        QlzgCalcNumbers.INTERMEDIATE_SCALE, QlzgCalcNumbers.ROUNDING),
                QlzgCalcNumbers.INTERMEDIATE_SCALE);
        steps.add(new CalcResult.Step(stepOrder++, "unit_price_average", "标的单价（算术平均）",
                "(" + joinPrices(adjustedPrices) + ") / " + adjustedPrices.size()
                        + " = " + QlzgCalcNumbers.plain(subjectUnitPrice) + " 元/㎡",
                subjectUnitPrice));

        BigDecimal resultValue = QlzgCalcNumbers.scale(
                subjectUnitPrice.multiply(buildingArea), QlzgCalcNumbers.RESULT_SCALE);
        steps.add(new CalcResult.Step(stepOrder, "result_value", "评估值",
                "评估值 = 标的单价 " + QlzgCalcNumbers.plain(subjectUnitPrice)
                        + " 元/㎡ × 建筑面积 " + QlzgCalcNumbers.plain(buildingArea)
                        + " ㎡ = " + QlzgCalcNumbers.plain(resultValue) + " 元",
                resultValue));

        discloseAreaType(ctx, disclosures);
        discloseCoefficientKind(ctx, disclosures);
        if (!unusable.isEmpty()) {
            // 🔴 终选了 5 条、只有 3 条能用，这件事必须留痕：
            //    R48 数的是 selected=1 的行数（5），而算式实际只用了 3 条。
            //    不留痕的话，「报告里有 5 条可比案例」与「算式里只有 3 条」
            //    这个矛盾在质询现场才被发现
            disclosures.put("unusable_cases", new ArrayList<>(unusable));
        }
        disclosures.put("average_kind", "ARITHMETIC_MEAN");
        disclosures.put("average_reason", "各条案例修正后单价取算术平均，不按打分加权："
                + "打分权重表的用途是排序候选，不是决定每条案例在结论里的占比；"
                + "要加权请走结果确定的 WEIGHTED 档（强制留痕权重与理由）");

        return CalcResult.builder()
                .resultValue(resultValue)
                .unitPrice(subjectUnitPrice)
                .formulaText("市场比较法：终选 " + adjustedPrices.size() + " 条可比案例 → 各自单价归一"
                        + " → 五步修正链（交易情况/市场状况/区位/实物/权益）→ 修正后单价算术平均 "
                        + QlzgCalcNumbers.plain(subjectUnitPrice) + " 元/㎡ × 建筑面积 "
                        + QlzgCalcNumbers.plain(buildingArea) + " ㎡ = "
                        + QlzgCalcNumbers.plain(resultValue) + " 元")
                .steps(steps)
                .disclosures(disclosures)
                .build();
    }

    /**
     * 🔴 跑算式<b>之前</b>把逐案系数的缺口一次报全
     *
     * <p>只对 {@code source_type == FACTOR_DERIVED} 的链步要求逐案系数 ——
     * 判据挂在<b>声明的意图</b>上，见类注释。其余来源用标量
     * {@code frozen_value_num} 是唯一合法行为（收益法 / 成本法就靠它）。
     *
     * <p>🔴 刻意<b>不</b>在装配链的那一刻遇到第一个缺口就抛：
     * 那样评估师要跑五次才能把三个案例的 53 项系数录全，
     * 而每一次「跑一遍看看还缺什么」都是一次完整的测算事务。
     * 这里先把全部缺口拼成一句话，一次说完。
     *
     * <p>⚠️ 校验的是 {@code ctx.getCaseSet()} 里的<b>全部</b>案例，
     * 包括那些随后会因「没填建筑面积」被判为不可用而跳过的。
     * 这是<b>刻意</b>偏严的一侧：一条案例是否可用要到算单价那一步才知道，
     * 而「系数没录全」本身就是评估师该补的事 —— 放宽的话，
     * 「录了一半就提交」会得到一次成功的测算，而缺的那几个案例静默用了平均值。
     */
    private void requirePerCaseCoefficients(CalcContext ctx, String methodName) {
        List<String> gaps = new ArrayList<>();
        for (String[] entry : CHAIN) {
            String key = entry[0];
            if (!QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType()
                    .equals(ctx.paramSourceType(key))) {
                continue;
            }
            List<String> missingSorts = new ArrayList<>();
            for (ScoredCase scoredCase : ctx.getCaseSet()) {
                if (ctx.paramJsonNum(key, scoredCase.sort()) == null) {
                    missingSorts.add(scoredCase.sort() == null
                            ? "（名次为空）" : String.valueOf(scoredCase.sort()));
                }
            }
            if (!missingSorts.isEmpty()) {
                gaps.add(entry[1] + "（" + key + "）缺案例名次 " + String.join("、", missingSorts));
            }
        }
        if (!gaps.isEmpty()) {
            throw exception(CALCULATION_CASE_COEFFICIENT_MISSING, methodName,
                    String.join("；", gaps));
        }
    }

    /**
     * 从<b>已冻结</b>的参数装配五步修正链，系数取<b>这一个案例名次</b>的那一套
     *
     * <p>🔴 系数取 {@code ctx.paramJsonNum(...)} / {@code ctx.paramNum(...)}
     * （都来自 {@code qlzg_param_snapshot}），<b>不是</b>参数库的当前值 ——
     * 取当前值的话，改一次参数库就会让一份已出报告的算式对不上，
     * 而快照存在的理由就是不让这件事发生。
     *
     * @param sort 案例名次，即 {@link ScoredCase#sort()}。🔴 <b>不是</b> {@code caseId}，
     *             理由见 {@link FrozenParam} 类注释
     */
    private List<AdjustmentChain.ChainStep> buildChainSteps(CalcContext ctx, Integer sort) {
        List<AdjustmentChain.ChainStep> steps = new ArrayList<>(CHAIN.size());
        int order = 1;
        for (String[] entry : CHAIN) {
            String key = entry[0];
            steps.add(new AdjustmentChain.ChainStep(order++, key, entry[1],
                    coefficientOf(ctx, key, sort), ctx.paramBasis(key)));
        }
        return steps;
    }

    /**
     * 一步修正对<b>这一个案例</b>的系数：逐案优先、标量回退
     *
     * <p>🔴 这里的回退<b>看起来</b>是无条件的，而它安全是因为
     * {@link #requirePerCaseCoefficients} 已经在跑算式之前把
     * 「{@code FACTOR_DERIVED} 却缺逐案系数」这条路堵死了 ——
     * 走到这里还取不到逐案系数的，只可能是本来就没有这一维的参数。
     * 🔴 所以<b>不要</b>把那个前置校验挪到别处或删掉：
     * 删掉之后本方法会把「该有明细却没录」静默兜成平均值，
     * 三个案例共用一个系数、比准价格接近但不等、报告照出、无异常。
     */
    private BigDecimal coefficientOf(CalcContext ctx, String key, Integer sort) {
        BigDecimal perCase = ctx.paramJsonNum(key, sort);
        return perCase != null ? perCase : ctx.paramNum(key);
    }

    /**
     * 🔴 每一步的系数是<b>逐案</b>的还是<b>全局标量</b>，必须留痕
     *
     * <p>不进 {@code output_snapshot} 的话，纸面上「可比因素比较及修正表」
     * 印着三个案例各一套系数，而算式其实只用了平均值 ——
     * 这个矛盾在质询现场才被发现，且没有任何一行日志能证明它发生过。
     *
     * <p>🔴 逐步各报一个，而不是整份测算报一个：
     * 五个链步的来源<b>可以</b>不同（机构只给「实物修正」录了因素明细，
     * 其余四步仍用参数库的标量），报成一个整体值会把这种混合状态说成单一状态。
     * 用 {@code LinkedHashMap} 按 {@link #CHAIN} 的顺序装配，
     * 键序确定，所以它能安全进 {@code output_snapshot}（§11.4.2 第 2 条）。
     */
    private void discloseCoefficientKind(CalcContext ctx, Map<String, Object> disclosures) {
        Map<String, Object> kinds = new LinkedHashMap<>(CHAIN.size());
        for (String[] entry : CHAIN) {
            boolean perCase = QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType()
                    .equals(ctx.paramSourceType(entry[0]));
            kinds.put(entry[0], perCase ? "PER_CASE_FACTOR" : "SCALAR");
        }
        disclosures.put("coefficient_kind", kinds);
    }

    /**
     * 🔴 单价口径不一致时必须说出来（R18 / R19 的判据来源）
     *
     * <p>案例的单价一律按 {@code qlzg_case.building_area}（建筑面积）算，
     * 所以标的的单价口径也必须是建筑面积，两边才可比。
     * 而 {@code area_type} 是评估师在标的属性里声明的口径，它可以是
     * {@code USABLE}（套内）或 {@code NET}（净）—— 此时两边<b>不可比</b>。
     * 🔴 本方法<b>不</b>做换算（没有 {@code usable_area_ratio} 的可靠来源，
     * 而一个错的换算比不换算更坏），它只把这件事写进披露，
     * 并按建筑面积口径出值 —— 与案例侧保持一致。
     */
    private void discloseAreaType(CalcContext ctx, Map<String, Object> disclosures) {
        String areaType = ctx.attrStr(ATTR_AREA_TYPE);
        disclosures.put("area_type", areaType);
        disclosures.put("unit_price_basis", "建筑面积");
        if (areaType != null && !AREA_TYPE_BUILDING.equals(areaType)) {
            disclosures.put("area_type_mismatch",
                    "标的声明的单价口径是「" + areaType + "」，而可比案例的单价一律按建筑面积计算"
                            + "（qlzg_case 没有面积口径这一列）。两者不可比，本测算按建筑面积口径出值，"
                            + "请在报告中说明这一口径差异；如需按套内口径出值，"
                            + "须先在案例侧补齐面积口径");
        }
    }

    private static String joinPrices(List<BigDecimal> prices) {
        StringBuilder sb = new StringBuilder();
        for (BigDecimal price : prices) {
            if (sb.length() > 0) {
                sb.append(" + ");
            }
            sb.append(QlzgCalcNumbers.plain(price));
        }
        return sb.toString();
    }

}
