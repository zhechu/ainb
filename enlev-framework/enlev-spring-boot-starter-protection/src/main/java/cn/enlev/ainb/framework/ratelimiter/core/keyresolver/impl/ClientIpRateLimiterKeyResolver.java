package cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl;

import cn.hutool.crypto.SecureUtil;
import cn.enlev.ainb.framework.common.util.servlet.ServletUtils;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.RateLimiterKeyResolver;
import org.aspectj.lang.JoinPoint;

/**
 * IP 级别的限流 Key 解析器，使用<b>方法名 + IP</b> 组装成一个 Key
 *
 * <p>为了避免 Key 过长，使用 MD5 进行“压缩”
 *
 * <h3>🔴 Key 里刻意<b>不含</b>方法参数，理由与后果见 {@link UserRateLimiterKeyResolver} 的类注释</h3>
 * 一句话版本：拼上参数之后桶就变成了「IP × 参数」，而下载路由的参数里带着
 * {@code configId} 与整个文件路径 —— 换一条路径就是一个新桶，
 * {@code count = 120} 于是变成「每个文件各 120 次」。
 *
 * <p>🔴 本解析器是 {@code @PermitAll} 端点的<b>唯一</b>选择：
 * 那种端点没有登录态，用 {@link UserRateLimiterKeyResolver} 会把所有匿名请求
 * 塞进同一个 {@code userId = null} 的桶，一个人刷完就等于全站被限。
 *
 * <p>⚠️ 代价是同一 NAT 出口后面的一个机构会互相连坐。这是 IP 维度的固有取舍，
 * 不是可以调参消掉的：要按机构限流就得先有登录态，而 {@code @PermitAll} 恰恰意味着没有。
 *
 * @author 芋道源码
 */
public class ClientIpRateLimiterKeyResolver implements RateLimiterKeyResolver {

    @Override
    public String resolver(JoinPoint joinPoint, RateLimiter rateLimiter) {
        String methodName = joinPoint.getSignature().toString();
        String clientIp = ServletUtils.getClientIP();
        return SecureUtil.md5(methodName + '|' + clientIp);
    }

}
