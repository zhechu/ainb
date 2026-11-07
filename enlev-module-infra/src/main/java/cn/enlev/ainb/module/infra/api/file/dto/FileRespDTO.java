package cn.enlev.ainb.module.infra.api.file.dto;

import lombok.Data;

/**
 * 文件信息 Response DTO
 *
 * <p>🔴 为什么不直接把 {@code FileDO} 或 {@code controller.admin.file.vo.file.FileRespVO} 交出去：
 * 那是 Web 层的形状（带分页、带脱敏、带前端要的冗余字段），
 * 跨模块引用它等于让业务模块编译期依赖 infra 的 Controller 包 ——
 * V5 §12.5 把「api 包提升」列为将来要做的重构，理由正是这条。
 * 所以这里只放调用方真正要判的几列。
 *
 * @author 走进新时代
 */
@Data
public class FileRespDTO {

    /**
     * 文件编号
     */
    private Long id;

    /**
     * 存储配置编号
     */
    private Long configId;

    /**
     * 文件名（原始名，未做任何语义解析）
     */
    private String name;

    /**
     * 相对路径
     */
    private String path;

    /**
     * 完整访问地址。私有桶下这是<b>已去掉签名参数的规范地址</b>，不是能直接访问的 URL
     */
    private String url;

    /**
     * MIME 类型，允许空
     */
    private String type;

    /**
     * 文件字节数
     */
    private Long size;

    /**
     * 业务类型，取值见 {@code FileBizTypeEnum}
     */
    private String bizType;

    /**
     * 所属租户编号
     *
     * <p>⚠️ 允许为 null —— 存量行在 {@code qlzg-01} 加这两列之前就已写入，
     * 那批字节真实占着存储却不归属任何租户，出账前必须决定归属。
     */
    private Long tenantId;

}
