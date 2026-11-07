package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionDiffRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVersionRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportVersionMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.enlev.ainb.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_VERSION_NOT_EXISTS;

/**
 * 报告版本读侧 Service 的实现，见接口注释
 *
 * @author 走进新时代
 */
@Service
@Validated
@Slf4j
public class QlzgReportVersionServiceImpl implements QlzgReportVersionService {

    @Resource
    private QlzgReportVersionMapper reportVersionMapper;
    /**
     * 🔴 只为了两件事：验报告存在（不存在时报 {@code REPORT_NOT_EXISTS} 而不是给一份空清单），
     * 以及拿 {@code current_version_id} 标出「当前是哪一版」。
     * 不复用它的任何写方法 —— 见接口注释里那条纪律
     */
    @Resource
    private QlzgReportService reportService;

    @Override
    public List<QlzgReportVersionRespVO> getVersionList(Long reportId) {
        QlzgReportDO report = reportService.validateReportExists(reportId);
        List<QlzgReportVersionDO> versions = reportVersionMapper.selectListByReportId(reportId);
        // 🔴 「有没有上一版可比」按<b>清单里实际有哪几个版本号</b>判，不按 versionNo > 1 判：
        //    版本号只增不回退，正常情况两者等价，而缺号（档案被动过）时前者会如实说「比不了」，
        //    后者会让 /version/diff 去查一行不存在的版本、报出一句「第 N 版不存在」——
        //    在清单页上那句话读起来像是这个功能坏了
        Set<Integer> present = new HashSet<>(versions.size() * 2);
        for (QlzgReportVersionDO version : versions) {
            present.add(version.getVersionNo());
        }
        List<QlzgReportVersionRespVO> list = new ArrayList<>(versions.size());
        for (QlzgReportVersionDO version : versions) {
            QlzgReportVersionRespVO vo = new QlzgReportVersionRespVO();
            vo.setId(version.getId());
            vo.setReportId(version.getReportId());
            vo.setVersionNo(version.getVersionNo());
            vo.setChangeSummary(version.getChangeSummary());
            vo.setWordFileId(version.getWordFileId());
            vo.setExcelFileId(version.getExcelFileId());
            vo.setPdfFileId(version.getPdfFileId());
            vo.setCreateTime(version.getCreateTime());
            vo.setCreator(version.getCreator());
            vo.setCurrent(version.getId().equals(report.getCurrentVersionId()));
            vo.setDiffable(present.contains(version.getVersionNo() - 1));
            list.add(vo);
        }
        return list;
    }

    @Override
    public QlzgReportVersionDiffRespVO getVersionDiff(Long reportId, Integer versionNo) {
        reportService.validateReportExists(reportId);
        QlzgReportVersionDO to = requireVersion(reportId, versionNo);

        QlzgReportVersionDiffRespVO vo;
        Integer fromVersionNo = versionNo - 1;
        QlzgReportVersionDO from = fromVersionNo < 1 ? null : requireVersion(reportId, fromVersionNo);
        if (from == null) {
            vo = firstVersionDiff(QlzgReportSnapshot.parse(to.getSnapshotJson()));
        } else {
            vo = QlzgReportVersionDiff.diff(QlzgReportSnapshot.parse(from.getSnapshotJson()),
                    QlzgReportSnapshot.parse(to.getSnapshotJson()));
            vo.setFromVersionNo(from.getVersionNo());
            vo.setFromVersionId(from.getId());
        }
        vo.setReportId(reportId);
        vo.setToVersionNo(to.getVersionNo());
        vo.setToVersionId(to.getId());
        vo.setFirstVersion(from == null);
        vo.setToChangeSummary(to.getChangeSummary());
        return vo;
    }

    /**
     * 第 1 版：两个 diff 清单都是空的，而「空」的含义是<b>没有可比的上文</b>
     *
     * <p>🔴 两个 {@code comparable} 都给 {@code false} 并各带一句理由，
     * 于是前端只需要一条规则：{@code comparable == false} 就把那句理由印出来。
     * 让它们为 {@code true} 的话，界面上就得为「第 1 版」单独写一条分支，
     * 而少写那条分支的结果是显示成「本版没有变更」——
     * 复核人看完会签字，签的是一份没有比对过的东西
     *
     * <p>🔴 {@code templateVersionChanged} 留 {@code null}（不设），理由与
     * {@code QlzgReportVersionDiffRespVO} 上那一列的注释同一条：
     * 没有上一版就没有「换了没有」这个事实，报 {@code false} 是把「不知道」说成「没变」。
     * 而 {@code toTemplateVersionId} 照给 —— 「这一版是按哪一版版式渲染的」是一句独立的事实
     */
    private static QlzgReportVersionDiffRespVO firstVersionDiff(QlzgReportSnapshot to) {
        String reason = "这是第 1 版，没有可比的上文——红标比的是「改了什么」，而第 1 版之前没有东西";
        QlzgReportVersionDiffRespVO vo = new QlzgReportVersionDiffRespVO();
        vo.setFieldComparable(false);
        vo.setFieldNotComparableReason(reason);
        vo.setSectionComparable(false);
        vo.setSectionNotComparableReason(reason);
        vo.setToTemplateVersionId(to.getTemplateVersionId());
        vo.setFieldDiff(List.of());
        vo.setSectionDiff(List.of());
        vo.setChangedFieldCount(0);
        vo.setChangedParagraphCount(0);
        vo.setChangedSectionCount(0);
        return vo;
    }

    /**
     * 🔴 缺号也走这一个错误码：版本号只增不回退，
     * 「第 3 版在、第 2 版不在」意味着档案被动过，而那是要报出来的事实，不是要兜住的意外
     */
    private QlzgReportVersionDO requireVersion(Long reportId, Integer versionNo) {
        QlzgReportVersionDO version = reportVersionMapper.selectByReportIdAndVersionNo(reportId, versionNo);
        if (version == null) {
            throw exception(REPORT_VERSION_NOT_EXISTS, reportId, versionNo);
        }
        return version;
    }

}
