package cn.enlev.ainb.module.qlzg.engine.operator;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgOperatorEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallResult;
import cn.enlev.ainb.module.qlzg.service.caseinfo.QlzgCaseRecallService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 算子①的房地产实现：六层 SQL 召回 + 确定性打分（§8.3）
 *
 * <h3>🔴 本类<b>一行算法都没有</b>，它只是把 I2 已经交付的召回器接到算子位上</h3>
 * 这不是偷懒，而是 {@code QlzgCaseMatchDO} 类注释里那条纪律的落地：
 * 「『预览』与『落库』必须调<b>同一个</b>召回器与<b>同一个</b>打分器」。
 * I2 的召回面板调 {@code QlzgCaseRecallService#recallPreview}，
 * I3 的测算也调它 —— 于是评估师在面板上看到的 8 条候选，
 * 与落进 {@code qlzg_case_match} 的 8 行，是<b>同一次</b>计算的产物。
 *
 * <p>🔴 反过来说：本类里<b>不许</b>出现「再排一次序」「再截断一次」「过滤掉得分低于 X 的」
 * 这类代码。任何一处这样的加工都会让「面板上看到的」与「测算用的」分家，
 * 而分家的表现是评估师明明勾了 3 条、报告里却只出现 2 条 ——
 * 他会先去查是不是别人改了数据。
 *
 * <h3>🔴 落库不在这里</h3>
 * 写 {@code qlzg_case_match} 与写 {@code qlzg_project.procedure_limited}
 * 都发生在 {@code QlzgCalculationServiceImpl} 那一次事务里。
 * 理由见 {@link ComparableSelector} 的类注释：预览是评估师反复点的动作，
 * 让算子自己写库的话，点一次预览就改一次项目状态。
 *
 * @author 走进新时代
 */
@Component
@QlzgModuleGate(QlzgModuleEnum.CASE)
public class RealEstateComparableSelector extends QlzgRealEstateOperator implements ComparableSelector {

    @Resource
    private QlzgCaseRecallService caseRecallService;

    @Override
    public String operatorCode() {
        return QlzgOperatorEnum.COMPARABLE_SELECTOR.getCode();
    }

    @Override
    public QlzgCaseRecallResult select(Long subjectId) {
        return caseRecallService.recallPreview(subjectId);
    }

}
