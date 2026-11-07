package cn.enlev.ainb.module.infra.dal.mysql.metering;

import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.FileUsageLogDO;
import cn.enlev.ainb.module.infra.dal.dataobject.metering.UsageBillGroup;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageActionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageDirectionEnum;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageMeterKindEnum;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 文件计量流水 Mapper —— {@code infra_file_usage_log}
 *
 * <h3>🔴 刻意不提供任何删除方法</h3>
 * 这张表是<b>收费依据</b>。§11.14.1 纪律 3 的原话是「Service 层不提供 update / delete 方法——
 * <b>不是「约定不要调」，是根本没有这个方法</b>」。
 *
 * <p>{@code BaseMapperX} 继承来的 {@code deleteById} / {@code updateById} 在技术上仍然存在，
 * 但那正是 {@code MeteringAppendOnlyGuardTest} 要钉死的东西：
 * <b>扫源码断言本模块没有任何一处调用它们</b>，并把整个引用面收成一份白名单。
 * {@code AgentUsageLogMapper} 的注释里写着「架构测试可以在将来补一条扫描来钉死这点」——
 * 那里已经把这条补上了，不再留给将来。
 *
 * <h3>⚠️ 全表唯一的 UPDATE 是 {@link #reconcileActualBytes}，且只碰两列</h3>
 * {@code FileUsageReconcileJob} 回填 {@code actual_bytes} / {@code meter_kind}
 * （§1.9 第三步之二）。本类开头那段注释曾经把「加这个方法时必须满足的三条」写成待办，
 * 现在它落地了，三条逐条对上：
 * <ol>
 *   <li>✅ 方法名里带 {@code reconcile}，让判据 2 的 grep 能把它认出来；</li>
 *   <li>✅ SET 子句里<b>只有</b>那两列 + {@code updater}，一个都不多。
 *       🔴 连 {@code update_time} 都没有 —— 这张表<b>没有那一列</b>
 *       （见 {@link cn.enlev.ainb.module.infra.dal.dataobject.metering.AppendOnlyDO}），
 *       写上去会直接报 Unknown column；</li>
 *   <li>✅ WHERE 带 {@code meter_kind='INTENT'}，已经对账过的行不许被再改一次
 *       （否则一份更粗的日志会覆盖掉一份已确认的值）。</li>
 * </ol>
 *
 * <p>🔴 第 3 条有一个<b>运维上的代价，必须知道</b>：正因为已确认的行不会再被改，
 * 「把一次导出失败误判成『当天没人下载』」是<b>不可逆</b>的 ——
 * 那批行的 {@code actual_bytes} 已经是 0，重跑对账只会一条都改不动。
 * 所以「日志到底拿没拿到」这个判断被推到了 {@code FileAccessLogSource} 那一侧，
 * 并且刻意做得<b>偏保守</b>（见 {@code LocalDirFileAccessLogSource} 的类注释：
 * 文件不存在、一行都解析不出来、以及默认配置下的空文件，三种都算「拿不到」）。
 *
 * <h3>🔴 读方法分两批：对账 Job 用的那几个，与账单页用的那四条聚合</h3>
 * 账单的四条聚合（{@link #selectOutTrafficGroups} 一族）是<b>跟着对账页一起加的</b>，
 * 不是提前造好等人来调 —— 提前造的结果只会是「口径猜错了、再改一遍」，
 * 而计量口径改错的代价是账单对不上。现在它们与 §1.9 第三步那张表逐行对得上，
 * 每一条的注释里都写着对应的是哪一行。
 *
 * <p>⚠️ 仍然<b>没有分页</b>：账单是一个月一张、六行，不是列表页。
 * 唯一的行级明细是 {@link #selectListForBillDiff}，它带 {@code limit} 上界并
 * 由调用方在响应头上标出截断（与四个宿主的 Excel 导出同一套做法）。
 *
 * @author 走进新时代
 */
@Mapper
public interface FileUsageLogMapper extends BaseMapperX<FileUsageLogDO> {

    /**
     * 取某一天<b>待对账</b>的意图行
     *
     * <p>🔴 {@code presign_id IS NOT NULL} 是必须的：没有号的意图行压根无法与日志关联，
     * 把它选出来的唯一后果是被回填成 0 —— 那是把「无从对账」误判成「确认没发生」。
     * 目前所有写入点都会带上号（{@code FileServiceImpl#recordPresignIntent}），
     * 但这一条不能靠「目前」：DDL 上 {@code presign_id} 是可空的。
     *
     * <p>走 {@code idx_reconcile (meter_kind, create_time)}。
     *
     * @param from 起始时刻（含）
     * @param to   结束时刻（不含）
     */
    default List<FileUsageLogDO> selectListForReconcile(LocalDateTime from, LocalDateTime to) {
        // ⚠️ 逐个调用、不接返回值：LambdaQueryWrapperX 只重写了一小部分方法的返回类型，
        //    ge / lt / isNotNull / orderByAsc 返回的是父类 LambdaQueryWrapper，接不住
        LambdaQueryWrapperX<FileUsageLogDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(FileUsageLogDO::getMeterKind, FileUsageMeterKindEnum.INTENT.getMeterKind());
        wrapper.isNotNull(FileUsageLogDO::getPresignId);
        wrapper.ge(FileUsageLogDO::getCreateTime, from);
        wrapper.lt(FileUsageLogDO::getCreateTime, to);
        wrapper.orderByAsc(FileUsageLogDO::getId);
        return selectList(wrapper);
    }

    /**
     * 按 presign 号反查流水行 —— 用来把「日志里的号对不上」分成两类
     *
     * <p>🔴 这个区分是孤儿表<b>能不能当安全告警用</b>的关键。对不上有三种可能：
     * ① 这一号我们从来没签发过（= 有人在用不是我们签发的 URL 访问桶，🔴 真告警）；
     * ② 这一号是<b>别的日子</b>签发的（跨天的下载，正常）；
     * ③ 这一号<b>已经对过账</b>了（补跑 / 重跑，正常）。
     * 三种都往孤儿表里塞的话，②③ 会把 ① 淹掉 ——
     * 而一张全是噪音的告警表，下一个人会直接不看了。
     *
     * <p>走 {@code idx_presign}。
     *
     * @param presignIds 待查的号，调用方负责分批（一次别超过几百个）
     */
    default List<FileUsageLogDO> selectListByPresignIds(Collection<String> presignIds) {
        LambdaQueryWrapperX<FileUsageLogDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.in(FileUsageLogDO::getPresignId, presignIds);
        return selectList(wrapper);
    }

    /**
     * 🔴 对账回填 —— 全表唯一的 UPDATE，理由与三条约束见类注释
     *
     * @param id          流水行编号
     * @param actualBytes 日志里的真实字节数。🔴 <b>签发了但日志里没有</b>的那一类填 0，
     *                    不是保留意图值（测试 #35 ③）：意图值是文件总大小，
     *                    而「签了 20 个 URL 只点开 3 个」按意图值收钱就是系统性多收
     * @param updater     写 {@link FileUsageLogDO#UPDATER_RECONCILE_JOB}。
     *                    🔴 这一列正常情况下恒等于 {@code creator}，
     *                    两者不相等的行就是对账动过的行 —— 没有它，判据 2 只能靠 grep 源码守，
     *                    数据本身说不出话
     * @return 实际改动的行数。🔴 <b>0 是正常返回值，不是错误</b>：
     *         WHERE 带 {@code meter_kind='INTENT'}，已经被对过账的行会返回 0。
 *         调用方要把它数进摘要，而不是当成失败重试
     */
    @Update("UPDATE infra_file_usage_log SET actual_bytes = #{actualBytes}, "
            + "meter_kind = 'RECONCILED', updater = #{updater} "
            + "WHERE id = #{id} AND meter_kind = 'INTENT'")
    int reconcileActualBytes(@Param("id") Long id, @Param("actualBytes") Long actualBytes,
                             @Param("updater") String updater);

    // ==========================================================================================
    // 对账页（三合一账单）的四条聚合 + 一条行级明细。
    // 🔴 每一条的口径逐条对应 §1.9 第三步那张表，见类注释「读方法分两批」那一节
    // ==========================================================================================

    /**
     * 四条聚合共用的 SELECT 与 FROM。
     *
     * <p>🔴 抽成常量不是为了少写几行，是为了让「四个维度用的是同一套聚合列」这件事
     * 在源码里只有一处：改一次就四个都改。而每条查询<b>自己的</b>那一段
     * （{@code WHERE} 里的动作与方向）刻意留在各自的注解上 ——
     * 那一段就是出账口径本身，必须能一眼看到、逐个复核，不能被抽走。
     *
     * <p>⚠️ 接口里的字段隐式就是 {@code public static final}，可以直接拼进注解值。
     */
    String BILL_COLUMNS = "SELECT meter_kind AS meterKind, price_snapshot AS priceSnapshot, "
            + "COUNT(*) AS rowCount, COALESCE(SUM(bytes), 0) AS rowBytes, "
            + "COALESCE(SUM(actual_bytes), 0) AS actualBytes, "
            + "COALESCE(SUM(page_count), 0) AS pageCount "
            + "FROM infra_file_usage_log WHERE ";

    /**
     * 四条聚合共用的收尾：结果过滤 + 账期 + 分组。
     *
     * <p>🔴 {@code status = 0} 这一句与 {@code AgentUsageLogMapper#selectUsageSum}
     * 「统计口径含失败与中断的调用」是<b>相反</b>的，两边都对，理由不同：
     * 那边统计的是 token —— 中途取消的请求照样烧掉了厂商的 token，不算就留下一个刷额度的口子；
     * 这边统计的是字节 —— 一次失败的签发压根没发出 URL，对象存储那边也是 0 字节。
     * 把失败的行算进来的表现是<b>我们的账单比客户手上那份 OSS 账单大</b>，
     * 而 §11.14.1 那条不等式对不上时，「多算」比「少算」更难解释。
     *
     * <p>🔴 账期是<b>左闭右开</b>：{@code >= 月初 AND < 次月初}。写成 {@code <= 月末 23:59:59}
     * 会漏掉那一秒里的最后 999 毫秒，而 {@code create_time} 是 {@code datetime(0)} 还是
     * {@code datetime(3)} 取决于建表时的写法 —— 一个只在月末最后一秒出现的差额，没人查得出来。
     */
    String BILL_TAIL = " AND status = 0 AND create_time >= #{from} AND create_time < #{to}"
            + " GROUP BY meter_kind, price_snapshot";

    /**
     * 下行流量的分组用量
     *
     * <p>口径 = §1.9 第三步那张表的第二行：
     * {@code action IN ('DOWNLOAD','PREVIEW') AND direction='OUT'}。
     * 🔴 <b>EXPORT 不在里面</b>，理由见 {@code ResourceTypeEnum#billingDimensionOf} 的注释
     * （它是「一份」的计量锚点，不是按 GB 收钱的维度）。
     */
    @Select(BILL_COLUMNS + "action IN ('DOWNLOAD', 'PREVIEW') AND direction = 'OUT'" + BILL_TAIL)
    List<UsageBillGroup> selectOutTrafficGroups(@Param("from") LocalDateTime from,
                                                @Param("to") LocalDateTime to);

    /**
     * 上行流量的分组用量
     *
     * <p>口径 = {@code action='UPLOAD' AND direction='IN'}（§1.9 第三步第三行）。
     * ⚠️ 含秒传去重命中的 0 字节行 —— 那一行<b>必须存在</b>（§11.1.1（一）），
     * 它对合计没有贡献，但「这次为什么没流量」要能查到。
     */
    @Select(BILL_COLUMNS + "action = 'UPLOAD' AND direction = 'IN'" + BILL_TAIL)
    List<UsageBillGroup> selectInTrafficGroups(@Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    /**
     * 格式转换的分组用量。🔴 用量是 {@code rowCount}（次），不是字节数 ——
     * LibreOffice / Gotenberg 是 CPU 密集型，按字节计费会亏（§1.9 第三步第四行）
     */
    @Select(BILL_COLUMNS + "action = 'CONVERT'" + BILL_TAIL)
    List<UsageBillGroup> selectConvertGroups(@Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to);

    /**
     * OCR / 识别的分组用量。🔴 用量是 {@code pageCount}（页），按页计费（§1.9 第三步第五行）。
     * {@code rowCount} 同时返回，是为了让「6310 页 / 412 次」这种平均每次多少页的核对能做
     */
    @Select(BILL_COLUMNS + "action = 'OCR'" + BILL_TAIL)
    List<UsageBillGroup> selectOcrGroups(@Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to);

    /**
     * 对账差异明细的行集条件 —— {@link #selectListForBillDiff} 与 {@link #selectCountForBillDiff} 共用
     *
     * <p>🔴 抽出来是为了让「明细与聚合取的是同一批行」这件事<b>结构上成立</b>，
     * 而不是靠两处 SQL 长得像。少了这一层，改一处忘另一处的表现是：
     * 页面上的合计是 213.7 GB，导出的明细加起来是 190 GB，
     * 而客户正是拿这份明细去对 OSS 账单的 —— 那一刻我们解释不了差额。
     *
     * <p>⚠️ 条件与 {@link #selectOutTrafficGroups} 里的字面量
     * {@code action IN ('DOWNLOAD','PREVIEW') AND direction='OUT' AND status = 0}
     * 必须逐字一致，由 {@code FileUsageLogMapperBillTest} 用真库断言
     * 「明细的字节合计 == 分组的字节合计」钉住。
     */
    default LambdaQueryWrapperX<FileUsageLogDO> billDiffWrapper(LocalDateTime from, LocalDateTime to) {
        // ⚠️ 逐个调用、不接返回值：LambdaQueryWrapperX 只重写了一小部分方法的返回类型
        LambdaQueryWrapperX<FileUsageLogDO> wrapper = new LambdaQueryWrapperX<>();
        wrapper.in(FileUsageLogDO::getAction,
                List.of(FileUsageActionEnum.DOWNLOAD.getAction(), FileUsageActionEnum.PREVIEW.getAction()));
        wrapper.eq(FileUsageLogDO::getDirection, FileUsageDirectionEnum.OUT.getDirection());
        wrapper.eq(FileUsageLogDO::getStatus, FileUsageLogDO.STATUS_SUCCESS);
        wrapper.ge(FileUsageLogDO::getCreateTime, from);
        wrapper.lt(FileUsageLogDO::getCreateTime, to);
        return wrapper;
    }

    /**
     * 对账差异明细 —— 「你账单上这一笔 213.7 GB 是怎么来的」的逐条回答（§1.9 第五步）
     *
     * <p>🔴 取的是<b>与 {@link #selectOutTrafficGroups} 完全相同的行集</b>，只是不聚合。
     * 这一条是那个页面能不能自证清白的全部：客户拿自己的 OSS 账单来对，
     * 我们必须能展开到 {@code presign_id} 级别 —— 谁签发的、签发给了谁、
     * 日志回填了多少字节、哪几条还是暂估。
     *
     * @param limit 上界。🔴 必须给：一个活跃租户一个月的下载行可以是几十万条，
     *              全捞进内存做导出会把堆吃掉 —— 而导出本来只是页面上的一个按钮。
     *              调用方要拿 {@link #selectCountForBillDiff} 的总数比对，
     *              超过就在响应头与文件名上明确标出被截断了
     */
    default List<FileUsageLogDO> selectListForBillDiff(LocalDateTime from, LocalDateTime to, int limit) {
        LambdaQueryWrapperX<FileUsageLogDO> wrapper = billDiffWrapper(from, to);
        wrapper.orderByAsc(FileUsageLogDO::getId);
        // ⚠️ 这里拼的是 int，不是外部字符串；MP 的 last() 只做原样追加，没有别的口子
        wrapper.last("LIMIT " + limit);
        return selectList(wrapper);
    }

    /**
     * 对账差异明细的<b>总行数</b>（不受 {@code limit} 影响）
     *
     * <p>存在的唯一理由是响应头上那个 {@code X-Export-Total}：只给「导出被截断了」
     * 而不给「一共多少条」，运维就得自己去库里数一遍才知道差多少 ——
     * 而四个宿主的 Excel 导出（{@code QlzgExtColumnExporter}）已经是三个头一起给的，
     * 少一个会让前端 {@code exportExcel.ts} 那套统一处理走进没测过的分支。
     */
    default Long selectCountForBillDiff(LocalDateTime from, LocalDateTime to) {
        return selectCount(billDiffWrapper(from, to));
    }

}
