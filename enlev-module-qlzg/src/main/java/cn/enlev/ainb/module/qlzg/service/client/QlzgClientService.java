package cn.enlev.ainb.module.qlzg.service.client;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientPageReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.client.vo.QlzgClientSaveReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.client.QlzgClientDO;
import jakarta.validation.Valid;

import java.util.Collection;
import java.util.Map;

/**
 * 委托方 Service
 *
 * @author 走进新时代
 */
public interface QlzgClientService {

    /**
     * 创建委托方
     *
     * @return 编号
     */
    Long createClient(@Valid QlzgClientSaveReqVO reqVO);

    /**
     * 更新委托方
     *
     * <p>🔴 {@code idCardNo} 与 {@code contactMobile} 走<b>三态</b>约定
     * （{@code null} 不改 / {@code ""} 清空 / 非空 覆盖），理由见
     * {@link QlzgClientSaveReqVO} 的类注释：这两列在响应体里是脱敏的，
     * 编辑表单拿不到明文，所以「表单里那个框是空的」既可能是「本来就没有」
     * 也可能是「有但不给你看」，两者必须能区分。
     */
    void updateClient(@Valid QlzgClientSaveReqVO reqVO);

    /**
     * 删除委托方
     *
     * <p>🔴 名下还有项目（含已作废的）时抛 {@code CLIENT_HAS_PROJECT}，见该错误码的注释：
     * 委托方是报告首部的署名主体，而报告要撑 30 年，主数据的生命周期必须比它更长。
     */
    void deleteClient(Long id);

    QlzgClientDO getClient(Long id);

    /**
     * 取委托方，取不到抛 {@code CLIENT_NOT_EXISTS}
     *
     * <p>🔴 立项与报告首部（R21「委托人及使用人非空」）都要走这个方法，
     * 而不是 {@link #getClient} —— 后者返回 null，
     * 调用方少写一个判空的表现是报告首部「委托方」一栏空白，
     * 而那是<b>能出稿的</b>：R21 要到复核阶段才跑。
     */
    QlzgClientDO validateClientExists(Long id);

    /**
     * 批量取委托方，返回 {@code id -> DO} 的映射，缺失的 id 不出现在结果里
     *
     * <p>🔴 返回 Map 而不是 List：调用方是列表页的「委托方名称」列拼装，
     * 它需要按行的 {@code clientId} 去取，而 {@code IN} 查询的返回顺序由数据库决定
     * （通常是主键序，但这是实现细节，不是契约）。
     * 返回 List 的话，调用方要么按下标对位（顺序一变就串行）、
     * 要么自己再转一次 Map —— 而「按下标对位」这个错法<b>在只有两三个委托方时是对的</b>，
     * 数据多了才错，表现是列表页的委托方名称与行内容对不上。
     *
     * <p>🔴 只给列表页拼装用。<b>不要</b>用它做「这些委托方都存在吗」的校验 ——
     * 它刻意不抛，少一个 id 就少一个 entry，调用方看不出区别。
     * 校验一律走 {@link #validateClientExists}。
     */
    Map<Long, QlzgClientDO> getClientMap(Collection<Long> ids);

    PageResult<QlzgClientDO> getClientPage(QlzgClientPageReqVO reqVO);

}
