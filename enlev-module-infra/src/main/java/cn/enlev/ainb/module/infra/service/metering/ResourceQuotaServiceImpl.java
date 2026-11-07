package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.infra.controller.admin.metering.vo.ResourceQuotaSaveReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.ResourceQuotaDO;
import cn.enlev.ainb.module.infra.dal.mysql.metering.ResourceQuotaMapper;
import cn.enlev.ainb.module.infra.enums.metering.QuotaExceedActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.QuotaPeriodTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.YearMonth;
import java.util.List;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_ACTION_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_DUPLICATE;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_EXCEEDED;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_HISTORY_READONLY;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_KEY_IMMUTABLE;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_NOT_EXISTS;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_PERIOD_KEY_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_PERIOD_TYPE_INVALID;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.METERING_QUOTA_TYPE_INVALID;

/**
 * {@link ResourceQuotaService} 的实现
 *
 * <h3>🔴 每一次用量变更都是「一条 SQL 完成」，不是「读—改—写」</h3>
 * 见 {@link ResourceQuotaMapper} 的类注释。这里再强调一次调用侧的推论：
 * 判定用的 {@code quotaUsed} 一律是<b>累加之后重新读出来的</b>，
 * 而不是「之前读到的值 + delta」在 Java 里算出来的。
 * 后者在并发下会偏小（两个线程都拿旧基数加），偏小的后果是<b>告警迟到</b>——
 * 水位其实已经跨过去了，但因为每个线程各自算出来的数都没到，谁都没发通知，
 * 于是这个月超额了而没人知道。多一次主键查询换这个，值得。
 *
 * @author 走进新时代
 */
@Service
@Slf4j
public class ResourceQuotaServiceImpl implements ResourceQuotaService {

    /** {@code warn_ratio} 为 null 时的兜底，与 DDL 的默认值 0.800 一致 */
    private static final BigDecimal DEFAULT_WARN_RATIO = BigDecimal.valueOf(0.8);

    @Resource
    private ResourceQuotaMapper resourceQuotaMapper;

    @Override
    public QuotaCheckResult checkAndConsume(ResourceTypeEnum resourceType, long rawAmount) {
        Assert.notNull(resourceType, "resourceType 不能为空");
        // 🔴 存量维度走累加会得到重复计数：同一个文件传三次算三份存储，删掉也永远不降。
        //    这不是「调用方小心点就行」的事，所以在入口就挡住。
        Assert.isFalse(resourceType.isStock(),
                "资源({})是存量维度，用量必须由采样写绝对值（syncStockUsage），累加会重复计数",
                resourceType.getResourceType());

        BigDecimal delta = resourceType.toQuotaUnits(rawAmount);
        // 🔴 0 用量不碰配额表。开期是有副作用的（INSERT），
        //    不该被一次什么都没发生的调用触发，否则表里会长出一堆 quota_used = 0 的空行。
        if (delta.signum() <= 0) {
            return QuotaCheckResult.unlimited(resourceType, resourceType.getUnit());
        }

        ResourceQuotaDO quota = openPeriod(resourceType, resourceType.getDefaultPeriodType(), LocalDateTime.now());
        if (isUnconstrained(quota)) {
            return QuotaCheckResult.unlimited(resourceType, resourceType.getUnit());
        }
        QuotaExceedActionEnum action = QuotaExceedActionEnum.of(quota.getActionOnExceed());
        BigDecimal limit = quota.getQuotaLimit();

        // 上限 <= 0 表示不设限，但用量照记：它是「用了多少」的事实，出账与排查都要用
        if (limit == null || limit.signum() <= 0) {
            resourceQuotaMapper.consumeById(quota.getId(), delta);
            ResourceQuotaDO after = reload(quota);
            return QuotaCheckResult.passed(resourceType, false, false, false,
                    action, null, after.getQuotaUsed(), after.getUnit(), after.getPeriodKey());
        }

        // ---------------------------------------------------------------- BLOCK
        if (action == QuotaExceedActionEnum.BLOCK) {
            // 🔴 「判」和「加」压进同一条带条件的 UPDATE，两者是同一个原子动作。
            //    先加再判的话，不该记的用量已经记进去了，回滚它又是一次写。
            if (resourceQuotaMapper.consumeByIdIfWithinLimit(quota.getId(), delta) == 1) {
                ResourceQuotaDO after = reload(quota);
                // 条件里已经保证 used <= limit，所以 exceeded 必为 false
                return QuotaCheckResult.passed(resourceType, false, false, false,
                        action, limit, after.getQuotaUsed(), after.getUnit(), after.getPeriodKey());
            }
            ResourceQuotaDO after = reload(quota);
            log.warn("[checkAndConsume][租户({}) 资源({}) 周期({}) 被 BLOCK 拒收：已用 {} {} + 本次 {} > 上限 {}]",
                    TenantContextHolder.getTenantId(), resourceType.getResourceType(), quota.getPeriodKey(),
                    after.getQuotaUsed(), quota.getUnit(), delta, limit);
            throw exception(METERING_QUOTA_EXCEEDED, resourceType.getDescription(),
                    String.format("%s %s / %s %s，%s", after.getQuotaUsed(), quota.getUnit(),
                            limit, quota.getUnit(), quota.getPeriodKey()));
        }

        // ------------------------------------------------------- WARN / THROTTLE
        // 🔴 无条件累加：用量是既成事实，不能因为超额就不记。
        //    超额部分本身是要按 price_per_unit 出账的（§10.8），漏记等于白送。
        resourceQuotaMapper.consumeById(quota.getId(), delta);
        ResourceQuotaDO after = reload(quota);
        return evaluateWatermark(resourceType, quota, after, action, limit,
                action == QuotaExceedActionEnum.THROTTLE);
    }

