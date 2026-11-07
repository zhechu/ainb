package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import cn.enlev.ainb.module.qlzg.engine.operator.QlzgOperator;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcContext;
import cn.enlev.ainb.module.qlzg.engine.valuation.CalcResult;
import cn.enlev.ainb.module.qlzg.engine.valuation.FrozenParam;
import cn.enlev.ainb.module.qlzg.engine.valuation.ScoredCase;
import cn.enlev.ainb.module.qlzg.engine.valuation.ValuationMethod;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 测算引擎 Service —— 把「一份冻结的口径 + 一个标的 + 一组终选案例」变成一个可复现的数
 *
 * <h3>🔴 本接口<b>不写库</b>，一个 Mapper 都不注入</h3>
 * 写行（{@code qlzg_calculation} / {@code qlzg_calc_result} / {@code qlzg_case_match}）
 * 是 {@code QlzgCalculationService} 的事，它管事务边界。
 * 分成两层的理由不是洁癖，是<b>确定性</b>：
 * §11.4.2 要求「同一份输入两次跑，输出位级一致」，
 * 而一个会写库、会读库、会读时钟的方法<b>没法</b>被这样验证 ——
 * 测试要给它建一整套 H2 表与桩数据，跑两次的成本高一到两个数量级，
 * 于是「确定性」这条最要紧的验收项会退化成一次性的手工检查。
 * 本接口是纯函数（入参给全，不读任何外部状态），
 * {@code QlzgCalcEngineServiceTest} 可以直接 new 出来跑一万次。
 *
 * <h3>🔴 {@link #run} <b>不抛</b>业务异常，失败以 {@link EngineOutcome#success()} 返回</h3>
 * 「测算失败也要写行」（{@code QlzgCalculationDO} 类注释：{@code status=FAILED}，
 * 两列写当时的输入与错误输出）。抛出去的话调用方要么吞掉（行不写了）、
 * 要么在 catch 里补一次写（而 catch 里通常已经没有干净的 {@code CalcContext} 了）。
 * 返回一个带错误信息的 outcome，调用方顺着一条路走完就行。
 * ⚠️ <b>唯一的例外</b>是装配期就崩的情况（{@link EngineCommand} 本身缺 subjectId 之类）——
 * 那是代码缺陷不是业务失败，抛 {@code IllegalArgumentException}，不写 FAILED 行。
 *
 * @author 走进新时代
 */
public interface QlzgCalcEngineService {

    /**
     * 解析方法实现：四问四答，四个错误码
     *
     * <ol>
     * <li>码压根不是 §8.5 那 24 个之一 → {@code CALCULATION_METHOD_UNKNOWN}</li>
     * <li>码合法，但品类的 {@code method_codes} 不允许它 → {@code CALCULATION_METHOD_NOT_ALLOWED}</li>
     * <li>码合法、品类也允许，但平台没实现（24 个里只实现了 4 个）
     *     → {@code CALCULATION_METHOD_NOT_IMPLEMENTED}</li>
     * <li>有两个 Bean 声明了同一个 {@code methodCode()} → {@code CALCULATION_METHOD_DUPLICATE}</li>
     * </ol>
     *
     * <p>🔴 顺序<b>不能换</b>：先查枚举、再查品类、最后查 Bean。
     * 反过来（先查 Bean）的话，一个打错的方法码会得到「平台尚未实现」——
     * 而那句话让评估师以为等发版就行，实际他要改的是自己填的那个码。
     *
     * @param methodCode   方法码，必填
     * @param categoryCode 品类码，必填（{@code method_codes} 挂在品类上）
     */
    ValuationMethod resolveMethod(String methodCode, String categoryCode);

    /**
     * 校验方法声明的算子在本品类上<b>各自恰好有一个</b>实现
     *
     * <p>🔴 这一步<b>不是</b>装饰：各 {@code ValuationMethod} 直接注入自己要用的算子 Bean
     * （字段名匹配），而 Spring 在遇到多个同类型 Bean 时<b>按名字兜底</b>——
     * 也就是说，第二个人加一个 {@code RatioCalculator} 实现之后，
     * 原有那个方法<b>不会报错</b>，它只是从此用的是「名字碰巧对上」的那一个。
     * 本方法把这种静默改判变成一次响亮的失败。
     *
     * @param method       方法实现，来自 {@link #resolveMethod}
     * @param categoryCode 品类码
     */
    void validateOperators(ValuationMethod method, String categoryCode);

    /**
     * 按（算子码，品类）解析算子实现
     *
     * <p>🔴 匹配到 0 个抛 {@code CALCULATION_OPERATOR_NOT_IMPLEMENTED}，
     * 匹配到 2 个以上抛 {@code CALCULATION_OPERATOR_AMBIGUOUS}。
     * <b>绝不允许「取第一个」</b>：Bean 的注册顺序随机器（类扫描顺序）而变，
     * 取第一个等于让同一份输入在不同实例上算出不同的结果，
     * 而 §11.4.2 的确定性要求是<b>位级</b>的。
     *
     * @param operatorType 期望的算子接口类型，用来做返回值转型
     * @param operatorCode 算子码，必须是 {@code QlzgOperatorEnum} 的六个之一，
     *                     否则抛 {@code CALCULATION_OPERATOR_UNKNOWN}
     * @param categoryCode 品类码
     */
    <T extends QlzgOperator> T resolveOperator(Class<T> operatorType, String operatorCode,
                                               String categoryCode);

    /**
     * 装配上下文：把冻结的快照投影成 {@link FrozenParam}
     *
     * <p>🔴 这里做一件<b>只有装配方能做</b>的事：把 {@code numValue} 按品类
     * {@code param_schema} 声明的 {@code scale} 归一。
     * {@code QlzgParamSnapshotService#freeze} <b>不</b>做这个归一
     * （它冻的是评估师确认的那个原值，归一属于「怎么用」不属于「用了什么」），
     * 于是同一个资本化率 0.06 与 0.0600 会以两种 {@code BigDecimal} 进到算式里 ——
     * {@code equals} 判它们不等，指纹因此变，而算出来的数一样。
     *
     * <p>🔴 快照列表<b>允许有重复的 paramKey</b>（评估师在确认闸上把同一个键确认了两次，
     * 或历史遗留），处理办法是<b>取列表里最后一条</b>并记一条 WARN。
     * 取第一条的话，一次「先错后对」的重复会永远用错的那一份。
     */
    CalcContext assembleContext(EngineCommand command);

    /**
     * 跑一次测算
     *
     * <p>顺序：{@link #assembleContext} → {@link #validateOperators}
     * → {@code method.calculate(ctx)} → 装配两个快照 JSON → 算指纹。
     *
     * <p>🔴 指纹<b>只覆盖值，不覆盖编号</b>（§11.4.2 / D5）：
     * 入参是 {@code engineVersion} + {@code methodCode} +
     * {@link CalcContext#canonicalInputParts()} + 结果值，
     * <b>不含</b>任何 {@code snapshotId} / {@code caseId} / {@code calculationId} / {@code frozenAt}。
     * 含了的话，「同一份口径重新确认一次再跑」会被判成结果变了 ——
     * 而 {@code frozenAt} 每次都不同，指纹会<b>恒不相同</b>，
     * 于是 D5 那条「位级一致」的验收项永远失败，
     * 下一个人会把这个指纹当没用直接删掉。
     */
    EngineOutcome run(EngineCommand command);

    /**
     * 一次测算的全部输入
     *
     * @param calculationId 测算编号。🔴 允许为 {@code null} —— 引擎可以在建行之前先跑一次
     *                      （试算/预览），那种跑法不写库，编号自然没有
     * @param subjectId     标的编号，必填
     * @param subjectName   标的名称，只进展示，不进指纹
     * @param projectId     项目编号，只进展示，不进指纹
     * @param categoryCode  品类码，必填（决定方法是否被允许、算子是否适用、参数精度）
     * @param baseDate      评估基准日。🔴 引擎<b>唯一</b>的时间来源，
     *                      算式里出现 {@code LocalDate.now()} 一律是缺陷
     * @param subjectAttrs  标的属性（{@code qlzg_subject.attrs}），可空
     * @param methodCode    方法码，必填
     * @param snapshots     已冻结的口径快照，来自 {@code QlzgParamSnapshotService#getSnapshotListByCalculationId}
     *                      或本次 freeze 的返回值
     * @param caseSet       终选的可比案例。🔴 方法 {@code requiresCaseSet()} 为真而这里为空
     *                      → {@code CALCULATION_CASE_REQUIRED}
     * @param switches      算法开关（如 {@code CashFlowEngine#SWITCH_DISCOUNT_CONVENTION}），可空
     */
    record EngineCommand(Long calculationId,
                         Long subjectId,
                         String subjectName,
                         Long projectId,
                         String categoryCode,
                         LocalDate baseDate,
                         Map<String, Object> subjectAttrs,
                         String methodCode,
                         List<QlzgParamSnapshotDO> snapshots,
                         List<ScoredCase> caseSet,
                         Map<String, Object> switches) {
    }

    /**
     * 一次测算的全部输出
     *
     * @param success        是否算成功
     * @param context        装配出来的上下文。🔴 失败时也<b>非空</b>（只要装配这一步过了），
     *                       因为 {@code input_snapshot} 是 {@code NOT NULL}，
     *                       失败的行同样要写「当时喂进去的是什么」
     * @param method         解析到的方法实现，失败在解析阶段时为 {@code null}
     * @param result         算式结果，失败时为 {@code null}
     * @param inputSnapshot  {@code qlzg_calculation.input_snapshot}，<b>恒非空</b>
     * @param outputSnapshot {@code qlzg_calculation.output_snapshot}，<b>恒非空</b>
     * @param fingerprint    结果指纹，失败时为 {@code null}（一个失败的测算没有结果可指）
     * @param durationMs     耗时毫秒。🔴 刻意<b>不进</b>指纹也不进快照：
     *                       它是机器属性，同一份输入在两台机器上耗时不同，
     *                       进了指纹就等于让指纹随机器变
     * @param errorCode      失败时的错误码数字，成功时为 {@code null}
     * @param errorMessage   失败时的用户可读信息，成功时为 {@code null}
     */
    record EngineOutcome(boolean success,
                         CalcContext context,
                         ValuationMethod method,
                         CalcResult result,
                         Map<String, Object> inputSnapshot,
                         Map<String, Object> outputSnapshot,
                         String fingerprint,
                         int durationMs,
                         Integer errorCode,
                         String errorMessage) {

        /** 失败时也要有一个非空的 {@code input_snapshot}，这是给调用方兜底用的 */
        public static EngineOutcome failed(CalcContext context, int durationMs,
                                           Integer errorCode, String errorMessage,
                                           Map<String, Object> inputSnapshot) {
            return new EngineOutcome(false, context, null, null,
                    inputSnapshot == null ? CalcContext.newOrderedMap() : inputSnapshot,
                    CalcContext.newOrderedMap(), null, durationMs, errorCode, errorMessage);
        }
    }

}
