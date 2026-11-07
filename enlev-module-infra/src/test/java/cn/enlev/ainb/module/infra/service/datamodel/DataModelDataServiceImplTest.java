package cn.enlev.ainb.module.infra.service.datamodel;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.infra.controller.admin.datamodel.vo.DataModelDataPageReqVO;
import cn.enlev.ainb.module.infra.dal.mysql.datamodel.DataModelMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.jdbc.core.JdbcTemplate;

import static cn.enlev.ainb.framework.test.core.util.AssertUtils.assertServiceException;
import static cn.enlev.ainb.module.infra.enums.ErrorCodeConstants.DATA_MODEL_NOT_EXISTS;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 动态数据 Service 的单元测试
 *
 * <p>🔴 本类存在的理由是一条<b>搬家过来的</b>不变量。
 *
 * <p>原先「表数据预览」({@code DataModelService#getTableDataPage}) 自己在
 * {@code DataModelServiceImpl} 里手写 {@code SELECT * FROM `x` LIMIT ?, ?}，既不校验受管表、
 * 也不拼 {@code tenant_id} / {@code deleted} —— 动态表走 JdbcTemplate 绕开了 MyBatis 的整条
 * 拦截器链，租户隔离全靠 {@code DynamicSqlExecutor} 手工补齐，绕开它就是跨租户读数据（F1，P0）。
 * 修法是把那段删掉、改为委托本类实现的 {@code getDataPage}，
 * 于是「id 不存在要给 DATA_MODEL_NOT_EXISTS」这条口径的<b>所有权搬到了
 * {@link DataModelDataServiceImpl#prepare}</b>。
 *
 * <p>{@code DataModelServiceImplTest} 再也断言不到它（那边只能 mock 掉本 Service），
 * 所以在这里补上 —— 否则那条评论里写的「不变量」就没有任何人看守了。
 *
 * <p>租户与逻辑删除本身不在这里测：那是 {@code DynamicSqlExecutorIntegrationTest} 的
 * {@code testTenantIsolation} / {@code testLogicDelete} 对真库验的，
 * Mockito 测不出「SQL 里到底有没有拼上 AND tenant_id = ?」。
 *
 * @author 走进新时代
 */
public class DataModelDataServiceImplTest extends BaseMockitoUnitTest {

    @InjectMocks
    private DataModelDataServiceImpl dataModelDataService;

    @Mock
    private DataModelMapper dataModelMapper;
    /** 🔴 只为「一次都不许碰」而 mock：模型不存在时必须在读真实表之前就抛出来 */
    @Mock
    private JdbcTemplate jdbcTemplate;

    /** 刻意用一个不可能存在的 id，避免与真实数据撞上而让断言失去意义 */
    private static final Long MISSING_ID = 999_999_999L;

    private static DataModelDataPageReqVO pageReqVO(Long modelId) {
        DataModelDataPageReqVO reqVO = new DataModelDataPageReqVO();
        reqVO.setModelId(modelId);
        reqVO.setPageNo(1);
        reqVO.setPageSize(10);
        return reqVO;
    }

    @Test
    @DisplayName("模型 id 不存在时抛「数据模型不存在」，且不碰 JdbcTemplate")
    public void testGetDataPageMissingModel() {
        when(dataModelMapper.selectById(MISSING_ID)).thenReturn(null);

        assertServiceException(() -> dataModelDataService.getDataPage(pageReqVO(MISSING_ID)),
                DATA_MODEL_NOT_EXISTS);
        // 存在性校验必须排在读真实表结构之前，否则不存在的 id 会先撞上
        // 语义完全不同的 DATA_MODEL_TABLE_NOT_EXISTS
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("getData 与 getDataColumns 走的是同一套 prepare 前置（口径一致）")
    public void testAllReadersShareSamePrepareGuard() {
        when(dataModelMapper.selectById(MISSING_ID)).thenReturn(null);

        assertServiceException(() -> dataModelDataService.getData(MISSING_ID, 1L), DATA_MODEL_NOT_EXISTS);
        assertServiceException(() -> dataModelDataService.getDataColumns(MISSING_ID), DATA_MODEL_NOT_EXISTS);
        verifyNoInteractions(jdbcTemplate);
    }

}
