package cn.enlev.ainb.module.infra.controller.admin.file;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum;
import cn.enlev.ainb.module.infra.service.file.FileService;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FileController} 过堆中转下载路由的单元测试 —— 启凌智估方案 §1.9 B1 / B4
 *
 * <h3>🔴 这十条测试守的是一件事：这条 {@code @PermitAll} 路由上的每一个出口都是<b>真</b>状态码</h3>
 *
 * <p>本仓对<b>所有</b>业务错误都返回 HTTP 200、真码在响应体的 {@code code} 字段里
 * （{@code GlobalExceptionHandler} 是 {@code @RestControllerAdvice}）。
 * 那条约定对 JSON 端点是对的，前端 axios 拦截器依赖它；但这条路由吐的是字节，
 * 调用方是 {@code <img src>} / {@code <a href>} / 桌面端的直连下载，它们都不解析
 * {@code CommonResult}。于是一个 200 + JSON 会被当成文件内容存下来 ——
 * 用户拿到一个扩展名为 {@code .png}、打开是乱码的文件，比一个清楚的报错更难排查。
 *
 * <p>⚠️ 这里只测<b>控制器</b>的编排：判据顺序、状态码、计量调用、以及<b>令牌有没有被原样交下去</b>。
 * 白名单本身（{@code isRelayDownloadAllowed}）与计量字段的来源在
 * {@code FileServiceImplTest} 里各有一组，字节计数的边界在 {@code FileTypeUtilsTest} 里。
 * 三处不重复：控制器测试里 {@code FileService} 是桩，断言它的内部行为等于断言桩自己调了自己。
 */
public class FileControllerTest extends BaseMockitoUnitTest {

    private static final Long CONFIG_ID = 10L;
    private static final String PATH = "qlzg/seal/20261104/a.png";
    private static final long CAP = 200L * 1024 * 1024;

    @Mock
    private FileService fileService;

    @InjectMocks
    private FileController fileController;

