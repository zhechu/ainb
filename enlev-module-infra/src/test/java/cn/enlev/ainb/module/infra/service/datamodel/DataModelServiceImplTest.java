package cn.enlev.ainb.module.infra.service.datamodel;

import cn.enlev.ainb.framework.common.pojo.PageResult;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.controller.admin.datamodel.vo.DataModelDataPageReqVO;
import cn.enlev.ainb.module.infra.dal.dataobject.datamodel.DataModelDO;
import cn.enlev.ainb.module.infra.dal.mysql.datamodel.DataModelMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.DATA_MODEL_NOT_EXISTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 数据模型 Service 的单元测试
 *
 * <p>本类钉两件事。
 *
 * <p><b>一、台账 C5：「按 id 读」的方法，对同一个不存在的 id 必须给同一个答复。</b>
 *
 * <p>原先 {@code getDataModel} 是裸 {@code selectById}：查不到就返回 null，Controller 再包成
 * {@code success(null)}。而同文件另外三个方法都先过 {@code validateDataModelExists}，查不到就抛
 * {@code DATA_MODEL_NOT_EXISTS}。于是同一个 id、同一个 {@code infra:data-model:query} 权限，
 * 打 {@code /get} 得到「成功，数据是 null」，打 {@code /structure} 得到「数据模型不存在」——
 * <b>一个资源两种答复</b>。调用方（界面与 AI 工具）没法据 code 分支处理：
 * 「查不到」在一条路径上是业务错误、在另一条路径上是正常返回。
 *
 * <p>⚠️ 三个方法在 {@code validateDataModelExists} 之后才会碰 {@code JdbcTemplate}，
 * 所以「id 不存在」这条路径不需要真库、也不需要 mock jdbc —— 校验先抛出来了。
 * 这不是巧合而是顺序要求：存在性校验必须排在读真实表结构之前，
 * 否则不存在的 id 会先撞上一个语义完全不同的 {@code DATA_MODEL_TABLE_NOT_EXISTS}。
 *
 * <p><b>二、F1：{@code getTableDataPage} 不许自己拼 SQL。</b>
 *
 * <p>它曾是第四个「按 id 读」的方法，但读的方式是手写的
 * {@code SELECT * FROM `x` LIMIT ?, ?} 加一次全表 {@code countRows} —— 只过
 * {@code checkTableName}，既不校验受管表、也不拼 {@code tenant_id} / {@code deleted}。
 * 动态表走 JdbcTemplate 绕开了 MyBatis 的拦截器链，租户隔离全靠
 * {@code DynamicSqlExecutor} 手工补齐，绕开它就等于把别的租户的行一起预览出来。
 * 现在它整段删掉、改为委托 {@link DataModelDataService#getDataPage}。
 *
 * <p>🔴 于是「id 不存在给同一个错」这条不变量的<b>所有权搬到了
 * {@code DataModelDataServiceImpl#prepare}</b>，本类再也断言不到它 ——
 * 那一条由 {@code DataModelDataServiceImplTest} 看守，不要以为删掉断言就没事了。
 * 本类留下的是另一半：委托关系本身。关键断言是
 * {@code verifyNoInteractions(jdbcTemplate)} —— 它守的不是「这一次委托对了」，
 * 而是「不许再有人在这里手写一条读业务表的 SQL」。
 *
 * @author 走进新时代
 */
public class DataModelServiceImplTest extends BaseMockitoUnitTest {

    @InjectMocks
    private DataModelServiceImpl dataModelService;

    @Mock
    private DataModelMapper dataModelMapper;
    @Mock
    private DataModelDataService dataModelDataService;
    /** 🔴 只为「一次都不许碰」而 mock：F1 的回归守卫靠 verifyNoInteractions 生效 */
    @Mock
    private JdbcTemplate jdbcTemplate;

    /** 刻意用一个不可能存在的 id，避免与真实数据撞上而让断言失去意义 */
    private static final Long MISSING_ID = 999_999_999L;

    @Test
    @DisplayName("getDataModel：id 存在时原样返回 DO")
    public void testGetDataModelExists() {
        DataModelDO model = new DataModelDO();
        model.setId(1L);
        when(dataModelMapper.selectById(1L)).thenReturn(model);

        assertSame(model, dataModelService.getDataModel(1L));
    }

    @Test
    @DisplayName("getDataModel：id 不存在时抛「数据模型不存在」，而不是返回 null（C5）")
    public void testGetDataModelMissing() {
        when(dataModelMapper.selectById(MISSING_ID)).thenReturn(null);

        assertServiceException(() -> dataModelService.getDataModel(MISSING_ID), DATA_MODEL_NOT_EXISTS);
    }

    @Test
    @DisplayName("三个「按 id 读」的方法对同一个不存在的 id 给同一个错（C5 的不变量）")
    public void testAllIdReadersGiveSameAnswerForMissingId() {
        when(dataModelMapper.selectById(MISSING_ID)).thenReturn(null);

        assertServiceException(() -> dataModelService.getDataModel(MISSING_ID), DATA_MODEL_NOT_EXISTS);
        assertServiceException(() -> dataModelService.getDataModelColumns(MISSING_ID), DATA_MODEL_NOT_EXISTS);
        assertServiceException(() -> dataModelService.getDataModelStructure(MISSING_ID), DATA_MODEL_NOT_EXISTS);
    }

    @Test
    @DisplayName("预览表数据一律委托 DataModelDataService，且一次都不碰 JdbcTemplate（F1）")
    public void testGetTableDataPageDelegatesToSecurePath() {
        when(dataModelDataService.getDataPage(any()))
                .thenReturn(new PageResult<>(List.<Map<String, Object>>of(), 0L));

        dataModelService.getTableDataPage(7L, 2, 50);

        ArgumentCaptor<DataModelDataPageReqVO> captor = ArgumentCaptor.forClass(DataModelDataPageReqVO.class);
        verify(dataModelDataService).getDataPage(captor.capture());
        // 三个参数必须原样搬过去：漏搬 pageNo / pageSize 会静默退化成 PageParam 的默认值（1 / 20）
        assertEquals(7L, captor.getValue().getModelId());
        assertEquals(2, captor.getValue().getPageNo());
        assertEquals(50, captor.getValue().getPageSize());
        // 🔴 本类最重的一句：手写 SQL 读业务表的路必须彻底断掉
        verifyNoInteractions(jdbcTemplate);
    }

}
