package cn.enlev.ainb.module.im.framework.web.config;

import cn.enlev.ainb.framework.swagger.config.EnlevSwaggerAutoConfiguration;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * im 模块的 web 组件的 Configuration
 */
@Configuration(proxyBeanMethods = false)
public class ImWebConfiguration {

    /**
     * im 模块的 API 分组
     */
    @Bean
    public GroupedOpenApi imGroupedOpenApi() {
        return EnlevSwaggerAutoConfiguration.buildGroupedOpenApi("im");
    }

}
