package cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl;

import cn.hutool.crypto.SecureUtil;
import cn.hutool.system.SystemUtil;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.RateLimiterKeyResolver;
import org.aspectj.lang.JoinPoint;

/**
 * Server 节点级别的限流 Key 解析器，使用<b>方法名 + 本机 IP@PID</b> 组装成一个 Key
 *
 * <p>为了避免 Key 过长，使用 MD5 进行“压缩”
 *
 * <h3>🔴 Key 里刻意<b>不含</b>方法参数，理由与后果见 {@link UserRateLimiterKeyResolver} 的类注释</h3>
 * 一句话版本：拼上参数之后「本节点每秒最多 N 次」就变成
 * 「本节点上每种参数组合各每秒 N 次」，而参数组合的个数由调用方决定。
 *
 * <p>🔴 这个解析器给的是<b>单机</b>额度：Key 里带着 PID，多副本部署时各算各的，
 * 集群总额度 = {@code count × 副本数}。要卡集群总额度就用
 * {@link DefaultRateLimiterKeyResolver}（Key 里没有节点身份，Redis 是共享的）。
 *
 * @author 芋道源码
 */
public class ServerNodeRateLimiterKeyResolver implements RateLimiterKeyResolver {

    @Override
    public String resolver(JoinPoint joinPoint, RateLimiter rateLimiter) {
        String methodName = joinPoint.getSignature().toString();
        String serverNode = String.format("%s@%d", SystemUtil.getHostInfo().getAddress(), SystemUtil.getCurrentPID());
        return SecureUtil.md5(methodName + '|' + serverNode);
    }

}
