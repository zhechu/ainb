package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.module.infra.controller.admin.metering.vo.ResourceQuotaSaveReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 资源配额 Service —— 「闸」，不是账单
 *
 * <h3>🔴 先把定位说清楚，否则后面全错</h3>
 * 账单读的是 {@code infra_file_usage_log} 的原始字节数（一分不差）与
 * {@code infra_storage_snapshot.total_gb_month}（GB·月）。
 * 本表 {@code quota_used} 是 4 位小数的近似累计，只服务「有没有超额」这一个判断，
 * <b>绝不能拿它出账</b> —— 拿它算钱会与客户的对象存储账单对不上，
 * 而那份账单是客户唯一信的东西。详见 {@link ResourceTypeEnum} 的类注释。
 *
 * <h3>🔴 闸门必须在动作发生<b>之前</b>调，不是在之后</h3>
 * 方案 §11.14.3(三)：THROTTLE / BLOCK 是在「派发下一个分片之前」判的，不在传输途中判。
 * 一句话概括：<b>钱可以拒收，产物不能做坏</b>。
 *
 * <p>所以 {@link #checkAndConsume} <b>不能</b>被塞进
 * {@link FileUsageLogService#createUsageLog} 里 —— 后者是在文件已经落到对象存储之后才调的，
 * 在那里抛 BLOCK 会得到最坏的结果：产物存在了、钱也花了、业务却报失败，
 * 而客户看到的是一个不知道重试了会不会变成两份的界面。
 *
 * @author 走进新时代
 */
public interface ResourceQuotaService {

    /**
     * 判定并累加一次用量（流量类维度用）
     *
     * <p>🔴 配置为 {@code BLOCK} 且加不下时<b>抛 {@code METERING_QUOTA_EXCEEDED}</b>，
     * 不返回一个「不允许」的标志位。理由见 {@link QuotaCheckResult} 的类注释：
     * 靠调用方检查布尔值的闸门，只要有一个人忘了检查就等于没有闸门。
     *
     * <p>{@code WARN} / {@code THROTTLE} 都放行，区别体现在返回值的
     * {@link QuotaCheckResult#isNotified()} 与 {@link QuotaCheckResult#isThrottled()} 上。
     *
     * @param resourceType 资源类型，必须是<b>流量</b>维度（{@link ResourceTypeEnum#isStock()} 为 false）
     * @param rawAmount    原始量：字节数（存储与流量三个维度）或次数 / 页数 / token 数。
     *                     🔴 传字节而不是 GB —— 换算口径（1024^3、向上取整）只该有一处实现
     * @return 判定结果
     */
    QuotaCheckResult checkAndConsume(ResourceTypeEnum resourceType, long rawAmount);

    /**
     * 用采样的绝对值刷新用量（存量类维度用）
     *
     * <p>🔴 存量（存储量、文件数）描述的是「此刻占着多少」，不能靠累加：
     * 同一个文件传三次会被算三份，而删掉文件永远不让配额降下来。
     * 所以这条路只由 {@code StorageSnapshotJob} 调，写的是当次采样的绝对值。
     *
     * <p>🔴 也因此本方法是<b>幂等</b>的：同一次采样重跑、或两个采样并发跑，
     * 落库结果都是那一个绝对值，不会叠加。补跑历史某天靠的正是这一点。
     * （实现上必须是 {@code SET quota_used = ?} 而不是 {@code += 目标 - 刚读到的旧值}，
     * 后者那个「旧值」在并发下必然过期，见 {@code ResourceQuotaMapper#setStockUsageById}。）
     *
     * <p>⚠️ 与 {@link #checkAndConsume} 的一个关键差别：<b>这里永远不抛 BLOCK</b>。
     * 存量超额时并没有一个「新动作」可以被拒绝 —— 文件早就在那儿了，
     * 拒绝采样只会让 {@code quota_used} 停在一个过期的数上，
     * 于是闸门按一个比现实小的数放行，超额的部分永久免费。
     * 存量的处置只能是告警（以及将来在<b>上传</b>那道闸上收紧，那才是有动作可拒的地方）。
     *
     * @param resourceType 资源类型，必须是<b>存量</b>维度
     * @param rawAmount    采样到的绝对量
     * @return 判定结果，{@link QuotaCheckResult#isThrottled()} 恒为 false
     */
    QuotaCheckResult syncStockUsage(ResourceTypeEnum resourceType, long rawAmount);

    /**
     * 取出（必要时开出）某个周期的配额行
     *
     * <p>🔴 「一行 = 一个租户 × 一种资源 × 一个具体周期」。开期就是把 {@code TOTAL}
     * 模板行的 {@code quota_limit} / {@code warn_ratio} / {@code price_per_unit} /
     * {@code action_on_exceed} / {@code unit} <b>复制</b>成一份快照。
     * 是复制不是引用：改模板不能影响已开期的行，否则「上个月按什么价算的」会失去答案。
     *
     * @param time 用哪个时刻算周期。🔴 补跑历史数据时必须传那个历史时刻，
     *             传 {@code now()} 会把上个月的量记到这个月的账期上
     * @return 当期行；{@code null} 表示这个租户这种资源<b>没有设配额</b>，
     *         调用方必须按「不限量」处理 —— 与「上限是 0」的表现完全相反
     */
    ResourceQuotaDO openPeriod(ResourceTypeEnum resourceType, QuotaPeriodTypeEnum periodType, LocalDateTime time);

    /**
     * 取当前租户在某个周期里的全部配额行
     *
     * <p>给配额管理页用（I6）。没有分页：一个租户的资源类型只有 7 种、周期一次只看一个，
     * 上限就是 7 行。
     */
    List<ResourceQuotaDO> getQuotaList(String periodType, String periodKey);

    /**
     * 按主键取一行配额
     *
     * @return 配额行；{@code null} 表示不存在（含不属于当前租户）
     */
    ResourceQuotaDO getQuota(Long id);

    /**
     * 新建一行配额。<b>这是「有账单金额」的前提</b>
     *
     * <h3>🔴 没有 TOTAL 模板行 = 这个租户这种资源永远开不出期</h3>
     * {@link #openPeriod} 读不到模板就直接返回 {@code null}（刻意不自动造一行，
     * 理由在它自己的注释里：那会把「没配过」与「配成了不限量」变成同一个状态）。
     * 而 {@code MeteringPriceResolver#capture} 拿到 {@code null} 就返回 {@code null}，
     * 于是每一条流水的 {@code price_snapshot} 都是空的，账单六行的金额<b>全是 null</b> ——
     * 用量照列、钱算不出来，而界面上看不出这是「没配价」还是「算错了」。
     *
     * <p>所以要收钱，第一步就是在这里给每个计费维度建一行 {@code period_type = TOTAL} 的模板。
     *
     * @return 新建行的编号
     */
    Long createQuota(ResourceQuotaSaveReqVO createReqVO);

    /**
     * 修改一行配额
     *
     * <h3>🔴 三条硬规则，违反一律抛错、不静默放过</h3>
     * <ol>
     *   <li><b>唯一键四列不可改</b>（{@code resource_type} / {@code period_type} / {@code period_key}）。
     *       改它们不是「改配置」，是把一行搬到另一个账期上：原账期少一行、目标账期多一行
     *       与它毫无关系的 {@code quota_used}，两边都错且都不报错；</li>
     *   <li><b>历史账期的行只读</b>，见 {@link QuotaPeriodTypeEnum#isPast}。
     *       ⚠️ <b>当期行必须可改</b>：{@code capture} 读的是当期行的单价，而当期行往往在
     *       配价之前就被第一次上传开出来了（价是 NULL）；开期是<b>复制</b>不是引用，
     *       事后配模板救不回已经开出来的行。只让改模板的产品形态是
     *       「忘在月初之前配价 → 这个月账单永远没有金额」；</li>
     *   <li>{@code quota_used} 与 {@code notified_at} <b>一律不接受传入</b>，
     *       见 {@link ResourceQuotaSaveReqVO} 的类注释。</li>
     * </ol>
     */
    void updateQuota(ResourceQuotaSaveReqVO updateReqVO);

}
