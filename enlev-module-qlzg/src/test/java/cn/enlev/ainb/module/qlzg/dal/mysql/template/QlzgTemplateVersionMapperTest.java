package cn.enlev.ainb.module.qlzg.dal.mysql.template;

import cn.enlev.ainb.framework.tenant.core.context.TenantContextHolder;
import cn.enlev.ainb.framework.tenant.core.util.TenantUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseDbUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.template.QlzgTemplateVersionDO;
import cn.enlev.ainb.module.qlzg.framework.QlzgDbUnitTestConfiguration;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code TemplateVersionSnapshotInArchiveIT} —— 方案 §19.3 测试 <b>#30</b> 的 <b>I6 半边（①②④）</b>
 *
 * <h3>🔴 类名为什么不是清单上那个 {@code ...IT}</h3>
 * surefire 的默认 includes 只有 {@code *Test.java} / {@code Test*.java} / {@code *Tests.java}
 * / {@code *TestCase.java}，而本仓<b>没有配 failsafe</b> ——
 * 一个叫 {@code *IT} 的类<b>永远不会被执行</b>，而它在清单上看起来是「已交付」。
 * 同一条处置见 {@code QlzgWorkModeM0Test}（清单第 1 条 {@code WorkModeM0IT}）。
 *
 * <h3>🔴 #30 的四步里，本类只做 I6 的那三步，第 ③ 步<b>刻意不做</b></h3>
 * <ol>
 *   <li><b>①</b> 发布模板 v1 → 出报告 A → 归档；</li>
 *   <li><b>②</b> 改模板发布 v2 → 出报告 B → 归档；</li>
 *   <li><b>③</b> 物理删除 v1 的 {@code qlzg_template_version} 行 → 报告 A 仍能重渲染出
 *       与归档件 {@code sha256} 逐字节一致的 docx；</li>
 *   <li><b>④</b> {@code qlzg_template_version} <b>没有 100 版滚动窗口</b> ——
 *       发到第 101 版，第 1 版<b>必须还在</b>。</li>
 * </ol>
 * V5 那一行的迭代列自己写着「<b>I6（①②④）+ I31（③）</b>」，而 ③ 做不到不是偷懒：
 * 它要「从<b>归档件</b>里重渲染」，而<b>归档动作本身是 I31 的交付物</b> ——
 * MVP 里 {@code qlzg_archive} 那张表恒为空（同一条事实见
 * {@code QlzgFileRetentionChecker} 的类注释：它因此把判据落在
 * 「该项目下有没有非 DRAFT 报告」上，而不是查归档表）。
 * 🔴 ①② 里的「归档」两字同理，本类做到<b>归档的前一格</b>为止：
 * 报告 A 钉住 v1、报告 B 钉住 v2，而 <b>v1 那一行在 v2 发布之后一个字都没变</b> ——
 * 归档要快照的正是这一行（§11.17.8 那张表的五行快照项），
 * 它若在发新版时被改过，快照下来的就不是当年那一版。
 *
 * <h3>🔴 为什么必须是 {@code BaseDbUnitTest} 而不是 Mockito</h3>
 * 与 {@code QlzgProvenanceMapperTest} 同一条理由：#30 ④ 要钉的<b>整个</b>落在
 * wrapper 拼出来的 SQL 里，而 Mock 出来的 Mapper 对任何 SQL 都「被调用了一次」。
 * 具体到本表，两个形状只有真库能分辨：
 * <ul>
 *   <li>{@code selectListByTemplateId} 里被人顺手加一句 {@code .last("LIMIT 100")} ——
 *       那就是 infra 那个滚动窗口的<b>读侧</b>翻版：版本行还在库里，
 *       而版本历史页只显示最新 100 个，第 1 版<b>查不出来</b>。
 *       Mock 对加不加 LIMIT 返回同一个 {@code List}，测试恒绿；</li>
 *   <li>{@code switchCurrent} 那句 {@code SET is_current = (id = ?)} ——
 *       它的全部价值在「<b>一条</b> SQL 而不是两条」：两条之间被打断会留下
 *       <b>零个</b>或<b>两个</b>当前版，而 {@code selectCurrentByTemplateId}
 *       对两个当前版抛的是 {@code TooManyResultsException}（报错指着 MyBatis 而不是指着数据）。
 *       这一条要在真库上看「切完之后恰好一个 {@code is_current = true}」，
 *       而 Mock 只会告诉你 {@code switchCurrent} 被调了一次。</li>
 * </ul>
 *
 * <h3>🔴 本类<b>不</b>测发布那一路的校验</h3>
 * 闸 B 三道、变更说明从第 2 版起必填、发布时三处写在一个事务里并对一次账 ——
 * 那些是 {@code QlzgTemplateDesignServiceImpl} 的活，
 * 已经在 {@code QlzgTemplateDesignServiceImplTest} 里逐条钉住了。
 * 本类只钉<b>库层面的三条不变量</b>：读不截断、切当前版只动一列、跨租户读得到平台行。
 *
 * <p>🔴 而「有没有人给这张表加一条 DELETE」这件事<b>库层面测不出来</b> ——
 * 一次 {@code deleteById} 在真库上照样成功、返回 1、没有任何异常。
 * 那一半由源码守卫 {@code QlzgTemplateVersionSnapshotGuardTest} 看着（#30 ④ 的另半张网）。
 *
 * @author 走进新时代
 */
