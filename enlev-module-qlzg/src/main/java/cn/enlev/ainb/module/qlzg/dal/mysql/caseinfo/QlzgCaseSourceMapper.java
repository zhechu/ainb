package cn.enlev.ainb.module.qlzg.dal.mysql.caseinfo;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;

/**
 * 案例数据来源 Mapper
 *
 * <h3>🔴 读方法自己关租户拦截，不要求调用方关 —— 与 {@code QlzgCategoryMapper} 同一条纪律</h3>
 * 本表有两类行：{@code tenant_id = 0} 的平台预置（平台统一签约的第三方 API）与机构自建。
 * 一个机构必须同时看得见这两类，所以查询条件是 {@code tenant_id IN (0, 当前租户)}。
 *
 * <p>而租户拦截器会在<b>外层再拼一个</b> {@code tenant_id = 当前租户}，
 * 与 {@code IN} 取交集之后，{@code tenant_id = 0} 的平台行就被过滤掉了 ——
 * 🔴 而且<b>不报错</b>：接口返回 200、列表为空，表现是
 * 「导入向导里的『数据源』下拉框是空的，一条也选不了」。
 * 这类现象没人会怀疑到租户拦截器上。
 *
 * <p>处置是 {@link TenantUtils#executeIgnore}，🔴 写在<b>本 Mapper 的 default 方法里</b>
 * 而不是 Service 里：写在 Service 里的话，第二个调用方（Excel 导入按码找数据源）、
 * 第三个（I4 成文时取署名文本）忘了包一层就会得到上面那个空列表，而两处代码看起来完全一样。
 * 放在 Mapper 里，「忘记关」这件事在结构上就不可能发生。
 *
 * <h3>🔴 写方法<b>不</b>关拦截</h3>
 * 机构自建的数据源必须落在自己的 {@code tenant_id} 上。理由见 {@link QlzgCaseSourceDO} 的类注释。
 *
 * <h3>🔴 {@code tenantId} 参数来自 {@code TenantContextHolder}，不来自请求参数</h3>
 * 否则 {@code ?tenantId=0} 就成了「看全平台所有机构自建的数据源」——
 * 那里面可能有别家机构与数据商谈下来的授权范围（{@code license_scope}）。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgCaseSourceMapper extends BaseMapperX<QlzgCaseSourceDO> {

    /**
     * 列出当前机构可见的数据源（平台预置 + 自建），按 id 升序
     *
     * <p>🔴 <b>不过滤 {@code status}</b>。导入向导要的是「启用的」，
     * 而案例详情页要的是「启用的 + 停用的」（已停用的数据源，
     * <b>历史案例的出处仍然要显示</b> —— 停用只是不允许新案例挂上来）。
     * 两个需求都真实存在，所以由调用方在拿到结果后自己过滤。
     * 加一个 {@code onlyEnabled} 参数的话，迟早有人把 {@code false} 的结果
     * 直接喂给导入向导，于是「这个数据源已经停了、导入时却还能选」。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     */
    default List<QlzgCaseSourceDO> selectVisibleList(Long tenantId) {
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgCaseSourceDO>()
                // 🔴 平台预置行的 tenant_id 恒为 0，见 QlzgCaseSourceDO.TENANT_ID_PLATFORM
                .in(QlzgCaseSourceDO::getTenantId,
                        Arrays.asList(QlzgCaseSourceDO.TENANT_ID_PLATFORM, tenantId))
                .orderByAsc(QlzgCaseSourceDO::getId)));
    }

    /**
     * 按来源码取当前机构可见的那一行（Excel 导入的「数据源」列填的是码，不是 id）
     *
     * <p>🔴 {@code uk_source_code} <b>全局唯一且不含 tenant_id</b> ——
     * 导入模板是<b>跨环境流转</b>的（甲方发给乙方、总部发给分公司），
     * 模板里只能写码；而 id 在每个环境都不一样。
     * 码空间必须全局唯一，否则 {@code source_code = 'ALI_AUCTION'} 在跨表引用时是歧义的。
     * 所以这里最多只会命中一行，{@code tenant_id IN (0, 当前)} 只是权限过滤，不是消歧。
     *
     * @return 不存在或不属于本机构时返回 {@code null}（调用方落 {@code CASE_SOURCE_NOT_EXISTS}）
     */
    default QlzgCaseSourceDO selectVisibleByCode(Long tenantId, String sourceCode) {
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgCaseSourceDO>()
                .in(QlzgCaseSourceDO::getTenantId,
                        Arrays.asList(QlzgCaseSourceDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgCaseSourceDO::getSourceCode, sourceCode)));
    }

    /**
     * 按 id 取行，<b>只看「平台预置 + 本机构」</b>
     *
     * <p>🔴 与 {@code QlzgFieldDefMapper#selectByIdAcrossTenants} 不同：
     * 那一侧需要一个跨租户读来区分「这是平台的行、机构不能改」与「这行不存在」，
     * 因为两者的报错文案不一样（前者要说清「平台字段不可改」并带上字段名）。
     * 本表<b>不需要</b>这个区分：数据源是可改的（机构自建的那部分），
     * 而平台预置行的保护由 {@code status} 与业务规则承担，不由「查不到」承担。
     * 所以这里就用普通的可见性口径，少一个跨租户读就少一处误用的可能。
     *
     * @return 不存在或不属于本机构时返回 {@code null}
     */
    default QlzgCaseSourceDO selectVisibleById(Long tenantId, Long id) {
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgCaseSourceDO>()
                .in(QlzgCaseSourceDO::getTenantId,
                        Arrays.asList(QlzgCaseSourceDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgCaseSourceDO::getId, id)));
    }

    /**
     * 来源码查重：全平台范围内这个码已经被占用了几次
     *
     * <p>🔴 <b>跨租户</b>数，不带 {@code tenant_id IN (0, 当前)} 这个可见性条件 ——
     * {@code uk_source_code} 的唯一键<b>本身就不含 tenant_id</b>，
     * 所以「B 机构已经占了 {@code ALI_AUCTION}」这件事对 A 机构的新建<b>就是</b>冲突。
     * 带可见性条件的后果是：A 建的时候查重通过、INSERT 撞唯一键抛
     * {@code DuplicateKeyException}，用户看到的是一句「系统异常」而不是
     * 「这个来源码已经被占用了，换一个」。
     *
     * <p>⚠️ 这确实泄露了「某个来源码在别的机构存在」这一位信息。
     * 取舍是接受的：来源码是<b>业务约定的公开词表</b>（{@code ALI_AUCTION} /
     * {@code JD_AUCTION} / {@code DEALSTATS_API}），不是秘密；
     * 而不给一句能懂的报错，代价是用户以为系统坏了。
     *
     * <p>🔴 返回<b>计数</b>而不是那行记录：调用方要问的只是「占了没有」，
     * 而 {@code selectOne} 撞上两行会抛 {@code TooManyResultsException}。
     *
     * @param sourceCode 来源码
     * @param excludeId  修改时排除自己，新增时传 {@code null}
     */
    default Long countBySourceCode(String sourceCode, Long excludeId) {
        if (!StringUtils.hasText(sourceCode)) {
            return 0L;
        }
        return TenantUtils.executeIgnore(() -> {
            LambdaQueryWrapperX<QlzgCaseSourceDO> wrapper = new LambdaQueryWrapperX<QlzgCaseSourceDO>()
                    .eq(QlzgCaseSourceDO::getSourceCode, sourceCode);
            // 🔴 带 condition 的 ne 没有被 LambdaQueryWrapperX 重写，返回的是父类型，
            //    链式写法会在赋值处编译不过 —— 写成独立语句，原地改的是同一个 wrapper
            wrapper.ne(excludeId != null, QlzgCaseSourceDO::getId, excludeId);
            return selectCount(wrapper);
        });
    }

}
