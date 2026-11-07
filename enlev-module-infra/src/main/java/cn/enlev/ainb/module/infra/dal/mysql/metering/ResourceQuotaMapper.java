package cn.enlev.ainb.module.infra.dal.mysql.metering;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 资源配额 Mapper
 *
 * <h3>🔴 流量维度的写操作全部是 {@code SET quota_used = quota_used + ?}，不是「读出来加完写回去」</h3>
 * 配额是并发累加器：两个请求同时读到 100、各自加 10、都写回 110，账上就少了 10。
 * 数据库侧的 {@code col = col + ?} 在行锁下是原子的，这是唯一正确的写法。
 * 也因此 {@link #consumeById} 不接受一个「新的绝对值」参数 —— 那个签名本身就在诱导先读后写。
 *
 * <h3>🔴 存量维度恰好相反，必须是 {@code SET quota_used = ?}（{@link #setStockUsageById}）</h3>
 * 「一律用增量」在这里是<b>错的</b>，理由写在那个方法的注释里。一句话版本：
 * 增量形式里的 {@code (目标 - 旧值)} 那个「旧值」来自 UPDATE 之前的一次 SELECT，
 * 并发下必然过期，于是两次采样各加一遍、结果翻倍；而直接设绝对值是幂等的。
 * <b>增量治的是「读—改—写」，不是「值本身就该是绝对的」。</b>把两者混为一谈，
 * 就会在存量维度上得到一个比现实大的用量，而闸门是拿它放行的。
 *
 * <h3>为什么 {@link #consumeByIdIfWithinLimit} 要单独存在</h3>
 * {@code action_on_exceed = BLOCK} 的语义是「超额就拒收」，而拒收必须发生在
 * <b>累加之前</b>：先加再判，就已经把不该记的用量记进去了，回滚它又是一次写。
 * 把「加」和「判」压进同一条带条件的 UPDATE，判断和写入就是同一个原子动作。
 *
 * @author 走进新时代
 */
@Mapper
public interface ResourceQuotaMapper extends BaseMapperX<ResourceQuotaDO> {

    /**
     * 按四列唯一键取当期配额行
     *
     * <p>{@code uk_tenant_resource_period(tenant_id, resource_type, period_type, period_key)}。
     * 🔴 这四列就是修掉 B8 的地方：{@code agent_quota} 的唯一键是
     * {@code (tenant_id, user_id, deleted)}，一个用户一种资源只有一行，月底清零，
     * 于是「上个月超了多少」永远问不出来。
     *
     * <p>⚠️ {@code tenantId} 对插件来说是冗余的（{@link ResourceQuotaDO} 继承
     * {@code TenantBaseDO}，插件本来就会拼），保留它是为了在方法签名上就说清
     * 「这条查询是按租户的」，而不是让调用方去推断。
     */
    default ResourceQuotaDO selectByUniqueKey(Long tenantId, String resourceType,
                                              String periodType, String periodKey) {
        return selectOne(new LambdaQueryWrapperX<ResourceQuotaDO>()
                .eq(ResourceQuotaDO::getTenantId, tenantId)
                .eq(ResourceQuotaDO::getResourceType, resourceType)
                .eq(ResourceQuotaDO::getPeriodType, periodType)
                .eq(ResourceQuotaDO::getPeriodKey, periodKey));
    }

    /**
     * 取某租户某资源的「开期模板」行
     *
     * <p>🔴 方案 §10.8 说 {@code action_on_exceed} 与 {@code price_per_unit} 是
     * 「开期时从租户配额模板复制到当期行」的快照，但 §10.3 那张 48 表清单里<b>没有模板表</b>。
     * 这里用 {@code period_type = TOTAL, period_key = 'TOTAL'} 那一行充当模板：
     * 它本来就是「一个租户 × 一种资源」的长期行，语义正好是「这类资源的默认配置」，
     * 于是既不用新建一张表、也不用把配置塞进 yaml
     * （配额是按租户 × 资源 × 周期变的，yaml 表达不了这个维度）。
     *
     * <p>🔴 是<b>复制</b>不是<b>引用</b>：当期行开出来之后与模板脱钩。
     * 否则改一次模板，历史账单的单价和超额动作就跟着变了，
     * 「上个月按什么价算的」这个问题会失去答案 —— 与 {@code price_snapshot} 同理。
     *
     * @return 模板行。为 {@code null} 表示这个租户这种资源<b>没有设配额</b>，
     *         调用方必须按「不限量」处理，而不是按 0 配额处理 —— 二者的表现是
     *         「什么都不拦」与「什么都拦」，猜错方向就是把整个平台停掉
     */
    default ResourceQuotaDO selectTemplate(Long tenantId, String resourceType) {
        return selectByUniqueKey(tenantId, resourceType,
                QuotaPeriodTypeEnum.TOTAL.getPeriodType(), QuotaPeriodTypeEnum.TOTAL_KEY);
    }

    /**
     * 取某租户某资源在某个周期里的全部配额行
     *
     * <p>给配额管理页用（I6）。不分页：资源类型只有 7 种，一次只看一个周期，上限就是 7 行。
     */
    default List<ResourceQuotaDO> selectListByPeriod(String periodType, String periodKey) {
        return selectList(new LambdaQueryWrapperX<ResourceQuotaDO>()
                .eq(ResourceQuotaDO::getPeriodType, periodType)
                .eq(ResourceQuotaDO::getPeriodKey, periodKey)
                .orderByAsc(ResourceQuotaDO::getResourceType));
    }

    /**
     * 原子累加已用量
     *
     * <p>🔴 手写 SQL，所以 {@code deleted = 0} 必须自己写：逻辑删除只对 MP 生成的语句生效。
     * 租户条件不用写，插件会拼（本 DO 继承 {@code TenantBaseDO}）。
     *
     * @return 受影响行数。0 通常意味着行已被软删或租户不匹配，调用方应当报错而不是静默放过
     */
    @Update("UPDATE infra_resource_quota SET quota_used = quota_used + #{delta} "
            + "WHERE id = #{id} AND deleted = 0")
    int consumeById(@Param("id") Long id, @Param("delta") BigDecimal delta);

    /**
     * 把<b>存量</b>维度的已用量设成一个绝对值
     *
     * <p>🔴 本 Mapper 里唯一一条 {@code SET quota_used = ?}（不带 {@code +}）的语句，刻意的。
     * 存量维度（{@code STORAGE_GB} / {@code FILE_COUNT}）的语义是「现在的绝对量就是 X」，
     * 不是「又多了 Y」，所以要用绝对值的写法。
     *
     * <p>翻译成增量 {@code += (X - 读到的旧值)} 看着等价，实际不是：那个「旧值」来自
     * UPDATE 之前的一次 SELECT，并发下必然过期 —— 两个采样都读到 10、目标都是 17，
     * 各加 7，结果 <b>24</b>。而 {@code SET quota_used = 17} 是<b>幂等</b>的：
     * 两个都写 17，谁先谁后都是 17。
     * 用量偏大的后果不是「多收一点钱」，是<b>闸门按一个比现实大的数提前拦人</b>，
     * 而 {@code BLOCK} 那种配置下就是停服。
     *
     * <p>⚠️「会不会盖掉别人刚累加的量」——不会，而这正是本条语句安全的<b>全部前提</b>：
     * {@code ResourceQuotaServiceImpl#checkAndConsume} 在入口就 {@code Assert} 掉了存量维度，
     * 所以存量资源的 {@code quota_used} 只有这一个写入口。
     * 🔴 谁要是放开了那个 Assert，这条语句必须重新设计。
     *
     * <p>⚠️ 调用方<b>不要</b>先比一下「值没变就不发 UPDATE」：那个比较同样基于过期的旧值，
     * 判错的方向是「该写的没写」，配额会停在一个比现实小的数上、闸门跟着放行超额的部分。
     * 一行主键 UPDATE、每天每租户一次，省它没有意义。
     *
     * @return 受影响行数。0 意味着行已被软删或租户不匹配，调用方应当报错而不是静默放过
     */
    @Update("UPDATE infra_resource_quota SET quota_used = #{value} "
            + "WHERE id = #{id} AND deleted = 0")
    int setStockUsageById(@Param("id") Long id, @Param("value") BigDecimal value);

    /**
     * 「加得下才加」的原子累加，给 {@code BLOCK} 用
     *
     * <p>条件里的 {@code quota_limit > 0} 不是多余的：{@code quota_limit = 0} 在本表的意思是
     * 「不限量」（见 {@link ResourceQuotaDO#exceeded()} 对 {@code signum() <= 0} 的处理），
     * 不挡一下的话 {@code 0 + delta <= 0} 恒为假，一个不限量的资源会变成什么都拒收。
     * 🔴 调用方仍然要先自己判 {@code quotaLimit > 0} 再决定走哪条，这里只是兜底。
     *
     * @return 0 = 加不下（超额）。调用方<b>必须</b>据此拒绝业务动作，
     *         而不是退化成 {@link #consumeById} 硬记一笔 —— 那等于配额形同虚设
     */
    @Update("UPDATE infra_resource_quota SET quota_used = quota_used + #{delta} "
            + "WHERE id = #{id} AND deleted = 0 "
            + "AND quota_limit > 0 AND quota_used + #{delta} <= quota_limit")
    int consumeByIdIfWithinLimit(@Param("id") Long id, @Param("delta") BigDecimal delta);

    /**
     * 记下本周期已经告警过
     *
     * <p>{@code notified_at} 的唯一用途是<b>去重</b>：告警阈值一旦跨过，之后每一次调用都满足
     * {@code warnReached()}，不记这一列就是每次上传都发一遍通知 —— 而通知轰炸的结局
     * 是运维把告警关掉，于是真正超额那次也没人看见。
     *
     * <p>单独一个方法而不是走 {@code updateById}：{@code updateById} 会把实体上所有非空字段
     * 一起 SET，在并发下可能把别的线程刚累加的 {@code quota_used} 覆盖成旧值。
     * 这一条只碰一列。
     */
    @Update("UPDATE infra_resource_quota SET notified_at = #{notifiedAt} "
            + "WHERE id = #{id} AND deleted = 0 AND notified_at IS NULL")
    int markNotified(@Param("id") Long id, @Param("notifiedAt") LocalDateTime notifiedAt);

    /**
     * 只改「配置」那几列，<b>一个字都不碰</b> {@code quota_used} 与 {@code notified_at}
     *
     * <h3>🔴 为什么不用 {@code updateById}</h3>
     * 两个理由，第二个是本条语句存在的<b>全部原因</b>：
     * <ol>
     *   <li>{@code updateById} 只 SET 实体上非空的字段，于是「把单价改回<b>未定价</b>」
     *       （{@code price_per_unit = NULL}）根本写不进去 —— 而 {@code null} 与 {@code 0}
     *       在账单上是两件事（未定价 = 金额留空，0 = 明确免费 ¥0.00），
     *       改不回 null 就等于这一项一旦定过价就永远删不掉；</li>
     *   <li>{@code updateById} 会把实体上<b>所有</b>非空字段一起 SET，而实体是
     *       UPDATE 之前一次 SELECT 读出来的。那中间只要有一次上传，
     *       {@code checkAndConsume} 就已经把 {@code quota_used} 累加上去了，
     *       我们这一写会把它<b>盖回旧值</b> —— 表现是「运维改了一次单价，
     *       这个月的用量凭空少了一截」，而配额闸是拿那个数放行的。
     *       这与 {@link #markNotified} 单独存在的理由是同一个。</li>
     * </ol>
     *
     * <p>⚠️ {@code updater} 与 {@code update_time} 必须显式写：手写 SQL 不走
     * {@code DefaultDBFieldHandler} 的自动填充。「谁把单价从 0.5 改成 0.8」正是
     * 客户对账有异议时第一个要回答的问题，而这一列是库里唯一的答案
     * （{@code infra_api_access_log} 也记，但那是日志，会按保留期清掉）。
     *
     * @return 受影响行数。0 意味着行已被软删或租户不匹配（插件会拼 {@code tenant_id = ?}），
     *         调用方应当报错而不是静默放过
     */
    @Update("UPDATE infra_resource_quota SET unit = #{q.unit}, quota_limit = #{q.quotaLimit}, "
            + "warn_ratio = #{q.warnRatio}, price_per_unit = #{q.pricePerUnit}, "
            + "action_on_exceed = #{q.actionOnExceed}, status = #{q.status}, "
            + "updater = #{q.updater}, update_time = #{q.updateTime} "
            + "WHERE id = #{q.id} AND deleted = 0")
    int updateConfigById(@Param("q") ResourceQuotaDO quota);

}
