package cn.enlev.ainb.module.qlzg.controller.admin.bridge;

import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.infra.enums.metering.FileUsageClientTypeEnum;
import cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo.QlzgBridgeCapabilityRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo.QlzgBridgeChunkUploadReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo.QlzgBridgeDirectoryScanReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo.QlzgBridgeLocalExtractReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.bridge.vo.QlzgBridgeSignReqVO;
import cn.enlev.ainb.module.qlzg.enums.QlzgBridgeCapabilityEnum;
import cn.enlev.ainb.module.qlzg.service.material.QlzgClientTypeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

/**
 * LocalBridge Controller —— 桌面端本机能力的<b>契约面</b>（方案 §9.6 / §13.4.4 / D14）
 *
 * <h3>🔴 五个端点全部返回同一个「当前端不支持 + 该走哪条降级」的信封，这就是 MVP 的交付物</h3>
 * §16.2 那张「只留接口不做实现」的清单里，{@code LocalBridge} 5 个 REST 端点的处置写的是
 * 「MVP 返回『当前端不支持，请用 Web 端』」；D14 ① 的验收断言是「全部端点在 Web 上有降级实现，
 * <b>契约签名一致</b>」。所以本 Controller 在 MVP 期<b>不干任何本机能力的活</b>，它干的是
 * 把签名钉死：I23 的 Electron 调这五个端点、收这个信封、按 {@code degradeTo} 决定走原生还是走降级，
 * 而<b>后端一行不改</b>（D14 ③，也是 I23 的验收前提）。
 *
 * <h3>🔴 请求体刻意是 {@code required = false}：端点得能被当成探针调 —— 而探针必须【不带体】</h3>
 * Web 端要知道「这一项在我这能不能用」，最省事的办法就是调一次这个端点看 {@code nativeSupported}。
 * 若请求体必填（I23 的真实形状里 {@code projectId} / {@code materialId} 都是 {@code @NotNull}），
 * 那么一次纯粹的能力询问就得先凑齐一个业务 id —— 而 {@code report-file} 那一项在没有报告的项目里
 * 根本凑不出来，探针就永远调不通，客户端只能把「服务端怎么说」换成「前端自己写死」，
 * 于是同一件事有了两个真相。I23 把 {@code required} 收回 {@code true} 是安全的：
 * 原生客户端本来就必然带全量载荷，那一步对客户端不可见。
 *
 * <p>⚠️ 但 {@code required = false} 只让【请求体本身】可选，它<b>不</b>关掉 {@code @Valid}：
 * 一旦客户端发了体，Bean Validation 照跑。所以本 Controller 的探针口径是
 * <b>「不带体」</b>，不是「带一个空对象」——发 {@code {}} 会被判成「一个缺字段的原生载荷」，
 * 回 400「projectId 不能为空」。实测（2026-11-04，打真后端）：无体与空体都返回信封，{@code {}} 返回 400。
 * 这个 400 对<b>原生</b>调用方是正确的（它就该被告知少了哪个字段），所以修的是前端那一侧
 * （{@code api/qlzg/bridge/index.ts} 不再兜成 {@code {}}），而不是把 {@code @Valid} 摘掉 ——
 * 摘掉之后 I23 的实现者要是不记得加回来，一个原生客户端就能把 500 KB 的 {@code fieldsJson}
 * 送进 WARN 日志里，那是日志注入与日志膨胀，且同样不报错。
 * 由前端 {@code localBridge.spec.ts} 与后端 {@code QlzgLocalBridgeContractTest} 两侧各钉一条。
 *
 * <h3>🔴 收到真实载荷只 WARN、一个字段都不存</h3>
 * MVP 期任何客户端都不该往这里送 {@code entries} / {@code nativeResult} / 分片摘要 ——
 * 送了说明它以为原生已经实现。这类误解<b>不报错</b>（载荷被丢弃、信封照样返回 200），
 * 所以留一条 WARN 作为唯一线索。特别是 {@code local-extract} 的 {@code nativeResult}：
 * 存下来会让资料的溯源（{@code qlzg_provenance}）指向一段服务端从没读过的正文，
 * 而溯源弹层承诺的「原文快照」（D8 ③）会渲染出一个空快照，与「这份资料没有正文」长得一模一样。
 *
 * <h3>⚠️ 权限点全部复用已有的，不新造 {@code qlzg:bridge:*}</h3>
 * 新权限串在授权树里没有对应的按钮菜单时，{@code PermissionScanRunner} 只建出一条
 * {@code menu_id = NULL} 的承载行，{@code GrantDecisionService#listAllowedMenuIdsInternal}
 * 一句 {@code if (r.getMenuId() == null) continue;} 把它挡在导航集合外，而
 * {@code default_effect = DENY} —— 结果是所有非超管<b>静默</b>失去这个能力，全程 200 无异常。
 * 本 Controller 没有自己的页面，因此按「这一项在业务上属于谁」归位：
 * 目录扫入 / 分片上传归 {@code qlzg:material:create}（它们最终落 {@code /qlzg/material/prepare}），
 * 本地抽取归 {@code qlzg:material:update}（它最终落 {@code /qlzg/material/re-extract}），
 * UKey 签章与本机文件直读归 {@code qlzg:report:query}。真正的签章权限点随 I30 的 {@code sign} 模块一起建。
 *
 * @author 走进新时代
 */
