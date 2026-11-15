package cn.enlev.ainb.module.qlzg.dal.dataobject.org;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 评估机构资信 DO —— {@code qlzg_org}，一租户<b>一行</b>（{@code uk_tenant}）
 *
 * <h3>🔴 「查不到行」是<b>正常状态</b>，不是缺陷</h3>
 * I5 之前全仓没有任何代码写过这张表（连 DO 都没有），所以库里现在<b>一行也没有</b>。
 * 读法一律是「查不到就是没配」，见 {@code QlzgOrgMapper#selectByTenantId}。
 * 🔴 <b>不要</b>为了「让页面有个东西显示」而在启动期给每个租户自动插一行：
 * {@code G-01}（证券业务备案）与 {@code G-03}（资质有效期）两道闸扫的正是这张表，
 * 一批全 NULL 的行会让它们把每个机构都判成「查不到资质」，
 * 而那是<b>恒红的闸</b> —— 一个恒红的闸会被下一个人直接关掉，连同它守的那条法规一起。
 *
 * <h3>🔴 三个 json 列必须有 {@code autoResultMap = true} + {@code JacksonTypeHandler}</h3>
 * 本类此前是全模块 21 个 DO 里<b>唯一</b>漏掉这两样的（其余 20 个都写着），
 * 而漏掉的失效方向不是「读不到」是「读就炸」：没有 typeHandler 时 MyBatis 按 JDBC 列类型
 * 选 {@code StringTypeHandler}，把一段 JSON 文本往 {@code List<String>} 字段上塞，
 * 抛 {@code IllegalArgumentException}。今天不发作只因为 {@code qlzg_org} <b>一行都没有</b>
 * （见上面「查不到行是正常状态」那一段）—— 第一份种子数据一进去，
 * 读它的 {@code QlzgRuleFactLoader}（R04 要 {@code reportNoPattern}）就会连带炸掉整个复核。
 *
 * <h3>⚠️ 三个 json 列按本仓惯例保真存原文（{@code String}）还是类型化？</h3>
 * {@link #securitiesFilingScope} 与 {@link #styleProfile} 是 {@code List}/{@code Map}，
 * 因为它们的<b>写入方也在本仓</b>（I5-e 的机构内控配置页），两端一起改，不存在
 * {@code QlzgCategoryDO} 类注释里记的那种「未声明的键被整行覆盖写没」的风险 ——
 * 那一处的危险来自「schema 属于多个迭代、而 DO 只声明了当前迭代需要的字段」。
 * 🔴 {@link #defaultParams} 同理，但它多一条约束：里面存的是<b>参数默认值</b>，
 * 键名与 {@code qlzg_category.param_schema} 的 {@code key} 对齐，
 * 而那份 schema 是平台预置行、机构改不了 —— 所以这里也不存在漂移。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_org", autoResultMap = true)
@KeySequence("qlzg_org_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgOrgDO extends TenantBaseDO {

    private Long id;

    /**
     * 法定代表人
     */
    private String legalPerson;

    /**
     * 统一社会信用代码
     */
    private String unifiedSocialCreditCode;

    /**
     * 住所
     */
    private String address;

    /**
     * 评估资格证书编号
     */
    private String qualificationNo;

    /**
     * 资格等级
     */
    private String qualificationLevel;

    /**
     * 资格有效期至
     *
     * <p>🔴 {@code G-03} 的判据是这一列，而「过期」必须按<b>报告日</b>判、不按当前日判：
     * 出稿时有效、复核时已过期是真实场景（一份报告从建到定稿可以跨月），
     * 按当前日判的结果是「补做一次复核，报告就从合格变成不合格」，
     * 而报告本身一个字都没改
     */
    private LocalDate qualificationValidUntil;

    /**
     * 证券评估业务备案编号，{@code G-01} 的判据
     */
    private String securitiesFilingNo;

    /**
     * 备案日期
     */
    private LocalDate securitiesFilingDate;

    /**
     * 备案范围（可从事的证券业务类型）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> securitiesFilingScope;

    /**
     * 机构 logo 文件编号，→ {@code infra_file.id}
     */
    private Long logoFileId;

    /**
     * 公章图片文件编号
     *
     * <p>⚠️ I30 签章模块才会真用它；M0 成文<b>刻意不给</b>签章图数据
     * （见 {@code QlzgReportRenderModel} 类注释），所以这一列现在填了也不上纸
     */
    private Long sealFileId;

    /**
     * 文风画像（成文期用）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> styleProfile;

    /**
     * 机构级参数默认值，键名对齐 {@code qlzg_category.param_schema} 的 {@code key}
     *
     * <p>⚠️ 它是§11.3.1 四维回退里<b>机构</b>那一级，优先级低于项目级、高于品类级
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> defaultParams;

    /**
     * 🔴 报告编号制度的<b>正则原文</b>（脚本 22 补的列），R04 的 {@code reportNoMatchesPattern} 判据来源
     *
     * <p>🔴 空（{@code NULL} 或空白）= 本机构<b>没有声明编号制度</b>，
     * 此时那半个判据<b>不判</b>（恒为真）。语义是「没有制度可判」，
     * <b>不是</b>「判过了没问题」—— 所以 R04 的 {@code description} 里写明了这一点
     * （脚本 22 第 4 节），否则界面上的「R04 通过」会被读成一次格式核过，
     * 而它承诺的恰恰是「报告编号」这种一眼能看出真假的东西。
     *
     * <p>🔴 存的是<b>正则</b>不是通配符，且它是<b>机构可写的数据</b>，会被拿去
     * {@code Pattern.compile}。编译不过必须在<b>保存时</b>就报错（I5-e 的配置校验），
     * 不能留到复核运行时 —— 运行时报错的话，一次「改编号制度」会变成
     * 「全机构的报告都定不了稿」，而报错指着复核引擎、不指着那个正则。
     *
     * <p>⚠️ 匹配口径是<b>整串</b>（{@code Pattern#matches}），不是「找得到一段」：
     * 用 {@code find()} 的话，机构写 {@code ^RP} 想约束前缀，
     * 而 {@code RP2026-垃圾后缀} 也会通过 —— 一条看起来在生效、实际拦不住任何东西的校验
     */
    private String reportNoPattern;

}
