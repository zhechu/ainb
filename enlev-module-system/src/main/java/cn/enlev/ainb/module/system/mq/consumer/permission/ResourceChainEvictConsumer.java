package cn.enlev.ainb.module.system.mq.consumer.permission;

import cn.enlev.ainb.framework.mq.redis.core.pubsub.AbstractRedisChannelMessageListener;
import cn.enlev.ainb.module.system.mq.message.permission.ResourceChainEvictMessage;
import cn.enlev.ainb.module.system.service.permission.GrantDecisionService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@link ResourceChainEvictMessage} 的消费者：清掉<b>本进程</b>的资源祖先链缓存（K1）
 *
 * <h3>🔴 这里必须调 {@code clearResourceChainCache()}，绝不能调 {@code evictResourceChainCache()}</h3>
 * 后者清完还会再广播一次。而 Redis pub/sub 会把消息投递给<b>包括发布者自己在内</b>的所有订阅者，
 * 于是「A 发布 → A、B 都收到 → 都再发布 → 都再收到 ……」变成一个自我维持的环：
 * 一次菜单保存能打出一场广播风暴，而风暴里的每条消息都在清缓存，
 * 表现是<b>授权判定持续退化成全量查库</b> —— 一个看起来像「系统突然变慢」的故障，
 * 且只在多实例（或者本地起了两个进程）时出现。
 *
 * <p>🔴 别把「不重复广播」这件事寄托在消息里去重（例如带一个 origin 实例 id 再比对）：
 * 那需要每条消息都知道自己是谁发的，而这个信息在 {@code RedisMessageListenerContainer}
 * 那一层是拿不到的。让<b>消费侧天生不会发</b>，比让消息自己认路简单得多，也不会漏。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class ResourceChainEvictConsumer extends AbstractRedisChannelMessageListener<ResourceChainEvictMessage> {

    @Resource
    private GrantDecisionService grantDecisionService;

    @Override
    public void onMessage(ResourceChainEvictMessage message) {
        grantDecisionService.clearResourceChainCache();
        log.info("[onMessage][收到资源链缓存失效广播，本进程已清空]");
    }

}
