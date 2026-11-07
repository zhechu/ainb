package cn.enlev.ainb.module.qlzg.dal.mysql.calculation;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.calculation.QlzgCalculationDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgCalculationStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgValuationMethodEnum;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgCalculationMapper} 的 DB 测试
 *
 * <h3>🔴 这批用例是 {@code markStale} javadoc 里那笔账的还款</h3>
 * 那个方法在 I3-b 交付时写着「上面那三档状态区分目前【没有】数据库级用例，
 * H2 测试脚本刻意不建本表……这笔账记在 I3-c 名下」。
 * 本表现在建了（{@code create_tables.sql} 的 {@code qlzg_calculation}），账在这里还。
 *
 * <h3>🔴 为什么必须是 {@code BaseDbUnitTest} 而不是 Mockito</h3>
 * {@code markStale} 的全部语义在<b>它生成的 WHERE 子句</b>里：
 * {@code .eq(status, SUCCESS)} 这一句在不在，Mock 出来的 Mapper 完全一样「被调用了一次」。
 * 写成 Mockito 的话断言只能是 {@code verify(mapper).markStale(7L)} —— 那证明的是
 * 「代码跑到了那一行」，不是「FAILED 的行没被改动」。
 * 而漏掉那一句的后果<b>没有任何异常</b>：一次改口径把一条 FAILED 的测算抹成 STALE，
 * 而 STALE 的措辞是「输入已变化，待重算」，读的人会以为那次算成功过。
 *
 * <p>{@code bindReport} 同理，它的安全性整个落在 {@code .isNull(reportId)} 上：
 * 少了它，「复核打回来 → 改 → 重新出稿」会把已经挂在报告 A 上的测算悄悄搬到报告 B，
 * 而报告 A 早就导出了、看不出来少了一行依据。
 *
 * @author 走进新时代
 */
@Import(QlzgDbUnitTestConfiguration.class)
public class QlzgCalculationMapperTest extends BaseDbUnitTest {

    private static final Long TENANT = 131L;
    private static final Long SUBJECT_ID = 9001L;

    @Resource
    private QlzgCalculationMapper calculationMapper;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ========== 夹具 ==========

    /**
     * 插一行测算并返回它的自增 id
     *
     * <p>🔴 逐行 {@code insert} 而不是 {@code insertBatch}：要拿自增 id，
     * 而 {@code Db.saveBatch} 的 id 回填在 H2 上不可靠
     * （同一条理由见 {@code QlzgCalculationServiceImpl#writeCaseMatches} 的注释）
     */
    private Long insert(String status, Long reportId) {
        QlzgCalculationDO row = new QlzgCalculationDO();
        row.setSubjectId(SUBJECT_ID);
        row.setMethodCode(QlzgValuationMethodEnum.INCOME_APPROACH.getCode());
        row.setEngineVersion("1.0.0");
        row.setStatus(status);
        row.setReportId(reportId);
        row.setInputSnapshot(snapshot("in"));
        row.setOutputSnapshot(snapshot("out"));
        if (QlzgCalculationStatusEnum.SUCCESS.getStatus().equals(status)) {
            row.setResultValue(new BigDecimal("2000000.00"));
        }
        calculationMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        return row.getId();
    }

