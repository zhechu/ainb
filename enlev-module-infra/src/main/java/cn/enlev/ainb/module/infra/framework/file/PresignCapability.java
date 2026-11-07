package cn.enlev.ainb.module.infra.framework.file;

import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.framework.file.core.enums.FileStorageEnum;

/**
 * 「主存储能不能做预签名直传直下」—— 一个事实，加一句给人看的话
 *
 * <h3>为什么这句话要跟事实放在一起</h3>
 * 同一件事有两个出口：启动时的 WARN（给运维翻日志）与管理页的横幅（给运维点页面）。
 * 两处各写一份文案的结果是它们<b>迟早不一致</b>，而运维会照着先看到的那一句去处置。
 * 所以文案只有一份，住在这里，两个出口都从 {@link #notice()} 取。
 *
 * <h3>🔴 三种「不能」，只有一种是存储介质的事实</h3>
 * {@code presignCapable = false} 有三个来源，处置方式完全不同，所以文案必须分开写：
 * <ol>
 *   <li><b>没有主配置</b> —— 库里一行 {@code master = 1} 都没有。此时上传本身就会失败，
 *       「直传直下不可用」是最不要紧的那一条；</li>
 *   <li><b>storage 的值认不出来</b> —— 有人往 {@code infra_file_config} 里写了一个
 *       {@link FileStorageEnum} 没有的值。这是<b>我们的缺陷</b>（枚举里加第六种存储器时
 *       忘了显式声明 presignCapable 那一列），不是介质限制；</li>
 *   <li><b>介质本身不支持</b> —— DB / LOCAL / FTP / SFTP。这才是启凌智估方案 §1.9 B10
 *       说的那条「事实约束，不是代码 BUG」，兜底建议是私有化也优先部署 MinIO。</li>
 * </ol>
 *
 * <p>⚠️ 这里的判据与 {@code FileServiceImpl#isStoragePresignCapable} <b>刻意不同</b>：
 * 那边「认不出来」按<b>支持</b>处理，于是过堆下载路由回 403 —— 它要的是「不确定就不放行」；
 * 这边按<b>不支持</b>处理并挂横幅 —— 它要的是「不确定就叫人来看」。
 * 一个是安全闸、一个是提示牌，方向相反才是各自正确的那一边。
 *
 * @param configId       主配置编号；没有主配置时为 {@code null}
 * @param configName     主配置名称，用于让横幅能指到具体哪一行
 * @param storage        {@code infra_file_config.storage} 的原值，前端按字典渲染成人话
 * @param presignCapable 能不能直传直下
 * @param notice         给运维看的一句话；{@code presignCapable = true} 时为 {@code null}
 * @author 走进新时代
 */
public record PresignCapability(Long configId, String configName, Integer storage,
                                boolean presignCapable, String notice) {

    /**
     * 从主配置解析出能力
     *
     * @param master {@code FileConfigMapper#selectByMaster()} 的结果，<b>可以为 null</b>
     */
    public static PresignCapability of(FileConfigDO master) {
        if (master == null) {
            return new PresignCapability(null, null, null, false,
                    "没有主文件配置（infra_file_config 里 master = 1 的那一行）："
                            + "上传本身就会失败，直传直下更谈不上。"
                            + "请在「基础设施 → 文件管理 → 配置」里把一份 S3 兼容存储设为主配置。");
        }
        FileStorageEnum storage = FileStorageEnum.getByStorage(master.getStorage());
        if (storage == null) {
            return new PresignCapability(master.getId(), master.getName(), master.getStorage(), false,
                    "主配置「" + master.getName() + "」的 storage = " + master.getStorage()
                            + " 不在 FileStorageEnum 里，代码认不出这个存储器，"
                            + "预签名直传直下一律按不可用处理。"
                            + "加第六种存储器时必须在枚举里显式声明 presignCapable 那一列，"
                            + "留空或跟着默认值走的表现是「一种新存储被悄悄算成支持 presign」。");
        }
        if (storage.isPresignCapable()) {
            return new PresignCapability(master.getId(), master.getName(), master.getStorage(), true, null);
        }
        return new PresignCapability(master.getId(), master.getName(), master.getStorage(), false,
                "主配置「" + master.getName() + "」用的是 " + storage.name()
                        + "，物理上不支持预签名直传直下：文件字节必须经服务端中转，"
                        + "出口带宽由平台承担，下行流量的计量走 RELAY"
                        + "（过堆时用 CountingInputStream 实时数出准确字节，反而不需要 T+1 对账）。"
                        + "要让字节不过后端，把主存储换成 S3 兼容存储"
                        + "（私有化自建可选 MinIO，仓库里已有示例配置，改 endpoint / bucket / AK-SK 就能用）。"
                        + "这是存储介质的事实，不是代码缺陷。");
    }

}
