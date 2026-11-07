package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;

import java.time.LocalDateTime;

/**
 * 写一行 {@code qlzg_review_waiver} 所需的<b>全部</b>输入
 *
 * <h3>🔴 它是一个 record，因为「一次配置动作一行」要求这一行是一次性的</h3>
 * 用 DO 当入参的话，调用方拿到的是一个<b>可变</b>对象，
 * 于是「先 build 一个 DO、再按分支改几个字段、最后 insert」这种写法就能编译通过 ——
 * 而那种写法的产物是<b>一行谁也说不清是怎么来的</b>留痕。
 * record 的不可变性把「这一行描述的是哪一次动作」钉死在构造那一刻。
 *
 * <h3>🔴 刻意<b>不</b>含三个字段</h3>
 * <ul>
 * <li>{@code waivedBy}：由 {@link QlzgReviewWaiverService} 自己从安全上下文取。
 *     让调用方传的话，一个写错的参数就把「谁决定的」记成了另一个人 ——
 *     而《资产评估法》第二十六条要的就是责任落到<b>人</b>；</li>
 * <li>{@code waivedByRole}：同上，由 Service 查当时真实的角色后快照。
 *     🔴 更不许让<b>前端</b>传：那等于让客户端自己声明「我是技术负责人」；</li>
 * <li>{@code ackText}：🔴🔴 由 Service 从 {@link QlzgReviewNoticeText#STATUTORY_ACK_TEXT}
 *     取，<b>绝不接受任何外部输入</b>。理由写在 {@link QlzgReviewNoticeText} 的类注释里
 *     （测试 #34④ 的「逐字相等」只有在文案只有一个来源时才可验证）。</li>
 * </ul>
 *
 * @param scope                 改的是三级里的哪一级
 * @param scopeRefId            🔴 含义由 {@code scope} 决定：ORG→{@code tenant_id}、
 *                              PROJECT→{@code project_id}、REPORT→{@code report_id}
 *                              （{@link QlzgWaiveScopeEnum} 类注释第一条）
 * @param reportId              {@code scope = REPORT} 时非空，其余<b>必须</b>为 {@code null}
 * @param projectId             {@code scope ∈ {PROJECT, REPORT}} 时非空，
 *                              {@code ORG} 时<b>必须</b>为 {@code null}
 * @param fromMode              变更前档位
 * @param toMode                变更后档位。三档之间<b>任意方向</b>的变更都记，
 *                              含恢复（{@code OFF → ENFORCE}）
 * @param reason                理由原文，{@code varchar(500)}，
 *                              🔴 非空白且 ≥ {@link QlzgReviewWaiverDO#REASON_MIN_LENGTH} 字
 * @param statutory             本次变更的对象<b>是不是</b>法定评估业务。
 *                              PROJECT / REPORT 级取 {@code qlzg_project.is_statutory}；
 *                              ORG 级取「本机构当前有没有在办的法定评估项目」
 * @param statutoryAcknowledged 用户勾没勾「我已阅读并确认上述告知」。
 *                              🔴 只是一个布尔 —— 告知文案本身不由调用方给，见上
 * @param effectiveFrom         生效起点。🔴 <b>由调用方给</b>，不在 Service 里取 {@code now()}：
 *                              它必须与同一次变更里「撤销旧行的 {@code effective_to}」
 *                              与「配置列的更新时刻」是<b>同一个</b>时间戳，
 *                              理由写在 {@code QlzgReviewWaiverMapper#revoke} 的
 *                              {@code effectiveTo} 参数上
 * @author 走进新时代
 */
