package cn.enlev.ainb.server.framework.env;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.ArrayList;
import java.util.List;

/**
 * 必填配置项的启动期校验（L0-1）
 *
 * <p>存在的原因是一个反直觉的事实：<b>{@code @ConfigurationProperties} 的绑定走 Spring 的
 * {@code Binder}，而 {@code Binder} 用的是宽松那一支占位符解析</b>
 * （{@code PropertyResolver#resolvePlaceholders}）—— 解析不出来时不抛异常，
 * 而是把 {@code ${MYSQL_PASSWORD}} <b>原样当值</b>塞进配置对象。
 *
 * <p>于是「忘了 export 口令」的表现不是「配置缺失」，而是：
 * <pre>
 * java.sql.SQLException: Access denied for user 'root'&#64;'localhost' (using password: YES)
 * </pre>
 * 一个把排查方向整个引到 MySQL 授权、账号名、防火墙上去的错误。
 * {@code using password: YES} 尤其误导 —— 它说的是「确实送了一个非空口令过去」，
 * 而送过去的正是那 18 个字面量字符。
 *
 * <p>对照：{@code Environment#getProperty} 走的是<b>严格</b>那一支
 * （{@code resolveRequiredPlaceholders}），解析不出来会抛
 * {@code Could not resolve placeholder}。所以这个校验器要做的只是
 * <b>在 Bean 创建之前，主动 getProperty 一次</b>，把宽松绑定藏起来的错误提前变成明确的错误。
 *
 * <p>🔴 刻意<b>不</b>按 profile 过滤：local / dev 的同一批占位符都带默认值
 * （形如 {@code ${MYSQL_PASSWORD:123456}}），本来就解析得出来，校验对它们是空操作。
 * 按 profile 过滤反而会漏掉「以后 local 也改成无默认值」的情况。
 *
 * @author 芋道源码
 */
public class RequiredConfigEnvironmentPostProcessor implements EnvironmentPostProcessor {

    /**
     * 需要校验的配置项：属性 key、对应的环境变量名（写进报错信息，方便照着 export）、用途说明。
     *
     * <p>master 与 slave 各列一条，是因为它们的口令<b>刻意共用</b>同一个 {@code MYSQL_PASSWORD}
     * （slave 是「模拟从库」），但属性 key 是两个 —— 只校验 master 会漏掉「有人单独改了 slave」。
     *
     * <p>🔴 这里<b>曾经</b>还有第三条 {@code spring.boot.admin.client.password} /
     * {@code ADMIN_SERVER_PASSWORD}，已删除。不是因为口令不重要，而是因为那整块配置是死的：
     * SBA 的两个 starter 都是 {@code <optional>true</optional>}，optional 依赖不传递，
     * 所以它们没进 fat jar，{@code AdminServerConfiguration} 的 {@code @ConditionalOnClass} 为假、
     * {@code @Order(1)} 的 SecurityFilterChain 从未注册。把一个「没有任何代码会去读」的属性
     * 列成启动必填，效果只是逼运维去配一个不存在的监控台的口令。
     * 完整判据见 {@code application-prod.yaml} 里 {@code spring.boot.admin} 原位置的注释。
     */
    private static final List<Required> REQUIRED = List.of(
            new Required("spring.datasource.dynamic.datasource.master.password",
                    "MYSQL_PASSWORD", "MySQL 主库口令"),
            new Required("spring.datasource.dynamic.datasource.slave.password",
                    "MYSQL_PASSWORD", "MySQL 从库口令（模拟从库，与主库共用同一组变量）"),
            new Required("spring.data.redis.password",
                    "REDIS_PASSWORD", "Redis 口令")
    );

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<Required> missing = new ArrayList<>();
        for (Required required : REQUIRED) {
            if (isUnresolved(environment, required.key())) {
                missing.add(required);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        throw new IllegalStateException(buildMessage(missing));
    }

    /**
     * 这个属性是否因为占位符没解析出来而不可用。
     *
     * <p>两条路都要堵：{@code getProperty} 走严格解析（抛异常），{@code Binder} 走宽松解析（留字面量）。
     * 只挡其中一条，另一条照样能把 {@code ${XXX}} 当值用。
     */
    private static boolean isUnresolved(ConfigurableEnvironment environment, String key) {
        String value;
        try {
            value = environment.getProperty(key);
        } catch (IllegalArgumentException ex) {
            return true;
        }
        return value != null && value.contains("${");
    }

    private static String buildMessage(List<Required> missing) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n🔴 必填配置缺失：以下环境变量没有设置，占位符没能被替换。\n\n");
        for (Required required : missing) {
            sb.append("    ").append(pad(required.envVar(), 24))
                    .append("-> ").append(required.key()).append('\n')
                    .append("    ").append(pad("", 24))
                    .append("   ").append(required.description()).append('\n');
        }
        sb.append("""

                怎么给：export MYSQL_PASSWORD=...（或 java -DMYSQL_PASSWORD=...、
                        systemd 的 Environment=、docker 的 -e）
                        完整清单见 script/shell/start.sh --print-env；
                        start.sh 在启动 java 之前就会把这件事拦下来。
                本机开发不想配口令：改用 --spring.profiles.active=local

                🔴 这些占位符【刻意不给默认值】：静默用一个错口令连库，比启动失败危险得多。
                ⚠️ 例外是 REDIS_PASSWORD —— 内网确实没设口令的 Redis，显式给 REDIS_PASSWORD=（空值）即可，
                   空值是「已设置」，能通过本校验。那是个有意识的决定，而不是「忘了配」。

                ⚠️ 别指望「不配自然会报 Could not resolve placeholder」：@ConfigurationProperties 走 Binder，
                   占位符解析是宽松的，未解析时把字面量 "${MYSQL_PASSWORD}" 当口令发给 MySQL，
                   报出来的是 Access denied for user 'root'@'localhost' (using password: YES)。
                """);
        return sb.toString();
    }

    private static String pad(String text, int width) {
        return text.length() >= width ? text + " " : text + " ".repeat(width - text.length());
    }

    private record Required(String key, String envVar, String description) {
    }

}
