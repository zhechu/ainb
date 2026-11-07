package cn.enlev.ainb.module.qlzg.dal.mysql.provenance;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 溯源 Mapper
 *
 * <h3>🔴🔴 本 Mapper <b>只有 {@link #bindReport} 一个写方法，这是刻意的</b></h3>
 * {@code QlzgProvenanceDO} 的类注释写了 {@code PROVENANCE_IMMUTABLE}：
 * 本表不提供修改与删除入口。
 *
 * <p>🔴 所以这里<b>不封装</b> {@code updateById} / {@code deleteById} /
 * {@code update(entity, wrapper)} 的任何业务变体。
 * {@code BaseMapperX} 从 MP 继承了它们，编译期拦不住 ——
 * 拦住的是<b>评审</b>：本 Mapper 里出现第二个 UPDATE 或任何一个 DELETE，
 * 都应当被当成缺陷退回，而不是当成「新需求」。
 *
 * <p>🔴 {@link #bindReport} 是<b>唯一</b>的例外，而它例外得有理由：
 * 它不改任何<b>证据内容</b>（{@code snapshot_text} / {@code locator}
 * / {@code attribution} / {@code formula_text} 一律不动），
 * 只把「这条溯源属于哪份报告」这个<b>归属</b>补上。
 * 归属是增量脚本 15 把 {@code report_id} 放开为可空时欠下的债，
 * 而债要还。
 *
 * <h3>🔴 本表 {@code tenant_id} 是 {@code NOT NULL DEFAULT 0}，走正常租户拦截</h3>
 * 一条溯源是某机构某份报告的证据，没有平台共享的溯源。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgProvenanceMapper extends BaseMapperX<QlzgProvenanceDO> {

    /**
     * 按来源取溯源行的<b>编号</b> —— I4 回填 CALC 类 {@code report_id} 的那条路
     *
     * <p>🔴 脚本 15 记明了两条回填路径，本方法走第一条：
     * <ul>
     * <li><b>CALC 类</b>走现有的 {@code idx_source (source_type, source_id)}，
     *     {@code source_id} 就是 {@code qlzg_calculation.id} —— 本方法；</li>
     * <li><b>PARAM 类</b>走 {@code qlzg_param_snapshot.provenance_id}
     *     → 按主键 {@code IN (...)} 查，PK 就是索引 ——
     *     🔴 <b>不走本方法</b>：一个参数会被很多次测算用到，
     *     按 {@code (source_type='PARAM', source_id=param_id)} 查
     *     会捞出别的测算的溯源行，把它们挂到这份报告上。</li>
     * </ul>
     *
     * <p>🔴 只 {@code select} {@code id} 一列：本表有 {@code snapshot_text}
     * （{@code mediumtext}）这个体积大户，而回填只需要编号。
     * 整行取回来再丢掉，在一份报告几百条溯源上是白白的传输与反序列化。
     *
     * <p>🔴 {@code sourceType} 与 {@code sourceIds} <b>必须一起给</b>：
     * {@code source_id} 是一个<b>多态外键</b>（指向哪张表由 {@code source_type} 决定），
     * 只按 {@code source_id} 查会把不同表里同号的行混在一起。
     *
     * @param sourceType  来源类型，取值为 {@code QlzgProvenanceSourceTypeEnum}
     * @param sourceIds   来源记录编号集合，空则返回空列表
     * @return 溯源编号，按 {@code id} 升序（确定性，见
     *         {@code QlzgCalculationMapper#selectListBySubjectId} 里同一条理由）
     */
    default List<Long> selectIdsBySource(String sourceType, Collection<Long> sourceIds) {
        if (sourceType == null || sourceType.isBlank() || sourceIds == null || sourceIds.isEmpty()) {
            return Collections.emptyList();
        }
        LambdaQueryWrapperX<QlzgProvenanceDO> wrapper = new LambdaQueryWrapperX<QlzgProvenanceDO>()
                .eq(QlzgProvenanceDO::getSourceType, sourceType)
                .in(QlzgProvenanceDO::getSourceId, sourceIds);
        wrapper.select(QlzgProvenanceDO::getId);
        wrapper.orderByAsc(QlzgProvenanceDO::getId);
        return selectList(wrapper).stream()
                .map(QlzgProvenanceDO::getId)
                .toList();
    }

    /**
     * 🔴 脚本 15 的<b>对价</b>：I4 建报告时把这批溯源挂到报告上
     *
     * <p>🔴 只改 {@code report_id} 一列，且<b>只改 {@code report_id IS NULL} 的行</b>。
     * 后半句是本方法的全部安全性所在：少了它，重新出稿会把已经挂在报告 A 上的
     * 溯源搬到报告 B，而报告 A 早就导出了 ——
     * 三年后翻档案，A 的依据清单少了几行，B 的多了几行，两边都对不上原文。
     *
     * <p>🔴 <b>不动任何证据列</b>，见类注释。
     * 要更正一条写错的溯源，正确做法是<b>再加一行</b>、
     * 在 {@code locator} 里写明这是对前一行的更正。
     *
     * <p>🔴 返回<b>实际改动的行数</b>，调用方<b>必须</b>与 {@code ids.size()} 比对。
     * 不相等意味着其中某些行已经被挂过（重跑成文），那是要报出来的事。
     * 静默吞掉差值的后果是：一份报告的溯源清单少了几行，而所有接口都返回 200。
     *
     * @param reportId 报告编号，<b>必填</b>
     * @param ids      溯源编号集合，空则不发 SQL（{@code IN ()} 是语法错误）
     * @return 实际更新的行数
     */
    default int bindReport(Long reportId, Collection<Long> ids) {
        if (reportId == null || ids == null || ids.isEmpty()) {
            return 0;
        }
        return update(null, new LambdaUpdateWrapper<QlzgProvenanceDO>()
                .set(QlzgProvenanceDO::getReportId, reportId)
                .in(QlzgProvenanceDO::getId, ids)
                .isNull(QlzgProvenanceDO::getReportId));
    }

    /**
     * 🔴 R31（{@code cases.selectedUntraceableCount == 0}，BLOCK）的<b>唯一</b>判定输入：
     * 这批案例里，哪些在<b>这份报告</b>上有一条追得下去的 CASE 类溯源
     *
     * <p>🔴「追得下去」= {@code origin_url} 或 {@code snapshot_file_id} 至少有一个非空，
     * 判据来自 {@code QlzgProvenanceDO#getSnapshotFileId()} 的注释。
     *
     * <p>🔴🔴 本方法<b>只读 {@code qlzg_provenance}，绝不 join {@code qlzg_case}</b> ——
     * 那一列注释点名的坑就在这里：拿 {@code qlzg_case.evidence_file_id} 当判据的话，
     * 手动录入案例<b>必填</b>佐证材料（{@code CASE_EVIDENCE_REQUIRED}），
     * 于是 R31 恒为真。而一条恒绿的 BLOCK 规则比没有规则更坏 ——
     * 它让评审以为「案例可追溯」这件事有人看着。
     *
     * <p>⚠️ 写入方<b>确实</b>把 {@code qlzg_case.evidence_file_id} 抄进
     * {@code snapshot_file_id}（{@code QlzgProvenanceServiceImpl} 的 CASE 分支），
     * 而这与上面那条并不矛盾，区别在于<b>读的是哪一张表</b>：
     * <ul>
     * <li>抄过来的那一格<b>只有写路径跑过才存在</b> —— 写路径漏了（缺陷、
     *     或这条案例是在 I6 之前终选的），本方法就查不到行，R31 照样拦；</li>
     * <li>直接 join 活表的话，<b>有没有溯源行都一样绿</b>。</li>
     * </ul>
     * 判别力全在「行在不在」上，所以本方法的第一个条件必须是 {@code source_type='CASE'}
     * 的<b>行存在</b>，第二个条件才是那一行里有没有指针。
     *
     * <p>🔴 按 {@code report_id} 收窄，<b>不是</b>按 {@code calculation_id}：
     * 一条案例会被很多次测算终选（评估师重跑比较法是常规操作），
     * 而 R31 问的是「<b>这份报告</b>里选的每一条案例追不追得下去」。
     * 少了 {@code report_id} 这个条件，报告 A 的溯源会让报告 B 的 R31 变绿 ——
     * 与 {@link #selectIdsBySource} 注释里 PARAM 那一条同一种错误。
     *
     * <p>🔴 只 {@code select} {@code source_id} 一列，理由与 {@link #selectIdsBySource} 相同。
     *
     * @param caseIds  已终选的 {@code qlzg_case.id} 集合，空则返回空集合
     * @param reportId 报告编号，<b>必填</b>（{@code null} 时返回空集合 —— 而没有报告就没有
     *                 「可追溯」这件事可言，返回空集会让 R31 的计数等于全部终选条数，
     *                 方向是<b>拦</b>，与 {@link #bindReport} 对 {@code null} 返回 0 同一口径）
     * @return 追得下去的 {@code qlzg_case.id}，去重、升序
     */
    default Set<Long> selectTraceableCaseIds(Collection<Long> caseIds, Long reportId) {
        if (caseIds == null || caseIds.isEmpty() || reportId == null) {
            return Collections.emptySet();
        }
        LambdaQueryWrapperX<QlzgProvenanceDO> wrapper = new LambdaQueryWrapperX<QlzgProvenanceDO>()
                .eq(QlzgProvenanceDO::getSourceType, QlzgProvenanceSourceTypeEnum.CASE.getType())
                .eq(QlzgProvenanceDO::getReportId, reportId)
                .in(QlzgProvenanceDO::getSourceId, caseIds);
        // 🔴 and / select / orderByAsc 三个方法<b>返回的是父类</b> {@code LambdaQueryWrapper}
        //    （MP 的 {@code Children} 类型参数绑在那一层），串在链尾就赋不回 X 类型。
        //    拆成独立语句：它们是<b>原地改</b>的，返回值本来就没人用
        wrapper.and(w -> w.isNotNull(QlzgProvenanceDO::getOriginUrl)
                .or().isNotNull(QlzgProvenanceDO::getSnapshotFileId));
        wrapper.select(QlzgProvenanceDO::getSourceId);
        return selectList(wrapper).stream()
                .map(QlzgProvenanceDO::getSourceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * 一份报告的溯源<b>清单</b> —— 溯源面板的列表视图（I6-b）
     *
     * <p>🔴 <b>刻意不 select {@code snapshot_text}</b>，见
     * {@code QlzgProvenanceDO#getSnapshotText()} 的注释：那是 {@code mediumtext}，
     * 一份报告几百条溯源、每条几百字，而列表上只显示
     * 「来源类型 / 定位符 / 署名」三列。
     * 原文只在你点开<b>某一格</b>的时候取（{@link #selectListByFieldId}，它按 {@code field_id}
     * 取整行），或者从别处拿到一个编号时用继承来的 {@code selectById} 取单行。
     *
     * <p>⚠️ 于是返回的 DO 里 {@code snapshotText} 恒为 {@code null}，
     * <b>不是</b>「这条溯源没有快照」。调用方不要拿它判空 ——
     * 判「有没有快照」只有 {@link #selectListByFieldId} 那一条路。
     * 🔴 这个歧义是本方法唯一的风险，所以两边都写了注释；
     * 要消除它得引入一个不含该列的投影类型，而本仓的读路径一律返回 DO
     * （{@code QlzgCalcSheetExporter} / {@code QlzgReportRenderModel} 都是），
     * 为一张表破例不值。
     *
     * <p>🔴🔴 <b>给 {@code QlzgProvenanceListRespVO} 加字段时，必须同时加进下面那份
     * {@code select} 清单</b> —— 忘了的话那一列在清单端点上恒为 {@code null}，
     * 而在弹层端点上有值，两个接口都返回 200、类型检查与单测全绿。
     * 本方法已经栽过一次：{@code create_time} 与 {@code creator} 都不在最初的清单里，
     * 于是清单上「本行入库时刻」那一列（VO 上还标着 {@code REQUIRED}）永远是空的，
     * 而 I6-b 要按 {@code creator} 把 MANUAL 那行的「录入人 {编号}」解析成人名，
     * 拿到的会是一片 null。守卫是 {@code QlzgProvenanceMapperTest} 里那条
     * 「投影必须覆盖 VO 的每一个字段」—— 它拿 {@code selectById} 的整行逐字段比对，
     * 所以漏一列就红，且不需要人记得去补断言。
     *
     * @param reportId 报告编号，空则返回空列表
     * @return 按 {@code id} 升序 —— 入库顺序，也就是「先测算依据、后报告字段依据」，
     *         与评估师在报告上读到它们的先后大致一致。
     *         🔴 分组是<b>调用方</b>的活：本方法不排序成「按类型聚在一起」，
     *         因为八类的字母序（AI / CALC / CASE / DEFAULT…）对读者没有任何意义
     */
    default List<QlzgProvenanceDO> selectListByReportId(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        LambdaQueryWrapperX<QlzgProvenanceDO> wrapper = new LambdaQueryWrapperX<QlzgProvenanceDO>()
                .eq(QlzgProvenanceDO::getReportId, reportId);
        wrapper.orderByAsc(QlzgProvenanceDO::getId);
        wrapper.select(QlzgProvenanceDO::getId, QlzgProvenanceDO::getReportId,
                QlzgProvenanceDO::getFieldId, QlzgProvenanceDO::getSourceType,
                QlzgProvenanceDO::getSourceId, QlzgProvenanceDO::getLocator,
                QlzgProvenanceDO::getSnapshotFileId, QlzgProvenanceDO::getSnapshotAt,
                QlzgProvenanceDO::getOriginUrl, QlzgProvenanceDO::getAttribution,
                QlzgProvenanceDO::getFormulaText, QlzgProvenanceDO::getConfidence,
                QlzgProvenanceDO::getCreateTime, QlzgProvenanceDO::getCreator);
        return selectList(wrapper);
    }

    /**
     * 🔴 一格字段的溯源 —— 溯源<b>弹层</b>（§11.8.3 / 验收 D8）的取数口
     *
     * <p>🔴 这是<b>唯一</b>会把 {@code snapshot_text} 取回来的读方法。
     * D8 的判据③写的是「MATERIAL 类要能定位到 {@code p{页}#s{段}} 并<b>显示快照本身</b>，
     * 而不是一个链接」—— 显示快照本身就要读这一列，
     * 而「一次只读一条」正是它可以读的理由。
     *
     * <p>🔴 按 {@code field_id} 而不是按 {@code id}：弹层的入口是
     * 「报告上这一个数字」，而一格可以有<b>多行</b>溯源
     * （值一改就<b>再加一行</b>而不是改那一行，见 DO 的类注释；
     * 一格的值也可以同时有两份资料佐证）。
     * 只返回一行的话，「更正行」就永远显示不出来 ——
     * 而两行都在才是诚实的档案。
     *
     * <p>🔴 但本方法只是弹层取数口的<b>一半</b>：它取的是「本格自己写的行」，
     * 而 {@code CALC} / {@code PARAM} 那几档<b>引用</b>的行 {@code field_id} 恒为 NULL，
     * 由 {@code QlzgProvenanceServiceImpl#getProvenanceListByField} 按
     * {@code qlzg_report_field.provenance_id} 补进来。
     * ⚠️ 所以<b>不要</b>把本方法直接当成弹层的取数口用 ——
     * 少了那一半的表现是「每一个由测算得来的数字，弹层都显示本格没有溯源」
     *
     * @param fieldId 报告字段编号，空则返回空列表
     * @return 整行（含 {@code snapshot_text}），按 {@code id} 升序
     */
    default List<QlzgProvenanceDO> selectListByFieldId(Long fieldId) {
        if (fieldId == null) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<QlzgProvenanceDO>()
                .eq(QlzgProvenanceDO::getFieldId, fieldId)
                .orderByAsc(QlzgProvenanceDO::getId));
    }

}
