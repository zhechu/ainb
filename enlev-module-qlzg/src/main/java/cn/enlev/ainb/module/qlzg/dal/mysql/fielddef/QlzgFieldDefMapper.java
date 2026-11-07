package cn.enlev.ainb.module.qlzg.dal.mysql.fielddef;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.fielddef.QlzgFieldDefDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgFieldSceneEnum;
import org.apache.ibatis.annotations.Mapper;

import java.util.Arrays;
import java.util.List;

/**
 * 机构自定义扩展字段定义 Mapper
 *
 * <h3>🔴 读方法自己关租户拦截，不要求调用方关 —— 与 {@code QlzgCategoryMapper} 同一条纪律</h3>
 * 本表有两类行：{@code tenant_id = 0} 的平台预置（种子脚本灌的）与机构自建。
 * 一个机构必须同时看得见这两类，所以查询条件是 {@code tenant_id IN (0, 当前租户)}。
 *
 * <p>而租户拦截器会在<b>外层再拼一个</b> {@code tenant_id = 当前租户}，
 * 与 {@code IN} 取交集之后，{@code tenant_id = 0} 的平台行就被过滤掉了 ——
 * 🔴 而且<b>不报错</b>：接口返回 200、列表为空，表现是「新装的环境一个扩展字段都没有，
 * 项目表单底下那一块是空的」。这类现象没人会怀疑到租户拦截器上。
 *
 * <p>处置是 {@link TenantUtils#executeIgnore}，🔴 写在<b>本 Mapper 的 default 方法里</b>而不是 Service 里：
 * 写在 Service 里的话，第二个调用方（{@code QlzgExtFieldValidator}）、第三个（I29-d 的导出取列）
 * 忘了包一层就会得到上面那个空列表，而两处代码看起来完全一样。
 * 放在 Mapper 里，「忘记关」这件事在结构上就不可能发生。
 *
 * <p>🔴 刻意不用 {@code @InterceptorIgnore(tenantLine = "true")}（方案 §11.20.3 推荐过它，
 * 脚本 11 §4 已改成现在这个口径）：两者效果相同，但注解是<b>方法级</b>的，
 * 每加一个读方法都要记得标一次，而忘标的现象是「字段清单为空」——
 * HTTP 200、无异常、与正确代码字节级一致。
 *
 * <h3>🔴 写方法<b>不</b>关拦截</h3>
 * 机构自建的字段必须落在自己的 {@code tenant_id} 上。理由见 {@link QlzgFieldDefDO} 的类注释。
 *
 * <h3>🔴 {@code tenantId} 参数来自 {@code TenantContextHolder}，不来自请求参数</h3>
 * 否则 {@code ?tenantId=0} 就成了「看全平台所有机构的自建字段」。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgFieldDefMapper extends BaseMapperX<QlzgFieldDefDO> {

    /**
     * 列出当前机构在某个宿主实体上可见的扩展字段定义（平台预置 + 自建），按 {@code sort} 排
     *
     * <p>🔴 <b>不过滤 {@code enabled}</b>。表单渲染要的是「启用的」，
     * 而详情页要的是「启用的 + 停用的」（停用的字段<b>历史值仍然要显示</b>，
     * 并标注「（已停用字段）」，见 {@link QlzgFieldDefDO#getEnabled()}）。
     * 两个需求都真实存在，所以由调用方在拿到结果后自己过滤 ——
     * 加一个 {@code onlyEnabled} 参数的话，迟早有人把 {@code false} 的结果直接喂给表单，
     * 于是「机构停用了这个字段、评估师的表单上却还在填」。
     *
     * @param tenantId   当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @param entityType 宿主实体类型，见 {@code QlzgEntityTypeEnum}
     * @param scene      渲染场景（{@code FORM} / {@code DETAIL}）；传 {@code null} 表示不按场景过滤
     */
    default List<QlzgFieldDefDO> selectVisibleList(Long tenantId, String entityType, String scene) {
        List<String> scenes = QlzgFieldSceneEnum.dbValuesFor(scene);
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgFieldDefDO>()
                // 🔴 平台预置行的 tenant_id 恒为 0，见 QlzgFieldDefDO.TENANT_ID_PLATFORM
                .in(QlzgFieldDefDO::getTenantId, Arrays.asList(QlzgFieldDefDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgFieldDefDO::getEntityType, entityType)
                // 🔴 空清单时【不加】这个条件，而不是加一个 IN ()：后者在 MySQL 上是语法错误，
                //    而 MyBatis-Plus 会把它渲染成 IN (null)，静默返回 0 行
                .in(!scenes.isEmpty(), QlzgFieldDefDO::getScene, scenes)
                .orderByAsc(QlzgFieldDefDO::getSort)
                .orderByAsc(QlzgFieldDefDO::getId)));
    }

    /**
     * 按 key 取当前机构可见的那一行
     *
     * <p>🔴 {@code uk_tenant_entity_key} 含 {@code tenant_id}，所以同一个 key 在
     * 「平台预置」与「机构自建」上<b>可以各有一行</b>。本方法用 {@code IN (0, 当前租户)}
     * 过滤后仍可能命中两行，此时按 {@code id} 升序取第一行 —— 即<b>平台预置优先</b>：
     * 机构不该能用一个同名 key 悄悄顶掉平台字段的定义（那会让「这个字段是什么」
     * 取决于查询顺序，而两处配置都看不出问题）。
     *
     * @return 不存在或不属于本机构时返回 {@code null}（调用方落 {@code FIELD_DEF_NOT_EXISTS}）
     */
    default QlzgFieldDefDO selectVisibleByKey(Long tenantId, String entityType, String fieldKey) {
        List<QlzgFieldDefDO> rows = TenantUtils.executeIgnore(() -> selectList(
                new LambdaQueryWrapperX<QlzgFieldDefDO>()
                        .in(QlzgFieldDefDO::getTenantId,
                                Arrays.asList(QlzgFieldDefDO.TENANT_ID_PLATFORM, tenantId))
                        .eq(QlzgFieldDefDO::getEntityType, entityType)
                        .eq(QlzgFieldDefDO::getFieldKey, fieldKey)
                        .orderByAsc(QlzgFieldDefDO::getId)));
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * 按 id 取行，<b>不看租户</b> —— 只给「这是不是平台预置行」这一个判断用
     *
     * <h3>🔴 为什么不能用普通的 {@code selectById}</h3>
     * 租户拦截器会拼 {@code tenant_id = 当前租户}，于是 {@code tenant_id = 0} 的平台行
     * 查出来是 {@code null}，而调用方拿到 null 只能落 {@code FIELD_DEF_NOT_EXISTS}。
     * 用户看到的就是一句「扩展字段定义不存在」—— 明明列表里看得见这个字段、
     * 点进去编辑却说不存在。他会去刷新、去重登，最后报「系统坏了」。
     *
     * <p>真实原因是「这是平台的字段，机构不能改」，那句话在
     * {@code FIELD_DEF_PLATFORM_ROW_IMMUTABLE} 里，而它必须先跨租户查到这一行才说得出
     * （报错文案里还要带上字段名）。
     *
     * <h3>🔴 本方法只允许用在「改之前先看清是谁的行」这一处</h3>
     * 它是一个跨租户读，返回的对象<b>不属于当前机构</b>，拿它去写库或渲染表单都是错的。
     * 方法名里的 {@code AcrossTenants} 就是为了让误用一眼看得出来 ——
     * 与本 Mapper 其余读方法（口径一律 {@code IN (0, 当前租户)}）区分开。
     */
    default QlzgFieldDefDO selectByIdAcrossTenants(Long id) {
        return TenantUtils.executeIgnore(() -> selectById(id));
    }

    /**
     * 取出 {@code rule_visible} 等于给定值的行，<b>跨全部租户</b>
     *
     * <p>🔴 这个方法给启动期断言（{@code QlzgStartupAssertion}）用，
     * 所以它<b>刻意不按租户过滤</b>：一行 {@code rule_visible = 1} 无论落在哪个机构，
     * 都意味着「复核规则的判定字段可以是机构随时改名 / 停用 / 换类型的字段」，
     * 而那份报告要在 30 年后举证。按租户查会漏掉别的机构里的那一行。
     *
     * <h3>🔴 为什么返回<b>行</b>而不是 {@code count}</h3>
     * 这一版原先是 {@code countRuleVisibleAcrossTenants}，返回一个数字。
     * 数字足够判断「要不要拒绝启动」，但不足以让运维<b>修</b>：
     * 报一句「有 3 行 rule_visible=1」之后，他仍然要自己连库把是哪 3 行查出来 ——
     * 而这条断言存在的理由恰恰是「别让人在 3000 行启动日志和 48 张表里自己找」。
     * 行数从 {@code rows.size()} 就有，多取几列不花额外的查询。
     *
     * <p>🔴 名字里带上「跨租户」是刻意的：本 Mapper 其余读方法的口径都是
     * {@code tenant_id IN (0, 当前租户)}，这一个例外必须一眼看得出来，
     * 否则下一个人会当成 bug「顺手修好」。
     */
    default List<QlzgFieldDefDO> selectByRuleVisibleAcrossTenants(Integer ruleVisible) {
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgFieldDefDO>()
                .eq(QlzgFieldDefDO::getRuleVisible, ruleVisible)
                .orderByAsc(QlzgFieldDefDO::getId)));
    }

}
