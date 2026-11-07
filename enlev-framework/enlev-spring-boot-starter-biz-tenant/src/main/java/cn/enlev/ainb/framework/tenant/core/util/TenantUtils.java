package cn.enlev.ainb.framework.tenant.core.util;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;

import java.util.Map;
import java.util.concurrent.Callable;

import static cn.enlev.ainb.framework.web.core.util.WebFrameworkUtils.HEADER_TENANT_ID;

/**
 * 多租户 Util
 *
 * @author 芋道源码
 */
public class TenantUtils {

    /**
     * 使用指定租户，执行对应的逻辑
     *
     * 注意，如果当前是忽略租户的情况下，会被强制设置成不忽略租户
     * 当然，执行完成后，还是会恢复回去
     *
     * @param tenantId 租户编号
     * @param runnable 逻辑
     */
    public static void execute(Long tenantId, Runnable runnable) {
        Long oldTenantId = TenantContextHolder.getTenantId();
        Boolean oldIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            // 执行逻辑
            runnable.run();
        } finally {
            TenantContextHolder.setTenantId(oldTenantId);
            TenantContextHolder.setIgnore(oldIgnore);
        }
    }

    /**
     * 使用指定租户，执行对应的逻辑
     *
     * 注意，如果当前是忽略租户的情况下，会被强制设置成不忽略租户
     * 当然，执行完成后，还是会恢复回去
     *
     * @param tenantId 租户编号
     * @param callable 逻辑
     * @return 结果
     */
    public static <V> V execute(Long tenantId, Callable<V> callable) {
        Long oldTenantId = TenantContextHolder.getTenantId();
        Boolean oldIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            // 执行逻辑
            return callable.call();
        } catch (RuntimeException | Error e) {
            // 🔴 非受检异常原样抛出，绝不包装。
            //    这里以前是无条件的 `throw new RuntimeException(e)`，而 Callable#call 声明 throws Exception，
            //    于是「必须处理受检异常」被实现成了「把所有异常都套一层壳」，毁掉两件事：
            //      ① ServiceException 被包装后全局异常处理器认不出来，用户看到「系统异常」
            //         而不是「您没有执行该操作的权限：…」；
            //      ② 逐字带回错误原文的地方（模型连通性测试、AI 自修正）拿到的是一层无意义的外壳。
            //    更隐蔽的是它让<b>同一个方法</b>抛出的异常类型取决于「有没有租户上下文」：
            //    InvocableHandlerMethod#invoke 与 FlowableUtils#execute 在无租户那一支都是直接调用、
            //    不包装的，两支行为不一致，出问题时按其中一支的假设去 catch 必然落空。
            //    本仓曾有三处为此绕开本方法自己管上下文 —— 那种绕行是缺陷的证据，不是设计。
            //    （现在只剩两处自己管：agent 的 AgentExecutionContext 要连登录用户一起原子地换，
            //    ai 的 AiModelServiceImpl 要带回结构化结果；两者的注释都已换成新理由，
            //    🔴 别再按「怕被套壳」这个旧理由去读它们。）
            throw e;
        } catch (Exception e) {
            // 受检异常无处可去（本方法不声明 throws），只能包一层
            throw new RuntimeException(e);
        } finally {
            TenantContextHolder.setTenantId(oldTenantId);
            TenantContextHolder.setIgnore(oldIgnore);
        }
    }

    /**
     * 忽略租户，执行对应的逻辑
     *
     * @param runnable 逻辑
     */
    public static void executeIgnore(Runnable runnable) {
        Boolean oldIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setIgnore(true);
            // 执行逻辑
            runnable.run();
        } finally {
            TenantContextHolder.setIgnore(oldIgnore);
        }
    }

    /**
     * 忽略租户，执行对应的逻辑
     *
     * @param callable 逻辑
     * @return 结果
     */
    public static <V> V executeIgnore(Callable<V> callable) {
        Boolean oldIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setIgnore(true);
            // 执行逻辑
            return callable.call();
        } catch (RuntimeException | Error e) {
            // 🔴 与 execute(Long, Callable) 同理：非受检异常原样抛，别套壳
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            TenantContextHolder.setIgnore(oldIgnore);
        }
    }

    /**
     * 将多租户编号，添加到 header 中
     *
     * @param headers HTTP 请求 headers
     * @param tenantId 租户编号
     */
    public static void addTenantHeader(Map<String, String> headers, Long tenantId) {
        if (tenantId != null) {
            headers.put(HEADER_TENANT_ID, tenantId.toString());
        }
    }

}
