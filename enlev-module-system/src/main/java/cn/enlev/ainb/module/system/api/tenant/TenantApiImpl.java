package cn.enlev.ainb.module.system.api.tenant;

import cn.enlev.ainb.framework.common.biz.system.tenant.TenantCommonApi;
import cn.enlev.ainb.module.system.dal.dataobject.tenant.TenantDO;
import cn.enlev.ainb.module.system.service.tenant.TenantService;
import org.springframework.stereotype.Service;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * 多租户的 API 实现类
 *
 * @author 芋道源码
 */
@Service
public class TenantApiImpl implements TenantCommonApi, TenantApi {

    @Resource
    private TenantService tenantService;

    @Override
    public List<Long> getTenantIdList() {
        return tenantService.getTenantIdList();
    }

    @Override
    public void validateTenant(Long id) {
        tenantService.validTenant(id);
    }

    @Override
    public String getTenantName(Long id) {
        if (id == null) {
            return null;
        }
        // 🔴 不用 validTenant：它取不到就抛 TENANT_NOT_EXISTS，
        //    而这里的契约是「取不到返回 null」（见 TenantApi#getTenantName）
        TenantDO tenant = tenantService.getTenant(id);
        return tenant == null ? null : tenant.getName();
    }

}
