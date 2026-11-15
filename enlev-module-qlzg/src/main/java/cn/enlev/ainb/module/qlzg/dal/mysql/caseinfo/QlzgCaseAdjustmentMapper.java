package cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseAdjustmentDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 因素级修正明细 Mapper
 *
 * <h3>🔴 本表 {@code tenant_id} 恒为当前租户，读方法<b>不</b>关拦截</h3>
 * 与 {@code QlzgCaseMatchMapper} 同一条口径：因素明细是<b>某个标的</b>的执业判断
 * （「这个案例的朝向比标的差 2%，因为正南优于东南」），不是可复用的平台资产。
 * 隔壁 {@code QlzgCaseMapper} 里满屏的 {@code TenantUtils.executeIgnore} 是因为
 * 案例库本身可以平台共享，那是<b>另一张表</b>的另一条口径 ——
 * 看到那边有、这边没有，不要「顺手补齐」。补上的后果是
 * A 机构能看到 B 机构对某个标的填的 53 项系数与逐条理由。
 *
 * <h3>🔴 读方法只有一个：{@link #selectListBySubjectId}，它一次取回<b>全部</b>行</h3>
 * 刻意<b>不</b>提供 {@code selectListBySubjectIdAndCaseId}。理由是算术上的：
 * 聚合要为「3 个案例 × 5 步修正链」求 15 个类别合计，
 * 按案例查就是 3 次查询、按（案例, 链步）查就是 15 次；
 * 而一个标的的全部明细只有 212 行（53 项 × 4 列），一次取回再在内存里分组
 * 比 15 次往返便宜得多，也<b>不会出现「查到一半数据被别人改了」</b>这种半一致状态。
 *
 * <p>🔴 少一个查询方法的另一层好处：它让「聚合收的是哪些行」只有一个答案。
 * 若同时存在按案例查与按标的查两条路径，
 * 就会有人用前者做聚合、用后者做渲染，两边收的项集<b>可能不同</b>
 * （例如孤儿行只在其中一条路径上被过滤掉），
 * 于是纸上印的因素表与算式用的系数各说各话 —— 而这正是风险表第 23 条要防的事。
 *
 * <p>⚠️ <b>写入方也走这一个入口</b>：{@code QlzgCaseAdjustmentServiceImpl#saveBatch}
 * 一次保存整个网格（住宅品类 212 格），它用本方法把标的的现有行一次读回来、
 * 在内存里按 {@code (case_id, factor_key)} 建索引来决定「有则更新、无则插入」。
 * 🔴 这里刻意<b>没有</b>一个 {@code selectByUniqueKey(subjectId, caseId, factorKey)}：
 * 逐格查一次就是 212 次往返，而批量写要的「这一格存不存在 + 它冻没冻」
 * 这两个答案<b>本来就在</b>同一批行里。少一个方法也少一条读路径 ——
 * 与上面那条纪律是同一个理由。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCaseAdjustmentMapper extends BaseMapperX<QlzgCaseAdjustmentDO> {

    /**
     * 取一个标的的<b>全部</b>因素明细（估价对象自身那一列 + 每个案例的 53 项）
     *
     * <p>🔴 返回顺序是 {@code (case_id, factor_key)} 升序，<b>不是</b>报告上的显示顺序。
     * 显示顺序由 {@code param_schema} 的 {@code factor_group} / {@code factor_sort} 决定，
     * 那是<b>品类</b>上的声明，本表刻意不冗余存一份 ——
     * 存了就有两份次序，改了品类不传播、也不报错。
     *
     * <p>🔴 调用方（聚合器与表渲染器）<b>必须</b>按 {@code param_schema} 的声明项集
     * 重排并补齐，不能直接遍历本方法的返回值：
     * <ul>
     *   <li><b>补齐</b>：声明了却没有行的因素项按 {@code NO_DIFFERENCE}（100）补 ——
     *       这在算术上与「不补」等价（{@code C_k = 100 + Σ(c_f − 100)}），
     *       但报告的因素表必须把那一行印出来；</li>
     *   <li><b>剔除</b>：库里有行、而 {@code param_schema} 里没有那个 {@code factor_key}
     *       的，是<b>孤儿行</b>，必须丢掉。不丢的后果见
     *       {@link QlzgCaseAdjustmentDO#getFactorKey()} 的注释
     *       （实测修正系数 0.9804 → 0.7576，评估值低约 23%，全程无异常）。</li>
     * </ul>
     *
     * @param subjectId 标的编号，<b>必填</b>
     */
    default List<QlzgCaseAdjustmentDO> selectListBySubjectId(Long subjectId) {
        return selectList(new LambdaQueryWrapperX<QlzgCaseAdjustmentDO>()
                .eq(QlzgCaseAdjustmentDO::getSubjectId, subjectId)
                // 🔴 排序键里带上 id：uk_subject_case_factor 保证了
                //    (tenant_id, subject_id, case_id, factor_key) 唯一，
                //    所以前三列排完其实已经确定，加 id 只是让「唯一键哪天被改松」
                //    这个假设失效时结果仍然稳定，而不是静默变成随查询计划而变
                .orderByAsc(QlzgCaseAdjustmentDO::getCaseId)
                .orderByAsc(QlzgCaseAdjustmentDO::getFactorKey)
                .orderByAsc(QlzgCaseAdjustmentDO::getId));
    }

    /**
     * 改一格的<b>内容</b>：系数、两侧取值文本、判断说明、参考表编码
     *
     * <p>🔴 走「显式 SET 清单」而不是 {@code updateById(整个 DO)}，
     * 与 {@code QlzgCaseSourceServiceImpl#updateCaseSource} 同一条纪律。
     * 清单里刻意<b>没有</b>五样东西：
     * <ul>
     *   <li>{@code subject_id} / {@code case_id} / {@code factor_key} ——
     *       这三列<b>就是</b>唯一键 {@code uk_subject_case_factor}。
     *       改它们不是「改一格的内容」而是「把这一格搬去别处」，
     *       而搬走之后原处那一格凭空消失：聚合按 {@code param_schema} 的声明项集补 100，
     *       纸上的因素表少一行，全程 200 无异常。要换位置就删了重建。</li>
     *   <li>{@code frozen_at} / {@code calculation_id} ——
     *       只归 {@link #markFrozen} 与 {@link #clearFrozen} 写。
     *       两条写路径都能碰这两列的话，「谁把锁解开的」就查不出来了。</li>
     *   <li>{@code tenant_id} 与 {@code creator} / {@code create_time} ——
     *       审计与归属列由框架填。拦截器在 {@code eq(id)} 之外还会补
     *       {@code tenant_id = 当前租户}，所以跨租户本来就改不动，
     *       但<b>不写进 SET 清单</b>才是让这件事在代码里可见。</li>
     * </ul>
     *
     * <p>⚠️ 显式 SET 还有一个 {@code updateById} 给不了的能力：
     * <b>把 {@code coefficient} 写回 NULL</b>。MP 的默认字段策略是 {@code NOT_NULL}，
     * {@code updateById} 会跳过 null 字段 —— 于是「评估师建了行、填错了、想清空」
     * 这个动作在 {@code updateById} 下<b>静默无效</b>（前端显示已保存，库里还是旧值）。
     * 清空是合法的：系数为空由聚合方按「无差异 = 100」补位，
     * 与填 100 在算术上等价（{@code QlzgFactorAggregatorTest} 钉着这件事）。
     *
     * @return 实际更新的行数（0 或 1）。🔴 0 意味着这一行<b>不属于当前租户</b>
     *         （拦截器补的 {@code tenant_id} 条件没命中），调用方要当成「行不存在」处理
     */
    default int updateContent(QlzgCaseAdjustmentDO row) {
        return update(null, new LambdaUpdateWrapper<QlzgCaseAdjustmentDO>()
                .set(QlzgCaseAdjustmentDO::getCoefficient, row.getCoefficient())
                .set(QlzgCaseAdjustmentDO::getSubjectValue, row.getSubjectValue())
                .set(QlzgCaseAdjustmentDO::getCaseValue, row.getCaseValue())
                .set(QlzgCaseAdjustmentDO::getJudgementNote, row.getJudgementNote())
                .set(QlzgCaseAdjustmentDO::getRefTableCode, row.getRefTableCode())
                .eq(QlzgCaseAdjustmentDO::getId, row.getId()));
    }

    /**
     * 冻结：给本次口径用到的那批明细盖上时间戳与测算编号
     *
     * <p>🔴 本方法是 {@link QlzgCaseAdjustmentDO#getFrozenAt()} 的<b>唯一</b>写入方。
     * 少了它，那一列全仓没有任何人写 → 恒为 NULL →
     * 「非空即不可变」这条约束<b>永远不成立</b>，
     * 而 {@code QlzgCaseAdjustmentServiceImpl} 的冻结闸判的正是它：
     * 闸恒开，评估师在报告定稿之后还能改纸上那张因素表的任何一个数，
     * 全程 200 无异常。
     *
     * <p>🔴 {@code AND frozen_at IS NULL} 是<b>承重</b>的，不是防重复的客套：
     * 一个标的会跑多次测算（改一个参数就重算一次），若每次都覆盖，
     * 行上那个「为哪次测算冻的」审计锚就从<b>第一次</b>移动到<b>最新一次</b> ——
     * 而第一次才是它真正被聚合进 {@code frozen_value_json}、进而印上报告的那一次。
     * 覆盖之后档案会说「这一行是为测算 5 冻的」，可纸上那份报告是测算 1 出的，
     * 三年后翻档案的人按 {@code calculation_id} 去对系数，对到的是另一批数。
     * 锚点只准<b>第一次</b>落，之后要么不动、要么由 {@link #clearFrozen} 显式清空再落。
     *
     * <p>⚠️ 由此推出一个<b>正常</b>现象：同一个标的上，不同行的 {@code calculation_id}
     * 可能<b>不同</b>（先冻的那批留着旧锚，后来新增的行拿新锚）。
     * 那不代表数据坏了 —— 想「统一成最新一次」就得先 {@link #clearFrozen}，
     * 而清空的前提是标的名下没有成文报告，那种情形下本来也没有档案要对。
     *
     * @return 实际盖上的行数。🔴 小于 {@code ids.size()} 是<b>正常</b>的
     *         （说明其中一些行早就冻过了），调用方不要把它当失败
     */
    default int markFrozen(Collection<Long> ids, LocalDateTime frozenAt, Long calculationId) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgCaseAdjustmentDO>()
                .set(QlzgCaseAdjustmentDO::getFrozenAt, frozenAt)
                .set(QlzgCaseAdjustmentDO::getCalculationId, calculationId)
                .in(QlzgCaseAdjustmentDO::getId, ids)
                .isNull(QlzgCaseAdjustmentDO::getFrozenAt));
    }

    /**
     * 解冻：把锚点清空，让下一次 {@link #markFrozen} 能重新落
     *
     * <p>🔴 只有 {@code QlzgCaseAdjustmentServiceImpl} 在<b>确认过</b>
     * 「这个标的名下没有任何非 DRAFT 报告」之后才准调它。
     * 判据刻意与 {@code QlzgFileRetentionChecker} 同源
     * （{@code status != DRAFT}，含 {@code VOIDED}）：
     * 纸上的因素表必须永远等于当时聚合用的那批行，
     * 而作废的报告<b>也是</b>发出去过的纸。
     *
     * <p>⚠️ 两列一起清：只清 {@code frozen_at} 会留下一行
     * 「没冻过、却记着某次测算」的自相矛盾的数据
     */
    default int clearFrozen(Long id) {
        if (id == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgCaseAdjustmentDO>()
                .set(QlzgCaseAdjustmentDO::getFrozenAt, null)
                .set(QlzgCaseAdjustmentDO::getCalculationId, null)
                .eq(QlzgCaseAdjustmentDO::getId, id));
    }

}
