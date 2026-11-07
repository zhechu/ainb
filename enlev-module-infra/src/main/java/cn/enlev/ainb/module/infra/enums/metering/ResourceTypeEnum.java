package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 配额资源类型：{@code infra_resource_quota.resource_type}。
 *
 * <h3>🔴 这七个就是方案 §10.8 的全部计费维度，一个不多一个不少</h3>
 * <table border="1">
 *   <caption>维度与量级（§1.9 第六步）</caption>
 *   <tr><th>取值</th><th>口径</th><th>为什么单独计</th></tr>
 *   <tr><td>{@link #STORAGE_GB}</td><td>GB·月</td><td>🔴 <b>这才是私有化客户唯一真正持续的费用</b>。报告保留 30 年是长期负债，单家 T1 约 1.1 TB</td></tr>
 *   <tr><td>{@link #TRAFFIC_OUT_GB}</td><td>GB</td><td>必须计量，但🔴 <b>不是必须靠它挣钱</b>——单家 T1 全年只有 ¥22.8，是贡献毛利的 0.08%</td></tr>
 *   <tr><td>{@link #TRAFFIC_IN_GB}</td><td>GB</td><td>资料原件回传，约 +¥15/年</td></tr>
 *   <tr><td>{@link #CONVERT_COUNT}</td><td>次</td><td>🔴 <b>按次不按字节</b>：LibreOffice / Gotenberg 是 CPU 密集型，100 页转一次的成本远高于 1 页转 100 次</td></tr>
 *   <tr><td>{@link #OCR_COUNT}</td><td>页</td><td>按页，且含 token 成本，与 agent_usage_log 联合出账但不重复计费</td></tr>
 *   <tr><td>{@link #TOKEN}</td><td>token</td><td>🔴 直接复用 agent_usage_log 的数，<b>不重复埋点</b>；熔断挂在它上面而不是流量上</td></tr>
 *   <tr><td>{@link #FILE_COUNT}</td><td>个</td><td>文件数上限，防单租户把对象存储的 list 操作拖垮</td></tr>
 * </table>
 *
 * <h3>🔴 quota_used 是「闸」的累计，不是账单</h3>
 * 账单读的是 {@code infra_file_usage_log.bytes} / {@code actual_bytes}（原始字节，一分不差），
 * 本表的 {@code quota_used} 只服务于「有没有超额」这一个判断。所以 {@link #toQuotaUnits} 对
 * 以 GB 计的维度<b>向上取整</b>：
 * <ul>
 *   <li>向下取整的话，1 KB 的小文件累计成 0.0000 GB，<b>成千上万次小上传一分钱配额都不占</b>——
 *       闸形同虚设，而这是静默的；</li>
 *   <li>向上取整的代价只是「闸比真实用量略早触发」。宁可早告警，不可不告警。</li>
 * </ul>
 * ⚠️ 反过来说：<b>绝不能拿 quota_used 出账</b>。它是 4 位小数的近似累计，
 * 拿它算钱会与客户的 OSS 账单对不上，而那份账单是客户唯一信的东西。
 *
 * <h3>🔴 存量（stock）与流量（flow）的区分不是学术问题，是两种互斥的写法</h3>
 * {@link #isStock()} 为 true 的两个维度（存储量、文件数）描述的是「此刻占着多少」，
 * 用量必须由定期采样<b>写绝对值</b>；为 false 的五个描述的是「这段时间发生了多少」，
 * 用量必须<b>累加</b>。把两者弄反的后果都是静默的错账：
 * <ul>
 *   <li>存量按累加算 —— 同一个文件被上传三次就收三份存储费，而删掉文件永远不会让配额降下来；</li>
 *   <li>流量按绝对值算 —— 只记得到当天最后一次下载的量，前面几万次全部消失。</li>
 * </ul>
 * 所以这两个属性写在枚举上、而不是留给调用方决定：调用方决定就一定会有人决定错。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum ResourceTypeEnum {

    /** 存储量，GB·月。🔴 必须由每日 Job 采样积分，月末单点采样可被「1 号传 1 TB、30 号删掉」规避 */
    STORAGE_GB("STORAGE_GB", "存储量", "GB", true, true, QuotaPeriodTypeEnum.MONTH),

    /** 下行流量 */
    TRAFFIC_OUT_GB("TRAFFIC_OUT_GB", "下行流量", "GB", true, false, QuotaPeriodTypeEnum.MONTH),

    /** 上行流量 */
    TRAFFIC_IN_GB("TRAFFIC_IN_GB", "上行流量", "GB", true, false, QuotaPeriodTypeEnum.MONTH),

    /** 格式转换次数 */
    CONVERT_COUNT("CONVERT_COUNT", "格式转换", "次", false, false, QuotaPeriodTypeEnum.MONTH),

    /** OCR / 识别页数 */
    OCR_COUNT("OCR_COUNT", "文字识别", "页", false, false, QuotaPeriodTypeEnum.MONTH),

    /** AI token。🔴 数值来自 agent_usage_log，本表只累计不重复埋点 */
    TOKEN("TOKEN", "AI Token", "token", false, false, QuotaPeriodTypeEnum.MONTH),

    /**
     * 文件个数
     *
     * 🔴 存量、且周期是 TOTAL 而不是 MONTH：它是「文件数上限」这道防护
     * （防单租户把对象存储的 list 操作拖垮），关心的是此刻有多少个文件，
     * 按月重置的话，一个存了 30 年档案的租户每个月初都会重新获得一次灌满的机会。
     */
    FILE_COUNT("FILE_COUNT", "文件数", "个", false, true, QuotaPeriodTypeEnum.TOTAL),
    ;

    /** 1 GB 的字节数。🔴 按 1024^3（GiB）而不是 10^9：与对象存储厂商的计费口径一致 */
    private static final BigDecimal BYTES_PER_GB = BigDecimal.valueOf(1024L * 1024L * 1024L);

    /**
     * {@code quota_used} 的小数位数，与 DDL 的 {@code decimal(20,4)} 对齐。
     *
     * <p>4 位小数在 GB 口径下约等于 105 KB 的粒度——对「闸」够用，对账单不够用，
     * 这正是上面「绝不能拿 quota_used 出账」那条的量化依据。
     */
    private static final int QUOTA_SCALE = 4;

    private final String resourceType;
    private final String description;

    /** 计量单位，出账展示用（DDL 的 {@code unit} 列） */
    private final String unit;

    /**
     * 传入的原始量是否以「字节」为单位
     *
     * <p>true 的三个维度（存储与上下行流量）调用方手里是字节数，落库前要换成 GB；
     * false 的四个维度调用方手里已经是「次 / 页 / token / 个」，原样落库。
     */
    private final boolean byteDenominated;

    /**
     * 是否是存量（写绝对值），而不是流量（累加）
     *
     * @see ResourceTypeEnum 类注释里「存量与流量」那一节
     */
    private final boolean stock;

    /**
     * 默认计入哪个周期
     *
     * <p>🔴 写在枚举上而不是让调用方传：传错周期不会报错，只会让用量落进另一个桶里，
     * 表现是「这个月的配额怎么一点没动」——而账单是对的，闸是空的。
     */
    private final QuotaPeriodTypeEnum defaultPeriodType;

    /**
     * 把调用方给的原始量换算成 {@code quota_used} 的单位
     *
     * @param rawAmount 字节数（{@link #byteDenominated} 为 true 时），或次数 / 页数 / token 数
     * @return 落库用的量，负数一律按 0 处理
     */
    public BigDecimal toQuotaUnits(long rawAmount) {
        if (rawAmount <= 0) {
            return BigDecimal.ZERO;
        }
        if (!byteDenominated) {
            return BigDecimal.valueOf(rawAmount).setScale(QUOTA_SCALE, RoundingMode.CEILING);
        }
        return BigDecimal.valueOf(rawAmount).divide(BYTES_PER_GB, QUOTA_SCALE, RoundingMode.CEILING);
    }

    public static ResourceTypeEnum of(String resourceType) {
        for (ResourceTypeEnum item : values()) {
            if (item.resourceType.equals(resourceType)) {
                return item;
            }
        }
        return null;
    }

    /**
     * 一行计量流水该记到哪个计费维度上
     *
     * <h3>为什么这个映射写在枚举上，不写在 SQL 里、也不写在出账代码里</h3>
     * 它是「动作 + 方向」到「钱」的<b>唯一</b>一处翻译。写成 SQL 的 {@code WHERE action IN (...)}
     * 就出现了第二份拷贝（写入时按维度取单价、读取时按动作聚合，两边各自维护），
     * 而两份拷贝漂移的表现是<b>账单少一块且不报错</b>：
     * 取单价时认为这一行属于 A 维度、聚合时把它算进 B 维度，于是 A 有钱没量、B 有量没钱。
     *
     * <p>🔴 对 {@link FileUsageActionEnum} 做<b>穷尽</b> switch、刻意不写 {@code default}：
     * 哪天有人往那个枚举里加一个动作而忘了这里，编译期就报错。
     * 写成 {@code default -> null} 的话，新动作会安安静静地<b>不进任何维度</b> ——
     * 而 {@code FileUsageActionEnum} 的类注释已经把这条列为判据 6：
     * 「新增一个取值必须同时出现在采集点表里，因为每个动作都要单独定价」。
     *
     * @return {@code null} 表示这一行<b>不产生账单行</b>（不是「未定价」，是压根不计费）。
     *         三种情况：动作未知、方向与动作不匹配、以及 {@link FileUsageActionEnum#EXPORT}。
     *         <p>🔴 EXPORT 这一条最容易被当成漏写，所以把理由写在这里：它的字节确实出了平台
     *         （{@code direction='OUT'}），但 §1.9 第三步那张计量口径表只给了 5 个维度，
     *         下行流量的采集点写死是 {@code action IN ('DOWNLOAD','PREVIEW')}，EXPORT 不在里面。
     *         {@link FileUsageActionEnum#CONVERT} 注释里那句「产物字节已由 EXPORT 计过」说的是
     *         EXPORT 乃<b>「一份」的计量锚点</b>，不是说它按 GB 收钱 —— 真正发给委托方的那一次传输
     *         走 {@code presign-get} 或过堆下载，两者都记 {@code DOWNLOAD}，那一行才是下行流量。
     *         <p>⚠️ 于是「导出了 20 份报告」在账单上体现为：20 行 EXPORT（可数、可查、不计费）
     *         + 若干行 DOWNLOAD（计下行流量）+ 存储量里多出的产物字节。
     *         <b>按份收费是商业模式（§1.9 第六步结论 1），不是计量维度</b> ——
     *         七个维度里没有「报告份数」，也不该在这里凭空发明一个。
     */
    public static ResourceTypeEnum billingDimensionOf(FileUsageActionEnum action,
                                                      FileUsageDirectionEnum direction) {
        if (action == null || direction == null) {
            return null;
        }
        return switch (action) {
            // 上行流量 = action='UPLOAD' AND direction='IN'（§1.9 第三步）
            case UPLOAD -> direction == FileUsageDirectionEnum.IN ? TRAFFIC_IN_GB : null;
            // 下行流量 = action IN ('DOWNLOAD','PREVIEW') AND direction='OUT'（§1.9 第三步）
            case DOWNLOAD, PREVIEW -> direction == FileUsageDirectionEnum.OUT ? TRAFFIC_OUT_GB : null;
            // 这两个动作发生在平台内部，direction 恒为 NA；出账口径只按 action 聚合，
            // 所以这里也不拿 direction 当条件 —— 与读取侧的 SQL 保持同一个判据
            case CONVERT -> CONVERT_COUNT;
            case OCR -> OCR_COUNT;
            case EXPORT -> null;
        };
    }

}
