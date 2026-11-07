package cn.enlev.ainb.module.infra.service.datamodel;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.module.infra.controller.admin.datamodel.vo.DataModelDataPageReqVO;
import cn.enlev.ainb.module.infra.framework.datamodel.core.model.TableColumnModel;

import java.util.List;
import java.util.Map;

/**
 * 动态数据 Service 接口
 *
 * 「免代码生成的增删改查」：不生成任何 Java 代码，直接依据模型定义操作数据。
 *
 * <p>🔴 与 {@link DataModelService#getTableDataPage}（建模页面的「打开数据」）的关系：
 * 那个方法现在<b>就是本接口 {@link #getDataPage} 的一层薄委托</b>，不再自己拼 SQL。
 * 曾经它是独立实现的一份 {@code SELECT * FROM `x` LIMIT ?, ?}，不校验受管表、
 * 也不拼 {@code tenant_id} / {@code deleted} —— 而动态表走 JdbcTemplate 绕开了 MyBatis
 * 的整条拦截器链，租户隔离全靠 {@code DynamicSqlExecutor} 手工补齐，
 * 于是「能建模的人」可以预览到别的租户的行（F1，P0 越权）。
 * 两份实现留在一起，改的时候只会改到其中一份 —— 所以删掉不安全的那份，而不是给它补条件。
 *
 * <p>本接口是<b>读业务表数据的唯一入口</b>，权限串独立于建模本身
 * （{@code infra:data-model-data:*} vs {@code infra:data-model:*}）。
 *
 * @author 走进新时代
 */
public interface DataModelDataService {

    /**
     * 分页查询业务数据
     *
     * @param pageReqVO 查询条件
     * @return 分页结果，每行是「字段名 → 值」的 Map
     */
    PageResult<Map<String, Object>> getDataPage(DataModelDataPageReqVO pageReqVO);

    /**
     * 获得单条业务数据
     *
     * @param modelId 模型编号
     * @param id      数据主键
     */
    Map<String, Object> getData(Long modelId, Object id);

    /**
     * 创建业务数据
     *
     * @param modelId 模型编号
     * @param data    字段值
     * @return 自增主键
     */
    Object createData(Long modelId, Map<String, Object> data);

    /**
     * 更新业务数据
     *
     * @param modelId 模型编号
     * @param id      数据主键
     * @param data    字段值
     */
    void updateData(Long modelId, Object id, Map<String, Object> data);

    /**
     * 删除业务数据
     *
     * 表有 deleted 字段时做逻辑删除，否则物理删除
     *
     * @param modelId 模型编号
     * @param id      数据主键
     */
    void deleteData(Long modelId, Object id);

    /**
     * 批量删除业务数据
     *
     * @param modelId 模型编号
     * @param ids     主键列表
     */
    void deleteDataList(Long modelId, List<Object> ids);

    /**
     * 获得模型的字段定义，供前端渲染动态表单与列表
     *
     * @param modelId 模型编号
     */
    List<TableColumnModel> getDataColumns(Long modelId);

}
