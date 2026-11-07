package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewRunRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.review.vo.QlzgReviewWorkbenchRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewRunMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgModuleEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewRunStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import cn.enlev.ainb.module.qlzg.framework.modules.QlzgModuleGate;
import cn.enlev.ainb.module.qlzg.service.reviewrule.QlzgReviewRuleService;
import cn.hutool.core.util.StrUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NOT_EXISTS;

/**
 * 复核工作台读侧 Service 实现
 *
 * <h3>🔴 四个「中文名」一律<b>不采信</b>枚举 {@code of(...)} 的回落值</h3>
 * 本模块四个枚举的 {@code of} 各自有一个<b>刻意</b>的回落：
 * 严重度回落 BLOCK、运行结局回落 FAILED、档位回落 ADVISORY、报告状态回落 null。
 * 用在<b>判定</b>上它们都是对的（回落的方向一律落在「会被看见」的那一侧），
 * 但用在<b>显示</b>上会把一行坏数据说成一件没发生的事 ——
 * 而工作台正是发现「这一行被写坏了」的唯一场合。
 * 于是判据仍走 {@code of(...)}（它是取值的唯一权威），只是不采信它的回落：
 * 回落发生过 ⟺ {@code of(raw)} 的码与 {@code raw} 不等，此时下发<b>原串</b>。
 * 与 {@code QlzgReviewConfigController#scopeNameOf}、
 * {@code QlzgReviewWaiverRespVO} 的 {@code fromMode} / {@code toMode} 是同一条纪律。
 *
 * <h3>🔴 {@code blocksFinalizeNow} 逐行下发，<b>不</b>让前端自己重算</h3>
 * 判据是「命中 + 是 BLOCK + 未合法豁免」三个条件同时成立
 * （{@link QlzgReviewRunDO#blocksFinalizeNow()}），
 * 而它在库里已经有一份拷贝（闸 C 现算的那一次）。
 * 前端再写一份的话就是第三份，而三份里最容易漏的是 {@code wasHit()} ——
 * 漏掉它的后果是「没命中的 BLOCK 规则也在拦人」，
 * 一次运行里 48 条规则大多数是没命中的，于是报告永远定不了稿，
 * 报错却说「还有 30 条 BLOCK 未清零」，排查方向整个跑偏。
 *
 * @author 走进新时代
 */
@Service
@Validated
@QlzgModuleGate(QlzgModuleEnum.REVIEW)
public class QlzgReviewQueryServiceImpl implements QlzgReviewQueryService {

    @Resource
    private QlzgReportMapper qlzgReportMapper;
    @Resource
    private QlzgReviewMapper qlzgReviewMapper;
    @Resource
    private QlzgReviewRunMapper qlzgReviewRunMapper;
    @Resource
    private QlzgReviewRuleService qlzgReviewRuleService;

    @Override
    public QlzgReviewRespVO getLatestReview(Long reportId) {
        // 🔴 这一趟「报告存在吗」的查询是必要的，尽管它只为报错服务：
        //    不查的话，一个写错的 reportId 走到 selectLatestByReportId 同样返回 null，
        //    而 null 在本方法里是「从来没被复核过」这个【合法】状态 ——
        //    前端对它的正确处置是【一条都不显示】，于是一次输错编号得到的是一个安静的空页面。
        //    查一次是主键命中，成本可以忽略
        if (qlzgReportMapper.selectById(reportId) == null) {
            throw exception(REPORT_NOT_EXISTS);
        }
        // ⚠️ 这里【可以】用 selectLatestByReportId，与 getWorkbench 刻意不用它并不矛盾：
        //    工作台要同时给「运行头」与「明细清单」，两者必须指向同一次运行，
        //    分两次查才会在中间插进一次新运行；本方法只有一个运行头，没有第二个东西要与它对齐
        QlzgReviewDO latest = qlzgReviewMapper.selectLatestByReportId(reportId);
        if (latest == null) {
            return null;
        }
        // 🔴 与 getWorkbench 共用 toReviewRespVO 与 countUnwaivedBlocks 这两份装配，
        //    黄条上的数与工作台清单里的行数才不会漂开（接口上那句承诺的落点）
        return toReviewRespVO(latest, countUnwaivedBlocks(latest.getId()));
    }

