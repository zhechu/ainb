package cn.enlev.ainb.module.infra.framework.file.config;

import cn.enlev.ainb.module.infra.service.metering.FileAccessLogSource;
import cn.enlev.ainb.module.infra.service.metering.LocalDirFileAccessLogSource;
import cn.enlev.ainb.module.infra.service.metering.NoopFileAccessLogSource;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 文件计量与对账的装配
 *
 * <h3>🔴 这里<b>不用</b> {@code @ConditionalOnMissingBean}，也不用两个 {@code @Component}</h3>
 * 「谁当 {@link FileAccessLogSource}」是一个<b>配置决定</b>，不是「容器里有没有别的实现」决定的。
 * 写成条件装配有两个坏处：① 本模块不是自动配置，普通 {@code @Configuration} 上的
 * {@code @ConditionalOnMissingBean} 依赖注册顺序，换个人加个 {@code @Component} 就可能翻盘，
 * 而翻盘的表现是「对账一直在跑、但读的是 Noop」——全程无异常；
 * ② 两个都注册成 {@code @Component} 会让注入点歧义，于是有人加 {@code @Primary}，
 * 于是配置键变成装饰。
 * 一个 {@code @Bean} 方法里一个 if，是最难被绕过去的写法。
 *
 * @author 走进新时代
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FileMeteringProperties.class)
public class FileMeteringConfiguration {

    @Bean
    public FileAccessLogSource fileAccessLogSource(FileMeteringProperties properties) {
        if (StrUtil.isBlank(properties.getAccessLogDir())) {
            // 🔴 启动时就说一次。等到凌晨三点对账摘要里才出现，运维要三天后才发现账单一直暂估
            log.warn("[fileAccessLogSource][未配置 enlev.infra.file-metering.access-log-dir，"
                    + "对象存储访问日志源为空实现：下行流量的 actual_bytes 无从回填，"
                    + "意图行会一直保持 INTENT、账单按意图值标「暂估」。"
                    + "非 S3 存储本来就不需要对账；S3 部署要消掉暂估请配这个键]");
            return new NoopFileAccessLogSource();
        }
        log.info("[fileAccessLogSource][访问日志源 = 本机目录({})，文件名模板({})，空文件当作「没人下载」= {}]",
                properties.getAccessLogDir(), properties.getAccessLogFilePattern(),
                properties.isEmptyLogMeansQuietDay());
        return new LocalDirFileAccessLogSource(properties.getAccessLogDir(),
                properties.getAccessLogFilePattern(), properties.isEmptyLogMeansQuietDay());
    }

}