    @Override
    public QuotaCheckResult syncStockUsage(ResourceTypeEnum resourceType, long rawAmount) {
        Assert.notNull(resourceType, "resourceType 不能为空");
        // 🔴 流量维度写绝对值会把之前累计的量抹掉：只记到当天最后一次，前面几万次全部消失。
        Assert.isTrue(resourceType.isStock(),
                "资源({})是流量维度，用量必须累加（checkAndConsume），写绝对值会抹掉之前的量",
                resourceType.getResourceType());
        Assert.isTrue(rawAmount >= 0, "存量({})不能为负数", rawAmount);

        ResourceQuotaDO quota = openPeriod(resourceType, resourceType.getDefaultPeriodType(), LocalDateTime.now());
        if (isUnconstrained(quota)) {
            return QuotaCheckResult.unlimited(resourceType, resourceType.getUnit());
        }
        QuotaExceedActionEnum action = QuotaExceedActionEnum.of(quota.getActionOnExceed());

        // 🔴 存量写的是「绝对值」，所以用的也是绝对值的写法，见
        //    ResourceQuotaMapper#setStockUsageById。这里曾经写成 += (target - 刚读到的旧值)，
        //    理由是「SET 是读出来盖上去的、并发会互相覆盖」—— 那个理由把因果搞反了：
        //    真正会过期的是 delta 里的那个「旧值」，两个采样都读到 10、目标都是 17，
        //    各加 7 就得到 24；而 SET = 17 是幂等的，写几遍都是 17。
        //    增量治的是「读—改—写」，不是「值本身就该是绝对的」。
        //    存量偏大的后果不是多收钱，是闸门按一个比现实大的数提前拦人。
        BigDecimal target = resourceType.toQuotaUnits(rawAmount);
        resourceQuotaMapper.setStockUsageById(quota.getId(), target);
        ResourceQuotaDO after = reload(quota);

        // 🔴 存量维度永远不抛 BLOCK：文件早就在那儿了，没有一个「新动作」可以被拒绝。
        //    在这里抛异常的表现是「采样任务失败 → quota_used 停在一个过期的数上 →
        //    闸门按一个比现实小的数放行」，超额的部分永久免费。
        BigDecimal limit = after.getQuotaLimit();
        if (limit == null || limit.signum() <= 0) {
            return QuotaCheckResult.passed(resourceType, false, false, false,
                    action, null, after.getQuotaUsed(), after.getUnit(), after.getPeriodKey());
        }
        return evaluateWatermark(resourceType, quota, after, action, limit, false);
    }

