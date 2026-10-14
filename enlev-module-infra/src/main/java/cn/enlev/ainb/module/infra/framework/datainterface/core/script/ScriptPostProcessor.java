package cn.enlev.ainb.module.infra.framework.datainterface.core.script;

import cn.hutool.core.util.StrUtil;
import com.google.common.annotations.VisibleForTesting;
import lombok.extern.slf4j.Slf4j;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.*;

/**
 * JS 后处理脚本执行器
 *
 * 让用户用一小段 JS 对接口返回结果做二次加工（改字段名、拼接、过滤）。
 *
 * ⚠️ 执行任意脚本是本功能最大的安全风险面，沙箱做了这些限制：
 * <table>
 *     <tr><td>禁访问 Java 类</td><td>{@code HostAccess.NONE} + {@code allowHostClassLookup} 全拒</td></tr>
 *     <tr><td>禁 IO / 线程 / 进程</td><td>{@code allowIO/allowCreateThread/allowNativeAccess} 全 false</td></tr>
 *     <tr><td>执行超时</td><td>独立线程执行 + {@code Context#close(true)} 强制中断（实测毫秒级生效）</td></tr>
 *     <tr><td>脚本长度上限</td><td>保存与执行时都校验</td></tr>
 * </table>
 *
 * 结果转换为纯 Java 集合后再返回，避免 Value 对象逃逸到 Context 之外
 * （Context 关闭后 Value 不可用，逃逸会导致偶发的 IllegalStateException）。
 *
 * @author 走进新时代
 */
@Component
@Slf4j
public class ScriptPostProcessor {

    /**
     * 脚本执行超时（毫秒）
     *
     * 超时后强制中断。数据加工应当是毫秒级的，2 秒足够宽松；
     * 给死循环留的时间越短越好 —— 超时期间这条线程被完全占住，
     * 并发几个死循环脚本就能把线程池拖垮。
     *
     * ⚠️ 改这个值时记得一起改上面这段说明与 {@code ScriptPostProcessorTest#testSandbox_timeout}。
     * 它曾经被从 2 秒悄悄改成 10 秒，注释与测试都没跟着动，于是
     * 「注释说 2 秒、实际 10 秒、测试红着」这个状态存在了很久没人发现。
     * 测试现在直接引用本常量，值与断言不会再各说各话。
     */
    @VisibleForTesting
    static final long TIMEOUT_MS = 2000L;

    /**
     * 脚本长度上限
     */
    public static final int MAX_SCRIPT_LENGTH = 10000;

    /**
     * 结果元素数量上限，防止脚本构造出巨大数组打爆内存
     */
    private static final int MAX_RESULT_SIZE = 100000;

