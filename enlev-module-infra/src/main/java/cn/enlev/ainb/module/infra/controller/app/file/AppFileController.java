package cn.enlev.ainb.module.infra.controller.app.file;

import cn.hutool.core.io.IoUtil;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FileCreateReqVO;
import cn.enlev.ainb.module.infra.controller.admin.file.vo.file.FilePresignedUrlRespVO;
import cn.enlev.ainb.module.infra.controller.app.file.vo.AppFileUploadReqVO;
import cn.enlev.ainb.module.infra.service.file.FileService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 用户 App 的文件存储接口。
 *
 * <h3>🔴 三个端点一律需要登录态（方案 §1.9 B5 的安全那一半）</h3>
 * 原来的口径自相矛盾：{@code upload} 与 {@code create} 挂着 {@code @PermitAll}，
 * 而 {@code presigned-url} 没有 —— 于是「匿名可以把文件塞进堆」这条最贵的路是敞开的，
 * 反倒是最便宜的签发口要登录。这是口径问题不是功能问题，I0 统一成「全部需要登录态」：
 * App 端没有匿名上传的正当场景，而 {@code IoUtil.readBytes} 是全量入堆的，
 * 8 个并发 500 MB 上传就是 4 GB 堆 —— 全表唯一的「无需登录即可打挂服务」入口（B11）。
 *
 * <p>🔴 <b>绝不在本类新增过堆下载端点</b>。B5 的功能那一半（App 端看不了报告）在 I27 补，
 * 补的是「调用 presign-get 的能力」—— App 直连对象存储，与 Web 同一条路。
 * 在这里加一个 download 接口，等于让「文件不走服务端中转」这条要求（三轮要求 5）在移动端重新破一次。
 *
 * <h3>🔴 那句「登录态」指的是【会员】登录态，而本部署签不出会员 token —— 三个端点此刻对谁都不可达</h3>
 * 用户类型由 URL 前缀约定死：{@code WebFrameworkUtils#getLoginUserType} 见 {@code /admin-api} 即 ADMIN、
 * 见 {@code /app-api} 即 MEMBER，而 {@code TokenAuthenticationFilter} 会拿 token 里的 userType 去比它，
 * 不符就抛 {@code AccessDeniedException("错误的用户类型")}，再由 {@code GlobalExceptionHandler}
 * 翻成通用的 {@code 403 没有该操作权限} —— <b>真实原因只在后端那条 WARN 里，响应体上看不出</b>。
 * member 模块已随「清除未用上的模块」整体删除，移动端连的又是 {@code admin-api}，
 * 于是本部署没有任何一条路能签出 MEMBER token。
 *
 * <p>实测（2026-11-05，超管 token + tenant-id 1）：同一个 token 打 {@code /admin-api/infra/file/upload}
 * 返回 {@code code = 0} 与文件 URL，打 {@code /app-api/infra/file/upload} 返回 403；
 * 更能定位的是那个挂着 {@code @PermitAll} 的 {@code /app-api/system/dict-data/type} ——
 * <b>匿名请求 200，带上同一个超管 token 反而 403</b>，即这道 403 与权限点、与 {@code @PreAuthorize} 无关，
 * 别再去授权树里找。结论：B11 要的「匿名不能把文件塞进堆」被关得比要求更死（事实上无人可达），
 * 那三条 {@code @RateLimiter} 也随之永远不会触发；留着它们是为将来接会员体系时立刻生效，
 * <b>不要以为现在有限流在挡</b>。真要恢复 App 上传，先决条件是移动端换成会员登录（归 I27），
 * 不是在这里加 {@code @PermitAll}，也不是把它挪到 {@code controller.admin} 下。
 */
@Tag(name = "用户 App - 文件存储")
@RestController
@RequestMapping("/infra/file")
@Validated
@Slf4j
public class AppFileController {

    @Resource
    private FileService fileService;

    @PostMapping("/upload")
    @Operation(summary = "上传文件")
    @Parameter(name = "file", description = "文件附件", required = true,
            schema = @Schema(type = "string", format = "binary"))
    @RateLimiter(time = 1, timeUnit = TimeUnit.MINUTES, count = 120,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<String> uploadFile(@Valid AppFileUploadReqVO uploadReqVO) throws Exception {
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
    @RateLimiter(time = 1, timeUnit = TimeUnit.MINUTES, count = 600,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<FilePresignedUrlRespVO> getFilePresignedUrl(
            @RequestParam("name") String name,
            @RequestParam(value = "directory", required = false) String directory) {
        return success(fileService.presignPutUrl(name, directory));
    }

    @PostMapping("/create")
    @Operation(summary = "创建文件", description = "模式二：前端上传文件：配合 presigned-url 接口，记录上传了上传的文件")
    @RateLimiter(time = 1, timeUnit = TimeUnit.MINUTES, count = 600,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<Long> createFile(@Valid @RequestBody FileCreateReqVO createReqVO) {
        return success(fileService.createFile(createReqVO));
    }

}
