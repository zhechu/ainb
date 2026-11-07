package cn.enlev.ainb.module.qlzg.dal.mysql.calculation;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 测算 Mapper
 *
 * <h3>🔴 本表 {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，走正常租户拦截</h3>
 * 一次测算是某机构某评估师的动作，没有「平台共享的测算」这种东西。
 * 所以本 Mapper 里<b>一个 {@code TenantUtils.executeIgnore} 都不该出现</b> ——
 * 隔壁 {@code QlzgParamMapper} 满屏都是它，那是 {@code qlzg_param.tenant_id}
 * <b>可空</b>（NULL = 平台级参数）导致的，与本表无关。
 *
 * <h3>🔴 {@code insert} 的业务封装在 I3-c，本 Mapper 只有两个读方法 + 两个定向写</h3>
 * 测算引擎（六算子 + 四个 {@code ValuationMethod}）是 I3-c 的交付物。
 * 这里<b>刻意不加 {@code insert} 的业务封装</b>：加了就会被调用，
 * 而调用方手里还没有引擎的输出。
 *
 * <p>🔴 两个例外都<b>必须</b>现在就存在，因为它们的义务是 I3-b 自己欠下的：
 * <ul>
 * <li>{@link #bindReport} 是增量脚本 15 把 {@code report_id} 放开为可空时记下的<b>对价</b>：
 *     放开约束换来的是「I4 建报告时必须回填」这个义务；</li>
 * <li>{@link #markStale} 是 {@code QlzgCalculationStatusEnum} 类注释里那句
 *     「实现顺序是<b>先做自动标记（I3）</b>，再开 R11」的落地：
 *     I3-b 交付的 {@code changeFrozenValue}（改已冻结口径）是自动标记的<b>第一个触发源</b>。</li>
 * </ul>
 * 义务要写成方法，不能只写在注释里。
 * 注释会被跳过，方法会被 IDE 的「查找用法」找到。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCalculationMapper extends BaseMapperX<QlzgCalculationDO> {

    /**
     * 一个标的下跑过的<b>全部</b>测算，按 {@code id} 降序（最新在前）
     *
     * <p>🔴 本表<b>不需要</b>新索引：脚本 04 建的
     * {@code idx_subject_method (subject_id, method_code)} 的最左前缀就是
     * {@code subject_id}，本查询直接用它。
     * （脚本 15 补的那个 {@code idx_subject} 是加在 {@code qlzg_calc_result} 上的 ——
     * 那张表原有的 {@code idx_report_subject} 以 {@code report_id} 打头，
     * 而 {@code report_id} 放开为可空之后，按标的查的前缀就断了。）
     *
     * <p>🔴 调用它的是 I3 的「结果确定」页：一个标的下可能跑过
     * 比较法与收益法两次测算，页面要列出它们并让评估师选综合方式
     * （{@code qlzg_calc_result.combine_type}）。
     *
     * <p>🔴 <b>不过滤 {@code method_code}</b>，也<b>不过滤 {@code status}</b>：
     * <ul>
     * <li>不过滤方法：结果确定页要的是「这个标的有哪几种方法的结果」，
     *     按方法各查一次是 N 次往返，而 N 由用户选了什么决定；</li>
     * <li>不过滤状态：{@code FAILED} 的行<b>必须</b>可见 ——
     *     「你算过三次，为什么只给我看成功那一次」是真实的质询问题。
     *     而 {@code STALE} 的行更要可见：R11
     *     （{@code calc.staleCount == 0}，BLOCK）判的就是它，
     *     过滤掉之后 R11 恒为空真，一条永远为空的 BLOCK 规则比没有规则更坏。</li>
     * </ul>
     * 🔴 要「最新一次成功测算」的调用方自己过滤。这个口径<b>不能</b>做成
     * 一个 {@code onlySuccess} 参数：加了就迟早有人把 {@code true} 的结果
     * 喂给结果确定页，于是评估师看到的清单里没有那次失败的测算，
     * 而它会以为自己没算过。
     *
     * <p>🔴 按 {@code id DESC} 而不是 {@code create_time DESC}：
     * 同一秒内两次测算（批量重算）的 {@code create_time} 相同，
     * 排出来的顺序取决于执行计划，两次刷新页面看到的清单顺序会变。
     *
     * @param subjectId 标的编号，<b>必填</b>；{@code null} 时返回空列表
     */
    default List<QlzgCalculationDO> selectListBySubjectId(Long subjectId) {
        if (subjectId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgCalculationDO>()
                .eq(QlzgCalculationDO::getSubjectId, subjectId)
                .orderByDesc(QlzgCalculationDO::getId));
    }

    /**
     * 🔴 脚本 15 的<b>对价</b>：I4 建报告时把这批测算挂到报告上
     *
     * <p>🔴 只改 {@code report_id} 一列，且<b>只改 {@code report_id IS NULL} 的行</b>。
     * 后半句是本方法的全部安全性所在：少了它，重跑一次成文
     * （复核打回来 → 改 → 重新出稿）会把已经挂在报告 A 上的测算
     * 悄悄搬到报告 B，而报告 A 早就导出了、看不出来少了一行依据。
     *
     * <p>🔴 返回<b>实际改动的行数</b>，调用方<b>必须</b>与 {@code ids.size()} 比对。
     * 不相等意味着其中某些行已经有了 {@code report_id}（被别人挂过），
     * 那是一件要报出来的事，不是可以忽略的。
     * 静默吞掉这个差值的后果是：一份报告的依据清单少了两行，
     * 而所有接口都返回 200。
     *
     * @param reportId 报告编号，<b>必填</b>
     * @param ids      测算编号集合，空则不发 SQL（{@code IN ()} 是语法错误）
     * @return 实际更新的行数
     */
    default int bindReport(Long reportId, Collection<Long> ids) {
        if (reportId == null || ids == null || ids.isEmpty()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgCalculationDO>()
                .set(QlzgCalculationDO::getReportId, reportId)
                .in(QlzgCalculationDO::getId, ids)
                .isNull(QlzgCalculationDO::getReportId));
    }

    /**
     * 🔴 R11 的自动标记：口径一变，把绑着它的测算标成 {@code STALE}
     *
     * <p>🔴 <b>只改 {@code status = SUCCESS} 的行</b>，这一句是本方法的全部语义所在，
     * 三个状态各有理由：
     * <ul>
     * <li>{@code SUCCESS → STALE}：这才是要防的事 —— 结果<b>能</b>被拿去出稿，
     *     而它用的参数已经不是当初确认的那一份；</li>
     * <li>{@code FAILED} <b>不动</b>：{@code QlzgCalculationStatusEnum#FAILED} 的注释要求
     *     失败必须可见（「你算过三次，为什么只给我看成功那一次」）。
     *     把它改成 STALE 等于<b>抹掉一次失败的记录</b>，
     *     而 STALE 的措辞（「输入已变化，待重算」）会让评估师以为那次是算成功了的；</li>
     * <li>{@code STALE} <b>不动</b>：已经是 STALE 了，重写一遍只是白占一次
     *     {@code update_time}，而 {@code update_time} 是排障时判「谁最后碰过这行」的唯一线索。</li>
     * </ul>
     *
     * <p>🔴 <b>反方向不存在</b>：没有任何方法能把 STALE 改回 SUCCESS。
     * 理由写在 {@code QlzgCalculationStatusEnum} 的类注释里（一个能改回去的接口存在的当天，
     * R11 就从一条 BLOCK 规则变成一个可以绕过的建议）。
     * 唯一出路是<b>重算</b> —— 重算写的是一份<b>新</b>的 {@code qlzg_calculation} 行，
     * 不是在原行上抹状态。
     *
     * <p>⚠️ 返回<b>实际改动的行数</b>，0 是<b>合法</b>的（这次测算本来就 FAILED，
     * 或者上一次改口径已经标过了）。调用方<b>不要</b>把 0 当成失败来抛 ——
     * 那会让「改口径」这个动作在已失败的测算上变成不可用的功能。
     *
     * @param calculationId 测算编号，{@code null} 时不发 SQL 直接返回 0
     *                      （快照行的 {@code calculation_id} 可空，
     *                      那种行没有绑定的测算，无标可打）
     * @return 实际更新的行数（0 或 1）
     *
     * <p>✅ <b>上面那三档状态区分现在有数据库级用例了</b>（I3-c 还的账）：
     * H2 测试脚本已建本表，{@code QlzgCalculationMapperTest.MarkStale} 七条用例
     * 逐档钉住「SUCCESS 改、FAILED 不改、STALE 不重写」，外加两条容易被忘的：
     * 改状态<b>不许</b>顺手清掉 {@code result_value}（那正是 STALE 要对照的数），
     * 以及跨租户标不动别人的行。
     * 🔴 改本方法的 WHERE 之前先跑那一组 —— 漏掉 {@code .eq(status, SUCCESS)} 的后果是
     * 一次改口径把一条 {@code FAILED} 的测算抹成 {@code STALE}，
     * 而 {@code STALE} 的措辞是「输入已变化，待重算」——
     * 读的人会以为那次算成功过，全程无异常、无日志。
     */
    default int markStale(Long calculationId) {
        if (calculationId == null) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgCalculationDO>()
                .set(QlzgCalculationDO::getStatus, QlzgCalculationStatusEnum.STALE.getStatus())
                .eq(QlzgCalculationDO::getId, calculationId)
                .eq(QlzgCalculationDO::getStatus, QlzgCalculationStatusEnum.SUCCESS.getStatus()));
    }

}
