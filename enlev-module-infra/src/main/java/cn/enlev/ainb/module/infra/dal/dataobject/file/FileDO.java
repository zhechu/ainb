package cn.enlev.ainb.module.infra.dal.dataobject.file;

import cn.enlev.ainb.framework.mybatis.core.dataobject.BaseDO;
import cn.enlev.ainb.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.*;

/**
 * 文件表
 * 每次文件上传，都会记录一条记录到该表中
 *
 * @author 芋道源码
 */
@TableName("infra_file")
@KeySequence("infra_file_seq") // 用于 Oracle、PostgreSQL、Kingbase、DB2、H2 数据库的主键自增。如果是 MySQL 等数据库，可不写。
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TenantIgnore
public class FileDO extends BaseDO {

    /**
     * 编号，数据库自增
     */
    private Long id;
    /**
     * 配置编号
     *
     * 关联 {@link FileConfigDO#getId()}
     */
    private Long configId;
    /**
     * 原文件名
     */
    private String name;
    /**
     * 路径，即文件名
     */
    private String path;
    /**
     * 访问地址
     */
    private String url;
    /**
     * 文件的 MIME 类型，例如 "application/octet-stream"
     */
    private String type;
    /**
     * 文件大小
     *
     * 🔴 单位是字节，列类型必须是 bigint：原为 int，超过 2 GB 会溢出成负数，
     * 计量（{@code infra_file_usage_log.bytes}）与存量快照
     * （{@code infra_storage_snapshot.total_bytes}）会跟着一起错（启凌智估方案 §1.9 B3）
     */
    private Long size;
    /**
     * 文件内容的 SHA-256 十六进制摘要（小写，64 字符）
     *
     * 🔴 <b>只由服务端手里有字节的那一条写入路径填</b>（{@code FileServiceImpl#uploadFile}）。
     * 前端直传回调（{@code createFile(FileCreateReqVO)}）与 presign 登记
     * （{@code createFile(FileRegisterReqDTO)}）两条路<b>一律留 NULL</b> ——
     * 客户端申报的摘要不是证据。收了它的后果比 NULL 坏得多：
     * NULL 说的是「不知道」，而一个由写入方自己填的摘要说的是「知道，且是这句话」，
     * 于是「一份内容与摘要不符的文件在库里有一条看起来很可信的摘要」。
     * 这与同一个 {@code uploadFile} 里 {@code bizType} 刻意不从 reqVO 取、
     * 以及计量 D10 判据④「以服务端 HEAD 的字节数为准」是同一条纪律。
     *
     * 🔴 可空，且存量行<b>刻意不回填</b>（脚本 32）：回填要把每一个文件从对象存储读回来，
     * 而部分字节可能已经不在（延迟物删窗口内被清掉、或桶被人工动过），
     * 为一批历史行凿穿架构守卫 A2（除两个 Job 之外不许调 {@code FileClient#getContent}）不值得。
     * 界面与验收脚本对 NULL 一律显示破折号，不显示成 0、也不显示成空串。
     *
     * <p>用途：M-2 验收 D1 判据②「导出的 docx 与 xlsx 的 sha256 与平台记录一致」、
     * I31 归档清单 {@code file_manifest} 的逐项摘要（D11 判据④）。
     */
    private String sha256;
    /**
     * 业务归类
     *
     * 枚举 {@link cn.enlev.ainb.module.infra.enums.file.FileBizTypeEnum}
     *
     * 🔴 只由服务端按调用入口决定，不接受客户端传入 —— 它是过堆下载路由
     * （{@code GET /infra/file/{configId}/get/**}，{@code @PermitAll}）的白名单判据，
     * 可被写入方自己指定就等于白名单形同虚设（方案 §1.9 B1 / §14.4 措施 1）
     */
    private String bizType;
    /**
     * 租户编号
     *
     * 🔴 本类带 {@link TenantIgnore}，租户插件对这张表<b>既不注入 WHERE 条件、也不注入 INSERT 列</b>，
     * 而 {@code DefaultDBFieldHandler} 只填 createTime / updateTime / creator / updater，
     * <b>从不填 tenantId</b> —— 所以这一列必须由 Service 在写入时显式赋值。
     * 🔴 可空：兼容 {@code @TenantIgnore} 时期的存量数据。读取侧的租户条件由调用方自己加
     * （方案 §1.9 B2 的「侵入最小」修法：不动 {@code @TenantIgnore}，那会影响全仓）。
     * 🔴 没有这一列，「不中转」就等于「不鉴权」—— presign-get 签发前要先比对本列与当前登录租户。
     */
    private Long tenantId;

}
