package cn.enlev.ainb.module.qlzg.dal.mysql.category;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.category.QlzgCategoryDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Arrays;
import java.util.List;

/**
 * 评估品类 Mapper
 *
 * <h3>🔴 读方法自己关租户拦截，不要求调用方关</h3>
 * 品类有两类行：{@code tenant_id = 0} 的平台预置（种子脚本 06 灌的）与机构自建。
 * 一个机构必须同时看得见这两类，所以查询条件是
 * {@code tenant_id IN (0, 当前租户)}。
 *
 * <p>而租户拦截器会在<b>外层再拼一个</b> {@code tenant_id = 当前租户}，
 * 与 {@code IN} 取交集之后，{@code tenant_id = 0} 的平台行就被过滤掉了 ——
 * 🔴 而且<b>不报错</b>：接口返回 200、列表为空，表现是「新装的环境一个品类都没有，
 * 立项时下拉框是空的」。这类现象没人会怀疑到租户拦截器上。
 *
 * <p>处置是 {@link TenantUtils#executeIgnore}。🔴 它写在<b>本 Mapper 的 default 方法里</b>，
 * 不是写在 Service 里：写在 Service 里的话，第二个调用方（I3 的参数查表、I5 的规则求值）
 * 忘了包一层就会得到上面那个空列表，而两处代码看起来完全一样。
 * 放在 Mapper 里，「忘记关」这件事在结构上就不可能发生。
 *
 * <h3>🔴 写方法<b>不</b>关拦截</h3>
 * 机构自建品类必须落在自己的 {@code tenant_id} 上。也刻意<b>不</b>把本表加进
 * {@code enlev.tenant.ignore-tables} —— 那个开关是表级的，一开就同时关掉了
 * INSERT 时的 {@code tenant_id} 自动填充，结果是新建的品类静默写成 {@code tenant_id = 0}，
 * 即「全平台可见」。理由见 {@link QlzgCategoryDO} 的类注释。
 *
 * <h3>🔴 {@code tenantId} 参数来自 {@code TenantContextHolder}，不来自请求参数</h3>
 * 否则 {@code ?tenantId=0} 就成了「看全平台所有机构的自建品类」。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCategoryMapper extends BaseMapperX<QlzgCategoryDO> {

    /**
     * 列出当前机构可见的品类（平台预置 + 自建）
     *
     * @param tenantId      当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     * @param onlyEnabled   true 则只返回启用的（立项下拉用）；false 返回全部（品类管理页用）
     */
    default List<QlzgCategoryDO> selectVisibleList(Long tenantId, boolean onlyEnabled) {
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgCategoryDO>()
                // 🔴 平台预置行的 tenant_id 恒为 0，见 QlzgCategoryDO.TENANT_ID_PLATFORM
                .in(QlzgCategoryDO::getTenantId, Arrays.asList(QlzgCategoryDO.TENANT_ID_PLATFORM, tenantId))
                .eq(onlyEnabled, QlzgCategoryDO::getStatus, QlzgCategoryDO.STATUS_ENABLE)
                .orderByAsc(QlzgCategoryDO::getParentCode)
                .orderByAsc(QlzgCategoryDO::getId)));
    }

    /**
     * 按品类码取当前机构可见的那一行
     *
     * <p>🔴 {@code uk_category_code} <b>全局唯一且不含 tenant_id</b> ——
     * 五张表用裸 varchar 引用它，码空间必须全局唯一，否则
     * {@code category_code = 'X'} 在跨表 join 时是歧义的。
     * 所以这里最多只会命中一行，{@code tenant_id IN (0, 当前)} 只是权限过滤，不是消歧。
     *
     * @return 不存在或不属于本机构时返回 null（调用方落 {@code CATEGORY_NOT_EXISTS}）
     */
    default QlzgCategoryDO selectVisibleByCode(Long tenantId, String categoryCode) {
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgCategoryDO>()
                .in(QlzgCategoryDO::getTenantId, Arrays.asList(QlzgCategoryDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgCategoryDO::getCategoryCode, categoryCode)));
    }

}
