package cn.enlev.ainb.module.system.api.permission;

import cn.enlev.ainb.framework.common.biz.system.permission.PermissionCommonApi;

import java.util.Collection;
import java.util.Set;

/**
 * 权限 API 接口
 *
 * @author 芋道源码
 */
public interface PermissionApi extends PermissionCommonApi {

    /**
     * 获得拥有多个角色的用户编号集合
     *
     * @param roleIds 角色编号集合
     * @return 用户编号集合
     */
    Set<Long> getUserRoleIdListByRoleIds(Collection<Long> roleIds);

    /**
     * 获得一个用户拥有的角色编号集合
     *
     * <p>与 {@link #getUserRoleIdListByRoleIds} 是<b>相反方向</b>的查询，
     * 两者不能互相替代：那个答「哪些人有这些角色」，这个答「这个人有哪些角色」。
     *
     * <p>🔴 走库、<b>不走缓存</b>（{@code PermissionService} 里另有一个
     * {@code ...FromCache} 的版本）。加它的是启凌智估的复核降级留痕：
     * {@code qlzg_review_waiver.waived_by_role} 要把操作人<b>当时</b>的角色
     * 逐字快照下来，而那一行是要保存 30 年、在监管检查时被念出来的。
     * 读缓存的版本在「刚改了授权、缓存还没过期」这个窗口里会快照到一个
     * 已经不成立的角色 —— 那种错误<b>查不出来</b>，因为库里那一行看着完全正常。
     * 一次配置变更只调一次，走库的开销在这里不是问题。
     *
     * @param userId 用户编号
     * @return 角色编号集合；该用户没有任何角色时返回<b>空集合</b>（不是 {@code null}）
     */
    Set<Long> getUserRoleIdListByUserId(Long userId);

}
