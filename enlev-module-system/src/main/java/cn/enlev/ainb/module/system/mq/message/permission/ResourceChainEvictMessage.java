package cn.enlev.ainb.module.system.mq.message.permission;

import cn.enlev.ainb.framework.mq.redis.core.pubsub.AbstractRedisChannelMessage;

/**
 * 「资源祖先链缓存已失效」的广播消息（K1）
 *
 * <h3>为什么是 Redis pub/sub 而不是 Spring Event</h3>
 * 同一个 {@code mq} 包下 sms / mail 那两个消息走的是 Spring Event（{@code @EventListener}），
 * 因为它们的消费者本来就在同一个进程里。本消息要解决的恰恰是<b>跨进程</b>：
 * {@code GrantDecisionService#resourceChainCache} 是进程内的 {@code ConcurrentHashMap}，
 * {@code clear()} 只清本进程 —— 多实例部署时 A 清了、B 还拿着旧链，
 * 同一个用户刷新两次会得到两种权限。
 * 所以必须走 {@code AbstractRedisChannelMessage}，由 {@code RedisMessageListenerContainer} 投递到每个实例。
 *
 * <h3>为什么没有载荷</h3>
 * 失效是<b>全量</b>的：缓存键是权限串，而一次资源树变更影响到哪些串无法从变更点推出来
 * （改一个节点的 {@code path} 会连带改变它全部后代的祖先链）。
 * 既然只能整表清，就没有值得带的字段。
 * 🔴 别为了「精确失效」往这里加 resource id —— 那会诱导消费侧写一个按 id 反查权限串的逻辑，
 * 而它必然漏掉后代，漏掉的后果是<b>静默的旧链继续生效</b>。
 *
 * @author 走进新时代
 */
public class ResourceChainEvictMessage extends AbstractRedisChannelMessage {
}
