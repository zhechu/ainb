package cn.enlev.ainb.module.infra.controller.admin.metering.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 计量对账页（§1.9 第五步那张 mockup）的完整返回
 *
 * <h3>🔴 这一页的全部价值是「客户不必相信我们」</h3>
 * 所以每一个数都带着三个东西一起返回：它出自哪张表（{@code MeteringBillLineVO#source}）、
 * 它按哪个单价算的（{@code priceSnapshots}）、它有没有对过账（{@code reconciled}）。
 * 少了任何一样，客户拿自己的 OSS 账单来对的时候，我们能给的只有一句「系统统计的」。
 *
 * <h3>🔴 {@link #totalComplete} 为 {@code false} 时，界面上<b>必须</b>把这件事说出来</h3>
 * 合计只加得到「算得出金额」的那些行。算不出的行用量照列、金额留空，
 * 于是合计是一个<b>不完整</b>的数。把它当完整合计显示，客户会按它付款 ——
 * 而这个错在月底才会以「少收了一整项」的形式出现，没有任何一处报错。
 *
 * @author 走进新时代
 */
@Schema(description = "管理后台 - 计量对账 - 账单 Response VO")
@Data
public class MeteringBillRespVO {

    @Schema(description = "账期，形如 2026-11", requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-11")
    private String period;

    /**
     * 账期起点（含）
     */
    @Schema(description = "账期起点（含）", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime periodFrom;

    /**
     * 🔴 账期终点（<b>不含</b>）
     *
     * <p>刻意返回「不含」的那一端，而不是「月末最后一天 23:59:59」：
     * 后者会漏掉那一秒里的最后 999 毫秒，且 {@code datetime(0)} 与 {@code datetime(3)}
     * 两种建表写法下含义不同。前端要显示「2026-11-01 ~ 2026-11-30」就自己减一天，
     * 但<b>不要</b>拿这个值当过滤条件的上界 —— 直接原样传给后端就是对的。
     */
    @Schema(description = "账期终点（不含）", requiredMode = Schema.RequiredMode.REQUIRED)
    private LocalDateTime periodTo;

    /**
     * 🔴 固定 6 行，顺序也固定：存储量、下行流量、上行流量、格式转换、文字识别、AI Token
     *
     * <p>顺序与 §1.9 第三步那张表一致（TOKEN 是那张表之外、由 {@code agent_usage_log} 提供的第六项）。
     * 一行<b>不会</b>因为「本期没有用量」而消失 —— 一个消失的行与一个 0 的行是两回事：
     * 前者读起来像「这项没统计」，后者读起来像「这项统计了，是 0」。
     * BZ-04 要求 M0 阶段账单是「token ¥0 + 其他 ¥X」，前提就是 TOKEN 那一行必须在。
     */
    @Schema(description = "账单行，固定 6 行、顺序固定", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<MeteringBillLineVO> lines;

    @Schema(description = "合计金额（只含有单价的那些行）", example = "105.10")
    private BigDecimal totalAmount;

    /**
     * 🔴 合计是否已经涵盖全部六项。{@code false} ⇔ {@link #incompleteLines} 非空
     *
     * <p>⚠️ MVP 阶段它<b>恒为 false</b>：TOKEN 那一行的数在 {@code agent_usage_log} 里，
     * 而 infra 不能反向依赖 agent（依赖方向是 agent → infra）。前端必须自己去
     * {@code /agent/usage/summary} 取那一项、加进合计，并且把这件事显示出来 ——
     * 一个「恒为 false」的标记不是噪音，它正是「这个合计不是全部」的常驻提醒。
     */
    @Schema(description = "合计是否完整（false = 有行算不出金额，合计不含它们）",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
    private Boolean totalComplete;

    /**
     * 算不出金额的那些行，每条带<b>具体原因</b>
     *
     * <p>🔴 与「金额为 0」严格区分（理由见 {@code MeteringBillLineVO} 的类注释）。
     * 三种来路：① 没有单价快照；② 单价快照只覆盖本行的一部分用量；
     * ③ 数压根不在本模块（TOKEN）。界面要逐条显示，不能只显示一个「合计不完整」。
     */
    @Schema(description = "算不出金额的行及原因（这些行不进合计）", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<String> incompleteLines;

    /**
     * 存储量的采样自检
     *
     * <p>🔴 这一项<b>必须</b>返回，哪怕一切正常。{@code sampled_days < 当月天数}
     * 意味着 {@code StorageSnapshotJob} 漏跑了，而漏跑与「这个月真的没存东西」
     * 在数据上无法区分（{@code StorageSnapshotDO#getSampledDays()} 的注释）——
     * 后者几乎不会发生，前者一定会发生。
     */
    @Schema(description = "存储量的采样自检", requiredMode = Schema.RequiredMode.REQUIRED)
    private StorageSelfCheck storage;

    /**
     * 关联不回计量流水的访问日志条数（安全告警）
     *
     * <p>🔴 <b>永远不折进金额</b>。这些行意味着「有人在用不是我们签发的 URL 访问桶」，
     * 把它算成流量费等于向客户收取一次可能的入侵 —— 而客户看到的只是一笔说不清来源的钱。
     * 它在页面上是一行红字告警，不是一行账单。
     */
    @Schema(description = "孤儿访问日志条数（安全告警，不计入金额）", example = "0")
    private Long orphanCount;

    @Schema(description = "孤儿访问日志的说明", example = "本期没有关联不回计量流水的访问")
    private String orphanNote;

    /**
     * 🔴 刻意<b>不</b>作为账单行的维度，及理由
     *
     * <p>写在返回里而不是只写在注释里：界面上要能回答「导出报告怎么不收钱」，
     * 而一个只存在于 Java 注释里的答案，客户看不到、下一个改前端的人也看不到。
     * 目前两条：{@code FILE_COUNT}（是防护上限，不是钱）与 {@code EXPORT}（按份收费是商业模式，
     * 不是计量维度；它的字节真正出去时记的是 DOWNLOAD）。
     */
    @Schema(description = "刻意不作为账单行的维度及理由", requiredMode = Schema.RequiredMode.REQUIRED)
    private List<String> excludedNotes;

    /**
     * 「按项目分摊」按钮不可用的原因；{@code null} 表示可用
     *
     * <p>🔴 不可用就<b>说清楚为什么</b>，不要渲染成一个点了没反应的按钮 ——
     * 那是 §11.14.1 与 I6-f 共同的那条纪律：「关掉的功能要自己说清楚关掉了」。
     * 项目分摊需要 {@code biz_id} 归因，而中转下载那条路由是匿名的（服务端无从知道这次下载
     * 属于哪个项目），编一个归因会把「一次公章图的渲染」记到某个随机的项目头上。
     */
    @Schema(description = "「按项目分摊」不可用的原因；null = 可用",
            example = "按项目分摊需要 biz_id 归因，中转下载与存量文件都没有，本期不提供")
    private String projectAllocationBlockReason;

    /**
     * 「按部门分摊」按钮不可用的原因；{@code null} 表示可用
     *
     * <p>{@code infra_storage_snapshot.by_dept} 在 I0 阶段恒为 NULL（刻意留空，
     * 见 {@code StorageSnapshotDO#getByDept()} 的注释），信创客户的内部结算要等埋点补齐。
     */
    @Schema(description = "「按部门分摊」不可用的原因；null = 可用",
            example = "部门归因列 by_dept 尚未开始回填（需要上传埋点齐全），本期不提供")
    private String deptAllocationBlockReason;

    /**
     * 存储量的采样自检
     *
     * <h3>为什么单独成一个对象，而不是塞进存储那一行的 {@code note}</h3>
     * 它是<b>可判定</b>的：{@code sampledDays == daysInMonth} 就是齐的，否则就是漏跑了。
     * 写成一句中文说明的话，前端只能整段显示，而运维想知道「到底缺几天」还得自己数。
     * 结构化返回，界面上就能直接给出「缺 8 天」和「按已采样天数折算」这两个动作。
     */
    @Schema(description = "管理后台 - 计量对账 - 存储采样自检 VO")
    @Data
    public static class StorageSelfCheck {

        /**
         * {@code infra_storage_snapshot} 里<b>没有</b>这个月的行。
         *
         * <p>🔴 与「有行但采样天数为 0」不同：前者说明 {@code StorageSnapshotJob} 从来没跑过
         * （而 {@code infra_job} 里插一行<b>不会</b>让它跑起来，见 {@code JobSchedulerSyncRunner}），
         * 后者说明跑了但库里一个文件都没有。两种都表现为「存储费 ¥0」，
         * 但只有一种是故障 —— 分不出来就没法判断该不该出账。
         */
        @Schema(description = "本月快照行是否存在（false = Job 从未跑过或本租户本月无行）",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "true")
        private Boolean exists;

        @Schema(description = "已采样天数", example = "23")
        private Integer sampledDays;

        @Schema(description = "当月应有天数", example = "30")
        private Integer daysInMonth;

        @Schema(description = "最后一次采样对应的自然日", example = "2026-11-23")
        private LocalDate lastSampledDate;

        /**
         * 月末最后一天的字节数与文件数。🔴 <b>不参与计费</b>，只供展示与趋势对比
         * （{@code StorageSnapshotDO#getTotalBytes()} 的注释）
         */
        @Schema(description = "最后一次采样时的总字节数（不参与计费）", example = "1073741824")
        private Long totalBytes;

        @Schema(description = "最后一次采样时的文件数（不参与计费）", example = "312")
        private Long fileCount;

        @Schema(description = "GB·月（计费口径就是它）", example = "0.83")
        private BigDecimal totalGbMonth;
    }

}
