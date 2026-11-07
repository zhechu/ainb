package cn.enlev.ainb.module.infra.job.metering;

import cn.enlev.ainb.framework.common.biz.system.tenant.TenantCommonApi;
import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.quartz.core.handler.JobHandler;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.service.metering.StorageSnapshotService;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 存储用量每日采样 Job —— GB·月口径的生产者
 *
 * <h3>🔴 必须<b>每天</b>跑，不是月底跑一次</h3>
 * 月末单点采样可以被规避：1 号传 1 TB、30 号删掉，按月末口径这份存储一分钱不收，
 * 而客户确实占用了一整个月的容量（方案 §10.8「存储量口径」）。
 * 建议的 cron 是每天凌晨业务低峰，例如 {@code 0 30 2 * * ?}。
 *
 * <h3>🔴 为什么不用 {@code @TenantJob}</h3>
 * {@code TenantJobAspect} 是用 {@code parallelStream} 遍历租户的。
 * 本 Job 每个租户要跑四条聚合，其中两条带 {@code GROUP BY}、要扫该租户的全部文件行 ——
 * 并行跑等于在凌晨同时向数据库扔 N × 4 条重查询，把主库拖住，
 * 而它旁边还有别的定时任务。这里是<b>顺序</b>遍历，宁可慢一点。
 *
 * <p>另外，「无主文件」那条 WARN 是<b>平台级</b>的、与租户无关，
 * 用 {@code @TenantJob} 会被每个租户重复打一遍 —— N 条一模一样的
 * 「发现 X 个无主文件」看起来像是每个租户各有 X 个，反而把信息弄错了。
 *
 * <h3>参数</h3>
 * <ul>
 *   <li>留空 —— 采<b>昨天</b>（不是今天，见下面 {@link #resolveDates} 的注释）</li>
 *   <li>{@code 2026-10-05} —— 补采某一天，🔴 必须是<b>今天之前</b>的日子</li>
 *   <li>{@code 2026-10-01~2026-10-05} —— 补采一个闭区间，用于调度停摆几天之后一次补齐；
 *       结束日期同样必须早于今天，且跨度不超过 {@value #MAX_BACKFILL_DAYS} 天</li>
 * </ul>
 *
 * <p>🔴 参数不合法时<b>一条都不采</b>并返回 {@code 参数不合法：…}，
 * 绝不「退而求其次采昨天」——那样运维以为补跑了 10 月 5 号、实际采的是昨天，
 * 缺的那天仍然缺着，而返回的摘要看起来是成功的。
 *
 * @author 走进新时代
 */
@Slf4j
@Component
public class StorageSnapshotJob implements JobHandler {

    /**
     * 单次补采的天数上限
     *
     * <p>参数是运维在管理页上手填的，填成 {@code 2000-01-01~2100-01-01} 就是
     * 三万多次采样 × 租户数，而这个 Job 上挂着 {@code @DisallowConcurrentExecution}，
     * 意味着它会把后续每一天的正常调度全部堵死。
     * 🔴 挡在前面比事后 kill 好：被 kill 的任务会留下一堆采了一半的月份。
     */
    private static final int MAX_BACKFILL_DAYS = 62;

    @Resource
    private StorageSnapshotService storageSnapshotService;

    @Resource
    private TenantCommonApi tenantCommonApi;

    @Resource
    private FileMapper fileMapper;

    @Override
    @TenantIgnore
    public String execute(String param) {
        List<LocalDate> dates;
        try {
            dates = resolveDates(param);
        } catch (IllegalArgumentException ex) {
            // 🔴 参数写错要立刻失败并说清楚，不能默默采了今天：
            //    运维以为补跑了 10 月 5 号，实际采的是今天，那一天仍然缺着，
            //    而返回的摘要看起来是成功的。
            log.error("[execute][参数({}) 不合法：{}]", param, ex.getMessage());
            return "参数不合法：" + ex.getMessage();
        }

        // 1. 平台级自检：无主文件。必须在租户循环之外，只报一次
        warnOrphanFiles();

        // 2. 逐租户、逐日期采样。
        //    🔴 一个租户失败不能中断其余租户 —— 否则排在前面的租户永远采不到，
        //    而错误信息只提最后那一个。逐个 try，把每个租户的结果都记进摘要。
        List<Long> tenantIds = tenantCommonApi.getTenantIdList();
        Map<String, Object> summary = new LinkedHashMap<>();
        for (LocalDate date : dates) {
            Map<String, String> perTenant = new LinkedHashMap<>();
            for (Long tenantId : tenantIds) {
                try {
                    boolean sampled = TenantUtils.execute(tenantId,
                            () -> storageSnapshotService.sampleDaily(date));
                    perTenant.put(String.valueOf(tenantId), sampled ? "已采样" : "本日已采过，跳过");
                } catch (Exception ex) {
                    log.error("[execute][租户({}) {} 采样失败]", tenantId, date, ex);
                    perTenant.put(String.valueOf(tenantId), "失败：" + ex.getMessage());
                }
            }
            summary.put(date.toString(), perTenant);
        }
        String result = JsonUtils.toJsonString(summary);
        log.info("[execute][存储采样完成 {} 天 × {} 个租户]", dates.size(), tenantIds.size());
        return result;
    }

    /**
     * 解析参数为要采样的日期列表
     *
     * <p>🔴 留空时采<b>昨天</b>而不是今天：这个 Job 应该在凌晨跑，
     * 采的是「刚刚过去的那一整天」的存量。采今天的话，取到的是凌晨两点那一刻的量 ——
     * 而今天还没过完，白天上传的文件全都不算。
     * 存量口径下差别不大（今天的量明天还会再采一次），但语义上「一天一行采样」
     * 应该对应一个<b>完整的</b>自然日，否则月末 {@code sampled_days} 数出来的天数
     * 与「有多少个完整日被计入了 GB·月」不是一回事。
     *
     * <p>🔴 显式传参时<b>同样不收今天及以后</b>，理由与上面完全一样、并不只适用于「留空」那一支。
     * 单日期与区间走同一个 {@link #requireBeforeToday}，见那里的注释（曾经只有区间检查了，
     * 结果一个填错年份的未来日期能把那个月的 GB·月 悄悄抬高）。
     */
    private List<LocalDate> resolveDates(String param) {
        if (StrUtil.isBlank(param)) {
            return List.of(LocalDate.now().minusDays(1));
        }
        String text = param.trim();
        if (!text.contains("~")) {
            LocalDate date = parseDate(text);
            requireBeforeToday(date, "补采日期");
            return List.of(date);
        }
        String[] parts = text.split("~", 2);
        LocalDate start = parseDate(parts[0].trim());
        LocalDate end = parseDate(parts[1].trim());
        if (end.isBefore(start)) {
            throw new IllegalArgumentException(StrUtil.format("结束日期({})早于开始日期({})", end, start));
        }
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (days > MAX_BACKFILL_DAYS) {
            throw new IllegalArgumentException(StrUtil.format(
                    "补采区间跨 {} 天，超过上限 {} 天。分批跑，别把后续调度堵死", days, MAX_BACKFILL_DAYS));
        }
        requireBeforeToday(end, "补采区间的结束日期");
        List<LocalDate> dates = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            dates.add(date);
        }
        return dates;
    }

    /**
     * 🔴 单个日期与区间结束日期<b>必须走同一条检查</b>
     *
     * <p>以前只有区间那一支检查了「早于今天」，单填一天是<b>不检查</b>的。
     * 于是 {@code 2026-12-31} 这种手滑填出来的未来日期会被照单全收，
     * 在<b>未来的月份</b>里插一行 {@code sampled_days = 1}。
     *
     * <p>后果不是「多了一行没人看的脏数据」，而是把那个<b>月</b>的自检搅浑：
     * {@code StorageSnapshotServiceImpl} 用 {@code sampled_days} 与「当月已过的天数」比对来判断漏采，
     * 一个提前落进去的 1 会让 12 月的计数从 1 起步；等 12 月 1 号真的到了，
     * 又插一行 —— 计数变 2，而那天其实只采过一次。GB·月 是
     * {@code SUM(每日 GB) / 当月天数}，分子凭空多出一份、分母不变，<b>那个月的存储费就被抬高了</b>，
     * 且没有任何一处报错。补采是人工操作，人工操作最容易填错的恰恰是年份。
     *
     * @param date 待检查的日期
     * @param what 出错时怎么称呼它，让运维一眼看出是自己哪个参数填错了
     */
    private void requireBeforeToday(LocalDate date, String what) {
        if (!date.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException(StrUtil.format(
                    "{}({})必须早于今天——今天还没过完，采它得到的是一个不完整的自然日", what, date));
        }
    }

    private LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(StrUtil.format(
                    "日期({})格式不对，应为 yyyy-MM-dd", text));
        }
    }

    /**
     * 无主文件（{@code tenant_id IS NULL}）告警
     *
     * <p>🔴 存在的原因见 {@link FileMapper#selectOrphanSumSize()}：
     * {@code tenant_id} 是本次才加到 {@code infra_file} 上的可空列，存量行全是 NULL。
     * 这些字节真实占着存储，却对<b>每一个</b>租户的账单都不可见 —— 钱一分不收。
     *
     * <p>这个缺口不能悄悄存在，但也不能因此把这些字节随便摊给某个租户（那是凭空造账）。
     * 所以处置是每天报一条 WARN，让运维在出账前看得见规模、决定要不要做归属回填。
     */
    private void warnOrphanFiles() {
        long count = orZero(fileMapper.selectOrphanCount());
        if (count > 0) {
            log.warn("[warnOrphanFiles][发现 {} 个无主文件（tenant_id IS NULL），共 {} 字节。"
                            + "这些字节不在任何租户的存储账单里 —— 它们是 infra_file 加 tenant_id 之前的存量行。"
                            + "出账前需要决定归属，🔴 不能就这么让它一直不入账]",
                    count, orZero(fileMapper.selectOrphanSumSize()));
        }
    }

    private static long orZero(Long value) {
        return value != null ? value : 0L;
    }

}
