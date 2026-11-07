package cn.enlev.ainb.module.qlzg.controller.admin.file;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetRespVO;
import cn.enlev.ainb.module.qlzg.service.file.QlzgFileAccessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.TimeUnit;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * 启凌智估的文件读取 Controller
 *
 * <h3>🔴 这个端点<b>没有</b> {@code @PreAuthorize}，而它<b>不是</b>漏了</h3>
 * 需要的权限点取决于文件是哪一类（资料 / 报告 / 案例佐证各要自己的 {@code :query}），
 * 而那是查了库才知道的，注解表达不了。判定改在
 * {@code QlzgFileAccessServiceImpl} 里做，那里先过一道「三个 {@code :query}
 * 一个都不持有就直接 403」的粗闸，所以<b>未授权的人连一次库都查不到</b>。
 *
 * <p>⚠️ 因此本端点<b>刻意不新造</b> {@code qlzg:file:presign} 这个权限串 ——
 * 一个新权限串在没有对应按钮菜单时会建出一条 {@code menu_id = NULL} 的承载行，
 * 而 {@code default_effect = DENY}，结果是所有非超管静默失去下载能力、全程 200 无异常。
 * 复用 {@code :query} 是 qlzg 既有的先例（四个宿主的导出就是这么做的）。
 *
 * <h3>🔴 限流不是可选的（方案 §1.9 B11）</h3>
 * presign-get 是「免费签发对象存储读凭证」的入口，比下载端点本身更值钱：
 * 一次签发就是一条能被转发出去的直链，而每一次签发还会在
 * {@code infra_file_usage_log} 落一行 —— 一个循环脚本能把机构的流量账单刷穿，
 * 那是真金白银。阈值与 {@code /qlzg/material/read-url} 取同一个数（600/分钟/用户），
 * 两者是同一件事的两个入口，给不同的数只会让人以为其中一个有特别的理由。
 *
 * <p>⚠️ 超限时的表现是 <b>HTTP 200 + 响应体里 {@code code = 429}</b>，
 * 不是一个真的 429 —— 本仓所有错误都走 {@code CommonResult}（前端 axios 拦截器依赖它）。
 * 用 {@link UserRateLimiterKeyResolver} 而不是 {@code DefaultRateLimiterKeyResolver}：
 * 后者会把方法参数折进 Key，而这里的参数每次都可能不同，
 * 折进去的话桶数等于请求数，限流永远不触发<b>且不报错</b>。
 *
 * <h3>🔴 这里<b>没有</b>、也<b>永远不该有</b> {@code GET /qlzg/file/download/{id}}</h3>
 * 方案 §1.9 B1 明确不做：那个端点无论加多少校验，字节都要从对象存储过一遍 JVM 堆，
 * 8 个并发 500 MB 就打爆 2–4 GB 的堆。「过了堆」与「没鉴权」是两件独立的事，
 * 前者由 B4（中转路由的护栏）处置，后者由本端点处置，
 * 加一个「有鉴权的过堆下载」只会把两件事重新搅在一起。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - 启凌智估文件读取")
@RestController
@RequestMapping("/qlzg/file")
@Validated
public class QlzgFileController {

    @Resource
    private QlzgFileAccessService fileAccessService;

    @PostMapping("/presign-get")
    @Operation(summary = "签发一条短时效的读取地址（并按用途记一条下行计量）",
            description = "🔴 前端拿到 url 之后直连对象存储，字节不过服务端。"
                    + "presigned=false 时 url 是服务端中转路由（非 S3 介质的常态，不是错误）。"
                    + "🔴 每次调用都会记一条计量，所以它必须是「点击那一刻」调，"
                    + "不能在列表渲染时预取 —— 预取 20 个地址、用户只点 1 个，账单上就是 20 次下行。"
                    + "⚠️ 直链会在 expireSeconds 之后失效（浏览器内嵌 PDF 的分段加载也会撞上），"
                    + "过期之后重新调本端点即可，一次一签是刻意的")
    @RateLimiter(count = 600, time = 1, timeUnit = TimeUnit.MINUTES,
            keyResolver = UserRateLimiterKeyResolver.class)
    public CommonResult<QlzgFilePresignGetRespVO> presignGet(
            @Valid @RequestBody QlzgFilePresignGetReqVO reqVO) {
        return success(fileAccessService.presignGet(reqVO));
    }

}
