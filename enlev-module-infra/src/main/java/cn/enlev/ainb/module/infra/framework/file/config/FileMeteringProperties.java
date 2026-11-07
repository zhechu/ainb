package cn.enlev.ainb.module.infra.framework.file.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 文件计量与对账的配置 —— 前缀 {@code enlev.infra.file-metering}
 *
 * <h3>🔴 三个键全都<b>可以给默认值</b>，这与 prod 的口令纪律不冲突</h3>
 * 口令没有默认值是因为「漏配就该起不来」；这里反过来 ——
 * 「没配日志源」是一个<b>合法</b>部署形态（非 S3 存储的下行全是 RELAY 实测，压根不需要对账），
 * 让它启动失败等于要求私有化单机客户去配一个对他们毫无意义的东西。
 * 代价是「S3 部署漏配」会静默地一直按意图值暂估，所以
 * {@code NoopFileAccessLogSource} 每次都把原因写进对账摘要，判据 5 的监控指标在这种情况下恒为 0。
 *
 * @author 走进新时代
 */
@ConfigurationProperties(prefix = "enlev.infra.file-metering")
@Data
public class FileMeteringProperties {

    /**
     * 规范化后的访问日志目录
     *
     * <p>留空 = 未配置，对账 Job 每次返回「拿不到」，意图行保持 INTENT、账单标「暂估」。
     * 🔴 这个目录里的文件是<b>收费依据的来源</b>，部署上要与 {@code enlev.agent.doc.root-path}
     * 一样当成受控路径（谁能往里写，谁就能改账单）
     */
    private String accessLogDir = "";

    /**
     * 文件名模板，{@code {day}} 会被替换成 {@code yyyy-MM-dd}
     *
     * <p>🔴 刻意不支持通配：「文件在不在」是区分「拿不到」与「确认没人下载」的判据，
     * 而通配会让这个判据变糊。分片导出请在脚本里 {@code cat part-* > 当天.jsonl}
     */
    private String accessLogFilePattern = "{day}-access.jsonl";

    /**
     * 空日志文件是否算「这一天确实没人下载」
     *
     * <p>🔴 默认 <b>false</b>。0 字节的文件既可能是导出失败、也可能是真的没人下载，
     * 而两者的处置<b>相反</b>且后者<b>不可逆</b>（对账会把 {@code actual_bytes} 清零并置 RECONCILED，
     * 那个 UPDATE 的 WHERE 带 {@code meter_kind='INTENT'}，已确认的行不会再被改一次）。
     * 只有在「导出脚本一定会在非空日写出内容、且失败时压根不建文件」这个前提被确认之后，
     * 才可以把它打开
     */
    private boolean emptyLogMeansQuietDay = false;

}
