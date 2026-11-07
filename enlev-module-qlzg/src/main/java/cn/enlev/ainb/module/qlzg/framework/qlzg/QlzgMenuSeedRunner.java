package cn.enlev.ainb.module.qlzg.framework.qlzg;

import cn.enlev.ainb.framework.common.enums.CommonStatusEnum;
import cn.enlev.ainb.module.system.api.menu.MenuApi;
import cn.enlev.ainb.module.system.api.menu.dto.MenuCreateReqDTO;
import cn.enlev.ainb.module.system.api.menu.dto.MenuSimpleRespDTO;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 启动时补齐启凌智估的菜单树：1 个根目录 + 14 个页面菜单 + 51 个按钮
 *
 * <h3>🔴 为什么必须有它：这 66 行此前<b>没有任何可复现来源</b></h3>
 *
 * 实测（2026-11-06）：{@code grep -a -c "qlzg" sql/mysql/ainb-professional-init.sql} = <b>0</b>，
 * {@code sql/mysql/update/} 那 33 个增量脚本里 {@code INSERT INTO system_menu} 与
 * {@code INSERT INTO sys_resource} 各 <b>0</b> 处。也就是说本机库里那 66 行
 * 是当初在 Web「Web菜单」页上一个一个点出来的，<b>只存在于这一台机器的库里</b>。
 *
 * <p>于是新装一个环境（导 dump + 跑增量脚本 + 起后端）得到的是：
 * qlzg 的表齐全、Controller 齐全、{@code @PreAuthorize} 齐全，
 * 而<b>左侧菜单里一个「启凌智估」都没有</b>。非超管连路由都进不去 ——
 * 导航集合是授权驱动的（{@code GrantDecisionService#listAllowedMenuIdsInternal}），
 * 没有菜单行就没有路由，敲 URL 落到 404，而<b>本仓 404 的 HTTP 状态码是 200</b>，
 * 浏览器控制台与后端日志都干净。超管看不出来（对超管直接返回全部菜单，
 * 而全部菜单里也没有），所以这个缺陷在开发机上<b>从来没有暴露过</b>。
 *
 * <h3>🔴 为什么是 Runner 而不是 SQL 脚本</h3>
 *
 * 本仓有一条铁律：菜单必须走 {@code MenuService.createMenu}（或 Web「Web菜单」页），
 * <b>绝不</b>手写 INSERT {@code system_menu}、<b>绝不</b>手工灌 {@code sys_resource}。
 * 理由是 {@code createMenu} 末尾那句 {@code resourceService.syncFromMenu(menu.getId())}：
 * 直接 INSERT 不触发它，承载资源行就拿不到 {@code menu_id}，
 * 而 {@code listAllowedMenuIdsInternal} 开头一句 {@code if (r.getMenuId() == null) continue;}
 * 会把它挡在导航集合外 —— 授权照授、{@code @PreAuthorize} 照过、敲 URL 页面照常打开，
 * 唯独左侧菜单里没有这一项，全程 200 无异常。<b>那正是本 Runner 要修的那个症状</b>，
 * 用 SQL 去修它会原样再造一遍。
 *
 * <p>⚠️ 跨模块只走 {@code api} 包（{@code ModuleAssemblyDisciplineTest} 钉着），
 * 所以 qlzg 够不到 {@code MenuService}，走的是 system 侧既有的
 * {@code cn.enlev.ainb.module.system.api.menu.MenuApi}（原本是给 agent 的
 * form_publish_bundle 用的）。本 Runner 只给它补了一个 {@code getMenuList()} ——
 * 判「这个模块装过没有」要看得见<b>页面菜单</b>的 {@code component}，
 * 而原有的 {@code getEnabledDirectoryList()} 只返回目录
 *
 * <h3>🔴 幂等口径：整棵树「不存在才建」，已存在就一个字节不碰</h3>
 *
 * 与 {@code DataInterfaceDictSeedRunner} 的标签字典同一条纪律
 * （「类型不存在才建，建的时候才撒种子 …… 重启后把管理员删掉的项复活是不可接受的」）。
 * 判据是<b>有没有任何一个 {@code component} 以 {@code qlzg/} 开头的菜单</b>，
 * 不是「根目录在不在」：管理员把 {@code /qlzg} 改名成别的（比如 {@code /assessment}）
 * 之后，按根路径判会再建一个重复的根目录，而组件路径是代码里的事实、改不动。
 *
 * <p>⚠️ 由此推出一个<b>刻意接受</b>的后果：管理员删掉某几个按钮，重启后<b>不会</b>被补回来
 * （那正是他要求的）；而删掉<b>全部</b> 14 个页面菜单再重启，整棵树会被重建。
 * 要永久关掉这个模块用的是形态开关（{@code enlev.qlzg.modules.*} →
 * {@code QlzgMenuVisibilityCustomizer}），不是删菜单。
 *
 * <h3>⚠️ 与形态开关的关系：本 Runner <b>无条件</b>建全部菜单</h3>
 *
 * 退化形态（比如 {@code REPORT_ONLY}）下藏菜单是<b>运行期</b>的事，
 * 由 {@code QlzgMenuVisibilityCustomizer} 在 {@code AuthController#getPermissionInfo}
 * 那一刻过滤，不是数据。所以形态开关关掉 CASE / CALC / REVIEW 时，
 * 这三族的菜单行照建 —— 客户后来把开关打开，菜单立刻就在，不需要重启两次、
 * 更不需要有人记得去点一遍「Web菜单」。
 *
 * <h3>🔴 @Order(8)：必须排在 {@code PermissionScanRunner}(@Order(3)) 之后</h3>
 *
 * 注解扫描器先把 51 个 {@code @PreAuthorize} 串铺成 {@code sys_resource} 的承载行，
 * 而它<b>从来不设 {@code menu_id}</b>（它手里只有权限串，压根不知道菜单的存在）——
 * 建出来的是一批孤儿行。本 Runner 随后建按钮菜单，{@code syncFromMenu} 走
 * {@code ResourceServiceImpl#syncCarrierFromMenu} 的<b>领养</b>分支
 * 把 {@code menu_id} 补上，孤儿才进得了非超管的导航集合。
 *
 * <p>🔴 建的时候必须<b>先页面、后按钮</b>，同一族里「谁先来谁当代表」：
 * 承载行的名字取自代表菜单，而 {@code ResourceServiceImpl#carrierDisplayName}
 * 在代表是按钮时改用<b>父级页面菜单</b>的名字。反过来先建按钮的话，
 * 授权树上「项目台账」这一页会显示成「项目查询」，底下挂着新增/修改/删除，读不通 ——
 * 而承载行不是菜单、菜单管理里看不到它，资源树又是只读的，<b>建错了没有界面能改回去</b>。
 * 下面的循环形状（页面 → 立刻建它自己的按钮）就是为这件事写的。
 *
 * <p>⚠️ 8 这个号是挑出来的：1~7 已被 permission 那族与字典种子占用
 * （{@code ResourceMigrateRunner} 1、{@code GrantMigrateRunner} 2、{@code PermissionScanRunner} 3、
 * {@code BuiltInRuleSeedRunner} 4、{@code DatasetTableRegisterRunner} 5、
 * {@code NativeDatasetRegisterRunner} 6、{@code DataInterfaceDictSeedRunner} 7），
 * 30 是 {@code JobSchedulerSyncRunner}。两个 Runner 同序时 Spring 不保证谁先谁后。
 *
 * @author 走进新时代
 */
@Component
@Order(8)
@Slf4j
public class QlzgMenuSeedRunner implements ApplicationRunner {

    /** 根目录的路由地址。改它等于改地址栏，与前端 {@code src/views/qlzg/} 的目录名无关 */
    private static final String ROOT_PATH = "/qlzg";

    /** 「这个部署里有没有启凌智估的页面」的判据前缀，见类注释里的幂等口径 */
    private static final String COMPONENT_PREFIX = "qlzg/";

    /** 顶层菜单的 parentId，与 {@code MenuServiceImpl.ID_ROOT} 同一个值 */
    private static final Long PARENT_ID_ROOT = 0L;

    /**
     * 14 个页面菜单，<b>顺序即左侧导航的顺序</b>（sort = 下标 + 1）
     *
     * <p>🔴 按钮的 sort 同样取「在它那一页里的下标 + 1」，不单独写数字：
     * 手写 sort 的错误形状是<b>两行同号</b>或<b>跳号</b>，两者都不报错，
     * 只是导航与授权树上的顺序变得没人能解释
     *
     * <p>⚠️ 有三处与「一页四个按钮（查/增/改/删）」的直觉不同，<b>都是照着代码里的
     * {@code @PreAuthorize} 来的，不是漏了</b>：
     * <ul>
     *   <li><b>测算</b>与<b>结果确定</b>的 {@code visible = false}：它们是从项目台账
     *       某一行的操作里进的整页子页面，不该在左侧导航里各占一项。
     *       路由照注册（{@code visible} 只管侧边栏显不显示），
     *       而它们<b>必须</b>是库里的菜单行而不是 {@code remaining.ts} 的静态路由 ——
     *       静态路由不进导航集合，页面上那几个按钮的 {@code v-hasPermi} 就没有权限串可查</li>
     *   <li><b>案例数据源</b>没有「数据源查询」按钮：读它的那几个端点
     *       （下拉、详情）只要登录即可，与品类树 {@code /section-list} 同一条口径 ——
     *       它喂的是<b>别的</b>权限族的表单，挂上 {@code :query} 的后果是
     *       「配齐了案例权限，数据源下拉仍然是空的」</li>
     *   <li><b>字段管理</b>没有「字段删除」按钮：机构填过值的自定义字段按 §11.20.5
     *       <b>删不掉</b>（历史 {@code ext_json} 的 key 会变成孤儿），
     *       所以只有停用（走 {@code :update}），压根没有删除端点</li>
     * </ul>
     */
    private static final List<PageSeed> PAGES = List.of(
            page("项目台账", "project", "ep:suitcase", "qlzg/project/index", "QlzgProject", true,
                    button("项目查询", "qlzg:project:query"),
                    button("项目新增", "qlzg:project:create"),
                    button("项目修改", "qlzg:project:update"),
                    button("项目删除", "qlzg:project:delete")),
            page("标的台账", "subject", "ep:office-building", "qlzg/subject/index", "QlzgSubject", true,
                    button("标的查询", "qlzg:subject:query"),
                    button("标的新增", "qlzg:subject:create"),
                    button("标的修改", "qlzg:subject:update"),
                    button("标的删除", "qlzg:subject:delete")),
            page("委托方", "client", "ep:user", "qlzg/client/index", "QlzgClient", true,
                    button("委托方查询", "qlzg:client:query"),
                    button("委托方新增", "qlzg:client:create"),
                    button("委托方修改", "qlzg:client:update"),
                    button("委托方删除", "qlzg:client:delete")),
            page("资料", "material", "ep:folder-opened", "qlzg/material/index", "QlzgMaterial", true,
                    button("资料查询", "qlzg:material:query"),
                    button("资料新增", "qlzg:material:create"),
                    button("资料修改", "qlzg:material:update"),
                    button("资料删除", "qlzg:material:delete")),
            page("字段管理", "field-def", "ep:set-up", "qlzg/fieldDef/index", "QlzgFieldDef", true,
                    button("字段查询", "qlzg:field-def:query"),
                    button("字段新增", "qlzg:field-def:create"),
                    button("字段修改", "qlzg:field-def:update")),
            page("案例台账", "case", "ep:collection", "qlzg/case/index", "QlzgCase", true,
                    button("案例查询", "qlzg:case:query"),
                    button("案例新增", "qlzg:case:create"),
                    button("案例修改", "qlzg:case:update"),
                    button("案例删除", "qlzg:case:delete")),
            page("案例数据源", "case-source", "ep:coin", "qlzg/caseSource/index", "QlzgCaseSource", true,
                    button("数据源新增", "qlzg:case-source:create"),
                    button("数据源修改", "qlzg:case-source:update"),
                    button("数据源删除", "qlzg:case-source:delete")),
            page("机构内控配置", "review-config", "ep:setting",
                    "qlzg/review/config/index", "QlzgReviewConfig", true,
                    button("复核档位与规则配置", "qlzg:review:config")),
            page("参数库", "param", "ep:notebook", "qlzg/param/index", "QlzgParam", true,
                    button("参数查询", "qlzg:param:query"),
                    button("参数新增", "qlzg:param:create"),
                    button("参数修改", "qlzg:param:update"),
                    button("参数删除", "qlzg:param:delete")),
            page("测算", "calculation", "ep:data-analysis",
                    "qlzg/calculation/index", "QlzgCalculation", false,
                    button("测算查询", "qlzg:calculation:query"),
                    button("跑测算", "qlzg:calculation:create"),
                    button("口径快照改值", "qlzg:param-snapshot:update")),
            page("结果确定", "calc-result", "ep:circle-check",
                    "qlzg/calcResult/index", "QlzgCalcResult", false,
                    button("结果查询", "qlzg:calc-result:query"),
                    button("确定结果", "qlzg:calc-result:create")),
            page("报告模板", "template", "ep:document-copy", "qlzg/template/index", "QlzgTemplate", true,
                    button("模板查询", "qlzg:template:query"),
                    button("模板新增", "qlzg:template:create"),
                    button("模板修改", "qlzg:template:update"),
                    button("模板发布", "qlzg:template:publish"),
                    button("模板删除", "qlzg:template:delete")),
            page("话术库", "phrase", "ep:chat-line-square", "qlzg/phrase/index", "QlzgPhrase", true,
                    button("话术查询", "qlzg:phrase:query"),
                    button("话术新增", "qlzg:phrase:create"),
                    button("话术修改", "qlzg:phrase:update")),
            page("报告台账", "report", "ep:document-checked", "qlzg/report/index", "QlzgReport", true,
                    button("报告查询", "qlzg:report:query"),
                    button("报告新增", "qlzg:report:create"),
                    button("报告字段改值", "qlzg:report:update"),
                    button("报告成文", "qlzg:report:compose"),
                    button("报告定稿", "qlzg:report:finalize"),
                    button("报告作废", "qlzg:report:void"),
                    button("复核豁免", "qlzg:review:waive")));

    @Resource
    private MenuApi menuApi;

    @Override
    public void run(ApplicationArguments args) {
        List<MenuSimpleRespDTO> existing = menuApi.getMenuList();
        long seeded = existing.stream()
                .filter(menu -> StrUtil.startWith(menu.getComponent(), COMPONENT_PREFIX))
                .count();
        if (seeded > 0) {
            log.info("[run][启凌智估的菜单已存在（{} 个页面），本次一个字节不碰]", seeded);
            return;
        }

        Long rootId = resolveOrCreateRoot(existing);
        int pageCount = 0;
        int buttonCount = 0;
        for (int i = 0; i < PAGES.size(); i++) {
            PageSeed page = PAGES.get(i);
            Long pageId = menuApi.createMenu(buildPage(page, i + 1, rootId));
            pageCount++;
            // 🔴 按钮紧跟在它那一页之后建，别把两趟循环拆开：拆开后同族里
            //    「谁先来谁当代表」就取决于两趟循环的相对顺序，而承载行的名字取自代表菜单
            for (int j = 0; j < page.buttons().size(); j++) {
                ButtonSeed button = page.buttons().get(j);
                menuApi.createMenu(buildButton(button, j + 1, pageId));
                buttonCount++;
            }
        }
        log.info("[run][启凌智估的菜单此前一行都没有，已建出 1 个根目录({}) + {} 个页面 + {} 个按钮。"
                        + "注意：非超管还要在「角色管理」里授权才看得见]",
                rootId, pageCount, buttonCount);
    }

    /**
     * 根目录：页面菜单全被删掉、而根还留着时复用它，别建出第二个「启凌智估」
     */
    private Long resolveOrCreateRoot(List<MenuSimpleRespDTO> existing) {
        for (MenuSimpleRespDTO menu : existing) {
            if (PARENT_ID_ROOT.equals(menu.getParentId()) && ROOT_PATH.equals(menu.getPath())) {
                log.info("[resolveOrCreateRoot][根目录({})已存在，页面菜单挂在它下面]", menu.getId());
                return menu.getId();
            }
        }
        MenuCreateReqDTO root = new MenuCreateReqDTO();
        root.setName("启凌智估");
        root.setPermission("");
        root.setType(MenuType.DIR);
        root.setSort(1);
        root.setParentId(PARENT_ID_ROOT);
        root.setPath(ROOT_PATH);
        root.setIcon("ep:coin");
        root.setStatus(CommonStatusEnum.ENABLE.getStatus());
        root.setVisible(true);
        root.setKeepAlive(true);
        root.setAlwaysShow(true);
        return menuApi.createMenu(root);
    }

    private MenuCreateReqDTO buildPage(PageSeed page, int sort, Long rootId) {
        MenuCreateReqDTO dto = new MenuCreateReqDTO();
        dto.setName(page.name());
        // 🔴 页面菜单的 permission 是空串，<b>不是</b>「查一下」：
        //    给了串它就成了一个塌缩身份的承载菜单，而这一页的按钮各有各的动作码
        dto.setPermission("");
        dto.setType(MenuType.MENU);
        dto.setSort(sort);
        dto.setParentId(rootId);
        dto.setPath(page.path());
        dto.setIcon(page.icon());
        dto.setComponent(page.component());
        dto.setComponentName(page.componentName());
        dto.setStatus(CommonStatusEnum.ENABLE.getStatus());
        dto.setVisible(page.visible());
        dto.setKeepAlive(true);
        dto.setAlwaysShow(true);
        return dto;
    }

    private MenuCreateReqDTO buildButton(ButtonSeed button, int sort, Long pageId) {
        MenuCreateReqDTO dto = new MenuCreateReqDTO();
        dto.setName(button.name());
        dto.setPermission(button.permission());
        dto.setType(MenuType.BUTTON);
        dto.setSort(sort);
        dto.setParentId(pageId);
        dto.setStatus(CommonStatusEnum.ENABLE.getStatus());
        dto.setVisible(true);
        dto.setKeepAlive(true);
        dto.setAlwaysShow(true);
        // ⚠️ path / icon / component 刻意不设：MenuServiceImpl#initMenuProperty
        //    会把按钮的这三列置成空串，设了也白设
        return dto;
    }

    /**
     * {@code MenuTypeEnum} 的三个值
     *
     * <p>🔴 在 qlzg 侧写一份常量而不是 import system 的那个枚举：
     * {@code MenuTypeEnum} 在 {@code system.enums.permission} 下，<b>不在</b> {@code api} 包里，
     * 而跨模块只走 {@code api}。为一个整型常量去把整个 enums 包开成跨模块契约不值得
     */
    private static final class MenuType {
        private static final Integer DIR = 1;
        private static final Integer MENU = 2;
        private static final Integer BUTTON = 3;
    }

    private record ButtonSeed(String name, String permission) {
    }

    private record PageSeed(String name, String path, String icon, String component,
                            String componentName, boolean visible, List<ButtonSeed> buttons) {
    }

    private static ButtonSeed button(String name, String permission) {
        return new ButtonSeed(name, permission);
    }

    private static PageSeed page(String name, String path, String icon, String component,
                                 String componentName, boolean visible, ButtonSeed... buttons) {
        return new PageSeed(name, path, icon, component, componentName, visible,
                List.of(buttons));
    }

    /** 供守卫测试读取：本 Runner 声明的全部按钮权限串 */
    static List<String> declaredPermissions() {
        List<String> permissions = new ArrayList<>();
        for (PageSeed page : PAGES) {
            for (ButtonSeed button : page.buttons()) {
                permissions.add(button.permission());
            }
        }
        return permissions;
    }

}
