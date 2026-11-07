package cn.enlev.ainb.module.infra.framework.file;

import cn.enlev.ainb.module.infra.dal.dataobject.file.FileConfigDO;
import cn.enlev.ainb.module.infra.framework.file.core.enums.FileStorageEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B10 那句横幅的三种「不能」必须分开说 —— 它们的处置方式完全不同
 *
 * <p>这不是在测一个 getter。{@link PresignCapability#of} 的三个分支对应三种真实状态：
 * <b>没有主配置</b>（上传本身就坏）、<b>storage 的值认不出来</b>（我们的缺陷）、
 * <b>介质不支持</b>（部署选型的事实）。合成一句「不支持直传直下」的话，
 * 运维照着处置就会走错：第一种要去建配置，第二种要去改枚举，第三种要么换 MinIO 要么接受中转。
 *
 * <p>⚠️ 断言的是文案里<b>可判别的那几个词</b>，不是整句逐字比对：
 * 逐字比对会让「把一句话说得更清楚」这件事变成一次测试失败，
 * 而下一个人的处置是把断言改成新的整句 —— 测的就再也不是「三种状态有没有被分开」了。
 *
 * @author 走进新时代
 */
public class PresignCapabilityTest {

    private static FileConfigDO config(Integer storage) {
        FileConfigDO config = new FileConfigDO();
        config.setId(22L);
        config.setName("测试配置");
        config.setStorage(storage);
        return config;
    }

    @Test
    @DisplayName("S3 兼容存储：能用，且不给任何提示")
    void s3IsCapableAndSaysNothing() {
        PresignCapability capability = PresignCapability.of(config(FileStorageEnum.S3.getStorage()));

        assertTrue(capability.presignCapable());
        assertEquals(22L, capability.configId());
        assertEquals("测试配置", capability.configName());
        // 🔴 能用时 notice 必须是 null，不能是空串：前端按「有没有这句话」决定挂不挂横幅，
        //    空串在 JS 里同样是 falsy 所以看不出差别，但一旦有人改成按 length 判断就会多出一条空横幅
        assertNull(capability.notice());
    }

    @Test
    @DisplayName("🔴 没有主配置：这一条最要紧的是「上传会失败」，不是「直传直下不可用」")
    void missingMasterIsItsOwnCase() {
        PresignCapability capability = PresignCapability.of(null);

        assertFalse(capability.presignCapable());
        assertNull(capability.configId());
        assertTrue(capability.notice().contains("没有主文件配置"), capability.notice());
        assertTrue(capability.notice().contains("上传本身就会失败"),
                "必须先说清更要紧的那一半，否则运维会去查 presign 而不是去建配置：" + capability.notice());
    }

    @Test
    @DisplayName("🔴 storage 认不出来：这是我们的缺陷（枚举没跟着加），文案不许说成介质限制")
    void unknownStorageIsBlamedOnUsNotOnTheMedium() {
        PresignCapability capability = PresignCapability.of(config(999));

        assertFalse(capability.presignCapable());
        assertEquals(999, capability.storage());
        assertTrue(capability.notice().contains("不在 FileStorageEnum 里"), capability.notice());
        assertTrue(capability.notice().contains("presignCapable"),
                "要把该改哪一列说出来，否则下一个人还是只会往库里写一个新数字：" + capability.notice());
        assertFalse(capability.notice().contains("物理上不支持"),
                "这一条不是介质的事实，别套用第三种的措辞：" + capability.notice());
    }

    @Test
    @DisplayName("🔴 本地磁盘 / FTP / SFTP / DB：介质的事实，文案要给出处置办法（换 MinIO）而不是只报坏消息")
    void nonS3MediumIsAFactNotABug() {
        for (FileStorageEnum storage : FileStorageEnum.values()) {
            if (storage.isPresignCapable()) {
                continue;
            }
            PresignCapability capability = PresignCapability.of(config(storage.getStorage()));
            assertFalse(capability.presignCapable(), storage.name());
            String notice = capability.notice();
            assertTrue(notice.contains(storage.name()), "要指名是哪种存储器：" + notice);
            assertTrue(notice.contains("MinIO"), "要给出方案 §1.9 那条兜底建议：" + notice);
            assertTrue(notice.contains("RELAY"),
                    "要说清计量走哪一支，否则运维会以为下行流量没被记账：" + notice);
            assertTrue(notice.contains("不是代码缺陷"),
                    "这一条是事实约束，别让运维去提 BUG 单：" + notice);
        }
    }

    @Test
    @DisplayName("自检：能力矩阵这一列没有被留空——五种存储器里恰好一种支持 presign")
    void capabilityMatrixIsFullyDeclared() {
        assertEquals(5, FileStorageEnum.values().length,
                "加第六种存储器时，本类与 FileStorageEnum 的注释都要跟着改：新存储器必须显式声明 presignCapable");
        assertEquals(1, Arrays.stream(FileStorageEnum.values())
                        .filter(FileStorageEnum::isPresignCapable).count(),
                "只有 S3 覆写了 presignPutUrl / presignGetUrl，其余四种一律 throw UnsupportedOperationException");
        assertEquals(FileStorageEnum.S3, FileStorageEnum.getByStorage(20));
        assertNull(FileStorageEnum.getByStorage(999), "认不出来时必须返回 null，上面那一条分支才有意义");
    }

}
