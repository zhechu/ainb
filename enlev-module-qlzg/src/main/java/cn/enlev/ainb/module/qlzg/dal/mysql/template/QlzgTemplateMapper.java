package cn.enlev.ainb.module.qlzg.dal.mysql.template;

import cn.enlev.ainb.framework.mybatis.core.mapper.BaseMapperX;
import cn.enlev.ainb.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateDO;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 报告模板 Mapper
 *
 * <h3>🔴 读方法自己关租户拦截，与 {@code QlzgCaseSourceMapper} 同一条纪律</h3>
 * 本表有两类行：{@code tenant_id = 0} 的平台公共模板（§11.17.4 那两个预置模板）
 * 与机构自建模板。一个机构必须<b>同时</b>看得见这两类 ——
 * 「复制一个公共模板改成自己的版式」是 §11.17.10 明确保留的路径
 * （🔴 <b>复制，不继承</b>）。
 *
 * <p>🔴 处置写在<b>本 Mapper 的 default 方法里</b>而不是 Service 里，
 * 理由与 {@code QlzgCaseSourceMapper} 逐字相同：
 * 写在 Service 里的话，第二个调用方（成文时按 {@code template_version_id}
 * 反查模板名）忘了包一层就会得到 {@code null}，
 * 而两处代码看起来完全一样。放在 Mapper 里，
 * 「忘记关」这件事在结构上就不可能发生。
 *
 * <h3>🔴🔴 <b>发布</b>走 {@code updateById(entity)}，不走 {@code LambdaUpdateWrapper}</h3>
 * 发布要一次写十来列，其中 {@code field_mapping} / {@code clause_bound_sections}
 * / {@code supports_mode} / {@code placeholder_closure_detail} 四列都挂着
 * {@code JacksonTypeHandler}，而 wrapper 的 {@code set()} 默认不带 typeHandler 映射 ——
 * 一个 {@code Map} 会被当普通参数绑进去，写进 {@code json} 列的是它的
 * {@code toString}（{@code {a=1}}），MySQL 会<b>拒掉</b>它。
 * 这一种是<b>会报错</b>的，所以是本 Mapper 两个通道里较好的那种；
 * 另一种（{@code updateById} 时四态值被 ALWAYS 策略清空）在
 * {@code QlzgReportFieldMapper} 的类注释里。
 *
 * <p>🔴 所以本 Mapper <b>不封装</b> {@code publish(...)}：
 * 一个把 JSON 列写坏的封装比没有封装更糟，
 * 因为它把「这里有个 typeHandler 的坑」这件事从调用方眼前藏起来了。
 * 唯一的写方法是 {@link #incrementUsageCount}（一个 {@code int} 列，wrapper 安全）。
 *
 * @author 走进新时代
 */
@Mapper
public interface QlzgTemplateMapper extends BaseMapperX<QlzgTemplateDO> {

    /**
     * 列出当前机构<b>可见</b>的模板（平台公共 + 自建），按 {@code id} 升序
     *
     * <p>🔴 <b>不过滤</b> {@code is_published}。两个消费者要的口径相反：
     * <ul>
     * <li>模板管理页要<b>全部</b>（草稿也得看得见，否则「我昨天建的那个哪去了」）；</li>
     * <li>成文时的模板选择器只要<b>已发布</b>的
     *     （{@code TEMPLATE_NOT_PUBLISHED}：未发布的模板不能用来出报告）。</li>
     * </ul>
     * 🔴 刻意<b>不</b>加 {@code onlyPublished} 参数，理由与
     * {@code QlzgCaseSourceMapper#selectVisibleList} 的 {@code onlyEnabled} 相同：
     * 加了迟早有人把 {@code false} 的结果喂给选择器，
     * 于是「一个还没发布的模板能被用来出报告」——
     * 而它连闸 B 都没过，渲染出来会印着 {@code {{x}}}。
     * 由调用方拿到结果后自己过滤，那一句 {@code filter} 在代码里是看得见的。
     *
     * @param tenantId 当前租户编号，取自 {@code TenantContextHolder.getRequiredTenantId()}
     */
    default List<QlzgTemplateDO> selectVisibleList(Long tenantId) {
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgTemplateDO>()
                .in(QlzgTemplateDO::getTenantId,
                        Arrays.asList(QlzgTemplateDO.TENANT_ID_PLATFORM, tenantId))
                .orderByAsc(QlzgTemplateDO::getId)));
    }

    /**
     * 一个品类下当前机构可见的模板 —— 走 {@code idx_category_published}
     *
     * <p>🔴 成文时的模板选择器用这一条，不用 {@link #selectVisibleList}：
     * 一个机构的模板会越攒越多，而选模板的那一刻<b>只关心当前品类</b>
     * （住宅抵押的模板用在股权评估上是错的，而界面上它们长得一样 ——
     * 都是一份 docx）。
     *
     * <p>🔴 {@code categoryCode} 为 {@code null} 或空时返回<b>空列表</b>，
     * <b>不</b>发一条不带品类条件的查询 —— 那种查询会返回全部模板，
     * 于是「调用方忘了传品类」的表现是「选择器里列出了所有品类的模板」，
     * 而不是一个能看出问题的空列表。
     */
    default List<QlzgTemplateDO> selectVisibleListByCategory(Long tenantId, String categoryCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            return Collections.emptyList();
        }
        return TenantUtils.executeIgnore(() -> selectList(new LambdaQueryWrapperX<QlzgTemplateDO>()
                .in(QlzgTemplateDO::getTenantId,
                        Arrays.asList(QlzgTemplateDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgTemplateDO::getCategoryCode, categoryCode)
                .orderByAsc(QlzgTemplateDO::getId)));
    }

    /**
     * 按编号取当前机构<b>可见</b>的那一行
     *
     * <p>🔴 成文时从 {@code qlzg_report.template_version_id} 反查
     * {@code template_id} 再取模板名，走的是这一条。
     *
     * @return 不存在或不属于本机构（也不是平台公共）时返回 {@code null}，
     *         调用方落 {@code TEMPLATE_NOT_EXISTS}
     */
    default QlzgTemplateDO selectVisibleById(Long tenantId, Long id) {
        if (id == null) {
            return null;
        }
        return TenantUtils.executeIgnore(() -> selectOne(new LambdaQueryWrapperX<QlzgTemplateDO>()
                .in(QlzgTemplateDO::getTenantId,
                        Arrays.asList(QlzgTemplateDO.TENANT_ID_PLATFORM, tenantId))
                .eq(QlzgTemplateDO::getId, id)));
    }

    /**
     * 🔴 命中次数 +1，写成 {@code usage_count = usage_count + 1}
     *
     * <p>🔴 <b>不</b>先读后写：两个评估师同时用同一个模板出报告，
     * 先读后写会丢掉一次。丢的那一次<b>静默</b>，
     * 而 {@code usage_count} 是「哪个模板真的在被用」的唯一数据 ——
     * §20 要靠它决定平台预置模板该往哪个品类补。
     *
     * <p>🔴 与 {@code QlzgPhraseDO#usageCount} 是同一条纪律、同一种写法。
     *
     * <p>🔴🔴 必须 {@code executeIgnore}：平台公共模板那一行是 {@code tenant_id = 0}，
     * 而不关拦截的话 MP 会补上 {@code AND tenant_id = 当前租户} —— UPDATE 命中 <b>0 行</b>、
     * 返回 0、<b>不报错</b>。于是「哪个模板真的在被用」这份数据里，
     * 平台预置的那两个模板恒为 0，而它们恰恰是被用得最多的两个
     * （新机构在能自建模板之前只能用它们）。§20 拿这份数据决定
     * 「该往哪个品类补预置模板」，结论会<b>正好反过来</b>。
     *
     * <p>🔴 关掉拦截之后 {@code ?templateId=} 就成了「给<b>任意</b>机构的模板加一次命中」。
     * 与 {@code QlzgTemplateVersionMapper} 同一条约定：<b>调用方必须先过
     * {@link #selectVisibleById}</b> 建立可见性，本方法自己不做判定。
     */
    default int incrementUsageCount(Long templateId) {
        if (templateId == null) {
            return 0;
        }
        return TenantUtils.executeIgnore(() -> update(null,
                new LambdaUpdateWrapper<QlzgTemplateDO>()
                        .setSql("usage_count = usage_count + 1")
                        .eq(QlzgTemplateDO::getId, templateId)));
    }

    /**
     * 一个品类下有几个模板，供「品类能不能停用」的引用检查用
     *
     * <p>🔴 含平台公共模板（{@code tenant_id = 0}）：
     * 平台为「住宅抵押」预置了两个模板，那两个模板的存在本身就是
     * 「这个品类还在被支持」的证据 —— 只数本机构自建的话，
     * 一个新机构（一个自建模板都没有）能把平台品类停用掉。
     */
    default Long selectCountByCategoryCode(String categoryCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            return 0L;
        }
        return TenantUtils.executeIgnore(() -> selectCount(
                new LambdaQueryWrapperX<QlzgTemplateDO>()
                        .eq(QlzgTemplateDO::getCategoryCode, categoryCode)));
    }

}