    @Override
    public ResourceQuotaDO openPeriod(ResourceTypeEnum resourceType, QuotaPeriodTypeEnum periodType,
                                      LocalDateTime time) {
        Assert.notNull(resourceType, "resourceType 不能为空");
        Assert.notNull(periodType, "periodType 不能为空");
        Assert.notNull(time, "time 不能为空");

        Long tenantId = TenantContextHolder.getRequiredTenantId();
        String periodKey = periodType.periodKey(time);
        ResourceQuotaDO quota = resourceQuotaMapper.selectByUniqueKey(tenantId,
                resourceType.getResourceType(), periodType.getPeriodType(), periodKey);
        if (quota != null) {
            return quota;
        }

        // 🔴 没有模板行 = 这个租户这种资源没设配额 = 不限量。
        //    刻意不自动造一个 quota_limit = 0 的行：0 在本表的含义确实是「不限量」，
        //    但把「没配过」和「配成了不限量」变成同一个状态，之后就再也分不清
        //    「这个租户从来没人管过配额」和「有人明确决定不限制它」——
        //    而私有化交付时这是两个完全不同的对话。
        ResourceQuotaDO template = resourceQuotaMapper.selectTemplate(tenantId, resourceType.getResourceType());
        if (template == null) {
            return null;
        }

        ResourceQuotaDO fresh = copyFromTemplate(template, tenantId, periodType, periodKey);
        try {
            resourceQuotaMapper.insert(fresh);
            return fresh;
        } catch (DuplicateKeyException ex) {
            // 并发开期：两个请求同时发现当期行不存在、同时 INSERT，
            // 唯一键 uk_tenant_resource_period 挡住第二个。
            // 🔴 这不是错误，重读即可。当成错误抛出去的表现是
            //    「每个月的第一批并发上传里必然有几个失败」，而且只在月初出现、极难复现。
            ResourceQuotaDO existing = resourceQuotaMapper.selectByUniqueKey(tenantId,
                    resourceType.getResourceType(), periodType.getPeriodType(), periodKey);
            Assert.notNull(existing, "配额行并发开期后仍读不到：tenant({}) resource({}) period({})",
                    tenantId, resourceType.getResourceType(), periodKey);
            return existing;
        }
    }

    @Override
    public List<ResourceQuotaDO> getQuotaList(String periodType, String periodKey) {
        return resourceQuotaMapper.selectListByPeriod(periodType, periodKey);
    }

    @Override
    public ResourceQuotaDO getQuota(Long id) {
        return id == null ? null : resourceQuotaMapper.selectById(id);
    }

