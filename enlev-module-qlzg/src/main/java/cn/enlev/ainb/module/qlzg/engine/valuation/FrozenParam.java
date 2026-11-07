package cn.enlev.ainb.module.qlzg.engine.valuation;

import java.math.BigDecimal;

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
 * @param snapshotId  {@code qlzg_param_snapshot.id}。🔴 <b>不许</b>参与指纹，
 *                    理由见 {@code QlzgCalcNumbers} 类注释「指纹算的是值不是编号」那一段
 * @param paramKey    参数键
 * @param numValue    数值型冻结值，已按 {@link #scale()} 归一；非数值型时为 {@code null}
 * @param strValue    文本 / 枚举型冻结值；数值型时为 {@code null}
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
     */
    public String canonicalValue() {
        if (numValue != null) {
            return QlzgCalcNumbers.plain(numValue);
        }
        return strValue == null ? "" : strValue;
    }

}
