package cn.enlev.ainb.module.qlzg.service.caseinfo;

import cn.enlev.ainb.module.qlzg.controller.admin.caseinfo.vo.QlzgCaseSourceSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.caseinfo.QlzgCaseSourceDO;
import jakarta.validation.Valid;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 案例数据来源 Service
 *
 * <h3>🔴 没有分页，只有 {@link #getVisibleSourceList()}</h3>
 * 一家机构的数据源是<b>几十行</b>量级（第三方 API 两三家、公开披露四五个渠道、
 * 政府发布两三个口径），不是委托方那种上万行的主数据。
 * 为几十行做分页的代价是：管理页要翻页才能看全、
 * 导入向导的下拉框要么分页要么自己再拉一次全量 ——
 * 而「下拉框里的数据源」与「管理页里的数据源」是同一批行，
 * 两份取数逻辑一定会漂，漂了的表现是「向导里能选到管理页上看不见的那个」。
 *
 * <p>🔴 返回的列表<b>不过滤 {@code status}</b>，理由见
 * {@code QlzgCaseSourceMapper#selectVisibleList}：导入向导要「启用的」，
 * 案例详情页要「启用的 + 停用的」（停用的源，历史案例的出处仍要显示）。
 * 两个需求都真实，由调用方自己过滤。
 *
 * @author 走进新时代
 */
public interface QlzgCaseSourceService {

    /**
     * 创建数据源
     *
     * @return 编号
     */
    Long createCaseSource(@Valid QlzgCaseSourceSaveReqVO reqVO);

    /**
     * 更新数据源
     *
     * <p>🔴 {@code sourceCode} 与 {@code tenant_id} 都改不了，理由分别见
     * {@code QlzgCaseSourceSaveReqVO} 与 {@code QlzgCaseSourceDO} 的类注释。
     */
    void updateCaseSource(@Valid QlzgCaseSourceSaveReqVO reqVO);

    /**
     * 启用 / 停用
     *
     * <p>🔴 停用<b>不</b>删行：已经引用了这个数据源的历史案例仍然要能显示出处，
     * 停用只是「不再允许新案例挂上来」。
     */
    void updateCaseSourceStatus(Long id, Integer status);

    /**
     * 删除数据源
     *
     * <p>🔴 名下还挂着案例（<b>跨租户</b>数，因为平台预置源会被所有机构引用）时
     * 抛 {@code CASE_SOURCE_HAS_CASE}，让用户改用停用。
     */
    void deleteCaseSource(Long id);

    /**
     * 取当前机构可见的数据源列表（平台预置 + 自建），不过滤 {@code status}
     */
    List<QlzgCaseSourceDO> getVisibleSourceList();

    /**
     * 取当前机构可见的数据源，取不到抛 {@code CASE_SOURCE_NOT_EXISTS}
     *
     * <p>🔴 挂案例（{@code QlzgCaseServiceImpl}）与批量导入（I2-d）都必须走这个方法，
     * 而不是 {@code selectVisibleById} 后自己判空：
     * 少写一个判空的表现是案例存下来了、{@code source_id} 指向一个别的机构的源，
     * 而报告里那句「来源为 XXX」会拼出<b>别人家</b>的署名文本。
     */
    QlzgCaseSourceDO validateCaseSourceExists(Long id);

    /**
     * 按来源码取（Excel 导入模板的「数据源」列填的是码，不是 id）
     *
     * @return 不存在或不属于本机构时返回 {@code null}。🔴 刻意不抛：
     *         导入是<b>行级</b>报错的（§11.2.3），一行认不出来源码要落成
     *         {@code CASE_IMPORT_ROW_FAILED} 带着行号回传，
     *         而不是让整批 200 条一起失败
     */
    QlzgCaseSourceDO getVisibleSourceByCode(String sourceCode);

    /**
     * 批量取，返回 {@code id -> DO}
     *
     * <p>🔴 只给列表页拼「数据源名称」用，<b>不要</b>拿它做存在性校验 ——
     * 它刻意不抛，少一个 id 就少一个 entry，调用方看不出是「不存在」还是「不是你的」。
     * 校验一律走 {@link #validateCaseSourceExists}。
     */
    Map<Long, QlzgCaseSourceDO> getCaseSourceMap(Collection<Long> ids);

}
