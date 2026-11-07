package cn.enlev.ainb.framework.ratelimiter.core.keyresolver.impl;

import cn.hutool.crypto.SecureUtil;
import cn.enlev.ainb.framework.ratelimiter.core.annotation.RateLimiter;
import cn.enlev.ainb.framework.ratelimiter.core.keyresolver.RateLimiterKeyResolver;
import cn.enlev.ainb.framework.web.core.util.WebFrameworkUtils;
import org.aspectj.lang.JoinPoint;

/**
 * 用户级别的限流 Key 解析器，使用<b>方法名 + userId + userType</b> 组装成一个 Key
 *
 * <p>为了避免 Key 过长，使用 MD5 进行“压缩”
 *
 * <h3>🔴 Key 里刻意<b>不含</b>方法参数</h3>
 * 名字说的是「用户级别」，那么桶就必须按用户分。原来这里还拼了一段
 * {@code StrUtils.joinMethodArgs(joinPoint)}，于是桶变成了「用户 <b>×</b> 参数」——
 * 而参数恰恰是每次请求都不一样的那些东西：
 * <ul>
 *   <li>{@code GET /infra/file/presigned-url?name=不动产权证.pdf} —— 文件名进了 Key，
 *       于是一分钟签 10000 个不同文件名的写入凭证也不会触发 {@code count = 600}；</li>
 *   <li>{@code POST /infra/file/create} —— {@code path} 进了 Key，同理；</li>
 *   <li>{@code MultipartFile} 与 {@code HttpServletRequest} 更糟：它们的 {@code toString()}
 *       是 identity hash，<b>每个请求都不同</b>，Key 必然唯一。</li>
 * </ul>
 * 🔴 这类失效<b>不报任何错</b>：切面照常执行、Redis 照常 INCR、只是永远撞不到阈值。
 * 唯一的症状是「明明写了限流，压测时却把堆打爆了」，而排查方向会一路跑到对象存储上去。
 *
 * <p>🔴 需要「同一用户 + 同一参数」各算一个桶时，用 {@link DefaultRateLimiterKeyResolver}
 * ——它保留参数敏感，是四个解析器里唯一这么做的，也正是它名字里没有维度的原因。
 *
 * <p>⚠️ 匿名请求的 {@code userId} 为 null，于是<b>所有</b>匿名请求共享一个桶。
 * {@code @PermitAll} 的端点必须改用 {@link ClientIpRateLimiterKeyResolver}，
 * 否则一个人就能替全站把额度用光。参照 {@code FileController#getFileContent}。
 *
 * @author 芋道源码
 */
public class UserRateLimiterKeyResolver implements RateLimiterKeyResolver {

    @Override
    public String resolver(JoinPoint joinPoint, RateLimiter rateLimiter) {
        String methodName = joinPoint.getSignature().toString();
        Long userId = WebFrameworkUtils.getLoginUserId();
        Integer userType = WebFrameworkUtils.getLoginUserType();
        // 🔴 分隔符不能省：裸拼的话 (userId=12, userType=1) 与 (userId=1, userType=21)
        //    得到同一个 Key，两个不同的人共用一个桶 —— 而这同样不报错
        return SecureUtil.md5(methodName + '|' + userId + '|' + userType);
    }

}
