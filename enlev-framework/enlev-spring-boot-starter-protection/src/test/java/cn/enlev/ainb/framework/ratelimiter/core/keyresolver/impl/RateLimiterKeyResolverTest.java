package cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl;

import cn.enlev.ainb.framework.web.core.util.WebFrameworkUtils;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 四个限流 Key 解析器的单元测试
 *
 * <h3>🔴 这组测试钉的是「限流有没有在限流」，不是「Key 长什么样」</h3>
 * 解析器算错 Key 的后果<b>不报错</b>：切面照常执行、Redis 照常 INCR、只是永远撞不到阈值。
 * 原来三个「按维度」的解析器都把方法参数折进了 Key，于是
 * {@code GET /infra/file/presigned-url?name=不动产权证.pdf} 的桶是「用户 × 文件名」——
 * 换一个文件名就是一个新桶，那条 {@code count = 600} 的上限实际限的是
 * 「同一个文件名每分钟签 600 次」，等于没限。而它签的是对象存储的<b>写入</b>凭证。
 *
 * <p>🔴 所以每个「按维度」的解析器都有两条断言：<b>参数变了 Key 不变</b>、
 * <b>压根没读过参数</b>（{@code verify(never()).getArgs()}）。
 * 后者是前者的加强版：光比 Key 只能证明这一次的参数没被用上，
 * 而 {@code never()} 证明的是它没有这条通路。
 *
 * <p>🔴 {@link DefaultRateLimiterKeyResolver} 的断言<b>方向相反</b>：它必须仍然算参数。
 * 它是四个里唯一这么做的，也是「同一个方法 + 同一份载荷各算一个桶」这个语义的唯一入口，
 * 顺手把它也改成不看参数的话，那个语义就没有解析器可提供了。
 *
 * <p>⚠️ {@code Signature#toString()} 是 {@code Object} 的方法，Mockito <b>不允许</b>打桩。
 * 这里靠「同一个 mock 实例的默认 toString 稳定、不同实例的互不相同」来区分方法，
 * 不要改成 {@code when(signature.toString())}——那会抛 {@code UnfinishedStubbingException}。
 *
 * @author 走进新时代
 */
@ExtendWith(MockitoExtension.class)
public class RateLimiterKeyResolverTest {

    private final UserRateLimiterKeyResolver userResolver = new UserRateLimiterKeyResolver();
    private final ClientIpRateLimiterKeyResolver clientIpResolver = new ClientIpRateLimiterKeyResolver();
    private final ServerNodeRateLimiterKeyResolver serverNodeResolver = new ServerNodeRateLimiterKeyResolver();
    private final DefaultRateLimiterKeyResolver defaultResolver = new DefaultRateLimiterKeyResolver();

    @AfterEach
    public void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ==================== UserRateLimiterKeyResolver ====================

    @Test
    public void userResolverIgnoresArgs() {
        bindRequest(1024L, 2, "10.0.0.1");
        Signature signature = mock(Signature.class);
        // 🔴 复刻 presigned-url 的真实调用形态：同一个用户、同一个方法，只有文件名在变
        JoinPoint first = joinPointWithArgs(signature, "不动产权证.pdf", "qlzg/material/1024");
        JoinPoint second = joinPointWithArgs(signature, "查勘照片-001.jpg", "qlzg/material/1024");

        assertEquals(userResolver.resolver(first, null), userResolver.resolver(second, null),
                "参数不同就该是不同桶的话，这条限流永远不会触发");
        verify(first, never()).getArgs();
        verify(second, never()).getArgs();
    }

    @Test
    public void userResolverSeparatesUsers() {
        Signature signature = mock(Signature.class);
        bindRequest(1024L, 2, "10.0.0.1");
        String alice = userResolver.resolver(joinPoint(signature), null);
        bindRequest(2048L, 2, "10.0.0.1");
        String bob = userResolver.resolver(joinPoint(signature), null);

        assertNotEquals(alice, bob, "两个用户共用一个桶的话，一个人刷满额度就等于对全站限流");
    }

    @Test
    public void userResolverSeparatesUserTypes() {
        Signature signature = mock(Signature.class);
        // 🔴 裸拼 userId + userType 的话 (12, 1) 与 (1, 21) 会撞成同一个 Key，
        //    两个不同的人共用一个桶 —— 分隔符就是为这个加的
        bindRequest(12L, 1, "10.0.0.1");
        String member = userResolver.resolver(joinPoint(signature), null);
        bindRequest(1L, 21, "10.0.0.1");
        String admin = userResolver.resolver(joinPoint(signature), null);

        assertNotEquals(member, admin);
    }

    @Test
    public void userResolverSeparatesMethods() {
        bindRequest(1024L, 2, "10.0.0.1");

        assertNotEquals(userResolver.resolver(joinPoint(mock(Signature.class)), null),
                userResolver.resolver(joinPoint(mock(Signature.class)), null),
                "两个端点共用一个桶的话，刷爆 A 就能顺手锁死 B");
    }

    // ==================== ClientIpRateLimiterKeyResolver ====================

    @Test
    public void clientIpResolverIgnoresArgs() {
        bindRequest(null, null, "10.0.0.9");
        Signature signature = mock(Signature.class);
        // 🔴 复刻过堆下载路由：@PermitAll 没有登录态，参数里带着 configId 与整条文件路径。
        //    request / response 由 StrUtils 排除，剩下的 configId 与路径照样能把桶切碎
        JoinPoint first = joinPointWithArgs(signature, "", "", 1L);
        JoinPoint second = joinPointWithArgs(signature, "", "", 2L);

        assertEquals(clientIpResolver.resolver(first, null), clientIpResolver.resolver(second, null));
        verify(first, never()).getArgs();
    }

    @Test
    public void clientIpResolverSeparatesIps() {
        Signature signature = mock(Signature.class);
        bindRequest(null, null, "10.0.0.9");
        String one = clientIpResolver.resolver(joinPoint(signature), null);
        bindRequest(null, null, "10.0.0.10");
        String other = clientIpResolver.resolver(joinPoint(signature), null);

        assertNotEquals(one, other);
    }

    // ==================== ServerNodeRateLimiterKeyResolver ====================

    @Test
    public void serverNodeResolverIgnoresArgs() {
        Signature signature = mock(Signature.class);
        JoinPoint first = joinPointWithArgs(signature, "a.pdf");
        JoinPoint second = joinPointWithArgs(signature, "b.pdf");

        assertEquals(serverNodeResolver.resolver(first, null), serverNodeResolver.resolver(second, null));
        verify(first, never()).getArgs();
    }

    // ==================== DefaultRateLimiterKeyResolver ====================

    @Test
    public void defaultResolverStillKeysOnArgs() {
        Signature signature = mock(Signature.class);
        JoinPoint first = joinPointWithArgs(signature, "a.pdf");
        JoinPoint second = joinPointWithArgs(signature, "b.pdf");

        assertNotEquals(defaultResolver.resolver(first, null), defaultResolver.resolver(second, null),
                "Default 是四个里唯一算参数的，改成不算就等于删掉了这个语义");
    }

    @Test
    public void defaultResolverTreatsSameArgsAsSameBucket() {
        Signature signature = mock(Signature.class);

        assertEquals(defaultResolver.resolver(joinPointWithArgs(signature, "a.pdf"), null),
                defaultResolver.resolver(joinPointWithArgs(signature, "a.pdf"), null));
    }

    // ==================== 脚手架 ====================

    /**
     * 把请求绑到 {@link RequestContextHolder} 上
     *
     * <p>🔴 {@code userType} 必须显式给（要按用户分桶时）：
     * {@code WebFrameworkUtils#getLoginUserType} 在 attribute 缺失时会回落到「按 URL 前缀猜」，
     * 而那要读一个由 Spring 注入的静态 {@code properties} —— 纯单测里它是 null，直接 NPE。
     * ClientIp 那两个用例传的 null 是<b>有意的</b>：{@code @PermitAll} 路由本来就没有登录态。
     */
    private void bindRequest(Long userId, Integer userType, String remoteAddr) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddr);
        if (userId != null) {
            WebFrameworkUtils.setLoginUserId(request, userId);
        }
        if (userType != null) {
            WebFrameworkUtils.setLoginUserType(request, userType);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private JoinPoint joinPoint(Signature signature) {
        JoinPoint joinPoint = mock(JoinPoint.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        return joinPoint;
    }

    /**
     * 带参数的 JoinPoint
     *
     * <p>🔴 {@code getArgs()} 用 {@code lenient()} 打桩：三个「按维度」的解析器<b>不该</b>调它，
     * 而 STRICT_STUBS 会把「打了桩却没被调用」判成 {@code UnnecessaryStubbingException}。
     * 这里恰恰<b>要</b>它不被调用 —— 所以桩必须留着（否则 {@code never()} 无从验证一个不存在的路径），
     * 严格性交给紧随其后的 {@code verify(never())} 来把关。
     */
    private JoinPoint joinPointWithArgs(Signature signature, Object... args) {
        JoinPoint joinPoint = joinPoint(signature);
        lenient().when(joinPoint.getArgs()).thenReturn(args);
        return joinPoint;
    }

}
