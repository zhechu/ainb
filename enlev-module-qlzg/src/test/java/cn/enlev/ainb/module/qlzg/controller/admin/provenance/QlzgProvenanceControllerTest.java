package cn.enlev.ainb.module.qlzg.controller.admin.provenance;

import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo.QlzgProvenanceListRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo.QlzgProvenanceRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.service.provenance.QlzgProvenanceService;
import cn.enlev.ainb.module.system.api.user.AdminUserApi;
import cn.enlev.ainb.module.system.api.user.dto.AdminUserRespDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgProvenanceController} 的装配测试 —— I6-b
 *
 * <h3>🔴 本类钉的是<b>装配</b>，不是端点</h3>
 * 三个端点都是只读的，没有状态机也没有事务，
 * 所以这里不起 Spring、不打 MockMvc（qlzg 其余 Controller 也没有一个这么测）。
 * 值得钉的是装配那一刻发生的三件<b>会静默出错</b>的事：
 * <ul>
 * <li><b>写入人姓名的解析口径</b>：换不出来时必须给「用户 {编号}」而不是空 ——
 *     空的那一格在弹层上读起来像排版漏了一行，于是有人去「补一下样式」，
 *     而真正的问题是这一行答不出是谁写的（§11.8.1 的 MANUAL 类靠 {@code locator}
 *     里的「录入人 {编号}」认人，那一格空掉就等于档案里没有责任人）。</li>
 * <li><b>一次批量查，不是逐行查</b>：一份报告的溯源清单几百行，
 *     逐行就是几百次 {@code system_users} 往返。这一条<b>只有测试钉得住</b> ——
 *     改成逐行之后界面上的结果一模一样，只是慢，而慢要等到某个大项目才暴露。</li>
 * <li><b>脏 {@code creator} 不许让整份清单 500</b>：那一列是 {@code BaseDO} 上的 String，
 *     历史数据与内部调用留下的值未必是数字。硬解析的话，
 *     <b>一行</b>脏数据会让<b>整份</b>依据清单打不开 ——
 *     而依据清单是复核人唯一的工作面。</li>
 * </ul>
 *
 * <h3>⚠️ {@code AdminUserApi#getUserMap} 是 {@code default} 方法，Mock 不会执行它</h3>
 * 于是它<b>必须显式打桩</b>：不打的话返回 {@code null}（不是空 Map），
 * 而被测代码里那句 {@code if (users == null)} 会把它当成「查不到人」吞掉 ——
 * 测试照样绿，绿的原因却是生产代码的兜底分支，不是真的解析成功。
 * 本类每条用到它的用例都显式 {@code when(...)}，包括<b>故意</b>打桩成 {@code null} 的那一条。
 *
 * <h3>🔴 {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 所以「这一批行压根没有可用编号」那条用例<b>不能</b>给 {@code getUserMap} 打桩
 * （打了就是 UnnecessaryStubbing 直接红）—— 而那条用例要证的恰恰是
 * {@code never()}：没有编号就不该发这一次查询。
 *
 * @author 走进新时代
 */
@DisplayName("溯源 Controller 的装配：写入人姓名 + 两个投影的宽度")
public class QlzgProvenanceControllerTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 1024L;
    private static final Long FIELD_ID = 8192L;

    @Mock
    private QlzgProvenanceService provenanceService;

    @Mock
    private AdminUserApi adminUserApi;

    @InjectMocks
    private QlzgProvenanceController controller;

    // ========== 夹具 ==========

    private QlzgProvenanceDO row(Long id, String creator) {
        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setId(id);
        row.setReportId(REPORT_ID);
        row.setFieldId(FIELD_ID);
        row.setSourceType(QlzgProvenanceSourceTypeEnum.CASE.getType());
        row.setSourceId(16L);
        row.setLocator("终选记录 qlzg_case_match #2048");
        row.setSnapshotText("成交价 1,200,000 元 / 建筑面积 128.60 ㎡");
        row.setSnapshotAt(LocalDateTime.of(2026, 11, 4, 9, 0, 0));
        row.setCreateTime(LocalDateTime.of(2026, 11, 4, 9, 5, 0));
        row.setCreator(creator);
        return row;
    }

    private AdminUserRespDTO user(Long id, String nickname) {
        AdminUserRespDTO user = new AdminUserRespDTO();
        user.setId(id);
        user.setNickname(nickname);
        return user;
    }

    @Test
    @DisplayName("🔴 一批行只查一次用户，且只查【去重后】的那几个编号")
    void writerNamesAreResolvedInOneBatchCall() {
        // 三行溯源，两个人：777 写了两行（一条案例 + 一条更正行），888 写了一行
        when(provenanceService.getProvenanceListByReport(REPORT_ID))
                .thenReturn(List.of(row(1L, "777"), row(2L, "777"), row(3L, "888")));
        when(adminUserApi.getUserMap(anyCollection())).thenReturn(Map.of(
                777L, user(777L, "张三"),
                888L, user(888L, "李四")));

        List<QlzgProvenanceListRespVO> list =
                controller.getProvenanceListByReportId(REPORT_ID).getData();

        assertEquals(List.of("张三", "张三", "李四"),
                list.stream().map(QlzgProvenanceListRespVO::getCreatorNickname).toList());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(adminUserApi, times(1)).getUserMap(captor.capture());
        assertEquals(2, captor.getValue().size(),
                "🔴 去重：777 写了两行也只查一次。逐行查的话这里是 3 次调用，"
                        + "而一份报告几百行溯源就是几百次 system_users 往返 —— "
                        + "界面上的结果一模一样，只是慢，所以这一条只有测试钉得住");

        // 顺带钉住「为什么这里逐字段装配而不用 BeanUtils.toBean」
        assertEquals(QlzgProvenanceSourceTypeEnum.CASE.getDescription(),
                list.get(0).getSourceTypeDescription(),
                "🔴 这一列是【推出来的】，DO 上没有：toBean 只会拷同名列，"
                        + "于是它会静默变成 null，前端显示成空白来源类型，"
                        + "而「空白」与「这一行没有来源类型」在界面上无法区分");
        assertEquals("777", list.get(0).getCreator(),
                "编号与人名【两个都给】：人名会被改，编号不会 —— "
                        + "「这一行是谁写的」在档案意义上认的是编号，人名只是当下好读");
        assertNotNull(list.get(0).getCreateTime(),
                "🔴 这一列曾经恒为 null：清单那条路是【显式投影】的，"
                        + "而 create_time 不在最初的 select 清单里。"
                        + "守卫在 QlzgProvenanceMapperTest 的投影覆盖那一条");
    }

    @Test
    @DisplayName("🔴 换不出人名时给「用户 {编号}」，不是空、也不是 null")
    void anUnresolvableWriterBecomesAVisiblePlaceholder() {
        when(provenanceService.getProvenanceListByReport(REPORT_ID))
                .thenReturn(List.of(row(1L, "777")));
        // 用户被删了 / 跨租户查不到 / 昵称是空白，三种情况在这一层是同一种
        when(adminUserApi.getUserMap(anyCollection())).thenReturn(Map.of());

        List<QlzgProvenanceListRespVO> list =
                controller.getProvenanceListByReportId(REPORT_ID).getData();

        assertEquals("用户 777", list.get(0).getCreatorNickname(),
                "🔴 空的那一格在弹层上读起来像排版漏了一行，于是有人去「补一下样式」，"
                        + "而真正的问题是这一行答不出是谁写的。给一个占位说法至少让缺的东西是"
                        + "【可见】的（与 QlzgMaterialDisclosureBuilder#resolveOperator 写「不详」"
                        + "同一条道理）。编号本身留着，因为它仍然能拿去查 system_users");
    }

    @Test
    @DisplayName("跨模块 API 返回 null 时不炸，退化成同一个占位说法")
    void aNullUserMapDegradesInsteadOfThrowing() {
        when(provenanceService.getProvenanceListByReport(REPORT_ID))
                .thenReturn(List.of(row(1L, "777")));
        when(adminUserApi.getUserMap(anyCollection())).thenReturn(null);

        List<QlzgProvenanceListRespVO> list =
                controller.getProvenanceListByReportId(REPORT_ID).getData();

        assertEquals("用户 777", list.get(0).getCreatorNickname(),
                "🔴 AdminUserApi 是【跨模块边界】，它的返回契约不归本模块管。"
                        + "这里兜一句的理由不是「防御性编程」，而是代价不对称："
                        + "不兜的话一个 null 会让【整份】依据清单打不开，"
                        + "而依据清单是复核人唯一的工作面；兜住的代价只是少显示一个人名");
    }

    @Test
    @DisplayName("🔴 脏的 / 空的 creator 不许让整份清单 500，且没有可用编号时压根不查用户")
    void aDirtyCreatorNeverFailsTheWholeList() {
        // 定时任务与内部调用产生的行没有 creator；历史数据里也可能躺着非数字的值
        when(provenanceService.getProvenanceListByReport(REPORT_ID))
                .thenReturn(List.of(row(1L, null), row(2L, "  "), row(3L, "系统")));

        List<QlzgProvenanceListRespVO> list =
                controller.getProvenanceListByReportId(REPORT_ID).getData();

        assertEquals(3, list.size());
        assertTrue(list.stream().allMatch(r -> r.getCreatorNickname() == null),
                "🔴 答不出是谁写的行，人名那一格就是 null —— 这里【不】写「不详」，"
                        + "与上一条用例的区别是：那一条有编号而查不到人（编号是可追责的线索），"
                        + "这一条连编号都没有（本来就没有操作人，比如 Job 补写的行）。"
                        + "两种情况在档案上的含义不同，不该被同一个占位词抹平");
        // 🔴 刻意【不】给 getUserMap 打桩：BaseMockitoUnitTest 是 STRICT_STUBS，
        //    打了会因 UnnecessaryStubbing 直接红 —— 而那条红恰好证明了 never() 成立
        verify(adminUserApi, never()).getUserMap(anyCollection());
    }

    @Test
    @DisplayName("一行脏数据混在正常行里：脏的那行没有人名，其余照常，且只查正常的那几个编号")
    void oneDirtyRowDoesNotPoisonTheOthers() {
        when(provenanceService.getProvenanceListByReport(REPORT_ID))
                .thenReturn(List.of(row(1L, "777"), row(2L, "系统"), row(3L, "888")));
        when(adminUserApi.getUserMap(anyCollection())).thenReturn(Map.of(
                777L, user(777L, "张三"),
                888L, user(888L, "李四")));

        List<QlzgProvenanceListRespVO> list =
                controller.getProvenanceListByReportId(REPORT_ID).getData();

        assertEquals(Arrays.asList("张三", null, "李四"),
                list.stream().map(QlzgProvenanceListRespVO::getCreatorNickname).toList(),
                "🔴 硬解析（直接 Long.valueOf）的话这一整份清单会抛 NumberFormatException，"
                        + "于是【一行】脏数据让复核人连其余几百行的依据都看不到 —— "
                        + "而他要做的事恰恰是逐条看依据。"
                        + "⚠️ 这里是 Arrays.asList 不是 List.of：中间那一格【就是】null，"
                        + "而 List.of 拒绝 null，会把这条用例自己炸掉");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(adminUserApi).getUserMap(captor.capture());
        assertEquals(List.of(777L, 888L), List.copyOf(captor.getValue()),
                "脏值不进查询集合：拿一个解析不出来的东西去查用户表没有意义");
    }

    @Test
    @DisplayName("🔴 清单 VO 上【没有】snapshotText 这个属性，弹层 VO 上有且取得回值")
    void onlyThePopupVoCarriesTheSnapshotText() throws Exception {
        assertFalse(hasField(QlzgProvenanceListRespVO.class, "snapshotText"),
                "🔴 这是【结构】不是遗漏：清单那条路刻意不 select 那个 mediumtext 列，"
                        + "于是返回的 DO 里它恒为 null。若两个端点共用一个 VO，"
                        + "前端拿到的就是 snapshotText: null，而它与「这条溯源没有原文快照」"
                        + "在 JSON 上长得一模一样 —— 后者是要报出来的缺陷（§11.8.2 要求快照必填），"
                        + "前者是正常投影。消歧义的办法不是加一个布尔让前端【记得】去看，"
                        + "而是让清单 VO 上压根没有这个属性：读不到就不会误读");
        assertTrue(hasField(QlzgProvenanceRespVO.class, "snapshotText"));

        QlzgProvenanceDO row = row(1L, "777");
        when(provenanceService.getProvenanceListByField(FIELD_ID)).thenReturn(List.of(row));
        // 🔴 这一桩必须打：AdminUserApi#getUserMap 是 default 方法，Mock 不会执行它，
        //    不打桩时返回的是 null 而不是空 Map，被测代码的兜底分支会把它当成「查不到人」
        //    静默吞掉 —— 于是断言得到「用户 777」而不是「张三」，
        //    本用例会红，但红的原因是桩没打，不是装配写错了
        when(adminUserApi.getUserMap(anyCollection()))
                .thenReturn(Map.of(777L, user(777L, "张三")));

        List<QlzgProvenanceRespVO> list =
                controller.getProvenanceListByFieldId(FIELD_ID).getData();

        assertEquals(row.getSnapshotText(), list.get(0).getSnapshotText(),
                "🔴 弹层必须拿到快照【本身】而不是一个链接 —— 验收 D8 的判据③。"
                        + "⚠️ 前端要原样渲染（pre-wrap、不 v-html、不 trim、不美化），"
                        + "理由逐条写在 QlzgProvenanceRespVO 的类注释里");
        assertEquals("张三", list.get(0).getCreatorNickname(),
                "弹层与清单共用同一份装配（fillListFields），所以人名在两边口径一致");
    }

    @Test
    @DisplayName("按编号取一行：走的是同一份装配")
    void getOneRowGoesThroughTheSameAssembly() {
        QlzgProvenanceDO row = row(1L, "777");
        when(provenanceService.validateProvenanceExists(1L)).thenReturn(row);
        when(adminUserApi.getUserMap(anyCollection()))
                .thenReturn(Map.of(777L, user(777L, "张三")));

        QlzgProvenanceRespVO respVO = controller.getProvenance(1L).getData();

        // 🔴 本用例钉的是「三个端点共用 fillListFields」这一件事：
        //    抄两遍的失效方式是「改的人只补上其中一个（多半是弹层那个，因为他正在做弹层）」，
        //    于是清单页上那一列永远是空的 —— 而清单页是复核人看的那一面
        assertEquals("张三", respVO.getCreatorNickname());
        assertEquals(row.getSnapshotText(), respVO.getSnapshotText());
        assertEquals(QlzgProvenanceSourceTypeEnum.CASE.getDescription(), respVO.getSourceTypeDescription());
        assertEquals(row.getCreateTime(), respVO.getCreateTime());
    }

    private static boolean hasField(Class<?> type, String name) {
        for (Field f : type.getDeclaredFields()) {
            if (f.getName().equals(name) && !f.isSynthetic()) {
                return true;
            }
        }
        return false;
    }

}
