package cn.enlev.ainb.module.qlzg.dal.mysql.param;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.param.QlzgParamSnapshotDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 参数口径冻结快照 Mapper
 *
 * <h3>🔴 本表 {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，<b>不</b>关拦截</h3>
 * 与 {@code QlzgParamMapper} <b>刻意相反</b>，而这不是漏改：
 * 参数本身有「平台级」这一档（{@code tenant_id IS NULL}），
 * 但<b>快照没有</b> —— 一次冻结永远是某个机构某一次测算的动作，
 * 不存在「平台共享的快照」。
 *
 * <p>🔴 这一点必须写下来，否则下一个人会看到隔壁 {@code QlzgParamMapper} 里
 * 满屏的 {@code TenantUtils.executeIgnore} 与 {@code OR tenant_id IS NULL}，
 * 以为本 Mapper 漏了，「顺手补齐」—— 补上的后果是
 * A 机构能看到 B 机构某份报告冻了哪些参数、取值依据写的是什么。
 * 那份 {@code basis} 里常常写着机构内部的取价口径。
 *
 * <h3>🔴 写路径只有一条：{@code QlzgParamSnapshotServiceImpl#freeze} 的 insert</h3>
 * 冻结动作由测算创建触发（§11.3.2），本 Mapper 不封装 {@code batchInsert} 之类的东西，
 * 理由与 {@code QlzgCaseMatchMapper} 同一条纪律：加了就会被调用，
 * 而调用方手里还没有真的 {@code calculationId}。
 * 一个 {@code calculationId} 可空的批量写方法，
 * 正好能把「没人负责的确认」写成合法数据。
 *
 * <p>🔴 {@link #bindReport} 是<b>唯一</b>例外，理由与
 * {@code QlzgCalcResultMapper#bindReport} 逐字相同：
 * 它是增量脚本 15 把 {@code report_id} 放开为可空时记下的<b>对价</b>，
 * 而义务要写成方法、不能只写成注释。
 * 🔴 脚本 15 当时点了 {@code QlzgCalculationService} 与 {@code QlzgProvenanceService}
 * 两处，本表是<b>第四</b>处（另两处是 {@code qlzg_calc_result}）——
 * 漏掉它的表现是「报告的参数口径里看不到这批快照」，HTTP 200、无异常。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgParamSnapshotMapper extends BaseMapperX<QlzgParamSnapshotDO> {

    /**
     * 一次测算冻了哪些参数，按 {@code id} 升序
     *
     * <p>🔴 三个消费者，口径必须一致，所以只有这一个方法：
     * <ol>
     * <li><b>R36 的 loader</b>（{@code params.noSourceTypeCount} /
     *     {@code params.allKeyParamsExpertGuide}）—— 数的是本方法返回的行里
     *     {@code source_type} 为空的条数；</li>
     * <li><b>参数确认闸</b>（§11.3.3，HITL 第 ① 闸）—— 逐行给评估师看
     *     「这次测算用了这些参数、值是这个、依据是这句」；</li>
     * <li><b>引擎重算</b>（I3-c）—— {@code input_snapshot} 里的参数快照 ID 列表
     *     要能取回原行，否则「重算一遍给我看」做不到。</li>
     * </ol>
     *
     * <p>🔴 按 {@code id} 升序而不是按 {@code param_key} 排：
     * {@code id} 的顺序就是<b>冻结的顺序</b>，而参数确认闸要按它渲染
     * （评估师是逐个确认的，顺序变了两次打开页面看到的清单不一样）。
     *
     * <p>⚠️ {@code calculationId} 为 {@code null} 时返回空列表，<b>不</b>发一条
     * {@code WHERE calculation_id IS NULL} —— 那种行是 I3 之前不可能存在的，
     * 查它等于把「传错了参数」伪装成「查到了一批孤儿快照」。
     */
    default List<QlzgParamSnapshotDO> selectListByCalculationId(Long calculationId) {
        if (calculationId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgParamSnapshotDO>()
                .eq(QlzgParamSnapshotDO::getCalculationId, calculationId)
                .orderByAsc(QlzgParamSnapshotDO::getId));
    }

    /**
     * 一条参数被冻进过几次口径，用于 {@code PARAM_REFERENCED_BY_SNAPSHOT}
     *
     * <p>🔴 返回<b>条数</b>而不是 {@code exists} 的布尔值，是为了让错误信息里能写
     * 「已被 3 次口径冻结引用」——「已被引用」这句话评估师看不出严重程度，
     * 而 3 次与 0 次的处置是相反的（3 次意味着改它会同时让三份档案的口径失效，
     * 应该新建一条而不是改这条；0 次意味着随便改）。
     *
     * <p>🔴 {@code paramId} 为 {@code null} 时返回 {@code 0L} 而<b>不</b>发 SQL：
     * 少了这句 {@code WHERE param_id IS NULL} 会把「调用方传错了」伪装成
     * 「这条参数没被引用过，可以删」。
     */
    default Long countByParamId(Long paramId) {
        if (paramId == null) {
            return 0L;
        }
        return selectCount(new LambdaQueryWrapperX<QlzgParamSnapshotDO>()
                .eq(QlzgParamSnapshotDO::getParamId, paramId));
    }

    /**
     * 🔴 脚本 15 的<b>第四处对价</b>：I4 建报告时把这批口径快照挂到报告上
     *
     * <p>🔴 与 {@code QlzgCalcResultMapper#bindReport} 同一条纪律，逐字适用：
     * 只改 {@code report_id} 一列、只改 {@code report_id IS NULL} 的行、
     * 返回<b>实际改动行数</b>且调用方必须与 {@code ids.size()} 比对。
     * 少写 {@code IS NULL} 那半句的后果是重新出稿会把已挂在报告 A 上的口径
     * 搬到报告 B，而报告 A 早就导出了 —— 两份档案指向同一批快照，
     * 其中一份的 {@code basis} 会被另一份的读者当成自己的取价依据。
     *
     * <p>🔴🔴 漏掉本方法的失败<b>比另外三处更安静</b>：
     * R36 的 loader 与参数确认闸都是按 {@code calculation_id} 读的
     * （{@link #selectListByCalculationId}），所以测算、复核、出稿<b>全都照常通过</b>。
     * 真正丢的是档案侧那个问题 ——「这份报告当时冻了哪些参数、依据写的是什么」——
     * 从报告这一侧查回来是<b>空集</b>，而报告上印着的数是对的。
     * 30 年后没人能从 {@code report_id IS NULL} 的几千行里认出哪几行属于哪份报告。
     *
     * <p>⚠️ 参数类溯源的回填<b>不</b>走 {@code QlzgProvenanceMapper#selectIdsBySource}
     * （那条按 {@code (source_type, source_id)} 查，而一个参数会被多次测算用到，
     * 那样会把别的测算的溯源也拖到本报告上）；
     * 走的是本表的 {@code provenance_id} → 主键 {@code IN (...)}。
     *
     * @param reportId 报告编号，<b>必填</b>
     * @param ids      快照行编号集合，空则不发 SQL
     * @return 实际更新的行数
     */
    default int bindReport(Long reportId, Collection<Long> ids) {
        if (reportId == null || ids == null || ids.isEmpty()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgParamSnapshotDO>()
                .set(QlzgParamSnapshotDO::getReportId, reportId)
                .in(QlzgParamSnapshotDO::getId, ids)
                .isNull(QlzgParamSnapshotDO::getReportId));
    }

}