@Tag(name = "管理后台 - LocalBridge（桌面端本机能力契约）")
@RestController
@RequestMapping("/qlzg/bridge")
@Validated
@Slf4j
public class QlzgLocalBridgeController {

    @Resource
    private QlzgClientTypeResolver clientTypeResolver;

    @PostMapping("/directory-scan")
    @Operation(summary = "整目录扫入（本机能力）",
            description = "Web 降级版 = <input webkitdirectory>（I1-f-3 已落地），最终仍调 /qlzg/material/prepare")
    @PreAuthorize("@ss.hasPermission('qlzg:material:create')")
    public CommonResult<QlzgBridgeCapabilityRespVO> directoryScan(
            @Valid @RequestBody(required = false) QlzgBridgeDirectoryScanReqVO reqVO) {
        if (reqVO != null) {
            warnNativePayload(QlzgBridgeCapabilityEnum.DIRECTORY_SCAN, reqVO.getProjectId(),
                    reqVO.getEntries() == null ? null : reqVO.getEntries().size());
        }
        return success(capability(QlzgBridgeCapabilityEnum.DIRECTORY_SCAN));
    }

    @PostMapping("/local-extract")
    @Operation(summary = "本地抽取（OCR + 解析 + 抽字段）",
            description = "Web 降级版不是「不支持」而是服务端抽取：/qlzg/material/re-extract（Tika，I1-d）")
    @PreAuthorize("@ss.hasPermission('qlzg:material:update')")
    public CommonResult<QlzgBridgeCapabilityRespVO> localExtract(
            @Valid @RequestBody(required = false) QlzgBridgeLocalExtractReqVO reqVO) {
        if (reqVO != null) {
            warnNativePayload(QlzgBridgeCapabilityEnum.LOCAL_EXTRACT, reqVO.getMaterialId(),
                    reqVO.getNativeResult() == null ? null : 1);
        }
        return success(capability(QlzgBridgeCapabilityEnum.LOCAL_EXTRACT));
    }

    @PostMapping("/chunk-upload")
    @Operation(summary = "分片流式上传（片号 + 总片数 + 逐片 SHA256）",
            description = "Web 降级版 = presign-put 单次直传（不过服务端堆，D10 ⑥）")
    @PreAuthorize("@ss.hasPermission('qlzg:material:create')")
    public CommonResult<QlzgBridgeCapabilityRespVO> chunkUpload(
            @Valid @RequestBody(required = false) QlzgBridgeChunkUploadReqVO reqVO) {
        if (reqVO != null) {
            warnNativePayload(QlzgBridgeCapabilityEnum.CHUNK_UPLOAD, null,
                    reqVO.getChunkIndex() == null ? null : reqVO.getChunkIndex() + 1);
        }
        return success(capability(QlzgBridgeCapabilityEnum.CHUNK_UPLOAD));
    }

