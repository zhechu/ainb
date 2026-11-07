package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgOrgReviewConfigRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgProjectReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReportReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewModeSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.reviewrule.QlzgOrgReviewConfigDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.reviewrule.QlzgOrgReviewConfigMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeSourceEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgWaiveScopeEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.List;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.PROJECT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_CHANGE_BY_APPRAISER;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_CONFIG_CONCURRENT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_REPORT_NOT_DRAFT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_MODE_UNCHANGED;

/**
 * 复核档位变更 Service 实现
 *
 * <h3>🔴 三级的变更流程<b>逐字同形</b>，差别只在「改哪一列」与「要不要重算报告」</h3>
 * 五个步骤，顺序不能换：
 * <ol>
 * <li>算出 {@code from}（当前生效档位）与 {@code to}（目标档位），相同则
 *     {@code REVIEW_MODE_UNCHANGED}；</li>
 * <li>拼出 {@link QlzgReviewWaiverRecord}；</li>
 * <li><b>事务之外</b>跑 {@code assertProcedurallyCompleteAndTrace} ——
 *     被拒的那一行要活得比随后抛出的异常久；</li>
 * <li>{@code TransactionTemplate} 里：撤销旧留痕 → 插新留痕 → 改配置列（CAS）；</li>
 * <li>报告级多一步：重写 {@code review_mode} / {@code review_mode_effective} /
 *     {@code gate_c_bypassed} / {@code review_waiver_id} 四列。</li>
 * </ol>
 * 🔴 第 ④ 步的三件事共用<b>同一个</b> {@code at}：各自取一次 {@code now()}
 * 会差几毫秒，于是存在一个瞬间「旧的降级已到终点、新的恢复还没生效」，
 * 而那一瞬间里创建的报告解析出来的档位<b>无从解释</b>
 * （{@code QlzgReviewWaiverMapper#revoke} 的 {@code effectiveTo} 参数原话）。
 *
 * <h3>🔴 用 {@code TransactionTemplate} 而不是 {@code @Transactional}</h3>
 * 因为第 ③ 步必须<b>在事务之外</b>。挂注解的话第 ③ 步也在事务里，
 * 那一次插入会跟着回滚；而把校验与写入拆到两个 Bean 上、靠代理调用来获得事务边界，
 * 依赖的是「调用方不会自调用」这个<b>看不见的</b>前提
 * （同一个类里 {@code this.xxx()} 不走代理，注解静默失效）。
 * {@code TransactionTemplate} 把边界写在代码里，读代码就能看见它包住了哪几步。
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewModeServiceImpl implements QlzgReviewModeService {

    @Resource
    private QlzgOrgReviewConfigMapper qlzgOrgReviewConfigMapper;
    @Resource
    private QlzgProjectMapper qlzgProjectMapper;
    @Resource
    private QlzgReportMapper qlzgReportMapper;
    @Resource
    private QlzgReviewWaiverService qlzgReviewWaiverService;
    @Resource
    private QlzgReviewModeResolver qlzgReviewModeResolver;
    @Resource
    private TransactionTemplate transactionTemplate;

    @Override
    public QlzgOrgReviewConfigRespVO getOrgConfig() {
        QlzgOrgReviewConfigDO config = qlzgOrgReviewConfigMapper.selectCurrent();
        QlzgOrgReviewConfigRespVO vo = new QlzgOrgReviewConfigRespVO();
        vo.setConfigured(config != null);
        // 🔴 没有配置行时交给 of(null) 回落 PLATFORM_DEFAULT，
        //    与报告创建那一条路径【同一个】答案 —— 两处各写一遍的话，
        //    配置页显示 ADVISORY 而新报告按 ENFORCE 拦，两边都返回 200
        vo.setReviewMode(QlzgReviewModeEnum.of(config == null ? null : config.getReviewMode())
                .getMode());
        vo.setPlatformDefault(QlzgReviewModeEnum.PLATFORM_DEFAULT.getMode());
        vo.setStatutoryLockNoticeAt(config == null ? null : config.getStatutoryLockNoticeAt());
        vo.setStatutory(qlzgProjectMapper.countStatutoryActive() > 0);
        vo.setNoticeText(QlzgReviewNoticeText.STATUTORY_ACK_TEXT);
        vo.setDraftReportCount(qlzgReportMapper.countDraft());
        vo.setUpdatedBy(config == null ? null : config.getUpdatedBy());
        return vo;
    }

    @Override
    public Long changeOrgMode(QlzgReviewModeSaveReqVO reqVO) {
        Long tenantId = TenantContextHolder.getRequiredTenantId();
        QlzgOrgReviewConfigDO config = qlzgOrgReviewConfigMapper.selectCurrent();
        String configured = config == null ? null : config.getReviewMode();
        QlzgReviewModeEnum from = QlzgReviewModeEnum.of(configured);
        QlzgReviewModeEnum to = reqVO.toMode();
        assertChanged(QlzgWaiveScopeEnum.ORG.getDescription(), from, to);

        // 🔴 机构级的「是不是法定评估业务」只能问「本机构做不做法定业务」：
        //    机构级变更影响之后【新建】的全部报告，而那些报告属于哪个项目现在还不知道
        boolean statutory = qlzgProjectMapper.countStatutoryActive() > 0;
        LocalDateTime at = LocalDateTime.now();
        QlzgReviewWaiverRecord cmd = new QlzgReviewWaiverRecord(QlzgWaiveScopeEnum.ORG, tenantId,
                null, null, from, to, reqVO.getReason(), statutory, reqVO.acknowledged(), at);
        qlzgReviewWaiverService.assertProcedurallyCompleteAndTrace(cmd);

        Long userId = requireLoginUserId();
        return transactionTemplate.execute(status -> {
            qlzgReviewWaiverService.revokeInEffect(QlzgWaiveScopeEnum.ORG, tenantId, at, userId);
            Long waiverId = qlzgReviewWaiverService.record(cmd);
            if (config == null) {
                try {
                    qlzgOrgReviewConfigMapper.insertCurrent(tenantId, to.getMode(), userId,
                            noticeAt(cmd, null));
                } catch (DuplicateKeyException ex) {
                    // 🔴 uk_org 硬失败：两个技术负责人同时首次配置。
                    //    静默改成「再读一次然后 CAS」的话，一个人的档位会被另一个人覆盖，
                    //    而两行留痕都写着「我把档位从 ADVISORY 改成了 X」—— 其中一行是假的
                    throw exception(REVIEW_MODE_CONFIG_CONCURRENT,
                            "另一个人刚刚为本机构建立了配置行");
                }
            } else {
                int affected = qlzgOrgReviewConfigMapper.casReviewMode(config.getId(), configured,
                        to.getMode(), userId, noticeAt(cmd, config.getStatutoryLockNoticeAt()));
                if (affected == 0) {
                    throw exception(REVIEW_MODE_CONFIG_CONCURRENT,
                            "你读到的是 " + from.getMode() + "，库里现在是 " + currentOrgMode());
                }
            }
            return waiverId;
        });
    }

    @Override
    public Long changeProjectMode(QlzgProjectReviewModeSaveReqVO reqVO) {
        QlzgProjectDO project = qlzgProjectMapper.selectById(reqVO.getProjectId());
        if (project == null) {
            throw exception(PROJECT_NOT_EXISTS);
        }
        Long userId = requireLoginUserId();
        assertNotAppraiser(project, userId);

        // 🔴 from / to 都是「本项目之后新建报告会拿到的档位」，不是那一列的字面值：
        //    列可空 = 继承机构级，于是清空与保持为空是同一个状态，
        //    按字面值比会把「已经是继承、又提交一次 INHERIT」判成一次变更
        QlzgReviewModeEnum inherited = qlzgReviewModeResolver.resolveFromOrg().mode();
        QlzgReviewModeEnum from = StrUtil.isNotBlank(project.getReviewMode())
                ? QlzgReviewModeEnum.of(project.getReviewMode()) : inherited;
        QlzgReviewModeEnum to = reqVO.inherits() ? inherited : reqVO.toMode();
        assertChanged(QlzgWaiveScopeEnum.PROJECT.getDescription(), from, to);

        boolean statutory = Boolean.TRUE.equals(project.getIsStatutory());
        LocalDateTime at = LocalDateTime.now();
        QlzgReviewWaiverRecord cmd = new QlzgReviewWaiverRecord(QlzgWaiveScopeEnum.PROJECT,
                project.getId(), null, project.getId(), from, to, reqVO.getReason(),
                statutory, reqVO.acknowledged(), at);
        qlzgReviewWaiverService.assertProcedurallyCompleteAndTrace(cmd);

        return transactionTemplate.execute(status -> {
            qlzgReviewWaiverService.revokeInEffect(QlzgWaiveScopeEnum.PROJECT, project.getId(),
                    at, userId);
            Long waiverId = qlzgReviewWaiverService.record(cmd);
            String column = reqVO.inherits() ? null : to.getMode();
            int affected = qlzgProjectMapper.casReviewMode(project.getId(),
                    project.getReviewMode(), column);
            if (affected == 0) {
                throw exception(REVIEW_MODE_CONFIG_CONCURRENT,
                        "你读到的是 " + from.getMode() + "，库里现在是 "
                                + currentProjectMode(project.getId()));
            }
            // 🔴 刻意【不】重算本项目下已存在的报告：项目级变更不追溯
            //    （QlzgWaiveScopeEnum#prospectiveOnly）。顺手重算的话，
            //    一批在编报告会在评估师不知情的情况下突然多出一道拦人的闸，
            //    而报错指着复核规则
            return waiverId;
        });
    }

    @Override
    public Long changeReportMode(QlzgReportReviewModeSaveReqVO reqVO) {
        QlzgReportDO report = qlzgReportMapper.selectById(reqVO.getReportId());
        if (report == null) {
            throw exception(REPORT_NOT_EXISTS);
        }
        QlzgReportStatusEnum reportStatus = QlzgReportStatusEnum.of(report.getStatus());
        if (reportStatus == null || !reportStatus.editable()) {
            throw exception(REVIEW_MODE_REPORT_NOT_DRAFT, report.getReportNo(),
                    reportStatus == null ? report.getStatus() : reportStatus.getDescription());
        }
        QlzgProjectDO project = qlzgProjectMapper.selectById(report.getProjectId());
        if (project == null) {
            throw exception(PROJECT_NOT_EXISTS);
        }
        Long userId = requireLoginUserId();
        assertNotAppraiser(project, userId);

        // 🔴 from 取 review_mode_effective（冻结的那一列），不是 review_mode：
        //    档案要回答的是「这份报告的复核当时是开还是关」，
        //    而 review_mode 为空时答案是「跟着项目走」—— 那不是档案能念的一个档位
        QlzgReviewModeEnum from = QlzgReviewModeEnum.of(report.getReviewModeEffective());
        // 🔴 继承那一支【只解析一次】，to 与随后写进报告四列的解析结果是同一个对象。
        //    在事务里再解析一次的话，两次读之间机构级配置可以被别人改掉，
        //    于是留痕写着「改成 ADVISORY」而 review_mode_effective 写着 ENFORCE ——
        //    两行都在库里、都看着完全正常，而它们说的是两件相反的事
        QlzgReviewModeResolution inherited = reqVO.inherits()
                ? qlzgReviewModeResolver.resolveFromProject(project) : null;
        QlzgReviewModeEnum to = inherited != null ? inherited.mode() : reqVO.toMode();
        assertChanged(QlzgWaiveScopeEnum.REPORT.getDescription(), from, to);

        boolean statutory = Boolean.TRUE.equals(project.getIsStatutory());
        LocalDateTime at = LocalDateTime.now();
        QlzgReviewWaiverRecord cmd = new QlzgReviewWaiverRecord(QlzgWaiveScopeEnum.REPORT,
                report.getId(), report.getId(), project.getId(), from, to, reqVO.getReason(),
                statutory, reqVO.acknowledged(), at);
        qlzgReviewWaiverService.assertProcedurallyCompleteAndTrace(cmd);

        return transactionTemplate.execute(status -> {
            qlzgReviewWaiverService.revokeInEffect(QlzgWaiveScopeEnum.REPORT, report.getId(),
                    at, userId);
            Long waiverId = qlzgReviewWaiverService.record(cmd);
            // 🔴 显式声明档位时，review_waiver_id 一律指向【本次刚插的那一行】，
            //    不只在目标是 OFF 时才指：那一列的语义是「授权这份报告当前档位的决定」，
            //    而本次那一行的 to_mode 就等于当前档位。
            //    与 QlzgReviewModeResolver#findAuthorizingWaiver 同一条判据
            //    （它也是按 to_mode == 解析出的档位 找行），
            //    于是「创建时解析出来的」与「报告级改出来的」两种报告在这一列上口径一致。
            //    ⚠️ 指向一行 to_mode = 'ENFORCE' 的恢复记录不会骗到 requireTraced：
            //    它第一个判的就是「报告是不是 OFF」，ENFORCE 的报告压根走不到读留痕那一步
            QlzgReviewModeResolution resolution = inherited != null ? inherited
                    : new QlzgReviewModeResolution(to, QlzgReviewModeSourceEnum.REPORT, waiverId);
            if (resolution.offWithoutWaiver()) {
                // 🔴 解析出 OFF 却找不到授权它的那一行：有人绕过本 Service 直接改了
                //    qlzg_project.review_mode 或 qlzg_org_review_config.review_mode。
                //    这里【只 WARN 不拦】—— 拦住的话这份报告定不了稿，
                //    而报错会说「没有留痕」，用户完全无从下手；
                //    WARN 之后 I5-d 的闸 C 会在定稿那一刻抛 REVIEW_OFF_UNTRACED，
                //    那时报告已经在他手上、报错指着具体的那一份
                log.warn("[changeReportMode][报告({}) 解析出 OFF 但没有授权它的留痕行，"
                        + "review_waiver_id 将为空：请检查 qlzg_project.review_mode 与 "
                        + "qlzg_org_review_config.review_mode 是否被绕过 Service 直接改过]",
                        report.getId());
            }
            int affected = qlzgReportMapper.updateReviewModeSnapshot(report.getId(),
                    reqVO.inherits() ? null : to.getMode(),
                    resolution.mode().getMode(), resolution.gateCBypassed(),
                    resolution.waiverId());
            if (affected == 0) {
                throw exception(REVIEW_MODE_CONFIG_CONCURRENT,
                        "报告（" + report.getReportNo() + "）已经不是草稿状态");
            }
            return waiverId;
        });
    }

    /**
     * {@code from == to} 不是「无事发生」，是一次<b>要被拒绝</b>的提交
     *
     * <p>🔴 理由写在 {@code ErrorCodeConstants#REVIEW_MODE_UNCHANGED} 上，
     * 这里只记实现侧的一条：本方法必须在
     * {@code assertProcedurallyCompleteAndTrace} <b>之前</b>调 ——
     * 档位没动就不是一次配置动作，为它写一行「程序性拒绝」的留痕
     * 会让配置页的历史列表里多出一行与「有人试图关掉复核」毫无关系的噪音，
     * 而那一行恰恰是该列表里<b>最</b>该被看见的东西
     */
    private void assertChanged(String scopeName, QlzgReviewModeEnum from, QlzgReviewModeEnum to) {
        if (from == to) {
            throw exception(REVIEW_MODE_UNCHANGED, scopeName, from.getMode());
        }
    }

    /**
     * 承办评估师本人不得变更本项目 / 本报告的档位（§11.9.2.7 第 3 条）
     *
     * <p>🔴 只对 PROJECT / REPORT 两级调它。机构级<b>不是</b>放宽，
     * 而是这条判据在机构级<b>无法求值</b>：一个人可能同时是 A 项目的承办评估师
     * 与 B 项目的技术负责人，拿哪一个项目来判都是错的
     * （{@link QlzgWaiveScopeEnum#checkableAgainstProjectAppraisers()} 的注释）
     *
     * <p>⚠️ {@code appraiser_user_ids} 为空时<b>放行</b>：
     * 一个还没指派承办评估师的项目，没有「自己关自己那份」这回事。
     * 而拦下来的话，项目负责人连自己项目的档位都改不了，
     * 报错却说「你是承办评估师之一」—— 一句他能一眼看出是假话的解释
     */
    private void assertNotAppraiser(QlzgProjectDO project, Long userId) {
        List<Long> appraisers = project.getAppraiserUserIds();
        if (userId != null && appraisers != null && appraisers.contains(userId)) {
            throw exception(REVIEW_MODE_CHANGE_BY_APPRAISER, project.getProjectNo());
        }
    }

    /**
     * {@code statutory_lock_notice_at} 该不该在本次写入
     *
     * <p>🔴 只在「本次确实弹过法定告知」且「那一列还是空」时返回当前时刻，
     * 其余返回 {@code null}（= 不碰那一列）。
     * 判据用 {@link QlzgReviewWaiverRecord#requiresAck()} 而不是
     * 「首次配置」：本机构第一次改档位时可能压根不涉及法定业务，
     * 那次告知<b>没有弹过</b>，把时刻写上去就是在档案里记一件没发生的事 ——
     * 而那一列是「V5 撤掉代码硬锁、改成告知 + 勾选 + 留痕」这个论证的证据
     * （{@code QlzgOrgReviewConfigDO#statutoryLockNoticeAt} 的注释）
     *
     * <p>🔴 只写一次、<b>永不覆盖</b>：覆盖之后它就从「第一次被告知」
     * 变成「最近一次被告知」，而论证依赖的是前者
     */
    private LocalDateTime noticeAt(QlzgReviewWaiverRecord cmd, LocalDateTime existing) {
        if (existing != null || !cmd.requiresAck()) {
            return null;
        }
        return cmd.effectiveFrom();
    }

    /**
     * CAS 失败时重读一次机构级档位，只为把「库里现在是什么」写进报错
     *
     * <p>🔴 走 {@link QlzgReviewModeEnum#of}：那一列是 {@code NOT NULL DEFAULT 'ADVISORY'}，
     * 读出空白只可能是配置行被人删了，此时如实报平台默认值比把 {@code null}
     * 拼进句子更有解释力（「库里现在是 null」会让用户去查数据库连接）
     */
    private String currentOrgMode() {
        return QlzgReviewModeEnum.of(qlzgOrgReviewConfigMapper.selectReviewMode()).getMode();
    }

    /**
     * CAS 失败时重读一次项目级档位，同上
     *
     * <p>🔴 查不到时返回一句说明而<b>不</b>抛 {@code PROJECT_NOT_EXISTS}：
     * 这一段代码正走在<b>抛异常的途中</b>，在这里再抛一个别的异常，
     * 用户看到的就是「项目不存在」而真相是「两个人同时改了档位」——
     * 于是他会去查项目为什么没了，而那正是本次报错本来要说清楚的事的反面
     */
    private String currentProjectMode(Long projectId) {
        QlzgProjectDO latest = qlzgProjectMapper.selectById(projectId);
        return latest == null ? "（项目已不存在）"
                : QlzgReviewModeEnum.of(latest.getReviewMode()).getMode();
    }

    private Long requireLoginUserId() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            throw new IllegalStateException("变更复核档位需要登录上下文：留痕行的 waived_by 与"
                    + "配置行的 updated_by 都是责任落点，拿不到操作人就必须停下来");
        }
        return userId;
    }

}
