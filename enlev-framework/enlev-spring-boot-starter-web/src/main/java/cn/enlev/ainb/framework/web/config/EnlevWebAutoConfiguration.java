package cn.enlev.ainb.framework.web.config;

import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.common.biz.infra.logger.ApiErrorLogCommonApi;
import cn.enlev.ainb.framework.common.enums.WebFilterOrderEnum;
import cn.enlev.ainb.framework.web.core.filter.CacheRequestBodyFilter;
import cn.enlev.ainb.framework.web.core.filter.DemoFilter;
import cn.enlev.ainb.framework.web.core.handler.GlobalExceptionHandler;
import cn.enlev.ainb.framework.web.core.handler.GlobalResponseBodyHandler;
import cn.enlev.ainb.framework.web.core.util.WebFrameworkUtils;
import com.google.common.collect.Maps;
import jakarta.servlet.Filter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.web.client.RestTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcRegistrations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

@AutoConfiguration
@EnableConfigurationProperties(WebProperties.class)
public class EnlevWebAutoConfiguration {

    /**
     * 允许前端 JS 读取的自定义响应头
     *
     * <p>🔴 <b>加一个新的自定义响应头，必须同时加进这里</b>，否则它在浏览器里恒为
     * {@code undefined}、不报错、也没有日志 —— 见 {@link #corsFilterBean()} 的注释。
     * 当前设置 {@code X-Export-*} 的地方有<b>四处</b>：{@code UserController#exportUserList}
     * 与 {@code QlzgExtColumnExporter#write}（启凌智估四个台账的导出）三个头全设，
     * {@code FormDesignRuntimeServiceImpl}（低代码表单的导出）只设前两个 ——
     * 它按表单查，本来就不知道总数是多少；
     * {@code QlzgCalcSheetExporter#write}（启凌智估的计算成果表）只设
     * {@code X-Export-File-Id} 一个 —— 它是单条记录的三个 sheet，结构上不可能被截断，
     * 它要告诉前端的是「这一份导出件在 {@code infra_file} 里的记录是哪一行」，
     * 好让 D1② 那句「与平台记录一致」有个可查的入口。
     *
     * <p>{@code Content-Disposition} 也在里面，但它<b>现在收不到值</b>：{@code ExcelUtils.write}
     * 是<b>先写流、后设头</b>的，流一写完响应就提交了，那个头再设也发不出去 ——
     * 实测 4815 字节的小文件同样如此（响应里 {@code Content-Disposition} 为空），
     * 不是「大文件才这样」。低代码那边的导出会去读它拿服务端文件名，读到的一律是空，
     * 所以前端一律自己拼文件名（见 Web 端 {@code src/utils/exportExcel.ts}）。
     * 留在这里是为了：哪天把 {@code ExcelUtils.write} 的顺序改对，前端立刻就能收到，
     * 而不是继续静默拿到 {@code undefined}。
     * ⚠️ 而 {@code QlzgCalcSheetExporter} 与 {@code ImportTemplateWriter} 两个
     * <b>确实</b>收得到 —— 它们都是先把字节全建好、设完头、最后一次性写出。
     * 同一个头名在两处一处有值一处没有，差别就在写的顺序上，不在名单上。
     *
     * <p>{@code X-Ext-Field-Ignored} 与上面几个不是一个来源：它由
     * {@code QlzgExtFieldValidator#normalize}（启凌智估扩展字段的归一化）设，
     * 内容是<b>本次提交里被丢弃的那些字段的中文标签</b>（URL 编码、逗号分隔）。
     * 场景是「机构停用了某个字段，而用户的浏览器还开着停用前的表单页」——
     * 那份值不能存，但<b>也不能一声不响地丢掉</b>：保存返回成功、界面上什么提示都没有，
     * 用户以为自己存上了。V5 §11.20.7 ① 要求的是「丢弃 + 回传 droppedKeys 让前端提示」，
     * 而 7 个调用点分布在 4 个宿主的 create / update 里，改响应体要动 8 个 VO，
     * 所以走响应头：前端一处 axios 拦截器就能覆盖全部宿主。
     *
     * <p>⚠️ 包级可见（不是 {@code private}）是为了让同包的
     * {@code ExposedHeadersGuardTest} 直接引用它：那条守卫要断言「全仓
     * {@code setHeader("X-…")} 设过的每一个非安全头都在这份名单里」，
     * 用反射按名字取字段的话，改名之后守卫会<b>静默地</b>查一份不存在的名单。
     */
    static final List<String> EXPOSED_HEADERS = List.of(
            "X-Export-Truncated", "X-Export-Max-Rows", "X-Export-Total", "X-Export-File-Id",
            "Content-Disposition", "Accept-Ranges", "X-Ext-Field-Ignored");

    /**
     * 应用名
     */
    @Value("${spring.application.name}")
    private String applicationName;

    @Bean
    public WebMvcRegistrations webMvcRegistrations(WebProperties webProperties) {
        return new WebMvcRegistrations() {

            @Override
            public RequestMappingHandlerMapping getRequestMappingHandlerMapping() {
                RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping();
                // 实例化时就带上前缀
                mapping.setPathPrefixes(buildPathPrefixes(webProperties));
                return mapping;
            }

            /**
             * 构建 prefix → 匹配条件的映射
             */
            private Map<String, Predicate<Class<?>>> buildPathPrefixes(WebProperties webProperties) {
                AntPathMatcher antPathMatcher = new AntPathMatcher(".");
                Map<String, Predicate<Class<?>>> pathPrefixes = Maps.newLinkedHashMapWithExpectedSize(2);
                putPathPrefix(pathPrefixes, webProperties.getAdminApi(), antPathMatcher);
                putPathPrefix(pathPrefixes, webProperties.getAppApi(), antPathMatcher);
                return pathPrefixes;
            }

            /**
             * 设置 API 前缀，仅仅匹配 controller 包下的
             */
            private void putPathPrefix(Map<String, Predicate<Class<?>>> pathPrefixes, WebProperties.Api api, AntPathMatcher matcher) {
                if (api == null || StrUtil.isEmpty(api.getPrefix())) {
                    return;
                }
                pathPrefixes.put(api.getPrefix(), // api 前缀
                        clazz -> clazz.isAnnotationPresent(RestController.class)
                                && matcher.match(api.getController(), clazz.getPackage().getName()));
            }

        };
    }

