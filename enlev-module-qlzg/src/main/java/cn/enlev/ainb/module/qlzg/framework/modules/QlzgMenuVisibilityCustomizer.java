package cn.enlev.ainb.module.qlzg.framework.modules;

import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.system.api.permission.MenuVisibilityChecker;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 按 {@code enlev.qlzg.modules} 藏掉启凌智估的菜单 —— §2.6.3 第 3 条的落地点
 *
 * <p>「关掉模块 → 菜单自动消失 → 路由 404」。这句话里<b>只有前半截是本类干的</b>：
 * 后半截（敲 URL 得到「请求地址不存在」）由条件装配自动成立 ——
 * 模块没装，它的 Controller 压根不在容器里，不需要任何额外代码。
 * 🔴 反过来，如果只做后半截不做前半截，用户会看到一堆点进去是 404 的入口；
 * 而本仓 404 的 HTTP 状态码<b>是 200</b>，所以他看到的是一个空白页，
 * 日志里一行异常都没有 —— 那是最难报障的一类现场
 *
 * <h3>🔴 判据是 Bean 存在性之外的<b>配置</b>，这里破例，而且是唯一一处</h3>
 * §2.6.3 第 2 条要求业务代码问「模块在不在」时问 {@code ObjectProvider} 能不能取到 Bean，
 * 不许读 {@code enlev.qlzg.modules} 这个字符串；可执行判据（测试 #31 ②）是
 * {@code modules.contains} 在 {@code service} 包下零命中。
 * 本类落在 {@code framework} 包下，且它就是 §2.6.3 第 3 条点名的那个「菜单过滤器」——
 * 菜单在 {@code system_menu} 里是一行<b>数据</b>，没有对应的 Bean 可以问，
 * 所以只能问配置。这也是 {@link QlzgModuleProperties} 类注释里列的三处运行期用法之一
 *
 * <h3>⚠️ 映射刻意按<b>前缀</b>匹配，不按完整值</h3>
 * 权限串是 {@code qlzg:case:query} / {@code qlzg:case:create} …… 一个页面四条；
 * 组件路径将来可能多出子页面（{@code qlzg/case/import/index}）。
 * 按完整值列的话，每加一个权限点或子页面都要回来改这里，
 * 而漏改的表现是「模块关掉了、那个按钮还在」—— 比多藏一个更难发现
 *
 * <h3>🔴 参数库（{@code qlzg/param/index}、{@code qlzg:param:*}）属 CORE，<b>不藏</b></h3>
 * 两条理由，任一条都够：
 * <ol>
 *   <li>{@code qlzg_param} 这张表归 {@link QlzgModuleEnum#CORE}（见 {@code TABLE_OWNER}），
 *       而它的 Service / Controller 也<b>没有</b>挂 {@link QlzgModuleGate}；
 *       藏了菜单等于把一个装着的、能用的功能从界面上抹掉；</li>
 *   <li>§2.6.2 对 {@code calc} 关掉的描述正是「测算由客户在自己系统里做，
 *       <b>结果当参数传进来</b>」—— 那个「传进来」的落点就是参数库。
 *       藏掉它，{@code REPORT_ONLY} 形态就没有任何地方能录入测算结果了</li>
 * </ol>
 *
 * @author 走进新时代
 */
@Component
public class QlzgMenuVisibilityCustomizer implements MenuVisibilityChecker {

    /**
     * 权限串前缀 → 模块。
     *
     * <p>🔴 {@code qlzg:case:} 与 {@code qlzg:case-source:} 是<b>两个</b>前缀，
     * 不能只写 {@code qlzg:case}：那样 {@code qlzg:case-source:create}
     * 会被当成案例台账的权限点。带上末尾那个冒号才是边界
     *
     * <p>🔴 这里<b>没有</b> {@code qlzg:param-snapshot:} 之外的参数相关条目，
     * 而 {@code qlzg:param-snapshot:} 归 CALC 不归 CORE ——
     * 参数口径冻结快照（HITL ①）只在测算流程里发生，没有测算就没有快照可确认
     */
    private static final Map<String, QlzgModuleEnum> PERMISSION_PREFIXES = new LinkedHashMap<>();

    /**
     * 组件路径前缀 → 模块。目录与按钮通常没有组件路径，
     * 它们靠 {@link #PERMISSION_PREFIXES} 或靠「父页面被藏 → 子孙跟着藏」
     * （{@code MenuService#filterHiddenMenus} 的第 2 步）处理
     */
    private static final Map<String, QlzgModuleEnum> COMPONENT_PREFIXES = new LinkedHashMap<>();

    static {
        PERMISSION_PREFIXES.put("qlzg:case:", QlzgModuleEnum.CASE);
        PERMISSION_PREFIXES.put("qlzg:case-source:", QlzgModuleEnum.CASE);
        PERMISSION_PREFIXES.put("qlzg:calculation:", QlzgModuleEnum.CALC);
        PERMISSION_PREFIXES.put("qlzg:calc-result:", QlzgModuleEnum.CALC);
        PERMISSION_PREFIXES.put("qlzg:param-snapshot:", QlzgModuleEnum.CALC);
        PERMISSION_PREFIXES.put("qlzg:review:", QlzgModuleEnum.REVIEW);

        COMPONENT_PREFIXES.put("qlzg/case/", QlzgModuleEnum.CASE);
        COMPONENT_PREFIXES.put("qlzg/caseSource/", QlzgModuleEnum.CASE);
        COMPONENT_PREFIXES.put("qlzg/calculation/", QlzgModuleEnum.CALC);
        COMPONENT_PREFIXES.put("qlzg/calcResult/", QlzgModuleEnum.CALC);
        COMPONENT_PREFIXES.put("qlzg/review/", QlzgModuleEnum.REVIEW);
    }

    @Resource
    private QlzgModuleProperties moduleProperties;

    @Override
    public boolean hidden(String permission, String component) {
        QlzgModuleEnum owner = ownerOf(PERMISSION_PREFIXES, permission);
        if (owner == null) {
            owner = ownerOf(COMPONENT_PREFIXES, component);
        }
        // 🔴 认不出归属就当 CORE 处理（不藏）：漏藏的代价是「多一个点进去 404 的入口」，
        //    误藏的代价是「一个装着的、能用的功能从界面上消失了」，后者严重得多。
        //    而归属认不出这件事在测试 #31 里是红的，不靠运行期兜
        return owner != null && !moduleProperties.isEnabled(owner);
    }

    private QlzgModuleEnum ownerOf(Map<String, QlzgModuleEnum> prefixes, String value) {
        if (StrUtil.isEmpty(value)) {
            return null;
        }
        for (Map.Entry<String, QlzgModuleEnum> entry : prefixes.entrySet()) {
            if (value.startsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

}