public record QlzgReviewWaiverRecord(QlzgWaiveScopeEnum scope,
                                     Long scopeRefId,
                                     Long reportId,
                                     Long projectId,
                                     QlzgReviewModeEnum fromMode,
                                     QlzgReviewModeEnum toMode,
                                     String reason,
                                     boolean statutory,
                                     boolean statutoryAcknowledged,
                                     LocalDateTime effectiveFrom) {

    public QlzgReviewWaiverRecord {
        if (scope == null) {
            throw new IllegalArgumentException("scope 不得为 null：waive_scope 是 NOT NULL 列，"
                    + "而它决定 scope_ref_id 指向哪张表");
        }
        if (scopeRefId == null) {
            throw new IllegalArgumentException("scopeRefId 不得为 null（scope = " + scope + "）");
        }
        if (fromMode == null || toMode == null) {
            throw new IllegalArgumentException("fromMode / toMode 不得为 null：两列都是 NOT NULL，"
                    + "而「变更前后各是哪一档」正是这一行要回答的问题");
        }
        if (effectiveFrom == null) {
            throw new IllegalArgumentException("effectiveFrom 不得为 null：它必须与同一次变更里"
                    + "撤销旧行的 effective_to 共用同一个时间戳，null 就没法共用");
        }
        // 🔴 DDL 的可空矩阵，逐条钉住（QlzgWaiveScopeEnum 类注释第二条）。
        //    写成断言而不是「填不上就算了」：REPORT 行漏填 project_id 的话，
        //    checkableAgainstProjectAppraisers() 那条自检就没有入口，
        //    「这个机构有多少份报告被降级过」的统计也会少一批行 —— 两者都【不报错】
        if (scope.carriesReportId() != (reportId != null)) {
            throw new IllegalArgumentException("scope = " + scope + " 而 reportId = " + reportId
                    + "。DDL 的可空矩阵要求 REPORT 行填 report_id、其余两行留 NULL");
        }
        if (scope.carriesProjectId() != (projectId != null)) {
            throw new IllegalArgumentException("scope = " + scope + " 而 projectId = " + projectId
                    + "。DDL 的可空矩阵要求 PROJECT / REPORT 行都填 project_id、ORG 行留 NULL");
        }
    }

    /**
     * 本次变更需不需要勾选告知
     *
     * <p>🔴 判据是「法定评估业务」<b>且</b>「变更后不再强制」两条同时成立。
     * 后半条不可省：{@code OFF → ENFORCE} 是一次<b>恢复</b>，
     * 它没有放弃任何控制，要求勾选一份写着「关闭机器复核不改变贵机构义务」的告知
     * 是一句自相矛盾的话 —— 而用户会照着勾，于是档案里留下一行
     * 「他确认了关闭告知」的 {@code ack_text}，配的却是 {@code to_mode = 'ENFORCE'}。
     * 30 年后念这一行的人会读出相反的意思。
     *
     * <p>⚠️ 非法定评估业务的降级<b>不</b>要求勾选，这是 §11.9.2.1 的字面规定
     * （「法定评估业务降级 / 关闭时必须为 1」）。于是有一条推论要写下来：
     * {@code ack_text} 非空 ⟺ 这是一次<b>法定评估业务</b>的知情降级。
     * 这个等价关系让 {@code ack_text} 本身成了可检索的判据 ——
     * 「本机构历史上对法定业务做过几次知情降级」是一句 SQL
     */
    public boolean requiresAck() {
        return statutory && toMode != QlzgReviewModeEnum.ENFORCE;
    }

    /**
     * 本次变更在<b>程序上</b>完不完整；完整返回 {@code null}
     *
     * <p>🔴 只查两件事，都是 §11.9.2.2 明写的必填项，<b>不含任何实体判断</b> ——
     * V4 那种「因为是法定项目所以拒绝」的实体性拒绝已经整条撤回
     * （{@code REVIEW_MODE_LOCKED_STATUTORY} 编号保留不复用）。
     * 所以本方法<b>永远不会</b>因为「这是法定业务」而返回非空，
     * 它只会因为「法定业务但没勾告知」而返回非空 ——
     * 两者的差别就是「不许」与「你还没确认」的差别。
     *
     * <p>🔴 理由先于告知：两个都缺时先报理由。
     * 理由是<b>每一次</b>变更都要填的（含恢复），告知只在法定降级时要 ——
     * 先报那条总是成立的，用户改完一次就能看到下一条，
     * 而不是改完告知之后才发现理由也没填
     *
     * @return {@code null} = 程序完整；否则是要抛的那个码
     */
    public ErrorCode proceduralViolation() {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < QlzgReviewWaiverDO.REASON_MIN_LENGTH) {
            return ErrorCodeConstants.REVIEW_WAIVER_REASON_REQUIRED;
        }
        if (requiresAck() && !statutoryAcknowledged) {
            return ErrorCodeConstants.REVIEW_WAIVER_ACK_REQUIRED;
        }
        return null;
    }

}