    /**
     * 脚本执行线程池
     *
     * 用独立线程是为了能超时中断。守护线程，不阻塞应用退出。
     */
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "data-interface-script");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * 执行脚本
     *
     * @param script 用户脚本；为空则原样返回 data
     * @param data   接口执行结果
     * @return 加工后的结果
     */
    public Object process(String script, Object data) {
        if (StrUtil.isBlank(script)) {
            return data;
        }
        validateScript(script);

        Future<Object> future = executor.submit(() -> doProcess(script, data));
        try {
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            // 取消任务，doProcess 里的 finally 会关闭 Context 并中断脚本
            future.cancel(true);
            throw exception(DATA_INTERFACE_SCRIPT_TIMEOUT);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            log.warn("[process][脚本执行失败] data类型: {}", data == null ? "null" : data.getClass().getSimpleName(), cause);
            // 给出更友好的提示：告诉用户 data 实际是什么，避免盲猜
            String hint = buildErrorHint(data, cause);
            throw exception(DATA_INTERFACE_SCRIPT_EXECUTE_FAIL, hint);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw exception(DATA_INTERFACE_SCRIPT_EXECUTE_FAIL, "脚本执行被中断");
        }
    }

    /**
     * 校验脚本本身
     */
    public void validateScript(String script) {
        if (StrUtil.isBlank(script)) {
            return;
        }
        if (script.length() > MAX_SCRIPT_LENGTH) {
            throw exception(DATA_INTERFACE_SCRIPT_EXECUTE_FAIL,
                    "脚本过长，上限 " + MAX_SCRIPT_LENGTH + " 字符");
        }
    }

    /**
     * 在沙箱里执行
     */
    private Object doProcess(String script, Object data) {
        Context context = buildSandbox();
        try {
            // data 以 JSON 文本传入，避免把 Java 对象暴露给脚本 ——
            // 即便宿主访问被禁，少一层暴露少一分风险
            context.getBindings("js").putMember("__dataJson",
                    cn.enlev.ainb.framework.common.util.json.JsonUtils.toJsonString(data));
            // 包成函数体，让用户可以直接写 return
            String wrapped = "(function(){ var data = JSON.parse(__dataJson);\n"
                    + script + "\n})()";
            Value value = context.eval("js", wrapped);
            return convert(value, 0);
        } finally {
            // close(true) 会中断仍在执行的脚本，这是超时能生效的关键
            context.close(true);
        }
    }

    /**
     * 构建脚本执行失败时的错误提示
     *
     * 常见错误是 `data.map is not a function` —— 用户以为 data 是数组，
     * 实际上可能是分页对象 {total, list} 或写操作结果 {affectedRows}。
     * 告诉用户 data 实际的结构，比只抛原始错误有用得多。
     */
    private String buildErrorHint(Object data, Throwable cause) {
        String originalMsg = cause == null ? "未知错误" : cause.getMessage();

        // data.map / data.filter / data.xxx is not a function 这类错误
        if (originalMsg != null && originalMsg.contains("is not a function")) {
            String dataDesc = describeData(data);
            return originalMsg + "。data 实际是：" + dataDesc
                    + "。提示：开启分页时 data 是 {total, list}，需访问 data.list；"
                    + "写操作（INSERT/UPDATE/DELETE）返回 {affectedRows}，不适合用后处理脚本";
        }

        return originalMsg;
    }

    /**
     * 描述 data 的结构，方便用户排查
     */
    private String describeData(Object data) {
        if (data == null) {
            return "null";
        }
        if (data instanceof java.util.List) {
            return "数组，长度 " + ((java.util.List<?>) data).size();
        }
        if (data instanceof java.util.Map) {
            java.util.Map<?, ?> map = (java.util.Map<?, ?>) data;
            String keys = map.keySet().stream()
                    .map(String::valueOf)
                    .limit(5)
                    .collect(java.util.stream.Collectors.joining(", "));
            if (map.size() > 5) {
                keys += ", ...";
            }
            return "对象 {" + keys + "}";
        }
        return data.getClass().getSimpleName();
    }

    /**
     * 构建沙箱 Context
     */
    private Context buildSandbox() {
        return Context.newBuilder("js")
                // 宿主访问全禁：脚本拿不到任何 Java 对象与类
                .allowHostAccess(HostAccess.NONE)
                .allowHostClassLookup(className -> false)
                .allowHostClassLoading(false)
                // IO、线程、进程、原生调用全禁
                .allowIO(false)
                .allowCreateThread(false)
                .allowCreateProcess(false)
                .allowNativeAccess(false)
                .allowEnvironmentAccess(org.graalvm.polyglot.EnvironmentAccess.NONE)
                // 不允许加载其它语言
                .allowPolyglotAccess(org.graalvm.polyglot.PolyglotAccess.NONE)
                .build();
    }

    /**
     * 把脚本返回值转成纯 Java 对象
     *
     * 必须在 Context 关闭前完成转换 —— Value 对象依赖 Context 存活。
     * 限制递归深度，防止脚本构造自引用结构导致栈溢出。
     */
    private Object convert(Value value, int depth) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (depth > 20) {
            throw new IllegalStateException("脚本返回的数据嵌套过深");
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.isNumber()) {
            // 整数与小数分开，避免 1 变成 1.0
            if (value.fitsInLong()) {
                return value.asLong();
            }
            return value.asDouble();
        }
        if (value.hasArrayElements()) {
            long size = value.getArraySize();
            if (size > MAX_RESULT_SIZE) {
                throw new IllegalStateException("脚本返回的数据量过大：" + size);
            }
            List<Object> list = new ArrayList<>((int) size);
            for (long i = 0; i < size; i++) {
                list.add(convert(value.getArrayElement(i), depth + 1));
            }
            return list;
        }
        if (value.hasMembers()) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (String key : value.getMemberKeys()) {
                map.put(key, convert(value.getMember(key), depth + 1));
            }
            return map;
        }
        // 函数等无法映射的类型，用字符串兜底
        return value.toString();
    }

}
