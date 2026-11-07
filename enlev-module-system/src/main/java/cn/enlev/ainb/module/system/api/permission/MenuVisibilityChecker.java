package cn.enlev.ainb.module.system.api.permission;

/**
 * 菜单<b>可见性</b>扩展点 —— 让业务模块按<b>部署形态</b>藏掉自己的菜单
 *
 * <h3>🔴 为什么是 SPI，而不是在 {@code system_menu} 上加一列「所属模块」</h3>
 * 加列的话，「哪个菜单属于哪个模块」这个知识就落在<b>数据</b>里：
 * 每加一个模块都要发一条 UPDATE，而漏发一条的表现是
 * 「关掉模块之后菜单还在，点进去是一个 404」—— 全程 200、无异常、无日志
 * （本仓 404 的 HTTP 状态码就是 200）。
 * SPI 把这个知识留在<b>代码</b>里：模块的作者最清楚自己有哪些页面，
 * 而他加页面时本来就要改代码，顺手改一处映射不会漂开。
 *
 * <p>🔴 也<b>不是</b>用 DELETE / UPDATE 去改 {@code system_menu} 来「关菜单」：
 * 形态是<b>配置</b>（{@code enlev.qlzg.modules}），把配置写进数据的话，
 * 客户从退化形态升到标准形态时要靠人记住当初删了哪些行，
 * 记错一行就是一个「升级之后菜单还是少一块」的现场。
 * 运行时过滤是可逆的：改配置 + 重启，菜单自己回来。
 *
 * <h3>🔴 形状照 {@code infra} 的 {@code FileRetentionChecker} 那一套</h3>
 * 上游模块（这里是 {@code system}）定义接口、用 {@code ObjectProvider<>} 消费；
 * 下游业务模块（这里是 {@code qlzg}）提供实现。依赖方向不变
 * （{@code qlzg → system}），所以不构成编译期循环。
 *
 * <p>⚠️ 用 {@code ObjectProvider} 而不是 {@code List<MenuVisibilityChecker>}：
 * 一个实现都没有是<b>正常</b>状态（只装了 system / infra 的部署），
 * 而 {@code @Autowired(required = false)} 在<b>实现类装配写错</b>时同样注入 null，
 * 「本来就没有」与「有但坏了」两种情况分不清
 *
 * <h3>🔴 消费点：{@code AuthController#getPermissionInfo} 一个端点里的<b>两处</b></h3>
 * 那是 Web 端建路由与判按钮的唯一来源，过滤它就够了：
 * <ol>
 *   <li>{@code MenuService#filterHiddenMenus} 过<b>菜单树</b>（前端据此建路由）；</li>
 *   <li>{@code MenuService#filterHiddenPermissions} 过<b>权限串集合</b>（前端 {@code v-hasPermi}
 *       据此决定按钮长不长出来）。🔴 这一处是后补的，漏掉它的产出是一类<b>静默的死按钮</b>：
 *       权限串不是从菜单树推出来的（{@code grant-enabled} 打开时它来自 {@code sys_grant}），
 *       所以「挂在别的模块的页面上、自己却属于未装配模块」的按钮照常渲染，
 *       点了照常发请求，而那个 Controller 的 Bean 压根不存在 —— 实测的一处是
 *       项目台账（属 {@code core}，退化形态下照样可见）那一行的「复核档位」
 *       （{@code qlzg:review:config}，属 {@code review}）。
 *       两处<b>共用本 SPI</b>，所以「藏菜单」与「藏按钮」不可能给出相反的答案</li>
 * </ol>
 * 另外两处<b>刻意不过滤</b>：
 * <ul>
 *   <li>{@code MenuController#getMenuList} / {@code list-all-simple}（「Web菜单」管理页与
 *       「角色分配菜单」的选项）—— 管理员必须看得见全部菜单，否则
 *       「这个菜单是被形态藏了还是被谁删了」在管理界面上分不出来，
 *       而那是一个只会出现在私有化现场的问题；</li>
 *   <li>{@code NavNodeController}（App 菜单树）—— 它按<b>权限串集合</b>过滤
 *       {@code system_nav_node}，而那个集合有两个来源
 *       （{@code grant-enabled} 开 → {@code sys_grant}，关 → 由菜单推）。
 *       只在「由菜单推」那一支上过滤的话，藏不藏就取决于一个授权开关，
 *       这是一个静默的分岔。当前 {@code system_nav_node} 里
 *       <b>没有任何 qlzg 节点</b>（移动端没有启凌智估的页面），所以先不接；
 *       真要接，得对两个分支都按权限串过滤一遍</li>
 * </ul>
 *
 * @author 走进新时代
 */
public interface MenuVisibilityChecker {

    /**
     * 这个菜单项在当前部署下<b>不该出现</b>吗
     *
     * <p>🔴 只回答「藏不藏」，<b>不</b>回答「能不能访问」：
     * 藏菜单是一道<b>体面</b>的闸（别给用户一个点进去是 404 的入口），
     * 真正的准入闸是 {@code @PreAuthorize} 与条件装配 ——
     * 模块没装的话它的 Controller 压根不存在，敲 URL 得到的是
     * 「请求地址不存在」。所以实现类<b>不需要</b>考虑安全性，
     * 只需要考虑「这一项对这个部署有没有意义」
     *
     * <p>🔴 判据是<b>入参</b>，实现类<b>不许</b>去查库：
     * 本方法在装配导航树的循环里被调用，一次登录几百次，
     * 每次都查一次库的话登录会慢得能感觉出来
     *
     * @param permission 权限标识，例如 {@code qlzg:case:query}；
     *                   🔴 <b>可为 null / 空</b> —— 目录与页面菜单通常没有权限标识
     * @param component  前端组件路径，例如 {@code qlzg/case/index}；
     *                   🔴 <b>可为 null / 空</b> —— 目录与按钮通常没有组件路径
     * @return {@code true} = 藏起来（连同它的子孙，见 {@code MenuService#filterHiddenMenus}）
     */
    boolean hidden(String permission, String component);

}
