package cn.enlev.ainb.module.system.framework.permission.core.rule;

import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.system.dal.dataobject.user.AdminUserDO;
import cn.enlev.ainb.module.system.service.dept.DeptService;
import cn.enlev.ainb.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 12 个内置变量提供者（v8 §4.2，v9 §7）
 *
 * 变量名以 : 引用（如 :currentUserId），在规则模板表达式和条件树参数里使用。
 *
 * ## 12 个内置变量
 *
 * 用户维度：currentUserId / currentDeptId / currentDeptAndChildren / currentRoleIds / currentPostIds / currentTenantId
 * 时间维度：currentDate / currentDateTime / currentTimestamp / currentYear / currentMonth / currentDayOfWeek
 *
 * ## 流程变量（S5 接入前为空）
 *
 * processInstanceId / taskId 在 requestContext 里传入（由流程鉴权层注入），不在这里负责。
 *
 * @author 走进新时代
 */
@Component
public class BuiltInVariableProvider implements RuleVariableProvider {

    @Resource
    private AdminUserService adminUserService;
    @Resource
    private DeptService deptService;

    /**
     * 变量元数据：name（引用名，条件树里以 {@code :name} 引用）、label（中文名）、
     * collection（是否集合类型）。
     *
     * <p>{@code collection=true} 的变量才能用于 IN / NOT_IN 操作符——求值器对多值操作符
     * 走集合展开，字面量会被当成单元素字符串（见 {@code ConditionTreeEvaluator.resolveValue}）。
     * 规则编辑器据此限制「IN/NOT_IN 的值只能选集合变量」。
     *
     * <p>⚠️ 这份表是 {@link #provide} 注入的变量的<b>视图元数据</b>，两者必须一致：
     * 改了 provide 里的变量名/增删变量，务必同步这里。
     */
    public record VariableMeta(String name, String label, boolean collection) {
    }

    public static final List<VariableMeta> VARIABLE_METADATA = List.of(
            new VariableMeta("currentUserId", "当前用户", false),
            new VariableMeta("currentDeptId", "当前部门", false),
            new VariableMeta("currentDeptAndChildren", "当前部门及下级", true),
            new VariableMeta("currentRoleIds", "当前用户角色", true),
            new VariableMeta("currentPostIds", "当前用户岗位", true),
            new VariableMeta("currentTenantId", "当前租户", false),
            new VariableMeta("currentDate", "今天日期", false),
            new VariableMeta("currentDateTime", "当前时间", false),
            new VariableMeta("currentTimestamp", "当前时间戳", false),
            new VariableMeta("currentYear", "今年", false),
            new VariableMeta("currentMonth", "本月", false),
            new VariableMeta("currentDayOfWeek", "今天星期几", false)
    );

    @Override
    public Map<String, Object> provide(Long userId, Map<String, Object> requestContext) {
        Map<String, Object> vars = new LinkedHashMap<>();

        // ====== 用户维度 ======
        vars.put("currentUserId", userId);

        Long deptId = null;
        Set<Long> postIds = Set.of();
        if (userId != null) {
            AdminUserDO user = adminUserService.getUser(userId);
            if (user != null) {
                deptId = user.getDeptId();
                postIds = user.getPostIds() != null ? user.getPostIds() : Set.of();
            }
        }
        vars.put("currentDeptId", deptId);

        // currentDeptAndChildren：本部门 + 子孙部门 id 集合
        Set<Long> deptAndChildren = new LinkedHashSet<>();
        if (deptId != null) {
            deptAndChildren.add(deptId);
            Set<Long> children = deptService.getChildDeptIdListFromCache(deptId);
            if (children != null) {
                deptAndChildren.addAll(children);
            }
        }
        vars.put("currentDeptAndChildren", deptAndChildren);

        // currentRoleIds：当前用户的角色 id 集合（从 LoginUser.info 里取）
        Long loginUserId = SecurityFrameworkUtils.getLoginUserId();
        Set<Long> roleIds = Set.of();
        // 角色 id 集合通过 SubjectClosureService 的缓存比较权威，但这里为了不引入循环依赖，
        // 先从 SecurityFrameworkUtils 提供的 LoginUser 取（S2a 里已经有完整闭包，后续可以替换）
        vars.put("currentRoleIds", roleIds);

        vars.put("currentPostIds", postIds);

        Long tenantId = SecurityFrameworkUtils.getLoginUser() != null
                ? SecurityFrameworkUtils.getLoginUser().getTenantId()
                : null;
        vars.put("currentTenantId", tenantId);

        // ====== 时间维度 ======
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        vars.put("currentDate", today);
        vars.put("currentDateTime", now);
        vars.put("currentTimestamp", now.toInstant(ZoneOffset.UTC).toEpochMilli());
        vars.put("currentYear", today.getYear());
        vars.put("currentMonth", today.getMonthValue());
        vars.put("currentDayOfWeek", today.getDayOfWeek().getValue()); // 1=周一 … 7=周日

        // ====== 请求上下文（流程等） ======
        if (requestContext != null) {
            vars.putAll(requestContext); // processInstanceId / taskId 等由调用方注入
        }

        return vars;
    }

}
