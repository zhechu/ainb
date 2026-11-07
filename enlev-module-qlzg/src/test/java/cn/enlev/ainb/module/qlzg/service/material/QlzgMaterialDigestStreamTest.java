package cn.enlev.ainb.module.qlzg.service.material;

import cn.enlev.ainb.module.qlzg.service.material.QlzgMaterialExtractServiceImpl.EofTrackingDigestInputStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.parser.ocr.TesseractOCRConfig;
import org.apache.tika.parser.pdf.PDFParserConfig;
import org.apache.tika.sax.BodyContentHandler;
import org.apache.tika.sax.WriteOutContentHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 抽取摘要流守卫：{@code mark} / {@code reset} 不许穿透到 {@code MessageDigest}
 *
 * <p>钉的是 {@link EofTrackingDigestInputStream} 那三个覆写（{@code markSupported} 恒 false、
 * {@code mark} no-op、{@code reset} 抛）。机理与后果写在被守类的注释里，这里只说
 * <b>为什么必须有一条真的跑一遍 Tika 的测试</b>：
 *
 * <p>🔴 光断言「{@code markSupported()} 是 false」是不够的 —— 那只能证明我们<b>宣称</b>了，
 * 证明不了 Tika 真的因此改成在我们之上包缓冲。而这个缺陷的全部危害都发生在
 * 「Tika 到底怎么读流」这一层：实测（2026-11-05，一份 37273 字节的 docx）
 * 底层是 {@code ByteArrayInputStream} 时，类型探测那轮在同一条流上做了
 * <b>10 次 mark + 10 次 reset</b>，{@code MessageDigest} 因此累计吃了 <b>76209</b> 字节
 * —— 正文照抽（703 字符，与修复前后完全一致），只有 sha256 是错的。
 * 也就是说：<b>抽不出字不会发生，抽出错摘要才会</b>，所以这条测试必须比摘要本身。
 *
 * <p>🔴 底层流刻意选 {@code ByteArrayInputStream}，因为那正是
 * {@link cn.enlev.ainb.module.infra.framework.file.core.client.FileClient#getContentStream}
 * 的 default 实现（{@code new ByteArrayInputStream(getContent(path))}）返回的形状，
 * LOCAL / DB / FTP / SFTP 四种存储都走它 —— 也就是私有化部署的默认形态。
 * 换成 {@code Files.newInputStream}（不支持 mark）这个缺陷<b>压根不复现</b>，
 * 只有 S3 那一家是真的流式、天然免疫。用「本来就不会中招的流」写守卫等于假绿。
 *
 * <p>⚠️ 载荷是<b>测试里现生成</b>的一份 docx（POI），不是外部文件：仓库里没有任何入库的
 * 二进制测试资源，而把路径写死到某个人的 Temp 目录会让这条守卫在别的机器上静默 skip 或恒红。
 *
 * <p>变异验证（2026-11-05，双向做过）：把 {@code markSupported()} 改回
 * {@code return super.markSupported();} → 下面第二条立刻红
 * （{@code expected: <f73c…> but was: <…>}，且 mark/reset 计数从 0/0 跳回非零）。
 */
class QlzgMaterialDigestStreamTest {

    /** 数底层流被穿透了几次 —— 这是「Tika 有没有在我们之上包缓冲」的唯一可观察证据 */
    private static class Counting extends FilterInputStream {

        private long readBytes;
        private int markCalls;
        private int resetCalls;

        Counting(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                readBytes++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                readBytes += n;
            }
            return n;
        }

        @Override
        public void mark(int readlimit) {
            markCalls++;
            super.mark(readlimit);
        }

        @Override
        public void reset() throws IOException {
            resetCalls++;
            super.reset();
        }
    }

    @Test
    @DisplayName("摘要流对外宣称不支持 mark：markSupported 恒 false、mark 是 no-op、reset 抛")
    void theDigestStreamRefusesMarkAndReset() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        // 底层【支持】mark —— 这正是缺陷成立的前提，所以断言必须与底层无关
        ByteArrayInputStream base = new ByteArrayInputStream("abc".getBytes());
        assertTrue(base.markSupported(), "前提：ByteArrayInputStream 支持 mark");

        try (EofTrackingDigestInputStream in = new EofTrackingDigestInputStream(base, digest)) {
            assertFalse(in.markSupported(),
                    "FilterInputStream 会把 markSupported 原样透传给底层，"
                            + "不覆写就等于告诉 Tika「尽管来回跳」，而 MessageDigest 跳不回去");
            in.mark(1024);
            assertEquals('a', in.read());
            // 🔴 抛，不是静默 no-op：静默会让调用方以为回退成功了、从当前位置继续读，
            //    得到一份【解析结果都不对】的资料，那比一句响亮的异常坏得多
            assertThrows(IOException.class, in::reset,
                    "reset 必须抛，否则「回退成功」是假的，读到的是错位的内容");
            assertEquals('b', in.read(), "抛过之后流仍然可用，位置没有被搞乱");
        }
    }

    @Test
    @DisplayName("🔴 跑一遍真的 Tika：底层是 ByteArrayInputStream 时，算出的 sha256 仍等于整份文件的摘要")
    void tikaParseDoesNotCorruptTheDigest() throws Exception {
        byte[] raw = docxBytes();
        assertTrue(raw.length > 2048, "载荷太小就触发不到容器探测那一轮的 mark/reset，守卫会假绿");

        MessageDigest expected = MessageDigest.getInstance("SHA-256");
        expected.update(raw);

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        Counting counting = new Counting(new ByteArrayInputStream(raw));
        boolean eof;
        int textLen;
        try (EofTrackingDigestInputStream digestIn =
                     new EofTrackingDigestInputStream(counting, digest);
             TikaInputStream tika = TikaInputStream.get(digestIn)) {
            BodyContentHandler handler = new BodyContentHandler(new WriteOutContentHandler(2_000_000));
            parseLikeProduction(tika, handler, "抽取摘要守卫.docx");
            textLen = handler.toString().length();
            eof = digestIn.read() == -1;
        }

        assertEquals(toHex(expected.digest()), toHex(digest.digest()),
                "摘要被 mark/reset 穿透了：MessageDigest 是单向累加的，回退不了，"
                        + "同一段字节被喂了多次。这一列会被写进 qlzg_material.sha256、"
                        + "溯源快照与归档清单（逐字节比对用），还会覆写掉客户端【本来正确】的声明摘要、"
                        + "并给用户写一句「请核对这份资料是不是委托方要的那一份」的假指控");
        assertEquals(0, counting.markCalls, "Tika 仍在往摘要层下面打 mark");
        assertEquals(0, counting.resetCalls, "Tika 仍在往摘要层下面打 reset");
        assertEquals(raw.length, counting.readBytes,
                "每个字节只该经过底层流一次；多了就是被重复读，少了就是没读到 EOF");
        assertTrue(eof, "没读到 EOF 的话这个摘要只是【前半份文件】的，比客户端声明更坏");
        assertTrue(textLen > 0, "正文抽取不能因为这条修复而失效 —— 缺陷期两边都是 703 字符，"
                + "修复后同样必须有字");
    }

    /**
     * 与 {@code QlzgMaterialExtractServiceImpl#parse} 逐行对齐的 Tika 配置
     *
     * <p>🔴 必须对齐：这个缺陷是不是复现，取决于探测链上有多少个探测器要回看字节。
     * 少配一个（比如漏了 {@code context.set(Parser.class, parser)} 那句递归解析），
     * mark/reset 的次数就变了，守卫可能在一个<b>与生产不同</b>的读法下假绿。
     */
    private static void parseLikeProduction(TikaInputStream tika, BodyContentHandler handler,
                                            String fileName) throws Exception {
        Metadata metadata = new Metadata();
        metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
        Parser parser = new AutoDetectParser();
        ParseContext context = new ParseContext();
        context.set(Parser.class, parser);
        PDFParserConfig pdfConfig = new PDFParserConfig();
        pdfConfig.setOcrStrategy(PDFParserConfig.OCR_STRATEGY.NO_OCR);
        pdfConfig.setSortByPosition(true);
        context.set(PDFParserConfig.class, pdfConfig);
        TesseractOCRConfig ocrConfig = new TesseractOCRConfig();
        ocrConfig.setSkipOcr(true);
        context.set(TesseractOCRConfig.class, ocrConfig);
        parser.parse(tika, handler, metadata, context);
    }

    /** 测试里现生成一份真的 OOXML docx：结构与实际资料同族，能触发容器探测那一轮 */
    private static byte[] docxBytes() throws IOException {
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            for (int i = 1; i <= 40; i++) {
                doc.createParagraph().createRun()
                        .setText("第 " + i + " 段：委托方声明的内容摘要必须与服务端算出的一致");
            }
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                    .append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
