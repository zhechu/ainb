package cn.enlev.ainb.module.infra.controller.admin.file;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.io.IoUtil;
import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.common.util.http.HttpUtils;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.ClientIpRateLimiterKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.*;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.framework.file.core.utils.FileTypeUtils;
import cn.enlev.ainb.module.infra.service.file.FileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.annotation.security.PermitAll;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 管理后台的文件存储接口。
 *
 * <h3>🔴 本类里的 {@code @RateLimiter} 为什么一会儿按 IP、一会儿按用户</h3>
 * 方案 §1.9 B4 要的是「单 IP / 单用户<b>双维度</b>」，但 {@code @RateLimiter} 不是
 * {@code @Repeatable}，一个方法只能挂一个维度。所以按「这个端点上谁是真正的约束」各取一个：
 * <ul>
 *   <li>{@code @PermitAll} 的过堆下载路由 —— 没有用户身份，按用户限流会把所有匿名请求
 *       塞进同一个桶（userId 恒为 null），于是一个人刷爆全站。只能按 IP。</li>
 *   <li>需要登录的上传与签发端点 —— 按用户。按 IP 会连坐整个 NAT 出口后面的一个机构。</li>
 * </ul>
 * 🔴 这两个解析器的 Key 里<b>不含方法参数</b>（原来含，见
 * {@code UserRateLimiterKeyResolver} 的类注释）。含参数的时候 {@code presigned-url}
 * 的桶是「用户 × 文件名」—— 换一个文件名就是一个新桶，那个 600/min 的上限
 * 实际上限的是「同一个文件名每分钟签 600 次」，等于没限。而这条端点签的是对象存储的
 * <b>写入</b>凭证，是本类里最值钱的一个。
 *
 * ⚠️ 超限抛的是 {@code ServiceException(TOO_MANY_REQUESTS)}，经 {@code GlobalExceptionHandler}
 * 出来是 <b>HTTP 200 + 响应体里 code = 429</b>，这是本仓所有 {@code @RateLimiter} 的一致行为，
 * 不要以为它会回真的 429 状态码。
 */
@Tag(name = "管理后台 - 文件存储")
@RestController
@RequestMapping("/infra/file")
@Validated
@Slf4j
public class FileController {

    @Resource
    private FileService fileService;

