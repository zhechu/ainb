package cn.enlev.ainb.module.qlzg.dal.dataobject.client;

import cn.enlev.ainb.framework.mybatis.core.type.EncryptTypeHandler;
import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgClientTypeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Map;

/**
 * 委托方 DO —— {@code qlzg_client}
 *
 * <h3>🔴 两个个人信息列走列级加密，且<b>不进日志</b></h3>
 * {@link #idCardNo} 与 {@link #contactMobile} 用 {@link EncryptTypeHandler}（AES，
 * 密钥取 {@code mybatis-plus.encryptor.password}）。《个人信息保护法》的要求，
 * 方案 §10.2 在 DDL 的列注释里也点名了。
 *
 * <p>⚠️ 加密只挡「库被单独拿走」这一种泄露（例如 SQL dump 外流 ——
 * 本仓 prod 口令确实进过 git 历史，所以这不是假想威胁）。
 * 🔴 它<b>挡不住</b>密钥也在库里的情形：{@code mybatis-plus.encryptor.password} 目前硬编码在
 * 入库的 {@code enlev-server} 那份 {@code application.yaml} 里，拿到仓库就等于拿到密钥。
 * 真正的收口要把密钥挪到环境变量并轮换，而轮换意味着存量密文要重加密 ——
 * 那是一次数据迁移，不是改一行配置，所以留待单独处置（见 I1 的交付说明）。
 *
 * <p>🔴 加密列<b>不能做模糊查询</b>：AES 之后密文没有前缀关系。
 * hutool 的 {@code SecureUtil.aes} 是确定性的，所以「等值查」可以做（把查询值也加密一遍再比），
 * 但 I1 刻意不提供按身份证号 / 手机号搜索 —— 委托方检索走 {@link #clientName} 与
 * {@link #unifiedSocialCreditCode}（后者不是个人信息）就够了。
 * 要加等值查也必须显式加密查询值，<b>不能</b>指望 MyBatis 的 typeHandler 在 WHERE 上生效
 * （它只在参数绑定时生效，而 {@code LambdaQueryWrapperX} 的 {@code like} 会绕过它）。
 *
 * <h3>🔴 刻意不建唯一键，重名由服务层判</h3>
 * 委托方是会被<b>合并 / 作废</b>的主数据。唯一键撞上 {@code @TableLogic} 之后，
 * 「删掉再重建同名客户」会永远失败 —— 软删的旧行还占着唯一键，
 * 而用户看到的报错是「已存在」，界面上却查不到那条（它被逻辑删除过滤掉了）。
 * 所以判重放在 {@code QlzgClientServiceImpl}（抛 {@code CLIENT_NAME_DUPLICATE}），
 * 库里只留一个普通索引 {@code idx_tenant_name}。
 *
 * <h3>🔴 {@link #extJson} 是这四个宿主 DO 里那份说明的<b>正本</b></h3>
 * 「为什么它能存在」「为什么字段名与 VO 不同名」「历史数据怎么回填」三件事
 * 都写在那个字段的注释里，另外三个 DO 只指过来，不各写一份 ——
 * 四份拷贝一定会漂，而漂的方向是「某一个宿主的扩展字段悄悄多了一条能力」。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_client", autoResultMap = true)
@KeySequence("qlzg_client_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgClientDO extends TenantBaseDO {

    private Long id;

    /**
     * 委托方名称
     */
    private String clientName;

    /**
     * 委托方类型，枚举 {@link QlzgClientTypeEnum}
     *
     * <p>🔴 {@code COURT} 与 {@code GOVERNMENT} 是两个值不是一个：
     * 司法鉴定的执业口径不同（承诺书措辞、资料清单里的裁定书项、查勘时间的可质询性），
     * 而 {@code ext_json} 里的机构自定义字段规则引擎永远读不到，
     * 所以「司法项目必须做某件事」这类规则只能落在静态列上。
     */
    private String clientType;

    /**
     * 统一社会信用代码（企业类型）。不是个人信息，可明文检索
     */
    private String unifiedSocialCreditCode;

    /**
     * 🔴 身份证号，列级加密存。见类注释
     */
    @TableField(typeHandler = EncryptTypeHandler.class)
    private String idCardNo;

    /**
     * 联系人姓名
     */
    private String contactName;

    /**
     * 🔴 联系电话，列级加密存。见类注释
     */
    @TableField(typeHandler = EncryptTypeHandler.class)
    private String contactMobile;

    /**
     * 联系地址
     */
    private String address;

    /**
     * 是否同为报告使用人
     *
     * <p>→ R21「委托人及使用人非空」。报告首部要写「委托方」与「报告使用人」两栏，
     * 实务中两者常常是同一个主体，这一列就是为了让报告不用重复填一遍。
     */
    private Boolean isReportUser;

    /**
     * 备注
     */
    private String remark;

    /**
     * 机构自定义扩展字段，事实源 {@code qlzg_field_def}
     *
     * <h3>🔴 三个「永远」，是这一列全部的安全性所在</h3>
     * <b>永远不进投影</b>（{@code qlzg_subject_index} 只装品类属性）、
     * <b>永远不被规则读</b>（R01–R48 的 {@code expr} 里出现 {@code ext.} 前缀就在启动期炸，
     * I29-c 的断言守着）、<b>永远不参与报告正文的取数</b>。
     * 三条合起来的意思是：机构加一个字段<b>不可能</b>改变任何一份已出报告的结论 ——
     * 这正是 §11.20 敢把「加字段不发版」这个能力放出去的前提。
     * 少掉任何一条，「机构自己改一个配置就能让复核规则改判」就成立了，
     * 而那种改判在报告上<b>不留痕迹</b>。
     *
     * <h3>🔴 字段名是 {@code extJson}，而请求 VO 上叫 {@code ext}</h3>
     * 两边<b>刻意不同名</b>，为的是让 {@code BeanUtils.toBean(reqVO, XxxDO.class)}
     * 复制不过去。hutool 的 {@code BeanUtil.toBean} 遇到类型不匹配<b>不会跳过，而是尝试转换</b>
     * （{@code String → List} 会按逗号切），而这里两边都是 {@code Map} ——
     * 也就是说一旦同名，前端传来的裸 Map 会<b>原样落库</b>，
     * 绕过 {@code QlzgExtFieldValidator} 的每一项检查，且<b>不报任何错</b>。
     * 不同名的话那次复制在编译期就不存在，比任何注释都可靠。
     * 同一招已经用在 {@code optionsJson↔options} 与 {@code validateJson↔validateRule} 上。
     *
     * <h3>🔴 {@code ext_json} 列在 I0 就建好了</h3>
     * §10.10 纪律 5：写在 CREATE TABLE 里，不等 I29 用 ALTER 加。
     * 事后给一张已上线的表加 JSON 列，要同时处理「既有行的默认值」与
     * 「历史报告要不要回填」，而后者在 §11.20.5 的生命周期表里<b>没有答案</b>。
     * 现在的答案是：必填项在<b>下一次被编辑时</b>补齐 —— 扩展字段区块就渲染在宿主表单里，
     * 所以「动过这一行」与「补过这一行」是同一次提交，不需要单独的回填作业。
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> extJson;

}
