package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.mysql.metering.FileUsageLogMapper;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import cn.enlev.ainb.module.infra.enums.metering.ResourceTypeEnum;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * {@link FileUsageLogService} 的实现
 *
 * <h3>这个类里一半的代码在做「补默认值」，不是在做业务</h3>
 * 补的每一处都对应一个「漏填了也不报错、但账单会错」的口子。DDL 上的
 * {@code NOT NULL DEFAULT} 让这类漏填静默通过（少一块钱、多一块钱都无声），
 * 所以在写入前把能推导的推导出来、推导不出来的响亮地失败。
 *
 * @author 走进新时代
 */
@Service
@Slf4j
public class FileUsageLogServiceImpl implements FileUsageLogService {

    /**
     * 收费依据的保存天数，写进每一行的 {@code retention_days}
     *
     * <p>🔴 是<b>快照</b>而不是引用：改了配置只影响之后写入的行，已写的行照旧。
     * 否则「这行当时按什么策略保留的」会随着一次配置变更失去答案。
     *
     * <p>⚠️ MVP 里<b>没有</b>清理本表的任务，也不该有 —— 它是收费依据，删行等于账上有空洞。
     * 这一列存在的意义是：将来若因合规要求必须归档或修剪，逐行的规则已经记在数据里，
     * 不需要靠「当时全局配置是多少」去反推。
     */
    @Value("${enlev.metering.file-usage-retention-days:1095}")
    private Integer retentionDays;

    @Resource
    private FileUsageLogMapper fileUsageLogMapper;

    /**
     * 单价快照的取值点。🔴 全仓只有这里与 {@code StorageSnapshotServiceImpl} 两处调它，
     * 理由见 {@link MeteringPriceResolver} 的类注释
     */
    @Resource
    private MeteringPriceResolver meteringPriceResolver;

    @Override
    public Long createUsageLog(FileUsageLogDO usageLog) {
        Assert.notNull(usageLog, "计量流水不能为空");
        validateRequired(usageLog);
        fillDefaults(usageLog);
        fillAuditFields(usageLog);

        // 🔴 刻意不加 @Transactional(propagation = REQUIRES_NEW)、也不 try-catch：
        //    方案 §11.14.1 纪律 ① 要求计量与业务同一个事务，计量失败就让业务一起回滚。
        //    详见接口注释。
        fileUsageLogMapper.insert(usageLog);
        return usageLog.getId();
    }

    @Override
    public List<FileUsageLogDO> listIntentForReconcile(LocalDate day) {
        Assert.notNull(day, "对账日不能为空");
        return fileUsageLogMapper.selectListForReconcile(day.atStartOfDay(), day.plusDays(1).atStartOfDay());
    }

    @Override
    public List<FileUsageLogDO> listByPresignIds(Collection<String> presignIds) {
        // 🔴 空集合直接返回，不发查询：MyBatis-Plus 对空的 in() 会生成 IN ()，
        //    MySQL 直接报语法错误 —— 而「日志里一条号都没有」在对账里是完全正常的一天
        if (CollUtil.isEmpty(presignIds)) {
            return List.of();
        }
        return fileUsageLogMapper.selectListByPresignIds(presignIds);
    }

    @Override
    public boolean reconcileActualBytes(Long id, long actualBytes) {
        Assert.notNull(id, "对账回填的流水行编号不能为空");
        // 🔴 不许为负：日志里出现负数只可能是解析错位（例如把某个偏移量当成了 bytes_sent）。
        //    存进去的后果是账单上出现一笔负流量，把同一天的正流量抵掉一部分 ——
        //    而 §11.14.1 那条不等式对不上时，谁也不会先怀疑「有一行是负的」。
        Assert.isTrue(actualBytes >= 0, "对账回填的字节数({})不能为负", actualBytes);
        // updater 写死成对账专用值，见 FileUsageLogDO#UPDATER_RECONCILE_JOB：
        // 这一列正常情况下恒等于 creator，两者不相等的行就是对账动过的行。
        // 🔴 刻意不取 SecurityFrameworkUtils.getLoginUserId()：本方法只由凌晨的 Job 调用，
        //    那时没有登录态，取到的是空串，于是「谁改的」重新变得说不清。
        return fileUsageLogMapper.reconcileActualBytes(id, actualBytes,
                FileUsageLogDO.UPDATER_RECONCILE_JOB) > 0;
    }

