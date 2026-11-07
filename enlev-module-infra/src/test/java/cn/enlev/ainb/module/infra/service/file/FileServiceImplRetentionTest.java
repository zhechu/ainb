package cn.enlev.ainb.module.infra.service.file;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.infra.api.file.FileRetentionChecker;
import cn.enlev.ainb.module.infra.api.metering.FileUsageApi;
import cn.enlev.ainb.module.infra.dal.dataobject.file.FileDO;
import cn.enlev.ainb.module.infra.dal.mysql.file.FileMapper;
import cn.enlev.ainb.module.infra.dal.redis.file.FileRelayTokenRedisDAO;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.test.core.util.RandomUtils.randomPojo;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.FILE_RETENTION_LOCKED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code FileServiceImpl} 上那道保留期闸（方案 §5.2 B9 第 ① 步 / §11.12 G-09）的行为
 *
 * <h3>为什么不并进 {@code FileServiceImplTest}</h3>
 * 🔴 那个类的上下文里<b>一个 checker 都没有</b>，而这正是 {@code FileServiceImpl} 上
 * 那句「必须用 {@code ObjectProvider} 而不是 {@code @Resource List<...>}」的实测依据 ——
 * 往那个类里塞一个 checker bean，依据就跟着没了，而下一个人会顺手把 {@code ObjectProvider}
 * 「简化」回 {@code List}，然后应用在没有 qlzg 的部署形态下起不来。
 * 所以「零实现」与「有实现」必须是两个上下文。
 *
 * @author 走进新时代
 */
@Import({FileServiceImpl.class, FileServiceImplRetentionTest.Checkers.class})
@DisplayName("删除入口上的保留期闸：挡住主动删除，且在任何写操作之前挡住")
public class FileServiceImplRetentionTest extends BaseDbUnitTest {

    @Resource
    private FileServiceImpl fileService;

    @Resource
    private FileMapper fileMapper;

    /**
     * 删除路径上已经不再用到它（字节交给 {@code FilePhysicalDeleteJob}），
     * 但 {@code FileServiceImpl} 的其余方法要注入，上下文里必须有这个 Bean
     */
    @MockitoBean
    private FileConfigService fileConfigService;

    /**
     * 🔴 同上，而且这条比上一条更容易漏：本类【一个】方法都不碰计量，
     * 而 {@code FileServiceImpl#presignGetUrl} 与过堆下载都会调它 ——
     * {@code @Resource} 是<b>类级别</b>的注入，只要上下文里缺这个 Bean，
     * 整个测试类在<b>建实例那一刻</b>就失败，6 个用例一个都跑不起来，
     * 报错是 {@code NoSuchBeanDefinitionException}（一句和保留期闸毫无关系的话）。
     * <p>加新字段到 {@code FileServiceImpl} 时，{@code FileServiceImplTest} 与
     * 本类是<b>两个独立上下文</b>（理由见类注释），两边都要补。
     */
    @MockitoBean
    private FileUsageApi fileUsageApi;

    /**
     * 🔴 同上，第三次踩到同一个坑（2026-11-06，缺陷 #111 的修法给
     * {@code FileServiceImpl} 加了这个字段）：本类一个方法都不碰中转令牌，
     * 而 {@code @Resource} 是类级别的注入 —— 上下文里缺它，6 个用例一个都跑不起来，
     * 报错是 {@code BeanCreationException}（一句和保留期闸毫无关系的话）。
     * <p>🔴 上面那条注释里写的「两边都要补」其实是<b>三边</b>：
     * {@code FileServiceImplTest}、本类、{@code PresignMeteringReconcileTest}
     * 各是一个独立上下文。给 {@code FileServiceImpl} 加字段时，
     * 一律先 {@code grep -rl "@Import({FileServiceImpl.class"} 找齐所有上下文
     */
    @MockitoBean
    private FileRelayTokenRedisDAO fileRelayTokenRedisDAO;

    @Resource
    private FakeChecker checkerA;

    @Resource
    private FakeChecker checkerB;

    @BeforeEach
    public void resetCheckers() {
        checkerA.reset();
        checkerB.reset();
    }

    @Test
    @DisplayName("命中保留期 → 抛 FILE_RETENTION_LOCKED，且记录【没有】被逻辑删")
    void aLockedFileIsNotDeleted() {
        FileDO file = insertFile();
        checkerA.lock(file.getId(), "已归档（档案号 A2026-0001），保留至 2056-11-03");

        ServiceException ex = assertThrows(ServiceException.class, () -> fileService.deleteFile(file.getId()));

        assertEquals(FILE_RETENTION_LOCKED.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("A2026-0001"),
                "🔴 报错里必须带上【为什么】锁着，不然用户看到的只是一句「不能删」，"
                        + "而他会以为这是权限问题、去找管理员开权限");
        // 🔴 记录必须原样还在：闸在任何写操作之前。删了一半再发现锁着，
        //    比一次干净的失败难收拾得多 —— 而这里的「一半」是一份 30 年法定档案
        assertNotNull(fileMapper.selectById(file.getId()));
    }