    @Override
    public Long createQuota(ResourceQuotaSaveReqVO createReqVO) {
        ResourceTypeEnum resourceType = validateResourceType(createReqVO.getResourceType());
        QuotaPeriodTypeEnum periodType = validatePeriodType(createReqVO.getPeriodType());
        validatePeriodKey(periodType, createReqVO.getPeriodKey());
        String action = validateAction(createReqVO.getActionOnExceed());

        Long tenantId = TenantContextHolder.getRequiredTenantId();
        // 🔴 先查一遍给友好错误。真并发下这一查挡不住，靠 uk_tenant_resource_period 兜底，
        //    所以 insert 外面还包了一层 DuplicateKeyException —— 与 openPeriod 里同一个手法，
        //    只是那边重读即可（两行是同一条），这边必须报错（运维要知道自己配重了）
        if (resourceQuotaMapper.selectByUniqueKey(tenantId, resourceType.getResourceType(),
                periodType.getPeriodType(), createReqVO.getPeriodKey()) != null) {
            throw exception(METERING_QUOTA_DUPLICATE, resourceType.getDescription(),
                    periodType.getDescription(), createReqVO.getPeriodKey());
        }

        ResourceQuotaDO quota = new ResourceQuotaDO();
        quota.setResourceType(resourceType.getResourceType());
        quota.setPeriodType(periodType.getPeriodType());
        quota.setPeriodKey(createReqVO.getPeriodKey());
        applyConfig(quota, createReqVO, resourceType, action);
        // 🔴 用量与告警状态一律从零起算，不接受传入，见 ResourceQuotaSaveReqVO 的类注释
        quota.setQuotaUsed(BigDecimal.ZERO);
        quota.setNotifiedAt(null);
        try {
            resourceQuotaMapper.insert(quota);
        } catch (DuplicateKeyException ex) {
            throw exception(METERING_QUOTA_DUPLICATE, resourceType.getDescription(),
                    periodType.getDescription(), createReqVO.getPeriodKey());
        }
        log.info("[createQuota][租户({}) 新建配额行({})：{} {} {}，上限 {} {}，单价 {}，超额动作 {}]",
                tenantId, quota.getId(), resourceType.getDescription(), periodType.getDescription(),
                quota.getPeriodKey(), quota.getQuotaLimit(), quota.getUnit(),
                // 🔴 单价为 null 时在日志里写「未定价」而不是空：一行「单价 」读起来像日志被截断了，
                //    而 null 与 0 在账单上是两件事，排查时必须能从日志里区分
                quota.getPricePerUnit() == null ? "未定价" : quota.getPricePerUnit(), action);
        return quota.getId();
    }

    @Override
    public void updateQuota(ResourceQuotaSaveReqVO updateReqVO) {
        Assert.notNull(updateReqVO.getId(), "id 不能为空");
        ResourceQuotaDO existing = resourceQuotaMapper.selectById(updateReqVO.getId());
        if (existing == null) {
            throw exception(METERING_QUOTA_NOT_EXISTS, updateReqVO.getId());
        }
        ResourceTypeEnum resourceType = validateResourceType(updateReqVO.getResourceType());
        QuotaPeriodTypeEnum periodType = validatePeriodType(updateReqVO.getPeriodType());
        validatePeriodKey(periodType, updateReqVO.getPeriodKey());
        String action = validateAction(updateReqVO.getActionOnExceed());

        // 规则 ①：唯一键四列不可改。改它们是把一行搬到另一个账期上，两边都错且都不报错
        if (!existing.getResourceType().equals(resourceType.getResourceType())
                || !existing.getPeriodType().equals(periodType.getPeriodType())
                || !existing.getPeriodKey().equals(updateReqVO.getPeriodKey())) {
            throw exception(METERING_QUOTA_KEY_IMMUTABLE, String.format("%s / %s / %s → %s / %s / %s",
                    existing.getResourceType(), existing.getPeriodType(), existing.getPeriodKey(),
                    resourceType.getResourceType(), periodType.getPeriodType(), updateReqVO.getPeriodKey()));
        }
        // 规则 ②：历史账期只读。⚠️ 当期行必须可改，理由见 METERING_QUOTA_HISTORY_READONLY 的注释
        if (QuotaPeriodTypeEnum.isPast(periodType, existing.getPeriodKey(), LocalDateTime.now())) {
            throw exception(METERING_QUOTA_HISTORY_READONLY, existing.getPeriodKey());
        }

        BigDecimal priceBefore = existing.getPricePerUnit();
        BigDecimal limitBefore = existing.getQuotaLimit();
        applyConfig(existing, updateReqVO, resourceType, action);
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        existing.setUpdater(loginUserId != null ? loginUserId.toString() : null);
        existing.setUpdateTime(LocalDateTime.now());
        // 🔴 用 updateConfigById 而不是 updateById：后者会把读出来的 quota_used 一起 SET 回去，
        //    盖掉这中间累加的量，见 ResourceQuotaMapper#updateConfigById 的注释
        int rows = resourceQuotaMapper.updateConfigById(existing);
        if (rows == 0) {
            throw exception(METERING_QUOTA_NOT_EXISTS, updateReqVO.getId());
        }
        // 🔴 单价与上限的「改前 → 改后」必须都进日志：这两列决定钱，
        //    而库里的行只有改后的值，「上周是谁把 0.5 改成 0.8」这个问题除了这条日志没有别的答案
        log.info("[updateQuota][租户({}) 配额行({}) 单价 {} → {}，上限 {} → {}，超额动作 {}，状态 {}]",
                existing.getTenantId(), existing.getId(),
                priceBefore == null ? "未定价" : priceBefore,
                existing.getPricePerUnit() == null ? "未定价" : existing.getPricePerUnit(),
                limitBefore, existing.getQuotaLimit(), action, existing.getStatus());
    }

