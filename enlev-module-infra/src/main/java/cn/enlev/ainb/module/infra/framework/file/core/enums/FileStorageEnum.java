package cn.enlev.ainb.module.infra.framework.file.core.enums;

import cn.hutool.core.util.ArrayUtil;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.FileClientConfig;
import cn.enlev.ainb.module.infra.framework.file.core.client.db.DBFileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.db.DBFileClientConfig;
import cn.enlev.ainb.module.infra.framework.file.core.client.ftp.FtpFileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.ftp.FtpFileClientConfig;
import cn.enlev.ainb.module.infra.framework.file.core.client.local.LocalFileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.local.LocalFileClientConfig;
import cn.enlev.ainb.module.infra.framework.file.core.client.s3.S3FileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.s3.S3FileClientConfig;
import cn.enlev.ainb.module.infra.framework.file.core.client.sftp.SftpFileClient;
import cn.enlev.ainb.module.infra.framework.file.core.client.sftp.SftpFileClientConfig;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 文件存储器枚举
 *
 * <h3>🔴 「存储介质 × 能力矩阵」—— presignCapable 这一列就是矩阵本身</h3>
 *
 * <p>{@link FileClient#presignPutUrl} 与 {@link FileClient#presignGetUrl} 是 {@code default}
 * 方法且直接 {@code throw UnsupportedOperationException}，<b>只有 S3FileClient 覆写了它们</b>。
 * 所以「预签名直传直下」不是全平台能力，是 S3 兼容存储的专属能力（启凌智估方案 §1.9 B10）。
 * 这一列把这件事实写成可执行的判据，供三处使用：
 * <ul>
 *   <li>{@code PresignCapability#of} —— 把「不支持」翻成一句给运维看的 {@code notice}，
 *       上传侧与 I6 的启动自检都读它；</li>
 *   <li>I6 的启动自检 —— master 配置的 storage 非 20 时打 WARN + 管理页挂横幅（🔴 不 throw）；</li>
 *   <li>售前材料 —— 私有化客户用本地磁盘 / FTP 时物理上做不到不中转，出口带宽由平台承担，
 *       这是要写进合同的能力缺失，不是实现细节。方案给的兜底建议是「私有化也优先部署 MinIO」。</li>
 * </ul>
 *
 * <p>🔴 这一列<b>不再是</b>过堆下载路由的放行判据（缺陷 #111 之前它是）。
 * 老判据写的是「存储不支持 presign 就放行」，而私有化部署的主存储器恰恰是 LOCAL，
 * 于是那一句在生产形态下<b>恒真</b>：不带登录态、不带 {@code tenant-id} 就能拉到
 * 任意租户的文件。现在第二条改成「带一枚有效的一次性 {@code relay_token}」——
 * 令牌是 {@code FileServiceImpl#presignGetUrl} 在能力回落那一刻铸的，
 * 而「要不要回落」仍然由这一列决定。也就是说这一列现在决定的是<b>谁来发令牌</b>，
 * 不再是<b>要不要放行</b>：能力缺失仍然被如实处理，但放行必须有凭证。
 *
 * <p>⚠️ 加第六种存储器时，这一列必须显式表态。留空或跟着默认值走的表现是
 * 「一种新存储被悄悄算成支持 presign」，于是前端拿到一个 {@code UnsupportedOperationException}
 * 的 500，而不是走中转兜底 —— 方向恰好是错的那一边。
 *
 * @author 芋道源码
 */
@AllArgsConstructor
@Getter
public enum FileStorageEnum {

    DB(1, DBFileClientConfig.class, DBFileClient.class, false),

    LOCAL(10, LocalFileClientConfig.class, LocalFileClient.class, false),
    FTP(11, FtpFileClientConfig.class, FtpFileClient.class, false),
    SFTP(12, SftpFileClientConfig.class, SftpFileClient.class, false),

    S3(20, S3FileClientConfig.class, S3FileClient.class, true),
    ;

    /**
     * 存储器
     */
    private final Integer storage;

    /**
     * 配置类
     */
    private final Class<? extends FileClientConfig> configClass;
    /**
     * 客户端类
     */
    private final Class<? extends FileClient> clientClass;

    /**
     * 是否支持预签名直传直下（presignPutUrl / presignGetUrl）
     */
    private final boolean presignCapable;

    public static FileStorageEnum getByStorage(Integer storage) {
        return ArrayUtil.firstMatch(o -> o.getStorage().equals(storage), values());
    }

}
