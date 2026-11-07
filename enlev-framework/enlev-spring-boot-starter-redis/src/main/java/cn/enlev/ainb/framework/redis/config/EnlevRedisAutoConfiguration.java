package cn.enlev.ainb.framework.redis.config;

import cn.hutool.core.util.ReflectUtil;
import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.redisson.spring.starter.RedissonAutoConfigurationCustomizer;
import org.redisson.spring.starter.RedissonAutoConfigurationV2;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

/**
 * Redis 配置类
 */
@AutoConfiguration(before = RedissonAutoConfigurationV2.class) // 目的：使用自己定义的 RedisTemplate Bean
public class EnlevRedisAutoConfiguration {

    /**
     * 把【空白口令】归一成【没有口令】。
     *
     * <p>不加这个的话，{@code spring.data.redis.password} 配成空串会导致启动失败：
     * <pre>
     * ERR Client sent AUTH, but no password is set
     * </pre>
     * 原因是 Redisson 的自动配置（{@code RedissonAutoConfigurationV2} / {@code V4}）
     * 把 {@code RedisProperties#getPassword()} 的返回值<b>不加判断地</b>塞进
     * {@code Config#setPassword}，而握手时的判断是 {@code password != null} —— 空串不是 null，
     * 于是照发 {@code AUTH ""}，被没设口令的 Redis 拒绝。
     *
     * <p>🔴 「空串 = 无口令」这个约定<b>不是</b>想当然：Spring Boot 自己的
     * {@code LettuceConnectionConfiguration} 走的是 {@code StringUtils.hasText}，空串就等于没配；
     * 而 {@code spring.data.redis.password} 在三个 profile 里都是 {@code ${REDIS_PASSWORD}}（无默认值），
     * 内网那台确实没设口令的 Redis 只能显式给 {@code REDIS_PASSWORD=}（空值）。
     * 换客户端就不该换语义，所以在这一层补齐。
     *
     * <p>⚠️ 用 {@code RedissonAutoConfigurationCustomizer} 而不是去改属性源：
     * 属性一旦被 {@code PropertySource} 提供出来就没法「取消」——
     * 排在前面的源返回 null 只会让解析继续往后找，最终仍然拿到 yaml 里那个空串。
     * 而 {@code Config#getPassword} / {@code setPassword} 都是 public 的，
     * 所以这个 customizer 与单机 / 哨兵 / 集群哪种模式无关，不用去碰 protected 的分模式 getter。
     */
    @Bean
    public RedissonAutoConfigurationCustomizer blankRedisPasswordCustomizer() {
        return config -> {
            if (StrUtil.isBlank(config.getPassword())) {
                config.setPassword(null);
            }
        };
    }

    /**
     * 创建 RedisTemplate Bean，使用 JSON 序列化方式
     */
    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
        // 创建 RedisTemplate 对象
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        // 设置 RedisConnection 工厂。😈 它就是实现多种 Java Redis 客户端接入的秘密工厂。感兴趣的胖友，可以自己去撸下。
        template.setConnectionFactory(factory);
        // 使用 String 序列化方式，序列化 KEY 。
        template.setKeySerializer(RedisSerializer.string());
        template.setHashKeySerializer(RedisSerializer.string());
        // 使用 JSON 序列化方式，序列化 VALUE
        RedisSerializer<?> redisSerializer = buildRedisSerializer();
        template.setValueSerializer(redisSerializer);
        template.setHashValueSerializer(redisSerializer);
        return template;
    }

    public static RedisSerializer<?> buildRedisSerializer() {
        RedisSerializer<Object> json = RedisSerializer.json();
        // 解决 LocalDateTime 的序列化
        ObjectMapper objectMapper = (ObjectMapper) ReflectUtil.getFieldValue(json, "mapper");
        objectMapper.registerModules(new JavaTimeModule());
        return json;
    }

}
