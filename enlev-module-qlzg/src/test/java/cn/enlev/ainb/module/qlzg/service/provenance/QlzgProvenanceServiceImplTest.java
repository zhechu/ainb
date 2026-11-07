package cn.enlev.ainb.module.qlzg.service.provenance;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.provenance.QlzgProvenanceMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 溯源弹层取数口 {@code getProvenanceListByField} 的<b>并集</b>形状
 *
 * <h3>🔴 本类钉的是验收 D8 判据① 能不能成立</h3>
 * 判据原话是「在报告正文里随机点 10 个数字（面积、单价、成新率、修正系数、评估值等），
 * 10 个<b>全部</b>弹出溯源层」。而报告正文上的数字<b>绝大多数不是手打的</b>：
 * 单价、成新率、评估值来自测算，资本化率来自参数库 —— 那几档
 * （{@code CALC} / {@code PARAM} / {@code EXTRACT} / {@code AI} / {@code DEFAULT}）
 * 走的是「<b>引用</b>一行别的阶段写的溯源」，字段上存 {@code provenance_id}，
 * 而那一行的 {@code field_id} 恒为 NULL（写它的那一刻报告字段还不存在）。
 *
 * <p>🔴 于是「只按 {@code field_id} 查」这个看起来最自然的写法，
 * 后果是<b>每一个由测算得来的数字弹层都是空的</b>，界面显示「本格没有溯源」。
 * 而它<b>不报错</b>：HTTP 200、返回一个空数组、日志干净，
 * 前端那句空态提示与「这一格真的还没填依据」长得一模一样。
 * 更糟的是同一件事在定稿那道覆盖率闸上判的是<b>另一边</b> ——
 * {@code QlzgReportFieldMapper#countUntracedNumeric} 的条件是
 * {@code provenance_id IS NULL}，所以闸说「已溯源」、弹层说「没有溯源」，
 * 两个口径互相矛盾，而定稿能过、评估师却举不出证。
 *
 * <p>🔴 实测证据（2026-11-05，report 11）：18 格里 9 格 {@code MANUAL} 弹得出来，
 * 8 格 {@code CALC} 与 1 格 {@code PARAM} <b>全部为空</b>；
 * 而那 8 条 CALC 行在库里是好的（{@code report_id = 11}、
 * locator 形如「INCOME_APPROACH 第 4 步（unit_price）」、{@code formula_text} 非空），
 * 只是没有一格能点到它们。
 *
 * @author 走进新时代
 */
@DisplayName("溯源弹层的取数口：本格自己写的行 + 本格引用的那一行")
class QlzgProvenanceServiceImplTest extends BaseMockitoUnitTest {

    private static final Long FIELD_ID = 66L;
    /** 本格自己写的那一行（MANUAL：值一改就再加一行） */
    private static final Long OWN_ROW_ID = 67L;
    /** 本格<b>引用</b>的那一行（测算阶段写的 CALC 步，field_id 恒为 NULL） */
    private static final Long CITED_ROW_ID = 53L;

    @InjectMocks
    private QlzgProvenanceServiceImpl service;

    @Mock
    private QlzgProvenanceMapper provenanceMapper;
    @Mock
    private QlzgReportFieldMapper reportFieldMapper;

    // ==================== 夹具 ====================

    private QlzgProvenanceDO row(Long id, QlzgProvenanceSourceTypeEnum type, String locator) {
        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setId(id);
        row.setSourceType(type.getType());
        row.setLocator(locator);
        return row;
    }

    private QlzgProvenanceDO ownRow() {
        return row(OWN_ROW_ID, QlzgProvenanceSourceTypeEnum.MANUAL, "录入人 1 @ 2026-11-05 09:50:02");
    }

    private QlzgProvenanceDO citedRow() {
        QlzgProvenanceDO cited = row(CITED_ROW_ID, QlzgProvenanceSourceTypeEnum.CALC,
                "INCOME_APPROACH 第 4 步（unit_price）");
        cited.setFormulaText("净收益 1,026,000 ÷ 建筑面积 72 = 14,250");
        // 🔴 刻意不设 fieldId：这一列在测算阶段写的行上【恒为 NULL】，
        //    正是本类钉的那个事实。设上了这条用例就变成假绿
        return cited;
    }

    private void stubFieldBatch(QlzgProvenanceDO... rows) {
        when(provenanceMapper.selectListByFieldId(FIELD_ID)).thenReturn(List.of(rows));
    }

    private void stubCitation(Long provenanceId) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setId(FIELD_ID);
        field.setProvenanceId(provenanceId);
        when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(field);
    }

    // ==================== 用例 ====================

    @Test
    @DisplayName("D8 判据①：本格引用的那一条 CALC 行必须并进弹层 —— 少了它，报告上每一个测算得来的数字都显示「本格没有溯源」")
    void theCitedRowIsMergedIntoTheDrawer() {
        stubFieldBatch(ownRow());
        stubCitation(CITED_ROW_ID);
        when(provenanceMapper.selectById(CITED_ROW_ID)).thenReturn(citedRow());

        List<QlzgProvenanceDO> rows = service.getProvenanceListByField(FIELD_ID);

        assertEquals(List.of(CITED_ROW_ID, OWN_ROW_ID), rows.stream().map(QlzgProvenanceDO::getId).toList(),
                "弹层应当是两批的并集、按 id 升序。只有本格自己写的那一行的话，"
                        + "评估师点开单价看到的是「本格没有溯源」，而定稿闸同时判它已溯源");
        assertEquals("INCOME_APPROACH 第 4 步（unit_price）", rows.get(0).getLocator());
        assertTrue(rows.get(0).getFormulaText() != null && !rows.get(0).getFormulaText().isBlank(),
                "D8 判据④要 CALC 行显示 formula_text，而它就是这一行带进来的");
    }

    @Test
    @DisplayName("引用的那一行恰好也在本格的 field_id 批里时不重复 —— 弹层出现两行一模一样的会让评估师以为依据被记了两次")
    void noDuplicateWhenTheCitedRowIsAlreadyInTheFieldBatch() {
        stubFieldBatch(ownRow(), citedRow());
        stubCitation(CITED_ROW_ID);

        List<QlzgProvenanceDO> rows = service.getProvenanceListByField(FIELD_ID);

        assertEquals(List.of(CITED_ROW_ID, OWN_ROW_ID), rows.stream().map(QlzgProvenanceDO::getId).toList());
        verify(provenanceMapper, never()).selectById(CITED_ROW_ID);
    }

    @Test
    @DisplayName("本格没有引用任何一行时，返回的就是 field_id 那一批，且不去查字段行以外的东西")
    void fieldWithoutCitationReturnsItsOwnBatch() {
        stubFieldBatch(ownRow());
        stubCitation(null);

        List<QlzgProvenanceDO> rows = service.getProvenanceListByField(FIELD_ID);

        assertEquals(List.of(OWN_ROW_ID), rows.stream().map(QlzgProvenanceDO::getId).toList());
        verify(provenanceMapper, never()).selectById(CITED_ROW_ID);
    }

    @Test
    @DisplayName("引用悬空（那一行被逻辑删了）时如实少一行，不抛 PROVENANCE_NOT_EXISTS —— 读路径不该因为一个弱引用变成报错弹框")
    void danglingCitationDropsQuietly() {
        stubFieldBatch(ownRow());
        stubCitation(CITED_ROW_ID);
        when(provenanceMapper.selectById(CITED_ROW_ID)).thenReturn(null);

        List<QlzgProvenanceDO> rows = service.getProvenanceListByField(FIELD_ID);

        assertEquals(List.of(OWN_ROW_ID), rows.stream().map(QlzgProvenanceDO::getId).toList());
    }

    @Test
    @DisplayName("字段行本身查不到（编号打错或跨租户）时不抛 NPE，退化成只按 field_id 查")
    void missingFieldRowDoesNotThrow() {
        stubFieldBatch(ownRow());
        when(reportFieldMapper.selectById(FIELD_ID)).thenReturn(null);

        List<QlzgProvenanceDO> rows = service.getProvenanceListByField(FIELD_ID);

        assertEquals(List.of(OWN_ROW_ID), rows.stream().map(QlzgProvenanceDO::getId).toList());
    }

    @Test
    @DisplayName("fieldId 为空返回空列表 —— 前端那句空态提示兜住它，不该是一个 500")
    void nullFieldIdReturnsEmpty() {
        assertTrue(service.getProvenanceListByField(null).isEmpty());
        verify(provenanceMapper, never()).selectListByFieldId(null);
    }
}
