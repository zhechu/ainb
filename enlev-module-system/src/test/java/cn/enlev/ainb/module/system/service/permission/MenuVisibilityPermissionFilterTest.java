package cn.enlev.ainb.module.system.service.permission;

import cn.enlev.ainb.module.system.api.permission.MenuVisibilityChecker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

/**
 * 「按部署形态过滤<b>权限串集合</b>」的守卫 —— {@code MenuService#filterHiddenPermissions}
 *
 * <h3>🔴 这一条要挡的是「静默的死按钮」</h3>
 * 前端 {@code v-hasPermi} 读的是 {@code AuthController#getPermissionInfo} 返回的
 * {@code permissions}，而那个集合<b>不是</b>从菜单树推出来的（{@code grant-enabled} 打开时
 * 它来自 {@code sys_grant}）。所以在补上本方法之前，退化形态下会有这样一处现场：
 * 项目台账（属 {@code core}，{@code REPORT_ONLY} 下照样可见）那一行上的「复核档位」按钮
 * （{@code qlzg:review:config}，属 {@code review}）照常渲染、点了照常发请求，
 * 而 {@code QlzgReviewConfigController} 这个 Bean 在退化形态下<b>压根不存在</b>；
 * 前端那一侧又刻意用 {@code allSettled} + 「拿不到就 return」兜底 ——
 * 三者叠起来的产出是<b>点一下什么都不发生</b>，全程 200、无异常、无报错弹窗。
 * 用户不会把它读成「这个部署没装复核」，只会读成「这系统坏了」。
 *
 * <h3>⚠️ 这里用纯 Mockito，不用 {@code BaseDbUnitTest}</h3>
 * 本方法一次库都不查（{@code MenuVisibilityChecker} 的契约明写「判据是入参，实现类不许查库」，
 * 理由是一次登录要调几百次）。为它起一个 H2 上下文只是把测试变慢，
 * 顺带还把「它不碰库」这个性质藏起来了 —— 纯 Mockito 下只要有人往里加一次
 * {@code menuMapper} 调用就会 NPE，那正是想要的信号
 *
 * @author 走进新时代
 */
@ExtendWith(MockitoExtension.class)
public class MenuVisibilityPermissionFilterTest {

    @InjectMocks
    private MenuServiceImpl menuService;

    @Mock
    private ObjectProvider<MenuVisibilityChecker> menuVisibilityCheckerProvider;

