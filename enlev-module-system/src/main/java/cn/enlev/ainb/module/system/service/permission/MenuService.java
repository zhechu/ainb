package cn.enlev.ainb.module.system.service.permission;

import cn.enlev.ainb.module.system.controller.admin.permission.vo.menu.MenuListReqVO;
import cn.enlev.ainb.module.system.controller.admin.permission.vo.menu.MenuSaveVO;
import cn.enlev.ainb.module.system.dal.dataobject.permission.MenuDO;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 菜单 Service 接口
 *
 * @author 芋道源码
 */
public interface MenuService {

    /**
     * 创建菜单
     *
     * @param createReqVO 菜单信息
     * @return 创建出来的菜单编号
     */
    Long createMenu(MenuSaveVO createReqVO);

    /**
     * 更新菜单
     *
     * @param updateReqVO 菜单信息
     */
    void updateMenu(MenuSaveVO updateReqVO);

    /**
     * 删除菜单
     *
     * @param id 菜单编号
     */
    void deleteMenu(Long id);

    /**
     * 批量删除菜单
     *
     * @param ids 菜单编号数组
     */
    void deleteMenuList(List<Long> ids);

    /**
     * 获得所有菜单列表
     *
     * @return 菜单列表
     */
    List<MenuDO> getMenuList();

    /**
     * 基于租户，筛选菜单列表
     * 注意，如果是系统租户，返回的还是全菜单
     *
     * @param reqVO 筛选条件请求 VO
     * @return 菜单列表
     */
    List<MenuDO> getMenuListByTenant(MenuListReqVO reqVO);

    /**
     * 过滤掉关闭的菜单及其子菜单
     *
     * @param list 菜单列表
     * @return 过滤后的菜单列表
     */
    List<MenuDO> filterDisableMenus(List<MenuDO> list);

    /**
     * 按<b>部署形态</b>过滤菜单：藏掉不该出现的项、它的子孙、以及因此变空的目录
     *
     * <p>判据来自 {@code MenuVisibilityChecker} 这个 SPI（system 定义、业务模块实现），
     * 一个实现都没有时原样返回 —— 那是「只装了 system / infra」的正常部署
     *
     * <p>🔴 消费点只有<b>一个</b>：{@code AuthController#getPermissionInfo}
     * （前端据此建路由，是 Web 端导航的唯一来源）。
     * {@code MenuController} 的 {@code /list} 与 {@code /list-all-simple}
     * （「Web菜单」管理页、「角色分配菜单」的选项）<b>刻意不调</b> ——
     * 管理员必须看得见全部菜单，否则「这一项是被形态藏了，还是被谁删了」
     * 在管理界面上分不出来，而那恰恰是私有化现场最难排查的一类问题。
     * {@code NavNodeController}（App 菜单树）不调的理由见 {@code MenuVisibilityChecker} 类注释
     *
     * <p>⚠️ 与 {@link #filterDisableMenus} 分成两个方法而不是合并：
     * 那一个回答「这个菜单<b>被关掉了</b>」（{@code status}，是数据，
     * 管理员在界面上就能改回来），这一个回答「这个功能<b>压根没装</b>」
     * （形态，是配置，改它要重启）。两件事的处置人、排查路径、可逆性都不同
     *
     * @param list 菜单列表
     * @return 过滤后的菜单列表
     */
    List<MenuDO> filterHiddenMenus(List<MenuDO> list);

    /**
     * 按<b>部署形态</b>过滤<b>权限标识集合</b>：藏掉属于未装配模块的那些串
     *
     * <h3>🔴 为什么菜单过滤了还不够</h3>
     * 前端 {@code v-hasPermi} 读的是本端点返回的 {@code permissions}（一个权限串集合），
     * 它<b>不是</b>从菜单树推出来的 —— {@code grant-enabled} 打开时它来自 {@code sys_grant}。
     * 于是只过滤菜单会留下一类很具体的死按钮：<b>挂在别的模块的页面上、
     * 而它自己属于一个未装配模块的按钮</b>。实测的一处是项目台账（属 {@code core}，
     * 退化形态下照样可见）那一行上的「复核档位」（{@code qlzg:review:config}，属 {@code review}）：
     * 按钮照常渲染、点了照常发请求，而 {@code QlzgReviewConfigController} 这个 Bean
     * 在退化形态下<b>压根不存在</b>，前端又刻意用 {@code allSettled} + 「拿不到就 return」
     * 兜底 —— 三者叠起来的产出是<b>点一下什么都不发生</b>，全程 200、无异常、无报错弹窗。
     * 用户不会把它读成「这个部署没装复核」，只会读成「这系统坏了」。
     *
     * <p>🔴 修在前端（给那个按钮加一个 {@code v-if="form !== 'REPORT_ONLY'"}）是<b>错的方向</b>：
     * §2.6.3 第 3 条明写「不需要前端也写一套 {@code if}」，而且形态名不是判据
     * （判据是「这个部署有没有装配那个模块」，客户完全可以要一个预设之外的组合）。
     * 权限串过滤与菜单过滤共用 {@code MenuVisibilityChecker} 这<b>同一个</b> SPI，
     * 所以「藏菜单」与「藏按钮」不可能给出相反的答案
     *
     * <p>⚠️ 它<b>不影响后端准入</b>：{@code @PreAuthorize("@ss.hasPermission(...)")} 走的是
     * {@code PermissionService}，与本方法无关。这里收的只是「界面上要不要长出这个按钮」，
     * 而真正的准入闸是条件装配 —— 模块没装，它的 Controller 就不存在
     *
     * <p>⚠️ 消费点与 {@link #filterHiddenMenus} 相同，只有
     * {@code AuthController#getPermissionInfo}，而且<b>只在 {@code grant-enabled} 那一支</b>：
     * 另一支的权限串是由菜单推出来的，菜单已经过滤过了，再滤一遍是白做
     *
     * @param permissions 权限标识集合，例如 {@code [qlzg:project:query, qlzg:review:config]}
     * @return 过滤后的集合；没有任何 {@code MenuVisibilityChecker} 实现时原样返回
     */
    Set<String> filterHiddenPermissions(Set<String> permissions);

    /**
     * 筛选菜单列表
     *
     * @param reqVO 筛选条件请求 VO
     * @return 菜单列表
     */
    List<MenuDO> getMenuList(MenuListReqVO reqVO);

    /**
     * 获得权限对应的菜单编号数组
     *
     * @param permission 权限标识
     * @return 数组
     */
    List<Long> getMenuIdListByPermissionFromCache(String permission);

    /**
     * 获得菜单
     *
     * @param id 菜单编号
     * @return 菜单
     */
    MenuDO getMenu(Long id);

    /**
     * 获得菜单数组
     *
     * @param ids 菜单编号数组
     * @return 菜单数组
     */
    List<MenuDO> getMenuList(Collection<Long> ids);

}
