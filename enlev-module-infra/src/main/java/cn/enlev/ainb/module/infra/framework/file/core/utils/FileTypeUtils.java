package cn.enlev.ainb.module.infra.framework.file.core.utils;

import cn.hutool.core.io.IoUtil;
import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import jakarta.servlet.http.HttpServletResponse;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.Tika;
import org.apache.tika.mime.MimeTypeException;
import org.apache.tika.mime.MimeTypes;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 文件类型 Utils
 *
 * <p>⚠️ 本类同时收着 {@link #writeAttachment} 的<b>流式对应物</b>
 * （{@link #writeAttachmentHeaders} + {@link #copyCounting}）。
 * 后两个方法严格说不是「文件类型」的事，但把它们放在别处的代价是
 * 「同一个响应的头怎么设」这件事有两份实现 ——
 * 而这两份一旦漂移，表现是同一个文件在两条路由上下载出来行为不同，
 * 排查的人会去看存储、看鉴权，不会去看两个工具类。
 *
 * @author 芋道源码
 */
@Slf4j
public class FileTypeUtils {

    /**
     * 流式拷贝的缓冲区大小。
     *
     * <p>⚠️ 8 KB 是 Tomcat 输出缓冲区的默认量级：再大不会让下载更快（瓶颈在对象存储的
     * 单连接吞吐），只会让「过堆」这件事重新变得可观 —— 方案 §1.9 B4 的全部意义就是
     * 让 JVM 里<b>任何时刻</b>只驻留一个缓冲区。
     */
    private static final int COPY_BUFFER_SIZE = 8 * 1024;

    private static final Tika TIKA = new Tika();

    /**
     * 获得文件的 mineType，对于 doc，jar 等文件会有误差
     *
     * @param data 文件内容
     * @return mineType 无法识别时会返回“application/octet-stream”
     */
    @SneakyThrows
    public static String getMineType(byte[] data) {
        return TIKA.detect(data);
    }

    /**
     * 已知文件名，获取文件类型，在某些情况下比通过字节数组准确，例如使用 jar 文件时，通过名字更为准确
     *
     * @param name 文件名
     * @return mineType 无法识别时会返回“application/octet-stream”
     */
    public static String getMineType(String name) {
        return TIKA.detect(name);
    }

    /**
     * 在拥有文件和数据的情况下，最好使用此方法，最为准确
     *
     * @param data 文件内容
     * @param name 文件名
     * @return mineType 无法识别时会返回“application/octet-stream”
     */
    public static String getMineType(byte[] data, String name) {
        return TIKA.detect(data, name);
    }

    /**
     * 根据 mineType 获得文件后缀
     *
     * 注意：如果获取不到，或者发生异常，都返回 null
     *
     * @param mineType 类型
     * @return 后缀，例如说 .pdf
     */
    public static String getExtension(String mineType) {
        try {
            return MimeTypes.getDefaultMimeTypes().forName(mineType).getExtension();
        } catch (MimeTypeException e) {
            log.warn("[getExtension][获取文件后缀({}) 失败]", mineType, e);
            return null;
        }
    }

    /**
     * 返回附件
     *
     * @param response 响应
     * @param filename 文件名
     * @param content  附件内容
     */
    public static void writeAttachment(HttpServletResponse response, String filename, byte[] content) throws IOException {
        // 设置 header 和 contentType
        String mineType = getMineType(content, filename);
        response.setContentType(mineType);
        // 设置内容显示、下载文件名：https://www.cnblogs.com/wq-9/articles/12165056.html
        if (isImage(mineType)) {
            // 参见 https://github.com/YunaiV/ruoyi-vue-pro/issues/692 讨论
            response.setHeader("Content-Disposition", buildContentDisposition("inline", filename));
        } else {
            response.setHeader("Content-Disposition", buildContentDisposition("attachment", filename));
        }
        // 针对 video 的特殊处理，解决视频地址在移动端播放的兼容性问题
        if (StrUtil.containsIgnoreCase(mineType, "video")) {
            response.setHeader("Accept-Ranges", "bytes");
            response.setHeader("Content-Length", String.valueOf(content.length));
        }
        // 输出附件
        IoUtil.write(response.getOutputStream(), false, content);
    }

    /**
     * 只设响应头、<b>不</b>写字节 —— {@link #writeAttachment} 的流式对应物
     *
     * <p>🔴 MIME 类型必须由调用方给，本方法<b>刻意不做</b>基于内容的嗅探：
     * {@code TIKA.detect(data, filename)} 需要完整的字节数组，
     * 而流式的全部意义就是「字节永远不聚成数组」。调用方应当传 {@code infra_file.type}
     * （上传那一刻已经按内容嗅探过并存了下来），缺值时退回按文件名嗅探。
     *
     * <p>🔴 {@code Content-Length} 设不设，是本方法与 {@code writeAttachment} 唯一的语义差别，
     * 而且是<b>刻意</b>的：设了而实际字节数不足时，浏览器报
     * {@code ERR_CONTENT_LENGTH_MISMATCH}，用户看到的是「下载失败」；
     * 不设则容器改用分块传输编码，提前结束时它会<b>正常收尾</b>，
     * 用户拿到一个短了半截的文件而界面说「下载完成」——
     * 后者与本仓最忌讳的那一类故障同形（全程 200、无异常、无日志）。
     * 所以：能拿到声明大小就一定设。
     *
     * @param mineType      MIME 类型，🔴 不能为空（{@code setContentType(null)} 会让容器
     *                      退回按后缀猜，而公章图那种无后缀场景会猜成 {@code application/octet-stream}，
     *                      于是 {@code <img src>} 里裂开）
     * @param contentLength 已知的字节数；为 {@code null} 时不设 {@code Content-Length}
     */
    public static void writeAttachmentHeaders(HttpServletResponse response, String filename,
                                              String mineType, Long contentLength) {
        response.setContentType(mineType);
        // 设置内容显示、下载文件名：与 writeAttachment 共用同一个构造器，两份口径不会漂
        if (isImage(mineType)) {
            response.setHeader("Content-Disposition", buildContentDisposition("inline", filename));
        } else {
            response.setHeader("Content-Disposition", buildContentDisposition("attachment", filename));
        }
        // 针对 video 的特殊处理，解决视频地址在移动端播放的兼容性问题
        if (StrUtil.containsIgnoreCase(mineType, "video")) {
            response.setHeader("Accept-Ranges", "bytes");
        }
        if (contentLength != null && contentLength >= 0) {
            response.setHeader("Content-Length", String.valueOf(contentLength));
        }
    }

    /**
     * 一次流式拷贝的结果
     *
     * @param bytes     <b>实际写出去</b>的字节数，🔴 不是「读到的」。掐断时最后一块
     *                  一个字节都不写，所以这个值恒 {@code <= maxBytes}，可以直接拿去计量
     * @param truncated 是否因为触到上限而提前停下。🔴 它必须由返回值带出来而不能靠
     *                  {@code bytes > maxBytes} 推断：推断不出来（见上一条），
     *                  而「静默给了半截文件」与「如实掐断并留一条 WARN」是两件不同的事
     */
    public record CopyResult(long bytes, boolean truncated) {
    }

    /**
     * 边写边计数，触到上限就掐断 —— 方案 §1.9 B4 的「{@code CountingInputStream}」那一步
     *
     * <p>🔴 这里<b>刻意不用</b> {@code StreamingResponseBody}：它会把拷贝挪到
     * Spring MVC 的异步执行器上，而本仓那个执行器的解析结果是
     * <b>{@code SimpleAsyncTaskExecutor}</b>（容器里有 4 个 {@code TaskExecutor} 候选、
     * 且没有一个叫 {@code taskExecutor}，见 AGENTS.md「部署与配置纪律」里 {@code @Async} 那一条的实测）——
     * 每任务新建一个线程、无上界。一条 {@code @PermitAll} 的下载路由挂上它，
     * 等于把「限流 120 次/分钟/IP」的护栏换成了「每个并发下载一个新线程」。
     * 直接在请求线程上写 {@code response.getOutputStream()} 一样不过堆，代价只是占住那个 Tomcat 线程，
     * 而这个线程本来就在等对象存储的字节。
     *
     * <p>⚠️ 掐断之后<b>已经改不了状态码了</b>（响应头早已提交），能做的只有「不再写」。
     * 于是超限有两道处置，缺一不可：
     * <ol>
     *   <li><b>事前</b>按库里声明的 {@code size} 判 —— 响应还没提交，能回<b>真的 413</b>；</li>
     *   <li><b>事中</b>按实际计数判 —— 兜住「{@code size} 是存量行的 NULL」与
     *       「声明值与实际不符」两种情况，此时只能掐断 + WARN。</li>
     * </ol>
     * 🔴 事中这一道防的<b>不是 OOM</b>（流式已经防住了），是<b>出口流量成本</b>：
     * 一次匿名请求把 5 GB 拉过 JVM，账单上是真金白银，而这条路由不限登录。
     *
     * @param maxBytes 单次上限（字节）；调用方负责传一个正数
     * @return 拷贝结果，见 {@link CopyResult}
     */
    public static CopyResult copyCounting(InputStream in, OutputStream out, long maxBytes) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long total = 0L;
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (total + read > maxBytes) {
                // 🔴 这一块一个字节都不写：写了就突破上限，而计量值也会与实际上限对不上
                return new CopyResult(total, true);
            }
            out.write(buffer, 0, read);
            total += read;
        }
        out.flush();
        return new CopyResult(total, false);
    }

    private static String buildContentDisposition(String dispositionType, String filename) {
        return StrUtil.format("{};filename=\"{}\";filename*=UTF-8''{}",
                dispositionType, buildFallbackFilename(filename), HttpUtils.encodeUrlPathSegment(filename));
    }

    private static String buildFallbackFilename(String filename) {
        if (StrUtil.isEmpty(filename)) {
            return "download";
        }
        StringBuilder result = new StringBuilder(filename.length());
        for (int i = 0; i < filename.length(); i++) {
            char ch = filename.charAt(i);
            if (ch == '"' || ch == '\\') {
                result.append('\\').append(ch);
            } else if (ch >= 0x20 && ch <= 0x7E) {
                result.append(ch);
            } else {
                result.append('_');
            }
        }
        return result.toString();
    }

    /**
     * 判断是否是图片
     *
     * @param mineType 类型
     * @return 是否是图片
     */
    public static boolean isImage(String mineType) {
        return StrUtil.startWith(mineType, "image/");
    }

}