    /**
     * 装一份与 {@code QlzgMenuVisibilityCustomizer} 同形状的 checker：按权限串<b>前缀</b>认归属
     *
     * <p>🔴 刻意不直接 new 那个类：它在 {@code qlzg} 模块里，而 {@code system} 不能反向依赖
     * （依赖方向是 {@code qlzg → system}）。这里复刻的只是「前缀匹配」这一个性质，
     * 那份映射本身的守卫在 {@code QlzgModulePropertiesTest} 里
     */
    private MenuVisibilityChecker hideByPrefix(String... prefixes) {
        return (permission, component) -> {
            if (permission == null) {
                return false;
            }
            for (String prefix : prefixes) {
                if (permission.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        };
    }

    private void givenCheckers(MenuVisibilityChecker... checkers) {
        // 🔴 lenient：最后那条「一个实现都没有」的用例压根不会走到 orderedStream()，
        //    STRICT_STUBS 会把没用上的桩直接判成失败
        lenient().when(menuVisibilityCheckerProvider.orderedStream()).thenReturn(Stream.of(checkers));
    }

    @Test
    @DisplayName("未装配模块的权限串被剔掉，其余原样留着，且顺序不变")
    void hidesPermissionsOfUninstalledModules() {
        givenCheckers(hideByPrefix("qlzg:review:"));
        Set<String> granted = new LinkedHashSet<>(List.of(
                "qlzg:project:query", "qlzg:project:update", "qlzg:review:config",
                "qlzg:report:query", "qlzg:review:rule"));

        Set<String> visible = menuService.filterHiddenPermissions(granted);

        assertEquals(new LinkedHashSet<>(List.of(
                        "qlzg:project:query", "qlzg:project:update", "qlzg:report:query")),
                visible, """
                        权限串集合没按形态过滤 ⟹ 前端 v-hasPermi 照样放行那个按钮，
                        而它点的端点在退化形态下压根不存在（Bean 没装配）。
                        产出是一个点了什么都不发生的死按钮：全程 200、无异常、无报错弹窗。
                        顺序也要保住 —— LinkedHashSet 是为了让「过滤前后差在哪」能按行 diff 出来""");
    }

    @Test
    @DisplayName("🔴 项目台账那个「复核档位」按钮的权限串必须在退化形态下消失（本方法的起因）")
    void theDeadButtonOnProjectLedgerIsGone() {
        givenCheckers(hideByPrefix("qlzg:review:", "qlzg:calculation:", "qlzg:calc-result:",
                "qlzg:case:", "qlzg:case-source:", "qlzg:param-snapshot:"));
        // 这一份集合抄自一个「什么都有」的角色在 REPORT_ONLY 部署下会拿到的东西
        Set<String> granted = new LinkedHashSet<>(List.of(
                "qlzg:project:query", "qlzg:project:create", "qlzg:project:update",
                "qlzg:client:query", "qlzg:subject:query", "qlzg:material:query",
                "qlzg:param:query", "qlzg:template:query", "qlzg:phrase:query",
                "qlzg:report:query", "qlzg:report:create",
                // ↓ 属 core 的页面都还在，属 review / calc / case 的一律不该出现
                "qlzg:review:config", "qlzg:review:query", "qlzg:calculation:create",
                "qlzg:calc-result:query", "qlzg:param-snapshot:confirm", "qlzg:case:query",
                "qlzg:case-source:create"));

        Set<String> visible = menuService.filterHiddenPermissions(granted);

        assertTrue(visible.contains("qlzg:param:query"),
                "参数库属 CORE，不该被藏 —— §2.6.2 说 calc 关掉后「结果当参数传进来」，"
                        + "藏掉它 REPORT_ONLY 就没有任何地方能录入测算结果了");
        assertTrue(visible.contains("qlzg:report:query"), "报告属 core/template，退化形态下照样可见");
        for (String dead : List.of("qlzg:review:config", "qlzg:review:query",
                "qlzg:calculation:create", "qlzg:calc-result:query",
                "qlzg:param-snapshot:confirm", "qlzg:case:query", "qlzg:case-source:create")) {
            assertFalse(visible.contains(dead),
                    dead + " 还在权限串集合里 ⟹ 前端会长出一个点了没反应的按钮");
        }
    }

    @Test
    @DisplayName("一个 checker 都没有时原样返回（只装了 system / infra 的部署）")
    void noCheckerMeansNoFiltering() {
        givenCheckers();
        Set<String> granted = new LinkedHashSet<>(List.of("qlzg:review:config", "system:user:query"));

        Set<String> visible = menuService.filterHiddenPermissions(granted);

        // 🔴 断言是「同一个对象」，不是「内容相等」：那个集合是 GrantDecisionService
        //    从缓存里拿出来的，没有 checker 时多拷一份没有收益
        assertSame(granted, visible, "没有 checker 时该原样返回入参");
    }

    @Test
    @DisplayName("空集合与 null 都不炸")
    void emptyAndNullAreReturnedAsIs() {
        givenCheckers(hideByPrefix("qlzg:review:"));

        assertSame(Collections.emptySet(), menuService.filterHiddenPermissions(Collections.emptySet()));
        assertSame(null, menuService.filterHiddenPermissions(null),
                "null 要原样返回：grant-enabled 关掉那一支压根不会调本方法，"
                        + "而真调了也不该 NPE —— 那会把整个 getPermissionInfo 打挂，"
                        + "表现是登录后前端一个按钮都长不出来");
    }

    @Test
    @DisplayName("多个 checker 是【或】的关系：任何一个说要藏就藏")
    void anyCheckerCanHide() {
        givenCheckers(hideByPrefix("qlzg:case:"), hideByPrefix("qlzg:review:"));

        Set<String> visible = menuService.filterHiddenPermissions(new LinkedHashSet<>(
                List.of("qlzg:project:query", "qlzg:case:query", "qlzg:review:config")));

        assertEquals(Set.of("qlzg:project:query"), visible);
    }

}
