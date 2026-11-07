package cn.enlev.ainb.module.qlzg.dal.mysql.calculation;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalcResultDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 测算结果确定 Mapper
 *
 * <h3>🔴 本表 {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，走正常租户拦截</h3>
 * 与 {@code QlzgCalculationMapper} 同一条口径，理由也相同：
 * 结果确定是某机构某评估师的执业判断，没有「平台共享的综合结论」。
 *
 * <h3>🔴 写路径只有一条：{@code QlzgCalcResultServiceImpl#determine} 的 insert</h3>
 * {@code combine_type} / {@code determination_reason} / {@code deviation_rate}
 * 的写入与校验都在那里，本 Mapper 刻意<b>没有</b> {@code update} 语义的方法。
 * {@link #bindReport} 是<b>唯一</b>例外，
 * 理由与 {@code QlzgCalculationMapper#bindReport} 完全一样：
 * 它是增量脚本 15 把 {@code report_id} 放开为可空时记下的<b>对价</b>，
 * 而义务要写成方法。
 *
 * <p>🔴 别在这里加一个「更新结果确定」的方法：改判是<b>新增一行</b>
 * （《资产评估法》第二十九条要求旧版本永久保留），
 * 一个能原地改 {@code final_value} 的方法存在的当天，
 * 「报告上那个数是哪一版综合出来的」就没有答案了 ——
 * 而 {@code qlzg_report_field} 记的是 {@code calc_result_id}，
 * 原地改会让一份<b>已经导出</b>的报告与它引用的依据行不再一致，
 * 且两处都不报错。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCalcResultMapper extends BaseMapperX<QlzgCalcResultDO> {

    /**
     * 一个标的下<b>全部</b>的结果确定行，按 {@code id} 降序（最新在前）
     *
     * <p>🔴 这就是脚本 15 补 {@code idx_subject (subject_id)} 的那个查询。
     * 原有的 {@code idx_report_subject (report_id, subject_id)} 以 {@code report_id}
     * 打头，而 {@code report_id} 放开为可空之后（I3 阶段它<b>恒为 NULL</b>），
     * 按标的查的前缀就断了 —— 走不上索引的表现是「结果确定页越用越慢」，
     * 而它不报错。
     *
     * <p>🔴 返回<b>列表</b>而不是「最新那一行」：一个标的可以有多行
     * （评估师先按算术平均综合了一版，复核打回来改成加权，又存一版），
     * 而<b>改判本身是审计对象</b>。只返回最新一行的方法会让「为什么改了」
     * 这个问题无处可查。
     *
     * <p>🔴 要「当前生效的那一行」用 {@link #selectLatestBySubjectId}，
     * 它是本方法 + 取第一行，<b>不是</b>另一条 SQL ——
     * 两条各自排序的查询迟早会排出不同的顺序。
     *
     * @param subjectId 标的编号，<b>必填</b>；{@code null} 时返回空列表
     */
    default List<QlzgCalcResultDO> selectListBySubjectId(Long subjectId) {
        if (subjectId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgCalcResultDO>()
                .eq(QlzgCalcResultDO::getSubjectId, subjectId)
                .orderByDesc(QlzgCalcResultDO::getId));
    }

    /**
     * 一个标的<b>当前生效</b>的结果确定行 —— 报告结论取的就是它
     *
     * <p>🔴 报告正文里的评估结论、中文大写金额、单价全部取自本方法返回的行，
     * <b>不</b>取自 {@code qlzg_calculation.result_value}。
     * 搞反的后果是报告上的数与评估师在「结果确定」页选的数不是同一个，
     * 而两处都不会报错。
     *
     * <p>🔴 判据是 {@code id} 最大，<b>不是</b> {@code update_time} 最新：
     * 「后存的那一版就是当前生效的」是本表的不变量
     * （改判是<b>新增一行</b>，不是原地改），而 {@code update_time}
     * 会被任何一次无关的列更新推后。
     *
     * @return 没有则返回 {@code null}。🔴 调用方<b>不许</b>把它当成
     *         「还没做结果确定」与「这个标的不需要结果确定」两种情况的共同答案 ——
     *         前者要提示去做，后者要说明为什么不需要，两者的文案不同
     */
    default QlzgCalcResultDO selectLatestBySubjectId(Long subjectId) {
        List<QlzgCalcResultDO> list = selectListBySubjectId(subjectId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 一份报告<b>当前引用</b>的结果确定行 —— 供复核期的事实装载器用
     *
     * <p>🔴 走 {@code idx_report_subject}（{@code report_id} 打头），
     * 而 {@code report_id} 在 I3 阶段恒为 NULL、脚本 15 放开为可空之后
     * 由 {@link #bindReport} 填上 —— 所以本方法只对<b>已经出过稿</b>的报告有意义，
     * 对草稿期（还没绑）的报告返回 {@code null}。
     *
     * <p>🔴 与 {@link #selectLatestBySubjectId} 的差别就是全部要点，别混用：
     * <ul>
     *   <li>{@code BySubjectId} 问的是「这个标的<b>最新</b>综合出了什么」——
     *       出稿页用它，因为那时还没有报告，只有标的；</li>
     *   <li>{@code ByReportId} 问的是「这份<b>已经存在的报告</b>当初引用了哪一版」——
     *       复核期用它。</li>
     * </ul>
     * 出稿之后评估师又改判了一次（{@code determine} 插入新的一行），
     * 那么 {@code BySubjectId} 会指向新行、而本报告引用的仍是<b>旧行</b>。
     * 复核期若按标的取，R02 / R08 / R09 / R34 判的就不是纸面上那份报告的结论 ——
     * 报告上写着一个数、复核说另一个数没问题，两处都不报错。
     *
     * <p>🔴 <b>刻意不做「查不到就退回按标的取」的兜底</b>：
     * 返回 {@code null} 时装载器让 {@code calc.activeMethodCount = 0}，
     * 于是 R02（≥2 种方法）判 BLOCK。这是<b>诚实</b>的结果 ——
     * 一份还没有结果确定行的报告本来就不能定稿。
     * 兜底会把「没有结论」翻译成「结论没问题」，那正是 R02 要抓的事。
     *
     * <p>🔴 判据同样是 {@code id} 最大：同一份报告可以被绑上多行
     * （出稿 → 改判 → 重新出稿，{@link #bindReport} 只填 {@code report_id IS NULL} 的行，
     * 于是旧行仍挂着这个 {@code report_id}），
     * 而「后存的那一版就是当前生效的」是本表的不变量。
     *
     * @return 没有则返回 {@code null}
     */
    default QlzgCalcResultDO selectLatestByReportId(Long reportId) {
        if (reportId == null) {
            return null;
        }
        List<QlzgCalcResultDO> list = selectList(new LambdaQueryWrapperX<QlzgCalcResultDO>()
                .eq(QlzgCalcResultDO::getReportId, reportId)
                .orderByDesc(QlzgCalcResultDO::getId));
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 🔴 脚本 15 的<b>对价</b>：I4 建报告时把这批结果确定行挂到报告上
     *
     * <p>🔴 与 {@code QlzgCalculationMapper#bindReport} 同一条纪律，
     * 逐字适用：只改 {@code report_id} 一列、只改 {@code report_id IS NULL} 的行、
     * 返回<b>实际改动行数</b>且调用方必须与 {@code ids.size()} 比对。
     * 少写 {@code IS NULL} 那半句的后果是重新出稿会把已挂在报告 A 上的结论
     * 搬到报告 B，而报告 A 早就导出了。
     *
     * <p>⚠️ 本方法<b>不</b>回填 {@code field_id} ——
     * 那是 {@code qlzg_report_field} 的行建出来之后另一次的事。
     *
     * @param reportId 报告编号，<b>必填</b>
     * @param ids      结果确定行编号集合，空则不发 SQL
     * @return 实际更新的行数
     */
    default int bindReport(Long reportId, Collection<Long> ids) {
        if (reportId == null || ids == null || ids.isEmpty()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgCalcResultDO>()
                .set(QlzgCalcResultDO::getReportId, reportId)
                .in(QlzgCalcResultDO::getId, ids)
                .isNull(QlzgCalcResultDO::getReportId));
    }

}
