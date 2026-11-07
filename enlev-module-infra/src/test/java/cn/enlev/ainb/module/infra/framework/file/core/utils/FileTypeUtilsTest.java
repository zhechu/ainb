package cn.enlev.ainb.module.infra.framework.file.core.utils;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link FileTypeUtils} 的单元测试
 */
public class FileTypeUtilsTest {

    @Test
    public void testWriteAttachment_contentDispositionEncodeFilename() throws Exception {
        // 准备参数
        MockHttpServletResponse response = new MockHttpServletResponse();
        byte[] content = "test".getBytes(StandardCharsets.UTF_8);

        // 调用
        FileTypeUtils.writeAttachment(response, "中文 100%+文件.txt", content);

        // 断言
        assertEquals("attachment;filename=\"__ 100%+__.txt\";"
                + "filename*=UTF-8''%E4%B8%AD%E6%96%87%20100%25+%E6%96%87%E4%BB%B6.txt",
                response.getHeader("Content-Disposition"));
        assertArrayEquals(content, response.getContentAsByteArray());
    }

    // ========== 流式下载（启凌智估方案 §1.9 B4） ==========

    /**
     * 🔴 图片走 {@code inline} —— 公章图是在 {@code <img src>} 里渲染的，
     * 一个 {@code attachment} 会让浏览器弹下载框，而渲染期注入的印章就此变成一张下载下来的图。
     */
    @Test
    public void testWriteAttachmentHeaders_图片走inline且设ContentLength() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        FileTypeUtils.writeAttachmentHeaders(response, "seal.png", "image/png", 12345L);

        assertEquals("image/png", response.getContentType());
        assertTrue(response.getHeader("Content-Disposition").startsWith("inline"),
                "公章图必须是 inline，否则渲染期注入的印章会变成一次下载");
        assertEquals(12345L, response.getContentLengthLong());
        // 🔴 只设头、不写字节
        assertEquals(0, response.getContentAsByteArray().length);
    }

    /**
     * 与 {@link #testWriteAttachment_contentDispositionEncodeFilename} 同一套文件名编码，
     * 两条路由下载出来的中文文件名必须一致。
     */
    @Test
    public void testWriteAttachmentHeaders_非图片走attachment并沿用同一套文件名编码() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        FileTypeUtils.writeAttachmentHeaders(response, "中文 100%+文件.txt", "text/plain", 4L);

        assertEquals("attachment;filename=\"__ 100%+__.txt\";"
                + "filename*=UTF-8''%E4%B8%AD%E6%96%87%20100%25+%E6%96%87%E4%BB%B6.txt",
                response.getHeader("Content-Disposition"));
    }

    /**
     * 视频要 {@code Accept-Ranges}，与 {@code writeAttachment} 一致（移动端播放的兼容性）。
     */
    @Test
    public void testWriteAttachmentHeaders_视频补AcceptRanges() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        FileTypeUtils.writeAttachmentHeaders(response, "a.mp4", "video/mp4", 1L);

        assertEquals("bytes", response.getHeader("Accept-Ranges"));
    }

    /**
     * 🔴 声明大小缺失（存量行）时不设 {@code Content-Length}，容器改用分块传输。
     *
     * <p>设一个猜出来的长度比不设更坏：客户端会按那个长度等，等不到就是超时。
     *
     * <p>⚠️ 这里<b>只</b>断言那个头没被设，不断言 {@code getContentLengthLong()}：
     * 真容器在未设时返回 -1，而 {@code MockHttpServletResponse} 的字段初值是 0，
     * 照真容器的口径写会恒红 —— 而一条在健康代码上恒红的断言会被下一个人连同规则一起删掉。
     */
    @Test
    public void testWriteAttachmentHeaders_无声明大小时不设ContentLength() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        FileTypeUtils.writeAttachmentHeaders(response, "a.pdf", "application/pdf", null);

        assertNull(response.getHeader("Content-Length"));
    }

    @Test
    public void testCopyCounting_完整拷贝并如实计数() throws Exception {
        byte[] content = new byte[20 * 1024];
        for (int i = 0; i < content.length; i++) {
            content[i] = (byte) (i % 127);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileTypeUtils.CopyResult result = FileTypeUtils.copyCounting(
                new ByteArrayInputStream(content), out, 1024 * 1024);

        assertFalse(result.truncated());
        assertEquals(content.length, result.bytes());
        assertArrayEquals(content, out.toByteArray());
    }

    /**
     * 🔴 触到上限时<b>越界那一块一个字节都不写</b>，所以计数值恒 {@code <= maxBytes}。
     *
     * <p>这条是「事中那一道上限」的全部价值：计数值会直接被拿去计量出账，
     * 而一个可能超过上限的计数值意味着「上限」与「账」两个口径对不上。
     */
    @Test
    public void testCopyCounting_触到上限就掐断且不多写一个字节() throws Exception {
        byte[] content = new byte[100 * 1024];
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileTypeUtils.CopyResult result = FileTypeUtils.copyCounting(
                new ByteArrayInputStream(content), out, 10_000);

        assertTrue(result.truncated());
        // 缓冲区是 8 KB：第一块写得下（8192 <= 10000），第二块越界（16384 > 10000）→ 整块不写
        assertEquals(8192L, result.bytes());
        assertEquals(8192, out.toByteArray().length);
        assertTrue(result.bytes() <= 10_000, "计量值不得超过上限");
    }

    /**
     * 上限恰好等于内容长度时不算掐断 —— 判据是「下一块会不会越界」，不是「已经写满了」。
     */
    @Test
    public void testCopyCounting_刚好等于上限不算掐断() throws Exception {
        byte[] content = new byte[8192];
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileTypeUtils.CopyResult result = FileTypeUtils.copyCounting(
                new ByteArrayInputStream(content), out, 8192);

        assertFalse(result.truncated());
        assertEquals(8192L, result.bytes());
    }

    @Test
    public void testCopyCounting_空流() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        FileTypeUtils.CopyResult result = FileTypeUtils.copyCounting(
                new ByteArrayInputStream(new byte[0]), out, 1024);

        assertFalse(result.truncated());
        assertEquals(0L, result.bytes());
        assertEquals(0, out.toByteArray().length);
    }

}
