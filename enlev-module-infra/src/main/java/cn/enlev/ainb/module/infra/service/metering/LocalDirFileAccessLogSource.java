package cn.enlev.ainb.module.infra.service.metering;

import cn.enlev.ainb.framework.common.util.json.JsonUtils;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 从本机目录读<b>规范化后的</b>访问日志（JSONL，一行一个对象）
 *
 * <h3>🔴 只认 JSONL，刻意不认 CSV</h3>
 * 各家厂商导出来的原始日志里有空格、有引号、有逗号（object key 可以是中文名带空格），
 * CSV 一旦有一处转义没对上，<b>整行往右错一列</b> —— 而错到 {@code bytes_sent} 那一列
 * 的表现是「账单系统性偏大或偏小，且每一行看起来都合法」。
 * JSONL 没有分隔符歧义：一行解析不出来就是解析不出来，能被数出来、能被 WARN。
 *
 * <p>规范化那一步（厂商原始日志 → 这个格式）留给部署侧的脚本。理由见
 * {@link FileAccessLogSource} 的类注释：运维能 {@code head} 一眼这个文件，
 * 但看不出「Java 里的解析器有没有认对第 17 列」。
 *
 * <h3>一行的形状（键名两种写法都认）</h3>
 * <pre>
 * {"presign_id":"c9f1…","object_key":"qlzg/report/20261102/r1.pdf",
 *  "bytes_sent":123456,"http_status":200,"request_time":"2026-11-02 14:03:11"}
 * </pre>
 * {@code presign_id} 缺失/为空 → 照样收进来（对账侧会落孤儿行，那是安全告警）；
 * {@code object_key} 缺失 → 该行丢弃并计数（没有 key 就连归属都推不出来）；
 * {@code bytes_sent} 缺失 → 按 0；{@code http_status} / {@code request_time} 缺失 → null。
 *
 * <h3>🔴 三种「文件不对」一律返回 {@code available=false}，而不是「拿到了 0 条」</h3>
 * 这是本类最重要的一段设计。{@code available=true} + 空列表会让对账把当天<b>所有</b>
 * 意图行的 {@code actual_bytes} 回填成 0 并置 RECONCILED，而那个 UPDATE 的 WHERE 带
 * {@code meter_kind='INTENT'}，<b>已确认的行不会再被改一次</b> —— 一次导出失败就永久清零一整天
 * 的下行流量，且重跑修不回来。所以下面三种都判成「拿不到」：
 * <ol>
 *   <li>文件不存在 / 读不了；</li>
 *   <li>文件有内容，但<b>一行都没解析成 JSON 对象</b>（典型是把 CSV 改名成 .jsonl）；</li>
 *   <li>文件<b>完全是空的</b>，而 {@code emptyLogMeansQuietDay} 是默认的 false ——
 *       0 字节的文件既可能是「导出失败」也可能是「真的没人下载」，
 *       在能区分之前<b>不许</b>拿它当后者的证据。</li>
 * </ol>
 *
 * @author 走进新时代
 */
@Slf4j
public class LocalDirFileAccessLogSource implements FileAccessLogSource {

    /**
     * 键名别名。🔴 只收「同义」的写法，刻意不收 {@code content_length} ——
     * 那是对象<b>总大小</b>，Range 请求发出的字节数比它小，拿它当 {@code bytes_sent}
     * 会让账单回到「按意图值收钱」，也就是对账白做
     */
    private static final String[] KEY_PRESIGN_ID = {"presign_id", "presignId"};
    private static final String[] KEY_OBJECT_KEY = {"object_key", "objectKey", "key", "object"};
    private static final String[] KEY_BYTES = {"bytes_sent", "bytesSent", "bytes", "size"};
    private static final String[] KEY_STATUS = {"http_status", "httpStatus", "status"};
    private static final String[] KEY_TIME = {"request_time", "requestTime", "time", "timestamp"};

    private final String dir;
    private final String filePattern;
    private final boolean emptyLogMeansQuietDay;

