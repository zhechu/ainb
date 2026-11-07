package cn.enlev.ainb.module.qlzg.dal.mysql.provenance;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo.QlzgProvenanceListRespVO;
import cn.enlev.ainb.module.qlzg.controller.admin.provenance.vo.QlzgProvenanceRespVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.provenance.QlzgProvenanceDO;
import cn.enlev.ainb.module.qlzg.enums.QlzgProvenanceSourceTypeEnum;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link QlzgProvenanceMapper} 的 DB 测试 —— I6-a
 *
 * <h3>🔴 为什么必须是 {@code BaseDbUnitTest} 而不是 Mockito</h3>
 * 与 {@code QlzgCalculationMapperTest} 同一条理由：本类要钉的几件事
 * <b>整个</b>落在 wrapper 拼出来的 SQL 里，而 Mock 出来的 Mapper 对任何 SQL 都「被调用了一次」。
 * <ul>
 * <li>{@code selectTraceableCaseIds} 是 <b>R31</b>
 *     （{@code cases.selectedUntraceableCount == 0}，BLOCK）的<b>唯一</b>判定输入。
 *     它拼出来的条件少任何一个，R31 都会朝<b>恒真</b>那一边滑 ——
 *     而一条恒绿的 BLOCK 规则比没有规则更坏：
 *     复核工作台上它显示「通过」，评估师据此定稿，
 *     三年后质询现场翻开依据清单，发现那几条案例一条也说不清从哪来。
 *     全程 HTTP 200、无异常、无日志。</li>
 * <li>{@code bindReport} 是本表<b>唯一</b>的 UPDATE，
 *     它的安全性整个落在 {@code .isNull(reportId)} 与 {@code .set(reportId)} 这两句上：
 *     少了前者，「复核打回来 → 改 → 重新出稿」会把已经挂在报告 A 上的溯源悄悄搬到报告 B，
 *     而报告 A 早就导出了 —— 三年后翻档案，A 的依据清单少了几行、B 的多了几行，
 *     两边都对不上原文；多了后者（比如顺手 {@code set} 一列证据），
 *     那就是一次<b>对已出具报告的档案的篡改</b>，而 {@code PROVENANCE_IMMUTABLE}
 *     的全部实现方式就是「Service 层没有 update 这个名字」。</li>
 * <li>🔴 两个读方法<b>各自</b>的投影清单：{@code selectListByReportId} 显式 {@code select}
 *     了十来列（为了不把 {@code mediumtext} 的原文快照跟着清单接口一起送出去），
 *     而<b>显式投影的漏列是静默的</b> —— 那一列在清单端点上恒为 {@code null}、
 *     在弹层端点上有值，两个接口都返回 200，编译期、类型检查、单测一个都发现不了。
 *     {@code create_time} 与 {@code creator} 已经这么栽过一次（I6-a 引入，I6-b 才发现，
 *     而发现它的人不是在跑测试，是在给弹层接人名时拿到一片 null）。
 *     所以 {@code ReadProjections} 里那条覆盖守卫是<b>反射式</b>的：
 *     它拿 VO 的字段清单去比整行读出来的值，加字段的人不需要记得来补断言。</li>
 * </ul>
 *
 * <h3>🔴 本类<b>不</b>测 Service 那几道校验</h3>
 * 拒收预留类型、缺 {@code snapshot_text}、CALC 缺 {@code formula_text}、
 * TEMPLATE 缺 {@code clause_ref}、AI 的 {@code confidence} 越界……
 * 那些是 {@code QlzgProvenanceServiceImpl#validate} 的活，
 * 在<b>入库之前</b>就该抛。写在这里的话两边各测一半、各漏一半，
 * 而「本表能不能收到一行没有快照的溯源」这个问题
 * 在 DB 层的答案永远是「能」（库里那一列是可空的 {@code text}）——
 * 🔴 那条 NOT NULL 是<b>业务</b>约束不是<b>数据库</b>约束，
 * 所以它只能靠 Service 层的测试钉，本类不假装钉得住。
 *
 * @author 走进新时代
 */
@Import(QlzgDbUnitTestConfiguration.class)
public class QlzgProvenanceMapperTest extends BaseDbUnitTest {

    private static final Long TENANT = 131L;
    private static final Long REPORT_A = 7001L;
    private static final Long REPORT_B = 7002L;
    private static final Long FIELD_ID = 8801L;
    private static final Long CASE_1 = 9101L;
    private static final Long CASE_2 = 9102L;

    /**
     * 清单 VO 上<b>不来自本表任何一列</b>的两个字段，投影覆盖守卫跳过它们
     *
     * <p>{@code sourceTypeDescription} 是枚举的中文名（{@code QlzgProvenanceSourceTypeEnum}），
     * {@code creatorNickname} 是 Controller 装配那一刻拿 {@code creator} 去
     * {@code system_users} 换回来的人名 —— 两者都是<b>读出来之后</b>才算的，
     * 库里没有对应的列，也就没有「投影漏了它」这件事可言。
     *
     * <p>🔴 本集合<b>只许装 DO 上压根找不到同名列的名字</b>，守卫自己会复检这一条。
     * 那句复检拦的正是绕过手法本身：投影漏了一列 → 守卫变红 →
     * 最省事的修法是往这里塞一个名字。塞进去之后就再也没人知道那一列是漏的还是派生的，
     * 而清单接口上它恒为 {@code null}、类型检查与单测全绿 ——
     * {@code create_time} 与 {@code creator} 已经这么栽过一次（见
     * {@code QlzgProvenanceMapper#selectListByReportId} 的注释）。
     */
    private static final Set<String> DERIVED_VO_FIELDS = Set.of("sourceTypeDescription", "creatorNickname");

    @Resource
    private QlzgProvenanceMapper provenanceMapper;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    // ========== 夹具 ==========

    /**
     * 插一行溯源并返回它的自增 id
     *
     * <p>🔴 逐行 {@code insert} 而不是 {@code insertBatch}：要拿自增 id，
     * 而 {@code Db.saveBatch} 的 id 回填在 H2 上不可靠
     * （同一条理由见 {@code QlzgCalculationMapperTest#insert}）
     *
     * <p>🔴 这里<b>直接调 Mapper</b> 而不是走 {@code QlzgProvenanceService#create}：
     * 本类测的就是 Mapper，而 Service 那七道校验会挡掉大半夹具形状
     * （比如「两个指针都为空的 CASE 行」正是要测的<b>反面</b>，
     * 而它未必过得校验）。
     * ⚠️ 这<b>不</b>违反 {@code QlzgProvenanceWritePathGuardTest}：
     * 那条守卫的扫描域是 {@code src/main/java}，测试源码不在内 ——
     * 夹具要能造出「不合法的行」才测得出读侧的判据
     */
    private Long insert(QlzgProvenanceSourceTypeEnum sourceType, Long sourceId, Long reportId,
                        String originUrl, Long snapshotFileId) {
        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setReportId(reportId);
        row.setFieldId(FIELD_ID);
        row.setSourceType(sourceType.getType());
        row.setSourceId(sourceId);
        row.setLocator("终选记录 qlzg_case_match #2048");
        row.setSnapshotText("成交价 1,200,000 元 / 建筑面积 128.60 ㎡");
        row.setSnapshotAt(LocalDateTime.of(2026, 11, 4, 9, 0, 0));
        row.setOriginUrl(originUrl);
        row.setSnapshotFileId(snapshotFileId);
        provenanceMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        return row.getId();
    }

    private Long insertCase(Long caseId, Long reportId, String originUrl, Long snapshotFileId) {
        return insert(QlzgProvenanceSourceTypeEnum.CASE, caseId, reportId, originUrl, snapshotFileId);
    }

    /** 一条「追得下去」的 CASE 行：有直链 */
    private Long insertTraceableCase(Long caseId, Long reportId) {
        return insertCase(caseId, reportId, "https://example.com/deal/" + caseId, null);
    }

    /**
     * 一行<b>每一列都有值</b>的溯源 —— 投影覆盖守卫的专用夹具
     *
     * <p>🔴 必须逐列填满，理由很硬：那条守卫的判据是
     * 「整行读出来的值 == 投影读出来的值」，而 {@code null == null} 也算相等。
     * 少填一列，那一列上的比对就是<b>空转</b>的 ——
     * 于是「投影漏了这一列」这个缺陷正好在<b>被漏掉的那一列</b>上不被发现。
     * 守卫自己会复检这件事（{@code assertNotNull(expected, ...)}），
     * 所以夹具漏填不是静默通过，而是换一句更清楚的报错。
     *
     * <p>⚠️ {@code creator} 要<b>显式</b>设：{@code DefaultDBFieldHandler} 只在
     * 「字段为 null 且存在登录用户」时才填，而 H2 单测里没有登录用户 ——
     * 不设的话它落库成 DDL 的默认值 {@code ''}。空串与「漏投影」的表现（{@code null}）
     * 只差一个空串，界面上一样是「这一列没人写过」，正是 I6-b 接人名时踩到的那一脚。
     *
     * <p>⚠️ {@code confidence} 在这里<b>刻意</b>填了值，尽管按 §11.8.1 只有 AI 类才写它：
     * 本类测的是投影，不是业务口径（那一条在 {@code QlzgProvenanceServiceImpl} 的校验里钉），
     * 而这一列不填的话守卫就覆盖不到它 —— 一个恒空的列正是最容易被人从 {@code select}
     * 清单里顺手删掉、又最没人会发现的那一个。
     */
    private Long insertFullyPopulated() {
        QlzgProvenanceDO row = new QlzgProvenanceDO();
        row.setReportId(REPORT_A);
        row.setFieldId(FIELD_ID);
        row.setSourceType(QlzgProvenanceSourceTypeEnum.CASE.getType());
        row.setSourceId(CASE_1);
        row.setLocator("终选记录 qlzg_case_match #2048");
        row.setSnapshotText("成交价 1,200,000 元 / 建筑面积 128.60 ㎡");
        row.setSnapshotFileId(32768L);
        row.setSnapshotAt(LocalDateTime.of(2026, 11, 4, 9, 0, 0));
        row.setOriginUrl("https://example.com/deal/2025-08-12");
        row.setAttribution("数据来源：中房指数系统，引用日期 2025-08-12");
        row.setFormulaText("1,200,000 × 1.08 × 0.95 = 1,231,200");
        row.setConfidence(new BigDecimal("0.9500"));
        row.setCreator("777");
        provenanceMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        return row.getId();
    }

    /**
     * 一个类（含全部父类）上的实例字段，子类在前
     *
     * <p>🔴 必须往父类走：{@code creator} / {@code createTime} 在 {@code BaseDO} 上，
     * 而 {@code QlzgProvenanceDO#getDeclaredFields()} 拿不到它们 ——
     * 只查本类的话，守卫恰好漏掉的正是<b>已经栽过</b>的那两列。
     * {@code isSynthetic} 过滤掉字节码增强塞进来的字段（覆盖率插桩之类），
     * 那些名字在 VO 上不存在，会把守卫报成「DO 上找不到同名列」。
     */
    private static List<Field> instanceFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                    f.setAccessible(true);
                    fields.add(f);
                }
            }
        }
        return fields;
    }

    /** 按名字在类（含全部父类）上找字段，找不到返回 {@code null} */
    private static Field fieldOf(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // 往父类接着找 —— BaseDO 上的 creator / createTime 就是这么找到的
            }
        }
        return null;
    }

    @Nested
    @DisplayName("selectTraceableCaseIds：R31 的唯一判定输入（BLOCK）")
    class SelectTraceableCaseIds {

        @Test
        @DisplayName("有直链的算追得下去，两个指针都空的不算")
        void aRowWithEitherPointerIsTraceable() {
            TenantContextHolder.setTenantId(TENANT);
            insertTraceableCase(CASE_1, REPORT_A);
            insertCase(CASE_2, REPORT_A, null, 32768L);
            Long bare = insertCase(9103L, REPORT_A, null, null);

            Set<Long> traceable = provenanceMapper.selectTraceableCaseIds(
                    List.of(CASE_1, CASE_2, 9103L), REPORT_A);

            assertEquals(Set.of(CASE_1, CASE_2), traceable,
                    "🔴 origin_url 与 snapshot_file_id 二者【有一个】非空就够："
                            + "直链会失效，而快照文件不会；反过来，"
                            + "只有截图没有直链的行同样是可举证的。"
                            + "两个都空的那一行才是 R31 要拦的 —— "
                            + "它说不清这个成交价是从哪儿来的");
            assertNotNull(provenanceMapper.selectById(bare).getSnapshotText(),
                    "反面那一行【有原文快照文本】却仍不算追得下去：判据认的是"
                            + "origin_url / snapshot_file_id 这两个【指针】列，"
                            + "不是 snapshot_text。这不是矛盾 —— 一段没有出处标注的文字"
                            + "自证不了它是从哪份材料上抄来的");
        }

        @Test
        @DisplayName("🔴 只认 source_type='CASE' 的行：同号的 PARAM 行不能替一条案例作证")
        void otherSourceTypesDoNotCount() {
            TenantContextHolder.setTenantId(TENANT);
            // qlzg_param 里编号 9101 的那一行与 qlzg_case 里编号 9101 的那一行
            // 是【两张表里同号的两行】—— idx_source 的两列必须一起用，正是为了这个
            insert(QlzgProvenanceSourceTypeEnum.PARAM, CASE_1, REPORT_A,
                    "https://example.com/param", null);

            assertTrue(provenanceMapper.selectTraceableCaseIds(List.of(CASE_1), REPORT_A).isEmpty(),
                    "🔴 本列是一个【多态外键】，库里没有任何约束能保证它指对了表。"
                            + "只按 source_id 查（漏掉 source_type 那一句）的话，"
                            + "一条参数的溯源会让一条同编号的案例「被追溯」，"
                            + "而 R31 判的是案例 —— 于是它恒绿");
        }

        @Test
        @DisplayName("🔴 只认【这份报告】上的行：挂在报告 A 上的溯源不能让报告 B 的 R31 通过")
        void rowsOnAnotherReportDoNotCount() {
            TenantContextHolder.setTenantId(TENANT);
            insertTraceableCase(CASE_1, REPORT_A);

            assertTrue(provenanceMapper.selectTraceableCaseIds(List.of(CASE_1), REPORT_B).isEmpty(),
                    "🔴 同一条案例被两份报告选用是很常见的（同一个小区、两次评估）。"
                            + "漏掉 report_id 那一句的话，报告 B 一条溯源都没写，"
                            + "R31 也会因为报告 A 写过而判通过 —— "
                            + "而 B 的依据清单是空的，B 才是被质询的那一份");
        }

        @Test
        @DisplayName("🔴🔴 刻意【不】join qlzg_case：案例行压根不存在，判定照样成立")
        void itNeverJoinsTheCaseTable() {
            TenantContextHolder.setTenantId(TENANT);
            // 夹具里【没有】插入任何 qlzg_case 行 —— 本类连那张表的 Mapper 都不注入。
            // 这一条用例的全部意义就在于：判定与那张表无关
            insertTraceableCase(CASE_1, REPORT_A);

            assertEquals(Set.of(CASE_1),
                    provenanceMapper.selectTraceableCaseIds(List.of(CASE_1), REPORT_A),
                    "🔴 判据读的是 qlzg_provenance 自己那两个指针列，"
                            + "【不是】qlzg_case.evidence_file_id / origin_url。"
                            + "理由很具体：手动录入案例的佐证材料是【必填】的"
                            + "（I2-b 的三屏通道），所以读活表会让 R31 【恒为真】——"
                            + "而一条恒绿的 BLOCK 规则比没有规则更坏。"
                            + "顺带：案例行后来被删了也不影响本判定，"
                            + "那正是 §11.8.2「指针会失效、快照不会」要的效果");
        }

        @Test
        @DisplayName("同一条案例两行溯源（更正行）只算一次，结果去重且升序")
        void duplicateRowsForOneCaseCollapseToOne() {
            TenantContextHolder.setTenantId(TENANT);
            insertCase(CASE_2, REPORT_A, null, null);
            // 第一行写错了（两个指针都空），按 PROVENANCE_IMMUTABLE 的处置是【再加一行】更正
            insertTraceableCase(CASE_2, REPORT_A);
            insertTraceableCase(CASE_1, REPORT_A);

            assertEquals(List.of(CASE_1, CASE_2),
                    List.copyOf(provenanceMapper.selectTraceableCaseIds(
                            List.of(CASE_2, CASE_1, CASE_2), REPORT_A)),
                    "🔴 数的是【案例】不是【溯源行】：R31 问的是「每一条选用案例可追溯」，"
                            + "同一条案例有两行（一行写错、一行更正）只需要其中一行追得下去。"
                            + "按行数算的话 QlzgRuleFactLoader#untraceableSelectedCount "
                            + "那个减法会得出一个负数或一个虚高的数，"
                            + "而评估师照着「还有 2 条」去找只会找到 1 条。"
                            + "升序是为了让两次装载产出【逐字相同】的事实集合");
        }

        @Test
        @DisplayName("跨租户：别人那份报告上的溯源不算")
        void otherTenantsRowsAreInvisible() {
            TenantContextHolder.setTenantId(TENANT);
            insertTraceableCase(CASE_1, REPORT_A);

            TenantContextHolder.setTenantId(TENANT + 1);
            assertTrue(provenanceMapper.selectTraceableCaseIds(List.of(CASE_1), REPORT_A).isEmpty(),
                    "租户插件自动加 tenant_id = ?：两家机构选用了同一条案例时，"
                            + "A 机构写过的溯源不能让 B 机构的 R31 通过");
        }

        @Test
        @DisplayName("空入参 / null 报告编号 → 空集合，且不发 SQL（IN () 是语法错误）")
        void degenerateInputsAreNoOps() {
            TenantContextHolder.setTenantId(TENANT);
            insertTraceableCase(CASE_1, REPORT_A);

            assertTrue(provenanceMapper.selectTraceableCaseIds(List.of(), REPORT_A).isEmpty());
            assertTrue(provenanceMapper.selectTraceableCaseIds(null, REPORT_A).isEmpty());
            assertTrue(provenanceMapper.selectTraceableCaseIds(List.of(CASE_1), null).isEmpty(),
                    "🔴 reportId 为 null 时返回空集【不是】「全都追不下去」的中性值："
                            + "它会让 R31 的计数等于全部终选条数，方向是【拦】——"
                            + "与 bindReport 对 null 返回 0 同一个口径。"
                            + "而没有报告就压根没有「可追溯」这件事可言");
        }
    }

    @Nested
    @DisplayName("bindReport：本表唯一的 UPDATE，只改 report_id 一列")
    class BindReport {

        @Test
        @DisplayName("两行都是空的 → 都挂上，返回 2")
        void bindsBothWhenBothAreFree() {
            TenantContextHolder.setTenantId(TENANT);
            Long one = insertTraceableCase(CASE_1, null);
            Long two = insertTraceableCase(CASE_2, null);

            assertEquals(2, provenanceMapper.bindReport(REPORT_A, List.of(one, two)));
            assertEquals(REPORT_A, provenanceMapper.selectById(one).getReportId());
            assertEquals(REPORT_A, provenanceMapper.selectById(two).getReportId());
        }

        @Test
        @DisplayName("🔴 已经挂在报告 A 上的行【不会】被搬到报告 B，返回值只数真改动的那几行")
        void anOwnedRowIsNeverMovedToAnotherReport() {
            TenantContextHolder.setTenantId(TENANT);
            Long owned = insertTraceableCase(CASE_1, null);
            assertEquals(1, provenanceMapper.bindReport(REPORT_A, List.of(owned)));
            Long free = insertTraceableCase(CASE_2, null);

            // 重新出稿：同一批溯源再绑一次，而这次多了一行新的
            assertEquals(1, provenanceMapper.bindReport(REPORT_B, List.of(owned, free)),
                    "🔴 返回值是【实际改动的行数】，调用方要与 ids.size() 比对："
                            + "这里是 1 而不是 2，差的那一行正是「已经挂过」的那一行。"
                            + "QlzgReportServiceImpl#checkBound 的处置是 WARN —— "
                            + "重新成文时差值非零是【正常】的，静默吞掉差值的后果是"
                            + "一份报告的溯源清单少了几行，而所有接口都返回 200");

            assertEquals(REPORT_A, provenanceMapper.selectById(owned).getReportId(),
                    "🔴 少了 .isNull(reportId) 那一句，这一格就会变成 REPORT_B："
                            + "报告 A 早就导出了、看不出来少了一行依据，"
                            + "而三年后翻档案两边都对不上原文");
            assertEquals(REPORT_B, provenanceMapper.selectById(free).getReportId());
        }

        @Test
        @DisplayName("🔴🔴 只动 report_id 一列：全部证据列逐字不变，连 update_time 之外的东西都不碰")
        void evidenceColumnsAreUntouched() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insert(QlzgProvenanceSourceTypeEnum.CALC, 512L, null, null, null);
            QlzgProvenanceDO before = provenanceMapper.selectById(id);

            assertEquals(1, provenanceMapper.bindReport(REPORT_A, List.of(id)));

            QlzgProvenanceDO after = provenanceMapper.selectById(id);
            assertEquals(REPORT_A, after.getReportId());
            assertEquals(before.getSourceType(), after.getSourceType());
            assertEquals(before.getSourceId(), after.getSourceId());
            assertEquals(before.getLocator(), after.getLocator());
            assertEquals(before.getSnapshotText(), after.getSnapshotText());
            assertEquals(before.getSnapshotAt(), after.getSnapshotAt());
            assertEquals(before.getAttribution(), after.getAttribution());
            assertEquals(before.getFormulaText(), after.getFormulaText());
            assertEquals(before.getConfidence(), after.getConfidence());
            assertEquals(before.getFieldId(), after.getFieldId());
        }

        @Test
        @DisplayName("空集合 / null → 返回 0 且不发 SQL")
        void degenerateInputsAreNoOps() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insertTraceableCase(CASE_1, null);

            assertEquals(0, provenanceMapper.bindReport(REPORT_A, List.of()));
            assertEquals(0, provenanceMapper.bindReport(REPORT_A, null));
            assertEquals(0, provenanceMapper.bindReport(null, List.of(id)));
            assertNull(provenanceMapper.selectById(id).getReportId(),
                    "🔴 空集合时必须【不发 SQL】：IN () 在 MySQL 与 H2 上都是语法错误，"
                            + "而 bindReport 的调用方手里那一批 id 是从几个集合求并得来的，"
                            + "其中任何一路为空都会走到这里");
        }

        @Test
        @DisplayName("跨租户：别人那份溯源挂不上")
        void otherTenantsRowIsUntouched() {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insertTraceableCase(CASE_1, null);

            TenantContextHolder.setTenantId(TENANT + 1);
            assertEquals(0, provenanceMapper.bindReport(REPORT_A, List.of(id)));

            TenantContextHolder.setTenantId(TENANT);
            assertNull(provenanceMapper.selectById(id).getReportId());
        }
    }

    @Nested
    @DisplayName("两个读方法的投影差异：清单不取原文，弹层取")
    class ReadProjections {

        @Test
        @DisplayName("🔴 selectListByReportId 不取 snapshot_text —— 返回的行里那一列恒为 null，即使库里有值")
        void theListProjectionOmitsTheSnapshotText() {
            TenantContextHolder.setTenantId(TENANT);
            insertTraceableCase(CASE_1, REPORT_A);

            List<QlzgProvenanceDO> list = provenanceMapper.selectListByReportId(REPORT_A);

            assertEquals(1, list.size());
            assertNull(list.get(0).getSnapshotText(),
                    "🔴 这是【投影】的结果，不是数据的状态。"
                            + "mediumtext 一列，一份报告几百行，而清单上只显示三列。"
                            + "⚠️ 于是「null」在这里与「这条真的没有快照」长得一模一样 —— "
                            + "那个歧义正是 Controller 把清单与弹层拆成两个 VO 的理由"
                            + "（QlzgProvenanceListRespVO 上压根没有这个属性，读不到就不会误读）");
            assertNotNull(list.get(0).getLocator(), "其余列照常取回");
            assertNotNull(list.get(0).getSourceType());
            assertEquals(CASE_1, list.get(0).getSourceId());
        }

        @Test
        @DisplayName("🔴 清单端点的投影必须覆盖 QlzgProvenanceListRespVO 的每一个字段——漏一列就红")
        void theListProjectionCoversEveryFieldTheListVoPromises() throws Exception {
            TenantContextHolder.setTenantId(TENANT);
            Long id = insertFullyPopulated();

            QlzgProvenanceDO whole = provenanceMapper.selectById(id);
            List<QlzgProvenanceDO> list = provenanceMapper.selectListByReportId(REPORT_A);
            assertEquals(1, list.size());
            QlzgProvenanceDO projected = list.get(0);

            // ① 派生集自检：只许装 DO 上压根没有同名列的名字，理由见 DERIVED_VO_FIELDS 的注释
            List<String> derivedButReal = new ArrayList<>();
            for (String name : DERIVED_VO_FIELDS) {
                if (fieldOf(QlzgProvenanceDO.class, name) != null) {
                    derivedButReal.add(name);
                }
            }
            assertTrue(derivedButReal.isEmpty(),
                    "DERIVED_VO_FIELDS 里这几个名字在 DO 上【有】同名列：" + derivedButReal
                            + "。它们不是派生字段，是被从 select 清单里漏掉的真列 —— "
                            + "把真列塞进派生集正是绕过本守卫的手法，塞进去之后清单接口上它恒为 null，"
                            + "而编译期与类型检查都是绿的");

            // ② 清单 VO 的每一个字段：整行读出来的值必须与投影读出来的值相等
            List<String> absent = new ArrayList<>();
            List<String> mismatched = new ArrayList<>();
            for (Field voField : instanceFields(QlzgProvenanceListRespVO.class)) {
                String name = voField.getName();
                if (DERIVED_VO_FIELDS.contains(name)) {
                    continue;
                }
                Field doField = fieldOf(QlzgProvenanceDO.class, name);
                if (doField == null) {
                    absent.add(name);
                    continue;
                }
                Object expected = doField.get(whole);
                // 🔴 反例自检：整行那一侧【不许】是 null，否则 null == null 也算相等，
                //    这一列上的比对就是空转的 —— 而空转的正好是被漏掉的那一列
                assertNotNull(expected, "夹具漏填了 " + name + "：整行读出来就是 null，"
                        + "于是「投影漏了这一列」在本列上永远测不出来。"
                        + "去 insertFullyPopulated() 里把它填上");
                Object actual = doField.get(projected);
                if (!Objects.equals(expected, actual)) {
                    mismatched.add(name + "（整行=" + expected + "，投影=" + actual + "）");
                }
            }
            assertTrue(absent.isEmpty(),
                    "清单 VO 上有这几个字段，而 QlzgProvenanceDO 上找不到同名列：" + absent
                            + "。要么是 VO 与 DO 起名不一致（那 Controller 的装配方法八成是手写死的，"
                            + "本守卫也就管不到它），要么是这一列本该进 DERIVED_VO_FIELDS");
            assertTrue(mismatched.isEmpty(),
                    "🔴 selectListByReportId 的 select 清单漏了这几列：" + mismatched
                            + "。漏列是【静默】的：清单端点上它恒为 null、弹层端点上有值，"
                            + "两个接口都返回 200，编译期与类型检查都是绿的。"
                            + "修法是往 QlzgProvenanceMapper#selectListByReportId 那句 "
                            + "wrapper.select(...) 里补上对应的 getter —— "
                            + "create_time 与 creator 已经这么栽过一次");

            // ③ 另一半：弹层 VO 自己声明的那几列，在清单端点上【必须】是 null
            for (Field voField : QlzgProvenanceRespVO.class.getDeclaredFields()) {
                if (Modifier.isStatic(voField.getModifiers()) || voField.isSynthetic()) {
                    continue;
                }
                String name = voField.getName();
                Field doField = fieldOf(QlzgProvenanceDO.class, name);
                assertNotNull(doField, "弹层 VO 的 " + name + " 在 DO 上找不到同名列");
                assertNotNull(doField.get(whole),
                        "夹具漏填了 " + name + "，于是下面那句「投影上必须是 null」证不了任何事");
                assertNull(doField.get(projected),
                        "🔴 " + name + " 是弹层 VO 独有的列，清单端点【刻意不】select 它："
                                + "mediumtext 一列，一份报告几百行，而清单上只显示三列。"
                                + "顺手把整行 select 回来的话界面上一个字节都不会变，"
                                + "只有响应体从几十 KB 变成几 MB —— 而这一句是唯一能发现它的地方");
            }
        }

        @Test
        @DisplayName("selectListByFieldId 取回整行（含原文快照），且一格的【多行】都返回")
        void theFieldProjectionReturnsWholeRowsIncludingCorrections() {
            TenantContextHolder.setTenantId(TENANT);
            Long wrong = insertCase(CASE_1, REPORT_A, null, null);
            Long correction = insertTraceableCase(CASE_1, REPORT_A);

            List<QlzgProvenanceDO> rows = provenanceMapper.selectListByFieldId(FIELD_ID);

            assertEquals(2, rows.size(),
                    "🔴 一格可以有多行：写错了要更正时是【再加一行】而不是改它"
                            + "（PROVENANCE_IMMUTABLE）。只返回一行的话更正行永远显示不出来，"
                            + "而两行都在才是诚实的档案");
            assertEquals(List.of(wrong, correction), rows.stream().map(QlzgProvenanceDO::getId).toList(),
                    "按 id 升序 = 入库顺序，于是「先写错的那一行、后更正的那一行」"
                            + "在弹层上的先后与它们在档案里的先后一致");
            assertNotNull(rows.get(0).getSnapshotText(),
                    "🔴 这一条是【唯一】把 snapshot_text 取回来的批量读方法，"
                            + "而它可以这么做的理由正是「一次只读一格」。"
                            + "验收 D8 的判据③「显示快照本身而不是一个链接」就落在这里");
        }

        @Test
        @DisplayName("两个读方法对 null 入参都返回空列表，不发 SQL")
        void nullIdsReturnEmptyLists() {
            TenantContextHolder.setTenantId(TENANT);
            assertTrue(provenanceMapper.selectListByReportId(null).isEmpty());
            assertTrue(provenanceMapper.selectListByFieldId(null).isEmpty());
        }

        @Test
        @DisplayName("跨租户：别人的溯源清单读不到")
        void otherTenantsRowsAreInvisible() {
            TenantContextHolder.setTenantId(TENANT);
            insertTraceableCase(CASE_1, REPORT_A);

            TenantContextHolder.setTenantId(TENANT + 1);
            assertTrue(provenanceMapper.selectListByReportId(REPORT_A).isEmpty());
            assertTrue(provenanceMapper.selectListByFieldId(FIELD_ID).isEmpty());
        }
    }

}
