package cn.enlev.ainb.module.system.service.permission;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.enlev.ainb.framework.common.enums.CommonStatusEnum;
import cn.enlev.ainb.framework.common.util.object.BeanUtils;
import cn.enlev.ainb.module.system.api.permission.MenuVisibilityChecker;
import cn.enlev.ainb.module.system.controller.admin.permission.vo.menu.MenuListReqVO;
import cn.enlev.ainb.module.system.controller.admin.permission.vo.menu.MenuSaveVO;
import cn.enlev.ainb.module.system.dal.dataobject.permission.MenuDO;
import cn.enlev.ainb.module.system.dal.mysql.permission.MenuMapper;
import cn.enlev.ainb.module.system.dal.redis.RedisKeyConstants;
import cn.enlev.ainb.module.system.enums.permission.MenuTypeEnum;
import cn.enlev.ainb.module.system.service.tenant.TenantService;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.Lists;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.framework.common.util.collection.CollectionUtils.convertList;
import static cn.enlev.ainb.framework.common.util.collection.CollectionUtils.convertMap;
import static cn.enlev.ainb.module.system.dal.dataobject.permission.MenuDO.ID_ROOT;
import static cn.enlev.ainb.module.system.enums.ErrorCodeConstants.*;

/**
 * 菜单 Service 实现
 *
 * @author 芋道源码
 */
@Service
@Slf4j
public class MenuServiceImpl implements MenuService {

    @Resource
    private MenuMapper menuMapper;
    @Resource
    private cn.enlev.ainb.module.system.dal.mysql.permission.ResourceMapper resourceMapper;
    @Resource
    private PermissionService permissionService;
    @Resource
    @Lazy // 延迟，避免循环依赖报错
    private TenantService tenantService;
    /**
     * 菜单增删改后实时同步资源表，避免「配了权限点要重启才能授权」
     *
     * 不会成环：ResourceServiceImpl 注入的是 MenuMapper 而不是 MenuService
     */
    @Resource
    private ResourceService resourceService;
    /**
     * 按部署形态藏菜单的扩展点（{@code MenuVisibilityChecker}），下游业务模块提供实现
     *
     * <p>🔴 用 {@code ObjectProvider} 而不是 {@code List<MenuVisibilityChecker>}：
     * 一个实现都没有是<b>正常</b>状态（只装了 system / infra 的部署），
     * 而集合注入在零候选时会让本类压根创建不出来 —— 于是「这个部署没装 qlzg」
     * 会变成「整个系统起不来」
     */
    @Resource
    private ObjectProvider<MenuVisibilityChecker> menuVisibilityCheckerProvider;

    @Override
    @CacheEvict(value = RedisKeyConstants.PERMISSION_MENU_ID_LIST, key = "#createReqVO.permission",
            condition = "#createReqVO.permission != null")
    public Long createMenu(MenuSaveVO createReqVO) {
        // 校验父菜单存在
        validateParentMenu(createReqVO.getParentId(), null);
        // 校验菜单（自己）
        validateMenuName(createReqVO.getParentId(), createReqVO.getName(), null);
        validateMenuComponentName(createReqVO.getComponentName(), null);

        // 插入数据库
        MenuDO menu = BeanUtils.toBean(createReqVO, MenuDO.class);
        initMenuProperty(menu);
        menuMapper.insert(menu);
        // ⚠️ 实时同步资源表，不能等重启。
        //    权限点是运行期由管理员配出来的，配一个要重启一次系统等于这个能力不可用
        resourceService.syncFromMenu(menu.getId());
        // 返回
        return menu.getId();
    }