    @PostMapping("/upload")
    @Operation(summary = "上传文件", description = "模式一：后端上传文件")
    @Parameter(name = "file", description = "文件附件", required = true,
            schema = @Schema(type = "string", format = "binary"))
    // 🔴 B11：这是全量入堆的入口（IoUtil.readBytes），单次上限由 spring.servlet.multipart
    //    的 max-file-size（16 MB）兜住，但次数没人管过 —— 不限流的话并发几十次就能把堆吃光
    @RateLimiter(time = 1, timeUnit = TimeUnit.MINUTES, count = 120,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<String> uploadFile(@Valid FileUploadReqVO uploadReqVO) throws Exception {
        MultipartFile file = uploadReqVO.getFile();
        byte[] content = IoUtil.readBytes(file.getInputStream());
        return success(fileService.createFile(content, file.getOriginalFilename(),
                uploadReqVO.getDirectory(), file.getContentType()));
    }

    @GetMapping("/presigned-url")
    @Operation(summary = "获取文件预签名地址（上传）", description = "模式二：前端上传文件：用于前端直接上传七牛、阿里云 OSS 等文件存储器")
    @Parameters({
            @Parameter(name = "name", description = "文件名称", required = true),
            @Parameter(name = "directory", description = "文件目录")
    })
    // 🔴 B11：这个端点比下载端点更值钱 —— 它在免费签发对象存储的【写入】凭证，
    //    一个泄露的 presign-put URL = 任何人可往桶里写任意文件（还能写满 1 TB）。
    //    count 放得比 upload 宽：签发本身不过堆、不读字节，成本只有一次 SDK 调用。
    //    ⚠️ 600 是「一个用户一分钟能签多少个」，不是「能签多少种文件名」——
    //    解析器的 Key 里不含参数之后这才是真话，之前它是按文件名分桶的（见类注释）。
    //    🔴 启凌智估的分批上传（I1）【不走这个端点】：它调 FileApi#presignPutUrl 做模块间调用，
    //    一次 prepare 就在服务端把整批签完，所以这里的额度不会被一次拖拽 500 份吃光
    @RateLimiter(time = 1, timeUnit = TimeUnit.MINUTES, count = 600,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<FilePresignedUrlRespVO> getFilePresignedUrl(
            @RequestParam("name") String name,
            @RequestParam(value = "directory", required = false) String directory) {
        return success(fileService.presignPutUrl(name, directory));
    }

    @PostMapping("/create")
    @Operation(summary = "创建文件", description = "模式二：前端上传文件：配合 presigned-url 接口，记录上传了上传的文件")
    public CommonResult<Long> createFile(@Valid @RequestBody FileCreateReqVO createReqVO) {
        return success(fileService.createFile(createReqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "获得文件")
    @Parameter(name = "id", description = "编号", required = true)
    @PreAuthorize("@ss.hasPermission('infra:file:query')")
    public CommonResult<FileRespVO> getFile(@RequestParam("id") Long id) {
        return success(BeanUtils.toBean(fileService.getFile(id), FileRespVO.class));
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除文件")
    @Parameter(name = "id", description = "编号", required = true)
    @PreAuthorize("@ss.hasPermission('infra:file:delete')")
    public CommonResult<Boolean> deleteFile(@RequestParam("id") Long id) throws Exception {
        fileService.deleteFile(id);
        return success(true);
    }

    @DeleteMapping("/delete-list")
    @Operation(summary = "批量删除文件")
    @Parameter(name = "ids", description = "编号列表", required = true)
    @PreAuthorize("@ss.hasPermission('infra:file:delete')")
    public CommonResult<Boolean> deleteFileList(@RequestParam("ids") List<Long> ids) throws Exception {
        fileService.deleteFileList(ids);
        return success(true);
    }

    /**
     * 过堆中转下载 —— 方案 §1.9 B1 / B4 的<b>兜底通道</b>，不是主路径
     *
     * <h3>🔴 这条路由是 {@code @PermitAll} + {@code @TenantIgnore}，而它<b>没有</b>被删掉</h3>
     * 通用下载已经改走 {@code POST /qlzg/file/presign-get}（登录态 + 租户校验 + 权限校验 +
     * 计量 + 短时效签名，前端直连对象存储）。这条路只剩两种合法流量：
     * ① {@code QLZG_SEAL} 白名单（公章图必须服务端注入，前端永远拿不到原图，§14.4）；
     * ② 存储器不支持 presign 的私有化部署（LOCAL / DB / FTP / SFTP 物理上没有替代通道，B10），
     *    而这一支<b>必须带 {@code relay_token}</b> —— 那枚令牌是 {@code presignGetUrl} 在能力回落时
     *    当场铸的，短时效、一次一签、且与 {@code (configId, path)} 绑死。
     * 判据在 {@code FileService#isRelayDownloadAllowed}，返回 false 一律 <b>403 而不是 404</b>。
     *
     * <h3>🔴 第 ② 支以前<b>不需要</b>任何凭证，那是一个跨租户的匿名下载洞（缺陷 #111）</h3>
     * 老判据写的是「存储器不支持 presign 就放行」，而本机 / 私有化部署的主存储器恰恰是 LOCAL，
     * 于是那一句在生产形态下<b>恒真</b>：不带登录态、不带 {@code tenant-id}，
     * 只要猜得到 {@code configId} 与 {@code path}（两者都在库里的 {@code url} 列上、
     * 而 {@code url} 会随 RespVO 发给每一个看得见那份报告的租户）就能拉到别的租户的报告 docx。
     * 2026-11-06 实测：HTTP 200、6291 字节、{@code infra_file_usage_log} 落了一行 {@code RELAY}
     * —— 也就是说它<b>不是偷偷漏的，是记账记着的</b>：账单对得上，鉴权压根没发生。
     *
     * <p>⚠️ 修法不是给这条路由加登录态：方案 §1.9 逐字否掉了那条路
     * （「加了鉴权它仍然是过堆中转」），而且本仓鉴权走 {@code Authorization} 头，
     * {@code window.open} / {@code <img src>} 这类浏览器原生请求带不上它，前端 7 处直链会一起断。
     * 铸一枚<b>与对象存储预签名同构</b>的令牌才是对齐的做法：同样是短 TTL、同样一次一签、
     * 同样由服务端在签发那一刻决定给不给 —— 前端拿到什么就用什么，不需要改一处调用方式。
     *
     * <h3>🔴 令牌走 query 参数，不走请求头</h3>
     * 理由同上：这条路是给浏览器原生请求（{@code <img src>} 渲染公章图、{@code window.open} 下载）
     * 用的，那些请求<b>发不出自定义头</b>。代价是令牌会出现在访问日志与 Referer 里 ——
     * 而它是一次性的、且 60–300 秒就过期，被捡到也用不了，这个代价是可接受的。
     * 参数名 {@code FileService#RELAY_TOKEN_PARAM}，刻意与 {@code presign_id} 区分：
     * 后者属于对象存储签名，要被 {@code FileUsageReconcileJob} 拿去对账。
     *
     * <h3>🔴 字节不再全量入堆（B4）</h3>
     * 原来是 {@code getFileContent} 拿一个完整的 {@code byte[]} 再交给 {@code writeAttachment} ——
     * 8 个并发 500 MB 就打爆 2–4 GB 的堆，而且<b>没有流式就没有准确的字节计数点</b>
     * （性能与计量是同一个改动）。现在改成边读边写、边写边计数，JVM 里任何时刻只驻留一个 8 KB 缓冲区。
     *
     * <p>⚠️ 非 S3 存储（正是上面第 ② 种流量）的实现仍然是整份进堆的 ——
     * {@code FileClient#getContentStream} 的 default 实现拿 {@code getContent} 的结果包一个
     * {@code ByteArrayInputStream}。这是那四种介质的实现现状，不是本方法能修的，
     * 而它们恰好也是私有化单机部署、并发量最小的那一种。
     *
     * <h3>🔴 上限是<b>两道</b>，不是一道</h3>
     * 事前按库里声明的 {@code size} 判，响应还没提交 → 能回<b>真的 413</b>；
     * 事中按实际计数判 → 已经改不了状态码，只能掐断 + WARN。
     * 事中那一道防的<b>不是 OOM</b>（流式已经防住了），是<b>出口流量成本</b>：
     * 一次匿名请求把 5 GB 拉过 JVM，账单上是真金白银，而这条路由不限登录。
     *
     * <h3>🔴 计量在字节写完之后落，且失败必须吞掉</h3>
     * 与 {@code presignGetUrl} 那边刻意不对称：那边计量失败会让签发一起失败（不写行 = 静默白送流量），
     * 这边的字节<b>已经出去了</b>，抛出去只会让一次成功的下载在客户端表现为失败 ——
     * 用户会重下一次，流量翻倍，而计量仍然没落上。详见 {@code FileService#recordRelayDownload}。
     */
    @GetMapping("/{configId}/get/**")
    @PermitAll
    @TenantIgnore
    @RateLimiter(time = 1, timeUnit = TimeUnit.MINUTES, count = 120,
            keyResolver = ClientIpRateLimiterKeyResolver.class)
    @Operation(summary = "下载文件", description = "🔴 过堆中转的兜底通道，已收窄成白名单，详见方法注释")
    @Parameters({
            @Parameter(name = "configId", description = "配置编号", required = true),
            @Parameter(name = FileService.RELAY_TOKEN_PARAM,
                    description = "🔴 中转令牌，由 presign-get 在存储器不支持直连签名时铸出；"
                            + "短时效、一次一签。公章图那一类白名单文件不需要它")
    })
    public void getFileContent(HttpServletRequest request,
                               HttpServletResponse response,
                               @PathVariable("configId") Long configId,
                               @RequestParam(value = FileService.RELAY_TOKEN_PARAM, required = false)
                               String relayToken) throws Exception {
        // 获取请求的路径
        // 🔴 用的是 getRequestURI()，它【不含】query string —— 所以 relay_token 挂在 ? 后面
        //    不会污染 path。这一点是「令牌能不能走 query 参数」的前提，换成 getRequestURL()
        //    或 getQueryString() 都会把 path 算错，而算错的后果是「令牌有效但路径对不上 → 403」，
        //    看着像令牌丢了
        String path = StrUtil.subAfter(request.getRequestURI(), "/get/", false);
        if (StrUtil.isEmpty(path)) {
            throw new IllegalArgumentException("结尾的 path 路径必须传递");
        }
        // 解码，解决中文、%、+ 等特殊字符路径的问题
        // https://gitee.com/zhijiantianya/ruoyi-vue-pro/pulls/807/
        // https://gitee.com/zhijiantianya/ruoyi-vue-pro/pulls/1432/
        path = HttpUtils.decodeUrlPath(path);

        // 🔴 先查记录、再判白名单、最后才读字节。原来是先 getFileContent 把整个文件从对象存储拉进堆，
        //    再 selectLatestByConfigIdAndPath 取文件名 —— 于是一次越权探测的代价是「一次完整的存储读取」，
        //    而这条路是 @PermitAll 的、不限次数。判据必须在花钱的动作之前。
        FileDO file = fileService.getFileByConfigIdAndPath(configId, path);
        // 🔴 B1：这条路由是 @PermitAll + @TenantIgnore，任何人拿到 URL 就能下载任意租户的文件。
        //    修法不是「加鉴权」—— 加了鉴权它仍然是过堆中转，8 个并发 500 MB 就打爆 2–4 GB 的堆；
        //    而是收窄成白名单 + 给白名单外那一支铸一次性令牌，通用下载改走 presign-get 直连对象存储。
        //    判据见 FileService#isRelayDownloadAllowed。
        //    ⚠️ 令牌在这一句里就被【消费】了（Redis DEL），所以它必须留在所有花钱动作之前 ——
        //    但也不能挪到更早：判据的第一条是 biz_type 白名单，公章图那一支压根没有令牌，
        //    先消费会把「不带令牌的合法请求」变成一次无谓的 DEL
        if (!fileService.isRelayDownloadAllowed(configId, path, file, relayToken)) {
            // 🔴 403 而不是 404：要让探测者知道这条路存在但被拒，也让越权尝试在访问日志里可判读
            //    ⚠️ 日志里【不打】令牌原文：它会落进 infra_api_access_log 与运维的 stdout 重定向，
            //       而那两处都是长期留存的；打「有没有带」就够判读了
            log.warn("[getFileContent][configId({}) path({}) 不在过堆下载白名单内（带令牌：{}），已拒绝]",
                    configId, path, StrUtil.isNotEmpty(relayToken));
            writeForbidden(response);
            return;
        }

        // 🔴 B4 第一道上限：库里声明的大小超了就直接 413，一个字节都不读
        long maxBytes = fileService.getRelayMaxDownloadBytes();
        Long declaredSize = file != null ? file.getSize() : null;
        if (declaredSize != null && declaredSize > maxBytes) {
            log.warn("[getFileContent][configId({}) path({}) 声明 {} 字节，超过中转上限 {} 字节，已拒绝]",
                    configId, path, declaredSize, maxBytes);
            writeTooLarge(response, maxBytes);
            return;
        }

        String filename = file != null && StrUtil.isNotEmpty(file.getName()) ? file.getName() : FileUtil.getName(path);
        long start = System.currentTimeMillis();
        FileTypeUtils.CopyResult copied = null;
        // 🔴 流由本方法负责关闭：S3 的实现架在 HTTP 连接上，漏关就把连接漏出池外
        try (InputStream in = fileService.getFileContentStream(configId, path)) {
            if (in == null) {
                log.warn("[getFileContent][configId({}) path({}) 文件不存在]", configId, path);
                response.setStatus(HttpStatus.NOT_FOUND.value());
                return;
            }
            // 🔴 流式拿不到完整字节，所以不能按内容嗅探 MIME：用上传时存下来的那一列，
            //    缺值时退回按文件名嗅探（存量行有 type 为空的情况）
            String mineType = file != null && StrUtil.isNotEmpty(file.getType())
                    ? file.getType() : FileTypeUtils.getMineType(filename);
            FileTypeUtils.writeAttachmentHeaders(response, filename, mineType, declaredSize);
            copied = FileTypeUtils.copyCounting(in, response.getOutputStream(), maxBytes);
        } finally {
            // 🔴 掐断（触到事中上限）时也要把「已经真的出去的字节」记上账 —— 一次不落行就是白送流量，
            //    而白送不留痕迹。copied 只在拷贝正常返回后才有值，所以「拷贝中途抛 IOException」
            //    （客户端断开、存储读失败）这一支是不计量的：那一刻已经无从知道真出去了多少字节，
            //    而编一个数（按上限、按声明大小）都是把「统计不出来」换成「统计错了」。
            //    ⚠️ 这是<b>刻意接受</b>的一处少计：这条路由只服务公章图（几 KB）与非 S3 私有化部署，
            //    而「一次匿名请求拉 5 GB」那种真正贵的场景是被上限<b>正常掐断</b>的，照计量不误
            if (copied != null) {
                recordRelayQuietly(file, copied, System.currentTimeMillis() - start, configId, path, declaredSize);
            }
        }
    }

    /**
     * 把一次中转下载落成一行 {@code RELAY} 计量
     *
     * <p>🔴 异常一律吞掉，理由见 {@code FileService#recordRelayDownload} 的方法注释。
     * 顺带做一件只有这里能做的事：把「库里声明的大小」与「实际吐出的字节」对一下 ——
     * 两者不符说明 {@code infra_file.size} 这一列不可信（B3 之前写入的存量行、
     * 或者同一路径被覆盖上传过），而它的下游影响是<b>出账口径</b>，不是这一个端点。
     */
    private void recordRelayQuietly(FileDO file, FileTypeUtils.CopyResult copied, long durationMs,
                                    Long configId, String path, Long declaredSize) {
        if (copied.truncated()) {
            log.warn("[recordRelayDownload][configId({}) path({}) 实际字节数触到中转上限，已掐断 —— "
                    + "响应头早已提交，改不了状态码，客户端会看到「下载未完成」]", configId, path);
        }
        if (declaredSize != null && declaredSize != copied.bytes()) {
            log.warn("[recordRelayDownload][configId({}) path({}) 库里声明 {} 字节、实际吐出 {} 字节 —— "
                    + "已按实际值计量。infra_file.size 与桶里的对象不一致，出账口径要以 RELAY 行为准]",
                    configId, path, declaredSize, copied.bytes());
        }
        try {
            fileService.recordRelayDownload(file, copied.bytes(), durationMs);
        } catch (Exception e) {
            log.error("[recordRelayDownload][configId({}) path({}) 的计量落库失败，已放过 —— "
                    + "字节已经出去了，让这次下载在客户端表现为失败只会换来一次重下]", configId, path, e);
        }
    }

    /**
     * 回一个真正的 HTTP 403。
     *
     * <p>🔴 不能用 {@code throw exception(...)}：{@code GlobalExceptionHandler} 是
     * {@code @RestControllerAdvice}，所有异常都被翻译成 {@code CommonResult} 并以 <b>HTTP 200</b> 返回，
     * 错误码只在响应体里。对一个吐字节的端点来说，200 + 一段 JSON 既骗过了探测者，
     * 也会被前端当成「下载成功但内容是乱的」。
     * 本仓唯一既有的真非 200 出口就是 {@code getFileContent} 里 NOT_FOUND 分支那行 {@code setStatus}，沿用它。
     */
    @SneakyThrows
    private static void writeForbidden(HttpServletResponse response) {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.TEXT_PLAIN_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("该文件不允许通过此通道下载");
    }

    /**
     * 回一个真正的 HTTP 413（方案 §1.9 B4：「超限直接 413，不给它把堆吃光的机会」）
     *
     * <p>🔴 与 {@link #writeForbidden} 同理，必须是真状态码：这条路由的调用方是
     * {@code <img src>} / {@code <a href>} / 桌面端的直连下载，
     * 它们都不解析 {@code CommonResult}，一个 200 + JSON 会被当成文件内容存下来。
     */
    @SneakyThrows
    private static void writeTooLarge(HttpServletResponse response, long maxBytes) {
        response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
        response.setContentType(MediaType.TEXT_PLAIN_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(StrUtil.format("该文件超过中转下载上限（{} MB），请改用直连对象存储的下载地址",
                maxBytes / 1024 / 1024));
    }
    @GetMapping("/page")
    @Operation(summary = "获得文件分页")
    @PreAuthorize("@ss.hasPermission('infra:file:query')")
    public CommonResult<PageResult<FileRespVO>> getFilePage(@Valid FilePageReqVO pageVO) {
        PageResult<FileDO> pageResult = fileService.getFilePage(pageVO);
        return success(BeanUtils.toBean(pageResult, FileRespVO.class));
    }

}
