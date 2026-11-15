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

/**
 * 机构评估人员执业档案 DO —— {@code qlzg_org_appraiser}
 *
 * <h3>🔴 这张表在库里从脚本 03 建好之后就一直没有 Java 侧，本类是第一份</h3>
 * 建表语句写在 {@code 2026-10-30-qlzg-03-core-tables.sql}，而全仓<b>每一处</b>提到它的地方
 * 都只是注释（{@code QlzgProjectDO#appraiserUserIds}：「那是 I1 之后 {@code qlzg_org_appraiser}
 * 落地时才能判的」）。后果是「法定评估须两名持证评估师」（法第 28 条 → 闸 G-02）
 * 与「证书到期」（→ R13 BLOCK）两道判定<b>都没有数据来源</b>：
 * {@code qlzg_project.appraiser_user_ids} 只存 id，判不出谁持证、证到哪天。
 *
 * <h3>🔴 「查不到行」是<b>正常状态</b>，与 {@link QlzgOrgDO} 同一条纪律</h3>
 * 读法一律是「查不到就是这个人没有执业档案」。🔴 <b>不要</b>加一个
 * 「查不到就建一行」的 {@code getOrCreate}：那会给每个用户造一条
 * {@code cert_type} / {@code cert_no} 全 NULL 的档案，而 G-02 与 R13 扫的正是这两列 ——
 * 一批全 NULL 的行会让它们把每个人都判成「不持证」，那是<b>恒红的闸</b>，
 * 而一个恒红的闸会被下一个人直接关掉，连同它守的那条法规一起。
 *
 * <h3>🔴 {@code uk_tenant_user} 决定一个用户在一个机构里只有一行</h3>
 * 所以「按 userId 查」不需要分页、也不会有多条。本类的 {@code user_id}
 * <b>不复制</b>姓名与手机（建表注释原话），姓名一律回 {@code system_users} 取 ——
 * 复制一份的后果是「改了用户名，报告上还是旧名字」，而报告要归档 30 年。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_org_appraiser", autoResultMap = true)
@KeySequence("qlzg_org_appraiser_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgOrgAppraiserDO extends TenantBaseDO {

    private Long id;

    /**
     * 关联 {@code system_users.id}，🔴 不复制姓名 / 手机
     */
    private Long userId;

    /**
     * 所属机构，→ {@code qlzg_org.id}
     */
    private Long orgId;

    /**
     * 🔴 执业资格类型：{@code APPRAISER} 评估师 / {@code PROFESSIONAL} 评估专业人员 /
     * {@code REAL_ESTATE_APPRAISER} 房地产估价师
     *
     * <p>法第 28 条：法定评估须两名「评估师」，不是「评估专业人员」→ 闸 {@code G-02}。
     * ⚠️ 取值集合<b>没有枚举类</b>：建表注释里写死了这三个码，
     * 而 I1 之后落地判定时要一并建枚举，不要在这里先猜一个
     */
    private String certType;

    /**
     * 证书编号
     *
     * <p>⚠️ 它就是报告「注册房地产估价师」表里的<b>注册号</b>那一列
     * （参照件 {@code result.txt:611-615}）。可空，而空的话那一格印 {@code 【缺值】}
     */
    private String certNo;

    /**
     * 🔴 证书有效期，到期 → R13 BLOCK
     *
     * <p>⚠️ 与 {@link QlzgOrgDO#getQualificationValidUntil()} 同一条口径：
     * 「过期」必须按<b>报告日</b>判、不按当前日判（一份报告从建到定稿可以跨月）
     */
    private LocalDate certValidUntil;

    /**
     * 证书扫描件，弱引用 {@code infra_file.id}
     */
    private Long certFileId;

    /**
     * 签名图片（图片签章用）
     *
     * <p>🔴 同 {@code qlzg_org.seal_file_id}，<b>必须走鉴权代理</b>，
     * 不能把对象存储直链写进报告。⚠️ I30 签章模块才会真用它；
     * 成文期那张表的「签名」列<b>刻意留空</b>（手写签名位），见
     * {@code QlzgReportTableBuilder#appraiserSignTable} 的注释
     */
    private Long signatureFileId;

    /**
     * 专业领域（房地产 / 土地 / 资产 / 企业价值 / 矿业权 …）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<String> specialties;

    /**
     * 🔴 <b>冗余计算列</b> = ({@code cert_type = APPRAISER AND cert_valid_until > 今天})，
     * 供闸 {@code G-02} 单条 SQL 判定
     *
     * <p>🔴 由 {@code cert_type} / {@code cert_valid_until} 的<b>写入路径</b>同步维护，
     * <b>业务代码不得直接写</b>。直接写的后果是它与那两列静默分叉：
     * 一个证已过期的评估师仍然被 G-02 算成「能签法定评估」，
     * 而 G-02 是<b>过</b>的、R13 是<b>过</b>的（各自只看自己那一列），
     * 于是一份由过期证书签署的法定评估报告定稿成功，全程无异常。
     * <p>⚠️ 它按<b>今天</b>算，所以「昨天能签、今天不能」这件事要靠每日任务翻，
     * 不是靠读的时候判 —— 这条与上面 {@link #certValidUntil} 的「按报告日判」
     * 是两件不同的事：那一列判<b>报告</b>，这一列判<b>此刻能不能接活</b>
     */
    private Integer canSignStatutory;

    /**
     * 在三级审核里能担任的最高级别：1 评估师 / 2 部门负责人 / 3 技术负责人
     */
    private Integer reviewLevel;

}
