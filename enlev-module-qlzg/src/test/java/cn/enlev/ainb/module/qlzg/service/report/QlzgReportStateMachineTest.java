package cn.enlev.ainb.module.qlzg.service.report;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportFinalizeReqVO;
import cn.enlev.ainb.module.qlzg.controller.admin.report.vo.QlzgReportVoidReqVO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportFieldDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportSectionDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportVersionDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportFieldMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportSectionMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportVersionMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgReportStatusEnum;
import cn.enlev.ainb.module.qlzg.enums.QlzgReviewModeEnum;
import cn.enlev.ainb.module.qlzg.service.review.QlzgReviewGateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.GATE_C_REDLINE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.ILLEGAL_REPORT_TRANSITION;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_CHANGE_SUMMARY_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_COMPOSE_COUNTS_UNMEASURED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_COMPOSE_STALE;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_NUMERIC_FIELD_UNTRACED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_PLACEHOLDER_REMAINING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_VALUE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REPORT_WORD_FILE_MISSING;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_OFF_UNTRACED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_FAILED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link QlzgReportServiceImpl} 状态机那三个方法的测试 —— §9.4 主干 + §11.9.2 定稿入口上的两组闸
 *
 * <h3>🔴 这里钉的是<b>闸门的顺序</b>与<b>写了几次</b>，不是「行落库了没有」</h3>
 * 顺序是有产品含义的：出稿期闸 B 的几道按「评估师当场能改」的先后排，
 * 于是<b>一次</b>报错就指向<b>一件</b>他能立刻做的事。
 * 反过来排的话他会先补完 12 个占位符、再被拦一次说「你还没成文」——
 * 而每拦一次，他都要重新读一遍那句报错、重新找一遍那个按钮。
 * 所以每个负面用例都<b>刻意让后面的闸也同时不满足</b>：
 * 只有这样才能证明报出来的是最前面那一道，而不是随便哪一道。
 *
 * <p>⚠️ 所以本类的 {@code @DisplayName} 一律写成<b>「闸 B①」/「闸 C①」这种带组名的序号</b>，
 *    不写「闸①」这种跨组连号：跨组连号的话，给闸 B 加一道（I6-a 就加了一道溯源覆盖率）
 *    会让闸 C 那几条用例的名字<b>静默错位</b> —— 名字写着「闸⑤：还有标红字段没确认」，
 *    而它实际是第六道。错位的名字不会让任何测试变红，
 *    但下一个照着名字找代码的人会找到错的地方。
 *
 * <h3>🔴 两组闸的<b>降级口径相反</b>，而这件事只有 mock 钉得住</h3>
 * 闸 B 的几道<b>三档都拦</b>，闸 C 的几道<b>只有 ENFORCE 拦</b>。
 * 在 H2 上验不出来的恰恰是「<b>没有</b>跑」那一半：
 * ADVISORY 档下 {@code countMarkedUnconfirmed} 压根不该被调用一次
 * （多跑一次查询不只是浪费，它意味着这条判据在降级档下仍然被求值，
 * 而求值了就有可能被拿去拦人）。于是这里的判据是
 * {@code verifyNoInteractions} / {@code verify(..., never())}。
 *
 * <h3>🔴 「没有发生」的事只有 mock 钉得住</h3>
 * 退回修订那一条边的价值全在它<b>不做</b>什么：不再写一行版本快照、
 * 不清 {@code finalized_at}、不清 {@code current_version_id}。
 * H2 上跑的话这三件事都是「查一遍发现列还在」，
 * 而列还在也可能只是因为那条 UPDATE 根本没写这几列 —— 两种情况在库上不可区分
 *
 * <h3>⚠️ {@code BaseMockitoUnitTest} 是 STRICT_STUBS</h3>
 * 每个用例只桩它<b>真的会走到</b>的那几个调用。闸门越靠前，桩越少 ——
 * 这不是偷懒，多一个桩就是一条「这个用例其实走到了那一步」的假证据，
 * 而 STRICT_STUBS 会把它报成红
 *
 * <h3>🔴 Mapper 上的 {@code default} 方法在 mock 上<b>不执行</b></h3>
 * {@code countMarkedUnconfirmed} / {@code countUntracedNumeric} / {@code selectListByReportId} /
 * 三个 {@code markXxx} 全是接口里的 {@code default} 方法，Mockito 不会去调它们的实现：
 * 返回 {@code Long} 的给 {@code null}、返回 {@code int} 的给 {@code 0}。
 * 于是「不桩 {@code markFinalized}」在测试里的表现<b>不是</b>「迁移成功」，
 * 而是「CAS 失败」—— 每一个正面用例都必须显式桩成 1
 *
 * <p>⚠️ 这条对{@code countUntracedNumeric} 有一个<b>好用</b>的一面：
 *    它默认返回 {@code null}，而被测代码把 {@code null} 当 0 处理，
 *    于是闸 B⑥ 在<b>每一个不专门测它的用例里都自动放行</b>，不必逐个补桩。
 *    🔴 但这同时也意味着：如果哪天被测代码把 {@code null} 当成「查不出来 → 保守拦下」，
 *    本类会有十几条用例一起变红 —— 那是<b>对的</b>，因为那是一次口径变更，
 *    不该被静默地补一堆桩掩盖过去
 *
 * <p>🔴 报告行上那三个测量列的 {@code null} 走的是<b>相反</b>的口径，别把两件事混起来：
 *    {@code placeholderRemaining} / {@code placeholderScanHits} / {@code valueMissingCount}
 *    任一为空<b>就是</b>「这一份产物从来没被测过」，闸 B③ 当场拦下
 *    （{@code REPORT_COMPOSE_COUNTS_UNMEASURED}）。所以夹具 {@link #draft()} 必须把三个都写成 0
 *    —— 那不是风格偏好，是「两组闸全开」这个名字的前提
 *
 * <h3>🔴 {@code JsonUtils} 的 ObjectMapper 是 {@code NON_NULL} 且把 {@code LocalDateTime}
 * 序列化成<b>时间戳数字</b></h3>
 * 两件事都影响快照的形状：{@code NON_NULL} 意味着「这一格当年没有值」在快照里表现为
 * <b>键不存在</b>而不是 {@code null}（读侧要按缺键处理）；
 * 而时间戳数字正是 {@code snapshotOf} 里把日期<b>先转成字串</b>的原因 ——
 * 不转的话 30 年后读它的人拿到的是一串毫秒数，还得先知道它是从哪个纪元算的
 *
 * @author 走进新时代
 */
class QlzgReportStateMachineTest extends BaseMockitoUnitTest {

    private static final Long REPORT_ID = 3072L;
    private static final String REPORT_NO = "PG-2026-住宅-000123";
    private static final Long VERSION_ID = 8192L;
    private static final Long WORD_FILE_ID = 16384L;
    private static final Long EXCEL_FILE_ID = 16385L;
    /**
     * 形状 2 的快照里「版式」那一半的锚点 —— 见 {@code QlzgReportServiceImpl#snapshotOf}
     *
     * <p>🔴 它<b>不是</b>模板编号：模板早就发布了新版本，而渲染永远看冻结的那一版
     * （§11.17.5）。三年后拿着这份快照要复现当年那份 Word，靠的就是这一列
     */
    private static final Long TEMPLATE_VERSION_ID = 700L;
    /** 那一节。🔴 与下面两个字段夹具的 {@code sectionId} 是同一节 —— 见 {@link #section()} */
    private static final Long SECTION_ID = 512L;
    /** 那一节的父节。🔴 夹具刻意做成子节，理由见 {@link #section()} */
    private static final Long PARENT_SECTION_ID = 500L;
    /** 闸 C 那一次运行写下的 {@code qlzg_review.id}，由下面的 mock 返回 */
    private static final Long REVIEW_ID = 5120L;

    @Mock
    private QlzgReportMapper reportMapper;
    @Mock
    private QlzgReportFieldMapper reportFieldMapper;
    /**
     * 🔴 I6-b 起定稿也要读它：形状 2 的快照把章节一起冻了（§11.11.3 的
     * 「段落文字变了也标红」要靠章节行才答得出「标题／准则条款号／内容来源变了」）。
     *
     * <p>⚠️ 不声明这个 {@code @Mock} 的后果是 {@code @InjectMocks} 把那一列留成
     * {@code null}，于是<b>每一个</b>走到 {@code writeVersionSnapshot} 的正面用例
     * 都在那里 NPE —— 而 {@code aLostFinalizeRaceIsReported} 那种「期待一个
     * ServiceException」的用例报的是「抛出了错的类型」，看着像被测代码的逻辑坏了
     */
    @Mock
    private QlzgReportSectionMapper reportSectionMapper;
    @Mock
    private QlzgReportVersionMapper reportVersionMapper;
    /**
     * 🔴 闸 C 整层都被 mock 掉，本类只钉<b>本类自己的那三件事</b>：
     * ① 红标那半道闸<b>该不该跑</b>（三档里只有 ENFORCE 跑）；
     * ② 闸 C 抛出来的东西<b>原样冒泡</b>、且不写版本行；
     * ③ {@code gate_c_bypassed_run_id} <b>每一次</b>定稿都写。
     * 落库形状、豁免结转、REQUIRES_NEW 的边界都在
     * {@code QlzgReviewGateServiceImplTest} 里，两边不要重复。
     *
     * <p>🔴 而 {@code blocksOnViolation} 是<b>返回 boolean 的方法</b>：
     * 不桩的话 Mockito 给 {@code false}，于是红标那半道闸在<b>每一个</b>用例里
     * 都静默不跑 —— 测试全绿，而它证明的是「这道闸已经没有了」。
     * 所以正面夹具里那一句 {@code thenReturn(true)} 不是例行公事
     */
    @Mock
    private QlzgReviewGateService qlzgReviewGateService;

    @InjectMocks
    private QlzgReportServiceImpl service;

    /**
     * 🔴 I6-f 起闸 C 那一列注入的是 {@code ObjectProvider<QlzgReviewGateService>} 而不是
     * 服务本身 —— 判据是「机器复核这个模块装没装」（§2.6.3 第 2 条：问 Bean 存在性，
     * 不问配置字符串）。{@code @InjectMocks} 塞不进 provider，所以这里显式接一次
     *
     * <p>⚠️ 少了这一步的症状<b>不是</b>「某个用例失败」，而是 13 个用例一起报
     * {@code NullPointerException: Cannot invoke "ObjectProvider.getIfAvailable()"} ——
     * 看着像被测代码坏了，实际是夹具少接了一根线
     */
    @BeforeEach
    void wireTheModuleGate() {
        ReflectionTestUtils.setField(service, "reviewGateServiceProvider",
                providerOf(qlzgReviewGateService));
    }

    /**
     * 一个「模块装着」的 {@code ObjectProvider}
     *
     * <p>🔴 {@code lenient}：本类绝大多数用例走的是「闸 C 跑起来」那条路，
     * 而 STRICT_STUBS 会把用不上的桩直接报成失败
     */
    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        lenient().when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    // ==================== 定稿：正面 ====================

    @Test
    @DisplayName("定稿：写一行版本快照 → CAS 翻状态 → 回填 current_version_id，返回的是版本行编号")
    void finalizeWritesTheSnapshotThenFlipsTheStatus() {
        given(draft());
        givenGatesOpenAndSnapshotOf();
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        Long versionId = service.finalizeReport(finalizeReq(null));

        assertEquals(VERSION_ID, versionId,
                "返回的应当是【新写的那一行版本】的编号，不是报告编号 —— "
                        + "前端拿它去查「这一版与上一版差在哪」");

        QlzgReportVersionDO row = capturedVersionRow();
        assertEquals(REPORT_ID, row.getReportId());
        assertEquals(1, row.getVersionNo());
        assertEquals(WORD_FILE_ID, row.getWordFileId(),
                "三个文件编号都要快照下来：定稿之后重新成文会换掉 qlzg_report.word_file_id，"
                        + "而 FileApi 没有删除，于是「当年交出去的是哪一份文件」只有这一行答得出来");
        assertEquals(EXCEL_FILE_ID, row.getExcelFileId());
        assertNull(row.getChangeSummary(), "第 1 版不要求变更说明，也不该编一个「初始版本」塞进去");
        assertTrue(row.getSnapshotJson().startsWith("{\"shape\":2,"),
                "🔴 I6-b 起快照是【形状 2】的对象，不再是形状 1 的裸数组 —— "
                        + "读侧（QlzgReportSnapshot）两种都认，而写侧只该产一种。"
                        + "实际：" + row.getSnapshotJson());
        assertTrue(row.getSnapshotJson().contains("\"templateVersionId\":" + TEMPLATE_VERSION_ID),
                "🔴 版式那一半的锚点必须冻进去：三年后拿着这份快照要复现当年那份 Word，"
                        + "而模板早就发布了新版本（§11.17.5 渲染永远看冻结的那一版）。"
                        + "实际：" + row.getSnapshotJson());

        // 🔴 顺序：先 CAS 再回填指针。反过来写的话，CAS 失败会留下一行
        //    指着【没有定稿成功】的那个版本的 current_version_id
        InOrder ordered = inOrder(reportMapper);
        ordered.verify(reportMapper).markFinalized(eq(REPORT_ID), any(LocalDateTime.class));
        ordered.verify(reportMapper).updateCurrentVersionId(REPORT_ID, VERSION_ID);

        // 🔴 ENFORCE 档下这一列【照样写】，写的是 null。
        //    只在绕过时才写的话，一份「创建时 ADVISORY、后来改成 ENFORCE」的报告
        //    会留着上一次那个 run id，于是 gate_c_bypassed = 0 而 run id 非空 ——
        //    一行自相矛盾的档案，而两列【都不会报错】
        verify(reportMapper).updateGateCBypassedRunId(REPORT_ID, null);

        // 🔴 闸 C 排在 CAS 之前：反过来写的话「拦」会变成「先放行、再记录」，
        //    而记录那一步抛出来的异常会回滚掉一次【已经成功】的状态迁移
        InOrder gateThenFlip = inOrder(qlzgReviewGateService, reportMapper);
        gateThenFlip.verify(qlzgReviewGateService).runGateC(any(QlzgReportDO.class));
        gateThenFlip.verify(reportMapper).markFinalized(eq(REPORT_ID), any(LocalDateTime.class));
    }

    @Test
    @DisplayName("快照：数值存 toPlainString、日期与时刻存 ISO 字串 —— 科学计数法、数组、时间戳数字都不许出现")
    void snapshotStoresPlainNumbersAndIsoDates() {
        given(draft());
        givenGatesOpenAndSnapshotOf(amountField(), dateField());
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        service.finalizeReport(finalizeReq(null));

        String json = capturedVersionRow().getSnapshotJson();
        assertTrue(json.contains("\"valueNum\":\"1000\""),
                "🔴 new BigDecimal(\"1E+3\").toString() 给的是 \"1E+3\"，"
                        + "toPlainString() 给的才是 \"1000\"。一份归档快照里出现科学计数法，"
                        + "30 年后读它的人要先猜这是不是同一个数。实际：" + json);
        assertFalse(json.contains("1E+3"), "同上，实际：" + json);
        assertTrue(json.contains("\"valueDate\":\"2026-10-01\""),
                "🔴 日期必须是【带引号的 ISO 字串】。本仓栽过一次「LocalDate 被序列化成 "
                        + "[2026,10,1] 数组」，修的是 Web 层那条链 —— "
                        + "一份要撑 30 年的快照不该依赖那次修复还在。实际：" + json);
        assertFalse(json.contains("[2026,10,1]"), "同上，实际：" + json);
        assertTrue(json.contains("\"confirmedAt\":\"2026-11-03T09:00\""),
                "🔴 这一条比上面两条更要紧：JsonUtils 给 LocalDateTime 挂的是"
                        + "【时间戳数字】序列化器，不先 toString 的话快照里就是一串毫秒数。"
                        + "实际：" + json);
        assertTrue(json.contains("\"fieldKind\":\"AMOUNT\""),
                "field_kind 必须在快照里：它是闸 A 的判据（AI 不得写进数值类字段），"
                        + "而四个值状态合并成「一个值」之后这一格当年是文本还是数值就答不出来了");
        assertTrue(json.contains("total_value") && json.contains("base_date"),
                "两格都要在快照里，实际：" + json);
    }

    @Test
    @DisplayName("快照：同一份报告跑两遍产出【逐字相同】的字串 —— 键序随机的话「快照是不是被谁改过」永远查不出来")
    void snapshotIsByteIdenticalAcrossTwoRuns() {
        String first = snapshotFromAnIndependentRun();
        String second = snapshotFromAnIndependentRun();

        assertNotNull(first);
        assertEquals(first, second,
                "🔴 用 LinkedHashMap 而不是 HashMap 的全部理由就在这一句断言里。"
                        + "定稿只发生一次，所以「逐字相同」不是本方法的要求 —— "
                        + "但它是排查「这份快照是不是被人改过」时唯一能用的判据，"
                        + "键序随机的话逐字比对永远失败，也就永远得不出结论");
    }

    @Test
    @DisplayName("快照：章节也一起冻（§11.11.3 的「段落变了也标红」要靠它），而恒空的那两列不冻")
    void snapshotFreezesTheSectionsToo() {
        given(draft());
        givenGatesOpenAndSnapshotOf(amountField());
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        service.finalizeReport(finalizeReq(null));

        String json = capturedVersionRow().getSnapshotJson();
        assertTrue(json.contains("\"sections\":[{"),
                "🔴 形状 2 的快照必须带 sections 那一份。缺了它，红标就只能报「值变了」，"
                        + "而报不出「这一节的标题／准则条款号／内容来源变了」—— "
                        + "而条款号是 G-04（准则有效性校验）的输入，是一条法律事实。实际：" + json);
        assertTrue(json.contains("\"clauseRef\":\"《资产评估执业准则——资产评估报告》第二十条\""),
                "clauseRef 必须在快照里：它是 G-04 的判据，"
                        + "而准则会换版 —— 三年后要答的是「当年引的是哪一条」。实际：" + json);
        assertTrue(json.contains("\"contentMode\":\"STATIC\"") && json.contains("\"sectionCode\":\"S06-1\""),
                "内容来源与节号都要冻：前者变了（STATIC → MIXED）意味着这一节的散文被人改过，"
                        + "后者是红标定位到 Word 里哪一节用的。实际：" + json);
        assertTrue(json.contains("\"parentId\":" + PARENT_SECTION_ID),
                "🔴 parentId 要冻，而红标【不】比它（父节变了必然带着 level / sort 一起变，"
                        + "那两个红标已经在比）。冻它的理由是复现：章节树要靠它才拼得回来，"
                        + "level + sort 分不清「不同父节下 sort 相同」的两节。实际：" + json);

        // 🔴 这两条是【反向】断言，而它们是这一段里最要紧的两句：
        //    两列在 MVP 里恒为 NULL（没有写入方），冻进去的话三年后读快照的人
        //    会把 null 读成「这一节当年没渲染过」—— 那是一句能被误读的假话。
        //    夹具刻意给了非空值（见 section()），所以这两句断言真的在咬 sectionItems
        assertFalse(json.contains("renderStatus"),
                "🔴 renderStatus 不该进快照：它在 MVP 里没有写入方、恒为 NULL，"
                        + "冻一列恒空的列不会多给信息，只会多一个能被误读成「当年没渲染过」的位置。"
                        + "实际：" + json);
        assertFalse(json.contains("wordBookmark"),
                "同上，wordBookmark 也不该进快照（欠账记在 I9 的 M2 局部改写名下）。实际：" + json);
    }

    // ========== 定稿：两组闸（闸 B 出稿期，三档都拦 / 闸 C 复核，只有 ENFORCE 拦）==========
    // 🔴 分隔行刻意【不写条数】：I6-a 给闸 B 加了第五道（溯源覆盖率），
    //    而写在这里的那个数字不会让任何测试变红 —— 它只会安静地过期

    @Test
    @DisplayName("闸 B①：还没成过文 —— 即使同时陈旧、同时有残留，报的也必须是这一道（最当场能改的那一道）")
    void gateOneIsTheMissingWordFile() {
        QlzgReportDO report = draft();
        report.setWordFileId(null);
        report.setComposeStale(true);
        report.setPlaceholderRemaining(3);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_WORD_FILE_MISSING.getCode(), ex.getCode(),
                "这几道闸的顺序是有产品含义的：一次报错指向一件他当场能做的事。"
                        + "先报「还有 3 个占位符」的话，他补完再点一次，才知道自己压根没成过文");
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 B②：成文之后又改过值 —— 这份 Word 已经不是库里的值了，而 I5 的 R07 抓不到它")
    void gateTwoIsTheStaleCompose() {
        QlzgReportDO report = draft();
        report.setComposeStale(true);
        report.setPlaceholderRemaining(3);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_COMPOSE_STALE.getCode(), ex.getCode(),
                "🔴 这一道是几道里唯一能抓住「交付物与事实源不一致」的："
                        + "评估师成文 → 看到某个数不对 → 回左栏改了那一格 → 直接定稿。"
                        + "此时 word_file_id 指的是【改之前】渲染的那份，"
                        + "placeholder_remaining 也是那一次扫出来的 0，几道闸会全绿。"
                        + "R07 比的是同一份 docx 里的两处，两处都来自那次陈旧的渲染，自洽得很");
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    /**
     * 🔴 闸 B③是脚本 31 之后才存在的一道，它治的是一个<b>在库里看不出来的</b>状态
     *
     * <p>{@code placeholder_scan_hits} 与 {@code value_missing_count} 是脚本 21 / 23
     * <b>后加</b>的列，加列那一刻都写着 {@code NOT NULL DEFAULT 0} ——
     * 于是当时库里已有的每一行都拿到一个<b>看起来像测量结果</b>的 0，
     * 而那些报告的 docx 从来没被 scanner 扫过、也从来没被渲染模型数过缺值。
     * 定稿闸此前写的是 {@code == null ? 0}（其实连 {@code null} 都到不了，列是 NOT NULL），
     * R10 的事实装载写的是 {@code zeroIfNull(...)}，两处都把这批行判成「干净」。
     * 更别扭的是前端：{@code valueMissingText} / {@code placeholderRemainingText}
     * 对 {@code null} 一律显示「—」，那个诚实的分支<b>不可达</b>。
     *
     * <p>🔴 出路只有<b>重新成文一次</b>：{@code QlzgReportMapper#updateComposeCounts}
     * 无条件把三列一起写回去，所以成文之后 {@code NULL} 必然消失。
     * 刻意<b>不</b>在闸里替它补测（把 docx 读回来重扫）—— 那要凿开架构守卫 A2
     * （全仓只有 {@code SealImageController} 与 {@code FileUsageReconcileJob} 命中
     * {@code FileClient.getContent}），而且修不了根本：下一个后加的测量列会重演同一出
     */
    @Test
    @DisplayName("闸 B③：三个测量列有一个是空的 —— 这份产物压根没被测过，「干净」与「不知道」不是一回事")
    void gateThreeIsTheUnmeasuredComposeCounts() {
        // ① 残留占位符那一列：三列里唯一自建表起就在的，成文那次 UPDATE 一直无条件写它。
        //    它为空只可能是成文于 I5-b 之前（那批行必然也被后两列的空值拦下），
        //    但闸的判据是「任一为空即拦」，所以这一列同样要测
        QlzgReportDO noRemaining = draft();
        noRemaining.setPlaceholderRemaining(null);
        given(noRemaining);
        assertEquals(REPORT_COMPOSE_COUNTS_UNMEASURED.getCode(),
                assertThrows(ServiceException.class, () -> service.finalizeReport(finalizeReq(null)))
                        .getCode(),
                "placeholder_remaining 为空也必须拦：它为空意味着连「纸上还剩几个花括号」"
                        + "这个问题都没有答案，而放行等于替它编一个 0");

        // ② 扫描命中那一列：脚本 21 后加的，存量行拿到的是假 0
        QlzgReportDO noScanHits = draft();
        noScanHits.setPlaceholderScanHits(null);
        given(noScanHits);
        assertEquals(REPORT_COMPOSE_COUNTS_UNMEASURED.getCode(),
                assertThrows(ServiceException.class, () -> service.finalizeReport(finalizeReq(null)))
                        .getCode(),
                "placeholder_scan_hits 是「poi-tl 认不出名字语法」那个探测器的计数，"
                        + "它为空就意味着 {{building-area}} 这类占位符有没有印在纸上【没人知道】");

        // ③ 缺值那一列：脚本 23 后加的，存量行拿到的同样是假 0
        QlzgReportDO noValueMissing = draft();
        noValueMissing.setValueMissingCount(null);
        given(noValueMissing);
        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));
        assertEquals(REPORT_COMPOSE_COUNTS_UNMEASURED.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("重新成文"),
                "🔴 报错必须说出【唯一的出路】。这一道与前面几道不同：他改模板、填值、"
                        + "挂依据都不管用，因为问题不在纸上、在这一份产物没有测量记录。"
                        + "不给出路的报错会被读成「平台坏了」。实际：" + ex.getMessage());
        assertFalse(ex.getMessage().contains("{{"),
                "措辞里不能出现花括号：让他去搜一份可能压根没有花括号的报告，"
                        + "他搜不到就会认为平台在胡说。实际：" + ex.getMessage());
        // 🔴 闸 C 与版本快照一次都没被问过，且没有落定稿：
        //    一份连「有没有被测过」都不知道的产物，不该为它跑一遍全部生效规则
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 B③排在缺值闸之前：一份没被测过的产物上，「缺几格」这个问题本身还没有答案")
    void gateThreeComesBeforeTheMissingValueGate() {
        QlzgReportDO report = draft();
        report.setPlaceholderScanHits(null);
        // 🔴 故意同时给一个非 0 的缺值数：这一条用例钉的<b>就是</b>顺序。
        //    先报缺值的话，他会去填那 5 格、再成文、再被同一道闸拦一次 ——
        //    而每一次报错看起来都像是「我明明改完了」
        report.setValueMissingCount(5);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_COMPOSE_COUNTS_UNMEASURED.getCode(), ex.getCode(),
                "必须报「没被测过」而不是「缺 5 格」：那个 5 是脚本 23 之前留下的假值，"
                        + "它与这一份 docx 上没有对应关系");
        assertFalse(ex.getMessage().contains("5"),
                "更不能把那个假值印进报错里 —— 印出来它就变成了一个他要去找的目标。实际："
                        + ex.getMessage());
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 B③在 OFF 档下【照样拦】—— 它拦的是「不知道」，而内控降档降不掉法律对档案的要求")
    void gateThreeBlocksEvenWhenReviewIsOff() {
        QlzgReportDO report = draft();
        report.setReviewModeEffective(QlzgReviewModeEnum.OFF.getMode());
        report.setReviewWaiverId(618L);
        report.setValueMissingCount(null);
        given(report);

        assertEquals(REPORT_COMPOSE_COUNTS_UNMEASURED.getCode(),
                assertThrows(ServiceException.class, () -> service.finalizeReport(finalizeReq(null)))
                        .getCode(),
                "闸 B 与复核档位【无关】：机构可以把自我复核降到 OFF，"
                        + "但没有哪一种配置应该允许交付一份连「纸上干不干净」都答不上来的法定报告");
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 B④：渲染产物上还残留占位符 —— 客户拿到的 Word 上印着 {{building_area}}")
    void gateFourIsTheResidualPlaceholder() {
        QlzgReportDO report = draft();
        report.setPlaceholderRemaining(3);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_PLACEHOLDER_REMAINING.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("3"),
                "报错里要带上【几个】，否则评估师只能把整份报告翻一遍。实际：" + ex.getMessage());
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
    }

    @Test
    @DisplayName("闸 B⑤：产物上有取不到值的格子 —— 纸上印着「【缺值】total_price」，而它不带花括号")
    void gateFiveIsTheMissingValue() {
        QlzgReportDO report = draft();
        // 🔴 两个占位符计数都保持 0：这一道的全部意义就在于
        //    「闸 B 那两个探测器认的是花括号，而【缺值】刻意不带花括号」。
        //    把 placeholderRemaining 也设成非 0 的话，这条用例测的就是闸 B④，
        //    而那个静默绿灯（脚本 23 之前一份印满【缺值】的报告能定稿）会照旧存在
        report.setValueMissingCount(3);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_VALUE_MISSING.getCode(), ex.getCode(),
                "占位符全为 0 也必须拦住：R10 的 expr 只读那两个花括号计数，"
                        + "所以规则引擎在这一维上恒判通过，唯一能拦的是这道闸");
        assertTrue(ex.getMessage().contains("3"),
                "报错里要带上【几格】，否则评估师只能把四十页翻一遍。实际：" + ex.getMessage());
        assertFalse(ex.getMessage().contains("{{"),
                "🔴 措辞里【不能】出现花括号：这一维的修法是去填值，"
                        + "而「搜『{{』」是闸④的修法。让他去搜一份纸上没有花括号的报告，"
                        + "他搜不到就会认为平台在胡说，进而要求关掉这道闸");
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    /**
     * 🔴 I6-a 加的第六道闸（§11.8.3：报告上每一个<b>数值</b>字段至少一条溯源行）
     *
     * <p>夹具里那三个测量列都是 0，所以走到这一道时「纸上没有半成品」已经成立 ——
     * 剩下的问题正是本闸要答的那一个：<b>纸上印着一个数，而没有人能说出它从哪来</b>。
     * 🔴 那三个 0 在脚本 31 之后是<b>必须</b>的，不是风格：任一为空会先被闸 B③拦下，
     * 本条用例就再也走不到自己要看的那一行代码（见 {@code gateThreeIsTheUnmeasuredComposeCounts}）
     *
     * <p>⚠️ 这一道<b>不</b>桩就是 {@code null}（{@code default} 方法在 mock 上不执行），
     *    而被测代码把 {@code countUntracedNumeric} 的 {@code null} 当 0 处理，
     *    于是它在其余每一个用例里都自动放行。
     *    🔴 所以本类里那十几条正面用例<b>就是</b>「{@code null} → 0」这个口径的测试，
     *    不需要另写一条；而哪天有人把 {@code null} 改判成「查不出来 → 保守拦下」，
     *    它们会<b>一起</b>变红，那正是一次该被看见的口径变更。
     *    ⚠️ 别把这个口径推广到报告行上那三个测量列 —— 那三列的 {@code null}
     *    已经是「没测过」并且<b>拦下</b>（类注释里那一段）
     */
    @Test
    @DisplayName("闸 B⑥：纸上每个数字都要答得出出处 —— 有值而无据的那几格，报错里点名到 field_key")
    void gateBSixIsTheUntracedNumericField() {
        given(draft());
        when(reportFieldMapper.countUntracedNumeric(REPORT_ID)).thenReturn(2L);
        when(reportFieldMapper.selectUntracedNumericList(REPORT_ID))
                .thenReturn(List.of(untracedField("total_price"), untracedField("unit_price")));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_NUMERIC_FIELD_UNTRACED.getCode(), ex.getCode(),
                "§11.8.3 要求报告上每一个数值字段至少一条溯源行，而验收 D8 的判据①"
                        + "「10 个数字逐个点开都弹出溯源层」正是这一条的界面版本。"
                        + "🔴 规则引擎里【没有】哪一条能替代它：R31 只判案例、R36 只判参数，"
                        + "而「这一格总价是谁算出来的」压根不在任何一条 expr 的视野里");
        assertTrue(ex.getMessage().contains("total_price"),
                "🔴 报错里要【点名到字段键】，不是只给一个条数：一份报告四十多格，"
                        + "只说「还有 2 格没有溯源」等于让他把整份翻一遍。"
                        + "用 field_key 而不是 field_name，因为键在模板映射面板里搜得到，"
                        + "而名字是机构自己起的、两格重名就分不清是哪一格。实际：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("2"),
                "条数也要给：它答的是「还剩多少活儿」。实际：" + ex.getMessage());
        assertFalse(ex.getMessage().contains("{{"),
                "🔴 措辞里【不能】出现花括号，理由与闸 B⑤那一条逐字相同："
                        + "这一维的修法是去挂依据，而「搜『{{』」是闸 B④的修法");
        // 🔴 闸 C 整层【一次都没被问过】：与闸 B①~⑤ 同一条理由 ——
        //    一次没跑成的规则运行不该留下一行档案（它压根没发生），
        //    而让一份连依据都不全的报告先跑一遍全部生效规则，白白多一行复核档案
        verifyNoInteractions(qlzgReviewGateService, reportVersionMapper);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 B⑥的措辞：格数超过上限时只点名前几个 + 「等共 N 格」，不把四十个键塞进一句报错")
    void untracedKeysAreCappedNotDumped() {
        given(draft());
        when(reportFieldMapper.countUntracedNumeric(REPORT_ID)).thenReturn(7L);
        when(reportFieldMapper.selectUntracedNumericList(REPORT_ID)).thenReturn(List.of(
                untracedField("k1"), untracedField("k2"), untracedField("k3"),
                untracedField("k4"), untracedField("k5"), untracedField("k6"),
                untracedField("k7")));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertTrue(ex.getMessage().contains("k5") && !ex.getMessage().contains("k6"),
                "🔴 上限是【点名几个】的上限，不是【数几格】的上限 —— "
                        + "列全的话那句话会长到在界面上折成三行，"
                        + "而报错弹框里读不完的东西等于没写。实际：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("等共 7 格"),
                "被省略的那部分必须【说出自己被省略了】，否则他会以为只有 5 格："
                        + "改完 5 格再点一次，又被拦一次，而每一次看起来都像是「我明明改完了」。"
                        + "实际：" + ex.getMessage());
    }

    @Test
    @DisplayName("闸 B④在 OFF 档下【照样拦】—— 出稿期的闸是产品自己的，不跟着内控配置一起松掉")
    void gateFourBlocksEvenWhenReviewIsOff() {
        QlzgReportDO report = draft();
        report.setReviewModeEffective(QlzgReviewModeEnum.OFF.getMode());
        report.setReviewWaiverId(618L);
        report.setPlaceholderRemaining(3);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_PLACEHOLDER_REMAINING.getCode(), ex.getCode(),
                "机构可以把复核降到 OFF，但没有哪一种配置应该允许交付一份"
                        + "印着 {{building_area}} 的法定报告。"
                        + "🔴 这一条与「降级」这个卖点直接冲突，所以它必须被钉住："
                        + "松掉它的话，客户拿到的纸上印着一串花括号，而系统说定稿成功");
        // 🔴 闸 C 整层【一次都没被问过】：闸 B 排在它前面，
        //    而一次没跑成的规则运行不该留下一行档案（它压根没发生）
        verifyNoInteractions(qlzgReviewGateService, reportFieldMapper, reportVersionMapper);
    }

    /**
     * 🔴 与上一条同一种「与降级卖点直接冲突、所以必须被钉住」的闸
     *
     * <p>被测代码里这一道<b>压根不读</b> {@code reviewModeEffective}，
     * 所以从今天的实现看这条用例是恒绿的。它防的是<b>以后</b>：
     * 「机构都降到 OFF 了，凭什么还拦他」是一个真实会来的需求，
     * 而满足它最省事的写法就是把这几道闸一起塞进 {@code if (gateCBlocks)} 里 ——
     * 那一刻本条会变红，而红在这里比红在客户手上便宜得多。
     *
     * <p>⚠️ 判据不是「OFF 档也能定稿」，而是<b>「一份印着无据数字的法定报告不能出具」</b>：
     *    《资产评估法》第 29 条要求档案能自证，而内控降级降的是<b>机构的自我复核</b>，
     *    它没有、也不能降掉法律对报告本身的要求
     */
    @Test
    @DisplayName("闸 B⑥在 OFF 档下【照样拦】—— 内控降级降的是自我复核，降不掉法律对报告本身的要求")
    void gateBSixBlocksEvenWhenReviewIsOff() {
        QlzgReportDO report = draft();
        report.setReviewModeEffective(QlzgReviewModeEnum.OFF.getMode());
        report.setReviewWaiverId(618L);
        given(report);
        when(reportFieldMapper.countUntracedNumeric(REPORT_ID)).thenReturn(1L);
        when(reportFieldMapper.selectUntracedNumericList(REPORT_ID))
                .thenReturn(List.of(untracedField("total_price")));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REPORT_NUMERIC_FIELD_UNTRACED.getCode(), ex.getCode());
        verifyNoInteractions(qlzgReviewGateService, reportVersionMapper);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 C①：还有标红字段没逐条确认 —— 不提供批量采纳，且它排在跑规则之前")
    void gateCOneIsTheOpenRedMark() {
        given(draft());
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(true);
        when(reportFieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(2L);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(GATE_C_REDLINE.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("2"),
                "同上，要带上条数。实际：" + ex.getMessage());
        // 🔴 这一句是这条用例的第二个重点：红标没确认时【不去跑规则】。
        //    R16 的判据是「标红字段有没有被逐条确认过」，它是规则引擎的【前置】而不是其中一条 ——
        //    先跑一次全部生效规则再报「你还有 2 个红标没看」，
        //    白等的那几秒里评估师会以为系统在算，而它算出来的东西一条也用不上
        verify(qlzgReviewGateService, never()).runGateC(any());
        verifyNoInteractions(reportVersionMapper);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("闸 C①的反面：countMarkedUnconfirmed 给出 null 时按 0 处理 —— default 方法在 mock 上就是 null")
    void aNullRedMarkCountIsTreatedAsZero() {
        given(draft());
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(true);
        when(qlzgReviewGateService.runGateC(any(QlzgReportDO.class))).thenReturn(REVIEW_ID);
        when(reportFieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(null);
        givenSnapshotOf();
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        assertEquals(VERSION_ID, service.finalizeReport(finalizeReq(null)),
                "🔴 null 不是「有红标」也不是「查不出来」，它是「一条都没有」。"
                        + "把 null 当成 > 0 处理的话，一份干干净净的报告会永远定不了稿，"
                        + "而报错说「还有 null 个标红字段没确认」");
    }

    // ==================== 定稿：闸 C 的三档 ====================

    @Test
    @DisplayName("ADVISORY 档下红标那半道闸【压根不被求值】，但照样跑一次规则、照样落一行档案")
    void aDowngradedModeSkipsTheRedlineQueryButStillRuns() {
        QlzgReportDO report = draft();
        report.setReviewModeEffective(QlzgReviewModeEnum.ADVISORY.getMode());
        given(report);
        givenGateCBypassedAndSnapshotOf();
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        assertEquals(VERSION_ID, service.finalizeReport(finalizeReq(null)));

        // 🔴 「没拦」与「没跑」是两件事。§11.9.2.5 那张表对 ADVISORY 写的是
        //    「闸 C 拦截 ❌ 不拦」，而不是「闸 C ❌ 不跑」——
        //    黄条要常驻（§11.9.2.6 第 2 条），工作台要列得出命中的规则，
        //    而两者的数据源都是这一次运行
        verify(qlzgReviewGateService).runGateC(any(QlzgReportDO.class));
        // 🔴 而「降级」必须降到【判据都不被求值】这一层：
        //    多跑一次查询不只是浪费，它意味着这条判据在降级档下仍然被算出来，
        //    而算出来了就有可能被下一个改这段代码的人拿去拦人
        verify(reportFieldMapper, never()).countMarkedUnconfirmed(anyLong());
        // 🔴 绕过闸 C 的那一次要把 run id 写进 gate_c_bypassed_run_id：
        //    「这一份是被哪一次复核放过去的」只有这一格答得出来，
        //    而 gate_c_bypassed 那一列只说「绕过了」，不说凭哪一次
        verify(reportMapper).updateGateCBypassedRunId(REPORT_ID, REVIEW_ID);
    }

    @Test
    @DisplayName("OFF 档而没有降级留痕：闸 C 抛出来的 REVIEW_OFF_UNTRACED 原样冒泡，且不写版本行")
    void reviewOffWithoutATraceBlocksFinalize() {
        given(draft());
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(false);
        when(qlzgReviewGateService.runGateC(any(QlzgReportDO.class)))
                .thenThrow(new ServiceException(REVIEW_OFF_UNTRACED));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REVIEW_OFF_UNTRACED.getCode(), ex.getCode(),
                "《资产评估法》第二十六条要求责任落到人。"
                        + "创建那一刻只 WARN 不抛，是因为留痕的写路径随 I5 才落地 —— "
                        + "而到了定稿，出口必须存在。"
                        + "🔴 这道校验现在住在闸 C 里而不是这里：它要【先于】那行 SKIPPED 档案，"
                        + "而没有授权的那一次不该留下一行与有授权的长得一样的记录");
        // 🔴 闸 C 抛出来之后，定稿的其余步骤一步都不许走：
        //    版本行会随事务回滚，而 markFinalized 一旦跑了，状态就已经翻过去了
        // 🔴 reportFieldMapper 上【有一次】交互，而它是闸 C 之前的那次：
        //    溯源覆盖率那道闸（闸 B⑥）要数一遍「有值而无据」的数值格，数出 0 才走得到闸 C。
        //    所以这里【不能】写 verifyNoInteractions(reportFieldMapper) ——
        //    那一句在 I6-a 之前是对的，之后会变成一条恒红的断言，
        //    而「闸 C 之后什么都没做」这个真正的判据要用 verifyNoMoreInteractions 表达：
        //    先把那一次合法交互点名验掉，剩下的必须一次都没有
        verify(reportFieldMapper).countUntracedNumeric(REPORT_ID);
        verifyNoMoreInteractions(reportFieldMapper);
        verifyNoInteractions(reportVersionMapper);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
        verify(reportMapper, never()).updateGateCBypassedRunId(anyLong(), any());
    }

    @Test
    @DisplayName("规则跑炸了（REVIEW_RUN_FAILED）也原样冒泡 —— 定稿不许把它翻译成一句「系统异常」")
    void aFailedReviewRunPropagates() {
        given(draft());
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(true);
        when(reportFieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(0L);
        when(qlzgReviewGateService.runGateC(any(QlzgReportDO.class)))
                .thenThrow(new ServiceException(REVIEW_RUN_FAILED));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(REVIEW_RUN_FAILED.getCode(), ex.getCode(),
                "🔴 这一道排在「未豁免 BLOCK」之前：一次 FAILED 的运行可以只有 0 条 BLOCK"
                        + "（第 1 条就抛异常，剩下 27 条从没跑过），"
                        + "于是「复核炸了」会被读成「复核通过」，HTTP 200、无异常");
        verifyNoInteractions(reportVersionMapper);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    // ==================== 定稿：变更说明 ====================

    @Test
    @DisplayName("第 2 版起变更说明必填 —— 30 年后「这份报告为什么出了两版」的答案是这一句话，不是两份 docx 的字节 diff")
    void changeSummaryIsRequiredFromTheSecondVersionOnward() {
        QlzgReportDO report = draft();
        report.setVersionNo(2);
        given(report);
        // 🔴 只桩到「两组闸全开」为止：这一格是在闸之后判的，
        //    多桩一个 selectListByReportId 就会被 STRICT_STUBS 报成「这个用例走到了快照那一步」
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(true);
        when(reportFieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(0L);

        ServiceException blank = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq("   ")));
        assertEquals(REPORT_CHANGE_SUMMARY_REQUIRED.getCode(), blank.getCode());
        assertTrue(blank.getMessage().contains("2"),
                "报错里要带上是第几版，否则评估师不知道这一格为什么突然必填了。"
                        + "实际：" + blank.getMessage());

        ServiceException missing = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));
        assertEquals(REPORT_CHANGE_SUMMARY_REQUIRED.getCode(), missing.getCode());

        verifyNoInteractions(reportVersionMapper);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("第 1 版不要求变更说明 —— 它没有「变更」，强制它只会让所有人写「初始版本」")
    void firstVersionNeedsNoChangeSummary() {
        given(draft());
        givenGatesOpenAndSnapshotOf();
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        service.finalizeReport(finalizeReq(null));

        assertNull(capturedVersionRow().getChangeSummary(),
                "一个所有人都写同一句话的格子等于没有格子，所以第 1 版这一格就是 null");
    }

    @Test
    @DisplayName("变更说明两端的空白被削掉，中间的内容一个字都不动")
    void changeSummaryIsTrimmedNotRewritten() {
        QlzgReportDO report = draft();
        report.setVersionNo(2);
        given(report);
        givenGatesOpenAndSnapshotOf();
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);

        service.finalizeReport(finalizeReq("  补做了实地查勘，面积由 128.6 更正为 132.0  "));

        assertEquals("补做了实地查勘，面积由 128.6 更正为 132.0",
                capturedVersionRow().getChangeSummary());
    }

    // ==================== 定稿：并发与非法边 ====================

    @Test
    @DisplayName("CAS 输了（有人抢先定稿，或这一份刚被作废）要报出来，不是静默成功")
    void aLostFinalizeRaceIsReported() {
        given(draft());
        givenGatesOpenAndSnapshotOf();
        when(reportMapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode());
        verify(reportVersionMapper).insert(any(QlzgReportVersionDO.class));
        // 🔴 上面那一句 verify 不是「断言留下了孤儿」，恰恰相反：
        //    版本行【已经】插进去了，而 finalizeReport 带 @Transactional，
        //    抛出去之后它随本次回滚一起消失。这里钉的是「插入发生在 CAS 之前」这个事实 ——
        //    它之所以安全，全靠那一个事务；没有事务的话这就是一行孤儿
        verify(reportMapper, never()).updateCurrentVersionId(anyLong(), anyLong());
    }

    @Test
    @DisplayName("已定稿的报告不能再定稿 —— 而且两组闸一道都不跑")
    void anIllegalEdgeIsRejectedBeforeAnyGateRuns() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.FINALIZED.getStatus());
        // 🔴 刻意让第一道闸也不满足：报出来的必须是【边不合法】，
        //    否则这条用例证明不了「状态检查排在闸门之前」
        report.setWordFileId(null);
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode(),
                "重渲染一份已定稿的报告会把已经交出去的那份字节悄悄换成另一份，"
                        + "而报告号没变、库里也没有任何一行记录这件事");
        assertTrue(ex.getMessage().contains("已定稿"),
                "报错里要带上中文状态名，不是裸枚举码。实际：" + ex.getMessage());
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
        verify(reportMapper, never()).markFinalized(anyLong(), any());
    }

    @Test
    @DisplayName("库里存了一个枚举不认的状态字串：报的是那个【原始字串】，不是一个 null")
    void anUnrecognisedStatusIsReportedWithTheRawDatabaseString() {
        QlzgReportDO report = draft();
        report.setStatus("PENDING_REVIEW");
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.finalizeReport(finalizeReq(null)));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("PENDING_REVIEW"),
                "走到这里说明有人绕过 Service 改过 status 列（I30 装上 workflow 之前"
                        + "这个取值压根不该存在）。显示成「null」的话，"
                        + "排查的人只会去翻自己的代码。实际：" + ex.getMessage());
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
    }

    // ==================== 退回修订 ====================

    @Test
    @DisplayName("退回修订只发【一条】UPDATE，finalized_at 与 current_version_id 都保留")
    void reopenTouchesExactlyOneStatement() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.FINALIZED.getStatus());
        report.setVersionNo(1);
        report.setCurrentVersionId(VERSION_ID);
        report.setFinalizedAt(LocalDateTime.of(2026, 11, 3, 10, 20, 30));
        given(report);
        when(reportMapper.markDraft(REPORT_ID)).thenReturn(1);

        service.reopenForRevision(REPORT_ID);

        verify(reportMapper).selectById(REPORT_ID);
        verify(reportMapper).markDraft(REPORT_ID);
        verifyNoMoreInteractions(reportMapper);
        verifyNoInteractions(reportVersionMapper, reportFieldMapper);
        // 🔴 上面两句 verifyNo* 是这条用例的全部价值：version_no 的自增在
        //    markDraft 的 setSql 里（H2 上验不出来），而「不再写一行版本快照」
        //    与「不清 finalized_at / current_version_id」都是【没有发生】的事 ——
        //    清 finalized_at 会让第二次定稿写一个新时刻，恰好丢掉
        //    「第一版交出后、第二版前补的资料」这批最需要披露的东西；
        //    清 current_version_id 会让界面上失去「我刚才定稿的是哪一版」的锚点
    }

    @Test
    @DisplayName("草稿不能退回修订（它已经在修订中了）")
    void reopenFromDraftIsRejected() {
        given(draft());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.reopenForRevision(REPORT_ID));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode());
        verify(reportMapper, never()).markDraft(anyLong());
    }

    @Test
    @DisplayName("退回修订的 CAS 输了要报出来 —— 两个人同时点，只有一个能把它退回草稿")
    void aLostReopenRaceIsReported() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.FINALIZED.getStatus());
        given(report);
        when(reportMapper.markDraft(REPORT_ID)).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.reopenForRevision(REPORT_ID));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode());
    }

    // ==================== 作废 ====================

    @Test
    @DisplayName("作废：理由两端的空白被削掉、时刻由服务端给 —— 两者都是《资产评估法》第二十六条的责任锚点")
    void voidWritesTheReasonAndAServerSideTimestamp() {
        given(draft());
        when(reportMapper.markVoided(eq(REPORT_ID), any(), any(), any())).thenReturn(1);

        service.voidReport(voidReq("  标的资料有误，重新立项  "));

        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<LocalDateTime> at = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(reportMapper).markVoided(eq(REPORT_ID), reason.capture(), at.capture(), any());
        assertEquals("标的资料有误，重新立项", reason.getValue(),
                "🔴 这一格要落进 qlzg_report.void_reason 这一列，不只是日志："
                        + "R04 的唯一性判据【含】作废行，所以一个报告号被作废之后就永久消耗掉了，"
                        + "而「这个号为什么作废」在 30 年尺度上只有这一格答得出来（日志会滚掉）");
        assertNotNull(at.getValue(),
                "作废时刻由服务端给，不接受前端传入 —— 收了就等于允许"
                        + "「把三年前的作废记到这一份上」。"
                        + "🔴 这里可以用 now()：D5「同输入两次跑结果 bit 级一致」约束的是"
                        + "【测算路径】上的时间（那些必须从 base_date 取），作废时刻不是测算输入");
    }

    @Test
    @DisplayName("已定稿的报告也能作废 —— WHERE 里写的是「不是 VOIDED」而不是枚举某几个源状态")
    void voidWorksFromFinalized() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.FINALIZED.getStatus());
        given(report);
        when(reportMapper.markVoided(eq(REPORT_ID), any(), any(), any())).thenReturn(1);

        service.voidReport(voidReq("评估目的变更"));

        verify(reportMapper).markVoided(eq(REPORT_ID), eq("评估目的变更"),
                any(LocalDateTime.class), any());
    }

    @Test
    @DisplayName("重复作废报 ILLEGAL_REPORT_TRANSITION，不是静默成功 —— 第二次会挪走责任锚点且不留痕")
    void voidTwiceIsRejected() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.VOIDED.getStatus());
        report.setVoidReason("第一次的理由");
        given(report);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.voidReport(voidReq("第二次的理由")));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode());
        verify(reportMapper, never()).markVoided(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("作废的 CAS 输了（并发，或双击提交）要报出来 —— 静默成功就会覆盖 voided_at / voided_by")
    void aLostVoidRaceIsRejected() {
        given(draft());
        when(reportMapper.markVoided(eq(REPORT_ID), any(), any(), any())).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.voidReport(voidReq("双击了两次")));

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(), ex.getCode(),
                "updater 只说「有人改过什么」，不说改的是哪一列 —— "
                        + "所以「谁在什么时候作废的」被挪走这件事，只有这一道报错能说出来");
    }

    @Test
    @DisplayName("作废是终态：VOIDED 没有任何出边，另两条边一条都走不动")
    void voidedIsTerminal() {
        QlzgReportDO report = draft();
        report.setStatus(QlzgReportStatusEnum.VOIDED.getStatus());
        given(report);

        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(),
                assertThrows(ServiceException.class,
                        () -> service.finalizeReport(finalizeReq(null))).getCode(),
                "复活一份作废报告等于让「为什么作废」这个审计对象失去意义");
        assertEquals(ILLEGAL_REPORT_TRANSITION.getCode(),
                assertThrows(ServiceException.class,
                        () -> service.reopenForRevision(REPORT_ID)).getCode());

        verify(reportMapper, never()).markFinalized(anyLong(), any());
        verify(reportMapper, never()).markDraft(anyLong());
        verify(reportMapper, never()).markVoided(anyLong(), any(), any(), any());
        verifyNoInteractions(reportFieldMapper, reportVersionMapper, qlzgReviewGateService);
    }

    // ==================== 夹具 ====================

    /**
     * 一份「两组闸全开」的草稿，档位是 ENFORCE。每个负面用例都在它上面<b>只</b>关掉一道
     *
     * <p>🔴 {@code reviewModeEffective} 是<b>判据本身</b>而不是背景：
     * 闸 C 认的只有冻结在这一份报告上的那一列，机构级 / 项目级后来怎么改都不追溯
     * （{@code QlzgWaiveScopeEnum#prospectiveOnly()}）。
     * 要测降级的那几条用例改的是<b>这一格</b>，不是别的
     */
    private static QlzgReportDO draft() {
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setReportNo(REPORT_NO);
        report.setStatus(QlzgReportStatusEnum.DRAFT.getStatus());
        report.setVersionNo(1);
        report.setWordFileId(WORD_FILE_ID);
        report.setExcelFileId(EXCEL_FILE_ID);
        // 🔴 形状 2 的快照要把它冻进去（「值 + 版式」里版式那一半的锚点），
        //    夹具里不设的话快照里那一格是 null，而「冻了」与「没冻」在读侧不可区分
        report.setTemplateVersionId(TEMPLATE_VERSION_ID);
        // 🔴 闸 B④的两个计数器与闸 B⑤的那一个都显式写 0，不靠 null 兜底：
        //    夹具的名字是「两组闸全开」，那就该把每一道开着的依据都摆在纸上。
        //    🔴 脚本 31 之后这不再是风格偏好：三列任一为 null 会被闸 B③ 判成
        //    「这一份产物从来没被测过」并当场拦下，于是本类十几条正面用例会一起变红，
        //    而红的地方指着 Service、不指着夹具
        report.setPlaceholderRemaining(0);
        report.setPlaceholderScanHits(0);
        report.setValueMissingCount(0);
        report.setComposeStale(false);
        report.setReviewModeEffective(QlzgReviewModeEnum.ENFORCE.getMode());
        return report;
    }

    private void given(QlzgReportDO report) {
        when(reportMapper.selectById(REPORT_ID)).thenReturn(report);
    }

    /**
     * ENFORCE 档：两组闸全开，并让版本行的 insert 回填一个编号
     *
     * <p>🔴 {@code blocksOnViolation} 那一句<b>必须</b>在：它返回 {@code boolean}，
     * 不桩就是 {@code false}，于是红标那半道闸在每个用例里都静默不跑，
     * 而测试全绿（{@code @Mock} 字段上的注释）
     */
    private void givenGatesOpenAndSnapshotOf(QlzgReportFieldDO... fields) {
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(true);
        when(qlzgReviewGateService.runGateC(any(QlzgReportDO.class))).thenReturn(REVIEW_ID);
        when(reportFieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(0L);
        givenSnapshotOf(fields);
    }

    /**
     * 降级档（ADVISORY / OFF）：闸 C 不拦，但<b>照样跑一次</b>并落一行档案
     *
     * <p>🔴 这里<b>刻意不桩</b> {@code countMarkedUnconfirmed}：
     * 降级档下那半道闸压根不该被求值，多桩一个就会被 STRICT_STUBS 报成
     * 「这个用例走到了那一步」—— 而那正是要证伪的事。
     * 配套的断言是 {@code verify(reportFieldMapper, never()).countMarkedUnconfirmed(...)}
     */
    private void givenGateCBypassedAndSnapshotOf(QlzgReportFieldDO... fields) {
        when(qlzgReviewGateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(false);
        when(qlzgReviewGateService.runGateC(any(QlzgReportDO.class))).thenReturn(REVIEW_ID);
        givenSnapshotOf(fields);
    }

    private void givenSnapshotOf(QlzgReportFieldDO... fields) {
        when(reportFieldMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(fields));
        // 🔴 这一句在 I6-b 之后是【必须】的：形状 2 的快照连章节一起冻。
        //    本类只有一条用例（snapshotFreezesTheSectionsToo）在乎冻进去的是什么，
        //    其余用例要的是「别 NPE」—— 而 mock 上未桩的 List 方法给的是空集合，
        //    空集合会让那些用例在【章节压根没冻】的状态下变绿，看不出区别。
        //    所以统一桩一节，让「冻了」成为夹具的常态而不是某一条用例的特例
        when(reportSectionMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(section()));
        givenVersionIdOnInsert();
    }

    /**
     * 🔴 必须桩：{@code insert} 之后 Service 读的是 {@code row.getId()}，
     * 而真实环境里那个编号是 MyBatis 回填的。不桩的话每个正面用例都会拿到一个
     * {@code null} 的版本编号，而 {@code updateCurrentVersionId} 会把
     * {@code current_version_id} 写成 {@code null} —— 那正是「定稿了却查不到是哪一版」
     */
    private void givenVersionIdOnInsert() {
        when(reportVersionMapper.insert(any(QlzgReportVersionDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgReportVersionDO.class).setId(VERSION_ID);
            return 1;
        });
    }

    private static QlzgReportFinalizeReqVO finalizeReq(String changeSummary) {
        QlzgReportFinalizeReqVO reqVO = new QlzgReportFinalizeReqVO();
        reqVO.setReportId(REPORT_ID);
        reqVO.setChangeSummary(changeSummary);
        return reqVO;
    }

    private static QlzgReportVoidReqVO voidReq(String reason) {
        QlzgReportVoidReqVO reqVO = new QlzgReportVoidReqVO();
        reqVO.setReportId(REPORT_ID);
        reqVO.setVoidReason(reason);
        return reqVO;
    }

    private QlzgReportVersionDO capturedVersionRow() {
        ArgumentCaptor<QlzgReportVersionDO> captor =
                ArgumentCaptor.forClass(QlzgReportVersionDO.class);
        verify(reportVersionMapper).insert(captor.capture());
        return captor.getValue();
    }

    /** 🔴 1E+3 而不是 1000：toString 与 toPlainString 的差别要能被这一格照出来 */
    private static QlzgReportFieldDO amountField() {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setId(9216L);
        field.setSectionId(SECTION_ID);
        field.setFieldKey("total_value");
        field.setFieldKind("AMOUNT");
        field.setPlaceholder("total_value");
        field.setSort(1);
        field.setValueNum(new BigDecimal("1E+3"));
        field.setSourceType("MANUAL");
        field.setIsMarked(false);
        field.setIsConfirmed(true);
        field.setConfirmedBy(2048L);
        field.setConfirmedAt(LocalDateTime.of(2026, 11, 3, 9, 0, 0));
        return field;
    }

    private static QlzgReportFieldDO dateField() {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setId(9217L);
        field.setSectionId(SECTION_ID);
        field.setFieldKey("base_date");
        field.setFieldKind("DATE");
        field.setPlaceholder("base_date");
        field.setSort(2);
        field.setValueDate(LocalDate.of(2026, 10, 1));
        field.setSourceType("MANUAL");
        field.setIsMarked(false);
        field.setIsConfirmed(false);
        return field;
    }

    /**
     * 那一节 —— 🔴 刻意做成 S06 的一个<b>子节</b>，于是 {@code parentId} 非空
     *
     * <p>编号与上面两个字段夹具的 {@code sectionId} 是同一个：
     * 红标的每一行都要报出「这一格住在哪一节」，
     * 而那个节名是从<b>冻下来的</b>章节里查的，不是去查活表
     * （理由见 {@code QlzgReportVersionDiff#sectionTitles}：要的是<b>当年</b>的标题）。
     *
     * <p>⚠️ 做成子节而不是根节，是为了让 {@code parentId} 那一句断言<b>真的能红</b>：
     * 根节的 {@code parentId} 是 NULL，而 {@code JsonUtils} 是 {@code NON_NULL} ——
     * 那一键会被整个省掉，于是「冻了 parentId」与「没冻」在字串上不可区分。
     * {@code sort = 61} 与 {@code level = 2} 按的是
     * {@code QlzgReportSectionMapper} 类注释里那条约定（主干用 10 的倍数，子节插在区间内）
     *
     * <p>⚠️ {@code renderStatus} 与 {@code wordBookmark} 刻意<b>设了值</b>，
     * 而它们<b>不该</b>出现在快照里 —— 见 {@code snapshotFreezesTheSectionsToo}。
     * 两列在 MVP 里恒为 NULL（没有写入方，见 {@code QlzgReportSectionMapper} 的类注释），
     * 而冻一列恒空的列的坏处是它<b>看起来</b>携带信息：
     * 三年后翻档案的人读到 {@code "renderStatus":null}，
     * 会以为「这一节当年没渲染过」，而真相是「那一列那年压根没人写」。
     * 🔴 夹具里<b>不设</b>它们的话，「快照里没有」会因为 {@code NON_NULL} 而自动成立，
     * 那条断言就成了一句废话 —— 所以这里刻意设成非空，
     * 让它证明的是「{@code sectionItems} 没把这两列放进去」，而不是「夹具没给值」
     */
    private static QlzgReportSectionDO section() {
        QlzgReportSectionDO section = new QlzgReportSectionDO();
        section.setId(SECTION_ID);
        section.setReportId(REPORT_ID);
        section.setParentId(PARENT_SECTION_ID);
        section.setSectionCode("S06-1");
        section.setSectionTitle("评估结论");
        section.setClauseRef("《资产评估执业准则——资产评估报告》第二十条");
        section.setLevel(2);
        section.setSort(61);
        section.setContentMode("STATIC");
        section.setRenderStatus("RENDERED");
        section.setWordBookmark("_Qlzg_S06_1");
        return section;
    }

    /**
     * 一格「有值而无据」的数值字段 —— 闸 B⑥的报错要把它<b>点名</b>出来
     *
     * <p>🔴 只设 {@code fieldKey}，其余一律不设：被测代码读的就是那一列
     * （{@code untracedFieldKeys} 里那句 {@code StrUtil.blankToDefault(row.getFieldKey(), …)}），
     * 多设几列只会让「它到底读了哪一列」这件事变得看不出来。
     *
     * <p>⚠️ 真实环境里 {@code selectUntracedNumericList} 还会带上
     *    {@code field_kind != TEXT} 与 {@code provenance_id IS NULL} 两个条件，
     *    但那是<b>SQL 侧</b>的事，本类是 mock 测试 —— 那条 SQL 的判据由
     *    {@code QlzgReportFieldMapper} 自己的注释钉着，这里不重复
     */
    private static QlzgReportFieldDO untracedField(String fieldKey) {
        QlzgReportFieldDO field = new QlzgReportFieldDO();
        field.setFieldKey(fieldKey);
        return field;
    }

    /**
     * 用一套<b>全新</b>的 mock 跑一遍定稿，只取回快照字串
     *
     * <p>🔴 刻意不复用 {@code @InjectMocks} 那个 {@code service}：
     * 同一个 mock 上跑两遍，第二遍的 {@code verify} 会数到两次的调用，
     * 而这里要比的是<b>两次独立的运行</b>产出的字串
     */
    private static String snapshotFromAnIndependentRun() {
        QlzgReportMapper mapper = mock(QlzgReportMapper.class);
        QlzgReportFieldMapper fieldMapper = mock(QlzgReportFieldMapper.class);
        QlzgReportSectionMapper sectionMapper = mock(QlzgReportSectionMapper.class);
        QlzgReportVersionMapper versionMapper = mock(QlzgReportVersionMapper.class);
        QlzgReviewGateService gateService = mock(QlzgReviewGateService.class);
        when(mapper.selectById(REPORT_ID)).thenReturn(draft());
        when(fieldMapper.countMarkedUnconfirmed(REPORT_ID)).thenReturn(0L);
        when(fieldMapper.selectListByReportId(REPORT_ID))
                .thenReturn(List.of(amountField(), dateField()));
        when(sectionMapper.selectListByReportId(REPORT_ID)).thenReturn(List.of(section()));
        when(versionMapper.insert(any(QlzgReportVersionDO.class))).thenAnswer(invocation -> {
            invocation.getArgument(0, QlzgReportVersionDO.class).setId(VERSION_ID);
            return 1;
        });
        when(mapper.markFinalized(eq(REPORT_ID), any(LocalDateTime.class))).thenReturn(1);
        // 🔴 两句都得写：blocksOnViolation 是 boolean，mock 的默认值是 false ——
        //    不写的话标红那半道闸被静默跳过，上面 countMarkedUnconfirmed 那个桩成了废桩
        //    （STRICT_STUBS 会红），而快照本身照样逐字相同，看不出差别
        when(gateService.blocksOnViolation(any(QlzgReportDO.class))).thenReturn(true);
        when(gateService.runGateC(any(QlzgReportDO.class))).thenReturn(REVIEW_ID);

        QlzgReportServiceImpl independent = new QlzgReportServiceImpl();
        ReflectionTestUtils.setField(independent, "reportMapper", mapper);
        ReflectionTestUtils.setField(independent, "reportFieldMapper", fieldMapper);
        ReflectionTestUtils.setField(independent, "reportSectionMapper", sectionMapper);
        ReflectionTestUtils.setField(independent, "reportVersionMapper", versionMapper);
        ReflectionTestUtils.setField(independent, "reviewGateServiceProvider",
                providerOf(gateService));
        independent.finalizeReport(finalizeReq(null));

        ArgumentCaptor<QlzgReportVersionDO> captor =
                ArgumentCaptor.forClass(QlzgReportVersionDO.class);
        verify(versionMapper).insert(captor.capture());
        return captor.getValue().getSnapshotJson();
    }

}
