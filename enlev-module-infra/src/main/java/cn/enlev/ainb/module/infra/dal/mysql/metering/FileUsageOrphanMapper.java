package cn.enlev.ainb.module.infra.dal.mysql.metering;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageOrphanDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 孤儿访问日志 Mapper —— {@code infra_file_usage_orphan}
 *
 * <h3>🔴 这张表记的是「有人在用不是我们签发的 URL 访问桶」，是安全告警，不是账单</h3>
 * §1.9 第三步之二 ④ 的原话是「关联不上的日志行（presign_id 为空或对不上）单独落
 * {@code infra_file_usage_orphan}，<b>这是一条安全告警</b>」。
 * 它同时是 §11.14.1 那条不等式的第三项：
 * {@code OSS 下行 GB ≈ SUM(actual_bytes WHERE RECONCILED) + SUM(bytes WHERE INTENT) ± 孤儿}，
 * 三个数对不上时先看这里，再怀疑我们自己（§11.14.1 原话：不要先怀疑客户）。
 *
 * <h3>⚠️ 同样是只追加，但这里的「不许删」理由与计量流水不同</h3>
 * 计量流水不许删是因为删了就<b>无法与「本来就没这笔」区分</b>；
 * 孤儿行不许删是因为<b>入侵痕迹不能由被入侵的那一方自己抹掉</b>。
 * 处置一条告警的正确动作是「查清楚 + 在对账页上标记已处置」，而不是把行删掉——
 * 所以本类同样不提供任何 delete / update 方法，{@code BaseMapperX} 继承来的那些
 * 由 {@code MeteringAppendOnlyGuardTest} 的引用白名单挡着。
 *
 * @author 走进新时代
 */
@Mapper
public interface FileUsageOrphanMapper extends BaseMapperX<FileUsageOrphanDO> {

    /**
     * 取某一天已落库的孤儿行 —— 同时用来<b>去重</b>与<b>设上界</b>
     *
     * <p>🔴 为什么要有这两件事：对账 Job 对<b>意图行</b>是幂等的
     * （{@code FileUsageLogMapper#reconcileActualBytes} 的 WHERE 带 {@code meter_kind='INTENT'}，
     * 重跑一条都改不动），但对孤儿行不是 —— 重跑一次就多插一批，
     * 而多出来的行长得与真告警一模一样，一张全是重复行的告警表下一个人会直接不看。
     *
     * <p>自然键是 {@code (log_day, reason, presign_id, object_key)}：同一天的同一份日志，
     * 同一个对象上的同一种关联失败只落一行。
     * 🔴 刻意<b>不</b>把 {@code raw_line} 或 {@code bytes} 纳入键 —— 日志导出重跑时
     * 行内文本可能带上不同的时间戳精度，拿它当键等于没去重。
     * ⚠️ 代价是「同一个对象一天被打了 1 万次」在表里只有一行，
     * <b>次数</b>体现在对账摘要与那条 WARN 上，不体现在行数上。
     *
     * @param day   对账日
     * @param limit 最多取多少行。🔴 必须给上界：桶被公开读的情况下这张表可以一天几十万行，
     *              全捞进内存是为了去重而把 Job 搞挂 —— 而它本来只是在做一次凌晨的补跑。
     *              取满 {@code limit} 说明当天已经到顶，调用方据此停止插入并 WARN，不静默截断
     */
    default List<FileUsageOrphanDO> selectListByDay(LocalDate day, int limit) {
        LambdaQueryWrapperX<FileUsageOrphanDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(FileUsageOrphanDO::getLogDay, day);
        // ⚠️ 这里拼的是 int，不是外部字符串；MP 的 last() 只做原样追加，没有别的口子
        wrapper.last("LIMIT " + limit);
        return selectList(wrapper);
    }

    /**
     * 数一个账期里有多少条孤儿 —— 给对账页那条安全提示用
     *
     * <p>🔴 租户条件必须<b>手写</b>，而且必须带上 {@code tenant_id IS NULL} 那一支：
     * 本表的 DO 标了 {@code @TenantIgnore}，拦截器不会替我们拼 {@code tenant_id}
     * （理由见 {@link FileUsageOrphanDO} 的类注释：这张表的多数行<b>归不到任何租户</b>）。
     * 漏掉 {@code IS NULL} 的表现是：机构最该看见的那一类
     * ——「有人拿着一个不需要我们签发就能访问的 URL 在读桶」——在页面上恒为 0，
     * 而 0 与「查过了、没有」长得一模一样。
     *
     * <p>⚠️ 这一项<b>不进账单金额</b>，也不进任何一个用量口径。
     * 它是 §11.14.1 那条不等式的第三项（{@code ± 孤儿}），
     * 作用是解释「我们的数与客户 OSS 账单的差额可能在这儿」，
     * 以及作为一条安全告警。把它折算成钱等于对一次可能是入侵的访问收费。
     *
     * @param from 起始日（含）
     * @param to   结束日（不含）。🔴 按 {@code log_day} 这个<b>自然日</b>列过滤，
     *             不是 {@code create_time} —— 补跑上个月的对账时，行的写入时间是今天，
     *             而它说的是上个月某一天的事
     */
    @Select("SELECT COUNT(*) FROM infra_file_usage_orphan "
            + "WHERE log_day >= #{from} AND log_day < #{to} "
            + "AND (tenant_id = #{tenantId} OR tenant_id IS NULL)")
    long selectCountInPeriod(@Param("from") LocalDate from, @Param("to") LocalDate to,
                             @Param("tenantId") Long tenantId);

}
