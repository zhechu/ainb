package cn.enlev.ainb.module.infra.service.metering;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 对象存储访问日志的来源 —— 对账 Job 的<b>唯一</b>输入（方案 §1.9 第三步之二 ①）
 *
 * <h3>🔴 为什么是一个 SPI，而不是直接写一个「读 OSS 日志」的实现</h3>
 * 各家对象存储的访问日志格式<b>互不相同</b>，而且都会变：阿里云 OSS 是空格分隔的文本、
 * 腾讯云 COS 是 CSV、AWS S3 server access logging 是带引号的空格分隔、MinIO 走 audit webhook 出 JSON。
 * 在本仓里挑一家写死，等于把「客户换了存储」变成「对账静默失效」——
 * 而失效的表现是 {@code actual_bytes} 永远 NULL、账单永远「暂估」，<b>不报错</b>。
 *
 * <p>所以这里只定契约：<b>把某一天的下行访问记录规范化成 {@link Entry}</b>。
 * 规范化那一步（把厂商日志转成 JSONL）留给部署侧的一个脚本，
 * 它比在 Java 里维护四家解析器更容易被运维验证 —— 运维能 {@code head} 一眼那个文件，
 * 但看不出「解析器有没有认对第 17 列」。
 *
 * <h3>🔴 {@link Pull#available()} 与「条目为空」必须能区分，这是本接口最重要的一条</h3>
 * 两者的下游处置<b>完全相反</b>，而且其中一个是<b>不可逆</b>的：
 * <ul>
 *   <li><b>拿不到日志</b>（{@code available=false}）→ 意图行<b>原样保持 INTENT</b>，账单标「暂估」。
 *       可逆：日志到位后重跑一次就对上了。</li>
 *   <li><b>日志拿到了、里面没有这一条</b>（{@code available=true} 且无匹配）→
 *       {@code actual_bytes} 回填 <b>0</b> 并置 RECONCILED（测试 #35 ③：
 *       「签发了但没人下载」）。🔴 <b>不可逆</b>：对账 UPDATE 的 WHERE 带
 *       {@code meter_kind='INTENT'}，已确认的行不会再被改一次
 *       （{@code FileUsageLogMapper} 的类注释里那条规则），
 *       所以「把一次导出失败误判成『真的没人下载』」会把一整天的下行流量清零且无法重跑修回。</li>
 * </ul>
 *
 * <p>于是判据落在<b>文件在不在</b>上：{@code LocalDirFileAccessLogSource} 找不到当天的文件
 * 就是 {@code available=false}；找到了、但一行都没有，就是 {@code available=true} + 空列表
 * （= 运维断言「这一天确实没人下载」）。这个区分不是实现细节，是<b>责任划分</b>。
 *
 * @author 走进新时代
 */
public interface FileAccessLogSource {

    /**
     * 拉某一天的下行访问记录
     *
     * <p>🔴 实现<b>不许抛异常</b>来表示「拿不到」：拉日志要读外部目录 / 外部服务，
     * 而它跑在凌晨三点的定时任务里，一次抛异常会让整天的对账停摆且只在 job_log 里留一行栈。
     * 拿不到就返回 {@link Pull#unavailable(String)}，把原因写清楚 ——
     * 那句话会进对账摘要，是运维唯一能看见的东西。
     *
     * @param day 要拉的自然日（对账的是<b>已经过完</b>的那一天，见 {@code FileUsageReconcileJob}）
     * @return 拉取结果，恒不为 null
     */
    Pull pull(LocalDate day);

    /**
     * 一条下行访问记录
     *
     * @param presignId  我们塞进签名 URL 的那个号。🔴 <b>可空</b> —— 空意味着这次访问
     *                   不是我们签发的（公开桶、桶策略被人改过、或者有人拿到了永久 URL），
     *                   对账侧会把它落成一行孤儿（§1.9 第三步之二 ④），那是<b>安全告警</b>而不是脏数据
     * @param objectKey  对象键，对应 {@code infra_file.path}。孤儿行靠它反查租户归属
     * @param bytes      本次实际发出的字节数（Range 请求时小于对象总大小）。
     *                   🔴 约定<b>恒 ≥ 0</b>：日志里出现负数只可能是导出脚本解析错位，
     *                   而一条负值会在按号求和时<b>抵掉</b>同一天里真实的流量。
     *                   实现侧要在解析时就夹掉（{@code LocalDirFileAccessLogSource} 的
     *                   {@code nonNegative} 就是干这个的），不要指望对账那一侧能看出来
     * @param httpStatus 日志里的状态码，可空。🔴 非 2xx 的行<b>不计入</b>字节数
     *                   （403 / 404 一个字节都没发出去），但会被数进摘要，
     *                   因为「一批 403」正是签名 URL 过期后被继续转发的样子
     * @param logTime    请求时间，可空（有的厂商日志导出来就没这一列）
     * @param sourceFile 来自哪个日志文件，排查用
     * @param rawLine    原始行，落进孤儿表的 {@code raw_line}。🔴 关联不上的行
     *                   30 天后要还能回答「当时日志上到底写了什么」
     */
    record Entry(String presignId, String objectKey, long bytes, Integer httpStatus,
                 LocalDateTime logTime, String sourceFile, String rawLine) {

        /**
         * 🔴 只有 2xx 才算真的发出了字节
         *
         * <p>把 403 / 404 的 {@code bytes_sent} 也算进去，账单会比客户手上那份 OSS 账单<b>大</b>，
         * 而 §11.14.1 的最后那句话是「三个数对不上时，先怀疑我们自己」——
         * 一个我们自己造出来的差额会把这条纪律变成一句空话。
         */
        public boolean isBillable() {
            return httpStatus == null || (httpStatus >= 200 && httpStatus < 300);
        }
    }

    /**
     * 一次拉取的结果
     *
     * @param available 🔴 日志到底拿没拿到。它与 {@code entries.isEmpty()} 是<b>两件不同的事</b>，
     *                  理由见接口注释那一节
     * @param reason    {@code available=false} 时的原因，会原样进对账摘要；否则为 null
     * @param entries   规范化后的记录，{@code available=false} 时恒为空列表（不是 null）
     */
    record Pull(boolean available, String reason, List<Entry> entries) {

        public static Pull unavailable(String reason) {
            return new Pull(false, reason, List.of());
        }

        public static Pull of(List<Entry> entries) {
            return new Pull(true, null, List.copyOf(entries));
        }
    }

}