    @Override
    @CacheEvict(value = RedisKeyConstants.PERMISSION_MENU_ID_LIST,
            allEntries = true) // allEntries 清空所有缓存，因为 permission 如果变更，涉及到新老两个 permission。直接清理，简单有效
    public void updateMenu(MenuSaveVO updateReqVO) {
        // 校验更新的菜单是否存在
        if (menuMapper.selectById(updateReqVO.getId()) == null) {
            throw exception(MENU_NOT_EXISTS);
        }
        // 校验父菜单存在
        validateParentMenu(updateReqVO.getParentId(), updateReqVO.getId());
        // 校验菜单（自己）
        validateMenuName(updateReqVO.getParentId(), updateReqVO.getName(), updateReqVO.getId());
        validateMenuComponentName(updateReqVO.getComponentName(), updateReqVO.getId());

        // 更新到数据库
        MenuDO updateObj = BeanUtils.toBean(updateReqVO, MenuDO.class);
        initMenuProperty(updateObj);
        menuMapper.updateById(updateObj);
        // 同步资源表：权限标识改了要重算物化路径并级联后代，清空了要删掉资源行
        resourceService.syncFromMenu(updateObj.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = RedisKeyConstants.PERMISSION_MENU_ID_LIST,
            allEntries = true) // allEntries 清空所有缓存，因为此时不知道 id 对应的 permission 是多少。直接清理，简单有效
    public void deleteMenu(Long id) {
        // 校验是否还有子菜单
        if (menuMapper.selectCountByParentId(id) > 0) {
            throw exception(MENU_EXISTS_CHILDREN);
        }
        // 校验删除的菜单是否存在
        if (menuMapper.selectById(id) == null) {
            throw exception(MENU_NOT_EXISTS);
        }
        // 标记删除
        menuMapper.deleteById(id);
        // 删除授予给角色的权限
        permissionService.processMenuDeleted(id);
        // 同步资源表，否则资源树里会留一个点不开的幽灵节点
        resourceService.syncFromMenu(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = RedisKeyConstants.PERMISSION_MENU_ID_LIST,
            allEntries = true) // allEntries 清空所有缓存，因为 Spring Cache 不支持按照 ids 批量删除
    public void deleteMenuList(List<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return;
        }
        // 校验是否还有子菜单
        // 🔴 判据必须排除「同批一起被选中」的子菜单：批量删一整棵子树时，父与子会同时被勾上，
        //    若照单删的口径判「有子菜单就拒」，这个最常见的批量场景反而永远删不掉（只能自底向上分几轮删）。
        //    真正要防的是留下 parentId 指向已删菜单的孤儿子节点，故只拦「不在本次选中集合里」的子菜单。
        Set<Long> idSet = new HashSet<>(ids);
        for (MenuDO child : menuMapper.selectListByParentIds(idSet)) {
            if (!idSet.contains(child.getId())) {
                throw exception(MENU_EXISTS_CHILDREN);
            }
        }

        // 标记删除
        menuMapper.deleteByIds(ids);
        // 删除授予给角色的权限
        ids.forEach(id -> permissionService.processMenuDeleted(id));
        // 同步资源表。批量删也要逐个同步，漏了就会留下点不开的幽灵节点
        ids.forEach(id -> resourceService.syncFromMenu(id));
    }

    @Override
    public List<MenuDO> getMenuList() {
        return menuMapper.selectList();
    }

    @Override
    public List<MenuDO> getMenuListByTenant(MenuListReqVO reqVO) {
        // 查询所有菜单，并过滤掉关闭的节点
        List<MenuDO> menus = getMenuList(reqVO);
        // 开启多租户的情况下，需要过滤掉未开通的菜单
        tenantService.handleTenantMenu(menuIds -> menus.removeIf(menu -> !CollUtil.contains(menuIds, menu.getId())));
        return menus;
    }

    @Override
    public List<MenuDO> filterDisableMenus(List<MenuDO> menuList) {
        if (CollUtil.isEmpty(menuList)){
            return Collections.emptyList();
        }
        Map<Long, MenuDO> menuMap = convertMap(menuList, MenuDO::getId);

        // 遍历 menu 菜单，查找不是禁用的菜单，添加到 enabledMenus 结果
        List<MenuDO> enabledMenus = new ArrayList<>();
        Set<Long> disabledMenuCache = new HashSet<>(); // 存下递归搜索过被禁用的菜单，防止重复的搜索
        for (MenuDO menu : menuList) {
            if (isMenuDisabled(menu, menuMap, disabledMenuCache)) {
                continue;
            }
            enabledMenus.add(menu);
        }
        return enabledMenus;
    }

    private boolean isMenuDisabled(MenuDO node, Map<Long, MenuDO> menuMap, Set<Long> disabledMenuCache) {
        // 如果已经判定是禁用的节点，直接结束
        if (disabledMenuCache.contains(node.getId())) {
            return true;
        }

        // 1. 先判断自身是否禁用
        if (CommonStatusEnum.isDisable(node.getStatus())) {
            disabledMenuCache.add(node.getId());
            return true;
        }

        // 2. 遍历到 parentId 为根节点，则无需判断
        Long parentId = node.getParentId();
        if (ObjUtil.equal(parentId, ID_ROOT)) {
            return false;
        }

        // 3. 继续遍历 parent 节点
        MenuDO parent = menuMap.get(parentId);
        if (parent == null || isMenuDisabled(parent, menuMap, disabledMenuCache)) {
            disabledMenuCache.add(node.getId());
            return true;
        }
        return false;
    }

    @Override
    public List<MenuDO> filterHiddenMenus(List<MenuDO> menuList) {
        if (CollUtil.isEmpty(menuList)) {
            return Collections.emptyList();
        }
        List<MenuVisibilityChecker> checkers = menuVisibilityCheckerProvider.orderedStream().toList();
        // 🔴 一个实现都没有 = 「这个部署没装任何带模块开关的业务模块」，是正常状态，原样返回。
        //    此时不做第 3 步的剪枝：一个空的「启凌智估」目录在标准部署下是有意义的（管理员还没建子菜单）
        if (checkers.isEmpty()) {
            return menuList;
        }

        // 1. 找出「自己就该藏」的节点
        Set<Long> hiddenIds = new HashSet<>();
        for (MenuDO menu : menuList) {
            for (MenuVisibilityChecker checker : checkers) {
                if (checker.hidden(menu.getPermission(), menu.getComponent())) {
                    hiddenIds.add(menu.getId());
                    break;
                }
            }
        }
        if (hiddenIds.isEmpty()) {
            return menuList;
        }

        // 2. 连子孙一起剔掉。🔴 必须连子孙：页面菜单（测算）被藏了而它下面的按钮
        //    （qlzg:calculation:create）还在的话，前端会照那条按钮注册一个空路由
        Set<Long> removeIds = collectSelfAndDescendants(menuList, hiddenIds);

        // 3. 剪掉「原本有子、现在一个子都不剩」的目录
        Set<Long> hadChildren = new HashSet<>();
        for (MenuDO menu : menuList) {
            if (menu.getParentId() != null) {
                hadChildren.add(menu.getParentId());
            }
        }
        List<MenuDO> visible = new ArrayList<>(menuList.size());
        for (MenuDO menu : menuList) {
            if (!removeIds.contains(menu.getId())) {
                visible.add(menu);
            }
        }
        return pruneEmptyDirs(visible, hadChildren);
    }

    @Override
    public Set<String> filterHiddenPermissions(Set<String> permissions) {
        if (CollUtil.isEmpty(permissions)) {
            return permissions;
        }
        List<MenuVisibilityChecker> checkers = menuVisibilityCheckerProvider.orderedStream().toList();
        // 🔴 与 filterHiddenMenus 同一个早退：一个实现都没有 = 这个部署没装任何带模块开关的
        //    业务模块，原样返回。⚠️ 返回**入参本身**而不是拷一份：那个集合是
        //    GrantDecisionService 从缓存里拿出来的，多拷一次没有收益
        if (checkers.isEmpty()) {
            return permissions;
        }
        // 🔴 LinkedHashSet：权限串的顺序在前端无意义，但保留它能让「过滤前后差在哪」
        //    这种排查（对比两次 getPermissionInfo 的响应体）按行 diff 出来，
        //    而 HashSet 的顺序会随 JVM 与集合大小漂动
        Set<String> visible = new LinkedHashSet<>(permissions.size());
        for (String permission : permissions) {
            boolean hidden = false;
            for (MenuVisibilityChecker checker : checkers) {
                // 🔴 component 传 null：权限串这一侧压根没有组件路径可给，
                //    而 SPI 的契约明写两个入参都可空（目录与按钮菜单就是只有权限串没有组件）
                if (checker.hidden(permission, null)) {
                    hidden = true;
                    break;
                }
            }
            if (!hidden) {
                visible.add(permission);
            }
        }
        return visible;
    }

    /**
     * 从 {@code seeds} 出发，沿 parent 链向下把子孙全收进来
     *
     * <p>🔴 用「父 → 子」的邻接表逐层扩散，不用 {@link #isMenuDisabled} 那种
     * 「每个节点自己往上走一遍」的写法：向上走只能回答「我的祖先被藏了吗」，
     * 而这里要的是「我被藏了，我的子孙也得跟着走」，方向是反的
     */
    private Set<Long> collectSelfAndDescendants(List<MenuDO> menuList, Set<Long> seeds) {
        Map<Long, List<MenuDO>> childrenMap = new HashMap<>();
        for (MenuDO menu : menuList) {
            if (menu.getParentId() != null) {
                childrenMap.computeIfAbsent(menu.getParentId(), key -> new ArrayList<>()).add(menu);
            }
        }
        Set<Long> result = new HashSet<>(seeds);
        Deque<Long> pending = new ArrayDeque<>(seeds);
        while (!pending.isEmpty()) {
            List<MenuDO> children = childrenMap.get(pending.poll());
            if (children == null) {
                continue;
            }
            for (MenuDO child : children) {
                if (result.add(child.getId())) {
                    pending.add(child.getId());
                }
            }
        }
        return result;
    }

    /**
     * 反复剪掉「原本有子、现在没子」的目录，直到没有新的可剪为止
     *
     * <p>🔴 要反复：剪掉一层之后，它的父目录可能也变空了
     * （目录 → 子目录 → 页面 → 按钮，页面被藏之后两层目录都空了）
     *
     * <p>🔴 判据里有 {@code hadChildren} 这一项，只剪<b>因为本次过滤才变空</b>的目录：
     * 一个本来就空的目录（管理员刚建、还没往里放东西）与本次过滤无关，剪掉它
     * 会让人在管理页面上看得见、在导航里看不见，而这两者不该不一致
     */
    private List<MenuDO> pruneEmptyDirs(List<MenuDO> visible, Set<Long> hadChildren) {
        List<MenuDO> current = visible;
        while (true) {
            Set<Long> stillHasChildren = new HashSet<>();
            for (MenuDO menu : current) {
                if (menu.getParentId() != null) {
                    stillHasChildren.add(menu.getParentId());
                }
            }
            List<MenuDO> next = new ArrayList<>(current.size());
            for (MenuDO menu : current) {
                boolean isEmptyDir = ObjUtil.equal(menu.getType(), MenuTypeEnum.DIR.getType())
                        && hadChildren.contains(menu.getId())
                        && !stillHasChildren.contains(menu.getId());
                if (!isEmptyDir) {
                    next.add(menu);
                }
            }
            if (next.size() == current.size()) {
                return next;
            }
            current = next;
        }
    }

    @Override
    public List<MenuDO> getMenuList(MenuListReqVO reqVO) {
        return menuMapper.selectList(reqVO);
    }    @Override
    @Cacheable(value = RedisKeyConstants.PERMISSION_MENU_ID_LIST, key = "#permission")
    public List<Long> getMenuIdListByPermissionFromCache(String permission) {
        // S1b：查询路径已从 system_menu 切到 sys_resource。
        // sys_resource 存的是真正的授权对象；system_menu 只保留导航字段。
        // 685 个 @ss.hasPermission 调用点无需任何改动 —— 它们只调这个方法，不碰底层表。
        List<cn.enlev.ainb.module.system.dal.dataobject.permission.ResourceDO> resources =
                resourceMapper.selectListByPermission(permission);
        // 返回 resource.id 而不是 menu.id：
        // PermissionServiceImpl 只用这批 id 去查「哪些角色被授予了这个菜单/资源」，
        // 而 sys_grant（S2a）会直接关联 resource_id。
        // 过渡期：sys_grant 还没建时，resource 的 menu_id 字段保存了对应的 system_menu.id，
        // PermissionServiceImpl.getMenuRoleIdListByMenuIdFromCache 那一层用的仍是 menu_id，
        // 所以这里返回 menu_id（迁移完成后换成 resource.id）。
        return convertList(resources,
                r -> r.getMenuId() != null ? r.getMenuId() : r.getId());
    }

    @Override
    public MenuDO getMenu(Long id) {
        return menuMapper.selectById(id);
    }

    @Override
    public List<MenuDO> getMenuList(Collection<Long> ids) {
        // 当 ids 为空时，返回一个空的实例对象
        if (CollUtil.isEmpty(ids)) {
            return Lists.newArrayList();
        }
        return menuMapper.selectByIds(ids);
    }

    /**
     * 校验父菜单是否合法
     * <p>
     * 1. 不能设置自己为父菜单
     * 2. 父菜单不存在
     * 3. 父菜单必须是 {@link MenuTypeEnum#MENU} 菜单类型
     *
     * @param parentId 父菜单编号
     * @param childId  当前菜单编号
     */
    @VisibleForTesting
    void validateParentMenu(Long parentId, Long childId) {
        if (parentId == null || ID_ROOT.equals(parentId)) {
            return;
        }
        // 不能设置自己为父菜单
        if (parentId.equals(childId)) {
            throw exception(MENU_PARENT_ERROR);
        }
        MenuDO menu = menuMapper.selectById(parentId);
        // 父菜单不存在
        if (menu == null) {
            throw exception(MENU_PARENT_NOT_EXISTS);
        }
        // 父菜单必须是目录或者菜单类型
        if (!MenuTypeEnum.DIR.getType().equals(menu.getType())
                && !MenuTypeEnum.MENU.getType().equals(menu.getType())) {
            throw exception(MENU_PARENT_NOT_DIR_OR_MENU);
        }
    }

    /**
     * 校验菜单是否合法
     * <p>
     * 1. 校验相同父菜单编号下，是否存在相同的菜单名
     *
     * @param name     菜单名字
     * @param parentId 父菜单编号
     * @param id       菜单编号
     */
    @VisibleForTesting
    void validateMenuName(Long parentId, String name, Long id) {
        MenuDO menu = menuMapper.selectByParentIdAndName(parentId, name);
        if (menu == null) {
            return;
        }
        // 如果 id 为空，说明不用比较是否为相同 id 的菜单
        if (id == null) {
            throw exception(MENU_NAME_DUPLICATE);
        }
        if (!menu.getId().equals(id)) {
            throw exception(MENU_NAME_DUPLICATE);
        }
    }

    /**
     * 校验菜单组件名是否合法
     *
     * @param componentName 组件名
     * @param id            菜单编号
     */
    @VisibleForTesting
    void validateMenuComponentName(String componentName, Long id) {
        if (StrUtil.isBlank(componentName)) {
            return;
        }
        MenuDO menu = menuMapper.selectByComponentName(componentName);
        if (menu == null) {
            return;
        }
        // 如果 id 为空，说明不用比较是否为相同 id 的菜单
        if (id == null) {
            throw exception(MENU_COMPONENT_NAME_DUPLICATE);
        }
        if (!menu.getId().equals(id)) {
            throw exception(MENU_COMPONENT_NAME_DUPLICATE);
        }
    }

    /**
     * 初始化菜单的通用属性。
     * <p>
     * 例如说，只有目录或者菜单类型的菜单，才设置 icon
     *
     * @param menu 菜单
     */
    private void initMenuProperty(MenuDO menu) {
        // 菜单为按钮类型时，无需 component、icon、path 属性，进行置空
        if (MenuTypeEnum.BUTTON.getType().equals(menu.getType())) {
            menu.setComponent("");
            menu.setComponentName("");
            menu.setIcon("");
            menu.setPath("");
        }
    }

}
