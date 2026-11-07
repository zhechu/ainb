package cn.enlev.ainb.module.qlzg.service.calculation;

import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultDetermineReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.calculation.vo.QlzgCalcResultRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalcResultDO;

import java.util.Collection;
import java.util.List;

/**
 * 结果确定（多方法综合）Service —— §11.4.3
 *
 * <h3>🔴 「当前结论」是 {@code ORDER BY id DESC LIMIT 1}，不是「唯一那一行」</h3>
 * 一个标的可以有<b>多行</b> {@code qlzg_calc_result}：改判本身是审计对象
 * （见 {@code QlzgCalcResultDO} 类注释）。所以本接口的读方法分两种，
 * 名字上必须分得开 —— {@link #getLatestBySubjectId} 给报告正文用，
 * {@link #getCalcResultListBySubjectId} 给「这个标的改判过几次」那个列表用。
 *
 * <h3>🔴 改判写<b>新行</b>，没有 update 接口</h3>
 * 与 {@code QlzgCalculationService}「重算写新行」同一条纪律：
 * 一个能把已经写进报告的 {@code final_value} 就地改掉的接口存在的当天，
 * 「报告上那个数是哪一次判断出来的」就再也答不出来了 ——
 * 而《资产评估法》第二十九条要求旧版本永久保留。
 *
 * <h3>🔴 {@link #preview} 不是「顺手加的一个只读版」，它是必需的</h3>
 * 既然改判写新行，那么「先存下来看看离散度是多少、再决定要不要改权重」
 * 这个很自然的动作会在档案里留下<b>一行一次微调</b>。
 * 预览不写库，所以评估师可以反复调权重看最终值，只在满意之后落一次。
 *
 * @author 走进新时代
 */
public interface QlzgCalcResultService {

    /**
     * 做一次结果确定，<b>新增一行</b>
     *
     * <p>🔴 校验顺序是「参与了什么 → 权重 → 结论 → 理由」，
     * 全部校验都在<b>写库之前</b>：任何一条错误码都不该留下半行。
     * 理由的错误码（045–047）刻意排在最后，
     * 因为「哪几次测算参与」与「权重对不对」是客观的、当场就能改，
     * 而「取舍理由写得够不够」要评估师重新组织一段话 ——
     * 先报客观的那批，他一次就能改完，不用来回提交三次。
     *
     * @return 新建的结果确定编号
     */
    Long determine(QlzgCalcResultDetermineReqVO reqVO);

    /**
     * 与 {@link #determine} 走<b>完全相同</b>的校验与计算，但不写库
     *
     * <p>🔴 返回的 {@link QlzgCalcResultRespVO#getId()} 恒为 {@code null} ——
     * 那就是「这是预览」的判据。
     *
     * <p>🔴 两个方法必须共用同一个装配函数：分成两份实现的话，
     * 预览时看到的最终值与存下来那个数会漂，
     * 而漂的表现是「我明明看着是 111 万，存下来变成 112 万」。
     */
    QlzgCalcResultRespVO preview(QlzgCalcResultDetermineReqVO reqVO);

    /**
     * 取一行，不存在返回 {@code null}
     */
    QlzgCalcResultDO getCalcResult(Long id);

    /**
     * 校验存在，不存在抛 {@code CALC_RESULT_NOT_EXISTS}
     */
    QlzgCalcResultDO validateCalcResultExists(Long id);

    /**
     * 一个标的<b>最新</b>的那一行，没有则返回 {@code null}
     *
     * <p>🔴 判「最新」按 {@code id} 最大，不按 {@code update_time} ——
     * 理由见 {@code QlzgCalcResultMapper#selectLatestBySubjectId}。
     *
     * <p>⚠️ 返回 {@code null} 有两种意思，调用方<b>不许</b>混为一谈：
     * 「还没做结果确定」与「这个标的不需要结果确定」。
     * 报告正文渲染时要区分（前者提示去做，后者直接不出这一节）。
     */
    QlzgCalcResultDO getLatestBySubjectId(Long subjectId);

    /**
     * {@link #getLatestBySubjectId} 的接口形状，没有则返回 {@code null}
     *
     * <p>🔴 与 {@link #getCalcResultRespVO} 分开而不是让调用方
     * 「先取 id 再查一次」：后者是两条 SQL，而两条 SQL 之间那一版可能被改判掉 ——
     * 于是拿到的不是「刚才那个最新」而是「又一个更新的」。
     * 本方法在<b>同一次</b>读取里装配完。
     */
    QlzgCalcResultRespVO getLatestCalcResultRespVOBySubjectId(Long subjectId);

    /**
     * 一个标的下做过的全部结果确定，按 {@code id} 降序
     */
    List<QlzgCalcResultDO> getCalcResultListBySubjectId(Long subjectId);

    /**
     * 取一行的接口形状，不存在抛 {@code CALC_RESULT_NOT_EXISTS}
     */
    QlzgCalcResultRespVO getCalcResultRespVO(Long id);

    /**
     * 一个标的下的接口形状清单，按 {@code id} 降序
     */
    List<QlzgCalcResultRespVO> getCalcResultRespListBySubjectId(Long subjectId);

    /**
     * 🔴 I4 建报告时<b>必须</b>调它，把这批结果确定挂到报告上
     *
     * <p>与 {@code QlzgCalculationService#bindReport} 同一条对价：
     * 脚本 15 把 {@code qlzg_calc_result.report_id} 放开为可空，换来的就是这一句。
     *
     * @return 实际更新的行数。🔴 调用方<b>必须</b>与 {@code ids.size()} 比对
     */
    int bindReport(Long reportId, Collection<Long> ids);

}