    @Bean
    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    public GlobalExceptionHandler globalExceptionHandler(ApiErrorLogCommonApi apiErrorLogApi) {
        return new GlobalExceptionHandler(applicationName, apiErrorLogApi);
    }

    @Bean
    public GlobalResponseBodyHandler globalResponseBodyHandler() {
        return new GlobalResponseBodyHandler();
    }

    @Bean
    @SuppressWarnings("InstantiationOfUtilityClass")
    public WebFrameworkUtils webFrameworkUtils(WebProperties webProperties) {
        // 由于 WebFrameworkUtils 需要使用到 webProperties 属性，所以注册为一个 Bean
        return new WebFrameworkUtils(webProperties);
    }

    // ========== Filter 相关 ==========

    /**
     * 创建 CorsFilter Bean，解决跨域问题
     *
     * <h3>🔴 {@code exposedHeaders} 不是可选项：不写的话前端【读不到】自定义响应头</h3>
     * CORS 只把 6 个「安全」响应头（{@code Cache-Control} / {@code Content-Language} /
     * {@code Content-Type} / {@code Expires} / {@code Last-Modified} / {@code Pragma}）交给 JS，
     * 其余一律隐藏 —— <b>请求本身完全成功，也不报任何错</b>，前端拿到的就是 {@code undefined}。
     *
     * <p>本仓三处导出（{@code UserController}、{@code FormDesignRuntimeServiceImpl}、
     * {@code QlzgExtColumnExporter}）都靠 {@code X-Export-Truncated} 这一族响应头
     * 告诉前端「这次被上限截断了」，
     * 而 Web 端与后端<b>不同源</b>（前端直连 {@code VITE_BASE_URL}，vite 的 proxy 整段是注释掉的），
     * 所以这几个头一个也读不到 —— 于是 {@code truncated} 恒为 {@code false}，
     * 「只导出了前 20000 条」那句警告<b>从来没有在浏览器里出现过</b>。
     * 用户拿到一个少了半截的台账，而界面上说的是「导出成功」。
     *
     * <p>🔴 <b>不能写成 {@code "*"}：</b>本 Filter 开了 {@code allowCredentials(true)}，
     * 而按 CORS 规范，带凭据时通配符<b>不生效</b>（会被当成字面量 {@code *} 这个名字的头）。
     * 必须逐个列出来。
     *
     * <p>⚠️ 这里用 {@code set} 而 {@code ApiEncryptResponseWrapper} 用 {@code addHeader}
     * 追加自己的 {@code X-Api-Encrypt}，两者不冲突：本 Filter 的 order 是
     * {@code Integer.MIN_VALUE}（最外层），它在链<b>之前</b>就把头设好了，
     * 加密那一层随后追加的是<b>第二行</b>同名头，浏览器按逗号合并，两个都生效。
     * 反过来（加密那层用 {@code set}）才会互相覆盖。
     */
    @Bean
    @Order(value = WebFilterOrderEnum.CORS_FILTER) // 特殊：修复因执行顺序影响到跨域配置不生效问题
    public FilterRegistrationBean<CorsFilter> corsFilterBean() {
        // 创建 CorsConfiguration 对象
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowCredentials(true);
        config.addAllowedOriginPattern("*"); // 设置访问源地址
        config.addAllowedHeader("*"); // 设置访问源请求头
        config.addAllowedMethod("*"); // 设置访问源请求方法
        config.setExposedHeaders(EXPOSED_HEADERS); // 见上：不写的话前端读不到导出的截断标记
        // 创建 UrlBasedCorsConfigurationSource 对象
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config); // 对接口配置跨域设置
        return createFilterBean(new CorsFilter(source), WebFilterOrderEnum.CORS_FILTER);
    }

    /**
     * 创建 RequestBodyCacheFilter Bean，可重复读取请求内容
     */
    @Bean
    public FilterRegistrationBean<CacheRequestBodyFilter> requestBodyCacheFilter() {
        return createFilterBean(new CacheRequestBodyFilter(), WebFilterOrderEnum.REQUEST_BODY_CACHE_FILTER);
    }

    /**
     * 创建 DemoFilter Bean，演示模式
     */
    @Bean
    @ConditionalOnProperty(value = "enlev.demo", havingValue = "true")
    public FilterRegistrationBean<DemoFilter> demoFilter() {
        return createFilterBean(new DemoFilter(), WebFilterOrderEnum.DEMO_FILTER);
    }

    public static <T extends Filter> FilterRegistrationBean<T> createFilterBean(T filter, Integer order) {
        FilterRegistrationBean<T> bean = new FilterRegistrationBean<>(filter);
        bean.setOrder(order);
        return bean;
    }

    /**
     * 创建 RestTemplate 实例
     *
     * @param restTemplateBuilder {@link RestTemplateAutoConfiguration#restTemplateBuilder}
     */
    @Bean
    @ConditionalOnMissingBean
    public RestTemplate restTemplate(RestTemplateBuilder restTemplateBuilder) {
        return restTemplateBuilder.build();
    }

}
