package cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl;

import cn.hutool.crypto.SecureUtil;
import cn.enlev.ainb.framework.common.util.string.StrUtils;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.RateLimiterKeyResolver;
import org.aspectj.lang.JoinPoint;

/**
 * 默认（全局级别）限流 Key 解析器，使用方法名 + 方法参数，组装成一个 Key
 *
 * 为了避免 Key 过长，使用 MD5 进行“压缩”
 *
 * <h3>🔴 四个解析器里<b>只有这一个</b>把方法参数算进 Key，这是它的定义特征</h3>
 * 「全局」指的是<b>不区分调用者</b>：没有 userId、没有 IP，所有人在同一个桶里排队，
 * 于是一个人刷满额度就等于对全站限流。要按调用者分桶就用
 * {@link UserRateLimiterKeyResolver} / {@link ClientIpRateLimiterKeyResolver}，
 * 🔴 而那三个<b>不看参数</b> —— 参数每请求都变的端点（文件名、路径、一次性令牌）
 * 挂上它们才有意义，挂上本解析器则永远撞不到阈值。
 *
 * <p>⚠️ 反过来说，本解析器要生效就要求参数是<b>可枚举</b>的。
 * 拿它去限一个带随机 token 的方法，效果与不限流完全相同，而且不报错。
 *
 * @author 芋道源码
 */
public class DefaultRateLimiterKeyResolver implements RateLimiterKeyResolver {

    @Override
    public String resolver(JoinPoint joinPoint, RateLimiter rateLimiter) {
        String methodName = joinPoint.getSignature().toString();
        String argsStr = StrUtils.joinMethodArgs(joinPoint);
        return SecureUtil.md5(methodName + argsStr);
    }

}
