package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultDetermineReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalcResultDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.subject.QlzgSubjectDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.calculation.QlzgCalcResultMapper;
import cn.enlev.ainb.module.qlzg.engine.operator.RatioCalculator;
import cn.enlev.ainb.module.qlzg.engine.operator.UnitPriceRatioCalculator;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcContext;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgCombineTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.project.QlzgProjectService;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.qlzg.service.subject.QlzgSubjectService;
import cn.enlev.ainb.module.qlzg.util.QlzgMoneyWords;
import cn.enlev.ainb.module.qlzg.util.QlzgPhraseRules;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_NOT_BELONG;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_NOT_SUCCESS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_CALCULATION_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_COMBINE_TYPE_INVALID;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_DETERMINATION_REASON_BAN_ONLY;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_DETERMINATION_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_DETERMINATION_REASON_TOO_SHORT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_FINAL_VALUE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_FINAL_VALUE_TOO_LARGE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_SINGLE_NEEDS_ONE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHTS_MISMATCH;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHTS_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHT_NOT_POSITIVE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHT_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALC_RESULT_WEIGHT_SUM_INVALID;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationServiceImpl.asBigDecimal;
import static cn.enlev.ainb.module.qlzg.service.calculation.QlzgCalculationServiceImpl.asMap;