    @PostMapping("/sign-with-ukey")
    @Operation(summary = "UKey 硬件签章（PKCS#11 / SM2）",
            description = "五项里唯一没有降级实现的一项：签章随 sign 模块在 I30 才定义，MVP 期装桌面端也没有")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<QlzgBridgeCapabilityRespVO> signWithUkey(
            @Valid @RequestBody(required = false) QlzgBridgeSignReqVO reqVO) {
        if (reqVO != null) {
            warnNativePayload(QlzgBridgeCapabilityEnum.SIGN_WITH_UKEY, reqVO.getReportId(), null);
        }
        return success(capability(QlzgBridgeCapabilityEnum.SIGN_WITH_UKEY));
    }

    @GetMapping("/report-file")
    @Operation(summary = "本机文件直读（调起本机 Word / WPS）",
            description = "Web 降级版 = 浏览器下载：/qlzg/report/word-url 的 presign-get 直链，产物是同一份字节")
    @PreAuthorize("@ss.hasPermission('qlzg:report:query')")
    public CommonResult<QlzgBridgeCapabilityRespVO> reportFile(
            @RequestParam(value = "reportId", required = false) Long reportId) {
        if (reportId != null) {
            warnNativePayload(QlzgBridgeCapabilityEnum.REPORT_FILE, reportId, null);
        }
        return success(capability(QlzgBridgeCapabilityEnum.REPORT_FILE));
    }

    /**
     * 把一枚枚举翻成信封，并带上服务端判定的发起端
     *
     * <p>🔴 {@code nativeSupported} 在 MVP 恒为 {@code false}，而且这里<b>不</b>按
     * {@code clientType == desktop} 去翻它：桌面端本体在 I23，此刻就算请求头自称 desktop，
     * 原生能力也不存在。按端翻会把「一台装了内嵌 WebView 的机器自称 desktop」
     * 直接变成「服务端说原生可用」，客户端照着走原生路径 → 调用失败 → 而失败发生在
     * 客户端本机、服务端日志里什么都没有。判定端的<b>唯一</b>依据是「服务端有没有实现」，
     * 不是「对面自称是谁」。
     */
    private QlzgBridgeCapabilityRespVO capability(QlzgBridgeCapabilityEnum item) {
        QlzgBridgeCapabilityRespVO respVO = new QlzgBridgeCapabilityRespVO();
        respVO.setCapability(item.getCapability());
        respVO.setCapabilityName(item.getDescription());
        respVO.setNativeSupported(false);
        respVO.setDegradeTo(item.getDegradeTo());
        respVO.setDegradeToName(item.getDegradeToName());
        respVO.setDegradeEndpoint(item.getDegradeEndpoint());
        respVO.setReason(item.getReason());

        FileUsageClientTypeEnum clientType = clientTypeResolver.resolve();
        respVO.setClientType(clientType.getClientType());
        // 回显【实际收到的】原始头值。判定链认不出来时会静默兜到 web，
        // 于是「发了但没被读到」与「压根没发」在服务端数据上完全一样 ——
        // 这一列是客户端唯一能自证的手段（§9.6：端标识缺失 = 历史计量数据永久缺一块）
        respVO.setClientTypeHeader(clientTypeResolver.resolveRawHeader());
        return respVO;
    }

    /**
     * 收到原生载荷时留一条线索
     *
     * @param payloadCount 载荷条数，仅用于日志；{@code null} = 这一项没有可数的载荷
     */
    private void warnNativePayload(QlzgBridgeCapabilityEnum item, Long bizId, Integer payloadCount) {
        log.warn("[warnNativePayload][{}({}) 收到原生载荷 bizId({}) count({})，MVP 期没有原生实现，"
                        + "载荷已丢弃 —— 客户端应照信封里的 degradeEndpoint({}) 走降级路径]",
                item.getCapability(), item.getDescription(), bizId, payloadCount, item.getDegradeEndpoint());
    }

}
