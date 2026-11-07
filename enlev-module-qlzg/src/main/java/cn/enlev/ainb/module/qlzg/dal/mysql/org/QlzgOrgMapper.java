package cn.enlev.ainb.module.qlzg.dal.mysql.org;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.org.QlzgOrgDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 评估机构资信 Mapper —— {@code qlzg_org}
 *
 * <h3>🔴 只有一个读方法，因为这张表只有一个身份：「本机构自己那一行」</h3>
 * {@code uk_tenant} 决定了一租户一行，所以「按 id 查」「分页查」「跨租户查」
 * 在这里都没有语义。多开一个 {@code selectById} 的后果是<b>越权</b>：
 * 拿着别人的 {@code id} 就能读到另一家机构的资格编号与备案编号，
 * 而它绕过的正是租户拦截器 —— 一次读方法的重载，换一个跨机构数据泄露。
 *
 * <h3>🔴 {@code tenantId} 参数来自 {@code TenantContextHolder}，不来自请求参数</h3>
 * 与本模块其余 Mapper 同一条纪律（约定 7），理由见 {@code QlzgCategoryMapper} 的类注释。
 *
 * <h3>⚠️ 写方法<b>没有</b>：I5-e 的机构内控配置页会加，那时一并写</h3>
 * 现在只有读，是因为唯一读它的人是规则引擎的 loader（R04 要
 * {@code report_no_pattern}）。🔴 加写方法时<b>不要</b>顺手加一个
 * 「查不到就插一行」的 {@code getOrCreate} —— 理由见 {@link QlzgOrgDO} 类注释第一段。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgOrgMapper extends BaseMapperX<QlzgOrgDO> {

    /**
     * 取当前机构那一行
     *
     * <p>🔴 查不到返回 {@code null}，<b>不</b>抛、<b>不</b>自动建行。
     * 调用方（{@code QlzgRuleFactLoader}）把 {@code null} 读成
     * 「本机构没有声明编号制度」，于是 R04 的格式那半个判据不判 ——
     * 这是 {@code ORG_INTERNAL} 这个法域唯一诚实的答案（§4.7 优先级 6：
     * 机构内部制度高于平台默认，而平台<b>不能</b>替机构编一个编号制度）。
     *
     * <p>⚠️ 包一层 {@code TenantUtils.executeIgnore} 再显式写 {@code tenant_id = ?}，
     * 而不是靠拦截器自动加条件：本表的 {@code tenant_id} 上有唯一索引，
     * 而「拦截器加没加条件」这件事在代码里<b>看不见</b> ——
     * 哪天有人把本表加进 {@code enlev.tenant.ignore-tables}，
     * 这个方法就会静默返回<b>别的机构</b>那一行（唯一索引只保证每租户一行，
     * 不保证全表一行），而 R04 会拿别人家的编号制度来判本机构的报告编号。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     */
    default QlzgOrgDO selectByTenantId(Long tenantId) {
        if (tenantId == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgOrgDO>()
                .eq(QlzgOrgDO::getTenantId, tenantId)));
    }

}
