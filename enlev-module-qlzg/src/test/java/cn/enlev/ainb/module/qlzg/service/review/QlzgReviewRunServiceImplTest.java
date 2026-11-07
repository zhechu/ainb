package cn.enlev.ainb.module.qlzg.service.review;

import cn.enlev.ainb.framework.common.exception.ServiceException;
import cn.enlev.ainb.framework.security.core.util.SecurityFrameworkUtils;
import cn.enlev.ainb.framework.test.core.ut.BaseMockitoUnitTest;
import cn.enlev.ainb.module.qlzg.dal.dataobject.project.QlzgProjectDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.report.QlzgReportDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewRunDO;
import cn.enlev.ainb.module.qlzg.dal.dataobject.review.QlzgReviewWaiverDO;
import cn.enlev.ainb.module.qlzg.dal.mysql.project.QlzgProjectMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.report.QlzgReportMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewMapper;
import cn.enlev.ainb.module.qlzg.dal.mysql.review.QlzgReviewRunMapper;
import cn.enlev.ainb.module.qlzg.enums.QlzgRuleSeverityEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;

import java.util.List;

import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_ALREADY_WAIVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_NOT_HIT;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_NOT_WAIVED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_ROW_NOT_EXISTS;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_BY_APPRAISER;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_NOT_BLOCK;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_REASON_REQUIRED;
import static cn.enlev.ainb.module.qlzg.enums.ErrorCodeConstants.REVIEW_RUN_WAIVE_REASON_TOO_LONG;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link QlzgReviewRunServiceImpl} 的单元测试 —— BLOCK 逐条豁免与撤销
 *
 * <h3>🔴 本类钉得最紧的一件事是<b>报错的顺序</b>，不是报错的种类</h3>
 * 六种拒绝各有一个码，那部分是照抄 {@code if} 的顺序、写测试的人不会错。
 * 真正会被改坏的是「承办评估师本人」那一道<b>排在第几位</b>：
 * 一旦有人把理由的长度校验提到它前面（例如顺手在 VO 上加一个 {@code @Size}），
 * 一个既是承办评估师、又写了一句长理由的人收到的第一句报错就是
 * 「理由最多 500 个字符」—— 他删短、重交，第二句才是「你不能豁免自己那份报告上的命中」，
 * 一句他<b>改不动</b>的话。两次往返，而第二次那句让他怀疑第一次是不是也在骗他。
 * {@link Order#authorizationComesBeforeTheLengthFloor} 与
 * {@link Order#authorizationAlsoComesBeforeTheLengthCeiling} 两条就是钉这个顺序的。
 *
 * <h3>⚠️ 撤销<b>刻意不做</b>承办评估师那道校验，见
 * {@link Order#anAppraiserMayRevokeButMayNotWaive}</h3>
 *
 * @author 走进新时代
 */
@DisplayName("BLOCK 逐条豁免：授权在前、输入在后，三列一起写")
class QlzgReviewRunServiceImplTest extends BaseMockitoUnitTest {

    private static final Long RUN_ID = 7001L;
    private static final Long REVIEW_ID = 5120L;
    private static final Long REPORT_ID = 3072L;
    private static final Long PROJECT_ID = 1024L;

    /** 当前登录人（技术负责人）。他<b>不在</b>下面那个项目的承办评估师名单里 */
    private static final Long USER_ID = 9001L;
    private static final Long APPRAISER_ID = 7777L;
    private static final String PROJECT_NO = "PJ-2026-018";
    private static final String RULE_CODE = "R07";

    /** 恰好 {@link QlzgReviewWaiverDO#REASON_MIN_LENGTH} 个字（10 个） */
    private static final String REASON_EXACTLY_MIN = "编号沿用改制前旧序列";
    /** 比下限少一个字（9 个） */
    private static final String REASON_TOO_SHORT = "编号沿用改制前旧序";

    @Mock
    private QlzgReviewRunMapper qlzgReviewRunMapper;
    @Mock
    private QlzgReviewMapper qlzgReviewMapper;
    @Mock
    private QlzgReportMapper qlzgReportMapper;
    @Mock
    private QlzgProjectMapper qlzgProjectMapper;

    @InjectMocks
    private QlzgReviewRunServiceImpl service;

    private MockedStatic<SecurityFrameworkUtils> security;

    @BeforeEach
    void setUp() {
        // 🔴 lenient：只有走到「写 waived_by」那一步的用例才用得上这个桩，
        //    而 STRICT_STUBS 会把用不上的桩直接报成失败
        security = mockStatic(SecurityFrameworkUtils.class, withSettings().lenient());
        security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(USER_ID);
    }

    @AfterEach
    void tearDown() {
        security.close();
    }

    // ==================== 一、授权与输入的顺序 ====================

    @Nested
    @DisplayName("授权在前、输入在后")
    class Order {

        @Test
        @DisplayName("🔴 承办评估师本人 + 理由太短 → 报的是「不能豁免自己」，不是「理由至少 10 个字」")
        void authorizationComesBeforeTheLengthFloor() {
            givenRow(blockRow());
            givenHeIsTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, "短"));

            assertEquals(REVIEW_RUN_WAIVE_BY_APPRAISER.getCode(), ex.getCode(),
                    "反过来报的话他要往返两次：先把理由补长，再撞上这句他【改不动】的话。"
                            + "而第二次那句会让他怀疑第一次是不是也在骗他");
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
        }

        @Test
        @DisplayName("🔴 承办评估师本人 + 理由超长 → 同样先报「不能豁免自己」")
        void authorizationAlsoComesBeforeTheLengthCeiling() {
            givenRow(blockRow());
            givenHeIsTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, "字".repeat(
                            QlzgReviewWaiverDO.REASON_MAX_LENGTH + 1)));

            assertEquals(REVIEW_RUN_WAIVE_BY_APPRAISER.getCode(), ex.getCode(),
                    "上限那一道【不能】写成 VO 上的 @Size(max = 500)：Bean Validation 在进 Controller "
                            + "之前就把请求打回去，于是这道授权校验对这种人永远轮不到");
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
        }

        @Test
        @DisplayName("三跳断了（运行头查不到）→ 照样放行，不编一句取不出项目号的假话")
        void aBrokenChainDoesNotTurnIntoAFalseAccusation() {
            givenRow(blockRow());
            // 🔴 不 stub qlzgReviewMapper.selectById：它返回 null，三跳在第一跳就断了
            when(qlzgReviewRunMapper.markWaived(RUN_ID, USER_ID, REASON_EXACTLY_MIN)).thenReturn(1);

            service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN);

            verify(qlzgReviewRunMapper).markWaived(RUN_ID, USER_ID, REASON_EXACTLY_MIN);
            // 🔴 判据【无法求值】不等于判据【不成立】：拦下来的报错会说「你是项目 X 的承办评估师」，
            //    一句连 X 都取不出来的假话，用户一眼看出界面在胡说，
            //    于是连「不能自己放行自己」这条真正重要的纪律也一起不信了
            verifyNoInteractions(qlzgReportMapper, qlzgProjectMapper);
        }

        @Test
        @DisplayName("⚠️ 撤销压根不看承办评估师那条链——两个方向的安全性不对称")
        void anAppraiserMayRevokeButMayNotWaive() {
            givenRow(waivedRow());
            when(qlzgReviewRunMapper.revokeWaived(RUN_ID)).thenReturn(1);

            service.revokeWaiver(RUN_ID);

            verify(qlzgReviewRunMapper).revokeWaived(RUN_ID);
            verifyNoInteractions(qlzgReviewMapper, qlzgReportMapper, qlzgProjectMapper);
            // 🔴 上面那句「三张表一次都没查」不是省事，是这个方法的全部设计：
            //    豁免是让一条 BLOCK 不再拦人（放松），撤销是让它重新拦人（收紧）。
            //    承办评估师收紧自己那份报告的闸没有利益冲突，而放开有 ——
            //    §11.9.1 纪律 4 管的正是后者
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
            // 🔴 撤销只把 waived 置回 0，waived_by / waive_reason 保留在行上：
            //    「他先放行、后又收回」与「他从来没放行」是两件不同的事，
            //    而撤销豁免恰恰是最该留下痕迹的动作之一
        }
    }

    // ==================== 二、豁免的六种拒绝 ====================

    @Nested
    @DisplayName("六种拒绝")
    class Rejections {

        @Test
        @DisplayName("行不存在（或是别家机构的）→ 同一个码，不做「存在性」的 oracle")
        void aMissingRowIsNotDistinguishedFromAnotherTenants() {
            // 🔴 不 stub selectById：租户拦截器自己拼 tenant_id = ?，
            //    于是「别家机构的一行」与「不存在的一行」在这里本来就取回同一个 null

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_ROW_NOT_EXISTS.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper).selectById(RUN_ID);
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
            verifyNoInteractions(qlzgReviewMapper, qlzgReportMapper, qlzgProjectMapper);
        }

        @Test
        @DisplayName("runId 为 null → 也是同一个码，且不拿 null 去查一次库")
        void aNullRunIdIsRejectedWithoutQuerying() {
            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(null, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_ROW_NOT_EXISTS.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, never()).selectById(any());
        }

        @Test
        @DisplayName("未命中的行（工作台上一条绿勾）→ NOT_HIT，它上面本来就没有豁免按钮")
        void anUnhitRowCannotBeWaived() {
            QlzgReviewRunDO row = blockRow();
            row.setHit(0);
            givenRow(row);
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_NOT_HIT.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
        }

        @Test
        @DisplayName("WARN 命中 → NOT_BLOCK：它本来就不拦定稿，写一个 waived = 1 等于记一件没发生的事")
        void aWarnHitCannotBeWaived() {
            QlzgReviewRunDO row = blockRow();
            row.setSeverity(QlzgRuleSeverityEnum.WARN.getSeverity());
            givenRow(row);
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_WAIVE_NOT_BLOCK.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("severity 为空的行 → 也按 NOT_BLOCK 拦下，不把它当成 BLOCK")
        void aNullSeverityIsNotTreatedAsBlock() {
            QlzgReviewRunDO row = blockRow();
            row.setSeverity(null);
            givenRow(row);
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_WAIVE_NOT_BLOCK.getCode(), ex.getCode(),
                    "判据走 row.severity() 而不是字符串比较：那一列可空（脚本 25），"
                            + "而 null 与 BLOCK 不等 ⟹ 一并拦下。这种行按契约 hit = 0，"
                            + "其实到不了这里（NOT_HIT 先拦），但两道判据各管一件事，别合并");
        }

        @Test
        @DisplayName("已经豁免过 → ALREADY_WAIVED，且【不覆盖】第一次的理由原文")
        void anAlreadyWaivedRowIsNotOverwritten() {
            givenRow(waivedRow());
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_ALREADY_WAIVED.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
            // 🔴 允许覆盖会丢掉第一次的理由原文，
            //    而理由原文是 30 年后唯一能回答「当时为什么放行」的东西
        }
    }

    // ==================== 三、理由的两个边界 ====================

    @Nested
    @DisplayName("豁免理由：先 trim 再数，两个边界都在 Service 里判")
    class Reason {

        @Test
        @DisplayName("恰好 10 个字 → 放行，且落库的是【trim 过】的那一份")
        void exactlyTheMinimumPassesAndIsStoredTrimmed() {
            givenRow(blockRow());
            givenHeIsNotTheAppraiser();
            when(qlzgReviewRunMapper.markWaived(RUN_ID, USER_ID, REASON_EXACTLY_MIN)).thenReturn(1);

            service.waiveBlock(RUN_ID, "  " + REASON_EXACTLY_MIN + "\n");

            verify(qlzgReviewRunMapper).markWaived(RUN_ID, USER_ID, REASON_EXACTLY_MIN);
            // 🔴 存进去的是 trim 过的那一份：这一列要在工作台上原样显示给下一个读档案的人，
            //    而「前后各两个空格 + 一个换行」是从多行文本框里粘进来的常态
        }

        @Test
        @DisplayName("9 个字 → REQUIRED")
        void oneCharacterShortIsRejected() {
            givenRow(blockRow());
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_TOO_SHORT));

            assertEquals(REVIEW_RUN_WAIVE_REASON_REQUIRED.getCode(), ex.getCode());
        }

        @Test
        @DisplayName("🔴 靠空格凑够字数不算：先 trim 再数")
        void paddingDoesNotCountTowardsTheMinimum() {
            givenRow(blockRow());
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, "  编号沿用改制前旧  "));

            assertEquals(REVIEW_RUN_WAIVE_REASON_REQUIRED.getCode(), ex.getCode(),
                    "反过来的写法（先数再 trim）会让「十个空格」通过这道闸，"
                            + "而 §11.9.1 纪律 4 要的就是「一句能被人读的理由」");
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
        }

        @Test
        @DisplayName("501 个字 → TOO_LONG，且一个字节都没写进去")
        void overTheCeilingIsRejectedBeforeAnythingIsWritten() {
            givenRow(blockRow());
            givenHeIsNotTheAppraiser();

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, "字".repeat(
                            QlzgReviewWaiverDO.REASON_MAX_LENGTH + 1)));

            assertEquals(REVIEW_RUN_WAIVE_REASON_TOO_LONG.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
            // 🔴 少了这一道的后果不是「存不下」，而是 MySQL 报
            //    Data too long for column 'waive_reason' → 全局异常处理器翻译成「系统异常」，
            //    用户看不出是自己写多了。而这一列恰恰是最容易被写多的：
            //    他正在试图说服一个技术负责人
        }

        @Test
        @DisplayName("🔴 取不到登录人 → 停下来抛 IllegalStateException，不写一行没有责任人的档案")
        void noLoginContextStopsTheWrite() {
            givenRow(blockRow());
            security.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(null);

            assertThrows(IllegalStateException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
            // 🔴 抛编程错误而不是业务码：走到这里说明是装配或调用位置出了问题
            //    （例如在一个没有登录上下文的定时任务里调豁免），不该被翻译成一句给用户看的文案
        }
    }

    // ==================== 四、CAS 与撤销 ====================

    @Nested
    @DisplayName("CAS：两个人同时处置同一条")
    class Cas {

        @Test
        @DisplayName("markWaived 返回 0 → 按「已被别人豁免」报，不静默当成成功")
        void aLostRaceIsReportedAsAlreadyWaived() {
            givenRow(blockRow());
            givenHeIsNotTheAppraiser();
            when(qlzgReviewRunMapper.markWaived(RUN_ID, USER_ID, REASON_EXACTLY_MIN)).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.waiveBlock(RUN_ID, REASON_EXACTLY_MIN));

            assertEquals(REVIEW_RUN_ALREADY_WAIVED.getCode(), ex.getCode(),
                    "读到的那一行 waived = 0、写的时候已经是 1 了。若不报，"
                            + "界面上会显示他刚写的那句理由，而库里躺着的是另一个人的");
        }

        @Test
        @DisplayName("撤销：正常路径")
        void revokeSucceeds() {
            givenRow(waivedRow());
            when(qlzgReviewRunMapper.revokeWaived(RUN_ID)).thenReturn(1);

            service.revokeWaiver(RUN_ID);

            verify(qlzgReviewRunMapper).revokeWaived(RUN_ID);
            // 🔴 只把 waived 置回 0，waived_by / waive_reason 保留在行上：
            //    「他先放行、后又收回」与「他从来没放行」是两件不同的事，
            //    而撤销豁免恰恰是最该留下痕迹的动作之一
            verify(qlzgReviewRunMapper, never()).markWaived(anyLong(), anyLong(), anyString());
        }

        @Test
        @DisplayName("撤销一条本来就没豁免的行 → NOT_WAIVED")
        void revokeOnAnUnwaivedRow() {
            givenRow(blockRow());

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.revokeWaiver(RUN_ID));

            assertEquals(REVIEW_RUN_NOT_WAIVED.getCode(), ex.getCode());
            verify(qlzgReviewRunMapper, never()).revokeWaived(anyLong());
        }

        @Test
        @DisplayName("撤销也带 CAS：返回 0 → NOT_WAIVED")
        void revokeLostRace() {
            givenRow(waivedRow());
            when(qlzgReviewRunMapper.revokeWaived(RUN_ID)).thenReturn(0);

            ServiceException ex = assertThrows(ServiceException.class,
                    () -> service.revokeWaiver(RUN_ID));

            assertEquals(REVIEW_RUN_NOT_WAIVED.getCode(), ex.getCode());
        }
    }

    // ==================== 夹具 ====================

    /** 一条「BLOCK 且命中且未豁免」的明细行 —— 唯一能被豁免的形状 */
    private static QlzgReviewRunDO blockRow() {
        QlzgReviewRunDO row = new QlzgReviewRunDO();
        row.setId(RUN_ID);
        row.setReviewId(REVIEW_ID);
        row.setRuleCode(RULE_CODE);
        row.setSeverity(QlzgRuleSeverityEnum.BLOCK.getSeverity());
        row.setHit(QlzgReviewRunDO.FLAG_TRUE);
        row.setHitDetail("{\"buildingArea\":135}");
        row.setWaived(0);
        return row;
    }

    /** 同一条，但已经被妥善豁免过（三列同时非空） */
    private static QlzgReviewRunDO waivedRow() {
        QlzgReviewRunDO row = blockRow();
        row.setWaived(QlzgReviewRunDO.FLAG_TRUE);
        row.setWaivedBy(8888L);
        row.setWaiveReason("上一次定稿时由技术负责人豁免，理由原文保留");
        return row;
    }

    private void givenRow(QlzgReviewRunDO row) {
        when(qlzgReviewRunMapper.selectById(RUN_ID)).thenReturn(row);
    }

    /**
     * 把 {@code review_run → review → report → project} 这四行接起来，
     * 而当前登录人<b>不在</b>承办评估师名单里
     *
     * <p>⚠️ 三跳必须<b>全接上</b>才叫「他不是承办评估师」；
     * 断在第一跳上的那种放行是另一件事，由
     * {@link Order#aBrokenChainDoesNotTurnIntoAFalseAccusation} 单独钉
     */
    private void givenHeIsNotTheAppraiser() {
        givenChain(List.of(APPRAISER_ID));
    }

    private void givenHeIsTheAppraiser() {
        givenChain(List.of(APPRAISER_ID, USER_ID));
    }

    private void givenChain(List<Long> appraiserUserIds) {
        QlzgReviewDO review = new QlzgReviewDO();
        review.setId(REVIEW_ID);
        review.setReportId(REPORT_ID);
        QlzgReportDO report = new QlzgReportDO();
        report.setId(REPORT_ID);
        report.setProjectId(PROJECT_ID);
        QlzgProjectDO project = new QlzgProjectDO();
        project.setId(PROJECT_ID);
        project.setProjectNo(PROJECT_NO);
        project.setAppraiserUserIds(appraiserUserIds);
        when(qlzgReviewMapper.selectById(REVIEW_ID)).thenReturn(review);
        when(qlzgReportMapper.selectById(REPORT_ID)).thenReturn(report);
        when(qlzgProjectMapper.selectById(PROJECT_ID)).thenReturn(project);
    }

}
