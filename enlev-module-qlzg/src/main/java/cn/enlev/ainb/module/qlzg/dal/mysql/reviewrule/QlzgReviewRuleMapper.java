package cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgReviewRuleDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Arrays;
import java.util.List;

/**
 * 复核规则定义 Mapper
 *
 * <h3>🔴 读方法有四组，问的是<b>四个不同的问题</b></h3>
 * {@link #selectAllAcrossTenants()} 问「这个库里有没有任何一条规则引用了扩展字段」（启动期断言，I29-c）；
 * {@link #selectRunnableInOrder(Long)} 问「这家机构这份报告该按哪一批规则判」（引擎，I5-b）；
 * {@link #selectVisibleList(Long)} / {@link #selectVisibleById(Long, Long)} 问
 * 「配置页与工作台该显示哪些行」（I5-e，含停用的）；
 * {@link #selectByRuleCodeIncludingDeleted(String)} 问「这个编号还有没有人占着」（新建前查重）。
 * 四者的过滤面<b>两两不同</b>（跨租户 / 按租户、启用 / 全部、活行 / 含软删），
 * 所以谁也替代不了谁 —— 挑一个「看着差不多」的复用，得到的是静默的错数据，不是报错。
 *
 * <p>✅ I5-b 之前这里刻意只有第一个：一个没有调用方的 {@code selectEnabledInOrder()}
 * 躺在这里，下一个人会当成「规则引擎已经有了」，而实际上一行求值代码都没有。
 *
 * <p>🔴🔴 引擎<b>绝不能</b>复用 {@link #selectAllAcrossTenants()}：
 * 它跨<b>全部</b>租户，而 {@code law_domain = ORG_INTERNAL} 的规则是机构内部制度 ——
 * A 机构的「理由字数 ≥ 50」被拿去判 B 机构的报告，
 * 命中的是一条 B 机构<b>从没听说过</b>的规则，
 * 而工作台显示的 {@code rule_name} 是 A 机构起的名字。
 * 那不是越权，是<b>静默地把两家的执业口径混成一家</b>，
 * 且 BLOCK 一条就定不了稿，报错指着复核规则、不指着租户。
 *
 * <h3>🔴 写方法：结论没变（仍然不开），<b>理由变了</b></h3>
 * 原先的理由是「{@link QlzgReviewRuleDO} 只映射了 20 列里的 5 列，
 * {@code updateById} 会让未映射的那几列既不被改、也不报错」——
 * I5-a 已把 20 列补齐，<b>这条理由作废</b>。
 * 现在的理由是：平台预置行（{@code tenant_id = 0}）对机构<b>只读</b>，
 * 而 {@code uk_rule_code} 是 {@code rule_code} 单列全局唯一，
 * 机构连一条自己的 R33 覆盖行都建不出来（DO 类注释第三条）——
 * 所以 I5-e 的规则配置里只有 {@code insert}（机构自建 {@code ORG_INTERNAL} 行）
 * 与「按列 {@code set} 的 update」，<b>没有</b>整行覆盖：
 * 整行覆盖会把 {@code creator} / {@code create_time} 一并带上，
 * 而它们记的是「这条规则是谁在哪一版定的」。
 *
 * <p>⚠️ 改平台预置行<b>不会报错，只会静默改不动</b>：
 * 写路径照常走拦截器，UPDATE 会被拼上 {@code AND tenant_id = 当前租户}，
 * 于是 {@code tenant_id = 0} 的那一行匹配不到，返回 0 行。
 * 🔴 Service 必须把这个 0 翻译成「平台预置规则不可修改，如需本机构口径请新建机构内部规则」，
 * 不能让一个 no-op 看起来像保存成功 —— 界面转一圈回到列表、阈值原样，
 * 用户会当成「平台坏了」。
 *
 * <h3>🔴 {@link #selectAllAcrossTenants()} <b>跨全部租户</b>，与本模块其余 Mapper 的口径相反</h3>
 * {@code QlzgFieldDefMapper} / {@code QlzgCategoryMapper} 的读法都是
 * {@code tenant_id IN (0, 当前租户)} —— 那是给「一个机构看得见哪些」用的。
 * 而启动期断言问的是另一个问题：<b>这个库里有没有任何一条规则引用了扩展字段</b>。
 * 一条 {@code law_domain = ORG_INTERNAL} 的机构自建规则引用了 {@code ext.内部风险等级}，
 * 与平台种子 R01–R48 里出现同样的引用，坏的是同一件事：
 * 一份要在 30 年后举证的报告，它的复核结论依赖一个机构随时能改名 / 停用 / 换类型的字段。
 * 按租户查会漏掉别的机构里的那一条 —— 而漏掉的那条不会报错，只会静默地不再触发。
 *
 * <p>🔴 断言跑在 {@code ApplicationRunner} 里，<b>没有租户上下文</b>，
 * 所以这里也<b>必须</b>用 {@link TenantUtils#executeIgnore}：
 * {@code TenantLineInnerInterceptor} 拿不到租户时会直接抛
 * {@code TenantContextHolder#getRequiredTenantId} 的那个异常，
 * 表现是「应用启动失败，报错却在租户上下文上」，排查方向会整个跑偏。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgReviewRuleMapper extends BaseMapperX<QlzgReviewRuleDO> {

    /**
     * 取出全部未删除的规则，<b>跨全部租户、不按 {@code enabled} 过滤</b>
     *
     * <p>🔴 不过滤 {@code enabled}：停用的规则照样要被扫。停用只是「现在不跑」，
     * 重新启用是一个勾选框的距离；放过它等于给「先停用 → 改 expr → 再启用」
     * 这条路留了一个没有任何一处会被拦的口子。
     *
     * <p>⚠️ 方法名里的 {@code AcrossTenants} 与本模块其余读方法刻意不同形，
     * 就是为了让这个例外一眼看得出来，而不是被下一个人当成 bug「顺手修好」。
     * 同一条纪律见 {@code QlzgFieldDefMapper#selectByRuleVisibleAcrossTenants}。
     */
    default List<QlzgReviewRuleDO> selectAllAcrossTenants() {
        // ⚠️ 写成 lambda 而不是 this::selectList：selectList 在 BaseMapperX 里有十几个重载，
        //    一个「不精确」的方法引用会让 executeIgnore(Runnable) 与 executeIgnore(Callable)
        //    同时适用 → 编译期报「对 executeIgnore 的引用不明确」。lambda 没有这个问题
        return TenantUtils.executeIgnore(() -> selectList());
    }

    /**
     * 引擎用：<b>当前机构看得见的、启用的</b>规则，按 {@code sort} 升序
     *
     * <p>🔴 这就是类注释第二条预告的那个读法（I5-b 随引擎一起加）。
     * 口径与 {@code QlzgCategoryMapper#selectVisibleList} 完全一致：
     * {@code tenant_id IN (0, 当前租户)}，走 {@link TenantUtils#executeIgnore}
     * 是因为平台预置行的 {@code tenant_id = 0} 会被租户拦截器的 {@code AND tenant_id = ?} 滤掉。
     *
     * <p>🔴 {@code tenantId} <b>必须由调用方从 {@code TenantContextHolder} 取</b>，
     * 不能来自请求参数 —— 否则 {@code ?tenantId=0} 就成了「用全平台的规则判我这份报告」，
     * 而 {@code ORG_INTERNAL} 域的规则是机构内部制度，混进来的后果见类注释第二条。
     *
     * <p>⚠️ 排序键是 {@code (sort, id)} 而不是 {@code sort} 单列：
     * {@code sort} 有 {@code NOT NULL DEFAULT 0}，机构自建规则大概率全是 0，
     * 只按它排的话同一批规则两次查询可能给出两个顺序 ——
     * 而 {@code qlzg_review_run} 的行序与 {@link QlzgRuleSetVersion} 之外的
     * 一切「第几条命中的」表述都依赖它可复现。
     *
     * <p>🔴 这里<b>不</b>过滤「引用了不可用事实」的规则：
     * 那是 {@code QlzgRuleRunner} 在运行期判的（判成 {@code error} 行 + 运行头 FAILED），
     * 而在 SQL 里过滤等于把一次配置事故<b>藏起来</b> ——
     * 有人绕过守卫把 R13 启用了，规则却凭空从清单里消失，
     * 界面上只写「本次参与判定 N 条」，没人会去问少的那一条是谁。
     */
    default List<QlzgReviewRuleDO> selectRunnableInOrder(Long tenantId) {
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgReviewRuleDO>()
                .in(QlzgReviewRuleDO::getTenantId,
                        Arrays.asList(QlzgReviewRuleDO.TENANT_ID_PLATFORM, tenantId))
                // 🔴 用 runsNow() 的同一个判据（非 null 且非 0），不要写成 eq(..., 1)：
                //    eq 1 会把 enabled = 2 这类脏值当成「不跑」，
                //    而 QlzgReviewRuleDO#runsNow 把它当成「跑」——
                //    两处判据不一致的结果是「配置页显示启用、引擎不跑」，全程无异常
                .isNotNull(QlzgReviewRuleDO::getEnabled)
                .ne(QlzgReviewRuleDO::getEnabled, 0)
                .orderByAsc(QlzgReviewRuleDO::getSort)
                .orderByAsc(QlzgReviewRuleDO::getId)));
    }

    /**
     * 配置页与复核工作台用：<b>本机构看得见的全部规则</b>，含停用的
     *
     * <p>🔴 与 {@link #selectRunnableInOrder} 只差 {@code enabled} 那两条，
     * 而这一点点差别决定了它<b>不能</b>被复用：
     * <ul>
     * <li>配置页要能看见自己停用的那条规则，否则「停用」等于「删除」——
     *     用户停了一条、列表里再也找不到它，只能重新建一条，
     *     而 {@code uk_rule_code} 是全局唯一的，重建会撞码；</li>
     * <li>工作台要给明细行补上 {@code rule_name} 与 {@code clause_ref}，
     *     而<b>历史</b>明细行里躺着的可能是一条<b>后来被停用</b>的规则 ——
     *     按 runnable 去查，那一行在工作台上就只有 {@code R33} 这个码、没有名字，
     *     读的人会以为是数据丢了。</li>
     * </ul>
     *
     * <p>⚠️ 排序同样是 {@code (sort, id)}，理由见上面那条
     */
    default List<QlzgReviewRuleDO> selectVisibleList(Long tenantId) {
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgReviewRuleDO>()
                .in(QlzgReviewRuleDO::getTenantId,
                        Arrays.asList(QlzgReviewRuleDO.TENANT_ID_PLATFORM, tenantId))
                .orderByAsc(QlzgReviewRuleDO::getSort)
                .orderByAsc(QlzgReviewRuleDO::getId)));
    }

    /**
     * 配置页用：按主键取<b>一行本机构看得见的</b>规则 —— 详情、修改、删除三个入口都走它
     *
     * <p>🔴 不能用内置的 {@code selectById}：它带租户条件，而技术负责人在配置页上点开的
     * <b>大概率是平台预置行</b>（{@code tenant_id = 0}）—— 对他来说 {@code selectById} 返回 null，
     * 界面上是「规则不存在」，而列表里那一行明明就在。
     * 「列表看得见、点进去说不存在」这种自相矛盾比一律看不见更让人怀疑系统坏了。
     *
     * <p>🔴 也不能不带范围直接按 id 查：那等于让 A 机构的技术负责人用一个猜出来的 id
     * 读到 B 机构的自建规则 —— 那些 {@code expr} 里往往写着这家机构的内部口径与阈值。
     * 所以这里显式把范围钉成「平台 + 本机构」，与 {@link #selectVisibleList} 是同一句话。
     *
     * <p>⚠️ 查出来是平台行时，<b>调用方</b>要负责拒绝写
     * （{@code REVIEW_RULE_PLATFORM_IMMUTABLE}，见 {@code QlzgReviewRuleServiceImpl}）。
     * 本方法刻意不替它判断：「看得见」与「改得动」是两件事，
     * 配置页要先能把平台行的 {@code expr} 原文展示出来给人参考，再在保存那一刻拒掉。
     *
     * @param tenantId 机构，从 {@code TenantContextHolder} 取，不来自请求参数
     * @param id       主键
     * @return 命中的行；不属于「平台 + 本机构」或已软删时为 null
     */
    default QlzgReviewRuleDO selectVisibleById(Long tenantId, Long id) {
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgReviewRuleDO>()
                .eq(QlzgReviewRuleDO::getId, id)
                .in(QlzgReviewRuleDO::getTenantId,
                        Arrays.asList(QlzgReviewRuleDO.TENANT_ID_PLATFORM, tenantId))));
    }

    /**
     * 新建前查重：{@code rule_code} 上<b>占着这个编号的行</b>，<b>含软删、跨全部租户</b>
     *
     * <p>🔴 为什么必须连软删一起看：唯一索引 {@code uk_rule_code} 建在
     * <b>{@code rule_code} 单列</b>上（脚本 05），既不含 {@code tenant_id} 也不含 {@code deleted}。
     * 于是「删掉 ORG-01 再建一个 ORG-01」在库里是<b>插不进去</b>的，
     * 而 {@code @TableLogic} 会给所有内置查询自动补 {@code AND deleted = 0} ——
     * 拿它查重会得到「没有重号」，接着 insert 撞索引，用户看到的是一句
     * {@code Duplicate entry 'ORG-01' for key 'qlzg_review_rule.uk_rule_code'}
     * 被全局异常处理器翻译成「系统异常」。
     * 那不至于崩，但它把一个<b>用户自己改一下就能过的输入错误</b>说成了系统故障。
     *
     * <p>🔴 也因此这里是<b>手写 {@code @Select}</b>，不是 wrapper：
     * 逻辑删除的自动拼接只作用于 MP 内置方法生成的 SQL，{@code @Select} 里的语句原样发出
     * （同一条纪律见 {@code FileMapper} 末尾那 6 条聚合查询）。
     * 租户那一侧靠外面那层 {@link TenantUtils#executeIgnore} 关掉 ——
     * 拦截器是在 SQL 解析阶段改写的，对 {@code @Select} 同样生效，不关就会漏掉别的机构占的码。
     *
     * <p>⚠️ 本方法<b>只服务查重</b>，不要拿它去「取一条规则来用」：
     * 它可能返回一行 {@code deleted = 1} 的尸体，也可能返回别的机构的行。
     *
     * <p>📌 「软删的行仍占着编号」这个后果是<b>刻意接受</b>的：
     * {@code rule_code} 会写进 {@code qlzg_review_run.rule_code}，
     * 30 年后调档时那个编号必须仍然只指向一条规则定义。
     * 让编号可复用，等于让历史记录里的 R08 在某一天开始指另一件事。
     *
     * @param ruleCode 待查的编号
     * @return 占着它的行；无人占用时为 null
     */
    default QlzgReviewRuleDO selectByRuleCodeIncludingDeleted(String ruleCode) {
        return TenantUtils.executeIgnore(() -> selectOccupiedRuleCode(ruleCode));
    }

    /**
     * {@link #selectByRuleCodeIncludingDeleted} 的实际 SQL
     *
     * <p>⚠️ 单独拆一个方法只为让 {@code @Select} 挂得住 —— 注解不能贴在 {@code default} 方法上
     * 又同时被 {@code executeIgnore} 包住。{@code LIMIT 1} 是防御性的：
     * 唯一索引保证最多一行，但「最多一行」这件事不该由这里来兜，
     * 万一索引被人手工删了，{@code selectOne} 会抛 {@code TooManyResultsException}，
     * 而那句话说的是「查询写法有问题」，不是「索引没了」。
     */
    @Select("""
            SELECT * FROM qlzg_review_rule
            WHERE rule_code = #{ruleCode}
            LIMIT 1
            """)
    QlzgReviewRuleDO selectOccupiedRuleCode(@Param("ruleCode") String ruleCode);

}
