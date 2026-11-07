package cn.enlev.ainb.module.qlzg.service.file;

import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.file.vo.QlzgFilePresignGetRespVO;
import jakarta.validation.Valid;

/**
 * 启凌智估的文件读取 Service 接口
 *
 * <h3>🔴 这是全平台<b>唯一</b>一个「给前端一条能直接取字节的地址」的通用入口</h3>
 * 方案 §1.9 B1 的两半在这里合上：过堆中转路由
 * （{@code GET /infra/file/{configId}/get/**}，{@code @PermitAll} + {@code @TenantIgnore}）
 * 被收窄成白名单，通用下载改走 {@code POST /qlzg/file/presign-get} ——
 * 登录态 + 租户校验 + 资源权限校验 + 计量埋点 + 60–300 秒短时效签名。
 *
 * <p>🔴 方案同一节明确<b>不做</b> {@code GET /qlzg/file/download/{id}}：
 * 那个端点无论加多少校验，字节都要从对象存储过一遍 JVM 堆，
 * 8 个并发 500 MB 就打爆 2–4 GB 的堆。加鉴权不解决过堆，
 * 而「过了堆」与「没鉴权」是两件独立的事，B1 与 B4 分别处置。
 *
 * <h3>🔴 授权是「反查 + 服务端映射」，不是前端声明</h3>
 * 三步，顺序不能换（理由写在实现里）：
 * <ol>
 *   <li>按 {@code fileId} 取 {@code infra_file} 那一行 —— 该查询<b>已经</b>带租户过滤，
 *       取不到就是「不存在或不属于本机构」，两者刻意合成同一条错误码；</li>
 *   <li>由那一行的 {@code biz_type}（服务端写入、不接受客户端指定）
 *       查出「这一类文件需要哪个权限点、允许哪些用途」；</li>
 *   <li>由 {@code fileId} <b>反查</b>认领它的业务行（资料 / 报告 / 案例），
 *       查不到就不签。</li>
 * </ol>
 *
 * @author 走进新时代
 */
public interface QlzgFileAccessService {

    /**
     * 签发一条短时效的读取地址，并按用途落一行意图计量
     *
     * @param reqVO 只含 {@code fileId} 与 {@code action}，理由见该 VO 的类注释
     * @return 直链或中转地址；非 S3 介质下 {@code presigned=false}（不是错误）
     */
    QlzgFilePresignGetRespVO presignGet(@Valid QlzgFilePresignGetReqVO reqVO);

}
