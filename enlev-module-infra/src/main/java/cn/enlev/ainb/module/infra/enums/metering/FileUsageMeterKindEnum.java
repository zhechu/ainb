package cn.enlev.ainb.module.infra.enums.metering;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 计量方式：{@code infra_file_usage_log.meter_kind}。
 *
 * <h3>🔴 这一列存在的理由：presign 记的是「意图」，不是「完成」</h3>
 * 签发了一个下载 URL 之后，应用侧<b>永远看不到实际传了多少字节</b>——用户可能没点、
 * 点了可能中途断、可能只用 Range 取了前 1 MB。字节走的是对象存储到客户端那条路，
 * 根本不经过平台（方案 §1.9 坑 P1，三轮要求 5 的直接后果）。
 *
 * <p>所以 DDL 里是<b>两个数列成对</b>：{@code bytes}（意图值）与 {@code actual_bytes}（对账值）。
 * 这一列说明「这一行的字节数该怎么读」：
 *
 * <table border="1">
 *   <caption>出账口径</caption>
 *   <tr><th>取值</th><th>字节数从哪来</th><th>可信度</th></tr>
 *   <tr><td>{@link #INTENT}</td><td>{@code infra_file.size}，签发那一刻的登记值</td><td>暂估，T+1 被对账 Job 回填</td></tr>
 *   <tr><td>{@link #RELAY}</td><td>{@code CountingInputStream} 在写出循环里累加</td><td>🔴 即时精确，<b>反而不需要对账</b></td></tr>
 *   <tr><td>{@link #RECONCILED}</td><td>OSS 访问日志按 {@code presign_id} 关联回来的 bytes sent</td><td>权威值，出账以此为准</td></tr>
 * </table>
 *
 * <p>🔴 一个反直觉的结论（§1.9 第四步）：<b>过堆路径的计量比直下更准。</b>
 * 私有化客户用本地磁盘 / FTP 时下行流量全是 {@link #RELAY}，一分钱对账都不用做。
 * 这构成了一个诚实的取舍——要实时精确就得中转，要不中转就得接受 T+1 对账。
 * 方案选后者，因为流量的量级只有 ¥22.8/年（§1.9 第六步），不值这个中转成本。
 *
 * <h3>🔴 出账时必须把两个数分开报</h3>
 * {@code SUM(bytes WHERE meter_kind='INTENT')} 与 {@code SUM(actual_bytes WHERE meter_kind='RECONCILED')}
 * 是两个数，账单上要分别标「暂估」与「已对账」，未对账比例还要给出来（§11.14.1 判据 5：
 * T-2 日之前的 INTENT 行，RECONCILED 比例必须 ≥ 95%）。
 * <b>谁把这两个数混成一个，谁的账单就一定对不上客户自己手上那份 OSS 账单</b>——
 * 而那份账单是客户唯一信的东西，也是我们唯一无法辩驳的东西。
 *
 * <h3>⚠️ 取值名与方案 D19 不一致，这里以 DDL 为准</h3>
 * 方案 §19.2 的 D19 写的是「回填成 {@code 'ACTUAL'}」，而 §1.9 的 DDL 与 §11.14.1 写的是
 * {@code 'RECONCILED'}。§11.14.1 纪律 5 已经把话说死了：「列名与取值以 §1.9 的 DDL 和枚举为
 * 唯一事实源，本文表格跟着代码改」。V4 就是栽在「同一张表写了两份、谁也不是权威」上，
 * 所以这里不再重复那个错误——取 {@code RECONCILED}，D19 那处按纪律 5 跟着代码改。
 *
 * @author 走进新时代
 */
@Getter
@AllArgsConstructor
public enum FileUsageMeterKindEnum {

    /** 签发意图值（presign 直下）。{@code actual_bytes} 此时为 NULL，账单上标「暂估」 */
    INTENT("INTENT", "签发意图"),

    /**
     * 服务端<b>自己核实</b>出来的值，当场就是准的，🔴 不需要对账
     *
     * <p>两种来路，判据是同一个（「这个数是不是服务端自己量的」）：
     * <ul>
     *   <li>过堆下载 / 中转上传：{@code CountingInputStream} 在写出循环里累加；</li>
     *   <li>直传确认：客户端 PUT 完之后，服务端 {@code HEAD} 对象存储取真实 size
     *       （{@code confirm-upload}）。字节虽然没过堆，但数是服务端量的。</li>
     * </ul>
     *
     * <p>⚠️ 全平台的过堆路径只剩公章图 / 签名图一条（§14.4），所以本取值<b>主要</b>由直传确认产生。
     */
    RELAY("RELAY", "服务端核实"),

    /** 已由对象存储访问日志对账回填。🔴 出账以它为准 */
    RECONCILED("RECONCILED", "已对账"),
    ;

    private final String meterKind;
    private final String description;

    /**
     * 是否还需要对账
     *
     * <p>对账 Job 扫的就是 {@code meter_kind='INTENT'} 的行（DDL 上的 {@code idx_reconcile}
     * 索引就是为它建的）。{@link #RELAY} 不在扫描范围内——它的字节数当场就是准的，
     * 拿去对账只会用一份更粗的日志覆盖掉一份更准的实测值。
     */
    public boolean needsReconcile() {
        return this == INTENT;
    }

    /**
     * 反查
     *
     * @return 认不出来返回 {@code null}。🔴 不兜底到 {@link #INTENT}：
     *         兜底会让一行实测准确的 {@code RELAY} 流水被当成待对账，
     *         而对账 Job 会用一份更粗的对象存储日志去覆盖它。
     */
    public static FileUsageMeterKindEnum of(String meterKind) {
        for (FileUsageMeterKindEnum item : values()) {
            if (item.meterKind.equals(meterKind)) {
                return item;
            }
        }
        return null;
    }

}
