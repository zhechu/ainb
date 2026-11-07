package cn.enlev.ainb.module.infra.service.metering;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LocalDirFileAccessLogSource} 的单元测试
 *
 * <h3>🔴 这个类只有一个真正要紧的性质：把「拿不到日志」与「当天没人下载」分开</h3>
 * 两者的下游处置<b>相反</b>，而其中一个是<b>不可逆</b>的（见 {@link FileAccessLogSource} 的接口注释）。
 * 判错成「拿到了 0 条」，对账就会把当天所有意图行的 {@code actual_bytes} 清零并置 RECONCILED，
 * 而那次 UPDATE 的 WHERE 带 {@code meter_kind='INTENT'}，<b>重跑修不回来</b>。
 * 所以下面大半的用例都在钉「什么情况必须 {@code available=false}」，
 * 而不是钉「解析出了几条」。
 *
 * <h3>⚠️ 全部走真文件，不 mock 文件系统</h3>
 * 判据落在 {@code Files.exists} / {@code isReadable} / 「文件是空的」这三件事上，
 * 而它们恰好是 mock 不出来的部分（mock 一个 {@code Files} 静态方法等于把被测代码换成自己的想象）。
 * {@code @TempDir} 让每个用例拿到一个真目录，代价是几毫秒。
 *
 * @author 走进新时代
 */