    private static Map<String, Object> snapshot(String tag) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("tag", tag);
        return map;
    }

    private String statusOf(Long id) {
        return calculationMapper.selectById(id).getStatus();
    }

    @Nested
    @DisplayName("markStale：只有 SUCCESS 会被标成 STALE")
    class MarkStale {

        @Test
        @DisplayName("SUCCESS → STALE，返回 1")
        void successBecomesStale() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            assertEquals(1, calculationMapper.markStale(id));
            assertEquals(QlzgCalculationStatusEnum.STALE.getStatus(), statusOf(id));
        }

        @Test
        @DisplayName("🔴 FAILED 【不动】，返回 0 —— 抹掉一次失败记录是最坏的后果")
        void failedIsLeftAlone() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.FAILED.getStatus(), null);

            assertEquals(0, calculationMapper.markStale(id));
            assertEquals(QlzgCalculationStatusEnum.FAILED.getStatus(), statusOf(id));
        }

        @Test
        @DisplayName("STALE 不重写（已经是了，白占一次 update_time）")
        void staleIsLeftAlone() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            assertEquals(1, calculationMapper.markStale(id));

            assertEquals(0, calculationMapper.markStale(id));
            assertEquals(QlzgCalculationStatusEnum.STALE.getStatus(), statusOf(id));
        }

        @Test
        @DisplayName("同一标的下三条不同状态的行，只有 SUCCESS 那条被改")
        void onlyTheSuccessRowAmongSiblings() {
            TenantContextHolder.setTenantId(TENANT);
            Long success = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            Long failed = insert(QlzgCalculationStatusEnum.FAILED.getStatus(), null);
            Long stale = insert(QlzgCalculationStatusEnum.STALE.getStatus(), null);

            calculationMapper.markStale(success);

            assertEquals(QlzgCalculationStatusEnum.STALE.getStatus(), statusOf(success));
            assertEquals(QlzgCalculationStatusEnum.FAILED.getStatus(), statusOf(failed));
            assertEquals(QlzgCalculationStatusEnum.STALE.getStatus(), statusOf(stale));
        }

        @Test
        @DisplayName("🔴 结果值不被顺手清掉：STALE 说的是「输入变了」，不是「结果没了」")
        void resultValueSurvives() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            calculationMapper.markStale(id);

            QlzgCalculationDO row = calculationMapper.selectById(id);
            assertEquals(0, new BigDecimal("2000000.00").compareTo(row.getResultValue()),
                    "改状态不许动结果值，而「已出报告的那个数」正是 STALE 要对照的东西");
        }

        @Test
        @DisplayName("calculationId 为 null → 返回 0 且不发 SQL（快照行的 calculation_id 可空）")
        void nullIdIsANoOp() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            assertEquals(0, calculationMapper.markStale(null));
            assertEquals(QlzgCalculationStatusEnum.SUCCESS.getStatus(), statusOf(id));
        }

        @Test
        @DisplayName("跨租户：别人的测算标不动")
        void otherTenantsRowIsUntouched() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            TenantContextHolder.setTenantId(TENANT + 1);
            assertEquals(0, calculationMapper.markStale(id));

            TenantContextHolder.setTenantId(TENANT);
            assertEquals(QlzgCalculationStatusEnum.SUCCESS.getStatus(), statusOf(id));
        }
    }

    @Nested
    @DisplayName("bindReport：只挂 report_id IS NULL 的行")
    class BindReport {

        @Test
        @DisplayName("两行都是空的 → 都挂上，返回 2")
        void bindsBothWhenBothAreFree() {
            TenantContextHolder.setTenantId(TENANT);
            Long a = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            Long b = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            assertEquals(2, calculationMapper.bindReport(777L, List.of(a, b)));
            assertEquals(Long.valueOf(777L), calculationMapper.selectById(a).getReportId());
            assertEquals(Long.valueOf(777L), calculationMapper.selectById(b).getReportId());
        }

        @Test
        @DisplayName("🔴 已经挂在报告 A 上的那行【不搬】，返回实际改动数 1")
        void doesNotStealFromAnotherReport() {
            TenantContextHolder.setTenantId(TENANT);
            Long taken = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), 555L);
            Long free = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            int updated = calculationMapper.bindReport(777L, List.of(taken, free));

            assertEquals(1, updated, "差值必须能被调用方看见，静默吞掉就等于报告 A 少一行依据");
            assertEquals(Long.valueOf(555L), calculationMapper.selectById(taken).getReportId());
            assertEquals(Long.valueOf(777L), calculationMapper.selectById(free).getReportId());
        }

        @Test
        @DisplayName("reportId 为 null / ids 为空 → 返回 0 且不发 SQL（IN () 是语法错误）")
        void degenerateArgumentsAreNoOps() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            assertEquals(0, calculationMapper.bindReport(null, List.of(id)));
            assertEquals(0, calculationMapper.bindReport(777L, List.of()));
            assertEquals(0, calculationMapper.bindReport(777L, null));
            assertNull(calculationMapper.selectById(id).getReportId());
        }

        @Test
        @DisplayName("跨租户：别人的测算挂不上")
        void otherTenantsRowIsUntouched() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            TenantContextHolder.setTenantId(TENANT + 1);
            assertEquals(0, calculationMapper.bindReport(777L, List.of(id)));

            TenantContextHolder.setTenantId(TENANT);
            assertNull(calculationMapper.selectById(id).getReportId());
        }
    }

    @Nested
    @DisplayName("selectListBySubjectId：不过滤状态、不过滤方法、id 降序")
    class SelectListBySubjectId {

        @Test
        @DisplayName("🔴 FAILED 与 STALE 的行【必须】可见 —— R11 判的就是 staleCount")
        void everyStatusIsVisible() {
            TenantContextHolder.setTenantId(TENANT);
            insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            insert(QlzgCalculationStatusEnum.FAILED.getStatus(), null);
            insert(QlzgCalculationStatusEnum.STALE.getStatus(), null);

            List<QlzgCalculationDO> list = calculationMapper.selectListBySubjectId(SUBJECT_ID);

            assertEquals(3, list.size(),
                    "过滤掉 STALE 的话 R11（calc.staleCount == 0，BLOCK）恒为空真，"
                            + "而一条永远为空的 BLOCK 规则比没有规则更坏");
        }

        @Test
        @DisplayName("🔴 按 id 降序，不按 create_time —— 同一秒内两次测算的顺序必须稳定")
        void newestFirst() {
            TenantContextHolder.setTenantId(TENANT);
            Long first = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            Long second = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            Long third = insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            List<QlzgCalculationDO> list = calculationMapper.selectListBySubjectId(SUBJECT_ID);

            assertEquals(List.of(third, second, first),
                    list.stream().map(QlzgCalculationDO::getId).toList());
        }

        @Test
        @DisplayName("别的标的的行不混进来")
        void otherSubjectsAreExcluded() {
            TenantContextHolder.setTenantId(TENANT);
            insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);
            QlzgCalculationDO other = new QlzgCalculationDO();
            other.setSubjectId(SUBJECT_ID + 1);
            other.setMethodCode(QlzgValuationMethodEnum.COST.getCode());
            other.setEngineVersion("1.0.0");
            other.setStatus(QlzgCalculationStatusEnum.SUCCESS.getStatus());
            other.setInputSnapshot(snapshot("in"));
            other.setOutputSnapshot(snapshot("out"));
            calculationMapper.insert(other);

            assertEquals(1, calculationMapper.selectListBySubjectId(SUBJECT_ID).size());
        }

        @Test
        @DisplayName("subjectId 为 null → 空列表，不发 SQL")
        void nullSubjectIdYieldsEmpty() {
            TenantContextHolder.setTenantId(TENANT);
            insert(QlzgCalculationStatusEnum.SUCCESS.getStatus(), null);

            assertTrue(calculationMapper.selectListBySubjectId(null).isEmpty());
        }
    }

}
