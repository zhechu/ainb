package cn.enlev.ainb.module.infra.framework.security.config;

import cn.enlev.ainb.framework.security.config.AuthorizeRequestsCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/**
 * Infra 模块的 Security 配置
 */
@Configuration(proxyBeanMethods = false, value = "infraSecurityConfiguration")
public class SecurityConfiguration {

    @Bean("infraAuthorizeRequestsCustomizer")
    public AuthorizeRequestsCustomizer authorizeRequestsCustomizer() {
        return new AuthorizeRequestsCustomizer() {

            @Override
            public void customize(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry registry) {
                // Swagger 接口文档
                registry.requestMatchers("/v3/api-docs/**").permitAll()
                        .requestMatchers("/webjars/**").permitAll()
                        .requestMatchers("/swagger-ui.html").permitAll()
                        .requestMatchers("/swagger-ui/**").permitAll();
                // Spring Boot Actuator 的安全配置
                registry.requestMatchers("/actuator").permitAll()
                        .requestMatchers("/actuator/**").permitAll();
                // Druid 监控。🔴 这句 permitAll 不能删，也别以为删了就能保护控制台：
                // Druid 的 StatViewServlet 自带登录页，被 Spring Security 拦掉就再也进不去了。
                // 真正的防护只有 application-{profile}.yaml 里的 stat-view-servlet.allow（IP 白名单，
                // 留空即允许所有访问）与 login-password；生产环境直接把 enabled 置 false。
                registry.requestMatchers("/druid/**").permitAll();
                // 文件读取。🔴 这句 permitAll 必须留着，收窄不在这里做：
                // 启凌智估方案 §1.9 B1 把 GET /infra/file/{configId}/get/** 收窄成了白名单，
                // 白名单判据（biz_type='QLZG_SEAL'，或存储器不支持 presign）要读 infra_file 与
                // infra_file_config 两张表，Security 这一层拿不到，所以判定落在
                // FileController#getFileContent 里，被拒时回真 403。
                // 🔴 删掉这句不能保护任何东西，只会把非 S3 私有化部署（DB / LOCAL / FTP / SFTP）
                // 的图片全部打死 —— 那四种存储写入 infra_file.url 的就是这条路由，
                // 两个前端都在未鉴权的 <img src> / <a href> 里直接加载它。
                registry.requestMatchers(buildAdminApi("/infra/file/*/get/**")).permitAll();
            }

        };
    }

}