    @Test
    @DisplayName("批量删除：一次列全被锁的那些，且整批一个都不删")
    void aBatchDeleteReportsEveryLockedFileAtOnce() {
        FileDO locked1 = insertFile();
        FileDO locked2 = insertFile();
        FileDO free = insertFile();
        checkerA.lock(locked1.getId(), "已归档（档案号 A-1）");
        checkerB.lock(locked2.getId(), "已定稿报告 R-2 的交付物");

        ServiceException ex = assertThrows(ServiceException.class,
                () -> fileService.deleteFileList(List.of(locked1.getId(), locked2.getId(), free.getId())));

        assertTrue(ex.getMessage().contains("A-1") && ex.getMessage().contains("R-2"),
                "🔴 必须一次列全。批量入口上「报出第一个、用户改完再撞上第二个」"
                        + "是最磨人的失败方式，而 FILE_RETENTION_LOCKED 的占位符就是为这个留的。实际："
                        + ex.getMessage());
        // 🔴 那个没被锁的也不能删：整批失败，不做「跳过锁住的、删掉其余」。
        //    半批成功的删除结果谁都说不清，而用户以为自己删掉了三个
        assertNotNull(fileMapper.selectById(locked1.getId()));
        assertNotNull(fileMapper.selectById(locked2.getId()));
        assertNotNull(fileMapper.selectById(free.getId()));
    }

    @Test
    @DisplayName("没命中就照常删——这道闸不许把「没人实现」变成「谁都不能删」")
    void anUnlockedFileIsStillDeleted() throws Exception {
        FileDO file = insertFile();

        fileService.deleteFile(file.getId());

        assertNull(fileMapper.selectById(file.getId()));
    }

    @Test
    @DisplayName("🔴 实现违约返回 null 时按「不锁」处理，不是删除入口上的一次 NPE")
    void aNullAnswerIsTreatedAsNotLocked() throws Exception {
        FileDO file = insertFile();
        checkerA.answerNull = true;

        fileService.deleteFile(file.getId());

        assertNull(fileMapper.selectById(file.getId()),
                "一个返回 null 的实现不该让删除入口 500 —— 那会把「这份文件在保留期内」"
                        + "这句本该说给用户听的话整个盖掉，用户看到的是一句系统异常");
    }

    @Test
    @DisplayName("多个实现的结果合并；同一个 id 两边都报时，留下先到的那个理由")
    void answersFromSeveralCheckersAreMerged() {
        FileDO file = insertFile();
        checkerA.lock(file.getId(), "理由 A");
        checkerB.lock(file.getId(), "理由 B");

        ServiceException ex = assertThrows(ServiceException.class, () -> fileService.deleteFile(file.getId()));

        assertTrue(ex.getMessage().contains("理由 A") && !ex.getMessage().contains("理由 B"),
                "🔴 一个 id 只能出现一次理由，否则用户读到两句互相矛盾的话。"
                        + "取先到的是因为 @Order 小的那个是更权威的判据。实际：" + ex.getMessage());
    }

    @Test
    @DisplayName("🔴 检查器自己炸了要让异常响出去，不许吞成「没锁」")
    void aCheckerFailureIsNotSwallowed() {
        FileDO file = insertFile();
        checkerA.throwOnCall = new IllegalStateException("qlzg 的库连不上");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> fileService.deleteFile(file.getId()));

        assertEquals("qlzg 的库连不上", ex.getMessage());
        assertNotNull(fileMapper.selectById(file.getId()),
                "吞掉异常的表现是「检查器坏了 → 一律放行 → 档案照删」，"
                        + "而这是这道闸唯一的失效方式，且失效时一切看起来都正常");
    }

    // ==================== 夹具 ====================

    private FileDO insertFile() {
        // 🔴 tenantId 显式置 null：本类不测租户，而 randomPojo 会随机一个出来，
        //    那样在没有任何租户上下文时会撞上 FILE_ACCESS_DENIED，报错指向完全另一件事
        FileDO file = randomPojo(FileDO.class, o -> o.setConfigId(10L).setPath("tudou.jpg").setTenantId(null));
        fileMapper.insert(file);
        return file;
    }

    /**
     * 两个可控的假实现，用来测「合并」与「顺序」
     */
    static class FakeChecker implements FileRetentionChecker {

        private final Map<Long, String> answer = new LinkedHashMap<>();
        boolean answerNull;
        RuntimeException throwOnCall;

        void lock(Long fileId, String reason) {
            answer.put(fileId, reason);
        }

        void reset() {
            answer.clear();
            answerNull = false;
            throwOnCall = null;
        }

        @Override
        public Map<Long, String> findLockedFiles(Collection<Long> fileIds) {
            if (throwOnCall != null) {
                throw throwOnCall;
            }
            if (answerNull) {
                return null;
            }
            Map<Long, String> hit = new LinkedHashMap<>();
            for (Long id : answer.keySet()) {
                if (fileIds.contains(id)) {
                    hit.put(id, answer.get(id));
                }
            }
            return hit;
        }
    }

    @TestConfiguration
    static class Checkers {

        @Bean
        @Order(1)
        public FakeChecker checkerA() {
            return new FakeChecker();
        }

        @Bean
        @Order(2)
        public FakeChecker checkerB() {
            return new FakeChecker();
        }
    }

}
