package cn.enlev.ainb.module.system.service.permission;

import cn.enlev.ainb.framework.mq.redis.core.RedisMQTemplate;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.system.dal.dataobject.permission.ResourceDO;
import cn.enlev.ainb.module.system.dal.mysql.permission.ResourceMapper;
import cn.enlev.ainb.module.system.framework.permission.config.PermissionProperties;
import cn.enlev.ainb.module.system.mq.message.permission.ResourceChainEvictMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code GrantDecisionService#resourceChainCache} 的失效机制（K1）
 *
 * <h3>这个缓存的两种错法都是静默的</h3>
 * <ol>
 *   <li><b>永不过期</b>：绕过应用直接改库（跑增量脚本改 {@code path} / {@code menu_id}）时
 *       没有任何 Java 代码被执行，也就没有任何驱逐。表现是「非超管的授权判定仍按旧链走，
 *       且不重启不会好」，而它的症状（左侧菜单里少一项）最容易被误诊成种子脚本写错了；</li>
 *   <li><b>过期得太快，等于没有缓存</b>：判定路径每次登录、每个 {@code @PreAuthorize} 都要走，
 *       冷查一次是「1 次批量 path IN + N 次祖先路径」。TTL 给小了，
 *       表面上一切正常，只是系统慢慢变回压测前那个 ~100ms 的样子。</li>
 * </ol>
 * 所以两边都要钉：{@link #expiredEntryIsReloadedInsteadOfServed()} 与
 * {@link #chainIsServedFromCacheWithinTtl()} / {@link #freshEntryIsNotReloadedEvenIfDatabaseChanged()}。
 *
 * <p>⚠️ 走 {@code resolveResourceChain} 这个公开入口而不是反射调私有的 {@code chainsOf}：
 * 塌缩开关默认关闭时 {@code lookupOf} 直接原样返回权限串，这条路径只碰
 * {@code permissionProperties} 与 {@code resourceMapper} 两个依赖，其余字段留 null 也不会被打到。
 *
 * <p>⚠️ 造的资源一律 {@code path = null}：那样 {@code buildResourceChain} 会直接返回
 * 「只有自己」的链，不再去查祖先 —— 本类要测的是<b>缓存</b>，不是物化路径上溯
 * （那是 {@link GrantDecisionServiceTest} 的事）。
 *
 * @author 走进新时代
 */
public class ResourceChainCacheTest extends BaseMockitoUnitTest {

    private static final String PERMISSION = "qlzg:project:view";

    @InjectMocks
    private GrantDecisionService grantDecisionService;

    /** 真对象而非 @Mock：塌缩开关的默认值必须来自 PermissionProperties 自己 */
    @Spy
    private PermissionProperties permissionProperties = new PermissionProperties();

    @Mock
    private ResourceMapper resourceMapper;

    @Mock
    private RedisMQTemplate redisMQTemplate;

    @Test
    @DisplayName("TTL 内第二次读不再查库——把 TTL 调成 0 就等于把缓存删了，而这条路径每次登录都要走")
    void chainIsServedFromCacheWithinTtl() {
        ResourceDO resource = resource();
        when(resourceMapper.selectListByPermission(PERMISSION)).thenReturn(List.of(resource));

        assertEquals(List.of(resource), grantDecisionService.resolveResourceChain(PERMISSION));
        assertEquals(List.of(resource), grantDecisionService.resolveResourceChain(PERMISSION));

        verify(resourceMapper, times(1)).selectListByPermission(PERMISSION);
        assertEquals(1, grantDecisionService.resourceChainCache.size());
    }

    @Test
    @DisplayName("🔴 过期的条目必须重新查库——这正是 K1 要治的「不重启不会好」")
    void expiredEntryIsReloadedInsteadOfServed() {
        ResourceDO stale = resource();
        when(resourceMapper.selectListByPermission(PERMISSION)).thenReturn(List.of(stale));
        grantDecisionService.resolveResourceChain(PERMISSION);

        // 植入一个已过期的条目，模拟「增量脚本直接改了库、没有任何 Java 代码被触发」：
        // 那时唯一能让新链生效的机制就是 TTL
        plantExpiredEntry(stale);
        when(resourceMapper.selectListByPermission(PERMISSION)).thenReturn(List.of());

        assertTrue(grantDecisionService.resolveResourceChain(PERMISSION).isEmpty(),
                "过期条目被端出来了 —— 旧的祖先链会继续生效，直到进程重启");
        verify(resourceMapper, times(2)).selectListByPermission(PERMISSION);
    }

    @Test
    @DisplayName("未过期的条目不会因为库里变了就自动更新——TTL 是兜底，驱逐才是正路")
    void freshEntryIsNotReloadedEvenIfDatabaseChanged() {
        ResourceDO resource = resource();
        when(resourceMapper.selectListByPermission(PERMISSION)).thenReturn(List.of(resource));
        assertEquals(List.of(resource), grantDecisionService.resolveResourceChain(PERMISSION));

        // 🔴 这条断言的是「刻意接受的脏窗口」，不是缺陷：资源树在两次部署之间几乎是静态的，
        //    为它每次查库不值当。但正因为有这个窗口，ResourceServiceImpl 那 5 个写方法
        //    的驱逐一行都不能少 —— 见 ResourceServiceImplTest#testEvictChainCache_五个写方法都驱逐
        //
        // lenient：这个桩**被设计成永远不会被消费**，它扮演的是「库里已经变了」这个前提；
        // STRICT_STUBS 会把没用到的桩判成多余，而「没用到」恰恰就是本用例要通过的样子。
        // 真正的证据是下面那句 times(1) —— 第二次读一次库都没查
        lenient().when(resourceMapper.selectListByPermission(PERMISSION)).thenReturn(List.of());
        assertEquals(List.of(resource), grantDecisionService.resolveResourceChain(PERMISSION),
                "TTL 内的读取就该走缓存；这条如果失败，说明缓存已经退化成每次查库");
        verify(resourceMapper, times(1)).selectListByPermission(PERMISSION);
    }

    @Test
    @DisplayName("🔴 驱逐先清本进程、再广播：Redis 挂了也不该让本进程拿着明知过期的链继续判权限")
    void evictClearsLocallyAndBroadcasts() {
        populateCache();

        grantDecisionService.evictResourceChainCache();

        assertTrue(grantDecisionService.resourceChainCache.isEmpty());
        verify(redisMQTemplate).send(any(ResourceChainEvictMessage.class));
    }

    @Test
    @DisplayName("广播失败只 WARN 不抛——否则「菜单保存失败」这个更大的问题会盖掉「缓存晚 5 分钟过期」这个更小的")
    void broadcastFailureDoesNotFailTheEviction() {
        populateCache();
        doThrow(new IllegalStateException("redis 连不上"))
                .when(redisMQTemplate).send(any(ResourceChainEvictMessage.class));

        assertDoesNotThrow(() -> grantDecisionService.evictResourceChainCache());
        assertTrue(grantDecisionService.resourceChainCache.isEmpty(),
                "本地那一份必须已经清掉了 —— 顺序反过来的话，广播一失败本进程就继续用旧链");
    }

    @Test
    @DisplayName("🔴 收到广播的那一侧只清本地、绝不再广播——否则 A→B→A 会形成自我维持的广播风暴")
    void clearResourceChainCacheDoesNotRebroadcast() {
        populateCache();

        grantDecisionService.clearResourceChainCache();

        assertTrue(grantDecisionService.resourceChainCache.isEmpty());
        // Redis pub/sub 会把消息投递给包括发布者自己在内的所有订阅者，
        // 所以「消费侧再广播」不是多一次开销，是一个不会自己停下来的环
        verifyNoInteractions(redisMQTemplate);
    }

    // ==================== 辅助 ====================

    private void populateCache() {
        when(resourceMapper.selectListByPermission(PERMISSION)).thenReturn(List.of(resource()));
        grantDecisionService.resolveResourceChain(PERMISSION);
        assertEquals(1, grantDecisionService.resourceChainCache.size());
    }

    /**
     * 把缓存里那条换成「一毫秒前就过期了」的样子
     *
     * <p>⚠️ 直接往 map 里塞，而不是把 TTL 改成 0 再等：那样要么给生产代码塞一个假时钟，
     * 要么让测试真的去 sleep。字段与 {@code ResourceChainEntry} 是包内可见的，
     * 就是为了这里能这样测 —— 生产侧没有第二个读取方
     */
    private void plantExpiredEntry(ResourceDO stale) {
        grantDecisionService.resourceChainCache.put(PERMISSION,
                new GrantDecisionService.ResourceChainEntry(
                        List.of(List.of(stale)), System.currentTimeMillis() - 1));
    }

    private static ResourceDO resource() {
        ResourceDO resource = new ResourceDO();
        resource.setId(100L);
        resource.setPermission(PERMISSION);
        // path 留空：buildResourceChain 就不会再去查祖先，本类只测缓存
        resource.setPath(null);
        return resource;
    }

}
