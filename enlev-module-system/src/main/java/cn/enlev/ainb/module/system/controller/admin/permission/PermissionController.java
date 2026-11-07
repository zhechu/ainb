package cn.enlev.ainb.module.system.controller.admin.permission;

import cn.hutool.core.collection.CollUtil;
import cn.enlev.ainb.framework.common.pojo.CommonResult;
import cn.enlev.ainb.module.system.controller.admin.permission.vo.permission.PermissionAssignRoleDataScopeReqVO;
import cn.enlev.ainb.module.system.controller.admin.permission.vo.permission.PermissionAssignRoleMenuReqVO;
import cn.enlev.ainb.module.system.controller.admin.permission.vo.permission.PermissionAssignUserRoleReqVO;
import cn.enlev.ainb.module.system.service.permission.PermissionService;
import cn.enlev.ainb.module.system.service.tenant.TenantService;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import java.util.Set;

import static cn.enlev.ainb.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - 权限")
@RestController
@RequestMapping("/system/permission")
public class PermissionController {

    @Resource
    private PermissionService permissionService;
    @Resource
    private TenantService tenantService;

    @Operation(summary = "获得角色拥有的菜单编号")
    @Parameter(name = "roleId", description = "角色编号", required = true)
    @GetMapping("/list-role-menus")
    @PreAuthorize("@ss.hasPermission('system:permission:assign-role-menu')")
    public CommonResult<Set<Long>> getRoleMenuList(@RequestParam("roleId") Long roleId) {
        return success(permissionService.getRoleMenuListByRoleId(roleId));
    }

    @PostMapping("/assign-role-menu")
    @Operation(summary = "赋予角色菜单")
    @PreAuthorize("@ss.hasPermission('system:permission:assign-role-menu')")
    public CommonResult<Boolean> assignRoleMenu(@Validated @RequestBody PermissionAssignRoleMenuReqVO reqVO) {
        // 开启多租户的情况下，需要过滤掉未开通的菜单
        tenantService.handleTenantMenu(menuIds -> reqVO.getMenuIds().removeIf(menuId -> !CollUtil.contains(menuIds, menuId)));

        // 执行菜单的分配
        //
        // 🔴 已知缺陷（未修，别顺手补一句 assignRoleMenuGrants 就完事）：
        //    本方法只写 system_role_menu，而 grant-enabled=true 下参与鉴权的是 sys_grant，
        //    所以这个端点【保存成功但不生效】—— 移动端「角色详情 → 菜单权限」
        //    （pages-system/role/detail）走的就是它，勾完保存返回 200、
        //    重进页面勾选还在（读的也是旧表），角色登录后菜单一个都没有。
        //
        //    补上 assignRoleMenuGrants 会让它【生效】，但同时引入一个更坏的后果：
        //    那是全量对齐（多的删、少的补），而本端点的初始勾选来自【旧表】，
        //    看不见 Web 授权页（/system/grant/create）配出来的那些行 ——
        //    它们是 ALLOW + context_resource_id IS NULL，正好落在
        //    selectListPackageStyleByRole 的口径里，于是会被当成「超出目标集合」删掉。
        //    即「从移动端保存一次，把 Web 授权页配的权限抹了」，同样不报错。
        //
        //    要修就得读写两侧一起修：先让 list-role-menus 在 grant-enabled 下
        //    从 sys_grant 反推出这个角色真正持有的菜单（口径见 AuthController#getPermissionInfo
        //    那两处分叉注释），写侧才有资格做全量对齐。
        //    这是权限子系统的一次改造，不属于启凌智估 MVP，已单独记录待用户定夺。
        permissionService.assignRoleMenu(reqVO.getRoleId(), reqVO.getMenuIds());
        return success(true);
    }

    @PostMapping("/assign-role-data-scope")
    @Operation(summary = "赋予角色数据权限")
    @PreAuthorize("@ss.hasPermission('system:permission:assign-role-data-scope')")
    public CommonResult<Boolean> assignRoleDataScope(@Valid @RequestBody PermissionAssignRoleDataScopeReqVO reqVO) {
        permissionService.assignRoleDataScope(reqVO.getRoleId(), reqVO.getDataScope(), reqVO.getDataScopeDeptIds());
        return success(true);
    }

    @Operation(summary = "获得管理员拥有的角色编号列表")
    @Parameter(name = "userId", description = "用户编号", required = true)
    @GetMapping("/list-user-roles")
    @PreAuthorize("@ss.hasPermission('system:permission:assign-user-role')")
    public CommonResult<Set<Long>> listAdminRoles(@RequestParam("userId") Long userId) {
        return success(permissionService.getUserRoleIdListByUserId(userId));
    }

    @Operation(summary = "赋予用户角色")
    @PostMapping("/assign-user-role")
    @PreAuthorize("@ss.hasPermission('system:permission:assign-user-role')")
    public CommonResult<Boolean> assignUserRole(@Validated @RequestBody PermissionAssignUserRoleReqVO reqVO) {
        permissionService.assignUserRole(reqVO.getUserId(), reqVO.getRoleIds());
        return success(true);
    }

}
