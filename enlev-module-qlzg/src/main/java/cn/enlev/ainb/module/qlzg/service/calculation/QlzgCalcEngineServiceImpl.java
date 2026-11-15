package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.engine.operator.QlzgOperator;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcContext;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcResult;
import cn.enlev.ainb.module.qlzg.engine.valuation.FrozenParam;
import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.engine.valuation.ScoredCase;
import cn.enlev.ainb.module.qlzg.engine.valuation.ValuationMethod;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamScopeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgParamSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.category.QlzgCategoryService;
import cn.enlev.ainb.module.qlzg.service.category.QlzgMethodCodes;
import cn.enlev.ainb.module.qlzg.service.category.QlzgParamSchemaItem;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_CASE_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_DUPLICATE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_NOT_ALLOWED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_NOT_IMPLEMENTED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_METHOD_UNKNOWN;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_OPERATOR_AMBIGUOUS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_OPERATOR_NOT_IMPLEMENTED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.CALCULATION_OPERATOR_UNKNOWN;

/**
 * 测算引擎 Service 实现
 *
 * <h3>🔴 三个 Map <b>一律按 key 排序重建</b>，不用调用方给的顺序</h3>
 * {@code subjectAttrs} 是 Jackson 从 {@code json} 列反序列化出来的，
 * 实际类型取决于 Jackson 的默认设置（{@code LinkedHashMap}，按 JSON 文本里的键序）。
 * 而 MySQL 的 {@code json} 列<b>会重排对象键</b>（按键长再按字节，见 AGENTS.md），
 * 于是「同一份属性、写进去再读出来」的键序<b>不等于</b>内存里那份 ——
 * 而键序直接进 {@link CalcContext#canonicalInputParts()}，也就是直接进指纹。
 * 排序重建之后，指纹只由<b>内容</b>决定，与它在哪一层被序列化过几次无关。
 *
 * <h3>🔴 方法注册表<b>懒建</b>，重复码抛 {@code CALCULATION_METHOD_DUPLICATE}</h3>
 * 不做成启动期断言的理由写在 {@code ErrorCodeConstants} 那一组的注释里：
 * 算子的适用性是（算子码，品类）二元组，而品类是租户可以自建的，
 * 启动时无法枚举。方法注册表倒是能在启动期查（{@code methodCode()} 与品类无关），
 * 但为了「两个注册表口径一致」，两个都懒建。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class QlzgCalcEngineServiceImpl implements QlzgCalcEngineService {

    /** {@code output_snapshot} 里存算式步骤的键名。🔴 必须是 JSON <b>数组</b>，见 {@link #appendSteps} */
    public static final String OUT_KEY_STEPS = "steps";
    public static final String OUT_KEY_DISCLOSURES = "disclosures";
    public static final String OUT_KEY_FINGERPRINT = "fingerprint";

    /**
     * {@code input_snapshot} 的键名。🔴 这些键就是 I5 那个 {@code calc.*} / {@code subject.*}
     * 事实 loader 的词表，写在这里而不是散在 {@link #buildInputSnapshot} 的字面量里，
     * 是为了让<b>读快照的那一方</b>（计算成果表导出器 {@code QlzgCalcSheetExporter}）
     * import 同一个常量 —— 两份字面量漂开的表现是「导出表上建筑面积那一格恒空」，
     * 而它不报错
     */
    public static final String IN_KEY_METHOD_CODE = "method_code";
    public static final String IN_KEY_ENGINE_VERSION = "engine_version";
    public static final String IN_KEY_SUBJECT_ID = "subject_id";
    public static final String IN_KEY_PROJECT_ID = "project_id";
    public static final String IN_KEY_CATEGORY_CODE = "category_code";
    public static final String IN_KEY_BASE_DATE = "base_date";
    public static final String IN_KEY_SUBJECT_ATTRS = "subject_attrs";
    public static final String IN_KEY_PARAMS = "params";
    public static final String IN_KEY_CASE_SET = "case_set";
    public static final String IN_KEY_SWITCHES = "switches";

    /** {@code input_snapshot.case_set[]} 一个元素的键名。见 {@link #IN_KEY_SUBJECT_ATTRS} 那条理由 */
    public static final String CASE_KEY_CASE_MATCH_ID = "case_match_id";
    public static final String CASE_KEY_CASE_ID = "case_id";
    public static final String CASE_KEY_SORT = "sort";
    public static final String CASE_KEY_SCORE = "score";
    public static final String CASE_KEY_DEAL_DATE_DIFF_DAYS = "deal_date_diff_days";
    public static final String CASE_KEY_RECALL_LAYER_HITS = "recall_layer_hits";
    public static final String CASE_KEY_TRANSACTION_PRICE = "transaction_price";
    public static final String CASE_KEY_REAL_PRICE_RESTORED = "real_price_restored";
    public static final String CASE_KEY_BUILDING_AREA = "building_area";
    public static final String CASE_KEY_UNIT_PRICE = "unit_price";

    @Resource
    private QlzgCategoryService categoryService;
    @Resource
    private List<ValuationMethod> valuationMethods;
    @Resource
    private List<QlzgOperator> operators;

    /** {@code methodCode → 实现}。🔴 用 {@code volatile} + 双检：懒建，且建一次就冻住 */
    private volatile Map<String, ValuationMethod> methodRegistry;
    /** {@code operatorCode → 该码下的全部实现}。一个码可以有多个实现（不同品类各一个） */
    private volatile Map<String, List<QlzgOperator>> operatorRegistry;

    @Override
    public ValuationMethod resolveMethod(String methodCode, String categoryCode) {
        // ① 码合法吗
        QlzgValuationMethodEnum methodEnum = QlzgValuationMethodEnum.of(methodCode);
        if (methodEnum == null) {
            throw exception(CALCULATION_METHOD_UNKNOWN, methodCode);
        }
        // ② 品类允许吗
        QlzgMethodCodes methodCodes = categoryService.getMethodCodes(categoryCode);
        if (methodCodes != null && !methodCodes.isAllowed(methodCode)) {
            throw exception(CALCULATION_METHOD_NOT_ALLOWED, categoryCode, methodEnum.getDescription());
        }
        // ③④ 平台实现了吗（顺带查重复声明）
        ValuationMethod method = methodRegistry().get(methodCode);
        if (method == null) {
            throw exception(CALCULATION_METHOD_NOT_IMPLEMENTED, methodEnum.getDescription());
        }
        return method;
    }

    @Override
    public void validateOperators(ValuationMethod method, String categoryCode) {
        List<String> required = method.requiredOperators();
        if (required == null || required.isEmpty()) {
            return;
        }
        for (String operatorCode : required) {
            resolveOperator(QlzgOperator.class, operatorCode, categoryCode);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends QlzgOperator> T resolveOperator(Class<T> operatorType, String operatorCode,
                                                      String categoryCode) {
        QlzgOperatorEnum operatorEnum = QlzgOperatorEnum.of(operatorCode);
        if (operatorEnum == null) {
            throw exception(CALCULATION_OPERATOR_UNKNOWN, operatorCode);
        }
        List<QlzgOperator> candidates = operatorRegistry()
                .getOrDefault(operatorCode, Collections.emptyList());
        List<QlzgOperator> matched = new ArrayList<>(2);
        for (QlzgOperator candidate : candidates) {
            if (candidate.supports(categoryCode)) {
                matched.add(candidate);
            }
        }
        if (matched.isEmpty()) {
            throw exception(CALCULATION_OPERATOR_NOT_IMPLEMENTED,
                    operatorEnum.getDescription(), categoryCode);
        }
        if (matched.size() > 1) {
            throw exception(CALCULATION_OPERATOR_AMBIGUOUS, operatorEnum.getDescription(),
                    categoryCode, matched.size(), describeBeans(matched));
        }
        QlzgOperator only = matched.get(0);
        if (!operatorType.isInstance(only)) {
            // 🔴 走到这里说明「算子码对上了，但接口类型不是调用方要的那个」——
            //    例如有人让一个 AdjustmentChain 实现返回 operatorCode() = RATIO_CALCULATOR。
            //    这是代码缺陷，且它与上面三个都不是同一件事，所以用 IllegalArgumentException 而不是错误码
            throw new IllegalArgumentException(String.format(
                    "算子「%s」在品类「%s」上的实现 %s 不是 %s",
                    operatorCode, categoryCode, only.getClass().getSimpleName(),
                    operatorType.getSimpleName()));
        }
        return (T) only;
    }

    @Override
    public CalcContext assembleContext(EngineCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("EngineCommand 不能为空");
        }
        if (command.subjectId() == null) {
            throw new IllegalArgumentException("EngineCommand.subjectId 不能为空");
        }
        if (!StringUtils.hasText(command.categoryCode())) {
            throw new IllegalArgumentException("EngineCommand.categoryCode 不能为空");
        }
        Map<String, Integer> scales = new LinkedHashMap<>();
        Map<String, String> roundings = new LinkedHashMap<>();
        for (QlzgParamSchemaItem item : categoryService.getParamSchemaItems(
                command.categoryCode(), QlzgParamScopeEnum.PARAM)) {
            scales.put(item.getKey(), item.getScale());
            roundings.put(item.getKey(), item.getRounding());
        }
        Map<String, FrozenParam> params = new TreeMap<>();
        List<QlzgParamSnapshotDO> snapshots = command.snapshots() == null
                ? Collections.emptyList() : command.snapshots();
        for (QlzgParamSnapshotDO snapshot : snapshots) {
            if (snapshot == null || !StringUtils.hasText(snapshot.getParamKey())) {
                continue;
            }
            String key = snapshot.getParamKey();
            if (params.containsKey(key)) {
                // 🔴 取最后一条并 WARN，理由见接口注释
                log.warn("[assembleContext] 快照里参数键 {} 重复出现，取最后一条（subjectId={}, calculationId={}）",
                        key, command.subjectId(), command.calculationId());
            }
            Integer scale = scales.get(key);
            String rounding = roundings.get(key);
            params.put(key, new FrozenParam(snapshot.getId(), key,
                    normalize(snapshot.getFrozenValueNum(), scale, rounding),
                    snapshot.getFrozenValueStr(),
                    perCaseCoefficients(snapshot, scale, rounding),
                    snapshot.getSourceType(), snapshot.getBasis(),
                    scale, rounding));
        }
        return CalcContext.builder()
                .calculationId(command.calculationId())
                .subjectId(command.subjectId())
                .subjectName(command.subjectName())
                .projectId(command.projectId())
                .categoryCode(command.categoryCode())
                .baseDate(command.baseDate())
                .subjectAttrs(ordered(command.subjectAttrs()))
                .params(params)
                .caseSet(command.caseSet() == null
                        ? Collections.emptyList() : List.copyOf(command.caseSet()))
                .switches(ordered(command.switches()))
                .engineVersion(QlzgCalcNumbers.ENGINE_VERSION)
                .build();
    }

    @Override
    public EngineOutcome run(EngineCommand command) {
        long start = System.nanoTime();
        CalcContext context = null;
        try {
            ValuationMethod method = resolveMethod(command.methodCode(), command.categoryCode());
            validateOperators(method, command.categoryCode());
            context = assembleContext(command);
            if (method.requiresCaseSet() && context.getCaseSet().isEmpty()) {
                throw exception(CALCULATION_CASE_REQUIRED,
                        QlzgValuationMethodEnum.of(command.methodCode()).getDescription());
            }
            CalcResult result = method.calculate(context);
            Map<String, Object> inputSnapshot = buildInputSnapshot(command, context);
            Map<String, Object> outputSnapshot = buildOutputSnapshot(context, command.methodCode(),
                    result);
            String fingerprint = fingerprint(context, command.methodCode(), result);
            outputSnapshot.put(OUT_KEY_FINGERPRINT, fingerprint);
            return new EngineOutcome(true, context, method, result, inputSnapshot, outputSnapshot,
                    fingerprint, elapsedMs(start), null, null);
        } catch (ServiceException ex) {
            log.warn("[run] 测算业务失败（subjectId={}, methodCode={}）：{}",
                    command.subjectId(), command.methodCode(), ex.getMessage());
            return EngineOutcome.failed(context, elapsedMs(start), ex.getCode(), ex.getMessage(),
                    safeInputSnapshot(command, context));
        } catch (RuntimeException ex) {
            // 🔴 不吞：这一支说明引擎自己出了缺陷（NPE、算术异常、算子类型不匹配……）。
            //    记 error 级别并把它写成一条 FAILED 行 —— 「失败的测算同样是审计对象」，
            //    而一条没有对应库行的堆栈，三年后翻档案是找不到的
            log.error("[run] 测算引擎内部异常（subjectId={}, methodCode={}）",
                    command.subjectId(), command.methodCode(), ex);
            return EngineOutcome.failed(context, elapsedMs(start), null,
                    "测算引擎内部异常：" + ex.getClass().getSimpleName() + " " + ex.getMessage(),
                    safeInputSnapshot(command, context));
        }
    }

    // ========== 快照装配 ==========

    /**
     * {@code qlzg_calculation.input_snapshot}
     *
     * <p>🔴 <b>不含</b> {@code frozenAt}：口径重新确认一次会写出一批新快照行，
     * 值一模一样而 {@code frozenAt} 不同。把它写进来的后果是
     * 「同一份口径重算」得到两份字节不同的 {@code input_snapshot}，
     * 而 D5 那条「位级一致」比的就是它 —— 一条恒失败的验收项会被下一个人当噪音删掉。
     *
     * <p>🔴 <b>含</b> {@code snapshotId}：那是审计线索（「这个数是从哪一行口径来的」），
     * 而它<b>不进指纹</b>，所以不违反上面那条。
     */
    private Map<String, Object> buildInputSnapshot(EngineCommand command, CalcContext context) {
        Map<String, Object> snapshot = CalcContext.newOrderedMap();
        snapshot.put(IN_KEY_METHOD_CODE, command.methodCode());
        snapshot.put(IN_KEY_ENGINE_VERSION, QlzgCalcNumbers.ENGINE_VERSION);
        snapshot.put(IN_KEY_SUBJECT_ID, context.getSubjectId());
        snapshot.put(IN_KEY_PROJECT_ID, context.getProjectId());
        snapshot.put(IN_KEY_CATEGORY_CODE, context.getCategoryCode());
        snapshot.put(IN_KEY_BASE_DATE, context.getBaseDate() == null
                ? null : context.getBaseDate().toString());
        snapshot.put(IN_KEY_SUBJECT_ATTRS, context.getSubjectAttrs());
        Map<String, Object> params = CalcContext.newOrderedMap();
        for (Map.Entry<String, FrozenParam> entry : context.getParams().entrySet()) {
            FrozenParam param = entry.getValue();
            Map<String, Object> one = CalcContext.newOrderedMap();
            one.put("snapshot_id", param.snapshotId());
            one.put("value_num", param.numValue());
            one.put("value_str", param.strValue());
            // 🔴 逐案系数写【规范文本】而不是那个 Map：库里这一列是 MySQL 的 json 列，
            //    它按「键长度、再按字节」重排对象键，于是名次 3/10/2 存进去读出来是 2/3/10，
            //    两份本该相同的 input_snapshot 会 diff 出差异 —— 而 D5 的验收恰恰要靠这个 diff。
            //    canonicalJson 自己按名次升序渲染，与指纹走的是同一个方法，
            //    所以「档案里存的」与「指纹算的」不可能分叉。
            // 🔴 没有逐案系数时【不写这个键】而不是写 null：
            //    存量档案（收益法/成本法、因素模型上线前的全部测算）的 input_snapshot
            //    因此逐字节不变，与 FrozenParam#canonicalValue() 那条约束同源
            String perCase = QlzgCalcNumbers.canonicalJson(param.jsonValue());
            if (perCase != null) {
                one.put("value_json", perCase);
            }
            one.put("source_type", param.sourceType());
            one.put("basis", param.basis());
            params.put(entry.getKey(), one);
        }
        snapshot.put(IN_KEY_PARAMS, params);
        List<Object> caseSet = new ArrayList<>(context.getCaseSet().size());
        for (ScoredCase scoredCase : context.getCaseSet()) {
            Map<String, Object> one = CalcContext.newOrderedMap();
            one.put(CASE_KEY_CASE_MATCH_ID, scoredCase.caseMatchId());
            one.put(CASE_KEY_CASE_ID, scoredCase.caseId());
            one.put(CASE_KEY_SORT, scoredCase.sort());
            one.put(CASE_KEY_SCORE, scoredCase.score());
            one.put(CASE_KEY_DEAL_DATE_DIFF_DAYS, scoredCase.dealDateDiffDays());
            one.put(CASE_KEY_RECALL_LAYER_HITS, scoredCase.recallLayerHits());
            // 🔴 刻意只抄这几个值列，不整行塞 scoredCase.caseRow()：
            //    QlzgCaseDO 是 TenantBaseDO，带 createTime / updateTime，
            //    整行塞进来等于把「这行案例最后一次被人碰是什么时候」写进输入快照，
            //    而案例被改过一次（哪怕改的是备注）就会让指纹变 —— 但算式压根没用到那一列
            one.put(CASE_KEY_TRANSACTION_PRICE, scoredCase.caseRow() == null
                    ? null : scoredCase.caseRow().getTransactionPrice());
            one.put(CASE_KEY_REAL_PRICE_RESTORED, scoredCase.caseRow() == null
                    ? null : scoredCase.caseRow().getRealPriceRestored());
            one.put(CASE_KEY_BUILDING_AREA, scoredCase.caseRow() == null
                    ? null : scoredCase.caseRow().getBuildingArea());
            one.put(CASE_KEY_UNIT_PRICE, scoredCase.caseRow() == null
                    ? null : scoredCase.caseRow().getUnitPrice());
            caseSet.add(one);
        }
        snapshot.put(IN_KEY_CASE_SET, caseSet);
        snapshot.put(IN_KEY_SWITCHES, context.getSwitches());
        return snapshot;
    }

    /** {@code qlzg_calculation.output_snapshot}。🔴 键名就是 I5 那个 {@code calc.*} 事实 loader 的词表 */
    private Map<String, Object> buildOutputSnapshot(CalcContext context, String methodCode,
                                                    CalcResult result) {
        Map<String, Object> snapshot = CalcContext.newOrderedMap();
        snapshot.put("method_code", methodCode);
        snapshot.put("engine_version", QlzgCalcNumbers.ENGINE_VERSION);
        snapshot.put("subject_id", context.getSubjectId());
        snapshot.put("category_code", context.getCategoryCode());
        if (result == null) {
            return snapshot;
        }
        snapshot.put("result_value", result.getResultValue());
        snapshot.put("unit_price", result.getUnitPrice());
        snapshot.put("result_value_upper", result.getResultValueUpper());
        snapshot.put("result_value_lower", result.getResultValueLower());
        snapshot.put("formula_text", result.getFormulaText());
        appendSteps(snapshot, result);
        snapshot.put(OUT_KEY_DISCLOSURES, result.getDisclosures() == null
                ? CalcContext.newOrderedMap() : result.getDisclosures());
        return snapshot;
    }

    /**
     * 🔴 步骤<b>必须</b>序列化成 JSON <b>数组</b>，不能是对象
     *
     * <p>MySQL 的 {@code json} 列会重排<b>对象</b>的键（按键长再按字节），
     * 而<b>数组保序</b>。算式步骤是有序的吗？是 ——
     * 报告正文里「步骤一/二/三」就是按它引的，而 I3-e 的计算成果表
     * 要把它一行一行写成带真公式的单元格。
     * 用 {@code Map<Integer, Step>} 存的话，读出来的顺序是
     * {@code 1, 10, 11, 2, 3…}（键长优先），报告里的步骤会乱序，
     * 而这件事<b>不报错</b>：每一行都在，只是次序不对。
     */
    private void appendSteps(Map<String, Object> snapshot, CalcResult result) {
        List<Object> steps = new ArrayList<>();
        if (result.getSteps() != null) {
            for (CalcResult.Step step : result.getSteps()) {
                Map<String, Object> one = CalcContext.newOrderedMap();
                one.put("step_order", step.stepOrder());
                one.put("code", step.code());
                one.put("label", step.label());
                one.put("formula_text", step.formulaText());
                one.put("output", step.output());
                steps.add(one);
            }
        }
        snapshot.put(OUT_KEY_STEPS, steps);
    }

    /**
     * 结果指纹
     *
     * <p>🔴 覆盖<b>值</b>不覆盖<b>编号</b>：入参是 engineVersion（{@code fingerprint} 自己会加）
     * + methodCode + {@link CalcContext#canonicalInputParts()} + 四个结果值 + 步骤序列。
     * 步骤也进指纹，因为「数一样、算式不一样」是真实存在的漂移
     * （比较法从算术平均改成加权平均，结果可能碰巧相等）。
     */
    private String fingerprint(CalcContext context, String methodCode, CalcResult result) {
        List<String> parts = new ArrayList<>(context.canonicalInputParts());
        parts.add(0, methodCode);
        parts.add(QlzgCalcNumbers.plain(result.getResultValue()));
        parts.add(QlzgCalcNumbers.plain(result.getUnitPrice()));
        parts.add(QlzgCalcNumbers.plain(result.getResultValueUpper()));
        parts.add(QlzgCalcNumbers.plain(result.getResultValueLower()));
        if (result.getSteps() != null) {
            for (CalcResult.Step step : result.getSteps()) {
                parts.add(step.stepOrder() + "|" + step.code() + "|"
                        + QlzgCalcNumbers.plain(step.output()));
            }
        }
        return QlzgCalcNumbers.fingerprint(parts.toArray(new String[0]));
    }

    /**
     * 装配阶段就崩了（{@code context == null}）时，从 command 兜一份最小输入快照
     *
     * <p>🔴 这一支<b>必须</b>存在：{@code input_snapshot} 是 {@code NOT NULL}，
     * 而「方法码不合法」这一类失败发生在装配之前。
     * 没有兜底的话，写 FAILED 行会在 {@code NOT NULL} 上再崩一次，
     * 于是评估师看到的是「系统异常」而不是「方法码不合法」——
     * 一个错误盖住了另一个错误，而盖住的那个恰好是能自己修的那个。
     */
    private Map<String, Object> safeInputSnapshot(EngineCommand command, CalcContext context) {
        if (context != null) {
            return buildInputSnapshot(command, context);
        }
        Map<String, Object> snapshot = CalcContext.newOrderedMap();
        snapshot.put("method_code", command == null ? null : command.methodCode());
        snapshot.put("engine_version", QlzgCalcNumbers.ENGINE_VERSION);
        snapshot.put("subject_id", command == null ? null : command.subjectId());
        snapshot.put("project_id", command == null ? null : command.projectId());
        snapshot.put("category_code", command == null ? null : command.categoryCode());
        snapshot.put("base_date", command == null || command.baseDate() == null
                ? null : command.baseDate().toString());
        snapshot.put("assemble_failed", Boolean.TRUE);
        return snapshot;
    }

    // ========== 注册表与工具 ==========

    private Map<String, ValuationMethod> methodRegistry() {
        Map<String, ValuationMethod> registry = methodRegistry;
        if (registry == null) {
            synchronized (this) {
                registry = methodRegistry;
                if (registry == null) {
                    registry = buildMethodRegistry();
                    methodRegistry = registry;
                }
            }
        }
        return registry;
    }

    private Map<String, ValuationMethod> buildMethodRegistry() {
        Map<String, ValuationMethod> registry = new TreeMap<>();
        Map<String, List<String>> claimedBy = new TreeMap<>();
        for (ValuationMethod method : valuationMethods) {
            String code = method.methodCode();
            if (!StringUtils.hasText(code)) {
                throw new IllegalStateException(String.format(
                        "%s 的 methodCode() 返回了空值", method.getClass().getName()));
            }
            if (!QlzgValuationMethodEnum.isKnownCode(code)) {
                // 🔴 启动即崩，不是错误码：一个不在 §8.5 那 24 个里的方法码
                //    是代码缺陷，而它一旦被注册进表，resolveMethod 的第 ① 问就查不出它了
                throw new IllegalStateException(String.format(
                        "%s 声明的 methodCode「%s」不是 §8.5 的 24 个方法之一",
                        method.getClass().getName(), code));
            }
            claimedBy.computeIfAbsent(code, k -> new ArrayList<>())
                    .add(method.getClass().getName());
            registry.put(code, method);
        }
        for (Map.Entry<String, List<String>> entry : claimedBy.entrySet()) {
            if (entry.getValue().size() > 1) {
                throw exception(CALCULATION_METHOD_DUPLICATE, entry.getKey(),
                        entry.getValue().size(), String.join("、", entry.getValue()));
            }
        }
        log.info("[buildMethodRegistry] 测算方法注册表建好，共 {} 个：{}",
                registry.size(), registry.keySet());
        return registry;
    }

    private Map<String, List<QlzgOperator>> operatorRegistry() {
        Map<String, List<QlzgOperator>> registry = operatorRegistry;
        if (registry == null) {
            synchronized (this) {
                registry = operatorRegistry;
                if (registry == null) {
                    registry = buildOperatorRegistry();
                    operatorRegistry = registry;
                }
            }
        }
        return registry;
    }

    private Map<String, List<QlzgOperator>> buildOperatorRegistry() {
        Map<String, List<QlzgOperator>> registry = new TreeMap<>();
        for (QlzgOperator operator : operators) {
            String code = operator.operatorCode();
            if (!QlzgOperatorEnum.isKnownCode(code)) {
                throw new IllegalStateException(String.format(
                        "%s 声明的 operatorCode「%s」不是 §8.3 的六个算子之一",
                        operator.getClass().getName(), code));
            }
            registry.computeIfAbsent(code, k -> new ArrayList<>()).add(operator);
        }
        log.info("[buildOperatorRegistry] 算子注册表建好，{} 个码共 {} 个实现",
                registry.size(), operators.size());
        return registry;
    }

    private static String describeBeans(List<QlzgOperator> matched) {
        List<String> names = new ArrayList<>(matched.size());
        for (QlzgOperator operator : matched) {
            names.add(operator.getClass().getSimpleName());
        }
        return String.join("、", names);
    }

    /** 按品类 {@code param_schema} 声明的精度归一。🔴 {@code scale} 为空时原样返回，不猜 */
    /**
     * 🔴 把 {@code frozen_value_json} 解析成「案例名次 → 修正系数」，
     * 且<b>只认</b> {@code source_type == FACTOR_DERIVED} 的快照
     *
     * <p>门控挂在<b>来源类型</b>上而不是「json 里是不是整数键」，因为
     * {@code frozen_value_json} 这一列<b>不止</b>装逐案系数：
     * 楼层价差表那类参考值（{@code ref_floor_price_diff_city}）也是复合值，
     * 而它的键是 {@code "1F"} / {@code "6F"} 这种<b>文本</b>。
     * 靠「键能不能解析成整数」来分派的话，那张表会被静默丢掉一半键，
     * 而丢掉的部分不报错 —— 只是报告的楼层价差表少几行。
     *
     * <p>🔴 值一律走 {@code new BigDecimal(String.valueOf(...))}，
     * <b>不</b>让 Jackson 直接绑成 {@code Map<Integer, Double>}：
     * {@code QlzgCalcPathDisciplineGuardTest} 禁计算路径上出现 {@code double}，
     * 而 JSON 里的小数默认就绑成 {@code Double}。
     * 冻结那一侧写进库的<b>本来就是字符串</b>（{@code QlzgCalcNumbers.plain} 的产物），
     * 所以正常路径上 {@code String.valueOf} 是恒等的、一位精度都不丢；
     * 兜数值型只是为了不让一行历史脏数据把整次测算炸成 FAILED。
     *
     * <p>⚠️ 键解析不出来时 WARN 并<b>跳过</b>，不抛。跳过之后这个案例就没有逐案系数，
     * 于是 {@code MarketComparisonMethod#requirePerCaseCoefficients} 会<b>响地</b>报出来
     * （点名参数键与案例名次）—— 静默在这里是安全的，因为下游那道校验不静默。
     *
     * @return 名次 → 系数（已按 {@code param_schema} 声明的精度归一）；
     *         没有逐案系数时返回 {@code null}（🔴 不是空 Map：
     *         {@code FrozenParam#canonicalValue()} 靠 null 保证存量档案的指纹不漂）
     */
    private Map<Integer, BigDecimal> perCaseCoefficients(QlzgParamSnapshotDO snapshot,
                                                         Integer scale, String rounding) {
        if (!QlzgParamSourceTypeEnum.FACTOR_DERIVED.getType().equals(snapshot.getSourceType())) {
            return null;
        }
        Map<String, Object> raw = snapshot.getFrozenValueJson();
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        Map<Integer, BigDecimal> parsed = new LinkedHashMap<>(raw.size() * 2);
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            Integer sort = parseSort(entry.getKey());
            if (sort == null || entry.getValue() == null) {
                log.warn("[perCaseCoefficients] 参数 {} 的 frozen_value_json 里有一项键值不可用，已跳过"
                                + "（键={}，calculationId={}）。🔴 这条 WARN 的后果是响的："
                                + "该案例拿不到逐案系数，测算会在 requirePerCaseCoefficients 上被拦下",
                        snapshot.getParamKey(), entry.getKey(), snapshot.getCalculationId());
                continue;
            }
            parsed.put(sort, normalize(
                    new BigDecimal(String.valueOf(entry.getValue())), scale, rounding));
        }
        return parsed.isEmpty() ? null : parsed;
    }

    /** 案例名次的解析；不是整数一律返回 {@code null}（🔴 不兜成 0，兜了就会与真实名次 0 混淆） */
    private static Integer parseSort(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            return Integer.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal normalize(BigDecimal value, Integer scale, String rounding) {
        if (value == null || scale == null || scale < 0) {
            return value;
        }
        return value.setScale(scale, roundingMode(rounding));
    }

    private static RoundingMode roundingMode(String rounding) {
        if (!StringUtils.hasText(rounding)) {
            return QlzgCalcNumbers.ROUNDING;
        }
        try {
            return RoundingMode.valueOf(rounding.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            // 🔴 认不出来就用平台默认，不抛：{@code rounding} 是机构可配的字典（一本开放字典），
            //    写错一个字母的后果不该是「这个品类的所有测算都跑不了」
            log.warn("[roundingMode] param_schema 里认不出来的 rounding「{}」，按 {} 处理",
                    rounding, QlzgCalcNumbers.ROUNDING);
            return QlzgCalcNumbers.ROUNDING;
        }
    }

    /**
     * 把一个 Map 按 key 排序重建成 {@code LinkedHashMap}
     *
     * <p>🔴 返回 {@code LinkedHashMap} 而不是 {@code TreeMap}：
     * {@link CalcContext} 的字段类型是 {@code Map<String, Object>}，
     * 而 Jackson 序列化 {@code TreeMap} 与 {@code LinkedHashMap} 的结果一样 ——
     * 但 {@code TreeMap} 不允许 null 键，而 {@code switches} 是外部传进来的，
     * 里面有个 null 键不该让整个测算崩掉（它会被排到最前面然后原样进快照，
     * 那是一份诚实的记录）。
     */
    private static Map<String, Object> ordered(Map<String, Object> source) {
        Map<String, Object> result = CalcContext.newOrderedMap();
        if (source == null || source.isEmpty()) {
            return result;
        }
        List<String> keys = new ArrayList<>(source.size());
        for (String key : source.keySet()) {
            keys.add(key);
        }
        keys.sort(Comparator.nullsFirst(Comparator.naturalOrder()));
        for (String key : keys) {
            result.put(key, source.get(key));
        }
        return result;
    }

    private static int elapsedMs(long startNanos) {
        return (int) Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

}