    @Override
    public QlzgReviewWorkbenchRespVO getWorkbench(Long reportId) {
        QlzgReportDO report = qlzgReportMapper.selectById(reportId);
        if (report == null) {
            throw exception(REPORT_NOT_EXISTS);
        }

        QlzgReviewWorkbenchRespVO respVO = new QlzgReviewWorkbenchRespVO();
        fillReportContext(respVO, report);

        // 🔴 一次查完历次运行头，latest 就是它的第一行（不再单独查 selectLatestByReportId，
        //    理由见接口类注释第三段：分两次查的话中间可能插进一次新的运行，
        //    于是运行头与明细清单指向两次不同的运行）
        List<QlzgReviewDO> reviews = qlzgReviewMapper.selectListByReportId(reportId);
        List<QlzgReviewRespVO> history = new ArrayList<>(reviews.size());
        for (QlzgReviewDO review : reviews) {
            // 🔴 历史清单里的 blockCountUnwaived 一律留 null：
            //    那要按 review_id 逐次现算（每次一趟索引），而闸 C 只读最新一次。
            //    null 与 0 的区别是实质性的 —— 0 会读成「那一次也清零了」，
            //    而那是一句没有人查过的话
            history.add(toReviewRespVO(review, null));
        }
        respVO.setHistory(history);

        QlzgReviewDO latest = reviews.isEmpty() ? null : reviews.get(0);
        if (latest != null) {
            respVO.setLatest(toReviewRespVO(latest, countUnwaivedBlocks(latest.getId())));
            respVO.setRuns(toRunRespVOList(qlzgReviewRunMapper.selectListByReviewId(latest.getId())));
        } else {
            // 🔴 「从来没被复核过」：latest 为 null 而 runs 是【空清单】不是 null。
            //    前端对 null 清单的常见处置是「不渲染」，于是这一屏看起来像加载失败
            respVO.setRuns(List.of());
        }

        String current = qlzgReviewRuleService.getCurrentRuleSetVersion();
        respVO.setCurrentRuleSetVersion(current);
        respVO.setRuleSetVersionChanged(ruleSetVersionChanged(respVO.getLatest(), current));
        return respVO;
    }

    // ==================== 装配 ====================

    private void fillReportContext(QlzgReviewWorkbenchRespVO respVO, QlzgReportDO report) {
        respVO.setReportId(report.getId());
        respVO.setReportNo(report.getReportNo());
        respVO.setReportTitle(report.getTitle());
        respVO.setReportStatus(report.getStatus());
        respVO.setReportStatusName(reportStatusNameOf(report.getStatus()));
        respVO.setVersionNo(report.getVersionNo());

        String mode = report.getReviewModeEffective();
        respVO.setReviewModeEffective(mode);
        respVO.setReviewModeEffectiveName(modeNameOf(mode));
        // 🔴 判据用 runsRules()（= 不是 OFF）：工作台显示的是规则的结果，
        //    规则不跑就没有东西可显示。§11.9.2.6 第 8 条要求的正是「OFF 下入口隐藏」，
        //    而 ADVISORY 下 runsRules() 为真 —— 那一档【照跑不拦】，
        //    清单与逐条豁免全都还在，只有「定稿」按钮不再被禁用
        respVO.setWorkbenchVisible(QlzgReviewModeEnum.of(mode).runsRules());
        respVO.setGateCBypassed(Boolean.TRUE.equals(report.getGateCBypassed()));
        respVO.setGateCBypassedRunId(report.getGateCBypassedRunId());
    }

    /**
     * 未清零的 BLOCK 条数 —— 🔴 与 {@code QlzgReviewGateServiceImpl} 用的是<b>同一条</b>读法
     *
     * <p>按 {@code idx_review_severity(review_id, severity, hit)} 取回「BLOCK 且命中」的行，
     * 再在内存里用 {@link QlzgReviewRunDO#blocksFinalizeNow()} 剔掉已合法豁免的。
     * 🔴 {@code waived} <b>刻意不进</b> WHERE：那一列不在索引里，
     * 拼进去的话 MySQL 一旦改判就会放弃这个索引改走全表扫
     * （{@code QlzgReviewRunMapper#selectBlockingRows} 的注释）
     */
    private int countUnwaivedBlocks(Long reviewId) {
        int count = 0;
        for (QlzgReviewRunDO row : qlzgReviewRunMapper.selectBlockingRows(reviewId)) {
            if (row.blocksFinalizeNow()) {
                count++;
            }
        }
        return count;
    }

    private QlzgReviewRespVO toReviewRespVO(QlzgReviewDO review, Integer blockCountUnwaived) {
        QlzgReviewRespVO respVO = new QlzgReviewRespVO();
        respVO.setId(review.getId());
        respVO.setReportId(review.getReportId());
        respVO.setReportVersionId(review.getReportVersionId());
        respVO.setRunNo(review.getRunNo());
        respVO.setRuleSetVersion(review.getRuleSetVersion());
        respVO.setTotalRules(review.getTotalRules());
        respVO.setBlockCount(review.getBlockCount());
        respVO.setWarnCount(review.getWarnCount());
        respVO.setInfoCount(review.getInfoCount());
        respVO.setBlockCountUnwaived(blockCountUnwaived);
        respVO.setPassed(review.getPassed());
        respVO.setRunStatus(review.getRunStatus());
        respVO.setRunStatusName(runStatusNameOf(review.getRunStatus()));
        respVO.setGateCMode(review.getGateCMode());
        respVO.setGateCModeName(modeNameOf(review.getGateCMode()));
        respVO.setDurationMs(review.getDurationMs());
        respVO.setTriggeredBy(review.getTriggeredBy());
        respVO.setTriggeredAt(review.getTriggeredAt());
        return respVO;
    }

