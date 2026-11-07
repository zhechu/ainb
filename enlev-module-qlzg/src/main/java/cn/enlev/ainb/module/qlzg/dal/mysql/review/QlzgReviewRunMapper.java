package cn.enlev.ainb.module.qlzg.dal.mysql.review;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 复核运行明细 Mapper —— {@code qlzg_review_run}
 *
 * <h3>🔴 走正常租户拦截，<b>不</b>关</h3>
 *
 * <h3>🔴🔴 {@code waived} <b>刻意不进</b> {@link #selectBlockingRows} 的 WHERE</h3>
 * 索引是 {@code idx_review_severity(review_id, severity, hit)}，
 * {@code waived} 不在里面。把它拼进 WHERE 的话，MySQL 面对
 * 「一个能命中三列的索引 + 一个命不中的额外条件」通常会照常走索引再回表过滤 ——
 * 但一旦统计信息让它改判（数据量上去之后很可能），
 * 它会放弃这个索引改走全表扫，而<b>这条查询每次定稿都要跑一次</b>。
 *
 * <p>所以形状是：<b>按索引取回「BLOCK 且命中」的行，再在内存里剔掉已豁免的</b>。
 * 一次运行的行数量级是 48，其中 BLOCK 命中的通常个位数，
 * 内存过滤的成本可以忽略，而索引形状是确定的。
 * 🔴 「剔掉已豁免」那一步一律走 {@link QlzgReviewRunDO#waivedProperly()}
 * （三列同时非空），<b>不要</b>在这里另写一遍 {@code waived == 1}：
 * 两处判据不同步的话，会出现「工作台显示已豁免、闸 C 仍在拦」，
 * 而用户在两个页面上看到的是同一批数据。
 *
 * <h3>🔴 明细的呈现顺序 = {@code id} 升序 = 规则的 {@code sort} 顺序</h3>
 * 引擎按 {@code idx_enabled_sort} 取规则、按序求值、按序批量插入，
 * 所以 {@code id} 升序天然就是规则顺序，不需要在明细表里再存一列 {@code sort}。
 * 🔴 这个「天然」依赖<b>批量插入是一条 SQL 多值 INSERT</b>
 * （{@code BaseMapperX#insertBatch} 的形状）；
 * 若哪天改成并发逐条插入，{@code id} 顺序就不再等于规则顺序，
 * 而现象只是「清单顺序看起来乱」，没有人会去查这里。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReviewRunMapper extends BaseMapperX<QlzgReviewRunDO> {

    /**
     * 一次运行的全部明细（含未命中的行），按 {@code id} 升序
     *
     * <p>🔴 复核工作台的主查询。<b>不</b>过滤 {@code hit}：
     * 「48 条都判过、其中 3 条命中」与「只看到 3 条」是两种完全不同的信任度 ——
     * 前者证明规则集跑全了，后者让人怀疑剩下 45 条是不是没跑
     */
    default List<QlzgReviewRunDO> selectListByReviewId(Long reviewId) {
        LambdaQueryWrapperX<QlzgReviewRunDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(QlzgReviewRunDO::getReviewId, reviewId)
                .orderByAsc(QlzgReviewRunDO::getId);
        return selectList(wrapper);
    }

    /**
     * 一次运行里「BLOCK 且命中」的行 —— 闸 C 的判据来源
     *
     * <p>🔴 返回的是<b>行</b>不是<b>条数</b>：调用方要用
     * {@link QlzgReviewRunDO#blocksFinalizeNow()} 剔掉已豁免的，
     * 还要在 {@code GATE_C_BLOCKED} 之外给出「哪几条」（工作台要点开看 {@code hit_detail}）。
     * 返回 {@code COUNT(*)} 的话这两件事都做不了，而再加一个查询就要多走一次索引。
     *
     * <p>🔴 它同时是<b>豁免结转</b>的读法（传上一次运行的 {@code reviewId}）：
     * 闸 C 在定稿那一刻<b>重新跑一次</b>规则（§11.9.2.4 的 {@code ruleEngine.commit}），
     * 产出的是一批<b>新</b>明细行，而技术负责人是对<b>上一次</b>（预览那次）的行点的豁免。
     * 不结转的话每跑一次就要重新豁免一遍，而「豁免」要写理由、要担责，
     * 让人重复做等于逼人复制粘贴 —— 复制粘贴的理由不是理由。
     * 结转判据是 {@code rule_code} <b>加上</b>「{@code hit_detail} 逐字相等」：
     * 事实变了（面积从 120 改成 135）就必须重新豁免，
     * 那次豁免是对着<b>另一批数字</b>做出的判断。
     * {@code json} 列在 MySQL 8 里按键长与字节序归一存储，
     * 所以两份内容相同的明细取回来的文本逐字相等，可以直接比。
     * ⚠️ 比不相等时的行为是「不结转」，那是<b>安全</b>的方向：
     * 最坏结果是多要求技术负责人点一次，而不是放过一条该拦的 BLOCK。
     */
    default List<QlzgReviewRunDO> selectBlockingRows(Long reviewId) {
        LambdaQueryWrapperX<QlzgReviewRunDO> wrapper = new LambdaQueryWrapperX<>();
        // 🔴 三个条件的顺序与 idx_review_severity 的列序一致
        wrapper.eq(QlzgReviewRunDO::getReviewId, reviewId)
                .eq(QlzgReviewRunDO::getSeverity, QlzgRuleSeverityEnum.BLOCK.getSeverity())
                .eq(QlzgReviewRunDO::getHit, QlzgReviewRunDO.FLAG_TRUE);
        return selectList(wrapper);
    }

    /**
     * 豁免一条命中 —— 🔴 三列<b>一起</b>写，且带 CAS
     *
     * <p>🔴 三列必须在<b>同一条 UPDATE</b> 里写：分成三条语句的话，
     * 中间任何一次失败都会留下「{@code waived = 1} 但理由是空的」这一行，
     * 而它按 {@link QlzgReviewRunDO#waivedProperly()} 判<b>不算</b>豁免 ——
     * 界面上显示成「已豁免」（因为 {@code waived = 1}），闸 C 却仍在拦，
     * 用户看到的是一个自己解释不了的矛盾。
     *
     * <p>🔴 {@code WHERE waived <> 1} 是 CAS：已经豁免过的行<b>不许</b>被覆盖。
     * 返回 0 时 Service 要报「这条已经被豁免过了，如需改理由请先撤销」——
     * 允许覆盖会丢掉第一次的理由原文，而理由原文是 30 年后唯一能回答
     * 「当时为什么放行」的东西。
     *
     * @return 实际改动行数，0 = 已被豁免过（或行不存在）
     */
    default int markWaived(Long id, Long waivedBy, String waiveReason) {
        LambdaUpdateWrapper<QlzgReviewRunDO> wrapper = new LambdaUpdateWrapper<>();
        wrapper.set(QlzgReviewRunDO::getWaived, QlzgReviewRunDO.FLAG_TRUE)
                .set(QlzgReviewRunDO::getWaivedBy, waivedBy)
                .set(QlzgReviewRunDO::getWaiveReason, waiveReason)
                .eq(QlzgReviewRunDO::getId, id)
                .ne(QlzgReviewRunDO::getWaived, QlzgReviewRunDO.FLAG_TRUE);
        return update(null, wrapper);
    }

    /**
     * 撤销一次豁免 —— 🔴 只把 {@code waived} 置回 0，{@code waived_by} / {@code waive_reason} <b>保留</b>
     *
     * <p>🔴 保留那两列是刻意的：撤销之后这一行按
     * {@link QlzgReviewRunDO#waivedProperly()} 判<b>不算</b>豁免（因为 {@code waived = 0}），
     * 于是它重新计进闸 C；而「谁曾经豁免过、写的是什么理由」这个事实<b>不消失</b>。
     * 清空那两列等于销毁一段留痕，而撤销豁免恰恰是最该留下痕迹的动作之一
     * （「他先放行、后又收回」与「他从来没放行」是两件不同的事）。
     *
     * <p>🔴 {@code WHERE waived = 1} 同样是 CAS：返回 0 说明它本来就没被豁免
     *
     * @return 实际改动行数
     */
    default int revokeWaived(Long id) {
        LambdaUpdateWrapper<QlzgReviewRunDO> wrapper = new LambdaUpdateWrapper<>();
        wrapper.set(QlzgReviewRunDO::getWaived, 0)
                .eq(QlzgReviewRunDO::getId, id)
                .eq(QlzgReviewRunDO::getWaived, QlzgReviewRunDO.FLAG_TRUE);
        return update(null, wrapper);
    }

}
