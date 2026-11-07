package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewRunMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.List;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_ALREADY_WAIVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_NOT_HIT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_NOT_WAIVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_ROW_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_BY_APPRAISER;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_NOT_BLOCK;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_REASON_TOO_LONG;

/**
 * BLOCK 逐条豁免 Service 实现
 *
 * <h3>🔴 两个方法都<b>不带</b> {@code @Transactional}，这是刻意的</h3>
 * 各自只有<b>一条</b> UPDATE（三列在同一条语句里写，
 * {@code QlzgReviewRunMapper#markWaived} 的注释点名要求），
 * 单条语句本来就是原子的。挂注解的话它会被卷进调用方可能存在的某个事务里，
 * 而「豁免」与「定稿」不该是一个事务：定稿失败回滚时，
 * 技术负责人刚刚做过的那个决定会跟着消失 ——
 * 他明明点了豁免、界面上也绿了，下一次打开却是未豁免，
 * 而<b>没有任何一处报错</b>。
 *
 * <h3>🔴 从明细行走到项目的三跳<b>逐跳判空</b>，但只有第一跳报「不存在」</h3>
 * {@code review_run → review → report → project}。中间两跳为 {@code null} 意味着
 * 数据被写坏了（明细行挂着一个不存在的运行头，或运行头挂着一个不存在的报告）。
 * 那种情况下<b>照样放行</b>承办评估师那道校验，理由与
 * {@code QlzgReviewModeServiceImpl#assertNotAppraiser} 对「{@code appraiser_user_ids} 为空」
 * 的处置同源：判据<b>无法求值</b>不等于判据<b>不成立</b>，
 * 而拦下来的报错会说「你是项目 X 的承办评估师」——
 * 一句连 X 都取不出来的假话，用户一眼就看出界面在胡说，
 * 于是连「不能自己放行自己」这条真正重要的纪律也一起不信了
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewRunServiceImpl implements QlzgReviewRunService {

    @Resource
    private QlzgReviewRunMapper qlzgReviewRunMapper;
    @Resource
    private QlzgReviewMapper qlzgReviewMapper;
    @Resource
    private QlzgReportMapper qlzgReportMapper;
    @Resource
    private QlzgProjectMapper qlzgProjectMapper;

    @Override
    public void waiveBlock(Long runId, String reason) {
        QlzgReviewRunDO row = requireRunRow(runId);
        // 🔴 授权在前、输入在后，理由见接口注释
        assertNotAppraiserOf(row);
        if (!row.wasHit()) {
            throw exception(REVIEW_RUN_NOT_HIT, row.getRuleCode());
        }
        if (QlzgRuleSeverityEnum.BLOCK != row.severity()) {
            // 🔴 判据走 row.severity() 而不是字符串比较：severity 可空（脚本 25），
            //    而 null 与 BLOCK 不等 ⟹ 一并拦下。那种行必然是 error 行（hit = 0），
            //    其实到不了这里（上面那道 wasHit 先拦），但两道判据各管一件事，
            //    别为了「反正走不到」把它们合并
            throw exception(REVIEW_RUN_WAIVE_NOT_BLOCK, row.getRuleCode());
        }
        if (row.getWaived() != null && row.getWaived() == QlzgReviewRunDO.FLAG_TRUE) {
            throw exception(REVIEW_RUN_ALREADY_WAIVED);
        }
        String trimmed = StrUtil.trimToNull(reason);
        if (trimmed == null || trimmed.length() < QlzgReviewWaiverDO.REASON_MIN_LENGTH) {
            throw exception(REVIEW_RUN_WAIVE_REASON_REQUIRED, QlzgReviewWaiverDO.REASON_MIN_LENGTH);
        }
        // 🔴 上限也在这里判、也在授权之后：写成 VO 上的 @Size(max = 500) 的话，
        //    Bean Validation 会在进 Controller 之前就把请求打回去，
        //    于是上面那道「承办评估师本人」的校验对这种人永远轮不到
        //    （QlzgReviewWaiverDO#REASON_MAX_LENGTH 的注释）
        if (trimmed.length() > QlzgReviewWaiverDO.REASON_MAX_LENGTH) {
            throw exception(REVIEW_RUN_WAIVE_REASON_TOO_LONG,
                    QlzgReviewWaiverDO.REASON_MAX_LENGTH, trimmed.length());
        }
        Long userId = requireLoginUserId();
        // 🔴 CAS：返回 0 说明在读与写之间有人抢先豁免了（两个人同时处置同一条）
        if (qlzgReviewRunMapper.markWaived(row.getId(), userId, trimmed) == 0) {
            throw exception(REVIEW_RUN_ALREADY_WAIVED);
        }
        log.info("[waiveBlock][明细({}) 规则({}) 已由用户({}) 豁免，理由：{}]",
                row.getId(), row.getRuleCode(), userId, trimmed);
    }

    @Override
    public void revokeWaiver(Long runId) {
        QlzgReviewRunDO row = requireRunRow(runId);
        if (row.getWaived() == null || row.getWaived() != QlzgReviewRunDO.FLAG_TRUE) {
            throw exception(REVIEW_RUN_NOT_WAIVED);
        }
        // 🔴 只把 waived 置回 0，waived_by / waive_reason 保留（revokeWaived 的注释）
        if (qlzgReviewRunMapper.revokeWaived(row.getId()) == 0) {
            throw exception(REVIEW_RUN_NOT_WAIVED);
        }
        log.info("[revokeWaiver][明细({}) 规则({}) 的豁免已撤销，原豁免人({}) 与原理由保留在行上；"
                        + "这一条重新计入闸 C]",
                row.getId(), row.getRuleCode(), row.getWaivedBy());
    }

    // ==================== 校验 ====================

    /**
     * 明细行必须存在且属于本机构
     *
     * <p>🔴 走 {@code selectById}，租户拦截器自己拼 {@code tenant_id = ?}，
     * 于是「别家机构的一行」与「不存在的一行」收到<b>同一个</b>码 ——
     * 分开报的话 {@code ?runId=<别家的>} 就成了一个能探出「那一行存在」的 oracle
     */
    private QlzgReviewRunDO requireRunRow(Long runId) {
        QlzgReviewRunDO row = runId == null ? null : qlzgReviewRunMapper.selectById(runId);
        if (row == null) {
            throw exception(REVIEW_RUN_ROW_NOT_EXISTS);
        }
        return row;
    }

    /**
     * 当前登录人<b>不得</b>是这一行所属项目的承办评估师之一
     *
     * <p>🔴 三跳任一环断了就<b>放行</b>，理由见类注释第二条
     */
    private void assertNotAppraiserOf(QlzgReviewRunDO row) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            return;
        }
        QlzgReviewDO review = qlzgReviewMapper.selectById(row.getReviewId());
        if (review == null) {
            return;
        }
        QlzgReportDO report = qlzgReportMapper.selectById(review.getReportId());
        if (report == null || report.getProjectId() == null) {
            return;
        }
        QlzgProjectDO project = qlzgProjectMapper.selectById(report.getProjectId());
        if (project == null) {
            return;
        }
        List<Long> appraisers = project.getAppraiserUserIds();
        if (appraisers != null && appraisers.contains(userId)) {
            throw exception(REVIEW_RUN_WAIVE_BY_APPRAISER, project.getProjectNo());
        }
    }

    /**
     * 取当前登录人，取不到就<b>停下来</b>
     *
     * <p>🔴 {@code waived_by} 是责任落点，拿不到操作人还继续写的话，
     * 库里那一行是「有人豁免了这条 BLOCK，但不知道是谁」——
     * 而《资产评估法》第二十六条要求的正是「责任落到人」。
     * 抛 {@code IllegalStateException} 而不是业务码：走到这里说明是<b>装配或调用位置</b>
     * 出了问题（例如在一个没有登录上下文的定时任务里调豁免），
     * 那是编程错误，不该被翻译成一句给用户看的文案
     *
     * <p>⚠️ {@code assertNotAppraiserOf} 里对 {@code userId == null} 的处置<b>相反</b>
     * （直接放行），两处不矛盾：那一处是「判据无法求值」，
     * 而这一处是「马上要把这个人的名字写进 30 年的档案」
     */
    private Long requireLoginUserId() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            throw new IllegalStateException("豁免一条 BLOCK 需要登录上下文：waived_by 是责任落点，"
                    + "拿不到操作人就必须停下来");
        }
        return userId;
    }

}
