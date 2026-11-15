package cn.enlev.ainb.module.qlzg.dal.mysql.org;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.org.QlzgOrgAppraiserDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 机构评估人员执业档案 Mapper —— {@code qlzg_org_appraiser}
 *
 * <h3>🔴 今天只有一个读方法，因为今天只有一个消费方</h3>
 * {@code selectListByTenantIdAndUserIds} 是给成文期的「注册房地产估价师」表用的
 * （拿 {@code cert_no} 当注册号）。闸 {@code G-02}（找得出两名能签法定评估的评估师）
 * 与 {@code R13}（证书到期）要的是<b>另外两个</b>读方法
 * （按 {@code can_sign_statutory} 扫、按 {@code cert_valid_until} 扫），
 * 它们落地时<b>各加各的</b> —— 🔴 不要图省事在这里先写一个
 * {@code selectListByTenantId} 让三个消费方共用：那样「本机构所有执业档案」
 * 就成了一个谁都能拿的全量出口，而 G-02 只需要计数、R13 只需要到期日。
 *
 * <h3>🔴 写方法<b>没有</b>：I5-e 的机构内控配置页会加</h3>
 * 现在只有读，是因为成文期只需要读。🔴 加写方法时<b>不要</b>顺手加一个
 * 「查不到就插一行」的 {@code getOrCreate} —— 理由见 {@link QlzgOrgAppraiserDO} 类注释。
 * 另外 {@code can_sign_statutory} 那个冗余列由写路径同步维护，
 * <b>业务代码不得直接写</b>，见那个字段的注释。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgOrgAppraiserMapper extends BaseMapperX<QlzgOrgAppraiserDO> {

    /**
     * 按项目署名的那批 userId 取执业档案
     *
     * <p>🔴 <b>返回顺序不保证</b>与入参 {@code userIds} 一致：署名顺序由
     * {@code qlzg_project.appraiser_user_ids} 的<b>列表序</b>决定
     * （那个字段的注释原话「列表顺序就是报告署名的顺序」），
     * 调用方要自己按它重排，🔴 不要指望这里的 {@code ORDER BY}。
     *
     * <p>🔴 入参为空一律返回空清单，<b>不</b>发 SQL：
     * {@code IN ()} 在 MySQL 上是语法错误，而 MyBatis-Plus 的 {@code in}
     * 对空集合会生成它。这条判空不是防御性编程，是把一个必然的报错挡在门外。
     *
     * <p>⚠️ 包一层 {@code TenantUtils.executeIgnore} 再显式写 {@code tenant_id = ?}，
     * 而不是靠拦截器自动加条件，理由与 {@code QlzgOrgMapper#selectByTenantId}
     * 逐字相同：{@code uk_tenant_user} 只保证<b>每租户</b>一人一行，不保证全表唯一，
     * 哪天有人把本表加进 {@code enlev.tenant.ignore-tables}，
     * 这个方法就会静默返回<b>别的机构</b>里同 userId 的档案 ——
     * 于是报告上印的是别人家的注册号，而那是要归档 30 年、要拿去备案的东西。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @param userIds  项目署名的 userId 清单，取自 {@code qlzg_project.appraiser_user_ids}
     */
    default List<QlzgOrgAppraiserDO> selectListByTenantIdAndUserIds(Long tenantId,
                                                                   Collection<Long> userIds) {
        if (tenantId == null || userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgOrgAppraiserDO>()
                .eq(QlzgOrgAppraiserDO::getTenantId, tenantId)
                .in(QlzgOrgAppraiserDO::getUserId, userIds)));
    }

}