    /**
     * 🔴 判据必须在「花钱的动作」之前：一次越权探测的代价不该是一次完整的存储读取。
     *
     * <p>所以这条断言的重点不是 403 本身，而是<b>流压根没被打开</b>。
     */
    @Test
    public void testGetFileContent_白名单外一律真403且不读字节() throws Exception {
        FileDO file = sealFile(1024L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenDenied(file, null);
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        assertEquals(403, response.getStatus());
        assertEquals("该文件不允许通过此通道下载", response.getContentAsString());
        // 🔴 403 而不是 404：要让探测者知道这条路存在但被拒，也让越权尝试在访问日志里可判读
        verify(fileService, never()).getFileContentStream(any(), any());
        verify(fileService, never()).recordRelayDownload(any(), anyLong(), anyLong());
    }

    /**
     * 🔴 query 上的 {@code relay_token} 必须<b>原样</b>交到判据手里，而且交的是<b>解码后的 path</b>。
     *
     * <p>这一条钉的是控制器唯一的职责：把三样东西凑齐递给 {@code FileService}。
     * 递错任何一样的表现都是<b>静默 403</b>，而日志里只有一句「不在白名单内」——
     * 令牌明明有效，却怎么查都查不出是哪一段对不上。三个最容易递错的地方：
     * <ul>
     *   <li>参数名。它与 {@code presign_id} 刻意不同名，写成后者就永远读不到；</li>
     *   <li>{@code path}。它来自 {@code getRequestURI()}（<b>不含</b> query），
     *       而令牌在 Redis 里是与 {@code file.getPath()} 绑死的 —— 两者必须逐字一致；</li>
     *   <li>顺序。令牌是在判据里被<b>消费</b>掉的（Redis DEL），所以判据必须在读字节之前 ——
     *       这一条与上面那条 403 用例合起来才完整。</li>
     * </ul>
     */
    @Test
    public void testGetFileContent_令牌原样交给判据() throws Exception {
        FileDO file = sealFile(1024L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenDenied(file, "0f3a9c1e7b2d4f6a8c0e2b4d6f8a0c2e");
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, "0f3a9c1e7b2d4f6a8c0e2b4d6f8a0c2e");

        assertEquals(403, response.getStatus());
        // 🔴 四个参数逐个精确断言：这里用 any() 的话，「令牌丢了」与「令牌递对了但判据拒了」
        //    在测试里长得一模一样，而那正是本条要区分开的两件事
        verify(fileService).isRelayDownloadAllowed(CONFIG_ID, PATH, file,
                "0f3a9c1e7b2d4f6a8c0e2b4d6f8a0c2e");
        verify(fileService, never()).getFileContentStream(any(), any());
    }

    /**
     * 🔴 第一道上限：库里声明的 {@code size} 超了就直接 413。
     *
     * <p>这是<b>唯一</b>能回真 413 的机会 —— 响应还没提交。第二道（事中计数）已经改不了状态码了。
     */
    @Test
    public void testGetFileContent_声明大小超上限直接真413() throws Exception {
        FileDO file = sealFile(CAP + 1);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        assertEquals(413, response.getStatus());
        assertTrue(response.getContentAsString().contains("200 MB"),
                "报错要说清上限是多少，否则用户以为文件坏了");
        verify(fileService, never()).getFileContentStream(any(), any());
        verify(fileService, never()).recordRelayDownload(any(), anyLong(), anyLong());
    }

    @Test
    public void testGetFileContent_存储里没有这个对象时404且不计量() throws Exception {
        FileDO file = sealFile(3L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(null);
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        assertEquals(404, response.getStatus());
        verify(fileService, never()).recordRelayDownload(any(), anyLong(), anyLong());
    }

    /**
     * 🔴 §1.9 坑 P1 的另一半：中转下载是<b>实测</b>，所以计量值是「真出去的字节」，
     * 且必须在字节写完之后落。
     */
    @Test
    public void testGetFileContent_边写边计数并落一行实测计量() throws Exception {
        byte[] content = {1, 2, 3};
        FileDO file = sealFile(3L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(stream(content));
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        assertEquals(200, response.getStatus());
        assertArrayEquals(content, response.getContentAsByteArray());
        // 🔴 Content-Length 取库里声明的大小：设了而实际不足时客户端会如实报「下载未完成」，
        //    不设则容器分块传输、提前结束时正常收尾，用户拿到半截文件而界面说「下载完成」
        assertEquals(3L, response.getContentLengthLong());
        verify(fileService).recordRelayDownload(eq(file), eq(3L), anyLong());
    }

    /**
     * MIME 类型取库里那一列（上传时已按内容嗅探过），<b>不</b>按内容重新嗅探 ——
     * 流式的全部意义就是字节不聚成数组，而 {@code TIKA.detect(data, name)} 需要那个数组。
     */
    @Test
    public void testGetFileContent_MIME取自库里那一列而不是嗅探内容() throws Exception {
        // 准备参数：故意让「内容」与「声明类型」不一致 —— PNG 的魔数配一个 pdf 的声明
        byte[] pngMagic = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
        FileDO file = new FileDO().setId(4096L).setConfigId(CONFIG_ID).setPath(PATH)
                .setName("a.bin").setType("application/pdf").setSize((long) pngMagic.length)
                .setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType()).setTenantId(121L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(stream(pngMagic));
        MockHttpServletResponse response = new MockHttpServletResponse();

        // 调用
        call(response, null);

        // 断言：按内容嗅探会得到 image/png，取库里那一列才是 application/pdf
        assertEquals("application/pdf", response.getContentType());
    }

    /**
     * 🔴 公章图必须 {@code inline} —— 它是在 {@code <img src>} 里渲染的，
     * {@code attachment} 会让浏览器弹下载框，渲染期注入的印章就此变成一张下载下来的图（§14.4）。
     */
    @Test
    public void testGetFileContent_公章图走inline() throws Exception {
        byte[] content = {1, 2, 3};
        FileDO file = sealFile(3L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(stream(content));
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        assertTrue(response.getHeader("Content-Disposition").startsWith("inline"),
                "公章图必须是 inline，否则渲染期注入的印章会变成一次下载");
    }

    /**
     * 🔴 第二道上限：库里没有记录（私有化非 S3 部署的常态）时，事前那道判不了，
     * 只能靠事中计数掐断 —— 而计量值必须是<b>真出去的</b>那部分，不是上限。
     *
     * <p>这一道防的不是 OOM（流式已经防住了），是<b>出口流量成本</b>：
     * 一次匿名请求把 5 GB 拉过 JVM，账单上是真金白银，而这条路由不限登录。
     */
    @Test
    public void testGetFileContent_事中触到上限就掐断且计量真出去的字节() throws Exception {
        byte[] content = new byte[100 * 1024];
        FileDO file = sealFile(null);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(10_000L);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(stream(content));
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        // 缓冲区 8 KB：第一块写得下，第二块越界 → 整块不写。状态码改不了，只能掐断
        assertEquals(200, response.getStatus());
        assertEquals(8192, response.getContentAsByteArray().length);
        verify(fileService).recordRelayDownload(eq(file), eq(8192L), anyLong());
    }

    /**
     * 🔴 库里没有记录时仍然要能下载（白名单第二条：带一枚有效令牌），
     * 只是没法计量 —— 而「没法计量」是 {@code FileService} 那边 WARN 的事，
     * 控制器必须如实把 {@code null} 传下去，不能因为计量不了就拒绝服务。
     */
    @Test
    public void testGetFileContent_没有文件记录时照常下载并把null交给计量() throws Exception {
        byte[] content = {1, 2, 3};
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(null);
        givenAllowed(null);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(stream(content));
        MockHttpServletResponse response = new MockHttpServletResponse();

        call(response, null);

        assertEquals(200, response.getStatus());
        assertArrayEquals(content, response.getContentAsByteArray());
        // 文件名退回按路径取
        assertTrue(response.getHeader("Content-Disposition").contains("a.png"),
                "没有记录时文件名应当退回路径的最后一段");
        verify(fileService).recordRelayDownload(isNull(), eq(3L), anyLong());
    }

    /**
     * 🔴 计量落库失败<b>必须吞掉</b> —— 与 {@code presignGetUrl} 那边刻意不对称。
     *
     * <p>那边计量失败会让签发一起失败（不写行 = 静默白送流量）；这边的字节<b>已经出去了</b>，
     * 抛出去只会让一次成功的下载在客户端表现为失败，用户会重下一次 —— 流量翻倍，而计量仍然没落上。
     */
    @Test
    public void testGetFileContent_计量失败不能把一次成功的下载变成失败() throws Exception {
        byte[] content = {1, 2, 3};
        FileDO file = sealFile(3L);
        when(fileService.getFileByConfigIdAndPath(CONFIG_ID, PATH)).thenReturn(file);
        givenAllowed(file);
        when(fileService.getRelayMaxDownloadBytes()).thenReturn(CAP);
        when(fileService.getFileContentStream(CONFIG_ID, PATH)).thenReturn(stream(content));
        doThrow(new RuntimeException("计量库连不上"))
                .when(fileService).recordRelayDownload(any(), anyLong(), anyLong());
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertDoesNotThrow(() -> call(response, null));

        assertEquals(200, response.getStatus());
        assertArrayEquals(content, response.getContentAsByteArray());
    }

    private void call(MockHttpServletResponse response, String relayToken) throws Exception {
        fileController.getFileContent(request(), response, CONFIG_ID, relayToken);
    }

    /**
     * 桩住「判据放行」。
     *
     * <p>🔴 用 {@code same(file)} 而不是 {@code eq(file)}：{@code FileDO} 没有重写
     * {@code equals}，两者此刻等价，但 {@code same} 把「必须是同一行」这件事写在脸上 ——
     * 而 {@code file} 为 {@code null} 时 {@code eq(null)} 会与 {@code isNull()} 重载歧义，
     * {@code same(null)} 不会。
     */
    private void givenAllowed(FileDO file) {
        when(fileService.isRelayDownloadAllowed(eq(CONFIG_ID), eq(PATH), same(file), isNull()))
                .thenReturn(true);
    }

    /** 桩住「判据拒绝」，令牌可以是 {@code null}（没带）也可以是一枚无效的 */
    private void givenDenied(FileDO file, String relayToken) {
        when(fileService.isRelayDownloadAllowed(eq(CONFIG_ID), eq(PATH), same(file), eq(relayToken)))
                .thenReturn(false);
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/admin-api/infra/file/" + CONFIG_ID + "/get/" + PATH);
        return request;
    }

    private static InputStream stream(byte[] content) {
        return new ByteArrayInputStream(content);
    }

    private static FileDO sealFile(Long size) {
        return new FileDO().setId(4096L).setConfigId(CONFIG_ID).setPath(PATH)
                .setName("a.png").setType("image/png").setSize(size)
                .setBizType(FileBizTypeEnum.QLZG_SEAL.getBizType()).setTenantId(121L);
    }

}