/**
 * 结果确定 Service 实现 —— §11.4.3
 *
 * <h3>🔴 {@link #preview} 与 {@link #determine} 共用 {@link #assemble}，一行都不差</h3>
 * 两者的差别只有最后一步「插不插库」。分成两份实现的话，
 * 预览时看到的最终值与存下来那个数会漂 —— 而漂的表现是
 * 「我明明看着是 111 万，存下来变成 112 万」，两边都返回 200。
 *
 * <h3>🔴 {@code deviation_rate} 的公式，V5 没有给，这里是<b>定的口径</b></h3>
 * §11.4.3 只说「各方法结果的离散度」「两种方法差 40% 说明至少有一种方法的假设出了问题」，
 * 脚本 07 的 R09 只给 {@code calc.deviationRate <= p.threshold}。所以分子分母都得自己定：
 * <pre>
 *   deviation_rate = (max − min) / |min|          （min ≠ 0）
 *                  = (max − min) / |max|          （min == 0 且 max ≠ 0）
 *                  = 0                            （两者都为 0）
 * </pre>
 * 🔴 分母取<b>较小值的绝对值</b>而不是平均值：§11.4.3 那句「两种方法差 40%」，
 * 对 100 与 140 而言正好是 40/100 = 0.40；取平均值算出来是 40/120 = 0.33，
 * 与规范原文对不上。
 *
 * <p>🔴 {@code min <= 0} 那两支不是防御性代码，是<b>真会走到</b>的：
 * 假设开发法（{@code HypotheticalDevelopmentMethod}）算的是
 * 「开发完成后的价值 − 开发成本」，一个成本高于售价的项目会给出<b>负数</b>，
 * 而负数是合法的测算结果（它恰恰说明这个项目不该做）。
 * 此时若返回 {@code null}，R09 就<b>不触发</b>了 ——
 * 而 {@code [−500万, +3000万]} 是所有情形里离散度<b>最大</b>的那一种。
 * 一条在最该响的时候沉默的 WARN，比没有这条 WARN 更坏。
 *
 * <h3>🔴 {@code weights} 的值是 {@code {"weight": …, "reason": …}}，不是裸数值</h3>
 * §11.4.3 原文是「{@code weights}：加权时的权重<b>及理由</b>」，
 * 而 {@code QlzgCalcResultDO#weights} 的旧注释写的是「值是权重」。以 V5 为准：
 * 一个只有数值的权重回答不了质询现场那句「凭什么它占 60%」。
 * 🔴 键是<b>测算编号的字符串形式</b>（json 对象的键只能是字符串），
 * 而 MySQL 会按键长升序重排对象键，所以要按参与顺序渲染就读
 * {@code calculation_ids} 那个<b>数组</b>（数组不重排）。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class QlzgCalcResultServiceImpl implements QlzgCalcResultService {

    /**
     * 🔴 R08 {@code expr_params.minLen} 的<b>平台默认值副本</b>
     *
     * <p>脚本 07「处置 3」把「取舍理由不少于 50 字」归为机构可调的专业阈值，
     * 放进 R08 的 {@code expr_params}。但今天<b>没有任何表存得下机构改过的值</b>
     * （{@code qlzg_review_rule.uk_rule_code} 全局唯一，租户不可能有自己的 R08 行；
     * {@code qlzg_org_review_config} 只有 {@code review_mode} 一档开关），
     * 所以跑着的代码用的是这个常量。
     *
     * <p>🔴 由 {@code QlzgSeedRulePinTest} 钉住与种子相等。I5 接通 {@code p.*} 解析之后
     * <b>这个常量与那条钉一起删掉</b> —— 留着它就会开出第二条参数解析路径，
     * 而两条路径的回退顺序一旦不一致，就恰好复现那条钉要防的 bug。
     */
    public static final int R08_DETERMINATION_REASON_MIN_LEN = 50;

    /**
     * 🔴 R08 {@code expr_params.banPhrases} 的<b>平台默认值副本</b>，
     * 与 {@link #R08_DETERMINATION_REASON_MIN_LEN} 同一条纪律、同一条钉、同一个删除时机
     *
     * <p>R08 的 expr 是 {@code calc.determinationReasonLen >= p.minLen
     * && !calc.determinationReasonBanOnly} —— 两个事实<b>各判各的</b>：
     * 长度判<b>全文</b>，禁语判「剔完是否为空」。所以本类也是两道独立的检查，
     * 🔴 而不是一道「剔完之后还要 ≥ 50 字」。后者更严，但那是<b>另一条规则</b>，
     * 而 V5 与脚本 07 都没要求它；擅自加严的后果是一批本来合格的报告定不了稿，
     * 而评估师得到的提示指向一个规范里不存在的判据。
     */
    public static final List<String> R08_DETERMINATION_REASON_BAN_PHRASES =
            List.of("经综合分析", "综合确定");

    /**
     * 🔴 R09 {@code expr_params.threshold} 的<b>平台默认值副本</b>，同上
     *
     * <p>🔴 是<b>比率</b>不是百分数：{@code 0.20} 不是 {@code 20}。
     * 存成 20 的话 R09（{@code deviationRate <= threshold}）恒触发，
     * 而它是 WARN —— 复核清单上会一直黄着，一直黄的警告等于没有警告。
     */
    public static final BigDecimal R09_DEVIATION_THRESHOLD_DEFAULT = new BigDecimal("0.20");

    /**
     * {@code deviation_rate} 列的上限：{@code decimal(8,4)} 最大 {@code 9999.9999}
     *
     * <p>🔴 封顶而不是让它溢出：一个成本法结果接近 0 而比较法结果正常的标的，
     * 离散度能算到 {@code 10^6} 量级，MySQL 会抛
     * {@code Out of range value for column 'deviation_rate'} ——
     * 那是个<b>没有 qlzg 错误码</b>的 SQLException，前端只能显示「系统异常」。
     * 封顶之后 R09 照样触发（{@code 9999.9999 > 0.20}），
     * 而「离散度到底有多大」这件事在 {@code rangeLower} / {@code rangeUpper}
     * 两个原值里已经完整保留了。
     */
    private static final BigDecimal DEVIATION_RATE_CEILING = new BigDecimal("9999.9999");

    /**
     * 单价口径。🔴 与 {@code MarketComparisonMethod#discloseAreaType} 写进
     * {@code disclosures.unit_price_basis} 的是同一个词 —— 报告上两处单价口径必须说同一句话
     */
    private static final String UNIT_PRICE_BASIS = "建筑面积";

    /**
     * 建筑面积的标的属性键
     *
     * <p>⚠️ 这是本仓<b>第五份</b>副本（四个 {@code ValuationMethod} 各有一份私有的）。
     * 🔴 不在这里合并：那四份是各自 {@code requiredSubjectAttrs()} 的一部分，
     * 抽出来就变成「一个方法声明的必需输入引用另一个包的常量」，
     * 反而看不清每个方法要什么。真正该合的地方是 I5 的 {@code subject.*} 事实装载器 ——
     * {@code QlzgReviewFactRoots} 已经把 {@code subject} 声明成一个事实根，
     * 那份词表落地时这五处一起收。
     */
    private static final String ATTR_BUILDING_AREA = "building_area";

    /** {@code disclosures} 里单价口径那个键，与 {@code MarketComparisonMethod} 写的是同一个字面量 */
    private static final String DISCLOSURE_KEY_UNIT_PRICE_BASIS = "unit_price_basis";

    @Resource
    private QlzgCalcResultMapper calcResultMapper;
    /**
     * 🔴 注入的是 <b>Service</b> 而不是 {@code QlzgCalculationMapper}：
     * 本类要用「按标的查全部测算」那一条，而 {@code QlzgCalculationService}
     * 的注释把「不过滤状态」的理由写死了（{@code FAILED} 与 {@code STALE} 都必须可见）。
     * 直接走 Mapper 的话那条纪律就要在这里重抄一遍。
     * {@code QlzgCalculationServiceImpl} 不反向依赖本类，<b>不成环</b>
     */
    @Resource
    private QlzgCalculationService calculationService;
    @Resource
    private QlzgSubjectService subjectService;
    @Resource
    private QlzgProjectService projectService;
    /**
     * 🔴 注入<b>具体类</b>而不是 {@code RatioCalculator} 接口：
     * I15 会有第二个实现（{@code MultipleRatioCalculator}），
     * 那时按类型注入就歧义了，而字段注入的歧义<b>只在某些启动顺序下</b>才炸
     */
    @Resource
    private UnitPriceRatioCalculator unitPriceRatioCalculator;
    /**
     * 🔴 只为「综合环节自己那一行 CALC 类溯源」一件事
     *
     * <p>各次测算<b>逐步</b>的溯源在 {@code QlzgCalculationServiceImpl} 里写、
     * 编号挂在 {@code qlzg_calculation.provenance_ids} 上；本类写的是<b>综合</b>那一步
     * （「算术平均：(A + B) / 2 = C」这一句），编号挂在
     * {@code qlzg_calc_result.provenance_ids} 上。两处<b>不合并</b>，
     * 理由逐字写在那一列的注释里
     */
    @Resource
    private QlzgProvenanceService provenanceService;

    // ==================== 写 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long determine(QlzgCalcResultDetermineReqVO reqVO) {
        Assembled assembled = assemble(reqVO);
        calcResultMapper.insert(assembled.row());
        Long id = assembled.row().getId();
        writeCombineProvenance(id, assembled);
        log.info("[determine][标的({}) 综合方式({}) 结果确定({}) 最终值={} 离散度={}]",
                reqVO.getSubjectId(), assembled.row().getCombineType(), id,
                assembled.row().getFinalValue(), assembled.row().getDeviationRate());
        return id;
    }

    /**
     * 综合环节自己那一行 {@code CALC} 类溯源
     *
     * <p>🔴 写在 {@code insert} <b>之后</b>：这一行的 {@code source_id} 就是
     * 刚发出来的结果确定编号，先写溯源就拿不到它。
     * 于是本列要<b>再 UPDATE 一次</b> —— 与
     * {@code QlzgReportFieldServiceImpl#insertField} 那两次写是同一种形状
     * （两个编号互相指向，谁也不是先有的），
     * 而两边补的都是<b>业务行</b>那一次，不是去给追加式的溯源表开 update 口子。
     *
     * <p>🔴 {@code formula_text} 用的是<b>与响应里同一句</b>
     * （{@link #combineFormulaText}），不是另写一份：
     * 前端「结果确定」页显示的那句算式与档案里存的那句，
     * 只要是两份代码就一定有一天不一样，而质询时评估师举的是页面上那一句。
     *
     * <p>🔴 {@code RANGE} 与 {@code PROFESSIONAL_JUDGMENT} 两档<b>没有算式</b>，
     * {@link #combineFormulaText} 为它们写的是「由评估师定，无算式」——
     * 那句话<b>就是</b>这两档的算式文本，不是兜底：
     * 一个空白格会让读的人以为系统算不出来，而实际是人定的。
     */
    private void writeCombineProvenance(Long id, Assembled assembled) {
        QlzgCalcResultDO row = assembled.row();
        QlzgCombineTypeEnum combineType = QlzgCombineTypeEnum.of(row.getCombineType());
        List<QlzgCalculationDO> calculations = assembled.calculations();
        BigDecimal[] range = bounds(calculations);
        String formulaText = combineFormulaText(combineType, calculations, row.getWeights(),
                row.getFinalValue(), range[0], range[1]);
        if (formulaText == null) {
            // 🔴 走不到：combineType 与 finalValue 在 assemble 里都已校验非空。
            //    真走到了就说明上面那个校验被谁放宽了，此时不写、只响 ——
            //    写一行 formula_text 为空的 CALC 会被
            //    QlzgProvenanceServiceImpl 直接抛回来，整个结果确定失败
            log.warn("[writeCombineProvenance][结果确定({}) 算不出综合算式文本，跳过溯源]", id);
            return;
        }
        Long provenanceId = provenanceService.create(QlzgProvenanceService.CreateCommand.builder()
                // 🔴 report_id 留空：结果确定发生在建报告之前，
                //    回填是 QlzgReportServiceImpl#bindEvidence 的义务（脚本 15 的对价）
                .sourceType(QlzgProvenanceSourceTypeEnum.CALC)
                .sourceId(id)
                .locator("结果确定：" + (combineType == null ? row.getCombineType()
                        : combineType.getDescription()))
                .snapshotText(buildCombineSnapshotText(row, combineType, calculations, formulaText))
                // 🔴 刻意【不传】snapshotAt：证据就是在写下这一刻固定的，
                //    而 QlzgProvenanceServiceImpl 对空值取的正是 now()。
                //    在这里自己取一次 now() 只是把同一个时间戳抄两遍，
                //    代价却是往【算法路径】上搬了一个时钟 ——
                //    QlzgCalcPathDisciplineGuardTest 的判据④禁的就是这个
                //    （它禁的不是「用了当前时间」，是「算法路径上出现不确定的源」，
                //    而这一列既不进 input_snapshot / output_snapshot 也不进指纹）。
                //    ⚠️ 要传 snapshotAt 的只有「证据固定在别的那一刻」的写入点：
                //    参数口径快照传 frozenAt，人工录入与话术传确认/评审时刻
                .formulaText(formulaText)
                .build());
        row.setProvenanceIds(List.of(provenanceId));
        calcResultMapper.updateById(row);
        log.info("[writeCombineProvenance][结果确定({}) → CALC 类溯源({})]", id, provenanceId);
    }

    /**
     * 综合那一行的原文快照：算式 ＋ 取舍理由 ＋（加权档还要）每一条权重的依据
     *
     * <p>🔴 三段都要，因为它们答的是<b>三个不同的问题</b>：
     * 算式答「怎么算的」、取舍理由答「为什么取这个数」（R08 强制不少于 50 字）、
     * 权重依据答「凭什么这一条占 0.6」（R08 的另一半，
     * {@code CALC_RESULT_WEIGHT_REASON_REQUIRED} 在写入时就强制了）。
     * 只存算式的话，加权平均那一档在档案里就是一串乘加 ——
     * 而那串乘加里<b>唯一需要人来辩护的</b>恰好是权重。
     *
     * <p>🔴 全部取自<b>已经落库的那一行</b>，不重算：
     * 快照的语义是「当时系统拿到了什么」，重算一遍拿到的是「现在会算出什么」，
     * 而标的的建筑面积在这两步之间被人改过的话，两者不一样
     */
    private static String buildCombineSnapshotText(QlzgCalcResultDO row,
                                                   QlzgCombineTypeEnum combineType,
                                                   List<QlzgCalculationDO> calculations,
                                                   String formulaText) {
        StringBuilder sb = new StringBuilder(formulaText);
        sb.append("\n取舍理由：").append(row.getDeterminationReason());
        if (combineType != null && combineType.requiresWeights() && row.getWeights() != null) {
            sb.append("\n权重依据：");
            for (QlzgCalculationDO calculation : calculations) {
                Map<String, Object> one = weightOf(row.getWeights(), calculation.getId());
                if (one == null) {
                    continue;
                }
                sb.append("\n  · ").append(methodName(calculation)).append("（测算 #")
                        .append(calculation.getId()).append("）权重 ")
                        .append(QlzgCalcNumbers.plain(asBigDecimal(one.get("weight"))))
                        .append("：").append(one.get("reason"));
            }
        }
        return sb.toString();
    }

    @Override
    public QlzgCalcResultRespVO preview(QlzgCalcResultDetermineReqVO reqVO) {
        Assembled assembled = assemble(reqVO);
        // 🔴 不插库，所以 id 与 createTime 恒为 null —— 那就是「这是预览」的判据
        return toRespVO(assembled.row(), assembled.subject(), assembled.calculations(),
                assembled.unitPrice());
    }

    /**
     * 校验 + 计算，装配出一个<b>还没插库</b>的 {@link QlzgCalcResultDO}
     *
     * <p>🔴 校验顺序「参与了什么 → 权重 → 结论 → 理由」，全部在写库之前，理由见接口注释。
     */
    private Assembled assemble(QlzgCalcResultDetermineReqVO reqVO) {
        // ========== ① 标的与项目 ==========
        QlzgSubjectDO subject = subjectService.validateSubjectExists(reqVO.getSubjectId());
        // 🔴 只借它的校验，不留返回值：本类不读项目上任何一列。
        //    留一个没人读的局部变量，下一个人会以为「项目参与了计算」
        projectService.validateProjectModifiable(subject.getProjectId());

        // ========== ② 综合方式 ==========
        QlzgCombineTypeEnum combineType = QlzgCombineTypeEnum.of(reqVO.getCombineType());
        if (combineType == null) {
            throw exception(CALC_RESULT_COMBINE_TYPE_INVALID, reqVO.getCombineType());
        }

        // ========== ③ 参与了什么 ==========
        List<Long> calculationIds = reqVO.getCalculationIds() == null
                ? Collections.emptyList() : reqVO.getCalculationIds();
        if (calculationIds.isEmpty()) {
            throw exception(CALC_RESULT_CALCULATION_REQUIRED);
        }
        Map<Long, Integer> occurrences = new LinkedHashMap<>();
        for (Long calculationId : calculationIds) {
            occurrences.merge(calculationId, 1, Integer::sum);
        }
        for (Map.Entry<Long, Integer> entry : occurrences.entrySet()) {
            if (entry.getValue() > 1) {
                throw exception(CALC_RESULT_CALCULATION_DUPLICATE, entry.getKey(), entry.getValue());
            }
        }
        // 🔴 一次查全，不逐条查：既避免 N+1，也让「不属于本标的」这个判据
        //    与「参与清单」用的是同一份数据（逐条查的话，越权的那一条会落到
        //    CALCULATION_NOT_EXISTS 上，而它真正的问题是「不是这个标的的」）
        Map<Long, QlzgCalculationDO> byId = new LinkedHashMap<>();
        for (QlzgCalculationDO calculation
                : calculationService.getCalculationListBySubjectId(subject.getId())) {
            byId.put(calculation.getId(), calculation);
        }
        List<QlzgCalculationDO> calculations = new ArrayList<>(calculationIds.size());
        for (Long calculationId : calculationIds) {
            QlzgCalculationDO calculation = byId.get(calculationId);
            if (calculation == null) {
                throw exception(CALC_RESULT_CALCULATION_NOT_BELONG, calculationId, subject.getId());
            }
            if (!QlzgCalculationStatusEnum.SUCCESS.getStatus().equals(calculation.getStatus())) {
                throw exception(CALC_RESULT_CALCULATION_NOT_SUCCESS, calculationId,
                        methodName(calculation), statusName(calculation.getStatus()));
            }
            calculations.add(calculation);
        }
        if (combineType == QlzgCombineTypeEnum.SINGLE && calculations.size() != 1) {
            throw exception(CALC_RESULT_SINGLE_NEEDS_ONE, calculations.size(),
                    joinMethodNames(calculations));
        }

        // ========== ④ 离散度（R09）==========
        // 🔴 区间上下界就是这一个 min/max，与 toRespVO 里渲染的 rangeLower/rangeUpper
        //    是同一份口径，所以两处都走 bounds()，不在这里另写一遍循环
        BigDecimal[] bounds = bounds(calculations);
        BigDecimal lower = bounds[0];
        BigDecimal upper = bounds[1];
        BigDecimal deviationRate = deviationRate(lower, upper);

        // ========== ⑤ 权重（WEIGHTED 档）==========
        Map<String, Object> weights = combineType.requiresWeights()
                ? validateWeights(calculationIds, reqVO.getWeights())
                // 🔴 其余四档【忽略】提交上来的权重，与 finalValue 在前三档被忽略是同一条规则：
                //    两者都不参与计算，所以忽略不会改变任何数值。
                //    存下来的话，翻档案的人会以为那份权重生效了
                : null;

        // ========== ⑥ 最终评估值 ==========
        BigDecimal finalValue = resolveFinalValue(combineType, reqVO, calculations, weights, lower, upper);

        // ========== ⑦ 取舍理由（R08 的写时前置）==========
        validateDeterminationReason(reqVO.getDeterminationReason());

        // ========== ⑧ 单价与大写金额 ==========
        UnitPrice unitPrice = resolveUnitPrice(combineType, calculations, finalValue, subject);

        QlzgCalcResultDO row = new QlzgCalcResultDO();
        // 🔴 report_id 留空：脚本 15 把它放开为可空，对价是 I4 成文时调 bindReport 回填
        row.setSubjectId(subject.getId());
        row.setCalculationIds(List.copyOf(calculationIds));
        row.setCombineType(combineType.getType());
        row.setWeights(weights);
        row.setFinalValue(finalValue);
        row.setFinalUnitPrice(unitPrice.value());
        row.setFinalValueInWords(QlzgMoneyWords.toWords(finalValue));
        row.setValueType(StrUtil.trimToNull(reqVO.getValueType()));
        row.setDeterminationReason(reqVO.getDeterminationReason().trim());
        row.setDeviationRate(deviationRate);
        // 🔴 provenance_ids 在【这里】留空，由 determine 插库之后回填（writeCombineProvenance）：
        //    那一行的 source_id 就是本行的编号，而编号要到 insert 才有。
        //    preview 共用本方法，所以写溯源绝不能放在这里 —— 预览不落库、也就不该留下证据。
        // 🔴 本列存的是【综合环节自己】的溯源。绝不把各次测算的 provenance_ids 合并进来 ——
        //    合并之后「这个数字的依据」与「这个权重的依据」在报告上会渲染成同一段，
        //    而质询问的是前者
        return new Assembled(row, subject, calculations, unitPrice);
    }

    // ==================== 读 ====================

    @Override
    public QlzgCalcResultDO getCalcResult(Long id) {
        return id == null ? null : calcResultMapper.selectById(id);
    }

    @Override
    public QlzgCalcResultDO validateCalcResultExists(Long id) {
        QlzgCalcResultDO calcResult = getCalcResult(id);
        if (calcResult == null) {
            throw exception(CALC_RESULT_NOT_EXISTS);
        }
        return calcResult;
    }

    @Override
    public QlzgCalcResultDO getLatestBySubjectId(Long subjectId) {
        return subjectId == null ? null : calcResultMapper.selectLatestBySubjectId(subjectId);
    }

    @Override
    public QlzgCalcResultRespVO getLatestCalcResultRespVOBySubjectId(Long subjectId) {
        QlzgCalcResultDO row = getLatestBySubjectId(subjectId);
        if (row == null) {
            return null;
        }
        QlzgSubjectDO subject = subjectService.getSubject(row.getSubjectId());
        return toRespVO(row, subject, loadCalculations(row), null);
    }

    @Override
    public List<QlzgCalcResultDO> getCalcResultListBySubjectId(Long subjectId) {
        return subjectId == null ? Collections.emptyList()
                : calcResultMapper.selectListBySubjectId(subjectId);
    }

    @Override
    public QlzgCalcResultRespVO getCalcResultRespVO(Long id) {
        QlzgCalcResultDO row = validateCalcResultExists(id);
        QlzgSubjectDO subject = subjectService.getSubject(row.getSubjectId());
        return toRespVO(row, subject, loadCalculations(row), null);
    }

    @Override
    public List<QlzgCalcResultRespVO> getCalcResultRespListBySubjectId(Long subjectId) {
        List<QlzgCalcResultDO> list = getCalcResultListBySubjectId(subjectId);
        if (list.isEmpty()) {
            return Collections.emptyList();
        }
        // 🔴 全部行同属一个标的，所以标的与测算各查一次，不逐行查
        QlzgSubjectDO subject = subjectService.getSubject(subjectId);
        Map<Long, QlzgCalculationDO> byId = new LinkedHashMap<>();
        for (QlzgCalculationDO calculation : calculationService.getCalculationListBySubjectId(subjectId)) {
            byId.put(calculation.getId(), calculation);
        }
        List<QlzgCalcResultRespVO> result = new ArrayList<>(list.size());
        for (QlzgCalcResultDO row : list) {
            result.add(toRespVO(row, subject, pick(row.getCalculationIds(), byId), null));
        }
        return result;
    }

    @Override
    public int bindReport(Long reportId, Collection<Long> ids) {
        int updated = calcResultMapper.bindReport(reportId, ids);
        int expected = ids == null ? 0 : ids.size();
        if (updated != expected) {
            // 🔴 不抛，但要响：抛的话「重新出稿」这个动作会整个失败
            //    （而那恰好是复核打回来之后要做的事）
            log.warn("[bindReport][报告({}) 要挂 {} 条结果确定，实际挂上 {} 条 —— 差的那些已经有报告了]",
                    reportId, expected, updated);
        }
        return updated;
    }

    private List<QlzgCalculationDO> loadCalculations(QlzgCalcResultDO row) {
        Map<Long, QlzgCalculationDO> byId = new LinkedHashMap<>();
        for (QlzgCalculationDO calculation
                : calculationService.getCalculationListBySubjectId(row.getSubjectId())) {
            byId.put(calculation.getId(), calculation);
        }
        return pick(row.getCalculationIds(), byId);
    }

    /**
     * 按 {@code calculation_ids} 的顺序取出参与的那几次测算
     *
     * <p>🔴 取不到的<b>跳过</b>而不是抛：本行存下来之后，那次测算可能被删（逻辑删除）。
     * 一份三年前的档案不该因为依据行被清理就打不开 ——
     * 而 {@code final_value} 与 {@code determination_reason} 这两样<b>结论</b>都在本行上，
     * 少几条依据不影响它自证。
     */
    private static List<QlzgCalculationDO> pick(List<Long> ids, Map<Long, QlzgCalculationDO> byId) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        List<QlzgCalculationDO> picked = new ArrayList<>(ids.size());
        for (Long id : ids) {
            QlzgCalculationDO calculation = byId.get(id);
            if (calculation != null) {
                picked.add(calculation);
            }
        }
        return picked;
    }

    // ==================== 装配 RespVO ====================

    /**
     * 装配 RespVO
     *
     * @param unitPrice 单价与其口径。<b>可为 null</b>：读一条<b>已存</b>的行时传 null，
     *                  本方法自己重算 —— 🔴 但只用重算结果的<b>口径与原因两句话</b>，
     *                  单价的<b>数值</b>一律取 {@code row.final_unit_price}（见方法体里那段注释）；
     *                  {@link #preview} 传 {@link #assemble} 已经算好的那一份，不重算
     */
    private QlzgCalcResultRespVO toRespVO(QlzgCalcResultDO row, QlzgSubjectDO subject,
                                          List<QlzgCalculationDO> calculations, UnitPrice unitPrice) {
        QlzgCalcResultRespVO vo = new QlzgCalcResultRespVO();
        vo.setId(row.getId());
        vo.setReportId(row.getReportId());
        vo.setSubjectId(row.getSubjectId());
        vo.setSubjectName(subject == null ? null : subject.getSubjectName());
        vo.setCalculationIds(row.getCalculationIds());
        vo.setCombineType(row.getCombineType());
        QlzgCombineTypeEnum combineType = QlzgCombineTypeEnum.of(row.getCombineType());
        vo.setCombineTypeDescription(combineType == null ? null : combineType.getDescription());
        vo.setWeights(row.getWeights());
        vo.setFinalValue(row.getFinalValue());
        vo.setFinalValueInWords(row.getFinalValueInWords());
        vo.setValueType(row.getValueType());
        vo.setDeterminationReason(row.getDeterminationReason());
        vo.setDeviationRate(row.getDeviationRate());
        vo.setDeviationWarning(deviationWarning(row.getDeviationRate()));
        // 🔴 原样透出，不重算也不补：这一列在 insert 之后由 writeCombineProvenance 回填，
        //    preview 那一支的 row 还没有编号（也就没有溯源行），此时它就是 null ——
        //    一个「还没确定下来」的结论不该声称自己已有依据
        vo.setProvenanceIds(row.getProvenanceIds());
        vo.setCreateTime(row.getCreateTime());

        BigDecimal[] bounds = bounds(calculations);
        vo.setRangeLower(bounds[0]);
        vo.setRangeUpper(bounds[1]);

        // 🔴 单价的【数值】恒取库里存下来的那一份，重算的只用来补口径与原因两句话。
        //    反过来的话，改一次标的的建筑面积就会让一份已出报告的单价悄悄变，
        //    而 final_value 不动 —— 两个数从此对不上，且没有任何东西提示这件事发生过
        vo.setFinalUnitPrice(row.getFinalUnitPrice());
        UnitPrice resolved = unitPrice != null ? unitPrice
                : resolveUnitPrice(combineType, calculations, row.getFinalValue(), subject);
        if (resolved != null) {
            vo.setUnitPriceBasis(resolved.basis());
            // 🔴 存下来那一份有值时不给原因：一个既有单价又写着「算不出单价的原因」的响应，
            //    前端两句都渲染的话读的人会以为这个单价是错的
            vo.setUnitPriceReason(row.getFinalUnitPrice() == null ? resolved.reason() : null);
        }

        vo.setCombineFormulaText(combineFormulaText(combineType, calculations, row.getWeights(),
                row.getFinalValue(), bounds[0], bounds[1]));
        vo.setParticipants(toParticipants(calculations, row.getWeights()));
        return vo;
    }

    private List<QlzgCalcResultRespVO.Participant> toParticipants(List<QlzgCalculationDO> calculations,
                                                                  Map<String, Object> weights) {
        List<QlzgCalcResultRespVO.Participant> participants = new ArrayList<>(calculations.size());
        for (QlzgCalculationDO calculation : calculations) {
            QlzgCalcResultRespVO.Participant participant = new QlzgCalcResultRespVO.Participant();
            participant.setCalculationId(calculation.getId());
            participant.setMethodCode(calculation.getMethodCode());
            participant.setMethodName(methodName(calculation));
            participant.setStatus(calculation.getStatus());
            participant.setResultValue(calculation.getResultValue());
            Map<String, Object> one = weightOf(weights, calculation.getId());
            if (one != null) {
                participant.setWeight(asBigDecimal(one.get("weight")));
                Object reason = one.get("reason");
                participant.setWeightReason(reason == null ? null : reason.toString());
            }
            participants.add(participant);
        }
        return participants;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> weightOf(Map<String, Object> weights, Long calculationId) {
        if (weights == null || calculationId == null) {
            return null;
        }
        Object raw = weights.get(String.valueOf(calculationId));
        return raw instanceof Map ? (Map<String, Object>) raw : null;
    }

    // ==================== 计算 ====================

    /**
     * 权重校验，返回<b>要落库</b>的那一份（{@code LinkedHashMap}，键是测算编号的字符串）
     */
    private static Map<String, Object> validateWeights(List<Long> calculationIds,
                                                       List<QlzgCalcResultDetermineReqVO.WeightItem> items) {
        if (items == null || items.isEmpty()) {
            throw exception(CALC_RESULT_WEIGHTS_REQUIRED);
        }
        Map<String, Object> weights = CalcContext.newOrderedMap();
        Map<Long, Integer> occurrences = new LinkedHashMap<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (QlzgCalcResultDetermineReqVO.WeightItem item : items) {
            if (item == null || item.getCalculationId() == null) {
                continue;
            }
            Long calculationId = item.getCalculationId();
            occurrences.merge(calculationId, 1, Integer::sum);
            if (StrUtil.isBlank(item.getReason())) {
                throw exception(CALC_RESULT_WEIGHT_REASON_REQUIRED, calculationId);
            }
            if (item.getWeight().signum() <= 0) {
                throw exception(CALC_RESULT_WEIGHT_NOT_POSITIVE, calculationId,
                        QlzgCalcNumbers.plain(item.getWeight()));
            }
            sum = sum.add(item.getWeight());
            Map<String, Object> one = CalcContext.newOrderedMap();
            one.put("weight", item.getWeight());
            one.put("reason", item.getReason().trim());
            weights.put(String.valueOf(calculationId), one);
        }
        // 🔴 结构（谁有权重）先于数值（权重之和），两条都是 BLOCK 级的写时校验，
        //    而顺序决定了评估师先改哪一处：清单对不上的时候，「之和」这个数根本没有意义 ——
        //    补上漏掉的那一项之和自然就变了。反过来先报 042 的话，
        //    他会把每一项都除以 1.5 让和变成 1，得到一份【和对了、覆盖面仍然错】的权重，
        //    然后在第二次提交时才看到 039 —— 两个来回，而第一次的修改是白做的
        // 🔴 两个方向的差都要报，且重复也算对不上：
        //    同一条测算给了两次权重的话，Set 差集看不出来（它去重了），
        //    而它会让那条测算在加权和里占两份
        Set<Long> participating = new LinkedHashSet<>(calculationIds);
        Set<Long> weighted = new LinkedHashSet<>(occurrences.keySet());
        List<String> problems = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : occurrences.entrySet()) {
            if (entry.getValue() > 1) {
                problems.add("测算「" + entry.getKey() + "」的权重给了 " + entry.getValue() + " 次");
            }
        }
        List<Long> missing = new ArrayList<>(participating);
        missing.removeAll(weighted);
        if (!missing.isEmpty()) {
            problems.add("这些参与的测算没有权重 " + missing);
        }
        List<Long> extra = new ArrayList<>(weighted);
        extra.removeAll(participating);
        if (!extra.isEmpty()) {
            problems.add("这些没有参与的测算给了权重 " + extra);
        }
        if (!problems.isEmpty()) {
            throw exception(CALC_RESULT_WEIGHTS_MISMATCH, String.join("；", problems));
        }
        // 🔴 用【提交上来的原值】校验之和，不归一化到 4 位再校验：
        //    归一化之后「校验通过的那一组数」与「落库的那一组数」就不是同一组了，
        //    而 0.33335 归一到 4 位是 0.3334，三项之和会从 1.00005 变成 1.0001
        if (sum.compareTo(BigDecimal.ONE) != 0) {
            throw exception(CALC_RESULT_WEIGHT_SUM_INVALID, QlzgCalcNumbers.plain(sum));
        }
        return weights;
    }

    /**
     * 定最终评估值
     *
     * <p>🔴 三档由服务端算（{@code SINGLE} / {@code ARITHMETIC_MEAN} / {@code WEIGHTED}），
     * 两档由评估师给（{@code RANGE} / {@code PROFESSIONAL_JUDGMENT}）。
     * 前三档<b>忽略</b>提交上来的值而不是报错，理由写在
     * {@code QlzgCalcResultDetermineReqVO#finalValue} 的注释里。
     *
     * <p>🔴 五档都要求最终值非空：{@code final_value} 列虽然可空，
     * 但为 NULL 的话 {@code final_value_in_words} 也是 NULL，
     * 而 R07（大小写金额一致，BLOCK）读的就是后者 —— 恒命中，报告永远定不了稿。
     */
    private static BigDecimal resolveFinalValue(QlzgCombineTypeEnum combineType,
                                                QlzgCalcResultDetermineReqVO reqVO,
                                                List<QlzgCalculationDO> calculations,
                                                Map<String, Object> weights,
                                                BigDecimal lower, BigDecimal upper) {
        BigDecimal value = switch (combineType) {
            case SINGLE -> calculations.get(0).getResultValue();
            case ARITHMETIC_MEAN -> arithmeticMean(calculations);
            case WEIGHTED -> weightedSum(calculations, weights);
            case RANGE, PROFESSIONAL_JUDGMENT -> reqVO.getFinalValue();
        };
        if (value == null) {
            throw exception(CALC_RESULT_FINAL_VALUE_REQUIRED, combineType.getDescription());
        }
        value = QlzgCalcNumbers.scale(value, QlzgCalcNumbers.RESULT_SCALE);
        if (combineType == QlzgCombineTypeEnum.RANGE
                && (value.compareTo(lower) < 0 || value.compareTo(upper) > 0)) {
            throw exception(CALC_RESULT_FINAL_VALUE_OUT_OF_RANGE, QlzgCalcNumbers.plain(value),
                    QlzgCalcNumbers.plain(lower), QlzgCalcNumbers.plain(upper));
        }
        // 🔴 先拦上限再交给 QlzgMoneyWords：那边抛的是 IllegalArgumentException，
        //    它没有 qlzg 错误码，前端只能显示「系统异常」。
        //    上限读的是 QlzgMoneyWords.MAX_YUAN_EXCLUSIVE 本身，不是本地抄的一份 ——
        //    两份一旦漂开，这道前置拦截就形同虚设
        if (value.abs().compareTo(QlzgMoneyWords.MAX_YUAN_EXCLUSIVE) >= 0) {
            throw exception(CALC_RESULT_FINAL_VALUE_TOO_LARGE, QlzgCalcNumbers.plain(value),
                    QlzgMoneyWords.MAX_YUAN_EXCLUSIVE.toPlainString());
        }
        return value;
    }

    /**
     * 算术平均。🔴 中间用 {@link QlzgCalcNumbers#INTERMEDIATE_SCALE}，
     * <b>只在最后舍入一次</b>到 {@link QlzgCalcNumbers#RESULT_SCALE} ——
     * 在中间就 {@code setScale(2)} 的话，项数不同会让末位漂，而 D5 判据①比的是文本哈希
     */
    private static BigDecimal arithmeticMean(List<QlzgCalculationDO> calculations) {
        BigDecimal sum = BigDecimal.ZERO;
        int count = 0;
        for (QlzgCalculationDO calculation : calculations) {
            BigDecimal value = calculation.getResultValue();
            if (value == null) {
                continue;
            }
            sum = sum.add(value);
            count++;
        }
        return count == 0 ? null : QlzgCalcNumbers.scale(
                sum.divide(BigDecimal.valueOf(count), QlzgCalcNumbers.INTERMEDIATE_SCALE,
                        QlzgCalcNumbers.ROUNDING),
                QlzgCalcNumbers.RESULT_SCALE);
    }

    /** 加权和。中间精度同 {@link #arithmeticMean} */
    private static BigDecimal weightedSum(List<QlzgCalculationDO> calculations, Map<String, Object> weights) {
        BigDecimal sum = BigDecimal.ZERO;
        boolean any = false;
        for (QlzgCalculationDO calculation : calculations) {
            BigDecimal value = calculation.getResultValue();
            Map<String, Object> one = weightOf(weights, calculation.getId());
            BigDecimal weight = one == null ? null : asBigDecimal(one.get("weight"));
            if (value == null || weight == null) {
                continue;
            }
            sum = sum.add(value.multiply(weight).setScale(QlzgCalcNumbers.INTERMEDIATE_SCALE,
                    QlzgCalcNumbers.ROUNDING));
            any = true;
        }
        return any ? QlzgCalcNumbers.scale(sum, QlzgCalcNumbers.RESULT_SCALE) : null;
    }

    /** 离散度，公式与 {@code min <= 0} 那两支的理由见类注释 */
    private static BigDecimal deviationRate(BigDecimal lower, BigDecimal upper) {
        if (lower == null || upper == null) {
            return QlzgCalcNumbers.scale(BigDecimal.ZERO, QlzgCalcNumbers.RATE_SCALE);
        }
        BigDecimal spread = upper.subtract(lower);
        if (spread.signum() == 0) {
            return QlzgCalcNumbers.scale(BigDecimal.ZERO, QlzgCalcNumbers.RATE_SCALE);
        }
        BigDecimal base = lower.abs().signum() != 0 ? lower.abs() : upper.abs();
        BigDecimal rate = QlzgCalcNumbers.divide(spread, base, QlzgCalcNumbers.RATE_SCALE);
        if (rate == null) {
            return QlzgCalcNumbers.scale(BigDecimal.ZERO, QlzgCalcNumbers.RATE_SCALE);
        }
        return rate.compareTo(DEVIATION_RATE_CEILING) > 0 ? DEVIATION_RATE_CEILING : rate;
    }

    /**
     * R09 的<b>预选</b>警示，形状与召回面板那条 R32 警示一致（I2-e 已与用户确认）
     *
     * @return 未超阈值时返回 {@code null}。🔴 不返回空串：恒为空的字段是噪音，
     *         而前端要判的是「有没有这句话」
     */
    private static String deviationWarning(BigDecimal deviationRate) {
        if (deviationRate == null
                || deviationRate.compareTo(R09_DEVIATION_THRESHOLD_DEFAULT) <= 0) {
            return null;
        }
        return "各方法结果相差 "
                + QlzgCalcNumbers.plain(deviationRate.multiply(BigDecimal.valueOf(100))
                        .setScale(QlzgCalcNumbers.RESULT_SCALE, QlzgCalcNumbers.ROUNDING))
                + "%（离散度 " + QlzgCalcNumbers.plain(deviationRate) + "），超过 R09 的阈值 "
                + QlzgCalcNumbers.plain(R09_DEVIATION_THRESHOLD_DEFAULT)
                + "：复核会打 WARN（不拦定稿），请在取舍理由里说明是否有一种方法的假设不成立";
    }

    /**
     * R08 的<b>写时前置</b>：非空 → ≥ 50 字 → 剔掉禁语之后还剩东西
     *
     * <p>🔴 三道<b>各判各的</b>，与 R08 的 expr 一一对应，见
     * {@link #R08_DETERMINATION_REASON_BAN_PHRASES} 的注释。
     */
    private static void validateDeterminationReason(String reason) {
        if (StrUtil.isBlank(reason)) {
            throw exception(CALC_RESULT_DETERMINATION_REASON_REQUIRED);
        }
        String text = reason.trim();
        if (text.length() < R08_DETERMINATION_REASON_MIN_LEN) {
            throw exception(CALC_RESULT_DETERMINATION_REASON_TOO_SHORT, text.length(),
                    R08_DETERMINATION_REASON_MIN_LEN);
        }
        if (stripBanPhrases(text).isEmpty()) {
            throw exception(CALC_RESULT_DETERMINATION_REASON_BAN_ONLY,
                    String.join("、", R08_DETERMINATION_REASON_BAN_PHRASES));
        }
    }

    /**
     * 剔掉禁语，再剔掉标点与空白
     *
     * <p>🔴 实现<b>不在这里</b>，在 {@link QlzgPhraseRules#stripToSubstance}：
     * 复核期的 {@code calc.determinationReasonBanOnly} 用的是同一个判据，
     * 两份实现漂开的形状是「写的时候通过了、复核时命中了」——
     * 评估师据此得出的结论会是「这规则是坏的」，进而要求关掉规则引擎。
     */
    private static String stripBanPhrases(String reason) {
        return QlzgPhraseRules.stripToSubstance(reason, R08_DETERMINATION_REASON_BAN_PHRASES);
    }

    /**
     * 定单价
     *
     * <p>🔴 {@code SINGLE} 档<b>优先取那一次测算自己的单价</b>
     * （{@code output_snapshot.unit_price}），不重算：
     * 比较法的单价是「各条可比案例修正后单价的算术平均」，
     * 而 {@code result_value} 是它乘以建筑面积<b>再舍入到 2 位</b>的结果 ——
     * 拿 {@code result_value ÷ 建筑面积} 反推回去会与测算详情页显示的那个单价差几分钱。
     * 同一份报告的两个页面各说一个单价，质询现场的答案是「不可靠」。
     *
     * <p>其余四档只能反推：多方法综合出来的值不对应任何一次测算的单价口径。
     */
    private UnitPrice resolveUnitPrice(QlzgCombineTypeEnum combineType,
                                       List<QlzgCalculationDO> calculations,
                                       BigDecimal finalValue, QlzgSubjectDO subject) {
        if (combineType == QlzgCombineTypeEnum.SINGLE && !calculations.isEmpty()) {
            Map<String, Object> output = asMap(calculations.get(0).getOutputSnapshot());
            BigDecimal engineUnitPrice = asBigDecimal(output.get(
                    QlzgCalculationServiceImpl.OUT_KEY_UNIT_PRICE));
            if (engineUnitPrice != null) {
                Object basis = asMap(output.get(QlzgCalculationServiceImpl.OUT_KEY_DISCLOSURES))
                        .get(DISCLOSURE_KEY_UNIT_PRICE_BASIS);
                return new UnitPrice(engineUnitPrice,
                        basis == null ? UNIT_PRICE_BASIS : basis.toString(), null);
            }
        }
        // 🔴 经 CalcContext 读属性而不是自己 new BigDecimal(double)：
        //    Jackson 把 JSON 数字反序列化成 Object 时可能给 Double，
        //    new BigDecimal(120.5d) 会把二进制近似值整个展开成六十多位，那一串会印到报告上
        BigDecimal area = CalcContext.builder().subjectAttrs(subject == null ? null : subject.getAttrs())
                .build().attrNum(ATTR_BUILDING_AREA);
        RatioCalculator.RatioResult ratio =
                unitPriceRatioCalculator.ratio(finalValue, area, UNIT_PRICE_BASIS);
        return ratio.applicable()
                ? new UnitPrice(QlzgCalcNumbers.scale(ratio.value(), QlzgCalcNumbers.RESULT_SCALE),
                        ratio.basisLabel(), null)
                // 🔴 算不出来就给一句原因，不留一个空白格：
                //    读的人会以为单价是 0
                : new UnitPrice(null, ratio.basisLabel(), ratio.reason());
    }

    /** 综合算式文本，读时算。理由见 {@code QlzgCalcResultRespVO#combineFormulaText} */
    private static String combineFormulaText(QlzgCombineTypeEnum combineType,
                                             List<QlzgCalculationDO> calculations,
                                             Map<String, Object> weights, BigDecimal finalValue,
                                             BigDecimal lower, BigDecimal upper) {
        if (combineType == null || finalValue == null) {
            return null;
        }
        String finalText = QlzgCalcNumbers.plain(finalValue) + " 元";
        return switch (combineType) {
            case SINGLE -> calculations.isEmpty() ? null
                    : "单一方法：" + methodName(calculations.get(0)) + "（测算 #"
                            + calculations.get(0).getId() + "）结果 "
                            + QlzgCalcNumbers.plain(calculations.get(0).getResultValue())
                            + " 元 → 最终评估值 " + finalText;
            case ARITHMETIC_MEAN -> "算术平均：(" + join(calculations,
                    calculation -> QlzgCalcNumbers.plain(calculation.getResultValue()), " + ")
                    + ") / " + calculations.size() + " = " + finalText;
            case WEIGHTED -> "加权平均：" + join(calculations, calculation -> {
                Map<String, Object> one = weightOf(weights, calculation.getId());
                BigDecimal weight = one == null ? null : asBigDecimal(one.get("weight"));
                return QlzgCalcNumbers.plain(calculation.getResultValue()) + " × "
                        + (weight == null ? "?" : QlzgCalcNumbers.plain(weight));
            }, " + ") + " = " + finalText;
            // 🔴 这两档【没有算式】，而这句话本身要写出来：
            //    留一个空白会让读的人以为是系统算不出来，而实际是评估师定的
            case RANGE -> "区间：[" + QlzgCalcNumbers.plain(lower) + ", "
                    + QlzgCalcNumbers.plain(upper) + "]（参与测算的最小值与最大值），取值 " + finalText
                    + " —— 由评估师在区间内定，无算式";
            case PROFESSIONAL_JUDGMENT -> "专业判断：取值 " + finalText
                    + " —— 由评估师定，无算式。参与测算：" + join(calculations,
                    calculation -> methodName(calculation) + " "
                            + QlzgCalcNumbers.plain(calculation.getResultValue()), "、");
        };
    }

    private static String join(List<QlzgCalculationDO> calculations,
                               Function<QlzgCalculationDO, String> mapper,
                               String separator) {
        StringBuilder sb = new StringBuilder();
        for (QlzgCalculationDO calculation : calculations) {
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(mapper.apply(calculation));
        }
        return sb.toString();
    }

    /**
     * 参与测算的结果值区间 {@code [min, max]}
     *
     * <p>🔴 这两个数是<b>算</b>出来的，{@code qlzg_calc_result} 里<b>没有</b>对应的列
     * （脚本 04:180-211 与 V5 数据字典都没给），也<b>刻意不写脚本 17 去加</b>：
     * 加两列就等于给「区间」造出第二个口径 —— 一个是这里算的、一个是存下来的，
     * 而存下来的那份在参与测算被改判之后不会跟着变。
     *
     * <p>⚠️ 别与 {@code qlzg_calculation.result_value_upper/lower} 混：
     * 那两列说的是<b>单一方法自己</b>的区间（例如比较法三个案例给出的上下沿），
     * 与本方法跨方法取的 min/max 不是一回事。
     *
     * @return 长度恒为 2 的数组；全部结果值为 null 时两个元素都是 null
     */
    private static BigDecimal[] bounds(List<QlzgCalculationDO> calculations) {
        BigDecimal lower = null;
        BigDecimal upper = null;
        for (QlzgCalculationDO calculation : calculations) {
            BigDecimal value = calculation.getResultValue();
            if (value == null) {
                continue;
            }
            if (lower == null || value.compareTo(lower) < 0) {
                lower = value;
            }
            if (upper == null || value.compareTo(upper) > 0) {
                upper = value;
            }
        }
        return new BigDecimal[]{lower, upper};
    }

    private static String methodName(QlzgCalculationDO calculation) {
        QlzgValuationMethodEnum method = QlzgValuationMethodEnum.of(calculation.getMethodCode());
        return method == null ? calculation.getMethodCode() : method.getDescription();
    }

    private static String joinMethodNames(List<QlzgCalculationDO> calculations) {
        List<String> names = new ArrayList<>(calculations.size());
        for (QlzgCalculationDO calculation : calculations) {
            names.add(methodName(calculation));
        }
        return String.join("、", names);
    }

    private static String statusName(String status) {
        QlzgCalculationStatusEnum item = QlzgCalculationStatusEnum.of(status);
        return item == null ? status : item.getDescription();
    }

    /** 单价与其口径 / 算不出来的原因 */
    private record UnitPrice(BigDecimal value, String basis, String reason) {
    }

    /**
     * {@link #assemble} 的产物：一个还没插库的行 + 装配 RespVO 要用的三样东西
     *
     * <p>🔴 <b>不带</b>区间上下界：{@code assemble} 里那两个局部变量只服务于
     * {@code resolveFinalValue}（RANGE 档要校验取值在区间内），
     * 而 {@link #toRespVO} 是<b>读</b>侧、它拿到的是参与测算清单、自己算一遍
     * {@link #bounds}。放进来的话就有了「存的那一份」与「算的那一份」，
     * 而两者必然相等 —— 一个恒等但没人能保证它恒等的字段，是等着被人改坏的东西。
     */
    private record Assembled(QlzgCalcResultDO row, QlzgSubjectDO subject,
                             List<QlzgCalculationDO> calculations, UnitPrice unitPrice) {
    }

}
