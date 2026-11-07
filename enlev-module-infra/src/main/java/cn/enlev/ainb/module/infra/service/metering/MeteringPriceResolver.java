package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.MeteringPriceSnapshot;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 单价快照的<b>唯一</b>取值点
 *
 * <h3>🔴 它必须在「计量写下的那一刻」被调，不是出账那一刻</h3>
 * §11.14.1 纪律 ②：单价可以改，历史账单不能跟着变。要满足这一条，
 * 单价就必须在事件发生时被<b>复制</b>进那一行，而不是出账时去查「现在是多少」。
 * 出账时再查的表现是：运维今天把出口单价从 ¥0.5 改成 ¥0.8，
 * 上个月的账单跟着涨了 60%，而客户手上一份已经付过钱的账单不会变 ——
 * 于是「你凭什么按这个价算」这个问题<b>再也没有答案</b>。
 *
 * <h3>🔴 全仓只有两个调用点，多一个都是错的</h3>
 * <ol>
 *   <li>{@code FileUsageLogServiceImpl#fillDefaults} —— 流量 / 转换 / OCR 四类维度的写入总闸。
 *       三个写入点（presign 签发、过堆下载、上传确认）全部经过它，
 *       所以在这里取一次就等于给每一条流水都取了；</li>
 *   <li>{@code StorageSnapshotServiceImpl#sampleDaily} —— 存储量维度，且<b>只在当月行创建时</b>取。
 *       一个月一行，第一天开期时的单价就是这个月的单价。</li>
 * </ol>
 * 放在别处（例如各个业务写入点自己取）的问题不是「代码重复」，
 * 而是<b>口径会漂</b>：某一个新的采集点忘了取，那一行就永久没有单价，
 * 而 append-only 的表<b>补不回来</b> —— {@code price_snapshot} 一旦落库永不修改，
 * 事后补一个值等于伪造「当时的单价」。
 *
 * <h3>⚠️ 刻意不做缓存</h3>
 * 一个进程内缓存的单价就是「单价改了历史账单跟着变」那一类 BUG 的另一种写法：
 * 缓存过期之前写进去的行拿的是旧价，过期之后拿的是新价，
 * 而同一天里的两种价在数据上无法区分。写入频率是<b>人操作</b>的量级
 * （一次上传、一次下载签发），一个月每种维度只有一次 INSERT（开期），
 * 省这一次查询不值得换来一个说不清的账。
 *
 * @author 走进新时代
 */
@Service
public class MeteringPriceResolver {

    @Resource
    private ResourceQuotaService resourceQuotaService;

    /**
     * 取「此刻这一笔用量该按什么价算」，并序列化成落库的 JSON
     *
     * @param resourceType 计费维度。{@code null}（= 这一行压根不进账单，例如 EXPORT）直接返回 {@code null}，
     *                     🔴 一次库都不查
     * @param time         用哪个时刻算周期。🔴 存储量补跑历史某天时必须传那一天，
     *                     传 {@code now()} 会把上个月的价套到这个月头上
     * @return 单价快照 JSON；{@code null} 表示<b>没有单价可用</b>，四种情况见下
     */
    public String capture(ResourceTypeEnum resourceType, LocalDateTime time) {
        if (resourceType == null) {
            return null;
        }
        // 🔴 必须在调 openPeriod【之前】判：它内部用的是 getRequiredTenantId()，
        //    没有上下文时直接抛。而过堆下载那条路由是 @TenantIgnore + @PermitAll，
        //    真的可能没有租户上下文 —— 在那儿抛出去的后果是一次匿名下载 500。
        //    没有租户就没有「谁的账单」，也就没有单价可取，如实返回 null
        if (TenantContextHolder.getTenantId() == null) {
            return null;
        }
        ResourceQuotaDO quota = resourceQuotaService.openPeriod(
                resourceType, resourceType.getDefaultPeriodType(), time);
        // ① 没有模板行 = 这个租户这种资源没设配额（openPeriod 返回 null）
        if (quota == null) {
            return null;
        }
        // ② 配额被停用。🔴 停用一行配额的语义是「这一整行都不作数」，含它的单价，
        //    与 ResourceQuotaServiceImpl#isUnconstrained 的判据保持一致。
        //    照价收钱的表现是：运维明确关掉了某个维度，账单上却还在按它出钱 ——
        //    而「未定价」在账单页上是【看得见】的（用量照列、金额留空），
        //    「按一行已停用的配额收钱」是看不见的。两害相权取其可见的那个
        if (ResourceQuotaDO.STATUS_DISABLE.equals(quota.getStatus())) {
            return null;
        }
        // ③ 那一行没有配单价（price_per_unit 可空）
        if (quota.getPricePerUnit() == null) {
            return null;
        }
        // ④ 单价是 0 —— 这一支【要】返回快照，不是 null：
        //    「有人明确决定不收这一项的钱」与「没人定过价」在账单上必须长得不一样，
        //    前者金额是 ¥0.00，后者金额留空并标「未定价」
        return MeteringPriceSnapshot.toJson(new MeteringPriceSnapshot(
                resourceType.getResourceType(),
                // 🔴 unit 也进快照：配额行的 unit 可以被改，改了不能让历史账单的单位跟着变
                StrUtil.blankToDefault(quota.getUnit(), resourceType.getUnit()),
                quota.getPricePerUnit(),
                quota.getId()));
    }

}
