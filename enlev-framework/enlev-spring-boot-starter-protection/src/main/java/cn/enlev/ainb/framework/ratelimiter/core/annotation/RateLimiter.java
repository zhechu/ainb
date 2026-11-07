package cn.enlev.ainb.framework.ratelimiter.core.annotation;

import cn.enlev.ainb.framework.common.exception.enums.GlobalErrorCodeConstants;
import cn.enlev.ainb.framework.idempotent.core.keyresolver.impl.ExpressionIdempotentKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.RateLimiterKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.ClientIpRateLimiterKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.DefaultRateLimiterKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.ServerNodeRateLimiterKeyResolver;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl.UserRateLimiterKeyResolver;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

/**
 * 限流注解
 *
 * @author 芋道源码
 */
@Target({ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimiter {

    /**
     * 限流的时间，默认为 1 秒
     */
    int time() default 1;
    /**
     * 时间单位，默认为 SECONDS 秒
     */
    TimeUnit timeUnit() default TimeUnit.SECONDS;

    /**
     * 限流次数
     */
    int count() default 100;

    /**
     * 提示信息，请求过快的提示
     *
     * @see GlobalErrorCodeConstants#TOO_MANY_REQUESTS
     */
    String message() default ""; // 为空时，使用 TOO_MANY_REQUESTS 错误提示

    /**
     * 使用的 Key 解析器
     *
     * <p>🔴 选型只看一件事：<b>Key 里要不要算方法参数</b>。
     * 只有 {@link DefaultRateLimiterKeyResolver} 算，另外三个都只按各自的维度分桶 ——
     * 因为它们的维度（用户 / IP / 节点）与参数无关，而参数往往是每请求都不同的
     * （文件名、路径、一次性令牌、{@code MultipartFile} 的 identity hash）。
     * 把这类参数算进 Key，桶数就等于请求数，限流<b>永远不触发且不报错</b>。
     *
     * @see DefaultRateLimiterKeyResolver 全局级别（不区分调用者，🔴 唯一算方法参数的一个）
     * @see UserRateLimiterKeyResolver 用户 ID 级别（⚠️ 匿名请求的 userId 为 null，会全站共用一个桶）
     * @see ClientIpRateLimiterKeyResolver 用户 IP 级别（🔴 {@code @PermitAll} 端点必须用它）
     * @see ServerNodeRateLimiterKeyResolver 服务器 Node 级别（⚠️ 单机额度，多副本时总额度 = count × 副本数）
     * @see ExpressionIdempotentKeyResolver 自定义表达式，通过 {@link #keyArg()} 计算
     */
    Class<? extends RateLimiterKeyResolver> keyResolver() default DefaultRateLimiterKeyResolver.class;
    /**
     * 使用的 Key 参数
     */
    String keyArg() default "";

}