    // ==========================================================================================
    // 配置写入（create / update 共用）

    /**
     * 把请求里<b>可以改</b>的那几列写进 DO
     *
     * <p>🔴 不含 {@code resourceType} / {@code periodType} / {@code periodKey}（唯一键，
     * 由调用方分别处理），也不含 {@code quotaUsed} / {@code notifiedAt}（业务代码专属）。
     */
    private void applyConfig(ResourceQuotaDO quota, ResourceQuotaSaveReqVO reqVO,
                             ResourceTypeEnum resourceType, String action) {
        // 🔴 单位留空则取枚举默认值，而不是把 null 写进去：DDL 的 unit 列是 NOT NULL，
        //    而「单位」这件事本来就不该由运维手填 —— 填成「兆」之类的表现是
        //    账单上「12.34 兆」，用量还是按 GB 算的，只有展示变了
        quota.setUnit(StrUtil.blankToDefault(reqVO.getUnit(), resourceType.getUnit()));
        quota.setQuotaLimit(reqVO.getQuotaLimit());
        quota.setWarnRatio(reqVO.getWarnRatio() != null ? reqVO.getWarnRatio() : DEFAULT_WARN_RATIO);
        // ⚠️ 单价原样写入，null 就是 null：null（未定价）与 0（明确免费）在账单上必须长得不一样
        quota.setPricePerUnit(reqVO.getPricePerUnit());
        quota.setActionOnExceed(action);
        quota.setStatus(reqVO.getStatus() != null ? reqVO.getStatus() : ResourceQuotaDO.STATUS_ENABLE);
    }

    private ResourceTypeEnum validateResourceType(String resourceType) {
        ResourceTypeEnum item = ResourceTypeEnum.of(resourceType);
        if (item == null) {
            throw exception(METERING_QUOTA_TYPE_INVALID, resourceType);
        }
        return item;
    }

    private QuotaPeriodTypeEnum validatePeriodType(String periodType) {
        QuotaPeriodTypeEnum item = QuotaPeriodTypeEnum.of(periodType);
        if (item == null) {
            throw exception(METERING_QUOTA_PERIOD_TYPE_INVALID, periodType);
        }
        return item;
    }

    /**
     * 周期必须与周期类型<b>配对</b>
     *
     * <p>🔴 判据是「解析后再格式化，逐字符相同」（round-trip），不是「能被解析」：
     * 一个能被解析、却不是 {@code periodKey(time)} 会生成的值（例如少一位零填充的
     * {@code 2026-1}），写进库之后<b>谁也读不到</b> —— openPeriod 按格式化出来的 key 查，
     * 于是那一行永远命中不了，而界面上它就躺在那儿看着像配好了。
     * 等宽零填充还是「字典序就是时间序」的前提，而
     * {@link QuotaPeriodTypeEnum#isPast}（历史账期只读那条判据）靠的正是字典序。
     *
     * <p>TOTAL 单独一支：它的 {@code period_key} 恒为 {@link QuotaPeriodTypeEnum#TOTAL_KEY}，
     * 没有 formatter 可 round-trip。
     */
    private void validatePeriodKey(QuotaPeriodTypeEnum periodType, String periodKey) {
        if (periodType == QuotaPeriodTypeEnum.TOTAL) {
            if (!QuotaPeriodTypeEnum.TOTAL_KEY.equals(periodKey)) {
                throw exception(METERING_QUOTA_PERIOD_KEY_INVALID, periodKey,
                        periodType.getDescription(), QuotaPeriodTypeEnum.TOTAL_KEY);
            }
            return;
        }
        String roundTrip = roundTrip(periodType, periodKey);
        if (!periodKey.equals(roundTrip)) {
            // 举例用【今天】所属周期，而不是写死一个日期：运维照抄示例就不会错
            throw exception(METERING_QUOTA_PERIOD_KEY_INVALID, periodKey,
                    periodType.getDescription(), periodType.periodKey(LocalDate.now()));
        }
    }