@Import(QlzgDbUnitTestConfiguration.class)
public class QlzgTemplateVersionMapperTest extends BaseDbUnitTest {

    private static final Long TENANT = 131L;

    /** 机构自有模板 */
    private static final Long TEMPLATE_ID = 4101L;

    /** 另一个模板，用来钉「版本清单不串门」 */
    private static final Long OTHER_TEMPLATE_ID = 4102L;

    /** 平台公共模板（{@code tenant_id = 0}） */
    private static final Long PLATFORM_TEMPLATE_ID = 4103L;

    /**
     * #30 ④ 的那个数：infra 的 {@code FormDesignVersionDO#MAX_KEEP_VERSIONS} 是 100，
     * 所以本类<b>必须发到 101</b> —— 发到 100 的话，一个照抄了窗口的实现
     * 恰好还在窗口内，断言绿得毫无意义
     */
    private static final int VERSIONS_PAST_THE_WINDOW = 101;

    @Resource
    private QlzgTemplateVersionMapper templateVersionMapper;

    @BeforeEach
    void setUpTenant() {
        TenantContextHolder.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("#30 ④：发到第 101 版，第 1 版必须还在 —— 本表刻意不抄 infra 那个 100 版滚动窗口")
    void theFirstVersionSurvivesTheHundredAndFirst() {
        // ① 发布 v1（= #30 的第 ① 步：出报告 A 之前的那一格）
        Long firstVersionId = publish(TEMPLATE_ID, 1, 5101L, true);
        String frozenAtFirst = fingerprint(firstVersionId);

        // ② 连着改 100 次模板（= #30 的第 ② 步重复 100 遍，把版本号推过 infra 那个窗口）
        Long lastVersionId = null;
        for (int versionNo = 2; versionNo <= VERSIONS_PAST_THE_WINDOW; versionNo++) {
            lastVersionId = publish(TEMPLATE_ID, versionNo, 5100L + versionNo, true);
        }

        // 🔴 判据 1：一行都没少。滚动窗口的实现方式就是「插完删最旧的」，
        //    所以「行数还是 101」与「第 1 版还在」是同一件事的两种问法，两个都问
        List<QlzgTemplateVersionDO> all = templateVersionMapper.selectListByTemplateId(TEMPLATE_ID);
        assertEquals(VERSIONS_PAST_THE_WINDOW, all.size(),
                "🔴 发到第 101 版之后应当还是 101 行。少了就是有人给这张表加了滚动窗口 —— "
                        + "而 infra 的 FormDesignVersionDO 上正好挂着一个 MAX_KEEP_VERSIONS = 100，"
                        + "抄过来的后果是 2026 年那份报告在 2056 年渲染不出来（法第 29 条的 30 年档案）");

        // 🔴 判据 2：降序，最新在前、第 1 版在末尾（版本历史页就按这个顺序显示）
        assertEquals(VERSIONS_PAST_THE_WINDOW, (int) all.get(0).getVersionNo());
        assertEquals(1, (int) all.get(all.size() - 1).getVersionNo());
        assertEquals(firstVersionId, all.get(all.size() - 1).getId());

        // 🔴 判据 3：第 1 版<b>按 id 也读得回来</b>，而且冻结的那几列逐字未变。
        //    成文走的就是这一条路（report.template_version_id → selectByIdAcrossTenants），
        //    所以「列表里有它」还不够，得能按 id 取到
        QlzgTemplateVersionDO first = templateVersionMapper.selectByIdAcrossTenants(firstVersionId);
        assertNotNull(first, "🔴 第 1 版必须还能按 id 读回来：qlzg_report 指着它，"
                + "读不到就等于「这份报告用的是哪一版模板」这个问题的答案没了");
        assertFalse(first.getIsCurrent(), "当前版应当是第 101 版，第 1 版的 is_current 早该翻成 false");
        assertEquals(frozenAtFirst, fingerprint(firstVersionId),
                "🔴 发了 100 版之后，第 1 版冻结的那几列必须逐字未变 —— "
                        + "归档要快照的正是这一行，它若被后续发布改过，"
                        + "快照下来的就不是当年那一版（§11.17.8）");

        // 🔴 判据 4：当前版恰好一个，且是第 101 版
        assertEquals(lastVersionId, templateVersionMapper.selectCurrentIdByTemplateId(TEMPLATE_ID));
        assertEquals(VERSIONS_PAST_THE_WINDOW, (int) templateVersionMapper.selectMaxVersionNo(TEMPLATE_ID),
                "版本号单调递增、永不回收：回滚也是往上发一版，不是把 version_no 设回去");
    }

    @Test
    @DisplayName("#30 ②：切当前版只翻 is_current 那一列，冻结的四个列一个字都不动")
    void switchCurrentTouchesOnlyThePointer() {
        Long v1 = publish(TEMPLATE_ID, 1, 6101L, true);
        Long v2 = publish(TEMPLATE_ID, 2, 6102L, false);
        String before = fingerprint(v1);

        int touched = templateVersionMapper.switchCurrent(TEMPLATE_ID, v2);

        assertEquals(2, touched,
                "🔴 返回的是【该模板的版本总数】，不是「改动了几行」：那一条 "
                        + "SET is_current = (id = ?) 会把两行都写一遍（一行写成 true、一行写成 false）。"
                        + "调用方判的是 0（= 一个版本行都没有），所以这个数只能往上不能往下");

        QlzgTemplateVersionDO first = templateVersionMapper.selectByIdAcrossTenants(v1);
        assertFalse(first.getIsCurrent());
        assertEquals(before, fingerprint(v1),
                "🔴 is_current 是【指针】不是【内容】，它是本表唯一可以被改的列。"
                        + "file_id / field_mapping_snapshot / section_schema_snapshot / change_note "
                        + "一旦跟着变，「发布即冻结」就只剩一句注释了 —— "
                        + "而库里看不出区别：改过的行与一次写对的行长得一模一样");
        assertTrue(templateVersionMapper.selectByIdAcrossTenants(v2).getIsCurrent());
        assertEquals(v2, templateVersionMapper.selectCurrentIdByTemplateId(TEMPLATE_ID));

        // 🔴 「恰好一个当前版」这件事要按全表数一遍，不能只看这两行：
        //    把 switchCurrent 写成「先全部置 0、再把新的置 1」两条 SQL 的实现，
        //    在这两行上的结果与一条 SQL 逐字相同，差别只在两条之间被打断的那一刻
        long currents = templateVersionMapper.selectListByTemplateId(TEMPLATE_ID).stream()
                .filter(QlzgTemplateVersionDO::getIsCurrent)
                .count();
        assertEquals(1, currents,
                "任何时刻都恰好一个当前版。零个的表现是「成文时取不到模板」，"
                        + "两个的表现是模板详情页抛 TooManyResultsException —— 报错指着 MyBatis 而不是指着数据");
    }

    @Test
    @DisplayName("switchCurrent 对「一个版本行都没有」的模板返回 0 —— 调用方必须判它")
    void switchCurrentReturnsZeroWhenThereIsNoVersionAtAll() {
        assertEquals(0, templateVersionMapper.switchCurrent(TEMPLATE_ID, 9999L),
                "🔴 返回 0 意味着这个模板下没有任何版本行，那是「还没发过版就想切当前版」。"
                        + "调用方不判它的话，qlzg_template.current_version_id 会指向一个不存在的版本，"
                        + "而成文时取模板拿到 null —— 全程 200，直到有人点「成文」");
        assertEquals(0, templateVersionMapper.switchCurrent(null, 9999L));
        assertEquals(0, templateVersionMapper.switchCurrent(TEMPLATE_ID, null));
        assertNull(templateVersionMapper.selectCurrentIdByTemplateId(TEMPLATE_ID),
                "一版都没发过时是 null，不是 0：0 会被当成一个真的版本行编号");
        assertEquals(0, (int) templateVersionMapper.selectMaxVersionNo(TEMPLATE_ID),
                "而这一处刻意返回 0：它是 selectMaxVersionNo(...) + 1 的右操作数，"
                        + "返回 null 会让第一次发布直接 NPE");
        assertTrue(templateVersionMapper.selectListByTemplateId(null).isEmpty());
        assertNull(templateVersionMapper.selectByIdAcrossTenants(null));
    }

    @Test
    @DisplayName("版本清单不串门：另一个模板的版本一行都不许混进来")
    void versionsOfAnotherTemplateNeverLeakIn() {
        publish(TEMPLATE_ID, 1, 7101L, true);
        publish(TEMPLATE_ID, 2, 7102L, true);
        Long otherFirst = publish(OTHER_TEMPLATE_ID, 1, 7201L, true);

        List<QlzgTemplateVersionDO> mine = templateVersionMapper.selectListByTemplateId(TEMPLATE_ID);

        assertEquals(2, mine.size());
        assertTrue(mine.stream().noneMatch(row -> otherFirst.equals(row.getId())),
                "🔴 WHERE template_id = ? 少了的话，版本历史页会把别的模板的版本一起列出来 —— "
                        + "而两个模板的 version_no 都从 1 开始，页面上看起来是「同一个模板发了两次第 1 版」，"
                        + "评估师会以为版本机坏了");
        assertEquals(otherFirst, templateVersionMapper.selectCurrentIdByTemplateId(OTHER_TEMPLATE_ID),
                "switchCurrent 的 WHERE 同样必须带 template_id：少了它会把【全库所有模板】的当前版一起改掉，"
                        + "而那在测试库里通常只有一个模板时是看不出来的");
    }

    @Test
    @DisplayName("平台公共模板的版本行是 tenant_id = 0：本 Mapper 读得到，从 MP 继承的 selectById 读不到")
    void platformVersionRowsAreReadableAcrossTenants() {
        // 🔴 平台预置模板的版本行必须显式写成 tenant_id = 0，
        //    而租户拦截器会按当前上下文填那一列 —— 所以这一段要关掉拦截
        Long platformVersion = TenantUtils.executeIgnore(() -> {
            QlzgTemplateVersionDO row = version(PLATFORM_TEMPLATE_ID, 1, 8101L);
            row.setTenantId(0L);
            row.setIsCurrent(true);
            templateVersionMapper.insert(row);
            return row.getId();
        });

        assertNotNull(templateVersionMapper.selectByIdAcrossTenants(platformVersion),
                "🔴 这一条就是那个坑：机构【看得见】平台公共模板"
                        + "（QlzgTemplateMapper#selectVisibleById 显式关了拦截），"
                        + "却在拿它的版本时得到 null。表现是「模板列表里有『住宅抵押估价技术报告』，"
                        + "一点成文就报模板版本不存在」，而【每一个】新机构的第一份报告都撞它");
        assertEquals(platformVersion,
                templateVersionMapper.selectCurrentIdByTemplateId(PLATFORM_TEMPLATE_ID));
        assertEquals(1, templateVersionMapper.selectListByTemplateId(PLATFORM_TEMPLATE_ID).size());

        // 🔴 反面：从 MP 继承的 selectById 会被补上 AND tenant_id = 131，于是读不到。
        //    这一句不是「顺便测一下 MP」，它钉的是 selectByIdAcrossTenants 存在的理由 ——
        //    把那个方法改回 selectById 的话，上面三条断言会一起变红，
        //    而这一条会变绿：没有它，「改回去」看起来像是修好了一个多余的封装
        assertNull(templateVersionMapper.selectById(platformVersion),
                "租户拦截器生效时读不到 tenant_id = 0 的平台行 —— 这正是本 Mapper "
                        + "每个方法都要包一层 TenantUtils.executeIgnore 的原因");
    }

    // ==================== 夹具 ====================

    /**
     * 发一版：插一行版本 + 把当前版切过去（= {@code QlzgTemplateDesignServiceImpl#doPublish}
     * 在库上留下的那两步）
     *
     * <p>🔴 这里<b>直接调 Mapper</b> 而不走 Service：本类测的就是 Mapper，
     * 而 Service 那一路要闸 B 三道、docx 字节、文件上传与 section_schema 实例化。
     * 发布那一路的纪律由 {@code QlzgTemplateDesignServiceImplTest} 钉，两边不重复。
     *
     * <p>⚠️ {@code switchCurrent} 只在 {@code makeCurrent} 为真时调：
     * 造一个「插了但还没切过去」的中间态，是为了让
     * {@link #switchCurrentTouchesOnlyThePointer()} 能自己切一次并数改动行数
     */
    private Long publish(Long templateId, int versionNo, Long fileId, boolean makeCurrent) {
        QlzgTemplateVersionDO row = version(templateId, versionNo, fileId);
        templateVersionMapper.insert(row);
        assertNotNull(row.getId(), "insert 之后 id 必须回填");
        if (makeCurrent) {
            templateVersionMapper.switchCurrent(templateId, row.getId());
        }
        return row.getId();
    }

    /**
     * 一行<b>每个冻结列都有值</b>的版本
     *
     * <p>🔴 必须逐列填满，理由与 {@code QlzgProvenanceMapperTest} 那条投影守卫一致：
     * {@link #fingerprint} 的比对是「改前 == 改后」，而 {@code null == null} 也算相等。
     * 少填一列，「切当前版时顺手改了那一列」这个缺陷就正好在<b>没填的那一列</b>上不被发现
     */
    private static QlzgTemplateVersionDO version(Long templateId, int versionNo, Long fileId) {
        QlzgTemplateVersionDO row = new QlzgTemplateVersionDO();
        row.setTemplateId(templateId);
        row.setVersionNo(versionNo);
        row.setFileId(fileId);
        row.setFieldMappingSnapshot(Map.of("report_title", "title", "building_area", "attrs.building_area"));
        row.setSectionSchemaSnapshot(Map.of("schema_version", "FIXTURE-1.0",
                "sections", List.of(Map.of("code", "S01", "clause_ref", "GB/T 50291-2015 §6.1"))));
        row.setSectionSchemaVersion("FIXTURE-1.0");
        row.setSampleRenderFileId(fileId + 100000L);
        row.setPlaceholderClosureStatus("PASSED");
        row.setPlaceholderClosureDetail(List.of(Map.of("placeholder", "special_note", "finding", "STRUCTURAL")));
        row.setSealPosition(Map.of("page_ratio_x", "0.72", "page_ratio_y", "0.88"));
        row.setPublishedBy(2048L);
        row.setPublishedAt(LocalDateTime.of(2026, 11, 5, 9, 30, 0));
        row.setIsCurrent(false);
        row.setChangeNote(versionNo == 1 ? null : "第 " + versionNo + " 版：调整免责声明措辞");
        return row;
    }

    /**
     * 一版<b>内容</b>的指纹 —— 刻意<b>不含</b> {@code is_current}
     *
     * <p>🔴 不含它是本方法的全部意义：{@code is_current} 是<b>允许</b>被改的那一列
     * （它是指针不是内容），把它算进指纹的话，
     * 「切当前版只动一列」这条断言会在<b>唯一合法的那一处改动</b>上变红，
     * 而一个恒红的断言会被下一个人连同它守的纪律一起删掉。
     *
     * <p>⚠️ 也刻意<b>不含</b> {@code update_time}：MP 的自动填充会在任何一次 UPDATE 上改它，
     * 而「这一行的内容没变」与「这一行的 update_time 没变」是两件事 ——
     * 一条 SQL 把 {@code is_current} 从 true 写成 false，{@code update_time} 就该动
     */
    private String fingerprint(Long versionId) {
        QlzgTemplateVersionDO row = templateVersionMapper.selectByIdAcrossTenants(versionId);
        assertNotNull(row, "指纹取不到行：versionId=" + versionId);
        return String.join("|",
                String.valueOf(row.getTemplateId()),
                String.valueOf(row.getVersionNo()),
                String.valueOf(row.getFileId()),
                String.valueOf(row.getFieldMappingSnapshot()),
                String.valueOf(row.getSectionSchemaSnapshot()),
                String.valueOf(row.getSectionSchemaVersion()),
                String.valueOf(row.getSampleRenderFileId()),
                String.valueOf(row.getPlaceholderClosureStatus()),
                String.valueOf(row.getPlaceholderClosureDetail()),
                String.valueOf(row.getSealPosition()),
                String.valueOf(row.getPublishedBy()),
                String.valueOf(row.getPublishedAt()),
                String.valueOf(row.getChangeNote()));
    }

}
