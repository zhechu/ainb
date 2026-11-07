package cn.enlev.ainb.module.infra.api.file.dto;

import lombok.Data;

/**
 * 文件预签名地址 Response DTO（用于上传）
 *
 * <p>🔴 与 {@code FilePresignedUrlRespVO} 字段一致，是它在 api 层的对应物。
 * 之所以要有一份：那个 VO 在 {@code controller.admin.file.vo.file} 包里，
 * 跨模块引用它等于让业务模块编译期依赖 infra 的 Controller 包 ——
 * V5 §12.5 把「api 包提升」列为将来要做的重构，理由正是这条。
 *
 * @author 走进新时代
 */
@Data
public class FilePresignedUrlRespDTO {

    /**
     * 存储配置编号
     *
     * <p>🔴 登记（{@code FileApi#registerFile}）时必须原样带回，否则记录指向的桶
     * 与字节实际所在的桶不是同一个。
     */
    private Long configId;

    /**
     * 文件上传 URL（预签名的 PUT 地址，前端直传用它）
     */
    private String uploadUrl;

    /**
     * 文件访问 URL
     *
     * <p>⚠️ 私有桶下这是一个<b>有效期 24 小时</b>的签名地址。
     * 🔴 登记时把它原样交给 {@code FileApi#registerFile} 即可 —— infra 内部会
     * {@code HttpUtils.removeUrlQuery} 去掉签名参数再入库，落成的是规范地址
     * （{@code domain/编码后的 path}），与走 {@code byte[]} 那条路径写入的形态一致。
     * <p>⚠️ 但<b>不要</b>自己先去掉签名参数再存到别处：入库时去签名、查询时不去签名，
     * 两者永远对不上，而「按 URL 反查不到记录」的表现是「不比对租户、直接放行」。
     */
    private String url;

    /**
     * 文件路径（相对路径，object key）
     */
    private String path;

}
