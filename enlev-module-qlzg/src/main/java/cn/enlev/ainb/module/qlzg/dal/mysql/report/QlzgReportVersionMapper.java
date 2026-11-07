package cn.enlev.ainb.module.qlzg.dal.mysql.report;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportVersionDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collections;
import java.util.List;

/**
 * 报告版本 Mapper
 *
 * <h3>🔴🔴 本 Mapper <b>一个写方法都没有</b>，写走 {@code BaseMapperX#insert}，这是刻意的</h3>
 * 定稿之后不改原件，需要改就<b>新建一行</b>（§9.4 纪律 1）。
 * 与 {@code QlzgProvenanceMapper} 是同一条纪律：
 * 这里<b>不封装</b> {@code updateById} / {@code deleteById} 的任何业务变体，
 * {@code BaseMapperX} 从 MP 继承了它们，编译期拦不住 ——
 * 拦住的是<b>评审</b>：本 Mapper 里出现任何一个 UPDATE 或 DELETE，
 * 都应当被当成缺陷退回，而不是当成「新需求」。
 *
 * <p>🔴 连 {@link #selectMaxVersionNo} 之外的「取号」辅助都不加：
 * 版本号由 Service 在一个事务里「读最大值 + 1 + 插入」，
 * 唯一键 {@code uk_report_version(report_id, version_no)} 兜底并发。
 * 🔴 <b>不</b>用 {@code SELECT ... FOR UPDATE} 也不做「乐观重试」：
 * 同一份报告被两个人同时定稿是<b>业务上不该发生</b>的事
 * （定稿入口是 {@code QlzgReportMapper#markFinalized}，
 * 它的 {@code WHERE status='DRAFT'} 已经保证只有一个人能成功），
 * 所以这里让唯一键<b>硬失败</b>比自动重试更诚实 ——
 * 重试会把「两个人同时点了定稿」这件事藏起来，
 * 而它可能意味着两个人在同一份报告上各改了一半。
 *
 * <h3>🔴 {@link #selectListByReportId} 刻意<b>不</b>返回 {@code snapshot_json}</h3>
 * 那一列是 {@code longtext}，一份报告的快照几十 KB。
 * 版本列表页要的是「第几版、什么时候、改了什么、文件是哪个」，
 * 把十几版快照一起捞回来是白白的传输与反序列化。
 * 🔴 要看快照内容用 {@link #selectById}（MP 的方法，取整行）。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReportVersionMapper extends BaseMapperX<QlzgReportVersionDO> {

    /**
     * 一份报告的全部版本，按 {@code version_no} <b>降序</b>（最新在前）
     *
     * <p>🔴 不含 {@code snapshot_json}，见类注释。
     *
     * <p>🔴 投影里<b>必须</b>带上 {@code creator}：显式 {@code select} 是白名单，
     * 漏掉的列不报错、只是恒为 {@code null}，而 {@code QlzgReportController#fillFinalizers}
     * 正是拿它去换「这一版是谁定的」那个人名 —— 少了这一列，
     * 版本清单上的定稿人<b>永远是空的</b>，全程 HTTP 200 无异常，
     * 而《资产评估法》第二十六条要的正是责任落到人。
     * 加投影列时顺手对照一遍 {@code QlzgReportVersionRespVO} 有哪几列。
     *
     * <p>🔴 {@code idx_report_create_time (report_id, create_time)} 是
     * 「定稿后补料」判定用的（拿本表某一版的 {@code create_time}
     * 与 {@code qlzg_report.finalized_at} 比对），
     * 而本方法按 {@code version_no} 排 —— 两者<b>刻意不是同一个键</b>：
     * {@code version_no} 是业务号（第几版），{@code create_time} 是物理时刻。
     * 🔴 正常情况下它们同向，而<b>不同向就是缺陷</b>：
     * 出现「第 3 版的 create_time 早于第 2 版」意味着版本号被重排过，
     * 而重排会让「定稿后补料」的判定基准整个错位（R28 会漏掉一批补料）。
     * 所以两个键都留着，对账时各查一次。
     */
    default List<QlzgReportVersionDO> selectListByReportId(Long reportId) {
        if (reportId == null) {
            return Collections.emptyList();
        }
        LambdaQueryWrapperX<QlzgReportVersionDO> wrapper = new LambdaQueryWrapperX<QlzgReportVersionDO>()
                .eq(QlzgReportVersionDO::getReportId, reportId)
                .orderByDesc(QlzgReportVersionDO::getVersionNo);
        wrapper.select(QlzgReportVersionDO::getId,
                QlzgReportVersionDO::getReportId,
                QlzgReportVersionDO::getVersionNo,
                QlzgReportVersionDO::getWordFileId,
                QlzgReportVersionDO::getExcelFileId,
                QlzgReportVersionDO::getPdfFileId,
                QlzgReportVersionDO::getDiffFromPrev,
                QlzgReportVersionDO::getChangeSummary,
                QlzgReportVersionDO::getChainHashAtVersion,
                QlzgReportVersionDO::getCreator,
                QlzgReportVersionDO::getCreateTime);
        return selectList(wrapper);
    }

    /**
     * 取某一版（整行，含 {@code snapshot_json}）—— 30 年后复现走的就是这一条
     *
     * <p>🔴 走 {@code uk_report_version(report_id, version_no)}，最多命中一行。
     *
     * @return 不存在时返回 {@code null}，调用方落 {@code REPORT_VERSION_NOT_EXISTS}
     *         （🔴 不是 {@code REPORT_NOT_EXISTS}——报告在、而第 N 版不在，说的是
     *         「这份档案缺了一版」，与「你给的编号不对」是两件事，
     *         报成后者会把排查方向整个带到编号上去；
     *         🔴 更不是 {@code TEMPLATE_VERSION_NOT_EXISTS}，那是模板侧的）
     */
    default QlzgReportVersionDO selectByReportIdAndVersionNo(Long reportId, Integer versionNo) {
        if (reportId == null || versionNo == null) {
            return null;
        }
        return selectOne(QlzgReportVersionDO::getReportId, reportId,
                QlzgReportVersionDO::getVersionNo, versionNo);
    }

    /**
     * 当前最大版本号，没有版本时返回 {@code 0}
     *
     * <p>🔴 返回 {@code 0} 而不是 {@code null}：调用方一律写
     * {@code maxVersionNo + 1}，一个 {@code null} 会让那一句 NPE，
     * 而 NPE 出现在「第一次定稿」这条最常走的路上，
     * 报错信息里不会有一个字提到「这份报告还没有版本」。
     *
     * <p>🔴 与 {@link #selectListByReportId} 的第一行<b>不是</b>同一个查询：
     * 那个取整行（十列），这个只要一个数。
     * 一份报告十几版时差别不大，而 {@code idx_report_create_time}
     * 让本方法可以在<b>不</b>回表的情况下算出来。
     */
    default Integer selectMaxVersionNo(Long reportId) {
        if (reportId == null) {
            return 0;
        }
        LambdaQueryWrapperX<QlzgReportVersionDO> wrapper = new LambdaQueryWrapperX<QlzgReportVersionDO>()
                .eq(QlzgReportVersionDO::getReportId, reportId)
                .orderByDesc(QlzgReportVersionDO::getVersionNo)
                .last("LIMIT 1");
        wrapper.select(QlzgReportVersionDO::getVersionNo);
        QlzgReportVersionDO row = selectOne(wrapper);
        return row == null || row.getVersionNo() == null ? 0 : row.getVersionNo();
    }

    /**
     * 最新一版的<b>编号</b>，供 {@code qlzg_report.current_version_id} 对账用
     *
     * <p>🔴 返回 {@code id} 而不是整行：调用方手里通常已经有那一行了
     * （刚 insert 完），它要的是「库里现在最新的是哪一行」这个<b>独立</b>事实，
     * 用来验证 {@code qlzg_report.current_version_id} 指对了没有。
     * 🔴 那个对账<b>必须</b>做：{@code current_version_id} 与
     * 「{@code version_no} 最大的那一行」指的不是同一行时，
     * 报告详情页显示的是旧版而导出的是新版（或反过来），
     * 而两处都不报错。
     */
    default Long selectLatestIdByReportId(Long reportId) {
        if (reportId == null) {
            return null;
        }
        LambdaQueryWrapperX<QlzgReportVersionDO> wrapper = new LambdaQueryWrapperX<QlzgReportVersionDO>()
                .eq(QlzgReportVersionDO::getReportId, reportId)
                .orderByDesc(QlzgReportVersionDO::getVersionNo)
                .last("LIMIT 1");
        wrapper.select(QlzgReportVersionDO::getId);
        QlzgReportVersionDO row = selectOne(wrapper);
        return row == null ? null : row.getId();
    }

}
