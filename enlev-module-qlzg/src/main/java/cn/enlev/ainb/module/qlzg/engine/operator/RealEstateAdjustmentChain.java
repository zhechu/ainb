package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.engine.valuation.QlzgCalcNumbers;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 算子③的房地产实现：交易情况 → 市场状况/时点 → 区位 → 实物 → 权益
 *
 * <h3>🔴 五步的<b>顺序</b>不由本类决定，由 {@code param_schema} 的 {@code chain_step} 决定</h3>
 * 种子（脚本 06）里那五个 {@code adj_*} 项各带一个 {@code chain_step}：
 * {@code adj_transaction}=1、{@code adj_market_time}=2、{@code adj_location}=3、
 * {@code adj_physical}=4、{@code adj_equity}=5。
 * 本类只负责「按传进来的 {@code stepOrder} 升序施加」，<b>不</b>硬编码这五步 ——
 * 硬编码的话，机构把某个品类的修正顺序调成「先区位后时点」（那是合法的执业判断）
 * 就要改代码，而 {@code param_schema} 是<b>机构可配</b>的数据。
 *
 * <p>🔴 也因此本类<b>不</b>校验「是不是恰好五步」：设备（I18）与无形资产（I21）
 * 各有自己的 {@code DeviceAdjustmentChain} / {@code IntangibleAdjustmentChain}，
 * 步数与含义都不同。「五步」是房产品的品类配置，不是算子的契约。
 *
 * <h3>🔴 每一步之后都 {@code setScale(8)}，而连乘积<b>不</b>经过这些中间舍入</h3>
 * 见 {@link ChainResult#product()} 的注释：两者在第 8 位小数上会有差别，
 * 那是<b>刻意的</b>，不要「统一」掉。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CALC)
public class RealEstateAdjustmentChain extends QlzgRealEstateOperator implements AdjustmentChain {

    @Override
    public String operatorCode() {
        return QlzgOperatorEnum.ADJUSTMENT_CHAIN.getCode();
    }

    @Override
    public ChainResult apply(BigDecimal baseValue, List<ChainStep> steps) {
        if (baseValue == null) {
            throw new IllegalArgumentException("修正链的基数不能为空：这是代码缺陷，"
                    + "调用方应当在装配 CalcContext 时就拦下缺失的输入");
        }
        List<ChainStep> ordered = orderAndValidate(steps);

        List<ChainOutcome> outcomes = new ArrayList<>(ordered.size());
        BigDecimal current = QlzgCalcNumbers.scale(baseValue, QlzgCalcNumbers.INTERMEDIATE_SCALE);
        // 🔴 连乘积独立累乘，不复用每一步已舍入的输出，理由见 ChainResult#product()
        BigDecimal product = BigDecimal.ONE;
        for (ChainStep step : ordered) {
            BigDecimal before = current;
            product = product.multiply(step.coefficient());
            current = QlzgCalcNumbers.scale(before.multiply(step.coefficient()),
                    QlzgCalcNumbers.INTERMEDIATE_SCALE);
            outcomes.add(new ChainOutcome(step.stepOrder(), step.code(), step.label(),
                    step.coefficient(), before, current, basisOrPlaceholder(step.basis())));
        }
        return new ChainResult(current,
                QlzgCalcNumbers.scale(product, QlzgCalcNumbers.INTERMEDIATE_SCALE),
                outcomes);
    }

    /**
     * 按 {@code stepOrder} 升序排一次，并拒绝重复的步序
     *
     * <p>🔴 <b>不</b>信任入参的列表顺序：调用方可能从 JSON 反序列化出这个列表，
     * 而 MySQL 的 {@code json} 列会按键长重排<b>对象</b>的键
     * （本仓在 {@code ext_json} 与 {@code score_detail} 上已经栽过两次）。
     * 数组不重排，但「装进数组之前」那一步可能用的是 {@code HashMap} 的遍历顺序。
     *
     * <p>🔴 重复的步序<b>必须拒</b>，不能「取先出现的那个」：
     * 两个 {@code step_order=3} 意味着 {@code output_snapshot} 里会出现两行同名步骤，
     * 而报告正文按步序引用修正过程 —— 读的人会以为其中一行是多余的重复渲染。
     */
    private List<ChainStep> orderAndValidate(List<ChainStep> steps) {
        if (steps == null || steps.isEmpty()) {
            return List.of();
        }
        Set<Integer> seen = new HashSet<>(steps.size() * 2);
        for (ChainStep step : steps) {
            if (step == null) {
                throw new IllegalArgumentException("修正链的步骤不能为 null");
            }
            if (step.coefficient() == null) {
                throw new IllegalArgumentException("修正链步骤「" + step.code() + "」的系数为空："
                        + "系数取自已冻结的参数快照，为空说明该参数没有被确认，"
                        + "而引擎应当已经用 CALCULATION_INPUT_REQUIRED 拦下了它");
            }
            if (!seen.add(step.stepOrder())) {
                throw new IllegalArgumentException("修正链的步序重复：" + step.stepOrder()
                        + "（步骤「" + step.code() + "」）");
            }
        }
        List<ChainStep> ordered = new ArrayList<>(steps);
        // 🔴 List#sort 是稳定排序，但 stepOrder 已校验唯一，所以稳定性在这里用不上
        ordered.sort(Comparator.comparingInt(ChainStep::stepOrder));
        return ordered;
    }

    /**
     * 依据为空时填一句占位，而不是留空
     *
     * <p>🔴 见 {@link ChainStep#basis()}：留空的单元格在报告上看起来像
     * 「这一项没有依据要求」，而事实是「这一项有依据要求但没填」。
     * 两者对复核人的意义完全不同 —— 前者不需要追问，后者必须追问。
     */
    private static String basisOrPlaceholder(String basis) {
        return basis == null || basis.isBlank() ? "（未提供依据）" : basis;
    }

}