    /**
     * @param dir                   日志目录
     * @param filePattern           文件名模板，{@code {day}} 会被替换成 {@code yyyy-MM-dd}。
     *                              🔴 刻意只解析成<b>一个</b>文件名、不支持通配：
     *                              「文件在不在」是区分「拿不到」与「真的没人下载」的判据，
     *                              而通配会让这个判据变糊（匹配到 0 个文件算哪种？）。
     *                              分片导出请在脚本里 {@code cat part-* > 当天.jsonl}
     * @param emptyLogMeansQuietDay 空文件是否算「这一天确实没人下载」。默认 false，见类注释第 3 条
     */
    public LocalDirFileAccessLogSource(String dir, String filePattern, boolean emptyLogMeansQuietDay) {
        this.dir = dir;
        this.filePattern = filePattern;
        this.emptyLogMeansQuietDay = emptyLogMeansQuietDay;
    }

    @Override
    public Pull pull(LocalDate day) {
        String fileName = filePattern.replace("{day}", day.toString());
        Path path = Paths.get(dir).resolve(fileName);
        if (!Files.exists(path)) {
            return Pull.unavailable(StrUtil.format(
                    "目录({})下找不到 {} 的访问日志文件({})。请确认对象存储侧的日志导出脚本跑过了、"
                            + "且导出目标就是 enlev.infra.file-metering.access-log-dir 指的这个目录",
                    dir, day, fileName));
        }
        if (!Files.isReadable(path)) {
            return Pull.unavailable(StrUtil.format("访问日志文件({})读不了，检查属主与权限", path));
        }

        List<Entry> entries = new ArrayList<>();
        int blankLines = 0;
        int malformedLines = 0;
        int droppedLines = 0;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (StrUtil.isBlank(line)) {
                    blankLines++;
                    continue;
                }
                Map<String, Object> map = JsonUtils.parseMap(line);
                if (map == null) {
                    malformedLines++;
                    continue;
                }
                Entry entry = toEntry(map, fileName, line);
                if (entry == null) {
                    droppedLines++;
                } else {
                    entries.add(entry);
                }
            }
        } catch (Exception ex) {
            // 🔴 读失败也算「拿不到」，不是抛出去：抛出去只会让 job_log 里多一行栈，
            //    而对账摘要里少一句人话
            return Pull.unavailable(StrUtil.format("读访问日志文件({})失败：{}", path, ex.getMessage()));
        }

        int contentLines = malformedLines + droppedLines + entries.size();
        if (contentLines == 0) {
            if (!emptyLogMeansQuietDay) {
                return Pull.unavailable(StrUtil.format(
                        "访问日志文件({})是空的（{} 行空白）。0 字节既可能是导出失败、也可能是这一天确实没人下载，"
                                + "而对账会把「拿不到」与「确认没人下载」处置成相反的结果（后者把 actual_bytes 清零且不可逆）。"
                                + "确认是后者，就把 enlev.infra.file-metering.empty-log-means-quiet-day 设成 true",
                        path, blankLines));
            }
            log.info("[pull][{} 的访问日志({})是空的，按「这一天没人下载」处理]", day, path);
            return Pull.of(entries);
        }
        if (entries.isEmpty()) {
            // 🔴 有内容、但一行都没解析出来 —— 十有八九是把 CSV / 原始文本改名成了 .jsonl。
            //    这时候报「拿到了 0 条」等于把格式错误变成「当天没人下载」，后果见类注释
            return Pull.unavailable(StrUtil.format(
                    "访问日志文件({})里有 {} 行内容，但一行都没解析成 JSON 对象"
                            + "（{} 行不是合法 JSON、{} 行缺 object_key）。"
                            + "本类只认 JSONL（一行一个对象），格式约定见类注释",
                    path, contentLines, malformedLines, droppedLines));
        }
        if (malformedLines > 0 || droppedLines > 0) {
            // ⚠️ 部分行坏了仍然按「拿到了」处理：剩下的行是真的，
            //    而因为几行脏数据就把一整天判成「拿不到」会让账单一直暂估。
            //    但必须说出来 —— 坏掉的行里可能就有某一笔真实流量
            log.warn("[pull][{} 的访问日志({})里有 {} 行不是合法 JSON、{} 行缺 object_key，已跳过。"
                            + "这些行不会进对账，也不会落孤儿表：如果其中有一笔真实下载，账单会少它]",
                    day, path, malformedLines, droppedLines);
        }
        return Pull.of(entries);
    }

    /**
     * 一行 JSON → 一条记录；{@code object_key} 缺失时返回 null（该行丢弃并计数）
     */
    private Entry toEntry(Map<String, Object> map, String sourceFile, String rawLine) {
        String objectKey = firstText(map, KEY_OBJECT_KEY);
        if (StrUtil.isBlank(objectKey)) {
            return null;
        }
        return new Entry(firstText(map, KEY_PRESIGN_ID), objectKey,
                firstLong(map, KEY_BYTES), firstInt(map, KEY_STATUS),
                firstTime(map, KEY_TIME), sourceFile, rawLine);
    }

    private static String firstText(Map<String, Object> map, String[] keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && StrUtil.isNotBlank(String.valueOf(value))) {
                return String.valueOf(value).trim();
            }
        }
        return null;
    }

    private static long firstLong(Map<String, Object> map, String[] keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value instanceof Number number) {
                return nonNegative(number.longValue());
            }
            if (value != null && StrUtil.isNotBlank(String.valueOf(value))) {
                try {
                    return nonNegative(Long.parseLong(String.valueOf(value).trim()));
                } catch (NumberFormatException ignored) {
                    // 落回下一个别名；全都没有就是 0，由调用方的摘要暴露出来
                }
            }
        }
        return 0L;
    }

    /**
     * 🔴 负字节数一律夹成 0，这是 {@link Entry#bytes()} 那条「恒 ≥ 0」约定的实现处
     *
     * <p>负的 {@code bytes_sent} 只可能来自导出脚本解析错位（例如把某个偏移量当成了字节数）。
     * 让它流到对账那一侧的后果是：同一个 {@code presign_id} 的多条日志相加时，
     * 一条负值会<b>抵掉</b>同一天里真实的流量，而 {@code FileUsageLogServiceImpl} 那道
     * 「回填值不许为负」的断言只挡得住「总和为负」，挡得住的恰恰是最不常见的那一种。
     *
     * <p>夹成 0 的方向是<b>少收</b>而不是多收：少收能在 §11.14.1 那条不等式里被我们自己看见，
     * 多收是客户拿账单来问的。刻意不逐行打 WARN —— 一次导出错位往往波及当天几十万行，
     * 逐行打会把日志刷满、把真正要说的那几条冲掉；而它是「少收」方向的错，
     * 会以差额的形式在那条不等式里露出来。
     */
    private static long nonNegative(long value) {
        return Math.max(value, 0L);
    }

    private static Integer firstInt(Map<String, Object> map, String[] keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value instanceof Number number) {
                return number.intValue();
            }
            if (value != null && StrUtil.isNotBlank(String.valueOf(value))) {
                try {
                    return Integer.parseInt(String.valueOf(value).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    /**
     * 解析请求时间
     *
     * <p>认三种：纯数字（epoch 毫秒）、{@code yyyy-MM-dd HH:mm:ss}、ISO-8601。
     * 🔴 解析不出来返回 <b>null 而不是抛</b>：时间在导出脚本里最容易被本地时区搅坏，
     * 而对账靠的是 {@code presign_id}，不是时间 —— 因为一列时间格式不对就判整天「拿不到」，
     * 是把一个不影响结论的字段当成了闸门。
     */
    private static LocalDateTime firstTime(Map<String, Object> map, String[] keys) {
        String text = firstText(map, keys);
        if (text == null) {
            return null;
        }
        try {
            if (text.chars().allMatch(Character::isDigit)) {
                return DateUtil.date(Long.parseLong(text)).toLocalDateTime();
            }
            return DateUtil.parse(text).toLocalDateTime();
        } catch (Exception ignored) {
            return null;
        }
    }

}
