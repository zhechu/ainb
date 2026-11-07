package cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCaseProviderTypeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Map;

/**
 * 案例数据来源 DO —— {@code qlzg_case_source}
 *
 * <h3>🔴 这张表存在的理由是<b>合规</b>，不是元数据</h3>
 * 「案例从哪来」在评估行业是一条能被质询的问题：第三方数据授权合同里
 * 通常明确要求署名（{@link #attributionRequired}），漏了是违约；
 * 公开披露要求附原始来源直链（{@link #originUrlPattern}），漏了是无法核验；
 * 人工录入要求写清录入人，漏了是无从追责。三种漏法都在报告交付之后才被发现，
 * 所以它们必须在<b>成文时自动带出</b>，而不是靠评估师记得。
 * 这条与 R47（手动案例来源披露）、闸 G-10（数据源授权与署名合规）同源。
 *
 * <h3>🔴 {@code tenant_id = 0} 是平台预置行，读取要跨租户</h3>
 * 平台统一签约的第三方 API（如某家数据库订阅）对所有机构可见，
 * 机构自建的数据源只对自己可见。读法与 {@code QlzgCategoryDO} / {@code QlzgFieldDefDO} 同一条纪律：
 * 在 <b>Mapper 的 default 方法里</b>用 {@code TenantUtils.executeIgnore} 包住查询，
 * 条件写成 {@code tenant_id IN (0, 当前租户)}，而当前租户取自
 * {@code TenantContextHolder.getRequiredTenantId()} —— 🔴 <b>绝不能来自请求参数</b>。
 *
 * <p>写方法<b>不</b>关拦截：机构自建数据源必须落在自己的 {@code tenant_id} 上。
 * 也刻意<b>不</b>把本表加进 {@code enlev.tenant.ignore-tables} —— 那个开关是表级的，
 * 一开就同时关掉了 INSERT 时的 {@code tenant_id} 自动填充，
 * 结果是新建的数据源静默写成 {@code tenant_id = 0}，即「全平台可见」。
 *
 * <h3>🔴 {@code source_code} 全局唯一，唯一键不含 {@code tenant_id}</h3>
 * 与 {@code qlzg_category.category_code} 同一个理由：跨表用<b>裸 varchar</b> 引用它
 * （导入模板的「数据源」列填的是码不是 id，因为 id 在每个环境都不一样），
 * 码空间必须全局唯一，否则 {@code source_code = 'X'} 在跨表 join 时是歧义的。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_case_source", autoResultMap = true)
@KeySequence("qlzg_case_source_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgCaseSourceDO extends TenantBaseDO {

    /**
     * 🔴 平台预置数据源的 {@code tenant_id}
     */
    public static final Long TENANT_ID_PLATFORM = 0L;

    /**
     * 状态：启用
     */
    public static final Integer STATUS_ENABLE = 1;

    /**
     * 状态：停用
     */
    public static final Integer STATUS_DISABLE = 0;

    private Long id;

    /**
     * 🔴 全局唯一来源码，如 {@code ALI_AUCTION} / {@code DEALSTATS_API}
     */
    private String sourceCode;

    private String sourceName;

    /**
     * 数据源性质，枚举 {@link QlzgCaseProviderTypeEnum}
     *
     * <p>🔴 与 {@code qlzg_case.source_type}（枚举 {@code QlzgCaseSourceTypeEnum}）
     * <b>不是同一个字段</b>，取值集合也不同：本列有 {@code GOVERNMENT} 而没有 {@code IMPORT}。
     * 两个枚举为什么不能合并，见 {@code QlzgCaseProviderTypeEnum} 的类注释。
     */
    private String sourceType;

    /**
     * 数据接口编号，弱引用 {@code infra_data_interface.id}
     *
     * <p>{@code sourceType = THIRD_PARTY_API} 时非空。
     */
    private Long apiInterfaceId;

    /**
     * 原始来源直链的 URL 模板，如 {@code https://sf.taobao.com/item_detail.htm?id={id}}
     *
     * <p>🔴 这是「附原始来源直链」这个承诺的技术落点：报告里那句
     * 「本案例来源可于 XXX 核验」要能被点开，必须有一个可拼的模板。
     * 只存一个域名首页等于没存 —— 质询时给不出具体那一页。
     */
    private String originUrlPattern;

    /**
     * 🔴 许可方要求的强制署名文本，如
     * {@code Source: DealStats, ⟨year⟩ (Portland, OR: BVR, LLC)}
     *
     * <p>报告附件必须自动带出（→ 闸 G-10 / R47）。
     * 🔴 「自动」是关键：靠评估师记得手写，第一次交付就会漏，而漏的后果是违约，不是不好看。
     * 所以它存的是<b>可直接进报告的成品文本</b>，不是一个需要再加工的字段名。
     */
    private String attributionRequired;

    /**
     * 授权范围与是否禁止转授权，JSON（→ 闸 G-10）
     *
     * <p>🔴 用 {@code Map} 而不是 {@code String} 存原文（与 {@code QlzgCategoryDO} 的五个
     * schema 列口径<b>相反</b>）：那一侧是「一份 schema 会被多个迭代各自读几个键」，
     * 类型化映射会让未声明的键被 {@code updateById} 写没；
     * 本列只有一个消费方（闸 G-10 判「能不能转授权」），键集合固定且属于同一个迭代，
     * 类型化不会丢东西，而 {@code Map} 让判定时不必再解析一次字符串。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> licenseScope;

    /**
     * 更新频率，如 {@code DAILY} / {@code MONTHLY} / {@code ON_DEMAND}
     *
     * <p>🔴 它参与「案例时点窗」的可信度判断：一个月更一次的数据源，
     * 拿它今天的记录去支撑一个上月的成交时点，中间可能已经改版。
     * 但本迭代只存不判 —— 判定规则要先有真实的更新失败数据才写得准。
     */
    private String updateFrequency;

    /**
     * 状态：{@link #STATUS_ENABLE} / {@link #STATUS_DISABLE}
     *
     * <p>🔴 停用<b>不</b>删行：已经引用了这个数据源的历史案例仍然要能显示出处。
     * 停用只是「不再允许新案例挂上来」。
     */
    private Integer status;

}
