package cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 机构级复核配置 DO —— {@code qlzg_org_review_config}（三级配置的<b>第 ①</b> 级）
 *
 * <h3>🔴 本 DO 在 I4 出现，只因为报告创建要解析三级配置</h3>
 * {@code review_mode_effective} = 机构 → 项目 → 报告，报告创建时解析一次、之后永不变
 * （§11.9.2.3）。I4 要写这一列，就必须能读到第 ① 级。
 * 🔴 <b>写路径（配置页 + {@code qlzg:review:config} 权限点）是 I5 的交付物</b>，
 * 所以 I4 期本表<b>没有行</b>，第 ① 级恒为「没配置」→
 * 回落 {@link QlzgReviewModeEnum#PLATFORM_DEFAULT}。
 * 这不是空转：I5 上线配置页之后，本 DO 与它的 Mapper 立刻就有数据可读，
 * 而<b>报告创建那一侧不需要再改一行</b>。
 *
 * <p>🔴 反过来说，如果 I4 因为「表是空的」就跳过第 ① 级、只解析项目与报告两级，
 * 那么 I5 那个做配置页的人<b>必须记得</b>回头改报告创建 ——
 * 而他不会记得，因为报告创建那时已经跑通、测试全绿。
 * 表现是：机构把档位配成 ENFORCE，报告却仍按 ADVISORY 放行，
 * {@code gate_c_bypassed} 写着 1，两处都返回 200。
 * 这正是增量脚本 15 那句「义务要写成方法而不是注释」的同一类事故。
 *
 * <h3>⚠️ 脚本 05 说本表「归 core，不归 review」，那说的是<b>建表脚本的归组</b></h3>
 * 本表的 DDL 与 {@code qlzg_review_waiver} 都在 {@code qlzg-05-review-standard.sql} 里，
 * 而脚本头部把它们划给 core，理由是「必须在复核模块不存在时也活着」。
 * 🔴 那是<b>脚本编号</b>层面的归属，不是 Java 包层面的：
 * 本模块的包是按<b>领域</b>分的（{@code reviewrule} 里已经住着 {@code QlzgReviewRuleDO}），
 * 没有也不该有一个叫 {@code core} 的包。别按脚本里那句话把本文件搬走。
 *
 * <h3>🔴 平台默认是 ADVISORY，<b>不是</b> ENFORCE</h3>
 * 脚本 05 的表头注释写明了理由：出厂默认不该是最严的那一档 ——
 * 默认 ENFORCE 意味着每一个新客户的第一份报告都可能被一条他自己从没配过的规则拦住，
 * 而他的第一反应不会是「这工具真严谨」，而是「这工具挡我的路」。
 * 🔴 售前提案里推荐 ENFORCE，但那是<b>建议</b>，不是默认。
 *
 * @author 走进新时代
 */
@TableName(value = "qlzg_org_review_config", autoResultMap = true)
@KeySequence("qlzg_org_review_config_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgOrgReviewConfigDO extends TenantBaseDO {

    private Long id;

    /**
     * 机构编号，→ {@code qlzg_org.id}，{@code uk_org} 保证<b>每机构一行</b>
     *
     * <p>🔴 本模块<b>没有</b> {@code QlzgOrgDO}（机构由 {@code system_tenant} 承载），
     * 所以读取<b>不按本列</b>过滤，而是走租户拦截器 —— 当前部署形态是一租户一机构，
     * 两种读法等价。
     * ⚠️ 若将来一个租户下挂多个机构，{@code selectOne} 会抛
     * 「One record is expected, but the query result is multiple records」。
     * 🔴 那是<b>好的</b>失败方式（响亮、指着本列），
     * 所以这里刻意不做「取第一行」的兜底 —— 兜底会把「读到了另一个机构的档位」
     * 变成静默的错答案，而两家的档位可以是相反的（一家 ENFORCE、一家 OFF）。
     */
    private Long orgId;

    /**
     * 🔴 机构级复核档位，取值为 {@link QlzgReviewModeEnum} 的三档之一，
     * {@code NOT NULL DEFAULT 'ADVISORY'}
     *
     * <p>🔴 改动权限点是 {@code qlzg:review:config}，且<b>只有技术负责人能改，
     * 不是租户管理员</b>（I5 落地）。理由是《资产评估法》下程序义务人是评估机构，
     * 而关闭机器复核是一个<b>执业判断</b>，不该由管账号的人做。
     */
    private String reviewMode;

    /**
     * 🔴 首次配置时弹「法定评估的程序义务人是评估机构，关闭机器复核不影响该义务」
     * 告知的时间
     *
     * <p>🔴 V5 <b>撤掉了</b> V4 的硬锁（「{@code is_statutory=1} 时强制 ENFORCE，
     * 写其他值抛错」），改成<b>告知 + 勾选 + 留痕</b>（§11.9.2.1）。
     * 所以本列不是可有可无的时间戳，它是那次告知<b>发生过</b>的证据；
     * 真正的抗辩基础在 {@code qlzg_review_waiver}（每次动作一行）。
     */
    private LocalDateTime statutoryLockNoticeAt;

    /**
     * 最后修改人
     */
    private Long updatedBy;

    /**
     * 备注
     */
    private String remark;

}