    /**
     * 必填校验 —— 这几项漏了都无法从别处推导，只能失败
     */
    private void validateRequired(FileUsageLogDO usageLog) {
        Assert.notNull(usageLog.getFileId(), "计量流水的 fileId 不能为空");
        Assert.notBlank(usageLog.getBizType(), "计量流水的 bizType 不能为空");
        Assert.notNull(usageLog.getStorageKind(), "计量流水的 storageKind 不能为空");

        // 🔴 action 必须是已知取值，而不是「非空就行」。
        //    §11.14.1 判据 6：新增一个取值必须同时出现在采集点表里，因为每个动作都要单独定价。
        //    一个没人定价的动作悄悄落库，表现是账单上少一块、且不报错。
        FileUsageActionEnum action = FileUsageActionEnum.of(usageLog.getAction());
        Assert.notNull(action, "计量流水的 action({}) 不是已知取值", usageLog.getAction());

        // 🔴 meterKind 强制显式传，不给默认值。
        //    它是「这笔字节数到底准不准」的唯一标记：INTENT 是签发时的意图（可能没发生完），
        //    RELAY 是过堆实测（反而更准），RECONCILED 是对账回填。
        //    给个默认值等于允许调用方不表态，而账单上「暂估」与「已核实」必须分开列示。
        Assert.notBlank(usageLog.getMeterKind(), "计量流水的 meterKind 不能为空（INTENT / RELAY）");
        FileUsageMeterKindEnum meterKind = FileUsageMeterKindEnum.of(usageLog.getMeterKind());
        Assert.notNull(meterKind, "计量流水的 meterKind({}) 不是已知取值", usageLog.getMeterKind());
        // RECONCILED 只能由 I6 的 FileUsageReconcileJob 写。
        // 一条生下来就自称「已对账」的流水，会让对账 Job 永远跳过它（它只处理 INTENT），
        // 而 actual_bytes 是 NULL —— 出账时按「已核实」取数就取到空。
        Assert.isTrue(meterKind != FileUsageMeterKindEnum.RECONCILED,
                "meterKind 不能在写入时就是 RECONCILED，它只能由对账 Job 回填");
        Assert.isNull(usageLog.getActualBytes(),
                "actualBytes 不能在写入时就有值，它只能由对账 Job 回填（meterKind={}）", usageLog.getMeterKind());
    }

