package cn.enlev.ainb.module.infra.job.metering;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.enlev.ainb.framework.quartz.core.handler.JobHandler;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.module.infra.service.metering.FileUsageReconcileService;
import cn.enlev.ainb.module.infra.service.metering.FileUsageReconcileService.ReconcileResult;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 下行流量对账 Job —— §1.9 第三步之二 ①「凌晨 3 点拉取前一天的访问日志」
 *
 * <h3>🔴 它对的是<b>已经过完</b>的那一天，而且比存储采样那条更严</h3>
 * {@code StorageSnapshotJob} 不收今天，理由是「今天还没过完，采到的是一个不完整的自然日」——
 * 那是<b>精度</b>问题，明天还会再采一次。本 Job 不收今天是<b>正确性</b>问题：
 * 对账会把「日志里没有这一号」的意图行 {@code actual_bytes} 回填成 <b>0</b> 并置 RECONCILED，
 * 而那个 UPDATE 带 {@code WHERE meter_kind='INTENT'}，<b>改过的行不会再被改回来</b>。
 * 对今天跑一次，等于把「今天签发了、但还没人点开」的所有 URL 一次性清零，
 * 而它们本来会在明天被如实对账。这是<b>不可逆的少收钱</b>。
 *
 * <h3>🔴 为什么不用 {@code @TenantJob}、也不逐租户循环</h3>
 * 对象存储的访问日志里<b>没有租户维度</b>，它是一份平台级的文件。
 * 逐租户跑等于把同一份日志解析 N 遍，而且每遍都只能看见该租户的意图行 ——
 * 于是「日志里这个号全表查不到」会被每个租户各判一次，孤儿行插 N 份。
 * 所以这里是 {@code @TenantIgnore} 一次跑完，租户归属由
 * {@code FileUsageReconcileServiceImpl} 按 {@code object_key} 反查 best-effort 补上。
 *
 * <h3>参数</h3>
 * <ul>
 *   <li>留空 —— 对<b>昨天</b>（§1.9 ① 的原话是「前一天」）</li>
 *   <li>{@code 2026-11-02} —— 补对某一天，🔴 必须是<b>今天之前</b>的日子</li>
 *   <li>{@code 2026-10-28~2026-11-02} —— 补对一个闭区间，用于日志导出修好之后一次补齐；
 *       结束日期同样必须早于今天，且跨度不超过 {@value #MAX_BACKFILL_DAYS} 天</li>
 * </ul>
 *
 * <p>🔴 参数不合法时<b>一天都不对</b>并返回 {@code 参数不合法：…}，绝不「退而求其次对昨天」——
 * 与 {@code StorageSnapshotJob} 同一条纪律：运维以为补跑了 10 月 5 号、实际对的是昨天，
 * 缺的那天仍然缺着，而返回的摘要看起来是成功的。
 *
 * @author 走进新时代
 */
@Slf4j
@Component
public class FileUsageReconcileJob implements JobHandler {

    /**
     * 单次补对的天数上限
     *
     * <p>🔴 是 31 而不是 {@code StorageSnapshotJob} 的 62：各家对象存储的访问日志
     * <b>默认只保留 30 天</b>（阿里云 OSS / AWS S3 都是这个量级），
     * 再往前的日子拉不到日志 —— 而拉不到在本 Job 里是<b>安全</b>的
     * （{@code available=false} → 一行都不动，意图行继续标「暂估」）。
     * 所以把上界设成 62 只会让运维填出一个「跑了 60 天、其中 30 天什么都没做」的区间，
     * 摘要里 60 条 unavailable 会把真正对上的那几天埋掉。
     *
     * <p>⚠️ 判据 5 盯的是 <b>T-2</b> 日之前，比本 Job 的默认口径（T-1）松一天，
     * 正是给「某天调度停摆、第二天补跑」留的余量。
     */
    private static final int MAX_BACKFILL_DAYS = 31;

    @Resource
    private FileUsageReconcileService fileUsageReconcileService;

    @Override
    @TenantIgnore
    public String execute(String param) {
        List<LocalDate> dates;
        try {
            dates = resolveDates(param);
        } catch (IllegalArgumentException ex) {
            // 🔴 参数写错要立刻失败并说清楚，不能默默对了昨天：
            //    运维以为补跑了 10 月 5 号，实际对的是昨天，那一天仍然缺着，
            //    而返回的摘要看起来是成功的。
            log.error("[execute][参数({}) 不合法：{}]", param, ex.getMessage());
            return "参数不合法：" + ex.getMessage();
        }

        List<ReconcileResult> results = new ArrayList<>(dates.size());
        for (LocalDate date : dates) {
            try {
                results.add(fileUsageReconcileService.reconcileDay(date));
            } catch (Exception ex) {
                // 🔴 一天失败不能中断其余天：补对区间时排在前面的日子往往已经对完，
                //    中断的后果是「后面的日子全等着下一次补跑」，而错误信息只提最后那一天
                log.error("[execute][{} 对账失败]", date, ex);
                ReconcileResult failed = new ReconcileResult();
                failed.setDay(date);
                failed.setAvailable(false);
                failed.setReason("对账过程抛异常：" + ex.getMessage());
                results.add(failed);
            }
        }
        String result = JsonUtils.toJsonString(results);
        log.info("[execute][下行流量对账完成 {} 天]", dates.size());
        return result;
    }

    /**
     * 解析参数为要对账的日期列表
     *
     * <p>🔴 留空时对<b>昨天</b>而不是今天，理由见类注释第一节 ——
     * 那不是精度问题，是「不可逆地把今天签发的 URL 全清零」。
     */
    private List<LocalDate> resolveDates(String param) {
        if (StrUtil.isBlank(param)) {
            return List.of(LocalDate.now().minusDays(1));
        }
        String text = param.trim();
        if (!text.contains("~")) {
            LocalDate date = parseDate(text);
            requireBeforeToday(date, "补对日期");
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
                    "补对区间跨 {} 天，超过上限 {} 天（对象存储的访问日志一般只留 30 天，"
                            + "再往前的日子拿不到日志、跑了也只是一天一条 unavailable）。分批跑",
                    days, MAX_BACKFILL_DAYS));
        }
        requireBeforeToday(end, "补对区间的结束日期");
        List<LocalDate> dates = new ArrayList<>();
        for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
            dates.add(date);
        }
        return dates;
    }

    /**
     * 🔴 单个日期与区间结束日期<b>必须走同一条检查</b>
     *
     * <p>{@code StorageSnapshotJob} 上曾经只有区间那一支检查了「早于今天」，
     * 单填一天是不检查的，于是一个手滑填出来的未来日期会被照单全收。
     * 那边的后果是 GB·月 被抬高；这边的后果更重 —— 对一个<b>还没有意图行</b>的日子对账，
     * 会拿到一份空日志、判成「当天没人下载」，然后……什么也不改（没有行可改）。
     * 真正危险的是<b>今天</b>：今天的意图行有一半还没被下载，全都会被清零。
     */
    private void requireBeforeToday(LocalDate date, String what) {
        if (!date.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException(StrUtil.format(
                    "{}({})必须早于今天——对今天跑会把「今天签发了、但还没人点开」的 URL "
                            + "一次性清零且改不回来（对账 UPDATE 带 meter_kind='INTENT'）", what, date));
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

}
