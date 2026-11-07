package cn.enlev.ainb.module.infra.service.metering;

import java.time.LocalDate;

/**
 * 「没有配日志源」时的实现 —— 恒返回<b>拿不到</b>
 *
 * <h3>🔴 它存在的理由是「不配置是一个合法部署形态」</h3>
 * 对账需要客户在对象存储那边开访问日志、并把它按天导到本机能读到的目录。
 * 私有化单机部署（LOCAL / FTP / SFTP 存储）压根没有对象存储，这一步无从谈起；
 * 而那种部署的下行流量<b>全是 RELAY</b>（过堆实测），本来就不需要对账。
 * 让「没配」直接导致启动失败，等于要求那一类客户去配一个对他们毫无意义的东西。
 *
 * <h3>⚠️ 但它不能<b>静默</b></h3>
 * 对 S3 部署来说，没配日志源的后果是 {@code actual_bytes} 永远 NULL、
 * 账单永远「暂估」，而<b>暂估的是意图值 = 文件总大小</b> —— 客户签发了 20 个 URL 只点开 3 个，
 * 账单按 20 个算。这是一个<b>系统性多收钱</b>的状态，而且全程无异常。
 * 所以 {@link #pull} 每次都把原因写进返回值，由对账摘要与 WARN 把它带到运维眼前；
 * 判据 5（T-2 的 RECONCILED 比例 ≥ 95%）在这种情况下恒为 0，正是它该报警的时候。
 *
 * <p>🔴 这里<b>刻意不打日志</b>：这个类每天被调一次，而「为什么没配」这句话
 * 由调用方（对账服务）连同当天的意图行数一起说，信息量比在这里干说一句大得多。
 *
 * @author 走进新时代
 */
public class NoopFileAccessLogSource implements FileAccessLogSource {

    /**
     * 未配置的原因 —— 会原样出现在对账摘要里，所以要写清「配哪个键」
     */
    static final String REASON = "未配置对象存储访问日志源（enlev.infra.file-metering.access-log-dir 为空）："
            + "下行流量的 actual_bytes 无从回填，意图行会一直保持 INTENT，账单上按意图值标「暂估」。"
            + "非 S3 存储（LOCAL / FTP / SFTP / DB）本来就不需要对账——它们的下行全是 RELAY 实测；"
            + "S3 部署要消掉这条暂估，请在对象存储侧开访问日志并按天导出成 JSONL";

    @Override
    public Pull pull(LocalDate day) {
        return Pull.unavailable(REASON);
    }

}