    private List<QlzgReviewRunRespVO> toRunRespVOList(List<QlzgReviewRunDO> rows) {
        List<QlzgReviewRunRespVO> result = new ArrayList<>(rows.size());
        for (QlzgReviewRunDO row : rows) {
            QlzgReviewRunRespVO respVO = new QlzgReviewRunRespVO();
            respVO.setId(row.getId());
            respVO.setRuleCode(row.getRuleCode());
            // 🔴 severity 原样下发、不回落：这一列【可空】且空是合法的
            //    （NO_RULES 那一行，或规则行自己的 severity 是空串），
            //    而 QlzgRuleSeverityEnum#of 对认不出的取值回落 BLOCK ——
            //    回落之后一行坏数据在档案页上显示成「阻断」，凭空多拦一道闸
            respVO.setSeverity(row.getSeverity());
            respVO.setSeverityName(severityNameOf(row.getSeverity()));
            respVO.setHit(row.wasHit());
            respVO.setErrored(row.errored());
            respVO.setErrorMsg(row.getErrorMsg());
            respVO.setHitDetail(row.getHitDetail());
            respVO.setSectionCode(row.getSectionCode());
            respVO.setFieldKey(row.getFieldKey());
            respVO.setLocatable(row.getSectionCode() != null || row.getFieldKey() != null);
            respVO.setMessage(row.getMessage());
            respVO.setSuggestion(row.getSuggestion());
            // 🔴 waived 与 waivedProperly 同时下发：两者会不一致，
            //    而那一行「waived = 1 但理由是空的」坏行正是靠这个不一致才看得见
            respVO.setWaived(Integer.valueOf(QlzgReviewRunDO.FLAG_TRUE).equals(row.getWaived()));
            respVO.setWaivedProperly(row.waivedProperly());
            respVO.setWaivedBy(row.getWaivedBy());
            respVO.setWaiveReason(row.getWaiveReason());
            respVO.setBlocksFinalizeNow(row.blocksFinalizeNow());
            respVO.setUpdateTime(row.getUpdateTime());
            result.add(respVO);
        }
        return result;
    }

    /**
     * 🔴 {@code latest} 为 null、或它的指纹为 null（OFF 档的 SKIPPED 行）时一律返回 false
     *
     * <p>「没查过」与「按另一批规则查过」是两件事：前者不该亮红点，
     * 它该亮的是报告页那条常驻灰条（§11.9.2.6 第 4 条）。
     * 拿 null 去比会得到 true，于是一份 OFF 档的报告在档案页上同时亮着
     * 「本机构已关闭机器复核」与「这份报告是按另一批规则判的」——
     * 后半句是假的：它一条规则都没判过
     */
    private boolean ruleSetVersionChanged(QlzgReviewRespVO latest, String current) {
        if (latest == null || StrUtil.isBlank(latest.getRuleSetVersion())) {
            return false;
        }
        return !Objects.equals(latest.getRuleSetVersion(), current);
    }

    // ==================== 中文名 ====================

    private String severityNameOf(String raw) {
        if (StrUtil.isBlank(raw)) {
            return raw;
        }
        QlzgRuleSeverityEnum severity = QlzgRuleSeverityEnum.of(raw);
        return Objects.equals(severity.getSeverity(), raw) ? severity.getDescription() : raw;
    }

    private String runStatusNameOf(String raw) {
        if (StrUtil.isBlank(raw)) {
            return raw;
        }
        QlzgReviewRunStatusEnum status = QlzgReviewRunStatusEnum.of(raw);
        return Objects.equals(status.getStatus(), raw) ? status.getDescription() : raw;
    }

    private String modeNameOf(String raw) {
        if (StrUtil.isBlank(raw)) {
            return raw;
        }
        QlzgReviewModeEnum mode = QlzgReviewModeEnum.of(raw);
        return Objects.equals(mode.getMode(), raw) ? mode.getDescription() : raw;
    }

    /**
     * ⚠️ 这一个与上面三个<b>形状不同</b>：{@link QlzgReportStatusEnum#of} 对认不出的取值
     * 返回 {@code null} 而不是回落某一档，所以判据是「of 返回了 null」
     */
    private String reportStatusNameOf(String raw) {
        QlzgReportStatusEnum status = QlzgReportStatusEnum.of(raw);
        return status == null ? raw : status.getDescription();
    }

}