    /**
     * 把 {@code periodKey} 解析成一个真实日期，再用枚举自己的 formatter 格式化回来
     *
     * <p>🔴 <b>按类型分别解析</b>，不能写成一句 {@code LocalDate.parse(periodKey, formatter)}：
     * {@code yyyy-MM} 与 {@code yyyy} 压根凑不出一个 {@code LocalDate}（缺日 / 缺月与日），
     * 那一句对这两种类型一律抛 {@code DateTimeParseException}。
     * 实测（2026-11-05）后果是<b>按月、按年的配额行一行都建不出来</b>，
     * 报错还是「周期(2026-11)与周期类型(按月)不匹配，应形如 2026-11」这种自己打自己脸的话 ——
     * 而按月正是七个维度里六个的默认周期。
     *
     * <p>⚠️ 也不能改成 {@code formatter.format(formatter.parse(key))}：解析出来的 {@code Parsed}
     * 经 SMART 归约后不再支持 {@code yyyy} / {@code MM} 需要的那两个字段，
     * 实测抛 {@code UnsupportedTemporalTypeException}（同样是「合法的 key 被拒」）。
     * 所以这里先解析成 {@code Year} / {@code YearMonth} / {@code LocalDate}，
     * 再统一补成那一年的 1 月 1 日 / 那一月的 1 日 —— 补出来的部分不参与比对，
     * 因为 formatter 里根本没有它们。
     *
     * @return 规范化后的 {@code periodKey}；解析不出来返回 {@code null}
     */
    private static String roundTrip(QuotaPeriodTypeEnum periodType, String periodKey) {
        try {
            LocalDate date = switch (periodType) {
                case DAY -> LocalDate.parse(periodKey);
                case MONTH -> YearMonth.parse(periodKey).atDay(1);
                case YEAR -> Year.parse(periodKey).atMonth(1).atDay(1);
                case TOTAL -> null;
            };
            return date == null ? null : periodType.periodKey(date);
        } catch (DateTimeException ex) {
            // ⚠️ 解析失败与「解析成功但对不上」在这里是同一个结论：这个 key 不是该周期的合法形状。
            //    捕 DateTimeException 而不是它的子类 DateTimeParseException：前者还盖住
            //    「解析成功但字段组合非法」那一支（例如 SMART 模式之后仍然凑不出的日期）
            return null;
        }
    }

    /**
     * 超额动作必须是已知取值
     *
     * <p>🔴 与 {@link QuotaExceedActionEnum#of} 的兜底方向<b>刻意相反</b>：读脏值时兜到 WARN
     * （因为「一个认不出的配置值把客户服务停掉」比「多放一点用量」严重得多），
     * 写的时候拒收。否则那个兜底就变成「输错了也保存成功，而保存进去的值从此在界面上
     * 显示为『告警』」，运维再也看不出自己当初想配的是 BLOCK。
     */
    private String validateAction(String action) {
        if (StrUtil.isBlank(action)) {
            return QuotaExceedActionEnum.WARN.getAction();
        }
        for (QuotaExceedActionEnum item : QuotaExceedActionEnum.values()) {
            if (item.getAction().equals(action)) {
                return item.getAction();
            }
        }
        throw exception(METERING_QUOTA_ACTION_INVALID, action);
    }

    // ==========================================================================================

