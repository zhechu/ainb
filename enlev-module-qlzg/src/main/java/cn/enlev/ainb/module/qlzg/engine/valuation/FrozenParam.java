package cn.enlev.ainb.module.qlzg.engine.valuation;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 一个<b>已冻结</b>的参数在测算路径上的样子
 *
 * <h3>🔴 它是 {@code QlzgParamSnapshotDO} 的<b>投影</b>，不是那个 DO 本身</h3>
 * 少两个字段，而这两个字段正是 D5 判据①会踩的雷：
 * <ul>
 *   <li><b>没有 {@code frozenAt}</b>。{@code QlzgCalcResultDO} 的类注释与
 *       {@code QlzgCalculationDO} 的类注释都写了同一句话：
 *       「{@code frozenAt} 这类<b>时刻</b>字段不许进 {@code output_snapshot}」。
 *       判据①比的是 JSON 序列化的<b>哈希</b>，一个毫秒级时间戳会让它必然不同 ——
 *       而「同一份口径确认两次」本来就会得到两个 {@code frozenAt}。
 *       🔴 不把字段放进投影，比「放了但叮嘱别用」可靠得多：
 *       叮嘱会被下一个人忘掉，字段不存在则编译不过。</li>
 *   <li><b>没有 {@code changeCount} 与 {@code changeReason}</b>。
 *       它们是 R35 的判定对象（「冻结后又改过」），归复核环节读，
 *       不参与算式。放进测算上下文的话，迟早有人把它们写进 {@code output_snapshot}，
 *       于是改一次口径就让指纹变了 —— 而改口径<b>本来就</b>会把测算标成 STALE、
 *       下一次重算会得到一个新指纹，不需要靠 {@code changeCount} 来表达。</li>
 * </ul>
 *
 * <h3>🔴 {@link #scale()} 与 {@link #rounding()} 来自 {@code param_schema}，不是引擎的默认</h3>
 * §11.4.2 第 1 条：「scale 由 {@code qlzg_category.param_schema} 逐参数声明」。
 * 装配 {@code CalcContext} 时会按声明的精度把 {@link #numValue()} 归一一次 ——
 * 🔴 这一步是<b>必须</b>的，因为冻结时并没有做它
 * （{@code QlzgParamSnapshotServiceImpl} 只把 scale 透给前端展示，落库的是用户提交的原样）。
 * 不归一的话，同一个 {@code capitalization_rate} 两次分别提交 {@code 0.06} 与 {@code 0.0600}，
 * 两个 {@code input_snapshot} 的文本不同、指纹不同，
 * 而它们表达的口径<b>完全一样</b> —— 于是「同输入两次跑结果一致」这条断言
 * 会在一个根本不该算「不同输入」的地方变红，排查的人会去查引擎的随机性。
 *
 * <h3>🔴 {@link #jsonValue()}：逐案系数为什么按 {@code sort} 作键</h3>
 * 形状是 {@code {1 → 0.97087379, 2 → 0.99009901, 3 → 1.03112245}}，
 * 键是<b>案例名次</b>（{@code qlzg_case_match.sort}），三条都是<b>刻意</b>的：
 * <ul>
 *   <li><b>不是 {@code caseId}</b>。{@code qlzg_case.id} 是自增的，
 *       而 {@code ScoredCase} 的 {@code @param caseId} 明写「不许参与指纹」、
 *       {@code CalcContext#canonicalInputParts()} 也显式排除它。
 *       🔴 拿 {@code caseId} 作键等于把自增编号塞进指纹，表现是
 *       「同一份口径重新确认一次再跑」被判成「结果变了」——
 *       报告被标 STALE，评估师以为算式不稳定。
 *       而 {@code sort} <b>本来就</b>在指纹里（{@code ScoredCase#canonicalValue()} 含它，
 *       理由是「顺序就是比较法算式的一部分」），所以按它作键不引入任何新的不稳定。
 *       顺带还与报告正文「案例一 / 案例二 / 案例三」的引用口径一致。</li>
 *   <li><b>值一律 {@code BigDecimal}</b>，把 {@code double} 挡在计算路径外 ——
 *       {@code QlzgCalcPathDisciplineGuardTest} 禁 {@code double} / {@code Double} /
 *       浮点字面量，而 Jackson 从 JSON 反序列化 {@code 0.97087379} 出来的正是 {@code Double}。
 *       所以装配方（{@code QlzgCalcEngineServiceImpl#assembleContext}）
 *       必须走 {@code new BigDecimal(text)}，<b>不能</b>让 Jackson 直接绑成
 *       {@code Map<Integer, Double>}。</li>
 *   <li>🔴 <b>键序不靠装配方保证</b>。库里 {@code frozen_value_json} 是 MySQL 的
 *       {@code json} 列，它按「键长度、再按字节」重排<b>对象</b>的键
 *       （{@code QlzgParamSnapshotDO} 的注释：「顺序有意义的复合值要存数组」），
 *       于是名次 3 / 10 / 2 读回来是 2 / 3 / 10。而指纹比的是<b>文本</b>，
 *       键序不同则文本不同。所以 {@link #canonicalValue()} 走的
 *       {@code QlzgCalcNumbers#canonicalJson} <b>自己按 sort 数值升序重排</b> ——
 *       规范文本只有一个来源，装配方忘了排序也不会让指纹漂。
 *       🔴 这里<b>不</b>改成在库里存数组：数组读回来是 {@code List}，
 *       「这一项属于哪个案例」就又得靠下标猜，而下标与 {@code sort} 不是一回事
 *       （有案例没被终选时中间会有洞）。</li>
 * </ul>
 *
 * @param snapshotId  {@code qlzg_param_snapshot.id}。🔴 <b>不许</b>参与指纹，
 *                    理由见 {@code QlzgCalcNumbers} 类注释「指纹算的是值不是编号」那一段
 * @param paramKey    参数键
 * @param numValue    数值型冻结值，已按 {@link #scale()} 归一；非数值型时为 {@code null}。
 *                    🔴 当 {@link #jsonValue()} 非空时它是<b>代表值</b>
 *                    （逐案系数的算术平均），理由见 {@link #jsonValue()}
 * @param strValue    文本 / 枚举型冻结值；数值型时为 {@code null}
 * @param jsonValue   逐案系数，{@code sort → 该案例的修正系数}；没有逐案系数时为 {@code null}
 *                    或空。🔴 见上面那一段
 * @param sourceType  来源类型，R36 的判定对象（「每个进入测算的快照 {@code source_type} 不得为空」）
 * @param basis       取值依据原文，进 {@code output_snapshot} 与报告的参数依据 sheet
 * @param scale       {@code param_schema} 声明的精度，可为 {@code null}（未声明）
 * @param rounding    {@code param_schema} 声明的舍入模式名，可为 {@code null}（= {@code HALF_UP}）
 * @author 走进新时代
 */
public record FrozenParam(Long snapshotId,
                          String paramKey,
                          BigDecimal numValue,
                          String strValue,
                          Map<Integer, BigDecimal> jsonValue,
                          String sourceType,
                          String basis,
                          Integer scale,
                          String rounding) {

    /**
     * 🔴 这个参数的<b>值</b>的规范文本形式 —— 参与指纹的就是它
     *
     * <p>数值走 {@link QlzgCalcNumbers#plain(BigDecimal)}（保 scale、不用科学计数法），
     * 文本原样。两者都为空时返回空串而不是 {@code null}，
     * 让指纹的入参个数恒定。
     *
     * <h3>🔴 为什么 {@link #jsonValue()} 必须一起进来 —— 漏了会静默毁掉档案</h3>
     * {@code CalcContext#canonicalInputParts()} 走的正是本方法。
     * 而按因素模型的设计，有逐案系数时 {@link #numValue()} 退化成<b>代表值</b>
     * （各案例系数的算术平均）—— 于是「改掉某一个案例的 53 项系数、而平均值恰好不变」
     * 这个改动<b>不会</b>反映在 {@code numValue} 上。
     * 不扩本方法的后果：D5 判据①（同输入跑 5 次哈希相同）<b>照过</b>，
     * 而归档的 {@code input_snapshot} 已经不再描述产生那个数字的输入 ——
     * 那份档案要存 30 年，而它<b>说谎</b>。
     *
     * <p>🔴 反过来，{@code jsonValue == null} 时必须返回<b>与加这一维之前逐字节相同</b>的文本：
     * 存量档案（收益法 / 成本法、以及因素模型上线前的全部测算）的 {@code input_snapshot}
     * 与指纹不能因为这次改动而漂移，否则「同一份口径重新确认一次再跑」会被判成「结果变了」——
     * 报告被标 STALE、R35 判 BLOCK，而评估师什么都没改。
     * {@code QlzgCalcDeterminismTest} 钉<b>两侧</b>。
     *
     * <p>⚠️ 分隔符 {@code '\u0001'} 与 {@code QlzgCalcNumbers#fingerprint} 用的是同一个，
     * 那是个不会出现在任何合法取值里的控制字符。刻意<b>不</b>用 {@code "|"} 之类：
     * {@code basis} 是自由文本，用户能打出竖线，而两条不同的 {@code (num, json)}
     * 拼出同一个字符串就意味着指纹碰撞。
     *
     * <p>🔴 {@code jsonValue} 是<b>空 Map</b> 时与 {@code null} 走同一支（都返回 {@code base}）：
     * {@code QlzgCalcNumbers#canonicalJson} 对两者一律返回 {@code null}。
     * 少了这一条，「冻结时没录因素明细」与「录了但一条都没选中」会得到两个不同的指纹，
     * 而它们在算式上是同一件事。
     */
    public String canonicalValue() {
        String base;
        if (numValue != null) {
            base = QlzgCalcNumbers.plain(numValue);
        } else {
            base = strValue == null ? "" : strValue;
        }
        String json = QlzgCalcNumbers.canonicalJson(jsonValue);
        return json == null ? base : base + '\u0001' + json;
    }

    /**
     * 取某个案例名次的逐案系数，没有则返回 {@code null}
     *
     * <p>🔴 返回 {@code null} 而<b>不是</b>回落到 {@link #numValue()}：
     * 回落的决定权在<b>调用方</b>（{@code MarketComparisonMethod}），
     * 因为它取决于 {@code source_type} 是不是 {@code FACTOR_DERIVED} ——
     * 本 record 手里没有那个判据，而一个「取不到就静默给平均值」的访问器
     * 会把 A-4 那条 loud 回退纪律整个抹掉。
     */
    public BigDecimal jsonNum(Integer sort) {
        return jsonValue == null || sort == null ? null : jsonValue.get(sort);
    }

}
