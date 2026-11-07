package cn.enlev.ainb.framework.security.core.util;

import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.security.core.LoginUser;
import cn.enlev.ainb.framework.web.core.util.WebFrameworkUtils;
import org.springframework.lang.Nullable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.util.StringUtils;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;

/**
 * 安全服务工具类
 *
 * @author 芋道源码
 */
public class SecurityFrameworkUtils {

    /**
     * HEADER 认证头 value 的前缀
     */
    public static final String AUTHORIZATION_BEARER = "Bearer";

    private SecurityFrameworkUtils() {}

    /**
     * 从请求中，获得认证 Token
     *
     * @param request 请求
     * @param headerName 认证 Token 对应的 Header 名字
     * @param parameterName 认证 Token 对应的 Parameter 名字
     * @return 认证 Token
     */
    public static String obtainAuthorization(HttpServletRequest request,
                                             String headerName, String parameterName) {
        // 1. 获得 Token。优先级：Header > Parameter
        String token = request.getHeader(headerName);
        if (StrUtil.isEmpty(token)) {
            token = request.getParameter(parameterName);
        }
        if (!StringUtils.hasText(token)) {
            return null;
        }
        // 2. 去除 Token 中带的 Bearer
        int index = token.indexOf(AUTHORIZATION_BEARER + " ");
        return index >= 0 ? token.substring(index + 7).trim() : token;
    }

    /**
     * 获得当前认证信息
     *
     * @return 认证信息
     */
    public static Authentication getAuthentication() {
        SecurityContext context = SecurityContextHolder.getContext();
        if (context == null) {
            return null;
        }
        return context.getAuthentication();
    }

    /**
     * 获取当前用户
     *
     * @return 当前用户
     */
    @Nullable
    public static LoginUser getLoginUser() {
        Authentication authentication = getAuthentication();
        if (authentication == null) {
            return null;
        }
        return authentication.getPrincipal() instanceof LoginUser ? (LoginUser) authentication.getPrincipal() : null;
    }

    /**
     * 获得当前用户的编号，从上下文中
     *
     * @return 用户编号
     */
    @Nullable
    public static Long getLoginUserId() {
        LoginUser loginUser = getLoginUser();
        return loginUser != null ? loginUser.getId() : null;
    }

    /**
     * 获得当前用户的昵称，从上下文中
     *
     * @return 昵称
     */
    @Nullable
    public static String getLoginUserNickname() {
        LoginUser loginUser = getLoginUser();
        return loginUser != null ? MapUtil.getStr(loginUser.getInfo(), LoginUser.INFO_KEY_NICKNAME) : null;
    }

    /**
     * 获得当前用户的部门编号，从上下文中
     *
     * @return 部门编号
     */
    @Nullable
    public static Long getLoginUserDeptId() {
        LoginUser loginUser = getLoginUser();
        return loginUser != null ? MapUtil.getLong(loginUser.getInfo(), LoginUser.INFO_KEY_DEPT_ID) : null;
    }

    /**
     * 设置当前用户
     *
     * @param loginUser 登录用户
     * @param request 请求。🔴 <b>不能传 null</b>：本方法内部走
     *                {@code WebAuthenticationDetailsSource.buildDetails(request)}，
     *                而它会读 {@code request.getRemoteAddr()} —— 传 null 直接 NPE。
     *                没有请求的场景（线程池、MQ 消费、定时任务）请用
     *                {@link #setLoginUser(LoginUser)} 那个重载
     */
    public static void setLoginUser(LoginUser loginUser, HttpServletRequest request) {
        // 创建 Authentication，并设置到上下文
        Authentication authentication = buildAuthentication(loginUser, request);
        SecurityContextHolder.getContext().setAuthentication(authentication);

        // 额外设置到 request 中，用于 ApiAccessLogFilter 可以获取到用户编号；
        // 原因是，Spring Security 的 Filter 在 ApiAccessLogFilter 后面，在它记录访问日志时，线上上下文已经没有用户编号等信息
        if (request != null) {
            WebFrameworkUtils.setLoginUserId(request, loginUser.getId());
            WebFrameworkUtils.setLoginUserType(request, loginUser.getUserType());
        }
    }

    /**
     * 设置当前用户，<b>不依赖 HttpServletRequest</b>
     *
     * <h3>🔴 为什么必须有这个重载</h3>
     * 上面那个重载隐含假设「设置身份这件事总发生在一次 HTTP 请求里」，
     * 而线程池的工人线程、MQ 消费线程、定时任务线程上都<b>没有</b>请求。
     * 那些场景下常见的写法是 {@code setLoginUser(user, null)} —— 它<b>不报编译错</b>，
     * 而是在运行期 NPE，且 NPE 发生在<b>异步线程里</b>：
     * 200 已经返回给用户了，异常只变成一条没人看的日志，
     * 用户看到的是一个永远停在「执行中」的任务。
     *
     * <p>省掉的 {@code details} 里只有远端 IP 与 sessionId，异步执行本来也没有这两样。
     * {@link #getLoginUser()} / {@link #getLoginUserId()} 只读 principal，不受影响。
     *
     * <h3>🔴 {@code loginUser} 为 null 时清空上下文，而不是塞一个 principal 为 null 的身份</h3>
     * 「没有身份」的正确表示是 {@code SecurityContextHolder.clearContext()}。
     * 塞一个 principal 为 null 的 {@code Authentication} 的话，
     * {@link #getAuthentication()} 会返回<b>非 null</b>，
     * 于是任何按「有没有 Authentication」判「登没登录」的代码都会得出相反的答案 ——
     * 而这类判断散落在数据权限与 {@code @PreAuthorize} 的求值链上，不是一处。
     *
     * <p>⚠️ 顺带的好处：调用方的 {@code finally} 里可以无脑写
     * {@code setLoginUser(previousUser)}，不必自己分「有就塞回去、没有就 clear」两支 ——
     * 而那两支正是最容易漏掉的一支。
     *
     * @param loginUser 登录用户；{@code null} 表示清空当前线程的身份
     */
    public static void setLoginUser(LoginUser loginUser) {
        if (loginUser == null) {
            SecurityContextHolder.clearContext();
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, Collections.emptyList()));
    }

    private static Authentication buildAuthentication(LoginUser loginUser, HttpServletRequest request) {
        // 创建 UsernamePasswordAuthenticationToken 对象
        UsernamePasswordAuthenticationToken authenticationToken = new UsernamePasswordAuthenticationToken(
                loginUser, null, Collections.emptyList());
        authenticationToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        return authenticationToken;
    }

    /**
     * 是否条件跳过权限校验，包括数据权限、功能权限
     *
     * @return 是否跳过
     */
    public static boolean skipPermissionCheck() {
        LoginUser loginUser = getLoginUser();
        if (loginUser == null) {
            return false;
        }
        if (loginUser.getVisitTenantId() == null) {
            return false;
        }
        // 重点：跨租户访问时，无法进行权限校验
        return ObjUtil.notEqual(loginUser.getVisitTenantId(), loginUser.getTenantId());
    }

}