@DisplayName("LocalDirFileAccessLogSource：把「拿不到」与「当天没人下载」分开")
public class LocalDirFileAccessLogSourceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 2);
    private static final String PATTERN = "access-{day}.jsonl";

    @TempDir
    Path dir;

    private LocalDirFileAccessLogSource source(boolean emptyMeansQuietDay) {
        return new LocalDirFileAccessLogSource(dir.toString(), PATTERN, emptyMeansQuietDay);
    }

    private Path write(String fileName, String content) throws IOException {
        Path path = dir.resolve(fileName);
        Files.write(path, content.getBytes(StandardCharsets.UTF_8));
        return path;
    }

    private Path writeDayLog(String content) throws IOException {
        return write(PATTERN.replace("{day}", DAY.toString()), content);
    }

    private static FileAccessLogSource.Entry only(FileAccessLogSource.Pull pull) {
        assertTrue(pull.available(), pull.reason());
        assertEquals(1, pull.entries().size());
        return pull.entries().get(0);
    }

    // ==================== 三种「文件不对」一律 available=false ====================

    @Test
    @DisplayName("🔴 找不到当天的文件 → 拿不到，原因里带着目录与文件名（运维唯一能看见的就是这句话）")
    void missingFileIsUnavailable() {
        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertFalse(pull.available());
        assertTrue(pull.entries().isEmpty());
        assertTrue(pull.reason().contains(dir.toString()), pull.reason());
        assertTrue(pull.reason().contains("access-2026-11-02.jsonl"), pull.reason());
        assertTrue(pull.reason().contains("enlev.infra.file-metering.access-log-dir"), pull.reason());
    }

    @Test
    @DisplayName("{day} 只被替换成 yyyy-MM-dd，且刻意不支持通配——「文件在不在」就是判据本身")
    void dayPlaceholderIsSubstituted() throws IOException {
        write("access-2026-11-02.jsonl", "{\"object_key\":\"a.pdf\",\"bytes_sent\":7}");
        // 同一目录里还躺着别的日子与分片文件，一个都不许被读到
        write("access-2026-11-01.jsonl", "{\"object_key\":\"other-day.pdf\",\"bytes_sent\":999}");
        write("access-2026-11-02-part-1.jsonl", "{\"object_key\":\"part.pdf\",\"bytes_sent\":999}");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        assertEquals(1, pull.entries().size());
        assertEquals("a.pdf", pull.entries().get(0).objectKey());
        assertEquals("access-2026-11-02.jsonl", pull.entries().get(0).sourceFile());
    }

    @Test
    @DisplayName("🔴 空文件 + 开关关（默认）→ 拿不到。0 字节既可能是导出失败也可能是真没人下载，不许猜")
    void emptyFileIsUnavailableUnlessTheOperatorSaysOtherwise() throws IOException {
        writeDayLog("");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertFalse(pull.available());
        assertTrue(pull.reason().contains("enlev.infra.file-metering.empty-log-means-quiet-day"), pull.reason());
    }

    @Test
    @DisplayName("空文件 + 开关开 → 拿到了、0 条，等于运维断言「这一天确实没人下载」")
    void emptyFileMeansQuietDayWhenTheFlagIsOn() throws IOException {
        writeDayLog("");

        FileAccessLogSource.Pull pull = source(true).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        assertTrue(pull.entries().isEmpty());
        assertNull(pull.reason());
    }

    @Test
    @DisplayName("🔴 只有空白行的文件与空文件同判——空白行不算「有内容」，但原因里会把行数说出来")
    void blankLinesOnlyIsStillAnEmptyFile() throws IOException {
        writeDayLog("\n\n   \n\t\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertFalse(pull.available());
        assertTrue(pull.reason().contains("4 行空白"), pull.reason());
    }

    @Test
    @DisplayName("🔴 有内容但一行都没解析成 JSON 对象 → 拿不到（典型是把 CSV 改名成 .jsonl）")
    void csvRenamedToJsonlIsUnavailable() throws IOException {
        writeDayLog("presign_id,object_key,bytes_sent\n"
                + "c9f1,qlzg/report/r1.pdf,123456\n"
                + "c9f2,qlzg/report/r2.pdf,654321\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertFalse(pull.available());
        assertTrue(pull.reason().contains("3 行内容"), pull.reason());
        assertTrue(pull.reason().contains("3 行不是合法 JSON"), pull.reason());
        assertTrue(pull.reason().contains("一行都没解析成 JSON 对象"), pull.reason());
    }

    @Test
    @DisplayName("🔴 每行都是合法 JSON、但都缺 object_key → 同样判「拿不到」，不是「拿到了 0 条」")
    void everyLineMissingObjectKeyIsUnavailable() throws IOException {
        writeDayLog("{\"presign_id\":\"c9f1\",\"bytes_sent\":1}\n"
                + "{\"presign_id\":\"c9f2\",\"bytes_sent\":2}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertFalse(pull.available());
        assertTrue(pull.reason().contains("2 行缺 object_key"), pull.reason());
    }

    @Test
    @DisplayName("⚠️ 部分行坏了仍然按「拿到了」处理——为几行脏数据把一整天判成暂估，代价更大")
    void partiallyMalformedFileStillYieldsTheGoodLines() throws IOException {
        writeDayLog("{\"object_key\":\"good-1.pdf\",\"bytes_sent\":100}\n"
                + "这一行不是 JSON\n"
                + "{\"presign_id\":\"c9f3\"}\n"
                + "\n"
                + "{\"object_key\":\"good-2.pdf\",\"bytes_sent\":200}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        List<FileAccessLogSource.Entry> entries = pull.entries();
        assertEquals(2, entries.size());
        assertEquals("good-1.pdf", entries.get(0).objectKey());
        assertEquals(100L, entries.get(0).bytes());
        assertEquals("good-2.pdf", entries.get(1).objectKey());
    }

    @Test
    @DisplayName("🔴 读文件抛异常也算「拿不到」，不往外抛——抛出去只会让 job_log 里多一行栈")
    void unreadableFileIsUnavailable() throws IOException {
        Path path = writeDayLog("{\"object_key\":\"a.pdf\"}");
        // ⚠️ Windows 的 ACL 让 setReadable 常常无效，这里按「设不动就跳过」处理，
        //    而不是让用例在开发机上恒红（一条恒红的守卫会被下一个人直接删掉）
        org.junit.jupiter.api.Assumptions.assumeTrue(
                path.toFile().setReadable(false), "本机文件系统不支持收回读权限，跳过");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertFalse(pull.available());
        assertTrue(pull.reason().contains("读不了") || pull.reason().contains("失败"), pull.reason());
    }

    // ==================== 键名别名 ====================

    @Test
    @DisplayName("驼峰与下划线两种写法都认，presign_id / bytes / status / time 各自的别名都走一遍")
    void camelCaseAliasesAreRecognized() throws IOException {
        writeDayLog("{\"presignId\":\"c9f1\",\"objectKey\":\"qlzg/report/r1.pdf\","
                + "\"bytesSent\":123456,\"httpStatus\":206,\"requestTime\":\"2026-11-02 14:03:11\"}");

        FileAccessLogSource.Entry entry = only(source(false).pull(DAY));

        assertEquals("c9f1", entry.presignId());
        assertEquals("qlzg/report/r1.pdf", entry.objectKey());
        assertEquals(123456L, entry.bytes());
        assertEquals(206, entry.httpStatus());
        assertEquals(LocalDate.of(2026, 11, 2), entry.logTime().toLocalDate());
        assertEquals(14, entry.logTime().getHour());
    }

    @Test
    @DisplayName("🔴 content_length 刻意【不】当 bytes_sent——那是对象总大小，认它等于对账白做")
    void contentLengthIsNotAcceptedAsBytesSent() throws IOException {
        writeDayLog("{\"object_key\":\"a.pdf\",\"content_length\":99999999}");

        FileAccessLogSource.Entry entry = only(source(false).pull(DAY));

        assertEquals(0L, entry.bytes(), "Range 请求发出的字节数比对象总大小小，认它就回到按意图值收钱");
    }

    @Test
    @DisplayName("bytes_sent 认字符串写法；认不出来的字符串按 0，不抛")
    void bytesSentAcceptsStringsAndFallsBackToZero() throws IOException {
        writeDayLog("{\"object_key\":\"a.pdf\",\"bytes_sent\":\"4096\"}\n"
                + "{\"object_key\":\"b.pdf\",\"bytes_sent\":\"-\"}\n"
                + "{\"object_key\":\"c.pdf\"}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        assertEquals(4096L, pull.entries().get(0).bytes());
        assertEquals(0L, pull.entries().get(1).bytes());
        assertEquals(0L, pull.entries().get(2).bytes());
    }

    @Test
    @DisplayName("🔴 负字节数一律夹成 0——一条负值会在按号求和时抵掉同一天真实的流量")
    void negativeBytesAreClampedToZero() throws IOException {
        writeDayLog("{\"object_key\":\"a.pdf\",\"bytes_sent\":-12345}\n"
                + "{\"object_key\":\"b.pdf\",\"bytes_sent\":\"-7\"}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        assertEquals(0L, pull.entries().get(0).bytes());
        assertEquals(0L, pull.entries().get(1).bytes());
    }

    // ==================== 时间 ====================

    @Test
    @DisplayName("请求时间认三种写法：epoch 毫秒、yyyy-MM-dd HH:mm:ss、ISO-8601")
    void requestTimeAcceptsThreeShapes() throws IOException {
        writeDayLog("{\"object_key\":\"a.pdf\",\"request_time\":1793541791000}\n"
                + "{\"object_key\":\"b.pdf\",\"request_time\":\"2026-11-02 14:03:11\"}\n"
                + "{\"object_key\":\"c.pdf\",\"request_time\":\"2026-11-02T14:03:11\"}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        for (FileAccessLogSource.Entry entry : pull.entries()) {
            assertNotNull(entry.logTime(), entry.objectKey() + " 的时间没解析出来");
        }
        assertEquals(2026, pull.entries().get(1).logTime().getYear());
        // ⚠️ ISO 那一支只断言年月：它按 UTC 解析、再换成本地时区，具体钟点取决于跑测试的机器
        assertEquals(2026, pull.entries().get(2).logTime().getYear());
        assertEquals(11, pull.entries().get(2).logTime().getMonthValue());
    }

    @Test
    @DisplayName("🔴 时间解析不出来返回 null 而不是抛——对账靠 presign_id，不靠时间")
    void unparseableRequestTimeYieldsNullButKeepsTheLine() throws IOException {
        // ⚠️ 用 AWS S3 访问日志里表示「这一列没有值」的那个 `-`：它既真实存在，
        //    又一定解析不出日期。用一个「也许能被某个版本的时间库认出来」的值当判据，
        //    这条用例会在升级依赖的那天悄悄变绿或变红
        writeDayLog("{\"object_key\":\"a.pdf\",\"bytes_sent\":100,\"request_time\":\"-\"}");

        FileAccessLogSource.Entry entry = only(source(false).pull(DAY));

        assertNull(entry.logTime());
        assertEquals(100L, entry.bytes(), "一列时间格式不对不该把整行丢掉");
    }

    // ==================== 其它字段 ====================

    @Test
    @DisplayName("presign_id 缺失/为空照样收进来——对账侧会把它落成孤儿行，那是安全告警")
    void missingPresignIdIsKept() throws IOException {
        writeDayLog("{\"object_key\":\"a.pdf\",\"bytes_sent\":1}\n"
                + "{\"object_key\":\"b.pdf\",\"presign_id\":\"   \",\"bytes_sent\":2}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        assertEquals(2, pull.entries().size());
        assertNull(pull.entries().get(0).presignId());
        assertNull(pull.entries().get(1).presignId(), "空白串要归一成 null，别让它成为一个「号」");
    }

    @Test
    @DisplayName("object_key 里带中文、空格与逗号也照样解析——这正是本类只认 JSONL 的理由")
    void objectKeyWithSpacesAndCommasSurvives() throws IOException {
        writeDayLog("{\"object_key\":\"qlzg/report/2026/评估报告 第一版, 终稿.pdf\",\"bytes_sent\":1}");

        FileAccessLogSource.Entry entry = only(source(false).pull(DAY));

        assertEquals("qlzg/report/2026/评估报告 第一版, 终稿.pdf", entry.objectKey());
    }

    @Test
    @DisplayName("原始行与来源文件名一起带出来——孤儿表的 raw_line 靠它，30 年后要还能自证")
    void rawLineAndSourceFileAreCarriedThrough() throws IOException {
        String line = "{\"object_key\":\"a.pdf\",\"bytes_sent\":42}";
        writeDayLog(line);

        FileAccessLogSource.Entry entry = only(source(false).pull(DAY));

        assertEquals(line, entry.rawLine());
        assertEquals("access-2026-11-02.jsonl", entry.sourceFile());
    }

    @Test
    @DisplayName("非 2xx 的行照样收进来，由 Entry#isBillable 决定计不计字节")
    void non2xxLinesAreKeptAndFlaggedByTheEntry() throws IOException {
        writeDayLog("{\"object_key\":\"a.pdf\",\"bytes_sent\":0,\"http_status\":403}\n"
                + "{\"object_key\":\"b.pdf\",\"bytes_sent\":10,\"http_status\":200}\n"
                + "{\"object_key\":\"c.pdf\",\"bytes_sent\":20}\n");

        FileAccessLogSource.Pull pull = source(false).pull(DAY);

        assertTrue(pull.available(), pull.reason());
        assertFalse(pull.entries().get(0).isBillable());
        assertTrue(pull.entries().get(1).isBillable());
        assertTrue(pull.entries().get(2).isBillable(), "没有状态码的行按「发出去了」处理");
    }

}
