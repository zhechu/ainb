package cn.enlev.ainb.module.infra.api.file.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 文件登记 Request DTO —— 字节<b>已经</b>在对象存储里了，只在 {@code infra_file} 补一行记录
 *
 * <h3>🔴 为什么需要这个方法，而不是复用 {@code FileApi#createFile}</h3>
 * {@code createFile} 收的是 {@code byte[]}，语义是「服务端把字节写进存储，然后记账」。
 * 预签名直传的语义恰好相反：<b>客户端自己把字节写进了存储</b>（绕开了服务端堆，
 * 也绕开了 Spring 16 MB 的 multipart 限制），服务端只需要补记一行。
 * 让直传走 {@code createFile} 就得把已经躺在桶里的文件再拉回来读一遍 ——
 * 300 份扫描件同时压堆，正是 §13.7 要避免的那个场景。
 *
 * <h3>🔴 与 {@code POST /infra/file/create} 的区别：本方法<b>收 bizType</b></h3>
 * 那个 HTTP 端点<b>刻意不收</b> {@code bizType}（见 {@code FileCreateReqVO} 的字段清单），
 * 因为它对前端开放 —— 前端能写 {@code QLZG_SEAL} 就等于把自己的文件挂上了
 * 匿名下载白名单。而本 DTO 只走模块间调用，{@code bizType} 由<b>调用方的 Java 代码</b>填，
 * 永远不来自请求体。这与 {@code FileBizTypeEnum} 类注释里那条纪律是同一件事。
 *
 * <p>🔴 不登记 {@code bizType} 的后果不是报错，而是<b>账单少一边</b>：
 * {@code infra_storage_snapshot.by_biz_type} 是按 {@code infra_file.biz_type} 聚合 {@code SUM(size)} 的，
 * 直传上来的资料若落成 {@code INFRA_COMMON}，就永远不会被归到 {@code QLZG_MATERIAL}，
 * 而 §11.14.1 明确要求资料存储按业务类型分账。
 *
 * @author 走进新时代
 */
@Data
public class FileRegisterReqDTO {

    /**
     * 存储配置编号，取自预签名时返回的那个值
     *
     * <p>🔴 必须与签发预签名时用的配置一致，否则记录指向的桶与字节实际所在的桶不是同一个，
     * 之后所有读取都会在另一个桶里找一个不存在的 key。
     */
    @NotNull(message = "存储配置编号不能为空")
    private Long configId;

    /**
     * 相对路径，取自预签名时返回的那个值
     */
    @NotEmpty(message = "文件路径不能为空")
    private String path;

    /**
     * 文件名（原始名）。🔴 不做任何文件名语义解析，原样存、原样显示
     */
    @NotEmpty(message = "文件名不能为空")
    private String name;

    /**
     * 完整访问地址，取自预签名时返回的那个值
     */
    @NotEmpty(message = "文件 URL 不能为空")
    private String url;

    /**
     * MIME 类型，允许空
     */
    private String type;

    /**
     * 文件字节数
     *
     * <p>🔴 调用方必须填<b>服务端从存储 HEAD 回来的</b>那个值，不是前端报的那个。
     * 前端报的数可以被改成 0 来逃计量，而这个逃法不报错、不留日志，
     * 唯一的症状是月底账单少收了钱。见 {@code FileClient#getFileSize}。
     */
    @NotNull(message = "文件大小不能为空")
    private Long size;

    /**
     * 业务类型，取值必须是 {@code FileBizTypeEnum} 里的字面量
     *
     * <p>🔴 由调用方 Java 代码写死，不接受任何来自 HTTP 请求体的值。
     * <p>🔴 传了枚举里没有的值会<b>抛 {@code IllegalArgumentException}</b>，不会静默回落成
     * {@code INFRA_COMMON} —— {@code FileBizTypeEnum#of} 那个回落是给「存量行没有这一列」
     * 准备的兜底，用在编码错误的场景里会把一个拼错的常量变成一次静默的错误分账。
     */
    @NotEmpty(message = "业务类型不能为空")
    private String bizType;

}