    /**
     * 补默认值 —— 每一处都对应一个 DDL 默认值会静默吃掉的漏填
     */
    private void fillDefaults(FileUsageLogDO usageLog) {
        FileUsageActionEnum action = FileUsageActionEnum.of(usageLog.getAction());

        // direction 漏填时按 action 推导，而不是让它落到 DDL 的 'NA'。
        // 一行 direction='NA' 的 DOWNLOAD 既不算上行也不算下行，这笔流量在账单上直接消失。
        if (StrUtil.isBlank(usageLog.getDirection())) {
            usageLog.setDirection(action.getDefaultDirection().getDirection());
        } else {
            Assert.notNull(FileUsageDirectionEnum.of(usageLog.getDirection()),
                    "计量流水的 direction({}) 不是已知取值", usageLog.getDirection());
        }

        // 单价快照。🔴 必须在【写入这一刻】取，出账时再查就是「单价改了历史账单跟着变」——
        //    纪律 ② 的原话见 MeteringPriceResolver 的类注释。
        //    位置也有讲究：必须排在 direction 那一段【之后】，因为维度是
        //    「动作 + 方向」一起翻出来的，direction 还没补就翻会翻成 null（= 不计费），
        //    于是一行 DOWNLOAD 永久没有单价，而这张表 append-only、补不回来。
        //    ⚠️ 刻意不覆盖调用方显式给的值：这一列「一旦落库永不修改」，
        //       连补写都不该有第二个来源
        if (StrUtil.isBlank(usageLog.getPriceSnapshot())) {
            ResourceTypeEnum dimension = ResourceTypeEnum.billingDimensionOf(
                    action, FileUsageDirectionEnum.of(usageLog.getDirection()));
            usageLog.setPriceSnapshot(meteringPriceResolver.capture(dimension, LocalDateTime.now()));
        }

        // clientType 漏填时按 WEB 兜底。
        // 🔴 这个默认值本身是不可信的（服务端无从判断），但比 NULL 好：
        //    列是 NOT NULL，NULL 会让整条插入失败，于是「记不上账」；
        //    而记成一个偏保守的值，至少这笔流量在账上。
        if (StrUtil.isBlank(usageLog.getClientType())) {
            usageLog.setClientType(FileUsageClientTypeEnum.WEB.getClientType());
        }

        // bytes 为 null 时补 0，但对「本该有字节数」的动作额外打一条 WARN。
        // CONVERT / OCR 按次按页计费，bytes 为 0 是正常的，不该刷日志。
        if (usageLog.getBytes() == null) {
            usageLog.setBytes(0L);
            if (action.getDefaultDirection() != FileUsageDirectionEnum.NA) {
                log.warn("[createUsageLog][action({}) fileId({}) 没有字节数，已按 0 记账 —— "
                        + "这笔{}流量在账单上是 0]",
                        usageLog.getAction(), usageLog.getFileId(),
                        action.getDefaultDirection() == FileUsageDirectionEnum.OUT ? "下行" : "上行");
            }
        }

        if (usageLog.getStatus() == null) {
            usageLog.setStatus(FileUsageLogDO.STATUS_SUCCESS);
        }
        if (usageLog.getRetentionDays() == null) {
            usageLog.setRetentionDays(retentionDays);
        }
    }

    /**
     * 补审计字段
     *
     * <p>🔴 这里手写而不是靠 {@code @TableField(fill = INSERT)}：
     * {@code DefaultDBFieldHandler.insertFill} 的第一句是
     * {@code metaObject.getOriginalObject() instanceof BaseDO}，
     * 而 {@link cn.enlev.ainb.module.infra.dal.dataobject.metering.AppendOnlyDO}
     * 刻意不继承 {@code BaseDO}（继承它就会给一张没有 {@code deleted} 列的表带上
     * {@code WHERE deleted = 0}）。所以框架不会填，标了注解也不填。
     *
     * <p>这也正好符合纪律 ①：事件时间就是写入时间，由业务代码决定，不依赖框架在什么时机回调。
     */
    private void fillAuditFields(FileUsageLogDO usageLog) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        // 分享链接的外部访问者没有登录态，creator 落空串而不是 null：
        // DDL 是 NULL DEFAULT ''，两者都能存，但空串在 SQL 里可以直接 = 比较，null 要用 IS NULL。
        String operator = userId != null ? userId.toString() : StrUtil.EMPTY;
        usageLog.setCreator(operator);
        usageLog.setUpdater(operator);
        usageLog.setCreateTime(LocalDateTime.now());
        // userId 单独补：DDL 的 user_id 可空（分享链接访问者没有账号），
        // 但有登录态时不该让每个调用点都记得填一遍。
        if (usageLog.getUserId() == null) {
            usageLog.setUserId(userId);
        }
        // 🔴 id 显式清空：调用方可能复用了一个查出来的 DO 对象当模板，
        //    带着 id 插入会撞主键，而报错信息（Duplicate entry）看不出是这里的问题。
        usageLog.setId(null);
        // 🔴 tenantId 不在这里补：为 null 时租户插件会用当前上下文填，
        //    没有上下文就让 NOT NULL 报错 —— 一行无主的计费流水比一次失败的上传危险得多。
    }

}
