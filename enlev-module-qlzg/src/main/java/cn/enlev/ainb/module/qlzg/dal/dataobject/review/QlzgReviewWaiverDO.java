package cn.enlev.ainb.module.qlzg.dal.dataobject.review;

import cn.enlev.ainb.framework.tenant.core.db.TenantBaseDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 复核降级与关闭的<b>留痕</b> —— {@code qlzg_review_waiver}
 *
 * <h3>🔴🔴 反直觉的归组：这张表记的是「为什么没跑复核」，所以它必须在复核模块不存在时也活着</h3>
 * §2.6.2 把它归 {@code core} 而不是 {@code review}：
 * {@code REPORT_ONLY} 退化形态下 {@code review} 模块整个不装配，
 * 而 D17② 仍要求「能记录这个机构没有装 review 模块」这个事实。
 * <b>一张记录「某模块被关掉了」的表，不能属于那个会被关掉的模块。</b>
 * 守卫见测试 #31③。这也是它放在 {@code review} 包而不是 {@code reviewrule} 包的原因之一：
 * 它不是复核配置，它是<b>平台的</b>留痕设施。
 *
 * <h3>🔴 一次动作一行，不是存当前状态</h3>
 * 机构级配一次可能影响 500 个项目、3000 份报告。
 * 只存当前值就无法回答「2026-03-14 这份报告的复核是开还是关」——
 * 靠配置变更日志反推在 30 年尺度上<b>一定</b>会失败（系统迁移过、日志轮转过）。
 * 每次动作独立成行，答案就是查一行。
 *
 * <h3>🔴 OFF 的行是我方<b>唯一的抗辩基础</b></h3>
 * 三年后客户投诉「你们的系统没查出这份报告的问题」，我们要能回答：
 * 「本机构于 2026-03-14 由张三（技术负责人）决定关闭机器复核，理由是〈原文〉，
 * 当时看到的告知是〈原文〉。」
 *
 * <p>🔴 注意这句话的性质：它<b>不是免责金牌</b>（合同才是），
 * 它是把讨论从「产品有没有缺陷」拉回到「谁做了什么决定」。
 * 没有这一行，连讨论的起点都没有。
 *
 * <h3>🔴 本表<b>只增不改不删</b></h3>
 * 不提供新增以外的编辑与删除入口（DDL 对 {@code deleted} 列的原话，
 * 与 {@code qlzg_field_def} 同一条纪律）。
 * 「恢复档位」不是改那一行，而是<b>再插一行</b>（{@code from_mode='OFF', to_mode='ENFORCE'}），
 * 并把原来那行的 {@code effective_to} / {@code revoked_by} / {@code revoked_at} 回填 ——
 * 🔴 回填这三列是<b>唯一</b>允许的更新，且它不改变 {@code reason} / {@code ack_text} 的原文。
 *
 * <h3>🔴 {@code ack_text} 是「撤掉代码硬锁」能够成立的<b>唯一前提</b></h3>
 * V5 三轮要求 3 撤回了 V4 的 {@code REVIEW_MODE_LOCKED_STATUTORY}
 * （「法定评估不许降级」那道代码硬锁），撤回的理由是：
 * 法定评估的程序义务人是<b>评估机构</b>，它自己的内控可能比我们更严，
 * 此时我们的「强制」只是噪音；而 {@code is_statutory} 是客户自己填的 flag，
 * 拿它当硬锁的判据等于让客户的一个勾选框决定我们的行为。
 *
 * <p>替代控制就是这一列 + {@link #statutoryAcknowledged}：
 * 告知必须<b>不可关闭、不可跳过、必须勾选</b>，
 * 且勾选那一刻的告知文案要<b>逐字快照</b>进 {@code ack_text} ——
 * 界面文案会改，30 年后要能还原「他当时看到的究竟是什么」。
 * 没有这一条，「我们告知过」就只是一句空话。
 * 守卫见测试 #34④（落库内容与当时界面文案逐字相等）。
 *
 * <h3>🔴 {@code rejected} 的语义被收窄成「程序性拒绝」</h3>
 * 只有「没填 {@code reason}」「没勾 {@code ack}」这类<b>程序性</b>拒绝才写 1。
 * V4 那种「因为是法定项目所以拒绝」的<b>实体性</b>拒绝没有了 ——
 * 而拒绝<b>也要留痕</b>：一次被拒的降级尝试同样是「谁在什么时候想关掉复核」的事实。
 *
 * @author 走进新时代
 */
@TableName("qlzg_review_waiver")
@KeySequence("qlzg_review_waiver_seq")
@Data
@EqualsAndHashCode(callSuper = true)
public class QlzgReviewWaiverDO extends TenantBaseDO {

    /**
     * {@code statutory_acknowledged} / {@code rejected} 的真值（两列都是 {@code tinyint}）
     */
    public static final int FLAG_TRUE = 1;

    /**
     * {@code reason} 的最短长度
     *
     * <p>🔴 与 §11.9.2.6 第 5 条「必须填 reason（≥ 10 字，varchar 500）」同源，
     * 也与 §11.9.1 纪律 4 的 {@code waive_reason} 同规格。
     * 单独留一个常量是为了让「10」这个数字在代码里只有一个名字 ——
     * 校验器与前端提示各写一遍的话，改一处忘另一处的表现是
     * 「界面说至少 10 字，后端却收下了 5 字」。
     */
    public static final int REASON_MIN_LENGTH = 10;

    /**
     * {@code reason} 的最长长度 = 列宽（{@code varchar(500)}）
     *
     * <p>🔴 这一个常量<b>刻意不在</b> VO 上用 {@code @Size(max = 500)} 表达，
     * 尽管 {@code QlzgReviewModeSaveReqVO} 那么做了：那边拦的是<b>列宽</b>，
     * 而这里还要拦的是<b>顺序</b> ——
     * Bean Validation 在进 Controller 之前就把请求打回去，
     * 于是「承办评估师本人不得豁免」那道校验（{@code QlzgReviewRunServiceImpl}）
     * <b>永远轮不到</b>。一个既持技术负责人角色、又是本项目承办评估师的人
     * 粘了一段 600 字的理由，先收到「不能超过 500 个字符」，
     * 删短了再提交，才撞上那堵他<b>改不动</b>的墙（他的身份不是输入）——
     * 两次往返，而第二次那句才是要紧的。
     * 所以本列的上限与下限一起放在 Service 里、放在授权校验之后。
     *
     * <p>⚠️ 少了这道校验的话，超限的理由会让 MySQL 抛
     * {@code Data too long for column 'waive_reason'}，
     * 全局异常处理器把它变成「系统异常」—— 用户看不出是自己写多了，
     * 而这一条恰恰是最容易写多的地方（他要说服技术负责人放行的正是这一条）
     */
    public static final int REASON_MAX_LENGTH = 500;

    private Long id;

    /**
     * 三级里改的是哪一级 ORG / PROJECT / REPORT，{@code NOT NULL}。取值走 {@link #waiveScope()}
     */
    private String waiveScope;

    /**
     * 🔴 无外键，含义由 {@link #waiveScope} 决定：ORG→{@code tenant_id}；
     * PROJECT→{@code project_id}；REPORT→{@code report_id}
     */
    private Long scopeRefId;

    /**
     * {@code waive_scope = REPORT} 时非空，其余为 NULL
     *
     * <p>🔴 它是 {@code requireTraced()} 的断言路径：
     * 索引 {@code idx_report(report_id, to_mode)} 查这份报告有没有
     * {@code to_mode = 'OFF'} 的留痕行，没有就抛 {@code REVIEW_OFF_UNTRACED}
     */
    private Long reportId;

    /**
     * {@code waive_scope ∈ {PROJECT, REPORT}} 时非空
     *
     * <p>🔴 {@code REPORT} 行<b>也要填</b>：它是
     * {@link QlzgWaiveScopeEnum#checkableAgainstProjectAppraisers()} 那条自检的入口，
     * 也是「这个机构有多少份报告被降级过」这类统计的分组键
     */
    private Long projectId;

    /**
     * 变更前档位，{@code NOT NULL}。取值走 {@link #fromMode()}
     */
    private String fromMode;

    /**
     * 变更后档位，{@code NOT NULL}。三档之间<b>任意方向</b>的变更都记（含恢复：OFF → ENFORCE）。
     * 取值走 {@link #toMode()}
     */
    private String toMode;

    /**
     * 🔴 降级理由，{@code varchar(500) NOT NULL} 且非空白、≥ {@link #REASON_MIN_LENGTH} 字
     *
     * <p>为空即抛 {@code REVIEW_WAIVER_REASON_REQUIRED}。
     * 🔴 不接受口头 / 线下审批代替（§11.9.2.7 第 5 条）
     */
    private String reason;

    /**
     * 🔴 操作人的 {@code user_id}，{@code NOT NULL}
     *
     * <p>🔴 它回答的是《资产评估法》第二十六条要求的「责任落到人」。
     * {@code REVIEW_OFF_UNTRACED} 的原文就是
     * 「无法回答谁在什么时候决定不跑就不允许出稿」
     */
    private Long waivedBy;

    /**
     * 操作时的角色<b>快照</b>（{@code TECH_LEAD} 等），{@code varchar(64)}
     *
     * <p>🔴 存快照不存关联，因为角色 30 年后可能已改名、可能已被删。
     * 存角色 id 的话，「当时他是技术负责人」这件事会随着角色表漂移
     */
    private String waivedByRole;

    /**
     * 🔴 取代 V4 的 {@code statutory_override}。法定项目降级 / 关闭时必须为 1，
     * 否则抛 {@code REVIEW_WAIVER_ACK_REQUIRED}，{@code NOT NULL DEFAULT 0}
     */
    private Integer statutoryAcknowledged;

    /**
     * 🔴 告知文案的<b>逐字快照</b>（{@code text}），见类注释第五条
     */
    private String ackText;

    /**
     * 🔴 程序性拒绝标记（语义收窄，见类注释第六条），{@code NOT NULL DEFAULT 0}
     */
    private Integer rejected;

    /**
     * 生效起点
     */
    private LocalDateTime effectiveFrom;

    /**
     * 生效终点，🔴 可空 = 长期有效；恢复档位时回填
     */
    private LocalDateTime effectiveTo;

    /**
     * 谁改回来的（恢复时回填）
     */
    private Long revokedBy;

    /**
     * 什么时候改回来的（恢复时回填）
     */
    private LocalDateTime revokedAt;

    /**
     * 类型化取作用域
     */
    public QlzgWaiveScopeEnum waiveScope() {
        return QlzgWaiveScopeEnum.of(waiveScope);
    }

    /**
     * 类型化取变更前档位
     */
    public QlzgReviewModeEnum fromMode() {
        return QlzgReviewModeEnum.of(fromMode);
    }

    /**
     * 类型化取变更后档位
     */
    public QlzgReviewModeEnum toMode() {
        return QlzgReviewModeEnum.of(toMode);
    }

    /**
     * 法定告知勾了没有
     *
     * <p>🔴 抛 {@code REVIEW_WAIVER_ACK_REQUIRED} 不是「不许」，是「你还没确认」。
     * V4 那道硬锁的语义是<b>替机构做决定</b>，而这个勾选把决定权还给了机构
     */
    public boolean acknowledged() {
        return Integer.valueOf(FLAG_TRUE).equals(statutoryAcknowledged);
    }

    /**
     * 这一行是不是一次<b>程序性拒绝</b>的留痕（而不是一次成功的降级）
     *
     * <p>🔴 判它的原因是 {@code requireTraced()} 必须<b>只</b>认成功的行：
     * 一次「没填理由被拒」的尝试也留在本表里，
     * 而它的 {@code to_mode} 同样写着 {@code OFF} ——
     * 不排掉它，一次失败的降级尝试就成了放行依据，
     * 而那次尝试恰恰是<b>没有</b>经过告知确认的。
     */
    public boolean procedurallyRejected() {
        return Integer.valueOf(FLAG_TRUE).equals(rejected);
    }

    /**
     * 这一行现在还在生效期内吗
     *
     * <p>🔴 {@code effectiveTo} 为 NULL 表示长期有效（DDL 原话），
     * 所以判据是「终点为空 或 终点还没到」。
     * 写成 {@code now.isBefore(effectiveTo)} 会在长期有效的那些行上恒假 ——
     * 于是机构级降级的留痕在 {@code effectiveTo} 为空时<b>永远不算生效</b>，
     * {@code requireTraced()} 找不到它，OFF 档的报告全部定不了稿，
     * 而报错说的是「没有留痕」，明明有一行
     */
    public boolean inEffect(LocalDateTime now) {
        if (effectiveFrom != null && now.isBefore(effectiveFrom)) {
            return false;
        }
        return effectiveTo == null || !now.isAfter(effectiveTo);
    }

}