    /**
     * 判水位：是否超额、是否该发告警、是否该降速
     *
     * @param canThrottle 是否允许产出 {@code throttled = true}。
     *                    🔴 存量维度传 false —— 它没有「新动作」可降速
     */
    private QuotaCheckResult evaluateWatermark(ResourceTypeEnum resourceType, ResourceQuotaDO before,
                                               ResourceQuotaDO after, QuotaExceedActionEnum action,
                                               BigDecimal limit, boolean canThrottle) {
        BigDecimal used = nvl(after.getQuotaUsed());
        boolean exceeded = used.compareTo(limit) > 0;
        BigDecimal warnRatio = before.getWarnRatio() != null ? before.getWarnRatio() : DEFAULT_WARN_RATIO;
        boolean warnReached = used.compareTo(limit.multiply(warnRatio)) >= 0;
        // 🔴 markNotified 带 `WHERE notified_at IS NULL`，所以「返回 1」就等价于「本周期第一次告警」。
        //    去重不靠 Java 侧读一遍再判 —— 那样两个并发线程会各发一条。
        boolean notified = warnReached && resourceQuotaMapper.markNotified(after.getId(), LocalDateTime.now()) == 1;
        boolean throttled = canThrottle && exceeded && action == QuotaExceedActionEnum.THROTTLE;
        if (notified) {
            // 只打日志，不在这里直接发通知：通知渠道（站内信 / 短信 / 邮件）是 I6 的事，
            // 而「谁该收到」需要租户管理员配置。现在把钩子留成一条 WARN，
            // 至少超额这件事在日志里是可查的，不是彻底静默。
            log.warn("[evaluateWatermark][租户({}) {} 触发配额告警：已用 {} / 上限 {} {}，超出 {}，处置 {}]",
                    after.getTenantId(), resourceType.getDescription(), used, limit, after.getUnit(),
                    used.subtract(limit), action.getAction());
        }
        return QuotaCheckResult.passed(resourceType, throttled, exceeded, notified,
                action, limit, used, after.getUnit(), after.getPeriodKey());
    }

    /**
     * 不受配额约束的三种情况
     *
     * @see QuotaCheckResult#isUnlimited()
     */
    private boolean isUnconstrained(ResourceQuotaDO quota) {
        return quota == null || ResourceQuotaDO.STATUS_DISABLE.equals(quota.getStatus());
    }

    /**
     * 重新读一次，拿到累加之后的真实值
     */
    private ResourceQuotaDO reload(ResourceQuotaDO stale) {
        ResourceQuotaDO after = resourceQuotaMapper.selectById(stale.getId());
        // 配额行没有删除入口，读不到只可能是租户上下文对不上（例如在 @TenantIgnore 的线程里跑）
        Assert.notNull(after, "配额行({}) 累加后读不到，检查当前线程的租户上下文", stale.getId());
        return after;
    }

    /**
     * 把模板行复制成一份当期快照
     *
     * <p>🔴 是复制不是引用。{@code price_per_unit} 与 {@code action_on_exceed} 尤其如此：
     * 它们决定「上个月按什么价算、超了怎么处置」，一旦被后续的配置变更穿透，
     * 历史账单就无法复算，而客户对账时唯一会问的就是这个。
     */
    private ResourceQuotaDO copyFromTemplate(ResourceQuotaDO template, Long tenantId,
                                             QuotaPeriodTypeEnum periodType, String periodKey) {
        ResourceQuotaDO fresh = new ResourceQuotaDO();
        fresh.setTenantId(tenantId);
        fresh.setResourceType(template.getResourceType());
        fresh.setPeriodType(periodType.getPeriodType());
        fresh.setPeriodKey(periodKey);
        fresh.setUnit(template.getUnit());
        fresh.setQuotaLimit(template.getQuotaLimit());
        fresh.setWarnRatio(template.getWarnRatio());
        fresh.setPricePerUnit(template.getPricePerUnit());
        fresh.setActionOnExceed(template.getActionOnExceed());
        fresh.setStatus(template.getStatus());
        // 🔴 这两项刻意不从模板带：新开的周期用量从 0 起算，告警状态也从没发过起算。
        //    带上 notified_at 会让新周期一开局就被当成「已经告警过了」，这个月的告警永远发不出去。
        fresh.setQuotaUsed(BigDecimal.ZERO);
        fresh.setNotifiedAt(null);
        return fresh;
    }

    private static BigDecimal nvl(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

}
