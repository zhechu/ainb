package cn.enlev.ainb.module.qlzg.dal.mysql.review;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 复核运行头 Mapper —— {@code qlzg_review}
 *
 * <h3>🔴 走正常租户拦截，<b>不</b>关</h3>
 * 一次复核运行是某机构某份报告的执业事实，没有平台共享行
 * （平台共享的是<b>规则</b>，那张表的读法见 {@code QlzgReviewRuleMapper}）。
 *
 * <h3>🔴🔴 本 Mapper <b>没有</b>任何改 {@code passed} 的方法，这是刻意的</h3>
 * {@code passed} 记的是「<b>那一次运行</b>机器怎么判的」，它在 insert 那一刻就定死了。
 * 后来技术负责人豁免了某条 BLOCK，历史那一行的 {@code passed} 仍然是 {@code 0} ——
 * 那<b>是</b>事实：跑的时候确实有 BLOCK 未清零。
 *
 * <p>🔴 于是「这份报告现在还能不能定稿」<b>不看</b> {@code passed}，
 * 看 {@code QlzgReviewRunMapper#selectBlockingRows} 现算出来的未清零条数。
 * 两者的分工必须钉住：
 * <ul>
 * <li>{@code passed} = <b>历史事实</b>，归档 30 年、算通过率用它；</li>
 * <li>{@code blockCountUnwaived} = <b>当前状态</b>，闸 C 用它。</li>
 * </ul>
 * 加一个 {@code updatePassed(id, passed)} 的后果是：豁免一条 BLOCK 之后有人「顺手把
 * {@code passed} 改成 1」，于是档案里那一行变成「跑了且全过」，
 * 而实际上有 12 条 BLOCK 是被人放行的 —— 那正是 §11.9.2.4 说的<b>造假</b>。
 *
 * <h3>🔴 「最新一次运行」必须带 {@code id} 作次序兜底</h3>
 * {@code create_time} 的精度是秒（DDL 里是 {@code datetime} 不是 {@code datetime(3)}），
 * 而一次定稿可能触发两次运行（预览一次、提交一次），两者落在同一秒内。
 * 只按 {@code create_time DESC} 排的话，「最新」是哪一行由存储顺序决定 ——
 * 表现是报告页的黄条偶尔显示上一次的 BLOCK 数，刷新一下又对了，
 * 而这类「时好时坏」的问题在现场几乎不可能复现。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReviewMapper extends BaseMapperX<QlzgReviewDO> {

    /**
     * 这份报告<b>最新</b>的一次复核运行（可空 = 从没跑过）
     *
     * <p>🔴 它是报告页黄条 / 灰条的数据来源，也是 {@code gate_c_bypassed_run_id}
     * 指向的那一行
     */
    default QlzgReviewDO selectLatestByReportId(Long reportId) {
        LambdaQueryWrapperX<QlzgReviewDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgReviewDO::getReportId, reportId)
                .orderByDesc(QlzgReviewDO::getCreateTime)
                .orderByDesc(QlzgReviewDO::getId);
        List<QlzgReviewDO> list = selectList(wrapper);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 这份报告的全部复核运行，新的在前
     *
     * <p>⚠️ 一份报告会有多次运行（每次预览一次、定稿一次、退回修订后再来），
     * 全都留着 —— 「第 3 版判过、第 4 版没判」是版本 diff 红标要显示的事实
     */
    default List<QlzgReviewDO> selectListByReportId(Long reportId) {
        LambdaQueryWrapperX<QlzgReviewDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgReviewDO::getReportId, reportId)
                .orderByDesc(QlzgReviewDO::getCreateTime)
                .orderByDesc(QlzgReviewDO::getId);
        return selectList(wrapper);
    }

}
