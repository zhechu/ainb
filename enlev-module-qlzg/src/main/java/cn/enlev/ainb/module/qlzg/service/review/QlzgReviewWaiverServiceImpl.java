package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ErrorCode;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewWaiverMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import cn.enlev.ainb.module.system.api.permission.PermissionApi;
import cn.enlev.ainb.module.system.api.permission.RoleApi;
import cn.enlev.ainb.module.system.api.permission.dto.RoleRespDTO;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.DEGRADED_REVIEW_WAIVER_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_CONFIG_CONCURRENT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_OFF_UNTRACED;

/**
 * 复核降级 / 关闭留痕 Service 实现
 *
 * <h3>🔴 本类<b>没有</b> {@code @Transactional}</h3>
 * 不是漏了，是三件事各自的事务边界不同，挂在类上会把第三件弄坏：
 * <ul>
 * <li>{@link #record} / {@link #revokeInEffect} 由调用方（{@code QlzgReviewModeService}）
 *     的<b>同一个</b>事务包起来 —— 两步必须同时成立或同时不成立，
 *     而它们还要与配置列的更新共用同一个时间戳；</li>
 * <li>{@link #assertProcedurallyCompleteAndTrace} 必须<b>在事务之外</b>跑：
 *     它写的那一行「程序性拒绝」要活得比随后抛出的异常久，
 *     挂上 {@code @Transactional} 的话它会跟着回滚 ——
 *     于是「有人试图关掉复核」这件事在库里一个字都没留下，且全程没有报错；</li>
 * <li>读方法（{@link #requireTraced} / {@link #getWaiverList} / …）不需要事务。</li>
 * </ul>
 * 🔴 所以本类<b>不要</b>加 {@code @Transactional}，也<b>不要</b>把
 * {@link #assertProcedurallyCompleteAndTrace} 挪进调用方的事务里
 * （方法名里的 {@code Trace} 就是为这件事留的记号）。
 *
 * <h3>🔴 参照时刻是报告的<b>创建时间</b>，不是 {@code now()}</h3>
 * {@link #requireTraced} 问的是「这份报告创建那一刻，OFF 是被谁授权的」，
 * 因为 {@code review_mode_effective} 在创建那一刻就<b>冻结</b>了，
 * 而机构级 / 项目级的撤销只影响<b>之后新建</b>的报告
 * （{@link QlzgWaiveScopeEnum#prospectiveOnly()}）。
 * 用 {@code now()} 判生效期的后果是<b>实的</b>：报告 R 创建于机构级 OFF 之下，
 * 三个月后机构恢复了 ENFORCE（那一行被回填 {@code effective_to}），
 * R 的档位仍然是 OFF、R 仍然不需要跑复核 —— 但按 {@code now()} 判，
 * 那一行「不在生效期」，于是 R <b>永远定不了稿</b>，
 * 报错说「没有留痕」，而明明有一行、且那一行正是当初授权它的行。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgReviewWaiverServiceImpl implements QlzgReviewWaiverService {

    /**
     * {@code waived_by_role} 的列宽（DDL：{@code varchar(64)}）
     *
     * <p>🔴 超宽在 MySQL 严格模式下抛 {@code Data too long}，
     * 于是一次<b>合法的</b>档位变更因为「这个人挂了四个角色」而失败，
     * 报错指着数据库、不指着角色数量。留一个字给「等」
     */
    private static final int WAIVED_BY_ROLE_MAX_LENGTH = 64;

    /**
     * 退化形态下 PROJECT 级知情确认行的 {@code reason}
     *
     * <p>🔴 由<b>平台</b>写死、不由用户填：这一行描述的是「部署形态没有复核模块」与
     * 「本项目声明为法定评估业务」两个<b>客观事实</b>，
     * 而 {@code reason} 在档位变更那条路上的性质是「他<b>当时</b>填的理由原文」—— 两者不是一回事。
     * 让用户在这里自由填字的话，档案里会出现一行「理由：略」的法定评估知情确认，
     * 而它的 {@code ack_text} 照样齐全、{@code statutory_acknowledged} 照样是 1，
     * 看上去是一次完整的确认
     *
     * <p>⚠️ 里面<b>刻意不含</b>形态名（{@code REPORT_ONLY} 这类）：
     * 那要给本类引入一次 {@code QlzgModuleProperties} 依赖，而形态已经在
     * 部署脚本写的 ORG 那一行里记过一次、也在启动日志里印过一次。
     * 每个项目行再重复一遍不会让档案更完整，只会让一个 {@code core} 的 Service
     * 多一条指向 {@code framework} 的边
     */
    private static final String DEGRADED_ACK_REASON =
            "本部署形态未安装机器复核模块，本项目声明为法定评估业务；"
                    + "立项人已阅读并确认退化形态下的法定评估告知";

    @Resource
    private QlzgReviewWaiverMapper qlzgReviewWaiverMapper;
    @Resource
    private PermissionApi qlzgPermissionApi;
    @Resource
    private RoleApi qlzgRoleApi;

    @Override
    public Long record(QlzgReviewWaiverRecord cmd) {
        // 🔴 只在【需要且确实勾了】的时候快照告知文案。
        //    这样「ack_text 非空」与「这是一次法定评估业务的知情降级」是等价的 ——
        //    一条 SQL 就能查出本机构历史上做过几次知情降级
        //    （QlzgReviewWaiverRecord#requiresAck 的注释）
        return insert(cmd, cmd.requiresAck() ? QlzgReviewNoticeText.STATUTORY_ACK_TEXT : null);
    }

    @Override
    public Long recordDegradedStatutoryAck(Long projectId) {
        // 🔴 effectiveFrom 取 now()，【不】像档位变更那样与「撤销旧行的 effective_to」共用一个时间戳：
        //    退化形态下【没有】旧行要撤（ORG 那一行由部署脚本写、永久生效；本行不参与档位解析），
        //    于是「共用同一个时间戳」这条约束在这里没有对象。
        // 🔴 effective_to 留 NULL = 永久生效：「这个项目在立项那一刻被告知过」这件事不会到期。
        //    而 revokeInEffect 在退化形态下没有任何调用方（配置 Service 不装配），
        //    所以这一行不会被谁半途回填掉终点
        return insert(new QlzgReviewWaiverRecord(QlzgWaiveScopeEnum.PROJECT, projectId,
                        null, projectId, QlzgReviewModeEnum.OFF, QlzgReviewModeEnum.OFF,
                        DEGRADED_ACK_REASON, true, true, LocalDateTime.now()),
                QlzgReviewNoticeText.DEGRADED_STATUTORY_ACK_TEXT);
    }

    /**
     * 真正落库的那一步：{@code ack_text} 由<b>调用方在本类内部</b>指定
     *
     * <p>🔴 这个参数<b>刻意是 {@code private} 方法的参数、不是 {@code record} 的入参</b>：
     * 「文案只有一个来源」这条纪律（{@link QlzgReviewNoticeText} 类注释的第 ③ 条）
     * 只有在<b>本类之外没有任何人能递一段文字进来</b>时才成立。
     * 目前只有两个取值点，两个都是本类里的常量引用：
     * {@link #record} 取 {@code STATUTORY_ACK_TEXT}，
     * {@link #recordDegradedStatutoryAck} 取 {@code DEGRADED_STATUTORY_ACK_TEXT}
     */
    private Long insert(QlzgReviewWaiverRecord cmd, String ackText) {
        Long userId = requireLoginUserId();
        QlzgReviewWaiverDO row = new QlzgReviewWaiverDO();
        row.setWaiveScope(cmd.scope().getScope());
        row.setScopeRefId(cmd.scopeRefId());
        row.setReportId(cmd.reportId());
        row.setProjectId(cmd.projectId());
        row.setFromMode(cmd.fromMode().getMode());
        row.setToMode(cmd.toMode().getMode());
        // 🔴 存原文，不 trim：这一列的性质是「他当时填的那段话」，
        //    trim 只用于【判】最短字数（QlzgReviewWaiverRecord#proceduralViolation）
        row.setReason(cmd.reason());
        row.setWaivedBy(userId);
        row.setWaivedByRole(snapshotRoles(userId));
        row.setStatutoryAcknowledged(cmd.statutoryAcknowledged()
                ? QlzgReviewWaiverDO.FLAG_TRUE : 0);
        row.setAckText(ackText);
        row.setRejected(0);
        row.setEffectiveFrom(cmd.effectiveFrom());
        qlzgReviewWaiverMapper.insert(row);
        return row.getId();
    }

    @Override
    public void assertProcedurallyCompleteAndTrace(QlzgReviewWaiverRecord cmd) {
        ErrorCode violation = cmd.proceduralViolation();
        if (violation == null) {
            return;
        }
        traceRejection(cmd);
        throw exception(violation);
    }

    /**
     * 写一行 {@code rejected = 1} 的留痕
     *
     * <p>🔴 与 {@link #record} 分成两个方法而不是加一个 {@code rejected} 参数：
     * 两者的字段填法<b>系统性</b>不同（{@code ack_text} 恒空、{@code reason} 允许为空），
     * 塞进一个方法就是三处 {@code if (rejected)}，
     * 而下一个人加第四处时会漏掉一处 —— 表现是「被拒的行里出现了告知文案快照」，
     * 而它恰恰说明那次尝试<b>没有</b>经过告知确认
     * （{@code QlzgReviewWaiverMapper#selectTracedCandidatesByReportId} 的注释）
     *
     * <p>🔴 {@code reason} 写空串而不是 {@code null}：列是 {@code NOT NULL}，
     * 而「没填理由被拒」正是本方法最常见的一次调用
     */
    private void traceRejection(QlzgReviewWaiverRecord cmd) {
        Long userId = requireLoginUserId();
        QlzgReviewWaiverDO row = new QlzgReviewWaiverDO();
        row.setWaiveScope(cmd.scope().getScope());
        row.setScopeRefId(cmd.scopeRefId());
        row.setReportId(cmd.reportId());
        row.setProjectId(cmd.projectId());
        row.setFromMode(cmd.fromMode().getMode());
        row.setToMode(cmd.toMode().getMode());
        row.setReason(StrUtil.nullToEmpty(cmd.reason()));
        row.setStatutoryAcknowledged(cmd.statutoryAcknowledged()
                ? QlzgReviewWaiverDO.FLAG_TRUE : 0);
        row.setAckText(null);
        row.setRejected(QlzgReviewWaiverDO.FLAG_TRUE);
        row.setEffectiveFrom(cmd.effectiveFrom());
        row.setWaivedBy(userId);
        row.setWaivedByRole(snapshotRoles(userId));
        qlzgReviewWaiverMapper.insert(row);
        log.warn("[traceRejection][复核档位变更被程序性拒绝，已留痕：scope={} scopeRefId={} toMode={}]",
                cmd.scope(), cmd.scopeRefId(), cmd.toMode());
    }

    /**
     * 取当前操作人，取不到就<b>响亮地</b>失败
     *
     * <p>🔴 {@code waived_by} 是 {@code NOT NULL} 列，而它回答的是
     * 《资产评估法》第二十六条要求的「责任落到人」。
     * 交给 MyBatis 去撞约束的话，报错是一条 SQLException，
     * 排查方向会整个跑到数据库上去；而 {@code REVIEW_OFF_UNTRACED}
     * 的原文就是「无法回答谁在什么时候决定不跑就不允许出稿」——
     * 拿不到操作人时，我们连这个问题都答不出来，
     * 所以这里必须停，而不是写一行没有主人的留痕
     */
    private Long requireLoginUserId() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            throw new IllegalStateException("写复核降级留痕需要登录上下文：waived_by 是 NOT NULL 列。"
                    + "定时任务 / MQ 消费者要写留痕的话，必须显式带上操作人，不要走本方法");
        }
        return userId;
    }

    @Override
    public int revokeInEffect(QlzgWaiveScopeEnum scope, Long scopeRefId,
                              LocalDateTime at, Long revokedBy) {
        List<QlzgReviewWaiverDO> rows = qlzgReviewWaiverMapper.selectListByScope(scope, scopeRefId);
        int revoked = 0;
        for (QlzgReviewWaiverDO row : rows) {
            // 🔴 被程序性拒绝的行【不回填】：它从来没有生效过，
            //    给它写一个 effective_to 等于在档案里承认它曾经授权过什么
            if (row.procedurallyRejected() || !row.inEffect(at)) {
                continue;
            }
            int affected = qlzgReviewWaiverMapper.revoke(row.getId(), at, revokedBy, at);
            if (affected == 0) {
                // 🔴 读列表与回填之间有人抢先撤销了。静默成功的话，
                //    本次变更的时间戳与那一行的 effective_to 就不是同一个时刻，
                //    于是存在一段「两边都对不上」的区间 —— 而 30 年后调档案的人
                //    看不出这是并发，只会认为记录自相矛盾
                throw exception(REVIEW_MODE_CONFIG_CONCURRENT,
                        "你要撤销的那一行留痕（" + scope.getDescription() + "级，"
                                + row.toMode().getMode() + "）已被另一个人撤销");
            }
            revoked += affected;
        }
        return revoked;
    }

    @Override
    public void requireTraced(QlzgReportDO report) {
        if (report == null
                || QlzgReviewModeEnum.of(report.getReviewModeEffective()) != QlzgReviewModeEnum.OFF) {
            return;
        }
        LocalDateTime at = report.getCreateTime();
        // ① 报告创建时写下的那一行。🔴 刻意【不查】生效期，理由见类注释第二条
        Long waiverId = report.getReviewWaiverId();
        if (waiverId != null) {
            QlzgReviewWaiverDO row = qlzgReviewWaiverMapper.selectById(waiverId);
            if (row != null && !row.procedurallyRejected()
                    && row.toMode() == QlzgReviewModeEnum.OFF) {
                return;
            }
            // 🔴 指着一行不存在 / 不是 OFF 的留痕 = 数据被写坏了。
            //    不直接抛，落到 ②③ 再看一眼：也许还有一行真的授权了它，
            //    此时抛「没有留痕」是一句假话
            log.warn("[requireTraced][报告({}) 的 review_waiver_id({}) 指向一行"
                    + "不存在或非 OFF 的留痕，改走 ②③ 兜底]", report.getId(), waiverId);
        }
        // ② 报告级留痕（idx_report(report_id, to_mode)）
        for (QlzgReviewWaiverDO row
                : qlzgReviewWaiverMapper.selectTracedCandidatesByReportId(report.getId())) {
            if (authorizes(row, at)) {
                return;
            }
        }
        // ③ 项目级 / 机构级：OFF 可以是【继承】来的，而那两种行的 report_id 按 DDL 是 NULL，
        //    走 idx_report 查不到（QlzgReviewWaiverMapper 里那段注释的第 3 条）
        if (report.getProjectId() != null && authorizesInScope(
                QlzgWaiveScopeEnum.PROJECT, report.getProjectId(), at)) {
            return;
        }
        if (authorizesInScope(QlzgWaiveScopeEnum.ORG,
                TenantContextHolder.getRequiredTenantId(), at)) {
            return;
        }
        throw exception(REVIEW_OFF_UNTRACED);
    }

    @Override
    public QlzgReviewModeResolution resolveDegradedReviewMode() {
        // 🔴 参照时刻用 now()，【不】像 requireTraced 那样用报告的 create_time：
        //    本方法跑在【创建报告的那一刻】，两个时刻是同一个，
        //    而这里手里压根还没有报告行
        QlzgReviewWaiverDO row = findAuthorizingInScope(QlzgWaiveScopeEnum.ORG,
                TenantContextHolder.getRequiredTenantId(), LocalDateTime.now());
        if (row == null) {
            // 🔴 抛而不是退化成 (OFF, PLATFORM, null)：后者让报告照常建出来、全程 200，
            //    而 review_waiver_id 是空的，直到定稿那一刻才被 requireTraced 拦下 ——
            //    那时报告已经写了一半，报错指着报告，真相却是部署当天少跑了一个脚本
            log.error("[resolveDegradedReviewMode][本部署没有装配机器复核模块，"
                    + "但机构({}) 在 qlzg_review_waiver 里没有一行【生效中】的 ORG 级 OFF 留痕。"
                    + "退化形态的留痕是部署交付的一部分，见 DEGRADED_REVIEW_WAIVER_MISSING]",
                    TenantContextHolder.getRequiredTenantId());
            throw exception(DEGRADED_REVIEW_WAIVER_MISSING);
        }
        return new QlzgReviewModeResolution(QlzgReviewModeEnum.OFF,
                QlzgReviewModeSourceEnum.ORG, row.getId());
    }

    /**
     * 这一行在 {@code at} 那一刻<b>授权了关闭复核</b>吗
     *
     * <p>🔴 三个判据缺一不可，其中 {@code toMode == OFF} 最容易漏：
     * 同一作用域下「关掉」与「又打开」是两行，
     * 只判生效期的话一行 {@code OFF → ENFORCE} 的<b>恢复</b>记录
     * 会被当成放行依据 —— 于是「本机构决定恢复强制复核」这句话
     * 成了「这份报告不用跑复核」的理由
     */
    private boolean authorizes(QlzgReviewWaiverDO row, LocalDateTime at) {
        return !row.procedurallyRejected()
                && row.inEffect(at)
                && row.toMode() == QlzgReviewModeEnum.OFF;
    }

    private boolean authorizesInScope(QlzgWaiveScopeEnum scope, Long scopeRefId, LocalDateTime at) {
        return findAuthorizingInScope(scope, scopeRefId, at) != null;
    }

    /**
     * 找出该作用域下<b>授权关闭复核</b>的那一行；没有则 {@code null}
     *
     * <p>🔴 与 {@link #authorizesInScope} 分开是为了 {@link #resolveDegradedReviewMode}
     * 能拿到<b>行</b>而不只是「有没有」—— 报告的 {@code review_waiver_id}
     * 要写的是那一行的 {@code id}。只留布尔版的话调用方得自己再遍历一遍，
     * 而「按什么判据挑」这个知识就散到了两处，两处漂开的表现是
     * 报告指着一行<b>没有</b>授权它的留痕
     *
     * <p>⚠️ 同一作用域下<b>至多一行</b>处于生效期，这是
     * {@link #revokeInEffect} 维护的不变量（「撤销全部而不是最新那一行」）。
     * 所以这里取<b>第一个</b>命中的就是唯一的那个，不需要排序
     */
    private QlzgReviewWaiverDO findAuthorizingInScope(QlzgWaiveScopeEnum scope, Long scopeRefId,
                                                      LocalDateTime at) {
        for (QlzgReviewWaiverDO row : qlzgReviewWaiverMapper.selectListByScope(scope, scopeRefId)) {
            if (authorizes(row, at)) {
                return row;
            }
        }
        return null;
    }

    @Override
    public List<QlzgReviewWaiverDO> getWaiverList(QlzgWaiveScopeEnum scope, Long scopeRefId) {
        return qlzgReviewWaiverMapper.selectListByScope(scope, scopeRefId);
    }

    @Override
    public QlzgReviewWaiverChain getWaiverChain(Long reportId, Long projectId) {
        return new QlzgReviewWaiverChain(
                reportId == null ? List.of()
                        : qlzgReviewWaiverMapper.selectListByScope(
                        QlzgWaiveScopeEnum.REPORT, reportId),
                projectId == null ? List.of()
                        : qlzgReviewWaiverMapper.selectListByScope(
                        QlzgWaiveScopeEnum.PROJECT, projectId),
                qlzgReviewWaiverMapper.selectListByScope(
                        QlzgWaiveScopeEnum.ORG, TenantContextHolder.getRequiredTenantId()));
    }

    @Override
    public List<QlzgReviewWaiverDO> getOrgWaiverList() {
        return getWaiverList(QlzgWaiveScopeEnum.ORG, TenantContextHolder.getRequiredTenantId());
    }

    /**
     * 操作人<b>当时</b>的角色名，逗号相连，超宽截断后加「等」
     *
     * <p>🔴 存<b>名字</b>不存 {@code id}、也不存 {@code code}：
     * 这一列要在 30 年后被念出来（「由张三（技术负责人）决定关闭机器复核」），
     * 存 id 的话角色表早就漂移了，存 code 的话念出来的是 {@code TECH_LEAD}
     * 这种给机器看的串。名字被改过也不影响 —— 快照要的就是<b>当时</b>那个名字
     *
     * <p>🔴 排序按 {@code id} 升序：一个人挂多个角色时，
     * {@code getUserRoleIdListByUserId} 返回的是 {@code Set}，
     * 迭代顺序不保证稳定。不排序的话同一个人做两次同样的变更，
     * 两行的 {@code waived_by_role} 可能一个是「技术负责人,评估师」
     * 另一个是「评估师,技术负责人」—— 而在档案里这看起来像两个人
     *
     * @return 角色名；一个角色都没有时返回 {@code null}（列本身可空）
     */
    private String snapshotRoles(Long userId) {
        Set<Long> roleIds = qlzgPermissionApi.getUserRoleIdListByUserId(userId);
        if (CollUtil.isEmpty(roleIds)) {
            return null;
        }
        List<RoleRespDTO> roles = new ArrayList<>(qlzgRoleApi.getRoleList(roleIds));
        roles.sort(Comparator.comparing(RoleRespDTO::getId));
        StringBuilder joined = new StringBuilder();
        for (RoleRespDTO role : roles) {
            String name = StrUtil.trimToEmpty(role.getName());
            if (name.isEmpty()) {
                continue;
            }
            int extra = joined.isEmpty() ? name.length() : name.length() + 1;
            if (joined.length() + extra > WAIVED_BY_ROLE_MAX_LENGTH - 1) {
                joined.append('等');
                break;
            }
            if (!joined.isEmpty()) {
                joined.append(',');
            }
            joined.append(name);
        }
        return joined.isEmpty() ? null : joined.toString();
    }

}
